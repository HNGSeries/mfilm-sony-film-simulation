"""Draws the launcher icon: the house cartridge on a dark tile.

    python3 art/icon/make_icon.py

Writes art/icon/icon-512.png (the master, square pixels) and the Sony app's res/drawable-*/icon.png
(48, 72, 96). The camera draws its application list in a 640 x 480 framebuffer that the LCD stretches to
16:9, so a square icon comes out 4/3 too wide there: the Sony files are squeezed to 3/4 of their width
(with clear margins) and look square on the camera.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "art" / "canisters"))
import render  # noqa: E402
from liveries import L, band, t  # noqa: E402

AMBER = "#F0A31A"
HOUSE = L(AMBER, [
    band("#1A1817", 0.0, 0.16),
    t("Mfilm", "#1A1817", 0.24, 0.80, "B", fill=0.80, a=0.10),
    band("#D63A1E", 0.86, 1.0),
])

N = 512
SONY_SQUEEZE = 640.0 / 854.0      # the LCD stretches the framebuffer by 854/640


def tile():
    """A rounded dark tile with a warm safelight glow behind the cartridge."""
    yy, xx = np.mgrid[0:N, 0:N].astype(np.float32)
    d = np.hypot(xx - N * 0.50, yy - N * 0.58) / (N * 0.62)
    glow = np.clip(1.0 - d, 0, 1) ** 2
    base = np.array([20, 19, 18], np.float32)
    warm = np.array([120, 52, 14], np.float32)
    rgb = base + glow[..., None] * warm
    im = Image.fromarray(np.clip(rgb, 0, 255).astype(np.uint8), "RGB").convert("RGBA")
    mask = Image.new("L", (N * 2, N * 2), 0)
    ImageDraw.Draw(mask).rounded_rectangle((8, 8, N * 2 - 9, N * 2 - 9), radius=int(N * 0.42), fill=255)
    im.putalpha(mask.resize((N, N), Image.LANCZOS))
    return im


def main():
    can = Image.fromarray(render.render(HOUSE, 190, leader=False, ss=4), "RGBA")
    icon = tile()
    x = (N - can.width) // 2 + 10
    y = (N - can.height) // 2 + 2
    shadow = Image.new("RGBA", icon.size, (0, 0, 0, 0))
    shadow.paste((0, 0, 0, 150), (x + 10, y + 14), can.split()[3])
    shadow = shadow.filter(ImageFilter.GaussianBlur(14))
    shadow.putalpha(Image.composite(shadow.split()[3], Image.new("L", icon.size, 0), icon.split()[3]))
    icon = Image.alpha_composite(icon, shadow)
    layer = Image.new("RGBA", icon.size, (0, 0, 0, 0))
    layer.paste(can, (x, y), can)
    icon = Image.alpha_composite(icon, layer)
    icon.save(HERE / "icon-512.png", optimize=True)
    res = ROOT / "app" / "res"
    for name, px in (("drawable", 48), ("drawable-mdpi", 48), ("drawable-hdpi", 72), ("drawable-xhdpi", 96)):
        (res / name).mkdir(parents=True, exist_ok=True)
        narrow = round(px * SONY_SQUEEZE)
        tile_ = Image.new("RGBA", (px, px), (0, 0, 0, 0))
        tile_.paste(icon.resize((narrow, px), Image.LANCZOS), ((px - narrow) // 2, 0))
        tile_.save(res / name / "icon.png", optimize=True)
    print("icon written")


if __name__ == "__main__":
    main()
