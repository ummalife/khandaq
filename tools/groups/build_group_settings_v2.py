#!/usr/bin/env python3
"""The cases version 2 of docs/GROUP-SETTINGS.md adds: an invitation to a group with a password (section 4, rule 9,
GRP-10), what a member and the founder see of the password and the member limit (section 6), and the member menu
(section 7), as a reference implementation, the cases, and group_settings_v2_vectors.json, which the tests of the
clients read. The cases of version 1 stay in group_settings_vectors.json, checked by group_settings_vectors_check.py,
whose rules for a password and for a run of refusals this reference takes from there.

    python3 -I build_group_settings_v2.py [--check] [FILE]     FILE: group_settings_v2_vectors.json next to this script

"invitation" cases run the steps of one group taken by an invitation and say, after each, what the client does, with
which password, whether the person is told, what is offered, the wait before toxcore is asked again, the password held
and the line of rule 9.4. "view" cases say the rows of section 6 a member or the founder sees. "menu" cases say the
items of section 7, in order.

What a case comes to is written by hand and must be what the reference says.
"""
import importlib.util
import json
import sys
from pathlib import Path

RULE = "docs/GROUP-SETTINGS.md"
ROLES = ("founder", "moderator", "member", "observer")
EVENTS = ("invited", "join", "refused", "enter", "synced", "left")
ACTIONS = ("card", "take", "takeByItself", "leave", "joinById", "refuseTooLong", "refuseEmpty")
ITEMS = ("write", "open", "add", "copyId", "mute", "unmute", "hide", "show", "makeModerator", "makeMember",
         "makeObserver", "remove")


def version_one():
    """The reference of version 1 (trim, the password as typed, the waits), loaded from its file: -I keeps this
    script's folder off sys.path."""
    path = Path(__file__).with_name("group_settings_vectors_check.py")
    spec = importlib.util.spec_from_file_location("group_settings_vectors_check", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


V1 = version_one()


# ---------------------------------------------------------------------------------------------------------------
# The reference.


def typed_password(typed):
    """A password as the person typed it: (cleaned, fits). Section 2, rules 1 and 2."""
    checked = V1.password(typed)
    return checked["clean"], checked["fits"]


def invitation(case):
    """Section 4, rules 8 and 9: one group joined by an invitation, step by step."""
    held = case.get("held")       # the password kept beside the chat id (section 2, rule 6), None for none
    waits = bool(case.get("waits", False))  # a join by its ID waits for an invitation, taken by itself (8, 9.5)
    card = None                   # who sent the invitation on the card
    inviter = None                # who sent the invitation taken last
    asks = False                  # the last refusal was for the password: Enter password is offered (9.2)
    line = None                   # rule 9.4: the inviter the line asks, while the join by its ID waits
    last, times = None, 0
    views = []

    def forget():
        nonlocal last, times
        last, times = None, 0

    for step in case["steps"]:
        event = step["event"]
        view = {"do": [], "password": None, "told": False, "wait": None}
        if event == "invited":
            if waits:
                # 9.5 and rule 8: the answer the join waits for, taken by itself with the password kept, once.
                view["do"], view["password"] = ["takeByItself"], held or ""
                waits, inviter, line, asks = False, step["from"], None, False
                forget()
            else:
                view["do"], card = ["card"], step["from"]
        elif event == "join":
            # 9.1: Join (typed None), or Join with a password; an empty field is Join.
            typed = step.get("typed")
            clean, fits = typed_password(typed) if typed is not None else ("", True)
            if not fits:
                view["do"] = ["refuseTooLong"]
            else:
                password = clean or held or ""
                view["do"], view["password"] = ["take"], password
                held, inviter, waits, line, asks = password or None, card, False, None, False
                forget()
        elif event == "refused":
            reason = step["reason"]
            first = reason != last
            times = 1 if first else min(times + 1, len(V1.RETRY_SECONDS))
            last = reason
            view["told"] = first
            if reason == "invalid_password":
                # 9.2: never taken again by itself (rule 2); the password refused is dropped, the join waits no more.
                held, waits, line, asks = None, False, None, True
            else:
                view["wait"] = V1.RETRY_SECONDS[times - 1]
                asks = False
        elif event == "enter":
            # 9.3: Enter password, after a refusal for the password only.
            if not asks:
                raise ValueError("%s: Enter password is not offered" % case["name"])
            clean, fits = typed_password(step["typed"])
            if not fits:
                view["do"] = ["refuseTooLong"]
            elif not clean:
                view["do"] = ["refuseEmpty"]
            else:
                view["do"], view["password"] = ["leave", "joinById"], clean
                held, waits, line, asks = clean, True, inviter, False
                forget()
        elif event in ("synced", "left"):
            held, waits, line, asks = None, False, None, False
            forget()
        view["offer"] = "enterPassword" if asks else None
        view["held"] = held
        view["line"] = line
        views.append(view)
    return views


def settings_view(group):
    """Section 6: the rows of the password and the member limit, and the notes under them."""
    founder = bool(group["founder"])
    enabled = founder and bool(group["connected"])
    refused = bool(group.get("asksPassword", False)) and not founder
    password = {"row": "password",
                "value": "refused" if refused else ("set" if group["password"] else "none"),
                "opens": founder, "enabled": enabled, "enterPassword": refused}
    rows = [password]
    limit = group["peerLimit"]
    if founder or limit > 0:
        rows.append({"row": "limit", "value": limit if limit > 0 else None, "opens": founder, "enabled": enabled})
    notes = []
    if founder:
        notes.append("passwordNote")
    if V1.is_full(group["peers"], limit):
        notes.append("full")
    return {"rows": rows, "notes": notes}


def can_set(role, target, actor):
    """Section 7, rule 3: whether `actor` may give `role` to a member whose role is `target`."""
    if role == target or "founder" in (role, target):
        return False
    if actor == "founder":
        return True
    return actor == "moderator" and "moderator" not in (role, target)


def can_remove(target, actor):
    """Section 7, rule 3: whether `actor` may remove a member whose role is `target`."""
    if actor == "founder":
        return target != "founder"
    return actor == "moderator" and target in ("member", "observer")


def menu(member):
    """Section 7, rule 2: the items of a member's menu, in order."""
    if member["self"]:
        return []
    listed, key, contact = member["listed"], member["key"], member["contact"]
    items = []
    if listed and member["selfRole"] != "observer":
        items.append("write")
    if contact:
        items.append("open")
    elif key:
        items.append("add")
    if contact and member["id"]:
        items.append("copyId")
    if key:
        items.append("unmute" if member["muted"] else "mute")
        items.append("show" if member["hidden"] else "hide")
    if listed:
        for item, role in (("makeModerator", "moderator"), ("makeMember", "member"), ("makeObserver", "observer")):
            if can_set(role, member["role"], member["selfRole"]):
                items.append(item)
        if can_remove(member["role"], member["selfRole"]):
            items.append("remove")
    return items


# ---------------------------------------------------------------------------------------------------------------
# The cases.


def step(event, **fields):
    return {"event": event, **fields}


def after(do=(), password=None, told=False, wait=None, offer=None, held=None, line=None):
    return {"do": list(do), "password": password, "told": told, "wait": wait, "offer": offer, "held": held,
            "line": line}


def invitation_cases():
    card = after(["card"])
    yield {"name": "i1 Join, a group without a password",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None), step("synced")],
           "expect": [card, after(["take"], ""), after()]}
    yield {"name": "i2 refused for its password, Enter password, the group is public",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None),
                     step("refused", reason="invalid_password"), step("enter", typed="  secret "), step("synced")],
           "expect": [card, after(["take"], ""), after(told=True, offer="enterPassword"),
                      after(["leave", "joinById"], "secret", held="secret", line="Amina"), after()]}
    yield {"name": "i3 the same, a group by invitation only: the inviter invites again, taken by itself",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None),
                     step("refused", reason="invalid_password"), step("enter", typed="secret"),
                     step("invited", **{"from": "Amina"}), step("synced")],
           "expect": [card, after(["take"], ""), after(told=True, offer="enterPassword"),
                      after(["leave", "joinById"], "secret", held="secret", line="Amina"),
                      after(["takeByItself"], "secret", held="secret"), after()]}
    yield {"name": "i4 Join with a password, white space around it taken off",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=" secret\t"), step("synced")],
           "expect": [card, after(["take"], "secret", held="secret"), after()]}
    yield {"name": "i5 Join with a wrong password, then a wrong one again on the join by its ID: told each time",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed="wrong"),
                     step("refused", reason="invalid_password"), step("enter", typed="worse"),
                     step("refused", reason="invalid_password"), step("enter", typed="right"), step("synced")],
           "expect": [card, after(["take"], "wrong", held="wrong"), after(told=True, offer="enterPassword"),
                      after(["leave", "joinById"], "worse", held="worse", line="Amina"),
                      after(told=True, offer="enterPassword"),
                      after(["leave", "joinById"], "right", held="right", line="Amina"), after()]}
    yield {"name": "i6 Join with a password of 33 bytes: refused as typed, nothing taken",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed="x" * 33), step("join", typed="x" * 32)],
           "expect": [card, after(["refuseTooLong"]), after(["take"], "x" * 32, held="x" * 32)]}
    yield {"name": "i7 Join with a password of white space only is Join",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=" 　 ")],
           "expect": [card, after(["take"], "")]}
    yield {"name": "i8 Enter password empty or too long does nothing; then a password",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None),
                     step("refused", reason="invalid_password"), step("enter", typed="   "),
                     step("enter", typed="ب" * 17), step("enter", typed="ب" * 16)],
           "expect": [card, after(["take"], ""), after(told=True, offer="enterPassword"),
                      after(["refuseEmpty"], offer="enterPassword"), after(["refuseTooLong"], offer="enterPassword"),
                      after(["leave", "joinById"], "ب" * 16, held="ب" * 16, line="Amina")]}
    yield {"name": "i9 refused for a full group: no Enter password, asked again 20 s and 1 min after, told once",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None),
                     step("refused", reason="peer_limit"), step("refused", reason="peer_limit"), step("synced")],
           "expect": [card, after(["take"], ""), after(told=True, wait=20), after(wait=60), after()]}
    yield {"name": "i10 the join by its ID finds the group full: told for the new reason, the line stays",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None),
                     step("refused", reason="invalid_password"), step("enter", typed="secret"),
                     step("refused", reason="peer_limit"), step("refused", reason="peer_limit")],
           "expect": [card, after(["take"], ""), after(told=True, offer="enterPassword"),
                      after(["leave", "joinById"], "secret", held="secret", line="Amina"),
                      after(told=True, wait=20, held="secret", line="Amina"),
                      after(wait=60, held="secret", line="Amina")]}
    yield {"name": "i11 another contact's invitation while the join waits: taken by itself; refused again, told",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None),
                     step("refused", reason="invalid_password"), step("enter", typed="secret"),
                     step("invited", **{"from": "Bilal"}), step("refused", reason="invalid_password"),
                     step("enter", typed="secret2")],
           "expect": [card, after(["take"], ""), after(told=True, offer="enterPassword"),
                      after(["leave", "joinById"], "secret", held="secret", line="Amina"),
                      after(["takeByItself"], "secret", held="secret"), after(told=True, offer="enterPassword"),
                      after(["leave", "joinById"], "secret2", held="secret2", line="Bilal")]}
    yield {"name": "i12 left while the join waits: the next invitation is a card again",
           "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None),
                     step("refused", reason="invalid_password"), step("enter", typed="secret"), step("left"),
                     step("invited", **{"from": "Amina"})],
           "expect": [card, after(["take"], ""), after(told=True, offer="enterPassword"),
                      after(["leave", "joinById"], "secret", held="secret", line="Amina"), after(), card]}
    yield {"name": "i13 a password kept for a join by its ID: Join on a card takes it",
           "held": "abc", "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None)],
           "expect": [after(["card"], held="abc"), after(["take"], "abc", held="abc")]}
    yield {"name": "i14 an invitation the join by its ID asked for: taken by itself with its password",
           "held": "abc", "waits": True, "steps": [step("invited", **{"from": "Amina"})],
           "expect": [after(["takeByItself"], "abc", held="abc")]}
    yield {"name": "i15 Join with a password over a password kept: the one typed",
           "held": "old", "steps": [step("invited", **{"from": "Amina"}), step("join", typed="new")],
           "expect": [after(["card"], held="old"), after(["take"], "new", held="new")]}
    yield {"name": "i16 a password kept and refused: dropped, a later Join takes none",
           "held": "abc", "steps": [step("invited", **{"from": "Amina"}), step("join", typed=None),
                                    step("refused", reason="invalid_password"),
                                    step("invited", **{"from": "Amina"}), step("join", typed=None)],
           "expect": [after(["card"], held="abc"), after(["take"], "abc", held="abc"),
                      after(told=True, offer="enterPassword"), after(["card"], offer="enterPassword"),
                      after(["take"], "")]}


def view_cases():
    def password(value, founder=False, enabled=False, enter=False):
        return {"row": "password", "value": value, "opens": founder, "enabled": enabled, "enterPassword": enter}

    def limit(value, founder=False, enabled=False):
        return {"row": "limit", "value": value, "opens": founder, "enabled": enabled}

    member = {"founder": False, "connected": True, "password": "", "peerLimit": 100, "peers": 5}
    founder = dict(member, founder=True)
    yield {"name": "v1 a member: a password and a limit", "group": dict(member, password="secret"),
           "expect": {"rows": [password("set"), limit(100)], "notes": []}}
    yield {"name": "v2 a member: no password, a limit toxcore does not know: no limit row",
           "group": dict(member, peerLimit=0, peers=30),
           "expect": {"rows": [password("none")], "notes": []}}
    yield {"name": "v3 a member of a full group", "group": dict(member, peerLimit=20, peers=20),
           "expect": {"rows": [password("none"), limit(20)], "notes": ["full"]}}
    yield {"name": "v4 a member of a group lowered below its members", "group": dict(member, peerLimit=3, peers=9),
           "expect": {"rows": [password("none"), limit(3)], "notes": ["full"]}}
    yield {"name": "v5 refused for our password, never synced: Enter password",
           "group": dict(member, connected=False, password="tried", peerLimit=0, peers=1, asksPassword=True),
           "expect": {"rows": [password("refused", enter=True)], "notes": []}}
    yield {"name": "v6 the founder, connected", "group": dict(founder, password="secret", peerLimit=50, peers=3),
           "expect": {"rows": [password("set", True, True), limit(50, True, True)], "notes": ["passwordNote"]}}
    yield {"name": "v7 the founder, disconnected: the controls are off",
           "group": dict(founder, connected=False, password="secret"),
           "expect": {"rows": [password("set", True), limit(100, True)], "notes": ["passwordNote"]}}
    yield {"name": "v8 the founder, no password, a limit toxcore does not know: the row without a number",
           "group": dict(founder, peerLimit=0),
           "expect": {"rows": [password("none", True, True), limit(None, True, True)], "notes": ["passwordNote"]}}
    yield {"name": "v9 the founder of a full group", "group": dict(founder, peerLimit=5, peers=5),
           "expect": {"rows": [password("none", True, True), limit(5, True, True)],
                      "notes": ["passwordNote", "full"]}}
    yield {"name": "v10 the founder is refused by nobody",
           "group": dict(founder, password="secret", asksPassword=True),
           "expect": {"rows": [password("set", True, True), limit(100, True, True)], "notes": ["passwordNote"]}}
    yield {"name": "v11 a member, the largest limit", "group": dict(member, peerLimit=65535, peers=2),
           "expect": {"rows": [password("none"), limit(65535)], "notes": []}}


def menu_cases():
    base = {"self": False, "listed": True, "key": True, "contact": False, "id": False, "muted": False,
            "hidden": False, "role": "member", "selfRole": "member"}

    def case(name, expect, **fields):
        return {"name": name, "member": dict(base, **fields), "expect": expect}

    yield case("m1 a member listed, we a member", ["write", "add", "mute", "hide"])
    yield case("m2 a contact with an ID, we the founder",
               ["write", "open", "copyId", "mute", "hide", "makeModerator", "makeObserver", "remove"],
               contact=True, id=True, selfRole="founder")
    yield case("m3 a contact whose ID is not known: no Copy ID", ["write", "open", "mute", "hide"], contact=True)
    yield case("m4 a member toxcore does not list, we the founder: what a key allows", ["add", "mute", "hide"],
               listed=False, selfRole="founder")
    yield case("m5 a contact not listed, muted and hidden", ["open", "copyId", "unmute", "show"],
               listed=False, contact=True, id=True, muted=True, hidden=True, selfRole="moderator")
    yield case("m6 ourselves", [], self=True, selfRole="founder")
    yield case("m7 a moderator, we a moderator", ["write", "add", "mute", "hide"], role="moderator",
               selfRole="moderator")
    yield case("m8 an observer, we a moderator", ["write", "add", "mute", "hide", "makeMember", "remove"],
               role="observer", selfRole="moderator")
    yield case("m9 a member, we a moderator", ["write", "add", "mute", "hide", "makeObserver", "remove"],
               selfRole="moderator")
    yield case("m10 the founder, we a moderator", ["write", "add", "mute", "hide"], role="founder",
               selfRole="moderator")
    yield case("m11 a moderator, we the founder",
               ["write", "add", "mute", "hide", "makeMember", "makeObserver", "remove"], role="moderator",
               selfRole="founder")
    yield case("m12 an observer, we the founder",
               ["write", "add", "mute", "hide", "makeModerator", "makeMember", "remove"], role="observer",
               selfRole="founder")
    yield case("m13 a row without a key, not listed: nothing", [], listed=False, key=False, selfRole="founder")
    yield case("m14 we an observer: no Write privately", ["add", "mute", "hide"], selfRole="observer")
    yield case("m15 a member muted, we the founder",
               ["write", "add", "unmute", "hide", "makeModerator", "makeObserver", "remove"], muted=True,
               selfRole="founder")
    yield case("m16 a moderator not listed, we the founder", ["add", "mute", "hide"], listed=False,
               role="moderator", selfRole="founder")
    yield case("m17 an ID known from the exchange, not a contact: no Copy ID", ["write", "add", "mute", "hide"],
               id=True)


def wrong_cases(cases):
    for case in cases["invitation"]:
        if any(s["event"] not in EVENTS for s in case["steps"]) or len(case["steps"]) != len(case["expect"]):
            yield "%s: an unknown event, or not one expectation per step" % case["name"]
            continue
        if any(action not in ACTIONS for view in case["expect"] for action in view["do"]):
            yield "%s: an unknown action" % case["name"]
        try:
            views = invitation(case)
        except ValueError as error:
            yield str(error)
            continue
        for index, (got, expected) in enumerate(zip(views, case["expect"])):
            if got != expected:
                yield "%s, step %d: the reference says %s" % (case["name"], index + 1, json.dumps(got))
    for case in cases["view"]:
        got = settings_view(case["group"])
        if got != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
    for case in cases["menu"]:
        member = case["member"]
        if member["role"] not in ROLES or member["selfRole"] not in ROLES or not set(case["expect"]) <= set(ITEMS):
            yield "%s: an unknown role or item" % case["name"]
        got = menu(member)
        if got != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
    names = [case["name"] for group in cases.values() for case in group]
    if len(set(names)) != len(names):
        yield "two cases have one name"


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("group_settings_v2_vectors.json"))]
    cases = {"invitation": list(invitation_cases()), "view": list(view_cases()), "menu": list(menu_cases())}
    wrong = list(wrong_cases(cases))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": RULE, "contract_version": 2, "password_limit_bytes": V1.PASSWORD_LIMIT_BYTES,
                       "retry_seconds": list(V1.RETRY_SECONDS), "roles": list(ROLES), "events": list(EVENTS),
                       "actions": list(ACTIONS), "items": list(ITEMS), "cases": cases},
                      ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_group_settings_v2.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    print("%d invitation, %d view, %d menu cases" % tuple(len(cases[k]) for k in ("invitation", "view", "menu")))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
