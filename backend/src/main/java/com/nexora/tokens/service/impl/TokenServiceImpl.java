package com.nexora.tokens.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.service.AccessService;
import com.nexora.audit.service.AuditService;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.util.Hashes;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.repository.EnvironmentRepository;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.projects.entity.Project;
import com.nexora.projects.repository.ProjectRepository;
import com.nexora.tokens.dto.TokenDtos.CreateTokenRequest;
import com.nexora.tokens.dto.TokenDtos.TokenCreatedView;
import com.nexora.tokens.dto.TokenDtos.TokenList;
import com.nexora.tokens.dto.TokenDtos.TokenView;
import com.nexora.tokens.entity.ApiToken;
import com.nexora.tokens.repository.ApiTokenRepository;
import com.nexora.tokens.service.TokenService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class TokenServiceImpl implements TokenService {

    private static final Set<String> ALLOWED_SCOPES = Set.of("sync:read", "sync:write");

    private final ApiTokenRepository tokenRepository;
    private final AccessService accessService;
    private final ProjectRepository projectRepository;
    private final EnvironmentRepository environmentRepository;
    private final AuditService auditService;
    private final Clock clock;

    public TokenServiceImpl(ApiTokenRepository tokenRepository,
                            AccessService accessService,
                            ProjectRepository projectRepository,
                            EnvironmentRepository environmentRepository,
                            AuditService auditService,
                            Clock clock) {
        this.tokenRepository = tokenRepository;
        this.accessService = accessService;
        this.projectRepository = projectRepository;
        this.environmentRepository = environmentRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional
    public TokenCreatedView create(AuthPrincipal principal, Actor actor, CreateTokenRequest request) {
        OrganizationMember orgMember = accessService.requireOrgMember(principal, request.organizationId());
        List<String> scopes = new ArrayList<>();
        for (String scope : new LinkedHashSet<>(request.scopes())) {
            if (scope == null || !ALLOWED_SCOPES.contains(scope.trim().toLowerCase(Locale.ROOT))) {
                throw ApiException.unprocessable("INVALID_SCOPE", "Scopes must be sync:read and/or sync:write");
            }
            scopes.add(scope.trim().toLowerCase(Locale.ROOT));
        }
        if (scopes.isEmpty()) {
            throw ApiException.unprocessable("INVALID_SCOPE", "Select at least one token scope");
        }
        UUID projectId = request.projectId();
        UUID environmentId = request.environmentId();
        if (environmentId != null && projectId == null) {
            throw ApiException.unprocessable("PROJECT_REQUIRED", "Select a project before binding a token to an environment");
        }
        Project project = null;
        Environment environment = null;
        if (projectId != null) {
            project = projectRepository.findByIdAndOrganizationId(projectId, request.organizationId())
                    .orElseThrow(() -> ApiException.notFound("Project"));
            accessService.requireProject(principal, projectId);
        }
        if (environmentId != null) {
            accessService.resolveEnvironment(principal, environmentId);
            environment = environmentRepository.findByIdAndProjectId(environmentId, projectId)
                    .orElseThrow(() -> ApiException.notFound("Environment"));
        }
        int days = request.expiresInDays() == null ? 90 : request.expiresInDays();
        if (days < 1 || days > 365) {
            throw ApiException.unprocessable("INVALID_EXPIRY", "Token expiry must be between 1 and 365 days");
        }
        Instant now = clock.instant();
        String raw = "nexora_" + Hashes.randomToken(32);
        ApiToken token = new ApiToken();
        token.setId(UUID.randomUUID());
        token.setUserId(principal.userId());
        token.setOrganizationId(request.organizationId());
        token.setProjectId(projectId);
        token.setEnvironmentId(environmentId);
        token.setName(request.name().trim());
        token.setTokenType(ApiToken.TYPE_SERVICE);
        token.setTokenPrefix(raw.substring(0, 15));
        token.setTokenHash(Hashes.sha256Hex(raw));
        token.setScopes(scopes);
        token.setExpiresAt(now.plus(Duration.ofDays(days)));
        token.setCreatedAt(now);
        tokenRepository.saveAndFlush(token);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("name", token.getName());
        meta.put("tokenPrefix", token.getTokenPrefix());
        meta.put("scopes", scopes);
        meta.put("expiresAt", token.getExpiresAt().toString());
        if (projectId != null) {
            meta.put("projectId", projectId.toString());
        }
        if (environmentId != null) {
            meta.put("environmentId", environmentId.toString());
        }
        auditService.record(actor, request.organizationId(), projectId, environmentId, "TOKEN_CREATED", "api_token", token.getId(), meta);
        TokenView view = new TokenView(token.getId(), token.getName(), token.getTokenPrefix(), token.getTokenType(),
                token.getScopes(), token.getOrganizationId(), token.getProjectId(), project == null ? null : project.getName(),
                token.getEnvironmentId(), environment == null ? null : environment.getName(), token.getExpiresAt(),
                token.getRevokedAt(), token.getLastUsedAt(), token.getCreatedAt(), true);
        return new TokenCreatedView(view, raw);
    }

    @Override
    @Transactional(readOnly = true)
    public TokenList list(AuthPrincipal principal) {
        List<ApiToken> tokens = tokenRepository.findByUserIdOrderByCreatedAtDesc(principal.userId());
        List<UUID> projectIds = tokens.stream().map(ApiToken::getProjectId).filter(java.util.Objects::nonNull).distinct().toList();
        List<UUID> envIds = tokens.stream().map(ApiToken::getEnvironmentId).filter(java.util.Objects::nonNull).distinct().toList();
        Map<UUID, String> projectNames = new HashMap<>();
        Map<UUID, String> envNames = new HashMap<>();
        if (!projectIds.isEmpty()) {
            projectRepository.findAllById(projectIds).forEach(p -> projectNames.put(p.getId(), p.getName()));
        }
        if (!envIds.isEmpty()) {
            environmentRepository.findAllById(envIds).forEach(e -> envNames.put(e.getId(), e.getName()));
        }
        Instant now = clock.instant();
        List<TokenView> items = tokens.stream().map(t -> new TokenView(t.getId(), t.getName(), t.getTokenPrefix(),
                t.getTokenType(), t.getScopes() == null ? List.of() : t.getScopes(), t.getOrganizationId(), t.getProjectId(),
                t.getProjectId() == null ? null : projectNames.get(t.getProjectId()), t.getEnvironmentId(),
                t.getEnvironmentId() == null ? null : envNames.get(t.getEnvironmentId()), t.getExpiresAt(), t.getRevokedAt(),
                t.getLastUsedAt(), t.getCreatedAt(), t.getRevokedAt() == null && t.getExpiresAt().isAfter(now))).toList();
        return new TokenList(items);
    }

    @Override
    @Transactional
    public void revoke(AuthPrincipal principal, Actor actor, UUID tokenId) {
        ApiToken token = tokenRepository.findByIdAndUserId(tokenId, principal.userId())
                .orElseThrow(() -> ApiException.notFound("API token"));
        if (token.getRevokedAt() == null) {
            token.setRevokedAt(clock.instant());
            tokenRepository.save(token);
            auditService.record(actor, token.getOrganizationId(), token.getProjectId(), token.getEnvironmentId(),
                    "TOKEN_REVOKED", "api_token", token.getId(),
                    Map.of("tokenPrefix", token.getTokenPrefix(), "name", token.getName(), "tokenType", token.getTokenType()));
        }
    }
}
