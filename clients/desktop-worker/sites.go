package main

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
)

// 可重复指定 -site。逗号仅用于兼容旧版普通站点列表，正则中的量词保留原样。
func (w *worker) addSite(value string) error {
	rules := []string{value}
	if !strings.HasPrefix(value, "re:") && !strings.HasPrefix(value, "^") {
		rules = strings.Split(value, ",")
	}
	next := append(slices.Clone(w.sites), rules...)
	if !validSites(next) {
		return fmt.Errorf("无效站点源或正则，请使用 https://example.org 或 re:表达式")
	}
	w.sites, w.locked = next, true
	return nil
}

func validSites(sites []string) bool {
	if sites == nil || len(sites) > 32 {
		return false
	}
	for i, rule := range sites {
		if rule == "" || len(rule) > 256 || strings.TrimSpace(rule) != rule || strings.ContainsAny(rule, "\r\n\x00") || slices.Contains(sites[:i], rule) {
			return false
		}
		if strings.HasPrefix(rule, "re:") || strings.HasPrefix(rule, "^") {
			expr := strings.TrimPrefix(rule, "re:")
			if strings.TrimSpace(expr) == "" {
				return false
			}
			if _, err := regexp.Compile(expr); err != nil {
				return false
			}
			continue
		}
		u, err := url.Parse(rule)
		if err != nil || u.Hostname() == "" || u.User != nil || (u.Scheme != "https" && u.Scheme != "http") || strings.TrimSuffix(rule, "/") != u.Scheme+"://"+u.Host {
			return false
		}
	}
	return true
}

// 只在配对或凭据轮换确定设备编号后访问配置。读取失败不能回退到开放模式。
func (w *worker) sitePath() (string, error) {
	root, err := os.UserConfigDir()
	if err != nil || !digits.MatchString(w.creds.DeviceID) {
		return "", invalid
	}
	return filepath.Join(root, "babata", fmt.Sprintf("%x-%s.json", sha256.Sum256([]byte(w.server)), w.creds.DeviceID)), nil
}

func (w *worker) loadSites() error {
	if w.locked {
		return nil
	}
	path, err := w.sitePath()
	if err != nil {
		return err
	}
	raw, err := os.ReadFile(path)
	if os.IsNotExist(err) {
		w.sites = []string{}
		return nil
	}
	if err != nil {
		return err
	}
	var rules []string
	if json.Unmarshal(raw, &rules) != nil || !validSites(rules) {
		return invalid
	}
	w.sites = rules
	return nil
}

func (w *worker) saveSites(rules []string) error {
	path, err := w.sitePath()
	if err != nil {
		return err
	}
	if err = os.MkdirAll(filepath.Dir(path), 0700); err != nil {
		return err
	}
	f, err := os.CreateTemp(filepath.Dir(path), ".sites-*")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	err = json.NewEncoder(f).Encode(rules)
	if closeErr := f.Close(); err != nil {
		return err
	} else if closeErr != nil {
		return closeErr
	}
	return os.Rename(f.Name(), path)
}

// 先启动新浏览器验证规则，保存成功后才切换。强安全模式不接受任何远端变更。
func (w *worker) applySites(ctx context.Context, browser *adapter, p data) string {
	if w.locked {
		return "REJECTED"
	}
	raw, err := json.Marshal(p["allowedSites"])
	var rules []string
	if err != nil || json.Unmarshal(raw, &rules) != nil || !validSites(rules) {
		return "REJECTED"
	}
	if slices.Equal(rules, w.sites) {
		return "APPLIED"
	}
	next := *w
	next.sites = rules
	fresh, err := next.openBrowser(ctx)
	if err != nil {
		return "REJECTED"
	}
	if err = w.saveSites(rules); err != nil {
		fresh.close()
		return "REJECTED"
	}
	browser.close()
	fresh.seen = browser.seen
	*browser = *fresh
	w.sites = rules
	return "APPLIED"
}
