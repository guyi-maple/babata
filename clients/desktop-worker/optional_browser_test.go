package main

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"testing"
	"time"

	"github.com/gorilla/websocket"
)

// 不依赖本机安装 Node 或 Playwright，直接验证平台收到的声明和同一条连接上的工具调用。
func TestOptionalBrowser(t *testing.T) {
	for _, mode := range []string{"missing-node", "launch-failed", "crash", "no-display"} {
		t.Run(mode, func(t *testing.T) {
			dir := t.TempDir()
			t.Setenv("XDG_CONFIG_HOME", dir)
			t.Setenv("BABATA_ACP_FIXTURE", "1")
			w := worker{tag: "desktop", creds: credentials{DeviceID: "44", Access: "test"}, script: "../../web-studio/browser-tools.mjs"}
			if mode == "no-display" {
				// macOS 使用原生窗口服务，清空 X11 和 Wayland 变量并不会关闭图形会话。
				if runtime.GOOS != "linux" {
					t.Skip("仅 Linux 通过 DISPLAY 或 WAYLAND_DISPLAY 模拟无图形环境")
				}
				if os.Getenv("BABATA_BROWSER_TEST") != "1" {
					t.Skip("需要本机 Playwright Chromium")
				}
				t.Setenv("DISPLAY", "")
				t.Setenv("WAYLAND_DISPLAY", "")
			} else {
				t.Setenv("PATH", dir)
				if mode != "missing-node" {
					source := "#!/bin/sh\nexit 1\n"
					if mode == "crash" {
						source = "#!/bin/sh\necho true\nread -r request\nexit 1\n"
						w.test = true
					}
					if err := os.WriteFile(filepath.Join(dir, "node"), []byte(source), 0700); err != nil {
						t.Fatal(err)
					}
				}
			}
			const scope = "acp.local@1"
			if mode != "missing-node" {
				exe, err := os.Executable()
				if err != nil {
					t.Fatal(err)
				}
				w.acp = map[string]acpTool{scope: {Command: exe, Args: []string{"-test.run=^TestACPChild$"}, Cwd: dir}}
			}
			sockets := make(chan *websocket.Conn, 1)
			server := httptest.NewServer(http.HandlerFunc(func(out http.ResponseWriter, r *http.Request) {
				var upgrade websocket.Upgrader
				ws, err := upgrade.Upgrade(out, r, nil)
				if err != nil {
					t.Error(err)
					return
				}
				sockets <- ws
			}))
			defer server.Close()
			w.server = server.URL
			ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
			defer cancel()
			done := make(chan struct{})
			go func() { defer close(done); w.connect(ctx) }()
			var ws *websocket.Conn
			select {
			case ws = <-sockets:
			case <-done:
				t.Fatal("设备未建立连接")
			case <-ctx.Done():
				t.Fatal(ctx.Err())
			}
			defer ws.Close()
			ws.SetReadDeadline(time.Now().Add(8 * time.Second))
			read := func(kind string) data {
				t.Helper()
				var f frame
				if err := ws.ReadJSON(&f); err != nil {
					t.Fatal(err)
				}
				if f.Type != kind {
					t.Fatalf("期望 %s，收到 %s", kind, f.Type)
				}
				return f.Payload
			}
			session := uuid()
			send := func(kind string, p data) {
				t.Helper()
				if err := ws.WriteJSON(frame{DeviceID: "44", ProtocolVersion: 1, ConnectionID: session, MsgID: uuid(), Type: kind, Payload: p}); err != nil {
					t.Fatal(err)
				}
			}
			hello := read("HELLO")
			caps, ok := hello["capabilities"].([]any)
			if !ok {
				t.Fatal("空能力必须编码为数组")
			}
			if mode == "crash" {
				contracts := hello["contracts"].(data)
				if len(contracts) != len(browserScopes) || contracts["browser.click@1"].(data)["effect"] != "SIDE_EFFECT" {
					t.Fatal("浏览器没有声明准确的调用影响")
				}
				if len(caps) != len(browserScopes)+1 {
					t.Fatal(caps)
				}
			} else if hello["allowedSites"] != nil || hello["sitesLocked"] != nil || len(caps) != len(w.acp) {
				t.Fatal("未就绪时不应上报浏览器能力或网站规则")
			}
			send("WELCOME", data{"heartbeat": 30})
			deadline := time.Now().Add(6 * time.Second).Format(time.RFC3339Nano)
			send("TOOL_CALL", data{"callId": uuid(), "deadline": deadline, "capability": "browser.tree@1", "input": data{}})
			result := read("TOOL_RESULT")
			if mode == "crash" {
				if result["status"] != "UNKNOWN_EFFECT" {
					t.Fatal(result)
				}
				update := read("CAPABILITIES_UPDATED")
				if len(update["contracts"].(data)) != 0 {
					t.Fatal("退出后仍上报浏览器契约")
				}
				caps = update["capabilities"].([]any)
			} else if result["status"] != "FAILED" {
				t.Fatal(result)
			}
			send("SET_SITES", data{"updateId": uuid(), "allowedSites": []string{}})
			if read("SITES_RESULT")["status"] != "REJECTED" {
				t.Fatal("浏览器未就绪时不能应用远程规则")
			}
			if w.acp != nil {
				if len(caps) != 1 || caps[0] != scope {
					t.Fatal(caps)
				}
				send("ACP_CALL", data{"callId": uuid(), "capability": scope, "deadline": deadline, "input": data{"text": "test"}})
				if read("ACP_EVENT")["event"] != "delta" || read("ACP_EVENT")["event"] != "completed" {
					t.Fatal("ACP 调用失败")
				}
			}
			ws.Close()
			select {
			case <-done:
			case <-ctx.Done():
				t.Fatal(ctx.Err())
			}
		})
	}
}
