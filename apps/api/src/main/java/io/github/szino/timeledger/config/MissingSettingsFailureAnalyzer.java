package io.github.szino.timeledger.config;

import java.util.Locale;
import java.util.TreeSet;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.core.Ordered;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;

/**
 * Turns a failed check of {@link TimeledgerProperties} into a message that names the environment
 * variables to set, for example {@code TIMELEDGER_DB_HOST: must not be blank}.
 */
public class MissingSettingsFailureAnalyzer extends AbstractFailureAnalyzer<BindException>
    implements Ordered {

  @Override
  protected FailureAnalysis analyze(Throwable rootFailure, BindException cause) {
    if (!(cause.getCause() instanceof BindValidationException validation)
        || !cause.getName().toString().startsWith("timeledger")) {
      return null;
    }
    TreeSet<String> problems = new TreeSet<>();
    for (ObjectError error : validation.getValidationErrors().getAllErrors()) {
      if (error instanceof FieldError field) {
        problems.add(
            "  %s: %s"
                .formatted(
                    toEnvironmentVariable(cause.getName() + "." + field.getField()),
                    field.getDefaultMessage()));
      } else {
        problems.add("  " + error.getDefaultMessage());
      }
    }
    return new FailureAnalysis(
        "The configuration is not valid:\n" + String.join("\n", problems),
        "Set the environment variables above. See apps/api/README.md for the full list.",
        cause);
  }

  /** {@code timeledger.db.sslrootcert} becomes {@code TIMELEDGER_DB_SSLROOTCERT}. */
  static String toEnvironmentVariable(String propertyName) {
    return propertyName
        .replaceAll("\\[\\d+]", "")
        .replace('.', '_')
        .replace("-", "")
        .toUpperCase(Locale.ROOT);
  }

  @Override
  public int getOrder() {
    // Before Spring Boot's own analyzer, which prints the property names instead.
    return Ordered.HIGHEST_PRECEDENCE;
  }
}
