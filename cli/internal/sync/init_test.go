package sync

import (
	"context"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
)

func TestSelectProject(t *testing.T) {
	projects := projectsFixture()
	// Add a second project.
	other := api.CLIProject{ID: "p2", Name: "Other App", Slug: "other-app", OrganizationName: "Acme Corp", Role: "VIEWER", Environments: []api.CLIEnvironment{{ID: "e2", Name: "Dev", Slug: "dev"}}}
	two := append(append([]api.CLIProject{}, projects...), other)

	if _, err := SelectProject(two, ""); err == nil {
		t.Error("empty query with multiple projects should fail")
	} else {
		for _, want := range []string{"multiple projects available", "--project", "Acme Web (acme-web)", "Other App (other-app)"} {
			if !strings.Contains(err.Error(), want) {
				t.Errorf("error %q missing %q", err, want)
			}
		}
	}
	for _, q := range []string{"acme-web", "ACME-WEB", "Acme Web", projID, " acme-web "} {
		p, err := SelectProject(two, q)
		if err != nil {
			t.Errorf("SelectProject(%q): %v", q, err)
			continue
		}
		if p.ID != projID {
			t.Errorf("SelectProject(%q) = %s, want %s", q, p.ID, projID)
		}
	}
	if _, err := SelectProject(two, "nope"); err == nil || !strings.Contains(err.Error(), "not found") || !strings.Contains(err.Error(), "Acme Web (acme-web)") {
		t.Errorf("unknown project error = %v", err)
	}
	// Single project auto-selects.
	p, err := SelectProject(projects, "")
	if err != nil || p.ID != projID {
		t.Errorf("single auto-select = %+v, %v", p, err)
	}
	// No projects.
	if _, err := SelectProject(nil, ""); err == nil || !strings.Contains(err.Error(), "no projects available") {
		t.Errorf("empty list error = %v", err)
	}
	// Ambiguous names.
	dup := []api.CLIProject{
		{ID: "p1", Name: "Same", Slug: "same-one"},
		{ID: "p2", Name: "Same", Slug: "same-two"},
	}
	if _, err := SelectProject(dup, "Same"); err == nil || !strings.Contains(err.Error(), "ambiguous") {
		t.Errorf("ambiguous project error = %v", err)
	}
	if p, err := SelectProject(dup, "same-two"); err != nil || p.ID != "p2" {
		t.Errorf("slug disambiguation = %+v, %v", p, err)
	}
}

func TestSelectEnvironment(t *testing.T) {
	project := projectsFixture()[0]
	if _, err := SelectEnvironment(&project, ""); err == nil {
		t.Error("empty env with two environments should fail")
	} else {
		for _, want := range []string{"multiple environments available", "--env", "Production (production)", "Staging (staging)"} {
			if !strings.Contains(err.Error(), want) {
				t.Errorf("error %q missing %q", err, want)
			}
		}
	}
	for _, q := range []string{"staging", "STAGING", "Staging", stagingID} {
		e, err := SelectEnvironment(&project, q)
		if err != nil || e.ID != stagingID {
			t.Errorf("SelectEnvironment(%q) = %+v, %v", q, e, err)
		}
	}
	if _, err := SelectEnvironment(&project, "qa"); err == nil || !strings.Contains(err.Error(), "not found in project Acme Web") || !strings.Contains(err.Error(), "Production (production)") {
		t.Errorf("unknown env error = %v", err)
	}
	single := api.CLIProject{ID: "p", Name: "P", Environments: []api.CLIEnvironment{{ID: "e", Name: "Only", Slug: "only"}}}
	if e, err := SelectEnvironment(&single, ""); err != nil || e.ID != "e" {
		t.Errorf("single env auto-select = %+v, %v", e, err)
	}
	empty := api.CLIProject{ID: "p", Name: "P"}
	if _, err := SelectEnvironment(&empty, ""); err == nil || !strings.Contains(err.Error(), "no accessible environments") {
		t.Errorf("no envs error = %v", err)
	}
	if _, err := MatchEnvironment(project.Environments, "nope"); err == nil || !strings.Contains(err.Error(), "Available:") {
		t.Errorf("MatchEnvironment unknown error = %v", err)
	}
	if e, err := MatchEnvironment(project.Environments, "STAGING"); err != nil || e.ID != stagingID {
		t.Errorf("MatchEnvironment STAGING = %+v, %v", e, err)
	}
}

func TestInitFreshPull(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := t.TempDir()
	deps, out := testDeps(f, dir)
	res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "staging"})
	if err != nil {
		t.Fatalf("Init: %v", err)
	}
	cfg := res.Config
	if cfg.ProjectID != projID || cfg.EnvironmentID != stagingID || cfg.File != ".env" || cfg.ExampleFile != ".env.example" {
		t.Errorf("config = %+v", cfg)
	}
	if cfg.APIURL != f.srv.URL || cfg.BaseVersion != 1 || cfg.BaseETag != "env-"+stagingID+"-v1" || cfg.BaseHash != envHashMap(stagingFixture()) {
		t.Errorf("config baseline = %+v", cfg)
	}
	if res.Pull == nil || res.Pull.Version != 1 || res.LeftExisting || res.NoPull {
		t.Errorf("result = %+v", res)
	}
	disk := reloadConfig(t, dir)
	if *disk != *cfg {
		t.Errorf("persisted config:\n disk %+v\n mem  %+v", *disk, *cfg)
	}
	if runtime.GOOS != "windows" && filePerm(t, filepath.Join(dir, ".nexora.json")) != 0o644 {
		t.Errorf(".nexora.json mode = %o, want 644", filePerm(t, filepath.Join(dir, ".nexora.json")))
	}
	envText := readFile(t, envPath(dir))
	for _, want := range []string{"# Managed by Nexora — Acme Web / Staging (v1)", "APP_NAME=\"Acme Web Staging\"", "DEBUG=true"} {
		if !strings.Contains(envText, want) {
			t.Errorf(".env missing %q:\n%s", want, envText)
		}
	}
	if strings.Contains(envText, "DATABASE_URL") {
		t.Errorf(".env contains variables from the previous environment:\n%s", envText)
	}
	example := readFile(t, examplePath(dir))
	if !strings.Contains(example, "DEBUG=true") || !strings.Contains(example, "APP_NAME=\"Acme Web Staging\"") {
		t.Errorf(".env.example:\n%s", example)
	}
	if res.Gitignore.GitRepo {
		t.Errorf("temp dir unexpectedly treated as git repo: %+v", res.Gitignore)
	}
	if _, err := os.Stat(filepath.Join(dir, ".gitignore")); !os.IsNotExist(err) {
		t.Errorf(".gitignore should not be created outside a git repo")
	}
	for _, want := range []string{
		"Initialized Nexora project:",
		"Organization:", "Acme Corp",
		"Project:", "Acme Web (acme-web)", projID,
		"Environment:", "Staging (staging)", stagingID,
		"Config:", ".nexora.json",
		"Env file:", ".env",
		"Example file:", ".env.example",
		"Gitignore:", "not a git repository",
		"Pulled Staging v1 (2 variables, 0 secrets) -> .env",
	} {
		if !strings.Contains(out.String(), want) {
			t.Errorf("init output missing %q:\n%s", want, out.String())
		}
	}
}

func TestInitAutoSelectSingle(t *testing.T) {
	oneProject := []api.CLIProject{{
		ID: projID, Name: "Acme Web", Slug: "acme-web", OrganizationID: orgID, OrganizationName: "Acme Corp", Role: "ADMIN",
		Environments: []api.CLIEnvironment{{ID: stagingID, Name: "Staging", Slug: "staging"}},
	}}
	f := newFakeServer(t, oneProject, []*fakeEnv{stagingFixture()})
	dir := t.TempDir()
	deps, _ := testDeps(f, dir)
	res, err := Init(context.Background(), deps, InitOptions{})
	if err != nil {
		t.Fatalf("Init auto-select: %v", err)
	}
	if res.Config.ProjectID != projID || res.Config.EnvironmentID != stagingID {
		t.Errorf("selected = %+v", res.Config)
	}
}

func TestInitExistingEnvLeftUntouchedThenResolved(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := t.TempDir()
	writeFile(t, envPath(dir), "MY_LOCAL=1\n")
	deps, out := testDeps(f, dir)

	res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production"})
	if err != nil {
		t.Fatalf("Init: %v", err)
	}
	cfg := res.Config
	if !res.LeftExisting || res.Pull != nil {
		t.Errorf("result flags = %+v", res)
	}
	if cfg.BaseVersion != 0 || cfg.BaseETag != "" || cfg.BaseHash != "" || cfg.LastSyncedAt != "" {
		t.Errorf("baseline must be empty when existing env is left untouched: %+v", cfg)
	}
	if readFile(t, envPath(dir)) != "MY_LOCAL=1\n" {
		t.Error("existing .env was modified by init")
	}
	if n := f.countRequests("GET", "/api/v1/sync/environments/"+prodID); n != 0 {
		t.Errorf("init called pull despite existing .env, GET count = %d", n)
	}
	wantMsg := "Existing .env left untouched. Run `nexora diff`, then `nexora pull --force` to overwrite or `nexora push` to upload your changes."
	if !strings.Contains(out.String(), wantMsg) {
		t.Errorf("init output missing untouched message:\n%s", out.String())
	}
	if _, err := os.Stat(envPath(dir) + ".example"); !os.IsNotExist(err) {
		// example file must not be created when no pull ran
		if _, err := os.Stat(examplePath(dir)); !os.IsNotExist(err) {
			t.Error(".env.example should not be created when init skips pull")
		}
	}
	disk := reloadConfig(t, dir)
	if disk.BaseVersion != 0 || disk.BaseHash != "" || disk.BaseETag != "" {
		t.Errorf("persisted config must keep empty baseline: %+v", disk)
	}

	// Pushing as-is is rejected as a conflict because remote is at v3 > base 0.
	_, err = Push(context.Background(), deps, cfg, PushOptions{Yes: true})
	if err == nil || !strings.Contains(err.Error(), "version conflict") || !strings.Contains(err.Error(), "local base is v0") || !strings.Contains(err.Error(), "server is v3") {
		t.Fatalf("expected push conflict, got %v", err)
	}
	if readFile(t, envPath(dir)) != "MY_LOCAL=1\n" {
		t.Error("push conflict modified local file")
	}

	// Diff works against the untouched file.
	outcome, err := Diff(context.Background(), deps, cfg)
	if err != nil {
		t.Fatalf("Diff: %v", err)
	}
	if outcome.ShortCircuited || outcome.LocalMissing {
		t.Errorf("diff outcome = %+v", outcome)
	}
	// MY_LOCAL is local-only; all three remote vars are remote-only.
	if outcome.Result.Added != 1 || outcome.Result.Removed != 3 || outcome.Result.Modified != 0 {
		t.Errorf("diff counts = +%d ~%d -%d", outcome.Result.Added, outcome.Result.Modified, outcome.Result.Removed)
	}

	// Pull without force refuses to overwrite the unsynced file.
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{}); err == nil || !strings.Contains(err.Error(), "un-synced changes") {
		t.Fatalf("expected pull refusal, got %v", err)
	}
	// Pull --force overwrites and establishes baseline v3.
	res2, err := Pull(context.Background(), deps, cfg, PullOptions{Force: true})
	if err != nil {
		t.Fatalf("forced pull: %v", err)
	}
	if res2.Version != 3 || cfg.BaseVersion != 3 || strings.Contains(readFile(t, envPath(dir)), "MY_LOCAL") {
		t.Errorf("forced pull did not overwrite: res=%+v cfg=%+v", res2, cfg)
	}
}

func TestInitForceReinitialize(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := t.TempDir()
	deps, _ := testDeps(f, dir)
	first, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production"})
	if err != nil {
		t.Fatalf("first init: %v", err)
	}
	// Local edit and remote advance.
	writeFile(t, envPath(dir), "LOCAL=edited\n")
	f.mu.Lock()
	prod := f.envs[prodID]
	prod.Version = 4
	prod.Vars["PORT"] = api.SyncVariable{Key: "PORT", Value: "7070", IsSecret: false, ValueType: "STRING"}
	f.mu.Unlock()

	// Re-init without --force is refused.
	_, err = Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production"})
	if err == nil || !strings.Contains(err.Error(), "already initialized") || !strings.Contains(err.Error(), "init --force") {
		t.Fatalf("re-init without force error = %v", err)
	}
	disk := reloadConfig(t, dir)
	if disk.BaseVersion != 3 || disk.BaseETag != first.Config.BaseETag {
		t.Errorf("config changed by refused re-init: %+v", disk)
	}
	if readFile(t, envPath(dir)) != "LOCAL=edited\n" {
		t.Error("local file changed by refused re-init")
	}

	// With --force the env file is overwritten by the initial pull.
	res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "staging", Force: true})
	if err != nil {
		t.Fatalf("forced re-init: %v", err)
	}
	if res.Config.EnvironmentID != stagingID || res.Config.BaseVersion != 1 || res.LeftExisting {
		t.Errorf("forced re-init result = %+v", res)
	}
	content := readFile(t, envPath(dir))
	if strings.Contains(content, "LOCAL=edited") || !strings.Contains(content, "DEBUG=true") || !strings.Contains(content, "Staging (v1)") {
		t.Errorf("forced re-init did not overwrite local file:\n%s", content)
	}
}

func TestInitNoPullAndCustomFile(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := t.TempDir()
	if err := os.Mkdir(filepath.Join(dir, "config"), 0o755); err != nil {
		t.Fatal(err)
	}
	deps, out := testDeps(f, dir)
	res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production", File: "config/.env", NoPull: true})
	if err != nil {
		t.Fatalf("Init: %v", err)
	}
	cfg := res.Config
	if cfg.File != "config/.env" || cfg.ExampleFile != "config/.env.example" {
		t.Errorf("file fields = %q / %q", cfg.File, cfg.ExampleFile)
	}
	if !res.NoPull || res.Pull != nil || res.LeftExisting {
		t.Errorf("result = %+v", res)
	}
	if cfg.BaseVersion != 0 || cfg.BaseHash != "" || cfg.BaseETag != "" {
		t.Errorf("baseline should be empty with --no-pull: %+v", cfg)
	}
	if n := f.countRequests("GET", "/api/v1/sync/environments/"+prodID); n != 0 {
		t.Errorf("--no-pull must not fetch environment, got %d", n)
	}
	if !strings.Contains(out.String(), "Skipped pull (--no-pull)") {
		t.Errorf("output = %q", out.String())
	}
	if _, err := os.Stat(envPath(dir)); !os.IsNotExist(err) {
		t.Error(".env created despite --no-pull")
	}
	// A later pull downloads into the configured subdirectory.
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{}); err != nil {
		t.Fatalf("Pull after --no-pull: %v", err)
	}
	if !strings.Contains(readFile(t, filepath.Join(dir, "config", ".env")), "PORT=8080") {
		t.Error("pull did not write config/.env")
	}
	if !strings.Contains(readFile(t, filepath.Join(dir, "config", ".env.example")), "DATABASE_URL=\n") {
		t.Error("pull did not write config/.env.example")
	}
	if _, err := os.Stat(envPath(dir)); !os.IsNotExist(err) {
		t.Error("pull wrote default .env instead of configured file")
	}
}

func TestInitValidatesFileFlag(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	for _, bad := range []string{"/abs/.env", "../escape.env", "..", ".", "dir/"} {
		dir := t.TempDir()
		deps, _ := testDeps(f, dir)
		_, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production", File: bad, NoPull: true})
		if err == nil || !strings.Contains(err.Error(), "--file") {
			t.Errorf("Init with --file %q error = %v", bad, err)
		}
		if config.ProjectExists(dir) {
			t.Errorf("config written despite invalid --file %q", bad)
		}
	}
}

func TestInitSelectionErrorsListChoices(t *testing.T) {
	other := api.CLIProject{ID: "p2", Name: "Other App", Slug: "other-app", OrganizationName: "Acme Corp", Role: "VIEWER"}
	f := newFakeServer(t, append(projectsFixture(), other), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := t.TempDir()
	deps, _ := testDeps(f, dir)

	_, err := Init(context.Background(), deps, InitOptions{})
	if err == nil || !strings.Contains(err.Error(), "multiple projects available") || !strings.Contains(err.Error(), "Other App (other-app)") {
		t.Errorf("ambiguous project error = %v", err)
	}
	_, err = Init(context.Background(), deps, InitOptions{Project: "acme-web"})
	if err == nil || !strings.Contains(err.Error(), "multiple environments available") || !strings.Contains(err.Error(), "Staging (staging)") {
		t.Errorf("ambiguous env error = %v", err)
	}
	_, err = Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "qa"})
	if err == nil || !strings.Contains(err.Error(), "not found in project Acme Web") {
		t.Errorf("bad env error = %v", err)
	}
	if config.ProjectExists(dir) {
		t.Error("config written despite selection error")
	}
	if n := f.countRequests("GET", "/api/v1/sync/"); n != 0 {
		t.Errorf("sync endpoint called despite selection error: %d", n)
	}
}

func setupGitDir(t *testing.T) string {
	t.Helper()
	dir := t.TempDir()
	if err := os.Mkdir(filepath.Join(dir, ".git"), 0o755); err != nil {
		t.Fatal(err)
	}
	return dir
}

func TestInitGitignoreCreatesBlock(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := setupGitDir(t)
	deps, _ := testDeps(f, dir)
	res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production", NoPull: true})
	if err != nil {
		t.Fatalf("Init: %v", err)
	}
	gi := res.Gitignore
	if !gi.GitRepo || !gi.Changed || gi.Covered || gi.Path != filepath.Join(dir, ".gitignore") {
		t.Errorf("gitignore result = %+v", gi)
	}
	content := readFile(t, filepath.Join(dir, ".gitignore"))
	for _, want := range []string{".env\n", ".env.*\n", "!.env.example\n"} {
		if !strings.Contains(content, want) {
			t.Errorf(".gitignore missing %q:\n%s", want, content)
		}
	}
	if strings.Contains(content, ".nexora.json") {
		t.Errorf(".gitignore must not ignore .nexora.json:\n%s", content)
	}
	if runtime.GOOS != "windows" && filePerm(t, filepath.Join(dir, ".gitignore")) != 0o644 {
		t.Errorf(".gitignore mode = %o, want 644", filePerm(t, filepath.Join(dir, ".gitignore")))
	}
}

func TestInitGitignoreAppendsToExisting(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := setupGitDir(t)
	// Existing file without trailing newline.
	writeFile(t, filepath.Join(dir, ".gitignore"), "node_modules/")
	deps, _ := testDeps(f, dir)
	res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production", NoPull: true})
	if err != nil {
		t.Fatalf("Init: %v", err)
	}
	if !res.Gitignore.Changed || res.Gitignore.Covered {
		t.Errorf("gitignore result = %+v", res.Gitignore)
	}
	content := readFile(t, filepath.Join(dir, ".gitignore"))
	if !strings.HasPrefix(content, "node_modules/\n\n# Nexora") {
		t.Errorf("existing content not preserved/separated:\n%q", content)
	}
	if !strings.Contains(content, "\n.env\n") || !strings.Contains(content, "\n.env.*\n") || !strings.Contains(content, "\n!.env.example\n") {
		t.Errorf("block missing:\n%s", content)
	}
}

func TestInitGitignoreAlreadyCovered(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	for _, existing := range []string{".env\n.env.*\n!.env.example\n", "node_modules/\n.env\n", "/.env\n", ".env*\n"} {
		dir := setupGitDir(t)
		writeFile(t, filepath.Join(dir, ".gitignore"), existing)
		deps, _ := testDeps(f, dir)
		res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production", NoPull: true})
		if err != nil {
			t.Fatalf("Init: %v", err)
		}
		if !res.Gitignore.GitRepo || !res.Gitignore.Covered || res.Gitignore.Changed {
			t.Errorf("existing %q -> gitignore result %+v", existing, res.Gitignore)
		}
		if got := readFile(t, filepath.Join(dir, ".gitignore")); got != existing {
			t.Errorf("covered .gitignore was modified: %q -> %q", existing, got)
		}
	}
}

func TestInitGitignoreNestedProjectUsesRepoRoot(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	root := setupGitDir(t)
	projDir := filepath.Join(root, "services", "web")
	if err := os.MkdirAll(projDir, 0o755); err != nil {
		t.Fatal(err)
	}
	deps, _ := testDeps(f, projDir)
	res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production", NoPull: true})
	if err != nil {
		t.Fatalf("Init: %v", err)
	}
	if res.Gitignore.Path != filepath.Join(root, ".gitignore") || !res.Gitignore.Changed {
		t.Errorf("gitignore result = %+v", res.Gitignore)
	}
	if _, err := os.Stat(filepath.Join(projDir, ".gitignore")); !os.IsNotExist(err) {
		t.Error(".gitignore created in project subdirectory instead of repo root")
	}
	if !strings.Contains(readFile(t, filepath.Join(root, ".gitignore")), "!.env.example") {
		t.Error("repo root .gitignore not updated")
	}
}

func TestInitNoGitignoreFlag(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := setupGitDir(t)
	deps, out := testDeps(f, dir)
	res, err := Init(context.Background(), deps, InitOptions{Project: "acme-web", Env: "production", NoPull: true, NoGitignore: true})
	if err != nil {
		t.Fatalf("Init: %v", err)
	}
	if res.Gitignore.GitRepo || res.Gitignore.Changed {
		t.Errorf("gitignore touched despite --no-gitignore: %+v", res.Gitignore)
	}
	if _, err := os.Stat(filepath.Join(dir, ".gitignore")); !os.IsNotExist(err) {
		t.Error(".gitignore created despite --no-gitignore")
	}
	if !strings.Contains(out.String(), "skipped (--no-gitignore)") {
		t.Errorf("output = %q", out.String())
	}
}
