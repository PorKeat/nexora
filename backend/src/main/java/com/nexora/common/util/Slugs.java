package com.nexora.common.util;

import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Predicate;

public final class Slugs {

    private Slugs() {
    }

    public static String slugify(String input, String fallback) {
        if (input == null) {
            return fallback;
        }
        String normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+)|(-+$)", "");
        if (normalized.length() > 70) {
            normalized = normalized.substring(0, 70).replaceAll("-+$", "");
        }
        return normalized.isEmpty() ? fallback : normalized;
    }

    public static String uniqueSlug(String input, String fallback, Predicate<String> exists) {
        String base = slugify(input, fallback);
        if (!exists.test(base)) {
            return base;
        }
        for (int i = 2; i < 10_000; i++) {
            String candidate = base + "-" + i;
            if (!exists.test(candidate)) {
                return candidate;
            }
        }
        return base + "-" + Hashes.randomToken(4).toLowerCase(Locale.ROOT);
    }
}
