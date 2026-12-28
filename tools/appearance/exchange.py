"""Export and import of the appearance (task 16, stage 5): the reference of design/DESIGN.md "Export and import, in
detail" and of the kind "a" of docs/LINKS.md.

A file, `<name>.khandaq-appearance`, holds the look a person carries from one device to another: the portable keys
of the appearance document (mode, theme, black, custom, background, density, type) and, only when the person ticks
"Include my photo", the picture of a photo wallpaper. A link (and its QR code) holds the same look in compact JSON,
base64url, as kind "a" of the link envelope; never a picture. The per-chat map is never in either.

Everything read here is untrusted input: a size cap before anything is decoded, a nesting cap before anything is
parsed, known keys only, every value of its type and in its range (design/system/tokens.json), an unknown future
version or an unknown name refused with words that say so. Derived colours are never read: a person's colours are
seeds, and the receiving client derives them (derive.py), with their warnings. The seeds of the whole app (task 56:
bars and screens, derive.Model.APP) travel beside the four of the conversation; a client that does not know them
passes them over, as any unknown key, and a file of the theme custom whose custom holds only them is version 2
(file_version), which such a client refuses as newer.

    python3 -I tools/appearance/exchange.py --show <file or link>   reads one and prints what it gives
"""

import base64
import json
import math
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent / "links"))

import derive  # noqa: E402
import link_vectors_check as links  # noqa: E402

FORMAT = "khandaq-appearance"
VERSION = 1
# Task 56: a file whose custom holds seeds of the whole app only, and none of the conversation's, is version 2, so
# that a client that knows only the conversation's seeds refuses it as newer (update the app), not as damaged. A file
# reader takes every version up to this one.
APP_ONLY_VERSION = 2
LINK_KIND = "a"
LINK_VERSION = 1
SCHEMES = ("light", "dark")
PORTABLE = ("mode", "theme", "black", "custom", "background", "density", "type")
MODES = ("system", "light", "dark")
DENSITIES = ("regular", "compact")
WEIGHTS = ("regular", "heavier")
SPACINGS = ("compact", "normal", "relaxed")
FAMILIES = {"latin": ("plex", "system"), "arabic": ("plex", "naskh", "system")}
HEX = re.compile(r"#[0-9a-fA-F]{6}")
BASE64URL = re.compile(r"[A-Za-z0-9_-]+")
BASE64 = re.compile(r"[A-Za-z0-9+/]*={0,2}")

# What a look reads as where its file or link leaves a key out. density and type.interface have no default that
# every device shares (a phone without the key draws Regular, the desktop its own setting; the desktop keeps the
# interface size out of the document), so a look without them keeps the device's own.
DEFAULTS = {"mode": "system", "theme": "air", "black": False, "custom": None, "background": {"kind": "none"}}
TYPE_DEFAULTS = {"message": 1.0, "weight": "regular", "spacing": "normal",
                 "families": {"latin": "plex", "arabic": "plex"}}


class Refused(Exception):
    """A file or a link that is not imported: code is one of too_large, not_appearance, damaged, newer, photo."""

    def __init__(self, code, detail=None):
        super().__init__(code)
        self.code = code
        self.detail = detail


def limits(model):
    return model.tokens["exchange"]


# ---- numbers as the link writes them ------------------------------------------------------------------------

def number_text(value):
    """A number of a compact look: the double written with four decimals (printf "%.4f"), then its trailing zeros
    and point taken off; "-0" as "0" ("1", "0.5", "1.05", "-0.04")."""
    text = f"{float(value):.4f}".rstrip("0").rstrip(".")
    return "0" if text in ("-0", "") else text


def compact_json(value):
    """The compact JSON of a look: keys in the order given, no spaces, numbers by number_text, strings as JSON
    writes them (every look string is ASCII)."""
    if isinstance(value, dict):
        return "{" + ",".join(f"{json.dumps(k)}:{compact_json(v)}" for k, v in value.items()) + "}"
    if isinstance(value, bool):
        return "true" if value else "false"
    if value is None:
        return "null"
    if isinstance(value, (int, float)):
        return number_text(value)
    return json.dumps(value, ensure_ascii=True)


# ---- export -------------------------------------------------------------------------------------------------

def _seeds(raw):
    if not isinstance(raw, dict):
        return {}
    return {seed: raw[seed].lower() for seed in derive.Model.SEEDS
            if isinstance(raw.get(seed), str) and HEX.fullmatch(raw[seed])}


def _custom_out(model, raw):
    """A person's colours as they travel: their base and seeds, one set at the top when both sides hold the same,
    else a set per side; None when there are none."""
    if not isinstance(raw, dict):
        return None
    base = raw.get("base") if raw.get("base") in model.theme_ids() else "air"
    if isinstance(raw.get("light"), dict) or isinstance(raw.get("dark"), dict):
        light, dark = _seeds(raw.get("light")), _seeds(raw.get("dark"))
    else:
        light = dark = _seeds(raw)
    if not light and not dark:
        return None
    if light == dark:
        return {"base": base, **light}
    out = {"base": base}
    if light:
        out["light"] = light
    if dark:
        out["dark"] = dark
    return out


def _type_out(model, raw, keep_interface):
    raw = raw if isinstance(raw, dict) else {}
    scale = model.tokens["type-scale"]
    out = {"message": _step(raw.get("message"), scale["message"], TYPE_DEFAULTS["message"])}
    if keep_interface and isinstance(raw.get("interface"), (int, float)) and not isinstance(raw.get("interface"), bool):
        out["interface"] = _step(raw["interface"], scale["interface"], 1.0)
    out["weight"] = raw.get("weight") if raw.get("weight") in WEIGHTS else TYPE_DEFAULTS["weight"]
    out["spacing"] = raw.get("spacing") if raw.get("spacing") in SPACINGS else TYPE_DEFAULTS["spacing"]
    families = raw.get("families") if isinstance(raw.get("families"), dict) else {}
    out["families"] = {script: families.get(script) if families.get(script) in choices
                       else TYPE_DEFAULTS["families"][script] for script, choices in FAMILIES.items()}
    return out


def _step(value, spec, default):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        return default
    value = derive.clamp(float(value), spec["min"], spec["max"])
    return round(round(value / spec["step"]) * spec["step"], 4)


def look_of(model, document, include_photo=False):
    """The look a device exports from its stored document, read as it reads it: the portable keys only, the
    per-chat map never. A photo wallpaper travels as {"kind": "photo", "dim", "blur"} when the person includes the
    photo (the picture goes beside it), else as {"kind": "photo"}: the receiver keeps its own wallpaper.
    type.interface travels only where the document holds it (the phones)."""
    doc = document if isinstance(document, dict) else {}
    out = {"mode": doc.get("mode") if doc.get("mode") in MODES else "system",
           "theme": doc.get("theme") if doc.get("theme") in model.theme_ids() + ["custom"] else "air",
           "black": doc.get("black") is True,
           "custom": _custom_out(model, doc.get("custom"))}
    if out["theme"] == "custom" and out["custom"] is None:
        out["theme"] = "air"
    background = derive.read_background(model, doc.get("background"))
    if background["kind"] == "photo":
        background = ({"kind": "photo", "dim": background["dim"], "blur": background["blur"]} if include_photo
                      else {"kind": "photo"})
    out["background"] = background
    if doc.get("density") in DENSITIES:
        out["density"] = doc["density"]
    out["type"] = _type_out(model, doc.get("type"), "interface" in (doc.get("type") or {}))
    return out


def file_version(look):
    """The version of a file of this look: APP_ONLY_VERSION when its theme is custom and its custom holds seeds of
    the whole app only (task 56), at its top or on its sides, and none of the conversation's; else VERSION. With an
    authored theme a client that knows only the conversation's seeds reads such a file as it is, passing them over."""
    custom = look.get("custom")
    if look.get("theme") != "custom" or not isinstance(custom, dict):
        return VERSION
    sets = [custom] + [custom[side] for side in SCHEMES if isinstance(custom.get(side), dict)]
    seeds = {key for found in sets for key in found if key in derive.Model.SEEDS}
    if seeds and not seeds & set(derive.Model.CUSTOM):
        return APP_ONLY_VERSION
    return VERSION


def file_bytes(look, picture=None):
    """A file: the format, the version (file_version), the look, and the picture (standard base64, padded) when given.
    Readable JSON; any client's file reads back to the same look, byte for byte or not."""
    obj = {"format": FORMAT, "version": file_version(look), **look}
    if picture is not None:
        obj["picture"] = base64.b64encode(picture).decode("ascii")
    return (json.dumps(obj, indent=2, ensure_ascii=True) + "\n").encode("ascii")


def _compact_look(model, look):
    """A look as a link carries it: a key at its default left out (density and type.interface always written when
    the look has them), a photo wallpaper as {"kind": "photo"}."""
    out = {}
    for key in ("mode", "theme", "black", "custom"):
        if look.get(key) != DEFAULTS[key]:
            out[key] = look[key]
    background = look.get("background", DEFAULTS["background"])
    if background.get("kind") == "photo":
        background = {"kind": "photo"}
    if background != DEFAULTS["background"]:
        out["background"] = background
    if "density" in look:
        out["density"] = look["density"]
    kept = {}
    for key, value in look.get("type", {}).items():
        if key == "interface" or value != TYPE_DEFAULTS.get(key):
            kept[key] = value
    if kept:
        out["type"] = kept
    return out


def link_of(model, look):
    """The link of a look: the web form of kind "a" version 1 (docs/LINKS.md), its one field the compact JSON in
    unpadded base64url."""
    payload = base64.urlsafe_b64encode(compact_json(_compact_look(model, look)).encode("ascii")).decode("ascii")
    payload = payload.rstrip("=")
    before = f"{LINK_VERSION}.{payload}"
    return f"https://{links.HOST}/{LINK_KIND}#{before}.{links.link_check(LINK_KIND, before)}"


def qr_offered(model, link):
    """Whether a device shows the link as a QR code: at most exchange.link-qr-max-chars (a code of version 20 at
    error correction M, byte mode, holds 666), else it offers the file and Copy link only."""
    return len(link) <= limits(model)["link-qr-max-chars"]


# ---- import -------------------------------------------------------------------------------------------------

def _depth(data):
    """The deepest nesting of [ and { outside strings, read over the bytes before any parser runs."""
    depth = deepest = 0
    in_string = escaped = False
    for byte in data:
        if in_string:
            if escaped:
                escaped = False
            elif byte == 0x5C:
                escaped = True
            elif byte == 0x22:
                in_string = False
        elif byte == 0x22:
            in_string = True
        elif byte in (0x5B, 0x7B):
            depth += 1
            deepest = max(deepest, depth)
        elif byte in (0x5D, 0x7D):
            depth -= 1
    return deepest


def _parse_json(model, data):
    if _depth(data) > limits(model)["depth-max"]:
        raise Refused("damaged", "depth")
    try:
        text = data.decode("utf-8", errors="strict")
    except UnicodeDecodeError:
        raise Refused("damaged", "utf8")
    if text.startswith("\ufeff"):
        raise Refused("damaged", "bom")

    def no_constant(name):
        raise ValueError(name)

    try:
        # The last of two equal keys wins, as JSONSerialization, QJsonDocument and android.util.JsonReader read them.
        return json.loads(text, parse_constant=no_constant)
    except ValueError:
        raise Refused("damaged", "json")


def _number(value, low, high, what):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        raise Refused("damaged", what)
    if not low - 1e-9 <= value <= high + 1e-9:
        raise Refused("damaged", what)
    return round(float(value), 4)


def _name(value, choices, what):
    """An enumerated value: not a string is damaged; a string this version does not know was written by a newer
    one."""
    if not isinstance(value, str):
        raise Refused("damaged", what)
    if value not in choices:
        raise Refused("newer", what)
    return value


def _colour(value, what):
    if not isinstance(value, str) or not HEX.fullmatch(value):
        raise Refused("damaged", what)
    return value.lower()


def _custom_in(model, raw):
    if raw is None:
        return None
    if not isinstance(raw, dict):
        raise Refused("damaged", "custom")
    base = _name(raw.get("base", "air"), model.theme_ids(), "custom.base")

    def seeds(obj, what):
        if not isinstance(obj, dict):
            raise Refused("damaged", what)
        out = {}
        for seed in derive.Model.SEEDS:
            if obj.get(seed) is not None:
                out[seed] = _colour(obj[seed], f"{what}.{seed}")
        return out

    if "light" in raw or "dark" in raw:
        light = seeds(raw.get("light", {}), "custom.light")
        dark = seeds(raw.get("dark", {}), "custom.dark")
        if not light and not dark:
            return None
        out = {"base": base}
        if light:
            out["light"] = light
        if dark:
            out["dark"] = dark
        return out
    both = seeds(raw, "custom")
    return {"base": base, **both} if both else None


def _background_in(model, raw, has_picture):
    if not isinstance(raw, dict):
        raise Refused("damaged", "background")
    spec = model.tokens["backgrounds"]
    ranges = spec["ranges"]
    kind = _name(raw.get("kind"), derive.BACKGROUND_KINDS, "background.kind")
    if kind == "none":
        return {"kind": "none"}
    brightness = _number(raw.get("brightness", 0.0), *ranges["brightness"], "background.brightness")
    if kind == "gradient":
        return {"kind": "gradient",
                "gradient": _name(raw.get("gradient", "linear"), ("linear", "radial"), "background.gradient"),
                "brightness": brightness}
    if kind == "pattern":
        pattern = _name(raw.get("pattern"), spec["order"], "background.pattern")
        return {"kind": "pattern", "pattern": pattern,
                "intensity": _number(raw.get("intensity", derive.default_intensity(model, pattern)),
                                     *ranges["intensity"], "background.intensity"),
                "scale": _number(raw.get("scale", spec["defaults"]["scale"]), *ranges["scale"], "background.scale"),
                "brightness": brightness}
    if kind == "solid":
        colour = raw.get("colour")
        if isinstance(colour, dict):
            sides = {side: _colour(colour.get(side), f"background.colour.{side}") for side in SCHEMES}
        else:
            one = _colour(colour, "background.colour")
            sides = {side: one for side in SCHEMES}
        return {"kind": "solid", "colour": sides, "brightness": brightness}
    # A photo: its settings travel only with its picture; without one the receiver keeps its own wallpaper.
    if not has_picture:
        return {"kind": "photo"}
    dim = raw.get("dim", spec["defaults"]["dim"])
    sides = dim if isinstance(dim, dict) else {side: dim for side in SCHEMES}
    blur = raw.get("blur", spec["defaults"]["blur"])
    if isinstance(blur, float) and blur.is_integer():
        blur = int(blur)
    if isinstance(blur, bool) or not isinstance(blur, int):
        raise Refused("damaged", "background.blur")
    return {"kind": "photo",
            "dim": {side: _number(sides.get(side, spec["defaults"]["dim"][side]), *ranges["dim"],
                                  f"background.dim.{side}") for side in SCHEMES},
            "blur": int(_number(blur, *ranges["blur"], "background.blur"))}


def _type_in(model, raw):
    if not isinstance(raw, dict):
        raise Refused("damaged", "type")
    scale = model.tokens["type-scale"]
    out = {"message": _number(raw.get("message", TYPE_DEFAULTS["message"]), scale["message"]["min"],
                              scale["message"]["max"], "type.message")}
    if "interface" in raw:
        out["interface"] = _number(raw["interface"], scale["interface"]["min"], scale["interface"]["max"],
                                   "type.interface")
    out["weight"] = _name(raw.get("weight", TYPE_DEFAULTS["weight"]), WEIGHTS, "type.weight")
    out["spacing"] = _name(raw.get("spacing", TYPE_DEFAULTS["spacing"]), SPACINGS, "type.spacing")
    families = raw.get("families", TYPE_DEFAULTS["families"])
    if not isinstance(families, dict):
        raise Refused("damaged", "type.families")
    out["families"] = {script: _name(families.get(script, TYPE_DEFAULTS["families"][script]), choices,
                                     f"type.families.{script}") for script, choices in FAMILIES.items()}
    return out


def look_in(model, obj, has_picture):
    """A look read from what a file or a link gives (already parsed): the portable keys of their types and in their
    ranges; every other key passed over, "chats" and any derived colour among them; a key left out at its default,
    density and type.interface left out as they are (the device keeps its own)."""
    if not isinstance(obj, dict):
        raise Refused("not_appearance")
    look = {"mode": _name(obj.get("mode", DEFAULTS["mode"]), MODES, "mode"),
            "theme": _name(obj.get("theme", DEFAULTS["theme"]), model.theme_ids() + ["custom"], "theme")}
    black = obj.get("black", DEFAULTS["black"])
    if not isinstance(black, bool):
        raise Refused("damaged", "black")
    look["black"] = black
    look["custom"] = _custom_in(model, obj.get("custom"))
    if look["theme"] == "custom" and look["custom"] is None:
        raise Refused("damaged", "custom")
    look["background"] = _background_in(model, obj.get("background", DEFAULTS["background"]), has_picture)
    if "density" in obj:
        look["density"] = _name(obj["density"], DENSITIES, "density")
    look["type"] = _type_in(model, obj.get("type", {}))
    return look


def _picture(model, raw):
    """The picture of a file: canonical padded standard base64 of a JPEG of at most backgrounds.photo.most-bytes;
    its size from the header (photo_too_large: every client decodes a JPEG at a smaller size, so none is refused for
    its size alone). The client decodes it and encodes it again the stage 3 way, which leaves no metadata."""
    if not isinstance(raw, str) or len(raw) % 4 or not BASE64.fullmatch(raw):
        raise Refused("photo", "base64")
    data = base64.b64decode(raw)
    if base64.b64encode(data).decode("ascii") != raw:
        raise Refused("photo", "base64")
    if len(data) > model.tokens["backgrounds"]["photo"]["most-bytes"]:
        raise Refused("photo", "bytes")
    size = jpeg_size(data)
    if size is None:
        raise Refused("photo", "jpeg")
    if derive.photo_too_large(model, size[0], size[1], decodes_smaller=True):
        raise Refused("photo", "pixels")
    return data


def jpeg_size(data):
    """The width and height of a JPEG from its first frame header (SOF0 to SOF15 but DHT, JPG and DAC), or None."""
    if data[:3] != b"\xff\xd8\xff":
        return None
    i = 2
    while i + 4 <= len(data):
        if data[i] != 0xFF:
            return None
        marker = data[i + 1]
        if marker in (0xD8, 0x01) or 0xD0 <= marker <= 0xD7:
            i += 2
            continue
        length = int.from_bytes(data[i + 2:i + 4], "big")
        if 0xC0 <= marker <= 0xCF and marker not in (0xC4, 0xC8, 0xCC):
            if i + 9 > len(data):
                return None
            height = int.from_bytes(data[i + 5:i + 7], "big")
            width = int.from_bytes(data[i + 7:i + 9], "big")
            return (width, height) if width and height else None
        if marker in (0xDA, 0xD9) or length < 2:
            return None
        i += 2 + length
    return None


def read_file(model, data):
    """A file read for the preview: {"ok": True, "look", "picture": bytes or None} or {"ok": False, "code",
    "detail"}. The size is capped before anything is decoded, the nesting before anything is parsed."""
    try:
        if len(data) > limits(model)["file-max-bytes"]:
            raise Refused("too_large")
        obj = _parse_json(model, data)
        if not isinstance(obj, dict) or obj.get("format") != FORMAT:
            raise Refused("not_appearance")
        version = obj.get("version")
        if isinstance(version, bool) or not isinstance(version, int) or version < 1:
            raise Refused("damaged", "version")
        if version > APP_ONLY_VERSION:
            raise Refused("newer", "version")
        picture = _picture(model, obj["picture"]) if "picture" in obj else None
        look = look_in(model, obj, picture is not None)
        if picture is not None and look["background"]["kind"] != "photo":
            picture = None
        return {"ok": True, "look": look, "picture": picture}
    except Refused as refused:
        return {"ok": False, "code": refused.code, "detail": refused.detail}


def _kind_and_body(text):
    """The kind letter and the body of a link that docs/LINKS.md §4 took apart up to its check (web or scheme
    form)."""
    s = text.strip(links.ASCII_WHITESPACE)
    scheme, rest = s.split(":", 1)
    rest = rest[2:]
    if scheme.lower() == "https":
        end = links._first_of(rest, "/?#")
        path_and_more = rest[end:]
        return path_and_more[1], path_and_more.split("#", 1)[1]
    end = links._first_of(rest, "/?#")
    return rest[:end].lower(), rest[end + 1:]


def link_payload(model, text):
    """The first half of read_link, which needs nothing of the look: the envelope and its check by docs/LINKS.md, then
    kind "a" version 1 with one field, canonical unpadded base64url of at most exchange.link-payload-max-bytes. The
    bytes of the look, or the refusal read_link gives for the link. The invitation page reads a link this far
    (docs/LINKS.md 11.2, web/assets/link.js readAppearanceLink): the look itself is the app's to read."""
    parsed = links.parse_link(text)
    if parsed.get("ok"):
        return {"ok": False, "code": "not_appearance", "detail": parsed["kind"]}
    if parsed.get("code") != "unsupported_kind":
        return {"ok": False, "code": parsed.get("code"), "detail": parsed.get("detail")}
    kind, body = _kind_and_body(text)
    if kind != LINK_KIND:
        return {"ok": False, "code": "unsupported_kind", "detail": None}
    segments = body.split(".")
    if int(segments[0]) > LINK_VERSION:
        return {"ok": False, "code": "unsupported_version", "detail": None}
    fields = segments[1:-1]
    if len(fields) != 1 or not BASE64URL.fullmatch(fields[0]) or len(fields[0]) % 4 == 1:
        return {"ok": False, "code": "damaged", "detail": "payload"}
    payload = fields[0]
    data = base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4))
    if base64.urlsafe_b64encode(data).decode("ascii").rstrip("=") != payload:
        return {"ok": False, "code": "damaged", "detail": "payload"}
    if len(data) > limits(model)["link-payload-max-bytes"]:
        return {"ok": False, "code": "damaged", "detail": "payload"}
    return {"ok": True, "payload": data}


def read_link(model, text):
    """A link read for the preview: the envelope and its check by docs/LINKS.md, then kind "a" version 1: one field,
    canonical unpadded base64url of at most exchange.link-payload-max-bytes (link_payload), strict UTF-8 JSON, the
    look. A refusal of the envelope keeps the code of LINKS (damaged, unsupported_version, not_khandaq ...); a look
    refused for its content is damaged or newer, said with the words of LINKS 4.1 (damaged, update)."""
    first = link_payload(model, text)
    if not first["ok"]:
        return first
    try:
        obj = _parse_json(model, first["payload"])
        if not isinstance(obj, dict):
            raise Refused("damaged", "payload")
        look = look_in(model, obj, has_picture=False)
        return {"ok": True, "look": look, "picture": None}
    except Refused as refused:
        return {"ok": False, "code": refused.code, "detail": refused.detail}


# ---- applying -------------------------------------------------------------------------------------------------

def apply_look(model, document, look, photo_id=None, samples=None):
    """What Apply writes: the device's document with the look's portable keys in place of its own (the look as a
    whole), and kept as they were: "chats" (the per-chat map never travels), every key this version does not know,
    density and type.interface where the look leaves them out, the wallpaper of every chat where the look's photo
    did not travel ({"kind": "photo"} without a picture). A photo that did travel is written by the client the
    stage 3 way under a new id (photo_id) with its samples taken again (samples)."""
    doc = json.loads(json.dumps(document if isinstance(document, dict) else {}))
    doc["format"], doc["version"] = FORMAT, VERSION
    for key in ("mode", "theme", "black"):
        doc[key] = look[key]
    if look["custom"] is None:
        doc.pop("custom", None)
    else:
        doc["custom"] = look["custom"]
    background = look["background"]
    if background["kind"] == "photo" and "dim" not in background:
        pass
    elif background["kind"] == "photo":
        if photo_id is None:
            raise ValueError("a photo that travelled is written under a new id")
        doc["background"] = derive.write_entry(doc.get("background"), {
            "kind": "photo", "photo": photo_id, "dim": background["dim"], "blur": background["blur"],
            "samples": list(samples or [])})
    else:
        doc["background"] = derive.write_entry(doc.get("background"), background)
    if "density" in look:
        doc["density"] = look["density"]
    stored_type = doc.get("type") if isinstance(doc.get("type"), dict) else {}
    new_type = {key: value for key, value in stored_type.items()
                if key not in ("message", "interface", "weight", "spacing", "families")}
    if "interface" in stored_type:
        new_type["interface"] = stored_type["interface"]
    new_type.update(look["type"])
    doc["type"] = new_type
    return doc


def _main(argv):
    if len(argv) == 3 and argv[1] == "--show":
        model = derive.Model.load()
        target = argv[2]
        if target.lower().startswith(("https:", "khandaq:")):
            out = read_link(model, target)
        else:
            out = read_file(model, Path(target).read_bytes())
        if out.get("picture") is not None:
            out = dict(out, picture=f"{len(out['picture'])} bytes")
        print(json.dumps(out, indent=2, ensure_ascii=False))
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(_main(sys.argv))
