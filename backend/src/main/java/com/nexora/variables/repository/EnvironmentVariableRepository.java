package com.nexora.variables.repository;

import com.nexora.variables.entity.EnvironmentVariable;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnvironmentVariableRepository extends JpaRepository<EnvironmentVariable, UUID>, JpaSpecificationExecutor<EnvironmentVariable> {

    List<EnvironmentVariable> findByEnvironmentIdOrderByKeyAsc(UUID environmentId);

    Optional<EnvironmentVariable> findByIdAndEnvironmentId(UUID id, UUID environmentId);

    Optional<EnvironmentVariable> findByEnvironmentIdAndKey(UUID environmentId, String key);

    boolean existsByEnvironmentIdAndKey(UUID environmentId, String key);

    long countByEnvironmentId(UUID environmentId);

    long countByEnvironmentIdAndSecretTrue(UUID environmentId);

    @Query("select v.environmentId as environmentId, count(v.id) as variableCount, coalesce(sum(case when v.secret = true then 1 else 0 end), 0) as secretCount from EnvironmentVariable v where v.environmentId in :environmentIds group by v.environmentId")
    List<EnvironmentVariableAggregate> aggregateByEnvironmentIds(@Param("environmentIds") Collection<UUID> environmentIds);

    @Query("select e.projectId as projectId, count(v.id) as variableCount, coalesce(sum(case when v.secret = true then 1 else 0 end), 0) as secretCount from EnvironmentVariable v, Environment e where v.environmentId = e.id and e.projectId in :projectIds group by e.projectId")
    List<ProjectVariableAggregate> aggregateByProjectIds(@Param("projectIds") Collection<UUID> projectIds);

    @Query("select v from EnvironmentVariable v, Environment e, Project p where v.environmentId = e.id and e.projectId = p.id and p.organizationId = :organizationId and v.secret = true")
    List<EnvironmentVariable> findSecretVariablesByOrganization(@Param("organizationId") UUID organizationId);

    @Query("select count(v) from EnvironmentVariable v, Environment e, Project p where v.environmentId = e.id and e.projectId = p.id and p.organizationId = :organizationId and v.secret = true")
    long countSecretsByOrganization(@Param("organizationId") UUID organizationId);
}
