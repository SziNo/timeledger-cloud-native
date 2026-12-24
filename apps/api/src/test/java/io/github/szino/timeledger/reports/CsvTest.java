package io.github.szino.timeledger.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CsvTest {

  @ParameterizedTest(name = "[{0}] -> [{1}]")
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        // A formula in a cell typed by a person becomes text.
        "=SUM(A1:A9)|'=SUM(A1:A9)",
        "+36 1 234 5678|'+36 1 234 5678",
        "-2|'-2",
        "@cmd|'@cmd",
        // Quoted when it has a comma or a quote (RFC 4180), after the guard.
        "Example Ltd, Budapest|`\"Example Ltd, Budapest\"`",
        "the \"big\" one|`\"the \"\"big\"\" one\"`",
        "=1,2|`\"'=1,2\"`",
        // Plain text stays as it is.
        "Alpha|Alpha",
        "a-b=c|a-b=c"
      })
  void aTextCellIsGuardedAndQuoted(String value, String expected) {
    assertThat(Csv.text(value)).isEqualTo(expected);
  }

  @Test
  void aTabACarriageReturnAndALineBreakAreHandledToo() {
    assertThat(Csv.text("\tx")).isEqualTo("'\tx");
    assertThat(Csv.text("\rx")).isEqualTo("\"'\rx\"");
    assertThat(Csv.text("one\ntwo")).isEqualTo("\"one\ntwo\"");
    assertThat(Csv.text("")).isEmpty();
  }

  @Test
  void numbersAndDatesAreNeverChanged() {
    // A negative number stays a number: only text cells get the guard.
    assertThat(Csv.number(-15)).isEqualTo("-15");
    assertThat(Csv.number(480)).isEqualTo("480");
    assertThat(Csv.date(LocalDate.of(2026, 12, 7))).isEqualTo("2026-12-07");
  }

  @Test
  void hoursHaveADotAndTwoDecimalsInEveryLocale() {
    Locale before = Locale.getDefault();
    try {
      for (Locale locale : List.of(Locale.of("hu", "HU"), Locale.GERMANY, Locale.US)) {
        Locale.setDefault(locale);
        assertThat(Csv.hours(90)).isEqualTo("1.50");
        assertThat(Csv.hours(20)).isEqualTo("0.33");
        assertThat(Csv.hours(1440)).isEqualTo("24.00");
        assertThat(Csv.line(List.of(Csv.number(90), Csv.hours(90)))).isEqualTo("90,1.50\r\n");
      }
    } finally {
      Locale.setDefault(before);
    }
  }
}
