package io.github.szino.timeledger.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;

/** Real HTTP calls to the running application, on the API port or the management port. */
public final class Http {

  private static final HttpClient CLIENT =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  private final Environment environment;

  public Http(Environment environment) {
    this.environment = environment;
  }

  public HttpResponse<String> api(String method, String path, String... headers) {
    return send(port("local.server.port"), method, path, headers);
  }

  public HttpResponse<String> management(String path) {
    return send(port("local.management.port"), "GET", path);
  }

  public int apiPort() {
    return port("local.server.port");
  }

  public int managementPort() {
    return port("local.management.port");
  }

  private int port(String property) {
    return environment.getRequiredProperty(property, Integer.class);
  }

  public static HttpResponse<String> send(int port, String method, String path, String... headers) {
    return sendWithBody(port, method, path, null, headers);
  }

  /** A request on the API port with a JSON body and a bearer token. */
  public HttpResponse<String> json(String method, String path, String token, String body) {
    return sendWithBody(
        apiPort(),
        method,
        path,
        body,
        "Authorization",
        "Bearer " + token,
        "Content-Type",
        "application/json");
  }

  /** A request on the API port with a bearer token and no body. */
  public HttpResponse<String> as(String method, String path, String token) {
    return api(method, path, "Authorization", "Bearer " + token);
  }

  private static HttpResponse<String> sendWithBody(
      int port, String method, String path, @Nullable String body, String... headers) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(30))
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    if (headers.length > 0) {
      request.headers(headers);
    }
    try {
      return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
