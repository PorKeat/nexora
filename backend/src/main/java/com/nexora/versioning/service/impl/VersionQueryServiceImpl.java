package com.nexora.versioning.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.service.AccessService;
import com.nexora.auth.repository.UserRepository;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.ApiException;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.nexora.variables.dto.VariableDtos.UserRef;
import com.nexora.versioning.dto.VersionDtos.VersionChange;
import com.nexora.versioning.dto.VersionDtos.VersionCompareEntry;
import com.nexora.versioning.dto.VersionDtos.VersionCompareSummary;
import com.nexora.versioning.dto.VersionDtos.VersionCompareView;
import com.nexora.versioning.dto.VersionDtos.VersionDetail;
import com.nexora.versioning.dto.VersionDtos.VersionPage;
import com.nexora.versioning.dto.VersionDtos.VersionRef;
import com.nexora.versioning.dto.VersionDtos.VersionSummary;
import com.nexora.versioning.entity.EnvironmentVersion;
import com.nexora.versioning.entity.EnvironmentVersionVariable;
import com.nexora.versioning.entity.VariableVersion;
import com.nexora.versioning.repository.EnvironmentVersionRepository;
import com.nexora.versioning.repository.EnvironmentVersionVariableRepository;
import com.nexora.versioning.repository.VariableVersionRepository;
import com.nexora.versioning.service.VersionQueryService;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class VersionQueryServiceImpl implements VersionQueryService {

    private final EnvironmentVersionRepository versionRepository;
    private final EnvironmentVersionVariableRepository snapshotRepository;
    private final VariableVersionRepository variableVersionRepository;
    private final UserRepository userRepository;
    private final AccessService accessService;
    private final EnvelopeCryptoService crypto;

    public VersionQueryServiceImpl(EnvironmentVersionRepository versionRepository,
                                   EnvironmentVersionVariableRepository snapshotRepository,
                                   VariableVersionRepository variableVersionRepository,
                                   UserRepository userRepository,
                                   AccessService accessService,
                                   EnvelopeCryptoService crypto) {
        this.versionRepository = versionRepository;
        this.snapshotRepository = snapshotRepository;
        this.variableVersionRepository = variableVersionRepository;
        this.userRepository = userRepository;
        this.accessService = accessService;
        this.crypto = crypto;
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

    @Override
    @Transactional(readOnly = true)
    public VersionCompareView compare(AuthPrincipal principal, UUID environmentId, long fromVersionNumber, long toVersionNumber) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        if (fromVersionNumber == toVersionNumber) {
            throw ApiException.unprocessable("SAME_VERSION", "Choose two different versions to compare");
        }
        EnvironmentVersion from = versionRepository.findByEnvironmentIdAndVersionNumber(environmentId, fromVersionNumber)
                .orElseThrow(() -> ApiException.notFound("Version"));
        EnvironmentVersion to = versionRepository.findByEnvironmentIdAndVersionNumber(environmentId, toVersionNumber)
                .orElseThrow(() -> ApiException.notFound("Version"));

        Map<String, EnvironmentVersionVariable> fromMap = new LinkedHashMap<>();
        snapshotRepository.findByEnvironmentVersionIdOrderByKeyAsc(from.getId()).forEach(v -> fromMap.put(v.getKey(), v));
        Map<String, EnvironmentVersionVariable> toMap = new LinkedHashMap<>();
        snapshotRepository.findByEnvironmentVersionIdOrderByKeyAsc(to.getId()).forEach(v -> toMap.put(v.getKey(), v));

        TreeSet<String> keys = new TreeSet<>();
        keys.addAll(fromMap.keySet());
        keys.addAll(toMap.keySet());

        UUID orgId = info.project().getOrganizationId();
        List<VersionCompareEntry> entries = new ArrayList<>();
        long same = 0;
        long changedCount = 0;
        long added = 0;
        long removed = 0;

        for (String key : keys) {
            EnvironmentVersionVariable oldVar = fromMap.get(key);
            EnvironmentVersionVariable newVar = toMap.get(key);
            String status;
            boolean changed;
            if (oldVar != null && newVar != null) {
                boolean valueChanged = !readComparableValue(orgId, oldVar).equals(readComparableValue(orgId, newVar));
                changed = valueChanged || oldVar.isSecret() != newVar.isSecret() || oldVar.getValueType() != newVar.getValueType();
                if (changed) {
                    status = "CHANGED";
                    changedCount++;
                } else {
                    status = "SAME";
                    same++;
                }
            } else if (oldVar != null) {
                status = "REMOVED";
                changed = true;
                removed++;
            } else {
                status = "ADDED";
                changed = true;
                added++;
            }
            String oldValue = oldVar == null || oldVar.isSecret() ? null : oldVar.getPlainValue();
            String newValue = newVar == null || newVar.isSecret() ? null : newVar.getPlainValue();
            entries.add(new VersionCompareEntry(key, status, changed, oldValue, newValue,
                    oldVar != null && oldVar.isSecret(), newVar != null && newVar.isSecret(),
                    oldVar != null && oldVar.isSecret(), newVar != null && newVar.isSecret(),
                    oldVar == null ? null : oldVar.getValueType(), newVar == null ? null : newVar.getValueType()));
        }

        VersionCompareSummary summary = new VersionCompareSummary(entries.size(), same, changedCount, added, removed);
        VersionRef fromRef = new VersionRef(from.getVersionNumber(), from.getMessage(), from.getVariableCount(), from.getCreatedAt());
        VersionRef toRef = new VersionRef(to.getVersionNumber(), to.getMessage(), to.getVariableCount(), to.getCreatedAt());
        return new VersionCompareView(fromRef, toRef, summary, entries);
    }

    private String readComparableValue(UUID orgId, EnvironmentVersionVariable variable) {
        if (!variable.isSecret()) {
            return variable.getPlainValue() == null ? "" : variable.getPlainValue();
        }
        return crypto.decrypt(orgId, "variable", variable.getKey(), variable.getSecretCiphertext(),
                variable.getSecretNonce(), variable.getSecretKeyId());
    }
}
