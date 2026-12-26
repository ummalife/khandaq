#!/usr/bin/env python3
"""The shared cases of docs/MESSAGE-MENU.md: the menu of a message, the line under it, the attach menu, the menu of a
chat's row and the line of reactions of a group's message, as a reference implementation, the cases, and
message_menu_vectors.json, which the tests of the clients read.

    python3 -I build_message_menu_vectors.py [--check] [FILE]     FILE: message_menu_vectors.json next to this script

"menu" cases take what a client knows of a message held down (or clicked with the right button) and say which items its
menu offers, in their order, and whether the quick reactions stand over it. "footer" cases take the mark a message of
ours wears in the log and the times this device kept, and say what the line under the menu shows. "attach" cases take
what a device has and say which items the attach menu offers. "row" cases take a row of the chat list and say which
items its menu offers. "reactions" cases take the reactions a message of a chat keeps and say what the list Who
reacted shows and what the line of reactions at the bottom of its menu says.

What a case comes to is written by hand and must be what the reference says.
"""
import json
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

RULE = "docs/MESSAGE-MENU.md"

CHATS = ("person", "group", "saved")
KINDS = ("text", "photo", "file", "album")
MENU_ITEMS = ("reply", "edit", "pin", "unpin", "copyText", "copyCaption", "copyLink", "copyPhoto", "translate",
              "forward", "saveToSaved", "saveToPhone", "downloadAll", "saveAll", "sendAgain", "cancelSending", "delete",
              "report", "select")
# The clients whose tests read these cases.
CLIENTS = ("android", "ios", "desktop")
# Items of menuItems a client does not offer yet, by a decision docs/MESSAGE-MENU.md section 7 writes down: its test
# takes them out of what each case expects, and nothing else. Save to Saved Messages (version 2): the phones first
# (the owner's rule), the desktop later. Save to phone (version 3): the phones' alone, Android first, iOS next.
PENDING = {"desktop": ["saveToSaved", "saveToPhone"]}
MENU_FACTS = {"chat", "kind", "ours", "words", "link", "here", "editable", "canWrite", "pinned", "translates", "album",
              "inTransit", "picture"}
ALBUM_FACTS = {"waiting", "savable", "failed", "going"}

MARKS = ("none", "transit", "sending", "sent", "delivered", "seen", "failed")
FOOTER_STATES = ("none", "sending", "sent", "delivered", "read")
DAYS = ("today", "yesterday", "thisYear", "otherYear")
# The words of the line, in English; %1 is the time, or the day when there is a %2, which is then the time.
FOOTER_WORDS = {
    "sending": "sending",
    "sent": "sent",
    "deliveredToday": "delivered at %1",
    "deliveredYesterday": "delivered yesterday at %1",
    "deliveredOn": "delivered %1 at %2",
    "delivered": "delivered",
    "readToday": "today at %1",
    "readYesterday": "yesterday at %1",
    "readOn": "%1 at %2",
    "read": "read",
}

DEVICES = ("phone", "computer")
ATTACH_ITEMS = ("gallery", "camera", "video", "file", "location", "screenshot")

ROW_KINDS = ("person", "contact", "group", "community", "saved")
ROW_ITEMS = ("pin", "unpin", "mute", "favorite", "unfavorite", "wallpaper", "info", "select", "inviteToGroup",
             "copyGroupId", "rename", "leaveGroup", "delete", "removeContact")
ROW_FACTS = {"kind", "pinned", "favorite", "joined", "renames", "sharesKey"}

# The line of reactions (section 3.6, version 5, MSG-46). Our own reaction's actor in the stored reactions.
OWN = "-OWN-"
# The emoji, and the faces, a line of reactions shows at most.
LINE_MOST = 3
# The clients whose menu has no line of reactions yet, by a decision section 7 writes down: their tests leave the
# "reactions" cases alone, and the commit that brings the line takes the name out. The desktop shows who reacted with
# MSG-39, after the phones (the owner's rule).
REACTIONS_PENDING = ["desktop"]
REACTION_FACTS = {"chat", "kind", "privateMessage", "rows", "nowSec"}


# ---------------------------------------------------------------------------------------------------------------
# The reference.


def menu(facts):
    """The items of the menu of one message, top to bottom (section 2), and whether the reactions stand over it."""
    chat = facts["chat"]
    kind = facts["kind"]
    # Every message of Saved Messages is ours.
    ours = chat == "saved" or bool(facts.get("ours", False))
    words = bool(facts.get("words", False))
    # A text is always here; a photo, a file or an album is here when all of its bytes are on this device.
    here = kind == "text" or bool(facts.get("here", False))
    album = facts.get("album") or {}
    items = []
    if facts.get("canWrite", True):
        items.append("reply")
    if ours and facts.get("editable", False):
        items.append("edit")
    items.append("unpin" if facts.get("pinned", False) else "pin")
    if words:
        items.append("copyCaption" if kind == "album" else "copyText")
        if facts.get("link", False):
            items.append("copyLink")
        if facts.get("translates", False):
            items.append("translate")
    elif kind == "photo" and here:
        items.append("copyPhoto")
    if (words if kind == "text" else here):
        items.append("forward")
        # Save to Saved Messages: where Forward is, but not in Saved Messages itself (version 2, 16.12.2026).
        if chat != "saved":
            items.append("saveToSaved")
    # Save to phone (version 3, 17.12.2026): a photo, or a file the chat draws as a picture (a video: "picture"), that
    # is here, into the phone's gallery; an album has Save all.
    if kind != "album" and here and (kind == "photo" or facts.get("picture", False)):
        items.append("saveToPhone")
    if kind == "album":
        if album.get("waiting", False):
            items.append("downloadAll")
        if album.get("savable", False):
            items.append("saveAll")
        if ours and album.get("failed", False):
            items.append("sendAgain")
        if ours and album.get("going", False):
            items.append("cancelSending")
    items.append("delete")
    if chat == "group" and not ours:
        items.append("report")
    items.append("select")
    return {"items": items, "reactions": True}


def local(ms, zone):
    """The time ms (since 1970, UTC) on a clock zone minutes east of UTC."""
    return datetime.fromtimestamp(ms / 1000, timezone(timedelta(minutes=zone)))


def day_of(at_ms, now_ms, zone):
    """Which day at_ms was, seen from now_ms, on a clock zone minutes east of UTC (section 3.4)."""
    then = local(at_ms, zone).date()
    now = local(now_ms, zone).date()
    if then == now:
        return "today"
    if then == now - timedelta(days=1):
        return "yesterday"
    return "thisYear" if then.year == now.year else "otherYear"


def footer(facts):
    """The line under the menu of a message (section 3): its state, its mark, its words, the day and the local time."""
    none = {"state": "none", "mark": None, "words": None, "day": None, "local": None}
    mark = facts["mark"]
    if not facts.get("ours", False) or facts["chat"] != "person" or mark in ("none", "failed"):
        return none
    if mark in ("transit", "sending"):
        return {"state": "sending", "mark": mark, "words": "sending", "day": None, "local": None}
    if mark == "sent":
        return {"state": "sent", "mark": mark, "words": "sent", "day": None, "local": None}
    read = mark == "seen"
    at_ms = facts.get("readAtMs" if read else "deliveredAtMs", 0)
    state = "read" if read else "delivered"
    if at_ms <= 0:
        return {"state": state, "mark": mark, "words": state, "day": None, "local": None}
    day = day_of(at_ms, facts["nowMs"], facts["zone"])
    words = {"today": "Today", "yesterday": "Yesterday"}.get(day, "On")
    return {"state": state, "mark": mark, "words": state + words, "day": day,
            "local": local(at_ms, facts["zone"]).strftime("%Y-%m-%d %H:%M")}


def attach(facts):
    """The items of the attach menu, top to bottom (section 4), and whether a group's limit stands over them."""
    phone = facts["device"] == "phone"
    items = []
    if phone:
        items.append("gallery")
    if facts.get("camera", False):
        items.append("camera")
        if facts.get("cameraOneKind", False):
            items.append("video")
    items.append("file")
    if facts.get("location", False):
        items.append("location")
    if not phone:
        items.append("screenshot")
    return {"items": items, "groupLimit": facts["chat"] == "group"}


def row(facts):
    """The items of the menu of a row of the chat list, top to bottom (section 5)."""
    kind = facts["kind"]
    if kind == "contact":
        return ["inviteToGroup", "rename", "removeContact"]
    items = []
    # Khandaq Community is pinned by the product: no Pin, no Unpin.
    if kind != "community":
        items.append("unpin" if facts.get("pinned", False) else "pin")
    if kind == "saved":
        return items + ["select", "delete"]
    present = kind == "person" or facts.get("joined", True)
    if present:
        items.append("mute")
    items.append("unfavorite" if facts.get("favorite", False) else "favorite")
    if present:
        items.append("wallpaper")
    items += ["info", "select"]
    if kind == "person":
        items.append("inviteToGroup")
    # The key of a group that is not by invitation only (main, 10.12.2026: the phones as the desktop).
    if kind in ("group", "community") and present and facts.get("sharesKey", False):
        items.append("copyGroupId")
    if kind == "person" or (kind == "group" and present and facts.get("renames", False)):
        items.append("rename")
    if kind in ("group", "community") and present:
        items.append("leaveGroup")
    items.append("delete")
    if kind == "person":
        items.append("removeContact")
    return items


# ---------------------------------------------------------------------------------------------------------------
# The cases.


def chips(rows):
    """What the chips of a message show (section 3.6): the reactions of its row, or of all the rows of an album and its
    caption, one entry per emoji in the order first seen, each member once per emoji; and the times the rows keep, each
    member's from the first row that keeps one: "t", the time of their newest packet, and "s", when their reaction as
    it stands was given, as this device dates it."""
    entries, sent, given = [], {}, {}
    for one in rows:
        for entry in one:
            if isinstance(entry.get("t"), dict):
                for actor, time in entry["t"].items():
                    sent.setdefault(actor, time)
                for actor, time in (entry.get("s") or {}).items():
                    given.setdefault(actor, time)
                continue
            people = next((them for emoji, them in entries if emoji == entry["e"]), None)
            if people is None:
                people = []
                entries.append((entry["e"], people))
            for actor in entry["p"]:
                if actor and actor not in people:
                    people.append(actor)
    return [(emoji, them) for emoji, them in entries if them], sent, given


def shown_at(sent, given, actor, now_sec):
    """When a reaction was given, as the list writes it (section 3.6): the time this device kept for it ("s"), else the
    time of its packet ("t") never later than now; 0 when neither was kept."""
    if given.get(actor, 0) > 0:
        return given[actor]
    time = sent.get(actor, 0)
    return min(time, now_sec) if time > 0 else 0


def reactions(facts):
    """The rows of Who reacted, top to bottom, each [member, emoji, when given], and the line of reactions at the bottom
    of the menu, or None for none (section 3.6). Only in a group, and never for a private message of one."""
    if facts["chat"] != "group" or facts.get("privateMessage", False):
        return {"rows": [], "line": None}
    entries, sent, given = chips(facts["rows"])
    yours, theirs = [], []
    for emoji, people in entries:
        for actor in people:
            (yours if actor == OWN else theirs).append([actor, emoji, shown_at(sent, given, actor, facts["nowSec"])])
    rows = yours + theirs
    if not rows:
        return {"rows": [], "line": None}
    faces = []
    for actor, _, _ in rows:
        if len(faces) < LINE_MOST and actor not in faces:
            faces.append(actor)
    return {"rows": rows, "line": {"count": len(rows), "emoji": [emoji for emoji, _ in entries][:LINE_MOST],
                                   "faces": faces}}


def at(year, month, day, hour, minute, zone):
    """The time (ms since 1970) a clock zone minutes east of UTC shows as the given date and time."""
    stamp = datetime(year, month, day, hour, minute, tzinfo=timezone(timedelta(minutes=zone)))
    return int(stamp.timestamp() * 1000)


def menu_cases():
    def case(name, items, **facts):
        return {"name": name, "facts": facts, "expect": {"items": items, "reactions": True}}

    text_ours = dict(chat="person", kind="text", ours=True, words=True)
    text_theirs = dict(chat="person", kind="text", ours=False, words=True)
    yield case("m01 a text of ours that may still change",
               ["reply", "edit", "pin", "copyText", "forward", "saveToSaved", "delete", "select"], editable=True,
               **text_ours)
    yield case("m02 a text of theirs with a link, on a device that translates",
               ["reply", "pin", "copyText", "copyLink", "translate", "forward", "saveToSaved", "delete", "select"],
               link=True, translates=True, **text_theirs)
    yield case("m03 a text of ours the edit rules refuse (past 48 hours): no Edit",
               ["reply", "pin", "copyText", "forward", "saveToSaved", "delete", "select"], editable=False, **text_ours)
    yield case("m04 a text of ours that left and waits for its receipt: Delete is offered, Edit is not (X-9 3.1)",
               ["reply", "pin", "copyText", "forward", "saveToSaved", "delete", "select"], editable=False,
               inTransit=True, **text_ours)
    yield case("m05 a pinned text offers Unpin in the place of Pin",
               ["reply", "unpin", "copyText", "forward", "saveToSaved", "delete", "select"], pinned=True, **text_theirs)
    yield case("m06 a photo of theirs without words, here",
               ["reply", "pin", "copyPhoto", "forward", "saveToSaved", "saveToPhone", "delete", "select"],
               chat="person", kind="photo", ours=False, here=True)
    yield case("m07 a photo of theirs without words, not here: no Copy Photo, no Forward",
               ["reply", "pin", "delete", "select"], chat="person", kind="photo", ours=False, here=False)
    yield case("m08 a photo of ours with a caption that may change and has a link: Copy Text, not Copy Photo",
               ["reply", "edit", "pin", "copyText", "copyLink", "forward", "saveToSaved", "saveToPhone", "delete",
                "select"],
               chat="person", kind="photo", ours=True, words=True, link=True, here=True, editable=True)
    yield case("m09 a photo of theirs with a caption, on a device that translates",
               ["reply", "pin", "copyText", "translate", "forward", "saveToSaved", "saveToPhone", "delete", "select"],
               chat="person", kind="photo", ours=False, words=True, here=True, translates=True)
    yield case("m10 a video, a voice note or a file of theirs, here",
               ["reply", "pin", "forward", "saveToSaved", "delete", "select"],
               chat="person", kind="file", ours=False, here=True)
    yield case("m11 a file of theirs offered and not taken: Delete, no Forward", ["reply", "pin", "delete", "select"],
               chat="person", kind="file", ours=False, here=False)
    yield case("m12 a file of ours still going is here: Forward and Delete",
               ["reply", "pin", "forward", "saveToSaved", "delete", "select"], chat="person", kind="file", ours=True,
               here=True, inTransit=True)
    yield case("m13 a text of theirs in a group",
               ["reply", "pin", "copyText", "forward", "saveToSaved", "delete", "report", "select"],
               chat="group", kind="text", ours=False, words=True)
    yield case("m14 a text of ours in a group that may still change",
               ["reply", "edit", "pin", "copyText", "forward", "saveToSaved", "delete", "select"],
               chat="group", kind="text", ours=True, words=True, editable=True)
    yield case("m15 a text of theirs in a group where we may only read: no Reply",
               ["pin", "copyText", "forward", "saveToSaved", "delete", "report", "select"],
               chat="group", kind="text", ours=False, words=True, canWrite=False)
    yield case("m16 a photo of Khandaq Community waiting for its tap is not here",
               ["reply", "pin", "delete", "report", "select"], chat="group", kind="photo", ours=False, here=False)
    yield case("m17 a file of theirs in a group, here",
               ["reply", "pin", "forward", "saveToSaved", "delete", "report", "select"],
               chat="group", kind="file", ours=False, here=True)
    yield case("m18 a note of Saved Messages: Reply and the reactions too",
               ["reply", "edit", "pin", "copyText", "forward", "delete", "select"],
               chat="saved", kind="text", words=True, editable=True)
    yield case("m19 a photo without words in Saved Messages",
               ["reply", "pin", "copyPhoto", "forward", "saveToPhone", "delete", "select"],
               chat="saved", kind="photo", here=True)
    yield case("m20 an album of theirs, every item here, its caption with a link, on a device that translates",
               ["reply", "pin", "copyCaption", "copyLink", "translate", "forward", "saveToSaved", "saveAll", "delete",
                "select"],
               chat="person", kind="album", ours=False, words=True, link=True, translates=True, here=True,
               album={"savable": True})
    yield case("m21 an album of theirs without a caption, one item still offered, one here",
               ["reply", "pin", "downloadAll", "saveAll", "delete", "select"],
               chat="person", kind="album", ours=False, here=False, album={"waiting": True, "savable": True})
    yield case("m22 an album of ours with a caption that may change and an item that failed",
               ["reply", "edit", "pin", "copyCaption", "forward", "saveToSaved", "saveAll", "sendAgain", "delete",
                "select"],
               chat="person", kind="album", ours=True, words=True, editable=True, here=True,
               album={"savable": True, "failed": True})
    yield case("m23 an album of ours still going into a group",
               ["reply", "pin", "forward", "saveToSaved", "saveAll", "cancelSending", "delete", "select"],
               chat="group", kind="album", ours=True, here=True, inTransit=True,
               album={"savable": True, "going": True})
    yield case("m24 an album of theirs in a group, nothing of it here yet",
               ["reply", "pin", "copyCaption", "downloadAll", "delete", "report", "select"],
               chat="group", kind="album", ours=False, words=True, here=False, album={"waiting": True})
    yield case("m25 an album of theirs in a group where we may only read",
               ["pin", "forward", "saveToSaved", "saveAll", "delete", "report", "select"],
               chat="group", kind="album", ours=False, here=True, canWrite=False, album={"savable": True})
    yield case("m26 a text with no words to show (only marks a client takes away)",
               ["reply", "pin", "delete", "select"],
               chat="person", kind="text", ours=False, words=False)
    yield case("m27 a pinned photo of ours with a caption past the edit rules",
               ["reply", "unpin", "copyText", "forward", "saveToSaved", "saveToPhone", "delete", "select"],
               chat="person", kind="photo", ours=True, words=True, here=True, editable=False, pinned=True)
    yield case("m28 an album of Saved Messages with a caption that may change",
               ["reply", "edit", "pin", "copyCaption", "forward", "saveAll", "delete", "select"],
               chat="saved", kind="album", words=True, editable=True, here=True, album={"savable": True})
    yield case("m29 a photo of theirs in a group failed to come and was never here: no Copy Photo",
               ["reply", "pin", "delete", "report", "select"], chat="group", kind="photo", ours=False, here=False)
    yield case("m30 a text of ours in a group the edit rules refuse (a private message of the group is one)",
               ["reply", "pin", "copyText", "forward", "saveToSaved", "delete", "select"],
               chat="group", kind="text", ours=True, words=True, editable=False)
    yield case("m31 a text of ours that never left: Edit changes it in place, Delete stops it (X-9 3.1)",
               ["reply", "edit", "pin", "copyText", "forward", "saveToSaved", "delete", "select"],
               editable=True, inTransit=True, **text_ours)
    # Version 2 (16.12.2026): Save to Saved Messages stands right after Forward, only where Forward is, never in Saved
    # Messages itself.
    yield case("m32 a voice note of theirs in a group, not here yet: neither Forward nor Save to Saved Messages",
               ["reply", "pin", "delete", "report", "select"], chat="group", kind="file", ours=False, here=False)
    yield case("m33 a file of Saved Messages, here: Forward, and no Save to Saved Messages where it is kept already",
               ["reply", "pin", "forward", "delete", "select"], chat="saved", kind="file", here=True)
    # Version 3 (17.12.2026, the phones): Save to phone for a photo or a video that is here, after Save to Saved
    # Messages; a file that is no picture and anything not here has none; an album keeps Save all.
    yield case("m34 a video of theirs, here: Save to phone",
               ["reply", "pin", "forward", "saveToSaved", "saveToPhone", "delete", "select"],
               chat="person", kind="file", ours=False, here=True, picture=True)
    yield case("m35 a video of ours still going into a group is here: Save to phone",
               ["reply", "pin", "forward", "saveToSaved", "saveToPhone", "delete", "select"],
               chat="group", kind="file", ours=True, here=True, picture=True, inTransit=True)
    yield case("m36 a video of theirs in a group, not here yet: no Save to phone",
               ["reply", "pin", "delete", "report", "select"],
               chat="group", kind="file", ours=False, here=False, picture=True)


def footer_cases():
    moscow, utc, new_york, india = 180, 0, -300, 330
    now = at(2026, 12, 10, 15, 0, moscow)

    def case(name, expect, **facts):
        facts.setdefault("chat", "person")
        facts.setdefault("ours", True)
        facts.setdefault("kind", "text")
        facts.setdefault("nowMs", now)
        facts.setdefault("zone", moscow)
        full = {"state": "none", "mark": None, "words": None, "day": None, "local": None}
        full.update(expect)
        return {"name": name, "facts": facts, "expect": full}

    yield case("f01 waiting for the person (amber clock)", {"state": "sending", "mark": "transit", "words": "sending"},
               mark="transit")
    yield case("f02 leaving now (faint clock)", {"state": "sending", "mark": "sending", "words": "sending"},
               mark="sending")
    yield case("f03 left this device, no receipt yet (one check): sent",
               {"state": "sent", "mark": "sent", "words": "sent"}, mark="sent")
    yield case("f04 delivered today", {"state": "delivered", "mark": "delivered", "words": "deliveredToday",
                                       "day": "today", "local": "2026-12-10 14:05"},
               mark="delivered", deliveredAtMs=at(2026, 12, 10, 14, 5, moscow))
    yield case("f05 delivered yesterday a minute before midnight",
               {"state": "delivered", "mark": "delivered", "words": "deliveredYesterday", "day": "yesterday",
                "local": "2026-12-09 23:59"}, mark="delivered", deliveredAtMs=at(2026, 12, 9, 23, 59, moscow))
    yield case("f06 delivered on a day before, this year",
               {"state": "delivered", "mark": "delivered", "words": "deliveredOn", "day": "thisYear",
                "local": "2026-11-12 09:05"}, mark="delivered", deliveredAtMs=at(2026, 11, 12, 9, 5, moscow))
    yield case("f07 delivered in another year: the day with its year",
               {"state": "delivered", "mark": "delivered", "words": "deliveredOn", "day": "otherYear",
                "local": "2025-11-12 09:05"}, mark="delivered", deliveredAtMs=at(2025, 11, 12, 9, 5, moscow))
    yield case("f08 delivered, its time not kept (before this version)",
               {"state": "delivered", "mark": "delivered", "words": "delivered"}, mark="delivered", deliveredAtMs=0)
    yield case("f09 read today", {"state": "read", "mark": "seen", "words": "readToday", "day": "today",
                                  "local": "2026-12-10 14:59"},
               mark="seen", readAtMs=at(2026, 12, 10, 14, 59, moscow), deliveredAtMs=at(2026, 12, 10, 14, 0, moscow))
    yield case("f10 read yesterday", {"state": "read", "mark": "seen", "words": "readYesterday", "day": "yesterday",
                                      "local": "2026-12-09 08:30"},
               mark="seen", readAtMs=at(2026, 12, 9, 8, 30, moscow))
    yield case("f11 read on a day before, this year", {"state": "read", "mark": "seen", "words": "readOn",
                                                        "day": "thisYear", "local": "2026-01-02 00:00"},
               mark="seen", readAtMs=at(2026, 1, 2, 0, 0, moscow))
    yield case("f12 read, its time not kept: read, never seen",
               {"state": "read", "mark": "seen", "words": "read"}, mark="seen", readAtMs=0,
               deliveredAtMs=at(2026, 12, 10, 14, 0, moscow))
    yield case("f13 not sent: no line, the row has Retry", {}, mark="failed")
    yield case("f14 a message of theirs: no line", {}, mark="none", ours=False)
    yield case("f15 a group: no line", {}, chat="group", mark="delivered",
               deliveredAtMs=at(2026, 12, 10, 14, 5, moscow))
    yield case("f16 Saved Messages: no line", {}, chat="saved", mark="none")
    yield case("f17 just after midnight on 1 January: the last minutes of 31 December are yesterday",
               {"state": "read", "mark": "seen", "words": "readYesterday", "day": "yesterday",
                "local": "2025-12-31 23:50"},
               mark="seen", nowMs=at(2026, 1, 1, 0, 30, moscow), readAtMs=at(2025, 12, 31, 23, 50, moscow))
    yield case("f18 the same two moments on a clock at UTC are one day",
               {"state": "read", "mark": "seen", "words": "readToday", "day": "today", "local": "2025-12-31 20:50"},
               mark="seen", nowMs=at(2026, 1, 1, 0, 30, moscow), readAtMs=at(2025, 12, 31, 23, 50, moscow), zone=utc)
    yield case("f19 a clock west of UTC", {"state": "delivered", "mark": "delivered", "words": "deliveredYesterday",
                                           "day": "yesterday", "local": "2026-12-09 23:10"},
               mark="delivered", zone=new_york, nowMs=at(2026, 12, 10, 1, 0, new_york),
               deliveredAtMs=at(2026, 12, 9, 23, 10, new_york))
    yield case("f20 a file of ours delivered: the time its transfer ended", {"state": "delivered", "mark": "delivered",
                                                                           "words": "deliveredToday", "day": "today",
                                                                           "local": "2026-12-10 12:40"},
               kind="file", mark="delivered", deliveredAtMs=at(2026, 12, 10, 12, 40, moscow))
    yield case("f21 a file of ours still going to the person (one check)", {"state": "sent", "mark": "sent",
                                                                           "words": "sent"}, kind="file", mark="sent")
    yield case("f22 a clock half an hour off the hour", {"state": "delivered", "mark": "delivered",
                                                         "words": "deliveredYesterday", "day": "yesterday",
                                                         "local": "2026-12-09 23:50"},
               mark="delivered", zone=india, nowMs=at(2026, 12, 10, 0, 20, india),
               deliveredAtMs=at(2026, 12, 9, 23, 50, india))
    yield case("f23 read in another year a few days ago", {"state": "read", "mark": "seen", "words": "readOn",
                                                           "day": "otherYear", "local": "2025-12-30 10:00"},
               mark="seen", nowMs=at(2026, 1, 3, 9, 0, moscow), readAtMs=at(2025, 12, 30, 10, 0, moscow))


def attach_cases():
    def case(name, items, limit, **facts):
        return {"name": name, "facts": facts, "expect": {"items": items, "groupLimit": limit}}

    yield case("a01 a phone whose camera takes a photo and a video (iOS), a person",
               ["gallery", "camera", "file", "location"], False,
               device="phone", chat="person", camera=True, location=True)
    yield case("a02 a phone whose system camera takes one kind at a time (Android), a person",
               ["gallery", "camera", "video", "file", "location"], False,
               device="phone", chat="person", camera=True, cameraOneKind=True, location=True)
    yield case("a03 iOS in a group: the same menu, the group's limit over it",
               ["gallery", "camera", "file", "location"], True,
               device="phone", chat="group", camera=True, location=True)
    yield case("a04 Android in a group", ["gallery", "camera", "video", "file", "location"], True,
               device="phone", chat="group", camera=True, cameraOneKind=True, location=True)
    yield case("a05 a phone with no camera", ["gallery", "file", "location"], False,
               device="phone", chat="person", camera=False, location=True)
    yield case("a06 Saved Messages on a phone", ["gallery", "camera", "file", "location"], False,
               device="phone", chat="saved", camera=True, location=True)
    yield case("a07 a computer, a person", ["file", "screenshot"], False, device="computer", chat="person")
    yield case("a08 a computer, a group", ["file", "screenshot"], True, device="computer", chat="group")
    yield case("a09 a computer once it takes pictures and locations (MED-07, MED-08)",
               ["camera", "file", "location", "screenshot"], False,
               device="computer", chat="person", camera=True, location=True)


def row_cases():
    def case(name, items, **facts):
        return {"name": name, "facts": facts, "expect": items}

    yield case("r01 a person", ["pin", "mute", "favorite", "wallpaper", "info", "select", "inviteToGroup", "rename",
                                "delete", "removeContact"], kind="person")
    yield case("r02 a person pinned and in favorites", ["unpin", "mute", "unfavorite", "wallpaper", "info", "select",
                                                         "inviteToGroup", "rename", "delete", "removeContact"],
               kind="person", pinned=True, favorite=True)
    yield case("r03 a contact with no conversation yet (a row iOS lists)", ["inviteToGroup", "rename", "removeContact"],
               kind="contact")
    yield case("r04 a group that shares its key, whose name our role may change",
               ["pin", "mute", "favorite", "wallpaper", "info", "select", "copyGroupId", "rename", "leaveGroup",
                "delete"], kind="group", joined=True, renames=True, sharesKey=True)
    yield case("r05 a group by invitation only, whose name our role may not change",
               ["pin", "mute", "favorite", "wallpaper", "info", "select", "leaveGroup", "delete"],
               kind="group", joined=True, renames=False, sharesKey=False)
    yield case("r06 a group this device left, still listed", ["pin", "favorite", "info", "select", "delete"],
               kind="group", joined=False, renames=True, sharesKey=True)
    yield case("r07 Khandaq Community: no Pin, no Rename", ["mute", "favorite", "wallpaper", "info", "select",
                                                            "copyGroupId", "leaveGroup", "delete"],
               kind="community", joined=True, sharesKey=True)
    yield case("r08 Saved Messages, pinned", ["unpin", "select", "delete"], kind="saved", pinned=True)
    yield case("r09 Saved Messages, unpinned", ["pin", "select", "delete"], kind="saved", pinned=False)
    yield case("r10 a group pinned, in favorites", ["unpin", "mute", "unfavorite", "wallpaper", "info", "select",
                                                    "copyGroupId", "leaveGroup", "delete"],
               kind="group", pinned=True, favorite=True, sharesKey=True)
    yield case("r11 a group by invitation only, whose name our role may change",
               ["pin", "mute", "favorite", "wallpaper", "info", "select", "rename", "leaveGroup", "delete"],
               kind="group", joined=True, renames=True, sharesKey=False)


def reaction_cases():
    now = 1766750400  # 26.12.2026 12:00 UTC
    thumb, heart, down, fire = "\U0001F44D", "\u2764\uFE0F", "\U0001F44E", "\U0001F525"
    a, b, c, d, e = ("%s" % letter * 64 for letter in "ABCDE")

    def case(name, rows_expected, line, **facts):
        facts.setdefault("chat", "group")
        facts.setdefault("kind", "text")
        facts.setdefault("nowSec", now)
        return {"name": name, "facts": facts, "expect": {"rows": rows_expected, "line": line}}

    def times(sent=None, given=None):
        entry = {"e": "", "p": [], "t": sent or {}}
        if given:
            entry["s"] = given
        return entry

    yield case("x01 a group's text: ours on top, then the others in the order of the chips; each when it was given",
               [[OWN, thumb, now - 60], [b, heart, now - 600], [a, thumb, now - 7200]],
               {"count": 3, "emoji": [heart, thumb], "faces": [OWN, b, a]},
               rows=[[{"e": heart, "p": [b]}, {"e": thumb, "p": [a, OWN]},
                      times({a: now - 7200, b: now - 600}, {a: now - 7200, OWN: now - 60})]])
    yield case("x02 a member's clock ahead: the time it came here, and for an older record never later than now",
               [[a, thumb, now - 30], [b, thumb, now]], {"count": 2, "emoji": [thumb], "faces": [a, b]},
               rows=[[{"e": thumb, "p": [a, b]}, times({a: now + 3600, b: now + 7200}, {a: now - 30})]])
    yield case("x03 no time kept (a build before 01.12.2026, a profile copy): the row says none",
               [[c, fire, 0]], {"count": 1, "emoji": [fire], "faces": [c]},
               rows=[[{"e": fire, "p": [c]}]])
    yield case("x04 an album: its rows and caption, a member once per emoji, a time from the first row with one",
               [[a, thumb, now - 900], [c, thumb, 0], [a, heart, now - 900], [b, heart, now - 200]],
               {"count": 4, "emoji": [thumb, heart], "faces": [a, c, b]}, kind="album",
               rows=[[{"e": thumb, "p": [a]}, times({a: now - 900}, {a: now - 900})],
                     [{"e": heart, "p": [a, b]}, times({b: now - 200}, {b: now - 200})],
                     [{"e": thumb, "p": [c, a]}]])
    yield case("x05 more than three emoji and members: three of each on the line, every reaction counted",
               [[OWN, fire, 0], [a, thumb, 0], [b, thumb, 0], [c, heart, 0], [d, down, 0], [e, fire, 0]],
               {"count": 6, "emoji": [thumb, heart, down], "faces": [OWN, a, b]},
               rows=[[{"e": thumb, "p": [a, b]}, {"e": heart, "p": [c]}, {"e": down, "p": [d]},
                      {"e": fire, "p": [e, OWN]}]])
    yield case("x06 our reaction alone, its time kept when it was picked", [[OWN, heart, now - 5]],
               {"count": 1, "emoji": [heart], "faces": [OWN]},
               rows=[[{"e": heart, "p": [OWN]}, times(None, {OWN: now - 5})]])
    yield case("x07 every reaction taken back, their times still kept: no line", [], None,
               rows=[[times({a: now - 100}, {a: now - 100})]])
    yield case("x08 a chat with a person: no line, its chips say whose a reaction is by their ground", [], None,
               chat="person", rows=[[{"e": thumb, "p": [OWN, a]}]])
    yield case("x09 Saved Messages: no line", [], None, chat="saved", rows=[[{"e": thumb, "p": [OWN]}]])
    yield case("x10 a private message of a group, which takes no reactions: no line", [], None,
               privateMessage=True, rows=[[{"e": thumb, "p": [a]}]])


# ---------------------------------------------------------------------------------------------------------------
# The check.


def in_order(items, order):
    """Whether items stand in the order of order, each at most once."""
    places = [order.index(item) for item in items if item in order]
    return len(places) == len(items) and places == sorted(set(places))


def wrong_facts(case):
    facts = case["facts"]
    if set(facts) - MENU_FACTS or set(facts.get("album") or {}) - ALBUM_FACTS:
        yield "%s: unknown fact" % case["name"]
    if facts["chat"] not in CHATS or facts["kind"] not in KINDS:
        yield "%s: unknown chat or kind" % case["name"]
    if facts.get("link") and not facts.get("words"):
        yield "%s: a link without words" % case["name"]
    if facts.get("editable") and facts["kind"] != "text" and not facts.get("words"):
        yield "%s: a caption that may change and no caption" % case["name"]
    if facts["kind"] == "text" and "here" in facts:
        yield "%s: a text is always here" % case["name"]
    if facts.get("album") and facts["kind"] != "album":
        yield "%s: album facts of no album" % case["name"]
    album = facts.get("album") or {}
    if facts["kind"] == "album" and facts.get("here") and (album.get("waiting") or not album.get("savable")):
        yield "%s: an album all here waits for nothing and has items to save" % case["name"]


def wrong_pending():
    for client, items in PENDING.items():
        if client not in CLIENTS:
            yield "pending: unknown client %s" % client
        for item in items:
            if item not in MENU_ITEMS:
                yield "pending: %s of %s is no item of the menu" % (item, client)


def wrong_cases(cases):
    for case in cases["menu"]:
        yield from wrong_facts(case)
        got = menu(case["facts"])
        if got != case["expect"] or not in_order(got["items"], MENU_ITEMS):
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
    for case in cases["footer"]:
        facts = case["facts"]
        if facts["mark"] not in MARKS or facts["chat"] not in CHATS:
            yield "%s: unknown mark or chat" % case["name"]
        got = footer(facts)
        if got != case["expect"] or got["state"] not in FOOTER_STATES or got["day"] not in DAYS + (None,):
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
        if got["words"] is not None and got["words"] not in FOOTER_WORDS:
            yield "%s: words %s are not in FOOTER_WORDS" % (case["name"], got["words"])
    for case in cases["attach"]:
        if case["facts"]["device"] not in DEVICES or case["facts"]["chat"] not in CHATS:
            yield "%s: unknown device or chat" % case["name"]
        got = attach(case["facts"])
        if got != case["expect"] or not in_order(got["items"], ATTACH_ITEMS):
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
    for case in cases["row"]:
        if case["facts"]["kind"] not in ROW_KINDS or set(case["facts"]) - ROW_FACTS:
            yield "%s: unknown kind or fact" % case["name"]
        got = row(case["facts"])
        if got != case["expect"] or not in_order(got, ROW_ITEMS):
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
    for case in cases["reactions"]:
        facts = case["facts"]
        if set(facts) - REACTION_FACTS or facts["chat"] not in CHATS or facts["kind"] not in KINDS:
            yield "%s: unknown fact, chat or kind" % case["name"]
        if facts["kind"] != "album" and len(facts["rows"]) != 1:
            yield "%s: a message that is no album has one row" % case["name"]
        got = reactions(facts)
        if got != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], json.dumps(got, ensure_ascii=False))
        line = got["line"]
        if line is not None and (line["count"] != len(got["rows"]) or len(line["emoji"]) > LINE_MOST
                                 or len(line["faces"]) > LINE_MOST):
            yield "%s: the line counts the rows of the list, three emoji and faces at most" % case["name"]
    for client in REACTIONS_PENDING:
        if client not in CLIENTS:
            yield "reactionsPending: unknown client %s" % client
    for kind in ("menu", "footer", "attach", "row", "reactions"):
        names = [case["name"] for case in cases[kind]]
        if len(names) != len(set(names)):
            yield "%s: two cases with one name" % kind


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("message_menu_vectors.json"))]
    cases = {"menu": list(menu_cases()), "footer": list(footer_cases()), "attach": list(attach_cases()),
             "row": list(row_cases()), "reactions": list(reaction_cases())}
    wrong = list(wrong_pending()) + list(wrong_cases(cases))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": RULE, "menuItems": list(MENU_ITEMS), "pending": PENDING,
                       "footerStates": list(FOOTER_STATES),
                       "footerWords": FOOTER_WORDS, "days": list(DAYS), "attachItems": list(ATTACH_ITEMS),
                       "rowItems": list(ROW_ITEMS), "reactionsPending": REACTIONS_PENDING, "cases": cases},
                      ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            try:
                with open(path, encoding="utf-8") as handle:
                    if handle.read() != text:
                        print("%s is not what build_message_menu_vectors.py writes" % path, file=sys.stderr)
                        return 1
            except FileNotFoundError:
                print("%s is missing" % path, file=sys.stderr)
                return 1
        else:
            with open(path, "w", encoding="utf-8", newline="\n") as handle:
                handle.write(text)
    print("%d menu, %d footer, %d attach, %d row, %d reactions cases" % tuple(
        len(cases[k]) for k in ("menu", "footer", "attach", "row", "reactions")))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
