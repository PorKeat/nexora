// Package api implements the Nexora HTTP API client: typed DTOs, structured
// API error parsing, and a net/http client with TLS verification always on.
package api

import "time"

// LoginRequest is the body of POST /api/v1/auth/cli/login.
type LoginRequest struct {
	Email     string `json:"email"`
	Password  string `json:"password"`
	Code      string `json:"code,omitempty"`
	TokenName string `json:"tokenName,omitempty"`
}

// User is the user summary embedded in login responses.
type User struct {
	ID          string     `json:"id"`
	Email       string     `json:"email"`
	Name        string     `json:"name"`
	MFAEnabled  bool       `json:"mfaEnabled"`
	CreatedAt   time.Time  `json:"createdAt"`
	LastLoginAt *time.Time `json:"lastLoginAt"`
}

// Organization is an organization membership returned by CLI login.
type Organization struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	Slug string `json:"slug"`
	Role string `json:"role"`
}

// LoginResponse is returned by POST /api/v1/auth/cli/login.
type LoginResponse struct {
	Token         string         `json:"token"`
	TokenPrefix   string         `json:"tokenPrefix"`
	ExpiresAt     time.Time      `json:"expiresAt"`
	User          User           `json:"user"`
	Organizations []Organization `json:"organizations"`
}

// MeResponse is returned by GET /api/v1/cli/me.
type MeResponse struct {
	UserID         string    `json:"userId"`
	Name           string    `json:"name"`
	Email          string    `json:"email"`
	TokenID        string    `json:"tokenId"`
	TokenName      string    `json:"tokenName"`
	TokenType      string    `json:"tokenType"`
	Scopes         []string  `json:"scopes"`
	TokenExpiresAt time.Time `json:"tokenExpiresAt"`
	ProjectID      string    `json:"projectId"`
	EnvironmentID  string    `json:"environmentId"`
}

// CLIEnvironment is an environment row from GET /api/v1/cli/projects.
type CLIEnvironment struct {
	ID            string `json:"id"`
	Name          string `json:"name"`
	Slug          string `json:"slug"`
	Type          string `json:"type"`
	AccessMode    string `json:"accessMode"`
	RevealPolicy  string `json:"revealPolicy"`
	Version       int64  `json:"version"`
	VariableCount int64  `json:"variableCount"`
	SecretCount   int64  `json:"secretCount"`
	CanPull       bool   `json:"canPull"`
	CanWrite      bool   `json:"canWrite"`
	CanReveal     bool   `json:"canReveal"`
	CanManage     bool   `json:"canManage"`
}

// CLIProject is a project row from GET /api/v1/cli/projects.
type CLIProject struct {
	ID               string           `json:"id"`
	Name             string           `json:"name"`
	Slug             string           `json:"slug"`
	OrganizationID   string           `json:"organizationId"`
	OrganizationName string           `json:"organizationName"`
	Role             string           `json:"role"`
	Environments     []CLIEnvironment `json:"environments"`
}

// ProjectsResponse is returned by GET /api/v1/cli/projects.
type ProjectsResponse struct {
	Projects []CLIProject `json:"projects"`
}

// SyncStatus is returned by GET /api/v1/sync/environments/{id}/status.
type SyncStatus struct {
	EnvironmentID    string     `json:"environmentId"`
	EnvironmentName  string     `json:"environmentName"`
	EnvironmentSlug  string     `json:"environmentSlug"`
	ProjectID        string     `json:"projectId"`
	ProjectName      string     `json:"projectName"`
	ProjectSlug      string     `json:"projectSlug"`
	OrganizationID   string     `json:"organizationId"`
	OrganizationName string     `json:"organizationName"`
	Version          int64      `json:"version"`
	ETag             string     `json:"etag"`
	VariableCount    int64      `json:"variableCount"`
	SecretCount      int64      `json:"secretCount"`
	UpdatedAt        time.Time  `json:"updatedAt"`
	LastSyncedAt     *time.Time `json:"lastSyncedAt"`
}

// SyncVariable is one variable in a full sync config response.
type SyncVariable struct {
	Key         string     `json:"key"`
	Value       string     `json:"value"`
	IsSecret    bool       `json:"isSecret"`
	ValueType   string     `json:"valueType"`
	Description string     `json:"description"`
	ExpiresAt   *time.Time `json:"expiresAt"`
}

// SyncConfig is returned by GET /api/v1/sync/environments/{id}.
type SyncConfig struct {
	EnvironmentID   string         `json:"environmentId"`
	EnvironmentName string         `json:"environmentName"`
	EnvironmentSlug string         `json:"environmentSlug"`
	ProjectID       string         `json:"projectId"`
	ProjectName     string         `json:"projectName"`
	OrganizationID  string         `json:"organizationId"`
	Version         int64          `json:"version"`
	ETag            string         `json:"etag"`
	UpdatedAt       time.Time      `json:"updatedAt"`
	VariableCount   int64          `json:"variableCount"`
	SecretCount     int64          `json:"secretCount"`
	Variables       []SyncVariable `json:"variables"`
}

// LocalHash is one entry of the local hash list sent to /plan.
type LocalHash struct {
	Key  string `json:"key"`
	Hash string `json:"hash"`
}

// SyncPlanRequest is the body of POST /api/v1/sync/environments/{id}/plan.
type SyncPlanRequest struct {
	BaseVersion int64       `json:"baseVersion"`
	Local       []LocalHash `json:"local"`
}

// SyncPlan is returned by POST /api/v1/sync/environments/{id}/plan.
type SyncPlan struct {
	ServerVersion int64    `json:"serverVersion"`
	BaseVersion   int64    `json:"baseVersion"`
	UpToDate      bool     `json:"upToDate"`
	Conflict      bool     `json:"conflict"`
	ETag          string   `json:"etag"`
	Added         []string `json:"added"`
	Modified      []string `json:"modified"`
	Deleted       []string `json:"deleted"`
	Unchanged     int      `json:"unchanged"`
	TotalRemote   int      `json:"totalRemote"`
}

// SyncUpsert is one upsert in an apply request. IsSecret and ValueType are
// intentionally never set by the CLI so the server auto-classifies new keys
// and preserves metadata of existing keys.
type SyncUpsert struct {
	Key       string  `json:"key"`
	Value     string  `json:"value"`
	IsSecret  *bool   `json:"isSecret,omitempty"`
	ValueType *string `json:"valueType,omitempty"`
}

// SyncApplyRequest is the body of POST /api/v1/sync/environments/{id}/apply.
type SyncApplyRequest struct {
	BaseVersion int64        `json:"baseVersion"`
	Message     string       `json:"message,omitempty"`
	Upserts     []SyncUpsert `json:"upserts,omitempty"`
	Deletes     []string     `json:"deletes,omitempty"`
}

// SyncApplyResult is returned by POST /api/v1/sync/environments/{id}/apply.
type SyncApplyResult struct {
	Version   int64          `json:"version"`
	ETag      string         `json:"etag"`
	Changed   bool           `json:"changed"`
	Added     int            `json:"added"`
	Updated   int            `json:"updated"`
	Deleted   int            `json:"deleted"`
	Unchanged int            `json:"unchanged"`
	Summary   map[string]any `json:"summary"`
}

// CompareEnvironmentRef describes one side of a CLI environment comparison.
type CompareEnvironmentRef struct {
	ID           string `json:"id"`
	Name         string `json:"name"`
	Slug         string `json:"slug"`
	Version      int64  `json:"version"`
	AccessMode   string `json:"accessMode"`
	RevealPolicy string `json:"revealPolicy"`
	CanWrite     bool   `json:"canWrite"`
	CanReveal    bool   `json:"canReveal"`
}

// CompareEntry is one variable comparison row. Secret values are omitted by
// the server and flagged with the masked booleans.
type CompareEntry struct {
	Key             string  `json:"key"`
	Status          string  `json:"status"`
	Changed         bool    `json:"changed"`
	BaseValue       *string `json:"baseValue,omitempty"`
	TargetValue     *string `json:"targetValue,omitempty"`
	BaseMasked      bool    `json:"baseMasked"`
	TargetMasked    bool    `json:"targetMasked"`
	BaseIsSecret    bool    `json:"baseIsSecret"`
	TargetIsSecret  bool    `json:"targetIsSecret"`
	BaseValueType   *string `json:"baseValueType,omitempty"`
	TargetValueType *string `json:"targetValueType,omitempty"`
}

// CompareSummary holds aggregate counts for a comparison.
type CompareSummary struct {
	Total      int64 `json:"total"`
	Same       int64 `json:"same"`
	Changed    int64 `json:"changed"`
	OnlyBase   int64 `json:"onlyBase"`
	OnlyTarget int64 `json:"onlyTarget"`
	Missing    int64 `json:"missing"`
}

// CompareResponse is returned by GET /api/v1/cli/projects/{projectId}/compare.
type CompareResponse struct {
	Base    CompareEnvironmentRef `json:"base"`
	Target  CompareEnvironmentRef `json:"target"`
	Summary CompareSummary        `json:"summary"`
	Entries []CompareEntry        `json:"entries"`
}
