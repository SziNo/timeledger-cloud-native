package io.github.szino.timeledger.reports;

import io.github.szino.timeledger.security.Member;
import io.github.szino.timeledger.web.ApiProblem;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.time.LocalDate;
import java.util.ArrayList;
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
 * Where the time went: totals by project, person or week, and every entry as CSV. Every logged
 * minute counts, whatever the state of its week (Szino, A5); each total is also split by state, and
 * a filter can leave states out. The caller's scope ({@link ReportScope}) always applies.
 */
@Service
public class Reports {

  /** The states of a week, in the order a report shows them. */
  public static final List<String> STATES = List.of("draft", "submitted", "approved", "rejected");

  /** The longest period a report covers. */
  static final int MAX_DAYS = 366;

  /** What a report covers. */
  public record Filter(
      LocalDate from,
      LocalDate to,
      List<String> states,
      @Nullable UUID projectId,
      @Nullable UUID memberId) {}

  /** One project, person or week, with its minutes in all and per state. */
  public record Row(String key, String name, int minutes, Map<String, Integer> byState) {}

  public record Total(int minutes, Map<String, Integer> byState) {}

  public record Report(
      LocalDate from,
      LocalDate to,
      String groupBy,
      List<String> states,
      List<Row> rows,
      Total total) {}

  private static final Set<String> GROUPS = Set.of("project", "member", "week");

  private final JdbcClient jdbc;

  Reports(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Checks the input; a {@code 400} with the field otherwise. */
  public static Filter filter(
      LocalDate from,
      LocalDate to,
      @Nullable List<String> states,
      @Nullable UUID projectId,
      @Nullable UUID memberId) {
    if (to.isBefore(from)) {
      throw ApiProblem.invalid("to", "must not be before from");
    }
    if (from.plusDays(MAX_DAYS - 1L).isBefore(to)) {
      throw ApiProblem.invalid("to", "a report covers at most " + MAX_DAYS + " days");
    }
    List<String> chosen = states == null || states.isEmpty() ? STATES : states;
    for (String state : chosen) {
      if (!STATES.contains(state)) {
        throw ApiProblem.invalid("status", "must be one of " + String.join(", ", STATES));
      }
    }
    // In the fixed order, without repeats.
    List<String> ordered = STATES.stream().filter(chosen::contains).toList();
    return new Filter(from, to, ordered, projectId, memberId);
  }

  @Transactional(readOnly = true)
  public Report report(Member caller, Filter filter, String groupBy) {
    if (!GROUPS.contains(groupBy)) {
      throw ApiProblem.invalid("groupBy", "must be one of project, member, week");
    }
    String key =
        switch (groupBy) {
          case "member" -> "m.id::text, m.display_name";
          case "week" -> "t.week_start::text, t.week_start::text";
          default -> "p.id::text, p.name";
        };
    // Rows come per key and state, ordered by name: gather them per key, keeping that order.
    Map<String, Row> rows = new LinkedHashMap<>();
    Map<String, Integer> total = zeros();
    params(
            jdbc.sql(
                String.join(
                    "\n",
                    "select " + key + ", t.status, sum(e.minutes)::int",
                    FROM,
                    where(caller),
                    "group by 1, 2, 3 order by 2, 1")),
            caller,
            filter)
        .query(result -> {
          String id = result.getString(1);
          String name = result.getString(2);
          String state = result.getString(3);
          int minutes = result.getInt(4);
          Row before = rows.getOrDefault(id, new Row(id, name, 0, zeros()));
          before.byState().merge(state, minutes, Integer::sum);
          rows.put(id, new Row(id, name, before.minutes() + minutes, before.byState()));
          total.merge(state, minutes, Integer::sum);
        });
    int all = total.values().stream().mapToInt(Integer::intValue).sum();
    return new Report(
        filter.from(),
        filter.to(),
        groupBy,
        filter.states(),
        new ArrayList<>(rows.values()),
        new Total(all, total));
  }

  /** Every entry in scope, one CSV line each, oldest first. */
  @Transactional(readOnly = true)
  public void csv(Member caller, Filter filter, Writer out) {
    write(out, Csv.BOM);
    write(
        out,
        Csv.line(
            List.of(
                "date", "week_start", "member", "project", "status", "minutes", "hours", "note")));
    params(
            jdbc.sql(
                String.join(
                    "\n",
                    "select e.entry_date, t.week_start, m.display_name, p.name, t.status,"
                        + " e.minutes, e.note",
                    FROM,
                    where(caller),
                    "order by e.entry_date, lower(m.display_name), lower(p.name), e.created_at")),
            caller,
            filter)
        .query(result -> {
          int minutes = result.getInt(6);
          write(
              out,
              Csv.line(
                  List.of(
                      Csv.date(result.getObject(1, LocalDate.class)),
                      Csv.date(result.getObject(2, LocalDate.class)),
                      Csv.text(result.getString(3)),
                      Csv.text(result.getString(4)),
                      result.getString(5),
                      Csv.number(minutes),
                      Csv.hours(minutes),
                      Csv.text(result.getString(7)))));
        });
  }

  private static final String FROM =
      """
      from time_entries e
      join timesheets t on t.id = e.timesheet_id
      join members m on m.id = e.member_id
      join projects p on p.id = e.project_id\
      """;

  private static String where(Member caller) {
    return """
    where e.entry_date between :from and :to
      and t.status in (:states)
      and (cast(:project as uuid) is null or e.project_id = :project)
      and (cast(:member as uuid) is null or e.member_id = :member)
      and\
    """
        + " "
        + ReportScope.condition(caller);
  }

  private static JdbcClient.StatementSpec params(
      JdbcClient.StatementSpec spec, Member caller, Filter filter) {
    return spec.param("from", filter.from())
        .param("to", filter.to())
        .param("states", filter.states())
        .param("project", filter.projectId())
        .param("member", filter.memberId())
        .param("me", caller.id());
  }

  private static Map<String, Integer> zeros() {
    Map<String, Integer> map = new LinkedHashMap<>();
    STATES.forEach(state -> map.put(state, 0));
    return map;
  }

  private static void write(Writer out, String text) {
    try {
      out.write(text);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
