"""Draws 35 mm (135) film cartridges as small pictures, one per film stock.

A cartridge is rendered as a lit object, not traced: the lithographed tin body is a cylinder the label
wraps around, with crimped steel end caps, the black spool knob on top, the felt light-trap lip on the
right and (optionally) the film leader coming out of it. Everything is computed per pixel with numpy at
several times the output size and averaged down, so edges are clean at any size.

The label of each stock comes from liveries.py. The pictures are camera independent: gen.py writes
square-pixel masters, and exports pre-sized copies for a port (the Sony app wants them squeezed to its
640x480 framebuffer).

Units: everything is in u, the width of the body (a real cartridge is about 25 mm across). y grows
downward and the cartridge stands on y = FLOOR.
"""

import math
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

HERE = Path(__file__).resolve().parent
FONTS = {
    "B": "Barlow-Bold.ttf", "SB": "Barlow-SemiBold.ttf", "M": "Barlow-Medium.ttf",
    "CB": "BarlowCondensed-Bold.ttf", "CX": "BarlowCondensed-ExtraBold.ttf",
    "CM": "BarlowCondensed-Medium.ttf", "CS": "BarlowCondensed-SemiBold.ttf",
    "SR": "LiberationSerif-Regular.ttf", "SD": "LiberationSerif-Bold.ttf",
    "SI": "LiberationSerif-Italic.ttf", "SX": "LiberationSerif-BoldItalic.ttf",
}

# ---- geometry (u), the same proportions the app's shelf has always used
CAP_R = 0.54            # end caps are a little wider than the body
BODY_R = 0.50
TILT = 0.20             # an ellipse's height over its width: seen slightly from above
EC = CAP_R * TILT       # semi-minor axis of a cap face
EB = BODY_R * TILT
BOT_H = 0.10
BODY_H = 1.50
CAP_H = 0.12
NUB_R = 0.18
NUB_H = 0.15
EN = NUB_R * 0.24
FLOOR = 2.03
Y_B = FLOOR - EC                # centre of the bottom rim ellipse
Y_BODY_BOT = Y_B - BOT_H
Y_BODY_TOP = Y_BODY_BOT - BODY_H
Y_CAP_TOP = Y_BODY_TOP - CAP_H
Y_NUB_TOP = Y_CAP_TOP - NUB_H
LEFT = -0.56                    # picture bounds (u), without and with the leader
RIGHT = 0.72
RIGHT_LEADER = 1.34
LIP_X0, LIP_X1 = 0.385, 0.665    # the light-trap lip, in front of the body's right edge

TEX_W, TEX_H = 1100, 1050       # label texture: the visible half turn by the body's height

FILM_BASE = {                   # the leader's colour by kind of film
    "c41": (0.42, 0.20, 0.09), "e6": (0.10, 0.09, 0.09), "bw": (0.33, 0.32, 0.36),
}


def rgb(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) / 255.0 for i in (0, 2, 4))


_font_cache = {}


def font(key, px):
    k = (key, int(px))
    if k not in _font_cache:
        _font_cache[k] = ImageFont.truetype(str(HERE / "fonts" / FONTS[key]), int(px))
    return _font_cache[k]


# ---------------------------------------------------------------- the label
#
# A label is described the way a cartridge is photographed for a catalogue: lying on its side with the
# spool knob to the right, so its type reads left to right along the axis.
#   a  0..1 along the axis, from the plain end to the knob end
#   p  0..1 across the face that shows, from the far edge (0) to the light-trap lip (1)
# p is a position in the picture, not on the tin: near the two edges the tin turns away and a band there
# is wider on the metal than it looks. The parts are painted on the unrolled tin with that worked out, so
# the lit cylinder shows them where the livery says, and type near an edge closes up as it does in life.
# The finished label is then stood on end (knob up), which is how the shelf shows a cartridge.

VIS = (LIP_X0 + BODY_R) / (2 * BODY_R)   # the share of the body's width that shows left of the lip
AX = TEX_H                               # the lying label's width: along the axis
SF = TEX_W                               # its height: round the half turn that faces the viewer
PX_U = AX / BODY_H                       # label pixels to one u along the axis (and round it, at the middle)
FACE_U = VIS * 2 * BODY_R                # the visible face's width in u


def _xn(p):
    return max(-1.0, min(1.0, 2.0 * p * VIS - 1.0))


def S(p):
    """Where projected position p lies on the unrolled half turn, 0..1."""
    return math.asin(_xn(p)) / math.pi + 0.5


def _sy(p):
    return (1.0 if p >= 0.999 else S(p)) * SF      # the last band runs on under the lip


_cap_cache = {}


def cap_ratio(fkey):
    """A face's capital height as a share of its em."""
    if fkey not in _cap_cache:
        f = font(fkey, 400)
        bb = f.getbbox("H")
        _cap_cache[fkey] = (bb[3] - bb[1]) / 400.0
    return _cap_cache[fkey]


def _text(img, runs, p0, p1, a=0.07, align="l", fill=0.62, track=0.0, italic=False, maxa=None,
          stroke=None, gap=0.28):
    """A line of type in the row p0..p1. runs: [(words, colour, face), ...] set one after another.
    a: where it starts (align "l"), is centred ("c") or ends ("r") along the axis; fill: the capitals'
    height as a share of the row; maxa: the longest it may run (it is narrowed to fit)."""
    cap_u = fill * (p1 - p0) * FACE_U
    cap_px = cap_u * PX_U
    layers = []
    total = 0.0
    for words, colour, fkey in runs:
        px = cap_px / cap_ratio(fkey)
        f = font(fkey, px)
        tr = track * px
        sw = int(round(stroke[1] * cap_px)) if stroke else 0
        w = sum(f.getlength(ch) for ch in words) + tr * (len(words) - 1)
        pad = int(px * 0.5) + sw
        asc = f.getmetrics()[0]
        lay = Image.new("L", (int(w) + 2 * pad, int(px * 1.6) + 2 * pad), 0)
        out = Image.new("L", lay.size, 0) if stroke else None
        d = ImageDraw.Draw(lay)
        do = ImageDraw.Draw(out) if stroke else None
        x = pad
        for ch in words:
            d.text((x, pad), ch, font=f, fill=255)
            if stroke:
                do.text((x, pad), ch, font=f, fill=255, stroke_width=sw, stroke_fill=255)
            x += f.getlength(ch) + tr
        base = pad + asc                                   # the baseline
        if italic:
            sh = 0.20
            m = (1, sh, -sh * (base - cap_px / 2), 0, 1, 0)
            lay = lay.transform(lay.size, Image.AFFINE, m, Image.BICUBIC)
            if stroke:
                out = out.transform(out.size, Image.AFFINE, m, Image.BICUBIC)
        layers.append((lay, out, colour, w, pad, base))
        total += w
    space = gap * cap_px
    total += space * (len(runs) - 1)
    if maxa is None:
        maxa = (0.93 - a) if align == "l" else ((a - 0.05) if align == "r" else 0.86)
    squeeze = min(1.0, maxa * AX / max(1.0, total))
    pc = (p0 + p1) / 2
    vstretch = 1.0 / math.sqrt(max(0.06, 1.0 - _xn(pc) ** 2))   # the tin turns away: taller on the metal
    x0 = a * AX - (0 if align == "l" else (total * squeeze / 2 if align == "c" else total * squeeze))
    yc = S(pc) * SF
    for lay, out, colour, w, pad, base in layers:
        nw = max(1, int(round(lay.size[0] * squeeze)))
        nh = max(1, int(round(lay.size[1] * vstretch)))
        ox = int(round(x0 - pad * squeeze))
        oy = int(round(yc - (base - cap_px / 2) * vstretch))
        if stroke:
            o2 = out.resize((nw, nh), Image.LANCZOS)
            img.paste(Image.new("RGB", o2.size, tuple(int(c * 255) for c in rgb(stroke[0]))), (ox, oy), o2)
        l2 = lay.resize((nw, nh), Image.LANCZOS)
        img.paste(Image.new("RGB", l2.size, tuple(int(c * 255) for c in rgb(colour))), (ox, oy), l2)
        x0 += (w + space) * squeeze


def _mix(c0, c1, t):
    return tuple(int((c0[i] + (c1[i] - c0[i]) * t) * 255) for i in range(3))


def label_texture(liv):
    """The label unrolled and stood on end: TEX_W across the half turn by TEX_H along the body."""
    img = Image.new("RGB", (AX, SF), tuple(int(c * 255) for c in rgb(liv["body"])))
    d = ImageDraw.Draw(img)
    for part in liv["parts"]:
        kind = part[0]
        if kind == "band":              # ("band", colour, p0, p1[, a0, a1])
            a0, a1 = (part[4], part[5]) if len(part) > 4 else (0.0, 1.0)
            d.rectangle([a0 * AX, _sy(part[2]), a1 * AX, _sy(part[3])], fill=part[1])
        elif kind == "grad":            # ("grad", colour0, colour1, p0, p1): across the face
            c0, c1 = rgb(part[1]), rgb(part[2])
            y0, y1 = int(_sy(part[3])), int(_sy(part[4]))
            for y in range(y0, y1):
                d.line([(0, y), (AX, y)], fill=_mix(c0, c1, (y - y0) / max(1, y1 - y0 - 1)))
        elif kind == "agrad":           # ("agrad", colour0, colour1, p0, p1[, a0, a1]): along the axis
            c0, c1 = rgb(part[1]), rgb(part[2])
            a0, a1 = (part[5], part[6]) if len(part) > 5 else (0.0, 1.0)
            x0, x1 = int(a0 * AX), int(a1 * AX)
            for x in range(x0, x1):
                d.line([(x, _sy(part[3])), (x, _sy(part[4]))], fill=_mix(c0, c1, (x - x0) / max(1, x1 - x0 - 1)))
        elif kind == "diag":            # ("diag", colour, p0, p1, n[, a0, a1]): n slanted stripes
            a0, a1 = (part[5], part[6]) if len(part) > 5 else (0.0, 1.0)
            y0, y1 = _sy(part[2]), _sy(part[3])
            n = part[4]
            step = (a1 - a0) * AX / n
            lean = (y1 - y0) * 0.9
            clip = Image.new("L", img.size, 0)
            cd = ImageDraw.Draw(clip)
            for i in range(-2, n + 2):
                x = a0 * AX + i * step
                cd.polygon([(x, y1), (x + step * 0.5, y1), (x + step * 0.5 + lean, y0), (x + lean, y0)], fill=255)
            keep = Image.new("L", img.size, 0)
            ImageDraw.Draw(keep).rectangle([a0 * AX, y0, a1 * AX, y1], fill=255)
            clip = Image.composite(clip, Image.new("L", img.size, 0), keep)
            img.paste(Image.new("RGB", img.size, part[1]), (0, 0), clip)
            d = ImageDraw.Draw(img)
        elif kind == "checker":         # ("checker", colour, p0, p1, a0, a1, columns, rows)
            _, col, p0, p1, a0, a1, nc, nr = part
            for r in range(nr):
                ya, yb = _sy(p0 + (p1 - p0) * r / nr), _sy(p0 + (p1 - p0) * (r + 1) / nr)
                for c in range(nc):
                    if (r + c) % 2 == 0:
                        d.rectangle([(a0 + (a1 - a0) * c / nc) * AX, ya, (a0 + (a1 - a0) * (c + 1) / nc) * AX, yb], fill=col)
        elif kind == "poly":            # ("poly", colour, [(a, p), ...])
            d.polygon([(a * AX, _sy(p)) for a, p in part[2]], fill=part[1])
        elif kind == "outline":         # ("outline", colour, [(a, p), ...], width as a share of the face)
            pts = [(a * AX, _sy(p)) for a, p in part[2]]
            d.line(pts + [pts[0]], fill=part[1], width=max(2, int(part[3] * FACE_U * PX_U)), joint="curve")
        elif kind == "disc":            # ("disc", colour, a, p, radius as a share of the face)
            _, col, a, p, r = part
            rx = r * FACE_U * PX_U
            d.ellipse([a * AX - rx, _sy(p - r), a * AX + rx, _sy(p + r)], fill=col)
        elif kind == "rbox":            # ("rbox", colour, a0, a1, p0, p1, corner as a share of the face)
            _, col, a0, a1, p0, p1, rad = part
            d.rounded_rectangle([a0 * AX, _sy(p0), a1 * AX, _sy(p1)], radius=rad * FACE_U * PX_U, fill=col)
        elif kind == "squares":         # ("squares", colour, p0, p1, n[, a0, a1]): a row of n, like perforations
            a0, a1 = (part[5], part[6]) if len(part) > 5 else (0.03, 0.97)
            n = part[4]
            step = (a1 - a0) * AX / n
            for i in range(n):
                x = a0 * AX + i * step
                d.rounded_rectangle([x + step * 0.22, _sy(part[2]), x + step * 0.78, _sy(part[3])],
                                    radius=step * 0.08, fill=part[1])
        elif kind == "text":            # ("text", [(words, colour, face), ...], p0, p1, options)
            _text(img, part[1], part[2], part[3], **part[4])
            d = ImageDraw.Draw(img)
        else:
            raise ValueError(kind)
    img = img.rotate(90, expand=True)   # knob end up: the type reads upward, as on a cartridge stood on a shelf
    assert img.size == (TEX_W, TEX_H)
    return np.asarray(img, dtype=np.float32) / 255.0


def dx_pattern(iso):
    """The DX camera-sensing squares beside the lip: two columns of six, bare metal or black paint.
    The first square of each column is always metal (the common contact); the rest follow the speed."""
    seed = (int(iso) * 2654435761) & 0xFFFFFFFF
    bits = [(seed >> i) & 1 for i in range(10)]
    return [[1] + bits[:5], [1] + bits[5:]]


# ---------------------------------------------------------------- shading

def steel(xn):
    """Brightness of bright tin plate across a cylinder (xn -1..1): streaky, like a room reflected."""
    a = np.abs(xn)
    v = (0.60 + 0.36 * np.exp(-((xn + 0.44) / 0.15) ** 2) + 0.16 * np.exp(-((xn - 0.34) / 0.20) ** 2)
         - 0.20 * np.exp(-((xn + 0.06) / 0.11) ** 2) - 0.10 * np.exp(-((xn - 0.74) / 0.08) ** 2)
         - 0.42 * a ** 7)
    return np.clip(v, 0.05, 1.0)


STEEL_TINT = np.array([0.93, 0.95, 0.98], dtype=np.float32)


def over(dst, a_dst, col, a):
    """Composite col (HxWx3 or 3) with coverage a (HxW) over the picture, straight alpha."""
    a = a[..., None]
    out_a = a + a_dst * (1 - a)
    dst[:] = np.where(out_a > 1e-6, (col * a + dst * a_dst * (1 - a)) / np.maximum(out_a, 1e-6), dst)
    a_dst[:] = out_a


def render(liv, u_px, leader=False, squeeze=1.0, ss=4, iso=400):
    """The cartridge as an RGBA uint8 array. u_px: body width in output pixels (before squeeze);
    squeeze: horizontal scale for a display with non-square pixels. The picture spans x LEFT..RIGHT
    (RIGHT_LEADER with the leader) and y 0..FLOOR, plus pad pixels all round (see box())."""
    right = RIGHT_LEADER if leader else RIGHT
    w_out, h_out, pad = box(u_px, leader, squeeze)
    W, H = w_out * ss, h_out * ss
    sx = u_px * squeeze * ss
    sy = u_px * ss
    xs = (np.arange(W, dtype=np.float32) + 0.5 - pad * ss) / sx + LEFT
    ys = (np.arange(H, dtype=np.float32) + 0.5 - pad * ss) / sy
    X, Y = np.meshgrid(xs, ys)
    img = np.zeros((H, W, 3), dtype=np.float32)
    alpha = np.zeros((H, W, 1), dtype=np.float32)
    tex = label_texture(liv)
    body_col = np.array(rgb(liv["body"]), dtype=np.float32)
    caps = liv.get("caps", "black")
    cap_paint = None if caps in ("steel", "black") else np.array(rgb(caps), dtype=np.float32)

    def cap_colour(v):
        if caps == "black":
            return (0.05 + 0.22 * v ** 2)[..., None] * np.array([1.0, 1.0, 1.02], dtype=np.float32)
        if cap_paint is not None:       # painted in the maker's colour, with a little of the room on it
            return (0.30 + 0.75 * v)[..., None] * cap_paint + (0.10 * v ** 3)[..., None]
        return v[..., None] * STEEL_TINT

    # ---- 1. bottom cap: a band under the body ending in the front arc of its rim
    xn = np.clip(X / CAP_R, -1, 1)
    s = np.sqrt(1 - xn ** 2)
    m = (np.abs(X) <= CAP_R) & (Y >= Y_BODY_BOT) & (Y <= Y_B + EC * s)
    v = steel(xn) * (0.80 - 0.25 * np.clip((Y - Y_BODY_BOT - EB * s) / BOT_H, 0, 1))
    over(img, alpha, cap_colour(v), m.astype(np.float32))

    # ---- 2. body: the label wrapped round a glossy cylinder
    xn = np.clip(X / BODY_R, -1, 1)
    s = np.sqrt(1 - xn ** 2)
    vv = (Y - Y_BODY_TOP - EB * s) / BODY_H             # 0 at the top seam, 1 at the bottom one
    m = (np.abs(X) <= BODY_R) & (Y >= Y_BODY_TOP) & (vv <= 1.0)
    tu = np.clip((np.arcsin(xn) / math.pi + 0.5) * (TEX_W - 1), 0, TEX_W - 1).astype(np.int32)
    tv = np.clip(vv * (TEX_H - 1), 0, TEX_H - 1).astype(np.int32)
    col = tex[tv, tu]
    # the DX squares: two columns of six just left of the lip
    if liv.get("dx", False):
        ang = np.arcsin(xn) / math.pi + 0.5
        pat = dx_pattern(iso)
        for ci in range(2):
            u0 = 0.705 + ci * 0.052
            for ri in range(6):
                v0 = 0.14 + ri * 0.125
                sq = (ang >= u0) & (ang < u0 + 0.046) & (vv >= v0) & (vv < v0 + 0.105)
                c = (np.array([0.78, 0.79, 0.80]) if pat[ci][ri] else np.array([0.07, 0.07, 0.07])).astype(np.float32)
                col = np.where(sq[..., None], c, col)
    diff = np.clip(-0.42 * xn + 0.90 * s, 0, 1)
    spec = (0.46 * np.exp(-((xn + 0.40) / 0.075) ** 2) + 0.10 * np.exp(-((xn + 0.40) / 0.30) ** 2)
            + 0.10 * np.exp(-((xn - 0.70) / 0.045) ** 2))
    ao = 1 - 0.45 * np.exp(-np.clip(vv, 0, 1) / 0.035) - 0.22 * np.exp(-np.clip(1 - vv, 0, 1) / 0.03)
    lit = (0.22 + 0.80 * diff) * ao
    shade = col * lit[..., None] + (spec * ao)[..., None] * np.array([1.0, 0.99, 0.96], dtype=np.float32)
    over(img, alpha, np.clip(shade, 0, 1), m.astype(np.float32))

    # ---- 3. the light-trap lip: a flat tin plate leaving the body toward the right, felt in its mouth
    ly0, ly1 = Y_BODY_TOP + 0.085, Y_BODY_BOT + 0.07
    m = (X >= LIP_X0) & (X <= LIP_X1) & (Y >= ly0) & (Y <= ly1)
    t = np.clip((X - LIP_X0) / (LIP_X1 - LIP_X0), 0, 1)
    lip = body_col * (0.50 + 0.38 * t)[..., None] + (0.10 * np.exp(-((t - 0.55) / 0.2) ** 2))[..., None]
    lip = lip * (1 - 0.35 * np.exp(-t / 0.06))[..., None]                 # the crease where it leaves the body
    felt = (X >= LIP_X1 - 0.035)
    lip = np.where(felt[..., None], np.array([0.035, 0.03, 0.03], dtype=np.float32), lip)
    edge = (np.minimum(Y - ly0, ly1 - Y) < 0.012) & ~felt
    lip = np.where(edge[..., None], lip * 0.6, lip)
    over(img, alpha, np.clip(lip, 0, 1), m.astype(np.float32))

    # ---- 4. the film leader, cut to a tongue, coming out of the felt
    if leader:
        base = np.array(FILM_BASE[liv.get("film", "c41")], dtype=np.float32)
        fy0, fy1 = ly0 + 0.06, ly1 - 0.03
        x0, x1, x2 = LIP_X1 - 0.01, LIP_X1 + 0.20, right - 0.04
        ty = fy0 + (fy1 - fy0) * 0.46                    # the tongue is the lower half
        cut = np.clip((X - x1) / 0.16, 0, 1)
        top = fy0 + (ty - fy0) * (3 * cut ** 2 - 2 * cut ** 3)
        rr = 0.07
        corner = ((X - (x2 - rr)) ** 2 + (Y - (ty + rr)) ** 2 > rr ** 2) & (X > x2 - rr) & (Y < ty + rr)
        corner |= ((X - (x2 - rr)) ** 2 + (Y - (fy1 - rr)) ** 2 > rr ** 2) & (X > x2 - rr) & (Y > fy1 - rr)
        m = (X >= x0) & (X <= x2) & (Y >= top) & (Y <= fy1) & ~corner
        tt = np.clip((X - x0) / (x2 - x0), 0, 1)
        curl = 0.72 + 0.50 * np.exp(-((tt - 0.55) / 0.22) ** 2) - 0.25 * tt ** 3
        film = base * curl[..., None] + (0.10 * np.exp(-((tt - 0.55) / 0.10) ** 2))[..., None]
        # perforations along both edges (the upper row only where the film is still full width)
        px = ((X - x0 - 0.03) % 0.095) < 0.050
        hole = px & (((Y > fy1 - 0.105) & (Y < fy1 - 0.045)) | ((Y > fy0 + 0.045) & (Y < fy0 + 0.105) & (X < x1 - 0.01)))
        hole &= (X < x2 - 0.06)
        film = np.where(hole[..., None], np.array([0.03, 0.03, 0.03], dtype=np.float32), film)
        over(img, alpha, np.clip(film, 0, 1), m.astype(np.float32))

    # ---- 5. top cap: its band, then its face with the pressed rings
    xn = np.clip(X / CAP_R, -1, 1)
    s = np.sqrt(1 - xn ** 2)
    m = (np.abs(X) <= CAP_R) & (Y >= Y_CAP_TOP) & (Y <= Y_BODY_TOP + EC * s)
    band_t = np.clip((Y - Y_CAP_TOP - EC * s) / CAP_H, 0, 1)
    v = steel(xn) * (1.0 - 0.30 * np.exp(-((band_t - 0.55) / 0.10) ** 2) - 0.35 * np.clip(band_t - 0.82, 0, 1) / 0.18)
    over(img, alpha, cap_colour(v), m.astype(np.float32))
    ex, ey = X / CAP_R, (Y - Y_CAP_TOP) / EC
    r = np.sqrt(ex ** 2 + ey ** 2)
    m = r <= 1.0
    phi = np.arctan2(ey, ex)
    conic = 0.58 + 0.30 * np.cos(2 * (phi - 0.55)) ** 2 + 0.10 * np.cos(phi + 0.9)
    rings = (0.16 * np.exp(-((r - 0.93) / 0.035) ** 2) - 0.22 * np.exp(-((r - 0.80) / 0.03) ** 2)
             + 0.10 * np.exp(-((r - 0.70) / 0.03) ** 2) - 0.14 * np.exp(-((r - 0.50) / 0.025) ** 2))
    v = np.clip(conic + rings, 0.08, 1.0)
    over(img, alpha, cap_colour(v), m.astype(np.float32))

    # ---- 6. the spool knob: black plastic, with the driving bar across its hollow end
    xn = np.clip(X / NUB_R, -1, 1)
    s = np.sqrt(1 - xn ** 2)
    m = (np.abs(X) <= NUB_R) & (Y >= Y_NUB_TOP) & (Y <= Y_CAP_TOP + EN * s)
    v = 0.07 + 0.16 * np.exp(-((xn + 0.42) / 0.16) ** 2) + 0.05 * np.exp(-((xn - 0.5) / 0.2) ** 2)
    over(img, alpha, v[..., None] * np.ones(3, dtype=np.float32), m.astype(np.float32))
    ex, ey = X / NUB_R, (Y - Y_NUB_TOP) / EN
    r = np.sqrt(ex ** 2 + ey ** 2)
    m = r <= 1.0
    v = np.where(r > 0.72, 0.26 + 0.10 * np.cos(np.arctan2(ey, ex) - 0.6) ** 2, 0.035)
    v = np.where((np.abs(ey) < 0.20) & (r <= 0.72), 0.17, v)              # the bar
    over(img, alpha, v[..., None] * np.ones(3, dtype=np.float32), m.astype(np.float32))

    # ---- average down
    out = np.concatenate([img * alpha, alpha], axis=2)                    # premultiplied for the average
    out = out.reshape(h_out, ss, w_out, ss, 4).mean(axis=(1, 3))
    a = out[..., 3:4]
    col = np.where(a > 1e-6, out[..., :3] / np.maximum(a, 1e-6), 0)
    return (np.concatenate([np.clip(col, 0, 1), a], axis=2) * 255 + 0.5).astype(np.uint8)


PAD_U = 0.0     # extra margin is in pixels (pad), not u


def box(u_px, leader=False, squeeze=1.0, pad=2):
    """Output size (w, h, pad) of render(): the canister's own extent plus pad pixels all round."""
    right = RIGHT_LEADER if leader else RIGHT
    w = int(math.ceil((right - LEFT) * u_px * squeeze)) + 2 * pad
    h = int(math.ceil(FLOOR * u_px)) + 2 * pad
    return w, h, pad
