package io.github.szino.timeledger.audit;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The audit log for admins, newest first, a page at a time. Paging is by id ({@code before}), not
 * by offset: a page stays right while new rows arrive, and a deep page costs no more than the
 * first. The limit is checked by Spring MVC's own method validation (400 with the reason).
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
class AuditController {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  record Entry(
      long id,
      Instant at,
      @Nullable UUID actorId,
      @Nullable String actorName,
      String action,
      String entityType,
      @Nullable UUID entityId,
      JsonNode details) {}

  /** {@code next}: pass it as {@code before} for the next page; empty on the last page. */
  record Page(List<Entry> items, @Nullable Long next) {}

  private record Row(
      long id,
      Instant at,
      @Nullable UUID actorId,
      @Nullable String actorName,
      String action,
      String entityType,
      @Nullable UUID entityId,
      String details) {}

  private final JdbcClient jdbc;

  AuditController(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @GetMapping("/api/audit")
  @Transactional(readOnly = true)
  public Page list(
      @RequestParam(required = false) @Nullable Long before,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
    List<Row> rows =
        jdbc.sql(
                """
                select a.id, a.at, a.actor_id, m.display_name as actor_name, a.action,
                       a.entity_type, a.entity_id, a.details::text as details
                  from audit_log a left join members m on m.id = a.actor_id
                 where a.id < :before
                 order by a.id desc
                 limit :limit\
                """)
            .param("before", before == null ? Long.MAX_VALUE : before)
            .param("limit", limit + 1)
            .query(Row.class)
            .list();
    boolean more = rows.size() > limit;
    List<Entry> items =
        rows.stream()
            .limit(limit)
            .map(row ->
                new Entry(
                    row.id(),
                    row.at(),
                    row.actorId(),
                    row.actorName(),
                    row.action(),
                    row.entityType(),
                    row.entityId(),
                    JSON.readTree(row.details())))
            .toList();
    return new Page(items, more ? items.getLast().id() : null);
  }
}
