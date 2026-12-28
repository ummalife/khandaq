#!/usr/bin/env python3
"""The shared test vectors of the box of a photo or a video alone in its bubble (docs/MEDIA-BOX.md, inbox #170 and #177
of 15.12.2026): how large the box is, how much of the picture it shows and how wide the caption under it is; as a
reference implementation, the cases, and media_box_vectors.json, which the tests of the clients read.

    python3 -I build_media_box_vectors.py [--check] [FILE]     FILE: media_box_vectors.json next to this script

A case is a photo or a video ("kind") as it shows, upright ("picture": its width and height in pixels; [0, 0] while its
shape is not known), with a box that may be at most "widest" wide (in the units of the client: dp, pt, the desktop's
pixels at the interface's scale): the widest its bubble may be less the bubble's two insets. What comes: "box", the
width and height of the box; "cut", the part of the picture the box shows, in the picture's pixels (x, y, width, height;
null for a picture of no known shape): all of it between 3:4 and 16:9, else its middle at the nearer of the two;
"bubble", how wide the bubble of the picture is; "caption", how wide the words of a caption under it may be.

Version 2 (redesign v2, 16.12.2026): the picture stands 4 in from the edges of its bubble with corners of 12, and a
caption 10 in from them, so a bubble is the box and 8, and a caption the box less 12 (288 under a box of 300). A client
that does not draw it yet is in "pending" with the fields of "expect" its tests leave out until it does.
"""
import json
import sys
from fractions import Fraction
from pathlib import Path

HERE = Path(__file__).resolve().parent

# Section 2: the box at most this wide and this high, in the shapes between these two (width over height).
WIDEST = 300
HIGHEST = 400
NARROWEST_SHAPE = Fraction(3, 4)
WIDEST_SHAPE = Fraction(16, 9)
# Section 2: a picture whose shape is not known yet takes the shape of its kind (docs/LARGE-FILES.md section 11.1).
UNKNOWN_SHAPE = {"photo": Fraction(4, 3), "video": Fraction(16, 9)}
# Section 4: the padding of a bubble on each side of the words of a text; version 1 put a caption under a picture
# between these.
PADDING = 12
# Section 4 (version 2): the picture stands this far in from each edge of its bubble, with corners of this radius, and
# the words of a caption under it this far in from each edge of the bubble.
INSET = 4
RADIUS = 12
CAPTION_INSET = 10
# The clients whose tests read these cases.
CLIENTS = ("android", "ios", "desktop")
# What each case expects.
EXPECT_FIELDS = ("box", "cut", "bubble", "caption")
# The fields of "expect" a client does not draw yet (version 2 before its stage of the redesign): its test leaves them
# out, and nothing else. A client takes its name out in the commit that brings them.
PENDING = {"desktop": ["bubble", "caption"]}


def round_half_up(value):
    """A Fraction to the nearest whole number, a half up, as every client rounds it: from the exact numbers, the
    picture's width and height or the box's, so that a box that lands on a half takes it up. A shape rounded first, as
    a float, may miss the half: 1200 by 894 is 223.5 high in its box, which takes 224."""
    return int((value * 2 + 1) // 2)


def shape_of(kind, width, height):
    """Section 2: the shape the box takes, width over height, clamped to [3:4, 16:9]; while it is not known, the shape
    of its kind."""
    if width <= 0 or height <= 0:
        return UNKNOWN_SHAPE[kind]
    return min(WIDEST_SHAPE, max(NARROWEST_SHAPE, Fraction(width, height)))


def box(kind, width, height, widest):
    """Sections 2 and 3: the box of a picture of that kind and size in a bubble at most `widest` wide."""
    shape = shape_of(kind, width, height)
    box_width = WIDEST
    box_height = round_half_up(Fraction(WIDEST) / shape)
    if box_height > HIGHEST:
        # Not reached with the shapes of section 2 (300 / (3/4) is 400): kept as the rule says it.
        box_height = HIGHEST
        box_width = round_half_up(HIGHEST * shape)
    if widest < box_width:
        # A narrower bubble takes the box down in proportion: its shape stays.
        box_height = round_half_up(Fraction(box_height * widest, box_width))
        box_width = widest
    return box_width, box_height


def cut(width, height):
    """Section 3: the part of the picture a box shows: all of a picture whose shape is between 3:4 and 16:9; of a wider
    one the middle at 16:9 (its sides go), of a taller one the middle at 3:4 (its top and its bottom go). By the shape,
    not by the box rounded to whole units: a picture of 16:9 shows whole in its box of 300 by 169."""
    if width <= 0 or height <= 0:
        return None
    shape = Fraction(width, height)
    if shape > WIDEST_SHAPE:
        shown = round_half_up(height * WIDEST_SHAPE)
        return [(width - shown) // 2, 0, shown, height]
    if shape < NARROWEST_SHAPE:
        shown = round_half_up(width / NARROWEST_SHAPE)
        return [0, (height - shown) // 2, width, shown]
    return [0, 0, width, height]


def case(name, width, height, widest, kind="photo"):
    box_width, box_height = box(kind, width, height, widest)
    return {
        "name": name,
        "kind": kind,
        "picture": [width, height],
        "widest": widest,
        "expect": {
            "box": [box_width, box_height],
            "cut": cut(width, height),
            "bubble": box_width + 2 * INSET,
            "caption": box_width + 2 * INSET - 2 * CAPTION_INSET,
        },
    }


def cases():
    return [
        case("a photo of a phone's camera, 3:4 upright", 3024, 4032, 320),
        case("the same photo held sideways, 4:3", 4032, 3024, 320),
        case("a square photo", 1080, 1080, 320),
        case("a picture of a phone's screen, 9:19.5: cut to 3:4, its middle", 1179, 2556, 320),
        case("a tall picture, 1:3", 600, 1800, 320),
        case("a video of a phone held upright, 9:16: cut to 3:4", 1080, 1920, 320, "video"),
        case("a video held sideways, 16:9: its own shape", 1920, 1080, 320, "video"),
        case("a panorama, 4:1: cut to 16:9, its middle", 8000, 2000, 320),
        case("a picture smaller than the box takes the box all the same", 64, 48, 320),
        case("a picture of an odd size, its box rounded half up", 1000, 1333, 320),
        case("a photo before its shape is known: 4:3", 0, 0, 320),
        case("a video before its shape is known: 16:9", 0, 0, 320, "video"),
        case("a bubble narrower than the box takes it down in proportion", 3024, 4032, 240),
        case("a panorama in a narrow bubble", 8000, 2000, 200),
        case("a bubble exactly as wide as the box", 1920, 1080, 300),
        case("a picture of exactly 16:9 at the widest shape", 1600, 900, 320),
        case("a picture of exactly 3:4 at the narrowest shape", 900, 1200, 320),
        case("a screenshot of a laptop, 16:10: its box 187.5 high, a half up", 2560, 1600, 320),
        case("a box 223.5 high, a half up from the picture's own width and height", 1200, 894, 320),
        case("a bubble that takes a box of 4:3 down to 118.5 high, a half up", 4032, 3024, 158),
    ]


def wrong_pending():
    """What in PENDING names no client or no field of "expect"."""
    for client, fields in PENDING.items():
        if client not in CLIENTS:
            yield "pending: unknown client %s" % client
        for field in fields:
            if field not in EXPECT_FIELDS:
                yield "pending: %s of %s is no field of expect" % (field, client)


def build():
    return {
        "contract": "docs/MEDIA-BOX.md",
        "version": 2,
        "widest": WIDEST,
        "highest": HIGHEST,
        "narrowestShape": [NARROWEST_SHAPE.numerator, NARROWEST_SHAPE.denominator],
        "unknownShape": {kind: [shape.numerator, shape.denominator] for kind, shape in UNKNOWN_SHAPE.items()},
        "widestShape": [WIDEST_SHAPE.numerator, WIDEST_SHAPE.denominator],
        "padding": PADDING,
        "inset": INSET,
        "radius": RADIUS,
        "captionInset": CAPTION_INSET,
        "pending": PENDING,
        "cases": cases(),
    }


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "media_box_vectors.json"
    wrong = list(wrong_pending())
    if wrong:
        sys.exit("\n".join(wrong))
    text = json.dumps(build(), ensure_ascii=False, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            sys.exit("%s: not as made; run build_media_box_vectors.py" % path)
        print("%s: as made, %d cases" % (path, len(build()["cases"])))
        return
    path.write_text(text, encoding="utf-8")
    print("%s: %d cases" % (path, len(build()["cases"])))


if __name__ == "__main__":
    main(sys.argv)
