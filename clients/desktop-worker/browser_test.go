package main

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"regexp"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestBrowserTools(t *testing.T) {
	if os.Getenv("BABATA_BROWSER_TEST") != "1" {
		t.Skip("需要 Playwright Chromium")
	}
	site := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Write([]byte(`<input aria-label="Query"><button onclick="this.innerText=document.querySelector('input').value">Show</button>
        <textarea role="combobox" aria-label="搜索" aria-expanded="false"></textarea>
        <input type="search" aria-label="站内搜索"><input hidden aria-label="站内搜索">
        <input aria-label="重复"><input type="search" aria-label="重复">
        <select aria-label="搜索"><option>上海</option></select>
        <div id="next"><span>换一换</span></div><span hidden>换一换</span>
        <p id="rank">第一组</p>
        <script>
          let n = 0
          document.querySelector('#next').addEventListener('click', () => {
            document.querySelector('#rank').textContent = '点击次数' + (++n)
          })
        </script>
        <span>同名</span><span>同名</span>
        <a href="#board">完整榜单</a>
        <a title="百度热搜" href="#hot"><svg width="22" height="22"></svg></a>`))
	}))
	defer site.Close()
	board := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Write([]byte("board"))
	}))
	defer board.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	w := worker{test: os.Getenv("BABATA_CHECK_DESKTOP") != "1", headless: true, sites: []string{site.URL, board.URL}, script: "../../web-studio/browser-tools.mjs"}
	browser, err := w.openBrowser(ctx)
	if err != nil {
		t.Fatal(err)
	}
	defer browser.close()
	call := func(scope string, input data, status string) data {
		id := uuid()
		var output data
		if !w.invokeBrowser(ctx, browser, data{"callId": id, "deadline": time.Now().Add(10 * time.Second).UTC().Format(time.RFC3339), "capability": "browser." + scope + "@1", "input": input}, func(kind string, p data) {
			if kind != "TOOL_RESULT" || p["callId"] != id || p["status"] != status {
				t.Fatalf("%s %v", scope, p)
			}
			output = p["output"].(data)
		}) {
			t.Fatal(scope)
		}
		return output
	}
	call("navigate", data{"url": site.URL}, "SUCCEEDED")
	const query = "guyi-maple babata"
	for _, name := range []string{"搜索", "站内搜索"} {
		if got := call("input", data{"name": name, "text": query}, "SUCCEEDED")["url"]; got != site.URL+"/" {
			t.Fatalf("输入后页面发生跳转: %v", got)
		}
	}
	if tree := call("tree", data{}, "SUCCEEDED")["tree"].(string); strings.Count(tree, query) != 2 {
		t.Fatalf("搜索框未正确填写: %s", tree)
	}
	if got := call("input", data{"name": "重复", "text": query}, "FAILED")["error"]; got != "INPUT_TARGET_AMBIGUOUS" {
		t.Fatal(got)
	}
	call("input", data{"name": "Query", "text": "Outcome"}, "SUCCEEDED")
	call("click", data{"name": "Show"}, "SUCCEEDED")
	if !strings.Contains(call("tree", data{}, "SUCCEEDED")["tree"].(string), "Outcome") {
		t.Fatal("missing result")
	}
	call("click", data{"name": "换一换"}, "SUCCEEDED")
	if tree := call("tree", data{}, "SUCCEEDED")["tree"].(string); !strings.Contains(tree, "点击次数1") || !strings.Contains(tree, "Outcome") {
		t.Fatalf("应通过单次点击更新榜单并保留页面状态: %s", tree)
	}
	if got := call("click", data{"name": "同名"}, "FAILED")["error"]; got != "CLICK_TARGET_AMBIGUOUS" {
		t.Fatal(got)
	}
	for label, fragment := range map[string]string{"完整榜单": "#board", "百度热搜": "#hot"} {
		if got := call("click", data{"name": label}, "SUCCEEDED")["url"]; got != site.URL+"/"+fragment {
			t.Fatal(got)
		}
	}
	call("navigate", data{"url": board.URL}, "SUCCEEDED")
	if got := call("navigate", data{"url": "https://other.invalid"}, "FAILED")["error"]; got != "ORIGIN_NOT_ALLOWED" {
		t.Fatal(got)
	}
}

func TestSessionError(t *testing.T) {
	const ready = "User=1000\nType=x11\nRemote=no\nActive=yes\nLockedHint=no\n"
	for _, tc := range []struct{ from, to, want string }{
		{"x11", "x11", ""},
		{"x11", "wayland", ""},
		{"LockedHint=no", "LockedHint=yes", "DESKTOP_LOCKED"},
		{"Active=yes", "Active=no", "DESKTOP_INACTIVE"},
		{"LockedHint=no", "", "DESKTOP_SESSION_UNAVAILABLE"},
		{"Remote=no", "Remote=yes", "DESKTOP_SESSION_UNAVAILABLE"},
		{"1000", "1001", "DESKTOP_SESSION_UNAVAILABLE"},
		{"x11", "tty", "DESKTOP_SESSION_UNAVAILABLE"},
	} {
		if got := sessionError(strings.Replace(ready, tc.from, tc.to, 1), 1000); got != tc.want {
			t.Errorf("%s -> %s: got %q, want %q", tc.from, tc.to, got, tc.want)
		}
	}
}

func TestExpiredCallDoesNotReachBrowser(t *testing.T) {
	a := &adapter{seen: map[string]bool{}}
	w := worker{test: true}
	p := data{"callId": uuid(), "capability": "browser.tree@1", "deadline": time.Now().Add(-time.Second).Format(time.RFC3339Nano)}
	var reason any
	w.invokeBrowser(context.Background(), a, p, func(_ string, result data) { reason = result["output"].(data)["error"] })
	if reason != "DEADLINE_EXCEEDED" {
		t.Fatal(reason)
	}
}

func TestSiteModes(t *testing.T) {
	var w worker
	if w.addSite("https://one.example") != nil || w.addSite("https://two.example") != nil || w.addSite(`re:https://[a-z]{1,5}\.example`) != nil || !w.locked || len(w.sites) != 3 {
		t.Fatal(w.sites)
	}
	if got := w.applySites(context.Background(), nil, data{"allowedSites": []string{}}); got != "REJECTED" {
		t.Fatal(got)
	}
	for _, bad := range []string{"", "re:[", "https://user@example.org", "https://example.org/page", "file:///etc", "https://example.org,", "https://one.example,https://two.example"} {
		if w.addSite(bad) == nil {
			t.Fatal(bad)
		}
	}
}

func TestSiteSync(t *testing.T) {
	if os.Getenv("BABATA_BROWSER_TEST") != "1" {
		t.Skip("需要 Playwright Chromium")
	}
	t.Setenv("XDG_CONFIG_HOME", t.TempDir())
	var hits atomic.Int32
	other := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { hits.Add(1); w.Write([]byte("other")) }))
	defer other.Close()
	site := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/redirect" {
			http.Redirect(w, r, other.URL, 302)
			return
		}
		w.Write([]byte("ok"))
	}))
	defer site.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	w := worker{test: true, script: "../../web-studio/browser-tools.mjs", creds: credentials{DeviceID: "42"}}
	if w.loadSites() != nil || w.sites == nil || len(w.sites) != 0 {
		t.Fatal(w.sites)
	}
	a, err := w.openBrowser(ctx)
	if err != nil {
		t.Fatal(err)
	}
	defer a.close()
	navigate := func(url string, want string) {
		t.Helper()
		p := data{"callId": uuid(), "deadline": time.Now().Add(10 * time.Second).Format(time.RFC3339Nano), "capability": "browser.navigate@1", "input": data{"url": url}}
		if !w.invokeBrowser(ctx, a, p, func(_ string, result data) {
			if result["status"] != want {
				t.Fatal(url, result)
			}
		}) {
			t.Fatal("browser failed")
		}
	}
	navigate(site.URL, "SUCCEEDED")
	navigate(other.URL, "SUCCEEDED")
	rule := "re:" + regexp.QuoteMeta(site.URL)
	if w.applySites(ctx, a, data{"allowedSites": []string{rule}}) != "APPLIED" {
		t.Fatal("apply")
	}
	copy := w
	copy.sites = nil
	if copy.loadSites() != nil || len(copy.sites) != 1 || copy.sites[0] != rule {
		t.Fatal(copy.sites)
	}
	if w.applySites(ctx, a, data{"allowedSites": []string{"re:["}}) != "REJECTED" {
		t.Fatal("invalid accepted")
	}
	navigate(site.URL, "SUCCEEDED")
	before := hits.Load()
	navigate(other.URL, "FAILED")
	navigate(site.URL+"/redirect", "FAILED")
	if hits.Load() != before {
		t.Fatal("redirect reached blocked site")
	}
	if w.applySites(ctx, a, data{"allowedSites": []string{}}) != "APPLIED" {
		t.Fatal("clear")
	}
	navigate(other.URL, "SUCCEEDED")
}

func TestBrowserContracts(t *testing.T) {
	contracts := data{}
	declareBrowser(contracts)
	for _, scope := range browserScopes {
		op := contracts[scope].(data)
		if (op["effect"] == "READ_ONLY") != (scope == "browser.tree@1") || op["description"] == "" {
			t.Fatal(scope)
		}
	}
}
