package io.github.szino.timeledger.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.szino.timeledger.config.MissingSettingsFailureAnalyzer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.diagnostics.FailureAnalysis;

class MigrateSettingsTest {

  @Test
  void migrateAsksForTheOwnerButNotForTheAppsPassword() {
    Throwable failure = catchThrowable(() -> MigrateCommand.run(new String[0]));
    FailureAnalysis analysis = new MissingSettingsFailureAnalyzer().analyze(failure);

    assertThat(analysis).isNotNull();
    assertThat(analysis.getDescription())
        .contains("TIMELEDGER_DB_HOST: must not be blank")
        .contains("TIMELEDGER_DB_USER: must not be blank")
        .contains("TIMELEDGER_DB_OWNER_USER: must not be blank")
        .contains("TIMELEDGER_DB_OWNER_PASSWORD: must not be blank")
        .doesNotContain("TIMELEDGER_DB_PASSWORD");
  }

  @Test
  void theAppRoleMustBeAPlainSqlName() {
    Throwable failure =
        catchThrowable(() ->
            MigrateCommand.run(
                new String[] {
                  "--timeledger.db.host=localhost",
                  "--timeledger.db.name=timeledger",
                  "--timeledger.db.user=app\"; drop table tenants; --",
                  "--timeledger.db.owner.user=owner",
                  "--timeledger.db.owner.password=secret"
                }));
    FailureAnalysis analysis = new MissingSettingsFailureAnalyzer().analyze(failure);

    assertThat(analysis).isNotNull();
    assertThat(analysis.getDescription())
        .contains("TIMELEDGER_DB_USER: must be a lower-case SQL name");
  }
}
