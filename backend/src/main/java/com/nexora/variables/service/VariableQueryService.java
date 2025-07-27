package com.nexora.variables.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.variables.dto.VariableDtos.RevealView;
import com.nexora.variables.dto.VariableDtos.VariablePage;
import com.nexora.variables.support.ConfigFormats.ExportFile;
import com.nexora.versioning.dto.VersionDtos.VariableHistoryList;

import java.util.UUID;

public interface VariableQueryService {

    public VariablePage list(AuthPrincipal principal, UUID environmentId, String search, Boolean secret,
                             String type, String sort, String order, int page, int size);

    public RevealView reveal(AuthPrincipal principal, Actor actor, UUID environmentId, UUID variableId);

    public ExportFile export(AuthPrincipal principal, Actor actor, UUID environmentId, String rawFormat, boolean includeSecrets);

    public VariableHistoryList variableHistory(AuthPrincipal principal, UUID environmentId, UUID variableId);
}
