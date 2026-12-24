// desktop-worker 连接平台，按本机可用性声明 ACP 和浏览器工具。
package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/signal"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
	"github.com/zalando/go-keyring"
)

type data = map[string]any
type credentials struct{ DeviceID, Refresh, Access string }
type frame struct {
	ProtocolVersion                     int
	DeviceID, ConnectionID, Type, MsgID string
	Payload                             data
}
type worker struct {
	reads               map[string]localRead
	acp                 map[string]acpTool
	acpOnly             bool
	server, script, tag string
	sites               []string
	locked              bool
	test, headless      bool
	creds               credentials
}

var invalid = errors.New("设备协议或授权无效")
var digits = regexp.MustCompile("^[1-9][0-9]{0,18}$")

func uuid() string {
	b := make([]byte, 16)
	if _, e := rand.Read(b); e != nil {
		panic(e)
	}
	b[6] = b[6]&15 | 64
	b[8] = b[8]&63 | 128
	return fmt.Sprintf("%x-%x-%x-%x-%x", b[:4], b[4:6], b[6:8], b[8:10], b[10:])
}

func (w *worker) exchange(path string, body data) error {
	raw, _ := json.Marshal(body)
	client := http.Client{Timeout: 10 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	r, e := client.Post(w.server+"/api/v1/device-"+path, "application/json", bytes.NewReader(raw))
	if e != nil {
		return e
	}
	defer r.Body.Close()
	if r.StatusCode >= 400 && r.StatusCode < 500 {
		return invalid
	}
	if r.StatusCode != 200 {
		return errors.New("服务暂不可用")
	}
	var c credentials
	if json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&c) != nil || !digits.MatchString(c.DeviceID) || c.Access == "" || c.Refresh == "" {
		return invalid
	}
	if !w.test {
		if err := keyring.Set("babata-desktop", w.server, c.Refresh); err != nil {
			return err
		}
	}
	w.creds = c
	return nil
}

func main() {
	var w worker
	var reconcile string
	if engineeringEnabled {
		flag.StringVar(&reconcile, "reconcile", "", "仅核对指定工具的本地回执，不连接平台")
	}
	readFile := flag.String("reads", "", "本地只读 CLI、MCP 与 HTTP 配置")
	acpFile := flag.String("acp", "", "本机允许的 ACP 工具 JSON 文件")
	flag.BoolVar(&w.acpOnly, "acp-only", false, "不启动浏览器，保留已配置的本地工具")
	flag.Func("site", "强安全模式，指定站点源或 re:正则，可重复设置，禁止平台修改", w.addSite)
	flag.StringVar(&w.server, "server", "https://localhost:8443", "服务根地址")
	flag.StringVar(&w.script, "browser", "../../web-studio/browser-tools.mjs", "本机受信浏览器适配器路径")
	flag.BoolVar(&w.test, "local-test", false, "仅限回环地址，临时凭据与无头浏览器")
	flag.BoolVar(&w.headless, "headless", false, "无窗口运行浏览器，保留系统凭据和锁屏检查")
	pair := flag.Bool("pair", false, "重新配对")
	flag.StringVar(&w.tag, "tag", "desktop", "设备用途标签")
	flag.Parse()
	tools, err := loadACP(*acpFile)
	if err != nil {
		panic("无效的本地 ACP 配置")
	}
	w.reads, err = loadReads(*readFile)
	if err != nil || w.acpOnly && len(tools) == 0 && len(w.reads) == 0 {
		panic("无效的本地只读配置或未指定可用操作")
	}
	if reconcile != "" {
		report, err := tools["acp."+reconcile+"@1"].reconcile()
		if err != nil {
			fmt.Fprintln(os.Stderr, "结果未知，请人工核对原工作区，未重试")
			os.Exit(1)
		}
		fmt.Println(report)
		return
	}
	w.acp = tools
	if !regexp.MustCompile("^[a-zA-Z0-9_-]{1,32}$").MatchString(w.tag) {
		panic("无效设备标签")
	}
	u, e := url.Parse(w.server)
	local := u != nil && (u.Hostname() == "127.0.0.1" || u.Hostname() == "localhost" || u.Hostname() == "::1")
	if e != nil || u.Host == "" || u.User != nil || u.Path != "" || u.Fragment != "" || u.RawQuery != "" || (!local && w.test) || (u.Scheme != "https" && !(local && u.Scheme == "http")) {
		panic(invalid)
	}
	if !*pair && !w.test {
		w.creds.Refresh, e = keyring.Get("babata-desktop", w.server)
		if e != nil && !errors.Is(e, keyring.ErrNotFound) {
			panic("无法读取系统凭据库")
		}
	}
	if w.creds.Refresh == "" {
		fmt.Fprintln(os.Stderr, "确认本机已配置的设备能力，依次输入设备名、配对码和 YES（每项一行）")
		in := bufio.NewScanner(os.Stdin)
		read := func() string {
			if !in.Scan() {
				return ""
			}
			return strings.TrimSpace(in.Text())
		}
		name, ticket := read(), read()
		if name == "" || ticket == "" || read() != "YES" {
			return
		}
		if e = w.exchange("link", data{"ticket": ticket, "name": name}); e != nil {
			panic("配对或保存凭据失败")
		}
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()
	delay := time.Second
	for ctx.Err() == nil {
		if w.creds.Access == "" {
			e = w.exchange("refresh", data{"refresh": w.creds.Refresh})
			if errors.Is(e, invalid) {
				if !w.test {
					keyring.Delete("babata-desktop", w.server)
				}
				fmt.Fprintln(os.Stderr, "授权已失效")
				return
			}
		}
		if w.creds.Access != "" {
			start := time.Now()
			w.connect(ctx)
			w.creds.Access = ""
			if time.Since(start) > 30*time.Second {
				delay = time.Second
			}
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(delay):
		}
		delay = min(delay*2, 30*time.Second)
	}
}

// 只有本次连接真正启动的适配器才能声明浏览器能力。空列表也要编码为 []。
func (w *worker) capabilities(browser *adapter) []string {
	caps := []string{}
	for scope := range w.reads {
		caps = append(caps, scope)
	}
	if browser != nil {
		caps = append(caps, browserScopes...)
	}
	for scope := range w.acp {
		caps = append(caps, scope)
	}
	return caps
}

func (w *worker) connect(parent context.Context) {
	ctx, cancel := context.WithCancel(parent)
	defer cancel()
	// 在 WebSocket 握手前探测，避免浏览器启动耗尽平台首帧时限。
	models := map[string][]string{}
	for scope, tool := range w.acp {
		probe, stop := context.WithTimeout(ctx, 8*time.Second)
		ids := tool.discover(probe)
		stop()
		// 为 HELLO 其他字段保留空间，避免超过设备帧大小限制。
		if len(ids) > 0 {
			models[scope] = ids
			if raw, _ := json.Marshal(models); len(raw) > 48000 {
				delete(models, scope)
			}
		}
	}
	browser := w.optionalBrowser(ctx)
	defer func() {
		if browser != nil {
			browser.close()
		}
	}()
	ws, _, err := websocket.DefaultDialer.DialContext(ctx, "ws"+strings.TrimPrefix(w.server, "http")+"/api/v1/device-ws", nil)
	if err != nil {
		if ctx.Err() == nil {
			fmt.Fprintln(os.Stderr, "无法建立平台连接，将自动重试")
		}
		return
	}
	defer ws.Close()
	ws.SetReadLimit(65536)
	go func() { <-ctx.Done(); ws.Close() }()
	var mu sync.Mutex
	deviceID := w.creds.DeviceID
	session := ""
	send := func(typ string, p data) {
		mu.Lock()
		defer mu.Unlock()
		ws.SetWriteDeadline(time.Now().Add(5 * time.Second))
		if ws.WriteJSON(data{"protocolVersion": 1, "type": typ, "deviceId": deviceID, "msgId": uuid(), "connectionId": session, "sentAt": time.Now().UTC(), "payload": p}) != nil {
			cancel()
		}
	}
	var slot acpSlot
	caps := w.capabilities(browser)
	helloData := data{"readDescriptions": w.readDescriptions(), "acpModels": models, "access": w.creds.Access, "tag": w.tag, "capabilities": caps, "version": "1.1"}
	if browser != nil {
		helloData["allowedSites"] = w.sites
		helloData["sitesLocked"] = w.locked
	}
	send("HELLO", helloData)
	ws.SetReadDeadline(time.Now().Add(10 * time.Second))
	var hello frame
	defer func() {
		if parent.Err() != nil {
			return
		}
		if session == "" {
			fmt.Fprintln(os.Stderr, "未收到有效的平台握手确认，将自动重试")
		} else {
			fmt.Fprintln(os.Stderr, "平台连接已断开，将自动重连")
		}
	}()
	if ws.ReadJSON(&hello) != nil || hello.Type != "WELCOME" || hello.ProtocolVersion != 1 || hello.DeviceID != w.creds.DeviceID || hello.ConnectionID == "" {
		return
	}
	seconds, ok := hello.Payload["heartbeat"].(float64)
	if !ok || seconds < 1 || seconds > 3600 {
		return
	}
	session = hello.ConnectionID
	fmt.Fprintf(os.Stderr, "已连接平台，已上报 %d 项能力\n", len(caps))
	if len(caps) == 0 {
		fmt.Fprintln(os.Stderr, "当前没有可供 Agent 调用的工具，可通过 -acp 指定本地工具配置文件")
	}
	interval := time.Duration(seconds) * time.Second
	go func() {
		t := time.NewTicker(interval)
		defer t.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-t.C:
				send("PING", data{})
			}
		}
	}()
	// 读循环与工具调度分离，适配器退出时不必等待下一条平台指令。
	frames := make(chan frame)
	go func() {
		defer close(frames)
		defer cancel()
		for {
			ws.SetReadDeadline(time.Now().Add(3*interval + 5*time.Second))
			var f frame
			if ws.ReadJSON(&f) != nil {
				return
			}
			select {
			case frames <- f:
			case <-ctx.Done():
				return
			}
		}
	}()
	withdraw := func() {
		browser.close()
		browser = nil
		send("CAPABILITIES_UPDATED", data{"readDescriptions": w.readDescriptions(), "tag": w.tag, "capabilities": w.capabilities(nil)})
		fmt.Fprintln(os.Stderr, "浏览器适配器已退出，已撤下浏览器工具，其他能力保持连接")
	}
	seen := map[string]bool{}
	for {
		var exited <-chan struct{}
		if browser != nil {
			exited = browser.done
		}
		var f frame
		select {
		case <-ctx.Done():
			return
		case <-exited:
			withdraw()
			continue
		case f, ok = <-frames:
			if !ok || f.ProtocolVersion != 1 || f.DeviceID != w.creds.DeviceID || f.ConnectionID != session || f.MsgID == "" {
				return
			}
		}
		if seen[f.MsgID] {
			continue
		}
		seen[f.MsgID] = true
		switch f.Type {
		case "PONG", "EVENT_ACK":
			continue
		case "ACP_CALL", "ACP_CANCEL":
			if !slot.handle(ctx, w, f, send) {
				return
			}
		case "SET_SITES":
			if browser == nil {
				send("SITES_RESULT", data{"updateId": f.Payload["updateId"], "status": "REJECTED"})
				continue
			}
			id, ok := f.Payload["updateId"].(string)
			if !ok || len(id) != 36 {
				return
			}
			status := w.applySites(ctx, browser, f.Payload)
			send("SITES_RESULT", data{"updateId": id, "status": status, "allowedSites": w.sites})
		case "TOOL_CALL":
			scope, _ := f.Payload["capability"].(string)
			if r, ok := w.reads[scope]; ok {
				w.invokeRead(ctx, r, f.Payload, send)
				continue
			}
			if browser == nil {
				send("TOOL_RESULT", data{"callId": f.Payload["callId"], "status": "FAILED", "output": data{"error": "BROWSER_UNAVAILABLE"}})
				continue
			}
			if !w.invokeBrowser(ctx, browser, f.Payload, send) {
				return
			}
		default:
			return
		}
	}
}

func (w *worker) browserEnv() []string {
	return append(os.Environ(), fmt.Sprintf("BABATA_HEADLESS=%t", w.test || w.headless))
}
