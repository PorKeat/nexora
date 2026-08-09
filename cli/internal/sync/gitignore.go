package sync

import (
	"errors"
	"os"
	"path/filepath"
	"strings"

	envpkg "github.com/nexora/nexora/cli/internal/env"
)

// GitignoreResult describes what EnsureGitignore did.
type GitignoreResult struct {
	GitRepo bool
	Path    string
	Changed bool
	Covered bool
}

var gitignoreBlock = []string{
	"# Nexora: keep local environment files out of version control",
	".env",
	".env.*",
	"!.env.example",
}

// FindGitRoot walks up from dir looking for a .git directory or file (the
// latter supports worktrees and submodules). It returns "" when dir is not
// inside a git work tree.
func FindGitRoot(dir string) string {
	abs, err := filepath.Abs(dir)
	if err != nil {
		return ""
	}
	cur := abs
	for {
		if _, err := os.Stat(filepath.Join(cur, ".git")); err == nil {
			return cur
		}
		parent := filepath.Dir(cur)
		if parent == cur {
			return ""
		}
		cur = parent
	}
}

// EnsureGitignore makes sure the repository's .gitignore ignores .env and
// .env.* while keeping !.env.example. It only acts inside a git work tree and
// creates .gitignore only there. An existing .gitignore that already covers
// .env via a simple line is left untouched.
func EnsureGitignore(dir string) (GitignoreResult, error) {
	root := FindGitRoot(dir)
	if root == "" {
		return GitignoreResult{GitRepo: false}, nil
	}
	path := filepath.Join(root, ".gitignore")
	res := GitignoreResult{GitRepo: true, Path: path}

	info, err := os.Stat(path)
	existing := []byte{}
	perm := os.FileMode(0o644)
	if err == nil {
		if info.IsDir() {
			return res, errors.New(".gitignore is a directory")
		}
		perm = info.Mode().Perm()
		existing, err = os.ReadFile(path)
		if err != nil {
			return res, err
		}
	} else if !errors.Is(err, os.ErrNotExist) {
		return res, err
	}

	if gitignoreCovers(existing) {
		res.Covered = true
		return res, nil
	}

	block := strings.Join(gitignoreBlock, "\n") + "\n"
	var b strings.Builder
	b.Write(existing)
	if len(existing) > 0 {
		if !strings.HasSuffix(string(existing), "\n") {
			b.WriteByte('\n')
		}
		if !strings.HasSuffix(b.String(), "\n\n") {
			b.WriteByte('\n')
		}
	}
	b.WriteString(block)
	if err := envpkg.WriteFileAtomic(path, []byte(b.String()), perm); err != nil {
		return res, err
	}
	res.Changed = true
	return res, nil
}

// gitignoreCovers reports whether the existing .gitignore already contains a
// simple line that ignores .env.
func gitignoreCovers(content []byte) bool {
	for _, raw := range strings.Split(string(content), "\n") {
		line := strings.TrimSpace(strings.TrimSuffix(raw, "\r"))
		switch line {
		case ".env", "/.env", ".env.*", "/.env.*", ".env*", "/.env*", "*.env":
			return true
		}
	}
	return false
}
