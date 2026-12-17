package com.nexora.synchronization.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.dto.EnvironmentDtos.CompareView;
import com.nexora.synchronization.dto.SyncDtos.CliMeView;
import com.nexora.synchronization.dto.SyncDtos.CliProjectsView;
import com.nexora.synchronization.dto.SyncDtos.SyncApplyRequest;
import com.nexora.synchronization.dto.SyncDtos.SyncApplyView;
import com.nexora.synchronization.dto.SyncDtos.SyncConfigView;
import com.nexora.synchronization.dto.SyncDtos.SyncPlanRequest;
import com.nexora.synchronization.dto.SyncDtos.SyncPlanView;
import com.nexora.synchronization.dto.SyncDtos.SyncStatusView;

import java.util.UUID;

public interface SyncService {

    public record PullOutcome(boolean notModified, String etag, SyncConfigView config) {
        public String quotedEtag() {
            return "\"" + etag + "\"";
        }
    }

    public SyncStatusView status(AuthPrincipal principal, UUID environmentId);

    public PullOutcome pull(AuthPrincipal principal, Actor actor, UUID environmentId, String ifNoneMatch);

    public SyncPlanView plan(AuthPrincipal principal, UUID environmentId, SyncPlanRequest request);

    public SyncApplyView apply(AuthPrincipal principal, Actor actor, UUID environmentId, SyncApplyRequest request);

    public CliProjectsView cliProjects(AuthPrincipal principal);

    public CliMeView cliMe(AuthPrincipal principal);

    public CompareView cliCompare(AuthPrincipal principal, UUID projectId, UUID baseEnvironmentId, UUID targetEnvironmentId);
}
