#!/usr/bin/env python3
"""The shared test vectors of the line under the name of a chat in the list of chats (task 54, docs/CHATLIST-LINE.md):
which words of a message the line shows, and when it has none to show; as a reference implementation, the cases, and
line_vectors.json, which the tests of the clients read.

    python3 -I build_line_vectors.py [--check] [FILE]     FILE: line_vectors.json next to this script

"noWords" holds the code points that are no words (rule 2): White_Space, Default_Ignorable_Code_Point and U+2800, of
Unicode 15.1, as the tables of tools/names hold them (gen_name_tables.py writes those from the Unicode Character
Database); the blank of the emoji rules (tools/emoji/emoji_reference.py BLANK) is among them. "joining" holds those of
them that join the code point before them, "direction" the marks and controls of direction that stay at the ends
(rule 4). "lineBreaks" holds the line breaks (rule 1). Each case of "line" is a text as a client draws it and the line
its row shows: null when the text has no words, and the row then says what the message is, or "Message" (rule 3). The
texts are written with escapes, as most of them cannot be seen.
"""
import importlib.util
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]


def _module(name, path):
    spec = importlib.util.spec_from_file_location(name, ROOT / path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


NAMES = _module("name_vectors_check", "tools/names/name_vectors_check.py")
EMOJI = _module("emoji_reference", "tools/emoji/emoji_reference.py")

UNICODE = NAMES.UNICODE_VERSION
BRAILLE_BLANK = 0x2800
# Rule 1: CR LF is one line break.
LINE_BREAKS = (0x000A, 0x000D, 0x0085, 0x2028, 0x2029)
# Rule 4: the members of the set that join the code point before them, as Unicode's grapheme clusters take them
# (Grapheme_Cluster_Break Extend or ZWJ): the combining grapheme joiner, the inherent vowels of Khmer, the free
# variation selectors of Mongolian, the zero width non-joiner and joiner, the variation selectors and the tags.
JOINING = ((0x034F, 0x034F), (0x17B4, 0x17B5), (0x180B, 0x180D), (0x180F, 0x180F), (0x200C, 0x200D),
           (0xFE00, 0xFE0F), (0xE0020, 0xE007F), (0xE0100, 0xE01EF))
# Rule 4: the members of the set that stay at the ends, in their order, as they set the direction of the line: the
# Arabic letter mark, the left-to-right and right-to-left marks, the embeddings and overrides, and the isolates.
DIRECTION = ((0x061C, 0x061C), (0x200E, 0x200F), (0x202A, 0x202E), (0x2066, 0x2069))


def _ranges(points):
    out = []
    for point in sorted(points):
        if out and point == out[-1][1] + 1:
            out[-1][1] = point
        else:
            out.append([point, point])
    return out


def _points(ranges):
    return {point for start, end in ranges for point in range(start, end + 1)}


NO_WORDS = frozenset(_points(NAMES.WHITE_SPACE_RANGES) | _points(NAMES.DEFAULT_IGNORABLE_RANGES) | {BRAILLE_BLANK})
JOINS = frozenset(_points(JOINING))
DIRECTS = frozenset(_points(DIRECTION))
assert EMOJI.BLANK <= NO_WORDS, "the blank of the emoji rules is no words"
assert JOINS <= NO_WORDS, "a joining code point is no words"
assert DIRECTS <= NO_WORDS, "a mark of direction is no words"
assert not JOINS & DIRECTS, "no code point both joins and sets a direction"
assert set(LINE_BREAKS) <= NO_WORDS, "a line break is no words"


def line(text):
    """The line of `text` (rules 1 to 4), None when it has no words."""
    points = []
    previous = None
    for char in text:
        point = ord(char)
        if point == 0x000A and previous == 0x000D:
            previous = point
            continue
        previous = point
        points.append(0x0020 if point in LINE_BREAKS else point)
    shown = [index for index, point in enumerate(points) if point not in NO_WORDS]
    if not shown:
        return None
    first, end = shown[0], shown[-1] + 1
    while end < len(points) and points[end] in JOINS:
        end += 1
    head = [point for point in points[:first] if point in DIRECTS]
    tail = [point for point in points[end:] if point in DIRECTS]
    return "".join(chr(point) for point in head + points[first:end] + tail)


HEART = "\u2764\ufe0f"
SCOTLAND = "\U0001F3F4\U000E0067\U000E0062\U000E0073\U000E0063\U000E0074\U000E007F"
FAMILY = "\U0001F468\u200d\U0001F469\u200d\U0001F467"
KEYCAP = "1\ufe0f\u20e3"

CASES = [
    ("words", "See you at one", "See you at one"),
    ("nothing", "", None),
    ("spaces", "   ", None),
    ("the Hangul filler", "\u3164", None),
    ("the blank of Braille", "\u2800", None),
    ("the other fillers of Hangul", "\u115f\u1160\uffa0", None),
    ("the zero width ones, the word joiner, the no-break spaces",
     "\u200b\u200c\u200d\u2060\ufeff\u00a0\u202f\u2007", None),
    ("the soft hyphen, the joiner of graphemes, the Arabic letter mark, the Mongolian vowel separator",
     "\u00ad\u034f\u061c\u180e", None),
    ("the marks and the embeddings of direction", "\u200e\u200f\u202a\u202e\u2066\u2069", None),
    ("a variation selector alone", "\ufe0f", None),
    ("tags alone", "\U000E0041\U000E007F", None),
    ("line breaks alone", "\r\n\u2028\u2029\u0085\n", None),
    ("tabs, the ideographic space and the Ogham one", "\t\u3000\u1680", None),
    ("fillers around the words go", "\u3164See you\u3164", "See you"),
    ("blanks of Braille before the words go", "\u2800\u2800 Hi", "Hi"),
    ("a line break is a space", "See you\nat one", "See you at one"),
    ("CR LF is one line break", "See you\r\nat one", "See you at one"),
    ("CR alone is a line break", "See you\rat one", "See you at one"),
    ("the separators of lines and paragraphs and the next line",
     "one\u2028two\u2029three\u0085four", "one two three four"),
    ("line breaks before the words go", "\n\nSalam", "Salam"),
    ("line breaks after the words go", "Salam\n\n", "Salam"),
    ("two line breaks between words are two spaces", "one\n\ntwo", "one  two"),
    ("what stands between the words stays", "a\u3164b\u00a0\u00a0c\u200bd", "a\u3164b\u00a0\u00a0c\u200bd"),
    ("a tab between the words stays", "a\tb", "a\tb"),
    ("the selector of an emoji at the end stays", "I " + HEART, "I " + HEART),
    ("a space after it goes, its selector stays", "I " + HEART + "\u200b ", "I " + HEART),
    ("a mark of direction after the selector stays, the space after it goes", "I " + HEART + "\u200f ",
     "I " + HEART + "\u200f"),
    ("the tags of a flag at the end stay", "Go " + SCOTLAND, "Go " + SCOTLAND),
    ("a family joined by ZWJ stays whole", FAMILY, FAMILY),
    ("a keycap stays whole", KEYCAP, KEYCAP),
    ("a selector before the first word goes", "\ufe0fSalam", "Salam"),
    ("a joiner right after the last word stays, as it joins it", "\u200dSalam\u200d", "Salam\u200d"),
    ("a joiner after a zero width space joins nothing", "Salam\u200b\u200d", "Salam"),
    ("a mark of direction after a joiner of the last word stays after it", "Salam\u200d\u200f", "Salam\u200d\u200f"),
    ("a free variation selector of Mongolian joins its letter", "\u182d\u180b", "\u182d\u180b"),
    ("the mark of direction after Arabic stays", "\u0645\u0631\u062d\u0628\u0627\u200f",
     "\u0645\u0631\u062d\u0628\u0627\u200f"),
    ("the embedding around Hebrew stays", "\u202b\u05e9\u05dc\u05d5\u05dd\u202c",
     "\u202b\u05e9\u05dc\u05d5\u05dd\u202c"),
    ("a mark of direction stays and the filler after it goes", "\u200f\u3164Salam", "\u200fSalam"),
    ("an isolate opened at the start and closed further on stays whole, the space before it goes",
     "\u3000\u2068\u0645\u0631\u062d\u0628\u0627\u2069 to all", "\u2068\u0645\u0631\u062d\u0628\u0627\u2069 to all"),
    ("marks of direction at both ends stay in their order, what is between them and the words goes",
     "\u200f\u2800\u202b Salam\u3164\u202c\u200e\n", "\u200f\u202bSalam\u202c\u200e"),
    ("a filler of Hangul between two words stays", "See\u3164you", "See\u3164you"),
    ("emoji alone are words", "\U0001F44D\U0001F3FD", "\U0001F44D\U0001F3FD"),
]


def build():
    for name, text, expect in CASES:
        got = line(text)
        if got != expect:
            sys.exit("case %r: the reference says %r, the case %r" % (name, got, expect))
    return {
        "contract": "docs/CHATLIST-LINE.md",
        "version": 1,
        "unicode": UNICODE,
        "lineBreaks": list(LINE_BREAKS),
        "noWords": _ranges(NO_WORDS),
        "joining": _ranges(JOINS),
        "direction": _ranges(DIRECTS),
        "line": [{"name": name, "text": text, "line": expect} for name, text, expect in CASES],
    }


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "line_vectors.json"
    text = json.dumps(build(), ensure_ascii=True, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            sys.exit("%s: not as made; run build_line_vectors.py" % path)
        print("%s: as made" % path)
        return
    path.write_text(text, encoding="utf-8", newline="\n")
    print("%s: written" % path)


if __name__ == "__main__":
    main(sys.argv)
