#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"

echo "=== 1. Build & test WhatsApp Go wrapper (XTS encrypted SQLite) + klwhatsapp.aar ==="
bash scripts/build-whatsapp-aar.sh
stat -c '%s bytes  %n' pc-android/libs/klwhatsapp.aar
unzip -l pc-android/libs/klwhatsapp.aar | grep -E 'libgojni\.so|classes\.jar'
unzip -p pc-android/libs/klwhatsapp.aar jni/arm64-v8a/libgojni.so | gzip -c | wc -c | awk '{print $1 " bytes gzipped (libgojni.so)"}'

echo "=== 2. Build & test Signal Rust wrapper (presage + SQLCipher) + libklsignal.so ==="
bash scripts/build-signal-so.sh

echo "=== 3. Run Kotlin bridge unit tests + 8 dark-theme Compose screenshots ==="
export JAVA_HOME=/home/box/jdk21
export ANDROID_HOME=/home/box/android-sdk
export PC_SCREENSHOT_DIR="/var/tmp/keyline-bridges-cache/screenshots"
mkdir -p "$PC_SCREENSHOT_DIR"

cd "$REPO_ROOT/src/simplex-chat/apps/multiplatform"
./gradlew --no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx3g -Pkotlin.compiler.execution.strategy=in-process \
  :pc-bridge-api:test \
  :pc-android:testDebugUnitTest \
  --tests 'pc.android.bridges.*'

echo "=== 4. Verify -Pkeyline.whatsappBridge=false -Pkeyline.signalBridge=false compiles cleanly ==="
./gradlew --no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx3g -Pkotlin.compiler.execution.strategy=in-process \
  -Pkeyline.whatsappBridge=false -Pkeyline.signalBridge=false \
  :pc-android:compileDebugKotlin

echo "=== 5. List captured dark-theme screenshots ==="
ls -lh "$PC_SCREENSHOT_DIR"/242-dark-*.png
