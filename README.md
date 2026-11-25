# Keyline

Private calling for Android and GrapheneOS.

Keyline is a sideloadable Android app for private, key-to-key calling and chat. It does not depend on Google Play Services, and it ships with no ads, trackers, or analytics.

## Download

Get the latest APK from the [latest GitHub release](../../releases/latest):

- [keyline-1.3.6.apk](../../releases/download/v1.3.6/keyline-1.3.6.apk) — current official build (v1.3.6)
- Checksums: [SHA256SUMS.txt](../../releases/latest/download/SHA256SUMS.txt)
- Website: [keyline.tech](https://keyline.tech/)

Sideload on Android or GrapheneOS. Verify the SHA-256 checksum before installing.

SHA-256 of `keyline-1.3.6.apk`:

    c6ac698ea391321a7166ceb30b8ae8cafbfadee06eefc3f048b2a2ad9884a9d4

## Source code

This repository contains the complete corresponding source for the Keyline APK, under the GNU AGPLv3.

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

## Source for each release

| Release | APK SHA-256 | Source |
|---|---|---|
| [v1.3.6](../../releases/tag/v1.3.6) | `c6ac698e…9884a9d4` | tag [`v1.3.6-source`](../../tree/v1.3.6-source) |
| [v1.3.4](../../releases/tag/v1.3.4) | `e8d3b33d…96c112f0` | written offer (below) |
| [v1.3](../../releases/tag/v1.3) | `ea19a383…689d65e7` | written offer (below) |
| [v1.2](../../releases/tag/v1.2) | `44552719…8b44d6a2` | written offer (below) |
| [v1.1](../../releases/tag/v1.1) | `34a0d63e…0c4e433c` | written offer (below) |
| [v1.0](../../releases/tag/v1.0) | `0c4d5c86…6ce75ed6` | written offer (below) |

### Written offer for earlier releases

For Keyline v1.0, v1.1, v1.2, v1.3 and v1.3.4, the exact source snapshot for each APK has not been published here yet. For at least three years from the date of each release, Keyline offers to give anyone who has a copy of one of these APKs the complete corresponding source code for that release, under the GNU AGPLv3, free of charge, by publishing it in this repository. To request it, open an issue in this repository's [Issues](../../issues) tab naming the release. The source for v1.3.6 above includes all of the changes made in the earlier releases.

## License

Keyline is licensed under the GNU Affero General Public License v3.0 (AGPLv3). See [LICENSE](LICENSE). Upstream SimpleX Chat code remains under its original AGPLv3 license and copyright notices.
