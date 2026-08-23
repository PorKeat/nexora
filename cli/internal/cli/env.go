package cli

import (
	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newEnvCmd() *cobra.Command {
	var force bool
	cmd := &cobra.Command{
		Use:   "env [name]",
		Short: "Show available environments or switch the current one",
		Long: `Without an argument, print the current environment and list the environments
of the current project with their versions, counts, access mode, and
capabilities.

With an argument (environment id, slug, or name, case-insensitive), switch
.nexora.json to that environment. The baseline is reset (base version 0) and
the current local file hash is recorded as the baseline so the next
` + "`nexora pull`" + ` can replace the clean local file with the new environment's
values. If the local file has un-synced changes, the switch is refused unless
--force is given (the local file itself is never modified by this command).`,
		Example: `  nexora env
  nexora env staging
  nexora env production --force
  nexora pull`,
		Args: cobra.MaximumNArgs(1),
		RunE: func(cmd *cobra.Command, args []string) error {
			client, cfg, err := a.projectContext()
			if err != nil {
				return err
			}
			deps := a.syncDeps(client)
			if len(args) == 0 {
				_, err = sync.ListEnvironments(cmd.Context(), deps, cfg)
				return err
			}
			_, err = sync.SwitchEnvironment(cmd.Context(), deps, cfg, args[0], force)
			return err
		},
	}
	cmd.Flags().BoolVar(&force, "force", false, "switch even if the local env file has un-synced changes")
	return cmd
}
