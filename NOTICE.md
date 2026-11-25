# Notice

Keyline is a modified version of **SimpleX Chat** for Android.

- Upstream project: https://github.com/simplex-chat/simplex-chat
- Upstream base version: SimpleX Chat **v7.1.4** (tag [`v7.1.4`](https://github.com/simplex-chat/simplex-chat/tree/v7.1.4), commit `62ea5dc4afb73a0256ba0088f0ae85be750afc99`)
- Upstream copyright: Copyright (c) SimpleX Chat Ltd and contributors
- Upstream license: GNU Affero General Public License v3.0 (see `src/simplex-chat/LICENSE`)

Modifications: Copyright (c) 2026 Keyline. Keyline's modifications are also licensed under the
GNU Affero General Public License v3.0 (see `LICENSE`). Keyline was changed from the upstream base
between 23 and 25 November 2026.

Keyline is an independent project. It is not affiliated with, sponsored by, or endorsed by SimpleX
Chat Ltd. "SimpleX" and "SimpleX Chat" are names of SimpleX Chat Ltd and are used here only to
identify the upstream project, as the license requires.

All copyright and license notices in upstream files are kept unchanged. A full list of the upstream
files that Keyline added or modified is in `MODIFIED-FILES.md`.

## What Keyline changed

**In the SimpleX Chat Android app (`src/simplex-chat/`):**

- New application ID `tech.keyline.app`, a `pcTest` release build type (R8, compressed native
  libraries), release signing read from a local properties file that is not part of this repository,
  and version labels (1.3.6, versionCode 406).
- Keyline name, icons, theme and strings in place of the upstream brand in user-visible screens
  (all locales); upstream attribution is kept in Settings → Legal. Upstream fundraising and
  "what's new" screens are hidden, and the preset team contact card is hidden.
- Keyline home, onboarding and setup screens, deep links (`keyline://`, `keyline.tech` links),
  view-once messages, restore and encrypted account backup, always-on notifications.
- Onion-first private calls: call-screen security badge, trust-on-first-use warning banner,
  per-call onion flow with relay fallback, and a poor-connection prompt to switch to encrypted voice
  notes.
- Hardening: `FLAG_SECURE` on the call screen, no cleartext traffic and system CAs only,
  data-extraction rules, private lock-screen notifications, video capture permission removed.
- One-line change to the core's team contact profile display strings
  (`src/Simplex/Chat/Library/Internal.hs`) and one desktop WebRTC page tweak
  (`packages/simplex-chat-webrtc/src/desktop/call.html`).
- Build-time brand guard and tests (Robolectric fixtures from the real chat core).

**New Keyline modules (not in upstream):**

- `pc-identity/`: Keyline identity (Ed25519 keys, key binding, usernames and directory over Nostr
  relays, encrypted backup format, link parsing). Pure Kotlin/JVM.
- `pc-android/`: Android UI and runtime for the Keyline identity, private calls (embedded Tor via
  Guardian Project `tor-android`), Numbers tab with partner (affiliate) links, QR scanning.
- `scripts/`, `brand/`, `tools/`: build guards, icon and string generation helpers, and the script
  that reproduces the shipped chat-core library (see `BUILDING.md`).

## Chat-core native library

Keyline does not recompile the Haskell chat core. The APK ships `libsimplex.so` and `libsupport.so`
taken from the official, signed SimpleX Chat v7.1.4 Android release. `libsupport.so` is unchanged.
`libsimplex.so` has three same-length display strings replaced
(`tools/patch-libsimplex.py`). The source for this library is the upstream SimpleX Chat v7.1.4
core (included under `src/simplex-chat/src/`, `src/simplex-chat/packages/` and
`src/simplex-chat/simplex-chat.cabal`), plus the string changes described above.

## Not included

These are not part of the shipped APK and are not in this repository: signing keys and signing
configuration, local machine settings, project websites, internal business documents, research test
harnesses, and source for features that were withdrawn and are not compiled into any released APK.
Upstream directories that the Android app does not use (website, blog, documentation, iOS app,
store metadata and media) are omitted; they are available from the upstream repository.

## Differences from the shipped 1.3.6 APK

This snapshot was checked by rebuilding it before the edits below: the unsigned `fossPcTest`
arm64-v8a APK matched every file of the released `keyline-1.3.6.apk` (1,314 of 1,314 entries,
signature files excluded). The following small edits were then made for privacy and are not in the
1.3.6 APK:

- `pc-android/src/main/kotlin/pc/android/ui/Screens.kt`: the username field placeholder text is
  `username` here (1.3.6 shows a sample handle).
- Sample usernames in comments and unit tests were replaced with neutral examples.
- Unit tests for features not compiled into the APK were removed; test-only notes and fixture
  READMEs were removed.
