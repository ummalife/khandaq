#!/usr/bin/env python3
"""The shared cases of when a call stays on screen over other programs (docs/CALL-ON-TOP.md section 2, CALL-04): the
rule of each client as a reference, the cases of the contract with what each client makes of them, and
call_on_top_vectors.json, which the tests of the clients read.

    python3 -I build_call_on_top_vectors.py [--check] [FILE]     FILE: call_on_top_vectors.json next to this script

"cases": the 14 cases of the contract, then the cases only a phone has. Each has the scene of the desktop and its small
window ("desktop", null where the case is a phone's only), and the scene of iOS and its picture in picture ("ios", null
where a phone has no such scene, with the reason in "iosNot"). A case with "steps" is a scene that changes: each step is
checked in turn.

The desktop's scene: "call" (none, theirs: theirs rings for us, ours: ours rings on their side, on, waiting: we wait for
them to come online, CALL-02), "windowShown" (Khandaq's window shown and not minimised), "active" (a window of Khandaq
in front), "locked" (the lock is up), "enabled" (Settings > Calls > Keep the call on top), "canStayOnTop" (the system
keeps a window over others).

The scene of iOS: "call" as the desktop's, "video" (their video comes or our camera is on; for ours that rings, it
started with video), "appInFront" (Khandaq on the screen), "locked", "enabled", "systemCan" (the device has picture in
picture). iOS keeps a video call in the system's picture in picture; an audio call in the background is the system's
call bar (CallKit), not a window of ours.

Standard library only.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CALLS = ("none", "theirs", "ours", "on", "waiting")

# The test files of each client that read call_on_top_vectors.json. The desktop's test still has the table of the
# contract in its own code (PARITY CALL-04: next).
TEST_FILES = {
    "ios": ["khandaq-ios/AntidoteTests/AirCallOnTopTests.swift"],
}


# ---- the rules, as the contract says them (section 2) ----

def desktop_shows(scene):
    """The small window of the desktop (Air::CallOnTop::shows)."""
    call_on = scene["call"] in ("on", "ours")
    in_front = scene["active"] and scene["windowShown"]
    return call_on and not in_front and not scene["locked"] and scene["enabled"] and scene["canStayOnTop"]


def ios_picture_in_picture(scene):
    """The picture in picture of iOS (AirCallOnTop.pictureInPicture)."""
    call_on = scene["call"] in ("on", "ours")
    return (call_on and scene["video"] and not scene["appInFront"] and not scene["locked"] and scene["enabled"]
            and scene["systemCan"])


# ---- the cases ----

def desktop(call, shown, active, locked=False, enabled=True, can=True):
    assert call in CALLS
    return {"call": call, "windowShown": shown, "active": active, "locked": locked, "enabled": enabled,
            "canStayOnTop": can}


def ios(call, video, front, locked=False, enabled=True, can=True):
    assert call in CALLS
    return {"call": call, "video": video, "appInFront": front, "locked": locked, "enabled": enabled, "systemCan": can}


def case(number, says, desktop_scene=None, ios_scene=None, ios_not=None, steps=None):
    one = {"case": number, "says": says}
    if steps is not None:
        one["steps"] = steps
    else:
        one["desktop"] = desktop_scene
        one["ios"] = ios_scene
    if ios_not is not None:
        one["iosNot"] = ios_not
    return one


def cases():
    yield case(1, "No call, Khandaq minimised", desktop("none", False, False), ios("none", False, False))
    yield case(2, "An audio call that is on, Khandaq in front", desktop("on", True, True), ios("on", False, True))
    yield case(3, "An audio call that is on, Khandaq minimised (iOS: in the background, where the system's call bar "
                  "carries an audio call)", desktop("on", False, False), ios("on", False, False))
    yield case(4, "A video call that is on, Khandaq's window shown, another program in front",
               desktop("on", True, False), ios("on", True, False))
    yield case(5, "An audio call that is on, Khandaq hidden in the tray or the menu bar (iOS: in the background)",
               desktop("on", False, False), ios("on", False, False))
    yield case(6, "An audio call that is on, Khandaq minimised, another window of Khandaq in front",
               desktop("on", False, True), None,
               ios_not="a phone shows one window of Khandaq: none stands in front of a minimised one")
    yield case(7, "Ours rings, Khandaq's window shown, another program in front (iOS: ours rings with video; "
                  "\"Calling\" in the picture)", desktop("ours", True, False), ios("ours", True, False))
    yield case(8, "Theirs rings for us, Khandaq minimised", desktop("theirs", False, False), ios("theirs", True, False))
    yield case(9, "We wait for them to come online (CALL-02), Khandaq minimised", desktop("waiting", False, False),
               ios("waiting", True, False))
    yield case(10, "A call that is on, Khandaq minimised, the lock up (iOS: a video call)",
               desktop("on", False, False, locked=True), ios("on", True, False, locked=True))
    yield case(11, "A call that is on, Khandaq minimised, Keep the call on top off (iOS: a video call)",
               desktop("on", False, False, enabled=False), ios("on", True, False, enabled=False))
    yield case(12, "A call that is on, Khandaq minimised, the system cannot (Wayland; iOS: no picture in picture on "
                   "the device)", desktop("on", False, False, can=False), ios("on", True, False, can=False))
    yield case(13, "A call that is on, Khandaq minimised, then the call ends (iOS: a video call)", steps=[
        {"desktop": desktop("on", False, False), "ios": ios("on", True, False)},
        {"desktop": desktop("none", False, False), "ios": ios("none", True, False)},
    ])
    yield case(14, "A video call that is on, Khandaq's window shown with a picture opened in front of it, Khandaq "
                   "active", desktop("on", True, True), ios("on", True, True))
    yield case("ios-1", "Ours rings without video, Khandaq in the background: the system's call bar, once ours go "
                        "through CallKit (PARITY CALL-04: next)", None, ios("ours", False, False))
    yield case("ios-2", "A video call that is on, Khandaq in the background: picture in picture", None,
               ios("on", True, False))


# What each case must come to, by hand: the contract's table (section 2) for the desktop, section 7 for iOS. Steps
# come to one value each, in order.
BY_HAND = {
    1: {"desktop": False, "ios": False},
    2: {"desktop": False, "ios": False},
    3: {"desktop": True, "ios": False},
    4: {"desktop": True, "ios": True},
    5: {"desktop": True, "ios": False},
    6: {"desktop": True, "ios": None},
    7: {"desktop": True, "ios": True},
    8: {"desktop": False, "ios": False},
    9: {"desktop": False, "ios": False},
    10: {"desktop": False, "ios": False},
    11: {"desktop": False, "ios": False},
    12: {"desktop": False, "ios": False},
    13: {"desktop": [True, False], "ios": [True, False]},
    14: {"desktop": False, "ios": False},
    "ios-1": {"desktop": None, "ios": False},
    "ios-2": {"desktop": None, "ios": True},
}


def expect(scene, rule):
    return None if scene is None else rule(scene)


def with_expectations(one):
    if "steps" in one:
        for step in one["steps"]:
            step["desktopShows"] = expect(step["desktop"], desktop_shows)
            step["iosPictureInPicture"] = expect(step["ios"], ios_picture_in_picture)
    else:
        one["desktopShows"] = expect(one["desktop"], desktop_shows)
        one["iosPictureInPicture"] = expect(one["ios"], ios_picture_in_picture)
    return one


def wrong_cases(all_cases):
    numbers = [one["case"] for one in all_cases]
    if numbers[:14] != list(range(1, 15)):
        yield "the 14 cases of the contract come first, in their order"
    for one in all_cases:
        want = BY_HAND.get(one["case"])
        if want is None:
            yield "%s: no expectation by hand" % one["case"]
            continue
        if "steps" in one:
            got = {"desktop": [s["desktopShows"] for s in one["steps"]],
                   "ios": [s["iosPictureInPicture"] for s in one["steps"]]}
        else:
            got = {"desktop": one["desktopShows"], "ios": one["iosPictureInPicture"]}
        if got != want:
            yield "%s: %s\n  the reference says %s, by hand %s" % (one["case"], one["says"], json.dumps(got),
                                                                  json.dumps(want))
        if one.get("ios") is None and "steps" not in one and "iosNot" not in one:
            yield "%s: no scene of iOS and no reason" % one["case"]


def clauses_decided(all_cases):
    """Each clause of the iOS rule decides some case alone: the cases fail a client that drops it."""
    scenes = []
    for one in all_cases:
        for step in one.get("steps", [one]):
            if step.get("ios") is not None:
                scenes.append(step["ios"])
    turned = {
        "call": lambda s: dict(s, call="on"),
        "video": lambda s: dict(s, video=True),
        "appInFront": lambda s: dict(s, appInFront=False),
        "locked": lambda s: dict(s, locked=False),
        "enabled": lambda s: dict(s, enabled=True),
        "systemCan": lambda s: dict(s, systemCan=True),
    }
    for clause, turn in turned.items():
        if not any(ios_picture_in_picture(turn(s)) != ios_picture_in_picture(s) and not ios_picture_in_picture(s)
                   for s in scenes):
            yield "no case of iOS turns on its clause %s alone" % clause


def missing_tests():
    for client, names in TEST_FILES.items():
        paths = [ROOT / name for name in names]
        if not all(path.is_file() for path in paths):
            print("%s: its test files are not all here yet, so its tests are not checked" % client, file=sys.stderr)
            continue
        body = "".join(path.read_text(encoding="utf-8") for path in paths)
        if "call_on_top_vectors.json" not in body:
            yield "%s: no test of %s reads call_on_top_vectors.json" % (client, ", ".join(names))


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("call_on_top_vectors.json"))]
    all_cases = [with_expectations(one) for one in cases()]
    wrong = list(wrong_cases(all_cases)) + list(clauses_decided(all_cases)) + list(missing_tests())
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    body = json.dumps({"rule": "docs/CALL-ON-TOP.md, section 2", "cases": all_cases, "testFiles": TEST_FILES},
                      ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != body:
                    print("%s is not what build_call_on_top_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(body)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
