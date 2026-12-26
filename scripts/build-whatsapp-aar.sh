#!/usr/bin/env bash
# Builds pc-android/libs/klwhatsapp.aar (arm64-v8a, min API 26) from pc-bridge-whatsapp-go
# using gomobile + whatsmeow (MPL-2.0) + modernc.org/sqlite (BSD-3-Clause).
# Keeps all Go caches under /var/tmp so /workspace disk usage stays safe.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GO_DIR="$ROOT/pc-bridge-whatsapp-go"
OUT_DIR="$ROOT/pc-android/libs"
OUT_AAR="$OUT_DIR/klwhatsapp.aar"
CACHE_ROOT="/var/tmp/keyline-bridges-cache"

export ANDROID_HOME="${ANDROID_HOME:-/home/box/android-sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.0.13004108}"
export JAVA_HOME="${JAVA_HOME:-/home/box/jdk21}"
export GOPATH="$CACHE_ROOT/go-path"
export GOCACHE="$CACHE_ROOT/go-build"
export GOMODCACHE="$CACHE_ROOT/go-mod"
export TMPDIR="$CACHE_ROOT/tmp"
export PATH="/workspace/pc205-bridges/probe/gobin:$JAVA_HOME/bin:$PATH"

mkdir -p "$OUT_DIR" "$GOPATH" "$GOCACHE" "$GOMODCACHE" "$TMPDIR"

cd "$GO_DIR"
go test -v ./...
gomobile bind -v -target=android/arm64 -androidapi=26 -ldflags="-s -w" -o "$OUT_AAR" .
ls -lh "$OUT_AAR"
