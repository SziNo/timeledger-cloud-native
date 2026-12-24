package io.github.szino.timeledger.timesheets;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.LockWaits;
import io.github.szino.timeledger.support.MigratedDatabase;
import io.github.szino.timeledger.support.TestIdentityProvider;
import io.github.szino.timeledger.support.TestMembers;
import io.github.szino.timeledger.tenant.TenantAwareJpaTransactionManager;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Submitting, withdrawing and deciding on weeks (A5a) through the real filters. "Now" is Wednesday
 * 16 December 2026: this week starts on the 14th, last week on the 7th.
 */
@DirtiesContext
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class TimesheetsIT {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();
  static final TestIdentityProvider IDP;

  static final String THIS_WEEK = "2026-12-14";
  static final String LAST_WEEK = "2026-12-07";
  static final String STALE = "urn:timeledger:problem:stale";
  static final String NOT_SUBMITTED = "urn:timeledger:problem:not-submitted";
  static final String WEEK_LOCKED = "urn:timeledger:problem:week-locked";

  static {
    try {
      IDP = new TestIdentityProvider();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @TestConfiguration
  static class FixedClock {
    @Bean
    @Primary
    Clock fixedClock() {
      return Clock.fixed(Instant.parse("2026-12-16T10:00:00Z"), ZoneOffset.UTC);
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
    // Ten requests wait on one row lock at once below, each holding a connection.
    registry.add("timeledger.db.pool-size", () -> 20);
  }

  @AfterAll
  static void stop() {
    IDP.close();
    POSTGRES.stop();
  }

  @Autowired Environment environment;

  /** One signed-in person of a tenant. */
  record Person(UUID id, String token) {}

  /**
   * Two admins; a manager who approves the member; another manager who approves nobody; a second
   * member with no approver. Everyone is on project Alpha.
   */
  record Org(
      UUID tenant,
      Person admin,
      Person admin2,
      Person approver,
      Person otherManager,
      Person member,
      Person member2,
      UUID alpha) {}

  static Org org() throws SQLException {
    String key = UUID.randomUUID().toString().substring(0, 8);
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      UUID tenant = TestMembers.tenant(owner, "Sheets " + key);
      Person admin = person(owner, tenant, key, "a", "admin");
      Person admin2 = person(owner, tenant, key, "b", "admin");
      Person approver = person(owner, tenant, key, "g", "manager");
      Person otherManager = person(owner, tenant, key, "h", "manager");
      Person member = person(owner, tenant, key, "m", "member");
      Person member2 = person(owner, tenant, key, "n", "member");
      TestMembers.execute(
          owner,
          tenant,
          "update members set approver_id = ? where id = ?",
          approver.id(),
          member.id());
      UUID alpha = UUID.randomUUID();
      TestMembers.execute(
          owner,
          tenant,
          "insert into projects (id, tenant_id, name) values (?, ?, 'Alpha')",
          alpha,
          tenant);
      for (Person p : List.of(admin, admin2, approver, otherManager, member, member2)) {
        TestMembers.execute(
            owner,
            tenant,
            "insert into project_members (tenant_id, project_id, member_id) values (?, ?, ?)",
            tenant,
            alpha,
            p.id());
      }
      return new Org(tenant, admin, admin2, approver, otherManager, member, member2, alpha);
    }
  }

  static Person person(Connection owner, UUID tenant, String key, String name, String role)
      throws SQLException {
    String email = name + "@" + key + ".example.com";
    UUID id = TestMembers.add(owner, tenant, email, role, true, name + "-" + key);
    return new Person(id, IDP.token(tenant, name + "-" + key, email));
  }

  // --- Submitting and withdrawing ------------------------------------------------------------

  @Test
  void aSubmittedWeekIsLockedAndWithdrawingOpensItAgain() throws SQLException {
    Org org = org();
    log(org, org.member(), "2026-12-14", 90);
    JsonNode submitted = ok(submit(org.member(), THIS_WEEK));
    assertThat(submitted.get("status").asString()).isEqualTo("submitted");
    assertProblem(logResponse(org, org.member(), "2026-12-15", 30), 409, WEEK_LOCKED);
    // Submitting twice is refused, not repeated.
    assertProblem(submit(org.member(), THIS_WEEK), 409, WEEK_LOCKED);

    JsonNode withdrawn = ok(withdraw(org.member(), THIS_WEEK));
    assertThat(withdrawn.get("status").asString()).isEqualTo("draft");
    assertThat(withdrawn.get("version").asLong()).isEqualTo(submitted.get("version").asLong() + 1);
    log(org, org.member(), "2026-12-15", 30);
    // Nothing to withdraw any more.
    assertProblem(withdraw(org.member(), THIS_WEEK), 409, NOT_SUBMITTED);

    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.audits(owner, org.tenant(), "timesheet.submitted")).isEqualTo(1);
      assertThat(TestMembers.audits(owner, org.tenant(), "timesheet.withdrawn")).isEqualTo(1);
    }
  }

  @Test
  void onlyAStartedWeekCanBeSubmittedAndAnEmptyOneIsFine() throws SQLException {
    Org org = org();
    assertFieldError(submit(org.member(), "2026-12-21"), 400, "weekStart");
    assertFieldError(submit(org.member(), "2026-12-15"), 400, "weekStart");
    // A week with no time (leave) is a finished week too.
    JsonNode empty = ok(submit(org.member(), LAST_WEEK));
    assertThat(empty.get("status").asString()).isEqualTo("submitted");
  }

  @Test
  void aDecidedWeekCannotBeWithdrawn() throws SQLException {
    Org org = org();
    log(org, org.member(), "2026-12-07", 60);
    approve(org.approver(), ok(submit(org.member(), LAST_WEEK)), null);
    assertProblem(withdraw(org.member(), LAST_WEEK), 409, NOT_SUBMITTED);

    log(org, org.member(), "2026-12-14", 60);
    reject(org.approver(), ok(submit(org.member(), THIS_WEEK)), "Wrong project");
    assertProblem(withdraw(org.member(), THIS_WEEK), 409, NOT_SUBMITTED);
  }

  @Test
  void aWeekNeedsSomeoneWhoCanDecide() throws SQLException {
    String key = UUID.randomUUID().toString().substring(0, 8);
    Person soleAdmin;
    Person member;
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      UUID tenant = TestMembers.tenant(owner, "Solo " + key);
      soleAdmin = person(owner, tenant, key, "a", "admin");
      member = person(owner, tenant, key, "m", "member");
    }
    // The A0 known limitation: nobody may decide on the only admin's week.
    assertProblem(submit(soleAdmin, LAST_WEEK), 409, "urn:timeledger:problem:no-approver");
    // A member without an approver goes to the admins.
    ok(submit(member, LAST_WEEK));
  }

  // --- Deciding ------------------------------------------------------------------------------

  @Test
  void theApproverAndTheAdminsDecideAndNobodyElseSeesTheWeek() throws SQLException {
    Org org = org();
    log(org, org.member(), "2026-12-14", 90);
    JsonNode state = ok(submit(org.member(), THIS_WEEK));
    String id = state.get("id").asString();

    // Who sees it waiting.
    assertThat(pendingIds(org.approver())).containsExactly(id);
    assertThat(pendingIds(org.admin())).containsExactly(id);
    assertThat(pendingIds(org.otherManager())).isEmpty();
    assertProblem(http().as("GET", "/api/approvals", org.member().token()), 403, "about:blank");

    // Who reads it: the member, the approver, the admins; others get 404.
    JsonNode sheet = ok(http().as("GET", "/api/timesheets/" + id, org.approver().token()));
    assertThat(sheet.get("totalMinutes").asInt()).isEqualTo(90);
    assertThat(sheet.get("lines").get(0).get("projectName").asString()).isEqualTo("Alpha");
    assertThat(sheet.get("canDecide").asBoolean()).isTrue();
    JsonNode own = ok(http().as("GET", "/api/timesheets/" + id, org.member().token()));
    assertThat(own.get("canDecide").asBoolean()).isFalse();
    ok(http().as("GET", "/api/timesheets/" + id, org.admin2().token()));
    for (Person outsider : List.of(org.otherManager(), org.member2())) {
      assertProblem(
          http().as("GET", "/api/timesheets/" + id, outsider.token()), 404, "about:blank");
    }
    assertProblem(
        http().as("GET", "/api/timesheets/" + UUID.randomUUID(), org.admin().token()),
        404,
        "about:blank");
    // Another manager cannot decide either (they do not see it); a member is not a manager.
    assertProblem(decision(org.otherManager(), id, "approve", state, null), 404, "about:blank");
    assertProblem(decision(org.member2(), id, "approve", state, null), 403, "about:blank");

    // A rejection needs a comment; the member sees it, changes the week and submits again.
    assertFieldError(decision(org.approver(), id, "reject", state, "  "), 400, "comment");
    reject(org.approver(), state, "Tuesday is missing");
    JsonNode week = ok(http().as("GET", "/api/weeks/" + THIS_WEEK, org.member().token()));
    assertThat(week.get("status").asString()).isEqualTo("rejected");
    assertThat(week.get("comment").asString()).isEqualTo("Tuesday is missing");
    log(org, org.member(), "2026-12-15", 60);
    JsonNode again = ok(submit(org.member(), THIS_WEEK));
    // Submitting again clears the old decision (the audit log keeps it).
    JsonNode resubmitted = ok(http().as("GET", "/api/timesheets/" + id, org.approver().token()));
    assertThat(resubmitted.get("comment").isNull()).isTrue();
    assertThat(resubmitted.get("decidedBy").isNull()).isTrue();

    // An admin approves (the fallback); approved is final.
    JsonNode approved = approve(org.admin(), again, "Thanks");
    assertThat(approved.get("status").asString()).isEqualTo("approved");
    JsonNode decided = ok(http().as("GET", "/api/timesheets/" + id, org.member().token()));
    assertThat(decided.get("decidedBy").asString()).isNotBlank();
    assertThat(decided.get("comment").asString()).isEqualTo("Thanks");
    assertThat(pendingIds(org.approver())).isEmpty();
    assertProblem(decision(org.approver(), id, "reject", approved, "No"), 409, NOT_SUBMITTED);
    assertProblem(logResponse(org, org.member(), "2026-12-16", 30), 409, WEEK_LOCKED);

    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.audits(owner, org.tenant(), "timesheet.rejected")).isEqualTo(1);
      assertThat(TestMembers.audits(owner, org.tenant(), "timesheet.approved")).isEqualTo(1);
    }
  }

  @Test
  void nobodyDecidesOnTheirOwnWeek() throws SQLException {
    Org org = org();
    JsonNode managers = ok(submit(org.approver(), LAST_WEEK));
    String managerWeek = managers.get("id").asString();
    assertProblem(
        decision(org.approver(), managerWeek, "approve", managers, null), 403, "about:blank");
    assertThat(pendingIds(org.approver())).isEmpty();

    JsonNode admins = ok(submit(org.admin(), LAST_WEEK));
    String adminWeek = admins.get("id").asString();
    assertProblem(decision(org.admin(), adminWeek, "approve", admins, null), 403, "about:blank");
    assertThat(pendingIds(org.admin())).containsExactly(managerWeek);
    approve(org.admin2(), admins, null);
    approve(org.admin(), managers, null);
  }

  @Test
  void aDecisionNamesTheVersionItWasMadeOn() throws SQLException {
    Org org = org();
    log(org, org.member(), "2026-12-14", 60);
    JsonNode first = ok(submit(org.member(), THIS_WEEK));
    // The member withdraws, changes the week and submits again: the approver's page is old.
    ok(withdraw(org.member(), THIS_WEEK));
    log(org, org.member(), "2026-12-15", 480);
    JsonNode second = ok(submit(org.member(), THIS_WEEK));
    assertProblem(
        decision(org.approver(), first.get("id").asString(), "approve", first, null), 409, STALE);
    approve(org.approver(), second, null);
  }

  /**
   * Nine approvals and a withdrawal that all read the week as "submitted" before any of them
   * writes: the test holds the row's lock until all ten wait for it, so the race is certain, not
   * left to timing. Exactly one may change the week.
   */
  @Test
  void ofTenChangesThatAllReadTheSameWeekExactlyOneWins() throws Exception {
    Org org = org();
    log(org, org.member(), "2026-12-14", 60);
    JsonNode state = ok(submit(org.member(), THIS_WEEK));
    String id = state.get("id").asString();
    List<Future<Integer>> results = new ArrayList<>();
    try (Connection holder = MigratedDatabase.asOwner(POSTGRES);
        Connection watcher = MigratedDatabase.asAdministrator(POSTGRES);
        ExecutorService pool = Executors.newFixedThreadPool(10)) {
      holder.setAutoCommit(false);
      TenantAwareJpaTransactionManager.setTenant(holder, org.tenant());
      try (PreparedStatement lock =
          holder.prepareStatement("select id from timesheets where id = ? for update")) {
        lock.setObject(1, UUID.fromString(id));
        lock.executeQuery().close();
      }
      for (int i = 0; i < 9; i++) {
        Person decider = List.of(org.approver(), org.admin(), org.admin2()).get(i % 3);
        results.add(pool.submit(() -> decision(decider, id, "approve", state, null).statusCode()));
      }
      results.add(pool.submit(() -> withdraw(org.member(), THIS_WEEK).statusCode()));
      assertThat(LockWaits.await(watcher, 10, Duration.ofSeconds(20))).isTrue();
      holder.commit();

      List<Integer> statuses = new ArrayList<>();
      for (Future<Integer> result : results) {
        statuses.add(result.get(30, TimeUnit.SECONDS));
      }
      assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
      assertThat(statuses).filteredOn(s -> s == 409).hasSize(9);
    }
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      long changes =
          TestMembers.audits(owner, org.tenant(), "timesheet.approved")
              + TestMembers.audits(owner, org.tenant(), "timesheet.withdrawn");
      assertThat(changes).isEqualTo(1);
    }
  }

  @Test
  void aDeactivatedMembersSubmittedWeekCanStillBeDecided() throws SQLException {
    Org org = org();
    log(org, org.member(), "2026-12-07", 60);
    JsonNode state = ok(submit(org.member(), LAST_WEEK));
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      TestMembers.execute(
          owner, org.tenant(), "update members set active = false where id = ?", org.member().id());
    }
    approve(org.approver(), state, null);
  }

  // --- Helpers -------------------------------------------------------------------------------

  private void log(Org org, Person person, String date, int minutes) {
    HttpResponse<String> response = logResponse(org, person, date, minutes);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
  }

  private HttpResponse<String> logResponse(Org org, Person person, String date, int minutes) {
    String body =
        "{\"projectId\":\"%s\",\"date\":\"%s\",\"minutes\":%d}"
            .formatted(org.alpha(), date, minutes);
    return http().json("POST", "/api/entries", person.token(), body);
  }

  private HttpResponse<String> submit(Person person, String week) {
    return http().as("POST", "/api/weeks/" + week + "/submit", person.token());
  }

  private HttpResponse<String> withdraw(Person person, String week) {
    return http().as("POST", "/api/weeks/" + week + "/withdraw", person.token());
  }

  private HttpResponse<String> decision(
      Person decider,
      String id,
      String what,
      JsonNode state,
      @org.jspecify.annotations.Nullable String comment) {
    var body = JSON.createObjectNode();
    body.put("version", state.get("version").asLong());
    if (comment != null) {
      body.put("comment", comment);
    }
    return http()
        .json("POST", "/api/timesheets/" + id + "/" + what, decider.token(), body.toString());
  }

  private JsonNode approve(
      Person decider, JsonNode state, @org.jspecify.annotations.Nullable String comment) {
    return ok(decision(decider, state.get("id").asString(), "approve", state, comment));
  }

  private JsonNode reject(Person decider, JsonNode state, String comment) {
    return ok(decision(decider, state.get("id").asString(), "reject", state, comment));
  }

  private List<String> pendingIds(Person person) {
    List<String> ids = new ArrayList<>();
    ok(http().as("GET", "/api/approvals", person.token()))
        .forEach(p -> ids.add(p.get("id").asString()));
    return ids;
  }

  private static JsonNode ok(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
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
