#!/usr/bin/env python3
"""KeyLine 2.0 RELEASE gate (not run for local test builds): the bundled Terms of Use and Privacy Policy must be
owner-approved finals. Fails while KeylineConsent.LEGAL_DRAFT is true, or the bundled texts still carry DRAFT markers
or unfilled [BRACKETED] decisions ([STATE], [EFFECTIVE DATE], ...). 14.1 Legal drafts: build-1.1.0/legal-2.0/.
Usage: check-keyline-legal-approved.py [--apk PATH]"""
import re, sys, zipfile
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "pc-android/src/main/assets/legal"
DOCS = ["terms.txt", "privacy-2.0.txt"]
MARK = re.compile(r"\bDRAFT\b|\[(?:STATE|DATE)\]|Not live\.|remove before publishing|PLACEHOLDER|CHANGE LIST")
# "[EFFECTIVE DATE]" stays in the bundled texts on purpose: the app fills it from the single constant KeylineConsent.EFFECTIVE_DATE.

def check_texts(named) -> list[str]:
    hits = []
    for name, text in named:
        for i, l in enumerate(text.splitlines(), 1):
            if MARK.search(l): hits.append(f"{name}:{i}: not approved for release: {l.strip()[:100]}")
    return hits

def main() -> int:
    hits = []
    src = (ROOT / "pc-android/src/main/kotlin/pc/android/home/KeylineConsent.kt").read_text()
    if re.search(r"const val LEGAL_DRAFT = true", src):
        hits.append("KeylineConsent.LEGAL_DRAFT = true: Terms/Privacy are 14.1 drafts pending the owner's OK")
    m = re.search(r'const val EFFECTIVE_DATE = "([^"]*)"', src)
    if not m or not m.group(1).strip() or "[" in m.group(1):
        hits.append("KeylineConsent.EFFECTIVE_DATE is not set (fill the one constant at release, e.g. \"1 December 2026\")")
    tabs = (ROOT / "pc-android/src/main/kotlin/pc/android/home/KeylineTabs.kt").read_text(encoding="utf-8")
    if re.search(r'const val CONTACT_URI = "[^"]*PLACEHOLDER', tabs):
        hits.append("KeylineTabs.CONTACT_URI is still a placeholder (Settings > Legal > Contact KeyLine): set the chosen email or web form")
    hits += check_texts((d, (ASSETS / d).read_text(encoding="utf-8")) for d in DOCS)
    # 2.0: store listing text (F-Droid/fastlane) is a 14.1 draft until the marker file is removed after review
    fl = ROOT / "src/simplex-chat/fastlane/metadata/android/en-US/DRAFT-14.1-REVIEW.txt"
    if fl.exists(): hits.append(f"{fl}: store listing text is a draft pending 14.1 review (upstream images removed; KeyLine images still to add)")
    if "--apk" in sys.argv:
        apk = sys.argv[sys.argv.index("--apk") + 1]
        with zipfile.ZipFile(apk) as z:
            hits += check_texts((f"{apk}!assets/legal/{d}", z.read(f"assets/legal/{d}").decode("utf-8", "replace")) for d in DOCS)
    for h in hits: print(h)
    if hits:
        print(f"FAIL: legal documents not approved for release ({len(hits)} markers). Local test builds are fine.", file=sys.stderr)
        return 1
    print("OK: legal documents approved for release")
    return 0

if __name__ == "__main__":
    sys.exit(main())
