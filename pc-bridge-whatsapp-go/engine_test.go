package klwhatsapp

import (
	"bytes"
	"os"
	"path/filepath"
	"testing"
)

type captureListener struct {
	events []string
}

func (c *captureListener) OnEvent(s string) {
	c.events = append(c.events, s)
}

func testKey(fill byte) []byte {
	k := make([]byte, 32)
	for i := range k {
		k[i] = fill ^ byte(i)
	}
	return k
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

func TestEngineRejectsInvalidKeyLength(t *testing.T) {
	dir := t.TempDir()
	dbPath := filepath.Join(dir, "wa.xtsdb")
	if _, err := NewEngine(dbPath, []byte("short"), &captureListener{}); err == nil {
		t.Fatalf("expected error for short key")
	}
}

func TestEngineInitProxyAndEncryptedAtRestCrashRecovery(t *testing.T) {
	dir := t.TempDir()
	dbPath := filepath.Join(dir, "wa.xtsdb")
	key := testKey(0x3C)
	l := &captureListener{}

	e, err := NewEngine(dbPath, key, l)
	if err != nil {
		t.Fatalf("NewEngine failed: %v", err)
	}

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

	// Simulate writing a Signal-protocol ratchet/session record directly into the SQLite store
	marker := "ratchet-state-v2-secret-marker-9911"
	if _, err := e.db.Exec("CREATE TABLE IF NOT EXISTS kl_test_ratchet (id INT PRIMARY KEY, state TEXT)"); err != nil {
		t.Fatalf("create table failed: %v", err)
	}
	if _, err := e.db.Exec("INSERT OR REPLACE INTO kl_test_ratchet(id, state) VALUES (1, ?)", marker); err != nil {
		t.Fatalf("insert ratchet state failed: %v", err)
	}

	// While connected/open: verify ZERO plaintext SQLite header or marker exists anywhere in dir
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatalf("readdir failed: %v", err)
	}
	for _, entry := range entries {
		raw, err := os.ReadFile(filepath.Join(dir, entry.Name()))
		if err != nil {
			t.Fatalf("read %s failed: %v", entry.Name(), err)
		}
		if bytes.Contains(raw, []byte("SQLite format 3")) {
			t.Fatalf("plaintext SQLite header found in %s", entry.Name())
		}
		if bytes.Contains(raw, []byte(marker)) {
			t.Fatalf("plaintext ratchet marker found in %s", entry.Name())
		}
	}

	// Simulate abrupt kill (close without any extra checkpoint) and reopen with same key
	e.Close()

	// Wrong key must fail to open the encrypted database
	if _, err := NewEngine(dbPath, testKey(0x99), &captureListener{}); err == nil {
		t.Fatalf("expected error opening encrypted DB with wrong key")
	}

	// Reopen with original key: newest committed state must survive
	e2, err := NewEngine(dbPath, key, &captureListener{})
	if err != nil {
		t.Fatalf("reopen with original key failed: %v", err)
	}
	defer e2.Close()

	var got string
	if err := e2.db.QueryRow("SELECT state FROM kl_test_ratchet WHERE id = 1").Scan(&got); err != nil {
		t.Fatalf("read back ratchet state failed: %v", err)
	}
	if got != marker {
		t.Fatalf("expected newest state %q after crash recovery, got %q", marker, got)
	}
}

func TestIncomingMediaTooLarge(t *testing.T) {
	if incomingMediaTooLarge(16<<20, maxIncomingImageBytes) {
		t.Fatal("16 MB picture should be kept")
	}
	if !incomingMediaTooLarge(16<<20+1, maxIncomingImageBytes) {
		t.Fatal("picture over 16 MB should be skipped")
	}
	if incomingMediaTooLarge(8<<20, maxIncomingVoiceBytes) {
		t.Fatal("8 MB voice note should be kept")
	}
	if !incomingMediaTooLarge(8<<20+1, maxIncomingVoiceBytes) {
		t.Fatal("voice note over 8 MB should be skipped")
	}
	if incomingMediaTooLarge(0, maxIncomingImageBytes) {
		t.Fatal("unknown length should still download")
	}
}

func TestCappedMediaFileStopsOversizedStream(t *testing.T) {
	f, err := os.CreateTemp(t.TempDir(), "cap-*")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	c := &cappedMediaFile{File: f, limit: 8}
	if _, err := c.Write([]byte("12345678")); err != nil {
		t.Fatalf("write within limit: %v", err)
	}
	if _, err := c.Write([]byte("9")); err == nil {
		t.Fatal("expected oversized stream to stop")
	}
	if !c.exceeded {
		t.Fatal("expected exceeded flag")
	}
	if _, err := c.WriteAt([]byte("abcdefghi"), 0); err == nil {
		t.Fatal("expected oversized WriteAt to stop")
	}
}
