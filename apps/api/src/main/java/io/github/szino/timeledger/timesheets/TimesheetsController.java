package io.github.szino.timeledger.timesheets;

import io.github.szino.timeledger.security.Member;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Submitting, withdrawing and deciding on weeks. */
@RestController
class TimesheetsController {

  record Approval(@NotNull Long version, @Nullable @Size(max = 1000) String comment) {}

  record Rejection(@NotNull Long version, @NotBlank @Size(max = 1000) String comment) {}

  private final Timesheets timesheets;

  TimesheetsController(Timesheets timesheets) {
    this.timesheets = timesheets;
  }

  @PostMapping("/api/weeks/{weekStart}/submit")
  Timesheets.State submit(
      @AuthenticationPrincipal Member member,
      @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
    return timesheets.submit(member, weekStart);
  }

  @PostMapping("/api/weeks/{weekStart}/withdraw")
  Timesheets.State withdraw(
      @AuthenticationPrincipal Member member,
      @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
    return timesheets.withdraw(member, weekStart);
  }

  @GetMapping("/api/approvals")
  @PreAuthorize("hasRole('MANAGER')")
  List<Timesheets.Pending> pending(@AuthenticationPrincipal Member member) {
    return timesheets.pending(member);
  }

  @GetMapping("/api/timesheets/{id}")
  Timesheets.Sheet sheet(@AuthenticationPrincipal Member member, @PathVariable UUID id) {
    return timesheets.sheet(member, id);
  }

  @PostMapping("/api/timesheets/{id}/approve")
  @PreAuthorize("hasRole('MANAGER')")
  Timesheets.State approve(
      @AuthenticationPrincipal Member member,
      @PathVariable UUID id,
      @Valid @RequestBody Approval approval) {
    return timesheets.approve(member, id, approval.version(), blankToNull(approval.comment()));
  }

  @PostMapping("/api/timesheets/{id}/reject")
  @PreAuthorize("hasRole('MANAGER')")
  Timesheets.State reject(
      @AuthenticationPrincipal Member member,
      @PathVariable UUID id,
      @Valid @RequestBody Rejection rejection) {
    return timesheets.reject(member, id, rejection.version(), rejection.comment().strip());
  }

  private static @Nullable String blankToNull(@Nullable String comment) {
    return comment == null || comment.isBlank() ? null : comment.strip();
  }
}
