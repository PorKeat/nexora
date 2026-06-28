package api

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strconv"
	"strings"
)

// APIError is a structured error returned by the Nexora API in the form
// {"error":{"code","message","details","requestId"}}.
type APIError struct {
	StatusCode int
	Code       string
	Message    string
	Details    map[string]any
	RequestID  string
}

// Error returns the human-readable message from the server. It never includes
// request bodies, tokens, or variable values.
func (e *APIError) Error() string {
	if e.Message != "" {
		return e.Message
	}
	if e.Code != "" {
		return fmt.Sprintf("%s (HTTP %d)", e.Code, e.StatusCode)
	}
	return fmt.Sprintf("request failed with HTTP %d", e.StatusCode)
}

// DetailInt64 extracts an integer field from the error details.
func (e *APIError) DetailInt64(key string) (int64, bool) {
	if e == nil || e.Details == nil {
		return 0, false
	}
	v, ok := e.Details[key]
	if !ok {
		return 0, false
	}
	switch n := v.(type) {
	case float64:
		return int64(n), true
	case json.Number:
		i, err := n.Int64()
		return i, err == nil
	case int64:
		return n, true
	case int:
		return int64(n), true
	case string:
		i, err := strconv.ParseInt(n, 10, 64)
		return i, err == nil
	}
	return 0, false
}

// DetailString extracts a string field from the error details.
func (e *APIError) DetailString(key string) (string, bool) {
	if e == nil || e.Details == nil {
		return "", false
	}
	if s, ok := e.Details[key].(string); ok {
		return s, true
	}
	return "", false
}

// AsAPIError extracts an *APIError from err, if any.
func AsAPIError(err error) (*APIError, bool) {
	var ae *APIError
	if errors.As(err, &ae) {
		return ae, true
	}
	return nil, false
}

// IsUnauthorized reports whether err is a 401 API error.
func IsUnauthorized(err error) bool {
	ae, ok := AsAPIError(err)
	return ok && ae.StatusCode == http.StatusUnauthorized
}

// ErrorCode returns the structured API error code, or "".
func ErrorCode(err error) string {
	ae, ok := AsAPIError(err)
	if !ok {
		return ""
	}
	return ae.Code
}

// errorEnvelope mirrors the API's error body.
type errorEnvelope struct {
	Error struct {
		Code      string         `json:"code"`
		Message   string         `json:"message"`
		Details   map[string]any `json:"details"`
		RequestID string         `json:"requestId"`
	} `json:"error"`
}

// parseAPIError builds an APIError from a non-2xx response. The response body
// is parsed as the structured error envelope; if it is not JSON the HTTP
// status text is used and the body content is never echoed.
func parseAPIError(resp *http.Response) *APIError {
	ae := &APIError{StatusCode: resp.StatusCode}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err == nil && len(body) > 0 {
		var env errorEnvelope
		if jerr := json.Unmarshal(body, &env); jerr == nil && (env.Error.Code != "" || env.Error.Message != "") {
			ae.Code = env.Error.Code
			ae.Message = env.Error.Message
			ae.Details = env.Error.Details
			ae.RequestID = env.Error.RequestID
		}
	}
	if ae.RequestID == "" {
		ae.RequestID = resp.Header.Get("X-Request-Id")
	}
	if ae.Message == "" {
		status := strings.TrimSpace(fmt.Sprintf("HTTP %d %s", resp.StatusCode, http.StatusText(resp.StatusCode)))
		ae.Message = "request failed: " + status
	}
	return ae
}
