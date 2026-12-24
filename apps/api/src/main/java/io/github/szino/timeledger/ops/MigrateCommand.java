package io.github.szino.timeledger.ops;

import io.github.szino.timeledger.config.DatabaseUrl;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.output.MigrateResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The {@code migrate} command: applies the Flyway migrations as the owner role, then exits.
 *
 * <p>It starts a small Spring context of its own (no web server, no connection pool, no JPA): only
 * for the settings, their check at start, and the JSON logs. This class is not a component, so the
 * API's component scan never finds it, and the API never asks for the owner's settings.
 *
 * <p>Several copies may run at the same time: Flyway takes a PostgreSQL advisory lock, and the
 * others wait and then find nothing to do.
 */
@EnableConfigurationProperties(MigrateProperties.class)
public final class MigrateCommand {

  /** The schema made by {@code db/bootstrap.sql}; Flyway never creates it. */
  public static final String SCHEMA = "timeledger";

  private static final Logger log = LoggerFactory.getLogger(MigrateCommand.class);

  private MigrateCommand() {}

  /**
   * Runs the migrations with the settings from the environment (and {@code args}).
   *
   * @return 0 on success, 1 when a migration failed
   */
  public static int run(String[] args) {
    SpringApplication application = new SpringApplication(MigrateCommand.class);
    application.setWebApplicationType(WebApplicationType.NONE);
    try (ConfigurableApplicationContext context = application.run(args)) {
      MigrateResult result = migrate(context.getBean(MigrateProperties.class));
      log.info(
          "Migrations applied: {}, schema version: {}",
          result.migrationsExecuted,
          result.targetSchemaVersion == null ? "unchanged" : result.targetSchemaVersion);
      return 0;
    } catch (FlywayException e) {
      // One JSON line with the reason; no stack trace on the console.
      log.error("The migration failed: {}", e.getMessage());
      return 1;
    }
  }

  /** Applies the migrations that are not applied yet. */
  public static MigrateResult migrate(MigrateProperties db) {
    return Flyway.configure()
        .dataSource(
            DatabaseUrl.of(db.host(), db.port(), db.name(), db.sslmode(), db.sslrootcert()),
            db.owner().user(),
            db.owner().password())
        .schemas(SCHEMA)
        .createSchemas(false)
        .placeholders(Map.of("appRole", db.user()))
        .load()
        .migrate();
  }
}
