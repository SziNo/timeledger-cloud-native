package io.github.szino.timeledger.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.szino.timeledger.TimeledgerApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class MissingSettingsTest {

  @Test
  void namesEveryMissingEnvironmentVariable(CapturedOutput output) {
    Throwable failure =
        catchThrowable(() ->
            new SpringApplication(TimeledgerApplication.class)
                .run("--server.port=0", "--management.server.port=0"));
    assertThat(failure).isNotNull();

    FailureAnalysis analysis = new MissingSettingsFailureAnalyzer().analyze(failure);
    assertThat(analysis).isNotNull();
    assertThat(analysis.getDescription())
        .contains("TIMELEDGER_DB_HOST: must not be blank")
        .contains("TIMELEDGER_DB_NAME: must not be blank")
        .contains("TIMELEDGER_DB_USER: must not be blank")
        .contains("TIMELEDGER_DB_PASSWORD: must not be blank")
        // Settings with a default are not reported.
        .doesNotContain("TIMELEDGER_DB_PORT");
    // The same text is what an operator sees on the console.
    assertThat(output).contains("TIMELEDGER_DB_HOST: must not be blank");
  }

  @Test
  void convertsPropertyNamesToEnvironmentVariables() {
    assertThat(MissingSettingsFailureAnalyzer.toEnvironmentVariable("timeledger.db.sslrootcert"))
        .isEqualTo("TIMELEDGER_DB_SSLROOTCERT");
    assertThat(
            MissingSettingsFailureAnalyzer.toEnvironmentVariable("timeledger.trusted.proxies[0]"))
        .isEqualTo("TIMELEDGER_TRUSTED_PROXIES");
  }
}
