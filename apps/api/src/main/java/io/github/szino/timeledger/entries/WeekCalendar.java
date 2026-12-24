package io.github.szino.timeledger.entries;

import io.github.szino.timeledger.web.ApiProblem;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tenant's weeks: the first day of the week, the rounding unit, and "today" in the tenant's
 * time zone. Read in the caller's transaction, so row-level security picks the tenant.
 */
@Component
public class WeekCalendar {

  /** The tenant's settings that shape a week. */
  public record Rules(DayOfWeek firstDay, int rounding, ZoneId zone) {}

  private final JdbcClient jdbc;
  private final Clock clock;

  WeekCalendar(JdbcClient jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  public Rules rules() {
    return jdbc.sql("select week_start, rounding_minutes, time_zone from tenants")
        .query((row, n) ->
            new Rules(DayOfWeek.of(row.getInt(1)), row.getInt(2), ZoneId.of(row.getString(3))))
        .single();
  }

  public static LocalDate weekStartOf(Rules rules, LocalDate date) {
    return date.with(TemporalAdjusters.previousOrSame(rules.firstDay()));
  }

  /** The first day of the current week, in the tenant's time zone. */
  public LocalDate currentWeekStart(Rules rules) {
    return weekStartOf(rules, LocalDate.now(clock.withZone(rules.zone())));
  }

  /** A {@code 400} unless {@code weekStart} is the first day of a week. */
  public static void checkWeekStart(Rules rules, LocalDate weekStart) {
    if (weekStart.getDayOfWeek() != rules.firstDay()) {
      throw ApiProblem.invalid(
          "weekStart", "must be the first day of a week (" + rules.firstDay() + ")");
    }
  }
}
