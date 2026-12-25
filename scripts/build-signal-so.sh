#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CACHE_ROOT="/var/tmp/keyline-bridges-cache"
export RUSTUP_HOME="$CACHE_ROOT/rustup"
export CARGO_HOME="$CACHE_ROOT/cargo"
export CARGO_TARGET_DIR="$CACHE_ROOT/cargo-target"
export PATH="$CARGO_HOME/bin:$PATH"

NDK_BIN="/home/box/android-sdk/ndk/28.0.13004108/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC_aarch64_linux_android="$NDK_BIN/aarch64-linux-android26-clang"
export AR_aarch64_linux_android="$NDK_BIN/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK_BIN/aarch64-linux-android26-clang"

cd "$REPO_ROOT/pc-bridge-signal-rs"

echo "=== 1. Run Rust host unit tests (SQLCipher encrypted store) ==="
cargo test --lib

echo "=== 2. Build arm64-v8a libklsignal.so ==="
cargo build --release --target aarch64-linux-android

OUT_DIR="$REPO_ROOT/pc-android/src/bridges/signal-on/jniLibs/arm64-v8a"
mkdir -p "$OUT_DIR"
cp "$CARGO_TARGET_DIR/aarch64-linux-android/release/libklsignal.so" "$OUT_DIR/libklsignal.so"
"$NDK_BIN/llvm-strip" --strip-unneeded "$OUT_DIR/libklsignal.so" || true

echo "=== Built libklsignal.so ==="
stat -c '%s bytes  %n' "$OUT_DIR/libklsignal.so"
gzip -c "$OUT_DIR/libklsignal.so" | wc -c | awk '{print $1 " bytes gzipped (libklsignal.so)"}'
