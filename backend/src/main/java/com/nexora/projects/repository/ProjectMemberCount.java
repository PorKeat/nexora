package com.nexora.projects.repository;

import java.util.UUID;

public interface ProjectMemberCount {
    UUID getProjectId();

    long getMemberCount();
}
