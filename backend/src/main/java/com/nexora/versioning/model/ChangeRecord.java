package com.nexora.versioning.model;

import com.nexora.variables.entity.EnvironmentVariable;

import java.util.List;
import java.util.UUID;

/**
 * Internal description of one variable change within a version. For secret values old/new plaintext fields are null.
 */
public record ChangeRecord(
        UUID variableId,
        String key,
        String operation,
        List<String> changedFields,
        String oldPlainValue,
        String newPlainValue,
        Boolean oldIsSecret,
        Boolean newIsSecret,
        boolean secretRotated
) {
    public static ChangeRecord created(EnvironmentVariable variable) {
        return new ChangeRecord(variable.getId(), variable.getKey(), "CREATED", List.of("value"),
                null, variable.isSecret() ? null : variable.getPlainValue(), false, variable.isSecret(), false);
    }

    public static ChangeRecord deleted(EnvironmentVariable variable) {
        return new ChangeRecord(variable.getId(), variable.getKey(), "DELETED", List.of(),
                variable.isSecret() ? null : variable.getPlainValue(), null, variable.isSecret(), false, false);
    }
}
