package io.github.szino.timeledger.security;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;

/**
 * What a token must show, besides a valid RS256 signature (checked by the decoder): see {@link
 * #of}. A failed check answers 401.
 */
final class TokenValidators {

  /** How far the provider's clock may be off from ours. */
  static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

  private TokenValidators() {}

  /**
   * An expiry, and {@code exp}/{@code nbf} within {@link #CLOCK_SKEW}; the issuer; the client; an
   * access token (never an ID token); and a tenant claim that is a UUID.
   */
  static OAuth2TokenValidator<Jwt> of(AuthProperties auth) {
    return new DelegatingOAuth2TokenValidator<>(
        List.of(
            check(jwt -> jwt.getExpiresAt() != null, "The token has no expiry."),
            new JwtTimestampValidator(CLOCK_SKEW),
            new JwtIssuerValidator(auth.issuer()),
            check(
                jwt -> auth.client().id().equals(jwt.getClaimAsString(auth.client().claim())),
                "The token was issued to another client."),
            check(TokenValidators::isAccessToken, "An ID token is not an access token."),
            check(
                jwt -> isUuid(jwt.getClaimAsString(auth.tenant().claim())),
                "The token has no valid tenant.")));
  }

  /** Keycloak marks ID tokens with {@code typ: ID}, Cognito with {@code token_use: id}. */
  static boolean isAccessToken(Jwt jwt) {
    return !"ID".equalsIgnoreCase(jwt.getClaimAsString("typ"))
        && !"id".equalsIgnoreCase(jwt.getClaimAsString("token_use"));
  }

  private static boolean isUuid(String value) {
    if (value == null) {
      return false;
    }
    try {
      UUID.fromString(value);
      return true;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static OAuth2TokenValidator<Jwt> check(
      java.util.function.Predicate<Jwt> test, String description) {
    OAuth2Error error = new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null);
    return jwt ->
        test.test(jwt)
            ? OAuth2TokenValidatorResult.success()
            : OAuth2TokenValidatorResult.failure(error);
  }
}
