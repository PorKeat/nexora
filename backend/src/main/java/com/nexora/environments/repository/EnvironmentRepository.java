package com.nexora.environments.repository;

import com.nexora.environments.entity.Environment;

import com.nexora.projects.repository.ProjectEnvironmentAggregate;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnvironmentRepository extends JpaRepository<Environment, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Environment e where e.id = :id")
    Optional<Environment> findByIdForUpdate(@Param("id") UUID id);

    List<Environment> findByProjectIdOrderByPositionAscNameAsc(UUID projectId);

    List<Environment> findByProjectIdInOrderByProjectIdAscPositionAsc(Collection<UUID> projectIds);

    List<Environment> findByProjectIdIn(Collection<UUID> projectIds);

    Optional<Environment> findByIdAndProjectId(UUID id, UUID projectId);

    boolean existsByProjectIdAndSlug(UUID projectId, String slug);

    @Query("select coalesce(max(e.position), -1) from Environment e where e.projectId = :projectId")
    int maxPosition(@Param("projectId") UUID projectId);

    long countByProjectId(UUID projectId);

    @Query("select e.projectId as projectId, count(e.id) as environmentCount, coalesce(sum(e.version), 0) as versionSum from Environment e where e.projectId in :projectIds group by e.projectId")
    List<ProjectEnvironmentAggregate> aggregateByProjectIds(@Param("projectIds") Collection<UUID> projectIds);
}
