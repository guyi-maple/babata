package main

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func example(t *testing.T) data {
	raw, err := os.ReadFile("../../docs/device/command.json")
	if err != nil {
		t.Fatal(err)
	}
	var f frame
	if json.Unmarshal(raw, &f) != nil || f.ProtocolVersion != 1 || f.Type != "COMMAND" {
		t.Fatal("无法读取协议样例")
	}
	f.Payload["deadline"] = time.Now().Add(time.Minute).Format(time.RFC3339Nano)
	return f.Payload
}

func TestBounds(t *testing.T) {
	if !validate(example(t)) {
		t.Fatal("拒绝有效样例")
	}
	for k, v := range (data{"commandId": "../other", "deadline": "2000-01-01T00:00:00Z", "origin": "https://elsewhere.invalid", "action": "shell", "fenceToken": float64(0), "capability": "other"}) {
		p := example(t)
		p[k] = v
		if validate(p) {
			t.Fatal("未拒绝", k)
		}
	}
}

func TestReplay(t *testing.T) {
	dir := t.TempDir()
	w := worker{test: true}
	p := example(t)
	path := filepath.Join(dir, "102.json")
	if err := journal(path, data{"key": "102", "fence": 1, "result": data{"status": "SUCCEEDED"}}); err != nil {
		t.Fatal(err)
	}
	p["fenceToken"] = float64(2)
	var events []string
	emit := func(kind string, v data) {
		if v["fenceToken"] != float64(2) {
			t.Fatal("错误的租约")
		}
		events = append(events, kind)
	}
	if err := w.execute(context.Background(), dir, p, emit); err != nil {
		t.Fatal(err)
	}
	if len(events) != 2 || events[0] != "COMMAND_ACK" || events[1] != "COMMAND_RESULT" {
		t.Fatal(events)
	}
	if w.execute(context.Background(), dir, example(t), emit) == nil {
		t.Fatal("旧代次被接受")
	}
	if err := os.WriteFile(path, []byte("{}"), 0600); err != nil {
		t.Fatal(err)
	}
	if w.execute(context.Background(), dir, p, emit) == nil {
		t.Fatal("损坏日志被执行")
	}
}

func TestCrashAfterAck(t *testing.T) {
	p := example(t)
	p["action"] = "send"
	dir := t.TempDir()
	script := filepath.Join(dir, "fake.mjs")
	if err := os.WriteFile(script, []byte(`let raw="";for await(const chunk of process.stdin)raw+=chunk;
 if(JSON.parse(raw).action!=="receipt")process.exit(1);
 console.log(JSON.stringify({type:"RESULT",status:"SUCCEEDED",receipt:"mock-102"}))`), 0600); err != nil {
		t.Fatal(err)
	}
	if err := journal(filepath.Join(dir, "102.json"), data{"key": "102", "fence": 1}); err != nil {
		t.Fatal(err)
	}
	w := worker{test: true, script: script}
	var ack bool
	err := w.execute(context.Background(), dir, p, func(kind string, v data) {
		if kind == "COMMAND_ACK" {
			ack = true
		}
		if kind == "COMMAND_RESULT" && (!ack || v["receipt"] != "mock-102") {
			t.Fatal("未按原键对账")
		}
	})
	if err != nil {
		t.Fatal(err)
	}
}
