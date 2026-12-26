#!/usr/bin/env bash
# Builds pc-android/src/bridges/signal-on/jniLibs/arm64-v8a/libklsignal.so from pc-bridge-signal-rs
# (presage 81815abf, AGPL-3.0-only, + SQLCipher). Uses the isolated Rust under /var/tmp/keyline-bridges-cache.
# Tool versions and checksums: scripts/signal-build-tools.txt
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CACHE_ROOT="/var/tmp/keyline-bridges-cache"
TOOLS="$CACHE_ROOT/tools"
export RUSTUP_HOME="$CACHE_ROOT/rustup"
export CARGO_HOME="$CACHE_ROOT/cargo"
export CARGO_TARGET_DIR="$CACHE_ROOT/cargo-target"
# Build 13 was killed by the out-of-memory killer at 01:27 WITA while compiling. Use fewer parallel rustc jobs to lower peak memory.
export CARGO_BUILD_JOBS="${CARGO_BUILD_JOBS:-2}"

NDK="/home/box/android-sdk/ndk/28.0.13004108/toolchains/llvm/prebuilt/linux-x86_64"
NDK_BIN="$NDK/bin"
CMAKE_BIN="$TOOLS/cmake-4.5.2-linux-x86_64/bin/cmake"
PROTOC_BIN="$TOOLS/protoc-37.1/bin/protoc"

fail() { echo "SIGNAL BUILD STOPPED: $*" >&2; exit 2; }

[ -x "$CARGO_HOME/bin/cargo" ] || fail "isolated cargo missing at $CARGO_HOME/bin/cargo (install rustup under $CACHE_ROOT)."
[ -x "$NDK_BIN/aarch64-linux-android26-clang" ] || fail "NDK 28.0.13004108 clang missing at $NDK_BIN."
[ -x "$CMAKE_BIN" ] || fail "cmake missing at $CMAKE_BIN (official CMake 4.5.2 linux-x86_64)."
[ -x "$PROTOC_BIN" ] || fail "protoc missing at $PROTOC_BIN (official protoc 37.1 linux-x86_64). prost-build needs it."
command -v perl >/dev/null || fail "perl missing (needed by some C build scripts)."
command -v make >/dev/null || fail "make missing."

# protobuf-parse (libsignal-account-keys) finds protoc on PATH only, so put its folder on PATH too.
export PATH="$TOOLS/protoc-37.1/bin:$TOOLS/cmake-4.5.2-linux-x86_64/bin:$CARGO_HOME/bin:$PATH"
export PROTOC="$PROTOC_BIN"
export CMAKE="$CMAKE_BIN"

# Android arm64 toolchain (cc crate, cmake crate and the linker).
export CC_aarch64_linux_android="$NDK_BIN/aarch64-linux-android26-clang"
export CXX_aarch64_linux_android="$NDK_BIN/aarch64-linux-android26-clang++"
export AR_aarch64_linux_android="$NDK_BIN/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$REPO_ROOT/scripts/link-android-static-cxx.sh"
# The linker wrapper links the C++ runtime statically; see scripts/link-android-static-cxx.sh.
# The NDK's libclang, loaded as a library by bindgen, does not find its own built-in headers
# (stddef.h and friends), so point it at the NDK clang resource folder. The Android line keeps the sysroot.
CLANG_RES="$NDK/lib/clang/19"
[ -f "$CLANG_RES/include/stddef.h" ] || fail "NDK clang built-in headers missing at $CLANG_RES/include."
export BINDGEN_EXTRA_CLANG_ARGS="-resource-dir=$CLANG_RES"
export BINDGEN_EXTRA_CLANG_ARGS_aarch64_linux_android="--sysroot=$NDK/sysroot -resource-dir=$CLANG_RES"
# Host build (cargo test) uses the system gcc/g++.
# boring-sys needs the NDK root (it uses <NDK>/build/cmake/android.toolchain.cmake) for the Android target.
export ANDROID_NDK_HOME="${NDK%/toolchains/llvm/prebuilt/linux-x86_64}"
[ -f "$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" ] || fail "NDK cmake toolchain missing under $ANDROID_NDK_HOME."

# libclang for bindgen (boring-sys generates BoringSSL bindings with bindgen). Use the NDK's own libclang (clang 19).
if [ -z "${LIBCLANG_PATH:-}" ]; then
  if [ -f "$NDK/lib/libclang.so" ]; then
    export LIBCLANG_PATH="$NDK/lib"
  else
    fail "libclang missing: no libclang.so in $NDK/lib and LIBCLANG_PATH is not set."
  fi
fi
echo "LIBCLANG_PATH=$LIBCLANG_PATH"

cd "$REPO_ROOT/pc-bridge-signal-rs"
[ -f Cargo.lock ] || fail "pc-bridge-signal-rs/Cargo.lock missing; builds use --locked."

echo "=== Tool versions ==="
"$CARGO_HOME/bin/cargo" --version
"$CARGO_HOME/bin/rustc" --version
"$CMAKE_BIN" --version | head -1
"$PROTOC_BIN" --version
"$NDK_BIN/clang" --version | head -1

echo "=== 1. Run Rust host unit tests (SQLCipher encrypted store) ==="
cargo test --locked --lib

echo "=== 2. Build arm64-v8a libklsignal.so ==="
cargo build --locked --release --target aarch64-linux-android

OUT_DIR="$REPO_ROOT/pc-android/src/bridges/signal-on/jniLibs/arm64-v8a"
mkdir -p "$OUT_DIR"
cp "$CARGO_TARGET_DIR/aarch64-linux-android/release/libklsignal.so" "$OUT_DIR/libklsignal.so"
"$NDK_BIN/llvm-strip" --strip-unneeded "$OUT_DIR/libklsignal.so" || true

echo "=== Built libklsignal.so ==="
stat -c '%s bytes  %n' "$OUT_DIR/libklsignal.so"
gzip -c "$OUT_DIR/libklsignal.so" | wc -c | awk '{print $1 " bytes gzipped (libklsignal.so)"}'
if "$NDK_BIN/llvm-readelf" -d "$OUT_DIR/libklsignal.so" | grep -E 'NEEDED' ; then :; fi
if "$NDK_BIN/llvm-readelf" -d "$OUT_DIR/libklsignal.so" | grep -q 'libcrypto'; then
  echo "SIGNAL BUILD WARNING: libklsignal.so links libcrypto" >&2
fi
