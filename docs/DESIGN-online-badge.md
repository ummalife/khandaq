# The online dot on a tile, and who sees that I am online (v1)

Inbox #127 (testers' ideas, Android, 01.12.2026; taken by the owner on 03.12.2026): a mark that a person is online,
as in Telegram. The owner's condition: an online status only with a setting of who sees it.

**Status:** contract for every client; its choices were decided on 04.12.2026 (§11), and the clients start after the
chat list badges of task 19 B. The setting (§6) is a request that Khandaq apps honour, because Tox does not let any
client hide that a person is connected; what it can and cannot do is §5.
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
| Our own status | the control is hidden (`res/layout/activity_main.xml:113-117`) | `ChangeUserStatusController` is never opened | Online, Away, Busy from the band, and away when idle (`widget/widget.cpp:5466-5485`, `:5558-5580`) |
| What others see of us, as a setting | read receipts, typing (`SettingsTabFragment.java:186-199`) | the same (`AirSettingsScreens.swift:270-278`) | the same, and keeping the history (`widget/air/airsettingspage.cpp:1455-1475`) |
| A change of one person's presence costs | a rebuild of the whole list after 120 ms, at most one per 400 ms, then a diff (`AirRepository.java:67-68`, `:539-636`) | a rebuild of the whole list once per run loop, an unread query per chat in it, then every visible cell configured again (`AirListDataSource.swift:263-355`, `ChatListContent.swift:122-150`); a 60 s timer | a rebuild of the whole snapshot after 30 ms, then an animated diff (`widget/air/aircontroller.cpp:169-200`, `airlistview.cpp:337-352`); a 30 s tick |

Task 19 A (branches `t19a/*`, not on master) takes the band, the day strip, the hours a contact was seen and the "now"
of groups away, and writes into design/DESIGN.md: "Tox shows the connection to every friend anyway, so there is no
setting to hide presence." It keeps the dot and the word of a row, the sections and the members' dots.

So the dot the testers asked for is there, beside the name; Telegram puts it on the picture, and the members' lists
of iOS and the desktop do so already.

## 1. What the others do

- **Telegram:** a green dot on the picture of a person online, in the list of chats and of members; "online" or "last
  seen" under the name in a chat. Settings > Privacy > Last Seen & Online: Everybody, My Contacts or Nobody, with
  exceptions both ways. It is mutual: who does not show their last seen to someone does not see theirs, and sees an
  approximate word instead: recently (a minute to about three days), within a week, within a month, a long time ago
  ([Telegram](https://telegram.org/blog/privacy-revolution)). Its server holds the presence and gives each person only
  what the setting allows.
- **WhatsApp:** no dot; "online" or "last seen" under the name in a chat. Last seen and online: Everyone, My contacts,
  My contacts except, Nobody; who sees that I am online: Everyone or the same as last seen. Mutual for last seen. Its
  server enforces it.
- **Signal:** shows no presence at all.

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
nothing more of presence; "5 min ago" is said by the line under the name in the chat (task 19 A), as in Telegram. The
sections Online now and Offline stay as they are: they belong to the task on sorting the list by presence, and this
task does not move a row.

- **Cost:** a change of one person's presence repaints the tile of that row and nothing else: the dot reads what the
  list already holds, no query is added. Without the words a row has nothing that ages by the minute, so the 60 s and
  30 s refreshes of the list are no longer needed for its rows (for the sorting task to take). A test on each client:
  one contact going online changes one row (counted binds or paints) beyond what the sections move.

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
  "offline for 25 minutes", the approximate words of Telegram: "last seen recently" (online now or within three days),
  "last seen within a week", "within a month", "a long time ago"; in a group's member list the same words, and the
  member stands among the offline ones by name, not first among the online ones.
- **What stays:** the counts of a group ("128 members, 37 online") and the hints that stop Send count real connections,
  because they say who gets a message (docs/MEMBERS.md); in a small group the count can tell who is online. The tray,
  delivery, calls: §5.
- **Mutual (O3),** as in Telegram: who asks contacts (Nobody) sees the approximate words for every contact, and
  who asks members (My contacts or Nobody) sees them for every member; the dot goes too.
- **Exceptions (O4):** "never show to" and "always show to" lists of contacts are possible on the same packet (it goes
  to each contact separately); later, not in the first version.

### The wire (with the decision; the vectors come with the first client commit)

- **To a contact:** a friend custom lossless packet in the shape of 161 and 186 to 191 (`[id] 'K' 'Q' [version]`,
  DESIGN-contact-ids.md §1): `A3 4B 51 01 <flags>`, 5 bytes exactly; id 163, which no client uses (they use 161,
  162, 172, 175 to 179, 181 to 191; 164 is taken by docs/LARGE-FILES.md §10). Flags bit 0: do not show that I am online; bits 1 to 7: 0 when sent, ignored when
  read. Sent to a contact each time it comes online, and to every contact online when the setting changes. The
  receiver keeps it per contact on disk (the words of last seen need it while the contact is offline) and replaces it
  with each packet; a contact who never sent one is shown. Any other length or version is dropped.
- **To a group:** an NGC custom packet with the header of every Khandaq NGC packet (DESIGN-group-contacts-private-
  mentions.md §1): `66 77 88 11 34 35 01 72 <flags>`, 9 bytes, the same flags. Sent lossless to the group once our
  join is connected and when the setting changes, and as a private custom packet to each member who joins. The
  receiver keeps it in memory per group and member key; a member who never sent one is shown. `0x72` goes into the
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
| last seen, hidden | last seen recently | был(а) недавно | آخر ظهور مؤخرًا | 最近上线 |
| | last seen within a week | был(а) на этой неделе | آخر ظهور خلال أسبوع | 一周内上线 |
| | last seen within a month | был(а) в этом месяце | آخر ظهور خلال شهر | 一个月内上线 |
| | last seen a long time ago | был(а) давно | آخر ظهور منذ مدة طويلة | 很久以前上线 |

The dot itself adds no visible word; its spoken "online" is the word every client has (`air_reach_live`).

## 9. Tests

`tools/presence/build_presence_vectors.py` writes `presence_vectors.json` with the first client commit:

| Section | The function | Cases |
|---|---|---|
| `dot` | the kind of tile (person, member, group, Saved, Community, request, own), the connection, our node, the request of the person, mutual or not | where a dot shows and where it never does; our node offline; a member of a group not connected |
| `words` | last seen, now, hidden or not | the four approximate words at their edges (3 days, 7 days, 30 days) |
| `flags` | the setting | what goes to contacts and to groups |
| `packets` | bytes | 163 and `0x72` as sent; a wrong length, version or id dropped; unknown bits ignored |

Glue on each client: the dot on the tile in the list, the picker and the members (iOS snapshots light, dark, right to
left; the desktop's offscreen paint; Android's Robolectric render, labelled as not a device); the cost test of §4; with
O2, a fake contact's packet hides the dot and the words.

## 10. PARITY

| Id | Feature | Android | iOS | macOS | Windows | Linux |
|---|---|---|---|---|---|---|
| PRS-01 | The online dot on the tile of a person, in the list, the Forward picker and a group's members; no presence words in a row (DESIGN-online-badge.md) | no | part | part | part | part |
| PRS-02 | Who sees that I'm online: Everyone, My contacts, Nobody, honoured by Khandaq apps; what Tox still shows is said under it (DESIGN-online-badge.md) | no | no | no | no | no |

PRS-01 is `part` on iOS and the desktop for their members' dots; Android has the dot in the words. PRS-02 was decided on
04.12.2026 (O2). A prefix of their own, so that no id of the task 19 branches is taken twice. They go into
`docs/PARITY.md` with the first client commit.

## 11. Decisions (04.12.2026)

Decided by the lead on 04.12.2026; the owner may change them later. O1 is the row's layout in each client; O2 and O4
are the setting and its packets (an exception list would ride the same packet 163); O3 is one check where the words of
§6 are chosen.

| | Question | Decided | Other way |
|---|---|---|---|
| O1 | The row of the list | the dot on the tile; the dot and the word beside the name go | the dot on the tile, and the words stay |
| O2 | The setting the owner asked for | yes, as a request Khandaq apps honour, with the note of §6 that says plainly what it cannot hide | no setting: Tox shows the connection anyway, the dot for everyone |
| O3 | Mutual, as Telegram | yes | no: hiding mine does not hide theirs |
| O4 | Exceptions per contact | later | in the first version, lists of contacts |

**design/DESIGN.md changes with O2.** Task 19 A (branch `t19a/desktop-presence`, not on master on 04.12.2026) writes
there: "Tox shows the connection to every friend anyway, so there is no setting to hide presence." That sentence
becomes: "Tox shows the connection to every contact and group member anyway. Settings > Privacy > Who sees that I'm
online asks the other Khandaq apps not to show it, and says under the switch what it cannot hide
(docs/DESIGN-online-badge.md §5, §6)." Whichever lands later writes the new sentence: the task 19 A commit when it
merges after this contract, else the first PRS-02 commit.

**Order:** one commit per client, the dot first (PRS-01: Android moves its members' dot onto the tile; all three put
it on the rows), then the setting (PRS-02) with its packets, the desktop first (it holds the status code already), then
Android and iOS.
