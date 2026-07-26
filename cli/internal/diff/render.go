package diff

import (
	"fmt"
	"io"
	"strconv"
	"strings"
	"unicode"
)

// MaxDisplayValue is the maximum number of runes shown for a non-secret value.
const MaxDisplayValue = 80

const (
	ansiReset  = "\x1b[0m"
	ansiGreen  = "\x1b[32m"
	ansiRed    = "\x1b[31m"
	ansiYellow = "\x1b[33m"
)

// DisplayValue formats a non-secret value for terminal output: it truncates
// to MaxDisplayValue runes and quotes values containing whitespace, quotes,
// '#', or non-printable characters.
func DisplayValue(v string) string {
	runes := []rune(v)
	truncated := false
	if len(runes) > MaxDisplayValue {
		runes = runes[:MaxDisplayValue]
		truncated = true
	}
	s := string(runes)
	if truncated {
		s += "…"
	}
	if needsQuoting(s) {
		return strconv.Quote(s)
	}
	return s
}

func needsQuoting(s string) bool {
	for _, r := range s {
		if unicode.IsSpace(r) || !unicode.IsPrint(r) || r == '"' || r == '\'' || r == '#' {
			return true
		}
	}
	return false
}

// FormatEntry renders one diff entry as a single line (without a trailing
// newline). Secret values are replaced by Mask.
func FormatEntry(e Entry) string {
	switch e.Kind {
	case Added:
		var v string
		if e.Masked {
			v = Mask
		} else {
			v = DisplayValue(e.LocalValue)
		}
		line := "+ " + e.Key + "=" + v
		if e.Masked {
			line += " (secret)"
		}
		return line
	case Removed:
		line := "- " + e.Key
		if e.RemoteSecret {
			line += " (secret)"
		}
		return line
	case Modified:
		var remote, local string
		if e.Masked {
			remote, local = Mask, Mask
		} else {
			remote, local = DisplayValue(e.RemoteValue), DisplayValue(e.LocalValue)
		}
		line := "~ " + e.Key + ": " + remote + " -> " + local
		if e.Masked {
			line += " (secret)"
		}
		return line
	}
	return ""
}

// Render writes the diff entries and a summary to w. When color is true, lines
// are colored by change kind (the caller decides based on TTY and NO_COLOR).
func Render(w io.Writer, res Result, color bool) error {
	if res.Empty() {
		_, err := io.WriteString(w, "No differences\n")
		return err
	}
	var b strings.Builder
	for _, e := range res.Entries {
		line := FormatEntry(e)
		if color {
			switch e.Kind {
			case Added:
				line = ansiGreen + line + ansiReset
			case Removed:
				line = ansiRed + line + ansiReset
			case Modified:
				line = ansiYellow + line + ansiReset
			}
		}
		b.WriteString(line)
		b.WriteByte('\n')
	}
	fmt.Fprintf(&b, "\nSummary: %d added, %d modified, %d removed\n", res.Added, res.Modified, res.Removed)
	_, err := io.WriteString(w, b.String())
	return err
}
