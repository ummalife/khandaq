#!/usr/bin/env python3
"""The shared test vectors of the filters of the chat list and of its Online filter (docs/DESIGN-chatlist-online-filter.md,
owner's decision of 16.12.2026): the order of the filters, the row the Online filter shows and the section it stands
in, and what the list says when the Online filter shows nobody; as a reference implementation, the cases, and
filter_vectors.json, which the tests of the clients read.

    python3 -I build_filter_vectors.py [--check] [FILE]     FILE: filter_vectors.json next to this script

"order" cases: "tap" (the filter shown after a tap on a pill, with the one shown before it), "swipe" (the filter a
sideways swipe of one step leads to, null at either end; a step of 1 goes the way the pills read, a client mirrors
the finger in a right-to-left layout) and "kept" (the filter a kept name comes back as). "online" cases: one row and
our own node, whether the Online filter shows the row and in which section. "empty" cases: the rows of the list, our
own node and a search, and the empty state the Online filter shows then (null: none, the list has rows).

What a case comes to is written by hand and must be what the reference says.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent

# Section 1: the pills from the start edge to the end edge, by their stable names; the sideways swipe walks them in the
# same order. ALL is the resting state.
PILLS = ["all", "online", "transit", "requests", "favorites"]
RESTING = "all"

# Section 2: the kinds of a row of the list. "person": a conversation with a contact; "contact": a contact without a
# conversation, whose row starts one; "group": a group, a conference; "community": Khandaq Community; "saved": Saved
# Messages; "request": the card of a request that came to us.
ROW_KINDS = ["person", "contact", "group", "community", "saved", "request"]
PEOPLE = {"person", "contact"}

# Section 2: how the person behind a row is reached, as the clients already tell it (Android AirModel.Reach.Kind, iOS
# AirReach, the desktop Air::Reach): "direct" (UDP), "relay" (TCP), "connecting" (active within the last day while our
# node only just came online: not linked yet), "away", "pending" (our request not answered yet), and for the other
# kinds "group" (with the number of its members online) and "local" (Saved Messages).
REACHES = ["direct", "relay", "connecting", "away", "pending", "group", "local"]
LIVE = {"direct", "relay"}

# Section 2: our own node (Android AirModel.NetworkState, iOS AirNetworkState, the desktop Air::NetworkState).
OWN_NODE = ["direct", "relay", "connecting", "restricted", "offline"]
NODE_ONLINE = {"direct", "relay"}

# Section 4: the empty states of the Online filter.
EMPTY_STATES = ["noOnline", "presenceUnknown", "noMatch"]


def tap(shown, tapped):
    """Section 1: a tap on the pill that shows already goes back to All; any other tap shows its filter."""
    if tapped == shown:
        return RESTING
    return tapped


def swipe(shown, step):
    """Section 1: one step along the pills, none past either end."""
    index = PILLS.index(shown) + step
    if index < 0 or index >= len(PILLS):
        return None
    return PILLS[index]


def from_name(name):
    """Section 1: a filter is kept by its name; a name no client knows (a later version's, a damaged one) is All."""
    return name if name in PILLS else RESTING


def shows_online(row, own_node):
    """Section 2: a person whose link is up while our own node is online; nothing else, ever."""
    return row["kind"] in PEOPLE and own_node in NODE_ONLINE and row["reach"] in LIVE


def section_online(row, own_node):
    """Section 2: the section a row the Online filter shows stands in: its pin first, else Online now."""
    if not shows_online(row, own_node):
        return None
    return "pinned" if row.get("pinned", False) else "live"


def empty_online(rows, own_node, searching, message_hits):
    """Section 4: the empty state of the Online filter. A search that finds nothing says so, as with every filter;
    else nobody online while our node is online, and presence not known while it is not."""
    shown = [row for row in rows if shows_online(row, own_node) and (not searching or row.get("nameMatches", True))]
    if searching:
        return "noMatch" if not shown and message_hits == 0 else None
    if shown:
        return None
    return "noOnline" if own_node in NODE_ONLINE else "presenceUnknown"


# ---------------------------------------------------------------------------------------------------------------
# The cases.


def order_cases():
    return [
        {"name": "the pills, from the start edge", "pills": list(PILLS)},
        {"name": "a tap on Online from All shows Online", "tap": {"shown": "all", "tapped": "online"}, "shows": "online"},
        {"name": "a tap on Online while it shows goes back to All", "tap": {"shown": "online", "tapped": "online"},
         "shows": "all"},
        {"name": "a tap on All while it shows stays on All", "tap": {"shown": "all", "tapped": "all"}, "shows": "all"},
        {"name": "a tap on Requests from Online shows Requests", "tap": {"shown": "online", "tapped": "requests"},
         "shows": "requests"},
        {"name": "one step on from All is Online", "swipe": {"shown": "all", "step": 1}, "shows": "online"},
        {"name": "one step on from Online is In transit", "swipe": {"shown": "online", "step": 1}, "shows": "transit"},
        {"name": "one step on from In transit is Requests", "swipe": {"shown": "transit", "step": 1},
         "shows": "requests"},
        {"name": "one step on from Requests is Favorites", "swipe": {"shown": "requests", "step": 1},
         "shows": "favorites"},
        {"name": "nothing past Favorites", "swipe": {"shown": "favorites", "step": 1}, "shows": None},
        {"name": "one step back from Online is All", "swipe": {"shown": "online", "step": -1}, "shows": "all"},
        {"name": "one step back from Requests is In transit", "swipe": {"shown": "requests", "step": -1},
         "shows": "transit"},
        {"name": "nothing before All", "swipe": {"shown": "all", "step": -1}, "shows": None},
        {"name": "the kept name online comes back as Online", "kept": "online", "shows": "online"},
        {"name": "the kept name transit comes back as In transit", "kept": "transit", "shows": "transit"},
        {"name": "a name no client knows comes back as All", "kept": "nearby", "shows": "all"},
        {"name": "an empty name comes back as All", "kept": "", "shows": "all"},
    ]


def online_case(name, kind, reach, own_node, section, **more):
    row = dict({"kind": kind, "reach": reach}, **more)
    return {"name": name, "row": row, "ownNode": own_node, "shows": section is not None, "section": section}


def online_cases():
    return [
        online_case("a person reached straight while we are online", "person", "direct", "direct", "live"),
        online_case("a person through a relay is online too", "person", "relay", "direct", "live"),
        online_case("a person online while our node goes through a relay", "person", "direct", "relay", "live"),
        online_case("a contact without a conversation, online", "contact", "direct", "direct", "live"),
        online_case("a contact without a conversation through a relay", "contact", "relay", "relay", "live"),
        online_case("a pinned person online stands in Pinned", "person", "direct", "direct", "pinned", pinned=True),
        online_case("a favourite person online, as any other", "person", "relay", "direct", "live", favorite=True),
        online_case("a person online with messages that wait for them", "person", "direct", "direct", "live",
                    transit=2),
        online_case("a person away", "person", "away", "direct", None),
        online_case("a pinned person away", "person", "away", "direct", None, pinned=True),
        online_case("a person still being linked after our node came up", "person", "connecting", "direct", None),
        online_case("a contact who has not answered our request", "contact", "pending", "direct", None),
        online_case("a person whose request we sent has no link", "person", "pending", "relay", None),
        online_case("a person online by the last word while our node connects", "person", "direct", "connecting",
                    None),
        online_case("a person through a relay while our network is restricted", "person", "relay", "restricted",
                    None),
        online_case("a person online by the last word while we have no network", "person", "direct", "offline", None),
        online_case("a contact online by the last word while we have no network", "contact", "relay", "offline",
                    None),
        online_case("a group with members online", "group", "group", "direct", None, groupOnline=5),
        online_case("a pinned group with members online", "group", "group", "direct", None, groupOnline=1,
                    pinned=True),
        online_case("a group with nobody online", "group", "group", "direct", None, groupOnline=0),
        online_case("Khandaq Community with members online", "community", "group", "direct", None, groupOnline=37,
                    pinned=True),
        online_case("Saved Messages", "saved", "local", "direct", None),
        online_case("a pinned Saved Messages", "saved", "local", "direct", None, pinned=True),
        online_case("the card of a request that came to us", "request", "pending", "direct", None),
    ]


def empty_case(name, rows, own_node, state, searching=False, message_hits=0):
    return {"name": name, "rows": rows, "ownNode": own_node, "searching": searching, "messageHits": message_hits,
            "state": state}


def row(kind, reach, **more):
    return dict({"kind": kind, "reach": reach}, **more)


def empty_cases():
    away = row("person", "away")
    live = row("person", "direct")
    group = row("group", "group", groupOnline=4)
    saved = row("saved", "local")
    return [
        empty_case("one person online: no empty state", [away, live, group, saved], "direct", None),
        empty_case("only a contact without a conversation is online: no empty state",
                   [away, row("contact", "relay")], "relay", None),
        empty_case("nobody online while our node is online", [away, group, saved], "direct", "noOnline"),
        empty_case("no rows at all while our node is online", [], "relay", "noOnline"),
        empty_case("only a group has members online: nobody", [group, saved], "direct", "noOnline"),
        empty_case("our node connects: presence not known", [away, live, group], "connecting", "presenceUnknown"),
        empty_case("our network is restricted: presence not known", [live], "restricted", "presenceUnknown"),
        empty_case("no network: presence not known, never nobody", [live, saved], "offline", "presenceUnknown"),
        empty_case("no rows at all and no network", [], "offline", "presenceUnknown"),
        empty_case("a search that finds a person online: no empty state", [live], "direct", None, searching=True),
        empty_case("a search whose name is of nobody online, no message found",
                   [row("person", "direct", nameMatches=False), away], "direct", "noMatch", searching=True),
        empty_case("a search that finds only messages: no empty state",
                   [row("person", "direct", nameMatches=False)], "direct", None, searching=True, message_hits=2),
        empty_case("a search without a network finds nothing: Nothing found, as with every filter", [live],
                   "offline", "noMatch", searching=True),
    ]


def wrong_cases(cases):
    """Every case written by hand against the reference."""
    for case in cases["order"]:
        if "pills" in case:
            got = PILLS
            want = case["pills"]
        elif "tap" in case:
            got = tap(case["tap"]["shown"], case["tap"]["tapped"])
            want = case["shows"]
        elif "swipe" in case:
            got = swipe(case["swipe"]["shown"], case["swipe"]["step"])
            want = case["shows"]
        else:
            got = from_name(case["kept"])
            want = case["shows"]
        if got != want:
            yield "order %r: the reference says %r, the case %r" % (case["name"], got, want)
    for case in cases["online"]:
        if case["row"]["kind"] not in ROW_KINDS or case["row"]["reach"] not in REACHES:
            yield "online %r: an unknown kind or reach" % case["name"]
        if case["ownNode"] not in OWN_NODE:
            yield "online %r: an unknown state of our node" % case["name"]
        got = section_online(case["row"], case["ownNode"])
        if got != case["section"] or (got is not None) != case["shows"]:
            yield "online %r: the reference says %r, the case %r" % (case["name"], got, case["section"])
    for case in cases["empty"]:
        got = empty_online(case["rows"], case["ownNode"], case["searching"], case["messageHits"])
        if got != case["state"] or (got is not None and got not in EMPTY_STATES):
            yield "empty %r: the reference says %r, the case %r" % (case["name"], got, case["state"])
    names = [case["name"] for section in cases.values() for case in section]
    for name in sorted(set(name for name in names if names.count(name) > 1)):
        yield "the name %r is taken twice" % name


def build():
    return {
        "contract": "docs/DESIGN-chatlist-online-filter.md",
        "version": 1,
        "pills": PILLS,
        "resting": RESTING,
        "rowKinds": ROW_KINDS,
        "reaches": REACHES,
        "ownNode": OWN_NODE,
        "emptyStates": EMPTY_STATES,
        "cases": {"order": order_cases(), "online": online_cases(), "empty": empty_cases()},
    }


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "filter_vectors.json"
    vectors = build()
    wrong = list(wrong_cases(vectors["cases"]))
    if wrong:
        sys.exit("\n".join(wrong))
    count = sum(len(section) for section in vectors["cases"].values())
    text = json.dumps(vectors, ensure_ascii=False, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            sys.exit("%s: not as made; run build_filter_vectors.py" % path)
        print("%s: as made, %d cases" % (path, count))
        return
    path.write_text(text, encoding="utf-8", newline="\n")
    print("%s: %d cases" % (path, count))


if __name__ == "__main__":
    main(sys.argv)
