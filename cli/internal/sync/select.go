package sync

import (
	"fmt"
	"strings"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
)

// ProjectChoices renders projects as "Name (slug)" for error messages.
func ProjectChoices(projects []api.CLIProject) string {
	if len(projects) == 0 {
		return "(none)"
	}
	parts := make([]string, 0, len(projects))
	for _, p := range projects {
		parts = append(parts, fmt.Sprintf("%s (%s)", p.Name, p.Slug))
	}
	return strings.Join(parts, ", ")
}

// EnvChoices renders environments as "Name (slug)" for error messages.
func EnvChoices(envs []api.CLIEnvironment) string {
	if len(envs) == 0 {
		return "(none)"
	}
	parts := make([]string, 0, len(envs))
	for _, e := range envs {
		parts = append(parts, fmt.Sprintf("%s (%s)", e.Name, e.Slug))
	}
	return strings.Join(parts, ", ")
}

// SelectProject picks a project from the list. query may be an id, slug, or
// name (slug/name matched case-insensitively). An empty query auto-selects
// only when there is exactly one candidate; otherwise an error listing the
// choices is returned (the CLI never blocks on an interactive prompt here).
func SelectProject(projects []api.CLIProject, query string) (*api.CLIProject, error) {
	if len(projects) == 0 {
		return nil, fmt.Errorf("no projects available for this account. Ask an organization admin for project access")
	}
	q := strings.TrimSpace(query)
	if q == "" {
		if len(projects) == 1 {
			p := projects[0]
			return &p, nil
		}
		return nil, fmt.Errorf("multiple projects available; specify --project <id|slug|name>. Available: %s", ProjectChoices(projects))
	}
	matches := matchProjects(projects, q)
	if len(matches) == 1 {
		return matches[0], nil
	}
	if len(matches) > 1 {
		return nil, fmt.Errorf("project %q is ambiguous; matches: %s. Specify an id", q, ProjectChoices(derefProjects(matches)))
	}
	return nil, fmt.Errorf("project %q not found. Available: %s", q, ProjectChoices(projects))
}

// SelectEnvironment picks an environment for a project. An empty query
// auto-selects only when the project has exactly one environment.
func SelectEnvironment(project *api.CLIProject, query string) (*api.CLIEnvironment, error) {
	if project == nil {
		return nil, fmt.Errorf("no project selected")
	}
	envs := project.Environments
	if len(envs) == 0 {
		return nil, fmt.Errorf("project %s (%s) has no accessible environments for this account", project.Name, project.Slug)
	}
	q := strings.TrimSpace(query)
	if q == "" {
		if len(envs) == 1 {
			e := envs[0]
			return &e, nil
		}
		return nil, fmt.Errorf("multiple environments available in project %s; specify --env <id|slug|name>. Available: %s", project.Name, EnvChoices(envs))
	}
	matches := matchEnvs(envs, q)
	if len(matches) == 1 {
		return matches[0], nil
	}
	if len(matches) > 1 {
		return nil, fmt.Errorf("environment %q is ambiguous; matches: %s. Specify an id", q, EnvChoices(derefEnvs(matches)))
	}
	return nil, fmt.Errorf("environment %q not found in project %s. Available: %s", q, project.Name, EnvChoices(envs))
}

// MatchEnvironment resolves query (id, slug, or name, case-insensitive) among
// a project's environments, always returning an error with available choices
// when nothing matches.
func MatchEnvironment(envs []api.CLIEnvironment, query string) (*api.CLIEnvironment, error) {
	q := strings.TrimSpace(query)
	if q == "" {
		return nil, fmt.Errorf("environment name is required")
	}
	if len(envs) == 0 {
		return nil, fmt.Errorf("project has no accessible environments for this account")
	}
	matches := matchEnvs(envs, q)
	if len(matches) == 1 {
		return matches[0], nil
	}
	if len(matches) > 1 {
		return nil, fmt.Errorf("environment %q is ambiguous; matches: %s. Specify an id", q, EnvChoices(derefEnvs(matches)))
	}
	return nil, fmt.Errorf("environment %q not found. Available: %s", q, EnvChoices(envs))
}

// ResolveProjectEnv finds the project recorded in .nexora.json within the
// /cli/projects response (by id, falling back to slug).
func ResolveProjectEnv(projects []api.CLIProject, cfg *config.ProjectConfig) (*api.CLIProject, error) {
	for i := range projects {
		if cfg.ProjectID != "" && projects[i].ID == cfg.ProjectID {
			p := projects[i]
			return &p, nil
		}
	}
	if cfg.ProjectSlug != "" {
		for i := range projects {
			if strings.EqualFold(projects[i].Slug, cfg.ProjectSlug) {
				p := projects[i]
				return &p, nil
			}
		}
	}
	name := cfg.ProjectName
	if name == "" {
		name = cfg.ProjectID
	}
	return nil, fmt.Errorf("project %q from .nexora.json was not found or is not accessible with this token. Run 'nexora projects' to see available projects, or 'nexora init --force' to reinitialize", name)
}

func matchProjects(projects []api.CLIProject, q string) []*api.CLIProject {
	var out []*api.CLIProject
	seen := make(map[string]bool)
	add := func(p *api.CLIProject) {
		if !seen[p.ID] {
			seen[p.ID] = true
			out = append(out, p)
		}
	}
	for i := range projects {
		if projects[i].ID == q {
			add(&projects[i])
		}
	}
	if len(out) > 0 {
		return out
	}
	for i := range projects {
		if strings.EqualFold(projects[i].Slug, q) || strings.EqualFold(projects[i].Name, q) {
			add(&projects[i])
		}
	}
	return out
}

func matchEnvs(envs []api.CLIEnvironment, q string) []*api.CLIEnvironment {
	var out []*api.CLIEnvironment
	seen := make(map[string]bool)
	add := func(e *api.CLIEnvironment) {
		if !seen[e.ID] {
			seen[e.ID] = true
			out = append(out, e)
		}
	}
	for i := range envs {
		if envs[i].ID == q {
			add(&envs[i])
		}
	}
	if len(out) > 0 {
		return out
	}
	// Slug matches take precedence over name matches when both exist.
	for i := range envs {
		if strings.EqualFold(envs[i].Slug, q) {
			add(&envs[i])
		}
	}
	if len(out) > 0 {
		return out
	}
	for i := range envs {
		if strings.EqualFold(envs[i].Name, q) {
			add(&envs[i])
		}
	}
	return out
}

func derefProjects(in []*api.CLIProject) []api.CLIProject {
	out := make([]api.CLIProject, 0, len(in))
	for _, p := range in {
		out = append(out, *p)
	}
	return out
}

func derefEnvs(in []*api.CLIEnvironment) []api.CLIEnvironment {
	out := make([]api.CLIEnvironment, 0, len(in))
	for _, e := range in {
		out = append(out, *e)
	}
	return out
}
