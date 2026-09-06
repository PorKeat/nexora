package sync

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"sort"
	"strings"
	stdsync "sync"
	"testing"
	"time"

	"github.com/nexora/nexora/cli/internal/api"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

const testToken = "nexora_test_token"

type fakeEnv struct {
	ID          string
	Name        string
	Slug        string
	ProjectID   string
	ProjectName string
	OrgID       string
	Version     int64
	Vars        map[string]api.SyncVariable
	ForbidPull  bool
}

func (e *fakeEnv) etag() string {
	return fmt.Sprintf("env-%s-v%d", e.ID, e.Version)
}

type recordedRequest struct {
	Method string
	Path   string
	Header http.Header
	Body   []byte
}

type fakeServer struct {
	t   *testing.T
	mu  stdsync.Mutex
	srv *httptest.Server

	projects []api.CLIProject
	envs     map[string]*fakeEnv

	requests []recordedRequest
	// tokens accepted; empty means accept any non-empty bearer.
	requiredToken string

	// failure injection
	planError   *api.APIError
	applyError  *api.APIError
	statusError *api.APIError
	pullError   *api.APIError
	workError   *api.APIError

	// afterPlan, when set, runs after the plan response is computed but before
	// it is written (with the server lock held) to simulate concurrent changes.
	afterPlan func()
}

func newFakeServer(t *testing.T, projects []api.CLIProject, envs []*fakeEnv) *fakeServer {
	t.Helper()
	f := &fakeServer{
		t:             t,
		projects:      projects,
		envs:          make(map[string]*fakeEnv),
		requiredToken: testToken,
	}
	for _, e := range envs {
		f.envs[e.ID] = e
	}
	f.srv = httptest.NewServer(http.HandlerFunc(f.handle))
	t.Cleanup(f.srv.Close)
	return f
}

func (f *fakeServer) client() *api.Client {
	c, err := api.NewClient(f.srv.URL, testToken)
	if err != nil {
		f.t.Fatalf("api.NewClient: %v", err)
	}
	return c
}

func (f *fakeServer) env(id string) *fakeEnv {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.envs[id]
}

func (f *fakeServer) countRequests(method, suffix string) int {
	f.mu.Lock()
	defer f.mu.Unlock()
	n := 0
	for _, r := range f.requests {
		if r.Method == method && strings.HasSuffix(r.Path, suffix) {
			n++
		}
	}
	return n
}

func (f *fakeServer) allRequests() []recordedRequest {
	f.mu.Lock()
	defer f.mu.Unlock()
	out := make([]recordedRequest, len(f.requests))
	copy(out, f.requests)
	return out
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func writeAPIError(w http.ResponseWriter, ae *api.APIError) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(ae.StatusCode)
	rid := ae.RequestID
	if rid == "" {
		rid = "req-test-1"
	}
	_ = json.NewEncoder(w).Encode(map[string]any{
		"error": map[string]any{
			"code":      ae.Code,
			"message":   ae.Message,
			"details":   ae.Details,
			"requestId": rid,
		},
	})
}

func (f *fakeServer) handle(w http.ResponseWriter, r *http.Request) {
	body, _ := io.ReadAll(r.Body)
	f.mu.Lock()
	f.requests = append(f.requests, recordedRequest{Method: r.Method, Path: r.URL.Path, Header: r.Header.Clone(), Body: body})
	f.mu.Unlock()

	if r.URL.Path == "/api/v1/auth/cli/login" {
		f.handleLogin(w, r, body)
		return
	}
	if r.URL.Path == "/api/v1/auth/cli/logout" {
		if f.requiredToken != "" && r.Header.Get("Authorization") != "Bearer "+f.requiredToken {
			writeAPIError(w, &api.APIError{StatusCode: 401, Code: "UNAUTHENTICATED", Message: "Authentication is required"})
			return
		}
		w.WriteHeader(http.StatusNoContent)
		return
	}
	if f.requiredToken != "" && r.Header.Get("Authorization") != "Bearer "+f.requiredToken {
		writeAPIError(w, &api.APIError{StatusCode: 401, Code: "UNAUTHENTICATED", Message: "Authentication is required"})
		return
	}

	switch {
	case r.Method == http.MethodGet && r.URL.Path == "/api/v1/cli/projects":
		f.mu.Lock()
		projects := f.projects
		f.mu.Unlock()
		writeJSON(w, 200, map[string]any{"projects": projects})
	case strings.HasPrefix(r.URL.Path, "/api/v1/sync/environments/"):
		rest := strings.TrimPrefix(r.URL.Path, "/api/v1/sync/environments/")
		parts := strings.Split(rest, "/")
		envID := parts[0]
		if len(parts) == 1 && r.Method == http.MethodGet {
			f.handlePull(w, r, envID)
			return
		}
		if len(parts) == 2 && parts[1] == "status" && r.Method == http.MethodGet {
			f.handleStatus(w, r, envID)
			return
		}
		if len(parts) == 2 && parts[1] == "plan" && r.Method == http.MethodPost {
			f.handlePlan(w, r, envID, body)
			return
		}
		if len(parts) == 2 && parts[1] == "apply" && r.Method == http.MethodPost {
			f.handleApply(w, r, envID, body)
			return
		}
		http.NotFound(w, r)
	default:
		http.NotFound(w, r)
	}
}

func (f *fakeServer) handleLogin(w http.ResponseWriter, r *http.Request, body []byte) {
	var req api.LoginRequest
	_ = json.Unmarshal(body, &req)
	if req.Email == "mfa@acme.dev" {
		if req.Code == "" {
			writeAPIError(w, &api.APIError{StatusCode: 401, Code: "MFA_REQUIRED", Message: "Enter the code from your authenticator app"})
			return
		}
		if req.Code != "123456" && req.Code != "recovery-code" {
			writeAPIError(w, &api.APIError{StatusCode: 401, Code: "INVALID_MFA_CODE", Message: "The verification code is invalid or has expired"})
			return
		}
	}
	if req.Email != "alice@acme.dev" || req.Password != "correct-password" {
		writeAPIError(w, &api.APIError{StatusCode: 401, Code: "INVALID_CREDENTIALS", Message: "Invalid email or password"})
		return
	}
	writeJSON(w, 200, map[string]any{
		"token":       "nexora_FAKE_TOKEN_VALUE",
		"tokenPrefix": "nexora_FAKE_TO",
		"expiresAt":   time.Date(2027, 1, 15, 12, 0, 0, 0, time.UTC).Format(time.RFC3339),
		"user": map[string]any{
			"id": "u1", "email": req.Email, "name": "Alice Example", "mfaEnabled": req.Email == "mfa@acme.dev",
			"createdAt": "2026-01-01T00:00:00Z", "lastLoginAt": nil,
		},
		"organizations": []map[string]any{{"id": "o1", "name": "Acme", "slug": "acme", "role": "ADMIN"}},
	})
}

func (f *fakeServer) sortedVars(e *fakeEnv) []api.SyncVariable {
	keys := make([]string, 0, len(e.Vars))
	for k := range e.Vars {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	out := make([]api.SyncVariable, 0, len(keys))
	for _, k := range keys {
		out = append(out, e.Vars[k])
	}
	return out
}

func (f *fakeServer) counts(e *fakeEnv) (int64, int64) {
	var secrets int64
	for _, v := range e.Vars {
		if v.IsSecret {
			secrets++
		}
	}
	return int64(len(e.Vars)), secrets
}

func (f *fakeServer) handleStatus(w http.ResponseWriter, r *http.Request, envID string) {
	f.mu.Lock()
	if f.statusError != nil {
		ae := f.statusError
		f.mu.Unlock()
		writeAPIError(w, ae)
		return
	}
	e := f.envs[envID]
	f.mu.Unlock()
	if e == nil {
		writeAPIError(w, &api.APIError{StatusCode: 404, Code: "NOT_FOUND", Message: "Environment not found"})
		return
	}
	f.mu.Lock()
	vc, sc := f.counts(e)
	etag := e.etag()
	resp := api.SyncStatus{
		EnvironmentID: e.ID, EnvironmentName: e.Name, EnvironmentSlug: e.Slug,
		ProjectID: e.ProjectID, ProjectName: e.ProjectName, ProjectSlug: strings.ToLower(strings.ReplaceAll(e.ProjectName, " ", "-")),
		OrganizationID: e.OrgID, OrganizationName: "Acme Corp",
		Version: e.Version, ETag: etag, VariableCount: vc, SecretCount: sc,
		UpdatedAt: time.Date(2026, 12, 16, 10, 0, 0, 0, time.UTC),
	}
	f.mu.Unlock()
	w.Header().Set("ETag", `"`+etag+`"`)
	writeJSON(w, 200, resp)
}

func (f *fakeServer) handlePull(w http.ResponseWriter, r *http.Request, envID string) {
	f.mu.Lock()
	if f.pullError != nil {
		ae := f.pullError
		f.mu.Unlock()
		writeAPIError(w, ae)
		return
	}
	e := f.envs[envID]
	if e != nil && e.ForbidPull {
		f.mu.Unlock()
		writeAPIError(w, &api.APIError{StatusCode: 403, Code: "SECRET_REVEAL_FORBIDDEN", Message: "You do not have permission to pull secrets from this environment"})
		return
	}
	if e == nil {
		f.mu.Unlock()
		writeAPIError(w, &api.APIError{StatusCode: 404, Code: "NOT_FOUND", Message: "Environment not found"})
		return
	}
	etag := e.etag()
	inm := r.Header.Get("If-None-Match")
	if inm != "" && api.UnquoteETag(inm) == etag {
		f.mu.Unlock()
		w.Header().Set("ETag", `"`+etag+`"`)
		w.WriteHeader(http.StatusNotModified)
		return
	}
	vc, sc := f.counts(e)
	resp := api.SyncConfig{
		EnvironmentID: e.ID, EnvironmentName: e.Name, EnvironmentSlug: e.Slug,
		ProjectID: e.ProjectID, ProjectName: e.ProjectName, OrganizationID: e.OrgID,
		Version: e.Version, ETag: etag, UpdatedAt: time.Date(2026, 12, 16, 10, 0, 0, 0, time.UTC),
		VariableCount: vc, SecretCount: sc, Variables: f.sortedVars(e),
	}
	f.mu.Unlock()
	w.Header().Set("ETag", `"`+etag+`"`)
	writeJSON(w, 200, resp)
}

func (f *fakeServer) handlePlan(w http.ResponseWriter, r *http.Request, envID string, body []byte) {
	var req api.SyncPlanRequest
	if err := json.Unmarshal(body, &req); err != nil {
		writeAPIError(w, &api.APIError{StatusCode: 422, Code: "INVALID_REQUEST", Message: "bad plan request"})
		return
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.planError != nil {
		writeAPIError(w, f.planError)
		return
	}
	e := f.envs[envID]
	if e == nil {
		writeAPIError(w, &api.APIError{StatusCode: 404, Code: "NOT_FOUND", Message: "Environment not found"})
		return
	}
	local := make(map[string]string, len(req.Local))
	for _, l := range req.Local {
		local[l.Key] = l.Hash
	}
	remote := make(map[string]string, len(e.Vars))
	for k, v := range e.Vars {
		remote[k] = envpkg.HashValue(v.Value)
	}
	added, modified, deleted := []string{}, []string{}, []string{}
	unchanged := 0
	for k, h := range local {
		rh, ok := remote[k]
		switch {
		case !ok:
			added = append(added, k)
		case rh != h:
			modified = append(modified, k)
		default:
			unchanged++
		}
	}
	for k := range remote {
		if _, ok := local[k]; !ok {
			deleted = append(deleted, k)
		}
	}
	sort.Strings(added)
	sort.Strings(modified)
	sort.Strings(deleted)
	upToDate := len(added) == 0 && len(modified) == 0 && len(deleted) == 0
	plan := api.SyncPlan{
		ServerVersion: e.Version, BaseVersion: req.BaseVersion, UpToDate: upToDate,
		Conflict: req.BaseVersion != e.Version, ETag: e.etag(),
		Added: added, Modified: modified, Deleted: deleted,
		Unchanged: unchanged, TotalRemote: len(remote),
	}
	if f.afterPlan != nil {
		hook := f.afterPlan
		f.afterPlan = nil
		hook()
	}
	writeJSON(w, 200, plan)
}

func (f *fakeServer) handleApply(w http.ResponseWriter, r *http.Request, envID string, body []byte) {
	var req api.SyncApplyRequest
	if err := json.Unmarshal(body, &req); err != nil {
		writeAPIError(w, &api.APIError{StatusCode: 422, Code: "INVALID_REQUEST", Message: "bad apply request"})
		return
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.applyError != nil {
		writeAPIError(w, f.applyError)
		return
	}
	e := f.envs[envID]
	if e == nil {
		writeAPIError(w, &api.APIError{StatusCode: 404, Code: "NOT_FOUND", Message: "Environment not found"})
		return
	}
	if req.BaseVersion != e.Version {
		writeAPIError(w, &api.APIError{
			StatusCode: 409, Code: "VERSION_CONFLICT",
			Message: "Environment changed on the server since your last sync",
			Details: map[string]any{"serverVersion": float64(e.Version), "baseVersion": float64(req.BaseVersion), "etag": e.etag()},
		})
		return
	}
	added, updated, deleted, unchanged := 0, 0, 0, 0
	for _, up := range req.Upserts {
		if existing, ok := e.Vars[up.Key]; ok {
			if existing.Value == up.Value {
				unchanged++
				continue
			}
			existing.Value = up.Value
			// Server preserves metadata (secret flag, value type) of existing keys.
			e.Vars[up.Key] = existing
			updated++
		} else {
			// Server auto-classifies new keys.
			secret := envpkg.LooksSecret(up.Key)
			e.Vars[up.Key] = api.SyncVariable{Key: up.Key, Value: up.Value, IsSecret: secret, ValueType: "STRING"}
			added++
		}
	}
	for _, k := range req.Deletes {
		if _, ok := e.Vars[k]; ok {
			delete(e.Vars, k)
			deleted++
		}
	}
	changed := added+updated+deleted > 0
	if changed {
		e.Version++
	}
	writeJSON(w, 200, api.SyncApplyResult{
		Version: e.Version, ETag: e.etag(), Changed: changed,
		Added: added, Updated: updated, Deleted: deleted, Unchanged: unchanged,
		Summary: map[string]any{"added": added, "updated": updated, "deleted": deleted},
	})
}
