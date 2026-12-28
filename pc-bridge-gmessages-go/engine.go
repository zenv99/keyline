// Package klgmessages is a gomobile-bindable on-device client for Google Messages (SMS/RCS relay),
// built on mautrix/gmessages' libgm library (AGPLv3, https://github.com/mautrix/gmessages).
// It runs on the phone and talks to Google's relay and the paired phone directly.
// Optional SOCKS5 (Tor) proxy applies to HTTP and long polling.
// Never logs session keys, cookies, or message bodies.
package klgmessages

import (
	"context"
	"encoding/json"
	"errors"
	"net/url"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
	"github.com/rs/zerolog"
	"go.mau.fi/mautrix-gmessages/pkg/libgm"
	"go.mau.fi/mautrix-gmessages/pkg/libgm/events"
	"go.mau.fi/mautrix-gmessages/pkg/libgm/gmproto"
	"go.mau.fi/util/exhttp"
)

// EventListener receives JSON events:
//
//	{"type":"qr","data":"..."}
//	{"type":"paired","display_name":"..."}
//	{"type":"connected","display_name":"..."}
//	{"type":"message","chat_id":"...","id":"...","sender":"...","body":"...","timestamp_ms":0,"is_from_me":false}
//	{"type":"unpaired"}
//	{"type":"error","message":"..."}
type EventListener interface {
	OnEvent(eventJson string)
}

type Engine struct {
	mu            sync.Mutex
	listener      EventListener
	proxyURL      string
	client        *libgm.Client
	auth          *libgm.AuthData
	conversations map[string]*gmproto.Conversation
	seen          map[string]struct{}
	pairing       bool
}

func NewEngine(listener EventListener) *Engine {
	return &Engine{
		listener:      listener,
		conversations: map[string]*gmproto.Conversation{},
		seen:          map[string]struct{}{},
	}
}

func (e *Engine) SetProxy(proxyUrl string) error {
	trimmed := strings.TrimSpace(proxyUrl)
	if trimmed != "" {
		u, err := url.Parse(trimmed)
		if err != nil || u.Host == "" {
			return errors.New("invalid proxy URL")
		}
		switch strings.ToLower(u.Scheme) {
		case "socks5", "socks5h", "http", "https":
		default:
			return errors.New("unsupported proxy scheme")
		}
	}
	e.mu.Lock()
	e.proxyURL = trimmed
	e.mu.Unlock()
	return nil
}

func (e *Engine) newClient(auth *libgm.AuthData) (*libgm.Client, error) {
	e.mu.Lock()
	proxy := e.proxyURL
	e.mu.Unlock()
	settings := exhttp.SensibleClientSettings
	if proxy != "" {
		s, err := settings.WithProxy(proxy)
		if err != nil {
			return nil, errors.New("proxy is not usable")
		}
		settings = s
	}
	cli := libgm.NewClient(auth, nil, zerolog.Nop(), settings)
	cli.SetEventHandler(func(evt any) { e.handleEvent(cli, evt) })
	return cli, nil
}

func (e *Engine) swapClient(cli *libgm.Client, auth *libgm.AuthData, pairing bool) {
	e.mu.Lock()
	old := e.client
	e.client = cli
	e.auth = auth
	e.pairing = pairing
	e.conversations = map[string]*gmproto.Conversation{}
	e.seen = map[string]struct{}{}
	e.mu.Unlock()
	if old != nil && old != cli {
		old.Disconnect()
	}
}

// StartQrPairing begins QR pairing. The QR contents arrive as a {"type":"qr"} event,
// and {"type":"paired"} follows once the phone accepts.
func (e *Engine) StartQrPairing() error {
	auth := libgm.NewAuthData()
	cli, err := e.newClient(auth)
	if err != nil {
		return err
	}
	e.swapClient(cli, auth, true)
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	qr, err := cli.StartLogin(ctx)
	if err != nil || qr == "" {
		return errors.New("could not start Google Messages pairing")
	}
	e.emit(map[string]any{"type": "qr", "data": qr})
	return nil
}

// Connect resumes a saved pairing from AuthData JSON.
func (e *Engine) Connect(sessionJson string) error {
	raw := strings.TrimSpace(sessionJson)
	if raw == "" {
		return errors.New("pair Google Messages with a QR code first")
	}
	auth := libgm.NewAuthData()
	if err := json.Unmarshal([]byte(raw), auth); err != nil {
		return errors.New("saved Google Messages session is not valid")
	}
	cli, err := e.newClient(auth)
	if err != nil {
		return err
	}
	e.swapClient(cli, auth, false)
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	if err := cli.Connect(ctx); err != nil {
		return errors.New("could not connect to Google Messages")
	}
	return nil
}

func (e *Engine) handleEvent(cli *libgm.Client, evt any) {
	e.mu.Lock()
	current := e.client == cli
	pairing := e.pairing
	e.mu.Unlock()
	if !current {
		return
	}
	switch v := evt.(type) {
	case *events.QR:
		if v != nil && v.URL != "" {
			e.emit(map[string]any{"type": "qr", "data": v.URL})
		}
	case *events.PairSuccessful:
		e.mu.Lock()
		e.pairing = false
		e.mu.Unlock()
		e.emit(map[string]any{"type": "paired", "display_name": e.displayName()})
	case *events.ClientReady:
		if v != nil {
			e.rememberConversations(v.Conversations)
		}
		if pairing {
			return
		}
		e.emit(map[string]any{"type": "connected", "display_name": e.displayName()})
	case *libgm.WrappedMessage:
		if v == nil || v.Message == nil {
			return
		}
		m, fresh := e.recordMessage(v.Message)
		if fresh && !v.IsOld {
			ev := map[string]any{"type": "message"}
			for k, val := range m {
				ev[k] = val
			}
			e.emit(ev)
		}
	case *gmproto.RPCPairData_Revoked, *events.GaiaLoggedOut:
		e.emit(map[string]any{"type": "unpaired"})
	case *events.ListenFatalError:
		e.emit(map[string]any{"type": "error", "message": "Google Messages connection lost. Pair again if this keeps happening."})
	}
}

func (e *Engine) displayName() string {
	e.mu.Lock()
	auth := e.auth
	e.mu.Unlock()
	if auth != nil && auth.Mobile != nil && auth.Mobile.GetSourceID() != "" {
		return "Google Messages"
	}
	return "Google Messages"
}

func (e *Engine) rememberConversations(list []*gmproto.Conversation) {
	e.mu.Lock()
	defer e.mu.Unlock()
	for _, c := range list {
		if c != nil && c.ConversationID != "" {
			e.conversations[c.ConversationID] = c
		}
	}
}

func toMillis(ts int64) int64 {
	// Google Messages timestamps are microseconds.
	if ts > 1e14 {
		return ts / 1000
	}
	return ts
}

func messageBody(m *gmproto.Message) string {
	var parts []string
	for _, info := range m.MessageInfo {
		if info == nil {
			continue
		}
		switch d := info.Data.(type) {
		case *gmproto.MessageInfo_MessageContent:
			if d.MessageContent != nil && d.MessageContent.Content != "" {
				parts = append(parts, d.MessageContent.Content)
			}
		case *gmproto.MessageInfo_MediaContent:
			if d.MediaContent != nil {
				parts = append(parts, "[Photo]")
			}
		}
	}
	return strings.Join(parts, "\n")
}

func messageJSON(m *gmproto.Message) map[string]any {
	fromMe := false
	sender := ""
	if p := m.SenderParticipant; p != nil {
		fromMe = p.IsMe
		sender = p.FullName
		if sender == "" {
			sender = p.FirstName
		}
		if sender == "" {
			sender = p.FormattedNumber
		}
	}
	if fromMe {
		sender = "You"
	}
	return map[string]any{
		"id":           m.MessageID,
		"chat_id":      m.ConversationID,
		"sender":       sender,
		"body":         messageBody(m),
		"timestamp_ms": toMillis(m.Timestamp),
		"is_from_me":   fromMe,
	}
}

func (e *Engine) recordMessage(m *gmproto.Message) (map[string]any, bool) {
	out := messageJSON(m)
	if m.MessageID == "" || m.ConversationID == "" {
		return out, false
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if _, dup := e.seen[m.MessageID]; dup {
		return out, false
	}
	e.seen[m.MessageID] = struct{}{}
	return out, true
}

func conversationJSON(c *gmproto.Conversation) map[string]any {
	title := c.Name
	address := ""
	for _, p := range c.Participants {
		if p == nil || p.IsMe {
			continue
		}
		if address == "" {
			address = p.FormattedNumber
		}
		if title == "" {
			title = p.FullName
			if title == "" {
				title = p.FormattedNumber
			}
		}
	}
	if title == "" {
		title = c.ConversationID
	}
	if address == "" {
		address = c.ConversationID
	}
	last := ""
	if c.LatestMessage != nil {
		last = c.LatestMessage.DisplayContent
	}
	unread := 0
	if c.Unread {
		unread = 1
	}
	return map[string]any{
		"id":              c.ConversationID,
		"title":           title,
		"address":         address,
		"last_message":    last,
		"last_message_ms": toMillis(c.LastMessageTimestamp),
		"unread_count":    unread,
		"is_group":        c.IsGroupChat,
	}
}

func (e *Engine) ListConversationsJson(limit int64) (string, error) {
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "[]", errors.New("not connected")
	}
	count := limit
	if count <= 0 {
		count = 50
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	resp, err := cli.ListConversations(ctx, &gmproto.ListConversationsRequest{
		Count:  count,
		Folder: gmproto.ListConversationsRequest_INBOX,
	})
	if err != nil {
		return "[]", errors.New("could not load Google Messages chats")
	}
	if resp != nil {
		e.rememberConversations(resp.Conversations)
	}
	e.mu.Lock()
	list := make([]*gmproto.Conversation, 0, len(e.conversations))
	for _, c := range e.conversations {
		list = append(list, c)
	}
	e.mu.Unlock()
	sort.Slice(list, func(i, j int) bool { return list[i].LastMessageTimestamp > list[j].LastMessageTimestamp })
	if limit > 0 && int64(len(list)) > limit {
		list = list[:limit]
	}
	out := make([]map[string]any, 0, len(list))
	for _, c := range list {
		out = append(out, conversationJSON(c))
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) ListMessagesJson(conversationId string, limit int64) (string, error) {
	id := strings.TrimSpace(conversationId)
	if id == "" {
		return "[]", errors.New("missing chat id")
	}
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "[]", errors.New("not connected")
	}
	count := limit
	if count <= 0 {
		count = 50
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	resp, err := cli.FetchMessages(ctx, id, count, nil)
	if err != nil {
		return "[]", errors.New("could not load messages")
	}
	var msgs []*gmproto.Message
	if resp != nil {
		msgs = resp.Messages
	}
	sort.SliceStable(msgs, func(i, j int) bool { return msgs[i].GetTimestamp() < msgs[j].GetTimestamp() })
	out := make([]map[string]any, 0, len(msgs))
	for _, m := range msgs {
		if m == nil || m.MessageID == "" {
			continue
		}
		e.recordMessage(m)
		out = append(out, messageJSON(m))
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) conversation(id string) *gmproto.Conversation {
	e.mu.Lock()
	c := e.conversations[id]
	cli := e.client
	e.mu.Unlock()
	if c != nil || cli == nil {
		return c
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	c, err := cli.GetConversation(ctx, id)
	if err != nil || c == nil {
		return nil
	}
	e.rememberConversations([]*gmproto.Conversation{c})
	return c
}

func sendRequest(conv *gmproto.Conversation, conversationID, tmpID string, info *gmproto.MessageInfo) *gmproto.SendMessageRequest {
	outgoing := ""
	var sim *gmproto.SIMPayload
	if conv != nil {
		outgoing = conv.DefaultOutgoingID
		for _, p := range conv.Participants {
			if p != nil && p.IsMe && (outgoing == "" || p.GetID().GetParticipantID() == outgoing) {
				if sim == nil {
					sim = p.SimPayload
				}
			}
		}
		if sim == nil && conv.SimCard != nil {
			sim = conv.SimCard.GetSIMData().GetSIMPayload()
		}
	}
	return &gmproto.SendMessageRequest{
		ConversationID: conversationID,
		MessagePayload: &gmproto.MessagePayload{
			TmpID:          tmpID,
			ConversationID: conversationID,
			ParticipantID:  outgoing,
			MessageInfo:    []*gmproto.MessageInfo{info},
			TmpID2:         tmpID,
		},
		SIMPayload: sim,
		TmpID:      tmpID,
	}
}

func (e *Engine) SendText(conversationId, text string) (string, error) {
	id := strings.TrimSpace(conversationId)
	if id == "" {
		return "{}", errors.New("missing chat id")
	}
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "{}", errors.New("not connected")
	}
	tmp := uuid.NewString()
	req := sendRequest(e.conversation(id), id, tmp, &gmproto.MessageInfo{
		Data: &gmproto.MessageInfo_MessageContent{MessageContent: &gmproto.MessageContent{Content: text}},
	})
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	if _, err := cli.SendMessage(ctx, req); err != nil {
		return "{}", errors.New("could not send message")
	}
	b, _ := json.Marshal(map[string]any{"id": tmp})
	return string(b), nil
}

func (e *Engine) SendImage(conversationId string, data []byte, mimeType, caption string) (string, error) {
	id := strings.TrimSpace(conversationId)
	if id == "" {
		return "{}", errors.New("missing chat id")
	}
	if len(data) == 0 {
		return "{}", errors.New("empty image")
	}
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "{}", errors.New("not connected")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
	defer cancel()
	name := "photo"
	if i := strings.Index(mimeType, "/"); i >= 0 && i < len(mimeType)-1 {
		name = "photo." + mimeType[i+1:]
	}
	media, err := cli.UploadMedia(ctx, data, name, mimeType)
	if err != nil || media == nil {
		return "{}", errors.New("could not upload photo")
	}
	conv := e.conversation(id)
	infos := []*gmproto.MessageInfo{}
	if strings.TrimSpace(caption) != "" {
		infos = append(infos, &gmproto.MessageInfo{
			Data: &gmproto.MessageInfo_MessageContent{MessageContent: &gmproto.MessageContent{Content: caption}},
		})
	}
	infos = append(infos, &gmproto.MessageInfo{Data: &gmproto.MessageInfo_MediaContent{MediaContent: media}})
	tmp := uuid.NewString()
	req := sendRequest(conv, id, tmp, infos[len(infos)-1])
	req.MessagePayload.MessageInfo = infos
	if _, err := cli.SendMessage(ctx, req); err != nil {
		return "{}", errors.New("could not send photo")
	}
	b, _ := json.Marshal(map[string]any{"id": tmp})
	return string(b), nil
}

func (e *Engine) MarkRead(conversationId, messageId string) error {
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return errors.New("not connected")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	return cli.MarkRead(ctx, strings.TrimSpace(conversationId), strings.TrimSpace(messageId))
}

func (e *Engine) ExportSessionJson() string {
	e.mu.Lock()
	auth := e.auth
	e.mu.Unlock()
	if auth == nil {
		return ""
	}
	b, err := json.Marshal(auth)
	if err != nil {
		return ""
	}
	return string(b)
}

func (e *Engine) Disconnect() {
	e.mu.Lock()
	cli := e.client
	e.client = nil
	e.mu.Unlock()
	if cli != nil {
		cli.Disconnect()
	}
}

func (e *Engine) Unpair() error {
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	err := cli.Unpair(ctx)
	e.Disconnect()
	e.mu.Lock()
	e.auth = nil
	e.mu.Unlock()
	if err != nil {
		return errors.New("could not unpair Google Messages")
	}
	return nil
}

func (e *Engine) Close() {
	e.Disconnect()
}

func (e *Engine) emit(m map[string]any) {
	if e.listener == nil {
		return
	}
	b, err := json.Marshal(m)
	if err == nil {
		e.listener.OnEvent(string(b))
	}
}
