package io.github.szino.timeledger.demo;

import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Set;

/**
 * The days off of the demo data: the Hungarian public holidays, with Easter and Whitsun computed.
 *
 * <p>24 December is a day off here as a demo simplification, not a legal claim. The Saturdays that
 * are made working days to bridge a holiday are left out: a known simplification.
 */
public final class HungarianHolidays {

  private static final Set<MonthDay> FIXED =
      Set.of(
          MonthDay.of(1, 1),
          MonthDay.of(3, 15),
          MonthDay.of(5, 1),
          MonthDay.of(8, 20),
          MonthDay.of(10, 23),
          MonthDay.of(11, 1),
          MonthDay.of(12, 24),
          MonthDay.of(12, 25),
          MonthDay.of(12, 26));

  private HungarianHolidays() {}

  public static boolean isHoliday(LocalDate date) {
    if (FIXED.contains(MonthDay.from(date))) {
      return true;
    }
    LocalDate easter = easterSunday(date.getYear());
    return date.equals(easter.minusDays(2)) // Good Friday
        || date.equals(easter.plusDays(1)) // Easter Monday
        || date.equals(easter.plusDays(50)); // Whit Monday
  }

  /** Easter Sunday of the Gregorian calendar (the "anonymous Gregorian" algorithm). */
  public static LocalDate easterSunday(int year) {
    int a = year % 19;
    int b = year / 100;
    int c = year % 100;
    int d = b / 4;
    int e = b % 4;
    int f = (b + 8) / 25;
    int g = (b - f + 1) / 3;
    int h = (19 * a + b - d - g + 15) % 30;
    int i = c / 4;
    int k = c % 4;
    int l = (32 + 2 * e + 2 * i - h - k) % 7;
    int m = (a + 11 * h + 22 * l) / 451;
    int month = (h + l - 7 * m + 114) / 31;
    int day = (h + l - 7 * m + 114) % 31 + 1;
    return LocalDate.of(year, month, day);
  }
}
