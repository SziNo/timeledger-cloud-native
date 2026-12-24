package io.github.szino.timeledger.demo;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.ops.SeedDemoCommand;
import io.github.szino.timeledger.support.MigratedDatabase;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * {@code seed-demo} against a database set up like the platform's: the rows in the database are
 * exactly the generator's, checked with the same checksum, and a second run changes nothing.
 */
class SeedDemoIT {

  static final LocalDate ANCHOR = DemoGeneratorTest.ANCHOR;
  static final Clock NEVER_USED = Clock.fixed(java.time.Instant.EPOCH, ZoneOffset.UTC);

  static PostgreSQLContainer postgres;

  @BeforeAll
  static void start() {
    postgres = MigratedDatabase.migrated();
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  @Test
  void writesExactlyTheGeneratorsRowsOnceAndRefusesASecondTime() throws SQLException {
    assertThat(SeedDemoCommand.run(arguments("--anchor-week=" + ANCHOR), NEVER_USED, System.err))
        .isZero();

    List<String> dumped = dump();
    DemoData expected = DemoGenerator.generate(DemoGenerator.SEED, ANCHOR);
    assertThat(DemoData.checksum(dumped)).isEqualTo(expected.checksum());
    assertThat(DemoData.checksum(dumped)).isEqualTo(DemoGeneratorTest.CHECKSUM);

    // A second run, even with another anchor week, finds the tenants and stops.
    assertThat(
            SeedDemoCommand.run(
                arguments("--anchor-week=" + ANCHOR.plusWeeks(1)), NEVER_USED, System.err))
        .isEqualTo(1);
    assertThat(dump()).isEqualTo(dumped);

    // With --if-empty (docker compose runs it on every start) the same is a success.
    assertThat(
            SeedDemoCommand.run(
                arguments("--anchor-week=" + ANCHOR.plusWeeks(1), "--if-empty"),
                NEVER_USED,
                System.err))
        .isZero();
    assertThat(dump()).isEqualTo(dumped);
  }

  @Test
  void theAnchorWeekMustBeAMonday() {
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    int exit =
        SeedDemoCommand.run(
            new String[] {"--anchor-week=2026-12-22"},
            NEVER_USED,
            new PrintStream(err, true, StandardCharsets.UTF_8));
    assertThat(exit).isEqualTo(64);
    assertThat(err.toString(StandardCharsets.UTF_8)).contains("must be a Monday");
  }

  private static String[] arguments(String... options) {
    return Stream.concat(
            Arrays.stream(options),
            Stream.of(
                "--timeledger.db.host=" + postgres.getHost(),
                "--timeledger.db.port=" + postgres.getMappedPort(5432),
                "--timeledger.db.name=" + postgres.getDatabaseName(),
                "--timeledger.db.user=" + MigratedDatabase.APP,
                "--timeledger.db.password=" + MigratedDatabase.APP_PASSWORD,
                "--timeledger.db.sslmode=disable",
                "--timeledger.db.owner.user=" + MigratedDatabase.OWNER,
                "--timeledger.db.owner.password=" + MigratedDatabase.OWNER_PASSWORD,
                "--server.port=0",
                "--management.server.port=0"))
        .toArray(String[]::new);
  }

  /** Every row, read as the administrator (no row-level security), in the generator's form. */
  private static List<String> dump() throws SQLException {
    List<String> lines = new ArrayList<>();
    try (Connection admin = MigratedDatabase.asAdministrator(postgres)) {
      lines.addAll(
          table(
              admin,
              "tenants",
              "select id, name, time_zone, week_start, rounding_minutes, created_at from timeledger.tenants"));
      lines.addAll(
          table(
              admin,
              "members",
              """
              select id, tenant_id, email, sub, display_name, role, approver_id, active, created_at
                from timeledger.members\
              """));
      lines.addAll(
          table(
              admin,
              "projects",
              "select id, tenant_id, name, lead_id, archived, created_at from timeledger.projects"));
      lines.addAll(
          table(
              admin,
              "project_members",
              "select tenant_id, project_id, member_id from timeledger.project_members"));
      lines.addAll(
          table(
              admin,
              "timesheets",
              """
              select id, tenant_id, member_id, week_start, status, submitted_at, decided_by,
                     decided_at, comment, created_at
                from timeledger.timesheets\
              """));
      lines.addAll(
          table(
              admin,
              "time_entries",
              """
              select id, tenant_id, timesheet_id, member_id, project_id, entry_date, minutes, note,
                     created_at, updated_at
                from timeledger.time_entries\
              """));
      lines.addAll(
          table(
              admin,
              "audit_log",
              """
              select tenant_id, at, actor_id, action, entity_type, entity_id, details::text
                from timeledger.audit_log\
              """));
    }
    return lines;
  }

  private static List<String> table(Connection connection, String name, String sql)
      throws SQLException {
    List<String> rows = new ArrayList<>();
    try (Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery(sql)) {
      int columns = result.getMetaData().getColumnCount();
      while (result.next()) {
        Object[] values = new Object[columns];
        for (int i = 0; i < columns; i++) {
          values[i] = value(result, i + 1);
        }
        rows.add(DemoData.join(values));
      }
    }
    return DemoData.sorted(name, rows);
  }

  private static Object value(ResultSet result, int column) throws SQLException {
    Object value = result.getObject(column);
    return switch (value) {
      case null -> null;
      case java.sql.Timestamp ignored -> result.getObject(column, OffsetDateTime.class).toInstant();
      case java.sql.Date ignored -> result.getObject(column, LocalDate.class);
      case UUID uuid -> uuid;
      default -> value;
    };
  }
}
