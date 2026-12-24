package io.github.szino.timeledger.ops;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * {@code TIMELEDGER_DB_OWNER_USER} and {@code TIMELEDGER_DB_OWNER_PASSWORD}, for the operator
 * commands that run the API's code and also write as the owner role (the tenant rows).
 */
@Validated
@ConfigurationProperties("timeledger.db.owner")
public record OwnerLogin(@NotBlank String user, @NotBlank String password) {

  @Override
  public String toString() {
    return "OwnerLogin[user=%s]".formatted(user);
  }
}
