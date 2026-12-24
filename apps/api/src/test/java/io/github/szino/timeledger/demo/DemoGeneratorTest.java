package io.github.szino.timeledger.demo;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.summingInt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.szino.timeledger.demo.DemoData.Assignment;
import io.github.szino.timeledger.demo.DemoData.Entry;
import io.github.szino.timeledger.demo.DemoData.Member;
import io.github.szino.timeledger.demo.DemoData.Project;
import io.github.szino.timeledger.demo.DemoData.Tenant;
import io.github.szino.timeledger.demo.DemoData.Timesheet;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class DemoGeneratorTest {

  /** A Monday: Christmas week of 2026, so the current week has holidays in it. */
  static final LocalDate ANCHOR = LocalDate.of(2026, 12, 21);

  /**
   * The checksum of the demo data for {@link #ANCHOR}. A change to the generator changes it: update
   * it on purpose, and say so in the pull request.
   */
  static final String CHECKSUM = "f89478c56418ba4d6a85f85974f627be3767166f8aa6d6438fc1703335c9209f";

  static final DemoData DATA = DemoGenerator.generate(DemoGenerator.SEED, ANCHOR);

  @Test
  void theSameSeedAndAnchorGiveTheSameDataByteForByte() {
    DemoData again = DemoGenerator.generate(DemoGenerator.SEED, ANCHOR);
    assertThat(again.lines()).isEqualTo(DATA.lines());
    assertThat(DATA.checksum()).isEqualTo(CHECKSUM);
  }

  @Test
  void anotherAnchorGivesOtherDataButTheSameTenants() {
    DemoData later = DemoGenerator.generate(DemoGenerator.SEED, ANCHOR.plusWeeks(1));
    assertThat(later.checksum()).isNotEqualTo(DATA.checksum());
    assertThat(later.tenants().stream().map(Tenant::id).toList())
        .isEqualTo(DATA.tenants().stream().map(Tenant::id).toList())
        .isEqualTo(DemoGenerator.tenantIds(DemoGenerator.SEED));
  }

  @Test
  void thePeopleAndProjectsDoNotDependOnTheAnchor() {
    // The Keycloak realm's users are generated once and must match every seed-demo run.
    DemoData other = DemoGenerator.generate(DemoGenerator.SEED, LocalDate.of(2027, 4, 5));
    assertThat(
            other.members().stream().map(m -> m.id() + " " + m.email() + " " + m.role()).toList())
        .isEqualTo(
            DATA.members().stream().map(m -> m.id() + " " + m.email() + " " + m.role()).toList());
    assertThat(other.projects().stream().map(Project::id).toList())
        .isEqualTo(DATA.projects().stream().map(Project::id).toList());
    assertThat(other.assignments()).isEqualTo(DATA.assignments());
  }

  @Test
  void theAnchorMustBeAMonday() {
    assertThatThrownBy(() -> DemoGenerator.generate(DemoGenerator.SEED, ANCHOR.plusDays(1)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Monday");
  }

  @Test
  void threeCompaniesWithTheAgreedSizesAndRoles() {
    assertThat(DATA.tenants())
        .extracting(Tenant::name, Tenant::roundingMinutes)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("Lindqvale Ltd", 15),
            org.assertj.core.groups.Tuple.tuple("Brackenmoor Consulting Ltd", 5),
            org.assertj.core.groups.Tuple.tuple("Quorrel Engineering Ltd", 6));
    assertThat(roles(0)).isEqualTo(Map.of("admin", 2L, "manager", 1L, "member", 5L));
    assertThat(roles(1)).isEqualTo(Map.of("admin", 2L, "manager", 4L, "member", 19L));
    assertThat(roles(2)).isEqualTo(Map.of("admin", 3L, "manager", 8L, "member", 49L));
  }

  @Test
  void everyoneHasAnApproverWhoMayApproveAndIsNotThemselves() {
    Map<UUID, Member> byId = index(DATA.members(), Member::id);
    for (Member member : DATA.members()) {
      Member approver = byId.get(member.approverId());
      assertThat(approver).as(member.email()).isNotNull();
      assertThat(approver.id()).isNotEqualTo(member.id());
      assertThat(approver.tenantId()).isEqualTo(member.tenantId());
      assertThat(approver.role()).isIn("admin", "manager");
    }
  }

  @Test
  void eMailsAreLowerCaseAndUniquePerTenant() {
    Set<String> seen = new HashSet<>();
    for (Member member : DATA.members()) {
      assertThat(member.email()).isLowerCase().endsWith(".example.com");
      assertThat(seen.add(member.tenantId() + member.email())).as(member.email()).isTrue();
    }
  }

  @Test
  void entriesFollowTheTimeEntryRules() {
    Map<UUID, Tenant> tenants = index(DATA.tenants(), Tenant::id);
    Map<UUID, Timesheet> timesheets = index(DATA.timesheets(), Timesheet::id);
    Map<UUID, Project> projects = index(DATA.projects(), Project::id);
    Set<Assignment> assignments = Set.copyOf(DATA.assignments());
    LocalDate halfway =
        ANCHOR.minusWeeks(DemoGenerator.WEEKS - 1L).plusWeeks(DemoGenerator.WEEKS / 2);
    for (Entry entry : DATA.entries()) {
      int rounding = tenants.get(entry.tenantId()).roundingMinutes();
      assertThat(entry.minutes()).isBetween(1, 1440);
      assertThat(entry.minutes() % rounding).as("rounded to %d", rounding).isZero();
      assertThat(entry.note().length()).isLessThanOrEqualTo(500);
      assertThat(entry.date().getDayOfWeek()).isNotIn(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
      assertThat(HungarianHolidays.isHoliday(entry.date())).as(entry.date().toString()).isFalse();
      Timesheet timesheet = timesheets.get(entry.timesheetId());
      assertThat(timesheet.memberId()).isEqualTo(entry.memberId());
      assertThat(entry.date()).isBetween(timesheet.weekStart(), timesheet.weekStart().plusDays(6));
      assertThat(assignments)
          .contains(new Assignment(entry.tenantId(), entry.projectId(), entry.memberId()));
      if (projects.get(entry.projectId()).archived()) {
        assertThat(entry.date()).isBefore(halfway);
      }
    }
    // At most 24 hours a day per person; in this data, at most 11.
    Map<String, Integer> perDay =
        DATA.entries().stream()
            .collect(groupingBy(e -> e.memberId() + " " + e.date(), summingInt(Entry::minutes)));
    assertThat(perDay.values()).allSatisfy(total -> assertThat(total).isBetween(1, 660));
    assertThat(DATA.entries().size()).isBetween(9_000, 15_000);
  }

  @Test
  void theWeeksHaveTheAgreedStates() {
    Map<String, Long> current = statuses(ANCHOR);
    assertThat(current.keySet()).containsExactly("draft");
    assertThat(statuses(ANCHOR.minusWeeks(1)).keySet()).containsExactly("submitted");
    Map<String, Long> older =
        DATA.timesheets().stream()
            .filter(t -> t.weekStart().isBefore(ANCHOR.minusWeeks(1)))
            .collect(groupingBy(Timesheet::status, Collectors.counting()));
    assertThat(older.keySet()).containsExactlyInAnyOrder("approved", "rejected");
    assertThat(older.get("approved")).isGreaterThan(20 * older.get("rejected"));
    // Rejected weeks that are still open are recent, and have a comment and a decider.
    DATA.timesheets().stream()
        .filter(t -> t.status().equals("rejected"))
        .forEach(t -> {
          assertThat(t.weekStart()).isAfterOrEqualTo(ANCHOR.minusWeeks(3));
          assertThat(t.comment()).isNotBlank();
          assertThat(t.decidedBy()).isNotEqualTo(t.memberId());
        });
    // Some weeks were rejected, fixed and approved: more rejections in the audit than open ones.
    long rejections =
        DATA.audits().stream().filter(a -> a.action().equals("timesheet.rejected")).count();
    assertThat(rejections).isGreaterThan(older.get("rejected"));
  }

  @Test
  void everyDecisionHasItsAuditRows() {
    for (Timesheet t : DATA.timesheets()) {
      long submitted = count("timesheet.submitted", t.id());
      long approved = count("timesheet.approved", t.id());
      switch (t.status()) {
        case "draft" -> assertThat(submitted + approved).isZero();
        case "submitted" -> assertThat(submitted).isEqualTo(1);
        case "approved" -> {
          assertThat(approved).isEqualTo(1);
          assertThat(submitted).isEqualTo(1 + count("timesheet.rejected", t.id()));
        }
        default -> assertThat(count("timesheet.rejected", t.id())).isEqualTo(1);
      }
    }
  }

  private static long count(String action, UUID timesheet) {
    return DATA.audits().stream()
        .filter(a -> a.action().equals(action) && timesheet.equals(a.entityId()))
        .count();
  }

  private static Map<String, Long> statuses(LocalDate week) {
    return DATA.timesheets().stream()
        .filter(t -> t.weekStart().equals(week))
        .collect(groupingBy(Timesheet::status, Collectors.counting()));
  }

  private static Map<String, Long> roles(int tenant) {
    UUID id = DATA.tenants().get(tenant).id();
    return DATA.members().stream()
        .filter(m -> m.tenantId().equals(id))
        .collect(groupingBy(Member::role, Collectors.counting()));
  }

  private static <T> Map<UUID, T> index(List<T> rows, Function<T, UUID> id) {
    return rows.stream().collect(Collectors.toMap(id, Function.identity()));
  }
}
