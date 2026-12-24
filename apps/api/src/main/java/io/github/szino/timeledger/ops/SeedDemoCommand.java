package io.github.szino.timeledger.ops;

import io.github.szino.timeledger.TimeledgerApplication;
import io.github.szino.timeledger.config.DatabaseUrl;
import io.github.szino.timeledger.config.TimeledgerProperties;
import io.github.szino.timeledger.demo.DemoData;
import io.github.szino.timeledger.demo.DemoGenerator;
import io.github.szino.timeledger.demo.DemoWriter;
import java.io.PrintStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@code seed-demo} command: writes the demo tenants of {@link DemoGenerator} into an empty
 * database, then exits.
 *
 * <p>It runs the API's own context without the web server, so the data goes through the app role,
 * the app's transactions and row-level security; only the tenant rows are written as the owner
 * role. It needs both roles' settings: it is for local and demo databases, never for production.
 *
 * <p>{@code --anchor-week=YYYY-MM-DD} (a Monday) sets the current week of the data; the default is
 * this week in Budapest. The same anchor always gives the same data.
 *
 * <p>{@code --if-empty} makes "the demo tenants are already there" a success that writes nothing,
 * for {@code docker compose up}, which runs the command again on every start.
 */
@EnableConfigurationProperties(OwnerLogin.class)
public final class SeedDemoCommand {

  /** Exit code for a wrong command line (EX_USAGE in sysexits.h). */
  static final int EXIT_USAGE = 64;

  private static final String ANCHOR = "--anchor-week=";
  private static final String IF_EMPTY = "--if-empty";
  private static final Logger log = LoggerFactory.getLogger(SeedDemoCommand.class);

  private SeedDemoCommand() {}

  /**
   * Writes the demo data.
   *
   * @return 0 when the data was written (or, with {@code --if-empty}, was already there), 1 when
   *     the demo tenants already exist or writing failed, 64 for a wrong anchor week
   */
  public static int run(String[] args, Clock clock, PrintStream err) {
    LocalDate anchor =
        LocalDate.now(clock.withZone(ZoneId.of("Europe/Budapest")))
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    List<String> rest = new ArrayList<>();
    boolean ifEmpty = false;
    for (String arg : args) {
      if (arg.equals(IF_EMPTY)) {
        ifEmpty = true;
      } else if (arg.startsWith(ANCHOR)) {
        try {
          anchor = LocalDate.parse(arg.substring(ANCHOR.length()));
        } catch (DateTimeParseException e) {
          err.println("--anchor-week must be a date (YYYY-MM-DD): " + arg);
          return EXIT_USAGE;
        }
        if (anchor.getDayOfWeek() != DayOfWeek.MONDAY) {
          err.println("--anchor-week must be a Monday: " + anchor);
          return EXIT_USAGE;
        }
      } else {
        rest.add(arg);
      }
    }

    SpringApplication application =
        new SpringApplication(TimeledgerApplication.class, SeedDemoCommand.class);
    application.setWebApplicationType(WebApplicationType.NONE);
    try (ConfigurableApplicationContext context = application.run(rest.toArray(String[]::new))) {
      return seed(context, anchor, ifEmpty);
    }
  }

  private static int seed(
      ConfigurableApplicationContext context, LocalDate anchor, boolean ifEmpty) {
    TimeledgerProperties.Db db = context.getBean(TimeledgerProperties.class).db();
    OwnerLogin owner = context.getBean(OwnerLogin.class);
    String url = DatabaseUrl.of(db.host(), db.port(), db.name(), db.sslmode(), db.sslrootcert());
    try (Connection ownerConnection =
        DriverManager.getConnection(url, owner.user(), owner.password())) {
      DemoWriter writer =
          new DemoWriter(
              ownerConnection,
              context.getBean(JdbcTemplate.class),
              context.getBean(TransactionTemplate.class));
      List<UUID> existing = writer.existing(DemoGenerator.tenantIds(DemoGenerator.SEED));
      if (!existing.isEmpty() && ifEmpty) {
        log.info("The demo tenants are already there ({}); nothing written.", existing);
        return 0;
      }
      if (!existing.isEmpty()) {
        log.error(
            "The demo tenants already exist ({}). seed-demo writes only into an empty database;"
                + " locally, reset it with: docker compose down -v",
            existing);
        return 1;
      }
      DemoData data = DemoGenerator.generate(DemoGenerator.SEED, anchor);
      writer.write(data);
      log.info(
          "Demo data written: {} tenants, {} members, {} projects, {} timesheets, {} entries,"
              + " {} audit rows; anchor week {}, checksum {}",
          data.tenants().size(),
          data.members().size(),
          data.projects().size(),
          data.timesheets().size(),
          data.entries().size(),
          data.audits().size(),
          anchor,
          data.checksum());
      return 0;
    } catch (SQLException e) {
      log.error("Writing the demo data failed: {}", e.getMessage());
      return 1;
    }
  }
}
