package com.nexora.secrets.provider;

import com.nexora.common.config.AppProperties;
import com.nexora.secrets.config.DataFiles;
import com.nexora.secrets.config.MasterKeyRing;
import com.nexora.secrets.exception.CryptoException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Runtime KEK-provider router.
 *
 * <p>Modes ({@code NEXORA_KEY_PROVIDER}):
 * <ul>
 *   <li>{@code local} / {@code vault} — strict environment-managed provider; startup fails if misconfigured.</li>
 *   <li>{@code auto} (default) — prefers saved Vault connection configuration written from the
 *       Security UI, then Vault env vars, then a local env/file keyring, and otherwise starts in an
 *       unconfigured state so a fresh deployment can be completed in the UI. A failed saved UI config
 *       does not crash startup so an administrator can correct it in the UI; crypto operations fail
 *       until the connection is fixed.</li>
 * </ul>
 * Provider settings/tokens are stored only in the persistent backend data directory (0600 files),
 * never in PostgreSQL or API responses.
 */
@Slf4j
@Order(0)
public final class KeyProviderManager implements KeyProvider, ApplicationRunner, Ordered {

    public static final String SOURCE_UI = "ui";
    public static final String SOURCE_ENV_LOCAL = "env-local";
    public static final String SOURCE_ENV_VAULT = "env-vault";
    public static final String SOURCE_UNCONFIGURED = "unconfigured";

    private static final String SETTINGS_FILE = "key-provider.json";
    private static final String CA_FILE = "vault-ca.pem";

    private final AppProperties properties;
    private final MasterKeyRing masterKeyRing;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;
    private final SecureRandom random = new SecureRandom();

    private volatile KeyProvider delegate;
    private volatile String mode = "auto";
    private volatile String source = SOURCE_UNCONFIGURED;
    private volatile String lastError;
    private volatile StoredSettings storedSettings;
    private volatile UUID configuredByUserId;

    public KeyProviderManager(AppProperties properties, MasterKeyRing masterKeyRing,
                              ObjectMapper objectMapper, JdbcTemplate jdbcTemplate) {
        this.properties = properties;
        this.masterKeyRing = masterKeyRing;
        this.objectMapper = objectMapper;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public int getOrder() {
        return 0;
    }

    @Override
    public void run(ApplicationArguments args) {
        this.mode = normalizeMode(properties.getCrypto().getProvider());
        if ("local".equals(mode)) {
            configureLocalStrict();
            return;
        }
        if ("vault".equals(mode)) {
            configureEnvVaultStrict();
            return;
        }
        if ("auto".equals(mode)) {
            configureAuto();
            return;
        }
        throw new IllegalStateException("Unsupported key provider '" + properties.getCrypto().getProvider()
                + "'. Supported providers: local, vault, auto");
    }

    private void configureLocalStrict() {
        if (masterKeyRing.activeKeyId() == null) {
            throw new IllegalStateException("No master key configured. Set NEXORA_MASTER_KEY / NEXORA_MASTER_KEYS or use NEXORA_KEY_PROVIDER=vault / auto.");
        }
        this.delegate = new LocalKeyProvider(masterKeyRing);
        this.source = SOURCE_ENV_LOCAL;
        this.lastError = null;
    }

    private void configureEnvVaultStrict() {
        this.delegate = composite(buildEnvVault());
        this.source = SOURCE_ENV_VAULT;
        this.lastError = null;
    }

    private void configureAuto() {
        Path settingsFile = dataDir().resolve(SETTINGS_FILE);
        if (Files.isRegularFile(settingsFile)) {
            loadStoredSettings(false);
            return;
        }
        AppProperties.Crypto.Vault envVault = properties.getCrypto().getVault();
        if (envVault != null && !blank(envVault.getAddress())) {
            this.delegate = composite(buildEnvVault());
            this.source = SOURCE_ENV_VAULT;
            this.lastError = null;
            return;
        }
        if (masterKeyRing.activeKeyId() != null) {
            this.delegate = new LocalKeyProvider(masterKeyRing);
            this.source = SOURCE_ENV_LOCAL;
            this.lastError = null;
            return;
        }
        if (encryptedDataExists()) {
            throw new IllegalStateException("No key provider configured, but encrypted data already exists. "
                    + "Restore the key-provider configuration file, or set NEXORA_KEY_PROVIDER=local|vault with the matching key material.");
        }
        this.delegate = null;
        this.source = SOURCE_UNCONFIGURED;
        this.lastError = null;
    }

    private void loadStoredSettings(boolean throwOnFailure) {
        StoredSettings parsed = null;
        try {
            parsed = readStoredSettings();
            this.storedSettings = parsed;
            this.configuredByUserId = parsed.configuredByUserId;
            VaultTransitKeyProvider vault = buildStoredVault(parsed);
            vault.validate();
            this.delegate = composite(vault);
            this.source = SOURCE_UI;
            this.lastError = null;
        } catch (RuntimeException e) {
            this.delegate = null;
            this.source = SOURCE_UI;
            this.lastError = safeMessage(e, "Stored Vault connection is unavailable");
            if (throwOnFailure) {
                throw new CryptoException(this.lastError);
            }
            log.warn("Stored Vault key provider is unavailable: {}", this.lastError);
        }
    }

    private VaultTransitKeyProvider buildEnvVault() {
        VaultTransitKeyProvider vault = new VaultTransitKeyProvider(properties.getCrypto().getVault(), objectMapper);
        vault.validate();
        return vault;
    }

    private VaultTransitKeyProvider buildStoredVault(StoredSettings settings) {
        AppProperties.Crypto.Vault cfg = new AppProperties.Crypto.Vault();
        cfg.setAddress(settings.address);
        cfg.setToken(settings.token);
        cfg.setNamespace(settings.namespace == null ? "" : settings.namespace);
        cfg.setTransitMount(defaultIfBlank(settings.transitMount, "transit"));
        cfg.setKeyName(defaultIfBlank(settings.keyName, "nexora-kek"));
        if (!blank(settings.caCertFile)) {
            Path dir = dataDir();
            Path ca = dir.resolve(settings.caCertFile).normalize();
            if (!ca.startsWith(dir)) {
                throw new IllegalArgumentException("Invalid Vault CA file reference");
            }
            if (!Files.isRegularFile(ca)) {
                throw new IllegalArgumentException("Saved Vault CA certificate file is missing");
            }
            cfg.setCaCertFile(ca.toString());
        }
        cfg.setTimeoutSeconds(10);
        return new VaultTransitKeyProvider(cfg, objectMapper);
    }

    private CompositeKeyProvider composite(KeyProvider active) {
        return new CompositeKeyProvider(active, List.of(new LocalKeyProvider(masterKeyRing)));
    }

    private StoredSettings readStoredSettings() {
        Path file = dataDir().resolve(SETTINGS_FILE);
        try {
            StoredSettings settings = objectMapper.readValue(Files.readString(file, StandardCharsets.UTF_8), StoredSettings.class);
            if (settings == null || blank(settings.provider) || !"vault".equals(normalizeMode(settings.provider))) {
                throw new IllegalArgumentException("Stored key provider configuration is invalid");
            }
            if (blank(settings.address) || blank(settings.token)) {
                throw new IllegalArgumentException("Stored key provider configuration is incomplete");
            }
            return settings;
        } catch (IllegalArgumentException | CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Stored key provider configuration is invalid");
        }
    }

    /**
     * Validate and persist a Vault connection entered by an administrator in the Security UI.
     * The saved token is never returned; blank token/CA inputs keep the previously saved values.
     */
    public synchronized void configureVault(String address, String keyName, String transitMount, String namespace,
                                            String token, String caCertPem, UUID userId) {
        Path dir = DataFiles.dataDir(properties);
        StoredSettings existing = this.storedSettings;
        if (existing == null && Files.isRegularFile(dir.resolve(SETTINGS_FILE))) {
            try {
                existing = readStoredSettings();
            } catch (RuntimeException e) {
                // Corrupt/old file may be replaced by a validated connection; token cannot be reused.
                existing = null;
                this.storedSettings = null;
                this.configuredByUserId = null;
            }
        }

        String effectiveToken = !blank(token) ? token.trim() : (existing == null ? "" : existing.token);
        if (blank(effectiveToken)) {
            throw new IllegalArgumentException("Vault token is required");
        }
        String effectiveAddress = trimToEmpty(address);
        if (effectiveAddress.isEmpty()) {
            throw new IllegalArgumentException("Vault address is required");
        }
        String effectiveKeyName = defaultIfBlank(keyName, "nexora-kek");
        String effectiveMount = defaultIfBlank(transitMount, "transit");
        String effectiveNamespace = trimToEmpty(namespace);

        boolean newCa = !blank(caCertPem);
        boolean keepExistingCa = !newCa && existing != null && !blank(existing.caCertFile);
        Path candidateCa = null;
        try {
            if (newCa) {
                candidateCa = Files.createTempFile(dir, ".vault-ca-", ".pem");
                DataFiles.writePrivate(candidateCa, caCertPem.trim() + "\n");
            }
            AppProperties.Crypto.Vault cfg = new AppProperties.Crypto.Vault();
            cfg.setAddress(effectiveAddress);
            cfg.setToken(effectiveToken);
            cfg.setNamespace(effectiveNamespace);
            cfg.setTransitMount(effectiveMount);
            cfg.setKeyName(effectiveKeyName);
            if (newCa) {
                cfg.setCaCertFile(candidateCa.toString());
            } else if (keepExistingCa) {
                Path existingCa = dir.resolve(existing.caCertFile).normalize();
                if (!existingCa.startsWith(dir)) {
                    throw new IllegalArgumentException("Invalid Vault CA file reference");
                }
                cfg.setCaCertFile(existingCa.toString());
            }
            cfg.setTimeoutSeconds(10);

            VaultTransitKeyProvider vault = new VaultTransitKeyProvider(cfg, objectMapper);
            vault.validate();
            selfTest(vault);

            String caFilename = newCa ? CA_FILE : (keepExistingCa ? existing.caCertFile : null);
            if (newCa) {
                DataFiles.writePrivate(dir.resolve(CA_FILE), caCertPem.trim() + "\n");
            }
            StoredSettings saved = new StoredSettings();
            saved.provider = "vault";
            saved.address = effectiveAddress;
            saved.token = effectiveToken;
            saved.namespace = effectiveNamespace;
            saved.transitMount = effectiveMount;
            saved.keyName = effectiveKeyName;
            saved.caCertFile = caFilename;
            saved.configuredByUserId = existing != null && existing.configuredByUserId != null
                    ? existing.configuredByUserId : userId;
            try {
                DataFiles.writePrivate(dir.resolve(SETTINGS_FILE), objectMapper.writeValueAsString(saved));
            } catch (RuntimeException e) {
                throw new IllegalStateException("Unable to save Vault connection");
            }

            this.storedSettings = saved;
            this.configuredByUserId = saved.configuredByUserId;
            this.delegate = composite(vault);
            this.source = SOURCE_UI;
            this.lastError = null;
        } catch (IOException e) {
            throw new IllegalStateException("Unable to prepare Vault CA certificate file");
        } finally {
            if (candidateCa != null) {
                try {
                    Files.deleteIfExists(candidateCa);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private void selfTest(VaultTransitKeyProvider vault) {
        byte[] probe = new byte[32];
        random.nextBytes(probe);
        byte[] round = null;
        try {
            byte[] aad = "nexora:key-provider-self-test".getBytes(StandardCharsets.UTF_8);
            WrappedKey wrapped = vault.wrap(probe, aad);
            round = vault.unwrap(wrapped.ciphertext(), wrapped.nonce(), wrapped.keyId(), aad);
            if (round == null || !MessageDigest.isEqual(probe, round)) {
                throw new CryptoException("Vault Transit connection self-test failed");
            }
        } finally {
            Arrays.fill(probe, (byte) 0);
            if (round != null) {
                Arrays.fill(round, (byte) 0);
            }
        }
    }

    private boolean encryptedDataExists() {
        Long count = jdbcTemplate.queryForObject(
                "select (select count(*) from data_encryption_keys) + (select count(*) from users where mfa_kek_id is not null or mfa_pending_kek_id is not null)",
                Long.class);
        return count != null && count > 0;
    }

    public String mode() {
        return mode;
    }

    public String source() {
        return source;
    }

    public String lastError() {
        return lastError;
    }

    public UUID configuredByUserId() {
        return configuredByUserId;
    }

    public boolean isUiConfigurable() {
        return "auto".equals(mode) && !SOURCE_ENV_VAULT.equals(source);
    }

    public VaultConnectionInfo vaultConnectionInfo() {
        if (SOURCE_UI.equals(source)) {
            if (storedSettings == null) {
                return null;
            }
            StoredSettings s = storedSettings;
            return new VaultConnectionInfo(s.address, defaultIfBlank(s.keyName, "nexora-kek"),
                    defaultIfBlank(s.transitMount, "transit"), s.namespace == null ? "" : s.namespace,
                    !blank(s.token), !blank(s.caCertFile));
        }
        AppProperties.Crypto.Vault v = properties.getCrypto().getVault();
        if (v != null && !blank(v.getAddress())) {
            return new VaultConnectionInfo(v.getAddress().trim(), defaultIfBlank(v.getKeyName(), "nexora-kek"),
                    defaultIfBlank(v.getTransitMount(), "transit"), trimToEmpty(v.getNamespace()),
                    !blank(v.getToken()) || !blank(v.getTokenFile()), !blank(v.getCaCertFile()));
        }
        return null;
    }

    private KeyProvider requireDelegate() {
        KeyProvider current = this.delegate;
        if (current != null) {
            return current;
        }
        if (SOURCE_UI.equals(this.source) && this.storedSettings != null) {
            synchronized (this) {
                if (this.delegate != null) {
                    return this.delegate;
                }
                loadStoredSettings(true);
                if (this.delegate != null) {
                    return this.delegate;
                }
            }
        }
        throw new CryptoException("No key provider is configured. Connect Vault in Security or configure NEXORA_KEY_PROVIDER.");
    }

    @Override
    public String providerName() {
        KeyProvider current = delegate;
        return current == null ? "unconfigured" : current.providerName();
    }

    @Override
    public String activeKeyId() {
        KeyProvider current = delegate;
        return current == null ? null : current.activeKeyId();
    }

    @Override
    public List<String> availableKeyIds() {
        KeyProvider current = delegate;
        return current == null ? List.of() : current.availableKeyIds();
    }

    @Override
    public boolean supports(String keyId) {
        KeyProvider current = delegate;
        return current != null && current.supports(keyId);
    }

    @Override
    public WrappedKey wrap(byte[] plaintext, byte[] aad) {
        return requireDelegate().wrap(plaintext, aad);
    }

    @Override
    public byte[] unwrap(byte[] ciphertext, byte[] nonce, String keyId, byte[] aad) {
        return requireDelegate().unwrap(ciphertext, nonce, keyId, aad);
    }

    @Override
    public boolean isCurrentWrap(byte[] ciphertext, byte[] nonce, String keyId) {
        KeyProvider current = delegate;
        return current != null && current.isCurrentWrap(ciphertext, nonce, keyId);
    }

    @Override
    public void refreshActiveKey() {
        requireDelegate().refreshActiveKey();
    }

    private Path dataDir() {
        String configured = properties.getCrypto().getDataDir();
        String dir = configured == null || configured.isBlank() ? "./data" : configured.trim();
        return Path.of(dir).toAbsolutePath().normalize();
    }

    private static String normalizeMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "auto";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String safeMessage(RuntimeException e, String fallback) {
        String message = e == null ? null : e.getMessage();
        if (message == null || message.isBlank()) {
            message = fallback;
        }
        message = message.replaceAll("[\\r\\n]+", " ").trim();
        return message.length() > 300 ? message.substring(0, 300) : message;
    }

    public record VaultConnectionInfo(
            String address,
            String keyName,
            String transitMount,
            String namespace,
            boolean tokenConfigured,
            boolean caConfigured
    ) {
    }

    public static final class StoredSettings {
        public String provider = "vault";
        public String address = "";
        public String token = "";
        public String namespace = "";
        public String transitMount = "transit";
        public String keyName = "nexora-kek";
        public String caCertFile;
        public UUID configuredByUserId;
    }
}
