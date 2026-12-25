package klwhatsapp

import (
	"path/filepath"
	"testing"
)

type captureListener struct {
	events []string
}

func (c *captureListener) OnEvent(s string) {
	c.events = append(c.events, s)
}

func TestParseTargetJid(t *testing.T) {
	j1, err := parseTargetJid("+1 (555) 123-4567")
	if err != nil {
		t.Fatalf("expected valid JID, got %v", err)
	}
	if j1.String() != "15551234567@s.whatsapp.net" {
		t.Fatalf("unexpected JID: %s", j1.String())
	}

	j2, err := parseTargetJid("120363012345678901@g.us")
	if err != nil || j2.String() != "120363012345678901@g.us" {
		t.Fatalf("unexpected group JID: %s, err=%v", j2.String(), err)
	}

	if _, err := parseTargetJid("123"); err == nil {
		t.Fatalf("expected error for short phone number")
	}
}

func TestEngineInitProxyAndCheckpoint(t *testing.T) {
	dir := t.TempDir()
	dbPath := filepath.Join(dir, "wa.db")
	l := &captureListener{}
	e, err := NewEngine(dbPath, l)
	if err != nil {
		t.Fatalf("NewEngine failed: %v", err)
	}
	defer e.Close()

	if e.IsLoggedIn() {
		t.Fatalf("fresh engine should not be logged in")
	}
	if err := e.SetProxy("socks5://127.0.0.1:9050"); err != nil {
		t.Fatalf("SetProxy socks5 failed: %v", err)
	}
	if err := e.SetProxy("not-a-valid-proxy://:::bad"); err == nil {
		t.Fatalf("SetProxy should reject malformed proxy URL")
	}
	if err := e.SetProxy(""); err != nil {
		t.Fatalf("SetProxy clear failed: %v", err)
	}
	if err := e.Checkpoint(); err != nil {
		t.Fatalf("Checkpoint failed: %v", err)
	}
}
