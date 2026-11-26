# Keyline

Private calling for Android and GrapheneOS.

Keyline is a sideloadable Android app for private, key-to-key calling and chat. It does not depend on Google Play Services, and it ships with no ads, trackers, or analytics.

This is Keyline 1.0.2 (versionName 1.0.2, versionCode 411, package `tech.keyline.app`). Voice calls are still being tested.

## Download

Get the official APK from the [latest GitHub release](../../releases/latest):

- [keyline-1.0.2.apk](../../releases/download/v1.0.2/keyline-1.0.2.apk) — official build
- [keyline-1.0.2-source.tar.gz](../../releases/download/v1.0.2/keyline-1.0.2-source.tar.gz) — corresponding source
- Checksums: [SHA256SUMS.txt](../../releases/latest/download/SHA256SUMS.txt)
- Website: [keyline.tech](https://keyline.tech/)

Sideload on Android or GrapheneOS. Verify the SHA-256 checksum before installing.

SHA-256 of `keyline-1.0.2.apk`:

    7e7e213d0787013df7eba25e5ca0e9c7f7ab75ef86b93e977cdf607db39aa621

## Source code

This repository contains the complete corresponding source for the Keyline 1.0.2 APK, under the GNU AGPLv3. The source tag is [`v1.0.2-source`](../../tree/v1.0.2-source).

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

Keyline publishes corresponding source with every current GitHub release. Historical APKs that do not yet have a source tag remain available under the written offer below, for at least three years from the date of each release.

| Release | APK SHA-256 | Corresponding source |
|---|---|---|
| [v1.0.2](../../releases/tag/v1.0.2) (latest) | `7e7e213d0787013df7eba25e5ca0e9c7f7ab75ef86b93e977cdf607db39aa621` | tag [`v1.0.2-source`](../../tree/v1.0.2-source) |
| [v1.0.4-test](../../releases/tag/v1.0.4-test) (pre-release) | `e84ec4f7340ac57ffb5066c01c058f3ef8beced1f0253ad9d7ebc7d409aa4870` | tag [`v1.0.4-test-source`](../../tree/v1.0.4-test-source) |
| [v1.0.3-test](../../releases/tag/v1.0.3-test) (pre-release) | `bcd7a6156495f710719f48e3417997bb1bd18a279543d99802d4caed5cc882e0` | tag [`v1.0.3-test-source`](../../tree/v1.0.3-test-source) |
| [v1.0](../../releases/tag/v1.0) | `bd874c9108d56d0f5f92d38ca6b2bf3feef5c9652417f06259f38a8244315fe5` | tag [`v1.0-source`](../../tree/v1.0-source) |
| v1.3.6 | `c6ac698ea391321a7166ceb30b8ae8cafbfadee06eefc3f048b2a2ad9884a9d4` | tag [`v1.3.6-source`](../../tree/v1.3.6-source) |
| v1.3.4 | `e8d3b33d0681bce65f014ad9c8b9201e4e9102191b2b67b73717f42a96c112f0` | written offer (below) |
| v1.3 | `ea19a3837b84212766cf58472d75c913f6278372722ef9a0fdf23e9d689d65e7` | written offer (below) |
| v1.2 | `4455271903f8571e498c2dd347bbdbdc8221a50fcb19084ec2b2d24d8b44d6a2` | written offer (below) |
| v1.1 | `34a0d63eac12608faa31f50bc6e23820cfefc18a8995ce742ec1a3a80c4e433c` | written offer (below) |
| v1.3.8 (source only; no public APK) | — | tag [`v1.3.8-source`](../../tree/v1.3.8-source) |
| v1.3.7 (source only; no public APK) | — | tag [`v1.3.7-source`](../../tree/v1.3.7-source) |

An earlier Keyline 1.0 APK (`0c4d5c86d53655728d88e40301e03a7e0146936f1c8d340f38b0b96f6ce75ed6`) was also distributed before the official v1.0 corresponding-source release. Source for that binary is available under the written offer.

### Written offer for earlier releases

For Keyline v1.1, v1.2, v1.3, v1.3.4, and the earlier v1.0 APK named above, the exact source snapshot for each APK has not been published here yet. For at least three years from the date of each release, Keyline offers to give anyone who has a copy of one of these APKs the complete corresponding source code for that release, under the GNU AGPLv3, free of charge, by publishing it in this repository. To request it, open an issue in this repository's [Issues](../../issues) tab naming the release and the APK SHA-256.

## License

Keyline is licensed under the GNU Affero General Public License v3.0 (AGPLv3). See [LICENSE](LICENSE). Upstream SimpleX Chat code remains under its original AGPLv3 license and copyright notices.
