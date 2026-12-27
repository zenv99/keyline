package klslack

import (
	"bufio"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

type testListener struct {
	mu     sync.Mutex
	events []string
}

func (l *testListener) OnEvent(ev string) {
	l.mu.Lock()
	l.events = append(l.events, ev)
	l.mu.Unlock()
}

func (l *testListener) snapshot() []string {
	l.mu.Lock()
	defer l.mu.Unlock()
	return append([]string(nil), l.events...)
}

func TestSlackEngineConnectListAndSend(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer xoxc-unit-test" {
			t.Fatalf("missing bearer token")
		}
		if r.Header.Get("Cookie") != "d=xoxd-cookie" {
			t.Fatalf("missing d cookie")
		}
		switch r.URL.Path {
		case "/auth.test":
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "team": "Archon", "user_id": "U_ME"})
		case "/rtm.connect":
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": false, "error": "not_allowed_token_type"})
		case "/conversations.list":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ok":       true,
				"channels": []map[string]any{{"id": "C1", "name": "general", "is_channel": true}},
			})
		case "/conversations.history":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ok":       true,
				"messages": []map[string]any{{"ts": "1700.1", "user": "U1", "text": "hello"}},
			})
		case "/chat.postMessage":
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "ts": "1700.2"})
		default:
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true})
		}
	}))
	defer srv.Close()

	l := &testListener{}
	eng := NewEngine(l)
	eng.SetBaseURLForTest(srv.URL)
	eng.SetPollIntervalForTest(60000)

	if err := eng.Connect("xoxc-unit-test", "xoxd-cookie"); err != nil {
		t.Fatalf("Connect failed: %v", err)
	}
	evs := l.snapshot()
	if len(evs) == 0 || !strings.Contains(evs[0], "Archon") {
		t.Fatalf("expected connected event, got %v", evs)
	}
	chJSON, err := eng.ListChannelsJson(20)
	if err != nil || !strings.Contains(chJSON, "#general") {
		t.Fatalf("unexpected channels: %s err=%v", chJSON, err)
	}
	histJSON, err := eng.ListHistoryJson("C1", 20)
	if err != nil || !strings.Contains(histJSON, "hello") {
		t.Fatalf("unexpected history: %s err=%v", histJSON, err)
	}
	sentJSON, err := eng.SendText("C1", "hi")
	if err != nil || !strings.Contains(sentJSON, "1700.2") {
		t.Fatalf("unexpected send: %s err=%v", sentJSON, err)
	}
	eng.Close()
}

func TestSlackRealtimeRtmWebSocket(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln.Close()

	go func() {
		conn, err := ln.Accept()
		if err != nil {
			return
		}
		defer conn.Close()
		br := bufio.NewReader(conn)
		req, err := http.ReadRequest(br)
		if err != nil {
			return
		}
		accept := wsAcceptKey(req.Header.Get("Sec-WebSocket-Key"))
		_, _ = conn.Write([]byte(
			"HTTP/1.1 101 Switching Protocols\r\n" +
				"Upgrade: websocket\r\n" +
				"Connection: Upgrade\r\n" +
				"Sec-WebSocket-Accept: " + accept + "\r\n\r\n",
		))
		payload := []byte(`{"type":"message","channel":"C9","user":"U_BOB","text":"realtime ping","ts":"1700000100.000500"}`)
		frame := append([]byte{0x81, byte(len(payload))}, payload...)
		_, _ = conn.Write(frame)
		time.Sleep(200 * time.Millisecond)
	}()

	wsURL := "ws://" + ln.Addr().String() + "/rtm"
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/auth.test":
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "team": "Archon", "user_id": "U_ME"})
		case "/rtm.connect":
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "url": wsURL})
		default:
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true})
		}
	}))
	defer srv.Close()

	l := &testListener{}
	eng := NewEngine(l)
	eng.SetBaseURLForTest(srv.URL)
	if err := eng.Connect("xoxc-unit-test", "xoxd-cookie"); err != nil {
		t.Fatalf("Connect failed: %v", err)
	}
	defer eng.Close()

	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		for _, ev := range l.snapshot() {
			if strings.Contains(ev, "realtime ping") && strings.Contains(ev, "C9") {
				return
			}
		}
		time.Sleep(20 * time.Millisecond)
	}
	t.Fatalf("expected realtime websocket message event, got %v", l.snapshot())
}

func TestSlackRealtimePollingFallbackAndDedup(t *testing.T) {
	var mu sync.Mutex
	pollCount := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/auth.test":
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "team": "Archon", "user_id": "U_ME"})
		case "/rtm.connect":
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": false, "error": "not_allowed_token_type"})
		case "/conversations.list":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ok":       true,
				"channels": []map[string]any{{"id": "C2", "name": "ops", "is_channel": true}},
			})
		case "/conversations.history":
			mu.Lock()
			pollCount++
			mu.Unlock()
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ok": true,
				"messages": []map[string]any{
					{"ts": "1700000200.000100", "user": "U_ALICE", "text": "polled msg"},
				},
			})
		default:
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true})
		}
	}))
	defer srv.Close()

	l := &testListener{}
	eng := NewEngine(l)
	eng.SetBaseURLForTest(srv.URL)
	eng.SetPollIntervalForTest(40)
	if err := eng.Connect("xoxp-unit-test", ""); err != nil {
		t.Fatalf("Connect failed: %v", err)
	}
	defer eng.Close()

	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		mu.Lock()
		pc := pollCount
		mu.Unlock()
		if pc >= 2 {
			break
		}
		time.Sleep(25 * time.Millisecond)
	}

	msgEvents := 0
	for _, ev := range l.snapshot() {
		if strings.Contains(ev, "polled msg") {
			msgEvents++
		}
	}
	if msgEvents != 1 {
		t.Fatalf("expected exactly 1 deduplicated polled message, got %d (%v)", msgEvents, l.snapshot())
	}
}

func TestSlackSetProxyValidation(t *testing.T) {
	eng := NewEngine(nil)
	if err := eng.SetProxy("socks5://127.0.0.1:9050"); err != nil {
		t.Fatalf("expected valid socks5 proxy, got %v", err)
	}
	if err := eng.SetProxy("ftp://127.0.0.1:21"); err == nil {
		t.Fatalf("expected error for unsupported proxy scheme")
	}
	if err := eng.SetProxy(""); err != nil {
		t.Fatalf("expected clearing proxy to succeed, got %v", err)
	}
}
