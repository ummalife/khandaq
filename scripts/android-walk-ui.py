#!/usr/bin/env python3
"""What an Android screen says, read from a uiautomator dump, for a walk that drives a phone or an emulator over adb.

A walk taps by the words a person reads, and compares what each step brings. This reads the dump; adb stays with the
walk. Three commands:

    python3 scripts/android-walk-ui.py xy DUMP HOW TEXT [BELOW] [first|last]
        "X Y", the middle of the node to tap, or exit 1 when no node fits. HOW is exact, contains or start, held
        against the node's text and its content description, or id, its resource id without the package.
    python3 scripts/android-walk-ui.py words DUMP
        every node that says something, top to bottom, one a line: "y x resource-id words". For the log, when a tap
        finds nothing.
    python3 scripts/android-walk-ui.py verdict LOG
        what a walk's log adds up to: PASS, FAIL (n) or NOT COMPARED (n). Exit 0 only for PASS, 1 for FAIL, 3 for
        NOT COMPARED.

How xy picks the node:
- words match in any case: on Android 9 and 11 a dialog's buttons say EXPORT where the app says Export;
- a text field is never the one: what was typed into it is not a button;
- first, the default, takes the highest node that fits, last the lowest (the verb under a title of the same words);
  of two at the same height, the one on the left;
- start finds a button named only by its description: the tab "You, " and the name, by "You, ";
- a node with no area is never the one, nor a node above BELOW, in pixels from the top;
- in the dump the marks of the direction of text are dropped and the entities of XML read; TEXT is taken as it is.

The rule of a walk: it never writes PASS while one of its steps is NOT COMPARED. A step that could not compare what
it was there for (a tap that found nothing, a screen that did not come, an install that failed) is NOT COMPARED,
never ok. A step is a line of the log that starts, after an optional time, with "ok:", "FAIL:" or "NOT COMPARED:".
PASS needs one ok at least, no FAIL and no NOT COMPARED; a FAIL outweighs a NOT COMPARED; a log with no step is
NOT COMPARED.

A tap looked for three times, in a walk's shell, with P the serial of the device (the button Export, under a title
of the same word):

    for try in 1 2 3; do
        adb -s "$P" shell 'rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml' > /dev/null
        adb -s "$P" exec-out cat /sdcard/ui.xml > ui.xml
        xy=$(python3 scripts/android-walk-ui.py xy ui.xml exact Export last) && break; sleep 1
    done
    if [ -n "$xy" ]; then adb -s "$P" shell input tap $xy; else echo "NOT COMPARED: no Export to tap"; fi

Standard library only, Python 3.9 and later. Its tests: scripts/test_android_walk_ui.py.
"""
from __future__ import annotations

import html
import re
import sys
from typing import Iterator, Optional

# The marks of the direction of text that Android puts around a name or a word of the other direction.
BIDI = re.compile("[\u200e\u200f\u202a-\u202e\u2066-\u2069]")
NODE = re.compile(r"<node\b[^>]*>")
ATTRIBUTE = re.compile(r'([\w:.-]+)="([^"]*)"')
NUMBER = re.compile(r"-?\d+")
# A text field, by the end of the class the dump gives it: EditText and its kinds, and the fields that complete a word.
FIELDS = ("EditText", "AutoCompleteTextView")
HOWS = ("exact", "contains", "start", "id")
PICKS = ("first", "last")
# A step of a walk's log: at the start of its line, after an optional time, ok:, FAIL: or NOT COMPARED:.
STEP = re.compile(r"^[ \t]*(?:\d{1,2}:\d{2}(?::\d{2})?[ \t]+)?(ok|FAIL|NOT COMPARED):", re.M)
COMMANDS = ("xy", "words", "verdict")


def clean(raw: str) -> str:
    """A value of the dump as a person reads it: the entities read, the marks of direction dropped, the ends trimmed."""
    return BIDI.sub("", html.unescape(raw)).strip()


def fold(said: str) -> str:
    """Words to compare in any case."""
    return said.casefold()


def nodes(dump: str) -> Iterator[dict]:
    """Every node of the dump in the order of the file: its text, description, resource id, class and box."""
    for tag in NODE.finditer(dump):
        attributes = dict(ATTRIBUTE.findall(tag.group(0)))
        box = [int(number) for number in NUMBER.findall(attributes.get("bounds", ""))]
        yield {
            "text": clean(attributes.get("text", "")),
            "desc": clean(attributes.get("content-desc", "")),
            "id": attributes.get("resource-id", "").rsplit(":id/", 1)[-1],
            "class": attributes.get("class", "").rsplit(".", 1)[-1],
            "box": tuple(box) if len(box) == 4 else (0, 0, 0, 0),
        }


def fits(node: dict, how: str, text: str) -> bool:
    """Whether the node says TEXT as HOW asks: its text or description, in any case; or its resource id."""
    if how == "id":
        return node["id"] == text
    want = fold(text)
    said = [fold(node["text"]), fold(node["desc"])]
    if how == "exact":
        return want in said
    if how == "contains":
        return any(want in each for each in said)
    return any(each.startswith(want) for each in said)


def is_field(node: dict) -> bool:
    return node["class"].endswith(FIELDS)


def has_area(node: dict) -> bool:
    x1, y1, x2, y2 = node["box"]
    return x2 > x1 and y2 > y1


def find(dump: str, how: str, text: str, below: int = 0, pick: str = "first") -> Optional[dict]:
    """The node xy taps: of those that fit, never a text field nor one with no area or above BELOW, the highest (first)
    or the lowest (last), and of two at that height the one on the left. None when no node fits."""
    hits = [node for node in nodes(dump)
            if fits(node, how, text) and not is_field(node) and has_area(node) and node["box"][1] >= below]
    if not hits:
        return None
    hits.sort(key=lambda node: (node["box"][1], node["box"][0]))
    if pick == "first":
        return hits[0]
    lowest = hits[-1]["box"][1]
    return next(node for node in hits if node["box"][1] == lowest)


def middle(node: dict) -> str:
    x1, y1, x2, y2 = node["box"]
    return "%d %d" % ((x1 + x2) // 2, (y1 + y2) // 2)


def words(dump: str) -> list[str]:
    """Every node that says something, top to bottom and then left to right: y x resource-id words."""
    said = []
    for node in nodes(dump):
        text = node["text"] or node["desc"]
        if text:
            said.append((node["box"][1], node["box"][0], node["id"] or "-", text.replace("\n", " / ")[:160]))
    return ["%d %d %s %s" % row for row in sorted(said, key=lambda row: (row[0], row[1]))]


def verdict(log: str) -> tuple[str, int]:
    """What a walk's log adds up to, with its exit code: PASS 0, FAIL 1, NOT COMPARED 3."""
    count = {"ok": 0, "FAIL": 0, "NOT COMPARED": 0}
    for step in STEP.finditer(log):
        count[step.group(1)] += 1
    if count["FAIL"]:
        also = "; NOT COMPARED (%d)" % count["NOT COMPARED"] if count["NOT COMPARED"] else ""
        return "FAIL (%d)%s" % (count["FAIL"], also), 1
    if count["NOT COMPARED"]:
        return "NOT COMPARED (%d)" % count["NOT COMPARED"], 3
    if not count["ok"]:
        return "NOT COMPARED (no step in the log)", 3
    return "PASS", 0


def usage() -> int:
    print(__doc__, file=sys.stderr)
    return 2


def main(argv: list[str]) -> int:
    if len(argv) < 3 or argv[1] not in COMMANDS:
        return usage()
    command, path, rest = argv[1], argv[2], argv[3:]
    if command != "xy" and rest:
        return usage()
    if command == "xy" and (not 2 <= len(rest) <= 4 or rest[0] not in HOWS or not rest[1]):
        return usage()
    below, pick = None, None
    for extra in rest[2:]:
        if extra in PICKS and pick is None:
            pick = extra
        elif re.fullmatch(r"[0-9]+", extra) and below is None:
            below = int(extra)
        else:
            return usage()
    try:
        with open(path, encoding="utf-8", errors="replace") as file:
            content = file.read()
    except OSError as error:
        print("android-walk-ui: %s" % error, file=sys.stderr)
        return 2
    if command == "words":
        for line in words(content):
            print(line)
        return 0
    if command == "verdict":
        said, code = verdict(content)
        print(said)
        return code
    node = find(content, rest[0], rest[1], below or 0, pick or "first")
    if node is None:
        return 1
    print(middle(node))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
