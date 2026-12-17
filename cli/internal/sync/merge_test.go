package sync

import (
	"context"
	"os"
	"strings"
	"testing"

	envpkg "github.com/nexora/nexora/cli/internal/env"
)

func TestMergeReconcilesLocalOnlyAndRemoteOnly(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	// Local: same APP_NAME and secret DATABASE_URL, adds NEW_FLAG, omits remote PORT.
	writeFile(t, envPath(dir), strings.Join([]string{
		`APP_NAME="Acme Web"`,
		`DATABASE_URL="postgres://user:s3cretpw@db/acme"`,
		"NEW_FLAG=on",
		"",
	}, "\n"))
	deps, out := testDeps(f, dir)

	res, err := Merge(context.Background(), deps, cfg, MergeOptions{})
	if err != nil {
		t.Fatalf("Merge: %v", err)
	}
	if res.DryRun || res.Version != 4 || res.Uploaded != 1 || res.Unchanged != 2 || len(res.Conflicts) != 0 {
		t.Errorf("result = %+v", res)
	}
	if len(res.LocalOnly) != 1 || res.LocalOnly[0] != "NEW_FLAG" || len(res.RemoteOnly) != 1 || res.RemoteOnly[0] != "PORT" {
		t.Errorf("localOnly=%v remoteOnly=%v", res.LocalOnly, res.RemoteOnly)
	}
	for _, want := range []string{
		"Merge Production (remote v3) ↔ .env:",
		"local only (upload) (1): NEW_FLAG",
		"remote only (add locally) (1): PORT",
		"unchanged: 2",
		"Merged Production v4 -> .env (uploaded 1, local choices 0, remote choices 0)",
	} {
		if !strings.Contains(out.String(), want) {
			t.Errorf("merge output missing %q:\n%s", want, out.String())
		}
	}
	if strings.Contains(out.String(), "s3cretpw") || strings.Contains(out.String(), "NEW_FLAG=on") {
		t.Errorf("merge output leaked a value:\n%s", out.String())
	}
	env := readFile(t, envPath(dir))
	for _, want := range []string{"# Managed by Nexora — Acme Web / Production (v4)", "PORT=8080", "NEW_FLAG=on", "APP_NAME=\"Acme Web\""} {
		if !strings.Contains(env, want) {
			t.Errorf(".env missing %q:\n%s", want, env)
		}
	}
	example := readFile(t, examplePath(dir))
	if !strings.Contains(example, "DATABASE_URL=\n") || strings.Contains(example, "s3cretpw") {
		t.Errorf("example leaked or missed secret blanking:\n%s", example)
	}
	remote := f.env(prodID)
	if remote.Version != 4 || remote.Vars["NEW_FLAG"].Value != "on" || !remote.Vars["DATABASE_URL"].IsSecret {
		t.Errorf("remote after merge = %+v", remote)
	}
	if cfg.BaseVersion != 4 || cfg.BaseETag != "env-"+prodID+"-v4" || cfg.LastSyncedAt != "2026-12-16T12:00:00Z" {
		t.Errorf("baseline after merge = %+v", cfg)
	}
	wantHash := envpkg.HashMap(map[string]string{
		"APP_NAME":     "Acme Web",
		"DATABASE_URL": "postgres://user:s3cretpw@db/acme",
		"PORT":         "8080",
		"NEW_FLAG":     "on",
	})
	if cfg.BaseHash != wantHash {
		t.Errorf("base_hash = %q, want %q", cfg.BaseHash, wantHash)
	}
	// No deletions are ever sent by merge.
	applyReq := lastRequest(t, f, "POST", "/apply")
	if strings.Contains(string(applyReq.Body), `"deletes"`) {
		t.Errorf("merge apply sent deletes: %s", applyReq.Body)
	}
}

func TestMergeInteractiveResolvesConflictsAndMasksSecrets(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	writeFile(t, envPath(dir), strings.Join([]string{
		`APP_NAME="Local Name"`,
		`DATABASE_URL="postgres://local-user:local-secret@db/local"`,
		"PORT=8080",
		"LOCAL_ONLY=local-value",
		"",
	}, "\n"))
	deps, out := testDeps(f, dir)
	var prompts []string
	deps.Prompt = func(prompt string) (string, error) {
		prompts = append(prompts, prompt)
		if strings.Contains(prompt, "DATABASE_URL") {
			return "r", nil
		}
		return "local", nil
	}

	res, err := Merge(context.Background(), deps, cfg, MergeOptions{})
	if err != nil {
		t.Fatalf("Merge: %v", err)
	}
	if res.Version != 4 || res.Uploaded != 2 || len(res.Conflicts) != 2 {
		t.Errorf("result = %+v", res)
	}
	if len(res.ChosenLocal) != 1 || res.ChosenLocal[0] != "APP_NAME" || len(res.ChosenRemote) != 1 || res.ChosenRemote[0] != "DATABASE_URL" {
		t.Errorf("choices = local %v remote %v", res.ChosenLocal, res.ChosenRemote)
	}
	if len(prompts) != 2 || !strings.Contains(prompts[0], "APP_NAME") || !strings.Contains(prompts[1], "DATABASE_URL") {
		t.Errorf("prompts = %v", prompts)
	}
	output := out.String()
	for _, want := range []string{
		"Conflict: APP_NAME",
		"local:  \"Local Name\"",
		"remote: \"Acme Web\"",
		"Conflict: DATABASE_URL",
		"•••••••• (secret)",
		"Merged Production v4 -> .env (uploaded 2, local choices 1, remote choices 1)",
	} {
		if !strings.Contains(output, want) {
			t.Errorf("merge output missing %q:\n%s", want, output)
		}
	}
	for _, secret := range []string{"local-secret", "s3cretpw"} {
		if strings.Contains(output, secret) {
			t.Errorf("merge output leaked secret %q:\n%s", secret, output)
		}
	}
	remote := f.env(prodID)
	if remote.Vars["APP_NAME"].Value != "Local Name" {
		t.Errorf("remote APP_NAME = %q", remote.Vars["APP_NAME"].Value)
	}
	if remote.Vars["DATABASE_URL"].Value != "postgres://user:s3cretpw@db/acme" {
		t.Errorf("remote DATABASE_URL changed unexpectedly: %q", remote.Vars["DATABASE_URL"].Value)
	}
	if remote.Vars["LOCAL_ONLY"].Value != "local-value" {
		t.Errorf("remote LOCAL_ONLY = %q", remote.Vars["LOCAL_ONLY"].Value)
	}
	env := readFile(t, envPath(dir))
	if !strings.Contains(env, "DATABASE_URL=postgres://user:s3cretpw@db/acme") || !strings.Contains(env, "LOCAL_ONLY=local-value") {
		t.Errorf(".env after merge:\n%s", env)
	}
}

func TestMergeNonInteractiveConflictFailsWithoutWriting(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	original := strings.Join([]string{`APP_NAME="Only Local"`, `DATABASE_URL="postgres://user:s3cretpw@db/acme"`, "PORT=8080", ""}, "\n")
	writeFile(t, envPath(dir), original)
	deps, out := testDeps(f, dir)
	deps.Prompt = nil

	_, err := Merge(context.Background(), deps, cfg, MergeOptions{})
	if err == nil {
		t.Fatal("expected conflict error")
	}
	for _, want := range []string{"merge has 1 conflict(s): APP_NAME", "--prefer-local", "--prefer-remote"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("error = %q, missing %q", err, want)
		}
	}
	if n := f.countRequests("POST", "/apply"); n != 0 {
		t.Errorf("apply calls = %d, want 0", n)
	}
	if readFile(t, envPath(dir)) != original {
		t.Error("local .env changed on failed merge")
	}
	if cfg.BaseVersion != 3 {
		t.Errorf("baseline changed on failed merge: %+v", cfg)
	}
	if !strings.Contains(out.String(), "conflicts (1): APP_NAME") {
		t.Errorf("summary missing conflict: %s", out.String())
	}
}

func TestMergeDryRunAndPreferRemote(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	original := strings.Join([]string{`APP_NAME="Local App"`, `DATABASE_URL="postgres://user:s3cretpw@db/acme"`, "LOCAL_ONLY=z", ""}, "\n")
	writeFile(t, envPath(dir), original)
	deps, out := testDeps(f, dir)

	dry, err := Merge(context.Background(), deps, cfg, MergeOptions{Prefer: "remote", DryRun: true})
	if err != nil {
		t.Fatalf("dry-run Merge: %v", err)
	}
	if !dry.DryRun || dry.Version != 3 || dry.Uploaded != 0 || len(dry.Conflicts) != 1 || dry.Conflicts[0] != "APP_NAME" {
		t.Errorf("dry-run result = %+v", dry)
	}
	if !strings.Contains(out.String(), "Dry run: no changes written or uploaded.") {
		t.Errorf("dry-run output = %q", out.String())
	}
	if readFile(t, envPath(dir)) != original || cfg.BaseVersion != 3 {
		t.Error("dry-run modified local state")
	}
	if n := f.countRequests("POST", "/apply"); n != 0 {
		t.Errorf("dry-run apply calls = %d", n)
	}

	out.Reset()
	res, err := Merge(context.Background(), deps, cfg, MergeOptions{Prefer: "remote", Message: "Merge remote"})
	if err != nil {
		t.Fatalf("prefer-remote Merge: %v", err)
	}
	if res.Version != 4 || res.Uploaded != 1 || len(res.ChosenRemote) != 1 || res.ChosenRemote[0] != "APP_NAME" {
		t.Errorf("result = %+v", res)
	}
	remote := f.env(prodID)
	if remote.Vars["APP_NAME"].Value != "Acme Web" || remote.Vars["LOCAL_ONLY"].Value != "z" {
		t.Errorf("remote after prefer-remote merge = %+v", remote.Vars)
	}
	env := readFile(t, envPath(dir))
	if !strings.Contains(env, "APP_NAME=\"Acme Web\"") || !strings.Contains(env, "PORT=8080") || !strings.Contains(env, "LOCAL_ONLY=z") {
		t.Errorf(".env after prefer-remote merge:\n%s", env)
	}
}

func TestMergeMissingLocalFilePullsRemote(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	if err := os.Remove(envPath(dir)); err != nil {
		t.Fatal(err)
	}
	deps, _ := testDeps(f, dir)
	res, err := Merge(context.Background(), deps, cfg, MergeOptions{})
	if err != nil {
		t.Fatalf("Merge: %v", err)
	}
	if !res.LocalMissing || res.Version != 3 || res.Uploaded != 0 || len(res.RemoteOnly) != 3 {
		t.Errorf("result = %+v", res)
	}
	if n := f.countRequests("POST", "/apply"); n != 0 {
		t.Errorf("apply calls = %d, want 0", n)
	}
	if env := readFile(t, envPath(dir)); !strings.Contains(env, "PORT=8080") {
		t.Errorf(".env not materialized:\n%s", env)
	}
}
