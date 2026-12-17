package cli

import (
	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newStatusCmd() *cobra.Command {
	return &cobra.Command{
		Use:     "status",
		Aliases: []string{"check"},
		Short:   "Show local and remote sync state without printing values",
		Long: `Compare the local env file with the recorded baseline and the server's
current version, then print the sync state: in sync, local changes (ahead),
remote changes (behind), diverged, or local file missing. The command is
informational and exits 0 even when the states differ. No values are shown.`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			client, cfg, err := a.projectContext()
			if err != nil {
				return err
			}
			_, err = sync.Status(cmd.Context(), a.syncDeps(client), cfg)
			return err
		},
	}
}
