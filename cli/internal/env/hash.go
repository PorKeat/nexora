package env

import (
	"crypto/sha256"
	"encoding/hex"
	"sort"
)

// HashValue returns the lowercase hex SHA-256 digest of the UTF-8 bytes of a
// single variable value.
func HashValue(value string) string {
	sum := sha256.Sum256([]byte(value))
	return hex.EncodeToString(sum[:])
}

// HashMap returns the deterministic local baseline hash of a parsed map:
// SHA-256 over sorted keys, feeding key + "\x00" + value + "\n" for each key.
//
// The empty map hashes to the SHA-256 of the empty input (not to ""). An empty
// string is reserved for "no local file / no baseline".
func HashMap(values map[string]string) string {
	keys := make([]string, 0, len(values))
	for k := range values {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	h := sha256.New()
	for _, k := range keys {
		h.Write([]byte(k))
		h.Write([]byte{0})
		h.Write([]byte(values[k]))
		h.Write([]byte{'\n'})
	}
	return hex.EncodeToString(h.Sum(nil))
}
