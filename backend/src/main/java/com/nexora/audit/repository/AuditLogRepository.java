package com.nexora.audit.repository;

import com.nexora.audit.entity.AuditLog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID>, JpaSpecificationExecutor<AuditLog> {

    List<AuditLog> findTop20ByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

    List<AuditLog> findTop20ByProjectIdInOrderByCreatedAtDesc(Collection<UUID> projectIds);

    Page<AuditLog> findByProjectId(UUID projectId, Pageable pageable);

    Page<AuditLog> findByProjectIdIn(Collection<UUID> projectIds, Pageable pageable);

    List<AuditLog> findTop8ByOrganizationIdAndActionInOrderByCreatedAtDesc(UUID organizationId, Collection<String> actions);

    List<AuditLog> findTop8ByProjectIdInAndActionInOrderByCreatedAtDesc(Collection<UUID> projectIds, Collection<String> actions);

    @Query(value = """
            SELECT CAST((al.created_at AT TIME ZONE 'UTC') AS date) AS day, al.action, COUNT(*)
            FROM audit_logs al
            WHERE al.organization_id = :organizationId AND al.created_at >= :since
            GROUP BY 1, 2
            """, nativeQuery = true)
    List<Object[]> countByDayAndAction(@Param("organizationId") UUID organizationId, @Param("since") Instant since);
}
