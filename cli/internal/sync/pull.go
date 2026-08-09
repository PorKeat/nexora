package sync

import (
	"context"
	"fmt"
	"strings"
	"time"

	"github.com/nexora/nexora/cli/internal/config"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

// PullOptions controls Pull.
type PullOptions struct {
	// Force allows overwriting a dirty or unparseable local env file.
	Force bool
}

// PullResult summarizes a pull.
type PullResult struct {
	UpToDate  bool
	Version   int64
	Variables int
	Secrets   int
	File      string
}

// Pull downloads the environment and writes the local env file and example
// file atomically, then updates the project baseline. A dirty local file (or a
// local file that cannot be parsed) is never overwritten unless Force is set.
func Pull(ctx context.Context, d Deps, cfg *config.ProjectConfig, opts PullOptions) (*PullResult, error) {
	local, err := InspectLocal(cfg, d.Dir)
	if err != nil {
		return nil, fmt.Errorf("read local file %s: %w", cfg.File, err)
	}
	dirty := isDirtyState(cfg, local)
	if local.Exists && local.ParseErr != nil && !opts.Force {
		return nil, fmt.Errorf("local file %s could not be parsed: %v. Fix it or use 'nexora pull --force' to overwrite", cfg.File, local.ParseErr)
	}
	if dirty && !opts.Force {
		return nil, fmt.Errorf("local file %s has un-synced changes. Run 'nexora diff' to review, 'nexora push' to upload, or 'nexora pull --force' to overwrite", cfg.File)
	}

	// Always send If-None-Match: the stored base ETag when we have one,
	// otherwise the ETag computed from the environment id and base version.
	ifNoneMatch := strings.TrimSpace(cfg.BaseETag)
	if ifNoneMatch == "" {
		ifNoneMatch = fmt.Sprintf("env-%s-v%d", cfg.EnvironmentID, cfg.BaseVersion)
	}
	resp, notModified, err := d.Client.Pull(ctx, cfg.EnvironmentID, ifNoneMatch)
	if err != nil {
		return nil, err
	}
	if notModified && (!local.Exists || strings.TrimSpace(cfg.BaseETag) == "") {
		// No confirmed server baseline is recorded yet (fresh clone with a
		// committed config, or a directory just switched to another
		// environment) and the 304 was based on a computed ETag. Fetch the
		// full environment without If-None-Match so the local file is
		// materialized from authoritative remote content instead of leaving a
		// missing or stale file in place.
		resp, notModified, err = d.Client.Pull(ctx, cfg.EnvironmentID, "")
		if err != nil {
			return nil, err
		}
	}
	if notModified {
		fmt.Fprintf(d.out(), "Already up to date (v%d)\n", cfg.BaseVersion)
		return &PullResult{UpToDate: true, Version: cfg.BaseVersion, File: cfg.File}, nil
	}

	values := make(map[string]string, len(resp.Variables))
	secrets := make(map[string]bool, len(resp.Variables))
	secretCount := 0
	for _, v := range resp.Variables {
		values[v.Key] = v.Value
		if v.IsSecret {
			secrets[v.Key] = true
			secretCount++
		}
	}
	projectName := resp.ProjectName
	if projectName == "" {
		projectName = cfg.ProjectName
	}
	envName := resp.EnvironmentName
	if envName == "" {
		envName = cfg.EnvironmentName
	}
	header := envHeader(projectName, envName, resp.Version)
	envContent := envpkg.FormatFile([]string{header}, values)
	exampleContent := envpkg.FormatExample([]string{header, exampleNote}, values, func(k string) bool { return secrets[k] })

	// Write the example first, then the env file. The project config is only
	// updated after both writes succeed, so a write error leaves the recorded
	// baseline untouched and the local file is never partially written.
	if err := envpkg.WriteFileAtomic(cfg.ExamplePath(d.Dir), exampleContent, 0o644); err != nil {
		return nil, fmt.Errorf("write %s: %w", cfg.ExampleFile, err)
	}
	if err := envpkg.WriteFileAtomic(cfg.FilePath(d.Dir), envContent, 0o600); err != nil {
		return nil, fmt.Errorf("write %s: %w", cfg.File, err)
	}

	next := *cfg
	next.BaseVersion = resp.Version
	next.BaseETag = resp.ETag
	next.BaseHash = envpkg.HashMap(values)
	next.LastSyncedAt = d.now().Format(time.RFC3339)
	if envName != "" {
		next.EnvironmentName = envName
	}
	if resp.EnvironmentSlug != "" {
		next.EnvironmentSlug = resp.EnvironmentSlug
	}
	if projectName != "" {
		next.ProjectName = projectName
	}
	if err := config.SaveProject(d.Dir, &next); err != nil {
		return nil, err
	}
	*cfg = next

	fmt.Fprintf(d.out(), "Pulled %s v%d (%d variables, %d secrets) -> %s\n", envName, resp.Version, len(values), secretCount, cfg.File)
	return &PullResult{Version: resp.Version, Variables: len(values), Secrets: secretCount, File: cfg.File}, nil
}
