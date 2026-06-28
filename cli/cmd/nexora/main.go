// Command nexora is the Nexora command-line interface.
package main

import (
	"context"
	"os"

	"github.com/nexora/nexora/cli/internal/cli"
)

func main() {
	os.Exit(cli.Execute(context.Background()))
}
