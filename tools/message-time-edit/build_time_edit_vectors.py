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
EDIT_FACTS = {"chat", "ours", "kind", "state", "groupPrivate", "chunked", "wordsApart", "forwarded", "ageMs"}
HOWS = ("local", "inPlace", "packet")
HOUR_MS = 60 * 60 * 1000
WINDOW_MS = 48 * HOUR_MS
MINUTE_MS = 60 * 1000
SHOWN_FACTS = {"chat", "ours", "kind", "sentMs", "arrivedMs"}
SHOWN_KINDS = ("text", "file", "call")
# 14.12.2026 15:00 UTC, the day of the testers' report's answer.
AT = 1_797_260_400_000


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
    # told from the markup before them, nor one that went in pieces under one id.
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
    if facts.get("chunked", False):
        return no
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
    yield case("e11 a long text of ours that went in pieces under one id", False, None, chat="person", ours=True,
               kind="text", state="delivered", chunked=True, ageMs=hour)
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
    for case in cases["edit"] + cases["forward"]:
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
    for kind in ("cycle", "clock", "edit", "forward", "shown"):
        names = [case["name"] for case in cases[kind]]
        if len(names) != len(set(names)):
            yield "%s: two cases with one name" % kind


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("time_edit_vectors.json"))]
    cases = {"cycle": list(cycle_cases()), "clock": list(clock_cases()), "edit": list(edit_cases()),
             "forward": list(forward_cases()), "shown": list(shown_cases())}
    wrong = list(wrong_cases(cases))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": RULE, "cycles": list(CYCLES), "states": STATES, "hows": list(HOWS),
                       "windowMs": WINDOW_MS, "cases": cases}, ensure_ascii=False, indent=1) + "\n"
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
    print("%d cycle, %d clock, %d edit, %d forward, %d shown cases" % tuple(
        len(cases[k]) for k in ("cycle", "clock", "edit", "forward", "shown")))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
