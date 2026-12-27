package klmeta

import (
	"path"
	"strings"

	"go.mau.fi/mautrix-meta/pkg/messagix/httpclient"
	"go.mau.fi/mautrix-meta/pkg/messagix/socket"
	"go.mau.fi/mautrix-meta/pkg/messagix/table"
)

type socketFetchMessages struct{ key int64 }

func (s *socketFetchMessages) task() socket.Task {
	return &socket.FetchMessagesTask{
		ThreadKey:            s.key,
		Direction:            0,
		ReferenceTimestampMs: 0,
		SyncGroup:            1,
	}
}

type sendTextTask struct {
	thread int64
	otid   int64
	text   string
}

func (s *sendTextTask) task() socket.Task {
	return &socket.SendMessageTask{
		ThreadId:         s.thread,
		Otid:             s.otid,
		Source:           table.MESSENGER_INBOX_IN_THREAD,
		InitiatingSource: table.FACEBOOK_INBOX,
		SendType:         table.TEXT,
		SyncGroup:        1,
		Text:             s.text,
	}
}

func newMediaTask(thread, otid, attachmentID int64, caption string) socket.Task {
	return &socket.SendMessageTask{
		ThreadId:         thread,
		Otid:             otid,
		Source:           table.MESSENGER_INBOX_IN_THREAD,
		InitiatingSource: table.FACEBOOK_INBOX,
		SendType:         table.MEDIA,
		SyncGroup:        1,
		AttachmentFBIds:  []int64{attachmentID},
		Text:             caption,
	}
}

func newMarkReadTask(thread, watermarkMs int64) socket.Task {
	return &socket.ThreadMarkReadTask{
		ThreadId:            thread,
		LastReadWatermarkTs: watermarkMs,
		SyncGroup:           1,
	}
}

type mercuryUpload struct {
	data []byte
	mime string
}

func (m *mercuryUpload) media() *httpclient.MercuryUploadMedia {
	ext := "jpg"
	if i := strings.Index(m.mime, "/"); i >= 0 && i < len(m.mime)-1 {
		ext = path.Base(m.mime[i+1:])
	}
	return &httpclient.MercuryUploadMedia{
		Filename:  "photo." + ext,
		MimeType:  m.mime,
		MediaData: m.data,
	}
}
