package sync

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
)

// InitOptions are the flags accepted by `nexora init`.
type InitOptions struct {
	// Project is an id, slug, or name selecting the project.
	Project string
	// Env is an id, slug, or name selecting the environment.
	Env string
	// File is the local env file name relative to the project directory.
	File string
	// Force allows reinitializing an existing .nexora.json and overwriting an
	// existing local env file during the initial pull.
	Force bool
	// NoPull skips the initial pull entirely.
	NoPull bool
	// NoGitignore skips updating .gitignore.
	NoGitignore bool
}

// InitResult summarizes init.
type InitResult struct {
	Config       *config.ProjectConfig
	Project      *apiProject
	Environment  *apiEnvironment
	Gitignore    GitignoreResult
	NoGitignore  bool
	Pull         *PullResult
	LeftExisting bool
	NoPull       bool
}

// Init selects a project and environment, writes .nexora.json, protects the
// local env file via .gitignore, and performs the initial pull when safe.
func Init(ctx context.Context, d Deps, opts InitOptions) (*InitResult, error) {
	if config.ProjectExists(d.Dir) && !opts.Force {
		return nil, errors.New("already initialized: .nexora.json exists in this directory. Use 'nexora init --force' to reinitialize")
	}
	file, err := validateInitFile(opts.File)
	if err != nil {
		return nil, err
	}

	resp, err := d.Client.Projects(ctx)
	if err != nil {
		return nil, err
	}
	project, err := SelectProject(resp.Projects, opts.Project)
	if err != nil {
		return nil, err
	}
	environment, err := SelectEnvironment(project, opts.Env)
	if err != nil {
		return nil, err
	}

	cfg := &config.ProjectConfig{
		ProjectID:       project.ID,
		ProjectName:     project.Name,
		ProjectSlug:     project.Slug,
		EnvironmentID:   environment.ID,
		EnvironmentName: environment.Name,
		EnvironmentSlug: environment.Slug,
		APIURL:          d.Client.BaseURL,
		BaseVersion:     0,
		BaseETag:        "",
		BaseHash:        "",
		LastSyncedAt:    "",
		File:            file,
		ExampleFile:     config.ExampleFileFor(file),
	}

	var gi GitignoreResult
	if !opts.NoGitignore {
		gi, err = EnsureGitignore(d.Dir)
		if err != nil {
			return nil, fmt.Errorf("update .gitignore: %w", err)
		}
	}
	if err := config.SaveProject(d.Dir, cfg); err != nil {
		return nil, err
	}

	res := &InitResult{Config: cfg, Project: project, Environment: environment, Gitignore: gi, NoGitignore: opts.NoGitignore}
	printInitSummary(d, res)

	localPath := cfg.FilePath(d.Dir)
	_, statErr := os.Stat(localPath)
	exists := statErr == nil
	if statErr != nil && !errors.Is(statErr, os.ErrNotExist) {
		return nil, fmt.Errorf("check local file %s: %w", cfg.File, statErr)
	}

	switch {
	case opts.NoPull:
		res.NoPull = true
		fmt.Fprintf(d.out(), "Skipped pull (--no-pull). Run 'nexora pull' to download %s.\n", cfg.File)
	case !exists:
		pr, perr := Pull(ctx, d, cfg, PullOptions{Force: false})
		if perr != nil {
			return nil, perr
		}
		res.Pull = pr
	case opts.Force:
		pr, perr := Pull(ctx, d, cfg, PullOptions{Force: true})
		if perr != nil {
			return nil, perr
		}
		res.Pull = pr
	default:
		res.LeftExisting = true
		fmt.Fprintf(d.out(), "Existing %s left untouched. Run `nexora diff`, then `nexora pull --force` to overwrite or `nexora push` to upload your changes.\n", cfg.File)
	}
	return res, nil
}

// validateInitFile normalizes --file and rejects paths outside the project.
func validateInitFile(file string) (string, error) {
	if strings.TrimSpace(file) == "" {
		return config.DefaultEnvFile, nil
	}
	if strings.HasSuffix(file, "/") || strings.HasSuffix(file, string(filepath.Separator)) {
		return "", fmt.Errorf("--file %q must name a file, not a directory", file)
	}
	clean := filepath.Clean(file)
	if filepath.IsAbs(clean) || clean == "." || clean == ".." || strings.HasPrefix(clean, ".."+string(filepath.Separator)) {
		return "", fmt.Errorf("--file %q must be a relative path inside the project directory", file)
	}
	return clean, nil
}

func printInitSummary(d Deps, res *InitResult) {
	cfg := res.Config
	out := d.out()
	fmt.Fprintln(out, "Initialized Nexora project:")
	fmt.Fprintf(out, "  Organization:  %s\n", res.Project.OrganizationName)
	fmt.Fprintf(out, "  Project:       %s (%s)  id=%s\n", cfg.ProjectName, cfg.ProjectSlug, cfg.ProjectID)
	fmt.Fprintf(out, "  Environment:   %s (%s)  id=%s\n", cfg.EnvironmentName, cfg.EnvironmentSlug, cfg.EnvironmentID)
	fmt.Fprintf(out, "  Config:        %s\n", config.ProjectFileName)
	fmt.Fprintf(out, "  Env file:      %s\n", cfg.File)
	fmt.Fprintf(out, "  Example file:  %s\n", cfg.ExampleFile)
	fmt.Fprintf(out, "  Gitignore:     %s\n", gitignoreSummary(d, res))
}

func gitignoreSummary(d Deps, res *InitResult) string {
	if res.NoGitignore {
		return "skipped (--no-gitignore)"
	}
	gi := res.Gitignore
	if !gi.GitRepo {
		return "not a git repository; skipped"
	}
	if gi.Covered {
		return ".gitignore already covers .env"
	}
	if gi.Changed {
		return fmt.Sprintf("updated %s", displayPath(d.Dir, gi.Path))
	}
	return "unchanged"
}

func displayPath(dir, path string) string {
	absDir, err1 := filepath.Abs(dir)
	absPath, err2 := filepath.Abs(path)
	if err1 == nil && err2 == nil {
		if rel, err := filepath.Rel(absDir, absPath); err == nil && !strings.HasPrefix(rel, "..") {
			return rel
		}
	}
	return path
}

// apiProject and apiEnvironment are aliases to keep InitResult readable
// without exposing API types twice.
type apiProject = api.CLIProject
type apiEnvironment = api.CLIEnvironment
