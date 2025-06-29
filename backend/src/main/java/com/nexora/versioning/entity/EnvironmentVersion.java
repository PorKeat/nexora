package com.nexora.versioning.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "environment_versions")
@Getter
@Setter
@NoArgsConstructor
public class EnvironmentVersion {

    @Id
    private UUID id;

    @Column(name = "environment_id", nullable = false)
    private UUID environmentId;

    @Column(name = "version_number", nullable = false)
    private long versionNumber;

    @Column(nullable = false)
    private String message = "";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> summary = new LinkedHashMap<>();

    @Column(name = "variable_count", nullable = false)
    private int variableCount;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "actor_token_id")
    private UUID actorTokenId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
