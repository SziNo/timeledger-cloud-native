package io.github.szino.timeledger.entries;

/**
 * The tenant's rounding of minutes, applied when an entry is saved; the rounded value is stored, so
 * what a member sees is what is approved (A0 decision).
 *
 * <p>The rule (Szino, A4): to the nearest unit, half way up, and at least one unit. With 15-minute
 * units: 7 → 15 (at least one unit), 22 → 15, 23 → 30 (22.5 is half way, so up). Every allowed unit
 * divides 1440, so a rounded day never passes 24 hours by rounding alone.
 */
public final class Rounding {

  private Rounding() {}

  /** {@code minutes} rounded to {@code unit}. */
  public static int round(int minutes, int unit) {
    if (minutes < 1 || unit < 1) {
      throw new IllegalArgumentException("minutes and unit must be positive");
    }
    // Twice the minutes against twice the unit, in whole numbers: half way rounds up exactly.
    int units = (2 * minutes + unit) / (2 * unit);
    return Math.max(1, units) * unit;
  }
}
