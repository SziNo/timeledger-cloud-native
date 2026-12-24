package io.github.szino.timeledger.entries;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The time entries; row-level security shows only the current tenant's. */
public interface TimeEntryRepository extends JpaRepository<TimeEntry, UUID> {

  /** A member's own entry: another member's id is "not found", like another tenant's. */
  Optional<TimeEntry> findByIdAndMemberId(UUID id, UUID memberId);
}
