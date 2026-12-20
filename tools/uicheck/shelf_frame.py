"""Makes premultiplied RGBA inputs for shelf_frame.c from app/assets/cans and turns its output into a PNG.

    python3 -I shelf_frame.py prep <work dir> film1 ... film7     (writes <work>/pics.txt)
    python3 -I shelf_frame.py png <in.raw> <out.png>
"""
import os
import sys

from PIL import Image

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
SLOT_U = [34, 46, 62, 86, 62, 46, 34]
SPRITE = {86: ("86", 86, 0), 62: ("62", 62, 89), 46: ("46", 46, 166), 34: ("46", 46, 166)}


def premul(img):
    out = bytearray()
    for r, g, b, a in img.getdata():
        out += bytes(((r * a + 127) // 255, (g * a + 127) // 255, (b * a + 127) // 255, a))
    return bytes(out)


def dim_bake(img, dim):
    """Dither.bake's fade toward black (the 12-bit background) by dim."""
    if dim <= 0:
        return img
    k = 255 - dim
    px = [((r * k + 127) // 255, (g * k + 127) // 255, (b * k + 127) // 255, a) if a else (r, g, b, a)
          for r, g, b, a in img.getdata()]
    o = Image.new("RGBA", img.size)
    o.putdata(px)
    return o


def prep(work, films):
    os.makedirs(work, exist_ok=True)
    lines = []
    for k, film in enumerate(films):
        name, su, sdim = SPRITE[SLOT_U[k]]
        img = Image.open(os.path.join(ROOT, "app", "assets", "cans", "%s_%s.png" % (film, name))).convert("RGBA")
        img = dim_bake(img, sdim)
        raw = os.path.join(work, "%d.raw" % k)
        with open(raw, "wb") as f:
            f.write(premul(img))
        lines.append("%s %d %d %d %d %d" % (raw, img.size[0], img.size[1], k, su, sdim))
    with open(os.path.join(work, "pics.txt"), "w") as f:
        f.write("\n".join(lines) + "\n")


def png(raw, out):
    data = open(raw, "rb").read()
    w = 640
    h = len(data) // (4 * w)
    Image.frombytes("RGBA", (w, h), data).convert("RGB").save(out)


if __name__ == "__main__":
    if sys.argv[1] == "prep":
        prep(sys.argv[2], sys.argv[3:10])
    else:
        png(sys.argv[2], sys.argv[3])
