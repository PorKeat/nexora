package com.nexora.versioning.service;

import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.entity.Environment;
import com.nexora.variables.entity.EnvironmentVariable;
import com.nexora.versioning.entity.EnvironmentVersion;
import com.nexora.versioning.model.ChangeRecord;

import java.util.List;

/**
 * Persists immutable environment snapshots. Must be called inside the caller's transaction while holding the
 * environment row lock. Snapshots duplicate ciphertext (never decrypt secrets to plaintext).
 */
public interface VersioningService {

    public record RecordedVersion(EnvironmentVersion version, List<EnvironmentVariable> snapshot) {
    }

    public RecordedVersion recordChangeSet(Environment environment, String message, List<ChangeRecord> changes, Actor actor);
}
