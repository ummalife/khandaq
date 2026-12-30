# Topics inside a group (v1)

Inbox #126 (testers' ideas, 01.12.2026; taken by the owner on 03.12.2026, last in the queue): several sections inside
one group, as the topics of a Telegram group, each its own conversation. The owner: topics are wanted; first a note on
how they fit the model of groups and the clients, then the work.

**Status:** the model is decided (§4, §11: way A, 04.12.2026). Its exact bytes and the shared vectors
(`tools/topics/`) are §12 (24.12.2026), before any client code, as the album tag did (DESIGN-media-albums.md); the
clients start after the chat list badges of task 19 B (DESIGN-chatlist-badges.md), whose marks a topic carries.
**Clients:** Android (`khandaq-android-trifa`), iOS (`khandaq-ios`), the desktop (`khandaq-desktop`: macOS, Windows,
Linux). **PARITY:** GRP-16 (§10).

**A word first.** In code "topic" is taken: the NGC topic (`tox_group_set_topic`) is what every client shows as the
group's name. Here a **topic** is a section of a group, as people say it and as Telegram calls it; in code it is a
`forum topic` (`ForumTopic`, `forum_topic`), never `topic` alone.

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/` (models under
`.../applications/sorm/`), iOS under `khandaq-ios/Antidote/` and objcTox under
`khandaq-ios/local_pod_repo/objcTox/Classes/`, the desktop under `khandaq-desktop/src/`. Line numbers are those of
master `d3dd3f2d9`.

## 0. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| A group is | one `GroupDB` row by its group id (`sorm/GroupDB.java:20-61`), one chat `g:` + id (`AirRepository.java:1117-1176`) | one `OCTChat` with `isGroup` (`OCTChat.h:19-74`) | one form by `GroupId` (`widget/widget.cpp:2398`, `:6884`), one row `c:` + id (`model/air/airsource.cpp:120-123`) |
| A text goes as | a plain NGC message, `tox_group_send_message` (`HelperGroup.java:1908-1990`), kept with its 4-byte id (`sorm/GroupMessage.java:21-135`, no field for a section) | the same (`OCTSubmanagerGroupsImpl.m:1249-1417`), kept in Realm, schema 48 (`OCTRealmManager.m:28`) | the same (`core/core.cpp:2010-2052`), kept in the history tables by the chat, schema 16 (`persistence/db/upgrades/dbupgrader.cpp:32`) |
| Fields inside the text | the reply head `[KQ|…]…[KQ/end]`, the mention block `[KQ|m|…][KQ/m]`, the forward line (`MessageReplyHelper.java:12-14`, `GroupMentionHelper.java:66`) | the same (`MessageReplyHelper.swift:10-13`, `GroupMentionHelper.swift:25`) | the same (`model/air/airmodel.h:883-887`, `model/air/airmention.h:31-38`, `model/air/airforward.h:27-46`) |
| Unknown markup | a text opening with `[KQ|` that is no reply and no mention shows what follows the first `[KQ/end]`, else the first `]` (`MessageReplyHelper.java:151-190`); mentions are read after it (`GroupMentionHelper.java:66-90`) | the same (`MessageReplyHelper.swift:194-212`, `GroupMentionHelper.swift:25-60`) | the same (`model/air/airmodel.cpp:1607-1627`, mentions after it `:1651-1666`) |
| Fields outside the text | edit, delete, reaction, leave, a file's reply (`0x41` to `0x45`); the album tag in the 32-byte file id | the same | the same |
| Name, mute, unread, pins, drafts | all by the group's id | the same | the same |
| Threads, channels, sub-chats | none | none (a filtered feed exists for a member's private messages, `GroupPeerPrivateController.swift:88-95`) | none |

**History sync** gives a member who comes back the texts (`0x02`) and files (`0x03`) of a recent window only (Android:
130 minutes, `TRIFAGlobals.java:104`): whatever a group must know for longer has to come again some other way.
**Roles** (founder, moderator, member, observer) are toxcore's shared state, which every member reads for every peer.

## 1. What the others do

- **Telegram:** an admin turns Topics on in a group. The group then opens on a list of topics, each with a title and an
  icon, its own unread count, mentions and notifications; General holds what was there before. Admins (or members, by
  a permission) create topics, and can close, reopen, pin and hide them. On the wire a topic is a thread: its id is the
  id of the message that opened it, and every message in it carries that id beside its reply
  ([threads](https://core.telegram.org/api/threads), [forum](https://core.telegram.org/api/forum)). The server keeps the
  list of topics for everyone.
- **WhatsApp:** no topics in a group; a Community gathers several groups under one name and an announcement group:
  a group of groups.
- **Signal:** nothing of the kind.

## 2. What a topic needs, whatever the wire

1. **A mark on every message** that says its topic, and that survives what a message goes through: the group, history
   sync, signed history (`0x02` of version 2), an edit (`0x41`), a forward, a file and an album.
2. **The list of topics** (id, title, icon, open or closed), known to every member, the one who joins a year later too,
   when nobody's history reaches that far back, and only as the founder and the moderators made it.
3. **What an older client shows**, readable, without a member of the group losing a message.
4. **The clients:** a list of topics; a conversation per topic with its unread line, its kept place
   (DESIGN-resume-position.md), its badges (DESIGN-chatlist-badges.md), its mute, pins and draft; the group's row in the
   list; notifications and the push preview with the topic's title; Forward into a topic (DESIGN-forward-multi.md §8).

## 3. The ways

### A. A mark in each message of one group (decided)

One NGC group, as today. A message of a topic opens with a block of its own:

```
[KQ|t|<forum topic id: 16 lowercase hex>]<the message as it is written today>
```

before the reply head, the mention block, the forward line and the words; a message of General has none. The id is 8
random bytes made by whoever opens the topic.

- **Opening, renaming, closing, reopening** a topic is a group text: `[KQ|tc|<id>|<op>|<at>|<icon>|<title>]` (§12.3:
  `at` is when it was made) and on the next line a sentence for older clients in the writer's language ("New topic:
  «Lessons»"). `op` is `new`, `edit`, `close` or `open`, `icon` one emoji or empty, `title` up to 128 bytes of UTF-8
  in base64url (so `]` and `|` in a title break nothing). Being a text, it travels by history sync and signed history
  like any message.
- **A file in a topic:** the topic goes into the 32-byte file id, as the album tag does (DESIGN-media-albums.md §2.1),
  so it travels wherever the file does, history sync included. A file alone takes a tag of its own (`4B 51 54 01`,
  "KQT", then the topic id, then random bytes); an album item keeps the album tag and carries the topic id in the
  first 8 of its 16 random bytes, with flags bit 2 set (§12.4: bit 1 has been a forwarded album's since 15.12.2026, and
  older readers ignore bits 2 to 7). An album's caption is a text with the block.
- **The list for a member who joins later:** each founder or moderator online sends a member who joins the state of
  its topics, 5 to 11 s after the join, and the topics themselves to whoever asks for them and to an observer, as
  private custom packets `02 71` (topic id, open or closed, icon, title, when and by whom it was opened; §12.6,
  §12.7). A member takes `02 71` only from a peer whose role is founder or moderator now, and an `op` text only from
  an author who is founder or moderator (a live peer by its key, a message of history sync only when signed history
  confirms its author). A topic event of anyone else does nothing and shows as that member's words.
- **A message of a topic not known yet** (no event, no `02 71`, no moderator online) stands in a topic "Unnamed" with
  the tone of its id, until its title comes.

**What an older client shows** (every client since the unknown-markup rule of 12.11.2026, design/DESIGN.md "Unknown
markup", read on master):

| A message of a topic | Android, iOS, the desktop as they are |
|---|---|
| plain words | the words, in the one feed |
| with a mention | the words; the phones still draw the mention (they read the block after the unknown markup), the desktop shows the words without it |
| a reply | the words without the quote: the unknown rule cuts at the reply's `[KQ/end]` |
| a forward | the forward line and the words |
| a file, an album | the file as a file, the album as an album, in the one feed |
| a topic event | the sentence ("New topic: «Lessons»") as a text of its writer |
| `02 71` | nothing (an unknown packet is dropped) |

Clients older than that rule, and other Tox clients (qTox, TRIfA, aTox), show `[KQ|t|…]` in front of the words, as
they show the reply head and the mention block today. Nobody loses a message; whoever has no topics reads one feed.

**Cost:** one group, so no new connections; about 24 bytes of 1372 per message; a field per message in each client's
store (Android a column, a version step; iOS Realm 58; the desktop schema 17); history sync and signed history carry
the block in the text without a change; per join, a state of 43 bytes from each manager online, and the topics only
to whoever asks for them (§12.7).

### B. A group per topic

Each topic is an NGC group of its own; the main group sends the list of their keys (a custom packet, as `0x71`).

- **Old clients:** a topic is a group like any other, once the member has joined it: everything works there, nothing
  is lost. This is its one strength.
- **Cost:** every topic is its own set of connections, DHT announcements and history sync, so N topics cost about N
  groups of work in the background (PWR-01) and N reconnects after every network change.
- **Roles and removal do not carry:** a member removed or muted in the main group stays in every topic until removed
  there; a moderator must be made moderator in each, by its founder (the one who created that group).
- **Joining:** an invite-only group needs an invitation to every topic, from a contact online (GRP-01, GRP-10); a
  password is per group.
- **Counts and lists:** members, "online" and the dossier per topic, not per group.

### C. Telegram's thread: a topic as the replies to its first message (rejected)

Every message of a topic would be a reply to the message that opened it. An older client would show a quote of the
topic's title over each message. Rejected: a reply inside a topic needs two targets and the reply head carries one;
a member who joins after the history window cannot place a reply whose target it never got; and each message would
carry a quote of 100 bytes and more.

## 4. The choice

| | A: a mark in each message | B: a group per topic |
|---|---|---|
| Old clients | one feed; a reply loses its quote; other Tox clients see a raw block | a full group each, once joined |
| Background work | as today | about N groups |
| Roles, removal, mutes | the group's, for every topic | per topic, by hand |
| Joining | nothing new | an invitation per topic in an invite-only group |
| Protocol | a text block, a file id tag, an album flag, packet `02 71`, a push field | a packet with the keys |
| Client work | a field per message, a list of topics, keys per topic | a list of groups under a group, membership kept in step |

Decided: **A** (04.12.2026). It keeps a group one group, which is what toxcore does well, and what an old client loses is the
quote of a reply in a topic, never a message. B is right only if old clients must have the full topic.

## 5. The clients, for A

- **A group with at least one topic opens on its list of topics** (T4): General first, then the topics by their latest
  message, each row with its icon (the emoji, or the first letter in the tone of its id on `sunken`), title, the last
  message with its author, time, and the flags of task 19 B (count, `@`, reaction). A closed topic shows a lock. A
  switch in the header, Show as messages, shows the group as one feed (Telegram's "View as messages"), every message
  with its topic's title over it.
- **A topic** is a conversation: its unread line, kept place, badges, pins, draft and search by its key
  (`g:<id>#<forum topic id>`, `c:<id>#…`); General's key is the group's key of today, so nothing kept today moves.
- **The group's row** in the list: the last message of any topic, with "Topic › Author: words"; the count, `@` and
  reaction of all topics together.
- **Opening a topic** (founder and moderators, T2): "New topic" in the list's header: a title (up to 128 bytes) and an
  icon chosen from the emoji; Rename, Close and Reopen in a topic's menu. A closed topic shows the bar of a read-only
  group in place of the field to members ("The topic is closed"); founder and moderators still write. Nothing on the
  network stops a message into a closed topic: one that comes is shown.
- **Notifications:** the group's mute mutes every topic; each topic has its own mute on this device; a mention gets
  through as today. A notification's title is "Group › Topic"; the push preview gets an optional field with the topic's
  title (receivers ignore a field they do not know, docs/PUSH_PREVIEWS.md).
- **Desktop:** the list of topics in the column of the conversation, a click opens the topic with a back chevron to
  the list; in a window with room for both, the list stands beside the log.
- **Not in the first version:** deleting a topic with its messages (it would be a delete for everyone of each message),
  moving a message between topics, pinning topics, members opening topics.

## 6. Edge cases (A)

- **An edit** (`0x41`) carries the whole text again, block included; a reader keeps the message in the topic it came
  in, whatever the block of the edit says.
- **A reply** is always in the topic of what it quotes; the composer of a topic writes its block.
- **A private message** to a member in the group feed has no topic: it stands in the private conversation and General.
- **The NGC topic** (the group's name) is untouched.
- **Clearing the history** clears every topic; **leaving** leaves them all.
- **Limits:** 100 topics per group (the list, and the packets of a join); a title of 1 to 128 bytes; one emoji, of
  at most 64 bytes (§12.3, §12.5).
- **Two moderators open a topic at once:** two ids, two topics; nothing merges them.
- **A moderator who loses the role:** the topics stay; later events of theirs do nothing.

## 7. Strings (A)

| What | en | ru | ar | zh-Hans |
|---|---|---|---|---|
| the list | Topics | Темы | المواضيع | 话题 |
| the topic without a mark | General | Общее | عام | 综合 |
| create | New topic | Новая тема | موضوع جديد | 新话题 |
| the event for older clients, and its service line | New topic: «%1» | Новая тема: «%1» | موضوع جديد: «%1» | 新话题：「%1」 |
| | Topic renamed: «%1» | Тема переименована: «%1» | تمت إعادة تسمية الموضوع: «%1» | 话题已重命名：「%1」 |
| | Topic closed: «%1» | Тема закрыта: «%1» | تم إغلاق الموضوع: «%1» | 话题已关闭：「%1」 |
| | Topic reopened: «%1» | Тема снова открыта: «%1» | تمت إعادة فتح الموضوع: «%1» | 话题已重新开启：「%1」 |
| the bar of a closed topic | The topic is closed | Тема закрыта | الموضوع مغلق | 话题已关闭 |
| a topic whose title has not come | Unnamed topic | Тема без названия | موضوع بلا اسم | 未命名话题 |
| the switch of the header | Show as messages | Показать как сообщения | عرض كرسائل | 以消息形式显示 |

## 8. Tests (A, with the addendum)

`tools/topics/build_topic_vectors.py` and `topic_vectors.json`: the block written and read (with a reply, mentions, a
forward line, in that order; an id of the wrong length; a block that is not first), the event text (each `op`, a title
with `]`, `|` and Arabic, a title too long), the file id tag and the album flag (an old reader's view of each), `0x71`
(the bytes, a wrong length, from a member who is not a moderator), which topic a message stands in (a reply, an edit, an
unknown id), and what an older reader shows (the table of §3, run through each client's reader of today). Glue: a
history sync between two profiles keeps the topics; a join gets the list from a moderator; the list's row, the topic's
keys of unread and mute. The groups of the vectors are listed in §12.14.

## 9. Order (A)

The addendum with the bytes and the vectors, agreed before code (§12, 24.12.2026); then per client, in one commit
each: reading (a message stands in its topic, the list of topics, the group's row), then writing (the composer, New
topic for the founder and moderators, `02 71`), then notifications and the push field. Android first, then iOS,
then the desktop (docs/PARITY.md GRP-16).

## 10. PARITY

| Id | Feature | Android | iOS | macOS | Windows | Linux |
|---|---|---|---|---|---|---|
| GRP-16 | Topics inside a group: a list of topics, each its own conversation with its unread, badges, mute and kept place; the founder and moderators open, rename and close them; an older client reads one feed (DESIGN-group-topics.md) | no | no | no | no | no |

It is in `docs/PARITY.md` since the contract of §12 (24.12.2026), `no` in every column until a client has it.

## 11. Decisions (04.12.2026)

Decided by the lead on 04.12.2026; the owner may change them later. T2 is one check (`mayManageForumTopics`: the
founder or a moderator) on the sending side and on the receiving side of each client; T4 is the screen a group with
topics opens on. T1 and T3 are the protocol: a change of them after the clients ship is a new version of the wire.

| | Question | Decided | Other way |
|---|---|---|---|
| T1 | The model | A: one group, a mark in each message | B: a group per topic (full topics on old clients; N times the background work, roles and invitations per topic) |
| T2 | Who opens, renames and closes topics | only the founder and the moderators | every member (honoured by honest clients only: anyone could flood the list) |
| T3 | What older clients show (§3): one feed, a reply in a topic without its quote, a raw block in other Tox clients | accepted | then only B |
| T4 | A group with topics opens on | its list of topics, with the switch Show as messages | General, with the topics in a strip over the log |

## 12. The addendum: the bytes (24.12.2026)

The wire of way A, before any client code (§9), checked against the moderation of task 51 (docs/GROUP-MODERATION.md,
version 1). The reference and the cases are `tools/topics/build_topic_vectors.py`, the vectors
`tools/topics/topic_vectors.json`, which the tests of every client read. Where this section and the vectors disagree,
the vectors win and this section gets fixed. Where this section and §3 to §6 differ, this section holds. It changes
three things of §3 (decided on 24.12.2026):

| §3 said | Here | Why |
|---|---|---|
| an album item of a topic sets flags bit 1 | bit 2 (12.4) | bit 1 has been a forwarded album's since 15.12.2026 (docs/DESIGN-forward-multi.md 5.1); a forwarded file and a circle carry the topic too |
| each founder and moderator sends every topic to a member who joins | a state of 43 bytes, and the topics only to whoever asks for them, and to an observer (12.7) | the moderation of task 51 travels so (its Q6): every topic from every manager at every join is up to 100 x 269 bytes per manager, again after each reconnect |
| `[KQ|tc|<id>|<op>|<icon>|<title>]` | a time `at` after `op` (12.3) | NGC gives a message no time of its writer, so two devices could not agree which of two changes is newer |

### 12.1 Words

- A **topic id** is 8 bytes, never all zero, made at random by whoever opens the topic, and written in a text as 16
  lowercase hex digits. General has none.
- A **manager** is what docs/GROUP-MODERATION.md calls one: the founder or a moderator of the group, by the role that
  toxcore gives at that moment (`tox_group_peer_get_role`, `tox_group_self_get_role`). A peer whose role toxcore does
  not know yet is none, and a role kept for a key (docs/MEMBERS.md) makes nobody a manager here.
- A **message of the group** is one of the group's log, not a private message, and a member's **key** is their key
  in the group (`tox_group_peer_get_public_key`), as docs/GROUP-MODERATION.md says them.
- **Held**: the topics that this device keeps for the group (12.5).
- **now**: this device's clock, in Unix seconds.

### 12.2 The block of a message

1. **The block** is `[KQ|t|`, the topic id, `]` and a line feed (U+000A): 24 bytes of ASCII.

   ```
   [KQ|t|91afa260d5159acd]
   <the message as it is written today>
   ```
2. **Who writes it.** Every message of the group in a topic opens with the block, before all that it carries today:
   the head of a reply, the mention block, the header lines of a forward, the words. That is a text, a reply, a text
   with mentions, a forward's text, the caption of a photo or of an album, the line of a forwarded file, and the
   notice of a large file (docs/LARGE-FILES.md section 3).
   - Each message of a text cut in parts opens with it: it is not part of the head of docs/LONG-TEXTS.md, which stays
     in the first message only.
   - Every edit of such a text carries it again, as `0x41` carries the whole text.
   - A forward writes the block of the topic that it goes into, never the one of the message that it forwards.
   - The notice of a large file opens with the block of the topic its file stands in (rule 14), and the
     `noticeHash` of its BEGIN is over the notice as it goes, the block with it. A notice made again for a BEGIN,
     one whose notice the device did not keep (after a restart), is made with the block of the topic that the id
     of its file names.
   - Nothing else writes it: a message of General, a private message, an event (12.3), a text outside a group.
3. **Room.** Its 24 bytes count against the 1372 bytes of a message of the group and the 1300 of an edit.
4. **Reading.** A text is of a topic when it starts with `[KQ|t|`, then exactly 16 characters of `0123456789abcdef`,
   not all `0`, then `]`.
   - The block is those 23 characters and the line feed right after them, when one is there.
   - The rest is the message as today, read by the rules of today: reply, mentions, forward, unknown markup. A rest
     that is empty shows the sentence for markup with nothing after it (design/DESIGN.md "Unknown markup").
   - Anything else is no block, and the text is read whole, as today: an id in capitals, of 15 or 17 digits or all
     zero, and a block that is not at the very start, after a reply head too.
5. The block is part of the text: history sync carries it, and the signatures of a text (`02 51` and `02 02`,
   DESIGN-ngc-signed-history-sync.md section 11) cover it. It is never shown, copied, quoted or searched, nor put into
   the list of chats, a notification or the `b` of a push preview.

### 12.3 The event

6. **An event** is a text of the group:

   ```
   [KQ|tc|<id>|<op>|<at>|<icon>|<title64>]
   <the sentence>
   ```
   - `id`: as in the block.
   - `op`: `new`, `edit`, `close` or `open`, in small letters.
   - `at`: when it was made, in Unix seconds: 1 to 20 ASCII digits, the first not `0`, below 2^64. Rule 20 says what
     the writer puts.
   - `icon`, for `new` and `edit`: empty, or the icon itself, at most 64 bytes in UTF-8. Its code points are neither a
     control character (Cc) nor U+FFFD, at least one of them is U+0080 or above, and each one below U+0080 is `#`,
     `*` or `0` to `9` (a keycap). So no `|`, `]` or `[KQ/end]` can be in it.
   - `title64`, for `new` and `edit`: the title in base64url without padding (RFC 4648 section 5), canonical: the
     characters that its bytes encode to, and no others. The title is 1 to 128 bytes of valid UTF-8 with no control
     character (Cc).
   - For `close` and `open`, `icon` and `title64` are empty.
   - The sentence is the line of §7 for its `op`, in the writer's language, or in English from a writer in a language
     other than the four of §7 (docs/APP-LANGUAGES.md, decision 5). It holds the title that the writer holds, for
     `close` and `open` too (with none, its words for Unnamed topic), with `[KQ/end]` taken out of the title until
     none is left.
7. **Reading.** A text is an event when it starts with `[KQ|tc|` and what stands between its `[KQ|` and its first
   `]` is 6 fields split by `|`, each as rule 6 says. What follows the `]` is not read. Any other text that starts
   with `[KQ|tc|` is no event, and a text that opens with a block is never one.
8. **Where it stands.** An event writes no block: it stands in the topic that it names, taken or not (12.8). An event of
   a member hidden here (docs/DESIGN-group-mentions-hidden.md) in a group with no topics here stands in General, as
   every message of theirs there (rule 33), and is taken or not all the same (rule 9).
9. **Taking it** (T2): an event is taken only when all of these hold, checked in this order:
   - it reads (rule 7), and it is a message of the group;
   - it is the first text of its message, never the text of an edit (`0x41`);
   - live: toxcore gives its sender the role founder or moderator at that moment;
   - from the history: its row names its author, so it is not one of the rows that name nobody
     (DESIGN-ngc-signed-history-sync.md section 13, rule 1), and toxcore gives that author the role founder or
     moderator at that moment, which needs the author online in the group now;
   - its `at` is at most `now + 300`, compared unsigned.

   A device reads an event when its message comes, and again when a row of the history that holds it comes to name its
   author; our own as toxcore takes its text to send, by the role it gives us then (rule 55). To take one twice changes
   nothing (rule 18). Rows stored before the update that brought topics are not read again for their events: the topics
   come from a manager online (12.13, rule 21). A member hidden here is read as any other: their event is taken by these
   checks alone, wherever it stands (rule 8).
10. **What a reader shows.** An event taken is a service line in the reader's language (§7), with the title that it
    carries (`new`, `edit`) or the title held (`close`, `open`; Unnamed topic with none). An event not taken shows as
    its writer's words: the sentence, as an older client shows it.
11. An event takes no edit: an `0x41` that names its message is dropped. No edit makes an event either: an `0x41`
    whose new words read as an event (rule 7) is dropped, and its message stays as it was. A client offers no edit of
    a message that reads as an event, taken or not, and sends no edit whose new words read as one. To delete its
    message (its writer, or a manager by docs/GROUP-MODERATION.md) takes the line away and leaves what the event did.
    A purge does the same.

### 12.4 The files

12. **A file alone** in a topic (a photo, a video, a voice note, a file) takes the topic tag as its id, where
    DESIGN-media-albums.md 2.2 puts the id of a file:

    | offset | size | field |
    |---|---|---|
    | 0 | 3 | magic `4B 51 54` ("KQT") |
    | 3 | 1 | version `01` |
    | 4 | 8 | topic id, not all zero |
    | 12 | 20 | random, made anew for each file |
13. **A file that has a tag already** keeps it and carries the topic in it; its other bytes stay as its document says:
    - **an album item** (DESIGN-media-albums.md 2.1): flags bit 2 (`0x04`), and the topic id in bytes 16 to 23, the
      first 8 of its 16 random bytes;
    - **a forwarded file** (docs/DESIGN-forward-multi.md 5.1): flags bit 0 (`0x01` of byte 13), and the topic id in
      bytes 14 to 21;
    - **a circle** (docs/VIDEO-MESSAGES.md section 3): flags bit 1 (`0x02` of byte 10), and the topic id in bytes 20 to
      27. Bytes 12 to 19 are its forward id when bit 0 is set, else random.
14. **Reading.** A file of a group stands in the topic whose id its id carries: in a topic tag (bytes 0 to 3
    `4B 51 54 01`, the id not all zero), or in a tag that reads as its document says, with the bit of rule 13 set and
    an id there that is not all zero. Anything else stands in General, a topic tag of another version too. A file
    outside a group (a person's chat, Saved Messages) has no topic, and a topic tag there is an ordinary id.
15. **Older clients** read the topic tag as an ordinary id and ignore bit 2 of an album, bit 0 of a forward and bit 1 of
    a circle, as their documents say: the file is a file, the album an album and the circle a circle, in the one
    feed.

### 12.5 The topics held, and which is newer

16. **A topic held** has three parts, each known or not:
    - **opened**: `openedAt`, and the key in the group of whoever opened it;
    - **named**: `namedAt`, the icon and the title;
    - **the state**: `stateAt`, and closed or open.

    A part is unknown when its time is 0. A topic held has at least one part known. A state unknown is open, and a
    name unknown is Unnamed topic.
17. **What an event sets**, with its `at` and its author's key: `new` all three parts (opened by its author, named,
    open), `edit` the name, `close` and `open` the state.
18. **Which is newer**, part by part. A part known beats one unknown; then:
    - opened: the smaller `openedAt`; at an equal `openedAt`, the smaller key (32 bytes compared unsigned, byte by
      byte);
    - named: the greater `namedAt`; at an equal `namedAt`, the greater bytes of `icon length | icon | title length |
      title`, as in the packet, compared unsigned, byte by byte, a run that begins the other being the smaller. No
      author is kept for a name, so its bytes decide;
    - the state: the greater `stateAt`; at an equal `stateAt`, closed.

    Two devices that hold the same parts hold the same topic, in whatever order they came. A close or an open never
    changes the name, and an edit never changes the state.
19. **Limits.** A device holds at most **100** topics for a group.
    - When a topic taken makes 101, one goes: the one with the greatest `openedAt`, an unknown one counted above any,
      and of two equal, the greater id. That can be the topic just taken: then it is not taken.
    - A topic that went is as one that never came. A part that changes a topic held leaves the count as it was.
    - A manager's client offers New topic only while fewer than 100 are held.
20. **The writer sets `at`** to `max(now, held + 1)`, `held` being the time of the part that its event sets, as this
    device holds it (0 when unknown): the name for `edit`, the state for `close` and `open`. For `new` it is `now`. So
    a close made on a clock that is behind is still newer than what this device holds (docs/GROUP-MODERATION.md rule
    13).
21. The topics held stand apart from the messages: clearing the history, deleting an event and a purge leave them.
    Leaving the group forgets them.
    A profile's backup (docs/PROFILE-BACKUP.md) carries none: a manager sends them at the next join (rules 29 to 31).

### 12.6 The packet `02 71`

A lossless group custom packet of version `0x02`, which every shipped client drops by its version and id
(docs/GROUP-MODERATION.md section 12). All numbers are big-endian; `magic` is `66 77 88 11 34 35`.

| Packet | Bytes | Layout |
|---|---|---|
| `02 71` state or ask | 43 | `magic | 02 | 71 | kind u8 | count u16 | digest (32)` |
| `02 71` a topic | 77 + i + t | `magic | 02 | 71 | 03 | flags u8 | id (8) | openedAt u64 | opener (32) | namedAt u64 | i u8 | icon (i) | t u8 | title (t) | stateAt u64 | closed u8` |

22. **Kinds.** `01` is **the state**: a manager's count and digest for the group. `02` is **the ask**: a member's own
    count and digest. `03` is **a topic**. Any other kind is dropped.
23. **A topic** carries one topic held. Its **record** is its bytes from `id` to `closed`, a part unknown written as
    zeros; `icon` and `title` are their UTF-8 bytes. `flags` bit 0 (`0x01`) marks the last topic of an answer or of a
    list (12.7); bits 1 to 7 are sent as 0 and ignored when read.
24. **A receiver drops**, without a word:
    - a state or an ask of any length but 43;
    - a topic shorter than 77 bytes, one whose `i` (its byte 66) is over 64 or whose `t` is over 128, and one whose
      length is not 77 + i + t;
    - a topic whose record does not read, checked in this order: its id is all zero; `openedAt` is 0 and the opener is
      not all zero, or the other way round; `namedAt` is 0 with an icon or a title, or not 0 with a title or an icon
      that rule 6 would not take; `closed` is over 1, or 1 with `stateAt` 0; all three times are 0.
25. **The digest** of what a device holds for a group is SHA-256 over the 11 ASCII bytes `KQ topics 1`, then the
    record of each topic held, in ascending order of their ids. `count` is how many are held, 0 to 100. With none, the
    digest is SHA-256 over the 11 bytes alone.
26. **Taking a state or a topic.** Only from a peer whose role toxcore gives as founder or moderator at that moment.
    A topic is taken when it reads and each time that it holds is at most `now + 300`, compared unsigned; its parts are
    merged by rule 18, within the limits of rule 19. A device takes the word of the manager that sends it, whoever
    made it (docs/GROUP-MODERATION.md rule 67).
27. **Where they go**: to one peer, private and lossless (`tox_group_send_custom_private_packet`). One that comes by
    the group is read as it is. A member sends only asks, never a state or a topic.

### 12.7 How the list travels

28. **At a change** the event goes to the group as a text, and that is all. Whoever is online takes it; whoever
    comes later gets it from the history (rule 9) or from a manager (rule 29).
29. **To a peer that joins.** Each manager that holds at least one topic of the group sends to a peer that joins,
    **5 + random(0..6) s** after toxcore's peer join, if it is still a manager then and the peer still there:
    - to an observer, every topic held, as an answer goes and within its limits, as if it had asked (rule 31):
      toxcore drops what an observer sends, so it cannot ask;
    - to anyone else, the state.

    "Joins" is as docs/GROUP-MODERATION.md rule 24 says (`tox_callback_group_peer_join`: a member new to the group,
    one who comes back online, every peer that the manager meets when it comes online itself), and a member that a
    manager makes member from observer joins too. The wait lets the peer's toxcore learn the sender's role first
    (docs/GROUP-HIDDEN-LIST.md rule 14).
30. **The joiner** compares a state with its own count and digest, as docs/GROUP-MODERATION.md rule 25 says.
    - Equal: nothing.
    - Different: it asks that manager, private, unless an ask of its own is waiting. An ask waits at most **10 s** for
      the topic with bit 0.
    - It asks at most **3** times for each join of its own, one at a time: the managers whose states differ, in the
      order the states came, each compared with what it holds when its turn comes.
31. **The answer.** A manager that is asked sends every topic that it holds for the group, in ascending order of their
    ids, one to a packet, the last with bit 0.
    - It answers at most one ask of a peer in any **60 s**, and at most **10** asks of a group in any 60 s. An ask past
      these is dropped, and only an ask answered counts.
    - It does not answer an ask whose count and digest are its own.
    - A manager that holds none sends no state and answers no ask.
32. toxcore's resend after a new handshake is not changed for these packets. What a broken connection lost comes
    again at the next join.

### 12.8 Where a message stands

33. A message of the group stands in a topic, in General or in none, by the first of these that applies:
    - a line of this device (rule 69): General, whatever its words say;
    - a private message: none (§6: the private conversation, and General's feed);
    - a message of a member hidden here (docs/DESIGN-group-mentions-hidden.md) in a group with no topics here, no topic
      held (12.5) and no message here standing in one: General, whatever it carries (12.15, rule 42). An event of theirs
      is taken or not by rule 9 alone, as any other: one taken holds its topic, and a topic held gives the group topics;
      one of a member with no role is not taken, so a member hidden here with no role gives no group topics;
    - an edit, a deletion, a reaction: where the message that they name stands. The block of an edit moves nothing;
    - a file: in the topic of its id (12.4), else in General;
    - the caption of a photo or an album, and the line of a forwarded file: where their file stands. They are the texts
      that the chat draws under a picture and over a file (tools/replies, tools/forwards), and for the rows of the
      history by DESIGN-ngc-signed-history-sync.md section 13 rule 6. A picture there is a file the chat draws as a
      photo or a video by the type its name gives: an image, an AVIF or a HEIC where the device decodes it, or a video,
      never audio or a voice note; its bytes, here or not, change nothing. The rows are in the order this device stored
      them, as they came (docs/MESSAGE-TIME-AND-EDITS.md 2.4.4, rule 5), the rows of the history too, not by the times
      they say: a text that came before a photo or a video alone is no caption of it;
    - an event: in the topic that it names, taken or not;
    - a reply: where the message that it quotes stands, when that message is here; else as a text. That message is the
      one that its head finds among the rows stored before it, a picture by the words of its caption; when it is a
      private message, or one whose author nobody confirmed, nothing is quoted and the reply stands as a text
      (tools/replies, `target`);
    - a text: in the topic of its block, else in General.
34. A topic that a message names and that is not held shows as **Unnamed topic**, in the tone of its id, until a part
    of it comes; so does a topic held with no name. Its messages stay where they are: the id is the topic, and nothing
    moves between topics. A title is shown everywhere as a group's name is (docs/NAMES.md section 8), and one that
    comes out empty there shows as Unnamed topic.

How a device finds the message a reply quotes is its own (task 48). A device that keeps the times of the rows of a group
by their second, to find it without reading the rows of the group, gets the times of the rows stored before the group's
first message of a topic by a walk of them in the background, in writes of at most 1 000 rows, away from the write of
that message: a group of hundreds of thousands of rows held that write for tens of seconds. The walk takes the rows in
the order of their ids, read ten thousand at a time by a pass through the rows of the group outside its writes, so a
write of it holds the profile for its own thousand rows alone. A walk stopped goes on after the last row it went over,
by that row's id, whatever rows came or went meanwhile. Until it ends, the message is found through the rows of the
group, by the same times: the table of times is read only for a group whose rows it holds all. The walk keeps times and
places nothing: each row stands where it was put as it was stored (rule 34), and a reply finds the same message either
way.

### 12.9 The list on the screen

35. **The rows**, in this order:
    - General;
    - the topics held, by the time of their latest message here, newest first; one with no message here takes its
      `openedAt` for that time, and one with neither comes last;
    - the ids of messages here that are not held, by their latest message, newest first.

    Of two at one time, the smaller id comes first. There are at most **100** rows of topics: the ids not held fill
    what the topics held leave. The time of a message is the one that this device shows for it, so two devices agree
    but for messages that came at nearly the same moment.
36. A message of a topic that has no row is still in Show as messages, under Unnamed topic.

### 12.10 The push preview

37. Two fields join the table of docs/PUSH_PREVIEWS.md, for a group event in a topic:
    - `tid`: string, the topic id (16 lowercase hex) where the event stands on the sender's device (12.8). Absent in
      General and in a person's chat;
    - `tt`: string, optional, with `tid`: the title that the sender holds, its first 48 characters, cut as `n`. Absent
      when it holds none.
38. `b` never carries the block: it is the words as the chat shows them.
39. **Over 900 bytes** the sender drops `tt` whole first, then goes on as docs/PUSH_PREVIEWS.md says (`fc` and `ac`
    dropped, `b` and `g` cut). `tid` is never cut.
40. **The receiver** titles it "Group › Topic":
    - the topic is the title held here for `tid`, else `tt`, else Unnamed topic, shown as rule 34 says;
    - a preview without `tid` is General's;
    - the topic's own mute on this device holds for `tid`, beside the group's mute (§5), and a mention gets through as
      today.

### 12.11 What an older client shows

The table of §3, by the rules of today. The vectors `oldView` hold what the readers of master `e97b0e65f` give: on
the phones `GroupMentionHelper.parse`, which reads the text through `MessageReplyHelper.parse` and its `readableBody`
first; on the desktop `readMessageText`.
- `[KQ|t|` and `[KQ|tc|` are never read as a reply: their first field is no number.
- The block is markup that they do not know, so they show what follows its `]`: the words. A reply loses its quote at
  its `[KQ/end]`, the phones read mentions after it, and a forward's header lines stay.
- An event shows its sentence, as a text of its writer.
- A block with nothing after it shows the sentence for markup with nothing after it.
- The id of a file reads as an ordinary id, or as the tag that they know (12.4).
- An Android build before topics draws the caption under a picture as its text came, not through these readers: the
  block shows there, the words on the next line, and TalkBack says the block with them (seen on a device, v0.2.119).

The phones' tests compare the words and the mentions; the desktop's the words only, as it draws no mention there (§3).

### 12.12 Khandaq Community

41. Topics work in every group, Khandaq Community included. Its founder holds no topics and sends no `02 71` in this
    version; its moderators send the list.

### 12.13 What it cannot do

- **Any member** can put a message into any topic id, a made-up one too: it stands in an Unnamed topic. Honest clients
  write only the ids that they hold, at most 100 rows show, and Delete all from and Ban (docs/GROUP-MODERATION.md)
  answer a member who floods the list.
- **A manager** can do all that T2 lets it do: rename or close any topic, open up to 100 of them, and give its events
  an `at` of its choice up to 300 s ahead. No topic leaves the list in this version (§5). What a manager who lost the
  role made stays, and its later events do nothing (§6).
- **An event of the history** whose author is not online is not taken: its topic comes from a manager online (12.7).
  While none is online, a member who joined later sees Unnamed topic.
- **A row that a client cannot name** brings it no event: the desktop verifies no signature of the history yet
  (DESIGN-ngc-signed-history-sync.md section 11, rule 6).
- **Two managers in one second** are told apart by rule 18, the same way on every device.

### 12.14 The vectors

| Group | What | Rules |
|---|---|---|
| `blocks` | texts written with a block and read: with a reply, mentions and a forward line, in that order; ids of the wrong length, in capitals, all zero; a block that is not first | 1 to 4 |
| `events` | the sentence of each `op` in the four languages of §7, and in English from a writer in another; titles with `]`, `|`, Arabic and `[KQ/end]`, of 128 and 129 bytes, padded, not canonical, of the standard alphabet, not UTF-8; icons; `at`; the record of what each event sets | 6, 7, 17 |
| `fileIds` | the topic tag, an album item, a forwarded file and a circle, in a topic and not, read by a client of this section and by one of today | 12 to 15 |
| `packets`, `reads` | each `02 71` byte by byte, and what a receiver drops | 22 to 24 |
| `take` | events, live and of the history, and packets, by role, by way and by time | 9, 26 |
| `merge`, `writeAt`, `digest`, `limits` | what is held after two orders, equal times included; the `at` that a writer sets; the count and the digest; past 100 | 16 to 20, 25 |
| `join`, `ask`, `answer`, `rate` | how the list travels | 29 to 31 |
| `where` | where each kind of message stands, and whether its topic is held | 33, 34 |
| `placed` | where each row of a group stands as the rows are stored: the caption and the line of the history through one member, two, kept without one, and proved; a reply to a row nobody confirmed, to a private one, to one beside another of its author, to a picture by the words of its caption, and over the same words of another member; the caption, the line and a reply that come after the update to a row stored before it; words that came before a photo dated before them | 33, 34 |
| `rows` | the rows of the list and their order | 35 |
| `oldView` | what an older client shows | 12.11 |
| `push` | `tid`, `tt`, the cut over 900 bytes and the receiver's title | 37 to 40 |

A reason names the first check that fails: in `blocks` `prefix`, `length`, `hex`, `zero`; in `events` `prefix`,
`end`, `fields`, `id`, `op`, `at`, `icon`, `title`; in `reads` `notThisPacket` (another version or id), then
`length`, `kind`, `iconLength`, `titleLength`, and the checks of a record in the order of rule 24: `id`, `opened`,
`named`, `state`, `empty`; in `take` `notEvent` (with the reason of `events`), `private`, `edit`, `confirmed`,
`role`, `future`, and `reads:` with the reason of `reads`.

The security checks run `python3 -I tools/topics/build_topic_vectors.py --check`, and `--self-test`, which makes the
reference wrong in each of 44 ways and fails unless `--check` catches every one. The glue tests of §8 stay each
client's.

### 12.15 The screens

What the screens of a group with topics show. The nine decisions of 25.12.2026 below are rules for every client:
Android follows them first, then iOS and the desktop.

| | Question | Decided |
|---|---|---|
| 1 | The list of topics | a screen of its own, its rows drawn as the rows of the list of chats |
| 2 | Where Show as messages is kept | for the group, on this device |
| 3 | The title of a topic in the feed | over each run of its messages |
| 4 | A message of General in the row of the group | as today, with no word before its author |
| 5 | The draft in the row of the group | General's; the draft of a topic shows in the topic's row of the list |
| 6 | Forward and Share into a group with topics | into the place chosen in the picker, General first (docs/DESIGN-forward-multi.md section 8; Android 26.12.2026, iOS 28.12.2026); a client without the choice yet: into General |
| 7 | The pins of the feed | General's; a message pinned from the feed is pinned in the topic it stands in |
| 8 | Notifications | one for each topic, each with a tag of its own |
| 9 | The icon of a new topic | one of the app's reactions; one from another client, up to 64 bytes, shows as it came |

42. **Where a group opens.** A group with topics here, held (12.5) or named by a message here (12.8), opens on its list
    of topics; with Show as messages on, on its feed; with a text or files shared to it, on the place chosen for it,
    a text without one on General (decision 6). A group without topics opens as before. A message found in the list of
    chats opens the place it stands in, with the list under it, so that back leads to the list; with Show as messages
    on, the feed. Where a message of a member hidden here stands makes no group one with topics: in a group not known to
    have topics it stands in General, out of sight, whatever its block, the id of its file or, for an event, the topic
    it names (rules 8 and 33); an event of theirs taken by the role of its author (rule 9) still opens or changes its
    topic, and a topic so held gives the group topics as any topic held. A group left or deleted here is no group with
    topics any more, as the profile opens too, and opens as a group without topics; joined again, it is one again when a
    message of a topic or a topic held comes, or as the profile opens next.
43. **The list** has the rows of rule 35, each as a chat's row in the list of chats: the tile, the title, the newest
    message shown in it with its author, its time, its unread, the flags of task 19 B and its draft. General's tile is
    `#` in the tone of the group; a topic's is as §5 says, with a lock when it is closed. Show as messages is in its
    header. Each row shows its mute as rule 67 says, the bell off, as the row of the group in the list of chats does. A
    topic closed, reopened, renamed or given another icon draws its row again, with no new message in it.
44. **General and each topic** are a conversation of their own. Their header shows the title of the place, and the
    name of the group under it in place of the line of its members; a reader of the screen hears the title, then the
    group. The feed's header is the group's, and Show as messages in it turns the feed off, back to the list. A
    screen that comes back reads the title of its place again: a topic renamed while it was away shows its new title.
45. **The feed** shows every message of the group. Over each run of messages that stand in one place, one after another
    as the chat shows them, stands the title of the place: a topic's title, or General (decision 3). A reader of the
    screen hears the title with the first message of the run.
46. **Unread.** General or a topic reads its own messages as it shows them, and those that come into it while it is on
    screen; a message that comes into another place of the group stays unread there. The feed reads every message of
    the group, as the screen of a group without topics does. A message past its auto-delete end is unread in no place,
    as it is not in the count of the group (AUTO-DELETE.md section 7, rule 4): the unread of the places add up to the
    group's.
47. **What is kept by the place** (its key, §5): the unread line, where the log was left, the badges, the pins, the
    draft and the reply begun. The feed keeps its unread line and where it was left by a key of its own; its pins and
    its draft are General's (decision 7). A text that did not go comes back to the draft of the place it was written
    in, and into the field only on a screen of that place. The place of a reply is the place of the message that it
    answers (rules 57 and 58). The field of the feed made again while the app runs (another theme, any other remake of
    its screen) shows what it held, the reply begun too, in the same opening (rule 58); after the system has ended the
    app, the feed opens anew.
    A profile's backup carries the draft of each topic by the topic's id, its words without the reply begun
    (docs/PROFILE-BACKUP.md 4.7, `topicDrafts`); one restored before its topic comes again (rule 21) waits for it.
48. **The row of the group** in the list of chats shows the newest message of any place, a topic's as "Topic › Author:
    words", General's as today (decision 4), and General's draft (decision 5). Its count, `@` and reaction are those of
    every place together, the reaction the one that came last; so are the feed's. A mark seen in the feed is seen in
    its place, and the chat of the group cleared clears the marks of every place. The row of a group this device knows
    no topics of, a group left here among them, says the author of its last message alone, wherever it stood.
49. **An event taken** is a service line as rule 10 says, in the place of its topic and, in the feed, in the run of
    that topic.
50. **A group gone** (left or deleted) takes along what this device kept for its places: where each was left, their
    marks and Show as messages. A Leave or a Delete from the dossier, over a topic, General, the feed or alone (rule
    51), closes the list of topics of the group too: the list of chats comes back, as for a group without topics.
51. **Information** in the menu of the row of a group with topics opens its dossier alone, over the list of chats, and
    reads nothing: no conversation of the group under it, whose feed would read every place. Its Files opens the
    gallery over it; a message chosen there opens the place it stands in, at the message, with the list of topics
    under it, and the dossier closes. A group without topics opens its conversation with the dossier over it, as
    before. The dossier over General, a topic or the feed opens the gallery of the whole group too, and a message
    chosen there comes up in the conversation. General and a topic show their own messages: a message of another
    place opens that place at the message, in place of the one shown, and Back leads where it led from it; one of the
    place shown that its log does not hold, or one not on this device, says This message is not on this device, as a
    quote does.
52. **Only when someone mentions you.** A group on screen keeps the short sound of a chat on screen for a text and a
    file that do not mention us, whatever place of it the screen shows, as a group without topics does; a message of
    another place stays unread there (rule 46).

Writing in a topic and the managing of topics, decided on 25.12.2026, are rules for every client too: Android follows
them first, then iOS and the desktop.

53. **A reply** to a message of a topic writes the block of that topic (rule 2) and goes into it, on the feed too: a
    reply on the feed goes into the place of the message that it answers, one to a message of General into General. A
    member who is no manager (12.1) is offered no Reply to a message of a closed topic, neither in the menu of the
    message nor by a swipe, and no Edit of a text of ours in one, wherever the message shows; a manager is offered both,
    as a manager still writes in a closed topic (§5).
54. **New topic** is in the menu of the list of topics; **Rename**, and **Close** or **Reopen** as the topic is, are in
    the menu of the screen of a topic and on a long press on its row of the list. Create opens the new topic, over the
    list, as its row does. The sheet of New topic, and of Rename, takes the title and, in its row **Icon**, one emoji of
    the app's reactions that 12.3 takes for an icon (decision 9); **No icon** takes it off. Rename keeps the icon held,
    one of up to 64 bytes from another client too.
55. **Who manages.** New topic, Rename, Close and Reopen are offered only while we are online in the group and toxcore
    gives us the role founder or moderator (12.1). Our event is taken (rule 9) as it is sent: when toxcore takes its
    text, at once or later from the queue of the group (docs/MESSAGE-TIME-AND-EDITS.md 2.5), by the role that toxcore
    gives us at that moment; never as it is put in the queue. An event whose text ends in the queue unsent
    (docs/AUTO-DELETE.md section 7, rule 8) changes nothing.
56. **The notice of a large file** sent in a topic is a message of the topic: rule 2 says its block and what the hash of
    its BEGIN is over.
57. **A reply on the feed is kept by its place** (rule 47): the draft of a reply on the feed to a message of a topic T,
    and such a reply that did not go (of a long text, what of it did not go), are T's with their reply unless rule 58
    keeps them in the draft of General, and their text comes back into the field only on a screen of T; sent again, such
    a reply is one more reply to the same message. Each save of the field of the feed (as the screen goes, as typing
    pauses, after a send) puts its text into the draft of exactly one place, the one that it saves to then (T, or
    General by rule 58). When the address of its reply changes (the reply cancelled, a reply to a message of another
    place), the next save moves the text whole and clears the draft that held it.
58. **What was typed in T stays.** The field of the feed writes into the draft of T only when that draft is empty (it
    holds no words: a reply begun alone leaves it empty) or holds the field's own text, the one that this field saved
    there last in this opening of the feed and holds now; a new opening of the feed starts from the draft of General, so
    a draft of T that the feed saved before is T's own. Else its text with the reply to the message of T is kept in the
    draft of General (the feed's, rule 47), the reply with it, and its send still goes to T by the block. The text
    stands in one place, and nothing is lost; a reply on the feed that did not go comes back by this rule too: with a
    text of T's own in its draft, it goes into the draft of General with its reply, and the text of T stays. A text that
    went to T by this rule went whole: the draft of General is empty after it.
59. **General's own screen** shows a reply on the feed to a message of T that the draft of General keeps (rule 58) in
    its field with the reply: the bar of the reply names the message, and the send goes to T by the block. With the
    reply cancelled, the text is a draft of General as any other.
60. **A reply into a topic closed since** it was begun, kept in the field or in a draft of the place on screen, the
    draft of General too (rule 59), goes nowhere when a member who is no manager sends it: Send says The topic is
    closed, and the text stays in the field. With the reply cancelled, the text is one of the place on screen, and goes
    there.

The notifications of topics, decided on 25.12.2026, are rules for every client too: Android follows them first, then iOS
and the desktop.

61. **One notification for each place** (decision 8). A message notifies in the notification of the place it stands in
    (rule 33). A topic's has a tag of its own, made of the key of the topic (§5) as a chat's tag is made of its key;
    General's is the group's of before, by the group's key, and a private message to us, which stands in no topic,
    notifies there too. A reaction notifies in the place of the message it is on, and a whole (docs/LONG-TEXTS.md 7.4)
    in the place of its first part. Each place keeps one notification, brought up to date as its messages come, as a
    chat keeps one.
62. **An event** taken (rule 9) is a service line and notifies nothing; an event not taken notifies as a text of the
    topic that it names (rule 8). Our own event wakes nobody: no push preview goes for it (docs/PUSH_PREVIEWS.md), since
    those who take it are not notified of it.
63. **The title** of the notification of a place is "Group › Topic": the group's name, as the notification of the group
    says it, then the title of the place as rule 34 shows it (Unnamed topic for a topic not held, or held with no name).
    General's says "Group › General" in a group with topics here (rule 42); a group without topics says the group alone,
    as before. A level of the content of notifications that names no group (docs/DESIGN-spaces.md 9.2, No sender name)
    names no place either. The band of the app says the same title.
64. **A tap** on the notification of a place, or on its band, opens that place over the list of topics, as a message
    found in the list of chats does (rule 42): General's opens General; with Show as messages on, the feed. A group
    without topics opens as before.
65. **The group on screen.** While any place of the group is on screen, the group is the chat on screen for every place
    of it, as before topics: a message of any place plays the short sound of a chat on screen, with no notification and
    no band (rule 52), and stays unread in its place (rule 46). Opening a place takes its own notification away; the
    feed takes away the notifications of every place of the group. A message deleted while it is unread takes away the
    notification of its place. The push preview counts the group on screen the same way.
66. **The mute of a topic** (§5). Each topic but General has a mute of its own on this device, with the choices of a
    chat's mute (docs/SOUNDS.md, rule 11): Unmute while it holds, the fixed times, Until a date and time and Forever. It
    has no sound of its own: every place of a group sounds as the group. It is offered to every member, in the menu of
    the screen of the topic as Mute notifications, in place of the group's, and on a long press on the row of the topic
    in the list, beside what a manager is offered there (rule 54). General's mute is the group's (§5), in the menus of
    General, of the feed and of the row of the group, as before. A topic that went (rule 19) keeps its mute here;
    leaving the group forgets it (rule 21).
67. **What a mute holds back.** The mute of a topic holds back the notification, the band and the sound of a message of
    the topic; the group's mute holds back those of every place. A mention of us gets through the mute of a topic as
    through the group's, and in Khandaq Community through neither. A mute for a time ends by itself at its time. In the
    list (rule 43) the row of a topic shows the bell off while its own mute or the group's holds, General's while the
    group's holds.
68. **The push preview** (rule 40) is posted in the notification of its place, by its `tid`, under the title of rule 63;
    one without `tid` is General's, titled as General's while this device knows the group to have topics. The mute of a
    topic holds back a preview of the topic as the group's mute holds back every preview of the group
    (docs/PUSH_PREVIEWS.md, group message wakes); a mention gets through when its message comes (rule 67). A process
    the push started, with no profile open, holds no topic and knows no group to have topics: there a topic is titled
    by `tt`, else Unnamed topic, and a preview without `tid` names its group alone.
69. **The lines of this device** (a member joined, left or took another name, a member's new role, the group's photo
    changed or removed, its member list hidden or shown, who can join it, our own auto-delete timer, our joining or
    making the group, the hint of a network that keeps the group out) stand in General: they tell of the group, not
    of a place of it, and no topic shows them. Nothing in their words places them, not even a name that reads as the
    block of a topic. The feed shows each where it comes, in no run: no title stands over it, and the run around it
    goes on (rule 45). As before topics, they are unread nowhere and notify nothing; General's row in the list may
    show one as its newest message, as the group's row in the list of chats does. An event taken is no line of this
    device: it stands in its topic (rule 49).
