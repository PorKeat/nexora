package com.nexora.secrets.repository;

import com.nexora.secrets.entity.DataEncryptionKey;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DataEncryptionKeyRepository extends JpaRepository<DataEncryptionKey, UUID> {

    Optional<DataEncryptionKey> findByOrganizationIdAndStatus(UUID organizationId, String status);

    List<DataEncryptionKey> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

    long countByOrganizationIdAndStatus(UUID organizationId, String status);
}
