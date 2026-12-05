#!/usr/bin/env python3
"""The patterns of the chat wallpapers (task 16, stage 3, design/DESIGN.md "Chat backgrounds"): numbers, never
pictures. Every client draws them with its own path API from the tables build.py writes, and tests itself against
tools/appearance/patterns.json, which this script writes.

    python3 -I tools/appearance/patterns.py [--check]

Kinds:
  tile    a tile that repeats: {"tile": [w, h], "closed": bool, "lines": [[x0, y0, x1, y1, ...], ...],
          "dots": [[x, y, r], ...], "coverage": [strokes, dots]} in tile units (one unit is backgrounds.unit points, dp
          or px times the scale). coverage is the share of the tile its strokes and its dots cover at scale 1, the
          neighbouring tiles' strokes included and a crossing counted once (measured on a grid of COVERAGE_GRID
          points a side); at a scale s the strokes cover strokes / s (backgrounds.stroke stays the same width) and the
          dots the same share.
          The strokes and dots are drawn once at full opacity into the tile, clipped to it, then the tile is laid over
          the ground in the ink at its alpha, so where two strokes cross nothing grows darker.
  blobs   soft shapes over the whole view: [[x, y, rx, ry, role], ...] in fractions of the view's width (x, rx) and
          height (y, ry), each an ellipse fading from its colour at the ink's alpha in the middle to nothing at its
          edge; role is "own" (bubble-own) or "seen" (mark-seen), the two colours with a hue in every theme (Air's
          accent is its ink). Drawn once per view size.
  bands   soft layered waves over the whole view: [[y, amplitude, period, phase], ...]: the area under
          y + amplitude * sin(2 pi (x / period + phase)) (y and amplitude in fractions of the height, x and period of
          the width) filled in ink-3 at the soft share of the ink's alpha, each band on its own, so where they overlap
          they stack.

No pattern shows a person or a living being, and none is traced from a picture: the Islamic ones are constructed
(the khatam is the {8/2} star, two squares turned 45 degrees, inner radius R cos 45 / cos 22.5, on a square
lattice point to point, so the crosses appear between; the zellij is the octagon of the 4.8.8 tiling with a smaller
one inside; the honeycomb is the hexagonal tiling with a smaller hexagon in each cell). Only the standard library
is used.
"""

import json
import math
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "patterns.json"
TOKENS = HERE.parents[1] / "design" / "system" / "tokens.json"
# The whole set as JSON without spaces: a few kilobytes of numbers, and the budget the check holds.
BUDGET_BYTES = 4096
COVERAGE_GRID = 120


def rounded(values):
    return [round(v, 4) for v in values]


def polygon(cx, cy, radius, corners, rotation=0.0):
    out = []
    for i in range(corners):
        angle = math.radians(rotation + i * 360 / corners)
        out += [cx + radius * math.cos(angle), cy + radius * math.sin(angle)]
    return out


def star(cx, cy, outer, inner, points, rotation=0.0):
    out = []
    for i in range(points * 2):
        radius = outer if i % 2 == 0 else inner
        angle = math.radians(rotation + i * 180 / points)
        out += [cx + radius * math.cos(angle), cy + radius * math.sin(angle)]
    return out


def khatam():
    outer = 0.5
    inner = outer * math.cos(math.radians(45)) / math.cos(math.radians(22.5))
    return {"kind": "tile", "tile": [1, 1], "closed": True, "lines": [rounded(star(0.5, 0.5, outer, inner, 8))],
            "dots": []}


def honeycomb():
    """Flat-topped hexagons of radius 0.5 meeting edge to edge; the tile 1.5 by sqrt(3)/2 repeats them, the cells
    its edges cut finishing on the next tile. A smaller hexagon (0.55) stands in each cell."""
    r = 0.5
    h = math.sqrt(3) * r
    centres = [(0, 0), (1.5, 0), (0.75, h / 2), (0, h), (1.5, h)]
    lines = []
    for x, y in centres:
        lines.append(rounded(polygon(x, y, r, 6)))
        lines.append(rounded(polygon(x, y, r * 0.55, 6)))
    return {"kind": "tile", "tile": [1.5, round(h, 4)], "closed": True, "lines": lines, "dots": []}


def zellij():
    a = 1 / (2 + math.sqrt(2))
    octagon = [a, 0, 1 - a, 0, 1, a, 1, 1 - a, 1 - a, 1, a, 1, 0, 1 - a, 0, a]
    inner = []
    for i in range(0, len(octagon), 2):
        inner += [0.5 + (octagon[i] - 0.5) * 0.62, 0.5 + (octagon[i + 1] - 0.5) * 0.62]
    return {"kind": "tile", "tile": [1, 1], "closed": True, "lines": [rounded(octagon), rounded(inner)], "dots": []}


def dots():
    return {"kind": "tile", "tile": [1, 1], "closed": False, "lines": [],
            "dots": [[0.25, 0.25, 0.045], [0.75, 0.75, 0.045]]}


def lines():
    return {"kind": "tile", "tile": [1, 1], "closed": False,
            "lines": [[0, 1, 1, 0], [-0.5, 0.5, 0.5, -0.5], [0.5, 1.5, 1.5, 0.5]], "dots": []}


def arcs():
    """Quarter circles at two corners of each cell, turned in a tile of 2 by 2: a calm weave, nothing random."""
    def arc(cx, cy, r, start):
        points = []
        for i in range(11):
            angle = math.radians(start + i * 9)
            points += [cx + r * math.cos(angle), cy + r * math.sin(angle)]
        return points

    out = []
    for ox, oy, flip in ((0, 0, False), (1, 0, True), (0, 1, True), (1, 1, False)):
        corners = ((0, 0, 0), (1, 1, 180)) if not flip else ((1, 0, 90), (0, 1, 270))
        for cx, cy, start in corners:
            out.append(rounded(arc(ox + cx, oy + cy, 0.5, start)))
    return {"kind": "tile", "tile": [2, 2], "closed": False, "lines": out, "dots": []}


def brand():
    """The link mark of Khandaq (two ends and the line between them) six times on a tile, at fixed places and
    angles, so every client draws the same tile. A mark is never mirrored."""
    marks = [(0.12, 0.18, 0.0), (0.55, 0.1, 35.0), (0.3, 0.52, -20.0), (0.78, 0.46, 60.0), (0.1, 0.84, 15.0),
             (0.6, 0.82, -40.0)]
    out_lines, out_dots = [], []
    for x, y, angle in marks:
        dx, dy = math.cos(math.radians(angle)) * 0.07, math.sin(math.radians(angle)) * 0.07
        out_lines.append(rounded([x - dx * 0.55, y - dy * 0.55, x + dx * 0.55, y + dy * 0.55]))
        out_dots += [rounded([x - dx, y - dy, 0.022]), rounded([x + dx, y + dy, 0.022])]
    return {"kind": "tile", "tile": [1, 1], "closed": False, "lines": out_lines, "dots": out_dots}


def aurora():
    return {"kind": "blobs", "blobs": [[0.15, 0.2, 0.7, 0.45, "own"], [0.9, 0.55, 0.6, 0.5, "seen"],
                                       [0.3, 0.95, 0.8, 0.4, "own"]]}


def dunes():
    return {"kind": "bands", "bands": [[0.35, 0.035, 1.3, 0.0], [0.55, 0.04, 1.1, 0.4], [0.72, 0.03, 1.6, 0.9],
                                       [0.88, 0.045, 0.9, 0.2]]}


def _segments(geometry):
    out = []
    for line in geometry["lines"]:
        points = list(zip(line[0::2], line[1::2]))
        if geometry["closed"]:
            points.append(points[0])
        out += list(zip(points, points[1:]))
    return out


def _to_segment(p, a, b):
    dx, dy = b[0] - a[0], b[1] - a[1]
    t = max(0.0, min(1.0, ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / ((dx * dx + dy * dy) or 1.0)))
    return math.hypot(p[0] - a[0] - t * dx, p[1] - a[1] - t * dy)


def coverage(geometry, unit, stroke):
    """[strokes, dots]: the share of a tile covered at scale 1, sampled at the middle of each cell of a grid."""
    w, h = geometry["tile"]
    half = stroke / unit / 2
    shifts = [(ox, oy) for ox in (-w, 0, w) for oy in (-h, 0, h)]
    segments = [((a[0] + ox, a[1] + oy), (b[0] + ox, b[1] + oy)) for a, b in _segments(geometry) for ox, oy in shifts]
    dots = [(x + ox, y + oy, r) for x, y, r in geometry["dots"] for ox, oy in shifts]
    on_strokes = on_dots = 0
    n = COVERAGE_GRID
    for i in range(n):
        for j in range(n):
            p = ((i + 0.5) / n * w, (j + 0.5) / n * h)
            if any(math.hypot(p[0] - x, p[1] - y) <= r for x, y, r in dots):
                on_dots += 1
            elif any(_to_segment(p, a, b) <= half for a, b in segments):
                on_strokes += 1
    return [round(on_strokes / n / n, 4), round(on_dots / n / n, 4)]


MAKERS = {"khatam": khatam, "honeycomb": honeycomb, "zellij": zellij, "dots": dots, "lines": lines, "arcs": arcs,
          "aurora": aurora, "dunes": dunes, "brand": brand}


def patterns(order):
    """{id: geometry} in the order of tokens.json backgrounds.order."""
    missing = [name for name in order if name not in MAKERS] + [name for name in MAKERS if name not in order]
    if missing:
        raise SystemExit(f"patterns and backgrounds.order disagree: {missing}")
    return {name: MAKERS[name]() for name in order}


def main():
    tokens = json.loads(TOKENS.read_text(encoding="utf-8"))
    spec = tokens["backgrounds"]
    data = patterns(spec["order"])
    for geometry in data.values():
        if geometry["kind"] == "tile":
            geometry["coverage"] = coverage(geometry, spec["unit"], spec["stroke"])
    # Every pattern is named in the four languages of the app, as the themes are.
    unnamed = [name for name in spec["order"]
               if sorted(spec["names"].get(name, {})) != ["ar", "en", "ru", "zh"]]
    if unnamed or sorted(spec["names"]) != sorted(spec["order"]):
        print(f"patterns: names in en, ru, ar and zh missing for {unnamed or 'an unknown id'}", file=sys.stderr)
        return 1
    # A slider moves by the steps of the fit, so what it shows is what the fit can land on.
    steps, fit = spec["steps"], spec["fit"]
    if (steps["intensity"], steps["brightness"], steps["dim"]) != (
            fit["intensity-step"], fit["brightness-step"], fit["dim-step"]):
        print("patterns: backgrounds.steps differ from the steps of backgrounds.fit", file=sys.stderr)
        return 1
    compact = json.dumps(data, separators=(",", ":"))
    if len(compact) > BUDGET_BYTES:
        print(f"patterns: {len(compact)} bytes, over the budget of {BUDGET_BYTES}", file=sys.stderr)
        return 1
    text = json.dumps(data, indent=1) + "\n"
    if "--check" in sys.argv[1:]:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            print("patterns.json is out of date: run python3 -I tools/appearance/patterns.py", file=sys.stderr)
            return 1
        print(f"patterns.json: up to date, {len(data)} patterns in {len(compact)} bytes")
        return 0
    OUT.write_text(text, encoding="utf-8")
    print(f"wrote {OUT.name}: {len(data)} patterns in {len(compact)} bytes")
    return 0


if __name__ == "__main__":
    sys.exit(main())
