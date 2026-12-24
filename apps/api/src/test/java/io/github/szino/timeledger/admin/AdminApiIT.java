package io.github.szino.timeledger.admin;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.MigratedDatabase;
import io.github.szino.timeledger.support.TestIdentityProvider;
import io.github.szino.timeledger.support.TestMembers;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The admin side of A4a through the real filters: tenant settings, members, projects and the audit
 * log. Each test makes its own tenant, so versions and audit rows never mix.
 */
@DirtiesContext
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class AdminApiIT {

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

  @AfterAll
  static void stop() {
    IDP.close();
    POSTGRES.stop();
  }

  @Autowired Environment environment;

  /** A tenant with one admin, one manager, and a member whom the manager approves. */
  record Org(
      UUID tenant,
      UUID admin,
      UUID manager,
      UUID member,
      String adminToken,
      String managerToken,
      String memberToken) {}

  static Org org(String name) throws SQLException {
    String key = UUID.randomUUID().toString().substring(0, 8);
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      UUID tenant = TestMembers.tenant(owner, name);
      UUID admin =
          TestMembers.add(
              owner, tenant, "admin@" + key + ".example.com", "admin", true, "a-" + key);
      UUID manager =
          TestMembers.add(
              owner, tenant, "manager@" + key + ".example.com", "manager", true, "g-" + key);
      UUID member =
          TestMembers.add(
              owner, tenant, "member@" + key + ".example.com", "member", true, "m-" + key);
      TestMembers.execute(
          owner, tenant, "update members set approver_id = ? where id = ?", manager, member);
      return new Org(
          tenant,
          admin,
          manager,
          member,
          IDP.token(tenant, "a-" + key, "admin@" + key + ".example.com"),
          IDP.token(tenant, "g-" + key, "manager@" + key + ".example.com"),
          IDP.token(tenant, "m-" + key, "member@" + key + ".example.com"));
    }
  }

  // --- Tenant settings -----------------------------------------------------------------------

  @Test
  void everyMemberReadsTheSettingsAndOnlyAnAdminChangesThem() throws SQLException {
    Org org = org("Settings Ltd");
    JsonNode settings = ok(http().as("GET", "/api/tenant", org.memberToken()));
    assertThat(settings.get("name").asString()).isEqualTo("Settings Ltd");
    assertThat(settings.get("weekStartLocked").asBoolean()).isFalse();
    long version = settings.get("version").asLong();

    String change = settingsBody("Renamed Ltd", "Europe/Budapest", 7, 15, version);
    assertProblem(
        http().json("PUT", "/api/tenant", org.managerToken(), change), 403, "about:blank");

    JsonNode changed = ok(http().json("PUT", "/api/tenant", org.adminToken(), change));
    assertThat(changed.get("name").asString()).isEqualTo("Renamed Ltd");
    assertThat(changed.get("timeZone").asString()).isEqualTo("Europe/Budapest");
    assertThat(changed.get("weekStart").asInt()).isEqualTo(7);
    assertThat(changed.get("roundingMinutes").asInt()).isEqualTo(15);
    assertThat(changed.get("version").asLong()).isEqualTo(version + 1);

    JsonNode audit = audit(org).get(0);
    assertThat(audit.get("action").asString()).isEqualTo("tenant.updated");
    assertThat(audit.get("actorId").asString()).isEqualTo(org.admin().toString());
    assertThat(audit.get("details").get("weekStart").toString()).isEqualTo("[\"1\",\"7\"]");

    // The same version again: someone (here: this admin) changed it in between.
    assertProblem(
        http().json("PUT", "/api/tenant", org.adminToken(), change),
        409,
        "urn:timeledger:problem:stale");
  }

  @Test
  void ofTenEditsOnTheSameVersionAtOnceExactlyOneWins() throws Exception {
    Org org = org("Race Ltd");
    long version = ok(http().as("GET", "/api/tenant", org.adminToken())).get("version").asLong();
    int edits = 10;
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> results = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(edits)) {
      for (int i = 0; i < edits; i++) {
        String body = settingsBody("Race " + i, "UTC", 1, 1, version);
        results.add(
            pool.submit(() -> {
              start.await();
              return http().json("PUT", "/api/tenant", org.adminToken(), body).statusCode();
            }));
      }
      start.countDown();
      List<Integer> statuses = new ArrayList<>();
      for (Future<Integer> result : results) {
        statuses.add(result.get(30, TimeUnit.SECONDS));
      }
      // Whether the second edit is refused by the version check before the update or by the
      // database's version check in the update itself, it is a 409, never a lost update.
      assertThat(statuses).containsOnly(200, 409);
      assertThat(statuses.stream().filter(status -> status == 200)).hasSize(1);
    }
    assertThat(ok(http().as("GET", "/api/tenant", org.adminToken())).get("version").asLong())
        .isEqualTo(version + 1);
  }

  @Test
  void theSettingsAreValidatedPerField() throws SQLException {
    Org org = org("Validation Ltd");
    long version = ok(http().as("GET", "/api/tenant", org.adminToken())).get("version").asLong();
    assertFieldError(
        http()
            .json(
                "PUT", "/api/tenant", org.adminToken(), settingsBody("X", "+02:00", 1, 1, version)),
        400,
        "timeZone");
    assertFieldError(
        http()
            .json("PUT", "/api/tenant", org.adminToken(), settingsBody("X", "UTC", 1, 7, version)),
        400,
        "roundingMinutes");
    assertFieldError(
        http()
            .json("PUT", "/api/tenant", org.adminToken(), settingsBody("X", "UTC", 8, 1, version)),
        400,
        "weekStart");
    assertFieldError(
        http().json("PUT", "/api/tenant", org.adminToken(), "{\"timeZone\":\"UTC\"}"), 400, "name");
  }

  @Test
  void theFirstDayOfTheWeekIsLockedAfterTheFirstSubmittedWeek() throws SQLException {
    Org org = org("Locked Ltd");
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      TestMembers.execute(
          owner,
          org.tenant(),
          """
          insert into timesheets (tenant_id, member_id, week_start, status, submitted_at)
          values (?, ?, date '2026-12-14', 'submitted', now())\
          """,
          org.tenant(),
          org.member());
    }
    JsonNode settings = ok(http().as("GET", "/api/tenant", org.adminToken()));
    assertThat(settings.get("weekStartLocked").asBoolean()).isTrue();
    long version = settings.get("version").asLong();
    assertProblem(
        http()
            .json(
                "PUT",
                "/api/tenant",
                org.adminToken(),
                settingsBody("Locked Ltd", "UTC", 7, 1, version)),
        409,
        "urn:timeledger:problem:week-start-locked");
    // The other settings can still change.
    assertThat(
            ok(http()
                    .json(
                        "PUT",
                        "/api/tenant",
                        org.adminToken(),
                        settingsBody("Locked Ltd", "UTC", 1, 30, version)))
                .get("roundingMinutes")
                .asInt())
        .isEqualTo(30);
  }

  // --- Members -------------------------------------------------------------------------------

  @Test
  void onlyAnAdminSeesAndChangesMembers() throws SQLException {
    Org org = org("Members Ltd");
    assertProblem(http().as("GET", "/api/members", org.managerToken()), 403, "about:blank");
    JsonNode list = ok(http().as("GET", "/api/members", org.adminToken()));
    assertThat(list).hasSize(3);
    assertThat(list.get(0).get("signedIn").asBoolean()).isTrue();

    JsonNode member = ok(http().as("GET", "/api/members/" + org.member(), org.adminToken()));
    JsonNode changed =
        ok(
            http()
                .json(
                    "PUT",
                    "/api/members/" + org.member(),
                    org.adminToken(),
                    memberBody(
                        "New Name", "manager", org.admin(), true, member.get("version").asLong())));
    assertThat(changed.get("role").asString()).isEqualTo("manager");
    assertThat(changed.get("approverId").asString()).isEqualTo(org.admin().toString());
    JsonNode audit = audit(org).get(0);
    assertThat(audit.get("action").asString()).isEqualTo("member.updated");
    assertThat(audit.get("details").get("role").toString()).isEqualTo("[\"member\",\"manager\"]");

    // The new role is in force at the next request: the token carries no role.
    assertThat(http().as("GET", "/api/test-roles/manager", org.memberToken()).statusCode())
        .isEqualTo(200);
  }

  @Test
  void anApproverIsAnActiveAdminOrManagerOfTheTenantAndNotTheMember() throws SQLException {
    Org org = org("Approvers Ltd");
    Org other = org("Other Approvers Ltd");
    long version =
        ok(http().as("GET", "/api/members/" + org.manager(), org.adminToken()))
            .get("version")
            .asLong();
    String path = "/api/members/" + org.manager();
    assertFieldError(
        http()
            .json(
                "PUT",
                path,
                org.adminToken(),
                memberBody("M", "manager", org.manager(), true, version)),
        400,
        "approverId");
    assertFieldError(
        http()
            .json(
                "PUT",
                path,
                org.adminToken(),
                memberBody("M", "manager", org.member(), true, version)),
        400,
        "approverId");
    assertFieldError(
        http()
            .json(
                "PUT",
                path,
                org.adminToken(),
                memberBody("M", "manager", other.admin(), true, version)),
        400,
        "approverId");
    assertFieldError(
        http().json("PUT", path, org.adminToken(), memberBody("M", "owner", null, true, version)),
        400,
        "role");
    // Another tenant's member is not found at all.
    assertProblem(
        http().as("GET", "/api/members/" + other.member(), org.adminToken()), 404, "about:blank");
  }

  @Test
  void theTenantAlwaysKeepsAnActiveAdmin() throws SQLException {
    Org org = org("Last Admin Ltd");
    long version =
        ok(http().as("GET", "/api/members/" + org.admin(), org.adminToken()))
            .get("version")
            .asLong();
    String path = "/api/members/" + org.admin();
    assertProblem(
        http().json("PUT", path, org.adminToken(), memberBody("A", "manager", null, true, version)),
        409,
        "urn:timeledger:problem:last-admin");
    assertProblem(
        http().json("PUT", path, org.adminToken(), memberBody("A", "admin", null, false, version)),
        409,
        "urn:timeledger:problem:last-admin");
    // With a second admin, the first may step down.
    long managerVersion =
        ok(http().as("GET", "/api/members/" + org.manager(), org.adminToken()))
            .get("version")
            .asLong();
    ok(
        http()
            .json(
                "PUT",
                "/api/members/" + org.manager(),
                org.adminToken(),
                memberBody("G", "admin", null, true, managerVersion)));
    assertThat(
            ok(http()
                    .json(
                        "PUT",
                        path,
                        org.adminToken(),
                        memberBody("A", "manager", null, true, version)))
                .get("role")
                .asString())
        .isEqualTo("manager");
  }

  @Test
  void whoCanNoLongerApproveStopsApprovingAndLeading() throws SQLException {
    Org org = org("Demotion Ltd");
    JsonNode project =
        created(
            http()
                .json(
                    "POST",
                    "/api/projects",
                    org.adminToken(),
                    "{\"name\":\"Led\",\"leadId\":\"" + org.manager() + "\"}"));
    long version =
        ok(http().as("GET", "/api/members/" + org.manager(), org.adminToken()))
            .get("version")
            .asLong();
    ok(
        http()
            .json(
                "PUT",
                "/api/members/" + org.manager(),
                org.adminToken(),
                memberBody("G", "member", null, true, version)));

    assertThat(
            ok(http().as("GET", "/api/members/" + org.member(), org.adminToken()))
                .get("approverId")
                .isNull())
        .isTrue();
    JsonNode afterProject = ok(http().as("GET", "/api/projects", org.adminToken())).get(0);
    assertThat(afterProject.get("id").asString()).isEqualTo(project.get("id").asString());
    assertThat(afterProject.get("leadId").isNull()).isTrue();
    assertThat(afterProject.get("version").asLong()).isEqualTo(project.get("version").asLong() + 1);
    List<String> actions = actions(audit(org));
    assertThat(actions).contains("member.approver_cleared", "project.lead_cleared");
  }

  // --- Projects ------------------------------------------------------------------------------

  @Test
  void projectsHaveUniqueNamesAndAManagerOrAdminAsLead() throws SQLException {
    Org org = org("Projects Ltd");
    created(http().json("POST", "/api/projects", org.adminToken(), "{\"name\":\"Website\"}"));
    assertProblem(
        http().json("POST", "/api/projects", org.adminToken(), "{\"name\":\" WEBSITE \"}"),
        409,
        "urn:timeledger:problem:duplicate-name");
    assertFieldError(
        http()
            .json(
                "POST",
                "/api/projects",
                org.adminToken(),
                "{\"name\":\"Other\",\"leadId\":\"" + org.member() + "\"}"),
        400,
        "leadId");
    assertProblem(
        http().json("POST", "/api/projects", org.managerToken(), "{\"name\":\"Mine\"}"),
        403,
        "about:blank");
    assertFieldError(
        http().json("POST", "/api/projects", org.adminToken(), "{\"name\":\"\"}"), 400, "name");
  }

  @Test
  void assignmentsDecideWhoSeesAProjectAndArchivedProjectsTakeNobodyNew() throws SQLException {
    Org org = org("Assignments Ltd");
    Org other = org("Other Assignments Ltd");
    String id =
        created(http().json("POST", "/api/projects", org.adminToken(), "{\"name\":\"Shared\"}"))
            .get("id")
            .asString();
    created(http().json("POST", "/api/projects", org.adminToken(), "{\"name\":\"Hidden\"}"));
    assertThat(ok(http().as("GET", "/api/projects", org.memberToken()))).isEmpty();

    String assign = "/api/projects/" + id + "/members/" + org.member();
    assertThat(http().as("PUT", assign, org.adminToken()).statusCode()).isEqualTo(204);
    assertThat(http().as("PUT", assign, org.adminToken()).statusCode()).isEqualTo(204);
    JsonNode visible = ok(http().as("GET", "/api/projects", org.memberToken()));
    assertThat(visible).hasSize(1);
    assertThat(visible.get(0).get("name").asString()).isEqualTo("Shared");
    assertThat(ok(http().as("GET", "/api/projects", org.adminToken()))).hasSize(2);
    assertThat(ok(http().as("GET", "/api/projects/" + id + "/members", org.adminToken())))
        .hasSize(1);
    // Twice assigned, once audited.
    assertThat(actions(audit(org)).stream().filter("project.member_added"::equals)).hasSize(1);

    // Another tenant's project is not found.
    assertProblem(
        http().as("PUT", "/api/projects/" + id + "/members/" + other.member(), other.adminToken()),
        404,
        "about:blank");

    assertThat(http().as("DELETE", assign, org.adminToken()).statusCode()).isEqualTo(204);
    assertThat(http().as("DELETE", assign, org.adminToken()).statusCode()).isEqualTo(204);
    assertThat(actions(audit(org)).stream().filter("project.member_removed"::equals)).hasSize(1);

    JsonNode project = ok(http().as("GET", "/api/projects", org.adminToken())).get(1);
    ok(
        http()
            .json(
                "PUT",
                "/api/projects/" + id,
                org.adminToken(),
                "{\"name\":\"Shared\",\"archived\":true,\"version\":"
                    + project.get("version").asLong()
                    + "}"));
    assertProblem(
        http().as("PUT", assign, org.adminToken()), 409, "urn:timeledger:problem:project-archived");
  }

  // --- The audit log -------------------------------------------------------------------------

  @Test
  void theAuditLogIsForAdminsNewestFirstAPageAtATime() throws SQLException {
    Org org = org("Audit Ltd");
    for (int i = 1; i <= 5; i++) {
      created(http().json("POST", "/api/projects", org.adminToken(), "{\"name\":\"P" + i + "\"}"));
    }
    assertProblem(http().as("GET", "/api/audit", org.managerToken()), 403, "about:blank");
    assertThat(http().as("GET", "/api/audit?limit=101", org.adminToken()).statusCode())
        .isEqualTo(400);

    List<String> names = new ArrayList<>();
    String path = "/api/audit?limit=2";
    for (int page = 0; page < 10 && path != null; page++) {
      JsonNode body = ok(http().as("GET", path, org.adminToken()));
      body.get("items").forEach(item -> names.add(item.get("details").get("name").asString()));
      JsonNode next = body.get("next");
      path = next.isNull() ? null : "/api/audit?limit=2&before=" + next.asLong();
    }
    // Only this tenant's rows, newest first, each once.
    assertThat(names).containsExactly("P5", "P4", "P3", "P2", "P1");
  }

  // --- Helpers -------------------------------------------------------------------------------

  private JsonNode audit(Org org) {
    return ok(http().as("GET", "/api/audit", org.adminToken())).get("items");
  }

  private static List<String> actions(JsonNode items) {
    List<String> actions = new ArrayList<>();
    items.forEach(item -> actions.add(item.get("action").asString()));
    return actions;
  }

  private static String settingsBody(
      String name, String zone, int weekStart, int rounding, long version) {
    return """
    {"name":"%s","timeZone":"%s","weekStart":%d,"roundingMinutes":%d,"version":%d}\
    """
        .formatted(name, zone, weekStart, rounding, version);
  }

  private static String memberBody(
      String name, String role, UUID approver, boolean active, long version) {
    return """
    {"displayName":"%s","role":"%s","approverId":%s,"active":%s,"version":%d}\
    """
        .formatted(name, role, approver == null ? "null" : "\"" + approver + "\"", active, version);
  }

  private static JsonNode ok(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body());
  }

  private static JsonNode created(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    return JSON.readTree(response.body());
  }

  private static void assertProblem(HttpResponse<String> response, int status, String type) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
    JsonNode problemType = JSON.readTree(response.body()).get("type");
    assertThat(problemType == null ? "about:blank" : problemType.asString()).isEqualTo(type);
  }

  private static void assertFieldError(HttpResponse<String> response, int status, String field) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
    List<String> fields = new ArrayList<>();
    JSON.readTree(response.body())
        .get("errors")
        .forEach(e -> fields.add(e.get("field").asString()));
    assertThat(fields).as(response.body()).contains(field);
  }

  private Http http() {
    return new Http(environment);
  }
}
