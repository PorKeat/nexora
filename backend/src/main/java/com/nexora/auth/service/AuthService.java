package com.nexora.auth.service;

import com.nexora.auth.dto.AuthDtos.ChangePasswordRequest;
import com.nexora.auth.dto.AuthDtos.CliLoginRequest;
import com.nexora.auth.dto.AuthDtos.CliLoginResponse;
import com.nexora.auth.dto.AuthDtos.ForgotPasswordResponse;
import com.nexora.auth.dto.AuthDtos.LoginRequest;
import com.nexora.auth.dto.AuthDtos.MeView;
import com.nexora.auth.dto.AuthDtos.MfaSetupResponse;
import com.nexora.auth.dto.AuthDtos.RegisterRequest;
import com.nexora.auth.dto.AuthDtos.SessionIssue;
import com.nexora.auth.dto.AuthDtos.SessionList;
import com.nexora.auth.dto.AuthDtos.UserView;
import com.nexora.auth.security.AuthPrincipal;

import java.util.List;
import java.util.UUID;

public interface AuthService {

    public SessionIssue register(RegisterRequest request);

    public SessionIssue login(LoginRequest request);

    public SessionIssue oauthLogin(String provider, String providerSubject, String email, String name);

    public CliLoginResponse cliLogin(CliLoginRequest request);

    public void logout(AuthPrincipal principal);

    public void cliLogout(AuthPrincipal principal);

    public MeView me(AuthPrincipal principal);

    public SessionList sessions(AuthPrincipal principal);

    public void revokeSession(AuthPrincipal principal, UUID sessionId);

    public int revokeOtherSessions(AuthPrincipal principal);

    public UserView updateProfile(AuthPrincipal principal, String name);

    public void changePassword(AuthPrincipal principal, ChangePasswordRequest request);

    public ForgotPasswordResponse forgotPassword(String rawEmail);

    public void resetPassword(String rawToken, String newPassword);

    public MfaSetupResponse mfaSetup(AuthPrincipal principal);

    public List<String> mfaConfirm(AuthPrincipal principal, String code);

    public void mfaDisable(AuthPrincipal principal, String password, String code);
}
