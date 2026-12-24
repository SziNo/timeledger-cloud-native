package io.github.szino.timeledger.api;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.info.GitProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Which build is running: useful after a deploy. */
@RestController
class VersionController {

  record Version(String version, String commit) {}

  private final Version version;

  VersionController(@Nullable BuildProperties build, @Nullable GitProperties git) {
    this.version =
        new Version(
            build != null ? build.getVersion() : "unknown",
            git != null && git.getShortCommitId() != null ? git.getShortCommitId() : "unknown");
  }

  @GetMapping("/api/version")
  Version version() {
    return version;
  }
}
