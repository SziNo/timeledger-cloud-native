package io.github.szino.timeledger.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

/**
 * A stand-in for Keycloak or Cognito in the tests: RSA keys, a JWKS endpoint on a free local port,
 * and signed access tokens shaped like Keycloak's. The keys can be rotated and the endpoint
 * stopped.
 */
public final class TestIdentityProvider implements AutoCloseable {

  public static final String ISSUER = "https://idp.example.com/realms/tests";
  public static final String CLIENT = "timeledger-web";

  private final HttpServer server;
  private final AtomicInteger keyReads = new AtomicInteger();
  private volatile RSAKey key = newKey();

  /**
   * An EC key, published beside the RSA key. A token it signs (ES256) is valid in every way except
   * the algorithm, so only the RS256 rule can refuse it.
   */
  private final ECKey ecKey = newEcKey();

  private volatile boolean up = true;

  public TestIdentityProvider() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/jwks",
        exchange -> {
          keyReads.incrementAndGet();
          if (!up) {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
            return;
          }
          byte[] body =
              new JWKSet(List.of(key.toPublicJWK(), ecKey.toPublicJWK()))
                  .toString()
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
        });
    server.start();
  }

  public String jwksUri() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
  }

  /** How often the app has read the keys. */
  public int keyReads() {
    return keyReads.get();
  }

  /** A new signing key with a new key id; the endpoint then publishes only the new one. */
  public void rotate() {
    key = newKey();
  }

  /** The endpoint answers 503 while down. */
  public void setUp(boolean up) {
    this.up = up;
  }

  /** The claims of a valid access token of a verified user of {@code tenant}. */
  public static JWTClaimsSet.Builder claims(UUID tenant, String sub, String email) {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(sub)
        .issueTime(Date.from(now))
        .notBeforeTime(Date.from(now))
        .expirationTime(Date.from(now.plusSeconds(300)))
        .claim("azp", CLIENT)
        .claim("typ", "Bearer")
        .claim("tenant_id", tenant.toString())
        .claim("email", email)
        .claim("email_verified", true);
  }

  /** A token signed with the current key (RS256). */
  public String token(JWTClaimsSet claims) {
    return sign(claims, key);
  }

  public String token(UUID tenant, String sub, String email) {
    return token(claims(tenant, sub, email).build());
  }

  public String token(
      UUID tenant, String sub, String email, UnaryOperator<JWTClaimsSet.Builder> change) {
    return token(change.apply(claims(tenant, sub, email)).build());
  }

  /** A token signed with the published EC key (ES256): a valid signature, the wrong algorithm. */
  public String es256Token(JWTClaimsSet claims) {
    try {
      SignedJWT jwt =
          new SignedJWT(
              new JWSHeader.Builder(JWSAlgorithm.ES256)
                  .keyID(ecKey.getKeyID())
                  .type(JOSEObjectType.JWT)
                  .build(),
              claims);
      jwt.sign(new ECDSASigner(ecKey));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  /** A token signed with a key that the endpoint has never published. */
  public String tokenWithUnknownKey(JWTClaimsSet claims) {
    return sign(claims, newKey());
  }

  /** An HMAC token, signed with a shared secret instead of the provider's private key. */
  public static String hmacToken(JWTClaimsSet claims) {
    try {
      SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
      jwt.sign(new MACSigner(new byte[32]));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  /** A token with {@code alg: none}: no signature at all. */
  public static String unsignedToken(JWTClaimsSet claims) {
    return new PlainJWT(claims).serialize();
  }

  private static String sign(JWTClaimsSet claims, RSAKey with) {
    try {
      SignedJWT jwt =
          new SignedJWT(
              new JWSHeader.Builder(JWSAlgorithm.RS256)
                  .keyID(with.getKeyID())
                  .type(JOSEObjectType.JWT)
                  .build(),
              claims);
      jwt.sign(new RSASSASigner(with));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  private static ECKey newEcKey() {
    try {
      return new ECKeyGenerator(Curve.P_256).keyID("ec-" + UUID.randomUUID()).generate();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  private static RSAKey newKey() {
    try {
      return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
