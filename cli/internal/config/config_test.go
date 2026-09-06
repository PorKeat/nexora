package config

import (
	"os"
	"path/filepath"
	"runtime"
	"testing"
)

func TestGlobalConfigSaveLoadPermissions(t *testing.T) {
	base := t.TempDir()
	dir := filepath.Join(base, "nexora")
	old := userConfigDir
	userConfigDir = func() (string, error) { return base, nil }
	t.Cleanup(func() { userConfigDir = old })

	// Missing file yields an empty config.
	g, err := LoadGlobal()
	if err != nil {
		t.Fatalf("LoadGlobal missing: %v", err)
	}
	if g.Token != "" || g.APIURL != "" {
		t.Errorf("expected empty config, got %+v", g)
	}

	want := &GlobalConfig{
		APIURL:         "https://nexora.example.com",
		Token:          "nexora_test_token_value",
		TokenPrefix:    "nexora_test_to",
		Email:          "alice@acme.dev",
		Name:           "Alice",
		TokenExpiresAt: "2027-01-01T00:00:00Z",
	}
	if err := SaveGlobal(want); err != nil {
		t.Fatalf("SaveGlobal: %v", err)
	}
	if runtime.GOOS != "windows" {
		dirInfo, err := os.Stat(dir)
		if err != nil {
			t.Fatal(err)
		}
		if perm := dirInfo.Mode().Perm(); perm != 0o700 {
			t.Errorf("config dir mode = %o, want 700", perm)
		}
		fileInfo, err := os.Stat(filepath.Join(dir, "config.json"))
		if err != nil {
			t.Fatal(err)
		}
		if perm := fileInfo.Mode().Perm(); perm != 0o600 {
			t.Errorf("config file mode = %o, want 600", perm)
		}
	}
	got, err := LoadGlobal()
	if err != nil {
		t.Fatalf("LoadGlobal: %v", err)
	}
	if *got != *want {
		t.Errorf("round-trip mismatch:\n got %+v\nwant %+v", *got, *want)
	}
	if got.BaseURL() != "https://nexora.example.com" {
		t.Errorf("BaseURL = %q", got.BaseURL())
	}
}

func TestGlobalConfigTightensExistingPermissions(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("unix permission semantics")
	}
	base := t.TempDir()
	dir := filepath.Join(base, "nexora")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	old := userConfigDir
	userConfigDir = func() (string, error) { return base, nil }
	t.Cleanup(func() { userConfigDir = old })

	if err := saveGlobalTo(dir, &GlobalConfig{Token: "t"}); err != nil {
		t.Fatalf("saveGlobalTo: %v", err)
	}
	if info, _ := os.Stat(dir); info.Mode().Perm() != 0o700 {
		t.Errorf("dir mode = %o, want 700", info.Mode().Perm())
	}
	if info, _ := os.Stat(filepath.Join(dir, "config.json")); info.Mode().Perm() != 0o600 {
		t.Errorf("file mode = %o, want 600", info.Mode().Perm())
	}
}

func TestGlobalConfigCorrupt(t *testing.T) {
	base := t.TempDir()
	dir := filepath.Join(base, "nexora")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "config.json"), []byte("{not json"), 0o600); err != nil {
		t.Fatal(err)
	}
	old := userConfigDir
	userConfigDir = func() (string, error) { return base, nil }
	t.Cleanup(func() { userConfigDir = old })
	if _, err := LoadGlobal(); err == nil {
		t.Fatal("expected error for corrupt global config")
	}
}

func TestProjectConfigSaveLoad(t *testing.T) {
	dir := t.TempDir()
	cfg := &ProjectConfig{
		ProjectID:       "11111111-1111-1111-1111-111111111111",
		ProjectName:     "Acme Web",
		ProjectSlug:     "acme-web",
		EnvironmentID:   "22222222-2222-2222-2222-222222222222",
		EnvironmentName: "Production",
		EnvironmentSlug: "production",
		APIURL:          "http://localhost:8080",
		BaseVersion:     7,
		BaseETag:        "env-22222222-2222-2222-2222-222222222222-v7",
		BaseHash:        "abc123",
		LastSyncedAt:    "2026-12-16T10:00:00Z",
		File:            ".env",
		ExampleFile:     ".env.example",
	}
	if err := SaveProject(dir, cfg); err != nil {
		t.Fatalf("SaveProject: %v", err)
	}
	path := filepath.Join(dir, ProjectFileName)
	if runtime.GOOS != "windows" {
		info, err := os.Stat(path)
		if err != nil {
			t.Fatal(err)
		}
		if perm := info.Mode().Perm(); perm != 0o644 {
			t.Errorf("project config mode = %o, want 644", perm)
		}
	}
	data, _ := os.ReadFile(path)
	for _, want := range []string{`"project_id"`, `"environment_id"`, `"base_version": 7`, `"file": ".env"`} {
		if !contains(string(data), want) {
			t.Errorf("project config missing %q:\n%s", want, data)
		}
	}
	loaded, err := LoadProject(dir)
	if err != nil {
		t.Fatalf("LoadProject: %v", err)
	}
	if *loaded != *cfg {
		t.Errorf("round-trip mismatch:\n got %+v\nwant %+v", *loaded, *cfg)
	}
}

func TestProjectConfigDefaultsAndErrors(t *testing.T) {
	dir := t.TempDir()
	if _, err := LoadProject(dir); err == nil || !contains(err.Error(), ".nexora.json") || !contains(err.Error(), "nexora init") {
		t.Fatalf("missing project config error = %v", err)
	}
	// Defaults for file/example_file when omitted.
	minimal := `{"project_id":"p1","project_name":"P","project_slug":"p","environment_id":"e1","environment_name":"E","environment_slug":"e","api_url":"http://localhost:8080","base_version":0,"base_etag":"","base_hash":"","last_synced_at":""}`
	if err := os.WriteFile(filepath.Join(dir, ProjectFileName), []byte(minimal), 0o644); err != nil {
		t.Fatal(err)
	}
	cfg, err := LoadProject(dir)
	if err != nil {
		t.Fatalf("LoadProject defaults: %v", err)
	}
	if cfg.File != ".env" || cfg.ExampleFile != ".env.example" {
		t.Errorf("defaults = %q / %q", cfg.File, cfg.ExampleFile)
	}
	// Missing environment_id is invalid.
	badDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(badDir, ProjectFileName), []byte(`{"project_id":"p1","file":".env"}`), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := LoadProject(badDir); err == nil || !contains(err.Error(), "environment_id") {
		t.Errorf("expected missing environment_id error, got %v", err)
	}
	// Invalid JSON.
	badJSON := t.TempDir()
	if err := os.WriteFile(filepath.Join(badJSON, ProjectFileName), []byte("{"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := LoadProject(badJSON); err == nil {
		t.Error("expected invalid JSON error")
	}
}

func TestExampleFileFor(t *testing.T) {
	cases := map[string]string{
		".env":        ".env.example",
		".env.local":  ".env.local.example",
		"config/.env": "config/.env.example",
		"staging.env": "staging.env.example",
		"secrets":     "secrets.example",
	}
	for in, want := range cases {
		if got := ExampleFileFor(in); got != want {
			t.Errorf("ExampleFileFor(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestNormalizeURL(t *testing.T) {
	if got := NormalizeURL("  https://api.example.com/// "); got != "https://api.example.com" {
		t.Errorf("NormalizeURL = %q", got)
	}
	var nilCfg *GlobalConfig
	if nilCfg.BaseURL() != DefaultAPIURL {
		t.Error("nil global config should fall back to default URL")
	}
	if (&GlobalConfig{}).BaseURL() != DefaultAPIURL {
		t.Error("empty global config should fall back to default URL")
	}
}

func contains(s, sub string) bool {
	return len(sub) == 0 || (len(s) >= len(sub) && indexOf(s, sub) >= 0)
}

func indexOf(s, sub string) int {
	for i := 0; i+len(sub) <= len(s); i++ {
		if s[i:i+len(sub)] == sub {
			return i
		}
	}
	return -1
}
