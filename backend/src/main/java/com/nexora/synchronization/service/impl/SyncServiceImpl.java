package com.nexora.synchronization.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.model.ProjectAccess;
import com.nexora.access.service.AccessService;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.util.Hashes;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.dto.EnvironmentDtos.CompareView;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.service.EnvironmentService;
import com.nexora.organization.entity.Organization;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.organization.repository.OrganizationRepository;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.nexora.synchronization.dto.SyncDtos.CliEnvironmentView;
import com.nexora.synchronization.dto.SyncDtos.CliMeView;
import com.nexora.synchronization.dto.SyncDtos.CliProjectsView;
import com.nexora.synchronization.dto.SyncDtos.CliProjectView;
import com.nexora.synchronization.dto.SyncDtos.SyncApplyRequest;
import com.nexora.synchronization.dto.SyncDtos.SyncApplyView;
import com.nexora.synchronization.dto.SyncDtos.SyncConfigView;
import com.nexora.synchronization.dto.SyncDtos.SyncLocalHash;
import com.nexora.synchronization.dto.SyncDtos.SyncPlanRequest;
import com.nexora.synchronization.dto.SyncDtos.SyncPlanView;
import com.nexora.synchronization.dto.SyncDtos.SyncStatusView;
import com.nexora.synchronization.dto.SyncDtos.SyncUpsertRequest;
import com.nexora.synchronization.dto.SyncDtos.SyncVariable;
import com.nexora.synchronization.service.SyncService;
import com.nexora.synchronization.service.SyncStateService;
import com.nexora.tokens.entity.ApiToken;
import com.nexora.tokens.repository.ApiTokenRepository;
import com.nexora.variables.entity.EnvironmentVariable;
import com.nexora.variables.repository.EnvironmentVariableAggregate;
import com.nexora.variables.repository.EnvironmentVariableRepository;
import com.nexora.variables.service.VariableCommandService;
import com.nexora.variables.support.VariableRules;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class SyncServiceImpl implements SyncService {

    private final AccessService accessService;
    private final EnvironmentVariableRepository variableRepository;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final SyncStateService syncStateService;
    private final VariableCommandService commandService;
    private final com.nexora.secrets.service.EnvelopeCryptoService crypto;
    private final ApiTokenRepository apiTokenRepository;
    private final EnvironmentService environmentService;
    private final Clock clock;

    public SyncServiceImpl(AccessService accessService,
                           EnvironmentVariableRepository variableRepository,
                           OrganizationRepository organizationRepository,
                           OrganizationMemberRepository organizationMemberRepository,
                           SyncStateService syncStateService,
                           VariableCommandService commandService,
                           com.nexora.secrets.service.EnvelopeCryptoService crypto,
                           ApiTokenRepository apiTokenRepository,
                           EnvironmentService environmentService,
                           Clock clock) {
        this.accessService = accessService;
        this.variableRepository = variableRepository;
        this.organizationRepository = organizationRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.syncStateService = syncStateService;
        this.commandService = commandService;
        this.crypto = crypto;
        this.apiTokenRepository = apiTokenRepository;
        this.environmentService = environmentService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SyncStatusView status(AuthPrincipal principal, UUID environmentId) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        accessService.assertTokenScope(principal, "sync:read");
        accessService.assertTokenEnvironmentBinding(principal, info);
        Environment env = info.environment();
        long variableCount = 0;
        long secretCount = 0;
        for (EnvironmentVariableAggregate agg : variableRepository.aggregateByEnvironmentIds(List.of(environmentId))) {
            variableCount = agg.getVariableCount();
            secretCount = agg.getSecretCount();
        }
        Organization org = organizationRepository.findById(info.project().getOrganizationId()).orElse(null);
        return new SyncStatusView(env.getId(), env.getName(), env.getSlug(), info.project().getId(), info.project().getName(),
                info.project().getSlug(), info.project().getOrganizationId(), org == null ? "" : org.getName(),
                env.getVersion(), etag(env), variableCount, secretCount, env.getUpdatedAt(), env.getLastSyncedAt());
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public PullOutcome pull(AuthPrincipal principal, Actor actor, UUID environmentId, String ifNoneMatch) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        accessService.assertTokenScope(principal, "sync:read");
        accessService.assertTokenEnvironmentBinding(principal, info);
        Environment env = info.environment();
        String currentEtag = etag(env);
        if (matchesIfNoneMatch(ifNoneMatch, currentEtag)) {
            return new PullOutcome(true, currentEtag, null);
        }
        UUID orgId = info.project().getOrganizationId();
        List<EnvironmentVariable> variables = variableRepository.findByEnvironmentIdOrderByKeyAsc(environmentId);
        long secretCount = variables.stream().filter(EnvironmentVariable::isSecret).count();
        if (secretCount > 0 && !info.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN",
                    "You do not have permission to pull secrets from this environment. Request reveal access or use a token owned by an authorized user.");
        }
        List<SyncVariable> syncVariables = new ArrayList<>(variables.size());
        for (EnvironmentVariable variable : variables) {
            String value;
            if (variable.isSecret()) {
                value = crypto.decrypt(orgId, "variable", variable.getKey(), variable.getSecretCiphertext(),
                        variable.getSecretNonce(), variable.getSecretKeyId());
            } else {
                value = variable.getPlainValue() == null ? "" : variable.getPlainValue();
            }
            syncVariables.add(new SyncVariable(variable.getKey(), value, variable.isSecret(), variable.getValueType(),
                    variable.getDescription(), variable.getExpiresAt()));
        }
        Instant now = clock.instant();
        // Independent transaction: update last_synced_at + write audit without disturbing this repeatable-read snapshot.
        syncStateService.recordPull(orgId, info.project().getId(), environmentId, actor, env.getVersion(),
                variables.size(), (int) secretCount, now);
        SyncConfigView config = new SyncConfigView(env.getId(), env.getName(), env.getSlug(), info.project().getId(),
                info.project().getName(), orgId, env.getVersion(), currentEtag, env.getUpdatedAt(), variables.size(),
                secretCount, syncVariables);
        return new PullOutcome(false, currentEtag, config);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SyncPlanView plan(AuthPrincipal principal, UUID environmentId, SyncPlanRequest request) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        accessService.assertTokenScope(principal, "sync:read");
        accessService.assertTokenEnvironmentBinding(principal, info);
        if (!info.canWrite()) {
            throw ApiException.forbidden(info.archived() ? "PROJECT_ARCHIVED" : "ENVIRONMENT_WRITE_FORBIDDEN",
                    info.archived() ? "Restore the project before pushing changes" : "Write access is required for this environment");
        }
        if (!info.canReveal()) {
            throw ApiException.forbidden("SECRET_REVEAL_FORBIDDEN", "Sync push requires secret reveal capability for this environment");
        }
        Environment env = info.environment();
        long serverVersion = env.getVersion();
        long baseVersion = request.baseVersion() == null ? -1 : request.baseVersion();
        Map<String, String> localHashes = new LinkedHashMap<>();
        for (SyncLocalHash local : request.local()) {
            VariableRules.validateKey(local.key());
            String hash = local.hash() == null ? "" : local.hash().trim().toLowerCase(Locale.ROOT);
            if (!hash.matches("^[0-9a-f]{64}$")) {
                throw ApiException.unprocessable("INVALID_HASH", "Local hashes must be lowercase SHA-256 hex digests");
            }
            if (localHashes.put(local.key(), hash) != null) {
                throw ApiException.unprocessable("DUPLICATE_VARIABLE", "Duplicate key in sync plan: " + local.key());
            }
        }
        UUID orgId = info.project().getOrganizationId();
        List<EnvironmentVariable> remote = variableRepository.findByEnvironmentIdOrderByKeyAsc(environmentId);
        Map<String, String> remoteHashes = new HashMap<>();
        for (EnvironmentVariable variable : remote) {
            String plain = variable.isSecret()
                    ? crypto.decrypt(orgId, "variable", variable.getKey(), variable.getSecretCiphertext(),
                    variable.getSecretNonce(), variable.getSecretKeyId())
                    : (variable.getPlainValue() == null ? "" : variable.getPlainValue());
            remoteHashes.put(variable.getKey(), Hashes.sha256Hex(plain));
        }
        TreeSet<String> added = new TreeSet<>();
        TreeSet<String> modified = new TreeSet<>();
        TreeSet<String> deleted = new TreeSet<>();
        int unchanged = 0;
        for (Map.Entry<String, String> local : localHashes.entrySet()) {
            String remoteHash = remoteHashes.get(local.getKey());
            if (remoteHash == null) {
                added.add(local.getKey());
            } else if (!remoteHash.equals(local.getValue())) {
                modified.add(local.getKey());
            } else {
                unchanged++;
            }
        }
        for (String remoteKey : remoteHashes.keySet()) {
            if (!localHashes.containsKey(remoteKey)) {
                deleted.add(remoteKey);
            }
        }
        boolean conflict = baseVersion != serverVersion;
        boolean upToDate = added.isEmpty() && modified.isEmpty() && deleted.isEmpty();
        return new SyncPlanView(serverVersion, baseVersion, upToDate, conflict, etag(env), new ArrayList<>(added),
                new ArrayList<>(modified), new ArrayList<>(deleted), unchanged, remote.size());
    }

    @Override
    public SyncApplyView apply(AuthPrincipal principal, Actor actor, UUID environmentId, SyncApplyRequest request) {
        accessService.assertTokenScope(principal, "sync:write");
        EnvironmentAccessInfo envInfo = accessService.resolveEnvironment(principal, environmentId);
        accessService.assertTokenEnvironmentBinding(principal, envInfo);
        if (request.baseVersion() == null || request.baseVersion() < 0) {
            throw ApiException.unprocessable("INVALID_BASE_VERSION", "baseVersion must be a non-negative integer");
        }
        List<VariableCommandService.SyncUpsert> upserts = new ArrayList<>();
        if (request.upserts() != null) {
            for (SyncUpsertRequest upsert : request.upserts()) {
                upserts.add(new VariableCommandService.SyncUpsert(upsert.key(), upsert.value(), upsert.isSecret(), upsert.valueType()));
            }
        }
        VariableCommandService.SyncApplyOutcome outcome = commandService.applySyncChanges(principal, actor, environmentId,
                request.baseVersion(), request.message(), upserts, request.deletes() == null ? List.of() : request.deletes());
        return new SyncApplyView(outcome.version(), outcome.etag(), outcome.changed(), outcome.added(), outcome.updated(),
                outcome.deleted(), outcome.unchanged(), outcome.summary());
    }

    @Override
    @Transactional(readOnly = true)
    public CliProjectsView cliProjects(AuthPrincipal principal) {
        List<OrganizationMember> memberships = organizationMemberRepository.findByUserIdOrderByCreatedAtAsc(principal.userId());
        Map<UUID, Organization> organizations = new LinkedHashMap<>();
        organizationRepository.findAllById(memberships.stream().map(OrganizationMember::getOrganizationId).toList())
                .forEach(o -> organizations.put(o.getId(), o));
        List<CliProjectView> projects = new ArrayList<>();
        for (OrganizationMember membership : memberships) {
            UUID orgId = membership.getOrganizationId();
            if (principal.tokenOrganizationId() != null && !principal.tokenOrganizationId().equals(orgId)) {
                continue;
            }
            Organization org = organizations.get(orgId);
            if (org == null) {
                continue;
            }
            for (ProjectAccess projectAccess : accessService.accessibleProjects(principal, orgId)) {
                if (principal.tokenProjectId() != null && !principal.tokenProjectId().equals(projectAccess.project().getId())) {
                    continue;
                }
                List<EnvironmentAccessInfo> envInfos = accessService.accessibleEnvironments(projectAccess, principal);
                List<UUID> envIds = new ArrayList<>();
                for (EnvironmentAccessInfo info : envInfos) {
                    if (principal.tokenEnvironmentId() == null || principal.tokenEnvironmentId().equals(info.environment().getId())) {
                        envIds.add(info.environment().getId());
                    }
                }
                Map<UUID, EnvironmentVariableAggregate> aggregates = new HashMap<>();
                if (!envIds.isEmpty()) {
                    variableRepository.aggregateByEnvironmentIds(envIds).forEach(a -> aggregates.put(a.getEnvironmentId(), a));
                }
                List<CliEnvironmentView> envViews = new ArrayList<>();
                for (EnvironmentAccessInfo info : envInfos) {
                    Environment env = info.environment();
                    if (principal.tokenEnvironmentId() != null && !principal.tokenEnvironmentId().equals(env.getId())) {
                        continue;
                    }
                    EnvironmentVariableAggregate agg = aggregates.get(env.getId());
                    envViews.add(new CliEnvironmentView(env.getId(), env.getName(), env.getSlug(), env.getType(), env.getAccessMode(),
                            env.getRevealPolicy(), env.getVersion(), agg == null ? 0 : agg.getVariableCount(),
                            agg == null ? 0 : agg.getSecretCount(), info.canReveal(), info.canWrite() && info.canReveal(),
                            info.canReveal(), info.canManage()));
                }
                projects.add(new CliProjectView(projectAccess.project().getId(), projectAccess.project().getName(),
                        projectAccess.project().getSlug(), orgId, org.getName(), projectAccess.projectRole(), envViews));
            }
        }
        return new CliProjectsView(projects);
    }

    @Override
    @Transactional(readOnly = true)
    public CliMeView cliMe(AuthPrincipal principal) {
        ApiToken token = principal.tokenId() == null ? null : apiTokenRepository.findById(principal.tokenId()).orElse(null);
        return new CliMeView(principal.userId(), principal.name(), principal.email(), principal.tokenId(),
                token == null ? null : token.getName(), principal.tokenType(), new ArrayList<>(principal.scopes()),
                token == null ? null : token.getExpiresAt(), principal.tokenProjectId(), principal.tokenEnvironmentId());
    }

    @Override
    @Transactional(readOnly = true)
    public CompareView cliCompare(AuthPrincipal principal, UUID projectId, UUID baseEnvironmentId, UUID targetEnvironmentId) {
        accessService.assertTokenScope(principal, "sync:read");
        if (baseEnvironmentId == null || targetEnvironmentId == null) {
            throw ApiException.unprocessable("MISSING_ENVIRONMENTS", "Select two environments to compare");
        }
        if (baseEnvironmentId.equals(targetEnvironmentId)) {
            throw ApiException.unprocessable("SAME_ENVIRONMENT", "Choose two different environments to compare");
        }
        EnvironmentAccessInfo baseInfo = accessService.resolveEnvironment(principal, baseEnvironmentId);
        EnvironmentAccessInfo targetInfo = accessService.resolveEnvironment(principal, targetEnvironmentId);
        accessService.assertTokenEnvironmentBinding(principal, baseInfo);
        accessService.assertTokenEnvironmentBinding(principal, targetInfo);
        if (!baseInfo.project().getId().equals(projectId) || !targetInfo.project().getId().equals(projectId)) {
            throw ApiException.notFound("Environment");
        }
        return environmentService.compare(principal, projectId, baseEnvironmentId, targetEnvironmentId);
    }

    public static String etag(Environment env) {
        return "env-" + env.getId() + "-v" + env.getVersion();
    }

    public static boolean matchesIfNoneMatch(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank()) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String value = candidate.trim();
            if (value.startsWith("W/")) {
                value = value.substring(2).trim();
            }
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            if (Objects.equals(value, etag)) {
                return true;
            }
        }
        return false;
    }
}
