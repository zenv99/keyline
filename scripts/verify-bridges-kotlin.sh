#!/usr/bin/env bash
# Stage 3: Kotlin bridge unit tests, dark screenshots, and the engines-off compile.
# Runs whether or not the Signal native build succeeded: without libklsignal.so the Signal flag defaults off.
set -uo pipefail
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export JAVA_HOME=/home/box/jdk21
export ANDROID_HOME=/home/box/android-sdk
export PC_SCREENSHOT_DIR="/var/tmp/keyline-bridges-cache/screenshots"
mkdir -p "$PC_SCREENSHOT_DIR"
G=(--no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx3g -Pkotlin.compiler.execution.strategy=in-process)
cd "$REPO_ROOT/src/simplex-chat/apps/multiplatform"

echo "=== Kotlin bridge unit tests + dark screenshots ==="
./gradlew "${G[@]}" :pc-bridge-api:test :pc-android:testDebugUnitTest --tests 'pc.android.bridges.*'
rc1=$?

echo "=== Engines off: -Pkeyline.whatsappBridge=false -Pkeyline.signalBridge=false ==="
./gradlew "${G[@]}" -Pkeyline.whatsappBridge=false -Pkeyline.signalBridge=false :pc-android:compileDebugKotlin
rc2=$?

echo "=== Screenshots ==="
ls -lh "$PC_SCREENSHOT_DIR"/242-dark-*.png || true
echo "STAGE kotlin tests rc=$rc1 off-flags rc=$rc2"
[ $rc1 -eq 0 ] && [ $rc2 -eq 0 ]
