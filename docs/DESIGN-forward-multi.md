# Forward to several chats at once (v1)

Inbox #122 (testers' ideas, iOS, 01.12.2026; taken by the owner on 03.12.2026): when a message is forwarded, the
chats it can go to must be seen, as in another messenger, the person chooses where it goes, and may choose more than
one chat; one Send for all of them.

**Status:** contract for every client, ready to build; its choices were decided on 04.12.2026 (§10). The owner may
change any of them later, so each lives in one place of each client. Amended 14.12.2026 (inbox #153): a picture
goes with its caption, and a forwarded text is never a caption (section 5, G8); the choice of Select goes the oldest
first on iOS too (G9). Amended 15.12.2026 (inbox #171): a forwarded file says whom it came from, as a forwarded
text does (section 5.1, G10). **Clients:** Android (`khandaq-android-trifa`),
iOS (`khandaq-ios`), the desktop (`khandaq-desktop`: macOS, Windows, Linux). **PARITY:** a new row MSG-24, and MSG-05
corrected (§9).

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, iOS under
`khandaq-ios/Antidote/`, the desktop under `khandaq-desktop/src/`. Line numbers are those of master `d3dd3f2d9`.

## 0. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| Where Forward starts | the message menu, only for a text or an album with an item on the device (`AirMessageMenu.java:118-121`); a photo with a caption has none; the Select bar (`ToolbarActionMode.java:257-275`) | the menu of a message and of an album, 1:1 (`ChatPrivateController.swift:1831-1837`, `:1145-1146`) and group (`ChatGroupController+MessageTools.swift:744-751`); the Select bar of a 1:1 chat (`ChatPrivateController.swift:931-942`, `:2472-2487`) | the menu of a message (`widget/form/genericchatformmenu.cpp:423-426`) and of an album (`:832-835`); the Select bar (`widget/air/airpinnedbar.cpp:239-276`, `chatlog/chatselection.cpp:115-117`) |
| The picker | a bottom sheet with a search (`AirForwardPicker.java:181-195`) | an action sheet of names only, without tiles or a search (`ChatMovableDateCell.swift:703-735`, two more copies at `:755-796` and `MediaAlbumActions.swift:88-124`) | a dialog "Forward to" with a search and Send (`widget/air/airchatpicker.cpp:155-157`, `widget/widget.cpp:6891-6936`) |
| What it lists | Saved Messages, people, groups; not old conferences, groups left, relay friends (`AirForwardPicker.java:93-101`, `:149`) | Saved Messages, then the first 25 chats by activity, so at most 24 others; contacts without a chat are missing | Saved Messages, people (with or without a chat), groups (`model/air/airmessagemenu.cpp:158-181`); Saved Messages left out when a file goes |
| Order | Saved, pinned, then online before away, by activity (`AirForwardPicker.java:108-146`, `AirModel.java:1152-1168`) | Saved, then by activity | Saved, then by activity, then by name |
| Choice | one; a tap sends at once, a toast and a sound, the chat stays (`AirForwardPicker.java:201`, `:263-304`) | one; a tap sends at once, a sound, no toast, the chat stays | one, the first row chosen already (`airchatpicker.cpp:172-173`, `:196-198`); Send opens the target, then sends (`widget.cpp:6926-6927`) |
| Several messages | joined, oldest first, into one message (`FavoritesChatHelper.java:498-527`) | one by one, oldest first (`ChatMovableDateCell.swift:766-779`) | one by one, in the order of the log (`genericchatformmenu.cpp:557-609`) |
| Files, photos, voice | never to a person or a group: only a copy into Saved Messages (`FavoritesChatHelper.java:831-851`); the Select bar drops them without a word, and with only files does nothing (`AirForwardPicker.java:168`) | a new transfer of the same bytes under the same name (`ChatMovableDateCell.swift:933-945`) | a new transfer (`genericchatformmenu.cpp:265-268`) |
| An album | always into Saved Messages, never the picker (`MediaAlbumActions.java:327-378`) | a new album (`MediaAlbumActions.swift:158`) | its items and its caption one by one: no album at the other end |
| Refusals | none said: a person offline or a group not connected queue the text | none said: every failure block is empty (`ChatMovableDateCell.swift:918`, `:941`), an observer's forward fails and still plays the sound | a group where we may not write or whose Send waits says why in a toast (`widget/form/groupchatform.cpp:1888-1895`); a file to a person offline is refused in a dialog (`widget/form/chatform.cpp:1087-1098`) |
| Share from another app | its own screen without a search, one choice, groups left still listed (`ShareActivity.java:131-137`, `FriendSelectSingleActivity.java:141-196`) | the same 25-chat sheet (`ActiveSessionCoordinator.swift:784-812`) | n/a: a file is dropped on an open chat |
| Tests | `AirForwardPickerTest`, `AirForwardTest`, `ForwardOriginTest`, `ForwardVectorsTest` | `MessageForwarderTest`, `ForwardVectorsTests`; nothing on the picker | `airmessagemenu_test.cpp`, `airforward_test.cpp`, `chatselection_test.cpp`; nothing on the picker |

The header a forward writes over a text is one contract already (`tools/forwards/forward_vectors.json`, design/DESIGN.md
"A forwarded message") and does not change here.

**Gaps found on the way**, each to be closed by the commit of its client (the parity rule):

| | Gap | Clients |
|---|---|---|
| G1 | A file, a photo, a voice note or an album is not forwarded to a person or a group; the Select bar drops files without a word | Android |
| G2 | Several messages go as one message | Android |
| G3 | A group's Select bar has no Forward | iOS |
| G4 | A forward that fails says nothing, and the sent sound plays | iOS |
| G5 | An album arrives as separate files and a text | desktop |
| G6 | Saved Messages takes no file | desktop |
| G7 | The share picker lists groups that were left | Android |
| G8 | A photo or a video goes without its caption; a text forwarded right after a picture becomes its caption (inbox #153, 14.12.2026) | every client |
| G9 | The choice of Select goes the newest first (inbox #153) | iOS |
| G10 | A forwarded file, photo, video, voice note, circle or album says nothing of whom it came from: it stands as a message of the sender's own, on the sender's side too (inbox #171, 15.12.2026) | every client |
| G11 | A group we left stands in the picker of a forward and of a share as one that takes a forward, and in Send to group of a file opened in Khandaq: what goes there never reaches it (22.12.2026) | iOS |

So MSG-05 ("Forward, Saved Messages") says `yes` where every client has a part of it (§9).

## 1. What the others do

- **One way:** Forward opens the list of chats with a search at the top, the latest first. On the phones a tap on one
  chat sends there and opens it; several chats are chosen with a long press (or Select), then sent together under one
  optional comment, which goes first. Options hide the author's name or the captions. A group with topics asks for the
  topic.
- **A second way:** a tap marks a chat and nothing goes until Send; the chosen stand in a bar at the bottom with the
  Send arrow. At most five chats at a time; a message forwarded many times goes to one chat only.
- **A third way:** a list with a search; a tap marks a chat, the chosen stand in a bar with an optional message and
  Send.

The testers asked for the list and for more than one chat; the second and the third way give both with one gesture,
and nothing goes by accident (§10, F1).

## 2. Words

- **The picker:** the screen (a phone) or the dialog (the desktop) where the chats are chosen.
- **Chosen:** a chat marked in the picker. **The bar:** the strip under the list that names the chosen, holds the
  comment and Send.
- **Goes now:** what the composer of that chat would do with a text now: send it, or keep it in transit for a person
  offline, or wait in the group's queue. A chat whose Send is disabled now (a group where we may only read, a group
  whose hint stops Send, design/DESIGN.md "The hint under the field") does not take a forward now.

## 3. Where Forward starts

On every client, for every kind of message: a text, a photo, a video, a file, a voice note, a location, an album, and
a choice of several of them in Select, in a chat with a person, a group and Saved Messages; from the menu of a message,
the menu of an album, the viewer where it has the action, and the Select bar of a person's chat and of a group (G3).

- Forward is offered when the content of every message chosen is on this device. A file still coming, one not
  accepted, one deleted from the disk, or a file of Khandaq Community waiting for its tap (MED-11) takes it away; in
  Select the bar's Forward is disabled and says why when pressed: "Files that are not on this device yet can't be
  forwarded."
- A private message of the group feed may be forwarded; its own group is not listed for it (iOS does this today,
  `ChatMovableDateCell.swift:699-701`), since there it would show private words to every member
  (DESIGN-group-contacts-private-mentions.md §2).

## 4. The picker

One picker for Forward and, on the phones, for sharing from another app (§7).

- **Phone:** a sheet of the full height with a grab handle, the title "Forward to", Cancel, and the search field under
  the title; the keyboard does not come up by itself, so the list is seen at once. **Desktop:** the dialog of today
  (`AirDialog`), as tall as 8 rows (6 today, `airchatpicker.cpp:51`), with the search focused, so typing filters
  at once.
- **A row** is the row of the chat list in its compact form: the tile (with the online dot of a person,
  DESIGN-online-badge.md section 3; on the phones since 21.12.2026, and it follows their presence while the picker is
  open), the title, one line under it, and at the end edge a round check (`badge` by `badge`, a ring of `strong` in
  `line`; chosen: filled `ink` with an `on-ink` check). Height `row-desk-compact` on the desktop, 56 on a phone.
- **Listed:** Saved Messages; every contact, those without a conversation too, and those who have not accepted our
  request yet (a text waits for them in transit, as from their chat); every group we are in, Khandaq Community
  included. **Not listed:** blocked keys (they are no contacts), groups left, old conferences, Android's relay friends,
  requests we have not accepted, and, for a private message of a group, that group.
- **Order:** Saved Messages, then the chats pinned in the list (the one pinned last first), then all others by their
  latest message, the newest first, then contacts without a conversation by name; ties by title, then by key. Never
  by presence: the rows must not move while a person chooses (Android sorts by it today). The order is taken when the
  picker opens and stays while it is open.
- **A row that does not take a forward now** stays in the list, dimmed (`ink-3`), with a line that says why, the words
  of that chat's own hint ("Read only", "No connection to the group", "Nobody else is online"), and does not take a
  mark. A person offline does take one: their texts wait in transit as from their chat.
- **Search** filters by title as the command line does: any part of the title, case and diacritics folded, any
  script; Saved Messages answers to its title in the app's language. Chosen rows stay chosen while the search hides
  them, and the bar still counts them. No match: "No chat by that name" (Android's words today).
- **Keyboard (desktop):** Up and Down move, Space marks, Enter sends once something is chosen, Esc closes. A click on
  a row marks it; a double click marks it and sends (a quick way to one chat).

## 5. Choosing and sending

- **A tap marks a row**, a second tap unmarks it. Nothing goes until Send (F1).
- **At most 20 chats** (F2). The 21st tap changes nothing and says "You can choose up to 20 chats".
- **The bar** comes up with the first mark: the titles of the chosen, isolated (NAMES.md §6.2), joined by the list
  separator of the language and cut at the end with "…"; a comment field "Add a comment" (one line, growing to five,
  the byte counter of the composer); and Send, which reads "Send (3)". With no mark the bar is gone.
- **Send** goes through the chosen chats in the order they were marked, and in each:
  1. the comment, if one was written, as a text of the composer of that chat (a long one in parts ended between
     words, as the composer cuts it);
  2. the messages, in the order they stand in the log, oldest first, **each as a message of its own** (G2; iOS sent
     the choice of Select the newest first, G9):
     - a text with one forward header by `tools/forwards` (`to`: `saved` for Saved Messages, `people` for a person
       and for a group), cut into parts as the composer cuts a long text when the header makes it longer than a
       message;
     - a photo, a video, a file or a voice note as a new transfer of the same bytes under the same name, without a
       header (as iOS and the desktop do today; G1), or into Saved Messages as a copy kept on this device (G6). The
       same name is the one it came with or went out under, never the one this device keeps it under on its disk:
       the desktop keeps a group's file whose name was taken as `voice_1A2B3C4D.file (1).m4a`, iOS as
       `voice_1A2B3C4D.file 2.m4a`, and either is no voice note's name (15.12.2026). Android keeps such a file under
       its name, `_`, letters and digits and its extension, and forwards a person's file under the name its message
       keeps and a group's under the one its row keeps (`file_name_came`, 16.12.2026; a group's file that came
       before goes under the name it is kept under). A photo or a video cleaned for the forward (MED-25) goes under
       the name of its copy;
     - a photo or a video with a caption (the one the chat shows under it, design/DESIGN.md "Pictures, files, voice,
       calls, places") as one message, as the Send of that chat sends a picture with a caption: the new transfer,
       then its caption right after it as a text of its own, without a header, so that the chat at the other end
       takes it for the caption (the same author, 0 to 5 seconds after its picture); into Saved Messages the copy and
       then its caption as a note (G8, inbox #153). The caption is never chosen apart from its picture: Select takes
       the picture, a reply and the menu name it with its caption, and the caption goes with it;
     - an album as one album with a new album id and its caption, by DESIGN-media-albums.md (G5); into Saved
       Messages as an album too;
     - a location as its text.
- Each chat goes on its own: one that fails does not stop the others. A file is read from the disk once and sent to
  every chat from that copy (iOS copies it per send today).
- **A forwarded text is no caption** (G8, inbox #153). A text whose words open with the header lines of a forward
  (`parse` of `tools/forwards`) is never the caption of a picture, on any client and in any chat: forwarded right
  after a picture (a photo and a later text chosen in Select go in that order), it stands as a message of its own
  under its line "Forwarded from". Before, it stood under the photo as its caption, and the photo's own caption,
  which no client forwarded, was lost: "Как у вас зима проходит?)" gave way to Abdu-Rauf's words. The rule is the
  caption rule of each client (Android `ChatCaptionHelper`, iOS `isCaption(_:forFile:)`, the desktop
  `Air::isCaption`) and `fits` of `tools/replies`, whose cases are its list "forwards".
- Every message that goes is the same as one sent from that chat: the tray of messages in transit, the marks, the
  push wake, the drafts untouched.

### 5.1 The line of a forwarded file (inbox #171, 15.12.2026)

A file, a photo, a video, a voice note, a circle or an album that goes to a person or a group carries the line of a
forward, "Forwarded from" and the name, as a forwarded text does (G10; before, it stood as a message of the sender's
own, with nothing to say whose it was). Its words on the wire are a text of the header lines of `tools/forwards`, the
same header a forward of a text writes for that row (`write`, `to` people), and after them the caption of a photo, a
video or an album when the chat shows one; with no caption the header alone. That text is **the line of the file**:
it goes right after the file, as a caption goes, and nothing else of the sender goes between the two.

In a group where the first sight decides for the file (DESIGN-ngc-signed-history-sync.md section 12, rule 7), the
line goes as its caption goes there, by the contract of docs/LARGE-FILES.md section 11.4 (29.12.2026), which no
client writes yet: in the fields of the file's BEGIN, never as a text, and the receiver writes it as the author's
text 1 ms after the file's row, taken by the rules below.

**The forward tag.** The id the sender chooses for a single file (DESIGN-media-albums.md 2.2: the Tox file id to a
person, the 32 bytes at `[8..39]` of a group's file packets) is the forward tag:

| offset | size | field |
|---|---|---|
| 0 | 3 | magic `4B 51 46` ("KQF") |
| 3 | 1 | version `01` |
| 4 | 8 | forward id: random, never all zero, the same in the file and in its line |
| 12 | 1 | index: `00` for the file, `FF` for its line |
| 13 | 1 | flags: bit 0, the file is in a topic of the group, whose id is in bytes 14 to 21 (docs/DESIGN-group-topics.md 12.4, 24.12.2026); bits 1 to 7 are 0 when sent and ignored when read |
| 14 | 18 | random, made anew for the file and for the line; with flags bit 0, bytes 14 to 21 are the topic's id |

32 bytes are a forward tag when bytes 0 to 3 are `4B 51 46 01`, the forward id is not all zero and the index is `00`
or `FF`; anything else is an ordinary id. An album keeps its album tag, with flags bit 1 set on its items and its
caption (DESIGN-media-albums.md 2.1): its caption is its line, the header always there, the words after it the
album's caption, and flags bit 0 set even with no words. A circle keeps its circle tag, with flags bit 0 set
(docs/VIDEO-MESSAGES.md section 3), and its bytes 12 to 19 are its forward id.

**How the line finds its file**, never by time alone:
- **to a person** the line is a msgV3 text whose id is the forward tag with index `FF` and the forward id of the file:
  it is joined to the file of the same author with that forward id, whenever each comes. Until the file is here, it
  is an ordinary forwarded text;
- **in a group** a text has no id the sender chooses, so the line is the first text of the file's author, not private
  and not a place, dated 0 to 5 s after the file's row (dated when its offer comes, DESIGN-media-albums.md 2.3), whose
  words open with the header lines of a forward, and only when the file's id is a forward tag, an album tag with flags
  bit 1 or a circle tag with flags bit 0. For rows of the group's history that name nobody, that author is the one
  an album goes by: the key they claim through the member that relayed them (DESIGN-ngc-signed-history-sync.md
  section 13, rule 6). A forwarded text is no caption (section 5) stays the rule for every other file: only a file
  that says a line follows takes one;
- an album's caption is joined as DESIGN-media-albums.md 2.3 says (by its tag to a person, by item count minus 1 in a
  group).

**What every client shows**, on the side of whom sent it (theirs at the start edge, ours at the end edge): the line
"Forwarded from" and the name over the picture, the album, the voice note, the circle or the file, as over a
forwarded text (design/DESIGN.md "Replies, forwards, reactions"), and the words after the header as the caption of a
photo, a video or an album; a voice note, a circle and a file show no words. **The sender's own row shows it too:** the
sender keeps its line as it sent it, joined by the same rule, so the file it forwarded says "Forwarded from Author" on
its side as on the other.

**A forward of a forwarded file** writes the header `tools/forwards` writes for a text of that row: a forward of ours
goes on with its line, so its first author stays (the outer header of three); a forward that came names the one it
came from, whatever its line says; a file of our own names us, and goes into Saved Messages with no line.

**Saved Messages.** A file forwarded into Saved Messages is kept as a copy (G6) with its line as a note, the header of
`to` saved (the group of a member's file kept there), and stands at the side of whom it names, as a forwarded text
kept there does (the "shown" of `tools/forwards`); a file of our own goes there with no line. A file of Saved
Messages forwarded to people goes with the header a text of Saved Messages writes (the group left out).

**An older client** reads the tag as an ordinary id and the line as a forwarded text after the file: it shows the
file, then "Forwarded from" and the name over the words; a photo's caption with a header is a text of its own there,
or its caption with the header in its words on a client older than the rule of section 5.

**Notifications** (15.12.2026). A file that says a line follows and its line alert once, as an album and its caption do
(DESIGN-media-albums.md 5.5): of the two, joined by the rule above, the first to come alerts and the other alerts
nobody. The file comes first as it goes first: it alerts as a file does, and its line alerts nobody when it comes. A
line that comes first, which only a person's can (by its tag, whenever each comes), alerts as a forwarded text does, and
its file alerts nobody. Android brings the chat's notification up to date without a sound when the second comes: the
file's words, then "Forwarded from" and the name as the line over the file says them, then the words after the header (a
picture's caption); iOS and the desktop leave the alert of the first as it is. A file and its line are remembered for 30
minutes after the last of the two came; after that each alerts as any message. An album's line is its caption, which
DESIGN-media-albums.md 5.5 folds. Rows that alert nobody anyway (a muted chat, Only when someone mentions you, a hidden
member) fold nothing either.

**Unread** (15.12.2026). A file and its line count as one unread message, as an album with its caption does
(DESIGN-media-albums.md 5.5): of the unread rows of a chat, a line whose file is unread too, joined by the rule above,
counts with its file, once; a line that comes after its file was read counts, as the news of that file. Opening the
chat reads both at once. The desktop counts what alerts, so its gate of the notifications counts the pair once.

**Wakes** (15.12.2026, docs/PUSH_PREVIEWS.md). The line of a forwarded file wakes nobody, as an album's caption does
(DESIGN-media-albums.md 5.6); the wake of its file carries whom the line names (`fn`) and its words (`fc`), and the
wake of an album forwarded, its item 0's, carries `fn` beside its `ac`. The phones show them under the file's words,
as their own notification folds the line. The plan of a contact's wakes (docs/WAKE.md W1) counts the line as any
text that waits, as it counts an album's caption. A client older than this rule reads neither field and shows the
file as before; the line then comes over Tox as a forwarded text, once the phone is up. Android and iOS send and show
both fields; the desktop's wakes go without them (phones first, 15.12.2026).

The cases: `tools/forwards` (`tags`, `lines`, `files`, `alerts`, `unread`); the previews: docs/PUSH_PREVIEWS.md, "Test
vectors".

## 6. After Send

- **One chat chosen:** that chat opens, at its end (the desktop does so today, the first way of §1 too) (F3).
- **Several:** the picker closes, the chat the person was in stays, and a toast says "Forwarded to chats: 3".
- **Something was not sent:** the toast names each chat that did not take all of it (nothing, or the texts without a
  file it refused), with the reason in its own words: "Not sent to «Lessons»: Read only." It stays until it is
  closed. A message that went into transit is sent, not failed.
- The sent sound plays once, and only when something went (G4). Select ends.
- **Left without Send** (Cancel, a swipe down, Back, a tap outside, Esc): nothing goes, and the Select the messages
  were chosen in is there again with the same choice, to forward it once more or to do something else with it (inbox
  #168, 14.12.2026; before, Select ended as the picker opened, and the choice was lost). Select ends only after Send.

## 7. Sharing from another app (phones)

iOS already asks with the choice of Forward (`ActiveSessionCoordinator.swift:784-812`); it gets this picker and its
many chats. Android's share screen (`FriendSelectSingleActivity`) gives way to this picker (G7). One chat chosen: it
opens as each client opens it today (iOS sends through that chat's composer, Android puts the text in the field). On
Android a group with topics asks for its place (§8), and that place opens: with a text in its field (26.12.2026), or
once files go there as to a group without topics, through the preview of one chat with its caption and Group or
after the question of a send of more than 15 minutes (27.12.2026). On iOS (28.12.2026) it asks too, and the share goes
into that place as to a group without topics, its photos and videos through the preview of the screen of the place.
Several: the shared text, link or files go to each as in §5, with the comment first. A file opened in Khandaq on iOS
asks Send to contact or Send to group instead; the groups of Send to group are those of §4, so not one we left (G11).
Send to group asks a group with topics for its place too (section 8, 29.12.2026).

The desktop (parity SYS-01, 14.12.2026) takes files another program hands it, and only files:

- **Where they come from.** macOS: Open With and a file dropped on the Dock icon; the Info.plist declares any file
  (`public.data`) at the rank Alternate, so Khandaq is never the default app of a file, and each file comes as an open
  event (`QFileOpenEvent`). The Share menu of macOS lists only apps with a share extension, an app extension the Qt
  bundle does not build, so Khandaq is not in it. Windows: Send to, a shortcut `Khandaq.lnk` in the person's SendTo folder that the installer
  puts there and Settings > Data and storage > Sharing from other apps puts there or takes away (a portable copy puts
  its own); Windows starts the program with the files. Linux: Open With, the `.desktop` entry listing the kinds of file
  in `MimeType` and passing them with `%U`, as paths or `file:` URLs (one `Exec` for them and for the links of its two
  schemes).
- **What is taken.** A file that is here: a folder, a link to nothing, a name that names nothing and another scheme's
  URL are left out, and so is the same file twice. One link of ours or one profile file alone keeps its way
  (docs/LINKS.md §13, Import profile).
- **Another instance.** A start with files whose Khandaq already runs hands them to it over IPC and quits: the event
  `share`, each part `<part>/<parts>` on its first line and the paths one to a line, as many parts as the paths need,
  16 at most. Files that come in a burst are one share: 300 ms of quiet, 2.5 s while parts are still to come.
- **When.** The share waits, in memory, for a profile to be open, its window up and the lock open (docs/DESIGN-spaces.md
  9.5, 9.6); a start that does not open a profile drops it, and the person shares again.
- **The question.** The window comes to the front with "Send to": this picker, one chat at a time and no comment; a chat
  that takes no file now is dimmed with its reason. Next opens that chat with the files in the dialog of files dropped
  there (the list, or the album of two or more photos and videos with its caption), and nothing goes before its Send.
  A share that comes while one is asked joins it; Cancel and Esc drop it.

### 7.1 Reading what was shared (SYS-01, 25.12.2026)

A file another app shares on a phone may be read only while the share lasts. On Android the right to read it belongs
to the share screen and ends soon after that screen closes; the provider refuses a file read later. Before this, a
file shared to one person or group was copied for sending after the screen had closed: its row came and went, and the
log of the copy said only that no file of its name was there.

- **Android, one person or group.** The share screen opens the files before it sends them, off the main thread, all
  at once, each within 30 s, and says "Preparing the file" meanwhile. The copy for sending reads the file opened for
  it, with the name and the size its provider gave then (`SharedSources`); the paths that send it take that name
  before they ask the provider, which refuses once the right has ended. At most 40 files are held open at once in
  the app: a phone before Android 10 gives a process 1024 descriptors, and its sockets and its database take a part of
  them. A share of more than 40 files to one chat is copied into the app while the screen stays, as a share to several
  chats is. A file held is closed when no copy of its share began for 30 minutes (the copies go one after another,
  and a provider that fetches a file can take minutes), and the first one held is closed for a new one when all 40
  places are taken.
- **What is said.** A file that could not be opened, or not within 30 s, does not go, and "The file was not sent. Try
  again" stands under the field of the chat, which opens either way; the others go in their order. The share screen
  closed while its files are being opened, or a newer share coming: nothing goes, and what was opened is closed.
  Cancel at the question of a long send to a group closes what was held for it. A copy whose file its provider
  refuses writes the provider's words in the log, not that a file is missing.
- **Several chats and Saved Messages.** Copied into the app while the share screen stays, as before.
- **iOS.** The share extension copies each file into the container of the app group before it closes, so the app reads
  its own copies. A file it cannot read (its provider refuses it, or it is gone) keeps its place in the share, without a
  copy and under the name it had (`ShareInboxCollector`); a sealed share (spaces on) keeps it so too. It does not go,
  and the question of where the share goes does not name it; the others go in their order. In the one chat the share
  goes to, "The file was not sent. Try again" stands under the field, in the colour of a failure, once nothing stands
  over the chat (the preview of the share's photos and videos, an alert of a file refused) and no lock is up, for 6 s or
  until the person types, as Android's line under the field (`AirComposeHintView.showNotice`); VoiceOver hears it once
  it shows, after what it says ([SPOKEN.md](SPOKEN.md) section 5). While something stands over the chat, the words look
  again every half second, only while the app is in front and for a minute at most (PWR-01); then they wait in memory
  for the chat to come on screen, the app to come to the front, a lock to go or what stood over the chat to close. A
  share to several chats says it once, as the last line of the toast of the result, which then stays until OK. Files
  none of which could be read, with nothing else, are not kept: the sheet of the extension says those words at once. A
  share with nothing at all the extension can read says "This could not be passed to Khandaq.", as before; a text that
  did not come says nothing of its own, as before. Every provider is read at once, each within 30 s, as Android opens
  its files: one that has not answered by then is a file not read, and the sheet goes on. The load is cancelled where
  the system gives its progress, and what comes after is not kept (`ShareInboxCollector.Reading`).
- **The desktop.** It gets paths, which no right of a share limits, and reads them at Send; a file it cannot read is
  said with its name. A group file of more than one packet that passes that check and then cannot be opened in its
  send is said as a group not connected; next, the words of a file not read.

## 8. Edge cases

- **The source changes while the picker is open:** what goes is read at Send. A message deleted since is left out and
  the toast says "A deleted message was not forwarded". A file deleted from the disk since is the same.
- **A chosen chat goes** (a contact removed or blocked, a group left) while the picker is open: its row goes and its
  mark with it; the bar counts again.
- **Our node offline:** texts wait in transit as from each chat; a group follows its own hint (§2).
- **The same chat** the message is in may be chosen, as in another messenger.
- **A message near the limit:** the header and the comment never make a message longer than its limit (1334 bytes to
  a person after the msgV3 header, 1372 in a group); the words go in parts instead.
- **Twenty chats and a large file:** twenty transfers, each as today; MED-14 refuses a file over the limit of a chat
  before anything goes, and the toast names that chat.
- **Right to left:** the check stands at the end edge, the bar mirrors, the names are isolated.
- **Screen readers:** a row says its title, "selected" or not (the system's own trait on the phones,
  `AirAccessible` on the desktop) and, when dimmed, why; Send says "Send to 3 chats".
- **Topics** (DESIGN-group-topics.md 12.15, decision 6; Android since 26.12.2026, iOS since 28.12.2026): a tap on a
  group with topics asks for its place, in a sheet under the group's name: General first, then its topics as its list
  shows them, each with its tile; a topic closed to us is dimmed and says "The topic is closed". The place chosen
  marks the group, and its row says the place under its title; a tap on the row takes the mark and the place away, and
  a chat gone takes its place with it. Send writes into that place (12.2): each text, the comment and the line of a
  file open with the block of a topic, General writing none, and each file carries the topic in its id (12.4), so all
  of it stands there (rules 33 and 34); a topic closed to us since it was chosen takes nothing, and the toast says so.
  The one chat chosen opens on its place, the list of topics under it, or on the feed alone while the group shows as
  messages, a view with no list of topics. What is forwarded from a topic of another group never carries that topic:
  its words are read without the block, and its files take new ids (5.1). The picker of another verb (AUTO-DELETE.md
  section 10) asks for no place. The desktop forwards into General until it has it.
  What is shared from another app to a group with topics (section 7) goes into the place chosen for it as to a group
  without topics, to one chat through its preview or the question of a long send, to several into the place of each;
  the one chat a share went to opens on its place alone, Show as messages on or not, and on General with none chosen.
  A topic closed to us since it was chosen takes none of it: to several chats the toast says so, as after a forward;
  to it alone its files go nowhere, its text is kept as the draft of the place (Android fills its field with it, as
  with a text shared to an open topic; iOS keeps the comment and the text after the draft the place had), and the
  place opens with its bar "The topic is closed" in place of its field.
  A file opened in Khandaq on iOS (Open in, then Send to group; 29.12.2026) asks a group with topics for its place in
  the same sheet, over the list of groups; Cancel and a swipe of the sheet go back to the list, which takes a tap
  again. The file goes into the place chosen as a file of a share goes, its id carrying the topic, and that place
  opens alone; a topic closed to us since it was chosen takes nothing, and its place opens with its bar "The topic is
  closed". A group without topics takes the file as before.

## 9. Strings, tests, PARITY, order

### Strings

The same words on every client, in its own store (Android `strings_air.xml`, iOS `Localizable.strings`, the desktop
`AirStrings` and `translations/*.ts`). Counts take the form "label: N", so no plural rules are needed. Kept as they are:
Forward, "Forward to", "Search chats", "No chat by that name", "Forwarded to %1".

| What | en | ru | ar | zh-Hans |
|---|---|---|---|---|
| comment field | Add a comment | Добавить комментарий | أضف تعليقًا | 添加评论 |
| Send with the count | Send (%d) | Отправить (%d) | إرسال (%d) | 发送（%d） |
| Send, spoken | Send to chats: %d | Отправить в чаты: %d | إرسال إلى الدردشات: %d | 发送到聊天：%d |
| the 21st mark | You can choose up to 20 chats | Можно выбрать не больше 20 чатов | يمكنك اختيار 20 دردشة كحد أقصى | 最多可选择 20 个聊天 |
| toast, several | Forwarded to chats: %d | Переслано в чаты: %d | تمت إعادة التوجيه إلى الدردشات: %d | 已转发到聊天：%d |
| toast, a chat that got nothing | Not sent to %1: %2 | Не отправлено в %1: %2 | لم يُرسل إلى %1: %2 | 未发送到 %1：%2 |
| toast, a message deleted meanwhile | A deleted message was not forwarded | Удалённое сообщение не переслано | لم تتم إعادة توجيه رسالة محذوفة | 已删除的消息未转发 |
| toast of a share to several chats, a file not read (iOS, section 7.1; Android says it under the field, or as a toast of its own) | The file was not sent. Try again | Файл не отправился. Попробуйте ещё раз | لم يُرسل الملف. حاول مرة أخرى | 文件未发送，请重试 |
| a dimmed row of a read-only group | Read only | Только чтение | للقراءة فقط | 只读 |
| Select bar, files not here | Files that are not on this device yet can't be forwarded | Файлы, которых ещё нет на этом устройстве, переслать нельзя | لا يمكن إعادة توجيه ملفات ليست على هذا الجهاز بعد | 尚未下载到此设备的文件无法转发 |
| a dimmed Saved Messages, a forward with a file (the desktop, G6) | Text only on this computer | Только текст на этом компьютере | نص فقط على هذا الكمبيوتر | 此电脑上仅保存文字 |

The cap is written into the words, not passed as a number: "20 чатов" and "20 دردشة" are right for 20 and wrong for many
other numbers; a change of the cap changes the four strings.

### Tests

One rule, three ports: `tools/forward-targets/build_forward_target_vectors.py` writes `forward_target_vectors.json`
in a commit of its own before the clients, beside `tools/forwards/` (whose header rule it calls). Pure functions and
cases:

| Section | The function | Cases |
|---|---|---|
| `rows` | the chats (kind, title, pinned, latest message, may write now and why, left, blocked, request), the messages forwarded (a private one of a group or not), a search | the order of §4; dimmed rows and their reason; a group left, a blocked key, a request of ours and its own group for a private message not listed; a search in Arabic and Chinese, with diacritics; chosen rows kept while hidden |
| `choose` | taps on rows | marks, unmarks, the 21st refused, a dimmed row refused |
| `plan` | the chosen in the order marked, the messages, a comment | per chat: the comment, then each message as its kind (`text` with its header target, `file`, `album`, `location`), Saved Messages copies, the parts of a long text |
| `result` | the outcome per chat | one chat: open it; several: the count; failures named with their reason; nothing sent: no sound |

Each client runs every case through its own code, not a copy of the reference. The glue, named in the vectors as
`tools/forwards` names it: the picker lists and orders (a test that builds it from a store of 30 chats), a Forward to
three chats sends to three (a fake send path counts the calls, Saved Messages included), a failed chat is named, and
the Select bar of a group offers Forward (iOS, G3). iOS snapshots of the picker (light, dark, Arabic right to left);
the desktop's offscreen render; Android's Robolectric render, labelled as not a device.

### PARITY

| Id | Feature | Android | iOS | macOS | Windows | Linux |
|---|---|---|---|---|---|---|
| MSG-24 | Forward: one picker of chats with a search, several chats at once with one Send and an optional comment, every kind of message to a person, a group and Saved Messages, the result said (DESIGN-forward-multi.md) | no | no | no | no | no |
| MSG-05 | Forward, Saved Messages (corrected) | part (G1, G2) | part (G3, G4) | part (G5, G6) | part | part |

The rows go into `docs/PARITY.md` with the commit of the reference; each client's commit turns its marks. The ids
MSG-21 to MSG-23 are left free: the branches of task 19 claim MSG-21 twice already.

### Order

The reference and its vectors come first, in a commit of their own (`tools/forward-targets`, with the check in the CI,
the MSG-24 row and MSG-05 corrected); then one commit per client, in any order, each with its PARITY marks, its strings
in four languages and its tests red on the code before: the desktop (G5; its picker was the nearest to the contract, so
the reference was proved against it), Android (G1, G2, G7) and iOS (G3, G4). The check of the vectors names the tests
of a client once its test files are all in the tree. G6 (files in the
desktop's Saved Messages) comes with task 14 (desktop, part 2), which gives Saved Messages files, voice notes and
forwards with files; until then the row of Saved Messages is dimmed for a forward with a file, with "Text only on this
computer". Whichever of the two lands second lifts that row (`NotesForm::forwardRefusal`) and turns MSG-24.

Android: the rule is `AirForwardTargets`, the picker's state `AirForwardPicker.Choice`, Send
`AirForwardSend`, each against the same cases. A file of a forward is read once (a file kept encrypted is copied out
once, under its name) and handed to each chat's own path: a person's transfer, the group's queue in order with its
texts, a copy kept in Saved Messages. An album goes whole or not at all: its menu offers Forward once every item of it
is here. A file over the limit of a chat is left out for that chat, and the toast names the chat with the words of the
limit. A share to one chat without a comment keeps the way it went before (the text into the field, the preview of
photos); with a comment, or to several, it goes at once as a forward does, the files copied into the app once while the
share may still read them.

iOS: the rule is `ForwardTargets`, the picker `ForwardPicker` (its state `ForwardPicker.Choice`), Send
`MessageForwarder.send`, each against the same cases; the three action sheets of names (a message, the Select bar, an
album) and the sheet of a share give way to it. The Select bar of a group offers Forward (G3); Select stays while the
picker is open, and files not here yet keep it, with their words. A part a group refuses after Send is named in a toast
that stays, with that refusal's words, and the sound plays once, only when something went (G4). A file is still copied
once per chat, since the core moves the copy it sends.

## 10. Decisions (04.12.2026)

Decided by the lead on 04.12.2026; the owner may change any of them later. Each is kept in one place of each client, so
that a change is one constant or one branch and its strings: the cap (`FORWARD_MAX_CHATS`, 20, and the four strings
that write it), what a tap does (the picker's tap handler), what follows Send (one branch after the result).

| | Question | Decided | Other way |
|---|---|---|---|
| F1 | What a tap on a chat does | marks it; one Send sends (the second and the third way of §1) | the first way of §1 on the phones: a tap sends to that one chat at once, a long press starts choosing several; two gestures, and the long press is hidden |
| F2 | How many chats at once | up to 20 | 5, as the second way of §1 (against chains of forwards), or no cap |
| F3 | After Send | one chat: it opens; several: the person stays where they were, with "Forwarded to chats: N" | stay in every case, as the phones do today |
| F4 | A comment with the forward | yes, it goes first | no field |
| F5 | Forward without the author's name (an option of the first way of §1) | not in this task: it changes the header contract of `tools/forwards` | an option in the bar, with a case set of its own |
