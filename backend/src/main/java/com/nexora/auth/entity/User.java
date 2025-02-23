package com.nexora.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
public class User {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String name;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "mfa_enabled", nullable = false)
    private boolean mfaEnabled;

    @Column(name = "mfa_secret_ciphertext")
    private byte[] mfaSecretCiphertext;

    @Column(name = "mfa_secret_nonce")
    private byte[] mfaSecretNonce;

    @Column(name = "mfa_kek_id")
    private String mfaKekId;

    @Column(name = "mfa_pending_ciphertext")
    private byte[] mfaPendingCiphertext;

    @Column(name = "mfa_pending_nonce")
    private byte[] mfaPendingNonce;

    @Column(name = "mfa_pending_kek_id")
    private String mfaPendingKekId;

    @Column(name = "mfa_pending_created_at")
    private Instant mfaPendingCreatedAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
