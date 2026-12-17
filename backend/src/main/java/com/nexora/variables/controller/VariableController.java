package com.nexora.variables.controller;

import com.nexora.variables.dto.VariableDtos;
import com.nexora.variables.support.ConfigFormats;
import com.nexora.variables.service.VariableCommandService;
import com.nexora.variables.service.VariableQueryService;
import com.nexora.versioning.service.VersionQueryService;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta;
import com.nexora.variables.dto.VariableDtos.AddVariableRequest;
import com.nexora.variables.dto.VariableDtos.ImportResult;
import com.nexora.variables.dto.VariableDtos.ImportVariablesRequest;
import com.nexora.variables.dto.VariableDtos.RevealView;
import com.nexora.variables.dto.VariableDtos.RotateVariableRequest;
import com.nexora.variables.dto.VariableDtos.RollbackResult;
import com.nexora.variables.dto.VariableDtos.UpdateVariableRequest;
import com.nexora.variables.dto.VariableDtos.VariablePage;
import com.nexora.variables.dto.VariableDtos.VariableView;
import com.nexora.versioning.dto.VersionDtos.VariableHistoryList;
import com.nexora.versioning.dto.VersionDtos.VersionCompareView;
import com.nexora.versioning.dto.VersionDtos.VersionDetail;
import com.nexora.versioning.dto.VersionDtos.VersionPage;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/environments/{environmentId}")
public class VariableController {

    private final VariableQueryService queryService;
    private final VariableCommandService commandService;
    private final VersionQueryService versionQueryService;
    private final ConfigFormats configFormats;

    public VariableController(VariableQueryService queryService, VariableCommandService commandService,
                              VersionQueryService versionQueryService, ConfigFormats configFormats) {
        this.queryService = queryService;
        this.commandService = commandService;
        this.versionQueryService = versionQueryService;
        this.configFormats = configFormats;
    }

    @GetMapping("/variables")
    public VariablePage list(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                             @RequestParam(required = false) String search,
                             @RequestParam(required = false) Boolean secret,
                             @RequestParam(required = false) String type,
                             @RequestParam(required = false) String sort,
                             @RequestParam(required = false) String order,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "100") int size) {
        return queryService.list(principal, environmentId, search, secret, type, sort, order, page, size);
    }

    @PostMapping("/variables")
    public ResponseEntity<VariableView> add(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                             @Valid @RequestBody AddVariableRequest request) {
        VariableView view = commandService.addVariable(principal, RequestMeta.actor(principal), environmentId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(view);
    }

    @PatchMapping("/variables/{variableId}")
    public VariableView update(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                               @PathVariable UUID variableId, @Valid @RequestBody UpdateVariableRequest request) {
        return commandService.updateVariable(principal, RequestMeta.actor(principal), environmentId, variableId, request);
    }

    @DeleteMapping("/variables/{variableId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                       @PathVariable UUID variableId,
                                       @RequestParam(required = false) Long baseVersion) {
        commandService.deleteVariable(principal, RequestMeta.actor(principal), environmentId, variableId, baseVersion);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/variables/{variableId}/reveal")
    public RevealView reveal(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                             @PathVariable UUID variableId) {
        return queryService.reveal(principal, RequestMeta.actor(principal), environmentId, variableId);
    }

    @PostMapping("/variables/{variableId}/rotate")
    public VariableView rotate(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                               @PathVariable UUID variableId, @Valid @RequestBody RotateVariableRequest request) {
        return commandService.rotateSecret(principal, RequestMeta.actor(principal), environmentId, variableId, request);
    }

    @GetMapping("/variables/{variableId}/history")
    public VariableHistoryList history(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                       @PathVariable UUID variableId) {
        return queryService.variableHistory(principal, environmentId, variableId);
    }

    @PostMapping("/variables/import")
    public ImportResult importVariables(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                        @Valid @RequestBody ImportVariablesRequest request) {
        return commandService.importVariables(principal, RequestMeta.actor(principal), environmentId, request);
    }

    @GetMapping("/variables/export")
    public ResponseEntity<String> export(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                         @RequestParam(defaultValue = "env") String format,
                                         @RequestParam(defaultValue = "false") boolean includeSecrets) {
        ConfigFormats.ExportFile file = queryService.export(principal, RequestMeta.actor(principal), environmentId, format, includeSecrets);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename()).build().toString())
                .cacheControl(CacheControl.noStore())
                .body(file.content());
    }

    @GetMapping("/versions")
    public VersionPage versions(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return versionQueryService.list(principal, environmentId, page, size);
    }

    @GetMapping("/versions/compare")
    public VersionCompareView compareVersions(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                              @RequestParam long from, @RequestParam long to) {
        return versionQueryService.compare(principal, environmentId, from, to);
    }

    @GetMapping("/versions/{versionNumber}")
    public VersionDetail versionDetail(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                       @PathVariable long versionNumber) {
        return versionQueryService.detail(principal, environmentId, versionNumber);
    }

    @PostMapping("/versions/{versionNumber}/rollback")
    public RollbackResult rollback(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                   @PathVariable long versionNumber, @Valid @RequestBody(required = false) VariableDtos.RollbackRequest request) {
        String message = request == null ? null : request.message();
        Long baseVersion = request == null ? null : request.baseVersion();
        return commandService.rollback(principal, RequestMeta.actor(principal), environmentId, versionNumber, message, baseVersion);
    }
}
