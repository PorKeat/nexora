package com.nexora.dashboard.dto;

import com.nexora.audit.dto.AuditView;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class DashboardDtos {

    private DashboardDtos() {
    }

    public record DashboardCounts(long projects, long environments, long members, long variables, long secrets) {
    }

    public record ActivityPoint(String date, long changes, long secretAccess) {
    }

    public record SyncStatusItem(UUID environmentId, UUID projectId, String environmentName, String projectName,
                                 long version, long variableCount, long secretCount, String accessMode,
                                 String revealPolicy, Instant updatedAt, Instant lastSyncedAt) {
    }

    public record DashboardResponse(
            UUID organizationId,
            String organizationName,
            DashboardCounts counts,
            List<ActivityPoint> activitySeries,
            List<AuditView> recentActivity,
            List<AuditView> secretActivity,
            List<SyncStatusItem> syncStatus,
            Map<String, String> projectNames,
            Map<String, String> environmentNames
    ) {
    }
}
