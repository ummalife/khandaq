# Groups: notify only on mentions (GRP-08), hide a member's messages (GRP-09)

Version 1, 10.12.2026, written against master `8a066f6fd` from what the desktop does (Settings > Notifications
"Only when someone mentions you", `airsettingspage.cpp`, `Air::groupEntryNotifies`, `Widget::newGroupMessageAlert`;
the member menu of the group dossier "Hide their messages", `AirGroupDossier::memberHideRequested`, Settings > Privacy
"Hidden in groups", `AirHiddenMembers`), with the coordinator's decisions of 10.12 where the desktop is not what a
person expects (section 3.1). Both features are per device and never travel: nothing here is sent to anyone, but the
one field `m` of a push preview (section 4).

| File | What |
|---|---|
| `docs/DESIGN-group-mentions-hidden.md` | this document |
| `tools/groups/build_attention_vectors.py` | the reference (Python, standard library) and the cases |
| `tools/groups/attention_vectors.json` | the vectors the clients' tests read; `python3 -I tools/groups/build_attention_vectors.py --check` checks them |
| `tools/groups/build_mention_vectors.py` | the reference of "Mentions us" (section 1) and its cases |
| `tools/groups/mention_vectors.json` | its vectors; `python3 -I tools/groups/build_mention_vectors.py --check` checks them |

The words MUST / SHOULD are used as usual. Where this document and the vectors disagree, the vectors win and the
document gets fixed.

## 1. Words

- **Mentions us:** a message of a group from another member that names us in one of two ways (GRP-38; the cases are
  `tools/groups/mention_vectors.json`):
  1. **By its block.** Its mention block (`DESIGN-group-contacts-private-mentions.md` §3) lists our key in this group
     with a handle of ours. A handle of ours is the handle of our name there (docs/NAMES.md §4), alone or with `_` and
     the first 4 or 8 hex of our own key, in any case of its letters; our handle in the group, the one this device
     makes, is one of them. A device that lists other members than this one makes another: one that lists no member
     of our name sends the bare handle, one that lists such a member we do not list sends a suffix. Our key with any
     other handle names nobody, and a suffix of another key is no handle of ours. On the phones our key in this group
     is also each key this profile had there before a rejoin (`OwnGroupKeys` on Android, `OCTGroupOwnKeys` on iOS), as
     the chat list counts them (DESIGN-chatlist-badges.md §2.2), while the group gives us a key now. Such a key names
     us by itself, with any handle: no member has an earlier key, so no handle can be derived for it, and one from the
     name we have now would miss a mention made before a rename. The desktop keeps no earlier key.
  2. **By its own words.** Its own words hold a whole `@` token that is a handle of ours, unless an entry of the block
     gives that token to another key. An entry counts for that with a key of 64 hex and a handle docs/NAMES.md §4
     takes, whatever handle this device makes for that key: the sender says whom the token names. A token is the
     longest run of letters, marks, digits and `_` after an `@` (`@([\p{L}\p{M}\p{N}_]+)`, as §3 "Sending" reads it),
     so `@Sam` is not found in `@Sami`. This catches a mention whose block did not come: a composer leaves the block
     out when the head does not fit, and older clients sent none.

  The own words of a text are those after the block of a topic, the head and the quote of a reply (MSG-18) and the
  mention block. A forward has none: its header lines (`tools/forwards`) say whom it came from, and the words after
  them were written for another chat, where handles name the members of that group and those they mention heard of
  it there. Whoever forwards it and wants to call someone writes a message of their own. So the line of a forwarded
  file mentions nobody either. Our name without an `@`, and our key in the words, mention nobody. It is the same test
  that lets a mention through a muted group (docs/SOUNDS.md, rule 11), that colours the message and, on the phones,
  that holds toxcore's pace for a text to us (PWR-01). A reply to a message of ours is no mention here (it is one for
  the `@` mark of the chat list, DESIGN-chatlist-badges.md §2.2, which this document does not change).
- **Private to us:** an NGC private message a member sent us in the group (`DESIGN-group-contacts-private-mentions.md`
  §2).
- **A reaction to ours:** a member's reaction to a message of ours in the group.
- **On the screen:** the group's log is on the screen as design/DESIGN.md says ("Unread messages.", MSG-16).
- **Hidden member:** a key on this profile's list of hidden members (section 3). A member's key is theirs in one
  group only, so hiding is in effect per group.

## 2. Only when someone mentions you (GRP-08)

1. **Where.** Settings > Notifications, under a title **Groups**, one switch **Only when someone mentions you** with
   the line under it **Other group messages are counted without a sound or a notification.** It is off by default.
   While **Notify about new messages** is off (or the notification level is Off, DESIGN-spaces.md 9.2) the switch is
   shown disabled with the value it keeps.
2. **Stored** with the profile on this device, one switch for all its groups, never sent:
   - Android: the app's preferences (one set per space, so per profile), key `khandaq_group_mentions_only`, boolean,
     default `false`;
   - iOS: `UserDefaults` under `user-info/group-mentions-only`, default `false`, and in the push extension's shared
     record (as the sound set, docs/SOUNDS.md rule 14), since the extension decides on a push alone;
   - the desktop: `Notifications/groupMentionsOnly` of the profile's settings (`<profile>.ini`), boolean. Before
     10.12.2026 it was the computer's, `GUI/groupAlwaysNotify` of `khandaq.ini`, kept inverted (`true` = the switch
     off): a profile without its own value takes that one the first time it opens, a new profile starts with the
     switch off, and `khandaq.ini` keeps the old value as it was for older builds and the other profiles.
3. **With the switch on**, a text, file, voice message, video message or album that comes to a group and does not
   mention us is counted unread as any other (the chat list's count, the unread line of the log), but makes no sound,
   no vibration, no system notification, no in-app band, no tray or taskbar mark and no flash. It does not count for
   the burst clock of docs/SOUNDS.md rule 4. Files never mention anyone, so a file alone is always quiet; the caption
   of an album is a text and mentions as one, and the line of a forwarded file (docs/DESIGN-forward-multi.md 5.1) is
   a forward, which mentions nobody (section 1). A caption that came in the fields of its file's BEGIN
   (docs/LARGE-FILES.md 11.4) makes no notification of its own: when it mentions us, the notification of its file is
   that of a mention. An album whose caption mentions us notifies once, as a mention (DESIGN-media-albums.md 5.5).
4. **What still notifies** with the switch on, by the rules that hold without it (mutes, levels, the chat on the
   screen):
   - a message that mentions us, in every group, Khandaq Community included (in Khandaq Community a mention still
     does not break a mute, `KhandaqCommunity.mentionBreaksMute`);
   - a message private to us;
   - a reaction to ours.
5. **The chat on the screen** is unchanged: a message of its group plays `message_in` as before (docs/SOUNDS.md
   rule 7) and posts nothing; it is read where it lands.
6. **The mutes win.** A group muted for a time or for good stays quiet as docs/SOUNDS.md rule 11 says, with the
   switch on or off; a member muted in the group ("Mute in this group") stays quiet too.
7. **History.** A row the group's history brings (sync, relay, a new member's session) never notifies on the desktop
   and iOS; Android notifies a few within its budget (`NgcHistorySyncBudget`). With the switch on such a row
   notifies on Android only when it mentions us.
8. **The app icon's badge.** With the switch on, a group adds to the badge only through what would notify (its unread
   mentions of us, messages private to us and new reactions to ours); its other unread messages count in the chat
   list only. iOS counts its badge so. Android has no count of its own: the launcher's dot and number come from the
   notifications posted, so they follow rule 3 by themselves. The desktop marks its tray and taskbar only with a
   notification, so it follows rule 3 too.
9. **Turning it on or off** changes nothing already posted and nothing already counted; it holds from the next
   message.

## 3. Hide their messages (GRP-09)

### 3.1 What the desktop did and why it changes

The desktop put the member's key on qTox's `blackList` (Privacy/blackList of the profile's settings) and dropped
everything of that key as it came: never stored, so "Show their messages" brought nothing back, while their messages
of before stayed in the log. A person who hides someone expects their messages, old ones included, to go from the
log, and Show to bring them all back. Decision of 10.12 (coordinator): hiding is a filter of what is **shown**, not a
drop of what comes. The desktop moved to it on 10.12.2026 (section 6); what it dropped before is not on the device.

### 3.2 Where

1. **Hide.** The member menu (the sheet or menu of a member's row in the group's dossier) offers **Hide their
   messages** for any member but ourselves, also one who left (the desktop: a key not listed now). On a hidden member
   it reads **Show their messages**. A toast says **%1: messages hidden on this device** or **%1: messages shown
   again** (%1 the member's name, isolated as docs/NAMES.md says).
2. **The list.** Settings > Privacy > **Hidden in groups**, after Blocked: its value is how many (or **None**), and the
   screen lists each hidden member (their name as this device knows it, the group's name where the client keeps it,
   the start of the key) with **Show their messages**; a tap shows them again at once, with the toast **Messages shown
   again**. Under the list: **Their messages are not shown in any group. The list is kept on this device only.** With
   nobody hidden: **Members whose messages you hide from a group's dossier appear here.**
3. **Stored** with the profile on this device, never sent, not in the profile file (PRF-01):
   - Android: the profile's database, `TRIFADatabaseGlobalsNew` row `group_hidden_members`, one line per member,
     `<group chat id, lowercase hex>:<member key, uppercase hex>`; the encrypted backup and the full export carry it
     with the database;
   - iOS: chosen by its port and written here by it;
   - the desktop: the profile's settings, `Privacy/hiddenMembers` (member keys in upper case, one per line). A
     profile without it takes, once, the keys of `Privacy/blackList`, the list of before, which is not written
     again; qTox's blackList had no other use.

### 3.3 While a member is hidden

Everything of theirs that comes is **kept** as it would be, and **not shown**:

1. **Their messages** (texts, files, voice messages, video messages, albums, messages private to us, live or brought
   by the history) are stored, are not in the group's log, its search, its files and media, or the private
   conversation with them, and are not the last line of the chat list's row (the row shows the newest message it
   shows). Messages of others stay whole, a reply quoting theirs included.
2. **Nothing counts.** Hiding marks their unread messages in that group read and takes the marks they made (the
   mentions of us in their messages, their new reactions to ours, DESIGN-chatlist-badges.md §2.1 rule 5 and §2.2
   rule 3); what they send while hidden is stored read and makes no mark. So Show adds nothing to the unread count.
3. **Nothing notifies:** no sound, no `message_in`, no notification, no band, no badge, with GRP-08 on or off.
4. **Their edits, deletions and reactions** apply to what is stored as they would; their reactions are not shown on
   any message and do not count in its reactions.
5. **Their files do not download by themselves.** A file of theirs is kept as an entry that waits for a tap, as a
   file of Khandaq Community does (docs/LARGE-FILES.md section 2), whatever its size and the download setting; after
   Show it stands not downloaded until tapped. A voice message of theirs waits too.
6. **Their voice** in a group call is not played.
7. **Unchanged:** they stay in the member list with their role and presence; their joins, leaves and name changes
   make the group's lines as before; they can be mentioned; delivery receipts go to them and theirs count as for
   anyone, so nothing tells them they are hidden. An offer of theirs to become a contact through the group is not
   taken (as from a blocked key). Their accept of an offer we made to them is taken, as from anyone: the offer was
   ours, and hiding their messages in a group does not quietly undo what we started (decision of 13.12).
8. **Pushes.** A friend whose member is hidden in a group is not woken by us for it and we are not woken by it: the
   group leaves our 190/03 set for that friend as for a member muted there (docs/PUSH_PREVIEWS.md "Group message
   wakes"), sent again a little after a hide or a show.
9. **Not toxcore's ignore.** No client calls `tox_group_set_ignore`: it is per peer number, lost on a restart and
   would drop what this section keeps.

### 3.4 Show their messages

Taking the key off the list shows at once, in their places, everything of theirs that is stored: what came before
the hide and what came while hidden; their reactions show again. Files that waited stand not downloaded. Nothing that
was marked read becomes unread again.

## 4. Push previews (the phones)

1. **The sender** of a group text that wakes a contact (docs/PUSH_PREVIEWS.md "Group message wakes") puts `"m": 1`
   in that contact's sealed preview when the text's mention block lists the key of the contact's member in the group
   (the key the 190/03 match gave). The sender of a file whose caption goes in the fields of its BEGIN
   (docs/LARGE-FILES.md 11.4) puts it in the wake of that file by the caption's mention block, as the caption as a
   text would. The sender of an album puts it in the album's one wake, that of item 0 (DESIGN-media-albums.md 5.6),
   for each woken contact whose member the mention block of the album's caption lists, whether the caption goes as
   a text after the last item or in the fields of the BEGIN of the last item (DESIGN-media-albums.md 2.3): the
   block the caption goes with, made when Send is pressed, before item 0 wakes anyone. A forwarded album sets
   none: its caption is the line of a forward, which mentions nobody (section 1). Nothing else sets it: no `m` for
   another file, a voice or video message, a photo of no album, or a text that names the member only by handle or
   name. A preview stays at most 900 bytes; `m` is counted in that.
2. **The receiver** with GRP-08 on: a group preview of kind `text`, `voice`, `video`, `photo` or `file` without
   `"m": 1` (an older sender never sets it) does not alert: Android posts nothing and wakes Tox as every wake does;
   iOS delivers it passive and without a sound. A group `reaction` preview alerts as before. When Tox then brings the
   message, the rules of section 2 decide.
3. GRP-09 needs no field: section 3.3 rule 8 keeps the hidden member's device from waking us.
4. The desktop has no push (docs/PUSH_PREVIEWS.md): it sends no preview, so no `m`, and keeps no 190/03 set.

## 5. Cases

`tools/groups/attention_vectors.json`, made by `tools/groups/build_attention_vectors.py` (23 arrival, 5 log, 15
preview, 5 sender and 2 wakes cases):

- `arrival`: one event coming to a group (its kind, whether it mentions us, the switch, the notification switch, the
  group's mute, Khandaq Community, the author hidden, the chat on the screen) and what it comes to: stored, shown,
  unread, the `@` mark, the alert (`notification`, `message_in` or `none`), the icon badge, and for a file whether it
  comes by itself;
- `log`: the messages and reactions a group holds and the hidden keys, before and after Show: the ids shown, the
  reactions shown, the unread count and the last line of the row;
- `preview`: a push preview with or without `m` under the switch;
- `sender`: whether a sender sets `m` for a woken member;
- `wakes`: which of our groups the 190/03 set for a friend lists.

`tools/groups/mention_vectors.json`, made by `tools/groups/build_mention_vectors.py` (39 cases), is section 1: a text
that came to a group from another member, or the rows of a caption that came in the fields of its file's BEGIN; the
members as this device lists them, with the names they gave themselves; our key now and the keys this profile had in
the group before; and whether it mentions us. The desktop keeps no earlier key: its tests pass those of a case as the
phones do.

## 6. Status and next steps

| Client | GRP-08 | GRP-09 |
|---|---|---|
| Desktop | as this document, per profile since 10.12.2026 | as this document since 10.12.2026 (`ChatHistory` keeps and filters, `test_groupattention` runs the arrival and log cases) |
| Android | this wave; the keys we had in a group before a rejoin since 26.12.2026 (section 1) | this wave |
| iOS | this wave; the keys we had in a group before a rejoin since 26.12.2026 (section 1) | this wave |

docs/PARITY.md GRP-08 and GRP-09 follow each client's commit, and GRP-38 says where each client stands with the test
of section 1.
