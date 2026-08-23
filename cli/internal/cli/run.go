package cli

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"strings"
	"syscall"

	"github.com/spf13/cobra"

	envpkg "github.com/nexora/nexora/cli/internal/env"
	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newRunCmd() *cobra.Command {
	var envName string
	cmd := &cobra.Command{
		Use:   "run [--env <name>] -- <command> [args...]",
		Short: "Run a command with environment variables from Nexora",
		Long: `Fetch an environment and execute a command with its variables merged into
the inherited process environment (remote values override existing variables
with the same key). The child process inherits stdin, stdout, and stderr, and
its exit code is propagated. The command is executed directly, never through
a shell.

Use --env <id|slug|name> to run against another environment of the current
project; without it the current .nexora.json environment is used. Neither
.nexora.json nor the local .env file is modified. Values are never printed.`,
		Example: `  nexora run -- printenv NODE_ENV
  nexora run --env staging -- npm run build
  nexora run --env production -- ./deploy.sh --dry-run`,
		Args: cobra.ArbitraryArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			if len(args) == 0 {
				return errors.New("no command specified. Usage: nexora run [--env <name>] -- <command> [args...]")
			}
			client, cfg, err := a.projectContext()
			if err != nil {
				return err
			}
			target, err := sync.ResolveRunTarget(cmd.Context(), a.syncDeps(client), cfg, envName)
			if err != nil {
				return err
			}
			merged := envpkg.MergeEnviron(os.Environ(), target.Variables)
			fmt.Fprintf(a.errOut, "nexora: running `%s` with %s v%d (%d variables)\n",
				strings.Join(args, " "), target.EnvironmentName, target.Version, len(target.Variables))

			child := exec.CommandContext(cmd.Context(), args[0], args[1:]...)
			child.Stdin = os.Stdin
			child.Stdout = os.Stdout
			child.Stderr = os.Stderr
			child.Env = merged
			err = child.Run()
			if err == nil {
				return nil
			}
			var exitErr *exec.ExitError
			if errors.As(err, &exitErr) {
				code := exitErr.ExitCode()
				if code < 0 {
					if ws, ok := exitErr.Sys().(syscall.WaitStatus); ok && ws.Signaled() {
						code = 128 + int(ws.Signal())
					} else {
						code = 1
					}
				}
				return &ExitError{Code: code, Silent: true}
			}
			var execErr *exec.Error
			if errors.As(err, &execErr) || errors.Is(err, exec.ErrNotFound) {
				return fmt.Errorf("command not found: %s", args[0])
			}
			return fmt.Errorf("failed to run %q: %w", args[0], err)
		},
	}
	cmd.Flags().StringVar(&envName, "env", "", "environment id, slug, or name (default: current environment)")
	// Stop parsing flags at the first positional argument so child flags such
	// as `-c` are passed through untouched.
	cmd.Flags().SetInterspersed(false)
	return cmd
}
