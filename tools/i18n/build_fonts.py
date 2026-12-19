#!/usr/bin/env python3
"""
Builds the app's fonts in app/assets/fonts:

  MFilm-Medium.ttf, MFilm-SemiBold.ttf, MFilm-Cond.ttf
      Barlow Medium / SemiBold / Barlow Condensed SemiBold as they are (outlines, hinting, metrics), with
      Cyrillic (in its international forms, not Sofia's Bulgarian ones) and Greek from Sofia Sans and
      Thai from Prompt added.
  MFilm-<ja|sc|tc|kr>-Medium.ttf, -SemiBold.ttf, -Cond.ttf
      the same Barlow with the characters that language's file (app/assets/lang) uses, from Noto Sans
      JP / SC / TC / KR. Only the characters in use: run this again after changing a translation.

Why one merged file per face: Android 2.3 draws a text with one font and has no fallback the app can set, and
a line often mixes scripts ("Portra 400", "ISO", "RAW+JPG" beside the translated words).

Why no layout tables: Android 2.3 does not shape text. The added glyphs carry no GSUB/GPOS; Thai marks that
need another form (higher over a vowel, to the left over a tall letter) are given private-use codes here and
chosen by Lang.shapeThai in the app. The PC preview draws the same way, as there are no tables to apply.

Sources (all SIL Open Font License 1.1), the static TTFs Google Fonts serves:
  Barlow-Medium.ttf Barlow-SemiBold.ttf BarlowCondensed-SemiBold.ttf
  SofiaSans-Medium.ttf SofiaSans-SemiBold.ttf SofiaSansCondensed-SemiBold.ttf
  Prompt-Medium.ttf Prompt-SemiBold.ttf
  NotoSans{JP,SC,TC,KR}-Medium.ttf NotoSans{JP,SC,TC,KR}-SemiBold.ttf

Usage: python3 tools/i18n/build_fonts.py <folder with those files>      (needs fontTools)
"""
import os
import sys

from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "app", "assets", "fonts")
LANG = os.path.join(ROOT, "app", "assets", "lang")

# face -> (Barlow base, Sofia donor, Prompt donor, Noto weight, x-squeeze for Thai, x-squeeze for CJK)
FACES = {
    "Medium": ("Barlow-Medium.ttf", "SofiaSans-Medium.ttf", "Prompt-Medium.ttf", "Medium", 1.0, 1.0),
    "SemiBold": ("Barlow-SemiBold.ttf", "SofiaSans-SemiBold.ttf", "Prompt-SemiBold.ttf", "SemiBold", 1.0, 1.0),
    "Cond": ("BarlowCondensed-SemiBold.ttf", "SofiaSansCondensed-SemiBold.ttf", "Prompt-SemiBold.ttf",
             "SemiBold", 0.84, 0.88),
}
CJK = {"ja": ("NotoSansJP", "ja"), "sc": ("NotoSansSC", "zh-CN"), "tc": ("NotoSansTC", "zh-TW"),
       "kr": ("NotoSansKR", "ko")}
CJK_SCALE = 0.95            # a full-width character beside Barlow's capitals (700 of 1000)
DROP = ("GSUB", "GPOS", "GDEF", "DSIG", "hdmx", "LTSH", "VDMX", "meta", "STAT", "kern")

# Thai forms the app asks for by private-use code (Lang.shapeThai has the same list)
THAI_PUA = {
    0xF700: "thoThanthai.less", 0xF70F: "yoYingthai.less",
    0xF720: "doChadathai.short", 0xF721: "toPatakthai.short", 0xF722: "loChulathai.short",
    0xF701: "uni0E34.narrow", 0xF702: "uni0E35.narrow", 0xF703: "uni0E36.narrow", 0xF704: "uni0E37.narrow",
    0xF710: "uni0E31.narrow", 0xF711: "uni0E4D.narrow", 0xF712: "uni0E47.narrow",
    0xF718: "uni0E38.small", 0xF719: "uni0E39.small", 0xF71A: "uni0E3A.small",
    0xF730: "uni0E4D0E48", 0xF731: "uni0E4D0E49", 0xF732: "uni0E4D0E4A", 0xF733: "uni0E4D0E4B",
    0xF734: "uni0E4D0E48.narrow", 0xF735: "uni0E4D0E49.narrow", 0xF736: "uni0E4D0E4A.narrow",
    0xF737: "uni0E4D0E4B.narrow",
}
for k in range(5):                                   # the tone marks 0E48..0E4C
    tone = "uni0E%02X" % (0x48 + k)
    THAI_PUA[0xF705 + k] = tone + ".narrow"          # over a tall letter
    THAI_PUA[0xF70A + k] = tone                      # as it is
    THAI_PUA[0xF71B + k] = tone + ".small"           # high, over a vowel
    # 0xF713 + k (high and to the left) is made below: the high form moved as far as the narrow one is


def notice(font):
    """A font's copyright line (name record 0)."""
    return font["name"].getDebugName(0).strip()


def outline(font, name, sx=1.0, sy=1.0, dx=0.0):
    """The glyph as plain contours (components taken apart, no hinting), scaled and moved."""
    rec = DecomposingRecordingPen(font.getGlyphSet())
    font.getGlyphSet()[name].draw(rec)
    pen = TTGlyphPen(None)
    rec.replay(TransformPen(pen, (sx, 0, 0, sy, dx, 0)))
    return pen.glyph()


class Builder:
    def __init__(self, base_path):
        self.font = TTFont(base_path)
        for tag in DROP:
            if tag in self.font:
                del self.font[tag]
        self.cmaps = [t for t in self.font["cmap"].tables if t.isUnicode() and t.format in (4, 12)]
        self.font["cmap"].tables = self.cmaps
        self.have = set(self.font.getBestCmap().keys())
        self.added = 0

    def add(self, code, donor, name, sx=1.0, sy=1.0, dx=0.0, replace=False):
        if code in self.have and not replace:
            return False
        g = outline(donor, name, sx, sy, dx)
        new = "u%04X" % code
        glyf = self.font["glyf"]
        glyf[new] = g
        g.recalcBounds(glyf)
        adv = int(round(donor["hmtx"][name][0] * sx))
        self.font["hmtx"][new] = (adv, g.xMin if g.numberOfContours else 0)
        for t in self.cmaps:
            t.cmap[code] = new
        self.have.add(code)
        self.added += 1
        return True

    def add_range(self, donor, lo, hi, scale=1.0):
        cmap = donor.getBestCmap()
        names = set(donor.getGlyphOrder())
        for code in range(lo, hi + 1):
            if code in cmap:
                # Sofia Sans draws Cyrillic the Bulgarian way unless told the language (its "locl" feature);
                # with no layout tables that choice is made here: the international forms Russian reads
                name = cmap[code]
                if name + ".loclRUS" in names:
                    name += ".loclRUS"
                self.add(code, donor, name, scale, scale)

    def add_thai(self, prompt, sx):
        cmap = prompt.getBestCmap()
        for code in range(0x0E01, 0x0E5C):
            if code in cmap:
                self.add(code, prompt, cmap[code], sx, 1.0)
        for code, name in THAI_PUA.items():
            self.add(code, prompt, name, sx, 1.0)
        glyf = prompt["glyf"]
        for k in range(5):
            tone = "uni0E%02X" % (0x48 + k)
            shift = glyf[tone + ".narrow"].xMin - glyf[tone].xMin
            self.add(0xF713 + k, prompt, tone + ".small", sx, 1.0, shift * sx)

    def save(self, path, family, donors):
        f = self.font
        f.setGlyphOrder(list(f["glyf"].glyphOrder))
        f["post"].formatType = 3.0
        for rec in f["name"].names:
            if rec.nameID == 0:
                # the licence asks that every copy carries the notices of all it is made from
                rec.string = "\n".join([rec.toUnicode()] + [notice(d) for d in donors])
            elif rec.nameID in (1, 4, 16):
                rec.string = family
            elif rec.nameID == 6:
                rec.string = family.replace(" ", "")
            elif rec.nameID == 3:
                rec.string = family + " (M-Film)"
        f.save(path)
        return os.path.getsize(path)


def lang_chars(code):
    """Every character a language file draws that Barlow does not have (its translations only)."""
    path = os.path.join(LANG, code + ".txt")
    if not os.path.exists(path):
        return set()
    chars = set()
    src = None
    for line in open(path, encoding="utf-8"):
        s = line.strip().lstrip("\ufeff")
        if not s:
            src = None
            continue
        if s.startswith("#"):
            continue
        if src is None:
            src = s
        else:
            chars.update(s.replace("\\n", ""))
            src = None
    return chars


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    src = sys.argv[1]
    os.makedirs(OUT, exist_ok=True)
    names = {"ja": "\u65e5\u672c\u8a9e", "sc": "\u7b80\u4f53\u4e2d\u6587", "tc": "\u7e41\u9ad4\u4e2d\u6587",
             "kr": "\ud55c\uad6d\uc5b4"}
    for face, (base, sofia, prompt, noto_w, thai_sx, cjk_sx) in FACES.items():
        sofia_f = TTFont(os.path.join(src, sofia))
        prompt_f = TTFont(os.path.join(src, prompt))
        scale = 700.0 / sofia_f["OS/2"].sCapHeight       # Sofia's capitals to the height of Barlow's

        b = Builder(os.path.join(src, base))
        b.add_range(sofia_f, 0x0370, 0x03FF, scale)      # Greek
        b.add_range(sofia_f, 0x0400, 0x04FF, scale)      # Cyrillic
        b.add_thai(prompt_f, thai_sx)
        size = b.save(os.path.join(OUT, "MFilm-%s.ttf" % face), "MFilm Sans " + face, [sofia_f, prompt_f])
        print("MFilm-%s.ttf: +%d glyphs, %d bytes" % (face, b.added, size))

        for tag, (noto, code) in CJK.items():
            want = set(ord(ch) for ch in lang_chars(code) | set(names[tag]))
            if not want:
                continue
            noto_f = TTFont(os.path.join(src, "%s-%s.ttf" % (noto, noto_w)), lazy=True)
            cmap = noto_f.getBestCmap()
            b = Builder(os.path.join(src, base))
            missing = []
            for cp in sorted(want):
                if cp in b.have or cp < 0x80:
                    continue
                if cp in cmap:
                    b.add(cp, noto_f, cmap[cp], CJK_SCALE * cjk_sx, CJK_SCALE)
                else:
                    missing.append("U+%04X" % cp)
            size = b.save(os.path.join(OUT, "MFilm-%s-%s.ttf" % (tag, face)),
                          "MFilm Sans %s %s" % (tag.upper(), face), [noto_f])
            print("MFilm-%s-%s.ttf: +%d glyphs, %d bytes%s" % (tag, face, b.added, size,
                  (" MISSING " + " ".join(missing)) if missing else ""))


if __name__ == "__main__":
    main()
