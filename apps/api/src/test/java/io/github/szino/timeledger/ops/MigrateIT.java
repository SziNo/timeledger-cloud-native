package io.github.szino.timeledger.ops;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.MigratedDatabase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;

class MigrateIT {

  @Test
  void twoCopiesAtOnceApplyEachMigrationOnceAndALaterRunHasNothingToDo() throws Exception {
    try (PostgreSQLContainer postgres = MigratedDatabase.bootstrapped()) {
      MigrateProperties settings = MigratedDatabase.settings(postgres);
      Callable<MigrateResult> migrate = () -> MigrateCommand.migrate(settings);
      try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
        List<Future<MigrateResult>> results = pool.invokeAll(List.of(migrate, migrate));
        int executed = 0;
        for (Future<MigrateResult> result : results) {
          executed += result.get().migrationsExecuted;
        }
        assertThat(executed).isEqualTo(migrations());
      }

      // The command itself, with its settings check and JSON logs: exit code 0, nothing to do.
      assertThat(MigrateCommand.run(MigratedDatabase.arguments(postgres))).isZero();
      try (Connection admin = MigratedDatabase.asAdministrator(postgres);
          Statement statement = admin.createStatement();
          ResultSet rows =
              statement.executeQuery(
                  "select count(*) from timeledger.flyway_schema_history where success")) {
        rows.next();
        assertThat(rows.getInt(1)).isEqualTo(migrations());
      }
    }
  }

  /** How many migrations there are: each must be applied exactly once. */
  private static int migrations() throws IOException {
    try (Stream<Path> files = Files.list(Path.of("src/main/resources/db/migration"))) {
      return (int) files.filter(file -> file.getFileName().toString().startsWith("V")).count();
    }
  }

  @Test
  void aFailedMigrationExitsWith1() {
    try (PostgreSQLContainer postgres = MigratedDatabase.bootstrapped()) {
      String[] arguments = MigratedDatabase.arguments(postgres);
      // A wrong owner password: Flyway cannot connect.
      arguments[arguments.length - 1] = "--timeledger.db.owner.password=wrong";
      assertThat(MigrateCommand.run(arguments)).isEqualTo(1);
    }
  }

  @Test
  void theBootstrapNamesAMissingVariable() {
    try (PostgreSQLContainer postgres =
        io.github.szino.timeledger.support.TestDatabase.newContainer()
            .withCopyFileToContainer(
                org.testcontainers.utility.MountableFile.forHostPath("db/bootstrap.sql"),
                "/bootstrap.sql")) {
      postgres.start();
      ExecResult result = MigratedDatabase.bootstrap(postgres, false);
      assertThat(result.getExitCode()).isNotZero();
      assertThat(result.getStderr()).contains("TIMELEDGER_DB_USER is not set");
    }
  }
}
