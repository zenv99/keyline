# Keyline

Private calling for Android and GrapheneOS.

Keyline is a sideloadable Android app for private, key-to-key calling and chat. It does not depend on Google Play Services, and it ships with no ads, trackers, or analytics.

This is the corresponding source for the Keyline 1.0.4 test pre-release (versionName 1.0.4, versionCode 413, package `tech.keyline.app`). It is a test build, not the current official release. Voice calls are still being tested.

## Download

This tag is corresponding source for Keyline 1.0.4. It is not the current official release (that is [Keyline 1.0.2](../../releases/latest)).

- [keyline-1.0.4-test-source.tar.gz](../../releases/download/v1.0.4-test-source/keyline-1.0.4-test-source.tar.gz) — corresponding source
- Website: [keyline.tech](https://keyline.tech/)

SHA-256 of the Keyline 1.0.4 APK (`keyline-1.0.4-test.apk`):

    e84ec4f7340ac57ffb5066c01c058f3ef8beced1f0253ad9d7ebc7d409aa4870

## Source code

This repository contains the complete corresponding source for the Keyline 1.0.4 APK, under the GNU AGPLv3. The source tag is [`v1.0.4-test-source`](../../tree/v1.0.4-test-source).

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
