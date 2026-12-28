// Package kllinkedin is an on-device LinkedIn messaging client built on
// linkedingo from mautrix/linkedin (AGPLv3). It signs in with the user's
// own session cookies. It stays disabled until tested.
// Never logs cookies or message bodies.
package kllinkedin

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
	"go.mau.fi/mautrix-linkedin/pkg/linkedingo"
)

type EventListener interface {
	OnEvent(eventJson string)
}

type Engine struct {
	mu       sync.Mutex
	client   *linkedingo.Client
	listener EventListener
	selfURN  string
}

func NewEngine(listener EventListener) *Engine {
	return &Engine{listener: listener}
}

func (e *Engine) SetProxy(proxyUrl string) error {
	// Proxy support is not wired yet. Refuse a proxy rather than silently going direct.
	if strings.TrimSpace(proxyUrl) != "" {
		return errors.New("proxy is not supported yet")
	}
	return nil
}

func (e *Engine) Connect(cookieHeader string) error {
	cookieHeader = strings.TrimSpace(cookieHeader)
	if cookieHeader == "" || !strings.Contains(cookieHeader, "li_at=") {
		return errors.New("missing LinkedIn session")
	}
	jar, err := linkedingo.NewJarFromCookieHeader(cookieHeader)
	if err != nil {
		return err
	}
	ctx := context.Background()
	cli := linkedingo.NewClient(ctx, linkedingo.URN{}, jar, "", "", "", linkedingo.Handlers{})
	profile, err := cli.GetCurrentUserProfile(ctx)
	if err != nil {
		return err
	}
	e.mu.Lock()
	e.client = cli
	e.selfURN = profile.MiniProfile.DashEntityURN.String()
	if e.selfURN == "" {
		e.selfURN = profile.MiniProfile.EntityURN.String()
	}
	e.mu.Unlock()
	return nil
}

func (e *Engine) ListChannelsJson(limit int64) (string, error) {
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "[]", errors.New("not connected")
	}
	page, err := cli.GetConversationsPage(context.Background(), "")
	if err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0)
	if page != nil {
		for _, conv := range page.Elements {
			id := conv.EntityURN.String()
			title := conv.Title
			if title == "" {
				title = id
			}
			out = append(out, map[string]any{
				"id":              id,
				"title":           title,
				"address":         id,
				"last_message_ms": conv.LastActivityAt.UnixMilli(),
				"is_group":        conv.GroupChat,
			})
			if limit > 0 && int64(len(out)) >= limit {
				break
			}
		}
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) ListHistoryJson(channelId string, limit int64) (string, error) {
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "[]", errors.New("not connected")
	}
	if limit <= 0 || limit > 50 {
		limit = 20
	}
	page, err := cli.GetMessagesBefore(context.Background(), linkedingo.NewURN(channelId), time.Now(), int(limit))
	if err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0)
	if page != nil {
		for i := len(page.Elements) - 1; i >= 0; i-- {
			m := page.Elements[i]
			out = append(out, map[string]any{
				"id":        m.EntityURN.String(),
				"chat_id":   channelId,
				"body":      m.Body.Text,
				"timestamp": m.DeliveredAt.UnixMilli(),
			})
		}
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) SendText(channelId, text string) (string, error) {
	e.mu.Lock()
	cli := e.client
	e.mu.Unlock()
	if cli == nil {
		return "", errors.New("not connected")
	}
	res, err := cli.SendMessage(context.Background(), linkedingo.NewURN(channelId), linkedingo.SendMessageBody{Text: text}, nil, uuid.NewString(), "")
	if err != nil {
		return "", err
	}
	id := ""
	if res != nil {
		id = res.Data.EntityURN.String()
	}
	b, _ := json.Marshal(map[string]any{"id": id})
	return string(b), nil
}

func (e *Engine) Disconnect() {
	e.mu.Lock()
	e.client = nil
	e.mu.Unlock()
}

func (e *Engine) Close() { e.Disconnect() }
