package io.github.szino.timeledger.support;

import io.github.szino.timeledger.tenant.TenantAwareJpaTransactionManager;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/** Members for the sign-in tests, written as the owner role with the tenant set. */
public final class TestMembers {

  private TestMembers() {}

  /** A tenant with no rows besides its own, as {@code create-tenant} makes it. */
  public static UUID tenant(Connection owner, String name) throws SQLException {
    UUID id = UUID.randomUUID();
    owner.setAutoCommit(false);
    try (PreparedStatement insert =
        owner.prepareStatement("insert into tenants (id, name) values (?, ?)")) {
      TenantAwareJpaTransactionManager.setTenant(owner, id);
      insert.setObject(1, id);
      insert.setString(2, name);
      insert.executeUpdate();
      owner.commit();
    } finally {
      owner.setAutoCommit(true);
    }
    return id;
  }

  /** Runs one statement as the owner with the tenant set, for the rows a test needs. */
  public static void execute(Connection owner, UUID tenant, String sql, Object... values)
      throws SQLException {
    owner.setAutoCommit(false);
    try (PreparedStatement statement = owner.prepareStatement(sql)) {
      TenantAwareJpaTransactionManager.setTenant(owner, tenant);
      for (int i = 0; i < values.length; i++) {
        statement.setObject(i + 1, values[i]);
      }
      statement.executeUpdate();
      owner.commit();
    } finally {
      owner.setAutoCommit(true);
    }
  }

  public static UUID add(
      Connection owner, UUID tenant, String email, String role, boolean active, String sub)
      throws SQLException {
    UUID id = UUID.randomUUID();
    owner.setAutoCommit(false);
    try (PreparedStatement insert =
        owner.prepareStatement(
            """
            insert into members (id, tenant_id, email, display_name, role, active, sub)
            values (?, ?, ?, ?, ?, ?, ?)\
            """)) {
      TenantAwareJpaTransactionManager.setTenant(owner, tenant);
      insert.setObject(1, id);
      insert.setObject(2, tenant);
      insert.setString(3, email);
      insert.setString(4, "Person " + email);
      insert.setString(5, role);
      insert.setBoolean(6, active);
      insert.setString(7, sub);
      insert.executeUpdate();
      owner.commit();
    } finally {
      owner.setAutoCommit(true);
    }
    return id;
  }

  /** The member's {@code sub}, read as the owner with the tenant set. */
  public static String sub(Connection owner, UUID tenant, UUID member) throws SQLException {
    owner.setAutoCommit(false);
    try (PreparedStatement select =
        owner.prepareStatement("select sub from members where id = ?")) {
      TenantAwareJpaTransactionManager.setTenant(owner, tenant);
      select.setObject(1, member);
      try (ResultSet rows = select.executeQuery()) {
        rows.next();
        return rows.getString(1);
      }
    } finally {
      owner.rollback();
      owner.setAutoCommit(true);
    }
  }

  /** How many audit rows of {@code action} the tenant has. */
  public static long audits(Connection owner, UUID tenant, String action) throws SQLException {
    owner.setAutoCommit(false);
    try (PreparedStatement select =
        owner.prepareStatement("select count(*) from audit_log where action = ?")) {
      TenantAwareJpaTransactionManager.setTenant(owner, tenant);
      select.setString(1, action);
      try (ResultSet rows = select.executeQuery()) {
        rows.next();
        return rows.getLong(1);
      }
    } finally {
      owner.rollback();
      owner.setAutoCommit(true);
    }
  }
}
