#!/usr/bin/env python3
"""The shared test vectors of where a chat opens again (inbox #123): the reading place a chat keeps when it is left,
where it opens next time, and the count of the button down to the latest messages, as docs/DESIGN-resume-position.md
defines them, as a reference implementation, the cases, and resume_vectors.json, which the tests of the clients read.

    python3 -I build_resume_vectors.py [--check] [FILE]     FILE: resume_vectors.json next to this script

"place" cases are the log as it stands when the chat is left: its rows in the order of the log, each a "message" (with
its "id"), a "day" plate, a "service" line or the "unread" plate, with its "top" and "bottom" in the log's own units,
growing downwards, and the visible part of the log ("top", "bottom"). What is kept: "end" when the newest message is
seen, else the "anchor" (the first message row from the top of the visible part that is seen) and its "offset" (how far
the anchor's top stands below the top of the visible part, negative when its top is cut). A row is seen when at least
half of it, or of the log when the row is taller than the log, stands inside the visible part (DESIGN-chatlist-badges.md
section 1).

"open" cases are a chat opened from its row: what the row says (how many "unread", the first unread mention
"mentionTarget", the first message with a new reaction "reactionTarget"), the place kept ("kept": null for none, "end",
or an anchor with its "time" and "offset"), the messages the chat holds now (their "id" and "time" in the log's order),
and whether its history was "cleared" since. Where it opens: the unread line, the mention, the reaction (as
DESIGN-chatlist-badges.md section 4 has them), the kept place, or the end; an anchor that went gives its place to the
newest message whose time is not later than its own, at the same offset, or to the end. "forget" says the kept place
goes.

"count" cases are the button down: the messages of the log (ours or not, seen before or not, where they stand) and the
visible part; whether the button shows, how many messages of others below the visible part are not seen yet, and how
the badge writes that count ("" for none, "99+" past 99), before a client puts it in the digits of the app's language.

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
                "ResumePlaceVectorsTest.java"],
    "desktop": ["khandaq-desktop/test/model/airresume_test.cpp"],
    "ios": ["khandaq-ios/AntidoteTests/ResumePlaceVectorsTests.swift"],
}
COUNT_CAP = 99


# ---- the reference ----

def is_seen(row_top, row_bottom, view_top, view_bottom):
    """At least half of the row, or of the log when the row is taller than the log, inside the visible part."""
    if row_bottom <= row_top or view_bottom <= view_top:
        return False
    inside = min(row_bottom, view_bottom) - max(row_top, view_top)
    return inside * 2 >= min(row_bottom - row_top, view_bottom - view_top)


def place(rows, view):
    """The reading place of the log as it stands: "end" while its newest message is seen (an empty log too), else the
    first message row from the top that is seen, with how far its top stands below the top of the visible part."""
    messages = [row for row in rows if row["kind"] == "message"]
    if not messages:
        return {"at": "end"}
    newest = messages[-1]
    if is_seen(newest["top"], newest["bottom"], view["top"], view["bottom"]):
        return {"at": "end"}
    for row in messages:
        if is_seen(row["top"], row["bottom"], view["top"], view["bottom"]):
            return {"at": "anchor", "anchor": row["id"], "offset": row["top"] - view["top"]}
    # Nothing seen (the log between two rows): the first message below the top of the visible part.
    below = [row for row in messages if row["top"] >= view["top"]]
    target = below[0] if below else newest
    return {"at": "anchor", "anchor": target["id"], "offset": target["top"] - view["top"]}


def open_at(row, kept, messages, cleared):
    """Where a chat opened from its row stands (DESIGN-resume-position.md section 4, section 5)."""
    if cleared:
        return {"at": "end", "forget": True}
    if row.get("unread", 0) > 0:
        return {"at": "unread", "forget": False}
    if row.get("mentionTarget"):
        return {"at": "mention", "msg": row["mentionTarget"], "forget": False}
    if row.get("reactionTarget"):
        return {"at": "reaction", "msg": row["reactionTarget"], "forget": False}
    if kept is None or kept.get("at") == "end" or not messages:
        return {"at": "end", "forget": False}
    ids = [m["id"] for m in messages]
    if kept["anchor"] in ids:
        return {"at": "place", "msg": kept["anchor"], "offset": kept["offset"], "forget": False}
    older = [m for m in messages if m["time"] <= kept["time"]]
    if not older:
        return {"at": "end", "forget": False}
    newest = max(range(len(older)), key=lambda i: (older[i]["time"], i))
    return {"at": "place", "msg": older[newest]["id"], "offset": kept["offset"], "forget": False}


def count_text(count):
    if count <= 0:
        return ""
    return "%d+" % COUNT_CAP if count > COUNT_CAP else str(count)


def button(messages, view, hidden):
    """The button down: shown while the newest message is not seen and the log shows the chat (no Select, no search
    that filters it, no files alone); its count is the messages of others below the visible part not seen yet."""
    rows = [dict(m, kind="message") for m in messages]
    at_end = place(rows, view)["at"] == "end"
    below = [m for m in messages
             if not m["ours"] and not m["seen"] and m["top"] >= view["top"]
             and not is_seen(m["top"], m["bottom"], view["top"], view["bottom"])]
    shown = not at_end and not hidden
    count = len(below) if shown else 0
    return {"shown": shown, "count": count, "text": count_text(count)}


# ---- the cases ----

def message(message_id, top, height=60):
    return {"kind": "message", "id": message_id, "top": top, "bottom": top + height}


def plate(kind, top, height=28):
    return {"kind": kind, "top": top, "bottom": top + height}


def a_log(count, first_top=0, height=60, gap=4):
    return [message("m%d" % (i + 1), first_top + i * (height + gap), height) for i in range(count)]


def place_cases():
    log = a_log(50)
    yield {"letter": "p1", "says": "The newest message is seen: the place is the end.",
           "rows": log, "view": {"top": log[-1]["bottom"] - 600, "bottom": log[-1]["bottom"]}}
    long_log = a_log(80)
    yield {"letter": "p2", "says": "The first message row at least half visible is the anchor, its offset negative "
                                   "when its top is cut.",
           "rows": long_log, "view": {"top": 39 * 64 + 20, "bottom": 39 * 64 + 20 + 600}}
    yield {"letter": "p2b", "says": "A message row cut by more than half at the top is no anchor: the next one is, "
                                    "at a positive offset.",
           "rows": long_log, "view": {"top": 40 * 64 + 40, "bottom": 40 * 64 + 40 + 600}}
    with_plates = a_log(20)[:10] + [plate("day", 10 * 64)] + [message("m%d" % (i + 11), 10 * 64 + 32 + i * 64)
                                                             for i in range(30)]
    yield {"letter": "p3", "says": "A day plate at the top is no anchor: the first message under it is.",
           "rows": with_plates, "view": {"top": 10 * 64, "bottom": 10 * 64 + 600}}
    tall = a_log(5) + [message("m6", 5 * 64, 2000)] + [message("m%d" % (i + 7), 5 * 64 + 2004 + i * 64)
                                                       for i in range(10)]
    yield {"letter": "p4", "says": "A row taller than the log is the anchor while it covers the top, with its offset.",
           "rows": tall, "view": {"top": 5 * 64 + 700, "bottom": 5 * 64 + 700 + 600}}
    yield {"letter": "p5", "says": "An empty log: the place is the end.",
           "rows": [], "view": {"top": 0, "bottom": 600}}
    with_unread = a_log(30) + [plate("unread", 30 * 64)] + [message("m%d" % (i + 31), 30 * 64 + 32 + i * 64)
                                                            for i in range(10)]
    yield {"letter": "p6", "says": "The unread plate and a service line are no anchor.",
           "rows": with_unread[:30] + [plate("service", 30 * 64 - 10)] + with_unread[30:],
           "view": {"top": 30 * 64, "bottom": 30 * 64 + 400}}


def open_cases():
    messages = [{"id": "m%d" % i, "time": 1000 * i} for i in range(1, 51)]
    kept_m40 = {"at": "anchor", "anchor": "m40", "time": 40000, "offset": -12}
    yield {"letter": "o1", "says": "Nothing unread and nothing kept: the end.",
           "row": {}, "kept": None, "messages": messages, "cleared": False}
    yield {"letter": "o5", "says": "Nothing unread, kept m40 at -12: m40 at -12.",
           "row": {}, "kept": kept_m40, "messages": messages, "cleared": False}
    yield {"letter": "o6", "says": "Nothing unread, kept at the end: the end.",
           "row": {}, "kept": {"at": "end"}, "messages": messages, "cleared": False}
    yield {"letter": "o7", "says": "Three unread, kept m40: the unread line.",
           "row": {"unread": 3}, "kept": kept_m40, "messages": messages, "cleared": False}
    yield {"letter": "o8", "says": "An unread mention, kept m40: the mention (task 19 B).",
           "row": {"mentionTarget": "m33"}, "kept": kept_m40, "messages": messages, "cleared": False}
    yield {"letter": "o8b", "says": "A new reaction, kept m40: the message of the reaction (task 19 B).",
           "row": {"reactionTarget": "m21"}, "kept": kept_m40, "messages": messages, "cleared": False}
    yield {"letter": "o9", "says": "Kept m40, m40 deleted: the newest message not later than it, m39, at the same "
                                   "offset.",
           "row": {}, "kept": kept_m40, "messages": [m for m in messages if m["id"] != "m40"], "cleared": False}
    yield {"letter": "o10", "says": "Kept m40, m40 deleted and nothing older: the end.",
           "row": {}, "kept": kept_m40, "messages": [m for m in messages if m["time"] > 40000], "cleared": False}
    yield {"letter": "o11", "says": "Kept m40, the history cleared: the end, and the kept place goes.",
           "row": {}, "kept": kept_m40, "messages": [], "cleared": True}
    yield {"letter": "o12", "says": "Kept m40, a chat with no messages any more: the end.",
           "row": {}, "kept": kept_m40, "messages": [], "cleared": False}


def count_cases():
    def log(n, seen_upto, ours=()):
        return [{"id": "m%d" % (i + 1), "ours": (i + 1) in ours, "seen": (i + 1) <= seen_upto,
                 "top": i * 64, "bottom": i * 64 + 60} for i in range(n)]
    yield {"letter": "c1", "says": "At the end: no button.",
           "messages": log(30, 30), "view": {"top": 30 * 64 - 600, "bottom": 30 * 64}, "hidden": False}
    yield {"letter": "c2", "says": "Above the end with everything seen: the button without a count.",
           "messages": log(30, 30), "view": {"top": 0, "bottom": 600}, "hidden": False}
    yield {"letter": "c3", "says": "Three messages of others below, not seen yet: a count of 3.",
           "messages": log(30, 27), "view": {"top": 0, "bottom": 600}, "hidden": False}
    yield {"letter": "c4", "says": "Ours are not counted.",
           "messages": log(30, 25, ours=(26, 28)), "view": {"top": 0, "bottom": 600}, "hidden": False}
    yield {"letter": "c5", "says": "Select, a search that filters the log or the files alone: no button.",
           "messages": log(30, 27), "view": {"top": 0, "bottom": 600}, "hidden": True}
    yield {"letter": "c6", "says": "Past 99: 99+.",
           "messages": log(150, 0), "view": {"top": 0, "bottom": 600}, "hidden": False}


def glue(letter, says, android=(), desktop=(), ios=()):
    return {"letter": letter, "says": says,
            "tests": {"android": list(android), "desktop": list(desktop), "ios": list(ios)}}


def glues():
    yield glue("cases", "Every case of the place, of where a chat opens and of the button down, through the client's "
                        "own code.",
               android=["every_place_case", "every_open_case", "every_count_case"],
               desktop=["everyPlaceCase", "everyOpenCase", "everyCountCase"],
               ios=["testEveryPlaceCase", "testEveryOpenCase", "testEveryCountCase"])


# ---- the checks ----

def expected_place(case):
    return place(case["rows"], case["view"])


def all_cases():
    places = []
    for case in place_cases():
        case["expect"] = expected_place(case)
        places.append(case)
    opens = []
    for case in open_cases():
        case["expect"] = open_at(case["row"], case["kept"], case["messages"], case["cleared"])
        opens.append(case)
    counts = []
    for case in count_cases():
        case["expect"] = button(case["messages"], case["view"], case["hidden"])
        counts.append(case)
    return places, opens, counts


# What each case must come to, by hand: the reference is checked against these.
BY_HAND = {
    "p1": {"at": "end"},
    "p2": {"at": "anchor", "anchor": "m40", "offset": -20},
    "p2b": {"at": "anchor", "anchor": "m42", "offset": 24},
    "p3": {"at": "anchor", "anchor": "m11", "offset": 32},
    "p4": {"at": "anchor", "anchor": "m6", "offset": -700},
    "p5": {"at": "end"},
    "p6": {"at": "anchor", "anchor": "m31", "offset": 32},
    "o1": {"at": "end", "forget": False},
    "o5": {"at": "place", "msg": "m40", "offset": -12, "forget": False},
    "o6": {"at": "end", "forget": False},
    "o7": {"at": "unread", "forget": False},
    "o8": {"at": "mention", "msg": "m33", "forget": False},
    "o8b": {"at": "reaction", "msg": "m21", "forget": False},
    "o9": {"at": "place", "msg": "m39", "offset": -12, "forget": False},
    "o10": {"at": "end", "forget": False},
    "o11": {"at": "end", "forget": True},
    "o12": {"at": "end", "forget": False},
    "c1": {"shown": False, "count": 0, "text": ""},
    "c2": {"shown": True, "count": 0, "text": ""},
    "c3": {"shown": True, "count": 3, "text": "3"},
    "c4": {"shown": True, "count": 3, "text": "3"},
    "c5": {"shown": False, "count": 0, "text": ""},
    "c6": {"shown": True, "count": 141, "text": "99+"},
}


def wrong_cases(places, opens, counts):
    for case in places + opens + counts:
        want = BY_HAND.get(case["letter"])
        if want is None:
            yield "%s: no expectation by hand" % case["letter"]
        elif case["expect"] != want:
            yield "%s: %s\n  the reference says %s, by hand %s" % (case["letter"], case["says"],
                                                                  json.dumps(case["expect"]), json.dumps(want))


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
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("resume_vectors.json"))]
    places, opens, counts = all_cases()
    all_glue = list(glues())
    wrong = list(wrong_cases(places, opens, counts)) + list(missing_tests(all_glue))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    for client in clients_not_here():
        print("%s: its test files are not all here yet, so its tests are not checked" % client, file=sys.stderr)
    body = json.dumps({"rule": "docs/DESIGN-resume-position.md, sections 2 to 6", "countCap": COUNT_CAP,
                       "place": places, "open": opens, "count": counts, "glue": all_glue,
                       "testFiles": TEST_FILES}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != body:
                    print("%s is not what build_resume_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(body)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
