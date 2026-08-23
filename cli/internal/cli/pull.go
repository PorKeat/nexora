package cli

import (
	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newPullCmd() *cobra.Command {
	var force bool
	cmd := &cobra.Command{
		Use:   "pull",
		Short: "Download the environment into the local .env file",
		Long: `Download the environment variables and atomically write the local env file
(0600) and example file. If nothing changed on the server and the local file
is present, the request is conditional (If-None-Match) and the server answers
304 without transferring values.

A local env file with un-synced changes (or with no recorded baseline) is
never overwritten unless --force is given.`,
		Example: `  nexora pull
  nexora pull --force`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			client, cfg, err := a.projectContext()
			if err != nil {
				return err
			}
			_, err = sync.Pull(cmd.Context(), a.syncDeps(client), cfg, sync.PullOptions{Force: force})
			return err
		},
	}
	cmd.Flags().BoolVar(&force, "force", false, "overwrite the local env file even if it has un-synced changes")
	return cmd
}
