package io.github.szino.timeledger.timesheets;

import io.github.szino.timeledger.audit.AuditLog;
import io.github.szino.timeledger.entries.WeekCalendar;
import io.github.szino.timeledger.entries.WeekCalendar.Rules;
import io.github.szino.timeledger.entries.Weeks;
import io.github.szino.timeledger.security.Member;
import io.github.szino.timeledger.web.ApiProblem;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The life of a week (A0 and A5 decisions):
 *
 * <pre>
 * draft ──submit──▶ submitted ──approve──▶ approved (final)
 *   ▲                 │   │
 *   └────withdraw─────┘   └──reject──▶ rejected ──submit──▶ submitted
 * </pre>
 *
 * <ul>
 *   <li>A member submits and withdraws only their own week; a withdrawal only while nobody has
 *       decided.
 *   <li>The member's approver decides, or any admin (the fallback); never the member.
 *   <li>A rejection needs a comment; an approval is final.
 *   <li>Every change is one conditional {@code UPDATE} and raises the version. A decision names the
 *       version ({@code where version = ...}): of two changes at the same moment, exactly one finds
 *       its row, and a week changed since it was read is never decided on.
 * </ul>
 */
@Service
public class Timesheets {

  public static final String NOT_SUBMITTED = "urn:timeledger:problem:not-submitted";
  public static final String NO_APPROVER = "urn:timeledger:problem:no-approver";

  /** A week waiting for a decision. */
  public record Pending(
      UUID id,
      UUID memberId,
      String memberName,
      LocalDate weekStart,
      Instant submittedAt,
      int totalMinutes,
      long version) {}

  /** One entry of a week, as the approver sees it. */
  public record Line(LocalDate date, String projectName, int minutes, String note) {}

  /** A whole week, for its member, their approver and the admins. */
  public record Sheet(
      UUID id,
      UUID memberId,
      String memberName,
      LocalDate weekStart,
      String status,
      @Nullable Instant submittedAt,
      @Nullable String decidedBy,
      @Nullable Instant decidedAt,
      @Nullable String comment,
      int totalMinutes,
      List<Line> lines,
      boolean canDecide,
      long version) {}

  /** The state after a change. */
  public record State(UUID id, LocalDate weekStart, String status, long version) {}

  private record Row(
      UUID id,
      UUID memberId,
      LocalDate weekStart,
      String status,
      long version,
      @Nullable UUID approverId) {}

  private final JdbcClient jdbc;
  private final AuditLog audit;
  private final WeekCalendar calendar;
  private final Clock clock;

  Timesheets(JdbcClient jdbc, AuditLog audit, WeekCalendar calendar, Clock clock) {
    this.jdbc = jdbc;
    this.audit = audit;
    this.calendar = calendar;
    this.clock = clock;
  }

  // --- The member's own week -----------------------------------------------------------------

  /**
   * Submits the member's own week: a week that has started (the current one too), in draft or
   * rejected, and only if someone can decide on it. An empty week can be submitted (a week of leave
   * is a finished week too).
   */
  @Transactional
  public State submit(Member member, LocalDate weekStart) {
    Rules rules = calendar.rules();
    WeekCalendar.checkWeekStart(rules, weekStart);
    if (weekStart.isAfter(calendar.currentWeekStart(rules))) {
      throw ApiProblem.invalid("weekStart", "a week can be submitted once it has started");
    }
    if (!someoneCanDecide(member)) {
      throw ApiProblem.conflict(
          NO_APPROVER,
          "Nobody can decide on this week: there is no approver and no other active admin.");
    }
    jdbc.sql(
            """
            insert into timesheets (tenant_id, member_id, week_start)
            values (:tenant, :member, :week) on conflict do nothing\
            """)
        .param("tenant", member.tenantId())
        .param("member", member.id())
        .param("week", weekStart)
        .update();
    // The row lock of this UPDATE waits for an entry save in progress (which holds FOR UPDATE on
    // the same row), so no entry slips into a submitted week.
    State state =
        jdbc.sql(
                """
                update timesheets
                   set status = 'submitted', submitted_at = :now, decided_by = null,
                       decided_at = null, comment = null, version = version + 1
                 where member_id = :member and week_start = :week
                   and status in ('draft', 'rejected')
                returning id, week_start, status, version\
                """)
            .param("now", now())
            .param("member", member.id())
            .param("week", weekStart)
            .query(State.class)
            .optional()
            .orElseThrow(() ->
                ApiProblem.conflict(
                    Weeks.WEEK_LOCKED, "This week is already submitted or approved."));
    audit.record(
        member.id(),
        "timesheet.submitted",
        "timesheet",
        state.id(),
        Map.of("weekStart", weekStart.toString(), "minutes", minutes(state.id())));
    return state;
  }

  /** Takes the member's own submitted week back to draft, while nobody has decided on it. */
  @Transactional
  public State withdraw(Member member, LocalDate weekStart) {
    WeekCalendar.checkWeekStart(calendar.rules(), weekStart);
    State state =
        jdbc.sql(
                """
                update timesheets
                   set status = 'draft', submitted_at = null, version = version + 1
                 where member_id = :member and week_start = :week and status = 'submitted'
                returning id, week_start, status, version\
                """)
            .param("member", member.id())
            .param("week", weekStart)
            .query(State.class)
            .optional()
            .orElseThrow(() ->
                ApiProblem.conflict(
                    NOT_SUBMITTED,
                    "Only a submitted week that nobody has decided on can be withdrawn."));
    audit.record(
        member.id(),
        "timesheet.withdrawn",
        "timesheet",
        state.id(),
        Map.of("weekStart", weekStart.toString()));
    return state;
  }

  // --- Deciding ------------------------------------------------------------------------------

  /**
   * The submitted weeks the caller may decide on: an admin all others', a manager their people's.
   */
  @Transactional(readOnly = true)
  public List<Pending> pending(Member decider) {
    return jdbc.sql(
            """
            select t.id, t.member_id, m.display_name, t.week_start, t.submitted_at,
                   (select coalesce(sum(e.minutes), 0) from time_entries e
                     where e.timesheet_id = t.id) as total_minutes,
                   t.version
              from timesheets t join members m on m.id = t.member_id
             where t.status = 'submitted' and t.member_id <> :me
               and (:admin or m.approver_id = :me)
             order by t.week_start, m.display_name\
            """)
        .param("me", decider.id())
        .param("admin", isAdmin(decider))
        .query((row, n) ->
            new Pending(
                row.getObject(1, UUID.class),
                row.getObject(2, UUID.class),
                row.getString(3),
                row.getObject(4, LocalDate.class),
                row.getObject(5, OffsetDateTime.class).toInstant(),
                row.getInt(6),
                row.getLong(7)))
        .list();
  }

  /** A week with its entries; visible to its member, their approver and the admins. */
  @Transactional(readOnly = true)
  public Sheet sheet(Member caller, UUID id) {
    Row row = visible(caller, id);
    List<Line> lines =
        jdbc.sql(
                """
                select e.entry_date, p.name, e.minutes, e.note
                  from time_entries e join projects p on p.id = e.project_id
                 where e.timesheet_id = :id
                 order by e.entry_date, lower(p.name), e.created_at\
                """)
            .param("id", id)
            .query((r, n) ->
                new Line(
                    r.getObject(1, LocalDate.class), r.getString(2), r.getInt(3), r.getString(4)))
            .list();
    return jdbc.sql(
            """
            select m.display_name, t.submitted_at, d.display_name, t.decided_at, t.comment
              from timesheets t join members m on m.id = t.member_id
              left join members d on d.id = t.decided_by
             where t.id = :id\
            """)
        .param("id", id)
        .query((r, n) ->
            new Sheet(
                id,
                row.memberId(),
                r.getString(1),
                row.weekStart(),
                row.status(),
                instant(r.getObject(2, OffsetDateTime.class)),
                r.getString(3),
                instant(r.getObject(4, OffsetDateTime.class)),
                r.getString(5),
                lines.stream().mapToInt(Line::minutes).sum(),
                lines,
                row.status().equals("submitted") && mayDecide(caller, row),
                row.version()))
        .single();
  }

  @Transactional
  public State approve(Member decider, UUID id, long version, @Nullable String comment) {
    return decide(decider, id, version, "approved", comment);
  }

  @Transactional
  public State reject(Member decider, UUID id, long version, String comment) {
    return decide(decider, id, version, "rejected", comment);
  }

  private State decide(
      Member decider, UUID id, long version, String status, @Nullable String comment) {
    Row row = visible(decider, id);
    if (!mayDecide(decider, row)) {
      throw new AccessDeniedException("Nobody decides on their own week.");
    }
    if (!row.status().equals("submitted")) {
      throw ApiProblem.conflict(NOT_SUBMITTED, "This week is " + row.status() + ".");
    }
    State state =
        jdbc.sql(
                """
                update timesheets
                   set status = :status, decided_by = :me, decided_at = :now,
                       comment = :comment, version = version + 1
                 where id = :id and version = :version
                returning id, week_start, status, version\
                """)
            .param("status", status)
            .param("me", decider.id())
            .param("now", now())
            .param("comment", comment)
            .param("id", id)
            .param("version", version)
            .query(State.class)
            .optional()
            // The week changed since the approver read it (withdrawn and submitted again), or
            // another decision or a withdrawal won the race: every change raises the version.
            .orElseThrow(ApiProblem::stale);
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("memberId", row.memberId().toString());
    details.put("weekStart", row.weekStart().toString());
    if (comment != null) {
      details.put("comment", comment);
    }
    audit.record(decider.id(), "timesheet." + status, "timesheet", id, details);
    return state;
  }

  // --- Who may see and decide ----------------------------------------------------------------

  /** The week, or a 404 if the caller may not see it (as if it did not exist). */
  private Row visible(Member caller, UUID id) {
    Row row =
        jdbc.sql(
                """
                select t.id, t.member_id, t.week_start, t.status, t.version, m.approver_id
                  from timesheets t join members m on m.id = t.member_id
                 where t.id = :id\
                """)
            .param("id", id)
            .query(Row.class)
            .optional()
            .orElseThrow(() -> ApiProblem.notFound("The week"));
    if (!caller.id().equals(row.memberId()) && !isAdmin(caller) && !isApprover(caller, row)) {
      throw ApiProblem.notFound("The week");
    }
    return row;
  }

  private static boolean mayDecide(Member caller, Row row) {
    return !caller.id().equals(row.memberId()) && (isAdmin(caller) || isApprover(caller, row));
  }

  private static boolean isApprover(Member caller, Row row) {
    return caller.id().equals(row.approverId());
  }

  private static boolean isAdmin(Member member) {
    return member.role().equals("admin");
  }

  /** The member's approver, or an active admin who is not the member (A0: the fallback). */
  private boolean someoneCanDecide(Member member) {
    return jdbc.sql(
            """
            select exists (select 1 from members me
                             join members a on a.id = me.approver_id
                            where me.id = :member and a.active and a.role <> 'member')
                or exists (select 1 from members
                            where role = 'admin' and active and id <> :member)\
            """)
        .param("member", member.id())
        .query(Boolean.class)
        .single();
  }

  private int minutes(UUID timesheet) {
    return jdbc.sql("select coalesce(sum(minutes), 0) from time_entries where timesheet_id = :id")
        .param("id", timesheet)
        .query(Integer.class)
        .single();
  }

  private OffsetDateTime now() {
    return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
  }

  private static @Nullable Instant instant(@Nullable OffsetDateTime time) {
    return time == null ? null : time.toInstant();
  }
}
