package com.nexora.dashboard.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.dashboard.dto.DashboardDtos.DashboardResponse;

import java.util.UUID;

public interface DashboardService {

    public DashboardResponse dashboard(AuthPrincipal principal, UUID organizationId);
}
