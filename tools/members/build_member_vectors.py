#!/usr/bin/env python3
"""The shared test vectors of the member counts of a group (inbox #105): the rule of docs/MEMBERS.md as a reference
implementation, the cases, and member_vectors.json, which the tests of the clients read.

    python3 -I build_member_vectors.py [--check] [FILE]     FILE: member_vectors.json next to this script
"""
import json
import sys
from pathlib import Path

DAY_MS = 86_400_000
RECENT_MS = 30 * DAY_MS
NOW = 1_764_604_800_000
RANK = {"founder": 0, "moderator": 1, "member": 2, "observer": 3, "unknown": 2}


def key(number):
    return ("%02X" % number) * 32


def peer(number, name, role="member", online=True):
    return {"key": key(number), "name": name, "role": role, "online": online}


def known(number, name, days=None, role="member", at=None):
    last = at if at is not None else (0 if days is None else NOW - int(days * DAY_MS))
    return {"key": key(number), "name": name, "role": role, "lastSeen": last}


def is_recent(last, now):
    return last > 0 and now - last <= RECENT_MS


def reference(case):
    now = case["now"]
    you = case["self"]
    gone = {k.upper() for k in case["gone"]}
    own = {k.upper() for k in case["ownPrevious"]} - {you["key"].upper()}
    left_out = gone | own
    taken = {you["key"].upper()}
    rows = [dict(key=you["key"].upper(), name=you["name"], role=you["role"], online=case["connected"], last=0, you=True,
                 old=False)]
    listed_left_out = 0
    for one in case["live"]:
        k = one["key"].upper()
        if k in left_out:
            listed_left_out += 1
            continue
        if k in taken:
            continue
        taken.add(k)
        last = next((x["lastSeen"] for x in case["known"] if x["key"].upper() == k), 0)
        rows.append(dict(key=k, name=one["name"], role=one["role"], online=one["online"] and case["connected"], last=last,
                         you=False, old=False))
    live = len(rows) - 1
    recent = 0
    for one in case["known"]:
        k = one["key"].upper()
        if k in left_out or k in taken:
            continue
        taken.add(k)
        fresh = is_recent(one["lastSeen"], now)
        recent += fresh
        rows.append(dict(key=k, name=one["name"], role=one["role"], online=False, last=one["lastSeen"], you=False,
                         old=not fresh))
    peer_count = case.get("peerCount", 1 + len(case["live"])) - listed_left_out
    total = max(peer_count, 1 + live + recent, 1)
    recipients = total - 1
    # Not known yet (the group's state has not come): as public, better no number than a wrong one.
    public = case["privacy"] != "private"
    online = min(sum(1 for r in rows if r["online"] and not r["you"]), recipients) if case["connected"] else 0
    old = [r for r in rows if r["old"]]

    if public:
        kind = "offline" if not case["connected"] else "online" if online > 0 else "only_you"
        header = {"kind": kind}
        if kind == "online":
            header["online"] = online
    else:
        kind = "members_offline" if not case["connected"] else "members_online" if online > 0 else "members_only_you"
        header = {"kind": kind, "members": total}
        if kind == "members_online":
            header["online"] = online

    if not case["connected"]:
        hint = {"kind": "offline"}
    elif public:
        hint = {"kind": "nobody"} if online == 0 else {"kind": "open", "online": online}
    elif recipients == 0 and not old:
        hint = {"kind": "alone"}
    elif online == 0:
        hint = {"kind": "nobody"}
    elif online == recipients:
        if old:
            hint = {"kind": "open", "online": online}
        elif recipients == 1:
            hint = {"kind": "one_other"}
        else:
            hint = {"kind": "all", "online": online}
    else:
        hint = {"kind": "some", "online": online, "of": recipients}

    # The note over the list for whoever may write; "hint" says what the line under the field says.
    if not case["connected"] or recipients == 0 or (public and online == 0):
        note = {"kind": "hint"}
    elif public:
        note = {"kind": "online", "online": online}
    else:
        note = {"kind": "online_of", "online": online, "of": recipients}

    def order(r):
        return (RANK[r["role"]], 0 if r["online"] else 1, 0 if r["online"] else -r["last"], r["name"], r["key"])

    return {
        "header": header,
        "hint": hint,
        "heading": {"kind": "seen", "count": len(rows)} if public else {"kind": "members"},
        "note": note,
        "current": [r["key"] for r in sorted((r for r in rows if not r["old"]), key=order)],
        "old": [r["key"] for r in sorted(old, key=order)],
    }


def case(name, public=False, connected=True, live=(), known_=(), gone=(), own=(), peer_count=None, you="member",
         privacy=None):
    c = {"name": name, "privacy": privacy or ("public" if public else "private"), "connected": connected, "now": NOW,
         "self": {"key": key(1), "name": "Me", "role": you}, "live": list(live), "known": list(known_),
         "gone": list(gone), "ownPrevious": list(own)}
    if peer_count is not None:
        c["peerCount"] = peer_count
    c["expect"] = reference(c)
    return c


def lower(entry):
    return dict(entry, key=entry["key"].lower())


def cases():
    four = [peer(i, n) for i, n in ((2, "Ann"), (3, "Bob"), (4, "Cal"), (5, "Dan"))]
    away = [known(i, n, d) for i, n, d in ((6, "Eve", 1), (7, "Fay", 5), (8, "Gil", 20), (9, "Hal", 29.5))]
    yield case("invite-only, nine members, four online", live=four, known_=away)
    yield case("invite-only, nobody else online", known_=away[:3])
    yield case("invite-only, not connected", connected=False, known_=away)
    yield case("invite-only, not connected, toxcore lists some", connected=False, live=four[:2], known_=away[:1])
    yield case("invite-only, only you so far")
    yield case("invite-only, the one other is online", live=four[:1])
    yield case("invite-only, all four are online", live=four)
    yield case("invite-only, seen exactly 30 days ago counts", live=four[:1],
               known_=[known(6, "Eve", at=NOW - RECENT_MS)])
    yield case("invite-only, seen a millisecond more than 30 days ago does not", live=four[:1],
               known_=[known(6, "Eve", at=NOW - RECENT_MS - 1)])
    yield case("invite-only, seen in the future counts", live=four[:1], known_=[known(6, "Eve", at=NOW + DAY_MS)])
    yield case("invite-only, never seen online does not count", live=four[:1], known_=[known(6, "Eve")])
    yield case("invite-only, two others online and one old", live=four[:2], known_=[known(6, "Eve", 45)])
    yield case("invite-only, nobody but old members", known_=[known(6, "Eve", 45), known(7, "Fay", 31)])
    yield case("invite-only, some online, some recent, some old", live=four[:2],
               known_=[known(6, "Eve", 2), known(7, "Fay", 60), known(8, "Gil", 33)])
    yield case("invite-only, one who left and one removed, still listed", live=four, known_=away,
               gone=[key(3), key(4).lower()])
    yield case("invite-only, one who left is not kept", live=four[:1], known_=away, gone=[key(6)])
    yield case("invite-only, one who left and joined again is one member", live=four, known_=[known(3, "Bob", 3)])
    yield case("invite-only, a key I had before, listed and kept", live=four[:2] + [peer(20, "Me")],
               known_=[known(20, "Me", 1), known(21, "Me", 2)], own=[key(20), key(21)])
    # Your keys from before may name the one you have now: it is never left out of toxcore's count.
    yield case("invite-only, your keys from before name the one you have now", live=[peer(1, "Me")] + four[:2],
               own=[key(1), key(20)], peer_count=6)
    yield case("invite-only, the same key in another letter case", live=four[:2], known_=[lower(known(2, "Ann", 2))])
    yield case("invite-only, a person who installed again, both keys recent", live=four[:1], known_=[known(22, "Ann", 2)])
    yield case("invite-only, a person who installed again, the old key long gone", live=four[:1],
               known_=[known(22, "Ann", 31)])
    yield case("invite-only, toxcore counts more than it lists", live=four[:2], peer_count=6)
    yield case("invite-only, the founder not seen for 40 days", live=four[:2],
               known_=[known(10, "Zoe", 40, role="founder"), known(6, "Eve", 2)])
    yield case("invite-only, listed but not reachable", live=[peer(2, "Ann"), peer(3, "Bob", online=False)])
    # Names of one width, dates all different: no collation changes their order.
    many = [peer(i, "P%03d" % i) for i in range(30, 82)]
    seen = [known(i, "K%03d" % i, 1 + (i - 90) * 0.25) for i in range(90, 190)]
    yield case("public, 52 online", public=True, live=many, known_=seen)
    yield case("public, nobody else online", public=True, known_=seen[:3])
    yield case("public, nobody known", public=True)
    yield case("not known yet whether public", privacy="unknown", live=four, known_=away)
    yield case("not known yet whether public, nobody online", privacy="unknown", known_=away)
    yield case("public, not connected", public=True, connected=False, live=four[:1], known_=seen[:3])
    yield case("public, the one other this device knows is online", public=True, live=four[:1])
    yield case("public, old members at the end, counted in the heading", public=True, live=four[:2],
               known_=[known(6, "Eve", 2), known(7, "Fay", 60)])
    yield case("public, one who left, still listed", public=True, live=four, gone=[key(5)])
    yield case("public, nobody but old members", public=True, known_=[known(7, "Fay", 60)])
    yield case("order: role, online by name, away by last seen, then the old", you="moderator",
               live=[peer(2, "Dan"), peer(3, "Ann"), peer(4, "Mod", "moderator"), peer(5, "Obs", "observer"),
                     peer(11, "Cat", online=False)],
               known_=[known(6, "Fay", 9), known(7, "Eve", 2), known(8, "Gil", 2), known(9, "Hal"),
                       known(10, "Boss", 3, role="founder"), known(12, "Ivy", 50, role="observer"),
                       known(13, "Jon", 40), known(14, "Kim", 60, role="moderator"), known(11, "Cat", 4)])


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("member_vectors.json"))]
    text = json.dumps({"rule": "docs/MEMBERS.md", "recentMs": RECENT_MS,
                       "cases": list(cases())}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_member_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
