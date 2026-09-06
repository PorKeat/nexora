package sync

import (
	"bytes"
	"fmt"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

const (
	orgID     = "00000000-0000-4000-8000-000000000001"
	projID    = "11111111-1111-4111-8111-111111111111"
	prodID    = "22222222-2222-4222-8222-222222222222"
	stagingID = "33333333-3333-4333-8333-333333333333"
)

var fixedNow = time.Date(2026, 12, 16, 12, 0, 0, 0, time.UTC)

func prodFixture() *fakeEnv {
	return &fakeEnv{
		ID: prodID, Name: "Production", Slug: "production",
		ProjectID: projID, ProjectName: "Acme Web", OrgID: orgID, Version: 3,
		Vars: map[string]api.SyncVariable{
			"APP_NAME":     {Key: "APP_NAME", Value: "Acme Web", IsSecret: false, ValueType: "STRING"},
			"DATABASE_URL": {Key: "DATABASE_URL", Value: "postgres://user:s3cretpw@db/acme", IsSecret: true, ValueType: "STRING"},
			"PORT":         {Key: "PORT", Value: "8080", IsSecret: false, ValueType: "STRING"},
		},
	}
}

func stagingFixture() *fakeEnv {
	return &fakeEnv{
		ID: stagingID, Name: "Staging", Slug: "staging",
		ProjectID: projID, ProjectName: "Acme Web", OrgID: orgID, Version: 1,
		Vars: map[string]api.SyncVariable{
			"APP_NAME": {Key: "APP_NAME", Value: "Acme Web Staging", IsSecret: false, ValueType: "STRING"},
			"DEBUG":    {Key: "DEBUG", Value: "true", IsSecret: false, ValueType: "STRING"},
		},
	}
}

func projectsFixture() []api.CLIProject {
	return []api.CLIProject{
		{
			ID: projID, Name: "Acme Web", Slug: "acme-web",
			OrganizationID: orgID, OrganizationName: "Acme Corp", Role: "ADMIN",
			Environments: []api.CLIEnvironment{
				{ID: prodID, Name: "Production", Slug: "production", Type: "PRODUCTION", AccessMode: "RESTRICTED", RevealPolicy: "ADMINS", Version: 3, VariableCount: 3, SecretCount: 1, CanPull: true, CanWrite: true, CanReveal: true, CanManage: true},
				{ID: stagingID, Name: "Staging", Slug: "staging", Type: "STAGING", AccessMode: "OPEN", RevealPolicy: "DEVELOPERS", Version: 1, VariableCount: 2, SecretCount: 0, CanPull: true, CanWrite: true, CanReveal: true, CanManage: false},
			},
		},
	}
}

func envHashMap(e *fakeEnv) string {
	values := make(map[string]string, len(e.Vars))
	for k, v := range e.Vars {
		values[k] = v.Value
	}
	return envpkg.HashMap(values)
}

// wholeEnvContent renders the local .env content a pull of e would write.
func wholeEnvContent(e *fakeEnv) string {
	values := make(map[string]string, len(e.Vars))
	secret := make(map[string]bool, len(e.Vars))
	for k, v := range e.Vars {
		values[k] = v.Value
		if v.IsSecret {
			secret[k] = true
		}
	}
	header := fmt.Sprintf("# Managed by Nexora — %s / %s (v%d)", e.ProjectName, e.Name, e.Version)
	return string(envpkg.FormatFile([]string{header}, values))
}

func exampleContent(e *fakeEnv) string {
	values := make(map[string]string, len(e.Vars))
	secret := make(map[string]bool, len(e.Vars))
	for k, v := range e.Vars {
		values[k] = v.Value
		if v.IsSecret {
			secret[k] = true
		}
	}
	header := fmt.Sprintf("# Managed by Nexora — %s / %s (v%d)", e.ProjectName, e.Name, e.Version)
	return string(envpkg.FormatExample([]string{header, exampleNote}, values, func(k string) bool { return secret[k] }))
}

// standardFixture builds a fake API with one project, Production (v3) and
// Staging (v1), plus a matching ProjectConfig bound to Production with local
// .env and .env.example files already synced at v3.
func standardFixture(t *testing.T) (*fakeServer, *config.ProjectConfig, string) {
	t.Helper()
	prod := prodFixture()
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prod, stagingFixture()})
	dir := t.TempDir()
	// Ensure the temp dir is not inside a git work tree so init/gitignore
	// behavior cannot touch a real repository.
	if root := FindGitRoot(dir); root != "" {
		t.Fatalf("temp dir %s is unexpectedly inside git repo %s", dir, root)
	}
	cfg := &config.ProjectConfig{
		ProjectID:       projID,
		ProjectName:     "Acme Web",
		ProjectSlug:     "acme-web",
		EnvironmentID:   prodID,
		EnvironmentName: "Production",
		EnvironmentSlug: "production",
		APIURL:          f.srv.URL,
		BaseVersion:     3,
		BaseETag:        "env-" + prodID + "-v3",
		BaseHash:        envHashMap(prod),
		LastSyncedAt:    "2026-12-15T09:00:00Z",
		File:            ".env",
		ExampleFile:     ".env.example",
	}
	if err := config.SaveProject(dir, cfg); err != nil {
		t.Fatalf("SaveProject: %v", err)
	}
	writeFile(t, envPath(dir), wholeEnvContent(prod))
	writeFile(t, examplePath(dir), exampleContent(prod))
	return f, cfg, dir
}

// testDeps builds Deps writing to a shared buffer.
func testDeps(f *fakeServer, dir string) (Deps, *bytes.Buffer) {
	buf := &bytes.Buffer{}
	return Deps{
		Client: f.client(),
		Dir:    dir,
		Now:    func() time.Time { return fixedNow },
		Stdout: buf,
		Stderr: buf,
	}, buf
}

func readFile(t *testing.T, path string) string {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read %s: %v", path, err)
	}
	return string(data)
}

func writeFile(t *testing.T, path, content string) {
	t.Helper()
	if err := os.WriteFile(path, []byte(content), 0o600); err != nil {
		t.Fatalf("write %s: %v", path, err)
	}
}

func filePerm(t *testing.T, path string) os.FileMode {
	t.Helper()
	info, err := os.Stat(path)
	if err != nil {
		t.Fatalf("stat %s: %v", path, err)
	}
	return info.Mode().Perm()
}

func envPath(dir string) string     { return filepath.Join(dir, ".env") }
func examplePath(dir string) string { return filepath.Join(dir, ".env.example") }

func reloadConfig(t *testing.T, dir string) *config.ProjectConfig {
	t.Helper()
	cfg, err := config.LoadProject(dir)
	if err != nil {
		t.Fatalf("LoadProject: %v", err)
	}
	return cfg
}

// lastRequest returns the most recent recorded request whose path ends with suffix.
func lastRequest(t *testing.T, f *fakeServer, method, suffix string) recordedRequest {
	t.Helper()
	reqs := f.allRequests()
	for i := len(reqs) - 1; i >= 0; i-- {
		if reqs[i].Method == method && len(reqs[i].Path) >= len(suffix) && reqs[i].Path[len(reqs[i].Path)-len(suffix):] == suffix {
			return reqs[i]
		}
	}
	t.Fatalf("no recorded %s request ending in %q", method, suffix)
	return recordedRequest{}
}
