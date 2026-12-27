# New reactions and unread mentions on the chat list (v1)

The owner's task 19, part B (03.12.2026), for every client, with two pictures of another messenger for reference: a
row with a small heart at its end for a new reaction, and a group row with an `@` next to its unread count.

> 5. Reactions: when someone reacts to my message in a personal chat or a group, the chat list shows a compact mark at
> the end of the row, without opening the chat. It looks unlike the unread count. Several new reactions are possible.
> It updates at once. A tap leads to the message that got the reaction. It goes once the reaction was seen. It holds
> after the app was closed, after a reconnect and after a history sync.
>
> 6. Mentions: when someone mentions me in a group (`@`), an `@` mark next to the unread count, both shown. A quick way
> to the message, and from one unread mention to the next, like the `@` button of [another messenger] in a chat. It
> goes once the mention was seen. It works in groups with many unread messages. A mention is found by the member's
> key, never by words or a name.
>
> Reactions, mentions and the count must sit together compactly, without clutter.

**Status:** accepted on 03.12.2026 with the decisions of §11; the clients follow it one by one (desktop, Android,
iOS), each with its PARITY rows. **Clients:** Android (`khandaq-android-trifa`), iOS
(`khandaq-ios`), the desktop (`khandaq-desktop`: macOS, Windows, Linux). PARITY rows MSG-23 and GRP-15 (§10).

| File | What |
|---|---|
| `docs/DESIGN-chatlist-badges.md` | this document |
| `tools/chatlist-badges/build_badge_vectors.py` | the reference implementation and the cases; writes the vectors, `--check` compares them |
| `tools/chatlist-badges/badge_vectors.json` | the cases the tests of the three clients read |

Where this document and the reference disagree, the reference and its vectors win and the document gets fixed.

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/` (the models under
`.../applications/sorm/`), iOS under `khandaq-ios/Antidote/` and objcTox under
`khandaq-ios/local_pod_repo/objcTox/Classes/`, the desktop under `khandaq-desktop/src/`. Line numbers are those of master
`c8c58336d`.

## 0. What the clients do today

- **Reactions** are one per person per message on every client (an add replaces, a remove clears): packet 188 between two
  people, `0x43` in a group, with the author of the reacted message in the group packet (`HelperMessageReaction.java:28-45`,
  `Private/Manager/Submanagers/OCTSubmanagerChatsImpl.m:1801-1875`, `model/air/airmessagemarks.cpp:739-776`). Each client
  already tells "someone else reacted to a message of ours" at receipt, and only notifies with it
  (`HelperMessageReaction.java:627, 966-967`; `OCTSubmanagerChatsImpl.m:2073, 2113`, `OCTSubmanagerGroupsImpl.m:4794`;
  `model/sessionchatlog.cpp:544-546`). Nothing keeps whether it was seen.
- **Delivery.** Between two people the sender keeps its pending reaction and sends its current state when the other
  comes online (Android and iOS on disk; the desktop in memory only, `widget/form/chatform.h:296-300`). In a group a
  reaction is broadcast once: no client queues it, and no history sync carries it (`HelperGroup.java:13156`,
  `Private/Manager/Groups/OCTNgcGroupHistSync.m:20-23`, `widget/widget.cpp:3847-3849`). A reaction to a message the
  device does not hold is dropped; the desktop drops one to any message not loaded in the open log
  (`model/sessionchatlog.cpp:471`, `widget/widget.cpp:3776-3780`).
- **Mentions** are found again each time a message is drawn (Android `GroupMentionHelper.java:419-470`, iOS
  `AirGroupModel.swift:840-857`) or kept in memory (the desktop, `model/groupmessagedispatcher.cpp:453-478`); Android
  and iOS fall back to matching the handle against our name when a key is missing. The desktop alone shows an `@` on
  the row (`widget/air/airlistview.cpp:1456-1464`), from a flag in memory set when the alert fired and dropped on opening
  the group or on a restart (`model/group.h:96`, `widget/widget.cpp:5256-5274`).
- **Unread** is per chat and goes when the chat is opened: `is_new` rows on Android, `lastReadDateInterval` on iOS, a
  kept counter on the desktop. No client knows which message was on the screen.
- **The row** already has a place for flags at the end of its second line: transit, the count, the pin (Android
  `res/layout/air_row.xml:112-167`, iOS `AirRowCell.swift:78-91`, the desktop `widget/air/airlistview.cpp:1420-1493`).
  Every client rebuilds the whole list on most events, so a mark must cost nothing per row.
- **A profile file** (PRF-01) is the Tox save alone on every client; only Android's encrypted backup (PRF-02) and its full
  export carry the database.

## 1. Words

- **Ours:** a message this device's profile wrote in this chat: between two people one we sent, in a group one under our
  key in this group (also one that came back to us through the group's history).
- **Their key:** a person's public key between two people; a member's key in this group in a group.
- **On the screen:** a conversation is on the screen as `design/DESIGN.md` ("Unread messages.", MSG-16) says: the app or
  its window in front and not minimised, hidden or covered whole; another screen over the conversation takes it off.
  A menu or a sheet over it does not.
- **Seen:** a message is seen when its row, with its reactions, has at least half of its height inside the visible part
  of the log while the conversation is on the screen; a row taller than the log needs half of the log's height
  (`is_seen` in the reference, cases `s1`-`s7`).

## 2. What counts

### 2.1 A new reaction

A **new reaction** is the reaction of someone else to a message of ours that this device holds, from the moment it comes
until that message is seen. Per message and person there is at most one, as on the wire.

1. It comes by any way the client takes a reaction: live, the resend of a person who was offline, a relay. A reaction
   the message already holds from that person (a copy of the packet, a resend after a reconnect or a restart) is no new
   one (`r8`).
2. Our own reaction never counts, nor a reaction to a message of someone else (`r2`).
3. A reaction taken back before it was seen goes; with the last one the mark goes (`r5`). One changed to another emoji
   is one new reaction, the new emoji (`r6`). After the message was seen, taking one back changes nothing (`r7`); a
   change to another emoji, or one taken back and given again, is new again (`r15`).
4. Several new reactions, on one message or on many, are each counted. The mark shows the emoji of the newest; a tap
   leads to the message, of those with new reactions, that stands first in the log (`r4`, `r11`).
5. It does not count from a key this device blocks, nor from a member whose messages are hidden here (GRP-09); blocking
   takes back what that key had (`r10`).
6. A reaction to a message this device does not hold counts nothing (`r9`). The desktop looks the message up in its
   history, not only among the messages loaded in the open log (§9).
7. Our message deleted, for us or for everyone, takes its new reactions with it (`r12`). Clearing the history, leaving
   the group and deleting the chat take them all (`r13`).
8. The reactions that messages held when the version with this rule came are not new (`r14`): nothing is backfilled.
9. Saved Messages never has one: nobody else reacts there.

### 2.2 An unread mention

An **unread mention** is a message of someone else in a group that lists **our key in this group** in its mention block
(`DESIGN-group-contacts-private-mentions.md` §3), from the moment it comes until it is seen.
Our key in this group is the one we have there now and, on Android and iOS, each key this profile had there
before a rejoin too (NGC gives a new key at every join, and the history sync hands the texts of before over
again): a message under any of them is ours (rule 3), and one that lists any of them, or replies to a message
under any of them (rule 2), names us. The desktop counts the key it has now only (PARITY GRP-15).

1. Only the key counts: an `@word` in the text, our name or our handle without our key in the block is no mention here
   (`m2`). The highlight of such a message stays as each client draws it today (Android and iOS still match a message
   without keys by our name for it); only the mark, the count and the jump go by key.
2. A reply to a message of ours counts as a mention, as in another messenger (`m5`; decision D2): it is found by the key
   of the quoted message's author that the reply head carries (MSG-18), never by the quoted words.
3. Our own message, a private message to us in the group (it is ours anyway, `DESIGN-group-contacts-private-mentions.md`
   §2), and a message of a blocked or hidden member are no mention (`m4`). Between two people nothing is a mention
   (`m9`).
4. It comes by any way: live, from a relay, from the group's history sync; one message counts once, in its place in the
   log (`m6`, `m11`).
5. An edit that takes our key out takes the mention back; one that puts it into a message not seen yet makes one; one
   into a message already seen does not (`m7`). A deletion takes it (`m8`).
6. Several are counted; the first in the log leads (`m3`, `m11`). One message can hold both a mention and new
   reactions, and being seen clears both (`m10`).
7. A muted group counts them as any other: muting stops sounds and notifications, not the list (`f8`).
8. Messages stored before this version count nothing.

### 2.3 What makes them go

Being seen (§1); the Mark all as read of the jump button (§5), each for its own kind (`r16`, `r17`); the message going;
the history cleared, the group left, the chat deleted; a key blocked. Opening the chat alone does not: the unread count
goes on opening as today, and an `@` with no count after it is normal (`f4`).

## 3. The row

At the end of the second line of the row, in the flags it already has, from the start edge to the end edge
(`flags()` in the reference, `f1`-`f9`):

**transit, new reaction, `@`, unread count, pin**

- **The count** stays as it is: `ink` ground, `on-ink` digits, `caption` 600, height `badge` (20), radius `round`, "99+"
  above 99, in the digits of the app's language.
- **`@`** is the flag the design system has drawn since stage 1 (`kq-at-flag`, `design/system/site/system.css:1400-1410`)
  and the desktop paints (`widget/air/airlistview.cpp:1456-1464`): a ring of `strong` (1.5) in `ink`, `badge` by `badge`,
  no fill, `@` in `ink`, `caption` 600. It stands right next to the count, before it, and alone when there is no count.
  It carries no number.
- **A new reaction** is a disc of `badge` by `badge` on `bubble-own`, the tint that says "ours" (design/DESIGN.md,
  Colour), with the emoji of the newest new reaction in its middle at the `caption` size. It carries no number. A filled
  count, an outlined `@` and a tinted disc with a picture are three shapes, so none is taken for another, on `surface`
  and on `selected`, in both themes. No red: `danger` keeps its one meaning (a heart is red only because the emoji is).
- **The pin** shows only where none of the three stands (`f6`, `f7`); messages in transit do not hide it (`f9`). Android
  and the desktop do that for the count today; iOS moves its pin from the start of the flags to their end (decision D7).
- Gaps between the flags are `space-6`, as today. In a right-to-left layout the flags mirror: the count stays at the end
  edge, the `@` next to it on the inner side. The desktop's compact list keeps the order on its top line.
- **Spoken** (TalkBack, VoiceOver, the desktop's `spokenRow`): after the unread part of the row's text, "new reactions:
  N" and "mentions of you: N", the numbers counted as in §2 (strings in §7).
- A muted chat shows the same marks (`f8`); this contract adds no look of its own for it. Since the redesign v2 (C02)
  Android and iOS draw the kit's bell off (`bell-off`, `icon-small` in `ink-2`) after the preview, before the marks,
  while the chat is muted (`muted_until`, docs/SOUNDS.md rule 11), and TalkBack and VoiceOver say "muted"
  (`air_row_muted`) right after the pinned word; it is not one of the flags and changes none of them. iOS reads the
  mute again when it changes or runs out (`chatNotificationsDidChange`). The desktop draws none yet.

The design system page (`design/system/site/system.js`, `index.html`) gets the reaction disc and this order in the
commit that brings the first client.

## 4. Opening a chat from its row

Decision D1. A tap on the row (a click, Enter on the desktop) opens the conversation at:

1. the unread line, when there are unread messages, as today (MSG-16, case j); the jump buttons (§5) lead on;
2. otherwise the first unread mention in the log;
3. otherwise the first message in the log with a new reaction;
4. otherwise the end, as today (`open_at()`, `o1`-`o4`).

The message reached in 2 or 3 comes to the middle and takes the light of a found message (design/DESIGN.md, "The light":
the selected fill for 1.2 s, standing still with reduced motion), and is then seen as soon as it is on the screen. The
row is one target on every client: on the phones a 20 pt mark is too small for a touch of its own, and on the desktop
the end of a row under the pointer holds its two actions (favourite and menu), which cover the marks (changed on
03.12.2026 while building the desktop).

## 5. In the conversation: the jump buttons

- While a chat has unread mentions, a round **`@` button** stands at the end edge above the field; while it has new
  reactions, a **reaction button** with the newest emoji stands above that. Under them stands the client's own button to
  the end of the log where it has one (Android, iOS); the desktop has none, so its two stand at the bottom of the log,
  as its back chevron does (`chatlog/chatwidget.cpp:395-455`). They take the look of that button on each client.
- Each carries the count of its kind as the unread count is drawn (20, `ink`, "99+"), over its top end corner.
- A tap brings the first unread mention (the first message with new reactions) in the log to the middle and lights it,
  as a tap on a quote does; once it is seen it leaves the count, and the next tap goes to the next one. The way back of
  a quote jump (the return stack of iOS, the back chevron of the desktop) is not involved.
- A long press (phones) or a right click (desktop) offers one action, **Mark all as read**, which clears that kind for
  the chat (decision D4).
- The buttons hide in Select and in a log that shows what a search found or the files alone. They work offline as
  well, from what the device holds.
- Spoken: "Next mention, N" and "Next reaction, N".

## 6. Kept where, and for how long

- **Per device.** Khandaq has no account and no server: each device is its own profile with its own key, and nothing
  carries what one device saw to another. Two devices of one person (two profiles) each count what reaches them and
  clear what is seen on them. Nothing here pretends otherwise; the clients say nothing about other devices.
- **What is kept:** an entry per new reaction (the chat, the message, the key, the emoji, when it came) and per unread
  mention (the chat, the message, when it came), with the history of this device: Android's database, iOS's Realm, the
  desktop's history database (not its LocalStore, which keeps the marks of 500 entries only). An entry is written where
  the client stores the reaction or the message it belongs to, whatever brought it, and goes in the same transaction as
  whatever clears it (§2.3).
- **A summary per chat** (counts, the emoji of the newest reaction, the first target of each kind) lives in memory. It is
  read back at the start with one query per kind and changed with every entry written or gone.
- **A restart, a reconnect, a history sync** change nothing in this: the entries are on disk, and what comes later goes
  through the same rules (`r8`, `m6`).
- **A profile restored from its file** (PRF-01) on another device has no history, so no marks; the group history sync
  then brings recent messages, and the mentions among them are unread mentions there, as those messages are unread
  there today. Android's encrypted backup (PRF-02) and its full export carry the database, so the marks come back with
  them as they were.

## 7. Strings

The same words on every client, in its own way of keeping them (Android `strings_air.xml`, iOS `Localizable.strings`,
the desktop `AirStrings` and `translations/*.ts`). The counts follow the form "unread: N" the row already uses, so no
plural rules are needed.

| What | en | ru | ar | zh |
|---|---|---|---|---|
| row, spoken | new reactions: %d | новых реакций: %d | تفاعلات جديدة: %d | 新的表情回应：%d |
| row, spoken | mentions of you: %d | упоминаний вас: %d | إشارات إليك: %d | 提到你：%d |
| `@` button | Next mention, %d | Следующее упоминание, %d | الإشارة التالية، %d | 下一个提及，%d |
| reaction button | Next reaction, %d | Следующая реакция, %d | التفاعل التالي، %d | 下一个表情回应，%d |
| menu of a button | Mark all as read | Отметить все как прочитанные | تعليم الكل كمقروء | 全部标为已读 |

## 8. Performance

- **A row costs nothing more:** drawing a row reads the summary of its chat from memory; no query, no message read, no
  parse of a mention block. Each client has a test that counts the reads of its store while the list is built.
- **An event** (a message, a reaction, a seen message) costs one indexed write and a change of one summary; the list
  repaints through its usual diff, so only that row changes. A reaction to an older message now repaints its row, where
  today it repaints nothing.
- **The start** costs one query per kind over the index of the entries, never a pass over the messages.
- **Seen** is worked out only for rows on the screen that hold an entry (a set lookup per row), and written in one batch
  at most every 250 ms and when the conversation goes off the screen.
- **A large group:** a test of each client with 10 000 messages and 500 unread mentions: the summary comes from the
  entries alone, and the first jump goes to the oldest mention by its id, loading what the client loads for a quote jump
  (Android has the whole log already; iOS widens its window to the message; the desktop loads from the index of the
  message).

## 9. Tests on every client, from one set of vectors

`tools/chatlist-badges/badge_vectors.json`, written and checked by `build_badge_vectors.py` (and run by CI next to the
other vectors in `.github/workflows/security-checks.yml`):

| Section | The pure function | Cases |
|---|---|---|
| `chat` | events over a chat's messages, giving the new reactions (count, messages, newest emoji, target) and unread mentions (count, target) | r1-r17, m1-m11 |
| `seen` | the place of a row and of the log, on the screen or not, giving seen or not | s1-s7 |
| `flags` | counts, pinned, muted, giving the flags of the row in order | f1-f9 |
| `open` | the row, giving where the chat opens | o1-o4 |
| `count` | a count, giving its text before the digits of the language | 1 to 1000 |

Each client reads the file from the repository as it reads the others (Android a relative path, iOS `#filePath`, the
desktop a CMake define) and runs every case through its own code, not through a copy of the reference. `glue` names the
tests that hold each client to what lies round the functions (the store, the row, the buttons); the reference checks
that each named test exists. The pictures: iOS snapshots of the row and the buttons (light, dark, right to left,
Arabic); the desktop's offscreen renders; Android's Robolectric renders with native graphics, labelled as not a device.

What each client changes:

- **Android:** a table of entries in the database (a version step), written in `HelperMessageReaction`
  (`handleIncomingFriendReaction`, `handleIncomingGroupReaction`) and where group messages are stored (live
  `HelperGroup.java:6659-6714`, sync `:7306`); the summary next to `ChatListUiHelper`; `AirModel.Entry` and
  `AirAdapter` for the flags; seen from the message lists' scroll; the jump buttons over `ReplyTargetJump`; a chat id and
  a message id passed to the conversation for §4.
- **iOS:** a Realm object for the entries (schema 49), written from objcTox where reactions and group messages are
  stored, with the mention block read there (it is parsed in Swift only today); the summary next to `ChatListContent`;
  `AirEntry` (fields with defaults), `AirRowCell`, and `ChatListCell` of the iPad; seen from the visible cells; the jump
  buttons over the pattern of the pinned message and `ChatSearchStepper`; §4 through `GlobalSearchScrollTarget`.
- **The desktop:** a table of entries in the history database (schema 17); reactions to messages not loaded resolved
  through the history (persons by the msgV3 index, groups by the wire ids of our messages, kept in the history from
  then on); the `@` of `Air::Entry` from the summary instead of the volatile flag, and the reaction disc in
  `AirListView::paintFlags`; seen from the rendered window of `ChatWidget`; the two buttons; §4 through
  `Widget::openAirEntry`.

## 10. PARITY

Two rows, changed by each client's commit:

| Id | Feature |
|---|---|
| MSG-23 | New reactions to our messages on the chat list: a mark at the end of the row until the message is seen, a tap to it, a button from one to the next in the chat (DESIGN-chatlist-badges.md) |
| GRP-15 | Unread mentions of us in a group, by our key: `@` next to the unread count until the message is seen, a tap to it, a button from one to the next in the chat (DESIGN-chatlist-badges.md) |

## 11. Decisions (taken on 03.12.2026)

The proposed way was taken for each, D5 with an addendum (below).

| | Question | Taken | Other way |
|---|---|---|---|
| D1 | Where a tap on a row with unread messages and a mark opens | the unread line, as today; the jump buttons lead on (§4) | the first mark's message, skipping the unread line |
| D2 | A reply to our message counts as a mention | yes, as another messenger does; it is found by key (MSG-18) | `@` only |
| D3 | The reaction mark | the newest emoji on `bubble-own` | one fixed heart glyph for every emoji |
| D4 | Mark all as read on a long press or right click of a jump button | yes | no menu |
| D5 | Group reactions made while the device was offline (lost today on every client, §0) | the marks first, with the limit stated in the PARITY rows; then, in this task, an addendum to this contract (with its vectors, agreed before code) that carries the reactions of a group through its existing history sync, so that an older client ignores them and nothing breaks for it | a task of its own |
| D6 | The desktop resolves reactions to messages not loaded (lost today) | in this task, a desktop commit of its own before the marks, with a test that fails on the old code | later |
| D7 | iOS moves its pin to the end of the flags, hidden under a mark | yes, one rule for three clients | iOS keeps its pin at the start, shown with a mark |

## 12. Not in this task

- The desktop's pending reactions to a person kept in memory only (lost when the sender restarts): the sender's side,
  not the list. Reactions of a group sent while a member is offline come with the D5 addendum (§11).
- A notification of a reaction that opens the reacted message (today it opens the chat).
- The count of the app icon, the dock and the tab: they count unread messages as today.
- A look for muted chats (the bell off of Android and iOS in the redesign v2, §3, is not a flag of this contract).
