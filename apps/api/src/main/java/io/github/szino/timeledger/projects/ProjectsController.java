package io.github.szino.timeledger.projects;

import io.github.szino.timeledger.security.Member;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Projects: everyone reads the ones they may see; only an admin changes them. */
@RestController
class ProjectsController {

  record NewProject(@NotBlank @Size(max = 200) String name, @Nullable UUID leadId) {}

  record Body(
      @NotBlank @Size(max = 200) String name,
      @Nullable UUID leadId,
      @NotNull Boolean archived,
      @NotNull Long version) {}

  private final Projects projects;

  ProjectsController(Projects projects) {
    this.projects = projects;
  }

  @GetMapping("/api/projects")
  List<Projects.View> list(@AuthenticationPrincipal Member member) {
    return projects.visibleTo(member);
  }

  @PostMapping("/api/projects")
  @ResponseStatus(HttpStatus.CREATED)
  @PreAuthorize("hasRole('ADMIN')")
  Projects.View create(
      @AuthenticationPrincipal Member admin, @Valid @RequestBody NewProject project) {
    return projects.create(admin, project.name().strip(), project.leadId());
  }

  @PutMapping("/api/projects/{id}")
  @PreAuthorize("hasRole('ADMIN')")
  Projects.View put(
      @AuthenticationPrincipal Member admin, @PathVariable UUID id, @Valid @RequestBody Body body) {
    return projects.change(
        admin, id, body.name().strip(), body.leadId(), body.archived(), body.version());
  }

  @GetMapping("/api/projects/{id}/members")
  @PreAuthorize("hasRole('ADMIN')")
  List<Projects.Assignee> assignees(@PathVariable UUID id) {
    return projects.assignees(id);
  }

  @PutMapping("/api/projects/{id}/members/{memberId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @PreAuthorize("hasRole('ADMIN')")
  void assign(
      @AuthenticationPrincipal Member admin, @PathVariable UUID id, @PathVariable UUID memberId) {
    projects.assign(admin, id, memberId);
  }

  @DeleteMapping("/api/projects/{id}/members/{memberId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @PreAuthorize("hasRole('ADMIN')")
  void unassign(
      @AuthenticationPrincipal Member admin, @PathVariable UUID id, @PathVariable UUID memberId) {
    projects.unassign(admin, id, memberId);
  }
}
