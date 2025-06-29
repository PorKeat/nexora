package com.nexora.versioning.repository;

import com.nexora.versioning.entity.EnvironmentVersion;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface EnvironmentVersionRepository extends JpaRepository<EnvironmentVersion, UUID> {

    Page<EnvironmentVersion> findByEnvironmentId(UUID environmentId, Pageable pageable);

    Optional<EnvironmentVersion> findByEnvironmentIdAndVersionNumber(UUID environmentId, long versionNumber);

    long countByEnvironmentId(UUID environmentId);
}
