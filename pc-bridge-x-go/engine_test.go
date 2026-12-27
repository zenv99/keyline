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
