package com.nexora.variables.support;

import com.nexora.variables.model.ValueType;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DotenvParserTest {

    @Test
    void parsesStandardDotenvSyntax() {
        String content = """
                # comment line
                DATABASE_HOST=postgres.internal
                DATABASE_PORT=5432 # inline comment
                export EXPORTED=value
                SINGLE='literal \\n $HOME # not a comment'
                DOUBLE="line1\\nline2\\t\\"quoted\\" \\u0041"
                EMPTY=
                WITH_SPACES=hello world
                MULTILINE="first
                second"
                SINGLE_MULTI='first
                second'
                URL=https://example.com/path#fragment
                """;
        DotenvParser.Result result = DotenvParser.parse(content);
        Map<String, String> values = result.values();
        assertTrue(result.duplicateKeys().isEmpty());
        assertEquals("postgres.internal", values.get("DATABASE_HOST"));
        assertEquals("5432", values.get("DATABASE_PORT"));
        assertEquals("value", values.get("EXPORTED"));
        assertEquals("literal \\n $HOME # not a comment", values.get("SINGLE"));
        assertEquals("line1\nline2\t\"quoted\" A", values.get("DOUBLE"));
        assertEquals("", values.get("EMPTY"));
        assertEquals("hello world", values.get("WITH_SPACES"));
        assertEquals("first\nsecond", values.get("MULTILINE"));
        assertEquals("first\nsecond", values.get("SINGLE_MULTI"));
        assertEquals("https://example.com/path#fragment", values.get("URL"));
    }

    @Test
    void detectsDuplicateKeys() {
        DotenvParser.Result result = DotenvParser.parse("A=1\nB=2\nA=3\n");
        assertEquals(List.of("A"), result.duplicateKeys());
        assertEquals("1", result.values().get("A"));
    }

    @Test
    void rejectsMalformedInputWithLineNumberOnly() {
        DotenvParser.ParseException missingEquals = assertThrows(DotenvParser.ParseException.class,
                () -> DotenvParser.parse("GOOD=1\nBROKEN\n"));
        assertEquals(2, missingEquals.getLine());

        DotenvParser.ParseException unterminated = assertThrows(DotenvParser.ParseException.class,
                () -> DotenvParser.parse("A=\"secret-value-without-end\n"));
        assertEquals(1, unterminated.getLine());
        assertTrue(!unterminated.getMessage().contains("secret-value-without-end"));
    }

    @Test
    void handlesCrlfAndBom() {
        DotenvParser.Result result = DotenvParser.parse("\uFEFFA=1\r\nB=\"x\\r\\ny\"\r\n");
        assertEquals("1", result.values().get("A"));
        assertEquals("x\r\ny", result.values().get("B"));
    }

    @Test
    void validatesKeysAndValueFormats() {
        assertThrows(RuntimeException.class, () -> VariableRules.validateKey("1BAD"));
        assertThrows(RuntimeException.class, () -> VariableRules.validateKey("BAD-KEY"));
        assertThrows(RuntimeException.class, () -> VariableRules.validateKey("BAD KEY"));
        assertEquals("GOOD_KEY_1", VariableRules.validateKey("GOOD_KEY_1"));
        VariableRules.validateFormat(ValueType.NUMBER, "12.5");
        assertThrows(RuntimeException.class, () -> VariableRules.validateFormat(ValueType.NUMBER, "abc"));
        VariableRules.validateFormat(ValueType.BOOLEAN, "TRUE");
        assertThrows(RuntimeException.class, () -> VariableRules.validateFormat(ValueType.BOOLEAN, "yes"));
        VariableRules.validateFormat(ValueType.JSON, "{\"a\":1}");
        assertThrows(RuntimeException.class, () -> VariableRules.validateFormat(ValueType.JSON, "{oops"));
        VariableRules.validateFormat(ValueType.URL, "https://example.com");
        assertThrows(RuntimeException.class, () -> VariableRules.validateFormat(ValueType.URL, "ftp://example.com"));
    }

    @Test
    void formatterRoundTripsSpecialCharacters() {
        Map<String, String> original = new LinkedHashMap<>();
        original.put("SIMPLE", "abc_123/.-:@+,%=");
        original.put("EMPTY", "");
        original.put("SPACES", "hello world");
        original.put("QUOTES", "he said \"hi\"");
        original.put("NEWLINES", "line1\nline2");
        original.put("BACKSLASH", "c:\\temp\\file");
        original.put("HASH", "value # not a comment");
        StringBuilder env = new StringBuilder();
        original.forEach((k, v) -> env.append(k).append('=').append(ConfigFormats.quoteEnvValue(v)).append('\n'));
        DotenvParser.Result parsed = DotenvParser.parse(env.toString());
        assertTrue(parsed.duplicateKeys().isEmpty(), "duplicates");
        assertEquals(original, parsed.values());
    }
}
