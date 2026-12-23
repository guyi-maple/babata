// desktop-worker 只执行本地合成招聘站点的固定操作。
package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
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
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
	"github.com/zalando/go-keyring"
)

const scope = "browser.recruitment.mock@1"
const origin = "https://recruitment.invalid"

type data = map[string]any
type credentials struct{ DeviceID, Refresh, Access string }
type frame struct {
	ProtocolVersion                     int
	DeviceID, ConnectionID, Type, MsgID string
	Payload                             data
}
type worker struct {
	server, dir, script, tag string
	test, headless           bool
	creds                    credentials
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
	flag.StringVar(&w.server, "server", "https://localhost:8443", "服务根地址")
	flag.StringVar(&w.script, "browser", "../../web-studio/device-browser.mjs", "本机受信浏览器适配器")
	flag.BoolVar(&w.test, "local-test", false, "仅限回环地址，临时凭据与无头浏览器")
	flag.BoolVar(&w.headless, "headless", false, "无窗口运行普通模拟任务，保留系统凭据和锁屏检查")
	pair := flag.Bool("pair", false, "重新配对")
	flag.StringVar(&w.tag, "tag", "desktop", "设备用途标签")
	flag.Parse()
	if !regexp.MustCompile("^[a-zA-Z0-9_-]{1,32}$").MatchString(w.tag) {
		panic("无效设备标签")
	}
	u, e := url.Parse(w.server)
	local := u != nil && (u.Hostname() == "127.0.0.1" || u.Hostname() == "localhost" || u.Hostname() == "::1")
	if e != nil || u.Host == "" || u.User != nil || u.Path != "" || u.Fragment != "" || u.RawQuery != "" || (!local && w.test) || (u.Scheme != "https" && !(local && u.Scheme == "http")) {
		panic(invalid)
	}
	// 先检查桌面依赖，避免消耗一次性配对票据后才发现无法启动浏览器。
	if !w.test {
		check := exec.Command("node", w.script, "--check-browser")
		check.Env = w.browserEnv()
		check.Stderr = os.Stderr
		if err := check.Run(); err != nil {
			fmt.Fprintln(os.Stderr, "浏览器环境检查失败，请检查 Node.js、适配器路径和浏览器安装。", err)
			os.Exit(1)
		}
	}
	home, e := os.UserConfigDir()
	if e != nil {
		panic(e)
	}
	w.dir = filepath.Join(home, "babata", fmt.Sprintf("%x", sha256.Sum256([]byte(w.server))))
	if e = os.MkdirAll(w.dir, 0700); e != nil {
		panic(e)
	}
	if !*pair && !w.test {
		w.creds.Refresh, e = keyring.Get("babata-desktop", w.server)
		if e != nil && !errors.Is(e, keyring.ErrNotFound) {
			panic("无法读取系统凭据库")
		}
	}
	if w.creds.Refresh == "" {
		fmt.Fprintln(os.Stderr, "确认仅允许本机合成招聘站点操作，依次输入设备名、配对码和 YES（每项一行）")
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
	var group sync.WaitGroup
	defer func() { cancel(); group.Wait() }()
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
	capabilities := func() []string {
		if _, e := os.Stat(w.script); e != nil {
			return []string{}
		}
		if _, e := exec.LookPath("node"); e != nil {
			return []string{}
		}
		return []string{scope}
	}
	caps := capabilities()
	send("HELLO", data{"access": w.creds.Access, "tag": w.tag, "capabilities": caps, "version": "1.0", "cursor": "WAL"})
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
	dir := filepath.Join(w.dir, w.creds.DeviceID)
	if os.MkdirAll(dir, 0700) != nil {
		return
	}
	var running string
	var halt context.CancelFunc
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
		id, _ := f.Payload["commandId"].(string)
		switch f.Type {
		case "PONG", "EVENT_ACK":
			continue
		case "CANCEL":
			if halt != nil && running == id {
				halt()
			}
		case "COMMAND":
			if !validate(f.Payload) {
				return
			}
			if running == id {
				continue
			}
			if halt != nil {
				halt()
				group.Wait()
			}
			deadline, _ := time.Parse(time.RFC3339Nano, f.Payload["deadline"].(string))
			job, finish := context.WithDeadline(ctx, deadline)
			halt = finish
			running = id
			group.Add(1)
			go func() {
				defer group.Done()
				defer finish()
				if w.execute(job, dir, f.Payload, send) != nil {
					cancel()
				}
			}()
		default:
			return
		}
	}
}

func validate(p data) bool {
	id, _ := p["commandId"].(string)
	key, _ := p["idempotencyKey"].(string)
	action, _ := p["action"].(string)
	end, _ := p["deadline"].(string)
	deadline, e := time.Parse(time.RFC3339Nano, end)
	fence, _ := p["fenceToken"].(float64)
	_, input := p["input"].(data)
	return e == nil && time.Now().Before(deadline) && deadline.Before(time.Now().Add(16*time.Minute)) && digits.MatchString(id) && digits.MatchString(key) && input && fence >= 1 && p["origin"] == origin && p["capability"] == scope && (action == "send" || action == "scan" || action == "receipt")
}

// fsync 后再确认命令，重启后可以区分尚未完成与已提交的回执。
func journal(path string, record data) error {
	b, e := json.Marshal(record)
	if e != nil {
		return e
	}
	f, e := os.CreateTemp(filepath.Dir(path), ".wal")
	if e != nil {
		return e
	}
	defer os.Remove(f.Name())
	if _, e = f.Write(b); e == nil {
		e = f.Sync()
	}
	if closeErr := f.Close(); e == nil {
		e = closeErr
	}
	if e != nil {
		return e
	}
	if e = os.Rename(f.Name(), path); e != nil {
		return e
	}
	d, e := os.Open(filepath.Dir(path))
	if e != nil {
		return e
	}
	defer d.Close()
	return d.Sync()
}

func (w *worker) browserEnv() []string {
	return append(os.Environ(), fmt.Sprintf("BABATA_HEADLESS=%t", w.test || w.headless))
}

func (w *worker) execute(ctx context.Context, dir string, p data, send func(string, data)) error {
	id := p["commandId"].(string)
	path := filepath.Join(dir, id+".json")
	var record data
	raw, e := os.ReadFile(path)
	if os.IsNotExist(e) {
		record = data{"key": p["idempotencyKey"], "fence": p["fenceToken"]}
	} else {
		if e != nil || json.Unmarshal(raw, &record) != nil || record["key"] != p["idempotencyKey"] {
			return invalid
		}
		if fence, ok := record["fence"].(float64); !ok || fence > p["fenceToken"].(float64) {
			return invalid
		}
		// 即使上游重发原始写命令也只做查询。
		if p["action"] == "send" {
			p["action"] = "receipt"
		}
	}
	record["fence"] = p["fenceToken"]
	if e = journal(path, record); e != nil {
		return e
	}
	emit := func(t string, v data) { v["commandId"] = id; v["fenceToken"] = p["fenceToken"]; send(t, v) }
	emit("COMMAND_ACK", data{})
	if record["result"] == nil {
		emit("COMMAND_PROGRESS", data{"status": "RUNNING"})
		// 非测试运行必须由本机未锁定的图形会话发起，途中锁屏也要停止。
		job, stop := context.WithCancel(ctx)
		defer stop()
		if !w.test && p["action"] != "receipt" {
			if !desktopReady(job) {
				emit("COMMAND_RESULT", data{"status": "FAILED"})
				return nil
			}
			go func() {
				tick := time.NewTicker(time.Second)
				defer tick.Stop()
				for {
					select {
					case <-job.Done():
						return
					case <-tick.C:
						if !desktopReady(job) {
							stop()
							return
						}
					}
				}
			}()
		}
		cmd := exec.CommandContext(job, "node", w.script)
		cmd.Env = append(w.browserEnv(), "BABATA_MOCK_DIR="+dir)
		body, _ := json.Marshal(p)
		cmd.Stdin = bytes.NewReader(body)
		out, e := cmd.StdoutPipe()
		if e != nil {
			return e
		}
		cmd.Stderr = os.Stderr
		if e = cmd.Start(); e != nil {
			return e
		}
		lines := bufio.NewScanner(out)
		for lines.Scan() {
			var msg data
			if json.Unmarshal(lines.Bytes(), &msg) != nil {
				continue
			}
			switch msg["type"] {
			case "TAKEOVER":
				emit("COMMAND_PROGRESS", data{"status": "TAKEOVER"})
			case "RESULT":
				record["result"] = msg
			case "LOST":
				cmd.Wait()
				return errors.New("模拟丢失回执")
			}
		}
		if cmd.Wait() != nil || record["result"] == nil {
			if p["action"] != "scan" {
				emit("COMMAND_RESULT", data{"status": "UNKNOWN_EFFECT"})
				return invalid
			}
			record["result"] = data{"status": "FAILED"}
		}
		if e = journal(path, record); e != nil {
			return e
		}
	}
	result, ok := record["result"].(data)
	if !ok {
		return invalid
	}
	if messages, ok := result["messages"]; ok {
		emit("EVENT", data{"event": "HR", "records": messages})
		delete(result, "messages")
	}
	emit("COMMAND_RESULT", result)
	return nil
}

// 只读取系统会话状态，不从消息接受程序名或参数。
func desktopReady(ctx context.Context) bool {
	check, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	result, err := exec.CommandContext(check, "loginctl", "show-session", "self", "-p", "LockedHint", "-p", "Active").Output()
	return err == nil && strings.Contains(string(result), "Active=yes") && strings.Contains(string(result), "LockedHint=no")
}
