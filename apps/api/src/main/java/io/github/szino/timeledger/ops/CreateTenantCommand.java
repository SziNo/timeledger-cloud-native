package io.github.szino.timeledger.ops;

import io.github.szino.timeledger.config.DatabaseUrl;
import io.github.szino.timeledger.settings.TenantRules;
import io.github.szino.timeledger.tenant.TenantAwareJpaTransactionManager;
import java.io.PrintStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The {@code create-tenant} command: makes a new tenant and prints its id.
 *
 * <p>The app role cannot insert tenants, so this runs as the owner role, with the same settings as
 * {@code migrate}. Row-level security binds the owner too (FORCE), so the new id is made first and
 * set as the transaction's tenant; the insert is then allowed for that one tenant only.
 *
 * <pre>
 * create-tenant --name="Example Ltd" [--time-zone=Europe/Budapest] [--week-start=1] [--rounding=15]
 * </pre>
 */
@EnableConfigurationProperties(MigrateProperties.class)
public final class CreateTenantCommand {

  private static final Logger log = LoggerFactory.getLogger(CreateTenantCommand.class);

  private CreateTenantCommand() {}

  /** What the new tenant looks like. */
  record NewTenant(String name, String timeZone, int weekStart, int rounding) {}

  /**
   * Creates the tenant.
   *
   * @return 0 when it was created, 1 when writing failed, 64 for a wrong command line
   */
  public static int run(String[] args, PrintStream err) {
    Options options;
    NewTenant tenant;
    try {
      options = new Options(args, Set.of("name", "time-zone", "week-start", "rounding"));
      tenant = parse(options);
    } catch (Options.UsageException e) {
      err.println(e.getMessage());
      err.println(
          "Usage: create-tenant --name=NAME [--time-zone=Europe/Budapest] [--week-start=1..7]"
              + " [--rounding=1|5|6|10|15|30]");
      return SeedDemoCommand.EXIT_USAGE;
    }
    SpringApplication application = new SpringApplication(CreateTenantCommand.class);
    application.setWebApplicationType(WebApplicationType.NONE);
    try (ConfigurableApplicationContext context = application.run(options.rest())) {
      MigrateProperties db = context.getBean(MigrateProperties.class);
      UUID id = create(db, tenant);
      log.atInfo()
          .setMessage("Tenant created: {}")
          .addArgument(id)
          .addKeyValue("tenantId", id.toString())
          .log();
      return 0;
    } catch (SQLException e) {
      log.error("Creating the tenant failed: {}", e.getMessage());
      return 1;
    }
  }

  static NewTenant parse(Options options) throws Options.UsageException {
    String name = options.required("name");
    if (name.length() > 200) {
      throw new Options.UsageException("--name must be at most 200 characters.");
    }
    String zone = options.optional("time-zone").orElse("UTC");
    if (!TenantRules.isTimeZone(zone)) {
      throw new Options.UsageException(
          "--time-zone must be a region, like Europe/Budapest: " + zone);
    }
    int weekStart = number(options, "week-start", 1);
    if (weekStart < 1 || weekStart > 7) {
      throw new Options.UsageException("--week-start must be 1 (Monday) to 7 (Sunday).");
    }
    int rounding = number(options, "rounding", 1);
    if (!TenantRules.ROUNDINGS.contains(rounding)) {
      throw new Options.UsageException("--rounding must be one of 1, 5, 6, 10, 15, 30.");
    }
    return new NewTenant(name, zone, weekStart, rounding);
  }

  private static int number(Options options, String name, int fallback)
      throws Options.UsageException {
    String value = options.optional(name).orElse(null);
    if (value == null) {
      return fallback;
    }
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException e) {
      throw new Options.UsageException("--" + name + " must be a number: " + value);
    }
  }

  /** Writes the tenant and its audit row in one transaction, as the owner role. */
  static UUID create(MigrateProperties db, NewTenant tenant) throws SQLException {
    String url = DatabaseUrl.of(db.host(), db.port(), db.name(), db.sslmode(), db.sslrootcert());
    try (Connection owner =
        DriverManager.getConnection(url, db.owner().user(), db.owner().password())) {
      owner.setAutoCommit(false);
      UUID id;
      try (PreparedStatement next = owner.prepareStatement("select uuidv7()");
          ResultSet row = next.executeQuery()) {
        row.next();
        id = row.getObject(1, UUID.class);
      }
      TenantAwareJpaTransactionManager.setTenant(owner, id);
      try (PreparedStatement insert =
              owner.prepareStatement(
                  """
                  insert into tenants (id, name, time_zone, week_start, rounding_minutes)
                  values (?, ?, ?, ?, ?)\
                  """);
          PreparedStatement audit =
              owner.prepareStatement(
                  """
                  insert into audit_log (tenant_id, action, entity_type, entity_id, details)
                  values (?, 'tenant.created', 'tenant', ?, jsonb_build_object('name', ?::text))\
                  """)) {
        insert.setObject(1, id);
        insert.setString(2, tenant.name());
        insert.setString(3, tenant.timeZone());
        insert.setInt(4, tenant.weekStart());
        insert.setInt(5, tenant.rounding());
        insert.executeUpdate();
        audit.setObject(1, id);
        audit.setObject(2, id);
        audit.setString(3, tenant.name());
        audit.executeUpdate();
        owner.commit();
      } catch (SQLException e) {
        owner.rollback();
        throw e;
      }
      return id;
    }
  }
}
