//go:build engineering

package main

import (
	"context"
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestEngineeringScopeAndReconciliation(t *testing.T) {
	t.Setenv("BABATA_ACP_FIXTURE", "1")
	t.Setenv("B3_FIXTURE", "yes")
	exe, _ := os.Executable()
	dir, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	unlink, err := exec.LookPath("unlink")
	if err != nil {
		t.Fatal(err)
	}
	root := filepath.Join(dir, "project")
	if err := os.Mkdir(root, 0700); err != nil {
		t.Fatal(err)
	}
	tool := acpTool{Command: exe, Args: []string{"-test.run=^TestACPChild$"}, Cwd: root, Codex: true, Approval: filepath.Join(dir, "permit")}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	file := filepath.Join(root, "file")
	save := func(path string, b []byte) {
		if err := os.WriteFile(path, b, 0600); err != nil {
			t.Fatal(err)
		}
	}
	save(file, []byte("old"))
	outside := filepath.Join(dir, "outside")
	save(outside, []byte("old"))
	if err := os.Symlink(outside, filepath.Join(root, "link")); err != nil {
		t.Fatal(err)
	}
	approval := permit{Request: "change", File: "file", SHA256: digest([]byte("old")), Test: []string{"/usr/bin/grep", "-x", "new"}, Expires: time.Now().Add(time.Hour)}
	approve := func() { raw, _ := json.Marshal(approval); save(tool.Approval, raw) }
	var report string
	run := func(key string) string {
		report = ""
		return tool.execute(ctx, key, "change", func(s string) { report += s })
	}
	if run("step:1") != "completed" || !strings.Contains(report, "仅分析") {
		t.Fatal(report)
	}
	for _, path := range []string{"../outside", "link", "/etc/invalid"} {
		approval.File = path
		approve()
		if run("step:1") != "failed" {
			t.Fatal(path)
		}
	}
	approval.File = "file"
	approval.Expires = time.Now().Add(-time.Hour)
	approve()
	if run("step:1") != "failed" {
		t.Fatal("expired")
	}
	approval.Expires = time.Now().Add(time.Hour)
	approval.Test = []string{"/usr/bin/false"}
	approve()
	if run("step:1") != "failed" {
		t.Fatal("test did not fail")
	}
	// 用本地测试钩子模拟撤权恰好发生在验收期间。
	approval.Test = []string{unlink, tool.Approval}
	approve()
	if run("step:1") != "failed" {
		t.Fatal("revoked")
	}
	if b, _ := os.ReadFile(file); string(b) != "old" {
		t.Fatal("unauthorized write")
	}
	tool.Approval = filepath.Join(dir, "permit2")
	approval.Test = []string{"/usr/bin/grep", "-x", "new"}
	approve()
	if run("step:1") != "completed" || !strings.Contains(report, "+new") {
		t.Fatal(report)
	}
	// 模拟完成后丢失回复，移除执行器仍可核对同键，其他步骤不能借用回执。
	tool.Command = ""
	if result, err := tool.reconcile(); err != nil || !strings.Contains(result, "step:1") {
		t.Fatal(result, err)
	}
	if run("step:1") != "completed" || !strings.Contains(report, "已核对") {
		t.Fatal(report)
	}
	if run("step:2") != "failed" {
		t.Fatal("permit reused")
	}
	save(file, []byte("external edit"))
	if _, err := tool.reconcile(); err == nil {
		t.Fatal("stale receipt")
	}
	if run("step:1") != "failed" || !strings.Contains(report, "结果未知") {
		t.Fatal(report)
	}
	if b, _ := os.ReadFile(outside); string(b) != "old" {
		t.Fatal("outside")
	}
}
