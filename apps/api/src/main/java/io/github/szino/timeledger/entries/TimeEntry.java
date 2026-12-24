package io.github.szino.timeledger.entries;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

/** One block of time a member logged on a project on a day. */
@Entity
@Table(name = "time_entries")
public class TimeEntry {

  @Id
  @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
  @Column(updatable = false)
  private UUID id;

  @Column(name = "tenant_id", updatable = false)
  private UUID tenantId;

  @Column(name = "timesheet_id", updatable = false)
  private UUID timesheetId;

  @Column(name = "member_id", updatable = false)
  private UUID memberId;

  @Column(name = "project_id")
  private UUID projectId;

  @Column(name = "entry_date")
  private LocalDate date;

  private short minutes;

  private String note;

  @Column(name = "updated_at")
  private Instant updatedAt;

  @Version private long version;

  protected TimeEntry() {}

  TimeEntry(
      UUID tenantId,
      UUID timesheetId,
      UUID memberId,
      UUID projectId,
      LocalDate date,
      int minutes,
      String note,
      Instant now) {
    this.tenantId = tenantId;
    this.timesheetId = timesheetId;
    this.memberId = memberId;
    this.projectId = projectId;
    this.date = date;
    this.minutes = (short) minutes;
    this.note = note;
    this.updatedAt = now;
  }

  public UUID id() {
    return id;
  }

  public UUID timesheetId() {
    return timesheetId;
  }

  public UUID memberId() {
    return memberId;
  }

  public UUID projectId() {
    return projectId;
  }

  public LocalDate date() {
    return date;
  }

  public int minutes() {
    return minutes;
  }

  public String note() {
    return note;
  }

  public long version() {
    return version;
  }

  void change(UUID projectId, LocalDate date, int minutes, String note, Instant now) {
    this.projectId = projectId;
    this.date = date;
    this.minutes = (short) minutes;
    this.note = note;
    this.updatedAt = now;
  }
}
