# Notice

Based on SimpleX Chat, copyright SimpleX Chat Ltd, licensed AGPLv3. Not affiliated with or endorsed by SimpleX Chat Ltd.

KeyLine is a modified version of the SimpleX Chat app and its core (src/simplex-chat). The licence is in LICENSE (GNU AGPL v3). As AGPL section 13 requires, the complete corresponding source of each released KeyLine version is available.

## Upstream

- Upstream project: https://github.com/simplex-chat/simplex-chat
- Upstream base version: SimpleX Chat **v7.1.4** (tag [`v7.1.4`](https://github.com/simplex-chat/simplex-chat/tree/v7.1.4), commit `62ea5dc4afb73a0256ba0088f0ae85be750afc99`)
- Chat core: SimpleX Chat **v7.1.6** (tag [`v7.1.6`](https://github.com/simplex-chat/simplex-chat/tree/v7.1.6), commit `f01bfa84e2963e5218639406bbeddded5682a521`; simplexmq 7.1.1.1). The app code is still based on v7.1.4.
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

## Not included

Not part of the shipped APK and not in this tree: signing keys and signing configuration, local machine
settings, websites, internal documents and tools, and upstream directories the Android app does not use
(iOS app, website, blog, documentation, store metadata, media). Those upstream directories are available
from the upstream repository.
