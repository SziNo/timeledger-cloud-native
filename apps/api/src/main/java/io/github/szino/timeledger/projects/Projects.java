package io.github.szino.timeledger.projects;

import io.github.szino.timeledger.audit.AuditLog;
import io.github.szino.timeledger.members.MemberRepository;
import io.github.szino.timeledger.members.MemberRow;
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

/** Projects: an admin creates, renames, archives, sets the lead and assigns people. */
@Service
public class Projects {

  public static final String DUPLICATE_NAME = "urn:timeledger:problem:duplicate-name";
  public static final String ARCHIVED = "urn:timeledger:problem:project-archived";

  /** What the API shows. */
  public record View(UUID id, String name, @Nullable UUID leadId, boolean archived, long version) {}

  /** A person on a project. */
  public record Assignee(UUID memberId, String displayName, boolean active) {}

  private static final UUID NOBODY = new UUID(0, 0);

  private final ProjectRepository projects;
  private final MemberRepository members;
  private final JdbcClient jdbc;
  private final AuditLog audit;

  Projects(ProjectRepository projects, MemberRepository members, JdbcClient jdbc, AuditLog audit) {
    this.projects = projects;
    this.members = members;
    this.jdbc = jdbc;
    this.audit = audit;
  }

  /** An admin sees every project; everyone else the ones they work on or lead. */
  @Transactional(readOnly = true)
  public List<View> visibleTo(Member member) {
    List<ProjectRow> rows =
        member.role().equals("admin")
            ? projects.findAllByOrderByArchivedAscNameAsc()
            : projects.findVisibleTo(member.id());
    return rows.stream().map(Projects::view).toList();
  }

  @Transactional
  public View create(Member admin, String name, @Nullable UUID leadId) {
    checkName(name, NOBODY);
    checkLead(leadId);
    ProjectRow row = projects.saveAndFlush(new ProjectRow(admin.tenantId(), name, leadId));
    Map<String, @Nullable Object> details = new LinkedHashMap<>();
    details.put("name", name);
    details.put("leadId", leadId == null ? null : leadId.toString());
    audit.record(admin.id(), "project.created", "project", row.id(), details);
    return view(row);
  }

  @Transactional
  public View change(
      Member admin, UUID id, String name, @Nullable UUID leadId, boolean archived, long version) {
    ProjectRow row = find(id);
    if (row.version() != version) {
      throw ApiProblem.stale();
    }
    checkName(name, id);
    if (leadId != null && !leadId.equals(row.leadId())) {
      checkLead(leadId);
    }
    Map<String, List<@Nullable Object>> changed = new LinkedHashMap<>();
    AuditLog.diff(changed, "name", row.name(), name);
    AuditLog.diff(changed, "leadId", row.leadId(), leadId);
    AuditLog.diff(changed, "archived", row.archived(), archived);
    if (!changed.isEmpty()) {
      row.change(name, leadId, archived);
      projects.saveAndFlush(row);
      audit.record(admin.id(), "project.updated", "project", id, changed);
    }
    return view(row);
  }

  @Transactional(readOnly = true)
  public List<Assignee> assignees(UUID projectId) {
    find(projectId);
    return jdbc.sql(
            """
            select m.id as member_id, m.display_name, m.active from project_members pm
              join members m on m.id = pm.member_id
             where pm.project_id = :project
             order by m.display_name, m.email\
            """)
        .param("project", projectId)
        .query(Assignee.class)
        .list();
  }

  /** Puts a member on a project; nothing happens if they are already on it. */
  @Transactional
  public void assign(Member admin, UUID projectId, UUID memberId) {
    ProjectRow project = find(projectId);
    if (project.archived()) {
      throw ApiProblem.conflict(ARCHIVED, "Nobody can be added to an archived project.");
    }
    MemberRow member =
        members.findById(memberId).orElseThrow(() -> ApiProblem.notFound("The member"));
    if (!member.active()) {
      throw ApiProblem.invalid("memberId", "is deactivated");
    }
    int added =
        jdbc.sql(
                """
                insert into project_members (tenant_id, project_id, member_id)
                values (:tenant, :project, :member) on conflict do nothing\
                """)
            .param("tenant", admin.tenantId())
            .param("project", projectId)
            .param("member", memberId)
            .update();
    if (added == 1) {
      audit.record(
          admin.id(),
          "project.member_added",
          "project",
          projectId,
          Map.of("memberId", memberId.toString()));
    }
  }

  /**
   * Takes a member off a project; their entries stay (they point to the project and the member
   * directly). Nothing happens if they were not on it.
   */
  @Transactional
  public void unassign(Member admin, UUID projectId, UUID memberId) {
    find(projectId);
    int removed =
        jdbc.sql("delete from project_members where project_id = :project and member_id = :member")
            .param("project", projectId)
            .param("member", memberId)
            .update();
    if (removed == 1) {
      audit.record(
          admin.id(),
          "project.member_removed",
          "project",
          projectId,
          Map.of("memberId", memberId.toString()));
    }
  }

  private void checkName(String name, UUID id) {
    if (projects.nameTaken(name, id)) {
      throw ApiProblem.conflict(
          DUPLICATE_NAME, "Another project has this name.", "name", "is already used");
    }
  }

  private void checkLead(@Nullable UUID leadId) {
    if (leadId == null) {
      return;
    }
    MemberRow lead =
        members
            .findById(leadId)
            .orElseThrow(() -> ApiProblem.invalid("leadId", "is not a member of this tenant"));
    if (!lead.canApprove()) {
      throw ApiProblem.invalid("leadId", "must be an active admin or manager");
    }
  }

  private ProjectRow find(UUID id) {
    return projects.findById(id).orElseThrow(() -> ApiProblem.notFound("The project"));
  }

  private static View view(ProjectRow row) {
    return new View(row.id(), row.name(), row.leadId(), row.archived(), row.version());
  }
}
