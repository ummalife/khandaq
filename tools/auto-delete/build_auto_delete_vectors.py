#!/usr/bin/env python3
"""The shared cases of docs/AUTO-DELETE.md: the auto-delete timer of a chat, as a reference implementation, the cases,
and auto_delete_vectors.json, which the tests of the clients read.

    python3 -I build_auto_delete_vectors.py [--check] [FILE]     FILE: auto_delete_vectors.json next to this script

"periods" say which periods a packet may carry and how a period is named. "packets" are the three packets of section 4
from their fields, byte by byte, and what a receiver reads from them; "drops" are packets a receiver drops. "may" says
who may change a timer. "person" takes the timer of a chat with a person that a device holds and a packet that comes,
and says what it holds then, the service line it shows and whether it answers. "set" is a change made on this device,
of the timer of a chat with a person or of our own timer in a group. "scenarios" run two devices of one conversation
through changes and deliveries and say where both end. "expiry" takes what a device knows of a message and says when
it goes, and whether it is kept at all; "ends" say which of two ends of one message a device keeps. "resend" is what a
member sends again to a member who joins. "remaining" is the line under the menu. "serve" and "backup" say whether a
message is served to a member or written to a backup. "newChat" is the default timer. "privateEnds" are the ends of the
private messages of a group (section 6, rules 2 and 3a): the packet of kind 3 and the packets a receiver drops
("packet"), which private text of its author an end names ("bind"), and that none goes again to a member who joins
("resend"); a family of its own, so that a client reads it once it takes kind 3. "relayed" (version 2.1, section 8,
rule 1) says whether a device takes an end of a group that a member other than its author sent: only privately, from
the member whose serve stored that very row here, within 60 s of the row's storing.

What a case comes to is written by hand and must be what the reference says.
"""
import json
import struct
import sys
from pathlib import Path

RULE = "docs/AUTO-DELETE.md"

MINUTE = 60
HOUR = 60 * MINUTE
DAY = 24 * HOUR
WEEK = 7 * DAY
MONTH = 31 * DAY
YEAR = 365 * DAY
MIN_PERIOD = MINUTE
MAX_PERIOD = YEAR
# The choices the app offers, in order (section 1): Off, then the four of the first page.
OFFERED = [0, HOUR, DAY, WEEK, MONTH]
# Other period: 2, 3, 6 and 12 hours, 2 to 6 days, 2 and 3 weeks, 2 to 11 months, 1 year.
OTHER = ([h * HOUR for h in (2, 3, 6, 12)] + [d * DAY for d in range(2, 7)] + [w * WEEK for w in (2, 3)]
         + [m * MONTH for m in range(2, 12)] + [YEAR])
# A served message must have more than this left (section 8).
SERVE_MARGIN_MS = 60 * 1000
# A device keeps this many changes of a chat with a person for the messages that come without an end (section 6).
KEPT_CHANGES = 16
# What a member sends again to a member who joins: the ends of its own messages of the last 7 days, the newest 32
# (section 6).
RESEND_MOST = 32
RESEND_WINDOW_MS = 7 * DAY * 1000
# A contact online this long after our change went, without an answer, does not support the timer (section 11).
UNCONFIRMED_AFTER_MS = 60 * 1000
# An end of a private message of a group names a private text of its author that came at most this long before it
# (section 6, rule 3a).
PRIVATE_BIND_MS = 60 * 1000
# A relayed end of a group is taken only from the member whose serve stored that row, and only within this long of the
# row's storing, before or after it (section 8, rule 1; version 2.1).
RELAY_WINDOW_MS = 60 * 1000

MAGIC = bytes.fromhex("667788113435")
PERSON_SETTING_ID = 0xA5   # 165
PERSON_TAG_ID = 0xA6       # 166
GROUP_TAG_ID = 0x68
KQ = b"KQ"
PERSON_VERSION = 1
GROUP_VERSION = 2
PERSON_SETTING_LENGTH = 21
PERSON_TAG_LENGTH = 49
GROUP_TAG_LENGTH = 85
KIND_TEXT = 1
KIND_FILE = 2
KIND_PRIVATE = 3
FLAG_BY_RECEIVER = 0x01
FLAG_DEFAULT = 0x02

LINES = ("ourSet", "ourOff", "ourDefault", "theirSet", "theirOff", "theirDefault", "ownSet", "ownOff", "ownDefault")
ROLES = ("founder", "moderator", "user", "observer")


# ---------------------------------------------------------------------------------------------------------------
# The reference: periods (section 1).


def valid_period(seconds):
    """A period a packet may carry: whole minutes from 1 minute to 365 days."""
    return isinstance(seconds, int) and MIN_PERIOD <= seconds <= MAX_PERIOD and seconds % MINUTE == 0


def label(seconds):
    """How a period is named: off, or a count of the largest unit that measures it exactly."""
    if seconds == 0:
        return {"unit": "off", "count": 0}
    if seconds % DAY == 0:
        days = seconds // DAY
        if days == 365:
            return {"unit": "year", "count": 1}
        if days % 31 == 0:
            return {"unit": "month", "count": days // 31}
        if days % 7 == 0:
            return {"unit": "week", "count": days // 7}
        return {"unit": "day", "count": days}
    if seconds % HOUR == 0:
        return {"unit": "hour", "count": seconds // HOUR}
    return {"unit": "minute", "count": seconds // MINUTE}


def remaining(expires_ms, now_ms):
    """The words of the line under the menu (section 9): whole days, else hours, else minutes, at least 1."""
    left = (expires_ms - now_ms) // 1000
    if left >= DAY:
        return {"unit": "day", "count": left // DAY}
    if left >= HOUR:
        return {"unit": "hour", "count": left // HOUR}
    return {"unit": "minute", "count": max(1, left // MINUTE)}


# ---------------------------------------------------------------------------------------------------------------
# The reference: packets (section 4).


def person_setting(period, version, at_ms, by_receiver=False, default=False):
    flags = (FLAG_BY_RECEIVER if by_receiver else 0) | (FLAG_DEFAULT if default else 0)
    return bytes([PERSON_SETTING_ID]) + KQ + bytes([PERSON_VERSION]) + struct.pack(">IIQB", period, version, at_ms,
                                                                                    flags)


def person_tag(kind, anchor_hex, sent, period):
    return (bytes([PERSON_TAG_ID]) + KQ + bytes([PERSON_VERSION, kind]) + bytes.fromhex(anchor_hex)
            + struct.pack(">QI", sent, period))


def group_tag(kind, anchor_hex, author_hex, sent, period):
    return (MAGIC + bytes([GROUP_VERSION, GROUP_TAG_ID, kind]) + bytes.fromhex(anchor_hex) + bytes.fromhex(author_hex)
            + struct.pack(">QI", sent, period))


def text_anchor(message_id):
    """A group text is named by its message id, big-endian, then 28 zero bytes (docs/PUSH_PREVIEWS.md)."""
    return struct.pack(">I", message_id).hex().upper() + "00" * 28


def read_person_setting(data):
    if len(data) != PERSON_SETTING_LENGTH or data[0] != PERSON_SETTING_ID or data[1:3] != KQ \
            or data[3] != PERSON_VERSION:
        return None
    period, version, at_ms, flags = struct.unpack(">IIQB", data[4:])
    if (period != 0 and not valid_period(period)) or version == 0 or at_ms == 0:
        return None
    return {"period": period, "version": version, "at": at_ms, "byReceiver": bool(flags & FLAG_BY_RECEIVER),
            "default": bool(flags & FLAG_DEFAULT)}


def read_person_tag(data):
    if len(data) != PERSON_TAG_LENGTH or data[0] != PERSON_TAG_ID or data[1:3] != KQ or data[3] != PERSON_VERSION:
        return None
    kind = data[4]
    anchor = data[5:37]
    sent, period = struct.unpack(">QI", data[37:])
    if kind not in (KIND_TEXT, KIND_FILE) or anchor == bytes(32) or sent == 0 or not valid_period(period):
        return None
    return {"kind": kind, "anchor": anchor.hex().upper(), "sent": sent, "period": period}


def read_group_tag(data):
    if len(data) != GROUP_TAG_LENGTH or data[:6] != MAGIC or data[6] != GROUP_VERSION or data[7] != GROUP_TAG_ID:
        return None
    kind = data[8]
    anchor = data[9:41]
    author = data[41:73]
    sent, period = struct.unpack(">QI", data[73:])
    if kind not in (KIND_TEXT, KIND_FILE, KIND_PRIVATE) or author == bytes(32) or sent == 0 or not valid_period(period):
        return None
    if kind in (KIND_TEXT, KIND_PRIVATE) and anchor[4:] != bytes(28):
        return None
    if anchor == bytes(32):
        return None
    return {"kind": kind, "anchor": anchor.hex().upper(), "author": author.hex().upper(), "sent": sent,
            "period": period}


READERS = {"personSetting": read_person_setting, "personTag": read_person_tag, "groupTag": read_group_tag}


# ---------------------------------------------------------------------------------------------------------------
# The reference: who may change it (section 2).


def may(facts):
    """Whether the chat's info offers the timer: "control" or "none". In a group it is our own timer, for our own
    messages: every member who may write has it, whatever the role and whether the group is connected now."""
    chat = facts["chat"]
    if chat == "saved" or facts.get("community", False):
        return "none"
    if chat == "person":
        return "control" if facts.get("contact", True) and not facts.get("blocked", False) else "none"
    if not facts.get("member", True) or facts["role"] == "observer":
        return "none"
    return "control"


# ---------------------------------------------------------------------------------------------------------------
# The reference: the timer a device holds (section 5).

EMPTY = {"period": 0, "version": 0, "changer": None, "at": 0, "default": False}


def line_of(period, default, ours):
    """The service line of a change of the timer of a chat with a person."""
    if ours:
        return "ourOff" if period == 0 else ("ourDefault" if default else "ourSet")
    return "theirOff" if period == 0 else ("theirDefault" if default else "theirSet")


def same_change(candidate, held):
    """One change: the same version, changer and time. A device that lost its timer (a restore) and changes it again
    makes another change of the same version and changer, at another time."""
    return all(candidate[k] == held[k] for k in ("version", "changer", "at"))


def wins(candidate, held, lower):
    """Whether a change wins over the one held: the higher version; at one version the later time; at one time the
    lower key of its changer. lower(a, b) says whether the key of changer a is lower than that of changer b."""
    if held["version"] == 0:
        return True
    if candidate["version"] != held["version"]:
        return candidate["version"] > held["version"]
    if candidate["at"] != held["at"]:
        return candidate["at"] > held["at"]
    return candidate["changer"] != held["changer"] and lower(candidate["changer"], held["changer"])


def person_set(held, period, now_ms, default=False):
    """A change made on this device in a chat with a person: (held, line, sends)."""
    if (held["version"] == 0 and period == 0) or (held["version"] > 0 and period == held["period"]):
        return dict(held), None, False
    state = {"period": period, "version": held["version"] + 1, "changer": "me", "at": now_ms, "default": default}
    return state, line_of(period, default, True), True


def person_take(held, packet, me_lower):
    """A packet 165 from the contact: (held, line, answers, confirmed). confirmed: the contact holds what we hold."""
    read = read_person_setting(packet)
    if read is None:
        return dict(held), None, False, None
    candidate = {"period": read["period"], "version": read["version"],
                 "changer": "me" if read["byReceiver"] else "them", "at": read["at"],
                 "default": read["default"]}
    if same_change(candidate, held):
        if candidate["period"] != held["period"]:
            return dict(held), None, False, None
        return dict(held), None, False, True

    def lower(a, b):
        return (a == "me") == me_lower

    if wins(candidate, held, lower):
        return candidate, line_of(candidate["period"], candidate["default"], candidate["changer"] == "me"), True, True
    return dict(held), None, True, False


def person_packet_of(held):
    """What this device sends to the contact for the timer it holds (on each connection, and as an answer)."""
    return person_setting(held["period"], held["version"], held["at"], by_receiver=held["changer"] == "them",
                          default=held["default"])


def own_set(held_period, period, default=False):
    """Our own timer in a group (section 5): (period held, the line on this device). Nothing goes to the group."""
    if period == held_period:
        return held_period, None
    return period, ("ownOff" if period == 0 else ("ownDefault" if default else "ownSet"))


# ---------------------------------------------------------------------------------------------------------------
# The reference: when a message goes (section 6).


def period_at(changes, time_ms):
    """The period of a message that came without a tag: that of the change of the highest version made at or before
    its time, among the changes this device keeps; none, off."""
    made = [c for c in changes if c["at"] <= time_ms]
    if not made:
        return 0
    return max(made, key=lambda c: c["version"])["period"]


def expiry(facts):
    """When a message goes (Unix ms), or None; and whether this device keeps it at all. In a group only the end its
    author gave it counts: a message of a group without one never goes."""
    if facts["chat"] == "saved":
        return {"expires": None, "keep": True}
    if facts["chat"] == "group":
        tag = facts.get("tag")
        if tag is None:
            expires = None
        elif facts["ours"]:
            expires = tag["sent"] * 1000 + tag["period"] * 1000
        else:
            expires = min(tag["sent"] * 1000, facts["arrived"]) + tag["period"] * 1000
        return {"expires": expires, "keep": expires is None or expires > facts["now"]}
    time_ms = facts["time"]
    tag = facts.get("tag")
    changes = facts.get("changes", [])
    if facts["ours"]:
        if tag is not None:
            expires = tag["sent"] * 1000 + tag["period"] * 1000
        else:
            period = period_at(changes, time_ms)
            expires = time_ms + period * 1000 if period else None
    elif tag is not None:
        expires = min(tag["sent"] * 1000, facts["arrived"]) + tag["period"] * 1000
    else:
        period = period_at(changes, time_ms)
        expires = min(time_ms, facts["arrived"]) + period * 1000 if period else None
    keep = expires is None or expires > facts["now"]
    return {"expires": expires, "keep": keep}


def take_end(held, incoming):
    """Which end of a message a device keeps (section 6, rule 1): the first its author sent (first hand) is final; one
    a server relayed stands until the author's own comes."""
    if held is None:
        return incoming
    if not held["firstHand"] and incoming["firstHand"]:
        return incoming
    return held


def resend(own, now_ms):
    """The ends of our own messages a member sends again to a member who joins (section 6, rule 2): those of the last
    7 days with more than 60 s left, the newest 32, oldest first."""
    alive = [m for m in own
             if not m.get("private") and m["sent"] * 1000 >= now_ms - RESEND_WINDOW_MS
             and m["expires"] - now_ms > SERVE_MARGIN_MS]
    alive.sort(key=lambda m: (m["sent"], m["id"]))
    return [m["id"] for m in alive[-RESEND_MOST:]]


def bind_private(texts, end):
    """Which private text of its author an end of kind 3 names (section 6, rule 3a). texts: the private texts that
    author sent us, in the order they came, each {"arrived": ms here, "anchor": hex or None}; end: {"anchor", "arrived",
    "privately", "firstHand"}. The text its anchor names; else the newest without an anchor that came at most 60 s
    before it, which takes the anchor; else none, and the end is dropped (it never waits)."""
    if not end["privately"] or not end["firstHand"]:
        return {"binds": None, "takesAnchor": False}
    for i, text in enumerate(texts):
        if text["anchor"] == end["anchor"]:
            return {"binds": i, "takesAnchor": False}
    best = None
    for i, text in enumerate(texts):
        if text["anchor"] is None and end["arrived"] - PRIVATE_BIND_MS <= text["arrived"] <= end["arrived"]:
            if best is None or text["arrived"] >= texts[best]["arrived"]:
                best = i
    return {"binds": best, "takesAnchor": best is not None}


def relayed_taken(end, row):
    """Whether a device takes an end of a group (section 8, rule 1; version 2.1). end: {"from", the key of the member
    that sent it; "author", the key the end names; "privately"; "arrived" ms}; row: {"servedBy", the key of the member
    whose serve stored the row here, or None for a row that came otherwise; "stored" ms}. The author's own end (first
    hand) is taken whatever brought the row; a relayed one only privately, from the member that served that row, within
    60 s of its storing."""
    if end["from"] == end["author"]:
        return True
    if not end["privately"] or row["servedBy"] is None or row["servedBy"] != end["from"]:
        return False
    return abs(end["arrived"] - row["stored"]) <= RELAY_WINDOW_MS


def serves(expires_ms, now_ms):
    """Whether a member serves a message of the group's history (section 8)."""
    return expires_ms is None or expires_ms - now_ms > SERVE_MARGIN_MS


def backup(expires_ms, now_ms):
    """Whether a backup holds a message, and whether a restore writes it (section 8)."""
    return expires_ms is None or expires_ms > now_ms


def new_chat(kind, default_period, now_ms):
    """The timer of a chat that begins (section 10): the default of this profile, for a contact as the timer of the
    chat, for a group this device creates or joins as our own timer there."""
    if default_period == 0 or kind not in ("contact", "groupCreated", "groupJoined"):
        return {"person": None, "own": None, "line": None, "sends": False}
    if kind == "contact":
        state = {"period": default_period, "version": 1, "changer": "me", "at": now_ms, "default": True}
        return {"person": state, "own": None, "line": "ourDefault", "sends": True}
    return {"person": None, "own": default_period, "line": "ownDefault", "sends": False}


# ---------------------------------------------------------------------------------------------------------------
# Two devices of one conversation (section 5): A's key is the lower one.


def run(steps):
    devices = {"A": dict(EMPTY), "B": dict(EMPTY)}
    lines = {"A": [], "B": []}
    confirmed = {"A": None, "B": None}
    wire = {"A": [], "B": []}  # packets on their way to the device named
    other = {"A": "B", "B": "A"}
    connected = True  # toxcore takes a packet to the contact only while they are online
    for step in steps:
        do, who = step["do"], step["who"]
        now = step["now"]
        if do == "set":
            state, line, sends = person_set(devices[who], step["period"], now, step.get("default", False))
            devices[who] = state
            if line:
                lines[who].append(line)
                confirmed[who] = False
            if sends and connected:
                wire[other[who]].append(person_packet_of(state))
        elif do == "deliver":
            # who gets the oldest packet on its way to it; nothing on the way, nothing happens
            if not wire[who]:
                continue
            packet = wire[who].pop(0)
            state, line, answers, conf = person_take(devices[who], packet, who == "A")
            devices[who] = state
            if line:
                lines[who].append(line)
            if conf is not None:
                confirmed[who] = conf
            if answers:
                wire[other[who]].append(person_packet_of(state))
        elif do == "forget":
            # a device that lost its timer: an older backup restored, a profile imported without it
            devices[who] = dict(EMPTY)
            confirmed[who] = None
        elif do == "disconnect":
            connected = False
            wire = {"A": [], "B": []}
        elif do == "connect":
            # both send what they hold, when they hold a change
            connected = True
            for name in ("A", "B"):
                if devices[name]["version"] > 0:
                    wire[other[name]].append(person_packet_of(devices[name]))
        else:
            raise ValueError(do)

    def named(name):
        state = devices[name]
        changer = state["changer"]
        if changer is not None:
            changer = name if changer == "me" else other[name]
        return {"period": state["period"], "version": state["version"], "changer": changer,
                "lines": lines[name], "confirmed": confirmed[name], "waiting": len(wire[name])}

    return {"A": named("A"), "B": named("B")}


# ---------------------------------------------------------------------------------------------------------------
# The cases.

KEY_LOW = "11" * 32
KEY_MID = "5A" * 32
KEY_HIGH = "E0" * 32
MSG_ID = "C0FFEE" + "42" * 29
FILE_ID = "F1" * 32
NOW = 1_797_156_000_000  # 13.12.2026 10:00 UTC, in ms; any time does


def period_cases():
    out = []
    for seconds in [0] + OFFERED[1:] + OTHER + [MINUTE, 90 * MINUTE, 36 * HOUR, 48 * HOUR, 28 * DAY]:
        out.append({"seconds": seconds, "valid": seconds == 0 or valid_period(seconds), "label": label(seconds)})
    for seconds in (30, 59, 61, MINUTE * 90 + 1, YEAR + DAY, YEAR + MINUTE):
        out.append({"seconds": seconds, "valid": False, "label": None})
    return out


def packet_cases():
    out = []

    def add(ident, kind, data, fields):
        out.append({"id": ident, "kind": kind, "fields": fields, "hex": data.hex().upper(),
                    "read": READERS[kind](data)})

    add("person-set-week", "personSetting", person_setting(WEEK, 1, NOW), {"period": WEEK, "version": 1, "at": NOW})
    add("person-off-echo", "personSetting", person_setting(0, 3, NOW, by_receiver=True),
        {"period": 0, "version": 3, "at": NOW, "byReceiver": True})
    add("person-default-day", "personSetting", person_setting(DAY, 1, NOW, default=True),
        {"period": DAY, "version": 1, "at": NOW, "default": True})
    add("person-tag-text", "personTag", person_tag(KIND_TEXT, MSG_ID, NOW // 1000, WEEK),
        {"kind": "text", "anchor": MSG_ID, "sent": NOW // 1000, "period": WEEK})
    add("person-tag-file", "personTag", person_tag(KIND_FILE, FILE_ID, NOW // 1000, MONTH),
        {"kind": "file", "anchor": FILE_ID, "sent": NOW // 1000, "period": MONTH})
    add("person-tag-hour", "personTag", person_tag(KIND_TEXT, MSG_ID, NOW // 1000, HOUR),
        {"kind": "text", "anchor": MSG_ID, "sent": NOW // 1000, "period": HOUR})
    add("group-tag-text", "groupTag", group_tag(KIND_TEXT, text_anchor(0x1A2B3C4D), KEY_MID, NOW // 1000, DAY),
        {"kind": "text", "messageId": 0x1A2B3C4D, "author": KEY_MID, "sent": NOW // 1000, "period": DAY})
    add("group-tag-file", "groupTag", group_tag(KIND_FILE, FILE_ID, KEY_HIGH, NOW // 1000, WEEK),
        {"kind": "file", "anchor": FILE_ID, "author": KEY_HIGH, "sent": NOW // 1000, "period": WEEK})
    return out


def drop_cases():
    out = []

    def add(ident, kind, data, why):
        out.append({"id": ident, "kind": kind, "hex": data.hex().upper(), "read": READERS[kind](data), "why": why})

    good = person_setting(WEEK, 1, NOW)
    add("person-short", "personSetting", good[:-1], "a length other than 21")
    add("person-long", "personSetting", good + b"\x00", "a length other than 21")
    add("person-version-2", "personSetting", good[:3] + b"\x02" + good[4:], "a version this client does not know")
    add("person-magic", "personSetting", good[:1] + b"KX" + good[3:], "not KQ")
    add("person-period-30s", "personSetting", person_setting(30, 1, NOW), "a period under 1 minute")
    add("person-period-odd", "personSetting", person_setting(DAY + 1, 1, NOW), "not whole minutes")
    add("person-period-over", "personSetting", person_setting(YEAR + DAY, 1, NOW), "over 365 days")
    add("person-version-0", "personSetting", person_setting(WEEK, 0, NOW), "version 0 names no change")
    add("person-at-0", "personSetting", person_setting(WEEK, 1, 0), "no time")
    add("person-flags-ignored", "personSetting", good[:-1] + b"\xFC", "unknown flag bits are ignored, kept")
    tag = person_tag(KIND_TEXT, MSG_ID, NOW // 1000, WEEK)
    add("tag-kind-3", "personTag", tag[:4] + b"\x03" + tag[5:], "an unknown kind")
    add("tag-period-0", "personTag", person_tag(KIND_TEXT, MSG_ID, NOW // 1000, 0), "a tag is sent only with a period")
    add("tag-anchor-zero", "personTag", person_tag(KIND_FILE, "00" * 32, NOW // 1000, WEEK), "no anchor")
    add("tag-sent-0", "personTag", person_tag(KIND_TEXT, MSG_ID, 0, WEEK), "no time")
    add("tag-short", "personTag", tag[:-2], "a length other than 49")
    gtag = group_tag(KIND_TEXT, text_anchor(7), KEY_MID, NOW // 1000, DAY)
    add("group-tag-version-1", "groupTag", gtag[:6] + b"\x01" + gtag[7:], "version 1 is another family of packets")
    add("group-tag-id-67", "groupTag", gtag[:7] + b"\x67" + gtag[8:], "another packet of version 2")
    add("group-tag-long", "groupTag", gtag + b"\x00", "a length other than 85")
    add("group-tag-period-0", "groupTag", group_tag(KIND_TEXT, text_anchor(7), KEY_MID, NOW // 1000, 0),
        "an end is sent only with a period")
    add("group-tag-text-tail", "groupTag", gtag[:13] + b"\x01" + gtag[14:], "a text anchor with bytes after its id")
    add("group-tag-author-zero", "groupTag", group_tag(KIND_FILE, FILE_ID, "00" * 32, NOW // 1000, DAY), "no author")
    add("group-tag-period-odd", "groupTag", group_tag(KIND_FILE, FILE_ID, KEY_MID, NOW // 1000, 90),
        "not whole minutes")
    return out


def may_cases():
    def case(name, expect, **facts):
        return {"name": name, "facts": facts, "expect": expect}

    return [
        case("a contact", "control", chat="person"),
        case("a blocked contact", "none", chat="person", blocked=True),
        case("a request of ours not answered yet, a contact here", "control", chat="person"),
        case("a request of theirs that waits in Requests", "none", chat="person", contact=False),
        case("Saved Messages", "none", chat="saved"),
        case("the founder, for their own messages", "control", chat="group", role="founder"),
        case("a moderator, for their own messages", "control", chat="group", role="moderator"),
        case("a member, for their own messages", "control", chat="group", role="user"),
        case("an observer, who cannot write", "none", chat="group", role="observer"),
        case("a member while the group is disconnected: nothing has to go", "control", chat="group", role="user",
             connected=False),
        case("a group we left", "none", chat="group", role="founder", member=False),
        case("Khandaq Community", "none", chat="group", role="user", community=True),
    ]


def state(period, version, changer, at=NOW - 3_600_000, default=False):
    return {"period": period, "version": version, "changer": changer, "at": at, "default": default}


def person_cases():
    out = []

    def case(name, held, packet, me_lower, held_after, line, answers, confirmed, now=NOW):
        got = person_take(held, packet, me_lower)
        out.append({"name": name, "held": held, "hex": packet.hex().upper(), "now": now, "meKeyLower": me_lower,
                    "expect": {"held": held_after, "line": line, "answers": answers, "confirmed": confirmed},
                    "_got": got})

    empty = dict(EMPTY)
    case("their first change", empty, person_setting(WEEK, 1, NOW - 1000), True,
         state(WEEK, 1, "them", NOW - 1000), "theirSet", True, True)
    case("their default", empty, person_setting(DAY, 1, NOW - 1000, default=True), False,
         state(DAY, 1, "them", NOW - 1000, True), "theirDefault", True, True)
    case("they turn it off", state(WEEK, 1, "me"), person_setting(0, 2, NOW - 500), True,
         state(0, 2, "them", NOW - 500), "theirOff", True, True)
    case("the echo of our change confirms it", state(WEEK, 2, "me"), person_setting(WEEK, 2, NOW - 3_600_000, True),
         True, state(WEEK, 2, "me"), None, False, True)
    case("an older change of theirs", state(MONTH, 4, "me"), person_setting(DAY, 3, NOW - 100), True,
         state(MONTH, 4, "me"), None, True, False)
    case("at one version the later change wins", state(MONTH, 2, "me"), person_setting(DAY, 2, NOW - 100), True,
         state(DAY, 2, "them", NOW - 100), "theirSet", True, True)
    case("at one version the earlier change loses", state(MONTH, 2, "me", NOW - 100),
         person_setting(DAY, 2, NOW - 3_600_000), False, state(MONTH, 2, "me", NOW - 100), None, True, False)
    case("at one version and one time our lower key wins", state(MONTH, 2, "me", NOW - 100),
         person_setting(DAY, 2, NOW - 100), True, state(MONTH, 2, "me", NOW - 100), None, True, False)
    case("at one version and one time their lower key wins", state(MONTH, 2, "me", NOW - 100),
         person_setting(DAY, 2, NOW - 100), False, state(DAY, 2, "them", NOW - 100), "theirSet", True, True)
    case("our own change we lost, from a restore", state(0, 0, None, 0), person_setting(WEEK, 3, NOW - 7_000, True),
         True, state(WEEK, 3, "me", NOW - 7_000), "ourSet", True, True)
    case("the change this device holds with another period", state(WEEK, 2, "them"),
         person_setting(DAY, 2, NOW - 3_600_000), True, state(WEEK, 2, "them"), None, False, None)
    case("the same changer and version at a later time: a change made after a restore", state(WEEK, 2, "them"),
         person_setting(DAY, 2, NOW - 60_000), True, state(DAY, 2, "them", NOW - 60_000), "theirSet", True, True)
    case("a time far ahead is kept as it came", state(0, 0, None, 0), person_setting(WEEK, 1, NOW + 2 * DAY * 1000),
         True, state(WEEK, 1, "them", NOW + 2 * DAY * 1000), "theirSet", True, True)
    case("a packet of another version changes nothing", state(WEEK, 1, "me"),
         person_setting(DAY, 9, NOW)[:3] + b"\x02" + person_setting(DAY, 9, NOW)[4:], True, state(WEEK, 1, "me"),
         None, False, None)
    for entry in out:
        got = entry.pop("_got")
        entry["got"] = {"held": got[0], "line": got[1], "answers": got[2], "confirmed": got[3]}
    return out


def set_cases():
    out = []

    def case(name, chat, held, period, held_after, line, sends, default=False):
        if chat == "person":
            got = person_set(held, period, NOW, default)
        else:
            got = own_set(held, period, default) + (False,)
        out.append({"name": name, "chat": chat, "held": held, "period": period, "default": default, "now": NOW,
                    "expect": {"held": held_after, "line": line, "sends": sends},
                    "got": {"held": got[0], "line": got[1], "sends": got[2]}})

    case("a first change", "person", dict(EMPTY), WEEK, state(WEEK, 1, "me", NOW), "ourSet", True)
    case("off while off changes nothing", "person", dict(EMPTY), 0, dict(EMPTY), None, False)
    case("the same period changes nothing", "person", state(DAY, 3, "them"), DAY, state(DAY, 3, "them"), None, False)
    case("off", "person", state(DAY, 3, "them"), 0, state(0, 4, "me", NOW), "ourOff", True)
    case("an hour", "person", state(DAY, 3, "them"), HOUR, state(HOUR, 4, "me", NOW), "ourSet", True)
    case("our own timer in a group", "group", 0, DAY, DAY, "ownSet", False)
    case("our own timer in a group, another period", "group", DAY, 6 * HOUR, 6 * HOUR, "ownSet", False)
    case("our own timer in a group, off", "group", WEEK, 0, 0, "ownOff", False)
    case("our own timer in a group, the same period", "group", WEEK, WEEK, WEEK, None, False)
    return out


def scenario_cases():
    def case(name, steps, expect):
        return {"name": name, "steps": steps, "expect": expect, "got": run(steps)}

    t = NOW

    def side(period, version, changer, lines, confirmed, waiting=0):
        return {"period": period, "version": version, "changer": changer, "lines": lines, "confirmed": confirmed,
                "waiting": waiting}

    return [
        case("A sets it, B is online",
             [{"do": "set", "who": "A", "period": WEEK, "now": t},
              {"do": "deliver", "who": "B", "now": t + 50},
              {"do": "deliver", "who": "A", "now": t + 100}],
             {"A": side(WEEK, 1, "A", ["ourSet"], True), "B": side(WEEK, 1, "A", ["theirSet"], True)}),
        case("both set it at once: the later change wins on both",
             [{"do": "set", "who": "A", "period": DAY, "now": t},
              {"do": "set", "who": "B", "period": MONTH, "now": t + 10},
              {"do": "deliver", "who": "B", "now": t + 60},
              {"do": "deliver", "who": "A", "now": t + 70},
              {"do": "deliver", "who": "A", "now": t + 120},
              {"do": "deliver", "who": "B", "now": t + 130}],
             {"A": side(MONTH, 1, "B", ["ourSet", "theirSet"], True), "B": side(MONTH, 1, "B", ["ourSet"], True)}),
        case("both set it in one millisecond: the lower key wins on both",
             [{"do": "set", "who": "A", "period": DAY, "now": t},
              {"do": "set", "who": "B", "period": MONTH, "now": t},
              {"do": "deliver", "who": "B", "now": t + 60},
              {"do": "deliver", "who": "A", "now": t + 70},
              {"do": "deliver", "who": "A", "now": t + 120},
              {"do": "deliver", "who": "B", "now": t + 130}],
             {"A": side(DAY, 1, "A", ["ourSet"], True), "B": side(DAY, 1, "A", ["ourSet", "theirSet"], True)}),
        case("B was away: A changed it twice, B gets the last change when it comes",
             [{"do": "disconnect", "who": "B", "now": t - 1000},
              {"do": "set", "who": "A", "period": DAY, "now": t},
              {"do": "set", "who": "A", "period": MONTH, "now": t + 60_000},
              {"do": "connect", "who": "B", "now": t + 3_600_000},
              {"do": "deliver", "who": "B", "now": t + 3_600_050},
              {"do": "deliver", "who": "A", "now": t + 3_600_120}],
             {"A": side(MONTH, 2, "A", ["ourSet", "ourSet"], True),
              "B": side(MONTH, 2, "A", ["theirSet"], True)}),
        case("both changed it while apart: the higher version wins on both",
             [{"do": "set", "who": "A", "period": DAY, "now": t},
              {"do": "deliver", "who": "B", "now": t + 50},
              {"do": "deliver", "who": "A", "now": t + 100},
              {"do": "disconnect", "who": "B", "now": t + 1000},
              {"do": "set", "who": "B", "period": WEEK, "now": t + 60_000},
              {"do": "set", "who": "B", "period": MONTH, "now": t + 120_000},
              {"do": "set", "who": "A", "period": 0, "now": t + 180_000},
              {"do": "connect", "who": "A", "now": t + 3_600_000},
              {"do": "deliver", "who": "A", "now": t + 3_600_050},
              {"do": "deliver", "who": "B", "now": t + 3_600_060},
              {"do": "deliver", "who": "B", "now": t + 3_600_100},
              {"do": "deliver", "who": "A", "now": t + 3_600_110}],
             {"A": side(MONTH, 3, "B", ["ourSet", "ourOff", "theirSet"], True),
              "B": side(MONTH, 3, "B", ["theirSet", "ourSet", "ourSet"], True)}),
        case("B turns it off after it took A's change",
             [{"do": "set", "who": "A", "period": WEEK, "now": t},
              {"do": "deliver", "who": "B", "now": t + 40},
              {"do": "set", "who": "B", "period": 0, "now": t + 41},
              {"do": "deliver", "who": "A", "now": t + 90},
              {"do": "deliver", "who": "A", "now": t + 95},
              {"do": "deliver", "who": "B", "now": t + 150}],
             {"A": side(0, 2, "B", ["ourSet", "theirOff"], True),
              "B": side(0, 2, "B", ["theirSet", "ourOff"], True)}),
        case("A lost its timer and changes it again: its new change wins on both",
             [{"do": "set", "who": "A", "period": WEEK, "now": t},
              {"do": "deliver", "who": "B", "now": t + 50},
              {"do": "deliver", "who": "A", "now": t + 100},
              {"do": "forget", "who": "A", "now": t + 1000},
              {"do": "set", "who": "A", "period": DAY, "now": t + 2000},
              {"do": "deliver", "who": "B", "now": t + 2050},
              {"do": "deliver", "who": "A", "now": t + 2100}],
             {"A": side(DAY, 1, "A", ["ourSet", "ourSet"], True),
              "B": side(DAY, 1, "A", ["theirSet", "theirSet"], True)}),
        case("a contact that never answers stays unconfirmed",
             [{"do": "set", "who": "A", "period": DAY, "now": t}],
             {"A": side(DAY, 1, "A", ["ourSet"], False), "B": side(0, 0, None, [], None, 1)}),
    ]


def change(version, period, at):
    return {"version": version, "period": period, "at": at}


def expiry_cases():
    out = []

    def case(name, expect_expires, expect_keep, **facts):
        out.append({"name": name, "facts": facts, "expect": {"expires": expect_expires, "keep": expect_keep},
                    "got": expiry(facts)})

    s = NOW // 1000  # a whole second
    sent_ms = s * 1000
    week_on = [change(1, WEEK, sent_ms - 3_600_000)]
    # A chat with a person.
    case("ours, with its end", sent_ms + WEEK * 1000, True, chat="person", ours=True, time=sent_ms,
         tag={"sent": s, "period": WEEK}, now=sent_ms + 1000)
    case("ours, gone", sent_ms + DAY * 1000, False, chat="person", ours=True, time=sent_ms,
         tag={"sent": s, "period": DAY}, now=sent_ms + DAY * 1000)
    case("ours, an hour", sent_ms + HOUR * 1000, True, chat="person", ours=True, time=sent_ms,
         tag={"sent": s, "period": HOUR}, now=sent_ms + HOUR * 1000 - 1)
    case("theirs, with its end, came at once", sent_ms + WEEK * 1000, True, chat="person", ours=False, time=sent_ms,
         arrived=sent_ms + 300, tag={"sent": s, "period": WEEK}, changes=week_on, now=sent_ms + 400)
    case("theirs, came two days late: still from its sending", sent_ms + WEEK * 1000, True, chat="person",
         ours=False, time=sent_ms, arrived=sent_ms + 2 * DAY * 1000, tag={"sent": s, "period": WEEK},
         now=sent_ms + 2 * DAY * 1000)
    case("theirs, came after its end: never kept", sent_ms + DAY * 1000, False, chat="person", ours=False,
         time=sent_ms, arrived=sent_ms + 2 * DAY * 1000, tag={"sent": s, "period": DAY},
         now=sent_ms + 2 * DAY * 1000)
    case("a sender's clock a day ahead counts from its arrival here", sent_ms + WEEK * 1000, True, chat="person",
         ours=False, time=sent_ms + DAY * 1000, arrived=sent_ms, tag={"sent": s + DAY, "period": WEEK},
         now=sent_ms + 1000)
    case("its end wins over the timer held here (it was turned off meanwhile)", sent_ms + DAY * 1000, True,
         chat="person", ours=False, time=sent_ms, arrived=sent_ms + 50, tag={"sent": s, "period": DAY},
         changes=[change(1, DAY, sent_ms - 9_000_000), change(2, 0, sent_ms - 10)], now=sent_ms + 60)
    case("theirs without an end takes the change made before it", sent_ms + WEEK * 1000, True, chat="person",
         ours=False, time=sent_ms, arrived=sent_ms + 80, changes=week_on, now=sent_ms + 100)
    case("without an end, written before the timer: kept", None, True, chat="person", ours=False,
         time=sent_ms - 7_200_000, arrived=sent_ms + 80, changes=week_on, now=sent_ms + 100)
    case("without an end: the highest version made before it, not the newest", sent_ms + DAY * 1000, True,
         chat="person", ours=False, time=sent_ms, arrived=sent_ms,
         changes=[change(1, DAY, sent_ms - 50_000), change(2, MONTH, sent_ms + 50_000)], now=sent_ms + 1000)
    case("two changes before it: the higher version, whatever their clocks say", sent_ms + DAY * 1000, True,
         chat="person", ours=False, time=sent_ms, arrived=sent_ms,
         changes=[change(1, WEEK, sent_ms - 10_000), change(2, DAY, sent_ms - 60_000)], now=sent_ms + 1000)
    case("ours without an end (we did not know yet) takes the change made before it", sent_ms + MONTH * 1000, True,
         chat="person", ours=True, time=sent_ms, changes=[change(3, MONTH, sent_ms - 500)], now=sent_ms + 1000)
    case("a resend of a message that ended here is not taken again", sent_ms + DAY * 1000, False, chat="person",
         ours=False, time=sent_ms, arrived=sent_ms + 3 * DAY * 1000,
         changes=[change(1, DAY, sent_ms - 1000), change(2, 0, sent_ms + DAY * 1000)],
         now=sent_ms + 3 * DAY * 1000)
    case("an old client's message, no timer known", None, True, chat="person", ours=False, time=sent_ms,
         arrived=sent_ms + 5, now=sent_ms + 10)
    case("Saved Messages never", None, True, chat="saved", ours=True, time=sent_ms, changes=week_on,
         now=sent_ms + 2 * WEEK * 1000)
    # A group: only the end its author gave a message.
    case("ours in a group, with our end", sent_ms + 6 * HOUR * 1000, True, chat="group", ours=True, time=sent_ms,
         tag={"sent": s, "period": 6 * HOUR}, now=sent_ms + 1000)
    case("ours in a group without our timer: never", None, True, chat="group", ours=True, time=sent_ms,
         now=sent_ms + YEAR * 1000)
    case("a member's message with the author's end", sent_ms + DAY * 1000, True, chat="group", ours=False,
         time=sent_ms, arrived=sent_ms + 200, tag={"sent": s, "period": DAY, "firstHand": True}, now=sent_ms + 300)
    case("a member's message without an end: never, whatever others chose", None, True, chat="group", ours=False,
         time=sent_ms, arrived=sent_ms + 200, now=sent_ms + YEAR * 1000)
    case("a row of history with the end a server relayed", sent_ms + WEEK * 1000, True, chat="group", ours=False,
         time=sent_ms, arrived=sent_ms + 600_000, tag={"sent": s, "period": WEEK, "firstHand": False},
         now=sent_ms + 600_000)
    case("a row of history that came after its end: never kept", sent_ms + HOUR * 1000, False, chat="group",
         ours=False, time=sent_ms, arrived=sent_ms + 2 * HOUR * 1000, tag={"sent": s, "period": HOUR,
                                                                           "firstHand": False},
         now=sent_ms + 2 * HOUR * 1000)
    case("a member's clock an hour ahead counts from its arrival here", sent_ms + DAY * 1000, True, chat="group",
         ours=False, time=sent_ms, arrived=sent_ms, tag={"sent": s + 3600, "period": DAY, "firstHand": True},
         now=sent_ms + 1000)
    return out


def end_cases():
    first = {"firstHand": True, "expires": NOW + DAY * 1000}
    relayed = {"firstHand": False, "expires": NOW + WEEK * 1000}
    other_first = {"firstHand": True, "expires": NOW + HOUR * 1000}
    other_relayed = {"firstHand": False, "expires": NOW + HOUR * 1000}
    out = []
    for name, held, incoming, expect in (
            ("the first end of a message", None, relayed, relayed),
            ("the author's own end replaces one a server relayed", relayed, first, first),
            ("a relayed end never replaces the author's", first, relayed, first),
            ("the author's first end is final", first, other_first, first),
            ("the first relayed end stands until the author's", relayed, other_relayed, relayed)):
        out.append({"name": name, "held": held, "incoming": incoming, "expect": expect,
                    "got": take_end(held, incoming)})
    return out


def resend_cases():
    now = NOW
    many = []
    # 40 of our messages ten minutes apart, the newest sent 40 minutes ago, each ending a day after it.
    for n in range(40):
        sent = (now - 40 * 60_000 - n * 600_000) // 1000
        many.append({"id": "m%02d" % n, "sent": sent, "expires": sent * 1000 + DAY * 1000})
    few = [
        {"id": "old", "sent": (now - 8 * DAY * 1000) // 1000, "expires": now + 23 * DAY * 1000},
        {"id": "ending", "sent": (now - 60_000) // 1000, "expires": now + 30_000},
        {"id": "ended", "sent": (now - 2 * HOUR * 1000) // 1000, "expires": now - HOUR * 1000},
        {"id": "a", "sent": (now - 3 * HOUR * 1000) // 1000, "expires": now + 21 * HOUR * 1000},
        {"id": "b", "sent": (now - 2 * DAY * 1000) // 1000, "expires": now + 5 * DAY * 1000},
    ]
    out = []
    for name, own, expect in (
            ("the newest 32, oldest first", many, ["m%02d" % n for n in range(31, -1, -1)]),
            ("none older than 7 days, none with 60 s or less left, none ended", few, ["b", "a"])):
        out.append({"name": name, "own": own, "now": now, "expect": expect, "got": resend(own, now)})
    return out


def private_cases():
    out = []
    anchor = text_anchor(0x5EC2E7A1)
    other = text_anchor(0x00C0FFEE)
    third = text_anchor(0x7A3B0001)

    def packet(name, kind, data, why):
        out.append({"type": "packet", "name": name, "kind": kind, "hex": data.hex().upper(),
                    "read": READERS[kind](data), "why": why})

    good = group_tag(KIND_PRIVATE, anchor, KEY_MID, NOW // 1000, DAY)
    packet("a private text, kind 3", "groupTag", good, "the anchor the author gave it")
    packet("kind 3 with bytes after its id", "groupTag", good[:13] + b"\x01" + good[14:],
           "a text anchor with bytes after its id")
    packet("kind 3 with id 0", "groupTag", group_tag(KIND_PRIVATE, text_anchor(0), KEY_MID, NOW // 1000, DAY),
           "no anchor")
    packet("kind 4 in a group", "groupTag", good[:8] + b"\x04" + good[9:], "an unknown kind")
    packet("kind 3 to a person", "personTag", person_tag(KIND_PRIVATE, anchor, NOW // 1000, DAY),
           "a person's end has no kind 3")

    def bind(name, expect, texts, end_anchor=anchor, arrived=NOW, privately=True, first_hand=True):
        end = {"anchor": end_anchor, "arrived": arrived, "privately": privately, "firstHand": first_hand}
        out.append({"type": "bind", "name": name, "texts": texts, "end": end, "expect": expect,
                    "got": bind_private(texts, end)})

    named = {"binds": 0, "takesAnchor": False}
    bind("the newest text without an anchor, 2 s before", {"binds": 1, "takesAnchor": True},
         [{"arrived": NOW - 30_000, "anchor": None}, {"arrived": NOW - 2_000, "anchor": None}])
    bind("the text its anchor names, older", named,
         [{"arrived": NOW - 40_000, "anchor": anchor}, {"arrived": NOW - 1_000, "anchor": None}])
    bind("a text with another anchor is passed over", {"binds": 0, "takesAnchor": True},
         [{"arrived": NOW - 5_000, "anchor": None}, {"arrived": NOW - 1_000, "anchor": other}])
    bind("exactly 60 s before", {"binds": 0, "takesAnchor": True}, [{"arrived": NOW - 60_000, "anchor": None}])
    bind("61 s before: none, dropped", {"binds": None, "takesAnchor": False},
         [{"arrived": NOW - 61_000, "anchor": None}])
    bind("no private text: dropped, it does not wait", {"binds": None, "takesAnchor": False}, [])
    bind("every text has its anchor: dropped", {"binds": None, "takesAnchor": False},
         [{"arrived": NOW - 3_000, "anchor": other}, {"arrived": NOW - 1_000, "anchor": third}])
    bind("two texts that came in one second: the later", {"binds": 1, "takesAnchor": True},
         [{"arrived": NOW - 1_000, "anchor": None}, {"arrived": NOW - 1_000, "anchor": None}])
    bind("to the group, not privately: dropped", {"binds": None, "takesAnchor": False},
         [{"arrived": NOW - 1_000, "anchor": None}], privately=False)
    bind("relayed by another member: dropped", {"binds": None, "takesAnchor": False},
         [{"arrived": NOW - 1_000, "anchor": None}], first_hand=False)

    own = [{"id": "private", "sent": (NOW - HOUR * 1000) // 1000, "expires": NOW + 23 * HOUR * 1000, "private": True},
           {"id": "public", "sent": (NOW - 2 * HOUR * 1000) // 1000, "expires": NOW + 22 * HOUR * 1000}]
    out.append({"type": "resend", "name": "a private message's end does not go again", "own": own, "now": NOW,
                "expect": ["public"], "got": resend(own, NOW)})
    return out


EXPECT_PRIVATE_READ = {"a private text, kind 3"}


def relayed_cases():
    author, server, other = KEY_LOW, KEY_MID, KEY_HIGH
    out = []

    def case(name, expect, sender, served_by, arrived, stored=NOW, privately=True):
        end = {"from": sender, "author": author, "privately": privately, "arrived": arrived}
        row = {"servedBy": served_by, "stored": stored}
        out.append({"name": name, "end": end, "row": row, "expect": expect, "got": relayed_taken(end, row)})

    case("the member who served the row, its end right before it", True, server, server, NOW - 200)
    case("another member sends a relayed end for a row a member served", False, other, server, NOW - 200)
    case("the member who served the row, after the window", False, server, server, NOW + 61_000)
    case("the member who served the row, exactly 60 s after it", True, server, server, NOW + 60_000)
    case("the member who served the row, 61 s before it", False, server, server, NOW - 61_000)
    case("a row that came live from its author", False, server, None, NOW - 200)
    case("a row the author served, relayed by another member", False, other, author, NOW - 200)
    case("the member who served the row, to the group, not privately", False, server, server, NOW - 200,
         privately=False)
    case("the author's own end, whatever brought the row and whenever", True, author, server, NOW + 3_600_000,
         privately=False)
    case("the author's own end for a row it served itself", True, author, author, NOW - 200)
    return out


EXPECT_RELAYED_TAKEN = {"the member who served the row, its end right before it",
                        "the member who served the row, exactly 60 s after it",
                        "the author's own end, whatever brought the row and whenever",
                        "the author's own end for a row it served itself"}


def remaining_cases():
    out = []
    for left in (6 * DAY + 23 * HOUR, DAY, DAY - 1, 5 * HOUR + 59 * MINUTE, HOUR, HOUR - 1, 2 * MINUTE + 30, 59, 1,
                 364 * DAY + 5):
        expires = NOW + left * 1000
        out.append({"expires": expires, "now": NOW, "leftSeconds": left, "expect": remaining(expires, NOW)})
    return out


def serve_cases():
    return [{"name": name, "expires": expires, "now": NOW, "serves": serves(expires, NOW),
             "backup": backup(expires, NOW)}
            for name, expires in (("no timer", None), ("an hour left", NOW + 3_600_000),
                                  ("61 s left", NOW + 61_000), ("exactly 60 s left", NOW + 60_000),
                                  ("10 s left", NOW + 10_000), ("ended", NOW), ("ended a day ago", NOW - 86_400_000))]


def new_chat_cases():
    out = []
    for kind in ("contact", "groupCreated", "groupJoined", "saved", "existing"):
        for default in (0, WEEK):
            out.append({"kind": kind, "default": default, "now": NOW, "expect": new_chat(kind, default, NOW)})
    return out


# ---------------------------------------------------------------------------------------------------------------
# What the hand-written answers must be, checked against the reference.

EXPECT_REMAINING = [{"unit": "day", "count": 6}, {"unit": "day", "count": 1}, {"unit": "hour", "count": 23},
                    {"unit": "hour", "count": 5}, {"unit": "hour", "count": 1}, {"unit": "minute", "count": 59},
                    {"unit": "minute", "count": 2}, {"unit": "minute", "count": 1}, {"unit": "minute", "count": 1},
                    {"unit": "day", "count": 364}]
EXPECT_SERVE = [(True, True), (True, True), (True, True), (False, True), (False, True), (False, False),
                (False, False)]
EXPECT_NEW = {("contact", WEEK): "ourDefault", ("groupCreated", WEEK): "ownDefault",
              ("groupJoined", WEEK): "ownDefault"}
EXPECT_LABELS = {DAY: ("day", 1), WEEK: ("week", 1), MONTH: ("month", 1), YEAR: ("year", 1), 2 * DAY: ("day", 2),
                 14 * DAY: ("week", 2), 62 * DAY: ("month", 2), 217 * DAY: ("month", 7), 28 * DAY: ("week", 4),
                 HOUR: ("hour", 1), 6 * HOUR: ("hour", 6), 12 * HOUR: ("hour", 12), 36 * HOUR: ("hour", 36),
                 48 * HOUR: ("day", 2), 90 * MINUTE: ("minute", 90), MINUTE: ("minute", 1), 0: ("off", 0)}
EXPECT_READ_DROPS = {"person-flags-ignored"}


def wrong_cases(cases):
    for entry in cases["periods"]:
        want = EXPECT_LABELS.get(entry["seconds"])
        if want is not None and (entry["label"]["unit"], entry["label"]["count"]) != want:
            yield "period %d: label %s" % (entry["seconds"], entry["label"])
    for entry in cases["packets"]:
        if entry["read"] is None:
            yield "packet %s: the reference drops it" % entry["id"]
        expected_length = {"personSetting": PERSON_SETTING_LENGTH, "personTag": PERSON_TAG_LENGTH,
                           "groupTag": GROUP_TAG_LENGTH}[entry["kind"]]
        if len(entry["hex"]) != 2 * expected_length:
            yield "packet %s: %d bytes" % (entry["id"], len(entry["hex"]) // 2)
    for entry in cases["drops"]:
        if (entry["read"] is None) == (entry["id"] in EXPECT_READ_DROPS):
            yield "drop %s: the reference reads %s" % (entry["id"], entry["read"])
    for entry in cases["may"]:
        if may(entry["facts"]) != entry["expect"]:
            yield "may %s: the reference says %s" % (entry["name"], may(entry["facts"]))
    for kind in ("person", "set", "expiry", "scenarios", "ends", "resend"):
        for entry in cases[kind]:
            if entry["got"] != entry["expect"]:
                yield "%s %s: the reference says %s" % (kind, entry["name"], json.dumps(entry["got"]))
    for entry in cases["privateEnds"]:
        if entry["type"] == "packet" and (entry["read"] is not None) != (entry["name"] in EXPECT_PRIVATE_READ):
            yield "privateEnds %s: the reference reads %s" % (entry["name"], entry["read"])
        if entry["type"] == "packet" and entry["read"] is not None and entry["read"]["kind"] != KIND_PRIVATE:
            yield "privateEnds %s: kind %s" % (entry["name"], entry["read"]["kind"])
        if entry["type"] in ("bind", "resend") and entry["got"] != entry["expect"]:
            yield "privateEnds %s: the reference says %s" % (entry["name"], json.dumps(entry["got"]))
    for entry in cases["relayed"]:
        if entry["got"] != entry["expect"] or entry["expect"] != (entry["name"] in EXPECT_RELAYED_TAKEN):
            yield "relayed %s: the reference says %s" % (entry["name"], entry["got"])
    for entry, want in zip(cases["remaining"], EXPECT_REMAINING):
        if entry["expect"] != want:
            yield "remaining %d s: the reference says %s" % (entry["leftSeconds"], entry["expect"])
    for entry, want in zip(cases["serve"], EXPECT_SERVE):
        if (entry["serves"], entry["backup"]) != want:
            yield "serve %s: the reference says %s" % (entry["name"], (entry["serves"], entry["backup"]))
    for entry in cases["newChat"]:
        want = EXPECT_NEW.get((entry["kind"], entry["default"]))
        if entry["expect"]["line"] != want:
            yield "newChat %s %d: the reference says %s" % (entry["kind"], entry["default"], entry["expect"]["line"])
    for entry in cases["scenarios"]:
        a, b = entry["got"]["A"], entry["got"]["B"]
        if a["waiting"] == 0 and b["waiting"] == 0 and (a["period"], a["version"], a["changer"]) != (
                b["period"], b["version"], b["changer"]):
            yield "scenario %s: the two devices end apart" % entry["name"]
    for kind in ("may", "person", "set", "expiry", "scenarios", "serve", "ends", "resend", "privateEnds", "relayed"):
        names = [entry["name"] for entry in cases[kind]]
        if len(names) != len(set(names)):
            yield "%s: two cases with one name" % kind
    for kind in ("packets", "drops"):
        names = [entry["id"] for entry in cases[kind]]
        if len(names) != len(set(names)):
            yield "%s: two cases with one id" % kind


def build():
    cases = {"periods": period_cases(), "packets": packet_cases(), "drops": drop_cases(), "may": may_cases(),
             "person": person_cases(), "set": set_cases(), "scenarios": scenario_cases(), "expiry": expiry_cases(),
             "ends": end_cases(), "resend": resend_cases(), "remaining": remaining_cases(), "serve": serve_cases(),
             "newChat": new_chat_cases(), "privateEnds": private_cases(), "relayed": relayed_cases()}
    return cases


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("auto_delete_vectors.json"))]
    cases = build()
    wrong = list(wrong_cases(cases))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    # The clients read "expect"; "got" is the reference's own answer, checked equal above, and not written.
    for kind in ("person", "set", "expiry", "scenarios", "ends", "resend", "privateEnds", "relayed"):
        for entry in cases[kind]:
            entry.pop("got", None)
    constants = {"minPeriod": MIN_PERIOD, "maxPeriod": MAX_PERIOD, "hour": HOUR, "day": DAY, "week": WEEK,
                 "month": MONTH, "year": YEAR, "offered": OFFERED, "other": OTHER, "serveMarginMs": SERVE_MARGIN_MS,
                 "keptChanges": KEPT_CHANGES, "resendMost": RESEND_MOST, "resendWindowMs": RESEND_WINDOW_MS,
                 "unconfirmedAfterMs": UNCONFIRMED_AFTER_MS, "personSettingId": PERSON_SETTING_ID,
                 "personTagId": PERSON_TAG_ID, "groupTagId": GROUP_TAG_ID, "lines": list(LINES),
                 "roles": list(ROLES), "kindPrivate": KIND_PRIVATE, "privateBindMs": PRIVATE_BIND_MS,
                 "relayWindowMs": RELAY_WINDOW_MS}
    text = json.dumps({"rule": RULE, "constants": constants, "cases": cases}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            try:
                with open(path, encoding="utf-8") as handle:
                    if handle.read() != text:
                        print("%s is not what build_auto_delete_vectors.py writes" % path, file=sys.stderr)
                        return 1
            except FileNotFoundError:
                print("%s is missing" % path, file=sys.stderr)
                return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    print(", ".join("%d %s" % (len(cases[k]), k) for k in cases))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
