//go:build !engineering

package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestUnavailableAdapter(t *testing.T) {
	dir := t.TempDir()
	exe, _ := os.Executable()
	path := filepath.Join(dir, "tools.json")
	for _, tool := range []acpTool{{Command: exe, Cwd: dir, Codex: true}, {Command: exe, Cwd: dir, Approval: path}} {
		raw, _ := json.Marshal(map[string]acpTool{"tool": tool})
		if err := os.WriteFile(path, raw, 0600); err != nil {
			t.Fatal(err)
		}
		if _, err := loadACP(path); err == nil {
			t.Fatal("unexpected fallback")
		}
	}
}
