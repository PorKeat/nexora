package com.nexora.projects.repository;

import java.util.UUID;

public interface ProjectEnvironmentAggregate {
    UUID getProjectId();

    long getEnvironmentCount();

    long getVersionSum();
}
