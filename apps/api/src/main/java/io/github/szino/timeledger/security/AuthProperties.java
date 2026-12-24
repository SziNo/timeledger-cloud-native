package io.github.szino.timeledger.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The identity provider, from {@code TIMELEDGER_AUTH_*}. Only the API needs these; the operator
 * commands do not.
 *
 * <p>Nested records, so each variable has an underscore between its words, for example {@code
 * TIMELEDGER_AUTH_JWKS_URI} (see {@code TimeledgerProperties.Trusted}).
 */
@Validated
@ConfigurationProperties("timeledger.auth")
public record AuthProperties(
    // TIMELEDGER_AUTH_ISSUER: the "iss" every token must have, exactly.
    @NotBlank String issuer,
    @Valid @NotNull @DefaultValue Jwks jwks,
    @Valid @NotNull @DefaultValue Client client,
    @Valid @NotNull @DefaultValue Tenant tenant) {

  /**
   * TIMELEDGER_AUTH_JWKS_URI: where the provider's public keys are. Read when the first token
   * arrives, not at start, so the API starts (and is ready) while the provider is down.
   */
  public record Jwks(@NotBlank @Pattern(regexp = "https?://.+") String uri) {}

  /**
   * TIMELEDGER_AUTH_CLIENT_ID and TIMELEDGER_AUTH_CLIENT_CLAIM: the token must have been issued to
   * this client. The claim is {@code azp} on Keycloak, {@code client_id} on Cognito.
   */
  public record Client(@NotBlank String id, @DefaultValue("azp") @NotBlank String claim) {}

  /** TIMELEDGER_AUTH_TENANT_CLAIM: the claim with the tenant's id. */
  public record Tenant(@DefaultValue("tenant_id") @NotBlank String claim) {}
}
