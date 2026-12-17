package com.nexora.secrets.config;

import com.nexora.common.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MasterKeyRingTest {

    private static String key(int fill) {
        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, (byte) fill);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    void loadsSingleKeyAndActiveId() {
        AppProperties props = new AppProperties();
        props.getCrypto().setMasterKey(key(1));
        props.getCrypto().setMasterKeyId("mk-a");
        MasterKeyRing ring = new MasterKeyRing(props);
        assertEquals("mk-a", ring.activeKeyId());
        assertArrayEquals(fill(new byte[32], (byte) 1), ring.requireKey("mk-a").getEncoded());
    }

    @Test
    void supportsVersionedKeyringForRotation() {
        AppProperties props = new AppProperties();
        props.getCrypto().setMasterKeys("mk-old:" + key(1) + ", mk-new:" + key(2));
        props.getCrypto().setActiveMasterKeyId("mk-new");
        MasterKeyRing ring = new MasterKeyRing(props);
        assertEquals("mk-new", ring.activeKeyId());
        assertEquals(2, ring.keyIds().size());
    }

    @Test
    void failsFastOnMissingOrInvalidKeyMaterial() {
        AppProperties missing = new AppProperties();
        missing.getCrypto().setProvider("local");
        assertThrows(IllegalStateException.class, () -> new MasterKeyRing(missing));

        AppProperties shortKey = new AppProperties();
        shortKey.getCrypto().setMasterKey(Base64.getEncoder().encodeToString(new byte[16]));
        assertThrows(IllegalStateException.class, () -> new MasterKeyRing(shortKey));

        AppProperties badActive = new AppProperties();
        badActive.getCrypto().setMasterKeys("mk-1:" + key(1) + ",mk-2:" + key(2));
        badActive.getCrypto().setActiveMasterKeyId("mk-3");
        assertThrows(IllegalStateException.class, () -> new MasterKeyRing(badActive));
    }

    @Test
    void allowsEmptyLocalKeyringWhenRemoteProviderIsConfigured() {
        AppProperties props = new AppProperties();
        props.getCrypto().setProvider("vault");
        MasterKeyRing ring = new MasterKeyRing(props);
        org.junit.jupiter.api.Assertions.assertNull(ring.activeKeyId());
        org.junit.jupiter.api.Assertions.assertTrue(ring.keyIds().isEmpty());
        org.junit.jupiter.api.Assertions.assertFalse(ring.hasKey("mk-1"));
        // Local keys remain optional for migration when present.
        props.getCrypto().setMasterKey(key(5));
        MasterKeyRing legacy = new MasterKeyRing(props);
        assertEquals("mk-1", legacy.activeKeyId());
        org.junit.jupiter.api.Assertions.assertTrue(legacy.hasKey("mk-1"));
    }

    private static byte[] fill(byte[] source, byte value) {
        byte[] out = new byte[source.length];
        java.util.Arrays.fill(out, value);
        return out;
    }
}
