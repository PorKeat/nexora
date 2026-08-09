package sync

import (
	"context"
	"fmt"
	"strings"
	"text/tabwriter"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
)

// Capabilities renders the permission flags of an environment.
func Capabilities(e api.CLIEnvironment) string {
	var caps []string
	if e.CanPull {
		caps = append(caps, "pull")
	}
	if e.CanWrite {
		caps = append(caps, "write")
	}
	if e.CanReveal {
		caps = append(caps, "reveal")
	}
	if e.CanManage {
		caps = append(caps, "manage")
	}
	if len(caps) == 0 {
		return "-"
	}
	return strings.Join(caps, ", ")
}

func accessModeDisplay(mode string) string {
	if strings.TrimSpace(mode) == "" {
		return "-"
	}
	return mode
}

// EnvListResult is returned by ListEnvironments.
type EnvListResult struct {
	Project *api.CLIProject
	Current *api.CLIEnvironment
}

// ListEnvironments prints the current environment and lists the environments
// of the current project.
func ListEnvironments(ctx context.Context, d Deps, cfg *config.ProjectConfig) (*EnvListResult, error) {
	resp, err := d.Client.Projects(ctx)
	if err != nil {
		return nil, err
	}
	project, err := ResolveProjectEnv(resp.Projects, cfg)
	if err != nil {
		return nil, err
	}
	var current *api.CLIEnvironment
	for i := range project.Environments {
		if project.Environments[i].ID == cfg.EnvironmentID {
			e := project.Environments[i]
			current = &e
			break
		}
	}
	out := d.out()
	fmt.Fprintf(out, "Current environment: %s (%s)  id=%s  base v%d\n", cfg.EnvironmentName, cfg.EnvironmentSlug, cfg.EnvironmentID, cfg.BaseVersion)
	fmt.Fprintf(out, "Project: %s (%s)  organization: %s  role: %s\n", project.Name, project.Slug, project.OrganizationName, project.Role)
	if len(project.Environments) == 0 {
		fmt.Fprintln(out, "No accessible environments in this project.")
		return &EnvListResult{Project: project, Current: current}, nil
	}
	fmt.Fprintln(out, "\nAvailable environments:")
	tw := tabwriter.NewWriter(out, 0, 8, 2, ' ', 0)
	fmt.Fprintln(tw, "  \tNAME\tSLUG\tVERSION\tVARIABLES\tSECRETS\tACCESS\tCAPABILITIES\tID")
	for _, e := range project.Environments {
		marker := " "
		if e.ID == cfg.EnvironmentID {
			marker = "*"
		}
		fmt.Fprintf(tw, "%s\t%s\t%s\tv%d\t%d\t%d\t%s\t%s\t%s\n",
			marker, e.Name, e.Slug, e.Version, e.VariableCount, e.SecretCount,
			accessModeDisplay(e.AccessMode), Capabilities(e), e.ID)
	}
	if err := tw.Flush(); err != nil {
		return nil, err
	}
	return &EnvListResult{Project: project, Current: current}, nil
}

// EnvSwitchResult is returned by SwitchEnvironment.
type EnvSwitchResult struct {
	Changed      bool
	Environment  *api.CLIEnvironment
	PreviousID   string
	PullHintFlag string // "--force" when the local file could not be parsed
}

// SwitchEnvironment resolves query (id, slug, or name) within the current
// project and switches .nexora.json to that environment. Switching resets
// the baseline (base_version=0, base_etag="", last_synced_at="") and records
// the current local file hash as base_hash so a subsequent pull may replace
// the clean local file. Unless force is set, a local file with un-synced
// changes blocks the switch.
func SwitchEnvironment(ctx context.Context, d Deps, cfg *config.ProjectConfig, query string, force bool) (*EnvSwitchResult, error) {
	resp, err := d.Client.Projects(ctx)
	if err != nil {
		return nil, err
	}
	project, err := ResolveProjectEnv(resp.Projects, cfg)
	if err != nil {
		return nil, err
	}
	target, err := MatchEnvironment(project.Environments, query)
	if err != nil {
		return nil, fmt.Errorf("cannot switch environment: %w", err)
	}
	if target.ID == cfg.EnvironmentID {
		fmt.Fprintf(d.out(), "Already on %s (%s).\n", target.Name, target.Slug)
		return &EnvSwitchResult{Changed: false, Environment: target, PreviousID: cfg.EnvironmentID}, nil
	}

	local, err := InspectLocal(cfg, d.Dir)
	if err != nil {
		return nil, fmt.Errorf("read local file %s: %w", cfg.File, err)
	}
	dirty := isDirtyState(cfg, local)
	if dirty && !force {
		if local.ParseErr != nil {
			return nil, fmt.Errorf("local file %s could not be parsed: %v. Fix it or use 'nexora env %s --force' to switch anyway", cfg.File, local.ParseErr, query)
		}
		return nil, fmt.Errorf("local file %s has un-synced changes. Run 'nexora push' to upload them, or 'nexora env %s --force' to discard them when switching", cfg.File, query)
	}

	newHash := ""
	parseFailed := false
	if local.Exists {
		if local.ParseErr == nil {
			newHash = local.Hash
		} else {
			parseFailed = true
		}
	}
	previousID := cfg.EnvironmentID
	next := *cfg
	next.EnvironmentID = target.ID
	next.EnvironmentName = target.Name
	next.EnvironmentSlug = target.Slug
	next.BaseVersion = 0
	next.BaseETag = ""
	next.BaseHash = newHash
	next.LastSyncedAt = ""
	if err := config.SaveProject(d.Dir, &next); err != nil {
		return nil, err
	}
	*cfg = next

	res := &EnvSwitchResult{Changed: true, Environment: target, PreviousID: previousID}
	if parseFailed {
		res.PullHintFlag = "--force"
		fmt.Fprintf(d.out(), "Switched to %s (%s). Run 'nexora pull --force' to replace the unreadable local file with this environment.\n", target.Name, target.Slug)
	} else {
		fmt.Fprintf(d.out(), "Switched to %s (%s). Run 'nexora pull' to download this environment.\n", target.Name, target.Slug)
	}
	return res, nil
}
