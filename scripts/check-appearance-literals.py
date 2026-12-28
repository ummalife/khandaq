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
    python3 -I scripts/check-appearance-literals.py --self-test   the XML rules on made-up files, --update's LF

In Android XML a comment is never counted (an inbox number such as "#110" reads as a colour), and a hex colour of a
layout or a drawable only in an attribute value, where Android reads one.

Standard library only.
"""

import json
import re
import sys
import tempfile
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
    ANDROID / "res/values/kq_attrs.xml", ANDROID / "res/values/kq_palettes.xml", ANDROID / "res/values/kq_custom.xml",
    ANDROID / "java/com/zoffcc/applications/trifa/KqPaletteTokens.java",
    ANDROID / "java/com/zoffcc/applications/trifa/KqDeriveTokens.java",
    IOS / "Antidote/DesignTokens.swift", IOS / "Antidote/default-theme.yaml", IOS / "Antidote/dark-theme.yaml",
    DESKTOP / "src/widget/air/airtokens.h",
}
HEX = r"#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{3})\b"
XML_COMMENT = re.compile(r"<!--.*?-->", re.S)
# A colour of the tokens asked of a resource, the call spread over lines or not: getColor, getColorStateList.
TOKEN_PAST_PALETTE = r"\b(?:getColor|getColorStateList)\([^;]*?\bR\.color\.kq_\w+"
XML_ATTRIBUTE_VALUE = re.compile(r"""=\s*("[^"]*"|'[^']*')""")


def as_is(text):
    return text


def xml_without_comments(text):
    """The XML with its comments taken out."""
    return XML_COMMENT.sub(" ", text)


def xml_attribute_values(text):
    """The attribute values of the XML, its comments taken out, one per line."""
    return "\n".join(match.group(1) for match in XML_ATTRIBUTE_VALUE.finditer(xml_without_comments(text)))


def files(base, patterns, exclude=(), root=ROOT):
    found = set()
    for pattern in patterns:
        for path in base.glob(pattern):
            # The rules read the path inside the repository, not where it is checked out: from a folder whose name
            # held "strings" every file of Android's values/ went uncounted, and from one with "/test" every file.
            text = path.relative_to(root).as_posix()
            if path in GENERATED or path.name.startswith("kq_ic_") or any(part in text for part in exclude):
                continue
            if "/test" in text.lower() or "Tests/" in text or "_test." in text or text.endswith("Test.swift"):
                continue
            found.add(path)
    return sorted(found)


def drawn_by_another_process(code_files):
    """The Android XML the system draws in its own process: the RemoteViews layouts and the icons handed to a
    notification, and every layout, drawable and colour they name, as KqPaletteTest.drawnByAnotherProcess finds them.
    The palette in force does not reach that process and no attribute of our themes resolves there, so they name a
    token by its colour resource (@color/kq_*), which the system resolves under its own day or night."""
    code = "\n".join(path.read_text(encoding="utf-8", errors="replace") for path in code_files)
    todo = ["layout/" + name for name in re.findall(r"new RemoteViews\([^;]*?R\.layout\.(\w+)", code)]
    todo += ["drawable/" + name for name in re.findall(
        r"(?:setSmallIcon|setLargeIcon|addAction|Action\.Builder|setImageViewResource|createWithResource)"
        r"\([^;]*?R\.drawable\.(\w+)", code)]
    seen, drawn = set(), set()
    while todo:
        resource = todo.pop()
        if resource in seen:
            continue
        seen.add(resource)
        kind, name = resource.split("/", 1)
        for folder in sorted((ANDROID / "res").glob(kind + "*")):
            path = folder / (name + ".xml")
            if folder.name.split("-", 1)[0] != kind or not path.is_file():
                continue
            drawn.add(path)
            text = path.read_text(encoding="utf-8", errors="replace")
            todo += [f"{k}/{n}" for k, n in re.findall(r"@(layout|drawable|color)/(\w+)", text)]
    return drawn


def kinds():
    """{client: [(kind, files, pattern[, the part of a file read])]}: only literals, never the token references they
    should become. Without a fourth item a file is read whole; Android XML is read without its comments."""
    android_code = files(ANDROID / "java/com/zoffcc", ["**/*.java", "**/*.kt"]) + files(ANDROID / "java/org/khandaq", ["**/*.java", "**/*.kt"])
    android_layout = files(ANDROID / "res", ["layout*/*.xml"])
    android_drawable = files(ANDROID / "res", ["drawable*/*.xml", "color*/*.xml"])
    android_values = files(ANDROID / "res", ["values/*.xml", "values-night/*.xml"], exclude=("strings",))
    android_xml = android_layout + android_drawable + android_values
    drawn_elsewhere = drawn_by_another_process(android_code)
    ios_code = files(IOS, ["Antidote/**/*.swift", "shareextension/**/*.swift", "pushextension/**/*.swift"])
    desktop_code = files(DESKTOP / "src", ["**/*.cpp", "**/*.h"])
    desktop_css = files(DESKTOP / "themes", ["**/*.css", "**/*.qss", "**/*.ini"]) + files(DESKTOP / "res", ["**/*.css", "**/*.qss"])
    return {
        "android": [
            ("colour in code", android_code,
             r"Color\.(?:parseColor|rgb|argb|valueOf)\(|\bColor\.(?:WHITE|BLACK|RED|GREEN|BLUE|GRAY|DKGRAY|LTGRAY|YELLOW|CYAN|MAGENTA)\b"
             r"|\b0x(?:[fF]{2}|[0-9a-fA-F]{2})[0-9a-fA-F]{6}\b(?=[^;\n]*(?:olor|Paint|Tint|;))"),
            ("legacy colour resource in code", android_code, r"R\.color\.(?!kq_)\w+"),
            # Task 16, APP-01: a token read as its colour resource (ContextCompat.getColor(context, R.color.kq_ink)) is
            # Air's of the side in every theme, past the palette in force; AirUi.color(context, R.color.kq_ink) reads it.
            ("token read past the palette in code", android_code, TOKEN_PAST_PALETTE),
            ("hex colour in layout or drawable", android_layout + android_drawable, HEX, xml_attribute_values),
            ("legacy @color in XML", android_xml, r"@color/(?!kq_)\w+", xml_without_comments),
            # Task 16, stage 2b: a token in a layout, a drawable or a style is its theme attribute (?attr/kqInk), which
            # the palette in force sets; @color/kq_* stays only where Android takes no attribute (a <color> alias), and
            # in what another process draws (drawn_by_another_process), which is not counted.
            ("token @color in XML", [path for path in android_xml if path not in drawn_elsewhere], r"@color/kq_\w+",
             xml_without_comments),
            ("@android:color in XML", android_xml, r"@android:color/(?:white|black|darker_gray|holo_\w+)",
             xml_without_comments),
            ("text size in sp in XML", android_layout + android_values,
             r"textSize\"?>?=?\"?\s*[\d.]+sp|<item name=\"android:textSize\">[\d.]+sp", xml_without_comments),
            ("text size in dp or px in XML", android_layout + android_values,
             r"textSize\"?>?=?\"?\s*[\d.]+(?:dp|dip|px)|<item name=\"android:textSize\">[\d.]+(?:dp|px)",
             xml_without_comments),
            ("setTextSize in dp or px", android_code, r"setTextSize\(\s*(?:TypedValue\.)?COMPLEX_UNIT_(?:DIP|PX)"),
            ("family in XML", android_layout + android_values,
             r"fontFamily\"?>?=?\"?\s*(?:sans-serif[\w-]*|serif|monospace|@font/khandaq_\w+)", xml_without_comments),
            ("typeface in code", android_code,
             r"Typeface\.(?:create|createFromAsset|DEFAULT|DEFAULT_BOLD|MONOSPACE|SANS_SERIF)\b|ResourcesCompat\.getFont\("),
            ("radius in XML", android_xml, r"(?:[Rr]adius|cornerSize)\w*\"?>?=?\"?\s*[\d.]+dp", xml_without_comments),
            ("radius in code", android_code, r"setCornerRadius\(\s*[\d.]+|[Rr]adius\w*\s*=\s*[\d.]+f?\s*\*|setCornerRadii\("),
        ],
        "ios": [
            ("UIColor from numbers", ios_code, r"UIColor\(\s*(?:red|white|hue|displayP3Red|hex|rgb|hexString)\s*:|UIColor\(\s*0x"),
            ("named UIKit colour", ios_code,
             r"UIColor\.(?:white|black|red|green|blue|gray|grey|lightGray|darkGray|yellow|orange|purple|brown|cyan|magenta)\b"
             r"|[=(,:]\s*\.(?:white|black|red|green|blue|gray|lightGray|darkGray|yellow|orange)\b(?!\s*\()"),
            ("system semantic colour", ios_code,
             r"(?<!font\()(?<!unscaled\()(?<!AirKit)(?<!label\()\.(?:systemBackground|secondarySystemBackground|tertiarySystemBackground|systemGroupedBackground|label|secondaryLabel"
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
        for kind, paths, pattern, *part in rules:
            regex = re.compile(pattern)
            read = part[0] if part else as_is
            per_file = Counter()
            for path in paths:
                try:
                    hits = len(regex.findall(read(path.read_text(encoding="utf-8", errors="replace"))))
                except OSError:
                    continue
                if hits:
                    per_file[path.relative_to(ROOT).as_posix()] = hits
            totals[client][kind] = sum(per_file.values())
            where[(client, kind)] = per_file
    return totals, where


def write_lf(path, text):
    """Writes text as UTF-8 with LF on every system, byte for byte, as design/system/build.py does: a text-mode write
    gave CRLF on Windows, which the check, reading with universal newlines, never saw."""
    path.write_bytes(text.encode("utf-8"))


def self_test():
    """The XML rules on made-up text: what Android reads as a colour counts, a comment or plain text does not; and
    --update writes its counts with LF."""
    rules = {kind: (pattern, part[0]) for kind, _, pattern, *part in kinds()["android"] if part}
    pattern, read = rules["hex colour in layout or drawable"]
    cases = [
        ('<View android:background="#FFF" />', 1),
        ("<View android:background='#80112233' tools:text=\"#AABBCC\" />", 2),
        ("<!-- KHANDAQ (inbox #110): the gap of #102 -->\n<View android:background=\"@color/kq_bg\" />", 0),
        ("<!-- spans\n lines #abcdef\n-->\n<View android:tint=\"#123\" />", 1),
        ("<color>#FFFFFF</color>", 0),
        ('<item android:color="#00000073" /><!-- #114 -->', 1),
    ]
    failed = []
    for text, expected in cases:
        found = len(re.findall(pattern, read(text)))
        if found != expected:
            failed.append(f"{text!r}: {found} hex colours, expected {expected}")
    pattern, read = rules["text size in sp in XML"]
    for text, expected in (('<TextView android:textSize="14sp" />', 1), ('<!-- was android:textSize="14sp" -->', 0)):
        found = len(re.findall(pattern, read(text)))
        if found != expected:
            failed.append(f"{text!r}: {found} sizes, expected {expected}")
    for text, expected in (("ContextCompat.getColor(context, R.color.kq_ink);", 1),
                           ("ContextCompat.getColorStateList(\n        c, on ? R.color.kq_ink : R.color.kq_raised);", 1),
                           ("getResources().getColor(R.color.kq_bg)", 1),
                           ("AirUi.color(context, R.color.kq_ink);", 0),
                           ("ContextCompat.getColor(context, colorRes);", 0),
                           ("ContextCompat.getColor(context, R.color.tg_chat_bg);", 0)):
        found = len(re.findall(TOKEN_PAST_PALETTE, text))
        if found != expected:
            failed.append(f"{text!r}: {found} tokens past the palette, expected {expected}")
    with tempfile.TemporaryDirectory() as folder:
        probe = Path(folder) / BASELINE.name
        counts = json.dumps({"android": {"hex colour in layout or drawable": 1}}, indent=2) + "\n"
        write_lf(probe, counts)
        if probe.read_bytes() != counts.encode("utf-8"):
            failed.append(f"--update wrote {probe.read_bytes()!r}, not UTF-8 with LF")
    # A checkout in a folder whose name holds "strings" or "tests" counts the same files as any other.
    with tempfile.TemporaryDirectory(prefix="strings-") as folder:
        root = Path(folder) / "tests"
        values = root / "res" / "values"
        values.mkdir(parents=True)
        for name in ("colors.xml", "strings.xml"):
            (values / name).write_text("<resources />\n", encoding="utf-8")
        listed = [path.name for path in files(root / "res", ["values/*.xml"], exclude=("strings",), root=root)]
        if listed != ["colors.xml"]:
            failed.append(f"a checkout under {root.as_posix()} lists {listed} of values/, not ['colors.xml']")
    for line in failed:
        print("appearance literals self-test: " + line, file=sys.stderr)
    if failed:
        return 1
    print("appearance literals self-test: ok")
    return 0


def main():
    if "--self-test" in sys.argv:
        return self_test()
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
        write_lf(BASELINE, json.dumps(totals, indent=2, ensure_ascii=False) + "\n")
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
