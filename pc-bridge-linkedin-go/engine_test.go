package kllinkedin

import "testing"

func TestConnectRejectsMissingCookie(t *testing.T) {
	e := NewEngine(nil)
	if err := e.Connect("session=abc"); err == nil {
		t.Fatal("cookie without li_at should be rejected")
	}
}

func TestProxyIsRefused(t *testing.T) {
	e := NewEngine(nil)
	if err := e.SetProxy("socks5://127.0.0.1:9050"); err == nil {
		t.Fatal("proxy should be refused until it is wired")
	}
}
