#!/usr/bin/env python3
"""Reproduce the libsimplex.so shipped in Keyline APKs from the official SimpleX Chat v7.1.4 build.

Keyline does not rebuild the Haskell chat core. It takes libsimplex.so / libsupport.so from the
official, signed SimpleX Chat v7.1.4 Android APKs and replaces three user-visible display strings
with same-length Keyline strings. The matching source change is in
src/simplex-chat/src/Simplex/Chat/Library/Internal.hs (team contact profile); the "SimpleX links"
label is a group-feature display name in the core.

Usage: patch-libsimplex.py <input libsimplex.so> <output libsimplex.so>
"""
import hashlib, sys

PATCHES = [
    (b"\x00Ask SimpleX Team\x00", b"\x00Ask Keyline help\x00"),
    (b"Send questions about SimpleX Chat app and your suggestions",
     b"Send questions about the Keyline app  and your suggestions"),
    (b"\x00SimpleX links\x00", b"\x00Keyline links\x00"),
]

def main() -> int:
    src, dst = sys.argv[1], sys.argv[2]
    data = open(src, "rb").read()
    for old, new in PATCHES:
        assert len(old) == len(new), (old, new)
        n = data.count(old)
        if n != 1:
            print(f"expected exactly one {old!r}, found {n}", file=sys.stderr)
            return 1
        data = data.replace(old, new)
    open(dst, "wb").write(data)
    print(hashlib.sha256(data).hexdigest(), dst)
    return 0

if __name__ == "__main__":
    sys.exit(main())
