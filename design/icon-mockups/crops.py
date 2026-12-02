"""Crop options in style F (paper lines on red, close-up, lines thickened slightly).

Writes crops_sheet.png: a map of each drawing with the part each option shows, and each option as
circle, squircle and small sizes. Writes crops/<n>/ with the same asset files as render.py.
"""
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = Path(__file__).parent
MASKS = HERE / "masks"
LAYER, VIS = 1080, 720
INSET = (LAYER - VIS) // 2
PAPER, INK, RED = (243, 239, 230), (31, 27, 22), (212, 47, 33)
FONT, FONT_B = "C:/Windows/Fonts/segoeui.ttf", "C:/Windows/Fonts/segoeuib.ttf"

DRAWINGS = {
    "red": Image.open(MASKS / "red_ink.png").convert("L"),        # 680 x 935
    "tracing": Image.open(MASKS / "tracing_ink.png").convert("L"),  # 1068 x 1390, black ink only
}

# number: (drawing, centre x, centre y, crop size, note). Crop size 430 on "red" = the F zoom.
OPTIONS = {
    1: ("red", 455, 395, 430, "F as before: right-hand island"),
    2: ("red", 215, 270, 430, "upper-left island in its loop"),
    3: ("red", 465, 215, 430, "top-right arch and small island"),
    4: ("red", 300, 400, 430, "central S-bend"),
    5: ("red", 235, 600, 430, "lower-left island and ripples"),
    6: ("red", 360, 720, 430, "bottom: two islands in the bowl"),
    7: ("red", 465, 610, 430, "right-hand horizontal ripples"),
    8: ("red", 380, 220, 360, "top notch, tighter"),
    9: ("red", 470, 400, 330, "right-hand island, tighter"),
    10: ("tracing", 785, 730, 560, "tracing ink: ringed island"),
    11: ("tracing", 360, 470, 620, "tracing ink: island and fold"),
    12: ("tracing", 755, 340, 620, "tracing ink: peaks"),
}


def crop_layer(drawing, cx, cy, size):
    m = DRAWINGS[drawing]
    h = size // 2
    m = m.crop((cx - h, cy - h, cx + h, cy + h)).filter(ImageFilter.MaxFilter(3))
    return m.resize((LAYER, LAYER), Image.LANCZOS)


def full_layer(mask):
    img = Image.new("RGBA", (LAYER, LAYER), RED + (255,))
    fg = Image.new("RGBA", (LAYER, LAYER), PAPER + (0,))
    fg.putalpha(mask)
    img.alpha_composite(fg)
    return img


def shape_mask(kind, n=VIS):
    big = n * 4
    mk = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(mk)
    if kind == "circle":
        d.ellipse((0, 0, big - 1, big - 1), fill=255)
    else:  # squircle
        t = np.linspace(0, 2 * np.pi, 720)
        x = np.sign(np.cos(t)) * np.abs(np.cos(t)) ** 0.5
        y = np.sign(np.sin(t)) * np.abs(np.sin(t)) ** 0.5
        d.polygon([((a + 1) / 2 * (big - 1), (b + 1) / 2 * (big - 1)) for a, b in zip(x, y)], fill=255)
    return mk.resize((n, n), Image.LANCZOS)


SHAPES = {k: shape_mask(k) for k in ("circle", "squircle")}


def icon(full, kind, px):
    out = Image.new("RGBA", (VIS, VIS), (0, 0, 0, 0))
    out.paste(full.crop((INSET, INSET, INSET + VIS, INSET + VIS)), (0, 0), SHAPES[kind])
    return out.resize((px, px), Image.LANCZOS)


def shadowed(ic):
    pad = 20
    c = Image.new("RGBA", (ic.width + 2 * pad, ic.height + 2 * pad), (0, 0, 0, 0))
    sh = Image.new("RGBA", c.size, (0, 0, 0, 0))
    sh.paste((0, 0, 0, 70), (pad, pad + 5), ic.split()[3])
    c.alpha_composite(sh.filter(ImageFilter.GaussianBlur(8)))
    c.alpha_composite(ic, (pad, pad))
    return c, pad


# ---- render options + assets ----
fulls = {}
for n, (drw, cx, cy, size, note) in OPTIONS.items():
    m = DRAWINGS[drw]
    assert size // 2 <= cx <= m.width - size // 2 and size // 2 <= cy <= m.height - size // 2, n
    mask = crop_layer(drw, cx, cy, size)
    fulls[n] = full_layer(mask)
    out = HERE / "crops" / str(n)
    out.mkdir(parents=True, exist_ok=True)
    fg = Image.new("RGBA", (LAYER, LAYER), PAPER + (0,))
    fg.putalpha(mask)
    fg.resize((432, 432), Image.LANCZOS).save(out / "ic_launcher_foreground_432.png")
    mono = Image.new("RGBA", (LAYER, LAYER), (255, 255, 255, 0))
    mono.putalpha(mask)
    mono.resize((432, 432), Image.LANCZOS).save(out / "ic_launcher_monochrome_432.png")
    (out / "background.txt").write_text("#%02X%02X%02X\n" % RED)
    fulls[n].crop((INSET, INSET, INSET + VIS, INSET + VIS)).convert("RGB").resize(
        (512, 512), Image.LANCZOS).save(out / "play_store_512.png")

# ---- sheet ----
f_title = ImageFont.truetype(FONT_B, 30)
f_num = ImageFont.truetype(FONT_B, 34)
f_lab = ImageFont.truetype(FONT, 18)
f_small = ImageFont.truetype(FONT_B, 22)

MAP_H = 900
maps = {}
for drw, m in DRAWINGS.items():
    scale = MAP_H / m.height
    w = round(m.width * scale)
    img = Image.new("RGBA", (w, MAP_H), RED + (255,))
    fg = Image.new("RGBA", (w, MAP_H), PAPER + (0,))
    fg.putalpha(m.resize((w, MAP_H), Image.LANCZOS).point(lambda v: v * 0.55))
    img.alpha_composite(fg)
    d = ImageDraw.Draw(img)
    for n, (dn, cx, cy, size, _) in OPTIONS.items():
        if dn != drw:
            continue
        r = size * VIS / LAYER / 2 * scale  # radius of the part the circle mask shows
        x, y = cx * scale, cy * scale
        d.ellipse((x - r, y - r, x + r, y + r), outline=(255, 255, 255), width=3)
        d.text((x, y - r + 26), str(n), font=f_num, fill=(255, 255, 255), anchor="mm",
               stroke_width=3, stroke_fill=INK)
    maps[drw] = img

COLW, ROWH, PER_ROW = 330, 290, 4
rows = -(-len(OPTIONS) // PER_ROW)
grid_w = COLW * PER_ROW
map_w = maps["red"].width + maps["tracing"].width + 40
W = 40 + map_w + 40 + grid_w + 40
H = max(110 + MAP_H + 60, 110 + rows * ROWH + 40)
sheet = Image.new("RGBA", (W, H), (250, 249, 246, 255))
d = ImageDraw.Draw(sheet)
d.text((40, 30), "Style F crop options: circles on the drawings mark what the icon shows",
       font=f_title, fill=INK)
x = 40
for drw in ("red", "tracing"):
    sheet.alpha_composite(maps[drw], (x, 110))
    d.text((x, 110 + MAP_H + 14), "red-mounted piece" if drw == "red" else "tracing piece (black ink only)",
           font=f_lab, fill=(90, 85, 78))
    x += maps[drw].width + 40

gx0 = 40 + map_w + 40
for i, (n, (_, _, _, _, note)) in enumerate(OPTIONS.items()):
    gx = gx0 + (i % PER_ROW) * COLW
    gy = 110 + (i // PER_ROW) * ROWH
    d.rounded_rectangle((gx + 6, gy, gx + COLW - 6, gy + ROWH - 14), 16, fill=(240, 237, 230))
    d.text((gx + 22, gy + 14), str(n), font=f_small, fill=INK)
    d.text((gx + 54, gy + 17), note, font=ImageFont.truetype(FONT, 15), fill=(90, 85, 78))
    big = icon(fulls[n], "circle", 168)
    c, pad = shadowed(big)
    sheet.alpha_composite(c, (gx + 20 - pad, gy + 60 - pad))
    sq = icon(fulls[n], "squircle", 96)
    c, pad = shadowed(sq)
    sheet.alpha_composite(c, (gx + 210 - pad, gy + 60 - pad))
    sm = icon(fulls[n], "circle", 48)
    c, pad = shadowed(sm)
    sheet.alpha_composite(c, (gx + 210 - pad, gy + 180 - pad))
    d.text((gx + 270, gy + 204), "48px", font=ImageFont.truetype(FONT, 14), fill=(130, 125, 118), anchor="lm")

sheet.convert("RGB").save(HERE / "crops_sheet.png")
print("done", sheet.size)
