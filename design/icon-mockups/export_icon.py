"""Install one crop option from crops.py as the app's launcher icon.

Usage: python export_icon.py <option number>
Writes mipmap-<density>/ic_launcher_foreground.png and ic_launcher_monochrome.png (108dp layers)
into app/src/main/res, and play_store_512.png next to this script. The background colour is
@color/icon_bg in values/themes.xml.
"""
import sys
from pathlib import Path

from PIL import Image

HERE = Path(__file__).parent
RES = HERE.parents[1] / "app" / "src" / "main" / "res"
DENSITIES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}

sys.argv += [] if len(sys.argv) > 1 else ["4"]
n = int(sys.argv[1])

import crops  # noqa: E402  (renders the options; gives us the full-resolution layers)

drw, cx, cy, size, note = crops.OPTIONS[n]
mask = crops.crop_layer(drw, cx, cy, size)  # 1080 px = 108dp at 10 px/dp

fg = Image.new("RGBA", mask.size, crops.PAPER + (0,))
fg.putalpha(mask)
mono = Image.new("RGBA", mask.size, (255, 255, 255, 0))
mono.putalpha(mask)

for dens, px in DENSITIES.items():
    d = RES / f"mipmap-{dens}"
    d.mkdir(exist_ok=True)
    fg.resize((px, px), Image.LANCZOS).save(d / "ic_launcher_foreground.png", optimize=True)
    mono.resize((px, px), Image.LANCZOS).save(d / "ic_launcher_monochrome.png", optimize=True)

(HERE / "crops" / str(n) / "play_store_512.png").replace(HERE / "play_store_512.png") \
    if (HERE / "crops" / str(n) / "play_store_512.png").exists() else None
print(f"installed option {n} ({note}); background #%02X%02X%02X" % crops.RED)
