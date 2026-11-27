#!/usr/bin/env python3
"""Compare two Keyline APKs, ignoring (or copying) the APK signature.

Reports whether the unsigned payload is bit-identical, and if not, which
ZIP entries differ (name, CRC, size, hash). Signature entries under
META-INF/*.SF, *.RSA, *.EC, *.DSA, MANIFEST.MF and the APK Signing Block
are treated as the signature.

Usage:
  scripts/keyline-compare-apks.py a.apk b.apk
"""
from __future__ import annotations

import hashlib
import os
import sys
import zipfile
from pathlib import Path

SIG_NAMES = {
    "META-INF/MANIFEST.MF",
    "META-INF/CERT.SF",
    "META-INF/CERT.RSA",
    "META-INF/CERT.EC",
    "META-INF/CERT.DSA",
}


def is_sig_name(name: str) -> bool:
    n = name.replace("\\", "/")
    if n in SIG_NAMES:
        return True
    if n.startswith("META-INF/") and n.upper().endswith((".SF", ".RSA", ".EC", ".DSA")):
        return True
    return False


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def list_entries(path: Path):
    with zipfile.ZipFile(path) as zf:
        return list(zf.infolist()), zf


def payload_entries(infos):
    return [i for i in infos if not is_sig_name(i.filename) and not i.is_dir()]


def main(argv: list[str]) -> int:
    if len(argv) != 3:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    a, b = Path(argv[1]), Path(argv[2])
    if not a.is_file() or not b.is_file():
        print("both arguments must be APK files", file=sys.stderr)
        return 2

    print(f"A  {sha256_file(a)}  {a}  ({a.stat().st_size} bytes)")
    print(f"B  {sha256_file(b)}  {b}  ({b.stat().st_size} bytes)")
    if sha256_file(a) == sha256_file(b):
        print("IDENTICAL: full APK SHA-256 matches (including signature).")
        return 0

    za, zb = zipfile.ZipFile(a), zipfile.ZipFile(b)
    try:
        ia, ib = za.infolist(), zb.infolist()
        names_a = [i.filename for i in ia]
        names_b = [i.filename for i in ib]
        payload_a = {i.filename: i for i in payload_entries(ia)}
        payload_b = {i.filename: i for i in payload_entries(ib)}

        if names_a != names_b:
            print("ZIP entry order or set differs.")
            only_a = [n for n in names_a if n not in names_b]
            only_b = [n for n in names_b if n not in names_a]
            if only_a:
                print("  only in A:", only_a[:40], ("..." if len(only_a) > 40 else ""))
            if only_b:
                print("  only in B:", only_b[:40], ("..." if len(only_b) > 40 else ""))
            if names_a != names_b and set(names_a) == set(names_b):
                for i, (na, nb) in enumerate(zip(names_a, names_b)):
                    if na != nb:
                        print(f"  first order mismatch at index {i}: {na!r} vs {nb!r}")
                        break
        else:
            print("ZIP entry names and order match.")

        diffs = []
        for name in sorted(set(payload_a) | set(payload_b)):
            if name not in payload_a:
                diffs.append((name, "missing in A"))
                continue
            if name not in payload_b:
                diffs.append((name, "missing in B"))
                continue
            da, db = za.read(name), zb.read(name)
            if da != db:
                diffs.append(
                    (
                        name,
                        f"content differs  sha256 A={sha256_bytes(da)[:16]}… B={sha256_bytes(db)[:16]}…  "
                        f"len {len(da)} vs {len(db)}",
                    )
                )
            else:
                # same bytes, check ZIP metadata that v2/v3 signatures cover
                ea, eb = payload_a[name], payload_b[name]
                meta = []
                if ea.CRC != eb.CRC:
                    meta.append(f"CRC {ea.CRC} vs {eb.CRC}")
                if ea.compress_type != eb.compress_type:
                    meta.append(f"compress {ea.compress_type} vs {eb.compress_type}")
                if ea.date_time != eb.date_time:
                    meta.append(f"date {ea.date_time} vs {eb.date_time}")
                if (ea.external_attr, eb.external_attr) != (ea.external_attr, ea.external_attr):
                    pass
                if ea.external_attr != eb.external_attr:
                    meta.append(f"extattr {ea.external_attr:#x} vs {eb.external_attr:#x}")
                if ea.create_system != eb.create_system:
                    meta.append(f"create_system {ea.create_system} vs {eb.create_system}")
                if meta:
                    diffs.append((name, "metadata: " + ", ".join(meta)))

        if not diffs:
            print("PAYLOAD IDENTICAL (differences are only in the APK signature / signing block).")
            print("Use apksigcopier to copy the official signature onto a rebuild and compare SHA-256.")
            return 0

        print(f"PAYLOAD DIFFERS: {len(diffs)} entries")
        for name, why in diffs[:80]:
            print(f"  {name}: {why}")
        if len(diffs) > 80:
            print(f"  ... and {len(diffs) - 80} more")
        return 1
    finally:
        za.close()
        zb.close()


if __name__ == "__main__":
    sys.exit(main(sys.argv))
