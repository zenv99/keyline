// Package klx is an on-device X direct-message client built on twittermeow
// from mautrix/twitter (AGPLv3). It signs in with the user's own session cookies.
// It covers legacy (unencrypted) direct messages. X Chat encrypted messages are
// not read or sent here. It stays disabled until tested.
// Never logs cookies or message bodies.
package klx

import (
	"context"
	"encoding/json"
	"errors"
	"strconv"
	"strings"
	"sync"

	"github.com/rs/zerolog"
	"go.mau.fi/mautrix-twitter/pkg/twittermeow"
	"go.mau.fi/mautrix-twitter/pkg/twittermeow/cookies"
	"go.mau.fi/mautrix-twitter/pkg/twittermeow/crypto"
	"go.mau.fi/mautrix-twitter/pkg/twittermeow/data/payload"
	"go.mau.fi/mautrix-twitter/pkg/twittermeow/data/types"
)

type EventListener interface {
	OnEvent(eventJson string)
}

type Engine struct {
	mu       sync.Mutex
	client   *twittermeow.Client
	listener EventListener
	proxyURL string
	selfID   string
}

func NewEngine(listener EventListener) *Engine {
	return &Engine{listener: listener}
}

func (e *Engine) SetProxy(proxyUrl string) error {
	trimmed := strings.TrimSpace(proxyUrl)
	e.mu.Lock()
	defer e.mu.Unlock()
	e.proxyURL = trimmed
	if e.client != nil && trimmed != "" {
		return e.client.SetProxy(trimmed)
	}
	return nil
}

func (e *Engine) Connect(cookieHeader string) error {
	cookieHeader = strings.TrimSpace(cookieHeader)
	if cookieHeader == "" || !strings.Contains(cookieHeader, "auth_token=") || !strings.Contains(cookieHeader, "ct0=") {
		return errors.New("missing X session")
	}
	jar := cookies.NewCookiesFromString(cookieHeader)
	cli := twittermeow.NewClient(jar, &crypto.NoOpKeyStore{}, zerolog.Nop())
	e.mu.Lock()
	proxy := e.proxyURL
	e.mu.Unlock()
	if proxy != "" {
		if err := cli.SetProxy(proxy); err != nil {
			return err
		}
	}
	profile, err := cli.LoadMessagesPage(context.Background())
	if err != nil {
		return err
	}
	if !cli.IsLoggedIn() {
		return errors.New("X session was not accepted")
	}
	e.mu.Lock()
	e.client = cli
	e.selfID = profile.ID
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
	inbox, err := cli.GetInitialInboxState(context.Background(), &payload.DMRequestQuery{
		IncludeConversationInfo: true,
		Count:                   50,
	})
	if err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0)
	if inbox != nil && inbox.InboxInitialState != nil {
		for id, conv := range inbox.InboxInitialState.Conversations {
			if conv == nil {
				continue
			}
			title := conv.Name
			if title == "" {
				title = id
			}
			ts, _ := strconv.ParseInt(conv.SortTimestamp, 10, 64)
			out = append(out, map[string]any{
				"id":              id,
				"title":           title,
				"address":         id,
				"last_message_ms": ts,
				"is_group":        len(conv.Participants) > 2,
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
	self := e.selfID
	e.mu.Unlock()
	if cli == nil {
		return "[]", errors.New("not connected")
	}
	if limit <= 0 || limit > 50 {
		limit = 20
	}
	page, err := cli.FetchConversationContext(context.Background(), channelId, &payload.DMRequestQuery{Count: int(limit)}, "")
	if err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0)
	if page != nil && page.ConversationTimeline != nil {
		entries := page.ConversationTimeline.Entries
		for i := len(entries) - 1; i >= 0; i-- {
			ev, _, perr := entries[i].Parse()
			if perr != nil {
				continue
			}
			msg, ok := ev.(*types.Message)
			if !ok || msg == nil {
				continue
			}
			ts, _ := strconv.ParseInt(msg.Time, 10, 64)
			out = append(out, map[string]any{
				"id":        msg.ID,
				"chat_id":   channelId,
				"sender":    msg.MessageData.SenderID,
				"body":      msg.MessageData.Text,
				"timestamp": ts,
				"from_me":   msg.MessageData.SenderID != "" && msg.MessageData.SenderID == self,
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
	if strings.TrimSpace(text) == "" {
		return "", errors.New("empty message")
	}
	res, err := cli.SendDirectMessage(context.Background(), &payload.SendDirectMessagePayload{
		ConversationID: channelId,
		Text:           text,
	})
	if err != nil {
		return "", err
	}
	id := ""
	if res != nil {
		for _, entry := range res.Entries {
			ev, _, perr := entry.Parse()
			if perr != nil {
				continue
			}
			if msg, ok := ev.(*types.Message); ok && msg != nil {
				id = msg.ID
				break
			}
		}
	}
	b, _ := json.Marshal(map[string]any{"id": id})
	return string(b), nil
}

func (e *Engine) Disconnect() {
	e.mu.Lock()
	e.client = nil
	e.selfID = ""
	e.mu.Unlock()
}

func (e *Engine) Close() { e.Disconnect() }
