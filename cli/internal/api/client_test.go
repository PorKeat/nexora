package api

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestNewClientValidation(t *testing.T) {
	for _, bad := range []string{"", "ftp://example.com", "example.com", "http://", "http://x?y=1"} {
		if _, err := NewClient(bad, ""); err == nil {
			t.Errorf("NewClient(%q) expected error", bad)
		}
	}
	c, err := NewClient("https://api.example.com/", "tok")
	if err != nil {
		t.Fatal(err)
	}
	if c.BaseURL != "https://api.example.com" || c.Token != "tok" {
		t.Errorf("client = %+v", c)
	}
	if c.HTTP == nil {
		t.Fatal("HTTP client not configured")
	}
	// TLS verification must be on (no InsecureSkipVerify in the transport).
	if tr, ok := c.HTTP.Transport.(*http.Transport); ok && tr.TLSClientConfig != nil && tr.TLSClientConfig.InsecureSkipVerify {
		t.Fatal("TLS verification disabled")
	}
}

func TestTLSVerificationIsAlwaysOn(t *testing.T) {
	ts := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = io.WriteString(w, `{}`)
	}))
	defer ts.Close()
	c, err := NewClient(ts.URL, "tok")
	if err != nil {
		t.Fatal(err)
	}
	_, err = c.Me(context.Background())
	if err == nil {
		t.Fatal("expected TLS verification error for self-signed certificate")
	}
	if apiErr, ok := AsAPIError(err); ok {
		t.Fatalf("expected transport error, got API error %+v", apiErr)
	}
}

func TestLoginRequestAndResponse(t *testing.T) {
	var gotMethod, gotPath, gotAuth, gotContentType string
	var body map[string]any
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotMethod, gotPath, gotAuth, gotContentType = r.Method, r.URL.Path, r.Header.Get("Authorization"), r.Header.Get("Content-Type")
		data, _ := io.ReadAll(r.Body)
		_ = json.Unmarshal(data, &body)
		w.Header().Set("Content-Type", "application/json")
		_, _ = io.WriteString(w, `{
			"token":"nexora_secret_token_value",
			"tokenPrefix":"nexora_secret",
			"expiresAt":"2027-01-15T12:00:00Z",
			"user":{"id":"u1","email":"alice@acme.dev","name":"Alice","mfaEnabled":false,"createdAt":"2026-01-01T00:00:00Z","lastLoginAt":null},
			"organizations":[{"id":"o1","name":"Acme","slug":"acme","role":"ADMIN"}]
		}`)
	}))
	defer ts.Close()
	c, err := NewClient(ts.URL, "")
	if err != nil {
		t.Fatal(err)
	}
	res, err := c.Login(context.Background(), LoginRequest{Email: "alice@acme.dev", Password: "pw", TokenName: "Nexora CLI"})
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	if gotMethod != http.MethodPost || gotPath != "/api/v1/auth/cli/login" {
		t.Errorf("request = %s %s", gotMethod, gotPath)
	}
	if gotAuth != "" {
		t.Errorf("login must not send Authorization header, got %q", gotAuth)
	}
	if !strings.HasPrefix(gotContentType, "application/json") {
		t.Errorf("content type = %q", gotContentType)
	}
	if body["email"] != "alice@acme.dev" || body["password"] != "pw" || body["tokenName"] != "Nexora CLI" {
		t.Errorf("body = %#v", body)
	}
	if _, hasCode := body["code"]; hasCode {
		t.Errorf("code should be omitted when empty: %#v", body)
	}
	if res.Token != "nexora_secret_token_value" || res.TokenPrefix != "nexora_secret" {
		t.Errorf("token fields = %+v", res)
	}
	if res.User.Name != "Alice" || res.User.LastLoginAt != nil || res.User.MFAEnabled {
		t.Errorf("user = %+v", res.User)
	}
	if res.ExpiresAt.UTC().Format("2006-01-02") != "2027-01-15" {
		t.Errorf("expiresAt = %v", res.ExpiresAt)
	}
	if len(res.Organizations) != 1 || res.Organizations[0].Slug != "acme" {
		t.Errorf("organizations = %+v", res.Organizations)
	}
}

func TestStructuredAPIErrorParsing(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusConflict)
		_, _ = io.WriteString(w, `{"error":{"code":"VERSION_CONFLICT","message":"Environment changed on the server since your last sync","details":{"serverVersion":9,"baseVersion":4,"etag":"env-x-v9"},"requestId":"req-123"}}`)
	}))
	defer ts.Close()
	c, _ := NewClient(ts.URL, "tok")
	_, err := c.Apply(context.Background(), "env-1", SyncApplyRequest{BaseVersion: 4})
	if err == nil {
		t.Fatal("expected error")
	}
	ae, ok := AsAPIError(err)
	if !ok {
		t.Fatalf("expected *APIError, got %T: %v", err, err)
	}
	if ae.StatusCode != 409 || ae.Code != "VERSION_CONFLICT" || ae.RequestID != "req-123" {
		t.Errorf("api error = %+v", ae)
	}
	if ae.Message != "Environment changed on the server since your last sync" {
		t.Errorf("message = %q", ae.Message)
	}
	if sv, ok := ae.DetailInt64("serverVersion"); !ok || sv != 9 {
		t.Errorf("serverVersion detail = %d, %v", sv, ok)
	}
	if bv, ok := ae.DetailInt64("baseVersion"); !ok || bv != 4 {
		t.Errorf("baseVersion detail = %d, %v", bv, ok)
	}
	if et, ok := ae.DetailString("etag"); !ok || et != "env-x-v9" {
		t.Errorf("etag detail = %q, %v", et, ok)
	}
	if ErrorCode(err) != "VERSION_CONFLICT" {
		t.Errorf("ErrorCode = %q", ErrorCode(err))
	}
	if ae.Error() != "Environment changed on the server since your last sync" {
		t.Errorf("Error() = %q", ae.Error())
	}
}

func TestAPIErrorFallbacksAndRequestIDHeader(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Request-Id", "hdr-request-id")
		w.WriteHeader(http.StatusBadGateway)
		_, _ = io.WriteString(w, `<html>proxy error with internal details</html>`)
	}))
	defer ts.Close()
	c, _ := NewClient(ts.URL, "tok")
	_, err := c.Me(context.Background())
	ae, ok := AsAPIError(err)
	if !ok {
		t.Fatalf("expected APIError, got %v", err)
	}
	if ae.StatusCode != 502 || ae.RequestID != "hdr-request-id" {
		t.Errorf("api error = %+v", ae)
	}
	if strings.Contains(ae.Error(), "internal details") {
		t.Errorf("unstructured body must not be echoed: %q", ae.Error())
	}
	if !strings.Contains(ae.Error(), "502") {
		t.Errorf("fallback message should mention status: %q", ae.Error())
	}
	if _, ok := ae.DetailInt64("missing"); ok {
		t.Error("missing detail should not be ok")
	}
}

func TestUnauthorizedIsDetected(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusUnauthorized)
		_, _ = io.WriteString(w, `{"error":{"code":"INVALID_TOKEN","message":"Authentication is required"}}`)
	}))
	defer ts.Close()
	c, _ := NewClient(ts.URL, "tok")
	_, err := c.Me(context.Background())
	if !IsUnauthorized(err) {
		t.Errorf("IsUnauthorized(%v) = false", err)
	}
}

func TestPullIfNoneMatchAnd304(t *testing.T) {
	var gotIfNoneMatch, gotAuth, gotPath string
	call := 0
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		call++
		gotIfNoneMatch, gotAuth, gotPath = r.Header.Get("If-None-Match"), r.Header.Get("Authorization"), r.URL.Path
		if call == 1 {
			w.Header().Set("ETag", `"env-e1-v3"`)
			w.WriteHeader(http.StatusNotModified)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = io.WriteString(w, `{
			"environmentId":"e1","environmentName":"Production","environmentSlug":"production",
			"projectId":"p1","projectName":"Acme Web","organizationId":"o1",
			"version":3,"etag":"env-e1-v3","updatedAt":"2026-12-16T10:00:00Z",
			"variableCount":2,"secretCount":1,
			"variables":[
				{"key":"APP_NAME","value":"Web","isSecret":false,"valueType":"STRING","description":""},
				{"key":"API_KEY","value":"secret-value","isSecret":true,"valueType":"STRING","description":"key","expiresAt":null}
			]
		}`)
	}))
	defer ts.Close()
	c, _ := NewClient(ts.URL, "tok-123")
	cfg, notModified, err := c.Pull(context.Background(), "e1", "env-e1-v3")
	if err != nil {
		t.Fatalf("Pull 304: %v", err)
	}
	if !notModified || cfg != nil {
		t.Errorf("expected 304 with nil config, got cfg=%+v notModified=%v", cfg, notModified)
	}
	if gotIfNoneMatch != `"env-e1-v3"` {
		t.Errorf("If-None-Match = %q, want quoted etag", gotIfNoneMatch)
	}
	if gotAuth != "Bearer tok-123" {
		t.Errorf("Authorization = %q", gotAuth)
	}
	if gotPath != "/api/v1/sync/environments/e1" {
		t.Errorf("path = %q", gotPath)
	}

	cfg, notModified, err = c.Pull(context.Background(), "e1", "")
	if err != nil {
		t.Fatalf("Pull 200: %v", err)
	}
	if notModified || cfg == nil {
		t.Fatalf("expected 200 config, got cfg=%v notModified=%v", cfg, notModified)
	}
	if gotIfNoneMatch != "" {
		t.Errorf("If-None-Match should be omitted for empty etag, got %q", gotIfNoneMatch)
	}
	if cfg.Version != 3 || cfg.ETag != "env-e1-v3" || len(cfg.Variables) != 2 {
		t.Errorf("config = %+v", cfg)
	}
	if !cfg.Variables[1].IsSecret || cfg.Variables[1].Value != "secret-value" {
		t.Errorf("variable = %+v", cfg.Variables[1])
	}
}

func TestStatusAndMeAndProjectsDecode(t *testing.T) {
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/api/v1/sync/environments/e1/status":
			_, _ = io.WriteString(w, `{"environmentId":"e1","environmentName":"Staging","environmentSlug":"staging","projectId":"p1","projectName":"Acme","projectSlug":"acme","organizationId":"o1","organizationName":"Acme Org","version":5,"etag":"env-e1-v5","variableCount":4,"secretCount":2,"updatedAt":"2026-12-16T10:00:00Z","lastSyncedAt":null}`)
		case "/api/v1/cli/me":
			_, _ = io.WriteString(w, `{"userId":"u1","name":"Alice","email":"alice@acme.dev","tokenId":"t1","tokenName":"Nexora CLI","tokenType":"cli","scopes":["cli","sync:read","sync:write"],"tokenExpiresAt":"2027-01-15T12:00:00Z"}`)
		case "/api/v1/cli/projects":
			_, _ = io.WriteString(w, `{"projects":[{"id":"p1","name":"Acme","slug":"acme","organizationId":"o1","organizationName":"Acme Org","role":"ADMIN","environments":[{"id":"e1","name":"Staging","slug":"staging","type":"STAGING","accessMode":"RESTRICTED","revealPolicy":"ADMINS","version":5,"variableCount":4,"secretCount":2,"canPull":true,"canWrite":true,"canReveal":true,"canManage":false}]}]}`)
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer ts.Close()
	c, _ := NewClient(ts.URL, "tok")
	ctx := context.Background()
	st, err := c.Status(ctx, "e1")
	if err != nil {
		t.Fatalf("Status: %v", err)
	}
	if st.Version != 5 || st.ETag != "env-e1-v5" || st.VariableCount != 4 || st.SecretCount != 2 || st.LastSyncedAt != nil {
		t.Errorf("status = %+v", st)
	}
	me, err := c.Me(ctx)
	if err != nil {
		t.Fatalf("Me: %v", err)
	}
	if me.UserID != "u1" || me.TokenName != "Nexora CLI" || len(me.Scopes) != 3 || me.ProjectID != "" {
		t.Errorf("me = %+v", me)
	}
	pr, err := c.Projects(ctx)
	if err != nil {
		t.Fatalf("Projects: %v", err)
	}
	if len(pr.Projects) != 1 || len(pr.Projects[0].Environments) != 1 {
		t.Fatalf("projects = %+v", pr)
	}
	e := pr.Projects[0].Environments[0]
	if e.AccessMode != "RESTRICTED" || e.RevealPolicy != "ADMINS" || !e.CanPull || e.CanManage {
		t.Errorf("environment = %+v", e)
	}
}

func TestPlanAndApplyRequestShapes(t *testing.T) {
	type captured struct {
		path string
		body map[string]any
	}
	var reqs []captured
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		data, _ := io.ReadAll(r.Body)
		var m map[string]any
		_ = json.Unmarshal(data, &m)
		reqs = append(reqs, captured{path: r.URL.Path, body: m})
		w.Header().Set("Content-Type", "application/json")
		if strings.HasSuffix(r.URL.Path, "/plan") {
			_, _ = io.WriteString(w, `{"serverVersion":5,"baseVersion":3,"upToDate":false,"conflict":false,"etag":"env-e1-v5","added":["NEW"],"modified":["CHANGED"],"deleted":["OLD"],"unchanged":2,"totalRemote":4}`)
		} else {
			_, _ = io.WriteString(w, `{"version":6,"etag":"env-e1-v6","changed":true,"added":1,"updated":1,"deleted":1,"unchanged":2,"summary":{"message":"m"}}`)
		}
	}))
	defer ts.Close()
	c, _ := NewClient(ts.URL, "tok")
	ctx := context.Background()

	plan, err := c.Plan(ctx, "e1", SyncPlanRequest{
		BaseVersion: 3,
		Local:       []LocalHash{{Key: "A", Hash: strings.Repeat("a", 64)}},
	})
	if err != nil {
		t.Fatalf("Plan: %v", err)
	}
	if plan.ServerVersion != 5 || plan.UpToDate || plan.Conflict || len(plan.Added) != 1 || len(plan.Deleted) != 1 || plan.Unchanged != 2 {
		t.Errorf("plan = %+v", plan)
	}
	if reqs[0].path != "/api/v1/sync/environments/e1/plan" {
		t.Errorf("plan path = %q", reqs[0].path)
	}
	if reqs[0].body["baseVersion"].(float64) != 3 {
		t.Errorf("plan baseVersion = %v", reqs[0].body["baseVersion"])
	}
	locals := reqs[0].body["local"].([]any)
	if len(locals) != 1 || locals[0].(map[string]any)["key"] != "A" {
		t.Errorf("plan local = %#v", locals)
	}

	res, err := c.Apply(ctx, "e1", SyncApplyRequest{
		BaseVersion: 5,
		Message:     "sync",
		Upserts:     []SyncUpsert{{Key: "NEW", Value: "v"}, {Key: "CHANGED", Value: "v2"}},
		Deletes:     []string{"OLD"},
	})
	if err != nil {
		t.Fatalf("Apply: %v", err)
	}
	if res.Version != 6 || res.ETag != "env-e1-v6" || res.Added != 1 || res.Updated != 1 || res.Deleted != 1 || res.Unchanged != 2 {
		t.Errorf("apply result = %+v", res)
	}
	if reqs[1].path != "/api/v1/sync/environments/e1/apply" {
		t.Errorf("apply path = %q", reqs[1].path)
	}
	upserts := reqs[1].body["upserts"].([]any)
	if len(upserts) != 2 {
		t.Fatalf("upserts = %#v", upserts)
	}
	upsert := upserts[0].(map[string]any)
	if upsert["key"] != "NEW" || upsert["value"] != "v" {
		t.Errorf("upsert = %#v", upsert)
	}
	if _, exists := upsert["isSecret"]; exists {
		t.Errorf("CLI must not send isSecret: %#v", upsert)
	}
	if _, exists := upsert["valueType"]; exists {
		t.Errorf("CLI must not send valueType: %#v", upsert)
	}
	deletes := reqs[1].body["deletes"].([]any)
	if len(deletes) != 1 || deletes[0] != "OLD" {
		t.Errorf("deletes = %#v", deletes)
	}
}

func TestDoTimeout(t *testing.T) {
	// A server that blocks longer than the caller's context deadline.
	block := make(chan struct{})
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		select {
		case <-block:
		case <-r.Context().Done():
		}
	}))
	defer func() {
		close(block)
		ts.Close()
	}()
	c, _ := NewClient(ts.URL, "tok")
	// Pull uses a 60s timeout; use an already-cancelled context to fail fast.
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	_, _, err := c.Pull(ctx, "e1", "")
	if err == nil {
		t.Fatal("expected error from cancelled context")
	}
	if errors.Is(err, context.Canceled) && !strings.Contains(err.Error(), "Nexora API") {
		t.Errorf("error should be wrapped: %v", err)
	}
}

func TestQuoteETag(t *testing.T) {
	cases := map[string]string{
		"env-e1-v2":     `"env-e1-v2"`,
		`"env-e1-v2"`:   `"env-e1-v2"`,
		`W/"env-e1-v2"`: `"env-e1-v2"`,
		"":              `""`,
	}
	for in, want := range cases {
		if got := QuoteETag(in); got != want {
			t.Errorf("QuoteETag(%q) = %q, want %q", in, got, want)
		}
	}
	if got := UnquoteETag(`"env-e1-v2"`); got != "env-e1-v2" {
		t.Errorf("UnquoteETag = %q", got)
	}
}

func TestLogoutNoContent(t *testing.T) {
	var auth, path string
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		auth, path = r.Header.Get("Authorization"), r.URL.Path
		w.WriteHeader(http.StatusNoContent)
	}))
	defer ts.Close()
	c, _ := NewClient(ts.URL, "tok")
	if err := c.Logout(context.Background()); err != nil {
		t.Fatalf("Logout: %v", err)
	}
	if auth != "Bearer tok" || path != "/api/v1/auth/cli/logout" {
		t.Errorf("auth=%q path=%q", auth, path)
	}
}
