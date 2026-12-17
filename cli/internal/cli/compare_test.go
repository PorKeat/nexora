package cli

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/nexora/nexora/cli/internal/config"
)

func TestCompareCommand(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	res := runCLI(t, passwordFile(t, "correct horse"), "login", "--api-url", fake.srv.URL, "--email", "alice@acme.dev", "--password-stdin")
	if res.code != 0 {
		t.Fatalf("login: code=%d stderr=%q", res.code, res.stderr)
	}

	// list / ls are aliases for projects.
	for _, command := range []string{"projects", "list", "ls"} {
		res = runCLI(t, nil, command)
		if res.code != 0 || !strings.Contains(res.stdout, "Acme Web (acme-web)") || !strings.Contains(res.stdout, "Staging") {
			t.Errorf("%s: code=%d stdout=%q stderr=%q", command, res.code, res.stdout, res.stderr)
		}
	}

	res = runCLI(t, nil, "compare", "--project", "acme-web", "--from", "staging", "--to", "production")
	if res.code != 0 {
		t.Fatalf("compare: code=%d stderr=%q", res.code, res.stderr)
	}
	for _, want := range []string{
		"Staging (staging) v1 → Production (production) v3",
		"3 keys · 0 same · 1 changed · 1 only in base · 1 only in target",
		"API_KEY", "only base", "••••••••",
		"APP_NAME", "changed", "Acme Web Staging", "Acme Web Prod",
		"DB_PASSWORD", "only target",
	} {
		if !strings.Contains(res.stdout, want) {
			t.Errorf("compare output missing %q:\n%s", want, res.stdout)
		}
	}
	if strings.Contains(res.stdout+res.stderr, "super-secret-key") || strings.Contains(res.stdout+res.stderr, "prod-secret") {
		t.Errorf("compare leaked a secret value:\nstdout=%s\nstderr=%s", res.stdout, res.stderr)
	}

	// Inside an initialized project directory, positional env names use .nexora.json.
	work := t.TempDir()
	chdir(t, work)
	cfg := &config.ProjectConfig{
		ProjectID: cliProjID, ProjectName: "Acme Web", ProjectSlug: "acme-web",
		EnvironmentID: cliStageID, EnvironmentName: "Staging", EnvironmentSlug: "staging",
	}
	if err := config.SaveProject(work, cfg); err != nil {
		t.Fatalf("SaveProject: %v", err)
	}
	res = runCLI(t, nil, "compare", "staging", "production")
	if res.code != 0 || !strings.Contains(res.stdout, "Staging (staging) v1") {
		t.Errorf("positional compare: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	// The status alias "check" works inside a bound project.
	res = runCLI(t, nil, "check")
	if res.code != 0 || !strings.Contains(res.stdout, "Remote version:") {
		t.Errorf("check alias: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}

	// Reject comparing an environment to itself and unknown environments.
	res = runCLI(t, nil, "compare", "--project", "acme-web", "--from", "staging", "--to", "staging")
	if res.code == 0 || !strings.Contains(res.stderr, "two different environments") {
		t.Errorf("same environment: code=%d stderr=%q", res.code, res.stderr)
	}
	res = runCLI(t, nil, "compare", "--project", "acme-web", "--from", "staging", "--to", "missing")
	if res.code == 0 || !strings.Contains(res.stderr, "not found") || !strings.Contains(res.stderr, "production") {
		t.Errorf("missing env: code=%d stderr=%q", res.code, res.stderr)
	}
	if _, err := os.Stat(filepath.Join(work, ".nexora.json")); err != nil {
		t.Errorf("project config missing: %v", err)
	}
}
