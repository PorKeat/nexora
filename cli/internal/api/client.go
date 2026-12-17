package api

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

const (
	// DefaultTimeout is used for ordinary API calls.
	DefaultTimeout = 30 * time.Second
	// SyncTimeout is used for full pull and apply calls.
	SyncTimeout = 60 * time.Second

	defaultUserAgent = "nexora-cli"
)

// Client is a typed Nexora API client. TLS certificate verification is
// always on: the client uses net/http defaults and exposes no insecure option.
type Client struct {
	BaseURL   string
	Token     string
	UserAgent string
	HTTP      *http.Client
}

// NewClient validates baseURL and returns a client. token may be empty for
// unauthenticated calls such as CLI login.
func NewClient(baseURL, token string) (*Client, error) {
	raw := strings.TrimSpace(baseURL)
	if raw == "" {
		return nil, errors.New("API URL is empty")
	}
	u, err := url.Parse(raw)
	if err != nil {
		return nil, fmt.Errorf("invalid API URL %q: %w", raw, err)
	}
	if u.Scheme != "http" && u.Scheme != "https" {
		return nil, fmt.Errorf("invalid API URL %q: scheme must be http or https", raw)
	}
	if u.Host == "" {
		return nil, fmt.Errorf("invalid API URL %q: missing host", raw)
	}
	if u.RawQuery != "" || u.Fragment != "" {
		return nil, fmt.Errorf("invalid API URL %q: must not contain a query or fragment", raw)
	}
	tr := http.DefaultTransport.(*http.Transport).Clone()
	// Deliberately leave tr.TLSClientConfig nil: system roots and hostname
	// verification apply. There is no insecure skip-verify path.
	return &Client{
		BaseURL:   strings.TrimRight(raw, "/"),
		Token:     strings.TrimSpace(token),
		UserAgent: defaultUserAgent,
		HTTP:      &http.Client{Transport: tr},
	}, nil
}

// QuoteETag returns etag wrapped in double quotes as required by HTTP
// If-None-Match headers, without double-quoting an already quoted value.
func QuoteETag(etag string) string {
	e := strings.TrimSpace(etag)
	if strings.HasPrefix(e, "W/") {
		e = strings.TrimSpace(strings.TrimPrefix(e, "W/"))
	}
	if len(e) >= 2 && e[0] == '"' && e[len(e)-1] == '"' {
		return e
	}
	return `"` + e + `"`
}

// UnquoteETag strips surrounding quotes and an optional weak prefix.
func UnquoteETag(etag string) string {
	e := strings.TrimSpace(etag)
	if strings.HasPrefix(e, "W/") {
		e = strings.TrimSpace(strings.TrimPrefix(e, "W/"))
	}
	if len(e) >= 2 && e[0] == '"' && e[len(e)-1] == '"' {
		return e[1 : len(e)-1]
	}
	return e
}

// do executes an API request. out, if non-nil, receives the decoded JSON body
// for 2xx responses. A 304 response with out != nil is returned as 304 with no
// error and no decoding (callers that need 304 handling check the status).
func (c *Client) do(ctx context.Context, method, path string, body any, headers map[string]string, timeout time.Duration, out any) (int, error) {
	reqCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	var reader io.Reader
	if body != nil {
		payload, err := json.Marshal(body)
		if err != nil {
			return 0, fmt.Errorf("encode request: %w", err)
		}
		reader = bytes.NewReader(payload)
	}
	req, err := http.NewRequestWithContext(reqCtx, method, c.BaseURL+path, reader)
	if err != nil {
		return 0, err
	}
	req.Header.Set("Accept", "application/json")
	ua := c.UserAgent
	if ua == "" {
		ua = defaultUserAgent
	}
	req.Header.Set("User-Agent", ua)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if c.Token != "" {
		req.Header.Set("Authorization", "Bearer "+c.Token)
	}
	for k, v := range headers {
		if v != "" {
			req.Header.Set(k, v)
		}
	}

	httpClient := c.HTTP
	if httpClient == nil {
		tr := http.DefaultTransport.(*http.Transport).Clone()
		httpClient = &http.Client{Transport: tr}
	}
	resp, err := httpClient.Do(req)
	if err != nil {
		if errors.Is(err, context.DeadlineExceeded) {
			return 0, fmt.Errorf("request to %s timed out after %s", c.BaseURL, timeout)
		}
		return 0, fmt.Errorf("cannot reach Nexora API at %s: %w", c.BaseURL, err)
	}
	defer resp.Body.Close()

	if resp.StatusCode == http.StatusNotModified {
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 1<<20))
		return resp.StatusCode, nil
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return resp.StatusCode, parseAPIError(resp)
	}
	if out == nil || resp.StatusCode == http.StatusNoContent {
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 1<<20))
		return resp.StatusCode, nil
	}
	data, err := io.ReadAll(resp.Body)
	if err != nil {
		return resp.StatusCode, fmt.Errorf("read response: %w", err)
	}
	if len(bytes.TrimSpace(data)) == 0 {
		return resp.StatusCode, nil
	}
	if err := json.Unmarshal(data, out); err != nil {
		return resp.StatusCode, fmt.Errorf("invalid response from Nexora API (HTTP %d)", resp.StatusCode)
	}
	return resp.StatusCode, nil
}

// Login exchanges credentials (and optional MFA code) for a CLI API token.
func (c *Client) Login(ctx context.Context, req LoginRequest) (*LoginResponse, error) {
	var out LoginResponse
	if _, err := c.do(ctx, http.MethodPost, "/api/v1/auth/cli/login", req, nil, DefaultTimeout, &out); err != nil {
		return nil, err
	}
	return &out, nil
}

// Logout revokes the current CLI token.
func (c *Client) Logout(ctx context.Context) error {
	_, err := c.do(ctx, http.MethodPost, "/api/v1/auth/cli/logout", nil, nil, DefaultTimeout, nil)
	return err
}

// Me returns metadata about the current token and user.
func (c *Client) Me(ctx context.Context) (*MeResponse, error) {
	var out MeResponse
	if _, err := c.do(ctx, http.MethodGet, "/api/v1/cli/me", nil, nil, DefaultTimeout, &out); err != nil {
		return nil, err
	}
	return &out, nil
}

// Projects lists accessible projects and their environments.
func (c *Client) Projects(ctx context.Context) (*ProjectsResponse, error) {
	var out ProjectsResponse
	if _, err := c.do(ctx, http.MethodGet, "/api/v1/cli/projects", nil, nil, DefaultTimeout, &out); err != nil {
		return nil, err
	}
	return &out, nil
}

// Compare compares two environments in one project through the CLI API. The
// server compares secret values and returns them masked.
func (c *Client) Compare(ctx context.Context, projectID, baseEnvironmentID, targetEnvironmentID string) (*CompareResponse, error) {
	var out CompareResponse
	q := url.Values{}
	q.Set("base", baseEnvironmentID)
	q.Set("target", targetEnvironmentID)
	path := "/api/v1/cli/projects/" + url.PathEscape(projectID) + "/compare?" + q.Encode()
	if _, err := c.do(ctx, http.MethodGet, path, nil, nil, DefaultTimeout, &out); err != nil {
		return nil, err
	}
	return &out, nil
}

// Status returns version/count metadata for an environment without values.
func (c *Client) Status(ctx context.Context, environmentID string) (*SyncStatus, error) {
	var out SyncStatus
	path := "/api/v1/sync/environments/" + url.PathEscape(environmentID) + "/status"
	if _, err := c.do(ctx, http.MethodGet, path, nil, nil, DefaultTimeout, &out); err != nil {
		return nil, err
	}
	return &out, nil
}

// Pull fetches the full environment config. When ifNoneMatch is non-empty it
// is sent as the If-None-Match header. The boolean result reports 304 Not
// Modified (in which case cfg is nil and no values were transferred).
func (c *Client) Pull(ctx context.Context, environmentID, ifNoneMatch string) (*SyncConfig, bool, error) {
	headers := map[string]string{}
	if strings.TrimSpace(ifNoneMatch) != "" {
		headers["If-None-Match"] = QuoteETag(ifNoneMatch)
	}
	var out SyncConfig
	path := "/api/v1/sync/environments/" + url.PathEscape(environmentID)
	status, err := c.do(ctx, http.MethodGet, path, nil, headers, SyncTimeout, &out)
	if err != nil {
		return nil, false, err
	}
	if status == http.StatusNotModified {
		return nil, true, nil
	}
	return &out, false, nil
}

// Plan sends local key hashes and receives the server-computed change plan.
func (c *Client) Plan(ctx context.Context, environmentID string, req SyncPlanRequest) (*SyncPlan, error) {
	var out SyncPlan
	path := "/api/v1/sync/environments/" + url.PathEscape(environmentID) + "/plan"
	if _, err := c.do(ctx, http.MethodPost, path, req, nil, DefaultTimeout, &out); err != nil {
		return nil, err
	}
	return &out, nil
}

// Apply atomically applies upserts and deletes based on baseVersion.
func (c *Client) Apply(ctx context.Context, environmentID string, req SyncApplyRequest) (*SyncApplyResult, error) {
	var out SyncApplyResult
	path := "/api/v1/sync/environments/" + url.PathEscape(environmentID) + "/apply"
	if _, err := c.do(ctx, http.MethodPost, path, req, nil, SyncTimeout, &out); err != nil {
		return nil, err
	}
	return &out, nil
}
