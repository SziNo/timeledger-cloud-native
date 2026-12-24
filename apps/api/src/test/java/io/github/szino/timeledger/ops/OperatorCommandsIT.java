package io.github.szino.timeledger.ops;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.MigratedDatabase;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code create-tenant} and {@code add-member} against a migrated database, each with only the
 * login it writes with: the owner for tenants, the app role for members.
 */
@ExtendWith(OutputCaptureExtension.class)
class OperatorCommandsIT {

  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();
  static final JsonMapper JSON = JsonMapper.builder().build();
  static final PrintStream QUIET =
      new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);

  @AfterAll
  static void stop() {
    POSTGRES.stop();
  }

  @Test
  void createTenantWritesTheTenantAndAnAuditRowAsTheOwner(CapturedOutput output)
      throws SQLException {
    UUID id =
        createTenant(
            output,
            "--name=Example Ltd",
            "--time-zone=Europe/Budapest",
            "--week-start=7",
            "--rounding=15");
    assertThat(
            row(
                "select name, time_zone, week_start, rounding_minutes from timeledger.tenants"
                    + " where id = '"
                    + id
                    + "'"))
        .containsExactly("Example Ltd", "Europe/Budapest", "7", "15");
    assertThat(
            row(
                "select action, entity_id::text, details->>'name' from timeledger.audit_log"
                    + " where tenant_id = '"
                    + id
                    + "'"))
        .containsExactly("tenant.created", id.toString(), "Example Ltd");
  }

  @Test
  void createTenantRefusesAWrongCommandLine() {
    assertThat(CreateTenantCommand.run(ownerOnly(), QUIET)).isEqualTo(64);
    assertThat(CreateTenantCommand.run(ownerOnly("--name=X", "--time-zone=+02:00"), QUIET))
        .isEqualTo(64);
    assertThat(CreateTenantCommand.run(ownerOnly("--name=X", "--week-start=8"), QUIET))
        .isEqualTo(64);
    assertThat(CreateTenantCommand.run(ownerOnly("--name=X", "--rounding=7"), QUIET)).isEqualTo(64);
    assertThat(CreateTenantCommand.run(ownerOnly("--name=X", "--name=Y"), QUIET)).isEqualTo(64);
  }

  @Test
  void addMemberAddsByEMailWithARoleAndAnApprover(CapturedOutput output) throws SQLException {
    UUID tenant = createTenant(output, "--name=Members Ltd");
    assertThat(addMember(tenant, "--email=boss@members.example.com", "--name=Boss", "--role=admin"))
        .isEqualTo(0);
    assertThat(
            addMember(
                tenant,
                "--email=worker@members.example.com",
                "--name=Worker",
                "--role=Member",
                "--approver=BOSS@members.example.com"))
        .isEqualTo(0);
    assertThat(
            row(
                "select m.display_name, m.role, a.email, m.sub is null, m.active"
                    + " from timeledger.members m join timeledger.members a on a.id = m.approver_id"
                    + " where m.email = 'worker@members.example.com'"))
        .containsExactly("Worker", "member", "boss@members.example.com", "t", "t");
    assertThat(
            row(
                "select count(*) from timeledger.audit_log where tenant_id = '"
                    + tenant
                    + "' and action = 'member.added'"))
        .containsExactly("2");
  }

  @Test
  void addMemberRefusesWhatTheTenantCannotHave(CapturedOutput output) {
    UUID tenant = createTenant(output, "--name=Refusals Ltd");
    UUID other = createTenant(output, "--name=Other Ltd");
    assertThat(addMember(tenant, "--email=a@refusals.example.com", "--name=A", "--role=member"))
        .isEqualTo(0);
    assertThat(addMember(other, "--email=m@other.example.com", "--name=M", "--role=manager"))
        .isEqualTo(0);
    // The same e-mail again, in another case.
    assertThat(addMember(tenant, "--email=A@Refusals.example.com", "--name=A2", "--role=member"))
        .isEqualTo(1);
    // A plain member cannot approve, and another tenant's manager is not visible at all.
    assertThat(
            addMember(
                tenant,
                "--email=b@refusals.example.com",
                "--name=B",
                "--role=member",
                "--approver=a@refusals.example.com"))
        .isEqualTo(1);
    assertThat(
            addMember(
                tenant,
                "--email=c@refusals.example.com",
                "--name=C",
                "--role=member",
                "--approver=m@other.example.com"))
        .isEqualTo(1);
    // No such tenant: row-level security makes it look the same as another tenant's id.
    assertThat(
            addMember(
                UUID.randomUUID(), "--email=d@refusals.example.com", "--name=D", "--role=member"))
        .isEqualTo(1);
    assertThat(addMember(tenant, "--email=e@refusals.example.com", "--name=E", "--role=owner"))
        .isEqualTo(64);
    assertThat(addMember(tenant, "--email=not-an-address", "--name=F", "--role=member"))
        .isEqualTo(64);
  }

  /** Runs create-tenant with the owner's login only, and returns the id it logged. */
  private static UUID createTenant(CapturedOutput output, String... options) {
    int before = output.getOut().length();
    assertThat(CreateTenantCommand.run(ownerOnly(options), QUIET)).isEqualTo(0);
    JsonNode line =
        output
            .getOut()
            .substring(before)
            .lines()
            .filter(l -> l.startsWith("{") && l.contains("\"tenantId\""))
            .map(JSON::readTree)
            .reduce((first, second) -> second)
            .orElseThrow();
    return UUID.fromString(line.get("tenantId").asString());
  }

  /** Runs add-member with the app role's login only: no owner password. */
  private static int addMember(UUID tenant, String... options) {
    List<String> args = new ArrayList<>(List.of(options));
    args.add("--tenant=" + tenant);
    args.addAll(
        List.of(
            "--timeledger.db.host=" + POSTGRES.getHost(),
            "--timeledger.db.port=" + POSTGRES.getMappedPort(5432),
            "--timeledger.db.name=" + POSTGRES.getDatabaseName(),
            "--timeledger.db.user=" + MigratedDatabase.APP,
            "--timeledger.db.password=" + MigratedDatabase.APP_PASSWORD,
            "--timeledger.db.sslmode=disable"));
    return AddMemberCommand.run(args.toArray(String[]::new), QUIET);
  }

  private static String[] ownerOnly(String... options) {
    List<String> args = new ArrayList<>(List.of(options));
    args.addAll(List.of(MigratedDatabase.arguments(POSTGRES)));
    return args.toArray(String[]::new);
  }

  /** One row as text, read as the administrator (no row-level security). */
  private static List<String> row(String sql) throws SQLException {
    try (Connection admin = MigratedDatabase.asAdministrator(POSTGRES);
        Statement statement = admin.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      assertThat(rows.next()).as(sql).isTrue();
      List<String> values = new ArrayList<>();
      for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) {
        values.add(rows.getString(i));
      }
      assertThat(rows.next()).as(sql).isFalse();
      return values;
    }
  }
}
