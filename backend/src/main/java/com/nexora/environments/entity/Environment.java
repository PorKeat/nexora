package com.nexora.environments.entity;

import com.nexora.environments.model.AccessMode;
import com.nexora.environments.model.EnvironmentType;
import com.nexora.environments.model.RevealPolicy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "environments")
@Getter
@Setter
@NoArgsConstructor
public class Environment {

    @Id
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String slug;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EnvironmentType type = EnvironmentType.CUSTOM;

    @Column(nullable = false)
    private String description = "";

    @Column(nullable = false)
    private int position;

    @Enumerated(EnumType.STRING)
    @Column(name = "access_mode", nullable = false)
    private AccessMode accessMode = AccessMode.OPEN;

    @Enumerated(EnumType.STRING)
    @Column(name = "reveal_policy", nullable = false)
    private RevealPolicy revealPolicy = RevealPolicy.DEVELOPERS;

    @Column(nullable = false)
    private long version;

    @Column(name = "last_synced_at")
    private Instant lastSyncedAt;

    @Column(name = "created_by")
    private UUID createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
