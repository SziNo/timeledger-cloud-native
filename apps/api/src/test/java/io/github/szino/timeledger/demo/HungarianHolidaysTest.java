package io.github.szino.timeledger.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class HungarianHolidaysTest {

  @Test
  void computesEasterSunday() {
    assertThat(HungarianHolidays.easterSunday(2024)).isEqualTo(LocalDate.of(2024, 3, 31));
    assertThat(HungarianHolidays.easterSunday(2025)).isEqualTo(LocalDate.of(2025, 4, 20));
    assertThat(HungarianHolidays.easterSunday(2026)).isEqualTo(LocalDate.of(2026, 4, 5));
    assertThat(HungarianHolidays.easterSunday(2027)).isEqualTo(LocalDate.of(2027, 3, 28));
    assertThat(HungarianHolidays.easterSunday(2038)).isEqualTo(LocalDate.of(2038, 4, 25));
  }

  @Test
  void knowsTheHolidaysOf2026() {
    for (String day :
        new String[] {
          "2026-01-01", "2026-03-15", "2026-04-03", "2026-04-06", "2026-05-01", "2026-05-25",
          "2026-08-20", "2026-10-23", "2026-11-01", "2026-12-24", "2026-12-25", "2026-12-26"
        }) {
      assertThat(HungarianHolidays.isHoliday(LocalDate.parse(day))).as(day).isTrue();
    }
    for (String day : new String[] {"2026-04-02", "2026-04-07", "2026-12-23", "2026-12-28"}) {
      assertThat(HungarianHolidays.isHoliday(LocalDate.parse(day))).as(day).isFalse();
    }
  }
}
