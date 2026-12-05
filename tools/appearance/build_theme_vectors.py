#!/usr/bin/env python3
"""The shared test vectors of themes (task 16, design/DESIGN.md "Appearance"): what derive.py makes of the
authored themes and of a person's own colours, which the tests of every client read.

    python3 -I tools/appearance/build_theme_vectors.py [--check] [FILE]   FILE: theme_vectors.json next to this script

A client's port passes when every colour it derives is within "tolerance" of the vector in each sRGB channel
(the colour math runs in floating point, and a cube root may round differently), every contrast ratio within
0.01, and its warnings carry the same code, seed, token and against, with a fix within the same tolerance. The tone
of a key ("tone_index") and the colours of a tile without a photo ("tile") match exactly. In "type" (the font settings)
a size factor matches exactly and a pixel size within 0.01. In "documents" what a client draws for a stored document
with the system light or dark (the theme, its base, the side and the person's colours of it) matches exactly. The
"swatches" of Your colours (derive.swatches: per seed, each hue's light and dark colour) match exactly.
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

# The identity tone of a key (derive.tone_index): the cases every client tested by hand before, the people and groups
# of the demo world (the keys of the store frames on iOS and Android), and names whose upper case is not one letter for
# one: the sharp s, the dotless and the dotted i, a ligature, a titlecase digraph, a Greek letter that becomes three
# code points, the micro sign, the long s, Cyrillic and Arabic (which has no case).
TONE_KEYS = [
    "", "A", "abc", "ABC", "group-chat-1", "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855",
    "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71",
    "2C8E5F1A9B3D7046E2A8C5F19D3B7E604A2F8C1D5E9B3A7046C2E8F1A5D9B3E7",
    "9D1B7E3F5A2C8046B9E1D7F3A5C2084E6B1D9F7A3C5E2048D6B9F1E7A3C5D208",
    "4E6A2C8F0B5D7193E4A6C8F2B0D5E7193A4C6E8F2D0B5A7193E6C4A8F2B0D5E7",
    "B5D3F1A7C9E2064B8D5F3A1C7E9B2064D8F5A3C1E7B9D2046F8A5C3E1B7D9F20",
    "%064x" % 0xD101, "%064x" % 0xD102,
    "ß", "Straße", "ẞ", "ı", "i", "İstanbul", "ŉ", "ﬁ", "ǅ", "ΐ",
    "µ", "ſ", "Амина", "أمينة",
]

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


def tiles(model):
    """A tile without a photo on either side of the Air palette (design/DESIGN.md "Colour"): the initials of a person or
    a group in their tone on sunken inside a line, your own in on-ink on ink. Each tone stands at its contrast rule."""
    tiles = []
    for scheme in derive.SCHEMES:
        palette = model.base[scheme]
        ground = palette["sunken"]
        tones = []
        for number in range(1, derive.TONES + 1):
            name = f"tone-{number}"
            ratio = derive.contrast(palette[name], ground)
            least = max(rule["min"] for rule in model.rules if rule["fg"] == name and "sunken" in rule["on"])
            if ratio < least:
                raise SystemExit(f"{name} on sunken ({scheme}) is {ratio:.2f}:1, under its rule of {least}")
            tones.append({"tone": number, "ink": palette[name], "ratio": round(ratio, 4), "min": least})
        own = {"ground": palette["ink"], "ink": palette["on-ink"],
               "ratio": round(derive.contrast(palette["on-ink"], palette["ink"]), 4)}
        tiles.append({"scheme": scheme, "ground": ground, "outline": palette["line"], "tones": tones, "own": own})
    return tiles


# Stage 4, the font settings: settings of the message and interface size (presets, numbers at the ends, between
# steps, on a tie), message text at both ends of every range on a phone (16 px) and the desktop (14.5 px) with the
# system scales of the platforms (iOS's largest accessibility size is about 3.12 times its body), roles of the
# interface, lines, Heavier, Android's seven old sizes and the desktop's dialog sizes.
TYPE_SETTINGS = ["xs", "s", "m", "l", "xl", 0.5, 0.8, 0.825, 0.83, 0.86, 0.8625, 0.9, 0.93, 1.0, 1.12, 1.33, 2.0, 2.5]
INTERFACE_SETTINGS = ["xs", "xl", 0.7, 0.85, 1.12, 1.5, 1.6]
MESSAGE_PX = [(16, 1.0, 1.0), (16, 0.8, 1.0), (16, 0.875, 1.0), (16, 1.25, 1.0), (16, 2.0, 1.0), (16, 1.0, 1.3),
              (16, 0.875, 1.5), (16, 2.0, 2.0), (16, 2.0, 3.12), (16, 0.8, 0.82), (14.5, 1.0, 1.0), (14.5, 2.0, 1.0),
              (14.5, 2.0, 2.0), (16, 1.0, 3.12), (12.5, 2.0, 3.12), (12.5, 1.0, 3.12)]
ROLE_PX = [(13, 1.0, 1.0), (13, 1.5, 1.0), (13, 1.5, 2.0), (17, 0.85, 1.0), (11, 1.25, 3.12), (17, 1.0, 3.12),
           (17, 0.85, 3.12), (16, 1.5, 2.81), (16, 1.0, 2.81)]
LINE_PX = [(22, 16, 16, "compact"), (22, 16, 16, "normal"), (22, 16, 16, "relaxed"), (22, 16, 48, "normal"),
           (22, 16, 48, "relaxed"), (21, 14.5, 14.5, "compact"), (21, 14.5, 29, "relaxed")]
# The rows of the chat list on the phones at M, at both spacings, at XL, at the smallest interface size and at the
# largest step: the largest interface size with a system scale that hits the cap of twice the default.
ROW_PX = [(1.0, 1.0, "normal"), (1.0, 1.0, "compact"), (1.0, 1.0, "relaxed"), (1.25, 1.0, "normal"),
          (0.85, 1.0, "normal"), (1.5, 3.12, "normal"), (1.5, 3.12, "relaxed")]
WEIGHTS = [300, 400, 500, 600, 700]
PIXEL_SIZES = [12, 13, 14, 15, 16, 17, 18, 20, 24, 32, 40]


def row_vectors(model, scale):
    """Each row of "rows" in tokens.json at the inputs of ROW_PX: its height and its lines from the tokens."""
    tokens = model.tokens
    out = []
    for name, row in tokens["type-scale"]["rows"].items():
        height = tokens["size"][row["height"]]
        lines = [tokens["font"]["role"][role]["phone"] for role in row["lines"]]
        out += [{"row": name, "height": height, "lines": lines, "factor": f, "system": system, "spacing": spacing,
                 "px": scale.row_px(height, lines, f, system, spacing)} for f, system, spacing in ROW_PX]
    return out


def type_vectors(model):
    scale = derive.TypeScale(model.tokens["type-scale"])
    return {
        "message_size": [{"setting": s, "factor": scale.size(s)} for s in TYPE_SETTINGS],
        "interface_size": [{"setting": s, "factor": scale.size(s, "interface")} for s in INTERFACE_SETTINGS],
        "message_px": [{"base": base, "factor": f, "system": system, "px": scale.message_px(base, f, system),
                        "accessibility_layout": scale.accessibility_layout(f, system)}
                       for base, f, system in MESSAGE_PX],
        "role_px": [{"default": d, "factor": f, "system": system, "px": scale.role_px(d, f, system)}
                    for d, f, system in ROLE_PX],
        "line_px": [{"default_line": line, "default_px": d, "px": px, "spacing": spacing,
                     "line": scale.line_px(line, d, px, spacing)} for line, d, px, spacing in LINE_PX],
        "row_px": row_vectors(model, scale),
        "heavier": [{"weight": w, "heavier": scale.heavier(w)} for w in WEIGHTS],
        "android_steps": [{"sp": int(sp), "factor": scale.from_android_step(sp)}
                          for sp in model.tokens["type-scale"]["android-steps"]],
        "desktop_pixel_size": [{"px": px, "base": 14.5, "factor": scale.from_pixel_size(px, 14.5)}
                               for px in PIXEL_SIZES],
    }


# Appearance documents a client reads (DESIGN.md "Themes on the clients"), each with the system dark or not.
DOCUMENTS = [
    ({}, False),
    ({}, True),
    ({"mode": "dark", "black": True}, False),
    ({"mode": "light", "black": True}, True),
    ({"mode": "system", "black": True}, True),
    ({"mode": "dusk", "theme": "sand"}, True),
    ({"mode": "dark", "theme": "sand"}, False),
    ({"theme": "emerald", "black": "yes"}, True),
    ({"theme": "dusk"}, False),
    ({"theme": "Rose"}, False),
    ({"theme": "contrast", "black": True}, True),
    ({"theme": "ink", "custom": {"base": "rose", "accent": "#2a6fdb"}}, False),
    ({"theme": "custom", "custom": {"base": "rose", "light": {"accent": "#2A6FDB"}, "dark": {"accent": "#e0a030"}}},
     True),
    ({"theme": "custom", "custom": {"base": "rose", "light": {"accent": "#2a6fdb"}, "dark": {"accent": "#e0a030"}}},
     False),
    ({"theme": "custom", "black": True,
      "custom": {"base": "sand", "light": {"ground": "#ffffff"}, "dark": {"bubble-other": "#2a2a2a", "ground": "#101010"}}},
     True),
    ({"theme": "custom", "custom": {"base": "ink", "accent": "#6a4c93", "bubble-own": "#e8def8"}}, False),
    ({"theme": "custom", "custom": {"base": "dusk", "accent": "#6a4c93", "bubble-own": None, "ground": "#12345",
                                    "bubble-other": "white", "glow": "#ffffff"}}, True),
    ({"theme": "custom"}, False),
]


def build():
    model = derive.Model.load()
    tone_index = [{"key": key, "upper": key.upper(), "index": derive.tone_index(key)} for key in TONE_KEYS]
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
        "tone_index": tone_index,
        "tile": tiles(model),
        "oklch": oklch,
        "gamut": gamut,
        "authored": authored,
        "custom": custom,
        "documents": [{"document": document, "system_dark": dark, **derive.resolve(model, document, dark)}
                      for document, dark in DOCUMENTS],
        "type": type_vectors(model),
        "swatches": swatch_vectors(model),
    }


def swatch_vectors(model):
    """The swatches of Your colours, each one checked: none warns over an authored theme on its side."""
    failures = model.swatch_failures()
    if failures:
        raise SystemExit(f"swatches warn: {failures[:4]}; derive.py tells why")
    return model.swatches()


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
