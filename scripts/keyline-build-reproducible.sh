#!/usr/bin/env bash
# Build the Keyline fossPcTest APKs in a deterministic environment.
# Serializes Gradle with flock on $KEYLINE_BUILD_LOCK.
# Usage:
#   scripts/keyline-build-reproducible.sh
#   scripts/keyline-build-reproducible.sh --out-dir /path/to/copy-apks
# Optional: KEYLINE_RB_OUT, KEYLINE_REPO_ROOT, SOURCE_DATE_EPOCH
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ROOT="${KEYLINE_REPO_ROOT:-$ROOT}"
MP="$ROOT/src/simplex-chat/apps/multiplatform"
LOCK="${KEYLINE_BUILD_LOCK:-/tmp/keyline-build.lock}"
OUT="${KEYLINE_RB_OUT:-}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
JAVA_HOME_DEFAULT="/usr/lib/jvm/java-21-openjdk-amd64"

usage() { sed -n '2,8p' "$0"; exit "${1:-0}"; }
while [ $# -gt 0 ]; do
  case "$1" in
    -h|--help) usage 0 ;;
    --out-dir) OUT="${2:?}"; shift 2 ;;
    *) echo "unknown arg: $1" >&2; usage 1 ;;
  esac
done

if [ ! -d "$MP" ]; then
  echo "multiplatform project not found at $MP" >&2
  exit 1
fi
if [ ! -f "$MP/common/src/commonMain/cpp/android/libs/arm64-v8a/libsimplex.so" ]; then
  echo "prebuilt libsimplex.so missing; see reproducible-builds/README.md" >&2
  exit 1
fi

export JAVA_HOME="${JAVA_HOME:-$JAVA_HOME_DEFAULT}"
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"
export TZ=UTC
export LANG=C.UTF-8
export LC_ALL=C.UTF-8
# A leftover screenshot dir makes unit tests (if run) write into the wrong place.
unset KEYLINE_SCREENSHOT_DIR || true

# Prefer the wrapper project commit, then the nested core, then a fixed fallback.
if [ -z "${SOURCE_DATE_EPOCH:-}" ]; then
  if git -C "$ROOT" rev-parse --git-dir >/dev/null 2>&1; then
    SOURCE_DATE_EPOCH="$(git -C "$ROOT" log -1 --format=%ct)"
  elif git -C "$ROOT/src/simplex-chat" rev-parse --git-dir >/dev/null 2>&1; then
    SOURCE_DATE_EPOCH="$(git -C "$ROOT/src/simplex-chat" log -1 --format=%ct)"
  else
    SOURCE_DATE_EPOCH=0
  fi
fi
export SOURCE_DATE_EPOCH

if [ ! -f "$MP/local.properties" ]; then
  printf 'sdk.dir=%s\n' "$SDK" > "$MP/local.properties"
fi

mkdir -p "$(dirname "$LOCK")"
echo "keyline-build-reproducible: SOURCE_DATE_EPOCH=$SOURCE_DATE_EPOCH JAVA_HOME=$JAVA_HOME ANDROID_HOME=$ANDROID_HOME" >&2
echo "gradle via flock $LOCK" >&2

cd "$MP"
# --no-build-cache: do not reuse task outputs from a previous tree.
# Tests are a release gate, not APK inputs; skip them for a determinism rebuild.
# Official Keyline assembles use 4g heap and 2 workers; 2g (gradle.properties
# default) OOMs lint+R8 on a clean rebuild.
flock "$LOCK" ./gradlew --no-daemon --no-build-cache --no-configuration-cache   --max-workers=2   "-Dorg.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8"   :android:assembleFossPcTest   -x testFossPcTestUnitTest

APK_DIR="$MP/android/build/outputs/apk/foss/pcTest"
if [ -n "$OUT" ]; then
  mkdir -p "$OUT"
  cp -a "$APK_DIR"/android-foss-*-pcTest.apk "$OUT/"
  echo "copied APKs to $OUT" >&2
  ls -l "$OUT"/*.apk
fi
