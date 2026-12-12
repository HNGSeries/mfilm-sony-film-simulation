"""The donation link as a QR code the app can draw, and the social accounts: app/donate.txt -> DonateCode.java.

    python3 tools/gen_donate.py

The code is made with error correction M and written as rows of 0 and 1, so the app needs no QR
encoder and no asset. Needs segno (pip install segno).
"""

from pathlib import Path

import segno

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app" / "donate.txt"
DST = ROOT / "app" / "src" / "app" / "mfilm" / "sony" / "app" / "DonateCode.java"


def main():
    label, url, follow = "", "", []
    for line in SRC.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        if line.lower().startswith("follow "):
            name, _, handle = line[7:].strip().rpartition(" ")
            follow.append((name.strip(), handle))
        elif not url:
            label, _, url = line.rpartition(" ")
    if not url:
        raise SystemExit(f"{SRC}: no link")
    qr = segno.make(url, error="m", micro=False)
    rows = ["".join("1" if b else "0" for b in r) for r in qr.matrix]
    body = ",\n".join(f'        "{r}"' for r in rows)
    social = ",\n".join(f'        {{"{n}", "{h}"}}' for n, h in follow)
    DST.write_text(f'''package app.mfilm.sony.app;

/** The donation link as a QR code. Written by tools/gen_donate.py from app/donate.txt: do not edit. */
final class DonateCode {{
    static final String LABEL = "{label.strip() or "Donate"}";
    static final String URL = "{url}";
    /** Where to follow the project: name, handle. */
    static final String[][] FOLLOW = {{
{social}
    }};
    /** The code's modules, a row at a time: '1' is dark. No quiet zone. */
    static final String[] ROWS = {{
{body}
    }};

    private DonateCode() {{
    }}
}}
''', encoding="utf-8")
    print(f"{DST.name}: {url} ({len(rows)} x {len(rows)}, version {qr.version}, error {qr.error})")


if __name__ == "__main__":
    main()
