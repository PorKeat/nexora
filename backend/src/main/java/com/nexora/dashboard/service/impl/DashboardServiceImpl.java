package com.nexora.dashboard.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.model.ProjectAccess;
import com.nexora.access.service.AccessService;
import com.nexora.audit.dto.AuditView;
import com.nexora.audit.entity.AuditLog;
import com.nexora.audit.repository.AuditLogRepository;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.ApiException;
import com.nexora.dashboard.dto.DashboardDtos.ActivityPoint;
import com.nexora.dashboard.dto.DashboardDtos.DashboardCounts;
import com.nexora.dashboard.dto.DashboardDtos.DashboardResponse;
import com.nexora.dashboard.dto.DashboardDtos.SyncStatusItem;
import com.nexora.dashboard.service.DashboardService;
import com.nexora.environments.entity.Environment;
import com.nexora.organization.entity.Organization;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.organization.repository.OrganizationRepository;
import com.nexora.variables.repository.EnvironmentVariableAggregate;
import com.nexora.variables.repository.EnvironmentVariableRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class DashboardServiceImpl implements DashboardService {

    private static final Set<String> SECRET_ACCESS_ACTIONS = Set.of("SECRET_REVEALED", "CONFIG_EXPORTED", "SYNC_PULL");

    private static final List<String> SECRET_ACTIVITY_ACTIONS = List.of("SECRET_REVEALED", "CONFIG_EXPORTED", "SYNC_PULL", "SECRET_ROTATED");

    private static final Set<String> CHANGE_ACTIONS = Set.of(
            "VARIABLE_CREATED", "VARIABLE_UPDATED", "VARIABLE_DELETED", "SECRET_ROTATED", "VARIABLES_IMPORTED",
            "VARIABLES_COPIED", "VERSION_ROLLED_BACK", "SYNC_PUSH", "ENVIRONMENT_CREATED", "ENVIRONMENT_UPDATED",
            "ENVIRONMENT_DELETED", "PROJECT_CREATED", "PROJECT_UPDATED", "PROJECT_ARCHIVED", "PROJECT_RESTORED");

    private final AccessService accessService;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final EnvironmentVariableRepository variableRepository;
    private final AuditLogRepository auditLogRepository;
    private final Clock clock;

    public DashboardServiceImpl(AccessService accessService,
                                OrganizationRepository organizationRepository,
                                OrganizationMemberRepository organizationMemberRepository,
                                EnvironmentVariableRepository variableRepository,
                                AuditLogRepository auditLogRepository,
                                Clock clock) {
        this.accessService = accessService;
        this.organizationRepository = organizationRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.variableRepository = variableRepository;
        this.auditLogRepository = auditLogRepository;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public DashboardResponse dashboard(AuthPrincipal principal, UUID organizationId) {
        OrganizationMember membership = accessService.requireOrgMember(principal, organizationId);
        Organization org = organizationRepository.findById(organizationId).orElseThrow(() -> com.nexora.common.web.ApiException.notFound("Organization"));
        List<ProjectAccess> projects = accessService.accessibleProjects(principal, organizationId);
        List<EnvironmentAccessInfo> envInfos = accessService.accessibleEnvironmentsBatch(principal, projects);
        List<UUID> projectIds = projects.stream().map(p -> p.project().getId()).toList();
        List<UUID> envIds = envInfos.stream().map(i -> i.environment().getId()).toList();
        Map<UUID, EnvironmentVariableAggregate> aggregates = new HashMap<>();
        if (!envIds.isEmpty()) {
            variableRepository.aggregateByEnvironmentIds(envIds).forEach(a -> aggregates.put(a.getEnvironmentId(), a));
        }
        long variableCount = aggregates.values().stream().mapToLong(EnvironmentVariableAggregate::getVariableCount).sum();
        long secretCount = aggregates.values().stream().mapToLong(EnvironmentVariableAggregate::getSecretCount).sum();
        long memberCount = organizationMemberRepository.countByOrganizationId(organizationId);
        DashboardCounts counts = new DashboardCounts(projects.size(), envInfos.size(), memberCount, variableCount, secretCount);

        Map<String, String> projectNames = new LinkedHashMap<>();
        projects.forEach(p -> projectNames.put(p.project().getId().toString(), p.project().getName()));
        Map<String, String> environmentNames = new LinkedHashMap<>();
        envInfos.forEach(i -> environmentNames.put(i.environment().getId().toString(), i.environment().getName()));

        List<SyncStatusItem> syncStatus = new ArrayList<>();
        envInfos.stream()
                .sorted(Comparator.comparing((EnvironmentAccessInfo i) -> i.environment().getLastSyncedAt(),
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(i -> i.environment().getUpdatedAt(), Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(8)
                .forEach(i -> {
                    Environment env = i.environment();
                    EnvironmentVariableAggregate agg = aggregates.get(env.getId());
                    syncStatus.add(new SyncStatusItem(env.getId(), i.project().getId(), env.getName(), i.project().getName(),
                            env.getVersion(), agg == null ? 0 : agg.getVariableCount(), agg == null ? 0 : agg.getSecretCount(),
                            env.getAccessMode().name(), env.getRevealPolicy().name(), env.getUpdatedAt(), env.getLastSyncedAt()));
                });

        boolean orgAdmin = membership.getRole().isAdmin();
        List<AuditLog> recentLogs;
        List<AuditLog> secretLogs;
        if (orgAdmin) {
            recentLogs = auditLogRepository.findTop20ByOrganizationIdOrderByCreatedAtDesc(organizationId);
            secretLogs = auditLogRepository.findTop8ByOrganizationIdAndActionInOrderByCreatedAtDesc(organizationId, SECRET_ACTIVITY_ACTIONS);
        } else if (projectIds.isEmpty()) {
            recentLogs = List.of();
            secretLogs = List.of();
        } else {
            recentLogs = auditLogRepository.findTop20ByProjectIdInOrderByCreatedAtDesc(projectIds);
            secretLogs = auditLogRepository.findTop8ByProjectIdInAndActionInOrderByCreatedAtDesc(projectIds, SECRET_ACTIVITY_ACTIONS);
        }
        List<AuditView> recentActivity = recentLogs.stream().limit(10).map(AuditView::from).toList();
        List<AuditView> secretActivity = secretLogs.stream().limit(8).map(AuditView::from).toList();

        List<ActivityPoint> series = buildActivitySeries(organizationId);

        return new DashboardResponse(organizationId, org.getName(), counts, series, recentActivity, secretActivity,
                syncStatus, projectNames, environmentNames);
    }

    private List<ActivityPoint> buildActivitySeries(UUID organizationId) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        LocalDate start = today.minusDays(13);
        Instant since = start.atStartOfDay().toInstant(ZoneOffset.UTC);
        Map<LocalDate, long[]> buckets = new LinkedHashMap<>();
        for (int i = 0; i < 14; i++) {
            buckets.put(start.plusDays(i), new long[2]);
        }
        for (Object[] row : auditLogRepository.countByDayAndAction(organizationId, since)) {
            LocalDate day;
            if (row[0] instanceof LocalDate ld) {
                day = ld;
            } else if (row[0] instanceof Date d) {
                day = d.toLocalDate();
            } else {
                day = LocalDate.parse(String.valueOf(row[0]));
            }
            String action = String.valueOf(row[1]);
            long count = ((Number) row[2]).longValue();
            long[] bucket = buckets.get(day);
            if (bucket == null) {
                continue;
            }
            if (SECRET_ACCESS_ACTIONS.contains(action)) {
                bucket[1] += count;
            } else if (CHANGE_ACTIONS.contains(action)) {
                bucket[0] += count;
            }
        }
        List<ActivityPoint> points = new ArrayList<>();
        buckets.forEach((day, values) -> points.add(new ActivityPoint(day.toString(), values[0], values[1])));
        return points;
    }
}
