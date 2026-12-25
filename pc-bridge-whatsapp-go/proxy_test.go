package klwhatsapp

import (
	"encoding/binary"
	"io"
	"net"
	"path/filepath"
	"sync"
	"testing"
	"time"
)

// socksStub is a minimal SOCKS5 server that records the host names clients ask for
// and then refuses the connection. It never contacts the network.
type socksStub struct {
	ln    net.Listener
	mu    sync.Mutex
	hosts []string
}

func startSocksStub(t *testing.T) *socksStub {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	s := &socksStub{ln: ln}
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go s.handle(c)
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return s
}

func (s *socksStub) handle(c net.Conn) {
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	hdr := make([]byte, 2)
	if _, err := io.ReadFull(c, hdr); err != nil || hdr[0] != 5 {
		return
	}
	methods := make([]byte, int(hdr[1]))
	if _, err := io.ReadFull(c, methods); err != nil {
		return
	}
	if _, err := c.Write([]byte{5, 0}); err != nil { // no auth
		return
	}
	req := make([]byte, 4)
	if _, err := io.ReadFull(c, req); err != nil {
		return
	}
	var host string
	switch req[3] {
	case 1:
		b := make([]byte, 4)
		if _, err := io.ReadFull(c, b); err != nil {
			return
		}
		host = net.IP(b).String()
	case 3:
		l := make([]byte, 1)
		if _, err := io.ReadFull(c, l); err != nil {
			return
		}
		b := make([]byte, int(l[0]))
		if _, err := io.ReadFull(c, b); err != nil {
			return
		}
		host = string(b)
	case 4:
		b := make([]byte, 16)
		if _, err := io.ReadFull(c, b); err != nil {
			return
		}
		host = net.IP(b).String()
	}
	port := make([]byte, 2)
	_, _ = io.ReadFull(c, port)
	_ = binary.BigEndian.Uint16(port)
	s.mu.Lock()
	s.hosts = append(s.hosts, host)
	s.mu.Unlock()
	// Reply: connection refused.
	_, _ = c.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0})
}

func (s *socksStub) seen() []string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return append([]string(nil), s.hosts...)
}

func (s *socksStub) addr() string { return s.ln.Addr().String() }

// The WhatsApp websocket opened for QR linking must go through the SOCKS proxy set with SetProxy.
func TestQrPairingWebsocketGoesThroughSocksProxy(t *testing.T) {
	stub := startSocksStub(t)
	dir := t.TempDir()
	e, err := NewEngine(filepath.Join(dir, "wa.xtsdb"), testKey(0x51), &captureListener{})
	if err != nil {
		t.Fatalf("NewEngine: %v", err)
	}
	defer e.Close()
	if err := e.SetProxy("socks5://" + stub.addr()); err != nil {
		t.Fatalf("SetProxy: %v", err)
	}
	_ = e.StartQrPairing()
	deadline := time.Now().Add(15 * time.Second)
	for time.Now().Before(deadline) && len(stub.seen()) == 0 {
		time.Sleep(100 * time.Millisecond)
	}
	e.CancelPairing()
	hosts := stub.seen()
	if len(hosts) == 0 {
		t.Fatalf("SOCKS stub saw no connection; websocket did not use the proxy")
	}
	found := false
	for _, h := range hosts {
		if h == "web.whatsapp.com" {
			found = true
		}
	}
	if !found {
		t.Fatalf("SOCKS stub saw %v, expected web.whatsapp.com", hosts)
	}
}
