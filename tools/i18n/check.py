#!/usr/bin/env python3
"""
Lists every text the app shows (the English in the Java sources that goes through Lang.t / Lang.f) and checks
each language file in app/assets/lang against that list.

  python3 tools/i18n/check.py              check every language file; exit 1 if one is missing a text
  python3 tools/i18n/check.py --keys       print the English texts, one per line (a new language starts here)
  python3 tools/i18n/check.py --template   print an empty language file to fill in

A language file is pairs of lines, English then translation, with a blank line between pairs. A text in
capitals needs no line of its own when the same words in small letters are there ("DARKROOM" comes from
"Darkroom"): the app makes the capitals itself.
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SRC = os.path.join(ROOT, "app", "src", "app", "mfilm", "sony")
LANG = os.path.join(ROOT, "app", "assets", "lang")

STR = r'"((?:[^"\\]|\\.)*)"'


def unescape(s):
    s = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), s)
    return s.replace("\\n", "\n").replace('\\"', '"')


def read(rel):
    return open(os.path.join(SRC, rel), encoding="utf-8").read()


def balanced(text, start):
    """The text inside the parentheses that open at text[start] == '('."""
    depth, i, in_str = 0, start, False
    while i < len(text):
        ch = text[i]
        if in_str:
            if ch == "\\":
                i += 1
            elif ch == '"':
                in_str = False
        elif ch == '"':
            in_str = True
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return text[start + 1:i]
        i += 1
    return ""


def first_arg(arg):
    depth, in_str = 0, False
    for i, ch in enumerate(arg):
        if in_str:
            if ch == '"' and arg[i - 1] != "\\":
                in_str = False
        elif ch == '"':
            in_str = True
        elif ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        elif ch == "," and depth == 0:
            return arg[:i]
    return arg


def literals(expr):
    """String literals in an expression; neighbours joined by + are one text."""
    out = []
    joined = re.sub(r'"\s*\+\s*"', "", expr)
    for m in re.finditer(STR, joined):
        out.append(unescape(m.group(1)))
    return out


def array(text, name):
    m = re.search(r"\b" + re.escape(name) + r"\s*=\s*\{", text)
    if not m:
        raise SystemExit("array not found: " + name)
    depth, i = 0, m.end() - 1
    while True:
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                break
        i += 1
    return text[m.end():i]


def keys():
    out = []

    def add(s):
        if s and s not in out:
            out.append(s)

    for dirpath, _, files in os.walk(SRC):
        for fn in sorted(files):
            if not fn.endswith(".java") or fn == "Lang.java":
                continue
            text = open(os.path.join(dirpath, fn), encoding="utf-8").read()
            for m in re.finditer(r"Lang\.(t|f)\(", text):
                arg = balanced(text, m.end() - 1)
                if m.group(1) == "f":
                    arg = first_arg(arg)
                for s in literals(arg):
                    add(s)
            # texts handed to a helper that translates them
            for m in re.finditer(r"\bdrawTopBar\(c, " + STR + r"\)", text):
                add(unescape(m.group(1)))
            if fn == "ScenePainter.java":
                for m in re.finditer(r"\bhint\(key\w+, ", text):
                    for s in literals(balanced(text, text.index("(", m.start()))):
                        add(s)
            if fn == "MFilmOverlayView.java":
                body = text[text.index("void buildHints()"):]
                body = body[:body.index("\n    }\n")]
                for arr in re.finditer(r"new String\[\] \{(.*?)\}\)", body, re.S):
                    lits = re.findall(STR, arr.group(1))
                    # key, label, key, label: a key made of arrow characters has no literal of its own
                    parts = [p.strip() for p in re.split(r",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)", arr.group(1))]
                    for i in range(1, len(parts), 2):
                        for s in literals(parts[i]):
                            add(s)

    st = read("app/Settings.java")
    for s in literals(array(st, "LABELS")):
        add(s)
    for s in literals(array(st, "ON_OFF")):
        add(s)
    for s in literals(array(st, "CHOICES")):
        add(s)
    add("Auto")
    help_rows = re.findall(r"\{" + STR + r",\s*" + STR + r"\}", array(st, "HELP"))
    for a, b in help_rows:
        add(unescape(a) + "\n" + unescape(b))
    km = read("roll/KeyMap.java")
    for name in ("DIAL_CHOICES", "BUTTON_CHOICES", "SLOT_NAMES"):
        for s in literals(array(km, name)):
            add(s)
    for s in literals(array(read("roll/ExposureModel.java"), "MODE_NAMES")):
        add(s)
    fc = read("roll/FilmCatalog.java")
    for s in literals(array(fc, "GROUP_NAMES")):
        add(s)
    for m in re.finditer(r"new Film\((.*)\),?\s*$", fc, re.M):
        add(literals(m.group(1))[-1])
    m = re.search(r"LABEL\s*=\s*" + STR, read("app/DonateCode.java"))
    add(unescape(m.group(1)))
    return out


def parse(path):
    pairs, src, bad = {}, None, []
    for no, line in enumerate(open(path, encoding="utf-8"), 1):
        s = line.strip().lstrip("\ufeff")
        if not s:
            if src is not None:
                bad.append("line %d: no translation under: %s" % (no - 1, src))
            src = None
            continue
        if s.startswith("#"):
            continue
        if src is None:
            src = s.replace("\\n", "\n")
        else:
            if src in pairs:
                bad.append("line %d: given twice: %s" % (no, src))
            pairs[src] = s.replace("\\n", "\n")
            src = None
    return pairs, bad


def optional(key, all_keys):
    """Capitals the app derives from the same words in small letters."""
    if key != key.upper():
        return False
    return any(k != key and k.upper() == key for k in all_keys)


def main():
    ks = keys()
    if "--keys" in sys.argv:
        for k in ks:
            print(k.replace("\n", "\\n"))
        return 0
    if "--template" in sys.argv:
        print("# M-Film Sony: <the language's own name>")
        print("# English, then the translation on the next line. A blank line between pairs.\n")
        for k in ks:
            if not optional(k, ks):
                print(k.replace("\n", "\\n") + "\n\n")
        return 0
    rc = 0
    files = sorted(f for f in os.listdir(LANG) if f.endswith(".txt")) if os.path.isdir(LANG) else []
    print("%d texts in the app (%d need a line; the rest are capitals of another)" % (
        len(ks), sum(1 for k in ks if not optional(k, ks))))
    for fn in files:
        pairs, bad = parse(os.path.join(LANG, fn))
        missing = [k for k in ks if k not in pairs and not optional(k, ks)]
        extra = [k for k in pairs if k not in ks]
        for k, v in pairs.items():
            if sorted(re.findall(r"\{\d\}", k)) != sorted(re.findall(r"\{\d\}", v)):
                bad.append("placeholders differ: %s -> %s" % (k.replace("\n", "\\n"), v.replace("\n", "\\n")))
            if v.count("\n") > k.count("\n"):
                bad.append("more lines than the English: %s" % k.replace("\n", "\\n"))
        print("%-10s %4d pairs, %d missing, %d not in the app, %d problems" % (
            fn, len(pairs), len(missing), len(extra), len(bad)))
        for k in missing:
            print("    missing: " + k.replace("\n", "\\n"))
        for k in extra:
            print("    not in the app: " + k.replace("\n", "\\n"))
        for b in bad:
            print("    " + b)
        if missing or bad:
            rc = 1
    return rc


if __name__ == "__main__":
    sys.exit(main())
