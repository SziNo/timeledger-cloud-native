package io.github.szino.timeledger.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.Http;
import java.io.IOException;
import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The process starts while the database is unreachable: the platform's first deploy, or an outage
 * of the database, must not keep the pods from starting, and must not slow the start down.
 */
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class NoDatabaseAtStartIT {

  static final AtomicInteger CONNECTIONS_ASKED = new AtomicInteger();
  static final AtomicInteger CONNECTIONS_ASKED_DURING_START = new AtomicInteger(-1);

  @TestConfiguration
  static class CountConnections {

    /** Counts every request for a connection, made by anybody. */
    @Bean
    static BeanPostProcessor countingDataSource() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
          if (bean instanceof DataSource dataSource) {
            return new DelegatingDataSource(dataSource) {
              @Override
              public Connection getConnection() throws SQLException {
                CONNECTIONS_ASKED.incrementAndGet();
                return super.getConnection();
              }
            };
          }
          return bean;
        }
      };
    }

    @EventListener(ApplicationReadyEvent.class)
    void started() {
      CONNECTIONS_ASKED_DURING_START.set(CONNECTIONS_ASKED.get());
    }
  }

  @DynamicPropertySource
  static void unreachableDatabase(DynamicPropertyRegistry registry) throws IOException {
    int freePort;
    try (ServerSocket socket = new ServerSocket(0)) {
      freePort = socket.getLocalPort(); // closed again: nothing listens there
    }
    int port = freePort;
    registry.add("timeledger.db.host", () -> "127.0.0.1");
    registry.add("timeledger.db.port", () -> port);
    registry.add("timeledger.db.name", () -> "timeledger");
    registry.add("timeledger.db.user", () -> "timeledger_app");
    registry.add("timeledger.db.password", () -> "unused");
    registry.add("timeledger.db.sslmode", () -> "disable");
  }

  @Autowired Environment environment;

  @Test
  void startsWithoutAskingForAConnection() {
    // Each request for a connection during the start would wait for the connection timeout
    // (3 s) while the database is down, and make every start that much slower.
    assertThat(CONNECTIONS_ASKED_DURING_START.get()).isZero();
  }

  @Test
  void isAliveButNotReady() {
    Http http = new Http(environment);
    assertThat(http.management("/healthz").statusCode()).isEqualTo(200);
    assertThat(http.management("/readyz").statusCode()).isEqualTo(503);
  }
}
