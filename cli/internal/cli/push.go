package cli

import (
	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newPushCmd() *cobra.Command {
	var opts sync.PushOptions
	cmd := &cobra.Command{
		Use:   "push",
		Short: "Upload local .env changes to the environment",
		Long: `Push local changes to the bound environment. The CLI first sends only key
hashes to the server's plan endpoint; values are uploaded only for added and
modified keys, and only deleted keys are sent for removals.

Remote deletions require confirmation: interactively you are asked y/N, and in
non-interactive mode (CI) the push fails unless --yes is passed. A stale local
base version is rejected with a conflict and nothing is applied; pull --force
and retry. --dry-run prints the plan without applying it or changing local
state.`,
		Example: `  nexora push
  nexora push --message "Rotate API URL"
  nexora push --dry-run
  nexora push --yes --message "CI sync"`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			client, cfg, err := a.projectContext()
			if err != nil {
				return err
			}
			_, err = sync.Push(cmd.Context(), a.syncDeps(client), cfg, opts)
			return err
		},
	}
	f := cmd.Flags()
	f.StringVar(&opts.Message, "message", "", "optional change message recorded with the new version")
	f.BoolVar(&opts.Yes, "yes", false, "confirm deletion of remote variables without prompting")
	f.BoolVar(&opts.DryRun, "dry-run", false, "show the plan without applying changes")
	return cmd
}
