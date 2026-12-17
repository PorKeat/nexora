package com.nexora.secrets.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.secrets.dto.SecurityDtos.ConnectVaultRequest;
import com.nexora.secrets.dto.SecurityDtos.DekRotationResult;
import com.nexora.secrets.dto.SecurityDtos.KekRewrapResult;
import com.nexora.secrets.dto.SecurityDtos.SecurityOverview;

import java.util.UUID;

public interface SecurityAdminService {

    public SecurityOverview overview(AuthPrincipal principal, UUID organizationId);

    /**
     * Validates and saves a Vault Transit connection entered from the Security UI,
     * switches the runtime KEK provider, and audits the change. Deployment-managed
     * providers ({@code local}/{@code vault} env) are read-only.
     */
    public SecurityOverview connectVault(AuthPrincipal principal, Actor actor, UUID organizationId, ConnectVaultRequest request);

    /**
     * Rotates the organization's active DEK and re-encrypts every secret ciphertext (live, historical snapshots,
     * webhook signing secrets) in one transaction. Old DEK rows remain as RETIRED keys for auditability.
     */
    public DekRotationResult rotateDek(AuthPrincipal principal, Actor actor, UUID organizationId);

    /**
     * Re-wraps every DEK of the organization under the currently active KEK. Data ciphertext is unchanged.
     * Used after adding a new KEK id to the keyring and switching NEXORA_ACTIVE_MASTER_KEY_ID.
     */
    public KekRewrapResult rewrapDeks(AuthPrincipal principal, Actor actor, UUID organizationId);
}
