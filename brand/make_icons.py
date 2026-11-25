#!/usr/bin/env python3
"""Generates Keyline launcher icons + in-app logos from brand/keyline-icon.png (M6). Re-run after changing the source PNG."""
from PIL import Image, ImageDraw, ImageFont
import os, sys
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP = os.path.join(ROOT, "src/simplex-chat/apps/multiplatform")
RES = os.path.join(APP, "android/src/main/res")
IMG = os.path.join(APP, "common/src/commonMain/moko-resources/images")
src = Image.open(os.path.join(ROOT, "brand/keyline-icon.png")).convert("RGB")
BOX = (86, 74, 939, 938); RADIUS = 200 / 853          # rounded square in the source art
sq = src.crop(BOX).resize((1024, 1024), Image.LANCZOS)

def rounded(img, radius_frac=RADIUS):
    s = img.size[0]; big = Image.new("L", (s * 4, s * 4), 0)
    ImageDraw.Draw(big).rounded_rectangle((0, 0, s * 4 - 1, s * 4 - 1), radius=int(radius_frac * s * 4), fill=255)
    out = img.convert("RGBA"); out.putalpha(big.resize((s, s), Image.LANCZOS)); return out

def circle(img):
    s = img.size[0]; big = Image.new("L", (s * 4, s * 4), 0); ImageDraw.Draw(big).ellipse((0, 0, s * 4 - 1, s * 4 - 1), fill=255)
    out = img.convert("RGBA"); out.putalpha(big.resize((s, s), Image.LANCZOS)); return out

icon = rounded(sq)                                      # 1024 RGBA, transparent corners
# full-bleed art for the round icon: zoom slightly so the circle shows only the navy field
round_art = circle(sq.crop((40, 40, 984, 984)).resize((1024, 1024), Image.LANCZOS))
DENS = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
written = []
def save(im, path): os.makedirs(os.path.dirname(path), exist_ok=True); im.save(path, optimize=True); written.append(os.path.relpath(path, ROOT))

for d, f in DENS.items():
    leg = int(48 * f); fg = int(108 * f)
    for name in ("icon", "icon_dark_blue"):
        # legacy launcher icons (pre-API 26 and installer fallbacks): 48dp with ~2dp padding
        canvas = Image.new("RGBA", (leg, leg), (0, 0, 0, 0)); inner = int(leg * 44 / 48)
        canvas.alpha_composite(icon.resize((inner, inner), Image.LANCZOS), ((leg - inner) // 2, (leg - inner) // 2)); save(canvas, f"{RES}/mipmap-{d}/{name}.png")
        save(round_art.resize((leg, leg), Image.LANCZOS), f"{RES}/mipmap-{d}/{name}_round.png")
        # adaptive foreground: the rounded square at 78/108 on a navy background (mask shows the central ~72dp)
        canvas = Image.new("RGBA", (fg, fg), (0, 0, 0, 0)); inner = int(fg * 78 / 108)
        canvas.alpha_composite(icon.resize((inner, inner), Image.LANCZOS), ((fg - inner) // 2, (fg - inner) // 2)); save(canvas, f"{RES}/mipmap-{d}/{name}_foreground.png")

# in-app images (moko-resources, @4x)
def wordmark(text_rgb, path, w=768, h=190):
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0)); s = h - 10
    im.alpha_composite(icon.resize((s, s), Image.LANCZOS), (0, 5))
    font = ImageFont.truetype("/usr/share/fonts/truetype/sand-box/google/Inter/Inter-VariableFont_opsz,wght.ttf", 132)
    try: font.set_variation_by_name("Bold")
    except Exception: pass
    ImageDraw.Draw(im).text((s + 34, h // 2), "Keyline", font=font, fill=text_rgb + (255,), anchor="lm"); save(im, path)
wordmark((10, 20, 58), f"{IMG}/logo@4x.png")              # light theme: navy text
wordmark((236, 242, 255), f"{IMG}/logo_light@4x.png")     # dark theme: near-white text
save(icon.resize((180, 180), Image.LANCZOS), f"{IMG}/ic_simplex_dark@4x.png")
save(icon.resize((300, 300), Image.LANCZOS), f"{IMG}/ic_simplex_light@4x.png")
save(Image.new("RGBA", (432, 432), (0, 0, 0, 0)).copy() if False else (lambda c: (c.alpha_composite(icon.resize((336, 336), Image.LANCZOS), (48, 48)), c)[1])(Image.new("RGBA", (432, 432), (0, 0, 0, 0))), f"{IMG}/icon_foreground_common@4x.png")
for k, px in ((1, 8), (2, 16), (3, 24)): save(icon.resize((px, px), Image.LANCZOS), f"{IMG}/vertical_logo@{k}x.png")
save(icon.resize((256, 256), Image.LANCZOS), os.path.join(ROOT, "pc-android/src/main/res/drawable-nodpi/keyline_logo.png"))
print("\n".join(written))
