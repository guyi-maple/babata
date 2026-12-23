package main

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"slices"
	"testing"
	"time"

	"github.com/gorilla/websocket"
)

// 使用真实适配器和临时网关验证列表随设备重连恢复，本机锁定不覆盖平台配置。
func TestSiteHandshake(t *testing.T) {
	if os.Getenv("BABATA_BROWSER_TEST") != "1" {
		t.Skip("需要 Playwright Chromium")
	}
	t.Setenv("XDG_CONFIG_HOME", t.TempDir())
	sockets := make(chan *websocket.Conn, 1)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var upgrade websocket.Upgrader
		conn, err := upgrade.Upgrade(w, r, nil)
		if err != nil {
			t.Error(err)
			return
		}
		sockets <- conn
	}))
	defer server.Close()
	rule := "re:https://(www|top)[.]baidu[.]com"
	run := func(local string, want []string, update []string, status string) {
		t.Helper()
		w := worker{test: true, server: server.URL, script: "../../web-studio/browser-tools.mjs", creds: credentials{DeviceID: "44"}}
		if local != "" {
			if err := w.addSite(local); err != nil {
				t.Fatal(err)
			}
		}
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		done := make(chan struct{})
		go func() { defer close(done); w.connect(ctx) }()
		var ws *websocket.Conn
		select {
		case ws = <-sockets:
		case <-ctx.Done():
			t.Fatal("connect timeout")
		}
		defer ws.Close()
		ws.SetReadDeadline(time.Now().Add(12 * time.Second))
		var hello frame
		if err := ws.ReadJSON(&hello); err != nil {
			t.Fatal(err)
		}
		sites, ok := hello.Payload["allowedSites"].([]any)
		if !ok || hello.Type != "HELLO" || hello.Payload["sitesLocked"] != (local != "") || len(sites) != len(want) {
			t.Fatal(hello)
		}
		for i, v := range want {
			if sites[i] != v {
				t.Fatal(sites)
			}
		}
		session := uuid()
		send := func(kind string, payload data) {
			if err := ws.WriteJSON(frame{ProtocolVersion: 1, DeviceID: "44", ConnectionID: session, MsgID: uuid(), Type: kind, Payload: payload}); err != nil {
				t.Fatal(err)
			}
		}
		send("WELCOME", data{"heartbeat": 30})
		id := uuid()
		send("SET_SITES", data{"updateId": id, "allowedSites": update})
		var ack frame
		if err := ws.ReadJSON(&ack); err != nil {
			t.Fatal(err)
		}
		if ack.Type != "SITES_RESULT" || ack.Payload["updateId"] != id || ack.Payload["status"] != status {
			t.Fatal(ack)
		}
		ws.Close()
		select {
		case <-done:
		case <-ctx.Done():
			t.Fatal("disconnect timeout")
		}
		if status == "REJECTED" && !slices.Equal(w.sites, want) {
			t.Fatal("locked sites changed")
		}
	}
	run("", []string{}, []string{rule}, "APPLIED")
	run("https://example.org", []string{"https://example.org"}, []string{}, "REJECTED")
	run("", []string{rule}, []string{}, "APPLIED")
}
