package kldiscord

import "testing"

func TestConnectRejectsMissingToken(t *testing.T) {
	e := NewEngine(nil)
	if err := e.Connect("  "); err == nil {
		t.Fatal("empty token should be rejected")
	}
}
