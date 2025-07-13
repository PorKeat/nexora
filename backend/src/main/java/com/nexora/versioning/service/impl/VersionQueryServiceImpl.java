package com.nexora.versioning.service.impl;

import com.nexora.access.service.AccessService;
import com.nexora.auth.repository.UserRepository;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.ApiException;
import com.nexora.variables.dto.VariableDtos.UserRef;
import com.nexora.versioning.dto.VersionDtos.VersionChange;
import com.nexora.versioning.dto.VersionDtos.VersionDetail;
import com.nexora.versioning.dto.VersionDtos.VersionPage;
import com.nexora.versioning.dto.VersionDtos.VersionSummary;
import com.nexora.versioning.entity.EnvironmentVersion;
import com.nexora.versioning.entity.VariableVersion;
import com.nexora.versioning.repository.EnvironmentVersionRepository;
import com.nexora.versioning.repository.VariableVersionRepository;
import com.nexora.versioning.service.VersionQueryService;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class VersionQueryServiceImpl implements VersionQueryService {

    private final EnvironmentVersionRepository versionRepository;
    private final VariableVersionRepository variableVersionRepository;
    private final UserRepository userRepository;
    private final AccessService accessService;

    public VersionQueryServiceImpl(EnvironmentVersionRepository versionRepository,
                                   VariableVersionRepository variableVersionRepository,
                                   UserRepository userRepository,
                                   AccessService accessService) {
        this.versionRepository = versionRepository;
        this.variableVersionRepository = variableVersionRepository;
        this.userRepository = userRepository;
        this.accessService = accessService;
    }

    @Override
    @Transactional(readOnly = true)
    public VersionPage list(AuthPrincipal principal, UUID environmentId, int page, int size) {
        accessService.resolveEnvironment(principal, environmentId);
        int safeSize = Math.min(Math.max(size, 1), 50);
        int safePage = Math.max(page, 0);
        Page<EnvironmentVersion> versions = versionRepository.findByEnvironmentId(environmentId,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "versionNumber")));
        Map<UUID, String> names = new HashMap<>();
        List<UUID> userIds = versions.getContent().stream().map(EnvironmentVersion::getCreatedBy).filter(java.util.Objects::nonNull).distinct().toList();
        if (!userIds.isEmpty()) {
            userRepository.findAllById(userIds).forEach(u -> names.put(u.getId(), u.getName()));
        }
        List<VersionSummary> items = new ArrayList<>();
        for (EnvironmentVersion v : versions.getContent()) {
            UserRef ref = v.getCreatedBy() == null ? null : new UserRef(v.getCreatedBy(), names.getOrDefault(v.getCreatedBy(), "Unknown user"));
            items.add(new VersionSummary(v.getId(), v.getVersionNumber(), v.getMessage(), v.getSummary(), v.getVariableCount(), ref, v.getCreatedAt()));
        }
        return new VersionPage(items, versions.getTotalElements(), versions.getNumber(), versions.getSize(), versions.getTotalPages());
    }

    @Override
    @Transactional(readOnly = true)
    public VersionDetail detail(AuthPrincipal principal, UUID environmentId, long versionNumber) {
        accessService.resolveEnvironment(principal, environmentId);
        EnvironmentVersion version = versionRepository.findByEnvironmentIdAndVersionNumber(environmentId, versionNumber)
                .orElseThrow(() -> ApiException.notFound("Version"));
        List<VariableVersion> records = variableVersionRepository.findByEnvironmentVersionIdOrderByKeyAscIdAsc(version.getId());
        Map<UUID, String> names = new HashMap<>();
        List<UUID> userIds = new ArrayList<>();
        if (version.getCreatedBy() != null) {
            userIds.add(version.getCreatedBy());
        }
        records.stream().map(VariableVersion::getActorId).filter(java.util.Objects::nonNull).distinct().forEach(userIds::add);
        if (!userIds.isEmpty()) {
            userRepository.findAllById(userIds).forEach(u -> names.put(u.getId(), u.getName()));
        }
        UserRef creator = version.getCreatedBy() == null ? null
                : new UserRef(version.getCreatedBy(), names.getOrDefault(version.getCreatedBy(), "Unknown user"));
        List<VersionChange> changes = new ArrayList<>();
        for (VariableVersion r : records) {
            boolean oldSecret = Boolean.TRUE.equals(r.getOldIsSecret());
            boolean newSecret = Boolean.TRUE.equals(r.getNewIsSecret());
            changes.add(new VersionChange(r.getKey(), r.getOperation(), r.getChangedFields(),
                    oldSecret ? null : r.getOldPlainValue(), newSecret ? null : r.getNewPlainValue(),
                    oldSecret, newSecret, oldSecret, newSecret, r.isSecretRotated()));
        }
        return new VersionDetail(version.getVersionNumber(), version.getMessage(), version.getSummary(),
                version.getVariableCount(), creator, version.getCreatedAt(), changes);
    }
}
