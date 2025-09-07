package com.nexora.secrets.service;

import com.nexora.secrets.model.DekRef;
import com.nexora.secrets.model.EncryptedPayload;

import java.util.UUID;

/**
 * AES-256-GCM envelope encryption. Secret values are encrypted with an organization DEK.
 * AAD binds ciphertext to organization, purpose, and logical key so ciphertext cannot be transplanted.
 */
public interface EnvelopeCryptoService {

    public EncryptedPayload encrypt(UUID organizationId, String purpose, String logicalKey, String plaintext);

    public EncryptedPayload encryptWithDek(DekRef dek, String purpose, String logicalKey, String plaintext);

    public String decrypt(UUID organizationId, String purpose, String logicalKey,
                          byte[] ciphertext, byte[] nonce, UUID keyId);

    public String decryptWithDek(DekRef dek, String purpose, String logicalKey, byte[] ciphertext, byte[] nonce);

    public byte[] aad(UUID organizationId, String purpose, String logicalKey);

    public DirectCiphertext encryptWithKek(String aad, String plaintext);

    public String decryptWithKek(String aad, byte[] ciphertext, byte[] nonce, String kekId);

    public record DirectCiphertext(byte[] ciphertext, byte[] nonce, String kekId) {
    }
}
