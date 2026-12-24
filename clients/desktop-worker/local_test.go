package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/modelcontextprotocol/go-sdk/mcp"
)

func TestLocalRead(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/redirect" {
			http.Redirect(w, r, "/other", 302)
			return
		}
		w.Write([]byte(`{"ok":true}`))
	}))
	defer server.Close()
	config := filepath.Join(t.TempDir(), "reads.json")
	if err := os.WriteFile(config, []byte(`{"cli.date@1":{"description":"日期","command":"/bin/echo","args":["ok"],"readOnly":true},"http.state@1":{"description":"查询","url":"`+server.URL+`","readOnly":true}}`), 0600); err != nil {
		t.Fatal(err)
	}
	reads, err := loadReads(config)
	if err != nil {
		t.Fatal(err)
	}
	w := worker{reads: reads, test: true}
	if len(w.capabilities(nil)) != 2 {
		t.Fatal("声明丢失")
	}
	for _, r := range reads {
		var reply data
		send := func(_ string, d data) { reply = d }
		p := data{"callId": uuid(), "deadline": time.Now().Add(time.Second * 5).Format(time.RFC3339Nano), "input": data{}}
		w.invokeRead(context.Background(), r, p, send)
		if reply["status"] != "SUCCEEDED" {
			t.Fatal(reply)
		}
		p["input"] = data{"url": "other"}
		w.invokeRead(context.Background(), r, p, send)
		if reply["status"] != "FAILED" {
			t.Fatal("意外接受模型参数")
		}
	}
	if _, err := (localRead{URL: server.URL + "/redirect"}).execute(context.Background()); err == nil {
		t.Fatal("不应跟随重定向")
	}
}

func TestLocalMCP(t *testing.T) {
	if os.Args[len(os.Args)-1] == "fixture" {
		server := mcp.NewServer(&mcp.Implementation{Name: "fixture", Version: "1"}, nil)
		for _, name := range []string{"read", "write"} {
			mcp.AddTool(server, &mcp.Tool{Name: name, Annotations: &mcp.ToolAnnotations{ReadOnlyHint: name == "read"}},
				func(context.Context, *mcp.CallToolRequest, struct{}) (*mcp.CallToolResult, any, error) {
					return &mcp.CallToolResult{Content: []mcp.Content{&mcp.TextContent{Text: "ok"}}}, nil, nil
				})
		}
		if server.Run(context.Background(), &mcp.StdioTransport{}) != nil {
			os.Exit(1)
		}
		os.Exit(0)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	r := localRead{Command: os.Args[0], Args: []string{"-test.run=^TestLocalMCP$", "fixture"}, Tool: "read", ReadOnly: true}
	out, err := r.execute(ctx)
	if err != nil || string(out["result"].(json.RawMessage)) != "\"ok\"" {
		t.Fatal(out, err)
	}
	for _, name := range []string{"write", "missing"} {
		r.Tool = name
		if _, err := r.execute(ctx); err == nil {
			t.Fatal("不应允许调用", name)
		}
	}
}
