package com.nexora.environments.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.dto.EnvironmentDtos.AccessOverview;
import com.nexora.environments.dto.EnvironmentDtos.CompareView;
import com.nexora.environments.dto.EnvironmentDtos.CreateEnvironmentRequest;
import com.nexora.environments.dto.EnvironmentDtos.EnvironmentAccessView;
import com.nexora.environments.dto.EnvironmentDtos.EnvironmentDetail;
import com.nexora.environments.dto.EnvironmentDtos.SetEnvironmentAccessRequest;
import com.nexora.environments.dto.EnvironmentDtos.UpdateEnvironmentRequest;

import java.util.UUID;

public interface EnvironmentService {

    public EnvironmentDetail createEnvironment(AuthPrincipal principal, Actor actor, UUID projectId, CreateEnvironmentRequest request);

    public EnvironmentDetail getEnvironment(AuthPrincipal principal, UUID environmentId);

    public EnvironmentDetail updateEnvironment(AuthPrincipal principal, Actor actor, UUID environmentId, UpdateEnvironmentRequest request);

    public void deleteEnvironment(AuthPrincipal principal, Actor actor, UUID environmentId);

    public EnvironmentAccessView getEnvironmentAccess(AuthPrincipal principal, UUID environmentId);

    public EnvironmentAccessView setEnvironmentAccess(AuthPrincipal principal, Actor actor, UUID environmentId, UUID userId,
                                                       SetEnvironmentAccessRequest request);

    public EnvironmentAccessView removeEnvironmentAccess(AuthPrincipal principal, Actor actor, UUID environmentId, UUID userId);

    public CompareView compare(AuthPrincipal principal, UUID projectId, UUID baseEnvironmentId, UUID targetEnvironmentId);

    public AccessOverview getAccessOverview(AuthPrincipal principal, UUID organizationId);
}
