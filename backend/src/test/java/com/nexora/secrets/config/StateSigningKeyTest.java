package com.nexora.secrets.config;

import com.nexora.common.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StateSigningKeyTest {

    private static String b64(int fill) {
        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, (byte) fill);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    void usesExplicitStateSigningKeyWhenConfigured() {
        AppProperties props = new AppProperties();
        props.getCrypto().setProvider("vault");
        props.getCrypto().setStateSigningKey(b64(7));
        // No local master key is configured in remote-provider mode.
        MasterKeyRing ring = new MasterKeyRing(props);
        StateSigningKey key = new StateSigningKey(props, ring);
        byte[] expected = new byte[32];
        java.util.Arrays.fill(expected, (byte) 7);
        assertArrayEquals(expected, key.hmacKey().getEncoded());
        key.clear();
    }

    @Test
    void fallsBackToLocalMasterKeyForLocalProvider() {
        AppProperties props = new AppProperties();
        props.getCrypto().setMasterKey(b64(3));
        MasterKeyRing ring = new MasterKeyRing(props);
        StateSigningKey key = new StateSigningKey(props, ring);
        byte[] expected = new byte[32];
        java.util.Arrays.fill(expected, (byte) 3);
        assertArrayEquals(expected, key.hmacKey().getEncoded());
        key.clear();
    }

    @Test
    void rejectsMissingOrInvalidExplicitKey() {
        AppProperties missing = new AppProperties();
        missing.getCrypto().setProvider("vault");
        MasterKeyRing emptyRing = new MasterKeyRing(missing);
        assertThrows(IllegalStateException.class, () -> new StateSigningKey(missing, emptyRing));

        AppProperties invalid = new AppProperties();
        invalid.getCrypto().setStateSigningKey(Base64.getEncoder().encodeToString(new byte[16]));
        assertThrows(IllegalStateException.class, () -> new StateSigningKey(invalid, emptyRing));

        // Even with legacy local keys configured for migration, a remote provider
        // must not reuse local KEK bytes for OAuth state signing.
        AppProperties remoteWithLegacy = new AppProperties();
        remoteWithLegacy.getCrypto().setProvider("vault");
        remoteWithLegacy.getCrypto().setMasterKey(b64(3));
        MasterKeyRing legacyRing = new MasterKeyRing(remoteWithLegacy);
        assertThrows(IllegalStateException.class, () -> new StateSigningKey(remoteWithLegacy, legacyRing));
    }

    @Test
    void autoModeGeneratesAndReusesPersistedStateSigningKey() throws Exception {
        Path dir = Files.createTempDirectory("nexora-state-key-test-");
        try {
            AppProperties props = new AppProperties();
            props.getCrypto().setProvider("auto");
            props.getCrypto().setDataDir(dir.toString());
            MasterKeyRing ring = new MasterKeyRing(props);
            StateSigningKey first = new StateSigningKey(props, ring);
            byte[] firstBytes = first.hmacKey().getEncoded();
            assertEquals(32, firstBytes.length);
            assertTrue(Files.isRegularFile(dir.resolve("state-signing.key")));
            StateSigningKey second = new StateSigningKey(props, ring);
            assertArrayEquals(firstBytes, second.hmacKey().getEncoded());
            first.clear();
            second.clear();
        } finally {
            Files.deleteIfExists(dir.resolve("state-signing.key"));
            Files.deleteIfExists(dir);
        }
    }
}
