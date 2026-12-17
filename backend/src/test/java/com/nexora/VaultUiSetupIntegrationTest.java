package com.nexora;

import com.nexora.secrets.provider.KeyProviderManager;
import com.nexora.secrets.service.KeyManagementService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class VaultUiSetupIntegrationTest {

    private static final String VAULT_TOKEN = "ui-setup-token";
    private static final String VAULT_KEY = "nexora-kek";
    private static final Path DATA_DIR;
    private static final HttpServer VAULT;
    private static final int VAULT_PORT;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    static {
        try {
            DATA_DIR = Files.createTempDirectory("nexora-vault-ui-test-");
            VAULT = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            VAULT.createContext("/v1/transit/keys/" + VAULT_KEY, exchange -> {
                if (!authorized(exchange)) {
                    respond(exchange, 403, "{}");
                    return;
                }
                respond(exchange, 200, "{\"data\":{\"name\":\"" + VAULT_KEY + "\",\"latest_version\":1}}");
            });
            VAULT.createContext("/v1/transit/encrypt/" + VAULT_KEY, exchange -> {
                if (!authorized(exchange)) {
                    respond(exchange, 403, "{}");
                    return;
                }
                JsonNode req = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
                String ciphertext = "vault:v1:" + req.path("plaintext").asText();
                respond(exchange, 200, MAPPER.writeValueAsString(Map.of("data", Map.of("ciphertext", ciphertext))));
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
    static void cleanup() throws IOException {
        VAULT.stop(0);
        if (DATA_DIR != null && Files.exists(DATA_DIR)) {
            try (var paths = Files.walk(DATA_DIR)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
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

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("nexora_vault_ui_test")
            .withUsername("nexora")
            .withPassword("nexora_vault_ui_password");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("nexora.crypto.provider", () -> "auto");
        registry.add("nexora.crypto.data-dir", () -> DATA_DIR.toString());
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
    KeyProviderManager keyProviderManager;

    @Autowired
    KeyManagementService keyManagementService;

    private record Session(String cookie, String csrf, UUID userId, UUID orgId) {
    }

    private Session register(String email, String orgName) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(Map.of(
                                "name", "UI Owner", "email", email, "password", "Nexora!UiSetup2026",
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

    private JsonNode call(Session session, MockHttpServletRequestBuilder builder, Object body, int expectedStatus) throws Exception {
        builder.cookie(new Cookie("nexora_session", session.cookie()), new Cookie("nexora_csrf", session.csrf()))
                .header("X-CSRF-Token", session.csrf());
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(MAPPER.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(builder).andExpect(status().is(expectedStatus)).andReturn();
        String content = result.getResponse().getContentAsString();
        return content.isBlank() ? MAPPER.readTree("{}") : MAPPER.readTree(content);
    }

    private static Map<String, Object> vaultRequest(String token) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("address", "http://127.0.0.1:" + VAULT_PORT);
        body.put("keyName", VAULT_KEY);
        body.put("transitMount", "transit");
        body.put("namespace", "smoke-ns");
        body.put("token", token);
        body.put("caCertPem", "");
        return body;
    }

    @Test
    void administratorCanConnectVaultFromSecurityUiAndUseItForSecrets() throws Exception {
        String stamp = Long.toString(System.nanoTime());
        Session owner = register("ui-owner-" + stamp + "@example.test", "UI Setup Org " + stamp);

        JsonNode initial = call(owner, get("/api/v1/organizations/" + owner.orgId() + "/security"), null, 200);
        assertEquals("unconfigured", initial.path("keyProvider").asText());
        assertEquals("unconfigured", initial.path("keyProviderSource").asText());
        assertEquals("auto", initial.path("keyProviderMode").asText());
        assertTrue(initial.path("vaultEditable").asBoolean());
        assertTrue(initial.path("activeMasterKeyId").isMissingNode() || initial.path("activeMasterKeyId").isNull());
        assertTrue(initial.path("vaultConnection").isMissingNode() || initial.path("vaultConnection").isNull());

        // Invalid token is rejected and leaves the provider unconfigured.
        JsonNode bad = call(owner, put("/api/v1/organizations/" + owner.orgId() + "/security/key-provider/vault"),
                vaultRequest("wrong-token"), 400);
        assertEquals("VAULT_CONNECTION_FAILED", bad.path("error").path("code").asText());
        assertFalse(bad.toString().contains("wrong-token"));
        JsonNode still = call(owner, get("/api/v1/organizations/" + owner.orgId() + "/security"), null, 200);
        assertEquals("unconfigured", still.path("keyProvider").asText());

        // Connect Vault Transit from the UI endpoint.
        JsonNode connected = call(owner, put("/api/v1/organizations/" + owner.orgId() + "/security/key-provider/vault"),
                vaultRequest(VAULT_TOKEN), 200);
        assertEquals("vault", connected.path("keyProvider").asText());
        assertEquals("ui", connected.path("keyProviderSource").asText());
        assertEquals("vault:nexora-kek", connected.path("activeMasterKeyId").asText());
        assertTrue(connected.path("vaultEditable").asBoolean());
        assertEquals("http://127.0.0.1:" + VAULT_PORT, connected.path("vaultConnection").path("address").asText());
        assertEquals("nexora-kek", connected.path("vaultConnection").path("keyName").asText());
        assertEquals("transit", connected.path("vaultConnection").path("transitMount").asText());
        assertTrue(connected.path("vaultConnection").path("tokenConfigured").asBoolean());
        assertFalse(connected.path("vaultConnection").path("caConfigured").asBoolean());
        assertFalse(connected.toString().contains(VAULT_TOKEN));
        assertTrue(Files.isRegularFile(DATA_DIR.resolve("key-provider.json")));
        assertTrue(Files.isRegularFile(DATA_DIR.resolve("state-signing.key")));

        JsonNode project = call(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "UI Vault Project"), 201);
        UUID projectId = UUID.fromString(project.path("id").asText());
        JsonNode environment = call(owner, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Production", "type", "PRODUCTION", "accessMode", "RESTRICTED", "revealPolicy", "ADMINS"), 201);
        UUID envId = UUID.fromString(environment.path("id").asText());
        JsonNode variable = call(owner, post("/api/v1/environments/" + envId + "/variables"),
                Map.of("key", "UI_VAULT_SECRET", "value", "created-via-ui-vault", "isSecret", true), 201);
        UUID variableId = UUID.fromString(variable.path("id").asText());
        assertEquals("vault:nexora-kek", jdbc.queryForObject(
                "select kek_key_id from data_encryption_keys where organization_id = ? and status = 'ACTIVE'",
                String.class, owner.orgId()));
        String storedCiphertext = jdbc.queryForObject(
                "select encode(secret_ciphertext, 'escape') from environment_variables where id = ?", String.class, variableId);
        assertFalse(storedCiphertext.contains("created-via-ui-vault"));
        assertEquals("created-via-ui-vault", call(owner, post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"),
                null, 200).path("value").asText());

        // Blank token keeps the saved token; wrong token fails without replacing a working connection.
        JsonNode updated = call(owner, put("/api/v1/organizations/" + owner.orgId() + "/security/key-provider/vault"),
                vaultRequest(""), 200);
        assertTrue(updated.path("vaultConnection").path("tokenConfigured").asBoolean());
        JsonNode failedUpdate = call(owner, put("/api/v1/organizations/" + owner.orgId() + "/security/key-provider/vault"),
                vaultRequest("bad-token-again"), 400);
        assertEquals("VAULT_CONNECTION_FAILED", failedUpdate.path("error").path("code").asText());
        assertEquals("vault", call(owner, get("/api/v1/organizations/" + owner.orgId() + "/security"), null, 200)
                .path("keyProvider").asText());
        assertEquals("created-via-ui-vault", call(owner, post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"),
                null, 200).path("value").asText());

        // Simulate a backend restart: provider reloads saved UI settings and decrypts with Vault again.
        keyManagementService.evictAll();
        keyProviderManager.run(null);
        assertEquals("vault", keyProviderManager.providerName());
        assertEquals("ui", keyProviderManager.source());
        assertEquals("vault:nexora-kek", keyProviderManager.activeKeyId());
        assertEquals("created-via-ui-vault", call(owner, post("/api/v1/environments/" + envId + "/variables/" + variableId + "/reveal"),
                null, 200).path("value").asText());

        // Another organization owner cannot replace the instance-wide Vault connection.
        Session other = register("ui-other-" + stamp + "@example.test", "Other Org " + stamp);
        JsonNode denied = call(other, put("/api/v1/organizations/" + other.orgId() + "/security/key-provider/vault"),
                vaultRequest(VAULT_TOKEN), 403);
        assertEquals("KEY_PROVIDER_ADMIN_REQUIRED", denied.path("error").path("code").asText());
        JsonNode otherOverview = call(other, get("/api/v1/organizations/" + other.orgId() + "/security"), null, 200);
        assertFalse(otherOverview.path("vaultEditable").asBoolean());
        assertNotNull(otherOverview.path("vaultConnection"));
    }
}
