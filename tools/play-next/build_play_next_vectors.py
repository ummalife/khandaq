#!/usr/bin/env python3
"""The shared test vectors of voice notes and circles that play one after another (task 29; docs/PLAY-NEXT.md): when
a voice note or a circle that a person started plays to its end on its own, the next one below in the same
conversation starts by itself. A reference implementation, its cases, and play_next_vectors.json, which the tests of
the clients read.

    python3 -I build_play_next_vectors.py [--check] [FILE]     FILE: play_next_vectors.json next to this script

"ends" cases are how the one that played stopped: "how" (the player reached the end of its file by playing, "end";
or "pause", "stop", "error", "call", "audio", "output", "left", "background", "record", "deleted", "filtered"), how
much of the file was left after the last seek by hand ("seekLeftMs", null for none) and whether the conversation stayed
open all the while it played ("stayedOpen"). Whether the next one is looked for.

"next" cases are the conversation's log in its order (each message with its "id", its "kind": "voice", "circle",
"video", "audio", "photo", "file", "text" or "service", whether it is "ours", where its "bytes" are: "here" whole,
"coming" by themselves, "tap" waiting for a tap, "stopped" after a download that stopped or failed; and "hidden" for a
message of a member hidden in a group, "deleted" for one deleted since) and the message that ended. What follows: "play"
the next one, "wait" for the next one's bytes, or "end", with the message it concerns.

"wait" cases are the wait for a next one whose bytes come by themselves: when they are whole ("wholeAtMs"), when the
download stopped ("stoppedAtMs"), and anything that ended the chain meanwhile ("event" with "how" and "atMs"). Whether
it plays, and when the client decides it ("atMs").

"follow" cases are the log at the moment the next one starts: the visible part ("view"), the rows of the one that
ended and of the next one ("ended", "next", "top" and "bottom" in the log's own units, growing downwards; a circle's
row at the size it plays at), the next one's "kind", whether the person is scrolling the log at that moment
("byHand") and whether the system asks for reduced motion ("reduceMotion"). Whether the log moves and to which top of
the visible part, whether the move is animated, and whether the next one plays (a circle plays only when at least half
on screen).

"speed" cases are the kinds of a chain in its order, the speed the first voice note played at and the person's
changes on the way ("changes": the index of the message during which the speed was set, and the new speed). The speed
each one starts at.

"glue" is what a client does round the functions, in words, with the tests that hold each client to it. What a case
comes to is written by hand and must be what the reference says, and a test that is named must be in a file of its
client. The clients land one by one, after this reference: a client whose test files are not all in the tree yet is
named as such and not checked; once they are, every test named for it must be in them.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TEST_FILES = {
    "android": ["khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
                "PlayNextVectorsTest.java"],
    "desktop": ["khandaq-desktop/test/model/airplaynext_test.cpp"],
    "ios": ["khandaq-ios/AntidoteTests/PlayNextVectorsTests.swift"],
}

CONSTANTS = {
    # The longest the chain waits for the bytes of a next one that come by themselves.
    "wait-ms": 30000,
    # An end reached when less than this was left after a seek by hand is the hand's end, not the file's own (Android
    # counts the same last 400 ms of a note as played out, MediaSeek.AT_END_MS).
    "hand-seek-tail-ms": 400,
    # The speed a circle plays at (a circle has no speed of its own in v1, docs/VIDEO-MESSAGES.md section 5).
    "circle-speed": 1.0,
}
CHAINED = ("voice", "circle")
HOWS = ("end", "pause", "stop", "error", "call", "audio", "output", "left", "background", "record", "deleted",
        "filtered")
KINDS = ("voice", "circle", "video", "audio", "photo", "file", "text", "service")
BYTES = ("here", "coming", "tap", "stopped")
WORDS = {"voice": "Next voice message", "circle": "Next video message"}


# ---- the reference ----

def goes_on(how, seek_left_ms, stayed_open):
    """The next one is looked for only when the one that played reached the end of its file by playing, the last seek
    by hand (if any) left at least hand-seek-tail-ms to play, and the conversation stayed open all the while."""
    if how != "end":
        return False
    if seek_left_ms is not None and seek_left_ms < CONSTANTS["hand-seek-tail-ms"]:
        return False
    return bool(stayed_open)


def next_step(log, ended):
    """What follows the message that ended: the first voice note or circle below it in the log, passing over every
    other kind, a message of a hidden member and one deleted since. Its bytes here: play it; coming by themselves:
    wait for them; waiting for a tap or stopped: the chain ends there. Nothing below: the chain ends."""
    ids = [row["id"] for row in log]
    if ended not in ids:
        return {"step": "end", "msg": None}
    for row in log[ids.index(ended) + 1:]:
        if row.get("hidden") or row.get("deleted") or row["kind"] not in CHAINED:
            continue
        if row["bytes"] == "here":
            return {"step": "play", "msg": row["id"]}
        if row["bytes"] == "coming":
            return {"step": "wait", "msg": row["id"]}
        return {"step": "end", "msg": row["id"]}
    return {"step": "end", "msg": None}


def after_wait(whole_at_ms, stopped_at_ms, event):
    """The wait for a next one whose bytes come by themselves: it plays when they are whole within wait-ms, unless the
    download stopped or something that ends the chain came first (at the same moment, the end wins). Times from the end
    of the one before."""
    cuts = [one for one in (stopped_at_ms, event["atMs"] if event else None) if one is not None]
    if (whole_at_ms is not None and whole_at_ms <= CONSTANTS["wait-ms"]
            and all(whole_at_ms < cut for cut in cuts)):
        return {"step": "play", "atMs": whole_at_ms}
    return {"step": "end", "atMs": min([CONSTANTS["wait-ms"]] + cuts)}


def is_seen(top, bottom, view_top, view_bottom):
    """At least half of the row, or of the visible part when the row is taller, inside the visible part
    (docs/DESIGN-chatlist-badges.md section 1)."""
    if bottom <= top or view_bottom <= view_top:
        return False
    inside = min(bottom, view_bottom) - max(top, view_top)
    return inside * 2 >= min(bottom - top, view_bottom - view_top)


def is_whole_in_view(top, bottom, view_top, view_bottom):
    """The row stands whole in the visible part, or covers it when it is taller."""
    if bottom - top >= view_bottom - view_top:
        return top <= view_top and bottom >= view_bottom
    return top >= view_top and bottom <= view_bottom


def follow(view, ended, nxt, kind, by_hand, reduce_motion):
    """The log at the moment the next one starts. It follows only when the one that ended was seen when it ended and
    the person is not scrolling it: then it moves the least that puts the next one whole in the visible part (its top
    at the top when it is taller); animated unless the system asks for reduced motion.
    A voice note plays wherever it stands; a circle plays only when at least half of it is on the screen, else the
    chain ends at it."""
    height = view["bottom"] - view["top"]
    top = view["top"]
    near = is_seen(ended["top"], ended["bottom"], view["top"], view["bottom"]) and not by_hand
    move = False
    if near and not is_whole_in_view(nxt["top"], nxt["bottom"], view["top"], view["bottom"]):
        if nxt["bottom"] - nxt["top"] >= height or nxt["top"] < view["top"]:
            wanted = nxt["top"]
        else:
            wanted = nxt["bottom"] - height
        if wanted != top:
            move = True
            top = wanted
    plays = kind == "voice" or is_seen(nxt["top"], nxt["bottom"], top, top + height)
    return {"move": move, "top": top if move else None, "animate": move and not reduce_motion, "plays": plays}


def speeds(kinds, first_speed, changes):
    """The speed each message of a chain starts at: a voice note at the speed the voice note before it ended at (the
    first at the speed it was started at, a change by the person on the way kept), a circle at circle-speed, after
    which the next voice note takes the speed of the voice notes again."""
    out = []
    speed = first_speed
    changed = {index: value for index, value in changes}
    for index, kind in enumerate(kinds):
        if kind == "circle":
            out.append(CONSTANTS["circle-speed"])
            continue
        out.append(speed)
        if index in changed:
            speed = changed[index]
    return out


# ---- the cases ----

def row(message_id, kind, bytes_="here", ours=False, **extra):
    one = {"id": message_id, "kind": kind, "ours": ours, "bytes": bytes_}
    one.update(extra)
    return one


def end_cases():
    def case(letter, says, how, seek_left_ms=None, stayed_open=True):
        return {"letter": letter, "says": says, "how": how, "seekLeftMs": seek_left_ms, "stayedOpen": stayed_open}
    yield case("e1", "It played to the end of its file by itself: the next one is looked for.", "end")
    yield case("e2", "Paused by the person (the button, a key, a headset button): nothing follows.", "pause")
    yield case("e3", "Stopped: another one played by a tap, or the person stopped it: nothing follows.", "stop")
    yield case("e4", "A seek by hand to the end of the file: the end is the hand's, nothing follows.", "end", 0)
    yield case("e5", "A seek by hand that left 300 ms: the end is still the hand's.", "end", 300)
    yield case("e6", "A seek by hand that left exactly 400 ms, played to the end: its own end.", "end", 400)
    yield case("e7", "A seek by hand that left 4 s, played to the end: its own end.", "end", 4000)
    yield case("e8", "The player failed: nothing follows.", "error")
    yield case("e9", "A call started, ours or theirs, or rang: nothing follows.", "call")
    yield case("e10", "Another sound took the audio (an interruption of the system, a loss of audio focus): nothing "
                      "follows.", "audio")
    yield case("e11", "The conversation was left (another chat, the list, the app closed): nothing follows.", "left")
    yield case("e12", "The app went to the background or the screen locked, and the system stopped the sound: "
                      "nothing follows.", "background")
    yield case("e13", "A recording of a voice note or a circle started: nothing follows.", "record")
    yield case("e14", "The message that played was deleted: nothing follows.", "deleted")
    yield case("e15", "A search or Select took the log while it played: nothing follows.", "filtered")
    yield case("e16", "It played to its end, but the conversation was left on the way (a voice note plays on "
                      "behind it): nothing follows.", "end", None, False)
    yield case("e17", "The headphones or the output device went: nothing follows, nothing goes on aloud.", "output")


def next_cases():
    def case(letter, says, log, ended):
        return {"letter": letter, "says": says, "log": log, "ended": ended}
    yield case("n1", "The next voice note below plays.",
               [row("m1", "voice"), row("m2", "voice")], "m1")
    yield case("n2", "A circle follows a voice note.",
               [row("m1", "voice"), row("m2", "circle")], "m1")
    yield case("n3", "A voice note follows a circle.",
               [row("m1", "circle"), row("m2", "voice", ours=True)], "m1")
    yield case("n4", "Ours and theirs alike.",
               [row("m1", "voice"), row("m2", "voice", ours=True), row("m3", "voice")], "m2")
    yield case("n5", "Texts, photos, videos, files, service lines between are passed over.",
               [row("m1", "voice"), row("m2", "text"), row("m3", "photo"), row("m4", "video"), row("m5", "file"),
                row("m6", "service"), row("m7", "voice")], "m1")
    yield case("n6", "An audio file (MED-06) is passed over: it is a document with its own player, not a spoken "
                     "message.",
               [row("m1", "voice"), row("m2", "audio"), row("m3", "voice")], "m1")
    yield case("n7", "A video that is not a circle is passed over.",
               [row("m1", "circle"), row("m2", "video"), row("m3", "circle")], "m1")
    yield case("n8", "A message of a member hidden in the group (GRP-09) is passed over: it is not in the log.",
               [row("m1", "voice"), row("m2", "voice", hidden=True), row("m3", "voice")], "m1")
    yield case("n9", "A message deleted since is passed over.",
               [row("m1", "voice"), row("m2", "voice", deleted=True), row("m3", "circle")], "m1")
    yield case("n10", "Nothing below: the chain ends.",
               [row("m1", "voice"), row("m2", "voice"), row("m3", "text")], "m2")
    yield case("n11", "Only what is below counts: a voice note above is never played.",
               [row("m1", "voice"), row("m2", "voice"), row("m3", "photo")], "m2")
    yield case("n12", "The next one's bytes are coming by themselves: the chain waits for them.",
               [row("m1", "voice"), row("m2", "voice", "coming")], "m1")
    yield case("n13", "The next one waits for a tap (Download, Accept or Show): the chain ends at it and fetches "
                      "nothing.",
               [row("m1", "voice"), row("m2", "circle", "tap"), row("m3", "voice")], "m1")
    yield case("n14", "The next one's download stopped or failed: the chain ends at it.",
               [row("m1", "voice"), row("m2", "voice", "stopped"), row("m3", "voice")], "m1")
    yield case("n15", "Ours whose sending failed has its bytes here: it plays.",
               [row("m1", "voice"), row("m2", "voice", ours=True), row("m3", "voice")], "m1")
    yield case("n16", "A hidden member's voice note waiting for a tap is passed over, not an end.",
               [row("m1", "voice"), row("m2", "voice", "tap", hidden=True), row("m3", "circle")], "m1")
    yield case("n17", "The message that ended is gone from the log: the chain ends.",
               [row("m2", "voice"), row("m3", "voice")], "m1")


def wait_cases():
    def case(letter, says, whole_at_ms=None, stopped_at_ms=None, event=None):
        return {"letter": letter, "says": says, "wholeAtMs": whole_at_ms, "stoppedAtMs": stopped_at_ms,
                "event": event}
    yield case("w1", "Whole after 1.2 s: it plays then.", 1200)
    yield case("w2", "Whole at the last moment of the wait: it plays.", 30000)
    yield case("w3", "Whole after 31 s: the wait ended at 30 s, nothing plays.", 31000)
    yield case("w4", "Never whole: the chain ends at 30 s.")
    yield case("w5", "The download stopped after 5 s: the chain ends then.", None, 5000)
    yield case("w6", "The person left the conversation after 2 s: the chain ends then, even if the bytes come.",
               4000, None, {"how": "left", "atMs": 2000})
    yield case("w7", "A recording started after 3 s: the chain ends then.", 9000, None, {"how": "record", "atMs": 3000})
    yield case("w8", "The bytes are whole at the moment a call rings: the end wins, nothing plays.", 6000, None,
               {"how": "call", "atMs": 6000})


def follow_cases():
    def case(letter, says, view, ended, nxt, kind="voice", by_hand=False, reduce_motion=False):
        return {"letter": letter, "says": says, "view": view, "ended": ended, "next": nxt, "kind": kind,
                "byHand": by_hand, "reduceMotion": reduce_motion}
    view = {"top": 1000, "bottom": 1600}
    yield case("f1", "The next one stands whole in view: the log stays, it plays.",
               view, {"top": 1100, "bottom": 1160}, {"top": 1300, "bottom": 1360})
    yield case("f2", "The one that ended was seen, the next one is cut at the bottom: the log moves the least that "
                     "shows it whole.",
               view, {"top": 1500, "bottom": 1560}, {"top": 1580, "bottom": 1640})
    yield case("f3", "The same with reduced motion: the log is placed, not animated.",
               view, {"top": 1500, "bottom": 1560}, {"top": 1580, "bottom": 1640}, "voice", False, True)
    yield case("f4", "The one that ended was not seen (the person reads elsewhere): the log stays and the voice note "
                     "plays where it stands.",
               view, {"top": 2400, "bottom": 2460}, {"top": 2500, "bottom": 2560})
    yield case("f5", "The person scrolls the log at that moment: it stays; a voice note plays.",
               view, {"top": 1500, "bottom": 1560}, {"top": 1700, "bottom": 1760}, "voice", True)
    yield case("f6", "A circle below while the person reads elsewhere: the log stays and the chain ends at the "
                     "circle.",
               view, {"top": 2400, "bottom": 2460}, {"top": 2500, "bottom": 2700}, "circle")
    yield case("f7", "A circle cut at the bottom, the one that ended seen: the log moves and the circle plays.",
               view, {"top": 1400, "bottom": 1460}, {"top": 1500, "bottom": 1700}, "circle")
    yield case("f8", "A next one whose bottom is the bottom of the visible part stands whole: the log stays.",
               view, {"top": 1480, "bottom": 1540}, {"top": 1544, "bottom": 1600})
    yield case("f9", "A next one taller than the visible part: its top goes to the top.",
               {"top": 1000, "bottom": 1300}, {"top": 1200, "bottom": 1260}, {"top": 1280, "bottom": 1680}, "circle")
    yield case("f10", "A circle more than half in view while the person scrolls: the log stays and it plays.",
               view, {"top": 1400, "bottom": 1460}, {"top": 1470, "bottom": 1670}, "circle", True)
    yield case("f11", "A circle less than half in view while the person scrolls: the log stays and the chain ends at "
                      "it.",
               view, {"top": 1400, "bottom": 1460}, {"top": 1520, "bottom": 1720}, "circle", True)


def speed_cases():
    def case(letter, says, kinds, first, changes=()):
        return {"letter": letter, "says": says, "kinds": kinds, "first": first,
                "changes": [list(one) for one in changes]}
    yield case("s1", "The speed of the first voice note carries on.", ["voice", "voice", "voice"], 1.5)
    yield case("s2", "A change on the way is kept for the ones after.", ["voice", "voice", "voice"], 1.0, [(1, 2.0)])
    yield case("s3", "A circle plays at 1x, and the voice note after it at the voice notes' speed.",
               ["voice", "circle", "voice"], 2.0)
    yield case("s4", "A chain that starts with a circle: the voice note after it at the speed the voice notes have.",
               ["circle", "voice"], 1.25)


def glue(letter, says, android=(), desktop=(), ios=()):
    return {"letter": letter, "says": says,
            "tests": {"android": list(android), "desktop": list(desktop), "ios": list(ios)}}


def glues():
    yield glue("cases", "Every case of the ends, the next one, the wait, the log that follows and the speed, through "
                        "the client's own code.",
               android=["every_end_case", "every_next_case", "every_wait_case", "every_follow_case",
                        "every_speed_case"],
               desktop=["everyEndCase", "everyNextCase", "everyWaitCase", "everyFollowCase", "everySpeedCase"],
               ios=["testEveryEndCase", "testEveryNextCase", "testEveryWaitCase", "testEveryFollowCase",
                    "testEverySpeedCase"])


# ---- the checks ----

def all_cases():
    ends = []
    for case in end_cases():
        case["expect"] = {"goesOn": goes_on(case["how"], case["seekLeftMs"], case["stayedOpen"])}
        ends.append(case)
    nexts = []
    for case in next_cases():
        case["expect"] = next_step(case["log"], case["ended"])
        nexts.append(case)
    waits = []
    for case in wait_cases():
        case["expect"] = after_wait(case["wholeAtMs"], case["stoppedAtMs"], case["event"])
        waits.append(case)
    follows = []
    for case in follow_cases():
        case["expect"] = follow(case["view"], case["ended"], case["next"], case["kind"], case["byHand"],
                                case["reduceMotion"])
        follows.append(case)
    speed = []
    for case in speed_cases():
        case["expect"] = {"speeds": speeds(case["kinds"], case["first"], case["changes"])}
        speed.append(case)
    return ends, nexts, waits, follows, speed


# What each case must come to, by hand: the reference is checked against these.
BY_HAND = {
    "e1": {"goesOn": True},
    "e2": {"goesOn": False},
    "e3": {"goesOn": False},
    "e4": {"goesOn": False},
    "e5": {"goesOn": False},
    "e6": {"goesOn": True},
    "e7": {"goesOn": True},
    "e8": {"goesOn": False},
    "e9": {"goesOn": False},
    "e10": {"goesOn": False},
    "e11": {"goesOn": False},
    "e12": {"goesOn": False},
    "e13": {"goesOn": False},
    "e14": {"goesOn": False},
    "e15": {"goesOn": False},
    "e16": {"goesOn": False},
    "e17": {"goesOn": False},
    "n1": {"step": "play", "msg": "m2"},
    "n2": {"step": "play", "msg": "m2"},
    "n3": {"step": "play", "msg": "m2"},
    "n4": {"step": "play", "msg": "m3"},
    "n5": {"step": "play", "msg": "m7"},
    "n6": {"step": "play", "msg": "m3"},
    "n7": {"step": "play", "msg": "m3"},
    "n8": {"step": "play", "msg": "m3"},
    "n9": {"step": "play", "msg": "m3"},
    "n10": {"step": "end", "msg": None},
    "n11": {"step": "end", "msg": None},
    "n12": {"step": "wait", "msg": "m2"},
    "n13": {"step": "end", "msg": "m2"},
    "n14": {"step": "end", "msg": "m2"},
    "n15": {"step": "play", "msg": "m2"},
    "n16": {"step": "play", "msg": "m3"},
    "n17": {"step": "end", "msg": None},
    "w1": {"step": "play", "atMs": 1200},
    "w2": {"step": "play", "atMs": 30000},
    "w3": {"step": "end", "atMs": 30000},
    "w4": {"step": "end", "atMs": 30000},
    "w5": {"step": "end", "atMs": 5000},
    "w6": {"step": "end", "atMs": 2000},
    "w7": {"step": "end", "atMs": 3000},
    "w8": {"step": "end", "atMs": 6000},
    "f1": {"move": False, "top": None, "animate": False, "plays": True},
    "f2": {"move": True, "top": 1040, "animate": True, "plays": True},
    "f3": {"move": True, "top": 1040, "animate": False, "plays": True},
    "f4": {"move": False, "top": None, "animate": False, "plays": True},
    "f5": {"move": False, "top": None, "animate": False, "plays": True},
    "f6": {"move": False, "top": None, "animate": False, "plays": False},
    "f7": {"move": True, "top": 1100, "animate": True, "plays": True},
    "f8": {"move": False, "top": None, "animate": False, "plays": True},
    "f9": {"move": True, "top": 1280, "animate": True, "plays": True},
    "f10": {"move": False, "top": None, "animate": False, "plays": True},
    "f11": {"move": False, "top": None, "animate": False, "plays": False},
    "s1": {"speeds": [1.5, 1.5, 1.5]},
    "s2": {"speeds": [1.0, 1.0, 2.0]},
    "s3": {"speeds": [2.0, 1.0, 2.0]},
    "s4": {"speeds": [1.0, 1.25]},
}


def wrong_facts(case):
    """A case that names a value the reference does not know is a typo, not a case."""
    if "how" in case and case["how"] not in HOWS:
        yield "%s: how %r" % (case["letter"], case["how"])
    for one in case.get("log", []):
        if one["kind"] not in KINDS:
            yield "%s: kind %r" % (case["letter"], one["kind"])
        if one["bytes"] not in BYTES:
            yield "%s: bytes %r" % (case["letter"], one["bytes"])
    if case.get("event") is not None and case["event"]["how"] not in HOWS:
        yield "%s: event %r" % (case["letter"], case["event"]["how"])
    if "kind" in case and case["kind"] not in CHAINED:
        yield "%s: kind %r" % (case["letter"], case["kind"])
    for kind in case.get("kinds", []):
        if kind not in CHAINED:
            yield "%s: kind %r" % (case["letter"], kind)
    if "view" in case:
        rows = (case["view"], case["ended"], case["next"])
        if any(one["bottom"] <= one["top"] for one in rows) or case["ended"]["bottom"] > case["next"]["top"]:
            yield "%s: rows that cannot stand so (empty, or the next one not below the one that ended)" % case["letter"]


def wrong_cases(groups):
    letters = set()
    for case in [one for group in groups for one in group]:
        if case["letter"] in letters:
            yield "%s: twice" % case["letter"]
        letters.add(case["letter"])
        yield from wrong_facts(case)
        want = BY_HAND.get(case["letter"])
        if want is None:
            yield "%s: no expectation by hand" % case["letter"]
        elif case["expect"] != want:
            yield "%s: %s\n  the reference says %s, by hand %s" % (case["letter"], case["says"],
                                                                  json.dumps(case["expect"]), json.dumps(want))
    for letter in sorted(set(BY_HAND) - letters):
        yield "%s: expected by hand, but no such case" % letter


def clients_not_here():
    """The clients whose test files are not all in the tree yet: their port of the rule has not landed."""
    return [client for client, names in TEST_FILES.items() if not all((ROOT / name).is_file() for name in names)]


def missing_tests(all_glue):
    waiting = clients_not_here()
    for client, names in TEST_FILES.items():
        if client in waiting:
            continue
        body = "".join((ROOT / name).read_text(encoding="utf-8") for name in names)
        for one in all_glue:
            for test in one["tests"][client]:
                if "%s(" % test not in body:
                    yield "%s: no test %s in %s" % (one["letter"], test, ", ".join(names))


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("play_next_vectors.json"))]
    groups = all_cases()
    all_glue = list(glues())
    wrong = list(wrong_cases(groups)) + list(missing_tests(all_glue))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    for client in clients_not_here():
        print("%s: its test files are not all here yet, so its tests are not checked" % client, file=sys.stderr)
    ends, nexts, waits, follows, speed = groups
    body = json.dumps({"rule": "docs/PLAY-NEXT.md", "constants": CONSTANTS, "words": WORDS,
                       "ends": ends, "next": nexts, "wait": waits, "follow": follows, "speed": speed,
                       "glue": all_glue, "testFiles": TEST_FILES}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            try:
                with open(path, encoding="utf-8") as handle:
                    if handle.read() == body:
                        continue
            except FileNotFoundError:
                pass
            print("%s is not what build_play_next_vectors.py writes" % path, file=sys.stderr)
            return 1
        with open(path, "w", encoding="utf-8") as handle:
            handle.write(body)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
