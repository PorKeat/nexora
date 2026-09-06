package sync

import (
	"context"
	"os"
	"strings"
	"testing"

	envpkg "github.com/nexora/nexora/cli/internal/env"
)

func TestListEnvironments(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, out := testDeps(f, dir)
	res, err := ListEnvironments(context.Background(), deps, cfg)
	if err != nil {
		t.Fatalf("ListEnvironments: %v", err)
	}
	if res.Project == nil || res.Project.ID != projID || res.Current == nil || res.Current.ID != prodID {
		t.Errorf("result = %+v", res)
	}
	text := out.String()
	for _, want := range []string{
		"Current environment: Production (production)",
		prodID,
		"base v3",
		"Project: Acme Web (acme-web)",
		"Acme Corp",
		"role: ADMIN",
		"Production", "production", "v3", "RESTRICTED", "pull, write, reveal, manage",
		"Staging", "staging", "v1", "OPEN", "pull, write, reveal",
		"*",
	} {
		if !strings.Contains(text, want) {
			t.Errorf("list output missing %q:\n%s", want, text)
		}
	}
	// Only the current (Production) row is marked with '*' directly before the name.
	if !strings.Contains(text, "*\tProduction") && !strings.Contains(text, "*   Production") && !strings.Contains(text, "*  Production") {
		t.Errorf("current environment not marked:\n%s", text)
	}
	if strings.Contains(text, "s3cretpw") || strings.Contains(text, "postgres://") {
		t.Errorf("list output leaked values:\n%s", text)
	}
}

func TestSwitchAndPullReplacesCleanLocalFile(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, out := testDeps(f, dir)
	prodContent := readFile(t, envPath(dir))
	prodHash := envHashMap(prodFixture())

	res, err := SwitchEnvironment(context.Background(), deps, cfg, "STAGING", false)
	if err != nil {
		t.Fatalf("SwitchEnvironment: %v", err)
	}
	if !res.Changed || res.Environment.ID != stagingID {
		t.Errorf("result = %+v", res)
	}
	if cfg.EnvironmentID != stagingID || cfg.EnvironmentName != "Staging" || cfg.EnvironmentSlug != "staging" {
		t.Errorf("config environment = %+v", cfg)
	}
	if cfg.BaseVersion != 0 || cfg.BaseETag != "" || cfg.LastSyncedAt != "" {
		t.Errorf("baseline not reset: %+v", cfg)
	}
	if cfg.BaseHash != prodHash {
		t.Errorf("base_hash = %q, want hash of current local file %q", cfg.BaseHash, prodHash)
	}
	if got := readFile(t, envPath(dir)); got != prodContent {
		t.Error("switch modified the local env file")
	}
	if !strings.Contains(out.String(), "Switched to Staging (staging). Run 'nexora pull' to download this environment.") {
		t.Errorf("output = %q", out.String())
	}
	disk := reloadConfig(t, dir)
	if *disk != *cfg {
		t.Errorf("persisted config differs:\n disk %+v\n mem  %+v", *disk, *cfg)
	}

	// Pull after switch: local file is considered clean (matches base_hash), so
	// the pull replaces it with the new environment's values.
	out.Reset()
	pr, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err != nil {
		t.Fatalf("Pull after switch: %v", err)
	}
	if pr.UpToDate || pr.Version != 1 || pr.Variables != 2 || pr.Secrets != 0 {
		t.Errorf("pull result = %+v", pr)
	}
	stagingContent := readFile(t, envPath(dir))
	if !strings.Contains(stagingContent, "Staging (v1)") || !strings.Contains(stagingContent, "DEBUG=true") {
		t.Errorf("local file not replaced with staging values:\n%s", stagingContent)
	}
	if strings.Contains(stagingContent, "DATABASE_URL") || strings.Contains(stagingContent, "PORT") {
		t.Errorf("stale production keys remain after switch pull:\n%s", stagingContent)
	}
	if cfg.EnvironmentID != stagingID || cfg.BaseVersion != 1 || cfg.BaseETag != "env-"+stagingID+"-v1" || cfg.BaseHash != envHashMap(stagingFixture()) {
		t.Errorf("config after switch pull = %+v", cfg)
	}
	req := lastRequest(t, f, "GET", "/api/v1/sync/environments/"+stagingID)
	if got := req.Header.Get("If-None-Match"); got != `"env-`+stagingID+`-v0"` {
		t.Errorf("If-None-Match = %q, want computed v0 etag for new env", got)
	}

	// Switch back by name (case-insensitive), then pull production again.
	if _, err := SwitchEnvironment(context.Background(), deps, cfg, "Production", false); err != nil {
		t.Fatalf("switch back: %v", err)
	}
	if cfg.EnvironmentID != prodID || cfg.BaseVersion != 0 || cfg.BaseHash != envHashMap(stagingFixture()) {
		t.Errorf("config after switch back = %+v", cfg)
	}
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{}); err != nil {
		t.Fatalf("pull prod: %v", err)
	}
	if got := readFile(t, envPath(dir)); !strings.Contains(got, "DATABASE_URL=") || !strings.Contains(got, "PORT=8080") {
		t.Errorf("local file after switching back:\n%s", got)
	}
}

func TestSwitchSameEnvironmentIsNoop(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, out := testDeps(f, dir)
	res, err := SwitchEnvironment(context.Background(), deps, cfg, "production", false)
	if err != nil {
		t.Fatalf("SwitchEnvironment: %v", err)
	}
	if res.Changed {
		t.Errorf("same environment should be a no-op: %+v", res)
	}
	if !strings.Contains(out.String(), "Already on Production (production).") {
		t.Errorf("output = %q", out.String())
	}
	if cfg.BaseVersion != 3 || cfg.BaseETag != "env-"+prodID+"-v3" || cfg.BaseHash != envHashMap(prodFixture()) {
		t.Errorf("no-op switch reset baseline: %+v", cfg)
	}
}

func TestSwitchDirtyRefusedThenForce(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	dirtyContent := readFile(t, envPath(dir)) + "UNSYNCED=local-value\n"
	writeFile(t, envPath(dir), dirtyContent)

	_, err := SwitchEnvironment(context.Background(), deps, cfg, "staging", false)
	if err == nil {
		t.Fatal("expected dirty switch to fail without --force")
	}
	for _, want := range []string{"un-synced changes", "nexora push", "--force"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("error %q missing %q", err, want)
		}
	}
	if cfg.EnvironmentID != prodID || cfg.BaseVersion != 3 {
		t.Errorf("config changed by refused switch: %+v", cfg)
	}
	if readFile(t, envPath(dir)) != dirtyContent {
		t.Error("refused switch modified local file")
	}

	// With --force the switch succeeds and records the dirty file's current
	// hash as the baseline; the file itself is untouched.
	res, err := SwitchEnvironment(context.Background(), deps, cfg, "staging", true)
	if err != nil {
		t.Fatalf("forced switch: %v", err)
	}
	if !res.Changed || cfg.EnvironmentID != stagingID || cfg.BaseVersion != 0 || cfg.BaseETag != "" {
		t.Errorf("forced switch result=%+v cfg=%+v", res, cfg)
	}
	doc, perr := envpkg.Parse([]byte(dirtyContent))
	if perr != nil {
		t.Fatal(perr)
	}
	if cfg.BaseHash != envpkg.HashMap(doc.Values) {
		t.Errorf("base_hash = %q, want hash of current local file", cfg.BaseHash)
	}
	if readFile(t, envPath(dir)) != dirtyContent {
		t.Error("forced switch itself modified the local file")
	}
	// The subsequent plain pull replaces the file (--force explicitly allowed
	// discarding the unsynced local changes).
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{}); err != nil {
		t.Fatalf("pull after forced switch: %v", err)
	}
	if strings.Contains(readFile(t, envPath(dir)), "UNSYNCED") {
		t.Errorf("pull after forced switch kept old unsynced values:\n%s", readFile(t, envPath(dir)))
	}
}

func TestSwitchMalformedLocalFile(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	writeFile(t, envPath(dir), "NOT VALID LINE\n")

	_, err := SwitchEnvironment(context.Background(), deps, cfg, "staging", false)
	if err == nil || !strings.Contains(err.Error(), "could not be parsed") || !strings.Contains(err.Error(), "--force") {
		t.Fatalf("expected parse error, got %v", err)
	}
	if strings.Contains(err.Error(), "NOT VALID LINE") {
		t.Errorf("error leaked file content: %v", err)
	}
	if _, err := SwitchEnvironment(context.Background(), deps, cfg, "staging", true); err != nil {
		t.Fatalf("forced switch over malformed file: %v", err)
	}
	if cfg.EnvironmentID != stagingID || cfg.BaseHash != "" {
		t.Errorf("config = %+v", cfg)
	}
	// Plain pull refuses because the unreadable file is still there.
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{}); err == nil || !strings.Contains(err.Error(), "could not be parsed") {
		t.Fatalf("expected pull parse refusal, got %v", err)
	}
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{Force: true}); err != nil {
		t.Fatalf("forced pull: %v", err)
	}
	if !strings.Contains(readFile(t, envPath(dir)), "DEBUG=true") {
		t.Errorf("forced pull did not replace malformed file:\n%s", readFile(t, envPath(dir)))
	}
}

func TestSwitchUnknownEnvironmentListsChoices(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	_, err := SwitchEnvironment(context.Background(), deps, cfg, "qa", false)
	if err == nil {
		t.Fatal("expected not found error")
	}
	for _, want := range []string{`environment "qa" not found`, "Production (production)", "Staging (staging)"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("error %q missing %q", err, want)
		}
	}
	if cfg.EnvironmentID != prodID || cfg.BaseVersion != 3 {
		t.Errorf("config changed by failed switch: %+v", cfg)
	}
	// Match by environment id.
	if res, err := SwitchEnvironment(context.Background(), deps, cfg, stagingID, false); err != nil || res.Environment.ID != stagingID {
		t.Errorf("switch by id = %+v, %v", res, err)
	}
}

func TestResolveRunTargetDefaultEnvironment(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	beforeCfg := *cfg
	beforeEnv := readFile(t, envPath(dir))
	beforeExample := readFile(t, examplePath(dir))

	target, err := ResolveRunTarget(context.Background(), deps, cfg, "")
	if err != nil {
		t.Fatalf("ResolveRunTarget: %v", err)
	}
	if target.EnvironmentID != prodID || target.EnvironmentName != "Production" || target.Version != 3 {
		t.Errorf("target = %+v", target)
	}
	if target.Variables["APP_NAME"] != "Acme Web" || target.Variables["DATABASE_URL"] != "postgres://user:s3cretpw@db/acme" || target.Variables["PORT"] != "8080" {
		t.Errorf("variables = %#v", target.Variables)
	}
	if len(target.Variables) != 3 {
		t.Errorf("expected 3 variables, got %d", len(target.Variables))
	}
	if n := f.countRequests("GET", "/api/v1/cli/projects"); n != 0 {
		t.Errorf("default run should not need /cli/projects, got %d calls", n)
	}
	req := lastRequest(t, f, "GET", "/api/v1/sync/environments/"+prodID)
	if req.Header.Get("If-None-Match") != "" {
		t.Errorf("run must fetch unconditionally, got If-None-Match %q", req.Header.Get("If-None-Match"))
	}
	if *cfg != beforeCfg {
		t.Errorf("run modified config: %+v", cfg)
	}
	if readFile(t, envPath(dir)) != beforeEnv || readFile(t, examplePath(dir)) != beforeExample {
		t.Error("run modified local files")
	}
}

func TestResolveRunTargetOtherEnvironment(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	beforeCfg := *cfg
	syncProdRequestsBefore := f.countRequests("GET", "/api/v1/sync/environments/"+prodID)

	for _, query := range []string{"staging", "STAGING", "Staging", stagingID} {
		target, err := ResolveRunTarget(context.Background(), deps, cfg, query)
		if err != nil {
			t.Fatalf("ResolveRunTarget(%q): %v", query, err)
		}
		if target.EnvironmentID != stagingID || target.EnvironmentName != "Staging" || target.Version != 1 {
			t.Errorf("query %q target = %+v", query, target)
		}
		if target.Variables["APP_NAME"] != "Acme Web Staging" || target.Variables["DEBUG"] != "true" || len(target.Variables) != 2 {
			t.Errorf("query %q variables = %#v", query, target.Variables)
		}
	}
	if *cfg != beforeCfg {
		t.Errorf("run --env modified config: %+v", cfg)
	}
	if f.countRequests("GET", "/api/v1/sync/environments/"+prodID) != syncProdRequestsBefore {
		t.Error("run --env staging should not fetch the production environment")
	}
	if readFile(t, envPath(dir)) != wholeEnvContent(prodFixture()) {
		t.Error("run --env modified local .env")
	}
}

func TestResolveRunTargetErrors(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	_, err := ResolveRunTarget(context.Background(), deps, cfg, "qa")
	if err == nil {
		t.Fatal("expected unknown environment error")
	}
	for _, want := range []string{`environment "qa" not found`, "Production (production)", "Staging (staging)"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("error %q missing %q", err, want)
		}
	}
	if n := f.countRequests("GET", "/api/v1/sync/environments/"); n != 0 {
		t.Errorf("unknown run env should not fetch values, got %d GETs", n)
	}

	// Secret reveal forbidden on the target environment.
	prod := f.env(prodID)
	f.mu.Lock()
	prod.ForbidPull = true
	f.mu.Unlock()
	_, err = ResolveRunTarget(context.Background(), deps, cfg, "")
	if err == nil || !strings.Contains(err.Error(), "permission") {
		t.Fatalf("expected permission error, got %v", err)
	}
}

func TestResolveRunTargetProjectFallbackBySlug(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	// Even if the project id in the config is stale but the slug matches, the
	// project resolves.
	cfg.ProjectID = "stale-project-id"
	deps, _ := testDeps(f, dir)
	target, err := ResolveRunTarget(context.Background(), deps, cfg, "staging")
	if err != nil {
		t.Fatalf("ResolveRunTarget with slug fallback: %v", err)
	}
	if target.EnvironmentID != stagingID {
		t.Errorf("target = %+v", target)
	}
	if _, err := os.Stat(envPath(dir)); err != nil {
		t.Fatalf(".env missing: %v", err)
	}
}
