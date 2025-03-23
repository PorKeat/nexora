package com.nexora.auth.service;

/**
 * RFC 6238 TOTP (HMAC-SHA1, 30s step, 6 digits) using JCA primitives only.
 */
public interface TotpService {

    public String generateSecret();

    public String otpauthUri(String email, String secret);

    public boolean verify(String secret, String code);
}
