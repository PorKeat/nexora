package com.nexora.secrets.provider;

import com.nexora.common.config.AppProperties;
import com.nexora.secrets.exception.CryptoException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * HashiCorp Vault / OpenBao Transit key provider. Wraps DEKs and MFA secrets
 * through the Transit engine so raw KEK material never enters Nexora. AAD-like
 * context binding is embedded inside the encrypted plaintext envelope and
 * verified on decrypt because Transit encrypt/decrypt does not take AEAD AAD.
 */
public final class VaultTransitKeyProvider implements KeyProvider {

    private static final String KEY_ID_PREFIX = "vault:";
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,57}");
    private static final Pattern SAFE_MOUNT = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final Pattern CIPHERTEXT_VERSION = Pattern.compile("^vault:v(\\d+):");
    private static final int MAX_KEY_ID_LENGTH = 64;
    private static final int VERSION_PREFIX_BYTES = 32;

    private final String address;
    private final String configuredToken;
    private final String tokenFile;
    private final String namespace;
    private final String transitMount;
    private final String keyName;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Duration timeout;
    private volatile int latestKeyVersion = 1;

    public VaultTransitKeyProvider(AppProperties.Crypto.Vault config, ObjectMapper objectMapper) {
        if (config == null) {
            throw new IllegalArgumentException("Vault Transit configuration is required");
        }
        this.address = normalizeAddress(config.getAddress());
        this.configuredToken = trimToEmpty(config.getToken());
        this.tokenFile = trimToEmpty(config.getTokenFile());
        this.namespace = trimToEmpty(config.getNamespace());
        this.transitMount = trimToEmpty(config.getTransitMount()).isEmpty() ? "transit" : config.getTransitMount().trim();
        this.keyName = trimToEmpty(config.getKeyName()).isEmpty() ? "nexora-kek" : config.getKeyName().trim();
        this.objectMapper = objectMapper;
        if (!SAFE_MOUNT.matcher(transitMount).matches()) {
            throw new IllegalArgumentException("Vault Transit mount has an invalid format");
        }
        if (!SAFE_NAME.matcher(keyName).matches() || KEY_ID_PREFIX.length() + keyName.length() > MAX_KEY_ID_LENGTH) {
            throw new IllegalArgumentException("Vault Transit key name has an invalid format");
        }
        int configuredTimeout = config.getTimeoutSeconds();
        if (configuredTimeout < 1 || configuredTimeout > 120) {
            throw new IllegalArgumentException("Vault request timeout must be between 1 and 120 seconds");
        }
        this.timeout = Duration.ofSeconds(configuredTimeout);
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER);
        String caFile = trimToEmpty(config.getCaCertFile());
        if (!caFile.isEmpty()) {
            builder.sslContext(loadTrustContext(Path.of(caFile)));
        }
        this.httpClient = builder.build();
    }

    @Override
    public String providerName() {
        return "vault";
    }

    @Override
    public String activeKeyId() {
        return KEY_ID_PREFIX + keyName;
    }

    @Override
    public List<String> availableKeyIds() {
        return List.of(activeKeyId());
    }

    @Override
    public boolean supports(String keyId) {
        return keyId != null && keyId.startsWith(KEY_ID_PREFIX) && validKeyName(keyId.substring(KEY_ID_PREFIX.length()));
    }

    @Override
    public boolean isCurrentWrap(byte[] ciphertext, byte[] nonce, String keyId) {
        if (!activeKeyId().equals(keyId)) {
            return false;
        }
        int version = extractVersion(ciphertext);
        return version > 0 && version >= latestKeyVersion;
    }

    @Override
    public void refreshActiveKey() {
        this.latestKeyVersion = fetchLatestKeyVersion();
    }

    /** Fail fast at startup if the Vault server or Transit key is not reachable. */
    public void validate() {
        try {
            refreshActiveKey();
        } catch (CryptoException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private int fetchLatestKeyVersion() {
        HttpRequest request = requestBuilder("/v1/" + transitMount + "/keys/" + keyName).GET().build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CryptoException("Vault Transit key validation was interrupted");
        } catch (IOException e) {
            throw new CryptoException("Unable to reach Vault Transit at the configured address");
        }
        if (response.statusCode() != 200) {
            throw new CryptoException("Vault Transit key '" + keyName + "' is not accessible (HTTP " + response.statusCode() + ")");
        }
        JsonNode data = readJson(response.body()).path("data");
        int version = data.path("latest_version").asInt(0);
        if (version < 1) {
            throw new CryptoException("Vault Transit key metadata did not include a valid key version");
        }
        return version;
    }

    @Override
    public WrappedKey wrap(byte[] plaintext, byte[] aad) {
        byte[] bound = bindAad(aad, plaintext);
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("plaintext", Base64.getEncoder().encodeToString(bound));
            HttpResponse<String> response = post("/v1/" + transitMount + "/encrypt/" + keyName, body);
            if (response.statusCode() != 200) {
                throw new CryptoException("Vault Transit encrypt failed (HTTP " + response.statusCode() + ")");
            }
            JsonNode data = readJson(response.body()).path("data");
            String ciphertext = data.path("ciphertext").asText("");
            if (ciphertext.isBlank() || !ciphertext.startsWith("vault:v")) {
                throw new CryptoException("Vault Transit encrypt returned an unexpected response");
            }
            byte[] ciphertextBytes = ciphertext.getBytes(StandardCharsets.UTF_8);
            int version = extractVersion(ciphertextBytes);
            if (version > 0) {
                latestKeyVersion = version;
            }
            return new WrappedKey(ciphertextBytes, new byte[0], activeKeyId());
        } finally {
            Arrays.fill(bound, (byte) 0);
        }
    }

    @Override
    public byte[] unwrap(byte[] ciphertext, byte[] nonce, String keyId, byte[] aad) {
        if (ciphertext == null || ciphertext.length == 0 || !supports(keyId)) {
            throw new CryptoException("Wrapped key material is incomplete");
        }
        String keyNameForDecrypt = keyId.substring(KEY_ID_PREFIX.length());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ciphertext", new String(ciphertext, StandardCharsets.UTF_8));
        HttpResponse<String> response = post("/v1/" + transitMount + "/decrypt/" + keyNameForDecrypt, body);
        if (response.statusCode() != 200) {
            throw new CryptoException("Vault Transit decrypt failed (HTTP " + response.statusCode() + ")");
        }
        JsonNode data = readJson(response.body()).path("data");
        String plaintext = data.path("plaintext").asText("");
        if (plaintext.isBlank()) {
            throw new CryptoException("Vault Transit decrypt returned an unexpected response");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(plaintext);
        } catch (IllegalArgumentException e) {
            throw new CryptoException("Vault Transit decrypt returned invalid data");
        }
        try {
            return unbindAad(decoded, aad);
        } finally {
            Arrays.fill(decoded, (byte) 0);
        }
    }

    private HttpResponse<String> post(String path, Map<String, Object> body) {
        String json;
        try {
            json = objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new CryptoException("Unable to encode Vault Transit request");
        }
        HttpRequest request = requestBuilder(path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CryptoException("Vault Transit request was interrupted");
        } catch (IOException e) {
            throw new CryptoException("Unable to reach Vault Transit");
        }
    }

    private HttpRequest.Builder requestBuilder(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(address + path))
                .timeout(timeout)
                .header("Accept", "application/json")
                .header("X-Vault-Token", resolveToken());
        if (!namespace.isEmpty()) {
            builder.header("X-Vault-Namespace", namespace);
        }
        return builder;
    }

    private String resolveToken() {
        String token;
        if (!tokenFile.isEmpty()) {
            try {
                token = Files.readString(Path.of(tokenFile), StandardCharsets.UTF_8).trim();
            } catch (IOException e) {
                throw new CryptoException("Unable to read the Vault token file");
            }
        } else {
            token = configuredToken;
        }
        if (token.isEmpty()) {
            throw new CryptoException("No Vault token is configured");
        }
        return token;
    }

    private JsonNode readJson(String body) {
        try {
            JsonNode node = objectMapper.readTree(body == null ? "" : body);
            if (node == null) {
                throw new CryptoException("Vault Transit returned an empty response");
            }
            return node;
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("Vault Transit returned an invalid response");
        }
    }

    private static byte[] bindAad(byte[] aad, byte[] plaintext) {
        byte[] a = aad == null ? new byte[0] : aad;
        byte[] out = new byte[4 + a.length + plaintext.length];
        out[0] = (byte) (a.length >>> 24);
        out[1] = (byte) (a.length >>> 16);
        out[2] = (byte) (a.length >>> 8);
        out[3] = (byte) a.length;
        System.arraycopy(a, 0, out, 4, a.length);
        System.arraycopy(plaintext, 0, out, 4 + a.length, plaintext.length);
        return out;
    }

    private static byte[] unbindAad(byte[] bound, byte[] expectedAad) {
        if (bound.length < 4) {
            throw new CryptoException("Vault Transit plaintext is invalid");
        }
        int aadLength = ((bound[0] & 0xFF) << 24) | ((bound[1] & 0xFF) << 16)
                | ((bound[2] & 0xFF) << 8) | (bound[3] & 0xFF);
        if (aadLength < 0 || 4 + aadLength > bound.length) {
            throw new CryptoException("Vault Transit plaintext is invalid");
        }
        byte[] expected = expectedAad == null ? new byte[0] : expectedAad;
        byte[] actual = Arrays.copyOfRange(bound, 4, 4 + aadLength);
        boolean matches = MessageDigest.isEqual(actual, expected);
        Arrays.fill(actual, (byte) 0);
        if (!matches) {
            throw new CryptoException("Wrapped key context does not match");
        }
        return Arrays.copyOfRange(bound, 4 + aadLength, bound.length);
    }

    private static boolean validKeyName(String name) {
        return SAFE_NAME.matcher(name).matches() && KEY_ID_PREFIX.length() + name.length() <= MAX_KEY_ID_LENGTH;
    }

    private static int extractVersion(byte[] ciphertext) {
        if (ciphertext == null || ciphertext.length < 9) {
            return -1;
        }
        String prefix = new String(ciphertext, 0, Math.min(ciphertext.length, VERSION_PREFIX_BYTES), StandardCharsets.UTF_8);
        var matcher = CIPHERTEXT_VERSION.matcher(prefix);
        if (!matcher.find()) {
            return -1;
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String normalizeAddress(String raw) {
        String value = trimToEmpty(raw);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Vault address is required when NEXORA_KEY_PROVIDER=vault");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Vault address is invalid");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!scheme.equals("https") && !scheme.equals("http")) {
            throw new IllegalArgumentException("Vault address must use https (or http for local development)");
        }
        if (uri.getHost() == null || uri.getHost().isBlank() || uri.getUserInfo() != null) {
            throw new IllegalArgumentException("Vault address must include a host without credentials");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Vault address must not contain a query or fragment");
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static SSLContext loadTrustContext(Path caFile) {
        try (InputStream in = Files.newInputStream(caFile)) {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            var certificates = factory.generateCertificates(in);
            if (certificates.isEmpty()) {
                throw new IllegalArgumentException("Vault CA certificate file contains no certificates");
            }
            KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
            trustStore.load(null, null);
            int index = 0;
            for (var certificate : certificates) {
                trustStore.setCertificateEntry("vault-ca-" + index++, certificate);
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(trustStore);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, tmf.getTrustManagers(), null);
            return context;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Unable to load Vault CA certificate file");
        }
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
