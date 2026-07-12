package env

import (
	"regexp"
	"sort"
	"strings"
)

// safeUnquoted matches values that can be written without quoting: non-empty
// strings made only of these characters. "=" is included because the parser
// splits on the first "=" only, so values containing "=" round-trip unquoted.
var safeUnquoted = regexp.MustCompile(`^[A-Za-z0-9_./:@+,%=-]+$`)

// FormatValue renders a value using canonical dotenv syntax:
//   - safe values are written unquoted (the empty value as "")
//   - everything else is double-quoted with escapes for backslash, double
//     quote, newline, carriage return and tab
//
// The result always parses back to the original value.
func FormatValue(value string) string {
	if value == "" {
		return ""
	}
	if safeUnquoted.MatchString(value) {
		return value
	}
	var b strings.Builder
	b.Grow(len(value) + 2)
	b.WriteByte('"')
	for i := 0; i < len(value); i++ {
		switch value[i] {
		case '\\':
			b.WriteString(`\\`)
		case '"':
			b.WriteString(`\"`)
		case '\n':
			b.WriteString(`\n`)
		case '\r':
			b.WriteString(`\r`)
		case '\t':
			b.WriteString(`\t`)
		default:
			b.WriteByte(value[i])
		}
	}
	b.WriteByte('"')
	return b.String()
}

// FormatLine renders "KEY=value" in canonical form.
func FormatLine(key, value string) string {
	return key + "=" + FormatValue(value)
}

// SortedKeys returns the keys of values in ascending order.
func SortedKeys(values map[string]string) []string {
	keys := make([]string, 0, len(values))
	for k := range values {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

// FormatFile renders an env file: comment lines (raw, must already start with
// "#" and contain no newlines) followed by sorted KEY=value lines. Every line
// ends with "\n". Parsing the output yields exactly values.
func FormatFile(comments []string, values map[string]string) []byte {
	var b strings.Builder
	for _, c := range comments {
		c = sanitizeComment(c)
		if !strings.HasPrefix(c, "#") {
			c = "# " + c
		}
		b.WriteString(c)
		b.WriteByte('\n')
	}
	for _, k := range SortedKeys(values) {
		b.WriteString(FormatLine(k, values[k]))
		b.WriteByte('\n')
	}
	return []byte(b.String())
}

// sanitizeComment replaces line breaks and tabs so a server-provided name can
// never inject additional lines or comments into a generated header.
func sanitizeComment(s string) string {
	s = strings.ReplaceAll(s, "\r", " ")
	s = strings.ReplaceAll(s, "\n", " ")
	s = strings.TrimRight(s, " ")
	return s
}
