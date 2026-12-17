package cli

import (
	"fmt"

	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newMergeCmd() *cobra.Command {
	var opts sync.MergeOptions
	var preferLocal, preferRemote bool
	cmd := &cobra.Command{
		Use:   "merge",
		Short: "Merge local .env with the remote environment",
		Long: `Compare the local .env file with the remote environment and merge both sides:

  - keys only in local .env are uploaded
  - keys only in the remote environment are added to local .env
  - keys with different values are conflicts: choose local or remote for each

No keys are deleted. After a successful merge the local .env file, .env.example,
project baseline, and remote environment are in sync. Secret values are never
printed; conflicts on secret keys show a mask.

In non-interactive runs resolve conflicts with --prefer-local or
--prefer-remote. Use --dry-run to preview the merge without changing files or
uploading anything.`,
		Example: `  nexora merge
  nexora merge --dry-run
  nexora merge --prefer-local
  nexora merge --prefer-remote --message "Merge CI config"`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			if preferLocal && preferRemote {
				return fmt.Errorf("--prefer-local and --prefer-remote cannot be used together")
			}
			if preferLocal {
				opts.Prefer = "local"
			} else if preferRemote {
				opts.Prefer = "remote"
			}
			client, cfg, err := a.projectContext()
			if err != nil {
				return err
			}
			_, err = sync.Merge(cmd.Context(), a.syncDeps(client), cfg, opts)
			return err
		},
	}
	f := cmd.Flags()
	f.BoolVar(&preferLocal, "prefer-local", false, "resolve all conflicts with the local .env value")
	f.BoolVar(&preferRemote, "prefer-remote", false, "resolve all conflicts with the remote environment value")
	f.BoolVar(&opts.DryRun, "dry-run", false, "preview the merge without writing files or uploading changes")
	f.StringVar(&opts.Message, "message", "", "optional change message recorded when local changes are uploaded")
	return cmd
}
