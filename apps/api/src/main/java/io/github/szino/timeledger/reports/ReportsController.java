package io.github.szino.timeledger.reports;

import io.github.szino.timeledger.security.Member;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Reports for every role; what each sees is decided by {@link ReportScope}. */
@RestController
class ReportsController {

  private final Reports reports;

  ReportsController(Reports reports) {
    this.reports = reports;
  }

  @GetMapping("/api/reports")
  Reports.Report report(
      @AuthenticationPrincipal Member member,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(defaultValue = "project") String groupBy,
      @RequestParam(required = false) @Nullable List<String> status,
      @RequestParam(required = false) @Nullable UUID projectId,
      @RequestParam(required = false) @Nullable UUID memberId) {
    return reports.report(member, Reports.filter(from, to, status, projectId, memberId), groupBy);
  }

  /** Every entry as CSV, as a download. The input is checked before anything is written. */
  @GetMapping("/api/reports/entries.csv")
  void csv(
      @AuthenticationPrincipal Member member,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(required = false) @Nullable List<String> status,
      @RequestParam(required = false) @Nullable UUID projectId,
      @RequestParam(required = false) @Nullable UUID memberId,
      HttpServletResponse response)
      throws IOException {
    Reports.Filter filter = Reports.filter(from, to, status, projectId, memberId);
    response.setContentType("text/csv");
    response.setCharacterEncoding(StandardCharsets.UTF_8);
    response.setHeader(
        HttpHeaders.CONTENT_DISPOSITION,
        ContentDisposition.attachment()
            .filename("timeledger-" + from + "-" + to + ".csv")
            .build()
            .toString());
    reports.csv(member, filter, response.getWriter());
  }
}
