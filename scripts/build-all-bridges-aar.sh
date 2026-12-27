#!/usr/bin/env bash
# Builds pc-android/libs/klbridges.aar (arm64-v8a, min API 26).
# One gomobile library containing WhatsApp, Meta, Google Messages, Slack, X, Discord and LinkedIn,
# so those bridges share one libgojni.so and one copy of the go.* runtime classes.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GO_DIR="$ROOT/pc-bridge-all-go"
OUT_DIR="$ROOT/pc-android/libs"
OUT_AAR="$OUT_DIR/klbridges.aar"
CACHE_ROOT="/var/tmp/keyline-bridges-cache"

export ANDROID_HOME="${ANDROID_HOME:-/home/box/android-sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.0.13004108}"
export JAVA_HOME="${JAVA_HOME:-/home/box/jdk21}"
export GOPATH="$CACHE_ROOT/go-path"
export GOCACHE="$CACHE_ROOT/go-build"
export GOMODCACHE="$CACHE_ROOT/go-mod"
export TMPDIR="$CACHE_ROOT/tmp"
export GOTOOLCHAIN=local
export PATH="/workspace/pc205-bridges/probe/gobin:$JAVA_HOME/bin:$PATH"

mkdir -p "$OUT_DIR" "$GOPATH" "$GOCACHE" "$GOMODCACHE" "$TMPDIR"

cd "$GO_DIR"
go mod tidy
gomobile bind -target=android/arm64 -androidapi=26 -ldflags="-s -w" -o "$OUT_AAR" klwhatsapp klmeta klgmessages klslack klx kldiscord kllinkedin
ls -lh "$OUT_AAR"
