package env

import (
	"strings"
	"testing"
)

func TestParseBasic(t *testing.T) {
	in := `
# comment line
   # indented comment

FOO=bar
EMPTY=
SPACED=hello world  
HASH=abc#notcomment
INLINE=abc # trailing comment
EXPORTED=ok
export EXPORT_KEY=exported value
export_ME=quoted-export-not-keyword
EQ=a=b=c
`
	doc, err := Parse([]byte(in))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	want := map[string]string{
		"FOO":        "bar",
		"EMPTY":      "",
		"SPACED":     "hello world",
		"HASH":       "abc#notcomment",
		"INLINE":     "abc",
		"EXPORTED":   "ok",
		"EXPORT_KEY": "exported value",
		"export_ME":  "quoted-export-not-keyword",
		"EQ":         "a=b=c",
	}
	if len(doc.Values) != len(want) {
		t.Fatalf("got %d values, want %d: %#v", len(doc.Values), len(want), doc.Values)
	}
	for k, v := range want {
		if got, ok := doc.Values[k]; !ok || got != v {
			t.Errorf("value[%q] = %q (ok=%v), want %q", k, got, ok, v)
		}
	}
	// Entries preserve file order.
	if len(doc.Entries) != len(want) {
		t.Fatalf("entries = %d, want %d", len(doc.Entries), len(want))
	}
	if doc.Entries[0].Key != "FOO" || doc.Entries[0].Line != 5 {
		t.Errorf("first entry = %+v, want FOO at line 5", doc.Entries[0])
	}
}

func TestParseQuotesAndEscapes(t *testing.T) {
	in := "SINGLE='literal \\n not escaped # not comment'\n" +
		"DOUBLE=\"line1\\nline2\\r\\t\\\\ \\\"quoted\\\" \\$HOME \\'single\\'\"\n" +
		"EMPTY_Q=\"\"\n" +
		"EMPTY_S=''\n" +
		"UNICODE=\"\\u00e9 \\u4e16\\u754c \\uD83D\\uDE00\"\n" +
		"TRAILING=\"value\" # comment after quote\n" +
		"EMPTY_COMMENT= # just a comment\n" +
		"HASH_VALUE=#starts-with-hash\n" +
		"QUOTED_HASH=\"a # b\"\n"
	doc, err := Parse([]byte(in))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	checks := map[string]string{
		"SINGLE":        `literal \n not escaped # not comment`,
		"DOUBLE":        "line1\nline2\r\t\\ \"quoted\" $HOME 'single'",
		"EMPTY_Q":       "",
		"EMPTY_S":       "",
		"UNICODE":       "é 世界 😀",
		"TRAILING":      "value",
		"EMPTY_COMMENT": "",
		"HASH_VALUE":    "#starts-with-hash",
		"QUOTED_HASH":   "a # b",
	}
	for k, want := range checks {
		if got := doc.Values[k]; got != want {
			t.Errorf("%s = %q, want %q", k, got, want)
		}
	}
}

func TestParseMultiline(t *testing.T) {
	in := "KEY=\"first\nsecond\nthird\"\nAFTER=ok\n" +
		"SINGLE='one\ntwo'\nAFTER2=yes\n" +
		"CONT=\"abc\\\ndef\"\nAFTER3=done\n"
	doc, err := Parse([]byte(in))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if got, want := doc.Values["KEY"], "first\nsecond\nthird"; got != want {
		t.Errorf("KEY = %q, want %q", got, want)
	}
	if got, want := doc.Values["SINGLE"], "one\ntwo"; got != want {
		t.Errorf("SINGLE = %q, want %q", got, want)
	}
	if got, want := doc.Values["CONT"], "abcdef"; got != want {
		t.Errorf("CONT = %q, want %q", got, want)
	}
	if doc.Values["AFTER"] != "ok" || doc.Values["AFTER2"] != "yes" || doc.Values["AFTER3"] != "done" {
		t.Errorf("variables after multiline values not parsed: %#v", doc.Values)
	}
	// Line numbers count physical lines.
	var after3 Entry
	for _, e := range doc.Entries {
		if e.Key == "AFTER3" {
			after3 = e
		}
	}
	if after3.Line != 10 {
		t.Errorf("AFTER3 line = %d, want 10", after3.Line)
	}
}

func TestParseCRLFAndBOM(t *testing.T) {
	in := "\xEF\xBB\xBFA=1\r\nB=\"x\r\ny\"\r\n# c\r\nC=3\r\n"
	doc, err := Parse([]byte(in))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if doc.Values["A"] != "1" || doc.Values["B"] != "x\ny" || doc.Values["C"] != "3" {
		t.Errorf("unexpected values: %#v", doc.Values)
	}
	if len(doc.Values) != 3 {
		t.Errorf("expected 3 values, got %d", len(doc.Values))
	}
}

func TestParseDuplicates(t *testing.T) {
	_, err := Parse([]byte("FOO=1\nBAR=2\nFOO=3\nBAR=4\nFOO=5\n"))
	if err == nil {
		t.Fatal("expected duplicate key error")
	}
	msg := err.Error()
	for _, want := range []string{"duplicate keys", "FOO (lines 1 and 5)", "BAR (lines 2 and 4)"} {
		if !strings.Contains(msg, want) {
			t.Errorf("error %q does not contain %q", msg, want)
		}
	}
	if strings.Contains(msg, "1") && strings.Contains(msg, "3") {
		// values must never appear; only line numbers are allowed
	}
	if strings.Contains(msg, "=1") || strings.Contains(msg, "=3") {
		t.Errorf("duplicate error leaked values: %q", msg)
	}
}

func TestParseMalformedNoSecretLeak(t *testing.T) {
	cases := []struct {
		name     string
		input    string
		wantLine string
		secret   string
	}{
		{"missing equals", "GOOD=1\nSUPERSECRETVALUE\n", "line 2", "SUPERSECRETVALUE"},
		{"missing equals with equals after", "justsomepassword\n", "line 1", "justsomepassword"},
		{"invalid key with space", "BAD KEY=topsecretvalue\n", "line 1", "topsecretvalue"},
		{"invalid key starts with digit", "1BAD=topsecretvalue\n", "line 1", "topsecretvalue"},
		{"invalid key with secret chars", "BAD$KEY=topsecretvalue\n", "line 1", "topsecretvalue"},
		{"unterminated double", "A=1\nB=\"topsecretvalue\nC=3\n", "line 2", "topsecretvalue"},
		{"unterminated single", "B='topsecretvalue\n", "line 1", "topsecretvalue"},
		{"invalid escape", "A=\"topsecret\\qvalue\"\n", "line 1", "topsecret"},
		{"invalid unicode", "A=\"topsecret\\u12ZZ\"\n", "line 1", "topsecret"},
		{"unexpected after quote", "A=\"topsecret\"extra\n", "line 1", "topsecret"},
		{"unterminated after continuation", "A=\"topsecret\\", "line 1", "topsecret"},
		{"export without assignment", "export topsecretvalue\n", "line 1", "topsecretvalue"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			_, err := Parse([]byte(tc.input))
			if err == nil {
				t.Fatal("expected error")
			}
			msg := err.Error()
			if !strings.Contains(msg, tc.wantLine) {
				t.Errorf("error %q should mention %q", msg, tc.wantLine)
			}
			if strings.Contains(msg, tc.secret) {
				t.Errorf("error %q leaked file content %q", msg, tc.secret)
			}
		})
	}
}

func TestParseSurrogateAndErrors(t *testing.T) {
	if _, err := Parse([]byte("A=\"\\uD83D\"")); err == nil {
		t.Error("expected lone high surrogate to fail")
	}
	if _, err := Parse([]byte("A=\"\\uDE00\"")); err == nil {
		t.Error("expected lone low surrogate to fail")
	}
	if _, err := Parse([]byte("A=\"\\uD83D\\u0041\"")); err == nil {
		t.Error("expected invalid surrogate pair to fail")
	}
	if _, err := Parse([]byte("A=\"x\" B=1\n")); err == nil {
		t.Error("expected trailing content after quote to fail")
	}
}

func TestParseKeyValidation(t *testing.T) {
	valid := []string{"A", "_A", "a_b", "A1", strings.Repeat("A", 128)}
	for _, k := range valid {
		if !ValidKey(k) {
			t.Errorf("ValidKey(%q) = false, want true", k)
		}
		if _, err := Parse([]byte(k + "=v\n")); err != nil {
			t.Errorf("parse %q: %v", k, err)
		}
	}
	invalid := []string{"", "1A", "A-B", "A.B", "A B", "É", strings.Repeat("A", 129), "A$"}
	for _, k := range invalid {
		if ValidKey(k) {
			t.Errorf("ValidKey(%q) = true, want false", k)
		}
	}
}

func TestParseSizeLimits(t *testing.T) {
	maxVal := strings.Repeat("x", MaxValueSize)
	if _, err := Parse([]byte("BIG=" + maxVal + "\n")); err != nil {
		t.Fatalf("value at limit should parse: %v", err)
	}
	_, err := Parse([]byte("BIG=" + maxVal + "y\n"))
	if err == nil || !strings.Contains(err.Error(), "exceeds maximum size") {
		t.Fatalf("expected value-too-large error, got %v", err)
	}
	if strings.Contains(err.Error(), "xxxx") {
		t.Errorf("error leaked value content: %v", err)
	}
	tooBig := []byte("A=" + strings.Repeat("x", MaxFileSize) + "\n")
	if _, err := Parse(tooBig); err == nil || !strings.Contains(err.Error(), "too large") {
		t.Fatalf("expected file-too-large error, got %v", err)
	}
}

func TestParseEmptyAndCommentsOnly(t *testing.T) {
	doc, err := Parse([]byte("\n# only comments\n   \n"))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if len(doc.Values) != 0 || len(doc.Entries) != 0 {
		t.Errorf("expected empty document, got %#v", doc)
	}
}
