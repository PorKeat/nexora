package cli

import (
	"fmt"
	"strings"
	"text/tabwriter"
	"time"

	"github.com/spf13/cobra"
)

func (a *app) newWhoamiCmd() *cobra.Command {
	return &cobra.Command{
		Use:   "whoami",
		Short: "Show the account and token metadata for the current credentials",
		Long: `Show who the current CLI credentials belong to and what the token may do.
Token secrets are never printed.`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			ctx := cmd.Context()
			client, _, err := a.globalClient(false)
			if err != nil {
				return err
			}
			me, err := client.Me(ctx)
			if err != nil {
				return err
			}
			tw := tabwriter.NewWriter(a.out, 0, 8, 2, ' ', 0)
			fmt.Fprintf(tw, "Name:\t%s\n", me.Name)
			fmt.Fprintf(tw, "Email:\t%s\n", me.Email)
			fmt.Fprintf(tw, "User ID:\t%s\n", me.UserID)
			if me.TokenName != "" {
				fmt.Fprintf(tw, "Token name:\t%s\n", me.TokenName)
			}
			if me.TokenID != "" {
				fmt.Fprintf(tw, "Token ID:\t%s\n", me.TokenID)
			}
			if me.TokenType != "" {
				fmt.Fprintf(tw, "Token type:\t%s\n", me.TokenType)
			}
			scopes := "-"
			if len(me.Scopes) > 0 {
				scopes = strings.Join(me.Scopes, ", ")
			}
			fmt.Fprintf(tw, "Scopes:\t%s\n", scopes)
			expires := "-"
			if !me.TokenExpiresAt.IsZero() {
				expires = me.TokenExpiresAt.UTC().Format(time.RFC3339)
				if time.Now().After(me.TokenExpiresAt) {
					expires += " (expired)"
				}
			}
			fmt.Fprintf(tw, "Token expires:\t%s\n", expires)
			if me.ProjectID != "" {
				fmt.Fprintf(tw, "Bound project:\t%s\n", me.ProjectID)
			}
			if me.EnvironmentID != "" {
				fmt.Fprintf(tw, "Bound environment:\t%s\n", me.EnvironmentID)
			}
			return tw.Flush()
		},
	}
}
