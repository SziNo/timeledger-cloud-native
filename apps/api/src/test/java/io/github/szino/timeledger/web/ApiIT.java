package io.github.szino.timeledger.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.szino.timeledger.support.Http;
import io.github.szino.timeledger.support.TestDatabase;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The platform contract, checked through the real application: real HTTP on the real ports, the
 * real filters and the real DispatcherServlet, a real PostgreSQL 18.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "management.server.port=0")
class ApiIT {

  @Container static final PostgreSQLContainer POSTGRES = TestDatabase.newContainer();

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    TestDatabase.register(registry, POSTGRES);
  }

  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Autowired Environment environment;

  private Http http() {
    return new Http(environment);
  }

  @Test
  void versionAnswersWithJson() {
    HttpResponse<String> response = http().api("GET", "/api/version");
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode body = JSON.readTree(response.body());
    assertThat(body.get("version").asString()).isEqualTo("0.1.0");
    assertThat(body.has("commit")).isTrue();
  }

  @Test
  void headOnAGetRouteAnswersLikeGetWithoutABody() {
    HttpResponse<String> get = http().api("GET", "/api/version");
    HttpResponse<String> head = http().api("HEAD", "/api/version");
    assertThat(head.statusCode()).isEqualTo(200);
    assertThat(head.body()).isEmpty();
    assertThat(head.headers().firstValue("Content-Type"))
        .isEqualTo(get.headers().firstValue("Content-Type"));
    assertThat(head.headers().firstValue("Content-Length"))
        .isEqualTo(get.headers().firstValue("Content-Length"));
  }

  // Unknown paths outside /api: under /api, a request without a token gets 401 before anything
  // else, so nobody can find out which routes exist (see AuthIT for the 404 of a member).
  @Test
  void anUnknownPathIsA404Problem() {
    HttpResponse<String> response =
        http().api("GET", "/nothing-here", "X-Request-Id", "req-404-test");
    assertProblem(response, 404);
    assertThat(JSON.readTree(response.body()).get("requestId").asString())
        .isEqualTo("req-404-test");
  }

  /** The OpenAPI document is made by a test and committed; the running API never serves it. */
  @Test
  void theOpenApiDocumentIsNotServed() {
    for (String path : List.of("/v3/api-docs", "/v3/api-docs.yaml", "/swagger-ui.html")) {
      assertProblem(http().api("GET", path), 404);
    }
    assertThat(http().management("/v3/api-docs").statusCode()).isEqualTo(404);
  }

  @Test
  void aWrongMethodIsA405Problem() {
    assertProblem(http().api("DELETE", "/api/version"), 405);
  }

  @Test
  void anErrorIsAProblemEvenWhenTheClientAsksForHtml() {
    assertProblem(http().api("GET", "/nothing-here", "Accept", "text/html"), 404);
  }

  @Test
  void anUnexpectedErrorIsA500ProblemWithoutInternals(CapturedOutput output) {
    HttpResponse<String> response = http().api("GET", "/api/test-fail");
    assertProblem(response, 500);
    assertThat(response.body()).doesNotContain("secret internal detail");
    // The details are in the log instead, for the operator.
    assertThat(output).contains("secret internal detail");
  }

  @Test
  void healthAndMetricsAreOnlyOnTheManagementPort() {
    assertThat(http().management("/healthz").statusCode()).isEqualTo(200);
    assertThat(http().management("/readyz").statusCode()).isEqualTo(200);
    assertThat(http().management("/metrics").statusCode()).isEqualTo(200);

    for (String path : List.of("/healthz", "/readyz", "/metrics", "/health", "/actuator/health")) {
      assertThat(http().api("GET", path).statusCode()).as(path).isEqualTo(404);
    }
    assertThat(http().management("/api/version").statusCode()).isEqualTo(404);
  }

  @Test
  void metricsUseTheRouteTemplateNeverTheRawPath() {
    http().api("GET", "/api/test-items/42");
    http().api("GET", "/api/test-items/43");

    String metrics = http().management("/metrics").body();
    assertThat(metrics)
        .contains("http_server_requests_seconds_count{")
        .contains("uri=\"/api/test-items/{id}\"")
        .doesNotContain("uri=\"/api/test-items/42\"");
  }

  @Test
  void writesOneJsonRequestLogLineWithTheStableFields(CapturedOutput output) {
    http()
        .api(
            "GET",
            "/api/test-items/7",
            "X-Request-Id",
            "req-log-test",
            // The test client connects from 127.0.0.1, a trusted proxy by default.
            "X-Forwarded-For",
            "198.51.100.23");

    JsonNode line = requestLogLine(output, "req-log-test");
    assertThat(line.get("logger").asString()).isEqualTo("timeledger.request");
    assertThat(line.get("level").asString()).isEqualTo("INFO");
    assertThat(line.get("method").asString()).isEqualTo("GET");
    assertThat(line.get("path").asString()).isEqualTo("/api/test-items/{id}");
    assertThat(line.get("status").asInt()).isEqualTo(200);
    assertThat(line.get("durationMs").isNumber()).isTrue();
    assertThat(line.get("ip").asString()).isEqualTo("198.51.100.23");
    assertThat(line.has("tenant")).isTrue();
    assertThat(line.has("timestamp")).isTrue();
  }

  @Test
  void logsAnUnknownPathAsUnmatched(CapturedOutput output) {
    http().api("GET", "/nothing/99", "X-Request-Id", "req-unmatched");
    JsonNode line = requestLogLine(output, "req-unmatched");
    assertThat(line.get("path").asString()).isEqualTo("UNMATCHED");
    assertThat(line.get("status").asInt()).isEqualTo(404);
  }

  @Test
  void echoesTheRequestIdOrMakesOne() {
    assertThat(
            http()
                .api("GET", "/api/version", "X-Request-Id", "abc-1")
                .headers()
                .firstValue("X-Request-Id"))
        .hasValue("abc-1");
    assertThat(http().api("GET", "/api/version").headers().firstValue("X-Request-Id"))
        .hasValueSatisfying(id -> assertThat(id).matches("[0-9a-f-]{36}"));
  }

  @Test
  void healthProbesAreNotInTheRequestLog(CapturedOutput output) {
    http().management("/healthz");
    http().management("/metrics");
    assertThat(output.getOut())
        .doesNotContain("\"path\":\"/healthz\"")
        .doesNotContain("/metrics\"");
  }

  private static void assertProblem(HttpResponse<String> response, int status) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
    JsonNode body = JSON.readTree(response.body());
    assertThat(body.get("status").asInt()).isEqualTo(status);
    assertThat(body.has("title")).isTrue();
    assertThat(response.body()).doesNotContain("trace").doesNotContain("Exception");
  }

  private static JsonNode requestLogLine(CapturedOutput output, String requestId) {
    return Arrays.stream(output.getOut().split("\n"))
        .filter(line -> line.startsWith("{") && line.contains("\"timeledger.request\""))
        .map(JSON::readTree)
        .filter(node -> requestId.equals(node.path("requestId").asString()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no request log line for " + requestId));
  }
}
