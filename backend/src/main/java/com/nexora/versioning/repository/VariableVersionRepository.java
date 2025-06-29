package com.nexora.versioning.repository;

import com.nexora.versioning.entity.VariableVersion;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface VariableVersionRepository extends JpaRepository<VariableVersion, UUID> {

    List<VariableVersion> findByEnvironmentVersionIdOrderByKeyAscIdAsc(UUID environmentVersionId);

    List<VariableVersion> findByEnvironmentIdAndVariableIdOrderByCreatedAtDesc(UUID environmentId, UUID variableId, Pageable pageable);
}
