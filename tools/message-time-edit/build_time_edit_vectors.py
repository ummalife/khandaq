#!/usr/bin/env python3
"""The shared cases of docs/MESSAGE-TIME-AND-EDITS.md: the clock a message's time is written in, and when a text of ours
may be edited, as a reference implementation, the cases, and time_edit_vectors.json, which the tests of the clients
read.

    python3 -I build_time_edit_vectors.py [--check] [FILE]     FILE: time_edit_vectors.json next to this script

"cycle" cases take the system's 12 or 24 hour setting and the default of its region and say which clock the app writes
in. "clock" cases take a time of day and the clock and say the hour, the minute and the half of the day the words
write, never the seconds. "edit" cases take what a client knows of a message and say whether its menu offers Edit and
how the edit goes: on this device only, in place before the text leaves, or as the edit packet. "forward" cases
(version 3, inbox #154) are edit cases of a forwarded text (its words open with the header lines of a forward, as
tools/forwards reads them), which is never edited, in Saved Messages too: a list of their own, so that a client reads
them once it has the rule. "shown" cases (version 4, inbox #198) take what a client knows of a message (the chat, ours,
its kind, the time it says it was sent and when it came here) and say the one moment it is dated by, wherever it is
shown and in the head of a reply to it (section 2.4). Version 5 (GRP-24, inbox #141): a group's file says the time it
was sent, the `created` of its packets (docs/LARGE-FILES.md section 12, whole seconds), and is dated by it as a text of
a group's history is (s12 to s16).
Version 6 (section 2.5): a text of a group that waited on its author's device says when it was written in a packet of
its own, `02 69`; "written" cases hold the packet, the packets a reader drops, whether a text of ours sends it and
what a text is dated by once it came (and s17 to s21 of "shown").
Version 9 (task 50, MSG-44, docs/LONG-TEXTS.md 6.1): a text that went whole in chunks (the packets 182) is one message
with one hash, edited as any other text of ours that reached them (e11).
Version 10 (task 50, MSG-44, docs/LONG-TEXTS.md 7.6): a text of a group that went as a whole of more than one part has
no Edit; one that waits for its group changes in place as any other. "whole" cases, a list of their own, so that a
client reads them once it has the rule; `parts` is how many parts its whole goes or went in.
Version 11 (section 2.4.3, a tester's report on Android): a person's text that came while the link to its person had
stood for 60 s, or that quotes a message standing after its second, came live as one in its window of 2 s does: it
stands where it came and is dated by its second, never more than 2 s before it came; the head of a reply to a person's
text carries the second the text says. "place" cases, a list of their own for the same reason, take what a client
knows of such a text as it comes and say where it stands, the moment it is dated by and the time of the head; "shown"
cases of a person's text are of texts that came late or within the window.

What a case comes to is written by hand and must be what the reference says.
"""
import json
import sys
from pathlib import Path

RULE = "docs/MESSAGE-TIME-AND-EDITS.md"

SETTINGS = ("24", "12", "auto")
CYCLES = ("h23", "h12")

CHATS = ("person", "group", "saved")
KINDS = ("text", "caption", "location", "call")
# Where a text of ours is on its way: queued (it never left this device), left (handed to the network, no receipt
# yet), delivered, read, failed (the network refused it). In a group: queued (it has no message id yet) or sent.
STATES = {"person": ("queued", "left", "delivered", "read", "failed"),
          "group": ("queued", "sent", "failed"),
          "saved": ("saved",)}
EDIT_FACTS = {"chat", "ours", "kind", "state", "groupPrivate", "chunked", "wordsApart", "forwarded", "ageMs", "parts"}
HOWS = ("local", "inPlace", "packet")
HOUR_MS = 60 * 60 * 1000
WINDOW_MS = 48 * HOUR_MS
MINUTE_MS = 60 * 1000
SHOWN_FACTS = {"chat", "ours", "kind", "sentMs", "arrivedMs"}
SHOWN_KINDS = ("text", "file", "call")
# 14.12.2026 15:00 UTC, the day of the testers' report's answer.
AT = 1_797_260_400_000
# Version 6: the packet 02 69 (section 2.5).
MAGIC = bytes.fromhex("667788113435")
WRITTEN_ID = 0x69
WRITTEN_LENGTH = 48
WRITTEN_WAIT_MS = 10 * 1000
WRITTEN_HOLD_MS = 60 * 1000
WRITTEN_HELD = 64
WRITTEN_OLDEST_MS = 30 * 24 * HOUR_MS
TAKES_FACTS = {"authorKey", "messageId", "arrivedMs", "sentMs", "fromKey", "anchorId", "writtenMs"}
# Version 11: where a person's text stands (section 2.4.3).
LIVE_WINDOW_MS = 2 * 1000
LINK_STOOD_MS = 60 * 1000
PLACE_FACTS = {"sentMs", "arrivedMs", "linkMs", "quotedMs"}
STANDS = ("came", "second")


# ---------------------------------------------------------------------------------------------------------------
# The reference.


def cycle(facts):
    """The clock of the app (section 2.1): the system's setting, else the default of the system's region."""
    setting = facts["setting"]
    if setting == "24":
        return "h23"
    if setting == "12":
        return "h12"
    return facts["regionDefault"]


def clock(facts):
    """What the words of a time of day write (section 2.2): the hour, the minute, the half of the day; no seconds."""
    hour, minute = facts["hour"], facts["minute"]
    if facts["cycle"] == "h23":
        return {"hour": hour, "minute": minute, "dayPeriod": None, "seconds": False}
    return {"hour": hour % 12 or 12, "minute": minute, "dayPeriod": "am" if hour < 12 else "pm", "seconds": False}


def edit(facts):
    """Whether the menu offers Edit, and how the edit goes (section 3)."""
    no = {"editable": False, "how": None}
    chat = facts["chat"]
    ours = chat == "saved" or facts.get("ours", False)
    # A location, a call line and a private message of a group are never edited; nor is a text whose words cannot be
    # told from the markup before them.
    if not ours or facts["kind"] in ("location", "call") or facts.get("groupPrivate", False):
        return no
    if not facts.get("wordsApart", True):
        return no
    # Nor a forwarded text: its words are another's as they came, a note of Saved Messages too (inbox #154).
    if facts.get("forwarded", False):
        return no
    if chat == "saved":
        return {"editable": True, "how": "local"}
    state = facts["state"]
    if state == "queued":
        # Nobody has seen it: its words change before it leaves, at any age.
        return {"editable": True, "how": "inPlace"}
    # Version 10: nor a group's whole of more than one part that went (docs/LONG-TEXTS.md 7.6, rule 1): 0x41 names
    # one message.
    if chat == "group" and facts.get("parts", 1) > 1:
        return no
    # Version 9: a text that went in chunks is edited as any other (docs/LONG-TEXTS.md 6.1, rule 3).
    reached = state in ("delivered", "read") if chat == "person" else state == "sent"
    if not reached or facts["ageMs"] >= WINDOW_MS:
        return no
    return {"editable": True, "how": "packet"}


# ---------------------------------------------------------------------------------------------------------------
# The cases.


def cycle_cases():
    def case(name, expect, **facts):
        return {"name": name, "facts": facts, "expect": expect}

    yield case("c1 the system says 24 hours in a region of 12", "h23", setting="24", regionDefault="h12")
    yield case("c2 the system says 12 hours in a region of 24", "h12", setting="12", regionDefault="h23")
    yield case("c3 automatic in a region of 12 (en-US)", "h12", setting="auto", regionDefault="h12")
    yield case("c4 automatic in a region of 24 (ru-RU)", "h23", setting="auto", regionDefault="h23")


def clock_cases():
    def case(name, expect, **facts):
        full = {"seconds": False}
        full.update(expect)
        return {"name": name, "facts": facts, "expect": full}

    for cyc in CYCLES:
        twelve = cyc == "h12"
        yield case("k %s 15:32:07, the seconds never written" % cyc,
                   {"hour": 3 if twelve else 15, "minute": 32, "dayPeriod": "pm" if twelve else None},
                   cycle=cyc, hour=15, minute=32, second=7)
        yield case("k %s 09:05:00" % cyc, {"hour": 9, "minute": 5, "dayPeriod": "am" if twelve else None},
                   cycle=cyc, hour=9, minute=5, second=0)
        yield case("k %s 00:30:59, half past midnight" % cyc,
                   {"hour": 12 if twelve else 0, "minute": 30, "dayPeriod": "am" if twelve else None},
                   cycle=cyc, hour=0, minute=30, second=59)
        yield case("k %s 12:30:00, half past noon" % cyc,
                   {"hour": 12, "minute": 30, "dayPeriod": "pm" if twelve else None},
                   cycle=cyc, hour=12, minute=30, second=0)
        yield case("k %s 23:59:59" % cyc, {"hour": 11 if twelve else 23, "minute": 59,
                                           "dayPeriod": "pm" if twelve else None},
                   cycle=cyc, hour=23, minute=59, second=59)


def edit_cases():
    def case(name, editable, how, **facts):
        return {"name": name, "facts": facts, "expect": {"editable": editable, "how": how}}

    hour = HOUR_MS
    yield case("e01 a note of Saved Messages a year old", True, "local", chat="saved", kind="text", state="saved",
               ageMs=400 * 24 * hour)
    yield case("e02 a text of ours delivered an hour ago", True, "packet", chat="person", ours=True, kind="text",
               state="delivered", ageMs=hour)
    yield case("e03 a text of ours read, a minute before the 48 hours end", True, "packet", chat="person", ours=True,
               kind="text", state="read", ageMs=WINDOW_MS - 60 * 1000)
    yield case("e04 a text of ours delivered 48 hours ago", False, None, chat="person", ours=True, kind="text",
               state="delivered", ageMs=WINDOW_MS)
    yield case("e05 a text of ours that never left: changed in place", True, "inPlace", chat="person", ours=True,
               kind="text", state="queued", ageMs=hour)
    yield case("e06 a text of ours that has waited five days: still in place", True, "inPlace", chat="person",
               ours=True, kind="text", state="queued", ageMs=5 * 24 * hour)
    yield case("e07 a text of ours that left and has no receipt yet", False, None, chat="person", ours=True,
               kind="text", state="left", ageMs=60 * 1000)
    yield case("e08 a text of ours the network refused", False, None, chat="person", ours=True, kind="text",
               state="failed", ageMs=hour)
    yield case("e09 a text of theirs", False, None, chat="person", ours=False, kind="text", state="delivered",
               ageMs=hour)
    yield case("e10 a location of ours", False, None, chat="person", ours=True, kind="location", state="delivered",
               ageMs=hour)
    yield case("e11 a long text of ours that went whole in chunks, edited as any other (version 9)", True, "packet",
               chat="person", ours=True, kind="text", state="delivered", chunked=True, ageMs=hour)
    yield case("e12 a text whose words cannot be told from the markup before them", False, None, chat="person",
               ours=True, kind="text", state="delivered", wordsApart=False, ageMs=hour)
    yield case("e13 a text of ours in a group, with its message id", True, "packet", chat="group", ours=True,
               kind="text", state="sent", ageMs=hour)
    yield case("e14 a text of ours waiting for its group: changed in place", True, "inPlace", chat="group", ours=True,
               kind="text", state="queued", ageMs=hour)
    yield case("e15 a text of ours in a group 48 hours old", False, None, chat="group", ours=True, kind="text",
               state="sent", ageMs=WINDOW_MS)
    yield case("e16 a private message of ours in a group", False, None, chat="group", ours=True, kind="text",
               state="sent", groupPrivate=True, ageMs=hour)
    yield case("e17 a location of ours in a group", False, None, chat="group", ours=True, kind="location",
               state="sent", ageMs=hour)
    yield case("e18 a location in Saved Messages", False, None, chat="saved", kind="location", state="saved",
               ageMs=hour)
    yield case("e19 the caption of a photo of ours, delivered (MSG-27)", True, "packet", chat="person", ours=True,
               kind="caption", state="delivered", ageMs=hour)
    yield case("e20 a call line of ours", False, None, chat="person", ours=True, kind="call", state="delivered",
               ageMs=hour)
    yield case("e21 a text of a group member", False, None, chat="group", ours=False, kind="text", state="sent",
               ageMs=hour)
    yield case("e22 a text of ours in a group the network refused", False, None, chat="group", ours=True, kind="text",
               state="failed", ageMs=hour)
    yield case("e23 a long note of Saved Messages", True, "local", chat="saved", kind="text", state="saved",
               chunked=True, ageMs=hour)


def forward_cases():
    """Version 3 (inbox #154): a forwarded text is never edited, whatever else would let it."""
    def case(name, **facts):
        return {"name": name, "facts": dict(facts, forwarded=True), "expect": {"editable": False, "how": None}}

    hour = HOUR_MS
    yield case("f1 a forward kept in Saved Messages", chat="saved", kind="text", state="saved", ageMs=hour)
    yield case("f2 a text of ours forwarded to a person, delivered an hour ago", chat="person", ours=True, kind="text",
               state="delivered", ageMs=hour)
    yield case("f3 a text of ours forwarded to a person that never left", chat="person", ours=True, kind="text",
               state="queued", ageMs=hour)
    yield case("f4 a text of ours forwarded to a group, with its message id", chat="group", ours=True, kind="text",
               state="sent", ageMs=hour)
    yield case("f5 the caption of a photo of ours forwarded with it, delivered", chat="person", ours=True,
               kind="caption", state="delivered", ageMs=hour)


def whole_cases():
    """Version 10 (task 50, MSG-44): a text of a group that went as a whole of more than one part, its parts with their
    map, has no Edit (docs/LONG-TEXTS.md 7.6); one that waits for its group changes in place."""
    def case(name, editable, how, **facts):
        return {"name": name, "facts": dict(facts, chat="group", kind="text"),
                "expect": {"editable": editable, "how": how}}

    hour = HOUR_MS
    yield case("w1 a long text of ours that went to a group as a whole of three parts", False, None, ours=True,
               state="sent", parts=3, ageMs=hour)
    yield case("w2 a long text of ours waiting for its group, three parts: changed in place", True, "inPlace",
               ours=True, state="queued", parts=3, ageMs=hour)
    yield case("w3 a text of ours that went to a group as one message", True, "packet", ours=True, state="sent",
               parts=1, ageMs=hour)
    yield case("w4 a whole of two parts of a member of the group", False, None, ours=False, state="sent", parts=2,
               ageMs=hour)


def shown(facts):
    """The moment a message is dated by (section 2.4): ours when we sent it; another's when it says it was sent, never
    after it came here; when it came, for one that says no such time."""
    sent, arrived = facts["sentMs"], facts["arrivedMs"]
    if facts["ours"] or arrived is None:
        return sent
    return arrived if sent is None else min(sent, arrived)


def shown_cases():
    """Version 4 (inbox #198): one moment for a message, the bubble's, the row's and the head's."""
    def case(name, shown_ms, **facts):
        return {"name": name, "facts": facts, "expect": {"shownMs": shown_ms}}

    minute = MINUTE_MS
    written, came = AT + 19 * minute, AT + 90 * minute
    yield case("s1 a text of a person that came at once: when it was sent", AT + 800,
               chat="person", ours=False, kind="text", sentMs=AT + 800, arrivedMs=AT + 1500)
    yield case("s2 the testers' report: a text written at 15:19 that came at 16:30 says 15:19", written,
               chat="person", ours=False, kind="text", sentMs=written, arrivedMs=came)
    yield case("s3 a clock of the author's ten minutes ahead: never after it came", came,
               chat="person", ours=False, kind="text", sentMs=came + 10 * minute, arrivedMs=came)
    yield case("s4 a text of an older client, without the trailer: when it came", came,
               chat="person", ours=False, kind="text", sentMs=None, arrivedMs=came)
    yield case("s5 a file of a person: when it came", came,
               chat="person", ours=False, kind="file", sentMs=None, arrivedMs=came)
    yield case("s6 a call line: when it came", came,
               chat="person", ours=False, kind="call", sentMs=None, arrivedMs=came)
    yield case("s7 a text of ours that waited in transit: when we sent it", written,
               chat="person", ours=True, kind="text", sentMs=written, arrivedMs=None)
    yield case("s8 a text of a group that came live: when it came", came,
               chat="group", ours=False, kind="text", sentMs=None, arrivedMs=came)
    yield case("s9 a text of a group's history, its record of 15:19, that came at 16:30: 15:19", written,
               chat="group", ours=False, kind="text", sentMs=written, arrivedMs=came)
    yield case("s10 a record of a group's history dated after it came: when it came", came,
               chat="group", ours=False, kind="text", sentMs=came + 3 * minute, arrivedMs=came)
    yield case("s11 a note of Saved Messages: when it was written", written,
               chat="saved", ours=True, kind="text", sentMs=written, arrivedMs=None)
    # Version 5 (GRP-24, inbox #141): a group's file, its sentMs the `created` of its packets times 1000.
    yield case("s12 a file of a group sent at 15:19 that came at 16:30: 15:19", written,
               chat="group", ours=False, kind="file", sentMs=written, arrivedMs=came)
    yield case("s13 a file of a group from an older sender, its created 0: when it came", came,
               chat="group", ours=False, kind="file", sentMs=None, arrivedMs=came)
    yield case("s14 a file of a group, its sender's clock ten minutes ahead: never after it came", came,
               chat="group", ours=False, kind="file", sentMs=came + 10 * minute, arrivedMs=came)
    yield case("s15 a file of ours in a group that waited in transit: when we sent it", written,
               chat="group", ours=True, kind="file", sentMs=written, arrivedMs=None)
    yield case("s16 a file forwarded into a group a day after it was sent: the time of the forward", came - 2 * minute,
               chat="group", ours=False, kind="file", sentMs=came - 2 * minute, arrivedMs=came)


def place(facts):
    """Version 11 (section 2.4.3): where a person's text stands in the log of a chat with them (`came`: where it came,
    `second`: at the second it says), the moment it is dated by (section 2.4, 2) and the time the head of a reply to it
    carries. It came live in its window of 2 s, on a link that had stood for 60 s, or quoting a message that stands
    after its second; one that says no second stands where it came and is dated and named by when it came."""
    sent, arrived, link, quoted = facts["sentMs"], facts["arrivedMs"], facts["linkMs"], facts["quotedMs"]
    if sent is None:
        return {"stands": "came", "shownMs": arrived, "headMs": arrived}
    live = ((arrived - sent <= LIVE_WINDOW_MS) or (link is not None and link >= LINK_STOOD_MS)
            or (quoted is not None and quoted > sent))
    if live:
        return {"stands": "came", "shownMs": min(arrived, max(sent, arrived - LIVE_WINDOW_MS)), "headMs": sent}
    return {"stands": "second", "shownMs": min(sent, arrived), "headMs": sent}


def place_cases():
    """Version 11: a person's text as it comes; AT is the second it says, where it says one."""
    def case(name, stands, shown_ms, head_ms, **facts):
        return {"name": name, "facts": facts, "expect": {"stands": stands, "shownMs": shown_ms, "headMs": head_ms}}

    minute, hour, stood = MINUTE_MS, HOUR_MS, 5 * MINUTE_MS
    yield case("p1 a clock that is right, the link not known: in its window, where it came, dated by its second",
               "came", AT, AT, sentMs=AT, arrivedMs=AT + 700, linkMs=None, quotedMs=None)
    yield case("p2 the tester's report: a clock about a minute behind on a link that stood 5 min: where it came, "
               "dated 2 s before it came", "came", AT + minute + 1400 - 2000, AT,
               sentMs=AT, arrivedMs=AT + minute + 1400, linkMs=stood, quotedMs=None)
    yield case("p3 a clock a minute ahead: where it came, dated when it came; the head says its second",
               "came", AT + 500, AT + minute, sentMs=AT + minute, arrivedMs=AT + 500, linkMs=stood, quotedMs=None)
    yield case("p4 a text that waited an hour, 3 s after the link came up: at its second, dated by it",
               "second", AT, AT, sentMs=AT, arrivedMs=AT + hour + 300, linkMs=3000, quotedMs=None)
    yield case("p5 a reply that waited from a clock a minute behind, to a message before its second: at its second, "
               "dated by that clock", "second", AT, AT,
               sentMs=AT, arrivedMs=AT + hour + minute, linkMs=2000, quotedMs=AT - 2 * minute)
    yield case("p6 a reply 10 s after the link came up, from a clock a minute behind, to a message that stands 30 s "
               "before it came: where it came", "came", AT + minute, AT,
               sentMs=AT, arrivedMs=AT + minute + 2000, linkMs=10 * 1000, quotedMs=AT + 32 * 1000)
    yield case("p7 the tail of a queue: a text that waited 10 min and went 75 s after the link came up: where it came, "
               "dated 2 s before it came", "came", AT + 10 * minute - 2000, AT,
               sentMs=AT, arrivedMs=AT + 10 * minute, linkMs=75 * 1000, quotedMs=None)
    yield case("p8 a text of an older client without the trailer: where it came, dated and named by when it came",
               "came", AT + 900, AT + 900, sentMs=None, arrivedMs=AT + 900, linkMs=stood, quotedMs=None)


def written_packet(anchor_id, written_ms):
    """The packet 02 69 (section 2.5, 1): the header of a Khandaq NGC packet under version 2, the text's message id
    and 28 zero bytes, the time it was written in Unix milliseconds."""
    return (MAGIC + bytes([0x02, WRITTEN_ID]) + int(anchor_id, 16).to_bytes(4, "big") + bytes(28)
            + written_ms.to_bytes(8, "big"))


def read_written(data):
    """What a reader takes of a packet (section 2.5, 1 and 5): the message id and the time, or None to drop it."""
    if len(data) != WRITTEN_LENGTH or data[:6] != MAGIC or data[6] != 0x02 or data[7] != WRITTEN_ID:
        return None
    anchor = data[8:40]
    if anchor == bytes(32) or any(anchor[4:]):
        return None
    written = int.from_bytes(data[40:48], "big")
    if written == 0:
        return None
    return {"anchorId": anchor[:4].hex().upper(), "writtenMs": written}


def goes(facts):
    """Whether a text of ours sends its 02 69 (section 2.5, 2): toxcore took it more than 10 s after it was written."""
    return facts["wentMs"] - facts["writtenMs"] > WRITTEN_WAIT_MS


def takes(facts):
    """What a text of the group is dated by once a packet 02 69 came (section 2.5, 3 to 5): taken only from the text's
    own author, for its message id, by a text that says no time of its own, and never more than 30 days back."""
    arrived, own = facts["arrivedMs"], facts["sentMs"]
    taken = (facts["fromKey"].upper() == facts["authorKey"].upper()
             and facts["anchorId"].upper() == facts["messageId"].upper()
             and own is None
             and arrived - facts["writtenMs"] <= WRITTEN_OLDEST_MS)
    if taken:
        return {"taken": True, "shownMs": min(facts["writtenMs"], arrived)}
    return {"taken": False, "shownMs": arrived if own is None else min(own, arrived)}


def written_cases():
    """Version 6 (section 2.5): the packet, its drops, when it goes and what it dates."""
    minute = MINUTE_MS
    written, came = AT + 33 * minute, AT + 36 * minute
    author = "D" * 64
    other = "C" * 64

    def packet(name, anchor_id, written_ms):
        data = written_packet(anchor_id, written_ms)
        return {"name": name, "fields": {"anchorId": anchor_id, "writtenMs": written_ms},
                "hex": data.hex().upper(), "read": read_written(data)}

    def drop(name, data, why):
        return {"name": name, "hex": data.hex().upper(), "why": why, "read": read_written(data)}

    def go(name, written_ms, went_ms):
        facts = {"writtenMs": written_ms, "wentMs": went_ms}
        return {"name": name, "facts": facts, "expect": {"goes": goes(facts)}}

    def take(name, **facts):
        return {"name": name, "facts": facts, "expect": takes(facts)}

    good = written_packet("0A1B2C3D", written)
    packets = [packet("w1 a text that waited three minutes", "0A1B2C3D", written),
               packet("w2 a message id with its high bit", "F00000FF", written)]
    drops = [drop("x1 a byte short", good[:-1], "length"),
             drop("x2 a byte more", good + b"\x00", "length"),
             drop("x3 version 1", good[:6] + b"\x01" + good[7:], "version"),
             drop("x4 the id of an end of auto-delete", good[:7] + b"\x68" + good[8:], "id"),
             drop("x5 another magic", b"\x66\x77\x88\x11\x34\x36" + good[6:], "magic"),
             drop("x6 an anchor of zero bytes", good[:8] + bytes(32) + good[40:], "anchor"),
             drop("x7 a byte of the anchor's tail not zero", good[:39] + b"\x01" + good[40:], "anchor"),
             drop("x8 written 0", good[:40] + bytes(8), "written")]
    goes_ = [go("g1 a text that went at once", written, written + 300),
             go("g2 a text that went with the desktop's 2 s after a member came", written, written + 2000),
             go("g3 exactly 10 s: no packet", written, written + WRITTEN_WAIT_MS),
             go("g4 a millisecond more than 10 s", written, written + WRITTEN_WAIT_MS + 1),
             go("g5 three minutes, the hand pass of 15.12.2026", written, came),
             go("g6 a day", written, written + 24 * HOUR_MS)]
    base = {"authorKey": author, "messageId": "0A1B2C3D", "arrivedMs": came, "sentMs": None,
            "fromKey": author, "anchorId": "0A1B2C3D", "writtenMs": written}

    def with_(**changes):
        facts = dict(base)
        facts.update(changes)
        return facts

    takes_ = [take("t1 its author's packet: when it was written", **base),
              take("t2 from another member, never believed: when it came", **with_(fromKey=other)),
              take("t3 for another text of the author: when it came", **with_(anchorId="0A1B2C3E")),
              take("t4 the author's clock ahead, written after it came: when it came",
                   **with_(writtenMs=came + 3 * minute)),
              take("t5 written 29 days before it came: then", **with_(writtenMs=came - 29 * 24 * HOUR_MS)),
              take("t6 written 31 days before it came: when it came", **with_(writtenMs=came - 31 * 24 * HOUR_MS)),
              take("t7 a row of the history, which says its own time: its record's",
                   **with_(sentMs=written - minute)),
              take("t8 the keys in lower case", **with_(fromKey=author.lower(), anchorId="0a1b2c3d"))]

    def shown_case(name, shown_ms, **facts):
        return {"name": name, "facts": facts, "expect": {"shownMs": shown_ms}}

    # The moments (section 2.4 with 2.5), in a list of their own so that a client reads them in the commit that gives it
    # the packet: the reference is shown() itself.
    waited_cases = []
    # Version 6 (section 2.5): a text of a group that waited, its sentMs the written of its 02 69.
    waited, went = written, came
    waited_cases.append(shown_case("s17 a text of a group that waited: written 21:33, its 02 69, came 21:36: 21:33",
                                   waited,
               chat="group", ours=False, kind="text", sentMs=waited, arrivedMs=went))
    waited_cases.append(shown_case("s18 the same text of an author whose client sends no 02 69: when it came", went,
               chat="group", ours=False, kind="text", sentMs=None, arrivedMs=went))
    waited_cases.append(shown_case("s19 its 02 69 dated after it came: when it came", went,
               chat="group", ours=False, kind="text", sentMs=went + 3 * minute, arrivedMs=went))
    waited_cases.append(shown_case("s20 a text of ours that waited in the queue of the group: when it was written",
                                   waited,
               chat="group", ours=True, kind="text", sentMs=waited, arrivedMs=None))
    waited_cases.append(shown_case("s21 that text served to a newcomer by a member that dated it by its 02 69: 21:33",
                                   waited,
               chat="group", ours=False, kind="text", sentMs=waited, arrivedMs=went + 20 * minute))
    return {"packet": packets, "drops": drops, "goes": goes_, "takes": takes_, "shown": waited_cases}


# ---------------------------------------------------------------------------------------------------------------
# The check.


def wrong_cases(cases):
    for case in cases["cycle"]:
        facts = case["facts"]
        if facts["setting"] not in SETTINGS or facts["regionDefault"] not in CYCLES:
            yield "%s: unknown setting or region default" % case["name"]
        if cycle(facts) != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], cycle(facts))
    for case in cases["clock"]:
        facts = case["facts"]
        if facts["cycle"] not in CYCLES or not (0 <= facts["hour"] < 24 and 0 <= facts["minute"] < 60):
            yield "%s: unknown clock or time" % case["name"]
        if clock(facts) != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], json.dumps(clock(facts)))
    for case in cases["edit"] + cases["forward"] + cases["whole"]:
        facts = case["facts"]
        if set(facts) - EDIT_FACTS or facts["chat"] not in CHATS or facts["kind"] not in KINDS:
            yield "%s: unknown fact, chat or kind" % case["name"]
        elif facts["state"] not in STATES[facts["chat"]]:
            yield "%s: a %s has no state %s" % (case["name"], facts["chat"], facts["state"])
        got = edit(facts)
        if got != case["expect"] or got["how"] not in HOWS + (None,):
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
    for case in cases["shown"]:
        facts = case["facts"]
        if set(facts) != SHOWN_FACTS or facts["chat"] not in CHATS or facts["kind"] not in SHOWN_KINDS:
            yield "%s: unknown fact, chat or kind" % case["name"]
        elif facts["ours"] != (facts["arrivedMs"] is None):
            yield "%s: ours, and only ours, has no time it came" % case["name"]
        if shown(facts) != case["expect"]["shownMs"]:
            yield "%s: the reference says %s" % (case["name"], shown(facts))
    written = cases["written"]
    for case in written["packet"]:
        data = written_packet(case["fields"]["anchorId"], case["fields"]["writtenMs"])
        if data.hex().upper() != case["hex"] or len(data) != WRITTEN_LENGTH:
            yield "%s: the reference writes %s" % (case["name"], data.hex().upper())
        if read_written(bytes.fromhex(case["hex"])) != case["read"] or case["read"] is None:
            yield "%s: the reference reads %s" % (case["name"], read_written(bytes.fromhex(case["hex"])))
    for case in written["drops"]:
        if read_written(bytes.fromhex(case["hex"])) is not None or case["read"] is not None:
            yield "%s: the reference takes it" % case["name"]
    for case in written["goes"]:
        if goes(case["facts"]) != case["expect"]["goes"]:
            yield "%s: the reference says %s" % (case["name"], goes(case["facts"]))
    for case in written["shown"]:
        facts = case["facts"]
        if set(facts) != SHOWN_FACTS or facts["chat"] != "group" or facts["kind"] != "text":
            yield "%s: unknown fact, chat or kind" % case["name"]
        elif facts["ours"] != (facts["arrivedMs"] is None):
            yield "%s: ours, and only ours, has no time it came" % case["name"]
        if shown(facts) != case["expect"]["shownMs"]:
            yield "%s: the reference says %s" % (case["name"], shown(facts))
    for case in written["takes"]:
        if set(case["facts"]) != TAKES_FACTS:
            yield "%s: unknown facts" % case["name"]
        if takes(case["facts"]) != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], takes(case["facts"]))
    for case in cases["place"]:
        facts = case["facts"]
        if set(facts) != PLACE_FACTS or case["expect"]["stands"] not in STANDS:
            yield "%s: unknown fact or place" % case["name"]
        elif (facts["sentMs"] or 0) % 1000:
            yield "%s: a trailer says a whole second" % case["name"]
        if place(facts) != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], json.dumps(place(facts)))
    for kind in ("cycle", "clock", "edit", "forward", "whole", "shown", "place"):
        names = [case["name"] for case in cases[kind]]
        if len(names) != len(set(names)):
            yield "%s: two cases with one name" % kind
    for family, listed in written.items():
        names = [case["name"] for case in listed]
        if len(names) != len(set(names)):
            yield "written %s: two cases with one name" % family


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("time_edit_vectors.json"))]
    cases = {"cycle": list(cycle_cases()), "clock": list(clock_cases()), "edit": list(edit_cases()),
             "forward": list(forward_cases()), "whole": list(whole_cases()), "shown": list(shown_cases()),
             "written": written_cases(), "place": list(place_cases())}
    wrong = list(wrong_cases(cases))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": RULE, "cycles": list(CYCLES), "states": STATES, "hows": list(HOWS),
                       "windowMs": WINDOW_MS,
                       "written": {"waitMs": WRITTEN_WAIT_MS, "holdMs": WRITTEN_HOLD_MS, "held": WRITTEN_HELD,
                                   "oldestMs": WRITTEN_OLDEST_MS, "length": WRITTEN_LENGTH},
                       "place": {"windowMs": LIVE_WINDOW_MS, "linkMs": LINK_STOOD_MS},
                       "cases": cases}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            try:
                with open(path, encoding="utf-8") as handle:
                    if handle.read() != text:
                        print("%s is not what build_time_edit_vectors.py writes" % path, file=sys.stderr)
                        return 1
            except FileNotFoundError:
                print("%s is missing" % path, file=sys.stderr)
                return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    counts = (tuple(len(cases[k]) for k in ("cycle", "clock", "edit", "forward", "whole", "shown"))
              + tuple(len(cases["written"][k]) for k in ("packet", "drops", "goes", "takes", "shown"))
              + (len(cases["place"]),))
    print("%d cycle, %d clock, %d edit, %d forward, %d whole, %d shown cases; written: %d packet, %d drops, %d goes, "
          "%d takes, %d shown; %d place" % counts)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
