#!/usr/bin/env python3
"""The shared test vectors of themes (task 16, design/DESIGN.md "Appearance"): what derive.py makes of the
authored themes and of a person's own colours, which the tests of every client read.

    python3 -I tools/appearance/build_theme_vectors.py [--check] [FILE]   FILE: theme_vectors.json next to this script

A client's port passes when every colour it derives is within "tolerance" of the vector in each sRGB channel
(the colour math runs in floating point, and a cube root may round differently), every contrast ratio within
0.01, and its warnings carry the same code, seed, token and against, with a fix within the same tolerance.
"""

import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE))
import derive  # noqa: E402

VECTORS = HERE / "theme_vectors.json"

# WCAG 2.x pairs: black on white, the Air pairs at their rules, a translucent ground.
CONTRAST = [
    ("#000000", "#ffffff"), ("#0f1218", "#f3f4f6"), ("#5f6676", "#ffffff"), ("#ffffff", "#6b7686"),
    ("#4a6560", "#d9efea"), ("#10b98f", "#163836"), ("#777777", "#ffffff"), ("#ffffff", "#0a0c1042"),
]

# The automatic ink of a fill (derive.auto_ink) between black and white: the ends, the greys and tones on either
# side of the turn, where a guess by brightness and WCAG part ways.
AUTO_INK = ["#ffffff", "#000000", "#808080", "#777777", "#6b7686", "#017d65", "#2a9d4b", "#e0a030", "#c0392b",
            "#5a3fb4", "#1f4e79", "#f0ecfb", "#d4a373", "#3a86ff"]

# Colours through OKLCH and back: greys, the brand teal, out-of-gamut chroma.
OKLCH = ["#ffffff", "#000000", "#808080", "#017d65", "#d9efea", "#bf3329", "#5a3fb4"]
GAMUT = [(0.7, 0.4, 150.0), (0.5, 0.3, 30.0), (0.9, 0.2, 280.0)]

# A person's own colours: one case per warning, an automatic light ink, and quiet cases that pass.
CUSTOM = [
    ("air", "light", {"accent": "#2a6fdb"}),
    ("air", "dark", {"accent": "#e0a030"}),
    ("air", "light", {"accent": "#c0392b"}),
    ("air", "dark", {"accent": "#2a9d4b"}),
    ("sand", "dark", {"accent": "#7b5cd6"}),
    ("air", "light", {"bubble-own": "#1f4e79"}),
    ("air", "light", {"bubble-own": "#777777"}),
    ("air", "light", {"bubble-own": "#f0ecfb"}),
    ("air", "light", {"bubble-own": "#fefefe", "bubble-other": "#ffffff"}),
    ("air", "light", {"ground": "#ffffff"}),
    ("rose", "black", {"bubble-other": "#2a2a2a", "ground": "#101010"}),
    ("emerald", "light", {"accent": "#6a4c93", "bubble-own": "#e8def8"}),
]


def build():
    model = derive.Model.load()
    contrast = [{"fg": fg, "bg": bg, "ratio": round(derive.worst_contrast(fg, bg), 4)} for fg, bg in CONTRAST]
    auto_ink = [{"fill": fill, "dark": "#000000", "light": "#ffffff", "ink": derive.auto_ink(fill, "#000000", "#ffffff")}
                for fill in AUTO_INK]
    oklch = []
    for value in OKLCH:
        L, C, H = derive.to_oklch(value)
        oklch.append({"hex": value, "l": round(L, 5), "c": round(C, 5), "h": round(H, 3) if C > 1e-4 else None,
                      "back": derive.from_oklch(L, C, H)})
    gamut = [{"l": L, "c": C, "h": H, "hex": derive.from_oklch(L, C, H)} for L, C, H in GAMUT]
    authored = {}
    for theme_id in model.theme_ids():
        for variant in derive.VARIANTS:
            palette, notes, failures = model.theme_palette(theme_id, variant)
            apart = model.separation_failures(palette)
            if notes or failures or apart:
                raise SystemExit(f"{theme_id}-{variant} breaks its rules; derive.py tells which")
            authored[f"{theme_id}-{variant}"] = dict(sorted(palette.items()))
    custom = []
    for base, variant, colours in CUSTOM:
        palette, warnings = model.custom_palette(base, colours, variant)
        custom.append({"base": base, "variant": variant, "custom": colours,
                       "palette": dict(sorted(palette.items())), "warnings": warnings})
    return {
        "about": "Theme vectors (task 16): written by tools/appearance/build_theme_vectors.py from derive.py and "
                 "design/system/tokens.json. Do not edit by hand.",
        "tolerance": 1,
        "contrast": contrast,
        "auto_ink": auto_ink,
        "oklch": oklch,
        "gamut": gamut,
        "authored": authored,
        "custom": custom,
    }


def main():
    args = [a for a in sys.argv[1:] if a != "--check"]
    target = Path(args[0]) if args else VECTORS
    text = json.dumps(build(), ensure_ascii=False, indent=1) + "\n"
    if "--check" in sys.argv[1:]:
        if not target.exists() or target.read_text(encoding="utf-8") != text:
            print(f"{target.name} is out of date: run python3 -I tools/appearance/build_theme_vectors.py", file=sys.stderr)
            return 1
        print(f"{target.name}: up to date")
        return 0
    target.write_text(text, encoding="utf-8")
    print(f"wrote {target}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
