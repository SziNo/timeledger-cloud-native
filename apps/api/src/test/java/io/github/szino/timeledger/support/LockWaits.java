package io.github.szino.timeledger.support;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;

/**
 * For race tests: a test holds a row lock itself and waits until every request it sent waits for
 * that lock. Then all of them have read the row before any writes, so the race is certain instead
 * of left to timing.
 */
public final class LockWaits {

  private LockWaits() {}

  /**
   * Waits until at least {@code count} statements of the app role wait for a lock, at most {@code
   * timeout}. Returns whether they did: if the code under test takes no lock, they never wait.
   */
  public static boolean await(Connection administrator, int count, Duration timeout)
      throws SQLException, InterruptedException {
    long deadline = System.nanoTime() + timeout.toNanos();
    try (PreparedStatement waiting =
        administrator.prepareStatement(
            "select count(*) from pg_stat_activity where usename = ? and wait_event_type = 'Lock'")) {
      waiting.setString(1, MigratedDatabase.APP);
      while (System.nanoTime() < deadline) {
        try (ResultSet rows = waiting.executeQuery()) {
          rows.next();
          if (rows.getInt(1) >= count) {
            return true;
          }
        }
        Thread.sleep(20);
      }
    }
    return false;
  }
}
