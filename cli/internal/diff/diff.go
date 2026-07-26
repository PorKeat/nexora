// Package diff computes and renders differences between the local env map and
// a remote Nexora environment, masking secret values.
package diff

import (
	"sort"

	"github.com/nexora/nexora/cli/internal/env"
)

// Mask replaces secret values in diff output.
const Mask = "••••••••"

// Kind is the kind of difference for one key.
type Kind int

const (
	// Added means the key exists only locally.
	Added Kind = iota
	// Removed means the key exists only on the remote.
	Removed
	// Modified means the key exists on both sides with different values.
	Modified
)

// RemoteVar is the remote side of a key: its value and server secret flag.
type RemoteVar struct {
	Value    string
	IsSecret bool
}

// Entry is one difference.
type Entry struct {
	Kind         Kind
	Key          string
	RemoteValue  string
	LocalValue   string
	RemoteSecret bool
	// Masked is true when values for this entry must be displayed as Mask.
	Masked bool
}

// Result is the ordered comparison result.
type Result struct {
	Entries  []Entry
	Added    int
	Modified int
	Removed  int
}

// Empty reports whether there are no differences.
func (r Result) Empty() bool {
	return len(r.Entries) == 0
}

// Compute compares local values with remote variables. Keys are sorted.
// secretName is the name-based secret heuristic; when nil, env.LooksSecret is
// used. Values are masked when the remote marks the key secret or the name
// heuristic flags it, so a secret value is never printed even if the remote
// classified a key as non-secret.
func Compute(local map[string]string, remote map[string]RemoteVar, secretName func(string) bool) Result {
	if secretName == nil {
		secretName = env.LooksSecret
	}
	keySet := make(map[string]struct{}, len(local)+len(remote))
	for k := range local {
		keySet[k] = struct{}{}
	}
	for k := range remote {
		keySet[k] = struct{}{}
	}
	keys := make([]string, 0, len(keySet))
	for k := range keySet {
		keys = append(keys, k)
	}
	sort.Strings(keys)

	var res Result
	for _, k := range keys {
		lv, inLocal := local[k]
		rv, inRemote := remote[k]
		switch {
		case inLocal && !inRemote:
			res.Entries = append(res.Entries, Entry{
				Kind:       Added,
				Key:        k,
				LocalValue: lv,
				Masked:     secretName(k),
			})
			res.Added++
		case !inLocal && inRemote:
			res.Entries = append(res.Entries, Entry{
				Kind:         Removed,
				Key:          k,
				RemoteValue:  rv.Value,
				RemoteSecret: rv.IsSecret,
			})
			res.Removed++
		case inLocal && inRemote && lv != rv.Value:
			res.Entries = append(res.Entries, Entry{
				Kind:         Modified,
				Key:          k,
				RemoteValue:  rv.Value,
				LocalValue:   lv,
				RemoteSecret: rv.IsSecret,
				Masked:       rv.IsSecret || secretName(k),
			})
			res.Modified++
		}
	}
	return res
}
