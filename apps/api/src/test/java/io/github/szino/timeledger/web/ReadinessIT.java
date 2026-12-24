package io.github.szino.timeledger.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.TestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Liveness never depends on the database; readiness does. The database is stopped in the middle of
 * the test, so this class has its own container and its own application context.
 */
@DirtiesContext
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class ReadinessIT {

  static final PostgreSQLContainer POSTGRES = TestDatabase.newContainer();

  static {
    POSTGRES.start();
  }

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    TestDatabase.register(registry, POSTGRES);
  }

  @Autowired Environment environment;

  @Test
  void readinessFollowsTheDatabaseLivenessDoesNot() {
    Http http = new Http(environment);
    assertThat(http.management("/readyz").statusCode()).isEqualTo(200);
    assertThat(http.management("/healthz").statusCode()).isEqualTo(200);

    POSTGRES.stop();

    assertThat(http.management("/readyz").statusCode()).isEqualTo(503);
    assertThat(http.management("/healthz").statusCode()).isEqualTo(200);
    // The API itself still answers.
    assertThat(http.api("GET", "/api/version").statusCode()).isEqualTo(200);
  }
}
