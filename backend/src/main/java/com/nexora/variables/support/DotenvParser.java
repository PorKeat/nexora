package com.nexora.variables.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parser for standard .env content: comments, optional export prefix, unquoted values,
 * single-quoted literal values, double-quoted values with escapes, and multiline quoted values.
 */
public final class DotenvParser {

    private DotenvParser() {
    }

    public record Result(Map<String, String> values, List<String> duplicateKeys) {
    }

    public static class ParseException extends RuntimeException {
        private final int line;

        public ParseException(String message, int line) {
            super(message);
            this.line = line;
        }

        public int getLine() {
            return line;
        }
    }

    public static Result parse(String content) {
        Map<String, String> values = new LinkedHashMap<>();
        List<String> duplicates = new ArrayList<>();
        String text = normalize(content);
        int i = 0;
        int line = 1;
        int length = text.length();
        while (i < length) {
            // skip leading blank space
            while (i < length && (text.charAt(i) == ' ' || text.charAt(i) == '\t' || text.charAt(i) == '\n')) {
                if (text.charAt(i) == '\n') {
                    line++;
                }
                i++;
            }
            if (i >= length) {
                break;
            }
            if (text.charAt(i) == '#') {
                while (i < length && text.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            int keyLine = line;
            int keyStart = i;
            while (i < length) {
                char c = text.charAt(i);
                if (c == '=' || c == '\n') {
                    break;
                }
                i++;
            }
            if (i >= length || text.charAt(i) != '=') {
                throw new ParseException("Expected '=' after variable name", keyLine);
            }
            String key = text.substring(keyStart, i).trim();
            if (key.startsWith("export") && (key.length() == 6 || Character.isWhitespace(key.charAt(6)))) {
                key = key.substring(6).trim();
            }
            if (key.isEmpty() || key.chars().anyMatch(Character::isWhitespace)) {
                throw new ParseException("Invalid variable name", keyLine);
            }
            i++; // skip '='
            while (i < length && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
                i++;
            }
            if (i >= length || text.charAt(i) == '\n') {
                if (i < length) {
                    i++;
                    line++;
                }
                put(values, duplicates, key, "");
                continue;
            }
            char first = text.charAt(i);
            String value;
            if (first == '"') {
                i++;
                StringBuilder sb = new StringBuilder();
                boolean closed = false;
                while (i < length) {
                    char c = text.charAt(i);
                    if (c == '\\') {
                        if (i + 1 >= length) {
                            throw new ParseException("Unterminated escape sequence in quoted value", line);
                        }
                        char next = text.charAt(i + 1);
                        switch (next) {
                            case 'n' -> sb.append('\n');
                            case 'r' -> sb.append('\r');
                            case 't' -> sb.append('\t');
                            case '\\' -> sb.append('\\');
                            case '"' -> sb.append('"');
                            case '$' -> sb.append('$');
                            case '\'' -> sb.append('\'');
                            case 'u' -> {
                                if (i + 5 >= length) {
                                    throw new ParseException("Invalid unicode escape in quoted value", line);
                                }
                                String hex = text.substring(i + 2, i + 6);
                                try {
                                    sb.append((char) Integer.parseInt(hex, 16));
                                } catch (NumberFormatException e) {
                                    throw new ParseException("Invalid unicode escape in quoted value", line);
                                }
                                i += 4;
                            }
                            case '\n' -> {
                                line++;
                                // escaped newline is a line continuation
                            }
                            default -> {
                                sb.append('\\').append(next);
                            }
                        }
                        i += 2;
                        continue;
                    }
                    if (c == '"') {
                        closed = true;
                        i++;
                        break;
                    }
                    if (c == '\n') {
                        line++;
                    }
                    sb.append(c);
                    i++;
                }
                if (!closed) {
                    throw new ParseException("Unterminated double-quoted value", keyLine);
                }
                value = sb.toString();
                i = consumeTrailing(keyLine, text, i);
            } else if (first == '\'') {
                i++;
                StringBuilder sb = new StringBuilder();
                boolean closed = false;
                while (i < length) {
                    char c = text.charAt(i);
                    if (c == '\'') {
                        closed = true;
                        i++;
                        break;
                    }
                    if (c == '\n') {
                        line++;
                    }
                    sb.append(c);
                    i++;
                }
                if (!closed) {
                    throw new ParseException("Unterminated single-quoted value", keyLine);
                }
                value = sb.toString();
                i = consumeTrailing(keyLine, text, i);
            } else if (first == '#') {
                while (i < length && text.charAt(i) != '\n') {
                    i++;
                }
                if (i < length) {
                    i++;
                    line++;
                }
                value = "";
            } else {
                int valueStart = i;
                while (i < length && text.charAt(i) != '\n') {
                    i++;
                }
                String raw = text.substring(valueStart, i);
                int commentAt = -1;
                for (int j = 0; j < raw.length(); j++) {
                    if (raw.charAt(j) == '#' && j > 0 && (raw.charAt(j - 1) == ' ' || raw.charAt(j - 1) == '\t')) {
                        commentAt = j;
                        break;
                    }
                }
                if (commentAt >= 0) {
                    raw = raw.substring(0, commentAt);
                }
                value = trimRight(raw.trim().isEmpty() ? "" : raw.replaceAll("[ \\t]+$", ""));
                if (i < length && text.charAt(i) == '\n') {
                    i++;
                    line++;
                }
            }
            put(values, duplicates, key, value);
        }
        return new Result(values, duplicates);
    }

    private static int consumeTrailing(int keyLine, String text, int index) {
        int i = index;
        int length = text.length();
        while (i < length && (text.charAt(i) == ' ' || text.charAt(i) == '\t' || text.charAt(i) == '\r')) {
            i++;
        }
        if (i < length && text.charAt(i) == '#') {
            while (i < length && text.charAt(i) != '\n') {
                i++;
            }
        }
        if (i < length && text.charAt(i) == '\n') {
            i++;
        } else if (i < length) {
            throw new ParseException("Unexpected characters after closing quote", keyLine);
        }
        return i;
    }

    private static void put(Map<String, String> values, List<String> duplicates, String key, String value) {
        if (values.containsKey(key)) {
            if (!duplicates.contains(key)) {
                duplicates.add(key);
            }
            return;
        }
        values.put(key, value);
    }

    private static String normalize(String content) {
        String text = content == null ? "" : content;
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String trimRight(String value) {
        int end = value.length();
        while (end > 0 && (value.charAt(end - 1) == ' ' || value.charAt(end - 1) == '\t')) {
            end--;
        }
        return value.substring(0, end);
    }
}
