#!/usr/bin/env python3
"""The cases version 2 of docs/GROUP-SETTINGS.md adds: an invitation to a group with a password (section 4, rule 9,
GRP-10), what a member and the founder see of the password and the member limit (section 6), the member menu (section
7) and leaving a group with its history (section 8), as a reference implementation, the cases, and
group_settings_v2_vectors.json, which the tests of the clients read. The cases of version 1 stay in group_settings_vectors.json, checked by group_settings_vectors_check.py,
whose rules for a password and for a run of refusals this reference takes from there.

    python3 -I build_group_settings_v2.py [--check] [FILE]     FILE: group_settings_v2_vectors.json next to this script

"invitation" cases run the steps of one group taken by an invitation and say, after each, what the client does, with
which password, whether the person is told, what is offered, the wait before toxcore is asked again, the password held
and the line of rule 9.4. "view" cases say the rows of section 6 a member or the founder sees. "menu" cases say the
items of section 7, in order, and what the member's own page shows of their key ("page", rule 5), and "bot" cases
whether a name is one of an automated test client (section 7, rule 6).
"members" cases are cases of docs/MEMBERS.md with test clients among the members: which keys are left out as test clients
(MEMBERS.md, "Automated test clients"), and what the header, the hint, the heading, the note and the list say then, by
the reference of tools/members/build_member_vectors.py.
"leave" cases run Leave the group, Delete and a join again over one group and say, after each, the question asked, whether
the client leaves the group in toxcore then, and what stays: the row, the history, the field, and the dossier's last
action. "words" are the English words of the keys the cases use.

What a case comes to is written by hand and must be what the reference says.
"""
import importlib.util
import json
import re
import sys
from pathlib import Path

RULE = "docs/GROUP-SETTINGS.md"
ROLES = ("founder", "moderator", "member", "observer")
EVENTS = ("invited", "join", "refused", "enter", "synced", "left")
ACTIONS = ("card", "take", "takeByItself", "leave", "joinById", "refuseTooLong", "refuseEmpty")
ITEMS = ("write", "open", "add", "copyId", "mute", "unmute", "hide", "details", "show", "details", "botInfo", "makeModerator",
         "makeMember", "makeObserver", "remove")
LEAVE_EVENTS = ("leave", "delete", "joinAgain")
CHOICES = ("keep", "delete", "cancel")
# The English words of every key the cases use; each client has them in its own translation files, through the TM.
WORDS = {
    "write": "Write privately", "open": "Open the conversation", "add": "Add to contacts", "copyId": "Copy ID",
    "mute": "Mute in this group", "unmute": "Unmute in this group", "hide": "Hide their messages",
    "show": "Show their messages", "details": "Key and link", "botInfo": "What is this bot?",
    "makeModerator": "Make moderator", "makeMember": "Make member", "makeObserver": "Make observer",
    "remove": "Remove from the group", "notHere": "%1 is not in the group now",
    "botTitle": "Automated client",
    "botBody": "Not a human tester: a headless TRIfA/CI client in the public group. Names like Cameron Willis come "
               "from RandomNameGenerator in TRIfA. Its key in this group: %1",
    "joinWithPassword": "Join with a password", "passwordField": "Group password",
    "passwordPlaceholder": "If the founder set one", "enterPassword": "Enter password",
    "invalidPassword": "Invalid group password.",
    "askInviter": "If the group does not open, ask %1 to invite you again.",
    "askMember": "If the group does not open, ask a member to invite you again.",
    "passwordSet": "Set", "passwordNone": "None", "passwordRemove": "Remove the password",
    "passwordNote": "New members will need the password. Those already in the group stay in it.",
    "full": "The group is full: new members cannot join until the limit is raised.",
    "leaveTitle": "Leave %1?",
    "leaveMessageOpen": "The members see that you left. To come back you need an invitation or the group key.",
    "leaveMessageInviteOnly": "The members see that you left. To come back you need a new invitation.",
    "leaveKeep": "Leave and keep the history", "leaveDelete": "Leave and delete the history", "cancel": "Cancel",
    "leaveNote": "Its messages stop coming. You choose whether its history stays on this device.",
    "leftBar": "You left this group.",
    "deleteTitle": "Delete %1?",
    "deleteMessage": "The group, its messages and its files are deleted from this device. If you are still in the "
                     "group, you leave it.",
    "delete": "Delete",
}


def load(path, name):
    """A reference of another contract, loaded from its file: -I keeps this script's folder off sys.path."""
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


HERE = Path(__file__).resolve().parent
# Version 1 (trim, the password as typed, the waits) and docs/MEMBERS.md (the counts and the list).
V1 = load(HERE / "group_settings_vectors_check.py", "group_settings_vectors_check")
MEMBERS = load(HERE.parent / "members" / "build_member_vectors.py", "build_member_vectors")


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


def java_trim(text):
    """Android's String.trim(): every character up to U+0020 off both ends, and nothing else."""
    start, end = 0, len(text)
    while start < end and text[start] <= " ":
        start += 1
    while end > start and text[end - 1] <= " ":
        end -= 1
    return text[start:end]


def bot_name(name):
    """Section 7, rule 6: a name of an automated test client (Android's HelperGroup.is_automated_test_name): ASCII
    letters, digits and white space in the patterns, case taken into account where the rule says so."""
    n = java_trim(name)
    flags = re.IGNORECASE | re.ASCII
    return bool(re.fullmatch(r"(tt2|uh2)\s+\d+", n, flags)
                or "TrifaMaterial" in n or "envsh" in n or n.startswith("zzzzzoffline")
                or re.fullmatch(r"0seid0[-_].*", n, flags)
                or re.fullmatch(r"venom-ngc.*", n, flags))


def test_clients(case):
    """docs/MEMBERS.md, "Automated test clients": the keys of a group that are test clients. A member's name is
    toxcore's while it lists them, else the one kept; ours never makes us one, nor does a contact's."""
    you = case["self"]["key"].upper()
    contacts = {k.upper() for k in case["contacts"]}
    names = {one["key"].upper(): one["name"] for one in case["known"]}
    names.update({one["key"].upper(): one["name"] for one in case["live"]})
    return sorted(k for k, n in names.items() if k != you and k not in contacts and bot_name(n))


def members_view(case):
    """A test client is left out as a gone key is: never counted, never listed, out of toxcore's count."""
    left_out = test_clients(case)
    view = MEMBERS.reference(dict(case, gone=list(case["gone"]) + left_out))
    return {"testClients": left_out, **view}


def menu(member):
    """Section 7, rule 2: the items of a member's menu, in order."""
    if member["self"] or member["groupLeft"]:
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
        items.append("details")
    if bot_name(member["name"]) and not contact:
        items.append("botInfo")
    if listed:
        for item, role in (("makeModerator", "moderator"), ("makeMember", "member"), ("makeObserver", "observer")):
            if can_set(role, member["role"], member["selfRole"]):
                items.append(item)
        if can_remove(member["role"], member["selfRole"]):
            items.append("remove")
    return items


def page(member):
    """Section 7, rule 5: the member's own page shows their key in this group with its sentence and Copy key while
    they are not a contact, a contact being a confirmed link (DESIGN-contact-ids.md section 2,
    docs/DESIGN-group-member-proof.md section 6); a contact's page has Open the conversation and Copy ID of rule 2 in
    its place. A row with no Key and link (rule 1, or no key) has no page."""
    return {"keyBox": "details" in menu(member) and not member["contact"]}


def leave(case):
    """Section 8: Leave the group, Delete and a join again over one group, step by step."""
    privacy = case["privacy"]
    member, row, history = True, True, case["history"]
    views = []
    for step in case["steps"]:
        event = step["event"]
        ask, leaves = None, False
        if event == "leave":
            # 8.1: offered while we are a member only.
            if not member:
                raise ValueError("%s: Leave the group is not offered to a group we left" % case["name"])
            ask = {"title": "leaveTitle",
                   "message": "leaveMessageOpen" if privacy == "open" else "leaveMessageInviteOnly",
                   "actions": ["leaveKeep", "leaveDelete", "cancel"]}
            if step["choice"] != "cancel":
                leaves, member = True, False
                if step["choice"] == "delete":
                    row, history = False, 0
        elif event == "delete":
            # 8.5: the group is left first while we are a member, then everything of it goes.
            ask = {"title": "deleteTitle", "message": "deleteMessage", "actions": ["delete", "cancel"]}
            if step["choice"] == "delete":
                leaves = member
                member, row, history = False, False, 0
        elif event == "joinAgain":
            # 8.4: the same chat, its history kept; a group deleted comes back as a new one.
            member, row = True, True
        if not row:
            field, dossier = None, None
        else:
            field, dossier = ("write", "leave") if member else ("leftBar", "delete")
        views.append({"ask": ask, "leaves": leaves, "member": member, "row": row, "history": history,
                      "field": field, "dossier": dossier})
    return views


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
    base = {"self": False, "groupLeft": False, "listed": True, "key": True, "contact": False, "id": False,
            "muted": False, "hidden": False, "name": "Amina", "role": "member", "selfRole": "member"}

    def case(title, expect, key_box, **fields):
        return {"name": title, "member": dict(base, **fields), "expect": expect, "page": {"keyBox": key_box}}

    yield case("m1 a member listed, we a member", ["write", "add", "mute", "hide", "details"], True)
    yield case("m2 a contact with an ID, we the founder",
               ["write", "open", "copyId", "mute", "hide", "details", "makeModerator", "makeObserver", "remove"], False,
               contact=True, id=True, selfRole="founder")
    yield case("m3 a contact whose ID is not known: no Copy ID", ["write", "open", "mute", "hide", "details"], False,
               contact=True)
    yield case("m4 a member toxcore does not list, we the founder: what a key allows",
               ["add", "mute", "hide", "details"], True, listed=False, selfRole="founder")
    yield case("m5 a contact not listed, muted and hidden", ["open", "copyId", "unmute", "show", "details"], False,
               listed=False, contact=True, id=True, muted=True, hidden=True, selfRole="moderator")
    yield case("m6 ourselves", [], False, self=True, selfRole="founder")
    yield case("m7 a moderator, we a moderator", ["write", "add", "mute", "hide", "details"], True, role="moderator",
               selfRole="moderator")
    yield case("m8 an observer, we a moderator",
               ["write", "add", "mute", "hide", "details", "makeMember", "remove"], True, role="observer",
               selfRole="moderator")
    yield case("m9 a member, we a moderator",
               ["write", "add", "mute", "hide", "details", "makeObserver", "remove"], True, selfRole="moderator")
    yield case("m10 the founder, we a moderator", ["write", "add", "mute", "hide", "details"], True, role="founder",
               selfRole="moderator")
    yield case("m11 a moderator, we the founder",
               ["write", "add", "mute", "hide", "details", "makeMember", "makeObserver", "remove"], True,
               role="moderator", selfRole="founder")
    yield case("m12 an observer, we the founder",
               ["write", "add", "mute", "hide", "details", "makeModerator", "makeMember", "remove"], True,
               role="observer", selfRole="founder")
    yield case("m13 a row without a key, not listed: nothing", [], False, listed=False, key=False, selfRole="founder")
    yield case("m14 we an observer: no Write privately", ["add", "mute", "hide", "details"], True, selfRole="observer")
    yield case("m15 a member muted, we the founder",
               ["write", "add", "unmute", "hide", "details", "makeModerator", "makeObserver", "remove"], True,
               muted=True, selfRole="founder")
    yield case("m16 a moderator not listed, we the founder", ["add", "mute", "hide", "details"], True, listed=False,
               role="moderator", selfRole="founder")
    yield case("m17 an ID known from the exchange, not a contact: no Copy ID",
               ["write", "add", "mute", "hide", "details"], True, id=True)
    yield case("m18 an automated test client, we a moderator",
               ["write", "add", "mute", "hide", "details", "botInfo", "makeObserver", "remove"], True, name="tt2 15",
               selfRole="moderator")
    yield case("m19 a test client's name on a contact: no bot", ["write", "open", "mute", "hide", "details"], False,
               name="TrifaMaterial 2", contact=True)
    yield case("m20 a test client not listed", ["add", "mute", "hide", "details", "botInfo"], True, name="venom-ngc 3",
               listed=False, selfRole="founder")
    yield case("m21 a member of a group we left: nothing", [], False, groupLeft=True, listed=False, selfRole="founder")


def bot_cases():
    names = [("b1 tt2 and a number", "tt2 15", True), ("b2 uh2, any case, white space between", "UH2 \t 7", True),
             ("b3 spaces around are trimmed", "  tt2 3  ", True), ("b4 tt2 without a number", "tt2 x", False),
             ("b5 tt2 joined to its number", "tt215", False),
             ("b6 Arabic-Indic digits are no digits here", "tt2 \u0661\u0662", False),
             ("b7 TrifaMaterial anywhere", "my TrifaMaterial 5", True),
             ("b8 TrifaMaterial in its own case only", "trifamaterial 5", False), ("b9 envsh anywhere", "box envsh", True),
             ("b10 zzzzzoffline at the start", "zzzzzoffline_1", True),
             ("b11 zzzzzoffline in its own case only", "ZZZZZoffline", False), ("b12 0seid0 and a dash", "0seid0-abc", True),
             ("b13 0SEID0 and an underscore", "0SEID0_x", True), ("b14 0seid0 alone", "0seid0", False),
             ("b15 venom-ngc", "venom-ngc", True), ("b16 Venom-NGC and more", "Venom-NGC-test 2", True),
             ("b17 a random name of TRIfA is no match", "Cameron Willis", False), ("b18 a person", "Amina", False),
             ("b19 a no-break space is not trimmed", "\u00a0tt2 1", False)]
    for name, text, expect in names:
        yield {"name": name, "text": text, "expect": expect}


def members_cases():
    K, peer, known = MEMBERS.key, MEMBERS.peer, MEMBERS.known

    def case(title, contacts=(), self_name=None, **fields):
        c = MEMBERS.case(title, **fields)
        del c["expect"]
        if self_name is not None:
            c["self"]["name"] = self_name
        c["contacts"] = list(contacts)
        c["expect"] = members_view(c)
        return c

    people = [peer(2, "Ann"), peer(3, "Bob"), peer(4, "Cal")]
    yield case("t1 public, four online, one a test client", public=True, live=people + [peer(5, "tt2 15")])
    yield case("t2 invite-only, a test client seen two days ago is no member", live=people[:1],
               known_=[known(6, "Eve", 2), known(7, "uh2 4", 2)])
    yield case("t3 a test client who is a contact is a member", live=people[:1] + [peer(5, "tt2 15")],
               contacts=[K(5)])
    yield case("t4 our own name is a test client's, toxcore lists us too: we stay",
               live=[peer(1, "tt2 1")] + people[:1], known_=[known(1, "tt2 1", 1)], self_name="tt2 1", peer_count=2)
    yield case("t5 toxcore's count less the test clients it lists", live=people + [peer(5, "tt2 1"),
                                                                               peer(6, "venom-ngc 2")],
               peer_count=8)
    yield case("t6 listed under a person's name, kept under a test client's: a member",
               live=people[:1] + [peer(5, "Dan")], known_=[known(5, "tt2 15", 1)])
    yield case("t7 listed under a test client's name, kept under a person's: left out",
               live=people[:1] + [peer(5, "tt2 15")], known_=[known(5, "Dan", 1)])
    yield case("t8 public, only test clients online: nobody", public=True,
               live=[peer(5, "tt2 15"), peer(6, "envsh 3")])
    yield case("t9 invite-only, the only other one a test client: alone", live=[peer(5, "0seid0-x")])
    yield case("t10 a test client a contact in another letter case", live=[peer(0xAB, "TrifaMaterial 2")],
               contacts=[K(0xAB).lower()])
    yield case("t11 a test client not connected, kept and recent", connected=False, live=[peer(5, "tt2 1")],
               known_=[known(6, "Eve", 1), known(7, "zzzzzoffline_2", 1)])


def leave_cases():
    def view(member=True, row=True, history=0, ask=None, leaves=False):
        field, dossier = (None, None) if not row else (("write", "leave") if member else ("leftBar", "delete"))
        return {"ask": ask, "leaves": leaves, "member": member, "row": row, "history": history, "field": field,
                "dossier": dossier}

    def asked(privacy):
        return {"title": "leaveTitle", "message": "leaveMessageOpen" if privacy == "open" else "leaveMessageInviteOnly",
                "actions": ["leaveKeep", "leaveDelete", "cancel"]}

    deleting = {"title": "deleteTitle", "message": "deleteMessage", "actions": ["delete", "cancel"]}
    yield {"name": "l1 leave and keep the history of a public group", "privacy": "open", "history": 3,
           "steps": [step("leave", choice="keep")],
           "expect": [view(False, True, 3, asked("open"), True)]}
    yield {"name": "l2 leave and delete the history of a group by invitation only", "privacy": "inviteOnly",
           "history": 3, "steps": [step("leave", choice="delete")],
           "expect": [view(False, False, 0, asked("inviteOnly"), True)]}
    yield {"name": "l3 Cancel changes nothing", "privacy": "open", "history": 3,
           "steps": [step("leave", choice="cancel")], "expect": [view(True, True, 3, asked("open"))]}
    yield {"name": "l4 kept, then Delete: nothing more to leave", "privacy": "inviteOnly", "history": 2,
           "steps": [step("leave", choice="keep"), step("delete", choice="delete")],
           "expect": [view(False, True, 2, asked("inviteOnly"), True), view(False, False, 0, deleting)]}
    yield {"name": "l5 kept, then joined again: the same chat with its history", "privacy": "open", "history": 4,
           "steps": [step("leave", choice="keep"), step("joinAgain")],
           "expect": [view(False, True, 4, asked("open"), True), view(True, True, 4)]}
    yield {"name": "l6 Delete of a group we are in leaves it first", "privacy": "open", "history": 5,
           "steps": [step("delete", choice="delete")], "expect": [view(False, False, 0, deleting, True)]}
    yield {"name": "l7 deleted, then joined again: a new chat", "privacy": "open", "history": 5,
           "steps": [step("delete", choice="delete"), step("joinAgain")],
           "expect": [view(False, False, 0, deleting, True), view(True, True, 0)]}
    yield {"name": "l8 left with the history deleted, then joined again: a new chat", "privacy": "inviteOnly",
           "history": 1, "steps": [step("leave", choice="delete"), step("joinAgain")],
           "expect": [view(False, False, 0, asked("inviteOnly"), True), view(True, True, 0)]}
    yield {"name": "l9 Cancel of Delete changes nothing", "privacy": "open", "history": 2,
           "steps": [step("leave", choice="keep"), step("delete", choice="cancel")],
           "expect": [view(False, True, 2, asked("open"), True), view(False, True, 2, deleting)]}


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
        if case["page"] != page(member):
            yield "%s: the reference says the page %s" % (case["name"], json.dumps(page(member)))
    for case in cases["members"]:
        got = members_view(case)
        if got != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], json.dumps(got))
    for case in cases["bot"]:
        if bot_name(case["text"]) != case["expect"]:
            yield "%s: the reference says %s" % (case["name"], bot_name(case["text"]))
    for case in cases["leave"]:
        if any(s["event"] not in LEAVE_EVENTS or s.get("choice", "keep") not in CHOICES for s in case["steps"]):
            yield "%s: an unknown event or choice" % case["name"]
            continue
        try:
            views = leave(case)
        except ValueError as error:
            yield str(error)
            continue
        for index, (got, expected) in enumerate(zip(views, case["expect"])):
            if got != expected:
                yield "%s, step %d: the reference says %s" % (case["name"], index + 1, json.dumps(got))
    used = {item for case in cases["menu"] for item in case["expect"]}
    used |= {key for case in cases["leave"] for view in case["expect"] if view["ask"]
             for key in [view["ask"]["title"], view["ask"]["message"], *view["ask"]["actions"]]}
    if not used <= set(WORDS):
        yield "words missing for %s" % sorted(used - set(WORDS))
    names = [case["name"] for group in cases.values() for case in group]
    if len(set(names)) != len(names):
        yield "two cases have one name"


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("group_settings_v2_vectors.json"))]
    cases = {"invitation": list(invitation_cases()), "view": list(view_cases()), "menu": list(menu_cases()),
             "bot": list(bot_cases()), "members": list(members_cases()), "leave": list(leave_cases())}
    wrong = list(wrong_cases(cases))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": RULE, "contract_version": 2, "password_limit_bytes": V1.PASSWORD_LIMIT_BYTES,
                       "retry_seconds": list(V1.RETRY_SECONDS), "roles": list(ROLES), "events": list(EVENTS),
                       "actions": list(ACTIONS), "items": list(ITEMS), "leave_events": list(LEAVE_EVENTS),
                       "choices": list(CHOICES), "words": WORDS, "cases": cases},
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
    print("%d invitation, %d view, %d menu, %d bot, %d members, %d leave cases" % tuple(
        len(cases[k]) for k in ("invitation", "view", "menu", "bot", "members", "leave")))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
