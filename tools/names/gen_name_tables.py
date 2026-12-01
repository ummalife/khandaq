#!/usr/bin/env python3
"""Regenerate the Unicode tables embedded in name_vectors_check.py.

Reads four files of one Unicode Character Database release (the same release as Python's
unicodedata.unidata_version) and rewrites the block between the GENERATED markers of the
reference implementation:

  Scripts.txt                 -> SCRIPT_RANGES  (only code points that are letters or marks),
                                 DIGIT_SYSTEMS  (the zero of every ten decimal digits that are not
                                 styled copies of others, and their script)
  DerivedCoreProperties.txt   -> DEFAULT_IGNORABLE_RANGES (Default_Ignorable_Code_Point)
  PropList.txt                -> WHITE_SPACE_RANGES (White_Space), REGIONAL_INDICATOR_RANGES
  emoji/emoji-data.txt        -> EMOJI_RANGES (Extended_Pictographic + Emoji_Modifier)

Usage:
  python3 -I gen_name_tables.py UCD_DIR REFERENCE_PY
"""
import sys
import unicodedata
from pathlib import Path

BEGIN = "# ---- BEGIN GENERATED TABLES (gen_name_tables.py) ----"
END = "# ---- END GENERATED TABLES ----"


def parse_ucd(path: Path, wanted=None) -> dict:
    """Map code point -> property value for every line whose value is in `wanted` (or all)."""
    out = {}
    with path.open(encoding="utf-8") as fh:
        for raw in fh:
            line = raw.split("#", 1)[0].strip()
            if not line:
                continue
            fields = [f.strip() for f in line.split(";")]
            rng, value = fields[0], fields[1]
            if wanted is not None and value not in wanted:
                continue
            first, _, last = rng.partition("..")
            lo = int(first, 16)
            hi = int(last, 16) if last else lo
            for cp in range(lo, hi + 1):
                out[cp] = value
    return out


def to_ranges(cps) -> list:
    ranges = []
    for cp in sorted(cps):
        if ranges and ranges[-1][1] == cp - 1:
            ranges[-1][1] = cp
        else:
            ranges.append([cp, cp])
    return [tuple(r) for r in ranges]


def script_ranges(scripts: dict) -> list:
    """Ranges of (lo, hi, script) covering every letter/mark; other code points may fall inside."""
    ranges = []
    for cp in range(0x110000):
        if unicodedata.category(chr(cp))[0] not in "LM":
            continue
        script = scripts.get(cp, "Unknown")
        if ranges and ranges[-1][2] == script:
            ranges[-1][1] = cp
        else:
            ranges.append([cp, cp, script])
    return [tuple(r) for r in ranges]


def digit_systems(scripts: dict) -> list:
    """(zero, script) of every ten decimal digits; full-width, mathematical and other styled digits
    are left out: they fold to ASCII digits."""
    systems = {}
    for cp in range(0x110000):
        ch = chr(cp)
        if unicodedata.category(ch) == "Nd" and not unicodedata.decomposition(ch).startswith("<"):
            systems.setdefault(cp - unicodedata.digit(ch), []).append((cp, scripts.get(cp, "Unknown")))
    out = []
    for zero, digits in sorted(systems.items()):
        if [cp for cp, _ in digits] != list(range(zero, zero + 10)) or len({sc for _, sc in digits}) != 1:
            raise SystemExit(f"U+{zero:04X} does not start one system of ten digits")
        out.append((zero, digits[0][1]))
    return out


def fmt_systems(systems: list) -> str:
    body = ",\n".join(f"    (0x{zero:04X}, {script!r})" for zero, script in systems)
    return f"DIGIT_SYSTEMS = (\n{body},\n)\n"


def fmt_pairs(name: str, ranges: list) -> str:
    body = ",\n".join(f"    (0x{lo:04X}, 0x{hi:04X})" for lo, hi in ranges)
    return f"{name} = (\n{body},\n)\n"


def fmt_scripts(ranges: list) -> str:
    body = ",\n".join(f"    (0x{lo:04X}, 0x{hi:04X}, {script!r})" for lo, hi, script in ranges)
    return f"SCRIPT_RANGES = (\n{body},\n)\n"


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    ucd = Path(sys.argv[1])
    target = Path(sys.argv[2])
    header = (ucd / "Scripts.txt").read_text(encoding="utf-8").splitlines()[0]
    version = header.split("-")[1].rsplit(".", 1)[0]
    if version != unicodedata.unidata_version:
        print(f"UCD {version} != Python unicodedata {unicodedata.unidata_version}", file=sys.stderr)
        return 1

    scripts = parse_ucd(ucd / "Scripts.txt")
    dicp = parse_ucd(ucd / "DerivedCoreProperties.txt", {"Default_Ignorable_Code_Point"})
    white = parse_ucd(ucd / "PropList.txt", {"White_Space"})
    regional = parse_ucd(ucd / "PropList.txt", {"Regional_Indicator"})
    emoji = parse_ucd(ucd / "emoji" / "emoji-data.txt" if (ucd / "emoji").is_dir()
                      else ucd / "emoji-data.txt", {"Extended_Pictographic", "Emoji_Modifier"})

    block = "\n".join([
        BEGIN,
        f"UNICODE_VERSION = {version!r}",
        "",
        fmt_scripts(script_ranges(scripts)),
        fmt_systems(digit_systems(scripts)),
        fmt_pairs("DEFAULT_IGNORABLE_RANGES", to_ranges(dicp)),
        fmt_pairs("WHITE_SPACE_RANGES", to_ranges(white)),
        fmt_pairs("EMOJI_RANGES", to_ranges(set(emoji) | set(regional))),
        END,
    ])
    text = target.read_text(encoding="utf-8")
    start = text.index(BEGIN)
    stop = text.index(END) + len(END)
    target.write_text(text[:start] + block + text[stop:], encoding="utf-8")
    print(f"tables for Unicode {version} written to {target}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
