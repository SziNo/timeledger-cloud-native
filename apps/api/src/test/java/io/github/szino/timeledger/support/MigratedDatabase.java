package io.github.szino.timeledger.support;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.ops.MigrateProperties;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * A PostgreSQL 18 set up the way the platform will be: {@code db/bootstrap.sql} run by the server's
 * administrator (the container's superuser), then the migrations as the owner role. The tests then
 * connect as the app role, the owner, or the administrator.
 */
public final class MigratedDatabase {

  public static final String APP = "timeledger_app";
  public static final String APP_PASSWORD = "app-password-for-tests";
  public static final String OWNER = "timeledger_owner";
  public static final String OWNER_PASSWORD = "owner-password-for-tests";

  private MigratedDatabase() {}

  /** A started container with the bootstrap run, but no migration yet. */
  public static PostgreSQLContainer bootstrapped() {
    PostgreSQLContainer postgres =
        TestDatabase.newContainer()
            .withCopyFileToContainer(
                MountableFile.forHostPath("db/bootstrap.sql"), "/bootstrap.sql");
    postgres.start();
    ExecResult result = bootstrap(postgres, true);
    assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    return postgres;
  }

  /** A started container with the bootstrap and the migrations done. */
  public static PostgreSQLContainer migrated() {
    PostgreSQLContainer postgres = bootstrapped();
    io.github.szino.timeledger.ops.MigrateCommand.migrate(settings(postgres));
    return postgres;
  }

  /** Runs {@code db/bootstrap.sql} with psql, with or without the role variables. */
  public static ExecResult bootstrap(PostgreSQLContainer postgres, boolean withVariables) {
    try {
      String[] psql = {
        "psql",
        "-v",
        "ON_ERROR_STOP=1",
        "-U",
        postgres.getUsername(),
        "-d",
        postgres.getDatabaseName(),
        "-f",
        "/bootstrap.sql"
      };
      if (!withVariables) {
        return postgres.execInContainer(psql);
      }
      String[] command = new String[psql.length + 5];
      command[0] = "env";
      command[1] = "TIMELEDGER_DB_USER=" + APP;
      command[2] = "TIMELEDGER_DB_PASSWORD=" + APP_PASSWORD;
      command[3] = "TIMELEDGER_DB_OWNER_USER=" + OWNER;
      command[4] = "TIMELEDGER_DB_OWNER_PASSWORD=" + OWNER_PASSWORD;
      System.arraycopy(psql, 0, command, 5, psql.length);
      return postgres.execInContainer(command);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  /** The settings of the {@code migrate} command for this container. */
  public static MigrateProperties settings(PostgreSQLContainer postgres) {
    return new MigrateProperties(
        postgres.getHost(),
        postgres.getMappedPort(5432),
        postgres.getDatabaseName(),
        APP,
        "disable",
        "",
        new MigrateProperties.Owner(OWNER, OWNER_PASSWORD));
  }

  /** The command-line form of {@link #settings}, as the environment variables would give them. */
  public static String[] arguments(PostgreSQLContainer postgres) {
    return new String[] {
      "--timeledger.db.host=" + postgres.getHost(),
      "--timeledger.db.port=" + postgres.getMappedPort(5432),
      "--timeledger.db.name=" + postgres.getDatabaseName(),
      "--timeledger.db.user=" + APP,
      "--timeledger.db.sslmode=disable",
      "--timeledger.db.owner.user=" + OWNER,
      "--timeledger.db.owner.password=" + OWNER_PASSWORD
    };
  }

  public static Connection asApp(PostgreSQLContainer postgres) throws SQLException {
    return DriverManager.getConnection(postgres.getJdbcUrl(), APP, APP_PASSWORD);
  }

  public static Connection asOwner(PostgreSQLContainer postgres) throws SQLException {
    return DriverManager.getConnection(postgres.getJdbcUrl(), OWNER, OWNER_PASSWORD);
  }

  /** The server's administrator: a superuser, which row-level security does not bind. */
  public static Connection asAdministrator(PostgreSQLContainer postgres) throws SQLException {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }
}
