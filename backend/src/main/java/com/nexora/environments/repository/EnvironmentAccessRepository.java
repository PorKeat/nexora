package com.nexora.environments.repository;

import com.nexora.environments.entity.EnvironmentAccess;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnvironmentAccessRepository extends JpaRepository<EnvironmentAccess, UUID> {

    Optional<EnvironmentAccess> findByEnvironmentIdAndUserId(UUID environmentId, UUID userId);

    List<EnvironmentAccess> findByEnvironmentIdOrderByCreatedAtAsc(UUID environmentId);

    List<EnvironmentAccess> findByEnvironmentIdInOrderByCreatedAtAsc(Collection<UUID> environmentIds);

    List<EnvironmentAccess> findByUserId(UUID userId);

    @Modifying
    @Query(value = "delete from environment_access ea using environments e where ea.environment_id = e.id and e.project_id = :projectId and ea.user_id = :userId", nativeQuery = true)
    int deleteByUserIdInProject(@Param("userId") UUID userId, @Param("projectId") UUID projectId);

    @Modifying
    @Query(value = "delete from environment_access ea using environments e, projects p where ea.environment_id = e.id and e.project_id = p.id and ea.user_id = :userId and p.organization_id = :organizationId", nativeQuery = true)
    int deleteByUserIdInOrganization(@Param("userId") UUID userId, @Param("organizationId") UUID organizationId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update EnvironmentAccess a set a.canRevealSecrets = false where a.environmentId = :environmentId and a.canRevealSecrets = true")
    int clearRevealFlags(@Param("environmentId") UUID environmentId);
}
