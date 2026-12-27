// Package klslack provides a gomobile-bindable on-device Slack client aligned with the
// mautrix/slack (AGPLv3) auth model (user token xoxp-/xoxc- + optional d cookie).
// Runs entirely on the phone with optional SOCKS5 (Tor) proxy support and zero KeyLine relay server.
// Never logs tokens, cookies, or message bodies.
package klslack

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

type EventListener interface {
	OnEvent(eventJson string)
}

type Engine struct {
	mu       sync.Mutex
	token    string
	cookieD  string
	proxyURL string
	baseURL  string
	client   *http.Client
	listener EventListener
	closed   bool
}

func NewEngine(listener EventListener) *Engine {
	return &Engine{
		baseURL:  "https://slack.com/api",
		client:   &http.Client{Timeout: 20 * time.Second},
		listener: listener,
	}
}

// SetBaseURLForTest overrides the Slack API endpoint for local unit tests.
func (e *Engine) SetBaseURLForTest(base string) {
	e.mu.Lock()
	defer e.mu.Unlock()
	e.baseURL = strings.TrimRight(base, "/")
}

func (e *Engine) SetProxy(proxyUrl string) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	e.proxyURL = strings.TrimSpace(proxyUrl)
	tr := &http.Transport{
		DialContext: (&net.Dialer{Timeout: 15 * time.Second}).DialContext,
	}
	if e.proxyURL != "" {
		u, err := url.Parse(e.proxyURL)
		if err != nil {
			return err
		}
		tr.Proxy = http.ProxyURL(u)
	}
	e.client = &http.Client{Transport: tr, Timeout: 25 * time.Second}
	return nil
}

func (e *Engine) Connect(token, cookieD string) error {
	tok := strings.TrimSpace(token)
	if !strings.HasPrefix(tok, "xoxp-") && !strings.HasPrefix(tok, "xoxc-") && !strings.HasPrefix(tok, "xoxb-") {
		return errors.New("invalid Slack token")
	}
	e.mu.Lock()
	e.token = tok
	e.cookieD = strings.TrimSpace(cookieD)
	e.mu.Unlock()

	var resp struct {
		OK   bool   `json:"ok"`
		Team string `json:"team"`
		Err  string `json:"error"`
	}
	if err := e.apiPost("auth.test", nil, &resp); err != nil {
		return err
	}
	if !resp.OK {
		return errors.New("slack auth failed: " + resp.Err)
	}
	e.emit(map[string]any{"type": "connected", "workspace": resp.Team})
	return nil
}

func (e *Engine) Disconnect() {
	e.mu.Lock()
	e.token = ""
	e.cookieD = ""
	e.mu.Unlock()
}

func (e *Engine) Close() {
	e.mu.Lock()
	e.closed = true
	e.token = ""
	e.cookieD = ""
	e.mu.Unlock()
}

func (e *Engine) ListChannelsJson(limit int64) (string, error) {
	if limit <= 0 || limit > 200 {
		limit = 50
	}
	var resp struct {
		OK       bool `json:"ok"`
		Channels []struct {
			ID        string `json:"id"`
			Name      string `json:"name"`
			IsChannel bool   `json:"is_channel"`
			IsGroup   bool   `json:"is_group"`
		} `json:"channels"`
	}
	form := url.Values{"types": {"public_channel,private_channel,im,mpim"}}
	if err := e.apiPost("conversations.list", form, &resp); err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0, len(resp.Channels))
	for _, ch := range resp.Channels {
		title := ch.Name
		if title == "" {
			title = ch.ID
		} else if ch.IsChannel || ch.IsGroup {
			title = "#" + title
		}
		out = append(out, map[string]any{
			"id":       ch.ID,
			"title":    title,
			"address":  ch.ID,
			"is_group": ch.IsChannel || ch.IsGroup,
		})
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) ListHistoryJson(channelID string, limit int64) (string, error) {
	var resp struct {
		OK       bool `json:"ok"`
		Messages []struct {
			TS   string `json:"ts"`
			User string `json:"user"`
			Text string `json:"text"`
		} `json:"messages"`
	}
	form := url.Values{"channel": {channelID}}
	if err := e.apiPost("conversations.history", form, &resp); err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0, len(resp.Messages))
	for _, m := range resp.Messages {
		out = append(out, map[string]any{
			"id":     m.TS,
			"sender": m.User,
			"body":   m.Text,
		})
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) SendText(channelID, text string) (string, error) {
	var resp struct {
		OK  bool   `json:"ok"`
		TS  string `json:"ts"`
		Err string `json:"error"`
	}
	form := url.Values{"channel": {channelID}, "text": {text}}
	if err := e.apiPost("chat.postMessage", form, &resp); err != nil {
		return "{}", err
	}
	if !resp.OK {
		return "{}", errors.New("slack send failed: " + resp.Err)
	}
	b, _ := json.Marshal(map[string]any{"id": resp.TS})
	return string(b), nil
}

func (e *Engine) MarkRead(channelID, ts string) error {
	var resp struct {
		OK bool `json:"ok"`
	}
	return e.apiPost("conversations.mark", url.Values{"channel": {channelID}, "ts": {ts}}, &resp)
}

func (e *Engine) apiPost(method string, form url.Values, out any) error {
	e.mu.Lock()
	tok, cookieD, base, cli := e.token, e.cookieD, e.baseURL, e.client
	e.mu.Unlock()
	if tok == "" {
		return errors.New("not connected")
	}
	if form == nil {
		form = url.Values{}
	}
	req, err := http.NewRequestWithContext(context.Background(), http.MethodPost, base+"/"+method, strings.NewReader(form.Encode()))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Authorization", "Bearer "+tok)
	if cookieD != "" {
		req.Header.Set("Cookie", "d="+cookieD)
	}
	res, err := cli.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	body, err := io.ReadAll(io.LimitReader(res.Body, 4<<20))
	if err != nil {
		return err
	}
	return json.Unmarshal(body, out)
}

func (e *Engine) emit(m map[string]any) {
	if e.listener == nil {
		return
	}
	b, err := json.Marshal(m)
	if err == nil {
		e.listener.OnEvent(string(b))
	}
}
