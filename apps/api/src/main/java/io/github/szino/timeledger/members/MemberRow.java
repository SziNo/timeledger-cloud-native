package io.github.szino.timeledger.members;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A member's row, for the admin pages. Members are never deleted: deactivating keeps the history.
 * The e-mail address and {@code sub} are not editable here (they link the member to a person).
 */
@Entity
@Table(name = "members")
public class MemberRow {

  @Id
  @Column(updatable = false)
  private UUID id;

  @Column(name = "tenant_id", updatable = false)
  private UUID tenantId;

  @Column(updatable = false)
  private String email;

  @Column(name = "display_name")
  private String displayName;

  private String role;

  @Column(name = "approver_id")
  private @Nullable UUID approverId;

  private boolean active;

  @Version private long version;

  protected MemberRow() {}

  public UUID id() {
    return id;
  }

  public String email() {
    return email;
  }

  public String displayName() {
    return displayName;
  }

  public String role() {
    return role;
  }

  public @Nullable UUID approverId() {
    return approverId;
  }

  public boolean active() {
    return active;
  }

  public long version() {
    return version;
  }

  /** May approve weeks and lead projects: an active admin or manager. */
  public boolean canApprove() {
    return active && !role.equals("member");
  }

  void change(String displayName, String role, @Nullable UUID approverId, boolean active) {
    this.displayName = displayName;
    this.role = role;
    this.approverId = approverId;
    this.active = active;
  }

  void clearApprover() {
    this.approverId = null;
  }
}
