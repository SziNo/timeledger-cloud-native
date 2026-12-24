package io.github.szino.timeledger.members;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The members table; row-level security shows only the current tenant's members. */
public interface MemberRepository extends JpaRepository<MemberRow, UUID> {

  List<MemberRow> findAllByOrderByDisplayNameAscEmailAsc();

  List<MemberRow> findByApproverId(UUID approverId);

  long countByRoleAndActiveTrue(String role);
}
