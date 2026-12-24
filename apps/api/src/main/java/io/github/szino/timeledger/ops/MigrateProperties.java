package io.github.szino.timeledger.ops;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The settings of the {@code migrate} command. The same {@code TIMELEDGER_DB_*} variables as the
 * API for the server, plus the owner role. The app role's password is not one of them: the
 * migration never needs it, and the API never gets the owner's.
 */
@Validated
@ConfigurationProperties("timeledger.db")
public record MigrateProperties(
    @NotBlank String host,
    @DefaultValue("5432") @Min(1) @Max(65535) int port,
    @NotBlank String name,
    // The app role, to which the migrations grant their rights. It goes into the SQL text, so it
    // must be a plain lower-case name.
    @NotBlank
        @Pattern(
            regexp = "[a-z_][a-z0-9_]{0,62}",
            message = "must be a lower-case SQL name (a-z, 0-9, _)")
        String user,
    @DefaultValue("verify-full")
        @Pattern(regexp = "disable|allow|prefer|require|verify-ca|verify-full")
        String sslmode,
    @DefaultValue("") String sslrootcert,
    @Valid @NotNull @DefaultValue Owner owner) {

  /** {@code TIMELEDGER_DB_OWNER_USER} and {@code TIMELEDGER_DB_OWNER_PASSWORD}. */
  public record Owner(@NotBlank String user, @NotBlank String password) {

    @Override
    public String toString() {
      return "Owner[user=%s]".formatted(user);
    }
  }
}
