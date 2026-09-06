package sync

import (
	"bytes"
	"context"
	"os"
	"strings"
	"testing"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
	"github.com/nexora/nexora/cli/internal/diff"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

func TestComputeStatusState(t *testing.T) {
	cases := []struct {
		exists, localChanged, remoteChanged bool
		want                                string
	}{
		{true, false, false, "in sync"},
		{true, true, false, "local changes (ahead)"},
		{true, false, true, "remote changes (behind)"},
		{true, true, true, "diverged — local and remote changes"},
		{false, false, false, "local file missing"},
		{false, false, true, "local file missing"},
	}
	for _, c := range cases {
		if got := ComputeStatusState(c.exists, c.localChanged, c.remoteChanged); got != c.want {
			t.Errorf("ComputeStatusState(%v,%v,%v) = %q, want %q", c.exists, c.localChanged, c.remoteChanged, got, c.want)
		}
	}
}

func TestStatusReportsAllStates(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, out := testDeps(f, dir)
	ctx := context.Background()

	// 1. in sync.
	rep, err := Status(ctx, deps, cfg)
	if err != nil {
		t.Fatalf("Status in sync: %v", err)
	}
	if rep.State != "in sync" || rep.LocalDirty || rep.RemoteChanged || !rep.LocalExists {
		t.Errorf("report = %+v", rep)
	}
	text := out.String()
	for _, want := range []string{
		"Project:", "Acme Web (acme-web)",
		"Environment:", "Production (production)",
		"Environment ID:", prodID,
		"Local base:", "v3",
		"Remote version:", "v3",
		"Remote ETag:", "env-" + prodID + "-v3",
		"Last synced:", "2026-12-15T09:00:00Z",
		"Remote counts:", "3 variables, 1 secrets",
		"State:", "in sync",
	} {
		if !strings.Contains(text, want) {
			t.Errorf("status output missing %q:\n%s", want, text)
		}
	}
	for _, secret := range []string{"s3cretpw", "postgres://", "8080", "Acme Web\"", "ACME"} {
		if strings.Contains(text, secret) {
			t.Errorf("status output leaked value %q:\n%s", secret, text)
		}
	}

	// 2. local changes (ahead).
	localBefore := readFile(t, envPath(dir))
	writeFile(t, envPath(dir), localBefore+"LOCAL_ONLY=1\n")
	out.Reset()
	rep, err = Status(ctx, deps, cfg)
	if err != nil {
		t.Fatalf("Status local: %v", err)
	}
	if rep.State != "local changes (ahead)" || !rep.LocalDirty || rep.RemoteChanged {
		t.Errorf("report = %+v", rep)
	}
	if !strings.Contains(out.String(), "local changes (ahead)") {
		t.Errorf("output = %q", out.String())
	}

	// 3. diverged (local dirty + remote changed).
	f.mu.Lock()
	prod := f.envs[prodID]
	prod.Version = 4
	prod.Vars["PORT"] = api.SyncVariable{Key: "PORT", Value: "9090", IsSecret: false, ValueType: "STRING"}
	f.mu.Unlock()
	out.Reset()
	rep, err = Status(ctx, deps, cfg)
	if err != nil {
		t.Fatalf("Status diverged: %v", err)
	}
	if rep.State != "diverged — local and remote changes" || !rep.LocalDirty || !rep.RemoteChanged {
		t.Errorf("report = %+v", rep)
	}
	if !strings.Contains(out.String(), "diverged — local and remote changes") {
		t.Errorf("output = %q", out.String())
	}

	// 4. remote changes only (behind): restore local file to baseline content.
	writeFile(t, envPath(dir), localBefore)
	out.Reset()
	rep, err = Status(ctx, deps, cfg)
	if err != nil {
		t.Fatalf("Status behind: %v", err)
	}
	if rep.State != "remote changes (behind)" || rep.LocalDirty || !rep.RemoteChanged {
		t.Errorf("report = %+v", rep)
	}
	if !strings.Contains(out.String(), "remote changes (behind)") {
		t.Errorf("output = %q", out.String())
	}

	// 5. local file missing.
	if err := os.Remove(envPath(dir)); err != nil {
		t.Fatal(err)
	}
	out.Reset()
	rep, err = Status(ctx, deps, cfg)
	if err != nil {
		t.Fatalf("Status missing: %v", err)
	}
	if rep.State != "local file missing" || rep.LocalExists {
		t.Errorf("report = %+v", rep)
	}
	if !strings.Contains(out.String(), "local file missing") || !strings.Contains(out.String(), "(missing)") {
		t.Errorf("output = %q", out.String())
	}
}

func TestStatusParseError(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	writeFile(t, envPath(dir), "NOT A VALID LINE\n")
	_, err := Status(context.Background(), deps, cfg)
	if err == nil || !strings.Contains(err.Error(), "invalid") {
		t.Fatalf("expected invalid local file error, got %v", err)
	}
	if strings.Contains(err.Error(), "NOT A VALID LINE") {
		t.Errorf("error leaked content: %v", err)
	}
}

func TestDiffShortCircuitSkipsValueDownload(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	outcome, err := Diff(context.Background(), deps, cfg)
	if err != nil {
		t.Fatalf("Diff: %v", err)
	}
	if !outcome.ShortCircuited || !outcome.Result.Empty() {
		t.Errorf("outcome = %+v", outcome)
	}
	if n := f.countRequests("GET", "/api/v1/sync/environments/"+prodID); n != 0 {
		t.Errorf("clean up-to-date diff must not download values, got %d GETs", n)
	}
	if n := f.countRequests("GET", "/api/v1/sync/environments/"+prodID+"/status"); n != 1 {
		t.Errorf("status calls = %d, want 1", n)
	}
}

func TestDiffLocalChangesMasksSecrets(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	writeFile(t, envPath(dir), strings.Join([]string{
		"APP_NAME=\"New Name\"",
		"DATABASE_URL=\"postgres://user:newlocalpw@db/acme\"",
		"LOCAL_ONLY=hello",
		"LOCAL_SECRET=my-local-secret-value",
		"LOCAL_PASS=pass-value",
		"",
	}, "\n"))
	outcome, err := Diff(context.Background(), deps, cfg)
	if err != nil {
		t.Fatalf("Diff: %v", err)
	}
	if outcome.ShortCircuited || outcome.LocalMissing {
		t.Errorf("outcome flags = %+v", outcome)
	}
	res := outcome.Result
	if res.Added != 3 || res.Modified != 2 || res.Removed != 1 {
		t.Fatalf("counts = +%d ~%d -%d, want +3 ~2 -1", res.Added, res.Modified, res.Removed)
	}
	var out bytes.Buffer
	if err := diff.Render(&out, res, false); err != nil {
		t.Fatal(err)
	}
	text := out.String()
	for _, want := range []string{
		"+ LOCAL_ONLY=hello\n",
		"+ LOCAL_SECRET=" + diff.Mask + " (secret)\n",
		"+ LOCAL_PASS=" + diff.Mask + " (secret)\n",
		"~ APP_NAME: \"Acme Web\" -> \"New Name\"\n",
		"~ DATABASE_URL: " + diff.Mask + " -> " + diff.Mask + " (secret)\n",
		"- PORT\n",
		"Summary: 3 added, 2 modified, 1 removed\n",
	} {
		if !strings.Contains(text, want) {
			t.Errorf("diff output missing %q:\n%s", want, text)
		}
	}
	for _, leak := range []string{"s3cretpw", "newlocalpw", "my-local-secret-value", "pass-value"} {
		if strings.Contains(text, leak) {
			t.Errorf("diff output leaked secret %q:\n%s", leak, text)
		}
	}
}

func TestDiffRemoteChangesWhenLocalClean(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	f.mu.Lock()
	prod := f.envs[prodID]
	prod.Version = 4
	prod.Vars["APP_NAME"] = api.SyncVariable{Key: "APP_NAME", Value: "Acme Web v2", IsSecret: false, ValueType: "STRING"}
	prod.Vars["NEW_REMOTE"] = api.SyncVariable{Key: "NEW_REMOTE", Value: "remote-value", IsSecret: false, ValueType: "STRING"}
	f.mu.Unlock()

	outcome, err := Diff(context.Background(), deps, cfg)
	if err != nil {
		t.Fatalf("Diff: %v", err)
	}
	if outcome.ShortCircuited || outcome.RemoteVersion != 4 {
		t.Errorf("outcome = %+v", outcome)
	}
	res := outcome.Result
	if res.Added != 0 || res.Modified != 1 || res.Removed != 1 {
		t.Fatalf("counts = +%d ~%d -%d, want +0 ~1 -1", res.Added, res.Modified, res.Removed)
	}
	// APP_NAME (modified) and NEW_REMOTE (removed) are listed; PORT is unchanged.
	var out bytes.Buffer
	_ = diff.Render(&out, res, false)
	text := out.String()
	if !strings.Contains(text, "~ APP_NAME: \"Acme Web v2\" -> \"Acme Web\"") {
		t.Errorf("missing modified remote line:\n%s", text)
	}
	if !strings.Contains(text, "- NEW_REMOTE\n") {
		t.Errorf("missing removed remote line:\n%s", text)
	}
	if strings.Contains(text, "PORT") {
		t.Errorf("unchanged key listed:\n%s", text)
	}
}

func TestDiffMissingLocalFileComparesEmptyMap(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	if err := os.Remove(envPath(dir)); err != nil {
		t.Fatal(err)
	}
	outcome, err := Diff(context.Background(), deps, cfg)
	if err != nil {
		t.Fatalf("Diff: %v", err)
	}
	if !outcome.LocalMissing || outcome.ShortCircuited {
		t.Errorf("outcome flags = %+v", outcome)
	}
	if outcome.Result.Added != 0 || outcome.Result.Modified != 0 || outcome.Result.Removed != 3 {
		t.Errorf("counts = +%d ~%d -%d, want 3 removed", outcome.Result.Added, outcome.Result.Modified, outcome.Result.Removed)
	}
}

func TestDiffLocalDirtyButSameRemoteVersion(t *testing.T) {
	// Local file dirty while remote version still equals base version: must not
	// short-circuit and must not require downloading secrets unnecessarily?
	// Version matches base, so the remote content equals the baseline; since
	// the file is dirty, Diff still fetches values for a full comparison.
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	writeFile(t, envPath(dir), "APP_NAME=\"Only Local\"\nDATABASE_URL=\"postgres://user:s3cretpw@db/acme\"\nPORT=8080\n")
	outcome, err := Diff(context.Background(), deps, cfg)
	if err != nil {
		t.Fatalf("Diff: %v", err)
	}
	if outcome.ShortCircuited {
		t.Fatalf("dirty local diff must not short-circuit")
	}
	if outcome.Result.Modified != 1 || outcome.Result.Added != 0 || outcome.Result.Removed != 0 {
		t.Errorf("result counts = +%d ~%d -%d", outcome.Result.Added, outcome.Result.Modified, outcome.Result.Removed)
	}
}

func TestDiffErrorDoesNotLeakSecrets(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	f.mu.Lock()
	f.pullError = &api.APIError{StatusCode: 403, Code: "SECRET_REVEAL_FORBIDDEN", Message: "You do not have permission to reveal secrets in this environment"}
	f.mu.Unlock()
	writeFile(t, envPath(dir), "APP_NAME=\"Dirty\"\n")
	_, err := Diff(context.Background(), deps, cfg)
	if err == nil || api.ErrorCode(err) != "SECRET_REVEAL_FORBIDDEN" {
		t.Fatalf("expected SECRET_REVEAL_FORBIDDEN, got %v", err)
	}
	if strings.Contains(err.Error(), "s3cretpw") {
		t.Errorf("error leaked secret: %v", err)
	}
}

func TestPullThenDiffNoDifferences(t *testing.T) {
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
	deps, _ := testDeps(f, dir)
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{}); err != nil {
		t.Fatalf("Pull: %v", err)
	}
	// Local values match remote now: diff must short-circuit.
	outcome, err := Diff(context.Background(), deps, cfg)
	if err != nil {
		t.Fatalf("Diff: %v", err)
	}
	if !outcome.ShortCircuited || !outcome.Result.Empty() {
		t.Errorf("expected clean short-circuit, got %+v", outcome)
	}
	// Verify the written file parses back to the remote map (round trip).
	doc, err := envpkg.Parse([]byte(readFile(t, envPath(dir))))
	if err != nil {
		t.Fatalf("parse pulled .env: %v", err)
	}
	if doc.Values["APP_NAME"] != "Acme Web" || doc.Values["DATABASE_URL"] != "postgres://user:s3cretpw@db/acme" || doc.Values["PORT"] != "8080" {
		t.Errorf("pulled values = %#v", doc.Values)
	}
}
