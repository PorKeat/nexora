// Package cli wires the Nexora Cobra commands to the sync orchestrator.
package cli

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"io"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/spf13/cobra"
	"golang.org/x/term"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
	"github.com/nexora/nexora/cli/internal/sync"
)

// Version is the CLI version. It can be overridden at build time with
// -ldflags "-X github.com/nexora/nexora/cli/internal/cli.Version=1.2.3".
var Version = "0.1.0"

type app struct {
	in          *os.File
	out         io.Writer
	errOut      io.Writer
	now         func() time.Time
	interactive bool
	lineReader  *bufio.Reader
}

// Execute runs the CLI and returns the process exit code. It installs signal
// handling so Ctrl-C cancels in-flight API calls and child processes.
func Execute(ctx context.Context) int {
	a := &app{in: os.Stdin, out: os.Stdout, errOut: os.Stderr, now: time.Now}
	a.interactive = isTerminal(a.in)
	ctx, stop := signal.NotifyContext(ctx, os.Interrupt, syscall.SIGTERM)
	defer stop()
	return a.executeContext(ctx)
}

func (a *app) executeContext(ctx context.Context) int {
	root := a.newRootCmd()
	if err := root.ExecuteContext(ctx); err != nil {
		return a.handleError(err)
	}
	return 0
}

func isTerminal(f *os.File) bool {
	if f == nil {
		return false
	}
	return term.IsTerminal(int(f.Fd()))
}

func (a *app) newRootCmd() *cobra.Command {
	root := &cobra.Command{
		Use:           "nexora",
		Short:         "Sync .env files with Nexora environments",
		Version:       Version,
		SilenceUsage:  true,
		SilenceErrors: true,
		Long: `Nexora CLI synchronizes environment variables between a local .env file and
Nexora environments. It plans changes by hash before uploading anything, pulls
atomically, refuses to overwrite un-synced local edits, and never prints secret
values.

Typical workflow:
  nexora login                      authenticate and store a CLI token
  nexora list                       list accessible projects and environments
  nexora init                       bind this directory to an environment
  nexora status / diff              check sync state and compare local vs remote
  nexora compare                    compare two remote environments (secrets masked)
  nexora pull / push                sync values safely
  nexora merge                      merge local .env with remote (resolve conflicts)
  nexora run -- <command>           run a command with remote variables`,
		Example: `  # Authenticate interactively (password prompt is hidden)
  nexora login

  # Authenticate in CI (password on stdin, never in argv)
  nexora login --email alice@acme.dev --password-stdin < password.txt

  # Bind the current directory to the "staging" environment of "acme-web"
  nexora init --project acme-web --env staging

  # List environments, check local state, compare staging vs production
  nexora list
  nexora status
  nexora compare --project acme-web --from staging --to production

  # Review and push local edits (deletions require --yes in CI)
  nexora diff
  nexora push --message "Update API settings" --yes

  # Merge both sides when local and remote diverged
  nexora merge --dry-run
  nexora merge

  # Run a command with the staging environment without touching .env
  nexora run --env staging -- npm run build`,
	}
	root.SetVersionTemplate("nexora {{.Version}}\n")
	root.SetOut(a.out)
	root.SetErr(a.errOut)
	root.AddCommand(
		a.newLoginCmd(),
		a.newLogoutCmd(),
		a.newWhoamiCmd(),
		a.newInitCmd(),
		a.newPullCmd(),
		a.newPushCmd(),
		a.newMergeCmd(),
		a.newStatusCmd(),
		a.newDiffCmd(),
		a.newCompareCmd(),
		a.newEnvCmd(),
		a.newProjectsCmd(),
		a.newRunCmd(),
		a.newVersionCmd(),
	)
	return root
}

// readLine reads one line from stdin for interactive prompts.
func (a *app) readLine() (string, error) {
	if a.lineReader == nil {
		a.lineReader = bufio.NewReader(a.in)
	}
	s, err := a.lineReader.ReadString('\n')
	if err != nil && len(s) == 0 {
		return "", err
	}
	return strings.TrimRight(s, "\r\n"), nil
}

// readHidden prompts on stderr and reads a secret without echoing it.
func (a *app) readHidden(prompt string) (string, error) {
	fmt.Fprint(a.errOut, prompt)
	b, err := term.ReadPassword(int(a.in.Fd()))
	fmt.Fprintln(a.errOut)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

// envAPIURL returns the NEXORA_API_URL override, normalized ("" if unset).
func envAPIURL() string {
	return config.NormalizeURL(os.Getenv("NEXORA_API_URL"))
}

// resolveGlobalAPIURL picks the API URL for commands not tied to a project:
// explicit flag > NEXORA_API_URL > stored global config > default.
func resolveGlobalAPIURL(flagValue string, g *config.GlobalConfig) string {
	if v := strings.TrimSpace(flagValue); v != "" {
		return config.NormalizeURL(v)
	}
	if v := envAPIURL(); v != "" {
		return v
	}
	return g.BaseURL()
}

// resolveProjectAPIURL picks the API URL for project commands:
// NEXORA_API_URL > .nexora.json api_url > stored global config > default.
func resolveProjectAPIURL(projectURL string, g *config.GlobalConfig) string {
	if v := envAPIURL(); v != "" {
		return v
	}
	if v := strings.TrimSpace(projectURL); v != "" {
		return config.NormalizeURL(v)
	}
	return g.BaseURL()
}

// resolveToken returns the effective token. NEXORA_TOKEN takes precedence and
// is never written to disk.
func resolveToken(g *config.GlobalConfig) (token string, fromEnv bool) {
	if v := strings.TrimSpace(os.Getenv("NEXORA_TOKEN")); v != "" {
		return v, true
	}
	if g == nil {
		return "", false
	}
	return strings.TrimSpace(g.Token), false
}

func (a *app) newClient(baseURL, token string) (*api.Client, error) {
	c, err := api.NewClient(baseURL, token)
	if err != nil {
		return nil, err
	}
	c.UserAgent = "nexora-cli/" + Version
	return c, nil
}

var errNotLoggedIn = errors.New("not logged in. Run 'nexora login' or set NEXORA_TOKEN")

// globalClient loads the global config and token, and builds an API client
// for commands not tied to a project (whoami, projects, logout).
func (a *app) globalClient(allowAnonymous bool) (*api.Client, *config.GlobalConfig, error) {
	g, err := config.LoadGlobal()
	if err != nil {
		return nil, nil, err
	}
	token, _ := resolveToken(g)
	if token == "" && !allowAnonymous {
		return nil, g, errNotLoggedIn
	}
	client, err := a.newClient(resolveGlobalAPIURL("", g), token)
	if err != nil {
		return nil, g, err
	}
	return client, g, nil
}

// projectContext loads .nexora.json, the global config and token, and builds
// an API client using the project API URL resolution order.
func (a *app) projectContext() (*api.Client, *config.ProjectConfig, error) {
	cfg, err := config.LoadProject(".")
	if err != nil {
		return nil, nil, err
	}
	g, err := config.LoadGlobal()
	if err != nil {
		return nil, nil, err
	}
	token, _ := resolveToken(g)
	if token == "" {
		return nil, nil, errNotLoggedIn
	}
	client, err := a.newClient(resolveProjectAPIURL(cfg.APIURL, g), token)
	if err != nil {
		return nil, nil, err
	}
	return client, cfg, nil
}

// syncDeps builds orchestrator dependencies for the current invocation.
func (a *app) syncDeps(client *api.Client) sync.Deps {
	d := sync.Deps{
		Client: client,
		Dir:    ".",
		Now:    a.now,
		Stdout: a.out,
		Stderr: a.errOut,
	}
	if a.interactive {
		d.Prompt = func(prompt string) (string, error) {
			fmt.Fprint(a.errOut, prompt)
			return a.readLine()
		}
	}
	return d
}

// requireInteractive returns an error when stdin is not a terminal.
func (a *app) requireInteractive(action string) error {
	if !a.interactive {
		return fmt.Errorf("%s requires an interactive terminal", action)
	}
	return nil
}
