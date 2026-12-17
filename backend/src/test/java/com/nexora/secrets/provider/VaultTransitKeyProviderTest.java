package com.nexora.secrets.provider;

import com.nexora.common.config.AppProperties;
import com.nexora.secrets.exception.CryptoException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VaultTransitKeyProviderTest {

    private static final String TOKEN = "vault-test-token";
    private static final String NAMESPACE = "team-alpha";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private String address;
    private final AtomicInteger latestVersion = new AtomicInteger(3);
    private final AtomicReference<String> lastToken = new AtomicReference<>();
    private final AtomicReference<String> lastNamespace = new AtomicReference<>();

    @BeforeEach
    void startMockVault() throws IOException {
        latestVersion.set(3);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/transit/keys/nexora-kek", exchange -> {
            if (!authorized(exchange)) {
                respond(exchange, 403, "{\"errors\":[\"permission denied\"]}");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod())) {
                respond(exchange, 200, "{\"data\":{\"name\":\"nexora-kek\",\"latest_version\":" + latestVersion.get() + "}}");
            } else {
                respond(exchange, 405, "{}");
            }
        });
        server.createContext("/v1/transit/encrypt/nexora-kek", exchange -> {
            if (!authorized(exchange)) {
                respond(exchange, 403, "{\"errors\":[\"permission denied\"]}");
                return;
            }
            JsonNode req = objectMapper.readTree(exchange.getRequestBody().readAllBytes());
            byte[] plain = Base64.getDecoder().decode(req.path("plaintext").asText());
            String ciphertext = "vault:v" + latestVersion.get() + ":" + Base64.getEncoder().encodeToString(plain);
            respond(exchange, 200, objectMapper.writeValueAsString(Map.of("data", Map.of("ciphertext", ciphertext))));
        });
        server.createContext("/v1/transit/decrypt/nexora-kek", exchange -> {
            if (!authorized(exchange)) {
                respond(exchange, 403, "{\"errors\":[\"permission denied\"]}");
                return;
            }
            JsonNode req = objectMapper.readTree(exchange.getRequestBody().readAllBytes());
            String ciphertext = req.path("ciphertext").asText();
            int prefixEnd = vaultPrefixEnd(ciphertext);
            if (prefixEnd < 0) {
                respond(exchange, 400, "{\"errors\":[\"invalid ciphertext\"]}");
                return;
            }
            String plaintext = ciphertext.substring(prefixEnd);
            respond(exchange, 200, objectMapper.writeValueAsString(Map.of("data", Map.of("plaintext", plaintext))));
        });
        server.createContext("/v1/transit/keys/missing-key", exchange -> respond(exchange, 404, "{}"));
        server.createContext("/v1/transit/encrypt/missing-key", exchange -> respond(exchange, 500, "{}"));
        server.start();
        address = "http://127.0.0.1:" + server.getAddress().getPort();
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

    @AfterEach
    void stopMockVault() {
        if (server != null) {
            server.stop(0);
        }
    }

    private boolean authorized(HttpExchange exchange) {
        String token = exchange.getRequestHeaders().getFirst("X-Vault-Token");
        String namespace = exchange.getRequestHeaders().getFirst("X-Vault-Namespace");
        lastToken.set(token);
        lastNamespace.set(namespace);
        return TOKEN.equals(token);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private AppProperties.Crypto.Vault config(String keyName) {
        AppProperties.Crypto.Vault config = new AppProperties.Crypto.Vault();
        config.setAddress(address + "/");
        config.setToken(TOKEN);
        config.setNamespace(NAMESPACE);
        config.setKeyName(keyName);
        config.setTimeoutSeconds(5);
        return config;
    }

    @Test
    void wrapsAndUnwrapsThroughVaultTransitWithAadBinding() {
        VaultTransitKeyProvider provider = new VaultTransitKeyProvider(config("nexora-kek"), objectMapper);
        provider.validate();
        assertEquals("vault", provider.providerName());
        assertEquals("vault:nexora-kek", provider.activeKeyId());
        assertEquals(java.util.List.of("vault:nexora-kek"), provider.availableKeyIds());
        assertTrue(provider.supports("vault:nexora-kek"));
        assertTrue(provider.supports("vault:old-key"));
        assertFalse(provider.supports("mk-1"));
        assertFalse(provider.supports("vault:bad key!"));
        assertEquals(TOKEN, lastToken.get());
        assertEquals(NAMESPACE, lastNamespace.get());

        byte[] dek = new byte[32];
        for (int i = 0; i < dek.length; i++) {
            dek[i] = (byte) i;
        }
        byte[] aad = "nexora:dek:org-1".getBytes(StandardCharsets.UTF_8);

        KeyProvider.WrappedKey wrapped = provider.wrap(dek, aad);
        assertTrue(provider.isCurrentWrap(wrapped.ciphertext(), wrapped.nonce(), wrapped.keyId()));
        assertEquals("vault:nexora-kek", wrapped.keyId());
        assertEquals(0, wrapped.nonce().length);
        String ciphertext = new String(wrapped.ciphertext(), StandardCharsets.UTF_8);
        assertTrue(ciphertext.startsWith("vault:v3:"));
        assertFalse(ciphertext.contains(Base64.getEncoder().encodeToString(dek)), "mock vault should not expose the DEK as clear text in ciphertext");

        byte[] unwrapped = provider.unwrap(wrapped.ciphertext(), wrapped.nonce(), wrapped.keyId(), aad);
        assertArrayEquals(dek, unwrapped);
        Arrays.fill(unwrapped, (byte) 0);

        // Wrong AAD must fail after Vault decrypt (AAD envelope mismatch).
        assertThrows(CryptoException.class, () -> provider.unwrap(wrapped.ciphertext(), wrapped.nonce(), wrapped.keyId(),
                "nexora:dek:other-org".getBytes(StandardCharsets.UTF_8)));
        // Invalid wrapped payloads fail closed.
        assertThrows(CryptoException.class, () -> provider.unwrap(new byte[0], new byte[0], "vault:nexora-kek", aad));
        assertThrows(CryptoException.class, () -> provider.unwrap("not-a-vault-ciphertext".getBytes(StandardCharsets.UTF_8), new byte[0], "vault:nexora-kek", aad));
        assertThrows(CryptoException.class, () -> provider.unwrap(wrapped.ciphertext(), wrapped.nonce(), "local-mk", aad));
    }

    @Test
    void detectsOlderTransitKeyVersionForRewrap() {
        latestVersion.set(3);
        VaultTransitKeyProvider provider = new VaultTransitKeyProvider(config("nexora-kek"), objectMapper);
        provider.validate();
        byte[] data = new byte[32];
        Arrays.fill(data, (byte) 4);
        KeyProvider.WrappedKey version3 = provider.wrap(data, "ctx".getBytes(StandardCharsets.UTF_8));
        assertTrue(new String(version3.ciphertext(), StandardCharsets.UTF_8).startsWith("vault:v3:"));
        assertTrue(provider.isCurrentWrap(version3.ciphertext(), version3.nonce(), provider.activeKeyId()));
        assertFalse(provider.isCurrentWrap(version3.ciphertext(), version3.nonce(), "vault:other-key"));
        assertFalse(provider.isCurrentWrap("not-vault".getBytes(StandardCharsets.UTF_8), new byte[0], provider.activeKeyId()));
        assertFalse(provider.isCurrentWrap(null, new byte[0], provider.activeKeyId()));

        // Operator rotates Transit key; re-wrap pass refreshes metadata once.
        latestVersion.set(4);
        provider.refreshActiveKey();
        assertFalse(provider.isCurrentWrap(version3.ciphertext(), version3.nonce(), provider.activeKeyId()));
        KeyProvider.WrappedKey version4 = provider.wrap(data, "ctx".getBytes(StandardCharsets.UTF_8));
        assertTrue(new String(version4.ciphertext(), StandardCharsets.UTF_8).startsWith("vault:v4:"));
        assertTrue(provider.isCurrentWrap(version4.ciphertext(), version4.nonce(), provider.activeKeyId()));
        // Old-version ciphertext is still unwrappable.
        assertArrayEquals(data, provider.unwrap(version3.ciphertext(), version3.nonce(), provider.activeKeyId(),
                "ctx".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void rejectsBadConfigurationAndUnavailableKeyAtStartup() {
        AppProperties.Crypto.Vault bad = config("nexora-kek");
        bad.setToken("wrong-token");
        assertThrows(IllegalStateException.class, () -> new VaultTransitKeyProvider(bad, objectMapper).validate());

        assertThrows(IllegalStateException.class, () -> new VaultTransitKeyProvider(config("missing-key"), objectMapper).validate());
        assertThrows(IllegalArgumentException.class, () -> new VaultTransitKeyProvider(config("bad key!"), objectMapper));
        AppProperties.Crypto.Vault badAddress = config("nexora-kek");
        badAddress.setAddress("ftp://vault.example.com");
        assertThrows(IllegalArgumentException.class, () -> new VaultTransitKeyProvider(badAddress, objectMapper));
        AppProperties.Crypto.Vault noAddress = config("nexora-kek");
        noAddress.setAddress("");
        assertThrows(IllegalArgumentException.class, () -> new VaultTransitKeyProvider(noAddress, objectMapper));
    }
}
