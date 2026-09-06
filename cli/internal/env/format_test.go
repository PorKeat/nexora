package env

import (
	"strings"
	"testing"
)

func TestFormatValueRoundTrip(t *testing.T) {
	values := []string{
		"",
		"simple",
		"abc_def-123.456/789:0@host+1,2%3=4",
		"with spaces",
		" leading",
		"trailing ",
		"hash#inside",
		"$HOME and ${VAR}",
		"single'quote",
		`double"quote`,
		`back\slash`,
		"line1\nline2",
		"tab\there",
		"cr\rhere",
		"carriage\r\nreturn",
		"unicode é 世界 😀",
		"control\x01char",
		"KEY=value=another",
		"#starts-with-hash",
		"`backtick`",
		"mixed \"quotes\" and 'single' \\ and \n newline",
	}
	for _, v := range values {
		formatted := FormatLine("K", v)
		doc, err := Parse([]byte(formatted + "\n"))
		if err != nil {
			t.Fatalf("Parse(%q from value %q): %v", formatted, v, err)
		}
		if got := doc.Values["K"]; got != v {
			t.Errorf("round-trip failed: value %q formatted %q parsed %q", v, formatted, got)
		}
	}
}

func TestFormatCanonicalOutput(t *testing.T) {
	cases := map[string]string{
		"":             "",
		"simple":       "simple",
		"a/b:c@d":      "a/b:c@d",
		"has space":    `"has space"`,
		"hash#tag":     `"hash#tag"`,
		"dollar$sign":  `"dollar$sign"`,
		"quote\"x":     `"quote\"x"`,
		`back\slash`:   `"back\\slash"`,
		"line1\nline2": `"line1\nline2"`,
		"tab\there":    `"tab\there"`,
		"cr\rhere":     `"cr\rhere"`,
		"unicode é":    `"unicode é"`,
		"x=y":          "x=y",
	}
	for v, want := range cases {
		if got := FormatValue(v); got != want {
			t.Errorf("FormatValue(%q) = %q, want %q", v, got, want)
		}
	}
}

func TestFormatFileSortedAndRoundTrip(t *testing.T) {
	values := map[string]string{
		"ZED":     "last",
		"ALPHA":   "first value",
		"BETA":    "line1\nline2",
		"MIDDLE":  "",
		"QUOTED":  `say "hi" \ bye`,
		"UNICODE": "café",
	}
	content := FormatFile([]string{"# header one", "# header two"}, values)
	lines := strings.Split(strings.TrimSuffix(string(content), "\n"), "\n")
	if len(lines) != 2+len(values) {
		t.Fatalf("unexpected line count %d:\n%s", len(lines), content)
	}
	if lines[0] != "# header one" || lines[1] != "# header two" {
		t.Errorf("headers wrong: %q %q", lines[0], lines[1])
	}
	// Sorted order: ALPHA, BETA, MIDDLE, QUOTED, UNICODE, ZED.
	wantOrder := []string{"ALPHA=", "BETA=", "MIDDLE=", "QUOTED=", "UNICODE=", "ZED="}
	for i, prefix := range wantOrder {
		if !strings.HasPrefix(lines[2+i], prefix) {
			t.Errorf("line %d = %q, want prefix %q", 2+i, lines[2+i], prefix)
		}
	}
	doc, err := Parse(content)
	if err != nil {
		t.Fatalf("Parse formatted file: %v\n%s", err, content)
	}
	if len(doc.Values) != len(values) {
		t.Fatalf("parsed %d values, want %d", len(doc.Values), len(values))
	}
	for k, v := range values {
		if doc.Values[k] != v {
			t.Errorf("key %s = %q, want %q", k, doc.Values[k], v)
		}
	}
}

func TestFormatFileSanitizesCommentNewlines(t *testing.T) {
	content := FormatFile([]string{"# Managed by Nexora — Evil\nINJECTED=1"}, map[string]string{"A": "1"})
	doc, err := Parse(content)
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if _, ok := doc.Values["INJECTED"]; ok {
		t.Errorf("comment newline injected a variable:\n%s", content)
	}
	if doc.Values["A"] != "1" {
		t.Errorf("A missing: %#v", doc.Values)
	}
	if strings.Contains(string(content), "\nINJECTED") {
		t.Errorf("raw newline survived in comment:\n%s", content)
	}
}
