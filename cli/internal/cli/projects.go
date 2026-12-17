package cli

import (
	"fmt"
	"text/tabwriter"

	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newProjectsCmd() *cobra.Command {
	return &cobra.Command{
		Use:     "projects",
		Aliases: []string{"list", "ls"},
		Short:   "List accessible projects and their environments",
		Long: `List the organizations, projects, and environments your CLI token can access,
including versions, variable and secret counts, access mode, and capabilities.
No variable values are shown. Also available as "nexora list" and "nexora ls".`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			ctx := cmd.Context()
			client, _, err := a.globalClient(false)
			if err != nil {
				return err
			}
			resp, err := client.Projects(ctx)
			if err != nil {
				return err
			}
			if len(resp.Projects) == 0 {
				fmt.Fprintln(a.out, "No projects found for this account. Ask an organization admin for project access.")
				return nil
			}
			for i, p := range resp.Projects {
				if i > 0 {
					fmt.Fprintln(a.out)
				}
				fmt.Fprintf(a.out, "%s — %s (%s)  role: %s  id=%s\n", p.OrganizationName, p.Name, p.Slug, p.Role, p.ID)
				if len(p.Environments) == 0 {
					fmt.Fprintln(a.out, "  (no accessible environments)")
					continue
				}
				tw := tabwriter.NewWriter(a.out, 0, 8, 2, ' ', 0)
				fmt.Fprintln(tw, "  ENVIRONMENT\tSLUG\tVERSION\tVARIABLES\tSECRETS\tACCESS\tREVEAL POLICY\tCAPABILITIES\tID")
				for _, e := range p.Environments {
					access := e.AccessMode
					if access == "" {
						access = "-"
					}
					reveal := e.RevealPolicy
					if reveal == "" {
						reveal = "-"
					}
					fmt.Fprintf(tw, "  %s\t%s\tv%d\t%d\t%d\t%s\t%s\t%s\t%s\n",
						e.Name, e.Slug, e.Version, e.VariableCount, e.SecretCount,
						access, reveal, sync.Capabilities(e), e.ID)
				}
				if err := tw.Flush(); err != nil {
					return err
				}
			}
			return nil
		},
	}
}
