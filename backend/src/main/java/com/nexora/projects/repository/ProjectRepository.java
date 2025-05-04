package com.nexora.projects.repository;

import com.nexora.projects.entity.Project;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectRepository extends JpaRepository<Project, UUID> {

    boolean existsByOrganizationIdAndSlug(UUID organizationId, String slug);

    List<Project> findByOrganizationIdOrderByUpdatedAtDesc(UUID organizationId);

    Page<Project> findByOrganizationId(UUID organizationId, Pageable pageable);

    Page<Project> findByOrganizationIdAndStatus(UUID organizationId, String status, Pageable pageable);

    Page<Project> findByOrganizationIdAndIdIn(UUID organizationId, Collection<UUID> ids, Pageable pageable);

    Page<Project> findByOrganizationIdAndIdInAndStatus(UUID organizationId, Collection<UUID> ids, String status, Pageable pageable);

    List<Project> findByOrganizationIdAndIdIn(UUID organizationId, Collection<UUID> ids);

    Optional<Project> findByIdAndOrganizationId(UUID id, UUID organizationId);

    long countByOrganizationId(UUID organizationId);
}
