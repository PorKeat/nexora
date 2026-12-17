package com.nexora.variables.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.variables.dto.VariableDtos.AddVariableRequest;
import com.nexora.variables.dto.VariableDtos.CopyResult;
import com.nexora.variables.dto.VariableDtos.CopyVariablesRequest;
import com.nexora.variables.dto.VariableDtos.ImportResult;
import com.nexora.variables.dto.VariableDtos.ImportVariablesRequest;
import com.nexora.variables.dto.VariableDtos.RollbackResult;
import com.nexora.variables.dto.VariableDtos.RotateVariableRequest;
import com.nexora.variables.dto.VariableDtos.UpdateVariableRequest;
import com.nexora.variables.dto.VariableDtos.VariableView;
import com.nexora.variables.model.ValueType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface VariableCommandService {

    public record SyncUpsert(String key, String value, Boolean isSecret, ValueType valueType) {
    }

    public record SyncApplyOutcome(long version, String etag, int added, int updated, int deleted, int unchanged,
                                   boolean changed, Map<String, Object> summary) {
    }

    public VariableView addVariable(AuthPrincipal principal, Actor actor, UUID environmentId, AddVariableRequest request);

    public VariableView updateVariable(AuthPrincipal principal, Actor actor, UUID environmentId, UUID variableId,
                                       UpdateVariableRequest request);

    public void deleteVariable(AuthPrincipal principal, Actor actor, UUID environmentId, UUID variableId, Long baseVersion);

    public VariableView rotateSecret(AuthPrincipal principal, Actor actor, UUID environmentId, UUID variableId,
                                     RotateVariableRequest request);

    public ImportResult importVariables(AuthPrincipal principal, Actor actor, UUID environmentId, ImportVariablesRequest request);

    public CopyResult copyVariables(AuthPrincipal principal, Actor actor, UUID sourceEnvironmentId, CopyVariablesRequest request);

    public RollbackResult rollback(AuthPrincipal principal, Actor actor, UUID environmentId, long targetVersionNumber, String requestedMessage, Long baseVersion);

    public SyncApplyOutcome applySyncChanges(AuthPrincipal principal, Actor actor, UUID environmentId, long baseVersion,
                                            String requestedMessage, List<SyncUpsert> upserts, List<String> deletes);
}
