#!/usr/bin/env python3
"""Keyline 1.3.8: notification small icons (white Keyline mark on transparent, Android status-bar style) and the
lock-screen call wordmark, made from the existing Keyline art (brand/keyline-icon.png and the in-app Keyline wordmark).
Replaces the upstream mark in drawable-*/ntf_icon.png, ntf_service_icon.png and drawable/logo*.png at the same pixel sizes."""
from PIL import Image, ImageFilter
import os
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP = os.path.join(ROOT, "src/simplex-chat/apps/multiplatform")
RES = os.path.join(APP, "android/src/main/res")
IMG = os.path.join(APP, "common/src/commonMain/moko-resources/images")
src = Image.open(os.path.join(ROOT, "brand/keyline-icon.png")).convert("RGB")
# the neon handset + signal line: bright green pixels inside the rounded square
r, g, b = src.split()
mask = Image.eval(Image.merge("RGB", (r, g, b)).convert("L"), lambda v: 0)
px = src.load(); m = mask.load()
W, H = src.size
for y in range(H):
    for x in range(W):
        R, G, B = px[x, y]
        if G > 110 and G > R + 40 and G > B + 20: m[x, y] = 255
bbox = mask.getbbox()
mark = mask.crop(bbox)
side = int(max(mark.size) * 1.12)
sq = Image.new("L", (side, side), 0); sq.paste(mark, ((side - mark.size[0]) // 2, (side - mark.size[1]) // 2))
DENS = {"mdpi": 24, "hdpi": 36, "xhdpi": 48, "xxhdpi": 72, "xxxhdpi": 96}
for d, s in DENS.items():
    a = sq.resize((s * 4, s * 4), Image.LANCZOS).filter(ImageFilter.MaxFilter(max(3, (s * 4) // 24 | 1)))  # thicken so it reads at 24 px
    a = a.resize((s, s), Image.LANCZOS).point(lambda v: 255 if v > 90 else int(v * 255 / 90))
    out = Image.new("RGBA", (s, s), (255, 255, 255, 0)); out.putalpha(a)
    for name in ("ntf_icon", "ntf_service_icon"):
        out.save(f"{RES}/drawable-{d}/{name}.png", optimize=True); print(f"drawable-{d}/{name}.png")
# lock-screen call view logo: the Keyline app icon (rounded square from brand/keyline-icon.png, transparent corners, same
# crop as make_icons.py) centred on the old drawable canvas (768x189 / 768x190) so the layout is unchanged.
from PIL import ImageDraw
BOX = (86, 74, 939, 938); RADIUS = 200 / 853
sqc = src.crop(BOX).resize((1024, 1024), Image.LANCZOS)
big = Image.new("L", (4096, 4096), 0); ImageDraw.Draw(big).rounded_rectangle((0, 0, 4095, 4095), radius=int(RADIUS * 4096), fill=255)
icon = sqc.convert("RGBA"); icon.putalpha(big.resize((1024, 1024), Image.LANCZOS))
for name in ("logo", "logo_light"):
    old = Image.open(f"{RES}/drawable/{name}.png"); W2, H2 = old.size
    c = Image.new("RGBA", old.size, (0, 0, 0, 0)); s2 = H2
    c.alpha_composite(icon.resize((s2, s2), Image.LANCZOS), ((W2 - s2) // 2, 0))
    c.save(f"{RES}/drawable/{name}.png", optimize=True); print(f"drawable/{name}.png", old.size)
# notification large icon (R.drawable.icon, NtfManager / CallService): the Keyline app icon at the same 784x784 size
old = Image.open(f"{RES}/drawable-hdpi/icon.png"); W3 = old.size[0]
c = Image.new("RGBA", old.size, (0, 0, 0, 0)); inner = int(W3 * 44 / 48)
c.alpha_composite(icon.resize((inner, inner), Image.LANCZOS), ((W3 - inner) // 2, (W3 - inner) // 2))
c.save(f"{RES}/drawable-hdpi/icon.png", optimize=True); print("drawable-hdpi/icon.png", old.size)
