package com.nexora.secrets.provider;

import com.nexora.secrets.config.MasterKeyRing;
import com.nexora.secrets.exception.CryptoException;

import java.security.SecureRandom;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Local KEK backed by environment variables or mounted files. Wraps payloads
 * with AES-256-GCM and a random 96-bit nonce, binding the supplied AAD.
 */
public final class LocalKeyProvider implements KeyProvider {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;

    private final MasterKeyRing keyRing;
    private final SecureRandom random = new SecureRandom();

    public LocalKeyProvider(MasterKeyRing keyRing) {
        this.keyRing = keyRing;
    }

    @Override
    public String providerName() {
        return "local";
    }

    @Override
    public String activeKeyId() {
        return keyRing.activeKeyId();
    }

    @Override
    public List<String> availableKeyIds() {
        return keyRing.keyIds();
    }

    @Override
    public boolean supports(String keyId) {
        return keyRing.hasKey(keyId);
    }

    @Override
    public boolean isCurrentWrap(byte[] ciphertext, byte[] nonce, String keyId) {
        return activeKeyId() != null && activeKeyId().equals(keyId);
    }

    @Override
    public WrappedKey wrap(byte[] plaintext, byte[] aad) {
        String keyId = keyRing.activeKeyId();
        if (keyId == null) {
            throw new CryptoException("No local master key is configured for this operation");
        }
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keyRing.requireKey(keyId), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return new WrappedKey(cipher.doFinal(plaintext), nonce, keyId);
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("Unable to wrap key material", e);
        }
    }

    @Override
    public byte[] unwrap(byte[] ciphertext, byte[] nonce, String keyId, byte[] aad) {
        if (ciphertext == null || nonce == null || nonce.length != NONCE_BYTES || keyId == null) {
            throw new CryptoException("Wrapped key material is incomplete");
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keyRing.requireKey(keyId), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(ciphertext);
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("Unable to unwrap key material", e);
        }
    }
}
