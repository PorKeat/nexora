package com.nexora.versioning.dto;

import com.nexora.variables.dto.VariableDtos.UserRef;
import com.nexora.variables.model.ValueType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class VersionDtos {

    private VersionDtos() {
    }

    public record VersionSummary(
            UUID id,
            long version,
            String message,
            Map<String, Object> summary,
            int variableCount,
            UserRef createdBy,
            Instant createdAt
    ) {
    }

    public record VersionPage(List<VersionSummary> items, long total, int page, int size, int totalPages) {
    }

    public record VersionChange(
            String key,
            String operation,
            List<String> changedFields,
            String oldValue,
            String newValue,
            boolean oldMasked,
            boolean newMasked,
            boolean oldIsSecret,
            boolean newIsSecret,
            boolean secretRotated
    ) {
    }

    public record VersionDetail(
            long version,
            String message,
            Map<String, Object> summary,
            int variableCount,
            UserRef createdBy,
            Instant createdAt,
            List<VersionChange> changes
    ) {
    }

    public record VersionRef(
            long version,
            String message,
            int variableCount,
            Instant createdAt
    ) {
    }

    public record VersionCompareEntry(
            String key,
            String status,
            boolean changed,
            String oldValue,
            String newValue,
            boolean oldMasked,
            boolean newMasked,
            boolean oldIsSecret,
            boolean newIsSecret,
            ValueType oldValueType,
            ValueType newValueType
    ) {
    }

    public record VersionCompareSummary(long total, long same, long changed, long added, long removed) {
    }

    public record VersionCompareView(
            VersionRef from,
            VersionRef to,
            VersionCompareSummary summary,
            List<VersionCompareEntry> entries
    ) {
    }

    public record VariableHistoryView(
            UUID id,
            long version,
            String operation,
            List<String> changedFields,
            String oldValue,
            String newValue,
            boolean oldMasked,
            boolean newMasked,
            boolean secretRotated,
            String message,
            UserRef actor,
            Instant createdAt
    ) {
    }

    public record VariableHistoryList(List<VariableHistoryView> items) {
    }
}
