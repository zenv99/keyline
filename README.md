# Keyline

Private calling for Android and GrapheneOS.

Keyline is a sideloadable Android app for private, key-to-key calling and chat. It does not depend on Google Play Services, and it ships with no ads, trackers, or analytics.

This is the first public release, Keyline 1.0 (versionName 1.0, versionCode 409, package `tech.keyline.app`).

## Download

Get the official APK from the [latest GitHub release](../../releases/latest):

- [keyline-1.0.apk](../../releases/download/v1.0/keyline-1.0.apk) — official build
- [keyline-1.0-source.tar.gz](../../releases/download/v1.0/keyline-1.0-source.tar.gz) — corresponding source
- Checksums: [SHA256SUMS.txt](../../releases/latest/download/SHA256SUMS.txt)
- Website: [keyline.tech](https://keyline.tech/)

Sideload on Android or GrapheneOS. Verify the SHA-256 checksum before installing.

SHA-256 of `keyline-1.0.apk`:

    bd874c9108d56d0f5f92d38ca6b2bf3feef5c9652417f06259f38a8244315fe5

## Source code

This repository contains the complete corresponding source for the Keyline 1.0 APK, under the GNU AGPLv3. The source tag is [`v1.0-source`](../../tree/v1.0-source).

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
