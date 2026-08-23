package cli

import (
	"errors"
	"fmt"
	"io"
	"strings"
	"time"

	"github.com/spf13/cobra"

	"github.com/nexora/nexora/cli/internal/api"
	"github.com/nexora/nexora/cli/internal/config"
)

func (a *app) newLoginCmd() *cobra.Command {
	var apiURL, email, code, tokenName string
	var passwordStdin bool
	cmd := &cobra.Command{
		Use:   "login",
		Short: "Authenticate and store a CLI token in the user config",
		Long: `Authenticate with email and password and store the issued CLI token in the
per-user config file (0600). The password is read from stdin (--password-stdin)
or prompted without echo; it is never accepted as a command-line flag, echoed,
logged, or stored.

If the account has MFA enabled, you are prompted for a 6-digit authenticator
code or a recovery code (or pass --code).`,
		Example: `  nexora login
  nexora login --email alice@acme.dev --password-stdin < password.txt
  nexora login --api-url https://nexora.example.com --email alice@acme.dev --password-stdin --code 123456`,
		Args: cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			ctx := cmd.Context()
			g, err := config.LoadGlobal()
			if err != nil {
				return suppressAuthHint(err)
			}
			baseURL := resolveGlobalAPIURL(apiURL, g)
			client, err := a.newClient(baseURL, "")
			if err != nil {
				return suppressAuthHint(err)
			}

			emailVal := strings.TrimSpace(email)
			if emailVal == "" {
				if !a.interactive {
					return suppressAuthHint(errors.New("email is required: pass --email or run interactively"))
				}
				fmt.Fprint(a.errOut, "Email: ")
				line, rerr := a.readLine()
				if rerr != nil {
					return suppressAuthHint(fmt.Errorf("read email: %w", rerr))
				}
				emailVal = strings.TrimSpace(line)
			}
			if emailVal == "" {
				return suppressAuthHint(errors.New("email is required"))
			}

			var password string
			if passwordStdin {
				data, rerr := io.ReadAll(a.in)
				if rerr != nil {
					return suppressAuthHint(fmt.Errorf("read password from stdin: %w", rerr))
				}
				password = strings.TrimRight(string(data), "\r\n")
				if password == "" {
					return suppressAuthHint(errors.New("password from stdin is empty"))
				}
			} else {
				if !a.interactive {
					return suppressAuthHint(errors.New("password required: use --password-stdin when not running interactively"))
				}
				pw, rerr := a.readHidden("Password: ")
				if rerr != nil {
					return suppressAuthHint(fmt.Errorf("read password: %w", rerr))
				}
				password = pw
				if password == "" {
					return suppressAuthHint(errors.New("password is required"))
				}
			}

			name := strings.TrimSpace(tokenName)
			if name == "" {
				name = "Nexora CLI"
			}
			req := api.LoginRequest{
				Email:     emailVal,
				Password:  password,
				Code:      strings.TrimSpace(code),
				TokenName: name,
			}
			res, err := client.Login(ctx, req)
			if err != nil {
				codeStr := api.ErrorCode(err)
				if api.IsUnauthorized(err) && (codeStr == "MFA_REQUIRED" || codeStr == "INVALID_MFA_CODE") {
					if !a.interactive {
						if codeStr == "MFA_REQUIRED" {
							return suppressAuthHint(errors.New("MFA code required: re-run with --code <authenticator or recovery code>"))
						}
						return suppressAuthHint(err)
					}
					prompt := "MFA code or recovery code: "
					if strings.TrimSpace(code) != "" || codeStr == "INVALID_MFA_CODE" {
						prompt = "Invalid code. Enter MFA code or recovery code: "
					}
					mfa, perr := a.readHidden(prompt)
					if perr != nil {
						return suppressAuthHint(fmt.Errorf("read MFA code: %w", perr))
					}
					mfa = strings.TrimSpace(mfa)
					if mfa == "" {
						return suppressAuthHint(errors.New("MFA code is required"))
					}
					req.Code = mfa
					// Retry exactly once with the supplied code.
					res, err = client.Login(ctx, req)
				}
				if err != nil {
					return suppressAuthHint(err)
				}
			}

			g.APIURL = baseURL
			g.Token = res.Token
			g.TokenPrefix = res.TokenPrefix
			g.Email = res.User.Email
			g.Name = res.User.Name
			g.TokenExpiresAt = res.ExpiresAt.UTC().Format(time.RFC3339)
			if err := config.SaveGlobal(g); err != nil {
				return suppressAuthHint(err)
			}
			fmt.Fprintf(a.out, "Logged in as %s %s\n", res.User.Name, res.User.Email)
			return nil
		},
	}
	f := cmd.Flags()
	f.StringVar(&apiURL, "api-url", "", "Nexora API base URL (default: NEXORA_API_URL, stored config, or "+config.DefaultAPIURL+")")
	f.StringVar(&email, "email", "", "account email (prompted when omitted interactively)")
	f.BoolVar(&passwordStdin, "password-stdin", false, "read the password from stdin (required in non-interactive mode)")
	f.StringVar(&code, "code", "", "MFA code or recovery code")
	f.StringVar(&tokenName, "token-name", "Nexora CLI", "name for the issued CLI token")
	return cmd
}
