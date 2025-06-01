package com.nexora.variables.support;

import com.nexora.variables.model.ValueType;

import com.nexora.common.web.ApiException;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class VariableRules {

    private static final tools.jackson.databind.ObjectMapper JSON_MAPPER = new tools.jackson.databind.ObjectMapper();
    public static final Pattern KEY_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,127}$");
    public static final int MAX_DESCRIPTION = 500;
    public static final int MAX_TAGS = 10;
    public static final int MAX_TAG_LENGTH = 32;

    private VariableRules() {
    }

    public static String validateKey(String key) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw ApiException.unprocessable("INVALID_VARIABLE_KEY",
                    "Variable keys must start with a letter or underscore and contain only letters, digits, and underscores (max 128)");
        }
        return key;
    }

    public static void validateValueSize(String value, int maxBytes) {
        if (value == null) {
            throw ApiException.unprocessable("INVALID_VALUE", "Value is required");
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw ApiException.unprocessable("VALUE_TOO_LARGE", "Variable value exceeds the configured size limit");
        }
    }

    public static void validateFormat(ValueType type, String value) {
        if (type == null) {
            return;
        }
        boolean valid;
        switch (type) {
            case NUMBER -> {
                try {
                    new BigDecimal(value.trim());
                    valid = !value.trim().isEmpty();
                } catch (NumberFormatException e) {
                    valid = false;
                }
            }
            case BOOLEAN -> valid = "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value);
            case JSON -> {
                try {
                    valid = JSON_MAPPER.readTree(value) != null;
                } catch (Exception e) {
                    valid = false;
                }
            }
            case URL -> {
                try {
                    URI uri = URI.create(value.trim());
                    valid = uri.getScheme() != null && (uri.getScheme().equalsIgnoreCase("http") || uri.getScheme().equalsIgnoreCase("https"))
                            && uri.getHost() != null;
                } catch (IllegalArgumentException e) {
                    valid = false;
                }
            }
            default -> valid = true;
        }
        if (!valid) {
            throw ApiException.unprocessable("INVALID_VALUE_FORMAT", "Value does not match the selected " + type + " format");
        }
    }

    public static String validateDescription(String description) {
        if (description == null) {
            return "";
        }
        if (description.length() > MAX_DESCRIPTION) {
            throw ApiException.unprocessable("DESCRIPTION_TOO_LONG", "Description must be at most " + MAX_DESCRIPTION + " characters");
        }
        return description;
    }

    public static List<String> normalizeTags(List<String> tags) {
        if (tags == null) {
            return new ArrayList<>();
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String tag : tags) {
            if (tag == null) {
                continue;
            }
            String trimmed = tag.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (trimmed.length() > MAX_TAG_LENGTH) {
                throw ApiException.unprocessable("TAG_TOO_LONG", "Tags must be at most " + MAX_TAG_LENGTH + " characters");
            }
            unique.add(trimmed);
        }
        if (unique.size() > MAX_TAGS) {
            throw ApiException.unprocessable("TOO_MANY_TAGS", "A variable may have at most " + MAX_TAGS + " tags");
        }
        return new ArrayList<>(unique);
    }

    public static ValueType parseValueType(String raw, ValueType fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return ValueType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw ApiException.unprocessable("INVALID_VALUE_TYPE", "Value type must be STRING, NUMBER, BOOLEAN, JSON, or URL");
        }
    }

    public static void validateAll(Map<String, String> values, int maxBytes, int maxCount) {
        if (values.size() > maxCount) {
            throw ApiException.unprocessable("TOO_MANY_VARIABLES", "Environment exceeds the maximum of " + maxCount + " variables");
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            validateKey(entry.getKey());
            validateValueSize(entry.getValue(), maxBytes);
        }
    }
}
