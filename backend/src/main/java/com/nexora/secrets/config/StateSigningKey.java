package com.nexora.secrets.config;

import com.nexora.common.config.AppProperties;
import jakarta.annotation.PreDestroy;

import javax.crypto.spec.SecretKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/**
 * Local HMAC-SHA256 key for signing short-lived OAuth state cookies. When
 * {@code NEXORA_STATE_SIGNING_KEY} is not set, local deployments fall back to
 * the active local master key for backwards compatibility. Vault/remote
 * providers require an explicit state signing key because their KEK is
 * non-exportable.
 */
public final class StateSigningKey {

    private final byte[] key;

    public StateSigningKey(AppProperties properties, MasterKeyRing masterKeyRing) {
        String configured = properties.getCrypto().getStateSigningKey();
        if (configured != null && !configured.isBlank()) {
            byte[] decoded;
            try {
                decoded = Base64.getDecoder().decode(configured.trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("NEXORA_STATE_SIGNING_KEY is not valid base64");
            }
            if (decoded.length != 32) {
                throw new IllegalStateException("NEXORA_STATE_SIGNING_KEY must decode to exactly 32 bytes");
            }
            this.key = decoded;
            return;
        }
        if (!isRemoteProvider(properties.getCrypto()) && masterKeyRing.activeKeyId() != null) {
            this.key = masterKeyRing.requireKey(masterKeyRing.activeKeyId()).getEncoded();
            return;
        }
        throw new IllegalStateException("NEXORA_STATE_SIGNING_KEY is required when using a remote key provider");
    }

    private static boolean isRemoteProvider(AppProperties.Crypto crypto) {
        String provider = crypto.getProvider();
        return provider != null && !provider.isBlank()
                && !"local".equals(provider.trim().toLowerCase(Locale.ROOT));
    }

    public SecretKeySpec hmacKey() {
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @PreDestroy
    public void clear() {
        Arrays.fill(key, (byte) 0);
    }
}
