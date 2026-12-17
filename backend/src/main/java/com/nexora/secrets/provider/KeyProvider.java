package com.nexora.secrets.provider;

import java.util.List;

/**
 * Key-encryption-key (KEK) provider. Implementations wrap/unwrap small key
 * payloads (organization DEKs and MFA secrets). The provider is selected by
 * {@code NEXORA_KEY_PROVIDER}; key ids are namespaced ({@code vault:...}) so
 * local and remote providers can coexist during migration.
 */
public interface KeyProvider {

    /** Provider id: {@code local} or {@code vault}. */
    String providerName();

    /** Active KEK identifier written to wrapped DEK/MFA rows. */
    String activeKeyId();

    /** Non-secret key identifiers known to this provider (for display/rotation guidance). */
    List<String> availableKeyIds();

    /** Whether this provider can unwrap ciphertext bound to the given key id. */
    boolean supports(String keyId);

    /** Wrap plaintext using the active key, binding it to the supplied AAD. */
    WrappedKey wrap(byte[] plaintext, byte[] aad);

    /** Unwrap ciphertext using the key identified by {@code keyId} and verify the AAD. */
    byte[] unwrap(byte[] ciphertext, byte[] nonce, String keyId, byte[] aad);

    /**
     * True when the wrapped payload already uses the active key (and, for
     * versioned external providers, the latest active key version), so a
     * re-wrap pass can skip it.
     */
    boolean isCurrentWrap(byte[] ciphertext, byte[] nonce, String keyId);

    /**
     * Refresh non-secret provider metadata (for example the latest Vault
     * Transit key version) before starting a re-wrap pass. Default no-op.
     */
    default void refreshActiveKey() {
    }

    record WrappedKey(byte[] ciphertext, byte[] nonce, String keyId) {
    }
}
