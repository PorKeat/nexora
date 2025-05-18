package com.nexora.environments.model;

public enum EnvRole {
    ADMIN(3), DEVELOPER(2), VIEWER(1), NONE(0);

    private final int rank;

    EnvRole(int rank) {
        this.rank = rank;
    }

    public boolean atLeast(EnvRole other) {
        return this.rank >= other.rank;
    }

    public boolean canWrite() {
        return this == ADMIN || this == DEVELOPER;
    }
}
