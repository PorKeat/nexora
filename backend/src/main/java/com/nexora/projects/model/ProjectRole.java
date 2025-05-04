package com.nexora.projects.model;

public enum ProjectRole {
    ADMIN(3), DEVELOPER(2), VIEWER(1);

    private final int rank;

    ProjectRole(int rank) {
        this.rank = rank;
    }

    public boolean atLeast(ProjectRole other) {
        return this.rank >= other.rank;
    }
}
