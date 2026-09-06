package env

import (
	"crypto/sha256"
	"encoding/hex"
	"testing"
)

func TestHashValue(t *testing.T) {
	// Known SHA-256 of "hello".
	const want = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
	if got := HashValue("hello"); got != want {
		t.Errorf("HashValue(hello) = %s, want %s", got, want)
	}
	// Empty value is the SHA-256 of empty input.
	sum := sha256.Sum256(nil)
	if got := HashValue(""); got != hex.EncodeToString(sum[:]) {
		t.Errorf("HashValue(\"\") = %s, want sha256 empty", got)
	}
	// Values with same prefix differ.
	if HashValue("a") == HashValue("a ") {
		t.Error("distinct values hashed equally")
	}
}

func TestHashMapDeterministic(t *testing.T) {
	a := map[string]string{"B": "2", "A": "1", "C": "3"}
	b := map[string]string{"C": "3", "A": "1", "B": "2"}
	if HashMap(a) != HashMap(b) {
		t.Error("HashMap depends on map iteration order")
	}
	// Expected digest: sha256("A\x001\nB\x002\nC\x003\n").
	h := sha256.New()
	h.Write([]byte("A\x001\nB\x002\nC\x003\n"))
	want := hex.EncodeToString(h.Sum(nil))
	if got := HashMap(a); got != want {
		t.Errorf("HashMap = %s, want %s", got, want)
	}
	// Changing a value changes the hash.
	c := map[string]string{"B": "2", "A": "1", "C": "4"}
	if HashMap(a) == HashMap(c) {
		t.Error("HashMap unchanged after value change")
	}
	// Empty map hashes to SHA-256 of empty input, not "".
	if HashMap(map[string]string{}) == "" {
		t.Error("HashMap(empty) must not be the empty string")
	}
	if HashMap(map[string]string{}) != HashValue("") {
		t.Errorf("HashMap(empty) should equal sha256 of empty input")
	}
	// The spec defines the baseline hash as key + "\x00" + value + "\n" over
	// sorted keys. Verify multiline values are fed verbatim (no escaping).
	multi := map[string]string{"A": "line1\nline2", "B": "x\x00y"}
	h2 := sha256.New()
	h2.Write([]byte("A\x00line1\nline2\nB\x00x\x00y\n"))
	if got, want := HashMap(multi), hex.EncodeToString(h2.Sum(nil)); got != want {
		t.Errorf("HashMap(multi) = %s, want %s", got, want)
	}
}
