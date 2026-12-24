package io.github.szino.timeledger.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.MigratedDatabase;
import io.github.szino.timeledger.support.TestIdentityProvider;
import io.github.szino.timeledger.support.TestMembers;
import io.github.szino.timeledger.support.TestTenants;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Key rotation: when a token names a key id that is not in the cache, the application reads the
 * keys again, so tokens signed with the provider's new key work at once.
 */
@DirtiesContext
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class KeyRotationIT {

  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();
  static final TestIdentityProvider IDP;

  static {
    try {
      IDP = new TestIdentityProvider();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static UUID tenant;

  @DynamicPropertySource
  static void settings(DynamicPropertyRegistry registry) {
    registry.add("timeledger.db.host", POSTGRES::getHost);
    registry.add("timeledger.db.port", () -> POSTGRES.getMappedPort(5432));
    registry.add("timeledger.db.name", POSTGRES::getDatabaseName);
    registry.add("timeledger.db.user", () -> MigratedDatabase.APP);
    registry.add("timeledger.db.password", () -> MigratedDatabase.APP_PASSWORD);
    registry.add("timeledger.db.sslmode", () -> "disable");
    registry.add("timeledger.auth.issuer", () -> TestIdentityProvider.ISSUER);
    registry.add("timeledger.auth.jwks.uri", IDP::jwksUri);
    registry.add("timeledger.auth.client.id", () -> TestIdentityProvider.CLIENT);
  }

  @BeforeAll
  static void member() throws SQLException {
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      tenant = TestTenants.create(owner, "Rotation Ltd").id();
      TestMembers.add(owner, tenant, "member@keys.example.com", "member", true, "sub-keys");
    }
  }

  @AfterAll
  static void stop() {
    IDP.close();
    POSTGRES.stop();
  }

  @Autowired Environment environment;

  @Test
  @Order(1)
  void theKeysAreReadWhenTheFirstTokenArrives() {
    assertThat(IDP.keyReads()).isZero();
    assertThat(me(IDP.token(tenant, "sub-keys", "member@keys.example.com")).statusCode())
        .isEqualTo(200);
    assertThat(IDP.keyReads()).isEqualTo(1);
    // Cached: the next token needs no read.
    assertThat(me(IDP.token(tenant, "sub-keys", "member@keys.example.com")).statusCode())
        .isEqualTo(200);
    assertThat(IDP.keyReads()).isEqualTo(1);
  }

  @Test
  @Order(2)
  void aTokenWithANewKeyIdMakesTheApplicationReadTheKeysAgain() {
    int before = IDP.keyReads();
    IDP.rotate();
    assertThat(me(IDP.token(tenant, "sub-keys", "member@keys.example.com")).statusCode())
        .isEqualTo(200);
    assertThat(IDP.keyReads()).isGreaterThan(before);
  }

  private HttpResponse<String> me(String token) {
    return http().api("GET", "/api/me", "Authorization", "Bearer " + token);
  }

  private Http http() {
    return new Http(environment);
  }
}
