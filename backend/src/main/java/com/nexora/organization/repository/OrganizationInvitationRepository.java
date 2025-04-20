package com.nexora.organization.repository;

import com.nexora.organization.entity.OrganizationInvitation;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationInvitationRepository extends JpaRepository<OrganizationInvitation, UUID> {

    Optional<OrganizationInvitation> findByTokenHash(String tokenHash);

    Optional<OrganizationInvitation> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<OrganizationInvitation> findByOrganizationIdAndAcceptedAtIsNullOrderByCreatedAtDesc(UUID organizationId);

    boolean existsByOrganizationIdAndEmailAndAcceptedAtIsNull(UUID organizationId, String email);

    Optional<OrganizationInvitation> findByOrganizationIdAndEmailAndAcceptedAtIsNull(UUID organizationId, String email);
}
