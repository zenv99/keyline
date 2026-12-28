package klmeta

import (
	"encoding/json"
	"strings"
	"sync"
	"testing"

	"go.mau.fi/mautrix-meta/pkg/messagix"
	"go.mau.fi/mautrix-meta/pkg/messagix/table"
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

func TestParseCookiesMessengerAndInstagram(t *testing.T) {
	fb, err := platformFor("messenger")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := parseCookies(fb, `{"c_user":"100","xs":"abc","datr":"xyz"}`); err != nil {
		t.Fatalf("messenger cookies rejected: %v", err)
	}
	if _, err := parseCookies(fb, `{"datr":"xyz"}`); err == nil {
		t.Fatal("messenger cookies without c_user/xs should fail")
	}
	ig, err := platformFor("instagram")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := parseCookies(ig, `{"sessionid":"s","csrftoken":"c","ds_user_id":"42"}`); err != nil {
		t.Fatalf("instagram cookies rejected: %v", err)
	}
	if _, err := parseCookies(fb, "not json"); err == nil {
		t.Fatal("non-JSON cookies should fail")
	}
	if _, err := platformFor("myspace"); err == nil {
		t.Fatal("unknown platform should fail")
	}
}

func TestSetProxyValidation(t *testing.T) {
	e := NewEngine(nil)
	for _, ok := range []string{"", "socks5://127.0.0.1:9050", "socks5h://localhost:9050"} {
		if err := e.SetProxy(ok); err != nil {
			t.Fatalf("proxy %q rejected: %v", ok, err)
		}
	}
	for _, bad := range []string{"ftp://127.0.0.1:21", "not a url", "socks5://"} {
		if err := e.SetProxy(bad); err == nil {
			t.Fatalf("proxy %q accepted", bad)
		}
	}
}

func TestIngestTableListsThreadsAndEmitsLiveMessagesOnce(t *testing.T) {
	l := &testListener{}
	e := NewEngine(l)
	e.client = &messagix.Client{} // marks the engine as connected for list calls; no network is used
	e.selfID = 1

	tbl := &table.LSTable{
		LSDeleteThenInsertContact: []*table.LSDeleteThenInsertContact{{Id: 2, Name: "Bob"}},
		LSDeleteThenInsertThread: []*table.LSDeleteThenInsertThread{
			{ThreadKey: 2, ThreadName: "", Snippet: "hi", LastActivityTimestampMs: 1000, ThreadType: table.ONE_TO_ONE},
			{ThreadKey: 9, ThreadName: "Group", Snippet: "yo", LastActivityTimestampMs: 2000, ThreadType: table.GROUP_THREAD},
		},
	}
	e.ingestTable(tbl, false)
	if got := l.snapshot(); len(got) != 0 {
		t.Fatalf("history load must not emit message events, got %v", got)
	}

	live := &table.LSTable{LSInsertMessage: []*table.LSInsertMessage{
		{ThreadKey: 2, SenderId: 2, TimestampMs: 1500, MessageId: "m1", Text: "hello there"},
		{ThreadKey: 2, SenderId: 1, TimestampMs: 1600, MessageId: "m2", Text: "reply"},
	}}
	e.ingestTable(live, true)
	e.ingestTable(live, true) // duplicate delivery must be ignored

	evs := l.snapshot()
	if len(evs) != 2 {
		t.Fatalf("expected 2 live message events, got %d: %v", len(evs), evs)
	}
	var first map[string]any
	if err := json.Unmarshal([]byte(evs[0]), &first); err != nil {
		t.Fatal(err)
	}
	if first["type"] != "message" || first["chat_id"] != "2" || first["sender"] != "Bob" || first["body"] != "hello there" || first["is_from_me"] != false {
		t.Fatalf("unexpected event: %v", first)
	}
	if !strings.Contains(evs[1], `"is_from_me":true`) {
		t.Fatalf("own message not marked from me: %s", evs[1])
	}

	threads, err := e.ListThreadsJson(10)
	if err != nil {
		t.Fatal(err)
	}
	var list []map[string]any
	if err := json.Unmarshal([]byte(threads), &list); err != nil {
		t.Fatal(err)
	}
	if len(list) != 2 || list[0]["id"] != "9" || list[0]["is_group"] != true {
		t.Fatalf("threads not sorted newest first: %s", threads)
	}
	if list[1]["title"] != "Bob" || list[1]["last_message"] != "reply" {
		t.Fatalf("one-to-one thread title/snippet wrong: %s", threads)
	}

	msgs, err := e.ListMessagesJson("2", 10)
	if err != nil {
		t.Fatal(err)
	}
	var ml []map[string]any
	if err := json.Unmarshal([]byte(msgs), &ml); err != nil {
		t.Fatal(err)
	}
	if len(ml) != 2 || ml[0]["id"] != "m1" || ml[1]["id"] != "m2" {
		t.Fatalf("messages not in time order or deduped: %s", msgs)
	}
	if _, err := e.ListMessagesJson("abc", 10); err == nil {
		t.Fatal("invalid thread id should fail")
	}
}

func TestNotConnectedErrors(t *testing.T) {
	e := NewEngine(nil)
	if _, err := e.ListThreadsJson(5); err == nil {
		t.Fatal("list threads before connect should fail")
	}
	if _, err := e.SendText("1", "x"); err == nil {
		t.Fatal("send before connect should fail")
	}
	if e.ExportCookiesJson() != "" {
		t.Fatal("no cookies before connect")
	}
	e.Close()
}
