package io.github.szino.timeledger;

import io.github.szino.timeledger.config.TimeledgerProperties;
import io.github.szino.timeledger.ops.AddMemberCommand;
import io.github.szino.timeledger.ops.CreateTenantCommand;
import io.github.szino.timeledger.ops.MigrateCommand;
import io.github.szino.timeledger.ops.SeedDemoCommand;
import java.io.PrintStream;
import java.time.Clock;
import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * One image, several commands: the first argument decides what the process does.
 *
 * <ul>
 *   <li>{@code api} (the default): the web application.
 *   <li>{@code migrate}: the database migrations, as the owner role (see {@link MigrateCommand}).
 *   <li>{@code seed-demo}: the demo tenants, into an empty database (see {@link SeedDemoCommand}).
 * </ul>
 *
 * <p>The other operator commands ({@code create-tenant}, {@code add-member}) arrive in a later
 * phase.
 */
@SpringBootApplication
// Named, not scanned: the settings of the operator commands (for example the owner role's
// password of "migrate") must never become required settings of the API.
@EnableConfigurationProperties(TimeledgerProperties.class)
public class TimeledgerApplication {

  /** Exit code for a wrong command line (EX_USAGE in sysexits.h). */
  static final int EXIT_USAGE = 64;

  static final String USAGE =
      """
      Usage: timeledger <command>

      Commands:
        api            run the web application (the default)
        migrate        apply the database migrations (as the owner role)
        create-tenant  make a tenant and print its id (as the owner role) --name=NAME [...]
        add-member     add a person to a tenant by e-mail --tenant=ID --email=... --role=...
        seed-demo      write the demo tenants into an empty database
                       [--anchor-week=YYYY-MM-DD] [--if-empty]
      """;

  public static void main(String[] args) {
    int exitCode = dispatch(args, System.err);
    if (exitCode != 0) {
      System.exit(exitCode);
    }
  }

  /**
   * Runs the command named by the first argument.
   *
   * @return 0 when a command was started or finished, 1 when it failed, {@link #EXIT_USAGE} for an
   *     unknown command
   */
  static int dispatch(String[] args, PrintStream err) {
    String command = args.length == 0 || args[0].startsWith("--") ? "api" : args[0];
    String[] rest = args.length == 0 || args[0].startsWith("--") ? args : tail(args);
    return switch (command) {
      case "api" -> {
        SpringApplication.run(TimeledgerApplication.class, rest);
        yield 0;
      }
      case "migrate" -> MigrateCommand.run(rest);
      case "create-tenant" -> CreateTenantCommand.run(rest, err);
      case "add-member" -> AddMemberCommand.run(rest, err);
      case "seed-demo" -> SeedDemoCommand.run(rest, Clock.systemUTC(), err);
      default -> {
        err.println("Unknown command: " + command);
        err.print(USAGE);
        yield EXIT_USAGE;
      }
    };
  }

  private static String[] tail(String[] args) {
    return Arrays.copyOfRange(args, 1, args.length);
  }
}
