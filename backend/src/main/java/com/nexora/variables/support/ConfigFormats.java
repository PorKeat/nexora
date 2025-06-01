package com.nexora.variables.support;

import com.nexora.common.web.ApiException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class ConfigFormats {

    public enum Format {
        ENV, JSON, YAML
    }

    public record Entry(String key, String value, boolean secret, String description) {
    }

    public record ExportFile(String filename, String contentType, String content) {
    }

    private final ObjectMapper objectMapper;

    public ConfigFormats(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public static Format parseFormat(String raw, Format fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Format.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw ApiException.unprocessable("INVALID_FORMAT", "Format must be env, json, or yaml");
        }
    }

    public Map<String, String> parse(Format format, String content) {
        return switch (format) {
            case ENV -> parseEnv(content);
            case JSON -> parseJson(content);
            case YAML -> parseYaml(content);
        };
    }

    private Map<String, String> parseEnv(String content) {
        try {
            DotenvParser.Result result = DotenvParser.parse(content);
            if (!result.duplicateKeys().isEmpty()) {
                throw ApiException.unprocessable("DUPLICATE_VARIABLE",
                        "The file contains duplicate variable names: " + String.join(", ", result.duplicateKeys()),
                        Map.of("keys", result.duplicateKeys()));
            }
            return result.values();
        } catch (DotenvParser.ParseException e) {
            throw ApiException.unprocessable("ENV_PARSE_ERROR", "Malformed .env file: " + e.getMessage() + " at line " + e.getLine(),
                    Map.of("line", e.getLine()));
        }
    }

    private Map<String, String> parseJson(String content) {
        try {
            JsonNode root = objectMapper.readTree(content);
            if (root == null || !root.isObject()) {
                throw ApiException.unprocessable("INVALID_IMPORT", "JSON import must be a flat object of variable names to scalar values");
            }
            Map<String, String> values = new LinkedHashMap<>();
            Iterator<Map.Entry<String, JsonNode>> fields = root.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                JsonNode value = field.getValue();
                if (value.isObject() || value.isArray()) {
                    throw ApiException.unprocessable("INVALID_IMPORT", "Nested JSON values are not supported; use string, number, boolean, or null");
                }
                values.put(field.getKey(), value.isNull() ? "" : value.asText());
            }
            return values;
        } catch (JacksonException e) {
            throw ApiException.unprocessable("INVALID_IMPORT", "Invalid JSON content");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> parseYaml(String content) {
        try {
            Object loaded = new Yaml().load(content);
            if (loaded == null) {
                return new LinkedHashMap<>();
            }
            if (!(loaded instanceof Map<?, ?> map)) {
                throw ApiException.unprocessable("INVALID_IMPORT", "YAML import must be a flat mapping of variable names to scalar values");
            }
            Map<String, String> values = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() == null || entry.getValue() instanceof Map<?, ?> || entry.getValue() instanceof List<?>) {
                    throw ApiException.unprocessable("INVALID_IMPORT", "Nested YAML values are not supported");
                }
                values.put(String.valueOf(entry.getKey()), entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
            }
            return values;
        } catch (YAMLException e) {
            throw ApiException.unprocessable("INVALID_IMPORT", "Invalid YAML content");
        }
    }

    public ExportFile export(Format format, String environmentSlug, String environmentName, List<Entry> entries) {
        Map<String, String> map = new LinkedHashMap<>();
        for (Entry entry : entries) {
            map.put(entry.key(), entry.value());
        }
        String header = "# Nexora environment export: " + environmentName + "\n# Treat this file as sensitive.\n";
        return switch (format) {
            case ENV -> {
                StringBuilder sb = new StringBuilder(header);
                for (Entry entry : entries) {
                    if (entry.description() != null && !entry.description().isBlank() && !entry.secret()) {
                        sb.append("# ").append(entry.description().replace('\n', ' ')).append('\n');
                    }
                    sb.append(entry.key()).append('=').append(quoteEnvValue(entry.value())).append('\n');
                }
                yield new ExportFile("nexora-" + environmentSlug + ".env", "text/plain; charset=utf-8", sb.toString());
            }
            case JSON -> {
                try {
                    String json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(map) + "\n";
                    yield new ExportFile("nexora-" + environmentSlug + ".json", "application/json; charset=utf-8", json);
                } catch (JacksonException e) {
                    throw new IllegalStateException("Unable to serialize export", e);
                }
            }
            case YAML -> {
                DumperOptions options = new DumperOptions();
                options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
                options.setPrettyFlow(true);
                options.setIndicatorIndent(2);
                options.setIndentWithIndicator(true);
                String yaml = new Yaml(options).dump(map);
                yield new ExportFile("nexora-" + environmentSlug + ".yaml", "application/yaml; charset=utf-8", yaml);
            }
        };
    }

    public static String quoteEnvValue(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (value.matches("^[A-Za-z0-9_./:@+,%=-]+$")) {
            return value;
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
}
