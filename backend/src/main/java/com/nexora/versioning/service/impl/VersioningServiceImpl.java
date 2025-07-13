package com.nexora.versioning.service.impl;

import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.repository.EnvironmentRepository;
import com.nexora.variables.entity.EnvironmentVariable;
import com.nexora.variables.repository.EnvironmentVariableRepository;
import com.nexora.versioning.entity.EnvironmentVersion;
import com.nexora.versioning.entity.EnvironmentVersionVariable;
import com.nexora.versioning.entity.VariableVersion;
import com.nexora.versioning.model.ChangeRecord;
import com.nexora.versioning.repository.EnvironmentVersionRepository;
import com.nexora.versioning.repository.EnvironmentVersionVariableRepository;
import com.nexora.versioning.repository.VariableVersionRepository;
import com.nexora.versioning.service.VersioningService;

import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class VersioningServiceImpl implements VersioningService {

    private final EnvironmentRepository environmentRepository;
    private final EnvironmentVariableRepository variableRepository;
    private final EnvironmentVersionRepository versionRepository;
    private final EnvironmentVersionVariableRepository snapshotRepository;
    private final VariableVersionRepository variableVersionRepository;
    private final Clock clock;

    public VersioningServiceImpl(EnvironmentRepository environmentRepository,
                                 EnvironmentVariableRepository variableRepository,
                                 EnvironmentVersionRepository versionRepository,
                                 EnvironmentVersionVariableRepository snapshotRepository,
                                 VariableVersionRepository variableVersionRepository,
                                 Clock clock) {
        this.environmentRepository = environmentRepository;
        this.variableRepository = variableRepository;
        this.versionRepository = versionRepository;
        this.snapshotRepository = snapshotRepository;
        this.variableVersionRepository = variableVersionRepository;
        this.clock = clock;
    }

    @Override
    public RecordedVersion recordChangeSet(Environment environment, String message, List<ChangeRecord> changes, Actor actor) {
        if (changes == null || changes.isEmpty()) {
            throw new IllegalArgumentException("A version requires at least one change");
        }
        Instant now = clock.instant();
        long nextVersion = environment.getVersion() + 1;
        environment.setVersion(nextVersion);
        environment.setUpdatedAt(now);

        variableRepository.flush();
        List<EnvironmentVariable> current = variableRepository.findByEnvironmentIdOrderByKeyAsc(environment.getId());

        int added = 0, updated = 0, deleted = 0, rotated = 0;
        for (ChangeRecord change : changes) {
            switch (change.operation()) {
                case "CREATED" -> added++;
                case "DELETED" -> deleted++;
                default -> updated++;
            }
            if (change.secretRotated()) {
                rotated++;
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("added", added);
        summary.put("updated", updated);
        summary.put("deleted", deleted);
        summary.put("rotated", rotated);

        String safeMessage = message == null ? "" : message.trim();
        if (safeMessage.length() > 500) {
            safeMessage = safeMessage.substring(0, 500);
        }
        EnvironmentVersion version = new EnvironmentVersion();
        version.setId(UUID.randomUUID());
        version.setEnvironmentId(environment.getId());
        version.setVersionNumber(nextVersion);
        version.setMessage(safeMessage);
        version.setSummary(summary);
        version.setVariableCount(current.size());
        version.setCreatedBy(actor == null ? null : actor.userId());
        version.setActorTokenId(actor == null ? null : actor.tokenId());
        version.setCreatedAt(now);
        versionRepository.save(version);

        List<EnvironmentVersionVariable> snapshots = new ArrayList<>(current.size());
        for (EnvironmentVariable variable : current) {
            EnvironmentVersionVariable snapshot = new EnvironmentVersionVariable();
            snapshot.setId(UUID.randomUUID());
            snapshot.setEnvironmentVersionId(version.getId());
            snapshot.setVariableId(variable.getId());
            snapshot.setKey(variable.getKey());
            snapshot.setValueType(variable.getValueType());
            snapshot.setSecret(variable.isSecret());
            snapshot.setPlainValue(variable.getPlainValue());
            snapshot.setSecretCiphertext(variable.getSecretCiphertext() == null ? null : variable.getSecretCiphertext().clone());
            snapshot.setSecretNonce(variable.getSecretNonce() == null ? null : variable.getSecretNonce().clone());
            snapshot.setSecretKeyId(variable.getSecretKeyId());
            snapshot.setDescription(variable.getDescription());
            snapshot.setTags(new ArrayList<>(variable.getTags() == null ? List.of() : variable.getTags()));
            snapshot.setExpiresAt(variable.getExpiresAt());
            snapshot.setRotatedAt(variable.getRotatedAt());
            snapshot.setVariableCreatedAt(variable.getCreatedAt() == null ? now : variable.getCreatedAt());
            snapshot.setVariableUpdatedAt(variable.getUpdatedAt() == null ? now : variable.getUpdatedAt());
            snapshot.setCreatedBy(variable.getCreatedBy());
            snapshot.setUpdatedBy(variable.getUpdatedBy());
            snapshots.add(snapshot);
        }
        snapshotRepository.saveAll(snapshots);

        List<VariableVersion> records = new ArrayList<>(changes.size());
        for (ChangeRecord change : changes) {
            VariableVersion record = new VariableVersion();
            record.setId(UUID.randomUUID());
            record.setEnvironmentId(environment.getId());
            record.setEnvironmentVersionId(version.getId());
            record.setVariableId(change.variableId());
            record.setKey(change.key());
            record.setOperation(change.operation());
            record.setChangedFields(new ArrayList<>(change.changedFields() == null ? List.of() : change.changedFields()));
            record.setOldPlainValue(Boolean.TRUE.equals(change.oldIsSecret()) ? null : change.oldPlainValue());
            record.setNewPlainValue(Boolean.TRUE.equals(change.newIsSecret()) ? null : change.newPlainValue());
            record.setOldIsSecret(change.oldIsSecret());
            record.setNewIsSecret(change.newIsSecret());
            record.setSecretRotated(change.secretRotated());
            record.setMessage(safeMessage);
            record.setActorId(actor == null ? null : actor.userId());
            record.setActorTokenId(actor == null ? null : actor.tokenId());
            record.setCreatedAt(now);
            records.add(record);
        }
        variableVersionRepository.saveAll(records);
        environmentRepository.save(environment);
        return new RecordedVersion(version, current);
    }
}
