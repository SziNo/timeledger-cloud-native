package io.github.szino.timeledger.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;

/**
 * A tenant's row. Row-level security shows the app only the current tenant's row; the app role may
 * update only these settings columns (V1, V2), never the id.
 */
@Entity
@Table(name = "tenants")
public class Tenant {

  @Id
  @Column(updatable = false)
  private UUID id;

  private String name;

  @Column(name = "time_zone")
  private String timeZone;

  @Column(name = "week_start")
  private short weekStart;

  @Column(name = "rounding_minutes")
  private short roundingMinutes;

  @Version private long version;

  protected Tenant() {}

  public UUID id() {
    return id;
  }

  public String name() {
    return name;
  }

  public String timeZone() {
    return timeZone;
  }

  public int weekStart() {
    return weekStart;
  }

  public int roundingMinutes() {
    return roundingMinutes;
  }

  public long version() {
    return version;
  }

  void change(String name, String timeZone, int weekStart, int roundingMinutes) {
    this.name = name;
    this.timeZone = timeZone;
    this.weekStart = (short) weekStart;
    this.roundingMinutes = (short) roundingMinutes;
  }
}
