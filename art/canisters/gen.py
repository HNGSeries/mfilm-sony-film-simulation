"""Writes the cartridge pictures.

    python3 gen.py                 # masters, the Sony app's assets and a contact sheet
    python3 gen.py --only portra400,hp5 --sheet /tmp/sheet.png

  masters/<key>.png        square pixels, body 200 px wide, with the leader: for any port to take from
  ../../app/assets/cans/   the Sony app's sizes, squeezed to its 640x480 framebuffer (see box() below)
"""

import argparse
import re
import sys
from pathlib import Path

import numpy as np
from PIL import Image

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import render  # noqa: E402
from liveries import LIVERIES  # noqa: E402

ROOT = HERE.parents[1]
CATALOG = ROOT / "app" / "src" / "app" / "mfilm" / "sony" / "roll" / "FilmCatalog.java"
SONY_SQUEEZE = 640.0 / 854.0            # the A5000 stretches its 640x480 framebuffer over a 16:9 LCD
SONY_SIZES = [86, 62, 46, 28]           # the shelf's three slot widths, and the darkroom list's
SONY_LEADER = [76]                      # HOME's "in camera" canister, with the leader
MASTER_U = 200


def catalog():
    src = CATALOG.read_text(encoding="utf-8")
    return [(m.group(1), int(m.group(2))) for m in
            re.finditer(r'new Film\("([a-z0-9]+)", "[^"]*", "[^"]*", (\d+),', src)]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="")
    ap.add_argument("--sheet", default=str(HERE / "sheet.png"))
    ap.add_argument("--no-assets", action="store_true")
    a = ap.parse_args()
    films = catalog()
    missing = [k for k, _ in films if k not in LIVERIES]
    if missing:
        sys.exit("no livery for: " + ", ".join(missing))
    if a.only:
        want = set(a.only.split(","))
        films = [f for f in films if f[0] in want]
    masters = HERE / "masters"
    assets = ROOT / "app" / "assets" / "cans"
    masters.mkdir(exist_ok=True)
    if not a.no_assets:
        assets.mkdir(parents=True, exist_ok=True)
    thumbs = []
    for key, iso in films:
        liv = LIVERIES[key]
        m = render.render(liv, MASTER_U, leader=True, iso=iso)
        Image.fromarray(m, "RGBA").save(masters / (key + ".png"), optimize=True)
        thumbs.append((key, m))
        if a.no_assets:
            continue
        for u in SONY_SIZES:
            Image.fromarray(render.render(liv, u, False, SONY_SQUEEZE, ss=6, iso=iso), "RGBA").save(
                assets / ("%s_%d.png" % (key, u)), optimize=True)
        for u in SONY_LEADER:
            Image.fromarray(render.render(liv, u, True, SONY_SQUEEZE, ss=6, iso=iso), "RGBA").save(
                assets / ("%s_%dl.png" % (key, u)), optimize=True)
        print(key)
    # contact sheet on the app's background colour
    cols = min(12, len(thumbs))
    rows = (len(thumbs) + cols - 1) // cols
    th, tw = thumbs[0][1].shape[:2]
    s = 0.5
    cw, ch = int(tw * s), int(th * s)
    sheet = Image.new("RGB", (cols * cw + 20, rows * (ch + 10) + 20), (11, 11, 10))
    for i, (key, m) in enumerate(thumbs):
        im = Image.fromarray(m, "RGBA").resize((cw, ch), Image.LANCZOS)
        sheet.paste(im, (10 + (i % cols) * cw, 10 + (i // cols) * (ch + 10)), im)
    sheet.save(a.sheet)
    print("->", a.sheet, sheet.size)


if __name__ == "__main__":
    main()
