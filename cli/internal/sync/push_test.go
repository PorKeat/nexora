package sync

import (
	"context"
	"encoding/json"
	"os"
	"strings"
	"testing"

	"github.com/nexora/nexora/cli/internal/api"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

func TestPushNoChangesUpdatesBaselineOnly(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, out := testDeps(f, dir)
	// Pretend the local baseline was stale in metadata but content matches.
	cfg.BaseETag = ""
	cfg.LastSyncedAt = ""

	res, err := Push(context.Background(), deps, cfg, PushOptions{})
	if err != nil {
		t.Fatalf("Push: %v", err)
	}
	if !res.UpToDate || res.Version != 3 {
		t.Errorf("result = %+v", res)
	}
	if !strings.Contains(out.String(), "Already in sync with Production v3 (no changes).") {
		t.Errorf("output = %q", out.String())
	}
	if n := f.countRequests("POST", "/apply"); n != 0 {
		t.Errorf("apply must not be called when up to date, got %d calls", n)
	}
	if n := f.countRequests("POST", "/plan"); n != 1 {
		t.Errorf("plan calls = %d, want 1", n)
	}
	if cfg.BaseVersion != 3 || cfg.BaseETag != "env-"+prodID+"-v3" || cfg.BaseHash != envHashMap(prodFixture()) {
		t.Errorf("baseline not refreshed: %+v", cfg)
	}
	if cfg.LastSyncedAt != "2026-12-16T12:00:00Z" {
		t.Errorf("last_synced_at = %q", cfg.LastSyncedAt)
	}
	example := readFile(t, examplePath(dir))
	if !strings.Contains(example, "DATABASE_URL=\n") || !strings.Contains(example, "PORT=8080\n") {
		t.Errorf("example not refreshed:\n%s", example)
	}
}

func TestPushDryRunThenApplyWithChanges(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	// Local: modify APP_NAME, add NEW_FLAG (plain) and API_SECRET (secret-like), delete PORT.
	writeFile(t, envPath(dir), strings.Join([]string{
		"APP_NAME=\"Acme Web 2\"",
		"NEW_FLAG=on",
		"API_SECRET=super-secret-new-value",
		"DATABASE_URL=\"postgres://user:s3cretpw@db/acme\"",
		"",
	}, "\n"))
	deps, out := testDeps(f, dir)
	origExample := readFile(t, examplePath(dir))

	// Dry run: prints plan, applies nothing, touches no files.
	res, err := Push(context.Background(), deps, cfg, PushOptions{DryRun: true})
	if err != nil {
		t.Fatalf("dry-run Push: %v", err)
	}
	if !res.DryRun || res.UpToDate || res.Added != 2 || res.Updated != 1 || res.Deleted != 1 {
		t.Errorf("dry-run result = %+v", res)
	}
	for _, want := range []string{
		"Changes for Production (base v3, server v3):",
		"added (2): API_SECRET, NEW_FLAG",
		"modified (1): APP_NAME",
		"deleted (1): PORT",
		"unchanged: 1",
		"Dry run: no changes applied.",
	} {
		if !strings.Contains(out.String(), want) {
			t.Errorf("dry-run output missing %q:\n%s", want, out.String())
		}
	}
	if strings.Contains(out.String(), "super-secret-new-value") || strings.Contains(out.String(), "Acme Web 2") {
		t.Errorf("dry-run output leaked a value:\n%s", out.String())
	}
	if n := f.countRequests("POST", "/apply"); n != 0 {
		t.Errorf("dry-run must not call apply, got %d calls", n)
	}
	if cfg.BaseVersion != 3 || cfg.BaseETag != "env-"+prodID+"-v3" {
		t.Errorf("dry-run changed config: %+v", cfg)
	}
	if readFile(t, examplePath(dir)) != origExample {
		t.Error("dry-run changed .env.example")
	}

	// Real push with --yes and a message.
	out.Reset()
	res, err = Push(context.Background(), deps, cfg, PushOptions{Yes: true, Message: "Update settings"})
	if err != nil {
		t.Fatalf("Push: %v", err)
	}
	if res.UpToDate || res.Version != 4 || res.Added != 2 || res.Updated != 1 || res.Deleted != 1 || res.Unchanged != 0 {
		t.Errorf("push result = %+v", res)
	}
	if !strings.Contains(out.String(), "Pushed to Production v4 (+2 ~1 -1, =0)") {
		t.Errorf("output missing pushed line: %q", out.String())
	}
	if cfg.BaseVersion != 4 || cfg.BaseETag != "env-"+prodID+"-v4" {
		t.Errorf("baseline after push = %+v", cfg)
	}
	wantHash := envpkg.HashMap(map[string]string{
		"APP_NAME":     "Acme Web 2",
		"NEW_FLAG":     "on",
		"API_SECRET":   "super-secret-new-value",
		"DATABASE_URL": "postgres://user:s3cretpw@db/acme",
	})
	if cfg.BaseHash != wantHash {
		t.Errorf("base_hash = %q, want %q", cfg.BaseHash, wantHash)
	}
	if cfg.LastSyncedAt != "2026-12-16T12:00:00Z" {
		t.Errorf("last_synced_at = %q", cfg.LastSyncedAt)
	}
	disk := reloadConfig(t, dir)
	if *disk != *cfg {
		t.Errorf("persisted config differs: %+v vs %+v", *disk, *cfg)
	}

	// Plan request carried hashes only, never values.
	planReq := lastRequest(t, f, "POST", "/plan")
	for _, secret := range []string{"super-secret-new-value", "Acme Web 2", "s3cretpw"} {
		if strings.Contains(string(planReq.Body), secret) {
			t.Errorf("plan request leaked value %q: %s", secret, planReq.Body)
		}
	}
	var planBody api.SyncPlanRequest
	if err := json.Unmarshal(planReq.Body, &planBody); err != nil {
		t.Fatalf("decode plan body: %v", err)
	}
	if planBody.BaseVersion != 3 || len(planBody.Local) != 4 {
		t.Errorf("plan body = %+v", planBody)
	}
	for _, l := range planBody.Local {
		if len(l.Hash) != 64 || strings.ToLower(l.Hash) != l.Hash {
			t.Errorf("local hash for %s is not lowercase sha256 hex: %q", l.Key, l.Hash)
		}
	}

	// Apply request: only added+modified values, no isSecret/valueType, deletes only keys.
	applyReq := lastRequest(t, f, "POST", "/apply")
	applyBody := string(applyReq.Body)
	if strings.Contains(applyBody, `"isSecret"`) || strings.Contains(applyBody, `"valueType"`) {
		t.Errorf("apply request must not send isSecret/valueType: %s", applyBody)
	}
	var apply api.SyncApplyRequest
	if err := json.Unmarshal(applyReq.Body, &apply); err != nil {
		t.Fatalf("decode apply body: %v", err)
	}
	if apply.BaseVersion != 3 || apply.Message != "Update settings" {
		t.Errorf("apply body base/message = %d / %q", apply.BaseVersion, apply.Message)
	}
	upsertMap := map[string]string{}
	for _, u := range apply.Upserts {
		upsertMap[u.Key] = u.Value
		if u.IsSecret != nil || u.ValueType != nil {
			t.Errorf("upsert %s set isSecret/valueType: %+v", u.Key, u)
		}
	}
	if len(upsertMap) != 3 || upsertMap["APP_NAME"] != "Acme Web 2" || upsertMap["NEW_FLAG"] != "on" || upsertMap["API_SECRET"] != "super-secret-new-value" {
		t.Errorf("upserts = %#v", upsertMap)
	}
	if _, exists := upsertMap["PORT"]; exists {
		t.Error("deleted key PORT must not be in upserts")
	}
	if _, exists := upsertMap["DATABASE_URL"]; exists {
		t.Error("unchanged key DATABASE_URL must not be in upserts")
	}
	if len(apply.Deletes) != 1 || apply.Deletes[0] != "PORT" {
		t.Errorf("deletes = %v", apply.Deletes)
	}

	// Server state reflects the push, with auto-classified new key.
	env := f.env(prodID)
	if env.Version != 4 {
		t.Errorf("server version = %d, want 4", env.Version)
	}
	if _, exists := env.Vars["PORT"]; exists {
		t.Error("PORT still present on server")
	}
	if env.Vars["API_SECRET"].IsSecret != true || env.Vars["NEW_FLAG"].IsSecret != false {
		t.Errorf("new key classification wrong: %+v", env.Vars)
	}
	if !env.Vars["DATABASE_URL"].IsSecret {
		t.Error("existing secret metadata lost")
	}

	// Regenerated example blanks secret-like values and includes plain ones.
	example := readFile(t, examplePath(dir))
	for _, want := range []string{"API_SECRET=\n", "DATABASE_URL=\n", "APP_NAME=\"Acme Web 2\"\n", "NEW_FLAG=on\n", "(v4)"} {
		if !strings.Contains(example, want) {
			t.Errorf("example missing %q:\n%s", want, example)
		}
	}
	if strings.Contains(example, "super-secret-new-value") || strings.Contains(example, "s3cretpw") {
		t.Errorf("example leaked secret:\n%s", example)
	}
	if strings.Contains(example, "PORT") {
		t.Errorf("example still contains deleted key PORT:\n%s", example)
	}
}

func TestPushDeleteRequiresConfirmationNonInteractive(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	// Remove PORT locally.
	writeFile(t, envPath(dir), "APP_NAME=\"Acme Web\"\nDATABASE_URL=\"postgres://user:s3cretpw@db/acme\"\n")
	deps, out := testDeps(f, dir)
	deps.Prompt = nil // non-interactive
	_, err := Push(context.Background(), deps, cfg, PushOptions{})
	if err == nil {
		t.Fatal("expected deletion confirmation error")
	}
	for _, want := range []string{"would delete 1 remote variable(s): PORT", "--yes"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("error %q missing %q", err, want)
		}
	}
	if n := f.countRequests("POST", "/apply"); n != 0 {
		t.Errorf("apply called despite unconfirmed deletion: %d", n)
	}
	if f.env(prodID).Version != 3 || cfg.BaseVersion != 3 {
		t.Errorf("state changed despite refused push")
	}
	if !strings.Contains(out.String(), "deleted (1): PORT") {
		t.Errorf("plan not printed before confirmation failure: %q", out.String())
	}

	// With --yes it proceeds.
	res, err := Push(context.Background(), deps, cfg, PushOptions{Yes: true})
	if err != nil {
		t.Fatalf("Push --yes: %v", err)
	}
	if res.Deleted != 1 || res.Version != 4 {
		t.Errorf("result = %+v", res)
	}
	if _, exists := f.env(prodID).Vars["PORT"]; exists {
		t.Error("PORT not deleted on server")
	}
}

func TestPushDeleteInteractivePrompt(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	writeFile(t, envPath(dir), "APP_NAME=\"Acme Web\"\nDATABASE_URL=\"postgres://user:s3cretpw@db/acme\"\n")
	deps, _ := testDeps(f, dir)
	var prompts []string
	deps.Prompt = func(prompt string) (string, error) {
		prompts = append(prompts, prompt)
		return "n", nil
	}
	_, err := Push(context.Background(), deps, cfg, PushOptions{})
	if err == nil || !strings.Contains(err.Error(), "not confirmed") || !strings.Contains(err.Error(), "--yes") {
		t.Fatalf("expected not-confirmed error, got %v", err)
	}
	if len(prompts) != 1 || prompts[0] != "Delete 1 remote variable(s): PORT. Continue? [y/N] " {
		t.Errorf("prompts = %#v", prompts)
	}
	if n := f.countRequests("POST", "/apply"); n != 0 {
		t.Errorf("apply called after answering n: %d", n)
	}

	// Answering "yes" proceeds.
	var prompts2 []string
	deps.Prompt = func(prompt string) (string, error) {
		prompts2 = append(prompts2, prompt)
		return "YES", nil
	}
	res, err := Push(context.Background(), deps, cfg, PushOptions{})
	if err != nil {
		t.Fatalf("Push with yes answer: %v", err)
	}
	if res.Deleted != 1 || len(prompts2) != 1 {
		t.Errorf("result=%+v prompts=%v", res, prompts2)
	}
}

func TestPushPlanConflict(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	// Local base is stale (v2) while server is at v3.
	cfg.BaseVersion = 2
	cfg.BaseETag = "env-" + prodID + "-v2"
	writeFile(t, envPath(dir), "APP_NAME=\"Changed Locally\"\nDATABASE_URL=\"postgres://user:s3cretpw@db/acme\"\nPORT=8080\n")
	before := readFile(t, envPath(dir))
	deps, _ := testDeps(f, dir)

	_, err := Push(context.Background(), deps, cfg, PushOptions{Yes: true})
	if err == nil {
		t.Fatal("expected conflict error")
	}
	for _, want := range []string{"version conflict", "local base is v2", "server is v3", "nexora status", "nexora diff", "nexora pull --force", "Nothing was changed"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("conflict error %q missing %q", err, want)
		}
	}
	if n := f.countRequests("POST", "/apply"); n != 0 {
		t.Errorf("apply called on plan conflict: %d", n)
	}
	if cfg.BaseVersion != 2 || cfg.BaseETag != "env-"+prodID+"-v2" {
		t.Errorf("config refreshed on conflict: %+v", cfg)
	}
	if readFile(t, envPath(dir)) != before {
		t.Error("local file modified on conflict")
	}
	if f.env(prodID).Version != 3 {
		t.Error("server changed on conflict")
	}
}

func TestPushApplyConflict409(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	writeFile(t, envPath(dir), "APP_NAME=\"Changed Locally\"\nDATABASE_URL=\"postgres://user:s3cretpw@db/acme\"\nPORT=8080\n")
	// Simulate a concurrent writer bumping the environment after plan.
	f.afterPlan = func() {
		f.envs[prodID].Version++
	}
	deps, _ := testDeps(f, dir)
	_, err := Push(context.Background(), deps, cfg, PushOptions{Yes: true})
	if err == nil {
		t.Fatal("expected apply conflict error")
	}
	for _, want := range []string{"version conflict", "server is now at v4", "local base v3", "Nothing was applied", "nexora pull --force"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("conflict error %q missing %q", err, want)
		}
	}
	if cfg.BaseVersion != 3 || cfg.BaseETag != "env-"+prodID+"-v3" {
		t.Errorf("config mutated on apply conflict: %+v", cfg)
	}
	if strings.Contains(readFile(t, examplePath(dir)), "Changed Locally") {
		t.Error("example file regenerated on failed apply")
	}
	if f.env(prodID).Vars["APP_NAME"].Value != "Acme Web" {
		t.Errorf("server variable changed despite conflict: %+v", f.env(prodID).Vars["APP_NAME"])
	}
}

func TestPushPreservesServerSecretInExample(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	// Add a server-side secret whose name does not look secret.
	prod := f.env(prodID)
	f.mu.Lock()
	prod.Vars["MY_FLAG"] = api.SyncVariable{Key: "MY_FLAG", Value: "old-hidden", IsSecret: true, ValueType: "STRING"}
	prod.Version = 4
	f.mu.Unlock()
	// Pull v4 so base and .env/.env.example reflect the server's secret flag.
	deps, _ := testDeps(f, dir)
	if _, err := Pull(context.Background(), deps, cfg, PullOptions{}); err != nil {
		t.Fatalf("Pull v4: %v", err)
	}
	if !strings.Contains(readFile(t, examplePath(dir)), "MY_FLAG=\n") {
		t.Fatalf("example did not blank server-flagged secret:\n%s", readFile(t, examplePath(dir)))
	}
	// Modify MY_FLAG locally and push; server keeps IsSecret=true.
	content := readFile(t, envPath(dir))
	writeFile(t, envPath(dir), strings.Replace(content, "old-hidden", "new-hidden-value", 1))
	res, err := Push(context.Background(), deps, cfg, PushOptions{Yes: true})
	if err != nil {
		t.Fatalf("Push: %v", err)
	}
	if res.Updated != 1 || res.Version != 5 {
		t.Errorf("result = %+v", res)
	}
	env := f.env(prodID)
	if !env.Vars["MY_FLAG"].IsSecret || env.Vars["MY_FLAG"].Value != "new-hidden-value" {
		t.Errorf("server should preserve secret metadata: %+v", env.Vars["MY_FLAG"])
	}
	example := readFile(t, examplePath(dir))
	if strings.Contains(example, "new-hidden-value") || strings.Contains(example, "old-hidden") {
		t.Errorf("example leaked manually-classified secret:\n%s", example)
	}
	if !strings.Contains(example, "MY_FLAG=\n") {
		t.Errorf("example should keep MY_FLAG blank:\n%s", example)
	}
}

func TestPushMissingOrInvalidLocalFile(t *testing.T) {
	f, cfg, dir := standardFixture(t)
	deps, _ := testDeps(f, dir)
	writeFile(t, envPath(dir), "BAD LINE HERE\n")
	_, err := Push(context.Background(), deps, cfg, PushOptions{})
	if err == nil || !strings.Contains(err.Error(), "invalid") {
		t.Fatalf("expected invalid local error, got %v", err)
	}
	if strings.Contains(err.Error(), "BAD LINE HERE") {
		t.Errorf("error leaked content: %v", err)
	}
	if f.countRequests("POST", "/plan") != 0 {
		t.Error("plan called with invalid local file")
	}
	if err := os.Remove(envPath(dir)); err != nil {
		t.Fatal(err)
	}
	_, err = Push(context.Background(), deps, cfg, PushOptions{})
	if err == nil || !strings.Contains(err.Error(), "not found") {
		t.Fatalf("expected missing file error, got %v", err)
	}
}
