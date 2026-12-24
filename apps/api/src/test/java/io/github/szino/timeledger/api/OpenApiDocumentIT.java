package io.github.szino.timeledger.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.MigratedDatabase;
import io.github.szino.timeledger.support.TestIdentityProvider;
import io.github.szino.timeledger.support.TestMembers;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The OpenAPI drift check, the backend half (A6a): the committed {@code openapi.json} must be the
 * document the code makes. After an API change, run this test with {@code
 * -Dtimeledger.openapi.write=true} to write the file, and commit it; the frontend's types are
 * generated from it, and CI checks that they are up to date too.
 */
@DirtiesContext
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "management.server.port=0",
      // Off in the application; on only here, under /api so the normal sign-in applies.
      "springdoc.api-docs.enabled=true",
      "springdoc.api-docs.path=/api/openapi.json"
    })
class OpenApiDocumentIT {

  static final Path FILE = Path.of("openapi.json");
  static final JsonMapper JSON =
      JsonMapper.builder()
          .enable(SerializationFeature.INDENT_OUTPUT)
          .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
          .build();
  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();
  static final TestIdentityProvider IDP;

  static {
    try {
      IDP = new TestIdentityProvider();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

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

  @AfterAll
  static void stop() {
    IDP.close();
    POSTGRES.stop();
  }

  @Autowired Environment environment;

  @Test
  void theCommittedDocumentIsWhatTheCodeMakes() throws IOException, SQLException {
    String document = JSON.writeValueAsString(JSON.readTree(fetch())) + "\n";
    if (Boolean.getBoolean("timeledger.openapi.write")) {
      Files.writeString(FILE, document);
    }
    assertThat(Files.readString(FILE))
        .as("openapi.json is out of date: run this test with -Dtimeledger.openapi.write=true")
        .isEqualTo(document);
  }

  @Test
  void theDocumentHasEveryApiRouteAndNoOtherPath() throws IOException, SQLException {
    JsonNode paths = JSON.readTree(fetch()).get("paths");
    assertThat(paths.propertyNames())
        .contains("/api/me", "/api/weeks/{weekStart}", "/api/reports", "/api/timesheets/{id}")
        .allSatisfy(path -> assertThat(path).startsWith("/api/"))
        // The routes that exist only in tests (support package) are not part of the API.
        .noneMatch(path -> path.startsWith("/api/test-"))
        .doesNotContain("/api/openapi.json");
  }

  private String fetch() throws SQLException {
    String key = UUID.randomUUID().toString().substring(0, 8);
    UUID tenant;
    try (Connection owner = MigratedDatabase.asOwner(POSTGRES)) {
      tenant = TestMembers.tenant(owner, "OpenAPI " + key);
      TestMembers.add(owner, tenant, "m@" + key + ".example.com", "member", true, "m-" + key);
    }
    String token = IDP.token(tenant, "m-" + key, "m@" + key + ".example.com");
    HttpResponse<String> response = new Http(environment).as("GET", "/api/openapi.json", token);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return response.body();
  }
}
