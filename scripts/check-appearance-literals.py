#!/usr/bin/env python3
"""The literal ratchet of task 16 (design/DESIGN.md "Appearance"): colours, type sizes, font families and radii
written into client code instead of taken from the tokens may only become fewer.

Each client is counted per kind of literal (the patterns are below, simple on purpose, so a count can be
reproduced and argued with). Generated token files, tests and vendored code are not counted. The counts of
master are written in appearance-literals.json next to this script; a change that adds a literal of any kind
fails, and a change that removes some writes the new, lower counts (--update), so they cannot creep back.

    python3 -I scripts/check-appearance-literals.py            check against the written counts
    python3 -I scripts/check-appearance-literals.py --update   write the counts of this checkout
    python3 -I scripts/check-appearance-literals.py --list KIND   the files with literals of one kind, most first

Standard library only.
"""

import json
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASELINE = Path(__file__).with_name("appearance-literals.json")
ANDROID = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main"
IOS = ROOT / "khandaq-ios"
DESKTOP = ROOT / "khandaq-desktop"

GENERATED = {
    ANDROID / "res/values/kq_colors.xml", ANDROID / "res/values-night/kq_colors.xml",
    ANDROID / "res/values/kq_dimens.xml", ANDROID / "res/values/kq_type.xml", ANDROID / "res/values-ar/kq_type.xml",
    IOS / "Antidote/DesignTokens.swift", IOS / "Antidote/default-theme.yaml", IOS / "Antidote/dark-theme.yaml",
    DESKTOP / "src/widget/air/airtokens.h",
}
HEX = r"#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{3})\b"


def files(base, patterns, exclude=()):
    found = set()
    for pattern in patterns:
        for path in base.glob(pattern):
            text = path.as_posix()
            if path in GENERATED or path.name.startswith("kq_ic_") or any(part in text for part in exclude):
                continue
            if "/test" in text.lower() or "Tests/" in text or "_test." in text or text.endswith("Test.swift"):
                continue
            found.add(path)
    return sorted(found)


def kinds():
    """{client: [(kind, files, pattern)]}: only literals, never the token references they should become."""
    android_code = files(ANDROID / "java/com/zoffcc", ["**/*.java", "**/*.kt"]) + files(ANDROID / "java/org/khandaq", ["**/*.java", "**/*.kt"])
    android_layout = files(ANDROID / "res", ["layout*/*.xml"])
    android_drawable = files(ANDROID / "res", ["drawable*/*.xml", "color*/*.xml"])
    android_values = files(ANDROID / "res", ["values/*.xml", "values-night/*.xml"], exclude=("strings",))
    android_xml = android_layout + android_drawable + android_values
    ios_code = files(IOS, ["Antidote/**/*.swift", "shareextension/**/*.swift", "pushextension/**/*.swift"])
    desktop_code = files(DESKTOP / "src", ["**/*.cpp", "**/*.h"])
    desktop_css = files(DESKTOP / "themes", ["**/*.css", "**/*.qss", "**/*.ini"]) + files(DESKTOP / "res", ["**/*.css", "**/*.qss"])
    return {
        "android": [
            ("colour in code", android_code,
             r"Color\.(?:parseColor|rgb|argb|valueOf)\(|\bColor\.(?:WHITE|BLACK|RED|GREEN|BLUE|GRAY|DKGRAY|LTGRAY|YELLOW|CYAN|MAGENTA)\b"
             r"|\b0x(?:[fF]{2}|[0-9a-fA-F]{2})[0-9a-fA-F]{6}\b(?=[^;\n]*(?:olor|Paint|Tint|;))"),
            ("legacy colour resource in code", android_code, r"R\.color\.(?!kq_)\w+"),
            ("hex colour in layout or drawable", android_layout + android_drawable, HEX),
            ("legacy @color in XML", android_xml, r"@color/(?!kq_)\w+"),
            ("@android:color in XML", android_xml, r"@android:color/(?:white|black|darker_gray|holo_\w+)"),
            ("text size in sp in XML", android_layout + android_values, r"textSize\"?>?=?\"?\s*[\d.]+sp|<item name=\"android:textSize\">[\d.]+sp"),
            ("text size in dp or px in XML", android_layout + android_values,
             r"textSize\"?>?=?\"?\s*[\d.]+(?:dp|dip|px)|<item name=\"android:textSize\">[\d.]+(?:dp|px)"),
            ("setTextSize in dp or px", android_code, r"setTextSize\(\s*(?:TypedValue\.)?COMPLEX_UNIT_(?:DIP|PX)"),
            ("family in XML", android_layout + android_values, r"fontFamily\"?>?=?\"?\s*(?:sans-serif[\w-]*|serif|monospace|@font/khandaq_\w+)"),
            ("typeface in code", android_code,
             r"Typeface\.(?:create|createFromAsset|DEFAULT|DEFAULT_BOLD|MONOSPACE|SANS_SERIF)\b|ResourcesCompat\.getFont\("),
            ("radius in XML", android_xml, r"(?:[Rr]adius|cornerSize)\w*\"?>?=?\"?\s*[\d.]+dp"),
            ("radius in code", android_code, r"setCornerRadius\(\s*[\d.]+|[Rr]adius\w*\s*=\s*[\d.]+f?\s*\*|setCornerRadii\("),
        ],
        "ios": [
            ("UIColor from numbers", ios_code, r"UIColor\(\s*(?:red|white|hue|displayP3Red|hex|rgb|hexString)\s*:|UIColor\(\s*0x"),
            ("named UIKit colour", ios_code,
             r"UIColor\.(?:white|black|red|green|blue|gray|grey|lightGray|darkGray|yellow|orange|purple|brown|cyan|magenta)\b"
             r"|[=(,:]\s*\.(?:white|black|red|green|blue|gray|lightGray|darkGray|yellow|orange)\b(?!\s*\()"),
            ("system semantic colour", ios_code,
             r"(?<!font\()(?<!unscaled\()\.(?:systemBackground|secondarySystemBackground|tertiarySystemBackground|systemGroupedBackground|label|secondaryLabel"
             r"|tertiaryLabel|systemGray\d?|systemBlue|systemRed|systemGreen|systemOrange|systemTeal|separator|opaqueSeparator|systemFill"
             r"|tertiarySystemFill)\b"),
            ("legacy theme role", ios_code, r"colorForType\("),
            ("font of a fixed size", ios_code,
             r"(?:systemFont|boldSystemFont|italicSystemFont|monospacedSystemFont|monospacedDigitSystemFont)\(\s*ofSize:|khandaqFontWithSize\("),
            ("font by name", ios_code, r"UIFont\(\s*name:\s*\""),
            ("radius", ios_code, r"cornerRadius\s*=\s*[\d.]+\b|cornerRadius:\s*[\d.]+\b"),
        ],
        "desktop": [
            ("colour in code", desktop_code,
             r"QColor\(\s*(?:\d|0x|\"#|QStringLiteral\(\"#)|QColor::fromRgba?\(\s*(?:\d|0x)"
             r"|\bQt::(?:white|black|red|green|blue|gray|darkGray|lightGray|yellow|cyan|magenta|darkRed|darkGreen|darkBlue)\b|\"" + HEX + r"\""),
            ("hex colour in theme files", desktop_css, HEX),
            ("hex colour in style sheets in code", desktop_code, r"(?:background|color|border)[^;\"]*" + HEX),
            ("font size in code", desktop_code, r"set(?:Pixel|Point)Size(?:F)?\(\s*[\d.]+"),
            ("font-size in style sheets", desktop_css + desktop_code, r"font-size\s*:\s*[\d.]+"),
            ("family", desktop_code + desktop_css, r"setFamil(?:y|ies)\(\s*(?:QStringLiteral\()?\"|font-family\s*:"),
            ("radius in code", desktop_code, r"(?:drawRoundedRect|addRoundedRect)\([^;]*,\s*[\d.]+\s*,\s*[\d.]+\s*\)"),
            ("border-radius in style sheets", desktop_css + desktop_code, r"border-radius\s*:\s*[\d.]+"),
        ],
    }


def count():
    """({client: {kind: total}}, {(client, kind): Counter(path: hits)})."""
    totals, where = {}, {}
    for client, rules in kinds().items():
        totals[client] = {}
        for kind, paths, pattern in rules:
            regex = re.compile(pattern)
            per_file = Counter()
            for path in paths:
                try:
                    hits = len(regex.findall(path.read_text(encoding="utf-8", errors="replace")))
                except OSError:
                    continue
                if hits:
                    per_file[path.relative_to(ROOT).as_posix()] = hits
            totals[client][kind] = sum(per_file.values())
            where[(client, kind)] = per_file
    return totals, where


def main():
    totals, where = count()
    if "--list" in sys.argv:
        wanted = sys.argv[sys.argv.index("--list") + 1]
        for (client, kind), per_file in where.items():
            if kind == wanted:
                print(f"## {client}: {kind}")
                for path, hits in per_file.most_common():
                    print(f"  {hits:5d}  {path}")
        return 0
    if "--update" in sys.argv:
        BASELINE.write_text(json.dumps(totals, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"wrote {BASELINE.relative_to(ROOT)}")
        return 0
    baseline = json.loads(BASELINE.read_text(encoding="utf-8"))
    grown, fallen = [], []
    for client, counts in totals.items():
        for kind, total in counts.items():
            written = baseline.get(client, {}).get(kind)
            if written is None:
                grown.append(f"{client}: {kind} is not in {BASELINE.name}")
            elif total > written:
                grown.append(f"{client}: {kind} {written} -> {total}; take a token (design/system/tokens.json) instead"
                             f" (--list \"{kind}\" shows where they are)")
            elif total < written:
                fallen.append(f"{client}: {kind} {written} -> {total}")
    for line in grown:
        print("appearance literals: " + line, file=sys.stderr)
    if grown:
        return 1
    for line in fallen:
        print("appearance literals: " + line)
    if fallen:
        print("appearance literals: fewer than written, good; write the new counts with --update in the same change")
    print(f"appearance literals: {sum(sum(c.values()) for c in totals.values())} in all, none added")
    return 0


if __name__ == "__main__":
    sys.exit(main())
