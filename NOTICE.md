# Notice

Based on SimpleX Chat, copyright SimpleX Chat Ltd, licensed AGPLv3. Not affiliated with or endorsed by SimpleX Chat Ltd.

KeyLine is a modified version of the SimpleX Chat app and its core (src/simplex-chat). The licence is in LICENSE (GNU AGPL v3). As AGPL section 13 requires, the complete corresponding source of each released KeyLine version is available.

## Upstream

- Upstream project: https://github.com/simplex-chat/simplex-chat
- Upstream base version: SimpleX Chat **v7.1.4** (tag [`v7.1.4`](https://github.com/simplex-chat/simplex-chat/tree/v7.1.4), commit `62ea5dc4afb73a0256ba0088f0ae85be750afc99`)
- Chat core: SimpleX Chat **v7.1.6** (tag [`v7.1.6`](https://github.com/simplex-chat/simplex-chat/tree/v7.1.6), commit `f01bfa84e2963e5218639406bbeddded5682a521`; simplexmq 7.1.1.1). The official v7.1.7 Android release (tag [`v7.1.7`](https://github.com/simplex-chat/simplex-chat/tree/v7.1.7), commit `8a2524bc8fd621ac9ee3912b566a596ecadb1470`) ships the same `libsimplex.so` (core 7.1.6.0, byte-identical), so KeyLine's library is unchanged; KeyLine takes v7.1.7's StrongBox key fallback (`Cryptor.android.kt`) and its `cabal.project` zstd stanza. The app code is still based on v7.1.4.
- Upstream copyright: Copyright (c) SimpleX Chat Ltd and contributors
- Upstream license: GNU Affero General Public License v3.0 (see `src/simplex-chat/LICENSE`)

KeyLine's modifications are also licensed under the GNU Affero General Public License v3.0 (see `LICENSE`).
KeyLine is an independent project. It is not affiliated with, sponsored by, or endorsed by SimpleX Chat Ltd.
"SimpleX" and "SimpleX Chat" are names of SimpleX Chat Ltd and are used here only to identify the upstream
project, as the license requires. All copyright and license notices in upstream files are kept unchanged.
The upstream files KeyLine added or modified are listed in `MODIFIED-FILES.md`.

## Chat-core native library

KeyLine does not recompile the Haskell chat core. The APK ships `libsimplex.so` and `libsupport.so` taken
from the official SimpleX Chat v7.1.6 Android release. `libsupport.so` is unchanged. `libsimplex.so` has
same-length display strings replaced by `tools/patch-libsimplex.py`. The source for this library is the
upstream SimpleX Chat v7.1.6 core (included under `src/simplex-chat/src/`, `src/simplex-chat/packages/`
and `src/simplex-chat/simplex-chat.cabal`) plus those string changes. See `BUILDING.md`.

## Third-party code in Phone Link (built-in JMP)

Only in builds with Phone Link (`-Pkeyline.phonelink=true`), under `pc-android/src/phonelink/`:

- **Conversations / Cheogram Android** (GNU GPL v3 or later). The Jingle RTP code in
  `pc-android/src/phonelink/kotlin/pc/android/phonelink/jmp/call/` (`JingleRtp.kt`, `JmpCall.kt`) is a Kotlin port of
  Conversations' `eu.siacs.conversations.xmpp.jingle` classes (`SessionDescription`, `RtpContentMap`, `RtpDescription`,
  `IceUdpTransportInfo`, `Group`, `JingleRtpConnection`, `JingleConnectionManager`) as shipped in Cheogram Android
  (https://git.singpolyma.net/cheogram-android, commit `fb099f9bba8b75f46bff2b1f8330e3de0bffbbc10`; Conversations upstream
  https://codeberg.org/iNPUTmice/Conversations). Copyright Daniel Gultsch and the Conversations contributors; Cheogram changes
  copyright Soprani.ca, Stephen Paul Weber and the Cheogram contributors. Each ported file carries the GPL v3 notice. GPL v3 and
  AGPL v3 section 13 allow combining the two; the combined work is distributed under the AGPL v3 with that code's GPL v3 terms kept.
- **Smack 4.5** (Ignite Realtime, Apache License 2.0): XMPP stream for JMP texts, forms and call signalling (`smack-tcp`,
  `smack-android`, with jxmpp and MiniDNS, Apache License 2.0).
- **Material Icons** (Google, Apache License 2.0): path data for the call-screen icons in `JmpCallScreen.kt`.

WebRTC for JMP calls is the system WebView's (the same engine KeyLine's own calls use); no WebRTC library is added.

## Third-party code in Bridges (WhatsApp)

Only in builds with the WhatsApp bridge (`-Pkeyline.whatsappBridge=true`, default when `pc-android/libs/klwhatsapp.aar` is present), under `pc-bridge-whatsapp-go/` and `pc-android/src/bridges/`:

- **whatsmeow** (Mozilla Public License 2.0, https://go.mau.fi/whatsmeow). Copyright Tulir Asokan and the whatsmeow / Beeper contributors. Used on-device via `gomobile bind` as an unmodified Go library to implement the WhatsApp Web multi-device protocol with no KeyLine server. MPL-2.0 source for the wrapper is in `pc-bridge-whatsapp-go/` and upstream whatsmeow source is at https://github.com/tulir/whatsmeow.
- **modernc.org/sqlite** (BSD-3-Clause, https://modernc.org/sqlite). Pure-Go SQLite driver used for whatsmeow's local session database, which KeyLine encrypts at rest inside `EncryptedBridgeStore`.

- **presage / presage-store-sqlite** (GNU AGPL v3.0 only, https://github.com/whisperfish/presage). Copyright Whisperfish contributors. Used on-device via JNI (`pc-bridge-signal-rs/`) only when built with `-Pkeyline.signalBridge=true`, with bundled SQLCipher (BSD-3-Clause) for encrypted-at-rest session storage.

## Third-party logos on the Bridges screen

These logos only identify the connected services. All trademarks belong to their respective owners. KeyLine is not affiliated with or endorsed by them.
Simple Icons CC0-1.0: https://creativecommons.org/publicdomain/zero/1.0/

- iMessage (via BlueBubbles): kl_bridge_imessage.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/imessage.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://www.apple.com/legal/intellectual-property/guidelinesfor3rdparties.html.
- WhatsApp: kl_bridge_whatsapp.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/whatsapp.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://about.meta.com/brand/resources/whatsapp/whatsapp-brand.
- Signal: kl_bridge_signal.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/signal.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://signal.org/brand/.
- Telegram: kl_bridge_telegram.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/telegram.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://telegram.org/press.
- Messenger: kl_bridge_messenger.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/messenger.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://about.meta.com/brand/resources/facebook/messenger-icon.
- Instagram: kl_bridge_instagram.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/instagram.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://about.meta.com/brand/resources/instagram.
- Google Messages: kl_bridge_googlemessages.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/googlemessages.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://about.google/brand-resource-center/brand-elements/#product-icons.
- X: kl_bridge_x.xml, kl_bridge_x_white.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/x.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://about.x.com/assets/x/brand-toolkit/x-brand-guidelines.pdf.
- Discord: kl_bridge_discord.xml. Source: https://github.com/simple-icons/simple-icons/blob/16.42.0/icons/discord.svg. License: CC0-1.0 (Simple Icons); trademark rights remain with the owner. Brand rules: https://discord.com/branding.
- MeshCore: kl_bridge_meshcore.xml. Source: https://github.com/meshcore-dev/MeshCore/blob/main/logo/meshcore.svg. License: MIT, Copyright (c) 2025 Scott Powell / rippleradios.com.
- Slack: neutral monogram S created for KeyLine, AGPL-3.0. No brand logo included. Brand rules: https://slack.com/terms-of-service/slack-brand.
- LinkedIn: neutral monogram L created for KeyLine, AGPL-3.0. No brand logo included. Brand rules: https://brand.linkedin.com/in-logo.

The MeshCore license is in third-party/meshcore/LICENSE. See [LOGOS.md](LOGOS.md).

## Not included

Not part of the shipped APK and not in this tree: signing keys and signing configuration, local machine
settings, websites, internal documents and tools, and upstream directories the Android app does not use
(iOS app, website, blog, documentation, store metadata, media). Those upstream directories are available
from the upstream repository.
