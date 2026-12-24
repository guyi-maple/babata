//go:build !engineering

package main

import "context"

const engineeringEnabled = false

func (t acpTool) execute(ctx context.Context, _ string, text string, emit func(string)) string {
	if t.Codex || t.Approval != "" {
		return "failed"
	}
	return t.run(ctx, text, emit)
}

func (t acpTool) reconcile() (string, error) { return "", invalid }

func (t acpTool) acceptAgent(_ string) bool { return !t.Codex && t.Approval == "" }
func (acpTool) sessionMode() string         { return "" }
