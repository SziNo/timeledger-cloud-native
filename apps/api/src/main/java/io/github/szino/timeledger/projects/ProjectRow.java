package io.github.szino.timeledger.projects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

/** A project's row. Projects are never deleted: archiving keeps the history. */
@Entity
@Table(name = "projects")
public class ProjectRow {

  // A time-ordered id, like the database's default uuidv7(), made before the insert.
  @Id
  @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
  @Column(updatable = false)
  private UUID id;

  @Column(name = "tenant_id", updatable = false)
  private UUID tenantId;

  private String name;

  @Column(name = "lead_id")
  private @Nullable UUID leadId;

  private boolean archived;

  @Version private long version;

  protected ProjectRow() {}

  ProjectRow(UUID tenantId, String name, @Nullable UUID leadId) {
    this.tenantId = tenantId;
    this.name = name;
    this.leadId = leadId;
  }

  public UUID id() {
    return id;
  }

  public String name() {
    return name;
  }

  public @Nullable UUID leadId() {
    return leadId;
  }

  public boolean archived() {
    return archived;
  }

  public long version() {
    return version;
  }

  void change(String name, @Nullable UUID leadId, boolean archived) {
    this.name = name;
    this.leadId = leadId;
    this.archived = archived;
  }
}
