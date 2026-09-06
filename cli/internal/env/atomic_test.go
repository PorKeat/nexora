package env

import (
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

func TestWriteFileAtomic(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, ".env")
	if err := WriteFileAtomic(path, []byte("A=1\n"), 0o600); err != nil {
		t.Fatalf("WriteFileAtomic: %v", err)
	}
	got, err := os.ReadFile(path)
	if err != nil || string(got) != "A=1\n" {
		t.Fatalf("content = %q, err = %v", got, err)
	}
	if runtime.GOOS != "windows" {
		info, err := os.Stat(path)
		if err != nil {
			t.Fatal(err)
		}
		if perm := info.Mode().Perm(); perm != 0o600 {
			t.Errorf("mode = %o, want 600", perm)
		}
	}
	// Overwrite with different content and permissions.
	if err := WriteFileAtomic(path, []byte("B=2\n"), 0o644); err != nil {
		t.Fatalf("WriteFileAtomic overwrite: %v", err)
	}
	got, _ = os.ReadFile(path)
	if string(got) != "B=2\n" {
		t.Errorf("content after overwrite = %q", got)
	}
	if runtime.GOOS != "windows" {
		info, _ := os.Stat(path)
		if perm := info.Mode().Perm(); perm != 0o644 {
			t.Errorf("mode after overwrite = %o, want 644", perm)
		}
	}
	// No temporary files left behind.
	entries, _ := os.ReadDir(dir)
	for _, e := range entries {
		if strings.Contains(e.Name(), ".tmp-") {
			t.Errorf("temporary file left behind: %s", e.Name())
		}
	}
	if len(entries) != 1 {
		t.Errorf("expected exactly one file in dir, got %d", len(entries))
	}
}

func TestWriteFileAtomicFailureKeepsOriginal(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, ".env")
	if err := os.WriteFile(path, []byte("ORIGINAL=1\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	// Target directory that does not exist: write fails, original untouched.
	if err := WriteFileAtomic(filepath.Join(dir, "missing", ".env"), []byte("NEW=2\n"), 0o600); err == nil {
		t.Fatal("expected error writing into missing directory")
	}
	got, _ := os.ReadFile(path)
	if string(got) != "ORIGINAL=1\n" {
		t.Errorf("original modified: %q", got)
	}
	// A directory at the target path makes rename fail; temp must be cleaned.
	dirTarget := filepath.Join(dir, "asdir")
	if err := os.Mkdir(dirTarget, 0o700); err != nil {
		t.Fatal(err)
	}
	if err := WriteFileAtomic(dirTarget, []byte("X=1\n"), 0o600); err == nil {
		t.Fatal("expected error renaming over a directory")
	}
	entries, _ := os.ReadDir(dir)
	for _, e := range entries {
		if strings.Contains(e.Name(), ".tmp-") {
			t.Errorf("temporary file left behind after failure: %s", e.Name())
		}
	}
}

func TestReadFileBytesLimits(t *testing.T) {
	dir := t.TempDir()
	big := filepath.Join(dir, "big.env")
	if err := os.WriteFile(big, []byte("A="+strings.Repeat("x", MaxFileSize)+"\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	if _, err := ReadFileBytes(big); err == nil || !strings.Contains(err.Error(), "too large") {
		t.Errorf("expected too large error, got %v", err)
	}
	// Missing file wraps os.ErrNotExist.
	if _, err := ReadFileBytes(filepath.Join(dir, "nope.env")); !IsNotExist(err) {
		t.Errorf("expected not-exist error, got %v", err)
	}
}

func TestLooksSecret(t *testing.T) {
	secret := []string{
		"DB_PASSWORD", "password", "PASSWD", "API_SECRET", "CLIENT_SECRET",
		"STRIPE_API_KEY", "APIKEY", "AWS_ACCESS_KEY", "GITHUB_TOKEN", "TOKEN",
		"SMTP_PASS", "DB_PWD", "PRIVATE_KEY", "SIGNING_KEY", "ENCRYPTION_KEY",
		"MASTER_KEY", "DATABASE_URL", "SENTRY_DSN", "CONNECTION_STRING",
		"GOOGLE_CREDENTIALS", "SSH_KEY", "app_secret",
	}
	for _, k := range secret {
		if !LooksSecret(k) {
			t.Errorf("LooksSecret(%q) = false, want true", k)
		}
	}
	notSecret := []string{"APP_NAME", "NODE_ENV", "PORT", "LOG_LEVEL", "BASE_URL", "FEATURE_FLAG", "HOSTNAME", "KEYRING_PATH"}
	for _, k := range notSecret {
		if LooksSecret(k) {
			t.Errorf("LooksSecret(%q) = true, want false", k)
		}
	}
}

func TestFormatExample(t *testing.T) {
	values := map[string]string{
		"APP_NAME":      "Web",
		"DATABASE_URL":  "postgres://user:pass@host/db",
		"PORT":          "8080",
		"API_TOKEN":     "tok_secret",
		"EMPTY":         "",
		"QUOTED_VALUE":  "hello world",
		"PRIVATE_KEY":   "line1\nline2",
		"UNCHANGED_VAR": "x=y",
	}
	secrets := map[string]bool{"DATABASE_URL": true, "API_TOKEN": true, "PRIVATE_KEY": true}
	content := FormatExample([]string{"# header", exampleNoteForTest}, values, func(k string) bool { return secrets[k] })
	text := string(content)
	for _, want := range []string{
		"DATABASE_URL=\n",
		"API_TOKEN=\n",
		"PRIVATE_KEY=\n",
		"APP_NAME=Web\n",
		"PORT=8080\n",
		"EMPTY=\n",
		"QUOTED_VALUE=\"hello world\"\n",
	} {
		if !strings.Contains(text, want) {
			t.Errorf("example missing %q:\n%s", want, text)
		}
	}
	for _, leak := range []string{"tok_secret", "postgres://", "line1"} {
		if strings.Contains(text, leak) {
			t.Errorf("example leaked secret content %q:\n%s", leak, text)
		}
	}
	doc, err := Parse(content)
	if err != nil {
		t.Fatalf("parse example: %v", err)
	}
	if doc.Values["DATABASE_URL"] != "" || doc.Values["APP_NAME"] != "Web" || doc.Values["PORT"] != "8080" {
		t.Errorf("example parsed values unexpected: %#v", doc.Values)
	}
}

const exampleNoteForTest = "# Example file generated by Nexora. Secret values are blank."
