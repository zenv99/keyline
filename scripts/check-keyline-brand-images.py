#!/usr/bin/env python3
"""Keyline 1.3.8 brand guard for IMAGES: fail if an upstream brand mark (logo, wordmark, app/notification icon) is still
shipped as an image, in the sources or inside a built APK.

Reference: perceptual hashes (dHash, 64 bit, on white and on black) of the upstream brand images at upstream tag
7.1.4 (62ea5dc), stored in scripts/upstream-brand-image-hashes.json. Regenerate with --make-ref (needs the inner repo).

  --sources      every PNG/WebP/SVG under android res, moko images and pc-android res
  --apk PATH     every PNG/WebP inside the APK (resource names are shrunk by R8, so content is compared, not names)

A hit = exact SHA-256 match with an upstream brand file, or a dHash within MAX_DIST bits on both backgrounds.
Images that are tiny (< 12 px) or nearly blank are skipped (they can't show a mark).
"""
from __future__ import annotations
import hashlib, io, json, re, subprocess, sys, zipfile
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
MP = ROOT / "src/simplex-chat/apps/multiplatform"
REF = Path(__file__).with_name("upstream-brand-image-hashes.json")
UPSTREAM = "62ea5dc"
MAX_DIST = 6
# Never shipped on, or drawn by, the Android app (reason recorded for the reviewer):
ALLOW = {
    "ic_simplex.svg": "desktop window icon (DesktopApp.kt), desktop target only; not referenced by Android code",
    "ic_simplex_tray_dot.svg": "desktop tray icon (DesktopTray.kt), desktop target only",
    "ic_simplex_tray_dot_light.svg": "desktop tray icon (DesktopTray.kt), desktop target only",
    "ic_simplex_tray_light.svg": "desktop tray icon (DesktopTray.kt), desktop target only",
}
BRAND_NAME = re.compile(r"(^|/)(logo|logo_light|ntf_icon|ntf_service_icon|icon|icon_round|icon_foreground|icon_dark_blue[a-z_]*|"
                        r"ic_simplex[a-z_]*|vertical_logo|icon_foreground_common|ic_launcher[a-z_]*)(@[0-9.]+x)?\.(png|webp|svg)$")
DIRS = ["apps/multiplatform/android/src/main/res", "apps/multiplatform/common/src/commonMain/moko-resources/images",
        "apps/multiplatform/common/src/commonMain/resources", "apps/multiplatform/android/src/main/ic_launcher-web.png"]

def dhash(im: Image.Image, bg) -> int | None:
    im = im.convert("RGBA")
    if im.size[0] < 12 or im.size[1] < 12:
        return None
    base = Image.new("RGBA", im.size, bg + (255,)); base.alpha_composite(im)
    g = base.convert("L")
    bbox = Image.eval(g, lambda v: 255 if abs(v - (255 if bg[0] else 0)) > 12 else 0).getbbox()
    if not bbox:
        return None
    g = g.crop(bbox)
    if g.size[0] < 8 or g.size[1] < 8:
        return None
    s = g.resize((9, 8), Image.LANCZOS); px = list(s.get_flattened_data() if hasattr(s, 'get_flattened_data') else s.getdata())
    h = 0
    for y in range(8):
        for x in range(8):
            h = (h << 1) | (1 if px[y * 9 + x] > px[y * 9 + x + 1] else 0)
    return h

def hashes(data: bytes):
    out = {"sha": hashlib.sha256(data).hexdigest()}
    try:
        im = Image.open(io.BytesIO(data)); im.load()
        out["w"] = dhash(im, (255, 255, 255)); out["b"] = dhash(im, (0, 0, 0))
    except Exception:
        pass
    return out

def make_ref() -> int:
    inner = MP.parents[1]
    names = subprocess.run(["git", "-C", str(inner), "ls-tree", "-r", "--name-only", UPSTREAM], capture_output=True, text=True).stdout.split()
    ref = []
    for n in names:
        if any(n.startswith(d) for d in DIRS) and BRAND_NAME.search(n):
            data = subprocess.run(["git", "-C", str(inner), "show", f"{UPSTREAM}:{n}"], capture_output=True).stdout
            h = hashes(data); h["name"] = n; ref.append(h)
    REF.write_text(json.dumps(ref, indent=1))
    print(f"wrote {len(ref)} upstream brand image hashes to {REF.name}")
    return 0

def dist(a, b):
    return 64 if a is None or b is None else bin(a ^ b).count("1")

def match(h, ref):
    for r in ref:
        if h["sha"] == r["sha"]:
            return f"identical to upstream {r['name']}"
        dw, db = dist(h.get("w"), r.get("w")), dist(h.get("b"), r.get("b"))
        both = [d for d, a, b in ((dw, h.get("w"), r.get("w")), (db, h.get("b"), r.get("b"))) if a is not None and b is not None]
        if both and all(d <= MAX_DIST for d in both):
            return f"looks like upstream {r['name']} (dHash {dw}/{db} bits)"
    return None

def scan_sources(ref):
    hits = []
    roots = [MP / "android/src/main/res", MP / "common/src/commonMain/moko-resources/images", ROOT / "pc-android/src/main/res"]
    for r in roots:
        for p in sorted(r.rglob("*")):
            if p.suffix.lower() in (".png", ".webp", ".svg") and p.is_file() and p.name not in ALLOW:
                m = match(hashes(p.read_bytes()), ref)
                if m:
                    hits.append(f"{p.relative_to(ROOT)}: {m}")
    return hits

def scan_apk(apk: Path, ref):
    hits = []
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if n.lower().endswith((".png", ".webp")):
                m = match(hashes(z.read(n)), ref)
                if m:
                    hits.append(f"{apk.name}:{n}: {m}")
    return hits

def main():
    if "--make-ref" in sys.argv:
        return make_ref()
    ref = json.loads(REF.read_text())
    hits = []
    if "--sources" in sys.argv:
        hits += scan_sources(ref)
    for i, a in enumerate(sys.argv):
        if a == "--apk":
            hits += scan_apk(Path(sys.argv[i + 1]), ref)
    for h in hits:
        print(h)
    if hits:
        print(f"FAIL: {len(hits)} upstream brand images", file=sys.stderr); return 1
    print("OK: no upstream brand images" + (" in sources" if "--sources" in sys.argv else "") + (" in APK" if "--apk" in sys.argv else ""))
    return 0

if __name__ == "__main__":
    sys.exit(main())
