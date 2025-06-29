package com.nexora.versioning.repository;

import com.nexora.versioning.entity.EnvironmentVersion;
import com.nexora.versioning.entity.EnvironmentVersionVariable;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface EnvironmentVersionVariableRepository extends JpaRepository<EnvironmentVersionVariable, UUID> {

    List<EnvironmentVersionVariable> findByEnvironmentVersionIdOrderByKeyAsc(UUID environmentVersionId);

    @Query("select v from EnvironmentVersionVariable v, EnvironmentVersion ev, Environment e, Project p where v.environmentVersionId = ev.id and ev.environmentId = e.id and e.projectId = p.id and p.organizationId = :organizationId and v.secret = true")
    List<EnvironmentVersionVariable> findSecretSnapshotsByOrganization(@Param("organizationId") UUID organizationId);

    @Query("select count(v) from EnvironmentVersionVariable v, EnvironmentVersion ev, Environment e, Project p where v.environmentVersionId = ev.id and ev.environmentId = e.id and e.projectId = p.id and p.organizationId = :organizationId and v.secret = true")
    long countSecretSnapshotsByOrganization(@Param("organizationId") UUID organizationId);
}
