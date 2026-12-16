package com.nexora.auth.service;

import com.nexora.auth.dto.AuthDtos.SessionIssue;

public interface OAuthService {

    public OAuthProviders providers();

    public OAuthStart start(String provider, String nextPath);

    public OAuthResult complete(String provider, String code, String state, String stateCookie);

    public record OAuthProviders(boolean localEnabled, boolean google, boolean github) {
    }

    public record OAuthStart(String authorizationUrl, String stateCookie, int cookieMaxAgeSeconds) {
    }

    public record OAuthResult(SessionIssue session, String nextPath) {
    }
}
