#!/usr/bin/env python3
"""Keyline 1.3.7 brand guard: fail the build if the upstream brand ("SimpleX", "Simple X", any case) is user-visible
anywhere outside Settings → Legal.

  --sources        scan customer source: every locale of the string resources, Kotlin string literals in the
                   customer code (common commonMain/androidMain, android app, pc-android), Android res values.
  --apk PATH       scan a built APK: resources.arsc (all locales), dex string literals that read as UI text,
                   bundled assets, and the core library's display strings that Keyline patches.

  Both modes also fail on upstream host literals (simplex.domains, simplex.chat, simplex.im; any sub-domain) in UI text and
                   links: every locale of the string resources, Kotlin string literals, and the APK's resources.arsc and dex. A literal is
                   allowed only through HOST_ALLOW below (Settings -> Legal, preset servers, protocol/link parsing, preview samples,
                   upstream screens gated by PcBranding.KEYLINE). Anything new fails the build.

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
AAPT2 = sorted(glob.glob(__import__("os").path.join(__import__("os").environ.get("ANDROID_HOME", ""), "build-tools/*/aapt2")))[-1:]

# (file name, substring of the literal) -> reason
ALLOW = {
    ("KeylineTabs.kt", "SimpleX Chat"): "Settings → Legal: AGPL credits and preset operator attribution",
    ("KeylineTabs.kt", "SimpleX relays (preset operator)"): "Settings → Legal: preset operator attribution",
    ("WhatsNewView.kt", ""): "upstream release notes / crowdfunding: never shown, shouldShowWhatsNew and shouldShowInvest return false when PcBranding.KEYLINE",
    ("SimpleXAPI.kt", "SimpleX Chat"): "ServerOperator.sampleData1: compose preview / test sample, never drawn in the app",
    ("SecurityBadge.kt", "SimpleX Chat relay (third party)"): "Legal ruling 1.0.5: in-call badge names the WebRTC relay operator (third party)",
    ("KeylineCorrection.kt", ""): "Legal 27 Nov 2026: the one-time correction about the upstream support chat must name SimpleX Chat",
    # KeyLine 2.0 (27 Nov 2026): this exact notice line, on the consent screen and at the top of Settings → Legal / About
    ("KeylineConsent.kt", "KeyLine is an app for using the SimpleX network."): "2.0 notice line (consent, Legal, About), exact string only",
    ("KeylineConsent.kt", "the app connects to relay servers run by third parties (SimpleX Chat Ltd and Flux), not by KeyLine."): "14.1 Legal consent copy (legal-2.0/consent.txt A): names the relay operators",
    # Zen, 27 Dec 2026: "unless we can generate a simplex link extra. add it" - the extra My QR invite must say it is for SimpleX users
    ("KeylineTabs.kt", "For SimpleX"): "extra My QR invite for SimpleX users: button and copy label (Zen, 27 Dec 2026)",
    ("KeylineTabs.kt", "QR code for SimpleX users"): "extra My QR invite for SimpleX users: QR description",
    ("KeylineTabs.kt", "SimpleX users can scan or open this."): "extra My QR invite for SimpleX users: hint",
}
# 1.0.5 (Legal 27 Nov): string values the old blanket rebrand had turned into FALSE Keyline claims (Trail of Bits audit,
# crowdfunding / investment, supporter badges, network governance) are restored to the upstream wording in every locale.
# They belong to upstream screens Keyline never shows (What's new, invest, badge purchase, gated by PcBranding.KEYLINE);
# the two reachable badge alerts use Keyline's own neutral text instead.
RESTORED_UPSTREAM_KEYS = ["v4_2_security_assessment_desc", "v6_1_better_security_descr", "v6_5_non_profit_governance_descr", "badge_invested",
    "settings_section_title_support", "invest_banner_title", "invest_settings_title", "badge_supports_simplex", "badge_supported_simplex",
    "badges_support_simplex_title", "badges_banner_title", "badges_banner_dismiss_message", "badges_larger_files_longer", "v7_1_invest", "v7_1_supporter_badge_get",
    # Keyline 2.0 (14.1 Legal, 27 Nov 2026): the relay help text under Always use relay must name the relay operator
    "keyline_relay_help"]

def restored_values() -> set[str]:
    vals: set[str] = set()
    inner = ROOT / "src/simplex-chat"
    for p in sorted(glob.glob(str(MP / "common/src/commonMain/moko-resources/*/strings.xml"))):
        raw = Path(p).read_text(encoding="utf-8", errors="replace")
        for k in RESTORED_UPSTREAM_KEYS:
            m = re.search(r'<string name="%s"[^>]*>([\s\S]*?)</string>' % k, raw)
            if m: vals.add(re.sub(r"\s+", " ", m.group(1)).strip())
    return vals
# dex string literals allowed (same reasons as above)
DEX_ALLOW_SUBSTR = [
    "SimpleX Chat Ltd and contributors", "Based on SimpleX Chat, copyright SimpleX Chat Ltd, licensed AGPLv3. Not affiliated with or endorsed by SimpleX Chat Ltd.", "SimpleX Chat relay (third party)", "modified version of the SimpleX Chat app", "SimpleX relays (preset operator)",
    "Operated by SimpleX Chat Ltd", "perated by SimpleX Chat Ltd",
    # WhatsNewView crowdfunding block (never shown in Keyline)
    "SimpleX users have been more than doubling", "Developers already bet on SimpleX", "Every service developers build on SimpleX",
    "SimpleX Chat plans to earn", "make SimpleX Chat and network profitable", "Own a part of", "or ask SimpleX team",
    # Legal 27 Nov 2026 correction notice (KeylineCorrection.kt)
    "relay servers run by third parties (SimpleX Chat Ltd and Flux), not by KeyLine.",  # 2.0 consent (14.1 Legal)
    "carried over from SimpleX Chat", "SimpleX Chat's own fundraising", "SimpleX Chat's support team", "endorsed by SimpleX Chat Ltd",
]
# exact dex literals allowed: the Settings → Legal credits title (KeylineTabsKt.OPEN_SOURCE_CREDITS)
DEX_ALLOW_EXACT = {"SimpleX Chat", "KeyLine is an app for using the SimpleX network.", "For SimpleX", "QR code for SimpleX users", "SimpleX users can scan or open this."}  # 2.0 notice line, exact; My QR For SimpleX invite (Zen, 27 Dec 2026)
CODE_IDENT = re.compile(r"^[A-Za-z0-9_$.:/\\-]*$")  # identifiers, keys, schemes, paths: no spaces

def allowed(fname: str, lit: str) -> bool:
    return any(fname == f and (s == "" or s in lit) for (f, s) in ALLOW)

def strip_kotlin_comments(t: str) -> str:
    t = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), t, flags=re.S)
    return "\n".join(re.sub(r"(?<![:\"])//.*$", "", l) for l in t.splitlines())

# KeyLine 2.0 (27 Nov 2026: "everything changes to KeyLine"): the old spelling must not be user-visible anywhere.
# Capital K + lowercase "line" as a word; identifiers (KeylineTabs), pref keys (KeylineKeepAlive120Migrated), keyline.tech
# and keyline-2.0-*.apk do not match.
OLD_NAME = re.compile(r"(?<![A-Za-z0-9_./:@${])Keyline(?![A-Za-z0-9_])|(?<=\\[nt])Keyline(?![A-Za-z0-9_])")  # ASCII boundaries: "Keylineについて" counts; so does "\nKeyline" (escaped newline)
# dex literals from libraries, not KeyLine UI: androidx CoordinatorLayout's "Keyline index N not found" log message
DEX_OLD_NAME_ALLOW = {"Keyline index "}

WORD_BRAND = re.compile(r"(?<![\w./:@$-])simple\s?x(?![\w./:@-])", re.I)

def looks_visible(lit: str) -> bool:
    """A literal reads as UI text when the brand stands as a word (not inside an identifier, host, scheme or path)."""
    t = re.sub(r"\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*", " ", lit)   # drop string templates
    if not BRAND.search(t) or CODE_IDENT.match(t.strip()):
        return False            # SimplexService::lock, PrivacySimplexLinkMode, simplex:/, simplex_v1, smp8.simplex.im ...
    return bool(WORD_BRAND.search(t))

# Upstream host literals (simplex.domains, simplex.chat, simplex.im and their sub-domains): ratchet, not a clean slate.
# file name -> (max literals allowed in that file, reason). A new file, or more literals than listed, fails the build.
HOST = re.compile(r"(?<![A-Za-z0-9-])(?:[A-Za-z0-9-]+\.)*simplex\.(?:domains|chat|im)(?![A-Za-z0-9-])", re.I)
HOST_ALLOW = {
    # Settings -> Legal and the preset (server) code: kept on purpose
    "KeylineTabs.kt": (1, "Settings -> Legal: upstream privacy policy link"),
    "SimpleXAPI.kt": (7, "preset servers and operators (smp/xftp *.simplex.im), kept"),
    # protocol / link parsing / samples: never shown as text or links
    "Utils.kt": (2, "short-link and connection-link format parsing"),
    "ComposeView.kt": (2, "recognises simplex.chat connection links pasted into the message box"),
    "MigrateToDevice.kt": (1, "archive link format (https://simplex.chat/file), not shown"),
    "QRCode.kt": (1, "compose preview sample"),
    "ContactConnectionInfoView.kt": (2, "compose preview sample"),
    "UserAddressView.kt": (2, "compose preview sample"),
    "SettingsView.kt": (3, "upstream support-chat address, only used in sections gated by !PcBranding.KEYLINE"),
    # upstream screens KeyLine never shows (gated by PcBranding.KEYLINE) or now hidden
    "WhatsNewView.kt": (32, "release notes / crowdfunding: never shown (shouldShowWhatsNew returns false when PcBranding.KEYLINE)"),
    "SetSimplexNameView.kt": (3, "Get SimpleX name screen: entry rows hidden when PcBranding.KEYLINE (2.2.7)"),
    # BASELINE, REVIEW PENDING (HOSS / Zen): reachable learn-more or feature links in upstream screens, left unchanged in 2.2.7
    "AddContactLearnMore.kt": (1, "REVIEW: learn-more link (user guide)"),
    "IncognitoView.kt": (1, "REVIEW: learn-more link (user guide)"),
    "UserAddressLearnMore.kt": (1, "REVIEW: learn-more link (user guide)"),
    "RTCServers.kt": (1, "REVIEW: calls help link"),
    "ProtocolServersView.kt": (1, "REVIEW: run-your-own-server link"),
    "CIFileView.kt": (1, "REVIEW: content-moderation blog link"),
    "ChannelWebPageView.kt": (1, "REVIEW: channel web page preview script URL"),
    "BadgeStore.kt": (2, "REVIEW: supporter-badge purchase URLs"),
    "BadgesHowItWorksView.kt": (1, "REVIEW: supporter-badge blog link"),
    "ChatInfoImage.kt": (1, "REVIEW: crowdfunding link"),
}

def host_literals() -> list[tuple[str, int, str]]:
    """(file, line, literal) for every Kotlin string literal that holds an upstream host."""
    out = []
    roots = [MP / "common/src/commonMain/kotlin", MP / "common/src/androidMain/kotlin", MP / "android/src/main/java",
             ROOT / "pc-android/src/main/kotlin", ROOT / "pc-identity/src/main/kotlin"]
    lit_re = re.compile(r'"((?:[^"\\\n]|\\.)*)"')
    for r in roots:
        for p in sorted(r.rglob("*.kt")):
            for i, line in enumerate(strip_kotlin_comments(p.read_text(encoding="utf-8", errors="replace")).splitlines(), 1):
                if line.strip().startswith(("import ", "package ")):
                    continue
                for m in lit_re.finditer(line):
                    if HOST.search(m.group(1)):
                        out.append((p.name, i, m.group(1)))
    return out

def scan_hosts_sources() -> list[str]:
    hits: list[str] = []
    for p in sorted(glob.glob(str(MP / "common/src/commonMain/moko-resources/*/strings.xml"))) + \
             sorted(glob.glob(str(MP / "android/src/main/res/values*/strings.xml"))) + \
             sorted(glob.glob(str(ROOT / "pc-android/src/main/res/values*/strings.xml"))):
        raw = re.sub(r"<!--.*?-->", "", Path(p).read_text(encoding="utf-8", errors="replace"), flags=re.S)
        for m in re.finditer(r'<(string|item)\b([^>]*)>([\s\S]*?)</\1>', raw):
            if HOST.search(m.group(3)):
                hits.append(f"{p}:{raw[:m.start()].count(chr(10)) + 1}: resource value shows an upstream host: {re.sub(r'\s+', ' ', m.group(3))[:140]}")
    per: dict[str, list[tuple[int, str]]] = {}
    for f, i, lit in host_literals():
        per.setdefault(f, []).append((i, lit))
    for f, lits in sorted(per.items()):
        cap = HOST_ALLOW.get(f)
        if cap is None:
            for i, lit in lits:
                hits.append(f"{f}:{i}: Kotlin literal holds an upstream host (simplex.domains/simplex.chat/simplex.im), not allowed here: {lit[:120]}")
        elif len(lits) > cap[0]:
            hits.append(f"{f}: {len(lits)} upstream-host literals, {cap[0]} allowed ({cap[1]}); new ones: {[l[:60] for _, l in lits[cap[0]:]]}")
    return hits

def scan_hosts_apk(apk: Path) -> list[str]:
    hits: list[str] = []
    known = [re.split(r"\$", lit)[0] for _, _, lit in host_literals()]  # dex keeps the part before a string template
    if AAPT2:
        out = subprocess.run([AAPT2[0], "dump", "strings", str(apk)], capture_output=True).stdout.decode("utf-8", "replace")
        for l in out.splitlines():
            v = l.split(" : ", 1)[-1]
            if HOST.search(v):
                hits.append(f"{apk}: resources.arsc shows an upstream host: {v[:140]}")
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if n.endswith(".dex"):
                for s in re.findall(rb"[\x20-\x7e]{6,}", z.read(n)):
                    t = s.decode("ascii", "ignore")
                    if HOST.search(t) and not any(k in t or t in k or t[1:] in k for k in known if len(k) > 5):  # dex strings may carry a 1-char length prefix
                        hits.append(f"{apk}: {n} string holds an upstream host that no allowed source literal explains: {t[:140]}")
    return hits

def scan_sources() -> list[str]:
    hits: list[str] = scan_hosts_sources()
    # 1. string resources, every locale
    for p in sorted(glob.glob(str(MP / "common/src/commonMain/moko-resources/*/strings.xml"))) + \
             sorted(glob.glob(str(MP / "android/src/main/res/values*/strings.xml"))) + \
             sorted(glob.glob(str(ROOT / "pc-android/src/main/res/values*/strings.xml"))):
        raw = re.sub(r"<!--.*?-->", "", Path(p).read_text(encoding="utf-8", errors="replace"), flags=re.S)
        for m in re.finditer(r'<(string|item)\b([^>]*)>([\s\S]*?)</\1>', raw):
            if any(f'name="{k}"' in m.group(2) for k in RESTORED_UPSTREAM_KEYS):
                continue
            if OLD_NAME.search(m.group(3)):
                hits.append(f"{p}:{raw[:m.start()].count(chr(10)) + 1}: resource value shows the old name Keyline (use KeyLine): {re.sub(r'\s+', ' ', m.group(3))[:140]}")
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
                    if OLD_NAME.search(lit):
                        hits.append(f"{p}:{i}: Kotlin literal shows the old name Keyline (use KeyLine): {lit[:140]}")
                    if looks_visible(lit) and not allowed(p.name, lit):
                        hits.append(f"{p}:{i}: Kotlin literal shows the brand: {lit[:140]}")
    # 3. KeyLine 2.0: launcher label / manifest labels, the app_name placeholder, bundled text assets
    for p in [MP / "android/src/main/AndroidManifest.xml", ROOT / "pc-android/src/main/AndroidManifest.xml"]:
        raw = re.sub(r"<!--.*?-->", "", p.read_text(encoding="utf-8"), flags=re.S)
        for m in re.finditer(r'android:label="([^"]*)"', raw):
            if OLD_NAME.search(m.group(1)): hits.append(f"{p}: android:label shows the old name Keyline: {m.group(1)}")
    for l in (MP / "android/build.gradle.kts").read_text(encoding="utf-8").splitlines():
        if 'manifestPlaceholders["app_name"]' in l and OLD_NAME.search(l): hits.append(f"android/build.gradle.kts: app_name shows the old name Keyline: {l.strip()}")
    for p in sorted((ROOT / "pc-android/src/main/assets").rglob("*")):
        if p.suffix in (".txt", ".json", ".html"):
            for i, l in enumerate(p.read_text(encoding="utf-8", errors="replace").splitlines(), 1):
                if OLD_NAME.search(l) and '"comment"' not in l: hits.append(f"{p}:{i}: bundled text shows the old name Keyline: {l.strip()[:120]}")
    return hits

def scan_apk(apk: Path) -> list[str]:
    hits: list[str] = []
    if not apk.exists():
        return [f"APK missing: {apk}"]
    hits += scan_hosts_apk(apk)
    # aapt2 prints 4-byte characters (emoji) as replacement bytes, so compare without them
    def norm(x: str) -> str: return re.sub(r"\s+", " ", re.sub(r"[\ufffd\U00010000-\U0010ffff]", "", x)).strip()
    allowed_vals = {norm(v.replace("\\'", "'").replace("&amp;", "&")) for v in restored_values()}
    if AAPT2:
        out = subprocess.run([AAPT2[0], "dump", "strings", str(apk)], capture_output=True).stdout.decode("utf-8", "replace")
        for l in out.splitlines():
            v = l.split(" : ", 1)[-1]
            vn = norm(v)
            if OLD_NAME.search(v):
                hits.append(f"{apk}: resources.arsc shows the old name Keyline (use KeyLine): {v[:140]}")
            if BRAND.search(v) and not CODE_IDENT.match(v.strip()) and not any(vn == a or vn in a or a in vn for a in allowed_vals if len(a) > 8):
                hits.append(f"{apk}: resources.arsc shows the brand: {v[:140]}")
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            data = z.read(n)
            if n.endswith(".dex"):
                for s in re.findall(rb"[\x20-\x7e]{6,}", data):
                    t = s.decode("ascii", "ignore")
                    if " " in t and OLD_NAME.search(t) and t not in DEX_OLD_NAME_ALLOW and not re.search(r"https?://", t):
                        hits.append(f"{apk}: {n} UI literal shows the old name Keyline (use KeyLine): {t[:140]}")
                    if " " in t and WORD_BRAND.search(t) and t not in DEX_ALLOW_EXACT and t[1:] not in DEX_ALLOW_EXACT \
                            and not any(a in t for a in DEX_ALLOW_SUBSTR) \
                            and not re.search(r"https?://|cannot be cast|data-simplex|Simplex service (created|destroyed)", t):
                        hits.append(f"{apk}: {n} UI literal shows the brand: {t[:140]}")
            elif n.endswith("libsimplex.so"):
                for needle in (b"Ask SimpleX Team", b"\x00SimpleX links\x00", b"Send questions about SimpleX Chat app"):
                    if needle in data:
                        hits.append(f"{apk}: {n} still contains core display string {needle!r}")
            elif n == "assets/keyline-licenses.txt":
                pass  # Legal 14.1: "View full licenses", opened only from Settings → Legal (the AGPL/third-party notices must name upstream)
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
