#!/usr/bin/env python3
"""The reference of the font cascade (task 16, design/DESIGN.md "Appearance"), checked against script_runs.json.

A character of text is drawn by the first face of its chain that has it (its cmap), so the script of the text
picks the face, not the language of the interface. The chain comes from tokens.json "cascade": the person's
choice for Arabic (plex, naskh, system) and whether the interface language is written in Arabic script, which
puts the Arabic face first. Our own words take plex, or naskh in an interface language of cascade.naskh-first
(script_runs.json "own"). A combining mark stays in the face of the letter before it when that face has the
mark. "system" is whatever the operating system falls back to. When the person chooses the system's face for Latin
and Cyrillic (type.families.latin "system"), the chain is cascade.latin-system's for their choice for Arabic in every
interface language, and starts with "ui", the system's interface face: its cmap here is UI_BLOCKS, Latin, Greek and
Cyrillic and none of Arabic, which SF Pro, Roboto and the desktops' interface faces all draw (04.12.2026).

Each case of script_runs.json (cases for the Plex face of Latin, latin-system.cases for the system's) names pieces
of its text and the face that must draw every character of each piece, spaces and joiners (ZWNJ, ZWJ, variation selectors) excepted: engines differ on those, and they draw
nothing of their own. The clients assert the same pieces: iOS from the fonts of the CoreText runs, the desktop
from the QRawFont of each QGlyphRun, Android from its chain and, on Android 8 and 9, from where its spans lie.

    python3 -I tools/appearance/script_runs_check.py

Standard library only.
"""

import json
import struct
import sys
import unicodedata
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
TOKENS = ROOT / "design" / "system" / "tokens.json"
FONTS = ROOT / "design" / "system" / "fonts"
VECTORS = HERE / "script_runs.json"
FACE_FILES = {
    "text": FONTS / "IBMPlexSans-Regular.ttf",
    "arabic": FONTS / "IBMPlexSansArabic-Regular.ttf",
    "naskh": FONTS / "naskh" / "NotoNaskhArabic-Regular.ttf",
}
IGNORED = {0x200C, 0x200D, 0xFE0E, 0xFE0F}
# The system's interface face ("ui"): Basic Latin, Latin-1, Latin Extended A, B and Additional, the combining
# diacritical marks, Greek, Cyrillic and its supplement, and the punctuation of General Punctuation (not its
# spaces, joiners and direction marks).
UI_BLOCKS = [(0x20, 0x7E), (0xA0, 0x24F), (0x300, 0x36F), (0x370, 0x3FF), (0x400, 0x52F), (0x1E00, 0x1EFF),
             (0x2010, 0x2027), (0x2030, 0x205E)]


def cmap(path):
    """The code points a TrueType file maps to a glyph (format 4 and 12 subtables)."""
    data = path.read_bytes()
    tables = {}
    for index in range(struct.unpack(">H", data[4:6])[0]):
        tag, _, offset, _ = struct.unpack(">4sIII", data[12 + 16 * index: 28 + 16 * index])
        tables[tag] = offset
    base = tables[b"cmap"]
    best = None
    for index in range(struct.unpack(">H", data[base + 2: base + 4])[0]):
        platform, _, sub = struct.unpack(">HHI", data[base + 4 + 8 * index: base + 12 + 8 * index])
        fmt = struct.unpack(">H", data[base + sub: base + sub + 2])[0]
        rank = {12: 2, 4: 1}.get(fmt, 0)
        if platform in (0, 3) and rank and (best is None or rank > best[0]):
            best = (rank, base + sub, fmt)
    points = set()
    _, at, fmt = best
    if fmt == 4:
        segments = struct.unpack(">H", data[at + 6: at + 8])[0] // 2
        ends = struct.unpack(f">{segments}H", data[at + 14: at + 14 + 2 * segments])
        starts_at = at + 16 + 2 * segments
        starts = struct.unpack(f">{segments}H", data[starts_at: starts_at + 2 * segments])
        deltas = struct.unpack(f">{segments}h", data[starts_at + 2 * segments: starts_at + 4 * segments])
        ranges_at = starts_at + 4 * segments
        range_offsets = struct.unpack(f">{segments}H", data[ranges_at: ranges_at + 2 * segments])
        for s in range(segments):
            for c in range(starts[s], ends[s] + 1):
                if c == 0xFFFF:
                    continue
                if range_offsets[s] == 0:
                    glyph = (c + deltas[s]) & 0xFFFF
                else:
                    g_at = ranges_at + 2 * s + range_offsets[s] + 2 * (c - starts[s])
                    glyph = struct.unpack(">H", data[g_at: g_at + 2])[0]
                    glyph = (glyph + deltas[s]) & 0xFFFF if glyph else 0
                if glyph:
                    points.add(c)
    else:
        for group in range(struct.unpack(">I", data[at + 12: at + 16])[0]):
            start, end, glyph = struct.unpack(">III", data[at + 16 + 12 * group: at + 28 + 12 * group])
            points.update(c for c in range(start, end + 1) if glyph + (c - start))
    return points


def ui_coverage():
    return {point for start, end in UI_BLOCKS for point in range(start, end + 1)}


def chain(cascade, arabic, ui, latin="plex"):
    if latin == "system":
        return cascade["latin-system"][arabic]
    order = "arabic-first" if ui in cascade["arabic-first"] else "default"
    return cascade["chains"][arabic][order]


def own_arabic(cascade, ui):
    """The choice for Arabic our own words take in an interface language: naskh in one of cascade.naskh-first,
    whose script IBM Plex Sans Arabic does not join whole (Sindhi), else plex; people's words take the person's."""
    return "naskh" if ui in cascade.get("naskh-first", []) else "plex"


def faces_of(text, faces, coverage):
    """The face of every character of text: the first of faces that has it; a mark keeps its letter's face."""
    out = []
    for index, char in enumerate(text):
        point = ord(char)
        if index and unicodedata.category(char) in ("Mn", "Me") and out[-1] in coverage and point in coverage[out[-1]]:
            out.append(out[-1])
            continue
        out.append(next((face for face in faces if face == "system" or point in coverage[face]), "system"))
    return out


def problems(vectors, cascade, coverage):
    found = []
    for latin, part in (("plex", vectors), ("system", vectors["latin-system"])):
        found += part_problems(part, latin, cascade, coverage)
    found += own_problems(vectors["own"], cascade, coverage)
    return found


def own_problems(own, cascade, coverage):
    """Our own words: the choice of each interface language, and the faces of their cases."""
    found = [f"naskh-first: {code} is not an arabic-first interface" for code in cascade.get("naskh-first", [])
             if code not in cascade["arabic-first"]]
    for ui, choice in own["choices"].items():
        if own_arabic(cascade, ui) != choice:
            found.append(f"own/{ui}: tokens.json gives {own_arabic(cascade, ui)}, the vectors {choice}")
    cases = [dict(case, arabic=own_arabic(cascade, case["ui"])) for case in own["cases"]]
    found += part_problems({"chains": {}, "cases": cases}, "plex", cascade, coverage)
    return found


def part_problems(part, latin, cascade, coverage):
    found = []
    for name, spec in part["chains"].items():
        ui, arabic = name.split("/")
        if chain(cascade, arabic, ui, latin) != spec:
            found.append(f"chain {latin}/{name}: tokens.json gives {chain(cascade, arabic, ui, latin)}, the vectors {spec}")
    for case in part["cases"]:
        text = case["text"]
        faces = faces_of(text, chain(cascade, case["arabic"], case["ui"], latin), coverage)
        for piece, expected in case["expect"]:
            start = text.find(piece)
            if start < 0:
                found.append(f"{case['name']}: {piece!r} is not in the text")
                continue
            for offset, char in enumerate(piece):
                if char.isspace() or ord(char) in IGNORED:
                    continue
                got = faces[start + offset]
                if got != expected:
                    found.append(f"{case['name']}: {char!r} (U+{ord(char):04X}) in {piece!r} is drawn by {got}, the vector says {expected}")
                    break
    return found


def main():
    cascade = json.loads(TOKENS.read_text(encoding="utf-8"))["cascade"]
    vectors = json.loads(VECTORS.read_text(encoding="utf-8"))
    coverage = {face: cmap(path) for face, path in FACE_FILES.items()}
    coverage["ui"] = ui_coverage()
    found = problems(vectors, cascade, coverage)
    for line in found:
        print(line, file=sys.stderr)
    if found:
        return 1
    latin_system = vectors["latin-system"]
    print(f"script_runs.json: {len(vectors['cases'])} cases and {len(vectors['chains'])} chains hold for Plex Latin, "
          f"{len(latin_system['cases'])} cases and {len(latin_system['chains'])} chains for the system's, "
          f"{len(vectors['own']['cases'])} cases of our own words")
    return 0


if __name__ == "__main__":
    sys.exit(main())
