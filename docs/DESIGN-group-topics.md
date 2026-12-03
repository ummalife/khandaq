# Topics inside a group (v1)

Inbox #126 (testers' ideas, 01.12.2026; taken by the owner on 03.12.2026, last in the queue): several sections inside
one group, as the topics of a Telegram group, each its own conversation. The owner: topics are wanted; first a note on
how they fit the model of groups and the clients, then the work.

**Status:** the model is decided (§4, §11: way A, 04.12.2026). Next, an addendum with the exact bytes and the shared
vectors (`tools/topics/`) comes before any client code, as the album tag did (DESIGN-media-albums.md); the clients
start after the chat list badges of task 19 B (DESIGN-chatlist-badges.md), whose marks a topic carries. **Clients:**
Android (`khandaq-android-trifa`), iOS (`khandaq-ios`), the desktop (`khandaq-desktop`: macOS, Windows, Linux).
**PARITY:** a new row GRP-16 (§10).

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

- **Opening, renaming, closing, reopening** a topic is a group text: `[KQ|tc|<id>|<op>|<icon>|<title>]` and on the
  next line a sentence for older clients in the writer's language ("New topic: «Lessons»"). `op` is `new`, `edit`,
  `close` or `open`, `icon` one emoji or empty, `title` up to 128 bytes of UTF-8 in base64url (so `]` and `|` in a title
  break nothing). Being a text, it travels by history sync and signed history like any message.
- **A file in a topic:** the topic goes into the 32-byte file id, as the album tag does (DESIGN-media-albums.md §2.1),
  so it travels wherever the file does, history sync included. A file alone takes a tag of its own (`4B 51 54 01`,
  "KQT", then the topic id, then random bytes); an album item keeps the album tag and carries the topic id in the
  first 8 of its 16 random bytes, with flags bit 1 set (DESIGN-media-albums.md §2.1: bits 1 to 7 are ignored when read). An album's
  caption is a text with the block.
- **The list for a member who joins later:** each founder or moderator online sends the state of every topic to a
  member who joins, as private custom packets `0x71` (topic id, open or closed, icon, title, when and by whom it was
  opened), after a random wait of up to 10 s. A member takes `0x71` only from a peer whose role is founder or
  moderator now, and an `op` text only from an author who is founder or moderator (a live peer by its key, a message of
  history sync only when signed history confirms its author). A topic event of anyone else does nothing and shows as
  that member's words.
- **A message of a topic not known yet** (no event, no `0x71`, no moderator online) stands in a topic "Unnamed" with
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
| `0x71` | nothing (an unknown packet is dropped) |

Clients older than that rule, and other Tox clients (qTox, TRIfA, aTox), show `[KQ|t|…]` in front of the words, as
they show the reply head and the mention block today. Nobody loses a message; whoever has no topics reads one feed.

**Cost:** one group, so no new connections; about 24 bytes of 1372 per message; a field per message in each client's
store (Android a column, a version step; iOS Realm 49; the desktop schema 17); history sync and signed history carry
the block in the text without a change; per join, at most (topics x moderators online) small packets.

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
| Protocol | a text block, a file id tag, an album flag, packet `0x71`, a push field | a packet with the keys |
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
- **Limits:** 100 topics per group (the list, and the packets of a join); a title of 1 to 128 bytes; one emoji.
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
keys of unread and mute.

## 9. Order (A)

The addendum with the bytes and the vectors, agreed before code; then per client, in one commit each: reading (a
message stands in its topic, the list of topics, the group's row), then writing (the composer, New topic for the
founder and moderators, `0x71`), then notifications and the push field. Desktop, Android, iOS, or whichever client is
free first.

## 10. PARITY

| Id | Feature | Android | iOS | macOS | Windows | Linux |
|---|---|---|---|---|---|---|
| GRP-16 | Topics inside a group: a list of topics, each its own conversation with its unread, badges, mute and kept place; the founder and moderators open, rename and close them; an older client reads one feed (DESIGN-group-topics.md) | no | no | no | no | no |

It goes into `docs/PARITY.md` with the first client commit; GRP-13 to GRP-15 are left to the task 19 branches.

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
