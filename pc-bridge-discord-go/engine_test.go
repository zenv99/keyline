package kldiscord

import "testing"

func TestConnectRejectsMissingToken(t *testing.T) {
	e := NewEngine(nil)
	if err := e.Connect("  "); err == nil {
		t.Fatal("empty token should be rejected")
	}
}

func TestInvalidProxyFailsBeforeGateway(t *testing.T) {
	e := NewEngine(nil)
	if err := e.SetProxy("://bad"); err != nil {
		t.Fatal(err)
	}
	if err := e.Connect("token"); err == nil {
		t.Fatal("invalid proxy should fail before Discord connects")
	}
	if e.session != nil {
		t.Fatal("failed proxy must not leave a session")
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
