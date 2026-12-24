package io.github.szino.timeledger.api;

import io.github.szino.timeledger.security.Member;
import io.github.szino.timeledger.security.Memberships;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in member, for the frontend's header and its menus. */
@RestController
class MeController {

  record Me(
      UUID id, UUID tenantId, String tenantName, String email, String displayName, String role) {}

  private final Memberships memberships;

  MeController(Memberships memberships) {
    this.memberships = memberships;
  }

  @GetMapping("/api/me")
  Me me(@AuthenticationPrincipal Member member) {
    return new Me(
        member.id(),
        member.tenantId(),
        memberships.tenantName(),
        member.email(),
        member.displayName(),
        member.role());
  }
}
