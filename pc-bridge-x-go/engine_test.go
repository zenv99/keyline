package klx

import "testing"

func TestConnectRejectsMissingSession(t *testing.T) {
	e := NewEngine(nil)
	if err := e.Connect(""); err == nil {
		t.Fatal("empty session should be rejected")
	}
	if err := e.Connect("auth_token=abc"); err == nil {
		t.Fatal("session without ct0 should be rejected")
	}
}

func TestListBeforeConnectFails(t *testing.T) {
	e := NewEngine(nil)
	if _, err := e.ListChannelsJson(10); err == nil {
		t.Fatal("list before connect should fail")
	}
}

func TestInvalidProxyFailsBeforeLogin(t *testing.T) {
	e := NewEngine(nil)
	if err := e.SetProxy("socks5://"); err != nil {
		t.Fatal(err)
	}
	if err := e.Connect("auth_token=abc; ct0=def"); err == nil {
		t.Fatal("invalid proxy should fail before X login")
	}
	if e.client != nil {
		t.Fatal("failed proxy must not leave a connected client")
	}
}

func TestSendAndHistoryBeforeConnectFail(t *testing.T) {
	e := NewEngine(nil)
	if _, err := e.SendText("c1", "hi"); err == nil {
		t.Fatal("send before connect should fail")
	}
	if _, err := e.ListHistoryJson("c1", 10); err == nil {
		t.Fatal("history before connect should fail")
	}
}
