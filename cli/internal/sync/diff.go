package sync

import (
	"context"
	"fmt"

	"github.com/nexora/nexora/cli/internal/config"
	"github.com/nexora/nexora/cli/internal/diff"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

// DiffOutcome is the result of Diff.
type DiffOutcome struct {
	Result         diff.Result
	LocalMissing   bool
	RemoteVersion  int64
	ShortCircuited bool
}

// Diff compares the local env file with the remote environment. If the local
// file is clean and the remote version equals the local base version, no
// values are downloaded (ShortCircuited). A missing local file is compared as
// an empty map.
func Diff(ctx context.Context, d Deps, cfg *config.ProjectConfig) (*DiffOutcome, error) {
	local, err := InspectLocal(cfg, d.Dir)
	if err != nil {
		return nil, fmt.Errorf("read local file %s: %w", cfg.File, err)
	}
	if local.ParseErr != nil {
		return nil, fmt.Errorf("local file %s is invalid: %v", cfg.File, local.ParseErr)
	}
	localChanged := isDirtyState(cfg, local)

	st, err := d.Client.Status(ctx, cfg.EnvironmentID)
	if err != nil {
		return nil, err
	}
	if local.Exists && !localChanged && st.Version == cfg.BaseVersion {
		return &DiffOutcome{ShortCircuited: true, RemoteVersion: st.Version}, nil
	}

	resp, _, err := d.Client.Pull(ctx, cfg.EnvironmentID, "")
	if err != nil {
		return nil, err
	}
	remote := make(map[string]diff.RemoteVar, len(resp.Variables))
	for _, v := range resp.Variables {
		remote[v.Key] = diff.RemoteVar{Value: v.Value, IsSecret: v.IsSecret}
	}
	localValues := local.Values
	if localValues == nil {
		localValues = map[string]string{}
	}
	res := diff.Compute(localValues, remote, envpkg.LooksSecret)
	return &DiffOutcome{
		Result:        res,
		LocalMissing:  !local.Exists,
		RemoteVersion: resp.Version,
	}, nil
}
