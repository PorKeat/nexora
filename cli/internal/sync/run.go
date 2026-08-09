package sync

import (
	"context"
	"fmt"

	"github.com/nexora/nexora/cli/internal/config"
)

// RunTarget is the resolved environment for `nexora run`.
type RunTarget struct {
	EnvironmentID   string
	EnvironmentName string
	Version         int64
	Variables       map[string]string
}

// ResolveRunTarget resolves the environment to use for `run`: the current
// project environment by default, or envQuery (id, slug, or name) resolved via
// /cli/projects within the current project. It always fetches the full sync
// config (never a conditional request) and never modifies .nexora.json or the
// local env file.
func ResolveRunTarget(ctx context.Context, d Deps, cfg *config.ProjectConfig, envQuery string) (*RunTarget, error) {
	targetID := cfg.EnvironmentID
	targetName := cfg.EnvironmentName
	if envQuery != "" {
		resp, err := d.Client.Projects(ctx)
		if err != nil {
			return nil, err
		}
		project, err := ResolveProjectEnv(resp.Projects, cfg)
		if err != nil {
			return nil, err
		}
		env, err := MatchEnvironment(project.Environments, envQuery)
		if err != nil {
			return nil, fmt.Errorf("cannot run with environment %q: %w", envQuery, err)
		}
		targetID = env.ID
		targetName = env.Name
	}
	sc, notModified, err := d.Client.Pull(ctx, targetID, "")
	if err != nil {
		return nil, err
	}
	if notModified || sc == nil {
		return nil, fmt.Errorf("unexpected empty response while loading environment")
	}
	vars := make(map[string]string, len(sc.Variables))
	for _, v := range sc.Variables {
		vars[v.Key] = v.Value
	}
	name := sc.EnvironmentName
	if name == "" {
		name = targetName
	}
	return &RunTarget{
		EnvironmentID:   targetID,
		EnvironmentName: name,
		Version:         sc.Version,
		Variables:       vars,
	}, nil
}
