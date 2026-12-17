package com.nexora.secrets.dto;

import com.nexora.secrets.entity.DataEncryptionKey;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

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
            int sessionDurationHours,
            String keyProviderMode,
            String keyProviderSource,
            boolean vaultEditable,
            VaultConnectionView vaultConnection,
            String keyProviderError
    ) {
    }

    public record VaultConnectionView(
            String address,
            String keyName,
            String transitMount,
            String namespace,
            boolean tokenConfigured,
            boolean caConfigured
    ) {
    }

    public record ConnectVaultRequest(
            @NotBlank @Size(max = 512) String address,
            @Size(max = 57) String keyName,
            @Size(max = 64) String transitMount,
            @Size(max = 256) String namespace,
            @Size(max = 4096) String token,
            @Size(max = 32768) String caCertPem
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
