package com.nexora.tokens.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.tokens.dto.TokenDtos.CreateTokenRequest;
import com.nexora.tokens.dto.TokenDtos.TokenCreatedView;
import com.nexora.tokens.dto.TokenDtos.TokenList;

import java.util.UUID;

public interface TokenService {

    public TokenCreatedView create(AuthPrincipal principal, Actor actor, CreateTokenRequest request);

    public TokenList list(AuthPrincipal principal);

    public void revoke(AuthPrincipal principal, Actor actor, UUID tokenId);
}
