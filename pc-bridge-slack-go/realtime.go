package klslack

import (
	"bufio"
	"context"
	"crypto/rand"
	"crypto/sha1"
	"crypto/tls"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

// newSocks5Dialer returns a pure-Go RFC 1928 SOCKS5 dialer (ATYP=0x03 domain name so DNS never leaks).
func newSocks5Dialer(proxyAddr string, timeout time.Duration) func(ctx context.Context, network, addr string) (net.Conn, error) {
	return func(ctx context.Context, network, addr string) (net.Conn, error) {
		host, portStr, err := net.SplitHostPort(addr)
		if err != nil {
			return nil, err
		}
		port, err := strconv.Atoi(portStr)
		if err != nil || port < 1 || port > 65535 {
			return nil, errors.New("invalid target port")
		}
		if len(host) > 255 {
			return nil, errors.New("target hostname too long")
		}
		d := &net.Dialer{Timeout: timeout}
		conn, err := d.DialContext(ctx, "tcp", proxyAddr)
		if err != nil {
			return nil, err
		}
		if deadline, ok := ctx.Deadline(); ok {
			_ = conn.SetDeadline(deadline)
		} else {
			_ = conn.SetDeadline(time.Now().Add(timeout))
		}

		if _, err := conn.Write([]byte{0x05, 0x01, 0x00}); err != nil {
			_ = conn.Close()
			return nil, err
		}
		var methodResp [2]byte
		if _, err := io.ReadFull(conn, methodResp[:]); err != nil {
			_ = conn.Close()
			return nil, err
		}
		if methodResp[0] != 0x05 || methodResp[1] != 0x00 {
			_ = conn.Close()
			return nil, errors.New("socks5 auth method rejected")
		}

		req := make([]byte, 0, 7+len(host))
		req = append(req, 0x05, 0x01, 0x00, 0x03, byte(len(host)))
		req = append(req, host...)
		req = append(req, byte(port>>8), byte(port&0xff))
		if _, err := conn.Write(req); err != nil {
			_ = conn.Close()
			return nil, err
		}

		var head [4]byte
		if _, err := io.ReadFull(conn, head[:]); err != nil {
			_ = conn.Close()
			return nil, err
		}
		if head[0] != 0x05 || head[1] != 0x00 {
			_ = conn.Close()
			return nil, fmt.Errorf("socks5 connect failed (code %d)", head[1])
		}
		var discardLen int
		switch head[3] {
		case 0x01:
			discardLen = 4 + 2
		case 0x03:
			var l [1]byte
			if _, err := io.ReadFull(conn, l[:]); err != nil {
				_ = conn.Close()
				return nil, err
			}
			discardLen = int(l[0]) + 2
		case 0x04:
			discardLen = 16 + 2
		default:
			_ = conn.Close()
			return nil, errors.New("socks5 invalid atyp")
		}
		if _, err := io.CopyN(io.Discard, conn, int64(discardLen)); err != nil {
			_ = conn.Close()
			return nil, err
		}
		_ = conn.SetDeadline(time.Time{})
		return conn, nil
	}
}

func (e *Engine) startRealtime() {
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	e.mu.Lock()
	e.rtCancel = cancel
	e.rtDone = done
	e.mu.Unlock()

	go func() {
		defer close(done)
		e.realtimeLoop(ctx)
	}()
}

func (e *Engine) stopRealtime() {
	e.mu.Lock()
	cancel := e.rtCancel
	done := e.rtDone
	e.rtCancel = nil
	e.rtDone = nil
	e.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	if done != nil {
		select {
		case <-done:
		case <-time.After(3 * time.Second):
		}
	}
}

func (e *Engine) realtimeLoop(ctx context.Context) {
	wsURL, ok := e.fetchRtmURL(ctx)
	if ok && wsURL != "" {
		backoff := time.Second
		for ctx.Err() == nil {
			err := e.runWebSocket(ctx, wsURL)
			if ctx.Err() != nil {
				return
			}
			if err != nil {
				select {
				case <-ctx.Done():
					return
				case <-time.After(backoff):
				}
				if backoff < 30*time.Second {
					backoff *= 2
				}
				if nextURL, ok2 := e.fetchRtmURL(ctx); ok2 && nextURL != "" {
					wsURL = nextURL
				} else {
					break
				}
			}
		}
	}
	e.pollLoop(ctx)
}

func (e *Engine) fetchRtmURL(ctx context.Context) (string, bool) {
	var resp struct {
		OK  bool   `json:"ok"`
		URL string `json:"url"`
	}
	if err := e.apiPost(ctx, "rtm.connect", nil, &resp); err != nil {
		return "", false
	}
	if !resp.OK || resp.URL == "" {
		return "", false
	}
	return resp.URL, true
}

func (e *Engine) pollLoop(ctx context.Context) {
	e.mu.Lock()
	interval := e.pollInterval
	e.mu.Unlock()
	if interval <= 0 {
		interval = 15 * time.Second
	}
	ticker := time.NewTicker(interval)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			e.pollOnce(ctx)
		}
	}
}

func (e *Engine) pollOnce(ctx context.Context) {
	e.mu.Lock()
	chans := append([]string(nil), e.watchedChans...)
	selfID := e.selfUserID
	e.mu.Unlock()

	if len(chans) == 0 {
		_, _ = e.ListChannelsJson(20)
		e.mu.Lock()
		chans = append([]string(nil), e.watchedChans...)
		e.mu.Unlock()
	}
	if len(chans) > 10 {
		chans = chans[:10]
	}

	for _, chID := range chans {
		if ctx.Err() != nil {
			return
		}
		e.mu.Lock()
		oldest := e.seenTS[chID]
		e.mu.Unlock()

		form := url.Values{"channel": {chID}, "limit": {"20"}}
		if oldest != "" {
			form.Set("oldest", oldest)
		}
		var resp struct {
			OK       bool `json:"ok"`
			Messages []struct {
				TS      string `json:"ts"`
				User    string `json:"user"`
				Text    string `json:"text"`
				Subtype string `json:"subtype"`
			} `json:"messages"`
		}
		if err := e.apiPost(ctx, "conversations.history", form, &resp); err != nil || !resp.OK {
			continue
		}
		for i := len(resp.Messages) - 1; i >= 0; i-- {
			m := resp.Messages[i]
			if m.TS == "" || m.Subtype != "" {
				continue
			}
			e.mu.Lock()
			prev := e.seenTS[chID]
			if m.TS <= prev {
				e.mu.Unlock()
				continue
			}
			e.seenTS[chID] = m.TS
			e.mu.Unlock()

			e.emit(map[string]any{
				"type":         "message",
				"chat_id":      chID,
				"id":           m.TS,
				"sender":       m.User,
				"body":         m.Text,
				"timestamp_ms": slackTsToMillis(m.TS),
				"is_from_me":   selfID != "" && m.User == selfID,
			})
		}
	}
}

func (e *Engine) runWebSocket(ctx context.Context, rawURL string) error {
	u, err := url.Parse(rawURL)
	if err != nil {
		return err
	}
	scheme := strings.ToLower(u.Scheme)
	host := u.Host
	if !strings.Contains(host, ":") {
		if scheme == "wss" {
			host += ":443"
		} else {
			host += ":80"
		}
	}

	e.mu.Lock()
	dialFn := e.dialFn
	cookieD := e.cookieD
	e.mu.Unlock()

	rawConn, err := dialFn(ctx, "tcp", host)
	if err != nil {
		return err
	}
	var conn net.Conn = rawConn
	if scheme == "wss" {
		tlsConn := tls.Client(rawConn, &tls.Config{ServerName: u.Hostname(), MinVersion: tls.VersionTLS12})
		if err := tlsConn.HandshakeContext(ctx); err != nil {
			_ = rawConn.Close()
			return err
		}
		conn = tlsConn
	}
	defer conn.Close()

	go func() {
		<-ctx.Done()
		_ = conn.Close()
	}()

	var keyBytes [16]byte
	if _, err := rand.Read(keyBytes[:]); err != nil {
		return err
	}
	wsKey := base64.StdEncoding.EncodeToString(keyBytes[:])

	path := u.RequestURI()
	if path == "" {
		path = "/"
	}
	var reqBuf strings.Builder
	reqBuf.WriteString("GET " + path + " HTTP/1.1\r\n")
	reqBuf.WriteString("Host: " + u.Host + "\r\n")
	reqBuf.WriteString("Upgrade: websocket\r\n")
	reqBuf.WriteString("Connection: Upgrade\r\n")
	reqBuf.WriteString("Sec-WebSocket-Key: " + wsKey + "\r\n")
	reqBuf.WriteString("Sec-WebSocket-Version: 13\r\n")
	if cookieD != "" {
		reqBuf.WriteString("Cookie: d=" + cookieD + "\r\n")
	}
	reqBuf.WriteString("\r\n")
	if _, err := io.WriteString(conn, reqBuf.String()); err != nil {
		return err
	}

	br := bufio.NewReader(conn)
	resp, err := http.ReadResponse(br, nil)
	if err != nil {
		return err
	}
	if resp.StatusCode != http.StatusSwitchingProtocols {
		return fmt.Errorf("websocket upgrade failed: %d", resp.StatusCode)
	}
	if resp.Header.Get("Sec-WebSocket-Accept") != wsAcceptKey(wsKey) {
		return errors.New("websocket accept key mismatch")
	}

	for ctx.Err() == nil {
		opcode, payload, err := readWSFrame(br)
		if err != nil {
			return err
		}
		switch opcode {
		case 0x1:
			e.handleRtmPayload(payload)
		case 0x8:
			return io.EOF
		case 0x9:
			_ = writeWSFrame(conn, 0xA, payload)
		}
	}
	return ctx.Err()
}

func (e *Engine) handleRtmPayload(payload []byte) {
	var ev struct {
		Type    string `json:"type"`
		Subtype string `json:"subtype"`
		Channel string `json:"channel"`
		User    string `json:"user"`
		Text    string `json:"text"`
		TS      string `json:"ts"`
	}
	if err := json.Unmarshal(payload, &ev); err != nil {
		return
	}
	if ev.Type != "message" || ev.Subtype != "" || ev.Channel == "" || ev.TS == "" {
		return
	}
	e.mu.Lock()
	if prev := e.seenTS[ev.Channel]; ev.TS <= prev {
		e.mu.Unlock()
		return
	}
	e.seenTS[ev.Channel] = ev.TS
	selfID := e.selfUserID
	e.mu.Unlock()

	e.emit(map[string]any{
		"type":         "message",
		"chat_id":      ev.Channel,
		"id":           ev.TS,
		"sender":       ev.User,
		"body":         ev.Text,
		"timestamp_ms": slackTsToMillis(ev.TS),
		"is_from_me":   selfID != "" && ev.User == selfID,
	})
}

func wsAcceptKey(key string) string {
	h := sha1.New()
	_, _ = io.WriteString(h, key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
	return base64.StdEncoding.EncodeToString(h.Sum(nil))
}

func readWSFrame(r *bufio.Reader) (byte, []byte, error) {
	var hdr [2]byte
	if _, err := io.ReadFull(r, hdr[:]); err != nil {
		return 0, nil, err
	}
	opcode := hdr[0] & 0x0F
	masked := (hdr[1] & 0x80) != 0
	length := uint64(hdr[1] & 0x7F)
	switch length {
	case 126:
		var ext [2]byte
		if _, err := io.ReadFull(r, ext[:]); err != nil {
			return 0, nil, err
		}
		length = uint64(binary.BigEndian.Uint16(ext[:]))
	case 127:
		var ext [8]byte
		if _, err := io.ReadFull(r, ext[:]); err != nil {
			return 0, nil, err
		}
		length = binary.BigEndian.Uint64(ext[:])
	}
	if length > 4<<20 {
		return 0, nil, errors.New("websocket frame too large")
	}
	var maskKey [4]byte
	if masked {
		if _, err := io.ReadFull(r, maskKey[:]); err != nil {
			return 0, nil, err
		}
	}
	payload := make([]byte, length)
	if _, err := io.ReadFull(r, payload); err != nil {
		return 0, nil, err
	}
	if masked {
		for i := range payload {
			payload[i] ^= maskKey[i%4]
		}
	}
	return opcode, payload, nil
}

func writeWSFrame(w io.Writer, opcode byte, payload []byte) error {
	var maskKey [4]byte
	_, _ = rand.Read(maskKey[:])
	var hdr []byte
	hdr = append(hdr, 0x80|opcode)
	l := len(payload)
	if l < 126 {
		hdr = append(hdr, 0x80|byte(l))
	} else if l <= 65535 {
		hdr = append(hdr, 0x80|126, byte(l>>8), byte(l))
	} else {
		var ext [8]byte
		binary.BigEndian.PutUint64(ext[:], uint64(l))
		hdr = append(hdr, 0x80|127)
		hdr = append(hdr, ext[:]...)
	}
	hdr = append(hdr, maskKey[:]...)
	masked := make([]byte, l)
	for i := range payload {
		masked[i] = payload[i] ^ maskKey[i%4]
	}
	if _, err := w.Write(hdr); err != nil {
		return err
	}
	_, err := w.Write(masked)
	return err
}
