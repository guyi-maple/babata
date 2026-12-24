package main

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"

	"github.com/modelcontextprotocol/go-sdk/mcp"
)

// 本机用户明确选择的只读操作。模型不能提供程序、参数、工作目录或网络地址。
type localRead struct {
	Parameters  map[string][]string `json:"parameters"`
	Description string              `json:"description"`
	ReadOnly    bool                `json:"readOnly"`
	Command     string              `json:"command"`
	Args        []string            `json:"args"`
	Dir         string              `json:"dir"`
	Tool        string              `json:"tool"`
	URL         string              `json:"url"`
}

var localScope = regexp.MustCompile(`^(cli|http|mcp)\.[a-z][a-z0-9_-]{0,47}@[1-9][0-9]{0,8}$`)

func loadReads(path string) (map[string]localRead, error) {
	if path == "" {
		return nil, nil
	}
	file, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer file.Close()
	var reads map[string]localRead
	decoder := json.NewDecoder(file)
	decoder.DisallowUnknownFields()
	if decoder.Decode(&reads) != nil || decoder.Decode(new(any)) != io.EOF || len(reads) == 0 {
		return nil, invalid
	}
	for name, r := range reads {
		if !localScope.MatchString(name) || !r.ReadOnly || strings.TrimSpace(r.Description) == "" || len(r.Description) > 512 {
			return nil, invalid
		}
		isMCP := strings.HasPrefix(name, "mcp.")
		for key, options := range r.Parameters {
			if !isMCP || !regexp.MustCompile("^[a-zA-Z][a-zA-Z0-9_]{0,63}$").MatchString(key) || len(options) == 0 {
				return nil, invalid
			}
		}
		if isMCP != (r.Tool != "") || strings.TrimSpace(r.Tool) != r.Tool {
			return nil, invalid
		}
		if isMCP || strings.HasPrefix(name, "cli.") {
			if r.URL != "" || !filepath.IsAbs(r.Command) || r.Dir != "" && !filepath.IsAbs(r.Dir) {
				return nil, invalid
			}
		} else {
			u, err := url.Parse(r.URL)
			if err != nil || u.Hostname() == "" || u.User != nil || u.Fragment != "" || (u.Scheme != "http" && u.Scheme != "https") || r.Command != "" || r.Dir != "" || len(r.Args) > 0 {
				return nil, invalid
			}
		}
	}
	return reads, nil
}

// 只上报业务契约，命令行、凭据及目标地址留在本机。
func (w *worker) contracts() data {
	contracts := data{}
	for key, r := range w.reads {
		properties := data{}
		required := []string{}
		for field, values := range r.Parameters {
			properties[field] = data{"type": "string", "enum": values}
			required = append(required, field)
		}
		slices.Sort(required)
		output := data{"result": data{}}
		outputKeys := []string{"result"}
		if strings.HasPrefix(key, "cli.") {
			output = data{"stdout": data{"type": "string"}, "exitCode": data{"type": "integer"}}
			outputKeys = []string{"stdout", "exitCode"}
		}
		contracts[key] = data{"description": r.Description, "effect": "READ_ONLY",
			"inputSchema":  data{"type": "object", "properties": properties, "required": required, "additionalProperties": false},
			"outputSchema": data{"type": "object", "properties": output, "required": outputKeys, "additionalProperties": false}}
	}
	return contracts
}

// 限制回包字节，避免超长输出阻塞设备通道。
type localOutput struct{ bytes.Buffer }

func (out *localOutput) Write(p []byte) (int, error) {
	if out.Len()+len(p) > 8192 {
		return 0, invalid
	}
	return out.Buffer.Write(p)
}

func (r localRead) execute(ctx context.Context, input data) (data, error) {
	if len(input) != len(r.Parameters) {
		return nil, invalid
	}
	for key, allowed := range r.Parameters {
		value, ok := input[key].(string)
		if !ok || !slices.Contains(allowed, value) {
			return nil, invalid
		}
	}
	if r.Command != "" {
		cmd := exec.CommandContext(ctx, r.Command, r.Args...)
		cmd.Dir = r.Dir
		cmd.WaitDelay = time.Second
		if r.Tool != "" {
			return r.callMCP(ctx, cmd, input)
		}
		var out localOutput
		cmd.Stdout = &out
		if err := cmd.Run(); err != nil {
			return nil, err
		}
		return data{"stdout": out.String(), "exitCode": 0}, nil
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, r.URL, nil)
	if err != nil {
		return nil, err
	}
	client := http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	res, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer res.Body.Close()
	body, err := io.ReadAll(io.LimitReader(res.Body, 8193))
	if err != nil || res.StatusCode < 200 || res.StatusCode >= 300 || len(body) > 8192 || !json.Valid(body) {
		return nil, invalid
	}
	return data{"result": json.RawMessage(body)}, nil
}

func (w *worker) invokeRead(ctx context.Context, r localRead, p data, send func(string, data)) {
	end, _ := p["deadline"].(string)
	deadline, err := time.Parse(time.RFC3339Nano, end)
	input, ok := p["input"].(map[string]any)
	result := data{"callId": p["callId"], "status": "FAILED", "output": data{"error": "LOCAL_READ_FAILED"}}
	if err == nil && time.Now().Before(deadline) && ok && (w.test || desktopError(ctx) == "") {
		run, cancel := context.WithDeadline(ctx, deadline)
		defer cancel()
		if output, err := r.execute(run, input); err == nil {
			result["status"] = "SUCCEEDED"
			result["output"] = output
		}
	}
	send("TOOL_RESULT", result)
}

// 在独立 stdio 会话中复核本地绑定。服务端提示不能替代用户的只读配置。
func (r localRead) callMCP(ctx context.Context, cmd *exec.Cmd, input data) (data, error) {
	client := mcp.NewClient(&mcp.Implementation{Name: "babata-desktop", Version: "1.1"}, nil)
	session, err := client.Connect(ctx, &mcp.CommandTransport{Command: cmd}, nil)
	if err != nil {
		return nil, err
	}
	defer session.Close()
	for tool, err := range session.Tools(ctx, nil) {
		if err != nil {
			return nil, err
		}
		if tool.Name != r.Tool {
			continue
		}
		if tool.Annotations == nil || !tool.Annotations.ReadOnlyHint {
			return nil, invalid
		}
		result, err := session.CallTool(ctx, &mcp.CallToolParams{Name: r.Tool, Arguments: input})
		if err != nil || result.IsError {
			return nil, invalid
		}
		value := result.StructuredContent
		if value == nil {
			if len(result.Content) != 1 {
				return nil, invalid
			}
			text, ok := result.Content[0].(*mcp.TextContent)
			if !ok {
				return nil, invalid
			}
			value = text.Text
		}
		body, err := json.Marshal(value)
		if err != nil || len(body) > 8192 {
			return nil, invalid
		}
		return data{"result": json.RawMessage(body)}, nil
	}
	return nil, invalid
}
