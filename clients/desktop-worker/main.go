// desktop-worker 提供隔离浏览器及设备网站规则同步。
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
	"os/exec"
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
	reconcile := flag.String("reconcile", "", "仅核对指定 Codex 工具的本地回执，不连接平台")
	acpFile := flag.String("acp", "", "本机允许的 ACP 工具 JSON 文件")
	flag.BoolVar(&w.acpOnly, "acp-only", false, "仅连接本地 Agent，不启动浏览器")
	flag.Func("site", "强安全模式，指定站点源或 re:正则，可重复设置，禁止平台修改", w.addSite)
	flag.StringVar(&w.server, "server", "https://localhost:8443", "服务根地址")
	flag.StringVar(&w.script, "browser", "../../web-studio/browser-tools.mjs", "本机受信浏览器适配器路径")
	flag.BoolVar(&w.test, "local-test", false, "仅限回环地址，临时凭据与无头浏览器")
	flag.BoolVar(&w.headless, "headless", false, "无窗口运行浏览器，保留系统凭据和锁屏检查")
	pair := flag.Bool("pair", false, "重新配对")
	flag.StringVar(&w.tag, "tag", "desktop", "设备用途标签")
	flag.Parse()
	tools, err := loadACP(*acpFile)
	if err != nil || w.acpOnly && len(tools) == 0 {
		panic("无效的本地 ACP 配置")
	}
	if *reconcile != "" {
		report, err := tools["acp."+*reconcile+"@1"].reconcile()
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
	if w.acpOnly {
		fmt.Fprintln(os.Stderr, "仅启用本地 ACP 工具，不开放浏览器")
	} else if w.locked {
		fmt.Fprintln(os.Stderr, "强安全模式，平台不能修改本机网站列表", w.sites)
	} else {
		fmt.Fprintln(os.Stderr, "平台可管理网站列表，未设置规则时允许访问全部 HTTP/HTTPS 网站")
	}
	// 先检查桌面依赖，避免消耗一次性配对票据后才发现无法启动浏览器。
	if !w.test && !w.acpOnly {
		check := exec.Command("node", "--enable-experimental-regexp-engine", w.script, w.siteArgument(), "--check-browser")
		check.Env = w.browserEnv()
		check.Stderr = os.Stderr
		if err := check.Run(); err != nil {
			fmt.Fprintln(os.Stderr, "浏览器环境检查失败，请检查 Node.js、适配器路径和浏览器安装。", err)
			os.Exit(1)
		}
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

func (w *worker) connect(parent context.Context) {
	ws, _, err := websocket.DefaultDialer.DialContext(parent, "ws"+strings.TrimPrefix(w.server, "http")+"/api/v1/device-ws", nil)
	if err != nil {
		return
	}
	defer ws.Close()
	ws.SetReadLimit(65536)
	ctx, cancel := context.WithCancel(parent)
	defer cancel()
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
	browserCapabilities := func() []string {
		if w.acpOnly {
			return nil
		}
		if _, e := os.Stat(w.script); e != nil {
			return []string{}
		}
		if _, e := exec.LookPath("node"); e != nil {
			return []string{}
		}
		return browserScopes
	}
	capabilities := func() []string {
		caps := append([]string{}, browserCapabilities()...)
		for scope := range w.acp {
			caps = append(caps, scope)
		}
		return caps
	}
	var slot acpSlot
	if err := w.loadSites(); err != nil {
		fmt.Fprintln(os.Stderr, "无法读取本地网站列表，停止本次连接")
		return
	}
	var browser *adapter
	if !w.acpOnly {
		browser, err = w.openBrowser(ctx)
		if err != nil {
			return
		}
		defer browser.close()
	}
	caps := capabilities()
	helloData := data{"access": w.creds.Access, "tag": w.tag, "capabilities": caps, "version": "1.1", "allowedSites": w.sites, "sitesLocked": w.locked}
	if w.acpOnly {
		delete(helloData, "allowedSites")
		delete(helloData, "sitesLocked")
	}
	send("HELLO", helloData)
	ws.SetReadDeadline(time.Now().Add(10 * time.Second))
	var hello frame
	if ws.ReadJSON(&hello) != nil || hello.Type != "WELCOME" || hello.ProtocolVersion != 1 || hello.DeviceID != w.creds.DeviceID || hello.ConnectionID == "" {
		return
	}
	session = hello.ConnectionID
	seconds, ok := hello.Payload["heartbeat"].(float64)
	if !ok || seconds < 1 || seconds > 3600 {
		return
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
				next := capabilities()
				if len(next) != len(caps) {
					caps = next
					send("CAPABILITIES_UPDATED", data{"tag": w.tag, "capabilities": caps})
				}
				send("PING", data{})
			}
		}
	}()
	seen := map[string]bool{}
	for {
		ws.SetReadDeadline(time.Now().Add(3*interval + 5*time.Second))
		var f frame
		if ws.ReadJSON(&f) != nil || f.ProtocolVersion != 1 || f.DeviceID != w.creds.DeviceID || f.ConnectionID != session || f.MsgID == "" {
			return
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
			if browser == nil || !w.invokeBrowser(ctx, browser, f.Payload, send) {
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
