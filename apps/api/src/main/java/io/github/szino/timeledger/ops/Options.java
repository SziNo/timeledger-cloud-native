package io.github.szino.timeledger.ops;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The {@code --name=value} options of an operator command. Options the command does not know are
 * passed on to Spring, as settings (for example {@code --timeledger.db.host=...}).
 */
final class Options {

  /** A wrong command line; the message says what to change. */
  static final class UsageException extends Exception {
    private static final long serialVersionUID = 1L;

    UsageException(String message) {
      super(message);
    }
  }

  private final Map<String, String> values = new LinkedHashMap<>();
  private final List<String> rest = new ArrayList<>();

  Options(String[] args, Set<String> known) throws UsageException {
    for (String arg : args) {
      int equals = arg.indexOf('=');
      String name = arg.startsWith("--") && equals > 2 ? arg.substring(2, equals) : null;
      if (name != null && known.contains(name)) {
        if (values.put(name, arg.substring(equals + 1)) != null) {
          throw new UsageException("--" + name + " is given twice.");
        }
      } else {
        rest.add(arg);
      }
    }
  }

  String required(String name) throws UsageException {
    return optional(name).orElseThrow(() -> new UsageException("--" + name + " is required."));
  }

  Optional<String> optional(String name) {
    return Optional.ofNullable(values.get(name)).map(String::strip).filter(v -> !v.isEmpty());
  }

  /** The arguments for Spring: everything this command did not take. */
  String[] rest() {
    return rest.toArray(String[]::new);
  }
}
