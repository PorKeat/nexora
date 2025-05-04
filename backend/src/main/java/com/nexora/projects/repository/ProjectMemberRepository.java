package com.nexora.projects.repository;

import com.nexora.projects.entity.ProjectMember;
import com.nexora.projects.model.ProjectRole;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectMemberRepository extends JpaRepository<ProjectMember, UUID> {

    Optional<ProjectMember> findByProjectIdAndUserId(UUID projectId, UUID userId);

    List<ProjectMember> findByProjectIdOrderByCreatedAtAsc(UUID projectId);

    List<ProjectMember> findByUserId(UUID userId);

    @Query("select pm.projectId from ProjectMember pm where pm.userId = :userId")
    List<UUID> findProjectIdsByUserId(@Param("userId") UUID userId);

    @Query("select pm.projectId as projectId, count(pm.id) as memberCount from ProjectMember pm where pm.projectId in :projectIds group by pm.projectId")
    List<ProjectMemberCount> countByProjectIds(@Param("projectIds") Collection<UUID> projectIds);

    @Query("select pm.userId from ProjectMember pm where pm.projectId = :projectId")
    List<UUID> findUserIdsByProjectId(@Param("projectId") UUID projectId);

    @Query("select pm.userId from ProjectMember pm where pm.projectId = :projectId and pm.role = :role")
    List<UUID> findUserIdsByProjectIdAndRole(@Param("projectId") UUID projectId, @Param("role") ProjectRole role);

    @Query("select pm.userId from ProjectMember pm where pm.projectId = :projectId and pm.role = com.nexora.projects.model.ProjectRole.ADMIN")
    List<UUID> findProjectAdminIds(@Param("projectId") UUID projectId);

    @Modifying
    @Query(value = "delete from project_members pm using projects p where pm.project_id = p.id and pm.user_id = :userId and p.organization_id = :organizationId", nativeQuery = true)
    int deleteByUserIdInOrganization(@Param("userId") UUID userId, @Param("organizationId") UUID organizationId);

    long countByProjectId(UUID projectId);

    long countByUserId(UUID userId);
}
