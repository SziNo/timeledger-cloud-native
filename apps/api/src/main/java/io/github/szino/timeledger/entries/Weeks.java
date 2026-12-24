package io.github.szino.timeledger.entries;

import io.github.szino.timeledger.audit.AuditLog;
import io.github.szino.timeledger.entries.WeekCalendar.Rules;
import io.github.szino.timeledger.projects.Projects;
import io.github.szino.timeledger.security.Member;
import io.github.szino.timeledger.web.ApiProblem;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A member's own weeks: the week view, adding, changing and deleting entries, and copying last
 * week's rows. Every save follows the A0 rules:
 *
 * <ul>
 *   <li>the minutes are rounded with the tenant's rule and stored rounded;
 *   <li>at most 24 hours a day: the week's timesheet row is locked ({@code FOR UPDATE}) before the
 *       day is summed, so two saves at the same moment cannot pass the limit together;
 *   <li>a date at most up to the end of the current week, in the tenant's time zone;
 *   <li>only on a project the member is on and that is not archived;
 *   <li>a submitted or approved week is read-only; a rejected one can be edited again.
 * </ul>
 */
@Service
public class Weeks {

  public static final String WEEK_LOCKED = "urn:timeledger:problem:week-locked";
  public static final String DAY_FULL = "urn:timeledger:problem:day-full";

  private static final int DAY = 24 * 60;
  private static final UUID NONE = new UUID(0, 0);

  /** One entry as the week view shows it. */
  public record Entry(
      UUID id,
      LocalDate date,
      UUID projectId,
      String projectName,
      int minutes,
      String note,
      long version) {}

  /** A project the member can log time on now. */
  public record Project(UUID id, String name) {}

  /** The minutes of one day. */
  public record Day(LocalDate date, int minutes) {}

  /** The week: its state, its entries, the day totals, and where new time can go. */
  public record Week(
      LocalDate weekStart,
      String status,
      @Nullable String comment,
      boolean editable,
      List<Day> days,
      int totalMinutes,
      List<Entry> entries,
      List<Project> projects) {}

  /** What a member sends for an entry. {@code minutes} are rounded on save. */
  public record Input(UUID projectId, LocalDate date, int minutes, String note) {}

  /** An entry of last week that was not copied, and why. */
  public record Skipped(LocalDate date, UUID projectId, String reason) {}

  public record Copied(List<Entry> created, List<Skipped> skipped) {}

  private record Sheet(UUID id, String status) {}

  /** A week with no timesheet row yet is a draft. */
  private record SheetState(String status, @Nullable String comment) {}

  private final TimeEntryRepository entries;
  private final JdbcClient jdbc;
  private final AuditLog audit;
  private final WeekCalendar calendar;
  private final Clock clock;

  Weeks(
      TimeEntryRepository entries,
      JdbcClient jdbc,
      AuditLog audit,
      WeekCalendar calendar,
      Clock clock) {
    this.entries = entries;
    this.jdbc = jdbc;
    this.audit = audit;
    this.calendar = calendar;
    this.clock = clock;
  }

  @Transactional(readOnly = true)
  public Week week(Member member, LocalDate weekStart) {
    Rules rules = calendar.rules();
    WeekCalendar.checkWeekStart(rules, weekStart);
    SheetState sheet =
        jdbc.sql(
                """
                select status, comment from timesheets
                 where member_id = :member and week_start = :week\
                """)
            .param("member", member.id())
            .param("week", weekStart)
            .query(SheetState.class)
            .optional()
            .orElse(new SheetState("draft", null));
    List<Entry> list = entriesOf(member, weekStart);
    Map<LocalDate, Integer> totals = new LinkedHashMap<>();
    for (int i = 0; i < 7; i++) {
      totals.put(weekStart.plusDays(i), 0);
    }
    list.forEach(entry -> totals.merge(entry.date(), entry.minutes(), Integer::sum));
    return new Week(
        weekStart,
        sheet.status(),
        sheet.comment(),
        editable(sheet.status()),
        totals.entrySet().stream().map(day -> new Day(day.getKey(), day.getValue())).toList(),
        totals.values().stream().mapToInt(Integer::intValue).sum(),
        list,
        loggable(member));
  }

  @Transactional
  public Entry create(Member member, Input input) {
    Rules rules = calendar.rules();
    checkDate(rules, input.date());
    checkProject(member, input.projectId());
    int minutes = Rounding.round(input.minutes(), rules.rounding());
    Sheet sheet = lockWeek(member, WeekCalendar.weekStartOf(rules, input.date()));
    checkDay(member, input.date(), NONE, minutes);
    TimeEntry entry =
        entries.saveAndFlush(
            new TimeEntry(
                member.tenantId(),
                sheet.id(),
                member.id(),
                input.projectId(),
                input.date(),
                minutes,
                input.note(),
                clock.instant()));
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("date", input.date().toString());
    details.put("projectId", input.projectId().toString());
    details.put("minutes", minutes);
    audit.record(member.id(), "entry.created", "time_entry", entry.id(), details);
    return view(entry);
  }

  /** Changes an own entry; its date may move only inside its week. */
  @Transactional
  public Entry change(Member member, UUID id, Input input, long version) {
    Rules rules = calendar.rules();
    TimeEntry entry = find(member, id, version);
    LocalDate week = WeekCalendar.weekStartOf(rules, entry.date());
    if (!WeekCalendar.weekStartOf(rules, input.date()).equals(week)) {
      throw ApiProblem.invalid("date", "must stay in the entry's week");
    }
    checkDate(rules, input.date());
    checkProject(member, input.projectId());
    int minutes = Rounding.round(input.minutes(), rules.rounding());
    lockWeek(member, week);
    checkDay(member, input.date(), id, minutes);
    Map<String, List<@Nullable Object>> changed = new LinkedHashMap<>();
    AuditLog.diff(changed, "projectId", entry.projectId(), input.projectId());
    AuditLog.diff(changed, "date", entry.date(), input.date());
    AuditLog.diff(changed, "minutes", entry.minutes(), minutes);
    AuditLog.diff(changed, "note", entry.note(), input.note());
    if (!changed.isEmpty()) {
      entry.change(input.projectId(), input.date(), minutes, input.note(), clock.instant());
      entries.saveAndFlush(entry);
      audit.record(member.id(), "entry.updated", "time_entry", id, changed);
    }
    return view(entry);
  }

  /** Deletes an own entry; also one on a project that is archived or that they left. */
  @Transactional
  public void delete(Member member, UUID id, long version) {
    Rules rules = calendar.rules();
    TimeEntry entry = find(member, id, version);
    lockWeek(member, WeekCalendar.weekStartOf(rules, entry.date()));
    entries.delete(entry);
    entries.flush();
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("date", entry.date().toString());
    details.put("projectId", entry.projectId().toString());
    details.put("minutes", entry.minutes());
    audit.record(member.id(), "entry.deleted", "time_entry", id, details);
  }

  /**
   * Copies last week's rows into {@code weekStart}: the project and the minutes (rounded with
   * today's rule), never the note. It never overwrites: a day that already has an entry on the
   * project is skipped. Archived projects, projects the member left, days after this week and days
   * that would pass 24 hours are skipped too; the answer says which and why.
   */
  @Transactional
  public Copied copyPrevious(Member member, LocalDate weekStart) {
    Rules rules = calendar.rules();
    WeekCalendar.checkWeekStart(rules, weekStart);
    Sheet sheet = lockWeek(member, weekStart);
    LocalDate lastDay = calendar.currentWeekStart(rules).plusDays(6);
    Set<UUID> open = new HashSet<>();
    loggable(member).forEach(project -> open.add(project.id()));
    Set<String> taken = new HashSet<>();
    Map<LocalDate, Integer> totals = new HashMap<>();
    for (Entry entry : entriesOf(member, weekStart)) {
      taken.add(entry.projectId() + "@" + entry.date());
      totals.merge(entry.date(), entry.minutes(), Integer::sum);
    }
    List<Entry> created = new ArrayList<>();
    List<Skipped> skipped = new ArrayList<>();
    for (Entry source : entriesOf(member, weekStart.minusWeeks(1))) {
      LocalDate date = source.date().plusWeeks(1);
      int minutes = Rounding.round(source.minutes(), rules.rounding());
      String reason = null;
      if (!open.contains(source.projectId())) {
        reason = "project-unavailable";
      } else if (date.isAfter(lastDay)) {
        reason = "future";
      } else if (!taken.add(source.projectId() + "@" + date)) {
        reason = "exists";
      } else if (totals.getOrDefault(date, 0) + minutes > DAY) {
        reason = "day-full";
      }
      if (reason != null) {
        skipped.add(new Skipped(date, source.projectId(), reason));
        continue;
      }
      totals.merge(date, minutes, Integer::sum);
      TimeEntry entry =
          entries.saveAndFlush(
              new TimeEntry(
                  member.tenantId(),
                  sheet.id(),
                  member.id(),
                  source.projectId(),
                  date,
                  minutes,
                  "",
                  clock.instant()));
      created.add(view(entry));
    }
    if (!created.isEmpty()) {
      audit.record(
          member.id(),
          "week.copied",
          "timesheet",
          sheet.id(),
          Map.of("created", created.size(), "skipped", skipped.size()));
    }
    return new Copied(created, skipped);
  }

  // --- The rules -----------------------------------------------------------------------------

  /** Not after the end of the current week, in the tenant's time zone. */
  private void checkDate(Rules rules, LocalDate date) {
    if (date.isAfter(calendar.currentWeekStart(rules).plusDays(6))) {
      throw ApiProblem.invalid("date", "must not be after the end of this week");
    }
  }

  /** The member is on the project, and it is not archived. */
  private void checkProject(Member member, UUID projectId) {
    Boolean archived =
        jdbc.sql(
                """
                select p.archived from projects p
                  join project_members pm on pm.project_id = p.id
                 where p.id = :project and pm.member_id = :member\
                """)
            .param("project", projectId)
            .param("member", member.id())
            .query(Boolean.class)
            .optional()
            .orElse(null);
    if (archived == null) {
      throw ApiProblem.invalid("projectId", "you are not on this project");
    }
    if (archived) {
      throw ApiProblem.conflict(
          Projects.ARCHIVED, "No new time on an archived project.", "projectId", "is archived");
    }
  }

  /**
   * Makes the week's timesheet if it is not there yet, then locks it until the end of the
   * transaction. Every save of this member in this week waits here for the one before it.
   */
  private Sheet lockWeek(Member member, LocalDate weekStart) {
    jdbc.sql(
            """
            insert into timesheets (tenant_id, member_id, week_start)
            values (:tenant, :member, :week) on conflict do nothing\
            """)
        .param("tenant", member.tenantId())
        .param("member", member.id())
        .param("week", weekStart)
        .update();
    Sheet sheet =
        jdbc.sql(
                """
                select id, status from timesheets
                 where member_id = :member and week_start = :week for update\
                """)
            .param("member", member.id())
            .param("week", weekStart)
            .query(Sheet.class)
            .single();
    if (!editable(sheet.status())) {
      throw ApiProblem.conflict(
          WEEK_LOCKED, "This week is " + sheet.status() + " and cannot be changed.");
    }
    return sheet;
  }

  /** The day stays within 24 hours with {@code minutes} more ({@code except}: the entry edited). */
  private void checkDay(Member member, LocalDate date, UUID except, int minutes) {
    int logged =
        jdbc.sql(
                """
                select coalesce(sum(minutes), 0) from time_entries
                 where member_id = :member and entry_date = :date and id <> :except\
                """)
            .param("member", member.id())
            .param("date", date)
            .param("except", except)
            .query(Integer.class)
            .single();
    if (logged + minutes > DAY) {
      throw ApiProblem.conflict(
          DAY_FULL,
          "A day has at most 24 hours; " + logged + " minutes are already logged on " + date + ".",
          "minutes",
          "would pass 24 hours");
    }
  }

  private static boolean editable(String status) {
    return status.equals("draft") || status.equals("rejected");
  }

  // --- Reading -------------------------------------------------------------------------------

  private TimeEntry find(Member member, UUID id, long version) {
    TimeEntry entry =
        entries
            .findByIdAndMemberId(id, member.id())
            .orElseThrow(() -> ApiProblem.notFound("The entry"));
    if (entry.version() != version) {
      throw ApiProblem.stale();
    }
    return entry;
  }

  private List<Entry> entriesOf(Member member, LocalDate weekStart) {
    return jdbc.sql(
            """
            select e.id, e.entry_date, e.project_id, p.name, e.minutes, e.note, e.version
              from time_entries e join projects p on p.id = e.project_id
             where e.member_id = :member and e.entry_date between :from and :to
             order by e.entry_date, lower(p.name), e.created_at\
            """)
        .param("member", member.id())
        .param("from", weekStart)
        .param("to", weekStart.plusDays(6))
        .query((row, n) ->
            new Entry(
                row.getObject(1, UUID.class),
                row.getObject(2, LocalDate.class),
                row.getObject(3, UUID.class),
                row.getString(4),
                row.getInt(5),
                row.getString(6),
                row.getLong(7)))
        .list();
  }

  private List<Project> loggable(Member member) {
    return jdbc.sql(
            """
            select p.id, p.name from projects p
              join project_members pm on pm.project_id = p.id
             where pm.member_id = :member and not p.archived
             order by lower(p.name)\
            """)
        .param("member", member.id())
        .query(Project.class)
        .list();
  }

  private Entry view(TimeEntry entry) {
    String name =
        jdbc.sql("select name from projects where id = :id")
            .param("id", entry.projectId())
            .query(String.class)
            .single();
    return new Entry(
        entry.id(),
        entry.date(),
        entry.projectId(),
        name,
        entry.minutes(),
        entry.note(),
        entry.version());
  }
}
