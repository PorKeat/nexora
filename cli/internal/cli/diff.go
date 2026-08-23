package cli

import (
	"fmt"
	"os"

	"github.com/spf13/cobra"
	"golang.org/x/term"

	"github.com/nexora/nexora/cli/internal/diff"
	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newDiffCmd() *cobra.Command {
	cmd := &cobra.Command{
		Use:   "diff",
		Short: "Compare the local env file with the remote environment",
		Long: `Show differences between the local env file and the remote environment:
  + KEY=value   present only locally
  - KEY         present only remotely
  ~ KEY: remote -> local   value changed

Secret values (secret on the remote, or matching the secret-name heuristic)
are masked as ••••••••. Non-secret values are shown, truncated to 80
characters and quoted when they contain spaces. When the local file is clean
and the remote version equals the local base version, no values are downloaded
and "No differences" is printed.

Exit codes: 0 no differences, 1 differences found, 2 error.`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			client, cfg, err := a.projectContext()
			if err != nil {
				return &ExitError{Code: 2, Err: err}
			}
			outcome, err := sync.Diff(cmd.Context(), a.syncDeps(client), cfg)
			if err != nil {
				return &ExitError{Code: 2, Err: err}
			}
			if outcome.LocalMissing {
				fmt.Fprintf(a.out, "Note: %s not found; comparing an empty local set.\n", cfg.File)
			}
			if outcome.ShortCircuited {
				fmt.Fprintln(a.out, "No differences")
				return nil
			}
			if err := diff.Render(a.out, outcome.Result, a.colorEnabled()); err != nil {
				return &ExitError{Code: 2, Err: err}
			}
			if !outcome.Result.Empty() {
				return &ExitError{Code: 1, Silent: true}
			}
			return nil
		},
	}
	cmd.SetFlagErrorFunc(func(c *cobra.Command, err error) error {
		return &ExitError{Code: 2, Err: err}
	})
	return cmd
}

// colorEnabled reports whether ANSI colors may be written to stdout: stdout
// must be a terminal and NO_COLOR must be unset.
func (a *app) colorEnabled() bool {
	if _, set := os.LookupEnv("NO_COLOR"); set {
		return false
	}
	f, ok := a.out.(*os.File)
	if !ok {
		return false
	}
	return term.IsTerminal(int(f.Fd()))
}
