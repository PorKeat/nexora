package com.nexora.secrets.model;

import java.util.UUID;

public record EncryptedPayload(byte[] ciphertext, byte[] nonce, UUID keyId) {
}
