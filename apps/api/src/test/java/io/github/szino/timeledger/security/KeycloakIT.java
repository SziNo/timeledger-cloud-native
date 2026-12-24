package io.github.szino.timeledger.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.demo.DemoData;
import io.github.szino.timeledger.ops.SeedDemoCommand;
import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.KeycloakLogin;
import io.github.szino.timeledger.support.KeycloakRealm;
import io.github.szino.timeledger.support.MigratedDatabase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The local Keycloak with the committed realm, end to end: a demo user signs in like a browser, and
 * the API accepts the access token. A user cannot move themselves to another tenant.
 */
@DirtiesContext
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class KeycloakIT {

  /**
   * The image of the local stack, read from the FROM line of {@code dev/keycloak/Dockerfile}: the
   * one place where it is pinned (apps/compose.yaml builds from that file too).
   */
  static final String IMAGE = keycloakImage();

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final PostgreSQLContainer POSTGRES = MigratedDatabase.migrated();

  @SuppressWarnings("resource") // stopped in stop()
  static final GenericContainer<?> KEYCLOAK =
      new GenericContainer<>(IMAGE)
          .withCommand("start-dev", "--import-realm")
          .withCopyFileToContainer(
              MountableFile.forHostPath(KeycloakRealm.FILE),
              "/opt/keycloak/data/import/timeledger-realm.json")
          .withExposedPorts(8080)
          .waitingFor(
              Wait.forHttp("/realms/timeledger/.well-known/openid-configuration")
                  .forPort(8080)
                  .withStartupTimeout(Duration.ofMinutes(3)));

  static {
    KEYCLOAK.start();
  }

  static final DemoData.Member USER = KeycloakRealm.members().getFirst();

  @DynamicPropertySource
  static void settings(DynamicPropertyRegistry registry) {
    registry.add("timeledger.db.host", POSTGRES::getHost);
    registry.add("timeledger.db.port", () -> POSTGRES.getMappedPort(5432));
    registry.add("timeledger.db.name", POSTGRES::getDatabaseName);
    registry.add("timeledger.db.user", () -> MigratedDatabase.APP);
    registry.add("timeledger.db.password", () -> MigratedDatabase.APP_PASSWORD);
    registry.add("timeledger.db.sslmode", () -> "disable");
    registry.add("timeledger.auth.issuer", KeycloakIT::realmUrl);
    registry.add("timeledger.auth.jwks.uri", () -> realmUrl() + "/protocol/openid-connect/certs");
    registry.add("timeledger.auth.client.id", () -> KeycloakRealm.CLIENT);
  }

  @BeforeAll
  static void demoData() {
    String[] args = {
      "--anchor-week=2026-12-21",
      "--timeledger.db.host=" + POSTGRES.getHost(),
      "--timeledger.db.port=" + POSTGRES.getMappedPort(5432),
      "--timeledger.db.name=" + POSTGRES.getDatabaseName(),
      "--timeledger.db.user=" + MigratedDatabase.APP,
      "--timeledger.db.password=" + MigratedDatabase.APP_PASSWORD,
      "--timeledger.db.sslmode=disable",
      "--timeledger.db.owner.user=" + MigratedDatabase.OWNER,
      "--timeledger.db.owner.password=" + MigratedDatabase.OWNER_PASSWORD
    };
    assertThat(SeedDemoCommand.run(args, Clock.systemUTC(), System.err)).isEqualTo(0);
  }

  @AfterAll
  static void stop() {
    KEYCLOAK.stop();
    POSTGRES.stop();
  }

  @Autowired Environment environment;

  @Test
  void aDemoUserSignsInAndTheApiKnowsThem() throws IOException, InterruptedException {
    String token = webToken();
    JsonNode claims = claims(token);
    assertThat(claims.get("tenant_id").asString()).isEqualTo(USER.tenantId().toString());
    assertThat(claims.get("email").asString()).isEqualTo(USER.email());
    assertThat(claims.get("email_verified").asBoolean()).isTrue();

    HttpResponse<String> me =
        new Http(environment).api("GET", "/api/me", "Authorization", "Bearer " + token);
    assertThat(me.statusCode()).isEqualTo(200);
    JsonNode body = JSON.readTree(me.body());
    assertThat(body.get("id").asString()).isEqualTo(USER.id().toString());
    assertThat(body.get("role").asString()).isEqualTo(USER.role());
  }

  /**
   * Refresh token rotation (A6a): each refresh gives a new refresh token, and an old one is
   * refused, so a stolen refresh token works at most until its owner refreshes again.
   */
  @Test
  void aRefreshTokenWorksOnlyOnce() throws IOException, InterruptedException {
    JsonNode first =
        KeycloakLogin.tokens(
            realmUrl(),
            KeycloakRealm.CLIENT,
            KeycloakRealm.WEB_ORIGIN + "/",
            USER.email(),
            KeycloakRealm.PASSWORD);
    String used = first.get("refresh_token").asString();

    HttpResponse<String> refreshed = KeycloakLogin.refresh(realmUrl(), KeycloakRealm.CLIENT, used);
    assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
    String next = JSON.readTree(refreshed.body()).get("refresh_token").asString();
    assertThat(next).isNotEqualTo(used);

    HttpResponse<String> again = KeycloakLogin.refresh(realmUrl(), KeycloakRealm.CLIENT, used);
    assertThat(again.statusCode()).as(again.body()).isEqualTo(400);
    assertThat(JSON.readTree(again.body()).get("error").asString()).isEqualTo("invalid_grant");
  }

  @Test
  void aUserCannotChangeTheirOwnTenantOrEMail() throws IOException, InterruptedException {
    String account = realmUrl() + "/account/";
    String token =
        KeycloakLogin.accessToken(
            realmUrl(), "account-console", account + "*", USER.email(), KeycloakRealm.PASSWORD);
    HttpClient http = HttpClient.newHttpClient();
    HttpResponse<String> mine =
        http.send(
            HttpRequest.newBuilder(URI.create(account))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json")
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(mine.statusCode()).isEqualTo(200);
    // One change at a time: each must be refused for its own field, as read-only.
    ObjectNode otherTenant = (ObjectNode) JSON.readTree(mine.body());
    otherTenant.putObject("attributes").putArray("tenant_id").add(UUID.randomUUID().toString());
    assertReadOnly(http, account, token, otherTenant, "tenant_id");
    ObjectNode otherEmail = (ObjectNode) JSON.readTree(mine.body());
    otherEmail.put("email", "someone-else@example.com");
    assertReadOnly(http, account, token, otherEmail, "email");

    JsonNode claims = claims(webToken());
    assertThat(claims.get("tenant_id").asString()).isEqualTo(USER.tenantId().toString());
    assertThat(claims.get("email").asString()).isEqualTo(USER.email());
  }

  private static void assertReadOnly(
      HttpClient http, String account, String token, ObjectNode changed, String field)
      throws IOException, InterruptedException {
    HttpResponse<String> update =
        http.send(
            HttpRequest.newBuilder(URI.create(account))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(changed)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(update.statusCode()).as(update.body()).isEqualTo(400);
    JsonNode errors = JSON.readTree(update.body()).get("errors");
    assertThat(errors).as(update.body()).hasSize(1);
    assertThat(errors.get(0).get("field").asString()).isEqualTo(field);
    assertThat(errors.get(0).get("errorMessage").asString())
        .isEqualTo("error-user-attribute-read-only");
  }

  private static String webToken() throws IOException, InterruptedException {
    // The realm allows only http://localhost:4200/* back: the code is read from the redirect,
    // which is never followed.
    return KeycloakLogin.accessToken(
        realmUrl(),
        KeycloakRealm.CLIENT,
        KeycloakRealm.WEB_ORIGIN + "/",
        USER.email(),
        KeycloakRealm.PASSWORD);
  }

  private static JsonNode claims(String token) {
    int start = token.indexOf('.') + 1;
    String payload = token.substring(start, token.indexOf('.', start));
    return JSON.readTree(Base64.getUrlDecoder().decode(payload));
  }

  static String keycloakImage() {
    try {
      return Files.readAllLines(Path.of("dev/keycloak/Dockerfile")).stream()
          .filter(line -> line.startsWith("FROM "))
          .map(line -> line.substring("FROM ".length()).strip())
          .filter(image -> image.contains("@sha256:"))
          .findFirst()
          .orElseThrow(() -> new IllegalStateException("No pinned FROM line in the Dockerfile."));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static String realmUrl() {
    return "http://"
        + KEYCLOAK.getHost()
        + ":"
        + KEYCLOAK.getMappedPort(8080)
        + "/realms/timeledger";
  }
}
