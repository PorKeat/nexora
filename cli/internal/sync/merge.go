package sync

import (
	"context"
	"fmt"
	"strings"
	"time"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
	"github.com/nexora/nexora/cli/internal/diff"
	envpkg "github.com/nexora/nexora/cli/internal/env"
)

// MergeOptions controls Merge.
type MergeOptions struct {
	// Prefer resolves every conflict to "local" or "remote". Empty means ask
	// interactively for each conflicting key (or fail when non-interactive).
	Prefer string
	// DryRun prints the merge preview without changing local files or remote state.
	DryRun bool
	// Message is the optional version message when local changes are uploaded.
	Message string
}

// MergeResult summarizes a merge.
type MergeResult struct {
	DryRun       bool
	LocalMissing bool
	LocalOnly    []string
	RemoteOnly   []string
	Conflicts    []string
	ChosenLocal  []string
	ChosenRemote []string
	Unchanged    int
	Uploaded     int
	Version      int64
	File         string
}

// Merge compares the local env file with the remote environment and reconciles
// both sides: local-only keys are uploaded, remote-only keys are added locally,
// and conflicting keys are resolved by preference or interactively. No keys are
// deleted. After a successful merge both sides contain the merged map and the
// project baseline and example file are updated. Secret values are never
// printed.
func Merge(ctx context.Context, d Deps, cfg *config.ProjectConfig, opts MergeOptions) (*MergeResult, error) {
	if opts.Prefer != "" && opts.Prefer != "local" && opts.Prefer != "remote" {
		return nil, fmt.Errorf("invalid merge preference %q (use local or remote)", opts.Prefer)
	}
	local, err := InspectLocal(cfg, d.Dir)
	if err != nil {
		return nil, fmt.Errorf("read local file %s: %w", cfg.File, err)
	}
	if local.Exists && local.ParseErr != nil {
		return nil, fmt.Errorf("local file %s is invalid: %v", cfg.File, local.ParseErr)
	}
	localVals := local.Values
	if localVals == nil {
		localVals = map[string]string{}
	}

	resp, _, err := d.Client.Pull(ctx, cfg.EnvironmentID, "")
	if err != nil {
		return nil, err
	}
	remoteVals := make(map[string]string, len(resp.Variables))
	remoteSecret := make(map[string]bool, len(resp.Variables))
	for _, v := range resp.Variables {
		remoteVals[v.Key] = v.Value
		if v.IsSecret {
			remoteSecret[v.Key] = true
		}
	}

	union := make(map[string]string, len(localVals)+len(remoteVals))
	for k := range localVals {
		union[k] = ""
	}
	for k := range remoteVals {
		union[k] = ""
	}
	keys := envpkg.SortedKeys(union)

	envName := resp.EnvironmentName
	if envName == "" {
		envName = cfg.EnvironmentName
	}
	if envName == "" {
		envName = cfg.EnvironmentSlug
	}

	res := &MergeResult{DryRun: opts.DryRun, LocalMissing: !local.Exists, Version: resp.Version, File: cfg.File}
	merged := make(map[string]string, len(keys))
	type conflictItem struct {
		key           string
		local, remote string
		masked        bool
	}
	var conflictItems []conflictItem
	for _, key := range keys {
		lv, inLocal := localVals[key]
		rv, inRemote := remoteVals[key]
		switch {
		case inLocal && !inRemote:
			merged[key] = lv
			res.LocalOnly = append(res.LocalOnly, key)
		case !inLocal && inRemote:
			merged[key] = rv
			res.RemoteOnly = append(res.RemoteOnly, key)
		case lv == rv:
			merged[key] = rv
			res.Unchanged++
		default:
			conflictItems = append(conflictItems, conflictItem{
				key: key, local: lv, remote: rv,
				masked: remoteSecret[key] || envpkg.LooksSecret(key),
			})
			res.Conflicts = append(res.Conflicts, key)
		}
	}

	fmt.Fprintf(d.out(), "Merge %s (remote v%d) ↔ %s:\n", envName, resp.Version, cfg.File)
	printMergeKeys(d, "local only (upload)", res.LocalOnly)
	printMergeKeys(d, "remote only (add locally)", res.RemoteOnly)
	if len(res.Conflicts) > 0 {
		fmt.Fprintf(d.out(), "  conflicts (%d): %s\n", len(res.Conflicts), joinKeys(res.Conflicts))
	}
	fmt.Fprintf(d.out(), "  unchanged: %d\n", res.Unchanged)

	if len(conflictItems) > 0 {
		if opts.Prefer == "local" || opts.Prefer == "remote" {
			for _, item := range conflictItems {
				if opts.Prefer == "local" {
					merged[item.key] = item.local
					res.ChosenLocal = append(res.ChosenLocal, item.key)
				} else {
					merged[item.key] = item.remote
					res.ChosenRemote = append(res.ChosenRemote, item.key)
				}
			}
		} else if !opts.DryRun {
			if d.Prompt == nil {
				return nil, fmt.Errorf("merge has %d conflict(s): %s. Re-run with --prefer-local or --prefer-remote, or resolve the keys manually", len(res.Conflicts), joinKeys(res.Conflicts))
			}
			for _, item := range conflictItems {
				fmt.Fprintf(d.out(), "Conflict: %s\n  local:  %s\n  remote: %s\n",
					item.key, mergeDisplayValue(item.local, item.masked), mergeDisplayValue(item.remote, item.masked))
				choice, err := promptMergeChoice(d, item.key)
				if err != nil {
					return nil, err
				}
				if choice == "local" {
					merged[item.key] = item.local
					res.ChosenLocal = append(res.ChosenLocal, item.key)
				} else {
					merged[item.key] = item.remote
					res.ChosenRemote = append(res.ChosenRemote, item.key)
				}
			}
		}
	}

	if opts.DryRun {
		fmt.Fprintln(d.out(), "Dry run: no changes written or uploaded.")
		return res, nil
	}

	// Build upserts for keys that differ from the remote map (local-only keys and
	// conflicts resolved to the local value). No keys are deleted by merge.
	var upserts []api.SyncUpsert
	for _, key := range keys {
		rv, inRemote := remoteVals[key]
		if !inRemote || rv != merged[key] {
			upserts = append(upserts, api.SyncUpsert{Key: key, Value: merged[key]})
		}
	}
	version := resp.Version
	etag := resp.ETag
	if len(upserts) > 0 {
		applyRes, err := d.Client.Apply(ctx, cfg.EnvironmentID, api.SyncApplyRequest{
			BaseVersion: resp.Version,
			Message:     opts.Message,
			Upserts:     upserts,
		})
		if err != nil {
			if ae, ok := api.AsAPIError(err); ok && ae.Code == "VERSION_CONFLICT" {
				return nil, fmt.Errorf("remote environment changed while merging; nothing was written. Re-run 'nexora merge'")
			}
			return nil, err
		}
		version = applyRes.Version
		etag = applyRes.ETag
		res.Uploaded = len(upserts)
	}

	projectName := resp.ProjectName
	if projectName == "" {
		projectName = cfg.ProjectName
	}
	if resp.EnvironmentName != "" {
		envName = resp.EnvironmentName
	}
	header := envHeader(projectName, envName, version)
	envContent := envpkg.FormatFile([]string{header}, merged)
	isSecret := func(k string) bool { return remoteSecret[k] || envpkg.LooksSecret(k) }
	exampleContent := envpkg.FormatExample([]string{header, exampleNote}, merged, isSecret)

	if err := envpkg.WriteFileAtomic(cfg.ExamplePath(d.Dir), exampleContent, 0o644); err != nil {
		return nil, fmt.Errorf("write %s: %w", cfg.ExampleFile, err)
	}
	if err := envpkg.WriteFileAtomic(cfg.FilePath(d.Dir), envContent, 0o600); err != nil {
		return nil, fmt.Errorf("write %s: %w", cfg.File, err)
	}

	next := *cfg
	next.BaseVersion = version
	next.BaseETag = etag
	next.BaseHash = envpkg.HashMap(merged)
	next.LastSyncedAt = d.now().Format(time.RFC3339)
	if resp.ProjectName != "" {
		next.ProjectName = resp.ProjectName
	}
	if resp.EnvironmentName != "" {
		next.EnvironmentName = resp.EnvironmentName
	}
	if resp.EnvironmentSlug != "" {
		next.EnvironmentSlug = resp.EnvironmentSlug
	}
	if err := config.SaveProject(d.Dir, &next); err != nil {
		return nil, err
	}
	*cfg = next
	res.Version = version

	fmt.Fprintf(d.out(), "Merged %s v%d -> %s (uploaded %d, local choices %d, remote choices %d)\n",
		envName, version, cfg.File, res.Uploaded, len(res.ChosenLocal), len(res.ChosenRemote))
	return res, nil
}

func promptMergeChoice(d Deps, key string) (string, error) {
	for {
		answer, err := d.Prompt(fmt.Sprintf("Choose for %s [l]ocal/[r]emote: ", key))
		if err != nil {
			return "", fmt.Errorf("merge cancelled for %s: %v. Nothing was written or uploaded", key, err)
		}
		switch strings.ToLower(strings.TrimSpace(answer)) {
		case "l", "local":
			return "local", nil
		case "r", "remote":
			return "remote", nil
		default:
			fmt.Fprintln(d.errOut(), "Please answer 'l' for local or 'r' for remote.")
		}
	}
}

func printMergeKeys(d Deps, label string, keys []string) {
	if len(keys) == 0 {
		return
	}
	fmt.Fprintf(d.out(), "  %s (%d): %s\n", label, len(keys), joinKeys(keys))
}

func mergeDisplayValue(value string, masked bool) string {
	if masked {
		return diff.Mask + " (secret)"
	}
	if value == "" {
		return `(empty)`
	}
	return diff.DisplayValue(value)
}
