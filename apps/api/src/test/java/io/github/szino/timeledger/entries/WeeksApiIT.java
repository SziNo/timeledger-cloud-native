package io.github.szino.timeledger.entries;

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
import java.time.LocalDate;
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
 * A member's week through the real filters (A4b). "Now" is Wednesday 16 December 2026, 10:00 UTC:
 * this week starts on Monday the 14th, last week on the 7th. Each test makes its own tenant.
 */
@DirtiesContext
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class WeeksApiIT {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();
  static final TestIdentityProvider IDP;

  static final String THIS_WEEK = "2026-12-14";
  static final String LAST_WEEK = "2026-12-07";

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

  /**
   * A tenant with 15-minute rounding; a member on projects Alpha and Beta, not on Gamma; another
   * member on Alpha.
   */
  record Team(
      UUID tenant,
      UUID member,
      String token,
      String otherToken,
      UUID alpha,
      UUID beta,
      UUID gamma) {}

  static Team team() throws SQLException {
    String key = UUID.randomUUID().toString().substring(0, 8);
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      UUID tenant = TestMembers.tenant(owner, "Weeks " + key);
      TestMembers.execute(owner, tenant, "update tenants set rounding_minutes = 15");
      UUID member =
          TestMembers.add(owner, tenant, "m@" + key + ".example.com", "member", true, "m-" + key);
      UUID other =
          TestMembers.add(owner, tenant, "o@" + key + ".example.com", "member", true, "o-" + key);
      UUID alpha = project(owner, tenant, "Alpha", member, other);
      UUID beta = project(owner, tenant, "Beta", member);
      UUID gamma = project(owner, tenant, "Gamma", other);
      return new Team(
          tenant,
          member,
          IDP.token(tenant, "m-" + key, "m@" + key + ".example.com"),
          IDP.token(tenant, "o-" + key, "o@" + key + ".example.com"),
          alpha,
          beta,
          gamma);
    }
  }

  static UUID project(Connection owner, UUID tenant, String name, UUID... members)
      throws SQLException {
    UUID id = UUID.randomUUID();
    TestMembers.execute(
        owner,
        tenant,
        "insert into projects (id, tenant_id, name) values (?, ?, ?)",
        id,
        tenant,
        name);
    for (UUID member : members) {
      TestMembers.execute(
          owner,
          tenant,
          "insert into project_members (tenant_id, project_id, member_id) values (?, ?, ?)",
          tenant,
          id,
          member);
    }
    return id;
  }

  // --- The week view and saving --------------------------------------------------------------

  @Test
  void anEmptyWeekIsADraftWithSevenDaysAndTheMembersOpenProjects() throws SQLException {
    Team team = team();
    JsonNode week = ok(http().as("GET", "/api/weeks/" + THIS_WEEK, team.token()));
    assertThat(week.get("status").asString()).isEqualTo("draft");
    assertThat(week.get("editable").asBoolean()).isTrue();
    assertThat(week.get("days")).hasSize(7);
    assertThat(week.get("totalMinutes").asInt()).isZero();
    assertThat(names(week.get("projects"))).containsExactly("Alpha", "Beta");
    // An archived project takes no new time, so the week does not offer it.
    archive(team, team.beta());
    week = ok(http().as("GET", "/api/weeks/" + THIS_WEEK, team.token()));
    assertThat(names(week.get("projects"))).containsExactly("Alpha");

    // Not the first day of the tenant's week (Monday).
    assertFieldError(http().as("GET", "/api/weeks/2026-12-15", team.token()), 400, "weekStart");
  }

  @Test
  void anEntryIsRoundedOnSaveAndCountsInItsDay() throws SQLException {
    Team team = team();
    // 15-minute units: 7 is at least one unit, 23 is past half way (22.5), 22 is not.
    assertThat(create(team, team.alpha(), "2026-12-14", 7, "a").get("minutes").asInt())
        .isEqualTo(15);
    assertThat(create(team, team.beta(), "2026-12-14", 23, "").get("minutes").asInt())
        .isEqualTo(30);
    assertThat(create(team, team.alpha(), "2026-12-15", 22, "").get("minutes").asInt())
        .isEqualTo(15);

    JsonNode week = ok(http().as("GET", "/api/weeks/" + THIS_WEEK, team.token()));
    assertThat(week.get("entries")).hasSize(3);
    assertThat(week.get("days").get(0).get("minutes").asInt()).isEqualTo(45);
    assertThat(week.get("days").get(1).get("minutes").asInt()).isEqualTo(15);
    assertThat(week.get("totalMinutes").asInt()).isEqualTo(60);
    // The other member sees none of it.
    JsonNode others = ok(http().as("GET", "/api/weeks/" + THIS_WEEK, team.otherToken()));
    assertThat(others.get("entries")).isEmpty();

    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.audits(owner, team.tenant(), "entry.created")).isEqualTo(3);
    }
  }

  @Test
  void anEntryNeedsAValidDateAndAnOpenProjectOfTheMember() throws SQLException {
    Team team = team();
    // Sunday of this week is fine; Monday of next week is the future.
    create(team, team.alpha(), "2026-12-20", 60, "");
    assertFieldError(post(team, team.alpha(), "2026-12-21", 60, ""), 400, "date");
    // Not on the project, or a project of another tenant: the same answer.
    assertFieldError(post(team, team.gamma(), "2026-12-14", 60, ""), 400, "projectId");
    assertFieldError(post(team, UUID.randomUUID(), "2026-12-14", 60, ""), 400, "projectId");
    // Archived: no new time.
    archive(team, team.beta());
    assertProblem(
        post(team, team.beta(), "2026-12-14", 60, ""),
        409,
        "urn:timeledger:problem:project-archived");
    // The field checks.
    assertFieldError(post(team, team.alpha(), "2026-12-14", 0, ""), 400, "minutes");
    assertFieldError(post(team, team.alpha(), "2026-12-14", 1441, ""), 400, "minutes");
    assertFieldError(post(team, team.alpha(), "2026-12-14", 60, "x".repeat(501)), 400, "note");
  }

  @Test
  void aDayHasAtMost24Hours() throws SQLException {
    Team team = team();
    create(team, team.alpha(), "2026-12-14", 1440, "");
    assertProblem(
        post(team, team.beta(), "2026-12-14", 1, ""), 409, "urn:timeledger:problem:day-full");
    // The next day is free.
    create(team, team.beta(), "2026-12-15", 1, "");
  }

  /**
   * Ten saves of 180 minutes on one day, all reading the day before any writes: the test holds the
   * week's timesheet row until all ten wait for it. With the lock in the code, they then go one by
   * one and exactly eight fit in 1,440 minutes. Without it, nobody waits, all ten read an empty day
   * and all ten are saved.
   */
  @Test
  void tenSavesAtOnceNeverPass24HoursOnADay() throws Exception {
    Team team = team();
    // The week's row exists already, so the saves meet only at its lock (FOR UPDATE).
    create(team, team.alpha(), "2026-12-15", 60, "");
    List<Future<Integer>> results = new ArrayList<>();
    try (Connection holder = MigratedDatabase.asOwner(POSTGRES);
        Connection watcher = MigratedDatabase.asAdministrator(POSTGRES);
        ExecutorService pool = Executors.newFixedThreadPool(10)) {
      holder.setAutoCommit(false);
      TenantAwareJpaTransactionManager.setTenant(holder, team.tenant());
      try (PreparedStatement lock =
          holder.prepareStatement(
              "select id from timesheets where member_id = ? and week_start = ? for update")) {
        lock.setObject(1, team.member());
        lock.setObject(2, LocalDate.parse(THIS_WEEK));
        lock.executeQuery().close();
      }
      for (int i = 0; i < 10; i++) {
        results.add(
            pool.submit(() -> post(team, team.alpha(), "2026-12-14", 180, "").statusCode()));
      }
      // If the code took no lock, nobody waits: give up after a while and let the count decide.
      LockWaits.await(watcher, 10, Duration.ofSeconds(10));
      holder.commit();
      int saved = 0;
      int full = 0;
      for (Future<Integer> result : results) {
        int status = result.get(30, TimeUnit.SECONDS);
        if (status == 201) {
          saved++;
        } else if (status == 409) {
          full++;
        }
      }
      // 8 × 180 = 1440 minutes: the ninth and tenth would pass the day.
      assertThat(saved).isEqualTo(8);
      assertThat(full).isEqualTo(2);
    }
    JsonNode week = ok(http().as("GET", "/api/weeks/" + THIS_WEEK, team.token()));
    assertThat(week.get("days").get(0).get("minutes").asInt()).isEqualTo(1440);
  }

  @Test
  void anEntryIsChangedAndDeletedWithItsVersionByItsMemberOnly() throws SQLException {
    Team team = team();
    JsonNode entry = create(team, team.alpha(), "2026-12-14", 60, "first");
    String id = entry.get("id").asString();
    long version = entry.get("version").asLong();

    JsonNode changed = ok(put(team.token(), id, team.beta(), "2026-12-16", 50, "moved", version));
    assertThat(changed.get("minutes").asInt()).isEqualTo(45);
    assertThat(changed.get("projectName").asString()).isEqualTo("Beta");
    assertThat(changed.get("version").asLong()).isEqualTo(version + 1);
    // The old version again: changed in between.
    assertProblem(
        put(team.token(), id, team.alpha(), "2026-12-16", 60, "", version),
        409,
        "urn:timeledger:problem:stale");
    // Only inside its week.
    assertFieldError(
        put(team.token(), id, team.beta(), "2026-12-13", 60, "", version + 1), 400, "date");
    // Another member's entry does not exist for them.
    assertProblem(
        put(team.otherToken(), id, team.alpha(), "2026-12-16", 60, "", version + 1),
        404,
        "about:blank");
    assertProblem(
        http().as("DELETE", "/api/entries/" + id + "?version=" + (version + 1), team.otherToken()),
        404,
        "about:blank");

    assertProblem(
        http().as("DELETE", "/api/entries/" + id + "?version=" + version, team.token()),
        409,
        "urn:timeledger:problem:stale");
    assertThat(
            http()
                .as("DELETE", "/api/entries/" + id + "?version=" + (version + 1), team.token())
                .statusCode())
        .isEqualTo(204);
    assertThat(ok(http().as("GET", "/api/weeks/" + THIS_WEEK, team.token())).get("entries"))
        .isEmpty();
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.audits(owner, team.tenant(), "entry.updated")).isEqualTo(1);
      assertThat(TestMembers.audits(owner, team.tenant(), "entry.deleted")).isEqualTo(1);
    }
  }

  @Test
  void aSubmittedWeekIsReadOnlyAndARejectedOneOpensAgain() throws SQLException {
    Team team = team();
    JsonNode entry = create(team, team.alpha(), "2026-12-14", 60, "");
    String id = entry.get("id").asString();
    long version = entry.get("version").asLong();
    setStatus(team, "submitted");

    String locked = "urn:timeledger:problem:week-locked";
    assertProblem(post(team, team.alpha(), "2026-12-15", 60, ""), 409, locked);
    assertProblem(put(team.token(), id, team.alpha(), "2026-12-14", 30, "", version), 409, locked);
    assertProblem(
        http().as("DELETE", "/api/entries/" + id + "?version=" + version, team.token()),
        409,
        locked);
    assertProblem(
        http().as("POST", "/api/weeks/" + THIS_WEEK + "/copy-previous", team.token()), 409, locked);
    JsonNode week = ok(http().as("GET", "/api/weeks/" + THIS_WEEK, team.token()));
    assertThat(week.get("editable").asBoolean()).isFalse();

    setStatus(team, "rejected");
    ok(put(team.token(), id, team.alpha(), "2026-12-14", 30, "", version));
  }

  // --- Copying last week ---------------------------------------------------------------------

  @Test
  void copyingLastWeekTakesProjectAndMinutesOnlyAndNeverOverwrites() throws SQLException {
    Team team = team();
    // Last week: Alpha on Monday (exists this week too), Alpha on Tuesday, Beta on Tuesday
    // (archived below), Alpha on Thursday (this Thursday is after "now", still this week),
    // and a note on each.
    create(team, team.alpha(), "2026-12-07", 120, "planning");
    create(team, team.alpha(), "2026-12-08", 60, "review");
    create(team, team.beta(), "2026-12-08", 30, "beta");
    create(team, team.alpha(), "2026-12-10", 15, "later");
    JsonNode mine = create(team, team.alpha(), "2026-12-14", 15, "mine");
    archive(team, team.beta());

    JsonNode copied =
        ok(http().as("POST", "/api/weeks/" + THIS_WEEK + "/copy-previous", team.token()));
    List<String> created = new ArrayList<>();
    copied
        .get("created")
        .forEach(e -> {
          assertThat(e.get("note").asString()).isEmpty();
          created.add(e.get("date").asString() + " " + e.get("minutes").asInt());
        });
    assertThat(created).containsExactly("2026-12-15 60", "2026-12-17 15");
    List<String> skipped = new ArrayList<>();
    copied
        .get("skipped")
        .forEach(s -> skipped.add(s.get("date").asString() + " " + s.get("reason").asString()));
    assertThat(skipped)
        .containsExactlyInAnyOrder("2026-12-14 exists", "2026-12-15 project-unavailable");

    // The entry that was there is unchanged.
    JsonNode week = ok(http().as("GET", "/api/weeks/" + THIS_WEEK, team.token()));
    JsonNode monday = week.get("entries").get(0);
    assertThat(monday.get("id").asString()).isEqualTo(mine.get("id").asString());
    assertThat(monday.get("minutes").asInt()).isEqualTo(15);
    assertThat(monday.get("note").asString()).isEqualTo("mine");

    // Again: everything exists now.
    JsonNode again =
        ok(http().as("POST", "/api/weeks/" + THIS_WEEK + "/copy-previous", team.token()));
    assertThat(again.get("created")).isEmpty();
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      assertThat(TestMembers.audits(owner, team.tenant(), "week.copied")).isEqualTo(1);
    }
  }

  @Test
  void copyingIntoNextWeekSkipsTheFuture() throws SQLException {
    Team team = team();
    create(team, team.alpha(), "2026-12-14", 60, "");
    JsonNode copied = ok(http().as("POST", "/api/weeks/2026-12-21/copy-previous", team.token()));
    assertThat(copied.get("created")).isEmpty();
    assertThat(copied.get("skipped").get(0).get("reason").asString()).isEqualTo("future");
  }

  // --- Helpers -------------------------------------------------------------------------------

  private JsonNode create(Team team, UUID project, String date, int minutes, String note) {
    HttpResponse<String> response = post(team, project, date, minutes, note);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    return JSON.readTree(response.body());
  }

  private HttpResponse<String> post(
      Team team, UUID project, String date, int minutes, String note) {
    return http()
        .json("POST", "/api/entries", team.token(), body(project, date, minutes, note, null));
  }

  private HttpResponse<String> put(
      String token, String id, UUID project, String date, int minutes, String note, long version) {
    return http()
        .json("PUT", "/api/entries/" + id, token, body(project, date, minutes, note, version));
  }

  private static String body(
      UUID project,
      String date,
      int minutes,
      String note,
      @org.jspecify.annotations.Nullable Long version) {
    var node = JSON.createObjectNode();
    node.put("projectId", project.toString());
    node.put("date", date);
    node.put("minutes", minutes);
    node.put("note", note);
    if (version != null) {
      node.put("version", version);
    }
    return node.toString();
  }

  private static void archive(Team team, UUID project) throws SQLException {
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      TestMembers.execute(
          owner, team.tenant(), "update projects set archived = true where id = ?", project);
    }
  }

  private static void setStatus(Team team, String status) throws SQLException {
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      TestMembers.execute(
          owner,
          team.tenant(),
          "update timesheets set status = ? where member_id = ? and week_start = date '"
              + THIS_WEEK
              + "'",
          status,
          team.member());
    }
  }

  private static List<String> names(JsonNode projects) {
    List<String> names = new ArrayList<>();
    projects.forEach(p -> names.add(p.get("name").asString()));
    return names;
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
