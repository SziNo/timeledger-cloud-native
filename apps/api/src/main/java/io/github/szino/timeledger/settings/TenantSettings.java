package io.github.szino.timeledger.settings;

import io.github.szino.timeledger.audit.AuditLog;
import io.github.szino.timeledger.security.Member;
import io.github.szino.timeledger.web.ApiProblem;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads and changes the current tenant's settings. */
@Service
public class TenantSettings {

  public static final String WEEK_START_LOCKED = "urn:timeledger:problem:week-start-locked";

  /** What the API shows. {@code weekStartLocked}: see {@link #change}. */
  public record View(
      String name,
      String timeZone,
      int weekStart,
      int roundingMinutes,
      boolean weekStartLocked,
      long version) {}

  /** A change, made on {@code version}. */
  public record Change(
      String name, String timeZone, int weekStart, int roundingMinutes, long version) {}

  private final TenantRepository tenants;
  private final JdbcClient jdbc;
  private final AuditLog audit;

  TenantSettings(TenantRepository tenants, JdbcClient jdbc, AuditLog audit) {
    this.tenants = tenants;
    this.jdbc = jdbc;
    this.audit = audit;
  }

  @Transactional(readOnly = true)
  public View view(Member member) {
    return view(current(member));
  }

  /**
   * Changes the settings. The first day of the week is locked once the tenant has a submitted
   * timesheet (the weeks already submitted have their shape); the time zone and the rounding can
   * change any time (entries keep the minutes they were saved with).
   */
  @Transactional
  public View change(Member admin, Change change) {
    Tenant tenant = current(admin);
    if (tenant.version() != change.version()) {
      throw ApiProblem.stale();
    }
    if (!TenantRules.isTimeZone(change.timeZone())) {
      throw ApiProblem.invalid("timeZone", "must be a region, like Europe/Budapest");
    }
    if (!TenantRules.ROUNDINGS.contains(change.roundingMinutes())) {
      throw ApiProblem.invalid("roundingMinutes", "must be one of 1, 5, 6, 10, 15, 30");
    }
    if (change.weekStart() != tenant.weekStart() && weekStartLocked()) {
      throw ApiProblem.conflict(
          WEEK_START_LOCKED,
          "The first day of the week cannot change after the first timesheet was submitted.",
          "weekStart",
          "is locked");
    }
    Map<String, List<@Nullable Object>> changed = new LinkedHashMap<>();
    AuditLog.diff(changed, "name", tenant.name(), change.name());
    AuditLog.diff(changed, "timeZone", tenant.timeZone(), change.timeZone());
    AuditLog.diff(changed, "weekStart", tenant.weekStart(), change.weekStart());
    AuditLog.diff(changed, "roundingMinutes", tenant.roundingMinutes(), change.roundingMinutes());
    if (!changed.isEmpty()) {
      tenant.change(change.name(), change.timeZone(), change.weekStart(), change.roundingMinutes());
      tenants.saveAndFlush(tenant);
      audit.record(admin.id(), "tenant.updated", "tenant", tenant.id(), changed);
    }
    return view(tenant);
  }

  private Tenant current(Member member) {
    return tenants
        .findById(member.tenantId())
        .orElseThrow(() -> new IllegalStateException("The member's tenant is not visible."));
  }

  private View view(Tenant tenant) {
    return new View(
        tenant.name(),
        tenant.timeZone(),
        tenant.weekStart(),
        tenant.roundingMinutes(),
        weekStartLocked(),
        tenant.version());
  }

  private boolean weekStartLocked() {
    return jdbc.sql("select exists (select 1 from timesheets where status <> 'draft')")
        .query(Boolean.class)
        .single();
  }
}
