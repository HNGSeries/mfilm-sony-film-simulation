"""Brings the film looks over from the Canon repository: the colour tables and the per-stock numbers.

    python3 tools/gen_looks.py --canon ../mfilm-canon-film-simulation --tables <dir with LOOKnn.LUT>

  --tables   the LOOKnn.LUT files of an M-Film Canon release (v0.2.5: ML/DATA/MFILM in the zip), with its
             TABLES.txt beside them. Each is copied to app/assets/looks/<key>.lut after its SHA-256 has been
             checked against TABLES.txt; TABLES.txt and the licence notes go with them.
  --canon    the Canon repository; ml-dev/films/films.py gives the numbers of FilmLook.ALL, which is
             rewritten between the "generated" markers.

Leave --tables out to refresh only FilmLook.java.
"""
import argparse
import hashlib
import re
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOOKS = ROOT / "app" / "assets" / "looks"
JAVA = ROOT / "app" / "src" / "app" / "mfilm" / "sony" / "dark" / "FilmLook.java"
CATALOG = ROOT / "app" / "src" / "app" / "mfilm" / "sony" / "roll" / "FilmCatalog.java"
BEGIN = "    // ---- generated: tools/gen_looks.py\n"
END = "    // ---- end generated\n"


def catalog():
    return re.findall(r'new Film\("([a-z0-9]+)",', CATALOG.read_text(encoding="utf-8"))


def f(x):
    return repr(float(x)) + "f"


def rows(canon):
    sys.path.insert(0, str(Path(canon) / "ml-dev" / "films"))
    from films import FILMS  # noqa: E402
    out = []
    for key in catalog():
        d = FILMS[key]
        tint = d.get("hal_tint", (1.0, 0.28, 0.06))
        out.append('        new FilmLook("%s", %s, %s, %s, %s, %s, %s, %s, %s, %s, %s),\n' % (
            key, "true" if d.get("slide") else "false", f(d.get("ev", 0.0)), f(d.get("halation", 0.0)),
            f(d.get("hal_thr", 0.75)), f(tint[0]), f(tint[1]), f(tint[2]),
            f(d.get("grain", 0.0)), f(d.get("grain_size", 1.0)), "true" if d.get("mono") else "false"))
    return out


def copy_tables(src):
    src = Path(src)
    listing = (src / "TABLES.txt").read_text(encoding="utf-8")
    want = set(catalog())
    LOOKS.mkdir(parents=True, exist_ok=True)
    n = 0
    for line in listing.splitlines():
        m = re.match(r"(LOOK\d+\.LUT)\s+(\S+)\s+.*\s([0-9a-f]{64})\s*$", line)
        if not m or m.group(2) not in want:
            continue
        data = (src / m.group(1)).read_bytes()
        if hashlib.sha256(data).hexdigest() != m.group(3):
            sys.exit("%s does not match TABLES.txt" % m.group(1))
        (LOOKS / (m.group(2) + ".lut")).write_bytes(data)
        want.discard(m.group(2))
        n += 1
    if want:
        sys.exit("no table for: " + ", ".join(sorted(want)))
    for extra in ("TABLES.txt", "SPEKTRAFILM_CHANGELOG.txt", "SPEKTRAFILM_LICENSE.txt"):
        if (src / extra).exists():
            shutil.copy(src / extra, LOOKS / extra)
    print("%d tables -> %s" % (n, LOOKS))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--canon", required=True)
    ap.add_argument("--tables", default="")
    a = ap.parse_args()
    if a.tables:
        copy_tables(a.tables)
    src = JAVA.read_text(encoding="utf-8")
    i = src.index(BEGIN) + len(BEGIN)
    j = src.index(END)
    head = src[i:src.index("{\n", i) + 2]
    JAVA.write_text(src[:i] + head + "".join(rows(a.canon)) + "    };\n" + src[j:], encoding="utf-8")
    print("FilmLook.ALL rewritten")


if __name__ == "__main__":
    main()
