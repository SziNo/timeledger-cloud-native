package io.github.szino.timeledger.demo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * The demo data of one run of {@link DemoGenerator}: plain rows, in the shape of the tables.
 *
 * <p>{@link #lines()} is a canonical text form of every row, and {@link #checksum()} its SHA-256.
 * The integration test reads the same form back from the database, so it proves both that the
 * generator is deterministic and that every row arrived unchanged.
 */
public record DemoData(
    List<Tenant> tenants,
    List<Member> members,
    List<Project> projects,
    List<Assignment> assignments,
    List<Timesheet> timesheets,
    List<Entry> entries,
    List<Audit> audits) {

  public record Tenant(
      UUID id,
      String name,
      String timeZone,
      int weekStart,
      int roundingMinutes,
      Instant createdAt) {}

  public record Member(
      UUID id,
      UUID tenantId,
      String email,
      String displayName,
      String role,
      UUID approverId,
      Instant createdAt) {}

  public record Project(
      UUID id, UUID tenantId, String name, UUID leadId, boolean archived, Instant createdAt) {}

  public record Assignment(UUID tenantId, UUID projectId, UUID memberId) {}

  public record Timesheet(
      UUID id,
      UUID tenantId,
      UUID memberId,
      LocalDate weekStart,
      String status,
      Instant submittedAt,
      UUID decidedBy,
      Instant decidedAt,
      String comment,
      Instant createdAt) {}

  public record Entry(
      UUID id,
      UUID tenantId,
      UUID timesheetId,
      UUID memberId,
      UUID projectId,
      LocalDate date,
      int minutes,
      String note,
      Instant createdAt) {}

  /** {@code details} is one key and one text value, for example {@code {"status": "approved"}}. */
  public record Audit(
      UUID tenantId,
      Instant at,
      UUID actorId,
      String action,
      String entityType,
      UUID entityId,
      String details) {}

  /** Every row as one line, table by table, each table's lines sorted. */
  public List<String> lines() {
    List<String> lines = new ArrayList<>();
    lines.addAll(
        sorted(
            "tenants",
            tenants.stream()
                .map(t ->
                    join(
                        t.id(),
                        t.name(),
                        t.timeZone(),
                        t.weekStart(),
                        t.roundingMinutes(),
                        t.createdAt()))
                .toList()));
    lines.addAll(
        sorted(
            "members",
            members.stream()
                .map(m ->
                    join(
                        m.id(),
                        m.tenantId(),
                        m.email(),
                        null,
                        m.displayName(),
                        m.role(),
                        m.approverId(),
                        true,
                        m.createdAt()))
                .toList()));
    lines.addAll(
        sorted(
            "projects",
            projects.stream()
                .map(p ->
                    join(p.id(), p.tenantId(), p.name(), p.leadId(), p.archived(), p.createdAt()))
                .toList()));
    lines.addAll(
        sorted(
            "project_members",
            assignments.stream()
                .map(a -> join(a.tenantId(), a.projectId(), a.memberId()))
                .toList()));
    lines.addAll(
        sorted(
            "timesheets",
            timesheets.stream()
                .map(t ->
                    join(
                        t.id(),
                        t.tenantId(),
                        t.memberId(),
                        t.weekStart(),
                        t.status(),
                        t.submittedAt(),
                        t.decidedBy(),
                        t.decidedAt(),
                        t.comment(),
                        t.createdAt()))
                .toList()));
    lines.addAll(
        sorted(
            "time_entries",
            entries.stream()
                .map(e ->
                    join(
                        e.id(),
                        e.tenantId(),
                        e.timesheetId(),
                        e.memberId(),
                        e.projectId(),
                        e.date(),
                        e.minutes(),
                        e.note(),
                        e.createdAt(),
                        e.createdAt()))
                .toList()));
    lines.addAll(
        sorted(
            "audit_log",
            audits.stream()
                .map(a ->
                    join(
                        a.tenantId(),
                        a.at(),
                        a.actorId(),
                        a.action(),
                        a.entityType(),
                        a.entityId(),
                        a.details()))
                .toList()));
    return lines;
  }

  /** The SHA-256 of {@link #lines()}, one line feed after each line, in hex. */
  public String checksum() {
    return checksum(lines());
  }

  public static String checksum(List<String> lines) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      for (String line : lines) {
        digest.update((line + "\n").getBytes(StandardCharsets.UTF_8));
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The table's name, then its lines sorted: the same order the database dump uses. */
  public static List<String> sorted(String table, List<String> rows) {
    List<String> result = new ArrayList<>();
    result.add("# " + table);
    rows.stream().sorted().forEach(result::add);
    return result;
  }

  /** Values joined by {@code |}; {@code null} is empty, an {@link Instant} is whole seconds. */
  static String join(Object... values) {
    StringBuilder line = new StringBuilder();
    for (int i = 0; i < values.length; i++) {
      if (i > 0) {
        line.append('|');
      }
      if (values[i] != null) {
        line.append(values[i]);
      }
    }
    return line.toString();
  }
}
