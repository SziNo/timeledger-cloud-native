package io.github.szino.timeledger.settings;

import java.time.ZoneId;
import java.util.Set;

/** The rules of a tenant's settings, shared by the API and {@code create-tenant}. */
public final class TenantRules {

  /** The allowed rounding units, in minutes (V1 checks the same list). */
  public static final Set<Integer> ROUNDINGS = Set.of(1, 5, 6, 10, 15, 30);

  private TenantRules() {}

  /**
   * Region ids only ("Europe/Budapest"), not fixed offsets ("+02:00"): summer time must follow the
   * region.
   */
  public static boolean isTimeZone(String zone) {
    return ZoneId.getAvailableZoneIds().contains(zone);
  }
}
