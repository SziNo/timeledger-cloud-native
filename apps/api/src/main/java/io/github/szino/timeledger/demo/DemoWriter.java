package io.github.szino.timeledger.demo;

import io.github.szino.timeledger.demo.DemoData.Audit;
import io.github.szino.timeledger.demo.DemoData.Entry;
import io.github.szino.timeledger.demo.DemoData.Member;
import io.github.szino.timeledger.demo.DemoData.Tenant;
import io.github.szino.timeledger.demo.DemoData.Timesheet;
import io.github.szino.timeledger.tenant.TenantAwareJpaTransactionManager;
import io.github.szino.timeledger.tenant.TenantContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes {@link DemoData} into the database the way the product will: the tenant rows as the owner
 * role (the operator's path), everything else as the app role inside {@link TenantContext#runAs},
 * so the demo data itself passes through row-level security.
 */
public final class DemoWriter {

  private final Connection owner;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;

  /**
   * A writer that uses these connections.
   *
   * @param owner a connection of the owner role, used for the tenant rows only
   * @param jdbc the app role's {@link JdbcTemplate}
   * @param transaction the app's transactions, which set the tenant
   */
  public DemoWriter(Connection owner, JdbcTemplate jdbc, TransactionTemplate transaction) {
    this.owner = owner;
    this.jdbc = jdbc;
    this.transaction = transaction;
  }

  /** The demo tenants that already exist (seen through each tenant's own policy). */
  public List<UUID> existing(List<UUID> tenantIds) throws SQLException {
    List<UUID> found = new ArrayList<>();
    boolean autoCommit = owner.getAutoCommit();
    owner.setAutoCommit(false);
    try {
      for (UUID id : tenantIds) {
        TenantAwareJpaTransactionManager.setTenant(owner, id);
        try (PreparedStatement statement = owner.prepareStatement("select count(*) from tenants");
            ResultSet rows = statement.executeQuery()) {
          rows.next();
          if (rows.getLong(1) > 0) {
            found.add(id);
          }
        }
        owner.rollback();
      }
    } finally {
      owner.setAutoCommit(autoCommit);
    }
    return found;
  }

  public void write(DemoData data) throws SQLException {
    for (Tenant tenant : data.tenants()) {
      writeTenantRow(tenant);
      TenantContext.runAs(
          tenant.id(),
          () -> transaction.executeWithoutResult(status -> writeRest(data, tenant.id())));
    }
  }

  private void writeTenantRow(Tenant tenant) throws SQLException {
    boolean autoCommit = owner.getAutoCommit();
    owner.setAutoCommit(false);
    try (PreparedStatement insert =
        owner.prepareStatement(
            """
            insert into tenants (id, name, time_zone, week_start, rounding_minutes, created_at)
            values (?, ?, ?, ?, ?, ?)\
            """)) {
      TenantAwareJpaTransactionManager.setTenant(owner, tenant.id());
      insert.setObject(1, tenant.id());
      insert.setString(2, tenant.name());
      insert.setString(3, tenant.timeZone());
      insert.setInt(4, tenant.weekStart());
      insert.setInt(5, tenant.roundingMinutes());
      insert.setTimestamp(6, Timestamp.from(tenant.createdAt()));
      insert.executeUpdate();
      owner.commit();
    } catch (SQLException | RuntimeException e) {
      owner.rollback();
      throw e;
    } finally {
      owner.setAutoCommit(autoCommit);
    }
  }

  private void writeRest(DemoData data, UUID tenantId) {
    List<Member> members = of(data.members(), Member::tenantId, tenantId);
    // Without approvers first: an admin's approver is another admin, a circle of references.
    batch(
        """
        insert into members (id, tenant_id, email, display_name, role, created_at)
        values (?, ?, ?, ?, ?, ?)\
        """,
        members,
        m ->
            new Object[] {
              m.id(), m.tenantId(), m.email(), m.displayName(), m.role(), timestamp(m.createdAt())
            });
    batch(
        "update members set approver_id = ? where id = ?",
        members,
        m -> new Object[] {m.approverId(), m.id()});
    batch(
        """
        insert into projects (id, tenant_id, name, lead_id, archived, created_at)
        values (?, ?, ?, ?, ?, ?)\
        """,
        of(data.projects(), DemoData.Project::tenantId, tenantId),
        p ->
            new Object[] {
              p.id(), p.tenantId(), p.name(), p.leadId(), p.archived(), timestamp(p.createdAt())
            });
    batch(
        "insert into project_members (tenant_id, project_id, member_id) values (?, ?, ?)",
        of(data.assignments(), DemoData.Assignment::tenantId, tenantId),
        a -> new Object[] {a.tenantId(), a.projectId(), a.memberId()});
    batch(
        """
        insert into timesheets (id, tenant_id, member_id, week_start, status, submitted_at,
                                decided_by, decided_at, comment, created_at)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)\
        """,
        of(data.timesheets(), Timesheet::tenantId, tenantId),
        t ->
            new Object[] {
              t.id(),
              t.tenantId(),
              t.memberId(),
              t.weekStart(),
              t.status(),
              timestamp(t.submittedAt()),
              t.decidedBy(),
              timestamp(t.decidedAt()),
              t.comment(),
              timestamp(t.createdAt())
            });
    batch(
        """
        insert into time_entries (id, tenant_id, timesheet_id, member_id, project_id, entry_date,
                                  minutes, note, created_at, updated_at)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)\
        """,
        of(data.entries(), Entry::tenantId, tenantId),
        e ->
            new Object[] {
              e.id(),
              e.tenantId(),
              e.timesheetId(),
              e.memberId(),
              e.projectId(),
              e.date(),
              e.minutes(),
              e.note(),
              timestamp(e.createdAt()),
              timestamp(e.createdAt())
            });
    batch(
        """
        insert into audit_log (tenant_id, at, actor_id, action, entity_type, entity_id, details)
        values (?, ?, ?, ?, ?, ?, ?::jsonb)\
        """,
        of(data.audits(), Audit::tenantId, tenantId),
        a ->
            new Object[] {
              a.tenantId(),
              timestamp(a.at()),
              a.actorId(),
              a.action(),
              a.entityType(),
              a.entityId(),
              a.details()
            });
  }

  private <T> void batch(String sql, List<T> rows, Function<T, Object[]> values) {
    jdbc.batchUpdate(sql, rows.stream().map(values).toList());
  }

  private static <T> List<T> of(List<T> rows, Function<T, UUID> tenant, UUID tenantId) {
    return rows.stream().filter(row -> tenant.apply(row).equals(tenantId)).toList();
  }

  private static Timestamp timestamp(Instant instant) {
    return instant == null ? null : Timestamp.from(instant);
  }
}
