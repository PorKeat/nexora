package com.nexora.secrets.config;

import com.nexora.common.config.AppProperties;
import jakarta.annotation.PreDestroy;

import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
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
        String provider = normalizedProvider(properties.getCrypto());
        if (provider.equals("auto")) {
            if (masterKeyRing.activeKeyId() != null) {
                this.key = masterKeyRing.requireKey(masterKeyRing.activeKeyId()).getEncoded();
                return;
            }
            this.key = loadOrCreateAutoStateKey(properties);
            return;
        }
        if (!isRemoteProvider(provider) && masterKeyRing.activeKeyId() != null) {
            this.key = masterKeyRing.requireKey(masterKeyRing.activeKeyId()).getEncoded();
            return;
        }
        throw new IllegalStateException("NEXORA_STATE_SIGNING_KEY is required when using a remote key provider");
    }

    private static String normalizedProvider(AppProperties.Crypto crypto) {
        String provider = crypto.getProvider();
        return provider == null || provider.isBlank() ? "auto" : provider.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isRemoteProvider(String provider) {
        return !provider.isBlank() && !"local".equals(provider) && !"auto".equals(provider);
    }

    private static byte[] loadOrCreateAutoStateKey(AppProperties properties) {
        Path file = DataFiles.dataDir(properties).resolve("state-signing.key");
        try {
            if (!Files.isRegularFile(file)) {
                byte[] generated = new byte[32];
                new SecureRandom().nextBytes(generated);
                DataFiles.writePrivate(file, Base64.getEncoder().encodeToString(generated));
                Arrays.fill(generated, (byte) 0);
            }
            byte[] decoded = Base64.getDecoder().decode(Files.readString(file, StandardCharsets.UTF_8).trim());
            if (decoded.length != 32) {
                throw new IllegalStateException("Persisted OAuth state signing key is invalid");
            }
            return decoded;
        } catch (IllegalStateException e) {
            throw e;
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Unable to load or generate OAuth state signing key in data directory");
        }
    }

    public SecretKeySpec hmacKey() {
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @PreDestroy
    public void clear() {
        Arrays.fill(key, (byte) 0);
    }
}
