package io.github.szino.timeledger.entries;

import io.github.szino.timeledger.security.Member;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A member's own week and entries. Every role logs its own time. */
@RestController
class WeeksController {

  record NewEntry(
      @NotNull UUID projectId,
      @NotNull LocalDate date,
      @NotNull @Min(1) @Max(1440) Integer minutes,
      @Nullable @Size(max = 500) String note) {}

  record ChangedEntry(
      @NotNull UUID projectId,
      @NotNull LocalDate date,
      @NotNull @Min(1) @Max(1440) Integer minutes,
      @Nullable @Size(max = 500) String note,
      @NotNull Long version) {}

  private final Weeks weeks;

  WeeksController(Weeks weeks) {
    this.weeks = weeks;
  }

  @GetMapping("/api/weeks/{weekStart}")
  Weeks.Week week(
      @AuthenticationPrincipal Member member,
      @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
    return weeks.week(member, weekStart);
  }

  @PostMapping("/api/weeks/{weekStart}/copy-previous")
  Weeks.Copied copyPrevious(
      @AuthenticationPrincipal Member member,
      @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
    return weeks.copyPrevious(member, weekStart);
  }

  @PostMapping("/api/entries")
  @ResponseStatus(HttpStatus.CREATED)
  Weeks.Entry create(@AuthenticationPrincipal Member member, @Valid @RequestBody NewEntry entry) {
    return weeks.create(
        member,
        new Weeks.Input(entry.projectId(), entry.date(), entry.minutes(), note(entry.note())));
  }

  @PutMapping("/api/entries/{id}")
  Weeks.Entry change(
      @AuthenticationPrincipal Member member,
      @PathVariable UUID id,
      @Valid @RequestBody ChangedEntry entry) {
    return weeks.change(
        member,
        id,
        new Weeks.Input(entry.projectId(), entry.date(), entry.minutes(), note(entry.note())),
        entry.version());
  }

  @DeleteMapping("/api/entries/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void delete(
      @AuthenticationPrincipal Member member, @PathVariable UUID id, @RequestParam long version) {
    weeks.delete(member, id, version);
  }

  private static String note(@Nullable String note) {
    return note == null ? "" : note.strip();
  }
}
