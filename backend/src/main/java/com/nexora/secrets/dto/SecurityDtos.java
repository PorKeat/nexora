package com.nexora.secrets.dto;

import com.nexora.secrets.entity.DataEncryptionKey;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SecurityDtos {

    private SecurityDtos() {
    }

    public record DekView(UUID id, String kekKeyId, String status, Instant createdAt, Instant retiredAt) {
        public static DekView from(DataEncryptionKey key) {
            return new DekView(key.getId(), key.getKekKeyId(), key.getStatus(), key.getCreatedAt(), key.getRetiredAt());
        }
    }

    public record SecurityOverview(
            UUID organizationId,
            String keyProvider,
            String activeMasterKeyId,
            List<String> availableMasterKeyIds,
            DekView activeDek,
            List<DekView> deks,
            long liveSecrets,
            long snapshotSecrets,
            long webhooks,
            int sessionDurationHours
    ) {
    }

    public record DekRotationResult(
            UUID organizationId,
            UUID previousDekId,
            UUID newDekId,
            String activeMasterKeyId,
            int liveSecretsReEncrypted,
            int snapshotSecretsReEncrypted,
            int webhookSecretsReEncrypted
    ) {
    }

    public record KekRewrapResult(
            UUID organizationId,
            String activeMasterKeyId,
            int deksChecked,
            int deksRewrapped,
            int deksAlreadyUnderActiveKey,
            int mfaSecretsRewrapped
    ) {
    }
}
