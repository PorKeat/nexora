package com.nexora.organization.controller;

import com.nexora.organization.service.OrganizationService;

import com.nexora.auth.dto.AuthDtos.OrgMembershipView;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta;
import com.nexora.dashboard.dto.DashboardDtos.DashboardResponse;
import com.nexora.dashboard.service.DashboardService;
import com.nexora.environments.dto.EnvironmentDtos.AccessOverview;
import com.nexora.environments.service.EnvironmentService;
import com.nexora.organization.dto.OrganizationDtos.CreateOrganizationRequest;
import com.nexora.organization.dto.OrganizationDtos.InvitationCreatedView;
import com.nexora.organization.dto.OrganizationDtos.InvitationList;
import com.nexora.organization.dto.OrganizationDtos.InvitationPublicView;
import com.nexora.organization.dto.OrganizationDtos.InviteRequest;
import com.nexora.organization.dto.OrganizationDtos.OrgMemberList;
import com.nexora.organization.dto.OrganizationDtos.OrgMemberView;
import com.nexora.organization.dto.OrganizationDtos.OrganizationDetail;
import com.nexora.organization.dto.OrganizationDtos.OrganizationList;
import com.nexora.organization.dto.OrganizationDtos.UpdateMemberRoleRequest;
import com.nexora.organization.dto.OrganizationDtos.UpdateOrganizationRequest;
import com.nexora.secrets.service.SecurityAdminService;
import com.nexora.secrets.dto.SecurityDtos.ConnectVaultRequest;
import com.nexora.secrets.dto.SecurityDtos.DekRotationResult;
import com.nexora.secrets.dto.SecurityDtos.KekRewrapResult;
import com.nexora.secrets.dto.SecurityDtos.SecurityOverview;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class OrganizationController {

    private final OrganizationService organizationService;
    private final EnvironmentService environmentService;
    private final DashboardService dashboardService;
    private final SecurityAdminService securityAdminService;

    public OrganizationController(OrganizationService organizationService,
                                  EnvironmentService environmentService,
                                  DashboardService dashboardService,
                                  SecurityAdminService securityAdminService) {
        this.organizationService = organizationService;
        this.environmentService = environmentService;
        this.dashboardService = dashboardService;
        this.securityAdminService = securityAdminService;
    }

    @GetMapping("/organizations")
    public OrganizationList list(@AuthenticationPrincipal AuthPrincipal principal) {
        return organizationService.listOrganizations(principal);
    }

    @PostMapping("/organizations")
    public ResponseEntity<OrganizationDetail> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                     @Valid @RequestBody CreateOrganizationRequest request) {
        OrganizationDetail detail = organizationService.createOrganization(principal, RequestMeta.actor(principal), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(detail);
    }

    @GetMapping("/organizations/{organizationId}")
    public OrganizationDetail get(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId) {
        return organizationService.getOrganization(principal, organizationId);
    }

    @PatchMapping("/organizations/{organizationId}")
    public OrganizationDetail update(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId,
                                     @Valid @RequestBody UpdateOrganizationRequest request) {
        return organizationService.updateOrganization(principal, RequestMeta.actor(principal), organizationId, request);
    }

    @GetMapping("/organizations/{organizationId}/members")
    public OrgMemberList members(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId) {
        return organizationService.listMembers(principal, organizationId);
    }

    @PatchMapping("/organizations/{organizationId}/members/{userId}")
    public OrgMemberView updateMember(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId,
                                      @PathVariable UUID userId, @Valid @RequestBody UpdateMemberRoleRequest request) {
        return organizationService.updateMemberRole(principal, RequestMeta.actor(principal), organizationId, userId, request);
    }

    @DeleteMapping("/organizations/{organizationId}/members/{userId}")
    public ResponseEntity<Void> removeMember(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId,
                                             @PathVariable UUID userId) {
        organizationService.removeMember(principal, RequestMeta.actor(principal), organizationId, userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/organizations/{organizationId}/invitations")
    public InvitationList invitations(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId) {
        return organizationService.listInvitations(principal, organizationId);
    }

    @PostMapping("/organizations/{organizationId}/invitations")
    public ResponseEntity<InvitationCreatedView> invite(@AuthenticationPrincipal AuthPrincipal principal,
                                                        @PathVariable UUID organizationId,
                                                        @Valid @RequestBody InviteRequest request) {
        InvitationCreatedView created = organizationService.createInvitation(principal, RequestMeta.actor(principal), organizationId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @DeleteMapping("/organizations/{organizationId}/invitations/{invitationId}")
    public ResponseEntity<Void> cancelInvitation(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId,
                                                 @PathVariable UUID invitationId) {
        organizationService.cancelInvitation(principal, RequestMeta.actor(principal), organizationId, invitationId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/organizations/{organizationId}/dashboard")
    public DashboardResponse dashboard(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId) {
        return dashboardService.dashboard(principal, organizationId);
    }

    @GetMapping("/organizations/{organizationId}/access")
    public AccessOverview accessOverview(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId) {
        return environmentService.getAccessOverview(principal, organizationId);
    }

    @GetMapping("/organizations/{organizationId}/security")
    public SecurityOverview security(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId) {
        return securityAdminService.overview(principal, organizationId);
    }

    @PostMapping("/organizations/{organizationId}/security/rotate-dek")
    public DekRotationResult rotateDek(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId) {
        return securityAdminService.rotateDek(principal, RequestMeta.actor(principal), organizationId);
    }

    @PostMapping("/organizations/{organizationId}/security/rewrap-deks")
    public KekRewrapResult rewrapDeks(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId) {
        return securityAdminService.rewrapDeks(principal, RequestMeta.actor(principal), organizationId);
    }

    @PutMapping("/organizations/{organizationId}/security/key-provider/vault")
    public SecurityOverview connectVault(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable UUID organizationId,
                                         @Valid @RequestBody ConnectVaultRequest request) {
        return securityAdminService.connectVault(principal, RequestMeta.actor(principal), organizationId, request);
    }

    @GetMapping("/invitations/{token}")
    public InvitationPublicView publicInvitation(@PathVariable String token) {
        return organizationService.getInvitation(token);
    }

    @PostMapping("/invitations/{token}/accept")
    public OrgMembershipView acceptInvitation(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable String token) {
        return organizationService.acceptInvitation(principal, RequestMeta.actor(principal), token);
    }
}
