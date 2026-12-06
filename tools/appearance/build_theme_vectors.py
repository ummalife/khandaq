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
"swatches" of Your colours (derive.swatches: per seed, each hue's light and dark colour) match exactly. In
"backgrounds" (the chat wallpapers, stage 3): "documents" what a conversation draws for a stored document and a chat
key (exactly); "gradients" the two stops of every authored palette and "inks" the ink of a pattern with its alpha and
the samples it shows, each colour within "tolerance"; "fit" what the fit of one side draws, what it moved (exactly)
and its warnings; "fit_both" the same for what Apply writes, the light side and the night side fitted at once. In
both, "stored" is the entry as the document holds it and "background" what is drawn (and written) after the fit.
"carry" (exactly): from what the screen shows (after the fit, or Set back), what it carries and the entry each tile
then shows. "writes" what Apply writes into the document, for every chat or for one, and "resets" what Reset for this
chat leaves (exactly). "gradients_by_brightness" the stops of every authored palette at each brightness of GRADIENT_BRIGHTNESS
(within "tolerance"): at 0 the chroma stop is often the first or a round one, which a wrong chroma step still meets. The geometry of the patterns is tools/appearance/patterns.json, written by patterns.py.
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
        "backgrounds": background_vectors(model),
    }


KEY = "A1B2C3D4" * 8
# Stored wallpapers a client reads (DESIGN.md "Chat backgrounds"), each with the key of the chat drawn.
BACKGROUND_DOCUMENTS = [
    ({}, KEY),
    ({"background": {"kind": "pattern", "pattern": "khatam"}}, KEY),
    ({"background": {"kind": "pattern", "pattern": "khatam", "intensity": 2, "scale": 0.1, "brightness": "x"}}, KEY),
    ({"background": {"kind": "pattern", "pattern": "hexagram"}}, KEY),
    ({"background": {"kind": "gradient"}}, KEY),
    ({"background": {"kind": "gradient", "gradient": "radial", "brightness": -0.5}}, KEY),
    ({"background": {"kind": "solid"}}, KEY),
    ({"background": {"kind": "solid", "colour": "#2A6FDB", "brightness": 0.1}}, KEY),
    ({"background": {"kind": "photo", "photo": "0123456789abcdef"}}, KEY),
    ({"background": {"kind": "photo", "photo": "0123456789abcdef", "dim": 0.2, "blur": 30.4}}, KEY),
    ({"background": {"kind": "photo", "photo": "0123456789abcdef", "dim": {"dark": 0.9}}}, KEY),
    ({"background": {"kind": "photo", "photo": "../../etc/passwd"}}, KEY),
    ({"background": {"kind": "video"}}, KEY),
    ({"background": {"kind": "pattern", "pattern": "dots"},
      "chats": {KEY.lower(): {"kind": "pattern", "pattern": "zellij", "intensity": 0.8}}}, KEY),
    ({"background": {"kind": "pattern", "pattern": "dots"}, "chats": {KEY: {"kind": "none"}}}, KEY),
    ({"background": {"kind": "pattern", "pattern": "dots"}, "chats": {KEY: "zellij"}}, KEY),
    ({"background": {"kind": "pattern", "pattern": "dots"}, "chats": {"B" * 64: {"kind": "gradient"}}}, KEY),
    ({"background": {"kind": "pattern", "pattern": "aurora"}}, KEY),
    ({"chats": {KEY: {"kind": "solid", "colour": {"light": "#F4E9DC", "dark": "#1E2622"}, "brightness": -0.04}}}, KEY),
    ({"chats": {KEY: {"kind": "solid", "colour": {"light": "#f4e9dc", "dark": "black"}}}}, KEY),
    ({"chats": {KEY: {"kind": "solid", "colour": {"dark": "#1e2622"}}}}, KEY),
    ({"chats": {KEY: {"kind": "solid", "colour": {"light": 7}}}}, KEY),
]
# What Apply writes (DESIGN.md "Chat backgrounds"): (the document, the chat's key or None for every chat, the entry
# chosen as the screen shows it).
BACKGROUND_WRITES = [
    ({}, None, {"kind": "pattern", "pattern": "khatam", "intensity": 0.5, "scale": 1.0, "brightness": 0.0}),
    ({"background": {"kind": "pattern", "pattern": "khatam", "intensity": 0.5, "scale": 1.0, "brightness": 0.0,
                     "shimmer": True}, "mode": "dark"},
     None, {"kind": "gradient", "gradient": "radial", "brightness": 0.04}),
    ({"background": {"kind": "photo", "photo": "0123456789abcdef", "dim": 0.3, "samples": ["#000000", "#ffffff"]}},
     None, {"kind": "none"}),
    ({}, KEY.lower(), {"kind": "solid", "colour": {"light": "#f4e9dc", "dark": "#1e2622"}, "brightness": 0.0}),
    ({"chats": {KEY.lower(): {"kind": "pattern", "pattern": "dots", "later": 1}, "B" * 64: {"kind": "none"}}},
     KEY, {"kind": "pattern", "pattern": "zellij", "intensity": 0.3, "scale": 1.25, "brightness": 0.0}),
    ({"chats": {KEY.lower(): {"kind": "none", "first": 1}, KEY: {"kind": "none", "second": 2}}},
     KEY, {"kind": "gradient", "gradient": "linear", "brightness": 0.0}),
]
# Reset for this chat: (the document, the chat's key).
BACKGROUND_RESETS = [
    ({"chats": {KEY: {"kind": "pattern", "pattern": "dots"}, "B" * 64: {"kind": "none"}}}, KEY),
    ({"chats": {KEY.lower(): {"kind": "none"}, KEY: {"kind": "gradient"}}, "background": {"kind": "none"}}, KEY),
    ({"chats": {"B" * 64: {"kind": "none"}}}, KEY),
    ({}, KEY),
]
# What the fit keeps apart: (theme, side, the stored wallpaper, a photo's two samples).
BACKGROUND_FITS = [
    ("air", "light", {"kind": "pattern", "pattern": "khatam", "intensity": 1}, None),
    ("air", "dark", {"kind": "pattern", "pattern": "dunes", "intensity": 1}, None),
    ("contrast", "light", {"kind": "pattern", "pattern": "honeycomb", "intensity": 1, "brightness": 0.2}, None),
    ("air", "light", {"kind": "solid", "colour": "#ffffff"}, None),
    ("sand", "dark", {"kind": "solid", "colour": "#2c392e"}, None),
    ("air", "light", {"kind": "gradient", "brightness": -0.2}, None),
    ("air", "dark", {"kind": "photo", "photo": "0123456789abcdef", "dim": 0}, ["#1c222a", "#e0e0e0"]),
    ("air", "light", {"kind": "photo", "photo": "0123456789abcdef"}, ["#202020", "#ffffff"]),
    ("rose", "black", {"kind": "photo", "photo": "0123456789abcdef"}, ["#11161e", "#f4e0e8"]),
]


# Brightnesses at which every palette's gradient stops are written: the stop's chroma lands on each step of
# gradient-chroma-step somewhere among them.
GRADIENT_BRIGHTNESS = [-0.2, -0.1, -0.06, -0.04, -0.02, 0.02, 0.04, 0.1]
# What Apply writes: (theme, the night side in force, the stored wallpaper, a photo's two samples).
BACKGROUND_FIT_BOTH = [
    ("contrast", "dark", {"kind": "pattern", "pattern": "honeycomb", "intensity": 1, "brightness": 0.2}, None),
    ("air", "black", {"kind": "pattern", "pattern": "dunes", "intensity": 1, "brightness": 0.2}, None),
    ("air", "dark", {"kind": "pattern", "pattern": "khatam", "brightness": -0.1}, None),
    ("contrast", "black", {"kind": "pattern", "pattern": "dunes", "intensity": 0.5}, None),
    ("emerald", "dark", {"kind": "pattern", "pattern": "khatam"}, None),
    ("ink", "black", {"kind": "pattern", "pattern": "aurora", "intensity": 1, "brightness": 0.15}, None),
    ("sand", "dark", {"kind": "gradient", "gradient": "radial", "brightness": 0.2}, None),
    ("air", "dark", {"kind": "solid", "colour": "#ffffff"}, None),
    # A solid colour per side (part 2): each side's warning and fix from its own colour.
    ("air", "dark", {"kind": "solid", "colour": {"light": "#d9efea", "dark": "#163836"}}, None),
    ("air", "dark", {"kind": "solid", "colour": {"light": "#f4e9dc", "dark": "#1e2622"}}, None),
    ("air", "dark", {"kind": "photo", "photo": "0123456789abcdef", "dim": 0}, ["#1c222a", "#ffffff"]),
]


def background_vectors(model):
    """The chat wallpapers (DESIGN.md "Chat backgrounds"): the reading of a document, the gradients, the inks and
    samples of the patterns, and the fit that keeps the bubbles apart."""
    palettes = {f"{t}-{v}": model.theme_palette(t, v)[0] for t in model.theme_ids() for v in derive.VARIANTS}
    inks = []
    for key in ("air-light", "air-dark", "air-black", "sand-light", "contrast-dark"):
        for intensity in (0, 0.5, 1):
            for pattern in ("khatam", "aurora", "dunes"):
                background = derive.read_background(model, {"kind": "pattern", "pattern": pattern,
                                                             "intensity": intensity})
                side = key.split("-")[1]
                inks.append({"palette": key, "pattern": pattern, "intensity": intensity,
                             "ink": derive.with_alpha(palettes[key]["ink-3"], derive.pattern_alpha(model, intensity)),
                             "samples": derive.background_samples(model, palettes[key], background, side)})
    fits = []
    for theme, side, stored, samples in BACKGROUND_FITS:
        background = derive.read_background(model, stored)
        fits.append({"theme": theme, "side": side, "stored": stored, "photo_samples": samples,
                     **derive.fit_background(model, palettes[f"{theme}-{side}"], background, side, samples,
                                             dict(model.tokens["themes"][theme]["light" if side == "light" else
                                                                                  "dark"]))})
    both = []
    for theme, night, stored, samples in BACKGROUND_FIT_BOTH:
        sides = {"light": palettes[f"{theme}-light"], night: palettes[f"{theme}-{night}"]}
        seeds = {"light": dict(model.tokens["themes"][theme]["light"]), night: dict(model.tokens["themes"][theme]["dark"])}
        both.append({"theme": theme, "night": night, "stored": stored, "photo_samples": samples,
                     **derive.fit_both(model, sides, derive.read_background(model, stored), samples, seeds)})
    carry = []
    contrast = {"light": palettes["contrast-light"], "dark": palettes["contrast-dark"]}
    fitted = derive.fit_both(model, contrast, derive.read_background(
        model, {"kind": "pattern", "pattern": "honeycomb", "intensity": 1, "brightness": 0.2}))["background"]
    person = derive.read_background(model, {"kind": "pattern", "pattern": "honeycomb", "intensity": 1,
                                            "brightness": 0.2})
    starts = [
        ("the fit moved the brightness", {}, fitted),
        ("what the sliders show wins over what was carried", {"brightness": 0.1, "intensity": 0.7, "scale": 0.8},
         fitted),
        ("Set back", {}, person),
        ("a gradient before, nothing else", {}, {"kind": "gradient", "gradient": "radial", "brightness": -0.1}),
        ("none: what was carried stays", {"brightness": -0.06, "intensity": 0.3, "scale": 1.25}, {"kind": "none"}),
        ("nothing yet", {}, {"kind": "none"}),
        ("a solid colour: its brightness carries", {"intensity": 0.3},
         {"kind": "solid", "colour": {"light": "#f4e9dc", "dark": "#1e2622"}, "brightness": -0.04}),
    ]
    # The solid tile (a chat's screen only) with no colour of its own, and with the one the screen shows.
    taps = [("none", None, None, None), ("gradient", "linear", None, None), ("gradient", "radial", None, None),
            ("pattern", None, "khatam", None), ("pattern", None, "aurora", None), ("solid", None, None, None),
            ("solid", None, None, {"light": "#f4e9dc", "dark": "#1e2622"})]
    for name, before, shown in starts:
        carried = derive.carry_settings(before, shown)
        carry.append({"case": name, "carried_before": before, "shown": shown, "carried": carried,
                      "tiles": [derive.tile_entry(model, carried, kind, gradient, pattern, colour)
                                for kind, gradient, pattern, colour in taps]})
    return {
        "documents": [{"document": document, "chat": chat, "background": derive.resolve_background(model, document,
                                                                                                    chat)}
                      for document, chat in BACKGROUND_DOCUMENTS],
        "gradients": {key: derive.gradient_stops(model, palette) for key, palette in palettes.items()},
        "gradients_by_brightness": {key: {str(b): derive.gradient_stops(model, palette, b)
                                          for b in GRADIENT_BRIGHTNESS}
                                    for key, palette in palettes.items()},
        "inks": inks,
        "fit": fits,
        "fit_both": both,
        "carry": carry,
        "writes": [{"document": document, "chat": chat, "chosen": chosen,
                    "written": derive.write_background(document, chosen) if chat is None else
                    derive.write_chat_background(document, chat, chosen)}
                   for document, chat, chosen in BACKGROUND_WRITES],
        "resets": [{"document": document, "chat": chat, "written": derive.reset_chat_background(document, chat)}
                   for document, chat in BACKGROUND_RESETS],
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
