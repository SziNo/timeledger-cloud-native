package io.github.szino.timeledger.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import io.github.szino.timeledger.ops.MigrateProperties;
import io.github.szino.timeledger.support.MigratedDatabase;
import io.github.szino.timeledger.support.TestTenants;
import io.github.szino.timeledger.support.TestTenants.Tenant;
import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The tenant through the real application context: the app role, the app's pool with a single
 * connection (so every transaction reuses the same one), and the app's transaction manager.
 */
@DirtiesContext
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = "timeledger.db.pool-size=1")
class TenantTransactionIT {

  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();
  static Tenant a;
  static Tenant b;

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    registry.add("timeledger.db.host", POSTGRES::getHost);
    registry.add("timeledger.db.port", () -> POSTGRES.getMappedPort(5432));
    registry.add("timeledger.db.name", POSTGRES::getDatabaseName);
    registry.add("timeledger.db.user", () -> MigratedDatabase.APP);
    registry.add("timeledger.db.password", () -> MigratedDatabase.APP_PASSWORD);
    registry.add("timeledger.db.sslmode", () -> "disable");
  }

  @BeforeAll
  static void createTwoTenants() throws SQLException {
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      a = TestTenants.create(owner, "Tenant A");
      b = TestTenants.create(owner, "Tenant B");
    }
  }

  @Autowired ApplicationContext context;
  @Autowired TransactionTemplate transaction;
  @Autowired JdbcClient jdbc;
  @Autowired EntityManager entityManager;
  @Autowired HikariDataSource pool;

  @Test
  void thePoolHasOneConnection() {
    assertThat(pool.getMaximumPoolSize()).isEqualTo(1);
  }

  @Test
  void aTransactionInsideRunAsCarriesTheTenant() {
    String setting =
        TenantContext.callAs(
            a.id(),
            () ->
                transaction.execute(status ->
                    jdbc.sql("select current_setting('app.tenant_id')")
                        .query(String.class)
                        .single()));
    assertThat(setting).isEqualTo(a.id().toString());
  }

  @Test
  void twoTenantsOneAfterTheOtherOnTheSameConnectionDoNotLeak() {
    assertThat(tenantsSeenAs(a.id())).containsExactly(a.id());
    assertThat(tenantsSeenAs(b.id())).containsExactly(b.id());
    assertThat(tenantsSeenAs(a.id())).containsExactly(a.id());

    // Afterwards, outside any tenant: nothing, and no error.
    assertThat(jdbc.sql("select count(*) from time_entries").query(Long.class).single()).isZero();
    Long inATransaction =
        transaction.execute(
            status -> jdbc.sql("select count(*) from time_entries").query(Long.class).single());
    assertThat(inATransaction).isZero();
  }

  @Test
  void jpaAndJdbcClientShareTheTransactionsConnectionAndTenant() {
    TenantContext.runAs(
        a.id(),
        () ->
            transaction.executeWithoutResult(status -> {
              Object jpaPid =
                  entityManager.createNativeQuery("select pg_backend_pid()").getSingleResult();
              Integer jdbcPid = jdbc.sql("select pg_backend_pid()").query(Integer.class).single();
              assertThat(jpaPid).isEqualTo(jdbcPid);
              Object jpaTenants =
                  entityManager
                      .createNativeQuery("select count(*) from tenants where id <> :a")
                      .setParameter("a", a.id())
                      .getSingleResult();
              assertThat(((Number) jpaTenants).longValue()).isZero();
            }));
  }

  @Test
  void runAsInsideARunningTransactionIsRefused() {
    TenantContext.runAs(
        a.id(),
        () ->
            transaction.executeWithoutResult(status ->
                assertThatThrownBy(() -> TenantContext.runAs(b.id(), () -> {}))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("outside a transaction")));
  }

  @Test
  void migrationsNeverRunWhenTheApiStarts() {
    assertThat(context.getBeansOfType(Flyway.class)).isEmpty();
  }

  @Test
  void theApiNeverAsksForTheOwnersSettings() {
    // This context got the app role's settings only, and started.
    assertThat(context.getBeansOfType(MigrateProperties.class)).isEmpty();
  }

  private List<UUID> tenantsSeenAs(UUID tenant) {
    return TenantContext.callAs(
        tenant,
        () ->
            transaction.execute(status ->
                jdbc.sql(
                        """
                        select tenant_id from time_entries
                        union select tenant_id from members
                        union select id from tenants\
                        """)
                    .query(UUID.class)
                    .list()));
  }
}
