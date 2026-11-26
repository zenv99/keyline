# Keyline

Private calling for Android and GrapheneOS.

Keyline is a sideloadable Android app for private, key-to-key calling and chat. It does not depend on Google Play Services, and it ships with no ads, trackers, or analytics.

This is the corresponding source for Keyline 1.3.8 (versionName 1.3.8, versionCode 408, package `tech.keyline.app`). The APK was a local test build and is not the current official release. Voice calls are still being tested.

## Download

This tag is corresponding source for Keyline 1.3.8. It is not the current official release (that is [Keyline 1.0.2](../../releases/latest)).

- [keyline-1.3.8-source.tar.gz](../../releases/download/v1.3.8-source/keyline-1.3.8-source.tar.gz) — corresponding source
- Website: [keyline.tech](https://keyline.tech/)

SHA-256 of the Keyline 1.3.8 APK (`keyline-1.3.8.apk`):

    446d70cf493dbdfce486fc85861b686b1d72b8f281d875a62ba0e91692725b9f

## Source code

This repository contains the complete corresponding source for the Keyline 1.3.8 APK, under the GNU AGPLv3. The source tag is [`v1.3.8-source`](../../tree/v1.3.8-source).

- License: [LICENSE](LICENSE) (GNU Affero General Public License v3.0)
- Upstream credit and a summary of Keyline's changes: [NOTICE.md](NOTICE.md)
- Every upstream file Keyline added or modified: [MODIFIED-FILES.md](MODIFIED-FILES.md)
- How to rebuild the APK: [BUILDING.md](BUILDING.md)

Layout:

- `src/simplex-chat/` — the modified SimpleX Chat app and chat core (upstream base v7.1.4)
- `pc-android/` — Keyline Android module (identity, private calls, Keyline screens)
- `pc-identity/` — Keyline identity, usernames and backup (Kotlin)
- `scripts/`, `brand/`, `tools/` — build guards and build helpers

Keyline is a modified version of [SimpleX Chat](https://github.com/simplex-chat/simplex-chat), Copyright (c) SimpleX Chat Ltd and contributors. Keyline is an independent project and is not affiliated with or endorsed by SimpleX Chat Ltd.

## License

Keyline is licensed under the GNU Affero General Public License v3.0 (AGPLv3). See [LICENSE](LICENSE). Upstream SimpleX Chat code remains under its original AGPLv3 license and copyright notices.
