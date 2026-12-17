package cli

import (
	"errors"
	"fmt"
	"io"
	"strings"
	"text/tabwriter"
	"unicode/utf8"

	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
)

func (a *app) newCompareCmd() *cobra.Command {
	var projectRef, fromRef, toRef string
	cmd := &cobra.Command{
		Use:     "compare [base] [target]",
		Aliases: []string{"cmp"},
		Short:   "Compare two remote environments (secrets stay masked)",
		Long: `Compare variables between two environments in the same project using a CLI/API
token. Comparisons run on the server: secret values are compared without ever
being returned and are shown as a mask. Non-secret values are displayed.

Environments may be given by id, slug, or name. The project comes from
--project or, inside an initialized directory, from .nexora.json.`,
		Example: `  nexora compare --project dric --from staging --to production
  nexora compare staging production
  nexora compare --project acme-web --from development --to production`,
		Args: cobra.MaximumNArgs(2),
		RunE: func(cmd *cobra.Command, args []string) error {
			if len(args) > 0 && strings.TrimSpace(fromRef) == "" {
				fromRef = args[0]
			}
			if len(args) > 1 && strings.TrimSpace(toRef) == "" {
				toRef = args[1]
			}
			if strings.TrimSpace(fromRef) == "" || strings.TrimSpace(toRef) == "" {
				return errors.New("specify base and target environments (--from/--to or positional arguments)")
			}
			client, _, err := a.globalClient(false)
			if err != nil {
				return err
			}
			resp, err := client.Projects(cmd.Context())
			if err != nil {
				return err
			}
			query := strings.TrimSpace(projectRef)
			if query == "" {
				if cfg, loadErr := config.LoadProject("."); loadErr == nil {
					query = cfg.ProjectID
				}
			}
			project, err := resolveCompareProject(resp.Projects, query)
			if err != nil {
				return err
			}
			base, err := resolveCompareEnvironment(project, fromRef)
			if err != nil {
				return err
			}
			target, err := resolveCompareEnvironment(project, toRef)
			if err != nil {
				return err
			}
			if base.ID == target.ID {
				return errors.New("choose two different environments to compare")
			}
			cmp, err := client.Compare(cmd.Context(), project.ID, base.ID, target.ID)
			if err != nil {
				return err
			}
			return renderCompare(a.out, cmp)
		},
	}
	f := cmd.Flags()
	f.StringVar(&projectRef, "project", "", "project id, slug, or name (default: .nexora.json project)")
	f.StringVar(&fromRef, "from", "", "base environment id, slug, or name")
	f.StringVar(&toRef, "to", "", "target environment id, slug, or name")
	return cmd
}

func resolveCompareProject(projects []api.CLIProject, query string) (*api.CLIProject, error) {
	q := strings.TrimSpace(query)
	if q == "" {
		if len(projects) == 1 {
			return &projects[0], nil
		}
		if len(projects) == 0 {
			return nil, errors.New("no accessible projects found for this token")
		}
		return nil, fmt.Errorf("project is required: pass --project (id, slug, or name); available: %s", projectChoices(projects))
	}
	for i := range projects {
		if strings.EqualFold(projects[i].ID, q) {
			return &projects[i], nil
		}
	}
	for i := range projects {
		if strings.EqualFold(projects[i].Slug, q) {
			return &projects[i], nil
		}
	}
	var matches []*api.CLIProject
	for i := range projects {
		if strings.EqualFold(projects[i].Name, q) {
			matches = append(matches, &projects[i])
		}
	}
	if len(matches) == 1 {
		return matches[0], nil
	}
	if len(matches) > 1 {
		return nil, fmt.Errorf("project %q is ambiguous; use an id or slug", q)
	}
	return nil, fmt.Errorf("project %q not found; available: %s", q, projectChoices(projects))
}

func projectChoices(projects []api.CLIProject) string {
	choices := make([]string, 0, len(projects))
	for _, p := range projects {
		if p.Slug != "" {
			choices = append(choices, p.Slug)
		} else {
			choices = append(choices, p.ID)
		}
	}
	if len(choices) == 0 {
		return "(none)"
	}
	return strings.Join(choices, ", ")
}

func resolveCompareEnvironment(project *api.CLIProject, query string) (*api.CLIEnvironment, error) {
	q := strings.TrimSpace(query)
	if q == "" {
		return nil, errors.New("environment name is required")
	}
	for i := range project.Environments {
		if strings.EqualFold(project.Environments[i].ID, q) {
			return &project.Environments[i], nil
		}
	}
	for i := range project.Environments {
		if strings.EqualFold(project.Environments[i].Slug, q) {
			return &project.Environments[i], nil
		}
	}
	var matches []*api.CLIEnvironment
	for i := range project.Environments {
		if strings.EqualFold(project.Environments[i].Name, q) {
			matches = append(matches, &project.Environments[i])
		}
	}
	if len(matches) == 1 {
		return matches[0], nil
	}
	if len(matches) > 1 {
		return nil, fmt.Errorf("environment %q is ambiguous in project %s; use an id or slug", q, project.Slug)
	}
	choices := make([]string, 0, len(project.Environments))
	for _, env := range project.Environments {
		if env.Slug != "" {
			choices = append(choices, env.Slug)
		} else {
			choices = append(choices, env.ID)
		}
	}
	available := "(none)"
	if len(choices) > 0 {
		available = strings.Join(choices, ", ")
	}
	return nil, fmt.Errorf("environment %q not found in project %s; available: %s", q, project.Slug, available)
}

func renderCompare(w io.Writer, cmp *api.CompareResponse) error {
	fmt.Fprintf(w, "%s (%s) v%d → %s (%s) v%d\n",
		cmp.Base.Name, cmp.Base.Slug, cmp.Base.Version,
		cmp.Target.Name, cmp.Target.Slug, cmp.Target.Version)
	fmt.Fprintf(w, "%d keys · %d same · %d changed · %d only in base · %d only in target\n",
		cmp.Summary.Total, cmp.Summary.Same, cmp.Summary.Changed, cmp.Summary.OnlyBase, cmp.Summary.OnlyTarget)
	if len(cmp.Entries) == 0 {
		fmt.Fprintln(w, "No variables in either environment.")
		return nil
	}
	tw := tabwriter.NewWriter(w, 0, 8, 2, ' ', 0)
	fmt.Fprintln(tw, "KEY\tSTATUS\tBASE\tTARGET\tTYPE")
	for _, entry := range cmp.Entries {
		fmt.Fprintf(tw, "%s\t%s\t%s\t%s\t%s\n",
			entry.Key,
			compareStatusLabel(entry.Status),
			compareDisplayValue(entry.BaseValue, entry.BaseMasked),
			compareDisplayValue(entry.TargetValue, entry.TargetMasked),
			compareDisplayType(entry),
		)
	}
	return tw.Flush()
}

func compareStatusLabel(status string) string {
	switch status {
	case "ONLY_BASE":
		return "only base"
	case "ONLY_TARGET":
		return "only target"
	case "CHANGED":
		return "changed"
	case "SAME":
		return "same"
	default:
		return strings.ToLower(strings.ReplaceAll(status, "_", " "))
	}
}

func compareDisplayValue(value *string, masked bool) string {
	if masked {
		return "••••••••"
	}
	if value == nil {
		return "—"
	}
	text := strings.ReplaceAll(*value, "\r\n", "\\n")
	text = strings.ReplaceAll(text, "\n", "\\n")
	text = strings.ReplaceAll(text, "\t", "\\t")
	if text == "" {
		return "(empty)"
	}
	if utf8.RuneCountInString(text) > 60 {
		runes := []rune(text)
		text = string(runes[:60]) + "…"
	}
	return text
}

func compareDisplayType(entry api.CompareEntry) string {
	baseType, targetType := "", ""
	if entry.BaseValueType != nil {
		baseType = *entry.BaseValueType
	}
	if entry.TargetValueType != nil {
		targetType = *entry.TargetValueType
	}
	switch {
	case baseType == "" && targetType == "":
		return "—"
	case baseType == "":
		return targetType
	case targetType == "" || baseType == targetType:
		return baseType
	default:
		return baseType + " → " + targetType
	}
}
