package com.nexora.tokens.controller;

import com.nexora.tokens.service.TokenService;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta;
import com.nexora.tokens.dto.TokenDtos.CreateTokenRequest;
import com.nexora.tokens.dto.TokenDtos.TokenCreatedView;
import com.nexora.tokens.dto.TokenDtos.TokenList;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tokens")
public class TokenController {

    private final TokenService tokenService;

    public TokenController(TokenService tokenService) {
        this.tokenService = tokenService;
    }

    @GetMapping
    public TokenList list(@AuthenticationPrincipal AuthPrincipal principal) {
        return tokenService.list(principal);
    }

    @PostMapping
    public ResponseEntity<TokenCreatedView> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @Valid @RequestBody CreateTokenRequest request) {
        TokenCreatedView created = tokenService.create(principal, RequestMeta.actor(principal), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @DeleteMapping("/{tokenId}")
    public ResponseEntity<Void> revoke(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID tokenId) {
        tokenService.revoke(principal, RequestMeta.actor(principal), tokenId);
        return ResponseEntity.noContent().build();
    }
}
