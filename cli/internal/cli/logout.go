package cli

import (
	"fmt"
	"strings"

	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/config"
)

func (a *app) newLogoutCmd() *cobra.Command {
	return &cobra.Command{
		Use:   "logout",
		Short: "Revoke the stored CLI token and clear it from the user config",
		Long: `Revoke the stored CLI token on the server (best effort) and remove the token
from the user config file. A token supplied through NEXORA_TOKEN is not stored
on disk and is not affected.`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			ctx := cmd.Context()
			g, err := config.LoadGlobal()
			if err != nil {
				return err
			}
			_, fromEnv := resolveToken(g)
			hadStored := strings.TrimSpace(g.Token) != ""
			revoked := false
			if hadStored {
				client, cerr := a.newClient(resolveGlobalAPIURL("", g), g.Token)
				if cerr != nil {
					fmt.Fprintf(a.errOut, "warning: could not revoke token on the server: %v\n", cerr)
				} else if lerr := client.Logout(ctx); lerr != nil {
					fmt.Fprintf(a.errOut, "warning: could not revoke token on the server: %v\n", lerr)
				} else {
					revoked = true
				}
			}
			g.Token = ""
			g.TokenPrefix = ""
			g.Email = ""
			g.Name = ""
			g.TokenExpiresAt = ""
			if err := config.SaveGlobal(g); err != nil {
				return err
			}
			if hadStored {
				if revoked {
					fmt.Fprintln(a.out, "Logged out. CLI token revoked.")
				} else {
					fmt.Fprintln(a.out, "Logged out locally. The server token could not be revoked.")
				}
			} else {
				fmt.Fprintln(a.out, "Not logged in. No stored token to revoke.")
			}
			if fromEnv {
				fmt.Fprintln(a.out, "Note: NEXORA_TOKEN is set in the environment and was not affected.")
			}
			return nil
		},
	}
}
