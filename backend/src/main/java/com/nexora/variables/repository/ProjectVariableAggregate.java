package com.nexora.variables.repository;

import java.util.UUID;

public interface ProjectVariableAggregate {
    UUID getProjectId();

    long getVariableCount();

    long getSecretCount();
}
