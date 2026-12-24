package main

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// 以测试程序自身充当独立的 ACP 进程，验证握手、权限拒绝和会话隔离。
func TestACPChild(t *testing.T) {
	if os.Getenv("BABATA_ACP_FIXTURE") != "1" {
		t.SkipNow()
	}
	dec := json.NewDecoder(os.Stdin)
	enc := json.NewEncoder(os.Stdout)
	methods := []string{"initialize", "session/new", "session/prompt"}
	engineering := os.Getenv("B3_FIXTURE") != ""
	if engineering {
		methods = []string{"initialize", "session/new", "session/set_mode", "session/prompt"}
	}
	for i, method := range methods {
		var req data
		if dec.Decode(&req) != nil || req["method"] != method {
			os.Exit(2)
		}
		if i == 0 {
			enc.Encode(data{"jsonrpc": "2.0", "id": 1, "result": data{"protocolVersion": 1, "agentInfo": data{"name": "@agentclientprotocol/codex-acp"}}})
		}
		if method == "session/set_mode" {
			if req["params"].(data)["modeId"] != "read-only" {
				os.Exit(4)
			}
			enc.Encode(data{"jsonrpc": "2.0", "id": 3, "result": data{}})
		}
		if i == 1 {
			enc.Encode(data{"jsonrpc": "2.0", "id": 2, "result": data{"sessionId": "one"}})
		}
	}
	enc.Encode(data{"jsonrpc": "2.0", "method": "session/request_permission", "id": 7})
	var reply data
	if dec.Decode(&reply) != nil || reply["result"].(data)["outcome"].(data)["outcome"] != "cancelled" {
		os.Exit(3)
	}
	for _, id := range []string{"other", "one"} {
		text := id
		if engineering {
			text = `{"content":"new"}`
		}
		enc.Encode(data{"jsonrpc": "2.0", "method": "session/update", "params": data{"sessionId": id, "update": data{"sessionUpdate": "agent_message_chunk", "content": data{"type": "text", "text": text}}}})
	}
	if os.Getenv("BABATA_ACP_WAIT") == "1" {
		var cancel data
		if dec.Decode(&cancel) == nil && cancel["method"] == "session/cancel" {
			os.WriteFile("cancelled", []byte("yes"), 0600)
		}
		os.Exit(0)
	}
	enc.Encode(data{"jsonrpc": "2.0", "id": 4, "result": data{"stopReason": "end_turn"}})
	os.Exit(0)
}

func TestACPRun(t *testing.T) {
	t.Setenv("BABATA_ACP_FIXTURE", "1")
	exe, _ := os.Executable()
	dir := t.TempDir()
	fixture := acpTool{Command: exe, Args: []string{"-test.run=^TestACPChild$"}, Cwd: dir}
	raw, _ := json.Marshal(map[string]acpTool{"local": fixture})
	file := filepath.Join(dir, "tools.json")
	if err := os.WriteFile(file, raw, 0600); err != nil {
		t.Fatal(err)
	}
	tools, err := loadACP(file)
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	var output string
	if end := tools["acp.local@1"].run(ctx, "test", func(s string) { output += s }); end != "completed" || output != "one" {
		t.Fatal(end, output)
	}
	t.Setenv("BABATA_ACP_WAIT", "1")
	if end := fixture.run(ctx, "test", func(string) { cancel() }); end != "cancelled" {
		t.Fatal(end)
	}
	if _, err := os.Stat(filepath.Join(dir, "cancelled")); err != nil {
		t.Fatal(err)
	}
}

func TestEngineeringScopeAndReconciliation(t *testing.T) {
	t.Setenv("BABATA_ACP_FIXTURE", "1")
	t.Setenv("B3_FIXTURE", "yes")
	exe, _ := os.Executable()
	dir := t.TempDir()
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
	approval.Test = []string{"/usr/bin/unlink", tool.Approval}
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
