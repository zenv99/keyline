#!/usr/bin/env bash
# Linker wrapper for the Android arm64 libklsignal.so build (used as CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER).
# Rust passes "-lc++" for crates that ask for the C++ library (boring-sys does). The NDK clang driver turns
# "-lc++" into libc++_shared.so, which KeyLine does not ship, so the library would not load on a phone.
# This drops "-lc++" and links the NDK's static libc++ and libc++abi at the end instead.
set -euo pipefail
NDK="/home/box/android-sdk/ndk/28.0.13004108/toolchains/llvm/prebuilt/linux-x86_64"
LIBDIR="$NDK/sysroot/usr/lib/aarch64-linux-android"
[ -f "$LIBDIR/libc++_static.a" ] && [ -f "$LIBDIR/libc++abi.a" ] || { echo "static libc++ missing under $LIBDIR" >&2; exit 2; }
args=()
for a in "$@"; do
  case "$a" in
    -lc++|-lc++_shared|-static-libstdc++) continue ;;
  esac
  args+=("$a")
done
exec "$NDK/bin/aarch64-linux-android26-clang++" "${args[@]}" "$LIBDIR/libc++_static.a" "$LIBDIR/libc++abi.a"
