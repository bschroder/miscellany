"""Crop Ben's two contour drawings and pull the ink out as alpha masks.

Writes masks/<name>_ink.png (and _ghost.png for the tracing-paper piece), white = ink.
"""
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter

HERE = Path(__file__).parent
OUT = HERE / "masks"
OUT.mkdir(exist_ok=True)

# (left, top, right, bottom) of the drawn area inside each photo
CROPS = {
    "red": ("src/2.webp", (378, 645, 1058, 1580)),      # the mounted piece on red card
    "tracing": ("src/1.webp", (200, 222, 1268, 1612)),  # tracing paper over the pencil underlay
}


def normalise(gray: Image.Image) -> np.ndarray:
    """Divide out uneven lighting: 1.0 = paper, 0.0 = black."""
    bg = gray.filter(ImageFilter.MaxFilter(15)).filter(ImageFilter.GaussianBlur(40))
    g = np.asarray(gray, dtype=np.float32)
    b = np.maximum(np.asarray(bg, dtype=np.float32), 1)
    return np.clip(g / b, 0, 1)


def ramp(x: np.ndarray, lo: float, hi: float) -> np.ndarray:
    """1 where x <= lo, 0 where x >= hi, linear between (keeps antialiasing)."""
    return np.clip((hi - x) / (hi - lo), 0, 1)


def save(arr: np.ndarray, name: str) -> None:
    Image.fromarray((arr * 255).astype(np.uint8), "L").save(OUT / f"{name}.png")


for name, (src, box) in CROPS.items():
    im = Image.open(HERE / src).convert("L").crop(box)
    n = normalise(im)
    if name == "red":
        save(ramp(n, 0.45, 0.80), f"{name}_ink")
    else:
        ink = ramp(n, 0.30, 0.50)
        halo = np.asarray(Image.fromarray((ink * 255).astype(np.uint8)).filter(ImageFilter.MaxFilter(9)),
                          dtype=np.float32) / 255
        ghost = ramp(n, 0.62, 0.86) * (1 - halo)
        save(ink, f"{name}_ink")
        save(ghost, f"{name}_ghost")
    print(name, im.size)
