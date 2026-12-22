#!/usr/bin/env python3
"""The shared test vectors of the online dot and of "Who sees that I'm online" (docs/DESIGN-online-badge.md, PRS-01 and
PRS-02, inbox #127): the rules of its sections 3, 6 and 12 as a reference implementation, the cases, and
presence_vectors.json, which the tests of the clients read.

    python3 -I build_presence_vectors.py [--check] [FILE]     FILE: presence_vectors.json next to this script

"flags": the setting, and whether it asks the contacts and the members of groups not to show that we are online.

"sends": an event and every packet that goes for it, in hex; null where none goes. "contact" goes to the contact of the
event, or to every contact online when the setting changes; "member" to the member of the event alone, as a private
custom packet; "group" to each group connected now. "changed" is the mark that the setting of this profile was changed
at some time, before the event; "changedAfter" the same after it. "observer": we are an observer in that group.

"refused": one contact of a profile whose setting was changed at some time, step by step: what the client hands to
toxcore at each step ("gives", null: nothing) when toxcore takes what it is handed or refuses it ("takes"). The steps:
"online" and "offline", the contact's link comes up and goes; "again", the time for another try has come; "link", the
link moves between a relay and a direct one; a setting, the person chooses it.

"packets": bytes that come from a contact or from a member, whether they are taken, and whether the sender asks before
and after them.

"kept": where the request of a member stands, step by step: "memory", "disk" or nowhere (null). The steps: "asks" and
"shown", a packet with bit 0 set or not; "row", this device writes the row of the member as they join; "offline",
"observer", "restart" (our app starts again); "gone", they left, were removed, or the group is left.

"approximate": whether what a client shows of somebody's presence is approximate: "asks" is what their own packet said
last (never one: false), "contactAsks" what the contact behind a member said last and "contactOnline" whether the link
with that contact is up (both null: no contact is known there), "dateFromFile" whether a contact is away and was last
seen before this profile was restored or imported.

"named": whether a contact who is away is said to be online in a group where a member stands for them (inbox #81).

"offered": whether what stands on the screen before an act with somebody (a line under their name or under the field, a
button, an item of a menu) reads as for somebody online ("asOnline") or as for somebody away. "online" is their
connection, as toxcore has it.

"dot": on which tile the online dot shows. A person's row stands under the Online filter of the chat list exactly when
its tile has the dot.

"words": the approximate words for somebody online now or last seen "seenMsAgo" ago (null: no date).

"order": the members of a group as a list of them stands (docs/MEMBERS.md, "The list, in both"), some of them
approximate: the current ones and those not seen for a long time, by name.

"list": the chat list under a setting: whether its rows stand by presence (Online now and Offline) or in one section,
Chats, and what the Online filter says when it has no row to show. Since 22.12.2026 they never stand by presence
(docs/DESIGN-online-badge.md section 4): All has the same sections whatever the setting and our node.

"backupWrites", "backupReads": the setting and its mark, and the key of the section "profile" of a backup
(docs/PROFILE-BACKUP.md 4.3) they are written as; and what a restore makes of that section.

What a case comes to is written by hand and must be what the reference says. Standard library only.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent

DAY = 86_400_000
RECENTLY_MS = 3 * DAY
WEEK_MS = 7 * DAY
MONTH_MS = 30 * DAY

# Section 12.1: a friend custom lossless packet, the shape of 161 and 186 to 191.
CONTACT_HEADER = bytes([0xA3, 0x4B, 0x51, 0x01])
# Section 12.2: an NGC custom packet, the header of every Khandaq one with its version and id.
MEMBER_HEADER = bytes([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x72])
HEADERS = {"contact": CONTACT_HEADER, "member": MEMBER_HEADER}
DO_NOT_SHOW = 0x01

SETTINGS = ["everyone", "contacts", "nobody"]
TILES = ["person", "member", "group", "saved", "community", "request", "own"]
WORDS = ["recently", "week", "month", "long"]
RANK = {"founder": 0, "moderator": 1, "member": 2, "observer": 3}
BACKUP_KEY = "onlineSeenBy"

NOW = 1_766_325_845_678


# The rules.

def asks_contacts(setting):
    return setting == "nobody"


def asks_members(setting):
    return setting in ("contacts", "nobody")


def packet(to, do_not_show):
    return (HEADERS[to] + bytes([DO_NOT_SHOW if do_not_show else 0])).hex().upper()


def sends(event, setting, before, changed, observer):
    """Section 12.1 and 12.2: (contact, member, group, the mark after)."""
    contact, member = packet("contact", asks_contacts(setting)), packet("member", asks_members(setting))
    if event == "contactOnline":
        return contact if changed else None, None, None, changed
    if event == "memberJoined":
        return None, member if changed and not observer else None, None, changed
    if event == "settingChosen":
        to_contacts = asks_contacts(setting) != asks_contacts(before)
        to_members = asks_members(setting) != asks_members(before) and not observer
        return contact if to_contacts else None, None, member if to_members else None, changed or setting != before
    # "contactLink": the link of a contact moved between a relay and a direct one, the same connection. "roleGiven": we
    # were an observer in the group and are none now.
    return None, None, None, changed


class Contact:
    """Section 12.1, rule 5: what one contact is owed. A member is owed the private packet by the same rule."""

    def __init__(self, setting):
        self.setting = setting
        self.online = False
        self.owed = False

    def step(self, event, takes):
        due = event == "again"
        if event in ("online", "offline"):
            self.online = self.owed = due = event == "online"
        elif event in SETTINGS:
            due = self.online and asks_contacts(event) != asks_contacts(self.setting)
            self.owed = self.owed or due
            self.setting = event
        if not due or not self.owed:
            return None
        self.owed = not takes
        return packet("contact", asks_contacts(self.setting))


def read(who, data):
    """Section 12.3: whether the sender asks, or None when the packet is dropped."""
    header = HEADERS[who]
    if len(data) != len(header) + 1 or data[:len(header)] != header:
        return None
    return (data[-1] & DO_NOT_SHOW) != 0


class Member:
    """Section 12.5, rule 2: the request goes to disk with the row of the member, never without one."""

    def __init__(self):
        self.row = False
        self.asks = False

    def step(self, event):
        if event in ("asks", "shown"):
            self.asks = event == "asks"
        elif event == "row":
            self.row = True
        elif event == "gone":
            self.row = self.asks = False
        elif event == "restart":
            self.asks = self.asks and self.row
        if not self.asks:
            return None
        return "disk" if self.row else "memory"


def approximate(who, setting, asks, contact_asks=None, contact_online=False, date_from_file=False):
    """Section 12.6, rules 1 and 2."""
    if who == "contact":
        return asks_contacts(setting) or asks or date_from_file
    if contact_asks is not None and contact_online:
        return asks_contacts(setting) or contact_asks
    return asks_members(setting) or asks or contact_asks is True


def named(setting, contact_asks, member_asks):
    """Section 12.6, rule 4: neither the contact, who is away, nor the member who stands for them is approximate."""
    return not (approximate("contact", setting, contact_asks)
                or approximate("member", setting, member_asks, contact_asks))


def offered_as_online(online, is_approximate):
    """Section 12.6, rule 8: before an act nothing tells that somebody approximate is away."""
    return online or is_approximate


def dot(tile, online, own_node_online, is_approximate):
    """Section 3."""
    return tile in ("person", "member") and online and own_node_online and not is_approximate


def word(online, seen_ms_ago):
    """Section 12.7: the last millisecond of each belongs to it, as in docs/MEMBERS.md."""
    if online:
        return "recently"
    if seen_ms_ago is None:
        return "long"
    if seen_ms_ago <= RECENTLY_MS:
        return "recently"
    if seen_ms_ago <= WEEK_MS:
        return "week"
    return "month" if seen_ms_ago <= MONTH_MS else "long"


def ordered(members):
    """Section 12.6, rule 5, over docs/MEMBERS.md: (the current ones, the ones not seen for a long time)."""
    def place(one):
        shown_online = one["online"] and not one["approximate"]
        seen = 0
        if not shown_online and not one["approximate"] and one["seenMsAgo"] is not None:
            seen = NOW - one["seenMsAgo"]
        return RANK[one["role"]], 0 if shown_online else 1, -seen, one["name"]

    def current(one):
        return one["online"] or (one["seenMsAgo"] is not None and one["seenMsAgo"] <= MONTH_MS)

    rows = sorted(members, key=place)
    return [r["name"] for r in rows if current(r)], [r["name"] for r in rows if not current(r)]


def chat_list(setting, own_node_online, searching):
    """Sections 4 and 12.8: (whether the rows stand by presence, what the Online filter without a row says). They never
    do since 22.12.2026: presence shows by the dot and the Online filter, so no row moves as somebody comes online."""
    by_presence = False
    if searching:
        return by_presence, "noMatch"
    if asks_contacts(setting):
        return by_presence, "presenceHidden"
    return by_presence, "noOnline" if own_node_online else "presenceUnknown"


def backup_writes(setting, changed):
    """Section 12.9: a setting nobody changed is not written."""
    return {BACKUP_KEY: setting} if changed else {}


def backup_reads(profile):
    """Section 12.9: (the setting, the mark). A restore counts as a change."""
    value = profile.get(BACKUP_KEY)
    return value if isinstance(value, str) and value in SETTINGS else "everyone", True


# The cases, what they come to written by hand.

def flags_cases():
    return [
        {"name": "everyone", "setting": "everyone", "contacts": False, "members": False},
        {"name": "my contacts", "setting": "contacts", "contacts": False, "members": True},
        {"name": "nobody", "setting": "nobody", "contacts": True, "members": True},
    ]


def sends_cases():
    shown, hidden = "A34B510100", "A34B510101"
    member_shown, member_hidden = "667788113435017200", "667788113435017201"

    def one(name, event, setting, before=None, changed=True, observer=False, contact=None, member=None, group=None,
            after=True):
        return {"name": name, "event": event, "setting": setting, "before": before, "changed": changed,
                "observer": observer, "contact": contact, "member": member, "group": group, "changedAfter": after}

    return [
        one("a contact comes online, the setting never changed", "contactOnline", "everyone", changed=False,
            after=False),
        one("a contact comes online, everyone may see again", "contactOnline", "everyone", contact=shown),
        one("a contact comes online, my contacts may see", "contactOnline", "contacts", contact=shown),
        one("a contact comes online, nobody may see", "contactOnline", "nobody", contact=hidden),
        one("a contact's link moves from a relay to a direct one", "contactLink", "nobody"),
        one("a member joins, the setting never changed", "memberJoined", "everyone", changed=False, after=False),
        one("a member joins, everyone may see again", "memberJoined", "everyone", member=member_shown),
        one("a member joins, my contacts may see", "memberJoined", "contacts", member=member_hidden),
        one("a member joins, nobody may see", "memberJoined", "nobody", member=member_hidden),
        one("a member joins, we are an observer", "memberJoined", "nobody", observer=True),
        one("an observer is given a role", "roleGiven", "nobody"),
        one("everyone to my contacts, the first change", "settingChosen", "contacts", before="everyone", changed=False,
            group=member_hidden),
        one("everyone to nobody, the first change", "settingChosen", "nobody", before="everyone", changed=False,
            contact=hidden, group=member_hidden),
        one("my contacts to nobody", "settingChosen", "nobody", before="contacts", contact=hidden),
        one("nobody to my contacts", "settingChosen", "contacts", before="nobody", contact=shown),
        one("nobody to everyone", "settingChosen", "everyone", before="nobody", contact=shown, group=member_shown),
        one("my contacts to everyone", "settingChosen", "everyone", before="contacts", group=member_shown),
        one("the same choice again", "settingChosen", "nobody", before="nobody"),
        one("the same choice again, never another", "settingChosen", "everyone", before="everyone", changed=False,
            after=False),
        one("everyone to nobody in a group where we are an observer", "settingChosen", "nobody", before="everyone",
            changed=False, observer=True, contact=hidden),
    ]


def refused_cases():
    shown, hidden = "A34B510100", "A34B510101"

    def one(name, setting, *steps):
        return {"name": name, "setting": setting,
                "steps": [{"step": step, "takes": takes, "gives": gives} for step, takes, gives in steps]}

    return [
        one("taken at once", "nobody", ("online", True, hidden), ("again", True, None)),
        one("refused twice, then taken", "nobody", ("online", False, hidden), ("again", False, hidden),
            ("again", True, hidden), ("again", True, None)),
        one("refused, and the contact leaves", "nobody", ("online", False, hidden), ("offline", True, None),
            ("again", True, None), ("online", True, hidden)),
        one("refused, and the setting changes: the flags of that moment go, once", "nobody", ("online", False, hidden),
            ("everyone", True, shown), ("again", True, None)),
        one("refused, and the setting changes and is refused too", "contacts", ("online", False, shown),
            ("nobody", False, hidden), ("again", True, hidden), ("again", True, None)),
        one("refused, and a change that asks contacts nothing new: the next try is the next try", "contacts",
            ("online", False, shown), ("everyone", True, None), ("again", True, shown), ("again", True, None)),
        one("refused, and the link moves from a relay to a direct one", "nobody", ("online", False, hidden),
            ("link", True, None), ("again", True, hidden)),
        one("a change refused", "everyone", ("online", True, shown), ("nobody", False, hidden),
            ("again", True, hidden)),
        one("a change while the contact is away goes when they come", "everyone", ("online", True, shown),
            ("offline", True, None), ("nobody", True, None), ("again", True, None), ("online", True, hidden)),
    ]


def packets_cases():
    def one(name, who, data, before, after, taken=True):
        return {"name": name, "from": who, "hex": data, "before": before, "taken": taken, "after": after}

    contact, member = "A34B5101", "6677881134350172"
    cases = []
    for who, head in (("contact", contact), ("member", member)):
        cases += [
            one(who + ": may be shown", who, head + "00", True, False),
            one(who + ": asks not to be shown", who, head + "01", False, True),
            one(who + ": asks again", who, head + "01", True, True),
            one(who + ": may be shown, never asked", who, head + "00", False, False),
            one(who + ": an unknown flag alone asks nothing", who, head + "02", True, False),
            one(who + ": every unknown flag, not bit 0", who, head + "FE", True, False),
            one(who + ": an unknown flag beside bit 0", who, head + "03", False, True),
            one(who + ": every flag", who, head + "FF", False, True),
            one(who + ": no flags", who, head, True, True, taken=False),
            one(who + ": a byte too many, asking", who, head + "0100", False, False, taken=False),
            one(who + ": a byte too many, showing", who, head + "0000", True, True, taken=False),
            one(who + ": empty", who, "", True, True, taken=False),
        ]
    cases += [
        one("contact: the id alone", "contact", "A3", True, True, taken=False),
        one("contact: another id", "contact", "A44B510101", False, False, taken=False),
        one("contact: another mark", "contact", "A34B520101", False, False, taken=False),
        one("contact: the mark in small letters", "contact", "A36B710101", False, False, taken=False),
        one("contact: version 0", "contact", "A34B510000", True, True, taken=False),
        one("contact: a later version", "contact", "A34B510200", True, True, taken=False),
        one("contact: the packet of a group", "contact", member + "01", False, False, taken=False),
        one("member: the id before it", "member", "667788113435017101", False, False, taken=False),
        one("member: another header", "member", "667788113436017201", False, False, taken=False),
        one("member: version 0", "member", "667788113435007200", True, True, taken=False),
        one("member: a later version", "member", "667788113435027200", True, True, taken=False),
        one("member: the packet to a contact", "member", contact + "01", False, False, taken=False),
    ]
    return cases


def kept_cases():
    def one(name, *steps):
        return {"name": name, "steps": [{"step": step, "stands": stands} for step, stands in steps]}

    return [
        one("a member we know asks", ("row", None), ("asks", "disk"), ("asks", "disk")),
        one("and stays asking while offline, after our restart and as an observer", ("row", None), ("asks", "disk"),
            ("offline", "disk"), ("restart", "disk"), ("observer", "disk")),
        one("and may be shown again", ("row", None), ("asks", "disk"), ("shown", None), ("restart", None)),
        one("asked before their join", ("asks", "memory"), ("row", "disk"), ("restart", "disk")),
        one("asked before their join and took it back", ("asks", "memory"), ("shown", None), ("row", None)),
        one("a stranger's key that asks and never joins", ("asks", "memory"), ("restart", None), ("row", None)),
        one("a stranger's key that asks and is gone before it joins", ("asks", "memory"), ("gone", None),
            ("row", None)),
        one("left or removed, and back: they say it again", ("row", None), ("asks", "disk"), ("gone", None),
            ("row", None), ("asks", "disk")),
    ]


def approximate_cases():
    def one(name, who, setting, asks, expect, contact_asks=None, contact_online=None, date_from_file=False):
        return {"name": name, "who": who, "setting": setting, "asks": asks, "contactAsks": contact_asks,
                "contactOnline": contact_online, "dateFromFile": date_from_file, "approximate": expect}

    def linked(name, setting, asks, contact_asks, contact_online, expect):
        return one(name, "member", setting, asks, expect, contact_asks=contact_asks, contact_online=contact_online)

    return [
        one("a contact who does not ask", "contact", "everyone", False, False),
        one("a contact who asks", "contact", "everyone", True, True),
        one("a contact, we ask only members", "contact", "contacts", False, False),
        one("a contact who asks, we ask only members", "contact", "contacts", True, True),
        one("a contact, we ask everybody", "contact", "nobody", False, True),
        one("a contact who asks, we ask everybody", "contact", "nobody", True, True),
        one("a contact not met since the restore: nobody here knows what they asked", "contact", "everyone", False,
            True, date_from_file=True),
        one("a member who does not ask", "member", "everyone", False, False),
        one("a member who asks", "member", "everyone", True, True),
        one("a member, we ask members", "member", "contacts", False, True),
        one("a member, we ask everybody", "member", "nobody", False, True),
        linked("the contact is away, neither asks", "everyone", False, False, False, False),
        linked("the contact is away, the member asks", "everyone", True, False, False, True),
        linked("the contact is away and asks, the member does not", "everyone", False, True, False, True),
        linked("the contact is away, neither asks, we ask members", "contacts", False, False, False, True),
        linked("the contact is online, neither asks", "everyone", False, False, True, False),
        linked("the contact is online and does not ask, the member does: they chose My contacts", "everyone", True,
               False, True, False),
        linked("the contact is online and does not ask, we ask members", "contacts", False, False, True, False),
        linked("the contact is online and does not ask, both of us ask members", "contacts", True, False, True, False),
        linked("the contact is online and asks, the member does not: an observer", "everyone", False, True, True,
               True),
        linked("the contact is online and asks, the member too: they chose Nobody", "everyone", True, True, True,
               True),
        linked("the contact is online and does not ask, we ask everybody", "nobody", False, False, True, True),
    ]


def named_cases():
    def one(name, setting, contact_asks, member_asks, expect):
        return {"name": name, "setting": setting, "contactAsks": contact_asks, "memberAsks": member_asks,
                "named": expect}

    return [
        one("neither asks", "everyone", False, False, True),
        one("the contact asks", "everyone", True, False, False),
        one("the member asks: they show themselves to contacts, not to groups", "everyone", False, True, False),
        one("both ask", "everyone", True, True, False),
        one("we ask members", "contacts", False, False, False),
        one("we ask everybody", "nobody", False, False, False),
    ]


def offered_cases():
    def one(name, online, quiet, expect):
        return {"name": name, "online": online, "approximate": quiet, "asOnline": expect}

    return [
        one("somebody online", True, False, True),
        one("somebody away", False, False, False),
        one("somebody approximate, connected", True, True, True),
        one("somebody approximate, away: nothing tells it before the act", False, True, True),
    ]


def dot_cases():
    def one(name, tile, expect, online=True, own=True, quiet=False):
        return {"name": name, "tile": tile, "online": online, "ownNodeOnline": own, "approximate": quiet,
                "shows": expect}

    return [
        one("a person online", "person", True),
        one("a person offline", "person", False, online=False),
        one("a person online, our node is not", "person", False, own=False),
        one("a person online, approximate", "person", False, quiet=True),
        one("a person offline, approximate", "person", False, online=False, quiet=True),
        one("a member online", "member", True),
        one("a member offline", "member", False, online=False),
        one("a member online, our node is not", "member", False, own=False),
        one("a member online, approximate", "member", False, quiet=True),
        one("a group with members online", "group", False),
        one("Saved Messages", "saved", False),
        one("Khandaq Community", "community", False),
        one("a request", "request", False),
        one("your own tile", "own", False),
    ]


def words_cases():
    def one(name, expect, ago=None, online=False):
        return {"name": name, "online": online, "seenMsAgo": ago, "word": expect}

    return [
        one("online now", "recently", online=True),
        one("online now, a date of a month ago", "recently", ago=MONTH_MS + DAY, online=True),
        one("this moment", "recently", ago=0),
        one("in the future, a clock moved back", "recently", ago=-DAY),
        one("a minute ago", "recently", ago=60_000),
        one("three days ago", "recently", ago=RECENTLY_MS),
        one("a millisecond more than three days ago", "week", ago=RECENTLY_MS + 1),
        one("seven days ago", "week", ago=WEEK_MS),
        one("a millisecond more than seven days ago", "month", ago=WEEK_MS + 1),
        one("thirty days ago", "month", ago=MONTH_MS),
        one("a millisecond more than thirty days ago", "long", ago=MONTH_MS + 1),
        one("a year ago", "long", ago=365 * DAY),
        one("no date", "long"),
    ]


def order_cases():
    def member(name, role="member", online=False, ago=None, quiet=False):
        return {"name": name, "role": role, "online": online, "seenMsAgo": ago, "approximate": quiet}

    def one(name, members, current, old):
        return {"name": name, "members": members, "current": current, "old": old}

    return [
        one("nobody asks", [member("Dan", online=True), member("Ann", ago=DAY), member("Bob", ago=60_000),
                            member("Cal")],
            ["Dan", "Bob", "Ann"], ["Cal"]),
        one("one online asks: after the dated ones, by name",
            [member("Ann", online=True, quiet=True), member("Bob", ago=5 * DAY), member("Cal", online=True)],
            ["Cal", "Bob", "Ann"], []),
        one("two ask: neither the link nor the time tells them apart",
            [member("Zoe", online=True, quiet=True), member("Ann", ago=2 * DAY, quiet=True), member("Bob", ago=DAY)],
            ["Bob", "Ann", "Zoe"], []),
        one("the role still comes first",
            [member("Mod", role="moderator", online=True, quiet=True), member("Ann", online=True),
             member("Boss", role="founder", ago=DAY)],
            ["Boss", "Mod", "Ann"], []),
        one("we ask too: everybody by name inside a role",
            [member("Dan", online=True, quiet=True), member("Ann", ago=DAY, quiet=True),
             member("Bob", ago=60_000, quiet=True), member("Mod", role="moderator", ago=DAY, quiet=True)],
            ["Mod", "Ann", "Bob", "Dan"], []),
        one("one who asks and is long gone stands with the old ones, as the words say",
            [member("Ann", ago=MONTH_MS + 1, quiet=True), member("Bob", ago=40 * DAY), member("Cal", ago=MONTH_MS,
                                                                                            quiet=True)],
            ["Cal"], ["Bob", "Ann"]),
    ]


def list_cases():
    def one(name, setting, by_presence, empty_online, own=True, searching=False):
        return {"name": name, "setting": setting, "ownNodeOnline": own, "searching": searching,
                "byPresence": by_presence, "emptyOnline": empty_online}

    # Until 22.12.2026 the rows of "everyone", "my contacts" and "a search that finds nothing" stood by presence.
    return [
        one("everyone", "everyone", False, "noOnline"),
        one("my contacts: what we see of contacts is exact", "contacts", False, "noOnline"),
        one("nobody: we do not see who is online either", "nobody", False, "presenceHidden"),
        one("everyone, our node is not online", "everyone", False, "presenceUnknown", own=False),
        one("nobody, our node is not online: it would not help if it were", "nobody", False, "presenceHidden",
            own=False),
        one("a search that finds nothing", "everyone", False, "noMatch", searching=True),
        one("nobody, a search that finds nothing", "nobody", False, "noMatch", searching=True),
    ]


def backup_writes_cases():
    def one(name, setting, changed, profile):
        return {"name": name, "setting": setting, "changed": changed, "profile": profile}

    return [
        one("never changed", "everyone", False, {}),
        one("everyone again", "everyone", True, {"onlineSeenBy": "everyone"}),
        one("my contacts", "contacts", True, {"onlineSeenBy": "contacts"}),
        one("nobody", "nobody", True, {"onlineSeenBy": "nobody"}),
    ]


def backup_reads_cases():
    def one(name, profile, setting):
        return {"name": name, "profile": profile, "setting": setting, "changed": True}

    return [
        one("everyone", {"onlineSeenBy": "everyone"}, "everyone"),
        one("my contacts", {"onlineSeenBy": "contacts"}, "contacts"),
        one("nobody", {"onlineSeenBy": "nobody"}, "nobody"),
        one("not said: a backup of an older version, or of a profile that never changed it", {}, "everyone"),
        one("a value nobody knows", {"onlineSeenBy": "friends"}, "everyone"),
        one("a value in other letters", {"onlineSeenBy": "Nobody"}, "everyone"),
        one("not text", {"onlineSeenBy": 2}, "everyone"),
        one("a list", {"onlineSeenBy": ["nobody"]}, "everyone"),
        one("null", {"onlineSeenBy": None}, "everyone"),
    ]


def wrong_cases(cases):
    """Every case whose hand-written outcome is not what the reference says."""
    for case in cases["flags"]:
        got = asks_contacts(case["setting"]), asks_members(case["setting"])
        if got != (case["contacts"], case["members"]):
            yield "flags %r: the reference says %r" % (case["name"], got)
    for case in cases["sends"]:
        got = sends(case["event"], case["setting"], case["before"], case["changed"], case["observer"])
        if got != (case["contact"], case["member"], case["group"], case["changedAfter"]):
            yield "sends %r: the reference says %r" % (case["name"], got)
    for case in cases["refused"]:
        contact = Contact(case["setting"])
        got = [contact.step(step["step"], step["takes"]) for step in case["steps"]]
        if got != [step["gives"] for step in case["steps"]]:
            yield "refused %r: the reference says %r" % (case["name"], got)
    for case in cases["packets"]:
        got = read(case["from"], bytes.fromhex(case["hex"]))
        after = case["before"] if got is None else got
        if (got is not None, after) != (case["taken"], case["after"]):
            yield "packets %r: the reference says %r, %r" % (case["name"], got, after)
    for case in cases["kept"]:
        member = Member()
        got = [member.step(step["step"]) for step in case["steps"]]
        if got != [step["stands"] for step in case["steps"]]:
            yield "kept %r: the reference says %r" % (case["name"], got)
    for case in cases["approximate"]:
        got = approximate(case["who"], case["setting"], case["asks"], case["contactAsks"], case["contactOnline"],
                          case["dateFromFile"])
        if got != case["approximate"]:
            yield "approximate %r: the reference says %r" % (case["name"], got)
    for case in cases["named"]:
        got = named(case["setting"], case["contactAsks"], case["memberAsks"])
        if got != case["named"]:
            yield "named %r: the reference says %r" % (case["name"], got)
    for case in cases["offered"]:
        got = offered_as_online(case["online"], case["approximate"])
        if got != case["asOnline"]:
            yield "offered %r: the reference says %r" % (case["name"], got)
    for case in cases["dot"]:
        got = dot(case["tile"], case["online"], case["ownNodeOnline"], case["approximate"])
        if case["tile"] not in TILES or got != case["shows"]:
            yield "dot %r: the reference says %r" % (case["name"], got)
    for case in cases["words"]:
        got = word(case["online"], case["seenMsAgo"])
        if got != case["word"] or got not in WORDS:
            yield "words %r: the reference says %r" % (case["name"], got)
    for case in cases["order"]:
        got = ordered(case["members"])
        if got != (case["current"], case["old"]):
            yield "order %r: the reference says %r" % (case["name"], got)
    for case in cases["list"]:
        got = chat_list(case["setting"], case["ownNodeOnline"], case["searching"])
        if got != (case["byPresence"], case["emptyOnline"]):
            yield "list %r: the reference says %r" % (case["name"], got)
    for case in cases["backupWrites"]:
        got = backup_writes(case["setting"], case["changed"])
        if got != case["profile"]:
            yield "backupWrites %r: the reference says %r" % (case["name"], got)
    for case in cases["backupReads"]:
        got = backup_reads(case["profile"])
        if got != (case["setting"], case["changed"]):
            yield "backupReads %r: the reference says %r" % (case["name"], got)
    for section, listed in cases.items():
        names = [case["name"] for case in listed]
        for name in sorted(set(name for name in names if names.count(name) > 1)):
            yield "%s: the name %r is taken twice" % (section, name)


def build():
    return {
        "contract": "docs/DESIGN-online-badge.md",
        "version": 1,
        "settings": SETTINGS,
        "contactPacketId": CONTACT_HEADER[0],
        "contactPacketSize": len(CONTACT_HEADER) + 1,
        "memberPacketId": MEMBER_HEADER[-1],
        "memberPacketSize": len(MEMBER_HEADER) + 1,
        "recentlyMs": RECENTLY_MS,
        "weekMs": WEEK_MS,
        "monthMs": MONTH_MS,
        "backupKey": BACKUP_KEY,
        "cases": {
            "flags": flags_cases(),
            "sends": sends_cases(),
            "refused": refused_cases(),
            "packets": packets_cases(),
            "kept": kept_cases(),
            "approximate": approximate_cases(),
            "named": named_cases(),
            "offered": offered_cases(),
            "dot": dot_cases(),
            "words": words_cases(),
            "order": order_cases(),
            "list": list_cases(),
            "backupWrites": backup_writes_cases(),
            "backupReads": backup_reads_cases(),
        },
    }


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "presence_vectors.json"
    vectors = build()
    wrong = list(wrong_cases(vectors["cases"]))
    if wrong:
        sys.exit("\n".join(wrong))
    count = sum(len(section) for section in vectors["cases"].values())
    text = json.dumps(vectors, ensure_ascii=False, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            sys.exit("%s: not as made; run build_presence_vectors.py" % path)
        print("%s: as made, %d cases" % (path, count))
        return
    path.write_text(text, encoding="utf-8", newline="\n")
    print("%s: %d cases" % (path, count))


if __name__ == "__main__":
    main(sys.argv)
