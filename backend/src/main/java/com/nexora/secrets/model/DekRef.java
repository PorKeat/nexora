package com.nexora.secrets.model;

import java.util.UUID;

public record DekRef(UUID id, UUID organizationId, byte[] key, String kekKeyId) {
}
