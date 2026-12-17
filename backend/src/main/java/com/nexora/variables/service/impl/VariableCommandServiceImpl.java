package com.nexora.variables.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.service.AccessService;
import com.nexora.audit.service.AuditService;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.config.AppProperties;
import com.nexora.common.util.Hashes;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.repository.EnvironmentRepository;
import com.nexora.integrations.service.WebhookService;
import com.nexora.integrations.support.WebhookEvents;
import com.nexora.notifications.service.NotificationService;
import com.nexora.projects.entity.Project;
import com.nexora.realtime.RealtimeNotifier;
import com.nexora.secrets.model.EncryptedPayload;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.nexora.variables.dto.VariableDtos.AddVariableRequest;
import com.nexora.variables.dto.VariableDtos.CopyResult;
import com.nexora.variables.dto.VariableDtos.CopyVariablesRequest;
import com.nexora.variables.dto.VariableDtos.ImportResult;
import com.nexora.variables.dto.VariableDtos.ImportVariablesRequest;
import com.nexora.variables.dto.VariableDtos.RollbackResult;
import com.nexora.variables.dto.VariableDtos.RotateVariableRequest;
import com.nexora.variables.dto.VariableDtos.UpdateVariableRequest;
import com.nexora.variables.dto.VariableDtos.VariableView;
import com.nexora.variables.dto.VariableDtos;
import com.nexora.variables.entity.EnvironmentVariable;
import com.nexora.variables.model.ValueType;
import com.nexora.variables.repository.EnvironmentVariableRepository;
import com.nexora.variables.service.VariableCommandService;
import com.nexora.variables.support.ConfigFormats.Format;
import com.nexora.variables.support.ConfigFormats;
import com.nexora.variables.support.SecretClassifier;
import com.nexora.variables.support.VariableRules;
import com.nexora.versioning.entity.EnvironmentVersion;
import com.nexora.versioning.entity.EnvironmentVersionVariable;
import com.nexora.versioning.model.ChangeRecord;
import com.nexora.versioning.repository.EnvironmentVersionRepository;
import com.nexora.versioning.repository.EnvironmentVersionVariableRepository;
import com.nexora.versioning.service.VersioningService;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class VariableCommandServiceImpl implements VariableCommandService {

    private final EnvironmentRepository environmentRepository;
    private final EntityManager entityManager;
    private final EnvironmentVariableRepository variableRepository;
    private final EnvironmentVersionRepository versionRepository;
    private final EnvironmentVersionVariableRepository snapshotRepository;
    private final AccessService accessService;
    private final EnvelopeCryptoService crypto;
    private final VersioningService versioningService;
    private final NotificationService notificationService;
    private final WebhookService webhookService;
    private final RealtimeNotifier realtimeNotifier;
    private final AuditService auditService;
    private final ConfigFormats configFormats;
    private final AppProperties properties;
    private final Clock clock;

    public VariableCommandServiceImpl(EnvironmentRepository environmentRepository,
                                      EntityManager entityManager,
                                      EnvironmentVariableRepository variableRepository,
                                      EnvironmentVersionRepository versionRepository,
                                      EnvironmentVersionVariableRepository snapshotRepository,
                                      AccessService accessService,
                                      EnvelopeCryptoService crypto,
                                      VersioningService versioningService,
                                      NotificationService notificationService,
                                      WebhookService webhookService,
                                      RealtimeNotifier realtimeNotifier,
                                      AuditService auditService,
                                      ConfigFormats configFormats,
                                      AppProperties properties,
                                      Clock clock) {
        this.environmentRepository = environmentRepository;
        this.entityManager = entityManager;
        this.variableRepository = variableRepository;
        this.versionRepository = versionRepository;
        this.snapshotRepository = snapshotRepository;
        this.accessService = accessService;
        this.crypto = crypto;
        this.versioningService = versioningService;
        this.notificationService = notificationService;
        this.webhookService = webhookService;
        this.realtimeNotifier = realtimeNotifier;
        this.auditService = auditService;
        this.configFormats = configFormats;
        this.properties = properties;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- create

    @Override
    @Transactional
    public VariableView addVariable(AuthPrincipal principal, Actor actor, UUID environmentId, AddVariableRequest request) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        requireWritable(info);
        Environment env = lockEnvironment(environmentId);
        assertBaseVersion(env, request.baseVersion());
        String key = VariableRules.validateKey(request.key());
        String value = request.value();
        ValueType type = request.valueType() == null ? ValueType.STRING : request.valueType();
        validateValue(value, type);
        String description = VariableRules.validateDescription(request.description());
        List<String> tags = VariableRules.normalizeTags(request.tags());
        validateExpiry(request.expiresAt(), false);
        if (variableRepository.existsByEnvironmentIdAndKey(environmentId, key)) {
            throw ApiException.conflict("VARIABLE_EXISTS", "A variable with this key already exists in the environment");
        }
        long newCount = variableRepository.countByEnvironmentId(environmentId) + 1;
        if (newCount > properties.getLimits().getMaxVariablesPerEnvironment()) {
            throw ApiException.unprocessable("VARIABLE_LIMIT_REACHED", "Environment has reached the maximum number of variables");
        }
        boolean secret = request.isSecret() != null ? request.isSecret() : SecretClassifier.isSensitiveName(key);
        Instant now = clock.instant();
        EnvironmentVariable variable = new EnvironmentVariable();
        variable.setId(UUID.randomUUID());
        variable.setEnvironmentId(environmentId);
        variable.setKey(key);
        variable.setValueType(type);
        variable.setSecret(secret);
        if (secret) {
            EncryptedPayload encrypted = crypto.encrypt(info.project().getOrganizationId(), "variable", key, value);
            variable.setSecretCiphertext(encrypted.ciphertext());
            variable.setSecretNonce(encrypted.nonce());
            variable.setSecretKeyId(encrypted.keyId());
            variable.setPlainValue(null);
        } else {
            variable.setPlainValue(value);
        }
        variable.setDescription(description);
        variable.setTags(tags);
        variable.setExpiresAt(request.expiresAt());
        variable.setCreatedBy(actor.userId());
        variable.setUpdatedBy(actor.userId());
        variable.setCreatedAt(now);
        variable.setUpdatedAt(now);
        variableRepository.saveAndFlush(variable);
        String message = messageOrDefault(request.message(), "Added " + key);
        VersioningService.RecordedVersion version = versioningService.recordChangeSet(env, message,
                List.of(ChangeRecord.created(variable)), actor);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("key", key);
        meta.put("isSecret", secret);
        meta.put("valueType", type.name());
        afterChange(info, env, actor, version.version().getVersionNumber(), version.version().getSummary(), message,
                "VARIABLE_CREATED", "variable", variable.getId(), meta, null);
        return toView(variable, actor);
    }

    // ---------------------------------------------------------------- update

    @Override
    @Transactional
    public VariableView updateVariable(AuthPrincipal principal, Actor actor, UUID environmentId, UUID variableId,
                                       UpdateVariableRequest request) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        requireWritable(info);
        Environment env = lockEnvironment(environmentId);
        assertBaseVersion(env, request.baseVersion());
        EnvironmentVariable variable = variableRepository.findByIdAndEnvironmentId(variableId, environmentId)
                .orElseThrow(() -> ApiException.notFound("Variable"));
        Instant now = clock.instant();
        UUID orgId = info.project().getOrganizationId();

        String oldKey = variable.getKey();
        String newKey = request.key() != null ? VariableRules.validateKey(request.key()) : oldKey;
        boolean keyChanged = !newKey.equals(oldKey);
        if (keyChanged) {
            variableRepository.findByEnvironmentIdAndKey(environmentId, newKey)
                    .filter(other -> !other.getId().equals(variableId))
                    .ifPresent(other -> {
                        throw ApiException.conflict("VARIABLE_EXISTS", "A variable with this key already exists in the environment");
                    });
        }
        ValueType oldType = variable.getValueType();
        ValueType newType = request.valueType() != null ? request.valueType() : oldType;
        boolean typeChanged = newType != oldType;
        boolean oldSecret = variable.isSecret();
        boolean newSecret = request.isSecret() != null ? request.isSecret() : oldSecret;
        boolean classificationChanged = newSecret != oldSecret;
        boolean valueProvided = request.value() != null;
        // Decrypting an existing secret or turning it into plain configuration requires reveal permission.
        boolean touchesSecretMaterial = oldSecret && (valueProvided || keyChanged || typeChanged || !newSecret);
        if (touchesSecretMaterial && !info.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN",
                    "You need permission to reveal secrets in this environment to change a secret value, key, type, or classification");
        }

        String description = request.description() != null ? VariableRules.validateDescription(request.description()) : variable.getDescription();
        List<String> tags = request.tags() != null ? VariableRules.normalizeTags(request.tags()) : new ArrayList<>(variable.getTags() == null ? List.of() : variable.getTags());
        if (Boolean.TRUE.equals(request.clearExpiry()) && request.expiresAt() != null) {
            throw ApiException.unprocessable("INVALID_EXPIRY", "Cannot set and clear the expiry at the same time");
        }
        validateExpiry(request.expiresAt(), false);
        Instant newExpires = Boolean.TRUE.equals(request.clearExpiry()) ? null
                : (request.expiresAt() != null ? request.expiresAt() : variable.getExpiresAt());

        String oldPlain = null;
        if (!oldSecret) {
            oldPlain = variable.getPlainValue() == null ? "" : variable.getPlainValue();
        } else if (touchesSecretMaterial) {
            oldPlain = readPlain(orgId, variable);
        }
        String effectiveValue = valueProvided ? request.value() : oldPlain;
        boolean valueChanged = false;
        if (!oldSecret || touchesSecretMaterial) {
            validateValue(effectiveValue, newType);
            valueChanged = valueProvided && !effectiveValue.equals(oldPlain);
        }

        List<String> changedFields = new ArrayList<>();
        if (keyChanged) {
            changedFields.add("key");
        }
        if (typeChanged) {
            changedFields.add("valueType");
        }
        if (classificationChanged) {
            changedFields.add("isSecret");
        }
        if (valueChanged) {
            changedFields.add("value");
        }
        if (!Objects.equals(description, variable.getDescription())) {
            changedFields.add("description");
        }
        if (!Objects.equals(tags, variable.getTags() == null ? List.of() : variable.getTags())) {
            changedFields.add("tags");
        }
        if (!Objects.equals(newExpires, variable.getExpiresAt())) {
            changedFields.add("expiresAt");
        }
        if (changedFields.isEmpty()) {
            return toView(variable, actor);
        }
        boolean secretRotated = oldSecret && newSecret && valueChanged;
        variable.setKey(newKey);
        variable.setValueType(newType);
        variable.setSecret(newSecret);
        variable.setDescription(description);
        variable.setTags(new ArrayList<>(tags));
        variable.setExpiresAt(newExpires);
        if (newSecret) {
            boolean needsEncrypt = !oldSecret || valueChanged || keyChanged;
            if (needsEncrypt) {
                EncryptedPayload encrypted = crypto.encrypt(orgId, "variable", newKey, effectiveValue);
                variable.setSecretCiphertext(encrypted.ciphertext());
                variable.setSecretNonce(encrypted.nonce());
                variable.setSecretKeyId(encrypted.keyId());
            }
            variable.setPlainValue(null);
            if (secretRotated) {
                variable.setRotatedAt(now);
                if (!changedFields.contains("rotatedAt")) {
                    changedFields.add("rotatedAt");
                }
            }
        } else {
            variable.setPlainValue(effectiveValue);
            variable.setSecretCiphertext(null);
            variable.setSecretNonce(null);
            variable.setSecretKeyId(null);
        }
        variable.setUpdatedBy(actor.userId());
        variable.setUpdatedAt(now);
        variableRepository.saveAndFlush(variable);

        ChangeRecord change = new ChangeRecord(variable.getId(), newKey, "UPDATED", changedFields,
                oldSecret ? null : oldPlain, newSecret ? null : effectiveValue, oldSecret, newSecret, secretRotated);
        String message = messageOrDefault(request.message(), secretRotated ? "Rotated " + newKey : "Updated " + newKey);
        VersioningService.RecordedVersion version = versioningService.recordChangeSet(env, message, List.of(change), actor);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("key", newKey);
        if (keyChanged) {
            meta.put("previousKey", oldKey);
        }
        meta.put("changedFields", changedFields);
        meta.put("isSecret", newSecret);
        afterChange(info, env, actor, version.version().getVersionNumber(), version.version().getSummary(), message,
                secretRotated ? "SECRET_ROTATED" : "VARIABLE_UPDATED", "variable", variable.getId(), meta, null);
        return toView(variable, actor);
    }

    // ---------------------------------------------------------------- delete

    @Override
    @Transactional
    public void deleteVariable(AuthPrincipal principal, Actor actor, UUID environmentId, UUID variableId, Long baseVersion) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        requireWritable(info);
        Environment env = lockEnvironment(environmentId);
        assertBaseVersion(env, baseVersion);
        EnvironmentVariable variable = variableRepository.findByIdAndEnvironmentId(variableId, environmentId)
                .orElseThrow(() -> ApiException.notFound("Variable"));
        ChangeRecord change = ChangeRecord.deleted(variable);
        String key = variable.getKey();
        boolean secret = variable.isSecret();
        UUID variableDbId = variable.getId();
        variableRepository.delete(variable);
        variableRepository.flush();
        String message = "Deleted " + key;
        VersioningService.RecordedVersion version = versioningService.recordChangeSet(env, message, List.of(change), actor);
        afterChange(info, env, actor, version.version().getVersionNumber(), version.version().getSummary(), message,
                "VARIABLE_DELETED", "variable", variableDbId, Map.of("key", key, "isSecret", secret), null);
    }

    // ---------------------------------------------------------------- rotate

    @Override
    @Transactional
    public VariableView rotateSecret(AuthPrincipal principal, Actor actor, UUID environmentId, UUID variableId,
                                     RotateVariableRequest request) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        requireWritable(info);
        if (!info.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN",
                    "You need permission to reveal secrets in this environment to rotate a secret");
        }
        Environment env = lockEnvironment(environmentId);
        assertBaseVersion(env, request.baseVersion());
        EnvironmentVariable variable = variableRepository.findByIdAndEnvironmentId(variableId, environmentId)
                .orElseThrow(() -> ApiException.notFound("Variable"));
        if (!variable.isSecret()) {
            throw ApiException.unprocessable("NOT_SECRET", "Only secret variables can be rotated");
        }
        UUID orgId = info.project().getOrganizationId();
        String oldPlain = readPlain(orgId, variable);
        String newValue = request.value();
        validateValue(newValue, variable.getValueType());
        if (newValue.equals(oldPlain)) {
            throw ApiException.unprocessable("SAME_SECRET_VALUE", "New secret value must differ from the current value");
        }
        if (Boolean.TRUE.equals(request.clearExpiry()) && request.expiresAt() != null) {
            throw ApiException.unprocessable("INVALID_EXPIRY", "Cannot set and clear the expiry at the same time");
        }
        validateExpiry(request.expiresAt(), false);
        Instant now = clock.instant();
        Instant newExpires = Boolean.TRUE.equals(request.clearExpiry()) ? null
                : (request.expiresAt() != null ? request.expiresAt() : variable.getExpiresAt());
        List<String> changedFields = new ArrayList<>(List.of("value", "rotatedAt"));
        if (!Objects.equals(newExpires, variable.getExpiresAt())) {
            changedFields.add("expiresAt");
        }
        EncryptedPayload encrypted = crypto.encrypt(orgId, "variable", variable.getKey(), newValue);
        variable.setSecretCiphertext(encrypted.ciphertext());
        variable.setSecretNonce(encrypted.nonce());
        variable.setSecretKeyId(encrypted.keyId());
        variable.setRotatedAt(now);
        variable.setExpiresAt(newExpires);
        variable.setUpdatedBy(actor.userId());
        variable.setUpdatedAt(now);
        variableRepository.saveAndFlush(variable);
        ChangeRecord change = new ChangeRecord(variable.getId(), variable.getKey(), "UPDATED", changedFields,
                null, null, true, true, true);
        String message = messageOrDefault(request.message(), "Rotated " + variable.getKey());
        VersioningService.RecordedVersion version = versioningService.recordChangeSet(env, message, List.of(change), actor);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("key", variable.getKey());
        meta.put("rotatedAt", now.toString());
        if (newExpires != null) {
            meta.put("expiresAt", newExpires.toString());
        }
        afterChange(info, env, actor, version.version().getVersionNumber(), version.version().getSummary(), message,
                "SECRET_ROTATED", "variable", variable.getId(), meta, null);
        return toView(variable, actor);
    }

    // ---------------------------------------------------------------- import

    @Override
    @Transactional
    public ImportResult importVariables(AuthPrincipal principal, Actor actor, UUID environmentId, ImportVariablesRequest request) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        requireWritable(info);
        byte[] contentBytes = request.content().getBytes(StandardCharsets.UTF_8);
        if (contentBytes.length > properties.getLimits().getMaxImportBytes()) {
            throw ApiException.unprocessable("IMPORT_TOO_LARGE", "Import content exceeds the size limit");
        }
        Format format = ConfigFormats.parseFormat(request.format(), Format.ENV);
        String mode = parseMode(request.mode(), "merge");
        String secretMode = parseSecretMode(request.secretMode());
        Map<String, String> parsed;
        try {
            parsed = configFormats.parse(format, request.content());
        } catch (ApiException e) {
            throw e;
        }
        for (String key : parsed.keySet()) {
            VariableRules.validateKey(key);
        }
        VariableRules.validateAll(parsed, properties.getLimits().getMaxValueBytes(),
                properties.getLimits().getMaxVariablesPerEnvironment());
        Environment env = lockEnvironment(environmentId);
        assertBaseVersion(env, request.baseVersion());
        UUID orgId = info.project().getOrganizationId();
        Instant now = clock.instant();
        Map<String, EnvironmentVariable> current = new HashMap<>();
        variableRepository.findByEnvironmentIdOrderByKeyAsc(environmentId).forEach(v -> current.put(v.getKey(), v));
        boolean touchesExistingSecret = current.values().stream()
                .anyMatch(existing -> existing.isSecret() && parsed.containsKey(existing.getKey()));
        if (touchesExistingSecret && !info.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN",
                    "You need permission to reveal secrets in this environment to overwrite existing secrets");
        }

        int added = 0, updated = 0, deleted = 0, unchanged = 0;
        List<ChangeRecord> changes = new ArrayList<>();
        List<EnvironmentVariable> toSave = new ArrayList<>();
        List<EnvironmentVariable> toDelete = new ArrayList<>();

        if ("replace".equals(mode)) {
            for (EnvironmentVariable existing : current.values()) {
                if (!parsed.containsKey(existing.getKey())) {
                    toDelete.add(existing);
                    changes.add(ChangeRecord.deleted(existing));
                    deleted++;
                }
            }
        }
        for (Map.Entry<String, String> entry : parsed.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            EnvironmentVariable existing = current.get(key);
            if (existing == null) {
                boolean secret = resolveImportedSecret(secretMode, key);
                EnvironmentVariable variable = new EnvironmentVariable();
                variable.setId(UUID.randomUUID());
                variable.setEnvironmentId(environmentId);
                variable.setKey(key);
                variable.setValueType(ValueType.STRING);
                variable.setSecret(secret);
                applyValue(variable, orgId, key, value, secret);
                variable.setDescription("");
                variable.setTags(new ArrayList<>());
                variable.setCreatedBy(actor.userId());
                variable.setUpdatedBy(actor.userId());
                variable.setCreatedAt(now);
                variable.setUpdatedAt(now);
                toSave.add(variable);
                changes.add(ChangeRecord.created(variable));
                added++;
            } else {
                validateValue(value, existing.getValueType());
                String oldPlain = readPlain(orgId, existing);
                if (oldPlain.equals(value)) {
                    unchanged++;
                    continue;
                }
                existing.setSecret(existing.isSecret());
                applyValue(existing, orgId, key, value, existing.isSecret());
                if (existing.isSecret()) {
                    existing.setRotatedAt(now);
                }
                existing.setUpdatedBy(actor.userId());
                existing.setUpdatedAt(now);
                toSave.add(existing);
                changes.add(new ChangeRecord(existing.getId(), key, "UPDATED", List.of("value"),
                        existing.isSecret() ? null : oldPlain, existing.isSecret() ? null : value,
                        existing.isSecret(), existing.isSecret(), existing.isSecret()));
                updated++;
            }
        }
        int totalAfter = current.size() + added - deleted;
        if (totalAfter > properties.getLimits().getMaxVariablesPerEnvironment()) {
            throw ApiException.unprocessable("VARIABLE_LIMIT_REACHED", "Environment has reached the maximum number of variables");
        }
        if (changes.isEmpty()) {
            return new ImportResult(env.getVersion(), 0, 0, 0, unchanged, current.size(), "No changes");
        }
        if (!toDelete.isEmpty()) {
            variableRepository.deleteAll(toDelete);
        }
        if (!toSave.isEmpty()) {
            variableRepository.saveAll(toSave);
        }
        variableRepository.flush();
        String message = messageOrDefault(request.message(),
                "Imported " + parsed.size() + " variable" + (parsed.size() == 1 ? "" : "s") + " from " + format.name().toLowerCase(Locale.ROOT));
        VersioningService.RecordedVersion version = versioningService.recordChangeSet(env, message, changes, actor);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("format", format.name());
        meta.put("mode", mode);
        meta.put("added", added);
        meta.put("updated", updated);
        meta.put("deleted", deleted);
        meta.put("total", version.version().getVariableCount());
        Map<String, Object> extraData = new LinkedHashMap<>();
        extraData.put("format", format.name());
        extraData.put("mode", mode);
        extraData.put("added", added);
        extraData.put("updated", updated);
        extraData.put("deleted", deleted);
        afterChange(info, env, actor, version.version().getVersionNumber(), version.version().getSummary(), message,
                "VARIABLES_IMPORTED", "environment", env.getId(), meta, extraData);
        webhookService.enqueueEvent(info.project().getOrganizationId(), WebhookEvents.VARIABLES_IMPORTED,
                eventData(info, env, actor, message, version.version().getSummary(), extraData));
        return new ImportResult(version.version().getVersionNumber(), added, updated, deleted, unchanged,
                version.version().getVariableCount(), message);
    }

    // ---------------------------------------------------------------- copy

    @Override
    @Transactional
    public CopyResult copyVariables(AuthPrincipal principal, Actor actor, UUID sourceEnvironmentId, CopyVariablesRequest request) {
        EnvironmentAccessInfo source = accessService.resolveEnvironment(principal, sourceEnvironmentId);
        EnvironmentAccessInfo target = accessService.resolveEnvironment(principal, request.targetEnvironmentId());
        if (!source.project().getOrganizationId().equals(target.project().getOrganizationId())) {
            throw ApiException.unprocessable("CROSS_ORG_COPY", "Variables can only be copied between environments in the same organization");
        }
        requireWritable(target);
        if (target.archived()) {
            throw ApiException.unprocessable("PROJECT_ARCHIVED", "Restore the target project before copying variables");
        }
        String mode = parseMode(request.mode(), "merge");
        Environment targetEnv = lockEnvironment(target.environment().getId());
        assertBaseVersion(targetEnv, request.baseVersion());
        if (source.project().getId().equals(target.project().getId()) && source.environment().getId().equals(target.environment().getId())) {
            throw ApiException.unprocessable("SAME_ENVIRONMENT", "Choose a different target environment");
        }
        UUID orgId = target.project().getOrganizationId();
        Instant now = clock.instant();
        List<EnvironmentVariable> sourceVariables = variableRepository.findByEnvironmentIdOrderByKeyAsc(sourceEnvironmentId);
        Map<String, EnvironmentVariable> targetMap = new HashMap<>();
        variableRepository.findByEnvironmentIdOrderByKeyAsc(target.environment().getId()).forEach(v -> targetMap.put(v.getKey(), v));
        boolean sourceHasSecrets = sourceVariables.stream().anyMatch(EnvironmentVariable::isSecret);
        if (sourceHasSecrets && !source.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN", "You need permission to reveal secrets in the source environment to copy variables");
        }
        Set<String> sourceKeySet = sourceVariables.stream().map(EnvironmentVariable::getKey).collect(java.util.stream.Collectors.toSet());
        boolean touchesTargetSecret = targetMap.values().stream()
                .anyMatch(existing -> existing.isSecret() && sourceKeySet.contains(existing.getKey()));
        if (touchesTargetSecret && !target.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN", "You need permission to reveal secrets in the target environment to copy over its existing secrets");
        }
        int added = 0, updated = 0, deleted = 0, unchanged = 0;
        List<ChangeRecord> changes = new ArrayList<>();
        List<EnvironmentVariable> toSave = new ArrayList<>();
        List<EnvironmentVariable> toDelete = new ArrayList<>();
        Set<String> sourceKeys = new HashSet<>();
        for (EnvironmentVariable src : sourceVariables) {
            sourceKeys.add(src.getKey());
            String value = readPlain(orgId, src);
            boolean sourceSecret = src.isSecret();
            EnvironmentVariable existing = targetMap.get(src.getKey());
            if (existing == null) {
                EnvironmentVariable created = new EnvironmentVariable();
                created.setId(UUID.randomUUID());
                created.setEnvironmentId(targetEnv.getId());
                created.setKey(src.getKey());
                created.setValueType(src.getValueType());
                created.setSecret(sourceSecret);
                applyValue(created, orgId, created.getKey(), value, sourceSecret);
                created.setDescription(src.getDescription());
                created.setTags(new ArrayList<>(src.getTags() == null ? List.of() : src.getTags()));
                created.setExpiresAt(src.getExpiresAt());
                created.setRotatedAt(src.getRotatedAt());
                created.setCreatedBy(actor.userId());
                created.setUpdatedBy(actor.userId());
                created.setCreatedAt(now);
                created.setUpdatedAt(now);
                toSave.add(created);
                changes.add(ChangeRecord.created(created));
                added++;
            } else {
                String targetValue = readPlain(orgId, existing);
                boolean sameValue = value.equals(targetValue);
                List<String> fields = new ArrayList<>();
                if (!sameValue) {
                    fields.add("value");
                }
                if (src.isSecret() != existing.isSecret()) {
                    fields.add("isSecret");
                }
                if (src.getValueType() != existing.getValueType()) {
                    fields.add("valueType");
                }
                if (!Objects.equals(src.getDescription(), existing.getDescription())) {
                    fields.add("description");
                }
                if (!Objects.equals(src.getTags() == null ? List.of() : src.getTags(), existing.getTags() == null ? List.of() : existing.getTags())) {
                    fields.add("tags");
                }
                if (!Objects.equals(src.getExpiresAt(), existing.getExpiresAt())) {
                    fields.add("expiresAt");
                }
                if (fields.isEmpty()) {
                    unchanged++;
                    continue;
                }
                boolean wasSecret = existing.isSecret();
                existing.setValueType(src.getValueType());
                existing.setSecret(sourceSecret);
                applyValue(existing, orgId, existing.getKey(), value, sourceSecret);
                existing.setDescription(src.getDescription());
                existing.setTags(new ArrayList<>(src.getTags() == null ? List.of() : src.getTags()));
                existing.setExpiresAt(src.getExpiresAt());
                if (sourceSecret) {
                    existing.setRotatedAt(wasSecret && !sameValue ? now : src.getRotatedAt());
                } else {
                    existing.setRotatedAt(src.getRotatedAt());
                }
                existing.setUpdatedBy(actor.userId());
                existing.setUpdatedAt(now);
                toSave.add(existing);
                boolean rotated = wasSecret && sourceSecret && !sameValue;
                changes.add(new ChangeRecord(existing.getId(), existing.getKey(), "UPDATED", fields,
                        wasSecret ? null : targetValue, sourceSecret ? null : value, wasSecret, sourceSecret, rotated));
                updated++;
            }
        }
        if ("replace".equals(mode)) {
            for (EnvironmentVariable existing : targetMap.values()) {
                if (!sourceKeys.contains(existing.getKey())) {
                    toDelete.add(existing);
                    changes.add(ChangeRecord.deleted(existing));
                    deleted++;
                }
            }
        }
        if (changes.isEmpty()) {
            return new CopyResult(sourceEnvironmentId, targetEnv.getId(), targetEnv.getVersion(), 0, 0, 0, unchanged, "No changes");
        }
        if (!toDelete.isEmpty()) {
            variableRepository.deleteAll(toDelete);
        }
        if (!toSave.isEmpty()) {
            variableRepository.saveAll(toSave);
        }
        variableRepository.flush();
        String message = messageOrDefault(request.message(), "Copied variables from " + source.environment().getName());
        VersioningService.RecordedVersion version = versioningService.recordChangeSet(targetEnv, message, changes, actor);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("sourceEnvironmentId", sourceEnvironmentId.toString());
        meta.put("sourceEnvironmentName", source.environment().getName());
        meta.put("mode", mode);
        meta.put("added", added);
        meta.put("updated", updated);
        meta.put("deleted", deleted);
        afterChange(target, targetEnv, actor, version.version().getVersionNumber(), version.version().getSummary(), message,
                "VARIABLES_COPIED", "environment", targetEnv.getId(), meta, null);
        return new CopyResult(sourceEnvironmentId, targetEnv.getId(), version.version().getVersionNumber(), added, updated,
                deleted, unchanged, message);
    }

    // ---------------------------------------------------------------- rollback

    @Override
    @Transactional
    public RollbackResult rollback(AuthPrincipal principal, Actor actor, UUID environmentId, long targetVersionNumber, String requestedMessage, Long baseVersion) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        requireWritable(info);
        if (info.archived()) {
            throw ApiException.unprocessable("PROJECT_ARCHIVED", "Restore the project before rolling back configuration");
        }
        Environment env = lockEnvironment(environmentId);
        assertBaseVersion(env, baseVersion);
        EnvironmentVersion targetVersion = versionRepository.findByEnvironmentIdAndVersionNumber(environmentId, targetVersionNumber)
                .orElseThrow(() -> ApiException.notFound("Version"));
        if (env.getVersion() == targetVersionNumber) {
            throw ApiException.unprocessable("ALREADY_AT_VERSION", "Environment is already at this version");
        }
        UUID orgId = info.project().getOrganizationId();
        Instant now = clock.instant();
        List<EnvironmentVersionVariable> snapshot = snapshotRepository.findByEnvironmentVersionIdOrderByKeyAsc(targetVersion.getId());
        if (!info.canReveal() && snapshot.stream().anyMatch(EnvironmentVersionVariable::isSecret)) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN",
                    "You need permission to reveal secrets in this environment to restore a snapshot containing secrets");
        }
        Map<String, EnvironmentVersionVariable> snapshotByKey = new HashMap<>();
        snapshot.forEach(s -> snapshotByKey.put(s.getKey(), s));
        Map<String, EnvironmentVariable> currentByKey = new HashMap<>();
        variableRepository.findByEnvironmentIdOrderByKeyAsc(environmentId).forEach(v -> currentByKey.put(v.getKey(), v));
        int added = 0, updated = 0, deleted = 0, unchanged = 0;
        List<ChangeRecord> changes = new ArrayList<>();
        List<EnvironmentVariable> toSave = new ArrayList<>();
        List<EnvironmentVariable> toDelete = new ArrayList<>();

        for (EnvironmentVersionVariable snap : snapshot) {
            String value = readSnapshotPlain(orgId, snap);
            EnvironmentVariable current = currentByKey.get(snap.getKey());
            if (current == null) {
                EnvironmentVariable created = new EnvironmentVariable();
                created.setId(UUID.randomUUID());
                created.setEnvironmentId(environmentId);
                created.setKey(snap.getKey());
                created.setValueType(snap.getValueType());
                created.setSecret(snap.isSecret());
                applyValue(created, orgId, snap.getKey(), value, snap.isSecret());
                created.setDescription(snap.getDescription());
                created.setTags(new ArrayList<>(snap.getTags() == null ? List.of() : snap.getTags()));
                created.setExpiresAt(snap.getExpiresAt());
                created.setRotatedAt(snap.getRotatedAt());
                created.setCreatedBy(actor.userId());
                created.setUpdatedBy(actor.userId());
                created.setCreatedAt(now);
                created.setUpdatedAt(now);
                toSave.add(created);
                changes.add(ChangeRecord.created(created));
                added++;
                continue;
            }
            String currentValue = readPlain(orgId, current);
            boolean valueChanged = !currentValue.equals(value);
            List<String> fields = new ArrayList<>();
            if (valueChanged) {
                fields.add("value");
            }
            if (snap.isSecret() != current.isSecret()) {
                fields.add("isSecret");
            }
            if (snap.getValueType() != current.getValueType()) {
                fields.add("valueType");
            }
            if (!Objects.equals(snap.getDescription(), current.getDescription())) {
                fields.add("description");
            }
            if (!Objects.equals(snap.getTags() == null ? List.of() : snap.getTags(), current.getTags() == null ? List.of() : current.getTags())) {
                fields.add("tags");
            }
            if (!Objects.equals(snap.getExpiresAt(), current.getExpiresAt())) {
                fields.add("expiresAt");
            }
            if (!Objects.equals(snap.getRotatedAt(), current.getRotatedAt())) {
                fields.add("rotatedAt");
            }
            if (fields.isEmpty()) {
                unchanged++;
                continue;
            }
            boolean wasSecret = current.isSecret();
            boolean newSecret = snap.isSecret();
            current.setValueType(snap.getValueType());
            current.setSecret(newSecret);
            applyValue(current, orgId, snap.getKey(), value, newSecret);
            current.setDescription(snap.getDescription());
            current.setTags(new ArrayList<>(snap.getTags() == null ? List.of() : snap.getTags()));
            current.setExpiresAt(snap.getExpiresAt());
            current.setRotatedAt(snap.getRotatedAt());
            current.setUpdatedBy(actor.userId());
            current.setUpdatedAt(now);
            toSave.add(current);
            changes.add(new ChangeRecord(current.getId(), snap.getKey(), "UPDATED", fields,
                    wasSecret ? null : currentValue, newSecret ? null : value, wasSecret, newSecret, false));
            updated++;
        }
        for (EnvironmentVariable current : currentByKey.values()) {
            if (!snapshotByKey.containsKey(current.getKey())) {
                toDelete.add(current);
                changes.add(ChangeRecord.deleted(current));
                deleted++;
            }
        }
        if (changes.isEmpty()) {
            return new RollbackResult(env.getVersion(), targetVersionNumber, 0, 0, 0, unchanged);
        }
        if (!toDelete.isEmpty()) {
            variableRepository.deleteAll(toDelete);
        }
        if (!toSave.isEmpty()) {
            variableRepository.saveAll(toSave);
        }
        variableRepository.flush();
        String message = messageOrDefault(requestedMessage, "Rolled back to version " + targetVersionNumber);
        VersioningService.RecordedVersion version = versioningService.recordChangeSet(env, message, changes, actor);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("rolledBackTo", targetVersionNumber);
        meta.put("version", version.version().getVersionNumber());
        meta.put("added", added);
        meta.put("updated", updated);
        meta.put("deleted", deleted);
        afterChange(info, env, actor, version.version().getVersionNumber(), version.version().getSummary(), message,
                "VERSION_ROLLED_BACK", "environment", env.getId(), meta, null);
        return new RollbackResult(version.version().getVersionNumber(), targetVersionNumber, added, updated, deleted, unchanged);
    }

    // ---------------------------------------------------------------- sync apply

    @Override
    @Transactional
    public SyncApplyOutcome applySyncChanges(AuthPrincipal principal, Actor actor, UUID environmentId, long baseVersion,
                                            String requestedMessage, List<SyncUpsert> upserts, List<String> deletes) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        accessService.assertTokenEnvironmentBinding(principal, info);
        if (!info.canWrite()) {
            throw ApiException.forbidden(info.archived() ? "PROJECT_ARCHIVED" : "ENVIRONMENT_WRITE_FORBIDDEN",
                    info.archived() ? "Restore the project before applying changes" : "Write access is required for this environment");
        }
        if (!info.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN", "Sync push requires secret reveal capability for this environment");
        }
        if (upserts == null) {
            upserts = List.of();
        }
        if (deletes == null) {
            deletes = List.of();
        }
        if (upserts.size() + deletes.size() > properties.getLimits().getMaxVariablesPerEnvironment()) {
            throw ApiException.unprocessable("TOO_MANY_CHANGES", "Too many changes in a single sync push");
        }
        Environment env = lockEnvironment(environmentId);
        String currentEtag = etag(env);
        if (env.getVersion() != baseVersion) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("serverVersion", env.getVersion());
            details.put("baseVersion", baseVersion);
            details.put("etag", currentEtag);
            throw ApiException.conflict("VERSION_CONFLICT", "Environment changed on the server since your last sync", details);
        }
        Instant now = clock.instant();
        UUID orgId = info.project().getOrganizationId();
        Map<String, EnvironmentVariable> current = new HashMap<>();
        variableRepository.findByEnvironmentIdOrderByKeyAsc(environmentId).forEach(v -> current.put(v.getKey(), v));
        Set<String> upsertKeys = new LinkedHashSet<>();
        for (SyncUpsert upsert : upserts) {
            VariableRules.validateKey(upsert.key());
            if (!upsertKeys.add(upsert.key())) {
                throw ApiException.unprocessable("DUPLICATE_VARIABLE", "Duplicate variable in sync push: " + upsert.key());
            }
        }
        Set<String> deleteKeys = new LinkedHashSet<>();
        for (String key : deletes) {
            VariableRules.validateKey(key);
            if (!deleteKeys.add(key)) {
                throw ApiException.unprocessable("DUPLICATE_VARIABLE", "Duplicate delete in sync push: " + key);
            }
            if (upsertKeys.contains(key)) {
                throw ApiException.unprocessable("CONFLICTING_CHANGE", "A key cannot be upserted and deleted in the same push");
            }
        }
        int added = 0, updated = 0, deleted = 0, unchanged = 0;
        List<ChangeRecord> changes = new ArrayList<>();
        List<EnvironmentVariable> toSave = new ArrayList<>();
        List<EnvironmentVariable> toDelete = new ArrayList<>();
        for (SyncUpsert upsert : upserts) {
            String key = upsert.key();
            String value = upsert.value();
            if (value == null) {
                throw ApiException.unprocessable("INVALID_VALUE", "Value is required for " + key);
            }
            VariableRules.validateValueSize(value, properties.getLimits().getMaxValueBytes());
            EnvironmentVariable existing = current.get(key);
            if (existing == null) {
                ValueType type = upsert.valueType() == null ? ValueType.STRING : upsert.valueType();
                validateValue(value, type);
                boolean secret = upsert.isSecret() != null ? upsert.isSecret() : SecretClassifier.isSensitiveName(key);
                EnvironmentVariable created = new EnvironmentVariable();
                created.setId(UUID.randomUUID());
                created.setEnvironmentId(environmentId);
                created.setKey(key);
                created.setValueType(type);
                created.setSecret(secret);
                applyValue(created, orgId, key, value, secret);
                created.setDescription("");
                created.setTags(new ArrayList<>());
                created.setCreatedBy(actor.userId());
                created.setUpdatedBy(actor.userId());
                created.setCreatedAt(now);
                created.setUpdatedAt(now);
                toSave.add(created);
                changes.add(ChangeRecord.created(created));
                added++;
            } else {
                String oldPlain = readPlain(orgId, existing);
                ValueType newType = upsert.valueType() == null ? existing.getValueType() : upsert.valueType();
                validateValue(value, newType);
                boolean valueChanged = !oldPlain.equals(value);
                boolean typeChanged = newType != existing.getValueType();
                if (!valueChanged && !typeChanged) {
                    unchanged++;
                    continue;
                }
                boolean wasSecret = existing.isSecret();
                List<String> fields = new ArrayList<>();
                if (valueChanged) {
                    fields.add("value");
                }
                if (typeChanged) {
                    fields.add("valueType");
                }
                existing.setValueType(newType);
                if (existing.isSecret()) {
                    applyValue(existing, orgId, key, value, true);
                    if (valueChanged) {
                        existing.setRotatedAt(now);
                        fields.add("rotatedAt");
                    }
                } else {
                    existing.setPlainValue(value);
                }
                existing.setUpdatedBy(actor.userId());
                existing.setUpdatedAt(now);
                toSave.add(existing);
                boolean rotated = wasSecret && valueChanged;
                changes.add(new ChangeRecord(existing.getId(), key, "UPDATED", fields,
                        wasSecret ? null : oldPlain, wasSecret ? null : value, wasSecret, wasSecret, rotated));
                updated++;
            }
        }
        for (String key : deleteKeys) {
            EnvironmentVariable existing = current.get(key);
            if (existing != null) {
                toDelete.add(existing);
                changes.add(ChangeRecord.deleted(existing));
                deleted++;
            }
        }
        long newVersion = env.getVersion();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("added", added);
        summary.put("updated", updated);
        summary.put("deleted", deleted);
        summary.put("rotated", changes.stream().filter(ChangeRecord::secretRotated).count());
        if (!changes.isEmpty()) {
            if (current.size() + added - deleted > properties.getLimits().getMaxVariablesPerEnvironment()) {
                throw ApiException.unprocessable("VARIABLE_LIMIT_REACHED", "Environment has reached the maximum number of variables");
            }
            if (!toDelete.isEmpty()) {
                variableRepository.deleteAll(toDelete);
            }
            if (!toSave.isEmpty()) {
                variableRepository.saveAll(toSave);
            }
            variableRepository.flush();
            String message = messageOrDefault(requestedMessage,
                    "CLI push: " + added + " added, " + updated + " updated, " + deleted + " deleted");
            VersioningService.RecordedVersion version = versioningService.recordChangeSet(env, message, changes, actor);
            newVersion = version.version().getVersionNumber();
            env.setLastSyncedAt(now);
            environmentRepository.save(env);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("added", added);
            meta.put("updated", updated);
            meta.put("deleted", deleted);
            meta.put("unchanged", unchanged);
            meta.put("tokenId", actor.tokenId() == null ? null : actor.tokenId().toString());
            afterChange(info, env, actor, newVersion, version.version().getSummary(), message, "SYNC_PUSH", "environment", env.getId(), meta, null);
        } else {
            env.setLastSyncedAt(now);
            environmentRepository.save(env);
        }
        return new SyncApplyOutcome(newVersion, etag(env), added, updated, deleted, unchanged, !changes.isEmpty(), summary);
    }

    // ---------------------------------------------------------------- helpers

    private void assertBaseVersion(Environment env, Long baseVersion) {
        if (baseVersion != null && env.getVersion() != baseVersion) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("serverVersion", env.getVersion());
            details.put("baseVersion", baseVersion);
            throw ApiException.conflict("VERSION_CONFLICT",
                    "This environment changed on the server. Refresh and try again.", details);
        }
    }

    private Environment lockEnvironment(UUID environmentId) {
        Environment env = environmentRepository.findByIdForUpdate(environmentId)
                .orElseThrow(() -> ApiException.notFound("Environment"));
        // Access checks load the environment earlier in this transaction, so the
        // persistence context can hold a stale version. Refresh after acquiring
        // the row lock so concurrent writers compute the next version from the
        // latest committed value instead of colliding on environment_versions_number_uq.
        entityManager.refresh(env);
        return env;
    }

    private void requireWritable(EnvironmentAccessInfo info) {
        if (info.archived()) {
            throw ApiException.unprocessable("PROJECT_ARCHIVED", "Restore the project before changing configuration");
        }
        if (!info.canWrite()) {
            throw ApiException.forbidden("ENVIRONMENT_WRITE_FORBIDDEN", "You have read-only access to this environment");
        }
    }

    private void validateValue(String value, ValueType type) {
        VariableRules.validateValueSize(value, properties.getLimits().getMaxValueBytes());
        VariableRules.validateFormat(type, value);
    }

    private void validateExpiry(Instant expiresAt, boolean allowPast) {
        if (expiresAt != null && !allowPast && !expiresAt.isAfter(clock.instant())) {
            throw ApiException.unprocessable("INVALID_EXPIRY", "Expiration time must be in the future");
        }
    }

    private String readPlain(UUID orgId, EnvironmentVariable variable) {
        if (!variable.isSecret()) {
            return variable.getPlainValue() == null ? "" : variable.getPlainValue();
        }
        return crypto.decrypt(orgId, "variable", variable.getKey(), variable.getSecretCiphertext(),
                variable.getSecretNonce(), variable.getSecretKeyId());
    }

    private String readSnapshotPlain(UUID orgId, EnvironmentVersionVariable snapshot) {
        if (!snapshot.isSecret()) {
            return snapshot.getPlainValue() == null ? "" : snapshot.getPlainValue();
        }
        return crypto.decrypt(orgId, "variable", snapshot.getKey(), snapshot.getSecretCiphertext(),
                snapshot.getSecretNonce(), snapshot.getSecretKeyId());
    }

    private void applyValue(EnvironmentVariable variable, UUID orgId, String key, String value, boolean secret) {
        if (secret) {
            EncryptedPayload encrypted = crypto.encrypt(orgId, "variable", key, value);
            variable.setSecretCiphertext(encrypted.ciphertext());
            variable.setSecretNonce(encrypted.nonce());
            variable.setSecretKeyId(encrypted.keyId());
            variable.setPlainValue(null);
        } else {
            variable.setPlainValue(value);
            variable.setSecretCiphertext(null);
            variable.setSecretNonce(null);
            variable.setSecretKeyId(null);
        }
    }

    private static boolean resolveImportedSecret(String secretMode, String key) {
        return switch (secretMode) {
            case "ALL" -> true;
            case "NONE" -> false;
            default -> SecretClassifier.isSensitiveName(key);
        };
    }

    private static String parseSecretMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "AUTO";
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("AUTO") && !normalized.equals("ALL") && !normalized.equals("NONE")) {
            throw ApiException.unprocessable("INVALID_SECRET_MODE", "Secret mode must be auto, all, or none");
        }
        return normalized;
    }

    private static String parseMode(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (!normalized.equals("merge") && !normalized.equals("replace")) {
            throw ApiException.unprocessable("INVALID_IMPORT_MODE", "Mode must be merge or replace");
        }
        return normalized;
    }

    private static String messageOrDefault(String requested, String fallback) {
        String message = requested == null || requested.isBlank() ? fallback : requested.trim();
        return message.length() > 500 ? message.substring(0, 500) : message;
    }

    private static String etag(Environment env) {
        return "env-" + env.getId() + "-v" + env.getVersion();
    }

    private VariableView toView(EnvironmentVariable variable, Actor actor) {
        return new VariableView(variable.getId(), variable.getEnvironmentId(), variable.getKey(), variable.getValueType(),
                variable.isSecret(), variable.isSecret() ? null : variable.getPlainValue(), variable.isSecret(),
                variable.getDescription(), variable.getTags() == null ? List.of() : variable.getTags(),
                variable.getExpiresAt(), variable.getRotatedAt(), variable.getCreatedAt(), variable.getUpdatedAt(),
                variable.getUpdatedBy() == null ? null : new VariableDtos.UserRef(variable.getUpdatedBy(),
                        variable.getUpdatedBy().equals(actor.userId()) ? actor.name() : null));
    }

    private Map<String, Object> eventData(EnvironmentAccessInfo info, Environment env, Actor actor, String message,
                                          Map<String, Object> summary, Map<String, Object> extra) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("projectId", info.project().getId().toString());
        data.put("projectName", info.project().getName());
        data.put("environmentId", env.getId().toString());
        data.put("environmentName", env.getName());
        data.put("environmentSlug", env.getSlug());
        data.put("environmentVersion", env.getVersion());
        Map<String, Object> actorMap = new LinkedHashMap<>();
        actorMap.put("id", actor.userId() == null ? null : actor.userId().toString());
        actorMap.put("name", actor.name());
        data.put("actor", actorMap);
        data.put("message", message);
        data.put("summary", summary);
        if (extra != null) {
            data.putAll(extra);
        }
        return data;
    }

    private void afterChange(EnvironmentAccessInfo info, Environment env, Actor actor, long version,
                             Map<String, Object> summary, String message, String auditAction, String resourceType,
                             UUID resourceId, Map<String, Object> metadata, Map<String, Object> extraWebhookData) {
        UUID orgId = info.project().getOrganizationId();
        auditService.record(actor, orgId, info.project().getId(), env.getId(), auditAction, resourceType, resourceId, metadata);
        notificationService.notifyEnvironmentUpdated(info.project(), env, actor, version, message);
        realtimeNotifier.environmentChanged(orgId, info.project().getId(), env.getId(), version, auditAction, actor);
        webhookService.enqueueEvent(orgId, WebhookEvents.ENVIRONMENT_UPDATED,
                eventData(info, env, actor, message, summary, extraWebhookData));
    }
}
