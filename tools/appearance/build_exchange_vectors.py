"""Writes tools/appearance/exchange_vectors.json, the vectors of export and import of the appearance (task 16, stage
5; design/DESIGN.md "Export and import, in detail"; tools/appearance/exchange.py the reference). --check compares
without writing; design/check.sh runs it.

What a client's port must give, exactly:

- "numbers": number_text of each value (the numbers of a compact look).
- "exports": from a stored document (and whether the person includes the photo), the look of the file and of the
  link, the link itself (character for character: the compact JSON in its order, base64url, the check of
  docs/LINKS.md) and whether it is shown as a QR code. A client's own file of that look must read back to the same
  look (its bytes need not match).
- "files": what reading a file gives: the look and whether a picture came with it, or the refusal's code. An input
  is "utf8" text or "base64" bytes; "pad_spaces" appends that many spaces; "picture_bytes" puts into the key
  "picture" the base64 of the clean JPEG of "jpegs" followed by zero bytes up to that many bytes.
- "links": what reading a link gives: the look, or the code of docs/LINKS.md or of the look.
- "applies": what Apply writes into the device's document.
- "qr": whether a link of that many characters is shown as a QR code.
- "jpeg_sizes": the width and height a JPEG's frame header gives, or null.
- "jpegs": the pictures the cases use, base64.
- "app": the seeds of the whole app (task 56, bars and screens) in "exports", "files" and "applies", read as above;
  an export gives "file_version" too, the version of its file (exchange.file_version: 2 when its theme is custom and
  its custom holds bars and screens only). A client reads them once it knows those seeds; before, it passes them over as any unknown key,
  and refuses a file of version 2 as newer.
"""

import base64
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE))

import derive  # noqa: E402
import exchange  # noqa: E402
from build_theme_vectors import PHOTO_JPEGS  # noqa: E402

OUT = HERE / "exchange_vectors.json"
KEY = "A1B2C3D4" * 8
JPEGS = dict(PHOTO_JPEGS)
CLEAN, EXIF = JPEGS["clean"], JPEGS["exif, icc and a comment"]

PATTERN_DOC = {"mode": "dark", "theme": "sand", "black": True,
               "background": {"kind": "pattern", "pattern": "khatam", "intensity": 0.35, "scale": 1.25,
                              "brightness": -0.06},
               "density": "compact",
               "type": {"message": 1.1, "interface": 1.05, "weight": "heavier", "spacing": "relaxed",
                        "families": {"latin": "system", "arabic": "naskh"}},
               "chats": {KEY: {"kind": "gradient", "gradient": "radial"}}, "later": {"x": 1}}
CUSTOM_ONE = {"theme": "custom", "custom": {"base": "rose", "accent": "#2A6FDB", "ground": "#F4EFE6"},
              "background": {"kind": "gradient", "gradient": "radial", "brightness": 0.04}, "density": "regular"}
CUSTOM_SIDES = {"theme": "custom",
                "custom": {"base": "contrast",
                           "light": {"accent": "#123456", "bubble-own": "#d9efea", "bubble-other": "#ffffff",
                                     "ground": "#f2f3f5"},
                           "dark": {"accent": "#6699cc", "bubble-own": "#163836", "bubble-other": "#1c222a",
                                    "ground": "#0d1014"}},
                "black": True, "mode": "light",
                "background": {"kind": "pattern", "pattern": "dunes", "intensity": 0.45, "scale": 0.8,
                               "brightness": 0.1},
                "density": "regular",
                "type": {"message": 1.75, "interface": 1.45, "weight": "heavier", "spacing": "compact",
                         "families": {"latin": "system", "arabic": "system"}}}
PHOTO_DOC = {"theme": "emerald", "background": {"kind": "photo", "photo": "0123456789abcdef",
                                                "dim": {"light": 0.1, "dark": 0.45}, "blur": 12,
                                                "samples": ["#101418", "#f4f0e8"]},
             "density": "compact", "type": {"message": 1.0}}
GARBAGE_DOC = {"mode": "sideways", "theme": "neon", "black": "yes", "custom": "pink",
               "background": {"kind": "pattern", "pattern": "stars"}, "density": "tiny",
               "type": {"message": 9, "weight": 700, "spacing": None, "families": {"arabic": "kufi"}},
               "palette": {"accent": "#ff0000"}}

EXPORTS = [
    ("an empty document", {}, False),
    ("an authored theme, a pattern, every text setting; the per-chat map and an unknown key stay home",
     PATTERN_DOC, False),
    ("a person's colours, one set for both sides", CUSTOM_ONE, False),
    ("a person's colours per side, everything set: too long for a code", CUSTOM_SIDES, False),
    ("a photo, not included: the receiver keeps its wallpaper", PHOTO_DOC, False),
    ("a photo, included: its settings travel in the file, never in the link", PHOTO_DOC, True),
    ("a desktop document: no type.interface, so none travels", {"theme": "ink", "density": "compact",
                                                                  "type": {"message": 1.2}}, False),
    ("values a stored document may hold, read as the device reads them", GARBAGE_DOC, False),
    ("sizes between the steps snap to them", {"type": {"message": 1.03, "interface": 0.97}}, False),
]


def _file(obj):
    return {"utf8": json.dumps(obj, indent=2)}


GOOD_FILE = {"format": "khandaq-appearance", "version": 1, "mode": "light", "theme": "ink", "black": False,
             "custom": None, "background": {"kind": "gradient", "gradient": "linear", "brightness": -0.02},
             "density": "regular",
             "type": {"message": 1.25, "interface": 1.1, "weight": "regular", "spacing": "normal",
                      "families": {"latin": "plex", "arabic": "naskh"}}}


def _with(**changes):
    out = json.loads(json.dumps(GOOD_FILE))
    for key, value in changes.items():
        if value is _DROP:
            out.pop(key, None)
        else:
            out[key] = value
    return out


_DROP = object()
PHOTO_FILE = _with(background={"kind": "photo", "dim": {"light": 0.05, "dark": 0.4}, "blur": 6}, picture=CLEAN)

FILES = [
    ("a full look", _file(GOOD_FILE)),
    ("the format and version only: every key at its default, density and interface kept",
     _file({"format": "khandaq-appearance", "version": 1})),
    ("a photo with its picture", _file(PHOTO_FILE)),
    ("a picture with EXIF: taken, and encoded again on the device, which leaves no metadata",
     _file(_with(background={"kind": "photo", "blur": 0}, picture=EXIF))),
    ("a photo without its picture: the device keeps its own wallpaper",
     _file(_with(background={"kind": "photo", "dim": 0.3, "blur": 2}))),
    ("a picture beside a wallpaper that is not a photo is passed over",
     _file(_with(picture=CLEAN))),
    ("unknown keys, the per-chat map and derived colours are passed over",
     _file(_with(chats={KEY: {"kind": "none"}}, palette={"accent": "#ff0000"}, later=[1, 2]))),
    ("of two equal keys the last wins", {"utf8": '{"format":"khandaq-appearance","version":1,"theme":"rose",'
                                                 '"theme":"emerald"}'}),
    ("a person's colours per side", _file(_with(theme="custom", custom=CUSTOM_SIDES["custom"]))),
    ("a solid colour per side", _file(_with(background={"kind": "solid", "colour": {"light": "#F4E9DC",
                                                                                     "dark": "#1E2622"}}))),
    ("too large: refused before it is decoded", dict(_file(GOOD_FILE), pad_spaces=2162688)),
    ("not JSON", {"utf8": "theme = air"}),
    ("not an object", {"utf8": "[1, 2]"}),
    ("another format", _file(_with(format="khandaq-profile"))),
    ("no format", _file(_with(format=_DROP))),
    ("invalid UTF-8", {"base64": base64.b64encode(b'{"format":"khandaq-appearance","version":1,"x":"\xff"}')
                       .decode("ascii")}),
    ("a byte order mark", {"base64": base64.b64encode("\ufeff".encode("utf-8") +
                                                      b'{"format":"khandaq-appearance","version":1}')
                           .decode("ascii")}),
    ("NaN", {"utf8": '{"format":"khandaq-appearance","version":1,"type":{"message":NaN}}'}),
    ("nested too deep, refused before it is parsed",
     {"utf8": '{"format":"khandaq-appearance","version":1,"x":[[[[[[1]]]]]]}'}),
    # Strict JSON as json.loads reads it (DESIGN.md "Export and import, in detail", step 2): a client whose parser
    # reads one of these otherwise reads with a small reader of its own.
    ("of two equal keys the last wins: a refusal of the first is passed over",
     {"utf8": '{"format":"khandaq-profile","format":"khandaq-appearance","version":1}'}),
    ("of two equal keys the last wins: a refusal of the last holds",
     {"utf8": '{"format":"khandaq-appearance","version":1,"version":"1"}'}),
    ("a version written with a point", _file(_with(version=1.0))),
    ("a version written with an exponent", {"utf8": '{"format":"khandaq-appearance","version":1e0}'}),
    ("a version of twenty digits", {"utf8": '{"format":"khandaq-appearance","version":100000000000000000000}'}),
    ("a whole blur written with a point", _file(_with(background={"kind": "photo", "blur": 6.0}, picture=CLEAN))),
    ("a blur that is not whole", _file(_with(background={"kind": "photo", "blur": 6.5}, picture=CLEAN))),
    ("a message size written with an exponent",
     {"utf8": '{"format":"khandaq-appearance","version":1,"type":{"message":125E-2}}'}),
    ("a number beyond a double where a value is read",
     {"utf8": '{"format":"khandaq-appearance","version":1,"type":{"message":1e999}}'}),
    ("a number beyond a double in a key passed over",
     {"utf8": '{"format":"khandaq-appearance","version":1,"later":1e999}'}),
    ("Infinity", {"utf8": '{"format":"khandaq-appearance","version":1,"type":{"message":Infinity}}'}),
    ("NaN in a key passed over", {"utf8": '{"format":"khandaq-appearance","version":1,"later":NaN}'}),
    ("a lone surrogate escaped in a name", {"utf8": '{"format":"khandaq-appearance","version":1,"theme":"\\ud800"}'}),
    ("a lone surrogate escaped in a key passed over",
     {"utf8": '{"format":"khandaq-appearance","version":1,"later":"\\udc00"}'}),
    ("a pair of surrogates escaped", {"utf8": '{"format":"khandaq-appearance","version":1,"later":"\\ud83d\\ude00"}'}),
    ("a surrogate encoded in UTF-8", {"base64": base64.b64encode(b'{"format":"khandaq-appearance","version":1,'
                                                                 b'"later":"\xed\xa0\x80"}').decode("ascii")}),
    ("a key written with an escape", {"utf8": '{"form\\u0061t":"khandaq-appearance","version":1}'}),
    ("JSON's white space around the object",
     {"utf8": ' \n\t{"format":"khandaq-appearance","version":1}\r\n'}),
    ("a vertical tab before the object", {"utf8": '\u000b{"format":"khandaq-appearance","version":1}'}),
    ("a no-break space before the object", {"utf8": ' {"format":"khandaq-appearance","version":1}'}),
    ("a control character in a string", {"utf8": '{"format":"khandaq-appearance","version":1,"later":"a\u0001b"}'}),
    ("a comma after the last key", {"utf8": '{"format":"khandaq-appearance","version":1,}'}),
    ("a number with a leading zero", {"utf8": '{"format":"khandaq-appearance","version":01}'}),
    ("text after the object", {"utf8": '{"format":"khandaq-appearance","version":1} x'}),
    ("an empty file", {"utf8": ""}),
    ("a version that is not a whole number", _file(_with(version="1"))),
    ("version 0", _file(_with(version=0))),
    ("a version from the future", _file(_with(version=3))),
    ("a mode that is not a string", _file(_with(mode=5))),
    ("black that is not true or false", _file(_with(black="yes"))),
    ("a colour that is not #rrggbb", _file(_with(theme="custom", custom={"accent": "blue"}))),
    ("a theme of a person's colours without them", _file(_with(theme="custom", custom=None))),
    ("an intensity out of its range", _file(_with(background={"kind": "pattern", "pattern": "dots",
                                                               "intensity": 1.5}))),
    ("a message size out of its range", _file(_with(type={"message": 3.0}))),
    ("a brightness that is a string", _file(_with(background={"kind": "gradient", "brightness": "0.1"}))),
    ("a wallpaper that is not an object", _file(_with(background="khatam"))),
    ("a theme this version does not have", _file(_with(theme="neon"))),
    ("a pattern this version does not have", _file(_with(background={"kind": "pattern", "pattern": "stars"}))),
    ("a kind of wallpaper this version does not have", _file(_with(background={"kind": "video"}))),
    ("a face this version does not have", _file(_with(type={"families": {"arabic": "kufi"}}))),
    ("a picture that is not base64", _file(_with(background={"kind": "photo"}, picture="not base64!"))),
    ("a picture in base64 that is not canonical",
     _file(_with(background={"kind": "photo"}, picture=CLEAN[:-2] + "=="))),
    ("a picture that is not a JPEG",
     _file(_with(background={"kind": "photo"}, picture=base64.b64encode(b"\x89PNG\r\n\x1a\n").decode("ascii")))),
    ("a picture above the photo's limit", dict(_file(_with(background={"kind": "photo"}, picture="")),
                                               picture_bytes=1572865)),
]


def _link_with(model, body_text, version=1):
    """A link of kind a around any payload text, with a right check (to reach the look's own refusals)."""
    payload = base64.urlsafe_b64encode(body_text.encode("utf-8")).decode("ascii").rstrip("=")
    before = f"{version}.{payload}"
    return f"https://khandaq.org/a#{before}.{exchange.links.link_check('a', before)}"


def link_cases(model):
    good = exchange.link_of(model, exchange.look_of(model, PATTERN_DOC))
    body = good.split("#", 1)[1]
    big = '{"theme":"air","x":"' + "a" * 1480 + '"}'
    return [
        ("a link this version makes", good),
        ("the app scheme form", f"khandaq://a/{body}"),
        ("a link of the defaults", exchange.link_of(model, exchange.look_of(model, {}))),
        ("a photo travels as kind photo: the device keeps its wallpaper",
         exchange.link_of(model, exchange.look_of(model, PHOTO_DOC, include_photo=True))),
        ("a check that does not match", good[:-6] + ("000000" if not good.endswith("000000") else "111111")),
        ("a version from the future (its check right)", _link_with(model, '{"theme":"air"}', version=2)),
        ("two fields", _link_with(model, '{"theme":"air"}').replace("#1.", "#1.AAAA.", 1)),
        ("a payload that is not canonical base64url", _fix_check("https://khandaq.org/a#1.eyJ0aGVtZSI6ImFpciJ9X")),
        ("a payload that is not an object", _link_with(model, "[1,2]")),
        ("a payload that is not JSON", _link_with(model, "theme=air")),
        ("a payload above its limit", _link_with(model, big)),
        ("a picture in a link is passed over: a link never holds one",
         _link_with(model, '{"theme":"air","background":{"kind":"photo","dim":0.2},"picture":"' + CLEAN[:40] + '"}')),
        ("a theme this version does not have", _link_with(model, '{"theme":"neon"}')),
        ("a value out of its range", _link_with(model, '{"type":{"message":0.5}}')),
        ("a person's link is not a look (the example of docs/LINKS.md)",
         "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A"
         ".0JjRgdCw.03F8C1"),
        ("another kind", "https://khandaq.org/x#1.ABC.1E297A"),
        ("another site", "https://example.com/a#1.e30.000000"),
    ]


def _fix_check(link):
    before = link.split("#", 1)[1]
    return f"{link}.{exchange.links.link_check('a', before)}"


PHOTO_LOOK_DOC = {"background": {"kind": "photo", "photo": "fedcba9876543210", "dim": 0.2},
                  "chats": {KEY: {"kind": "photo", "photo": "0123456789abcdef"}}, "density": "compact",
                  "type": {"message": 1.3, "interface": 1.2, "later": True}, "later": "kept"}


def apply_cases(model):
    full = exchange.read_file(model, json.dumps(GOOD_FILE).encode())["look"]
    bare = exchange.read_file(model, b'{"format":"khandaq-appearance","version":1}')["look"]
    kept_photo = exchange.read_file(model, json.dumps(_with(background={"kind": "photo"})).encode())["look"]
    photo = exchange.read_file(model, json.dumps(PHOTO_FILE).encode())["look"]
    custom = exchange.read_file(model, json.dumps(_with(theme="custom", custom=CUSTOM_SIDES["custom"])).encode())
    return [
        ("a full look replaces the look as a whole; the per-chat map and unknown keys stay", PHOTO_LOOK_DOC, full,
         None, None),
        ("a look at its defaults: density and the interface size kept", PHOTO_LOOK_DOC, bare, None, None),
        ("a photo that did not travel: the wallpaper of every chat kept", PHOTO_LOOK_DOC, kept_photo, None, None),
        ("a photo that travelled: written under a new id with its samples", PHOTO_LOOK_DOC, photo,
         "a1b2c3d4e5f60718", ["#101418", "#f4f0e8"]),
        ("a person's colours come in, another document's go", {"theme": "custom", "custom": {"accent": "#00ff00"}},
         custom["look"], None, None),
        ("an authored theme takes the person's colours away", {"theme": "custom", "custom": {"accent": "#00ff00"}},
         full, None, None),
    ]


# Task 56: the seeds of the whole app (bars and screens) travel beside the four of the conversation.
APP_SIDES = {"theme": "custom",
             "custom": {"base": "air",
                        "light": {"accent": "#2A6FDB", "bars": "#FFFFFF", "screens": "#fffcf7"},
                        "dark": {"bars": "#262626", "screens": "#1B1B1B", "glow": "#ffffff"}}}
APP_ONE = {"theme": "custom", "custom": {"base": "sand", "bars": "#ffffff", "later": 1}}
APP_EXPORTS = [
    ("bars and screens per side beside an accent; an unknown key of a side stays home", APP_SIDES, False),
    ("bars alone, one set for both sides", APP_ONE, False),
    ("an authored theme: the person's bars travel beside it, in a file of version 1", dict(APP_ONE, theme="sand"),
     False),
]
APP_FILES = [
    ("bars and screens per side", _file(_with(theme="custom", custom=APP_SIDES["custom"]))),
    ("bars alone in a file of version 2, as an exporter writes them",
     _file(_with(version=2, theme="custom", custom={"base": "rose", "bars": "#E8E0FF"}))),
    ("version 2 beside a seed of the conversation, which no exporter writes: read all the same",
     _file(_with(version=2, theme="custom", custom={"base": "rose", "accent": "#2a6fdb", "bars": "#E8E0FF"}))),
    ("bars alone in a file of version 1, which no exporter writes: read all the same",
     _file(_with(theme="custom", custom={"base": "rose", "bars": "#E8E0FF"}))),
    ("bars that are not #rrggbb", _file(_with(theme="custom", custom={"base": "rose", "bars": "white"}))),
    ("screens that are not a string", _file(_with(theme="custom", custom={"light": {"screens": 7}}))),
]


def app_apply_cases(model):
    sides = exchange.read_file(model, json.dumps(_with(theme="custom", custom=APP_SIDES["custom"])).encode())
    full = exchange.read_file(model, json.dumps(GOOD_FILE).encode())["look"]
    held = {"theme": "custom", "custom": {"base": "rose", "accent": "#00ff00", "bars": "#ffffff"}}
    return [
        ("bars and screens come in with the look, the device's own go", held, sides["look"], None, None),
        ("an authored theme takes the person's bars and screens away with the rest", held, full, None, None),
    ]


def jpeg_size_cases():
    sof = b"\xff\xd8\xff\xc0\x00\x11\x08" + (20000).to_bytes(2, "big") + (15000).to_bytes(2, "big") + b"\x03" + \
        b"\x01\x22\x00\x02\x11\x01\x03\x11\x01" + b"\xff\xd9"
    return [
        ("the clean picture", CLEAN),
        ("the picture with EXIF", EXIF),
        ("a frame header of 15000 by 20000 (never refused for its size: every client decodes a JPEG smaller)",
         base64.b64encode(sof).decode("ascii")),
        ("not a JPEG", base64.b64encode(b"\x89PNG\r\n\x1a\n").decode("ascii")),
        ("cut before its frame header", CLEAN[:24]),
    ]


def _input_bytes(model, spec):
    data = spec["utf8"].encode("utf-8") if "utf8" in spec else base64.b64decode(spec["base64"])
    if "picture_bytes" in spec:
        obj = json.loads(data)
        picture = base64.b64decode(CLEAN)
        picture += b"\x00" * (spec["picture_bytes"] - len(picture))
        obj["picture"] = base64.b64encode(picture).decode("ascii")
        data = json.dumps(obj, indent=2).encode("utf-8")
    if "pad_spaces" in spec:
        data += b" " * spec["pad_spaces"]
    return data


def _result(out):
    if not out["ok"]:
        return {"ok": False, "code": out["code"]}
    return {"ok": True, "look": out["look"], "picture": out["picture"] is not None}


def build(model):
    exports = []
    for name, document, include in EXPORTS:
        look = exchange.look_of(model, document, include)
        link = exchange.link_of(model, look)
        back = exchange.read_file(model, exchange.file_bytes(look, base64.b64decode(CLEAN) if include else None))
        assert back["ok"] and back["look"] == look, (name, back)
        from_link = exchange.read_link(model, link)
        assert from_link["ok"], (name, from_link)
        exports.append({"case": name, "document": document, "include_photo": include, "look": look,
                        "link": link, "link_look": from_link["look"],
                        "qr": exchange.qr_offered(model, link)})
    files = []
    for name, spec in FILES:
        files.append({"case": name, "input": spec,
                      **_result(exchange.read_file(model, _input_bytes(model, spec)))})
    links_out = [{"case": name, "input": text, **_result(exchange.read_link(model, text))}
                 for name, text in link_cases(model)]
    applies = [{"case": name, "document": document, "look": look, "photo_id": photo_id, "samples": samples,
                "written": exchange.apply_look(model, document, look, photo_id, samples)}
               for name, document, look, photo_id, samples in apply_cases(model)]
    limit = model.tokens["exchange"]["link-qr-max-chars"]
    app = {"exports": [], "files": [], "applies": []}
    for name, document, include in APP_EXPORTS:
        look = exchange.look_of(model, document, include)
        link = exchange.link_of(model, look)
        back = exchange.read_file(model, exchange.file_bytes(look))
        assert back["ok"] and back["look"] == look, (name, back)
        from_link = exchange.read_link(model, link)
        assert from_link["ok"], (name, from_link)
        app["exports"].append({"case": name, "document": document, "include_photo": include, "look": look,
                               "file_version": exchange.file_version(look),
                               "link": link, "link_look": from_link["look"],
                               "qr": exchange.qr_offered(model, link)})
    for name, spec in APP_FILES:
        app["files"].append({"case": name, "input": spec,
                             **_result(exchange.read_file(model, _input_bytes(model, spec)))})
    app["applies"] = [{"case": name, "document": document, "look": look, "photo_id": photo_id, "samples": samples,
                       "written": exchange.apply_look(model, document, look, photo_id, samples)}
                      for name, document, look, photo_id, samples in app_apply_cases(model)]
    return {
        "how_to_read": __doc__,
        "limits": model.tokens["exchange"],
        "numbers": [{"value": v, "text": exchange.number_text(v)}
                    for v in (1, 1.0, 0.5, 1.05, -0.04, -0.0, 0.0, 1.25, 0.35, 24, 0.1 + 0.2, 1.4999999)],
        "exports": exports,
        "files": files,
        "links": links_out,
        "applies": applies,
        "qr": [{"chars": n, "offered": exchange.qr_offered(model, "x" * n)} for n in (limit - 1, limit, limit + 1)],
        "jpeg_sizes": [{"case": name, "base64": data,
                        "size": (lambda s: list(s) if s else None)(exchange.jpeg_size(base64.b64decode(data)))}
                       for name, data in jpeg_size_cases()],
        "jpegs": {"clean": CLEAN, "exif": EXIF},
        "app": app,
    }


def main():
    model = derive.Model.load()
    text = json.dumps(build(model), indent=1, ensure_ascii=False) + "\n"
    if "--check" in sys.argv[1:]:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            print("exchange_vectors.json: out of date; run tools/appearance/build_exchange_vectors.py",
                  file=sys.stderr)
            return 1
        print("exchange_vectors.json: up to date")
        return 0
    OUT.write_text(text, encoding="utf-8")
    print(f"wrote {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
