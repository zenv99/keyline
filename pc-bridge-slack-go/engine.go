// Package klslack provides a gomobile-bindable on-device Slack client aligned with the
// mautrix/slack (AGPLv3) auth model (user token xoxp-/xoxc- + optional d cookie).
// Runs entirely on the phone with optional SOCKS5 (Tor) proxy support and zero KeyLine relay server.
// Supports real-time incoming messages via Slack RTM WebSocket with automatic cursor-based polling fallback.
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
	"strconv"
	"strings"
	"sync"
	"time"
)

type EventListener interface {
	OnEvent(eventJson string)
}

type Engine struct {
	mu           sync.Mutex
	token        string
	cookieD      string
	selfUserID   string
	proxyURL     string
	baseURL      string
	pollInterval time.Duration
	client       *http.Client
	dialFn       func(ctx context.Context, network, addr string) (net.Conn, error)
	listener     EventListener
	rtCancel     context.CancelFunc
	rtDone       chan struct{}
	watchedChans []string
	seenTS       map[string]string
	closed       bool
}

func NewEngine(listener EventListener) *Engine {
	d := &net.Dialer{Timeout: 15 * time.Second}
	return &Engine{
		baseURL:      "https://slack.com/api",
		pollInterval: 15 * time.Second,
		dialFn:       d.DialContext,
		client:       &http.Client{Timeout: 20 * time.Second},
		listener:     listener,
		seenTS:       make(map[string]string),
	}
}

// SetBaseURLForTest overrides the Slack API endpoint for local unit tests.
func (e *Engine) SetBaseURLForTest(base string) {
	e.mu.Lock()
	defer e.mu.Unlock()
	e.baseURL = strings.TrimRight(base, "/")
}

// SetPollIntervalForTest overrides the polling fallback interval for local unit tests.
func (e *Engine) SetPollIntervalForTest(ms int64) {
	e.mu.Lock()
	defer e.mu.Unlock()
	if ms > 0 {
		e.pollInterval = time.Duration(ms) * time.Millisecond
	}
}

func (e *Engine) SetProxy(proxyUrl string) error {
	trimmed := strings.TrimSpace(proxyUrl)
	var dialFn func(ctx context.Context, network, addr string) (net.Conn, error)
	tr := &http.Transport{}

	if trimmed == "" {
		d := &net.Dialer{Timeout: 15 * time.Second}
		dialFn = d.DialContext
		tr.DialContext = dialFn
	} else {
		u, err := url.Parse(trimmed)
		if err != nil || u.Host == "" {
			return errors.New("invalid proxy URL")
		}
		scheme := strings.ToLower(u.Scheme)
		if scheme == "socks5" || scheme == "socks5h" {
			dialFn = newSocks5Dialer(u.Host, 15*time.Second)
			tr.DialContext = dialFn
		} else if scheme == "http" || scheme == "https" {
			d := &net.Dialer{Timeout: 15 * time.Second}
			dialFn = d.DialContext
			tr.DialContext = dialFn
			tr.Proxy = http.ProxyURL(u)
		} else {
			return errors.New("unsupported proxy scheme: " + scheme)
		}
	}

	e.mu.Lock()
	e.proxyURL = trimmed
	e.dialFn = dialFn
	e.client = &http.Client{Transport: tr, Timeout: 25 * time.Second}
	e.mu.Unlock()
	return nil
}

func (e *Engine) Connect(token, cookieD string) error {
	tok := strings.TrimSpace(token)
	if !strings.HasPrefix(tok, "xoxp-") && !strings.HasPrefix(tok, "xoxc-") && !strings.HasPrefix(tok, "xoxb-") {
		return errors.New("invalid Slack token")
	}
	e.stopRealtime()

	e.mu.Lock()
	e.token = tok
	e.cookieD = strings.TrimSpace(cookieD)
	e.seenTS = make(map[string]string)
	e.mu.Unlock()

	var resp struct {
		OK     bool   `json:"ok"`
		Team   string `json:"team"`
		UserID string `json:"user_id"`
		Err    string `json:"error"`
	}
	if err := e.apiPost(context.Background(), "auth.test", nil, &resp); err != nil {
		return err
	}
	if !resp.OK {
		return errors.New("slack auth failed: " + resp.Err)
	}
	e.mu.Lock()
	e.selfUserID = resp.UserID
	e.mu.Unlock()

	e.emit(map[string]any{"type": "connected", "workspace": resp.Team})
	e.startRealtime()
	return nil
}

func (e *Engine) Disconnect() {
	e.stopRealtime()
	e.mu.Lock()
	e.token = ""
	e.cookieD = ""
	e.selfUserID = ""
	e.mu.Unlock()
}

func (e *Engine) Close() {
	e.stopRealtime()
	e.mu.Lock()
	e.closed = true
	e.token = ""
	e.cookieD = ""
	e.selfUserID = ""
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
	form := url.Values{
		"types": {"public_channel,private_channel,im,mpim"},
		"limit": {strconv.FormatInt(limit, 10)},
	}
	if err := e.apiPost(context.Background(), "conversations.list", form, &resp); err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0, len(resp.Channels))
	ids := make([]string, 0, len(resp.Channels))
	for _, ch := range resp.Channels {
		title := ch.Name
		if title == "" {
			title = ch.ID
		} else if ch.IsChannel || ch.IsGroup {
			title = "#" + title
		}
		ids = append(ids, ch.ID)
		out = append(out, map[string]any{
			"id":       ch.ID,
			"title":    title,
			"address":  ch.ID,
			"is_group": ch.IsChannel || ch.IsGroup,
		})
	}
	e.mu.Lock()
	e.watchedChans = ids
	e.mu.Unlock()
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) ListHistoryJson(channelID string, limit int64) (string, error) {
	if limit <= 0 || limit > 100 {
		limit = 50
	}
	var resp struct {
		OK       bool `json:"ok"`
		Messages []struct {
			TS   string `json:"ts"`
			User string `json:"user"`
			Text string `json:"text"`
		} `json:"messages"`
	}
	form := url.Values{
		"channel": {channelID},
		"limit":   {strconv.FormatInt(limit, 10)},
	}
	if err := e.apiPost(context.Background(), "conversations.history", form, &resp); err != nil {
		return "[]", err
	}
	e.mu.Lock()
	selfID := e.selfUserID
	e.mu.Unlock()

	out := make([]map[string]any, 0, len(resp.Messages))
	var newestTS string
	for _, m := range resp.Messages {
		if m.TS > newestTS {
			newestTS = m.TS
		}
		out = append(out, map[string]any{
			"id":           m.TS,
			"sender":       m.User,
			"body":         m.Text,
			"timestamp_ms": slackTsToMillis(m.TS),
			"is_from_me":   selfID != "" && m.User == selfID,
		})
	}
	if newestTS != "" {
		e.mu.Lock()
		if prev := e.seenTS[channelID]; newestTS > prev {
			e.seenTS[channelID] = newestTS
		}
		e.mu.Unlock()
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
	if err := e.apiPost(context.Background(), "chat.postMessage", form, &resp); err != nil {
		return "{}", err
	}
	if !resp.OK {
		return "{}", errors.New("slack send failed: " + resp.Err)
	}
	if resp.TS != "" {
		e.mu.Lock()
		if prev := e.seenTS[channelID]; resp.TS > prev {
			e.seenTS[channelID] = resp.TS
		}
		e.mu.Unlock()
	}
	b, _ := json.Marshal(map[string]any{"id": resp.TS})
	return string(b), nil
}

func (e *Engine) MarkRead(channelID, ts string) error {
	var resp struct {
		OK bool `json:"ok"`
	}
	return e.apiPost(context.Background(), "conversations.mark", url.Values{"channel": {channelID}, "ts": {ts}}, &resp)
}

func (e *Engine) apiPost(ctx context.Context, method string, form url.Values, out any) error {
	e.mu.Lock()
	tok, cookieD, base, cli := e.token, e.cookieD, e.baseURL, e.client
	e.mu.Unlock()
	if tok == "" {
		return errors.New("not connected")
	}
	if form == nil {
		form = url.Values{}
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, base+"/"+method, strings.NewReader(form.Encode()))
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

func slackTsToMillis(ts string) int64 {
	if ts == "" {
		return time.Now().UnixMilli()
	}
	f, err := strconv.ParseFloat(ts, 64)
	if err != nil || f <= 0 {
		return time.Now().UnixMilli()
	}
	return int64(f * 1000)
}
