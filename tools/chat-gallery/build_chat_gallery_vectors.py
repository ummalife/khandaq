#!/usr/bin/env python3
"""The shared test vectors of the gallery of a chat (docs/CHAT-GALLERY.md, redesign v2, 17.12.2026): which tab a file
message is in, which of them the gallery shows, in which order and under which day, and what one shows and does when
it is not here; as a reference implementation, the cases, and chat_gallery_vectors.json, which the tests of the clients
read.

    python3 -I build_chat_gallery_vectors.py [--check] [FILE]     FILE: chat_gallery_vectors.json next to this script

"tab" cases (section 3): a file by its name, its size and its file id (64 hex digits; a circle's tag or any other id),
and what comes: "tab" (media, files or voice) and "kind" (photo, video, file, voice or circle). The name decides as
docs/LARGE-FILES.md section 11.1 tells a photo or a video before its bytes, a voice note by the one rule of its name and
a circle by its tag (docs/VIDEO-MESSAGES.md section 3), read by tools/video-messages and tools/large-files.

"shown" cases (section 2): the file messages of a chat with what takes one out ("endMs", the end of its auto-delete or
null; "hiddenMember"; "tray"), at "nowMs"; what comes: "shown", their ids in the order given, and "nextEndMs", the
earliest end still to come among them (the moment the gallery takes the next one away), or null.

"order" cases (section 4): the items of one tab in the order the log stands them, the oldest first, each with the time
its entry shows ("timeMs", ms since 1970) and its album ("album": its key and its index, or null), on a clock "zone"
minutes east of UTC, at "nowMs"; what comes: "sections", newest first, each with its local day ("day", YYYY-MM-DD),
the mark the log puts over that day ("mark": today, yesterday, sameYear or otherYear) and its items ("items", ids, the
newest first, an album's together in its order).

"state" cases (sections 5 and 6): an item by its kind, whose it is ("ours") and where its bytes are ("transfer": done, offered,
moving, waitsConnection, stopped, declined or preparing; "unshown": a file of Khandaq Community held here and not shown
yet, MED-11); what comes: "state" (here, preparing, waiting, coming, stopped or unshown), "mark" (null for an item that
is here, else its state), "tap" (view, open, play or message) and, since version 2 of the contract (19.12.2026),
"inPlace": what a tap on an item that is not here does where it stands, the gallery staying open (download for one
that waits or stopped, show for one of Khandaq Community held here, wait for one on its way), null for an item that is
here. A client that does not do "inPlace" yet goes to the message ("tap") and says so in docs/CHAT-GALLERY.md section
10; the cases stay version 1, read alike by a client of either.

"pending", by client, names the parts of the vectors a client does not do yet ("tab", "shown", "order", "state", or
"tap.play": the tap of the cases whose tap is play, for a phone that goes to a voice note's message instead of playing
it in its row): its tests leave those out, and nothing else. A client takes its name out in the commit that brings them.
"""
import json
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
TOOLS = HERE.parent
# The one rule of a voice note's name and the tag of a circle (docs/VIDEO-MESSAGES.md), and the kind of a file by its
# name before its bytes (docs/LARGE-FILES.md section 11.1): their own references, never a copy of them here.
# Their folders get no cache of compiled code from this run.
sys.dont_write_bytecode = True
sys.path.insert(0, str(TOOLS / "video-messages"))
sys.path.insert(0, str(TOOLS / "large-files"))
import video_messages as vm  # noqa: E402
from build_large_file_vectors import file_kind  # noqa: E402

# Section 3: the tabs, in their order from the start of the screen.
TABS = ("media", "files", "voice")
# The clients whose tests read these cases.
CLIENTS = ("android", "ios", "desktop")
# What a client may leave out until it does it.
PARTS = ("tab", "shown", "order", "state", "tap.play")
# The desktop has no gallery of a chat in version 1 (section 10): it reads none of these yet.
PENDING = {"desktop": list(PARTS[:4])}

MINUTE = 60 * 1000
HOUR = 60 * MINUTE
MOSCOW = 180
NEW_YORK = -300
INDIA = 330
KIRITIMATI = 840
NEWFOUNDLAND = -210


# ---- section 3: the tab ----

def tab_of(name, size, file_id_hex):
    """The tab and the kind of a file message: a circle by its tag (and its name and size), a voice note by its name,
    a photo or a video by the letters of its name, anything else a file."""
    kind = vm.kind_of(name, size, bytes.fromhex(file_id_hex))["kind"]
    if kind == "circle":
        return "voice", "circle"
    if vm.is_voice_note_name(name):
        return "voice", "voice"
    picture = file_kind(name)
    if picture in ("photo", "video"):
        return "media", picture
    return "files", "file"


PLAIN_ID = "00" * 32
CIRCLE_ID = vm.write_tag(12000, 480, bytes(range(20))).hex()


def tab_case(name, file_name, size=1024, file_id=PLAIN_ID):
    tab, kind = tab_of(file_name, size, file_id)
    return {"name": name, "file": file_name, "size": size, "fileId": file_id, "expect": {"tab": tab, "kind": kind}}


def tab_cases():
    return [
        tab_case("a photo", "IMG_2041.jpg"),
        tab_case("the letters of a name in any case", "PHOTO.JPEG"),
        tab_case("a photo sent as media", "photo_5f2a9c1d.jpg"),
        tab_case("a HEIC photo: a photo where the client draws it", "IMG_0001.HEIC"),
        tab_case("an AVIF photo: a photo where the client decodes it", "photo_1.avif"),
        tab_case("a video", "clip.mov"),
        tab_case("a 3GPP video by its name", "old.3gpp"),
        tab_case("a WebM video", "screen.webm"),
        tab_case("a voice note", "voice_1a2b3c4d.file.m4a"),
        tab_case("a voice note under the name Android keeps it when its own is taken",
                 "voice_1a2b3c4d.file.m4a_Q2hhdEdhbGxlcnlWZWN0b3JzMDEyMzQ1Ng.m4a"),
        tab_case("an audio file that is not a voice note", "lecture.m4a"),
        tab_case("music", "nasheed.mp3"),
        tab_case("a voice note's mark inside a name is no voice note", "photo.file.m4a.jpg"),
        tab_case("a circle: its tag, an MP4, under the cap", "circle_0a1b2c3d.mp4", 900000, CIRCLE_ID),
        tab_case("a circle's tag on a file over the cap of a circle: a video", "circle_0a1b2c3d.mp4", 10485761,
                 CIRCLE_ID),
        tab_case("a circle's tag on a file that is no MP4: a video", "circle_0a1b2c3d.mov", 900000, CIRCLE_ID),
        tab_case("an MP4 without the tag: a video", "circle_0a1b2c3d.mp4", 900000),
        tab_case("a document", "contract.pdf"),
        tab_case("an archive whose name holds a video's letters", "archive.mp4.zip"),
        tab_case("a name of an extension alone is a file", ".jpg"),
        tab_case("a name without a dot is a file", "noname"),
        tab_case("a file of no name (MED-27)", ""),
    ]


# ---- section 2: what is shown ----

def shown(rows, now_ms):
    """The rows the gallery shows: not past their end (an end at now is past), not a hidden member's, not the tray's;
    and the earliest end still to come among them."""
    kept = [r for r in rows
            if not r.get("hiddenMember") and not r.get("tray")
            and (r.get("endMs") is None or r["endMs"] > now_ms)]
    ends = [r["endMs"] for r in kept if r.get("endMs") is not None]
    return [r["id"] for r in kept], (min(ends) if ends else None)


def at(year, month, day, hour, minute, zone, second=0):
    """The time (ms since 1970) a clock zone minutes east of UTC shows as this date and time."""
    stamp = datetime(year, month, day, hour, minute, second, tzinfo=timezone(timedelta(minutes=zone)))
    return int(stamp.timestamp() * 1000)


NOW = at(2026, 12, 17, 12, 0, MOSCOW)


def row(row_id, end_ms=None, hidden_member=False, tray=False):
    r = {"id": row_id, "endMs": end_ms}
    if hidden_member:
        r["hiddenMember"] = True
    if tray:
        r["tray"] = True
    return r


def shown_case(name, rows, now_ms=NOW):
    ids, next_end = shown(rows, now_ms)
    return {"name": name, "nowMs": now_ms, "rows": rows, "expect": {"shown": ids, "nextEndMs": next_end}}


def shown_cases():
    return [
        shown_case("a chat without a timer shows every file", [row(1), row(2), row(3)]),
        shown_case("one past its end goes, one at its end goes, one before it stays",
                   [row(1, NOW - 1), row(2, NOW), row(3, NOW + 1), row(4)]),
        shown_case("the next end is the earliest still to come",
                   [row(1, NOW + 5 * MINUTE), row(2, NOW + MINUTE), row(3), row(4, NOW + HOUR)]),
        shown_case("the files of a member hidden in the group are not shown", [row(1), row(2, hidden_member=True)]),
        shown_case("a hidden member's end is not the next one", [row(1, NOW + HOUR),
                                                                row(2, NOW + MINUTE, hidden_member=True)]),
        shown_case("a file of ours in the In transit tray stands there, not in the log", [row(1), row(2, tray=True)]),
        shown_case("nothing left", [row(1, NOW - HOUR)]),
    ]


# ---- section 4: the order and the days ----

def local_day(ms, zone):
    return datetime.fromtimestamp(ms / 1000, timezone(timedelta(minutes=zone))).date()


def mark_of(day, now_ms, zone):
    """The mark the log puts over a day (AirConversationModel.dayKind, iOS's and the desktop's day marks)."""
    today = local_day(now_ms, zone)
    if day == today:
        return "today"
    if day == today - timedelta(days=1):
        return "yesterday"
    return "sameYear" if day.year == today.year else "otherYear"


def sections(items, now_ms, zone):
    """Section 4: the items of a tab in the log's order, the oldest first, as the gallery shows them. An album is one
    unit at the place of its earliest row, its items in its order; the units go newest first; each unit stands under
    the local day of its first row; the days newest first, a day once."""
    units = []
    albums = {}
    for item in items:
        album = item.get("album")
        if album is None:
            units.append({"time": item["timeMs"], "items": [item]})
            continue
        unit = albums.get(album["key"])
        if unit is None:
            unit = {"time": item["timeMs"], "items": []}
            albums[album["key"]] = unit
            units.append(unit)
        unit["items"].append(item)
    for unit in units:
        unit["items"].sort(key=lambda i: 0 if i.get("album") is None else i["album"]["index"])
    days = {}
    order = []
    for unit in reversed(units):
        day = local_day(unit["time"], zone)
        if day not in days:
            days[day] = []
            order.append(day)
        days[day].extend(i["id"] for i in unit["items"])
    order.sort(reverse=True)
    return [{"day": day.isoformat(), "mark": mark_of(day, now_ms, zone), "items": days[day]} for day in order]


def item(item_id, time_ms, album=None, index=None):
    return {"id": item_id, "timeMs": time_ms, "album": None if album is None else {"key": album, "index": index}}


def order_case(name, items, now_ms, zone):
    return {"name": name, "zone": zone, "nowMs": now_ms, "items": items,
            "expect": {"sections": sections(items, now_ms, zone)}}


def order_cases():
    m = MOSCOW
    ny = NEW_YORK
    return [
        order_case("today, yesterday and a day of this year, each newest first",
                   [item(1, at(2026, 12, 10, 9, 0, m)), item(2, at(2026, 12, 16, 18, 0, m)),
                    item(3, at(2026, 12, 16, 21, 30, m)), item(4, at(2026, 12, 17, 8, 0, m)),
                    item(5, at(2026, 12, 17, 11, 59, m))], NOW, m),
        order_case("a day of last year carries its year, the first of this year does not",
                   [item(1, at(2025, 12, 31, 23, 0, m)), item(2, at(2026, 1, 1, 0, 30, m))], NOW, m),
        order_case("the day is the zone's, not UTC's: 23:30 in New York is yesterday there",
                   [item(1, at(2026, 12, 16, 23, 30, ny)), item(2, at(2026, 12, 17, 0, 10, ny))],
                   at(2026, 12, 17, 1, 0, ny), ny),
        order_case("a zone half an hour off the hour: 23:59 and 00:01 in India",
                   [item(1, at(2026, 12, 16, 23, 59, INDIA)), item(2, at(2026, 12, 17, 0, 1, INDIA))],
                   at(2026, 12, 17, 9, 0, INDIA), INDIA),
        order_case("fourteen hours east of UTC, a minute before midnight is yesterday",
                   [item(1, at(2026, 12, 16, 23, 59, KIRITIMATI)), item(2, at(2026, 12, 17, 0, 1, KIRITIMATI))],
                   at(2026, 12, 17, 0, 5, KIRITIMATI), KIRITIMATI),
        order_case("three and a half hours west of UTC: the date before yesterday is a date",
                   [item(1, at(2026, 12, 15, 23, 0, NEWFOUNDLAND)), item(2, at(2026, 12, 16, 0, 30, NEWFOUNDLAND))],
                   at(2026, 12, 17, 0, 15, NEWFOUNDLAND), NEWFOUNDLAND),
        order_case("an album stands together, in its order, where its earliest row stands",
                   [item(1, at(2026, 12, 17, 9, 0, m)), item(21, at(2026, 12, 17, 10, 0, m, 0), "a", 1),
                    item(20, at(2026, 12, 17, 10, 0, m, 1), "a", 0), item(2, at(2026, 12, 17, 10, 0, m, 2)),
                    item(22, at(2026, 12, 17, 10, 0, m, 3), "a", 2), item(3, at(2026, 12, 17, 11, 0, m))], NOW, m),
        order_case("an album across midnight stands under the day of its earliest row",
                   [item(10, at(2026, 12, 16, 23, 59, m, 59), "b", 0), item(11, at(2026, 12, 17, 0, 0, m, 2), "b", 1),
                    item(1, at(2026, 12, 17, 0, 1, m))], NOW, m),
        order_case("two albums and the items between them",
                   [item(30, at(2026, 12, 17, 9, 0, m), "c", 0), item(31, at(2026, 12, 17, 9, 0, m, 1), "c", 1),
                    item(1, at(2026, 12, 17, 9, 5, m)), item(41, at(2026, 12, 17, 9, 10, m), "d", 1),
                    item(40, at(2026, 12, 17, 9, 10, m, 1), "d", 0), item(42, at(2026, 12, 17, 9, 10, m, 2), "d", 2)],
                   NOW, m),
        order_case("an album of which one item is here is one item",
                   [item(50, at(2026, 12, 17, 9, 0, m), "e", 3), item(1, at(2026, 12, 17, 9, 30, m))], NOW, m),
        order_case("an item later in the log but dated a day before: under its own day, a day once, the log reversed",
                   [item(1, at(2026, 12, 17, 9, 0, m)), item(2, at(2026, 12, 16, 22, 0, m)),
                    item(3, at(2026, 12, 17, 10, 0, m)), item(4, at(2026, 12, 16, 8, 0, m))], NOW, m),
        order_case("the same second: the log's order decides",
                   [item(1, at(2026, 12, 17, 9, 0, m)), item(2, at(2026, 12, 17, 9, 0, m)),
                    item(3, at(2026, 12, 17, 9, 0, m))], NOW, m),
        order_case("an empty tab has no sections", [], NOW, m),
    ]


# ---- section 5: an item that is not here, and the tap ----

THEIR_STATES = {"done": "here", "offered": "waiting", "moving": "coming", "waitsConnection": "coming",
                "stopped": "stopped", "declined": "stopped"}
TAPS = {"photo": "view", "video": "view", "file": "open", "voice": "play", "circle": "message"}
# Version 2 of section 6, item 5: a tap on an item that is not here, where it stands.
IN_PLACE = {"waiting": "download", "stopped": "download", "unshown": "show", "coming": "wait", "preparing": "wait"}


def state_of(kind, ours, transfer, unshown=False):
    """Where an item stands and what a tap on it does: ours is here once its copy for sending is made, whatever its
    sending does; theirs once its bytes are all here, and then still not shown in Khandaq Community until its Show
    (MED-11). Anything not here, and a circle, goes to its message in the chat."""
    if ours:
        state = "preparing" if transfer == "preparing" else "here"
    elif transfer == "done" and unshown:
        state = "unshown"
    else:
        state = THEIR_STATES[transfer]
    tap = TAPS[kind] if state == "here" else "message"
    return state, (None if state == "here" else state), tap


def state_case(name, kind, ours, transfer, unshown=False):
    state, mark, tap = state_of(kind, ours, transfer, unshown)
    given = {"name": name, "kind": kind, "ours": ours, "transfer": transfer}
    if unshown:
        given["unshown"] = True
    given["expect"] = {"state": state, "mark": mark, "tap": tap, "inPlace": IN_PLACE.get(state)}
    return given


def state_cases():
    return [
        state_case("a photo of theirs that is here opens in the viewer", "photo", False, "done"),
        state_case("a video of theirs that is here opens in the viewer", "video", False, "done"),
        state_case("a document of theirs that is here opens as from the chat", "file", False, "done"),
        state_case("a voice note of theirs that is here plays in its row", "voice", False, "done"),
        state_case("a circle that is here goes to its message, where it plays", "circle", False, "done"),
        state_case("a photo of theirs offered and waiting", "photo", False, "offered"),
        state_case("a video of theirs under way", "video", False, "moving"),
        state_case("a file of theirs that waits for its connection is under way", "file", False, "waitsConnection"),
        state_case("a photo of theirs that stopped", "photo", False, "stopped"),
        state_case("a file of theirs declined here", "file", False, "declined"),
        state_case("a voice note of theirs not here yet", "voice", False, "offered"),
        state_case("a circle of theirs under way", "circle", False, "moving"),
        state_case("a photo of Khandaq Community held here and not shown yet", "photo", False, "done", True),
        state_case("a photo of ours while its copy for sending is made", "photo", True, "preparing"),
        state_case("a photo of ours going is here", "photo", True, "moving"),
        state_case("a video of ours waiting for its Accept is here", "video", True, "offered"),
        state_case("a file of ours that did not go is here", "file", True, "stopped"),
        state_case("a voice note of ours sent", "voice", True, "done"),
    ]


def wrong_pending():
    """What in PENDING names no client or no part of the vectors."""
    for client, parts in PENDING.items():
        if client not in CLIENTS:
            yield "pending: unknown client %s" % client
        for part in parts:
            if part not in PARTS:
                yield "pending: %s of %s is no part of the vectors" % (part, client)


def build():
    return {
        "contract": "docs/CHAT-GALLERY.md",
        "version": 1,
        "tabs": list(TABS),
        "pending": PENDING,
        "tab": tab_cases(),
        "shown": shown_cases(),
        "order": order_cases(),
        "state": state_cases(),
    }


def count(made):
    return sum(len(made[part]) for part in PARTS[:4])


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "chat_gallery_vectors.json"
    wrong = list(wrong_pending())
    if wrong:
        sys.exit("\n".join(wrong))
    made = build()
    text = json.dumps(made, ensure_ascii=False, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            sys.exit("%s: not as made; run build_chat_gallery_vectors.py" % path)
        print("%s: as made, %d cases" % (path, count(made)))
        return
    with open(path, "w", encoding="utf-8", newline="\n") as out:
        out.write(text)
    print("%s: %d cases" % (path, count(made)))


if __name__ == "__main__":
    main(sys.argv)
