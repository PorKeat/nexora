package com.nexora.organization.model;

public enum OrgRole {
    OWNER(4), ADMIN(3), DEVELOPER(2), VIEWER(1);

    private final int rank;

    OrgRole(int rank) {
        this.rank = rank;
    }

    public boolean atLeast(OrgRole other) {
        return this.rank >= other.rank;
    }

    public boolean isAdmin() {
        return this == OWNER || this == ADMIN;
    }
}
