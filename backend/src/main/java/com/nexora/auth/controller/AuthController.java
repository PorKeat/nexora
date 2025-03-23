package com.nexora.auth.controller;

import com.nexora.auth.service.AuthService;

import com.nexora.auth.dto.AuthDtos.ChangePasswordRequest;
import com.nexora.auth.dto.AuthDtos.CliLoginRequest;
import com.nexora.auth.dto.AuthDtos.CliLoginResponse;
import com.nexora.auth.dto.AuthDtos.ForgotPasswordRequest;
import com.nexora.auth.dto.AuthDtos.ForgotPasswordResponse;
import com.nexora.auth.dto.AuthDtos.LoginRequest;
import com.nexora.auth.dto.AuthDtos.MeView;
import com.nexora.auth.dto.AuthDtos.MfaConfirmRequest;
import com.nexora.auth.dto.AuthDtos.MfaConfirmResponse;
import com.nexora.auth.dto.AuthDtos.MfaDisableRequest;
import com.nexora.auth.dto.AuthDtos.MfaSetupResponse;
import com.nexora.auth.dto.AuthDtos.RegisterRequest;
import com.nexora.auth.dto.AuthDtos.ResetPasswordRequest;
import com.nexora.auth.dto.AuthDtos.SessionIssue;
import com.nexora.auth.dto.AuthDtos.SessionList;
import com.nexora.auth.dto.AuthDtos.UpdateProfileRequest;
import com.nexora.auth.dto.AuthDtos.UserView;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.config.AppProperties;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final AppProperties properties;
    private final Clock clock;

    public AuthController(AuthService authService, AppProperties properties, Clock clock) {
        this.authService = authService;
        this.properties = properties;
        this.clock = clock;
    }

    @PostMapping("/register")
    public ResponseEntity<MeView> register(@Valid @RequestBody RegisterRequest request, HttpServletResponse response) {
        SessionIssue issue = authService.register(request);
        setAuthCookies(response, issue);
        return ResponseEntity.status(HttpStatus.CREATED).body(issue.me());
    }

    @PostMapping("/login")
    public MeView login(@Valid @RequestBody LoginRequest request, HttpServletResponse response) {
        SessionIssue issue = authService.login(request);
        setAuthCookies(response, issue);
        return issue.me();
    }

    @PostMapping("/cli/login")
    public CliLoginResponse cliLogin(@Valid @RequestBody CliLoginRequest request) {
        return authService.cliLogin(request);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AuthPrincipal principal, HttpServletResponse response) {
        authService.logout(principal);
        clearAuthCookies(response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/cli/logout")
    public ResponseEntity<Void> cliLogout(@AuthenticationPrincipal AuthPrincipal principal) {
        authService.cliLogout(principal);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public MeView me(@AuthenticationPrincipal AuthPrincipal principal) {
        return authService.me(principal);
    }

    @GetMapping("/sessions")
    public SessionList sessions(@AuthenticationPrincipal AuthPrincipal principal) {
        return authService.sessions(principal);
    }

    @DeleteMapping("/sessions/{sessionId}")
    public ResponseEntity<Void> revokeSession(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable UUID sessionId, HttpServletResponse response) {
        authService.revokeSession(principal, sessionId);
        if (sessionId.equals(principal.sessionId())) {
            clearAuthCookies(response);
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sessions/revoke-others")
    public Map<String, Object> revokeOtherSessions(@AuthenticationPrincipal AuthPrincipal principal) {
        int count = authService.revokeOtherSessions(principal);
        return Map.of("revoked", count);
    }

    @PatchMapping("/profile")
    public UserView updateProfile(@AuthenticationPrincipal AuthPrincipal principal,
                                  @Valid @RequestBody UpdateProfileRequest request) {
        return authService.updateProfile(principal, request.name());
    }

    @PostMapping("/password")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal AuthPrincipal principal,
                                               @Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(principal, request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<ForgotPasswordResponse> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        return ResponseEntity.accepted().body(authService.forgotPassword(request.email()));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request.token(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/mfa/setup")
    public MfaSetupResponse mfaSetup(@AuthenticationPrincipal AuthPrincipal principal) {
        return authService.mfaSetup(principal);
    }

    @PostMapping("/mfa/confirm")
    public MfaConfirmResponse mfaConfirm(@AuthenticationPrincipal AuthPrincipal principal,
                                         @Valid @RequestBody MfaConfirmRequest request) {
        return new MfaConfirmResponse(authService.mfaConfirm(principal, request.code()));
    }

    @PostMapping("/mfa/disable")
    public ResponseEntity<Void> mfaDisable(@AuthenticationPrincipal AuthPrincipal principal,
                                           @Valid @RequestBody MfaDisableRequest request) {
        authService.mfaDisable(principal, request.password(), request.code());
        return ResponseEntity.noContent().build();
    }

    private void setAuthCookies(HttpServletResponse response, SessionIssue issue) {
        long maxAge = Math.max(1, Duration.between(clock.instant(), issue.expiresAt()).getSeconds());
        boolean secure = properties.getCookies().isSecure();
        ResponseCookie sessionCookie = ResponseCookie.from(properties.getCookies().getSessionName(), issue.sessionToken())
                .httpOnly(true).secure(secure).sameSite("Strict").path("/").maxAge(maxAge).build();
        ResponseCookie csrfCookie = ResponseCookie.from(properties.getCookies().getCsrfName(), issue.csrfToken())
                .httpOnly(false).secure(secure).sameSite("Strict").path("/").maxAge(maxAge).build();
        response.addHeader(HttpHeaders.SET_COOKIE, sessionCookie.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, csrfCookie.toString());
    }

    private void clearAuthCookies(HttpServletResponse response) {
        boolean secure = properties.getCookies().isSecure();
        ResponseCookie sessionCookie = ResponseCookie.from(properties.getCookies().getSessionName(), "")
                .httpOnly(true).secure(secure).sameSite("Strict").path("/").maxAge(0).build();
        ResponseCookie csrfCookie = ResponseCookie.from(properties.getCookies().getCsrfName(), "")
                .httpOnly(false).secure(secure).sameSite("Strict").path("/").maxAge(0).build();
        response.addHeader(HttpHeaders.SET_COOKIE, sessionCookie.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, csrfCookie.toString());
    }
}
