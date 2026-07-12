// Package env implements the local .env file format used by the Nexora CLI:
// parsing, canonical formatting, hashing, example generation and atomic file
// writes.
package env

import (
	"errors"
	"fmt"
	"os"
	"regexp"
	"unicode/utf8"
)

const (
	// MaxFileSize is the maximum size of a local env file (1 MiB).
	MaxFileSize = 1 << 20
	// MaxValueSize is the maximum size of a single variable value (64 KiB).
	MaxValueSize = 64 * 1024
	// MaxKeyLength is the maximum length of a variable name.
	MaxKeyLength = 128
)

var keyPattern = regexp.MustCompile(`^[A-Za-z_][A-Za-z0-9_]{0,127}$`)

// ValidKey reports whether key is a valid Nexora variable name.
func ValidKey(key string) bool {
	return len(key) <= MaxKeyLength && keyPattern.MatchString(key)
}

// ParseError describes a syntax problem without ever including raw file
// content, so secret values can never leak through error messages.
type ParseError struct {
	// Line is the 1-based physical line number, or 0 when not tied to a line.
	Line int
	Msg  string
}

func (e *ParseError) Error() string {
	if e.Line > 0 {
		return fmt.Sprintf("line %d: %s", e.Line, e.Msg)
	}
	return e.Msg
}

// Entry is one parsed variable in file order.
type Entry struct {
	Key   string
	Value string
	Line  int
}

// Document is the result of parsing an env file.
type Document struct {
	Entries []Entry
	// Values maps key to value. Duplicate keys are rejected by Parse.
	Values map[string]string
}

// ReadFileBytes reads path, enforcing MaxFileSize before loading the file into
// memory. Errors wrap fs.ErrNotExist when the file does not exist.
func ReadFileBytes(path string) ([]byte, error) {
	info, err := os.Stat(path)
	if err != nil {
		return nil, err
	}
	if info.IsDir() {
		return nil, fmt.Errorf("%s is a directory, expected an env file", path)
	}
	if info.Size() > MaxFileSize {
		return nil, fmt.Errorf("%s is too large (%d bytes); maximum env file size is %d bytes (1 MiB)", path, info.Size(), MaxFileSize)
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	if len(data) > MaxFileSize {
		return nil, fmt.Errorf("%s is too large (%d bytes); maximum env file size is %d bytes (1 MiB)", path, len(data), MaxFileSize)
	}
	return data, nil
}

// ReadFile parses the env file at path.
func ReadFile(path string) (*Document, error) {
	data, err := ReadFileBytes(path)
	if err != nil {
		return nil, err
	}
	return Parse(data)
}

// IsNotExist reports whether err indicates a missing file.
func IsNotExist(err error) bool {
	return errors.Is(err, os.ErrNotExist)
}

// Parse parses dotenv content.
//
// Supported syntax:
//   - blank lines and lines whose first non-space character is '#'
//   - optional leading "export " before KEY=value
//   - unquoted values, terminated by an inline comment (" # ...") or end of line
//   - single-quoted literal values (may span lines, no escapes)
//   - double-quoted values with \n \r \t \\ \" \$ \' \uXXXX and escaped newlines
//     (may span lines)
//   - empty values (KEY=)
//   - UTF-8 BOM and CRLF/CR line endings
func Parse(data []byte) (*Document, error) {
	if len(data) > MaxFileSize {
		return nil, &ParseError{Msg: fmt.Sprintf("file is too large (%d bytes); maximum env file size is %d bytes (1 MiB)", len(data), MaxFileSize)}
	}
	text := normalizeNewlines(string(data))
	doc := &Document{Values: make(map[string]string)}
	seen := make(map[string]int) // key -> first line
	type dupInfo struct {
		key   string
		first int
		last  int
	}
	dups := make(map[string]*dupInfo)

	pos := 0
	line := 1
	n := len(text)
	for pos < n {
		lineStart := pos
		eol := pos
		for eol < n && text[eol] != '\n' {
			eol++
		}
		next := eol
		if eol < n {
			next = eol + 1
		}
		rawLine := text[lineStart:eol]

		p := 0
		for p < len(rawLine) && (rawLine[p] == ' ' || rawLine[p] == '\t') {
			p++
		}
		if p >= len(rawLine) || rawLine[p] == '#' {
			pos = next
			line++
			continue
		}

		// Optional "export" keyword followed by whitespace.
		if hasExportPrefix(rawLine[p:]) {
			p += len("export")
			for p < len(rawLine) && (rawLine[p] == ' ' || rawLine[p] == '\t') {
				p++
			}
			if p >= len(rawLine) {
				return nil, &ParseError{Line: line, Msg: "expected KEY=value after export"}
			}
		}

		// Key up to '='.
		eq := -1
		for i := p; i < len(rawLine); i++ {
			if rawLine[i] == '=' {
				eq = i
				break
			}
		}
		if eq < 0 {
			return nil, &ParseError{Line: line, Msg: "expected KEY=value"}
		}
		key := rawLine[p:eq]
		if !ValidKey(key) {
			if isSafeKeyEcho(key) {
				return nil, &ParseError{Line: line, Msg: fmt.Sprintf("invalid variable name %q (must match ^[A-Za-z_][A-Za-z0-9_]{0,127}$)", key)}
			}
			return nil, &ParseError{Line: line, Msg: "invalid variable name (must match ^[A-Za-z_][A-Za-z0-9_]{0,127}$)"}
		}

		entryLine := line
		rest := rawLine[eq+1:]
		var value string

		// Skip leading whitespace before a quoted value or a comment.
		q := 0
		for q < len(rest) && (rest[q] == ' ' || rest[q] == '\t') {
			q++
		}
		switch {
		case q >= len(rest):
			value = ""
			pos = next
			line++
		case rest[q] == '"' || rest[q] == '\'':
			quote := rest[q]
			quoteStart := lineStart + eq + 1 + q
			val, after, closeLine, err := parseQuoted(text, quoteStart, quote, entryLine)
			if err != nil {
				return nil, err
			}
			afterLine, err := checkTrailing(text, after, closeLine)
			if err != nil {
				return nil, err
			}
			value = val
			// Advance to the start of the next physical line after the
			// closing quote's line.
			e := afterLine
			for e < n && text[e] != '\n' {
				e++
			}
			if e < n {
				e++
			}
			pos = e
			line = closeLine + 1
		case rest[q] == '#' && q > 0:
			// "KEY= # comment" -> empty value.
			value = ""
			pos = next
			line++
		default:
			// Unquoted value, starting at rest[q:].
			seg := rest[q:]
			cut := len(seg)
			for i := 1; i < len(seg); i++ {
				if seg[i] == '#' && (seg[i-1] == ' ' || seg[i-1] == '\t') {
					cut = i
					break
				}
			}
			value = trimRightSpaceTab(seg[:cut])
			pos = next
			line++
		}

		if !utf8.ValidString(value) {
			return nil, &ParseError{Line: entryLine, Msg: fmt.Sprintf("value for %s is not valid UTF-8", key)}
		}
		if len(value) > MaxValueSize {
			return nil, &ParseError{Line: entryLine, Msg: fmt.Sprintf("value for %s exceeds maximum size of %d bytes", key, MaxValueSize)}
		}
		if first, exists := seen[key]; exists {
			d := dups[key]
			if d == nil {
				d = &dupInfo{key: key, first: first}
				dups[key] = d
			}
			d.last = entryLine
		} else {
			seen[key] = entryLine
		}
		doc.Entries = append(doc.Entries, Entry{Key: key, Value: value, Line: entryLine})
		doc.Values[key] = value
	}

	if len(dups) > 0 {
		keys := make([]string, 0, len(dups))
		for k := range dups {
			keys = append(keys, k)
		}
		sortStrings(keys)
		msg := "duplicate keys: "
		for i, k := range keys {
			if i > 0 {
				msg += ", "
			}
			d := dups[k]
			msg += fmt.Sprintf("%s (lines %d and %d)", d.key, d.first, d.last)
		}
		return nil, &ParseError{Msg: msg}
	}
	return doc, nil
}

// hasExportPrefix reports whether s starts with "export" followed by
// whitespace.
func hasExportPrefix(s string) bool {
	if len(s) <= len("export") || s[:len("export")] != "export" {
		return false
	}
	c := s[len("export")]
	return c == ' ' || c == '\t'
}

// parseQuoted parses a single- or double-quoted value starting at text[start]
// (which must be the opening quote). It returns the decoded value, the index
// just past the closing quote, and the physical line of the closing quote.
// startLine is the physical line of the opening quote and is used for
// "unterminated" errors.
func parseQuoted(text string, start int, quote byte, startLine int) (string, int, int, error) {
	var b []byte
	n := len(text)
	i := start + 1
	line := startLine
	for i < n {
		c := text[i]
		if c == quote {
			return string(b), i + 1, line, nil
		}
		if quote == '\'' {
			// Single-quoted: literal content, newlines preserved.
			if c == '\n' {
				line++
			}
			b = append(b, c)
			i++
			continue
		}
		// Double-quoted.
		if c == '\\' {
			if i+1 >= n {
				return "", 0, 0, &ParseError{Line: startLine, Msg: "unterminated double-quoted value"}
			}
			esc := text[i+1]
			switch esc {
			case 'n':
				b = append(b, '\n')
				i += 2
			case 'r':
				b = append(b, '\r')
				i += 2
			case 't':
				b = append(b, '\t')
				i += 2
			case '\\':
				b = append(b, '\\')
				i += 2
			case '"':
				b = append(b, '"')
				i += 2
			case '$':
				b = append(b, '$')
				i += 2
			case '\'':
				b = append(b, '\'')
				i += 2
			case '\n':
				// Escaped newline: line continuation, contributes nothing.
				line++
				i += 2
			case 'u':
				r, size, err := parseUnicodeEscape(text, i, line)
				if err != nil {
					return "", 0, 0, err
				}
				b = append(b, string(r)...)
				i += size
			default:
				return "", 0, 0, &ParseError{Line: line, Msg: "invalid escape sequence in double-quoted value"}
			}
			continue
		}
		if c == '\n' {
			line++
		}
		b = append(b, c)
		i++
	}
	if quote == '\'' {
		return "", 0, 0, &ParseError{Line: startLine, Msg: "unterminated single-quoted value"}
	}
	return "", 0, 0, &ParseError{Line: startLine, Msg: "unterminated double-quoted value"}
}

// parseUnicodeEscape parses \uXXXX (and a trailing low surrogate escape when
// the first code unit is a high surrogate) starting at text[i] == '\\'.
// It returns the rune and the number of bytes consumed.
func parseUnicodeEscape(text string, i int, line int) (rune, int, error) {
	hexAt := func(off int) (rune, bool) {
		if off+4 > len(text) {
			return 0, false
		}
		var v rune
		for k := 0; k < 4; k++ {
			c := text[off+k]
			var d rune
			switch {
			case c >= '0' && c <= '9':
				d = rune(c - '0')
			case c >= 'a' && c <= 'f':
				d = rune(c-'a') + 10
			case c >= 'A' && c <= 'F':
				d = rune(c-'A') + 10
			default:
				return 0, false
			}
			v = v*16 + d
		}
		return v, true
	}
	r1, ok := hexAt(i + 2)
	if !ok {
		return 0, 0, &ParseError{Line: line, Msg: "invalid unicode escape in double-quoted value"}
	}
	if r1 >= 0xD800 && r1 <= 0xDBFF {
		// High surrogate: must be followed by \uXXXX low surrogate.
		if i+12 > len(text) || text[i+6] != '\\' || text[i+7] != 'u' {
			return 0, 0, &ParseError{Line: line, Msg: "invalid unicode escape in double-quoted value"}
		}
		r2, ok := hexAt(i + 8)
		if !ok || r2 < 0xDC00 || r2 > 0xDFFF {
			return 0, 0, &ParseError{Line: line, Msg: "invalid unicode escape in double-quoted value"}
		}
		combined := 0x10000 + ((r1 - 0xD800) << 10) + (r2 - 0xDC00)
		return combined, 12, nil
	}
	if r1 >= 0xDC00 && r1 <= 0xDFFF {
		return 0, 0, &ParseError{Line: line, Msg: "invalid unicode escape in double-quoted value"}
	}
	return r1, 6, nil
}

// checkTrailing validates what follows a closing quote: only spaces/tabs and
// an optional '#' comment may appear before the end of the physical line.
// closeLine is the physical line of the closing quote. It returns the index at
// the end of that physical line (the newline or EOF).
func checkTrailing(text string, after int, closeLine int) (int, error) {
	i := after
	n := len(text)
	for i < n && (text[i] == ' ' || text[i] == '\t') {
		i++
	}
	if i >= n {
		return i, nil
	}
	if text[i] == '\n' {
		return i, nil
	}
	if text[i] == '#' {
		for i < n && text[i] != '\n' {
			i++
		}
		return i, nil
	}
	return 0, &ParseError{Line: closeLine, Msg: "unexpected characters after closing quote"}
}

// normalizeNewlines strips a leading UTF-8 BOM and converts CRLF/CR to LF.
func normalizeNewlines(s string) string {
	s = trimBOM(s)
	if !containsByte(s, '\r') {
		return s
	}
	b := make([]byte, 0, len(s))
	for i := 0; i < len(s); i++ {
		if s[i] == '\r' {
			if i+1 < len(s) && s[i+1] == '\n' {
				i++
			}
			b = append(b, '\n')
			continue
		}
		b = append(b, s[i])
	}
	return string(b)
}

func trimBOM(s string) string {
	if len(s) >= 3 && s[0] == 0xEF && s[1] == 0xBB && s[2] == 0xBF {
		return s[3:]
	}
	return s
}

func containsByte(s string, c byte) bool {
	for i := 0; i < len(s); i++ {
		if s[i] == c {
			return true
		}
	}
	return false
}

func trimRightSpaceTab(s string) string {
	end := len(s)
	for end > 0 && (s[end-1] == ' ' || s[end-1] == '\t') {
		end--
	}
	return s[:end]
}

// isSafeKeyEcho reports whether an invalid key is safe to echo in an error
// message. It restricts output to short, printable, non-whitespace identifiers
// so arbitrary file content (possibly a secret) is never repeated.
func isSafeKeyEcho(key string) bool {
	if len(key) == 0 || len(key) > 64 {
		return false
	}
	for i := 0; i < len(key); i++ {
		c := key[i]
		ok := (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.'
		if !ok {
			return false
		}
	}
	return true
}

// sortStrings sorts a string slice in ascending order (insertion sort; key
// sets are small and this keeps the dependency surface minimal).
func sortStrings(a []string) {
	for i := 1; i < len(a); i++ {
		for j := i; j > 0 && a[j] < a[j-1]; j-- {
			a[j], a[j-1] = a[j-1], a[j]
		}
	}
}
