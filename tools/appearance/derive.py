#!/usr/bin/env python3
"""The appearance reference (task 16, design/DESIGN.md "Appearance"): a theme palette from a few seeds.

A palette is the Air palette of design/system/tokens.json (the colours plus the roles of derive.roles) with
a handful of seeds laid over it: a neutral tint for the greys, an accent, optionally the fills of the two
bubbles and the ground of a conversation, and on the dark side the black (AMOLED) modifier. Every other
colour follows, then the fitted colours move in lightness only until each contrast rule holds. Authored
themes (tokens.json "themes") run this at build time; a person's own colours run the same steps on the
device and get warnings with a fix instead of a failed build.

Task 56 (design/DESIGN.md "Colours of the whole app", tokens.json "app-colours") adds two seeds of a person's
own beyond the conversation: bars, the ground of the main menu and the headers, and screens, the ground of the
lists and the pages. Without them every palette is what it was.

    python3 -I tools/appearance/derive.py              prints every authored palette and its checks
    python3 -I tools/appearance/derive.py --json       the same palettes as JSON

Every client ports this file and checks itself against tools/appearance/theme_vectors.json, which
build_theme_vectors.py writes from it. Only the standard library is used.
"""

import functools
import json
import re
import math
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TOKENS = ROOT / "design" / "system" / "tokens.json"
SCHEMES = ("light", "dark")
VARIANTS = ("light", "dark", "black")

# ---- colour math ----------------------------------------------------------------------------------


@functools.lru_cache(maxsize=None)
def parse(value):
    digits = value.lstrip("#")
    alpha = int(digits[6:8], 16) if len(digits) == 8 else 255
    return int(digits[0:2], 16), int(digits[2:4], 16), int(digits[4:6], 16), alpha


def to_hex(r, g, b, a=255):
    out = "#" + "".join(f"{max(0, min(255, round(c))):02x}" for c in (r, g, b))
    return out + (f"{a:02x}" if a != 255 else "")


def _to_linear(c):
    c /= 255
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def _from_linear(c):
    c = 12.92 * c if c <= 0.0031308 else 1.055 * c ** (1 / 2.4) - 0.055
    return c * 255


@functools.lru_cache(maxsize=None)
def to_oklab(value):
    """Björn Ottosson's OKLab of an sRGB colour (D65); the alpha is ignored."""
    r, g, b, _ = parse(value)
    r, g, b = _to_linear(r), _to_linear(g), _to_linear(b)
    l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b
    m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b
    s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b
    l, m, s = (math.copysign(abs(v) ** (1 / 3), v) for v in (l, m, s))
    return (0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s)


def to_oklch(value):
    L, A, B = to_oklab(value)
    return L, math.hypot(A, B), math.degrees(math.atan2(B, A)) % 360


def _lch_to_linear(L, C, H):
    A, B = C * math.cos(math.radians(H)), C * math.sin(math.radians(H))
    l = (L + 0.3963377774 * A + 0.2158037573 * B) ** 3
    m = (L - 0.1055613458 * A - 0.0638541728 * B) ** 3
    s = (L - 0.0894841775 * A - 1.2914855480 * B) ** 3
    return (4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)


def _in_gamut(rgb):
    return all(-1e-6 <= c <= 1 + 1e-6 for c in rgb)


@functools.lru_cache(maxsize=1 << 18)
def from_oklch(L, C, H):
    """OKLCH to #rrggbb. Out of the sRGB gamut the chroma halves its way in (24 steps): hue and
    lightness are kept, which is what a person chose."""
    L = max(0.0, min(1.0, L))
    hi = max(0.0, C)
    rgb = _lch_to_linear(L, hi, H)
    if not _in_gamut(rgb):
        lo = 0.0
        for _ in range(24):
            mid = (lo + hi) / 2
            if _in_gamut(_lch_to_linear(L, mid, H)):
                lo = mid
            else:
                hi = mid
        rgb = _lch_to_linear(L, lo, H)
    return to_hex(*(_from_linear(max(0.0, min(1.0, c))) for c in rgb))


@functools.lru_cache(maxsize=None)
def luminance(value):
    """WCAG 2.x relative luminance, with the 0.03928 threshold build.py has always used."""
    r, g, b, _ = parse(value)

    def channel(c):
        c /= 255
        return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4

    return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)


def contrast(fg, bg):
    a, b = luminance(fg), luminance(bg)
    return (max(a, b) + 0.05) / (min(a, b) + 0.05)


def composite(top, bottom):
    r1, g1, b1, a1 = parse(top)
    r2, g2, b2, _ = parse(bottom)
    t = a1 / 255
    return to_hex(r1 * t + r2 * (1 - t), g1 * t + g2 * (1 - t), b1 * t + b2 * (1 - t))


def worst_contrast(fg, bg):
    """A translucent ground is judged over black and over white; a translucent ink over its ground."""
    grounds = [bg] if parse(bg)[3] == 255 else [composite(bg, "#000000"), composite(bg, "#ffffff")]
    return min(contrast(fg if parse(fg)[3] == 255 else composite(fg, g), g) for g in grounds)


def distance(a, b):
    """How far two colours stand apart for the eye: the OKLab distance, whatever the text on them."""
    la, aa, ba = to_oklab(a)
    lb, ab, bb = to_oklab(b)
    return math.sqrt((la - lb) ** 2 + (aa - ab) ** 2 + (ba - bb) ** 2)


def hue_distance(a, b):
    """How far two colours stand apart in colour alone (the a, b plane of OKLab, lightness left out): a
    dark green and a light green are both green, whatever their contrast."""
    _, aa, ba = to_oklab(a)
    _, ab, bb = to_oklab(b)
    return math.hypot(aa - ab, ba - bb)


MEASURES = {"oklab": distance, "colour": hue_distance}


def shift(value, dl=0.0, c_scale=1.0, c_add=0.0, hue=None):
    L, C, H = to_oklch(value)
    return from_oklch(L + dl, max(0.0, C * c_scale + c_add), H if hue is None else hue)


def with_lightness(value, L):
    _, C, H = to_oklch(value)
    return from_oklch(L, C, H)


def clamp(value, low, high):
    return max(low, min(value, high))


# ---- fitting ----------------------------------------------------------------------------------------


def fit(fg, demands, step):
    """Moves fg in lightness only, the least, until it stands at its ratio on every ground.

    demands: [(ground, min)]. Grounds lighter on average than a luminance of 0.18 push fg darker, darker
    ones lighter. Returns (colour, ok); a demand that cannot be met returns the extreme reached, ok False.
    """
    if all(worst_contrast(fg, g) >= m for g, m in demands):
        return fg, True
    darker = sum(luminance(g) for g, _ in demands) / len(demands) > 0.18
    L, C, H = to_oklch(fg)
    while 0.0 <= L <= 1.0:
        L += -step if darker else step
        candidate = from_oklch(L, C, H)
        if all(worst_contrast(candidate, g) >= m for g, m in demands):
            return candidate, True
    return from_oklch(clamp(L, 0.0, 1.0), C, H), False


def nearest_lightness(value, ok, step, steps):
    """The colour of the same hue and chroma whose lightness is nearest and passes ok: darker first at
    each distance. None when no lightness passes."""
    if ok(value):
        return value
    L, C, H = to_oklch(value)
    for k in range(1, steps + 1):
        for candidate_l in (L - k * step, L + k * step):
            if 0.0 <= candidate_l <= 1.0:
                candidate = from_oklch(candidate_l, C, H)
                if ok(candidate):
                    return candidate
    return None


def auto_ink(fill, dark_ink, light_ink):
    """The ink of the theme that stands further from the fill: automatic text colour."""
    return max((dark_ink, light_ink), key=lambda ink: contrast(ink, fill))


# ---- identity tones -----------------------------------------------------------------------------------

TONES = 6


def tone_index(key):
    """The identity tone of a key (a public key, a chat id, or the name of a member who has no key), 0 to 5: FNV-1a,
    32 bit, over the key in upper case as UTF-8, modulo the six tones. The upper case is the full Unicode mapping,
    so one letter may become two ("ß" is "SS"); Swift, Java with Locale.ROOT and Qt map the same way."""
    value = 0x811C9DC5
    for byte in key.upper().encode("utf-8"):
        value = ((value ^ byte) * 0x01000193) & 0xFFFFFFFF
    return value % TONES


# ---- type: the font settings of stage 4 -------------------------------------------------------------


class TypeScale:
    """The person's text settings (tokens.json "type-scale", DESIGN.md "Font settings"). A size is a factor: a preset
    by its name, or a number from the fine slider, kept in its range and taken to the nearest of the presets and the
    steps of the slider; at an equal distance a preset wins, otherwise the larger. XS and S (87.5 and 93.75 %) are
    not on the 5 % steps, so a number near them becomes them."""

    def __init__(self, spec):
        self.spec = spec
        self.presets = spec["presets"]

    def _choices(self, kind):
        # The desktop's interface size: the steps of the interface between its own ends (desktop-min, desktop-max).
        desktop = kind == "desktop-interface"
        span = self.spec["interface"] if desktop else self.spec[kind]
        low = span["desktop-min" if desktop else "min"]
        high, step = span["desktop-max" if desktop else "max"], span["step"]
        steps = [round(low + i * step, 4) for i in range(int(round((high - low) / step)) + 1)]
        presets = [v for v in self.presets.values() if low <= v <= high]
        return low, high, presets, steps

    def size(self, setting, kind="message"):
        """The factor of a setting of the message (or interface, or desktop-interface) size: a preset name, or a
        number."""
        if isinstance(setting, str):
            return self.presets[setting]
        low, high, presets, steps = self._choices(kind)
        value = min(max(float(setting), low), high)
        best = None
        for candidate in sorted(set(presets + steps)):
            gap = round(abs(candidate - value), 9)
            rank = (gap, 0 if candidate in presets else 1, -candidate)
            if best is None or rank < best[0]:
                best = (rank, candidate)
        return best[1]

    def message_px(self, base_px, factor, system_scale):
        """The size of a use of the message size: its role at M times the size times the system's text scale, never
        above the clamp ("message-max-px"), unless the system's scale alone draws the role larger: then never above
        that, so the message size never makes a role smaller than the system's text size does (iOS's largest
        accessibility sizes, 05.12.2026)."""
        ceiling = max(self.spec["message-max-px"], base_px * system_scale)
        return round(min(base_px * factor * system_scale, ceiling), 4)

    def accessibility_layout(self, factor, system_scale):
        """Whether the accessibility layout of a conversation (#102) takes over."""
        return factor * system_scale >= self.spec["accessibility-layout-from"] - 1e-9

    def role_px(self, default_px, factor, system_scale):
        """A role of the interface: its default times the size times the system scale, at most interface-max-factor of
        its default, unless the system's scale alone draws it larger: then never above that. The interface size never
        makes a role smaller than the system's text size does (the largest accessibility sizes of iOS, 05.12.2026)."""
        ceiling = max(default_px * self.spec["interface-max-factor"], default_px * system_scale)
        return round(min(default_px * factor * system_scale, ceiling), 4)

    def line_px(self, default_line, default_px, px, spacing):
        """The line of a role drawn at px: its default line grown with its size, and with the line spacing in the
        proportion of the chosen ratio to Normal (other roles in proportion). A minimum: a taller face grows it."""
        ratios = self.spec["line-spacing"]
        return round(default_line * (px / default_px) * (ratios[spacing] / ratios["normal"]), 4)

    def row_px(self, height, lines, factor, system_scale, spacing="normal"):
        """A row of the chat list ("rows"): its height grows by what its lines, each (default px, default line), grew
        over their default lines at the interface size, the system scale and the line spacing; never below its
        height, so a row never clips its lines."""
        grown = sum(self.line_px(line, px, self.role_px(px, factor, system_scale), spacing) for px, line in lines)
        return round(max(height, height + grown - sum(line for _, line in lines)), 4)

    def heavier(self, weight):
        """The weight of a role with Heavier on; a weight not in the table stays."""
        return self.spec["heavier"].get(str(weight), weight)

    def from_android_step(self, sp):
        """The message size of one of Android's seven old sizes (global_font_size, in sp)."""
        target = self.spec["android-steps"][str(sp)]
        return self.size(target)

    def from_pixel_size(self, px, base_px):
        """The message size nearest to a font of px pixels chosen in the desktop's dialog (base_px at M)."""
        return self.size(px / base_px)


# ---- the model --------------------------------------------------------------------------------------


class Model:
    """The Air palette and the derivation constants of tokens.json."""

    def __init__(self, tokens):
        self.tokens = tokens
        self.derive = tokens["derive"]
        self.step = self.derive["step"]
        self.rules = tokens["contrast"] + self.derive["contrast"]
        self.separation = tokens["separation"]
        # Task 56: the colours of the whole app; a tokens.json without them draws no seed of theirs.
        self.app = tokens.get("app-colours")
        self.base = {}
        for scheme in SCHEMES:
            palette = {name: spec[scheme] for name, spec in tokens["color"].items()}
            palette.update({name: spec[scheme] for name, spec in self.derive["roles"].items()})
            self.base[scheme] = palette

    @classmethod
    def load(cls, path=TOKENS):
        return cls(json.loads(Path(path).read_text(encoding="utf-8")))

    # -- derivation --

    def derive_palette(self, seeds, variant):
        """The palette of one side: variant is light, dark or black; seeds as a theme side in tokens.json
        (neutral, accent, bubble-own, bubble-other, ground), and a person's bars and screens (task 56).
        Returns (palette, notes, failures)."""
        scheme = "light" if variant == "light" else "dark"
        black = variant == "black"
        d = self.derive
        p = dict(self.base[scheme])
        notes = []
        tint = seeds.get("neutral")
        if tint:
            for name, weight in d["neutral-weight"].items():
                p[name] = shift(self.base[scheme][name], c_scale=0.0, c_add=tint["chroma"] * weight, hue=tint["hue"])
        unblack = dict(p)
        if black:
            for name, L in d["black-lightness"].items():
                p[name] = with_lightness(p[name], L)
        # Task 56: the grounds of the screens follow a person's seed, stronger than black; the ground of a
        # conversation stays the theme's (or its own seed).
        theme_bg = p["bg"]
        screens = seeds.get("screens") if self.app else None
        if screens:
            self.lay_screens(p, unblack, screens)
        accent = seeds.get("accent")
        dark = scheme == "dark"
        if accent:
            _, C, H = to_oklch(accent)
            if not seeds.get("bubble-own"):
                own = d["own-bubble"][variant]
                factor, low, high = own["chroma"]
                p["bubble-own"] = from_oklch(own["lightness"], clamp(C * factor, low, high), H)
            seen = d["seen-mark"]
            p["mark-seen"] = from_oklch(seen["lightness"][scheme], clamp(C, *seen["chroma"]), H)
            p["accent"] = accent
        for side in ("own", "other"):
            if seeds.get(f"bubble-{side}"):
                p[f"bubble-{side}"] = seeds[f"bubble-{side}"]
        p["chat-ground"] = seeds.get("ground") or theme_bg

        changed = bool(accent or tint or black)
        # Plates and selected fills are steps of their bubble: a plate towards the ground, selected away.
        for side in ("own", "other"):
            if not (changed or seeds.get(f"bubble-{side}")):
                continue
            fill = p[f"bubble-{side}"]
            fl = to_oklch(fill)[0]
            plate_dl = d["plate"]["on-dark"] if fl < 0.5 else d["plate"]["on-light"]
            selected_dl = d["selected-fill"]["on-dark"] if fl < 0.5 else d["selected-fill"]["on-light"]
            if side == "other" and not seeds.get("bubble-other"):
                plate_dl = to_oklch(p["bubble-other-plate"])[0] - fl
                selected_dl = to_oklch(p["bubble-other-selected"])[0] - fl
            p[f"bubble-{side}-plate"] = shift(fill, dl=plate_dl, c_scale=d["plate"]["chroma"])
            p[f"bubble-{side}-selected"] = shift(fill, dl=selected_dl, c_scale=d["selected-fill"]["chroma"])

        # The inks of a bubble: the theme's dark or light ink, whichever reads (automatic text), at the ink
        # rule; meta as faint as its rule allows, in the hue of its bubble; links in the accent, underlined,
        # at the ink rule, since a link is message text. Air keeps the values of tokens.json.
        for side in ("own", "other"):
            if not (changed or seeds.get(f"bubble-{side}")):
                continue
            fills = self.bubble_fills(p, side)
            dark_ink, light_ink = (p["on-ink"], p["ink"]) if dark else (p["ink"], p["on-ink"])
            ink, ok = fit(auto_ink(fills[0], dark_ink, light_ink), [(f, d["bubble-ink"]) for f in fills], self.step)
            if not ok:
                notes.append(f"bubble-{side}: no ink reaches {d['bubble-ink']}:1")
            p[f"bubble-{side}-ink"] = ink
            meta = d["bubble-meta"]
            fl, fc, fh = to_oklch(fills[0])
            factor, low, high = meta["chroma"]
            p[f"bubble-{side}-meta"], _ = fit(from_oklch(fl, clamp(fc * factor, low, high), fh),
                                              [(f, meta["target"]) for f in fills], self.step)
            if accent:
                link, _ = fit(accent, [(f, d["bubble-link"]) for f in fills], self.step)
                p[f"bubble-{side}-link"] = link
            else:
                p[f"bubble-{side}-link"] = ink

        # Without an accent seed the accent is Air's own (a colour of tokens.json since the redesign v2, 16.12.2026),
        # fitted by its rules like any other; before, it was the ink.
        self.apply_rules(p, self.app["screens"]["fitted"] if screens else ())
        if accent:
            p["switch-on"] = self.switch_track(p, accent, notes)
        # Task 56: the roles of the menu and the headers exist only on a person's bars, from the colours in force.
        bars = seeds.get("bars") if self.app else None
        if bars:
            self.lay_bars(p, bars, dark)
        return p, notes, self.rule_failures(p, variant)

    # -- the colours of the whole app (task 56) --

    def lay_screens(self, p, unblack, seed):
        """The grounds of the lists and the pages on a person's seed: surface is the seed; each ground of
        app-colours.screens.steps stands from it by the lightness the theme has between that ground and surface on
        this side before black (the seed is stronger than black), in the seed's hue and chroma; each of kept the
        same way in its own hue and chroma. The fit of the colours drawn on them comes after (apply_rules)."""
        spec = self.app["screens"]
        surface_l = to_oklch(unblack["surface"])[0]
        L, C, H = to_oklch(seed)
        p["surface"] = seed.lower()
        for name in spec["steps"]:
            p[name] = from_oklch(clamp(L + to_oklch(unblack[name])[0] - surface_l, 0.0, 1.0), C, H)
        for name in spec["kept"]:
            kept_l, kept_c, kept_h = to_oklch(unblack[name])
            p[name] = from_oklch(clamp(L + kept_l - surface_l, 0.0, 1.0), kept_c, kept_h)

    def lay_bars(self, p, seed, dark):
        """The roles of the main menu and the headers on a person's seed: bar is the seed; bar-selected, the plate of
        the chosen tab, starts as a step of it (that of a light bar when its lightness is 0.5 or more) and moves on to
        its rule from the bar, which any bar allows; bar-line is a step of it; bar-ink the theme's dark or light ink,
        whichever stands further from bar; every role of app-colours.bars.from starts from the theme's colour of its
        source. Each is fitted to its rules, in the order of from, so that a rule against another role finds it laid:
        bar-on-selected, what stands on the plate, on the plate alone."""
        spec = self.app["bars"]
        light = to_oklch(seed)[0] >= 0.5
        p["bar"] = seed.lower()
        steps = {name: shift(p["bar"], dl=step["on-light"] if light else step["on-dark"], c_scale=step["chroma"])
                 for name, step in (("bar-selected", spec["selected"]), ("bar-line", spec["line"]))}
        p["bar-line"] = steps["bar-line"]

        def demands(name):
            return [(p[g], r["min"]) for r in spec["contrast"] if r["fg"] == name for g in r["on"]]

        p["bar-selected"], _ = fit(steps["bar-selected"], demands("bar-selected"), self.step)
        dark_ink, light_ink = (p["on-ink"], p["ink"]) if dark else (p["ink"], p["on-ink"])
        p["bar-ink"], _ = fit(auto_ink(p["bar"], dark_ink, light_ink), demands("bar-ink"), self.step)
        for name, source in spec["from"].items():
            p[name], _ = fit(p[source], demands(name), self.step)

    @staticmethod
    def bubble_fills(p, side):
        fills = [p[f"bubble-{side}"], p[f"bubble-{side}-plate"], p[f"bubble-{side}-selected"]]
        if side == "other":
            fills += [p["selected"], p["private-soft"]]
        return fills

    def switch_track(self, p, accent, notes):
        """The track of a switch that is on: the accent at the lightness nearest its own that stands on
        the grounds at 3:1 and under the white knob at 4.5:1."""
        spec = self.derive["switch"]
        grounds = [p[g] for g in spec["grounds"]]
        knob = p[spec["knob"]]

        def ok(colour):
            return (all(worst_contrast(colour, g) >= spec["min"] for g in grounds)
                    and worst_contrast(knob, colour) >= spec["knob-min"])

        found = nearest_lightness(accent, ok, self.step, self.derive["fix"]["lightness-steps"])
        if found is None:
            notes.append("switch-on: no lightness of the accent holds the track and the knob")
            return p["switch-on"]
        return found

    def apply_rules(self, p, more=()):
        """Fits every colour of derive.fitted (and of more) to all its rules at once, a few rounds, since one
        ground can be another rule's ink."""
        for _ in range(self.derive["rounds"]):
            for name in list(self.derive["fitted"]) + list(more):
                demands = [(p[g], r["min"]) for r in self.rules if r["fg"] == name for g in r["on"]]
                if demands:
                    p[name], _ = fit(p[name], demands, self.step)

    def rule_failures(self, p, variant):
        failures = []
        rules = self.rules + (self.app["bars"]["contrast"] if "bar" in p else [])
        for r in rules:
            for g in r["on"]:
                ratio = worst_contrast(p[r["fg"]], p[g])
                if ratio < r["min"] - 1e-9:
                    failures.append((r["fg"], g, ratio, r["min"]))
        return failures

    @staticmethod
    def describe_failure(p, failure):
        fg, ground, ratio, minimum = failure
        return f"{fg} {p[fg]} on {ground} {p[ground]} is {ratio:.2f}, needs {minimum}"

    def separation_failures(self, p):
        """[(rule warning code, fill, from, distance, min)] of every separation rule that does not hold."""
        out = []
        for rule in self.separation:
            measure = MEASURES[rule.get("measure", "oklab")]
            for other in rule["from"]:
                gap = measure(p[rule["fill"]], p[other])
                if gap < rule["min"] - 1e-9:
                    out.append((rule["warning"], rule["fill"], other, gap, rule["min"]))
        return out

    # -- themes --

    def theme_palette(self, theme_id, variant):
        theme = self.tokens["themes"][theme_id]
        seeds = theme["light" if variant == "light" else "dark"]
        return self.derive_palette(seeds, variant)

    def theme_ids(self):
        return [key for key in self.tokens["themes"] if not key.startswith("$")]

    # -- a person's own colours --

    CUSTOM = ("accent", "bubble-own", "bubble-other", "ground")
    # Task 56: the seeds of the whole app, and every seed a person's colours may hold.
    APP = ("bars", "screens")
    SEEDS = CUSTOM + APP

    def custom_palette(self, base_theme, custom, variant):
        """A person's colours over an authored theme: the theme's seeds with theirs laid on top.

        custom: {accent, bubble-own, bubble-other, ground, bars, screens}, each a #rrggbb or absent. Returns
        (palette, warnings). A warning is {code, seed, token, against, value, min, fix}: seed is the person's colour
        that causes it, fix the nearest colour that clears every warning of that seed (in lightness for a
        fill, in hue for the accent), or None when there is none. One warning per seed and code, in the
        order unreadable, hard-to-read, blends, sides, meaning, accent-meaning, marks; the warnings of bars and
        screens (app_warnings) come last and say whether they hold Apply.
        """
        seeds = dict(self.tokens["themes"][base_theme]["light" if variant == "light" else "dark"])
        seeds.update({k: v for k, v in custom.items() if v})
        palette, _, failures = self.derive_palette(seeds, variant)
        everything = failures
        app = self.app is not None and any(seeds.get(seed) for seed in self.APP)
        if app:
            # What bars and screens break is theirs (app_found); the seeds of the conversation answer for the rest.
            known = self.failure_pairs(seeds, variant)
            failures = [f for f in failures if (f[0], f[1]) in known]
        found = []
        for role in ("bubble-own", "bubble-other"):
            if custom.get(role):
                best = self.best_ink(palette, role)
                if best < self.derive["bubble-ink"]:
                    found.append(("unreadable" if best < 4.5 else "hard-to-read", role, role, None, best, self.derive["bubble-ink"]))
        for code, fill, other, gap, minimum in self.separation_failures(palette):
            seed = self.seed_of(custom, fill, other)
            if seed:
                found.append((code, seed, fill, other, gap, minimum))
        for fg, ground, ratio, minimum in failures:
            seed = self.seed_of(custom, fg, ground)
            if seed and not any(f[1] == seed for f in found):
                found.append(("marks", seed, fg, ground, ratio, minimum))
        warnings, seen, fixes = [], set(), {}
        for code, seed, token, against, value, minimum in found:
            if (seed, code) in seen:
                continue
            seen.add((seed, code))
            if seed not in fixes:
                fixes[seed] = self.fix(seeds, variant, seed)
            warnings.append({"code": code, "seed": seed, "token": token, "against": against,
                             "value": round(value, 3), "min": minimum, "fix": fixes[seed]})
        if app:
            warnings += self.app_warnings(seeds, variant, palette, everything)
        return palette, warnings

    def best_ink(self, palette, role):
        fill = palette[role]
        return max(contrast(palette["ink"], fill), contrast(palette["on-ink"], fill))

    def seed_of(self, custom, token, other):
        """Which of a person's colours a failing pair comes from: a fill and what is made of it, the
        accent and what is made of it, the ground. A bubble the person set wins over the ground."""
        made_of = {
            "bubble-own": lambda t: t.startswith("bubble-own") and t != "bubble-own-link",
            "bubble-other": lambda t: t.startswith("bubble-other") and t != "bubble-other-link",
            "accent": lambda t: t in ("accent", "mark-seen", "switch-on", "bubble-own-link", "bubble-other-link"),
            "ground": lambda t: t == "chat-ground",
        }
        for seed in ("bubble-own", "bubble-other", "accent", "ground"):
            if custom.get(seed) and (made_of[seed](token) or (other is not None and made_of[seed](other))):
                return seed
        return None

    def clean(self, seeds, variant, seed, colour):
        """Whether a colour for this seed leaves no warning that the seed causes."""
        trial = dict(seeds)
        trial[seed] = colour
        palette, _, failures = self.derive_palette(trial, variant)
        if self.app is not None and any(trial.get(app_seed) for app_seed in self.APP):
            known = self.failure_pairs(trial, variant)
            failures = [f for f in failures if (f[0], f[1]) in known]
        mine = {seed: colour}
        if seed.startswith("bubble-") and self.best_ink(palette, seed) < self.derive["bubble-ink"]:
            return False
        if any(self.seed_of(mine, fill, other) for _, fill, other, _, _ in self.separation_failures(palette)):
            return False
        return not any(self.seed_of(mine, fg, ground) for fg, ground, _, _ in failures)

    def fix(self, seeds, variant, seed):
        colour = seeds[seed]
        if seed == "accent":
            L, C, H = to_oklch(colour)
            for k in range(1, self.derive["fix"]["hue-steps"] + 1):
                for hue in ((H + k) % 360, (H - k) % 360):
                    candidate = from_oklch(L, C, hue)
                    if self.clean(seeds, variant, seed, candidate):
                        return candidate
            return None
        return nearest_lightness(colour, lambda c: self.clean(seeds, variant, seed, c), self.step,
                                 self.derive["fix"]["lightness-steps"])

    # -- the warnings of bars and screens (task 56) --

    def failure_pairs(self, seeds, variant):
        """The (colour, ground) pairs that break their rule without a person's bars and screens: what the seeds of
        the conversation and the theme break on their own. Kept per seeds and side, since a fix asks often."""
        plain = {k: v for k, v in seeds.items() if k not in self.APP}
        key = (json.dumps(plain, sort_keys=True), variant)
        cache = self.__dict__.setdefault("_failure_pairs", {})
        if key not in cache:
            cache[key] = {(fg, g) for fg, g, _, _ in self.derive_palette(plain, variant)[2]}
        return cache[key]

    @staticmethod
    def app_code(ratio, minimum):
        """The warning of a rule broken by bars or screens: text under 4.5:1 cannot be read, text under its 7:1
        is hard to read, a mark under its 3:1 is hard to see."""
        if minimum >= 4.5:
            return "unreadable" if ratio < 4.5 else "hard-to-read"
        return "marks"

    def app_found(self, seeds, variant, palette, failures):
        """[(code, seed, token, against, value, min)] of what a person's bars and screens break: every rule that
        holds without them and fails with them (a rule of a bar is the bars' own), and the separation of the screens
        from the grounds of the meanings. In the order of APP, then unreadable, hard-to-read, meaning, marks."""
        known = self.failure_pairs(seeds, variant)
        found = []
        for fg, ground, ratio, minimum in failures:
            seed = "bars" if fg.startswith("bar-") else "screens"
            if (fg, ground) not in known and seeds.get(seed):
                found.append((self.app_code(ratio, minimum), seed, fg, ground, ratio, minimum))
        if seeds.get("screens"):
            for rule in self.app["screens"]["separation"]:
                measure = MEASURES[rule.get("measure", "oklab")]
                for other in rule["from"]:
                    gap = measure(palette[rule["fill"]], palette[other])
                    if gap < rule["min"] - 1e-9:
                        found.append((rule["warning"], "screens", rule["fill"], other, gap, rule["min"]))
        order = ("unreadable", "hard-to-read", "meaning", "marks")
        return sorted(found, key=lambda f: (self.APP.index(f[1]), order.index(f[0])))

    def app_warnings(self, seeds, variant, palette, failures):
        """The warnings of bars and screens, one per seed and code, as custom_palette gives them, each with
        "blocks": whether it holds Apply (app-colours.blocking: a text or a mark that cannot be seen)."""
        warnings, seen, fixes = [], set(), {}
        for code, seed, token, against, value, minimum in self.app_found(seeds, variant, palette, failures):
            if (seed, code) in seen:
                continue
            seen.add((seed, code))
            if seed not in fixes:
                fixes[seed] = self.app_fix(seeds, variant, seed)
            warnings.append({"code": code, "seed": seed, "token": token, "against": against,
                             "value": round(value, 3), "min": minimum, "fix": fixes[seed],
                             "blocks": code in self.app["blocking"]})
        return warnings

    def app_clean(self, seeds, variant, seed, colour):
        """Whether bars or screens of this colour leave no warning of their own."""
        trial = dict(seeds)
        trial[seed] = colour
        palette, _, failures = self.derive_palette(trial, variant)
        return not any(f[1] == seed for f in self.app_found(trial, variant, palette, failures))

    def app_fix(self, seeds, variant, seed):
        """The nearest lightness of bars or screens that clears every warning of theirs, darker first; None when
        there is none."""
        return nearest_lightness(seeds[seed], lambda c: self.app_clean(seeds, variant, seed, c), self.step,
                                 self.derive["fix"]["lightness-steps"])

    def app_swatches(self):
        """{seed: [{"hue", "light", "dark"}]}: the swatches of bars and screens (app-colours.swatches): first the
        neutral pair (hue None, no chroma), then a pair at each hue, #rrggbb."""
        out = {}
        for seed in self.APP:
            spec = self.app["swatches"][seed]
            pairs = [{"hue": None, **{side: from_oklch(spec["neutral"][side], 0.0, 0.0) for side in SCHEMES}}]
            pairs += [{"hue": hue, **{side: from_oklch(spec[side]["lightness"], spec[side]["chroma"], hue)
                                      for side in SCHEMES}}
                      for hue in spec["hues"]]
            out[seed] = pairs
        return out

    def app_swatch_failures(self):
        """[(seed, hue, theme, variant)] of every swatch of bars and screens that leaves a warning of its own over an
        authored theme on its side. build.py fails on any."""
        failures = []
        for seed, swatches in self.app_swatches().items():
            for swatch in swatches:
                for theme_id in self.theme_ids():
                    for variant in VARIANTS:
                        side = "light" if variant == "light" else "dark"
                        seeds = dict(self.tokens["themes"][theme_id][side])
                        if not self.app_clean(seeds, variant, seed, swatch[side]):
                            failures.append((seed, swatch["hue"], theme_id, variant))
        return failures

    # -- the swatches of Your colours --

    def swatches(self):
        """{seed: [{"hue", "light", "dark"}]}: the swatches of Your colours (derive.swatches), each the pair of
        its two sides at one hue, #rrggbb; the accent is the same colour on both sides."""
        out = {}
        for seed in self.CUSTOM:
            spec = self.derive["swatches"][seed]
            out[seed] = [{"hue": hue, **{side: from_oklch(spec[side]["lightness"], spec[side]["chroma"], hue)
                                         for side in SCHEMES}}
                         for hue in spec["hues"]]
        return out

    def swatch_failures(self):
        """[(seed, hue, theme, variant)] of every swatch that leaves a warning of its own over an authored theme
        on its side (the light swatch on light, the dark one on dark and black). build.py fails on any."""
        failures = []
        for seed, swatches in self.swatches().items():
            for swatch in swatches:
                for theme_id in self.theme_ids():
                    for variant in VARIANTS:
                        side = "light" if variant == "light" else "dark"
                        seeds = dict(self.tokens["themes"][theme_id][side])
                        if not self.clean(seeds, variant, seed, swatch[side]):
                            failures.append((seed, swatch["hue"], theme_id, variant))
        return failures


# ---- what a client draws for a document ------------------------------------------------------------


def resolve(model, document, system_dark):
    """What a client draws for an appearance document (DESIGN.md "Themes on the clients"), with the system light or
    dark: {"theme", "base", "variant", "custom"}. theme is an authored id or "custom"; base the authored theme whose
    seeds are drawn (a person's colours lie on top of it); variant light, dark or black (black is the dark side when
    the document asks for it); custom the person's seeds of that side, or None for an authored theme.

    Read as every client reads a stored value: anything not known reads as the default and is never refused. mode is
    system, light or dark (else system); black only true; theme an authored id or custom (else air); custom is
    {"base", "light": {seeds}, "dark": {seeds}} or the seeds at its top for both sides, each seed a #rrggbb, else left
    out; the black side takes the dark seeds."""
    doc = document if isinstance(document, dict) else {}
    ids = model.theme_ids()
    mode = doc.get("mode")
    dark = (mode == "dark") if mode in ("light", "dark") else bool(system_dark)
    variant = ("black" if doc.get("black") is True else "dark") if dark else "light"
    theme = doc.get("theme")
    if theme != "custom":
        base = theme if theme in ids else "air"
        return {"theme": base, "base": base, "variant": variant, "custom": None}
    custom = doc.get("custom") if isinstance(doc.get("custom"), dict) else {}
    base = custom.get("base") if custom.get("base") in ids else "air"
    side = custom.get("light" if variant == "light" else "dark")
    seeds = side if isinstance(side, dict) else custom
    colours = {key: seeds[key].lower() for key in Model.CUSTOM
               if isinstance(seeds.get(key), str) and re.fullmatch(r"#[0-9a-fA-F]{6}", seeds[key])}
    return {"theme": "custom", "base": base, "variant": variant, "custom": colours}


def resolve_app(model, document, system_dark):
    """What resolve gives, and "app": the person's bars and screens of the side in force (task 56), read from custom
    as resolve reads the other seeds; None for an authored theme. A client draws every element as before where app
    has no seed for it."""
    drawn = resolve(model, document, system_dark)
    if drawn["theme"] != "custom":
        return {**drawn, "app": None}
    doc = document if isinstance(document, dict) else {}
    custom = doc.get("custom") if isinstance(doc.get("custom"), dict) else {}
    side = custom.get("light" if drawn["variant"] == "light" else "dark")
    seeds = side if isinstance(side, dict) else custom
    app = {key: seeds[key].lower() for key in Model.APP
           if isinstance(seeds.get(key), str) and re.fullmatch(r"#[0-9a-fA-F]{6}", seeds[key])}
    return {**drawn, "app": app}


# ---- chat wallpapers (task 16, stage 3) ---------------------------------------------------------------

BACKGROUND_KINDS = ("none", "solid", "gradient", "pattern", "photo")
PHOTO_ID = re.compile(r"[0-9a-f]{16}")


def _number(value, low, high, default):
    """A number of the document clamped to its range; anything that is not a number reads as the default."""
    if isinstance(value, bool) or not isinstance(value, (int, float)) or value != value:
        return default
    return clamp(float(value), float(low), float(high))


def read_background(model, entry):
    """A wallpaper as a client draws it (DESIGN.md "Chat backgrounds"), read as every stored value: a kind not
    known, a solid without its colour, a pattern not in the set or a photo without a well formed id read as
    "none" (the theme's chat-ground); numbers are clamped to their ranges, the rest takes the defaults. Only the
    fields of the kind are returned."""
    spec = model.tokens["backgrounds"]
    ranges, defaults = spec["ranges"], spec["defaults"]
    entry = entry if isinstance(entry, dict) else {}
    kind = entry.get("kind") if entry.get("kind") in BACKGROUND_KINDS else "none"
    out = {"kind": kind}
    brightness = round(_number(entry.get("brightness"), *ranges["brightness"], defaults["brightness"]), 4)
    if kind == "solid":
        # One colour for both sides, or one per side; a side without a well formed colour takes the other's.
        colour = entry.get("colour")
        sides = colour if isinstance(colour, dict) else {"light": colour, "dark": colour}
        good = {side: sides[side].lower() for side in SCHEMES
                if isinstance(sides.get(side), str) and re.fullmatch(r"#[0-9a-fA-F]{6}", sides[side])}
        if not good:
            return {"kind": "none"}
        out.update({"colour": {side: good.get(side) or next(iter(good.values())) for side in SCHEMES},
                    "brightness": brightness})
    elif kind == "gradient":
        out.update({"gradient": entry.get("gradient") if entry.get("gradient") in ("linear", "radial") else "linear",
                    "brightness": brightness})
    elif kind == "pattern":
        if entry.get("pattern") not in spec["order"]:
            return {"kind": "none"}
        out.update({"pattern": entry["pattern"],
                    "intensity": round(_number(entry.get("intensity"), *ranges["intensity"],
                                               default_intensity(model, entry["pattern"])), 4),
                    "scale": round(_number(entry.get("scale"), *ranges["scale"], defaults["scale"]), 4),
                    "brightness": brightness})
    elif kind == "photo":
        photo = entry.get("photo")
        if not (isinstance(photo, str) and PHOTO_ID.fullmatch(photo)):
            return {"kind": "none"}
        dim = entry.get("dim")
        sides = dim if isinstance(dim, dict) else {"light": dim, "dark": dim}
        out.update({"photo": photo,
                    "dim": {side: round(_number(sides.get(side), *ranges["dim"], defaults["dim"][side]), 4)
                            for side in SCHEMES},
                    "blur": int(round(_number(entry.get("blur"), *ranges["blur"], defaults["blur"])))})
    return out


def default_intensity(model, pattern):
    """A pattern's intensity when none is set: backgrounds.defaults.pattern-intensity for the patterns that have
    their own (aurora's shapes cover the view, so they start fainter), else the default of every pattern."""
    defaults = model.tokens["backgrounds"]["defaults"]
    return defaults.get("pattern-intensity", {}).get(pattern, defaults["intensity"])


def resolve_background(model, document, chat_key):
    """The wallpaper under a conversation: the chat's own entry in "chats" (its key is the person's public key or
    the group's chat id, upper case hex as docs/NAMES.md keys them; a stored key matches in any case), else
    "background", the wallpaper of every chat, else none. {"scope": "chat" or "all", **read_background(...)}."""
    doc = document if isinstance(document, dict) else {}
    chats = doc.get("chats") if isinstance(doc.get("chats"), dict) else {}
    key = chat_key.upper() if isinstance(chat_key, str) else None
    for stored, entry in chats.items():
        if key and isinstance(stored, str) and stored.upper() == key and isinstance(entry, dict):
            return {"scope": "chat", **read_background(model, entry)}
    return {"scope": "all", **read_background(model, doc.get("background"))}


def pattern_alpha(model, intensity):
    alpha = model.tokens["backgrounds"]["ink-alpha"]
    return alpha["base"] + alpha["per-intensity"] * intensity


def with_alpha(value, alpha):
    return value[:7] + f"{max(0, min(255, round(alpha * 255))):02x}"


def ground_of(palette, brightness):
    """The ground a wallpaper stands on: chat-ground, its OKLCH lightness moved by the brightness."""
    if not brightness:
        return palette["chat-ground"]
    L, C, H = to_oklch(palette["chat-ground"])
    return from_oklch(L + brightness, C, H)


def mix_oklab(a, b, t):
    la, aa, ba = to_oklab(a)
    lb, ab, bb = to_oklab(b)
    L, A, B = la + (lb - la) * t, aa + (ab - aa) * t, ba + (bb - ba) * t
    return from_oklch(L, math.hypot(A, B), math.degrees(math.atan2(B, A)) % 360)


def _apart(model, palette, colours):
    """Whether both bubbles stand at least the separation of "blends" from every colour of the wallpaper."""
    least = next(r["min"] for r in model.separation if r["warning"] == "blends")
    return all(distance(palette[f"bubble-{side}"], colour) >= least - 1e-9
               for side in ("own", "other") for colour in colours)


def gradient_stops(model, palette, brightness=0.0):
    """The two stops of a gradient wallpaper: the ground, and the ground in the hue of our bubble (of the accent
    when our bubble has next to no colour) at its own lightness, with the chroma gradient-chroma less
    gradient-chroma-step at a time until both bubbles stand apart from it. The bubbles stand apart from the ground
    by the palette's own rules, so a stop of the ground's lightness keeps them readable."""
    fit = model.tokens["backgrounds"]["fit"]
    ground = ground_of(palette, brightness)
    L, _, _ = to_oklch(ground)
    _, own_c, own_h = to_oklch(palette["bubble-own"])
    hue = own_h if own_c >= 0.01 else to_oklch(palette["accent"])[2]
    chroma = fit["gradient-chroma"]
    while chroma > 1e-9:
        stop = from_oklch(L, chroma, hue)
        if _apart(model, palette, [stop]):
            return [ground, stop]
        chroma = round(chroma - fit["gradient-chroma-step"], 4)
    return [ground, ground]


def background_samples(model, palette, background, side, photo_samples=None):
    """The colours a wallpaper shows under the log, which the bubbles must stand apart from: a pattern's ground and
    its ink laid over it (a tile's mean by its coverage, a third of a blob's middle, the bands where all of them
    stack); a photo's two samples
    (the mean colours of its darkest and lightest 5 %, taken once by the client from the scaled, blurred picture)
    under chat-ground at the dim of the side."""
    kind = background["kind"]
    if kind == "none":
        return [palette["chat-ground"]]
    if kind == "solid":
        colour = background["colour"]["light" if side == "light" else "dark"]
        return [ground_of({"chat-ground": colour}, background["brightness"])]
    if kind == "gradient":
        return gradient_stops(model, palette, background["brightness"])
    if kind == "pattern":
        ground = ground_of(palette, background["brightness"])
        geometry = PATTERNS_CACHE.setdefault("all", _load_patterns())[background["pattern"]]
        alpha = pattern_alpha(model, background["intensity"])
        if geometry["kind"] == "tile":
            # A stroke is thinner than any text and no bubble stands on one alone: what a bubble stands on is the
            # tile's mean, the ink at its alpha times the share of the tile the strokes and dots cover.
            alpha *= tile_coverage(model, geometry, background["scale"])
            inks = ["ink-3"]
        elif geometry["kind"] == "blobs":
            # A shape takes the soft share of the alpha, as the waves do, and fades linearly from its middle to its
            # edge: its mean over the ellipse is a third of the middle (backgrounds.draw.blob-mean).
            alpha *= model.tokens["backgrounds"]["ink-alpha"]["soft"] * model.tokens["backgrounds"]["draw"]["blob-mean"]
            inks = ["bubble-own", "mark-seen"]
        else:
            soft = alpha * model.tokens["backgrounds"]["ink-alpha"]["soft"]
            alpha = 1 - (1 - soft) ** len(geometry["bands"])
            inks = ["ink-3"]
        return [ground] + [composite(with_alpha(palette[ink], alpha), ground) for ink in inks]
    dim = background["dim"]["light" if side == "light" else "dark"]
    veil = with_alpha(palette["chat-ground"], dim)
    return [composite(veil, sample) for sample in (photo_samples or [])]


def tile_coverage(model, geometry, scale):
    """The share of a tile its strokes and dots cover at a scale (patterns.json "coverage", measured at scale 1): the
    strokes keep their width, so they cover their share over the scale; the dots grow with the tile. At most 1."""
    strokes, dots = geometry["coverage"]
    return min(1.0, strokes / scale + dots)


PATTERNS_CACHE = {}


def _load_patterns():
    return json.loads((Path(__file__).resolve().parent / "patterns.json").read_text(encoding="utf-8"))


def fit_background(model, palette, background, side, photo_samples=None, seeds=None):
    """Keeps both bubbles apart from a wallpaper (DESIGN.md "Chat backgrounds", "Readable on any background"):
    when they blend, a ground's brightness goes back towards 0 first (brightness-step at a time), then a pattern
    loses intensity (intensity-step) or a photo gains dim on the side drawn (dim-step, up to the top of its range).
    side is light, dark or black. Returns {"background": the wallpaper drawn, "moved": [{"setting", "from", "to"}]
    in that order, "warnings": [{"code": "blends"}] when nothing more can move}. A solid colour that blends keeps
    its colour: its warning carries the fix of the ground seed (Model.fix over seeds, the seeds of the side the
    palette was derived from; Air's by default)."""
    fit = model.tokens["backgrounds"]["fit"]
    top_dim = model.tokens["backgrounds"]["ranges"]["dim"][1]
    drawn = json.loads(json.dumps(background))
    moved = []

    def apart():
        return _apart(model, palette, background_samples(model, palette, drawn, side, photo_samples))

    def move(setting, value, step, until):
        start = value
        while not apart() and value != until:
            value = round(value + step if until > value else value - step, 4)
            value = min(value, until) if until > start else max(value, until)
            yield value
        if value != start:
            moved.append({"setting": setting, "from": start, "to": value})

    kind = drawn["kind"]
    # The brightness first: a ground moved from chat-ground is what most often brings it to a bubble.
    if kind in ("solid", "gradient", "pattern") and drawn.get("brightness"):
        for value in move("brightness", drawn["brightness"], fit["brightness-step"], 0.0):
            drawn["brightness"] = value
    if kind == "pattern":
        for value in move("intensity", drawn["intensity"], fit["intensity-step"], 0.0):
            drawn["intensity"] = value
    elif kind == "photo":
        key = "light" if side == "light" else "dark"
        for value in move("dim", drawn["dim"][key], fit["dim-step"], top_dim):
            drawn["dim"][key] = value
    warnings = []
    if not apart():
        warning = {"code": "blends"}
        if kind == "solid":
            trial = dict(seeds if seeds is not None else model.tokens["themes"]["air"][
                "light" if side == "light" else "dark"])
            trial["ground"] = drawn["colour"]["light" if side == "light" else "dark"]
            warning["fix"] = model.fix(trial, side, "ground")
        warnings.append(warning)
    return {"background": drawn, "moved": moved, "warnings": warnings}


def fit_both(model, palettes, background, photo_samples=None, seeds=None):
    """What Apply writes (DESIGN.md "Chat backgrounds", "Readable over any wallpaper"): the document keeps one
    brightness and one intensity for both sides, so the fit runs on the light side and on the night side in force
    (dark, or black when the document asks for it) at once: a shared setting moves until the bubbles stand apart on
    every side, the brightness first, then the intensity; a photo's dim moves on each side by itself. palettes:
    {"light": palette, "dark" or "black": palette}; seeds: the same keys, the seeds each palette was derived from (for
    the fix of a solid colour). Returns {"background", "moved": [{"setting", "from", "to", "sides"}] in that order,
    "sides" the sides that blended when the setting began to move, "warnings": [{"code": "blends", "sides"}] for the
    sides that still blend (a solid colour's with "fix", by side)}."""
    fit = model.tokens["backgrounds"]["fit"]
    top_dim = model.tokens["backgrounds"]["ranges"]["dim"][1]
    variants = [v for v in VARIANTS if v in palettes]
    drawn = json.loads(json.dumps(background))
    moved = []

    def blending(only=None):
        return [v for v in (only or variants)
                if not _apart(model, palettes[v], background_samples(model, palettes[v], drawn, v, photo_samples))]

    def shift(setting, step, until, only=None, get=None, put=None):
        start = get()
        sides = blending(only)
        value = start
        while blending(only) and value != until:
            value = round(value + step if until > value else value - step, 4)
            value = min(value, until) if until > start else max(value, until)
            put(value)
        if value != start:
            moved.append({"setting": setting, "from": start, "to": value, "sides": sides})

    kind = drawn["kind"]
    if kind in ("solid", "gradient", "pattern") and drawn.get("brightness"):
        shift("brightness", fit["brightness-step"], 0.0, get=lambda: drawn["brightness"],
              put=lambda value: drawn.__setitem__("brightness", value))
    if kind == "pattern":
        shift("intensity", fit["intensity-step"], 0.0, get=lambda: drawn["intensity"],
              put=lambda value: drawn.__setitem__("intensity", value))
    elif kind == "photo":
        for variant in variants:
            key = "light" if variant == "light" else "dark"
            shift("dim", fit["dim-step"], top_dim, only=[variant], get=lambda key=key: drawn["dim"][key],
                  put=lambda value, key=key: drawn["dim"].__setitem__(key, value))
    warnings = []
    left = blending()
    if left:
        warning = {"code": "blends", "sides": left}
        if kind == "solid":
            fixes = {}
            for variant in left:
                trial = dict((seeds or {}).get(variant) or model.tokens["themes"]["air"][
                    "light" if variant == "light" else "dark"])
                trial["ground"] = drawn["colour"]["light" if variant == "light" else "dark"]
                fixes[variant] = model.fix(trial, variant, "ground")
            warning["fix"] = fixes
        warnings.append(warning)
    return {"background": drawn, "moved": moved, "warnings": warnings}


def carry_settings(carried, shown):
    """What the screen carries to the next tile (DESIGN.md "Chat backgrounds", Settings): the settings as the sliders
    show them (fitted, or the person's after Set back), the brightness of a gradient, a pattern or a solid colour,
    the intensity and the scale of a pattern; what a kind has not is kept from before."""
    out = dict(carried)
    kind = shown.get("kind")
    if kind in ("gradient", "pattern", "solid"):
        out["brightness"] = shown["brightness"]
    if kind == "pattern":
        out["intensity"] = shown["intensity"]
        out["scale"] = shown["scale"]
    return out


def tile_entry(model, carried, kind, gradient=None, pattern=None, colour=None):
    """The entry a tile shows and a tap chooses: its kind with the carried settings, the defaults for any not carried
    yet (a pattern's own default intensity). A solid colour (a chat's screen only) takes colour, {"light", "dark"}:
    the chat's own solid colour or the one chosen on the screen, else the ground swatch of Your colours at
    backgrounds.defaults.solid-hue."""
    defaults = model.tokens["backgrounds"]["defaults"]
    if kind == "solid":
        if colour is None:
            swatch = next(s for s in model.swatches()["ground"] if s["hue"] == defaults["solid-hue"])
            colour = {side: swatch[side] for side in SCHEMES}
        return {"kind": "solid", "colour": dict(colour),
                "brightness": carried.get("brightness", defaults["brightness"])}
    if kind == "gradient":
        return {"kind": "gradient", "gradient": gradient or "linear",
                "brightness": carried.get("brightness", defaults["brightness"])}
    if kind == "pattern":
        return {"kind": "pattern", "pattern": pattern,
                "intensity": carried.get("intensity", default_intensity(model, pattern)),
                "scale": carried.get("scale", defaults["scale"]),
                "brightness": carried.get("brightness", defaults["brightness"])}
    return {"kind": "none"}


KNOWN_ENTRY_KEYS = ("kind", "colour", "gradient", "pattern", "intensity", "scale", "brightness", "photo", "dim",
                    "blur", "samples")


def write_entry(stored, chosen):
    """What Apply writes for a wallpaper: the fields of the chosen kind (read_background's), and every key of the
    stored entry this version does not know, as it was; the known fields of another kind go."""
    out = {key: value for key, value in (stored if isinstance(stored, dict) else {}).items()
           if key not in KNOWN_ENTRY_KEYS}
    out.update(chosen)
    return out


def write_background(document, chosen):
    """The screen of every chat applies: "background" written as write_entry says, the rest as it was."""
    doc = json.loads(json.dumps(document if isinstance(document, dict) else {}))
    doc["background"] = write_entry(doc.get("background"), chosen)
    return doc


def write_chat_background(document, chat_key, chosen):
    """A chat's screen applies: its entry in "chats" under the key in upper case (any other spelling of the key goes,
    its unknown keys kept), the rest of the document as it was."""
    doc = json.loads(json.dumps(document if isinstance(document, dict) else {}))
    chats = doc.get("chats") if isinstance(doc.get("chats"), dict) else {}
    key = chat_key.upper()
    stored = None
    for name in [name for name in chats if isinstance(name, str) and name.upper() == key]:
        entry = chats.pop(name)
        stored = entry if isinstance(entry, dict) and (stored is None or name == key) else stored
    chats[key] = write_entry(stored, chosen)
    doc["chats"] = chats
    return doc


def reset_chat_background(document, chat_key):
    """Reset for this chat: every spelling of the chat's key leaves "chats"; an empty "chats" stays an empty object."""
    doc = json.loads(json.dumps(document if isinstance(document, dict) else {}))
    chats = doc.get("chats")
    if isinstance(chats, dict):
        key = chat_key.upper()
        doc["chats"] = {name: entry for name, entry in chats.items()
                        if not (isinstance(name, str) and name.upper() == key)}
    return doc


# ---- your photo (task 16, stage 3, part 3) -------------------------------------------------------------

def _half_up(value):
    return int(math.floor(value + 0.5))


def oriented_size(width, height, orientation):
    """The size of a picture turned upright by its EXIF orientation: 5 to 8 turn it a quarter, so its sides swap;
    1 to 4 and any other value keep them."""
    return (height, width) if orientation in (5, 6, 7, 8) else (width, height)


def photo_size(model, width, height, orientation, screen_longest):
    """The size a chosen picture is kept at (DESIGN.md "Your photo"): upright, then scaled so that its longer side is
    at most the screen's longer side in pixels and never above backgrounds.photo.longest-side; never enlarged; each
    side rounded half up, at least 1."""
    width, height = oriented_size(width, height, orientation)
    top = min(screen_longest, model.tokens["backgrounds"]["photo"]["longest-side"])
    factor = min(1.0, top / max(width, height))
    return max(1, _half_up(width * factor)), max(1, _half_up(height * factor))


def photo_too_large(model, width, height, decodes_smaller):
    """Whether a picture is refused before it is decoded: only where the platform's decoder reads its format whole
    (decodes_smaller false, as Qt's PNG reader), and only above backgrounds.photo.most-source-pixels (64 Mi pixels,
    256 MiB decoded); its size comes from the file's header."""
    return not decodes_smaller and width * height > model.tokens["backgrounds"]["photo"]["most-source-pixels"]


def jpeg_attempts(model, width, height):
    """The encodings Apply tries in order until one is at most backgrounds.photo.most-bytes: quality from "quality"
    down by "quality-step" to "least-quality" at the kept size, then at the least quality each side times "shrink"
    (rounded half up) while the longer side stays at least "least-side"; the last one is written whatever its
    size. [{"quality", "width", "height"}]."""
    spec = model.tokens["backgrounds"]["photo"]
    out = [{"quality": q, "width": width, "height": height}
           for q in range(spec["quality"], spec["least-quality"] - 1, -spec["quality-step"])]
    w, h = width, height
    while True:
        w, h = max(1, _half_up(w * spec["shrink"])), max(1, _half_up(h * spec["shrink"]))
        if max(w, h) < spec["least-side"]:
            break
        out.append({"quality": spec["least-quality"], "width": w, "height": h})
    return out


def blur_sigma(model, blur, longest):
    """The standard deviation in pixels of the Gaussian a blur setting means on a picture whose longer side is
    longest: blur thousandths of that side (backgrounds.photo.blur-per-mille), so a blur looks the same on every
    screen, on the preview and on the stored picture."""
    return blur * model.tokens["backgrounds"]["photo"]["blur-per-mille"] * longest / 1000


def photo_samples(model, pixels):
    """A photo's two samples (DESIGN.md "Readable over any wallpaper"): of its pixels (#rrggbb, the picture as it
    will be stored, scaled by area to fit backgrounds.photo.sample-side), sorted by OKLab lightness (a tie keeps
    the order of the pixels), the darkest and the lightest share (backgrounds.photo.samples: 5 % each, rounded
    half up, at least one pixel), each the mean of its OKLab coordinates. [darkest, lightest]."""
    low, high = model.tokens["backgrounds"]["photo"]["samples"]
    labs = sorted(((to_oklab(p), i) for i, p in enumerate(pixels)), key=lambda item: (item[0][0], item[1]))
    count = len(labs)

    def mean(items):
        L = sum(lab[0] for lab, _ in items) / len(items)
        A = sum(lab[1] for lab, _ in items) / len(items)
        B = sum(lab[2] for lab, _ in items) / len(items)
        return from_oklch(L, math.hypot(A, B), math.degrees(math.atan2(B, A)) % 360)

    dark = max(1, _half_up(count * low))
    light = max(1, _half_up(count * (1 - high)))
    return [mean(labs[:dark]), mean(labs[count - light:])]


def stored_samples(entry):
    """The samples kept in a photo entry: exactly two well formed #rrggbb, lower cased; anything else is None, and
    the screen takes them again from the file."""
    samples = entry.get("samples") if isinstance(entry, dict) else None
    if (isinstance(samples, list) and len(samples) == 2
            and all(isinstance(c, str) and re.fullmatch(r"#[0-9a-fA-F]{6}", c) for c in samples)):
        return [c.lower() for c in samples]
    return None


def drawn_background(model, document, chat_key, photos):
    """What a conversation draws: resolve_background, with a photo whose file is not among photos (the ids of the
    files in the profile's folder) drawn as none in the same scope; its entry stays as written."""
    out = resolve_background(model, document, chat_key)
    if out["kind"] == "photo" and out["photo"] not in set(photos):
        return {"scope": out["scope"], "kind": "none"}
    return out


def named_photos(model, document):
    """The ids of the photos the document's entries name ("background" and every entry of "chats"), as read."""
    doc = document if isinstance(document, dict) else {}
    entries = [doc.get("background")]
    if isinstance(doc.get("chats"), dict):
        entries += list(doc["chats"].values())
    ids = set()
    for entry in entries:
        if isinstance(entry, dict):
            read = read_background(model, entry)
            if read["kind"] == "photo":
                ids.add(read["photo"])
    return ids


def photos_to_delete(model, document, names):
    """The sweep (DESIGN.md "Your photo"): of the names in the profile's wallpapers folder, every one that is not
    "<id>.jpg" for an id the document names, sorted: a replaced or reset photo, a deleted chat's, every one after
    Restore default appearance, a partial write, anything else."""
    keep = {f"{photo}.jpg" for photo in named_photos(model, document)}
    return sorted(name for name in names if name not in keep)


JPEG_MARKERS = {0xD8: "SOI", 0xD9: "EOI", 0xDA: "SOS", 0xDB: "DQT", 0xC4: "DHT", 0xDD: "DRI", 0xFE: "COM",
                0xC0: "SOF0", 0xC1: "SOF1", 0xC2: "SOF2"}


def jpeg_markers(data):
    """The markers of a JPEG file in order, as names (SOI, APP0 to APP15, DQT, SOF0, DHT, SOS, EOI, COM, ...); the
    entropy coded data after SOS is passed over, restart markers too."""
    out, i = [], 0
    if data[:2] != b"\xff\xd8":
        return ["NOT-JPEG"]
    while i < len(data) - 1:
        if data[i] != 0xFF:
            i += 1
            continue
        marker = data[i + 1]
        if marker in (0x00, 0xFF) or 0xD0 <= marker <= 0xD7:
            i += 1 if marker == 0xFF else 2
            continue
        name = JPEG_MARKERS.get(marker) or (f"APP{marker - 0xE0}" if 0xE0 <= marker <= 0xEF else f"0x{marker:02X}")
        out.append(name)
        if marker in (0xD8, 0xD9):
            i += 2
            if marker == 0xD9:
                break
            continue
        length = int.from_bytes(data[i + 2:i + 4], "big")
        if marker == 0xDA:
            i += 2 + length
            while i < len(data) - 1 and not (data[i] == 0xFF and data[i + 1] not in (0x00,)
                                             and not 0xD0 <= data[i + 1] <= 0xD7):
                i += 1
            continue
        if marker == 0xE0 and data[i + 4:i + 9] != b"JFIF\x00":
            out[-1] = "APP0-NOT-JFIF"
        i += 2 + length
    return out


def jpeg_is_clean(model, data):
    """Whether a written photo carries nothing but its pixels: every marker among backgrounds.photo.markers (no
    EXIF or XMP in APP1, no ICC profile in APP2, no IPTC in APP13, no comment, no other APPn)."""
    allowed = set(model.tokens["backgrounds"]["photo"]["markers"])
    return all(name in allowed for name in jpeg_markers(data))


def photo_entry(model, photo, samples, replaced=None):
    """The entry a newly chosen photo starts as: its id, its samples, the dim of the photo it replaces on the same
    screen (else the defaults), blur 0."""
    spec = model.tokens["backgrounds"]["defaults"]
    dim = dict(spec["dim"])
    if isinstance(replaced, dict):
        read = read_background(model, replaced)
        if read["kind"] == "photo":
            dim = dict(read["dim"])
    return {"kind": "photo", "photo": photo, "dim": dim, "blur": spec["blur"], "samples": list(samples)}


def authored(model):
    """{theme-variant: (palette, notes, failures, separation failures)} for every authored theme."""
    out = {}
    for theme_id in model.theme_ids():
        for variant in VARIANTS:
            palette, notes, failures = model.theme_palette(theme_id, variant)
            out[f"{theme_id}-{variant}"] = (palette, notes, failures, model.separation_failures(palette))
    return out


def main():
    model = Model.load()
    palettes = authored(model)
    if "--json" in sys.argv[1:]:
        print(json.dumps({key: value[0] for key, value in palettes.items()}, indent=1, sort_keys=True))
        return 0
    bad = 0
    for key, (palette, notes, failures, apart) in palettes.items():
        scheme = "light" if key.endswith("-light") else "dark"
        changed = sum(1 for n, v in model.base[scheme].items() if palette[n].lower() != v.lower())
        status = "ok" if not (failures or apart or notes) else "FAIL"
        bad += status != "ok"
        print(f"{key:18s} changed {changed:2d}/{len(palette)}  accent {palette['accent']}  switch {palette['switch-on']}"
              f"  seen {palette['mark-seen']}  {status}")
        lines = notes + [model.describe_failure(palette, f) for f in failures]
        for line in lines + [f"{c}: {f} {o} {g:.3f} < {m}" for c, f, o, g, m in apart]:
            print("    " + line)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
