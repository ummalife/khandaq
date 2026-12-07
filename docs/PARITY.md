# Feature parity

Khandaq is one messenger on Android, iOS, macOS, Windows and Linux. Whatever one of them can do, the others can do
too, unless the operating system makes it impossible. The behaviour is the same; the way to reach it follows the
platform: a long press on a phone, a right click, the keyboard and shortcuts on a computer.

This is a rule of the project (owner, 1 December 2026). It covers earlier, current and future work.

## Definition of done

A feature, a fix or an improvement is done when all of this holds:

1. It is in every client it applies to, or the pull request names the client that comes next and its issue here.
2. A platform left out has a reason that lies in its operating system, written in the matrix (`n/a`).
3. It was built for every platform it touches, and used there by hand: a build that succeeds is not a test.
4. What could not be tested is named, with the reason, in the pull request and in "Not tested" below.
5. Data made by one client (messages, files, links, settings that travel) is read by the others.
6. The matrix below is changed in the same pull request.

Shared rules live in one place and are ported, not reinvented: a contract in `docs/` or `design/`, a reference with
vectors in `tools/`, and a check in `scripts/`. [NAMES.md](NAMES.md), [LINKS.md](LINKS.md), [MEMBERS.md](MEMBERS.md)
and [SOUNDS.md](SOUNDS.md) work this way. A new feature that more than one client has starts with such a contract.

## Matrix

`yes`: in the code of `master`. `part`: some of it, see the last column. `no`: missing. `n/a`: the system cannot, or
has no such thing. `?`: not looked at yet. macOS, Windows and Linux are one Qt client, so they differ only where the
system does. "Used by hand" is in "Practical testing", not here.

`python3 scripts/check-parity.py` checks the table: known marks, unique ids, and a next step for each `part`, `no`
and `?`.

| Id | Feature | Android | iOS | macOS | Windows | Linux | Next step or reason |
|---|---|---|---|---|---|---|---|
| MSG-01 | Translate a message | yes | yes | no | no | no | Wave 1. The phones hand the text to the translator of the system. The desktop gets one of its own that works on the computer: the text of a message does not leave it, and only the language model is downloaded, by the person's own choice. |
| MSG-02 | Reply, quote, go to the quoted message | yes | yes | yes | yes | yes | Inbox #141: a tap on a quote whose message is not on this device (it never reached it) says "This message is not on this device", in the same words on every client; it said "The quoted message is not in this chat". Inbox #118 (4 December): a group on iOS whose newest message was ours scrolled down to it when its list was first heard, and left the quoted message or the search hit it had been opened at; only a message sent once it is open moves it now. A person's chat on iOS, Android and the desktop move only for a message sent or come. |
| MSG-03 | Edit a sent message | yes | yes | yes | yes | yes | |
| MSG-04 | Delete for me, delete for everyone | yes | yes | yes | yes | yes | |
| MSG-05 | Forward, Saved Messages | yes | yes | yes | yes | yes | Corrected by inbox #122 ([DESIGN-forward-multi.md](DESIGN-forward-multi.md) section 0). Android forwards a file, a photo, a voice note and an album to a person and a group too, each message chosen as a message of its own (G1, G2, #122). iOS offers Forward in the Select bar of a group (G3), and a forward that fails says so, with one sound only when something went (G4, #122). The desktop sends an album as one album (G5, #122); its Saved Messages keep files, voice notes and albums as copies too (G6, task 14 part 2): chosen with the paperclip, pasted, dropped, recorded or forwarded, copied one at a time off the window's thread into a folder of the profile (`<profile>.saved`, which goes and is renamed with it), each a note once whole, with "Saving to Saved Messages" after 1 s and "Could not save %1 of %2 files to Saved Messages", as Android says them. iOS (task 14 part 2) keeps what goes into Saved Messages in its order on a queue of its own (SavedMessagesQueue): a voice note, a file or audio picked, a video, a picture and the files and albums of a forward are copied off the main thread one at a time, whole or not at all, each row written on the main thread after its copy, the caption and the words of a forward in their turn; with the same two texts; its share extension reads a file by its URL as a stream. |
| MSG-06 | Copy text, photo, link | part | yes | yes | yes | yes | Android: Copy Link is there, Copy Photo (iOS) is not. The desktop copies the link under the pointer, the one a press opens, or the first of a message pressed elsewhere; its bubble draws no Markdown, so a link in a label is its own. |
| MSG-07 | Reactions | yes | yes | yes | yes | yes | |
| MSG-08 | Pin messages, several in a chat, on this device (DESIGN.md: Pinned messages) | yes | yes | yes | yes | yes | |
| MSG-09 | Select several messages | yes | yes | yes | yes | yes | iOS since inbox #111: a caption folded into its photo, and an item an album draws, takes no mark of its own (half a circle stood under the photo); in a group the bar of the messages picked stands in the place of the field, as with a person, not over the newest rows. Android picks in an action mode of the top bar and shades a row picked, with no mark per row; the desktop picks with the pointer. |
| MSG-10 | Report a message of a group | yes | yes | yes | yes | yes | |
| MSG-11 | Read and delivered, with the time | yes | yes | yes | yes | yes | |
| MSG-12 | Drafts, the tray of messages in transit | yes | yes | yes | yes | yes | |
| MSG-13 | Search in a conversation and in everything | yes | yes | yes | yes | yes | Android since inbox #114: a search in a chat with a person or in a group that finds nothing says Nothing found over the empty log, as the desktop and iOS say it. iOS since inbox #114: a query that nothing in the conversation matches says Nothing found at once, looking through the history the log has not loaded, and the empty log loads no more of it; an empty field says nothing. |
| MSG-14 | Files, audio and voice notes of one conversation | yes | yes | yes | yes | yes | |
| MSG-15 | Bubbles, mine and theirs on their own side | yes | yes | yes | yes | yes | 0.2.99 (#102); the contract is in the design (#494). Since inbox #138 (owner, 04.12.2026) the column is the whole log at any width, ours at its end edge and theirs at its start edge as in Telegram: Android (`AirBubbleWidth.column`), iOS (`AirBubbleMetrics.column`) and the desktop (`AirBubble::columnOf`). |
| MSG-16 | The unread line over what came while an open conversation was out of sight | yes | yes | yes | yes | part | Wave 1 (#104). iOS counts an app the system stopped in the background as cut off, as a phone that slept. Linux: under Wayland a program is not told that its window was minimised. Only macOS tells of a window on another desktop or covered whole. |
| MSG-17 | A web address in the words ends where the sentence goes on | part | part | part | part | part | One rule and its vectors, [LINKS.md](LINKS.md) section 16. Android keeps to it in texts. Not done: a caption on Android, which the system links (`Linkify`, `android:autoLink="web"`). At the end of a caption the address takes a `.`, `,`, `!` or `)` with it; in the middle of one it loses a bracket it opened (`Halal_(food`) and a `=` at its end. The view of a caption is the system's, so keeping it to the rule is a change of its own. Copy Link copies the address of a caption by the rule, so there it can differ from what a tap opens. Next: iOS and the desktop, what they find today is in the vectors. |
| MSG-18 | Whom a reply names: its head carries the key and the name the author gave, never a word for nobody or for us, and the line over the quote names them as this device does | yes | yes | yes | yes | yes | |
| MSG-19 | Whom a forward names: the name its author gave, never an alias or a word for us; a member nobody confirmed as nobody; the group into Saved Messages only, where a kept forward stands as of whom it names, under the line that names them | yes | part | yes | yes | yes | iOS writes and reads the header by `tools/forwards` (#113), with whom a header names in words shown as it says over a message of an author nobody confirmed, and our word for us shown over an old forward of ours and never written; its rows of Saved Messages stand on the side of whom their line names, by `ForwardHeaders.rowSide` in the one place a conversation decides the side (MSG-15). Next on iOS: the preview of a long press, which shows every header as it came and every row of Saved Messages on our side, by the rule of the conversation. |
| MSG-20 | A photo and the caption under it as one message: the caption is of a confirmed author, a reply quotes it, a tap on the quote lights both | yes | yes | yes | yes | yes | iOS since inbox #109: a reply to a picture quotes its caption, a quote of it names the picture, and a quote of any item of an album leads to the album, by the cases of `tools/replies` (ReplyCaptionTests). |
| MSG-21 | A message shows in its conversation as it comes or goes: one the view missed, or a log read while it came, keeps none away (inbox #67) | yes | yes | yes | yes | yes | The desktop drew an entry only right after the one before it, so one entry it missed kept every later one out of the view, ours too, until the chat was cleared (`ChatWidget::comesAfterTheLines`, `test_chatdisplayorder`). Android kept no row given to the list of a chat with one person while the chat read its log; it keeps it now as a group does since inbox #68 (`MessagelistAdapter.add_list_clear(List, long)`, `MessageLogLoadTest`), and both keep it only where the search or the list of files read would hold it (`read_holds`). iOS shows the rows Realm holds, the newest always in view. |
| MSG-22 | A person's presence in one place: the line under the name in the title ("online", "typing", "offline for 25 minutes"); no day strip and no history of the hours kept; the link only in the dossier; nothing about presence under the field (task 19A) | yes | yes | yes | yes | yes | Task 19A. The desktop keeps no hours, and the hours an earlier version kept go from its store at the next write. Android shows it in `ml_presence_status` under the name (`AirChatPanel`); `AirContactMarks` keeps only the date a key was verified and drops the hours of older versions on its next write. iOS: the line is under the name in the title of a person, of a group and of a member's private messages (`ChatPrivateTitleView`); no band, day strip, note over the log or Last day; `air-local.json` keeps an empty `hours` for a version before (`PresenceInTheTitleTests`). |
| MSG-23 | New reactions to our messages on the chat list: a mark at the end of the row until the message is seen, a tap to it, a button from one to the next in the chat (DESIGN-chatlist-badges.md) | yes | yes | yes | yes | yes | Android and the desktop since task 19 B. Android: the disc on the row before the `@` and the count, the reaction button over the down button of the chat with Mark all as read on a long press, seen from the rows on the screen, kept in a table of its database (version 10251) that its encrypted backup and full export carry. The desktop: the disc on the row, the reaction button over the foot of the chat with Mark all as read, seen by the rule of `tools/chatlist-badges`, kept in its history database (schema 17), a reaction to a message the chat has not loaded included. Per device: a profile restored from its file on another device has no marks. Limit for every client: a group reaction made while this device was offline never reaches it (toxcore does not resend it and the group history sync carries none), so it makes no mark; carrying it through the sync is the addendum of this task. Next: iOS. Android, the desktop and iOS since task 19 B. iOS since task 19 B: the disc on the row of the iPhone list and of the iPad's (the pin moved to the end of the flags and gives way to the marks), the reaction button above the button to the end of the log with Mark all as read on a long press, seen by the same rule, kept in Realm (schema 49, OCTChatBadge) and written by objcTox where it stores the reaction, of a person and of a group; a key blocked takes its marks in every chat, and a reaction or a mention from it makes none (iOS blocks contacts by their key; it cannot hide a member of a group yet, GRP-09). |
| MSG-24 | Forward like Telegram: one picker of chats with a search, several chats at once with one Send and an optional comment, every kind of message to a person, a group and Saved Messages, the result said ([DESIGN-forward-multi.md](DESIGN-forward-multi.md)) | yes | yes | yes | yes | yes | Android and the desktop have it from the cases of `tools/forward-targets` (#122): the picker in the order of the rule with a search, up to 20 chats, the comment, a chat that takes no forward now dimmed with its words, one sound, the chat that opens or the toast that counts and names; on Android a share from another app chooses in the same picker (G7). The desktop's Saved Messages take text only (G6, MSG-05) until task 14 (desktop, part 2) gives them files; whichever of the two lands second lifts the dimmed row of Saved Messages (`NotesForm::forwardRefusal`) and turns these marks. Next: the iOS commit of #122. Every client has it from the cases of `tools/forward-targets` (#122): the picker in the order of the rule with a search, up to 20 chats, the comment, a chat that takes no forward now dimmed with its words, one sound, the chat that opens or the toast that counts and names; on the phones a share from another app chooses in the same picker (G7 on Android). Next: that, on the desktop. The desktop's Saved Messages take files and albums too since task 14 (desktop, part 2, G6, MSG-05): their row is no longer dimmed for a forward with a file (`NotesForm::forwardRefusal`) |
| MSG-25 | A chat opens where it was left when nothing is unread, after a restart too; a button down to the latest messages with the count of those not seen ([DESIGN-resume-position.md](DESIGN-resume-position.md)) | yes | no | yes | yes | yes | Android has it from the cases of `tools/resume-position` (#123): the place kept when a chat or a group is left (another opens, the list comes back, the app goes) next to the pins, a chat opened there when nothing is unread and no mark leads elsewhere, an anchor that went giving its place to the message before it, a chat cleared, deleted or left taking its place along, and the count of the new messages of others below over the down button, said by TalkBack. The down button hides in Select, in a search that filters the log and in the files alone, and a message sent from above the end puts the log at its end (§3, §6). The desktop has it from the cases of `tools/resume-position` (#123): the place kept when a chat is left (another opens, the window goes) in the profile's local store, a chat or Saved Messages opened there when nothing is unread and no badge leads elsewhere, an anchor that went giving its place to the message before it, and the round button of the quote's way back shown whenever the end is not in view, with the count of the new messages below. Next: the iOS commit of #123. |
| MSG-26 | A file where the list of chats, the preview of a long press and a notification read of it: a voice note, a photo and a video by what they are, any other file by its name | yes | yes | yes | yes | yes | iOS since inbox #141: its list and its preview of a long press read every file as "Incoming file:" and its name, a voice note from Android in a group by the group's id; its notifications named them already. |
| MSG-27 | The caption of a photo, a video, a file or an album of ours is edited from the menu of its picture, by the rules of a text (ours, its id, 48 hours on the sender); saved empty it goes for everyone; an edited caption says "edited" by its time | yes | yes | yes | yes | yes | Task 24. The caption is a text of its own after its file (DESIGN-media-albums.md 2.3), so its edit is the edit of a text (186 to a person by its msgV3 id, 0x41 in a group by its message id) and needs no new packet; an album has one caption, the album's. A caption saved empty goes by the delete of a text (187, 0x42), which every client takes: Android and the desktop drop an empty edit (the owner's decision D3). A caption is not added to media sent without one: no text to edit, and a later text is not joined to it. iOS: Edit in the menu of the picture or the album, the caption in the field under "Editing", Save with an empty field allowed, "edited" by the time of the picture and of the album. Android: Edit in the menu of the picture or the album (AirMessagePopup), the reason a caption cannot be edited now said under the field as for a text, the send button saves an empty caption instead of recording a voice note (ChatInputBarHelper.showsSend), "edited" by the time of the photo and of the album (the file rows hold the word of a text row). The desktop: Edit in the menu of a photo, a video or a file of ours (a click on the picture opened the file's menu, which had none) and of an album (it was left out: "An album is not edited"), the caption in the field under "Editing" (startCaptionEdit), Save or Enter with an empty field deletes it for everyone, "edited" by the time of an album too (its caption's marks). Next: the desktop. |
| MED-01 | An album of up to 20 photos and videos, picked, previewed, reordered and sent as one album with one caption; shown as one grid; a failed item is sent again alone | yes | yes | yes | yes | yes | Task 14 (DESIGN-media-albums.md, 03.12.2026). Android: #566 (20 read, laid out and sent, the 21st refused) and #568 (the count chosen, the progress of the album, Send again of the failed items from its menu, Share through the preview); Save to the phone of an item #587, #591, #599. The desktop, on macOS, Windows and Linux: #565 (20, a grid as wide as the chat, the progress of the album, Send again of one item) and #585 (a video in the album's viewer shows its mark and its length; it plays in the system's player, MED-04). iOS: #575 (20 read, laid out and sent, the 21st refused), #590 (the count chosen), #615 and #662 (the progress of the album; every failed cell says so under it), #639 (Share through the preview), #664 (Retry of a video under its id), #674 (Send again of the failed items in the album's menu), Send again in the viewer and the grid by the shapes of its pictures (MED-15) in the last two commits of task 14 on iOS. The plates over the grid (DESIGN-media-albums.md 1.2, 05.12.2026): the line at the bottom start and the time at the bottom end, with nothing of a cell under them; the mark in the middle of a cell goes above them or is hidden, the cell still saying its state and acting on a tap; the play mark one size in a row: iOS, Android (its play mark a view of its own) and the desktop, each with a test of the geometry for 2 to 20 items. Not used by hand on a device: Robolectric and offscreen renders only. |
| MED-02 | Crop, rotate, draw and write on a photo before sending | yes | yes | no | no | no | Wave 2. |
| MED-03 | Photo viewer | yes | yes | yes | yes | yes | |
| MED-04 | Video plays in the app, with a seek bar | yes | yes | no | no | no | Wave 2. The desktop hands the file to the player of the system. |
| MED-05 | Voice notes: record, pause, seek, 1x to 2x | yes | yes | yes | yes | yes | |
| MED-06 | Audio files: seek, 1x to 2x, pitch kept | yes | yes | yes | yes | yes | |
| MED-07 | Take a photo or a video with the camera | yes | yes | no | no | no | Wave 3. |
| MED-08 | Send a location | yes | yes | no | no | no | Wave 2. All clients show a location that came. |
| MED-09 | Read a PDF | yes | yes | n/a | n/a | n/a | A computer opens it in the program its owner chose for PDF. |
| MED-10 | Send a picture of the screen | n/a | n/a | yes | yes | yes | A phone has its own screenshots, sent as photos. |
| MED-11 | A file of Khandaq Community that is here already says Show, an album of them Show all; nothing of it shows before that tap | yes | yes | yes | yes | yes | 0.2.99 (#106). Android holds no such file: it lets the bytes go and a tap fetches them, so Accept is true there. On iOS the cell of such an item in an album shows an eye where one still to come shows an arrow. The desktop (task 14) holds such a file in the profile's cache, never in memory: Show moves it to the group's folder; nothing is held across a restart, where its entry waits for Accept, which asks its sender for it. Its bytes still pass through memory once, as the core hands a group file over whole, until the core hands over the path (task 14, D2). iOS (task 24): a file of another member still coming says how far it came, with its bar and Cancel, and Show once it is whole: its bytes wait in a part file until the last chunk, so the entry took it for one whose bytes were gone and said "The download stopped", with no button, for the whole transfer (a video of 155 MB from a computer to 186 members takes hours at the pace of a group). One that stopped (a minute without a chunk, a start of the app) offers Download again, which asks its sender, as in any other group. |
| MED-12 | Cancel a file of ours that goes into a group, or waits there for a member: nothing more of it goes, a member who asks for it later gets nothing, after a restart too, and nothing is sent to the group to say so | yes | yes | yes | yes | yes | 0.2.99 (#106) on the desktop, with Cancel sending in the menu of an album of ours. On iOS the cancel is the mark of the file's row in the group's history (Canceled), which a file that failed to go has too, so that one is not given after a restart either; the end of a send that comes after the cancel leaves the mark. |
| MED-13 | Send a file again: the same entry, the same id | yes | yes | part | part | part | A group file of ours that did not go, cancelled or failed, goes again in its own entry with its id, so a member who has a part of it completes that one. The desktop has Send again on a file to a person; a group file of ours that did not go has none there yet. |
| MED-14 | A file over the limit is refused at once, on every way a file is chosen, with its name, its size and the limit, and without the sound of a send; the entry of a file stands in the chat from Send on and shows its copy | yes | part | yes | yes | yes | Task 14 (files up to 2 GB), part 1: what stood between a large video and any answer. iOS refuses a picked video or a group file over the limit before the preview or Send and its sound, named, with its size and the limit; names what the library did not give (iCloud) and a full device; its bar of a video made smaller goes on over the presets, a preset expected over the cap is passed over, and a video no preset makes small enough is refused instead of sent. Its part: a video does not stand in the chat while it is made smaller (the banner shows it, with its bar and Cancel), and a person takes a file of any size from iOS, as before, until the limit of 2 GB. The desktop sends a file from where it is, with no copy, so its entry stands at Send as before; its refusal now has the size, the limit is worked out from the cap as on Android, and Send again refuses a file grown over the limit, to a person and in a group, where it was refused as if the group were not connected. |
| MED-15 | An album laid out by the shapes of its photos and videos | yes | yes | yes | yes | yes | Task 14, part 2 (DESIGN-media-albums.md 4.3, 03.12.2026): once every cell has its picture, the rows of the grid take the shapes of the pictures, held from 1:2 to 2:1, and fill the width; nothing goes on the wire. The desktop and Android have it; iOS with the iOS agent's commits of task 14. The desktop (#576), Android (#577) and iOS have it; iOS reads a cell's shape from its file as the entry of one photo or video reads its size (a photo after its EXIF turn, a video after its rotation). |
| MED-16 | Files up to 2 GB to a person and in a group (docs/LARGE-FILES.md): the one cap of 2 GiB, the v2 offer of a group file over 200 MiB with a notice for old members, resume, progress with speed and time left | part | no | part | part | part | Task 14, part 2. Android: a person takes and is sent a file up to 2 GiB, a copy without room for it is refused with the room it needs, and an earlier Android that cancels a file at its offer is said to take files up to 200 MB. Android receives v2; sending is off until the desktop and iOS receive (`LargeFileRules.GROUP_V2_SEND`, a constant of the build): a group file stays at 200 MiB and is refused over it with the words of MED-14. A member takes a file over 200 MiB only as the v2 offer, by a tap and with room for it, hides the notice for old members that comes with it (held 10 s when it comes first, hidden from the history when its BEGIN came), and checks the file whole by its hash off the tox thread. A file asks for its missing chunks 24 times at most in 10 minutes, a window that starts again at each chunk it missed that comes (section 5), where it asked 24 times in all. A group file a tap asked for (Accept, Download again) that is given up with nothing of it here says on its entry "%1 did not send it again. It may no longer be on their device." with the member's name, as the desktop and iOS say it, until it is asked for again (task 14, part 2). A file under way, to a person or in a group, says its bytes, its speed and its time left once it has one (section 6: "1.2 GB of 2.1 GB, 3.4 MB/s, 5 min left"), the speed an average of 1 s samples that starts again after a stop; a group's figures are drawn at most twice a second; on screen with no bytes coming, the entry is drawn again each second, its speed falls and its time left goes under 1 kB/s. The receive watchdog of a group file runs on a thread of its own, not the main one. While the bytes of a file move, in or out, to a person or in a group, a partial wake lock is held, asked again at most once in 5 s and gone by itself 20 s after the last byte; the chunks of a group file keep the battery-saving mode from going offline, as those of a person's file do (section 5). A file sent in Saved Messages and the files of Forward to Saved Messages are copied off the main thread, one at a time: a copy longer than 1 s says "Saving to Saved Messages", one that fails says "Could not save 1 of 1 files to Saved Messages", and a file without room for its copy is refused with the room it needs (section 4). A send to a group with a file over 500 MB asks first, once, from the gallery, the preview, File and a share: "Send to the group?" with the time it takes at the pace of this device ("About 9 h 6 min to send to the group."), Send, Send in a personal chat (people only, offered when every file fits one; a person blocked here gets nothing, and the sheet says so) and Cancel (section 3); with v2 sending off no such file goes to a group, so it waits for the last commit too. The sender's side (the offer, its hashes, the notice once after its first BEGIN) is written and tested, and goes on with the last commit of the series. The desktop: a person takes and is sent a file up to 2 GiB, one offered over it is refused at its offer and said so ("A file of 2.5 GB did not come in: the limit is 2 GB"); a file of the person waits for Accept while there is no room for it, by a tap or by itself, with the room it needs; its writes are checked, and one that fails, as on a full disk, ends it and says why; an earlier Android that cancels a file at its offer is said to take files up to 200 MB; a group file stays at 200 MiB sent, said "200 MB" in the paperclip and its refusals; the numbers of `tools/large-files` in `Air::LargeFiles`. The desktop takes v2 (part 2): a file of a member over 200 MiB comes as the v2 offer, its BEGIN and chunks of version 2 and its REQUEST asked in v2, checked whole by the SHA-256 of its BEGIN off the thread of the node (one that is not that file is given up, and Download again asks for it whole), and a file of more than one packet is handed over by the file its chunks came together in, never read into memory; the notice for old members is hidden as section 3 says, a text that reads like one held 10 s for its BEGIN, and one history sync brings hidden when its BEGIN came, also in a run before. A file of Khandaq Community over 200 MiB waits for a tap and is fetched on it, not held on every computer; one up to 200 MiB still comes and is held until Show (MED-11). A file a tap asked for of which nothing came says "%1 did not send it again. It may no longer be on their device.", the member named. A group file that comes asks for what it misses at most 24 times in a window of 10 minutes that starts again at each new chunk, so one that makes progress never runs out of requests. The entry of a file under way says "1.2 GB of 2.1 GB, 3.4 MB/s, 5 min left" from 3 s into its pass as section 6 counts them, and what is left before; it is drawn at most twice a second, and once a second while no bytes come only while it is on screen. A send to a group that holds a file over 500 MB asks first, "Send to the group?", with the time it takes at the pace of this computer, and offers Send, Send in a personal chat (people only, one of them; a friend no more or one blocked here gets nothing, with the words of section 3) and Cancel; while v2 sending is off the group takes 200 MB, so nothing asks yet. The desktop sends v2 behind its switch (groupV2Send, off): a file of ours over 200 MiB is read for its hash off the node's thread, then goes as a BEGIN of v2 naming its hash and that of its notice, and as chunks of v2; the notice, in the words the phones send, goes as an ordinary text right after its first BEGIN only, once for a file across restarts too, and is not kept in our conversation; a REQUEST is served only in the version of its file, and one from the history after a restart reads the file again for its hash. Off, nothing over 200 MiB leaves. Next on the desktop: turning the switch on, once every client takes v2. iOS keeps the rules every client shares (LargeFileRules, and in objcTox the BEGIN of v2 and the hash of the notice, OCTLargeFileRules), run against the vectors (task 14, part 1); a person's file has the one cap of 2 GiB (task 14, part 1): one of exactly it goes, one byte more is refused at File, Audio and a share, named, with its size and the limit, before anything of it is moved or offered, the core refuses it too, and an offer over it is cancelled at the offer; a group's stays 200 MB while v2 sending is off; iOS takes v2 (task 14, part 2): a member's file over 200 MiB comes as the v2 offer, its BEGIN and its chunks of version 2 and its requests asked in v2, read whole for the SHA-256 its BEGIN names on a queue of its own, off the main thread (one that is not that file is dropped, and Download again asks for it whole), and the notice for old members is hidden as section 3 says, a text that reads like one held 10 s for its BEGIN with its alert, and one history sync brings hidden when its BEGIN came, also in a run before; a file of another member of Khandaq Community comes and is held until Show up to 200 MiB, and one over it waits for a tap with Accept and its size and is fetched on it, then a file like any other's, never held, out of the room of the files that wait and in the backup (task 14, part 2); a file of a member a tap asked for (Accept, Download again, one of Khandaq Community over 200 MiB) that is given up with nothing of it here says on its entry "%1 did not send it again. It may no longer be on their device." with the member's name, as the desktop says it, until it is asked for again; one that came in part, or came by itself, does not (task 14, part 2); a file that comes asks for its missing chunks at most 24 times in a window of 10 minutes that starts again at each new chunk, and the entry of a file under way says what moved, its speed and its time left ("1.2 GB of 2.1 GB, 3.4 MB/s, 5 min left"), drawn at most twice a second, once a second while no bytes come and it is on screen, and never off screen (task 14, part 2); a file picked with File in a group of more than 500 MB the group takes asks first (task 14, part 2), "Send to the group?" with its name, size and the time it takes at the pace of the group's files, read off the main thread, with Send, Send in a personal chat (a picker of people only, one of them; to one blocked here or no friend now nothing goes, with its words) and Cancel; it takes the group's cap as a parameter, and while v2 sending is off a group takes 200 MiB, so nothing asks yet; a group file of ours over 200 MiB goes as v2 behind its switch (task 14, part 2; LargeFileRules.groupV2Send and objcTox v2SendOn, off: nothing over 200 MiB leaves, by a send, Send again or a member's request after a restart), read for its SHA-256 on the upload queue, never on the main thread, its BEGIN of v2 naming that and the hash of its notice, its chunks and every resend of v2, a REQUEST answered only in the version of its file; the notice, "name (1.2 GB): update Khandaq to get this file." in the language of the app, goes as an ordinary text right after the first BEGIN, once a file, also across a restart (AirLocalStore, hashed, the newest 512), not kept in our conversation, and our own copy that history sync brings is hidden; one of ours of v2 a member asks for after a restart is read again for its hash; resume after. |
| MED-17 | Automatic download: one rule for a person's file and a group file (docs/LARGE-FILES.md section 2): Never, Wi-Fi only and Always on a phone up to 200 MiB, Small files and Always on a computer up to the person's limit or the cap; a voice note up to 4 MiB under every choice; Khandaq Community on a tap | yes | part | part | part | part | Task 14, part 2: the rule and its vectors (`autoDownload`) are written. Android follows it for a person's file and a group file: a voice note is one by its name and comes by itself up to 4 MiB under every mode, in a group too, where any sound up to 200 MiB did; a group file is known by its name and size at its offer, its entry and its retries (a chunk before its offer, by the mode alone). iOS: a person's file, a voice note not off Wi-Fi under Wi-Fi only; a group file follows the rule of a phone (inbox #106): one it does not take keeps nothing at its BEGIN, its chunks dropped, and its row waits for Accept with its size; a voice note of a group up to 4 MiB comes on any network; a file of Khandaq Community still comes and is held until Show (MED-11). The desktop follows it for a person's file and a group file (inbox #106): a group file it does not take by itself keeps nothing at its BEGIN and waits for Accept, its size on its entry, and one without room waits too; a voice note of a group up to 4 MiB comes under every choice; a file of Khandaq Community still comes and is held in memory until Show (MED-11), so its bytes come before the tap. Khandaq Community on a tap everywhere. The settings rows: task 19C (SET-10). |
| MED-18 | A file of theirs, a person's or a group's, can be declined before it comes and cancelled while it comes, its size shown before; one cancelled, declined or stopped is asked for again from its entry (inbox #106) | part | part | part | part | part | Task 14, part 2. A person's file: Accept and Decline with its size, and Cancel while it comes, on every client; Download again on Android, the desktop and iOS asks its sender to offer it again with packet 164 (docs/LARGE-FILES.md section 10), at once or once they are online, takes the offer that answers into the same entry, going on from what is here, and says so when none came within 30 s; each answers such an ask for a file of its own by the rules and the budget of that section (offered to that person, its copy or file at its path as it went, not cancelled here, a person not blocked, its message kept), the desktop only into the entry it has of it. A group file: Android declines a file of a member that waits for a tap and cancels one that comes or waits for its sender: its part and its map of chunks go, nothing more of it is written or asked for, after a restart too, nothing is said to the group, and Download again asks for it again (a tap on such a cell of an album does too). The desktop declines a file of a member that waits for a tap and cancels one that comes: its part goes, nothing more of it is asked for, nothing is said to the group; Download again asks its sender with packet 0x14, the whole file (a count of 0) when nothing of it is here, while its sender keeps it, after a restart too. iOS declines a file of a member that waits for a tap and cancels one that comes: its hidden file goes, its chunks are dropped, nothing of it is asked for, after a restart too (its row is cancelled by the person), nothing is said to the group; Accept and Download again ask the group for the whole file (a count of 0) while nothing of it is here. |
| MED-19 | Video messages, circles: recorded with the voice note's button switched to the camera, sent as an MP4 whose file id is the circle tag, shown round, autoplayed muted, played with sound on a tap | no | no | no | no | no | Task 26 (the owner, 06.12.2026). The contract: docs/VIDEO-MESSAGES.md, `tools/video-messages/` (vectors `video_message_vectors.json`). Next: Android and iOS record (H.264 and AAC in MP4 with the system's codecs, 480 square, a minute at most, hold, lock, cancel, the preview, camera and microphone access) and play; the desktop plays them in the app (its FFmpeg's decoders and OpenAL, no new dependency). Recording on the desktop waits for the owner's yes to building an H.264 encoder and the MP4 muxer into its FFmpeg (section 7). |
| MED-20 | A photo or a video of theirs before its bytes stands as media: the box of its kind, by its name, with a mark and nothing of the file, its caption under it, a tap doing what it waits for; one that stopped says why (stopped here, the app closed, its sender offline now, nothing from its sender for a minute) and offers Download again (docs/LARGE-FILES.md section 11) | no | yes | yes | yes | yes | Task 24. The desktop: the box of a photo or a video of theirs, drawn as a cell of an album is (the glyph of what it waits for on a dark disc, or the mark of its kind, the bar along its foot), its size under it, a click doing what it waits for, its caption joined under it; one that stopped says why by its sender (a member in a group, online or not now). iOS: the box of one of theirs before its bytes, as the box of a photo or a video is (the plate, the mark of its kind), the bar and its words under it, a tap doing what it waits for, its caption under it, in a group and in a person's chat; one that stopped says why (stopped here, the app closed, its sender offline now, nothing from its sender for a minute), and a file of a group that waits for a tap still waits for it after a start of the app. Next: Android. |
| MED-21 | A photo or a video of a group before its bytes shows what the tail of its BEGIN said: the shape of the original, its poster blurred (after Show in Khandaq Community), the length of a video; every sender with a picture writes the tail (docs/LARGE-FILES.md section 11.3) | no | no | yes | yes | yes | Task 24, D1. The desktop: a photo or a video of v1 in chunks waits for the tail of its BEGIN, made from its picture off the node's thread (the photo decoded at 160 px, a video's first picture and length; a JPEG with nothing but its pixels within 12,288 bytes), every BEGIN of it carries the tail; the tail of a BEGIN of theirs is read and kept by its id (a kind not that of the name, a circle that disagrees, a BEGIN of v2: nothing), its poster checked for its markers and its sides before any decoder; the box of section 11.1 takes the shape, draws the poster blurred and says the length. Next: Android, then iOS. |
| CALL-01 | Audio and video calls between two people | yes | yes | yes | yes | yes | Your own picture (task 23, 06.12.2026, the owner's iPhone with an iPad): iOS turns your preview by how the call screen stands, never by how the phone is held, and takes the box's shape from that same turn, again on every layout, on coming back from the background, after an interruption and a switch of camera (an upright phone showed it in a box on its side, and on its side in an upright box after the background); the frames you send turn by how the phone is held, else as it was last held, else as the screen stands, and a buffer left at the sensor's landscape is turned only for an upright turn, the front camera's way or the back camera's (every landscape frame was turned to portrait, so a phone on its side sent itself sideways). Android sends by the camera and how the phone is held only (the display's turn was added too, sideways wherever the display turns with the phone), keeps following the phone in picture in picture, and turns the preview on a display turned half way round. A drag of the box that the system takes (the swipe home) leaves it in its corner on both. The desktop turns nothing (its cameras do not turn). Not used on a phone or an iPad with a camera: made-up previews and buffers in the tests. Android: next |
| CALL-02 | Wait for someone offline and call once they come | yes | yes | part | part | part | The desktop waits but does not wake their phone, see NOT-03. |
| CALL-03 | Live audio and video in a group | yes | yes | no | no | no | Wave 3. Needs the group media packets in the desktop core. |
| CALL-04 | The call stays on screen over other programs | yes | no | ? | ? | ? | iOS: wave 3. Desktop: to be looked at. |
| GRP-01 | Create, join by key, invite | yes | yes | yes | yes | yes | |
| GRP-02 | Roles, remove a member, mute a member | yes | yes | yes | yes | yes | |
| GRP-03 | Private messages to a member | yes | yes | yes | yes | yes | |
| GRP-04 | Name of the group, own name in it | yes | yes | yes | yes | yes | |
| GRP-05 | Password, member limit, who may write, topic lock | part | yes | yes | yes | yes | [GROUP-SETTINGS.md](GROUP-SETTINGS.md). Wave 1: Android asks again without end after a wrong password. |
| GRP-06 | Clear the history of a group, remove service messages | yes | yes | yes | yes | yes | On the desktop the files of a cleared history stay on the disk. |
| GRP-07 | History while you were away | yes | yes | yes | yes | yes | |
| GRP-08 | Notify only when someone mentions you | no | no | yes | yes | yes | Wave 2. |
| GRP-09 | Hide the messages of a member | no | no | yes | yes | yes | Wave 2. |
| GRP-10 | Accept an invitation to a group with a password | no | no | no | no | no | Wave 2. Every client answers an invitation without a password. |
| GRP-11 | How many are in the group, the same words on every client (MEMBERS.md) | yes | yes | yes | yes | yes | Every client reads the 36 cases of tools/members. |
| GRP-12 | No "Get it now" strip in a group (task 17, owner 03.12.2026) | yes | yes | yes | yes | yes | The tiles of the members online under the header of a group go, with what fed them; the header keeps its counts, and who gets a message now is said in the dossier (GRP-14). |
| GRP-13 | "Changed their name" only for a new name: never for the end of a key that comes or goes beside a name two members share, nor for the same name sent again ([NAMES.md](NAMES.md) 5.5, inbox #138) | yes | yes | yes | yes | yes | Android compares the name toxcore gives with the one the group kept, read before the row takes it (`HelperGroup.is_group_peer_rename`, `GroupRenameLineTest`); iOS compares the name kept with the one toxcore gives (`groupPeerNameUpdate`); the desktop compares the names without the end of a key (`Group::showNames`, `test_group`). |
| GRP-14 | A group's header says "128 members, 37 online" under the name; under the field only what keeps a message from going now: no connection, alone, nobody online (task 19A) | yes | yes | yes | yes | yes | Task 19A. The rule is in [MEMBERS.md](MEMBERS.md); the cases of `tools/members` are unchanged. Android: `air_group_counts` under the name in the bar (`AirGroupPanel`), no band; the group dossier's note says the same waiting words. iOS: the counts are the line under the group's name (`AirGroupReach.headerText`), no band under the bar. |
| GRP-15 | Unread mentions of us in a group, by our key: `@` next to the unread count until the message is seen, a tap to it, a button from one to the next in the chat (DESIGN-chatlist-badges.md) | yes | yes | yes | yes | yes | The desktop since task 19 B: the `@` of the row comes from the mentions of our key in the group and the replies to our messages, kept until seen (it was a flag of the run that a match by name set too and opening the chat cleared), and the `@` button over the foot of the chat goes from one to the next. Limits: a mention under a key we had in the group before a rejoin is not counted; when an edit adds a mention, the message counts as unseen while the chat has unread messages from its time on (the unread count and its start, not a mark per message). Next: Android, then iOS. Android and the desktop since task 19 B. Android: the `@` of the row and its button over the down button of the chat come from the mentions of our key and the replies to our messages, kept until seen; a message that names us without our key is still lit in the chat, as before, and makes no mark. Limit on Android: when an edit adds a mention, the message counts as unseen while it is still new here (the chat not opened since it came). The desktop: the `@` of the row comes from the mentions of our key in the group and the replies to our messages, kept until seen (it was a flag of the run that a match by name set too and opening the chat cleared), and the `@` button over the foot of the chat goes from one to the next. Next: iOS. Android, the desktop and iOS since task 19 B. iOS since task 19 B: objcTox marks a group text, live or from the history sync, that names one of our keys in its mention block or replies to our message by the tail of our key (the block is read by the app's parser, which objcTox asks), and an edit takes the mark out or puts it in; the `@` button stands under the reaction button. Wider than the desktop: our keys are the one we have in the group and the earlier ones this device kept (a rejoin), so a mention under an earlier key counts. The other limit is the desktop's: an edit that adds a mention counts the message unseen when it is newer than the chat was read. |
| GRP-17 | History for new members: the founder's setting, Visible or Hidden (Hidden unless the founder chooses, Khandaq Community always Visible); when Visible, up to 500 messages of the last 7 days from one member online, texts, voice notes up to 1 MiB and previews of pictures ([DESIGN-history-new-members.md](DESIGN-history-new-members.md), inbox #137) | yes | yes | yes | yes | yes | Android: NewMemberHistory* (the rules run all 94 vectors), the founder's choice in the group's settings. iOS: OCTNewMemberHistory* in objcTox (the same 94 vectors), the founder's choice in GroupInfoController. The desktop: Air::NewMemberHistory (all 94 vectors) and NewMemberHistoryService, the choice in the founder's group settings. |
| GRP-18 | Serve the group's history to a member who asks: the 130 minutes of a public group as today, and the serve of GRP-17 | yes | yes | yes | yes | yes | The desktop serves since GRP-17 (the contract, rule 37): it keeps a first-hand mark with each group row it stores from then on (schema 18); rows stored before are never served. |
| CNT-01 | Personal links and invitations | yes | yes | yes | yes | yes | iOS: first in TestFlight 143030. The invitation page on a computer (task 22) hands the link to an installed desktop app at once, through the `khandaq:` scheme its installers and bundles register; phones open the app before the page through Universal Links and App Links ([LINKS.md](LINKS.md) section 11.6). |
| CNT-02 | Show a QR code of the link | yes | yes | yes | yes | yes | |
| CNT-03 | Read a QR code: the camera, a picture | yes | yes | part | part | part | The desktop reads a picture file, the clipboard and the screen. Wave 3: the camera. |
| CNT-04 | Key check, block, rename | yes | yes | yes | yes | yes | |
| CNT-05 | Change antispam, reset the link | yes | yes | yes | yes | yes | |
| CNT-06 | Pinned chats, favourites, requests, folders by kind | yes | yes | yes | yes | yes | |
| CNT-07 | Select several chats | no | yes | no | no | no | Wave 2. Android: the chat list of the redesign (AirListView) has no select mode; the selection of many on Android is of messages in a chat (task 19C, checked in the code). |
| CNT-08 | Names: digits, hyphen, apostrophe | part | part | part | part | part | Written on all clients, in tests. |
| CNT-09 | A name, a group's name or a quote put into our words stands between FSI and PDI, on the screen and to a screen reader, so that an Arabic one does not turn an English line, nor a Latin one an Arabic line (NAMES.md §6.2) | yes | yes | yes | yes | yes | Not swept yet on any client: the notifications of the phones and the call screens. |
| CNT-10 | Our words write their times, dates, lengths, counts and sizes in the digits of the app's language, Arabic-Indic in Arabic and 0 to 9 in the others, never what people wrote, a name, a link, a key, an ID or a code (DESIGN.md: Bubbles, Digits) | yes | yes | yes | yes | yes | |
| CNT-11 | A request a member sent from a group names them: by the name they had there when they asked, else by the one known for their key in the group now (its members, those kept, its history), else by the label of their key ("Member #A1B2C3") | part | yes | part | part | part | Inbox #141: iOS said "Group member" for good when the name was not known yet as the offer came. Android and the desktop name such a member by the label of their key; the name known later is next there. |
| PRF-01 | Export and import a profile file | yes | yes | yes | yes | yes | |
| PRF-02 | Encrypted backup of the whole profile | yes | no | no | no | no | Wave 3, with one format for all. Android makes it under Export profile and, since task 19C, restores it under Import profile in Settings, which tells it from a profile file by its first bytes and asks for its password (before, the restore was only on a maintenance screen that nothing opened). Not at the first start: a backup is restored over a running profile. |
| PRF-03 | Password of the profile | yes | yes | yes | yes | yes | |
| PRF-04 | My profile: who you are first (photo, name, the state of your node, the status), four actions, then a compact QR card that opens full screen with the brightness up on the phones; Reset link the one change of the antispam, asked first | yes | yes | yes | yes | yes | Task 20 ([DESIGN-my-profile.md](DESIGN-my-profile.md), 03.12.2026): on every client; no brightness to raise on the desktop (section 4.3). |
| PRF-05 | Sign-in tells a screen reader the profile's name and what the page says of it as it comes: that it asks for the password, that it opens without one, that it opens now ([DESIGN.md](../design/DESIGN.md), First launch, sign-in and PIN) | yes | yes | yes | yes | yes | Android: the title of the window and the pane title of the page (05.12.2026); TalkBack heard "Enter Password", for a profile without a password too. iOS: VoiceOver hears the name alone, the rest in the order of the page; the desktop: the name of the app as the window's title. Both next, in the words of their pages. iOS: the name of the page says it (its accessibility label), and VoiceOver is put on it as the page comes; it heard the name alone. The desktop: the name of the app as the window's title; next, in the words of its page. The desktop: the accessible name of the window, the title bar keeping the name of the app, which a screen reader heard. |
| NOT-01 | Sound sets, a sound per chat, mute for a time | yes | yes | yes | yes | yes | |
| NOT-02 | Hide the text of a notification | yes | yes | yes | yes | yes | Android: since task 19C a change counts for the next notification the app makes at once, as push previews did; it used to wait until the main screen came back. The desktop since task 18 (D6) and Android (A6): the level No text of SEC-05, which also hides who wrote at No sender name. |
| NOT-03 | Wake the phone of someone offline | yes | yes | no | no | no | Wave 3, with a security review of its own. |
| NOT-04 | A call and a message sound while another notification of Khandaq is shown | yes | n/a | n/a | n/a | n/a | Android 16 gathers the notifications of an app and mutes the one that joins; the other systems do not. |
| NOT-05 | Notify about new messages, and their sound, on or off in the app (Settings > Notifications: Notify about new messages, Show message text, Sound) | yes | yes | yes | yes | yes | Task 19C. Android read both and had no row for them since the redesign, so a phone that had turned them off could not turn them on; the rows came back in the desktop's order. iOS since task 19C: the same two rows show what the system allows Khandaq now and open its page of the settings (its notifications from iOS 16), read again on the way back. The system owns the notifications of an app on iOS: an app cannot switch them itself, and its push extension cannot hold back a push it was sent. |
| SEC-01 | Lock the app: a PIN of 4 or 6 digits or a password, the lock vault, delays after wrong tries ([DESIGN-spaces.md](DESIGN-spaces.md)) | part | part | yes | yes | yes | Wave 2, task 18 S1. iOS had a 4-digit PIN that guards the screen only. iOS builds libsodium 1.0.18 since I1, which the lock vault needs for Argon2id (OCTLockCrypto, held to tools/spaces). The desktop (D1, D2, D3): the lock vault, bound by DPAPI on Windows; the lock screen over every window of the app, with the delays and the budget of section 6 on one counter; set, changed and taken off in Settings > Privacy > Lock. Behind the lock (D4): another instance started brings up the lock, not the window; a link and a profile file handed over wait for it to open; a message is told as for a window behind it (a system notification at the level of the profile, no band in the window), a click on it goes through the lock and opens the chat once it opens, and nothing counts as seen until then. Android (A2): the lock vault and its binding in the Android Keystore (HMAC-SHA256, StrongBox where there is one, and where the phone has a screen lock usable only while it is unlocked), held to tools/spaces. The wrong tries of section 6 on Android (A3, the lock/state of section 17's A2): the counter on the running clock, lock/state with an HMAC under a Keystore key and its copy, held to tools/spaces. iOS (I2): the lock vault and its binding in the Secure Enclave (P-256 key agreement, the key's handle in the Keychain for this device only), held to tools/spaces. The iOS lock screen (I3), behind LockSession.lockVault as on Android, off until the recovery key and Forgot PIN (I11): EnterPinController takes 4 or 6 cells or a password field, the waits of section 6 on lock/state (the record with an HMAC under a Keychain key, its copy in the Keychain for this device only; kern.bootsessionuuid and mach_continuous_time), the same refusal for every wrong try never before 600 ms, a try the Secure Enclave does not answer counted for nothing; the old PIN moved into a vault at its first right entry, its counters carried into lock/state; Change the PIN; with the switch off the old PIN as before, with the waits of section 6 in place of the lockout and log out of the builds before. The Android lock screen (A3, part 2), behind a switch of the build that stays off until the recovery key and Forgot PIN (A11) turn it on with them, so that a binding key the Keystore loses cannot cost a person the profile (AppLockHelper.LOCK_VAULT; with it off the old 4-digit PIN works as before, and waits as section 6 says): PinActivity opens the lock vault, with 4 or 6 cells and the keypad, which submits at the last digit, or a password field, which submits with Enter; the waits of section 6 stand under the input with the keys off, and every wrong try gets the same shake, haptic and words, never before 600 ms after the last key; a try the key store does not answer counts nothing. A new lock is 6 digits and refuses the weak PINs; Change the PIN in Password and PIN seals the main slot again, and makes the binding key again with the flag where the phone got a screen lock since (DESIGN-spaces.md 5.1). The 4-digit PIN of the builds before becomes a vault of 4 digits at its first right entry, and its old record goes (14). The PIN screens take the system's light or dark, the default palette and the system's text size (7.1). Next: choosing 4 digits or a password, and the rows in Settings > Privacy > Lock (A4); the switch on with A11; the iOS rows in Settings > Privacy > Lock (I4) and the switch on with I11. |
| SEC-02 | Keep the window out of screenshots | yes | n/a | yes | yes | n/a | Task 18 ([DESIGN-spaces.md](DESIGN-spaces.md) 9.7). Android: every screen and the lock screen (A12), its dialogs, sheets and popups (A12b); the small menus of the system (PopupMenu), which show only the app's own words, are left as they are. Windows and macOS: every window of the app while the profile is open, a switch in Settings > Privacy (D11); Windows before 10 version 2004 shows the windows black instead, and on macOS captures through ScreenCaptureKit may not keep to it, which the switch's words allow for. iOS and Linux offer no such switch to a program. |
| SEC-03 | Biometrics bound to a key in the system's key store, opening one space of the person's choice | no | no | no | no | no | Task 18 S1. Android 8.0 and 8.1: the PIN only (the platform has no BiometricPrompt and no library is added). macOS: Touch ID once the app is Developer ID signed (the owner). Windows: Windows Hello if the MinGW build can reach it, else the PIN only. Linux: fprintd releases no key, so the PIN only. |
| SEC-04 | A second space behind its own PIN on the same lock screen | no | no | no | no | no | Task 18 S2. On the phones it gets push only through relay route ids (R1, R2). |
| SEC-05 | Notifications per space: off, no text, no sender name, normal | part | no | part | part | part | Task 18. Android (A6): the four levels in Settings > Notifications > Notification content, in place of Show message text, in the notifications Tox brings, the band in the app, requests, invitations and push previews; a phone that had Show message text off gets No text (Android's switch showed the name, as No text does, so no nameless step is needed); a file that Tox brings says "New message" at No text, since that path does not know its kind (a push preview says "New file"); the call screen shows the caller as before. The desktop (D6): the four levels for the profile in Settings > Notifications > Notification content, in place of Show message text, in the system notification and in the band of the window; a profile that had Show message text off gets No text, and its system notification stays without the name until a level is picked (DESIGN-spaces.md 9.2). Next: the second space's level with the second space (S2); iOS, where its preview switch becomes the level the same way (I6). |
| SEC-06 | A forgotten PIN: the profile password, a recovery key, Erase everything | no | no | yes | yes | yes | Task 18. The desktop (D2, D3, D10): Forgot PIN offers a recovery key, the profile's password where the profile has one, and Erase everything, which names the profiles of the computer and acts only once held for 3 seconds; opened without the PIN, a new PIN and a new recovery key are set at once. Erase everything takes the lock first and finishes at the next start, before a profile is read, so that nothing opens a profile half erased. Next: Android and iOS (A3, I3). |
| SEC-07 | Auto-lock at once, after 1, 5, 15, 30 minutes or 1 hour, counted from leaving the app or the screen turning off; a manual Lock | no | no | yes | yes | yes | Task 18 S1. Android and iOS lock after an interval today, with the screen-only PIN of SEC-01 and lists of their own: Android at once, 1, 5, 30 minutes (1 minute by default), iOS at once, 30 seconds, 1, 2, 5 minutes (at once by default). Both count it from the app leaving the screen, which the screen turning off is (Android from its screens stopping, `AppLockHelper`; iOS from `willResignActive`, `PinAuthorizationCoordinator`), and so do the clients after task 18: the screen turning off starts the interval and locks at once only with "at once" (DESIGN-spaces.md 13.1, `autolock_due` in `tools/spaces`). The same list everywhere, and 1 minute for a first lock (DESIGN-spaces.md 13.1). The interval is counted by two clocks, and the lock comes once either says it passed, as `autolock_due` has it (`tools/spaces`) and the desktop (`autolockDue`) (05.12.2026): on Android elapsedRealtime, which counts deep sleep and cannot be set, and the wall clock (`AppLockHelper.awayPastTimeout`); the wall clock alone was read, and set back while the app was away it opened the app without the PIN. On iOS mach_continuous_time, which counts the sleep, and the wall clock (`PinLockMoment`); CACurrentMediaTime was read, which stops while the phone sleeps, and an hour with the screen off counted the minutes it was awake. The desktop (D3): the list in Settings > Privacy > Lock, per profile; counted from the window leaving the screen or the session locked or asleep, and from idling where the system says so (not under Wayland); Lock in the menu, the tray and Ctrl+L. Next: Android and iOS (A4, I4). |
| NET-01 | State of the network, diagnostics | yes | yes | yes | yes | yes | While our own node is not online nobody is online anywhere, and a group's dossier heads its members "Members" ([MEMBERS.md](MEMBERS.md)). |
| NET-02 | Proxy | yes | yes | yes | yes | yes | iOS since task 19C: Settings > Network > Connect through your own proxy, a SOCKS5 proxy at an IP address and a port, as on Android; through it toxcore goes over TCP only, as on the desktop; Save refuses what cannot work and asks before the network restarts with it; Restore default network settings turns it off. |
| NET-06 | Restore default network settings | yes | yes | yes | yes | yes | Task 19C. iOS has one network setting, UDP: with UDP on, the default, the button says the settings are the defaults; with UDP off it asks and turns UDP on with the restart that applies it (it used to restart for nothing and show UDP off while it stayed on). The desktop sets UDP, IPv6, the local network and the proxy back. Android: next, with its network settings out of Advanced. Android since task 19C: Settings > Network > Restore default network settings, in the danger style, asks, then Tor, the own proxy with its address and Direct connections only go back to a new profile's values, taken at the next start as each of them is. |
| SET-01 | Language, theme | yes | yes | yes | yes | yes | Light, dark and the system's. Authored themes, black and your own colours: APP-01, APP-02. Task 16, stage 2: the theme belongs to the profile, with the message font and the density of the list; the screens before a profile opens follow the system. The desktop (`test_settings`), iOS (`AppearanceProfileTests`) and Android (`ProfileAppearanceTest`, `ProfileStoreTest`) do it. Known gap on iOS and Android: the PIN screen of a running session (on Android, of the app lock) is drawn in the profile's theme, not the system's; it goes with the lock screen of task 18. |
| SET-02 | Size of the text | yes | yes | yes | yes | yes | Presets, the interface size, weight, spacing and limits: APP-06. |
| SET-03 | Hide emoji of living beings | yes | yes | yes | yes | yes | Since task 19C on every client, under Settings > Chats on iOS and the desktop; every client takes the faces (😂 😮 😢) out of the quick reactions, the heart, the hands and the fire stay. Task 27 (owner, 06.12.2026: it does not hide everything) found what is left: the pickers of Android and the desktop drop the two categories Smileys and People and Animals and Nature of Android's emoji library and still offer 96 and 39 beings of the other categories (dolls, masks, statues, faces of the moon and sun, the snowmen, crustaceans, signs with a person, 45 flags with a being) while hiding hands, hearts and plants; the iOS emoji panel of the composer is not filtered at all, and the reaction picker of iOS is the system keyboard; no client hides anything in messages or reactions received. Task 27 (docs/DESIGN-emoji.md, tools/emoji): one rule, faces, people, animals, figures, signs and flags, in the pickers, the reactions and every text drawn. Android since task 27: the picker filters each emoji and its skin tones (hands, hearts and plants come back), recents follow the installed set, the quick reactions are the rules', and bubbles, quotes, the list, the pinned bar, captions, notifications and push previews draw without them (KhandaqEmojiRulesTest, KhandaqEmojiSurfacesTest). The desktop since task 27: the picker, the menu's reactions, shortcodes and ASCII smileys (:) is no face while hidden), entries, quotes, the list, drafts, the pinned bar, album captions, notifications, group names and a contact's status (test_emojirules, test_emojipicker, test_smileypack). iOS since task 27: the rules' quick reactions, the reaction picker on the filtered emoji panel, messages, quotes, the list, the pinned bar, captions, notifications and push previews drawn without them, "Emoji hidden" for a text with nothing left (EmojiRulesTests, EmojiSurfacesTests); the system emoji keyboard cannot be filtered by an app. |
| SET-04 | Download rules, service messages on or off | yes | yes | yes | yes | yes | |
| SET-05 | Launch screen as in the system, before a profile is open | yes | part | ? | ? | ? | Task 16, stage 2 (design/DESIGN.md, "Before a profile is open"): the launch screen comes before any profile, so it never shows a profile's theme. Android 12 and later is given back once a theme it was told before (`LaunchThemeTest`); an older one always drew the phone's. iOS since inbox #108: the launch screen is in the appearance of the phone, light or dark, as iOS draws it from the catalog of the app before the app runs and reads none of its settings; the placeholder after it is in the theme chosen in the app from its first frame. Until 04.12.2026 the row asked the reverse, the launch screen in the theme chosen in the app (inbox #108). The desktop: the first frame of the window in the dark theme is to be looked at, on Windows first. |
| SET-06 | Settings in one order of twelve sections, each a screen of its own, under the same names: Appearance, Notifications, Sounds, Privacy, Chats, Data and storage, Calls, Profile transfer, Network, Startup, Help, About, with Language a row of the list after Appearance (design/DESIGN.md, "Settings on the phone") | part | yes | yes | yes | yes | Task 19C. Android since task 19C: the twelve sections in this order, each a screen of its own, Language a row of the list after Appearance and in no section, Advanced gone and its rows in their sections, Debugging only in debug builds; the rows under the names of iOS and the desktop (Show message text, Group system messages, Audio quality), but Download attachments and its choices (MED-17, task 14). iOS since task 19C: the sections in this order, each a screen of its own (Sounds, Chats, Data and storage, Calls and Help their own), Restore default network settings under that name; Startup is left out, as iOS starts no app by itself; Language a row of the list after Appearance and in no section. The desktop: no Chats, Data and storage or Help. Task 19C: done on iOS (#700) and the desktop (#715); Android keeps part for Download attachments, which goes with task 14 (MED-17). The desktop since task 19C: the twelve sections in this order, one at a time beside the list of them; Chats out of Appearance, Conversations (the message font stays in Appearance), Data and storage out of Network, Help with FAQ and Report a problem out of About, Startup and window called Startup, and Language a row of the list of sections after Appearance and in no section. |
| SET-07 | Language: Match system, then English, Russian, Arabic and Chinese, the languages the app is translated into | yes | yes | yes | yes | yes | Task 19C. Android has Match system as the first choice since task 19C, and a new install is in Match system, so a later change of the phone's language is followed (English when the phone's language is not one of the four); an install that ran before keeps its choice. iOS since task 19C: the same, Match system first in the sheet of the Language row, named on the row while the app follows the phone; it forgets the pick and the app's own list of languages, and a stored language the app does not speak reads as Match system. The desktop: next, the four languages and Match system in place of its 50, and the system's language at the first start; a choice it no longer offers reads as Match system. The desktop since task 19C: the same, the four languages and Match system in place of its 50; a new install follows the system's languages, most wanted first (any Chinese reads the Chinese of the app), an older one keeps the language it holds, and a choice it no longer offers reads as Match system. The other 50 translations of qTox stay in the source unbuilt: the translations the app carries went from 2.6 MB to 0.46 MB. |
| SET-12 | Share into Khandaq from other apps, and open its files in other apps, each on or off | yes | n/a | n/a | n/a | n/a | Task 19C, a difference that stays: the two switches of Android (Advanced, Files) gate its own share target (ShareActivity) and the files it hands to other apps (IOCipherContentProvider), the second off by default. iOS shares and opens through the system's sheet, which an app does not turn off; the computers drop and open files through the system. |
| SET-15 | Emoji that go against Islam are never offered, drawn or sent: LGBT imagery, devils, intoxicants and pork, idols, amulets and fortune-telling, sorcery, the obscene, gambling, smoking, swimwear, the symbols and festivals of other religions | yes | yes | yes | yes | yes | Task 27 (owner, 06.12.2026), docs/DESIGN-emoji.md with tools/emoji: one list for every client, whatever the setting. Android and the desktop leave 36 symbols, devils and pairs and 10 same-sex sequences of a user's request of 17.08.2026 out of their pickers only, and offer the rest (alcohol, the middle finger, the mage, the moai, the nazar, the slot machine and others: 33 and 16); the iOS emoji panel offers ✝️ 🕉️ ✡️ 😈 👻 🍺 among others, and its reaction picker any emoji; received messages and reactions draw them everywhere. Android since task 27: the picker offers none, the field and the caption of a photo drop one typed or pasted (an edited caption too: one of removed emoji alone saved empty is unchanged, never deleted), Copy and Forward carry none, received messages, quotes, reactions, notifications and push previews draw none, a hidden reaction neither marks the list nor notifies. The desktop since task 27 the same: the picker offers none, the field drops one typed or pasted, an edited caption too (one of removed emoji alone saved empty is unchanged, never deleted), Copy and Forward carry none, received messages, quotes, reactions, notifications and push previews draw none, a hidden reaction neither alerts nor marks the list; a shortcode (:beer:) or an ASCII smiley (3:)) of one stays text. iOS since task 27: the emoji panel and the reaction picker offer none, the field drops one typed with the system keyboard or pasted, Copy and Forward carry none, received messages, quotes, reactions, notifications and push previews draw none. The categories were decided by the coordinator on 06.12.2026 (DESIGN-emoji.md section 9). |
| APP-01 | Themes: six authored ones, each light, dark and black; a preview and Restore default | no | no | no | no | no | Task 16, stage 2 (design/DESIGN.md, Appearance). The rules, the six themes and their vectors are in `design/system/tokens.json` and `tools/appearance/`. The clients' part (05.12.2026, "Themes on the clients"): the document's `theme`, `black` and `custom` read through `derive.resolve` and its vectors `documents`; palettes at run time with Air only, then the six themes, black, the cards with their preview, Apply and Cancel, and Restore; the theme names in the four languages of the app; the Arabic and Chinese names (tokens.json `themes.<id>.names`) and the Arabic and Chinese words of part 2 (DESIGN.md, the table under "Settings > Appearance") wait for proof-reading by a native reader. Part 2 measured (05.12.2026): the card (`size.theme-card`, `theme-card-height`), the preview bar, the segment named Mode, Restore as a new profile's document with the keys not known kept. Part 1 on Android: an attribute per colour role (`kq_attrs.xml`) and an overlay per authored palette (`kq_palettes.xml`, the 18 of `authored`, written by build.py), put on every activity's theme before its views (`KqPalette.apply`); `AirUi.color` resolves the role's attribute of the context's theme, the colour resource where the theme has none or is of the other side; Air until part 2; the document's theme, black and colours read as `derive.resolve` (`AppearanceDocument.theme`); `KqPaletteTest`. Layouts, drawables, colour lists and styles name the tokens by their attribute (`?attr/kq*`), and the app's themes stand on `Base.Theme.KQ` (every role as its colour resource), so a context without an overlay reads Air on its own side. Part 2 on Android: the profile's `theme` and `black` (`AppearanceDocument.setTheme`, `setBlack`), the palette in force following them (`KqPalette.overlayInForce`; an activity that comes back after a change is made again, `KqActivity.onStart`), Appearance with the segment named Mode, the six cards (`AirThemeCards`: the entries of a conversation made in each theme's overlay at 0.75, names of `kq_theme_names.xml` written by build.py), Black background in the dark theme, the preview with Apply and Cancel (nothing written until Apply; Back, leaving Appearance and the app going to the background cancel), Restore default appearance (a new profile's document, the keys not known kept); the Appearance row shows the theme's name; `ThemeChoiceTest`. Used on the emulator (API 33, 05.12.2026): the cards in light, dark and black, a preview with its bar then Cancel and Apply, Restore, Arabic; a theme switch took a median of 401 ms against 436 ms for a mode switch (5 of each, interleaved, debug build, `KqThemeTiming`). Not on a phone; zh-rTW shows the English names, as most of the app there. Part 1 on the desktop: `AirStyle::color` reads the palette in force (`AirStyle::setPalette`; the 18 palettes of `authored` in `airtokens.h`, written by gen-design-tokens.py), Air until part 2; the document's theme, black and colours read as `derive.resolve` (`AppearanceDocument::theme`); `test_airpalette`. Part 2 on the desktop: Appearance is Mode (the segment renamed), Theme (the six cards, `AirThemeCards`: the bubbles of the log at 0.75 in the card's palette on the side in force, the ring on the card in force or previewed, rows as even as the page allows), Black background in the dark theme, the text settings, Restore default appearance (danger, the question; `Settings::restoreDefaultAppearance`: the document of a new profile with the keys not known kept, the system's mode, the compact list); a tap previews the theme on the whole window (`AirStyle::preview`), Apply writes `theme`, Cancel, the card in force, leaving Appearance, closing the settings and hiding or minimising the window put the profile's theme back; the profile's theme and black are in force from its opening (`Settings::appearancePaletteChanged`), and the old screens (`Style`, palette.ini) take the palette in force; the names from tokens.json in en, ru, ar, zh (`AirStrings::themeName`, written into `airtokens.h`); `test_airpalette`, `test_settings`, `test_airsettingspage` (and its `themeShots`: Appearance and its conversation in the six themes on the three sides, in English and Arabic). A theme switch takes what a mode switch does (offscreen, the page on screen, a mean of 10: 75.5 to 78.8 ms against 74.7 to 79.3 ms; `aThemeSwitchTakesWhatAModeSwitchDoes`). Not checked by hand on macOS, Windows or Linux. Part 1 on iOS: `KQColor` looks every role up in the palette in force (`KQPalette`, written by build.py with the 18 palettes of `authored`), Air until part 2; the document's theme, black and colours read as `derive.resolve` (`AppearanceDocument.theme`); `KQPaletteTests`. Part 2 on iOS: the profile's theme and black in force as it opens (`ThemeAppearance`, `KQPalette.current`; the sign-in, the lock and the launch placeholder stay Air), the roles of the screens before Air from the palette in force (`Theme(palette:dark:)` through `KQPalette.legacyRoles`, written by build.py from `ios-theme-roles.json`; Air gives the yaml colour for colour); Settings > Appearance: the segment named Mode, the six cards (`AirThemeCards.swift`: the real bubbles at the default text settings drawn at 0.75 in the card's own palette), Black background in the dark theme, the preview (the session made again in the theme previewed, Cancel, Apply, Back, another tab or the background cancel it), Restore default appearance with its question; the Settings row shows the theme's name (`KQPalette.names`, written by build.py); `AppearanceThemeTests`, `SettingsScreensSnapshotTest` (Appearance in the six themes, light, dark and black, in English and Arabic, at one pixel a point). Not checked by hand on a device; the theme switch was not timed. |
| APP-02 | Your own colours: the accent, the bubbles, the ground, with automatic text and warnings | no | no | no | no | no | Task 16, stage 2, after APP-01; the warnings and their fixes are in `tools/appearance/theme_vectors.json`. The contract of part 3 (05.12.2026, DESIGN.md "Your colours"): the screen, its sides, Reset and words; the swatches `derive.swatches` (8 accents for both sides, 12 per side for the bubbles and the ground, each without a warning over every authored theme, vectors `swatches`); the rules of the screen in detail (the sides and their words, one line for a warning on both sides, `unreadable` with Fix only, Apply, Cancel and leaving, what Apply keeps of `custom`, the swatches drawn, Back on the desktop); the Arabic and Chinese words wait for proof-reading. Android has the contrast and the automatic ink of the reference (`KqContrast`, `KqContrastTest` against the `contrast` and `auto_ink` vectors). Part 3 on the desktop: the port of derive.py (`Air::Derive`, `src/model/air/airderive`: OKLCH with the gamut, contrast, the fit, the automatic ink, derive_palette, separation, custom_palette with the warnings and their fixes, clean, fix) on what gen-design-tokens.py writes into airtokens.h (`AirTokens::Derive`: every constant of `derive`, the contrast and separation rules, the seeds of the authored themes, the 44 swatches), `test_airderive` against `oklch`, `gamut`, `contrast`, `auto_ink`, `authored` (the 18 palettes derived on the device, equal to the last digit), `custom` (palettes, warnings and fixes) and `swatches` (exactly); while `theme` is `custom` the palette in force is the person's colours derived over their base on the side in force, once per choice and side (`AirStyle`; `test_settings` against every `custom` vector); Appearance: the row Your colours under the black switch, On while they are the theme, no card ringed or said selected then (nothing names the base as the theme in force), the base's card previews its authored theme; Your colours (`AirColoursPage`), a page in place of Appearance: Back, the preview of the text settings in the colours chosen on the side edited, the warnings of both sides with Fix and Keep (`unreadable` with Fix only; Apply waits and says why), Light and Dark, the four groups (Theme's, the swatches, Other colour through `QColorDialog` without alpha), Reset colours and the bar; a swatch writes both sides, Other colour the side edited; Apply writes `theme` custom and `custom` with both sides (`AppearanceDocument::setColours`), Cancel, Back, another section and the window hidden write nothing; the conversation and its floating day stand on `chat-ground` (they stood on `bg`, so High contrast's ground and a Chat background did not reach the log); the words in en, ru, ar, zh_CN; `test_airpalette`, `test_airsettingspage` (and `yourColoursShots`: the page in English and Arabic, light and dark, with warnings), `test_chatmenutint`, `test_airmodel`. A switch to Your colours takes what a mode switch does (offscreen, the page on screen, a mean of 10: 58.9 to 60.1 ms against 60.0 to 61.7 ms; `aSwitchToYourColoursTakesWhatAModeSwitchDoes`); a preview of the text settings that is not shown is made again when it shows, so the second one, Your colours', costs a switch nothing. Not checked by hand on macOS, Windows or Linux. Part 3 on Android: the port of derive.py (`KqDerive`, with `KqContrast`; its constants, rules and swatches in `KqDeriveTokens.java`, written by build.py) against the vectors `oklch`, `gamut`, `contrast`, `auto_ink`, the 18 `authored` palettes, `custom` (palettes, warnings and fixes) and `swatches` (`KqDeriveTest`); the palette in force of `custom`, the base's overlay with the person's colours derived once per side over the roles drawn in code (`ProfileAppearance.customInForce`, `KqPalette.CUSTOM_ROLES`, held by every `KqActivity`); the log of a conversation on `chat-ground`; Apply writing `custom` as the contract says (`AppearanceDocument.setCustom`); the row Your colours (On) under the black switch, the Appearance row saying Your colours, no card ringed; the screen (`AirColoursActivity`: the preview on the side edited, the warnings with Fix and Keep, Light and Dark, the four groups with Theme's, the swatches and Other colour, a sheet of hue, colour and lightness and a #rrggbb field, Reset colours, the bar with Apply waiting on an unreadable colour); `YourColoursTest`. The Arabic and Chinese words wait for proof-reading. Used on the emulator only, not on a phone. Android has the contrast and the automatic ink of the reference already (`KqContrast`, `KqContrastTest` against the `contrast` and `auto_ink` vectors), not used on screen yet. Part 3 on iOS: the port of `derive.py` (`KQDerive.swift`: OKLCH, the gamut, contrast, the fit, the automatic ink, the palette of a side, separation, a person's colours with their warnings and fixes, clean, fix, the swatches) on what build.py writes into `KQDeriveTokens` (the constants of `derive`, the contrast and separation rules, the seeds of the authored themes, the swatches), equal to the vectors `oklch`, `gamut`, `contrast`, `auto_ink`, `authored`, `custom` (warnings and fixes included) and `swatches` to the last digit (`KQDeriveTests`); `theme` custom in force, each side derived once per choice over the base (`KQPalette(base:black:light:dark:)`), the dark side black when asked; Apply writes `custom` with its base and both sides, only the seeds chosen, the keys that are no seed kept (`AppearanceDocument.setColours`); Settings > Appearance > Your colours (`AirYourColours.swift`): the row under the black switch (On while custom; the Settings row then says Your colours), the preview of the text settings drawn in the colours chosen on the side edited, Light and Dark, Accent, Your messages, Their messages and Chat background with Theme's, the swatches and Other colour (`UIColorPickerViewController` without alpha, the side edited only), the warnings of both sides with Fix and Keep (derived off the main thread, at once when Apply needs them), Apply waiting on `unreadable` with "Fix the warning first", Reset colours, Cancel, Back and the background writing nothing, no card ringed while custom, the screen back after Apply made the app again; the log of a conversation (and the corners over a picture) on `chat-ground`; `AppearanceYourColoursTests`, `SettingsScreensSnapshotTest.testYourColoursAtAWarning` (English and Arabic, light and dark). Not checked by hand on a device; the system's colour picker not driven in a test (a stand-in picks). |
| APP-03 | Chat backgrounds: gradients, patterns (Islamic geometry, geometric, soft, Khandaq), your photo | no | no | no | no | no | Task 16, stage 3. The contract (05.12.2026, DESIGN.md "Chat backgrounds"): the kinds and the set of nine patterns (`tools/appearance/patterns.py`, `patterns.json`; no picture ships, nothing shows a person or a living being; the six-pointed star of the first plan left out), the document's `background` read as `derive.resolve_background` (vectors `backgrounds.documents`), the drawing over `chat-ground` (Your colours included), the fit that keeps the bubbles apart (`derive.fit_background`, vectors `backgrounds.gradients`, `inks`, `fit`), the photo's way to its file (at most 2560 px and 1.5 MB, no metadata, private to the profile, out of system backups, deleted with its entry), backups and moving a profile carrying entries and not files, never mirrored, the screen and its words; the order of the work in three parts. The Arabic and Chinese words and pattern names wait for proof-reading. Part 1 on the desktop (wallpapers for every chat, no photos): gen-design-tokens.py writes the constants of `backgrounds` (unit, stroke, ink alpha with its soft share, defaults, ranges, fit steps, `draw`, `steps`), the names of the patterns in en, ru, ar, zh and the geometry of `patterns.json` with its coverage into airtokens.h (`AirTokens::Backgrounds`); `Air::Wallpaper` (`src/model/air/airwallpaper`) ports read_background, resolve_background (with `chats`, while only `background` is drawn), gradient_stops, background_samples, fit_background and fit_both; `test_airwallpaper` against `backgrounds.documents` (exactly), `gradients` and `inks` (within the tolerance), `fit` and `fit_both` (the entry drawn and what moved exactly, the warnings by side), `carry` (what the tiles carry and show, exactly), the geometry against patterns.json (each number within 0.0001) and the names and constants against tokens.json; Apply writes `background` with the fields of its kind only, the keys not known kept (`AppearanceDocument::setBackground`), and Restore takes `background` and `chats` away. The log of every conversation stands on the wallpaper, drawn in the coordinates of the view and never moving with the lines or mirrored, its day plate on the same area (`ChatWidget::drawBackground`, `AirWallpaper::paint`): the ground (`chat-ground` of the palette in force, Your colours included, moved by the brightness), a tile drawn once at full opacity with the strokes of its neighbours and laid at the ink's alpha (one bitmap per pattern, scale and screen scale, two kept), aurora, dunes and the gradients drawn once per size into at most 1 MB, a solid colour as its ground, a photo as none; the entry is drawn as written, never fitted. Settings > Appearance > Chat wallpaper under Your colours, its value the wallpaper of every chat (`AirWallpaperPage`): the preview of the text settings over the wallpaper on the side in force, the twelve tiles carrying and drawing the values the sliders show (`Air::Wallpaper::carrySettings`, `tileEntry`), Intensity, Scale and Brightness in the steps of `backgrounds.steps` with whole percents, the fit of both sides on each choice with its lines and one Set back, the warnings by side, the bar; Cancel, Back, another section and the window hidden write nothing. `test_chatwallpaper` (the tile cache, no crossing darker than one stroke, the black side plain black, the same layer in Arabic, the wallpaper still as the log scrolls, the entry as written, a conversation on each wallpaper in light, dark and black, English and Arabic), `test_airsettingspage` (the row, a tile previewing, Apply, carrying, Cancel and leaving, the fit and Set back, shots). The 14 words of part 1 in ru, ar and zh_CN, the Arabic and Chinese waiting for proof-reading. Not used by hand on macOS, Windows or Linux. Part 1 on Android: the port of the wallpapers of `derive.py` (`KqBackground`: `read_background`, `resolve_background` whole with `chats`, the ink and its alpha, `ground_of`, `gradient_stops`, `background_samples` with the tile's coverage, `fit_background`, `fit_both`) against the vectors `documents` (exactly), `gradients`, `inks`, `fit` and `fit_both` (`KqBackgroundTest`), `carry_settings` and `tile_entry` against `carry` (`ChatWallpaperTest`); the geometry of `patterns.json`, the names in en, ru, ar, zh and the constants of `backgrounds` written by build.py (`KqBackgroundTokens.java`, `kq_pattern_names.xml`); the wallpaper of every chat under the log of a conversation and of a group, never moving with it (`KqWallpaper`: `chat-ground` of the palette in force, Your colours included, moved by the brightness; a tile drawn once at full opacity into an alpha mask and repeated by a `BitmapShader` in `ink-3` at its alpha, one mask per pattern, scale and density and two kept; aurora, dunes and the gradients made once per size; never mirrored; drawn as written, never fitted there); Settings > Appearance > Chat wallpaper under Your colours, its value the wallpaper of every chat (Solid colour for a solid, None for a photo), and its screen (`AirWallpaperActivity`, `AirWallpapers`: the preview of the text settings over what Apply writes on the side in force, the fit of both sides at a choice only with its lines and warnings by side and one Set back, the twelve tiles carrying and drawing what the sliders show, Intensity, Scale and Brightness by `backgrounds.steps` in whole percents, the bar of Cancel and Apply; nothing written until Apply, Cancel, Back and the app going to the background write nothing); Apply writes the fields of the kind and keeps the keys it does not know; Restore removes `background` and `chats`; `KqWallpaperTest`, `ChatWallpaperTest`. The old conferences (`ConferenceMessageListActivity`, not redrawn in Air) keep the picture they had. The Arabic and Chinese words wait for proof-reading. Used on the emulator (API 33, 06.12.2026): a conversation on each of the twelve wallpapers in light, dark and black, in English and Arabic (the wallpaper layer the same pixels in both; none and the gradients plain black on the black side), a group, the screen with the fit's line, Set back, Cancel and the app going to the background; not on a phone, not with TalkBack. Part 1 on iOS (the wallpaper of every chat, no photos): build.py writes `KQBackgroundTokens` into DesignTokens.swift (the order, the names in en, ru, ar and zh, the unit, stroke, ink alpha and its soft share, the defaults, ranges, fit steps, `draw` and `steps`, and the geometry and coverage of `patterns.json`, checked by `build.py --check`); the port of the wallpaper part of derive.py (`KQBackground.swift`: read_background, resolve_background with `chats`, pattern_alpha, with_alpha, ground_of, gradient_stops, background_samples with the tile's coverage and aurora's mean, fit_background, fit_both) equal to `backgrounds.documents`, `gradients`, `inks`, `fit` and `fit_both` (`KQBackgroundTests`, which also hold the tables against patterns.json and tokens.json); `ChatWallpaperView` under the log of a conversation with one person, a group, a member's private messages and the preview of a chat, never moving with it, the keyboard leaving it where it was: the ground of `chat-ground` moved in OKLCH lightness, the gradients (linear, radial from the top middle to 0.9 of the height), a tile drawn once at full opacity in `ink-3` with its neighbours' strokes and repeated (`UIColor(patternImage:)`) at the ink's alpha, one bitmap per pattern, scale and screen scale (and ink), two kept; aurora's linear fades and the dunes' waves once per size; never mirrored; the corners over a picture in the moved ground (`ChatWallpaperTests`: the tile cache, no crossing darker than one stroke, none and gradients black on the black side, the gradients' stops, the same layer right to left, a conversation standing on it in English and Arabic); Settings > Appearance > Chat wallpaper (`AirChatWallpaper.swift`): the row under Your colours (None, a pattern's name, Gradient, Radial, Solid colour, None for a photo), the preview of the text settings over the wallpaper on the side in force, the fit of both sides on each choice with a line per move naming the side that forced it and Set back on the first, the warning by side, opening fitting nothing, the twelve tiles drawn at the settings carried between them as the sliders show them (`backgrounds.carry`), Intensity, Scale and Brightness by the steps of the tokens in whole percents, the bar of Cancel and Apply; Apply writes the fields of its kind and keeps the keys it does not know, Cancel, Back and the background write nothing; Restore takes `background` and `chats` away (`AppearanceWallpaperTests`, `SettingsScreensSnapshotTest.testChatWallpaperAtAFitLine` and `testAConversationOnEveryWallpaper`). Not checked by hand on a device; the scrolling budget not measured. Part 3, Your photo, in detail (06.12.2026, DESIGN.md "Your photo"): the picker per platform without a gallery permission, decoding at the kept size upright (`derive.photo_size`, vectors `photo.sizes`), the blur as thousandths of the longer side with clamped edges (`blur_sigma`), the JPEG attempts (`jpeg_attempts`), a written file with nothing but its pixels (`jpeg_markers`, `jpeg_is_clean`, vectors `photo.jpegs`), a random id and an atomic write, the folder per platform out of every backup (Android under `noBackupFilesDir`, outside the IOCipher store and so outside the `.kbk`; the desktop under the local application data, out of Time Machine), one sweep (`photos_to_delete`), Dim per side and the samples from pixels (`photo_samples`, `stored_samples`, `photo_entry`), a photo without its file drawn as none (`drawn_background`), the tile, and no photo leaving the device nor any path or pixel in a log. Part 3 on the desktop (06.12.2026): gen-design-tokens.py writes `backgrounds.photo` into airtokens.h; `Air::Photo` (`src/model/air/airphoto`) ports oriented_size, photo_size, jpeg_attempts, blur_sigma, photo_samples, stored_samples, drawn_background, named_photos, photos_to_delete, jpeg_markers, jpeg_is_clean and photo_entry, and the picture's way: `QImageReader` with `setAutoTransform` and `setScaledSize` at the kept size (the screen the window is on, in pixels), a PNG or another format Qt reads only whole refused above `photo.most-source-pixels` by the size its header gives (`derive.photo_too_large`), sRGB (on Windows (Qt 5.12) a wide-gamut picture is taken as sRGB), transparency on white, a picture of its own with no colour space or text; the blur as three box passes with clamped edges; the samples by area to 64; the JPEG ladder through `QImageWriter` with nothing but the pixels. The folder `wallpapers/<public key>` under `AppLocalDataLocation` (`WallpaperPhotos`), out of Time Machine on macOS (`CSBackupSetItemExcluded`, sticky, `src/platform/backupexclusion_osx.mm`), a new id from `QRandomGenerator::system()`, `<id>.jpg.part` renamed, then the document, under the folder's lock which the sweep takes too; the sweep after every write of a wallpaper (now saved at once, the sweep after the save) and at each opening; an owner file beside the folder (`<public key>.owner`, the profile's .tox name, no key) so that a profile removed unopened (its password forgotten included), renamed or removed while open keeps or takes its folder; Erase everything takes the folders (see D10). The conversation cuts the stored file to its area off the main thread (`setScaledClipRect`), one picture kept, none while hidden, cut again as the window changes size; a photo without its file draws as none and the row says None. The page: Your photo last (after Solid colour on a chat's page), empty sunken with the plus, the picker (`QFileDialog` with the formats `QImageReader` reads), the decoding, blur and encoding off the main thread with a ring on the tile, Dim of the side in force, Blur only before Apply, then its line, Choose another photo, "This picture could not be opened", Apply taken while the work runs; the fit moves a photo's dim per side with its samples. Six words in ru, ar, zh_CN. Tests: `test_airphoto` (the vectors `backgrounds.photo` whole, a PNG above the cap refused by its header, EXIF orientation 6, never enlarged, white under transparency, EXIF with a place, an ICC profile and a comment written clean under 1.5 MB, noise walking the ladder, the blur's edges and sigma, the samples following the blur, the cut), `test_wallpaperphotos` (the folder, the write before the document, the backup mark read back, a crash between the rename and the document swept, the sweeps on real files, the owner file, nothing logged with a path or an id), `test_profileremove`, `test_lockerase`, `test_chatwallpaper` (the cut, a missing file drawn as none, dim per side, never mirrored, the sweeps after a replaced photo, Reset, a chat that goes and Restore), `test_airsettingspage` (the tile and the picker, the line of a picture that does not open in four languages, Apply clean, Dim of one side and another photo keeping it, the fit by side, a missing file opening on None, shots). Run offscreen on macOS; not used by hand on macOS, Windows or Linux; HEIC through a system plugin not tried. Part 3 on Android: the photo functions of `derive.py` ported (`KqPhoto`: `oriented_size`, `photo_size`, `jpeg_attempts` with the ladder over an encoder, `blur_sigma`, `photo_samples` from the picture scaled by area to fit 64, `jpeg_markers`, `jpeg_is_clean`, `photo_too_large`, which never refuses here since both decoders read at a smaller size; `KqBackground`: `stored_samples`, `drawn_background`, `named_photos`, `photos_to_delete`, `photo_entry`) against `backgrounds.photo` whole (`KqPhotoTest`), the constants of `backgrounds.photo` written by build.py; the picker of the avatar (`ACTION_OPEN_DOCUMENT` of images, no permission asked, no grant kept, the app lock letting it pass, its Cancel changing nothing); the picture decoded at the kept size, upright and sRGB, laid on white when it has transparency (`KqPhotoPictures`: `ImageDecoder` with a target size on API 28 and up, `BitmapFactory` with `inSampleSize` and `ExifInterface` on 26 and 27; the screen's longer side from the window's metrics); the blur as three box passes with clamped edges on the scaled picture and its one preview; at Apply the JPEG ladder with every APPn but JFIF and every comment taken out (an ICC profile the encoder adds too), a new id from `SecureRandom`, `<id>.jpg.part` renamed, the document with the photo's samples, the sweep, under the profile's lock (`ProfileAppearance.applyPhoto`); the decoding, the blur and the JPEG on one worker off the main thread, the tile's ring meanwhile, Apply waiting for them (`KqPhotoWork`, a ViewModel: two bitmaps at most, dropped when the screen goes); the folder `wallpapers/main` under `noBackupFilesDir` (`KqPhotoFolder`), outside the IOCipher store and the database the `.kbk` copies (`PasswordBackupHelper`); the sweep at each opening of the profile and after each write of the document (Apply, Reset for this chat, a chat that goes, Restore); a photo without its file drawn as none in its scope, the row and the dossier saying None, the screen opening on None; the Your photo tile last (sunken with the plus in `ink-3`, or the picture as the side in force draws it), Dim of the side in force, Blur before Apply and "To change the blur, choose the photo again" after it, Choose another photo, "This picture could not be opened"; a conversation draws the photo aspect-filled under `chat-ground` at the dim of its side, its file decoded once off the main thread, one bitmap kept while it is open, never mirrored (`KqWallpaper`); the corners of a picture or a map in a bubble are cut out of what the bubble draws, never painted in `chat-ground`, so a wallpaper shows there (`AirBubbleLayout`: a hardware layer of the bubble's own, the cut made once per content; a saved layer on a software canvas); nothing logged but the step and a size. `YourPhotoTest` on pixels made by the test (EXIF orientation 6 upright at the kept size on both decoders, a picture with EXIF, a GPS place, a date, a camera, an ICC profile and a comment written clean and within 1.5 MB, a noisy picture walking the ladder, a `.kbk` made with a photo applied holding no byte of it, a crash between the rename and the document swept, Restore, Reset, a chat that goes and a replaced photo leaving no file, the logs), `KqWallpaperTest`, `ChatWallpaperTest`. The words of part 3 in en, ru, ar, zh; the Arabic and Chinese wait for proof-reading. Used on the emulator (API 33, 06.12.2026), with pictures made by `YourPhotoTest` only (one stored on its side with EXIF orientation 6, a GPS place, a date, a camera, an ICC profile and a comment; a light one; a noisy one; a broken file): the empty tile on both screens in English and Arabic, light and dark; a picture chosen through the system's picker, upright, blur 0 and 12, Dim, Apply while the JPEG is made (the bar and the ring stand), then "To change the blur, choose the photo again"; the file written on the phone has only SOI, APP0, DQT, SOF0, DHT, SOS and EOI, no place, date, camera or profile, 1600 by 2400 for a 2400 px screen, the noisy one 1,571,829 bytes after its ladder; Choose another photo deleting the photo it replaced; a conversation on the photo in light and dark, English and Arabic (the photo layer the same pixels in both); the fit's line on a light photo in the dark theme naming the light theme, Set back, the warning, mirrored in Arabic with the bar; "This picture could not be opened"; a chat's own photo, Reset for this chat deleting its file; the file removed by hand: the conversation on its plain ground, the row None, the screen on None; pictures in Saved Messages over the photo, their corners showing the wallpaper where the build before showed arcs of `chat-ground`, frames while scrolling them no slower (gfxinfo p50/p90/p99 57/77-85/101-109 ms before, 48/65-73/101-105 ms after, on an emulator that draws in software). Not on a phone, not with TalkBack, not on API 26 or 27 (BitmapFactory's way is checked by the unit tests only). Part 3 on iOS (06.12.2026): build.py writes `KQBackgroundTokens.photo` and `photoMarkers` into DesignTokens.swift; the port of the photo part of derive.py (`KQPhoto.swift`: oriented_size, photo_size, photo_too_large, jpeg_attempts, blur_sigma, photo_samples, stored_samples, drawn_background, named_photos, photos_to_delete, jpeg_markers, jpeg_is_clean, photo_entry) against the vectors `backgrounds.photo` whole (`KQPhotoTests`, the ladder with an encoder that gives sizes; `decodes_smaller` is true, since `CGImageSourceCreateThumbnailAtIndex` reads every format smaller, so nothing is refused for its size); the picture's way (`ChatWallpaperPhotos.swift`): `PHPickerViewController` (images, one, no Photos permission) with the item's file read at once by `loadFileRepresentation`, decoded upright at the kept size by `CGImageSourceCreateThumbnailAtIndex` and drawn into sRGB on white, the blur by `CIGaussianBlur` over `clampedToExtent` cropped back, the samples from the picture fitted by area to 64, the JPEG ladder by `CGImageDestination` with every APPn but JFIF and every COM left out, a new id of 8 bytes from `SecRandomCopyBytes`, `<id>.jpg.part` written with `completeFileProtectionUntilFirstUserAuthentication` and renamed, then the document; the folder `wallpapers` in the profile's folder marked `isExcludedFromBackup`; the sweep after every write of the document and at each opening, passing over a photo between its file and its entry; Restore, Reset for this chat, a chat that goes and a replaced photo leave no file. A conversation draws the stored file aspect-filled under the dim of its side, decoded once at its size off the main thread, never mirrored; a photo without its file draws as none and the rows say None. The corners of a picture in a bubble (a photo, a video, an album, a map, in a conversation and in the preview of a chat) are cut by a mask of the bubble's path over a gradient, a pattern or a photo (`AirBubbleCutLayer`), and painted in the ground as drawn on none and a solid colour, where no mask is made, and in a bubble that stands in no log (a row measured before it joins one, which is laid out again as it does); a lit or chosen bubble keeps its light in its own shape, so nothing lies under its corners. The screen: Your photo last (after Solid colour on a chat's screen), empty `sunken` with the plus in `ink-3`, the picture once chosen, a ring while the work runs off the main thread; Dim of the side in force (the other side kept, both written), Blur only before Apply, then its line, Choose another photo, "This picture could not be opened", Apply taken while the work runs (the file, the document, the sweep), Cancel and leaving dropping it; the fit moves a photo's dim per side with its samples; nothing done once the chat or its managers went. Six words in ru, ar, zh. Tests: `KQPhotoTests`, `ChatPhotoTests` (pictures made by the test: EXIF orientation 6, a place, a date, a camera and a Display P3 profile written clean under 1.5 MB, noise walking the ladder, the backup flag read back, a crash between the rename and the document swept, the sweeps, a missing file drawn as none, Dim of one side, the samples following the blur, Apply while the work runs and Cancel, nothing logged with a path or an id, a conversation on a photo never mirrored), `ChatPhotoCornerTests` (a bubble in no log never masked whatever the profile's wallpaper, a corner of a place's map over a photo shows the photo, over a solid colour with its brightness and chosen in Select the ground, no mask but over a gradient, a pattern or a photo), `ChatOwnWallpaperTests` (a conversation on a photo with a place: its corners cut, no other mask in the log, none over the plain ground), `AppearanceWallpaperTests`, `SettingsScreensSnapshotTest`, `AirBubbleTests`. Not used by hand on a device; the offscreen passes not measured on a device; the system picker not opened by the tests (a test gives the bytes), HEIC and Live Photos not tried. |
| APP-04 | A background for one chat | no | no | no | no | no | Task 16, stage 3, part 2, with APP-03: the contract in detail (06.12.2026, DESIGN.md "A wallpaper for one chat, in detail"): the chat's key, the screen opening on what the chat draws, Apply writing the chat's entry under the upper case key with its unknown keys kept (`derive.write_chat_background`, `write_entry`; vectors `backgrounds.writes`), Reset for this chat at once (`reset_chat_background`, vectors `resets`), a solid colour per side, the dossier's row (Same as all chats), a chat that goes taking its entry; aurora's own default 0.4 and soft share; clients test gradients against `gradients_by_brightness`. The places and the choice (06.12.2026): the order of the tiles (the kinds' order: the patterns, then Solid colour, then Your photo), Wallpaper only for a person and a group (not Saved Messages, the private messages with a member or the old conferences), its place in the menus and dossiers, Back to where the screen was opened from, the Solid colour's ring, Other colour writing the side in force, one warning row per side with its own Fix. `chats` of the document (a chat's entry wins, `{"kind": "none"}` is the plain ground there), Wallpaper in the chat's menu and dossier, Solid colour for one chat, Reset for this chat, a deleted chat taking its entry and photo with it. Part 2 on Android: the conversation of a person and of a group draws `resolve_background` with its key (the public key or the chat id; Saved messages draws the wallpaper of every chat; `KqWallpaper.under`); Apply on a chat's screen writes its entry as `write_chat_background` and the screen of every chat `background` as `write_background` (`KqBackground.writeEntry`, `writeChatBackground`, `resetChatBackground`, against the vectors `writes` and `resets` exactly); Wallpaper in the chat's menu (after the filters) and in the dossier (a row under Notifications, a group's plate under its Notifications), the row saying the chat's wallpaper or Same as all chats; the screen of part 1 titled with the chat's name, opening on what the chat draws, with Solid colour after the patterns (the ground swatches of Your colours for both sides, Other colour by the sheet of Your colours for the side in force, Brightness; a warning for each side that blends with its Fix) and Reset for this chat at once while the chat has its own (`AirWallpapers.openChat`, `AirWallpaperActivity.forChat`); a removed contact, a deleted group and a left group take their entry (`ProfileAppearance.chatGone` in `HelperFriend.delete_friend`, `HelperGroup.delete_group`, `GroupListHolder.leave_group`), a cleared history keeps it; a solid colour per side; aurora at the soft share and 0.4 (`DEFAULT_PATTERN_INTENSITY` and `SOLID_HUE` written by build.py); `KqBackgroundTest`, `ChatWallpaperTest`, `KqWallpaperTest`, `GroupChatOverflowTest`. The words of part 2 in en, ru, ar, zh; the Arabic and Chinese wait for proof-reading. Used on the emulator (API 33, 06.12.2026): Wallpaper from the menu of a person and of a group and from both dossiers, Back to where it was opened; a person's own pattern, another's solid colour (a swatch, Other colour with a warning and its Fix, Brightness) and a third on the wallpaper of every chat, in light and dark, in English and Arabic (the wallpaper layer the same pixels in both); Reset for this chat; Saved Messages without Wallpaper; aurora at 40 % on Air's light side without a move (15 % before). Not on a phone, not with TalkBack; a removed contact and a left group taking their entry checked by the unit tests only. Part 2 on the desktop (06.12.2026): the log of a person's or a group's chat draws `resolve_background` with its key (`ChatWidget::setWallpaperChat`; Saved Messages draws the wallpaper of every chat); `Air::Wallpaper` ports `write_entry`, `write_background`, `write_chat_background`, `reset_chat_background`, the solid colour per side (`SolidColour`, its fix by side, `solidFix`), `default_intensity` (aurora 0.4, written by gen-design-tokens.py with `solid-hue`) and aurora's soft share, drawn and sampled; Settings keeps a chat's entry (`get/set/resetChatWallpaperOf`), a removed contact (`removeFriendSettings`) and a group left or deleted (`Widget::discardGroup`) take theirs, a cleared history keeps it; Wallpaper in the menu of the chat's row after Pin, Mute and Favourite (`FriendWidget`, `GroupWidget`) and a section after Notifications in both dossiers (the chat's wallpaper or Same as all chats); the page of part 1 over the chat's form, titled with its name (`GenericChatForm::openWallpaper`, Back to the conversation or the dossier): Solid colour after the patterns with the ground swatches (a swatch both sides, the ring only where both match), Other colour (the system picker, the side in force only), Brightness, a warning with Fix per side, Reset for this chat at once; the word Same as all chats in ru, ar, zh. Tests: `test_airwallpaper` (writes, resets, documents, carry, gradients_by_brightness, the solid per side, aurora), `test_chatwallpaper`, `test_airsettingspage`, `test_airdossier`, `test_airgroupviews`, `test_friendwidgetmenu`. Run offscreen on macOS; not used by hand on macOS, Windows or Linux. Part 2 on iOS (no photos): a person's conversation and a group's (and the preview of a chat) draw `resolve_background` with the chat's key (`ChatWallpaperTarget`: the public key or the group's chat id, upper case; Saved Messages and a member's private messages have none and draw the wallpaper of every chat); the port reads a solid colour per side (a bad side takes the other's), fits and fixes it per side, and writes and resets as `write_background`, `write_chat_background` and `reset_chat_background` (`KQBackgroundTests` against `documents`, `writes` and `resets` exactly, `fit` and `fit_both` with the solid cases, `carry`, `gradients_by_brightness`); aurora at the soft share of the alpha and its own 0.4 (build.py writes `patternIntensity` and `solidHue`). Wallpaper in the menu of the chat's row in the list (after Pin, before Mute notifications, the iPad's list too) and in the dossiers, right under Notifications, saying the chat's own wallpaper by the names of the row of Appearance or Same as all chats; the chat's screen titled with its name, opening on what the chat draws, Solid colour last among the tiles (the ground swatches of Your colours, a swatch for both sides, Other colour for the side in force with the system's picker, Brightness, a warning row per side with Fix), Reset for this chat at once at the bottom while the chat has its entry; Apply writes the chat's entry only and its conversations, the corners of their pictures and the dossier's row follow at once without making the app again; a removed contact and a group left or deleted take their entry, a cleared history and a deleted chat of a contact who stays keep it; nothing is written once the chat or the conversation's managers went (`ChatOwnWallpaperTests`, `AppearanceWallpaperTests`, `ChatWallpaperTests` for aurora's soft share, `SettingsScreensSnapshotTest.testAChatsWallpaperWithItsSolidColour`). The words of part 2 in en, ru, ar and zh. Not used by hand on a device yet. |
| APP-05 | The face of a character chosen by its script, not by the interface language | part | part | part | part | part | Task 16, stage 1. The desktop picks by script (Plex Sans and Plex Sans Arabic, ordered by the direction of the interface): `test_airfontcascade` lays the Plex cases of `tools/appearance/script_runs.json` out and reads the face of each glyph run, and a label's line grows to a taller face (`AirLabel`); run on macOS, not on Linux or Windows. Android: message text, captions, the long text, quotes and people's names in a conversation by script (`KqType`: one custom fallback typeface per weight on Android 10 and later, spans on 8 and 9, `KqFontCascadeTest` against the vectors), not yet checked by hand on a device; the spans of Android 8 and 9 are checked by the unit tests only, as there is no emulator of those versions here; the rest of its interface takes Plex Sans Arabic only in an Arabic interface until stage 4. iOS: every text font of `KQFont` carries the other Plex face in its cascade list (`AppearanceCascadeTests` lays the vectors out with CoreText); the 76 fonts of a fixed size and the 9 preferred system fonts are type roles now, the words of a bar of fixed height keep their size (`KQFont.unscaled`); left out are emoji and glyph sizes and the initials fitted into an avatar. Not yet seen by hand on a device. |
| APP-06 | Font settings: message and interface size, weight, line spacing, a face per script (Naskh for Arabic), the chat list Regular or Compact | part | part | part | part | part | Task 16, stage 4, next after the appearance in the profile. Until 05.12.2026 Android had seven message sizes in a row of Settings, message text at most 48 dp whatever the system's size; the desktop a system font dialog, the interface scale and the chat list Regular or Compact; iOS follows the system's size only (SET-02). Android keeps a compact list switch that nothing reads. The interface size of the desktop stays a setting of the computer: it is read before a profile opens, so that the sign-in is as large as the rest for those who need it (03.12.2026). The rules of the sizes, lines and Heavier have one reference and shared vectors (`derive.TypeScale`, `theme_vectors.json` "type"); iOS's port passes them (`KQTypeScaleTests`, 04.12.2026). The rules of the sizes, lines and Heavier have one reference and shared vectors (`derive.TypeScale`, `theme_vectors.json` "type"); the desktop's port passes them (`test_airtypescale`, 04.12.2026). iOS (04.12.2026): the message size (XS to XL, said in full by VoiceOver, and an exact size), Heavier (the system's Bold Text turns it on too) and the line spacing, in the profile, in Settings > Appearance over a preview of real bubbles, with Default (`AppearanceProfileTests`, `KQTypeScaleTests`, the snapshot of the largest size with the largest scale); the app carries Noto Naskh Arabic for the Naskh choice (`AppearanceCascadeTests` checks its cases); the face per script of message text, Latin and Cyrillic Plex or System and Arabic Plex, Naskh or System, under 'Font per script' (`AppearanceCascadeTests` with the vectors of `latin-system`, `KQTypeScaleTests`, the snapshot of the preview in the system's Latin and Naskh); the chat list on the phone is still to come. Android (04.12.2026): the cascade of the system's Latin (`KqFontCascade.chain` with `Latin`, ui first; `KqFontCascadeTest` over both parts of the vectors); the row that chooses it comes with the appearance in the profile (2a). The desktop (04.12.2026) carries Noto Naskh Arabic (`gen-design-tokens.py`, `res/font/naskh` with its OFL) and the chains of the choice for Arabic (`AirStyle::wordFamilies`, `test_airfontcascade` over every case of Plex Latin, Naskh and the system's Arabic included); its rows come with stage 4 B. The desktop (04.12.2026): the message size (XS to XL and an exact size), Heavier and the line spacing, in the profile, under Appearance over a preview of the log's own entries, with Default; the font of the old dialog becomes the message size, its family dropped (`test_settings`, `test_airsettingspage`, `test_airfontcascade`, `test_airentrylayout`); the face per script of message text under 'Font per script', the system's Latin by runs of Arabic script (`test_airfontcascade` over the vectors of `latin-system`, and with an interface face that draws Arabic). iOS (04.12.2026): the message size (XS to XL, said in full by VoiceOver, and an exact size), Heavier (the system's Bold Text turns it on too) and the line spacing, in the profile, in Settings > Appearance over a preview of real bubbles, with Default (`AppearanceProfileTests`, `KQTypeScaleTests`, the snapshot of the largest size with the largest scale); the app carries Noto Naskh Arabic for the Naskh choice (`AppearanceCascadeTests` checks its cases); the face per script of message text, Latin and Cyrillic Plex or System and Arabic Plex, Naskh or System, under 'Font per script' (`AppearanceCascadeTests` with the vectors of `latin-system`, `KQTypeScaleTests`, the snapshot of the preview in the system's Latin and Naskh); the chat list on the phone, Regular or Compact, in the profile (`density`, a new profile Compact), the row growing with its two lines as the vectors `row_px` say (`AirRowDensityTests`, the snapshots of the compact row at the usual and the largest text size); the composer, the author's name, quotes, the forward line and the time at the message size (05.12.2026, `KQTypeScaleTests`); the interface size, XS to XL and 85 to 150 %, in the profile, every role of the interface and the rows of the list, never below the system's own size (05.12.2026, `KQTypeScaleTests`, the snapshot of Appearance at 150 %). Android (05.12.2026): the chat list Regular or Compact under Appearance, in the profile (`density`, a new profile Compact), the row at least `KqTypeScale.rowPx` of its token (`KqTypeScaleTest` over the vectors `row_px`, `AirRowDensityTest` with native renders at the usual and the largest text size, `AppearanceSettingsRowsTest`); the face per script of message text under 'Font per script', with Noto Naskh Arabic carried by the app, the file of iOS and the desktop, and System the system's fallback (`KqMessageFacesTest`: native renders, Naskh drawn as the app's file and not as the system's Arabic, the system's Latin with a span of the Arabic choice; `ProfileAppearanceTest`, `AppearanceSettingsRowsTest`); the message size (XS to XL, said in full by TalkBack, and an exact size on a slider of 5 % steps), Heavier and the line spacing in the profile, under Appearance in the order of iOS, with Default; the seven old steps of `global_font_size` read once into `type.message` by `type-scale.android-steps`, a new profile at M, and their row gone (`KqTypeScaleTest` over the vectors `message_size`, `message_px`, `line_px`, `heavier` and `android_steps`, `ProfileAppearanceTest`, `AppearanceSettingsRowsTest`, `MessageTextSettingsTest`); with the system's Latin, Heavier reaches the Arabic runs only; the composer, the author's name, quotes, the forward line and the time at the message size, one step heavier with Heavier, as on iOS (`MessageSizeUsesTest` against `use-role`, `MessageTextSettingsTest`); the interface size, in the profile, every activity made in the system's scale times it with the cap of a role, message text and its uses left at the message size, the sign-in at M (`KqInterfaceSizeTest` over the vectors `role_px` and `row_px` and every activity of the app, `ProfileAppearanceTest`, `AppearanceSettingsRowsTest`); the preview of iOS over the message size, drawn by the entries of a conversation (`AirTextPreviewTest` against iOS's words). Not on a device or an emulator yet. |
| APP-07 | Export and import of the appearance: a file, a QR code, a section of the backup | no | no | no | no | no | Task 16, stage 5; the backup section with PRF-02. Automatic sync between your own devices later (the owner, 03.12.2026). The contract (06.12.2026, DESIGN.md "Export and import, in detail"; `tools/appearance/exchange.py`, vectors `exchange_vectors.json`, limits `exchange` in tokens.json, kind `a` in docs/LINKS.md): the look (the portable keys, never the per-chat map), the file `.khandaq-appearance` with "Include my photo" off by default, the link and its QR code up to 660 characters, import as untrusted input (a size cap and a nesting cap before parsing, known keys only, types and ranges, `newer` for a version or a name from the future, the picture encoded again the stage 3 way), the preview and Apply replacing the look as a whole. Next on each client: port `exchange.py` against its vectors; Export appearance and Import appearance in Settings > Appearance; the file through the platform's save and open (iOS the share sheet and the document picker, Android `ACTION_CREATE_DOCUMENT` and `ACTION_OPEN_DOCUMENT`, the desktop `QFileDialog`); the code through the full-screen code (iOS `QRViewerController`, Android `AirQrFullScreen`, the desktop `AirQrButton`) and the scanner of the phones; the desktop imports a link pasted; the router's handler for `a`. |
| APP-08 | A picture without a photo: the initials in the tone of the key on `sunken` inside a line, yours `on-ink` on `ink`, the same tone for the same key everywhere | part | yes | part | part | part | Task 16. One rule with its vectors `tone_index` and `tile` in `tools/appearance/theme_vectors.json` (design/DESIGN.md, Colour); Android checks them in `KqTileTest`, iOS in `AirListModelTests`, the desktop in `test_airmodel`. Android draws the colours of the tile on every screen, but its older screens keep a circle where a tile is a rounded square, as the photos beside them are circles: the profile of a contact (`FriendInfoActivity`), the global search (`GlobalSearchActivity`), the pick of one contact (`FriendSelectSingleActivity`), the drawer of the members of a group or a conference (`ConferenceCustomDrawerPeerItem`) and the older lists (`FriendListHolder`, `GroupListHolder`). The square comes with their move to Air. The colours of these older screens were seen rendered by Robolectric (native graphics), not on a screen of a device. The desktop draws your own row among the members of a group (`AirMemberRow`) as a tile of your tone, not in ink. |
| APP-09 | Every control of a chat answers: nothing in a chat, its header, menus and rows promises an action and does nothing (task 19A) | yes | yes | yes | yes | yes | Task 19A. The desktop: the bell of the header shows whether the chat is muted, the menu of a person's row has no circles and its Show details opens the dossier, the Edit menu of macOS acts on what has the focus, a new name in a group is a system message like a join, and a call to someone offline says why and offers to wait. Android: the group's overflow is the four filters and Mute notifications, with Search and video when the header has no room (`GroupChatOverflow`, every item pressed in `GroupChatOverflowTest`); Members, Add and the hidden icons of the old header are gone; Information of a group's row opens the group dossier; a removed contact's title is no button; the old conference screen lost its microphone that only said "long press", a call button with no handler and an empty "Userlist" header. Message Info stays only in a debug build with trace logging. iOS: the members drawer nothing opened and a location button never shown went, video follows the call (enabled, offers to wait for someone offline), and every button of a header stands in the bar's "⋯" menu with its title and action (TF 143033). |
| APP-10 | The app's own animations at the rate of the screen: 120 Hz where it has it (ProMotion) | ? | yes | ? | ? | ? | Inbox #118: on an iPhone with ProMotion they stopped at 60 Hz, as its Info.plist did not set CADisableMinimumFrameDurationOnPhone; an iPad needs no key. A group's log takes the changes of a frame together, once a frame: a burst of members joining reloaded and moved it once a member. Android's list and the desktop's log draw once a frame of their own. Android and the desktop are to be looked at next for the rate. |
| SYS-01 | Share into Khandaq from another program | yes | yes | part | part | part | Wave 3. A computer takes dropped and pasted files. |
| SYS-02 | Updates: a check, the window, Update by channel ([UPDATES.md](UPDATES.md)) | yes | yes | yes | yes | yes | Task 15. The contract, its vectors (`tools/updates/`) and the release side of `khandaq-update.json` are in. Android checks `khandaq-update.json` (at the start, on a return after a day, by hand in About), shows the window, the dot on the Settings button of the main screen and the required screen, and updates through Play Core from Google Play, else the Play page, and from khandaq.org for a copy installed from there. The desktop reads `khandaq-update.json` (signed, kept and verified again at every start, one `If-Modified-Since` a day) and decides as the shared vectors do: the window of a new version with Later, important and required, the rollout, and no window or hand-over during a call, a voice recording or a file transfer; the Linux package installs with `pkexec`. Not on the desktop: skipping a check while the system says it is offline (Qt 5 has no reliable signal; a failed check waits about six hours). The iPhone reads `khandaq-update.json` too (at the start and on a return when a check is due, by hand in About) on the channel its receipt names (TestFlight or the App Store; a debug, Simulator or ad hoc copy never checks): the window of a new version over the main screen, the dot on the Settings button and the required screen, with Continue for now after an Update that did not open the store, and none of them during a call, a voice recording, a file transfer or the PIN screen; Update opens the App Store page, or the TestFlight app and then the App Store page (07.12.2026: Khandaq is on the App Store, the public TestFlight invitation is offered nowhere). |
| SYS-03 | Start with the system | part | n/a | yes | yes | yes | Task 19C. Android: Start after a restart works on Android 8 and 9, which let an app open itself after the phone restarts; from Android 10 the system does not, so Settings no longer shows the switch there and a choice kept from before is not tried. iOS starts no app by itself. The computers start Khandaq with the current profile (-p), which opens by itself when it has no password or a saved one, and then Start without the window keeps the window closed; otherwise the start window asks for the password. macOS does so since task 19C (it named no profile and always showed the start window); a start turned on by an older version is given the profile once, when a profile opens. Linux: built with the X11 libraries. |
| SYS-04 | Work in the background: Android's battery exemption, asked again from Settings | yes | n/a | n/a | n/a | n/a | Task 19C. Android asks once at the first start; since task 19C Settings, Advanced, System has Work in the background, which says what Android allows now and asks again. iOS has no such exemption for an app to ask for: messages come by push. The desktop systems do not pause a running app this way. |
| SYS-05 | The icon of the tray or the menu bar, and of the window on the taskbar, seen on a light and a dark one (inbox #138) | n/a | n/a | part | yes | part | Phones have no tray. Windows: the icon follows the taskbar as Windows sets it (SystemUsesLightTheme), looked at every 2 s while the window shows and every 30 s while it is hidden, in the tray and on the window's button (`TrayIcons::light`). macOS and Linux keep "Light icon" in Settings: a Linux panel does not tell its colours, and a template image, which macOS draws in the ink of any menu bar, would lose the colours of the status and of the mark of something new; that choice is the owner's. |
| PWR-01 | Little work in the background | part | part | part | part | part | Android in tests, the desktop and iOS written. |
| PWR-02 | Presence costs little: no hourly recording, only what shows is refreshed, refreshes coalesced, a member who comes or goes touches one row (task 19A, counted in tests with 128 and 1000 members) | yes | yes | yes | yes | yes | Task 19A. The desktop keeps no hours of presence; a read of the members of a group that changed nothing tells nothing, the reads a storm of joins asks for within a quarter of a second are one, a hidden conversation says its head again when it shows, the open group asks the core one question every 2 s before it reads the members (in full every 30 s), and its dossier keeps a row for each member (`test_grouppresencecost`, `test_groupsystemrows`). Android keeps no hours either (MSG-22); a walk over toxcore's peers hands each peer its number (`ensure_group_peer_recorded`), so a join at 1000 members with 290 online went from about 46 700 calls into toxcore to 2 400; the header is read one at a time (`CoalescedRead`); the open conversation's tick and the group dossier's poll look first (`AirGroupPanel.Look`) and read the group whole when that changed or every 30 s; the hidden old lists are not read again for a contact's status (`GroupPresenceCostTest`, `GroupHeaderTickCostTest`). A join or an exit writes the row of the member who came or went and no other: 15 calls into toxcore and 5 queries for a join (23 in a public group), 4 and 4 for an exit, with 10, 100 or 500 online (it was about 9 calls and 4 queries per member online, 4 600 and 2 000 with 500); the whole list is read by the maintenance every 30 s and at our own join; a member who joins a public group is served our history, the others by the group's resync, not all at each join (135 000 calls with 500 online); the recovery after a member's connection was lost walks the members online once a group in 30 s, at about 11 calls per member online (it ran at each timeout, and looked each peer up again in the list: 263 000 calls with 500 online) (`GroupJoinExitCostTest`). iOS keeps no hours (MSG-22); a read of a group's peers writes the profile once and only what changed (`storeGroupPeers`, `updateGroupMetadataForChat` in objcTox), so a read that changed nothing writes nothing (at 128 members 82 writes and 47 ms before, at 1000 members 588 and 386 ms), and a join writes what it adds; the joins of a group coming online within a quarter of a second are one read and one post (36 joins: 36 posts and 1 692 writes in 1.6 s before, 2 posts and 2 writes in 44 ms); the chat list is built for presence at most once a second (inbox #124); a person's photo is decoded once (`GroupPresenceCostTests`, `PresenceScreensCostTests`). On iOS the exits are read as the joins are, once a quarter of a second (20 members who go together, with 500 online: 20 reads before, 2 now), the key of a peer noted at its join for its exit; a join serves our history to the member who came, and the others once for the joins of 30 s, which keeps what they had at each join at a cost bounded by the time, as Android's coalesced resync (5 joins with 500 online: 2 525 lists of the history built before, 509 now); a lone join or exit still reads the whole list once, about 5 calls into toxcore per member online (`GroupPresenceCostTests`). On the desktop a join or an exit changes the group by the member who came or went (`Group::peerJoined`, `Group::peerExited`): 1 question to toxcore for a join, none for an exit, with 10, 100 or 500 online (a read of the whole list was 31, 211 and 1 011); a hidden conversation asks toxcore nothing for its members and keeps them from the group's list, and reads them whole when it shows (`test_grouppresencecost`, `test_groupsystemrows`). The cost left is local: showing the names again goes over every member on the device (`Group::showNames`, about 28 ms with 500 online in the test). |

## Waves

- **Wave 1 (desktop 0.2.99):** MSG-01, MSG-06, MSG-14, MSG-16, GRP-05, GRP-06, CNT-03 (a picture and the screen).
- **Wave 2:** GRP-10, MED-02, MED-04, MED-08, CNT-07, SEC-01, SEC-02, SET-03, and on the phones GRP-08 and GRP-09.
- **Wave 3:** CALL-03, CALL-04, MED-07, PRF-02, NOT-03, NET-02, SYS-01, CNT-03 (the camera).

## Practical testing

A row of the matrix says that the code is there. Whether it was used by hand on each platform is written here, per
release. Nothing is listed as tested without a run.

| Release | Platform | Used by hand | Not tested, and why |
|---|---|---|---|
| 0.2.98 | Android (Play 10840) | On an emulator with Android 16. The release candidate `ac1fa379` (the Android code of the tag without NOT-04), against a test profile run on the Mac: a name of digits saved (CNT-08); an invitation into a private test group accepted and the joins seen (GRP-01); a mention in the group; a photo and an album of three photos with a caption sent to the group, and a text right after an album without one (MED-01); a call answered with the screen on and one over the lock screen (CALL-01). The build of the tag: installed over it, started offline, then online through two changes of the network, no crash. NOT-04: see "Not tested". | A phone: emulators only. A hyphen and an apostrophe in a name, a group restored after a restart (the 15 seconds with an older Khandaq) and the battery (PWR-01): tests only. |
| 0.2.98 | iOS (TestFlight 143030, 1.4.34) | No feature on a phone. The release build was checked: the app and both extensions are 1.4.34 (143030), the push secret matches the relay, applinks:khandaq.org is in the signature and the profile, and TestFlight gave it to both groups. On a simulator: unit tests, the shared vectors and snapshots (96 classes, 1027 tests, one failure that #511 fixed) | Not used by hand on an iPhone: a personal or group link opened from another app and from the first start, Copy Link (#493), albums between two phones, a name with a digit saved (#503), a founder of a group after a restart (#486), the video of the gallery (#511), the alias of a contact in a forward or a reply. Why: no iPhone is at hand for these runs; the testers of TestFlight have it. |
| 0.2.98 | macOS | The zip of the tag, unpacked: started as a separate hidden copy at the login screen for 15 seconds, nothing loaded from outside the bundle and the system. The zip the site serves unpacks to the same app (`diff -r`, `codesign --verify --deep --strict`). | Nothing used by hand: no conversation, no click on a photo (MED-03), no name, no group. Tests only (137 of 137 on the Mac). |
| 0.2.98 | Windows | None. The installer and the zip of the tag were checked without being started: the version, the release key, the calls into toxcore. | Not started: the Windows machine at hand runs a Khandaq in use, and a second copy is not started beside it. A click on a photo (MED-01, MED-03): tests and a strict build only. |
| 0.2.98 | Linux | A click on a photo, a video and a cell of an album with a pointer (MED-01, MED-03), with the code of #502 that the tag holds, in X in a container: light and dark, left to right and right to left. The .deb of the tag installed in a container and run offscreen for 25 seconds. | No Linux desktop: containers only. |
| 0.2.99 | desktop: GRP-05 | On Linux: see the row 0.2.99 Linux. | Tested on macOS (ctest), built for Linux; Windows builds since #526 and was not started. Not used by hand on macOS and Windows: the founder's settings of a group (a password, a member limit, who may write, a topic lock) and a join with the right and a wrong password. |
| 0.2.99 | desktop: GRP-06 | On Linux: see the row 0.2.99 Linux. | Tested on macOS (ctest), built for Linux; Windows builds since #526 and was not started. Not used by hand on macOS and Windows: clearing the history of a group and removing its service messages, and the files that stay on the disk after. |
| 0.2.99 | desktop: CNT-03 | On Linux: see the row 0.2.99 Linux. | Tested on macOS (ctest), built for Linux; Windows builds since #526 and was not started. Not used by hand on macOS and Windows: a QR code read from a picture file, the clipboard and the screen (Screen Recording on macOS, scaling and a second monitor on Windows). Linux: X11 only, not Wayland. |
| 0.2.99 | desktop: MSG-06 | On Linux: see the row 0.2.99 Linux. | Tested on macOS (ctest), built for Linux; Windows builds since #526 and was not started. Not used by hand on macOS and Windows: Copy Link on the link under the pointer and on a message pressed elsewhere, and what the clipboard holds after. |
| 0.2.99 | Linux | `v0.2.98-13-gc1b39bbb9` (master at #524) built in a container and used there by hand in X (Xvfb, a pointer through xdotool): two test profiles, offline, with a bootstrap node of their own on 127.0.0.1; in Russian and in Arabic (right to left), light and dark. MSG-06: Copy Link on a note in Saved Messages, `See https://example.com/Halal_(food)! and www.example.org/` and the same in Arabic: on each link, and on a word, which copies the first; the clipboard, read in the container, held `https://example.com/Halal_(food)` or `www.example.org/`. CNT-03: an ID read from a QR code in a picture file, in the clipboard and on the screen (X11, the window hidden with Space); a QR code of a foreign link, a picture without one and text in the clipboard are each told. GRP-05: in a group made in the profile, the password (spaces around it taken off), the member limit (`-5` and `70000` refused, `١` and `١٢` taken), who can write and the topic lock changed, and kept after a restart; a join refused for a full group (told once, tried again after 20 s, 1 min and 3 min without a word), then for a wrong password (told once with Enter password, not tried again by itself), then made with the right one, the spaces around it taken off; a member who may not write is offered a message to the founder or a moderator. Seen: the settings a member sees were drawn clipped, and the line of the role said that a member writes where they may not: both fixed since, see the end of this row. GRP-06: service messages removed and the history cleared by the founder; the member keeps theirs, and the founder's database holds no message of the group after. Then `v0.2.98-28-g9c902f3d0` (the fixes of GRP-05, MSG-06 and the chevron of the header), the same way, in Russian and Arabic, light and dark: the dossier of a member shows who can write, the password and the limit whole, in two columns and in one, with no gap under who can join; with that dossier open, the founder let only the moderators and the founder write, then only the founder, then everyone, and the line under Your role followed each time (the words of the bar, then You write in the group); Copy Link in the menu of a note wears the icon of a link, apart from Copy Text, and put `https://example.com/Halal_(food)` in the clipboard. | No Linux desktop: X in a container without a compositor (an open menu has a black square around it), no Wayland, no scaling, no second monitor. The files of a cleared history: no file was sent in the test group. The camera (CNT-03): wave 3. |
| 0.2.99 | desktop: MSG-14 | On Linux only: `v0.2.98-49-g69daf516d` (the desktop code of this change) built in a container and used there by hand in X (Xvfb, a pointer and keys through xdotool): two test profiles, offline, with a bootstrap node of their own on 127.0.0.1; in Russian light, Arabic dark (right to left) and English dark. A contact sent a PDF, an audio file, a voice message and a text file with an Arabic name. Attachments, opened from the dossier of the person, listed them under Files, Audio and Voice, the newest first, the size, the day and the time under each in the digits of the language; the arrows moved along the tabs, mirrored in Arabic; a file opened with a click and with Enter, and Show in folder with Tab and Enter (both handed to the system, which has no program for them in the container, as its log shows); a file sent while the panel was open stood on top without opening it again, and went from it when the sender deleted it for everyone; Esc and the close button folded it back to the dossier, the focus on Attachments. In a test group, Files in its dossier opened the same panel on the files of the group, and an empty tab said so. Seen and fixed in this change: after the window was left and came back, or after a click on the title of the panel, the composer under it had the focus, and Esc did nothing. | macOS and Windows were not opened by hand: tests on macOS (ctest) and a strict build for Windows only. By hand first there: the same walk, with Finder and Explorer for Show in folder, VoiceOver and Narrator on a row. Linux: X in a container, no Linux desktop, no Wayland, no screen reader. No sound device in the container: a voice message and an audio file did not play there (the app said so, as the transcript does), so one player for the panel and the transcript is checked by tests only. |
| 0.2.99 | Android (Play 10850) | On an emulator with Android 16, the release APK of the tag (signed with the upload key): installed over 0.2.98 and started offline (the header said "no network: messages wait" and the band "No network"), then installed again and started offline, online (back online in 50 s, after Wi-Fi came up), through a change of the network and offline again; no crash, the same process throughout. A chat with the demo contact opened offline: our messages in bubbles at the end edge, theirs at the start edge, the time inside, the line under the field says the message waits. The bundle holds SplashTheme, SplashTheme.Light and SplashTheme.Dark by name (#108). | A phone: emulators only. Albums of 20, Share as one album, the microphone gesture, the return at "Unread messages" and replies and forwards on the release build: tests and the try builds of 2 December only (see MSG-15, MSG-16). |
| 0.2.99 | macOS | The zip of the tag, unpacked: started as a separate hidden copy at the login screen for 15 seconds with a home of its own, nothing loaded from outside the bundle and the system. All 66 Mach-O files arm64 with minos 11.0, `codesign --verify --deep --strict`. | Nothing used by hand: MSG-16 (a window covered whole, Cmd+H, another Space) was not run: the Mac was in use (the hand check needs the window in front and keys), see `rel099/hand-104.md`. Bubbles, MSG-14, MED-01 and the rest: ctest only (163 of 163). |
| 0.2.99 | Windows | None. The installer and the zip of the tag (strict build, 0 warnings but the two waived EOL notes) were checked without being started: the version, the commit, the release key, the calls into toxcore. | Not started: the Windows machine at hand runs a Khandaq in use. |
| 0.2.99 | Linux | The .deb and the portable folder of the tag in a clean ubuntu:24.04 container: no library missing, no undefined symbol, run offscreen for 25 seconds. By hand in X: see the rows 0.2.99 Linux and MSG-14 (master before the tag). | No Linux desktop: containers only. |
| after 0.2.99 | Android: SYS-02 | On an emulator with Android 16 (`emulator-5604`, read-only): the release build of this change (R8 as in a release, signed with the debug key of the Mac, installed with adb, so the channel is direct), a new test profile. About: Check for updates and the automatic switch, light and dark. The check after the start, 2 minutes in, met the 404 of a site without `khandaq-update.json` and About said Could not check, Try again later, nothing else; the button, once the file was on the site, fetched it, verified it with the release key through the native library and said You have the latest version (the file has no Android entry yet), and at the next start the kept file verified again. With Wi-Fi and mobile data off the button sent nothing (the log says `skipped: no network`) and About said No network, Check again when you are online. No dot on Settings, as there is no offer. Installed again over itself: the profile stayed. Seen and fixed in this change: the dot was put on the bottom navigation, which the main screen never shows; it is now on the Settings button of the header. | The window, the dot and the required screen with an offer: no signed file offers anything to Android yet, and only the release key signs one; they are covered by tests (UpdateCheckTest, UpdateDotTest). Play's flexible and immediate flows: a build Play really offers is needed (internal app sharing or a test track). Arabic and Chinese, a phone, and the battery over a day of checks. |
| after 0.2.99 | Linux: SYS-02 | In a container with no network, on X (Xvfb, openbox): the release build of this change (`UPDATE_CHECK=ON`), run as the portable folder, its manifest reader built for this run to also trust a throwaway QA key; new test profiles; a manifest offering 0.2.100 to both Linux channels, signed with that key and put in the cache as a check keeps it, the automatic check off. The window of a new version in English, light, and in Arabic, dark (mirrored): this version and the new one, What's new, More on khandaq.org, Later and Update, with the band under the network band; Later closed the window and the band and kept Later for this channel for 72 hours. Required, in Russian, light: its title, the reason and its detail, no Later; Esc left it open; Update began the download, which with no network ended in The download did not finish and Continue for now, and after it the app was used as before. | Chinese: the image has no CJK font, so every line of the app, the window too, is boxes; the strings are in the translation file. A real download, its signature check and the install (`pkexec apt-get install`, the swap of the folder): no network and no real install on this machine; test_updatecheck covers them against a local server. The window held back by a call, a voice recording or a file transfer: test_airupdateflow only. macOS and Windows by hand: see Not tested. |
| after 0.2.99 | Linux: GRP-01, members reached only through a TCP relay (toxcore) | In a container with no network, on X (Xvfb, openbox): the khandaq of the stand and two test profiles, A and B, whose private test group stayed connecting after a restart (each had saved the other without an address; a node and TCP relay of the stand on 127.0.0.1), started with one libtoxcore after another, the one each app loaded read from its `/proc/PID/maps`. The library of the 0.2.99 release (the same bytes as in its .deb and portable folder; `--binary`: WITHOUT the change): no member of the group in 150 s, and "takes no text". This change built as the Linux release image builds it (`--binary`: WITH the change): "Group 0 peer 1 joined" on both 2 s after the start. The same with the debug lines of the stand: the acknowledgement of the response went as message 2 and was taken, the invite request as 3. A on 0.2.99 and B on this change, then the other way round: joined on both 2 s after the start each time. B is the one that requests (the debug run shows it), so the old client answered the first time and requested the second. | X in a container, no Linux desktop. Two members both on 0.2.99 stay connecting until one is updated (the 0.2.99 run above). |

## Not tested

- SYS-02 on the desktop (task 15): tests on a Mac (`QT_QPA_PLATFORM=offscreen`): the shared vectors
  (test_updatepolicy), the 25 signature vectors (test_sshsig), the check against a server on 127.0.0.1 with
  manifests signed at run time by a key made for the run (test_updatecheck: 304, an older serial, another key or
  namespace, a redirect, an oversized answer, the file kept and verified again, the older manifest's highest
  version), the window offscreen (test_airupdateflow: Later, important, required, the hold during a call, a
  recording and a transfer), test_updatemanifest and test_updateplatform. The Windows build compiles in the strict
  cross build. By hand on Linux in X: see Practical testing. Not run: a copy on macOS or Windows by hand (no
  installed app is started on this Mac, and there is no Windows machine for it), a real download and install on
  any system, a copy run as an AppImage, Snap or Flatpak (offered nothing, by a rule older than this change and
  without a test of its own), and Chinese on Linux (no CJK font in the test image).
- SYS-02, the release side of the update manifest of every platform (task 15): its generator, the store answers,
  the signer's namespaces, the checksum list and the vectors ran on fake checkouts and throwaway keys on a Mac.
  The first deploys with it, on 3 December 2026 (the tag v0.2.99, then master at f541f898d): `update-store-state.py`
  against Google Play and App Store Connect (Play production 10850 completed, TestFlight 143031), `deploy-site.sh`
  with `nginx -t` on the server and the check of the site over public HTTPS after it, and a check from outside
  (`live-check.sh` of the release): both manifests verify with the release key in their namespaces, /2 offers
  Android 10850, TestFlight 143031 and 0.2.99 on the five desktop channels, and every SHA-256 in the manifests
  and in `SHA256SUMS.txt` is GitHub's digest of the asset of v0.2.99: 0 mismatches. Not run yet: a staged rollout
  below 100, a required minimum, and a manifest that names an App Store build.
- SYS-02 on Android (task 15): unit tests on the JVM (Robolectric): the shared vectors (versions, builds,
  manifests, buckets, notes, decisions, Later), the 25 signature vectors and a throwaway key of the JDK, the request
  against a server on 127.0.0.1 (the headers, 304, redirects, limits, a timeout), the check end to end (a file
  changed on the disk, an older serial, offline, a proxy without an address, a minimum from a fetch older than 7
  days, the wait after a failure across starts), the dot on Settings and Play's answer through Play Core's
  FakeAppUpdateManager. By hand on an emulator: see Practical testing. Not run: the window, the dot and the
  required screen with a real offer, right to left, Play's flexible and immediate flows with a build Play really
  offers (internal app sharing or a test track), a phone, and the battery over a day of checks.
- MSG-01 on iOS (#112): the clear screen the system's sheet of the translation stands on lets the touches through to
  the conversation, in a unit test on a simulator (where the hit of a point is asked of the window); the sheet itself
  on a phone, and how long SwiftUI takes there to tell that it went, not seen. By hand first: Translate on a
  message, the sheet closed by its cross and by a swipe, and the log scrolled at once; on an iPad too.
- MSG-02 on iOS (#118, 4 December): a group whose newest message is ours opens with no scroll and no more of the
  history loaded, stays at a search hit and at a quote tapped as it opens, and goes down to a message sent after,
  in unit tests on a simulator. By hand first: open such a group from a search hit, and tap a quote at once.
- The button down to the newest message on iOS (#118, 5 December): a log read again on its way, its rows at their
  estimated heights, ends on the newest message and stays there, in a group and with a person (the same scroll), in
  a unit test on a simulator. By hand first: the button far up in a busy group while messages come.
- The gap under the newest message as a chat opens (5 December): a person's chat on iOS opened with its 10 points
  under the newest message, Android with its padding of 8 dp; a group on iOS opened with the newest message against
  the field, and now opens with its 6 points, in a unit test on a simulator. Not seen on a phone.
- SYS-02 on iOS (task 15): unit tests on a simulator (iOS 26.5): the shared vectors (a copy in the tests, checked
  against `tools/updates/`), the 25 signature vectors and a throwaway key, the check end to end against a
  URLProtocol stub (the three headers, If-Modified-Since and 304, no redirect, the limits, a file changed on the
  disk, an older serial, offline, the wait after a failure across starts, a minimum from a fetch older than 7 days
  or ahead of the clock, the channel from the receipt), busy (a call, a recording, a file that moves), the steps of
  the window and the required screen, Update on both channels; snapshots of the window and the required screen,
  light, dark, right to left and in Arabic (`AirUpdateSnapshotTest`). Not used by hand: a copy with a channel is a
  TestFlight or App Store build, and the live file names TestFlight 143031, the build TestFlight has now, so it
  offers nothing yet; the QA command of a debug build (`khandaq://qa/update_window`) needs an open profile. Not run:
  the App Store page and the TestFlight app opening from Update, VoiceOver, an iPad, a large font, Russian and
  Chinese on the screen, and the battery over a day of checks.
- SET-05 on iOS (#108): the launch screen of Info.plist (`UILaunchScreen`: the color and the logo of the catalog,
  each with its dark variant) and its plate equal to that of the placeholder, light and dark, and the placeholder in
  the appearance of its window, in unit tests on a simulator. The launch screen itself is drawn by iOS and cached by
  it: not seen yet. By hand first, on an iPhone: a cold start from the home screen in the dark appearance and in the
  light one, with the app as the phone, dark and light; after an update over 1.4.34.
- The matrix was made on 1 December 2026 by reading the code and the texts of the three clients at `007466de`. It was
  not made by running them, so a `yes` can still hide a defect on one platform.
- Linux: the client is built and its tests run in a container. No run on a Linux desktop is recorded here yet.
- MSG-08, the plate of a pinned message (UX-1, 2 December): Android and the desktop drew a stripe at its start edge,
  which the design does not have (no coloured stripes on the start edge); iOS never drew one. Android was used on an
  emulator with Android 16, in a try build of the change, light: no stripe, the words at the padding of the plate
  (16 dp), and a tap on the plate still goes to the message. The desktop is drawn offscreen in a unit test, left to
  right and right to left: nothing but the pin before the words. Not tried: a phone, right to left and dark on
  Android, a window on a screen on macOS, Windows or Linux; Linux was not built for this change.
- MSG-13 on Android (#114): Nothing found over the empty log of a search, in unit tests on the JVM (the rule, the
  words shown and hidden, both layouts, the wiring of both chats, the four languages); not seen on a screen yet.
  By hand first: a query that finds nothing in a chat with a person and in a group, then one that finds a message,
  a message that comes in under the search, the search closed; with TalkBack.
- MSG-09 on iOS (#111): no mark on the row of a folded caption, the mark on its photo, and no row of the log behind
  the bar of the messages picked, in a group and with a person, in unit tests on a simulator; not seen on a phone yet.
  By hand first: Select in a group with a photo and its caption among the newest messages, the bar of the picked over
  the newest rows, a caption folded into an album.
- MSG-13 on iOS (#114): Nothing found at once for a query that the unloaded history does not match either, the
  history left unloaded, a match only that history holds still found by up, and an empty field that says nothing,
  in unit tests on a simulator; not seen on a phone yet. By hand first: in a long chat with a person and in a group,
  a query that finds nothing, one that finds an old message, the field wiped out, with VoiceOver.
- MSG-15 on Android: used on an emulator with Android 16, in a build of the bubbles with the rest of 0.2.99 (2
  December): ours at the end edge in our fill and theirs at the start edge, with the name and the tile of a member in
  a group; an album, a reply and a file in a bubble; the bubble under an open menu in the selected fill, above the
  dimmed chat, and white again once the menu closed; a tap on a quote lights the bubble quoted. Not tried: a phone,
  a language written from right to left, a large font.
- MSG-15 on iOS (#102): unit tests and snapshots on a simulator (iPhone 17 Pro, iOS 26.5), light, dark and right to
  left: ours at the end edge in our fill and theirs at the start edge, a run of one side, a row as tall as it is laid
  out at widths of 320, 375 and 430 points and in Select, an album, a file, a voice message, a call and a quote in a
  bubble; in Saved Messages a row kept under a line that names somebody else at the start edge, ours and a note at the
  end edge (a unit test of the screen). Not used by hand. Not tried: an iPad, VoiceOver, the phone turned, a large
  font.
- MSG-15 on the desktop: drawn offscreen on macOS, in a build of the bubbles with master: ours at the end edge and
  theirs at the start edge, light and dark; the bubble under an open menu in the selected fill and the others as
  they were; a lit quote, left to right and right to left, where the time under words that run against the
  interface takes the next line, as the design says. The whole app compiles for Windows with warnings as errors.
  Not tried: a window on a screen and a real pointer on macOS, Windows or Linux, a large font; Linux was not built
  for this change.
- MSG-15, a private message of emoji alone in the feed of a group (2 December): Android gave a private message its
  bubble only when it held words; one to three emoji alone stood large, without the bubble, the lock and the note.
  Used on an emulator with Android 16, in a build of the fix signed as a release, in a group with test identities of
  a stage: a private message of one emoji and one of three emoji from two members, and one of ours, stand in the
  private fill with the lock and the note, ours at the end edge; the same emoji to the whole group stand large
  without a bubble. The desktop and iOS already drew them so. Not tried: a phone, right to left, a large font.
- MSG-16: Android was used on an emulator with Android 16, in a release try build of 0.2.99 (2 December): in a chat
  with the network off a text waited, the photo picker covered the chat, the network came back and the answer came
  under the picker; back from the picker "Unread messages" stood over the answer with the view at the line, and a
  photo sent from the preview took the view to the end of the log. Not tried there: a locked phone. The desktop is
  seen on no screen yet. By hand first: Cmd+H, another Space and a window covered whole on macOS, minimise and the
  tray on Windows and Linux.
- MSG-16 on iOS (#104): the cases of `tools/absence` and what the app does round them, in unit tests on a simulator:
  the background, the return, the PIN lock and a stop of the app told by notifications and clocks of the test; a chat
  and a group in a window under another screen and back, the line on the screen, kept at the top of the view while
  what was missed comes, and a message of ours. Another screen over it is also a sheet at its full height on a phone
  and the dossier of a person; a part is a sheet at a smaller height, a sheet on an iPad, a popover, an alert, an
  action sheet and a menu: a chat and a group under a sheet of full height, a chat under its dossier, and a chat under
  a sheet of half the height and an action sheet, in a window; what covers and what covers a part, one by one. Not
  used by hand: no phone, no iPad, no real background, lock screen or stop of the app, no touch of a finger, no sheet
  pulled from half the height to the full one (it stays a part). By hand first: a chat in front, the phone locked for
  a minute while a contact writes, then unlocked; the same with another app in front; the profile opened over a chat
  and back; the photo picker over it, which leaves the line; the share sheet and the notification centre over it,
  which leave none.
- APP-10 on iOS (#118): the key is in the Info.plist of the app, checked by a unit test; the rate itself is not
  measured: a simulator does not show it. By hand first, on an iPhone 13 Pro or later: the arrival of a message, a
  send and a burst of joins in a group, with the frame rate of Instruments (Core Animation).
  The log of a group put on the screen once a frame (#118): fifty joins in a turn once, fifty over 300 ms once a
  frame at most, your own message and the scroll to it at once, the first list at once, in unit tests on a
  simulator.
- MED-14 on Android: unit tests on the JVM (the refusal in the four languages, the limit worked out from the cap, the sound after the files that fit, the entry of a group file written before its copy, the copy counted to the end of a file whose provider gives no size, to a group and to a person, where such a file was called empty and one whose provider gave a size not its own was not sent without a word). Not used by hand: on the emulator the system of the phone restarted twice under the load of the Mac before the app opened. By hand first: a video of 300 MB and of 500 MB from the gallery into a chat and into a group, one of 150 MB into a group (its entry at once, the bar of the copy, Cancel), a document over the limit, a file shared from another app, a restart during the copy of a group file.
- PRF-04, the state in short words (task 20, follow-up, 4 December): users found the technical words of the pill
  under the name ("Online, direct") too much for the first screen (task 19). The pill now says Online, Connecting
  (the Network screen's title, for a restricted network too) or Offline on every client, and how the node is linked
  (Direct, Via a relay, Not yet: the Network screen's Link row as it is) stands first in Details as Connection, in
  the language's direction; sign-in, which shows an ID too, has no Connection. No ellipsis in the words, as the
  design asks. Android's legacy debug button that changed the antispam at a tap (`new_nospam_button`, only in a
  debug build with trace logging, under the page) is removed: Reset link, which asks first, is the one way. Checked
  by unit tests: iOS (the words and the Connection value for the five states, the dot on the first line of a pill
  that wraps in Russian and Arabic at the largest text, sign-in without Connection, the snapshots), Android (the
  words, the Link values, Connection first, the strings in four languages, no change of the antispam outside the
  question), the desktop offscreen (the words, Connection for the five states and its direction, the element list),
  and each client's whole suite and the strict Windows build. Not used by hand on a device or a computer.
- PRF-04 on iOS (task 20): unit tests on the simulator (AirYouTests: the card's code read back by CIDetector at 2x and
  3x at level M as before, without a name and with the longest name hint, whole pixels a module and four modules of
  white round it, the symbol, the sides, the tile columns; YouScreenSnapshotTest: snapshots in light, dark, right to
  left, 320 pt, the largest text in Russian and the iPad, the order and the sizes, every element of the page before in
  its place, Reset link asked first, the tiles off before the ID, the five items of More, the code full screen with the
  brightness raised, given back in the background and on closing, the state and Network, no word cut in English,
  Russian, Arabic and Chinese at the largest text sizes), and the whole AntidoteTests suite. The UI walk of the page
  (SwipeAndLanguageUITests) was moved to the new elements but not run. Not used by hand on an iPhone or an iPad. By
  hand first: a phone's camera reading the code on the card and full screen, the brightness after Done and after Home,
  VoiceOver on the card, the pill and the tiles, More, Reset link and a contact adding the old link, the opening from
  the "you" block, an iPad for the card beside who you are. Known limit: at the very largest text size on a 320-point
  phone the first word of the card's Russian hint is wider than the card and wraps inside the word.
- PRF-04 on Android (task 20): unit tests on the JVM (AirYouScreenTest: the code read back by zxing at densities 1, 2
  and 2.625, light and dark, at level L as before, whole pixels a module and four modules of white round it, the side
  growing for the longest name hint, the full-screen side up to qr-max and its window at full brightness, the card
  upright beside who you are from 576 dp and in the phone order under it, left to right and right to left, the tiles
  four, two or one a row with no word broken in English, Russian, Arabic and Chinese at font scales 1, 1.3 and 2 on
  320, 360 and 412 dp, every element of the page before in its place, Reset link asked first and naming the old ID,
  the tiles off before the ID, the five items of More on this tab only, the state in the words of the Network screen),
  Robolectric renders of the page (not a device), and the whole suite. Not used by hand: not run on the emulator or a
  phone. By hand first: a phone's camera reading the code on the card and full screen, the brightness coming back
  after Close and after Home, TalkBack on the card and the tiles, More, Reset link and a contact adding the old link,
  a tablet or a phone on its side for the card beside who you are.
- PRF-04 on the desktop (task 20): unit tests offscreen (test_airyoupage: the order and the sizes, the card beside who
  you are from 576 of room and under the tiles below it, the code at qr-compact read back by quirc at device pixel
  ratios 1 and 2 without a name and with the longest name hint, whole pixels a module and four modules of white round
  it, every element in its place, Reset link asked first in the danger colours, the tiles off before the ID, the five
  items of More, the code full screen, the state under the name and its dot, no word cut in English, Russian, Arabic
  and Chinese down to 360 px), and the whole suite. Not used by hand on macOS, Windows or Linux. By hand first: a
  phone's camera reading the code on the page at 100 % and 200 %, More and the tiles with the keyboard, a screen
  reader on the card and the tiles, Reset link and a contact adding the old link.
- MED-14 on the desktop: unit tests offscreen (the refusal in the four languages with a name that holds "%2", the limit
  worked out from the cap, Send again on a file grown over the limit, to a person and in a group), and the whole suite.
  Not used by hand on macOS, Windows or Linux. By hand first: a file of 300 MB by the paperclip, by drag and drop and by
  paste into a chat and into a group, a forward of one, and Send again on a file that grew, to a person and in a group.
- MED-14 on iOS: unit tests on the simulator (the refusal in the four languages with a name that holds "%@", the
  limit worked out from the cap and objcTox's cap read from its sources, why a video was not sent, what the library did
  not give, the bar over the presets). Not used by hand: no video of 300 or 500 MB in the simulator's library. By hand
  first: such videos from the library, the camera and Files into a chat and into a group, one in iCloud with the network
  off, several chosen with one of them not taken, a file over 200 MB into a group by File and by a share.
- MED-16 on Android (task 14, part 2): unit tests on the JVM, the numbers of `tools/large-files` and the words in the
  four languages. Not used by hand. By hand first: files of 300 MB, 1 GB, 2 GiB and 2 GiB and a byte to a person on
  0.2.99 and on this build, from the gallery and from Files; a small data partition; a cancel of a file of 300 MB by a
  person on this build, which must not say their limit. In a group, once v2 sending is on: a file of 300 MB and of
  2 GiB from that build to this one (a tap, the hash, a restart halfway) and to 0.2.99 (the notice shown there, hidden
  here), and with no room on the member. On this build: a file of 300 MB into a group refused with the words of MED-14;
  a file of 200 MB over a link that loses chunks, which needs more than 24 requests in all and comes whole; the line
  under a file of 300 MB under way, to a person and in a group, in the four languages, before and after a pause, and
  with the network of its sender cut for a minute while it is on screen. A file of 1 GB to a person and in a group,
  in and out, with the screen off and battery saving on: it goes on, `dumpsys power` shows `khandaq:file_transfer`
  while it moves and not 20 s after, and `dumpsys batterystats` over the file. Once v2 sending is on: 500 MB and
  500 MB + 1 to a group from the gallery, the preview, File and a share, one file and with others; the time on the
  sheet against a stopwatch, direct and over a relay; Send in a personal chat with its caption, its list without
  groups and Khandaq Community, and Back on each sheet (a share closes, nothing sent). In Saved Messages: a video of
  2 GiB from the gallery and from Files, and Forward to it of a file of 1 GB of a person and of a group, with a text:
  no ANR, the line after 1 s, the entry once the copy is complete, the text after the file, and the line of a failure
  with the file taken away during the copy.
- MED-16 on the desktop (task 14, part 2): unit tests offscreen (the numbers of `tools/large-files`, the cancel that
  is an earlier Android's limit, the words in the four languages, Send again of a file of 300 MB refused in a group),
  and the whole suite. Not used by hand on macOS, Windows or Linux. By hand first: a file of 300 MB, 1 GB, 2 GiB and
  2 GiB and a byte to a person on this build, on 0.2.99 and on Android 0.2.99 (its limit said once, within 10 s, and
  not for a cancel by the person); one from a client of Tox over 2 GiB; Accept with less room than the file needs, by
  a tap and by itself, and a disk filled while a file comes; a file of 300 MB into a group refused with "200 MB".
- MED-18 on Android (inbox #106, task 14): JVM unit tests (a file stopped here comes only on a tap again, by its
  name and size and by the mode alone; one of ours is never stopped as a member's; its part and its map of chunks go;
  the entry and its callbacks). Not used by hand. By hand first, in a group with another phone: under Never a file
  of 150 MB waits with Accept and Decline; Decline, then the sender's chunks go on and nothing is written; Download
  again, which completes; Cancel at half way, the app closed and opened again, nothing more comes, Download again
  goes on; a cell of an album stopped, then tapped.
- MED-11 on the desktop, the cache (task 14): unit tests offscreen (the held files by path and size, the move from
  the cache whole and only where nothing is) and the whole suite. Not used by hand. By hand first: in Khandaq
  Community a photo and a file of 150 MB from a phone: the cache holds them, the memory of the app does not grow by
  their size, Show moves each to the group's folder; a restart empties the cache and the entry waits for Accept;
  leaving the group empties its files.
- MED-11 on iOS, a file of Khandaq Community still coming (task 24): unit tests on simulator 24E578AA (the hold of
  one under way and of one whose bytes are gone, its entry with the bar and Cancel, Download again of one that
  stopped asking its sender, on the screen of the group). Not used by hand: test profiles never join Khandaq
  Community. By hand first, in Khandaq Community: a video of 150 MB from a computer shows its bar and Cancel while it
  comes, then Show; one whose sender went away offers Download again.
- MED-17 and MED-18 on the desktop (inbox #106, task 14): unit tests offscreen (the cases of a computer in
  `autoDownload`, the entry of a group file that waits, comes and stopped, the rule, the stop and the fetch in the
  core) and the whole suite. Not used by hand on macOS, Windows or Linux. By hand first, in a group with a phone and
  a desktop of this build: under Never a photo waits with Accept and its size and nothing is written until the tap; a
  file of 250 MB under Small 200 MB waits; Decline, then Download again; Cancel at half way, then Download again,
  which completes; the same after a restart of the receiver while the sender keeps the file, and after the sender
  quit (it fails, Download again stays); a voice note under Never comes.
- MED-18 between two people on Android (inbox #106, task 14, section 10): JVM unit tests (packet 164, the sender's
  rule and budget against the vectors, the asks of the asker, what the sender offers again on an in-memory store, and
  where the ask and its answer are wired). Not used by hand. By hand first, with two phones of this build: decline a
  file of 100 MB, then Download again: it comes into the same entry; cancel one at half way, then Download again: it
  goes on from there; the sender cancels its own, deletes its message or the copy goes: the entry says after 30 s
  that it did not come; the sender offline at the tap: the ask goes when they are back; with an old build on the
  sender's side: the note after 30 s.
- MED-18 between two people on the desktop (inbox #106, task 14, section 10): unit tests offscreen (packet 164, the
  sender's rule and budget against the vectors, the asks of the asker, Download again on a person's file that stopped)
  and the whole suite. Not used by hand. By hand first, with two desktops of this build: decline a file of 100 MB,
  then Download again: it comes into the same entry; cancel one at half way, then Download again: it goes on from
  there; the sender cancels its own, deletes its message or changes the file: Download again says after 30 s that it
  did not come; the sender offline at the tap: the ask goes when they are back; nine asks in a row: the ninth is
  not answered (each of another file); the same with an old build on the sender's side: the note after 30 s.
- MSG-05 and MSG-24, files in Saved Messages on the desktop (G6, task 14, part 2): unit tests offscreen (schema 19,
  the notes of files in the database and the log after a restart, their copies deleted with them and moved with the
  folder, the whole copy beside a file of its name, the folder that goes with the profile, a forward of a file and
  an album taken as copies with the caption after them and one over the cap refused) and the whole suite. Not used by
  hand on macOS, Windows or Linux. By hand first: in Saved Messages the paperclip, a drop, a paste and a voice note
  each keep a file; three photos go as one album with its caption; Forward of a video of 1 GB to Saved Messages says
  "Saving to Saved Messages" and the note comes once its copy is whole; the original moved away, the note still
  opens; Delete takes the copy; the profile renamed, the notes still open; the profile deleted at sign-in, its folder
  goes.
- MED-17 and MED-18 on iOS (inbox #106, task 14): unit tests on the simulator (the cases of a phone in
  `autoDownload`; a file of a member left to a tap keeps nothing, the fetch asks for the whole file with a count of 0
  and takes the chunks of its sender alone, Cancel drops what came and the chunks after it). Not used by hand. By hand
  first, in a group with a desktop: under Never a photo waits with Accept and its size; Decline, then Download again;
  Cancel at half way, the app closed and opened again, nothing more comes, Download again completes; under Wi-Fi only
  on mobile data a voice note comes and a photo waits.
- MED-16, v2 taken on the desktop (task 14, part 2): unit tests offscreen (a file of v2 checked whole by its hash and
  given up when it is not that file, its chunks of v1 not taken, its notice named; a file of more than one packet
  handed over by its path, moved where it goes or deleted; the notice rule and its book, after a restart too) and
  the whole suite. Not used by hand. By hand first, with an Android of this build that sends v2 (its switch on in a
  test build) and an older desktop in the group: a file of 300 MB comes whole and opens, the memory of the app does
  not grow by its size, the notice shows on the older desktop and not here; a member's file of 300 MB under Never
  waits with Accept and its size, and comes on the tap.
- MED-16, Khandaq Community over 200 MiB on a tap on the desktop (task 14, part 2): unit tests offscreen (a file of a
  member up to 200 MiB held, one over it left to a tap; a tap on one of 200 MiB and one byte fetches it in v2; a file a
  tap asked for of which nothing came, and only such a one, says its sender did not send it) and the whole suite. Not
  used by hand. By hand first, in Khandaq Community with an Android of this build that sends v2: a file of 300 MB of
  another member waits with Accept and its size, nothing of it on the disk, and comes on the tap into the group's
  folder; a file of 150 MB still says Show; Accept on a file whose sender left the group says, a minute or two later,
  "%1 did not send it again. It may no longer be on their device." with their name.
- MED-18 between two people on iOS (inbox #106, task 14, section 10): unit tests on simulator 24E578AA (packet 164,
  the sender's rule and budget against the vectors, the asks of the asker, the words of an entry no offer answered).
  Not used by hand. By hand first, with two phones of this build: decline a file of 100 MB, then Download again: it
  comes into the same entry; cancel one at half way, then Download again; the sender cancels its own, deletes its
  message or the copy goes: the entry says after 30 s that it did not come; the sender offline at the tap: the ask
  goes when they are back; a blocked person's ask is not answered; with an old build on the sender's side: the note
  after 30 s.
- MED-16, the window of requests and the time left on the desktop (task 14, part 2): unit tests offscreen (24
  requests in 10 minutes, the 25th refused, a new chunk starting the window again; the pass of a file, its time left
  from 3 s and under 1 kB/s none; an entry drawn at most twice a second and by its clock only on screen; the line and
  the words of a time left in four languages) and the whole suite. Not used by hand. By hand first: a file of 300 MB
  from an Android of this build says what is left, then from 3 s its speed and time left; with the network cut, its
  speed falls and its time left goes within half a minute; scrolled off screen and back, it is drawn again at once.
- MED-16, the question before a long send on the desktop (task 14, part 2): unit tests offscreen (the plan of a
  send by the files that go; the question over a group with sparse files of 600 MB: its words and time, Send, Send in
  a personal chat and Cancel, nothing over the group's cap and nothing up to 500 MB, no personal chat for a file one
  does not take; the time as an estimate and past a day; a picker of one chat; a personal send only to a friend not
  blocked) and the whole suite. Not used by hand: it asks nothing while v2 sending is off. By hand once it is on: a
  file of 600 MB to a group asks with its time; Send in a personal chat lists people only, and the file goes to the
  one chosen with the caption, and their chat opens; a person blocked while the list is open gets nothing, and the
  window says so.
- MED-16, the v2 sender on the desktop behind its switch (task 14, part 2): unit tests offscreen (nothing over 200 MiB
  leaves with the switch off, by a Send, an album, Send again or the history; with it on, in the test's own core, a
  sparse file of 200 MiB and one byte read for its hash, its BEGIN of v2 byte for byte, chunks of v2, none built
  without the hashes, a cancel while it is read; a gate of before dropping every packet of it; the first BEGIN, then
  the notice as an ordinary text, then no second notice; one noticed in a run before noticed no more; one of the
  history read again; a REQUEST only of the version of its file) and the whole suite. Not used by hand: the switch is
  off. By hand once it is on: a file of 300 MB from this desktop to a group with an Android of this build and an older
  desktop: the Android takes it on a tap and it opens; the older desktop shows the notice and keeps nothing of the
  file; this desktop shows no notice of its own, also after history sync; Send again after a restart sends no second
  notice.
- MSG-05, Saved Messages copies off the main thread on iOS (task 14, part 2): unit tests on simulator 24E578AA (the steps
  of a send in their order, the copies off the main thread and the rows on it, a file ours to give away moved and one
  chosen kept, a copy that fails counted and nothing left of it, "Saving to Saved Messages" once for a slow send and
  never for a quick one, a shared file read as a stream whole or not at all). Not used by hand. By hand first, on a
  phone in Saved Messages: a video of 1 GB from Photos with a caption: the screen goes on at once, "Saving to Saved
  Messages" shows, then the video and its caption after it; a voice note; a file from Files; a forward of a file, a
  text and an album, in that order; a file shared from another app.
- MED-16, the cap of a person's file on iOS (task 14, part 1): unit tests on simulator 24E578AA (sparse files of 2 GiB
  and 2 GiB and one byte: the words, the core's refusal before the offer with the file left where it was, the offer
  of one of exactly the cap; the rule of the cap). Not used by hand. By hand first: a file of 2.2 GB from Files to a
  person says it is too large, named, with its size and the limit, and nothing goes; one of 1.9 GB goes; a share of
  the 2.2 GB one to a person says so too. An offer over the cap cannot be made by hand: every client caps its sends.
- MED-16, v2 taken on iOS (task 14, part 2): unit tests on simulator 24E578AA (a file of 200 MiB and one byte in chunks
  of v2 arriving whole when its hash is the one its BEGIN named, its notice told, a chunk of v1 under its id not taken;
  one that is not that file dropped with nothing under a name; a BEGIN of v2 of 200 MiB opening nothing; the notice
  rule and its book, after a restart too). Not used by hand. By hand first, with an Android of this build that sends v2
  (its switch on in a test build) and an older iPhone in the group: a file of 300 MB waits for a tap here, comes whole
  on it and opens; the notice shows on the older iPhone and not here.
- MED-16, Khandaq Community over 200 MiB on a tap on iOS (task 14, part 2): unit tests on simulator 24E578AA (the rule
  of the core under every choice and network, held up to 200 MiB and a tap over it; the entry of one over it Accept and
  its size, never held; a file of 201 MiB a tap fetched kept out of the room of the files that wait, and in the backup,
  while the oldest held one goes). Not used by hand. By hand first, in Khandaq Community with an Android of this build
  that sends v2: a file of 300 MB of another member waits with Accept and its size, nothing of it on the disk, and
  comes on the tap and opens; a file of 150 MB still says Show.
- MED-16, a group file a tap asked for that came to nothing on Android (task 14, part 2): JVM unit tests (the rule:
  only one a tap asked for with nothing here; asked again, nothing said) and of where the app gives a file up, asks for
  it and draws its entry. Not used by hand. By hand first, in a group with an iPhone of this build: a file of a member
  who then leaves the group, under Never: Accept, and a minute later the entry says "<name> did not send it again. It
  may no longer be on their device." with Download again; Download again once they are back brings it.
- MED-16, the window of requests and the time left on iOS (task 14, part 2): unit tests on simulator 24E578AA (a file
  that makes progress asking far more than 24 times; the window at its edge; the pass, the redraw and the words in
  every language; the line drawn by its bytes and its clock, never off screen; an entry running its clock only while
  the table shows it). Not used by hand. By hand first: a file of 1 GB from a person and in a group, the phone on
  Wi-Fi: after 3 s the entry says what moved, the speed and the time left, which change no more than twice a second;
  with the network off, the speed falls and the time left goes within seconds; scrolled away and back, it is drawn at
  once; a file of a group relayed for an hour, with losses, still comes whole.
- MED-16, the question before a long send on iOS (task 14, part 2): unit tests on simulator 24E578AA (the plan: over the
  group's cap and of no size left out, many files of 500 MB asking nothing, one a personal chat does not take; the
  question with its name, size and time, past a day, in another language; its actions; a person blocked here or no
  friend getting nothing; a picker of one chat moving its mark; a file picked in a group asking only over what the
  group takes, with the cap given). Not used by hand: nothing asks while v2 sending is off. By hand first, once the
  switch is on in a test build: a file of 600 MB from File in a group asks with its time; Send sends it once; Send in
  a personal chat opens a list of people only and sends it there, then opens that chat; to a contact blocked here it
  says so and sends nothing; Cancel sends nothing; a file of 400 MB asks nothing.
- MED-16, the v2 sender on iOS behind its switch (task 14, part 2): unit tests on simulator 24E578AA (the version by size
  and switch; nothing over 200 MiB leaving with it off; with it on, in the test's own transfer, a sparse file of 200 MiB
  and one byte read for its hash, its BEGIN byte for byte, the notice after it and before the members are told, its
  chunks of v2 to the last; a REQUEST of v1 for it not answered and one of v2 answered in v2; no second notice for a
  file whose notice went, no BEGIN without words for the notice; a file read for its hash stopping when cancelled; one
  of v2 a member asks for after a restart read again for its hash; the notices that went kept across a restart,
  hashed, the newest 512; the notice in every language). Not used by hand: the switch is off. By hand first, with the
  switch on in a test build, in a group with an Android and a desktop of this build and an older iPhone: a file of 300
  MB from File goes, comes whole on the others, the notice shows on the older iPhone only, and Send again after a
  restart sends no second notice.
- MED-16, a group file a tap asked for that came to nothing on iOS (task 14, part 2): unit tests on simulator 24E578AA
  (a tap fetch its sender never answers saying so before its entry is told it was dropped; one that came in part, and
  one that came by itself, saying nothing of the kind). The entry's words with the member's name are not under a unit
  test of the screen. By hand first, in a group with an Android of this build: a file of a member who then leaves the
  group, under Never: Accept, and a minute later the entry says "<name> did not send it again. It may no longer be on
  their device." with Download again; Download again once they are back brings it.
- MED-17 on Android (task 14, part 2): JVM unit tests of the cases of a phone in `autoDownload` and of where each path
  asks the rule. Not used by hand. By hand first, under Never and under Wi-Fi only on mobile data: a voice note of a
  person and of a group comes by itself; a sound of 1 MB that is not a voice note, and a file named as a voice note of
  5 MB, wait for a tap; in Khandaq Community a voice note of another member waits for a tap. Under Always: a group
  file of 150 MB comes by itself.
- MSG-18: written for Android and the desktop, seen on no screen yet. By hand first: from each client, a reply to a
  member, to us, to a member without a name and to a message whose author nobody confirmed, read on the others; a
  reply kept by 0.2.98 with "Unknown"; a contact with an alias; a member who calls themselves "You".
- MSG-18 on iOS (#115): the heads of `tools/replies` on rows as objcTox keeps them, in unit tests on a simulator; no
  screen and no second device yet. The name over a quote is in the tone of the person it names, "You" in ours
  (MSG-15), in a unit test of the screen. A quote says its author anew on the screens of a person and of a group in
  unit tests (a group draws its table again on any change of its messages, as before); a reply that did not go comes
  back to the field by the same rule, in a unit test of the screen, not through its sheet. By hand first: the cases
  above, from iOS to Android and the desktop and back.
- MSG-26 on iOS (#141): the list of chats and the preview of a long press name a voice note, a photo and a video by
  what they are, in unit tests on a simulator; no screen yet. By hand first: a voice note from Android, iOS and the
  desktop, to a person and in a group, as the last message of the list, in each language.
- MSG-27 on iOS (task 24): unit tests on simulator 24E578AA (Edit in the menu of a photo and of an album of ours in a
  group and with a person, none on someone else's, on a caption still waiting for its id or past 48 hours; the field
  takes the caption and Save sends its edit; saved empty it goes for everyone; "edited" by the time of the photo) and
  pictures of the group's screen drawn on the simulator: the menu of the photo with Edit, the caption under
  "Editing", the caption edited. Not used by hand on a device. By hand first: a photo with a caption to a person and
  to a group, its caption edited and then cleared, seen on an Android and a desktop of this build and of 0.2.100.
- MSG-27 on Android (task 24): JVM unit tests (the caption of ours the menu edits and none other, a caption's edit
  saved empty and the button that saves it, the menu, Edit and the removal wired in the sources, "edited" shown and
  hidden, every row of a file with "edited" before its time) and the whole suite. By hand first: a photo with a
  caption to a person and to a group, its caption edited and then cleared, on a phone and seen on an iPhone and a
  desktop of this build and of 0.2.100.
- MSG-27 on the desktop (task 24): unit tests offscreen on macOS (the menu's Edit of a picture whose caption may
  change; in Saved Messages the menu of an album and of a photo with Edit, the caption edited and "edited" by the
  album's time; a caption saved empty deleted for everyone, nothing when it may no longer change, a text saved empty
  keeping its editor) and the whole suite (204 of 204). Pictures drawn offscreen: the album, its menu with Edit, the
  caption under "Editing", the album "edited". Not used by hand on macOS, Windows or Linux, and not in a chat with a
  person or a group. By hand first: a photo and an album with captions to a person and to a group, each caption
  edited and then cleared, seen on an Android and an iPhone of this build and of 0.2.100.
- MED-20 on the desktop (task 24): unit tests offscreen on macOS (the vectors of a file's kind and of why it
  stopped; the words in a person's chat and in a group; a video of a member in its box while it waits, comes and
  stopped, a file as its line, a held file of Khandaq Community in its box; a reply to a photo not here yet quotes
  its caption) and the whole suite. Pictures drawn offscreen (KHANDAQ_CAPTION_SHOTS): the box of a video waiting,
  coming and stopped. Not used by hand on macOS, Windows or Linux; not seen with a real phone sending. By hand
  first: in a group, a video of 150 MB from a phone, then its sender going away, on a computer of this build.
- MED-21 on the desktop (task 24, D1): unit tests offscreen on macOS (the vectors beginTail, beginTailWrite,
  posterChecks and beginTailRead; the tail of a photo and of a video held upright made from their pictures; a photo of
  ours queued after its tail with its BEGIN carrying it and a file at once without one; a tail of theirs kept by its id
  and one on a file of another kind not; the box drawing the shape, the poster and the length, and none of the poster
  before Show in Khandaq Community). Pictures drawn offscreen (KHANDAQ_CAPTION_SHOTS). Not sent to a phone or from one;
  not used by hand. By hand first: a video of 150 MB from a computer of this build to a group, seen on a computer of
  this build and on one of 0.2.100 (which gets the file as before).
- MED-20 on iOS (task 24): unit tests in the simulator (the vectors of a file's kind and of why it stopped; a video
  of a member on its way in its box with its caption, a file as its line; the words of why by the first that
  holds; a file of Khandaq Community that stopped asked for again) with the classes of captions and emoji (146
  tests). Pictures from the simulator (TEST_RUNNER_CAPTION_SHOTS): a video of a member coming and stopped. Not
  used on an iPhone; not seen with a real computer sending. By hand first: in a group, a video of 150 MB from a
  computer while it waits for a tap, comes and stops as its sender goes away, then Khandaq closed and opened.
- MSG-19: written for Android and the desktop. The desktop transcript was drawn offscreen on macOS, light and dark:
  Saved Messages with forwards of two people and one of ours, and a group with a forward of a member nobody
  confirmed (`forwardScreenshots`). No window on a screen, no Windows or Linux build and no phone yet. By hand
  first: from each client, a forward of a contact with an alias, of a member, of a member nobody confirmed and of
  our own message, to a person and to Saved Messages, read on the others; a forward kept by 0.2.98 with "You" or
  "Unknown".
- MSG-19 on iOS (#113): the reads and writes of `tools/forwards` and what a forward hands the core and keeps in Saved
  Messages, in unit tests on a simulator; no screen yet. A row of Saved Messages with a header shows its line and
  stands on the side of whom it names, in a unit test of the screen on a simulator (MSG-15): not seen by hand, nor on
  an iPad, with VoiceOver or with the phone turned. The preview of a long press shows the header of every entry as it
  came, that of an author nobody confirmed too: it does not draw the line by the rule of the conversation. By hand
  first: a forward of a contact, a member, a member nobody confirmed and of ours, to a person, a group and Saved
  Messages, read on Android and the desktop; a header with spaces of another kind round the name; an old forward of
  ours with "You".
- MSG-24 and MSG-05 on the desktop (#122): the shared cases, and widget tests offscreen of the picker (clicks, keys, the 21st chat, a search, rows that keep their place) and of Forward on an album; a forward to several chats goes through the send path of each chat in a unit test with a fake one. Not used by hand yet: a forward to a person, a group and Saved Messages at once on each system, a read-only group dimmed, the toast in Arabic, a screen reader.
- MSG-25 on Android (#123): the shared cases; Robolectric tests of the two message lists left in the middle, another
  chat opened and the first opened again (the same message at the same offset, 1:1 and a group), of a place whose
  message went, of one older than every message left, of a search or the files alone that write none, of a chat gone
  that keeps none, of the store across a restart, of the count of the button down until the messages are seen, of
  the button hidden in Select, a search and the files alone, and of a message sent from above the end (1:1 and a
  group) that puts the log at its end.
  Not used by hand yet: a phone restarted, the app back from the background, a long chat, Arabic, TalkBack.
- MSG-25 on the desktop (#123): the shared cases; the store keeps a place across a restart and lets it go with its
  chat; widget tests offscreen of a transcript left above its end and made again (the same entry at the same offset),
  of a place whose message went, and of the button down with the count of messages that came below; on a history of
  10 000 messages a place 5 000 back is found by its time with nothing loaded, as are two messages of the same time,
  apart, every time. Not used by hand yet: a restart of the app, a window minimised and back, Saved Messages, a group,
  a long chat opened far back, Arabic, a screen reader.
- MSG-24 and MSG-05 on Android (#122): the shared cases, and JVM unit tests of the picker's rows and marks (the order,
  a read-only group dimmed, the 21st chat, a search, a chat that goes), of what Forward takes from a chat (texts,
  locations, a file here; a file not here stops it; a call's line is left out) and of a forward to several chats
  through a send path that records what each is handed. The sheet itself was drawn on no screen (the unit tests have
  no app resources). Not used by hand yet: a forward of a text, a file, a voice note and an album to a person, a group
  and Saved Messages at once; a read-only group dimmed; a share of photos from the gallery to several chats; the
  toast in Arabic; TalkBack.
- MSG-24 and MSG-05 on iOS (#122): the shared cases, and unit tests on a simulator of what the picker lists from a
  profile (the order, a read-only group dimmed, a contact without a conversation, presence that moves nothing), of the
  marks (the 21st chat, a search, a chat that goes), of Send through a core that records what each chat is handed (a
  group, a person and Saved Messages, the comment first, two messages as two), of a group that refuses its part and is
  named, and of Forward in the Select bar of a group. A file is still copied once for each chat it goes to (sendFile
  moves its copy). Not used by hand yet, nor drawn in a snapshot: the sheet in light, dark and Arabic, VoiceOver, a
  forward of a file, a voice note and an album to several chats at once, a share from another app to several chats.
- MSG-20: written for Android, the desktop and iOS (#109, unit tests on a simulator), seen on no screen yet. By hand first: a reply to a photo with a caption
  from each client, read on the others; the tap on that quote, and on one made before; an album; a photo not here yet.
- MSG-23 and GRP-15 on iOS (task 19 B): unit tests on the simulator (the vectors, objcTox writing the marks from a
  reaction and a group text, a blocked member, the store over a restart, a group of 10 000 messages, seen, the buttons)
  and pictures of the iPhone row, the iPad row and the buttons in light and dark, left to right and right to left; no
  phone, no iPad, no second device. Not covered by a test: a reaction from a person (the code beside the group's), and
  the jump and the light in a real conversation. By hand first: a reaction from another phone to an old message of
  ours while the app is closed, then the app started; a mention by key and one by name only; a reply to us; the buttons
  in a group with many unread messages, an album and a caption among the targets; Mark all as read; a member blocked;
  the app in the background with the chat open; Select.
- MSG-23 and GRP-15 on the desktop (task 19 B): unit and widget tests on macOS, offscreen, in light and dark, left to
  right and right to left (`rowScreenshots`, `screenshots` of `chatbadgejump_test`), and a strict Windows build; no
  window on a screen, no Linux build and no second device yet. By hand first: a reaction from a phone to an old message
  of ours while the desktop is closed, then the desktop started; a mention by key and one by name only; a reply to us;
  the `@` and reaction buttons in a group with many unread messages; Mark all as read; a window covered or minimized;
  a rejoin of a group, then a mention of the old key; an edit that adds a mention to a message read and to one unread.
- MSG-23 and GRP-15 on Android (task 19 B): JVM tests (the shared vectors through the hooks the app calls, the table on
  a real SQLite file and back after a restart, the seen rule on a laid-out list, the buttons) and Robolectric renders
  with native graphics of the row and the buttons, light and dark, left to right and right to left: not a device. No
  emulator and no phone yet. By hand first: a reaction from another device to an old message of ours while the phone
  is off, then the phone on; a mention by key and one by name only; a reply to us; the `@` and reaction buttons in a
  group with many unread messages, and their long press; Select; a search in the chat; a backup restored.
- CNT-08 on Android (#115): a member without a name, or with a name of digits only such as "12345", is named by the
  label of their key ("Member #A1B2C3") over their messages, as the list of chats and the notification name them; it
  said "A member" there. A unit test, no screen yet. By hand first: a message of such a member in the chat, in the
  list and in the notification, and a private message of ours to them.
- CNT-11 on iOS (#141): the card of a request from a member of a group and its notification name the member by the
  name known now, else by the label of their key, in unit tests on a simulator; no screen yet. By hand first: an
  offer from a member who has just joined, before toxcore tells their name, then the card once they wrote.
- MED-01 and MED-03 (#107): a click on a photo, a video or a cell of an album was used with a pointer on Linux (X in a
  container, light and dark, left to right and right to left). macOS and Windows: tests and builds, no pointer yet.
- Albums of up to 20 on the desktop (MED-01, task 14): unit and widget tests offscreen, 2, 10, 15 and 20 items, mixed,
  in a chat and in a group, the shared vectors. Not used by hand yet: an album of 20 between a phone and the desktop
  over a real network, Send again of one item of a group, Save in the viewer with a pointer on each system. The mark
  and the length of a video in the viewer: a widget test offscreen (the marks over the picture, its length in the words
  of its cell, none over a photo); not looked at by hand yet on each system, in Arabic and at a zoom.
- Albums by the shapes of their pictures on the desktop (MED-15, task 14 part 2): unit tests of the shared vectors and
  widget tests offscreen, a grid that waits for its last picture and one in a chat. Not used by hand yet: photos of
  phones with an EXIF turn, a video turned by its header, the same album on a phone beside the desktop.
- Albums by the shapes of their pictures on Android (MED-15, task 14 part 2): JVM unit tests of the shared vectors,
  Robolectric tests of the shape of a photo with an EXIF turn and of a video turned by its header. Not used by hand
  yet: an album of phone photos and videos in a chat, the same album beside the desktop, Arabic (mirrored).
- Albums of up to 20 on iOS (MED-01, task 14): unit tests, the shared vectors and snapshots on a simulator: 2 to 20
  items, both widths and both directions, sending, coming and not sent, the menu and the viewer's Send again, Share
  through the preview, Retry of a video under its id. Not used by hand yet: a pick of 20 on a phone, an album of 20
  between a phone and the desktop over a real network, Send again over a network that drops, VoiceOver on a device.
- Albums by the shapes of their pictures on iOS (MED-15, task 14 part 2): unit tests of the shared vectors, of the
  grid that waits for the last shape and of the shapes read from the files of an album in a chat and in a group, a
  snapshot of five shapes from the left and from the right. Not used by hand yet: phone photos with an EXIF turn, a
  video turned by its header, the same album beside Android and the desktop.
- Albums of up to 20 on Android (MED-01, task 14): JVM unit tests and the shared vectors only. Not used by hand yet: a
  pick of 20 and the refusal of the 21st, the counter, an album of 15 and of 20 drawn in a chat and in a group, from
  the desktop, the progress of the album and Send again from its menu over a network that drops, a share of 20 from the
  gallery, TalkBack by ear. Save to the phone of one item from the viewer: unit tests of the More button (its items, a
  tap) and that it takes the path of Save all; not used by hand yet on Android 9 (the folder of old) and on 14
  (MediaStore), nor found in the gallery after it. Of one photo or video of no album: unit tests of the row found by
  the id and the chat its opener gives, in a chat and in a group, and of every opener giving them; not used by hand yet.
  Save of a file of ours: unit tests of a plain copy and of a file sent by the Storage Access Framework into the
  gallery, of a file gone (deleted, an empty copy still being made, a content URI gone) said as gone with nothing put
  into the gallery, of no read on the main thread, and of every Save taking ours; the encrypted store only in the
  source (its native library is not in unit tests); not used by hand yet, nor a file of ours seen in the gallery.
- Albums of up to 20 on iOS (MED-01, task 14): unit tests and the shared vectors on a simulator. Not used by hand yet: a
  pick of 20 and the refusal of the 21st on a phone, an album of 15 and of 20 drawn in a chat and in a group, from
  Android and the desktop, the notification of an album of 20.
- Albums on iOS (MED-01): unit tests, the shared vectors and snapshots on a simulator. Not used by hand: two phones, a
  real network, the order by drag, Save all, the choice of where to forward, VoiceOver by ear.
- NOT-04 (#510): used by hand with the release build on emulators. Android 16 (API 36): two chats in a row, a call
  over one, two and three unread messages with the screen off, a call with the full screen denied, the summary taken
  away with the last notification, a chat set to No sound. Android 13 (API 33): with the screen off a call wakes it
  and shows full screen; with the screen on it shows as a call with Decline and Answer, a video call with Video. Not
  tried: a phone (vibration was not felt, no shade of a phone maker). The buttons of a call are drawn in the language
  of the phone, not in that of the app.
- NOT-04, the relay (#516): a plain wake, which the FCM SDK draws itself while the app is not running, carries one
  tag, `khandaq_wake`. On Android 16 (API 36) a test app drew notifications as the SDK does. Two with tags of their
  own, 50 s apart: grouped, the second silent. One tag twice, 50 s apart: the second took the place of the first and
  sounded, at the lower volume Android 16 gives a second alert within its cooldown. Not tried: a wake of the relay to
  Khandaq stopped on a device.
- GRP-05, the line of your role (2 December): under "Your role" in the dossier, a member of a group where only the
  moderators and the founder write, or only the founder, read "You write in the group" on all three clients, while
  the bar in place of the field said the opposite. Android says the words of that bar there now. Used on an emulator
  with Android 16 (API 36), with a release try build of 0.2.99 and this change, in a test group whose founder was a
  test peer run on the Mac: with the dossier open, the founder let only themselves write, then the moderators, then
  everyone, and the line followed each time; the build before it said "You write in the group" in both cases of
  reading only. Not tried: a language other than English (the words are those of the bar, in every language it
  has). The desktop says the same since the fixes of its dossier: used on Linux in Russian and Arabic, see the row
  0.2.99 Linux.
- GRP-05 on iOS, the line of your role (2 December): the same words, from the bar in place of the field
  (`AirGroupComposeRight.readOnlyText`), in unit tests on a simulator: the line in English, Russian, Arabic and Chinese
  for each role and each of who writes, and the dossier of a group drawn with each; in an open dossier, who writes
  changed as objcTox stores it, which the line and the heading of the members follow within three seconds. Not used
  by hand. By hand first: a member's dossier open in a test group as the founder lets only themselves write, then the
  moderators, then everyone.
- GRP-11 (#105): Android was used on an emulator with Android 16 (API 36), in a release try build of 0.2.99 with
  this change (2 December), in a group open by invitation only, with six test peers run on the Mac: the header said
  "7 members, 6 online now"; a peer whose client stopped without a word to the group (g7 of MEMBERS.md) left the
  count of those online in 14 s, "5 online now", and stayed in the list, seen "just now"; back after 16 s, it was 6
  again. Not tried there: a public group, a member who leaves with a word, a phone, a language other than English.
  The desktop counts by the same vectors in its unit tests and is seen on no screen yet: by hand first the same
  departure and return in the header of a group and in its list of members. iOS counts by the same vectors in its
  unit tests (GroupMemberVectorsTests), and its dossier and objcTox by AirGroupModelTests and GroupKnownMembersTests:
  a public group says "2 online" and heads its list with the members this device has seen, a member not seen for 30
  days stands apart at the end, and a live text 10 s or more after our removal or a leave notice brings the key back
  (g3). It is seen on no screen yet: by hand first, on a phone, the same departure and return in the header of a
  group and in its list of members, and a public group.
- MED-05, the gesture of the microphone (UX-1, 2 December): Android recorded in a person's chat only while the
  microphone was held, and in a group only by a tap; its thresholds were pixels (220 to cancel, 180 to lock), and the
  cancel was a slide to the left in every language. Both chats take the gesture of iOS now: a tap records hands-free,
  a hold lifted at 0.7 s or later sends and one lifted earlier is dropped with a hint, 90 dp toward the start edge
  cancels (the right edge in a right-to-left interface), and 80 dp up locks. Used on an emulator with Android 16
  (API 36) and gesture navigation, in a try build of the change: in a test group with six test peers and in a chat
  with Khandaq Demo, a tap, a hold of 0.45 s, the slides to the start edge and up, and the pause of a
  locked recording; in the group, a hold of 1.5 s that sent a voice note; in Arabic, the slide to the right from the
  microphone, which stands at the left edge there, and the same slide on the locked bar. The first try build let the
  slide that cancels start the system's Back, which closed the chat; the button is kept from the system's gestures
  now. Not tried: a phone, TalkBack (its double tap is the click, a recording hands-free), navigation by three
  buttons. The desktop has no change here. iOS had the hold, the 0.7 s and both slides already, in both chats; a tap
  on its microphone only said to hold it, a hold lifted too early said the same, and its cancel was a slide to the
  left in every language. Now a tap records hands-free, locked, a hold too short is dropped with the words of Android
  ("Too short. Hold longer, or tap to record hands-free."), the cancel goes toward the start edge, to the right in
  Arabic, and VoiceOver hears both ways ("Hold to record, or tap to record hands-free", Android's words). The system's
  swipe back, from the edge and on iOS 26 from anywhere on the content, waits for the hold of the microphone, so the
  slide that cancels does not leave the chat. With the microphone not allowed, a recording begun by a tap goes from
  the bar. iOS was checked by its unit tests on a simulator (AirVoiceHoldTests: a tap, a hold sent, one too short,
  the cancel in both directions and taken back, the lock and the axis that wins, the swipe back, the words, both
  chats). Not used by hand on iOS: by hand first, on an iPhone, in English and in Arabic, a tap, a short hold, the
  slides to the start edge and up, and the swipe back started on the microphone; VoiceOver's double tap and hold.
- MED-11 (#106): the desktop was checked by its unit tests, run offscreen on macOS (158 of 158 pass), and built
  strictly for Windows (no warning); it is seen on no screen yet. By hand first, on Windows: a photo, a video and an
  album from Khandaq Community, which say Show and show nothing of themselves before the click, then show at once; a
  screen reader on such an entry; Show all in the menu of the album. Linux was not built for this change. Android
  needs no change: it holds no such file. iOS was checked by unit tests on a simulator: the entry of such a file says
  Show with its tap and is heard as one that waits for it, the size kept; an item of an album has the eye and the same
  words; Show all shows those items and nothing else, Download all keeps to the others; the words in English, Russian,
  Arabic and Chinese. Not used by hand on iOS: no Community group on a phone. By hand first, on an iPhone: a photo
  and an album from Khandaq Community, Show and Show all, and VoiceOver on such an entry.
- MED-12 (#106): the desktop was checked by its unit tests, run offscreen on macOS (158 of 158 pass), and built
  strictly for Windows (no warning); it is seen on no screen yet. By hand first, on Windows, in a test group with a
  phone: a video cancelled while it goes, which the phone gives up as one that stopped coming; a file cancelled while
  it waits for a member; an album of ours stopped with Cancel sending in its menu; the phone asking for the cancelled
  file again after the desktop restarts, which gets nothing. Linux was not built for this change. Android needed no
  change. iOS was checked by unit tests on a simulator, each run twice, on objcTox as the app has it and a stand-in
  for toxcore: a file of ours called off while it went is found for nobody after a restart, while one that went is
  found; one called off after its last packet went stays called off, whether it went at once or waited for the
  group; one that failed is given to nobody until Send again sends it, and then it is. Not used by hand on iOS. By
  hand first, in a test group with an iPhone and an Android phone: a video called off halfway on the iPhone, which
  the Android phone gives up as one that stopped coming, and asks for again after the iPhone restarts, getting
  nothing.
- MED-13: iOS was checked by unit tests on a simulator, each run twice, on objcTox as the app has it and a stand-in
  for toxcore: a photo called off once its offer went and sent again keeps its one entry and its id, shows as going
  at once and moves, is offered again as the same file, goes whole, and is given again to a member who asks for it,
  while the send the cancel stopped goes no further; a cancel right after Send again stays a cancel; Send again in
  the screen asks for that entry, not a new file. A member's client was read in its code, not run: iOS reopens the
  entry it has under that id from that sender and completes it, Android adds no second entry for an id it has; the
  desktop's was not read. Not used by hand on iOS. By hand first, in a test group with an iPhone and an Android
  phone: a video called off halfway on the iPhone and sent again, which the Android phone completes in the one entry
  it had; the same after the iPhone restarts. The desktop has no Send again on a group file yet.
- CNT-09 (UX-1): the desktop was checked by its unit tests, run offscreen on macOS (158 of 158 pass; test_core on a
  second run, its bootstrap having timed out under the load of the machine), each place with an Arabic name in
  English and in Russian and a Latin name in Arabic, and built strictly for Windows (no warning); it is seen on no
  screen and heard by no screen reader yet. By hand first, on Windows with Narrator, in English and in
  Arabic: a chat row and a request that name somebody in the other script, an entry and a reply in a group, and a
  member's row in the dossier of the group. Linux was not built for this change.
  Android was checked by its unit tests (2944 of 2944 pass; AirNamesIsolatedTest reads each place with an Arabic name
  in English and in Russian and a Latin name in Arabic) and used by hand on an emulator with Android 16 in English,
  with a build of this change signed as a release: what TalkBack is given for the header of a chat, a row of the list,
  a hit of the search, an entry and the quote over it, a file and an album, the band of a group and the members of its
  dossier holds each name between the marks. Not reached by hand: the list of mentions, the dialog of moderators to
  ask and the button of a name in a system line; nothing was heard with TalkBack itself, and the interface was not
  used in Arabic. iOS was checked by its unit tests: AirNamesIsolatedTests reads each place with an Arabic name in
  English and in Russian and a Latin name in Arabic: the plate over the field, the quote of a reply, an entry (a text,
  a file, an album and a call say their author by the same words), a row of the list, a hit of the search, the button
  of a name in a system line, a moderator to ask in the sheet of the read-only bar, and your own name. It is heard by
  no screen reader yet: by hand first, with VoiceOver in English and in Arabic, a row of the list and a hit of the
  search, an entry, a reply and its quote, a file and an album in a group, and the sheet of moderators to ask.
- CNT-10 (UX-1): the desktop was checked by its unit tests, run offscreen on macOS (159 of 159 pass; airdigits_test
  reads each kind of number in Arabic, and in English again after it), and built strictly for Windows (no warning);
  it is seen on no screen yet. Its places: the times of entries, of the tray, of the list and of "online since", the
  marks of a day and the footers, the date a key was checked; the hours of the day strip, its "24" and its hints; the
  lengths of a voice message, a video, a recording and a call; the counts of the list, of a group, of reactions, of an
  album and its viewer, of service messages, of the steps of the start and of "5 min ago"; sizes and speeds, with the
  decimal mark of the language; the numbers of Settings. 0 to 9 stay in what people wrote, names, links, keys and IDs,
  the ruler drawn under an ID, versions, coordinates, the fields that take a number, what is copied or exported, and
  logs. By hand first, on Windows in Arabic: the list, a chat with a voice message and a call, the day strip of a
  dossier, the header and the dossier of a group, and Settings. Linux was not built for this change. Android already
  wrote these digits (AirConversationModel.localDigits, AirByteSize): its code was read, not used by hand for this
  row. iOS (3 December) writes them through one function, AppDigits: String(localized:) puts the numbers of our words,
  and the digits the words hold ("24", "%d:00"), in the digits of the language and leaves a text put into them as it
  is, and AppLanguage.locale takes Arabic with Arabic-Indic digits for dates, times, sizes and plurals, where it took
  0 to 9 before; the calendar, the clock and the region of formats set on the phone stay. The words of an album count
  in the same digits, in the app and in the push its extension words. Its places are those of the desktop that iOS
  has: it has no count of nodes, no size of the interface, no band of an update and no "+3" over the faces of a group.
  A member's stand-in name ("Peer 7") keeps 0 to 9. Checked on the simulator, each test twice: AppDigitsTests reads
  each kind of number in Arabic, English and Russian with the language switched while the app runs, and with the
  classes of the places, of the album and of the forwards 560 runs of 560 pass; the snapshots of an entry and a call
  of the log, a row of the list and the day strip in Arabic, light and dark, pass with the other snapshot classes the
  change reaches (347 tests, one skipped by its class); 15 mutants, Arabic kept at @numbers=latn among them, are all
  killed. Not seen on a phone yet: by hand first, in Arabic, the list, a chat with a voice message, a video, an album
  and a call, the push of an album, the day strip and the dossier, a group's header and dossier, the PIN screen, and
  the same with VoiceOver.
- Ctrl+P on the desktop (UX-1, 2 December): held, it is talk in a voice call of an old group (Command+P on macOS),
  as the held button of Android's call of an old group is: the mic is on while the keys are held, and as it was once
  they are let go. It used to turn the mic over at each press and each release, so the repeat of a held key made it
  stutter, a mic already on went off while the keys were held, and letting go of Ctrl first left the mic on. The
  repeat is now neither a press nor a release; letting go of either key ends it, and so do the focus going elsewhere,
  the conversation hidden and the call left. iOS has no old groups. Checked by the unit tests, run offscreen on macOS
  (airpushtotalk_test), and by a strict build for Windows. Not used by hand: a call opens the microphone, which is
  not used on the machines at hand; Linux was not built for this change.
- NET-01, the line under the field while our own node is not connected (UX-1, 2 December): Android spoke there only of
  the other side. With the phone in airplane mode, a person's chat said the person was offline, and a group said "All
  6 get it now: everyone is online" with the green dot, under the band "No network". Both say first now what DESIGN.md
  asks of a conversation, in the words of iOS and with the dot of waiting: "Waits in transit: this phone has no
  network. It will go on its own" while the phone has none, and "Waits in transit: the app is connecting. It will go
  on its own" while the node connects. Used on an emulator with Android 16 (API 36), in a try build of the change:
  with airplane mode on, a test group said those words within seven seconds, and so did the chat with Khandaq Demo;
  with it off again, that chat said "the app is connecting" after about five seconds, then that Khandaq Demo was
  offline, then "Goes right away" at about twelve, and the group said "All 6 get it now" again; Saved Messages kept
  "The note stays only on this device"; in Arabic, the group said the words of no network from right to left. Nothing
  was sent. The header of the group still counts six online, and its band "Get it now" still shows six, while the
  phone has no network: not changed here. The desktop says the same in a person's chat ("this computer"); a group
  there speaks for our node too, but says its Send waits, since the desktop keeps no group message for later. Not
  tried: a phone, TalkBack, a restricted network (it takes the words of connecting).
- NET-01, the header while our own node is off or connecting (UX-1, 2 December; head-and-field, "Our own node is off
  or connecting"): with no network, while connecting and on a restricted network, nothing of the others' presence is
  known. The status line of a header says then the state of our node in the words of the Network screen ("No
  network", "Connecting", "No connection through this internet") in place of presence, in a person's chat and in a
  group: no count, no link mark, nobody online now on the day strip, no tile of "Get it now" (task 17 then took that
  strip out, GRP-12). toxcore counts a group
  connected, and its members online, for a while after the network goes, so a group said "7 members, 6 online now"
  with the tiles of six under the band "No network". On the desktop the line under the field of a group spoke for our
  node only once toxcore counted the group disconnected, and said "All 6 get it now" before that, with Send letting a
  message go that reached nobody; it speaks for our node first now, as a person's chat and the phones do, and Send
  waits (so does a group reached only over the local network while our node is not online: its members cannot be told
  from the ones of before). Used on Android, on an emulator with Android 16 (API 36), in a try build of the change: in
  airplane mode a test group said "No network" within eight seconds, with no tiles, and so did the chat with Khandaq
  Demo, with no link mark; with it off again after a minute and a half, both said "Connecting" at six seconds, then
  the chat said that Khandaq Demo was online, with a direct link, at twelve, and the group counted three online, five
  at 25 seconds and six at 45, each with its tiles. Nothing was sent. The desktop was checked by its unit tests, run
  offscreen on macOS, and by a strict build for Windows; it learns that the network went from toxcore's own
  connection (Android asks the system too), so its header turns when its band "No network" comes. Not changed: the
  dossier of a group keeps its counts, and a group's row in the chat list its "6 online" (seen on Android while our
  node was connecting). iOS is next, in a pull request of its own. Not tried: a phone, TalkBack, a restricted
  network, the desktop by hand; Linux was not built for this change.
- NET-01, Send in a group while our own node is not online (UX-1, 2 December; head-and-field, "Our own node is off
  or connecting": Send waits, on every client): Android said under the field that a message waits, and sent it at
  once all the same. toxcore counts a group connected, and its members confirmed, for a while after the network goes,
  so it took the text with a message id, and the row showed as sent under "No network". The text waits on the phone
  now, with the transit mark, as a text to a group with nobody else in it does, and the delivery watchdog sends it
  once our node is online again; the open chat and the chat list redraw its row as it goes. Used on an emulator with
  Android 16 (API 36), in a test group of seven on a stand of ours, in a try build of the change: before it, a text
  sent in airplane mode showed as sent at once; with it, the text kept the transit mark for the minute and a half
  without a network, went 7 and 6 seconds after the network came back in two tries, and its row turned to sent in
  the open chat without opening it again. In the second try the founder of the group on the stand got the text a
  second after it took us back; in the first it did not get it from toxcore, which sends a group text only to the
  members it has confirmed at that moment: the text went 2 seconds after our node was back, most likely before the
  founder was among them. That is so of any text sent while members reconnect, and is not changed here; the stand
  takes no history sync. The desktop waits since the header change above; iOS is next. Not tried: a phone, TalkBack,
  a restricted network, a link through TCP relays only.
- NET-01, presence and Send on the desktop while our own node is not online (UX-1, 3 December; head-and-field, "Our
  own node is off or connecting"; #109, #110): after the header (above), the rest spoke of presence still: toxcore
  counts a contact online for up to 32 s, and a group connected with its members confirmed for up to 58 s, after the
  network goes. While toxcore says our node is not online (tox_self_get_connection_status) no row of the chat list
  says "online" or a count, and its sections by presence give way to one section "Chats" in the usual order, pinned
  chats, requests and Saved Messages as they are; the dossier of a person says no link, with nobody online now on the
  day strip; the dossier of a group says the state of our node in place of its counts, "Members" in place of "Who gets
  a message now", and a member's row the role alone, with no dot. Send lets nothing go then. A text to a person waits
  in the tray, whose line says that it waits for our node, not for the person, and a receipt due meanwhile sends
  nothing again: toxcore took such a text for nobody before. A text into a group waits in transit, with the amber dot,
  where Send itself used to wait; a file into a group waits in its queue; a private message to a member waits on this
  computer, after a restart too, with "in transit" on its line (#110). Once our node is back, what waited for a group
  goes when the count of the members toxcore confirms has not grown for 3 s, 15 s at the most, the rule of Android:
  toxcore sends a group packet only to the members it confirms at that moment. Used by hand on Linux (X, two profiles
  on one computer with a bootstrap node of their own, no other network): a profile started with no node to reach
  showed "Chats" and "No network", and a text to the other profile and one into a group waited in transit; the
  bootstrap node and the other profile started, the text to the person went within 10 seconds. The same in Arabic: one
  section, the line of the tray in the words of the band "No network", from right to left. With both online in a group
  of two, the other profile and the bootstrap node were frozen: our node said "No network" 37 s later, while toxcore
  still listed the other member; the chat list, the header and the dossier of the group then said nothing of presence,
  and a text, a picture and a private message written then waited in transit. Thawed after 2 min 19 s, our node was
  back in 3 s and the member 63 s after it; the picture and the private message went as the member came back, the text
  after them (the grace of 2 s for a member who joins), and the other profile showed all three. Not changed: a file to
  a person who is offline is refused as before, the reason now the state of our node (the desktop keeps no queue of
  files for a person offline); a private message that waits shows in the group's feed once it went. A file into a
  group that waits says, while our node is not online, that it waits in transit, in the words of the line under the
  field of a person's chat ("Waits in transit: this computer has no network. It will go on its own", or "the app is
  connecting"), each cell of an album too, and that it waits for someone in the group to come online once the node
  is back (a commit of its own after the first). Used by hand on Linux: a picture pasted into a private group with no
  node to reach said "Waits in transit: this computer has no network. It will go on its own", with Cancel; the
  bootstrap node started, it said "Waits for someone in the group to come online"; the other profile started, it went.
  The same in Arabic, from right to left, in the words of the line under the field. Checked by the unit tests too, run
  offscreen on macOS, with a mutant for each rule, and by a strict build for Windows. Not tried: macOS and Windows by
  hand, a phone on the other side, a screen reader, a restricted network; "the app is connecting" in a file's words
  (the stand has no network, so its node is either off or online) is checked by the unit tests alone.
- NET-01, a group's queue once our own node is back, the rule of every client (UX-1, 3 December; head-and-field, "Our
  own node is off or connecting"): what waited for a group goes when the count of the group's confirmed peers has not
  gone above the most it was since our node came back for 3 seconds, and 15 seconds after our node came back at the
  most. A member who left meanwhile and came back is no member who came, and puts nothing off; the first count after our
  node came back is growth, as its peers confirm from then on. The desktop set the count against the one told last
  (Air::NodeReturn), so a member whose link flickered put the queue off by 3 seconds each time it came back, up to the
  15; it takes the most since our node came back now, as iOS (OCTSubmanagerGroupsImpl) and Android (GroupResendSettle)
  do; on the desktop the rule holds the texts and the files of a group alike. Checked by the unit tests of the desktop,
  run offscreen on macOS: a member who left and came back, red on the code before; four mutants, each killed; the whole
  suite once; and by a strict build for Windows. Not used by hand; Linux was not built for this change.
- Android only, a copy out of the encrypted store (task 14): a copy cut short by a full storage gave its name back as
  if it were whole, and the caches of a video's frame and of its player kept the half file for good; it is now whole
  or deleted. The size above which a file to send goes by the storage framework was 2,126,512,128 bytes for a typo
  (a MiB of 1014 KiB) and is 2 GiB. Unit tests on the JVM; not used by hand: filling the storage of an emulator was
  not tried. iOS and the desktop keep no such store; their unchecked writes are in the contract of task 14.
- NET-01 on Android, a group's queue once our own node is back (UX-1, 3 December; head-and-field, "Our own node is off
  or connecting"; the rule of iOS, below): a text that waited for our node went at the delivery watchdog's next tick
  once our node was online, 2 seconds after it in the try of Send in a group above, before the founder was among the
  peers toxcore had confirmed again, and the founder never got it. What waits for a group goes now when the count of the
  group's confirmed peers has not grown for 3 seconds, and 15 seconds after our node came back at the most
  (GroupResendSettle); a text written meanwhile waits with the others, in their order, and the group is looked at again
  every second until then: the desktop hears the count change from toxcore, Android asks, so a queue here may go up to a
  second after the desktop's would. Our node coming back is seen in toxcore's self connection, as it was and as it is,
  in Android's network going and coming back, in the delivery watchdog's tick and in each send; the first connection
  after a start of the app counts too. Once a group's queue went, a text goes at once, until our node comes back the
  next time. The delivery watchdog stays as it was. Not changed: a file into a group does not wait for our node on
  Android, where iOS and the desktop hold it with the texts. Checked by the unit tests on the JVM, run twice: the rule
  on a clock of the test (GroupResendSettleTest), the send and the flush of a group with a stand-in toxcore whose third
  member confirms a second after our node came back (GroupOwnOldTextsTest), and the wiring of the self connection, the
  network and the watchdog (GroupTextSendReadyTest); fourteen mutants, the code before it among them, each killed; the
  whole suite once. Not used by hand: no emulator on a stand, no phone.
- NET-01 on iOS, our own node off, connecting or on a restricted network (UX-1, 3 December; head-and-field, "Our own
  node is off or connecting"): iOS takes the whole row at once, wherever presence shows and Send. The status line of
  a person's chat says the state of our node in the words of the Network screen ("No network", "Connecting", "No
  connection through this internet") in place of presence, typing or not, with no link mark and nobody online now on
  the day strip; her dossier shows no link; a text toxcore took while she was online leaves the log for the tray, in
  transit. A group says the same under its name, with no count and no tile of "Get it now" (task 17 then took that
  strip out, GRP-12), and its dossier counts
  nobody online, nor marks a member online; so does a private chat with a member, whose Send keeps the text in the
  field. A row of the chat list says nothing of presence (no "online", no "6
  online"), and the sections by presence give way to one section, Chats, in the usual order; the pinned chats, the
  requests and Saved Messages stand as they are. All of it follows our node on the screen as it is, and is back at
  once with it. Send lets nothing go: a person's text waits with no message id of toxcore, as one to a person who is
  offline does, and the delivery watchdog sends it within 5 seconds of our node being online; a group's text and a
  group's file wait as for a group with nobody else in it. Once our node is back a group's queue goes when the count
  of the group's confirmed peers has not grown for 3 seconds, and 15 seconds after our node came back at the most:
  toxcore sends a group text only to the peers it has confirmed at that moment (the founder missed on Android above).
  A restricted network counts as off; our node is online when toxcore says so, a network of only the local peers too.
  A person's file is offered as before: a transfer the connection cuts waits for the connection. Checked by the unit
  tests on the simulator (iOS 26.5), each run twice: the models of the list, the header and the members, an open
  chat with a person, a group's header and a private chat with a member following our node, the list following it
  (OwnNodeListTests), and objcTox's sends with stand-ins for toxcore (OwnNodeSendTests), a group's members confirming
  one by one; twelve mutants that do not look at our node, each killed. Not used by hand: no phone, no VoiceOver.
  Android and the desktop do not yet take presence from the dossier, the rows and the sections of the chat list, nor
  wait for a group's members to confirm.
- NET-01 on Android, the chat list and a person's dossier while our own node is off, connecting or on a restricted
  network (UX-1, 3 December; head-and-field, "Our own node is off or connecting"; the rule of iOS above): a row of the
  chat list said "online" or "6 online" under "No network" for as long as toxcore kept the link or the group's members,
  and the sections by presence stood as they were. A row says nothing of presence now, and the sections by presence
  give way to one section, Chats, under the word of the tab of the chats, in the usual order; the pinned chats, the
  requests and Saved Messages stand as they are. The list reads our node once, for its line of our node and its rows
  alike. A person's dossier shows no link and nobody online now, and follows our node while it is open. What a row
  counts in transit and the mark of its last message stay as the conversation shows them, and a person's Send is not
  changed: iOS and the desktop keep a person's text on the device while our node is not online, Android gives it to
  toxcore as before. Checked by the unit tests on the JVM, run twice: the rules, with the cases of iOS (AirModelTest),
  and the words of a row and the wiring of the list, its headings and the dossier (AirOwnNodeListTest); nine mutants
  that do not look at our node, each killed; the whole suite once. Not used by hand: no emulator, no phone, no
  TalkBack. Not changed yet: the dossier of a group still counts its members online; it follows task 17, which takes
  "Get it now" out of it.
- Task 18, X2 on iOS (the push extension's Keychain group): tests on the simulator (PushPreviewTests with the
  entitlements of the app and the extension, the groups of the items written and the move of an earlier version's
  items, and the classes that use the Keychain), and the entitlements of the built app and extension. Not tested on
  a device: an update installed over a version that holds preview items, and a push that arrives after the update
  before the app is opened; until it is opened once, such a push shows its text without a preview, as for a sender
  not yet known.
- Task 18, X1b on Android (pictures read straight from the encrypted store): Robolectric tests of the loader Glide
  uses for a file of the store (the bytes it gives, the app's folders unchanged while it reads, the store read in
  pieces of 64 KB, the stream closed by cleanup and not by cancel) and of its registration. Not measured: the time a
  picture takes to decode on a device, against the copy it was decoded from before; not used by hand: no emulator,
  no phone.
- Task 18, X1c on Android (the picture of a video read straight from the encrypted store): Robolectric tests of the
  preview (one setDataSource for the frame, the length and the shape of a video of the store or of a plain file; the
  app's folders unchanged while it reads; the frame asked for no larger than the largest preview box or the video;
  the fallbacks when there is no frame at 0; the cache of pictures counted in bytes) and of the data source over the
  store (the bytes wherever they are asked, reads of 64 KB). Not tested: Android 8.0, where the frame is scaled
  down after it is taken (the JVM tests have no Android 8.0, only the scaling itself is tested); not measured: the
  time a picture takes on a device; not used by hand: no emulator, no phone.
- NET-01 on Android, a person's Send while our own node is not online (UX-1, 3 December; head-and-field, "Our own
  node is off or connecting": Send lets nothing go; the rule of iOS and of the desktop, after the chat list above):
  Android gave a person's text to toxcore whatever our node was. toxcore keeps a friend's link for up to 32 seconds
  after the network goes, took the text with a message id into a connection that was gone, and the row showed it as
  sent under "No network"; a text whose receipt came due then went again into nothing, and three attempts spent so
  made it "Not sent". While our node is not online a person's text waits on the phone now as one to a person who is
  offline does, with no message id of toxcore, and a person who is offline is woken as before; no resend goes, and no
  attempt is spent. Within a tick of the delivery watchdog (5 seconds) of our node coming back, the texts toxcore took
  before go again, then the ones that waited on the phone, in the order they were written. Her row counts what waits
  for her in transit, with the mark of waiting, and her chat keeps it in the tray, a text toxcore took too, as on
  iOS; the chat says nobody online in a group either. Saved Messages are not touched. Checked by the unit tests on
  the JVM, run twice: the send, the watchdog's ticks and the rounds of the queue and of the resends with a stand-in
  toxcore that still counts her link, her row's mark and count and her chat's reach (OwnNodePersonSendTest), and the
  wiring of the rest; thirteen mutants, each killed; the whole suite once. Not used by hand: no emulator, no phone.
- NET-01 on Android, a file into a group while our own node is not online (UX-1, 3 December; head-and-field, "Our own
  node is off or connecting"; the rule of iOS and the desktop): a group's texts waited for our node and for the group's
  peers to confirm again (above), its files did not. toxcore counts the members confirmed for up to 58 seconds after the
  network goes and took a file for nobody, and once our node was back sent it to the members it had confirmed by then. A
  file into a group waits now while our node is not online, and once it is back until the count of the group's confirmed
  peers has not grown for 3 seconds, 15 seconds after our node came back at the most: the wait of the group's texts
  (GroupResendSettle), for the texts and the files of a group together. It waits as for a group with nobody online,
  "Goes when the group is online" under it, and the service's tick sends it then: the tick comes every 4 seconds, and a
  file goes at the one after the tick that found the group ready, as for a member who came, so up to 8 seconds after the
  group's texts. A file going when our node goes has nobody to send to either: after the 5 seconds Android gives a
  member a moment away it waits, and goes again from its BEGIN; the desktop stops it at once. The files of an album or a
  batch wait in their order. Not changed: a caption whose file did not move for 90 seconds goes as a text, which waits
  for our node too. Checked by the unit tests on the JVM, run twice: a photo sent with no network and in the seconds
  after our node came back, the tick holding it while the group's peers confirm and letting it go after, and its one
  packet, with a stand-in toxcore (OwnNodeGroupFileTest); the wiring of the send of a larger file; red on the code
  before it; five mutants, each killed; the whole suite once. Not used by hand: no emulator, no phone.
- NET-01 on Android, the words of a file into a group that waits for our own node (UX-1, 3 December; head-and-field,
  "Our own node is off or connecting"; the words of the desktop): such a file said "Goes when the group is online",
  though nothing is known of the members while our node is not online. It says now that it waits in transit, in the
  words of the line under the field: "Waits in transit: this phone has no network. It will go on its own", or "Waits in
  transit: the app is connecting. It will go on its own" while our node connects or the network is restricted, as the
  desktop says it (FileNote::WaitsOwnNode); once our node is online, "Goes when the group is online" as before. No new
  words: the two lines are there in English, Russian, Arabic and Chinese. The rows of the files that wait are drawn
  again when our node changes, from the self connection of toxcore, Android's network and the delivery watchdog's tick.
  iOS says the same since the next note: the same on all three. Checked by the unit tests on the JVM, run twice: the words for each state of our node, ours and theirs (OwnNodeGroupFileWordsTest), the list of the
  files that wait, and the wiring of the entry and of the redraw; red on the code before it (the old line, among the
  mutants); five mutants, each killed; the whole suite once. Not used by hand: no emulator, no phone, no TalkBack.
- NET-01 on iOS, the words of a file into a group that waits for our own node (UX-1, 3 December; head-and-field, "Our
  own node is off or connecting"; the words of the desktop and of Android): such a file, kept on the phone until the
  group can get it (groupPendingSend), was drawn as one that moves, with its bar at the start and the size left, though
  nothing moves and nothing is known of the members while our node is not online. It has no bar now and says that it
  waits in transit, in the words of the line under the field: "Waits in transit: this phone has no network. It will go
  on its own", or "Waits in transit: the app is connecting. It will go on its own" while our node connects or the
  network is restricted; once our node is online it is drawn as before. No new strings: the two lines are there in
  English, Russian, Arabic and Chinese. The same on all three. The visible entries of such files are drawn again when
  our node changes, but not on a screen that outlived its profile (it crashed on the submanagers it holds weakly, in a
  run of the tests), and not while the table has not heard of a change of its source (a write on this thread is in the
  source at once and told to the table on a later turn of the loop; the change reloads the table then). Not changed: an
  item of an album that waits keeps its tile; once our node is online such a file shows its bar and the size left,
  where Android says "Goes when the group is online" and the desktop "Waits for someone in the group to come online".
  Checked by the unit tests on the simulator, run twice: the words for each state of our node in four languages
  (AirFileEntryTests); a group's screen with a file that waits and one that moves following our node, a screen without
  its submanagers, and a message gone before the table heard of it (GroupOwnNodeFileTests); the entry in the light, in
  the dark and from the right (ChatOutgoingFileCellSnapshotTest); red on the code before it; ten mutants, each killed
  (the one without the guard of a screen that outlived its profile by the crash it guards against); the whole suite
  once. Not used by hand: no phone, no VoiceOver.
- GRP-01, members reached only through a TCP relay (toxcore, 3 December): the toxcore tests on a Mac
  (group_oob_handshake: a private group whose members restart at once and one after the other, an older client
  on one side, a public group joined by its ID; group_saved_peer_address), each red without its change, and the
  group and TCP tests of toxcore; the whole desktop suite on a Mac loading the toxcore of this change; a strict
  Windows build with it, whose libtoxcore.dll has the marker; iOS built with it and its 44 group test classes run
  once; the Android JVM tests, which load no native library. Used by hand on Linux only (see Practical testing),
  not on macOS, Windows, Android and iOS. The Android library was not built here (its build downloads the NDK and
  its libraries): until the slices of libjni-c-toxcore.so are built again from master by the steps of
  android-native-so.yml, each checked with `scripts/check-gc-oob-handshake.py --binary` and pinned in
  SHA256SUMS.txt, Android ships the toxcore of 0.2.99. The marker in an iOS release binary is checked at the
  archive of the next TestFlight build (143032), before the upload. The guard that keeps a saved address has no
  marker of its own: the check holds it in every copy together with the change that has one.
- TF 143032 on iOS, a row of the log whose message went before the table heard of it (3 December; found by a run of the
  tests of NET-01, Khandaq-2026-12-03-211211.ips): the messages of a conversation are live Realm results, and a write of
  the profile on the main thread is in them at once, while the table hears of it from their notification, a turn of the
  loop or more later. Such writes: a message deleted here, for this device or for everyone, one or several picked, an
  album; the history cleared; a retraction from the other side, a person's text or file or a member's message in a
  group, and a copy of a retracted message served again by a member (OCTTox hands them all to the main queue). A pass of
  the table's layout in between asked for every row it held: in a group Realm threw for the row past the new end and the
  app ended; a person's chat drew the nearest message there, the oldest loaded one a second time. The cell, the height
  and the display of a row, and the rows that load a picture or show a file's progress, now read only the rows the log
  has: such a row is empty and takes no room, and the table is reloaded on the next turn of the loop; the notification
  reloads it as before. iOS only: the other clients keep their messages in models of their own, not in Realm. Not
  changed: the actions started by a touch on a row (the menu, a swipe, the picked rows) read the row as before. Checked
  by the unit tests on the simulator, run twice: a group and a person's chat, a message deleted on the main thread and
  the rows the table holds asked for and laid out before the notification, and the reload on the next turn of a group
  whose log shows fewer rows or a search the table has not heard of (ChatRowGoneTests); red on the code before it, as a
  failure of the test, not an end of the run; nine mutants, each killed by a failing test, none ending the run; the
  whole suite once. Not used by hand: no phone.
- The menu of a message on Android, a tap beside its card (inbox #135, 4 December): the reactions (344 dp) are wider
  than the card (220 dp), and the column that stacks them took every tap in the room beside the card under them, on a
  phone and a tablet alike, so the menu stayed. Only the reactions and the card keep a tap now; the room beside them is
  the scrim's, which closes the menu. Checked by Robolectric tests of the menu's screen on a phone and on tablets of
  sw600dp and sw720dp, with the message at either edge (AirMessagePopupLayersTest), red on the code before it, and by
  the whole unit suite. Not used by hand: no tablet and no phone. iOS puts the reactions and the card straight on its
  backdrop, which closes the menu: no such room. The desktop's popup has it (its own change).
- The wave of a voice note on Android, on a tablet (inbox #134, 4 December): it was drawn from the first 100 KB of the
  file, the header, the zeros and the compressed sound of an m4a, so it was noise with a flat stretch in it, and the
  note took the whole widest bubble, 520 on a tablet. It is the pseudo-wave of iOS and the desktop now (VoiceWave: 44
  round bars, the same heights), and the note is at most 240 wide, as on iOS; no file is read for it. Checked by
  Robolectric tests: the bars, their heights, places and colours on a wide and a narrow wave
  (PlayerVisualizerSeekbarTest), and the note in the widest bubble of a phone and of tablets of sw600dp and sw720dp
  (AirEntryMetaLayoutTest), red on the code before it, and the whole unit suite. Not used by hand: no tablet and no
  phone. iOS and the desktop already drew this wave, and a desktop note is as wide as its 44 bars: not changed.
- MSG-08, several pinned messages in a chat (inbox #110, 4 December): the contract and its 14 cases are in DESIGN.md
  ("Pinned messages"); each client's model passes them as unit tests. Android: MessagePinsTest (the cases, the old slot
  of one pin read and written for an earlier version, damaged values) and the wiring of the menu and the plate, red on
  the code before it; the whole unit suite. iOS and the desktop each in their own change, with the same cases. Not used
  by hand on any platform: pin three messages, tap the plate round, the cross on the earliest, Unpin in the menu, a
  deleted pin, Arabic digits in the title, and an update from 0.2.99 with one pin.
- GRP-17 and GRP-18 on Android, the history for new members (inbox #137, 4 December): the rules of
  docs/DESIGN-history-new-members.md run every vector of tools/history (NewMemberHistoryTest: packets, drops, the
  setting, candidates, the serve, verdicts, the window of a session, the next request); the store of the setting, the
  join, the serves and the previews (NewMemberHistoryStoreTest, Robolectric); where it is wired in
  (NewMemberHistoryWiringTest); red on the code before it, and the whole unit suite. A picture counts at its most
  (36,701 bytes) in the walk of rule 11 and its preview is made when its turn comes. Not used by hand: two phones in
  one group, a serve of 7 days over a relay, a voice note of 1 MiB in parts, a preview opened in the viewer, the
  founder's choice reaching a member that joins, Khandaq Community joined anew; Robolectric cannot decode a picture, so
  the preview is not tested either.
- GRP-07 and GRP-18 on Android, who a relayed text is named for (K-01, 5 December, rule 28 of
  docs/DESIGN-history-new-members.md): a text another member relays for an author who never announced a signing key
  (ACCEPT_LEGACY) is stored without the name (TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED) until the author's own copy or a
  signature proves it, as its files already were and as on the desktop and iOS (GroupTextAttribution, called by
  HelperGroup handle_incoming_sync_group_message; GroupTextAttributionTest, red on the rule before it). The shared policy
  (NgcHistoryDowngradePolicy) and its truth table are unchanged. Such a copy sends no delivery receipt any more: Android
  sends one only for a row that names its author (GroupTextReceipts.forHistoryCopy). Rows stored before keep the label
  they were stored with until the author's copy comes. Not used by hand on a phone.
- Task 18, A12 on Android (Block screenshots on every screen from one place): Robolectric tests of the guard (the first
  screen made after a start is marked when it is made, a screen with the setting off is not, a change reaches the
  screen in front at once and a screen behind when it comes back, the lock screen always) and of its wiring (the
  application registers it, no screen marks its own window); red on the code before it, and the whole unit suite. Not
  used by hand: no emulator, no phone; a screenshot, a screen recording and the recent apps were not looked at.
- Task 18, A12b on Android (Block screenshots on dialogs, sheets and popups): Robolectric tests of the dialogs of both
  builders, made and shown, a sheet, a plain dialog and a popup, with the setting on and off (a popup does not carry
  the mark of the screen under it, so it is marked itself), and of the wiring (no AlertDialog.Builder made directly,
  every sheet, plain dialog and popup marked); red on the code before it, and the whole unit suite. Not used by hand:
  no emulator, no phone; the emulator pass before the release looks at them.
- GRP-17 and GRP-18 on iOS, the history for new members (inbox #137, 4 December): OCTNewMemberHistory runs every vector
  of tools/history (NewMemberHistoryVectorTests, with the words of section 6 in the four languages and the numbers of
  the note in Arabic digits); the store of the setting, the join, the serves and the previews
  (NewMemberHistoryStoreTests); the window of a session in the history sync of a group, rows of days ago kept read and
  without a receipt, the 200 minutes for every other row, the bounds of a session (NewMemberHistorySessionTests); the
  answer, the serve oldest first, busy on a low battery, and the preview of a picture, 320 px and under 36,701 bytes
  (NewMemberHistoryServeTests); red on the code before it, and the whole AntidoteTests. A row of a session is read by
  moving the chat's read mark up to it, unless a message that came live and is unread lies before it (iOS keeps no read
  mark per row). Not used by hand: two devices in one group, a serve between an iPhone and an Android phone or the
  desktop, a serve over a relay, a voice note of 1 MiB in parts, a preview in the viewer with VoiceOver, the founder's
  choice reaching a member that joins, Khandaq Community joined anew: no second device or profile here may join a group,
  and test profiles never post in Khandaq Community. Until the checks with two clients (#713), iOS served the history of
  new members (GRP-18, a 02 60 answered) in Debug builds only. The first check with a desktop (4 December, a Debug build
  on the simulator serving a desktop that joined its public group) ended the app at the first 02 60: the server read the
  profile on its own queues, and the Realm lives on the main thread. Since 5 December every read of the server that
  reaches the Realm runs on the main thread (OCTNewMemberHistoryServer; NewMemberHistoryServeTests, a request from
  another queue against a real Realm, red on the code before it). Then, on 5 December, a Debug build on the simulator
  served a desktop new member on the real network twice, with no crash: three texts and a file whole, complete; then,
  the desktop taking nothing but the serve (KHANDAQ_QA_NO_RECENT_SYNC), texts, a file whole, the preview of a picture
  (02 62, 320 x 240) and a voice note sent the way the app sends a recording (02 63 and 02 64, the same bytes), each at
  its own time and under its author, complete. The text the server sent right behind its answer was lost by the
  desktop, which opened the session after reading that row (#814; Android read the answer so too, fixed apart). Since
  5 December every build serves, Release and TestFlight too: objcTox.podspec switches nothing by configuration any more
  (NewMemberHistoryServeTests, testEveryBuildServesTheHistoryOfNewMembers). It reaches TestFlight testers first, which
  is the check on a real device. Checked live on 5 December (simulator 24E578AA and desktops on the real network,
  evidence in the scratchpad of the session, twoclient/evidence-runA, -runB, -runC):
  - a serve relayed by a member who is not the author of a row (K-01, run A): a desktop served an iOS author's texts,
    file, preview and voice note to a desktop new member, each "Author not confirmed" (K01U), its own text by name;
  - iOS as the new member of a serve (run B): served 7 rows by a desktop, got 7, preview and voice note whole, which
    found the iPhone naming rows nobody proved (fixed, #854);
  - the pace over a TCP relay alone (run C): UDP off on every client, an iPhone served 6 rows, a voice note of 593,496
    bytes in 9.3 s, the 64 KiB/s of a relay.
  Not checked: an iPhone serving in the background or locked, a real device, busy on a low battery.
- GRP-07 and GRP-18 on iOS, who a relayed row is named for (K-01, 5 December, after the live check of run B: an iPhone
  new member showed under their claimed name the texts and files a desktop relayed for another desktop): a relayed row
  is named for its author only once a signature, the author's own relayed copy or the author's live copy proved it,
  and shows "Author not confirmed" until then, also for an author who never announced a signing key, as on the
  desktop (OCTSubmanagerGroupsImpl isGroupMessageAttributable; GroupRelayedHistoryTests, red on the code before it).
  Rows stored before change their label so unless a proof is recorded for them. Android's text path follows in its own
  commit; its files already did.
- TF 143033 on iOS, an action on a row of the log takes the message the row was drawn with (4 December; after TF 143032):
  an action started by a touch on a row read the message at the row the table gives the cell. While the table has not
  heard of a write of the profile on the main thread (TF 143032), each row of the source may hold another message
  than the table shows there: in a person's chat Delete, Edit, Reply, Pin, Copy and Forward then took the message next
  to the one touched, in a group too, and for a row past the new end Realm threw in a group. The messages picked for
  Delete, Copy and Forward were the rows marked, which stayed where they were when the rows moved, and a group's reload
  at every change of its messages took all the marks off. Now each row notes the id of the message it draws. The
  actions of a message (Reply, Edit, Copy, Forward, React, Pin, Delete, Select), the swipe to reply, the long press and
  the actions of its menu find that message again by its id, at whatever row it stands, and do nothing once it is gone;
  a menu left open over a reload acts on the row that shows its message then. The messages picked are kept by id from
  the moment they are picked (a tap on the row in editing, Select in the menu): Delete, Copy and Forward act on those
  still here and pass over those gone, the marks follow them when the log is reloaded, and the next editing starts
  with nothing picked. Delete of messages picked in a person's chat leaves alone those retracted while its question is
  open. The start and the end of the editing measure the rows again only while the table holds the rows of its source:
  UIKit threw on an update with another count, and the reload that tells the table measures them. iOS only, as TF
  143032: the other clients do not read their rows from live Realm results. Checked by the unit tests on the
  simulator (ChatRowGoneTests, eleven new, run twice: a group and a person's chat, the newest message
  deleted on the main thread, then each action on a message the table still shows at its old row, on the oldest
  message past the new end, messages picked before the table heard of it and one of them retracted, a message that
  comes, a reload, Cancel); red on the code before it, as failures of the tests, not an end of the run, in eight of
  them (the other three are left out there: on that code two make UIKit throw and one puts words on the general
  pasteboard of the Mac); twenty-six mutants, each an action read by its row again or a part of the picking left out,
  each killed by a failing test; after its failures one of them (Edit read by its row) ended the app once, through a
  screen the caught Realm exception kept alive, and the tests now retire such a screen (not run again); the related
  classes once (46 classes, 360 tests; the whole suite runs in the coordinator's batch)). Not checked: the long press itself (a unit test cannot make the gesture),
  Forward and the bar of reactions in a person's chat (nothing a test can read: Forward has no chats to offer in the
  test host), the swipe to reply in a person's chat (a moved row there holds another text, which can be answered as
  well). Not used by hand: no phone.
- Task 18, X3 on the desktop (a profile's password removed or changed while it is open): tests on a Mac
  (test_profilepassword: the settings open without a password once it is removed, a save queued before a change
  opens with the new password, the avatars outlive a change and a removal; test_settings, test_profileremove,
  test_profilefile, test_airyoupage), and the whole app built for Windows with STRICT_OPTIONS. Not used by hand:
  changing and removing the password of a profile in the running app on macOS, Windows or Linux.
- Task 18, X4 on the desktop (deleting a profile from the sign-in screen): tests on a Mac (test_profiledelete: Delete
  of the profile menu asks for the password of a profile that has one and deletes nothing without it or with a wrong
  one, Enter in the field deletes as the button does, a profile without a password is deleted as before; the erase
  through Forgot the password acts only once Delete is held for 3 seconds, a click, a shorter press, a shorter Space
  and Enter erase nothing, and the press of a screen reader is asked once more), the tests of AirDialog and of the
  screens that use it, and the whole app built for Windows with STRICT_OPTIONS. Not used by hand: the hold with a
  mouse and a keyboard, and VoiceOver, Narrator or Orca on the erase, on macOS, Windows or Linux.
- NET-01 on Android, a group's dossier while our own node is off, connecting or on a restricted network (UX-1, 4
  December; head-and-field, "Our own node is off or connecting"; the rule of iOS above, after task 17): toxcore counts
  a group connected, and its members online, for a while after the network goes, so a group's dossier said "9 members,
  4 online now" under "No network" and drew its members online. A group is read with our node now
  (AirGroupPanel.read): while our node is not online the group counts as not connected and nobody in it is online, you
  neither, in its dossier, in a member's dossier and in the list of whom to ask alike, as iOS reads it
  (AirGroupMembers.counts). The line under the group's name in its dossier says the state of our node in the words of
  the Network screen, as the header of the chat does, and the note over the members, to whoever may write, says what
  the line under the field says; the dossier reads the group again when our node changes (its poll). The privacy of
  the group and the roles stay toxcore's word. The heading over the members of an invite-only group is "Members" then
  to whoever may write too, as on the desktop: nobody gets a message now (the rule of every client, docs/MEMBERS.md;
  iOS follows in a change of its own). Checked by the unit tests on the JVM, run twice: the words with the app's
  strings (AirOwnNodeGroupDossierTest) and the wiring of the reading and the dossier read from the sources
  (AirOwnNodeGroupDossierWiringTest, GroupMemberCountsWiringTest), with the tests of the header, the list and the
  group's presence; red on the code before it, as failures of the two wiring tests (the test of the words calls what
  that code does not have, so it is left out there); eight mutants that do not look at our node, each killed by a
  failing test; the whole JVM suite once. Not used by hand: no emulator, no phone, no TalkBack. The desktop's group
  dossier follows our node since presence and Send on the desktop (above).
- Task 18, D1 on the desktop (the lock vault, with no screen yet): test_lockvault against the shared vectors of
  tools/spaces (the input, weak PINs, Argon2id, HKDF, XChaCha20-Poly1305, the three vaults, unlocking, setting a PIN,
  a tampered vault, the recovery key and key.bin), the HKDF also against RFC 5869 cases 1 to 3, and a vault made here
  that opens with its own PINs only; ten mutants, each killed; the whole desktop suite on a Mac, and a strict Windows
  build. Not used by hand: nothing opens the vault until the lock screen (D2); the DPAPI pepper of the Windows binding
  is built, not run, as no test runs on Windows here.
- GRP-17 and GRP-18 on the desktop, the history for new members (inbox #137, 4 December): the rules run every vector of
  tools/history (test_airnewmemberhistory); the serve, the request, the previews, the voice notes and the setting over a
  fake toxcore (test_newmemberhistoryservice); the window of an open serve in Core and the files it hands on
  (test_coregrouptext); the first-hand marks of schema 18, kept and taken away with their rows (test_dbschema,
  test_history, test_chathistory); a file of the history (01 03, a preview, a voice note) at the time on its row,
  between the texts of before and after it, after a restart too (test_chathistory, test_coregrouptext); a file another
  member relayed (01 03, a preview, a voice note) under "Author not confirmed" (DESIGN-ngc-signed-history-sync.md, 5 Dec
  2026), one its author relayed or that came live under the author, after a restart too (test_chathistory,
  test_coregroupfile, test_coregrouptext); the store, the control and its words (test_airgroup, test_airgroupsettings,
  test_airgroupviews, test_airdigits); the preview words to a screen reader and in the viewer (test_filetransferwidget,
  test_chatpreviewclick). Not used by hand on macOS, Windows or Linux: a serve between the desktop and a phone either
  way, 7 days over a relay, a voice note of 1 MiB in parts, a preview opened in the viewer and replaced by its picture,
  the founder's choice reaching a member that joins, Khandaq Community joined anew, the 130 minutes served to an old
  client.
- Task 18, D11 on the desktop (Block screenshots on Windows and macOS): tests on a Mac (test_captureguard: no window
  marked with the switch off; turned on, every window, one that shows later and a menu, not a widget inside a window;
  turned off or the profile closed, the windows let back in; test_settings: off until turned on, kept with each
  profile), the whole desktop suite, and a strict Windows build. Not used by hand: a screenshot and a screen recording
  on Windows 10 and 11 and on macOS (with the system's tools and an app built on ScreenCaptureKit); the switch is not
  shown on Linux, where no system lets an app ask.
- NET-01 on iOS, the heading of a group's members while our own node is not online (UX-1, 4 December; the rule of every
  client, docs/MEMBERS.md, as the desktop and Android say it): the list of an invite-only group was headed "Who gets a
  message now" to whoever may write, over members of whom nobody was online and under a note that said a message waits
  on this phone. It is headed "Members" then, and "Who gets a message now" again once our node is online; the open
  dossier follows our node. A public group's list keeps "Members this device has seen: N". Checked by the unit tests on
  the simulator: a group's dossier going through each state of our node (AirGroupModelTests), with the classes of the
  dossier and of the group; red on the code before it, as a failure of the test. Not used by hand: no phone, no
  VoiceOver.
- Task 18, D2 on the desktop, its first part (the wrong tries and the running clock, with no screen yet):
  test_locktries against the shared vectors of tools/spaces (the delays and the budget, the running clock over
  reboots and a wall clock moved either way, auto-lock), a record read back and a changed one refused, the copy in a
  second place, a record that fails counted as five wrong tries and going on from the copy's running time (no wait
  longer than its step), the edge of the budget's day, and the clocks of this computer; mutants of the counter, the
  clock and the record, each killed but one that changes nothing; the whole desktop suite on a Mac and a strict
  Windows build. Not used
  by hand: nothing counts a try until the lock screen (the second part of D2); the clocks of Windows and Linux are
  built, not run, and no reboot was made.
- Task 18, I3 on iOS (the lock in the phone's own light or dark, not the open profile's theme): tests on the simulator
  (ThemeChromeTest: the lock window follows the phone whatever theme the open profile chose, and its ground is the
  default palette of the phone's appearance; the cover the lock puts over the app takes the traits of the lock's
  window, so the profile's choice does not reach it either); red on the code before it, and the other tests of
  ThemeChromeTest. The whole of AntidoteTests is left to the combined run of the batch. Not used by hand: no phone; the
  lock in light and dark, the picture in the app switcher and the Face ID prompt were not looked at.
- Task 16, stages 2 and 4 on Android (the appearance in the profile, the chat list, the face per script, the message
  size, Heavier, the line spacing and the interface size): Robolectric
  tests of the profile's document (ProfileAppearanceTest; ProfileStoreTest: the VFS mounted and not, the key of the
  phone, a password, a process brought back, a failure), the launch theme (LaunchThemeTest), the rows of the list in
  each density at the usual and the largest text size (AirRowDensityTest: native renders of the row's two lines built
  at the sizes air_row.xml names, since unit tests have no app resources), the choices under Appearance
  (AppearanceSettingsRowsTest) and message text in each face per script (KqMessageFacesTest: native renders with the
  fonts read from res/font); red on the code before it, and the whole unit suite. Not used by hand: no emulator, no
  phone (05.12.2026). The emulator pass before the release looks at: an automatic key, a password, Log out and in, two
  profiles with different modes, the system's dark mode switched while the app is open, the process killed and brought
  back on the main screen, the launch screen of Android 12 and later in both modes, the time of a cold start before
  and after 2a, and the chat list Regular and Compact at the usual and the largest text size, with TalkBack on the
  segment; Font per script (Latin and Cyrillic, Arabic) with TalkBack's full names, message text in each choice in an
  English and an Arabic interface, on a maker's build (Samsung) as well as AOSP, and on Android 8 or 9, where spans
  stand in for the cascade; the message size at XS, XL and 200 % (the slider dragged, and stepped by TalkBack),
  Heavier with and without the system's Bold text, the three line spacings and Default, in a conversation and a
  group, and a phone updated from an older version with the old text size at 32 sp (190 % after the update); the
  interface size at 85 and 150 % with the system's text size at its usual and its largest, every screen of Settings
  and the dossiers, the conversation at the same message size, the activity made again on a choice and after the
  process died, and the sign-in at M.
- Task 18, D2 on the desktop, its second part (the lock screen, not yet over the app's window): test_airlockscreen on
  a vault made with a light Argon2id (the right PIN opens and sets the count back to 0, a wrong one says the same
  words and clears, no answer before 600 ms, the fifth wrong PIN starts a wait that takes no keys and refuses even
  the right PIN unread, the digits of every block, Backspace, Escape and the keypad, the keypad's order from right to
  left, what a screen reader hears, a recovery key and the profile's password from Forgot PIN, a wrong password
  counted, a password with Enter); mutants of the screen and of its session, each killed; the whole desktop suite on a
  Mac and a strict Windows build. Not used by hand: nothing shows the lock screen yet (the window comes next, the
  settings with D3); its look in light and dark, the shake and a screen reader were not seen.
- Task 18, D2 on the desktop, its third part (the lock over the app's windows, with nothing yet that locks it):
  test_lockcover on a window with a chat in it (the lock covers the window and hides what it held, so a screen reader
  reads only the lock; keys, the mouse and a shortcut sent to what is under it do nothing, and work again once open;
  a menu of the tray still works; the app's other windows hide and come back, one closed meanwhile does not; a window
  shown or made while locked stays off the screen until the lock opens; an open menu closes and a modal question is
  answered as Cancel, at the lock and when asked while locked; a dialog of the app shown while locked goes under the
  lock, which keeps its own dialog and the focus, and comes back once open; guarded actions of the menus wait for it;
  the content and the focus come back); mutants of the cover, each killed; the whole desktop suite on a Mac and a
  strict Windows build. Not used by hand: nothing locks the window yet (Lock in the menu, the tray and a shortcut, and
  the automatic lock, come with D3); the menu bar and the dock of macOS, the tray of Windows and Linux, a native file
  dialog open at the lock, Alt-Tab and Mission Control were not seen.
- Task 18, D3 on the desktop (the lock set, changed and coming by itself; it merges with D10, Erase everything):
  with a lock set the window opens at the lock screen; Lock in the menu (the File menu of macOS, the status menu of
  the window), the tray and Ctrl+L (Command-L); the lock comes by itself after the interval of the profile, counted
  from the window leaving the screen (minimized, hidden to the tray, Command-H) or the screen turning off (the session
  locked, the computer going to sleep), by the monotonic clock that counts sleep or the wall clock, whichever is first,
  and after the person was idle for it, where the system says so (SleepWatch: WTS_SESSION_LOCK and PBT_APMSUSPEND on
  Windows, the workspace and com.apple.screenIsLocked on macOS, logind's Lock, LockedHint and PrepareForSleep on
  Linux). Settings > Privacy > Lock: the switch, Lock after (immediately, 1, 5, 15, 30 minutes, 1 hour; 1 minute at
  first), PIN or password (6 digits, 4 digits, a password), Change the PIN and New recovery key; what changes a lock
  asks first for the PIN in force, on the one counter of wrong tries; a new PIN is typed twice and refused when weak;
  a new recovery key is shown once, and one not kept is said in one sentence; another format gives a new key. Opened
  by a recovery key or the profile's password, the lock asks for a new PIN at once and gives a new key.
  test_autolock (the interval from leaving and from the screen off, back in time, the clocks moved both ways, a sleep
  longer than the interval, idling, "immediately", the timer), test_locksetup (a new lock read back through the vault,
  a weak PIN, a new PIN that keeps the key and SK, another format, a new key, the empty slots drawn anew, taken off),
  test_airlockflow (the questions driven as a person would), test_settings (the interval per profile, erasing per
  computer) and test_airsettingspage (the rows of a lock that is set); mutants of each, each killed; the logind code
  built for Linux. Not used by hand: the automatic lock on a real session lock and sleep on Windows, macOS and Linux;
  Linux under Wayland, where no idle time reaches an app, idling does not lock (leaving the screen still does).
- Task 18, D10 on the desktop (Erase everything, which merges with D3): from Forgot PIN at the lock screen, from
  Settings > Privacy > Lock, and after the tenth wrong try in a row with erasing on (the switch beside it, one for the
  computer). The question names the profiles of the computer that go and says it cannot be undone, and acts only once
  Erase everything is held for 3 seconds; a press without the hold, as a screen reader's, is asked once more, and that
  question is the lock's own under the cover. The erase is the computer's, as the lock is: its first step writes a
  marker and takes the lock (the vault, its binding, the state of the tries and its copies in the credential store);
  Khandaq starts again, and the start finishes it before a profile is read: every profile, the second spaces, the
  passwords kept for logging in by itself, the global settings, the app's data and caches, the marker last. A start
  that finds the marker finishes it again, whatever stopped the last one. The app's own folders are emptied whole;
  a portable copy, and a folder not surely the app's, lose what the app makes there by name, and a portable copy stays
  portable. Nothing on the network is touched, nor what the person saved in a folder of their own. test_lockerase
  (the first step and nothing else, no marker no step, the folders emptied and the person's file kept, a stop after
  the marker finished at the next start, what could not go keeps the marker, a portable copy keeps its program, the
  app back at its first start with no profile and no global settings), test_airlockscreen (the question, the press
  without the hold asked once more, held to the end), test_lockcover (that question under the cover),
  test_airsettingspage and test_airlockflow; mutants of each, each killed. Not used by hand: an erase on Windows,
  macOS and Linux, a portable copy, and the restart into the start window.
  Task 16, stage 3, part 3 (06.12.2026): the erase takes the photos chosen as chat wallpapers too, the folder
  `wallpapers` under the local application data (`LockErase::Folders::wallpapers`), removed whole when surely the
  app's own, a portable copy's included: on Windows and in a portable copy it lies outside the settings, data and
  cache folders the erase empties (on macOS and Linux it lies inside the app's data and went already).
  test_lockerase anEraseLeavesNoPhoto (installed and portable; a folder not surely the app's kept).
- Task 18, D4 on the desktop (what comes while locked): another instance started (IPC `activate`) brings up the
  window, which shows only the lock; a profile file handed over (IPC `save`, the system's open) asks its question
  once the lock opens; a link waits in the router (`Nexus::linksReady`) and goes then; a message, a reaction, a file
  or a call is told as for a window behind (a system notification at the level of the profile, its sound, no band in
  the window, nothing in front), a click on its notification brings up the lock and opens the chat once it opens,
  the newest only; the chat in front, the tray's mark and the notifications counted are seen only then.
  test_lockcover (what waits goes after the window has what it held, in its order, the newest of one name, nothing
  when the cover goes); mutants of it, each killed. Not used by hand: a notification clicked, a link and a second
  instance while locked, on Windows, macOS and Linux; a call over the lock rings and notifies, and the call itself
  shows once the lock opens (the call screen is the chat's; one over the lock screen is not built).
- Task 18, D4b on the desktop (a call over the lock, DESIGN-spaces.md 9.4): the call of a chat, rung or on, shows on
  the lock screen in the lock's colours, never the profile's theme: the caller's name where the level shows it
  (hidden with the text of the notifications), what the call is at, and its buttons: Decline and Answer, a voice
  answer, as its video shows in its chat; then the microphone, the sound and End. They press those of the chat's band,
  nothing of the chat shows, and the lock stays until its PIN. The window carries the call that asks first: one that
  rings, then one on, then ours that rings. test_airlockscreen (the name at the level, the states, each button, the
  lock's colours, gone with its chat) and test_lockcover (Answer under the cover, the chat hidden); mutants of each,
  each killed. Not used by hand: a call while the window is locked, on Windows, macOS and Linux.
- Task 18, A3 part 2 on Android (the lock screen over the lock vault, behind AppLockHelper.LOCK_VAULT, off until A11):
  a Robolectric test of the switch (off in this build; with it off the PIN record of 4 digits is the lock and a vault
  file is none, and the screens read the switch before they use the vault). With it off the old PIN still waits after
  the fifth wrong try (LockSessionTest, and a device test). JVM tests of LockSession on folders of their own with the
  vectors' primitives and a binding of their own (a lock made opens with its PIN only, Arabic-Indic digits as the same
  PIN; the waits of section 6, a try during a wait not read; the old PIN moved into a vault at its first right entry,
  and kept when the vault cannot be made; a PIN change that keeps the space's key and makes the key again where it is
  due; a key change cut short at either point still opens; a key store that does not answer counts nothing; the
  refusals of a new PIN or password; the lock taken away), and a check that the PIN screens leave out the profile's
  look. Instrumented tests written for the emulator (PinActivityDeviceTest: a 6-digit lock set through the keypad, a
  weak PIN refused, a wrong PIN said and the right one let through; the old 4-digit PIN moved; a PIN change; the two
  aliases of the binding key with the Keystore; all with the switch turned on in their process, and two with it off:
  the old record set, checked and kept, and its wait after the fifth wrong try with the keys off). Not used by hand
  yet: the emulator pass (the lock in light and dark, RTL, a wait counted down, TalkBack, the haptic) is queued; no
  phone.
- Task 18, I3 on iOS (the lock screen over the lock vault, behind LockSession.lockVault, off until I11):
  LockTriesTests (the "delay", "clocks" and "autolock" vectors, the record and its copy) and LockSessionTests (a lock
  made opens with its PIN only; the waits, a try during a wait not read, the wall clock moving nothing; the old PIN
  moved and kept when the vault cannot be made; the counters of the builds before carried once; a PIN change; a Secure
  Enclave that does not answer counts nothing; the refusals of a new PIN or password; a record that fails and its
  copy; without the vault the old PIN waits after the fifth wrong try; a vault counted by its file) on the simulator,
  with LockVaultTests, PinLockClockTests and ThemeChromeTest (44 tests, no failure); mutants of LockSession and
  LockStateStore, run on a Mac against libsodium with the same XCTest calls, each killed but one that cannot be (a
  right old PIN moved without the vault: make refuses it there too). Not run yet: the whole of AntidoteTests, and the
  screens by hand (the lock of 4 and 6 cells and of a password, a wait counted down, VoiceOver, the haptic, Arabic).
