package sync

import (
	"context"
	"errors"
	"os"
	"runtime"
	"strings"
	"testing"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

func TestPullFreshWritesFilesAndBaseline(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := t.TempDir()
	cfg := &config.ProjectConfig{
		ProjectID: projID, ProjectName: "Acme Web", ProjectSlug: "acme-web",
		EnvironmentID: prodID, EnvironmentName: "Production", EnvironmentSlug: "production",
		APIURL: f.srv.URL, File: ".env", ExampleFile: ".env.example",
	}
	if err := config.SaveProject(dir, cfg); err != nil {
		t.Fatal(err)
	}
	deps, out := testDeps(f, dir)

	res, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err != nil {
		t.Fatalf("Pull: %v", err)
	}
	if res.UpToDate || res.Version != 3 || res.Variables != 3 || res.Secrets != 1 || res.File != ".env" {
		t.Errorf("result = %+v", res)
	}
	if want := "Pulled Production v3 (3 variables, 1 secrets) -> .env\n"; !strings.Contains(out.String(), want) {
		t.Errorf("output %q missing %q", out.String(), want)
	}

	envContent := readFile(t, envPath(dir))
	wantEnv := "# Managed by Nexora — Acme Web / Production (v3)\n" +
		"APP_NAME=\"Acme Web\"\n" +
		"DATABASE_URL=postgres://user:s3cretpw@db/acme\n" +
		"PORT=8080\n"
	if envContent != wantEnv {
		t.Errorf(".env content:\n%s\nwant:\n%s", envContent, wantEnv)
	}
	example := readFile(t, examplePath(dir))
	for _, want := range []string{
		"# Managed by Nexora — Acme Web / Production (v3)\n",
		"APP_NAME=\"Acme Web\"\n",
		"DATABASE_URL=\n",
		"PORT=8080\n",
	} {
		if !strings.Contains(example, want) {
			t.Errorf(".env.example missing %q:\n%s", want, example)
		}
	}
	if strings.Contains(example, "s3cretpw") {
		t.Errorf(".env.example leaked secret value:\n%s", example)
	}
	if runtime.GOOS != "windows" {
		if perm := filePerm(t, envPath(dir)); perm != 0o600 {
			t.Errorf(".env mode = %o, want 600", perm)
		}
		if perm := filePerm(t, examplePath(dir)); perm != 0o644 {
			t.Errorf(".env.example mode = %o, want 644", perm)
		}
	}

	if cfg.BaseVersion != 3 || cfg.BaseETag != "env-"+prodID+"-v3" {
		t.Errorf("baseline version/etag = %d / %q", cfg.BaseVersion, cfg.BaseETag)
	}
	if cfg.BaseHash != envHashMap(prodFixture()) {
		t.Errorf("base_hash = %q, want %q", cfg.BaseHash, envHashMap(prodFixture()))
	}
	if cfg.LastSyncedAt != "2026-12-16T12:00:00Z" {
		t.Errorf("last_synced_at = %q", cfg.LastSyncedAt)
	}
	disk := reloadConfig(t, dir)
	if *disk != *cfg {
		t.Errorf("saved config differs from in-memory config:\n disk %+v\n mem  %+v", *disk, *cfg)
	}
	// First pull must send a computed If-None-Match based on base version 0.
	req := lastRequest(t, f, "GET", "/api/v1/sync/environments/"+prodID)
	if got := req.Header.Get("If-None-Match"); got != `"env-`+prodID+`-v0"` {
		t.Errorf("If-None-Match = %q", got)
	}
}

func TestPullSecondTimeGets304(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, out := testDeps(f, dir)

	res, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err != nil {
		t.Fatalf("Pull: %v", err)
	}
	if !res.UpToDate || res.Version != 3 {
		t.Errorf("result = %+v", res)
	}
	if !strings.Contains(out.String(), "Already up to date (v3)") {
		t.Errorf("output = %q", out.String())
	}
	req := lastRequest(t, f, "GET", "/api/v1/sync/environments/"+prodID)
	if got := req.Header.Get("If-None-Match"); got != `"env-`+prodID+`-v3"` {
		t.Errorf("If-None-Match = %q, want stored base etag quoted", got)
	}
	if cfg.BaseVersion != 3 {
		t.Errorf("config changed on 304: %+v", cfg)
	}
}

func TestPullDirtyRefusedThenForceOverwrites(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	// Local edit (unsynced local change).
	writeFile(t, envPath(dir), "APP_NAME=\"Local Edit\"\nLOCAL_ONLY=1\n")
	before := readFile(t, envPath(dir))

	_, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err == nil {
		t.Fatal("expected dirty pull to fail without --force")
	}
	for _, want := range []string{"un-synced changes", "nexora diff", "nexora push", "nexora pull --force"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("error %q missing %q", err, want)
		}
	}
	if f.countRequests("GET", "/api/v1/sync/environments/"+prodID) != 0 {
		t.Errorf("dirty pull without force must not contact the server")
	}
	if readFile(t, envPath(dir)) != before {
		t.Errorf("local file modified by refused pull")
	}
	if cfg.BaseVersion != 3 || cfg.BaseHash != envHashMap(prodFixture()) {
		t.Errorf("config mutated by refused pull: %+v", cfg)
	}

	// Remote advances to v4.
	env := f.env(prodID)
	f.mu.Lock()
	env.Version = 4
	env.Vars["APP_NAME"] = api.SyncVariable{Key: "APP_NAME", Value: "Acme Web", IsSecret: false, ValueType: "STRING"}
	env.Vars["PORT"] = api.SyncVariable{Key: "PORT", Value: "9090", IsSecret: false, ValueType: "STRING"}
	f.mu.Unlock()

	res, err := Pull(context.Background(), deps, cfg, PullOptions{Force: true})
	if err != nil {
		t.Fatalf("forced Pull: %v", err)
	}
	if res.Version != 4 || res.UpToDate {
		t.Errorf("result = %+v", res)
	}
	got := readFile(t, envPath(dir))
	if strings.Contains(got, "LOCAL_ONLY") || !strings.Contains(got, "PORT=9090") || !strings.Contains(got, "(v4)") {
		t.Errorf("forced pull did not overwrite local file:\n%s", got)
	}
	if cfg.BaseVersion != 4 || cfg.BaseETag != "env-"+prodID+"-v4" || cfg.BaseHash != envHashMap(env) {
		t.Errorf("baseline not updated after forced pull: %+v", cfg)
	}
	// The forced pull sent the old base etag; server was at v4 so it returned 200.
	req := lastRequest(t, f, "GET", "/api/v1/sync/environments/"+prodID)
	if got := req.Header.Get("If-None-Match"); got != `"env-`+prodID+`-v3"` {
		t.Errorf("If-None-Match = %q", got)
	}
}

func TestPullExistingFileWithoutBaselineIsProtected(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := t.TempDir()
	cfg := &config.ProjectConfig{
		ProjectID: projID, ProjectName: "Acme Web", ProjectSlug: "acme-web",
		EnvironmentID: prodID, EnvironmentName: "Production", EnvironmentSlug: "production",
		APIURL: f.srv.URL, File: ".env", ExampleFile: ".env.example",
		// base_version=0, base_etag="", base_hash="" — unsynced state from init.
	}
	if err := config.SaveProject(dir, cfg); err != nil {
		t.Fatal(err)
	}
	writeFile(t, envPath(dir), "MY_LOCAL=keep-me\n")
	deps, _ := testDeps(f, dir)

	_, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err == nil || !strings.Contains(err.Error(), "un-synced changes") {
		t.Fatalf("expected unsynced error, got %v", err)
	}
	if readFile(t, envPath(dir)) != "MY_LOCAL=keep-me\n" {
		t.Error("existing local file was overwritten without --force")
	}
	if f.countRequests("GET", "/api/v1/sync/environments/"+prodID) != 0 {
		t.Error("server contacted despite dirty local file")
	}
	// With --force the initial pull overwrites and records baseline v3.
	res, err := Pull(context.Background(), deps, cfg, PullOptions{Force: true})
	if err != nil {
		t.Fatalf("forced Pull: %v", err)
	}
	if res.Version != 3 || cfg.BaseVersion != 3 || cfg.BaseHash != envHashMap(prodFixture()) {
		t.Errorf("result=%+v cfg=%+v", res, cfg)
	}
	if strings.Contains(readFile(t, envPath(dir)), "MY_LOCAL") {
		t.Error("forced pull did not overwrite local file")
	}
	req := lastRequest(t, f, "GET", "/api/v1/sync/environments/"+prodID)
	if got := req.Header.Get("If-None-Match"); got != `"env-`+prodID+`-v0"` {
		t.Errorf("If-None-Match = %q, want computed v0 etag", got)
	}
}

func TestPullMissingFileFallsBackAfter304(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	// Fresh clone: config on disk says v3/etag v3, but no local .env.
	if err := os.Remove(envPath(dir)); err != nil {
		t.Fatal(err)
	}
	deps, _ := testDeps(f, dir)
	res, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err != nil {
		t.Fatalf("Pull: %v", err)
	}
	if res.Version != 3 || res.UpToDate {
		t.Errorf("result = %+v", res)
	}
	reqs := f.allRequests()
	var got []recordedRequest
	for _, r := range reqs {
		if r.Method == "GET" && r.Path == "/api/v1/sync/environments/"+prodID {
			got = append(got, r)
		}
	}
	if len(got) != 2 {
		t.Fatalf("expected 2 GETs (conditional 304 + unconditional fallback), got %d", len(got))
	}
	if got[0].Header.Get("If-None-Match") != `"env-`+prodID+`-v3"` {
		t.Errorf("first If-None-Match = %q", got[0].Header.Get("If-None-Match"))
	}
	if got[1].Header.Get("If-None-Match") != "" {
		t.Errorf("fallback GET should omit If-None-Match, got %q", got[1].Header.Get("If-None-Match"))
	}
	if !strings.Contains(readFile(t, envPath(dir)), "DATABASE_URL=") {
		t.Errorf(".env not written after fallback:\n%s", readFile(t, envPath(dir)))
	}
}

func TestPullAfterSwitchToEmptyEnvironmentMaterializes(t *testing.T) {
	stagingEmpty := &fakeEnv{
		ID: stagingID, Name: "Staging", Slug: "staging",
		ProjectID: projID, ProjectName: "Acme Web", OrgID: orgID, Version: 0,
		Vars: map[string]api.SyncVariable{},
	}
	prod := prodFixture()
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prod, stagingEmpty})
	dir := t.TempDir()
	cfg := &config.ProjectConfig{
		ProjectID: projID, ProjectName: "Acme Web", ProjectSlug: "acme-web",
		EnvironmentID: prodID, EnvironmentName: "Production", EnvironmentSlug: "production",
		APIURL: f.srv.URL, BaseVersion: 3, BaseETag: "env-" + prodID + "-v3",
		BaseHash: envHashMap(prod), File: ".env", ExampleFile: ".env.example",
	}
	if err := config.SaveProject(dir, cfg); err != nil {
		t.Fatal(err)
	}
	writeFile(t, envPath(dir), wholeEnvContent(prod))
	deps, out := testDeps(f, dir)

	if _, err := SwitchEnvironment(context.Background(), deps, cfg, "staging", false); err != nil {
		t.Fatalf("switch: %v", err)
	}
	if cfg.BaseVersion != 0 || cfg.BaseETag != "" || cfg.BaseHash != envHashMap(prod) {
		t.Fatalf("config after switch = %+v", cfg)
	}
	out.Reset()
	res, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err != nil {
		t.Fatalf("Pull after switch to empty env: %v", err)
	}
	if res.UpToDate || res.Version != 0 || res.Variables != 0 {
		t.Errorf("result = %+v", res)
	}
	if !strings.Contains(out.String(), "Pulled Staging v0 (0 variables, 0 secrets) -> .env") {
		t.Errorf("output = %q", out.String())
	}
	// The old environment's values must be gone: the remote is empty.
	got := readFile(t, envPath(dir))
	if want := "# Managed by Nexora — Acme Web / Staging (v0)\n"; got != want {
		t.Errorf(".env after pull = %q, want %q", got, want)
	}
	if cfg.BaseVersion != 0 || cfg.BaseETag != "env-"+stagingID+"-v0" || cfg.BaseHash != envHashMap(stagingEmpty) {
		t.Errorf("baseline after pull = %+v", cfg)
	}
	// First GET was conditional (304), second unconditional (materialize).
	if n := f.countRequests("GET", "/api/v1/sync/environments/"+stagingID); n != 2 {
		t.Errorf("staging GET count = %d, want 2", n)
	}
	// Now a confirmed etag is stored, so the next pull short-circuits with 304.
	out.Reset()
	res, err = Pull(context.Background(), deps, cfg, PullOptions{})
	if err != nil {
		t.Fatalf("second Pull: %v", err)
	}
	if !res.UpToDate || !strings.Contains(out.String(), "Already up to date (v0)") {
		t.Errorf("second pull = %+v, output %q", res, out.String())
	}
	if n := f.countRequests("GET", "/api/v1/sync/environments/"+stagingID); n != 3 {
		t.Errorf("staging GET count after second pull = %d, want 3", n)
	}
}

func TestPullForceUnsyncedFileAgainstEmptyRemote(t *testing.T) {
	stagingEmpty := &fakeEnv{
		ID: stagingID, Name: "Staging", Slug: "staging",
		ProjectID: projID, ProjectName: "Acme Web", OrgID: orgID, Version: 0,
		Vars: map[string]api.SyncVariable{},
	}
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingEmpty})
	dir := t.TempDir()
	cfg := &config.ProjectConfig{
		ProjectID: projID, ProjectName: "Acme Web", ProjectSlug: "acme-web",
		EnvironmentID: stagingID, EnvironmentName: "Staging", EnvironmentSlug: "staging",
		APIURL: f.srv.URL, File: ".env", ExampleFile: ".env.example",
	}
	if err := config.SaveProject(dir, cfg); err != nil {
		t.Fatal(err)
	}
	writeFile(t, envPath(dir), "LOCAL=keep\n")
	deps, _ := testDeps(f, dir)
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{}); err == nil || !strings.Contains(err.Error(), "un-synced changes") {
		t.Fatalf("expected refusal, got %v", err)
	}
	res, err := Pull(context.Background(), deps, cfg, PullOptions{Force: true})
	if err != nil {
		t.Fatalf("forced pull against empty remote: %v", err)
	}
	if res.UpToDate || res.Version != 0 {
		t.Errorf("result = %+v", res)
	}
	if strings.Contains(readFile(t, envPath(dir)), "LOCAL") {
		t.Errorf("local file not replaced by empty remote:\n%s", readFile(t, envPath(dir)))
	}
	if cfg.BaseETag != "env-"+stagingID+"-v0" || cfg.BaseHash != envHashMap(stagingEmpty) {
		t.Errorf("config = %+v", cfg)
	}
}

func TestPullSecretRevealForbidden(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	prod := f.env(prodID)
	f.mu.Lock()
	prod.ForbidPull = true
	f.mu.Unlock()
	deps, _ := testDeps(f, dir)
	writeFile(t, envPath(dir), "LOCAL=1\n") // dirty, force to reach server
	_, err := Pull(context.Background(), deps, cfg, PullOptions{Force: true})
	if err == nil {
		t.Fatal("expected 403 error")
	}
	ae, ok := api.AsAPIError(err)
	if !ok || ae.StatusCode != 403 || ae.Code != "SECRET_REVEAL_FORBIDDEN" {
		t.Fatalf("expected SECRET_REVEAL_FORBIDDEN APIError, got %v", err)
	}
	if readFile(t, envPath(dir)) != "LOCAL=1\n" {
		t.Error("local file changed on forbidden pull")
	}
	if cfg.BaseVersion != 3 {
		t.Errorf("config changed on forbidden pull: %+v", cfg)
	}
}

func TestPullWriteErrorLeavesConfigUntouched(t *testing.T) {
	f := newFakeServer(t, projectsFixture(), []*fakeEnv{prodFixture(), stagingFixture()})
	dir := t.TempDir()
	// Make .env.example a directory so writing the example fails.
	if err := os.Mkdir(examplePath(dir), 0o755); err != nil {
		t.Fatal(err)
	}
	cfg := &config.ProjectConfig{
		ProjectID: projID, ProjectName: "Acme Web", ProjectSlug: "acme-web",
		EnvironmentID: prodID, EnvironmentName: "Production", EnvironmentSlug: "production",
		APIURL: f.srv.URL, BaseVersion: 0, File: ".env", ExampleFile: ".env.example",
	}
	// Save after creating the directory so only the env config exists.
	if err := config.SaveProject(dir, cfg); err != nil {
		t.Fatal(err)
	}
	deps, _ := testDeps(f, dir)
	_, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err == nil {
		t.Fatal("expected write error")
	}
	if !strings.Contains(err.Error(), ".env.example") {
		t.Errorf("error should mention example file: %v", err)
	}
	if _, statErr := os.Stat(envPath(dir)); !errors.Is(statErr, os.ErrNotExist) {
		t.Errorf(".env should not exist after failed pull (err=%v)", statErr)
	}
	if cfg.BaseVersion != 0 || cfg.BaseETag != "" || cfg.BaseHash != "" {
		t.Errorf("in-memory config mutated: %+v", cfg)
	}
	disk := reloadConfig(t, dir)
	if disk.BaseVersion != 0 || disk.BaseETag != "" || disk.BaseHash != "" {
		t.Errorf("on-disk config mutated: %+v", disk)
	}
}

func TestPullMalformedLocalFile(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	writeFile(t, envPath(dir), "THIS IS NOT VALID\n")
	_, err := Pull(context.Background(), deps, cfg, PullOptions{})
	if err == nil || !strings.Contains(err.Error(), "could not be parsed") || !strings.Contains(err.Error(), "--force") {
		t.Fatalf("expected parse error with --force hint, got %v", err)
	}
	if strings.Contains(err.Error(), "NOT VALID") {
		t.Errorf("error leaked malformed content: %v", err)
	}
	// Advance remote so forced pull gets a 200 and overwrites.
	f.mu.Lock()
	env := f.envs[prodID]
	env.Version = 4
	env.Vars["PORT"] = api.SyncVariable{Key: "PORT", Value: "9090", IsSecret: false, ValueType: "STRING"}
	f.mu.Unlock()
	_, err = Pull(context.Background(), deps, cfg, PullOptions{Force: true})
	if err != nil {
		t.Fatalf("forced pull over malformed file: %v", err)
	}
	doc, perr := envpkg.Parse([]byte(readFile(t, envPath(dir))))
	if perr != nil || doc.Values["PORT"] != "9090" {
		t.Errorf("forced pull did not replace malformed file: err=%v values=%v", perr, doc)
	}
}
