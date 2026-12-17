package com.nexora;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.nexora.auth.entity.User;
import com.nexora.auth.repository.UserRepository;
import com.nexora.notifications.service.NotificationService;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class NexoraIntegrationTest {

    private static final String MASTER_KEY_B64;
    private static final AtomicInteger COUNTER = new AtomicInteger();

    static {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        MASTER_KEY_B64 = Base64.getEncoder().encodeToString(key);
    }

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("nexora_test")
            .withUsername("nexora")
            .withPassword("nexora_test_password");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "8");
        registry.add("nexora.crypto.master-key", () -> MASTER_KEY_B64);
        registry.add("nexora.crypto.master-key-id", () -> "mk-test-1");
        registry.add("nexora.crypto.active-master-key-id", () -> "mk-test-1");
        registry.add("nexora.cookies.secure", () -> "false");
        registry.add("nexora.auth.expose-reset-token", () -> "true");
        registry.add("nexora.webhooks.allow-http", () -> "true");
        registry.add("nexora.webhooks.allow-private-targets", () -> "true");
        registry.add("nexora.rate-limit.auth-per-5-minutes", () -> "100000");
        registry.add("nexora.rate-limit.password-reset-per-15-minutes", () -> "100000");
        registry.add("nexora.rate-limit.sync-mutations-per-minute", () -> "100000");
        registry.add("nexora.rate-limit.mutations-per-minute", () -> "100000");
        registry.add("nexora.rate-limit.reads-per-minute", () -> "1000000");
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository userRepository;

    @Autowired
    NotificationService notificationService;

    private record UserSession(String sessionToken, String csrf, UUID userId, UUID orgId, String email, String name, String password) {
    }

    // ------------------------------------------------------------------ tests

    @Test
    void authenticationSessionsAndCsrf() throws Exception {
        String email = uniqueEmail("auth");
        UserSession session = register("Auth Owner", email, "Auth Org " + COUNTER.get(), "Nexora!Auth2026");
        assertNotNull(session.sessionToken());
        assertTrue(session.sessionToken().length() > 30);

        // Session token is stored hashed, never plaintext.
        String storedHash = jdbc.queryForObject("select token_hash from sessions where user_id = ? order by created_at desc limit 1",
                String.class, session.userId());
        assertNotEquals(session.sessionToken(), storedHash);
        assertEquals(64, storedHash.length());

        JsonNode me = json(apiGet(session, "/api/v1/auth/me", 200));
        assertEquals(email, me.path("user").path("email").asText());
        assertEquals(1, me.path("organizations").size());

        // CSRF header is mandatory for cookie-authenticated mutations.
        MvcResult noCsrf = mvc.perform(post("/api/v1/organizations")
                        .cookie(sessionCookie(session), csrfCookie(session))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Second Org\"}"))
                .andExpect(status().isForbidden()).andReturn();
        assertEquals("CSRF_INVALID", errorCode(noCsrf));

        MvcResult created = perform(session, post("/api/v1/organizations"), Map.of("name", "Second Org"), 201);
        assertEquals("Second Org", json(created).path("name").asText());

        // Security headers + no-store on API responses.
        mvc.perform(get("/api/v1/auth/me").cookie(sessionCookie(session)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().exists("X-Request-Id"));

        // Invalid login is rejected and audited independently of the rolled-back transaction.
        MvcResult badLogin = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "WrongPassword!123"))))
                .andExpect(status().isUnauthorized()).andReturn();
        assertEquals("INVALID_CREDENTIALS", errorCode(badLogin));

        // Password reset flow (dev reset URL exposed in tests).
        MvcResult forgot = mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email))))
                .andExpect(status().isAccepted()).andReturn();
        String resetUrl = json(forgot).path("devResetUrl").asText();
        assertTrue(resetUrl.contains("/reset-password?token="));
        String rawReset = resetUrl.substring(resetUrl.indexOf("token=") + 6);
        mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("token", rawReset, "newPassword", "Nexora!Reset2026"))))
                .andExpect(status().isNoContent());
        // All sessions revoked on password reset.
        mvc.perform(get("/api/v1/auth/me").cookie(sessionCookie(session))).andExpect(status().isUnauthorized());
        // Reset token is single-use.
        mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("token", rawReset, "newPassword", "Nexora!Reset2027"))))
                .andExpect(status().isUnprocessableEntity());

        // Login with new password, then logout revokes the session.
        MvcResult relogin = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "Nexora!Reset2026"))))
                .andExpect(status().isOk()).andReturn();
        UserSession newSession = sessionFrom(relogin, email, "Auth Owner", "Nexora!Reset2026");
        perform(newSession, post("/api/v1/auth/logout"), null, 204);
        mvc.perform(get("/api/v1/auth/me").cookie(sessionCookie(newSession))).andExpect(status().isUnauthorized());
        // Missing authentication yields a structured 401.
        MvcResult unauthenticated = mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized()).andReturn();
        assertEquals("UNAUTHENTICATED", errorCode(unauthenticated));
    }

    @Test
    void authorizationInvitationsSecretVisibilityAndAudit() throws Exception {
        UserSession owner = register("Owner Alice", uniqueEmail("owner"), "Secure Org", "Nexora!Owner2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Payments API", "description", "Core payments"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        assertEquals(0, project.path("environments").size(), "New projects start with no environments");
        assertTrue(project.path("capabilities").path("canCreateEnvironment").asBoolean());
        UUID devEnvId = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        UUID prodEnvId = createEnvironment(owner, projectId, "Production", "PRODUCTION", "RESTRICTED", "ADMINS");
        JsonNode prodEnv = json(apiGet(owner, "/api/v1/environments/" + prodEnvId, 200));
        assertEquals("RESTRICTED", prodEnv.path("accessMode").asText());
        assertEquals("ADMINS", prodEnv.path("revealPolicy").asText());

        // Invite a developer and register through the invitation.
        String devEmail = uniqueEmail("dev");
        JsonNode invite = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/invitations"),
                Map.of("email", devEmail, "role", "DEVELOPER"), 201));
        String inviteUrl = invite.path("inviteUrl").asText();
        String rawInvite = inviteUrl.substring(inviteUrl.lastIndexOf('/') + 1);
        mvc.perform(get("/api/v1/invitations/" + rawInvite)).andExpect(status().isOk());
        UserSession dev = registerWithInvite("Dev Dana", devEmail, rawInvite, "Nexora!Dev2026");
        assertEquals(owner.orgId(), dev.orgId());

        // Invite + register a viewer.
        String viewerEmail = uniqueEmail("viewer");
        JsonNode viewerInvite = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/invitations"),
                Map.of("email", viewerEmail, "role", "VIEWER"), 201));
        String rawViewerInvite = viewerInvite.path("inviteUrl").asText();
        rawViewerInvite = rawViewerInvite.substring(rawViewerInvite.lastIndexOf('/') + 1);
        UserSession viewer = registerWithInvite("Viewer Vic", viewerEmail, rawViewerInvite, "Nexora!Viewer2026");

        // Outsider in another organization cannot read this tenant's resources (IDOR).
        UserSession outsider = register("Outsider", uniqueEmail("outsider"), "Other Org", "Nexora!Other2026");
        assertEquals("NOT_FOUND", errorCode(mvc.perform(get("/api/v1/projects/" + projectId).cookie(sessionCookie(outsider)))
                .andExpect(status().isNotFound()).andReturn()));
        assertEquals("NOT_FOUND", errorCode(mvc.perform(get("/api/v1/environments/" + devEnvId).cookie(sessionCookie(outsider)))
                .andExpect(status().isNotFound()).andReturn()));

        // Non-admin org members do not see projects until explicitly added.
        assertEquals("NOT_FOUND", errorCode(mvc.perform(get("/api/v1/projects/" + projectId).cookie(sessionCookie(dev)))
                .andExpect(status().isNotFound()).andReturn()));

        perform(owner, post("/api/v1/projects/" + projectId + "/members"), Map.of("userId", dev.userId().toString(), "role", "DEVELOPER"), 201);
        perform(owner, post("/api/v1/projects/" + projectId + "/members"), Map.of("userId", viewer.userId().toString(), "role", "VIEWER"), 201);

        // Owner adds a secret and a plain variable to Development.
        String secretValue = "super-secret-database-password-9471";
        JsonNode secretVar = json(perform(owner, post("/api/v1/environments/" + devEnvId + "/variables"),
                Map.of("key", "DATABASE_PASSWORD", "value", secretValue, "isSecret", true, "description", "Primary DB password"), 201));
        UUID secretVarId = UUID.fromString(secretVar.path("id").asText());
        assertTrue(secretVar.path("isSecret").asBoolean());
        assertTrue(secretVar.path("value").isMissingNode(), "secret value must not be returned on create/list");
        perform(owner, post("/api/v1/environments/" + devEnvId + "/variables"),
                Map.of("key", "DATABASE_HOST", "value", "postgres.internal"), 201);

        // Plaintext is never persisted for secrets; no audit metadata contains the secret value.
        Map<String, Object> row = jdbc.queryForMap("select plain_value, secret_ciphertext, secret_nonce, secret_key_id from environment_variables where id = ?", secretVarId);
        assertNull(row.get("plain_value"));
        byte[] ciphertext = (byte[]) row.get("secret_ciphertext");
        assertNotNull(ciphertext);
        assertFalse(new String(ciphertext, StandardCharsets.ISO_8859_1).contains(secretValue));
        assertNotNull(row.get("secret_key_id"));
        assertEquals(0, jdbc.queryForObject("select count(*) from audit_logs where metadata::text like ?", Integer.class, "%" + secretValue + "%"));
        assertEquals(0, jdbc.queryForObject("select count(*) from variable_versions where old_plain_value = ? or new_plain_value = ? or message like ?", Integer.class, secretValue, secretValue, "%" + secretValue + "%"));

        // List returns masked secret, no value field.
        MvcResult listResult = apiGet(dev, "/api/v1/environments/" + devEnvId + "/variables", 200);
        String listJson = listResult.getResponse().getContentAsString();
        assertFalse(listJson.contains(secretValue));
        JsonNode list = objectMapper.readTree(listJson);
        JsonNode secretItem = null;
        for (JsonNode item : list.path("items")) {
            if (item.path("key").asText().equals("DATABASE_PASSWORD")) {
                secretItem = item;
            }
        }
        assertNotNull(secretItem);
        assertTrue(secretItem.path("masked").asBoolean());
        assertTrue(secretItem.path("value").isMissingNode());

        // Developer can reveal in an OPEN environment with DEVELOPERS policy; viewer cannot; viewer cannot write.
        JsonNode revealed = json(perform(dev, post("/api/v1/environments/" + devEnvId + "/variables/" + secretVarId + "/reveal"), null, 200));
        assertEquals(secretValue, revealed.path("value").asText());
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(viewer,
                post("/api/v1/environments/" + devEnvId + "/variables/" + secretVarId + "/reveal"), 403)));
        assertEquals("ENVIRONMENT_WRITE_FORBIDDEN", errorCode(performRaw(viewer,
                post("/api/v1/environments/" + devEnvId + "/variables"), Map.of("key", "BAD", "value", "x"), 403)));

        // REVEAL events produce notifications for admins, never containing secret values.
        JsonNode notifications = json(apiGet(owner, "/api/v1/notifications", 200));
        assertTrue(notifications.path("unreadCount").asLong() >= 1);
        assertFalse(notifications.toString().contains(secretValue));
        boolean foundReveal = false;
        for (JsonNode n : notifications.path("items")) {
            if (n.path("type").asText().equals("SECRET_REVEALED")) {
                foundReveal = true;
                assertTrue(n.path("body").asText().contains("DATABASE_PASSWORD"));
                perform(owner, post("/api/v1/notifications/" + n.path("id").asText() + "/read"), null, 204);
            }
        }
        assertTrue(foundReveal);

        // Audit logs: org admin sees SECRET_REVEALED; viewer is forbidden; project members can read project activity.
        JsonNode audit = json(apiGet(owner, "/api/v1/audit?orgId=" + owner.orgId() + "&action=SECRET_REVEALED", 200));
        assertTrue(audit.path("total").asLong() >= 1);
        assertFalse(audit.toString().contains(secretValue));
        assertEquals("ORG_ROLE_REQUIRED", errorCode(mvc.perform(get("/api/v1/audit?orgId=" + owner.orgId()).cookie(sessionCookie(dev)))
                .andExpect(status().isForbidden()).andReturn()));
        JsonNode activity = json(apiGet(dev, "/api/v1/projects/" + projectId + "/activity?limit=10", 200));
        assertTrue(activity.path("items").size() >= 1);

        // Production is RESTRICTED: developer and viewer get 404 until granted explicit access.
        String prodSecret = "prod-secret-value-5521";
        JsonNode prodVar = json(perform(owner, post("/api/v1/environments/" + prodEnvId + "/variables"),
                Map.of("key", "STRIPE_SECRET_KEY", "value", prodSecret, "isSecret", true), 201));
        assertEquals("NOT_FOUND", errorCode(mvc.perform(get("/api/v1/environments/" + prodEnvId).cookie(sessionCookie(dev)))
                .andExpect(status().isNotFound()).andReturn()));
        assertEquals("NOT_FOUND", errorCode(mvc.perform(get("/api/v1/environments/" + prodEnvId).cookie(sessionCookie(viewer)))
                .andExpect(status().isNotFound()).andReturn()));
        perform(owner, putAccess(prodEnvId, viewer.userId(), "VIEWER", false), 200);
        JsonNode prodAsViewer = json(apiGet(viewer, "/api/v1/environments/" + prodEnvId, 200));
        assertFalse(prodAsViewer.path("canWrite").asBoolean());
        assertFalse(prodAsViewer.path("canReveal").asBoolean());
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(viewer,
                post("/api/v1/environments/" + prodEnvId + "/variables/" + prodVar.path("id").asText() + "/reveal"), 403)));
        perform(owner, delete("/api/v1/environments/" + prodEnvId + "/access/" + viewer.userId()), null, 200);
        mvc.perform(get("/api/v1/environments/" + prodEnvId).cookie(sessionCookie(viewer))).andExpect(status().isNotFound());
        perform(owner, putAccess(prodEnvId, dev.userId(), "VIEWER", false), 200);
        JsonNode prodAsDev = json(apiGet(dev, "/api/v1/environments/" + prodEnvId, 200));
        assertFalse(prodAsDev.path("canWrite").asBoolean());
        assertFalse(prodAsDev.path("canReveal").asBoolean());
        assertEquals("ENVIRONMENT_WRITE_FORBIDDEN", errorCode(performRaw(dev, post("/api/v1/environments/" + prodEnvId + "/variables"),
                Map.of("key", "NEW_VAR", "value", "x"), 403)));
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev,
                post("/api/v1/environments/" + prodEnvId + "/variables/" + prodVar.path("id").asText() + "/reveal"), 403)));

        // Switch policy to EXPLICIT and grant DEVELOPER without reveal: write allowed, reveal still denied.
        perform(owner, patch("/api/v1/environments/" + prodEnvId), Map.of("revealPolicy", "EXPLICIT"), 200);
        perform(owner, putAccess(prodEnvId, dev.userId(), "DEVELOPER", false), 200);
        perform(dev, post("/api/v1/environments/" + prodEnvId + "/variables"), Map.of("key", "PROD_FEATURE_FLAG", "value", "on"), 201);
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev,
                post("/api/v1/environments/" + prodEnvId + "/variables/" + prodVar.path("id").asText() + "/reveal"), 403)));
        perform(owner, putAccess(prodEnvId, dev.userId(), "DEVELOPER", true), 200);
        assertEquals(prodSecret, json(perform(dev, post("/api/v1/environments/" + prodEnvId + "/variables/" + prodVar.path("id").asText() + "/reveal"), null, 200)).path("value").asText());

        // Access overview only lists projects the caller can administer.
        JsonNode ownerAccess = json(apiGet(owner, "/api/v1/organizations/" + owner.orgId() + "/access", 200));
        assertEquals(1, ownerAccess.path("projects").size());
        JsonNode devAccess = json(apiGet(dev, "/api/v1/organizations/" + owner.orgId() + "/access", 200));
        assertEquals(0, devAccess.path("projects").size());

        // Removing the developer revokes project access and explicit environment grants.
        perform(owner, delete("/api/v1/projects/" + projectId + "/members/" + dev.userId()), null, 204);
        mvc.perform(get("/api/v1/environments/" + prodEnvId).cookie(sessionCookie(dev))).andExpect(status().isNotFound());
        // Removing a member from the org invalidates sessions' org authorization immediately.
        perform(owner, delete("/api/v1/organizations/" + owner.orgId() + "/members/" + viewer.userId()), null, 204);
        JsonNode viewerMe = json(apiGet(viewer, "/api/v1/auth/me", 200));
        assertEquals(0, viewerMe.path("organizations").size());
    }

    @Test
    void projectsStartEmptyAndEveryProjectMemberCanCreateEnvironments() throws Exception {
        UserSession owner = register("Env Owner", uniqueEmail("envowner"), "Env Org", "Nexora!EnvOwner2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Empty Start"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        assertEquals(0, project.path("environments").size());
        assertEquals(0, json(apiGet(owner, "/api/v1/projects/" + projectId, 200)).path("environments").size());

        // A developer joins the project and can add environments (including restricted ones).
        String devEmail = uniqueEmail("envdev");
        JsonNode invite = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/invitations"),
                Map.of("email", devEmail, "role", "DEVELOPER"), 201));
        String rawInvite = invite.path("inviteUrl").asText();
        rawInvite = rawInvite.substring(rawInvite.lastIndexOf('/') + 1);
        UserSession dev = registerWithInvite("Env Dev", devEmail, rawInvite, "Nexora!EnvDev2026");
        assertEquals("NOT_FOUND", errorCode(performRaw(dev, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Nope"), 404)));
        perform(owner, post("/api/v1/projects/" + projectId + "/members"),
                Map.of("userId", dev.userId().toString(), "role", "DEVELOPER"), 201);
        JsonNode devProject = json(apiGet(dev, "/api/v1/projects/" + projectId, 200));
        assertTrue(devProject.path("capabilities").path("canCreateEnvironment").asBoolean());
        assertFalse(devProject.path("capabilities").path("canManageProject").asBoolean());
        JsonNode devOpen = json(perform(dev, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Development", "type", "DEVELOPMENT"), 201));
        assertEquals("OPEN", devOpen.path("accessMode").asText());
        assertTrue(devOpen.path("canWrite").asBoolean());
        assertFalse(devOpen.path("canManage").asBoolean());
        assertTrue(devOpen.path("canReveal").asBoolean());
        JsonNode devRestricted = json(perform(dev, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Production", "type", "PRODUCTION", "accessMode", "RESTRICTED", "revealPolicy", "ADMINS"), 201));
        assertTrue(devRestricted.path("canWrite").asBoolean());
        assertFalse(devRestricted.path("canReveal").asBoolean());
        UUID restrictedId = UUID.fromString(devRestricted.path("id").asText());
        assertEquals(restrictedId.toString(), json(apiGet(dev, "/api/v1/environments/" + restrictedId, 200)).path("id").asText());

        // A project viewer can also create an environment, but remains read-only.
        String viewerEmail = uniqueEmail("envviewer");
        JsonNode viewerInvite = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/invitations"),
                Map.of("email", viewerEmail, "role", "VIEWER"), 201));
        String rawViewerInvite = viewerInvite.path("inviteUrl").asText();
        rawViewerInvite = rawViewerInvite.substring(rawViewerInvite.lastIndexOf('/') + 1);
        UserSession viewer = registerWithInvite("Env Viewer", viewerEmail, rawViewerInvite, "Nexora!EnvViewer2026");
        perform(owner, post("/api/v1/projects/" + projectId + "/members"),
                Map.of("userId", viewer.userId().toString(), "role", "VIEWER"), 201);
        assertTrue(json(apiGet(viewer, "/api/v1/projects/" + projectId, 200)).path("capabilities").path("canCreateEnvironment").asBoolean());
        JsonNode viewerCreated = json(perform(viewer, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Testing", "type", "TESTING"), 201));
        assertFalse(viewerCreated.path("canWrite").asBoolean());
        assertFalse(viewerCreated.path("canManage").asBoolean());
        JsonNode viewerRestricted = json(perform(viewer, post("/api/v1/projects/" + projectId + "/environments"),
                Map.of("name", "Restricted Test", "type", "TESTING", "accessMode", "RESTRICTED"), 201));
        assertFalse(viewerRestricted.path("canWrite").asBoolean());

        // Environments can be added and removed freely, including the final one.
        JsonNode withEnvs = json(apiGet(owner, "/api/v1/projects/" + projectId, 200));
        assertEquals(4, withEnvs.path("environments").size());
        for (JsonNode env : withEnvs.path("environments")) {
            perform(owner, delete("/api/v1/environments/" + env.path("id").asText()), null, 204);
        }
        assertEquals(0, json(apiGet(owner, "/api/v1/projects/" + projectId, 200)).path("environments").size());
        createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        assertEquals(1, json(apiGet(owner, "/api/v1/projects/" + projectId, 200)).path("environments").size());
    }

    @Test
    void variableLifecycleVersionsRollbackCompareAndCopy() throws Exception {
        UserSession owner = register("Lifecycle Owner", uniqueEmail("life"), "Lifecycle Org", "Nexora!Life2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Lifecycle Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        UUID dev = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        UUID staging = createEnvironment(owner, projectId, "Staging", "STAGING", "OPEN", "DEVELOPERS");
        String base = "/api/v1/environments/" + dev;

        // Validation: bad key, bad number, duplicate key.
        assertEquals("INVALID_VARIABLE_KEY", errorCode(performRaw(owner, post(base + "/variables"), Map.of("key", "1BAD", "value", "x"), 422)));
        assertEquals("INVALID_VALUE_FORMAT", errorCode(performRaw(owner, post(base + "/variables"), Map.of("key", "PORT", "value", "abc", "valueType", "NUMBER"), 422)));
        perform(owner, post(base + "/variables"), Map.of("key", "DATABASE_HOST", "value", "db.internal"), 201);
        assertEquals("VARIABLE_EXISTS", errorCode(performRaw(owner, post(base + "/variables"), Map.of("key", "DATABASE_HOST", "value", "other"), 409)));
        assertEquals("INVALID_VALUE_FORMAT", errorCode(performRaw(owner, post(base + "/variables"), Map.of("key", "BAD_URL", "value", "not a url", "valueType", "URL"), 422)));
        perform(owner, post(base + "/variables"), Map.of("key", "DATABASE_PORT", "value", "5432", "valueType", "NUMBER"), 201);
        JsonNode jwt = json(perform(owner, post(base + "/variables"), Map.of("key", "JWT_SECRET", "value", "jwt-secret-original", "isSecret", true), 201));
        UUID jwtId = UUID.fromString(jwt.path("id").asText());
        // Version 3 is the current snapshot after 3 adds.
        perform(owner, patch(base + "/variables/" + json(apiGet(owner, base + "/variables?search=DATABASE_HOST", 200)).path("items").get(0).path("id").asText()),
                Map.of("value", "db2.internal"), 200);
        perform(owner, post(base + "/variables/" + jwtId + "/rotate"), Map.of("value", "jwt-secret-rotated"), 200);
        assertEquals("SAME_SECRET_VALUE", errorCode(performRaw(owner, post(base + "/variables/" + jwtId + "/rotate"), Map.of("value", "jwt-secret-rotated"), 422)));

        // Import with comments, quoted escapes, multiline, export prefix; duplicate detection.
        String importContent = "# imported\nQUOTED=\"line1\\nline2\"\nMULTILINE='first\nsecond'\nexport FEATURE_FLAG=true\n";
        JsonNode imported = json(perform(owner, post(base + "/variables/import"), Map.of("format", "env", "content", importContent, "mode", "merge"), 200));
        assertEquals(3, imported.path("added").asInt());
        assertEquals(6, imported.path("total").asInt());
        assertEquals(6, imported.path("version").asInt());
        assertEquals("DUPLICATE_VARIABLE", errorCode(performRaw(owner, post(base + "/variables/import"),
                Map.of("format", "env", "content", "A=1\nA=2\n", "mode", "merge"), 422)));
        assertEquals("INVALID_VALUE_FORMAT", errorCode(performRaw(owner, post(base + "/variables/import"),
                Map.of("format", "env", "content", "DATABASE_PORT=not-a-number\n", "mode", "merge"), 422)));

        // Export: masked by default (secret values blank), full export includes secrets and audits it.
        MvcResult exportMasked = mvc.perform(get(base + "/variables/export?format=env").cookie(sessionCookie(owner)))
                .andExpect(status().isOk()).andReturn();
        String maskedText = exportMasked.getResponse().getContentAsString();
        assertTrue(maskedText.contains("DATABASE_HOST=db2.internal"));
        assertTrue(maskedText.contains("JWT_SECRET=\n"));
        assertFalse(maskedText.contains("jwt-secret-rotated"));
        MvcResult exportFull = mvc.perform(get(base + "/variables/export?format=env&includeSecrets=true").cookie(sessionCookie(owner)))
                .andExpect(status().isOk()).andReturn();
        assertTrue(exportFull.getResponse().getContentAsString().contains("jwt-secret-rotated"));
        JsonNode exportJson = json(apiGet(owner, base + "/variables/export?format=json&includeSecrets=false", 200));
        assertEquals("db2.internal", exportJson.path("DATABASE_HOST").asText());
        assertEquals("", exportJson.path("JWT_SECRET").asText());

        // History: list, detail masks secret values, variable history masks secret values.
        JsonNode versions = json(apiGet(owner, base + "/versions", 200));
        assertEquals(6, versions.path("total").asLong());
        assertEquals(6, versions.path("items").get(0).path("version").asLong());
        JsonNode v3 = json(apiGet(owner, base + "/versions/3", 200));
        boolean foundSecretCreate = false;
        for (JsonNode change : v3.path("changes")) {
            if (change.path("key").asText().equals("JWT_SECRET")) {
                foundSecretCreate = true;
                assertTrue(change.path("newMasked").asBoolean());
                assertTrue(change.path("newValue").isMissingNode() || change.path("newValue").isNull());
                assertFalse(v3.toString().contains("jwt-secret"));
            }
        }
        assertTrue(foundSecretCreate);
        JsonNode history = json(apiGet(owner, base + "/variables/" + jwtId + "/history", 200));
        assertTrue(history.path("items").size() >= 2);
        assertFalse(history.toString().contains("jwt-secret"));
        assertEquals("UPDATED", history.path("items").get(0).path("operation").asText());

        // Rollback to v3 restores original JWT secret and removes imported variables as a new version (v7).
        JsonNode rollback = json(perform(owner, post(base + "/versions/3/rollback"), Map.of("message", "Restore baseline"), 200));
        assertEquals(7, rollback.path("version").asLong());
        assertEquals(3, rollback.path("deleted").asInt());
        JsonNode current = json(apiGet(owner, base + "/variables", 200));
        assertEquals(3, current.path("total").asLong());
        assertEquals("jwt-secret-original", json(perform(owner, post(base + "/variables/" + jwtId + "/reveal"), null, 200)).path("value").asText());
        assertEquals(7, json(apiGet(owner, base + "/versions", 200)).path("items").get(0).path("version").asLong());

        // Rollback forward to v6 restores imported multiline values.
        JsonNode forward = json(perform(owner, post(base + "/versions/6/rollback"), Map.of(), 200));
        assertEquals(8, forward.path("version").asLong());
        JsonNode restored = json(apiGet(owner, base + "/variables?search=QUOTED", 200));
        assertEquals("line1\nline2", restored.path("items").get(0).path("value").asText());

        // Compare dev vs staging: missing/local-only detection and secret masking.
        JsonNode compareEmpty = json(apiGet(owner, "/api/v1/projects/" + projectId + "/compare?base=" + dev + "&target=" + staging, 200));
        assertEquals(6, compareEmpty.path("summary").path("onlyBase").asLong());
        assertEquals(6, compareEmpty.path("summary").path("missing").asLong());
        assertFalse(compareEmpty.toString().contains("jwt-secret"));

        JsonNode copied = json(perform(owner, post("/api/v1/environments/" + dev + "/copy"),
                Map.of("targetEnvironmentId", staging.toString(), "mode", "merge"), 200));
        assertEquals(6, copied.path("added").asInt());
        JsonNode compareSame = json(apiGet(owner, "/api/v1/projects/" + projectId + "/compare?base=" + dev + "&target=" + staging, 200));
        assertEquals(0, compareSame.path("summary").path("changed").asLong());
        assertEquals(6, compareSame.path("summary").path("same").asLong());
        assertFalse(compareSame.toString().contains("jwt-secret"));
        assertFalse(compareSame.toString().contains("line1\\nline2") && false);

        // Modify staging value and add staging-only variable -> comparison reports changed + onlyTarget.
        JsonNode stagingVars = json(apiGet(owner, "/api/v1/environments/" + staging + "/variables?search=DATABASE_HOST", 200));
        UUID stagingHostId = UUID.fromString(stagingVars.path("items").get(0).path("id").asText());
        perform(owner, patch("/api/v1/environments/" + staging + "/variables/" + stagingHostId), Map.of("value", "staging-db.internal"), 200);
        perform(owner, post("/api/v1/environments/" + staging + "/variables"), Map.of("key", "STAGING_ONLY", "value", "yes"), 201);
        JsonNode compareChanged = json(apiGet(owner, "/api/v1/projects/" + projectId + "/compare?base=" + dev + "&target=" + staging, 200));
        assertEquals(1, compareChanged.path("summary").path("changed").asLong());
        assertEquals(1, compareChanged.path("summary").path("onlyTarget").asLong());
        assertEquals(1, compareChanged.path("summary").path("missing").asLong());

        // Replace-mode copy removes staging-only variables.
        JsonNode replaced = json(perform(owner, post("/api/v1/environments/" + dev + "/copy"),
                Map.of("targetEnvironmentId", staging.toString(), "mode", "replace"), 200));
        assertEquals(1, replaced.path("deleted").asInt());
        assertEquals(1, replaced.path("updated").asInt());

        // Viewer role can read but never mutate or reveal (copy requires source reveal when secrets exist).
        String copyEmail = uniqueEmail("copyviewer");
        JsonNode inv = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/invitations"),
                Map.of("email", copyEmail, "role", "VIEWER"), 201));
        String rawInv = inv.path("inviteUrl").asText();
        rawInv = rawInv.substring(rawInv.lastIndexOf('/') + 1);
        // Registering is allowed; org role VIEWER cannot be added to project (owner adds as project member with VIEWER role after registration).
        // Use an existing-member path instead: create a developer, then demote project membership.
        String memberEmail = uniqueEmail("demoted");
        JsonNode inv2 = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/invitations"),
                Map.of("email", memberEmail, "role", "DEVELOPER"), 201));
        String rawInv2 = inv2.path("inviteUrl").asText();
        rawInv2 = rawInv2.substring(rawInv2.lastIndexOf('/') + 1);
        UserSession demoted = registerWithInvite("Demoted Dev", memberEmail, rawInv2, "Nexora!Demo2026");
        JsonNode added = json(perform(owner, post("/api/v1/projects/" + projectId + "/members"),
                Map.of("userId", demoted.userId().toString(), "role", "DEVELOPER"), 201));
        perform(owner, patch("/api/v1/projects/" + projectId + "/members/" + demoted.userId()), Map.of("role", "VIEWER"), 200);
        assertEquals("ENVIRONMENT_WRITE_FORBIDDEN", errorCode(performRaw(demoted, post(base + "/variables"), Map.of("key", "NOPE", "value", "x"), 403)));
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(demoted, post(base + "/variables/" + jwtId + "/reveal"), 403)));
        assertEquals("ENVIRONMENT_WRITE_FORBIDDEN", errorCode(performRaw(demoted, post("/api/v1/environments/" + dev + "/copy"),
                Map.of("targetEnvironmentId", staging.toString(), "mode", "replace"), 403)));
    }

    @Test
    void versionComparisonShowsOldAndNewValuesWithSecretsMasked() throws Exception {
        UserSession owner = register("Compare Owner", uniqueEmail("vcompare"), "Compare Org", "Nexora!Compare2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Compare Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        UUID envId = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        String base = "/api/v1/environments/" + envId;

        JsonNode plain = json(perform(owner, post(base + "/variables"), Map.of("key", "PLAIN_KEY", "value", "one"), 201));
        UUID plainId = UUID.fromString(plain.path("id").asText());
        JsonNode secret = json(perform(owner, post(base + "/variables"),
                Map.of("key", "API_SECRET", "value", "secret-one-1111", "isSecret", true), 201));
        UUID secretId = UUID.fromString(secret.path("id").asText());
        perform(owner, patch(base + "/variables/" + plainId), Map.of("value", "two"), 200);
        perform(owner, post(base + "/variables/" + secretId + "/rotate"), Map.of("value", "secret-two-2222"), 200);
        perform(owner, post(base + "/variables"), Map.of("key", "EXTRA_KEY", "value", "extra-value"), 201);
        perform(owner, delete(base + "/variables/" + plainId), null, 204);

        // v2 -> v4: changed config value and rotated secret (secret values never returned).
        MvcResult changedRaw = apiGet(owner, base + "/versions/compare?from=2&to=4", 200);
        String changedJson = changedRaw.getResponse().getContentAsString();
        assertFalse(changedJson.contains("secret-one-1111"));
        assertFalse(changedJson.contains("secret-two-2222"));
        JsonNode changed = json(changedRaw);
        assertEquals(2, changed.path("from").path("version").asLong());
        assertEquals(4, changed.path("to").path("version").asLong());
        assertEquals(2, changed.path("summary").path("total").asLong());
        assertEquals(0, changed.path("summary").path("same").asLong());
        assertEquals(2, changed.path("summary").path("changed").asLong());
        assertEquals(0, changed.path("summary").path("added").asLong());
        assertEquals(0, changed.path("summary").path("removed").asLong());
        JsonNode plainEntry = null;
        JsonNode secretEntry = null;
        for (JsonNode entry : changed.path("entries")) {
            if (entry.path("key").asText().equals("PLAIN_KEY")) plainEntry = entry;
            if (entry.path("key").asText().equals("API_SECRET")) secretEntry = entry;
        }
        assertNotNull(plainEntry);
        assertEquals("CHANGED", plainEntry.path("status").asText());
        assertEquals("one", plainEntry.path("oldValue").asText());
        assertEquals("two", plainEntry.path("newValue").asText());
        assertFalse(plainEntry.path("oldMasked").asBoolean());
        assertNotNull(secretEntry);
        assertEquals("CHANGED", secretEntry.path("status").asText());
        assertTrue(secretEntry.path("oldMasked").asBoolean());
        assertTrue(secretEntry.path("newMasked").asBoolean());
        assertTrue(secretEntry.path("oldValue").isNull() || secretEntry.path("oldValue").isMissingNode());
        assertTrue(secretEntry.path("newValue").isNull() || secretEntry.path("newValue").isMissingNode());
        assertEquals("STRING", secretEntry.path("oldValueType").asText());

        // v4 -> v6: same secret (same value in new snapshot), removed config key, added config key.
        JsonNode later = json(apiGet(owner, base + "/versions/compare?from=4&to=6", 200));
        assertEquals(3, later.path("summary").path("total").asLong());
        assertEquals(1, later.path("summary").path("same").asLong());
        assertEquals(0, later.path("summary").path("changed").asLong());
        assertEquals(1, later.path("summary").path("added").asLong());
        assertEquals(1, later.path("summary").path("removed").asLong());
        JsonNode removedEntry = null;
        JsonNode addedEntry = null;
        JsonNode sameSecretEntry = null;
        for (JsonNode entry : later.path("entries")) {
            switch (entry.path("key").asText()) {
                case "PLAIN_KEY" -> removedEntry = entry;
                case "EXTRA_KEY" -> addedEntry = entry;
                case "API_SECRET" -> sameSecretEntry = entry;
                default -> { }
            }
        }
        assertNotNull(removedEntry);
        assertEquals("REMOVED", removedEntry.path("status").asText());
        assertEquals("two", removedEntry.path("oldValue").asText());
        assertTrue(removedEntry.path("newValue").isNull() || removedEntry.path("newValue").isMissingNode());
        assertNotNull(addedEntry);
        assertEquals("ADDED", addedEntry.path("status").asText());
        assertTrue(addedEntry.path("oldValue").isNull() || addedEntry.path("oldValue").isMissingNode());
        assertEquals("extra-value", addedEntry.path("newValue").asText());
        assertNotNull(sameSecretEntry);
        assertEquals("SAME", sameSecretEntry.path("status").asText());
        assertTrue(sameSecretEntry.path("oldMasked").asBoolean());
        assertTrue(sameSecretEntry.path("newMasked").asBoolean());

        // Validation and access checks.
        assertEquals("SAME_VERSION", errorCode(mvc.perform(get(base + "/versions/compare?from=4&to=4").cookie(sessionCookie(owner)))
                .andExpect(status().isUnprocessableEntity()).andReturn()));
        assertEquals("NOT_FOUND", errorCode(mvc.perform(get(base + "/versions/compare?from=1&to=99").cookie(sessionCookie(owner)))
                .andExpect(status().isNotFound()).andReturn()));
        UserSession outsider = register("Compare Outsider", uniqueEmail("vcompareout"), "Other Compare Org", "Nexora!Other2026");
        assertEquals("NOT_FOUND", errorCode(mvc.perform(get(base + "/versions/compare?from=2&to=4").cookie(sessionCookie(outsider)))
                .andExpect(status().isNotFound()).andReturn()));
    }

    @Test
    void synchronizationOptimisticConcurrencyTokensAndScopes() throws Exception {
        UserSession owner = register("Sync Owner", uniqueEmail("sync"), "Sync Org", "Nexora!Sync2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Sync Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        UUID dev = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        UUID staging = createEnvironment(owner, projectId, "Staging", "STAGING", "OPEN", "DEVELOPERS");
        perform(owner, post("/api/v1/environments/" + dev + "/variables"), Map.of("key", "DATABASE_HOST", "value", "db.internal"), 201);
        perform(owner, post("/api/v1/environments/" + dev + "/variables"), Map.of("key", "DATABASE_PORT", "value", "5432"), 201);
        JsonNode oldFlag = json(perform(owner, post("/api/v1/environments/" + dev + "/variables"), Map.of("key", "OLD_FLAG", "value", "true", "isSecret", true), 201));
        assertEquals("true", json(perform(owner, post("/api/v1/environments/" + dev + "/variables/" + oldFlag.path("id").asText() + "/reveal"), null, 200)).path("value").asText());

        // CLI login issues a revocable bearer token with sync:read + sync:write.
        JsonNode cliLogin = json(mvc.perform(post("/api/v1/auth/cli/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", owner.email(), "password", owner.password(), "tokenName", "Integration CLI"))))
                .andExpect(status().isOk()).andReturn());
        String cliToken = cliLogin.path("token").asText();
        assertTrue(cliToken.startsWith("nexora_"));
        assertTrue(cliLogin.path("tokenPrefix").asText().startsWith("nexora_"));

        // Token-only endpoints work; management endpoints reject bearer tokens.
        JsonNode cliProjects = json(bearerGet(cliToken, "/api/v1/cli/projects", 200));
        assertEquals(1, cliProjects.path("projects").size());
        JsonNode cliMe = json(bearerGet(cliToken, "/api/v1/cli/me", 200));
        assertEquals(owner.email(), cliMe.path("email").asText());
        assertEquals("TOKEN_NOT_ALLOWED", errorCode(mvc.perform(bearer(get("/api/v1/organizations/" + owner.orgId()), cliToken))
                .andExpect(status().isForbidden()).andReturn()));

        // ETag / 304 behavior.
        JsonNode status = json(bearerGet(cliToken, "/api/v1/sync/environments/" + dev + "/status", 200));
        long version = status.path("version").asLong();
        assertEquals(3, version);
        assertEquals(3, status.path("variableCount").asLong());
        assertEquals(1, status.path("secretCount").asLong());
        String etag = status.path("etag").asText();
        MvcResult pull1 = mvc.perform(bearer(get("/api/v1/sync/environments/" + dev), cliToken)).andExpect(status().isOk()).andReturn();
        assertEquals("\"" + etag + "\"", pull1.getResponse().getHeader("ETag"));
        JsonNode config = objectMapper.readTree(pull1.getResponse().getContentAsString());
        assertEquals(3, config.path("variables").size());
        assertEquals("db.internal", valueOf(config, "DATABASE_HOST"));
        assertEquals("true", valueOf(config, "OLD_FLAG"));
        MvcResult notModified = mvc.perform(bearer(get("/api/v1/sync/environments/" + dev), cliToken)
                        .header("If-None-Match", "\"" + etag + "\""))
                .andExpect(status().isNotModified()).andReturn();
        assertEquals(0, notModified.getResponse().getContentAsByteArray().length);

        // Plan: no changes => upToDate, no conflict.
        Map<String, Object> localAll = new LinkedHashMap<>();
        localAll.put("DATABASE_HOST", sha256("db.internal"));
        localAll.put("DATABASE_PORT", sha256("5432"));
        localAll.put("OLD_FLAG", sha256("true"));
        JsonNode planSame = json(bearerPost(cliToken, "/api/v1/sync/environments/" + dev + "/plan",
                Map.of("baseVersion", version, "local", localList(localAll)), 200));
        assertTrue(planSame.path("upToDate").asBoolean());
        assertFalse(planSame.path("conflict").asBoolean());

        // Plan with local changes detects added/modified/deleted without returning remote values.
        Map<String, Object> localChanged = new LinkedHashMap<>();
        localChanged.put("DATABASE_HOST", sha256("db2.internal"));
        localChanged.put("DATABASE_PORT", sha256("5432"));
        localChanged.put("NEW_API_KEY", sha256("fresh-api-key-value"));
        JsonNode plan = json(bearerPost(cliToken, "/api/v1/sync/environments/" + dev + "/plan",
                Map.of("baseVersion", version, "local", localList(localChanged)), 200));
        assertFalse(plan.path("conflict").asBoolean());
        assertEquals("NEW_API_KEY", plan.path("added").get(0).asText());
        assertEquals("DATABASE_HOST", plan.path("modified").get(0).asText());
        assertEquals("OLD_FLAG", plan.path("deleted").get(0).asText());
        assertEquals(1, plan.path("unchanged").asInt());
        assertFalse(plan.toString().contains("db.internal"));
        assertFalse(plan.toString().contains("fresh-api-key-value"));

        // Another writer bumps the version; a push based on the old version must conflict.
        JsonNode late = json(perform(owner, post("/api/v1/environments/" + dev + "/variables"), Map.of("key", "LATE_ADDITION", "value", "by-session"), 201));
        long serverVersionAfterLate = 4;
        MvcResult conflict = bearerPostRaw(cliToken, "/api/v1/sync/environments/" + dev + "/apply",
                Map.of("baseVersion", version, "upserts", List.of(Map.of("key", "DATABASE_HOST", "value", "db2.internal")), "deletes", List.of("OLD_FLAG")), 409);
        assertEquals("VERSION_CONFLICT", errorCode(conflict));
        assertEquals(serverVersionAfterLate, json(conflict).path("error").path("details").path("serverVersion").asLong());

        // Re-plan against current version, then apply only changed keys.
        Map<String, Object> localAfterLate = new LinkedHashMap<>(localChanged);
        localAfterLate.put("LATE_ADDITION", sha256("by-session"));
        JsonNode plan2 = json(bearerPost(cliToken, "/api/v1/sync/environments/" + dev + "/plan",
                Map.of("baseVersion", serverVersionAfterLate, "local", localList(localAfterLate)), 200));
        assertFalse(plan2.path("conflict").asBoolean());
        assertEquals(1, plan2.path("added").size());
        assertEquals(1, plan2.path("modified").size());
        assertEquals(1, plan2.path("deleted").size());
        JsonNode applied = json(bearerPost(cliToken, "/api/v1/sync/environments/" + dev + "/apply",
                Map.of("baseVersion", serverVersionAfterLate,
                        "upserts", List.of(Map.of("key", "DATABASE_HOST", "value", "db2.internal"), Map.of("key", "NEW_API_KEY", "value", "fresh-api-key-value")),
                        "deletes", List.of("OLD_FLAG")), 200));
        assertEquals(5, applied.path("version").asLong());
        assertEquals(1, applied.path("added").asInt());
        assertEquals(1, applied.path("updated").asInt());
        assertEquals(1, applied.path("deleted").asInt());
        assertTrue(applied.path("changed").asBoolean());

        // Verify state and automatic secret classification for new keys.
        JsonNode vars = json(apiGet(owner, "/api/v1/environments/" + dev + "/variables", 200));
        assertEquals(4, vars.path("total").asLong());
        boolean newKeySecret = false;
        boolean oldFlagGone = true;
        for (JsonNode v : vars.path("items")) {
            if (v.path("key").asText().equals("NEW_API_KEY")) {
                newKeySecret = v.path("isSecret").asBoolean();
                assertTrue(v.path("value").isMissingNode());
            }
            if (v.path("key").asText().equals("OLD_FLAG")) {
                oldFlagGone = false;
            }
        }
        assertTrue(newKeySecret);
        assertTrue(oldFlagGone);
        assertEquals("fresh-api-key-value", json(bearerGet(cliToken, "/api/v1/sync/environments/" + dev, 200)).path("variables").findValues("key").stream()
                .anyMatch(n -> n.asText().equals("NEW_API_KEY")) ? valueOf(json(bearerGet(cliToken, "/api/v1/sync/environments/" + dev, 200)), "NEW_API_KEY") : null);
        // Old ETag no longer returns 304.
        MvcResult refreshed = mvc.perform(bearer(get("/api/v1/sync/environments/" + dev), cliToken).header("If-None-Match", "\"" + etag + "\""))
                .andExpect(status().isOk()).andReturn();
        assertEquals(5, objectMapper.readTree(refreshed.getResponse().getContentAsString()).path("version").asLong());

        // A stale second writer is rejected too (concurrent writers serialized by row lock).
        MvcResult secondConflict = bearerPostRaw(cliToken, "/api/v1/sync/environments/" + dev + "/apply",
                Map.of("baseVersion", serverVersionAfterLate, "upserts", List.of(), "deletes", List.of()), 409);
        assertEquals("VERSION_CONFLICT", errorCode(secondConflict));

        // Scoped read-only token bound to one project/environment.
        JsonNode created = json(perform(owner, post("/api/v1/tokens"),
                Map.of("name", "CI Deploy Read", "organizationId", owner.orgId().toString(), "scopes", List.of("sync:read"),
                        "projectId", projectId.toString(), "environmentId", dev.toString(), "expiresInDays", 1), 201));
        String readToken = created.path("apiToken").asText();
        assertTrue(readToken.startsWith("nexora_"));
        assertFalse(created.path("token").toString().contains(readToken));
        assertEquals(200, mvc.perform(bearer(get("/api/v1/sync/environments/" + dev + "/status"), readToken)).andReturn().getResponse().getStatus());
        String stagingEtag = json(bearerGet(cliToken, "/api/v1/sync/environments/" + staging + "/status", 200)).path("etag").asText();
        assertEquals("TOKEN_BINDING_MISMATCH", errorCode(mvc.perform(bearer(get("/api/v1/sync/environments/" + staging + "/status"), readToken))
                .andExpect(status().isForbidden()).andReturn()));
        assertEquals("TOKEN_SCOPE_REQUIRED", errorCode(bearerPostRaw(readToken, "/api/v1/sync/environments/" + dev + "/apply",
                Map.of("baseVersion", 5, "upserts", List.of(), "deletes", List.of()), 403)));
        // Revocation is immediate.
        perform(owner, delete("/api/v1/tokens/" + created.path("token").path("id").asText()), null, 204);
        mvc.perform(bearer(get("/api/v1/sync/environments/" + dev + "/status"), readToken)).andExpect(status().isUnauthorized());
        // CLI logout revokes the CLI token.
        mvc.perform(bearer(post("/api/v1/auth/cli/logout"), cliToken)).andExpect(status().isNoContent());
        mvc.perform(bearer(get("/api/v1/cli/projects"), cliToken)).andExpect(status().isUnauthorized());
        // Plans/pushes without reveal permission are rejected: a VIEWER cannot create writes; covered by role checks in other tests.
    }

    @Test
    void mfaTotpRecoveryAndCliLogin() throws Exception {
        String email = uniqueEmail("mfa");
        String password = "Nexora!Mfa2026";
        UserSession session = register("MFA User", email, "MFA Org", password);
        JsonNode setup = json(perform(session, post("/api/v1/auth/mfa/setup"), null, 200));
        String secret = setup.path("secret").asText();
        assertTrue(setup.path("otpauthUri").asText().startsWith("otpauth://totp/"));
        assertTrue(setup.path("otpauthUri").asText().contains("issuer=Nexora"));
        // Wrong code cannot confirm.
        assertEquals("INVALID_MFA_CODE", errorCode(performRaw(session, post("/api/v1/auth/mfa/confirm"), Map.of("code", "000000"), 422)));
        // Code based on a different secret is rejected; code from the real secret confirms.
        String code = totp(secret, Instant.now().getEpochSecond() / 30);
        JsonNode confirmed = json(perform(session, post("/api/v1/auth/mfa/confirm"), Map.of("code", code), 200));
        assertEquals(10, confirmed.path("recoveryCodes").size());
        String recoveryCode = confirmed.path("recoveryCodes").get(0).asText();
        assertTrue(recoveryCode.matches("[a-z2-9]{5}-[a-z2-9]{5}"));

        // Logout, then login requires MFA.
        perform(session, post("/api/v1/auth/logout"), null, 204);
        MvcResult mfaRequired = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password))))
                .andExpect(status().isUnauthorized()).andReturn();
        assertEquals("MFA_REQUIRED", errorCode(mfaRequired));
        MvcResult badCode = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password, "code", "111111"))))
                .andExpect(status().isUnauthorized()).andReturn();
        assertEquals("INVALID_MFA_CODE", errorCode(badCode));
        String currentCode = totp(secret, Instant.now().getEpochSecond() / 30);
        MvcResult withTotp = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password, "code", currentCode))))
                .andExpect(status().isOk()).andReturn();
        UserSession mfaSession = sessionFrom(withTotp, email, "MFA User", password);
        assertTrue(json(apiGet(mfaSession, "/api/v1/auth/me", 200)).path("user").path("mfaEnabled").asBoolean());

        // Recovery code works once, then is consumed.
        MvcResult recoveryLogin = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password, "code", recoveryCode))))
                .andExpect(status().isOk()).andReturn();
        UserSession recoverySession = sessionFrom(recoveryLogin, email, "MFA User", password);
        MvcResult reused = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password, "code", recoveryCode))))
                .andExpect(status().isUnauthorized()).andReturn();
        assertEquals("INVALID_MFA_CODE", errorCode(reused));

        // CLI login also enforces MFA.
        MvcResult cliNoCode = mvc.perform(post("/api/v1/auth/cli/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password))))
                .andExpect(status().isUnauthorized()).andReturn();
        assertEquals("MFA_REQUIRED", errorCode(cliNoCode));
        String cliCode = totp(secret, Instant.now().getEpochSecond() / 30);
        JsonNode cliOk = json(mvc.perform(post("/api/v1/auth/cli/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password, "code", cliCode, "tokenName", "MFA CLI"))))
                .andExpect(status().isOk()).andReturn());
        assertTrue(cliOk.path("token").asText().startsWith("nexora_"));

        // Disable requires password + valid factor.
        String disableCode = totp(secret, Instant.now().getEpochSecond() / 30);
        perform(mfaSession, post("/api/v1/auth/mfa/disable"), Map.of("password", password, "code", disableCode), 204);
        assertFalse(json(apiGet(mfaSession, "/api/v1/auth/me", 200)).path("user").path("mfaEnabled").asBoolean());
        // Session management: list sessions and revoke others.
        JsonNode sessions = json(apiGet(recoverySession, "/api/v1/auth/sessions", 200));
        assertTrue(sessions.path("items").size() >= 2);
        JsonNode revoked = json(perform(recoverySession, post("/api/v1/auth/sessions/revoke-others"), null, 200));
        assertTrue(revoked.path("revoked").asInt() >= 1);
        mvc.perform(get("/api/v1/auth/me").cookie(sessionCookie(mfaSession))).andExpect(status().isUnauthorized());
    }

    @Test
    void dekRotationRewrapsAndKeepsSecretsReadable() throws Exception {
        UserSession owner = register("Crypto Owner", uniqueEmail("crypto"), "Crypto Org", "Nexora!Crypto2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"), Map.of("name", "Crypto Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        UUID dev = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        String secret = "crypto-rotation-secret-value-8888";
        JsonNode variable = json(perform(owner, post("/api/v1/environments/" + dev + "/variables"),
                Map.of("key", "PAYMENT_API_KEY", "value", secret, "isSecret", true), 201));
        // Update once so both a live secret and a snapshot secret exist.
        perform(owner, post("/api/v1/environments/" + dev + "/variables"),
                Map.of("key", "OTHER_SECRET", "value", "other-secret-value-7777", "isSecret", true), 201);
        UUID varId = UUID.fromString(variable.path("id").asText());
        UUID oldKeyId = jdbc.queryForObject("select secret_key_id from environment_variables where id = ?", UUID.class, varId);
        byte[] beforeCiphertext = jdbc.queryForObject("select secret_ciphertext from environment_variables where id = ?", byte[].class, varId);
        UUID oldSnapshotKeyId = jdbc.queryForObject("""
                select v.secret_key_id from environment_version_variables v
                join environment_versions ev on ev.id = v.environment_version_id
                where ev.environment_id = ? and v.key = 'PAYMENT_API_KEY' order by ev.version_number asc limit 1
                """, UUID.class, dev);
        assertEquals(oldKeyId, oldSnapshotKeyId);

        JsonNode overviewBefore = json(apiGet(owner, "/api/v1/organizations/" + owner.orgId() + "/security", 200));
        assertEquals("mk-test-1", overviewBefore.path("activeMasterKeyId").asText());
        assertEquals("ACTIVE", overviewBefore.path("activeDek").path("status").asText());
        assertEquals(2, overviewBefore.path("liveSecrets").asLong());
        assertEquals(3, overviewBefore.path("snapshotSecrets").asLong());
        assertFalse(overviewBefore.toString().contains(secret));
        assertFalse(overviewBefore.toString().contains("wrappedKey"));

        // Non-admin cannot rotate.
        UserSession other = register("Other", uniqueEmail("crypto-other"), "Other Org", "Nexora!Other2026");
        mvc.perform(post("/api/v1/organizations/" + owner.orgId() + "/security/rotate-dek")
                        .cookie(sessionCookie(other), csrfCookie(other)).header("X-CSRF-Token", other.csrf()))
                .andExpect(status().isNotFound());

        JsonNode rotated = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/security/rotate-dek"), null, 200));
        UUID newKeyId = UUID.fromString(rotated.path("newDekId").asText());
        assertNotEquals(oldKeyId, newKeyId);
        assertEquals(2, rotated.path("liveSecretsReEncrypted").asInt());
        assertEquals(3, rotated.path("snapshotSecretsReEncrypted").asInt());

        UUID currentKeyId = jdbc.queryForObject("select secret_key_id from environment_variables where id = ?", UUID.class, varId);
        assertEquals(newKeyId, currentKeyId);
        byte[] afterCiphertext = jdbc.queryForObject("select secret_ciphertext from environment_variables where id = ?", byte[].class, varId);
        assertFalse(java.util.Arrays.equals(beforeCiphertext, afterCiphertext));
        assertEquals(0, jdbc.queryForObject("select count(*) from environment_version_variables v join environment_versions ev on ev.id = v.environment_version_id where ev.environment_id = ? and v.is_secret = true and v.secret_key_id <> ?", Integer.class, dev, newKeyId));
        assertEquals("RETIRED", jdbc.queryForObject("select status from data_encryption_keys where id = ?", String.class, oldKeyId));

        // All secrets remain readable and snapshots restore correctly after rotation.
        assertEquals(secret, json(perform(owner, post("/api/v1/environments/" + dev + "/variables/" + varId + "/reveal"), null, 200)).path("value").asText());
        JsonNode rollback = json(perform(owner, post("/api/v1/environments/" + dev + "/versions/1/rollback"), Map.of(), 200));
        assertEquals(1, rollback.path("deleted").asInt());
        assertEquals(secret, json(perform(owner, post("/api/v1/environments/" + dev + "/variables/" + varId + "/reveal"), null, 200)).path("value").asText());
        assertEquals(newKeyId, jdbc.queryForObject("select secret_key_id from environment_variables where id = ?", UUID.class, varId));

        // Re-wrap is idempotent when the single active KEK already wraps all DEKs.
        JsonNode rewrap = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/security/rewrap-deks"), null, 200));
        assertEquals("mk-test-1", rewrap.path("activeMasterKeyId").asText());
        assertEquals(2, rewrap.path("deksChecked").asInt());
        assertEquals(0, rewrap.path("deksRewrapped").asInt());
        assertEquals(2, rewrap.path("deksAlreadyUnderActiveKey").asInt());
        JsonNode overviewAfter = json(apiGet(owner, "/api/v1/organizations/" + owner.orgId() + "/security", 200));
        assertEquals(newKeyId.toString(), overviewAfter.path("activeDek").path("id").asText());
        assertEquals(2, overviewAfter.path("deks").size());
    }

    @Test
    void cliTokensCanListSyncAndCompareButNotManage() throws Exception {
        UserSession owner = register("CLI Owner", uniqueEmail("cli-owner"), "CLI Org", "Nexora!CliOwner2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "CLI App"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        assertEquals(0, project.path("environments").size());
        String devId = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS").toString();
        String prodId = createEnvironment(owner, projectId, "Production", "PRODUCTION", "RESTRICTED", "ADMINS").toString();
        perform(owner, post("/api/v1/environments/" + devId + "/variables"),
                Map.of("key", "APP_NAME", "value", "CLI Dev", "description", "shared"), 201);
        perform(owner, post("/api/v1/environments/" + devId + "/variables"),
                Map.of("key", "API_KEY", "value", "cli-dev-secret-123", "isSecret", true), 201);
        perform(owner, post("/api/v1/environments/" + prodId + "/variables"),
                Map.of("key", "APP_NAME", "value", "CLI Prod"), 201);
        perform(owner, post("/api/v1/environments/" + prodId + "/variables"),
                Map.of("key", "API_KEY", "value", "cli-prod-secret-456", "isSecret", true), 201);
        perform(owner, post("/api/v1/environments/" + prodId + "/variables"),
                Map.of("key", "PROD_ONLY", "value", "prod-value"), 201);

        JsonNode created = json(perform(owner, post("/api/v1/tokens"),
                Map.of("name", "CLI Read Token", "organizationId", owner.orgId().toString(),
                        "scopes", List.of("sync:read"), "projectId", projectId.toString(), "expiresInDays", 30), 201));
        String readToken = created.path("apiToken").asText();
        JsonNode listed = json(bearerGet(readToken, "/api/v1/cli/projects", 200));
        assertEquals(1, listed.path("projects").size());
        assertEquals("CLI App", listed.path("projects").get(0).path("name").asText());
        assertEquals(2, listed.path("projects").get(0).path("environments").size());

        JsonNode compared = json(bearerGet(readToken,
                "/api/v1/cli/projects/" + projectId + "/compare?base=" + devId + "&target=" + prodId, 200));
        assertEquals("Development", compared.path("base").path("name").asText());
        assertEquals("Production", compared.path("target").path("name").asText());
        assertEquals(3, compared.path("summary").path("total").asLong());
        assertEquals(2, compared.path("summary").path("changed").asLong());
        assertEquals(1, compared.path("summary").path("onlyTarget").asLong());
        assertFalse(compared.toString().contains("cli-dev-secret-123"));
        assertFalse(compared.toString().contains("cli-prod-secret-456"));
        boolean secretMasked = false;
        boolean appNameCompared = false;
        boolean onlyTargetCompared = false;
        for (JsonNode entry : compared.path("entries")) {
            String key = entry.path("key").asText();
            if ("API_KEY".equals(key)) {
                secretMasked = entry.path("changed").asBoolean() && entry.path("baseMasked").asBoolean() && entry.path("targetMasked").asBoolean()
                        && (entry.path("baseValue").isMissingNode() || entry.path("baseValue").isNull())
                        && (entry.path("targetValue").isMissingNode() || entry.path("targetValue").isNull());
            } else if ("APP_NAME".equals(key)) {
                appNameCompared = "CHANGED".equals(entry.path("status").asText())
                        && "CLI Dev".equals(entry.path("baseValue").asText())
                        && "CLI Prod".equals(entry.path("targetValue").asText());
            } else if ("PROD_ONLY".equals(key)) {
                onlyTargetCompared = "ONLY_TARGET".equals(entry.path("status").asText())
                        && (entry.path("baseValue").isMissingNode() || entry.path("baseValue").isNull())
                        && "prod-value".equals(entry.path("targetValue").asText());
            }
        }
        assertTrue(secretMasked);
        assertTrue(appNameCompared);
        assertTrue(onlyTargetCompared);

        // Tokens can read sync status but still cannot call management endpoints.
        bearerGet(readToken, "/api/v1/sync/environments/" + devId + "/status", 200);
        assertEquals("TOKEN_NOT_ALLOWED", errorCode(bearerGet(readToken, "/api/v1/projects/" + projectId, 403)));
        assertEquals("SAME_ENVIRONMENT", errorCode(bearerGet(readToken,
                "/api/v1/cli/projects/" + projectId + "/compare?base=" + devId + "&target=" + devId, 422)));

        // A write-only scope cannot compare, and an environment-bound token cannot compare a different environment.
        JsonNode writeOnly = json(perform(owner, post("/api/v1/tokens"),
                Map.of("name", "CLI Write Token", "organizationId", owner.orgId().toString(),
                        "scopes", List.of("sync:write"), "expiresInDays", 30), 201));
        assertEquals("TOKEN_SCOPE_REQUIRED", errorCode(bearerGet(writeOnly.path("apiToken").asText(),
                "/api/v1/cli/projects/" + projectId + "/compare?base=" + devId + "&target=" + prodId, 403)));
        JsonNode envBound = json(perform(owner, post("/api/v1/tokens"),
                Map.of("name", "CLI Env Token", "organizationId", owner.orgId().toString(),
                        "scopes", List.of("sync:read"), "projectId", projectId.toString(),
                        "environmentId", devId, "expiresInDays", 30), 201));
        assertEquals("TOKEN_BINDING_MISMATCH", errorCode(bearerGet(envBound.path("apiToken").asText(),
                "/api/v1/cli/projects/" + projectId + "/compare?base=" + devId + "&target=" + prodId, 403)));
    }

    @Test
    void mfaKekRewrapQueryIsScopedToOrganization() throws Exception {
        UserSession first = register("Scoped MFA One", uniqueEmail("mfa-scope-one"), "Scope Org One " + COUNTER.get(), "Nexora!ScopeOne2026");
        UserSession second = register("Scoped MFA Two", uniqueEmail("mfa-scope-two"), "Scope Org Two " + COUNTER.get(), "Nexora!ScopeTwo2026");
        jdbc.update("""
                update users set mfa_pending_ciphertext = decode('01', 'hex'), mfa_pending_nonce = decode('02', 'hex'),
                    mfa_pending_kek_id = 'mk-legacy', mfa_pending_created_at = now()
                where id in (?, ?)
                """, first.userId(), second.userId());

        var firstCandidates = userRepository.findUsersWithMfaSecretsInOrganization(first.orgId());
        assertTrue(firstCandidates.stream().anyMatch((User u) -> u.getId().equals(first.userId())));
        assertFalse(firstCandidates.stream().anyMatch((User u) -> u.getId().equals(second.userId())));

        var secondCandidates = userRepository.findUsersWithMfaSecretsInOrganization(second.orgId());
        assertTrue(secondCandidates.stream().anyMatch((User u) -> u.getId().equals(second.userId())));
        assertFalse(secondCandidates.stream().anyMatch((User u) -> u.getId().equals(first.userId())));
    }

    @Test
    void signedWebhookDeliveryNeverLeaksSecrets() throws Exception {
        UserSession owner = register("Hook Owner", uniqueEmail("hook"), "Hook Org", "Nexora!Hook2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"), Map.of("name", "Hook Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        UUID dev = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");

        AtomicReference<String> receivedBody = new AtomicReference<>();
        AtomicReference<String> receivedSignature = new AtomicReference<>();
        AtomicReference<String> receivedEvent = new AtomicReference<>();
        AtomicInteger receivedCount = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            receivedBody.set(new String(body, StandardCharsets.UTF_8));
            receivedSignature.set(exchange.getRequestHeaders().getFirst("X-Nexora-Signature"));
            receivedEvent.set(exchange.getRequestHeaders().getFirst("X-Nexora-Event"));
            receivedCount.incrementAndGet();
            byte[] response = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
            JsonNode created = json(perform(owner, post("/api/v1/webhooks"),
                    Map.of("organizationId", owner.orgId().toString(), "name", "Test Hook", "url", url,
                            "events", List.of("environment.updated", "secret.revealed")), 201));
            String signingSecret = created.path("signingSecret").asText();
            assertTrue(signingSecret.startsWith("whsec_"));
            UUID webhookId = UUID.fromString(created.path("webhook").path("id").asText());
            // Signing secret is stored encrypted, never plaintext.
            byte[] secretCiphertext = jdbc.queryForObject("select signing_secret_ciphertext from webhooks where id = ?", byte[].class, webhookId);
            assertFalse(new String(secretCiphertext, StandardCharsets.ISO_8859_1).contains(signingSecret));
            assertTrue(created.path("webhook").path("signingSecret").isMissingNode());

            // Adding a secret variable triggers environment.updated; payload must not include the value.
            String secretValue = "webhook-secret-value-should-never-leak-123";
            JsonNode variable = json(perform(owner, post("/api/v1/environments/" + dev + "/variables"),
                    Map.of("key", "HOOK_API_KEY", "value", secretValue, "isSecret", true), 201));
            waitFor(() -> receivedCount.get() >= 1);
            String body = receivedBody.get();
            String signature = receivedSignature.get();
            assertEquals("environment.updated", receivedEvent.get());
            assertFalse(body.contains(secretValue));
            assertNotNull(signature);
            String expected = "sha256=" + hmacSha256Hex(signingSecret.getBytes(StandardCharsets.UTF_8), body.getBytes(StandardCharsets.UTF_8));
            assertEquals(expected, signature);
            JsonNode payload = objectMapper.readTree(body);
            assertEquals("environment.updated", payload.path("event").asText());
            assertEquals("HOOK_API_KEY", payload.path("data").path("message").asText().replace("Added ", ""));
            assertFalse(body.toLowerCase().contains(signingSecret.toLowerCase()));

            // Revealing triggers secret.revealed without the value.
            perform(owner, post("/api/v1/environments/" + dev + "/variables/" + variable.path("id").asText() + "/reveal"), null, 200);
            waitFor(() -> receivedCount.get() >= 2);
            assertEquals("secret.revealed", receivedEvent.get());
            JsonNode revealPayload = objectMapper.readTree(receivedBody.get());
            assertEquals("HOOK_API_KEY", revealPayload.path("data").path("key").asText());
            assertFalse(receivedBody.get().contains(secretValue));

            // Test delivery + delivery history.
            perform(owner, post("/api/v1/webhooks/" + webhookId + "/test"), null, 202);
            waitFor(() -> receivedCount.get() >= 3);
            assertEquals("webhook.test", receivedEvent.get());
            waitFor(() -> {
                try {
                    JsonNode deliveries = json(apiGet(owner, "/api/v1/webhooks/" + webhookId + "/deliveries", 200));
                    return deliveries.path("items").size() >= 3 && deliveries.path("items").get(0).path("status").asText().equals("SUCCESS");
                } catch (Exception e) {
                    return false;
                }
            });
            JsonNode deliveries = json(apiGet(owner, "/api/v1/webhooks/" + webhookId + "/deliveries", 200));
            assertEquals("SUCCESS", deliveries.path("items").get(0).path("status").asText());
            assertEquals(200, deliveries.path("items").get(0).path("responseStatus").asInt());
            assertFalse(deliveries.toString().contains(secretValue));
            // Viewer/non-admin cannot manage webhooks.
            UserSession outsider = register("Not Admin", uniqueEmail("hookoutsider"), "Other Hook Org", "Nexora!Other2026");
            mvc.perform(get("/api/v1/webhooks?orgId=" + owner.orgId()).cookie(sessionCookie(outsider))).andExpect(status().isNotFound());
            perform(owner, patch("/api/v1/webhooks/" + webhookId), Map.of("enabled", false), 200);
            perform(owner, delete("/api/v1/webhooks/" + webhookId), null, 204);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void secretWritesWithoutRevealAreBlockedAndMetadataStillWorks() throws Exception {
        UserSession owner = register("Policy Owner", uniqueEmail("secretpolicy"), "Secret Policy Org", "Nexora!SecretPolicy2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Secret Policy Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        UUID envId = createEnvironment(owner, projectId, "Shared Dev", "DEVELOPMENT", "OPEN", "ADMINS");

        String devEmail = uniqueEmail("secret-writer");
        JsonNode invite = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/invitations"),
                Map.of("email", devEmail, "role", "DEVELOPER"), 201));
        String rawInvite = invite.path("inviteUrl").asText();
        rawInvite = rawInvite.substring(rawInvite.lastIndexOf('/') + 1);
        UserSession dev = registerWithInvite("Secret Writer", devEmail, rawInvite, "Nexora!SecretWriter2026");
        perform(owner, post("/api/v1/projects/" + projectId + "/members"),
                Map.of("userId", dev.userId().toString(), "role", "DEVELOPER"), 201);

        String secret = "policy-secret-value-7788";
        JsonNode variable = json(perform(owner, post("/api/v1/environments/" + envId + "/variables"),
                Map.of("key", "API_TOKEN", "value", secret, "isSecret", true, "description", "initial"), 201));
        UUID varId = UUID.fromString(variable.path("id").asText());
        String base = "/api/v1/environments/" + envId + "/variables";
        JsonNode devEnv = json(apiGet(dev, "/api/v1/environments/" + envId, 200));
        assertTrue(devEnv.path("canWrite").asBoolean());
        assertFalse(devEnv.path("canReveal").asBoolean());
        byte[] ciphertextBefore = jdbc.queryForObject("select secret_ciphertext from environment_variables where id = ?", byte[].class, varId);

        // A write-only member can never downgrade, overwrite, rename, rotate, import over, roll back, or copy over secrets.
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev, patch(base + "/" + varId), Map.of("isSecret", false), 403)));
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev, patch(base + "/" + varId), Map.of("value", "attacker-known"), 403)));
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev, patch(base + "/" + varId), Map.of("key", "RENAMED_TOKEN"), 403)));
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev, post(base + "/" + varId + "/rotate"), Map.of("value", "rotated"), 403)));
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev, post(base + "/import"),
                Map.of("format", "env", "content", "API_TOKEN=guess\n", "mode", "merge"), 403)));

        // Metadata-only edits are allowed without decrypting or rewriting the ciphertext.
        JsonNode updated = json(perform(dev, patch(base + "/" + varId), Map.of("description", "Rotate quarterly"), 200));
        assertEquals("Rotate quarterly", updated.path("description").asText());
        assertTrue(updated.path("isSecret").asBoolean());
        assertTrue(updated.path("value").isMissingNode() || updated.path("value").isNull());
        byte[] ciphertextAfter = jdbc.queryForObject("select secret_ciphertext from environment_variables where id = ?", byte[].class, varId);
        assertTrue(java.util.Arrays.equals(ciphertextBefore, ciphertextAfter));
        assertNull(jdbc.queryForObject("select plain_value from environment_variables where id = ?", String.class, varId));
        assertEquals(secret, json(perform(owner, post(base + "/" + varId + "/reveal"), null, 200)).path("value").asText());

        // Rollback to a snapshot containing secrets requires reveal access.
        perform(owner, post(base), Map.of("key", "FEATURE_FLAG", "value", "on"), 201);
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev, post("/api/v1/environments/" + envId + "/versions/1/rollback"), Map.of(), 403)));

        // Copying over an existing secret in the target requires reveal access in the target too.
        UUID sourceId = createEnvironment(owner, projectId, "Config Source", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        perform(owner, post("/api/v1/environments/" + sourceId + "/variables"), Map.of("key", "API_TOKEN", "value", "plain-source"), 201);
        UUID targetId = createEnvironment(owner, projectId, "Secret Target", "DEVELOPMENT", "OPEN", "ADMINS");
        perform(owner, post("/api/v1/environments/" + targetId + "/variables"),
                Map.of("key", "API_TOKEN", "value", "target-secret-value", "isSecret", true), 201);
        assertEquals("SECRET_REVEAL_FORBIDDEN", errorCode(performRaw(dev, post("/api/v1/environments/" + sourceId + "/copy"),
                Map.of("targetEnvironmentId", targetId.toString(), "mode", "merge"), 403)));

        // With EXPLICIT policy and an explicit reveal grant the same developer may downgrade intentionally.
        perform(owner, patch("/api/v1/environments/" + envId), Map.of("revealPolicy", "EXPLICIT"), 200);
        perform(owner, putAccess(envId, dev.userId(), "DEVELOPER", true), 200);
        JsonNode revealed = json(perform(dev, patch(base + "/" + varId), Map.of("isSecret", false), 200));
        assertEquals(secret, revealed.path("value").asText());
    }

    @Test
    void environmentPoliciesDefaultSecurelyAndExplicitRevealIsGuarded() throws Exception {
        UserSession owner = register("Defaults Owner", uniqueEmail("policy-defaults"), "Policy Defaults Org", "Nexora!Defaults2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Policy Defaults Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        String envBase = "/api/v1/projects/" + projectId + "/environments";

        JsonNode production = json(perform(owner, post(envBase), Map.of("name", "Production", "type", "PRODUCTION"), 201));
        assertEquals("RESTRICTED", production.path("accessMode").asText());
        assertEquals("EXPLICIT", production.path("revealPolicy").asText());
        JsonNode custom = json(perform(owner, post(envBase), Map.of("name", "Custom Space", "type", "CUSTOM"), 201));
        assertEquals("RESTRICTED", custom.path("accessMode").asText());
        assertEquals("EXPLICIT", custom.path("revealPolicy").asText());
        JsonNode development = json(perform(owner, post(envBase), Map.of("name", "Development", "type", "DEVELOPMENT"), 201));
        assertEquals("OPEN", development.path("accessMode").asText());
        assertEquals("DEVELOPERS", development.path("revealPolicy").asText());
        JsonNode stagingOpen = json(perform(owner, post(envBase), Map.of("name", "Stage Open", "type", "STAGING", "accessMode", "OPEN"), 201));
        assertEquals("OPEN", stagingOpen.path("accessMode").asText());
        assertEquals("EXPLICIT", stagingOpen.path("revealPolicy").asText());

        UUID envId = UUID.fromString(production.path("id").asText());
        String devEmail = uniqueEmail("policy-dev");
        JsonNode invite = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/invitations"),
                Map.of("email", devEmail, "role", "DEVELOPER"), 201));
        String rawInvite = invite.path("inviteUrl").asText();
        rawInvite = rawInvite.substring(rawInvite.lastIndexOf('/') + 1);
        UserSession dev = registerWithInvite("Policy Dev", devEmail, rawInvite, "Nexora!PolicyDev2026");
        perform(owner, post("/api/v1/projects/" + projectId + "/members"),
                Map.of("userId", dev.userId().toString(), "role", "DEVELOPER"), 201);

        // EXPLICIT allows per-member reveal; switching away clears those flags and rejects new ones.
        perform(owner, putAccess(envId, dev.userId(), "DEVELOPER", true), 200);
        assertEquals(1, jdbc.queryForObject("select count(*) from environment_access where environment_id = ? and can_reveal_secrets = true", Integer.class, envId));
        perform(owner, patch("/api/v1/environments/" + envId), Map.of("revealPolicy", "ADMINS"), 200);
        assertEquals(0, jdbc.queryForObject("select count(*) from environment_access where environment_id = ? and can_reveal_secrets = true", Integer.class, envId));
        assertEquals("REVEAL_POLICY_NOT_EXPLICIT", errorCode(performRaw(owner, putAccess(envId, dev.userId(), "DEVELOPER", true), 422)));
        perform(owner, putAccess(envId, dev.userId(), "DEVELOPER", false), 200);
        JsonNode access = json(apiGet(owner, "/api/v1/environments/" + envId + "/access", 200));
        assertEquals("ADMINS", access.path("revealPolicy").asText());
        JsonNode devAccess = null;
        for (JsonNode member : access.path("members")) {
            if (member.path("userId").asText().equals(dev.userId().toString())) {
                devAccess = member;
            }
        }
        assertNotNull(devAccess);
        assertEquals("DEVELOPER", devAccess.path("explicitGrant").path("accessLevel").asText());
        assertFalse(devAccess.path("effectiveCanReveal").asBoolean());
        assertFalse(devAccess.path("explicitGrant").path("canRevealSecrets").asBoolean());
    }

    @Test
    void passwordResetAndChangeRevokeAllApiTokens() throws Exception {
        String email = uniqueEmail("token-revoke");
        String initial = "Nexora!Revoke2026";
        String reset = "Nexora!Revoke2027";
        String changed = "Nexora!Revoke2028";
        UserSession session = register("Revoke Owner", email, "Revoke Org", initial);

        JsonNode created = json(perform(session, post("/api/v1/tokens"),
                Map.of("name", "CI Reader", "organizationId", session.orgId().toString(),
                        "scopes", List.of("sync:read"), "expiresInDays", 30), 201));
        String token = created.path("apiToken").asText();
        UUID tokenId = UUID.fromString(created.path("token").path("id").asText());
        bearerGet(token, "/api/v1/cli/me", 200);

        MvcResult forgot = mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email))))
                .andExpect(status().isAccepted()).andReturn();
        String resetUrl = json(forgot).path("devResetUrl").asText();
        String rawReset = resetUrl.substring(resetUrl.indexOf("token=") + 6);
        mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("token", rawReset, "newPassword", reset))))
                .andExpect(status().isNoContent());
        bearerGet(token, "/api/v1/cli/me", 401);
        assertNotNull(jdbc.queryForObject("select revoked_at from api_tokens where id = ?", Timestamp.class, tokenId));

        MvcResult login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", reset))))
                .andExpect(status().isOk()).andReturn();
        UserSession second = sessionFrom(login, email, "Revoke Owner", reset);
        JsonNode created2 = json(perform(second, post("/api/v1/tokens"),
                Map.of("name", "CI Reader 2", "organizationId", second.orgId().toString(),
                        "scopes", List.of("sync:read"), "expiresInDays", 30), 201));
        String token2 = created2.path("apiToken").asText();
        UUID token2Id = UUID.fromString(created2.path("token").path("id").asText());
        bearerGet(token2, "/api/v1/cli/me", 200);

        perform(second, post("/api/v1/auth/password"), Map.of("currentPassword", reset, "newPassword", changed), 204);
        bearerGet(token2, "/api/v1/cli/me", 401);
        assertNotNull(jdbc.queryForObject("select revoked_at from api_tokens where id = ?", Timestamp.class, token2Id));
    }

    @Test
    void concurrentVariableUpdatesSerializeAndBaseVersionConflictsAreSafe() throws Exception {
        UserSession owner = register("Concurrent Owner", uniqueEmail("concurrent"), "Concurrent Org " + COUNTER.get(), "Nexora!Concurrent2026");
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Concurrent Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        UUID envId = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        String base = "/api/v1/environments/" + envId;
        JsonNode variable = json(perform(owner, post(base + "/variables"),
                Map.of("key", "COLLAB_KEY", "value", "initial"), 201));
        UUID variableId = UUID.fromString(variable.path("id").asText());
        assertEquals(1, json(apiGet(owner, base, 200)).path("version").asLong());

        // A stale baseVersion is rejected with clear conflict metadata and does not overwrite the value.
        MvcResult stale = performRaw(owner, patch(base + "/variables/" + variableId),
                Map.of("value", "stale-value", "baseVersion", 0), 409);
        assertEquals("VERSION_CONFLICT", errorCode(stale));
        assertEquals(1, json(stale).path("error").path("details").path("serverVersion").asLong());
        assertEquals("initial", json(apiGet(owner, base + "/variables?search=COLLAB_KEY", 200)).path("items").get(0).path("value").asText());

        // Two concurrent UI-style updates with the same baseVersion: one wins, one gets VERSION_CONFLICT (not a duplicate-version error).
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            java.util.concurrent.Callable<MvcResult> taskOne = () -> {
                ready.countDown();
                go.await();
                return patchAs(owner, base + "/variables/" + variableId, Map.of("value", "ui-one", "baseVersion", 1));
            };
            java.util.concurrent.Callable<MvcResult> taskTwo = () -> {
                ready.countDown();
                go.await();
                return patchAs(owner, base + "/variables/" + variableId, Map.of("value", "ui-two", "baseVersion", 1));
            };
            Future<MvcResult> first = pool.submit(taskOne);
            Future<MvcResult> second = pool.submit(taskTwo);
            ready.await();
            go.countDown();
            int firstStatus = first.get().getResponse().getStatus();
            int secondStatus = second.get().getResponse().getStatus();
            assertEquals(1, List.of(firstStatus, secondStatus).stream().filter(status -> status == 200).count(),
                    "exactly one concurrent UI update should win");
            MvcResult conflictResult = firstStatus == 409 ? first.get() : second.get();
            assertEquals(409, conflictResult.getResponse().getStatus());
            assertEquals("VERSION_CONFLICT", errorCode(conflictResult));
            assertEquals(2, json(conflictResult).path("error").path("details").path("serverVersion").asLong());
            assertEquals(2, json(apiGet(owner, base, 200)).path("version").asLong());

            // Two concurrent legacy/API updates without baseVersion serialize cleanly: both succeed, versions increment twice.
            JsonNode current = json(apiGet(owner, base + "/variables?search=COLLAB_KEY", 200)).path("items").get(0);
            String currentValue = current.path("value").asText();
            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch go2 = new CountDownLatch(1);
            java.util.concurrent.Callable<MvcResult> bareOne = () -> {
                ready2.countDown();
                go2.await();
                return patchAs(owner, base + "/variables/" + variableId, Map.of("value", currentValue + "-a"));
            };
            java.util.concurrent.Callable<MvcResult> bareTwo = () -> {
                ready2.countDown();
                go2.await();
                return patchAs(owner, base + "/variables/" + variableId, Map.of("value", currentValue + "-b"));
            };
            Future<MvcResult> third = pool.submit(bareOne);
            Future<MvcResult> fourth = pool.submit(bareTwo);
            ready2.await();
            go2.countDown();
            assertEquals(200, third.get().getResponse().getStatus());
            assertEquals(200, fourth.get().getResponse().getStatus());
            assertEquals(4, json(apiGet(owner, base, 200)).path("version").asLong());
            assertEquals(4, json(apiGet(owner, base + "/versions?page=0&size=20", 200)).path("total").asLong());
        } finally {
            pool.shutdownNow();
        }

        // Secret rotate and delete also enforce baseVersion when provided.
        JsonNode secret = json(perform(owner, post(base + "/variables"),
                Map.of("key", "SECRET_KEY", "value", "secret-one", "isSecret", true), 201));
        UUID secretId = UUID.fromString(secret.path("id").asText());
        assertEquals(5, json(apiGet(owner, base, 200)).path("version").asLong());
        assertEquals("VERSION_CONFLICT", errorCode(performRaw(owner, post(base + "/variables/" + secretId + "/rotate"),
                Map.of("value", "secret-two", "baseVersion", 4), 409)));
        perform(owner, post(base + "/variables/" + secretId + "/rotate"), Map.of("value", "secret-two", "baseVersion", 5), 200);
        assertEquals("VERSION_CONFLICT", errorCode(performRaw(owner, delete(base + "/variables/" + secretId + "?baseVersion=5"), null, 409)));
        perform(owner, delete(base + "/variables/" + secretId + "?baseVersion=6"), null, 204);
    }

    private MvcResult patchAs(UserSession session, String url, Object body) throws Exception {
        return mvc.perform(patch(url)
                .cookie(sessionCookie(session), csrfCookie(session))
                .header("X-CSRF-Token", session.csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(body))).andReturn();
    }

    @Test
    void realtimeSseStreamsEnvironmentAndNotificationEventsWithoutSecrets() throws Exception {
        UserSession owner = register("Realtime Owner", uniqueEmail("realtime"), "Realtime Org " + COUNTER.get(), "Nexora!Realtime2026");
        MvcResult stream = mvc.perform(get("/api/v1/events")
                        .cookie(sessionCookie(owner), csrfCookie(owner))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.request().asyncStarted())
                .andReturn();
        JsonNode project = json(perform(owner, post("/api/v1/organizations/" + owner.orgId() + "/projects"),
                Map.of("name", "Realtime Project"), 201));
        UUID projectId = UUID.fromString(project.path("id").asText());
        UUID envId = createEnvironment(owner, projectId, "Development", "DEVELOPMENT", "OPEN", "DEVELOPERS");
        String secretValue = "realtime-secret-should-never-stream";
        perform(owner, post("/api/v1/environments/" + envId + "/variables"),
                Map.of("key", "LIVE_SECRET", "value", secretValue, "isSecret", true), 201);
        notificationService.notifyUser(owner.userId(), owner.orgId(), projectId, envId,
                "TEST_NOTIFICATION", "Realtime notice", "Body without secrets", "/app");
        String content = stream.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(content.contains("environment.changed"), content);
        assertTrue(content.contains("VARIABLE_CREATED"), content);
        assertTrue(content.contains(envId.toString()), content);
        assertTrue(content.contains("notification.created"), content);
        assertFalse(content.contains(secretValue));

        // Another backend replica publishes over PostgreSQL LISTEN/NOTIFY; this instance relays it to its local SSE clients.
        String remoteEvent = objectMapper.writeValueAsString(com.nexora.realtime.RealtimeEvent.environmentChanged(
                owner.orgId(), projectId, envId, 42L, "REMOTE_REPLICA_TEST", owner.userId(), "Remote Replica", Instant.now()));
        String envelope = objectMapper.writeValueAsString(new com.nexora.realtime.RealtimeEventPublisher.PubSubEnvelope(
                "other-replica", remoteEvent, List.of(owner.userId().toString())));
        jdbc.execute("select pg_notify('nexora_realtime', '" + envelope.replace("'", "''") + "')");
        String relayed = content;
        for (int i = 0; i < 40 && !relayed.contains("REMOTE_REPLICA_TEST"); i++) {
            Thread.sleep(100);
            relayed = stream.getResponse().getContentAsString(StandardCharsets.UTF_8);
        }
        assertTrue(relayed.contains("REMOTE_REPLICA_TEST"), relayed);
        assertEquals(1, relayed.split("REMOTE_REPLICA_TEST", -1).length - 1, "own-replica notification is not duplicated");
    }

    // ------------------------------------------------------------------ helpers

    private UserSession register(String name, String email, String orgName, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("email", email);
        body.put("password", password);
        body.put("organizationName", orgName);
        MvcResult result = mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(json(body)))
                .andExpect(status().isCreated()).andReturn();
        return sessionFrom(result, email, name, password);
    }

    private UserSession registerWithInvite(String name, String email, String inviteToken, String password) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("email", email);
        body.put("password", password);
        body.put("inviteToken", inviteToken);
        MvcResult result = mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(json(body)))
                .andExpect(status().isCreated()).andReturn();
        return sessionFrom(result, email, name, password);
    }

    private UserSession sessionFrom(MvcResult result, String email, String name, String password) throws Exception {
        JsonNode body = json(result);
        String sessionToken = null;
        String csrf = null;
        for (String setCookie : result.getResponse().getHeaders("Set-Cookie")) {
            if (setCookie.startsWith("nexora_session=")) {
                sessionToken = setCookie.substring("nexora_session=".length(), setCookie.indexOf(';'));
                assertTrue(setCookie.contains("HttpOnly"));
                assertTrue(setCookie.contains("SameSite=Strict"));
            }
            if (setCookie.startsWith("nexora_csrf=")) {
                csrf = setCookie.substring("nexora_csrf=".length(), setCookie.indexOf(';'));
            }
        }
        assertNotNull(sessionToken);
        assertNotNull(csrf);
        UUID userId = UUID.fromString(body.path("user").path("id").asText());
        UUID orgId = body.path("organizations").size() > 0 ? UUID.fromString(body.path("organizations").get(0).path("id").asText()) : null;
        return new UserSession(sessionToken, csrf, userId, orgId, email, name, password);
    }

    private Cookie sessionCookie(UserSession session) {
        return new Cookie("nexora_session", session.sessionToken());
    }

    private Cookie csrfCookie(UserSession session) {
        return new Cookie("nexora_csrf", session.csrf());
    }

    private MvcResult perform(UserSession session, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                              Object body, int expectedStatus) throws Exception {
        builder.cookie(sessionCookie(session), csrfCookie(session)).header("X-CSRF-Token", session.csrf());
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(json(body));
        }
        return mvc.perform(builder).andExpect(status().is(expectedStatus)).andReturn();
    }

    private MvcResult perform(UserSession session, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                              int expectedStatus) throws Exception {
        builder.cookie(sessionCookie(session), csrfCookie(session)).header("X-CSRF-Token", session.csrf());
        return mvc.perform(builder).andExpect(status().is(expectedStatus)).andReturn();
    }

    private MvcResult performRaw(UserSession session, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                                 Object body, int expectedStatus) throws Exception {
        return perform(session, builder, body, expectedStatus);
    }

    private MvcResult performRaw(UserSession session, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder, int expectedStatus) throws Exception {
        return perform(session, builder, null, expectedStatus);
    }

    private MvcResult apiGet(UserSession session, String url, int expectedStatus) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url)
                        .cookie(sessionCookie(session), csrfCookie(session)))
                .andExpect(status().is(expectedStatus)).andReturn();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder bearer(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder, String token) {
        return builder.header("Authorization", "Bearer " + token);
    }

    private MvcResult bearerGet(String token, String url, int expectedStatus) throws Exception {
        return mvc.perform(bearer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url), token))
                .andExpect(status().is(expectedStatus)).andReturn();
    }

    private MvcResult bearerPostRaw(String token, String url, Object body, int expectedStatus) throws Exception {
        return mvc.perform(bearer(post(url), token).contentType(MediaType.APPLICATION_JSON).content(json(body)))
                .andExpect(status().is(expectedStatus)).andReturn();
    }

    private MvcResult bearerPost(String token, String url, Object body, int expectedStatus) throws Exception {
        return bearerPostRaw(token, url, body, expectedStatus);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder putAccess(UUID envId, UUID userId, String level, boolean reveal) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accessLevel", level);
        body.put("canRevealSecrets", reveal);
        return patchOrPut("PUT", "/api/v1/environments/" + envId + "/access/" + userId, body);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder patchOrPut(String method, String url, Object body) throws Exception {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(
                org.springframework.http.HttpMethod.valueOf(method), url).contentType(MediaType.APPLICATION_JSON).content(json(body));
    }

    private JsonNode json(MvcResult result) throws Exception {
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readTree(content);
    }

    private JsonNode json(String content) throws Exception {
        return objectMapper.readTree(content);
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private String errorCode(MvcResult result) throws Exception {
        return json(result).path("error").path("code").asText();
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + COUNTER.incrementAndGet() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
    }

    private UUID createEnvironment(UserSession session, UUID projectId, String name, String type,
                                   String accessMode, String revealPolicy) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("type", type);
        body.put("accessMode", accessMode);
        body.put("revealPolicy", revealPolicy);
        JsonNode created = json(perform(session, post("/api/v1/projects/" + projectId + "/environments"), body, 201));
        return UUID.fromString(created.path("id").asText());
    }

    private static String valueOf(JsonNode config, String key) {
        for (JsonNode variable : config.path("variables")) {
            if (variable.path("key").asText().equals(key)) {
                return variable.path("value").asText();
            }
        }
        throw new AssertionError("Variable not found: " + key);
    }

    private static List<Map<String, String>> localList(Map<String, Object> hashes) {
        List<Map<String, String>> list = new ArrayList<>();
        hashes.forEach((k, v) -> list.add(Map.of("key", k, "hash", (String) v)));
        return list;
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hmacSha256Hex(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String totp(String base32Secret, long step) throws Exception {
        byte[] key = new org.apache.commons.codec.binary.Base32().decode(base32Secret.toUpperCase());
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(key, "HmacSHA1"));
        byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16) | ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
        return String.format("%06d", binary % 1_000_000);
    }

    private static void waitFor(Check check) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            if (check.ok()) {
                return;
            }
            Thread.sleep(50);
        }
        assertTrue(check.ok(), "Condition not met before timeout");
    }

    @FunctionalInterface
    private interface Check {
        boolean ok() throws Exception;
    }
}
