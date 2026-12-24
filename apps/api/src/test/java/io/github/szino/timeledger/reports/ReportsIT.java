package io.github.szino.timeledger.reports;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.MigratedDatabase;
import io.github.szino.timeledger.support.TestIdentityProvider;
import io.github.szino.timeledger.support.TestMembers;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * The reports and the CSV export (A5b) through the real filters. Each test makes its own tenant
 * with this data (minutes; weeks of 30 November, 7 and 14 December 2026):
 *
 * <pre>
 * Mia (member, approved by Gabor)  Alpha 120 (approved)  Alpha 60, Beta 30 (submitted)  Alpha 90 (draft)
 * Nora (member, no approver)                             Beta 45 (rejected)             Alpha 15 (draft)
 * Gabor (manager, leads Beta)                            Alpha 240 (draft)
 * Hanna (manager, leads Gamma)                           Gamma 60 (approved)
 * Ada (admin)
 * </pre>
 *
 * In all 660: draft 345, submitted 90, approved 180, rejected 45.
 */
@DirtiesContext
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class ReportsIT {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();
  static final TestIdentityProvider IDP;
  static final String PERIOD = "from=2026-11-30&to=2026-12-20";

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

  record Person(UUID id, String token) {}

  record Org(
      UUID tenant,
      Person ada,
      Person gabor,
      Person hanna,
      Person mia,
      Person nora,
      UUID alpha,
      UUID beta,
      UUID gamma) {}

  static Org org() throws SQLException {
    String key = UUID.randomUUID().toString().substring(0, 8);
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      UUID tenant = TestMembers.tenant(owner, "Reports " + key);
      Person ada = person(owner, tenant, key, "Ada", "admin");
      Person gabor = person(owner, tenant, key, "Gabor", "manager");
      Person hanna = person(owner, tenant, key, "Hanna", "manager");
      Person mia = person(owner, tenant, key, "Mia", "member");
      Person nora = person(owner, tenant, key, "Nora", "member");
      TestMembers.execute(
          owner, tenant, "update members set approver_id = ? where id = ?", gabor.id(), mia.id());
      UUID alpha = project(owner, tenant, "Alpha", null);
      UUID beta = project(owner, tenant, "Beta", gabor.id());
      UUID gamma = project(owner, tenant, "Gamma", hanna.id());

      UUID mia1 = week(owner, tenant, mia, "2026-11-30", "approved", ada);
      entry(owner, tenant, mia1, mia, alpha, "2026-12-01", 120, "Planning");
      UUID mia2 = week(owner, tenant, mia, "2026-12-07", "submitted", null);
      entry(
          owner, tenant, mia2, mia, alpha, "2026-12-08", 60, "=HYPERLINK(\"http://example.com\")");
      entry(owner, tenant, mia2, mia, beta, "2026-12-09", 30, "");
      UUID mia3 = week(owner, tenant, mia, "2026-12-14", "draft", null);
      entry(owner, tenant, mia3, mia, alpha, "2026-12-14", 90, "");
      UUID nora2 = week(owner, tenant, nora, "2026-12-07", "rejected", ada);
      entry(owner, tenant, nora2, nora, beta, "2026-12-08", 45, "Fix, \"later\"");
      UUID nora3 = week(owner, tenant, nora, "2026-12-14", "draft", null);
      entry(owner, tenant, nora3, nora, alpha, "2026-12-15", 15, "");
      UUID gabor2 = week(owner, tenant, gabor, "2026-12-07", "draft", null);
      entry(owner, tenant, gabor2, gabor, alpha, "2026-12-10", 240, "");
      UUID hanna2 = week(owner, tenant, hanna, "2026-12-07", "approved", ada);
      entry(owner, tenant, hanna2, hanna, gamma, "2026-12-11", 60, "");
      // Outside the period: never counted.
      UUID mia0 = week(owner, tenant, mia, "2026-11-23", "approved", ada);
      entry(owner, tenant, mia0, mia, alpha, "2026-11-27", 999, "");
      return new Org(tenant, ada, gabor, hanna, mia, nora, alpha, beta, gamma);
    }
  }

  static Person person(Connection owner, UUID tenant, String key, String name, String role)
      throws SQLException {
    String email = name.toLowerCase(java.util.Locale.ROOT) + "@" + key + ".example.com";
    UUID id = TestMembers.add(owner, tenant, email, role, true, name + "-" + key);
    TestMembers.execute(
        owner, tenant, "update members set display_name = ? where id = ?", name, id);
    return new Person(id, IDP.token(tenant, name + "-" + key, email));
  }

  static UUID project(Connection owner, UUID tenant, String name, UUID lead) throws SQLException {
    UUID id = UUID.randomUUID();
    TestMembers.execute(
        owner,
        tenant,
        "insert into projects (id, tenant_id, name, lead_id) values (?, ?, ?, ?)",
        id,
        tenant,
        name,
        lead);
    return id;
  }

  static UUID week(
      Connection owner, UUID tenant, Person member, String start, String status, Person decider)
      throws SQLException {
    UUID id = UUID.randomUUID();
    TestMembers.execute(
        owner,
        tenant,
        "insert into timesheets (id, tenant_id, member_id, week_start, status, decided_by)"
            + " values (?, ?, ?, ?, ?, ?)",
        id,
        tenant,
        member.id(),
        LocalDate.parse(start),
        status,
        decider == null ? null : decider.id());
    return id;
  }

  static void entry(
      Connection owner,
      UUID tenant,
      UUID sheet,
      Person member,
      UUID project,
      String date,
      int minutes,
      String note)
      throws SQLException {
    TestMembers.execute(
        owner,
        tenant,
        "insert into time_entries (tenant_id, timesheet_id, member_id, project_id, entry_date,"
            + " minutes, note) values (?, ?, ?, ?, ?, ?, ?)",
        tenant,
        sheet,
        member.id(),
        project,
        LocalDate.parse(date),
        (short) minutes,
        note);
  }

  // --- The scope: one test per role ----------------------------------------------------------

  @Test
  void anAdminSeesEverythingWithTheTotalPerState() throws SQLException {
    Org org = org();
    JsonNode report = report(org.ada(), PERIOD);
    assertThat(report.get("total").get("minutes").asInt()).isEqualTo(660);
    assertThat(states(report.get("total"))).isEqualTo(states(345, 90, 180, 45));
    // By project, ordered by name.
    assertThat(rows(report)).containsExactly("Alpha 525", "Beta 75", "Gamma 60");
    assertThat(states(report.get("rows").get(0))).isEqualTo(states(345, 60, 120, 0));
  }

  @Test
  void aMemberSeesOnlyTheirOwnTime() throws SQLException {
    Org org = org();
    JsonNode report = report(org.mia(), PERIOD + "&groupBy=member");
    assertThat(rows(report)).containsExactly("Mia 300");
    // Asking for someone else's time finds nothing.
    JsonNode other = report(org.mia(), PERIOD + "&memberId=" + org.nora().id());
    assertThat(other.get("total").get("minutes").asInt()).isZero();
  }

  @Test
  void aManagerSeesTheirOwnTheirLedProjectsAndThePeopleTheyApprove() throws SQLException {
    Org org = org();
    // Gabor: his own 240, Mia (he approves her) 300, Nora's 45 on Beta (he leads it);
    // not Nora's Alpha, not Hanna.
    JsonNode gabor = report(org.gabor(), PERIOD + "&groupBy=member");
    assertThat(rows(gabor)).containsExactly("Gabor 240", "Mia 300", "Nora 45");
    assertThat(gabor.get("total").get("minutes").asInt()).isEqualTo(585);
    // Hanna: her own time on Gamma, which she leads.
    assertThat(rows(report(org.hanna(), PERIOD + "&groupBy=member"))).containsExactly("Hanna 60");
  }

  // --- Filters and grouping ------------------------------------------------------------------

  @Test
  void theStateFilterLeavesStatesOutAndTheTotalsFollow() throws SQLException {
    Org org = org();
    JsonNode report = report(org.ada(), PERIOD + "&status=approved&status=submitted");
    assertThat(report.get("total").get("minutes").asInt()).isEqualTo(270);
    assertThat(states(report.get("total"))).isEqualTo(states(0, 90, 180, 0));
    assertThat(report.get("states").toString()).isEqualTo("[\"submitted\",\"approved\"]");
    // The comma form works too.
    assertThat(
            report(org.ada(), PERIOD + "&status=rejected,draft")
                .get("total")
                .get("minutes")
                .asInt())
        .isEqualTo(390);
  }

  @Test
  void aReportGroupsByWeekAndFiltersByProject() throws SQLException {
    Org org = org();
    assertThat(rows(report(org.ada(), PERIOD + "&groupBy=week")))
        .containsExactly("2026-11-30 120", "2026-12-07 435", "2026-12-14 105");
    JsonNode beta = report(org.ada(), PERIOD + "&groupBy=member&projectId=" + org.beta());
    assertThat(rows(beta)).containsExactly("Mia 30", "Nora 45");
  }

  @Test
  void theInputIsChecked() throws SQLException {
    Org org = org();
    assertFieldError(get(org.ada(), "/api/reports?from=2026-12-20&to=2026-12-01"), "to");
    // A year at most: 366 days are fine, 367 are not.
    assertThat(get(org.ada(), "/api/reports?from=2026-01-01&to=2027-01-01").statusCode())
        .isEqualTo(200);
    assertFieldError(get(org.ada(), "/api/reports?from=2026-01-01&to=2027-01-02"), "to");
    assertFieldError(get(org.ada(), "/api/reports?" + PERIOD + "&status=lost"), "status");
    assertFieldError(get(org.ada(), "/api/reports?" + PERIOD + "&groupBy=day"), "groupBy");
    assertFieldError(
        get(org.ada(), "/api/reports/entries.csv?" + PERIOD + "&status=lost"), "status");
    HttpResponse<String> missing = get(org.ada(), "/api/reports?from=2026-12-01");
    assertThat(missing.statusCode()).isEqualTo(400);
    assertThat(missing.headers().firstValue("Content-Type")).hasValue("application/problem+json");
  }

  // --- The CSV export ------------------------------------------------------------------------

  @Test
  void theCsvHasOneLinePerEntryGuardedQuotedAndWithoutALocale() throws SQLException {
    Org org = org();
    HttpResponse<String> response = get(org.ada(), "/api/reports/entries.csv?" + PERIOD);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Content-Type").orElseThrow())
        .startsWithIgnoringCase("text/csv")
        .containsIgnoringCase("charset=UTF-8");
    assertThat(response.headers().firstValue("Content-Disposition"))
        .hasValue("attachment; filename=\"timeledger-2026-11-30-2026-12-20.csv\"");

    String body = response.body();
    assertThat(body).startsWith("\uFEFF");
    List<String> lines = List.of(body.substring(1).split("\r\n", -1));
    assertThat(lines.getLast()).isEmpty();
    assertThat(lines)
        .containsExactly(
            "date,week_start,member,project,status,minutes,hours,note",
            "2026-12-01,2026-11-30,Mia,Alpha,approved,120,2.00,Planning",
            "2026-12-08,2026-12-07,Mia,Alpha,submitted,60,1.00,"
                + "\"'=HYPERLINK(\"\"http://example.com\"\")\"",
            "2026-12-08,2026-12-07,Nora,Beta,rejected,45,0.75,\"Fix, \"\"later\"\"\"",
            "2026-12-09,2026-12-07,Mia,Beta,submitted,30,0.50,",
            "2026-12-10,2026-12-07,Gabor,Alpha,draft,240,4.00,",
            "2026-12-11,2026-12-07,Hanna,Gamma,approved,60,1.00,",
            "2026-12-14,2026-12-14,Mia,Alpha,draft,90,1.50,",
            "2026-12-15,2026-12-14,Nora,Alpha,draft,15,0.25,",
            "");
  }

  @Test
  void theCsvFollowsTheScopeAndTheFilters() throws SQLException {
    Org org = org();
    String mine = get(org.mia(), "/api/reports/entries.csv?" + PERIOD).body();
    assertThat(mine.lines().skip(1).toList())
        .hasSize(4)
        .allSatisfy(line -> assertThat(line).contains(",Mia,"));
    String approved =
        get(org.ada(), "/api/reports/entries.csv?" + PERIOD + "&status=approved").body();
    assertThat(approved.lines().skip(1).toList()).hasSize(2);
  }

  // --- Helpers -------------------------------------------------------------------------------

  private JsonNode report(Person person, String query) {
    HttpResponse<String> response = get(person, "/api/reports?" + query);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body());
  }

  private HttpResponse<String> get(Person person, String path) {
    return new Http(environment).as("GET", path, person.token());
  }

  private static List<String> rows(JsonNode report) {
    List<String> rows = new ArrayList<>();
    report
        .get("rows")
        .forEach(row -> rows.add(row.get("name").asString() + " " + row.get("minutes").asInt()));
    return rows;
  }

  private static Map<String, Integer> states(JsonNode node) {
    Map<String, Integer> states = new LinkedHashMap<>();
    node.get("byState").properties().forEach(e -> states.put(e.getKey(), e.getValue().asInt()));
    return states;
  }

  private static Map<String, Integer> states(int draft, int submitted, int approved, int rejected) {
    Map<String, Integer> states = new LinkedHashMap<>();
    states.put("draft", draft);
    states.put("submitted", submitted);
    states.put("approved", approved);
    states.put("rejected", rejected);
    return states;
  }

  private static void assertFieldError(HttpResponse<String> response, String field) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
    List<String> fields = new ArrayList<>();
    JSON.readTree(response.body())
        .get("errors")
        .forEach(e -> fields.add(e.get("field").asString()));
    assertThat(fields).as(response.body()).contains(field);
  }
}
