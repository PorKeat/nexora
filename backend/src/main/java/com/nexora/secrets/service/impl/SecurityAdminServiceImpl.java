package com.nexora.secrets.service.impl;

import com.nexora.access.service.AccessService;
import com.nexora.audit.service.AuditService;
import com.nexora.auth.entity.User;
import com.nexora.auth.repository.UserRepository;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.integrations.entity.Webhook;
import com.nexora.integrations.repository.WebhookRepository;
import com.nexora.organization.entity.Organization;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.model.OrgRole;
import com.nexora.organization.repository.OrganizationRepository;
import com.nexora.secrets.dto.SecurityDtos.ConnectVaultRequest;
import com.nexora.secrets.dto.SecurityDtos.DekRotationResult;
import com.nexora.secrets.dto.SecurityDtos.DekView;
import com.nexora.secrets.dto.SecurityDtos.KekRewrapResult;
import com.nexora.secrets.dto.SecurityDtos.SecurityOverview;
import com.nexora.secrets.dto.SecurityDtos.VaultConnectionView;
import com.nexora.secrets.entity.DataEncryptionKey;
import com.nexora.secrets.model.DekRef;
import com.nexora.secrets.model.EncryptedPayload;
import com.nexora.secrets.provider.KeyProviderManager;
import com.nexora.secrets.repository.DataEncryptionKeyRepository;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.nexora.secrets.service.KeyManagementService;
import com.nexora.secrets.service.KeyManagementService.WrappedDek;
import com.nexora.secrets.service.SecurityAdminService;
import com.nexora.variables.entity.EnvironmentVariable;
import com.nexora.variables.repository.EnvironmentVariableRepository;
import com.nexora.versioning.entity.EnvironmentVersionVariable;
import com.nexora.versioning.repository.EnvironmentVersionVariableRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SecurityAdminServiceImpl implements SecurityAdminService {

    private final AccessService accessService;
    private final OrganizationRepository organizationRepository;
    private final DataEncryptionKeyRepository dekRepository;
    private final EnvironmentVariableRepository variableRepository;
    private final EnvironmentVersionVariableRepository snapshotRepository;
    private final WebhookRepository webhookRepository;
    private final KeyManagementService keyManagementService;
    private final EnvelopeCryptoService crypto;
    private final KeyProviderManager keyProviderManager;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final Clock clock;

    private final SecureRandom random = new SecureRandom();

    public SecurityAdminServiceImpl(AccessService accessService,
                                    OrganizationRepository organizationRepository,
                                    DataEncryptionKeyRepository dekRepository,
                                    EnvironmentVariableRepository variableRepository,
                                    EnvironmentVersionVariableRepository snapshotRepository,
                                    WebhookRepository webhookRepository,
                                    KeyManagementService keyManagementService,
                                    EnvelopeCryptoService crypto,
                                    KeyProviderManager keyProviderManager,
                                    UserRepository userRepository,
                                    AuditService auditService,
                                    Clock clock) {
        this.accessService = accessService;
        this.organizationRepository = organizationRepository;
        this.dekRepository = dekRepository;
        this.variableRepository = variableRepository;
        this.snapshotRepository = snapshotRepository;
        this.webhookRepository = webhookRepository;
        this.keyManagementService = keyManagementService;
        this.crypto = crypto;
        this.keyProviderManager = keyProviderManager;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public SecurityOverview overview(AuthPrincipal principal, UUID organizationId) {
        OrganizationMember member = accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        Organization org = organizationRepository.findById(organizationId).orElseThrow(() -> ApiException.notFound("Organization"));
        List<DataEncryptionKey> keys = dekRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId);
        DekView active = keys.stream().filter(k -> DataEncryptionKey.ACTIVE.equals(k.getStatus())).findFirst().map(DekView::from).orElse(null);
        long liveSecrets = variableRepository.countSecretsByOrganization(organizationId);
        long snapshotSecrets = snapshotRepository.countSecretSnapshotsByOrganization(organizationId);
        long webhooks = webhookRepository.countByOrganizationId(organizationId);

        UUID configuredBy = keyProviderManager.configuredByUserId();
        boolean ownershipAllowsUi = configuredBy != null
                ? configuredBy.equals(principal.userId())
                : organizationRepository.count() == 1;
        boolean vaultEditable = keyProviderManager.isUiConfigurable()
                && member.getRole() == OrgRole.OWNER
                && ownershipAllowsUi;
        KeyProviderManager.VaultConnectionInfo info = keyProviderManager.vaultConnectionInfo();
        VaultConnectionView vaultConnection = info == null ? null : new VaultConnectionView(
                info.address(), info.keyName(), info.transitMount(), info.namespace(),
                info.tokenConfigured(), info.caConfigured());
        return new SecurityOverview(organizationId, keyProviderManager.providerName(),
                keyProviderManager.activeKeyId(), keyProviderManager.availableKeyIds(), active,
                keys.stream().map(DekView::from).toList(), liveSecrets, snapshotSecrets, webhooks,
                org.getSessionDurationHours(), keyProviderManager.mode(), keyProviderManager.source(),
                vaultEditable, vaultConnection, keyProviderManager.lastError());
    }

    @Override
    @Transactional
    public SecurityOverview connectVault(AuthPrincipal principal, Actor actor, UUID organizationId,
                                         ConnectVaultRequest request) {
        accessService.requireOrgRole(principal, organizationId, OrgRole.OWNER);
        if (!keyProviderManager.isUiConfigurable()) {
            throw ApiException.forbidden("KEY_PROVIDER_ENV_MANAGED",
                    "The key provider is managed by deployment environment variables");
        }
        UUID configuredBy = keyProviderManager.configuredByUserId();
        if (configuredBy != null && !configuredBy.equals(principal.userId())) {
            throw ApiException.forbidden("KEY_PROVIDER_ADMIN_REQUIRED",
                    "Only the administrator who connected the key provider can change it");
        }
        if (configuredBy == null && organizationRepository.count() > 1) {
            throw ApiException.conflict("KEY_PROVIDER_ENV_MANAGED",
                    "Configure the key provider with deployment environment variables when multiple organizations exist");
        }
        try {
            keyProviderManager.configureVault(request.address(), request.keyName(), request.transitMount(),
                    request.namespace(), request.token(), request.caCertPem(), principal.userId());
        } catch (RuntimeException e) {
            String message = e.getMessage();
            if (message == null || message.isBlank()) {
                message = "Unable to connect to Vault Transit";
            }
            message = message.replaceAll("[\\r\\n]+", " ").trim();
            if (message.length() > 300) {
                message = message.substring(0, 300);
            }
            throw ApiException.badRequest("VAULT_CONNECTION_FAILED", message);
        }
        keyManagementService.evictAll();
        KeyProviderManager.VaultConnectionInfo info = keyProviderManager.vaultConnectionInfo();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("provider", "vault");
        meta.put("source", KeyProviderManager.SOURCE_UI);
        if (info != null) {
            meta.put("keyName", info.keyName());
            meta.put("transitMount", info.transitMount());
            if (info.namespace() != null && !info.namespace().isBlank()) {
                meta.put("namespace", info.namespace());
            }
            meta.put("caConfigured", info.caConfigured());
        }
        auditService.record(actor, organizationId, null, null, "KEY_PROVIDER_CONFIGURED",
                "organization", organizationId, meta);
        return overview(principal, organizationId);
    }

    /**
     * Rotates the organization's active DEK and re-encrypts every secret ciphertext (live, historical snapshots,
     * webhook signing secrets) in one transaction. Old DEK rows remain as RETIRED keys for auditability.
     */
    @Override
    @Transactional
    public DekRotationResult rotateDek(AuthPrincipal principal, Actor actor, UUID organizationId) {
        accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        if (keyProviderManager.activeKeyId() == null) {
            throw ApiException.conflict("KEY_PROVIDER_NOT_CONFIGURED", "Connect a key provider before rotating the data encryption key");
        }
        Organization org = organizationRepository.findByIdForUpdate(organizationId)
                .orElseThrow(() -> ApiException.notFound("Organization"));
        Instant now = clock.instant();
        DataEncryptionKey oldActive = dekRepository.findByOrganizationIdAndStatus(organizationId, DataEncryptionKey.ACTIVE).orElse(null);
        byte[] rawNew = new byte[32];
        random.nextBytes(rawNew);
        byte[] rawOld = null;
        String activeKekId = keyManagementService.activeKekId();
        try {
            DekRef oldDek = null;
            if (oldActive != null) {
                oldDek = keyManagementService.unwrap(oldActive);
                rawOld = oldDek.key();
                oldActive.setStatus(DataEncryptionKey.RETIRED);
                oldActive.setRetiredAt(now);
                dekRepository.saveAndFlush(oldActive);
            }
            DataEncryptionKey newEntity = new DataEncryptionKey();
            newEntity.setId(UUID.randomUUID());
            newEntity.setOrganizationId(organizationId);
            newEntity.setKekKeyId(activeKekId);
            newEntity.setStatus(DataEncryptionKey.ACTIVE);
            newEntity.setCreatedAt(now);
            WrappedDek wrappedNew = keyManagementService.wrapDek(rawNew, organizationId);
            newEntity.setKekKeyId(wrappedNew.kekKeyId());
            newEntity.setWrapNonce(wrappedNew.nonce());
            newEntity.setWrappedKey(wrappedNew.ciphertext());
            dekRepository.saveAndFlush(newEntity);
            DekRef newDek = new DekRef(newEntity.getId(), organizationId, rawNew, wrappedNew.kekKeyId());
            activeKekId = wrappedNew.kekKeyId();

            int liveCount = 0;
            int snapshotCount = 0;
            int webhookCount = 0;
            UUID previousDekId = oldActive == null ? null : oldActive.getId();
            // Re-encrypt every row not already under the new active DEK. Besides normal rotation,
            // this repairs any row left under an older retired DEK by a concurrent write.
            List<EnvironmentVariable> liveSecrets = variableRepository.findSecretVariablesByOrganization(organizationId);
            for (EnvironmentVariable variable : liveSecrets) {
                if (newEntity.getId().equals(variable.getSecretKeyId())) {
                    continue;
                }
                DekRef rowDek = dekFor(variable.getSecretKeyId(), previousDekId, oldDek);
                String plain = crypto.decryptWithDek(rowDek, "variable", variable.getKey(),
                        variable.getSecretCiphertext(), variable.getSecretNonce());
                EncryptedPayload encrypted = crypto.encryptWithDek(newDek, "variable", variable.getKey(), plain);
                variable.setSecretCiphertext(encrypted.ciphertext());
                variable.setSecretNonce(encrypted.nonce());
                variable.setSecretKeyId(encrypted.keyId());
                liveCount++;
            }
            if (liveCount > 0) {
                variableRepository.saveAll(liveSecrets);
            }

            List<EnvironmentVersionVariable> snapshots = snapshotRepository.findSecretSnapshotsByOrganization(organizationId);
            for (EnvironmentVersionVariable snapshot : snapshots) {
                if (newEntity.getId().equals(snapshot.getSecretKeyId())) {
                    continue;
                }
                DekRef rowDek = dekFor(snapshot.getSecretKeyId(), previousDekId, oldDek);
                String plain = crypto.decryptWithDek(rowDek, "variable", snapshot.getKey(),
                        snapshot.getSecretCiphertext(), snapshot.getSecretNonce());
                EncryptedPayload encrypted = crypto.encryptWithDek(newDek, "variable", snapshot.getKey(), plain);
                snapshot.setSecretCiphertext(encrypted.ciphertext());
                snapshot.setSecretNonce(encrypted.nonce());
                snapshot.setSecretKeyId(encrypted.keyId());
                snapshotCount++;
            }
            if (snapshotCount > 0) {
                snapshotRepository.saveAll(snapshots);
            }

            List<Webhook> webhooks = webhookRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId);
            for (Webhook webhook : webhooks) {
                if (newEntity.getId().equals(webhook.getSigningSecretKeyId())) {
                    continue;
                }
                DekRef rowDek = dekFor(webhook.getSigningSecretKeyId(), previousDekId, oldDek);
                String plain = crypto.decryptWithDek(rowDek, "webhook-secret", webhook.getId().toString(),
                        webhook.getSigningSecretCiphertext(), webhook.getSigningSecretNonce());
                EncryptedPayload encrypted = crypto.encryptWithDek(newDek, "webhook-secret", webhook.getId().toString(), plain);
                webhook.setSigningSecretCiphertext(encrypted.ciphertext());
                webhook.setSigningSecretNonce(encrypted.nonce());
                webhook.setSigningSecretKeyId(encrypted.keyId());
                webhookCount++;
            }
            if (webhookCount > 0) {
                webhookRepository.saveAll(webhooks);
            }
            variableRepository.flush();
            snapshotRepository.flush();
            webhookRepository.flush();

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("previousDekId", oldActive == null ? null : oldActive.getId().toString());
            meta.put("newDekId", newEntity.getId().toString());
            meta.put("kekKeyId", activeKekId);
            meta.put("liveSecretsReEncrypted", liveCount);
            meta.put("snapshotSecretsReEncrypted", snapshotCount);
            meta.put("webhookSecretsReEncrypted", webhookCount);
            auditService.record(actor, organizationId, null, null, "DEK_ROTATED", "organization", organizationId, meta);
            evictCacheAfterCompletion(organizationId);
            return new DekRotationResult(organizationId, oldActive == null ? null : oldActive.getId(), newEntity.getId(),
                    activeKekId, liveCount, snapshotCount, webhookCount);
        } finally {
            Arrays.fill(rawNew, (byte) 0);
            if (rawOld != null) {
                Arrays.fill(rawOld, (byte) 0);
            }
        }
    }

    /**
     * Re-wraps every DEK of the organization under the currently active KEK. Data ciphertext is unchanged.
     * Used after adding a new KEK id to the keyring and switching NEXORA_ACTIVE_MASTER_KEY_ID.
     */
    @Override
    @Transactional
    public KekRewrapResult rewrapDeks(AuthPrincipal principal, Actor actor, UUID organizationId) {
        accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        if (keyProviderManager.activeKeyId() == null) {
            throw ApiException.conflict("KEY_PROVIDER_NOT_CONFIGURED", "Connect a key provider before re-wrapping data encryption keys");
        }
        organizationRepository.findByIdForUpdate(organizationId).orElseThrow(() -> ApiException.notFound("Organization"));
        Instant now = clock.instant();
        // Refresh provider metadata once per re-wrap pass so Vault Transit key
        // version rotations are picked up without a backend restart.
        keyManagementService.refreshActiveKey();
        String activeKekId = keyManagementService.activeKekId();
        List<DataEncryptionKey> keys = dekRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId);
        int rewrapped = 0;
        int already = 0;
        for (DataEncryptionKey key : keys) {
            if (keyManagementService.isCurrentWrap(key.getWrappedKey(), key.getWrapNonce(), key.getKekKeyId())) {
                already++;
                continue;
            }
            DekRef unwrapped = keyManagementService.unwrap(key);
            try {
                WrappedDek wrapped = keyManagementService.wrapDek(unwrapped.key(), organizationId);
                key.setKekKeyId(wrapped.kekKeyId());
                key.setWrapNonce(wrapped.nonce());
                key.setWrappedKey(wrapped.ciphertext());
                dekRepository.save(key);
                rewrapped++;
            } finally {
                Arrays.fill(unwrapped.key(), (byte) 0);
            }
        }
        dekRepository.flush();
        // MFA secrets are encrypted directly with the KEK (they are not organization-scoped),
        // so move members' remaining ones under the active KEK during keyring rotation.
        int mfaRewrapped = 0;
        for (User user : userRepository.findUsersWithMfaSecretsInOrganization(organizationId)) {
            String aad = "nexora:mfa:" + user.getId();
            boolean changed = false;
            if (user.getMfaKekId() != null
                    && user.getMfaSecretCiphertext() != null && user.getMfaSecretNonce() != null
                    && !keyManagementService.isCurrentWrap(user.getMfaSecretCiphertext(), user.getMfaSecretNonce(), user.getMfaKekId())) {
                String plain = crypto.decryptWithKek(aad, user.getMfaSecretCiphertext(), user.getMfaSecretNonce(), user.getMfaKekId());
                EnvelopeCryptoService.DirectCiphertext encrypted = crypto.encryptWithKek(aad, plain);
                user.setMfaSecretCiphertext(encrypted.ciphertext());
                user.setMfaSecretNonce(encrypted.nonce());
                user.setMfaKekId(encrypted.kekId());
                mfaRewrapped++;
                changed = true;
            }
            if (user.getMfaPendingKekId() != null
                    && user.getMfaPendingCiphertext() != null && user.getMfaPendingNonce() != null
                    && !keyManagementService.isCurrentWrap(user.getMfaPendingCiphertext(), user.getMfaPendingNonce(), user.getMfaPendingKekId())) {
                String plain = crypto.decryptWithKek(aad, user.getMfaPendingCiphertext(), user.getMfaPendingNonce(), user.getMfaPendingKekId());
                EnvelopeCryptoService.DirectCiphertext encrypted = crypto.encryptWithKek(aad, plain);
                user.setMfaPendingCiphertext(encrypted.ciphertext());
                user.setMfaPendingNonce(encrypted.nonce());
                user.setMfaPendingKekId(encrypted.kekId());
                mfaRewrapped++;
                changed = true;
            }
            if (changed) {
                userRepository.save(user);
            }
        }
        userRepository.flush();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("activeKekKeyId", activeKekId);
        meta.put("deksChecked", keys.size());
        meta.put("deksRewrapped", rewrapped);
        meta.put("deksAlreadyUnderActiveKey", already);
        meta.put("mfaSecretsRewrapped", mfaRewrapped);
        auditService.record(actor, organizationId, null, null, "KEK_REWRAPPED", "organization", organizationId, meta);
        evictCacheAfterCompletion(organizationId);
        return new KekRewrapResult(organizationId, activeKekId, keys.size(), rewrapped, already, mfaRewrapped);
    }

    private DekRef dekFor(UUID rowKeyId, UUID previousDekId, DekRef oldDek) {
        if (oldDek != null && previousDekId != null && previousDekId.equals(rowKeyId)) {
            return oldDek;
        }
        return keyManagementService.getDek(rowKeyId);
    }

    private void evictCacheAfterCompletion(UUID organizationId) {
        keyManagementService.evictOrganization(organizationId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    keyManagementService.evictOrganization(organizationId);
                }
            });
        }
    }
}
