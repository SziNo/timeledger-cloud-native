package io.github.szino.timeledger.members;

import io.github.szino.timeledger.security.Member;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The members, for admins. New members come from {@code add-member} (or a later admin page): the
 * person's account is made at the identity provider, not here.
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
class MembersController {

  record Body(
      @NotBlank @Size(max = 200) String displayName,
      @NotNull
          @Pattern(regexp = "admin|manager|member", message = "must be admin, manager or member")
          String role,
      @Nullable UUID approverId,
      @NotNull Boolean active,
      @NotNull Long version) {}

  private final Members members;

  MembersController(Members members) {
    this.members = members;
  }

  @GetMapping("/api/members")
  List<Members.View> list() {
    return members.list();
  }

  @GetMapping("/api/members/{id}")
  Members.View get(@PathVariable UUID id) {
    return members.get(id);
  }

  @PutMapping("/api/members/{id}")
  Members.View put(
      @AuthenticationPrincipal Member admin, @PathVariable UUID id, @Valid @RequestBody Body body) {
    return members.change(
        admin,
        id,
        new Members.Change(
            body.displayName().strip(),
            body.role(),
            body.approverId(),
            body.active(),
            body.version()));
  }
}
