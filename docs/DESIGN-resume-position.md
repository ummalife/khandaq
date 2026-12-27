# A chat opens where it was left (v1)

Inbox #123 (testers' ideas, iOS, 01.12.2026; taken by the owner on 03.12.2026): as in another messenger, a chat
opened again shows the message where the person stopped reading, not the last message; with a button down to the
latest messages and the unread line.

**Status:** contract for every client, ready to build; its choices were decided on 04.12.2026 (§9). **Clients:** Android
(`khandaq-android-trifa`), iOS (`khandaq-ios`), the desktop (`khandaq-desktop`: macOS, Windows, Linux). **PARITY:** a
new row MSG-25 (§8). It extends where a chat opens in `docs/DESIGN-chatlist-badges.md` §4 (task 19 B) and keeps the
unread line of MSG-16 as it is.

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, iOS under
`khandaq-ios/Antidote/` and objcTox under `khandaq-ios/local_pod_repo/objcTox/Classes/`, the desktop under
`khandaq-desktop/src/`. Line numbers are those of master `d3dd3f2d9`.

## 0. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| A chat opens | at the end (`setStackFromEnd`, `MessageListFragment.java:361`, `GroupMessageListFragment.java:171`); with unread messages, at the first of them, centred, under the plate "Unread messages" (`AirUnreadMark.java:178-191`, `:388-433`) | at the end: the log is a flipped table whose row 0 is the newest (`ChatPrivateController.swift:2082`, `ChatGroupController.swift:242`); with unread messages, at the first of them (`ChatPrivateController.swift:642-661`, group `ChatGroupController.swift:545-575`) | the form of each chat lives for the session (`widget/widget.cpp:2373-2451`), its log built once at the last 100 entries (`chatlog/chatwidget.cpp:611-613`); with unread messages, the unread line goes to the top (`chatwidget.cpp:4377-4413`, `:4622-4632`) |
| Unread is | the `is_new` flag of each row, cleared on every create, resume and reload (`MessageListFragment.java:252`, `:658`, `:771`) | a time, `lastReadDateInterval` (`OCTChat.h:104`), set to now on appear, on disappear and on each message that comes while the app is active (`ChatPrivateController.swift:587`, `:599`, `:3090-3093`): opening a chat reads it all, wherever the person stopped | a count kept per chat (`model/air/airsource.cpp:447-496`) |
| A kept position | none; a Bundle keeps only the unread anchor across a theme or text size change (`AirUnreadMark.java:364-384`) | none; a new controller on each open (`ChatsTabCoordinator.swift:79`, `:100`) | none on purpose: the live form keeps its scroll by chance within a session; leaving drops the lines above its window of 300 (`chatwidget.cpp:2505-2511`); nothing across a restart |
| A button down | a round button without a count, ink while something new is below (`message_list_layout.xml:68`, `MessageListActivity.java:4738`, `MessageListFragment.java:1242`); it goes back to a reply first (`:1300`) | a chevron without a count, 1:1 (`AirConversationViews.swift:1990-2031`) and group (`ChatGroupController.swift:270-279`, `:1397-1416`); "Back to the reply" first | none; only the round button of a quote's way back, which ends at the end (`chatwidget.cpp:395-456`, `:3999-4019`, `:4099-4110`) |
| The log holds | the whole history (`MessageListFragment.java:989-1042`, `GroupMessageListFragment.java:775-824`) | a window of 50, growing by 50 (`ChatPrivateController.swift:15`, `:1737-1750`); a jump widens it to its target (`:3782-3787`) | a window of up to 300, 100 more at each end (`chatwidget.cpp:78-80`, `:2277-2330`) |
| A message is found by | its row id in the database (pins, `MessagePins.java:10-40`) | its Realm `uniqueIdentifier` (pins in UserDefaults `khandaq_pinned_msg_<chatId>`, `ChatPrivateController.swift:5080-5101`) | its place in the chat (`ChatLogIdx`); the durable `history.id` (`persistence/db/upgrades/dbupgrader.cpp:432-439`) is not carried in the log's items |
| Tests | `AirUnreadMarkTest`, `AirAbsenceTest`, `MessagePinsTest` | `AirConversationModelTests`, `AirAbsenceTests` | the chat widget's tests of the unread line |

No client keeps where the person was. The unread line (MSG-16) and a button down exist on the phones; the desktop has
no button down.

## 1. What the others do

- **One messenger** keeps the place in each chat. A chat with nothing unread opens there; one with unread messages opens
  at the first of them under "Unread messages". While the log is above the end, a round button with an arrow down shows
  the count of unread messages below; the `@` and reaction buttons stand over it.
- **Two others** open at the first unread message under a line that counts them, and otherwise at the
  end; a button down with a count.

The testers asked for the first messenger's way.

## 2. Words

- **On the screen**, **seen**: as `DESIGN-chatlist-badges.md` §1 has them (the app or its window in front, a row at
  least half visible).
- **At the end:** the newest message of the log is seen.
- **The reading place** of a chat: "at the end", or the **anchor** and its **offset**: the anchor is the first
  message row from the top of the visible part of the log that is at least half visible (a day plate, a service line
  or the unread plate is no anchor); the offset is how far the anchor's top stands below the top of the visible part,
  in the log's own units (points, dp, logical pixels), negative when its top is cut. A row taller than the log is the
  anchor while it covers the top, with its offset.
- **Kept with the anchor:** its id on this device (Android the row id, iOS the Realm `uniqueIdentifier`, the desktop
  the entry's index, which only tells apart entries of the same time, §7) and its time in the log's order, for §5.

## 3. When the place is kept

The client writes the reading place of a chat when the chat goes off the screen: another chat opens, the list comes
back, the app goes to the background, the window is minimised, hidden or covered whole, the app is stopped. One write
per leave; nothing is written while scrolling.

- It is written where the log stands, after a jump too (a quote, a pin, a search result, a mention, a reaction):
  the first messenger of §1 does the same.
- It is not written while the log shows something else than the chat: a search that filters the log, the files
  alone, Select (Select ends, the place of the log under it is written).
- Sending a message puts the log at the end, as today, so a place written after it is "at the end".
- The open chat that comes back to the screen without being opened again (the app back from the background, the
  window back) keeps its log where it was and follows MSG-16, as today. The kept place is for a chat opened again.

## 4. Where a chat opens

In this order, the first that holds (`open_at`, extending `DESIGN-chatlist-badges.md` §4, cases o1 to o4):

1. **Unread messages:** at the unread line, as today (MSG-16).
2. the first unread mention (task 19 B);
3. the first message with a new reaction (task 19 B);
4. **the kept place,** when it is not "at the end";
5. the end.

2 and 3 count only once task 19 B is in that client; until then 1, 4, 5.

- Opening from a notification is a tap on the row. Opening a message found by a search, a quote of another chat or a
  link to a message goes to that message as today, and the kept place is written when the chat is left.
- A new chat, Write privately, a chat with no messages: the end.
- **Restoring is a placement, not a scroll:** the log appears with the anchor at its offset, with no motion, with or
  without reduced motion. When the width or the text size changed since, the anchor keeps its offset and the rest
  lays out round it.
- **Loading:** the client loads round the anchor as it loads for a quote jump (iOS widens its window to the anchor
  plus 30, the desktop loads by the anchor's place in the history, Android has the whole log). No client loads the
  whole history for this.
- With the place restored the log is above the end, so the button down shows (§6).

## 5. When the anchor is gone

- Deleted, for us or for everyone: the place goes to the newest message of the chat whose time is not later than the
  anchor's, at the same offset; with none, the end.
- The history cleared, the chat deleted, the contact removed or blocked, the group left: the kept place goes with them.
- A message edited (taller or shorter) stays the anchor.

## 6. The button down

The same on every client:

- A round button at the end edge over the field (the phones' button of today, which gets a count), and on the desktop a
  new one at the foot of the log at the end edge, where its quote button stands today; the two become one (below).
- It shows while the log is not at the end, and hides in Select, in a search that filters the log and in the files
  alone. With the task 19 B buttons, the `@` and the reaction buttons stand over it (`DESIGN-chatlist-badges.md` §5).
- **Its count:** the messages of others below the visible part that are not seen yet, in the badge of the unread count
  (`badge` 20, `ink`, "99+", the digits of the language) over its top end corner; no count at 0.
- **A tap:** after a quote jump it goes back to the reply first, as today on every client ("Back to the reply"); else to
  the end: a scroll when the end is less than two screens away, else a placement with a fade of the `tap` time; with
  reduced motion always a placement.
- **Spoken:** "To the latest messages" (the phones' words of today), with a count "To the latest messages, new: 3".

## 7. Kept where

- **Per device, per profile, per chat** (and per topic, once DESIGN-group-topics.md lands). Khandaq has no account and
  no server: another device of the person keeps its own place, as with the badges of task 19 B (§6 there).
- **Android:** SharedPreferences next to the pins, by the keys of `MessagePins` (`f:` + key, `g:` + group id): the
  anchor's row id, its time, the offset, at the end.
- **iOS:** next to the pins (`ChatPinStore`), by the chat's id: the same four values.
- **The desktop:** in the profile's local store (`AirLocal`, field `resume`), by the hash of the chat's id. The log's
  entries carry no row of the history, and a row is found by its time without loading anything
  (`IChatLog::entriesDated`), so the anchor is kept as the entry's index and its time: the entry of that time opens,
  the one at that index when several share it; none of that time, the newest message before it, looked for an hour,
  a day, then a month back (§5).
- A place is small and written once per leave; a chat never opened has none. A profile file (PRF-01) carries none of
  it; a second space (task 18) is a profile of its own and keeps its own.

## 8. Strings, tests, PARITY, order

### Strings

Kept: "Unread messages", "Back to the reply", "To the latest messages" (`air_chat_jump_latest`, `ReplyTrailLatest`).
New, spoken only:

| What | en | ru | ar | zh-Hans |
|---|---|---|---|---|
| the button down with a count | To the latest messages, new: %d | К последним сообщениям, новых: %d | إلى أحدث الرسائل، الجديدة: %d | 跳到最新消息，新消息：%d |

### Tests

`open_at` gets the kept place, with cases in `tools/resume-position/` (`resume_vectors.json`, sections `place`,
`open` and `count`). They stand beside those of task 19 B rather than in its section `open`, whose every case each
client's tests of the badges already runs through an `open_at` that knows no kept place:

| Case | Given | Opens at |
|---|---|---|
| o5 | nothing unread, kept: anchor m40, offset -12 | m40 at -12 |
| o6 | nothing unread, kept: at the end | the end |
| o7 | 3 unread, kept m40 | the unread line |
| o8 | an unread mention, kept m40 (task 19 B) | the mention |
| o9 | kept m40, m40 deleted, m39 older | m39 at the same offset |
| o10 | kept m40, m40 deleted, nothing older | the end |
| o11 | kept m40, the history cleared | the end, nothing kept |

`place` (a pure function over the rows on the screen and the visible part): p1 the newest seen, "at the end"; p2 the
first message row half visible with its offset; p3 a day plate at the top, the first message under it; p4 a row taller
than the log; p5 an empty log, "at the end"; p6 Select, the place under it. `count` of the button: the badge's text, 1
to 1000.

Glue, on each client: leave a chat in the middle, open another, open it again: the same message at the same offset
(Android Robolectric with the two message lists; iOS an XCTest over a Realm of 200 messages, 1:1 and group; the
desktop an offscreen `ChatWidget` and a rebuilt form); the same after a restart of the store; a chat of 10 000
messages opens at a place 5 000 back without loading the history whole (iOS and the desktop count what they load).

### PARITY

| Id | Feature | Android | iOS | macOS | Windows | Linux |
|---|---|---|---|---|---|---|
| MSG-25 | A chat opens where it was left when nothing is unread, after a restart too; a button down to the latest messages with the count of those not seen (DESIGN-resume-position.md) | no | no | no | no | no |

It goes into `docs/PARITY.md` with the commit of the reference (the ids MSG-21 to MSG-23 are left to task 19).

### Order

The reference and its cases come first, in a commit of their own (`tools/resume-position`, with the check in the CI and
the MSG-25 row); the check names the tests of a client once its test files are all in the tree. Then one commit per
client, each with its row's mark, its string in four languages and its tests red on the code before: the desktop (the
new button, the anchor found by its time, §7), then Android, then iOS (coordinator, 04.12.2026).

## 9. Decisions (04.12.2026)

Decided by the lead on 04.12.2026; the owner may change them later. R1 is one switch in each client's store of the
place (on disk, or in memory for the session); R3 is the one function `count` of §8.

| | Question | Decided | Other way |
|---|---|---|---|
| R1 | Is the place kept after the app is closed | yes, on disk, as the first messenger of §1 | for the session only |
| R2 | Opening reads every message of the chat | yes, no change now; the kept place is what brings the person back | the first messenger of §1 reads only what was seen: a change of the unread count and of read receipts (packet 189) on every client, a task of its own |
| R3 | The count of the button down | the messages of others below, not seen yet | the unread count of the chat |
