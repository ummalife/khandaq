# The online dot on a tile, and who sees that I am online (v1)

Inbox #127 (testers' ideas, Android, 01.12.2026; taken by the owner on 03.12.2026): a mark that a person is online,
as in another messenger. The owner's condition: an online status only with a setting of who sees it.

**Status:** contract for every client; its choices were decided on 04.12.2026 (§11), and the clients start after the
chat list badges of task 19 B. The setting (§6) is a request that Khandaq apps honour, because Tox does not let any
client hide that a person is connected; what it can and cannot do is §5. To the byte it is written in §12 (21.12.2026).
**Clients:** Android (`khandaq-android-trifa`), iOS (`khandaq-ios`), the desktop (`khandaq-desktop`: macOS, Windows,
Linux). **PARITY:** new rows PRS-01 and PRS-02 (§10). It goes with task 19: 19 A leaves presence in one place in a
chat (the line under the name) and 19 B puts reactions and `@` at the end of a row of the list; the dot stands on the
tile, at the other edge, and adds no word.

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, iOS under
`khandaq-ios/Antidote/` and objcTox under `khandaq-ios/local_pod_repo/objcTox/Classes/`, the desktop under
`khandaq-desktop/src/`, toxcore under `khandaq-desktop/buildscripts/toxcore/toxcore/`. Line numbers are those of
master `d3dd3f2d9`.

## 0. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| Presence comes from | the friend connection and status callbacks (`MainActivity.java:6550`, `:6580`), kept in `FriendList` (`HelperGeneric.java:789-899`) | `OCTSubmanagerFriendsImpl.m:757-759`, `:792-840`: `connectionStatus`, `isConnected`, `lastSeenOnlineInterval`, `status` | `core/core.cpp:1204-1269`, kept in `Friend` and `AirSource` (`model/air/airsource.cpp:916-934`) |
| A row of the list | a dot and a word beside the name ("online", "5 min ago"; `res/layout/air_row.xml:61`, `AirAdapter.java:505-516`); the tile has no dot | the same beside the name (`AirReachView`, `AirViews.swift:416-470`); the tile has none (`AirViews.swift:130`); the iPad's list hides its dot and writes the presence (`ChatListCell.swift:58`, `ChatListTableManager.swift:308-312`) | the same at the end of the first line (`widget/air/airlistview.cpp:1558-1583`); the tile has none (`:1343-1418`) |
| The list | sections Online now and Offline (`AirModel.java:536-551`) | the same (`AirListModel.swift:452-463`) | the same (`model/air/airmodel.cpp:371-389`) |
| Members of a group | a dot before "online" in the line under the name, not on the tile (`AirGroupDossierActivity.java:745-754`) | a dot cut into the tile's corner (`AirGroupViews.swift:251-255`, `:303-305`) | a dot on the tile's corner (`LiveDot`, `widget/air/airgroupviews.cpp:72-103`) |
| The head of a chat | the tile without a dot; presence in words (task 19 A: one line under the name) | the same | the same |
| Away and busy | only in the line of the chat's title (`HelperFriend.java:3275-3292`) | not used by the list (`AirListModel.swift:338-363`) | not used by the list (`airsource.cpp:149-153`) |
| Our own status | the control is hidden (`res/layout/activity_main.xml:113-117`) | `ChangeUserStatusController` was never opened and is gone since 26.12.2026 (G-32) | Online, Away, Busy from the band, and away when idle (`widget/widget.cpp:5466-5485`, `:5558-5580`) |
| What others see of us, as a setting | read receipts, typing (`SettingsTabFragment.java:186-199`) | the same (`AirSettingsScreens.swift:270-278`) | the same, and keeping the history (`widget/air/airsettingspage.cpp:1455-1475`) |
| A change of one person's presence costs | a rebuild of the whole list after 120 ms, at most one per 400 ms, then a diff (`AirRepository.java:67-68`, `:539-636`) | a rebuild of the whole list once per run loop, an unread query per chat in it, then every visible cell configured again (`AirListDataSource.swift:263-355`, `ChatListContent.swift:122-150`); a 60 s timer | a rebuild of the whole snapshot after 30 ms, then an animated diff (`widget/air/aircontroller.cpp:169-200`, `airlistview.cpp:337-352`); a 30 s tick |

Task 19 A (branches `t19a/*`, not on master) takes the band, the day strip, the hours a contact was seen and the "now"
of groups away, and writes into design/DESIGN.md: "Tox shows the connection to every friend anyway, so there is no
setting to hide presence." It keeps the dot and the word of a row, the sections and the members' dots.

So the dot the testers asked for is there, beside the name; the first way of §1 puts it on the picture, and the
members' lists of iOS and the desktop do so already.

## 1. What the others do

- **One way:** a green dot on the picture of a person online, in the list of chats and of members; "online" or "last
  seen" under the name in a chat. Settings > Privacy > Last Seen & Online: Everybody, My Contacts or Nobody, with
  exceptions both ways. It is mutual: who does not show their last seen to someone does not see theirs, and sees an
  approximate word instead: recently (a minute to about three days), within a week, within a month, a long time ago.
  Its server holds the presence and gives each person only what the setting allows.
- **A second way:** no dot; "online" or "last seen" under the name in a chat. Last seen and online: Everyone, My
  contacts, My contacts except, Nobody; who sees that I am online: Everyone or the same as last seen. Mutual for last
  seen. Its server enforces it.
- **A third way:** shows no presence at all.

Both settings stand on a server that knows the presence and decides who gets it. Khandaq has none.

## 2. Words

- **Online:** our node and the person's are connected now (toxcore's connection status TCP or UDP): a message leaves at
  once. This is the `live` meaning of design/DESIGN.md. Away and busy are not part of it.
- **A member online:** toxcore lists the peer in the group now with a connection that is not NONE (docs/MEMBERS.md).

## 3. The dot

- **Where:** on the tile of a person: a row of the chat list (the iPad's list too), a row of the Forward picker
  (DESIGN-forward-multi.md), a member of a group in the dossier and its search, the contacts of Invite and of New
  group, the `@` picker; and the photo in the head of a chat with a person (redesign v2, 16.12.2026: the kit draws the
  dot in the chat head too, with the words: the line under the name still says it, "online" in `live`, and a screen
  reader hears it once, from that line; task 19 A had the words alone). **Not** on a group, Saved Messages, Khandaq
  Community, a request, nor our own tile.
- **When:** while the person (the member) is online, and only while our own node is online: with our node offline,
  connecting, or the phone's app stopped in the background, the client knows nothing new, and no tile has a dot.
- **Look:** a disc of `live`, `dot` (8) on the desktop's tiles (32 and 28) and 10 on the phone's (40), with a ring of
  2 in the ground the tile stands on (`surface`, `selected` on a chosen row, `bg`) so that it holds on a photo; at the
  bottom end corner of the tile's square, the disc and its ring inside it; mirrored in a right-to-left layout. Still:
  status dots never pulse (design/DESIGN.md, "The owner's choice"). It comes and goes with a fade of the `tap` time,
  at once with reduced motion.
- **No other mark:** offline has no grey dot and no ring; the tile is as it is today.
- **Spoken:** the row adds "online" to what it says while the dot shows (the word the row has today).
- **With task 19 B:** the dot is the only mark at the start of a row and the only `live` in it; the reaction disc
  (`bubble-own`), the `@` ring (`ink`) and the count (`ink`) stand at the end. Green keeps its one meaning.

## 4. The row of the list (decision O1)

With the dot on the tile, the dot and the word beside the name say the same twice. Decided (O1): they go, and a row says
nothing more of presence; "5 min ago" is said by the line under the name in the chat (task 19 A), as in §1's first way.

**No section by presence (O5, 22.12.2026).** All has the sections it had while our own node was not online, whatever
anybody's presence: Pinned, Requests, Chats, and Just for you (Saved Messages, once unpinned); the rows of Chats by
their last activity, as before. The sections Online now and Offline are gone, on every client: as a phone came online,
its contacts came up one after another and moved between them one by one, and the whole list jumped (the owner's task
36). Who is online shows by the dot and by the filter Online (docs/DESIGN-chatlist-online-filter.md), whose rows stand
under Online now as before. iOS first, then Android, the desktop later.

- **A change of presence moves nothing:** no row moves, none comes or goes, no row changes its height; the dot comes or
  goes on its tile, in place, and our own node coming online or going changes no section either. The first seconds
  after our node comes online, while toxcore reports one contact after another, are shown at once: the dots of that
  moment come together, not one by one.
- **Cost:** a change of one person's presence repaints the tile of that row and nothing else: the dot reads what the
  list already holds, no query is added. Without the words a row has nothing that ages by the minute, so the 60 s and
  30 s refreshes of the list are no longer needed for its rows. A test on each client: one contact going online
  changes one row (counted binds or paints) and moves none.

## 5. What Tox shows, whatever a setting says

1. **To a contact.** toxcore keeps a connection to each contact while both are online, and each side's toxcore reports
   the other's connection status. Every message, file, call, typing and delivery receipt goes over it.
2. **To a group.** toxcore lists the members connected to the group, with their connection status, to every member.
3. **To anyone who knows the key.** The first 64 hex characters of a Khandaq ID (every contact has it, and every one the
   link was given to) find the node through toxcore's onion announcements: an announce node answers a search for a key
   with what is stored under it (`onion_announce.c:428-530`, `in_entries` `:263`), which is how friends find each
   other. A modified client can ask so for any key. This is a property of Tox, not of Khandaq.
4. **In Khandaq itself.** A message to a person offline waits in the sender's tray of messages in transit and leaves
   it the moment the person is online, then shows delivered; a call rings or waits; typing and read receipts have
   their own switches.
5. **An observer of a group cannot even ask.** toxcore takes no custom packet from somebody who may only read, neither
   to the group nor to one member, so the request of §6 never leaves them: the members see them online as before. What
   they asked before they were made an observer stays (§12.5). An old conference has no such packet for anybody.

So no setting can make a person look offline to a contact and still take that contact's messages. A person can truly be
offline to someone only by not connecting, and then nothing from them comes either; that is not offered.

What a setting can do is **ask the other Khandaq apps not to show it**: no dot, no "online", no exact last seen.
Khandaq apps of the version that brings it honour the request; older versions and other Tox clients show the
connection as today.

## 6. Who sees that I am online (O2)

- **Settings > Privacy**, after Show that I'm typing: **Who sees that I'm online**, with Everyone (the default, as
  today), My contacts, Nobody. The note under it says plainly what §5 says: "Khandaq apps of your contacts and group
  members won't show that you're online. Your contacts still see when their messages reach you, and older versions of
  Khandaq and other Tox apps may still show it." It stands under the switch whatever is chosen.
- **Everyone:** nothing is asked. **My contacts:** the members of groups are asked not to show it; contacts see it.
  **Nobody:** contacts and members are asked.
- **What a Khandaq app shows for someone who asked:** no dot; in the line under the name, in place of "online" and
  "offline for 25 minutes", the approximate words of the first way of §1: "last seen recently" (online now or within
  three days), "last seen within a week", "within a month", "a long time ago"; in a group's member list the same words,
  and the member stands among the offline ones by name, not first among the online ones.
- **What stays:** the counts of a group ("128 members, 37 online") and the hints that stop Send count real connections,
  because they say who gets a message (docs/MEMBERS.md); in a small group the count can tell who is online. The tray,
  delivery, calls: §5. What goes by the connection and what by the request, place by place: §12.6.
- **Mutual (O3),** as in the first way of §1: who asks contacts (Nobody) sees the approximate words for every contact,
  and who asks members (My contacts or Nobody) sees them for every member; the dot goes too. A contact connected to
  us shows the same in a group as in the chat list (§12.6, rule 2).
- **Exceptions (O4):** "never show to" and "always show to" lists of contacts are possible on the same packet (it goes
  to each contact separately); later, not in the first version.

### The wire (with the decision; to the byte: §12)

- **To a contact:** a friend custom lossless packet in the shape of 161 and 186 to 191 (`[id] 'K' 'Q' [version]`,
  DESIGN-contact-ids.md §1): `A3 4B 51 01 <flags>`, 5 bytes exactly; id 163, which no client uses (they use 161,
  162, 172, 175 to 179, 181 to 191; 164 is taken by docs/LARGE-FILES.md §10). Flags bit 0: do not show that I am online; bits 1 to 7: 0 when sent, ignored when
  read. Sent by a profile whose setting was ever changed: to a contact each time they come online, and to every contact
  online when what contacts are asked changes (§12.1). The
  receiver keeps it per contact on disk (the words of last seen need it while the contact is offline) and replaces it
  with each packet; a contact who never sent one is shown. Any other length or version is dropped.
- **To a group:** an NGC custom packet with the header of every Khandaq NGC packet (DESIGN-group-contacts-private-
  mentions.md §1): `66 77 88 11 34 35 01 72 <flags>`, 9 bytes, the same flags. Sent lossless by such a profile: as a
  private custom packet to each member as toxcore says they joined, at our own join too, and to the whole group when
  what members are asked changes (§12.2). The receiver keeps it on disk per group and member key, as a contact's, until
  the member or the group is gone (§12.5); a member who never sent one is shown. `0x72` goes into the
  registry of DESIGN-ngc-signed-history-sync.md §5.1 in the commit that brings it.

## 7. Edge cases

- **A contact through a TCP relay** is online: the dot does not tell the link (task 19 A keeps that in the dossier).
- **A group not connected:** no member has a dot.
- **A blocked key, a removed contact:** no row, no dot. **A request not accepted yet:** never online, no dot.
- **Khandaq Community:** its members have dots; the group itself none.
- **The demo contact:** its scripted presence draws the dot like any contact.
- **Two devices of one person** are two keys, two contacts, each with its own dot.
- **The setting changed while a contact is offline:** the packet goes when they come online; until then their app
  keeps what it had.
- **A profile restored from a backup or imported, the second space:** §12.9. **Everybody asked (Nobody), and the filter
  Online:** §12.8.
- **An old Khandaq app or another Tox client** of a contact shows the person online whatever the setting says (§5).

## 8. Strings

The same words on every client, in its own store; counts as "label: N".

| What | en | ru | ar | zh-Hans |
|---|---|---|---|---|
| the setting | Who sees that I'm online | Кто видит, что я в сети | من يرى أنني متصل | 谁可以看到我在线 |
| choice | Everyone | Все | الجميع | 所有人 |
| choice | My contacts | Мои контакты | جهات اتصالي | 我的联系人 |
| choice | Nobody | Никто | لا أحد | 没有人 |
| the note | Khandaq apps of your contacts and group members won't show that you're online. Your contacts still see when their messages reach you, and older versions of Khandaq and other Tox apps may still show it. | Приложения Khandaq ваших контактов и участников групп не будут показывать, что вы в сети. Контакты всё равно видят, когда их сообщения до вас доходят, а старые версии Khandaq и другие приложения Tox могут это показывать. | لن تُظهر تطبيقات Khandaq لدى جهات اتصالك وأعضاء مجموعاتك أنك متصل. ومع ذلك ترى جهات اتصالك متى تصلك رسائلها، وقد تُظهر ذلك الإصدارات القديمة من Khandaq وتطبيقات Tox الأخرى. | 你的联系人和群成员的 Khandaq 应用不会显示你在线。但你的联系人仍能看到他们的消息何时送达给你，旧版 Khandaq 和其他 Tox 应用也可能仍会显示。 |
| the note, its last sentence | It is mutual: you won't see when the people you hide it from are online either. | Это взаимно: вы тоже не увидите, когда в сети те, от кого вы это скрыли. | وهذا متبادل: لن ترى أنت أيضًا متى يكون من أخفيت ذلك عنهم متصلين. | 这是相互的：你向谁隐藏，就也看不到对方何时在线。 |
| the filter Online under Nobody, title | You don't see who is online | Вам не видно, кто в сети | لا ترى من هو متصل | 你看不到谁在线 |
| its body | In "Who sees that I'm online" you chose Nobody. It is mutual: you don't see who is online either. | В настройке «Кто видит, что я в сети» выбрано «Никто». Это взаимно: вы тоже не видите, кто в сети. | اخترت «لا أحد» في «من يرى أنني متصل». وهذا متبادل: أنت أيضًا لا ترى من هو متصل. | 你在“谁可以看到我在线”中选择了“没有人”。这是相互的：你也看不到谁在线。 |
| its button | Open the setting | Открыть настройку | فتح الإعداد | 打开设置 |
| last seen, hidden | last seen recently | был(а) недавно | آخر ظهور مؤخرًا | 最近上线 |
| | last seen within a week | был(а) на этой неделе | آخر ظهور خلال أسبوع | 一周内上线 |
| | last seen within a month | был(а) в этом месяце | آخر ظهور خلال شهر | 一个月内上线 |
| | last seen a long time ago | был(а) давно | آخر ظهور منذ مدة طويلة | 很久以前上线 |

The dot itself adds no visible word; its spoken "online" is the word every client has (`air_reach_live`).

## 9. Tests

`python3 -I tools/presence/build_presence_vectors.py` writes `presence_vectors.json` (21.12.2026, before the first
client's code); `--check` runs in `design/check.sh`. Every client's test reads every section:

| Section | What it holds |
|---|---|
| `flags` | the setting, and whom it asks |
| `sends` | an event (a contact online, their link moved, a member joined, a role given, a setting chosen) and the packets that go for it, as bytes, or none; the mark `changed` before and after |
| `refused` | one contact step by step while toxcore takes or refuses 163: what is handed to it at each |
| `packets` | bytes from a contact or a member: taken or dropped, and whether the sender asks before and after |
| `kept` | where a member's request stands, step by step: in memory, on disk, nowhere |
| `approximate` | whose presence is approximate, a member with a contact behind them among them |
| `named` | whether a contact away is said to be online in a group |
| `offered` | what stands before an act: as for somebody online, or as for somebody away |
| `dot` | the tile, the link, our node, approximate or not: whether the dot shows, and with it the place under Online |
| `words` | the approximate words at their edges (3, 7 and 30 days) |
| `order` | the member list with some of its members approximate |
| `list` | the chat list under a setting: never by presence since 22.12.2026 (§4), and what the empty filter Online says |
| `backupWrites`, `backupReads` | the key of the backup |

Every case of `packets` that toxcore carries was sent from one node of our toxcore to another, two processes on one
computer, and came byte for byte with the key of its sender (21.12.2026). toxcore itself takes no empty packet, nor one
to a contact that starts with no id of a custom packet.

Glue on each client: the dot on the tile in the list, the picker and the members (iOS snapshots light, dark, right to
left; the desktop's offscreen paint; Android's Robolectric render, labelled as not a device); the cost test of §4; with
O2, a fake contact's packet hides the dot and the words.

## 10. PARITY

| Id | Feature | Android | iOS | macOS | Windows | Linux |
|---|---|---|---|---|---|---|
| PRS-01 | The online dot on the tile of a person, in the list, the Forward picker and a group's members; no presence words in a row (DESIGN-online-badge.md) | no | part | part | part | part |
| PRS-02 | Who sees that I'm online: Everyone, My contacts, Nobody, honoured by Khandaq apps; what Tox still shows is said under it (DESIGN-online-badge.md) | no | no | no | no | no |
| PRS-03 | All of the chat list without sections by presence; who is online shows by the dot and the filter Online, and a change of presence moves no row (DESIGN-online-badge.md) | no | no | no | no | no |

PRS-01 is `part` on iOS and the desktop for their members' dots; Android has the dot in the words. PRS-02 was decided on
04.12.2026 (O2), PRS-03 on 22.12.2026 (O5). A prefix of their own, so that no id of the task 19 branches is taken
twice. They go into `docs/PARITY.md` with the first client commit; PRS-03 with this contract.

## 11. Decisions (04.12.2026)

Decided by the lead on 04.12.2026; the owner may change them later. O1 is the row's layout in each client; O2 and O4
are the setting and its packets (an exception list would ride the same packet 163); O3 is one check where the words of
§6 are chosen.

| | Question | Decided | Other way |
|---|---|---|---|
| O1 | The row of the list | the dot on the tile; the dot and the word beside the name go | the dot on the tile, and the words stay |
| O2 | The setting the owner asked for | yes, as a request Khandaq apps honour, with the note of §6 that says plainly what it cannot hide | no setting: Tox shows the connection anyway, the dot for everyone |
| O3 | Mutual, as the first way of §1 | yes | no: hiding mine does not hide theirs |
| O4 | Exceptions per contact | later | in the first version, lists of contacts |
| O5 | The sections Online now and Offline of All (22.12.2026, the owner's task 36: the rows jumped as a phone connected) | they go on every client; presence shows by the dot and the filter Online (§4) | they stay, and the rows move between them |

**design/DESIGN.md changes with O2.** Task 19 A (branch `t19a/desktop-presence`, not on master on 04.12.2026) writes
there: "Tox shows the connection to every friend anyway, so there is no setting to hide presence." That sentence
becomes: "Tox shows the connection to every contact and group member anyway. Settings > Privacy > Who sees that I'm
online asks the other Khandaq apps not to show it, and says under the switch what it cannot hide
(docs/DESIGN-online-badge.md §5, §6)." Whichever lands later writes the new sentence: the task 19 A commit when it
merges after this contract, else the first PRS-02 commit.

**Order:** one commit per client, the dot first (PRS-01: Android moves its members' dot onto the tile; all three put
it on the rows), then the setting (PRS-02) with its packets, the phones first (21.12.2026, phones before the desktop in
everything): Android, then iOS, then the desktop.

## 12. The setting to the byte (PRS-02, 21.12.2026)

Written before the first client's code, for both phones: Android first, then iOS, the desktop after them. The rules are
the lead's decisions of 21.12.2026 (12.11). The reference and the cases are `tools/presence/` (§9): where this text and
the vectors disagree, the vectors win and the text gets fixed.

**To ask** means here: to ask the other Khandaq apps not to show that we are online. The setting is `everyone` (asks
nobody), `contacts` (My contacts: asks the members of groups) or `nobody` (asks contacts and members).

**The mark `changed`** says that the setting of this profile was changed at some time. It is kept with the setting and
never taken back. A profile without it sends neither packet to anybody. With it the current flags go at every
connection, `00` too: somebody who was away when the person went back to Everyone would else keep the request for ever.

### 12.1 To a contact: packet 163

```
A3 | 4B 51 ("KQ") | 01 | flags                         5 bytes
```

1. A friend custom lossless packet. Bit 0 of the flags: do not show that I am online. Bits 1 to 7 are sent as 0, so only
   `A3 4B 51 01 00` and `A3 4B 51 01 01` are ever sent.
2. It goes to a contact once per connection: when their link comes up, from none to a relay or a direct one. A link that
   moves between the two is the same connection. This is the rule of packet 161 (DESIGN-contact-ids.md).
3. When a change of the setting changes what contacts are asked (to or from `nobody`), it goes at once to every contact
   online. A change that does not sends no 163.
4. Never to a push relay, which is a friend for toxcore and no contact.
5. **toxcore refuses it** while its queue for that contact is full (`SENDQ`). The client then tries again about once a
   second, with the flags of that moment, until toxcore takes it or the contact's link goes. Packet 161 waits for the
   next connection; here that would be a whole session on view. (Seen: refused behind 74 packets of 1300 bytes, taken a
   second later.)

### 12.2 To a group: packet `0x72`

```
66 77 88 11 34 35 | 01 | 72 | flags                    9 bytes
```

1. An NGC custom packet, lossless, with the same flags. Who sent it is the key toxcore gives for the peer; the packet
   names nobody.
2. **To each member as toxcore says they joined** (`peer_join`), as a private custom packet. At our own join toxcore
   says so of every member there, one after another, so our own join needs nothing more. It goes in that very moment,
   not with the packets of a join that wait 5 to 11 seconds: that long the person would be on view.
3. **To the whole group**, as a custom packet, only when a change of the setting changes what members are asked (to or
   from `everyone`), in every group connected then. A group that is not connected hears it by rule 2 once it is.
4. A private one that toxcore refuses goes at the next join. That is rare: as somebody joins, hardly anything is queued
   for them yet.
5. **On the way in** it is read by the key alone and needs no row of the member, for it may come before the join of its
   sender: whoever confirms the other first sends it at once, and toxcore holds back what an unconfirmed peer
   broadcasts, not their custom packets. (Three nodes of our toxcore: 4 of 10 packets came before the join event, in the
   same moment or up to a second earlier, and toxcore gave the key of the sender each time.) It is read before the
   checks of a member hidden or muted here: they stay in the member list with their presence
   (DESIGN-group-mentions-hidden.md 3.3, rule 7).
6. **An observer cannot ask** (§5). Given a role, they are heard at the next join of either side and at the next change
   of the setting: toxcore reports no join when a role is given, and nothing is sent for it.

### 12.3 What is wrong or not known

| What comes | What a client does |
|---|---|
| another length: 4 or 6 bytes, 8 or 10 | drops it |
| another mark than `KQ`, another header, another id | drops it |
| version `00`, `02` or later | drops it: a later version comes with rules of its own |
| bits 1 to 7 set | ignores them: `FE` reads as `00`, `03` and `FF` as `01` |

Dropped: what was kept of the sender stays as it was, nothing is written, nothing shows, no line in a chat. A packet
that says what is kept already writes nothing and draws nothing either, so a copy does no harm.

### 12.4 An older Khandaq and other Tox apps

Neither packet does anything there: no words, no crash, no line in a chat. The person shows as online, as before (§5).
Read in the sources of the last releases before this section:

| | Packet 163 | Packet `01 72` |
|---|---|---|
| Android 0.2.116 and 0.2.117 | toxcore drops it: the id has no callback (`MainActivity.register_khandaq_lossless_pktids` and `jni-c-toxcore.c`) | passes every check of the two group callbacks of `MainActivity` and ends there, with no line in the log |
| iOS 1.4.43 | objcTox returns at the first id it does not know (`OCTTox.m`, `if (pktType != 181)`) | the log line of any custom packet, then `default: break` (`OCTNgcGroupFileTransfer`, and `OCTNgcGroupHistSync` for a private one). One side effect, up to 1.4.43: `OCTNgcGroupFileTransfer` took any packet of version 1 for the data of a file and held toxcore's fast pace for 30 seconds. Since 21.12.2026 only the four packets of a file hold it (docs/POWER.md, step 4b), in a build that goes out before the first phone that sends `0x72` |
| Desktop 0.2.116 | handed to toxext, which takes only packets that start with its own mark (`CoreExt::onLosslessPacket`) | ends in `Core::handleNgcFileTransferPacket`, which knows no such id |

### 12.5 What is kept

1. **That a contact asks**, on disk, by their key, as their ID of packet 161 is. Each packet replaces it, and it goes
   with the contact.
2. **That a member asks**, on disk, by the group and their key in it, once the member has a row here (a *known* key,
   docs/MEMBERS.md). Both phones write that row at every join: Android in the join itself, iOS with the read of the
   peers it asks for, within a quarter of a second. A request that comes before it (12.2, rule 5) waits in memory and
   goes to disk with the row, never without one: a stranger who comes with a new key each time adds nothing here beyond
   the rows of members. Each packet replaces it. It stays while the member is offline or an observer. It goes when the
   member is *gone* (left or removed) and with the group; one who comes back says it again.
3. Only the request is written: `00` takes the record away, so one who never said anything and one who may be shown are
   the same.
4. **Dates stay exact on disk.** What shows of somebody who asks is worked out at the moment it shows (12.7), after a
   restart too, and is exact again as soon as they say `00`.
5. The setting, its mark and the requests stand in the profile's own encrypted store, not in the settings of the phone or
   the computer: each profile has its own.
   - **Android:** the profile's database, beside its block list.
   - **iOS:** the profile's Realm, which is open before toxcore starts. The setting, the mark and the time of a restore
     stand in its table of keys and values, where the default of auto-delete is; a contact's request in their row, a
     member's in theirs (schema 54). Not beside the block list: that is a sealed file of its own, which opens only once
     toxcore runs.
6. Somebody who asked while our app was not running is heard at the first connection of the two. Until then this device
   says what it has: of one away, the exact time from before they asked (§7).

### 12.6 Two notions: the connection, and what is shown

1. **A contact's presence is approximate** when they ask; when we ask contacts (`nobody`): it is mutual (O3); or while
   all this device has of them is a time from before the profile was restored or imported (12.9, rule 3).
2. **A member's presence is approximate** when they ask, or when we ask members (`contacts` and `nobody`). Where a
   contact of ours stands behind the member (the link of the group exchange), the contact is heard first:
   - **while the link with that contact is up, the contact alone decides**, by rule 1. The member's own packet and what
     we ask of members do not count then: else somebody who chose My contacts would be "online" in our chat list and
     "last seen recently" in the group;
   - **while it is not**, the careful rule: approximate when either of the two asks, or we do.
3. Approximate changes what is shown and nothing of the connection:

| The connection, as toxcore has it: no request changes it | What is shown: approximate for one who asks |
|---|---|
| sending and the tray of messages in transit ("Goes when Contact is online"), delivered and read marks | the dot (§3): none |
| files: what one waits for, who can send it | the words, wherever a person stands: those of 12.7 in place of "online", "connecting", away, busy and any time last seen |
| calls | the order and the sections of lists (rule 5) |
| invitations: what one waits for, whether the inviter is there | the filter Online of the chat list (12.8) |
| what comes of an act: it waits, it did not go, they are not in the group now | what stands before an act, "gets the invitation once online" under a name in Invite among it: as for somebody online (rule 8) |
| the counts of a group, who gets a message there now, what stops Send there (docs/MEMBERS.md) | the row of the dossier on the direct link or the relay: not there |
| typing: it has a switch of its own | a note or a notification that somebody came online, "joined the group" of a member this device knew already among them: none |

   A screen reader says the words that show, and "online" of nobody approximate.
4. **"online in «Book club»"** (inbox #81), said of a contact who is away, shows only when neither the contact nor the
   member who stands for them in that group is approximate.
5. **Order.** Wherever people stand by presence (the member list, the list of `@`, moderators to write to, Invite, New
   group, sharing), somebody approximate stands as somebody offline without a date: after those with one, by name.
   Neither their link nor their time moves a row. The chat list stands by presence nowhere (§4), and under its filter
   Online they are not. Which part of the member list a member stands in, the current ones or "Not seen for a long
   time", goes by the date still: it says no more than the words do.
6. A packet, a change of our own setting, or the link of the contact behind a member coming up or going shows at once in
   what is open. **A list open to choose from (Forward, Invite, New group) keeps its rows where they stand:** the dot and
   the words change in place, as they do with presence itself, so that no row moves under a finger. The new order is
   there when the list opens next.
7. While our own node is not online nothing is said of anybody's presence, approximate or not (NET-01). Our own row in a
   member list never changes. A contact who has not answered our request keeps "waiting for a reply". A contact a
   restore or the import of a Tox save brought never reads so, though toxcore adds each of them again as never seen:
   the save tells who had answered (12.9, rule 3).
8. **Before an act nothing tells it; what comes of the act does.** Whatever stands on the screen before a tap reads for
   somebody approximate as for somebody online, only without that word: no line says that they are away, and no button
   or item of a menu is dimmed or missing for it. Once the person has acted, the truth is said as ever: it waits in the
   tray, it did not go, they are not in the group now. One rule for every client (the vectors: `offered`). The places
   it changes:

| Where | Of somebody away, as today | Of somebody approximate, connected or not |
|---|---|---|
| Invite and New group, the line under a name | "gets the invitation once online" | no such line. The toast after the tap counts the invitations that wait, and the note under the list names nobody: both stay |
| the card of an invitation to a group | "You can join once Inviter is online." | not on the card. Join says it when the inviter is not there |
| a private message to a member (iOS) | "Member is offline: write when they are back", Send dimmed | no line, Send on. What did not go stays in the field and says so under it, as on Android for everybody |
| the menu and the page of a member (docs/GROUP-SETTINGS.md section 7) | no Write privately, no change of role, no Remove | what a member toxcore lists has. When it does not list them as one is chosen, rule 4 there: "Member is not in the group now" |
| a file of theirs that stopped coming (docs/LARGE-FILES.md 11.2) | "Sender is offline. Download it again when they are back." | "Nothing came from Sender for a minute." (`silence`) |
| joining a group by its ID (Android) | "2 contacts online will be asked to let you in", or "No contact is online to let you in yet" | not counted. When the count is 0 and one of the contacts is approximate, the words of the iPhone, which count nobody: "The group is found once one of its members is online…" (`air_join_how`) |
| the card of a contact on the iPad | Call and Video call dimmed | both on. A call that cannot go says so after the tap |

   Forward has nothing before the tap but the dot and the words of 12.7. In a chat the buttons of a call are on for
   everybody already, and "Contact is offline: the call will not get through" comes after the tap, so that stays.

### 12.7 The approximate words

| Vectors | Words | Online now, or last seen |
|---|---|---|
| `recently` | last seen recently | up to 3 days ago; a date in the future too (a clock moved back) |
| `week` | last seen within a week | up to 7 days ago |
| `month` | last seen within a month | up to 30 days ago |
| `long` | last seen a long time ago | longer ago, or no date |

The last millisecond of each belongs to it. 30 days are the edge of *recent* in docs/MEMBERS.md, so "last seen a long
time ago" and the heading "Not seen for a long time" say the same.

### 12.8 The chat list when we ask everybody (`nobody`)

By the mutual rule no contact's presence shows then, so nothing in the list may say Online or Offline:

1. **All:** the sections of every setting (§4), with no dot on any tile.
2. **The filter Online:** the pill stays where it is, so that no other pill moves and a kept filter needs no case of its
   own. It shows no row and says why, in an empty state of its own, `presenceHidden` (the words: §8), never "Nobody
   online". Its button opens the setting. It says so while our own node is offline too, since waiting would not help.
   With a search it is "Nothing found", as with every filter.
3. `contacts` changes nothing here: we see our contacts as they show themselves.

docs/DESIGN-chatlist-online-filter.md, section 4, and version 2 of its vectors take this over in the commits that bring
the setting; until both phones have it the cases stand here (`list`).

### 12.9 The backup, a profile from a file, the second space

1. **The setting is in the backup**: the optional key `onlineSeenBy` of the section `profile`
   (docs/PROFILE-BACKUP.md 4.3), `"everyone"`, `"contacts"` or `"nobody"`, written only with the mark `changed`. Read
   receipts and typing are left out there where a phone keeps them per phone; this setting is the profile's, and what
   others were told of it. Without the key a restored phone says Everyone in Settings to somebody who had chosen Nobody:
   those who keep the old request do not show them, whoever they meet from then on does. A reader keeps only these three
   values and leaves any other out; an older reader skips the key.
2. **A restore, and the import of a Tox save, sets the mark `changed`**, whatever the file says, before toxcore starts.
   What was said after the file was made nobody here knows: a contact may keep a request that Settings no longer show,
   and only a packet corrects it.
3. **What others asked is not in the backup.** It comes again at the first connection with each. Until then one exact
   thing could show: the Tox save holds when each contact was last online, and every client reads it. So a time
   from before the restore or the import shows approximately, whoever it is of: what they asked nobody here knows yet.
   Android (27.12.2026) reads it at the first open of the profile, before toxcore starts, and keeps it apart from its
   own dates until the contact's first link here (`air_restored_contacts` in the profile's database); until then it
   kept no date of a contact from before, but the time of the save is approximate, and the exact one comes only with
   this device's own link, by the rules of PRS-02. A contact the save kept without a time (status 3, never online
   since added) reads as away a long time ago, and only a contact who had not answered as our request (12.6, rule 7).
   **Open (27.12.2026): such a contact on iOS and the desktop** still reads as our request, "waiting for a reply":
   telling it by the status the save keeps, as Android does, is their next step.
   **Open (22.12.2026): the dates of members.** Android forgets those of contacts then
   (`HelperFriend.forget_last_seen_dates`); those of members it keeps where its database outlives the restore, so until
   a member's packet comes a time of theirs from before can show exactly. Forgetting them waits: elsewhere they may
   decide who counts as a member this device knew already, and wiping them could reach further than presence.
4. **The second space** is a profile of its own (DESIGN-spaces.md 13.1): it begins with Everyone and without the mark,
   as any new profile, keeps its setting and what others asked in its own store, and is in no backup. Neither space
   shows or changes anything of the other's.
5. **An iPhone restored from an iCloud or Finder backup** has the whole profile back as it was that day, the setting, its
   mark and what others asked, and nothing says that it is not that day's. Somebody who chose Nobody later sees Everyone
   in Settings, and without the mark their contacts keep the request for ever. So iOS puts a file into the folder of the
   profile that those backups leave out (`isExcludedFromBackup`), then writes in the profile's store that it is there. At
   each start, before toxcore starts:

   | The store says that the file is there | It is | What it means | What iOS does |
   |---|---|---|---|
   | no | either way | a new profile, or one of a version before this rule: no restore | puts the file, writes it down, and nothing else |
   | yes | there | the same iPhone | nothing |
   | yes | not there | restored | sets the mark `changed` (rule 2), takes this moment for the time of the restore (rule 3), and puts the file again |

   The file comes before the writing: an app killed between the two is no restore at its next start. A copy straight from
   one iPhone to another is of that very moment; if the file stays behind there as well, the mark is set for nothing,
   which does no harm. The second space is in no backup. Android's profile is in none and in no copy to another phone
   (`allowBackup`, `data_extraction_rules.xml`), so it needs no such file.
6. **On iOS an imported Tox save has no store yet:** it is made before the profile opens, as the restore of a backup
   makes its own, so that the mark and the time are there before toxcore starts.

### 12.10 One gap in toxcore

When a member's app makes a new handshake while a `0x72` is on its way to them, the packet is lost, and no join is
reported to send it again: they see us online until the next connection. toxcore sends again only the packets that
`unsent_packet_goes_again()` names (`group_chats.c`, a rule of ours). `case 0x0172` belongs there: a copy does no harm
(12.3). It goes in with the next change of toxcore, in all its copies at once, not for this alone.

### 12.11 Decided on 21.12.2026

The lead's word on what this section had left open:

| | Decided | Where |
|---|---|---|
| P1 | the contact behind a member speaks for them while that contact is connected to us; else either of the two, or we | 12.6, rule 2 |
| P2 | under Nobody one section, Chats, and the filter Online says why it is empty | 12.8 |
| P3 | the setting is in the backup; a restore or an import sets the mark, and a time from before it shows approximately | 12.9 |
| P4 | the note under the setting says that it is mutual | §8 |
| P5 | `0x0172` goes again after a new handshake, with the next change of toxcore, in all its copies | 12.10 |
| P6 | a member's request goes to disk only with the row of the member | 12.5, rule 2 |
| P7 | what stands before an act tells nothing of somebody approximate, by one rule for every such place | 12.6, rule 8 |
| P8 | an iPhone back from an iCloud or Finder backup counts as restored | 12.9, rule 5 |
