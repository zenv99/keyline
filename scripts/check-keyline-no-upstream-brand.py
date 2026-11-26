import os
#!/usr/bin/env python3
"""Keyline 1.3.7 brand guard: fail the build if the upstream brand ("SimpleX", "Simple X", any case) is user-visible
anywhere outside Settings → Legal.

  --sources        scan customer source: every locale of the string resources, Kotlin string literals in the
                   customer code (common commonMain/androidMain, android app, pc-android), Android res values.
  --apk PATH       scan a built APK: resources.arsc (all locales), dex string literals that read as UI text,
                   bundled assets, and the core library's display strings that Keyline patches.

Not counted as user-visible (protocol / compatibility identifiers, never drawn): package and class names, URI schemes
(simplex:/), relay host names inside connection links, preference keys, JSON serial names, log tags, database names.
Runtime text from the core (names, item text, relay hosts) is covered by KeylineCoreFreshProfileTest + KeylineBrand.

Allowed, with the reason, in ALLOW below: Settings → Legal credits (AGPL attribution), and upstream screens that
Keyline builds never show (gated by PcBranding.KEYLINE).
"""
from __future__ import annotations
import re, subprocess, sys, zipfile, glob
from pathlib import Path

BRAND = re.compile(r"simple\s?x", re.I)
ROOT = Path(__file__).resolve().parents[1]
MP = ROOT / "src/simplex-chat/apps/multiplatform"
AAPT2 = sorted(glob.glob((Path(os.environ.get("ANDROID_HOME", "/opt/android-sdk")) / "build-tools/*/aapt2").as_posix()))[-1:]

# (file name, substring of the literal) -> reason
ALLOW = {
    ("KeylineTabs.kt", "SimpleX Chat"): "Settings → Legal: AGPL credits and preset operator attribution",
    ("KeylineTabs.kt", "SimpleX relays (preset operator)"): "Settings → Legal: preset operator attribution",
    ("WhatsNewView.kt", ""): "upstream release notes / crowdfunding: never shown, shouldShowWhatsNew and shouldShowInvest return false when PcBranding.KEYLINE",
    ("SimpleXAPI.kt", "SimpleX Chat"): "ServerOperator.sampleData1: compose preview / test sample, never drawn in the app",
}
# dex string literals allowed (same reasons as above)
DEX_ALLOW_SUBSTR = [
    "SimpleX Chat Ltd and contributors", "modified version of the SimpleX Chat app", "SimpleX relays (preset operator)",
    "Operated by SimpleX Chat Ltd", "perated by SimpleX Chat Ltd",
    # WhatsNewView crowdfunding block (never shown in Keyline)
    "SimpleX users have been more than doubling", "Developers already bet on SimpleX", "Every service developers build on SimpleX",
    "SimpleX Chat plans to earn", "make SimpleX Chat and network profitable", "Own a part of", "or ask SimpleX team",
]
# exact dex literals allowed: the Settings → Legal credits title (KeylineTabsKt.OPEN_SOURCE_CREDITS)
DEX_ALLOW_EXACT = {"SimpleX Chat"}
CODE_IDENT = re.compile(r"^[A-Za-z0-9_$.:/\\-]*$")  # identifiers, keys, schemes, paths: no spaces

def allowed(fname: str, lit: str) -> bool:
    return any(fname == f and (s == "" or s in lit) for (f, s) in ALLOW)

def strip_kotlin_comments(t: str) -> str:
    t = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), t, flags=re.S)
    return "\n".join(re.sub(r"(?<![:\"])//.*$", "", l) for l in t.splitlines())

WORD_BRAND = re.compile(r"(?<![\w./:@$-])simple\s?x(?![\w./:@-])", re.I)

def looks_visible(lit: str) -> bool:
    """A literal reads as UI text when the brand stands as a word (not inside an identifier, host, scheme or path)."""
    t = re.sub(r"\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*", " ", lit)   # drop string templates
    if not BRAND.search(t) or CODE_IDENT.match(t.strip()):
        return False            # SimplexService::lock, PrivacySimplexLinkMode, simplex:/, simplex_v1, smp8.simplex.im ...
    return bool(WORD_BRAND.search(t))

def scan_sources() -> list[str]:
    hits: list[str] = []
    # 1. string resources, every locale
    for p in sorted(glob.glob(str(MP / "common/src/commonMain/moko-resources/*/strings.xml"))) + \
             sorted(glob.glob(str(MP / "android/src/main/res/values*/strings.xml"))) + \
             sorted(glob.glob(str(ROOT / "pc-android/src/main/res/values*/strings.xml"))):
        raw = re.sub(r"<!--.*?-->", "", Path(p).read_text(encoding="utf-8", errors="replace"), flags=re.S)
        for m in re.finditer(r'<(string|item)\b([^>]*)>([\s\S]*?)</\1>', raw):
            if BRAND.search(m.group(3)):
                line = raw[:m.start()].count("\n") + 1
                hits.append(f"{p}:{line}: resource value shows the brand: {re.sub(r'\\s+', ' ', m.group(3))[:140]}")
    # 2. Kotlin string literals in customer code
    roots = [MP / "common/src/commonMain/kotlin", MP / "common/src/androidMain/kotlin", MP / "android/src/main/java",
             ROOT / "pc-android/src/main/kotlin", ROOT / "pc-identity/src/main/kotlin"]
    lit_re = re.compile(r'"((?:[^"\\\n]|\\.)*)"')
    for r in roots:
        for p in sorted(r.rglob("*.kt")):
            text = strip_kotlin_comments(p.read_text(encoding="utf-8", errors="replace"))
            for i, line in enumerate(text.splitlines(), 1):
                s = line.strip()
                if s.startswith(("import ", "package ")) or "Log." in s or "SerialName(" in s or "TAG" in s:
                    continue
                for m in lit_re.finditer(line):
                    lit = m.group(1)
                    if looks_visible(lit) and not allowed(p.name, lit):
                        hits.append(f"{p}:{i}: Kotlin literal shows the brand: {lit[:140]}")
    return hits

def scan_apk(apk: Path) -> list[str]:
    hits: list[str] = []
    if not apk.exists():
        return [f"APK missing: {apk}"]
    if AAPT2:
        out = subprocess.run([AAPT2[0], "dump", "strings", str(apk)], capture_output=True).stdout.decode("utf-8", "replace")
        for l in out.splitlines():
            v = l.split(" : ", 1)[-1]
            if BRAND.search(v) and not CODE_IDENT.match(v.strip()):
                hits.append(f"{apk}: resources.arsc shows the brand: {v[:140]}")
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            data = z.read(n)
            if n.endswith(".dex"):
                for s in re.findall(rb"[\x20-\x7e]{6,}", data):
                    t = s.decode("ascii", "ignore")
                    if " " in t and WORD_BRAND.search(t) and t not in DEX_ALLOW_EXACT and t[1:] not in DEX_ALLOW_EXACT \
                            and not any(a in t for a in DEX_ALLOW_SUBSTR) \
                            and not re.search(r"https?://|cannot be cast|data-simplex|Simplex service (created|destroyed)", t):
                        hits.append(f"{apk}: {n} UI literal shows the brand: {t[:140]}")
            elif n.endswith("libsimplex.so"):
                for needle in (b"Ask SimpleX Team", b"\x00SimpleX links\x00", b"Send questions about SimpleX Chat app"):
                    if needle in data:
                        hits.append(f"{apk}: {n} still contains core display string {needle!r}")
            elif n.startswith("assets/") and n.endswith((".html", ".json", ".txt")):
                t = data.decode("utf-8", "ignore")
                for m in re.finditer(r">([^<]*)<", t):
                    if BRAND.search(m.group(1)):
                        hits.append(f"{apk}: {n} visible text shows the brand: {m.group(1)[:120]}")
    return hits

def main() -> int:
    hits: list[str] = []
    if "--sources" in sys.argv:
        hits += scan_sources()
    for i, a in enumerate(sys.argv):
        if a == "--apk":
            hits += scan_apk(Path(sys.argv[i + 1]))
    for h in hits:
        print(h)
    if hits:
        print(f"FAIL: {len(hits)} user-visible upstream-brand hits (rule: nothing outside Settings → Legal)", file=sys.stderr)
        return 1
    print("OK: no user-visible upstream brand" + (" in sources" if "--sources" in sys.argv else "") + (" in APK" if "--apk" in sys.argv else ""))
    return 0

if __name__ == "__main__":
    sys.exit(main())
