package cli

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/nexora/nexora/cli/internal/config"
)

func TestMergeCommand(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	res := runCLI(t, passwordFile(t, "correct horse"), "login", "--api-url", fake.srv.URL, "--email", "alice@acme.dev", "--password-stdin")
	if res.code != 0 {
		t.Fatalf("login: code=%d stderr=%q", res.code, res.stderr)
	}
	work := t.TempDir()
	chdir(t, work)
	cfg := &config.ProjectConfig{
		ProjectID: cliProjID, ProjectName: "Acme Web", ProjectSlug: "acme-web",
		EnvironmentID: cliProdID, EnvironmentName: "Production", EnvironmentSlug: "production",
		APIURL: fake.srv.URL, File: ".env", ExampleFile: ".env.example",
	}
	if err := config.SaveProject(work, cfg); err != nil {
		t.Fatalf("SaveProject: %v", err)
	}
	if err := os.WriteFile(filepath.Join(work, ".env"), []byte("APP_NAME=\"Local App\"\nLOCAL_ONLY=on\n"), 0o600); err != nil {
		t.Fatal(err)
	}

	res = runCLI(t, nil, "merge", "--prefer-local")
	if res.code != 0 {
		t.Fatalf("merge: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	for _, want := range []string{
		"local only (upload) (1): LOCAL_ONLY",
		"remote only (add locally) (1): DB_PASSWORD",
		"conflicts (1): APP_NAME",
		"Merged Production v4 -> .env (uploaded 2, local choices 1, remote choices 0)",
	} {
		if !strings.Contains(res.stdout, want) {
			t.Errorf("merge output missing %q:\n%s", want, res.stdout)
		}
	}
	for _, secret := range []string{"prod-secret", "Local App"} {
		if strings.Contains(res.stdout+res.stderr, secret) {
			t.Errorf("merge output leaked %q:\nstdout=%s\nstderr=%s", secret, res.stdout, res.stderr)
		}
	}
	env, err := os.ReadFile(filepath.Join(work, ".env"))
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{"APP_NAME=\"Local App\"", "LOCAL_ONLY=on", "DB_PASSWORD=prod-secret"} {
		if !strings.Contains(string(env), want) {
			t.Errorf(".env missing %q:\n%s", want, env)
		}
	}
	disk, err := config.LoadProject(work)
	if err != nil {
		t.Fatal(err)
	}
	if disk.BaseVersion != 4 {
		t.Errorf("base version = %d, want 4", disk.BaseVersion)
	}

	// Contradictory conflict preferences are rejected.
	res = runCLI(t, nil, "merge", "--prefer-local", "--prefer-remote")
	if res.code == 0 || !strings.Contains(res.stderr, "--prefer-local and --prefer-remote cannot be used together") {
		t.Errorf("conflicting flags: code=%d stderr=%q", res.code, res.stderr)
	}
}
