package com.nexora.organization.repository;

import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.model.OrgRole;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationMemberRepository extends JpaRepository<OrganizationMember, UUID> {

    Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    List<OrganizationMember> findByUserIdOrderByCreatedAtAsc(UUID userId);

    List<OrganizationMember> findByOrganizationIdOrderByCreatedAtAsc(UUID organizationId);

    long countByOrganizationId(UUID organizationId);

    long countByOrganizationIdAndRole(UUID organizationId, OrgRole role);

    @Query("select m.userId from OrganizationMember m where m.organizationId = :organizationId and m.role in :roles")
    List<UUID> findUserIdsByOrganizationIdAndRoleIn(@Param("organizationId") UUID organizationId, @Param("roles") Collection<OrgRole> roles);

    @Query("select m.organizationId, m.role from OrganizationMember m where m.userId = :userId")
    List<Object[]> findMemberships(@Param("userId") UUID userId);
}
