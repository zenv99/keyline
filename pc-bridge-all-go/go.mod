module klbridges

go 1.27.3

require (
	kldiscord v0.0.0
	klgmessages v0.0.0
	kllinkedin v0.0.0
	klmeta v0.0.0
	klslack v0.0.0
	klwhatsapp v0.0.0
	klx v0.0.0
)

require (
	filippo.io/edwards25519 v1.2.0 // indirect
	github.com/PuerkitoBio/goquery v1.14.0 // indirect
	github.com/andybalholm/brotli v1.2.4 // indirect
	github.com/andybalholm/cascadia v1.3.5 // indirect
	github.com/apache/thrift v0.25.0 // indirect
	github.com/armfazh/h2c-go-ref v0.0.0-20210215173008-07e12a6f8e0d // indirect
	github.com/armfazh/tozan-ecc v0.1.3 // indirect
	github.com/beeper/argo-go v1.1.2 // indirect
	github.com/beeper/poly1305 v0.0.0-20250815183548-d4eede7bbf3c // indirect
	github.com/bwmarrin/discordgo v0.27.0 // indirect
	github.com/bytemare/cryptotools v0.0.0-20210309005813-f9985b05742f // indirect
	github.com/bytemare/opaque v0.0.0-20210310201842-16a10d180656 // indirect
	github.com/bytemare/voprf v0.0.0-20210221170502-f0af88d24d16 // indirect
	github.com/coder/websocket v1.8.16 // indirect
	github.com/coreos/go-systemd/v22 v22.7.0 // indirect
	github.com/dustin/go-humanize v1.1.0 // indirect
	github.com/elliotchance/orderedmap/v3 v3.1.0 // indirect
	github.com/google/flatbuffers v25.12.19+incompatible // indirect
	github.com/google/go-querystring v1.2.0 // indirect
	github.com/google/uuid v1.6.0 // indirect
	github.com/gtank/ristretto255 v0.2.0 // indirect
	github.com/icholy/digest v1.2.0 // indirect
	github.com/imroc/req/v3 v3.56.0 // indirect
	github.com/klauspost/compress v1.20.0 // indirect
	github.com/kr/text v0.2.0 // indirect
	github.com/mattn/go-colorable v0.1.15 // indirect
	github.com/mattn/go-isatty v0.0.24 // indirect
	github.com/ncruces/go-strftime v1.1.0 // indirect
	github.com/openziti/secretstream v0.1.53 // indirect
	github.com/petermattis/goid v0.0.0-20261216001037-62aa10022a66 // indirect
	github.com/quic-go/qpack v0.6.0 // indirect
	github.com/quic-go/quic-go v0.64.1 // indirect
	github.com/refraction-networking/utls v1.8.2 // indirect
	github.com/remyoudompheng/bigfft v0.0.0-20230129092748-24d4a6f8daec // indirect
	github.com/rs/xid v1.6.0 // indirect
	github.com/rs/zerolog v1.35.1 // indirect
	github.com/tidwall/gjson v1.21.3 // indirect
	github.com/tidwall/match v1.2.0 // indirect
	github.com/tidwall/pretty v1.3.1 // indirect
	github.com/tidwall/sjson v1.2.12 // indirect
	github.com/vektah/gqlparser/v2 v2.5.27 // indirect
	github.com/vmihailenco/msgpack/v5 v5.2.0 // indirect
	github.com/vmihailenco/tagparser/v2 v2.0.0 // indirect
	github.com/yuin/goldmark v1.8.8 // indirect
	go.mau.fi/libsignal v0.2.3 // indirect
	go.mau.fi/mautrix-gmessages v0.2612.0 // indirect
	go.mau.fi/mautrix-linkedin v0.0.0 // indirect
	go.mau.fi/mautrix-meta v0.2612.0 // indirect
	go.mau.fi/mautrix-twitter v0.0.0-00010101000000-000000000000 // indirect
	go.mau.fi/util v0.12.0 // indirect
	go.mau.fi/whatsmeow v0.0.0-20261216173742-6986d8707c02 // indirect
	go.mau.fi/zeroconfig v0.2.0 // indirect
	golang.org/x/crypto v0.62.0 // indirect
	golang.org/x/exp v0.0.0-20261214193729-c46b427933ef // indirect
	golang.org/x/mobile v0.0.0-20261210021432-8278c22f72ca // indirect
	golang.org/x/net v0.65.0 // indirect
	golang.org/x/sync v0.25.0 // indirect
	golang.org/x/sys v0.51.0 // indirect
	golang.org/x/text v0.45.0 // indirect
	google.golang.org/protobuf v1.36.12 // indirect
	gopkg.in/natefinch/lumberjack.v2 v2.2.1 // indirect
	gopkg.in/yaml.v3 v3.0.1 // indirect
	maunium.net/go/mautrix v0.34.0 // indirect
	modernc.org/libc v1.80.1 // indirect
	modernc.org/mathutil v1.7.1 // indirect
	modernc.org/memory v1.12.1 // indirect
	modernc.org/sqlite v1.64.0 // indirect
)

replace klwhatsapp => ../pc-bridge-whatsapp-go

replace klmeta => ../pc-bridge-meta-go

replace klgmessages => ../pc-bridge-gmessages-go

replace klslack => ../pc-bridge-slack-go

// Same replacement mautrix-meta needs: upstream req v3.56.0 does not build against quic-go v0.64.1.
replace github.com/imroc/req/v3 => github.com/beeper/req/v3 v3.0.0-20261112020631-42bebc180e13

replace klx => ../pc-bridge-x-go

replace kldiscord => ../pc-bridge-discord-go

replace kllinkedin => ../pc-bridge-linkedin-go

replace go.mau.fi/mautrix-twitter => /var/tmp/kl-bridge-research/twitter

replace go.mau.fi/mautrix-linkedin => /var/tmp/kl-bridge-research/linkedin

replace github.com/bwmarrin/discordgo => github.com/beeper/discordgo v0.0.0-20261223003057-254c365ffed5
