package io.github.szino.timeledger.settings;

import io.github.szino.timeledger.security.Member;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The tenant's settings: every member reads them (the week view needs them), an admin changes. */
@RestController
class SettingsController {

  record Body(
      @NotBlank @Size(max = 200) String name,
      @NotBlank String timeZone,
      @NotNull @Min(1) @Max(7) Integer weekStart,
      @NotNull Integer roundingMinutes,
      @NotNull Long version) {}

  private final TenantSettings settings;

  SettingsController(TenantSettings settings) {
    this.settings = settings;
  }

  @GetMapping("/api/tenant")
  TenantSettings.View get(@AuthenticationPrincipal Member member) {
    return settings.view(member);
  }

  @PutMapping("/api/tenant")
  @PreAuthorize("hasRole('ADMIN')")
  TenantSettings.View put(@AuthenticationPrincipal Member admin, @Valid @RequestBody Body body) {
    return settings.change(
        admin,
        new TenantSettings.Change(
            body.name().strip(),
            body.timeZone(),
            body.weekStart(),
            body.roundingMinutes(),
            body.version()));
  }
}
