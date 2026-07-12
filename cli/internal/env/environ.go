package env

import (
	"runtime"
	"sort"
	"strings"
)

// MergeEnviron returns base (a slice of "KEY=VALUE" entries, typically
// os.Environ()) merged with overrides. Overrides replace existing entries with
// the same key and append new ones. On Windows keys are compared
// case-insensitively because the environment is case-insensitive there.
// The returned slice is sorted by key for deterministic behavior.
func MergeEnviron(base []string, overrides map[string]string) []string {
	norm := func(k string) string {
		if runtime.GOOS == "windows" {
			return strings.ToUpper(k)
		}
		return k
	}
	merged := make(map[string]string, len(base)+len(overrides))
	display := make(map[string]string, len(base)+len(overrides))
	for _, entry := range base {
		i := strings.IndexByte(entry, '=')
		if i < 0 {
			continue
		}
		k, v := entry[:i], entry[i+1:]
		nk := norm(k)
		merged[nk] = v
		if _, ok := display[nk]; !ok {
			display[nk] = k
		}
	}
	for k, v := range overrides {
		nk := norm(k)
		merged[nk] = v
		display[nk] = k
	}
	nks := make([]string, 0, len(merged))
	for nk := range merged {
		nks = append(nks, nk)
	}
	sort.Strings(nks)
	out := make([]string, 0, len(nks))
	for _, nk := range nks {
		out = append(out, display[nk]+"="+merged[nk])
	}
	return out
}
