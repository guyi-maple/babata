package main

import (
	"context"
	"encoding/json"
	"io"
	"os"
	"os/exec"
	"slices"
	"strconv"
	"strings"
	"time"
)

var browserScopes = []string{"browser.navigate@1", "browser.tree@1", "browser.click@1", "browser.input@1"}

func (w *worker) siteArgument() string {
	if len(w.sites) == 0 {
		return "[]"
	}
	raw, _ := json.Marshal(w.sites)
	return string(raw)
}

// 连接内复用同一个隔离页面，断开即销毁。
type adapter struct {
	cmd    *exec.Cmd
	input  io.WriteCloser
	output *json.Decoder
	seen   map[string]bool
}

func (w *worker) openBrowser(ctx context.Context) (*adapter, error) {
	cmd := exec.CommandContext(ctx, "node", "--enable-experimental-regexp-engine", w.script, w.siteArgument())
	cmd.Env = w.browserEnv()
	in, err := cmd.StdinPipe()
	if err != nil {
		return nil, err
	}
	out, err := cmd.StdoutPipe()
	if err != nil {
		return nil, err
	}
	if err = cmd.Start(); err != nil {
		return nil, err
	}
	a := &adapter{cmd, in, json.NewDecoder(out), map[string]bool{}}
	var ready bool
	if a.output.Decode(&ready) != nil || !ready {
		a.close()
		return nil, invalid
	}
	return a, nil
}

func (a *adapter) close() {
	a.input.Close()
	a.cmd.Wait()
}

// GNOME 终端进程可能属于用户服务而没有自己的 logind 会话。
// auto 优先选择调用方会话，找不到时使用当前用户的图形会话。
func desktopError(ctx context.Context) string {
	check, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	result, err := exec.CommandContext(check, "loginctl", "show-session", "auto",
		"-p", "User", "-p", "Type", "-p", "Remote", "-p", "Active", "-p", "LockedHint").Output()
	if err != nil {
		return "DESKTOP_SESSION_UNAVAILABLE"
	}
	return sessionError(string(result), os.Getuid())
}

func sessionError(result string, uid int) string {
	props := map[string]string{}
	for _, line := range strings.Split(result, "\n") {
		if key, value, ok := strings.Cut(line, "="); ok {
			props[key] = value
		}
	}
	// 只接受本人本地桌面，不能用 SSH 或终端会话的状态代替锁屏状态。
	if props["User"] != strconv.Itoa(uid) || props["Remote"] != "no" ||
		(props["Type"] != "x11" && props["Type"] != "wayland") {
		return "DESKTOP_SESSION_UNAVAILABLE"
	}
	if props["LockedHint"] == "yes" {
		return "DESKTOP_LOCKED"
	}
	if props["Active"] == "no" {
		return "DESKTOP_INACTIVE"
	}
	if props["Active"] != "yes" || props["LockedHint"] != "no" {
		return "DESKTOP_SESSION_UNAVAILABLE"
	}
	return ""
}

func (w *worker) invokeBrowser(ctx context.Context, a *adapter, p data, send func(string, data)) bool {
	id, _ := p["callId"].(string)
	scope, _ := p["capability"].(string)
	end, _ := p["deadline"].(string)
	deadline, err := time.Parse(time.RFC3339Nano, end)
	if err != nil || len(id) != 36 || !slices.Contains(browserScopes, scope) || a.seen[id] {
		return false
	}
	a.seen[id] = true
	var result data
	reason := ""
	if !w.test {
		reason = desktopError(ctx)
	}
	if !time.Now().Before(deadline) {
		reason = "DEADLINE_EXCEEDED"
	}
	if reason != "" {
		result = data{"status": "FAILED", "output": data{"error": reason}}
	} else {
		if json.NewEncoder(a.input).Encode(p) != nil || a.output.Decode(&result) != nil {
			return false
		}
	}
	result["callId"] = id
	send("TOOL_RESULT", result)
	return true
}
