package main

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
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
	if os.Getenv("ACP_MODELS") == "1" {
		methods = []string{"initialize", "session/new", "session/set_config_option", "session/prompt"}
	}
	for i, method := range methods {
		var req data
		if dec.Decode(&req) != nil || req["method"] != method {
			os.Exit(2)
		}
		if i == 0 {
			enc.Encode(data{"jsonrpc": "2.0", "id": 1, "result": data{"protocolVersion": 1, "agentInfo": data{"name": "test-agent"}}})
		}
		if method == "session/set_config_option" {
			params := req["params"].(data)
			if params["configId"] != "llm" || params["value"] != "second" || params["sessionId"] != "one" {
				os.Exit(7)
			}
			enc.Encode(data{"jsonrpc": "2.0", "id": req["id"], "result": data{}})
		}
		if i == 1 {
			result := data{"sessionId": "one"}
			if os.Getenv("ACP_MODELS") == "1" {
				result["configOptions"] = []data{{"id": "llm", "type": "select", "category": "model", "currentValue": "first", "options": []data{{"options": []data{{"value": "second"}, {"value": "first"}}}}}}
			}
			enc.Encode(data{"jsonrpc": "2.0", "id": 2, "result": result})
		}
	}
	enc.Encode(data{"jsonrpc": "2.0", "method": "session/request_permission", "id": 7})
	var reply data
	if dec.Decode(&reply) != nil || reply["result"].(data)["outcome"].(data)["outcome"] != "cancelled" {
		os.Exit(3)
	}
	for _, id := range []string{"other", "one"} {
		text := id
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

func TestACPModelSelection(t *testing.T) {
	t.Setenv("BABATA_ACP_FIXTURE", "1")
	exe, _ := os.Executable()
	tool := acpTool{Command: exe, Args: []string{"-test.run=^TestACPChild$"}, Cwd: t.TempDir()}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if len(tool.discover(ctx)) != 0 {
		t.Fatal("unexpected models")
	}
	t.Setenv("ACP_MODELS", "1")
	ids := tool.discover(ctx)
	if len(ids) != 2 || ids[0] != "first" || ids[1] != "second" {
		t.Fatal(ids)
	}
	tool.model = "second"
	if result := tool.run(ctx, "test", func(string) {}); result != "completed" {
		t.Fatal(result)
	}
	tool.model = "removed"
	if result := tool.run(ctx, "test", func(string) {}); result != "failed" {
		t.Fatal(result)
	}
}

func TestRejectUnknownACPSettings(t *testing.T) {
	// 未识别的权限字段不能被忽略后按普通 ACP 启动。
	for _, input := range []string{
		`{"local":{"command":"/bin/tool","cwd":"/work","approval":"/tmp/permit"}}`,
		`{"local":{"command":"/bin/tool","cwd":"/work","unsupported":true}}`,
		`{"local":{"command":"/bin/tool","cwd":"/work"}}{}`,
	} {
		tools := map[string]acpTool{}
		if decodeTools([]byte(input), &tools) == nil {
			t.Fatal("unexpected ACP settings accepted")
		}
	}
}
