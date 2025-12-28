package com.nexora.integrations.repository;

import com.nexora.integrations.entity.Webhook;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookRepository extends JpaRepository<Webhook, UUID> {

    List<Webhook> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

    List<Webhook> findByOrganizationIdAndEnabledTrue(UUID organizationId);

    Optional<Webhook> findByIdAndOrganizationId(UUID id, UUID organizationId);

    long countByOrganizationId(UUID organizationId);
}
