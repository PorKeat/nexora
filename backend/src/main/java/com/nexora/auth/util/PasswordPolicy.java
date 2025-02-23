package com.nexora.auth.util;

import com.nexora.common.web.ApiException;

public final class PasswordPolicy {

    private PasswordPolicy() {
    }

    public static void validateOrThrow(String password) {
        if (password == null || password.length() < 12 || password.length() > 128) {
            throw ApiException.unprocessable("WEAK_PASSWORD", "Password must be between 12 and 128 characters");
        }
        int classes = 0;
        if (password.chars().anyMatch(Character::isUpperCase)) {
            classes++;
        }
        if (password.chars().anyMatch(Character::isLowerCase)) {
            classes++;
        }
        if (password.chars().anyMatch(Character::isDigit)) {
            classes++;
        }
        if (password.chars().anyMatch(c -> !Character.isLetterOrDigit(c))) {
            classes++;
        }
        if (classes < 3) {
            throw ApiException.unprocessable("WEAK_PASSWORD",
                    "Password must include at least three of: uppercase letters, lowercase letters, digits, symbols");
        }
    }
}
