package com.nexora.auth.service.impl;

import com.nexora.auth.dto.AuthDtos.SessionIssue;
import com.nexora.auth.exception.OAuthException;
import com.nexora.auth.service.AuthService;
import com.nexora.auth.service.OAuthService;
import com.nexora.common.config.AppProperties;
import com.nexora.secrets.config.MasterKeyRing;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Authorization-code OAuth 2.0 sign-in for Google and GitHub. State is kept in an HMAC-signed,
 * HttpOnly, short-lived cookie so the API stays stateless until Nexora issues its own session.
 */
@Slf4j
@Service
public class OAuthServiceImpl implements OAuthService {

    public static final String STATE_COOKIE_NAME = "nexora_oauth_state";
    private static final int STATE_COOKIE_MAX_AGE_SECONDS = 600;
    private static final String STATE_SIGNING_CONTEXT = "nexora-oauth-state:v1:";
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(10);
    private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64_URL_DECODER = Base64.getUrlDecoder();

    private final AppProperties properties;
    private final MasterKeyRing keyRing;
    private final AuthService authService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public OAuthServiceImpl(AppProperties properties, MasterKeyRing keyRing, AuthService authService,
                            ObjectMapper objectMapper, Clock clock) {
        this.properties = properties;
        this.keyRing = keyRing;
        this.authService = authService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public OAuthProviders providers() {
        return new OAuthProviders(
                properties.getAuth().isLocalEnabled(),
                isConfigured("google"),
                isConfigured("github"));
    }

    @Override
    public OAuthStart start(String provider, String nextPath) {
        String normalized = normalizeProvider(provider);
        AppProperties.Auth.Provider config = requireConfigured(normalized);
        String state = randomToken(32);
        String codeVerifier = normalized.equals("google") ? randomToken(48) : null;
        String next = safeNextPath(nextPath);
        String redirectUri = redirectUri(normalized);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("client_id", config.getClientId());
        params.put("redirect_uri", redirectUri);
        params.put("response_type", "code");
        params.put("state", state);
        if (normalized.equals("google")) {
            params.put("scope", "openid email profile");
            params.put("code_challenge", base64Url(sha256(codeVerifier)));
            params.put("code_challenge_method", "S256");
            params.put("access_type", "online");
            params.put("prompt", "select_account");
        } else {
            params.put("scope", "read:user user:email");
            params.put("allow_signup", "true");
        }
        String authorizationUrl = appendQuery(config.getAuthorizationUri(), params);
        OAuthStatePayload payload = new OAuthStatePayload(normalized, state, codeVerifier, next,
                clock.instant().getEpochSecond());
        return new OAuthStart(authorizationUrl, signState(payload), STATE_COOKIE_MAX_AGE_SECONDS);
    }

    @Override
    public OAuthResult complete(String provider, String code, String state, String stateCookie) {
        String normalized = normalizeProvider(provider);
        AppProperties.Auth.Provider config = requireConfigured(normalized);
        if (code == null || code.isBlank() || state == null || state.isBlank()) {
            throw new OAuthException("oauth_failed", "Missing authorization response");
        }
        OAuthStatePayload payload = verifyState(stateCookie);
        long now = clock.instant().getEpochSecond();
        if (!payload.provider().equals(normalized)
                || !constantTimeEquals(payload.state(), state)
                || now - payload.issuedAt() > STATE_COOKIE_MAX_AGE_SECONDS
                || payload.issuedAt() > now + 60) {
            throw new OAuthException("invalid_state", "The sign-in request has expired or is invalid");
        }
        String accessToken = exchangeCode(normalized, config, code, payload.codeVerifier());
        OAuthProfile profile = normalized.equals("google")
                ? fetchGoogleProfile(config, accessToken)
                : fetchGitHubProfile(config, accessToken);
        SessionIssue session = authService.oauthLogin(normalized, profile.subject(), profile.email(), profile.name());
        return new OAuthResult(session, safeNextPath(payload.next()));
    }

    private String exchangeCode(String provider, AppProperties.Auth.Provider config, String code, String codeVerifier) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", config.getClientId());
        form.put("client_secret", config.getClientSecret());
        form.put("code", code);
        form.put("redirect_uri", redirectUri(provider));
        form.put("grant_type", "authorization_code");
        if (provider.equals("google") && codeVerifier != null) {
            form.put("code_verifier", codeVerifier);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(config.getTokenUri()))
                .timeout(HTTP_TIMEOUT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("User-Agent", "Nexora/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(encodeForm(form)))
                .build();
        HttpResponse<String> response = send(request, provider, "token exchange");
        if (response.statusCode() != 200) {
            log.warn("OAuth token exchange failed provider={} status={}", provider, response.statusCode());
            throw new OAuthException("oauth_exchange_failed", "Could not complete sign-in with the provider");
        }
        JsonNode body = readJson(response.body(), provider, "token response");
        String token = body.path("access_token").asText("");
        if (token.isBlank()) {
            log.warn("OAuth token exchange returned no access_token provider={}", provider);
            throw new OAuthException("oauth_exchange_failed", "Could not complete sign-in with the provider");
        }
        return token;
    }

    private OAuthProfile fetchGoogleProfile(AppProperties.Auth.Provider config, String accessToken) {
        JsonNode user = getJson(config.getUserInfoUri(), accessToken, "google", "userinfo");
        String subject = user.path("sub").asText("");
        String email = user.path("email").asText("");
        JsonNode verifiedNode = user.path("email_verified");
        boolean verified = verifiedNode.isBoolean()
                ? verifiedNode.asBoolean()
                : "true".equalsIgnoreCase(verifiedNode.asText(""));
        if (subject.isBlank() || email.isBlank()) {
            throw new OAuthException("profile_unavailable", "The provider did not return an account profile");
        }
        if (!verified) {
            throw new OAuthException("email_not_verified", "Your Google email address is not verified");
        }
        String name = user.path("name").asText("");
        if (name.isBlank()) {
            name = user.path("given_name").asText("");
        }
        return new OAuthProfile(subject, email, name);
    }

    private OAuthProfile fetchGitHubProfile(AppProperties.Auth.Provider config, String accessToken) {
        JsonNode user = getJson(config.getUserInfoUri(), accessToken, "github", "user profile");
        JsonNode idNode = user.path("id");
        String subject = idNode.isNumber() || idNode.isString() ? idNode.asText("") : "";
        if (subject.isBlank()) {
            throw new OAuthException("profile_unavailable", "The provider did not return an account profile");
        }
        String email = fetchGitHubVerifiedEmail(config, accessToken);
        String name = user.path("name").asText("");
        if (name.isBlank()) {
            name = user.path("login").asText("");
        }
        return new OAuthProfile(subject, email, name);
    }

    private String fetchGitHubVerifiedEmail(AppProperties.Auth.Provider config, String accessToken) {
        JsonNode emails = getJson(config.getEmailsUri(), accessToken, "github", "email list");
        if (!emails.isArray()) {
            throw new OAuthException("email_unavailable", "GitHub did not return an email address");
        }
        List<String> verified = new ArrayList<>();
        String primaryVerified = null;
        for (JsonNode entry : emails.values()) {
            if (!entry.path("verified").asBoolean(false)) {
                continue;
            }
            String email = entry.path("email").asText("");
            if (email.isBlank()) {
                continue;
            }
            verified.add(email);
            if (entry.path("primary").asBoolean(false)) {
                primaryVerified = email;
            }
        }
        if (primaryVerified != null) {
            return primaryVerified;
        }
        if (!verified.isEmpty()) {
            return verified.get(0);
        }
        throw new OAuthException("email_unavailable", "GitHub did not return a verified email address");
    }

    private JsonNode getJson(String uri, String accessToken, String provider, String purpose) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(uri))
                .timeout(HTTP_TIMEOUT)
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .header("User-Agent", "Nexora/1.0")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET()
                .build();
        HttpResponse<String> response = send(request, provider, purpose);
        if (response.statusCode() != 200) {
            log.warn("OAuth provider request failed provider={} purpose={} status={}", provider, purpose, response.statusCode());
            throw new OAuthException("profile_unavailable", "Could not read your profile from the provider");
        }
        return readJson(response.body(), provider, purpose);
    }

    private HttpResponse<String> send(HttpRequest request, String provider, String purpose) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("OAuth provider request interrupted provider={} purpose={}", provider, purpose);
            throw new OAuthException("provider_unavailable", "The sign-in provider is temporarily unavailable");
        } catch (Exception e) {
            log.warn("OAuth provider request failed provider={} purpose={} error={}", provider, purpose, e.getClass().getSimpleName());
            throw new OAuthException("provider_unavailable", "The sign-in provider is temporarily unavailable");
        }
    }

    private JsonNode readJson(String body, String provider, String purpose) {
        try {
            JsonNode node = objectMapper.readTree(body == null ? "" : body);
            if (node == null) {
                throw new OAuthException("provider_unavailable", "The sign-in provider returned an empty response");
            }
            return node;
        } catch (JacksonException e) {
            log.warn("OAuth provider returned invalid JSON provider={} purpose={}", provider, purpose);
            throw new OAuthException("provider_unavailable", "The sign-in provider returned an unexpected response");
        }
    }

    private String signState(OAuthStatePayload payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("Unable to serialize OAuth state", e);
        }
        String encoded = base64Url(json.getBytes(StandardCharsets.UTF_8));
        return encoded + "." + sign(encoded);
    }

    private OAuthStatePayload verifyState(String cookieValue) {
        if (cookieValue == null || cookieValue.isBlank()) {
            throw new OAuthException("invalid_state", "The sign-in request has expired or is invalid");
        }
        String[] parts = cookieValue.split("\\.", 2);
        if (parts.length != 2) {
            throw new OAuthException("invalid_state", "The sign-in request has expired or is invalid");
        }
        String expected = sign(parts[0]);
        if (!constantTimeEquals(expected, parts[1])) {
            throw new OAuthException("invalid_state", "The sign-in request has expired or is invalid");
        }
        try {
            byte[] decoded = B64_URL_DECODER.decode(parts[0]);
            return objectMapper.readValue(new String(decoded, StandardCharsets.UTF_8), OAuthStatePayload.class);
        } catch (Exception e) {
            throw new OAuthException("invalid_state", "The sign-in request has expired or is invalid");
        }
    }

    private String sign(String encodedPayload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            byte[] keyBytes = keyRing.requireKey(keyRing.activeKeyId()).getEncoded();
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));
            mac.update(STATE_SIGNING_CONTEXT.getBytes(StandardCharsets.UTF_8));
            byte[] signature = mac.doFinal(encodedPayload.getBytes(StandardCharsets.UTF_8));
            return base64Url(signature);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to sign OAuth state", e);
        }
    }

    private AppProperties.Auth.Provider requireConfigured(String provider) {
        if (!isConfigured(provider)) {
            throw new OAuthException("provider_unavailable", "That sign-in provider is not configured");
        }
        return configFor(provider);
    }

    private boolean isConfigured(String provider) {
        AppProperties.Auth.Provider config = configFor(provider);
        return config != null
                && notBlank(config.getClientId())
                && notBlank(config.getClientSecret())
                && notBlank(config.getAuthorizationUri())
                && notBlank(config.getTokenUri())
                && notBlank(config.getUserInfoUri())
                && (!provider.equals("github") || notBlank(config.getEmailsUri()));
    }

    private AppProperties.Auth.Provider configFor(String provider) {
        if ("google".equals(provider)) {
            return properties.getAuth().getOauth().getGoogle();
        }
        if ("github".equals(provider)) {
            return properties.getAuth().getOauth().getGithub();
        }
        return null;
    }

    private String normalizeProvider(String provider) {
        String normalized = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
        if (!normalized.equals("google") && !normalized.equals("github")) {
            throw new OAuthException("provider_unavailable", "That sign-in provider is not supported");
        }
        return normalized;
    }

    private String redirectUri(String provider) {
        return trimTrailingSlash(properties.getAppUrl()) + "/api/v1/auth/oauth2/callback/" + provider;
    }

    private String safeNextPath(String nextPath) {
        if (nextPath == null) {
            return "/app";
        }
        String value = nextPath.trim();
        if (value.isEmpty() || value.length() > 500 || value.contains("\\") || value.contains("\r") || value.contains("\n")) {
            return "/app";
        }
        boolean allowed = value.equals("/app") || value.startsWith("/app/") || value.startsWith("/app?")
                || value.startsWith("/invite/");
        return allowed ? value : "/app";
    }

    private String randomToken(int bytes) {
        byte[] buffer = new byte[bytes];
        random.nextBytes(buffer);
        return base64Url(buffer);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String base64Url(byte[] bytes) {
        return B64_URL.encodeToString(bytes);
    }

    private static boolean constantTimeEquals(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String trimTrailingSlash(String value) {
        String result = value == null ? "" : value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String encodeForm(Map<String, String> params) {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!builder.isEmpty()) {
                builder.append('&');
            }
            builder.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return builder.toString();
    }

    private static String appendQuery(String base, Map<String, String> params) {
        StringBuilder builder = new StringBuilder(base);
        boolean first = !base.contains("?");
        for (Map.Entry<String, String> entry : params.entrySet()) {
            builder.append(first ? '?' : '&');
            first = false;
            builder.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return builder.toString();
    }

    private record OAuthProfile(String subject, String email, String name) {
    }

    public record OAuthStatePayload(String provider, String state, String codeVerifier, String next, long issuedAt) {
    }
}
