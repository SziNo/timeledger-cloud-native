package io.github.szino.timeledger.support;

import io.github.szino.timeledger.demo.DemoData;
import io.github.szino.timeledger.demo.DemoGenerator;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The local Keycloak realm ({@code dev/keycloak/timeledger-realm.json}), made from the demo data,
 * so its users are always the demo members. {@code KeycloakRealmTest} checks that the committed
 * file is what this makes; run it with {@code -Dtimeledger.realm.write=true} to write the file.
 *
 * <p>For local use only: every user's password is {@code demo}.
 */
public final class KeycloakRealm {

  public static final Path FILE = Path.of("dev/keycloak/timeledger-realm.json");
  public static final String REALM = "timeledger";
  public static final String CLIENT = "timeledger-web";
  public static final String PASSWORD = "demo";

  /** The development server (ng serve). */
  public static final String WEB_ORIGIN = "http://localhost:4200";

  /**
   * The local edge: the production build behind the reverse proxy of apps/compose.yaml, as
   * CloudFront will serve it.
   */
  public static final String EDGE_ORIGIN = "http://localhost:8000";

  static final JsonMapper JSON =
      JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

  private KeycloakRealm() {}

  /** The realm file's text. */
  public static String json() {
    return JSON.writeValueAsString(realm()) + "\n";
  }

  /** The demo members (they do not depend on the anchor week). */
  public static List<DemoData.Member> members() {
    return DemoGenerator.generate(DemoGenerator.SEED, LocalDate.of(2026, 12, 21)).members();
  }

  static Map<String, Object> realm() {
    Map<String, Object> realm = new LinkedHashMap<>();
    realm.put("realm", REALM);
    realm.put("enabled", true);
    realm.put("sslRequired", "external");
    realm.put("registrationAllowed", false);
    realm.put("loginWithEmailAllowed", true);
    realm.put("duplicateEmailsAllowed", false);
    realm.put("resetPasswordAllowed", false);
    realm.put("editUsernameAllowed", false);
    realm.put("accessTokenLifespan", 300);
    // Refresh token rotation (A6a): every refresh gives a new refresh token, and a used one is
    // refused. The frontend keeps its tokens in memory and renews them with the refresh token.
    realm.put("revokeRefreshToken", true);
    realm.put("refreshTokenMaxReuse", 0);
    realm.put("clients", List.of(client()));
    realm.put(
        "components", ordered("org.keycloak.userprofile.UserProfileProvider", List.of(profile())));
    realm.put("users", users());
    return realm;
  }

  /** The frontend: a public client, code flow with PKCE (S256) only. */
  static Map<String, Object> client() {
    Map<String, Object> client = new LinkedHashMap<>();
    client.put("clientId", CLIENT);
    client.put("name", "Timeledger web");
    client.put("enabled", true);
    client.put("publicClient", true);
    client.put("standardFlowEnabled", true);
    client.put("implicitFlowEnabled", false);
    client.put("directAccessGrantsEnabled", false);
    client.put("serviceAccountsEnabled", false);
    client.put("frontchannelLogout", true);
    client.put("redirectUris", List.of(WEB_ORIGIN + "/*", EDGE_ORIGIN + "/*"));
    client.put("webOrigins", List.of(WEB_ORIGIN, EDGE_ORIGIN));
    client.put(
        "attributes",
        ordered(
            "pkce.code.challenge.method",
            "S256",
            // Keycloak separates several URIs with "##".
            "post.logout.redirect.uris",
            WEB_ORIGIN + "/*##" + EDGE_ORIGIN + "/*"));
    client.put(
        "protocolMappers",
        List.of(
            mapper("tenant_id", "oidc-usermodel-attribute-mapper", "tenant_id", "String"),
            mapper("email", "oidc-usermodel-property-mapper", "email", "String"),
            mapper(
                "email_verified", "oidc-usermodel-property-mapper", "emailVerified", "boolean")));
    return client;
  }

  /** A claim in the access token (the API reads only that one), not in the ID token. */
  static Map<String, Object> mapper(String claim, String type, String from, String json) {
    Map<String, Object> config = new LinkedHashMap<>();
    config.put("user.attribute", from);
    config.put("claim.name", claim);
    config.put("jsonType.label", json);
    config.put("access.token.claim", "true");
    config.put("id.token.claim", "false");
    config.put("userinfo.token.claim", "false");
    config.put("introspection.token.claim", "true");
    Map<String, Object> mapper = new LinkedHashMap<>();
    mapper.put("name", claim);
    mapper.put("protocol", "openid-connect");
    mapper.put("protocolMapper", type);
    mapper.put("consentRequired", false);
    mapper.put("config", config);
    return mapper;
  }

  /**
   * The user profile: {@code tenant_id} and the e-mail address can be changed by an admin only. A
   * user who could change either could move into another tenant, or claim another person's
   * membership.
   */
  static Map<String, Object> profile() {
    List<Map<String, Object>> attributes =
        List.of(
            attribute("username", List.of("admin", "user"), List.of("admin"), null),
            attribute(
                "email", List.of("admin", "user"), List.of("admin"), ordered("email", ordered())),
            attribute("firstName", List.of("admin", "user"), List.of("admin", "user"), null),
            attribute("lastName", List.of("admin", "user"), List.of("admin", "user"), null),
            attribute(
                "tenant_id",
                List.of("admin", "user"),
                List.of("admin"),
                ordered(
                    "pattern",
                    ordered(
                        "pattern",
                        "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
                        "error-message",
                        "The tenant id must be a UUID."))));
    Map<String, Object> config = new LinkedHashMap<>();
    config.put("attributes", attributes);
    config.put("unmanagedAttributePolicy", "ADMIN_VIEW");
    Map<String, Object> component = new LinkedHashMap<>();
    component.put("providerId", "declarative-user-profile");
    component.put(
        "config",
        ordered("kc.user.profile.config", List.of(JsonMapper.shared().writeValueAsString(config))));
    return component;
  }

  /** A map that keeps its order, so the file is the same on every run (unlike {@code Map.of}). */
  static Map<String, Object> ordered(Object... keysAndValues) {
    Map<String, Object> map = new LinkedHashMap<>();
    for (int i = 0; i < keysAndValues.length; i += 2) {
      map.put((String) keysAndValues[i], keysAndValues[i + 1]);
    }
    return map;
  }

  static Map<String, Object> attribute(
      String name, List<String> view, List<String> edit, Map<String, Object> validations) {
    Map<String, Object> attribute = new LinkedHashMap<>();
    attribute.put("name", name);
    attribute.put("permissions", ordered("view", view, "edit", edit));
    attribute.put("multivalued", false);
    if (validations != null) {
      attribute.put("validations", validations);
    }
    return attribute;
  }

  static List<Map<String, Object>> users() {
    List<Map<String, Object>> users = new ArrayList<>();
    for (DemoData.Member member : members()) {
      String name = member.displayName();
      int space = name.indexOf(' ');
      Map<String, Object> user = new LinkedHashMap<>();
      user.put("username", member.email());
      user.put("email", member.email());
      user.put("emailVerified", true);
      user.put("enabled", true);
      user.put("firstName", name.substring(0, space));
      user.put("lastName", name.substring(space + 1));
      user.put("attributes", ordered("tenant_id", List.of(member.tenantId().toString())));
      // What a user made in the admin console gets, the account console included: an import gets
      // no roles by itself. The account console is where a user would try to change their tenant.
      user.put("realmRoles", List.of("default-roles-" + REALM));
      user.put(
          "credentials",
          List.of(ordered("type", "password", "value", PASSWORD, "temporary", false)));
      users.add(user);
    }
    return users;
  }
}
