package io.github.szino.timeledger.projects;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** The projects table; row-level security shows only the current tenant's projects. */
public interface ProjectRepository extends JpaRepository<ProjectRow, UUID> {

  List<ProjectRow> findAllByOrderByArchivedAscNameAsc();

  @Query(
      value =
          """
          select p.* from projects p
           where p.lead_id = :member
              or exists (select 1 from project_members pm
                          where pm.project_id = p.id and pm.member_id = :member)
           order by p.archived, lower(p.name)\
          """,
      nativeQuery = true)
  List<ProjectRow> findVisibleTo(UUID member);

  @Query(
      value =
          "select exists (select 1 from projects where lower(name) = lower(:name) and id <> :id)",
      nativeQuery = true)
  boolean nameTaken(String name, UUID id);
}
