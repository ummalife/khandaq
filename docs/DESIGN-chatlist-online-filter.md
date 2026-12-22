# The Online filter of the chat list (v1)

The owner's decision of 16.12.2026 (redesign v2): a filter of the chat list that shows the people who are online now,
by their real presence, as the chat list of the kit draws it (All, Online, In transit, Requests). Agreed on 16.12.2026
for Android and iOS: people only, no groups; the filters in the order All, Online, In transit, Requests, Favorites.

**Status:** contract for every client; Android and iOS first (redesign v2), the desktop after them.
**PARITY:** a new row of its own (section 9), written into `docs/PARITY.md` with the first client commit.
**Vectors:** `tools/chatlist-filter/` (section 8), read by the test of each client.

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, iOS under
`khandaq-ios/Antidote/`, the desktop under `khandaq-desktop/src/`. Line numbers are those of `design/v2` at
`79d328ebf`.

## 0. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| The filters | `AirModel.Filter` ALL, REQUESTS, TRANSIT, FAVORITES; the pills and the swipe in that order (`AirModel.java:31-67`) | `AirFilter` all, requests, transit, favorites, the same order (`AirListModel.swift:14-25`) | `Air::Filter` All, Requests, Transit, Favorites; the pills Requests, In transit, Favorites, All the resting state without a pill (`model/air/airmodel.h:41-53`, `airmodel.cpp:121-150`) |
| A filter is kept | by its name over a recreation (`AirFragment` `STATE_FILTER`) | for the life of the process (`AirFilter.current`) | by its name (`filterName`, `filterFromName`) |
| A person's presence | `AirModel.Reach`: DIRECT (UDP) and RELAY (TCP) are live (`Reach.isLive`); while our own node is not online nothing is known (`Reach.known`, OWN_NODE) | `AirReach`, `known(ownNode:)` (`AirListModel.swift:284-330`) | `Air::Reach`, `isLive`, `unknown` (`model/air/airmodel.h:91-160`) |
| Sections | Pinned, Requests, Chats, Saved Messages whatever anybody's presence and our node since 22.12.2026 (`AirModel.Entry.section(underOnline)`, PRS-03), Online now only under the filter Online; before, Online now and Offline while our node was online and Chats while it was not | Pinned, Requests, Chats, Saved Messages whatever anybody's presence and our node since 22.12.2026 (`AirEntry.section(underOnline:)`, PRS-03), Online now only under the filter Online; before, Online now and Offline while our node was online and Chats while it was not | Pinned, Requests, Online now, Offline, Saved Messages, and Chats alone while our node is not online, as both phones before 22.12.2026; they go later (DESIGN-online-badge.md §4, O5) |

Nothing in any client filters by presence today: the sections Online now and Offline sort, they do not hide. Since
22.12.2026 they leave All on every client, iOS first (DESIGN-online-badge.md §4, O5): presence shows by the dot and by
this filter, and no row moves as somebody comes online.

## 1. The filters and their order

- **The pills, from the start edge:** All, Online, In transit, Requests, Favorites. A right-to-left layout mirrors
  them. The desktop keeps All as its resting state without a pill: its pills are Online, In transit, Requests,
  Favorites.
- **The sideways swipe** on the list walks the same order, one step at a time, and stops at either end.
- **A tap** on the pill that shows already goes back to All; a tap on another shows it.
- **Names** (accessibility identifiers, the name a filter is kept by): `all`, `online`, `transit`, `requests`,
  `favorites`. A kept name a client does not know (a later version's) comes back as All. A filter is kept by its
  name, never by its place among the pills; a number a client already keeps for a filter (iOS `AirFilter` raw values)
  does not change: Online is appended after the existing cases.
- **No count** on the Online pill: the kit draws none, and a number that moves with every connection would draw the eye
  for nothing. Requests and In transit keep their counts.

## 2. What the Online filter shows

A row shows under Online when all of this holds:

1. **It is a person:** a conversation with a contact, or a contact without a conversation (the row that starts one).
   Not a group or a conference, not Khandaq Community, not Saved Messages, not the card of a request that came to us.
2. **Our own node is online** (straight or through a relay). While it connects, while the network is restricted or
   while there is no network, nothing of anyone's presence is known (design/DESIGN.md, NET-01), and no row shows.
3. **The person's link is up:** straight (UDP) or through a relay (TCP). A person still being linked after our node
   came up, a person away and a contact who has not answered our request are not online.

**Why no groups:** a group's "N online" says that some member is there, not that the group is reached; the filter is
for the people one can reach now.

**One rule with the dot.** A row stands under Online exactly when its tile carries the online dot of
[DESIGN-online-badge.md](DESIGN-online-badge.md) section 3 (a person, live, while our node is online). When the
setting "Who sees that I'm online" (PRS-02) lands, a person whose dot it hides is not under Online either, in the
same commit; the vectors then gain its cases (version 2).

**Sections:** a pinned person stands in Pinned at the top, as under All; every other row in Online now. No Requests
section, no Saved Messages, and none of the rows that Favorites always lists.

**With a search:** as with every filter: the name must match the search too, and the found messages stand under them
as they do today.

**Choosing several chats** (CNT-07), the menu of a row and opening a row work as under any other filter.

## 3. When it changes

A person who comes online or leaves enters or leaves the filter with the list's own update (Android `AirRepository`,
iOS `AirListDataSource`, the desktop `AirController`) and its usual move of a row, none with reduced motion. No
query, no timer and no read in the binding of a row are added: whether a row shows is read from what the list already
holds. Our node going offline empties the filter and the empty state of section 4 takes its place; the filter chosen
stays. An open conversation is not touched when its person goes offline; back in the list, the row is gone.

## 4. Empty states

| The state | When | Title | Body | Button |
|---|---|---|---|---|
| `noOnline` | our node is online and no person is | "Nobody online" | "Contacts appear here while they are online." | "Show all chats" (back to All) |
| `presenceUnknown` | our node is not online | the words the client already uses for its node's state in the connection band (Android `air_network_title_connecting` "Connecting", `air_network_title_restricted` "No connection through this internet", `air_network_title_offline` "No network") | "Contacts appear here while they are online." | "Show all chats" |
| `noMatch` | a search finds no name and no message | "Nothing found", as with every filter | as today | as today |
| `presenceHidden` | Who sees that I'm online is Nobody, our node online or not | "You don't see who is online" | "In "Who sees that I'm online" you chose Nobody. It is mutual: you don't see who is online either." | "Open the setting" (the setting in Settings > Privacy) |

While our node is not online the list never says "Nobody online": a presence that is not known is not written as
offline (the kit's specification, section 06, "Separate signals").

Under Nobody All is one section, Chats, in the usual order (PRS-02, docs/DESIGN-online-badge.md 12.8; Android and iOS
since 22.12.2026). Its cases stand in `list` of tools/presence/presence_vectors.json until both phones have the setting,
then in version 2 of the vectors here.

## 5. Words

| Android key | English | Russian |
|---|---|---|
| `air_filter_online` | Online | В сети |
| `air_empty_no_online_title` | Nobody online | Никого нет в сети |
| `air_empty_no_online_body` | Contacts appear here while they are online. | Здесь появляются контакты, пока они в сети. |

"Online" is the text the clients already have (Android `air_you_presence_online`), so the translation memory holds it
in every language; the two new texts go into all 37 languages through it (docs/APP-LANGUAGES.md, section 6) with the
first client commit, ru, ar and zh in the files of the clients. iOS and the desktop take the same English texts, so
they get the same translations. TalkBack and VoiceOver say the pill as they say the others (its name, filter,
selected), and a row says "online" as it does today.

## 6. Edge cases

- **A person through a TCP relay** is online.
- **Our request not answered yet:** never online, never under Online. **A blocked key, a removed contact:** no row.
- **The demo contact:** its scripted presence counts as any contact's.
- **Two devices of one person** are two keys, two rows, each by its own link.
- **A person whose link comes and goes:** the list's own pace of updates, nothing more.
- **An old Khandaq app or another Tox client** of a contact: shown by its link, whatever PRS-02 asks
  (DESIGN-online-badge.md section 5).
- **A cold start with Online kept** (Android after the system stopped the app): the filter comes back while our node
  connects and says so (`presenceUnknown`), then the people fill it as they are linked. iOS opens on All after a cold
  start, as today.

## 7. Tests

On each client: every case of the vectors (`order`, `online`, `empty`), and the glue round them: the place and
label of the pill, the swipe and the second tap through the real controls, the empty state's words by the state of our
node, the filter kept by its name, and a person coming online while the filter shows added by the list's own update
with no query. Android: a JVM test that reads `tools/chatlist-filter/filter_vectors.json`, with `AirModelTest` and
`AirFilterSwipeTest` taking the new order. iOS: `AirListModelTests` and a test that reads the same file.

## 8. Vectors

`tools/chatlist-filter/build_filter_vectors.py` is the reference and writes `filter_vectors.json` (`--check` runs in
`design/check.sh`):

- `order`: the pills; `tap` (the filter shown and the pill tapped, what shows after it); `swipe` (the filter shown
  and a step of 1 or -1, what shows after it, null at either end); `kept` (a kept name, what it comes back as).
- `online`: a row (`kind`: person, contact, group, community, saved, request; `reach`: direct, relay, connecting,
  away, pending, group, local; `pinned`, `favorite`, `transit`, `groupOnline` as the row has them) and our node
  (`ownNode`: direct, relay, connecting, restricted, offline): whether it shows, and its `section` (pinned or live).
- `empty`: the rows, our node, `searching` with `nameMatches` per row and `messageHits`: the empty state (null when
  the list has rows).

## 9. PARITY

| Id | Feature | Android | iOS | macOS | Windows | Linux |
|---|---|---|---|---|---|---|
| CNT-14 | The Online filter of the chat list: the people online now, by their real presence, no groups; the filters All, Online, In transit, Requests, Favorites ([DESIGN-chatlist-online-filter.md](DESIGN-chatlist-online-filter.md)) | no | no | no | no | no |

The id is the next free one on 16.12.2026; if another row takes it first, the first client commit takes the next.

## 10. design/DESIGN.md

It changes with the first client commit: in Layout, "the pills All, Requests, In transit, Favorites with their counts"
becomes "the pills All, Online, In transit, Requests, Favorites, with the counts of In transit and Requests", and the
sideways swipe "moves between the pills: All, Online, In transit, Requests, Favorites".
