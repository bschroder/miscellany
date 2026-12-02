"""Install an icon option as the app's launcher icon.

Usage:
  python export_icon.py 4        a crop option from crops.py (number), no border
  python export_icon.py frame    a border option from borders.py (key: mount_ink, frame, ring, ...)

Writes mipmap-<density>/ic_launcher_foreground.png and ic_launcher_monochrome.png (108dp layers)
into app/src/main/res, and play_store_512.png next to this script. The background colour is
@color/icon_bg in values/themes.xml; the script says if it needs changing.
"""
import re
import shutil
import sys
from pathlib import Path

from PIL import Image

HERE = Path(__file__).parent
RES = HERE.parents[1] / "app" / "src" / "main" / "res"
DENSITIES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}

choice = sys.argv[1] if len(sys.argv) > 1 else "4"


def layer(masks_and_colours, size):
    img = Image.new("RGBA", size, (0, 0, 0, 0))
    for m, col in masks_and_colours:
        t = Image.new("RGBA", size, col + (0,))
        t.putalpha(m)
        img.alpha_composite(t)
    return img


if choice.isdigit():
    import crops  # noqa: E402  (renders the options; gives us the full-resolution layers)

    drw, cx, cy, size, note = crops.OPTIONS[int(choice)]
    mask = crops.crop_layer(drw, cx, cy, size)  # 1080 px = 108dp at 10 px/dp
    layers, mono_mask, bg = [(mask, crops.PAPER)], mask, crops.RED
    store = HERE / "crops" / choice / "play_store_512.png"
else:
    import borders  # noqa: E402

    note, bg, layers, mono_mask = borders.V[choice]
    store = HERE / "borders" / choice / "play_store_512.png"

size = mono_mask.size
fg = layer(layers, size)
mono = Image.new("RGBA", size, (255, 255, 255, 0))
mono.putalpha(mono_mask)

for dens, px in DENSITIES.items():
    d = RES / f"mipmap-{dens}"
    d.mkdir(exist_ok=True)
    fg.resize((px, px), Image.LANCZOS).save(d / "ic_launcher_foreground.png", optimize=True)
    mono.resize((px, px), Image.LANCZOS).save(d / "ic_launcher_monochrome.png", optimize=True)

shutil.copyfile(store, HERE / "play_store_512.png")

want = "#FF%02X%02X%02X" % bg
themes = (RES / "values" / "themes.xml").read_text()
have = re.search(r'<color name="icon_bg">(#\w+)</color>', themes).group(1)
print(f"installed {choice} ({note}); icon_bg is {have}" + ("" if have.upper() == want else f", should be {want}"))
