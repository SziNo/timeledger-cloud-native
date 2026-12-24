package io.github.szino.timeledger.demo;

import io.github.szino.timeledger.demo.DemoData.Assignment;
import io.github.szino.timeledger.demo.DemoData.Audit;
import io.github.szino.timeledger.demo.DemoData.Entry;
import io.github.szino.timeledger.demo.DemoData.Member;
import io.github.szino.timeledger.demo.DemoData.Project;
import io.github.szino.timeledger.demo.DemoData.Tenant;
import io.github.szino.timeledger.demo.DemoData.Timesheet;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the demo data: three invented companies and one quarter (13 weeks) of their time.
 *
 * <p>Deterministic: the same seed and the same anchor week give the same {@link DemoData}, byte for
 * byte. One {@link Random} is used in a fixed order; every loop runs over a list (never over a hash
 * set's order); and every timestamp is computed from the anchor week, never from the clock.
 */
public final class DemoGenerator {

  /** The seed of the demo data. Changing it changes every id and every number. */
  public static final long SEED = 20_261_224L;

  /** 13 weeks: one quarter, the anchor week (the current one) included. */
  public static final int WEEKS = 13;

  static final ZoneId ZONE = ZoneId.of("Europe/Budapest");

  /** The demo companies (invented names, checked to resemble no known brand). */
  record CompanySpec(
      String name,
      String domain,
      int admins,
      int managers,
      int members,
      int projects,
      int rounding) {
    int people() {
      return admins + managers + members;
    }
  }

  static final List<CompanySpec> COMPANIES =
      List.of(
          new CompanySpec("Lindqvale Ltd", "lindqvale.example.com", 2, 1, 5, 4, 15),
          new CompanySpec("Brackenmoor Consulting Ltd", "brackenmoor.example.com", 2, 4, 19, 8, 5),
          new CompanySpec("Quorrel Engineering Ltd", "quorrel.example.com", 3, 8, 49, 14, 6));

  // Invented people: common first names with made-up family names.
  private static final List<String> FIRST_NAMES =
      List.of(
          "Ada", "Bence", "Clara", "Dani", "Edit", "Felix", "Greta", "Hugo", "Ilona", "Jonas",
          "Kata", "Levente", "Mira", "Nora", "Oliver", "Petra", "Quinn", "Rita", "Samu", "Tilda",
          "Udo", "Vera", "Wim", "Xenia", "Yara", "Zoltan", "Anna", "Bruno", "Cili", "David");
  private static final List<String> FAMILY_NAMES =
      List.of(
          "Ashcombe",
          "Bramwick",
          "Carrowby",
          "Dellmont",
          "Elverly",
          "Fennick",
          "Gorrowan",
          "Hallistow",
          "Iverdeen",
          "Jessamy",
          "Kettleby",
          "Lornewood",
          "Marchetty",
          "Nettlecombe",
          "Orrinsby",
          "Pellworth",
          "Quillane",
          "Rushmere",
          "Stellacott",
          "Thornaby",
          "Umberlee",
          "Vantrell",
          "Wexcombe",
          "Yarrowdale");
  private static final List<String> PROJECT_NAMES =
      List.of(
          "Website relaunch",
          "Mobile app",
          "Data warehouse",
          "Customer portal",
          "Billing system",
          "Internal tools",
          "Security audit",
          "Cloud migration",
          "Support",
          "Onboarding flow",
          "Reporting",
          "Partner API",
          "Search",
          "Design system",
          "Training",
          "Research");
  private static final List<String> NOTES =
      List.of(
          "",
          "",
          "",
          "Code review",
          "Planning",
          "Client call",
          "Bug fixing",
          "Testing",
          "Documentation",
          "Design discussion",
          "Deployment",
          "Pairing session");
  private static final List<String> REJECTIONS =
      List.of(
          "Please split Tuesday's hours between the two projects.",
          "Friday looks too long, please check it.",
          "The support hours belong to the Support project.",
          "Please add a note to the longest entry.");

  private final Random random;
  private final LocalDate anchor;

  private final List<Tenant> tenants = new ArrayList<>();
  private final List<Member> members = new ArrayList<>();
  private final List<Project> projects = new ArrayList<>();
  private final List<Assignment> assignments = new ArrayList<>();
  private final List<Timesheet> timesheets = new ArrayList<>();
  private final List<Entry> entries = new ArrayList<>();
  private final List<Audit> audits = new ArrayList<>();
  // The weeks run after every company's people and projects exist (see build()).
  private final List<Runnable> weeksToWrite = new ArrayList<>();

  private DemoGenerator(long seed, LocalDate anchor) {
    if (anchor.getDayOfWeek() != DayOfWeek.MONDAY) {
      throw new IllegalArgumentException("The anchor week must start on a Monday: " + anchor);
    }
    this.random = new Random(seed);
    this.anchor = anchor;
  }

  /** The demo data around {@code anchor}, the Monday of the current week. */
  public static DemoData generate(long seed, LocalDate anchor) {
    return new DemoGenerator(seed, anchor).build();
  }

  /** The ids of the demo tenants: they depend only on the seed, not on the anchor week. */
  public static List<UUID> tenantIds(long seed) {
    Random random = new Random(seed);
    return COMPANIES.stream().map(company -> uuid(random)).toList();
  }

  private DemoData build() {
    List<UUID> tenantIds = new ArrayList<>();
    for (int i = 0; i < COMPANIES.size(); i++) {
      tenantIds.add(uuid(random));
    }
    for (int i = 0; i < COMPANIES.size(); i++) {
      company(tenantIds.get(i), COMPANIES.get(i));
    }
    // Only now the weeks: how many random numbers they use depends on the anchor (holidays,
    // leave), so the people, projects and assignments above never depend on it. The Keycloak
    // realm of the demo users relies on that.
    weeksToWrite.forEach(Runnable::run);
    return new DemoData(
        List.copyOf(tenants),
        List.copyOf(members),
        List.copyOf(projects),
        List.copyOf(assignments),
        List.copyOf(timesheets),
        List.copyOf(entries),
        List.copyOf(audits));
  }

  private LocalDate firstWeek() {
    return anchor.minusWeeks(WEEKS - 1L);
  }

  private void company(UUID tenantId, CompanySpec spec) {
    Instant founded = at(firstWeek().minusDays(14), LocalTime.of(9, 0));
    tenants.add(new Tenant(tenantId, spec.name(), ZONE.getId(), 1, spec.rounding(), founded));
    audits.add(
        audit(tenantId, founded, null, "tenant.created", "tenant", tenantId, "name", spec.name()));

    // People: admins first, then managers, then members.
    List<Member> admins = new ArrayList<>();
    List<Member> managers = new ArrayList<>();
    List<Member> staff = new ArrayList<>();
    Set<String> emails = new HashSet<>();
    Instant joined = at(firstWeek().minusDays(10), LocalTime.of(10, 0));
    for (int i = 0; i < spec.people(); i++) {
      String role =
          i < spec.admins() ? "admin" : i < spec.admins() + spec.managers() ? "manager" : "member";
      String first = FIRST_NAMES.get(random.nextInt(FIRST_NAMES.size()));
      String family = FAMILY_NAMES.get(random.nextInt(FAMILY_NAMES.size()));
      String local = (first + "." + family).toLowerCase(Locale.ROOT);
      String email = local + "@" + spec.domain();
      for (int n = 2; !emails.add(email); n++) {
        email = local + n + "@" + spec.domain();
      }
      Member member =
          new Member(uuid(random), tenantId, email, first + " " + family, role, null, joined);
      switch (role) {
        case "admin" -> admins.add(member);
        case "manager" -> managers.add(member);
        default -> staff.add(member);
      }
    }
    // Approvers: a member's is a manager, a manager's an admin, an admin's another admin.
    // Every tenant has at least two admins, so nobody approves their own week.
    List<Member> people = new ArrayList<>();
    for (int i = 0; i < admins.size(); i++) {
      people.add(withApprover(admins.get(i), admins.get((i + 1) % admins.size())));
    }
    for (int i = 0; i < managers.size(); i++) {
      people.add(withApprover(managers.get(i), admins.get(i % admins.size())));
    }
    for (int i = 0; i < staff.size(); i++) {
      people.add(withApprover(staff.get(i), managers.get(i % managers.size())));
    }
    members.addAll(people);
    for (Member member : people) {
      audits.add(
          audit(
              tenantId,
              joined,
              null,
              "member.added",
              "member",
              member.id(),
              "role",
              member.role()));
    }

    // Projects, led by managers in turn; the last one is archived halfway through the quarter.
    List<Project> tenantProjects = new ArrayList<>();
    Member firstAdmin = people.getFirst();
    for (int i = 0; i < spec.projects(); i++) {
      Member lead = managers.get(i % managers.size());
      boolean archived = i == spec.projects() - 1;
      Project project =
          new Project(uuid(random), tenantId, PROJECT_NAMES.get(i), lead.id(), archived, joined);
      tenantProjects.add(project);
      audits.add(
          audit(
              tenantId,
              joined,
              firstAdmin.id(),
              "project.created",
              "project",
              project.id(),
              "name",
              project.name()));
    }
    projects.addAll(tenantProjects);

    // Each person works on one to three projects; the archived project always has people.
    for (Member member : people) {
      List<Project> mine = new ArrayList<>();
      int count = 1 + random.nextInt(3);
      while (mine.size() < count) {
        Project project = tenantProjects.get(random.nextInt(tenantProjects.size()));
        if (!mine.contains(project)) {
          mine.add(project);
        }
      }
      if (random.nextInt(4) == 0 && !mine.contains(tenantProjects.getLast())) {
        mine.add(tenantProjects.getLast());
      }
      for (Project project : mine) {
        assignments.add(new Assignment(tenantId, project.id(), member.id()));
      }
      weeksToWrite.add(() -> weeks(spec, member, mine, people));
    }
  }

  private void weeks(CompanySpec spec, Member member, List<Project> mine, List<Member> people) {
    // A few days of leave in the quarter.
    Set<LocalDate> leave = new HashSet<>();
    int leaveDays = 3 + random.nextInt(4);
    for (int i = 0; i < leaveDays; i++) {
      leave.add(firstWeek().plusDays(random.nextInt(WEEKS * 7)));
    }
    Member approver =
        people.stream().filter(p -> p.id().equals(member.approverId())).findFirst().orElseThrow();
    LocalDate halfway = firstWeek().plusWeeks(WEEKS / 2);

    for (int week = 0; week < WEEKS; week++) {
      LocalDate monday = firstWeek().plusWeeks(week);
      boolean current = monday.equals(anchor);
      boolean last = monday.equals(anchor.minusWeeks(1));
      boolean overtime = random.nextInt(100) < 8;
      int outcome = random.nextInt(100);

      UUID timesheetId = uuid(random);
      List<Entry> weekEntries = new ArrayList<>();
      // The current week: Monday to Wednesday only, as if it were Wednesday evening.
      int days = current ? 3 : 5;
      for (int d = 0; d < days; d++) {
        LocalDate date = monday.plusDays(d);
        if (HungarianHolidays.isHoliday(date) || leave.contains(date)) {
          continue;
        }
        List<Project> open =
            mine.stream().filter(p -> !p.archived() || date.isBefore(halfway)).toList();
        if (open.isEmpty()) {
          continue;
        }
        int hours = overtime ? 570 + random.nextInt(61) : 450 + random.nextInt(61);
        int parts = Math.min(open.size(), 2 + random.nextInt(2));
        int remaining = hours;
        for (int p = 0; p < parts && remaining >= spec.rounding(); p++) {
          // The last part takes the rest; the others about an equal share, give or take 15 minutes.
          int share =
              p == parts - 1 ? remaining : remaining / (parts - p) + random.nextInt(31) - 15;
          int minutes = Math.max(spec.rounding(), round(share, spec.rounding()));
          remaining -= minutes;
          String note = NOTES.get(random.nextInt(NOTES.size()));
          Instant created = at(date, LocalTime.of(17, 0).plusMinutes(p * 3L + random.nextInt(50)));
          weekEntries.add(
              new Entry(
                  uuid(random),
                  member.tenantId(),
                  timesheetId,
                  member.id(),
                  open.get(p).id(),
                  date,
                  minutes,
                  note,
                  created));
        }
      }
      if (weekEntries.isEmpty()) {
        continue;
      }
      entries.addAll(weekEntries);
      timesheet(member, approver, monday, timesheetId, current, last, outcome);
    }
  }

  private void timesheet(
      Member member,
      Member approver,
      LocalDate monday,
      UUID id,
      boolean current,
      boolean last,
      int outcome) {
    UUID tenantId = member.tenantId();
    Instant created = at(monday, LocalTime.of(8, 30));
    if (current) {
      timesheets.add(
          new Timesheet(
              id, tenantId, member.id(), monday, "draft", null, null, null, null, created));
      return;
    }
    Instant submitted = at(monday.plusDays(4), LocalTime.of(16, random.nextInt(60)));
    audits.add(submitted(tenantId, submitted, member.id(), id));
    if (last) {
      timesheets.add(
          new Timesheet(
              id,
              tenantId,
              member.id(),
              monday,
              "submitted",
              submitted,
              null,
              null,
              null,
              created));
      return;
    }
    Instant decided = at(monday.plusDays(7), LocalTime.of(10, random.nextInt(60)));
    boolean recent = !monday.isBefore(anchor.minusWeeks(3));
    if (recent && outcome < 4) {
      // Rejected and still open: the member has not fixed it yet.
      String comment = REJECTIONS.get(random.nextInt(REJECTIONS.size()));
      audits.add(decision(tenantId, decided, approver.id(), id, "timesheet.rejected", "rejected"));
      timesheets.add(
          new Timesheet(
              id,
              tenantId,
              member.id(),
              monday,
              "rejected",
              submitted,
              approver.id(),
              decided,
              comment,
              created));
      return;
    }
    if (outcome < 10) {
      // Rejected, fixed and submitted again the same day, then approved the next morning.
      audits.add(decision(tenantId, decided, approver.id(), id, "timesheet.rejected", "rejected"));
      submitted = at(monday.plusDays(7), LocalTime.of(15, random.nextInt(60)));
      audits.add(submitted(tenantId, submitted, member.id(), id));
      decided = at(monday.plusDays(8), LocalTime.of(10, random.nextInt(60)));
    }
    audits.add(decision(tenantId, decided, approver.id(), id, "timesheet.approved", "approved"));
    timesheets.add(
        new Timesheet(
            id,
            tenantId,
            member.id(),
            monday,
            "approved",
            submitted,
            approver.id(),
            decided,
            null,
            created));
  }

  private static Audit submitted(UUID tenantId, Instant at, UUID memberId, UUID timesheetId) {
    return audit(
        tenantId,
        at,
        memberId,
        "timesheet.submitted",
        "timesheet",
        timesheetId,
        "status",
        "submitted");
  }

  private static Audit decision(
      UUID tenantId, Instant at, UUID approverId, UUID timesheetId, String action, String status) {
    return audit(tenantId, at, approverId, action, "timesheet", timesheetId, "status", status);
  }

  /** {@code details} as PostgreSQL prints a {@code jsonb} with one text value. */
  private static Audit audit(
      UUID tenantId,
      Instant at,
      UUID actorId,
      String action,
      String entityType,
      UUID entityId,
      String key,
      String value) {
    String details = "{\"" + key + "\": \"" + value.replace("\"", "\\\"") + "\"}";
    return new Audit(tenantId, at, actorId, action, entityType, entityId, details);
  }

  private static Member withApprover(Member member, Member approver) {
    return new Member(
        member.id(),
        member.tenantId(),
        member.email(),
        member.displayName(),
        member.role(),
        approver.id(),
        member.createdAt());
  }

  private static int round(int minutes, int unit) {
    return Math.round((float) minutes / unit) * unit;
  }

  private static Instant at(LocalDate date, LocalTime time) {
    return date.atTime(time).atZone(ZONE).toInstant().truncatedTo(ChronoUnit.SECONDS);
  }

  /** A version 4 UUID made from the seeded random numbers. */
  private static UUID uuid(Random random) {
    long high = (random.nextLong() & 0xffff_ffff_ffff_0fffL) | 0x0000_0000_0000_4000L;
    long low = (random.nextLong() & 0x3fff_ffff_ffff_ffffL) | 0x8000_0000_0000_0000L;
    return new UUID(high, low);
  }
}
