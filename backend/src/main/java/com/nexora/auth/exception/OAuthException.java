package com.nexora.auth.exception;

import lombok.Getter;

@Getter
public class OAuthException extends RuntimeException {

    private final String errorCode;

    public OAuthException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
