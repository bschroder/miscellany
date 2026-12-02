"""Border options for the chosen crop (4, central S-bend), style F.

Adaptive icons don't know the phone's mask shape, so every border sits inside the 66dp safe
zone and keeps the same shape whatever mask is applied. Writes borders_sheet.png and
borders/<key>/ assets (foreground, monochrome, background colour, Play Store 512).
"""
from pathlib import Path

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

HERE = Path(__file__).parent
LAYER, VIS = 1080, 720            # 108dp / 72dp at 10 px/dp
INSET = (LAYER - VIS) // 2
DP = 10
PAPER, INK, RED = (243, 239, 230), (31, 27, 22), (212, 47, 33)
FONT, FONT_B = "C:/Windows/Fonts/segoeui.ttf", "C:/Windows/Fonts/segoeuib.ttf"

SRC = Image.open(HERE / "masks" / "red_ink.png").convert("L")
CX, CY, SIZE = 300, 400, 430      # crop 4


def lines(region_px, out_px, thicken=3):
    """The part of crop 4 the icon currently shows (the visible 72dp), scaled to out_px."""
    s = round(SIZE * VIS / LAYER) if region_px is None else region_px
    m = SRC.crop((CX - s // 2, CY - s // 2, CX + s // 2, CY + s // 2))
    if thicken:
        m = m.filter(ImageFilter.MaxFilter(thicken))
    return m.resize((out_px, out_px), Image.LANCZOS)


def blank():
    return Image.new("L", (LAYER, LAYER), 0)


def centred(img):
    out = blank()
    out.paste(img, ((LAYER - img.width) // 2, (LAYER - img.height) // 2))
    return out


def shape(kind, dp, radius_dp=0):
    """Filled shape mask of `dp` size centred on the layer, drawn 4x and downsampled."""
    big = LAYER * 4
    mk = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(mk)
    h = dp * DP * 4 / 2
    box = (big / 2 - h, big / 2 - h, big / 2 + h, big / 2 + h)
    if kind == "circle":
        d.ellipse(box, fill=255)
    else:
        d.rounded_rectangle(box, radius=radius_dp * DP * 4, fill=255)
    return mk.resize((LAYER, LAYER), Image.LANCZOS)


def ring(kind, outer_dp, width_dp, radius_dp=0):
    inner_r = max(radius_dp - width_dp, 0)
    return ImageChops.subtract(shape(kind, outer_dp, radius_dp), shape(kind, outer_dp - 2 * width_dp, inner_r))


def mul(a, b):
    return ImageChops.multiply(a, b)


def full_lines():
    """Full-bleed crop 4 as installed now (108dp layer)."""
    return lines(SIZE, LAYER)


# Each variant: background colour, list of (alpha mask, colour) layers, monochrome mask.
V = {}

fl = full_lines()
V["now"] = ("No border (installed now)", RED, [(fl, PAPER)], fl)

# Mount: a paper card on the red, like the piece in its red mount. 50dp card, 6dp corners.
card = shape("rounded", 50, 6)
inner = centred(lines(None, 50 * DP))
V["mount_ink"] = ("Mount: ink on paper card", RED, [(card, PAPER), (mul(inner, card), INK)],
                  ImageChops.subtract(card, inner))
V["mount_red"] = ("Mount: red lines on paper card", RED, [(card, PAPER), (mul(inner, card), RED)],
                  ImageChops.subtract(card, inner))

# Narrow mount: a bigger card, thinner red margin.
card2 = shape("rounded", 54, 9)
inner2 = centred(lines(None, 54 * DP))
V["mount_wide"] = ("Mount, bigger card: ink on paper", RED, [(card2, PAPER), (mul(inner2, card2), INK)],
                   ImageChops.subtract(card2, inner2))

# Ring: lines clipped to a circle, a red gap, then a paper ring.
clip = shape("circle", 54)
V["ring"] = ("Ring: lines in a circle, paper ring", RED,
             [(mul(fl, clip), PAPER), (ring("circle", 64, 2.2), PAPER)],
             ImageChops.lighter(mul(fl, clip), ring("circle", 64, 2.2)))

# Frame: lines clipped to a rounded square, a red gap, then a paper frame.
clip_sq = shape("rounded", 42, 5)
frame = ring("rounded", 50, 2.2, 8)
V["frame"] = ("Frame: lines in a square, paper frame", RED,
              [(mul(fl, clip_sq), PAPER), (frame, PAPER)],
              ImageChops.lighter(mul(fl, clip_sq), frame))

# Full-bleed lines with a paper edge just inside the safe zone.
edge = ring("circle", 66, 3)
V["edge"] = ("Full bleed with a paper ring at the edge", RED,
             [(fl, PAPER), (ring("circle", 72, 3.5), RED), (edge, PAPER)],
             ImageChops.lighter(mul(fl, shape("circle", 59)), edge))


# ---------- rendering ----------
def compose(bg, layers):
    img = Image.new("RGBA", (LAYER, LAYER), bg + (255,))
    for m, col in layers:
        t = Image.new("RGBA", (LAYER, LAYER), col + (0,))
        t.putalpha(m)
        img.alpha_composite(t)
    return img


def mask_shape(kind, n=VIS):
    big = n * 4
    mk = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(mk)
    if kind == "circle":
        d.ellipse((0, 0, big - 1, big - 1), fill=255)
    elif kind == "rounded":
        d.rounded_rectangle((0, 0, big - 1, big - 1), radius=int(big * 0.22), fill=255)
    else:
        t = np.linspace(0, 2 * np.pi, 720)
        x = np.sign(np.cos(t)) * np.abs(np.cos(t)) ** 0.5
        y = np.sign(np.sin(t)) * np.abs(np.sin(t)) ** 0.5
        d.polygon([((a + 1) / 2 * (big - 1), (b + 1) / 2 * (big - 1)) for a, b in zip(x, y)], fill=255)
    return mk.resize((n, n), Image.LANCZOS)


MASKS = {k: mask_shape(k) for k in ("circle", "squircle", "rounded")}


def icon(full, kind, px):
    out = Image.new("RGBA", (VIS, VIS), (0, 0, 0, 0))
    out.paste(full.crop((INSET, INSET, INSET + VIS, INSET + VIS)), (0, 0), MASKS[kind])
    return out.resize((px, px), Image.LANCZOS)


def themed(mono, px, dark):
    bg, fg = ((44, 50, 40), (205, 226, 190)) if dark else ((220, 234, 208), (40, 60, 32))
    return icon(compose(bg, [(mono, fg)]), "circle", px)


def shadowed(ic):
    pad = 22
    c = Image.new("RGBA", (ic.width + 2 * pad, ic.height + 2 * pad), (0, 0, 0, 0))
    sh = Image.new("RGBA", c.size, (0, 0, 0, 0))
    sh.paste((0, 0, 0, 70), (pad, pad + 5), ic.split()[3])
    c.alpha_composite(sh.filter(ImageFilter.GaussianBlur(8)))
    c.alpha_composite(ic, (pad, pad))
    return c, pad


fulls = {}
for key, (title, bg, layers, mono) in V.items():
    fulls[key] = compose(bg, layers)
    out = HERE / "borders" / key
    out.mkdir(parents=True, exist_ok=True)
    fg = Image.new("RGBA", (LAYER, LAYER), (0, 0, 0, 0))
    for m, col in layers:
        t = Image.new("RGBA", (LAYER, LAYER), col + (0,))
        t.putalpha(m)
        fg.alpha_composite(t)
    fg.resize((432, 432), Image.LANCZOS).save(out / "ic_launcher_foreground_432.png")
    mo = Image.new("RGBA", (LAYER, LAYER), (255, 255, 255, 0))
    mo.putalpha(mono)
    mo.resize((432, 432), Image.LANCZOS).save(out / "ic_launcher_monochrome_432.png")
    (out / "background.txt").write_text("#%02X%02X%02X\n" % bg)
    fulls[key].crop((INSET, INSET, INSET + VIS, INSET + VIS)).convert("RGB").resize(
        (512, 512), Image.LANCZOS).save(out / "play_store_512.png")

f_title = ImageFont.truetype(FONT_B, 30)
f_head = ImageFont.truetype(FONT, 20)
f_lab = ImageFont.truetype(FONT, 18)
f_key = ImageFont.truetype(FONT_B, 36)

COLS = [("108dp layer", 216), ("circle", 192), ("squircle", 192), ("rounded", 192),
        ("96 px", 96), ("48 px", 48), ("themed light", 192), ("themed dark", 192)]
widths = [260, 240, 240, 240, 140, 100, 240, 240]
ROW_H, LEFT, TOP = 280, 300, 110
W = LEFT + sum(widths) + 30
H = TOP + ROW_H * len(V) + 20
sheet = Image.new("RGBA", (W, H), (250, 249, 246, 255))
d = ImageDraw.Draw(sheet)
d.text((30, 28), "Crop 4 with border options (dashed circle = 66dp safe zone)", font=f_title, fill=INK)
x = LEFT
for (label, _), w in zip(COLS, widths):
    d.text((x + w // 2, TOP - 22), label, font=f_head, fill=(110, 105, 98), anchor="mm")
    x += w

for r, (key, (title, bg, layers, mono)) in enumerate(V.items()):
    y0 = TOP + r * ROW_H
    cy = y0 + ROW_H // 2
    if r:
        d.line((30, y0, W - 30, y0), fill=(226, 222, 214), width=1)
    letter = "·" if key == "now" else "ABCDEFG"[r - 1]
    d.text((30, cy - 26), letter, font=f_key, fill=INK)
    words, line, out_lines = title.split(), "", []
    for wd in words:
        if d.textlength((line + " " + wd).strip(), font=f_lab) > 200 and line:
            out_lines.append(line)
            line = wd
        else:
            line = (line + " " + wd).strip()
    out_lines.append(line)
    for i, ln in enumerate(out_lines):
        d.text((78, cy - 12 * len(out_lines) + i * 24), ln, font=f_lab, fill=(90, 85, 78))
    x = LEFT
    for (label, px), w in zip(COLS, widths):
        if label.startswith("108"):
            lay = fulls[key].resize((px, px), Image.LANCZOS)
            ox, oy = x + (w - px) // 2, cy - px // 2
            sheet.alpha_composite(lay, (ox, oy))
            r66 = 66 / 108 * px / 2
            cxp, cyp = ox + px / 2, oy + px / 2
            for a in range(0, 360, 12):  # dashed safe-zone circle
                d.arc((cxp - r66, cyp - r66, cxp + r66, cyp + r66), a, a + 6, fill=(255, 255, 255), width=2)
        elif label.startswith("themed"):
            dark = label.endswith("dark")
            if dark:
                d.rounded_rectangle((x + 10, cy - 115, x + w - 10, cy + 115), 18, fill=(28, 30, 27))
            ic = themed(mono, px, dark)
            c, pad = shadowed(ic)
            sheet.alpha_composite(c, (x + (w - px) // 2 - pad, cy - px // 2 - pad))
        else:
            ic = icon(fulls[key], label if label in MASKS else "circle", px)
            c, pad = shadowed(ic)
            sheet.alpha_composite(c, (x + (w - px) // 2 - pad, cy - px // 2 - pad))
        x += w

sheet.convert("RGB").save(HERE / "borders_sheet.png")
print("done", sheet.size)
