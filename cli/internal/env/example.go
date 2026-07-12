package env

// LooksSecret reports whether a variable name matches Nexora's conservative
// secret-name heuristic. It is used only where the server's per-variable
// classification is unavailable (diff output for local-only keys and
// .env.example generation on push). Over-matching is intentional: masking a
// non-secret value is safe, leaking a secret is not.
func LooksSecret(key string) bool {
	upper := make([]byte, 0, len(key))
	for i := 0; i < len(key); i++ {
		c := key[i]
		if c >= 'a' && c <= 'z' {
			c -= 'a' - 'A'
		}
		upper = append(upper, c)
	}
	u := string(upper)
	if u == "" {
		return false
	}
	contains := []string{
		"SECRET",
		"PASSWORD",
		"PASSWD",
		"TOKEN",
		"PRIVATE_KEY",
		"PRIVATEKEY",
		"API_KEY",
		"APIKEY",
		"ACCESS_KEY",
		"ACCESSKEY",
		"CREDENTIAL",
		"DSN",
		"DATABASE_URL",
		"CONNECTION_STRING",
		"SIGNING_KEY",
		"ENCRYPTION_KEY",
		"MASTER_KEY",
	}
	for _, s := range contains {
		if containsSubstr(u, s) {
			return true
		}
	}
	// Suffix / exact patterns: _TOKEN, _PASS, _PWD, _KEY (plus bare names).
	suffixes := []string{"_TOKEN", "_PASS", "_PWD", "_KEY"}
	for _, s := range suffixes {
		if hasSuffix(u, s) {
			return true
		}
	}
	switch u {
	case "TOKEN", "PASSWORD", "PASSWD", "SECRET", "PASS", "PWD", "KEY", "CREDENTIALS", "CREDENTIAL", "DSN":
		return true
	}
	return false
}

func containsSubstr(s, sub string) bool {
	if len(sub) == 0 || len(sub) > len(s) {
		return false
	}
	for i := 0; i+len(sub) <= len(s); i++ {
		if s[i:i+len(sub)] == sub {
			return true
		}
	}
	return false
}

func hasSuffix(s, suffix string) bool {
	return len(s) >= len(suffix) && s[len(s)-len(suffix):] == suffix
}

// FormatExample renders a .env.example file: comments, then sorted keys where
// secret values are blank (KEY=) and non-secret values are included.
func FormatExample(comments []string, values map[string]string, isSecret func(key string) bool) []byte {
	if isSecret == nil {
		isSecret = LooksSecret
	}
	example := make(map[string]string, len(values))
	for k, v := range values {
		if isSecret(k) {
			example[k] = ""
		} else {
			example[k] = v
		}
	}
	return FormatFile(comments, example)
}
