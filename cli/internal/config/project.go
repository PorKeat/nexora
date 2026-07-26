package config

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"

	"github.com/nexora/nexora/cli/internal/env"
)

// ProjectFileName is the committed project sync state file.
const ProjectFileName = ".nexora.json"

// Default file names used inside a project.
const (
	DefaultEnvFile     = ".env"
	DefaultExampleFile = ".env.example"
)

// ProjectConfig is the content of .nexora.json. It contains no secret values
// and no tokens: only identifiers, paths, and a local hash baseline.
type ProjectConfig struct {
	ProjectID       string `json:"project_id"`
	ProjectName     string `json:"project_name"`
	ProjectSlug     string `json:"project_slug"`
	EnvironmentID   string `json:"environment_id"`
	EnvironmentName string `json:"environment_name"`
	EnvironmentSlug string `json:"environment_slug"`
	APIURL          string `json:"api_url"`
	BaseVersion     int64  `json:"base_version"`
	BaseETag        string `json:"base_etag"`
	BaseHash        string `json:"base_hash"`
	LastSyncedAt    string `json:"last_synced_at"`
	File            string `json:"file"`
	ExampleFile     string `json:"example_file"`
}

// ExampleFileFor derives the example file name from the local env file name:
// ".env" -> ".env.example"; any other name gets ".example" appended.
func ExampleFileFor(file string) string {
	if file == DefaultEnvFile {
		return DefaultExampleFile
	}
	return file + ".example"
}

// ProjectPath returns the .nexora.json path for dir.
func ProjectPath(dir string) string {
	return filepath.Join(dir, ProjectFileName)
}

// ProjectExists reports whether .nexora.json exists in dir.
func ProjectExists(dir string) bool {
	_, err := os.Stat(ProjectPath(dir))
	return err == nil
}

// LoadProject loads .nexora.json from dir, applying defaults and validating
// required identifiers.
func LoadProject(dir string) (*ProjectConfig, error) {
	path := ProjectPath(dir)
	data, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			abs, aerr := filepath.Abs(dir)
			if aerr != nil {
				abs = dir
			}
			return nil, fmt.Errorf("no %s found in %s. Run 'nexora init' first", ProjectFileName, abs)
		}
		return nil, fmt.Errorf("read %s: %w", ProjectFileName, err)
	}
	var cfg ProjectConfig
	if err := json.Unmarshal(data, &cfg); err != nil {
		return nil, fmt.Errorf("invalid %s: %w", ProjectFileName, err)
	}
	if cfg.File == "" {
		cfg.File = DefaultEnvFile
	}
	if cfg.ExampleFile == "" {
		cfg.ExampleFile = ExampleFileFor(cfg.File)
	}
	if cfg.EnvironmentID == "" {
		return nil, fmt.Errorf("invalid %s: missing environment_id. Run 'nexora init --force' to reinitialize", ProjectFileName)
	}
	if cfg.ProjectID == "" {
		return nil, fmt.Errorf("invalid %s: missing project_id. Run 'nexora init --force' to reinitialize", ProjectFileName)
	}
	return &cfg, nil
}

// SaveProject writes .nexora.json atomically with 0644 permissions.
func SaveProject(dir string, cfg *ProjectConfig) error {
	data, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		return err
	}
	data = append(data, '\n')
	if err := env.WriteFileAtomic(ProjectPath(dir), data, 0o644); err != nil {
		return fmt.Errorf("save %s: %w", ProjectFileName, err)
	}
	return nil
}

// FilePath resolves the local env file path relative to dir. Absolute paths
// are used as-is.
func (c *ProjectConfig) FilePath(dir string) string {
	return resolvePath(dir, c.File)
}

// ExamplePath resolves the .env.example path relative to dir.
func (c *ProjectConfig) ExamplePath(dir string) string {
	return resolvePath(dir, c.ExampleFile)
}

func resolvePath(dir, name string) string {
	if filepath.IsAbs(name) {
		return name
	}
	if dir == "" {
		return name
	}
	return filepath.Join(dir, name)
}
