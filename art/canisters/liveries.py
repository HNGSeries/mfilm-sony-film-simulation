"""The label of every film stock's cartridge: what render.py wraps round the body.

Each livery was drawn from a photograph of the real cartridge (or, for six stocks, of its box; two could
not be found and follow their family). The colours were sampled from those photographs. The layouts are
described the way the cartridges were photographed, lying down with the spool knob to the right:

    a   0..1 along the axis, from the plain end (0) to the knob end (1); type reads in this direction
    p   0..1 across the face that shows, from the far edge (0) to the light-trap lip (1)

A livery is the body colour, the parts painted on it in order, the kind of film (for the leader's colour)
and the end caps ("black" paint as on nearly every modern cartridge, "steel", or a colour). See
render.label_texture for the parts.

These are drawings after the real thing, not copies of the artwork: the type is set in Barlow and
Liberation Serif (both SIL OFL), the makers' marks are plain words, and fine print is suggested, not read.
"""

INK = "#1A1A1A"
WHITE = "#FFFFFF"
K_RED = "#E2231A"       # Kodak's red
F_GREEN = "#1A943F"     # Fuji's green, as on Superia 200


def band(colour, p0, p1, a0=0.0, a1=1.0):
    return ("band", colour, p0, p1, a0, a1)


def t(words, colour, p0, p1, face="CB", **o):
    return ("text", [(words, colour, face)], p0, p1, o)


def tt(runs, p0, p1, **o):
    return ("text", runs, p0, p1, o)


def L(body, parts, film="c41", caps="black"):
    return dict(body=body, parts=parts, film=film, caps=caps)


def knob_strip(colour, words, ink, a0=0.885):
    """The short strip at the knob end that carries the process (C-41, E-6, B&W)."""
    return [band(colour, 0.0, 1.0, a0, 1.0), t(words, ink, 0.40, 0.54, "B", a=(a0 + 1.0) / 2, align="c", maxa=0.095)]


# ---------------------------------------------------------------- Kodak

def kodak_pro(name, body="#252222", gold="#E1AB03"):
    """Today's professional cartridge: black, a gold edge, the name in thin white capitals."""
    return L(body, [
        band(gold, 0.0, 0.10), t("NOTES", body, 0.015, 0.085, "SB"),
        tt([("Kodak", WHITE, "B"), ("Professional", WHITE, "M")], 0.17, 0.31, fill=0.60, gap=0.22),
        t(name, WHITE, 0.36, 0.75, "CM", fill=0.66),
        t("Color Negative Film", WHITE, 0.81, 0.91, "M"),
        t("C-41", WHITE, 0.82, 0.90, "SB", a=0.93, align="r"),
    ])


def portra_2000s(code, body, wedge):
    """The 2000s Portra: gold, a serif PORTRA in red, a coloured wedge with the speed at the plain end."""
    red = "#C8402A"
    return L(body, [
        t(code, INK, 0.02, 0.20, "B", fill=0.66, maxa=0.78),
        t("NOTES", "#373639", 0.25, 0.32, "M", maxa=0.78),
        t("COLOR NEGATIVE FILM", red, 0.355, 0.45, "SI", maxa=0.78),
        t("PORTRA", red, 0.47, 0.82, "SR", a=0.15, fill=0.70, track=0.07, maxa=0.70),
        t("Kodak Professional", "#E0582A", 0.87, 0.99, "B", a=0.36, fill=0.60, maxa=0.50),
        ("poly", wedge, [(0.0, 0.66), (0.31, 1.0), (0.0, 1.0)]),
        t(code, WHITE, 0.86, 0.985, "SR", a=0.012, fill=0.60, maxa=0.17),
    ] + knob_strip("#1A1A1A", "C-41", WHITE))


def kodak_gold(num, name=None, body="#F4AC07"):
    ink = "#22170F"
    parts = [tt([("DX", ink, "B"), (num + "  36", ink, "B")], 0.03, 0.20, fill=0.58),
             t("35mm color print film", ink, 0.25, 0.33, "M"),
             t(num, ink, 0.38, 0.68, "B", fill=0.74),
             t("Kodak", ink, 0.71, 0.95, "B", fill=0.66, italic=True)]
    if name:    # Elite Color: no cartridge photograph was found, so it follows Gold with its own name
        parts[2] = tt([(name, ink, "CB"), (num, ink, "B")], 0.38, 0.68, fill=0.70)
    return L(body, parts)


def tmax(name, code, body, yellow):
    ink = "#1A1513"
    return L(body, [
        t(name, ink, 0.03, 0.29, "CX", fill=0.72, maxa=0.78),
        band(yellow, 0.30, 0.65, 0.0, 0.885), t("NOTES", "#534740", 0.33, 0.42, "M", maxa=0.78),
        t(code + " • 36", "#534740", 0.50, 0.61, "M", maxa=0.78),
        t(name, ink, 0.67, 0.89, "CX", fill=0.72, maxa=0.78),
        t("BLACK & WHITE NEGATIVE FILM", ink, 0.905, 0.985, "M", maxa=0.78),
    ] + knob_strip("#C9C6C0", "B&W", ink), "bw")


def kodachrome(num, code, stripe, body="#F3E2B2", red=None):
    """Kodachrome 25 and 64: candy stripes, and the name in white on a band of the stock's red."""
    red = red or stripe
    return L(body, [
        ("diag", stripe, 0.0, 0.35, 11),
        band(body, 0.06, 0.30, 0.05, 0.50),
        tt([("DX", stripe, "B"), ("Kodak", stripe, "B")], 0.08, 0.28, a=0.075, fill=0.62, italic=True, gap=0.5),
        t("PROCESS K-14  •  PREPAID KODAK PROCESSING", "#14141C", 0.375, 0.445, "CB"),
        t("KODACHROME 36P • " + num + "  " + code + " 135-36", "#14141C", 0.465, 0.535, "CB"),
        band(red, 0.55, 1.0),
        t("Kodachrome", WHITE, 0.60, 0.90, "B", fill=0.66, maxa=0.56),
        t("36 EXP", WHITE, 0.60, 0.74, "B", a=0.93, align="r", fill=0.60),
        t(num, "#14141C", 0.76, 0.92, "B", a=0.93, align="r", fill=0.66),
    ], "e6")


def elite_chrome(num, exp, body, strip="#E8B52A", dark="#0D1D3A", code="ED", extra=None):
    parts = [
        band(strip, 0.0, 0.20),
        tt([("DX", K_RED, "B"), ("Kodak", K_RED, "B"), ("Film", dark, "M")], 0.03, 0.19, fill=0.60, italic=True, gap=0.45),
        band(dark, 0.20, 0.34), t("PROCESS E-6   " + code + "•" + exp, WHITE, 0.225, 0.315, "B", italic=True),
        t("35mm FILM FOR COLOR SLIDES", WHITE, 0.37, 0.445, "B"),
    ]
    if extra:
        parts += [t(extra, "#F8E88D", 0.46, 0.62, "SX", fill=0.66, stroke=("#3A3210", 0.07)),
                  tt([("Elite", WHITE, "B"), ("CHROME", WHITE, "B")], 0.63, 0.84, fill=0.68, gap=0.2)]
    else:
        parts += [tt([("Elite", WHITE, "B"), ("CHROME", WHITE, "B")], 0.48, 0.80, fill=0.66, gap=0.2)]
    parts += [tt([(num, WHITE, "B"), (exp + " EXP", WHITE, "SB")], 0.86, 0.985, fill=0.66, gap=0.6)]
    return L(body, parts, "e6")


# ---------------------------------------------------------------- Fuji

def fuji_foot(parts, p0, colour=WHITE, lines=("SUPERIA", "FUJICOLOR", "FUJIFILM")):
    """The lines every Fuji cartridge ends on, from p0 to the lip."""
    h = (1.0 - p0)
    parts.append(t(lines[0], colour, p0 + 0.03 * h, p0 + 0.46 * h, "B", fill=0.66))
    parts.append(t(lines[1], colour, p0 + 0.50 * h, p0 + 0.76 * h, "SB", fill=0.62))
    if len(lines) > 2:
        parts.append(t(lines[2], colour, p0 + 0.80 * h, p0 + 0.985 * h, "B", fill=0.62))
    return parts


def fuji_pro(code, body, grey, green, divider=None, gold=WHITE):
    parts = [band(grey, 0.0, 0.20), tt([("36", body, "B"), ("135", body, "M")], 0.03, 0.19, fill=0.62, gap=0.5),
             tt([("PRO", gold, "B"), (code, gold, "B")], 0.25, 0.56, fill=0.70, gap=0.3),
             t("COLOR NEGATIVE FILM", WHITE, 0.59, 0.66, "M")]
    g0 = 0.70
    if divider:
        parts.append(band(divider, 0.68, 0.74))
        g0 = 0.74
    parts.append(band(green, g0, 1.0))
    parts.append(tt([("FUJICOLOR", WHITE, "B"), ("Professional", WHITE, "M")], g0 + 0.03, g0 + 0.15, fill=0.62, italic=False))
    parts.append(t("FUJIFILM", WHITE, g0 + 0.17, 0.985, "B"))
    return L(body, parts)


def provia(name, code, panel, pale, mid, green):
    return L(panel, [
        band(pale, 0.0, 0.15), tt([("36", INK, "B"), (code + " 135", INK, "M")], 0.025, 0.14, fill=0.62, gap=0.5),
        band(green, 0.15, 0.28), t("FUJICHROME", WHITE, 0.165, 0.265, "B"),
        tt([("PROVIA", WHITE, "M"), (name, WHITE, "B")], 0.31, 0.53, fill=0.72, gap=0.3),
        t("DAYLIGHT", WHITE, 0.54, 0.595, "M"),
        band(mid, 0.60, 0.80), t("COLOR REVERSAL FILM   PROCESS CR-56/E-6", INK if mid == pale else WHITE, 0.62, 0.69, "M"),
        t("Professional", green if mid == pale else WHITE, 0.705, 0.785, "SI", fill=0.66),
        band(green, 0.80, 1.0), t("FUJIFILM", WHITE, 0.83, 0.97, "B"),
    ], "e6")


# ---------------------------------------------------------------- Ilford, Rollei

def ilford_head(ink, p1=0.25):
    return t("ILFORD", ink, 0.03, p1, "B", fill=0.62, italic=True, track=0.02)


def rollei(body, ink, name, accent, small, head, plus=None):
    parts = [t(head, small, 0.02, 0.10, "M"),
             t("Rollei", ink, 0.13, 0.50, "B", fill=0.66),
             t(name, accent, 0.52, 0.83, "CX", fill=0.74)]
    if plus:
        parts.append(t(plus, accent, 0.60, 0.80, "SI", a=0.93, align="r", fill=0.6))
    parts.append(t("BLACK & WHITE FILM", small, 0.885, 0.975, "M"))
    return L(body, parts, "bw")


def cinestill(body, perf, name, name_ink, lines, foot=None):
    parts = [("squares", perf, 0.015, 0.075, 13), t("PUSH  ■+1  ■+2  ■+3", WHITE, 0.11, 0.18, "B")]
    parts += lines
    if foot:
        parts += [band(foot, 0.80, 1.0), t("CineStill", WHITE, 0.815, 0.985, "B", fill=0.70)]
    else:
        parts += [("squares", perf, 0.915, 0.975, 13)]
    return L(body, parts)


LIVERIES = {
    # ---- Kodak professional colour negative
    "portra160": kodak_pro("PORTRA 160", "#1D1415"),
    "portra400": kodak_pro("PORTRA 400"),
    "portra800": kodak_pro("PORTRA 800", "#262321"),
    "ektar100": kodak_pro("EKTAR 100", "#2D2D2B", "#E3AA0B"),
    "portra160nc": portra_2000s("160NC", "#E1B037", "#464C6D"),
    "portra400nc": portra_2000s("400NC", "#E1B037", "#464C6D"),
    "portra160vc": portra_2000s("160VC", "#EBAD01", "#C8378F"),
    "portra400vc": portra_2000s("400VC", "#EBAD01", "#C8378F"),
    "portra400uc": L("#35322E", [
        band("#F4C755", 0.0, 0.18), t("400UC • 36", "#252422", 0.04, 0.15, "M"),
        t("400UC", "#35322E", 0.26, 0.74, "B", fill=0.70, stroke=("#E2507F", 0.06), maxa=0.60),
        t("PORTRA", "#E2507F", 0.78, 0.90, "SR", track=0.08),
        t("36 EXP", WHITE, 0.20, 0.27, "B", a=0.93, align="r"),
        t("Kodak Professional", WHITE, 0.905, 0.985, "B"),
    ]),
    # ---- Kodak consumer colour negative
    "gold200": kodak_gold("200"),
    "elite200": kodak_gold("200", "Elite Color", "#F2B01A"),
    "elite400": kodak_gold("400", "Elite Color", "#F2B01A"),
    # ---- Kodak black and white
    "trix400": L("#D28617", [
        t("400", "#2E7D32", 0.02, 0.22, "B", fill=0.68, maxa=0.78),
        t("NOTES", "#242514", 0.24, 0.30, "M", maxa=0.78),
        t("400TX", "#2E7D32", 0.32, 0.68, "B", fill=0.74, maxa=0.78),
        t("TRI-X 400 FILM   BLACK & WHITE NEGATIVE FILM", "#242514", 0.705, 0.80, "M", maxa=0.78),
        t("Kodak Professional", K_RED, 0.84, 0.99, "B", fill=0.60, maxa=0.78),
    ] + knob_strip("#C9C6C0", "B&W", INK), "bw"),
    "tmax100": L("#E5E9ED", [
        band("#E9A610", 0.0, 0.30, 0.0, 0.885), t("NOTES", "#3E413F", 0.05, 0.13, "M", maxa=0.78),
        t("100TMX • 36", "#3E413F", 0.17, 0.27, "M", maxa=0.78),
        t("100TMAX", INK, 0.34, 0.70, "CX", fill=0.76, maxa=0.78),
        t("BLACK & WHITE NEGATIVE FILM", INK, 0.74, 0.82, "M", maxa=0.78),
        t("Kodak Professional T-MAX 100 FILM", INK, 0.86, 0.95, "M", maxa=0.78),
    ] + knob_strip("#C9C6C0", "B&W", INK), "bw"),
    "tmax400": tmax("400TMAX", "400TMY", "#CECDCE", "#F3AF11"),
    "tmax3200": tmax("P3200TMAX", "P3200TMZ", "#BAB8A6", "#DFAA02"),
    "bw400cn": L("#0E0F11", [
        band("#CBA55F", 0.0, 0.15), t("NOTES", "#0E0F11", 0.03, 0.12, "SB"),
        t("FILM FOR BLACK & WHITE PRINTS", WHITE, 0.20, 0.29, "M", italic=True),
        t("BW400CN", WHITE, 0.33, 0.74, "CM", fill=0.66),
        t("Kodak Professional", K_RED, 0.80, 0.95, "B", fill=0.60),
        t("C-41", WHITE, 0.82, 0.90, "SB", a=0.93, align="r"),
    ], "bw"),
    "hie": L("#F9BD19", [
        t("Kodak Professional", K_RED, 0.03, 0.15, "B", fill=0.60),
        t("HIGH-SPEED INFRARED FILM", "#3A2A20", 0.17, 0.25, "B"),
        t("HIE", "#8A7A62", 0.265, 0.705, "CX", a=0.082, fill=0.80),
        t("HIE", "#3A2A20", 0.25, 0.69, "CX", fill=0.80),
        t("BLACK-AND-WHITE", "#3A2A20", 0.72, 0.80, "M"),
        band("#3A2A20", 0.85, 1.0), t("135-36", WHITE, 0.87, 0.97, "M"),
    ], "bw"),
    # ---- Kodak slide
    "kodachrome25": kodachrome("25", "KM", "#B4472F", "#E9AB36", "#843726"),
    "kodachrome64": kodachrome("64", "KR", "#E66A68"),
    "kodachrome200": L("#DC3A20", [
        band("#E14E2C", 0.0, 0.30), band("#E2B947", 0.05, 0.07), band("#E2B947", 0.105, 0.125), band("#E2B947", 0.16, 0.18),
        t("DX", "#E2B947", 0.20, 0.29, "B", fill=0.7),
        t("35 mm Film for Colour Slides", "#E2B947", 0.31, 0.39, "M", italic=True),
        t("200", WHITE, 0.41, 0.60, "B", fill=0.76),
        t("Kodachrome", WHITE, 0.61, 0.87, "B", fill=0.68),
        t("PROCESSING BY KODAK  •  KL 135-36", "#E2B947", 0.895, 0.975, "M"),
    ], "e6", caps="#C04627"),
    "e100gx": L("#03478C", [
        band("#F2B33D", 0.0, 0.18), t("Kodak Professional", K_RED, 0.03, 0.16, "B", fill=0.60),
        t("EKTACHROME", WHITE, 0.22, 0.34, "M", track=0.04),
        t("transparency film", WHITE, 0.36, 0.44, "M"),
        t("E100", WHITE, 0.49, 0.90, "B", fill=0.70, maxa=0.50),
        ("rbox", "#E8572A", 0.62, 0.90, 0.53, 0.88, 0.06), t("GX", WHITE, 0.55, 0.86, "B", a=0.76, align="c", fill=0.66, maxa=0.24),
    ], "e6"),
    "e100vs": L("#E1A025", [
        t("135-36", "#3E2D28", 0.035, 0.13, "M"),
        band("#1875D1", 0.15, 0.55),
        t("E100", WHITE, 0.17, 0.44, "B", fill=0.74, maxa=0.44),
        ("disc", "#E0418E", 0.68, 0.305, 0.125), t("VS", WHITE, 0.215, 0.395, "B", a=0.68, align="c", fill=0.62, maxa=0.16),
        t("EKTACHROME  Color Reversal Film", WHITE, 0.46, 0.535, "M"),
        t("E100VS • 36    E-6", "#3E2D28", 0.62, 0.72, "M"),
        t("Kodak Professional", K_RED, 0.80, 0.95, "B", fill=0.60),
    ], "e6"),
    "elitechrome200": elite_chrome("200", "24", "#08438F"),
    "elitechrome400": elite_chrome("400", "36", "#012BAB", code="EL"),
    "extracolor100": elite_chrome("100", "36", "#348EE7", "#FDE352", "#163052", "EBX", extra="ExtraColor"),
    "elite100xpro": elite_chrome("100", "36", "#4792D5", "#DD8A2B", code="EB"),
    # ---- Fuji colour negative
    "superia100": L("#2F7A45", fuji_foot([
        band(WHITE, 0.0, 0.25), tt([("24", "#1C2420", "B"), ("100", "#1C2420", "B")], 0.03, 0.24, fill=0.68, italic=True, gap=0.6),
        band("#C8202E", 0.25, 0.40)], 0.40)),
    "superia200": L("#1A943F", fuji_foot([
        band("#E4E6E8", 0.0, 0.45), tt([("36", "#121010", "B"), ("CA135", "#121010", "M")], 0.02, 0.14, fill=0.66, gap=0.5),
        t("200", "#121010", 0.15, 0.37, "B", fill=0.78, italic=True),
        t("FILM FOR COLOR PRINTS", "#121010", 0.385, 0.44, "M")], 0.45)),
    "superia400": L("#9BCE90", [
        band(WHITE, 0.0, 0.25), tt([("24", "#312B2A", "B"), ("CH135", "#312B2A", "M")], 0.03, 0.24, fill=0.68, gap=0.5),
        ("rbox", "#3E9A4A", 0.80, 0.92, 0.07, 0.20, 0.02), t("DX", WHITE, 0.09, 0.18, "B", a=0.86, align="c", maxa=0.10),
        ("grad", "#9BCE90", "#3E9A4A", 0.25, 1.0),
        t("FILM FOR COLOR PRINTS", "#312B2A", 0.265, 0.32, "M"),
        tt([("X-TRA", "#312B2A", "B"), ("400", "#312B2A", "B")], 0.36, 0.62, fill=0.72, italic=True, gap=0.35),
        t("SUPERIA", WHITE, 0.65, 0.84, "B", fill=0.68, stroke=("#2F7F3C", 0.07)),
        t("FUJICOLOR", WHITE, 0.87, 0.98, "SB"),
    ]),
    "superia800": L("#019D04", fuji_foot([
        band(WHITE, 0.0, 0.30), t("800", "#303D2E", 0.02, 0.29, "B", fill=0.76, italic=True),
        band("#E9E591", 0.30, 0.40)], 0.40)),
    "superia1600": L("#4D9445", [
        band("#E6EBE9", 0.0, 0.35), t("1600", "#0B0C09", 0.03, 0.34, "B", fill=0.74, italic=True),
        t("SUPERIA", WHITE, 0.39, 0.62, "B", fill=0.70), t("FUJICOLOR", WHITE, 0.65, 0.775, "SB"),
        band("#E9D53A", 0.80, 0.90), t("FUJIFILM", WHITE, 0.915, 0.99, "B"),
    ]),
    "xtra800": L("#3F864A", [
        band("#E5E3E6", 0.0, 0.25), tt([("24", "#1E1F1E", "B"), ("800", "#1E1F1E", "B")], 0.03, 0.24, fill=0.70, italic=True, gap=0.6),
        band("#E8C93A", 0.25, 0.35),
        t("X-TRA", "#1E1F1E", 0.38, 0.59, "B", fill=0.70, italic=True),
        t("SUPERIA", WHITE, 0.62, 0.82, "B", fill=0.68), t("FUJIFILM", WHITE, 0.86, 0.98, "B"),
    ]),
    "superia200xpro": L("#1A943F", fuji_foot([
        band("#E4E6E8", 0.0, 0.45), tt([("36", "#121010", "B"), ("CA135", "#121010", "M")], 0.02, 0.14, fill=0.66, gap=0.5),
        t("200", "#121010", 0.15, 0.37, "B", fill=0.78, italic=True),
        t("FILM FOR COLOR PRINTS", "#121010", 0.385, 0.44, "M")], 0.45)),
    "reala100": L("#B4914A", [
        band("#E9E9EC", 0.0, 0.15), t("100", INK, 0.02, 0.145, "B", fill=0.72, italic=True),
        ("grad", "#B4914A", "#D7C19A", 0.15, 0.70),
        t("REALA", WHITE, 0.20, 0.64, "B", fill=0.68, italic=True, stroke=("#4A3A18", 0.05)),
        band("#3B8C57", 0.70, 1.0), t("SUPERIA", WHITE, 0.72, 0.85, "B"), t("FUJICOLOR", WHITE, 0.865, 0.985, "B"),
    ]),
    "pro160c": L("#222120", [
        band("#5CB16F", 0.0, 0.30), t("FUJICOLOR", WHITE, 0.04, 0.17, "B", maxa=0.70),
        t("Professional", WHITE, 0.19, 0.28, "SI", fill=0.66, maxa=0.70),
        t("PRO 160", WHITE, 0.36, 0.80, "B", fill=0.66, maxa=0.70),
        band("#7A2A5C", 0.85, 0.92, 0.0, 0.80),
        band("#F1F1EE", 0.0, 1.0, 0.80, 1.0), t("C", "#222120", 0.25, 0.75, "B", a=0.90, align="c", fill=0.72, maxa=0.16),
    ]),
    "pro400h": fuji_pro("400H", "#0A0409", "#E5E3E6", "#237839", gold="#B8A060"),
    "pro800z": fuji_pro("800Z", "#060907", "#C6CCCF", "#146222", divider="#620D6D"),
    # ---- Fuji slide
    "velvia50": L("#22A641", [
        band(WHITE, 0.0, 0.12), t("36", "#212730", 0.015, 0.115, "B", fill=0.7),
        tt([("FUJIFILM", WHITE, "B"), ("FUJICHROME", WHITE, "B")], 0.15, 0.29, fill=0.62, gap=0.6),
        t("COLOR REVERSAL FILM   PROFESSIONAL", WHITE, 0.33, 0.40, "M"),
        t("ISO 50  18°", WHITE, 0.44, 0.53, "M"),
        band(WHITE, 0.60, 1.0),
        tt([("Velvia", "#212730", "B"), ("50", "#212730", "B")], 0.64, 0.96, fill=0.68, gap=0.4),
    ], "e6"),
    "velvia100": L("#1B752F", [
        band("#E0E0EC", 0.0, 0.15), tt([("36", "#0A0917", "B"), ("RVP100 135", "#0A0917", "M")], 0.025, 0.14, fill=0.62, gap=0.5),
        t("Velvia", WHITE, 0.17, 0.44, "M", fill=0.74),
        band("#7F72AA", 0.45, 0.62), tt([("100", WHITE, "B"), ("DAYLIGHT", WHITE, "M")], 0.46, 0.61, fill=0.74, gap=0.5),
        tt([("FUJICHROME", WHITE, "B"), ("Professional", WHITE, "M")], 0.66, 0.80, fill=0.62, gap=0.4),
        t("FUJIFILM", WHITE, 0.85, 0.975, "B"),
    ], "e6"),
    "provia100f": provia("100F", "RDPIII", "#334583", "#E8E7E6", "#E8E7E6", "#39BD60"),
    "provia400f": provia("400F", "RHPIII", "#6995DB", "#E8E7E6", "#3F4442", "#328B7D"),
    "provia400x": L("#121E23", [
        ("poly", "#14507C", [(0.30, 0.0), (0.62, 0.0), (0.98, 0.65), (0.66, 0.65)]),
        ("poly", "#1B94E3", [(0.40, 0.0), (0.50, 0.0), (0.86, 0.65), (0.76, 0.65)]),
        t("FUJICHROME", WHITE, 0.04, 0.16, "B"),
        t("COLOR REVERSAL FILM", WHITE, 0.19, 0.26, "M"),
        tt([("PROVIA", WHITE, "SR"), ("400X", WHITE, "SX")], 0.30, 0.61, fill=0.70, gap=0.3),
        band("#058F3A", 0.65, 1.0),
        t("Professional", WHITE, 0.68, 0.83, "SI", fill=0.66), t("DAYLIGHT", WHITE, 0.87, 0.96, "B"),
    ], "e6"),
    "astia100f": L("#2B1594", [
        band("#E9EAF3", 0.0, 0.15), tt([("36", "#111116", "B"), ("RAPF 135", "#111116", "M")], 0.025, 0.14, fill=0.62, gap=0.5),
        tt([("ASTIA", WHITE, "B"), ("100F", WHITE, "B")], 0.20, 0.56, fill=0.68, gap=0.35),
        band("#E9EAF3", 0.60, 0.75), t("PROCESS CR-56/E-6", "#111116", 0.61, 0.67, "M"),
        t("Professional", "#2B1594", 0.675, 0.745, "SI", fill=0.68),
        band("#1E8433", 0.75, 1.0), t("FUJICHROME", WHITE, 0.77, 0.88, "B"), t("FUJIFILM", WHITE, 0.90, 0.985, "B"),
    ], "e6"),
    "sensia100": L("#51479E", [
        band("#E6D6CB", 0.0, 0.15), t("36", "#251910", 0.02, 0.145, "B", fill=0.7),
        t("100", WHITE, 0.16, 0.395, "B", fill=0.78),
        band("#E6D6CB", 0.40, 0.58), t("Sensia", "#251910", 0.405, 0.575, "B", fill=0.72, italic=True, maxa=0.56),
        t("DAYLIGHT", "#251910", 0.46, 0.53, "M", a=0.93, align="r"),
        band("#209C27", 0.58, 1.0), t("FUJICHROME", WHITE, 0.61, 0.74, "B"),
        t("FILM FOR COLOR SLIDES", WHITE, 0.77, 0.84, "M"), t("FUJIFILM", WHITE, 0.87, 0.98, "B"),
    ], "e6"),
    # ---- Fuji black and white
    "acros100": L("#118624", [
        tt([("FUJIFILM", WHITE, "B"), ("NEOPAN", WHITE, "M")], 0.03, 0.14, fill=0.66, gap=0.5),
        tt([("100", WHITE, "M"), ("B/W", WHITE, "B")], 0.15, 0.29, fill=0.80, gap=0.6),
        band("#D3D2D9", 0.30, 0.60), t("ACROS", "#2D2F32", 0.32, 0.58, "M", fill=0.72, track=0.12),
        band("#2D2F32", 0.60, 1.0), t("ULTRA FINE GRAIN", WHITE, 0.66, 0.74, "M"),
        t("FILM FOR BLACK & WHITE PRINTS", WHITE, 0.80, 0.88, "M"),
    ], "bw"),
    "neopan1600": L("#036A1B", [
        band("#035315", 0.0, 0.40), t("FUJIFILM", WHITE, 0.03, 0.13, "B"),
        t("FILM FOR BLACK & WHITE PRINTS", WHITE, 0.155, 0.215, "M"),
        t("NEOPAN", WHITE, 0.23, 0.39, "B", fill=0.70),
        t("Professional", WHITE, 0.43, 0.55, "SI", fill=0.66),
        t("1600", WHITE, 0.58, 0.95, "B", fill=0.70),
    ], "bw"),
    # ---- Ilford
    "hp5": L("#B1B1B3", [
        ilford_head("#131213"),
        t("HP5", "#218E4F", 0.25, 0.53, "B", fill=0.70),
        ("checker", "#131213", 0.56, 0.75, 0.0, 1.0, 26, 2),
        band("#B1B1B3", 0.59, 0.72, 0.055, 0.40), t("PLUS", "#131213", 0.60, 0.71, "B", fill=0.72, maxa=0.31),
        tt([("400", "#131213", "B"), ("BLACK & WHITE FILM", "#131213", "M")], 0.82, 0.96, fill=0.60, gap=0.6),
    ], "bw"),
    "delta100": L("#FFFFFF", [
        ilford_head("#2D3D43"),
        ("outline", "#4A9FD0", [(0.075, 0.57), (0.195, 0.57), (0.135, 0.30)], 0.035),
        t("DELTA", "#4A9FD0", 0.28, 0.59, "B", a=0.23, fill=0.70, maxa=0.52),
        t("100", "#2D3D43", 0.34, 0.56, "B", a=0.93, align="r", fill=0.66),
        t("PROFESSIONAL", "#4A9FD0", 0.64, 0.78, "B", fill=0.60),
        t("BLACK & WHITE FILM", "#2D3D43", 0.84, 0.93, "M"),
    ], "bw"),
    "delta400": L("#ECEBE9", [
        ilford_head("#171713"),
        t("400", "#ECEBE9", 0.34, 0.66, "B", a=0.94, align="r", fill=0.74, stroke=("#7FB85A", 0.06), maxa=0.30),
        ("outline", "#8EDA56", [(0.075, 0.66), (0.195, 0.66), (0.135, 0.36)], 0.035),
        t("DELTA", "#8EDA56", 0.36, 0.66, "B", a=0.23, fill=0.70, maxa=0.36),
        t("PROFESSIONAL", "#171713", 0.74, 0.86, "B", fill=0.60),
        t("36   135", "#171713", 0.89, 0.97, "M"),
    ], "bw"),
    "delta3200": L("#F2F2F4", [
        band("#7C609E", 0.0, 0.12), tt([("36", WHITE, "B"), ("EI 3200/36°  DELTA  36 EXP", WHITE, "M")], 0.02, 0.11, fill=0.62, gap=0.6),
        t("ILFORD", "#231A37", 0.14, 0.32, "B", fill=0.62, italic=True, track=0.02),
        ("poly", "#523579", [(0.075, 0.62), (0.195, 0.62), (0.135, 0.37)]),
        t("DELTA", "#523579", 0.35, 0.64, "B", a=0.23, fill=0.70, maxa=0.36),
        t("3200", "#231A37", 0.35, 0.64, "B", a=0.93, align="r", fill=0.70, maxa=0.30),
        t("PROFESSIONAL", "#7C609E", 0.70, 0.84, "B", fill=0.60),
        t("BLACK & WHITE FILM", "#231A37", 0.88, 0.96, "M"),
    ], "bw"),
    "fp4": L("#141515", [
        ilford_head(WHITE),
        t("FP4", "#AEF2FA", 0.26, 0.60, "B", fill=0.74),
        t("plus", "#AEF2FA", 0.36, 0.56, "SX", a=0.47, fill=0.62),
        t("125", WHITE, 0.63, 0.84, "B", fill=0.70),
        t("36   135", WHITE, 0.88, 0.96, "M"),
    ], "bw"),
    "panf50": L("#95AFCC", [
        band("#F3951D", 0.0, 0.35), t("36", WHITE, 0.03, 0.21, "B", fill=0.70),
        t("PAN F PLUS 50 • 36 EXP", WHITE, 0.235, 0.32, "M"),
        t("ILFORD", INK, 0.37, 0.55, "B", fill=0.64, italic=True, track=0.02),
        t("PAN F", "#F3951D", 0.57, 0.86, "B", fill=0.74, maxa=0.50),
        t("PLUS 50", INK, 0.66, 0.82, "B", a=0.93, align="r", fill=0.62),
        t("BLACK & WHITE FILM", INK, 0.89, 0.97, "M"),
    ], "bw"),
    "hps800": L("#81C399", [
        t("OPEN AND DEVELOP IN TOTAL DARKNESS", "#2B3A2E", 0.03, 0.115, "M"),
        t("35mm          EXPOSURES", "#2B3A2E", 0.13, 0.20, "M"),
        t("ILFORD", WHITE, 0.25, 0.55, "B", fill=0.72, stroke=("#2B3A2E", 0.06), track=0.03),
        t("HPS FILM", "#2B3A2E", 0.56, 0.72, "M", fill=0.66, track=0.14),
        t("EXPOSURE INDEX 800", "#2B3A2E", 0.74, 0.85, "M"),
        t("MADE IN ENGLAND", "#2B3A2E", 0.89, 0.96, "M"),
    ], "bw", caps="steel"),
    "xp2": L("#C8C8CE", [
        ilford_head("#0B0B0C"),
        t("XP2", "#BF2B2A", 0.26, 0.56, "B", fill=0.76, stroke=("#0B0B0C", 0.045)),
        t("SUPER", "#0B0B0C", 0.36, 0.52, "SX", a=0.50, fill=0.62),
        t("400", "#0B0B0C", 0.60, 0.80, "B", fill=0.70),
        ("rbox", "#BF2B2A", 0.74, 0.92, 0.60, 0.80, 0.02), t("C41", WHITE, 0.63, 0.77, "B", a=0.83, align="c", maxa=0.15),
        t("BLACK & WHITE FILM", "#0B0B0C", 0.86, 0.95, "M"),
    ], "bw"),
    # ---- Agfa
    "vista200": L("#A40222", [
        t("AGFAPHOTO", WHITE, 0.03, 0.15, "B"), ("disc", K_RED, 0.56, 0.09, 0.045),
        t("Film For Color Prints", WHITE, 0.165, 0.225, "M"),
        t("vista", "#E2B529", 0.25, 0.65, "B", fill=0.60, italic=True),
        t("plus", "#E2B529", 0.66, 0.79, "SX", fill=0.68),
        band("#E2B529", 0.82, 0.92), t("200", "#A40222", 0.83, 0.91, "B", fill=0.74),
    ]),
    "ultra100": L("#C3C2C5", [
        band("#D2601E", 0.0, 0.10),
        ("poly", "#D2601E", [(0.07, 0.215), (0.14, 0.13), (0.21, 0.215), (0.14, 0.30)]),
        t("AGFA", INK, 0.14, 0.29, "B", a=0.25, fill=0.66),
        t("AGFACOLOR ULTRA 36-100/21°", INK, 0.325, 0.39, "M"),
        t("ULTRA", "#3A3A3A", 0.42, 0.72, "M", fill=0.72, track=0.16, maxa=0.62),
        t("color", "#D2601E", 0.60, 0.70, "SI", a=0.93, align="r", fill=0.7),
        t("For ultra high color saturation", INK, 0.745, 0.80, "M"),
        ("rbox", INK, 0.07, 0.27, 0.815, 0.895, 0.012), t("100", "#C3C2C5", 0.825, 0.885, "B", a=0.17, align="c", fill=0.74, maxa=0.17),
        band("#D2601E", 0.90, 1.0),
    ]),
    "precisa100": L("#AE332D", [
        t("AGFAPHOTO", WHITE, 0.03, 0.15, "B"), ("disc", K_RED, 0.56, 0.09, 0.045),
        t("CT", "#AE332D", 0.19, 0.60, "B", fill=0.74, stroke=(WHITE, 0.05)),
        band("#2D7FD0", 0.60, 0.63, 0.07, 0.42),
        t("precisa", WHITE, 0.22, 0.40, "SI", a=0.93, align="r", fill=0.70),
        t("100", WHITE, 0.65, 0.90, "B", fill=0.76),
        t("36 EXP", WHITE, 0.74, 0.84, "M", a=0.93, align="r"),
    ], "e6"),
    "apx25": L("#BEC1B8", [
        ("poly", "#9B3930", [(0.07, 0.11), (0.135, 0.03), (0.20, 0.11), (0.135, 0.19)]),
        t("AGFAPAN", "#1E1E1B", 0.05, 0.17, "B", a=0.24),
        t("APX 25", "#1E1E1B", 0.21, 0.50, "B", fill=0.72, italic=True),
        t("PROFESSIONAL", "#1E1E1B", 0.53, 0.68, "B", fill=0.64),
        t("35mm B&W Film   20 exposures", "#1E1E1B", 0.70, 0.76, "M"),
        band("#9B3930", 0.78, 0.82), band("#1E1E1B", 0.82, 0.84), band("#9B3930", 0.84, 0.88),
    ], "bw"),
    "apx100": L("#979B89", [
        band("#171615", 0.0, 0.12), t("100", WHITE, 0.02, 0.11, "B", fill=0.7),
        t("APX", "#979B89", 0.15, 0.50, "B", fill=0.72, stroke=("#171615", 0.05)),
        t("PROFESSIONAL", "#171615", 0.53, 0.68, "B", fill=0.64),
        tt([("135 36", "#171615", "M"), ("DX", "#171615", "B")], 0.71, 0.82, fill=0.62, gap=0.8),
        ("disc", "#C8302C", 0.10, 0.905, 0.05), t("AGFAPHOTO", "#171615", 0.86, 0.95, "B", a=0.15),
    ], "bw"),
    # ---- CineStill, Lomography, Rollei
    "cinestill800t": cinestill("#1B1917", "#FA0147", "800T", "#FA0147", [
        t("800Tungsten", "#FA0147", 0.22, 0.47, "CB", fill=0.70, italic=True),
        t("Xpro C-41", WHITE, 0.51, 0.59, "M"),
        t("color film for low light", WHITE, 0.63, 0.71, "M"),
    ], foot="#FA0147"),
    "cinestill400t": cinestill("#6E2EC8", WHITE, "400T", WHITE, [
        t("EI 400/27°   Tungsten 3200K", WHITE, 0.21, 0.27, "M"),
        t("400T", WHITE, 0.29, 0.60, "B", fill=0.76),
        t("CineStill", WHITE, 0.62, 0.79, "B", fill=0.70),
        t("versatile color film", WHITE, 0.82, 0.885, "M"),
    ]),
    "redscale100": L("#E86435", [
        band("#7D9751", 0.13, 0.35, 0.05, 0.80), t("REDSCALE XR", "#E0DD9D", 0.145, 0.335, "CX", fill=0.72, maxa=0.70),
        band("#7D9751", 0.37, 0.55, 0.05, 0.60), t("NEGATIVE", "#E0DD9D", 0.385, 0.535, "CX", fill=0.72, maxa=0.50),
        t("35MM FILM 135-36", "#E0DD9D", 0.575, 0.635, "B"),
        band("#7D9751", 0.66, 0.90, 0.05, 0.56), t("50-200", "#E0DD9D", 0.675, 0.885, "CX", fill=0.74, maxa=0.46),
        t("LOMOGRAPHY", "#E0DD9D", 0.925, 0.985, "B"),
    ]),
    "xproslide200": L("#89A0B0", [
        ("grad", "#5E94C8", "#C9DCE6", 0.0, 0.62), ("grad", "#C9DCE6", "#6E7F58", 0.62, 1.0),
        ("disc", "#F4F1E4", 0.74, 0.30, 0.13), ("disc", "#FFFFFF", 0.56, 0.42, 0.09),
        ("rbox", "#C8202E", 0.05, 0.47, 0.05, 0.19, 0.03), t("lomography", WHITE, 0.07, 0.17, "B", a=0.075, maxa=0.37),
        tt([("COLOR", "#E8452C", "CX"), ("SLIDE", "#F2C51E", "CX")], 0.42, 0.63, fill=0.72, gap=0.3, stroke=("#1A1A1A", 0.035)),
        tt([("X-PRO", "#2F6FD0", "CX"), ("200", "#3BAA4A", "CX")], 0.66, 0.87, fill=0.72, gap=0.3, stroke=("#1A1A1A", 0.035)),
    ], "e6"),
    "retro80s": rollei("#BBC9CE", "#42474A", "RETRO 80S", "#6BC8B9", "#42474A", "36   ISO 80/20°   RETRO 80S   36 EXP"),
    "retro100": rollei("#F4F5F5", "#212325", "RETRO 100", "#C8302C", "#212325", "36   ISO 100/21°   RETRO 100   36 EXP",
                       plus="TONAL"),
    "ortho25": rollei("#0A080B", "#FDFCFC", "ORTHO 25", "#D52E0E", "#A8A0A9", "ISO 25/15°   ORTHO 25 PLUS   36 EXP",
                      plus="plus"),
    "ir400": rollei("#070506", WHITE, "INFRARED", "#D9467A", "#BCB4BB", "ISO 400/27°   INFRARED   36 EXP"),
}

# The eleven stocks M-Film has from spektrafilm alone (Canon 0.2.6, Darkrooms 0.3.3). Not drawn from photographs:
# they follow the labels M-Film painted for them (Canon's catalog.py), as Canon's FOSCANS.BIN already has them
# (its gencans.py held these until the Sony art had its own). A photograph can replace any of them later.
def _portra_push(push, ei):
    """Portra 800's cartridge, marked with the push it was shot at."""
    liv = kodak_pro("PORTRA 800", "#262321")
    parts = [q for q in liv["parts"] if not (q[0] == "text" and q[1][0][0] == "Color Negative Film")]
    liv["parts"] = parts + [t(f"PUSH {push}   EI {ei}", "#E1AB03", 0.78, 0.94, "B", fill=0.70)]
    return liv

def _vision3(num, code, accent):
    """A motion picture negative respooled into a cartridge: Kodak's grey, the stock's colour, ECN-2."""
    grey = "#3A3B3D"
    return L(grey, [
        band(accent, 0.0, 0.16), t(f"{code}   135-36", INK, 0.03, 0.13, "B"),
        t("KODAK", WHITE, 0.21, 0.33, "B", fill=0.62, track=0.06),
        t("VISION3", accent, 0.36, 0.56, "CX", fill=0.72),
        t(num, WHITE, 0.58, 0.80, "B", fill=0.74),
        t("COLOR NEGATIVE FILM   ECN-2", WHITE, 0.84, 0.93, "M"),
    ] + knob_strip(accent, "ECN-2", INK), "e6")

SPEKTRA_LIVERIES = {
    "portra800p1": _portra_push(1, 1600),
    "portra800p2": _portra_push(2, 3200),
    "ultramax400": L("#F2B11B", [
        tt([("DX", "#22170F", "B"), ("400  36", "#22170F", "B")], 0.03, 0.17, fill=0.58),
        band("#1F4E9C", 0.22, 0.62),
        t("ULTRAMAX", WHITE, 0.26, 0.42, "B", fill=0.70),
        t("400", "#F2B11B", 0.44, 0.60, "B", fill=0.74),
        band(K_RED, 0.62, 0.68),
        t("Kodak", "#22170F", 0.72, 0.95, "B", fill=0.66, italic=True),
    ]),
    "c200": L("#1E8C4A", [
        band(WHITE, 0.0, 0.40), tt([("36", "#1C2420", "B"), ("CA135", "#1C2420", "M")], 0.02, 0.13, fill=0.66, gap=0.5),
        t("200", "#1C2420", 0.15, 0.37, "B", fill=0.78, italic=True),
        band("#C8202E", 0.40, 0.48),
        t("C200", WHITE, 0.52, 0.72, "B", fill=0.70),
        t("FUJICOLOR", WHITE, 0.75, 0.86, "SB"), t("FUJIFILM", WHITE, 0.88, 0.98, "B"),
    ]),
    "xtra400": L("#2F8A45", [
        band("#E5E3E6", 0.0, 0.25), tt([("36", "#1E1F1E", "B"), ("400", "#1E1F1E", "B")], 0.03, 0.24, fill=0.70, italic=True, gap=0.6),
        band("#C8202E", 0.25, 0.35),
        t("X-TRA", "#C8202E", 0.38, 0.59, "B", fill=0.70, italic=True, stroke=(WHITE, 0.05)),
        t("SUPERIA", WHITE, 0.62, 0.82, "B", fill=0.68), t("FUJIFILM", WHITE, 0.86, 0.98, "B"),
    ]),
    "e100": L("#141414", [
        band("#EF7D22", 0.0, 0.16), t("Kodak Professional", INK, 0.03, 0.14, "B", fill=0.60),
        t("EKTACHROME", WHITE, 0.22, 0.34, "M", track=0.04),
        t("E100", WHITE, 0.40, 0.76, "B", fill=0.72, maxa=0.60),
        t("COLOR REVERSAL FILM", "#EF7D22", 0.80, 0.88, "M"),
    ] + knob_strip("#EF7D22", "E-6", INK), "e6"),
    "vision50d": _vision3("50D", "5203", "#F0B429"),
    "vision200t": _vision3("200T", "5213", "#3F7FD6"),
    "vision250d": _vision3("250D", "5207", "#EF7D22"),
    "vision500t": _vision3("500T", "5219", "#8D5BD6"),
    "verita200d": L("#E6E6E8", [
        band("#C8202E", 0.0, 0.16), t("5206   135-36", WHITE, 0.03, 0.13, "B"),
        t("KODAK", INK, 0.21, 0.33, "B", fill=0.62, track=0.06),
        t("VERITA", "#C8202E", 0.36, 0.58, "CX", fill=0.72),
        t("200D", INK, 0.60, 0.80, "B", fill=0.74),
        t("COLOR NEGATIVE FILM   ECN-2", INK, 0.84, 0.93, "M"),
    ] + knob_strip("#C8202E", "ECN-2", WHITE), "e6"),
}

LIVERIES.update(SPEKTRA_LIVERIES)

# How sure each drawing is: "photo" from a photograph of the cartridge, "box" from its box,
# "family" where neither was found and the maker's design of the time is followed, "label" after M-Film's own
# painted label (the spektrafilm stocks).
SOURCE = {k: "photo" for k in LIVERIES}
SOURCE.update({k: "box" for k in ("kodachrome25", "elitechrome400", "hie", "pro160c", "provia400x")})
SOURCE.update({k: "family" for k in ("elite200", "elite400")})
SOURCE.update({k: "label" for k in SPEKTRA_LIVERIES})
