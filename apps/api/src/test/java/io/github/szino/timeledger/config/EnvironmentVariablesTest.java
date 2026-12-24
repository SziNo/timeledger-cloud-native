package io.github.szino.timeledger.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** The documented environment variable names really reach the settings. */
class EnvironmentVariablesTest {

  @Test
  void bindsTheDocumentedVariableNames() {
    StandardEnvironment environment = new StandardEnvironment();
    environment
        .getPropertySources()
        .addFirst(
            new SystemEnvironmentPropertySource(
                // Spring Boot maps FOO_BAR names only for a source named like the real one.
                "test-" + StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                Map.of(
                    "TIMELEDGER_DB_HOST", "db.example.com",
                    "TIMELEDGER_DB_PORT", "6543",
                    "TIMELEDGER_DB_NAME", "timeledger",
                    "TIMELEDGER_DB_USER", "timeledger_app",
                    "TIMELEDGER_DB_PASSWORD", "not-a-real-password",
                    "TIMELEDGER_DB_SSLMODE", "verify-full",
                    "TIMELEDGER_DB_SSLROOTCERT", "/etc/ssl/rds/global-bundle.pem",
                    "TIMELEDGER_TRUSTED_PROXIES", "10.0.0.0/16,fd00::/8")));
    ConfigurationPropertySources.attach(environment);

    TimeledgerProperties properties =
        Binder.get(environment).bindOrCreate("timeledger", TimeledgerProperties.class);

    assertThat(properties.db().jdbcUrl())
        .isEqualTo(
            "jdbc:postgresql://db.example.com:6543/timeledger"
                + "?sslmode=verify-full&sslrootcert=/etc/ssl/rds/global-bundle.pem");
    assertThat(properties.db().user()).isEqualTo("timeledger_app");
    assertThat(properties.trusted().proxies()).containsExactly("10.0.0.0/16", "fd00::/8");
    assertThat(properties.db().toString()).doesNotContain("not-a-real-password");
  }

  @Test
  void hasSafeDefaults() {
    TimeledgerProperties properties =
        Binder.get(new StandardEnvironment())
            .bindOrCreate("timeledger", TimeledgerProperties.class);
    assertThat(properties.db().port()).isEqualTo(5432);
    assertThat(properties.db().sslmode()).isEqualTo("verify-full");
    assertThat(properties.trusted().proxies()).contains("10.0.0.0/8", "fc00::/7");
  }
}
