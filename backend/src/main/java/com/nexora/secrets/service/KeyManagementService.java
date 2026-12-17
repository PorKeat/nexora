package com.nexora.secrets.service;

import com.nexora.secrets.entity.DataEncryptionKey;
import com.nexora.secrets.model.DekRef;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Owns DEK lifecycle. KEK operations are delegated to the configured
 * {@link com.nexora.secrets.provider.KeyProvider} so the root key may live
 * locally or in Vault Transit. Only wrapped DEKs are stored in PostgreSQL.
 * Unwrapped DEKs are cached in process memory for a bounded TTL and zeroed on
 * eviction.
 */
public interface KeyManagementService {

    public DekRef getOrCreateActiveDek(UUID organizationId);

    public DekRef getDek(UUID keyId);

    public DataEncryptionKey createReplacementDek(UUID organizationId, Instant now);

    /** Unwrap a stored DEK row using the provider that owns its KEK id. */
    public DekRef unwrap(DataEncryptionKey entity);

    /** Wrap raw DEK bytes under the active KEK using the organization AAD. */
    public WrappedDek wrapDek(byte[] rawDek, UUID organizationId);

    /** Unwrap wrapped DEK bytes using the stored nonce/KEK id and organization AAD. */
    public byte[] unwrapDek(byte[] wrappedKey, byte[] wrapNonce, String kekKeyId, UUID organizationId);

    public String activeKekId();

    public List<String> availableKekIds();

    public String keyProviderName();

    /** True if the wrapped key is already under the active KEK (and latest version). */
    public boolean isCurrentWrap(byte[] wrappedKey, byte[] wrapNonce, String kekKeyId);

    /** Refresh active key metadata before a re-wrap pass (e.g. Vault Transit key versions). */
    public void refreshActiveKey();

    public void evictOrganization(UUID organizationId);

    public void evict(UUID keyId);

    public void evictAll();

    record WrappedDek(byte[] ciphertext, byte[] nonce, String kekKeyId) {
    }
}
