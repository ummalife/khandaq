#!/usr/bin/env python3
"""
KHANDAQ: frozen test vectors for media albums (DESIGN-media-albums.md, section 7).

One set of values for every client. The album travels in nothing but the 32-byte ids the senders
already choose (section 2), so what can diverge between Android, iOS and the desktop is how each
one READS an id, where it DRAWS a cell, and which rows it JOINS into one album. Each of the three is
frozen here with a reference implementation, and every client's tests copy these values.

Run:  python3 media_album_vectors.py            # print the vectors
      python3 media_album_vectors.py --json     # the vectors as JSON, for the tests to copy
      python3 media_album_vectors.py --check    # re-derive everything and assert it still matches

What is frozen:

- TAGS: section 2.1. Each vector names where the 32 bytes stand ("file": the id of a file, "text":
  the msgV3 id of a text between two people), and how a client reads them there: an item of an
  album, the caption of one, or an ordinary id.
- GRIDS: section 4.1. The cells of n = 2 to 10 on the canvas of 600 units, and the same cells drawn
  at W = 240 and W = 257 points, then mirrored for n = 3 and n = 5. An edge at unit u stands at
  floor(u * W / 600 + 1/2), that is half a point rounds UP (C++ qRound, Java Math.round, Swift
  .toNearestOrAwayFromZero on positive values; NOT Python's round(), which rounds half to even:
  257 * 300 / 600 = 128.5 is 129 here). A side that touches another cell is then inset by 1.
- NAMES: section 2.5, item 4. Two items of an album never share a name: a later one gets "_2",
  "_3" before its extension, the first suffix that no earlier item has, compared without case
  (the disks of macOS and Windows do not tell "a.jpg" from "A.JPG").
- BODIES: section 5.5. The words of an album's notification in English, from count and videos.
- ASSEMBLY: section 2.6. Rows of one chat in the order of its log, and which of them an album
  joins: the grid at its earliest item, its cells by index (empty while it still moves), its
  caption, and the rows it hides. A reference implementation (assemble) derives them.
"""

import hashlib
import json
import sys

MAGIC = bytes([0x4B, 0x51, 0x41])  # "KQA"
VERSION = 0x01
CAPTION_INDEX = 0xFF
MIN_COUNT = 2
MAX_COUNT = 10
FLAG_CAPTION = 0x01
QUIET_MS = 90_000
CAPTION_WINDOW_MS = 5_000
CANVAS_WIDTH = 600
CAPTION_MAX_UTF8 = 1334


# ---- tags (section 2.1) ----

def make_tag(album_id: bytes, index: int, count: int, videos: int, flags: int, random16: bytes) -> bytes:
    """magic(3) version(1) album id(8) index(1) count(1) videos(1) flags(1) random(16)"""
    assert len(album_id) == 8 and len(random16) == 16
    for value in (index, count, videos, flags):
        assert 0 <= value <= 0xFF
    tag = MAGIC + bytes([VERSION]) + album_id + bytes([index, count, videos, flags]) + random16
    assert len(tag) == 32
    return tag


def read_tag(raw: bytes, where: str):
    """
    How a client reads 32 bytes at where ("file" or "text"): a dict for an item (a file) or a
    caption (a text) of an album, None for an ordinary id.
    """
    assert where in ("file", "text")
    if len(raw) != 32 or raw[0:3] != MAGIC or raw[3] != VERSION:
        return None
    album_id = raw[4:12]
    index, count, videos, flags = raw[12], raw[13], raw[14], raw[15]
    if album_id == bytes(8) or not MIN_COUNT <= count <= MAX_COUNT or videos > count:
        return None
    if index == CAPTION_INDEX:
        if where != "text":
            return None
    elif index >= count or where != "file":
        return None
    return {
        "album": album_id.hex(),
        "index": None if index == CAPTION_INDEX else index,
        "count": count,
        "videos": videos,
        # Bits 1 to 7 are ignored when read.
        "caption": bool(flags & FLAG_CAPTION),
    }


ALBUM = bytes.fromhex("0102030405060708")
RANDOM_A = bytes(range(0xA0, 0xB0))
RANDOM_B = bytes(range(0xB0, 0xC0))
RANDOM_C = bytes(range(0xC0, 0xD0))
ITEM_FIRST = make_tag(ALBUM, 0, 3, 1, 0x01, RANDOM_A)


def with_byte(tag: bytes, offset: int, value: int) -> bytes:
    return tag[:offset] + bytes([value]) + tag[offset + 1:]


TAG_VECTORS = [
    # name, why, hex, where, read as (None: an ordinary id)
    ("item-first", "the ordinary item", ITEM_FIRST.hex().upper(), "file",
     {"album": "0102030405060708", "index": 0, "count": 3, "videos": 1, "caption": True}),
    ("item-last", "index count minus 1 of the same album",
     make_tag(ALBUM, 2, 3, 1, 0x01, RANDOM_B).hex().upper(), "file",
     {"album": "0102030405060708", "index": 2, "count": 3, "videos": 1, "caption": True}),
    ("caption", "the caption of that album, as a text's msgV3 id",
     make_tag(ALBUM, CAPTION_INDEX, 3, 1, 0x01, RANDOM_C).hex().upper(), "text",
     {"album": "0102030405060708", "index": None, "count": 3, "videos": 1, "caption": True}),
    ("flags-unknown-bits", "bits 1 to 7 of flags are ignored", with_byte(ITEM_FIRST, 15, 0x81).hex().upper(),
     "file", {"album": "0102030405060708", "index": 0, "count": 3, "videos": 1, "caption": True}),
    ("count-ten", "the largest album: index 9 of 10, all videos, no caption",
     make_tag(bytes([0xFF] * 8), 9, 10, 10, 0x00, bytes(16)).hex().upper(), "file",
     {"album": "ffffffffffffffff", "index": 9, "count": 10, "videos": 10, "caption": False}),
    ("lowercase", "hex in lowercase reads the same", ITEM_FIRST.hex(), "file",
     {"album": "0102030405060708", "index": 0, "count": 3, "videos": 1, "caption": True}),
    ("index-equals-count", "an index past the last item", with_byte(ITEM_FIRST, 12, 0x03).hex().upper(),
     "file", None),
    ("count-one", "one item is no album", with_byte(with_byte(ITEM_FIRST, 13, 0x01), 14, 0x00).hex().upper(),
     "file", None),
    ("count-eleven", "more than 10 items", with_byte(ITEM_FIRST, 13, 0x0B).hex().upper(), "file", None),
    ("videos-over-count", "more videos than items", with_byte(ITEM_FIRST, 14, 0x04).hex().upper(), "file",
     None),
    ("zero-album", "an album id of zeros", (ITEM_FIRST[:4] + bytes(8) + ITEM_FIRST[12:]).hex().upper(),
     "file", None),
    ("version-two", "a later version is an ordinary id here", with_byte(ITEM_FIRST, 3, 0x02).hex().upper(),
     "file", None),
    ("caption-on-a-file", "the caption tag as a file's id",
     make_tag(ALBUM, CAPTION_INDEX, 3, 1, 0x01, RANDOM_C).hex().upper(), "file", None),
    ("item-on-a-text", "an item tag as a text's msgV3 id", ITEM_FIRST.hex().upper(), "text", None),
    ("random", "32 x 5A", (bytes([0x5A]) * 32).hex().upper(), "file", None),
    ("short", "the first 31 bytes of item-first", ITEM_FIRST[:31].hex().upper(), "file", None),
]


# ---- grids (section 4.1) ----

def grid_cells(n: int):
    """The cells (x, y, w, h) of n items in index order, and the canvas (600, height), in units."""
    assert MIN_COUNT <= n <= MAX_COUNT
    if n == 2:
        return [(0, 0, 300, 300), (300, 0, 300, 300)], (600, 300)
    if n == 3:
        return [(0, 0, 400, 400), (400, 0, 200, 200), (400, 200, 200, 200)], (600, 400)
    rows = -(-n // 3)
    of_two = 3 * rows - n
    cells = []
    y = 0
    for row in range(rows):
        across = 2 if row < of_two else 3
        side = CANVAS_WIDTH // across
        for column in range(across):
            cells.append((column * side, y, side, side))
        y += side
    return cells, (600, y)


# The table of section 4.1, as written there.
EXPECTED_GRIDS = {
    2: ([(0, 0, 300, 300), (300, 0, 300, 300)], (600, 300)),
    3: ([(0, 0, 400, 400), (400, 0, 200, 200), (400, 200, 200, 200)], (600, 400)),
    4: ([(0, 0, 300, 300), (300, 0, 300, 300), (0, 300, 300, 300), (300, 300, 300, 300)], (600, 600)),
    5: ([(0, 0, 300, 300), (300, 0, 300, 300), (0, 300, 200, 200), (200, 300, 200, 200),
         (400, 300, 200, 200)], (600, 500)),
    6: ([(0, 0, 200, 200), (200, 0, 200, 200), (400, 0, 200, 200), (0, 200, 200, 200),
         (200, 200, 200, 200), (400, 200, 200, 200)], (600, 400)),
    7: ([(0, 0, 300, 300), (300, 0, 300, 300), (0, 300, 300, 300), (300, 300, 300, 300),
         (0, 600, 200, 200), (200, 600, 200, 200), (400, 600, 200, 200)], (600, 800)),
    8: ([(0, 0, 300, 300), (300, 0, 300, 300), (0, 300, 200, 200), (200, 300, 200, 200),
         (400, 300, 200, 200), (0, 500, 200, 200), (200, 500, 200, 200), (400, 500, 200, 200)],
        (600, 700)),
    9: ([(0, 0, 200, 200), (200, 0, 200, 200), (400, 0, 200, 200), (0, 200, 200, 200),
         (200, 200, 200, 200), (400, 200, 200, 200), (0, 400, 200, 200), (200, 400, 200, 200),
         (400, 400, 200, 200)], (600, 600)),
    10: ([(0, 0, 300, 300), (300, 0, 300, 300), (0, 300, 300, 300), (300, 300, 300, 300),
          (0, 600, 200, 200), (200, 600, 200, 200), (400, 600, 200, 200), (0, 800, 200, 200),
          (200, 800, 200, 200), (400, 800, 200, 200)], (600, 1000)),
}


def edge(units: int, width: int) -> int:
    """An edge at unit u at width W: floor(u * W / 600 + 1/2), half a point up."""
    return (2 * units * width + CANVAS_WIDTH) // (2 * CANVAS_WIDTH)


def drawn_cells(n: int, width: int, mirrored: bool):
    """The cells of n at width W in points, as (x, y, w, h) after the gap, and the height."""
    cells, (_, canvas_height) = grid_cells(n)
    out = []
    for x, y, w, h in cells:
        if mirrored:
            x = CANVAS_WIDTH - x - w
        left, top = edge(x, width), edge(y, width)
        right, bottom = edge(x + w, width), edge(y + h, width)
        # A side that touches another cell gives up 1, for a gap of 2.
        if x > 0:
            left += 1
        if y > 0:
            top += 1
        if x + w < CANVAS_WIDTH:
            right -= 1
        if y + h < canvas_height:
            bottom -= 1
        out.append((left, top, right - left, bottom - top))
    return out, edge(canvas_height, width)


DRAWN = [(n, width, False) for width in (240, 257) for n in range(MIN_COUNT, MAX_COUNT + 1)]
DRAWN += [(n, width, True) for width in (240, 257) for n in (3, 5)]


# ---- names (section 2.5, item 4) ----

def distinct_names(names):
    """Each later name that an earlier one has, without case, gets the first free _2, _3."""
    taken = set()
    out = []
    for name in names:
        dot = name.rfind(".")
        stem, extension = (name[:dot], name[dot:]) if dot > 0 else (name, "")
        shown = name
        suffix = 2
        while shown.lower() in taken:
            shown = f"{stem}_{suffix}{extension}"
            suffix += 1
        taken.add(shown.lower())
        out.append(shown)
    return out


NAME_VECTORS = [
    ("three-alike", ["a.jpg", "a.jpg", "a.jpg"], ["a.jpg", "a_2.jpg", "a_3.jpg"]),
    ("suffix-taken", ["a.jpg", "a_2.jpg", "a.jpg"], ["a.jpg", "a_2.jpg", "a_3.jpg"]),
    ("case", ["IMG.JPG", "img.jpg"], ["IMG.JPG", "img_2.jpg"]),
    ("no-extension", ["video", "video"], ["video", "video_2"]),
    ("leading-dot", [".photo", ".photo"], [".photo", ".photo_2"]),
    ("two-dots", ["a.b.jpg", "a.b.jpg"], ["a.b.jpg", "a.b_2.jpg"]),
    ("all-different", ["1.jpg", "2.mp4"], ["1.jpg", "2.mp4"]),
]


# ---- notification bodies (section 5.5) ----

def plural(count: int, one: str, many: str) -> str:
    return f"{count} {one if count == 1 else many}"


def album_body(count: int, videos: int) -> str:
    photos = count - videos
    if videos == 0:
        holds = plural(photos, "photo", "photos")
    elif photos == 0:
        holds = plural(videos, "video", "videos")
    else:
        holds = plural(photos, "photo", "photos") + ", " + plural(videos, "video", "videos")
    mark = "\U0001F3AC" if videos == count else "\U0001F4F7"
    return f"{mark} Album: {holds}"


BODY_VECTORS = [
    (5, 0, "\U0001F4F7 Album: 5 photos"),
    (5, 2, "\U0001F4F7 Album: 3 photos, 2 videos"),
    (4, 4, "\U0001F3AC Album: 4 videos"),
    (2, 1, "\U0001F4F7 Album: 1 photo, 1 video"),
]


# ---- assembly (section 2.6) ----

def assemble(chat: str, now: int, rows):
    """
    Which rows of one chat albums join. chat is "person" or "group"; now, in ms; rows in the order
    of the log, each with n (its place in the log), kind ("file" or "text"), author, id (hex, may be
    empty), t (its time, ms), and for a text "plain" (false for a private message, a place, an
    action or no words: never a group caption), and for a file "moved" (the last time anything of
    it moved in this run, ms, or None).

    Returns the grids, each at its anchor (the item row of the least (t, n)) with its cells in
    index order (a row, or None for an empty cell while the album still moves), its caption row or
    None, and every row the grids hide (the other items, a second copy of one, the caption).
    """
    albums = {}
    order = []
    for row in rows:
        if row["kind"] != "file":
            continue
        tag = read_tag(bytes.fromhex(row["id"]), "file") if row["id"] else None
        if tag is None:
            continue
        key = (row["author"], tag["album"])
        album = albums.get(key)
        if album is None:
            album = {"key": key, "count": tag["count"], "videos": tag["videos"],
                     "flag": tag["caption"], "items": {}, "copies": [], "caption": None}
            albums[key] = album
            order.append(album)
        elif (tag["count"], tag["videos"], tag["caption"]) != (album["count"], album["videos"], album["flag"]):
            continue  # shown on its own
        held = album["items"].get(tag["index"])
        if held is None:
            album["items"][tag["index"]] = row
        elif held["id"].lower() == row["id"].lower():
            album["copies"].append(row)  # the same item again
        # else: another id on a held index, shown on its own

    taken = set()
    if chat == "person":
        for row in rows:
            if row["kind"] != "text" or not row["id"]:
                continue
            tag = read_tag(bytes.fromhex(row["id"]), "text")
            album = albums.get((row["author"], tag["album"])) if tag else None
            if album is not None and album["caption"] is None:
                album["caption"] = row
                taken.add(row["n"])
    else:
        for album in sorted(order, key=lambda a: min((r["t"], r["n"]) for r in a["items"].values())):
            last = album["items"].get(album["count"] - 1)
            if not album["flag"] or last is None:
                continue
            candidates = [r for r in rows
                          if r["kind"] == "text" and r["author"] == album["key"][0] and r["plain"]
                          and r["n"] not in taken
                          and 0 <= r["t"] - last["t"] <= CAPTION_WINDOW_MS]
            if candidates:
                caption = min(candidates, key=lambda r: (r["t"], r["n"]))
                album["caption"] = caption
                taken.add(caption["n"])

    grids = []
    hidden = set()
    for album in order:
        items = album["items"]
        moving = any(r["moved"] is not None and now - r["moved"] < QUIET_MS
                     for r in list(items.values()) + album["copies"])
        if len(items) == album["count"] or moving:
            cells = [items[i]["n"] if i in items else None for i in range(album["count"])]
        else:
            cells = [items[i]["n"] for i in sorted(items)]
        hidden.update(r["n"] for r in album["copies"])
        if len(cells) < 2:
            continue  # one item left: a photo with its caption, as today
        anchor = min(items.values(), key=lambda r: (r["t"], r["n"]))
        caption = album["caption"]["n"] if album["caption"] else None
        grids.append({"anchor": anchor["n"], "album": album["key"][1], "author": album["key"][0],
                      "cells": cells, "caption": caption})
        hidden.update(r["n"] for r in items.values() if r is not anchor)
        if caption is not None:
            hidden.add(caption)
    grids.sort(key=lambda g: g["anchor"])
    return {"grids": grids, "hidden": sorted(hidden)}


def item(album: bytes, index: int, count: int, videos: int = 0, flags: int = 0x01, salt: int = 0) -> str:
    return make_tag(album, index, count, videos, flags, bytes([salt] * 15 + [index])).hex().upper()


def caption_id(album: bytes, count: int, videos: int = 0, flags: int = 0x01) -> str:
    return make_tag(album, CAPTION_INDEX, count, videos, flags, bytes([0xCC] * 16)).hex().upper()


A = bytes.fromhex("0A0A0A0A0A0A0A0A")
B = bytes.fromhex("0B0B0B0B0B0B0B0B")
T0 = 1_764_500_000_000


def f(n, author, ident, t, moved=None):
    return {"n": n, "kind": "file", "author": author, "id": ident, "t": t, "moved": moved}


def x(n, author, ident, t, plain=True):
    return {"n": n, "kind": "text", "author": author, "id": ident, "t": t, "plain": plain}


ASSEMBLY = [
    {"name": "order-2-0-1", "why": "items come in any order; the grid stands at the earliest row",
     "chat": "person", "now": T0 + 10_000,
     "rows": [f(0, "them", item(A, 2, 3), T0), f(1, "them", item(A, 0, 3), T0 + 1000),
              f(2, "them", item(A, 1, 3), T0 + 2000)],
     "expect": {"grids": [{"anchor": 0, "cells": [1, 2, 0], "caption": None}], "hidden": [1, 2]}},
    {"name": "same-item-twice", "why": "one id is one item: the copy is hidden, nothing counts twice",
     "chat": "group", "now": T0 + 10_000,
     "rows": [f(0, "m1", item(A, 0, 2), T0), f(1, "m1", item(A, 0, 2), T0 + 500),
              f(2, "m1", item(A, 1, 2), T0 + 1000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 2], "caption": None}], "hidden": [1, 2]}},
    {"name": "two-ids-one-index", "why": "another id on a held index shows on its own",
     "chat": "group", "now": T0 + 10_000,
     "rows": [f(0, "m1", item(A, 0, 2), T0), f(1, "m1", item(A, 0, 2, salt=7), T0 + 500),
              f(2, "m1", item(A, 1, 2), T0 + 1000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 2], "caption": None}], "hidden": [2]}},
    {"name": "another-count", "why": "the first item fixes count, videos and flags",
     "chat": "person", "now": T0 + 10_000,
     "rows": [f(0, "them", item(A, 0, 2), T0), f(1, "them", item(A, 1, 3), T0 + 500),
              f(2, "them", item(A, 1, 2), T0 + 1000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 2], "caption": None}], "hidden": [2]}},
    {"name": "waiting", "why": "while it moves, the grid has an empty cell for the item not here",
     "chat": "person", "now": T0 + 60_000,
     "rows": [f(0, "them", item(A, 0, 3), T0, moved=T0), f(1, "them", item(A, 1, 3), T0 + 1000, moved=T0 + 1000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 1, None], "caption": None}], "hidden": [1]}},
    {"name": "quiet-90-s", "why": "90 s without anything moving: drawn for what is here",
     "chat": "person", "now": T0 + 1000 + 90_000,
     "rows": [f(0, "them", item(A, 0, 3), T0, moved=T0), f(1, "them", item(A, 2, 3), T0 + 1000, moved=T0 + 1000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 1], "caption": None}], "hidden": [1]}},
    {"name": "late-item", "why": "an item that comes later joins, and the grid is drawn for it again",
     "chat": "person", "now": T0 + 200_000,
     "rows": [f(0, "them", item(A, 0, 3), T0), f(1, "them", item(A, 2, 3), T0 + 1000),
              f(2, "them", item(A, 1, 3), T0 + 190_000, moved=T0 + 195_000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 2, 1], "caption": None}], "hidden": [1, 2]}},
    {"name": "after-a-restart", "why": "nothing moves after a restart: drawn for what is here",
     "chat": "person", "now": T0 + 5_000,
     "rows": [f(0, "them", item(A, 0, 3), T0), f(1, "them", item(A, 1, 3), T0 + 1000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 1], "caption": None}], "hidden": [1]}},
    {"name": "one-item-left", "why": "one item and nothing moving: a photo with its caption, as today",
     "chat": "person", "now": T0 + 5_000,
     "rows": [f(0, "them", item(A, 0, 3), T0), x(1, "them", caption_id(A, 3), T0 + 500)],
     "expect": {"grids": [], "hidden": []}},
    {"name": "person-caption-first", "why": "a caption to a person joins whenever it comes",
     "chat": "person", "now": T0 + 10_000,
     "rows": [x(0, "them", caption_id(A, 2), T0), f(1, "them", item(A, 0, 2), T0 + 1000),
              f(2, "them", item(A, 1, 2), T0 + 2000)],
     "expect": {"grids": [{"anchor": 1, "cells": [1, 2], "caption": 0}], "hidden": [0, 2]}},
    {"name": "person-caption-alone", "why": "a caption whose album never comes is an ordinary text",
     "chat": "person", "now": T0 + 10_000,
     "rows": [x(0, "them", caption_id(B, 2), T0), f(1, "them", item(A, 0, 2), T0 + 1000),
              f(2, "them", item(A, 1, 2), T0 + 2000)],
     "expect": {"grids": [{"anchor": 1, "cells": [1, 2], "caption": None}], "hidden": [2]}},
    {"name": "person-caption-other-author", "why": "the album key is the chat, the author and the id",
     "chat": "person", "now": T0 + 10_000,
     "rows": [f(0, "them", item(A, 0, 2), T0), f(1, "them", item(A, 1, 2), T0 + 1000),
              x(2, "self", caption_id(A, 2), T0 + 2000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 1], "caption": None}], "hidden": [1]}},
    {"name": "group-caption-between", "why": "rows between the last item and its caption do not matter",
     "chat": "group", "now": T0 + 10_000,
     "rows": [f(0, "m1", item(A, 0, 3), T0), f(1, "m1", item(A, 2, 3), T0 + 1000),
              x(2, "m2", "", T0 + 1500), f(3, "m1", item(A, 1, 3), T0 + 2000),
              x(4, "m1", "", T0 + 3000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 3, 1], "caption": 4}], "hidden": [1, 3, 4]}},
    {"name": "group-caption-late", "why": "more than 5 s after item count minus 1 is no caption",
     "chat": "group", "now": T0 + 10_000,
     "rows": [f(0, "m1", item(A, 0, 2), T0), f(1, "m1", item(A, 1, 2), T0 + 1000),
              x(2, "m1", "", T0 + 6001)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 1], "caption": None}], "hidden": [1]}},
    {"name": "group-caption-not-plain", "why": "a private text, a place or an action is no caption",
     "chat": "group", "now": T0 + 10_000,
     "rows": [f(0, "m1", item(A, 0, 2), T0), f(1, "m1", item(A, 1, 2), T0 + 1000),
              x(2, "m1", "", T0 + 1500, plain=False), x(3, "m1", "", T0 + 2000)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 1], "caption": 3}], "hidden": [1, 3]}},
    {"name": "group-no-caption-flag", "why": "a text after an album without the flag stays a text",
     "chat": "group", "now": T0 + 10_000,
     "rows": [f(0, "m1", item(A, 0, 2, flags=0x00), T0), f(1, "m1", item(A, 1, 2, flags=0x00), T0 + 1000),
              x(2, "m1", "", T0 + 1500)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 1], "caption": None}], "hidden": [1]}},
    {"name": "relayed-rows", "why": "rows a member relayed join by the author they name",
     "chat": "group", "now": T0 + 10_000,
     "rows": [f(0, "m2", item(A, 0, 2), T0), f(1, "m1", item(A, 0, 2), T0 + 100),
              f(2, "m1", item(A, 1, 2), T0 + 200), f(3, "m2", item(A, 1, 2), T0 + 300)],
     "expect": {"grids": [{"anchor": 0, "cells": [0, 3], "caption": None},
                          {"anchor": 1, "cells": [1, 2], "caption": None}], "hidden": [2, 3]}},
]


# ---- the whole set ----

def compute():
    tags = []
    for name, why, hex_id, where, read_as in TAG_VECTORS:
        got = read_tag(bytes.fromhex(hex_id), where)
        tags.append({"name": name, "why": why, "hex": hex_id, "where": where, "read": got,
                     "expected": read_as})
    grids = {str(n): {"cells": [list(c) for c in grid_cells(n)[0]], "canvas": list(grid_cells(n)[1])}
             for n in range(MIN_COUNT, MAX_COUNT + 1)}
    drawn = []
    for n, width, mirrored in DRAWN:
        cells, height = drawn_cells(n, width, mirrored)
        drawn.append({"n": n, "width": width, "mirrored": mirrored, "height": height,
                      "cells": [list(c) for c in cells]})
    names = [{"name": name, "names": given, "sent": distinct_names(given), "expected": expected}
             for name, given, expected in NAME_VECTORS]
    bodies = [{"count": count, "videos": videos, "body": album_body(count, videos), "expected": body}
              for count, videos, body in BODY_VECTORS]
    assembly = []
    for scenario in ASSEMBLY:
        got = assemble(scenario["chat"], scenario["now"], scenario["rows"])
        assembly.append({"name": scenario["name"], "why": scenario["why"], "chat": scenario["chat"],
                         "now": scenario["now"], "rows": scenario["rows"], "result": got,
                         "expected": scenario["expect"]})
    return {"tags": tags, "grids": grids, "drawn": drawn, "names": names, "bodies": bodies,
            "assembly": assembly}


def public(data):
    """What the tests copy: the derived values, without the expectations they were checked against."""
    out = {"tags": [{k: t[k] for k in ("name", "hex", "where", "read")} for t in data["tags"]],
           "grids": data["grids"], "drawn": data["drawn"],
           "names": [{"names": v["names"], "sent": v["sent"]} for v in data["names"]],
           "bodies": [{k: v[k] for k in ("count", "videos", "body")} for v in data["bodies"]],
           "assembly": [dict({k: a[k] for k in ("name", "chat", "now", "rows")}, result=a["result"])
                        for a in data["assembly"]]}
    return out


def digest(data) -> str:
    canonical = json.dumps(public(data), sort_keys=True, separators=(",", ":"), ensure_ascii=True)
    return hashlib.sha256(canonical.encode("ascii")).hexdigest()


# Frozen. A change to any value above changes it: regenerate it in the same commit as the change to
# DESIGN-media-albums.md that calls for it.
EXPECTED_DIGEST = "28e3c021e19856c323ac460e938a6c5b3c751fc9c679a80932af1e9a17465839"


def check(data) -> int:
    bad = []
    for t in data["tags"]:
        if t["read"] != t["expected"]:
            bad.append(f"tag {t['name']}: read {t['read']}, expected {t['expected']}")
    for n, (cells, canvas) in EXPECTED_GRIDS.items():
        got = data["grids"][str(n)]
        if [tuple(c) for c in got["cells"]] != cells or tuple(got["canvas"]) != canvas:
            bad.append(f"grid {n}: {got}")
    for d in data["drawn"]:
        for x0, y0, w, h in d["cells"]:
            if w <= 0 or h <= 0 or x0 < 0 or y0 < 0 or x0 + w > d["width"] or y0 + h > d["height"]:
                bad.append(f"drawn {d}: a cell outside the canvas")
    for v in data["names"]:
        if v["sent"] != v["expected"]:
            bad.append(f"names {v['name']}: {v['sent']}, expected {v['expected']}")
    for v in data["bodies"]:
        if v["body"] != v["expected"]:
            bad.append(f"body {v['count']}/{v['videos']}: {v['body']!r}, expected {v['expected']!r}")
    for a in data["assembly"]:
        got = {"grids": [{k: g[k] for k in ("anchor", "cells", "caption")} for g in a["result"]["grids"]],
               "hidden": a["result"]["hidden"]}
        if got != a["expected"]:
            bad.append(f"assembly {a['name']}: {got}, expected {a['expected']}")
    actual = digest(data)
    if actual != EXPECTED_DIGEST:
        bad.append(f"digest: expected {EXPECTED_DIGEST}, actual {actual}")
    for line in bad:
        print("MISMATCH", line)
    total = (len(data["tags"]) + len(EXPECTED_GRIDS) + len(data["drawn"]) + len(data["names"])
             + len(data["bodies"]) + len(data["assembly"]) + 1)
    print(f"\n{total - len(bad)}/{total} checks match")
    return 1 if bad else 0


def main():
    data = compute()
    if "--check" in sys.argv:
        return check(data)
    if "--json" in sys.argv:
        print(json.dumps(public(data), indent=1, ensure_ascii=False))
        return 0
    for t in data["tags"]:
        read = t["read"]
        said = "ordinary id" if read is None else (
            f"album {read['album']} " + (f"index {read['index']}" if read["index"] is not None else "caption")
            + f" of {read['count']}, videos {read['videos']}, caption {read['caption']}")
        print(f"{t['name']:<20} {t['where']:<5} {said}")
    for d in data["drawn"]:
        print(f"n={d['n']:<2} W={d['width']} {'mirrored ' if d['mirrored'] else ''}h={d['height']} {d['cells']}")
    for a in data["assembly"]:
        print(f"{a['name']:<28} {a['result']}")
    print(f"digest {digest(data)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
