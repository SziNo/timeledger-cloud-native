package io.github.szino.timeledger.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Every setting of the application. Each one comes from an environment variable: {@code
 * timeledger.db.host} is {@code TIMELEDGER_DB_HOST}. The values are checked at start; a missing one
 * stops the start with the name of the variable (see {@link MissingSettingsFailureAnalyzer}).
 */
@Validated
@ConfigurationProperties("timeledger")
public record TimeledgerProperties(
    // @DefaultValue: with no TIMELEDGER_DB_* variable at all, an empty Db is still made, so the
    // check below names each missing variable instead of only "db must not be null".
    @Valid @NotNull @DefaultValue Db db, @Valid @NotNull @DefaultValue Trusted trusted) {

  /**
   * {@code TIMELEDGER_TRUSTED_PROXIES}: the address ranges whose {@code X-Forwarded-For} is
   * believed, comma separated. The default is the private and loopback ranges.
   *
   * <p>A nested record, so the variable's name has an underscore between the two words: a property
   * called {@code trusted-proxies} would be {@code TIMELEDGER_TRUSTEDPROXIES} for Spring.
   */
  public record Trusted(
      @NotEmpty
          @DefaultValue({
            "10.0.0.0/8",
            "172.16.0.0/12",
            "192.168.0.0/16",
            "127.0.0.0/8",
            "::1/128",
            "fc00::/7"
          })
          List<@NotBlank String> proxies) {}

  /** The connection of the app's database role (never the owner role). */
  public record Db(
      @NotBlank String host,
      @DefaultValue("5432") @Min(1) @Max(65535) int port,
      @NotBlank String name,
      @NotBlank String user,
      @NotBlank String password,
      @DefaultValue("verify-full")
          @Pattern(regexp = "disable|allow|prefer|require|verify-ca|verify-full")
          String sslmode,
      @DefaultValue("") String sslrootcert,
      // TIMELEDGER_DB_POOLSIZE: connections per process. With 2-6 copies, the database must
      // allow copies x this many connections for the app role.
      @DefaultValue("10") @Min(1) @Max(100) int poolSize) {

    /** The JDBC URL, without the user and the password. */
    public String jdbcUrl() {
      return DatabaseUrl.of(host, port, name, sslmode, sslrootcert);
    }

    @Override
    public String toString() {
      // Never print the password, not even in a debug log.
      return "Db[host=%s, port=%d, name=%s, user=%s, sslmode=%s, poolSize=%d]"
          .formatted(host, port, name, user, sslmode, poolSize);
    }
  }
}
