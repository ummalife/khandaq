#!/usr/bin/env python3
"""The reference of the emoji rules (docs/DESIGN-emoji.md): which emoji Khandaq never offers or draws, and which ones
Hide emoji of living beings takes away. Every client ports these functions and tests them against emoji_vectors.json.

    python3 -I emoji_reference.py [--show TEXT] [--hide-living]   prints the units of TEXT, their class and what is drawn
    python3 -I emoji_reference.py --table                           prints every rule of emoji_rules.json as code points

The functions, in the words of the contract:

    units(text)              the emoji of a text, as (start, end) in code points
    bare(unit)               the unit without U+FE0E, U+FE0F and the skin tones
    classify(unit)           "removed", "living" or "shown"
    offered(item, hide)      whether a picker, the quick reactions or a reaction may offer the item
    drawn(text, hide)        the text as it is drawn: without each removed unit, and each living one while hide is on,
                             the spaces around a unit left out joined
    hidden_note(text, hide)  whether a message shows the line "Emoji hidden": something was there and nothing visible
                             is left of it once drawn
    typed(text)              the text as the composer keeps it and as it is sent, copied or forwarded: without its
                             removed units, nothing else changed
    quick_reactions(hide)    the quick reactions offered
"""
import json
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
RULES_FILE = HERE / "emoji_rules.json"

VS15 = 0xFE0E
VS16 = 0xFE0F
ZWJ = 0x200D
KEYCAP = 0x20E3

_HEX = re.compile(r"^[0-9A-F]{4,6}$")


def _hex_tokens(entry: str) -> list:
    """The code points written at the start of an entry; what follows them is for the reader."""
    tokens = []
    for token in entry.split():
        if _HEX.match(token):
            tokens.append(int(token, 16))
        elif ".." in token and all(_HEX.match(part) for part in token.split("..")):
            first, last = (int(part, 16) for part in token.split(".."))
            if last < first:
                raise ValueError("range %r runs backwards" % token)
            tokens.append((first, last))
        else:
            break
    if not tokens:
        raise ValueError("entry %r starts with no code point" % entry)
    return tokens


def code_points_of(entries: list) -> set:
    """The code points of a list of entries, each a code point or a range FIRST..LAST."""
    points = set()
    for entry in entries:
        tokens = _hex_tokens(entry)
        if len(tokens) != 1:
            raise ValueError("entry %r holds more than one code point or range" % entry)
        token = tokens[0]
        if isinstance(token, tuple):
            points.update(range(token[0], token[1] + 1))
        else:
            points.add(token)
    return points


def sequence_of(entry: str) -> str:
    """A sequence entry as text; ranges are not allowed in a sequence."""
    tokens = _hex_tokens(entry)
    if any(isinstance(token, tuple) for token in tokens) or len(tokens) < 2:
        raise ValueError("sequence %r must be two or more code points" % entry)
    return "".join(chr(point) for point in tokens)


def load_rules(path: Path = RULES_FILE) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


RULES = load_rules()
QUICK_REACTIONS = [sequence_of(entry) if " " in entry.strip() else chr(int(entry, 16))
                   for entry in RULES["quick_reactions"]]


def _union(groups: list, key: str, applied_only: bool) -> list:
    out = []
    for group in groups:
        if applied_only and not group["apply"]:
            continue
        out.extend(group[key])
    return out


LIVING_POINTS = frozenset(code_points_of(_union(RULES["living"], "code_points", False)))
LIVING_SEQUENCES = tuple(sequence_of(entry) for entry in _union(RULES["living"], "sequences", False))
REMOVED_POINTS = frozenset(code_points_of(_union(RULES["removed"], "code_points", True)))
REMOVED_SEQUENCES = tuple(sequence_of(entry) for entry in _union(RULES["removed"], "sequences", True))


def is_skin_tone(point: int) -> bool:
    return 0x1F3FB <= point <= 0x1F3FF


def is_tag(point: int) -> bool:
    return 0xE0020 <= point <= 0xE007F


def is_regional_indicator(point: int) -> bool:
    return 0x1F1E6 <= point <= 0x1F1FF


def is_extender(point: int) -> bool:
    """What follows an emoji inside its unit: the presentation selectors, the keycap mark, a skin tone, a tag."""
    return point in (VS15, VS16, KEYCAP) or is_skin_tone(point) or is_tag(point)


def is_member(point: int) -> bool:
    """A code point that starts a unit or follows a joiner in one: U+00A9 and U+00AE, the symbols and pictographs of the
    BMP that have an emoji form (U+203C to U+3299, without the combining marks for symbols U+20D0 to U+20FF), and
    U+1F000 to U+1FAFF without the skin tones and the regional indicators. The ranges of KhandaqJoinedEmoji and
    smileypack.cpp, with the two signs added so that every RGI emoji is one unit."""
    if point in (0x00A9, 0x00AE):
        return True
    if 0x203C <= point <= 0x3299:
        return not 0x20D0 <= point <= 0x20FF
    if 0x1F000 <= point <= 0x1FAFF:
        return not is_skin_tone(point) and not is_regional_indicator(point)
    return False


def is_keycap_base(point: int) -> bool:
    return ord("0") <= point <= ord("9") or point in (ord("#"), ord("*"))


def _skip_extenders(points: list, position: int) -> int:
    while position < len(points) and is_extender(points[position]):
        position += 1
    return position


def units(text: str) -> list:
    """The emoji units of a text as (start, end) in code points, in order and never overlapping.

    A unit is: two regional indicators (a flag), or one alone, with the extenders after them; a keycap (0-9, # or *,
    U+FE0E or U+FE0F if any, U+20E3); or a member, or a skin tone no emoji took, with its extenders, then as many times
    as they come a joiner and a member with its extenders. A joiner that is not followed by a member ends the unit
    before it."""
    points = [ord(char) for char in text]
    out = []
    position = 0
    while position < len(points):
        point = points[position]
        if is_regional_indicator(point):
            end = position + 1
            if end < len(points) and is_regional_indicator(points[end]):
                end += 1
            end = _skip_extenders(points, end)
            out.append((position, end))
            position = end
            continue
        if is_keycap_base(point):
            end = position + 1
            if end < len(points) and points[end] in (VS15, VS16):
                end += 1
            if end < len(points) and points[end] == KEYCAP:
                out.append((position, end + 1))
                position = end + 1
                continue
            position += 1
            continue
        if is_member(point) or is_skin_tone(point):
            end = _skip_extenders(points, position + 1)
            while end + 1 < len(points) and points[end] == ZWJ and is_member(points[end + 1]):
                end = _skip_extenders(points, end + 2)
            out.append((position, end))
            position = end
            continue
        position += 1
    return out


def bare(unit: str) -> str:
    """The unit without U+FE0E, U+FE0F and the skin tones: every spelling and every skin tone of an emoji is one."""
    return "".join(char for char in unit if ord(char) not in (VS15, VS16) and not is_skin_tone(ord(char)))


def classify(unit: str) -> str:
    """"removed" when the bare unit holds a removed code point or contains a removed sequence; else "living" when it
    holds a living code point or contains a living sequence; else "shown"."""
    plain = bare(unit)
    if any(ord(char) in REMOVED_POINTS for char in plain) or any(seq in plain for seq in REMOVED_SEQUENCES):
        return "removed"
    if any(ord(char) in LIVING_POINTS for char in plain) or any(seq in plain for seq in LIVING_SEQUENCES):
        return "living"
    return "shown"


def hidden(unit: str, hide_living: bool) -> bool:
    kind = classify(unit)
    return kind == "removed" or (hide_living and kind == "living")


def offered(item: str, hide_living: bool) -> bool:
    """Whether a picker, the quick reactions or a reaction of ours may offer or use the item: none of its units hidden.
    An item with no unit (text such as ":)") is offered."""
    return not any(hidden(item[start:end], hide_living) for start, end in units(item))


def _left_out(text: str, hide_living: bool, join_spaces: bool) -> str:
    out = ""
    position = 0
    for start, end in units(text):
        if not hidden(text[start:end], hide_living):
            continue
        out += text[position:start]
        position = end
        if not join_spaces:
            continue
        if (out == "" or out[-1] in (" ", "\n")) and position < len(text) and text[position] == " ":
            position += 1
        elif (position == len(text) or text[position] == "\n") and out.endswith(" "):
            out = out[:-1]
    return out + text[position:]


def drawn(text: str, hide_living: bool) -> str:
    """The text as it is drawn: each hidden unit is left out whole, with its extenders and joiners, and the spaces
    around it are joined: when a U+0020 comes right after it and a U+0020 or a line break right before it (or it
    starts the text), the space after it goes too; when it ends the text or a line and a U+0020 is right before it,
    that space goes. Everything else stays as it came."""
    return _left_out(text, hide_living, True)


# Unicode White_Space, and the invisible characters that are left when the units around them go: the zero width space,
# non-joiner and joiner, the word joiner, the presentation selectors and the zero width no-break space.
BLANK = frozenset([0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680]
                  + list(range(0x2000, 0x200E)) + [0x2028, 0x2029, 0x202F, 0x205F, 0x2060, 0x3000, VS15, VS16, 0xFEFF])


def is_blank(text: str) -> bool:
    return all(ord(char) in BLANK for char in text)


def hidden_note(text: str, hide_living: bool) -> bool:
    """Whether a message shows the line "Emoji hidden" in place of its text: the text had something visible, and
    nothing visible is left of it once drawn."""
    return not is_blank(text) and is_blank(drawn(text, hide_living))


def typed(text: str) -> str:
    """The text as the composer keeps it and as Khandaq sends, copies or forwards it: the removed units go, and
    nothing else changes, the spaces neither (the person may be typing the next word)."""
    return _left_out(text, False, False)


def quick_reactions(hide_living: bool) -> list:
    return [emoji for emoji in QUICK_REACTIONS if offered(emoji, hide_living)]


def _codes(text: str) -> str:
    return " ".join("%04X" % ord(char) for char in text)


def _print_table() -> None:
    for section in ("living", "removed"):
        for group in RULES[section]:
            state = "" if section == "living" else (" apply" if group["apply"] else " not applied")
            print("%s %s%s" % (section, group["id"], state))
            for point in sorted(code_points_of(group["code_points"])):
                print("  %04X %s" % (point, chr(point)))
            for entry in group["sequences"]:
                sequence = sequence_of(entry)
                print("  %s %s" % (_codes(sequence), sequence))


def main(argv: list) -> int:
    if "--table" in argv:
        _print_table()
        return 0
    if "--show" in argv:
        text = argv[argv.index("--show") + 1]
        hide_living = "--hide-living" in argv
        for start, end in units(text):
            unit = text[start:end]
            print("%d..%d  %-40s %s" % (start, end, _codes(unit), classify(unit)))
        print("drawn: %r%s" % (drawn(text, hide_living), "  (Emoji hidden)" if hidden_note(text, hide_living) else ""))
        print("typed: %r" % typed(text))
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
