package io.github.szino.timeledger.entries;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RoundingTest {

  @ParameterizedTest(name = "{0} min with {1}-min units -> {2}")
  @CsvSource({
    // At least one unit.
    "1, 15, 15",
    "7, 15, 15",
    // To the nearest unit; 22.5 is half way between 15 and 30.
    "22, 15, 15",
    "23, 15, 30",
    "37, 15, 30",
    "38, 15, 45",
    // Half way exactly (an even unit): up.
    "5, 10, 10",
    "15, 10, 20",
    "14, 10, 10",
    "3, 6, 6",
    "9, 6, 12",
    "8, 6, 6",
    "45, 30, 60",
    "44, 30, 30",
    // Unit 1: unchanged.
    "1, 1, 1",
    "487, 1, 487",
    // The day's end stays inside the day.
    "1440, 30, 1440",
    "1439, 15, 1440"
  })
  void roundsToTheNearestUnitHalfWayUpAndAtLeastOneUnit(int minutes, int unit, int expected) {
    assertThat(Rounding.round(minutes, unit)).isEqualTo(expected);
  }
}
