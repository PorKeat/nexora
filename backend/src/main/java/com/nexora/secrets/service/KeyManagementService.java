package com.nexora.secrets.service;

import com.nexora.secrets.config.MasterKeyRing;
import com.nexora.secrets.entity.DataEncryptionKey;
import com.nexora.secrets.model.DekRef;

import java.time.Instant;
import java.util.UUID;

/**
 * Owns DEK lifecycle. KEK material stays in {@link MasterKeyRing}; only wrapped DEKs are stored in PostgreSQL.
 * Unwrapped DEKs are cached in process memory for a bounded TTL and zeroed on eviction.
 */
public interface KeyManagementService {

    public DekRef getOrCreateActiveDek(UUID organizationId);

    public DekRef getDek(UUID keyId);

    public DataEncryptionKey createReplacementDek(UUID organizationId, Instant now);

    public DekRef unwrap(DataEncryptionKey entity);

    public byte[] wrap(byte[] rawDek, String kekKeyId, byte[] nonce, byte[] aad);

    public byte[] wrapAad(UUID organizationId);

    public byte[] newNonce();

    public void cacheDek(DataEncryptionKey entity, DekRef ref);

    public void evictOrganization(UUID organizationId);

    public void evict(UUID keyId);

    public void evictAll();
}
