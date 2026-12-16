package com.nexora.secrets.service.impl;

import com.nexora.secrets.config.MasterKeyRing;
import com.nexora.secrets.exception.CryptoException;
import com.nexora.secrets.model.DekRef;
import com.nexora.secrets.model.EncryptedPayload;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.nexora.secrets.service.KeyManagementService;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

@Service
public class EnvelopeCryptoServiceImpl implements EnvelopeCryptoService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;
    private final KeyManagementService keyManagement;
    private final MasterKeyRing keyRing;

    private final SecureRandom random = new SecureRandom();

    public EnvelopeCryptoServiceImpl(KeyManagementService keyManagement, MasterKeyRing keyRing) {
            this.keyManagement = keyManagement;
            this.keyRing = keyRing;
        }

        @Override
        public EncryptedPayload encrypt(UUID organizationId, String purpose, String logicalKey, String plaintext) {
        DekRef dek = keyManagement.getOrCreateActiveDek(organizationId);
        try {
            return encryptWithDek(dek, purpose, logicalKey, plaintext);
        } finally {
            Arrays.fill(dek.key(), (byte) 0);
        }
    }

    @Override
    public EncryptedPayload encryptWithDek(DekRef dek, String purpose, String logicalKey, String plaintext) {
        byte[] plainBytes = plaintext.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(dek.key(), "AES"), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad(dek.organizationId(), purpose, logicalKey));
            byte[] ciphertext = cipher.doFinal(plainBytes);
            return new EncryptedPayload(ciphertext, nonce, dek.id());
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("Unable to encrypt secret payload", e);
        } finally {
            Arrays.fill(plainBytes, (byte) 0);
        }
    }

    @Override
    public String decrypt(UUID organizationId, String purpose, String logicalKey,
                          byte[] ciphertext, byte[] nonce, UUID keyId) {
        if (ciphertext == null || nonce == null || keyId == null) {
            throw new CryptoException("Encrypted payload is incomplete");
        }
        DekRef dek = keyManagement.getDek(keyId);
        try {
            if (!dek.organizationId().equals(organizationId)) {
                throw new CryptoException("Encryption key does not belong to the expected organization");
            }
            return decryptWithDek(dek, purpose, logicalKey, ciphertext, nonce);
        } finally {
            Arrays.fill(dek.key(), (byte) 0);
        }
    }

    @Override
    public String decryptWithDek(DekRef dek, String purpose, String logicalKey, byte[] ciphertext, byte[] nonce) {
        byte[] plain = null;
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dek.key(), "AES"), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad(dek.organizationId(), purpose, logicalKey));
            plain = cipher.doFinal(ciphertext);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new CryptoException("Unable to decrypt secret payload", e);
        } finally {
            if (plain != null) {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }

    @Override
    public byte[] aad(UUID organizationId, String purpose, String logicalKey) {
        return ("nexora:v1:" + organizationId + ":" + purpose + ":" + logicalKey).getBytes(StandardCharsets.UTF_8);
    }

    // --- Direct KEK encryption for user-scoped MFA secrets (no organization DEK applies) ---

    @Override
    public DirectCiphertext encryptWithKek(String aad, String plaintext) {
        byte[] plainBytes = plaintext.getBytes(StandardCharsets.UTF_8);
        try {
            String kekId = keyRing.activeKeyId();
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keyRing.requireKey(kekId), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            return new DirectCiphertext(cipher.doFinal(plainBytes), nonce, kekId);
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("Unable to encrypt protected value", e);
        } finally {
            Arrays.fill(plainBytes, (byte) 0);
        }
    }

    @Override
    public String decryptWithKek(String aad, byte[] ciphertext, byte[] nonce, String kekId) {
        if (ciphertext == null || nonce == null || kekId == null) {
            throw new CryptoException("Protected value is incomplete");
        }
        byte[] plain = null;
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keyRing.requireKey(kekId), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            plain = cipher.doFinal(ciphertext);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (CryptoException e) {
            throw e;
        } catch (Exception e) {
            throw new CryptoException("Unable to decrypt protected value", e);
        } finally {
            if (plain != null) {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }
}
