package com.nexora.organization.service;

import com.nexora.auth.dto.AuthDtos.OrgMembershipView;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.organization.dto.OrganizationDtos.CreateOrganizationRequest;
import com.nexora.organization.dto.OrganizationDtos.InvitationCreatedView;
import com.nexora.organization.dto.OrganizationDtos.InvitationList;
import com.nexora.organization.dto.OrganizationDtos.InvitationPublicView;
import com.nexora.organization.dto.OrganizationDtos.InviteRequest;
import com.nexora.organization.dto.OrganizationDtos.OrganizationDetail;
import com.nexora.organization.dto.OrganizationDtos.OrganizationList;
import com.nexora.organization.dto.OrganizationDtos.OrgMemberList;
import com.nexora.organization.dto.OrganizationDtos.OrgMemberView;
import com.nexora.organization.dto.OrganizationDtos.UpdateMemberRoleRequest;
import com.nexora.organization.dto.OrganizationDtos.UpdateOrganizationRequest;

import java.util.UUID;

public interface OrganizationService {

    public OrganizationDetail createOrganization(AuthPrincipal principal, Actor actor, CreateOrganizationRequest request);

    public OrganizationList listOrganizations(AuthPrincipal principal);

    public OrganizationDetail getOrganization(AuthPrincipal principal, UUID organizationId);

    public OrganizationDetail updateOrganization(AuthPrincipal principal, Actor actor, UUID organizationId,
                                                 UpdateOrganizationRequest request);

    public OrgMemberList listMembers(AuthPrincipal principal, UUID organizationId);

    public OrgMemberView updateMemberRole(AuthPrincipal principal, Actor actor, UUID organizationId, UUID userId,
                                          UpdateMemberRoleRequest request);

    public void removeMember(AuthPrincipal principal, Actor actor, UUID organizationId, UUID userId);

    public InvitationCreatedView createInvitation(AuthPrincipal principal, Actor actor, UUID organizationId, InviteRequest request);

    public InvitationList listInvitations(AuthPrincipal principal, UUID organizationId);

    public void cancelInvitation(AuthPrincipal principal, Actor actor, UUID organizationId, UUID invitationId);

    public InvitationPublicView getInvitation(String rawToken);

    public OrgMembershipView acceptInvitation(AuthPrincipal principal, Actor actor, String rawToken);
}
