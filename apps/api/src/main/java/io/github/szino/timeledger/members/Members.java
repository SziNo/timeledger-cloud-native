package io.github.szino.timeledger.members;

import io.github.szino.timeledger.audit.AuditLog;
import io.github.szino.timeledger.security.Member;
import io.github.szino.timeledger.web.ApiProblem;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The admin's view of the members: list, change a role, set an approver, deactivate. */
@Service
public class Members {

  public static final String LAST_ADMIN = "urn:timeledger:problem:last-admin";

  /** What the API shows. */
  public record View(
      UUID id,
      String email,
      String displayName,
      String role,
      @Nullable UUID approverId,
      boolean active,
      boolean signedIn,
      long version) {}

  /** A change, made on {@code version}. */
  public record Change(
      String displayName, String role, @Nullable UUID approverId, boolean active, long version) {}

  private final MemberRepository members;
  private final JdbcClient jdbc;
  private final AuditLog audit;

  Members(MemberRepository members, JdbcClient jdbc, AuditLog audit) {
    this.members = members;
    this.jdbc = jdbc;
    this.audit = audit;
  }

  @Transactional(readOnly = true)
  public List<View> list() {
    List<UUID> signedIn =
        jdbc.sql("select id from members where sub is not null").query(UUID.class).list();
    return members.findAllByOrderByDisplayNameAscEmailAsc().stream()
        .map(row -> view(row, signedIn.contains(row.id())))
        .toList();
  }

  @Transactional(readOnly = true)
  public View get(UUID id) {
    return view(find(id));
  }

  /**
   * Changes a member. The rules:
   *
   * <ul>
   *   <li>the approver is an active admin or manager of the tenant, and not the member;
   *   <li>the tenant always keeps an active admin;
   *   <li>a member who can no longer approve (now a member, or deactivated) stops being anyone's
   *       approver and any project's lead: those weeks go to the admins.
   * </ul>
   */
  @Transactional
  public View change(Member admin, UUID id, Change change) {
    MemberRow row = find(id);
    if (row.version() != change.version()) {
      throw ApiProblem.stale();
    }
    if (change.approverId() != null) {
      if (change.approverId().equals(id)) {
        throw ApiProblem.invalid("approverId", "nobody approves their own weeks");
      }
      MemberRow approver =
          members
              .findById(change.approverId())
              .orElseThrow(
                  () -> ApiProblem.invalid("approverId", "is not a member of this tenant"));
      if (!approver.canApprove()) {
        throw ApiProblem.invalid("approverId", "must be an active admin or manager");
      }
    }
    boolean wasActiveAdmin = row.active() && row.role().equals("admin");
    boolean staysActiveAdmin = change.active() && change.role().equals("admin");
    if (wasActiveAdmin && !staysActiveAdmin && members.countByRoleAndActiveTrue("admin") <= 1) {
      throw ApiProblem.conflict(
          LAST_ADMIN, "The tenant must keep at least one active admin.", "role", "last admin");
    }

    Map<String, List<@Nullable Object>> changed = new LinkedHashMap<>();
    AuditLog.diff(changed, "displayName", row.displayName(), change.displayName());
    AuditLog.diff(changed, "role", row.role(), change.role());
    AuditLog.diff(changed, "approverId", row.approverId(), change.approverId());
    AuditLog.diff(changed, "active", row.active(), change.active());
    if (changed.isEmpty()) {
      return view(row);
    }
    boolean couldApprove = row.canApprove();
    row.change(change.displayName(), change.role(), change.approverId(), change.active());
    members.saveAndFlush(row);
    audit.record(admin.id(), "member.updated", "member", id, changed);
    if (couldApprove && !row.canApprove()) {
      stopApproving(admin, row);
    }
    return view(row);
  }

  /** The weeks of the people this member approved go to the admins; their projects lose a lead. */
  private void stopApproving(Member admin, MemberRow row) {
    for (MemberRow approved : members.findByApproverId(row.id())) {
      approved.clearApprover();
      members.saveAndFlush(approved);
      audit.record(
          admin.id(),
          "member.approver_cleared",
          "member",
          approved.id(),
          Map.of("approverId", row.id().toString()));
    }
    List<UUID> led =
        jdbc.sql(
                "update projects set lead_id = null, version = version + 1 where lead_id = :id returning id")
            .param("id", row.id())
            .query(UUID.class)
            .list();
    for (UUID project : led) {
      audit.record(
          admin.id(),
          "project.lead_cleared",
          "project",
          project,
          Map.of("leadId", row.id().toString()));
    }
  }

  private MemberRow find(UUID id) {
    return members.findById(id).orElseThrow(() -> ApiProblem.notFound("The member"));
  }

  private View view(MemberRow row) {
    boolean signedIn =
        jdbc.sql("select sub is not null from members where id = :id")
            .param("id", row.id())
            .query(Boolean.class)
            .single();
    return view(row, signedIn);
  }

  private static View view(MemberRow row, boolean signedIn) {
    return new View(
        row.id(),
        row.email(),
        row.displayName(),
        row.role(),
        row.approverId(),
        row.active(),
        signedIn,
        row.version());
  }
}
