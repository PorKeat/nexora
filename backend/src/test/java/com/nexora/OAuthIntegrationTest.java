package com.nexora;

import com.nexora.common.config.AppProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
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
import java.net.URI;
import org.apache.commons.codec.binary.Base32;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class OAuthIntegrationTest {

    private static final String MASTER_KEY_B64;
    private static final HttpServer MOCK_PROVIDER;
    private static final int MOCK_PORT;
    private static final AtomicReference<String> LAST_GOOGLE_TOKEN_FORM = new AtomicReference<>();
    private static final AtomicReference<String> LAST_GITHUB_TOKEN_FORM = new AtomicReference<>();

    static {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        MASTER_KEY_B64 = Base64.getEncoder().encodeToString(key);
        try {
            MOCK_PROVIDER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            MOCK_PROVIDER.createContext("/google/token", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                LAST_GOOGLE_TOKEN_FORM.set(body);
                Map<String, String> form = parseForm(body);
                if ("google-new-code".equals(form.get("code")) || "google-link-code".equals(form.get("code"))) {
                    respond(exchange, 200, "{\"access_token\":\"" + form.get("code") + "\",\"token_type\":\"Bearer\"}");
                } else {
                    respond(exchange, 400, "{\"error\":\"invalid_grant\"}");
                }
            });
            MOCK_PROVIDER.createContext("/google/userinfo", exchange -> {
                String user = bearer(exchange);
                if ("google-new-code".equals(user)) {
                    respond(exchange, 200, """
                            {"sub":"google-sub-100","email":"oauth.google@example.test","email_verified":true,"name":"Google User"}
                            """);
                } else if ("google-link-code".equals(user)) {
                    respond(exchange, 200, """
                            {"sub":"google-sub-200","email":"oauth.link@example.test","email_verified":true,"name":"Google Linked"}
                            """);
                } else {
                    respond(exchange, 401, "{}");
                }
            });
            MOCK_PROVIDER.createContext("/github/token", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                LAST_GITHUB_TOKEN_FORM.set(body);
                Map<String, String> form = parseForm(body);
                if ("github-good-code".equals(form.get("code")) || "github-noemail-code".equals(form.get("code"))) {
                    respond(exchange, 200, "{\"access_token\":\"" + form.get("code") + "\",\"token_type\":\"bearer\",\"scope\":\"user:email\"}");
                } else {
                    respond(exchange, 400, "{\"error\":\"bad_verification_code\"}");
                }
            });
            MOCK_PROVIDER.createContext("/github/user", exchange -> {
                String user = bearer(exchange);
                if ("github-good-code".equals(user)) {
                    respond(exchange, 200, "{\"id\":98765,\"login\":\"octo\",\"name\":\"Octo Cat\",\"email\":null}");
                } else if ("github-noemail-code".equals(user)) {
                    respond(exchange, 200, "{\"id\":55555,\"login\":\"private\",\"name\":\"Private User\",\"email\":\"hidden@example.test\"}");
                } else {
                    respond(exchange, 401, "{}");
                }
            });
            MOCK_PROVIDER.createContext("/github/emails", exchange -> {
                String user = bearer(exchange);
                if ("github-good-code".equals(user)) {
                    respond(exchange, 200, """
                            [
                              {"email":"primary-unverified@example.test","primary":true,"verified":false},
                              {"email":"octo@example.test","primary":false,"verified":true},
                              {"email":"other@example.test","primary":false,"verified":true}
                            ]
                            """);
                } else if ("github-noemail-code".equals(user)) {
                    respond(exchange, 200, """
                            [{"email":"unverified@example.test","primary":true,"verified":false}]
                            """);
                } else {
                    respond(exchange, 401, "{}");
                }
            });
            MOCK_PROVIDER.start();
            MOCK_PORT = MOCK_PROVIDER.getAddress().getPort();
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("nexora_oauth_test")
            .withUsername("nexora")
            .withPassword("nexora_oauth_password");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("nexora.crypto.master-key", () -> MASTER_KEY_B64);
        registry.add("nexora.crypto.master-key-id", () -> "mk-test-1");
        registry.add("nexora.crypto.active-master-key-id", () -> "mk-test-1");
        registry.add("nexora.cookies.secure", () -> "false");
        registry.add("nexora.auth.local-enabled", () -> "true");
        registry.add("nexora.auth.oauth.google.client-id", () -> "google-client-id");
        registry.add("nexora.auth.oauth.google.client-secret", () -> "google-client-secret");
        registry.add("nexora.auth.oauth.google.authorization-uri", () -> "http://127.0.0.1:" + MOCK_PORT + "/google/authorize");
        registry.add("nexora.auth.oauth.google.token-uri", () -> "http://127.0.0.1:" + MOCK_PORT + "/google/token");
        registry.add("nexora.auth.oauth.google.user-info-uri", () -> "http://127.0.0.1:" + MOCK_PORT + "/google/userinfo");
        registry.add("nexora.auth.oauth.github.client-id", () -> "github-client-id");
        registry.add("nexora.auth.oauth.github.client-secret", () -> "github-client-secret");
        registry.add("nexora.auth.oauth.github.authorization-uri", () -> "http://127.0.0.1:" + MOCK_PORT + "/github/authorize");
        registry.add("nexora.auth.oauth.github.token-uri", () -> "http://127.0.0.1:" + MOCK_PORT + "/github/token");
        registry.add("nexora.auth.oauth.github.user-info-uri", () -> "http://127.0.0.1:" + MOCK_PORT + "/github/user");
        registry.add("nexora.auth.oauth.github.emails-uri", () -> "http://127.0.0.1:" + MOCK_PORT + "/github/emails");
        registry.add("nexora.rate-limit.enabled", () -> "false");
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AppProperties properties;

    private record Start(String location, String state, String rawStateCookie) {
    }

    private record Callback(int status, String location, String sessionCookie, List<String> setCookies) {
    }

    @Test
    void providersEndpointReflectsConfiguration() throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/auth/oauth2/providers"))
                .andExpect(status().isOk()).andReturn();
        JsonNode body = json(result);
        assertTrue(body.path("localEnabled").asBoolean());
        assertTrue(body.path("google").asBoolean());
        assertTrue(body.path("github").asBoolean());
    }

    @Test
    void googleOAuthCreatesAccountLogsInAndReusesIdentity() throws Exception {
        Start start = start("google", "/app");
        assertTrue(start.location().startsWith("http://127.0.0.1:" + MOCK_PORT + "/google/authorize?"));
        URI authUri = URI.create(start.location());
        Map<String, String> query = parseForm(authUri.getRawQuery());
        assertEquals("google-client-id", query.get("client_id"));
        assertEquals("http://localhost:3000/api/v1/auth/oauth2/callback/google", query.get("redirect_uri"));
        assertEquals("openid email profile", query.get("scope"));
        assertEquals("S256", query.get("code_challenge_method"));
        assertNotNull(query.get("code_challenge"));
        assertTrue(start.rawStateCookie().contains("HttpOnly"));
        assertTrue(start.rawStateCookie().contains("SameSite=Lax"));
        assertTrue(start.rawStateCookie().contains("Path=/api/v1/auth/oauth2"));

        // PKCE verifier stored in the signed state cookie matches the code_challenge.
        String rawState = start.rawStateCookie();
        String cookieValue = rawState.substring(rawState.indexOf('=') + 1, rawState.indexOf(';'));
        String[] stateParts = cookieValue.split("\\.", 2);
        assertEquals(2, stateParts.length);
        JsonNode statePayload = objectMapper.readTree(new String(Base64.getUrlDecoder().decode(stateParts[0]), StandardCharsets.UTF_8));
        String verifier = statePayload.path("codeVerifier").asText();
        assertFalse(verifier.isBlank());
        assertEquals(query.get("code_challenge"), base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8))));

        Callback callback = callback("google", "google-new-code", start.state(), start.rawStateCookie());
        assertEquals("http://localhost:3000/app", callback.location());
        assertNotNull(callback.sessionCookie());
        assertTrue(callback.setCookies().stream().anyMatch(c -> c.startsWith("nexora_oauth_state=;") && c.contains("Max-Age=0")));
        assertTrue(callback.setCookies().stream().anyMatch(c -> c.startsWith("nexora_csrf=")));

        Map<String, String> tokenForm = parseForm(LAST_GOOGLE_TOKEN_FORM.get());
        assertEquals("google-client-id", tokenForm.get("client_id"));
        assertEquals("google-client-secret", tokenForm.get("client_secret"));
        assertEquals("google-new-code", tokenForm.get("code"));
        assertEquals("authorization_code", tokenForm.get("grant_type"));
        assertEquals("http://localhost:3000/api/v1/auth/oauth2/callback/google", tokenForm.get("redirect_uri"));
        assertEquals(verifier, tokenForm.get("code_verifier"));

        JsonNode me = me(callback.sessionCookie());
        String userId = me.path("user").path("id").asText();
        assertEquals("oauth.google@example.test", me.path("user").path("email").asText());
        assertEquals("Google User", me.path("user").path("name").asText());
        assertEquals(0, me.path("organizations").size());

        // An OAuth-created account has no guessable local password.
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "oauth.google@example.test", "password", "anything-password-123"))))
                .andExpect(status().isUnauthorized());

        // Second login with the same provider subject reuses the same user.
        Start second = start("google", "/app");
        Callback callback2 = callback("google", "google-new-code", second.state(), second.rawStateCookie());
        assertEquals("http://localhost:3000/app", callback2.location());
        assertEquals(userId, me(callback2.sessionCookie()).path("user").path("id").asText());
    }

    @Test
    void googleOAuthLinksExistingLocalAccountByVerifiedEmail() throws Exception {
        MvcResult registered = mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "oauth.link@example.test",
                                "name", "Local Name",
                                "password", "Nexora!OAuth2026",
                                "organizationName", "OAuth Link Org"))))
                .andExpect(status().isCreated()).andReturn();
        String session = cookieValue(registered, "nexora_session");
        String existingUserId = me(session).path("user").path("id").asText();

        Start start = start("google", "/app");
        Callback callback = callback("google", "google-link-code", start.state(), start.rawStateCookie());
        assertEquals(302, callback.status());
        JsonNode me = me(callback.sessionCookie());
        assertEquals(existingUserId, me.path("user").path("id").asText());
        assertEquals(1, me.path("organizations").size());
        assertEquals("OAuth Link Org", me.path("organizations").get(0).path("name").asText());

        // Once MFA is enabled, OAuth cannot bypass the local password + authenticator flow.
        String csrf = cookieValue(registered, "nexora_csrf");
        MvcResult setupResult = mvc.perform(post("/api/v1/auth/mfa/setup")
                        .cookie(new Cookie("nexora_session", session), new Cookie("nexora_csrf", csrf))
                        .header("X-CSRF-Token", csrf))
                .andExpect(status().isOk()).andReturn();
        String totpSecret = json(setupResult).path("secret").asText();
        String totpCode = totp(totpSecret, Instant.now().getEpochSecond() / 30);
        mvc.perform(post("/api/v1/auth/mfa/confirm")
                        .cookie(new Cookie("nexora_session", session), new Cookie("nexora_csrf", csrf))
                        .header("X-CSRF-Token", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("code", totpCode))))
                .andExpect(status().isOk());
        Start mfaLogin = start("google", "/app");
        Callback mfaCallback = callback("google", "google-link-code", mfaLogin.state(), mfaLogin.rawStateCookie());
        assertEquals("http://localhost:3000/login?oauthError=mfa_required", mfaCallback.location());
        assertNull(mfaCallback.sessionCookie());
    }

    @Test
    void githubOAuthUsesVerifiedEmailAndRejectsMissingVerifiedEmail() throws Exception {
        Start start = start("github", "/app");
        URI authUri = URI.create(start.location());
        Map<String, String> query = parseForm(authUri.getRawQuery());
        assertEquals("github-client-id", query.get("client_id"));
        assertEquals("read:user user:email", query.get("scope"));
        assertEquals("http://localhost:3000/api/v1/auth/oauth2/callback/github", query.get("redirect_uri"));

        Callback callback = callback("github", "github-good-code", start.state(), start.rawStateCookie());
        assertEquals("http://localhost:3000/app", callback.location());
        assertNotNull(callback.sessionCookie());
        Map<String, String> tokenForm = parseForm(LAST_GITHUB_TOKEN_FORM.get());
        assertEquals("github-client-secret", tokenForm.get("client_secret"));
        assertEquals("github-good-code", tokenForm.get("code"));
        JsonNode me = me(callback.sessionCookie());
        assertEquals("octo@example.test", me.path("user").path("email").asText());
        assertEquals("Octo Cat", me.path("user").path("name").asText());

        Start second = start("github", "/app");
        Callback noEmail = callback("github", "github-noemail-code", second.state(), second.rawStateCookie());
        assertEquals("http://localhost:3000/login?oauthError=email_unavailable", noEmail.location());
        assertNull(noEmail.sessionCookie());
    }

    @Test
    void oauthStateAndCallbackErrorsAreHandledSafely() throws Exception {
        // Missing state cookie.
        Start start = start("google", "/app");
        Callback noCookie = callback("google", "google-new-code", start.state(), null);
        assertEquals("http://localhost:3000/login?oauthError=invalid_state", noCookie.location());
        assertNull(noCookie.sessionCookie());

        // Mismatched state parameter.
        Callback badState = callback("google", "google-new-code", "wrong-state", start.rawStateCookie());
        assertEquals("http://localhost:3000/login?oauthError=invalid_state", badState.location());

        // Tampered state cookie.
        String rawCookie = start.rawStateCookie();
        String cookieVal = rawCookie.substring(rawCookie.indexOf('=') + 1, rawCookie.indexOf(';'));
        String tampered = "nexora_oauth_state=" + cookieVal.substring(0, cookieVal.length() - 2) + "xx; Path=/api/v1/auth/oauth2";
        Callback tamperedResult = callback("google", "google-new-code", start.state(), tampered);
        assertEquals("http://localhost:3000/login?oauthError=invalid_state", tamperedResult.location());

        // Provider denied consent.
        MvcResult denied = mvc.perform(get("/api/v1/auth/oauth2/callback/google?error=access_denied")
                        .cookie(new Cookie("nexora_oauth_state", start.state())))
                .andExpect(status().isFound()).andReturn();
        assertEquals("http://localhost:3000/login?oauthError=access_denied", denied.getResponse().getHeader("Location"));

        // Token exchange failure.
        Start third = start("google", "/app");
        Callback exchangeFailed = callback("google", "bad-code", third.state(), third.rawStateCookie());
        assertEquals("http://localhost:3000/login?oauthError=oauth_exchange_failed", exchangeFailed.location());
        assertNull(exchangeFailed.sessionCookie());

        // Unknown provider and unsafe next path fall back safely.
        MvcResult unknown = mvc.perform(get("/api/v1/auth/oauth2/unknown")).andExpect(status().isFound()).andReturn();
        assertEquals("http://localhost:3000/login?oauthError=provider_unavailable", unknown.getResponse().getHeader("Location"));

        MvcResult unsafeNext = mvc.perform(get("/api/v1/auth/oauth2/google").param("next", "https://evil.example/steal"))
                .andExpect(status().isFound()).andReturn();
        String stateCookie = cookieValue(unsafeNext, "nexora_oauth_state");
        String location = unsafeNext.getResponse().getHeader("Location");
        String state = parseForm(URI.create(location).getRawQuery()).get("state");
        Callback safeCallback = callback("google", "google-new-code", state, stateCookie);
        assertEquals("http://localhost:3000/app", safeCallback.location());

        // Invite next path is preserved.
        Start inviteStart = start("google", "/invite/invite-token-123");
        Callback inviteCallback = callback("google", "google-new-code", inviteStart.state(), inviteStart.rawStateCookie());
        assertEquals("http://localhost:3000/invite/invite-token-123", inviteCallback.location());
    }

    @Test
    void localAuthEndpointsAreDisabledWhenLocalLoginIsOff() throws Exception {
        properties.getAuth().setLocalEnabled(false);
        try {
            JsonNode providers = json(mvc.perform(get("/api/v1/auth/oauth2/providers")).andExpect(status().isOk()).andReturn());
            assertFalse(providers.path("localEnabled").asBoolean());
            assertTrue(providers.path("google").asBoolean());

            MvcResult login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("email", "oauth.google@example.test", "password", "Nexora!OAuth2026"))))
                    .andExpect(status().isForbidden()).andReturn();
            assertEquals("LOCAL_AUTH_DISABLED", errorCode(login));
            MvcResult register = mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("email", "blocked@example.test", "name", "Blocked", "password", "Nexora!OAuth2026", "organizationName", "Blocked Org"))))
                    .andExpect(status().isForbidden()).andReturn();
            assertEquals("LOCAL_AUTH_DISABLED", errorCode(register));
            MvcResult cli = mvc.perform(post("/api/v1/auth/cli/login").contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("email", "oauth.google@example.test", "password", "Nexora!OAuth2026"))))
                    .andExpect(status().isForbidden()).andReturn();
            assertEquals("LOCAL_AUTH_DISABLED", errorCode(cli));
            MvcResult forgot = mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("email", "oauth.google@example.test"))))
                    .andExpect(status().isForbidden()).andReturn();
            assertEquals("LOCAL_AUTH_DISABLED", errorCode(forgot));

            // OAuth remains available while password auth is disabled.
            Start start = start("github", "/app");
            Callback callback = callback("github", "github-good-code", start.state(), start.rawStateCookie());
            assertEquals("http://localhost:3000/app", callback.location());
            assertNotNull(callback.sessionCookie());
            assertEquals("octo@example.test", me(callback.sessionCookie()).path("user").path("email").asText());
        } finally {
            properties.getAuth().setLocalEnabled(true);
        }
    }

    // ------------------------------------------------------------------ helpers

    private Start start(String provider, String next) throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/auth/oauth2/" + provider).param("next", next))
                .andExpect(status().isFound()).andReturn();
        String location = result.getResponse().getHeader("Location");
        assertNotNull(location);
        String state = parseForm(URI.create(location).getRawQuery()).get("state");
        String rawCookie = result.getResponse().getHeaders("Set-Cookie").stream()
                .filter(c -> c.startsWith("nexora_oauth_state=")).findFirst().orElse(null);
        assertNotNull(rawCookie);
        String cookieValue = rawCookie.substring("nexora_oauth_state=".length(), rawCookie.indexOf(';'));
        return new Start(location, state, rawCookie);
    }

    private Callback callback(String provider, String code, String state, String stateCookie) throws Exception {
        var request = get("/api/v1/auth/oauth2/callback/" + provider)
                .param("code", code)
                .param("state", state);
        if (stateCookie != null) {
            String value = stateCookie.contains("=") && stateCookie.contains(";")
                    ? stateCookie.substring(stateCookie.indexOf('=') + 1, stateCookie.indexOf(';'))
                    : stateCookie;
            request.cookie(new Cookie("nexora_oauth_state", value));
        }
        MvcResult result = mvc.perform(request).andExpect(status().isFound()).andReturn();
        List<String> setCookies = result.getResponse().getHeaders("Set-Cookie");
        String sessionCookie = setCookies.stream()
                .filter(c -> c.startsWith("nexora_session=") && !c.startsWith("nexora_session=;"))
                .map(c -> c.substring("nexora_session=".length(), c.indexOf(';')))
                .findFirst().orElse(null);
        return new Callback(result.getResponse().getStatus(), result.getResponse().getHeader("Location"), sessionCookie, setCookies);
    }

    private JsonNode me(String sessionCookie) throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/auth/me").cookie(new Cookie("nexora_session", sessionCookie)))
                .andExpect(status().isOk()).andReturn();
        return json(result);
    }

    private static String cookieValue(MvcResult result, String name) {
        return result.getResponse().getHeaders("Set-Cookie").stream()
                .filter(c -> c.startsWith(name + "="))
                .map(c -> c.substring(name.length() + 1, c.indexOf(';')))
                .findFirst().orElseThrow();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private String errorCode(MvcResult result) throws Exception {
        return json(result).path("error").path("code").asText();
    }

    private static String bearer(HttpExchange exchange) {
        String header = exchange.getRequestHeaders().getFirst("Authorization");
        return header != null && header.startsWith("Bearer ") ? header.substring(7).trim() : "";
    }

    private static Map<String, String> parseForm(String raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        for (String pair : raw.split("&")) {
            int index = pair.indexOf('=');
            String key = index >= 0 ? pair.substring(0, index) : pair;
            String value = index >= 0 ? pair.substring(index + 1) : "";
            result.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return result;
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String totp(String secret, long step) throws Exception {
        byte[] key = new Base32().decode(secret.toUpperCase(Locale.ROOT));
        byte[] counter = ByteBuffer.allocate(8).putLong(step).array();
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(key, "HmacSHA1"));
        byte[] hash = mac.doFinal(counter);
        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24)
                | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8)
                | (hash[offset + 3] & 0xFF);
        return String.format(Locale.ROOT, "%06d", binary % 1_000_000);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
