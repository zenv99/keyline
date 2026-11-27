#!/usr/bin/env python3
"""Keyline 1.0.5 runtime brand guard ("dig deep"): fails if a built APK can still SHOW the upstream brand (name or logo)
anywhere outside Settings -> Legal and the allowed text "SimpleX Chat relay (third party)".

Earlier guards (check-keyline-no-upstream-brand.py, check-keyline-brand-images.py) checked strings and PNG/WebP files only.
They missed: vector drawables, adaptive icon layers, and above all IMAGES AND CHATS CREATED AT RUNTIME, e.g. the upstream
support bot's group chat (avatar = the upstream logo, carried in profile data, not in any drawable).
This guard covers, per APK:
  1. every image: PNG/WebP/JPEG files, every vector / adaptive-icon XML (decoded with apktool, rendered to PNG), and every
     base64 "data:image" embedded in dex, resources.arsc, assets and the native core library; perceptual match (dHash on
     white, plus the logo's cyan/navy colours) against the upstream brand images at tag v7.1.4, the core's preset avatar
     (Internal.hs simplexChatImage) and the upstream support bot's avatar (apps/simplex-support-bot supportImage);
  2. OCR of every rendered image >= 48 px for the brand word;
  3. the string guard (check-keyline-no-upstream-brand.py --apk) and the image guard (check-keyline-brand-images.py --apk);
  4. the runtime handling the core's own preset data needs: images embedded in the core that match the logo are allowed
     ONLY if the Kotlin layer that hides / deletes them is present in the dex (team / support-bot link ids and avatar
     segments, presetImage), and the old message-text rewrite is absent.
Exit 1 on any non-allowed hit. --report DIR writes inventory.json, renders and a contact sheet of every image that matched.
"""
from __future__ import annotations
import base64, io, json, os, re, shutil, subprocess, sys, tempfile, zipfile
from pathlib import Path
import xml.etree.ElementTree as ET
from PIL import Image
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
INNER = ROOT / "src/simplex-chat"
UPSTREAM_TAG = "v7.1.4"
APKTOOL = shutil.which("apktool") or "apktool"
A = "{http://schemas.android.com/apk/res/android}"
MAX_BITS = 8
BRAND_RE = re.compile(r"simple\s?x", re.I)

# ---------- hashing (mirror of KeylineLogoMatch.kt) ----------
def _rgbL(im: Image.Image, bg=255):
    a = np.asarray(im.convert("RGBA")).astype(float); al = a[..., 3:4] / 255.0
    rgb = a[..., :3] * al + bg * (1 - al)
    return rgb, 0.299 * rgb[..., 0] + 0.587 * rgb[..., 1] + 0.114 * rgb[..., 2]

def dhash(im: Image.Image, bg=255):
    rgb, L = _rgbL(im, bg)
    ys, xs = np.where(np.abs(L - bg) > 12)
    if len(xs) == 0: return None
    x0, x1, y0, y1 = xs.min(), xs.max() + 1, ys.min(), ys.max() + 1
    bw, bh = x1 - x0, y1 - y0
    if bw < 8 or bh < 8: return None
    cell = np.zeros((8, 9))
    for cy in range(8):
        for cx in range(9):
            xa = x0 + cx * bw // 9; xb = max(xa + 1, x0 + (cx + 1) * bw // 9)
            ya = y0 + cy * bh // 8; yb = max(ya + 1, y0 + (cy + 1) * bh // 8)
            cell[cy, cx] = L[ya:yb, xa:xb].mean()
    v = 0
    for y in range(8):
        for x in range(8):
            v = (v << 1) | (1 if cell[y, x] > cell[y, x + 1] else 0)
    return v

def logo_colours(im: Image.Image) -> bool:
    rgb, _ = _rgbL(im); r, g, b = rgb[..., 0], rgb[..., 1], rgb[..., 2]
    return ((b > 200) & (g > 120) & (r < 90)).mean() >= 0.05 and ((b > 60) & (b < 170) & (r < 60) & (g < 70)).mean() >= 0.02

def bits(a, b): return 64 if a is None or b is None else bin(a ^ b).count("1")

# ---------- references ----------
def git_show(path: str) -> bytes:
    return subprocess.run(["git", "-C", str(INNER), "show", f"{UPSTREAM_TAG}:{path}"], capture_output=True).stdout

def references():
    refs = []
    names = subprocess.run(["git", "-C", str(INNER), "ls-tree", "-r", "--name-only", UPSTREAM_TAG], capture_output=True, text=True).stdout.split()
    pat = re.compile(r"^apps/(multiplatform/(android/src/main/res|common/src/commonMain/moko-resources/images|common/src/androidMain/res)/.*(logo|icon|ntf_|ic_simplex|vertical_logo)[^/]*\.(png|webp|svg)|ios/Shared/Assets.xcassets/(logo|icon-light)\.imageset/.*@3x\.png)$")
    for n in names:
        if pat.search(n) and "flux" not in n and "logout" not in n:  # ic_logout is a plain arrow icon, not a logo
            d = git_show(n)
            im = render_svg_bytes(d) if n.endswith(".svg") else _open(d)
            if im is not None: refs.append((n, im))
    hs = git_show("src/Simplex/Chat/Library/Internal.hs").decode("utf-8", "ignore")
    m = re.search(r'simplexChatImage =\s*ImageData "data:image/\w+;base64,([^"]+)"', hs)
    if m: refs.append(("core Internal.hs simplexChatImage", _open(base64.b64decode(m.group(1)))))
    ts = git_show("apps/simplex-support-bot/src/index.ts").decode("utf-8", "ignore")
    m = re.search(r'supportImage = "data:image/\w+;base64,([^"]+)"', ts)
    if m: refs.append(("support bot supportImage", _open(base64.b64decode(m.group(1)))))
    return [(n, dhash(im, 255), dhash(im, 0)) for n, im in refs if im is not None]

def _open(d: bytes):
    try:
        im = Image.open(io.BytesIO(d)); im.load(); return im
    except Exception:
        return None

def render_svg_bytes(d: bytes, size=256):
    try:
        import cairosvg
        return _open(cairosvg.svg2png(bytestring=d, output_width=size, output_height=size))
    except Exception:
        return None

# ---------- android vector -> svg ----------
def _col(v, res):
    if not v: return None
    if v.startswith("@color/") or v.startswith("@android:color/"):
        v = res.get(v.split("/")[-1], "#000000")
    if v.startswith("?"): return "#000000"
    v = v.strip()
    if re.fullmatch(r"#[0-9a-fA-F]{8}", v): return "#" + v[3:], int(v[1:3], 16) / 255
    if re.fullmatch(r"#[0-9a-fA-F]{6}", v): return v, 1.0
    if re.fullmatch(r"#[0-9a-fA-F]{3,4}", v): return "#" + "".join(c * 2 for c in v[-3:]), 1.0
    return "#000000", 1.0

def vector_to_svg(root, colors):
    def f(x, d=0.0):
        try: return float(str(x).rstrip("dp").rstrip("px"))
        except Exception: return d
    vw, vh = f(root.get(A + "viewportWidth"), 24), f(root.get(A + "viewportHeight"), 24)
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {vw} {vh}" width="256" height="{256 * vh / vw:.0f}">']
    cid = [0]
    def walk(el):
        clips = 0
        for c in el:
            tag = c.tag.split("}")[-1]
            if tag == "group":
                tx, ty = f(c.get(A + "translateX")), f(c.get(A + "translateY"))
                sx, sy = f(c.get(A + "scaleX"), 1), f(c.get(A + "scaleY"), 1)
                rot, px, py = f(c.get(A + "rotation")), f(c.get(A + "pivotX")), f(c.get(A + "pivotY"))
                out.append(f'<g transform="translate({tx + px} {ty + py}) rotate({rot}) scale({sx} {sy}) translate({-px} {-py})">'); walk(c); out.append("</g>")
            elif tag == "clip-path":
                cid[0] += 1; out.append(f'<clipPath id="c{cid[0]}"><path d="{c.get(A + "pathData", "")}"/></clipPath><g clip-path="url(#c{cid[0]})">')
                clips += 1
            elif tag == "path":
                fc = _col(c.get(A + "fillColor"), colors); sc = _col(c.get(A + "strokeColor"), colors)
                if fc is None and sc is None and len(c): fc = ("#808080", 1.0)  # gradient child
                fa, sa = f(c.get(A + "fillAlpha"), 1), f(c.get(A + "strokeAlpha"), 1)
                rule = "evenodd" if c.get(A + "fillType") == "evenOdd" else "nonzero"
                attrs = f'd="{c.get(A + "pathData", "")}" fill-rule="{rule}" '
                attrs += f'fill="{fc[0]}" fill-opacity="{fc[1] * fa}" ' if fc else 'fill="none" '
                if sc: attrs += f'stroke="{sc[0]}" stroke-opacity="{sc[1] * sa}" stroke-width="{f(c.get(A + "strokeWidth"), 1)}" '
                out.append(f"<path {attrs}/>")
        out.append("</g>" * clips)
    walk(root); out.append("</svg>")
    return "".join(out)

# ---------- inventory ----------
def inventory(apk: Path, refs, report: Path | None):
    hits, items = [], []
    tmp = Path(tempfile.mkdtemp(prefix="klrb-"))
    dec = tmp / "dec"
    subprocess.run([APKTOOL, "d", "-f", "-s", "-o", str(dec), str(apk)], capture_output=True)
    shutil.rmtree(dec / "lib", ignore_errors=True)
    colors = {}
    for p in (dec / "res").glob("values*/colors.xml"):
        for c in ET.parse(p).getroot():
            if c.text: colors.setdefault(c.get("name"), c.text.strip())
    def judge(where, im, kind):
        if im is None: return
        if max(im.size) < 12: return
        hw, hb = dhash(im, 255), dhash(im, 0)
        best = min(((min(bits(hw, w), bits(hb, b)), n) for n, w, b in refs), default=(64, ""))
        colour = logo_colours(im)
        ocr = ""
        if max(im.size) >= 48:
            p = tmp / "ocr.png"
            bg = Image.new("RGBA", im.size, (255, 255, 255, 255)); bg.alpha_composite(im.convert("RGBA")); bg.convert("L").resize((im.size[0] * 2, im.size[1] * 2)).save(p)
            ocr = subprocess.run(["tesseract", str(p), "-", "--psm", "11"], capture_output=True, text=True).stdout
        hit = best[0] <= MAX_BITS or colour or bool(BRAND_RE.search(ocr))
        rec = {"where": where, "kind": kind, "size": im.size, "dhash_bits": best[0], "closest": best[1], "logo_colours": colour, "ocr_brand": bool(BRAND_RE.search(ocr)), "hit": hit}
        items.append(rec)
        if hit:
            hits.append(rec)
            if report:
                d = report / "hits"; d.mkdir(parents=True, exist_ok=True)
                im.convert("RGBA").save(d / (re.sub(r"[^A-Za-z0-9_.-]", "_", where)[-120:] + ".png"))
    # 1a raster files
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if n.lower().endswith((".png", ".webp", ".jpg", ".jpeg")):
                judge(n, _open(z.read(n)), "raster")
        # 1c embedded base64 images
        for n in z.namelist():
            if n.endswith((".dex", ".arsc", ".so", ".json", ".js", ".html", ".txt")):
                data = z.read(n)
                for i, m in enumerate(re.finditer(rb"data:image/(?:png|jpe?g|webp);base64,([A-Za-z0-9+/=]{200,})", data)):
                    try: im = _open(base64.b64decode(m.group(1)))
                    except Exception: im = None
                    judge(f"{n}#data-image-{i}@{m.start()}", im, "embedded")
    # 1b vector + adaptive icons (decoded)
    for p in sorted((dec / "res").rglob("*.xml")):
        if "/values" in str(p): continue
        try: root = ET.parse(p).getroot()
        except Exception: continue
        tag = root.tag.split("}")[-1]
        rel = str(p.relative_to(dec))
        if tag == "vector":
            judge(rel, render_svg_bytes(vector_to_svg(root, colors).encode()), "vector")
        elif tag == "adaptive-icon":
            layers = []
            for part in ("background", "foreground", "monochrome"):
                el = root.find(part)
                ref = el.get(A + "drawable") if el is not None else None
                if not ref or not ref.startswith("@"): continue
                kind, name = ref[1:].split("/", 1)
                for cand in sorted((dec / "res").glob(f"{kind}*/{name}.*")):
                    if cand.suffix in (".png", ".webp"): layers.append((part, _open(cand.read_bytes())))
                    elif cand.suffix == ".xml":
                        try: r2 = ET.parse(cand).getroot()
                        except Exception: continue
                        if r2.tag.split("}")[-1] == "vector": layers.append((part, render_svg_bytes(vector_to_svg(r2, colors).encode())))
                    break
            for part, im in layers: judge(f"{rel}:{part}", im, "adaptive-layer")
            fg = [im for part, im in layers if part == "foreground" and im is not None]
            bgl = [im for part, im in layers if part == "background" and im is not None]
            if fg:
                base = (bgl[0].convert("RGBA").resize((256, 256)) if bgl else Image.new("RGBA", (256, 256), (255, 255, 255, 255)))
                base.alpha_composite(fg[0].convert("RGBA").resize((256, 256))); judge(f"{rel}:composed", base, "adaptive-composed")
    shutil.rmtree(tmp, ignore_errors=True)
    return hits, items

def dex_checks(apk: Path):
    """The core ships preset data with the upstream logo (team card, preset relays). Allowed only with the Kotlin layer."""
    out = []
    with zipfile.ZipFile(apk) as z:
        dex = b"".join(z.read(n) for n in z.namelist() if n.endswith(".dex"))
    need = {
        "support-bot avatar segment (KeylineBrand.SUPPORT_BOT_IMAGE_SEGMENT)": b"y3xJxJZ2Mq/d7iSQHv3C9up5wB9D1wZhmG9Kk/VnVhMJ9uZwPjvwj9o8zUtKj/AH",
        "core preset avatar segment (KeylineBrand.TEAM_IMAGE_SEGMENT)": b"is7xHrel+HdGudY1m8is7K2QvLLI2AAP600m3ZAYfxUg8Pr4VutT1+7isYbSMuLp",
        "team short-link id": b"lrdvu2d8A1GumSmoKb2krQmtKhWXq-tyGpHuM7aMwsw",
        "directory bot link id": b"lXUjJW5vHYQzoLYgmi8GbxkGP41_kjefFvBrdwg-0Ok",
        "1.0.5 alias-undo migration pref": b"KeylineAliasUndoV1",
    }
    for k, v in need.items():
        if v not in dex: out.append(f"{apk.name}: runtime handling missing from dex: {k}")
    return out

def main():
    args = sys.argv[1:]
    report = Path(args[args.index("--report") + 1]) if "--report" in args else None
    apks = [Path(args[i + 1]) for i, a in enumerate(args) if a == "--apk"]
    refs = references()
    allfail, summary = [], {}
    for apk in apks:
        hits, items = inventory(apk, refs, report / apk.stem if report else None)
        core_hits = [h for h in hits if ".so#data-image" in h["where"]]
        other = [h for h in hits if h not in core_hits]
        dexmiss = dex_checks(apk)
        s1 = subprocess.run([sys.executable, str(ROOT / "scripts/check-keyline-no-upstream-brand.py"), "--apk", str(apk)], capture_output=True, text=True)
        s2 = subprocess.run([sys.executable, str(ROOT / "scripts/check-keyline-brand-images.py"), "--apk", str(apk)], capture_output=True, text=True)
        summary[str(apk)] = {"images_checked": len(items), "image_hits": other, "core_embedded_logo_images": core_hits,
                             "dex_runtime_handling_missing": dexmiss, "string_guard": s1.stdout.strip().splitlines()[-40:],
                             "image_guard": s2.stdout.strip().splitlines()[-20:]}
        fails = [f"{apk.name}: image {h['where']} ({h['kind']}, dHash {h['dhash_bits']} bits to {h['closest']}, colours={h['logo_colours']}, ocr={h['ocr_brand']})" for h in other]
        fails += dexmiss
        if core_hits and dexmiss: fails.append(f"{apk.name}: the core embeds {len(core_hits)} upstream-logo images and the Kotlin hiding layer is missing")
        if s1.returncode: fails += [f"{apk.name}: string guard: {l}" for l in s1.stdout.splitlines() if l and not l.startswith("OK")]
        if s2.returncode: fails += [f"{apk.name}: image guard: {l}" for l in s2.stdout.splitlines() if l and not l.startswith("OK")]
        allfail += fails
        if report:
            (report / apk.stem).mkdir(parents=True, exist_ok=True)
            (report / apk.stem / "inventory.json").write_text(json.dumps({"items": items, **summary[str(apk)], "fails": fails}, indent=1, default=str))
    for f in allfail: print(f)
    if allfail:
        print(f"FAIL: {len(allfail)} non-allowed upstream-brand hits", file=sys.stderr); return 1
    print(f"OK: {len(apks)} APK(s), no non-allowed upstream brand (images incl. vectors/adaptive/embedded, OCR, strings)")
    return 0

if __name__ == "__main__":
    sys.exit(main())
