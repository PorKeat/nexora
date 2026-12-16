package com.nexora.versioning.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.versioning.dto.VersionDtos.VersionCompareView;
import com.nexora.versioning.dto.VersionDtos.VersionDetail;
import com.nexora.versioning.dto.VersionDtos.VersionPage;

import java.util.UUID;

public interface VersionQueryService {

    public VersionPage list(AuthPrincipal principal, UUID environmentId, int page, int size);

    public VersionDetail detail(AuthPrincipal principal, UUID environmentId, long versionNumber);

    public VersionCompareView compare(AuthPrincipal principal, UUID environmentId, long fromVersionNumber, long toVersionNumber);
}
