package cli

import (
	"errors"
	"fmt"
	"net/http"

	"github.com/nexora/nexora/cli/internal/api"
)

// ExitError carries an explicit process exit code. When Silent is true the
// error is not printed (used by `run` to propagate a child's exit code and by
// `diff` to exit 1 when differences were already printed).
type ExitError struct {
	Code   int
	Err    error
	Silent bool
}

func (e *ExitError) Error() string {
	if e.Err != nil {
		return e.Err.Error()
	}
	return fmt.Sprintf("exit status %d", e.Code)
}

func (e *ExitError) Unwrap() error { return e.Err }

// noAuthHintError suppresses the "run nexora login" advice for errors that
// come from the login command itself.
type noAuthHintError struct{ err error }

func (e *noAuthHintError) Error() string { return e.err.Error() }
func (e *noAuthHintError) Unwrap() error { return e.err }

func suppressAuthHint(err error) error {
	if err == nil {
		return nil
	}
	return &noAuthHintError{err: err}
}

// handleError prints err to stderr in the standard "error: <message>" format
// and returns the process exit code.
func (a *app) handleError(err error) int {
	code := 1
	var ee *ExitError
	if errors.As(err, &ee) {
		if ee.Silent {
			if ee.Code == 0 {
				return 1
			}
			return ee.Code
		}
		code = ee.Code
		if ee.Err == nil {
			fmt.Fprintf(a.errOut, "error: %s\n", ee.Error())
			return code
		}
		err = ee.Err
	}
	var noHint *noAuthHintError
	suppress := errors.As(err, &noHint)
	if suppress {
		err = noHint.err
	}
	fmt.Fprintf(a.errOut, "error: %s\n", err.Error())
	if ae, ok := api.AsAPIError(err); ok {
		if ae.StatusCode == http.StatusUnauthorized && !suppress {
			fmt.Fprintln(a.errOut, "Run 'nexora login' to authenticate, or set NEXORA_TOKEN to a valid CLI token.")
		}
		if ae.StatusCode >= 500 && ae.RequestID != "" {
			fmt.Fprintf(a.errOut, "Request ID: %s\n", ae.RequestID)
		}
	}
	return code
}
