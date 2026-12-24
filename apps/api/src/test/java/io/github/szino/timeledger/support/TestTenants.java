package io.github.szino.timeledger.support;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Two tenants with one row in every table each, written the way the operator commands will: as the
 * owner role, with the tenant set for the transaction.
 */
public final class TestTenants {

  /** The ids of one tenant's rows. */
  public record Tenant(UUID id, UUID member, UUID project, UUID timesheet) {}

  private TestTenants() {}

  /** Writes a tenant with a member, a project, a timesheet, an entry and an audit row. */
  public static Tenant create(Connection owner, String name) throws SQLException {
    Tenant tenant =
        new Tenant(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    boolean autoCommit = owner.getAutoCommit();
    owner.setAutoCommit(false);
    try {
      execute(owner, "select set_config('app.tenant_id', ?, true)", tenant.id().toString());
      execute(owner, "insert into tenants (id, name) values (?, ?)", tenant.id(), name);
      execute(
          owner,
          "insert into members (id, tenant_id, email, display_name, role) values (?, ?, ?, ?, 'admin')",
          tenant.member(),
          tenant.id(),
          "admin@" + tenant.id() + ".example.com",
          "Admin of " + name);
      execute(
          owner,
          "insert into projects (id, tenant_id, name, lead_id) values (?, ?, 'Website', ?)",
          tenant.project(),
          tenant.id(),
          tenant.member());
      execute(
          owner,
          "insert into project_members (tenant_id, project_id, member_id) values (?, ?, ?)",
          tenant.id(),
          tenant.project(),
          tenant.member());
      execute(
          owner,
          "insert into timesheets (id, tenant_id, member_id, week_start) values (?, ?, ?, date '2026-12-21')",
          tenant.timesheet(),
          tenant.id(),
          tenant.member());
      execute(
          owner,
          """
          insert into time_entries (tenant_id, timesheet_id, member_id, project_id, entry_date, minutes)
          values (?, ?, ?, ?, date '2026-12-21', 60)\
          """,
          tenant.id(),
          tenant.timesheet(),
          tenant.member(),
          tenant.project());
      execute(
          owner,
          "insert into audit_log (tenant_id, action, entity_type) values (?, 'tenant.created', 'tenant')",
          tenant.id());
      owner.commit();
    } catch (SQLException | RuntimeException e) {
      owner.rollback();
      throw e;
    } finally {
      owner.setAutoCommit(autoCommit);
    }
    return tenant;
  }

  private static void execute(Connection connection, String sql, Object... values)
      throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < values.length; i++) {
        statement.setObject(i + 1, values[i]);
      }
      statement.execute();
    }
  }
}
