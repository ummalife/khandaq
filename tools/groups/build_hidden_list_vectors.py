#!/usr/bin/env python3
"""The shared cases of docs/GROUP-HIDDEN-LIST.md (GRP-31): the member list of a group, hidden from its ordinary members
by its founder and moderators, as a reference implementation, the cases, and hidden_list_vectors.json, which the tests
of the clients read.

    python3 -I build_hidden_list_vectors.py [--check] [FILE]     FILE: hidden_list_vectors.json next to this script

"packets" build each packet from its fields, byte by byte, and read it back; "reads" are packets a receiver reads or
drops by their bytes alone (section 3); "state" says what a member holds after a state packet from a peer of a role,
and whether a line goes into the group's log (sections 2 and 6); "setAt" the time a setter writes (section 2); "join"
what a device sends to a peer that joins (section 4); "changes" when a setter's changes go to the group (section 4);
"view" what a member's screens show of the members by its role and the state it holds (sections 5 and 6).

What a case comes to is written by hand (BY_HAND) and must be what the reference says.
"""
import json
import struct
import sys
from pathlib import Path

RULE = "docs/GROUP-HIDDEN-LIST.md"
MAGIC = bytes.fromhex("667788113435")
VERSION = 0x02
PKT_STATE = 0x6D
STATE_SIZE = 18
FLAG_CHANGE = 0x01
CLOCK_SLACK_SECONDS = 300
JOIN_DELAY_SECONDS = 5
JOIN_JITTER_SECONDS = 6
CHANGE_SECONDS = 30
COMMUNITY = "CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F"

NOW = 1_766_361_600  # 22.12.2025 00:00 UTC, a fixed time for every case
HOUR = 3_600
DAY = 86_400
ROLES = ("founder", "moderator", "user", "observer")
MANAGERS = ("founder", "moderator")


def key(number):
    """A member's public key in the group, made up for a case: 32 bytes of one value."""
    return (bytes([number]) * 32).hex().upper()


def head(packet_id):
    return MAGIC + bytes([VERSION, packet_id])


# ---------------------------------------------------------------------------------------------------------------
# The reference: the packet (section 3).


def build_state(flags, set_at, hidden):
    return head(PKT_STATE) + struct.pack(">BQB", flags, set_at, hidden)


def read_state(data):
    """A state packet as its fields, or the reason it is dropped (rule 11)."""
    if len(data) < 8 or data[:6] != MAGIC or data[6] != VERSION or data[7] != PKT_STATE:
        return None, "notThisPacket"
    if len(data) != STATE_SIZE:
        return None, "length"
    flags, set_at, hidden = struct.unpack(">BQB", data[8:18])
    if set_at == 0:
        return None, "time"
    if hidden > 1:
        return None, "hidden"
    return {"change": bool(flags & FLAG_CHANGE), "setAt": set_at, "hidden": hidden}, None


# ---------------------------------------------------------------------------------------------------------------
# The reference: the state (section 2), what travels (section 4) and what is shown (sections 5 and 6).


def order_key(state):
    """Which state is newer (rule 6): the greater setAt; at the same setAt, hidden over shown."""
    return state["setAt"], state["hidden"]


def take_state(case):
    """What a member holds after a state packet (rules 8 and 9), and the line of rule 26."""
    held = case.get("held")
    if case.get("community", False):
        return {"outcome": "dropped", "reason": "community", "held": held}
    incoming, reason = read_state(bytes.fromhex(case["hex"]))
    if incoming is None:
        return {"outcome": "dropped", "reason": reason, "held": held}
    if case["role"] not in MANAGERS:
        return {"outcome": "dropped", "reason": "role", "held": held}
    if incoming["setAt"] > case["now"] + CLOCK_SLACK_SECONDS:
        return {"outcome": "dropped", "reason": "future", "held": held}
    state = {"setAt": incoming["setAt"], "hidden": incoming["hidden"]}
    if held is None or order_key(state) > order_key(held):
        before = 0 if held is None else held["hidden"]
        line = None
        if incoming["change"] and state["hidden"] != before:
            line = "hid" if state["hidden"] == 1 else "showed"
        return {"outcome": "newer", "held": state, "line": line}
    if order_key(state) == order_key(held):
        return {"outcome": "same", "held": held, "line": None}
    return {"outcome": "older", "held": held, "line": None}


def set_at(case):
    """The time a setter writes into a change (rule 7)."""
    held = case.get("heldSetAt")
    return case["now"] if held is None else max(case["now"], held + 1)


def join(case):
    """What a device sends to a peer that joins (rule 14): the state at once and again 5 + random(0..6) s later."""
    if case.get("community", False) or case["ourRole"] not in MANAGERS or case.get("held") is None:
        return "nothing"
    return "nowAndLater"


def changes(case):
    """When a setter's changes go to the whole group (rules 13 and 15): at once, or when the 30 s since the last send
    end, the last change alone; each change holds the state at once, its setAt by rule 7."""
    held_at = case.get("heldSetAt")
    sent_at = None
    pending = None
    sends = []
    for offset, hidden in case["changes"]:
        if pending is not None and sent_at + CHANGE_SECONDS <= offset:
            sent_at += CHANGE_SECONDS
            sends.append({"at": sent_at, "setAt": pending["setAt"], "hidden": pending["hidden"]})
            pending = None
        held_at = set_at({"heldSetAt": held_at, "now": NOW + offset})
        state = {"setAt": held_at, "hidden": hidden}
        if sent_at is None or offset - sent_at >= CHANGE_SECONDS:
            sent_at = offset
            sends.append({"at": offset, "setAt": state["setAt"], "hidden": hidden})
        else:
            pending = state
    if pending is not None:
        sends.append({"at": sent_at + CHANGE_SECONDS, "setAt": pending["setAt"], "hidden": pending["hidden"]})
    return sends


def view(case):
    """What a member's screens show of the members (sections 5 and 6)."""
    held = case.get("held")
    community = case.get("community", False)
    manager = case["ourRole"] in MANAGERS
    hidden_view = not community and held is not None and held["hidden"] == 1 and not manager
    you = case["you"]
    authors = set(case.get("authors", []))

    def shown(row):
        return not hidden_view or row["key"] == you or row["role"] in MANAGERS

    rows = case["rows"]
    listed = [row for row in rows if shown(row)]
    others = [row for row in rows if row["key"] != you]
    control = None
    if not community and manager:
        control = {"enabled": case["connected"], "on": held is not None and held["hidden"] == 1}
    return {
        "hidden": hidden_view,
        "list": [row["key"] for row in listed],
        "oldHeading": any(row["part"] == "old" for row in listed),
        "othersLine": len(listed) < len(rows),
        "mentions": sorted(row["key"] for row in others if shown(row) or row["key"] in authors),
        "contactsOffer": sorted(row["key"] for row in others if shown(row)),
        "peerLines": not hidden_view,
        "roleLines": ["moderator"] if hidden_view else ["moderator", "member", "observer"],
        "ownLines": True,
        "namedAuthors": sorted(authors),
        "control": control,
    }


# ---------------------------------------------------------------------------------------------------------------
# The cases.


def held(hidden, at=NOW - HOUR):
    return {"setAt": at, "hidden": hidden}


def packet_cases():
    cases = []
    for ident, flags, at, hidden in (("state-hidden", 0, NOW, 1), ("state-shown", 0, NOW, 0),
                                     ("change-hidden", FLAG_CHANGE, NOW, 1), ("change-shown", FLAG_CHANGE, NOW, 0)):
        data = build_state(flags, at, hidden)
        cases.append({"id": ident, "fields": {"flags": flags, "setAt": at, "hidden": hidden},
                      "hex": data.hex().upper(), "read": read_state(data)[0]})
    return cases


def read_cases():
    good = build_state(FLAG_CHANGE, NOW, 1)
    raw = [
        ("short", good[:-1]),
        ("long", good + b"\x00"),
        ("head-only", good[:8]),
        ("version-1", MAGIC + bytes([0x01, PKT_STATE]) + good[8:]),
        ("other-magic", bytes.fromhex("667788113436") + good[6:]),
        ("photo-state-id", head(0x6A) + good[8:]),
        ("next-id", head(0x6E) + good[8:]),
        ("time-zero", build_state(FLAG_CHANGE, 0, 1)),
        ("hidden-two", build_state(FLAG_CHANGE, NOW, 2)),
        ("hidden-ff", build_state(FLAG_CHANGE, NOW, 0xFF)),
        ("flags-unknown-bits", build_state(0xFE, NOW, 1)),
        ("flags-all", build_state(0xFF, NOW, 0)),
        ("time-top-bit", build_state(0, 0xFFFFFFFFFFFFFFFF, 1)),
        ("time-one", build_state(0, 1, 0)),
    ]
    cases = []
    for ident, data in raw:
        read, reason = read_state(data)
        cases.append({"id": ident, "hex": data.hex().upper(), "read": read, "reason": reason})
    return cases


def state_cases():
    hide = build_state(0, NOW, 1).hex().upper()
    hide_change = build_state(FLAG_CHANGE, NOW, 1).hex().upper()
    show_change = build_state(FLAG_CHANGE, NOW, 0).hex().upper()
    raw = [
        ("founder-first", {"role": "founder", "hex": hide}),
        ("moderator-first-change", {"role": "moderator", "hex": hide_change}),
        ("first-shown-change", {"role": "founder", "hex": show_change}),
        ("user-dropped", {"role": "user", "hex": hide_change}),
        ("observer-dropped", {"role": "observer", "hex": hide_change}),
        # toxcore does not know the sender's role yet: the state may come before the group synced here (rule 14).
        ("role-not-known-dropped", {"role": "unknown", "hex": hide_change}),
        ("community-dropped", {"role": "founder", "hex": hide_change, "community": True}),
        ("shown-over-hidden", {"role": "moderator", "hex": show_change, "held": held(1)}),
        ("hidden-over-shown", {"role": "founder", "hex": hide_change, "held": held(0)}),
        ("newer-same-value", {"role": "founder", "hex": hide_change, "held": held(1)}),
        ("newer-without-change", {"role": "moderator", "hex": hide, "held": held(0)}),
        ("older-than-held", {"role": "founder", "hex": build_state(FLAG_CHANGE, NOW - DAY, 0).hex().upper(),
                             "held": held(1)}),
        ("same-second-hidden-wins", {"role": "founder", "hex": build_state(0, NOW - HOUR, 1).hex().upper(),
                                     "held": held(0)}),
        ("same-second-shown-loses", {"role": "founder", "hex": build_state(FLAG_CHANGE, NOW - HOUR, 0).hex().upper(),
                                     "held": held(1)}),
        ("same", {"role": "moderator", "hex": build_state(FLAG_CHANGE, NOW - HOUR, 1).hex().upper(),
                  "held": held(1)}),
        ("future-within-slack", {"role": "founder", "hex": build_state(0, NOW + 300, 1).hex().upper()}),
        ("future-past-slack", {"role": "founder", "hex": build_state(0, NOW + 301, 1).hex().upper()}),
        # Compared unsigned: a value with the top bit set is in the future, not before 1970.
        ("time-top-bit", {"role": "founder", "hex": build_state(0, 0xFFFFFFFFFFFFFFFF, 1).hex().upper(),
                          "held": held(0)}),
        ("bad-length", {"role": "founder", "hex": hide_change[:-2]}),
        ("bad-hidden", {"role": "founder", "hex": build_state(FLAG_CHANGE, NOW, 2).hex().upper()}),
    ]
    cases = []
    for ident, case in raw:
        case = dict(case, now=NOW)
        cases.append(dict({"id": ident}, **case, expect=take_state(case)))
    return cases


def set_at_cases():
    raw = [("nothing-held", None, NOW), ("held-earlier", NOW - DAY, NOW), ("held-same-second", NOW, NOW),
           ("held-ahead-of-our-clock", NOW + 120, NOW)]
    return [{"id": ident, "heldSetAt": held_at, "now": now, "expect": set_at({"heldSetAt": held_at, "now": now})}
            for ident, held_at, now in raw]


def join_cases():
    raw = [
        ("founder-hidden", {"ourRole": "founder", "held": held(1)}),
        ("moderator-shown", {"ourRole": "moderator", "held": held(0)}),
        ("moderator-nothing-held", {"ourRole": "moderator", "held": None}),
        ("user-holds-it", {"ourRole": "user", "held": held(1)}),
        ("observer-holds-it", {"ourRole": "observer", "held": held(1)}),
        ("left-group", {"ourRole": "left", "held": held(1)}),
        ("community", {"ourRole": "founder", "held": held(1), "community": True}),
    ]
    return [dict({"id": ident}, **case, expect=join(case)) for ident, case in raw]


def change_cases():
    raw = [
        ("one", {"changes": [[0, 1]]}),
        ("two-within-30", {"changes": [[0, 1], [10, 0]]}),
        ("three-within-30-last-goes", {"changes": [[0, 1], [10, 0], [20, 1]]}),
        ("after-30", {"changes": [[0, 1], [30, 0]]}),
        ("after-40", {"changes": [[0, 1], [40, 0]]}),
        ("held-then-another-wait", {"changes": [[0, 1], [10, 0], [35, 1]]}),
        ("same-second", {"changes": [[0, 1], [0, 0]], "heldSetAt": NOW - DAY}),
        ("clock-behind-held", {"changes": [[0, 1]], "heldSetAt": NOW + 120}),
    ]
    return [dict({"id": ident}, **case, expect=changes(case)) for ident, case in raw]


FOUNDER = key(0x11)
MODERATOR = key(0x22)
WRITER = key(0x33)
READER = key(0x44)
OBSERVER = key(0x55)
YOU = key(0x66)
OLD_MODERATOR = key(0x77)
OLD_USER = key(0x88)
GONE = key(0x99)
MADE_MEMBER = key(0xAA)


def rows(our_role):
    return [
        {"key": FOUNDER, "role": "founder", "part": "current"},
        {"key": MODERATOR, "role": "moderator", "part": "current"},
        {"key": YOU, "role": our_role if our_role in ROLES else "user", "part": "current"},
        {"key": WRITER, "role": "user", "part": "current"},
        {"key": READER, "role": "user", "part": "current"},
        {"key": OBSERVER, "role": "observer", "part": "current"},
        {"key": OLD_MODERATOR, "role": "moderator", "part": "old"},
        {"key": OLD_USER, "role": "user", "part": "old"},
    ]


def view_cases():
    authors = [WRITER, MODERATOR, GONE]
    raw = [
        ("user-hidden", {"ourRole": "user", "held": held(1)}),
        ("observer-hidden", {"ourRole": "observer", "held": held(1)}),
        ("user-shown", {"ourRole": "user", "held": held(0)}),
        ("user-nothing-held", {"ourRole": "user", "held": None}),
        ("moderator-hidden", {"ourRole": "moderator", "held": held(1)}),
        ("founder-shown", {"ourRole": "founder", "held": held(0)}),
        ("founder-nothing-held", {"ourRole": "founder", "held": None}),
        ("founder-not-connected", {"ourRole": "founder", "held": held(1), "connected": False}),
        ("left-group-hidden", {"ourRole": "left", "held": held(1), "connected": False}),
        ("community", {"ourRole": "user", "held": held(1), "community": True}),
        ("community-founder", {"ourRole": "founder", "held": held(1), "community": True}),
        ("user-hidden-nobody-else", {"ourRole": "user", "held": held(1), "rows": [
            {"key": FOUNDER, "role": "founder", "part": "current"},
            {"key": YOU, "role": "user", "part": "current"}]}),
        ("user-hidden-no-authors", {"ourRole": "user", "held": held(1), "authors": []}),
        # The lines about ourselves (our join, our own role) are written whatever the list: here we were just made an
        # observer in a group whose list is hidden.
        ("own-lines-whatever-the-list", {"ourRole": "observer", "held": held(1)}),
        # A moderator made member leaves the list without a line about it, and their messages keep their name.
        ("moderator-made-member", {"ourRole": "user", "held": held(1), "authors": [MADE_MEMBER, WRITER],
                                   "rows": rows("user") + [{"key": MADE_MEMBER, "role": "user", "part": "current"}]}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"connected": True, "you": YOU, "authors": authors}, **case)
        case.setdefault("rows", rows(case["ourRole"]))
        cases.append(dict({"id": ident}, **case, expect=view(case)))
    return cases


def marks(keys):
    """Keys as their one repeated byte, for BY_HAND."""
    return " ".join("%02X" % bytes.fromhex(value)[0] for value in keys)


# The first five answers of a view case, as BY_HAND writes them: whole, and hidden from an ordinary member.
EVERYONE = ("11 22 66 33 44 55 77 88", "11 22 33 44 55 77 88", "11 22 33 44 55 77 88", False, True)
HIDDEN = ("11 22 66 77", "11 22 33 77", "11 22 77", True, False)
EVERY_ROLE = "moderator member observer"
NAMED = "22 33 99"

BY_HAND = {
    "reads": {
        "short": "length", "long": "length", "head-only": "length", "version-1": "notThisPacket",
        "other-magic": "notThisPacket", "photo-state-id": "notThisPacket", "next-id": "notThisPacket",
        "time-zero": "time", "hidden-two": "hidden", "hidden-ff": "hidden", "flags-unknown-bits": "read",
        "flags-all": "read", "time-top-bit": "read", "time-one": "read",
    },
    "state": {
        "founder-first": "newer", "moderator-first-change": "newer+hid", "first-shown-change": "newer",
        "user-dropped": "dropped:role", "observer-dropped": "dropped:role", "role-not-known-dropped": "dropped:role",
        "community-dropped": "dropped:community", "shown-over-hidden": "newer+showed",
        "hidden-over-shown": "newer+hid", "newer-same-value": "newer", "newer-without-change": "newer",
        "older-than-held": "older", "same-second-hidden-wins": "newer", "same-second-shown-loses": "older",
        "same": "same", "future-within-slack": "newer", "future-past-slack": "dropped:future",
        "time-top-bit": "dropped:future", "bad-length": "dropped:length", "bad-hidden": "dropped:hidden",
    },
    "setAt": {"nothing-held": 0, "held-earlier": 0, "held-same-second": 1, "held-ahead-of-our-clock": 121},
    "join": {
        "founder-hidden": "nowAndLater", "moderator-shown": "nowAndLater", "moderator-nothing-held": "nothing",
        "user-holds-it": "nothing", "observer-holds-it": "nothing", "left-group": "nothing", "community": "nothing",
    },
    # Each send: the second after the first change it goes, and the hidden it carries.
    "changes": {
        "one": [(0, 1)], "two-within-30": [(0, 1), (30, 0)], "three-within-30-last-goes": [(0, 1), (30, 1)],
        "after-30": [(0, 1), (30, 0)], "after-40": [(0, 1), (40, 0)],
        "held-then-another-wait": [(0, 1), (30, 0), (60, 1)], "same-second": [(0, 1), (30, 0)],
        "clock-behind-held": [(0, 1)],
    },
    # The view: the list, the @mentions, the pages that offer Add to contacts, the line "The other members are
    # hidden", the lines of another member's join, exit and name, the switch (offered: on or off, and enabled), the
    # lines of another member's new role that are written, whether the lines about ourselves are, and the authors
    # whose messages keep their name.
    "view": {
        "user-hidden": HIDDEN + (None, "moderator", True, NAMED),
        "observer-hidden": HIDDEN + (None, "moderator", True, NAMED),
        "user-shown": EVERYONE + (None, EVERY_ROLE, True, NAMED),
        "user-nothing-held": EVERYONE + (None, EVERY_ROLE, True, NAMED),
        "moderator-hidden": EVERYONE + ("on", EVERY_ROLE, True, NAMED),
        "founder-shown": EVERYONE + ("off", EVERY_ROLE, True, NAMED),
        "founder-nothing-held": EVERYONE + ("off", EVERY_ROLE, True, NAMED),
        "founder-not-connected": EVERYONE + ("on, disabled", EVERY_ROLE, True, NAMED),
        "left-group-hidden": HIDDEN + (None, "moderator", True, NAMED),
        "community": EVERYONE + (None, EVERY_ROLE, True, NAMED),
        "community-founder": EVERYONE + (None, EVERY_ROLE, True, NAMED),
        "user-hidden-nobody-else": ("11 66", "11", "11", False, False, None, "moderator", True, NAMED),
        "user-hidden-no-authors": ("11 22 66 77", "11 22 77", "11 22 77", True, False, None, "moderator", True, ""),
        "own-lines-whatever-the-list": HIDDEN + (None, "moderator", True, NAMED),
        "moderator-made-member": ("11 22 66 77", "11 22 33 77 AA", "11 22 77", True, False, None, "moderator", True,
                                  "33 AA"),
    },
}


def summary(kind, case):
    """A case's outcome in the words of BY_HAND."""
    expect = case.get("expect")
    if kind == "reads":
        return "read" if case["read"] is not None else case["reason"]
    if kind == "state":
        words = expect["outcome"] + (":" + expect["reason"] if "reason" in expect else "")
        return words + ("+" + expect["line"] if expect.get("line") else "")
    if kind == "setAt":
        return expect - case["now"]
    if kind == "changes":
        return [(send["at"], send["hidden"]) for send in expect]
    if kind == "view":
        control = expect["control"]
        switch = None
        if control is not None:
            switch = ("on" if control["on"] else "off") + ("" if control["enabled"] else ", disabled")
        return (marks(expect["list"]), marks(expect["mentions"]), marks(expect["contactsOffer"]),
                expect["othersLine"], expect["peerLines"], switch, " ".join(expect["roleLines"]), expect["ownLines"],
                marks(expect["namedAuthors"]))
    return expect


def checked(kind, cases):
    hand = BY_HAND[kind]
    if [case["id"] for case in cases] != list(hand):
        raise SystemExit("%s: the cases and the hand-written outcomes name different ids" % kind)
    for case in cases:
        if summary(kind, case) != hand[case["id"]]:
            raise SystemExit("%s %s: the reference says %r, the contract %r"
                             % (kind, case["id"], summary(kind, case), hand[case["id"]]))
    return cases


def vectors():
    return {
        "rule": RULE,
        "constants": {
            "magic": MAGIC.hex().upper(), "version": VERSION, "packets": {"state": PKT_STATE},
            "stateSize": STATE_SIZE, "flagChange": FLAG_CHANGE, "clockSlackSeconds": CLOCK_SLACK_SECONDS,
            "joinDelaySeconds": JOIN_DELAY_SECONDS, "joinJitterSeconds": JOIN_JITTER_SECONDS,
            "changeSeconds": CHANGE_SECONDS, "communityChatId": COMMUNITY, "now": NOW,
        },
        "packets": packet_cases(),
        "reads": checked("reads", read_cases()),
        "state": checked("state", state_cases()),
        "setAt": checked("setAt", set_at_cases()),
        "join": checked("join", join_cases()),
        "changes": checked("changes", change_cases()),
        "view": checked("view", view_cases()),
    }


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("hidden_list_vectors.json"))]
    text = json.dumps(vectors(), ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_hidden_list_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8", newline="\n") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
