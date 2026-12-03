# KeyLine 2.0 test build: corresponding source

This branch (`source-2.0`, tag `v2.0-test-source`) holds the complete corresponding source for the
KeyLine 2.0 **test build** (versionName 2.0, versionCode 421, package `tech.keyline.app`), published as
the GitHub pre-release [`v2.0-test`](../../releases/tag/v2.0-test). It is a fresh snapshot with no
earlier history. The test build is not a release.

| APK | SHA-256 |
|---|---|
| `keyline-2.0-arm64-v8a.apk` | `ed705c71dcfedd74c553b2112fffe46167fa6fe1319fa575710990f0bc900cf6` |
| `keyline-2.0-armeabi-v7a.apk` | `7ed782236e59e774c647a743cf57e9f50db541cd39d2fedfe0d6d87bc561ccb6` |

Signing certificate SHA-256: `9bcb0799ab47b6f051d2873cb15e881e3dc225735c64316e00329564e0ff057b`

- License: [LICENSE](LICENSE) (GNU Affero General Public License v3.0)
- Upstream credit: [NOTICE.md](NOTICE.md)
- Upstream files KeyLine added or modified: [MODIFIED-FILES.md](MODIFIED-FILES.md)
- How to rebuild: [BUILDING.md](BUILDING.md)

Layout:

- `src/simplex-chat/`: the modified SimpleX Chat app and chat core (upstream base v7.1.4, chat core v7.1.6)
- `pc-android/`: KeyLine Android module (KeyLine screens, consent and legal texts, calls)
- `pc-identity/`: KeyLine identity and link handling (Kotlin)
- `scripts/`, `brand/`, `tools/`, `metadata/`: build guards and build helpers

KeyLine is a modified version of [SimpleX Chat](https://github.com/simplex-chat/simplex-chat),
Copyright (c) SimpleX Chat Ltd and contributors. KeyLine is an independent project and is not affiliated
with or endorsed by SimpleX Chat Ltd.
