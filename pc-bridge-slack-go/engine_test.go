package klslack

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

type testListener struct{ events []string }

func (l *testListener) OnEvent(ev string) { l.events = append(l.events, ev) }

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
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "team": "Archon"})
		case "/conversations.list":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ok": true,
				"channels": []map[string]any{{"id": "C1", "name": "general", "is_channel": true}},
			})
		case "/conversations.history":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"ok": true,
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

	if err := eng.Connect("xoxc-unit-test", "xoxd-cookie"); err != nil {
		t.Fatalf("Connect failed: %v", err)
	}
	if len(l.events) == 0 || !strings.Contains(l.events[0], "Archon") {
		t.Fatalf("expected connected event, got %v", l.events)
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
