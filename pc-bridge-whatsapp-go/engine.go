// Package klwhatsapp provides a thin gomobile-bindable wrapper around whatsmeow
// (Tulir Asokan / Beeper, MPL-2.0) for KeyLine's on-device WhatsApp linked-device bridge.
// No logging of keys, phone numbers, JIDs, or message contents is performed.
package klwhatsapp

import (
	"context"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"strings"
	"sync"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/store/sqlstore"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
	_ "modernc.org/sqlite"
	"modernc.org/sqlite/vfs/xts"
)

// EventListener receives JSON-encoded bridge events on Android/JVM.
type EventListener interface {
	OnEvent(eventJson string)
}

// Engine wraps one whatsmeow linked-device session.
type Engine struct {
	mu        sync.Mutex
	db        *sql.DB
	vfsCloser io.Closer
	cli       *whatsmeow.Client
	listener  EventListener
	pairMu    sync.Mutex
	pairStop  context.CancelFunc
	qrReady   chan struct{}
}

// NewEngine opens (or creates) an AES-256-XTS encrypted SQLite device store at dbPath
// using modernc.org/sqlite/vfs/xts and initializes whatsmeow.
// dbKey must be exactly 32 random bytes stored in Android Keystore-backed EncryptedBridgeStore.
// The xts VFS encrypts the database file and its rollback journal; temp_store=MEMORY keeps temp data in memory.
// XTS is not authenticated. Encryption on disk is checked by engine_test.go once the Go tests run.
func NewEngine(dbPath string, dbKey []byte, listener EventListener) (*Engine, error) {
	if strings.TrimSpace(dbPath) == "" {
		return nil, errors.New("empty db path")
	}
	if len(dbKey) != xts.KeySize {
		return nil, errors.New("db key must be 32 bytes")
	}
	keyCopy := make([]byte, len(dbKey))
	copy(keyCopy, dbKey)
	vfsName, vfsCloser, err := xts.Register("", keyCopy)
	clear(keyCopy)
	if err != nil {
		return nil, err
	}
	dsn := fmt.Sprintf("file:%s?vfs=%s&_pragma=foreign_keys(1)&_pragma=busy_timeout(5000)&_pragma=temp_store(MEMORY)&_pragma=synchronous(FULL)", dbPath, vfsName)
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		_ = vfsCloser.Close()
		return nil, err
	}
	db.SetMaxOpenConns(1)
	container := sqlstore.NewWithDB(db, "sqlite3", nil)
	if err := container.Upgrade(context.Background()); err != nil {
		_ = db.Close()
		_ = vfsCloser.Close()
		return nil, err
	}
	device, err := container.GetFirstDevice(context.Background())
	if err != nil {
		_ = db.Close()
		_ = vfsCloser.Close()
		return nil, err
	}
	cli := whatsmeow.NewClient(device, nil)
	e := &Engine{
		db:        db,
		vfsCloser: vfsCloser,
		cli:       cli,
		listener:  listener,
	}
	cli.AddEventHandler(e.handleEvent)
	return e, nil
}

// SetProxy configures a SOCKS5 or HTTP proxy (e.g. "socks5://127.0.0.1:9050"), or "" for direct.
// Returns an error if the proxy URL is invalid, so the caller can refuse to connect.
// whatsmeow applies the proxy to the websocket and to media upload/download (client.go setTransport).
func (e *Engine) SetProxy(proxyUrl string) error {
	trimmed := strings.TrimSpace(proxyUrl)
	if trimmed == "" {
		e.cli.SetProxy(nil)
		return nil
	}
	return e.cli.SetProxyAddress(trimmed)
}

// IsLoggedIn reports whether a linked-device session is stored in the local device store.
func (e *Engine) IsLoggedIn() bool {
	return e.cli != nil && e.cli.Store != nil && e.cli.Store.ID != nil
}

// OwnJid returns the linked device's non-AD user JID, or "" if not paired.
func (e *Engine) OwnJid() string {
	if !e.IsLoggedIn() {
		return ""
	}
	return e.cli.Store.ID.ToNonAD().String()
}

// StartQrPairing begins linked-device pairing and streams QR codes and link completion events.
func (e *Engine) StartQrPairing() error {
	e.pairMu.Lock()
	if e.pairStop != nil {
		e.pairStop()
	}
	ctx, cancel := context.WithCancel(context.Background())
	e.pairStop = cancel
	ready := make(chan struct{})
	e.qrReady = ready
	e.pairMu.Unlock()

	if e.IsLoggedIn() {
		e.emit(map[string]any{"type": "paired", "jid": e.OwnJid()})
		return nil
	}

	qrChan, err := e.cli.GetQRChannel(ctx)
	if err != nil {
		return err
	}
	if err := e.cli.Connect(); err != nil {
		return err
	}

	go func() {
		signaled := false
		for evt := range qrChan {
			switch evt.Event {
			case "code":
				if !signaled {
					signaled = true
					close(ready)
				}
				timeoutSec := int(evt.Timeout.Seconds())
				if timeoutSec <= 0 {
					timeoutSec = 60
				}
				e.emit(map[string]any{
					"type":       "qr",
					"code":       evt.Code,
					"timeoutSec": timeoutSec,
				})
			case "success":
				_ = e.Checkpoint()
				e.emit(map[string]any{"type": "paired", "jid": e.OwnJid()})
				return
			case "timeout":
				e.emit(map[string]any{"type": "pair_error", "message": "QR code expired. Try again."})
				return
			case "err-client-outdated":
				e.emit(map[string]any{"type": "pair_error", "message": "WhatsApp protocol update required."})
				return
			default:
				if evt.Error != nil {
					e.emit(map[string]any{"type": "pair_error", "message": "Could not link WhatsApp."})
					return
				}
			}
		}
	}()
	return nil
}

// RequestPairingCode requests an 8-character phone-number pairing code so users with WhatsApp
// on the same phone can link without scanning their own screen.
func (e *Engine) RequestPairingCode(phoneNumber string) (string, error) {
	clean := cleanPhoneDigits(phoneNumber)
	if len(clean) < 7 {
		return "", errors.New("enter your phone number with country code")
	}
	if !e.cli.IsConnected() {
		if err := e.StartQrPairing(); err != nil {
			return "", err
		}
	}
	e.pairMu.Lock()
	ready := e.qrReady
	e.pairMu.Unlock()
	if ready != nil {
		select {
		case <-ready:
		case <-time.After(10 * time.Second):
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	code, err := e.cli.PairPhone(ctx, clean, true, whatsmeow.PairClientChrome, "Chrome (Linux)")
	if err != nil {
		return "", err
	}
	return code, nil
}

// CancelPairing stops any active QR or phone-code pairing attempt.
func (e *Engine) CancelPairing() {
	e.pairMu.Lock()
	if e.pairStop != nil {
		e.pairStop()
		e.pairStop = nil
	}
	e.pairMu.Unlock()
	if !e.IsLoggedIn() {
		e.cli.Disconnect()
	}
}

// Connect connects an already-paired linked device.
func (e *Engine) Connect() error {
	if !e.IsLoggedIn() {
		return errors.New("not linked")
	}
	return e.cli.Connect()
}

// Disconnect closes the active WhatsApp websocket and checkpoints the local store.
func (e *Engine) Disconnect() {
	e.CancelPairing()
	if e.cli != nil {
		e.cli.Disconnect()
	}
	_ = e.Checkpoint()
}

// Logout unlinks this device from WhatsApp servers and disconnects.
func (e *Engine) Logout() error {
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	err := e.cli.Logout(ctx)
	e.cli.Disconnect()
	_ = e.Checkpoint()
	return err
}

// Checkpoint is a no-op: the xts VFS does not use WAL; rollback journals are written through the encrypted VFS.
func (e *Engine) Checkpoint() error {
	return nil
}

// Close disconnects, closes the encrypted SQLite handle, and unregisters the XTS VFS.
func (e *Engine) Close() {
	e.Disconnect()
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.db != nil {
		_ = e.db.Close()
		e.db = nil
	}
	if e.vfsCloser != nil {
		_ = e.vfsCloser.Close()
		e.vfsCloser = nil
	}
}

// SendText sends a plain text message to a 1:1 (@s.whatsapp.net) or group (@g.us) JID.
func (e *Engine) SendText(chatJid string, text string) (string, error) {
	jid, err := parseTargetJid(chatJid)
	if err != nil {
		return "", err
	}
	if strings.TrimSpace(text) == "" {
		return "", errors.New("message is empty")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	resp, err := e.cli.SendMessage(ctx, jid, &waE2E.Message{
		Conversation: proto.String(text),
	})
	if err != nil {
		return "", err
	}
	return resp.ID, nil
}

// SendImage encrypts, uploads, and sends a picture to a 1:1 or group JID.
func (e *Engine) SendImage(chatJid string, data []byte, mimeType string, caption string) (string, error) {
	jid, err := parseTargetJid(chatJid)
	if err != nil {
		return "", err
	}
	if len(data) == 0 {
		return "", errors.New("empty image")
	}
	if strings.TrimSpace(mimeType) == "" {
		mimeType = "image/jpeg"
	}
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	up, err := e.cli.Upload(ctx, data, whatsmeow.MediaImage)
	if err != nil {
		return "", err
	}
	img := &waE2E.ImageMessage{
		URL:           proto.String(up.URL),
		DirectPath:    proto.String(up.DirectPath),
		MediaKey:      up.MediaKey,
		Mimetype:      proto.String(mimeType),
		FileEncSHA256: up.FileEncSHA256,
		FileSHA256:    up.FileSHA256,
		FileLength:    proto.Uint64(uint64(len(data))),
	}
	if strings.TrimSpace(caption) != "" {
		img.Caption = proto.String(caption)
	}
	resp, err := e.cli.SendMessage(ctx, jid, &waE2E.Message{ImageMessage: img})
	if err != nil {
		return "", err
	}
	return resp.ID, nil
}

// SendVoice encrypts, uploads, and sends a voice message (PTT) to a 1:1 or group JID.
func (e *Engine) SendVoice(chatJid string, data []byte, mimeType string, durationSec int) (string, error) {
	jid, err := parseTargetJid(chatJid)
	if err != nil {
		return "", err
	}
	if len(data) == 0 {
		return "", errors.New("empty audio")
	}
	if strings.TrimSpace(mimeType) == "" {
		mimeType = "audio/ogg; codecs=opus"
	}
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	up, err := e.cli.Upload(ctx, data, whatsmeow.MediaAudio)
	if err != nil {
		return "", err
	}
	sec := uint32(0)
	if durationSec > 0 {
		sec = uint32(durationSec)
	}
	aud := &waE2E.AudioMessage{
		URL:           proto.String(up.URL),
		DirectPath:    proto.String(up.DirectPath),
		MediaKey:      up.MediaKey,
		Mimetype:      proto.String(mimeType),
		FileEncSHA256: up.FileEncSHA256,
		FileSHA256:    up.FileSHA256,
		FileLength:    proto.Uint64(uint64(len(data))),
		Seconds:       proto.Uint32(sec),
		PTT:           proto.Bool(true),
	}
	resp, err := e.cli.SendMessage(ctx, jid, &waE2E.Message{AudioMessage: aud})
	if err != nil {
		return "", err
	}
	return resp.ID, nil
}

// MarkRead sends read receipts for comma-separated message IDs in chatJid.
func (e *Engine) MarkRead(chatJid string, senderJid string, idsCsv string) error {
	chat, err := parseTargetJid(chatJid)
	if err != nil {
		return err
	}
	var sender types.JID
	if strings.TrimSpace(senderJid) != "" {
		sender, _ = types.ParseJID(senderJid)
	}
	var ids []types.MessageID
	for _, raw := range strings.Split(idsCsv, ",") {
		if t := strings.TrimSpace(raw); t != "" {
			ids = append(ids, types.MessageID(t))
		}
	}
	if len(ids) == 0 {
		return nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	return e.cli.MarkRead(ctx, ids, time.Now(), chat, sender)
}

// ListGroupsJson fetches joined WhatsApp groups and returns a JSON array of {id, title, isGroup}.
func (e *Engine) ListGroupsJson() (string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	groups, err := e.cli.GetJoinedGroups(ctx)
	if err != nil {
		return "", err
	}
	type groupRow struct {
		ID      string `json:"id"`
		Title   string `json:"title"`
		IsGroup bool   `json:"isGroup"`
	}
	out := make([]groupRow, 0, len(groups))
	for _, g := range groups {
		if g == nil {
			continue
		}
		name := strings.TrimSpace(g.Name)
		if name == "" {
			name = g.JID.User
		}
		out = append(out, groupRow{
			ID:      g.JID.String(),
			Title:   name,
			IsGroup: true,
		})
	}
	b, err := json.Marshal(out)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

func (e *Engine) handleEvent(raw any) {
	switch evt := raw.(type) {
	case *events.Connected:
		_ = e.Checkpoint()
		e.emit(map[string]any{"type": "connected", "jid": e.OwnJid()})
	case *events.Disconnected:
		_ = e.Checkpoint()
		e.emit(map[string]any{"type": "disconnected"})
	case *events.LoggedOut:
		_ = e.Checkpoint()
		e.emit(map[string]any{"type": "logged_out", "reason": evt.Reason.String()})
	case *events.PairSuccess:
		_ = e.Checkpoint()
		e.emit(map[string]any{"type": "paired", "jid": e.OwnJid()})
	case *events.Message:
		e.handleIncomingMessage(evt)
	case *events.Receipt:
		status := ""
		switch evt.Type {
		case types.ReceiptTypeDelivered:
			status = "DELIVERED"
		case types.ReceiptTypeRead, types.ReceiptTypeReadSelf:
			status = "READ"
		}
		if status != "" && len(evt.MessageIDs) > 0 {
			ids := make([]string, 0, len(evt.MessageIDs))
			for _, id := range evt.MessageIDs {
				ids = append(ids, string(id))
			}
			e.emit(map[string]any{
				"type":       "receipt",
				"chatJid":    evt.Chat.ToNonAD().String(),
				"messageIds": ids,
				"status":     status,
			})
		}
	case *events.HistorySync:
		if evt.Data == nil {
			return
		}
		for _, conv := range evt.Data.GetConversations() {
			id := conv.GetID()
			if id == "" || strings.HasSuffix(id, "@broadcast") || id == "status@broadcast" {
				continue
			}
			title := strings.TrimSpace(conv.GetName())
			if title == "" {
				title = strings.TrimSpace(conv.GetDisplayName())
			}
			if title == "" {
				title = strings.Split(id, "@")[0]
			}
			e.emit(map[string]any{
				"type":            "chat",
				"id":              id,
				"title":           title,
				"isGroup":         strings.HasSuffix(id, "@g.us"),
				"lastMessageAtMs": int64(conv.GetConversationTimestamp()) * 1000,
				"unreadCount":     int(conv.GetUnreadCount()),
			})
		}
	}
}

func (e *Engine) handleIncomingMessage(evt *events.Message) {
	if evt == nil || evt.Message == nil {
		return
	}
	chat := evt.Info.Chat.ToNonAD()
	if chat.Server == types.BroadcastServer {
		return
	}
	chatId := chat.String()
	isGroup := evt.Info.IsGroup
	sender := evt.Info.PushName
	if strings.TrimSpace(sender) == "" {
		sender = evt.Info.Sender.ToNonAD().User
	}
	tsMs := evt.Info.Timestamp.UnixMilli()
	if tsMs <= 0 {
		tsMs = time.Now().UnixMilli()
	}

	msg := evt.Message
	payload := map[string]any{
		"type":        "message",
		"id":          string(evt.Info.ID),
		"chatJid":     chatId,
		"chatTitle":   sender,
		"isGroup":     isGroup,
		"senderName":  sender,
		"isFromMe":    evt.Info.IsFromMe,
		"timestampMs": tsMs,
		"mediaKind":   "NONE",
	}

	switch {
	case msg.GetImageMessage() != nil:
		img := msg.GetImageMessage()
		var bytes []byte
		var err error
		if !incomingMediaTooLarge(img.GetFileLength(), maxIncomingImageBytes) {
			ctx, cancel := context.WithTimeout(context.Background(), 45*time.Second)
			bytes, err = downloadIncomingLimited(ctx, e.cli, img, maxIncomingImageBytes)
			cancel()
			if err == nil && len(bytes) > maxIncomingImageBytes {
				bytes = nil
			}
		}
		payload["mediaKind"] = "IMAGE"
		payload["mediaMimeType"] = img.GetMimetype()
		payload["caption"] = img.GetCaption()
		if img.GetCaption() != "" {
			payload["body"] = img.GetCaption()
		} else {
			payload["body"] = "Photo"
		}
		if err == nil && len(bytes) > 0 {
			payload["mediaB64"] = base64.StdEncoding.EncodeToString(bytes)
		}
	case msg.GetAudioMessage() != nil:
		aud := msg.GetAudioMessage()
		var bytes []byte
		var err error
		if !incomingMediaTooLarge(aud.GetFileLength(), maxIncomingVoiceBytes) {
			ctx, cancel := context.WithTimeout(context.Background(), 45*time.Second)
			bytes, err = downloadIncomingLimited(ctx, e.cli, aud, maxIncomingVoiceBytes)
			cancel()
			if err == nil && len(bytes) > maxIncomingVoiceBytes {
				bytes = nil
			}
		}
		payload["mediaKind"] = "VOICE"
		payload["mediaMimeType"] = aud.GetMimetype()
		payload["durationSec"] = int(aud.GetSeconds())
		payload["body"] = formatVoiceLabel(int(aud.GetSeconds()))
		if err == nil && len(bytes) > 0 {
			payload["mediaB64"] = base64.StdEncoding.EncodeToString(bytes)
		}
	default:
		text := msg.GetConversation()
		if text == "" && msg.GetExtendedTextMessage() != nil {
			text = msg.GetExtendedTextMessage().GetText()
		}
		if strings.TrimSpace(text) == "" {
			return
		}
		payload["body"] = text
	}

	e.emit(payload)
}

// Incoming picture and voice downloads are capped so one large file cannot fill memory.
const (
	maxIncomingImageBytes = 16 << 20
	maxIncomingVoiceBytes = 8 << 20
)

// downloadIncomingLimited streams the download into a capped file so a missing or false
// declared size cannot load an oversized picture or voice note into memory.
func downloadIncomingLimited(ctx context.Context, cli *whatsmeow.Client, msg whatsmeow.DownloadableMessage, limit int) ([]byte, error) {
	f, err := os.CreateTemp("", "kl-wa-media-*")
	if err != nil {
		return nil, err
	}
	name := f.Name()
	defer os.Remove(name)
	capped := &cappedMediaFile{File: f, limit: int64(limit) + 64}
	err = cli.DownloadToFile(ctx, msg, capped)
	closeErr := f.Close()
	if err != nil {
		return nil, err
	}
	if closeErr != nil {
		return nil, closeErr
	}
	if capped.exceeded {
		return nil, errIncomingMediaTooLarge
	}
	data, err := os.ReadFile(name)
	if err != nil {
		return nil, err
	}
	if len(data) > limit {
		return nil, errIncomingMediaTooLarge
	}
	return data, nil
}

var errIncomingMediaTooLarge = errors.New("incoming media too large")

type cappedMediaFile struct {
	*os.File
	limit    int64
	exceeded bool
}

func (c *cappedMediaFile) Write(p []byte) (int, error) {
	off, err := c.Seek(0, io.SeekCurrent)
	if err != nil {
		return 0, err
	}
	if off+int64(len(p)) > c.limit {
		c.exceeded = true
		return 0, errIncomingMediaTooLarge
	}
	return c.File.Write(p)
}

func (c *cappedMediaFile) WriteAt(p []byte, off int64) (int, error) {
	if off+int64(len(p)) > c.limit {
		c.exceeded = true
		return 0, errIncomingMediaTooLarge
	}
	return c.File.WriteAt(p, off)
}

func incomingMediaTooLarge(declared uint64, limit int) bool {
	return declared > uint64(limit)
}

func (e *Engine) emit(m map[string]any) {
	if e.listener == nil {
		return
	}
	b, err := json.Marshal(m)
	if err != nil {
		return
	}
	e.listener.OnEvent(string(b))
}

func parseTargetJid(raw string) (types.JID, error) {
	t := strings.TrimSpace(raw)
	if t == "" {
		return types.EmptyJID, errors.New("empty recipient")
	}
	if !strings.Contains(t, "@") {
		digits := cleanPhoneDigits(t)
		if len(digits) < 7 {
			return types.EmptyJID, errors.New("invalid phone number")
		}
		return types.NewJID(digits, types.DefaultUserServer), nil
	}
	jid, err := types.ParseJID(t)
	if err != nil {
		return types.EmptyJID, fmt.Errorf("invalid WhatsApp address")
	}
	return jid.ToNonAD(), nil
}

func cleanPhoneDigits(raw string) string {
	var b strings.Builder
	for _, r := range raw {
		if r >= '0' && r <= '9' {
			b.WriteRune(r)
		}
	}
	return b.String()
}

func formatVoiceLabel(sec int) string {
	if sec <= 0 {
		return "Voice message"
	}
	return fmt.Sprintf("Voice message (%ds)", sec)
}
