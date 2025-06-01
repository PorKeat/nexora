package com.nexora.variables.support;

import java.util.Locale;
import java.util.regex.Pattern;

public final class SecretClassifier {

    private static final Pattern SENSITIVE = Pattern.compile(
            "(SECRET|PASSWORD|PASSWD|PRIVATE_KEY|API_KEY|APIKEY|ACCESS_KEY|CREDENTIAL|SIGNING_KEY|ENCRYPTION_KEY|MASTER_KEY|CLIENT_SECRET|DATABASE_URL|CONNECTION_STRING|DSN)");

    private SecretClassifier() {
    }

    /**
     * Conservative heuristic used only for new variables when the caller does not specify classification.
     */
    public static boolean isSensitiveName(String key) {
        if (key == null) {
            return false;
        }
        String upper = key.toUpperCase(Locale.ROOT);
        if (SENSITIVE.matcher(upper).find()) {
            return true;
        }
        if (upper.equals("TOKEN") || upper.endsWith("_TOKEN") || upper.endsWith("_PASS") || upper.endsWith("_PWD")) {
            return true;
        }
        return upper.endsWith("_KEY") && (upper.contains("PRIVATE") || upper.contains("SIGNING") || upper.contains("ENCRYPTION") || upper.contains("JWT"));
    }
}
