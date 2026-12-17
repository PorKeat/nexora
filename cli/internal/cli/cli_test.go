package cli

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	stdsync "sync"
	"testing"
	"time"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

const (
	cliToken   = "nexora_cli_token_for_tests"
	cliProjID  = "11111111-1111-4111-8111-111111111111"
	cliProdID  = "22222222-2222-4222-8222-222222222222"
	cliStageID = "33333333-3333-4333-8333-333333333333"
)

type cliFakeEnv struct {
	version int64
	vars    map[string]api.SyncVariable
}

type cliFake struct {
	t   *testing.T
	mu  stdsync.Mutex
	srv *httptest.Server

	envs map[string]*cliFakeEnv
	// logoutStatus, when non-zero, makes cli/logout fail with that status.
	logoutStatus int
}

func newCLIFake(t *testing.T) *cliFake {
	f := &cliFake{
		t: t,
		envs: map[string]*cliFakeEnv{
			cliStageID: {
				version: 1,
				vars: map[string]api.SyncVariable{
					"APP_NAME": {Key: "APP_NAME", Value: "Acme Web Staging", IsSecret: false, ValueType: "STRING"},
					"API_KEY":  {Key: "API_KEY", Value: "super-secret-key", IsSecret: true, ValueType: "STRING"},
				},
			},
			cliProdID: {
				version: 3,
				vars: map[string]api.SyncVariable{
					"APP_NAME":    {Key: "APP_NAME", Value: "Acme Web Prod", IsSecret: false, ValueType: "STRING"},
					"DB_PASSWORD": {Key: "DB_PASSWORD", Value: "prod-secret", IsSecret: true, ValueType: "STRING"},
				},
			},
		},
	}
	f.srv = httptest.NewServer(http.HandlerFunc(f.handle))
	t.Cleanup(f.srv.Close)
	return f
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, status int, code, msg string, details map[string]any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(map[string]any{
		"error": map[string]any{"code": code, "message": msg, "details": details, "requestId": "req-cli-test"},
	})
}

func (f *cliFake) etag(envID string) string {
	f.mu.Lock()
	defer f.mu.Unlock()
	return fmt.Sprintf("env-%s-v%d", envID, f.envs[envID].version)
}

func (f *cliFake) handle(w http.ResponseWriter, r *http.Request) {
	body, _ := io.ReadAll(r.Body)
	if r.URL.Path == "/api/v1/auth/cli/login" {
		var req api.LoginRequest
		_ = json.Unmarshal(body, &req)
		if req.Email == "mfa@acme.dev" {
			if req.Code != "123456" && req.Code != "recovery-code" {
				if req.Code == "" {
					writeErr(w, 401, "MFA_REQUIRED", "Enter the code from your authenticator app", nil)
				} else {
					writeErr(w, 401, "INVALID_MFA_CODE", "The verification code is invalid or has expired", nil)
				}
				return
			}
		} else if req.Email != "alice@acme.dev" || req.Password != "correct horse" {
			writeErr(w, 401, "INVALID_CREDENTIALS", "Invalid email or password", nil)
			return
		}
		writeJSON(w, 200, map[string]any{
			"token": cliToken, "tokenPrefix": "nexora_cli_tok", "expiresAt": "2027-01-15T12:00:00Z",
			"user":          map[string]any{"id": "u1", "email": req.Email, "name": "Alice Example", "mfaEnabled": req.Email == "mfa@acme.dev", "createdAt": "2026-01-01T00:00:00Z", "lastLoginAt": nil},
			"organizations": []map[string]any{{"id": "o1", "name": "Acme Corp", "slug": "acme", "role": "ADMIN"}},
		})
		return
	}
	if r.Header.Get("Authorization") != "Bearer "+cliToken {
		writeErr(w, 401, "UNAUTHENTICATED", "Authentication is required", nil)
		return
	}
	switch {
	case r.Method == "POST" && r.URL.Path == "/api/v1/auth/cli/logout":
		if f.logoutStatus != 0 {
			writeErr(w, f.logoutStatus, "INTERNAL_ERROR", "logout failed", nil)
			return
		}
		w.WriteHeader(204)
	case r.Method == "GET" && r.URL.Path == "/api/v1/cli/me":
		writeJSON(w, 200, map[string]any{
			"userId": "u1", "name": "Alice Example", "email": "alice@acme.dev",
			"tokenId": "t1", "tokenName": "Nexora CLI", "tokenType": "cli",
			"scopes": []string{"cli", "sync:read", "sync:write"}, "tokenExpiresAt": "2027-01-15T12:00:00Z",
		})
	case r.Method == "GET" && r.URL.Path == "/api/v1/cli/projects":
		writeJSON(w, 200, map[string]any{"projects": []map[string]any{{
			"id": cliProjID, "name": "Acme Web", "slug": "acme-web",
			"organizationId": "o1", "organizationName": "Acme Corp", "role": "ADMIN",
			"environments": []map[string]any{
				{"id": cliProdID, "name": "Production", "slug": "production", "type": "PRODUCTION", "accessMode": "RESTRICTED", "revealPolicy": "ADMINS", "version": 3, "variableCount": 2, "secretCount": 1, "canPull": true, "canWrite": false, "canReveal": true, "canManage": false},
				{"id": cliStageID, "name": "Staging", "slug": "staging", "type": "STAGING", "accessMode": "OPEN", "revealPolicy": "DEVELOPERS", "version": func() int64 { f.mu.Lock(); defer f.mu.Unlock(); return f.envs[cliStageID].version }(), "variableCount": func() int { f.mu.Lock(); defer f.mu.Unlock(); return len(f.envs[cliStageID].vars) }(), "secretCount": 1, "canPull": true, "canWrite": true, "canReveal": true, "canManage": false},
			},
		}}})
	case r.Method == "GET" && r.URL.Path == "/api/v1/cli/projects/"+cliProjID+"/compare":
		base := r.URL.Query().Get("base")
		target := r.URL.Query().Get("target")
		if base == target {
			writeErr(w, 422, "SAME_ENVIRONMENT", "Choose two different environments to compare", nil)
			return
		}
		if base != cliStageID || target != cliProdID {
			writeErr(w, 404, "NOT_FOUND", "Environment not found", nil)
			return
		}
		ptr := func(v string) *string { return &v }
		writeJSON(w, 200, api.CompareResponse{
			Base: api.CompareEnvironmentRef{
				ID: cliStageID, Name: "Staging", Slug: "staging", Version: 1,
				AccessMode: "OPEN", RevealPolicy: "DEVELOPERS", CanWrite: true, CanReveal: true,
			},
			Target: api.CompareEnvironmentRef{
				ID: cliProdID, Name: "Production", Slug: "production", Version: 3,
				AccessMode: "RESTRICTED", RevealPolicy: "ADMINS", CanWrite: false, CanReveal: true,
			},
			Summary: api.CompareSummary{Total: 3, Changed: 1, OnlyBase: 1, OnlyTarget: 1},
			Entries: []api.CompareEntry{
				{Key: "API_KEY", Status: "ONLY_BASE", Changed: true, BaseMasked: true, BaseIsSecret: true, BaseValueType: ptr("STRING")},
				{Key: "APP_NAME", Status: "CHANGED", Changed: true, BaseValue: ptr("Acme Web Staging"), TargetValue: ptr("Acme Web Prod"), BaseValueType: ptr("STRING"), TargetValueType: ptr("STRING")},
				{Key: "DB_PASSWORD", Status: "ONLY_TARGET", Changed: true, TargetMasked: true, TargetIsSecret: true, TargetValueType: ptr("STRING")},
			},
		})
	case strings.HasPrefix(r.URL.Path, "/api/v1/sync/environments/"):
		f.handleSync(w, r, body)
	default:
		http.NotFound(w, r)
	}
}

func (f *cliFake) handleSync(w http.ResponseWriter, r *http.Request, body []byte) {
	rest := strings.TrimPrefix(r.URL.Path, "/api/v1/sync/environments/")
	parts := strings.Split(rest, "/")
	envID := parts[0]
	action := ""
	if len(parts) == 2 {
		action = parts[1]
	}
	f.mu.Lock()
	env := f.envs[envID]
	if env == nil {
		f.mu.Unlock()
		http.NotFound(w, r)
		return
	}
	etag := fmt.Sprintf("env-%s-v%d", envID, env.version)
	name := "Staging"
	slug := "staging"
	if envID == cliProdID {
		name, slug = "Production", "production"
	}
	switch {
	case action == "" && r.Method == "GET":
		if r.Header.Get("If-None-Match") == `"`+etag+`"` {
			f.mu.Unlock()
			w.Header().Set("ETag", `"`+etag+`"`)
			w.WriteHeader(http.StatusNotModified)
			return
		}
		vars := make([]api.SyncVariable, 0, len(env.vars))
		for _, v := range env.vars {
			vars = append(vars, v)
		}
		version := env.version
		f.mu.Unlock()
		w.Header().Set("ETag", `"`+etag+`"`)
		writeJSON(w, 200, api.SyncConfig{
			EnvironmentID: envID, EnvironmentName: name, EnvironmentSlug: slug,
			ProjectID: cliProjID, ProjectName: "Acme Web", OrganizationID: "o1",
			Version: version, ETag: etag, UpdatedAt: time.Now().UTC(), Variables: vars,
		})
	case action == "status" && r.Method == "GET":
		version := env.version
		count := int64(len(env.vars))
		f.mu.Unlock()
		writeJSON(w, 200, api.SyncStatus{
			EnvironmentID: envID, EnvironmentName: name, EnvironmentSlug: slug,
			ProjectID: cliProjID, ProjectName: "Acme Web", ProjectSlug: "acme-web",
			Version: version, ETag: etag, VariableCount: count, SecretCount: 1, UpdatedAt: time.Now().UTC(),
		})
	case action == "plan" && r.Method == "POST":
		var req api.SyncPlanRequest
		_ = json.Unmarshal(body, &req)
		version := env.version
		remote := map[string]string{}
		for k, v := range env.vars {
			remote[k] = envpkg.HashValue(v.Value)
		}
		f.mu.Unlock()
		local := map[string]string{}
		for _, l := range req.Local {
			local[l.Key] = l.Hash
		}
		added, modified, deleted := []string{}, []string{}, []string{}
		unchanged := 0
		for k, h := range local {
			rh, ok := remote[k]
			if !ok {
				added = append(added, k)
			} else if rh != h {
				modified = append(modified, k)
			} else {
				unchanged++
			}
		}
		for k := range remote {
			if _, ok := local[k]; !ok {
				deleted = append(deleted, k)
			}
		}
		writeJSON(w, 200, api.SyncPlan{
			ServerVersion: version, BaseVersion: req.BaseVersion, Conflict: req.BaseVersion != version,
			UpToDate: len(added)+len(modified)+len(deleted) == 0, ETag: etag,
			Added: added, Modified: modified, Deleted: deleted, Unchanged: unchanged, TotalRemote: len(remote),
		})
	case action == "apply" && r.Method == "POST":
		var req api.SyncApplyRequest
		_ = json.Unmarshal(body, &req)
		if req.BaseVersion != env.version {
			f.mu.Unlock()
			writeErr(w, 409, "VERSION_CONFLICT", "Environment changed on the server since your last sync",
				map[string]any{"serverVersion": env.version, "baseVersion": req.BaseVersion, "etag": etag})
			return
		}
		added, updated, deleted := 0, 0, 0
		for _, up := range req.Upserts {
			if existing, ok := env.vars[up.Key]; ok {
				if existing.Value != up.Value {
					existing.Value = up.Value
					env.vars[up.Key] = existing
					updated++
				}
			} else {
				env.vars[up.Key] = api.SyncVariable{Key: up.Key, Value: up.Value, IsSecret: envpkg.LooksSecret(up.Key), ValueType: "STRING"}
				added++
			}
		}
		for _, k := range req.Deletes {
			if _, ok := env.vars[k]; ok {
				delete(env.vars, k)
				deleted++
			}
		}
		if added+updated+deleted > 0 {
			env.version++
		}
		newVersion := env.version
		f.mu.Unlock()
		writeJSON(w, 200, api.SyncApplyResult{
			Version: newVersion, ETag: fmt.Sprintf("env-%s-v%d", envID, newVersion), Changed: true,
			Added: added, Updated: updated, Deleted: deleted,
		})
	default:
		f.mu.Unlock()
		http.NotFound(w, r)
	}
}

type cliRun struct {
	code   int
	stdout string
	stderr string
}

// runCLI executes the CLI in-process with isolated buffers and working dir.
func runCLI(t *testing.T, stdin *os.File, args ...string) cliRun {
	t.Helper()
	var out, errOut bytes.Buffer
	if stdin == nil {
		devNull, err := os.Open(os.DevNull)
		if err != nil {
			t.Fatal(err)
		}
		defer devNull.Close()
		stdin = devNull
	}
	a := &app{in: stdin, out: &out, errOut: &errOut, now: time.Now, interactive: false}
	root := a.newRootCmd()
	root.SetArgs(args)
	code := 0
	if err := root.ExecuteContext(context.Background()); err != nil {
		code = a.handleError(err)
	}
	return cliRun{code: code, stdout: out.String(), stderr: errOut.String()}
}

func chdir(t *testing.T, dir string) {
	t.Helper()
	old, err := os.Getwd()
	if err != nil {
		t.Fatal(err)
	}
	if err := os.Chdir(dir); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = os.Chdir(old) })
}

func isolateHome(t *testing.T) string {
	t.Helper()
	home := t.TempDir()
	t.Setenv("HOME", home)
	t.Setenv("XDG_CONFIG_HOME", filepath.Join(home, ".config"))
	t.Setenv("AppData", filepath.Join(home, "AppData"))
	t.Setenv("NEXORA_TOKEN", "")
	t.Setenv("NEXORA_API_URL", "")
	t.Setenv("NO_COLOR", "1")
	return home
}

func passwordFile(t *testing.T, password string) *os.File {
	t.Helper()
	path := filepath.Join(t.TempDir(), "password.txt")
	if err := os.WriteFile(path, []byte(password+"\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	f, err := os.Open(path)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { f.Close() })
	return f
}

func globalConfigPath(t *testing.T) string {
	t.Helper()
	dir, err := os.UserConfigDir()
	if err != nil {
		t.Fatalf("UserConfigDir: %v", err)
	}
	return filepath.Join(dir, "nexora", "config.json")
}

func TestVersionCommand(t *testing.T) {
	res := runCLI(t, nil, "version")
	if res.code != 0 || res.stdout != "nexora "+Version+"\n" {
		t.Errorf("version: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
}

func TestLoginWhoamiProjectsLogoutFlow(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	work := t.TempDir()
	chdir(t, work)

	// Wrong password: error printed, no "run nexora login" advice, exit 1.
	res := runCLI(t, passwordFile(t, "wrong"), "login", "--api-url", fake.srv.URL, "--email", "alice@acme.dev", "--password-stdin")
	if res.code != 1 {
		t.Errorf("wrong password exit = %d, want 1", res.code)
	}
	if !strings.Contains(res.stderr, "error: Invalid email or password") {
		t.Errorf("stderr = %q", res.stderr)
	}
	if strings.Contains(res.stderr, "Run 'nexora login'") {
		t.Errorf("login error should not advise running nexora login: %q", res.stderr)
	}

	// Successful login with password on stdin.
	res = runCLI(t, passwordFile(t, "correct horse"), "login", "--api-url", fake.srv.URL, "--email", "alice@acme.dev", "--password-stdin", "--token-name", "CI token")
	if res.code != 0 {
		t.Fatalf("login failed: code=%d stderr=%q", res.code, res.stderr)
	}
	if res.stdout != "Logged in as Alice Example alice@acme.dev\n" {
		t.Errorf("login stdout = %q", res.stdout)
	}
	if strings.Contains(res.stdout+res.stderr, cliToken) {
		t.Errorf("login output leaked token")
	}
	cfgPath := globalConfigPath(t)
	if runtime.GOOS != "windows" {
		if info, err := os.Stat(cfgPath); err != nil {
			t.Fatalf("global config not created at %s: %v", cfgPath, err)
		} else if info.Mode().Perm() != 0o600 {
			t.Errorf("global config mode = %o, want 600", info.Mode().Perm())
		}
		if info, err := os.Stat(filepath.Dir(cfgPath)); err != nil {
			t.Fatal(err)
		} else if info.Mode().Perm() != 0o700 {
			t.Errorf("global config dir mode = %o, want 700", info.Mode().Perm())
		}
	}
	raw, err := os.ReadFile(cfgPath)
	if err != nil {
		t.Fatal(err)
	}
	var saved config.GlobalConfig
	if err := json.Unmarshal(raw, &saved); err != nil {
		t.Fatal(err)
	}
	if saved.Token != cliToken || saved.TokenPrefix != "nexora_cli_tok" || saved.APIURL != fake.srv.URL || saved.Email != "alice@acme.dev" || saved.Name != "Alice Example" || saved.TokenExpiresAt != "2027-01-15T12:00:00Z" {
		t.Errorf("saved global config = %+v", saved)
	}

	// whoami prints metadata but never the token.
	res = runCLI(t, nil, "whoami")
	if res.code != 0 {
		t.Fatalf("whoami: code=%d stderr=%q", res.code, res.stderr)
	}
	for _, want := range []string{"Alice Example", "alice@acme.dev", "Nexora CLI", "cli, sync:read, sync:write", "2027-01-15T12:00:00Z"} {
		if !strings.Contains(res.stdout, want) {
			t.Errorf("whoami output missing %q:\n%s", want, res.stdout)
		}
	}
	if strings.Contains(res.stdout+res.stderr, cliToken) {
		t.Errorf("whoami leaked token")
	}

	// projects lists org, project, role, environment rows and capabilities.
	res = runCLI(t, nil, "projects")
	if res.code != 0 {
		t.Fatalf("projects: code=%d stderr=%q", res.code, res.stderr)
	}
	for _, want := range []string{
		"Acme Corp", "Acme Web (acme-web)", "role: ADMIN",
		"Production", "production", "v3", "RESTRICTED", "pull, reveal", cliProdID,
		"Staging", "staging", "v1", "OPEN", "pull, write, reveal", cliStageID,
	} {
		if !strings.Contains(res.stdout, want) {
			t.Errorf("projects output missing %q:\n%s", want, res.stdout)
		}
	}
	if strings.Contains(res.stdout, "super-secret-key") {
		t.Errorf("projects leaked a value")
	}

	// A project command without .nexora.json fails with a helpful error.
	res = runCLI(t, nil, "status")
	if res.code != 1 || !strings.Contains(res.stderr, "no .nexora.json found") || !strings.Contains(res.stderr, "nexora init") {
		t.Errorf("status without project: code=%d stderr=%q", res.code, res.stderr)
	}

	// logout revokes and clears the stored token.
	res = runCLI(t, nil, "logout")
	if res.code != 0 || !strings.Contains(res.stdout, "Logged out. CLI token revoked.") {
		t.Fatalf("logout: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	raw, _ = os.ReadFile(cfgPath)
	var after config.GlobalConfig
	_ = json.Unmarshal(raw, &after)
	if after.Token != "" || after.TokenPrefix != "" || after.Email != "" || after.Name != "" || after.TokenExpiresAt != "" {
		t.Errorf("logout did not clear token fields: %+v", after)
	}
	if after.APIURL != fake.srv.URL {
		t.Errorf("logout should keep api_url: %+v", after)
	}
	res = runCLI(t, nil, "whoami")
	if res.code != 1 || !strings.Contains(res.stderr, "not logged in") {
		t.Errorf("whoami after logout: code=%d stderr=%q", res.code, res.stderr)
	}
}

func TestLoginMFAViaFlag(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	// Missing code in non-interactive mode -> error without blocking.
	res := runCLI(t, passwordFile(t, "anything"), "login", "--api-url", fake.srv.URL, "--email", "mfa@acme.dev", "--password-stdin")
	if res.code != 1 || !strings.Contains(res.stderr, "--code") {
		t.Errorf("MFA missing code: code=%d stderr=%q", res.code, res.stderr)
	}
	// Wrong code -> error, no login advice.
	res = runCLI(t, passwordFile(t, "anything"), "login", "--api-url", fake.srv.URL, "--email", "mfa@acme.dev", "--password-stdin", "--code", "000000")
	if res.code != 1 || !strings.Contains(res.stderr, "verification code is invalid") {
		t.Errorf("MFA wrong code: code=%d stderr=%q", res.code, res.stderr)
	}
	if strings.Contains(res.stderr, "Run 'nexora login'") {
		t.Errorf("wrong MFA code should not advise login: %q", res.stderr)
	}
	// Correct code -> success.
	res = runCLI(t, passwordFile(t, "anything"), "login", "--api-url", fake.srv.URL, "--email", "mfa@acme.dev", "--password-stdin", "--code", "123456")
	if res.code != 0 || !strings.Contains(res.stdout, "Logged in as Alice Example mfa@acme.dev") {
		t.Errorf("MFA login: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	// Recovery code also works.
	res = runCLI(t, passwordFile(t, "anything"), "login", "--api-url", fake.srv.URL, "--email", "mfa@acme.dev", "--password-stdin", "--code", "recovery-code")
	if res.code != 0 {
		t.Errorf("MFA recovery login: code=%d stderr=%q", res.code, res.stderr)
	}
}

func TestLoginNonInteractiveRequiresPasswordStdin(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	res := runCLI(t, nil, "login", "--api-url", fake.srv.URL, "--email", "alice@acme.dev")
	if res.code != 1 || !strings.Contains(res.stderr, "--password-stdin") {
		t.Errorf("login without stdin: code=%d stderr=%q", res.code, res.stderr)
	}
}

func TestEnvVarTokenNotStoredOnDisk(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	work := t.TempDir()
	chdir(t, work)
	t.Setenv("NEXORA_TOKEN", cliToken)
	t.Setenv("NEXORA_API_URL", fake.srv.URL)

	res := runCLI(t, nil, "whoami")
	if res.code != 0 || !strings.Contains(res.stdout, "Alice Example") {
		t.Fatalf("whoami with NEXORA_TOKEN: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	// No config file should have been written containing the env token.
	cfgPath := globalConfigPath(t)
	if data, err := os.ReadFile(cfgPath); err == nil && strings.Contains(string(data), cliToken) {
		t.Fatalf("NEXORA_TOKEN was written to disk: %s", data)
	}
	// Logout with NEXORA_TOKEN does not clear the environment and notes it.
	res = runCLI(t, nil, "logout")
	if res.code != 0 || !strings.Contains(res.stdout, "NEXORA_TOKEN") {
		t.Errorf("logout with env token: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
}

func TestLogoutWarnsWhenRevocationFails(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	fake.logoutStatus = 500
	work := t.TempDir()
	chdir(t, work)
	res := runCLI(t, passwordFile(t, "correct horse"), "login", "--api-url", fake.srv.URL, "--email", "alice@acme.dev", "--password-stdin")
	if res.code != 0 {
		t.Fatalf("login: %s", res.stderr)
	}
	res = runCLI(t, nil, "logout")
	if res.code != 0 {
		t.Errorf("logout code = %d, want 0 despite warning", res.code)
	}
	if !strings.Contains(res.stderr, "warning: could not revoke token") {
		t.Errorf("expected warning, stderr = %q", res.stderr)
	}
	if !strings.Contains(res.stdout, "Logged out locally") {
		t.Errorf("stdout = %q", res.stdout)
	}
}

func TestProjectWorkflowInitStatusDiffPushRun(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	work := t.TempDir()
	chdir(t, work)

	login := runCLI(t, passwordFile(t, "correct horse"), "login", "--api-url", fake.srv.URL, "--email", "alice@acme.dev", "--password-stdin")
	if login.code != 0 {
		t.Fatalf("login: %s", login.stderr)
	}

	// init selects staging, pulls, writes config + files.
	res := runCLI(t, nil, "init", "--project", "acme-web", "--env", "staging")
	if res.code != 0 {
		t.Fatalf("init failed: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	for _, want := range []string{"Initialized Nexora project:", "Staging (staging)", "Pulled Staging v1 (2 variables, 1 secrets) -> .env"} {
		if !strings.Contains(res.stdout, want) {
			t.Errorf("init stdout missing %q:\n%s", want, res.stdout)
		}
	}
	if _, err := os.Stat(filepath.Join(work, ".nexora.json")); err != nil {
		t.Fatalf(".nexora.json missing: %v", err)
	}
	envData, _ := os.ReadFile(filepath.Join(work, ".env"))
	if !strings.Contains(string(envData), "APP_NAME=\"Acme Web Staging\"") || !strings.Contains(string(envData), "super-secret-key") {
		t.Errorf(".env content = %q", envData)
	}
	exampleData, _ := os.ReadFile(filepath.Join(work, ".env.example"))
	if strings.Contains(string(exampleData), "super-secret-key") || !strings.Contains(string(exampleData), "API_KEY=\n") {
		t.Errorf(".env.example content = %q", exampleData)
	}

	// status: in sync, exit 0.
	res = runCLI(t, nil, "status")
	if res.code != 0 || !strings.Contains(res.stdout, "in sync") {
		t.Errorf("status: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	// diff: no differences, exit 0, fast path.
	res = runCLI(t, nil, "diff")
	if res.code != 0 || !strings.Contains(res.stdout, "No differences") {
		t.Errorf("diff clean: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}

	// diff with local changes exits 1 and prints the change without secret values.
	envData = append(envData, []byte("NEW_FLAG=on\n")...)
	if err := os.WriteFile(filepath.Join(work, ".env"), envData, 0o600); err != nil {
		t.Fatal(err)
	}
	res = runCLI(t, nil, "diff")
	if res.code != 1 {
		t.Errorf("diff with changes exit = %d, want 1 (stdout=%q stderr=%q)", res.code, res.stdout, res.stderr)
	}
	if !strings.Contains(res.stdout, "+ NEW_FLAG=on") || strings.Contains(res.stdout, "super-secret-key") {
		t.Errorf("diff stdout = %q", res.stdout)
	}

	// push --dry-run leaves everything untouched.
	res = runCLI(t, nil, "push", "--dry-run")
	if res.code != 0 || !strings.Contains(res.stdout, "Dry run: no changes applied.") || strings.Contains(res.stdout, "super-secret-key") {
		t.Errorf("push dry-run: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	// push applies.
	res = runCLI(t, nil, "push", "--yes", "--message", "add flag")
	if res.code != 0 || !strings.Contains(res.stdout, "Pushed to Staging v2 (+1 ~0 -0") {
		t.Errorf("push: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	// diff is clean again.
	res = runCLI(t, nil, "diff")
	if res.code != 0 || !strings.Contains(res.stdout, "No differences") {
		t.Errorf("diff after push: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}

	// env lists environments.
	res = runCLI(t, nil, "env")
	if res.code != 0 ||
		!strings.Contains(res.stdout, "Current environment: Staging (staging)") ||
		!strings.Contains(res.stdout, "Available environments:") ||
		!strings.Contains(res.stdout, "Production") || !strings.Contains(res.stdout, "production") ||
		!strings.Contains(res.stdout, "Staging") || !strings.Contains(res.stdout, "staging") {
		t.Errorf("env list: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}

	// diff reports runtime errors with exit code 2.
	t.Setenv("NEXORA_API_URL", "http://127.0.0.1:1")
	res = runCLI(t, nil, "diff")
	if res.code != 2 || !strings.Contains(res.stderr, "error:") {
		t.Errorf("diff error exit = %d want 2, stderr=%q", res.code, res.stderr)
	}
	t.Setenv("NEXORA_API_URL", "")

	// run propagates the child exit code and injects environment variables.
	if runtime.GOOS != "windows" {
		res = runCLI(t, nil, "run", "--", "/bin/sh", "-c", `test "$APP_NAME" = "Acme Web Staging" && test "$NEW_FLAG" = "on"`)
		if res.code != 0 {
			t.Errorf("run env check exit = %d, stderr=%q", res.code, res.stderr)
		}
		if !strings.Contains(res.stderr, "nexora: running") || !strings.Contains(res.stderr, "Staging v2 (3 variables)") {
			t.Errorf("run stderr = %q", res.stderr)
		}
		if strings.Contains(res.stderr, "super-secret-key") {
			t.Errorf("run leaked secret value: %q", res.stderr)
		}
		res = runCLI(t, nil, "run", "--", "/bin/sh", "-c", "exit 7")
		if res.code != 7 {
			t.Errorf("run child exit code = %d, want 7 (stderr=%q)", res.code, res.stderr)
		}
		if strings.Contains(res.stderr, "error:") {
			t.Errorf("child non-zero exit should not print an error: %q", res.stderr)
		}
		res = runCLI(t, nil, "run", "--", "definitely-not-a-real-command-xyz")
		if res.code != 1 || !strings.Contains(res.stderr, "command not found") {
			t.Errorf("run missing command: code=%d stderr=%q", res.code, res.stderr)
		}
		// run does not modify .nexora.json or .env.
		cfgBefore, _ := os.ReadFile(filepath.Join(work, ".nexora.json"))
		envBefore, _ := os.ReadFile(filepath.Join(work, ".env"))
		res = runCLI(t, nil, "run", "--env", "production", "--", "/bin/sh", "-c", "true")
		if res.code != 0 || !strings.Contains(res.stderr, "Production v3 (2 variables)") {
			t.Errorf("run --env production: code=%d stderr=%q", res.code, res.stderr)
		}
		cfgAfter, _ := os.ReadFile(filepath.Join(work, ".nexora.json"))
		envAfter, _ := os.ReadFile(filepath.Join(work, ".env"))
		if !bytes.Equal(cfgBefore, cfgAfter) || !bytes.Equal(envBefore, envAfter) {
			t.Error("run --env modified .nexora.json or .env")
		}
	}

	// env switch to production then status/pull via CLI.
	res = runCLI(t, nil, "env", "production")
	if res.code != 0 || !strings.Contains(res.stdout, "Switched to Production (production). Run 'nexora pull' to download this environment.") {
		t.Errorf("env switch: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
	res = runCLI(t, nil, "pull")
	if res.code != 0 || !strings.Contains(res.stdout, "Pulled Production v3 (2 variables, 1 secrets) -> .env") {
		t.Errorf("pull after switch: code=%d stdout=%q stderr=%q", res.code, res.stdout, res.stderr)
	}
}

func TestRunUsageErrorWithoutCommand(t *testing.T) {
	isolateHome(t)
	work := t.TempDir()
	chdir(t, work)
	res := runCLI(t, nil, "run")
	if res.code != 1 || !strings.Contains(res.stderr, "no command specified") {
		t.Errorf("run without command: code=%d stderr=%q", res.code, res.stderr)
	}
}

func TestUnauthorizedAddsLoginAdvice(t *testing.T) {
	isolateHome(t)
	fake := newCLIFake(t)
	work := t.TempDir()
	chdir(t, work)
	t.Setenv("NEXORA_TOKEN", "wrong-token")
	t.Setenv("NEXORA_API_URL", fake.srv.URL)
	res := runCLI(t, nil, "whoami")
	if res.code != 1 {
		t.Errorf("whoami with bad token exit = %d", res.code)
	}
	if !strings.Contains(res.stderr, "error: Authentication is required") || !strings.Contains(res.stderr, "Run 'nexora login'") {
		t.Errorf("stderr = %q", res.stderr)
	}
}
