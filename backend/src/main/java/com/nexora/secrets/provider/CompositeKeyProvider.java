package com.nexora.secrets.provider;

import com.nexora.secrets.exception.CryptoException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Routes wrap operations to the configured active provider and unwrap
 * operations to the provider that owns the stored key id (by prefix). This
 * enables migrating organization DEKs and MFA secrets from a local KEK to
 * Vault Transit without downtime.
 */
public final class CompositeKeyProvider implements KeyProvider {

    private final KeyProvider active;
    private final List<KeyProvider> providers;

    public CompositeKeyProvider(KeyProvider active, List<KeyProvider> legacyProviders) {
        this.active = active;
        List<KeyProvider> all = new ArrayList<>();
        all.add(active);
        if (legacyProviders != null) {
            for (KeyProvider provider : legacyProviders) {
                if (provider != null && provider != active) {
                    all.add(provider);
                }
            }
        }
        this.providers = List.copyOf(all);
    }

    @Override
    public String providerName() {
        return active.providerName();
    }

    @Override
    public String activeKeyId() {
        return active.activeKeyId();
    }

    @Override
    public List<String> availableKeyIds() {
        Set<String> ids = new LinkedHashSet<>(active.availableKeyIds());
        for (KeyProvider provider : providers) {
            if (provider != active) {
                ids.addAll(provider.availableKeyIds());
            }
        }
        return List.copyOf(ids);
    }

    @Override
    public boolean supports(String keyId) {
        return providers.stream().anyMatch(provider -> provider.supports(keyId));
    }

    @Override
    public boolean isCurrentWrap(byte[] ciphertext, byte[] nonce, String keyId) {
        // Legacy providers (kept for migration) are never "current" even when the
        // key id happens to match their own active key.
        return active.supports(keyId) && active.isCurrentWrap(ciphertext, nonce, keyId);
    }

    @Override
    public void refreshActiveKey() {
        active.refreshActiveKey();
    }

    @Override
    public WrappedKey wrap(byte[] plaintext, byte[] aad) {
        return active.wrap(plaintext, aad);
    }

    @Override
    public byte[] unwrap(byte[] ciphertext, byte[] nonce, String keyId, byte[] aad) {
        for (KeyProvider provider : providers) {
            if (provider.supports(keyId)) {
                return provider.unwrap(ciphertext, nonce, keyId, aad);
            }
        }
        throw new CryptoException("No key provider is available for the wrapped key");
    }
}
