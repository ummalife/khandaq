# Auto-delete messages: one contract for every Khandaq client (v1)

Version 1, 13.12.2026, written against master `b11dcce9e` for the owner's task 31 (13.12.2026): messages delete
themselves after a time the chat chooses (off, 1 day, 1 week, 1 month and other periods), in a chat with a person and in
a group, by the principle of the reference behaviour of auto-delete timers in messengers today. Nothing of it is in
any client yet. Tox has no server that could delete a message for everyone, so every device deletes its own copy at
the same moment, by a time each message carries.

| File | What |
|---|---|
| `docs/AUTO-DELETE.md` | this document |
| `tools/auto-delete/build_auto_delete_vectors.py` | the reference (Python, standard library) and the cases; `python3 -I tools/auto-delete/build_auto_delete_vectors.py --check` checks the file below |
| `tools/auto-delete/auto_delete_vectors.json` | the vectors the clients' tests read: 33 periods, 10 packets, 21 packets read or dropped, 11 rows of who may change it, 14 packets of a person, 6 changes made here, 14 packets of a group, 8 runs of two devices, 17 expiries, 10 lines of the time left, 7 serves and backups, 10 new chats |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors win and the
contract gets fixed. Paths: A = `khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`,
I = `khandaq-ios/Antidote/`, O = `khandaq-ios/local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/`,
D = `khandaq-desktop/src/`.

## 0. The rule in short

1. A chat has a **timer**: off, or a period. While it is on, every message sent in the chat from then on is deleted
   that period **after it was sent**, on every device that holds it, whether it was read or not, whether the device is
   online or not. Messages sent before it was turned on stay. Changing the timer or turning it off changes no message
   already sent: each one keeps the time it carries.
2. In a chat with a person **either of them** changes it, for both. In a group the **founder and the moderators**
   change it, for every member. Saved Messages has none.
3. The timer travels as a packet of its own; every message sent under it carries its own end (its sent time and the
   period) in a small packet beside it, so every copy goes at one moment, also on a device that is offline then.
4. A service line in the chat says each change; the chat's info shows the timer; the line under the menu of a message
   says how long it has left.
5. Settings > Privacy has a default timer for new chats.
6. Older clients and other Tox apps keep the messages: the person is told so.

## 1. The periods

1. **Offered:** **Off**, **1 day**, **1 week**, **1 month**, and **Other period**, which offers 2, 3, 4, 5 and 6 days, 2
   and 3 weeks, 2 to 11 months and 1 year. A day is 86,400 s, a week 7 days, a **month 31 days** (2,678,400 s), a year
   365 days.
2. **On the wire** a period is a whole number of minutes from 1 minute to 365 days (60 to 31,536,000 s, a multiple of
   60), or 0 for off. A client takes any such period although it offers only whole days, so that a later version may
   offer hours without a new packet; anything else is dropped (section 4).
3. **A period is named** by the largest unit that measures it exactly: 365 days is "1 year"; whole days that are a
   multiple of 31 are months ("2 months" for 62 days); a multiple of 7, weeks ("4 weeks" for 28 days); else days;
   whole hours, hours ("36 hours"); else minutes. In the digits and the plural forms of the app's language
   (docs/APP-LANGUAGES.md section 2.4, CNT-10). The `periods` cases hold the names.

## 2. Who may change it

1. **A chat with a person:** either side, while the person is a contact. Not a blocked contact, not a request that was
   not answered.
2. **A group:** a member whose role toxcore gives as **founder** or **moderator**, while the group is connected on
   this device (as the settings of docs/GROUP-SETTINGS.md section 1, rule 3: the change must go now). A member and an
   observer see the value and cannot change it. A group we left shows nothing of it.
3. **Khandaq Community:** no timer, no row, and every packet of this contract for it is dropped (its chat id is the
   constant `KhandaqCommunity` of each client).
4. **Saved Messages:** no timer (section 12).
5. The `may` cases: `control` (the row changes it), `value` (the row shows it only), `none` (no row).

## 3. What it covers

1. **Covered:** a text, a location, the caption of a photo, a video, a file or an album (MSG-27), every file (photo,
   video, voice note, circle, audio, document, a file of any size), an album (its items and its caption carry the
   album's sent time, so they go together), a call line, and a private message of a group (GRP-03).
2. **Not covered:** service lines (a member came or left, a name or a role changed, the timer's own lines: they stay
   until the person removes them, GRP-06), the notes of Saved Messages, drafts. A reaction goes with its message.
3. **The time counts from sending**, never from reading. Sending is the moment the message was written and put on its
   way on the sender's device: for a text to a person its msgV3 stamp, for a file the moment its entry was made. A
   message that waits for a person who is away keeps counting: one that ends before it leaves is taken out of the
   queue and never sent (section 7, rule 8).
4. **An edit does not move the end.** A long text sent in parts carries one period on every part.
5. **A call line** is made by each side on its own, so it carries no tag: it ends by the timer this device held at the
   call's time (section 6, rule 5).

## 4. The packets

All numbers are big-endian. A person's packets are friend custom lossless packets in the shape of 161 and 186 to 191
(`[id] 'K' 'Q' [version]`, DESIGN-contact-ids.md section 1); a group's are NGC custom packets with the header of every
Khandaq NGC packet, under **version `0x02`**, which every shipped client drops (DESIGN-ngc-signed-history-sync.md
section 5). Ids: **165** (`A5`) and **166** (`A6`), free everywhere (DESIGN-contact-ids.md, "Why 161"), and **`02 67`**
and **`02 68`**, free under version 2 (DESIGN-ngc-signed-history-sync.md section 5.1). Both registries name them.

| Packet | Bytes | Layout |
|---|---|---|
| 165 the timer of a chat with a person | 21 | `A5 4B 51 01 | period u32 | version u32 | at u64 | flags u8` |
| 166 the end of a message to a person | 49 | `A6 4B 51 01 | kind u8 | anchor(32) | sent u64 | period u32` |
| `02 67` the timer of a group | 57 | `66 77 88 11 34 35 | 02 | 67 | period u32 | version u32 | at u64 | flags u8 | changer(32)` |
| `02 68` the end of a message of a group | 85 | `66 77 88 11 34 35 | 02 | 68 | kind u8 | anchor(32) | author(32) | sent u64 | period u32` |

1. **Fields.**
   - `period`: seconds, section 1 rule 2; 0 is off (a timer only; an end is sent only with a period).
   - `version`: the number of the change, from 1 (section 5).
   - `at`: when the change was made, Unix milliseconds, on the clock of its changer, carried as it came.
   - `flags` of 165: bit 0, **made by the receiver** of this packet (a device sends back the change the other side
     made); bit 1, **made by a default** (section 10). Of `02 67`: bit 1 the same; bit 0 is 0. Other bits are 0 when
     sent and ignored when read.
   - `changer`: the key in the group of the member who made the change (not always the sender: section 5, rule 9).
   - `kind`: `1` a text, `2` a file. `anchor`: what names the message as the edits and deletions of
     design/DESIGN.md name it: a text to a person by its msgV3 id (32 bytes), a file to a person by its Tox file id; a
     text of a group by its message id (4 bytes) followed by 28 zero bytes, a file of a group by its 32-byte id (the
     anchors of docs/PUSH_PREVIEWS.md, "Event key").
   - `author`: the key in the group of the message's author.
   - `sent`: when the message was sent (section 3, rule 3), Unix seconds.
2. **A receiver drops**, without a word: a packet of another length, `'K' 'Q'`, version or magic; a period that is not
   0 or a valid one (section 1, rule 2); in an end, a period of 0, a kind other than 1 and 2, an anchor of zero bytes, a
   text anchor of a group with any of its last 28 bytes not zero, a `sent` of 0; in a timer a `version` or an `at` of
   0; a `changer` or an `author` of zero bytes. The `drops` cases hold them.
3. **Android** registers 165 and 166 with `tox_callback_friend_lossless_packet_per_pktid`, as it does 184 to 191
   (A MainActivity.java, `register_khandaq_lossless_pktids`): toxcore drops an id nobody registered. iOS and the
   desktop take every custom id through `tox_callback_friend_lossless_packet` and drop an id they do not know.

## 5. The timer a device holds

1. **What it holds**, per chat, with the profile: the timer now (`period`, `version`, `changer`, `at`, whether a
   default made it), and the **last 16 changes** it took (`version`, `period`, `at`), for the messages that come
   without an end (section 6, rule 5). A chat with no change holds version 0, off.
2. **A change made here** (the row of section 9 or Apply to chats of section 10): when it changes nothing (the same
   period, or off while off) nothing happens. Otherwise `version` is the one held plus one, `changer` this device,
   `at` now; the device takes it at once (it holds it, shows the service line, and the messages it sends from now on
   carry their ends, section 6) and sends it: to the person (165, flags 0), or to the group as a lossless broadcast
   (`02 67`, `changer` our key).
3. **Which change wins**, the same on every device: the higher `version`; at one version the later `at`; at one `at`
   the change whose changer has the lower key, byte by byte. A change that wins is taken; one that loses changes
   nothing. Two devices that got the same changes hold the same timer, whatever order they came in.
4. **The same change** (the same `version`, `changer` and `at`) with the same period is no news: nothing changes.
   With another period it is dropped. A change of the same changer and version made at another time is another change
   (a device that lost its timer, by an older backup restored, and changed it again): rule 3 orders it.
5. **A packet 165 that comes.** The changer is the contact when bit 0 is 0, this device when it is 1. When it wins, it
   is taken, its service line shows, and the device answers with the timer it holds now (165, bit 0 set when the
   contact made it), so the contact knows it was taken. When it loses, the device answers with the timer it holds.
   The same change is no answer. So a device answers each packet at most once, and two devices settle in at most two
   packets each way (the `scenarios` cases).
6. **Sent again:** 165 goes to the person each time they come online (as 161 does, DESIGN-contact-ids.md section 1),
   when this device holds a change. A packet toxcore refuses goes at the next connection; nothing else is retried.
7. **Confirmed** (section 11): this device's change is confirmed when the contact sent back the same change; a change
   of the contact's that this device took is confirmed by itself.
8. **A packet `02 67` that comes** is taken only from a peer whose role toxcore gives as founder or moderator at that
   moment, and never for Khandaq Community; then as rules 3 and 4.
9. **Passed on:** a founder or a moderator that holds a change sends it as it holds it (its `changer` and `at`) to
   each member that joins, private and lossless, after 5 + random(0..6) s (as `02 66` of
   docs/DESIGN-history-new-members.md rule 6). Nobody else passes it on: a member takes it only from a founder or a
   moderator (rule 8). A member that comes while none of them is online learns the timer later; meanwhile the ends its
   messages carry decide for them (section 6).
10. **The service line** of a change taken is put in the chat at the time this device took it (the `lines` of the
    vectors):

    | Key | When | English |
    |---|---|---|
    | `ourSet` | our change, on | You set messages to auto-delete after %1. |
    | `ourOff` | our change, off | You turned off auto-delete. |
    | `ourDefault` | our default made it (section 10) | Your default timer applies here: new messages are deleted %1 after they are sent. |
    | `theirSet` | the change of %1, on | %1 set messages to auto-delete after %2. |
    | `theirOff` | the change of %1, off | %1 turned off auto-delete. |
    | `theirDefault` | %1's default made it | %1 has auto-delete on for new chats: new messages here are deleted %2 after they are sent. |
    | `relayedOn` | a group's change passed on by another member (rule 9), on | New messages here are deleted %1 after they are sent. |
    | `relayedOff` | passed on, off, where this device held it on | Auto-delete is off here. |

    `%1` and `%2` are a name (docs/NAMES.md, isolated) and a period (section 1, rule 3). In a group the name is that of
    the changer when it sent the change itself. A change of ours that comes back from elsewhere (a restored profile,
    rule 5) shows our line.

## 6. When a message goes

1. **The end of a message** (`expires`, Unix ms). An end carried by a packet (166 or `02 68`) is final: later ones
   for the same message are dropped. An end rule 5 gives is provisional: a packet that comes for the message replaces
   it, and a change taken later judges it again.
2. **Our messages.** A message we send while the timer this device holds is on carries the end `sent + period`. The
   end goes as its packet:
   - to a person, **right before** the text or the file's offer (`tox_file_send`), on the same connection, and again
     before each resend of the text and each new offer of the file (docs/LARGE-FILES.md section 10); a text acknowledged
     by the person was so preceded by its end, which travels in order with it;
   - in a group, **right after** the text (toxcore gives its message id when it sends it) to the group, after a private
     message to that member alone, and right after each BEGIN of a file, as the reply of a file goes
     (`sendGroupFileReply` on the desktop).
   A message sent while the timer is off carries no end and no packet.
3. **Their messages, with an end.** A device takes an end only for a message of the sender of the packet: to a person,
   a message the contact sent us; in a group, a message whose `author` is the peer that sent the packet (**first
   hand**), or a row of a serve from its server (**relayed**, section 8). An end that names a message of ours is
   dropped. An end that comes before its message waits for it: to a person until the connection ends, at most 64 a
   contact; in a group 10 minutes, at most 256 a group.
   - first hand: `min(sent, arrived) + period`, `arrived` when the message came here: counted from its sending, but
     never longer here than the period from its arrival (a sender's clock ahead of ours does not keep it longer);
   - relayed: the earlier of that and the end rule 5 gives it (the server may not be the author: it can make a
     message go sooner here, never later).
4. **A message that comes after its end** is acknowledged as every message is (its receipt goes, so that its sender
   stops sending it) and is never stored, shown, notified or counted.
5. **Without an end** (a message of an older client or another Tox app; a message whose sender did not know the
   timer yet; a call line; a message whose end has not come yet): the period of the change of the **highest version**
   among the kept changes (section 5, rule 1) whose `at` is at or before the message's time; none, off. Its end is
   `min(time, arrived) + period`, `time` the message's own (a person's text its msgV3 stamp, a group's message the time
   the client gives it, a row of history the row's time). When a change is taken later, every message of the chat that
   is still here and has no end of its own is judged again by this rule: so our messages written before we learned of
   a change made before them go as the contact's copies of them go.
6. **Saved Messages** never.
7. **When the device deletes it:** at its end, by the clock of the system, while the app runs (one timer for the
   nearest end of the profile, set again after each change); at each start, before the chat list or any notification
   shows; when the app comes to the front. Android's service runs in the background and deletes on time. iOS deletes
   when the app next runs, in front or in the background time the system gives it. The desktop deletes while it runs
   and at its start. A message past its end is never shown, whatever the order of these.
8. The `expiry` cases: `facts` (`chat`, `ours`, `time`, `arrived`, `tag`, the end its packet carried, with `sent`,
   `period` and `firstHand`, `changes` the kept changes, `now`) and `expires` and `keep` (false: it is gone, or never
   kept).

## 7. What goes with a message

At its end a message goes **from this device as a delete for everyone goes** on it (MSG-04), but no packet goes: every
device deletes its own copy.

1. **The entry**, its words, the marks of its edits, its reactions and its pin (MSG-08: the pinned bar shows the next
   pin or none).
2. **Its files**, everything the app holds for it: a file received into the app's storage, a part of one still coming
   (the transfer is cancelled first), a thumbnail, a poster, a wave of a voice note, the preview of a serve
   (docs/DESIGN-history-new-members.md rule 31), and a copy the app made of a file we sent (a cleaned photo,
   MED-25). Never the person's own original of a file they sent from their disk or gallery, and never a copy they took
   out of the app themselves (Save to Photos, Save as, Share). On the desktop, a received file the app saved into the
   download folder is removed when it is still there as the app left it (the same path, size and time of change); a
   file the person moved, renamed or changed is theirs (an owner's question, section 15).
3. **Its notification**, withdrawn if it is still shown (Android by the notification's id, iOS
   `removeDeliveredNotifications`, the desktop its own popup and the count of the tray). A push preview the phone
   showed while the app was not running goes when the app next runs.
4. **Search**, the files and media of the chat (MSG-14), the chat list (its row shows the newest message still here,
   as after a delete, ChatListAfterDeleteTest), the unread count, the unread line, the marks of reactions (MSG-23) and
   mentions (GRP-15), the place a chat opens at (MSG-25: the nearest message still here).
5. **A reply that quotes it** says "Deleted message" over the quote, as a quote of a deleted message does
   (docs/MESSAGE-TIME-AND-EDITS.md section 6.2, rule 7: the marks of messages deleted here, iOS
   `ChatDeletedReplyTargets` in `ChatReplyController.swift`, Android `ReplyTargetTombstones` in `HelperGroup`, the
   desktop `IChatLog::deletedTargets`, take an ended message too). The head of the reply stays as it came.
6. **What is open:** a viewer or a player of it closes, or goes to the next item; a choice of messages (MSG-09) lets it
   go; a reply being written to it loses its bar, the words stay; an edit of it ends and the field keeps the words
   (docs/MESSAGE-TIME-AND-EDITS.md section 3.2); a forward of it sends nothing of it.
7. **Packets that name it later** (an edit, a delete, a reaction, a read receipt) find nothing and are dropped, as for
   a message deleted.
8. **Our message waiting to go** (the In transit tray, a group that takes no text now, docs/LARGE-FILES.md queues) is
   taken out of the queue at its end and never sent; a file of ours still going is cancelled.

## 8. History of groups and backups

1. **The history of a group** (the 130 minutes of docs/DESIGN-history-new-members.md section 0 and its serve of
   section 2): a member never serves a message that has ended or has **60 s or less** left. Before each row that has
   an end it sends the row's `02 68`, private and lossless, in the same order: `author` the row's author, `sent` and
   `period` those of its end (its own packet's, or those rule 5 of section 6 gave it). The receiver takes it as
   relayed (section 6, rule 3) for that row, named by its anchor and author, from that server. Old servers send rows
   without it: the receiver judges them by section 6, rule 5, so a row whose end the kept changes know is not stored
   again.
2. **A row of history** that comes after its end is never stored (section 6, rule 4), whatever path brings it.
3. **The backup** (docs/PROFILE-BACKUP.md): a backup never holds a message that has ended when it is written.
   - The line of a message with an end gains `expires`, Unix ms.
   - The chat line gains `autoDelete`: the kept changes, oldest first, each `{"period", "version", "at", "by",
     "default"}` (`by` is `"me"` or the changer's key); the last is the timer of the chat.
   - The profile section gains `autoDeleteDefault`, the default timer in seconds (section 10).
   - A restore writes no message whose `expires` is past, and says how many had ended at its end ("%1 messages had
     been auto-deleted"); it writes `expires` and `autoDelete` back as they were. An older reader skips the keys it
     does not know (section 6, rule 10 there): it restores the messages without their end, as an older client keeps
     them.
4. The `serve` cases: an end, a time, whether a member serves the row and whether a backup holds it.

## 9. What the person sees

1. **The row** "Auto-delete messages" with its value ("Off", "1 week"):
   - a person: in the chat's info (Android `AirDossier`, iOS `FriendCardController`, the desktop `airdossier`), after
     the rows of notifications;
   - a group: in the group's settings (Android `GroupInfoActivity`, iOS `GroupInfoController`, the desktop
     `airgroupsetup`), after History for new members; for a founder or a moderator the control, for the others the
     value (section 2).
2. **The choices** (a page on the phones, a menu or a page on the desktop as its settings open): the title
   "Auto-delete messages", Off, 1 day, 1 week, 1 month and Other period, the one held checked; Other period opens the
   list of section 1, rule 1; a period held that no list has (one a later version chose) stands checked under its
   name. Under them the notes of section 11, rule 3.
3. **The header of the chat** shows a small timer at its picture while the timer is on; a screen reader says
   "Auto-delete: %1".
4. **The line under the menu of a message** (docs/MESSAGE-MENU.md section 3) gains, for every message with an end, in
   every chat, ours and theirs, a line of its own under the line of delivery (or alone where that has none): a timer
   and "Deletes in %1", %1 the time left in whole days ("6 days", while a day or more is left), else whole hours, else
   whole minutes, at least "1 minute" (the `remaining` cases). It says the time left when the menu opens.
5. **Nothing marks the bubbles** themselves: the reference behaviour shows the time left on a long press only.

**Words** (English; the other languages through docs/APP-LANGUAGES.md section 6, the translation memory):

| Key | English |
|---|---|
| `title` | Auto-delete messages |
| `off` | Off |
| `other` | Other period |
| `minutes`, `hours`, `days`, `weeks`, `months` | %d minutes, %d hours, %d days, %d weeks, %d months (the plural forms of each language; "1 day" in the singular) |
| `year` | 1 year |
| `remaining` | Deletes in %1 |
| `headerSpoken` | Auto-delete: %1 |
| `notePerson` | Applies to new messages in this chat, for both of you. Messages sent before stay. |
| `noteGroup` | Applies to new messages, for every member. Messages sent before stay. |
| `noteOld` | Older versions of Khandaq and other Tox apps keep the messages. |
| `waiting` | %1 gets this when they are online. |
| `unsupported` | %1's app does not support auto-delete: messages stay on their device. |
| `defaultTitle` | Auto-delete messages (row of Settings > Privacy) |
| `defaultNote` | Applies to new chats with a person and to groups you create. Chats you have now stay as they are. |
| `applyToChats` | Apply to chats |
| `restored` | %1 messages had been auto-deleted |

And the service lines of section 5, rule 10.

## 10. A default timer for new chats

1. **Settings > Privacy** gains "Auto-delete messages", after "Who sees that I'm online" where a client has it, else
   after "Show that I'm typing": the choices of section 9, rule 2, Off by default, and the note `defaultNote`. It is
   kept with the profile (and in its backup, section 8).
2. It applies when a chat **begins**: a contact added (our request accepted, or theirs accepted here) and a group this
   device **creates**. Not a group we join, not Saved Messages, not a chat that exists. The device makes a change of
   its own (version 1, `default` set) at once, shows `ourDefault`, and sends it as any change (the person gets it at
   their first connection and shows `theirDefault`). Two defaults at once settle as any two changes (section 5, rule 3).
3. **Apply to chats** under it opens the picker of chats of forwards (MSG-24, docs/DESIGN-forward-multi.md) with
   several chosen at once, listing the chats with a person and the groups where this device may change the timer
   (section 2); Apply makes the default the timer of each chosen chat, as a change made in its row (not marked
   default).
4. The `newChat` cases.

## 11. Older clients and other Tox apps

1. **What they do.** They drop the four packets (section 4), keep every message and send theirs without an end.
2. **What we do.** Their messages in a chat with a timer go on our devices by section 6, rule 5; ours go on our
   devices by their ends. Their copies stay with them (an owner's question, section 15).
3. **What the person is told.** Under the choices, always, `noteOld`. In a chat with a person, while our change is not
   confirmed (section 5, rule 7), under the row and the choices: `waiting` while the person has not been online since
   it was made; `unsupported` once they were online for 60 s after toxcore took our packet and nothing came back. The
   word goes as soon as the change is confirmed. The demo contact and other Tox apps stay `unsupported`.
4. **The history of a group** served by old members: section 8, rule 1.

## 12. Saved Messages

Saved Messages has no timer, the default does not apply to it, and a message forwarded into it keeps no end. Its notes
live on this device alone, with nobody on the other side to agree with, and it is where a person keeps what they want
to keep: forwarding a message there is how one keeps it out of a timer. The reference behaviour does the same.

## 13. Where it goes

| | The timer and its packets | The ends and the deletion | The person's side |
|---|---|---|---|
| Android | A MainActivity.java (`register_khandaq_lossless_pktids`, the friend and group packet callbacks), a new `AutoDelete*` beside `HelperMessageDelete`, kept in `g_opts` rows as `GroupMessageTombstones` and `NgcHskStore` keep theirs (no change of the database's schema) | `HelperMessageDelete` (the local delete), `HelperMsgNotification`, `HelperGroup` (the serves), `BackupContent`/`BackupV2` | `AirDossier`, `GroupInfoActivity`, `PrivacyPreference`/`SettingsTabFragment`, `AirMessagePopup` (the line under the menu) |
| iOS | O `OCTSubmanagerChatsImpl.m` (186 to 188 live there), O `OCTSubmanagerGroupsImpl.m`, `OCTRealmManager` | the local delete of `ChatPrivateController`/`ChatGroupController+MessageTools`, `NotificationCoordinator`, `OCTNgcGroupHistSync.m`, `ProfileBackupContent.swift` | `FriendCardController`, `GroupInfoController`, `AirPrivacyController`, `ChatMessageMenu` |
| Desktop | D core/core.cpp (`onLosslessPacket`, the group custom packets), D model/air/airmessagemarks.* (the packets' shapes) | D model/chathistory.cpp (`removeFileEntry`, the deletions), D persistence/history.*, D model/air/airhistorysync.*, D model/air/airnewmemberhistory.*, D persistence/profilebackupexport.cpp and profilebackuprestore.cpp | D widget/air/airdossier.*, D widget/air/airgroupsetup.*, D widget/air/airsettings*, D model/air/airmessagemenu.* |

Each client reads `tools/auto-delete/auto_delete_vectors.json` where the repository keeps it and runs every case in its
unit tests (Android JUnit, iOS XCTest, desktop ctest). docs/PARITY.md MSG-34 follows each client's commit.

## 14. Cases

`tools/auto-delete/auto_delete_vectors.json` (`constants` and `cases`):

- `periods`: a period in seconds, whether a packet may carry it, its name (`unit`, `count`).
- `packets`: each packet from its `fields`, byte by byte (`hex`), and what a reader reads (`read`).
- `drops`: packets a reader drops (`read` null), and one whose unknown flag bits it ignores.
- `may`: the facts of a chat and what its row offers (section 2).
- `person`: the timer held, a packet 165 (`hex`), whether our key is the lower one (`meKeyLower`); what is held then,
  the service line, whether the device answers, whether our change is confirmed (null: nothing said).
- `set`: a change made here: what is held, the line, whether it goes.
- `group`: the timer held, a packet `02 67`, the sender's role and key, our key; what is held and the line.
- `scenarios`: two devices of one chat, A with the lower key: steps `set`, `deliver` (the oldest packet on its way to
  that device), `disconnect` (packets on the way are lost), `connect` (both send what they hold) and `forget` (the
  device lost its timer: an older backup restored); where each ends, its lines, whether its change is confirmed, and
  the packets still on the way to it (`waiting`).
- `expiry`: section 6, rule 8.
- `remaining`: an end and a time, and the words of the line under the menu.
- `serve`: section 8, rule 4.
- `newChat`: how a chat begins (`contact`, `groupCreated`, `groupJoined`, `saved`, `existing`), the default, and the
  timer it holds then.

A test feeds each case to the client's own code. A change between two clients of two kinds, and a message ending on
both at one moment, are used by hand before a client's commit is done (docs/PARITY.md, Definition of done).

## 15. Choices made here, and what the owner decides

Made here (the owner's words do not settle them; main may overrule each):

1. **A month is 31 days**, so that "1 month" never ends before the same day of the next month. The reference's
   public documents do not say its length.
2. **The order of changes** is a version number, then the later time, then the lower key: two devices settle on one
   timer whatever their clocks say. The change made after seeing more changes wins, so when both sides changed it
   while apart, the side that changed it more often wins; the service lines tell each side what happened.
3. **Every message carries its end** (166, `02 68`) only while the timer is on; without one a message goes by the
   changes the device kept. So the ends of copies agree also when a member never learned the timer (in a group only a
   founder or a moderator can tell it).
4. **Sending is writing**: a message for a person who is away counts from when it was written and is never sent once
   it ended.
5. **No mark on the bubbles**; the time left is in the line under the menu, and the header has a small timer.
6. **Apply to chats** reuses the picker of forwards.
7. **Call lines** end too; **service lines** do not.

For the owner (each with the recommendation):

1. **Who changes it in a group:** the founder and the moderators (recommended: as the reference gives it to the admins
   who may change the group's info), or the founder alone, as the other settings of docs/GROUP-SETTINGS.md.
2. **The shortest period:** 1 day as the reference (recommended), or also hours (1 hour, 8 hours). The wire takes
   minutes already (section 1, rule 2), so adding them later needs no new packet.
3. **A person whose app does not support it** (an older Khandaq, another Tox app): our devices still delete their
   messages and ours at the end, and the person is told that the other side keeps them (recommended), or the timer is
   refused for such a chat.
4. **The desktop's received files** in the download folder: removed at the end when untouched (recommended), or left
   on the disk as a cleared history leaves them today (GRP-06).
5. **Khandaq Community** never has a timer (recommended).

## 16. Not in this version

A timer counted from reading, a photo or a video that can be opened once, a timer chosen for one message at sending,
a notice of screenshots, and protecting a chat from forwards and copies. A chat of a topic (docs/DESIGN-group-topics.md)
takes the rules of a group when topics come.
