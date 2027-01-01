# Auto-delete messages: one contract for every Khandaq client (v2.1)

Version 2.1, 14.12.2026 (main): a relayed end of a group is taken only from the member whose serve stored that very row
here, within 60 s of it; any other is ignored (section 8, rule 1; the `relayed` cases). Version 2, 13.12.2026, with the
owner's answers to version 1 (written the same day against master `b11dcce9e` for the owner's task 31): messages delete
themselves after a time chosen beforehand (off, an hour, a day, a week, a month and other periods), by the principle of
the reference behaviour of auto-delete timers in messengers today. In a chat with a person the timer is the chat's, for
both of them; in a group each member has a timer of their own, for their own messages only. Android, iOS and the desktop
have it (docs/PARITY.md MSG-34). Tox has no server that could delete a message for everyone, so every device deletes its
own copy at the same moment, by the end each message carries. The wording of sections 2, 3, 6, 8 and 10 was set to what
the three clients do on 14.12.2026 (section 15).

| File | What |
|---|---|
| `docs/AUTO-DELETE.md` | this document |
| `tools/auto-delete/build_auto_delete_vectors.py` | the reference (Python, standard library) and the cases; `python3 -I tools/auto-delete/build_auto_delete_vectors.py --check` checks the file below |
| `tools/auto-delete/auto_delete_vectors.json` | the vectors the clients' tests read: 38 periods, 8 packets, 22 packets read or dropped, 12 rows of who may change a timer, 14 packets of a person, 9 changes made here, 8 runs of two devices, 23 expiries, 5 pairs of ends, 2 lists sent again, 10 lines of the time left, 7 serves and backups, 10 new chats, 16 cases of the ends of private messages, 10 relayed ends of a group |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors win and the
contract gets fixed. Paths: A = `khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`,
I = `khandaq-ios/Antidote/`, O = `khandaq-ios/local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/`,
D = `khandaq-desktop/src/`.

## 0. The rule in short

1. **A chat with a person** has a timer: off, or a period. Either of the two changes it, for both. While it is on,
   every message sent in the chat from then on, by either of them, is deleted that period **after it was sent**, on
   every device that holds it, read or not, online or not.
2. **In a group** each member who may write has a timer **of their own**, for **their own messages** in that group:
   while it is on, every message they send there goes that period after its sending on every member's device. It is
   not a timer of the group: nobody sets it for others, the roles change nothing, and each member's messages go by
   their author's choice.
3. Messages sent before a timer was turned on stay. Changing a timer or turning it off changes no message already sent:
   each keeps the end it carries.
4. Every message sent under a timer carries its own end (its sent time and the period) in a small packet beside it, so
   every copy goes at one moment, also on a device that is offline then.
5. A service line says each change of a chat's timer; the line under the menu of a message says how long it has left.
   Settings > Privacy has a default timer for new chats. Saved Messages and Khandaq Community have none.
6. Older clients and other Tox apps keep the messages: the person is told so.

## 1. The periods

1. **Offered:** **Off**, **1 hour**, **1 day**, **1 week**, **1 month**, and **Other period**, which offers 2, 3, 6
   and 12 hours, 2, 3, 4, 5 and 6 days, 2 and 3 weeks, 2 to 11 months and 1 year. A day is 86,400 s, a week 7 days, a
   **month 31 days** (2,678,400 s), a year 365 days.
2. **On the wire** a period is a whole number of minutes from 1 minute to 365 days (60 to 31,536,000 s, a multiple of
   60), or 0 for off. A client takes any such period although it offers none under an hour, so that a later version
   may offer one without a new packet; anything else is dropped (section 4).
3. **A period is named** by the largest unit that measures it exactly: 365 days is "1 year"; whole days that are a
   multiple of 31 are months ("2 months" for 62 days); a multiple of 7, weeks ("4 weeks" for 28 days); else days ("2
   days" for 48 hours); whole hours, hours ("6 hours", "36 hours"); else minutes. In the digits and the plural forms of
   the app's language (docs/APP-LANGUAGES.md section 2.4, CNT-10). The `periods` cases hold the names.

## 2. Who may change a timer

1. **A chat with a person:** either side, while the person is a contact: from the moment our request to them goes
   (the chat begins then, section 10), or once theirs is accepted here. Not a blocked contact, not a request of theirs
   that still waits in Requests.
2. **A group:** every member who may write there changes **their own** timer: the founder, a moderator and a member
   alike. An observer cannot write (toxcore refuses their messages) and has none. Nothing has to go to the group for a
   change, so it may be made while the group is disconnected too. A group we left shows nothing of it.
3. **Khandaq Community:** no timer, no row; an end (`02 68`) that comes for it is dropped, so its messages never go by
   one (its chat id is the constant `KhandaqCommunity` of each client).
4. **Saved Messages:** no timer (section 12).
5. The `may` cases: `control` (the row changes it) or `none` (no row).

## 3. What it covers

1. **Covered:** a text, a location, the caption of a photo, a video, a file or an album (MSG-27), every file (photo,
   video, voice note, circle, audio, document, a file of any size), an album (each item and its caption count from
   their own sending, as each is a message of its own on the wire; they leave within seconds, so they go within those
   seconds), a call line of a chat with a person, and a private message of a group (GRP-03), which goes by its
   author's timer in that group.
2. **Not covered:** service lines (a member came or left, a name or a role changed, the timer's own lines: they stay
   until the person removes them, GRP-06), the notes of Saved Messages, drafts. A reaction goes with its message.
3. **The time counts from sending**, never from reading. Sending is the moment the message was written and put on its
   way on the sender's device: for a text to a person its msgV3 stamp, for a file the moment its entry was made. A
   message that waits for a person who is away, or for a group that takes no text now, keeps counting: one that ends
   before it leaves is taken out of the queue and never sent (section 7, rule 8).
4. **An edit does not move the end.** A long text sent in parts carries one period on every part.
5. **A call line** is made by each side on its own, so it carries no end of its own: it ends by the timer this device
   held at the call's time (section 6, rule 6).

## 4. The packets

All numbers are big-endian. A person's packets are friend custom lossless packets in the shape of 161 and 186 to 191
(`[id] 'K' 'Q' [version]`, DESIGN-contact-ids.md section 1); a group's is an NGC custom packet with the header of
every Khandaq NGC packet, under **version `0x02`**, which every shipped client drops (DESIGN-ngc-signed-history-sync.md
section 5). Ids: **165** (`A5`) and **166** (`A6`), free everywhere (DESIGN-contact-ids.md, "Why 161"), and **`02 68`**,
free under version 2 (DESIGN-ngc-signed-history-sync.md section 5.1). Both registries name them.

| Packet | Bytes | Layout |
|---|---|---|
| 165 the timer of a chat with a person | 21 | `A5 4B 51 01 | period u32 | version u32 | at u64 | flags u8` |
| 166 the end of a message to a person | 49 | `A6 4B 51 01 | kind u8 | anchor(32) | sent u64 | period u32` |
| `02 68` the end of a message of a group | 85 | `66 77 88 11 34 35 | 02 | 68 | kind u8 | anchor(32) | author(32) | sent u64 | period u32` |

A member's own timer in a group has **no packet**: the others learn it from the ends of its messages alone.

1. **Fields.**
   - `period`: seconds, section 1 rule 2; 0 is off (a timer only; an end is sent only with a period).
   - `version`: the number of the change, from 1 (section 5).
   - `at`: when the change was made, Unix milliseconds, on the clock of its changer, carried as it came.
   - `flags`: bit 0, **made by the receiver** of this packet (a device sends back the change the other side made);
     bit 1, **made by a default** (section 10). Other bits are 0 when sent and ignored when read.
   - `kind`: `1` a text, `2` a file, and in `02 68` only `3` a private text of a group (section 6, rules 2 and 3a).
     `anchor`: what names the message as the edits and deletions of design/DESIGN.md name it: a text to a person by
     its msgV3 id (32 bytes), a file to a person by its Tox file id; a text of a group by its message id (4 bytes)
     followed by 28 zero bytes, a file of a group by its 32-byte id (the anchors of docs/PUSH_PREVIEWS.md, "Event
     key"); a private text of a group by the id its author gave it (4 bytes, not all zero) followed by 28 zero bytes.
   - `author`: the key in the group of the message's author.
   - `sent`: when the message was sent (section 3, rule 3), Unix seconds.
2. **A receiver drops**, without a word: a packet of another length, `'K' 'Q'`, version, magic or id; a period that
   is not 0 or a valid one (section 1, rule 2); in an end, a period of 0, a kind other than 1 and 2 (166) or 1, 2 and
   3 (`02 68`), an anchor of zero bytes, a text anchor of a group (kind 1 or 3) with any of its last 28 bytes not zero,
   a `sent` of 0, an `author` of zero bytes; in a timer a `version` or an `at` of 0. The `drops` cases hold them, and
   the `packet` cases of `privateEnds` those of kind 3.
3. **Android** registers 165 and 166 with `tox_callback_friend_lossless_packet_per_pktid`, as it does 184 to 191
   (A MainActivity.java, `register_khandaq_lossless_pktids`): toxcore drops an id nobody registered. iOS and the
   desktop take every custom id through `tox_callback_friend_lossless_packet` and drop an id they do not know.

## 5. The timers a device holds

### 5.1 A chat with a person

1. **What it holds**, per chat, with the profile: the timer now (`period`, `version`, `changer`, `at`, whether a
   default made it), and the **last 16 changes** it took (`version`, `period`, `at`), for the messages that come
   without an end (section 6, rule 6). A chat with no change holds version 0, off.
2. **A change made here** (the row of section 9 or Apply to chats of section 10): when it changes nothing (the same
   period, or off while off) nothing happens. Otherwise `version` is the one held plus one, `changer` this device,
   `at` now; the device takes it at once (it holds it, shows the service line, and the messages it sends from now on
   carry their ends, section 6) and sends it to the person (165, flags 0).
3. **Which change wins**, the same on both devices: the higher `version`; at one version the later `at`; at one `at`
   the change whose changer has the lower key, byte by byte. A change that wins is taken; one that loses changes
   nothing. Two devices that got the same changes hold the same timer, whatever order they came in.
4. **The same change** (the same `version`, `changer` and `at`) with the same period is no news: nothing changes.
   With another period it is dropped. A change of the same changer and version made at another time is another change
   (a device that lost its timer, by an older backup restored, and changed it again): rule 3 orders it.
5. **A packet 165 that comes.** The changer is the contact when bit 0 is 0, this device when it is 1. When it wins, it
   is taken, its service line shows, and the device answers with the timer it holds now (165, bit 0 set when the
   contact made it), so the contact knows it was taken. When it loses, the device answers with the timer it holds.
   The same change is no answer. So a device answers each packet at most once, and the two settle (the `scenarios`
   cases).
6. **Sent again:** 165 goes to the person each time they come online (as 161 does, DESIGN-contact-ids.md section 1),
   when this device holds a change. A packet toxcore refuses goes at the next connection; nothing else is retried.
7. **Confirmed** (section 11): this device's change is confirmed when the contact sent back the same change; a change
   of the contact's that this device took is confirmed by itself.
8. **The service line** of a change taken is put in the chat at the time this device took it:

   | Key | When | English |
   |---|---|---|
   | `ourSet` | our change, on | You set messages to auto-delete after %1. |
   | `ourOff` | our change, off | You turned off auto-delete. |
   | `ourDefault` | our default made it (section 10) | Your default timer applies here: new messages are deleted %1 after they are sent. |
   | `theirSet` | their change, on | %1 set messages to auto-delete after %2. |
   | `theirOff` | their change, off | %1 turned off auto-delete. |
   | `theirDefault` | their default made it | %1 has auto-delete on for new chats: new messages here are deleted %2 after they are sent. |

   `%1` and `%2` are the person's name (docs/NAMES.md, isolated) and a period (section 1, rule 3). A change of ours
   that comes back from the contact (a restored profile, rule 5) shows our line.

### 5.2 Our own timer in a group

1. **What it holds:** per group, with the profile, our own period (0, off). Nothing else: no version, no packet.
2. **A change made here** (section 9, or the default of section 10) takes effect at once for the messages we send in
   the group from then on; the messages already sent keep their ends.
3. **The service line** stands on **this device only**, at the time of the change:

   | Key | When | English |
   |---|---|---|
   | `ownSet` | on | Your messages in this group are deleted %1 after they are sent. |
   | `ownOff` | off | You turned off auto-delete for your messages in this group. |
   | `ownDefault` | our default made it (section 10) | Your default timer applies here: your messages in this group are deleted %1 after they are sent. |

4. **No line for the other members** (decided here, section 15): the timer is the member's choice about their own
   content, as deleting a message of theirs for everyone is, which shows the others no line either; a line for each
   change of each member would fill a large group with lines (a public group meets every member who joins or comes
   back) and would need a packet of its own, which older clients drop anyway; and what a reader needs to know of one
   message, that it goes and when, the line under its menu says (section 9, rule 4).

## 6. When a message goes

1. **The end of a message** (`expires`, Unix ms). The end a message's author sent (166, or `02 68` from the author's
   own peer: **first hand**) is final: later ones for the same message are dropped. An end a server of the history
   relayed (section 8) stands until the author's own comes and replaces it. An end rule 6 gives is provisional: an end
   that comes for the message replaces it, and a change taken later judges it again. The `ends` cases.
2. **Our messages.** A message we send while the timer this device holds for the chat is on (the chat's with a
   person, our own in a group) carries the end `sent + period`. The end goes as its packet:
   - to a person, **right before** the text or the file's offer (`tox_file_send`), on the same connection, and again
     before each resend of the text and each new offer of the file (docs/LARGE-FILES.md section 10); a text
     acknowledged by the person was so preceded by its end, which travels in order with it;
   - in a group, **right after** the text (toxcore gives its message id when it sends it), to the group; right after
     a private message, to that member alone, private and lossless, as kind 3 (below); right after each BEGIN of a
     file, as the reply of a file goes
     (`sendGroupFileReply` on the desktop);
   - **again to each member who joins** the group, private and lossless, after 5 + random(0..6) s (as the history
     request goes, docs/DESIGN-history-new-members.md rule 16): the ends of our own messages in the group sent within
     the last 7 days that have more than 60 s left, the newest 32, oldest first (the `resend` cases). So a member who
     gets our messages from the history of the group, or lost an end on a connection that dropped right after its
     message, still gets our ends.

   A message sent while the timer is off carries no end and no packet.

   **A private message of a group** (main, 14.12.2026). toxcore gives a private message of a group no id, on any
   client: `tox_group_send_private_message` returns none, `tox_group_private_message_cb` gives none, and its packet
   carries none (`GM_PRIVATE_MESSAGE`, its type, then the text). So its author gives it one: 4 random bytes, not all
   zero, kept here as the message's id and sent as the anchor of its end, of kind 3, to the member it went to alone,
   private and lossless, right after the text. toxcore hands one member's lossless packets on in the order they were
   sent, so the end comes after its text, which the member binds it to (rule 3a). Nothing changes in toxcore or in a
   native library: a member whose client lacks rule 3a drops kind 3 (section 4, rule 2) and keeps the message, as an
   older client does (section 11). The end of a private message does not go again to a member who joins (the `resend`
   above): that member was not its receiver, and its receiver could not bind an end that comes without its text.
   The id names the message for its end alone: a private message of a group is never deleted for everyone (the
   delete of a group, `0x42`, goes to every member and would name it to them all), only on the device that deletes it,
   which keeps no tombstone of it and sends nothing again at a join. A `0x42` that names a private message (from a
   client before this rule) takes nothing and leaves no tombstone.
3. **Their messages, with an end.** A device takes an end only for a message of the sender of the packet: to a person, a
   message the contact sent us; in a group, a message whose `author` is the peer that sent the packet (first hand), or a
   row that member served us itself (relayed, only as section 8, rule 1 says). An end that names a message of ours is
   dropped. An end that comes before its message waits for it: to a person while the connection lasts (a client may keep
   them until the contact next comes online and forget them then), at most 64 a contact; in a group 10 minutes, at most
   256 a group (never one of kind 3, rule 3a; a relayed one 60 s, and only for the row its sender serves, section 8).
   Its end here is `min(sent, arrived) + period`, `arrived` when the message came here: counted from its sending, but
   never longer here than the period from its arrival (a sender's clock ahead of ours does not keep it longer).

   **3a. Their private message, with an end** (kind 3, rule 2). Taken only privately and first hand: from the
   author's own peer, to us alone; any other is dropped. When its anchor names a private text of the author here, it
   is that text's end (rule 1 for a second one). Else it names the **newest private text** the author sent us that
   **has no anchor** and **came at most 60 s before it** (by this device's clock, both times its own); that text
   takes the anchor as its id and the end as its own. With none such the end is dropped: it never waits, as its text
   comes before it. An end of another kind never names a private text, nor an end of kind 3 a message of the group.
   The `bind` cases of `privateEnds`.
4. **A message that comes after its end** is acknowledged as every message is (its receipt goes, so that its sender
   stops sending it) and is never stored, shown, notified or counted. A file is taken as any other transfer (an offer
   refused would be offered again): its entry is kept until the sweep takes it with the file at once, and it is never
   shown, notified or counted.
5. **In a group, without an end:** a message of a group goes only by the end its author gave it. One without (an older
   client, a member with no timer, a row of history whose end did not come) never goes by a timer.
6. **With a person, without an end** (a message of an older client or another Tox app; a message whose sender did not
   know the timer yet; a call line; a message whose end has not come yet): the period of the change of the **highest
   version** among the kept changes (section 5.1, rule 1) whose `at` is at or before the message's time; none, off. Its
   end is `min(time, arrived) + period`, `time` the message's own (a text its msgV3 stamp, a file and a call line the
   time the client gives them). When a change is taken later, every message of the chat that is still here and has no
   end of its own is judged again by this rule: so our messages written before we learned of a change made before
   them go as the contact's copies of them go. A row from a push (docs/PUSH_PREVIEWS.md, "A text's preview in its
   chat") is such a message, its time `min(ts, came)`; the text that takes it gets its own end, as a text that comes
   does.
7. **Saved Messages** never.
8. **When the device deletes it:** at its end, by the clock of the system, while the app runs (one timer for the
   nearest end of the profile, set again after each change); at each start, before the chat list or any notification
   shows; when the app comes to the front. Android's service runs in the background and deletes on time. iOS deletes
   when the app next runs, in front or in the background time the system gives it. The desktop deletes while it runs
   and at its start. A message past its end is never shown, whatever the order of these.
9. The `expiry` cases: `facts` (`chat`, `ours`, `time`, `arrived`, `tag`, the end its packet carried, with `sent`,
   `period` and, in a group, `firstHand`; `changes`, the kept changes of a chat with a person; `now`) and `expires`
   and `keep` (false: it is gone, or never kept).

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
   download folder is removed when it is still there as the app left it: the same path, the same size and the same
   time of its last change (the owner, 13.12.2026); a file the person moved, renamed or changed is theirs.
3. **Its notification**, withdrawn if it is still shown (Android by the notification's id, iOS
   `removeDeliveredNotifications`, the desktop its own popup and the count of the tray). A push preview the phone
   showed while the app was not running goes when the app next runs, and so does a preview that waits for its chat
   (docs/PUSH_PREVIEWS.md, "A text's preview in its chat").
4. **Search**, the files and media of the chat (MSG-14), the chat list (its row shows the newest message still here,
   as after a delete, ChatListAfterDeleteTest), the unread count, the unread line, the marks of reactions (MSG-23) and
   mentions (GRP-15), the place a chat opens at (MSG-25: the nearest message still here). On both phones also the In
   transit tray of a chat with a person and every count of messages in transit (the tray's heading, the count on the
   row of a person and on the row of a group in the list): our message waiting to go (rule 8) is neither shown nor
   counted there from its end, by the sweep's clock, even before the sweep takes it.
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
   `period` those of the end it holds. An old server sends rows without it; the author's ends sent again at the join
   (section 6, rule 2) still reach the member.

   **Which relayed end a receiver takes** (version 2.1, main 14.12.2026). An end whose `author` is not the member that
   sent it is relayed. The receiver keeps, for each row it stored from a serve, the key of the member whose serve it
   was and when the row was stored (in memory; the window is short). It takes a relayed end only when it came
   **privately from that very member**, for **that row** (named by its anchor and author), **at most 60 s before or
   after the row was stored** (it goes right before its row, and a device may handle the two in either order); the
   end then stands for that row until the author's own comes (section 6, rule 1). Every other relayed end is ignored:
   one from a member who did not serve that row; one for a row that came live, from another member's serve or from an
   earlier serve of the same member (a copy already here is not stored again); one to the group; one out of the
   window. A relayed end that waits for its row (section 6, rule 3) waits 60 s, and only a row that member serves
   takes it. The device writes one line in its log for what it ignores, naming no member, group or message. So no
   member can end on our device a message another member wrote. The author's own end (first hand) is taken as
   before, whatever brought the row. The `relayed` cases (`end`: `from`, `author`, `privately`, `arrived` ms; `row`:
   `servedBy`, the member whose serve stored it, or null, and `stored` ms; whether it is taken).
2. **A row of history** that comes after its end is never stored, a file kept only until the sweep (section 6, rule
   4), whatever path brings it.
3. **The backup** (docs/PROFILE-BACKUP.md): a backup never holds a message that has ended when it is written.
   - The line of a message with an end gains `expires`, Unix ms.
   - The chat line of a person gains `autoDelete`: the kept changes, oldest first, each `{"period", "version", "at",
     "by", "default"}` (`by` is `"me"` or the person's key); the last is the timer of the chat. The chat line of a group
     gains `autoDeleteOwn`, our own period there in seconds.
   - The profile section gains `autoDeleteDefault`, the default timer in seconds (section 10).
   - A restore writes no message whose `expires` is past, and says how many had ended at its end (the word `restored`,
     section 9); it writes `expires`, `autoDelete` and `autoDeleteOwn` back as they were. An older reader
     skips the keys it does not know (section 6, rule 10 there): it restores the messages without their end, as an
     older client keeps them.
4. The `serve` cases: an end, a time, whether a member serves the row and whether a backup holds it.

## 9. What the person sees

1. **The row**, with its value ("Off", "1 week"):
   - a person: "Auto-delete messages" in the chat's info (Android `AirDossier`, iOS `FriendCardController`, the
     desktop `airdossier`), after the rows of notifications;
   - a group: "Auto-delete my messages" in the group's settings (Android `GroupInfoActivity`, iOS
     `GroupInfoController`, the desktop `airgroupsetup`), after History for new members, for every member who may
     write (section 2).
2. **The choices** (a page on the phones, a menu or a page on the desktop as its settings open): the title of the row,
   Off, 1 hour, 1 day, 1 week, 1 month and Other period, the one held checked; Other period opens the list of
   section 1, rule 1; a period held that no list has (one a later version chose) stands checked under its name. Under
   them the notes of section 11, rule 3.
3. **The header of a chat with a person** shows a small timer at its picture while the chat's timer is on; a screen
   reader says "Auto-delete: %1". A group's header shows nothing of the members' timers.
4. **The line under the menu of a message** (docs/MESSAGE-MENU.md section 3) gains, for every message with an end, in
   every chat, ours and theirs, a line of its own under the line of delivery (or alone where that has none): a timer
   and "Deletes in %1", %1 the time left in whole days ("6 days", while a day or more is left), else whole hours, else
   whole minutes, at least "1 minute" (the `remaining` cases). It says the time left when the menu opens.
5. **Nothing marks the bubbles** themselves: the reference behaviour shows the time left on a long press only.

**Words** (English; the other languages through docs/APP-LANGUAGES.md section 6, the translation memory):

| Key | English |
|---|---|
| `title` | Auto-delete messages |
| `titleOwn` | Auto-delete my messages |
| `off` | Off |
| `other` | Other period |
| `minutes`, `hours`, `days`, `weeks`, `months` | %d minutes, %d hours, %d days, %d weeks, %d months (the plural forms of each language; "1 hour" and "1 day" in the singular) |
| `year` | 1 year |
| `remaining` | Deletes in %1 |
| `headerSpoken` | Auto-delete: %1 |
| `notePerson` | Applies to new messages in this chat, for both of you. Messages sent before stay. |
| `noteOwn` | Applies to the messages you send in this group from now on, for every member. Messages sent before stay. |
| `noteOld` | Older versions of Khandaq and other Tox apps keep the messages. |
| `waiting` | %1 gets this when they are online. |
| `unsupported` | %1's app does not support auto-delete: messages stay on their device. |
| `defaultTitle` | Auto-delete messages (row of Settings > Privacy) |
| `defaultNote` | Applies to new chats with a person and to your messages in groups you create or join. Chats you have now stay as they are. |
| `applyToChats` | Apply to chats |
| `restored` | %1 messages had been auto-deleted. (the notes after a restore; "1 message had been auto-deleted." in the singular) |

And the service lines of sections 5.1, rule 8 and 5.2, rule 3.

## 10. A default timer for new chats

1. **Settings > Privacy** gains "Auto-delete messages", after "Who sees that I'm online" where a client has it, else
   after "Show that I'm typing": the choices of section 9, rule 2, Off by default, and the note `defaultNote`. It is
   kept with the profile (and in its backup, section 8).
2. It applies when a chat **begins**: a contact added (our request sent, or theirs accepted here), as the chat's
   timer: the device makes a change of its own (version 1, `default` set) at once, shows `ourDefault`, and sends it as
   any change (the person gets it at their first connection and shows `theirDefault`; two defaults at once settle as
   any two changes, section 5.1 rule 3); and a group this device **creates or joins** (one it did not hold), as our
   own timer there, with `ownDefault`. Not Khandaq Community, not Saved Messages, not a chat that exists.
3. **Apply to chats** under it opens the picker of chats of forwards (MSG-24, docs/DESIGN-forward-multi.md) with
   several chosen at once, listing the chats with a person and the groups where this device may have a timer
   (section 2); Apply makes the default the timer of each chosen chat with a person and our own timer in each chosen
   group, as a change made in its row (not marked default).
4. The `newChat` cases.

## 11. Older clients and other Tox apps

1. **What they do.** They drop the three packets (section 4), keep every message and send theirs without an end. A
   Khandaq that has this contract without rule 3a of section 6 drops an end of kind 3 and keeps the private messages
   it got.
2. **What we do** (the owner, 13.12.2026). In a chat with a person, their messages go on our devices by section 6,
   rule 6, and ours by their ends: our devices keep the timer, their copies stay with them, and the person is told
   (rule 3). In a group, an older member's messages never go (section 6, rule 5); ours go on every device that knows
   the ends, and stay with the older members.
3. **What the person is told.** Under the choices, always, `noteOld`. In a chat with a person, while our change is not
   confirmed (section 5.1, rule 7), under the row and the choices: `waiting` while the person has not been online since
   it was made; `unsupported` once they were online for 60 s after toxcore took our packet and nothing came back. The
   words go as soon as the change is confirmed. The demo contact and other Tox apps stay `unsupported`.
4. **The history of a group** served by old members: section 8, rule 1.

## 12. Saved Messages

Saved Messages has no timer, the default does not apply to it, and a message forwarded into it keeps no end. Its notes
live on this device alone, with nobody on the other side to agree with, and it is where a person keeps what they want
to keep: forwarding a message there is how one keeps it out of a timer. The reference behaviour does the same.

## 13. Where it goes

| | The timers and their packets | The ends and the deletion | The person's side |
|---|---|---|---|
| Android | A MainActivity.java (`register_khandaq_lossless_pktids`, the friend and group packet callbacks), a new `AutoDelete*` beside `HelperMessageDelete`, in a table of its own added as `ChatBadgeBook` adds its own (no change of the tables of messages) | `HelperMessageDelete` (the local delete), `HelperMsgNotification`, `HelperGroup` (the serves, the ends sent again at a join), `BackupContent`/`BackupV2` | `AirDossier`, `GroupInfoActivity`, `PrivacyPreference`/`SettingsTabFragment`, `AirMessagePopup` (the line under the menu) |
| iOS | O `OCTSubmanagerChatsImpl.m` (186 to 188 live there), O `OCTSubmanagerGroupsImpl.m`, `OCTRealmManager` | the local delete of `ChatPrivateController`/`ChatGroupController+MessageTools`, `NotificationCoordinator`, `OCTNgcGroupHistSync.m`, `ProfileBackupContent.swift` | `FriendCardController`, `GroupInfoController`, `AirPrivacyController`, `ChatMessageMenu` |
| Desktop | D core/core.cpp (`onLosslessPacket`, the group custom packets), D model/air/airmessagemarks.* (the packets' shapes) | D model/chathistory.cpp (`removeFileEntry`, the deletions), D persistence/history.*, D model/air/airhistorysync.*, D model/air/airnewmemberhistory.*, D persistence/profilebackupexport.cpp and profilebackuprestore.cpp | D widget/air/airdossier.*, D widget/air/airgroupsetup.*, D widget/air/airsettings*, D model/air/airmessagemenu.* |

Each client reads `tools/auto-delete/auto_delete_vectors.json` where the repository keeps it and runs every case in its
unit tests (Android JUnit, iOS XCTest, desktop ctest). docs/PARITY.md MSG-34 follows each client's commit.

## 14. Cases

`tools/auto-delete/auto_delete_vectors.json` (`constants` and `cases`):

- `periods`: a period in seconds, whether a packet may carry it, its name (`unit`, `count`).
- `packets`: each packet from its `fields`, byte by byte (`hex`), and what a reader reads (`read`).
- `drops`: packets a reader drops (`read` null), and one whose unknown flag bits it ignores.
- `may`: the facts of a chat and whether its row offers a timer (section 2).
- `person`: the timer held, a packet 165 (`hex`), whether our key is the lower one (`meKeyLower`); what is held then,
  the service line, whether the device answers, whether our change is confirmed (null: nothing said).
- `set`: a change made here, of the timer of a chat with a person (`chat` `person`: what is held, the line, whether
  it goes) or of our own timer in a group (`chat` `group`: the period held, the line; nothing goes).
- `scenarios`: two devices of one chat, A with the lower key: steps `set`, `deliver` (the oldest packet on its way to
  that device), `disconnect` (packets on the way are lost), `connect` (both send what they hold) and `forget` (the
  device lost its timer: an older backup restored); where each ends, its lines, whether its change is confirmed, and
  the packets still on the way to it (`waiting`).
- `expiry`: section 6, rule 9.
- `ends`: the end a device holds for a message and one that comes (`firstHand`, `expires`), and the one it keeps.
- `resend`: our own messages of a group (`id`, `sent` in Unix seconds, `expires`) and a time; the ids whose ends go
  again to a member who joins, in their order.
- `privateEnds` (section 6, rules 2 and 3a; a family of its own, which a client reads once it takes kind 3): `packet`,
  an end of kind 3 read (`read`) and those a receiver drops (`read` null, `why`); `bind`, the private texts an author
  sent us in the order they came (`arrived` ms, `anchor` or null), an end of kind 3 (`anchor`, `arrived`,
  `privately`, `firstHand`), and which text it names (`binds`, an index, or null: dropped) and whether that text takes
  the anchor (`takesAnchor`); `resend`, our own messages with `private` set on one, whose end does not go again.
- `remaining`: an end and a time, and the words of the line under the menu.
- `serve`: section 8, rule 4.
- `relayed` (version 2.1): an end of a group and the row it names, and whether the device takes it (section 8, rule 1).
- `newChat`: how a chat begins (`contact`, `groupCreated`, `groupJoined`, `saved`, `existing`), the default, and the
  timer it holds then: the chat's (`person`) or our own in a group (`own`), the line, whether a packet goes.

A test feeds each case to the client's own code. A change between two clients of two kinds, and a message ending on
both at one moment, are used by hand before a client's commit is done (docs/PARITY.md, Definition of done).

## 15. Decisions

**The owner, 13.12.2026** (on version 1):

1. **Groups:** any member may turn on a timer, and it acts on their own messages only: a timer of their own for their
   own content in that group, not a timer of the group set by the founder or the moderators. Each of their messages
   carries their end (`02 68`) and every client keeps it. An observer, who cannot write, has none; the roles change
   nothing. (Version 1's timer of a group, packet `02 67`, is gone.) A chat with a person keeps one timer for both, as
   the reference behaviour has it; main asks the owner whether they want "only my own" there too.
2. **Hours:** 1 hour on the first page; 2, 3, 6 and 12 hours under Other period; days, weeks and months as before.
3. **An older client:** our devices delete at the end, and the person is told that the other side keeps the messages.
4. **The desktop's download folder:** a received file goes at its message's end only when untouched (the same path,
   size and time of its last change).
5. **Khandaq Community:** no timer (main).

**Main, 14.12.2026** (after the audit of MSG-34 on master `9d43683cc`: the words follow the three clients, which agree):

1. **A chat with a person begins when our request goes** (section 2 rule 1, section 10 rule 2): the default makes its
   change then, the row stands while the request waits, and the change goes with the first connection. Before, the
   contract said "our request accepted" and "no row for a request not answered".
2. **An album's items** count each from its own sending (section 3, rule 1), seconds apart.
3. **A file that comes after its end** is taken as a transfer and its entry goes at once at the sweep, never shown,
   notified or counted (section 6, rule 4; section 8, rule 2). A notification of one is an error of the client.
4. **Ends that wait for a person's message** may be kept until the contact next comes online (section 6, rule 3).
5. **A relayed end of a group** (version 2.1, section 8 rule 1): only from the member whose serve stored that very row
   here, within 60 s of it. Version 2 let every client take one privately from any member, so a member could end on
   our device, at once, a message of another author who had no timer (that author's own end, which would replace it,
   never comes).

**Made here** (the owner's words do not settle them; main may overrule each):

1. **A month is 31 days**, so that "1 month" never ends before the same day of the next month. The reference's public
   documents do not say its length.
2. **The order of changes** of a chat with a person is a version number, then the later time, then the lower key: the
   two devices settle on one timer whatever their clocks say. The change made after seeing more changes wins, so when
   both sides changed it while apart, the side that changed it more often wins; the service lines tell each side what
   happened.
3. **Every message carries its end** (166, `02 68`) only while a timer is on. With a person, a message without one goes
   by the changes the device kept; in a group, never.
4. **No service line for the other members** of a group when a member changes their own timer (section 5.2, rule 4);
   the member's own device shows one.
5. **A member's ends go again to each member who joins**, the newest 32 of the last 7 days, so that history served by
   others, by older clients too, does not keep our messages longer than we chose.
6. **The default applies to groups we join too**, as our own timer there: it is our choice about our own messages,
   wherever we write them.
7. **Sending is writing**: a message that waits counts from when it was written and is never sent once it ended.
8. **No mark on the bubbles**; the time left is in the line under the menu, and the header of a chat with a person has
   a small timer.
9. **Apply to chats** reuses the picker of forwards. **Call lines** end too; **service lines** do not.
10. **A private message of a group** (main, 14.12.2026, section 6 rules 2 and 3a): its author gives it an id and the
    order of the lossless packets binds its end to it, under a kind of its own (3) so that no end of a message of the
    group, sent again at a join or relayed, is ever bound to a private text. toxcore has no id for it on any client;
    version 2 of this contract named it a limit of Android until a new native library, which no library can lift.
    Rejected: an id inside toxcore's packet (every released client would show its 4 bytes before the text) and the
    number toxcore gives a lossless packet (it starts again with each connection).

## 16. Not in this version

A timer counted from reading, a photo or a video that can be opened once, a timer chosen for one message at sending,
a notice of screenshots, and protecting a chat from forwards and copies. A chat of a topic (docs/DESIGN-group-topics.md)
takes the rules of a group when topics come.
