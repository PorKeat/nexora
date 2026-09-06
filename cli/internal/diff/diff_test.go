package diff

import (
	"bytes"
	"strings"
	"testing"
)

func TestComputeKindsAndCounts(t *testing.T) {
	local := map[string]string{
		"LOCAL_ONLY": "lv",
		"CHANGED":    "new value",
		"SAME":       "same",
		"SECRET_NEW": "s3cr3t",
	}
	remote := map[string]RemoteVar{
		"REMOTE_ONLY": {Value: "rv"},
		"CHANGED":     {Value: "old value"},
		"SAME":        {Value: "same"},
		"DB_PASSWORD": {Value: "remote-secret", IsSecret: true},
	}
	res := Compute(local, remote, nil)
	if res.Added != 2 || res.Modified != 1 || res.Removed != 2 {
		t.Fatalf("counts = +%d ~%d -%d, want +2 ~1 -2", res.Added, res.Modified, res.Removed)
	}
	byKey := make(map[string]Entry)
	var keys []string
	for _, e := range res.Entries {
		byKey[e.Key] = e
		keys = append(keys, e.Key)
	}
	wantOrder := []string{"CHANGED", "DB_PASSWORD", "LOCAL_ONLY", "REMOTE_ONLY", "SECRET_NEW"}
	if strings.Join(keys, ",") != strings.Join(wantOrder, ",") {
		t.Errorf("key order = %v, want %v", keys, wantOrder)
	}
	if e := byKey["LOCAL_ONLY"]; e.Kind != Added || e.Masked || e.LocalValue != "lv" {
		t.Errorf("LOCAL_ONLY entry = %+v", e)
	}
	if e := byKey["SECRET_NEW"]; e.Kind != Added || !e.Masked {
		t.Errorf("SECRET_NEW should be masked by heuristic: %+v", e)
	}
	if e := byKey["REMOTE_ONLY"]; e.Kind != Removed {
		t.Errorf("REMOTE_ONLY entry = %+v", e)
	}
	if e := byKey["DB_PASSWORD"]; e.Kind != Removed || !e.RemoteSecret {
		t.Errorf("DB_PASSWORD entry = %+v", e)
	}
	if e := byKey["CHANGED"]; e.Kind != Modified || e.Masked || e.RemoteValue != "old value" || e.LocalValue != "new value" {
		t.Errorf("CHANGED entry = %+v", e)
	}
}

func TestComputeMasksSecrets(t *testing.T) {
	local := map[string]string{
		"DB_PASSWORD": "local-secret",
		"API_TOKEN":   "local-token",
		"PLAIN":       "a",
		"FLAGGED":     "new-flagged",
	}
	remote := map[string]RemoteVar{
		"DB_PASSWORD": {Value: "remote-secret", IsSecret: true},
		"API_TOKEN":   {Value: "remote-token", IsSecret: false}, // server says non-secret, heuristic flags it
		"PLAIN":       {Value: "b", IsSecret: false},
		"FLAGGED":     {Value: "old-flagged", IsSecret: true},
	}
	res := Compute(local, remote, nil)
	var out bytes.Buffer
	if err := Render(&out, res, false); err != nil {
		t.Fatal(err)
	}
	text := out.String()
	for _, secret := range []string{"local-secret", "remote-secret", "local-token", "remote-token", "old-flagged", "new-flagged"} {
		if strings.Contains(text, secret) {
			t.Errorf("render leaked secret %q:\n%s", secret, text)
		}
	}
	if strings.Count(text, Mask) != 6 {
		t.Errorf("expected 6 masked values (3 modified keys x 2 sides), got %d:\n%s", strings.Count(text, Mask), text)
	}
	if !strings.Contains(text, "~ DB_PASSWORD: "+Mask+" -> "+Mask+" (secret)") {
		t.Errorf("missing masked modified line:\n%s", text)
	}
	if !strings.Contains(text, "~ PLAIN: b -> a") {
		t.Errorf("non-secret modified line wrong:\n%s", text)
	}
	if strings.Count(text, "(secret)") != 3 {
		t.Errorf("expected (secret) markers on 3 lines:\n%s", text)
	}
}

func TestRenderFormats(t *testing.T) {
	res := Result{
		Entries: []Entry{
			{Kind: Added, Key: "PLAIN", LocalValue: "hello"},
			{Kind: Added, Key: "SPACED", LocalValue: "hello world"},
			{Kind: Added, Key: "SECRET_KEY", LocalValue: "hidden", Masked: true},
			{Kind: Removed, Key: "GONE"},
			{Kind: Removed, Key: "OLD_SECRET", RemoteSecret: true},
			{Kind: Modified, Key: "CHANGED", RemoteValue: "old", LocalValue: "new"},
			{Kind: Modified, Key: "TOKEN_OLD", RemoteValue: "x", LocalValue: "y", Masked: true},
		},
		Added: 3, Modified: 2, Removed: 2,
	}
	var out bytes.Buffer
	if err := Render(&out, res, false); err != nil {
		t.Fatal(err)
	}
	text := out.String()
	wants := []string{
		"+ PLAIN=hello\n",
		"+ SPACED=\"hello world\"\n",
		"+ SECRET_KEY=" + Mask + " (secret)\n",
		"- GONE\n",
		"- OLD_SECRET (secret)\n",
		"~ CHANGED: old -> new\n",
		"~ TOKEN_OLD: " + Mask + " -> " + Mask + " (secret)\n",
		"Summary: 3 added, 2 modified, 2 removed\n",
	}
	for _, w := range wants {
		if !strings.Contains(text, w) {
			t.Errorf("render missing %q:\n%s", w, text)
		}
	}
	if strings.Contains(text, "hidden") || strings.Contains(text, "\x1b[") {
		t.Errorf("unexpected secret or color in plain render:\n%s", text)
	}
}

func TestRenderEmpty(t *testing.T) {
	var out bytes.Buffer
	if err := Render(&out, Result{}, false); err != nil {
		t.Fatal(err)
	}
	if out.String() != "No differences\n" {
		t.Errorf("empty render = %q", out.String())
	}
}

func TestRenderColor(t *testing.T) {
	res := Result{
		Entries: []Entry{
			{Kind: Added, Key: "A", LocalValue: "1"},
			{Kind: Removed, Key: "B"},
			{Kind: Modified, Key: "C", RemoteValue: "x", LocalValue: "y"},
		},
		Added: 1, Modified: 1, Removed: 1,
	}
	var out bytes.Buffer
	if err := Render(&out, res, true); err != nil {
		t.Fatal(err)
	}
	text := out.String()
	for _, code := range []string{ansiGreen, ansiRed, ansiYellow, ansiReset} {
		if !strings.Contains(text, code) {
			t.Errorf("expected color code %q in:\n%s", code, text)
		}
	}
}

func TestDisplayValue(t *testing.T) {
	if got := DisplayValue(""); got != "" {
		t.Errorf("empty = %q", got)
	}
	if got := DisplayValue("simple-value"); got != "simple-value" {
		t.Errorf("simple = %q", got)
	}
	if got := DisplayValue("with space"); got != `"with space"` {
		t.Errorf("spaced = %q", got)
	}
	if got := DisplayValue("tab\there"); got != `"tab\there"` {
		t.Errorf("tab = %q", got)
	}
	long := strings.Repeat("a", 100)
	got := DisplayValue(long)
	if len([]rune(got)) != MaxDisplayValue+1 || !strings.HasSuffix(got, "…") {
		t.Errorf("truncated = %q (len %d)", got, len([]rune(got)))
	}
	exact := strings.Repeat("b", MaxDisplayValue)
	if got := DisplayValue(exact); got != exact {
		t.Errorf("exactly max length should not be truncated: %q", got)
	}
	unicodeLong := strings.Repeat("é", 90)
	gotU := DisplayValue(unicodeLong)
	if !strings.HasSuffix(gotU, "…") || len([]rune(gotU)) != MaxDisplayValue+1 {
		t.Errorf("unicode truncation by rune failed: %q", gotU)
	}
}
