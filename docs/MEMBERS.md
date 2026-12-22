# How many are in a group: one rule for every Khandaq client (v3)

Version 1, 01.12.2026 (inbox #105), written against master `007466de` after one public group read 128 members on an iPhone,
194 on Windows and 225 on Android. Version 2, 10.12.2026: automated test clients are left out of the lists and the numbers
on every client, as Android left them out alone (section "Automated test clients"). Version 3, 22.12.2026: a group's
founder and moderators may hide its list from its ordinary members (GRP-31, docs/GROUP-HIDDEN-LIST.md); the list, its
search and the list of @mentions show fewer rows then, and no number changes (section "A hidden list"). The rule, its
cases and a reference implementation live in [`tools/members/`](../tools/members/):

| File | What |
|---|---|
| `docs/MEMBERS.md` | this document |
| `tools/members/member_vectors.json` | 36 cases: what a client knows of a group, and what its header, hint, heading, note and list say |
| `tools/members/build_member_vectors.py` | the reference implementation and the cases; writes the vectors, `--check` compares them |
| `tools/groups/group_settings_v2_vectors.json`, `members` | 11 cases of version 2: test clients among the members, by this reference (`tools/groups/build_group_settings_v2.py`, next to the cases of a test client's name) |
| `tools/groups/hidden_list_vectors.json`, `view` | 15 cases of version 3: what the list, the @mentions and the switch show by our role and the state of a hidden list (`tools/groups/build_hidden_list_vectors.py`, docs/GROUP-HIDDEN-LIST.md) |

The tests of the three clients read `member_vectors.json` and, since version 2, the `members` cases. Where this document and the reference disagree, the reference
plus the vectors win and the document gets fixed.

## Why the numbers differed

A group (toxcore's NGC) has no server. A device knows the peers that are in the group at the same moment, and nothing else:
toxcore tells no one how many ever joined, and there is nobody to ask. What a client adds to the live peers is its own
memory, and the memories are not alike: the iPhone and the desktop keep the keys they saw since the version that began to
keep them, Android keeps every row it ever wrote for the group and the peers of toxcore's saved list. Each one counted its
own memory and called it the number of members. A number like that cannot be made the same on three devices, so the rule
does not try:

- a **public** group says who is online now, which every device that is in the group sees nearly alike, and no total;
- an **invite-only** group, where the people know each other, has a total, of the members this device knows and has seen
  within 30 days, by one formula on every client. Two devices that were in the group the same month agree.

Still, "online" is each device's own view of the same moment: it may differ by one or two for seconds while peers come and
go.

## Words

- **you**: your key in the group now. Always one member, always on the list.
- **live**: the peers toxcore lists now, you left out. A live member is *online* when its connection is not NONE.
- **known**: the keys this device keeps for the group, each with when this device last saw that member online.
- **gone**: a key that said it is leaving, left, or was removed, and is not back yet (below). Never counted, never listed,
  though toxcore may still list it.
- **own previous**: a key you had in the group before. Never counted, never listed.
- **test client**: a member, not you and not a contact (the group exchange links no contact to them), whose name is one of
  an automated test client (docs/GROUP-SETTINGS.md, section 7, rule 6): the name toxcore gives while it lists them, else
  the one kept. Never counted, never listed, though toxcore may list it.
- Keys are compared without regard to letter case. A key is one member, live first.
- **recent**: seen within 30 days (30 * 86 400 000 ms, the last millisecond included) or in the future (a clock moved
  back). With no date it is not recent. A live member is always recent.
- **old**: known, not live, not recent.
- **public**: the group is not known to be invite-only. Privacy not known yet (its state has not come) is public: better no
  number than a wrong one.

## The date

It is moved only by the key being in the group as this device sees it: listed by toxcore, a join, an exit, a live message.
Not by a row of handed-over history, a mute, or a name. A key this device wrote down without ever seeing it online (an
import of toxcore's saved peers, a row of history) has no date. No date that is already stored is changed afterwards: one
that a client once wrote falsely goes away by itself within 30 days.

## When a gone key is back

- It joins again (toxcore's join), or
- a live text, public or private, comes from it 10 seconds or more after the mark (a removal leaves a moment in which
  toxcore still hands over what that peer sent), or
- toxcore lists it, confirmed, with no mark waiting for an exit: a leave notice that no exit followed within its window
  (5 minutes on every client), a missed join.

Tests, on every client (each one by its own state machine):

| | What happens | The key is |
|---|---|---|
| g1 | a notice, an exit, a join | gone, gone, back |
| g2 | a notice, an exit, a live text 60 s later without a join | back |
| g3 | removed by us, a live text 1 s later; one 60 s later | gone; back |
| g4 | removed by a moderator, then a join | back |
| g5 | a notice, no exit, toxcore still lists the key after the window | back |
| g6 | a notice, no exit, not listed after the window | gone |
| g7 | an exit without a notice (an app closed, a lost connection) | never gone, an offline member |
| g8 | gone, the app restarts, toxcore lists the key again | back, and in the list when it goes offline after that |

## The numbers

- `online` = the live members that are online; 0 while the group is not connected.
- `total` = the larger of toxcore's peer count less the listed keys that are gone or own previous, and 1 + live + recent;
  at least 1. The old are not in it.
- `recipients` = `total` - 1. `online` is never more than `recipients`.

## A public group

| Header | When |
|---|---|
| "52 online" (`online`) | connected, somebody else is online |
| "only you online" (`only_you`) | connected, nobody else is |
| "not connected to the group" (`offline`) | not connected |

The hint under the field: `offline`; `nobody` when nobody else is online; else `open`: "52 get it now, the rest when they
come online". Never with "of N", and never `alone`: this device may simply not have seen anybody yet.

The dossier and the member list are headed "Members this device has seen: N": N rows, you and the old ones among them.

The note over the list, for whoever may write: `online` ("Online now: 52, not counting you. The others get messages when
they come online."), or what the hint says while nobody else is online or the group is not connected (`hint`).

## An invite-only group

Header: "9 members, 4 online" (`members_online`), "9 members, only you online" (`members_only_you`), "9 members, not
connected to the group" (`members_offline`), the number being `total`. In the header of 0.3.0, where that does not fit
whole, "not connected to the group" alone stays.

Hint: `offline`; `alone` when `total` is 1 and there is nobody old; `nobody` when nobody else is online; when everyone
counted is online: `open` if there is anybody old ("the rest when they come online" are they), else `one_other` for one and
`all` for more; else `some`: "4 of 8 get it now, the rest when they come online".

The member list keeps its heading. The note: `online_of` ("Online now: 4 of 8, not counting you. The others get messages
when they come online.", the 8 is `recipients`), or what the hint says while there is nobody to count or the group is not
connected (`hint`).

## Under the field, in both

Only what keeps a message from going now is said under the field (task 19A, 03.12.2026): `offline`, `alone` and `nobody`,
which are also the kinds for which Send waits, and our own node connecting or without a network. The kinds that someone
gets the message (`one_other`, `all`, `some`, `open`) are still worked out, as the cases have them, but the field says
nothing for them: who gets a message now is the note over the member list in the dossier. The words given above for
these kinds ("4 of 8 get it now, the rest when they come online") only name them; no client shows them.

## The list, in both

First the current members (you, the live, the recent), then, under "Not seen for a long time", the old ones; that heading is
there only with somebody under it. Inside each part: by role (founder, moderators, members, observers; an unknown role as a
member), then online first, then, offline, the most recently seen first (no date last), then by name, then by key. Names are
compared as each client compares them today: without regard to case, by the language of the app. The search covers both
parts, and its threshold counts both.

On both phones the list stands on a screen of its own, Members (redesign v2, C06 `members`): the dossier's row Members,
with how many there are, opens it, under the bar's Members and the line of the counts, with Invite and Group settings
in the bar; the search, the list and under it the note of who they are. Android since W4, iOS since 19.12.2026 (a
tester of TestFlight 1.4.43: in Khandaq Community 267 rows stood between the dossier's head and its key, Attachments and
settings). The desktop lists them in its dossier.

## Our own node off or connecting

While our own node is not online (no network, connecting, or no connection through this internet), nothing of the
members' presence is known (NET-01, head-and-field, "Our own node is off or connecting"): the group counts as not
connected and nobody in it is online, you neither. The header says the state of our node in the words of the Network
screen in place of any count. The list of an invite-only group is headed "Members" to whoever may write too, not "Who
gets a message now": nobody gets one then. A public group's list keeps its heading. The note over the list says what the
line under the field says of our node.

## Automated test clients

A public group holds headless TRIfA and CI clients that come and go by the dozen; they are no people, and they made the
numbers of a public group that nobody could read. Since version 2 every client leaves them out, as Android did alone:

1. A test client is left out as a gone key is: not in `online`, `total`, `recipients`, the heading's count or either part of
   the list, and toxcore's peer count less those it lists.
2. Nor in the member search of the dossier or in the list of @mentions. A mention of one typed by hand stays a mention.
3. Their messages and files stay in the group's log, as any member's; Hide their messages (GRP-09) hides them.
4. Their name in the group's chat (an author, a mention) opens their menu, which offers **What is this bot?**, and so does
   their own page (**Key and link**) (docs/GROUP-SETTINGS.md, section 7, rules 5 and 6): there is no row of theirs to
   open it from in the dossier.
5. The rule is read anew at each look: a test client whose name changes, or who becomes a contact, is a member again; a
   member who takes such a name is one no more.

The `members` cases of `tools/groups/group_settings_v2_vectors.json` say which keys are left out (`testClients`) and what
the header, the hint, the heading, the note and the list say then; they are this document's cases with names and the
contacts (`contacts`, keys linked to a contact) added.

## A hidden list

Since version 3 a group's founder and moderators may hide its list from its ordinary members (docs/GROUP-HIDDEN-LIST.md,
which says it to the byte; here what it does to this document). To a member whose role is user or observer, while the
group's state says hidden (never in Khandaq Community):

1. The list keeps, of the rows the sections above give it and in their order, only the founder, the moderators and you;
   "Not seen for a long time" likewise, its heading only with somebody under it. Under the rows, "The other members are
   hidden" while a row is left out.
2. Every number stays as the sections above say, counted over every member: the header, the hint, the heading of the
   list, the dossier's row Members and the note over the list.
3. The search finds only the rows the list shows. The list of @mentions offers, of those it offers otherwise, the
   founder, the moderators and the authors of a message this device keeps in the group's log.

The founder and the moderators see the whole list, as everyone does while the list is shown. The `view` cases of
`tools/groups/hidden_list_vectors.json` give the rows from a list in this document's order.

## Unchanged

The list of groups, who may write, mentions (but the list of @mentions, above), invitations, what goes over the wire,
what is stored.
The words exist in English here; every client has them in its own translation files, with its language's plural forms.
