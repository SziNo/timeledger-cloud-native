package io.github.szino.timeledger.tenant;

import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The one place where the tenant reaches PostgreSQL.
 *
 * <p>Right after a transaction begins, on its own connection, this runs {@code select
 * set_config('app.tenant_id', ?, true)}. The {@code true} makes the setting last only until the end
 * of the transaction, so a connection back in the pool carries nothing. The row-level security
 * policies compare every row's {@code tenant_id} with this setting.
 *
 * <p>Without a tenant in {@link TenantContext}, nothing is set, and the policies match no row: a
 * forgotten tenant fails closed. JPA and {@code JdbcClient} share the transaction's connection, so
 * both see the setting.
 */
public final class TenantAwareJpaTransactionManager extends JpaTransactionManager {

  private static final long serialVersionUID = 1L;

  static final String SET_TENANT = "select set_config('app.tenant_id', ?, true)";

  // The pool's DataSource; JpaTransactionManager binds the transaction's connection to it.
  private final transient DataSource pool;

  public TenantAwareJpaTransactionManager(EntityManagerFactory factory, DataSource dataSource) {
    super(factory);
    setDataSource(dataSource);
    this.pool = dataSource;
  }

  @Override
  protected void doBegin(Object transaction, TransactionDefinition definition) {
    super.doBegin(transaction, definition);
    Optional<UUID> tenant = TenantContext.current();
    if (tenant.isEmpty()) {
      return;
    }
    // The connection of the transaction that super.doBegin has just started.
    Connection connection = DataSourceUtils.getConnection(pool);
    try {
      setTenant(connection, tenant.get());
    } catch (SQLException | RuntimeException e) {
      abandon(transaction);
      throw new CannotCreateTransactionException("Could not set the tenant", e);
    } finally {
      DataSourceUtils.releaseConnection(connection, pool);
    }
  }

  /**
   * Sets the tenant for the transaction that is open on {@code connection}. The same statement for
   * the app's transactions and for the operator commands' owner connection, so it lives here only.
   */
  public static void setTenant(Connection connection, UUID tenantId) throws SQLException {
    if (connection.getAutoCommit()) {
      // With auto-commit, the setting would end with this very statement.
      throw new IllegalStateException("setTenant needs an open transaction");
    }
    try (PreparedStatement statement = connection.prepareStatement(SET_TENANT)) {
      statement.setString(1, tenantId.toString());
      statement.execute();
    }
  }

  /** Rolls back and closes a transaction that could not get its tenant. */
  private void abandon(Object transaction) {
    if (TransactionSynchronizationManager.getResource(obtainEntityManagerFactory())
        instanceof EntityManagerHolder holder) {
      holder.getEntityManager().getTransaction().rollback();
    }
    doCleanupAfterCompletion(transaction);
  }
}
