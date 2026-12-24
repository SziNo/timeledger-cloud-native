package io.github.szino.timeledger.audit;

import io.github.szino.timeledger.tenant.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the audit log: who changed what, in the same transaction as the change, so a change and
 * its audit row are saved together or not at all. The app role can only insert and read it (V1).
 */
@Component
public class AuditLog {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final JdbcClient jdbc;

  AuditLog(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Adds {@code field: [before, after]} to {@code changed} when the value changed, as text (ids as
   * their usual form), so the details read the same whatever the type.
   */
  public static void diff(
      Map<String, List<@Nullable Object>> changed,
      String field,
      @Nullable Object before,
      @Nullable Object after) {
    if (!Objects.equals(before, after)) {
      List<@Nullable Object> pair = new ArrayList<>();
      pair.add(before == null ? null : before.toString());
      pair.add(after == null ? null : after.toString());
      changed.put(field, pair);
    }
  }

  /**
   * One audit row in the current tenant.
   *
   * @param actor the member who made the change; {@code null} for an operator command
   * @param details what changed, for example {@code {"role": ["member", "manager"]}}
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void record(
      @Nullable UUID actor,
      String action,
      String entityType,
      UUID entityId,
      Map<String, ?> details) {
    UUID tenant =
        TenantContext.current()
            .orElseThrow(() -> new IllegalStateException("An audit row needs a tenant."));
    jdbc.sql(
            """
            insert into audit_log (tenant_id, actor_id, action, entity_type, entity_id, details)
            values (:tenant, :actor, :action, :type, :entity, :details::jsonb)\
            """)
        .param("tenant", tenant)
        .param("actor", actor)
        .param("action", action)
        .param("type", entityType)
        .param("entity", entityId)
        .param("details", JSON.writeValueAsString(details))
        .update();
  }
}
