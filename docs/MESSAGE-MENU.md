# The menu of a message, the line under it, the attach menu and the menu of a chat's row

Version 5, 26.12.2026: the line of reactions at the bottom of the menu of a group's message (the owner, 26.12.2026,
after another messenger; PARITY MSG-46): as many reactions as the list Who reacted has rows, their emoji and faces,
and a tap opens that list (3.6), with its cases.
Version 4, 23.12.2026: the Contacts list of the phones (inbox #242): a long press on a person opens the menu of their
row in the chat list, without Select (5.4).
Version 3, 17.12.2026: Save to phone, item 10 of the menu of a message on the phones, for a photo or a video that is
here (main, W1 of the redesign v2: the photo's bubble no longer carries its own Save pill), with its cases. Version 2,
16.12.2026: Save to Saved Messages, item 9 of the menu of a message (the owner, 16.12.2026), with its cases. Version 1, 10.12.2026, written against master `ed6dea667` from what the three clients do (the parity audit of
10.12.2026, section 5.2, every claim checked again at the file and line given here), with one choice wherever they
differ (section 8 lists the choices the owner's words do not settle). It takes the place of the lists of items in
design/DESIGN.md ("Menu of a message", wave 1, and "Desktop wave 1: pinned chats and the message menu"), which keep how
the menu looks and moves. Nothing here is sent to anyone or stored: it says what each menu offers, in which order and
in which words.

| File | What |
|---|---|
| `docs/MESSAGE-MENU.md` | this document |
| `tools/message-menu/build_message_menu_vectors.py` | the reference (Python, standard library) and the cases |
| `tools/message-menu/message_menu_vectors.json` | the vectors the clients' tests read; `python3 -I tools/message-menu/build_message_menu_vectors.py --check` checks them |

The words MUST / SHOULD are used as usual. Where this document and the vectors disagree, the vectors win and the
document gets fixed. Paths:
A = `khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`,
I = `khandaq-ios/Antidote/`, D = `khandaq-desktop/src/`.

## 1. Words

- **Ours:** we wrote it, on this device or another of ours. Every message of Saved Messages is ours.
- **Words:** what Copy takes: the visible words of a text (no reply header, no mention markup, no removed emoji,
  docs/DESIGN-emoji.md), the caption of a photo, a video or a file (shown under it as one message, MSG-20), the caption
  of an album. A text whose words are all taken away has none.
- **Link:** a link of the words as docs/LINKS.md section 16 finds it (Copy Link takes the one pressed, else the first).
- **Here:** all the bytes of a photo, a video, a voice note or a file are on this device: one of ours (unless deleted
  from the disk), one of theirs once it came whole. A file still coming, one offered and not taken, one that stopped,
  one deleted from the disk and a file of Khandaq Community that waits for its tap (MED-11) are not here. An album is
  here when every item of it is (DESIGN-forward-multi.md section 3). A text is always here.
- **In transit:** a message of ours that has not left yet (it waits for the person, or for the group, or is leaving).
- **Editable:** the one rule of docs/MESSAGE-TIME-AND-EDITS.md section 3 says Edit: a text of ours (or the caption
  of a photo, a video, a file or an album of ours, MSG-27), not a location and not a private message of a group; in
  Saved Messages always; while it never left, changed in place; once it reached them, within 48 hours of its sending,
  as the edit packet.
- **May write:** a reply can be written: the chat takes our messages now (a group where we may only read does not),
  or the message is answered somewhere else (a private message of a group is answered in the private chat with its
  author, where we may write privately).
- **Translates:** the device has a translator for text: iOS 17.4 and later (`Translation`), Android with an app for
  `ACTION_TRANSLATE` or, failing that, for `ACTION_PROCESS_TEXT`; never the desktop (MSG-01).

## 2. The menu of a message

A long press on a phone, a right click on a computer, on a text, a photo, a video, a voice note, a file or an album,
in a chat with a person, in a group and in Saved Messages. A call line and a service line (a line nobody wrote) are
not covered here (section 9).

### 2.1 The items, in this order

An item that does not apply is left out; the others keep this order. Never shown greyed out.

| # | Item | Offered when |
|---|---|---|
| 1 | Reply | we may write |
| 2 | Edit | ours and editable (a text, or the caption of a photo, a video, a file or an album) |
| 3 | Pin, or Unpin for a pinned message | always |
| 4 | Copy Text, or Copy caption for an album | it has words |
| 5 | Copy Link | right under 4, when its words have a link |
| 6 | Copy Photo | a photo without words, here |
| 7 | Translate | under 4 and 5, when it has words and the device translates |
| 8 | Forward | a text with words; a photo, a video, a voice note, a file or an album that is here |
| 9 | Save to Saved Messages | where Forward is (a private message of a group too), but not in Saved Messages itself |
| 10 | Save to phone | a photo or a video (not an album) that is here, ours too, in any chat; the phones (version 3) |
| 11 | Download all | an album with an item offered and not taken, or one whose download stopped |
| 12 | Save all | an album with an item here (ours too) |
| 13 | Send again | an album of ours with an item that failed |
| 14 | Cancel sending | an album of ours with an item still going or waiting to go |
| 15 | Delete | always, in transit too |
| 16 | Report | someone else's message in a group |
| 17 | Select | always, but in the private chat with a member of a group (2.5) |

The quick reactions stand over the menu in a chat with a person, in a group and in Saved Messages, where a reaction
stays on this device (MSG-07 says which messages take one). A double tap on a message (a double click on a computer)
puts one reaction without the menu, on the same messages: docs/QUICK-REACTION.md (MSG-45).

### 2.2 What each item MUST do

- **Reply** starts a reply in the field, or opens the private chat for a private message of a group. Where we may not
  write, Reply is not in the menu (it is not offered to be refused on the tap).
- **Edit** puts the words in the field (DESIGN.md, "Edits"). It is in the menu only when the message is editable:
  never offered to be refused on the tap. A note of Saved Messages is editable at any age.
- **Pin / Unpin** as design/DESIGN.md "Pinned messages" says (on this device only, several in a chat).
- **Copy Text** copies the words (the part chosen in the transcript, where a client lets a part be chosen); **Copy
  caption** the caption of an album. A photo, a video or a file with a caption offers Copy Text wherever its menu is
  opened, on the picture or on its words: it is one message.
- **Copy Link** copies the link pressed when it is one of the words, else the first (docs/LINKS.md section 16).
- **Copy Photo** copies the picture. A photo with words offers Copy Text, not Copy Photo; a photo not here offers
  neither.
- **Translate** hands the words to the device's translator (on Android, when it has none, to an app that takes text,
  chosen by the person).
- **Forward** opens the picker of DESIGN-forward-multi.md. For something not here Forward is not in the menu; the
  words "Files that are not on this device yet can't be forwarded" stay for the Forward of the Select bar
  (DESIGN-forward-multi.md section 3).
- **Save to Saved Messages** keeps the message in Saved Messages at once, without the picker: what Forward to that one
  chat would keep there, under the same header (design/DESIGN.md, "A forwarded message"; DESIGN-forward-multi.md
  section 5), a file as a copy of its bytes made off the main thread, an album whole with its caption, a photo or a
  video with the caption the chat draws under it. The person stays in the chat, and a toast says "Saved to Saved
  Messages"; no sound plays and nothing goes over the wire. A message deleted or a file gone from the disk meanwhile
  is not kept, and the toast says so in the words of Forward ("A deleted message was not forwarded", "Files that are
  not on this device yet can't be forwarded"). In Saved Messages it is not offered: the message is there already.
- **Save to phone** (version 3) puts the picture into the phone's gallery as Save all puts each item of an album
  there, asked first as the Save of a file is ("Save a copy to the phone?"), and says how it went as Save all does. The
  bubble of a photo or a video carries no Save of its own any more (the kit draws the picture and its time only); a
  file that is no picture keeps its Save and Share under it. A picture not here has no Save to phone. A picture is a
  file the log draws as one (28.12.2026), by the type each phone's log draws it by: on iOS the type the file kept or
  its name's (an AVIF where the device decodes it, a picture named without a known extension by its bytes), on
  Android `PictureHead.drawnType`; not by the lists of names a push reads for a photo (PUSH_PREVIEWS.md "Kinds from
  a file"), so a .tiff or a .bmp is a picture here and a file in a push.
- **Download all**, **Save all**, **Send again** act on the items of the album that they name
  (DESIGN-media-albums.md 1.4). Until the decision X-5 is in every client, a client that holds files of Khandaq
  Community until their tap offers **Show all** in the place of Download all for those.
- **Cancel sending** stops every item of ours that still goes or waits to go, as the Cancel of one of them does.
  That Cancel of one file, its cross on the entry, asks nothing on any client (iOS `ChatGenericFileCell.perform`, the
  desktop `FileTransferWidget::act`). Since 12.12.2026 Android does not ask either: a touch listener left from TRIfA
  took the cross before the design's click and asked "cancel Filetransfer?" with yes and no, in the six holders of a
  file of a person still on its way (`AirDialogsOnlyTest`).
- **Delete** asks once, as today (Delete for Everyone where every message is ours and has its id, else for me). A
  private message of a group is never deleted for everyone, though ours has an id of its own (docs/AUTO-DELETE.md
  section 6): its retraction would go to the whole group, so it goes from this device. It is offered in transit too: a text that waits goes from the log and from the tray and is not sent, and the delete
  packet goes when it had left once, as the tray's Cancel does (DESIGN.md, "In transit"); a file of ours on its way is
  cancelled and goes; a file of theirs not here is declined, or stopped, and goes. A private message of a group goes
  from this device alone, ours too, whatever id it has (docs/AUTO-DELETE.md section 6, rule 2): never for everyone.
  Every client asks, whosever the messages are: where none of them is ours they go from this device after "Delete this
  message?" (or of N messages) with Delete. Android asked nothing for those until 17.12.2026 (W2, the kit's question
  card); a group asks since 14.12.2026 (before, ours went for everyone with no question).
  A photo or a video goes with the caption the chat draws under it (its own text by the same author, 0 to 5 s after
  it: design/DESIGN.md "A caption"), as an album goes with its own (2.3): from its menu and from Select, for me and
  for everyone, in a chat with a person, a group and Saved Messages (inbox #146, 14.12.2026; before, the caption stayed
  as a message of its own on every client). The question counts the two as one message and offers Delete for Everyone
  only where both may go so; where a client deletes the picture from this device alone, the caption goes from it too.
  Words that stand as a message of their own (a file that draws no picture, words more than 5 s later) go only when
  they are chosen.
- **Report** as MSG-10.
- **Select** starts the choice of several messages with this one. The caption a chat draws under a photo or a video
  is never chosen apart from its picture (DESIGN-forward-multi.md section 5, G8): it takes no mark of its own, and a
  click on it chooses the picture (MSG-09, 14.12.2026; the desktop gave it a mark of its own).

### 2.3 Albums

An album has one menu whatever item of it is pressed (DESIGN-media-albums.md 1.4): its items keep the order of 2.1,
the album's own items (11 to 14) after Forward and Save to Saved Messages and before Delete; Save to phone (10) is
never an album's. Reply and the reactions
go on item 0, Edit on its caption, Forward, Save to Saved Messages and Delete on the whole album. The album's own
items do not depend on Reply.

### 2.4 Saved Messages

As a chat with a person, with every message ours: Reply, Edit at any age, Pin, the copies, Forward, Delete, Select,
and the reactions. No Save to Saved Messages (the message is kept there), no Report, no line under the menu
(section 3).

### 2.5 The private chat with a member of a group

Where a client shows the private messages with one member on a screen of their own (iOS), a message there has the
menu of a private message of the group, as in the group's log: Reply where we may write privately to a member who is
in the group (the answer is written in that chat's field), Pin or Unpin (the pins of the group), the copies,
Translate, Forward, Save to Saved Messages, Delete (from this device), Report on the member's; never Edit; no
reactions on iOS (section 9).
**No Select** there for now (main, 14.12.2026): that chat has no choosing of several. It comes if it is needed.

## 3. The line under the menu

### 3.1 When

Only under the menu of a message of ours in a chat with a person, not failed. None for a message of theirs, in a
group, in Saved Messages, and for one that failed (its row has Retry). Texts and files alike.

### 3.2 What it says

The line starts with the mark the message wears in the log (DESIGN.md, Bubbles, "Marks"), in the same colour, and its
words say the same thing:

| The mark in the log | The line |
|---|---|
| amber clock, waits for the person (transit) | clock, "sending" |
| faint clock, leaving now (sending) | clock, "sending" |
| one check, left this device, no receipt yet (sent) | one check, "sent" |
| two checks, the person's device confirmed it (delivered) | two checks, "delivered at 15:32", "delivered yesterday at 15:32", "delivered 12 Nov at 15:32"; "delivered" when its time was not kept |
| two checks in `mark-seen` (seen) | two checks in `mark-seen`, "today at 15:32", "yesterday at 15:32", "12 Nov at 15:32"; "read" when its time was not kept |

Never "seen" in the words: a message is read.

### 3.3 Which time

- **Read:** when the first seen that covered the message reached us (kept next to the seen watermark, as today).
- **Delivered:** when its receipt reached us; for a file, when its transfer ended (the person has it whole).
- A time this device did not keep (a message from before the client kept it) gives the word alone, never a guess.

### 3.4 How the day and the time are written

- **The day** by the device's clock and time zone: the same calendar day is "today", the day before "yesterday" (also
  across 1 January), another day of the same year its day and month, another year its day, month and year. The day
  and the month are written as the app's language writes a short date in words, by the locale's own pattern for
  a day and a short month (the skeleton `dMMM`, with the year `yMMMd`): "12 Nov", "Nov 12", "12 нояб.",
  "11月12日". Never all in figures ("12.11.25").
- **The time** as the same client writes the time of a message in its bubble, so the line and the bubble over it
  agree: the system's 12 or 24 hours, never the seconds (docs/MESSAGE-TIME-AND-EDITS.md section 2).
- **Digits** of the app's language (CNT-10).

### 3.5 Words

| Key in the vectors | English | Android | iOS | Desktop (`AirStrings::Text`) |
|---|---|---|---|---|
| `sending` | sending | `air_delivery_sending` | `chat_menu_sending` | `FooterSending` |
| `sent` | sent | `air_delivery_sent` (to use) | `chat_menu_sent` | new: `FooterSent` |
| `deliveredToday` | delivered at %1 | `air_msg_delivered_today` | `chat_menu_delivered_at` | `FooterDeliveredToday` |
| `deliveredYesterday` | delivered yesterday at %1 | `air_msg_delivered_yesterday` | `chat_menu_delivered_on` with "yesterday at %1" | `FooterDeliveredYesterday` |
| `deliveredOn` | delivered %1 at %2 | `air_msg_delivered_on` | `chat_menu_delivered_on` with "%1 at %2" | `FooterDeliveredOn` |
| `delivered` | delivered | `air_delivery_delivered` | `chat_menu_delivered` | `FooterDelivered` |
| `readToday` | today at %1 | `air_msg_read_today` | `chat_menu_today_at` | `FooterReadToday` |
| `readYesterday` | yesterday at %1 | `air_msg_read_yesterday` | `chat_menu_yesterday_at` | `FooterReadYesterday` |
| `readOn` | %1 at %2 | `air_msg_read_on` | `chat_menu_day_at` | `FooterReadOn` |
| `read` | read | new: in the place of `air_delivery_seen` | `chat_menu_read` | `FooterRead` |

Every text above is in the translation memory already (tools/app-languages/tm), so the new keys take its
translations in every language offered.

### 3.6 The line of reactions of a group's message (version 5)

The owner (26.12.2026), after another messenger: the menu of a message says who reacted to it, where people look for
it, and leads to the list of them (design/DESIGN.md, "Who reacted").

- **When.** In the menu of a message of a group, ours or a member's, of any kind, that shows at least one reaction.
  It reads the reactions the chips of the message show: an album's of all its rows and its caption, as its chips
  merge them; a member hidden here (PARITY GRP-09) and an emoji the rules hide count as on the chips, not at all.
  None in a chat with a person (its chips say whose a reaction is by their ground, and the line under the menu stands
  there), none in Saved Messages, and none for a private message of a group, which takes no reactions.
- **Where.** In the card, after the items, a hairline over it, where a chat with a person has the line under the
  menu. The line of the time left (docs/AUTO-DELETE.md section 9 rule 4) goes under it, with its own hairline.
- **What it shows.** A row of the kit as an item (`.row`, 54 high at least): where an item has its icon, up to three
  emoji, each once, in the order of the chips; then the count in the words of the language ("3 reactions", a plural:
  Android `air_reactions_count`, iOS and the desktop the same text); at the end the faces of up to three members,
  each once, those of the first rows of Who reacted (you first), drawn as on a chip at the size of an icon. No "of how
  many": another messenger's "1/2" counts those who saw the message, and a group here keeps no reads.
- **What is counted.** The rows of Who reacted, one a reaction: the count and the list always agree. On one message a
  member holds one reaction, so it is the number of members who reacted. An album counts each member once per emoji
  among all its rows and its caption, as its chips do: a member who reacted to two of its items with two emoji is two
  rows and counts two; with the same emoji, one.
- **A tap** closes the menu as an item does, its message let go, and opens Who reacted, the sheet a long press on a
  chip opens, with the reactions the line counted.
- **Screen readers.** One button, read after the last item and before the line of the time left, as it is seen. Its
  name is what it shows: the emoji, the count and the names of the faces ("You" for ours), "👍 ❤️ 3 reactions, You,
  then the two names". The system's hint of a button, no words of its own: "Who reacted" as the label of an action
  reads badly after "double-tap to".
- **When each was given** is the business of the list (design/DESIGN.md, "Who reacted"); the line shows no time.

## 4. The attach menu

### 4.1 The items, in this order

| # | Item | Where | What it does |
|---|---|---|---|
| 1 | Gallery | the phones | the photos and videos of the device, several at once (an album, up to 20) |
| 2 | Camera | where the device has a camera the app can use; on the desktop always, saying so when there is none (4.3) | takes a photo or records a video |
| 3 | Video | Android only, right after Camera | records a video: Android's system camera is asked for one kind at a time (`ACTION_IMAGE_CAPTURE`, `ACTION_VIDEO_CAPTURE`), so its Camera takes a photo and Video a video |
| 4 | File | everywhere | any file, an audio file too, several at once |
| 5 | Location | where the client sends a location (the phones; the desktop after MED-08) | the place where the device is, once |
| 6 | Screenshot | the computer (MED-10) | a picture of the screen |

- In a group, a line over the items says the group's limit before a file is chosen ("A group takes files up to",
  DESIGN.md:980), disabled, as all three clients do.
- No "Audio" item: File takes an audio file as it takes any file (iOS's Audio was the document picker limited to
  audio, I ChatInputViewManager.swift:629-633).
- The same items in a chat with a person, in a group and in Saved Messages. The form is the platform's: the menu
  over the paperclip on iOS (`AttachmentMenuController`, in a group too, not the system's action sheet), the sheet
  with the recent photos on Android, the menu of the paperclip on the desktop.

### 4.2 Words

Gallery, Camera, Video, File, Location, Screenshot (nouns, as the phones say them). All but Screenshot are in the
translation memory; Screenshot is the one new word, in every language offered. The desktop's "Send files" and "Send a
screenshot" become File and Screenshot, iOS's "Photo Library" and "Share location" of a group Gallery and Location.

### 4.3 The camera of a computer (MED-07, the desktop)

Camera stands first on the desktop, before File and Screenshot (the `attach` case `a09` without Location), in a
chat with a person, in a group and in Saved Messages. A computer's cameras come and go (a camera plugged in, another
app holding one), so the item stays: chosen with no camera, it says "No camera is available on this device." Its
window shows the camera of calls (the one of Settings, Switch camera turning to the next one, as a circle's does).

- **What the person sees**: the camera's picture, mirrored as a person sees themself; Photo and Video to choose
  between; one shutter that says what it does (Photo, Video, and Stop while a video records), the time of a video
  and its most ("0:05 / 10:00"); Cancel, which closes the camera and keeps nothing.
- **The system's question**: the camera is asked for as the window opens where the system has not asked yet; a
  refusal says "Camera access is disabled. Allow camera access in Settings to use this feature." with Open
  Settings. The microphone is asked for as a video starts, and its refusal says the same of the microphone.
- **A photo**: the camera's latest picture as it gives it, not mirrored, written as a JPEG of quality 90 with
  nothing but its pixels (no Exif, no XMP, no comment), named `photo_` and eight random hexadecimal digits
  (MEDIA-METADATA.md section 7).
- **A video**: the camera's pictures fitted into 1280 by 720 (720 by 1280 for a camera taller than wide) in their own
  proportions, never larger than the camera's, each side even; H.264 Main at level 3.1, 30 pictures a second, no B
  pictures, 2000 kbit/s held under 2400, coded by the x264 of calls and circles; the microphone's sound as AAC-LC of
  one channel at 64 kbit/s; an MP4 of the app's own writer with no metadata box and its times 0, named `video_` and
  eight random hexadecimal digits. The microphone is the clock, as a circle's: a picture for each 30th of a second of
  sound, the latest one. A video stops at **10 minutes**, the length the phones' cameras record (iOS's
  `UIImagePickerController` stops at 600 s; Android's system camera has none of its own), and ten minutes at its peak
  stay under the 200 MiB every receiver takes (LARGE-FILES.md).
- **Then**: the photo or the video waits over the field as a pasted picture or a screenshot does, the words of the
  field its caption; Send sends both, its cross puts it away (and removes the file, which nothing else has). To a
  person the words go once the file's entry stands in the chat, after its offer (into Saved Messages after its
  copy), so they stand under it here and there; a file that fails before its offer leaves them a message of their
  own, and they wait for its entry no more than 15 s.

## 5. The menu of a chat's row

A long press on a phone, a right click on a computer, on a row of the chat list; on a phone also on a person of the
Contacts list (5.4).

### 5.1 The items, in this order

| # | Item | Person | Group | Khandaq Community | Saved Messages |
|---|---|---|---|---|---|
| 1 | Pin, or Unpin when pinned | yes | yes | no (pinned by the product) | yes |
| 2 | Mute notifications (submenu, docs/SOUNDS.md rule 11) | yes | while a member | while a member | no |
| 3 | Add to favorites, or Remove from favorites | yes | yes | yes | no |
| 4 | Wallpaper | yes | while a member | while a member | no |
| 5 | Info (opens the chat with its dossier) | yes | yes | yes | no |
| 6 | Select (starts choosing several chats, CNT-07) | yes | yes | yes | yes |
| 7 | Invite to group (submenu: To new group, then each group; one the contact is in already is shown and cannot be chosen) | yes | no | no | no |
| 8 | Copy Group ID (the group's key, to the clipboard) | no | while a member, when it shares its key (not by invitation only) | as a group | no |
| 9 | Rename | yes (the name this device gives them) | while a member whose role may change the name | no | no |
| 10 | the desktop's own items (5.3) | | | | |
| 11 | Leave the group | no | while a member | while a member | no |
| 12 | Delete | yes: the conversation goes from this device, the contact stays | yes: the chat and its history go from this device, left first while a member | yes, as a group | yes: every note goes |
| 13 | Remove contact | yes: the contact and the conversation go | no | no | no |

- A contact with no conversation yet (a row iOS lists, DESIGN.md "One list") has Invite to group, Rename and Remove
  contact.
- Invite to group and Copy Group ID are the desktop's items (D widget/friendwidget.cpp:138-166,
  widget/groupwidget.cpp:119, widget/widget.cpp:7866-7876), which the phones take as they are (main, 10.12.2026): the
  invitation goes as the dossier's Invite does, offline too, and To new group starts a new group with the contact in it,
  as the desktop's does (`newGroupRequested`).
- Leave the group, Delete and Remove contact stand last, after a separator, in the danger colour where the platform
  colours a menu item; each asks once, with the question the same action asks in the dossier or the swipe of the row
  today. What leaving keeps of a group is docs/GROUP-SETTINGS.md section 8's (Leave a group), not this document's.
- Select (CNT-07, main 10.12.2026): the chats chosen are the rows the list shows; a row that leaves the list (deleted,
  left, out of the filter or the search, a contact with no conversation now) leaves the choice, and taking away the
  last chat chosen, or the last row chosen leaving the list, ends the choice, on every client. On the phones the
  header of the list takes nothing while chats are chosen and the sideways swipe between the filters waits, as
  in iOS's editing mode (Android since 26.12.2026, G-36).

### 5.2 Words

Pin, Unpin, Mute notifications, Add to favorites, Remove from favorites, Wallpaper, Info, Select, Invite to group, To
new group, Invite to group '%1' (a group of the submenu), Copy Group ID, Rename, Leave the group, Delete, Remove
contact. All are in the translation memory. Android's "Delete" of a contact (which removed the
contact) becomes Remove contact and its "Leave" Leave the group; the desktop's "Show details" becomes Info.

### 5.3 The desktop's own items

A computer keeps, between Rename and Leave the group, what only it has: Auto accept files from this friend (a person,
PARITY-settings.md CNT-13), an exception written down here until the owner decides (section 8), and Open chat in new
window and Remove chat from this window (windows, which a phone has not).

### 5.4 The Contacts list

The Contacts tab of the phones (design/DESIGN.md, Contacts) lists the persons of the chat list, with a conversation or
without one. A long press on a person there opens the menu of their row in the chat list: the items of 5.1 for a
Person, or for a contact with no conversation yet, in their order and words, with the same questions and the same
separator, and each does what it does from the chat list (inbox #242, main 23.12.2026). Select is left out: it starts
choosing chats of the chat list, and the Contacts list chooses none. So a person with a conversation has Pin (or
Unpin), Mute notifications, Add to favorites (or Remove from favorites), Wallpaper, Info, Invite to group, Rename,
then Delete and Remove contact; a contact with no conversation yet has Invite to group, Rename, then Remove contact.
After Delete the person stays on the Contacts list, as a contact with no conversation; after Remove contact they leave
both lists. The cases are the `row` cases of a person and of a contact without `select`, none of their own. The
desktop has no Contacts list: every contact is a row of its one list, whose right click is the menu of 5.1 already.

## 6. Cases

`tools/message-menu/message_menu_vectors.json`, made by `tools/message-menu/build_message_menu_vectors.py` (36 menu,
23 footer, 9 attach, 11 row and 10 reactions cases):

- `menu`: what a client knows of a message (`chat`: person, group or saved; `kind`: text, photo, file for a video, a
  voice note or any other file, album; `ours`, `words`, `link`, `here`, `editable`, `canWrite`, `pinned`,
  `translates`, `inTransit`, and for an album `waiting`, `savable`, `failed`, `going`) and the items of its menu with
  `reactions`. A fact left out is false, `canWrite` true; `inTransit` changes nothing and is there to say so.
- `footer`: the mark of a message in the log (`transit`, `sending`, `sent`, `delivered`, `seen`, `failed` or
  `none`), the chat, ours, the kind, `readAtMs` and `deliveredAtMs` (0 for not kept), `nowMs` and `zone` (minutes east
  of UTC; a test sets a fixed zone, `GMT+03:00` for 180) and the line: `state`, the `mark` it starts with, the key of
  its `words` (section 3.5), the `day` and the `local` date and time ("2026-12-10 14:05") the words write.
- `attach`: `device` (phone or computer), `chat`, `camera`, `cameraOneKind` (Android), `location`; the items and
  `groupLimit`.
- `row`: `kind` (person, contact, group, community, saved), `pinned`, `favorite`, `joined`, `renames`, `sharesKey`;
  the items, the desktop's own items of 5.3 left out.
- `reactions` (version 5): `chat`, `kind`, `privateMessage`, `nowSec` and `rows`: the reactions each row keeps as
  the clients store them, `[{"e": emoji, "p": [members]}]` with the entry of the times last, `{"e": "", "p": [],
  "t": {member: seconds}, "s": {member: seconds}}` ("t" the time of each member's newest packet, "s" when their
  reaction was given, as this device dates it; ours under `-OWN-`); one row for a message, the items and then the
  caption for an album. Then the rows of Who reacted, `[member, emoji, when given]` in seconds (0 for none kept),
  and the `line` (`count`, `emoji`, `faces`), or null for none. `reactionsPending` names the clients whose menu has
  no line yet; their test leaves these cases alone, and the commit that brings the line takes the name out.

`pending` names, by client, items of `menuItems` that client does not offer yet by a decision section 7 writes down;
its test takes them out of what each case expects, and nothing else. A client takes its name out of `pending` in the
commit that brings the item.

A client's test reads every case of a kind it implements and asks its own model (Android `AirMessageMenu`, iOS
`ChatMessageMenu`, the desktop `Air::messageActions`, and the models of the footer, the attach menu and the row menu)
with the facts mapped to its own.

## 7. What changes in each client

| Client | Menu of a message | Line under it | Attach menu | Row menu |
|---|---|---|---|---|
| Android | Edit only when editable: `HelperMessageEdit.isOwnSingleTextSelection` offers it on every text of ours and refuses on the tap (A HelperMessageEdit.java:500-513); Copy Photo (MSG-06, A AirMessageMenu.java:110-122 has none); Cancel sending in the menu of an album of ours still going (A AirMessageMenu.java:127-138 has none) | "sent" with its one check for `SENT` (A AirMessageMenu.java:214-217 says "sending"); "read" for a read without a time (A AirMessagePopup.java:828 says "seen"); a file's delivered time (A AirMessagePopup.java:212-214 gives one only to a text); the day by the locale's pattern, not "d MMM" and "dd.MM.yy" (A AirMessageMenu.java:304-315) | Gallery first: Gallery, Camera, Video, File, Location (A res/layout/bottomsheet_attach.xml:125-312 has Camera, Video, Gallery, File, Location) | Wallpaper after Add to favorites; Add to favorites before Info; Select (CNT-07); Invite to group (a person) and Copy Group ID (a group that shares its key); Delete of a person's conversation and Remove contact for what "Delete" did; Leave the group for "Leave"; Saved Messages: Select and Delete (A FriendListHolder.java:678-899, GroupListHolder.java:344-414, AirFragment.java:1826-1845, res/menu/) |
| iOS | Forward only when here: `canForward` is true by default and the picker refuses with a toast (I ChatMessageMenu.swift:133, ForwardPicker.swift:944-947); no Reply where we may only read (I ChatGroupController+MessageTools.swift:131-136 offers it, `startReply` then does nothing); Translate of an album's caption (I ChatMessageMenu.swift:164-171 has none); album items in the order Download all (Show all), Save all, Send again, then Cancel sending (I ChatMessageMenu.swift:192-205 has Save all, Show all, Download all, Send again) | as this document (I ChatMessageMenu.swift:599-629); the day by `dMMM` / `dMMMy` as it does | a group gets the private chat's menu with the group's limit line (I ChatGroupInputViewManager.swift:169-208 is the system sheet: Camera, Photo Library, File, Share location); no Audio; Camera after Gallery as now (I ChatInputViewManager.swift:127-164) | Wallpaper after Add to favorites, not before Mute (I AirListDataSource.swift:1431); Info for a person; Invite to group (a person) and Copy Group ID (a group that shares its key); Leave the group as an item of its own; Delete of a group asks one question (I ChatListContent.swift:186-203 asks Clear chat history or Leave group) |
| Desktop | Saved Messages: Reply and the reactions (D widget/form/genericchatform.cpp:259 `takesReplies` false for Notes, :1222-1226 `canReactTo` false, not overridden by `NotesForm`); Delete in transit and of a file not here (D model/air/airmessagemenu.cpp:61-63 asks `ready`); a photo with a caption gives Copy Text (and Copy Link, Edit), not Copy Photo, wherever it is clicked (D widget/form/genericchatformmenu.cpp:387-397 sets words only for a text); an album: its items after Forward, in the order of 2.1, and not only with Reply (D widget/form/genericchatformmenu.cpp:994-1083 adds them inside the case of Reply, so Saved Messages and a group where we may only read get none); Forward of an album only when every item is here (it asks the first item) | "sent" for a message that left (D model/air/airmessagemenu.cpp:99-118 has no Sent: "sending" until the receipt); the mark of the log: two checks for delivered, two in `mark-seen` for read (D widget/air/airstrings.cpp:2280-2293 draws one check for delivered) | File and Screenshot as words (D widget/form/genericchatform.cpp:363-379) | Info in the place of Show details, for a group too; Wallpaper after Add to favorites as now; Invite to group and Copy Group ID right before Rename, the windows items after Rename and Auto accept; Select (CNT-07); Delete for a person and a group (a group's Leave the group asks today whether to delete its history and takes it off the list, D widget/widget.cpp:6010-6028); D widget/groupwidget.cpp:87-152, friendwidget.cpp:108-200, widget.cpp:7816-7880; Saved Messages: Select and Delete |

docs/PARITY.md MSG-29, MSG-30, MED-23 and CNT-12 follow each client's commit.

Version 2, Save to Saved Messages (2.1 item 9, 2.2): Android with this version (`AirMessageMenu.Item.SAVE_TO_SAVED`,
the menu's `AirForwardSend.saveToSaved`, the 33 cases in MessageMenuVectorsTest); iOS since 16.12.2026
(`ChatMessageMenuItem.saveToSaved`, `MessageForwarder.saveToSaved`, the same cases in MessageMenuVectorsTests). The
desktop later, by the owner's rule that the phones come first: until then the vectors name the item in `pending` for
the desktop and test_airmessagemenu leaves it out of what it expects (`Air::messageActions` brings it, and takes
`desktop` out of `pending`). docs/PARITY.md MSG-36 follows each client.

Version 3, Save to phone (2.1 item 10, 2.2): the phones only (main, 17.12.2026): Android with this version
(`AirMessageMenu.Item.SAVE_TO_PHONE`, the fact `pictureHere`, the menu's `MediaAlbumActions.saveOne` after the
question of a file's Save; the 36 cases in MessageMenuVectorsTest); iOS since 17.12.2026
(`ChatMessageMenuItem.saveToPhone`, the fact `isPicture`, `MediaAlbumActions.presentSaveToPhone`: the same question in
Android's words, then the sheet of Save all with the one item; the 36 cases in MessageMenuVectorsTests), and `pending`
no longer names iOS. The desktop has its Save in the bubble of a file and is not asked for this item:
`pending` names it for the desktop too, so its test expects what it expected. The fact `picture` marks a file the chat
draws as a picture (a video); a client that does not read it ignores it.

Version 5, the line of reactions (3.6): Android with this version (`AirReactionWho.menuLine`, `AirReactionWho.menuRow`,
the menu's `whoReacted`; the 10 cases in AirReactionLineTest). iOS with its own step (`AirReactionLine.menuLine`, the
row of the card for `ChatMenuReactionsLine` in `ChatReactionPopup.presentMenu`, `ChatGroupController.menuReactionsLine`;
the 10 cases in MessageMenuVectorsTests). The desktop with MSG-39, after the phones, by the owner's rule:
`reactionsPending` names it.

## 8. Choices made here that the owner's words do not settle

1. **The line says "sent"** for a message with one check (iOS's way), not "sending" (Android's and the desktop's):
   the line starts with the mark of the log and must not say less than the mark beside it. The parity audit had
   proposed the other way round.
2. **Edit is offered only when editable** (iOS and the desktop), not on every text of ours with a refusal on the tap
   (Android since the testers' QA of 02.10, where a missing Edit looked like a missing feature).
3. **Delete is offered in transit and on a file not here** (the phones), not hidden (the desktop).
4. **A photo with a caption copies its words, not the picture** (iOS's rule); Copy Photo is for a photo without words.
5. **No Audio in the attach menu** (File takes audio); **Video stays on Android only**, after Camera, because its
   system camera takes one kind at a time. A camera of Khandaq's own on Android (CameraX, which the video messages
   use) would make one Camera item there too: a later step.
6. **The row menu's order**: Pin, Mute notifications, Add to favorites, Wallpaper (the desktop's order, which keeps
   Pin and Mute first as wave 1 asks), then Info, Select, Rename, then the destructive items; Delete and Remove
   contact both for a person (iOS), Leave the group and Delete both for a group (Android).
7. **The desktop's own row items** (main, 10.12.2026): Invite to group and Copy Group ID go into the row menu of the
   phones too, as the desktop has them (5.1). Auto accept files from this friend (CNT-13) stays on the desktop only, an
   exception written down until the owner decides, and is on the list of questions for the owner; the windows items
   are a computer's (5.3).
8. **The album's own items**: Download all, Save all, Send again (Android's order), then Cancel sending (the desktop's
   item, new on the phones).
9. **Save to Saved Messages** (version 2; the owner, 16.12.2026, asked for the item): right after Forward, where
   Forward is, since it keeps what Forward to Saved Messages would; not in Saved Messages itself; it keeps the message
   at once and the person stays in the chat, with a toast, not with the picker or with the chat opened as a Forward to
   one chat does.
10. **Save to phone** (version 3): right after Save to Saved Messages, by the album's Save all, for a photo and a
    video alone; the menu of an album keeps Save all.
11. **The line of reactions** (version 5; the owner, 26.12.2026, asked for it after another messenger): at the bottom
    of the card, as that messenger has it; the count of the rows of Who reacted, so the line and the list agree, and
    no "of how many"; up to three emoji in the order of the chips, up to three faces of the first rows of the list.

## 9. Found on the way, outside this contract

- **The time of a message** and **when a text of ours becomes editable** were written differently by the three
  clients (the bubbles all in 24 hours, the line under the menu three ways, seconds on the desktop; an edit from
  "it left" on Android, "it has its hash" on iOS, "its receipt came" on the desktop): one rule for each is
  docs/MESSAGE-TIME-AND-EDITS.md (X-9).
- **Leaving a group** keeps its history on Android (A GroupListHolder.java:429-433) and asks about it on the desktop
  (D widget/widget.cpp:6010-6028), while iOS leaves and removes it (I ChatListContent.swift:195-199): one rule is
  docs/GROUP-SETTINGS.md section 8, Leave a group (X-3).
- **A call line** opens the menu of a message on Android, without Pin and the copies (A AirMessagePopup.java:176-200);
  the clients were not compared on calls and service lines here.
- **A private message of a group** shows no reactions on iOS (`showsReactions: !message.groupPrivateMessage`, I
  ChatGroupController+MessageTools.swift:763); not compared on the others.
