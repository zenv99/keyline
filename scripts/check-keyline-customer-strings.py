#!/usr/bin/env python3
"""Fail the build if customer-visible Keyline surfaces contain banned phrases.

Allowed:
- Settings → Legal AGPL credits in KeylineTabs.kt
- comments / KDoc (stripped from Kotlin)
- docs/internal, src/plus, legacy-telecom (not in the customer APK)
- Android format specs such as %1$02d
- Kotlin regex groups such as $1
- core_simplexmq_version (library name)
- Donate wallet labels (BTC/XMR donations, not checkout)
- libsimplex.so operator legal text (not scanned wholesale); the preset
  contact display name "Ask SimpleX Team" is banned in a shipped APK
"""
from __future__ import annotations
import re, sys, zipfile
from pathlib import Path

PHRASE_PATS = [
    ("Keyline Plus", re.compile(r"Keyline Plus")),
    ("Plus key", re.compile(r"Plus key")),
    ("Get a Plus", re.compile(r"Get a Plus")),
    ("Unlock Plus", re.compile(r"Unlock Plus")),
    ("Ask SimpleX", re.compile(r"Ask SimpleX")),
    ("SimpleX Team", re.compile(r"SimpleX Team")),
    ("SimpleX address", re.compile(r"SimpleX address")),
    ("SimpleX link", re.compile(r"SimpleX link", re.I)),
    ("Chat with the developers", re.compile(r"Chat with the developers")),
    ("US phone numbers and travel eSIMs", re.compile(r"US phone numbers and travel eSIMs")),
]
# Real prices, not %1$02d or $1 regex groups.
PRICE_PAT = re.compile(r"(?<!%)(?<!%[0-9])(?<!%[0-9]{2})\$(?:[0-9]|\{[0-9])")
FORMAT_OR_GROUP = re.compile(r"%\d+\$|\$[0-9](?![0-9.,])")

SKIP_DIR = {
    ".git", "build", "artifacts", "node_modules", "internal", "plus",
    "legacyTelecom", "legacy-telecom", "phonelink", "simplex-chat", "m1", "admin",
}
SKIP_FILES = {"399.txt", "398.txt"}  # historical store changelogs, not current 1.3.5
LEGAL_FILE_OK = "KeylineTabs.kt"

def strip_comments_kt(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    text = re.sub(r"//.*?$", "", text, flags=re.M)
    return text

def line_hits(line: str) -> list[str]:
    found = []
    for name, pat in PHRASE_PATS:
        if pat.search(line):
            found.append(name)
    # ignore Android format / regex groups when looking for $
    stripped = FORMAT_OR_GROUP.sub("", line)
    if re.search(r"\$[0-9]", stripped):
        found.append("$ figure")
    return found

def check_text(path: Path, text: str, hits: list[str], *, is_kotlin=False):
    if is_kotlin:
        text = strip_comments_kt(text)
    for i, line in enumerate(text.splitlines(), 1):
        if path.name == LEGAL_FILE_OK and "SimpleX Chat" in line and "Ask SimpleX" not in line:
            continue
        for name in line_hits(line):
            # The Terms' liability cap (section 12) is a legal amount, not a price: owner-approved final text, 28 Nov 2026.
            if name == "$ figure" and path.name == "terms.txt" and "legal" in path.parts and "US$100 OR THE AMOUNT YOU PAID" in line:
                continue
            hits.append(f"{path}:{i}: [{name}] {line.strip()[:200]}")

def walk_sources(roots: list[Path]) -> list[str]:
    hits = []
    for root in roots:
        if not root.exists():
            continue
        for p in root.rglob("*"):
            if not p.is_file():
                continue
            if any(part in SKIP_DIR for part in p.parts):
                continue
            if p.name in SKIP_FILES:
                continue
            if p.suffix.lower() not in {".kt", ".xml", ".html", ".js", ".json", ".txt", ".md"}:
                continue
            if p.name.endswith(".bak.html"):
                continue
            try:
                text = p.read_text(encoding="utf-8", errors="replace")
            except Exception:
                continue
            check_text(p, text, hits, is_kotlin=p.suffix == ".kt")
    return hits

def check_mr_values(mr_root: Path) -> list[str]:
    hits = []
    if not mr_root.exists():
        return hits
    for p in mr_root.glob("*/strings.xml"):
        raw = re.sub(r"<!--.*?-->", "", p.read_text(encoding="utf-8", errors="replace"), flags=re.S)
        for m in re.finditer(r'<string name="([^"]+)">([\s\S]*?)</string>', raw):
            name, val = m.group(1), m.group(2)
            if name == "core_simplexmq_version":
                continue
            if name.startswith("countdown_") or "%1$" in val or "%2$" in val:
                # format specs only; still catch real phrases
                if not any(pat.search(val) for _, pat in PHRASE_PATS):
                    continue
            for label, pat in PHRASE_PATS:
                if pat.search(val):
                    line = raw[:m.start()].count("\n") + 1
                    hits.append(f"{p}:{line}: [{label}] {name}={re.sub(r'\\s+',' ',val)[:160]}")
            stripped = FORMAT_OR_GROUP.sub("", val)
            if re.search(r"\$[0-9]", stripped):
                line = raw[:m.start()].count("\n") + 1
                hits.append(f"{p}:{line}: [$ figure] {name}={re.sub(r'\\s+',' ',val)[:160]}")
    return hits

def check_apk(apk: Path) -> list[str]:
    hits = []
    if not apk.exists():
        return [f"APK missing: {apk}"]
    phrases = [
        "Keyline Plus", "Plus key", "Get a Plus", "Unlock Plus",
        "Ask SimpleX Team", "Ask SimpleX", "SimpleX Team",
        "Chat with the developers",
        "US phone numbers and travel eSIMs",
        "$2.99", "$6.49", "$5.99", "$9.99", "$10/month", "$0.007",
        # Phone Link: a customer APK must never carry the Stripe TEST link or the test-mode note.
        "Test mode: no real charge", "buy.stripe.com/test_",
    ]
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if n in ("resources.arsc",) or n.endswith(".dex") or n.endswith("libsimplex.so"):
                data = z.read(n)
                # utf-8 and utf-16le
                blobs = [data]
                try:
                    blobs.append(data.decode("utf-16le", errors="ignore").encode("utf-8", errors="ignore"))
                except Exception:
                    pass
                text_u8 = data.decode("utf-8", errors="ignore")
                text_u16 = data.decode("utf-16le", errors="ignore")
                hay = text_u8 + "\n" + text_u16
                if n.endswith("libsimplex.so"):
                    if "Ask SimpleX Team" in hay or b"Ask SimpleX Team" in data:
                        hits.append(f"{apk}: {n} still contains Ask SimpleX Team")
                    continue
                for phrase in phrases:
                    if phrase in hay:
                        hits.append(f"{apk}: {n} contains {phrase}")
    return hits

def main():
    root = Path(__file__).resolve().parents[1]
    roots = [p for p in [
        root / "pc-android/src/main",
        root / "pc-identity/src/main",
        root / "metadata/android/en-US",
    ] if p.exists()]
    hits = walk_sources(roots)
    hits += check_mr_values(root / "src/simplex-chat/apps/multiplatform/common/src/commonMain/moko-resources")
    apk = root / "keyline.apk"
    if "--apk" in sys.argv:
        i = sys.argv.index("--apk")
        if i + 1 < len(sys.argv) and not sys.argv[i + 1].startswith("-"):
            apk = Path(sys.argv[i + 1])
        hits += check_apk(apk)
    for h in hits:
        print(h)
    if hits:
        print(f"FAIL: {len(hits)} banned customer-string hits", file=sys.stderr)
        return 1
    print("OK: no banned customer-visible strings in scanned sources" + (" and APK" if "--apk" in sys.argv else ""))
    return 0

if __name__ == "__main__":
    sys.exit(main())
