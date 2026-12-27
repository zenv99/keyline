// Package klmeta is a gomobile-bindable on-device client for Facebook Messenger and Instagram
// direct messages, built on mautrix/meta's messagix library (AGPLv3, https://github.com/mautrix/meta).
// It runs entirely on the phone: no KeyLine relay server sees cookies or messages.
// Optional SOCKS5 (Tor) proxy applies to HTTP and the realtime socket.
// Never logs cookies, tokens, or message bodies.
package klmeta

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"
	"github.com/rs/zerolog"
	"go.mau.fi/mautrix-meta/pkg/messagix"
	"go.mau.fi/mautrix-meta/pkg/messagix/dgw"
	"go.mau.fi/mautrix-meta/pkg/messagix/cookies"
	"go.mau.fi/mautrix-meta/pkg/messagix/methods"
	"go.mau.fi/mautrix-meta/pkg/messagix/socket"
	"go.mau.fi/mautrix-meta/pkg/messagix/table"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
	"go.mau.fi/util/exhttp"
)

// EventListener receives JSON events:
//
//	{"type":"connected","display_name":"..."}
//	{"type":"message","chat_id":"...","id":"...","sender":"...","body":"...","timestamp_ms":0,"is_from_me":false}
//	{"type":"logged_out"}
//	{"type":"error","message":"..."}
type EventListener interface {
	OnEvent(eventJson string)
}

type threadInfo struct {
	key        int64
	title      string
	snippet    string
	lastMs     int64
	isGroup    bool
	unread     int
}

type Engine struct {
	mu        sync.Mutex
	listener  EventListener
	proxyURL  string
	client    *messagix.Client
	platform  string
	selfID    int64
	selfName  string
	threads   map[int64]*threadInfo
	contacts  map[int64]string
	messages  map[int64][]map[string]any
	seenMsg   map[string]struct{}
	connected chan struct{}
	closed    bool
}

func NewEngine(listener EventListener) *Engine {
	return &Engine{
		listener: listener,
		threads:  map[int64]*threadInfo{},
		contacts: map[int64]string{},
		messages: map[int64][]map[string]any{},
		seenMsg:  map[string]struct{}{},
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

func platformFor(name string) (types.Platform, error) {
	switch strings.ToLower(strings.TrimSpace(name)) {
	case "messenger", "facebook":
		return types.Messenger, nil
	case "instagram":
		return types.Instagram, nil
	}
	return types.Unset, errors.New("unknown Meta platform")
}

// parseCookies accepts a JSON object of cookie name -> value, e.g. {"c_user":"...","xs":"...","datr":"..."}.
func parseCookies(platform types.Platform, raw string) (*cookies.Cookies, error) {
	vals := map[string]string{}
	if err := json.Unmarshal([]byte(strings.TrimSpace(raw)), &vals); err != nil {
		return nil, errors.New("cookies must be a JSON object")
	}
	c := &cookies.Cookies{Platform: platform}
	conv := map[cookies.MetaCookieName]string{}
	for k, v := range vals {
		conv[cookies.MetaCookieName(strings.TrimSpace(k))] = v
	}
	c.UpdateValues(conv)
	if !c.IsLoggedIn() {
		return nil, errors.New("missing login cookies")
	}
	return c, nil
}

// Connect signs in with saved browser cookies and starts the realtime socket.
func (e *Engine) Connect(platform, cookiesJson string) error {
	plat, err := platformFor(platform)
	if err != nil {
		return err
	}
	cook, err := parseCookies(plat, cookiesJson)
	if err != nil {
		return err
	}
	e.Disconnect()

	e.mu.Lock()
	proxy := e.proxyURL
	e.platform = strings.ToLower(strings.TrimSpace(platform))
	e.threads = map[int64]*threadInfo{}
	e.contacts = map[int64]string{}
	e.messages = map[int64][]map[string]any{}
	e.seenMsg = map[string]struct{}{}
	e.connected = make(chan struct{})
	connected := e.connected
	e.mu.Unlock()

	settings := exhttp.SensibleClientSettings
	if proxy != "" {
		settings, err = settings.WithProxy(proxy)
		if err != nil {
			return errors.New("invalid proxy URL")
		}
	}
	cli := messagix.NewClient(cook, zerolog.Nop(), &messagix.Config{ClientSettings: settings})
	if proxy != "" {
		if err := cli.GetHTTP().SetProxy(proxy); err != nil {
			return errors.New("invalid proxy URL")
		}
	}
	cli.SetEventHandler(func(ctx context.Context, evt any) { e.handleEvent(cli, evt) })

	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	user, tbl, err := cli.LoadMessagesPage(ctx)
	if err != nil {
		return fmt.Errorf("could not sign in to %s", platform)
	}
	e.mu.Lock()
	e.client = cli
	e.closed = false
	if user != nil {
		e.selfID = user.GetFBID()
		e.selfName = user.GetName()
		if e.selfID == 0 {
			e.selfID = cook.GetUserID()
		}
	}
	e.mu.Unlock()
	if tbl != nil {
		e.ingestTable(tbl, false)
	}
	if err := cli.Connect(context.Background()); err != nil {
		return fmt.Errorf("could not connect to %s", platform)
	}
	select {
	case <-connected:
	case <-time.After(30 * time.Second):
		// Socket still connecting; inbox data from the page load is usable.
	}
	e.mu.Lock()
	name := e.selfName
	e.mu.Unlock()
	e.emit(map[string]any{"type": "connected", "display_name": name})
	return nil
}

func (e *Engine) handleEvent(cli *messagix.Client, evt any) {
	e.mu.Lock()
	current := e.client == cli || e.client == nil
	e.mu.Unlock()
	if !current {
		return
	}
	switch v := evt.(type) {
	case *table.LSTable:
		e.ingestTable(v, true)
	case *messagix.ConnectedEvent, *messagix.ReconnectedEvent:
		e.mu.Lock()
		if e.connected != nil {
			select {
			case <-e.connected:
			default:
				close(e.connected)
			}
		}
		e.mu.Unlock()
	case *messagix.PermanentErrorEvent:
		if v != nil && (errors.Is(v.Err, dgw.ErrUnauthorized) || websocket.CloseStatus(v.Err) == dgw.CloseStatusUnauthorized) {
			e.emit(map[string]any{"type": "logged_out"})
			return
		}
		e.emit(map[string]any{"type": "error", "message": "Connection lost. Sign in again if this keeps happening."})
	}
}

func (e *Engine) ingestTable(tbl *table.LSTable, live bool) {
	if tbl == nil {
		return
	}
	var outgoing []map[string]any
	e.mu.Lock()
	for _, c := range tbl.LSDeleteThenInsertContact {
		if c != nil && c.Name != "" {
			e.contacts[c.Id] = c.Name
		}
	}
	threads := append([]*table.LSDeleteThenInsertThread{}, tbl.LSDeleteThenInsertThread...)
	for _, t := range threads {
		if t == nil || t.ThreadKey == 0 {
			continue
		}
		info := e.threads[t.ThreadKey]
		if info == nil {
			info = &threadInfo{key: t.ThreadKey}
			e.threads[t.ThreadKey] = info
		}
		if t.ThreadName != "" {
			info.title = t.ThreadName
		}
		info.snippet = t.Snippet
		if t.LastActivityTimestampMs > info.lastMs {
			info.lastMs = t.LastActivityTimestampMs
		}
		info.isGroup = !t.ThreadType.IsOneToOne()
	}
	addMsg := func(threadKey, senderID, ts int64, id, text string) {
		if threadKey == 0 || id == "" {
			return
		}
		if _, dup := e.seenMsg[id]; dup {
			return
		}
		e.seenMsg[id] = struct{}{}
		fromMe := e.selfID != 0 && senderID == e.selfID
		sender := e.contacts[senderID]
		if fromMe {
			sender = "You"
		}
		m := map[string]any{
			"id":           id,
			"chat_id":      strconv.FormatInt(threadKey, 10),
			"sender":       sender,
			"body":         text,
			"timestamp_ms": ts,
			"is_from_me":   fromMe,
		}
		e.messages[threadKey] = append(e.messages[threadKey], m)
		if info := e.threads[threadKey]; info != nil && ts >= info.lastMs {
			info.lastMs = ts
			if text != "" {
				info.snippet = text
			}
		}
		if live {
			ev := map[string]any{"type": "message"}
			for k, v := range m {
				ev[k] = v
			}
			outgoing = append(outgoing, ev)
		}
	}
	for _, m := range tbl.LSInsertMessage {
		if m != nil {
			addMsg(m.ThreadKey, m.SenderId, m.TimestampMs, m.MessageId, m.Text)
		}
	}
	for _, m := range tbl.LSUpsertMessage {
		if m != nil {
			addMsg(m.ThreadKey, m.SenderId, m.TimestampMs, m.MessageId, m.Text)
		}
	}
	for _, m := range tbl.LSDeleteThenInsertMessage {
		if m != nil {
			addMsg(m.ThreadKey, m.SenderId, m.TimestampMs, m.MessageId, m.Text)
		}
	}
	e.mu.Unlock()
	for _, ev := range outgoing {
		e.emit(ev)
	}
}

func (e *Engine) ExportCookiesJson() string {
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return ""
	}
	b, err := json.Marshal(cli.GetCookies())
	if err != nil {
		return ""
	}
	return string(b)
}

func (e *Engine) ListThreadsJson(limit int64) (string, error) {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.client == nil {
		return "[]", errors.New("not connected")
	}
	list := make([]*threadInfo, 0, len(e.threads))
	for _, t := range e.threads {
		list = append(list, t)
	}
	sort.Slice(list, func(i, j int) bool { return list[i].lastMs > list[j].lastMs })
	if limit > 0 && int64(len(list)) > limit {
		list = list[:limit]
	}
	out := make([]map[string]any, 0, len(list))
	for _, t := range list {
		id := strconv.FormatInt(t.key, 10)
		title := t.title
		if title == "" {
			title = e.contacts[t.key]
		}
		if title == "" {
			title = id
		}
		out = append(out, map[string]any{
			"id":           id,
			"title":        title,
			"address":      id,
			"last_message": t.snippet,
			"last_message_ms": t.lastMs,
			"unread_count": t.unread,
			"is_group":     t.isGroup,
		})
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) ListMessagesJson(threadId string, limit int64) (string, error) {
	key, err := strconv.ParseInt(strings.TrimSpace(threadId), 10, 64)
	if err != nil {
		return "[]", errors.New("invalid thread id")
	}
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "[]", errors.New("not connected")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	if tbl, err := executeTasks(cli, ctx, (&socketFetchMessages{key: key}).task()); err == nil && tbl != nil {
		e.ingestTable(tbl, false)
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	msgs := append([]map[string]any{}, e.messages[key]...)
	sort.SliceStable(msgs, func(i, j int) bool {
		a, _ := msgs[i]["timestamp_ms"].(int64)
		b, _ := msgs[j]["timestamp_ms"].(int64)
		return a < b
	})
	if limit > 0 && int64(len(msgs)) > limit {
		msgs = msgs[len(msgs)-int(limit):]
	}
	b, _ := json.Marshal(msgs)
	return string(b), nil
}

func (e *Engine) SendText(threadId, text string) (string, error) {
	key, err := strconv.ParseInt(strings.TrimSpace(threadId), 10, 64)
	if err != nil {
		return "{}", errors.New("invalid thread id")
	}
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "{}", errors.New("not connected")
	}
	otid := methods.GenerateEpochID()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	tbl, err := executeTasks(cli, ctx, (&sendTextTask{thread: key, otid: otid, text: text}).task())
	if err != nil {
		return "{}", errors.New("could not send message")
	}
	id := strconv.FormatInt(otid, 10)
	if tbl != nil {
		for _, r := range tbl.LSReplaceOptimsiticMessage {
			if r != nil && r.OfflineThreadingId == id && r.MessageId != "" {
				id = r.MessageId
			}
		}
		e.ingestTable(tbl, false)
	}
	b, _ := json.Marshal(map[string]any{"id": id})
	return string(b), nil
}

func (e *Engine) SendImage(threadId string, data []byte, mimeType, caption string) (string, error) {
	key, err := strconv.ParseInt(strings.TrimSpace(threadId), 10, 64)
	if err != nil {
		return "{}", errors.New("invalid thread id")
	}
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "{}", errors.New("not connected")
	}
	if len(data) == 0 {
		return "{}", errors.New("empty image")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
	defer cancel()
	resp, err := cli.GetHTTP().SendMercuryUploadRequest(ctx, key, (&mercuryUpload{data: data, mime: mimeType}).media())
	if err != nil || resp == nil || resp.Payload.RealMetadata == nil {
		return "{}", errors.New("could not upload photo")
	}
	fbID := resp.Payload.RealMetadata.GetFbId()
	if fbID == 0 {
		return "{}", errors.New("could not upload photo")
	}
	otid := methods.GenerateEpochID()
	tbl, err := executeTasks(cli, ctx, newMediaTask(key, otid, fbID, caption))
	if err != nil {
		return "{}", errors.New("could not send photo")
	}
	id := strconv.FormatInt(otid, 10)
	if tbl != nil {
		e.ingestTable(tbl, false)
	}
	b, _ := json.Marshal(map[string]any{"id": id})
	return string(b), nil
}

func (e *Engine) MarkRead(threadId, messageId string) error {
	key, err := strconv.ParseInt(strings.TrimSpace(threadId), 10, 64)
	if err != nil {
		return errors.New("invalid thread id")
	}
	e.mu.Lock()
	cli := e.client
	watermark := int64(0)
	for _, m := range e.messages[key] {
		if ts, ok := m["timestamp_ms"].(int64); ok && ts > watermark {
			watermark = ts
		}
	}
	e.mu.Unlock()
	if cli == nil {
		return errors.New("not connected")
	}
	if watermark == 0 {
		watermark = time.Now().UnixMilli()
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	_, err = executeTasks(cli, ctx, newMarkReadTask(key, watermark))
	return err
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

func (e *Engine) Close() {
	e.Disconnect()
	e.mu.Lock()
	e.closed = true
	e.mu.Unlock()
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

// executeTasks calls messagix.Client.ExecuteTasks and turns a library panic (for example
// an incompletely initialized client) into an error, so the app process is not killed.
func executeTasks(cli *messagix.Client, ctx context.Context, tasks ...socket.Task) (tbl *table.LSTable, err error) {
	defer func() {
		if recover() != nil {
			tbl, err = nil, errors.New("connection not ready")
		}
	}()
	return cli.ExecuteTasks(ctx, tasks...)
}
