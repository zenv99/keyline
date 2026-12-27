package klgmessages

import (
	"encoding/json"
	"sync"
	"testing"

	"go.mau.fi/mautrix-gmessages/pkg/libgm"
	"go.mau.fi/mautrix-gmessages/pkg/libgm/events"
	"go.mau.fi/mautrix-gmessages/pkg/libgm/gmproto"
)

type testListener struct {
	mu     sync.Mutex
	events []map[string]any
}

func (l *testListener) OnEvent(ev string) {
	var m map[string]any
	_ = json.Unmarshal([]byte(ev), &m)
	l.mu.Lock()
	l.events = append(l.events, m)
	l.mu.Unlock()
}

func (l *testListener) snapshot() []map[string]any {
	l.mu.Lock()
	defer l.mu.Unlock()
	return append([]map[string]any(nil), l.events...)
}

func TestSetProxyValidation(t *testing.T) {
	e := NewEngine(nil)
	for _, ok := range []string{"", "socks5://127.0.0.1:9050", "socks5h://localhost:9050"} {
		if err := e.SetProxy(ok); err != nil {
			t.Fatalf("proxy %q rejected: %v", ok, err)
		}
	}
	for _, bad := range []string{"ftp://127.0.0.1:21", "socks5://", "::::"} {
		if err := e.SetProxy(bad); err == nil {
			t.Fatalf("proxy %q accepted", bad)
		}
	}
}

func TestConnectRejectsMissingOrBadSession(t *testing.T) {
	e := NewEngine(nil)
	if err := e.Connect(""); err == nil {
		t.Fatal("empty session should fail")
	}
	if err := e.Connect("{not json"); err == nil {
		t.Fatal("bad session JSON should fail")
	}
	if e.ExportSessionJson() != "" {
		t.Fatal("no session before pairing")
	}
}

func TestTimestampsAreMicroseconds(t *testing.T) {
	if got := toMillis(1_700_000_000_123_000); got != 1_700_000_000_123 {
		t.Fatalf("microseconds not converted: %d", got)
	}
	if got := toMillis(1_700_000_000_123); got != 1_700_000_000_123 {
		t.Fatalf("milliseconds changed: %d", got)
	}
}

func TestConversationAndMessageJSONContract(t *testing.T) {
	c := &gmproto.Conversation{
		ConversationID:       "c1",
		LastMessageTimestamp: 1_700_000_000_000_000,
		Unread:               true,
		LatestMessage:        &gmproto.LatestMessage{DisplayContent: "see you"},
		Participants: []*gmproto.Participant{
			{IsMe: true, FullName: "Me"},
			{FullName: "Ann", FormattedNumber: "+15550100"},
		},
	}
	j := conversationJSON(c)
	if j["id"] != "c1" || j["title"] != "Ann" || j["address"] != "+15550100" || j["last_message"] != "see you" ||
		j["last_message_ms"] != int64(1_700_000_000_000) || j["unread_count"] != 1 || j["is_group"] != false {
		t.Fatalf("conversation contract mismatch: %v", j)
	}

	m := &gmproto.Message{
		MessageID:         "m1",
		ConversationID:    "c1",
		Timestamp:         1_700_000_000_500_000,
		SenderParticipant: &gmproto.Participant{FullName: "Ann"},
		MessageInfo: []*gmproto.MessageInfo{{
			Data: &gmproto.MessageInfo_MessageContent{MessageContent: &gmproto.MessageContent{Content: "hi"}},
		}},
	}
	mj := messageJSON(m)
	if mj["id"] != "m1" || mj["chat_id"] != "c1" || mj["sender"] != "Ann" || mj["body"] != "hi" ||
		mj["timestamp_ms"] != int64(1_700_000_000_500) || mj["is_from_me"] != false {
		t.Fatalf("message contract mismatch: %v", mj)
	}
}

func TestLiveMessagesEmitOnceAndOldMessagesDoNot(t *testing.T) {
	l := &testListener{}
	e := NewEngine(l)
	cli, err := e.newClient(libgm.NewAuthData())
	if err != nil {
		t.Fatal(err)
	}
	e.client = cli

	msg := &gmproto.Message{MessageID: "m1", ConversationID: "c1", Timestamp: 1_700_000_000_000_000,
		SenderParticipant: &gmproto.Participant{FullName: "Ann"},
		MessageInfo: []*gmproto.MessageInfo{{Data: &gmproto.MessageInfo_MessageContent{MessageContent: &gmproto.MessageContent{Content: "ping"}}}}}
	e.handleEvent(cli, &libgm.WrappedMessage{Message: msg})
	e.handleEvent(cli, &libgm.WrappedMessage{Message: msg})
	e.handleEvent(cli, &libgm.WrappedMessage{Message: &gmproto.Message{MessageID: "old", ConversationID: "c1"}, IsOld: true})

	evs := l.snapshot()
	if len(evs) != 1 || evs[0]["type"] != "message" || evs[0]["chat_id"] != "c1" || evs[0]["body"] != "ping" {
		t.Fatalf("expected one live message event, got %v", evs)
	}

	e.handleEvent(cli, &events.PairSuccessful{PhoneID: "p"})
	e.handleEvent(cli, &gmproto.RPCPairData_Revoked{})
	evs = l.snapshot()
	if len(evs) != 3 || evs[1]["type"] != "paired" || evs[2]["type"] != "unpaired" {
		t.Fatalf("pairing events wrong: %v", evs)
	}

	// Events from a replaced client are ignored.
	other, err := e.newClient(libgm.NewAuthData())
	if err != nil {
		t.Fatal(err)
	}
	e.handleEvent(other, &events.GaiaLoggedOut{})
	if got := l.snapshot(); len(got) != 3 {
		t.Fatalf("stale client event leaked: %v", got)
	}
}

func TestSendRequestUsesOutgoingParticipant(t *testing.T) {
	conv := &gmproto.Conversation{
		ConversationID:    "c1",
		DefaultOutgoingID: "me1",
		Participants: []*gmproto.Participant{
			{IsMe: true, ID: &gmproto.SmallInfo{ParticipantID: "me1"}, SimPayload: &gmproto.SIMPayload{}},
		},
	}
	req := sendRequest(conv, "c1", "tmp", &gmproto.MessageInfo{
		Data: &gmproto.MessageInfo_MessageContent{MessageContent: &gmproto.MessageContent{Content: "x"}},
	})
	if req.ConversationID != "c1" || req.TmpID != "tmp" || req.MessagePayload.ParticipantID != "me1" || req.SIMPayload == nil {
		t.Fatalf("send request wrong: %+v", req)
	}
	if req.MessagePayload.MessageInfo[0].GetMessageContent().GetContent() != "x" {
		t.Fatal("text not placed in payload")
	}
}

func TestNotConnectedErrors(t *testing.T) {
	e := NewEngine(nil)
	if _, err := e.ListConversationsJson(5); err == nil {
		t.Fatal("list before connect should fail")
	}
	if _, err := e.SendText("c1", "x"); err == nil {
		t.Fatal("send before connect should fail")
	}
	if err := e.Unpair(); err != nil {
		t.Fatal(err)
	}
	e.Close()
}

func TestNewClientStopsWhenProxyCannotBeApplied(t *testing.T) {
	e := NewEngine(nil)
	// Bypass SetProxy validation to simulate a proxy that WithProxy rejects.
	e.proxyURL = "ftp://127.0.0.1:21"
	cli, err := e.newClient(nil)
	if err == nil {
		t.Fatal("proxy failure must stop client creation")
	}
	if cli != nil {
		t.Fatal("failed proxy must not return a direct client")
	}
	if err := e.StartQrPairing(); err == nil {
		t.Fatal("pairing must stop when the proxy cannot be applied")
	}
	if e.client != nil {
		t.Fatal("pairing must not keep a client after proxy failure")
	}
}
