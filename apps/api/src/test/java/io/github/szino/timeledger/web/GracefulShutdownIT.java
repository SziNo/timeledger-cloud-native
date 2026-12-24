package io.github.szino.timeledger.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.TimeledgerApplication;
import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.TestDatabase;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * On shutdown (SIGTERM on the platform) a request in flight still gets its answer. The application
 * is started by hand here, because the test closes it.
 */
@Testcontainers
class GracefulShutdownIT {

  @Container static final PostgreSQLContainer POSTGRES = TestDatabase.newContainer();

  @Test
  void aRequestInFlightFinishesDuringShutdown() throws Exception {
    ConfigurableApplicationContext context =
        new SpringApplication(TimeledgerApplication.class)
            .run(
                "--server.port=0",
                "--management.server.port=0",
                "--timeledger.db.host=" + POSTGRES.getHost(),
                "--timeledger.db.port=" + POSTGRES.getMappedPort(5432),
                "--timeledger.db.name=" + POSTGRES.getDatabaseName(),
                "--timeledger.db.user=" + POSTGRES.getUsername(),
                "--timeledger.db.password=" + POSTGRES.getPassword(),
                "--timeledger.db.sslmode=disable");
    int port = new Http(context.getEnvironment()).apiPort();

    CompletableFuture<HttpResponse<String>> inFlight =
        CompletableFuture.supplyAsync(() -> Http.send(port, "GET", "/api/test-slow?millis=2000"));
    TimeUnit.MILLISECONDS.sleep(500); // the request is now being served

    long start = System.nanoTime();
    context.close(); // what SIGTERM triggers through the shutdown hook
    Duration shutdown = Duration.ofNanos(System.nanoTime() - start);

    HttpResponse<String> response = inFlight.get(10, TimeUnit.SECONDS);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("done");
    assertThat(shutdown).isLessThan(Duration.ofSeconds(25));
  }
}
