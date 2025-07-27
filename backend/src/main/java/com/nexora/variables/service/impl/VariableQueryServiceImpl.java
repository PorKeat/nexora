package com.nexora.variables.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.service.AccessService;
import com.nexora.audit.service.AuditService;
import com.nexora.auth.entity.User;
import com.nexora.auth.repository.UserRepository;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.entity.Environment;
import com.nexora.integrations.service.WebhookService;
import com.nexora.integrations.support.WebhookEvents;
import com.nexora.notifications.service.NotificationService;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.nexora.variables.dto.VariableDtos.RevealView;
import com.nexora.variables.dto.VariableDtos.UserRef;
import com.nexora.variables.dto.VariableDtos.VariablePage;
import com.nexora.variables.dto.VariableDtos.VariableView;
import com.nexora.variables.entity.EnvironmentVariable;
import com.nexora.variables.model.ValueType;
import com.nexora.variables.repository.EnvironmentVariableRepository;
import com.nexora.variables.service.VariableQueryService;
import com.nexora.variables.support.ConfigFormats.Entry;
import com.nexora.variables.support.ConfigFormats.ExportFile;
import com.nexora.variables.support.ConfigFormats.Format;
import com.nexora.variables.support.ConfigFormats;
import com.nexora.versioning.dto.VersionDtos.VariableHistoryList;
import com.nexora.versioning.dto.VersionDtos.VariableHistoryView;
import com.nexora.versioning.entity.VariableVersion;
import com.nexora.versioning.repository.EnvironmentVersionRepository;
import com.nexora.versioning.repository.VariableVersionRepository;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class VariableQueryServiceImpl implements VariableQueryService {

    private static final int MAX_PAGE_SIZE = 200;
    private final EnvironmentVariableRepository variableRepository;
    private final EnvironmentVersionRepository versionRepository;
    private final VariableVersionRepository variableVersionRepository;
    private final UserRepository userRepository;
    private final AccessService accessService;
    private final EnvelopeCryptoService crypto;
    private final ConfigFormats configFormats;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final WebhookService webhookService;
    private final Clock clock;

    public VariableQueryServiceImpl(EnvironmentVariableRepository variableRepository,
                                    EnvironmentVersionRepository versionRepository,
                                    VariableVersionRepository variableVersionRepository,
                                    UserRepository userRepository,
                                    AccessService accessService,
                                    EnvelopeCryptoService crypto,
                                    ConfigFormats configFormats,
                                    AuditService auditService,
                                    NotificationService notificationService,
                                    WebhookService webhookService,
                                    Clock clock) {
        this.variableRepository = variableRepository;
        this.versionRepository = versionRepository;
        this.variableVersionRepository = variableVersionRepository;
        this.userRepository = userRepository;
        this.accessService = accessService;
        this.crypto = crypto;
        this.configFormats = configFormats;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.webhookService = webhookService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public VariablePage list(AuthPrincipal principal, UUID environmentId, String search, Boolean secret,
                             String type, String sort, String order, int page, int size) {
        accessService.resolveEnvironment(principal, environmentId);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.max(page, 0);
        ValueType typeFilter = null;
        if (type != null && !type.isBlank()) {
            try {
                typeFilter = ValueType.valueOf(type.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw ApiException.unprocessable("INVALID_VALUE_TYPE", "Unknown variable type filter");
            }
        }
        String sortProperty = switch (sort == null ? "key" : sort) {
            case "updatedAt" -> "updatedAt";
            case "createdAt" -> "createdAt";
            case "valueType" -> "valueType";
            case "key" -> "key";
            default -> throw ApiException.unprocessable("INVALID_SORT", "Unsupported sort field");
        };
        Sort.Direction direction = "desc".equalsIgnoreCase(order) ? Sort.Direction.DESC : Sort.Direction.ASC;
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(direction, sortProperty));
        String searchPattern = null;
        if (search != null && !search.isBlank()) {
            String escaped = search.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            searchPattern = "%" + escaped + "%";
        }
        final ValueType finalType = typeFilter;
        final String finalPattern = searchPattern;
        Specification<EnvironmentVariable> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("environmentId"), environmentId));
            if (finalPattern != null) {
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("key")), finalPattern, '\\'),
                        cb.like(cb.lower(root.get("description")), finalPattern, '\\')));
            }
            if (secret != null) {
                predicates.add(cb.equal(root.get("secret"), secret));
            }
            if (finalType != null) {
                predicates.add(cb.equal(root.get("valueType"), finalType));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        Page<EnvironmentVariable> result = variableRepository.findAll(spec, pageable);
        Map<UUID, String> userNames = new HashMap<>();
        List<UUID> userIds = result.getContent().stream().map(EnvironmentVariable::getUpdatedBy).filter(java.util.Objects::nonNull).distinct().toList();
        if (!userIds.isEmpty()) {
            userRepository.findAllById(userIds).forEach(u -> userNames.put(u.getId(), u.getName()));
        }
        List<VariableView> items = result.getContent().stream().map(v -> new VariableView(v.getId(), v.getEnvironmentId(),
                v.getKey(), v.getValueType(), v.isSecret(), v.isSecret() ? null : v.getPlainValue(), v.isSecret(),
                v.getDescription(), v.getTags() == null ? List.of() : v.getTags(), v.getExpiresAt(), v.getRotatedAt(),
                v.getCreatedAt(), v.getUpdatedAt(),
                v.getUpdatedBy() == null ? null : new UserRef(v.getUpdatedBy(), userNames.get(v.getUpdatedBy())))).toList();
        return new VariablePage(items, result.getTotalElements(), result.getNumber(), result.getSize(), result.getTotalPages());
    }

    @Override
    @Transactional
    public RevealView reveal(AuthPrincipal principal, Actor actor, UUID environmentId, UUID variableId) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        if (!info.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN", "You do not have permission to reveal secrets in this environment");
        }
        EnvironmentVariable variable = variableRepository.findByIdAndEnvironmentId(variableId, environmentId)
                .orElseThrow(() -> ApiException.notFound("Variable"));
        if (!variable.isSecret()) {
            throw ApiException.badRequest("NOT_SECRET", "Only secret variables need to be revealed");
        }
        String value = crypto.decrypt(info.project().getOrganizationId(), "variable", variable.getKey(),
                variable.getSecretCiphertext(), variable.getSecretNonce(), variable.getSecretKeyId());
        Instant now = clock.instant();
        auditService.record(actor, info.project().getOrganizationId(), info.project().getId(), environmentId,
                "SECRET_REVEALED", "variable", variable.getId(), Map.of("key", variable.getKey()));
        notificationService.notifySecretRevealed(info.project(), info.environment(), actor, variable.getKey());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("projectId", info.project().getId().toString());
        data.put("projectName", info.project().getName());
        data.put("environmentId", environmentId.toString());
        data.put("environmentName", info.environment().getName());
        data.put("environmentVersion", info.environment().getVersion());
        data.put("key", variable.getKey());
        Map<String, Object> actorMap = new LinkedHashMap<>();
        actorMap.put("id", actor.userId() == null ? null : actor.userId().toString());
        actorMap.put("name", actor.name());
        data.put("actor", actorMap);
        webhookService.enqueueEvent(info.project().getOrganizationId(), WebhookEvents.SECRET_REVEALED, data);
        return new RevealView(variable.getId(), variable.getKey(), value, now);
    }

    @Override
    @Transactional
    public ExportFile export(AuthPrincipal principal, Actor actor, UUID environmentId, String rawFormat, boolean includeSecrets) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        if (includeSecrets && !info.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN", "You do not have permission to export secret values from this environment");
        }
        Format format = ConfigFormats.parseFormat(rawFormat, Format.ENV);
        Environment env = info.environment();
        UUID orgId = info.project().getOrganizationId();
        List<EnvironmentVariable> variables = variableRepository.findByEnvironmentIdOrderByKeyAsc(environmentId);
        List<Entry> entries = new ArrayList<>();
        int secretCount = 0;
        for (EnvironmentVariable variable : variables) {
            String value;
            if (variable.isSecret()) {
                secretCount++;
                value = includeSecrets
                        ? crypto.decrypt(orgId, "variable", variable.getKey(), variable.getSecretCiphertext(),
                        variable.getSecretNonce(), variable.getSecretKeyId())
                        : "";
            } else {
                value = variable.getPlainValue() == null ? "" : variable.getPlainValue();
            }
            entries.add(new Entry(variable.getKey(), value, variable.isSecret(), variable.getDescription()));
        }
        ExportFile file = configFormats.export(format, env.getSlug(), env.getName(), entries);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("format", format.name());
        meta.put("includeSecrets", includeSecrets);
        meta.put("variableCount", variables.size());
        meta.put("secretCount", secretCount);
        meta.put("exportedSecrets", includeSecrets ? secretCount : 0);
        auditService.record(actor, orgId, info.project().getId(), environmentId, "CONFIG_EXPORTED", "environment", environmentId, meta);
        if (includeSecrets && secretCount > 0) {
            notificationService.notifySecretsExported(info.project(), env, actor, secretCount);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("projectId", info.project().getId().toString());
            data.put("projectName", info.project().getName());
            data.put("environmentId", environmentId.toString());
            data.put("environmentName", env.getName());
            data.put("environmentVersion", env.getVersion());
            data.put("key", "(export)");
            data.put("exportedSecrets", secretCount);
            Map<String, Object> actorMap = new LinkedHashMap<>();
            actorMap.put("id", actor.userId() == null ? null : actor.userId().toString());
            actorMap.put("name", actor.name());
            data.put("actor", actorMap);
            webhookService.enqueueEvent(orgId, WebhookEvents.SECRET_REVEALED, data);
        }
        return file;
    }

    @Override
    @Transactional(readOnly = true)
    public VariableHistoryList variableHistory(AuthPrincipal principal, UUID environmentId, UUID variableId) {
        accessService.resolveEnvironment(principal, environmentId);
        EnvironmentVariable variable = variableRepository.findByIdAndEnvironmentId(variableId, environmentId)
                .orElseThrow(() -> ApiException.notFound("Variable"));
        List<VariableVersion> records = variableVersionRepository.findByEnvironmentIdAndVariableIdOrderByCreatedAtDesc(
                environmentId, variableId, PageRequest.of(0, 50));
        Map<UUID, Long> versionNumbers = new HashMap<>();
        List<UUID> versionIds = records.stream().map(VariableVersion::getEnvironmentVersionId).distinct().toList();
        if (!versionIds.isEmpty()) {
            versionRepository.findAllById(versionIds).forEach(v -> versionNumbers.put(v.getId(), v.getVersionNumber()));
        }
        Map<UUID, String> actorNames = new HashMap<>();
        List<UUID> actorIds = records.stream().map(VariableVersion::getActorId).filter(java.util.Objects::nonNull).distinct().toList();
        if (!actorIds.isEmpty()) {
            userRepository.findAllById(actorIds).forEach(u -> actorNames.put(u.getId(), u.getName()));
        }
        List<VariableHistoryView> items = new ArrayList<>();
        for (VariableVersion record : records) {
            boolean oldSecret = Boolean.TRUE.equals(record.getOldIsSecret());
            boolean newSecret = Boolean.TRUE.equals(record.getNewIsSecret());
            String oldValue = oldSecret ? null : record.getOldPlainValue();
            String newValue = newSecret ? null : record.getNewPlainValue();
            UserRef userRef = record.getActorId() == null ? null
                    : new UserRef(record.getActorId(), actorNames.getOrDefault(record.getActorId(), "Unknown user"));
            items.add(new VariableHistoryView(record.getId(), versionNumbers.getOrDefault(record.getEnvironmentVersionId(), 0L),
                    record.getOperation(), record.getChangedFields(), oldValue, newValue, oldSecret, newSecret,
                    record.isSecretRotated(), record.getMessage(), userRef, record.getCreatedAt()));
        }
        return new VariableHistoryList(items);
    }
}
