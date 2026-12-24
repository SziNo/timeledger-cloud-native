package io.github.szino.timeledger.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jwt.JWTClaimsSet;
import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.MigratedDatabase;
import io.github.szino.timeledger.support.TestIdentityProvider;
import io.github.szino.timeledger.support.TestMembers;
import io.github.szino.timeledger.support.TestTenants;
import io.github.szino.timeledger.support.TestTenants.Tenant;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sign-in through the real filters, with tokens signed by a {@link TestIdentityProvider}: the token
 * checks (401), the link of a member to their first token, the membership checks (403), and the
 * roles.
 */
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class AuthIT {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();
  static final TestIdentityProvider IDP;

  static {
    try {
      IDP = new TestIdentityProvider();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static Tenant a;
  static Tenant b;
  static UUID manager;
  static UUID member;
  static UUID linked;
  static UUID deactivated;
  static UUID unverified;

  @DynamicPropertySource
  static void settings(DynamicPropertyRegistry registry) {
    registry.add("timeledger.db.host", POSTGRES::getHost);
    registry.add("timeledger.db.port", () -> POSTGRES.getMappedPort(5432));
    registry.add("timeledger.db.name", POSTGRES::getDatabaseName);
    registry.add("timeledger.db.user", () -> MigratedDatabase.APP);
    registry.add("timeledger.db.password", () -> MigratedDatabase.APP_PASSWORD);
    registry.add("timeledger.db.sslmode", () -> "disable");
    registry.add("timeledger.auth.issuer", () -> TestIdentityProvider.ISSUER);
    registry.add("timeledger.auth.jwks.uri", IDP::jwksUri);
    registry.add("timeledger.auth.client.id", () -> TestIdentityProvider.CLIENT);
  }

  @BeforeAll
  static void members() throws SQLException {
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      a = TestTenants.create(owner, "Tenant A");
      b = TestTenants.create(owner, "Tenant B");
      manager = TestMembers.add(owner, a.id(), "manager@a.example.com", "manager", true, null);
      member = TestMembers.add(owner, a.id(), "member@a.example.com", "member", true, null);
      linked = TestMembers.add(owner, a.id(), "linked@a.example.com", "member", true, "sub-linked");
      deactivated = TestMembers.add(owner, a.id(), "gone@a.example.com", "member", false, null);
      unverified = TestMembers.add(owner, a.id(), "unverified@a.example.com", "member", true, null);
    }
  }

  @AfterAll
  static void stop() {
    IDP.close();
    POSTGRES.stop();
  }

  @Autowired Environment environment;

  @Test
  void withoutATokenTheApiAnswers401WithABearerChallengeAndAProblem() {
    HttpResponse<String> response = http().api("GET", "/api/me", "X-Request-Id", "req-no-token");
    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.headers().firstValue("WWW-Authenticate"))
        .hasValueSatisfying(value -> assertThat(value).startsWith("Bearer"));
    assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
    JsonNode problem = JSON.readTree(response.body());
    assertThat(problem.get("status").asInt()).isEqualTo(401);
    assertThat(problem.get("requestId").asString()).isEqualTo("req-no-token");
    // Not even which routes exist: an unknown /api path is 401 too.
    assertThat(http().api("GET", "/api/no-such-route").statusCode()).isEqualTo(401);
    // The version stays public: the smoke tests and the gateway read it.
    assertThat(http().api("GET", "/api/version").statusCode()).isEqualTo(200);
  }

  @Test
  void theFirstSignInLinksTheMemberByEMailIgnoringCaseAndLaterByTheSub() throws SQLException {
    String token = IDP.token(a.id(), "sub-manager", "Manager@A.example.COM");
    HttpResponse<String> me = get("/api/me", token);
    assertThat(me.statusCode()).isEqualTo(200);
    JsonNode body = JSON.readTree(me.body());
    assertThat(body.get("id").asString()).isEqualTo(manager.toString());
    assertThat(body.get("role").asString()).isEqualTo("manager");
    assertThat(body.get("tenantName").asString()).isEqualTo("Tenant A");
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.sub(owner, a.id(), manager)).isEqualTo("sub-manager");
      assertThat(TestMembers.audits(owner, a.id(), "member.linked")).isPositive();
    }
    // Later the sub decides, whatever the e-mail claim says now.
    assertThat(
            get("/api/me", IDP.token(a.id(), "sub-manager", "renamed@a.example.com")).statusCode())
        .isEqualTo(200);
  }

  @Test
  void aLinkIsNeverOverwritten() throws SQLException {
    HttpResponse<String> response =
        get("/api/me", IDP.token(a.id(), "sub-someone-else", "linked@a.example.com"));
    assertProblem(response, 403, Memberships.NO_MEMBERSHIP);
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.sub(owner, a.id(), linked)).isEqualTo("sub-linked");
    }
  }

  @Test
  void anUnverifiedEMailLinksNothing() throws SQLException {
    HttpResponse<String> response =
        get(
            "/api/me",
            IDP.token(
                a.id(),
                "sub-unverified",
                "unverified@a.example.com",
                claims -> claims.claim("email_verified", false)));
    assertProblem(response, 403, Memberships.EMAIL_NOT_VERIFIED);
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.sub(owner, a.id(), unverified)).isNull();
    }
  }

  @Test
  void aValidTokenWithoutAMembershipIs403() {
    assertProblem(
        get("/api/me", IDP.token(a.id(), "sub-stranger", "stranger@a.example.com")),
        403,
        Memberships.NO_MEMBERSHIP);
  }

  @Test
  void aTokenForAnotherTenantNeverReachesThisTenantsMembers() throws SQLException {
    // Tenant B's token with the e-mail of tenant A's member: B has no such member.
    assertProblem(
        get("/api/me", IDP.token(b.id(), "sub-member-in-b", "member@a.example.com")),
        403,
        Memberships.NO_MEMBERSHIP);
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.sub(owner, a.id(), member)).isNull();
    }
  }

  @Test
  void aDeactivatedMemberIs403() {
    assertProblem(
        get("/api/me", IDP.token(a.id(), "sub-gone", "gone@a.example.com")),
        403,
        Memberships.DEACTIVATED);
  }

  @Test
  void rolesNestAdminOverManagerOverMember() {
    String admin = IDP.token(a.id(), "sub-admin", "admin@" + a.id() + ".example.com");
    String mgr = IDP.token(a.id(), "sub-manager", "manager@a.example.com");
    String mem = IDP.token(a.id(), "sub-member", "member@a.example.com");
    assertThat(get("/api/test-roles/admin", admin).statusCode()).isEqualTo(200);
    assertThat(get("/api/test-roles/manager", admin).statusCode()).isEqualTo(200);
    assertThat(get("/api/test-roles/manager", mgr).statusCode()).isEqualTo(200);
    assertProblem(get("/api/test-roles/admin", mgr), 403, "about:blank");
    assertProblem(get("/api/test-roles/manager", mem), 403, "about:blank");
    assertThat(get("/api/me", mem).statusCode()).isEqualTo(200);
  }

  @Test
  void aMemberGetsA404ProblemForAnUnknownApiPath() {
    String mem = IDP.token(a.id(), "sub-member", "member@a.example.com");
    assertProblem(get("/api/no-such-route", mem), 404, "about:blank");
  }

  @Test
  void headOnMeAnswersLikeGetWithoutABody() {
    String mem = IDP.token(a.id(), "sub-member", "member@a.example.com");
    HttpResponse<String> head = http().api("HEAD", "/api/me", "Authorization", "Bearer " + mem);
    assertThat(head.statusCode()).isEqualTo(200);
    assertThat(head.body()).isEmpty();
  }

  @Test
  void theRequestLogHasTheTenantOfTheToken(CapturedOutput output) {
    String mem = IDP.token(a.id(), "sub-member", "member@a.example.com");
    http()
        .api("GET", "/api/me", "Authorization", "Bearer " + mem, "X-Request-Id", "req-tenant-log");
    String line =
        output
            .getOut()
            .lines()
            .filter(l -> l.contains("\"timeledger.request\"") && l.contains("req-tenant-log"))
            .findFirst()
            .orElseThrow();
    JsonNode log = JSON.readTree(line);
    assertThat(log.get("tenant").asString()).isEqualTo(a.id().toString());
    assertThat(log.get("path").asString()).isEqualTo("/api/me");
  }

  @Test
  void theTokenChecks() {
    UUID t = a.id();
    String email = "member@a.example.com";
    Instant now = Instant.now();
    // Accepted: the clock skew allowance is 30 seconds.
    assertThat(status(IDP.token(t, "sub-member", email, expires(now.minusSeconds(20)))))
        .isEqualTo(200);
    assertThat(
            status(
                IDP.token(
                    t, "sub-member", email, c -> c.notBeforeTime(Date.from(now.plusSeconds(20))))))
        .isEqualTo(200);
    // Refused, each with a 401.
    assertThat(status(IDP.token(t, "sub-member", email, expires(now.minusSeconds(40)))))
        .isEqualTo(401);
    assertThat(
            status(
                IDP.token(
                    t, "sub-member", email, c -> c.notBeforeTime(Date.from(now.plusSeconds(60))))))
        .isEqualTo(401);
    assertThat(status(IDP.token(t, "sub-member", email, c -> c.expirationTime(null))))
        .isEqualTo(401);
    assertThat(status(IDP.token(t, "sub-member", email, c -> c.issuer("https://evil.example.com"))))
        .isEqualTo(401);
    assertThat(status(IDP.token(t, "sub-member", email, c -> c.claim("azp", "other-client"))))
        .isEqualTo(401);
    assertThat(status(IDP.token(t, "sub-member", email, c -> c.claim("typ", "ID")))).isEqualTo(401);
    assertThat(status(IDP.token(t, "sub-member", email, c -> c.claim("token_use", "id"))))
        .isEqualTo(401);
    assertThat(status(IDP.token(t, "sub-member", email, c -> c.claim("tenant_id", null))))
        .isEqualTo(401);
    assertThat(status(IDP.token(t, "sub-member", email, c -> c.claim("tenant_id", "not-a-uuid"))))
        .isEqualTo(401);
    JWTClaimsSet valid = TestIdentityProvider.claims(t, "sub-member", email).build();
    assertThat(status(TestIdentityProvider.hmacToken(valid))).isEqualTo(401);
    // Signed with a key the provider publishes, but with ES256: only the RS256 rule refuses it.
    assertThat(status(IDP.es256Token(valid))).isEqualTo(401);
    assertThat(status(TestIdentityProvider.unsignedToken(valid))).isEqualTo(401);
    assertThat(status(IDP.tokenWithUnknownKey(valid))).isEqualTo(401);
    assertThat(status("not.a.token")).isEqualTo(401);
  }

  private static UnaryOperator<JWTClaimsSet.Builder> expires(Instant at) {
    // Issued and valid from five minutes before it expires: a token may not expire before it is
    // issued (the decoder refuses that on its own).
    return claims ->
        claims
            .expirationTime(Date.from(at))
            .issueTime(Date.from(at.minusSeconds(300)))
            .notBeforeTime(Date.from(at.minusSeconds(300)));
  }

  private int status(String token) {
    return get("/api/me", token).statusCode();
  }

  private HttpResponse<String> get(String path, String token) {
    return http().api("GET", path, "Authorization", "Bearer " + token);
  }

  private static void assertProblem(HttpResponse<String> response, int status, String type) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
    JsonNode problemType = JSON.readTree(response.body()).get("type");
    assertThat(problemType == null ? "about:blank" : problemType.asString()).isEqualTo(type);
  }

  private Http http() {
    return new Http(environment);
  }
}
