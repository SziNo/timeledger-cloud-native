package io.github.szino.timeledger.reports;

import io.github.szino.timeledger.security.Member;

/**
 * Whose time a caller may see in a report (A0 decision), in one place, for every report and export:
 *
 * <ul>
 *   <li>a member: their own;
 *   <li>a manager: their own, the projects they lead, and the people they approve;
 *   <li>an admin: everything in the tenant.
 * </ul>
 *
 * <p>The condition is SQL over the entry {@code e}, with {@code :me} as its only parameter. It is a
 * constant per role, never built from input.
 */
final class ReportScope {

  private ReportScope() {}

  static String condition(Member caller) {
    return switch (caller.role()) {
      case "admin" -> "true";
      case "manager" ->
          """
          (e.member_id = :me
           or e.project_id in (select id from projects where lead_id = :me)
           or e.member_id in (select id from members where approver_id = :me))\
          """;
      default -> "e.member_id = :me";
    };
  }
}
