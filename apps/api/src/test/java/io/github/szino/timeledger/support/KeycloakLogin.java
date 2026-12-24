package io.github.szino.timeledger.support;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Signs in to Keycloak the way a browser does: the authorization code flow with PKCE (S256), the
 * login form, then the code for tokens. The realm allows no other way (no password grant).
 */
public final class KeycloakLogin {

  private static final Pattern FORM_ACTION = Pattern.compile("action=\"([^\"]+)\"");
  private static final Pattern CODE = Pattern.compile("[?&]code=([^&]+)");

  private KeycloakLogin() {}

  /** The access token of {@code username} for {@code client}. */
  public static String accessToken(
      String realmUrl, String client, String redirectUri, String username, String password)
      throws IOException, InterruptedException {
    return tokens(realmUrl, client, redirectUri, username, password).get("access_token").asString();
  }

  /** The token response of a sign-in: the access, refresh and ID tokens. */
  public static JsonNode tokens(
      String realmUrl, String client, String redirectUri, String username, String password)
      throws IOException, InterruptedException {
    HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    String verifier = random();
    String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(verifier));
    String authorize =
        realmUrl
            + "/protocol/openid-connect/auth?"
            + form(
                Map.of(
                    "client_id",
                    client,
                    "response_type",
                    "code",
                    "scope",
                    "openid",
                    "redirect_uri",
                    redirectUri,
                    "state",
                    random(),
                    "code_challenge",
                    challenge,
                    "code_challenge_method",
                    "S256"));
    HttpResponse<String> page =
        http.send(HttpRequest.newBuilder(URI.create(authorize)).build(), body());
    Matcher action = FORM_ACTION.matcher(page.body());
    if (page.statusCode() != 200 || !action.find()) {
      throw new IllegalStateException("No login form: " + page.statusCode());
    }
    // The login form needs the cookies of the page. Passed by hand: the JDK's cookie store does
    // not send cookies back to a host without a dot, such as localhost.
    String cookies =
        page.headers().allValues("Set-Cookie").stream()
            .map(cookie -> cookie.substring(0, cookie.indexOf(';')))
            .collect(Collectors.joining("; "));
    HttpResponse<String> login =
        http.send(
            HttpRequest.newBuilder(
                    post(
                        action.group(1).replace("&amp;", "&"),
                        Map.of("username", username, "password", password, "credentialId", "")),
                    (name, value) -> true)
                .header("Cookie", cookies)
                .build(),
            body());
    String location = login.headers().firstValue("Location").orElse("");
    Matcher code = CODE.matcher(location);
    if (login.statusCode() != 302
        || !location.startsWith(redirectUri.replace("*", ""))
        || !code.find()) {
      throw new IllegalStateException("The sign-in failed: " + login.statusCode());
    }
    HttpResponse<String> tokens =
        http.send(
            post(
                realmUrl + "/protocol/openid-connect/token",
                Map.of(
                    "grant_type", "authorization_code",
                    "client_id", client,
                    "code", code.group(1),
                    "redirect_uri", redirectUri,
                    "code_verifier", verifier)),
            body());
    if (tokens.statusCode() != 200) {
      throw new IllegalStateException("No tokens: " + tokens.statusCode() + " " + tokens.body());
    }
    return JsonMapper.shared().readTree(tokens.body());
  }

  /** Trades a refresh token for new tokens, as the frontend does; the raw answer. */
  public static HttpResponse<String> refresh(String realmUrl, String client, String refreshToken)
      throws IOException, InterruptedException {
    return HttpClient.newHttpClient()
        .send(
            post(
                realmUrl + "/protocol/openid-connect/token",
                Map.of(
                    "grant_type", "refresh_token",
                    "client_id", client,
                    "refresh_token", refreshToken)),
            body());
  }

  private static HttpRequest post(String url, Map<String, String> fields) {
    return HttpRequest.newBuilder(URI.create(url))
        .header("Content-Type", "application/x-www-form-urlencoded")
        .POST(HttpRequest.BodyPublishers.ofString(form(new LinkedHashMap<>(fields))))
        .build();
  }

  private static String form(Map<String, String> fields) {
    return fields.entrySet().stream()
        .map(e ->
            URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)
                + "="
                + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
        .collect(Collectors.joining("&"));
  }

  private static HttpResponse.BodyHandler<String> body() {
    return HttpResponse.BodyHandlers.ofString();
  }

  private static String random() {
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static byte[] sha256(String text) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
