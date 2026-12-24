//go:build engineering

package main

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

// 由本机用户签发，一次只允许替换工作区根目录下的一个已有文件。
// Test 是本机可信的验收程序和固定参数，候选正文仅经 stdin 传入。
type permit struct {
	File, SHA256, Request string
	Test                  []string
	Expires               time.Time
}
type changeReceipt struct {
	Key, Before, After, Report string
}

var safeFile = regexp.MustCompile(`^[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,127}$`)

func digest(b []byte) string { return fmt.Sprintf("%x", sha256.Sum256(b)) }

func regular(path string, limit int64) ([]byte, error) {
	info, err := os.Lstat(path)
	if err != nil || !info.Mode().IsRegular() || info.Size() > limit {
		return nil, invalid
	}
	return os.ReadFile(path)
}

func (t acpTool) execute(ctx context.Context, key, text string, emit func(string)) string {
	if !t.Codex {
		return t.run(ctx, text, emit)
	}
	// 不把实际工作区交给模型，也不向模型提供测试命令或权限文件。
	root := t.Cwd
	dir, err := os.MkdirTemp("", "babata-acp-")
	if err != nil {
		return "failed"
	}
	defer os.RemoveAll(dir)
	t.Cwd = dir
	raw, err := regular(t.Approval, 16384)
	var grant permit
	if err != nil || !regexp.MustCompile(`^step:[1-9][0-9]*$`).MatchString(key) {
		emit("仅分析，未授权修改或测试。\n")
		return t.run(ctx, "不要使用工具，仅给出分析方案，不得声称已执行。\n"+text, emit)
	}
	if json.Unmarshal(raw, &grant) != nil || text != grant.Request || !safeFile.MatchString(grant.File) ||
		len(grant.Test) == 0 || !filepath.IsAbs(grant.Test[0]) || !time.Now().Before(grant.Expires) {
		return "failed"
	}
	real, err := filepath.EvalSymlinks(root)
	if err != nil || real != root {
		return "failed"
	}
	path := filepath.Join(root, grant.File)
	before, err := regular(path, 8000)
	if err != nil {
		return "failed"
	}
	journal := t.Approval + ".receipt"
	// 断线后按业务键和实际文件摘要核对。未完成的记录永不自动补写。
	if saved, err := regular(journal, 64000); err == nil {
		var r changeReceipt
		if json.Unmarshal(saved, &r) != nil || r.Key != key || r.Before != grant.SHA256 {
			return "failed"
		}
		if digest(before) == r.After {
			emit("已核对原回执\n" + r.Report)
			return "completed"
		}
		emit("结果未知，请在原设备核对，未重试。")
		return "failed"
	}
	if digest(before) != grant.SHA256 {
		return "failed"
	}
	var answer strings.Builder
	prompt := "Do not use tools. Return ONLY valid JSON with one string field content containing the full replacement file. No Markdown.\n" + text + "\nFile: " + grant.File + "\n" + string(before)
	result := t.run(ctx, prompt, func(s string) { answer.WriteString(s) })
	if result != "completed" {
		return result
	}
	var candidate struct{ Content string }
	decoder := json.NewDecoder(strings.NewReader(answer.String()))
	decoder.DisallowUnknownFields()
	if decoder.Decode(&candidate) != nil || len(candidate.Content) == 0 || len(candidate.Content) > 8000 || strings.ContainsRune(candidate.Content, 0) {
		return "failed"
	}
	after := []byte(candidate.Content)
	if bytes.Equal(before, after) {
		return "failed"
	}
	// 只执行本机预设、能够安全校验不可信输入的命令，不拼接或运行模型提供的命令。
	test := exec.CommandContext(ctx, grant.Test[0], grant.Test[1:]...)
	test.Dir = dir
	test.Stdin = bytes.NewReader(after)
	test.Env = []string{"PATH=/usr/bin:/bin", "LANG=C.UTF-8"}
	output, err := test.CombinedOutput()
	if len(output) > 2048 {
		output = output[:2048]
	}
	if err != nil {
		emit("测试失败，未写入\n" + string(output))
		return "failed"
	}
	tmp, err := os.CreateTemp(root, ".babata-")
	if err != nil {
		return "failed"
	}
	defer os.Remove(tmp.Name())
	info, err := os.Stat(path)
	if err != nil {
		tmp.Close()
		return "failed"
	}
	_, err = tmp.Write(after)
	chmodErr := tmp.Chmod(info.Mode().Perm())
	syncErr := tmp.Sync()
	if tmp.Close() != nil || err != nil || chmodErr != nil || syncErr != nil {
		return "failed"
	}
	diff := exec.CommandContext(ctx, "/usr/bin/diff", "-u", "--label", "a/"+grant.File, "--label", "b/"+grant.File, path, tmp.Name())
	patch, err := diff.Output()
	if err == nil || diff.ProcessState == nil || diff.ProcessState.ExitCode() != 1 {
		return "failed"
	}
	report := fmt.Sprintf("测试通过 %s (exit 0)\n%s\n%s", filepath.Base(grant.Test[0]), output, patch)
	receipt := changeReceipt{key, grant.SHA256, digest(after), report}
	f, err := os.OpenFile(journal, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		return "failed"
	}
	writeErr := json.NewEncoder(f).Encode(receipt)
	syncErr = f.Sync()
	if f.Close() != nil || writeErr != nil || syncErr != nil {
		return "failed"
	}
	// 原子替换前再验证授权和原文件，任何不确定情况保留凭证供人工对账。
	current, e1 := regular(t.Approval, 16384)
	original, e2 := regular(path, 8000)
	if e1 != nil || e2 != nil || !bytes.Equal(current, raw) || !bytes.Equal(before, original) ||
		ctx.Err() != nil || !time.Now().Before(grant.Expires) || os.Rename(tmp.Name(), path) != nil {
		return "failed"
	}
	emit(report)
	return "completed"
}

// 断线后可在原设备离线核对。对账路径不启动 ACP、不测试也不写入。
func (t acpTool) reconcile() (string, error) {
	var grant permit
	var receipt changeReceipt
	raw, err := regular(t.Approval, 16384)
	if !t.Codex || err != nil || json.Unmarshal(raw, &grant) != nil || !safeFile.MatchString(grant.File) {
		return "", invalid
	}
	saved, err := regular(t.Approval+".receipt", 64000)
	if err != nil || json.Unmarshal(saved, &receipt) != nil || receipt.Before != grant.SHA256 || receipt.Key == "" {
		return "", invalid
	}
	root, err := filepath.EvalSymlinks(t.Cwd)
	if err != nil || root != t.Cwd {
		return "", invalid
	}
	content, err := regular(filepath.Join(root, grant.File), 8000)
	if err != nil || digest(content) != receipt.After {
		return "", invalid
	}
	return receipt.Key + " 已核对原回执\n" + receipt.Report, nil
}

const engineeringEnabled = true

func (t acpTool) acceptAgent(name string) bool {
	return !t.Codex || name == "@agentclientprotocol/codex-acp"
}

func (t acpTool) sessionMode() string {
	if t.Codex {
		return "read-only"
	}
	return ""
}
