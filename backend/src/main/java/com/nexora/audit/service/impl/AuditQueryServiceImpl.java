package com.nexora.audit.service.impl;

import com.nexora.access.service.AccessService;
import com.nexora.audit.dto.AuditView;
import com.nexora.audit.entity.AuditLog;
import com.nexora.audit.repository.AuditLogRepository;
import com.nexora.audit.service.AuditQueryService;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.organization.model.OrgRole;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class AuditQueryServiceImpl implements AuditQueryService {

    private static final int MAX_PAGE_SIZE = 100;
    private final AuditLogRepository repository;
    private final com.nexora.access.service.AccessService accessService;

    public AuditQueryServiceImpl(AuditLogRepository repository, com.nexora.access.service.AccessService accessService) {
            this.repository = repository;
            this.accessService = accessService;
        }

        @Override
        @Transactional(readOnly = true)
        public Page<AuditView> listOrganizationAudit(AuthPrincipal principal, UUID organizationId, UUID projectId,
                                                     UUID environmentId, String action, UUID actorUserId,
                                                     Instant from, Instant to, int page, int size) {
        // Audit logs are organization-admin only; project members use the project activity endpoint.
        accessService.requireOrgRole(principal, organizationId, com.nexora.organization.model.OrgRole.ADMIN);
        if (projectId != null) {
            accessService.requireProject(principal, projectId);
        }
        if (size < 1) {
            size = 30;
        }
        size = Math.min(size, MAX_PAGE_SIZE);
        int safePage = Math.max(0, page);
        Specification<AuditLog> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("organizationId"), organizationId));
            if (projectId != null) {
                predicates.add(cb.equal(root.get("projectId"), projectId));
            }
            if (environmentId != null) {
                predicates.add(cb.equal(root.get("environmentId"), environmentId));
            }
            if (action != null && !action.isBlank()) {
                predicates.add(cb.equal(root.get("action"), action.trim()));
            }
            if (actorUserId != null) {
                predicates.add(cb.equal(root.get("actorUserId"), actorUserId));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        PageRequest pageable = PageRequest.of(safePage, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return repository.findAll(spec, pageable).map(AuditView::from);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditView> projectActivity(AuthPrincipal principal, UUID projectId, int limit) {
        accessService.requireProject(principal, projectId);
        int bounded = Math.min(Math.max(limit, 1), 50);
        return repository.findByProjectId(projectId, PageRequest.of(0, bounded, Sort.by(Sort.Direction.DESC, "createdAt")))
                .map(AuditView::from).getContent();
    }
}
