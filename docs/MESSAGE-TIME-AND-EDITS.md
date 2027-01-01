# The time of a message, and when a text of ours may be edited

Version 1, 10.12.2026 (parity X-9), written against master `9a8193f09` from what the three clients do, with the
coordinator's decision of 10.12.2026: the time of a message is written by the system's 12 or 24 hours and never with
its seconds, on every client; a text of ours may be edited by one rule (MSG-03). It follows docs/MESSAGE-MENU.md, whose
section 9 found both. Nothing here changes what goes over the wire: an edit is still the packet 186 to a person and
0x41 in a group (design/DESIGN.md, "Unknown markup" and "Edits"). Version 2, 12.12.2026 (B1, MSG-33): section 6, what
the quote of a reply shows once the message it quotes was edited. Version 3, 14.12.2026 (inbox #154): a forwarded text
is never edited, ours and a note of Saved Messages too (section 3.1, 1; the five `forward` cases). Version 4,
14.12.2026 (inbox #198): section 2.4, the one moment a message is dated by on every client and screen, its `shown`
cases, and the time the head of a reply carries. Version 5, 15.12.2026 (GRP-24, inbox #141): a group's file says the
time it was sent and is dated by it as a text of the group's history is (section 2.4, the `shown` cases s12 to s16).
This is the one change on the wire of this document: the 4 bytes of a group's file that every client wrote 0 into
(docs/LARGE-FILES.md section 12). Version 6, 15.12.2026 (main, after the hand pass of MSG-34): a text of a group that
waited on its author's device and went later says when it was written, in a packet of its own, `02 69`, that every
shipped client drops (section 2.5, the `written` cases, its own `shown` among them); the words of the text are
never touched. Version 7, 16.12.2026 (inbox #146, main): where a person's text stands in the log: one that came live
where it came, one that came late at the second it says (section 2.4.3). Version 8, 23.12.2026 (a tester's report,
main): a caption of ours goes right after the offer of its file, in the second it goes in, and a person's caption a
phone stands over their picture is its caption all the same (section 2.4.4). Version 9, 24.12.2026 (task 50, MSG-44):
a text that went whole in chunks is edited as any other text of ours that reached them, and the words of an edit of a
text to a person hold 4096 characters, its header not counted, by the packet or in place (section 3.1, rules 3 and 4).
Past 1300 bytes the packet 186 goes as its version 2, in up to 16 packets: that change on the wire is
docs/LONG-TEXTS.md's (section 6), which a client before it drops. Version 10, 24.12.2026 (task 50, MSG-44): a text of
a group that went as a whole of more than one part, its parts with their map (docs/LONG-TEXTS.md section 7), has no
Edit (section 3.1, rules 4 and 5, the `whole` cases); one that went as one message is edited as before, and one that
waits for its group changes in place as any other (3). Version 11, 27.12.2026 (a tester's report on Android, main): a
clock of its author's that runs behind ours no longer stands a person's text that came live over the texts before it,
nor dates it back. A text that came while the link to its person had stood for 60 s, or that quotes a message standing
after its second, came live: it stands where it came and is dated by its second, never more than 2 s before it came;
and the head of a reply to a person's text carries the second the text says (sections 2.4 and 2.4.3, the `place`
cases). Nothing changes on the wire. Version 12, 31.12.2026 (MSG-47, main): with a person, a message of theirs
deleted here that came from the time of their picture to 5 seconds after it is in the while of its caption, whatever
second it says (section 6.2, 6). Nothing changes on the wire.

| File | What |
|---|---|
| `docs/MESSAGE-TIME-AND-EDITS.md` | this document |
| `tools/message-time-edit/build_time_edit_vectors.py` | the reference (Python, standard library) and the cases |
| `tools/message-time-edit/time_edit_vectors.json` | the vectors the clients' tests read; `python3 -I tools/message-time-edit/build_time_edit_vectors.py --check` checks them |
| `tools/replies/build_reply_vectors.py`, `tools/replies/reply_vectors.json` "edits" | section 6: the reference (`words_now`, by the rules of replies the file holds) and its cases; `python3 -I tools/replies/build_reply_vectors.py --check` checks them |
| `tools/large-files/build_large_file_vectors.py`, `tools/large-files/large_file_vectors.json` `createdWrite`, `createdRead`, `singleCreated`, `beginCreated` | version 5: the time of a group's file in its packets (docs/LARGE-FILES.md section 12); `python3 -I tools/large-files/build_large_file_vectors.py --check` checks them |
| `tools/message-time-edit/time_edit_vectors.json` `written` | version 6: the packet `02 69`, when it goes, which text it names and what it dates (section 2.5) |
| `tools/replies/build_reply_vectors.py`, `tools/replies/reply_vectors.json` "late" | version 8: a person's caption a phone stands over their picture (section 2.4.4, rule 4) |
| `tools/long-texts/long_text_vectors.json` `editWrites`, `editReads`, `counter` | version 9: the packets 186 of an edit past 1300 bytes and the counter of an edit (docs/LONG-TEXTS.md sections 3 and 6); `python3 -I tools/long-texts/build_long_text_vectors.py --check` checks them |
| `tools/message-time-edit/time_edit_vectors.json` `whole` | version 10: a text of a group that went as a whole of more than one part has no Edit, one that waits changes in place; `parts` the count of its parts (section 3.1, rule 5) |
| `tools/message-time-edit/time_edit_vectors.json` `place` | version 11: where a person's text stands, the moment it is dated by and the time the head of a reply to it carries (sections 2.4 and 2.4.3); the numbers of 2.4.3 under the top-level `place` (`windowMs`, `linkMs`) |

The words MUST / SHOULD are used as usual. Where this document and the vectors disagree, the vectors win and the
document gets fixed. Paths:
A = `khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`,
I = `khandaq-ios/Antidote/`, D = `khandaq-desktop/src/`.

## 1. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| The time in a bubble | `HH:mm`, always 24 hours (A MainActivity.java:478, HelperGeneric.java:3166-3180) | `H:mm`, always 24 hours (I NSDateFormatterExtension.swift:23-24) | `H:mm`, always 24 hours (D chatlog/chatmessage.cpp:72-77) |
| The line under the menu | `HH:mm` (A AirMessageMenu.java:304) | the template `jmm` in the app's language: 12 hours in English whatever the phone says, so it disagrees with the bubble above it (I ChatMessageMenu.swift:649-656) | the hidden setting Timestamp format, `hh:mm:ss` by default: seconds, and a clock other than the bubble's (D widget/form/chatform.cpp:899, persistence/settings.cpp:336) |
| The chat list, a row of today | `HH:mm` (A ChatListUiHelper.java:433) | `H:mm` (I AirListDataSource.swift:38) | `H:mm` (D widget/air/airsource.cpp:910) |
| Attachments | | `timeStyle = .short` in the app's language (I ChatAttachmentsController.swift:208-212) | the Timestamp format again (D widget/form/chatform.cpp:655, widget/air/airattachmentspanel.cpp:70-72) |
| Edit of a text of ours to a person | once it left with its msgV3 hash and within 48 hours; a text still waiting is refused on the tap, though the tray changes it in place (A HelperMessageEdit.java:547-585; design/DESIGN.md "In transit tray") | once it has its msgV3 hash, which it may have before it leaves, within 48 hours (I ChatMessageEditor.swift:17-25) | only once its receipt came, within 48 hours (D widget/form/genericchatform.cpp:1311-1333) |
| Edit of a text of ours in a group | once it has its message id, within 48 hours (A HelperMessageEdit.java:593-610) | the same (I ChatMessageEditor.swift:28-36) | the same, with the right to write (D widget/form/groupchatform.cpp:1993-1999) |

The desktop's Timestamp format has had no row in Settings since the redesign: nothing calls `setTimestampFormat`. It
is read in two places only and puts seconds into both.

## 2. The time of a message

### 2.1 Which clock

The app writes a time of day in the clock the system uses, 12 or 24 hours:

- **Android:** `android.text.format.DateFormat.is24HourFormat(context)`: the phone's "Use 24-hour format", or the
  default of its region while it is automatic.
- **iOS:** the clock of `Locale.current`, which carries the phone's 24-Hour Time switch: the template `j` of
  `DateFormatter.dateFormat(fromTemplate:options:locale:)` with `Locale.current` holds `H` or `k` for 24 hours, `h`
  or `K` for 12. Not the app's language locale, which knows nothing of the switch.
- **Desktop:** `QLocale::system().timeFormat(QLocale::ShortFormat)`: 12 hours when it holds `AP` or `ap`, else 24.
  On Windows and macOS this is the clock of the system's region settings; on Linux the clock of `LC_TIME`.

The desktop's hidden setting Timestamp format has no meaning on a phone and no row in Settings, so the desktop stops
reading it for a time of day (the coordinator: a desktop setting stays only when its meaning holds on every client).
It stays in the settings file, unread, so an older version that reads it finds it.

### 2.2 How it is written

- The hour and the minutes, **never the seconds**.
- In the app's language, by its pattern for that clock: the skeleton `Hm` for 24 hours, `hm` for 12 (Android
  `DateFormat.getBestDateTimePattern`, iOS `setLocalizedDateFormatFromTemplate`; the desktop, whose Qt 5 has no
  skeletons, takes `QLocale(app language).timeFormat(QLocale::ShortFormat)` and turns it to the system's clock: the
  hour `h` with `AP` for 12 hours, `H` without it for 24, the minutes `mm`, the seconds and anything between them and
  the minutes taken away). So the order of the hour and the half of the day, and the words for that half, are the
  language's: "3:32 PM", "15:32", "下午3:32", "٣:٣٢ م".
- In the digits of the app's language (CNT-10).
- The vectors check what the words say, not their letters, which follow each platform's copy of CLDR: the hour, the
  minute, the half of the day for 12 hours (the same digits at 00:30 and at 12:30 must read differently), and no
  third number.

### 2.3 Where

Every time of day the app writes for a message or the last message of a chat, the same on every client:

- the time in a bubble, of every kind of entry (text, file, album, voice and video message, call line, service line);
- the line under the menu of a message (docs/MESSAGE-MENU.md section 3.4, which takes the bubble's);
- the time of a row of the chat list for a message of today, and of the In transit tray;
- the lines of Attachments.

A date (a day plate, "12 Nov") is not a time of day and stays as docs/MESSAGE-MENU.md section 3.4 and each screen
say. A clock the person sets (the time of a mute, Until a date and time) uses the system's own picker.

### 2.4 Which moment

Version 4 (inbox #198, a tester on iOS 1.4.34, 08.12.2026: a message of a person said 15:19 in the chat and 16:30 in
the list of chats). A message is dated by one moment, the same in every place of 2.3, on every client, and, but for a
person's text (version 11, below), in the head of a reply to it (design/DESIGN.md "Replies, forwards, reactions"):

1. **Ours:** when we sent it, as each client keeps it today (a text that waited in transit says when it was written).
2. **Another's:** when its author sent it, as the message itself says: the time of the msgV3 trailer of a text to a
   person, the time of the record of a text of a group's history, the `created` of a group's file (version 5,
   docs/LARGE-FILES.md section 12), the `written` of the packet `02 69` of a text of a group that waited (version 6,
   section 2.5); **never later than it came here**, so a clock of the author's that runs ahead never dates it after
   its arrival. A person's text that stands where it came (2.4.3: it came live, or is a part after one that did) is
   dated so **never more than 2 s before it came** either (version 11), so a clock of its author's that runs behind
   never dates it back.
3. **A message that says no such time** (a file of a person, a group's file of an older sender, whose `created` is 0,
   a call line, a text of a group that came live and did not wait, or whose author's client sends no `02 69`, a text
   of an older client without the trailer): when it came here.

A row from a push (docs/PUSH_PREVIEWS.md, "A text's preview in its chat") stands for a person's text that has not
come yet. It is dated `min(ts, came)`, the second its preview says and never later than it came, and stands there as
a text that came late stands (2.4.3). The text that takes it is dated and placed as a text that comes then.

So a text written while its person was away, which came an hour later, says when it was written, in its bubble and
in the row of the list alike. A clock of the author's that runs behind still dates a text that came late that far
back, as nothing tells the two apart then; one that came live it no longer dates back (version 11: the choice of
14.12.2026 to believe such a clock, revisited after a tester's report).

**The head of a reply to a person's text** (version 11) carries the second the text says, its trailer's, whatever
moment it is dated by; for a text that says none, when it came. The device of its author keeps its own time of the
text and finds it by that second (tools/replies, `sameTimeMs`); by the moment it was dated by, a text from a clock that
runs behind or ahead of ours was found by its words alone. The head of a reply to any other message carries the moment
it is dated by.

A group's file (version 5) is dated so from its first packet: the `created` of the single packet or of the first
BEGIN of it, which every packet starting the same file repeats; a later BEGIN changes nothing of its time. A forward is
a new message: it says the time of the forward itself, never the time of the file or text it forwards, or it would
stand at the end of the log with the time of a day long past and the times of the log would no longer run in order
(main, 15.12.2026).

What 2.4 does not change: the order of the list of chats stays the order of what came last, and a message that came
late still lifts its chat. The order of the log (but for a person's text, 2.4.3), the unread mark and count, the
notifications, auto-delete and the days of the log stay as each client has them. The row of a chat shows the message
its conversation shows last, in the order of 2.4.3 ([CHATLIST-LINE.md](CHATLIST-LINE.md) rule 8), and says the moment
of that message, which may be earlier than the row under it.

#### 2.4.1 What each client did, and does

| | Android | iOS | Desktop |
|---|---|---|---|
| A person's text in the bubble | when it came (A HelperGeneric.java `format_chat_message_time`) | when it was sent, the trailer's time, even after it came (I ChatPrivateController.swift, the cell of a text) | when it came (D model/message.cpp: the time of its arrival) |
| A text of a group's history in the bubble | the record's, even after it came (A `group_message_time_ms`) | the record's, never after it came (objcTox: `MIN(original, now)`) | the record's (D `Air::syncedTextTimeMs`) |
| The row of the list | the later of sent and came (A AirRepository.java `effectiveTimeMs`, GroupMessageLayoutHelper.java `effectiveSortTimestampMs`) | when the last message came (I AirListDataSource.swift `lastActivityDate`) | the time of its last message (D airsource.cpp `lastTime`) |
| The head of a reply | when a person's text came, the later of the two for a group (#162) | when it came here (`dateInterval`) | its time in the log |
| A group's file of another member (version 5) | when its first packet came (A HelperGroup.java `handle_incoming_group_file`, `handle_incoming_group_file_begin`); its sender wrote 0 for its time (`send_group_image`, NgcGroupFileTransfer.java `buildBeginPacket`) | when it came (`dateInterval`); 0 written (objcTox OCTNgcGroupFileTransfer.m `appendCreateTimestampToData:`) | when it came (D core/core.cpp: `QDateTime::currentDateTime()`); 0 written (`ngcBeginPacket`) |
| Now | `MessageClock.shownMs` everywhere | `shownDate()` of a message everywhere | `Air::shownTimeMs`; a person's text keeps its trailer's time in `text_messages.sent_at` (schema 21) |

#### 2.4.2 Cases

`shown` of `tools/message-time-edit/time_edit_vectors.json`: what a client knows of a message (`chat`, `ours`, `kind`,
`sentMs`: the time it says it was sent, ours when we sent it, null for none; `arrivedMs`: when it came here, null for
ours) and the moment it is dated by (`shownMs`). A client's test puts each case on a row of its own and reads the
moment back through the function its screens call; and the row of a chat whose last message is a case shows that
moment. A group's file (s12 to s16) says as `sentMs` its `created` × 1000, null for 0; a client's test makes its row
from the packet of `tools/large-files/large_file_vectors.json` where it can, as the receiver does.

#### 2.4.3 Where a person's text stands in the log

Version 7 (16.12.2026, the pass by hand of inbox #146 on iOS with the desktop): a photo of the desktop with its
caption came to iOS, the photo first, then the caption a moment later, a text whose msgV3 trailer says the whole
second its author's client sent it in; iOS stood the text at that second, the start of it, before the photo that had
come within it, so the caption stood over its photo, a text of its own, and Delete of the photo left it. The desktop
stands everything of a person in the order it came (D model/sessionchatlog.cpp), and its caption was under its photo.

1. A person's text that says the second it was sent came **live** when it came **no later than 2 s after the start
   of that second**: the second its author's client cut it to, and one more for the way; or (version 11) when it came
   **while the link to its person had stood for 60 s**, whatever second it says; or (version 11) when it quotes a
   message that stands after that second (5). It stands where it came, after everything that came before it, as on
   the desktop. So a caption that comes after its photo stands under it, also when it crosses into the next second
   (main: a photo at 12:00:00.9, its caption at 12:00:01.1 saying 12:00:00).
2. One that came **otherwise** came late: its person was away and it waited on their device, which sends what waited
   in the first moments of a link, or something held it on the way. A client that stands a late text by its time
   stands it at the second it says, never later than it came, among the messages of that moment (iOS, #H5,
   unchanged); the desktop stands it where it came. Only a late text may stand by its time.
3. A part of a long text stands after the parts of the same person and second that came before it: one that came
   past the window after a part that came live stands where it came too, and is dated so (2.4, 2, version 11).
4. A text that says no second, a file and a call line stand where they came; a text of ours where we sent it.
5. **A reply never stands before the message it quotes** (version 11). A text whose head names a message that stands
   after the second the text says came live: it stands where it came, so after that message, and is dated as a text
   that came live (2.4, 2). The message is the one the chat finds for the quote (tools/replies).

Version 11 (27.12.2026, a tester's report on Android, main): the reply of a person whose clock ran about a minute
behind ours said a second a minute old, came later than the window of rule 1, and stood over the texts written before
it, the one it quotes among them, dated a minute back. A clock that runs behind ours by more than the window made every
live text of its author's late. What waited on a device goes in the first moments of the link to its person (iOS and the
desktop all at once, Android ten at once and ten every 15 s), so a text that comes once the link has stood for 60 s was
written then, whatever its clock says. A clock that runs ahead makes a text live, as before. What stays: a text that
waited on its author's device is dated by their clock; the tail of a queue of Android that goes on past 60 s of its
link, and a text its sender sends again on a link that stood that long, stand and are dated where they came; a row
stored before stays where it stood.

- **Android:** 1 to 4 since version 7 (A DirectTextPlace.java, as HelperGeneric.java `receive_incoming_message`
  stores the text: its row keeps the second it says, `rcvd_timestamp_ms` marks one that stands where it came; the log
  is read by `sent_timestamp` and each row then stands at its place, MessageListFragment.java `get_messages`). Rule 3
  by what the app keeps in memory of the person's last part that stands where it came, never by a read of the log: a
  part stands after it while the app runs and no later than 10 s after it (`PART_WINDOW_MS`), else at its second. A
  row stored before stays where it stood. Version 11: the link of rule 1 is how long the person's link had stood when
  the text came (HelperFiletransfer.java `friend_online_for_ms`, from the moment it last came up from none while the
  app runs; not known before that, and then rule 1 goes by the window alone). Rule 5 for a text that would come late
  and opens with a head: the message it quotes is looked for among the last 64 rows of the chat
  (HelperReply.java `quotedPlaceMs`, ReplyTargetMatcher.java). The date of 2.4, 2 is MessageClock.java `shownMs` of the
  row, which the bubble, the row of the list, the history of an edit and Attachments read; the head is HelperReply.java
  `replyDate`, by which a delete here is kept too, and the rows near a head are read by both their times.
- **iOS:** 1 to 4 since version 7 (objcTox OCTRealmManager.m `sortTimestampOfTextWrittenInSecond:arrivedAt:`
  `afterALiveRow:`); a row stored before stays where it stood. Version 11 (OCTRealmManager.m
  `sortTimestampOfTextWrittenInSecond:arrivedAt:afterALiveRow:linkStoodMs:quotedPlace:`, as OCTSubmanagerChatsImpl.m
  stores the text): the link of rule 1 is how long the person's link had stood when the text came (OCTFriendKeepalive.m
  `linkedMsOfFriendNumber:atMs:`, from the moment toxcore last said it came up from none: every link does after a start
  of the app, and one its person dropped while the app was paused goes before the first pass after it, docs/NETWORK.md
  rule 70). Rule 5 for a text that would come late and opens with a head: the message it quotes is looked for among
  the last 64 rows of the chat as the quote over the reply finds it (OCTPersonTextPlace.h, the app's
  PersonTextQuoteFinder in ReplyTargetMatcher.swift). The date of 2.4, 2 is OCTMessageAbstract.m `shownDateInterval` of
  the row, which the bubble, the row of the list, the history of an edit, Attachments and the search read; the head is
  `replyDateInterval`, by which a delete here is kept too (OCTRealmManager.m `recordDeletedReplyTargetsOfMessages`),
  and the rows near a head are read by both their times and dated so (`ChatDeletedReplyTargets.messages(near:)`).
- **Desktop:** where it came (D model/sessionchatlog.cpp), a late text too. The date of 2.4, 2 and the head of
  version 11 not yet (docs/PARITY.md MSG-47).

`place` of `tools/message-time-edit/time_edit_vectors.json` (version 11): what a client knows of a person's text as it
comes (`sentMs`: the second it says times 1000, null for none; `arrivedMs`; `linkMs`: how long the link to its person
had stood, null when not known; `quotedMs`: where the message its head names stands, null for none) and where it
stands (`stands`: `came` or `second`), the moment it is dated by (`shownMs`) and the time the head of a reply to it
carries (`headMs`); the numbers of rules 1 and 2 under the top-level `place` (`windowMs`, `linkMs`). A client's test
stores each case as its receiver stores the text and reads them back through the functions its screens call.

#### 2.4.4 A picture and its caption between two people

Version 8 (23.12.2026, a tester's report on Android 0.2.119, main): a video of 4 s with one emoji as its caption, sent
from Android to a person on Android. The sender saw one message, the person two: the caption alone, over the video. A
phone stands a person's text that came late (2.4.3, 2), more than 2 s after the second it says, at that second: a late
caption stands before its picture, which came first. Android made such captions. It sent a caption once the copy of
its file was queued, and offers a file only once no other transfer to the person goes, toxcore counts their link up
and the gate of transfers lets it: the caption went before the offer, or waited for the person with the second it was
written in. And a caption that goes right after the offer comes late too on a slow way, or from an author whose clock
runs behind ours. Rules 1 and 2 make the sender's side right, rule 4 the person's.

1. **A caption of ours goes right after the offer of its file, never before it.** The words a chat of ours draws as
   the caption of a file of ours still to be offered (0 to 5 s after it, by the rule of words after a picture; a
   document's too) wait as words for a person who is away wait, with the parts they go on in, and go right after
   toxcore took the offer, before the bytes of the file. In transit they are one message with their file. A file called
   off lets its words go as a text of their own. An album's caption, which its tag pairs with the album
   (DESIGN-media-albums.md 2.3), and the line of a forwarded file (docs/DESIGN-forward-multi.md section 5) never wait.
2. **A caption held until the offer of its file says the second it went in; its row on the sender keeps its own.** Its
   parts go a second apart after it, as the parts of a new text, after the last text that went to the person.
   **Why:** saying the second it was written, a caption that waited as long as its file came late, and a phone stood it
   at that second, over the file; saying the second it went in, right after the offer, it comes live and stands where
   it came, under the file (2.4.3, 1). Its row keeps its own time so that it never moves in our chat, where it stood
   under its file from the moment it was written, and our bubble says when it was written (2.4, 1).
3. **A caption that goes twice.** One whose receipt does not come goes again as every text of ours does (Android's
   resend of a msgV3 text and its watchdog, iOS's resend of what was not delivered, a reconnect), then with its row's
   second. A person's device keeps one text by its msgV3 id, whatever second a copy says: the copy that came first
   (Android A HelperGeneric.java:4387-4405, `receive_incoming_message`; iOS objcTox OCTSubmanagerChatsImpl.m:2513-2527,
   `tox:friendMessage:`; the desktop D widget/widget.cpp:3830-3837, `takeFriendMessage`).
4. **A person's caption that a phone stood over their picture is its caption all the same.** A caption that came a
   moment after its picture is still late on a slow way, from an author whose clock runs behind ours, or from a sender
   without rule 1 (an older version), and a phone stands it right before its picture. A person's words right before
   their photo or video are its
   caption when they came 0 to 5 s after it came and no later than 5 s after the second they say (they did not wait),
   and are its caption by the rule of words after a picture otherwise (the same author, not forwarded, not a place, not
   empty); never words that may be the caption of the picture above them, nor words an album draws. Of them and the
   words right after the picture, those that came first; those after it when both came at once. The chat draws the
   caption under its picture, a reply to the picture quotes it and a tap on the quote leads to the picture; rows stored
   before are drawn so too, nothing is stored again. The cases: "late" of `tools/replies/reply_vectors.json`, between
   two people.
5. **A group has no such turn.** A text of a group stands where it came, on every client: Android stores one that came
   live with `sent_timestamp` and `rcvd_timestamp` both when it came (A HelperGroup.java:7077-7078) and stands it by the
   later of the two (A GroupMessageLayoutHelper.java:48-86); objcTox gives it `sortTimestamp` when it came
   (OCTRealmManager.m:1920); the desktop stands everything in the order it came; the `02 69` of a text that waited dates
   it and never moves it (2.5, 4: A GroupWrittenTime.java:105 writes `written_timestamp` alone). So a caption that came
   after its picture stands under it. And the phones send a group's caption right after the offer of the last file of
   its batch already (#44, #47: A OutgoingAttachmentQueue.java:289-310 with GroupCaptionHold.java,
   I GroupMediaBatch.swift:12-14).

- **Android:** rules 1 to 3 by A DirectCaptionHold.java. `writeIfFileWaits`, called by `send_composed_text_message`
  (MessageListActivity.java) on DirectTextParts.SENDER, writes the words as texts that wait when our row before them is
  a file still to be offered and they are its caption (`ChatCaptionHelper.is_caption_pair`);
  `resend_unsent_text_messages` (TrifaToxService.java) passes them by (`waitingRows`); `start_outgoing_ft`
  (HelperFiletransfer.java) has them sent right after the offer and the reply of the file (`sendAfterOffer`, by
  `send_waiting_row` with the stamps of `DirectTextStamps.OUTGOING`), each under `AirChatPanel.UNSENT_LOCK`: before it
  goes on, so the resend that follows a return of the person on Tox's thread finds them gone, and on
  DirectTextParts.SENDER when the offer is made on the main thread. Read from the database, so a restart keeps the wait.
  Rule 4: `ChatCaptionHelper.is_late_caption_pair` and `caption_position`, which the bubble, the quote of a reply, the
  menu and the fold of the adapter read (`caption_row`, `MessagelistAdapter.isCaptionAt`).
- **iOS:** rules 1 to 3 in objcTox. `OCTSubmanagerChatsImpl` `resendUndeliveredMessagesToFriend:` passes by the texts
  that wait for their file (`captionsWaitingForTheirFilesInChat:`: right after a file of ours waiting to be offered, our
  text marked a caption that has not gone, and the parts it was sent in); `OCTSubmanagerFilesImpl`
  `retrySendingFile:`, which offers a file that waited, sends them right after the offer and the reply of the file,
  before its bytes (`sendCaptionOfOfferedFile:`, with the stamps of `nextTextStampForChat:now:`). iOS offers a file at
  once when its person is there, and its caption goes after it, as before. Rule 4: `isLateCaption(_:forFile:)` and
  `captionStorageIndex(forFileAtStorageIndex:)` of I ChatPrivateController.swift. Words flagged as a caption
  (`isCaption`) are of the same author too: `isCaption(_:forFile:)` asks the side before the flag, which ours carry as
  they go, also without their file, and a person's from a backup of Android.
- **Desktop:** rules 1 and 2 since MED-07: the words of a Send wait for the offer of its file (D
  model/air/airwordsafterfile.cpp `WordsAfterFile`; widget/form/chatform.cpp `sendWordsAfterFile`, `sendWaitedWords`)
  and are stamped as they go, right after it (D model/friendmessagedispatcher.cpp `stampParts`, `MsgV3::sentMsAfter`
  of that moment): the second of the offer, which a resend keeps (`resendMessage`). Words whose file the core refused
  go at once. Rule 4 is not needed there: the desktop stands a person's text where it came (2.4.3).

### 2.5 A text of a group that waited (version 6)

Version 6 (main, 15.12.2026, after the hand pass of MSG-34 that day). A text of a group goes as toxcore takes it, live,
to the members connected then, and says no time: each of them dates it by when it came (2.4, 3). When the group takes
no text, its author's device keeps it until it does (the desktop while no other member is confirmed,
D `Air::groupTakesText`, and sends it 2 s after one comes, D `GroupMessageDispatcher::sendWaiting`; the phones in their
own queue of the group), and it goes minutes or days later: its author's bubble says when it was written (2.4, 1),
every other device when it went. So one message had two times: a text written at 21:33 while its author was alone in
the group showed 21:36 on the phone that came then, and on iOS 19:44 for a text of 19:43. A text that waited now says
when it was written, in a packet of its own; its words never change, so a client without this section shows it as
before.

1. **The packet `02 69`**, an NGC custom packet with the header of every Khandaq NGC packet under **version `0x02`**,
   which every shipped client drops without a word (DESIGN-ngc-signed-history-sync.md section 5; the id is in its
   registry, section 5.1), 48 bytes, big-endian as every number of these packets:

   ```
   magic(6) 66 77 88 11 34 35 | 02 | 69 | anchor(32) | written u64
   ```

   - `anchor`: the text's message id as toxcore gives it, 4 bytes, then 28 zero bytes: how docs/AUTO-DELETE.md
     (`02 68` of kind 1) and the edits of a group name a text of a group.
   - `written`: Unix milliseconds, the moment its author's own row of the text is dated by (2.4, 1).
2. **When it goes.** The author's device sends it for a text of its own that toxcore took **more than 10 s** after it
   was written, right after the text, to the group, lossless; one for each part of a text that goes in parts (each part
   has a message id of its own), each with the same `written`. Never for a text that went within 10 s, a private
   message of a group (toxcore gives it no message id), or a row of the history (its record says its own time).
   **Why 10 s:** a text that does not wait is in toxcore within a second of its writing, and the shortest wait there is,
   the desktop's 2 s after a member comes, is far below 10 s, so a text that did not wait never takes the packet and the
   network carries nothing more for it; and 10 s is far below a minute, the smallest unit a time is written in (2.2), so
   a text that waited less shows on another device at most one minute apart from its author's bubble, and only when a
   minute turns within those seconds.
3. **Which text it names.** The receiver takes it only from the text's own author (the peer that sent the packet is the
   peer that sent the text, first hand: a member who passes it on is never believed), and binds it to the text of that
   author whose message id the anchor holds. **Why the message id** and not the order of one member's lossless packets,
   which binds the end of a private message of a group (docs/AUTO-DELETE.md section 6, rule 3a): a private message has
   no id, a text of the group always has one, given to its author by toxcore when it sends it and to every member with
   the text; the id names the one text whatever else came between, while an order names only the newest text without a
   time, and a text in parts, or two texts that leave one queue together, would date the wrong one. toxcore hands one
   member's lossless packets on in the order they were sent, so the packet comes after its text; one that comes first
   waits for its text 60 s, at most 64 for a group, and is then forgotten.
4. **What it dates.** The text is dated by `written`, never later than it came: min(`written`, when it came), in every
   place of 2.3 and in the head of a reply to it, as a text of the history is (2.4, 2). It stays where it came in the
   log and in the list, by when it came, as a group's file (version 5) does. A text that says a time already (a record of
   the history) keeps it, and a second packet for the same text changes nothing.
5. **What it drops**, without a word: a packet of another length or a wrong magic, version or id; an anchor of zero
   bytes or with any of its last 28 bytes not zero; `written` 0; a `written` more than 30 days before the text came
   (the text is then dated by when it came). **Why 30 days:** far longer than any queue of a group holds a text in use
   (a member comes back within days or the group is gone), and short enough that a clock set years back, as a phone
   that lost its time, is not believed. A `written` after the text came is no fault: the text is dated by when it came.
6. **The history.** A member that serves the text to a newcomer writes in its record (`01 02`,
   DESIGN-ngc-signed-history-sync.md section 5.1) the moment it dates the text by, so the time the author's packet
   said goes on with it, as a group's file's does (docs/LARGE-FILES.md section 12).
7. **Older clients** drop `02 69` and date the text by when it came, as before; a newer device dates a text of an older
   author that waited by when it came (2.4, 3).
8. **A backup** of the profile carries the moment a member's text was written on its line (`written`,
   docs/PROFILE-BACKUP.md section 4.7, since 16.12.2026), and a restore dates the text by it, where it came, as a
   group's file keeps its `sentAt`.

The `written` cases of `tools/message-time-edit/time_edit_vectors.json` hold the packet (`packet`: `anchorId`, an
8-digit hex, and `writtenMs` give `hex`, which a reader reads back), the packets a reader drops (`drops`: `hex`, `why`),
whether a text of ours sends it (`goes`: `writtenMs`, `wentMs`), and what a text is dated by once its packet came
(`takes`: the text's `authorKey`, `messageId`, `arrivedMs` and the time it says of its own, `sentMs`, null for none,
and the packet's `fromKey`, `anchorId` and `writtenMs`; whether it is taken and `shownMs`), and the moments in a list
of its own (`shown`, s17 to s21, the facts of 2.4.2), so that a client reads them in the commit that gives it the
packet.

## 3. When a text of ours may be edited

### 3.1 The rule

The menu of a message offers Edit (docs/MESSAGE-MENU.md, 2.1) exactly when this rule says so, and Save asks it again.

1. **Ours, and a text.** A text we wrote, or the caption of a photo, a video, a file or an album of ours (MSG-27).
   Never a location, a call line, a service line or a private message of a group, and never a text whose words this
   client cannot tell from the markup before them (a reply's header and a mention block it does not know). Never a
   **forwarded** text either: one whose words, after the markup of a reply and a mention block, open with the header
   lines of a forward (design/DESIGN.md "Replies, forwards, reactions"; `parse` of tools/forwards finds a forward),
   the line the chat shows as "Forwarded from" over the words. Its words are those of whom the line names, as they
   came; our own text forwarded to people, a caption under that line (as an older iOS kept the caption of an album
   in Saved Messages) and a forward kept in Saved Messages alike. A forward of our own text into Saved Messages goes
   without a header (tools/forwards, "writes") and is a note like any other; so does the caption of a picture
   forwarded with it (docs/DESIGN-forward-multi.md section 5, inbox #153), which is the caption of the copy, as the
   picture forwarded names nobody.
2. **Saved Messages:** always, at any age and any length, but for a forward (1): the note changes on this device only
   (`local`).
3. **Not left yet** (it waits in the queue for the person or for the group, and was never handed to the network):
   always, at any age: its words change where it waits, and it goes with the new words later (`inPlace`). Nobody saw
   the old words, so the log shows no "edited" mark, and no edit packet goes. In a group the limits of a new message
   hold, not those of an edit; to a person, since version 9, the limit of an edit (4): 4096 characters of words.
4. **Reached them:** to a person, once its receipt came (delivered or read); in a group, once it has its message id
   (it went to the group). Then, within **48 hours** of its sending on this device's clock (`ageMs` below 48 hours;
   at 48 hours exactly no more), the edit goes as the packet (`packet`), and waits as edits wait today while the
   person or the group is away. To a person its words hold 4096 characters, the header of a reply not counted (version
   9, docs/LONG-TEXTS.md 6.1): up to 1300 bytes the packet 186 of version 1, longer its version 2 (docs/LONG-TEXTS.md
   6.2); in a group at most 1300 bytes, the packet 0x41. A long text that went whole in chunks (docs/LONG-TEXTS.md
   section 4) is one message with one hash and is edited as any other (version 9; before, it had no Edit). A text of
   a group that went as a whole of more than one part (docs/LONG-TEXTS.md 7.6) has none (5, version 10).
5. **Anything else, no Edit:** a text that left without a receipt yet (one check), a text the network refused (it has
   Retry and Delete), someone else's message, and a group's whole of more than one part (version 10): 0x41 names one
   message, so a client before docs/LONG-TEXTS.md version 2 would put the new words of one part in place of its own.

Why a text that left without a receipt waits for it: an edit packet sent then may reach the person before the text
itself does (both wait for them; the text goes again when they come back), and an edit that finds no message is
dropped there. Once the receipt came the text is surely there; while it never left, nothing of it is anywhere else.
With the person online the receipt comes within a second.

A private message of a group (1) has no edit below the menu either (23.12.2026). The edit of a group (`0x41`) goes
to every member of it, so a client asked for an edit of a private message changes nothing and sends nothing,
whoever asks for it. An edit that names a private message (from another client, or a build before this rule)
changes nothing, as a delete for everyone that names one (docs/AUTO-DELETE.md section 6, rule 2).

### 3.2 Save

At Save the rule is asked again. When the way changed meanwhile (the text left and its receipt came: the packet in
place of the change in place), the client uses the new way. When there is none any more (it left and waits for its
receipt, the 48 hours ended, the message was deleted), nothing goes, the edit ends and the field keeps the words to
send as a new message, with the words each client says for it today.

A text being changed in place MUST NOT leave in between with its old words: the client changes the queued text and
its row in one step, before the queue may send it.

### 3.3 What changes in each client

| Client | Time of a message | Edit |
|---|---|---|
| Android | every place of 2.3 by the system's clock and the language's pattern (`HH:mm` today); the line under the menu as the bubble | a text still queued, to a person or a group, is changed in place from the menu as the tray does it (today the menu refuses it: `chat_edit_blocked_not_delivered`); a text that left without a receipt has no Edit (today it has one); Edit is offered only when editable (docs/MESSAGE-MENU.md section 8, item 2) |
| iOS | every place of 2.3 by the system's clock (`H:mm` today in the bubble, the list, Attachments by the app's locale, the line under the menu `jmm` of the app's locale) | a text still waiting (`messageId == -1`, or 0 in a group) is changed in place; a text that left without a receipt has no Edit (today its stored hash makes it editable) |
| Desktop | every place of 2.3 by the system's clock (`H:mm` today in the bubble and the list); the line under the menu and Attachments stop reading Timestamp format (no seconds) | a text still queued in the dispatcher, to a person or a group, is changed in place (today no Edit until the receipt); otherwise as today |

Version 3 (inbox #154): every client offered Edit on a forwarded text by the rest of the rule: in Saved Messages on
every forward kept there (a note is always ours to the rule), and on our own text forwarded to a person or a group
within the 48 hours. Each client now reads `forwarded` off the words of the row with its own reader of the header
lines, the one that draws the forwarded line (iOS `ForwardHeaders.parse`, Android `AirForward.of`, the desktop
`Air::forwardHeaders`), wherever it asks the rule: the menu of the message and of a picture whose caption it is, the
Select bar, the In transit tray and Save.

docs/PARITY.md MSG-03 and MSG-31 follow each client's commit.

## 4. Cases

`tools/message-time-edit/time_edit_vectors.json`, made by `tools/message-time-edit/build_time_edit_vectors.py`
(4 cycle, 10 clock, 23 edit, 5 forward and 16 shown cases, the `written` cases of version 6: 2 packets, 8 drops,
6 goes, 8 takes and 5 shown, the 4 `whole` cases of version 10 and the 8 `place` cases of version 11):

- `cycle`: the system's `setting` (`24`, `12` or `auto`) and the `regionDefault` (`h23` or `h12`); the clock, `h23` or
  `h12`. A client's test feeds its own reading of the setting (Android `is24HourFormat` with a stubbed setting, iOS a
  locale with `@hours=h23` or `h12`, the desktop a system format with or without `AP`).
- `clock`: the `cycle` and a time (`hour`, `minute`, `second`); the `hour` and `minute` the words write, the
  `dayPeriod` (`am`, `pm`, or none for 24 hours) and `seconds` (always false). A test formats the time with the
  client's own function in en, ru, ar and zh and checks the numbers it reads back (digits of any system), that there
  is no third number, and for 12 hours that `am` and `pm` at the same numbers read differently.
- `edit`: `chat` (person, group, saved), `ours`, `kind` (text, caption, location, call), `state` (person: queued,
  left, delivered, read, failed; group: queued, sent, failed; saved: saved), `groupPrivate`, `chunked` (a text that
  went whole in chunks; since version 9 it changes nothing, e11), `wordsApart`
  (true when left out), `forwarded` (its words open with the header lines of a forward; false when left out),
  `ageMs`; whether Edit is offered (`editable`) and `how` (`local`, `inPlace`, `packet`).
- `forward` (version 3): edit cases of a forwarded text, `forwarded` true, none editable, in a list of their own so
  that a client reads them in the commit that gives it the rule.
- `written` (version 6): the packet `02 69` and what a reader takes of it (`packet`), the packets it drops (`drops`,
  each with its `why`), whether a text of ours sends one (`goes`) and what a text of the group is dated by once one
  came (`takes`) and the moments of such texts (`shown`), section 2.5; the numbers of the section under the top-level
  `written` (`waitMs`, `holdMs`, `held`,
  `oldestMs`, `length`). A client's test reads the `hex` with its own reader, writes the `packet` cases with its own
  writer, and feeds `takes` to the function that dates a text of a group.
- `shown` (version 4): the moment a message is dated by (section 2.4), in a list of its own for the same reason. A client's test also reads `forwarded` off a row of
  its own whose words open with a header line, and off one that only has the mark further on.
- `place` (version 11): where a person's text stands, the moment it is dated by and the time the head of a reply to it
  carries (section 2.4.3), in a list of its own for the same reason. Its texts that came live are dated within 2 s
  before they came; a `shown` case of a person's text is one that came late or within the window of 2.4.3, 1.

## 5. Choices made here that the coordinator's words do not settle

1. **A text that left without a receipt has no Edit** until its receipt comes (the desktop's rule for that moment),
   so an edit never races the text it changes. Android and iOS offer one today.
2. **A text that never left is changed in place, at any age**, from the menu on every client, as Android's In
   transit tray already does: no packet, no "edited" mark.
3. **The clock is the system's, the pattern the app language's** ("3:32 PM" in Russian words on a phone set to 12
   hours); and it covers the chat list, the tray and Attachments too, so a screen never shows two clocks.
4. **A forwarded text is never edited** (version 3, inbox #154; the coordinator, 14.12.2026), ours and in Saved
   Messages too, at any state and age: the words under "Forwarded from" are another's as they came, and an edit would
   put new words under that line, to people as the packet. A text that never left is no exception: it is a forward
   all the same. To change the words, send them as a new message.
5. **A message is dated by when its author sent it, never after it came** (version 4, inbox #198; the coordinator,
   14.12.2026, decisions D1 to D4): the list keeps its order of what came last; the desktop keeps the trailer's time
   in a column of its own (schema 21), read for this alone; the head of a reply carries the same moment, but for a
   person's text, whose head carries its second (version 11); a clock that runs behind is believed for a text that
   came late (version 11).
6. **60 s of a link that stood** (version 11): longer than what waited on a phone takes to go once the link comes up,
   but for a long queue of Android, and shorter than a pause between two texts that anyone notices. A text that comes
   after them stands where it came even when its sender sent it again only then. The last 64 rows of a chat that
   Android looks for a quoted message in hold the message an answer that comes now quotes.

## 6. The quote of a reply after an edit

Added 12.12.2026 (B1) from a tester's report (Khandaq Testers, 11.12.2026 23:20, iOS 1.4.38 and 1.4.39, Saved
Messages): "Тест1" sent, a reply "Тест2" to it (its quote "You / Тест1"), then "Тест1" edited to "Тест111" ("edited
23:17"); the quote of the reply still said "Тест1". The tester: the quote should change too.

### 6.1 What the clients do today

Written against master `3bbe5ed31`. A reply carries the words it quotes in its head (design/DESIGN.md, "Replies,
forwards, reactions"), and every client draws the quote from that head alone:

| | Android | iOS | Desktop |
|---|---|---|---|
| The words of the quote | the head's: A ChatBubbleUiHelper.java:1417-1419, and TalkBack A AirTranscript.java:1088 | the head's: I ChatReplyQuoteView.swift:84-86, and VoiceOver I MessageReplyHelper.swift:298 | the head's: D chatlog/chatmessage.cpp:648-656 (AirQuote::setQuote) |
| The quoted message is edited while the reply is shown | the reply's row is bound again (A MessagelistAdapter.java:1040, GroupMessagelistAdapter.java:753, `notify_replies_near`), with the same words | the reply's row is drawn again: with a person by `repliesQuotingNear` (I ChatPrivateController.swift:2937), in a group with the whole log (I ChatGroupController.swift:1618); the same words | the quote is drawn again when the history named its author (D chatlog/chatwidget.cpp:5107, `forgetQuotesNear`); the same words |

So on every client, with a person, in Saved Messages and in a group, after an edit of ours and after one of theirs (the
packets 186 and 0x41, a note edited in place), the quote kept the words it was written with. Only the name over it and
the deleted form ("Deleted message", inbox #10) followed the log.

### 6.2 The rule

1. **The words now.** The quote over a reply, and what a screen reader says of it, shows the words the message it
   quotes says now, when that message is here, was edited, and its words now are not those the quote carries.
2. **Which message.** The one the head names among the messages of this chat dated within 5 seconds of its time, the
   reply itself left out: by the id a reply written on this device carries, else by its words, then by its author,
   then by the nearest time; none whose author nobody confirmed, and no private message of a group. This is the rule
   that names the author over the quote (design/DESIGN.md "Replies, forwards, reactions", `target` of
   tools/replies). Its words changed, so a message dated further from the head than those 5 seconds is not found, and
   the quote keeps what it carries.
3. **Its words.** A text its own; a photo or a video the words of the caption the log shows under it, any item of an
   album those of the album's caption (MSG-20), as a reply to it quotes them; written as every quote is (one line, cut
   at the length each client cuts a quote).
4. **Edited.** The message, or the caption that gives a picture its words, carries the mark of an edit: the one each
   client keeps for "edited" by its time, ours, theirs or a note's. A message never edited keeps the words of the quote
   even when its time and its author name it: the quoted message may not be here, and that one is another of the
   same while.
5. **Kinds stay.** A quote that names a file by a label ("Photo", "Video", "Audio", "Voice message", "File", "Video
   message", "Album: 2 photos") or by its name keeps it: only the words of a caption follow its edit.
6. **A caption saved empty** is an edit of the caption, not a deletion of the picture, though it travels as the delete
   of its text (MSG-27): a quote of that caption names the picture by its label alone, "Photo", "Video" or "Album: 2
   photos" in the words of this device, without the old words. The caption is gone when the picture, found as in 2,
   shows none now and the quote carries words that are not its label, and the items of its album say that the album
   has a caption, or a message was deleted here dated from the picture to 5 seconds after it (the while of a caption,
   design/DESIGN.md "Pictures, files, voice, calls, places"). With a person, a message of theirs deleted here that
   came here in that while is in it too, whatever second it says: their text is dated by the second it says, on their
   clock (2.4.3), and their picture by when it came, on ours.
7. **Not here.** When the quoted message is not in this chat (never received, history cleared, dated further than
   5 seconds from the head), the quote keeps what the reply carried. When the message itself was deleted here, by us
   or by its author, the quote says "Deleted message", as before (inbox #10: a deletion within 5 seconds of the head
   nearer to it than every message still here, the reply aside). A text is never saved empty: the field ends the edit,
   and a receiver drops an empty edit (D3).
8. **Live.** An edit that comes, or is saved here, while the reply is on the screen draws its quote again at once, as
   a message that comes or changes near the time of a head draws it again today (6.1): the caption of a picture and of
   an album too.
9. **Nothing else changes.** The head of the reply stays as it came, byte for byte (an edit of the reply keeps its
   markup); a reply begun now quotes the words of the message as it stands; a tap on the quote leads where it led; the
   bar over the field shows what the reply being written carries.
10. **"You" over an edited message of ours** (the coordinator, 12.12.2026). The line over the quote says "You" over
    a message of ours for certain (docs/NAMES.md 9): a head with the tail of our key whose message, found as in 2, is
    ours and named by more than its time. Its words no longer name a message of ours that was edited, so such a
    message, found as in 2 and marked edited (for a picture its caption), is ours for certain as well: only its author
    edits it. The tail of our key alone, or a name, still proves nothing. A client whose id of a reply written here
    reads the words of the message (the desktop's) takes them out of it, so that an edit leaves the id as it was; a
    head written with an id of the old kind finds its message by its words and its time, as a head of another device.

### 6.3 What changes in each client

| Client | The quote |
|---|---|
| Android | the message the head names among `ReplyHeads.Near` (as `ReplyHeads.target` finds it for the author) gives its words now when they were edited; the quote and TalkBack show them (`bind_reply_quote`, `AirTranscript.spokenQuote`); the rows already bound again on an edit (`notify_replies_near`) show them |
| iOS | the same by `ReplyHeads.Chat.nearby`, whose rows say the words of a picture's caption (`ReplyTargetMatcher.pictureRow`); `ChatReplyQuoteView` and `spokenQuote` show them; the chat with a person draws the reply again as it does (`repliesQuotingNear`), the group with its log |
| Desktop | the same by `nearbyOf` and the rows of `entriesSaying`; `AirQuote` shows them; `forgetQuotesNear` draws again every quote whose words it found, not only those whose author it read from the history; the id of a reply written here (`ChatWidget::replyLocalId`) no longer reads the words of a text (6.2, 10) |

On every client the marks of messages deleted here that a quote already reads for "Deleted message" (iOS
`ChatDeletedReplyTargets`, Android `ReplyTargetTombstones`, the desktop `IChatLog::deletedTargets`) tell a caption saved
empty (6.2, 6), and the picture's label is the one a reply to a picture without a caption quotes, in the words of
this device. docs/PARITY.md MSG-33 follows each client's commit. A mark is dated as the head of a reply written
here names its message (section 2.4: Android `HelperReply.replyDate`, iOS `replyDateInterval` since 27.12.2026: the
moment it is shown, a text of a person the second it says), and so are a picture whose caption may have gone and the
rows near a head, which are read by both their times; the desktop keeps when an entry came (docs/PARITY.md GRP-24).
Android keeps with the mark of a person's message when it came here too (`HelperReply.cameMs`, `ReplyTargetTombstones`:
a line of its own, which a reader of two numbers a line skips), and the while of a caption reads either (6.2, 6).

### 6.4 Cases

`tools/replies/reply_vectors.json`, "edits", made by `tools/replies/build_reply_vectors.py` with the other cases of
replies (28 cases, 54 heads): a `log` whose edited messages carry `edited` and their words now and whose messages
deleted here carry `deleted`, and `quotes`, heads as they came (`id`, `ms`, `author`, `words`), `at` the time of the
reply (null: an hour on), what the quote `shows`: the words `from` the `message` or the `head`, the `label` of a
picture (in English; a client shows its own words), or nothing, `deleted`; and whether the line over it says "You"
(`you`, 6.2, 10). A client's test puts each case on the rows it keeps, a reply under each head, and reads the quote it
draws.

### 6.5 Choices made here that the coordinator's words do not settle

1. **Only an edited message changes a quote** (6.2, 4; the coordinator, 12.12.2026: accepted): a quote found by its
   time and its author alone may be of another message of that while, whose words would then stand under the reply.
   One edited stands there as the tap leads to it (the case "another of its author of that while was edited").
2. **A caption saved empty** (6.2, 6; the coordinator, 12.12.2026): an edit of the caption, so its picture's label, not
   "Deleted message" and not the old words. The evidence that it was a caption is the album's tag or a deletion in the
   while of a caption: a photo that never had one here keeps the words of the quote.
3. **The quote, not the head.** The words now are drawn, never written into the head of the reply: an edit of the
   reply keeps the head as it came, and an older client still shows the words it was written with.
