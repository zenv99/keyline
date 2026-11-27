# Building the KeyLine 2.0 APK (test build)

These steps rebuild the Keyline Android APK (`fossPcTest` variant, arm64-v8a) from this
repository. Official releases are signed with Keyline's release key, which is not published, so a
rebuilt APK is either unsigned or signed with your own key. Android will not install your build as an
update over an official Keyline install (uninstall first, or use a separate device or profile).

## 1. Requirements

Versions used for the official builds:

- Linux x86_64, 16 GB RAM recommended
- JDK 21 (OpenJDK)
- Android SDK with: platform `android-36`, build-tools `35.0.0` and `36.0.0`, CMake `3.22.1`,
  NDK `23.1.7779620`
- Python 3 (used by the build-time brand guard)
- Gradle 8.12 (downloaded automatically by the Gradle wrapper)

## 2. Get the source

```sh
git clone --recurse-submodules <this repository URL> keyline
cd keyline
git checkout v2.0-test-source    # source for the KeyLine 2.0 test build (versionCode 421)
git submodule update --init      # NanoHTTPD (used by the desktop target only)
```

The layout matters: the Android build in `src/simplex-chat/apps/multiplatform` includes the Keyline
module from `pc-android/` (four directories up), and `pc-android` compiles the sources in
`pc-identity/src/main/kotlin`.

## 3. Add the chat-core libraries

Keyline uses the official SimpleX Chat v7.1.4 chat-core libraries (see `NOTICE.md`; upstream source: https://github.com/simplex-chat/simplex-chat/tree/v7.1.4). The build
needs them for both arm64-v8a and armeabi-v7a (it builds one APK per ABI; the 2.0 test build is published
for both). Download the official SimpleX Chat v7.1.4 Android APKs `simplex-aarch64.apk` and
`simplex-armv7a.apk` from https://github.com/simplex-chat/simplex-chat/releases/tag/v7.1.4, then
extract the libraries and apply Keyline's string patch:

```sh
BASE=src/simplex-chat/apps/multiplatform/common/src/commonMain/cpp/android/libs
for pair in "arm64-v8a simplex-aarch64.apk" "armeabi-v7a simplex-armv7a.apk"; do
  set -- $pair; abi=$1; apk=$2
  mkdir -p "$BASE/$abi"
  unzip -p "$apk" "lib/$abi/libsupport.so" > "$BASE/$abi/libsupport.so"
  unzip -p "$apk" "lib/$abi/libsimplex.so" > "/tmp/libsimplex-$abi.so"
  python3 tools/patch-libsimplex.py "/tmp/libsimplex-$abi.so" "$BASE/$abi/libsimplex.so"
done
```

Expected SHA-256 values:

| File | SHA-256 |
|---|---|
| upstream `libsimplex.so`, arm64-v8a | `84fb5ddc215b58f83d15573ecf335adf824552ad385be4beb40245589ebfbf8b` |
| patched `libsimplex.so`, arm64-v8a (as shipped in KeyLine 1.0 and 2.0) | `2ed7d9ed0e33177947918561d424464ef702ca90312d1a2b946fcf47aa9c225f` |
| `libsupport.so`, arm64-v8a (unchanged) | `acbabf60244517ec227f84afdbb166c7f2d00e31274d229bbba70926ff240f36` |
| upstream `libsimplex.so`, armeabi-v7a | `238ad37155bc25974ac6ea92d4a953e937246abded5448a873f400ae8d6182e8` |
| patched `libsimplex.so`, armeabi-v7a (as shipped in 2.0) | `4ab5382d28d885ecc0a5e0cc845664231bf43ebf4cda33fce59e138692fcd59b` |
| `libsupport.so`, armeabi-v7a (unchanged) | `e8d3489fec86fb4074a23b711c9dfe61aacdab8bcf9755a33cb317d2beb20b57` |

To build the chat core from Haskell source instead, follow upstream's
`src/simplex-chat/scripts/android/build-android.sh` (GHC 9.6.3, cabal 3.10), then apply the same
patch or the matching source edits.

## 4. Local settings

Create `src/simplex-chat/apps/multiplatform/local.properties`:

```properties
sdk.dir=/path/to/android-sdk
compression.level=0
enable_debuggable=true
application_id.suffix=.debug
app.name=SimpleX Debug
```

These are upstream's default development settings. The `pcTest` build type overrides them for the
customer build: package `tech.keyline.app`, app name "KeyLine", not debuggable, compressed native
libraries.

## 5. Build

```sh
cd src/simplex-chat/apps/multiplatform
export ANDROID_HOME=/path/to/android-sdk
./gradlew :android:assembleFossPcTest
```

The APKs are written to `android/build/outputs/apk/foss/pcTest/` (one per ABI) and copied to
`android/build/outputs/apk/keyline/keyline-2.0-arm64-v8a.apk` and `keyline-2.0-armeabi-v7a.apk`. `assembleFossPcTest` also runs the
Android unit tests and the brand guard (`scripts/check-keyline-no-upstream-brand.py`). Add
`-x testFossPcTestUnitTest` to skip the tests. `KeylineConsent20Test` compares the bundled legal texts with an external copy only when
`-Dkeyline.legalDir=<dir>` points at one; otherwise that comparison is skipped.

## 6. Signing

The build reads signing settings from `keys-local/release-keystore.properties` at the repository
root, if present (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). That directory is not
published. Without it, the `pcTest` APK is unsigned; sign it with your own key using `apksigner`.
