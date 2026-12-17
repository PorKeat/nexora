package com.nexora.secrets.config;

import com.nexora.secrets.exception.CryptoException;

import com.nexora.common.config.AppProperties;
import org.springframework.stereotype.Component;

import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loads KEK material from the deployment environment or mounted secret files.
 * Key material is never persisted, logged, or returned outside this component.
 */
@Component
public class MasterKeyRing {

    private final Map<String, byte[]> keys;
    private final String activeKeyId;

    public MasterKeyRing(AppProperties properties) {
        AppProperties.Crypto cfg = properties.getCrypto();
        boolean remoteProvider = cfg.getProvider() != null && !cfg.getProvider().isBlank()
                && !"local".equals(cfg.getProvider().trim().toLowerCase(Locale.ROOT));
        Map<String, byte[]> loaded = new LinkedHashMap<>();
        String rawKeys = firstNonBlank(readFileIfPresent(cfg.getMasterKeysFile()), cfg.getMasterKeys());
        String active = cfg.getActiveMasterKeyId();
        if (rawKeys != null) {
            for (String entry : rawKeys.split(",")) {
                String trimmed = entry.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                int split = trimmed.indexOf(':');
                if (split <= 0 || split == trimmed.length() - 1) {
                    throw new IllegalStateException("NEXORA_MASTER_KEYS must be a comma-separated list of id:base64key entries");
                }
                String id = trimmed.substring(0, split).trim();
                if (!id.matches("[A-Za-z0-9_.-]{1,64}")) {
                    throw new IllegalStateException("Master key id has an invalid format");
                }
                if (loaded.containsKey(id)) {
                    throw new IllegalStateException("Duplicate master key id in keyring");
                }
                loaded.put(id, decodeKey(trimmed.substring(split + 1).trim()));
            }
            if (loaded.isEmpty()) {
                throw new IllegalStateException("Master keyring is empty");
            }
            if (active == null || active.isBlank()) {
                if (loaded.size() == 1) {
                    active = loaded.keySet().iterator().next();
                } else {
                    throw new IllegalStateException("NEXORA_ACTIVE_MASTER_KEY_ID is required when multiple master keys are configured");
                }
            }
        } else {
            String singleId = cfg.getMasterKeyId() == null || cfg.getMasterKeyId().isBlank() ? "mk-1" : cfg.getMasterKeyId().trim();
            String singleKey = firstNonBlank(readFileIfPresent(cfg.getMasterKeyFile()), cfg.getMasterKey());
            if (singleKey == null) {
                if (remoteProvider) {
                    // Remote key providers (Vault Transit, KMS) do not require local KEK material.
                    // Local keys remain optional for migrating pre-existing wrapped DEKs or MFA rows.
                    this.keys = Collections.emptyMap();
                    this.activeKeyId = null;
                    return;
                }
                throw new IllegalStateException("No master key configured. Set NEXORA_MASTER_KEY (base64, 32 bytes) or NEXORA_MASTER_KEYS / *_FILE before starting Nexora.");
            }
            loaded.put(singleId, decodeKey(singleKey));
            active = (active == null || active.isBlank()) ? singleId : active.trim();
        }
        if (!loaded.containsKey(active)) {
            throw new IllegalStateException("Active master key id is not present in the keyring");
        }
        this.keys = Collections.unmodifiableMap(loaded);
        this.activeKeyId = active;
    }

    public String activeKeyId() {
        return activeKeyId;
    }

    public List<String> keyIds() {
        return new ArrayList<>(keys.keySet());
    }

    public SecretKeySpec requireKey(String keyId) {
        byte[] raw = keyId == null ? null : keys.get(keyId);
        if (raw == null) {
            throw new CryptoException("Master key required for this operation is not available");
        }
        return new SecretKeySpec(raw, "AES");
    }

    public boolean hasKey(String keyId) {
        return keyId != null && keys.containsKey(keyId);
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        if (b != null && !b.isBlank()) {
            return b.trim();
        }
        return null;
    }

    private static String readFileIfPresent(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        try {
            return Files.readString(Path.of(path.trim()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to read master key file");
        }
    }

    private static byte[] decodeKey(String base64) {
        try {
            byte[] decoded = Base64.getDecoder().decode(base64);
            if (decoded.length != 32) {
                throw new IllegalStateException("Master keys must decode to exactly 32 bytes (AES-256)");
            }
            return decoded;
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Master key is not valid base64");
        }
    }
}
