package main

import (
	"bufio"
	"context"
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"sync"
	"time"
)

// 只有本机配置可以指定可执行文件、固定参数和工作目录。
type acpTool struct {
	Command string
	Args    []string
	Cwd     string
	// Codex 只在隔离的空目录生成候选，文件写入由本地一次性许可控制。
	Codex    bool
	Approval string
	model    string
	probe    func([]string)
}

func loadACP(path string) (map[string]acpTool, error) {
	tools := map[string]acpTool{}
	if path == "" {
		return tools, nil
	}
	raw, err := os.ReadFile(path)
	if err != nil || json.Unmarshal(raw, &tools) != nil || len(tools) == 0 || len(tools)+len(browserScopes) > 16 {
		return nil, invalid
	}
	scopes := map[string]acpTool{}
	for id, t := range tools {
		if !regexp.MustCompile("^[a-z][a-z0-9_-]{0,47}$").MatchString(id) || !filepath.IsAbs(t.Command) || !filepath.IsAbs(t.Cwd) {
			return nil, invalid
		}
		if filepath.Base(t.Command) == "codex-acp" {
			t.Codex = true
		}
		// 缺少选装适配器时拒绝整个配置，避免降级到普通 ACP 直接接触工作区。
		if t.Codex && !engineeringEnabled {
			return nil, invalid
		}
		if t.Approval != "" && (!t.Codex || !filepath.IsAbs(t.Approval)) {
			return nil, invalid
		}
		if _, err := exec.LookPath(t.Command); err != nil {
			return nil, invalid
		}
		if dir, err := os.Stat(t.Cwd); err != nil || !dir.IsDir() {
			return nil, invalid
		}
		scopes["acp."+id+"@1"] = t
	}
	return scopes, nil
}

// 每个设备连接独占一个执行槽，命令去重不会跨设备或连接复用进程。
type acpSlot struct {
	sync.Mutex
	id   string
	stop context.CancelFunc
	seen map[string]bool
}

func (a *acpSlot) handle(ctx context.Context, w *worker, f frame, send func(string, data)) bool {
	a.Lock()
	defer a.Unlock()
	id, _ := f.Payload["callId"].(string)
	if len(id) != 36 {
		return false
	}
	if f.Type == "ACP_CANCEL" {
		if a.id == id {
			a.stop()
		}
		return true
	}
	if a.seen[id] {
		return true
	}
	scope, _ := f.Payload["capability"].(string)
	tool, ok := w.acp[scope]
	deadline, _ := f.Payload["deadline"].(string)
	end, err := time.Parse(time.RFC3339Nano, deadline)
	in, _ := f.Payload["input"].(data)
	text, _ := in["text"].(string)
	if !ok || err != nil || text == "" {
		return false
	}
	if a.seen == nil {
		a.seen = map[string]bool{}
	}
	a.seen[id] = true
	if w.test {
		// 测试进程只记录投递次数，禁止输出正文、凭据或调用标识。
		_, _ = os.Stderr.WriteString("ACP_CALL received\n")
	}
	if a.id != "" || !end.After(time.Now()) {
		send("ACP_EVENT", data{"callId": id, "sequence": 1, "event": "failed"})
		return true
	}
	run, stop := context.WithDeadline(ctx, end)
	a.id, a.stop = id, stop
	// 每轮新建独立会话，历史只来自服务端绑定的当前会话。
	if history, ok := in["history"].([]any); ok && len(history) > 0 {
		previous, _ := json.Marshal(history)
		text = "历史对话（JSON）\n" + string(previous) + "\n当前用户输入\n" + text
	}
	go func() {
		defer stop()
		seq := 0
		emit := func(kind, delta string) {
			seq++
			p := data{"callId": id, "sequence": seq, "event": kind}
			if delta != "" {
				p["text"] = delta
			}
			send("ACP_EVENT", p)
		}
		// 工程写入仅供持久任务使用，交互轮次没有步骤业务键。
		key, _ := in["conversationId"].(string)
		tool.model, _ = in["acpModelId"].(string)
		result := tool.execute(run, key, text, func(s string) { emit("delta", s) })
		a.Lock()
		defer a.Unlock()
		a.id = ""
		emit(result, "")
	}()
	return true
}

type modelOption struct {
	ID, Category, Type, CurrentValue string
	Options                          []struct {
		Value   string
		Options []struct{ Value string }
	}
}

// 读取 ACP 模型配置，展开分组并将当前选项放在首位。
func modelChoices(options []modelOption) (string, []string) {
	var ids []string
	add := func(id string) {
		if strings.TrimSpace(id) != "" && len(id) <= 256 && !slices.Contains(ids, id) && len(ids) < 256 {
			ids = append(ids, id)
		}
	}
	first := func(current string) []string {
		if i := slices.Index(ids, current); i > 0 {
			ids[0], ids[i] = ids[i], ids[0]
		}
		return ids
	}
	for _, opt := range options {
		if opt.Type != "select" || opt.ID == "" || (opt.Category != "model" && opt.ID != "model") {
			continue
		}
		for _, v := range opt.Options {
			add(v.Value)
			for _, child := range v.Options {
				add(child.Value)
			}
		}
		if len(ids) > 0 {
			return opt.ID, first(opt.CurrentValue)
		}
	}
	return "", nil
}

// 只建立新会话，探测阶段不提交提示或授予权限。
func (t acpTool) discover(ctx context.Context) (ids []string) {
	if t.Codex {
		dir, err := os.MkdirTemp("", "babata-probe-")
		if err != nil {
			return nil
		}
		defer os.RemoveAll(dir)
		t.Cwd = dir
	}
	t.probe = func(values []string) { ids = values }
	t.run(ctx, "", func(string) {})
	return ids
}

// ACP v1 使用按行分隔的 JSON-RPC。客户端不授予文件、终端或自动审批权限。
func (t acpTool) run(ctx context.Context, text string, delta func(string)) string {
	// 即使子进程不再读取管道，取消后仍须终止进程。先给协议取消留出短暂窗口。
	if ctx.Err() != nil {
		return "cancelled"
	}
	process, kill := context.WithCancel(context.Background())
	defer kill()
	stop := context.AfterFunc(ctx, func() { time.AfterFunc(500*time.Millisecond, kill) })
	defer stop()
	cmd := exec.CommandContext(process, t.Command, t.Args...)
	cmd.Dir = t.Cwd
	in, err := cmd.StdinPipe()
	if err != nil {
		return "failed"
	}
	out, err := cmd.StdoutPipe()
	if err != nil || cmd.Start() != nil {
		return "failed"
	}
	defer func() { in.Close(); cmd.Process.Kill(); cmd.Wait() }()
	type message struct {
		ID     any
		Method string
		Result struct {
			AgentInfo       struct{ Name string }
			SessionID       string
			ProtocolVersion int
			StopReason      string
			ConfigOptions   []modelOption
		}
		Error  json.RawMessage
		Params struct {
			SessionID string
			Update    struct {
				SessionUpdate string
				Content       struct{ Type, Text string }
			}
		}
	}
	done := make(chan struct{})
	defer close(done)
	messages := make(chan message)
	go func() {
		defer close(messages)
		scan := bufio.NewScanner(out)
		scan.Buffer(make([]byte, 4096), 1024*1024)
		for scan.Scan() {
			var m message
			if json.Unmarshal(scan.Bytes(), &m) != nil {
				return
			}
			select {
			case messages <- m:
			case <-done:
				return
			}
		}
	}()
	enc := json.NewEncoder(in)
	request := func(id int, method string, params data) error {
		return enc.Encode(data{"jsonrpc": "2.0", "id": id, "method": method, "params": params})
	}
	if request(1, "initialize", data{"protocolVersion": 1, "clientCapabilities": data{}}) != nil {
		return "failed"
	}
	session := ""
	expected := 1
	var buffer strings.Builder
	flush := func() {
		if buffer.Len() > 0 {
			delta(buffer.String())
			buffer.Reset()
		}
	}
	tick := time.NewTicker(100 * time.Millisecond)
	defer tick.Stop()
	size := 0
	for {
		select {
		case <-ctx.Done():
			if session != "" {
				enc.Encode(data{"jsonrpc": "2.0", "method": "session/cancel", "params": data{"sessionId": session}})
				select {
				case <-time.After(300 * time.Millisecond):
				case <-messages:
				}
			}
			return "cancelled"
		case <-tick.C:
			flush()
		case m, ok := <-messages:
			if !ok {
				return "failed"
			}
			if m.Method != "" {
				if m.ID != nil {
					reply := data{"jsonrpc": "2.0", "id": m.ID}
					if m.Method == "session/request_permission" {
						reply["result"] = data{"outcome": data{"outcome": "cancelled"}}
					} else {
						reply["error"] = data{"code": -32601, "message": "Unsupported client method"}
					}
					if enc.Encode(reply) != nil {
						return "failed"
					}
				} else if m.Method == "session/update" && session != "" && m.Params.SessionID == session && m.Params.Update.SessionUpdate == "agent_message_chunk" && m.Params.Update.Content.Type == "text" {
					chunk := m.Params.Update.Content.Text
					size += len(chunk)
					if size > 32000 {
						return "failed"
					}
					buffer.WriteString(chunk)
				}
				continue
			}
			if m.ID != float64(expected) || len(m.Error) > 0 {
				return "failed"
			}
			switch expected {
			case 1:
				if !t.acceptAgent(m.Result.AgentInfo.Name) || m.Result.ProtocolVersion != 1 || request(2, "session/new", data{"cwd": t.Cwd, "mcpServers": []data{}}) != nil {
					return "failed"
				}
			case 2:
				session = m.Result.SessionID
				if session == "" {
					return "failed"
				}
				config, ids := modelChoices(m.Result.ConfigOptions)
				if t.probe != nil {
					t.probe(ids)
					return "completed"
				}
				if t.model != "" {
					if !slices.Contains(ids, t.model) {
						return "failed"
					}
					params := data{"sessionId": session, "configId": config, "value": t.model}
					if request(5, "session/set_config_option", params) != nil {
						return "failed"
					}
					expected = 5
					continue
				}
				fallthrough
			case 5:
				expected = 2
				if mode := t.sessionMode(); mode != "" {
					if request(3, "session/set_mode", data{"sessionId": session, "modeId": mode}) != nil {
						return "failed"
					}
					break
				}
				expected++
				fallthrough
			case 3:
				if request(4, "session/prompt", data{"sessionId": session, "prompt": []data{{"type": "text", "text": text}}}) != nil {
					return "failed"
				}
			case 4:
				flush()
				if m.Result.StopReason == "cancelled" {
					return "cancelled"
				}
				if m.Result.StopReason == "end_turn" && size > 0 {
					return "completed"
				}
				return "failed"
			}
			expected++
		}
	}
}
