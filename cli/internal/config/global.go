// Package config manages the Nexora CLI configuration files:
//
//   - global config (api_url, token, account metadata) in the user config
//     directory under nexora/config.json with a 0700 directory and 0600 file
//   - project config (.nexora.json in the project directory, mode 0644),
//     which never contains secret values or tokens
package config

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/nexora/nexora/cli/internal/env"
)

// DefaultAPIURL is the API base URL used when nothing else is configured.
const DefaultAPIURL = "http://localhost:8080"

// userConfigDir is a variable so tests can redirect the config directory.
var userConfigDir = os.UserConfigDir

// GlobalConfig is stored at os.UserConfigDir()/nexora/config.json.
type GlobalConfig struct {
	APIURL         string `json:"api_url"`
	Token          string `json:"token"`
	TokenPrefix    string `json:"token_prefix"`
	Email          string `json:"email"`
	Name           string `json:"name"`
	TokenExpiresAt string `json:"token_expires_at"`
}

// GlobalDir returns the directory holding the global config file.
func GlobalDir() (string, error) {
	base, err := userConfigDir()
	if err != nil {
		return "", fmt.Errorf("cannot determine user config directory: %w", err)
	}
	return filepath.Join(base, "nexora"), nil
}

// GlobalPath returns the path of the global config file.
func GlobalPath() (string, error) {
	dir, err := GlobalDir()
	if err != nil {
		return "", err
	}
	return filepath.Join(dir, "config.json"), nil
}

// LoadGlobal loads the global config. A missing file yields an empty config
// and no error. A corrupt file is an error.
func LoadGlobal() (*GlobalConfig, error) {
	path, err := GlobalPath()
	if err != nil {
		return nil, err
	}
	cfg, err := loadGlobalFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return &GlobalConfig{}, nil
		}
		return nil, err
	}
	return cfg, nil
}

func loadGlobalFile(path string) (*GlobalConfig, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var cfg GlobalConfig
	if err := json.Unmarshal(data, &cfg); err != nil {
		return nil, fmt.Errorf("invalid global config %s: %w", path, err)
	}
	return &cfg, nil
}

// SaveGlobal writes the global config atomically with 0600 permissions inside
// a 0700 directory.
func SaveGlobal(cfg *GlobalConfig) error {
	dir, err := GlobalDir()
	if err != nil {
		return err
	}
	return saveGlobalTo(dir, cfg)
}

func saveGlobalTo(dir string, cfg *GlobalConfig) error {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return fmt.Errorf("create config directory: %w", err)
	}
	// Tighten permissions on a pre-existing directory.
	_ = os.Chmod(dir, 0o700)
	data, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		return err
	}
	data = append(data, '\n')
	if err := env.WriteFileAtomic(filepath.Join(dir, "config.json"), data, 0o600); err != nil {
		return fmt.Errorf("save global config: %w", err)
	}
	return nil
}

// BaseURL returns the configured API URL or the default.
func (c *GlobalConfig) BaseURL() string {
	if c == nil || strings.TrimSpace(c.APIURL) == "" {
		return DefaultAPIURL
	}
	return NormalizeURL(c.APIURL)
}

// NormalizeURL trims whitespace and trailing slashes from a base URL.
func NormalizeURL(u string) string {
	return strings.TrimRight(strings.TrimSpace(u), "/")
}
