package io.github.szino.timeledger.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.szino.timeledger.support.MigratedDatabase;
import io.github.szino.timeledger.support.TestTenants;
import io.github.szino.timeledger.support.TestTenants.Tenant;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Tenant isolation proven in SQL, with plain JDBC: no Spring, no JPA. What these tests show holds
 * for any code that reaches the database, whatever it is written in.
 */
class RowLevelSecurityIT {

  /** Every table of the schema except Flyway's own. A new table must be added here. */
  static final List<String> TABLES =
      List.of(
          "audit_log",
          "members",
          "project_members",
          "projects",
          "tenants",
          "time_entries",
          "timesheets");

  /** 42501: insufficient privilege, also what a row-level security violation is. */
  static final String NOT_ALLOWED = "42501";

  static PostgreSQLContainer postgres;
  static Tenant a;
  static Tenant b;

  @BeforeAll
  static void createTwoTenants() throws SQLException {
    postgres = MigratedDatabase.migrated();
    try (Connection owner = MigratedDatabase.asOwner(postgres)) {
      a = TestTenants.create(owner, "Tenant A");
      b = TestTenants.create(owner, "Tenant B");
    }
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  @Test
  void everyTableHasRowLevelSecurityEnabledForcedAndAPolicy() throws SQLException {
    try (Connection admin = MigratedDatabase.asAdministrator(postgres)) {
      List<String> rows =
          strings(
              admin,
              """
              select c.relname || ' ' || c.relrowsecurity || ' ' || c.relforcerowsecurity
                     || ' ' || (select count(*) from pg_policy p where p.polrelid = c.oid)
                from pg_class c join pg_namespace n on n.oid = c.relnamespace
               where n.nspname = 'timeledger' and c.relkind in ('r', 'p')
                 and c.relname <> 'flyway_schema_history'
               order by c.relname\
              """);
      assertThat(rows)
          .containsExactlyElementsOf(TABLES.stream().map(t -> t + " true true 1").toList());
    }
  }

  @Test
  void withoutATenantNeitherTheAppNorTheOwnerSeesAnyRow() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres);
        Connection owner = MigratedDatabase.asOwner(postgres)) {
      for (String table : TABLES) {
        assertThat(count(app, "select count(*) from " + table)).as("app: " + table).isZero();
        assertThat(count(owner, "select count(*) from " + table)).as("owner: " + table).isZero();
      }
    }
  }

  @Test
  void aDataMigrationAsTheOwnerWithoutATenantChangesNothing() throws SQLException {
    // The trap of a future data migration: FORCE binds the owner too, so this "fixes" 0 rows,
    // silently. Data migrations run per tenant (see docs/project-notes.md, A2a).
    try (Connection owner = MigratedDatabase.asOwner(postgres);
        Statement statement = owner.createStatement()) {
      assertThat(statement.executeUpdate("update time_entries set note = 'fixed'")).isZero();
    }
  }

  @Test
  void aTenantSeesOnlyItsOwnRows() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      app.setAutoCommit(false);
      setTenant(app, a.id());
      for (String table : TABLES) {
        String tenantColumn = table.equals("tenants") ? "id" : "tenant_id";
        assertThat(count(app, "select count(*) from " + table)).as(table).isPositive();
        assertThat(
                count(
                    app,
                    "select count(*) from %s where %s <> '%s'"
                        .formatted(table, tenantColumn, a.id())))
            .as(table)
            .isZero();
      }
      app.rollback();
    }
  }

  @Test
  void aTenantCannotChangeOrDeleteAnotherTenantsRows() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      app.setAutoCommit(false);
      setTenant(app, a.id());
      assertThat(update(app, "update time_entries set minutes = 1 where tenant_id = ?", b.id()))
          .isZero();
      assertThat(update(app, "delete from time_entries where tenant_id = ?", b.id())).isZero();
      assertThat(update(app, "update members set display_name = 'x' where tenant_id = ?", b.id()))
          .isZero();
      assertThat(update(app, "update tenants set name = 'x' where id = ?", b.id())).isZero();
      // Moving one's own row to another tenant fails the policy's WITH CHECK.
      assertThat(sqlState(app, "update projects set tenant_id = '%s'".formatted(b.id())))
          .isEqualTo(NOT_ALLOWED);
      app.rollback();
    }
  }

  @Test
  void aTenantCannotAddRowsForAnotherTenant() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      app.setAutoCommit(false);
      setTenant(app, a.id());
      assertThat(
              sqlState(
                  app,
                  "insert into audit_log (tenant_id, action, entity_type) values ('%s', 'x', 'x')"
                      .formatted(b.id())))
          .isEqualTo(NOT_ALLOWED);
      app.rollback();
    }
  }

  @Test
  void afterATransactionTheEmptySettingMatchesNothingWithoutAnError() throws SQLException {
    // The trap of the empty string: once set on a connection, app.tenant_id reads '' afterwards.
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      app.setAutoCommit(false);
      setTenant(app, a.id());
      assertThat(count(app, "select count(*) from time_entries")).isPositive();
      app.commit();
      app.setAutoCommit(true);

      assertThat(strings(app, "select current_setting('app.tenant_id', true)")).containsExactly("");
      assertThat(count(app, "select count(*) from time_entries")).isZero();
    }
  }

  @Test
  void theAppRoleCannotSwitchRowLevelSecurityOff() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      assertThat(sqlState(app, "alter table time_entries disable row level security"))
          .isEqualTo(NOT_ALLOWED);
      assertThat(sqlState(app, "alter table time_entries no force row level security"))
          .isEqualTo(NOT_ALLOWED);
      assertThat(sqlState(app, "drop policy tenant_isolation on time_entries"))
          .isEqualTo(NOT_ALLOWED);
      // row_security = off does not switch the policies off: it turns a filtered query into an
      // error.
      try (Statement statement = app.createStatement()) {
        statement.execute("set row_security = off");
      }
      assertThat(sqlState(app, "select * from time_entries")).isEqualTo(NOT_ALLOWED);
    }
  }

  @Test
  void theAppRoleCannotCreateAnything() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      assertThat(sqlState(app, "create table timeledger.mine (id int)")).isEqualTo(NOT_ALLOWED);
      assertThat(sqlState(app, "create table public.mine (id int)")).isEqualTo(NOT_ALLOWED);
      assertThat(sqlState(app, "create temporary table mine (id int)")).isEqualTo(NOT_ALLOWED);
    }
  }

  @Test
  void thePublicSchemaIsClosedToBothRoles() throws SQLException {
    try (Connection admin = MigratedDatabase.asAdministrator(postgres);
        Statement statement = admin.createStatement()) {
      // Even a table everyone may read stays out of reach: the schema itself is closed.
      statement.execute("create table if not exists public.left_behind (id int)");
      statement.execute("grant select on public.left_behind to public");
    }
    try (Connection app = MigratedDatabase.asApp(postgres);
        Connection owner = MigratedDatabase.asOwner(postgres)) {
      for (Connection connection : List.of(app, owner)) {
        SQLException e =
            catchThrowableOfType(
                SQLException.class,
                () -> strings(connection, "select count(*) from public.left_behind"));
        assertThat(e.getSQLState()).isEqualTo(NOT_ALLOWED);
        assertThat(e.getMessage()).contains("permission denied for schema public");
      }
      assertThat(sqlState(owner, "create table public.mine (id int)")).isEqualTo(NOT_ALLOWED);
    }
  }

  @Test
  void bothRolesFindTheTablesWithoutASchemaName() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres);
        Connection owner = MigratedDatabase.asOwner(postgres)) {
      assertThat(strings(app, "show search_path")).containsExactly("timeledger");
      assertThat(strings(owner, "show search_path")).containsExactly("timeledger");
    }
  }

  @Test
  void theAuditLogIsAppendOnly() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      app.setAutoCommit(false);
      setTenant(app, a.id());
      assertThat(
              update(
                  app,
                  "insert into audit_log (tenant_id, action, entity_type) values (?, 'x', 'x')",
                  a.id()))
          .isEqualTo(1);
      assertThat(sqlState(app, "update audit_log set action = 'changed'")).isEqualTo(NOT_ALLOWED);
      app.rollback();
      setTenant(app, a.id());
      assertThat(sqlState(app, "delete from audit_log")).isEqualTo(NOT_ALLOWED);
      app.rollback();
      assertThat(sqlState(app, "truncate audit_log")).isEqualTo(NOT_ALLOWED);
      app.rollback();
    }
  }

  @Test
  void theAppRoleCannotTruncate() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      assertThat(sqlState(app, "truncate time_entries")).isEqualTo(NOT_ALLOWED);
    }
  }

  @Test
  void theAppRoleChangesOnlyTheTenantsSettings() throws SQLException {
    try (Connection app = MigratedDatabase.asApp(postgres)) {
      app.setAutoCommit(false);
      setTenant(app, a.id());
      assertThat(
              update(
                  app,
                  "update tenants set name = 'Renamed', rounding_minutes = 15 where id = ?",
                  a.id()))
          .isEqualTo(1);
      app.rollback();
      setTenant(app, a.id());
      assertThat(sqlState(app, "update tenants set id = gen_random_uuid()")).isEqualTo(NOT_ALLOWED);
      app.rollback();
      setTenant(app, a.id());
      assertThat(sqlState(app, "insert into tenants (name) values ('New')")).isEqualTo(NOT_ALLOWED);
      app.rollback();
    }
  }

  @Test
  void theRolesHaveNoSpecialPowers() throws SQLException {
    try (Connection admin = MigratedDatabase.asAdministrator(postgres)) {
      assertThat(
              strings(
                  admin,
                  """
                  select rolname || ' ' || rolsuper || ' ' || rolbypassrls || ' ' || rolcreaterole
                         || ' ' || rolcreatedb || ' ' || rolinherit
                    from pg_roles where rolname in ('%s', '%s') order by rolname\
                  """
                      .formatted(MigratedDatabase.APP, MigratedDatabase.OWNER)))
          .containsExactly(
              MigratedDatabase.APP + " false false false false false",
              MigratedDatabase.OWNER + " false false false false false");
      // The app role owns nothing and is not a member of the owner role (nor the other way).
      assertThat(
              count(
                  admin,
                  "select count(*) from pg_class where relowner = '%s'::regrole"
                      .formatted(MigratedDatabase.APP)))
          .isZero();
      assertThat(
              strings(
                  admin,
                  "select pg_has_role('%1$s', '%2$s', 'MEMBER') || ' ' || pg_has_role('%2$s', '%1$s', 'MEMBER')"
                      .formatted(MigratedDatabase.APP, MigratedDatabase.OWNER)))
          .containsExactly("false false");
    }
  }

  @Test
  void theAppRoleHasExactlyTheseRights() throws SQLException {
    Map<String, String> expected = new TreeMap<>();
    expected.put("audit_log", "INSERT SELECT");
    expected.put("members", "INSERT SELECT UPDATE");
    expected.put("project_members", "DELETE INSERT SELECT");
    expected.put("projects", "INSERT SELECT UPDATE");
    expected.put("tenants", "SELECT");
    expected.put("time_entries", "DELETE INSERT SELECT UPDATE");
    expected.put("timesheets", "INSERT SELECT UPDATE");

    try (Connection admin = MigratedDatabase.asAdministrator(postgres)) {
      Map<String, String> tableRights = new TreeMap<>();
      for (String row :
          strings(
              admin,
              """
              select table_name || ':' || string_agg(privilege_type, ' ' order by privilege_type)
                from information_schema.role_table_grants
               where grantee = '%s' group by table_name\
              """
                  .formatted(MigratedDatabase.APP))) {
        int colon = row.indexOf(':');
        tableRights.put(row.substring(0, colon), row.substring(colon + 1));
      }
      assertThat(tableRights).isEqualTo(expected);

      // On tenants, UPDATE is granted column by column: the settings and their version (V2),
      // never the id.
      assertThat(
              strings(
                  admin,
                  """
                  select string_agg(column_name, ' ' order by column_name)
                    from information_schema.column_privileges
                   where grantee = '%s' and table_name = 'tenants' and privilege_type = 'UPDATE'\
                  """
                      .formatted(MigratedDatabase.APP)))
          .containsExactly("name rounding_minutes time_zone version week_start");
    }
  }

  @Test
  void foreignKeysKeepTenantsApartEvenWhereRowLevelSecurityDoesNotApply() throws SQLException {
    // The administrator is a superuser: row-level security does not bind it. The foreign keys,
    // which include tenant_id, still refuse an entry of tenant A on tenant B's project.
    try (Connection admin = MigratedDatabase.asAdministrator(postgres);
        PreparedStatement insert =
            admin.prepareStatement(
                """
                insert into timeledger.time_entries
                  (tenant_id, timesheet_id, member_id, project_id, entry_date, minutes)
                values (?, ?, ?, ?, date '2026-12-22', 30)\
                """)) {
      insert.setObject(1, a.id());
      insert.setObject(2, a.timesheet());
      insert.setObject(3, a.member());
      insert.setObject(4, b.project());
      SQLException e = catchThrowableOfType(SQLException.class, insert::executeUpdate);
      assertThat(e.getSQLState()).isEqualTo("23503");
    }
  }

  static void setTenant(Connection connection, UUID tenant) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
      statement.setString(1, tenant.toString());
      statement.execute();
    }
  }

  static long count(Connection connection, String sql) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      rows.next();
      return rows.getLong(1);
    }
  }

  static List<String> strings(Connection connection, String sql) throws SQLException {
    List<String> result = new ArrayList<>();
    try (Statement statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      while (rows.next()) {
        result.add(rows.getString(1));
      }
    }
    return result;
  }

  static int update(Connection connection, String sql, UUID value) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, value);
      return statement.executeUpdate();
    }
  }

  /** Runs {@code sql}, which must fail, and returns the SQL state of the error. */
  static String sqlState(Connection connection, String sql) throws SQLException {
    // A savepoint, so a failed statement does not end a transaction the test still needs.
    boolean inTransaction = !connection.getAutoCommit();
    var savepoint = inTransaction ? connection.setSavepoint() : null;
    try (Statement statement = connection.createStatement()) {
      statement.execute(sql);
    } catch (SQLException e) {
      if (savepoint != null) {
        connection.rollback(savepoint);
      }
      return e.getSQLState();
    }
    throw new AssertionError("expected an error from: " + sql);
  }
}
