package env

import (
	"runtime"
	"strings"
	"testing"
)

func TestMergeEnviron(t *testing.T) {
	base := []string{"PATH=/bin", "FOO=old", "BAR=keep", "EMPTY="}
	overrides := map[string]string{"FOO": "new", "ADDED": "value=with=equals"}
	merged := MergeEnviron(base, overrides)
	got := make(map[string]string)
	for _, e := range merged {
		i := strings.IndexByte(e, '=')
		got[e[:i]] = e[i+1:]
	}
	if got["FOO"] != "new" {
		t.Errorf("FOO = %q, want new (remote overrides inherited)", got["FOO"])
	}
	if got["BAR"] != "keep" || got["PATH"] != "/bin" {
		t.Errorf("inherited values lost: %#v", got)
	}
	if got["ADDED"] != "value=with=equals" {
		t.Errorf("ADDED = %q", got["ADDED"])
	}
	if len(got) != 5 {
		t.Errorf("expected 5 entries, got %d: %#v", len(got), got)
	}
	// Deterministic ordering.
	merged2 := MergeEnviron(base, overrides)
	for i := range merged {
		if merged[i] != merged2[i] {
			t.Fatalf("MergeEnviron order not deterministic: %v vs %v", merged, merged2)
		}
	}
}

func TestMergeEnvironWindowsCaseInsensitive(t *testing.T) {
	if runtime.GOOS != "windows" {
		t.Skip("windows-specific case-insensitive environment")
	}
	merged := MergeEnviron([]string{"Path=C:\\bin"}, map[string]string{"PATH": `D:\bin`})
	if len(merged) != 1 || merged[0] != `PATH=D:\bin` {
		t.Errorf("merged = %v, want single overridden PATH", merged)
	}
}
