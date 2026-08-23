package cli

import (
	"strings"

	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/config"
	"github.com/nexora/nexora/cli/internal/sync"
)

func (a *app) newInitCmd() *cobra.Command {
	var opts sync.InitOptions
	var apiURL string
	cmd := &cobra.Command{
		Use:   "init",
		Short: "Bind this directory to a project environment (.nexora.json)",
		Long: `Select a project and environment, write .nexora.json, make sure .gitignore
protects local env files inside a git work tree, and pull the environment into
the local .env file when it is safe to do so.

If a local env file already exists and --force is not given, the file is left
untouched and the initial pull is skipped so local values are never silently
overwritten. Run ` + "`nexora diff`" + ` to compare, then ` + "`nexora pull --force`" + ` to
overwrite or ` + "`nexora push`" + ` to upload your changes (a push against an
environment that already has a newer version is rejected as a conflict and
must be resolved by pulling first).

The command never prompts: when more than one project or environment is
available, pass --project/--env; otherwise it lists the choices and fails.`,
		Example: `  nexora init --project acme-web --env staging
  nexora init --project acme-web --env production --file .env.production
  nexora init --project acme-web --env staging --no-gitignore
  nexora init --force --project acme-web --env staging`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			ctx := cmd.Context()
			g, err := config.LoadGlobal()
			if err != nil {
				return err
			}
			token, _ := resolveToken(g)
			if token == "" {
				return errNotLoggedIn
			}
			baseURL := resolveInitAPIURL(apiURL, g)
			client, err := a.newClient(baseURL, token)
			if err != nil {
				return err
			}
			_, err = sync.Init(ctx, a.syncDeps(client), opts)
			return err
		},
	}
	f := cmd.Flags()
	f.StringVar(&opts.Project, "project", "", "project id, slug, or name")
	f.StringVar(&opts.Env, "env", "", "environment id, slug, or name")
	f.StringVar(&opts.File, "file", config.DefaultEnvFile, "local env file path, relative to the project directory (persisted in .nexora.json)")
	f.StringVar(&apiURL, "api-url", "", "API base URL to store in .nexora.json (default: NEXORA_API_URL, existing project api_url, stored config, or "+config.DefaultAPIURL+")")
	f.BoolVar(&opts.Force, "force", false, "reinitialize an existing .nexora.json and overwrite an existing local env file with a pull")
	f.BoolVar(&opts.NoPull, "no-pull", false, "skip the initial pull")
	f.BoolVar(&opts.NoGitignore, "no-gitignore", false, "do not update .gitignore")
	return cmd
}

// resolveInitAPIURL picks the API URL for init and the value stored in the
// new .nexora.json: --api-url > NEXORA_API_URL > existing project api_url >
// stored global config > default.
func resolveInitAPIURL(flagValue string, g *config.GlobalConfig) string {
	if v := strings.TrimSpace(flagValue); v != "" {
		return config.NormalizeURL(v)
	}
	if v := envAPIURL(); v != "" {
		return v
	}
	if existing, err := config.LoadProject("."); err == nil && strings.TrimSpace(existing.APIURL) != "" {
		return config.NormalizeURL(existing.APIURL)
	}
	return g.BaseURL()
}
