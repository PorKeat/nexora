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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "variable_versions")
@Getter
@Setter
@NoArgsConstructor
public class VariableVersion {

    @Id
    private UUID id;

    @Column(name = "environment_id", nullable = false)
    private UUID environmentId;

    @Column(name = "environment_version_id", nullable = false)
    private UUID environmentVersionId;

    @Column(name = "variable_id")
    private UUID variableId;

    @Column(name = "key", nullable = false)
    private String key;

    @Column(nullable = false)
    private String operation;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "changed_fields", nullable = false, columnDefinition = "jsonb")
    private List<String> changedFields = new ArrayList<>();

    @Column(name = "old_plain_value")
    private String oldPlainValue;

    @Column(name = "new_plain_value")
    private String newPlainValue;

    @Column(name = "old_is_secret")
    private Boolean oldIsSecret;

    @Column(name = "new_is_secret")
    private Boolean newIsSecret;

    @Column(name = "secret_rotated", nullable = false)
    private boolean secretRotated;

    @Column(nullable = false)
    private String message = "";

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "actor_token_id")
    private UUID actorTokenId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
