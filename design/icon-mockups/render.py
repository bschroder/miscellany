"""Build Android launcher icon variants from the contour drawings, plus mockup sheets.

Adaptive icon geometry: a 108dp layer, of which the launcher mask shows the centre 72dp
(circle, squircle, rounded square depending on the phone). Rendered at 10 px/dp.

Outputs:
  variants/<key>/ic_launcher_foreground_432.png   xxxhdpi foreground (ink on transparent)
  variants/<key>/ic_launcher_monochrome_432.png   themed-icon layer (alpha only)
  variants/<key>/background.txt                    background colour
  variants/<key>/play_store_512.png                Play Store icon (full square)
  sheet.png                                        every variant x shape x size
  homescreen.png                                   the variants on light and dark wallpapers
"""
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = Path(__file__).parent
MASKS = HERE / "masks"
VAR = HERE / "variants"
LAYER = 1080          # 108dp at 10 px/dp
VIS = 720             # the 72dp the mask shows
INSET = (LAYER - VIS) // 2

PAPER = (243, 239, 230)
INK = (31, 27, 22)
RED = (212, 47, 33)
TEAL = (47, 74, 69)      # the app's current icon_bg
PENCIL = (128, 130, 138)

FONT = "C:/Windows/Fonts/segoeui.ttf"
FONT_B = "C:/Windows/Fonts/segoeuib.ttf"


def load(name):
    return Image.open(MASKS / f"{name}.png").convert("L")


def square(mask, cx, cy, size, thicken=0):
    """Crop a size x size square centred on (cx, cy) and scale to the full 108dp layer."""
    m = mask.crop((cx - size // 2, cy - size // 2, cx + size // 2, cy + size // 2))
    if thicken:
        m = m.filter(ImageFilter.MaxFilter(thicken))
    return m.resize((LAYER, LAYER), Image.LANCZOS)


def scale_alpha(m, k):
    return m.point(lambda v: int(v * k))


def tinted(mask, rgb):
    layer = Image.new("RGBA", mask.size, rgb + (0,))
    layer.putalpha(mask)
    return layer


red_ink = load("red_ink")
tr_ink, tr_ghost = load("tracing_ink"), load("tracing_ghost")

# key: (title, background, [(mask, colour)], monochrome mask)
VARIANTS = {}

m = square(red_ink, 340, 455, 680)
VARIANTS["A"] = ("Contours, ink on paper", PAPER, [(m, INK)], m)
VARIANTS["B"] = ("Contours, paper on red", RED, [(m, PAPER)], m)

m = square(red_ink, 455, 395, 430, thicken=3)
VARIANTS["C"] = ("Detail (island), paper on teal", TEAL, [(m, PAPER)], m)
VARIANTS["F"] = ("Detail (island), paper on red", RED, [(m, PAPER)], m)
VARIANTS["G"] = ("Detail (island), ink on paper", PAPER, [(m, INK)], m)

ink = square(tr_ink, 560, 650, 1000)
ghost = square(tr_ghost, 560, 650, 1000)
mono = Image.fromarray(np.maximum(np.asarray(ink), np.asarray(ghost) * 0.45).astype(np.uint8))
VARIANTS["D"] = ("Tracing, two layers on paper", PAPER, [(ghost, PENCIL), (ink, INK)], mono)
VARIANTS["E"] = ("Tracing, two layers on red", RED,
                 [(scale_alpha(ghost, 0.55), PAPER), (ink, INK)], mono)


def full_layer(bg, layers):
    img = Image.new("RGBA", (LAYER, LAYER), bg + (255,))
    for mask, col in layers:
        img.alpha_composite(tinted(mask, col))
    return img


def foreground(layers):
    img = Image.new("RGBA", (LAYER, LAYER), (0, 0, 0, 0))
    for mask, col in layers:
        img.alpha_composite(tinted(mask, col))
    return img


# ---- launcher mask shapes, drawn at VIS px ----
def shape_mask(kind, n=VIS):
    big = n * 4
    mk = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(mk)
    if kind == "circle":
        d.ellipse((0, 0, big - 1, big - 1), fill=255)
    elif kind == "rounded":
        d.rounded_rectangle((0, 0, big - 1, big - 1), radius=int(big * 0.22), fill=255)
    elif kind == "squircle":
        t = np.linspace(0, 2 * np.pi, 720)
        e = 2 / 4.0
        x = np.sign(np.cos(t)) * np.abs(np.cos(t)) ** e
        y = np.sign(np.sin(t)) * np.abs(np.sin(t)) ** e
        pts = [((xi + 1) / 2 * (big - 1), (yi + 1) / 2 * (big - 1)) for xi, yi in zip(x, y)]
        d.polygon(pts, fill=255)
    return mk.resize((n, n), Image.LANCZOS)


SHAPES = {k: shape_mask(k) for k in ("circle", "squircle", "rounded")}


def launcher_icon(full, kind, px):
    vis = full.crop((INSET, INSET, INSET + VIS, INSET + VIS))
    out = Image.new("RGBA", (VIS, VIS), (0, 0, 0, 0))
    out.paste(vis, (0, 0), SHAPES[kind])
    return out.resize((px, px), Image.LANCZOS)


def themed_icon(mono, px, dark=False):
    """Android 13+ themed icon: the system tints the monochrome layer from the wallpaper."""
    bg, fg = ((44, 50, 40), (205, 226, 190)) if dark else ((220, 234, 208), (40, 60, 32))
    full = Image.new("RGBA", (LAYER, LAYER), bg + (255,))
    full.alpha_composite(tinted(mono, fg))
    return launcher_icon(full, "circle", px)


def shadowed(icon):
    pad = 24
    canvas = Image.new("RGBA", (icon.width + pad * 2, icon.height + pad * 2), (0, 0, 0, 0))
    sh = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    sh.paste((0, 0, 0, 70), (pad, pad + 6), icon.split()[3])
    canvas.alpha_composite(sh.filter(ImageFilter.GaussianBlur(9)))
    canvas.alpha_composite(icon, (pad, pad))
    return canvas, pad


fulls = {}
for key, (title, bg, layers, mono) in VARIANTS.items():
    full = full_layer(bg, layers)
    fulls[key] = full
    out = VAR / key
    out.mkdir(parents=True, exist_ok=True)
    foreground(layers).resize((432, 432), Image.LANCZOS).save(out / "ic_launcher_foreground_432.png")
    mono_img = Image.new("RGBA", (LAYER, LAYER), (255, 255, 255, 0))
    mono_img.putalpha(mono)
    mono_img.resize((432, 432), Image.LANCZOS).save(out / "ic_launcher_monochrome_432.png")
    (out / "background.txt").write_text("#%02X%02X%02X\n" % bg)
    # Play Store: 512 square, full bleed, Play applies its own rounding. Uses the visible 72dp.
    full.crop((INSET, INSET, INSET + VIS, INSET + VIS)).convert("RGB").resize(
        (512, 512), Image.LANCZOS).save(out / "play_store_512.png")


# ---- sheet: rows = variants; columns = shapes at 192, sizes 96/48, themed ----
f_title = ImageFont.truetype(FONT_B, 30)
f_head = ImageFont.truetype(FONT, 20)
f_lab = ImageFont.truetype(FONT, 18)

COLS = [("full 108dp layer", None), ("circle", 192), ("squircle", 192), ("rounded", 192),
        ("96 px", 96), ("48 px", 48), ("themed light", 192), ("themed dark", 192)]
ROW_H, LEFT, TOP = 300, 280, 110
widths = [260, 240, 240, 240, 140, 100, 240, 240]
W = LEFT + sum(widths) + 30
H = TOP + ROW_H * len(VARIANTS) + 20
sheet = Image.new("RGBA", (W, H), (250, 249, 246, 255))
d = ImageDraw.Draw(sheet)
d.text((30, 28), "Miscellany launcher icon: candidates from the contour drawings", font=f_title, fill=INK)
x = LEFT
for (label, _), w in zip(COLS, widths):
    d.text((x + w // 2, TOP - 22), label, font=f_head, fill=(110, 105, 98), anchor="mm")
    x += w

for r, (key, (title, bg, layers, mono)) in enumerate(VARIANTS.items()):
    y0 = TOP + r * ROW_H
    cy = y0 + ROW_H // 2
    if r:
        d.line((30, y0, W - 30, y0), fill=(226, 222, 214), width=1)
    d.text((30, cy - 30), key, font=ImageFont.truetype(FONT_B, 44), fill=INK)
    words, line, lines = title.split(), "", []
    for wd in words:
        if d.textlength(line + " " + wd, font=f_lab) > 190 and line:
            lines.append(line)
            line = wd
        else:
            line = (line + " " + wd).strip()
    lines.append(line)
    for i, ln in enumerate(lines):
        d.text((80, cy - 22 + i * 24), ln, font=f_lab, fill=(90, 85, 78))
    x = LEFT
    for (label, px), w in zip(COLS, widths):
        if label.startswith("full"):
            lay = fulls[key].resize((216, 216), Image.LANCZOS)
            sheet.alpha_composite(lay, (x + (w - 216) // 2, cy - 108))
            # mark the 72dp visible zone
            o = (x + (w - 216) // 2 + 36, cy - 72)
            d.ellipse((o[0], o[1], o[0] + 144, o[1] + 144), outline=(255, 255, 255), width=2)
            d.ellipse((o[0] - 1, o[1] - 1, o[0] + 145, o[1] + 145), outline=(0, 0, 0, 90), width=1)
        elif label.startswith("themed"):
            ic = themed_icon(mono, px, dark=label.endswith("dark"))
            if label.endswith("dark"):
                d.rounded_rectangle((x + 10, cy - 115, x + w - 10, cy + 115), 18, fill=(28, 30, 27))
            c, pad = shadowed(ic)
            sheet.alpha_composite(c, (x + (w - ic.width) // 2 - pad, cy - ic.height // 2 - pad))
        else:
            kind = label if label in SHAPES else "circle"
            ic = launcher_icon(fulls[key], kind, px)
            c, pad = shadowed(ic)
            sheet.alpha_composite(c, (x + (w - px) // 2 - pad, cy - px // 2 - pad))
        x += w
sheet.convert("RGB").save(HERE / "sheet.png")


# ---- home screen: each variant at a realistic size next to a few placeholder apps ----
def placeholder(col, glyph, px, kind):
    full = Image.new("RGBA", (LAYER, LAYER), col + (255,))
    gd = ImageDraw.Draw(full)
    gd.text((LAYER // 2, LAYER // 2), glyph, font=ImageFont.truetype(FONT_B, 300),
            fill=(255, 255, 255), anchor="mm")
    return launcher_icon(full, kind, px)


def wallpaper(w, h, top, bottom):
    a = np.linspace(0, 1, h)[:, None, None]
    arr = np.array(top)[None, None, :] * (1 - a) + np.array(bottom)[None, None, :] * a
    return Image.fromarray(np.repeat(arr, w, axis=1).astype(np.uint8)).convert("RGBA")


PANEL_W, PANEL_H, ICON = 760, 800, 150
others = [((234, 67, 53), "N"), ((66, 133, 244), "M"), ((52, 168, 83), "C"), ((251, 188, 5), "P")]
panels = []
for name, top, bottom, label_col, kind in [
        ("light", (214, 222, 230), (236, 228, 214), (30, 30, 30), "circle"),
        ("dark", (24, 28, 36), (54, 44, 40), (240, 240, 240), "squircle")]:
    p = wallpaper(PANEL_W, PANEL_H, top, bottom)
    pd = ImageDraw.Draw(p)
    pd.text((28, 22), f"{name} wallpaper, {kind} mask", font=f_head, fill=label_col)
    keys = list(VARIANTS)
    slots = keys + [None] * 3
    for i, key in enumerate(slots[:12]):
        col, row = i % 4, i // 4
        cx = 95 + col * 190
        cy = 150 + row * 240
        if key:
            ic = launcher_icon(fulls[key], kind, ICON)
            lab = f"Miscellany {key}"
        else:
            c, g = others[i - len(keys)]
            ic = placeholder(c, g, ICON, kind)
            lab = ["Notes", "Mail", "Calendar", "Photos"][i - len(keys)]
        c, pad = shadowed(ic)
        p.alpha_composite(c, (cx - ICON // 2 - pad, cy - ICON // 2 - pad))
        pd.text((cx, cy + ICON // 2 + 22), lab, font=f_lab, fill=label_col, anchor="mm")
    panels.append(p)
home = Image.new("RGBA", (PANEL_W * 2 + 60, PANEL_H + 40), (250, 249, 246, 255))
home.alpha_composite(panels[0], (20, 20))
home.alpha_composite(panels[1], (PANEL_W + 40, 20))
home.convert("RGB").save(HERE / "homescreen.png")
print("done")
