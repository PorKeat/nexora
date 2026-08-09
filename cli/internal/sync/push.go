package sync

import (
	"context"
	"fmt"
	"strings"
	"time"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

const maxPushVariables = 1000

// PushOptions controls Push.
type PushOptions struct {
	Message string
	Yes     bool
	DryRun  bool
}

// PushResult summarizes a push.
type PushResult struct {
	DryRun    bool
	UpToDate  bool
	Version   int64
	Added     int
	Updated   int
	Deleted   int
	Unchanged int
}

// Push plans and applies local changes. Only hashes are sent to /plan; only
// added and modified values are sent to /apply. Deletions require --yes or an
// interactive confirmation.
func Push(ctx context.Context, d Deps, cfg *config.ProjectConfig, opts PushOptions) (*PushResult, error) {
	local, err := InspectLocal(cfg, d.Dir)
	if err != nil {
		return nil, fmt.Errorf("read local file %s: %w", cfg.File, err)
	}
	if !local.Exists {
		return nil, fmt.Errorf("local file %s not found. Run 'nexora pull' first", cfg.File)
	}
	if local.ParseErr != nil {
		return nil, fmt.Errorf("local file %s is invalid: %v", cfg.File, local.ParseErr)
	}
	values := local.Values
	if len(values) > maxPushVariables {
		return nil, fmt.Errorf("too many variables (%d); maximum is %d per push", len(values), maxPushVariables)
	}

	envName := cfg.EnvironmentName
	if envName == "" {
		envName = cfg.EnvironmentSlug
	}

	plan, err := d.Client.Plan(ctx, cfg.EnvironmentID, api.SyncPlanRequest{
		BaseVersion: cfg.BaseVersion,
		Local:       hashList(values),
	})
	if err != nil {
		return nil, err
	}

	if plan.Conflict {
		return nil, fmt.Errorf("version conflict: local base is v%d but server is v%d. Nothing was changed.\nRun 'nexora status' and 'nexora diff' to review changes. Save any local edits, run 'nexora pull --force', then retry 'nexora push'", cfg.BaseVersion, plan.ServerVersion)
	}

	if opts.DryRun {
		printPlan(d, envName, plan)
		if plan.UpToDate {
			fmt.Fprintf(d.out(), "Already in sync with %s v%d (no changes). Dry run: nothing applied.\n", envName, plan.ServerVersion)
		} else {
			fmt.Fprintln(d.out(), "Dry run: no changes applied.")
		}
		return &PushResult{
			DryRun:    true,
			UpToDate:  plan.UpToDate,
			Version:   plan.ServerVersion,
			Added:     len(plan.Added),
			Updated:   len(plan.Modified),
			Deleted:   len(plan.Deleted),
			Unchanged: plan.Unchanged,
		}, nil
	}

	if plan.UpToDate {
		next := *cfg
		next.BaseVersion = plan.ServerVersion
		next.BaseETag = plan.ETag
		next.BaseHash = envpkg.HashMap(values)
		next.LastSyncedAt = d.now().Format(time.RFC3339)
		if err := writeExample(d, &next, plan.ServerVersion, values, nil); err != nil {
			return nil, err
		}
		if err := config.SaveProject(d.Dir, &next); err != nil {
			return nil, err
		}
		*cfg = next
		fmt.Fprintf(d.out(), "Already in sync with %s v%d (no changes).\n", envName, plan.ServerVersion)
		return &PushResult{UpToDate: true, Version: plan.ServerVersion, Unchanged: plan.Unchanged}, nil
	}

	printPlan(d, envName, plan)

	if len(plan.Deleted) > 0 && !opts.Yes {
		list := joinKeys(plan.Deleted)
		if d.Prompt == nil {
			return nil, fmt.Errorf("push would delete %d remote variable(s): %s. Re-run with --yes to confirm deletion", len(plan.Deleted), list)
		}
		prompt := fmt.Sprintf("Delete %d remote variable(s): %s. Continue? [y/N] ", len(plan.Deleted), list)
		answer, perr := d.Prompt(prompt)
		if perr != nil {
			return nil, fmt.Errorf("deletion not confirmed: %v. Re-run with --yes to confirm deletion", perr)
		}
		a := strings.ToLower(strings.TrimSpace(answer))
		if a != "y" && a != "yes" {
			return nil, fmt.Errorf("deletion not confirmed. Re-run with --yes to confirm deletion")
		}
	}

	upserts := make([]api.SyncUpsert, 0, len(plan.Added)+len(plan.Modified))
	for _, k := range plan.Added {
		upserts = append(upserts, api.SyncUpsert{Key: k, Value: values[k]})
	}
	for _, k := range plan.Modified {
		upserts = append(upserts, api.SyncUpsert{Key: k, Value: values[k]})
	}
	req := api.SyncApplyRequest{
		BaseVersion: cfg.BaseVersion,
		Message:     opts.Message,
		Upserts:     upserts,
		Deletes:     plan.Deleted,
	}
	res, err := d.Client.Apply(ctx, cfg.EnvironmentID, req)
	if err != nil {
		if ae, ok := api.AsAPIError(err); ok && ae.Code == "VERSION_CONFLICT" {
			sv, _ := ae.DetailInt64("serverVersion")
			return nil, fmt.Errorf("version conflict: server is now at v%d (local base v%d). Nothing was applied.\nRun 'nexora status' and 'nexora diff' to review changes. Save any local edits, run 'nexora pull --force', then retry 'nexora push'", sv, cfg.BaseVersion)
		}
		return nil, err
	}

	next := *cfg
	next.BaseVersion = res.Version
	next.BaseETag = res.ETag
	next.BaseHash = envpkg.HashMap(values)
	next.LastSyncedAt = d.now().Format(time.RFC3339)
	if err := writeExample(d, &next, res.Version, values, nil); err != nil {
		return nil, err
	}
	if err := config.SaveProject(d.Dir, &next); err != nil {
		return nil, err
	}
	*cfg = next
	fmt.Fprintf(d.out(), "Pushed to %s v%d (+%d ~%d -%d, =%d)\n", envName, res.Version, res.Added, res.Updated, res.Deleted, res.Unchanged)
	return &PushResult{
		Version:   res.Version,
		Added:     res.Added,
		Updated:   res.Updated,
		Deleted:   res.Deleted,
		Unchanged: res.Unchanged,
	}, nil
}

// printPlan prints the change plan using key names only (never values).
func printPlan(d Deps, envName string, plan *api.SyncPlan) {
	fmt.Fprintf(d.out(), "Changes for %s (base v%d, server v%d):\n", envName, plan.BaseVersion, plan.ServerVersion)
	printKeyList(d, "added", plan.Added)
	printKeyList(d, "modified", plan.Modified)
	printKeyList(d, "deleted", plan.Deleted)
	fmt.Fprintf(d.out(), "  unchanged: %d\n", plan.Unchanged)
}

func printKeyList(d Deps, label string, keys []string) {
	if len(keys) == 0 {
		fmt.Fprintf(d.out(), "  %s (0)\n", label)
		return
	}
	fmt.Fprintf(d.out(), "  %s (%d): %s\n", label, len(keys), joinKeys(keys))
}
