package com.nexora.variables.repository;

import java.util.UUID;

public interface EnvironmentVariableAggregate {
    UUID getEnvironmentId();

    long getVariableCount();

    long getSecretCount();
}
