package io.github.szino.timeledger.reports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

/**
 * CSV cells and lines (A0 decisions):
 *
 * <ul>
 *   <li>RFC 4180: a cell with a comma, a quote, a CR or an LF is quoted, a quote doubled; lines end
 *       with CRLF. The file starts with a UTF-8 byte order mark, so Excel reads it as UTF-8.
 *   <li>CSV injection: a text cell that starts with {@code = + - @}, a tab or a CR gets a leading
 *       {@code '}, so a spreadsheet shows it as text instead of running it as a formula. Numbers
 *       and dates are never changed (a negative number must stay a number).
 *   <li>No locale anywhere: minutes are whole numbers, hours have a dot and two decimals, dates are
 *       ISO-8601, whatever the server's default locale.
 * </ul>
 */
final class Csv {

  static final String BOM = "\uFEFF";
  static final String END = "\r\n";

  private Csv() {}

  /** A cell typed by a person (a name, a project, a note): guarded, then quoted if needed. */
  static String text(String value) {
    String guarded = needsGuard(value) ? "'" + value : value;
    return quote(guarded);
  }

  /** A whole number, as it is. */
  static String number(long value) {
    return Long.toString(value);
  }

  /** Minutes as hours with a dot and two decimals: 90 → 1.50. */
  static String hours(int minutes) {
    return BigDecimal.valueOf(minutes)
        .divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP)
        .toPlainString();
  }

  static String date(LocalDate date) {
    return date.toString();
  }

  /** One line of cells that are already formatted. */
  static String line(List<String> cells) {
    return cells.stream().collect(Collectors.joining(",", "", END));
  }

  private static boolean needsGuard(String value) {
    if (value.isEmpty()) {
      return false;
    }
    char first = value.charAt(0);
    return first == '='
        || first == '+'
        || first == '-'
        || first == '@'
        || first == '\t'
        || first == '\r';
  }

  private static String quote(String value) {
    boolean needed =
        value.indexOf(',') >= 0
            || value.indexOf('"') >= 0
            || value.indexOf('\r') >= 0
            || value.indexOf('\n') >= 0;
    return needed ? '"' + value.replace("\"", "\"\"") + '"' : value;
  }
}
