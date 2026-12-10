#!/usr/bin/env python3
"""The shared cases of docs/DESIGN-group-mentions-hidden.md: Only when someone mentions you (GRP-08) and Hide their
messages (GRP-09), as a reference implementation, the cases, and attention_vectors.json, which the tests of the clients
read.

    python3 -I build_attention_vectors.py [--check] [FILE]     FILE: attention_vectors.json next to this script

"arrival" cases take one event that comes to a group and say what it comes to on this device. "log" cases run steps
(hide, show, a message or a reaction or a deletion that comes) over what a group holds and say, after each step, what
its log shows and what its row counts. "preview" cases say whether a push preview of a group alerts; "sender" cases
whether the sender of a wake sets "m"; "wakes" cases which of our groups the 190/03 set for a friend lists.

What a case comes to is written by hand and must be what the reference says.
"""
import json
import sys
from pathlib import Path

RULE = "docs/DESIGN-group-mentions-hidden.md"
KINDS = ("text", "file", "private", "reactionToOurs")
MUTES = ("no", "time", "forever", "member")
ALERTS = ("notification", "messageIn", "none")
PREVIEW_KINDS = ("text", "voice", "video", "photo", "file", "reaction")


# ---------------------------------------------------------------------------------------------------------------
# The reference.


def arrival(event):
    """What one event that comes to a group comes to (sections 2 and 3.3)."""
    kind = event["kind"]
    mentions = bool(event.get("mentionsUs", False)) and kind == "text"
    switch = bool(event.get("mentionsOnly", False))
    notifications = bool(event.get("notifications", True))
    muted = event.get("muted", "no")
    community = bool(event.get("community", False))
    hidden = bool(event.get("hidden", False))
    on_screen = bool(event.get("onScreen", False))
    out = {"stored": True}
    if kind == "file":
        # 3.3 rule 5: a hidden member's file waits for a tap, as every file of Khandaq Community does.
        out["byItself"] = not hidden and not community
    if hidden:
        # 3.3 rules 1 to 3: kept, not shown, counting nothing, notifying nobody.
        out.update({"shown": False, "unread": False, "mentionMark": False, "alert": "none", "badge": False})
        return out
    # docs/SOUNDS.md rule 11: a mention breaks a mute (of the group or of the member) but in Khandaq Community; a
    # message private to us or a reaction never does.
    muted_now = muted != "no" and not (mentions and not community)
    if kind == "reactionToOurs":
        out.update({"shown": True, "unread": False, "mentionMark": False})
        quiet = muted_now or on_screen
        out["alert"] = "notification" if notifications and not quiet else "none"
        out["badge"] = not quiet
        return out
    out["shown"] = True
    if on_screen:
        # 2.5: read where it lands; message_in as before, unless the chat is muted (rule 11).
        out.update({"unread": False, "mentionMark": False, "alert": "none" if muted_now else "messageIn",
                    "badge": False})
        return out
    out["unread"] = True
    out["mentionMark"] = mentions
    # 2.3 and 2.4: with the switch on only a mention, a message private to us (and a reaction to ours) gets through.
    switched_off = switch and kind in ("text", "file") and not mentions
    out["alert"] = "notification" if notifications and not muted_now and not switched_off else "none"
    # 2.8: the icon's badge counts what would notify, whether notifications are on or not.
    out["badge"] = not muted_now and not switched_off
    return out


class Group:
    """What one group holds on this device: its messages in order, the reactions on them, the hidden keys."""

    def __init__(self, case):
        self.messages = [dict(m) for m in case.get("messages", [])]
        for message in self.messages:
            message.setdefault("unread", False)
            message.setdefault("mentionsUs", False)
        self.reactions = [list(r) for r in case.get("reactions", [])]
        self.hidden = set(case.get("hidden", []))

    def step(self, step):
        what = step["do"]
        if what == "hide":
            self.hidden.add(step["key"])
            # 3.3 rule 2: their unread messages in the group are marked read, their marks go with it.
            for message in self.messages:
                if message["author"] == step["key"]:
                    message["unread"] = False
        elif what == "show":
            # 3.4: nothing marked read becomes unread again.
            self.hidden.discard(step["key"])
        elif what == "arrive":
            message = dict(step["message"])
            if message["author"] in self.hidden:
                message["unread"] = False
            else:
                message.setdefault("unread", True)
            message.setdefault("mentionsUs", False)
            self.messages.append(message)
        elif what == "react":
            self.reactions = [r for r in self.reactions if not (r[0] == step["on"] and r[1] == step["by"])]
            if step.get("emoji"):
                self.reactions.append([step["on"], step["by"], step["emoji"]])
        elif what == "delete":
            # 3.3 rule 4: a deletion of theirs applies to what is stored, hidden or not.
            self.messages = [m for m in self.messages if m["id"] != step["id"]]
            self.reactions = [r for r in self.reactions if r[0] != step["id"]]
        else:
            raise ValueError("unknown step " + what)
        return self.view()

    def view(self):
        shown = [m for m in self.messages if m["author"] not in self.hidden]
        shown_ids = [m["id"] for m in shown]
        return {
            "shown": shown_ids,
            "reactions": [r for r in self.reactions if r[1] not in self.hidden and r[0] in shown_ids],
            "unread": sum(1 for m in shown if m["unread"]),
            "mentions": [m["id"] for m in shown if m["unread"] and m["mentionsUs"]],
            "lastLine": shown_ids[-1] if shown_ids else None,
        }


def run_log(case):
    group = Group(case)
    return [group.step(step) for step in case["steps"]]


def preview_alerts(case):
    """Section 4 rule 2: whether a group push preview alerts on the receiver (a muted group never does)."""
    if case.get("muted", False):
        return False
    if case["kind"] == "reaction":
        return True
    return not case.get("mentionsOnly", False) or case.get("m") == 1


def sender_m(case):
    """Section 4 rule 1: the "m" a sender puts in the preview for the woken member, or None for none."""
    if case["kind"] != "text":
        return None
    member = case["member"].upper()
    return 1 if member in [key.upper() for key in case.get("block", [])] else None


def wake_set(case):
    """Section 3.3 rule 8: the chats the 190/03 set for a friend lists, in order."""
    listed = []
    for group in case["groups"]:
        if group.get("muted") or group.get("friendMemberMuted") or group.get("friendMemberHidden"):
            continue
        listed.append(group["chat"])
    return listed


# ---------------------------------------------------------------------------------------------------------------
# The cases.


def ev(name, expect, **event):
    return {"name": name, "event": event, "expect": expect}


def arrival_cases():
    plain = {"stored": True, "shown": True, "unread": True, "mentionMark": False, "alert": "notification",
             "badge": True}
    quiet = dict(plain, alert="none", badge=False)
    gone = {"stored": True, "shown": False, "unread": False, "mentionMark": False, "alert": "none", "badge": False}
    yield ev("a1 text, switch off", plain, kind="text")
    yield ev("a2 text, switch on, no mention: counted, quiet", quiet, kind="text", mentionsOnly=True)
    yield ev("a3 text, switch on, mentions us", dict(plain, mentionMark=True), kind="text", mentionsOnly=True,
             mentionsUs=True)
    yield ev("a4 text in Khandaq Community, switch on, mentions us", dict(plain, mentionMark=True), kind="text",
             mentionsOnly=True, mentionsUs=True, community=True)
    yield ev("a5 text in Khandaq Community, switch on, no mention", quiet, kind="text", mentionsOnly=True,
             community=True)
    yield ev("a6 private to us, switch on", plain, kind="private", mentionsOnly=True)
    yield ev("a7 reaction to ours, switch on",
             {"stored": True, "shown": True, "unread": False, "mentionMark": False, "alert": "notification",
              "badge": True}, kind="reactionToOurs", mentionsOnly=True)
    yield ev("a8 file, switch on: files never mention", dict(quiet, byItself=True), kind="file", mentionsOnly=True)
    yield ev("a9 file, switch off", dict(plain, byItself=True), kind="file")
    yield ev("a10 text, switch on, chat on the screen: message_in as before",
             {"stored": True, "shown": True, "unread": False, "mentionMark": False, "alert": "messageIn",
              "badge": False}, kind="text", mentionsOnly=True, onScreen=True)
    yield ev("a11 group muted for a time, switch on, mentions us: the mention breaks the mute",
             dict(plain, mentionMark=True), kind="text", mentionsOnly=True, mentionsUs=True, muted="time")
    yield ev("a12 group muted for good, switch off, no mention", quiet, kind="text", muted="forever")
    yield ev("a13 Khandaq Community muted, mentions us: still quiet", dict(quiet, mentionMark=True), kind="text",
             mentionsUs=True, muted="forever", community=True, mentionsOnly=True)
    yield ev("a14 member muted, switch on, mentions us", dict(plain, mentionMark=True), kind="text",
             mentionsOnly=True, mentionsUs=True, muted="member")
    yield ev("a15 notifications off, switch on, mentions us: no alert, the badge counts",
             dict(plain, mentionMark=True, alert="none"), kind="text", mentionsOnly=True, mentionsUs=True,
             notifications=False)
    yield ev("a16 hidden author, text that mentions us", gone, kind="text", mentionsUs=True, hidden=True)
    yield ev("a17 hidden author, private to us", gone, kind="private", hidden=True, mentionsOnly=True)
    yield ev("a18 hidden author, file: waits for a tap", dict(gone, byItself=False), kind="file", hidden=True)
    yield ev("a19 hidden author, reaction to ours", gone, kind="reactionToOurs", hidden=True)
    yield ev("a20 hidden author, chat on the screen: no message_in", gone, kind="text", hidden=True, onScreen=True)
    yield ev("a21 file in Khandaq Community waits for a tap", dict(plain, byItself=False), kind="file",
             community=True)
    yield ev("a22 private to us, group muted: quiet", quiet, kind="private", muted="time")
    yield ev("a23 reaction to ours, group muted", {"stored": True, "shown": True, "unread": False,
                                                    "mentionMark": False, "alert": "none", "badge": False},
             kind="reactionToOurs", muted="forever")


def log_cases():
    b, c, me = "K_B", "K_C", "K_ME"
    yield {
        "name": "l1 hide takes their messages out of the log and the row; show brings them back read",
        "messages": [{"id": "m1", "author": b}, {"id": "m2", "author": c, "unread": True},
                     {"id": "m3", "author": b, "unread": True, "mentionsUs": True},
                     {"id": "m4", "author": b, "unread": True}],
        "steps": [
            {"do": "hide", "key": b,
             "then": {"shown": ["m2"], "reactions": [], "unread": 1, "mentions": [], "lastLine": "m2"}},
            {"do": "show", "key": b,
             "then": {"shown": ["m1", "m2", "m3", "m4"], "reactions": [], "unread": 1, "mentions": [],
                      "lastLine": "m4"}},
        ],
    }
    yield {
        "name": "l2 what comes while hidden is kept read and shows after Show",
        "messages": [{"id": "m1", "author": c}],
        "hidden": [b],
        "steps": [
            {"do": "arrive", "message": {"id": "m2", "author": b, "mentionsUs": True},
             "then": {"shown": ["m1"], "reactions": [], "unread": 0, "mentions": [], "lastLine": "m1"}},
            {"do": "arrive", "message": {"id": "m3", "author": c},
             "then": {"shown": ["m1", "m3"], "reactions": [], "unread": 1, "mentions": [], "lastLine": "m3"}},
            {"do": "show", "key": b,
             "then": {"shown": ["m1", "m2", "m3"], "reactions": [], "unread": 1, "mentions": [],
                      "lastLine": "m3"}},
        ],
    }
    yield {
        "name": "l3 their reactions are kept and not shown; a deletion of theirs applies",
        "messages": [{"id": "m1", "author": me}, {"id": "m2", "author": b}, {"id": "m3", "author": c}],
        "reactions": [["m1", c, "\U0001F44D"]],
        "hidden": [b],
        "steps": [
            {"do": "react", "on": "m1", "by": b, "emoji": "❤️",
             "then": {"shown": ["m1", "m3"], "reactions": [["m1", c, "\U0001F44D"]], "unread": 0, "mentions": [],
                      "lastLine": "m3"}},
            {"do": "delete", "id": "m2",
             "then": {"shown": ["m1", "m3"], "reactions": [["m1", c, "\U0001F44D"]], "unread": 0, "mentions": [],
                      "lastLine": "m3"}},
            {"do": "show", "key": b,
             "then": {"shown": ["m1", "m3"], "reactions": [["m1", c, "\U0001F44D"], ["m1", b, "❤️"]],
                      "unread": 0, "mentions": [], "lastLine": "m3"}},
        ],
    }
    yield {
        "name": "l4 others' reactions on a hidden message come back with it; a row of only them shows nothing",
        "messages": [{"id": "m1", "author": b, "unread": True}],
        "reactions": [["m1", c, "\U0001F602"]],
        "steps": [
            {"do": "hide", "key": b,
             "then": {"shown": [], "reactions": [], "unread": 0, "mentions": [], "lastLine": None}},
            {"do": "show", "key": b,
             "then": {"shown": ["m1"], "reactions": [["m1", c, "\U0001F602"]], "unread": 0, "mentions": [],
                      "lastLine": "m1"}},
        ],
    }
    yield {
        "name": "l5 a key hidden is that member alone",
        "messages": [{"id": "m1", "author": b, "unread": True}, {"id": "m2", "author": c, "unread": True,
                                                                  "mentionsUs": True}],
        "steps": [
            {"do": "hide", "key": c,
             "then": {"shown": ["m1"], "reactions": [], "unread": 1, "mentions": [], "lastLine": "m1"}},
            {"do": "hide", "key": b,
             "then": {"shown": [], "reactions": [], "unread": 0, "mentions": [], "lastLine": None}},
            {"do": "show", "key": c,
             "then": {"shown": ["m2"], "reactions": [], "unread": 0, "mentions": [], "lastLine": "m2"}},
        ],
    }


def preview_cases():
    for kind in PREVIEW_KINDS:
        reaction = kind == "reaction"
        yield {"name": "p %s, switch off" % kind, "preview": {"kind": kind, "mentionsOnly": False}, "alerts": True}
        yield {"name": "p %s, switch on, no m" % kind, "preview": {"kind": kind, "mentionsOnly": True},
               "alerts": reaction}
    yield {"name": "p text, switch on, m 1", "preview": {"kind": "text", "mentionsOnly": True, "m": 1},
           "alerts": True}
    yield {"name": "p text, switch on, m 0 is no mention", "preview": {"kind": "text", "mentionsOnly": True, "m": 0},
           "alerts": False}
    yield {"name": "p text, muted, m 1", "preview": {"kind": "text", "mentionsOnly": True, "m": 1, "muted": True},
           "alerts": False}


def sender_cases():
    member = "A1" * 32
    other = "B2" * 32
    yield {"name": "s1 the block lists the woken member", "kind": "text", "block": [other, member],
           "member": member, "m": 1}
    yield {"name": "s2 the block lists the member in lowercase", "kind": "text", "block": [member.lower()],
           "member": member, "m": 1}
    yield {"name": "s3 another member only", "kind": "text", "block": [other], "member": member, "m": None}
    yield {"name": "s4 no block (a handle typed, no key)", "kind": "text", "block": [], "member": member, "m": None}
    yield {"name": "s5 a file never", "kind": "file", "block": [member], "member": member, "m": None}


def wake_cases():
    yield {"name": "w1 hidden and muted members leave their group out",
           "groups": [{"chat": "G1"}, {"chat": "G2", "friendMemberHidden": True},
                      {"chat": "G3", "friendMemberMuted": True}, {"chat": "G4", "muted": True}, {"chat": "G5"}],
           "listed": ["G1", "G5"]}
    yield {"name": "w2 nothing hidden", "groups": [{"chat": "G1"}, {"chat": "G2"}], "listed": ["G1", "G2"]}


def wrong_cases(cases):
    for case in cases["arrival"]:
        event = case["event"]
        if event["kind"] not in KINDS or event.get("muted", "no") not in MUTES:
            yield "%s: unknown kind or mute" % case["name"]
        got = arrival(event)
        if got != case["expect"] or got["alert"] not in ALERTS:
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
    for case in cases["log"]:
        got = run_log(case)
        for index, (step, view) in enumerate(zip(case["steps"], got)):
            if step["then"] != view:
                yield "%s, step %d: the reference says %s" % (case["name"], index + 1, json.dumps(view))
    for case in cases["preview"]:
        if case["preview"]["kind"] not in PREVIEW_KINDS or preview_alerts(case["preview"]) != case["alerts"]:
            yield "%s: the reference says %s" % (case["name"], preview_alerts(case["preview"]))
    for case in cases["sender"]:
        if sender_m(case) != case["m"]:
            yield "%s: the reference says %s" % (case["name"], sender_m(case))
    for case in cases["wakes"]:
        if wake_set(case) != case["listed"]:
            yield "%s: the reference says %s" % (case["name"], wake_set(case))


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("attention_vectors.json"))]
    cases = {"arrival": list(arrival_cases()), "log": list(log_cases()), "preview": list(preview_cases()),
             "sender": list(sender_cases()), "wakes": list(wake_cases())}
    wrong = list(wrong_cases(cases))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": RULE, "kinds": list(KINDS), "mutes": list(MUTES), "alerts": list(ALERTS),
                       "cases": cases}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_attention_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    print("%d arrival, %d log, %d preview, %d sender, %d wakes cases" % tuple(
        len(cases[k]) for k in ("arrival", "log", "preview", "sender", "wakes")))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
