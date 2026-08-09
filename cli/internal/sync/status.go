package sync

import (
	"context"
	"fmt"
	"text/tabwriter"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
)

// StatusReport is the result of Status.
type StatusReport struct {
	Status        *api.SyncStatus
	LocalExists   bool
	LocalDirty    bool
	RemoteChanged bool
	State         string
}

// ComputeStatusState derives the human-readable sync state.
func ComputeStatusState(localExists, localChanged, remoteChanged bool) string {
	switch {
	case !localExists:
		return "local file missing"
	case localChanged && remoteChanged:
		return "diverged — local and remote changes"
	case localChanged:
		return "local changes (ahead)"
	case remoteChanged:
		return "remote changes (behind)"
	default:
		return "in sync"
	}
}

// Status fetches remote metadata and prints a value-free status report.
func Status(ctx context.Context, d Deps, cfg *config.ProjectConfig) (*StatusReport, error) {
	local, err := InspectLocal(cfg, d.Dir)
	if err != nil {
		return nil, fmt.Errorf("read local file %s: %w", cfg.File, err)
	}
	if local.ParseErr != nil {
		return nil, fmt.Errorf("local file %s is invalid: %v", cfg.File, local.ParseErr)
	}
	st, err := d.Client.Status(ctx, cfg.EnvironmentID)
	if err != nil {
		return nil, err
	}
	localChanged := isDirtyState(cfg, local)
	remoteChanged := st.Version != cfg.BaseVersion
	state := ComputeStatusState(local.Exists, localChanged, remoteChanged)

	lastSynced := cfg.LastSyncedAt
	if lastSynced == "" {
		lastSynced = "never"
	}
	localDesc := "clean"
	if !local.Exists {
		localDesc = "missing"
	} else if localChanged {
		localDesc = "modified"
	}

	tw := tabwriter.NewWriter(d.out(), 0, 8, 2, ' ', 0)
	fmt.Fprintf(tw, "Project:\t%s (%s)\n", cfg.ProjectName, cfg.ProjectSlug)
	fmt.Fprintf(tw, "Environment:\t%s (%s)\n", cfg.EnvironmentName, cfg.EnvironmentSlug)
	fmt.Fprintf(tw, "Environment ID:\t%s\n", cfg.EnvironmentID)
	fmt.Fprintf(tw, "Local base:\tv%d\n", cfg.BaseVersion)
	fmt.Fprintf(tw, "Remote version:\tv%d\n", st.Version)
	fmt.Fprintf(tw, "Remote ETag:\t%s\n", st.ETag)
	fmt.Fprintf(tw, "Last synced:\t%s\n", lastSynced)
	fmt.Fprintf(tw, "Remote counts:\t%d variables, %d secrets\n", st.VariableCount, st.SecretCount)
	fmt.Fprintf(tw, "Local file:\t%s (%s)\n", cfg.File, localDesc)
	fmt.Fprintf(tw, "State:\t%s\n", state)
	if err := tw.Flush(); err != nil {
		return nil, err
	}
	return &StatusReport{
		Status:        st,
		LocalExists:   local.Exists,
		LocalDirty:    localChanged,
		RemoteChanged: remoteChanged,
		State:         state,
	}, nil
}
