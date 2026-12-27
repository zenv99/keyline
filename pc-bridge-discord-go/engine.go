// Package kldiscord is an on-device Discord direct-message client built on
// discordgo, the library used by mautrix/discord (AGPLv3).
// It uses the signed-in user's own token. Discord treats automated user
// accounts as self-bots, so this bridge stays disabled until that is reviewed.
// Never logs the token or message bodies.
package kldiscord

import (
	"encoding/json"
	"errors"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/bwmarrin/discordgo"
)

type EventListener interface {
	OnEvent(eventJson string)
}

type Engine struct {
	mu       sync.Mutex
	session  *discordgo.Session
	listener EventListener
	proxyURL string
	selfID   string
}

func NewEngine(listener EventListener) *Engine {
	return &Engine{listener: listener}
}

func (e *Engine) SetProxy(proxyUrl string) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	e.proxyURL = strings.TrimSpace(proxyUrl)
	return nil
}

func (e *Engine) Connect(token string) error {
	token = strings.TrimSpace(token)
	if token == "" {
		return errors.New("missing token")
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.session != nil {
		_ = e.session.Close()
		e.session = nil
	}
	s, err := discordgo.New(token)
	if err != nil {
		return err
	}
	if e.proxyURL != "" {
		u, err := url.Parse(e.proxyURL)
		if err != nil {
			return err
		}
		tr := &http.Transport{Proxy: http.ProxyURL(u)}
		client := &http.Client{Transport: tr, Timeout: 30 * time.Second}
		s.Client = client
		// The gateway websocket must use the same proxy. Otherwise it would go direct.
		s.GatewayHTTPClient = client
	}
	s.AddHandler(func(_ *discordgo.Session, m *discordgo.MessageCreate) {
		if m == nil || m.Message == nil || e.listener == nil {
			return
		}
		if m.GuildID != "" {
			return
		}
		b, _ := json.Marshal(map[string]any{
			"type":      "message",
			"id":        m.ID,
			"chat_id":   m.ChannelID,
			"sender":    senderName(m.Author),
			"body":      m.Content,
			"timestamp": m.Timestamp.UnixMilli(),
			"from_me":   m.Author != nil && m.Author.ID == e.selfID,
		})
		e.listener.OnEvent(string(b))
	})
	if err := s.Open(); err != nil {
		return err
	}
	if s.State != nil && s.State.User != nil {
		e.selfID = s.State.User.ID
	}
	e.session = s
	return nil
}

func senderName(u *discordgo.User) string {
	if u == nil {
		return ""
	}
	if u.GlobalName != "" {
		return u.GlobalName
	}
	return u.Username
}

func (e *Engine) ListChannelsJson(limit int64) (string, error) {
	e.mu.Lock()
	s := e.session
	e.mu.Unlock()
	if s == nil {
		return "[]", errors.New("not connected")
	}
	channels, err := s.UserChannels()
	if err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0, len(channels))
	for _, ch := range channels {
		if ch == nil {
			continue
		}
		if ch.Type != discordgo.ChannelTypeDM && ch.Type != discordgo.ChannelTypeGroupDM {
			continue
		}
		title := ch.Name
		if title == "" && len(ch.Recipients) > 0 {
			names := make([]string, 0, len(ch.Recipients))
			for _, r := range ch.Recipients {
				names = append(names, senderName(r))
			}
			title = strings.Join(names, ", ")
		}
		out = append(out, map[string]any{
			"id":       ch.ID,
			"title":    title,
			"address":  ch.ID,
			"is_group": ch.Type == discordgo.ChannelTypeGroupDM,
		})
		if limit > 0 && int64(len(out)) >= limit {
			break
		}
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) ListHistoryJson(channelId string, limit int64) (string, error) {
	e.mu.Lock()
	s := e.session
	e.mu.Unlock()
	if s == nil {
		return "[]", errors.New("not connected")
	}
	if limit <= 0 || limit > 100 {
		limit = 50
	}
	msgs, err := s.ChannelMessages(channelId, int(limit), "", "", "")
	if err != nil {
		return "[]", err
	}
	out := make([]map[string]any, 0, len(msgs))
	for i := len(msgs) - 1; i >= 0; i-- {
		m := msgs[i]
		if m == nil {
			continue
		}
		out = append(out, map[string]any{
			"id":        m.ID,
			"chat_id":   m.ChannelID,
			"sender":    senderName(m.Author),
			"body":      m.Content,
			"timestamp": m.Timestamp.UnixMilli(),
			"from_me":   m.Author != nil && m.Author.ID == e.selfID,
		})
	}
	b, _ := json.Marshal(out)
	return string(b), nil
}

func (e *Engine) SendText(channelId, text string) (string, error) {
	e.mu.Lock()
	s := e.session
	e.mu.Unlock()
	if s == nil {
		return "", errors.New("not connected")
	}
	m, err := s.ChannelMessageSend(channelId, text)
	if err != nil {
		return "", err
	}
	b, _ := json.Marshal(map[string]any{"id": m.ID})
	return string(b), nil
}

func (e *Engine) Disconnect() {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.session != nil {
		_ = e.session.Close()
		e.session = nil
	}
}

func (e *Engine) Close() { e.Disconnect() }
