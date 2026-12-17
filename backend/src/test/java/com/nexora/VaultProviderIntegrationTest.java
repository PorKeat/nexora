package com.nexora;

import com.nexora.secrets.config.MasterKeyRing;
import com.nexora.secrets.entity.DataEncryptionKey;
import com.nexora.secrets.exception.CryptoException;
import com.nexora.secrets.provider.KeyProvider;
import com.nexora.secrets.provider.LocalKeyProvider;
import com.nexora.secrets.repository.DataEncryptionKeyRepository;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class VaultProviderIntegrationTest {

    private static final String VAULT_TOKEN = "vault-integration-token";
    private static final String VAULT_KEY = "nexora-kek";
    private static final HttpServer VAULT;
    private static final int VAULT_PORT;
    private static final String STATE_KEY_B64;
    private static final String LEGACY_KEY_B64;
    private static final AtomicInteger LATEST_VERSION = new AtomicInteger(1);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    static {
        byte[] stateKey = new byte[32];
        new SecureRandom().nextBytes(stateKey);
        STATE_KEY_B64 = Base64.getEncoder().encodeToString(stateKey);
        byte[] legacyKey = new byte[32];
        Arrays.fill(legacyKey, (byte) 9);
        LEGACY_KEY_B64 = Base64.getEncoder().encodeToString(legacyKey);
        try {
            VAULT = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            VAULT.createContext("/v1/transit/keys/" + VAULT_KEY, exchange -> {
                if (!authorized(exchange)) {
                    respond(exchange, 403, "{}");
                    return;
                }
                respond(exchange, 200, "{\"data\":{\"name\":\"" + VAULT_KEY + "\",\"latest_version\":" + LATEST_VERSION.get() + "}}");
            });
            VAULT.createContext("/v1/transit/encrypt/" + VAULT_KEY, exchange -> {
                if (!authorized(exchange)) {
                    respond(exchange, 403, "{}");
                    return;
                }
                JsonNode req = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
                String ciphertext = "vault:v" + LATEST_VERSION.get() + ":" + req.path("plaintext").asText();
                respond(exchange, 200, MAPPER.writeValueAsString(Map.of("data", Map.of("ciphertext", ciphertext, "key_version", LATEST_VERSION.get()))));
            });
            VAULT.createContext("/v1/transit/decrypt/" + VAULT_KEY, exchange -> {
                if (!authorized(exchange)) {
                    respond(exchange, 403, "{}");
                    return;
                }
                JsonNode req = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
                String ciphertext = req.path("ciphertext").asText();
                int prefixEnd = vaultPrefixEnd(ciphertext);
                if (prefixEnd < 0) {
                    respond(exchange, 400, "{}");
                    return;
                }
                respond(exchange, 200, MAPPER.writeValueAsString(Map.of("data", Map.of("plaintext", ciphertext.substring(prefixEnd)))));
            });
            VAULT.start();
            VAULT_PORT = VAULT.getAddress().getPort();
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @AfterAll
    static void stopVault() {
        VAULT.stop(0);
    }

    @BeforeEach
    void resetVaultKeyVersion() {
        LATEST_VERSION.set(1);
    }

    private static int vaultPrefixEnd(String ciphertext) {
        if (ciphertext == null || !ciphertext.startsWith("vault:v")) {
            return -1;
        }
        int colon = ciphertext.indexOf(':', "vault:v".length());
        if (colon <= "vault:v".length()) {
            return -1;
        }
        for (int i = "vault:v".length(); i < colon; i++) {
            if (!Character.isDigit(ciphertext.charAt(i))) {
                return -1;
            }
        }
        return colon + 1;
    }

    private static boolean authorized(HttpExchange exchange) {
        return VAULT_TOKEN.equals(exchange.getRequestHeaders().getFirst("X-Vault-Token"));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("nexora_vault_test")
            .withUsername("nexora")
            .withPassword("nexora_vault_password");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        // Vault Transit is the active KEK provider. A legacy local key is configured
        // only so pre-existing locally-wrapped DEKs/MFA rows stay readable during migration.
        registry.add("nexora.crypto.provider", () -> "vault");
        registry.add("nexora.crypto.master-key", () -> LEGACY_KEY_B64);
        registry.add("nexora.crypto.master-key-id", () -> "mk-1");
        registry.add("nexora.crypto.vault.address", () -> "http://127.0.0.1:" + VAULT_PORT);
        registry.add("nexora.crypto.vault.token", () -> VAULT_TOKEN);
        registry.add("nexora.crypto.vault.key-name", () -> VAULT_KEY);
        registry.add("nexora.crypto.state-signing-key", () -> STATE_KEY_B64);
        registry.add("nexora.cookies.secure", () -> "false");
        registry.add("nexora.rate-limit.auth-per-5-minutes", () -> "100000");
        registry.add("nexora.rate-limit.password-reset-per-15-minutes", () -> "100000");
        registry.add("nexora.rate-limit.sync-mutations-per-minute", () -> "100000");
        registry.add("nexora.rate-limit.mutations-per-minute", () -> "100000");
        registry.add("nexora.rate-limit.reads-per-minute", () -> "1000000");
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    EnvelopeCryptoService crypto;

    @Autowired
    MasterKeyRing masterKeyRing;

    @Autowired
    DataEncryptionKeyRepository dekRepository;

    private record Session(String cookie, String csrf, UUID userId, UUID orgId) {
    }

    private Session register(String email, String orgName) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of(
                                "name", "Vault Owner", "email", email, "password", "Nexora!Vault2026",
                                "organizationName", orgName))))
                .andExpect(status().isCreated()).andReturn();
        String cookie = null;
        String csrf = null;
        for (String setCookie : result.getResponse().getHeaders("Set-Cookie")) {
            if (setCookie.startsWith("nexora_session=")) {
                cookie = setCookie.substring("nexora_session=".length(), setCookie.indexOf(';'));
            }
            if (setCookie.startsWith("nexora_csrf=")) {
                csrf = setCookie.substring("nexora_csrf=".length(), setCookie.indexOf(';'));
            }
        }
        JsonNode body = MAPPER.readTree(result.getResponse().getContentAsString());
        return new Session(cookie, csrf, UUID.fromString(body.path("user").path("id").asText()),
                UUID.fromString(body.path("organizations").get(0).path("id").asText()));
    }

    private JsonNode call(Session session, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                          Object body, int expectedStatus) throws Exception {
        builder.cookie(new Cookie("nexora_session", session.cookie()), new Cookie("nexora_csrf", session.csrf()))
                .header("X-CSRF-Token", session.csrf());
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(MAPPER.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(builder).andExpect(status().is(expectedStatus)).andReturn();
        String content = result.getResponse().getContentAsString();
        return content.isBlank() ? MAPPER.readTree("{}") : MAPPER.readTree(content);
    }

    @Test
    void vaultTransitWrapsDeksAndMfaSecretsEndToEnd() throws Exception {
        String stamp = Long.toString(System.nanoTime());
        Session owner = register("vault-" + stamp + "@example.test", "Vault Org " + stamp);

        JsonNode project = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Vault Project"), 201);
        UUID projectId = UUID.fromString(project.path("id").asText());
        JsonNode environment = call(owner, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Production", "type", "PRODUCTION", "accessMode", "RESTRICTED", "revealPolicy", "ADMINS"), 201);
        UUID envId = UUID.fromString(environment.path("id").asText());

        JsonNode variable = call(owner, post("/api/v1/environments/" + envId + "/variables"),
                Map.of("key", "VAULT_SECRET", "value", "vault-secret-value-1", "isSecret", true), 201);
        UUID variableId = UUID.fromString(variable.path("id").asText());
        assertTrue(variable.path("value").isMissingNode() || variable.path("value").isNull());

        // DEK row is wrapped by Vault Transit; the DEK itself still protects AES-256-GCM data ciphertext.
        Map<String, Object> dekRow = jdbc.queryForMap(
                "select id, kek_key_id, octet_length(wrapped_key) as wrapped_len, octet_length(wrap_nonce) as nonce_len from data_encryption_keys where organization_id = ?",
                owner.orgId());
        UUID oldDekId = (UUID) dekRow.get("id");
        assertEquals("vault:nexora-kek", dekRow.get("kek_key_id"));
        assertEquals(0, ((Number) dekRow.get("nonce_len")).intValue());
        assertTrue(((Number) dekRow.get("wrapped_len")).intValue() > 0);
        String storedCiphertext = jdbc.queryForObject(
                "select encode(secret_ciphertext, 'escape') from environment_variables where id = ?", String.class, variableId);
        assertFalse(storedCiphertext.contains("vault-secret-value-1"));

        JsonNode revealed = call(owner, post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"), null, 200);
        assertEquals("vault-secret-value-1", revealed.path("value").asText());

        JsonNode overview = call(owner, get("/api/v1/organizations/" + owner.orgId() + "/security"), null, 200);
        assertEquals("vault", overview.path("keyProvider").asText());
        assertEquals("vault:nexora-kek", overview.path("activeMasterKeyId").asText());
        assertEquals("vault:nexora-kek", overview.path("activeDek").path("kekKeyId").asText());
        assertEquals("env-vault", overview.path("keyProviderSource").asText());
        assertFalse(overview.path("vaultEditable").asBoolean());
        assertEquals("nexora-kek", overview.path("vaultConnection").path("keyName").asText());
        assertTrue(overview.path("vaultConnection").path("tokenConfigured").asBoolean());
        assertEquals(1, overview.path("liveSecrets").asLong());
        assertFalse(overview.toString().contains("vault-secret-value-1"));
        assertFalse(overview.toString().contains("vault-integration-token"));

        // Rotate the DEK: the replacement DEK is wrapped by Vault; data and reveal keep working.
        JsonNode rotated = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/security/rotate-dek"), null, 200);
        UUID newDekId = UUID.fromString(rotated.path("newDekId").asText());
        assertNotEquals(oldDekId, newDekId);
        assertEquals("vault:nexora-kek", rotated.path("activeMasterKeyId").asText());
        assertEquals(1, rotated.path("liveSecretsReEncrypted").asInt());
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from data_encryption_keys where organization_id = ? and kek_key_id <> 'vault:nexora-kek'",
                Integer.class, owner.orgId()));
        assertEquals("vault-secret-value-1", call(owner, post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"), null, 200).path("value").asText());

        JsonNode rewrap = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/security/rewrap-deks"), null, 200);
        assertEquals("vault:nexora-kek", rewrap.path("activeMasterKeyId").asText());
        assertEquals(0, rewrap.path("deksRewrapped").asInt());
        assertEquals(2, rewrap.path("deksAlreadyUnderActiveKey").asInt());

        // Direct KEK-backed values (MFA secrets) also use Vault Transit and bind AAD.
        EnvelopeCryptoService.DirectCiphertext encrypted = crypto.encryptWithKek("nexora:mfa:user-1", "JBSWY3DPEHPK3PXP");
        assertEquals("vault:nexora-kek", encrypted.kekId());
        assertEquals(0, encrypted.nonce().length);
        assertTrue(new String(encrypted.ciphertext(), StandardCharsets.UTF_8).startsWith("vault:v1:"));
        assertEquals("JBSWY3DPEHPK3PXP", crypto.decryptWithKek("nexora:mfa:user-1", encrypted.ciphertext(), encrypted.nonce(), encrypted.kekId()));
        assertThrows(CryptoException.class, () -> crypto.decryptWithKek("nexora:mfa:user-2",
                encrypted.ciphertext(), encrypted.nonce(), encrypted.kekId()));
    }

    @Test
    void migratesLegacyLocalDeksAndMfaSecretsToVaultByRewrapping() throws Exception {
        String stamp = Long.toString(System.nanoTime());
        Session owner = register("migrate-" + stamp + "@example.test", "Migrate Org " + stamp);

        JsonNode project = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Legacy Project"), 201);
        UUID projectId = UUID.fromString(project.path("id").asText());
        JsonNode environment = call(owner, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Production", "type", "PRODUCTION", "accessMode", "RESTRICTED", "revealPolicy", "ADMINS"), 201);
        UUID envId = UUID.fromString(environment.path("id").asText());

        // Seed a pre-migration ACTIVE DEK wrapped by the legacy local KEK ("mk-1").
        LocalKeyProvider legacy = new LocalKeyProvider(masterKeyRing);
        assertEquals("mk-1", legacy.activeKeyId());
        byte[] rawLegacyDek = new byte[32];
        new SecureRandom().nextBytes(rawLegacyDek);
        KeyProvider.WrappedKey wrapped = legacy.wrap(rawLegacyDek, ("nexora:dek:" + owner.orgId()).getBytes(StandardCharsets.UTF_8));
        Arrays.fill(rawLegacyDek, (byte) 0);
        assertEquals("mk-1", wrapped.keyId());
        assertEquals(12, wrapped.nonce().length);
        DataEncryptionKey row = new DataEncryptionKey();
        row.setId(UUID.randomUUID());
        row.setOrganizationId(owner.orgId());
        row.setKekKeyId(wrapped.keyId());
        row.setWrappedKey(wrapped.ciphertext());
        row.setWrapNonce(wrapped.nonce());
        row.setStatus(DataEncryptionKey.ACTIVE);
        row.setCreatedAt(Instant.now());
        dekRepository.saveAndFlush(row);

        // Writes and reveals work before migration via the composite provider's legacy local key.
        JsonNode variable = call(owner, post("/api/v1/environments/" + envId + "/variables"),
                Map.of("key", "LEGACY_SECRET", "value", "pre-migration-value", "isSecret", true), 201);
        UUID variableId = UUID.fromString(variable.path("id").asText());
        assertEquals("pre-migration-value", call(owner,
                post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"), null, 200).path("value").asText());

        // Seed a legacy local-KEK-encrypted MFA secret for the owner.
        KeyProvider.WrappedKey mfaWrapped = legacy.wrap("JBSWY3DPEHPK3PXP".getBytes(StandardCharsets.UTF_8),
                ("nexora:mfa:" + owner.userId()).getBytes(StandardCharsets.UTF_8));
        assertEquals("mk-1", mfaWrapped.keyId());
        jdbc.update("update users set mfa_enabled = true, mfa_secret_ciphertext = ?, mfa_secret_nonce = ?, mfa_kek_id = ? where id = ?",
                mfaWrapped.ciphertext(), mfaWrapped.nonce(), mfaWrapped.keyId(), owner.userId());

        // Existing re-wrap endpoint migrates the DEK and active MFA secret to Vault Transit.
        JsonNode rewrap = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/security/rewrap-deks"), null, 200);
        assertEquals("vault:nexora-kek", rewrap.path("activeMasterKeyId").asText());
        assertEquals(1, rewrap.path("deksRewrapped").asInt());
        assertEquals(0, rewrap.path("deksAlreadyUnderActiveKey").asInt());
        assertEquals(1, rewrap.path("mfaSecretsRewrapped").asInt());
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from data_encryption_keys where organization_id = ? and kek_key_id <> 'vault:nexora-kek'",
                Integer.class, owner.orgId()));

        Map<String, Object> mfa = jdbc.queryForMap(
                "select mfa_kek_id, mfa_secret_ciphertext, mfa_secret_nonce from users where id = ?", owner.userId());
        assertEquals("vault:nexora-kek", mfa.get("mfa_kek_id"));
        byte[] mfaCiphertext = (byte[]) mfa.get("mfa_secret_ciphertext");
        byte[] mfaNonce = (byte[]) mfa.get("mfa_secret_nonce");
        assertEquals(0, mfaNonce.length);
        assertTrue(new String(mfaCiphertext, StandardCharsets.UTF_8).startsWith("vault:v1:"));
        assertEquals("JBSWY3DPEHPK3PXP", crypto.decryptWithKek("nexora:mfa:" + owner.userId(),
                mfaCiphertext, mfaNonce, "vault:nexora-kek"));

        // Secret ciphertext is unchanged by the DEK re-wrap and remains readable; rotation keeps working.
        String ciphertextAfter = jdbc.queryForObject(
                "select encode(secret_ciphertext, 'escape') from environment_variables where id = ?", String.class, variableId);
        assertFalse(ciphertextAfter.contains("pre-migration-value"));
        assertEquals("pre-migration-value", call(owner,
                post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"), null, 200).path("value").asText());
        JsonNode rotated = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/security/rotate-dek"), null, 200);
        assertEquals("vault:nexora-kek", rotated.path("activeMasterKeyId").asText());
        assertEquals(1, rotated.path("liveSecretsReEncrypted").asInt());
        assertEquals("pre-migration-value", call(owner,
                post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"), null, 200).path("value").asText());
    }

    @Test
    void vaultKeyVersionRotationRewrapsDeksAndMfaSecrets() throws Exception {
        String stamp = Long.toString(System.nanoTime());
        Session owner = register("rotate-" + stamp + "@example.test", "Rotate Org " + stamp);

        JsonNode project = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Rotate Project"), 201);
        UUID projectId = UUID.fromString(project.path("id").asText());
        JsonNode environment = call(owner, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Production", "type", "PRODUCTION", "accessMode", "RESTRICTED", "revealPolicy", "ADMINS"), 201);
        UUID envId = UUID.fromString(environment.path("id").asText());

        JsonNode variable = call(owner, post("/api/v1/environments/" + envId + "/variables"),
                Map.of("key", "ROTATE_SECRET", "value", "rotate-me-value", "isSecret", true), 201);
        UUID variableId = UUID.fromString(variable.path("id").asText());
        assertEquals("vault:v1:", jdbc.queryForObject(
                "select substring(convert_from(wrapped_key, 'UTF8') from '^vault:v[0-9]+:') from data_encryption_keys where organization_id = ? and status = 'ACTIVE'",
                String.class, owner.orgId()));

        // Store a v1 Transit-wrapped MFA secret for the owner.
        EnvelopeCryptoService.DirectCiphertext mfaV1 = crypto.encryptWithKek("nexora:mfa:" + owner.userId(), "JBSWY3DPEHPK3PXP");
        assertTrue(new String(mfaV1.ciphertext(), StandardCharsets.UTF_8).startsWith("vault:v1:"));
        jdbc.update("update users set mfa_enabled = true, mfa_secret_ciphertext = ?, mfa_secret_nonce = ?, mfa_kek_id = ? where id = ?",
                mfaV1.ciphertext(), mfaV1.nonce(), mfaV1.kekId(), owner.userId());

        // Simulate `vault write -f transit/keys/nexora-kek/rotate` (latest version becomes 2).
        LATEST_VERSION.set(2);
        JsonNode rewrap = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/security/rewrap-deks"), null, 200);
        assertEquals("vault:nexora-kek", rewrap.path("activeMasterKeyId").asText());
        assertEquals(1, rewrap.path("deksChecked").asInt());
        assertEquals(1, rewrap.path("deksRewrapped").asInt());
        assertEquals(0, rewrap.path("deksAlreadyUnderActiveKey").asInt());
        assertEquals(1, rewrap.path("mfaSecretsRewrapped").asInt());
        assertEquals("vault:v2:", jdbc.queryForObject(
                "select substring(convert_from(wrapped_key, 'UTF8') from '^vault:v[0-9]+:') from data_encryption_keys where organization_id = ? and status = 'ACTIVE'",
                String.class, owner.orgId()));
        String mfaAfter = jdbc.queryForObject(
                "select convert_from(mfa_secret_ciphertext, 'UTF8') from users where id = ?", String.class, owner.userId());
        assertTrue(mfaAfter.startsWith("vault:v2:"));
        assertEquals("JBSWY3DPEHPK3PXP", crypto.decryptWithKek("nexora:mfa:" + owner.userId(),
                mfaAfter.getBytes(StandardCharsets.UTF_8), new byte[0], "vault:nexora-kek"));

        // A second pass is idempotent: everything is now on the latest key version.
        JsonNode again = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/security/rewrap-deks"), null, 200);
        assertEquals(0, again.path("deksRewrapped").asInt());
        assertEquals(1, again.path("deksAlreadyUnderActiveKey").asInt());
        assertEquals(0, again.path("mfaSecretsRewrapped").asInt());
        assertEquals("rotate-me-value", call(owner,
                post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"), null, 200).path("value").asText());
    }
}
