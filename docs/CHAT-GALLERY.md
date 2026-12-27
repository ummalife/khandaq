# The gallery of a chat: its photos and videos, files and voice messages

Version 2, 19.12.2026, after a tester's report of that day (TestFlight 1.4.43: "the attachments cannot be paged", "a
file that is not downloaded takes me to the chat"): the viewer opened from the gallery pages through all the photos and
videos of the tab that are here (section 6, item 1), and a tap on an item that is not here starts its download where it
stands (section 6, item 5).
Version 1, 17.12.2026 (redesign v2: the owner's decision of 16.12.2026 to build it, main's answers of 17.12.2026).
Before it, the dossier's Attachments opened no screen of its own: Android cut the conversation's log down to its files
(the filter of the overflow: `show_all_attachments` for a person, `ACTION_FILES` of a group's dossier), iOS opened a
list of three folders (Files, Audio, Voice: `ChatAttachmentsController`), and the desktop lists a chat's files in its
dossier (MSG-14). The gallery is one screen with three tabs, the same on both phones (PARITY MED-29).

| File | What it is |
|---|---|
| `tools/chat-gallery/build_chat_gallery_vectors.py` | the reference of sections 2 to 6 and its cases |
| `tools/chat-gallery/chat_gallery_vectors.json` | the vectors every client's tests read; `--check` keeps them as made |

## 1. What it covers

The gallery of one chat: a person's, Saved Messages, a group's (Khandaq Community too). It opens from the row
Attachments of the dossier, a person's and a group's; the group's row said Files and says Attachments now, the word of
the person's dossier and of the gallery's title. The title is Attachments, with the chat's name under it. The filters of
the conversation's overflow (All messages, Files only, Audio, Voice messages) stay as they are.

Not in version 1: links (no tab of them: it would read every text of the chat), a search inside the gallery, a choice of
several items and what goes with it (Forward, Save, Delete), the desktop. Version 2 adds the viewer that pages through
all the photos and videos of the gallery (section 6, item 1).

## 2. What it shows

1. **Only what this device holds for this chat**, in the space that is open: the file messages the chat's log shows,
   after every rule that takes a message out of the log. Nothing is asked of the network: opening the gallery or a tab
   starts no transfer and accepts nothing.
2. **Not shown**, because the log does not show it:
   - a deleted message (its row is gone);
   - a message past the end of its auto-delete (docs/AUTO-DELETE.md section 7, item 4), an end at this very moment
     included; one whose end comes while the gallery is open goes at that moment, and a viewer or a player of it
     closes (item 6);
   - the files of a member hidden in the group, until Show (GRP-09);
   - a file of ours that stands in the In transit tray, not in the log.

   Vectors: `shown`.
3. A text, a caption, a call, a service line: never. An album's caption stays with the album in the viewer.
4. **When it reads**: on a worker, once as the gallery opens and again when a file message of the chat comes, changes
   its state or goes, when a member of the group is hidden or shown, and at the next end of an auto-delete among what
   it shows (`nextEndMs` of the vectors). Changes that come together make one read. Nothing is read by the clock
   (PWR-01): while an item is prepared or comes, its progress alone is read again, and a state that changed there
   reads again. Drawing an item reads nothing from the store: each item carries what it shows. A read again keeps
   the tab and the place on the screen.
5. A chat that goes while its gallery is open (deleted, its contact removed, the group deleted) closes the gallery.

## 3. The tabs

Three tabs, in this order from the start of the screen (from the right in a language written right to left): **Photos
and videos**, **Files**, **Voice messages**. The gallery opens on Photos and videos. A tab with nothing in it says
Nothing here yet. While the first read runs the tabs show nothing, nor anything that moves (the read is of this device
alone); a read that fails says The attachments could not be read., with Retry.

An item's tab is the kind its entry in the log is drawn as, tested in this order:

1. **Voice messages**: a circle (a video message by its tag, its name and its size, docs/VIDEO-MESSAGES.md section 3),
   then a voice note (the one rule of its name: `.file.m4a`, or the name Android keeps one under when its own is
   taken; MED-05, MED-06).
2. **Photos and videos**: a photo or a video the log draws as a picture: before its bytes, by the letters of its name
   (docs/LARGE-FILES.md section 11.1); once they are here, as the client's log reads it, so a picture its system cannot
   draw (an AVIF, a HEIC or a WebP where the client does not decode it) is a file there and stands in Files. Each item
   of an album is an item of its own. However it was sent: a picture sent as a file (with File, from a phone or a
   computer) stands here as its entry is drawn, and one that waited in Files, its name giving no type, comes here once
   its bytes are here and the log draws it as a picture (inbox #176, 21.12.2026).
3. **Files**: everything else: documents, archives, audio files that are not voice notes, a file without a name
   (MED-27).

Vectors: `tab`: the names, sizes and ids every client reads alike. A client's own reading once the bytes are here (an
AVIF it cannot decode) is its log's and has no case.

## 4. The order and the days

1. **Newest first**: the reverse of the order the log stands its entries in.
2. **A day** is the local day, on the device's clock, of the time the entry shows in the log
   (docs/MESSAGE-TIME-AND-EDITS.md; a group's file by the time it was sent, GRP-24). Each day is headed by the mark the
   log puts over it: Today, Yesterday, the date without the year in this year, with the year before it.
3. The days go newest first, each day once; under a day its items stand in the reverse of the log's order, whatever
   their times: an item the log stands later though it is dated a day before stands under its own day.
4. **An album** stands together, its items in the album's order (index 0 first), where its earliest row stands in the
   log (DESIGN-media-albums.md section 2.6), under the day of that row. Its items that are not here stand in their
   places with their state (section 5); one that never came or was deleted is not there.
5. Files and Voice messages have the same days, as rows.

Vectors: `order`, on clocks whole hours, half hours and fourteen hours from UTC, around midnight.

## 5. An item

**Photos and videos.** A grid of square tiles, three to a row, 3 apart, each day's block rounded 14 at its corners; the
picture fills its tile, cut to its middle. A video says its length in a plate at the bottom end corner of its tile,
with the play glyph; where the length does not fit at a large size of text, the glyph alone, the length then said by
the screen reader. A picture a new member got as a preview shows as any picture and says so to the screen reader
(docs/DESIGN-history-new-members.md rule 31). Since the redesign v2 the newest day is the kit's mosaic
(`.mm-large-grid`; Android's `ChatGalleryMosaic`, iOS's `ChatGalleryLayout.places` since 21.12.2026) when it has three
tiles or more: its first tile two columns and two rows, the next two beside it, then three to a row, and a last one
that would leave one cell of its row empty two columns wide and a row high; the other days keep the grid. In a
language written right to left the first tile stands at the right, and the corners of a day's block change sides with
it.

**Files.** A row: the glyph of its kind, as the head of its entry; its name as its entry shows it (docs/NAMES.md section
8: File for a file without a name); under it its kind, its size and its time, under its day. An audio file plays from
its row as a voice note does.

**Voice messages.** A row: Play for a voice note, the round picture of a circle; Voice message or Video message; its
length once it is known; its time, under its day; in a group, the member who sent it, named as the log names them.

**Not here.** An item whose bytes are not on this device shows nothing of the file: in Photos and videos the plate of a
picture before its bytes (docs/LARGE-FILES.md section 11.1) with one mark in its middle, in the other tabs the mark in
place of the glyph or of Play. No poster, no thumbnail. The marks, by state:

| State | When | Mark |
|---|---|---|
| here | ours once its copy for sending is made, whatever its sending does; theirs once its bytes are all here | none |
| preparing | ours while its copy for sending is made | the progress of the copy |
| waiting | theirs offered: it waits for Accept, for its download by itself or for its sender | Download |
| coming | theirs under way, or waiting for its connection to go on with its progress kept | the progress of the file |
| stopped | theirs stopped, failed or declined here: its entry offers Download again | Download again |
| unshown | a file of Khandaq Community whose bytes a client holds before its Show (MED-11) | the eye of Show |

A progress stands still under reduced motion and says its share to the screen reader. The screen reader says an item's
kind, its state as its entry says it, its length, its day and its time. Vectors: `state`.

## 6. A tap, and Show in chat

1. **A photo or a video that is here** opens in the app's viewer, as a tap on its entry does, on that item. The viewer
   pages through every photo and video of Photos and videos that is here, in the gallery's order: the next page is the
   next tile (the newest day first; an album's items together, in the album's order). An item of an album says its
   place among the album's items that are here, "2 of 5", with the album's caption (DESIGN-media-albums.md section
   1.3); an album's copy is not a page of its own. An item that is not here, and a circle, are not pages. Back closes
   the viewer onto the gallery as it was. The viewer opened from the gallery offers Share and nothing that acts on the
   message, on both phones: no Forward, no Delete. Version 1 paged only through an album, and a photo or a video alone
   did not page.
2. **A file that is here** opens as a tap on its entry opens it: a PDF in the app's reader (MED-09), anything else as
   the client opens a file of the chat. An audio file plays in its row (item 3).
3. **A voice note that is here** plays in its row with the conversation's player: one player in the app, so one that
   plays anywhere stops, at the voice notes' speed (MED-05). At its end nothing starts after it: one after another
   (MED-24) is the conversation's. A client whose player of the conversation cannot play it in the gallery without a
   second player goes to its message instead (item 7) and says so in section 10 (`pending`: `tap.play`).
4. **A circle** goes to its message in the chat, where it plays in its round tile.
5. **An item that is not here**, in any tab, does where it stands what its entry offers, and the gallery stays open
   (`inPlace` of the vectors):
   - **waiting** or **stopped**: its download starts, the one its entry's Download or Download again starts, and the
     item stands coming at once with its ring; only with room for it here (docs/LARGE-FILES.md section 2), else the
     gallery says the room it needs, as the conversation says it. A person's file accepted while the person is away
     waits for them and goes on by itself when they are back, and the gallery says it waits for the connection (the
     words of its entry then). A member's file comes from its sender alone: while they are away nothing is asked, and
     the gallery says they are offline, in the words of the entry's note (docs/LARGE-FILES.md section 11.2);
   - **unshown**: it is shown, as its entry's Show shows it (MED-11), and stands here;
   - **coming** or **preparing**: nothing more starts; its ring says how far it came.

   The words are said over the gallery, where the person is, as a toast. Version 1 went to the message in the chat for
   every item that is not here.
6. **Show in chat**: a long press on any item, the screen reader's actions of an item and the context menu of a
   keyboard offer one choice, Show in chat. Nothing else in version 1 or 2: it is the only way from the gallery to an
   item's message but a circle's tap (item 4).
7. **To its message**: the gallery closes and the conversation brings the message up to the middle of the log, glowing,
   as it brings up the message of a quote or a match of its search (the row that shows it: an album's grid, a caption's
   photo). A log a filter of the overflow cut down shows the whole chat first. A message the log no longer holds (it
   went meanwhile) says This message is not on this device, as a quote does.

Vectors: `state` (`tap`: `view`, `open`, `play` or `message`; `inPlace`: `download`, `show`, `wait` or null).

## 7. Protection

1. **Screenshots and the recent apps**: the gallery, its viewers and its menu are kept out of screenshots, screen
   recordings and the picture of the recent apps exactly when the chat is (docs/DESIGN-spaces.md section 9.7, SEC-02):
   with Block screenshots on, and from the recent apps while the lock is on.
2. **The lock**: when the space locks (by hand, after its interval; the second space by ending), the gallery and every
   viewer it opened close. After the PIN the person is back in the conversation, never in the gallery or a viewer.
3. **The spaces**: the gallery of a chat of the second space reads only that space's store and shows only its chats'
   files; the main space's gallery never shows a file of the second space, nor the reverse. A file of the second space
   opened in another app is a temporary copy, removed when the space closes (docs/DESIGN-spaces.md section 9.9), as from
   the log. A thumbnail is made as the log makes one: no copy of a file the log would not make.
4. Nothing of the gallery goes by itself into the system's search, a widget, a shortcut or a share (section 9.8).

## 8. The words

| Where | English | Android | iOS |
|---|---|---|---|
| the title | Attachments | `air_dossier_files` | its own |
| a tab | Photos and videos | new | new |
| a tab | Files | `air_dossier_files_title` | its own |
| a tab | Voice messages | `chat_filter_voice_only` | a new key, the text of `chat_filter_voice_only` |
| an empty tab | Nothing here yet | a new key, the text of iOS's `attachments_empty` | `attachments_empty` |
| a read that failed | The attachments could not be read. | new | new |
| its button | Retry | a new key, a text of the translation memory | its own |
| the menu | Show in chat | new | new |
| a row | Voice message, Video message | `voice_message_label`, `circle_kind` | its own |
| a message gone | This message is not on this device | `chat_reply_target_missing` | its own |

Three texts are new (Photos and videos, The attachments could not be read., Show in chat), in every language each
client offers (docs/APP-LANGUAGES.md); the others are the clients' words already, and the two new keys of Android and
the new key of iOS's tab take texts the translation memory holds in every language.

## 9. The vectors

`chat_gallery_vectors.json` (`version` 1, `tabs` in their order):

- `tab`: a file (`file` its name, `size` in bytes, `fileId` 64 hex digits: a circle's tag or another id); expects its
  `tab` (`media`, `files`, `voice`) and its `kind` (`photo`, `video`, `file`, `voice`, `circle`).
- `shown`: rows (`id`; `endMs`, the end of its auto-delete or null; `hiddenMember`; `tray`) at `nowMs`; expects the ids
  `shown`, in the order given, and `nextEndMs`, the earliest end still to come among them, or null.
- `order`: the items of one tab in the log's order, the oldest first (`id`; `timeMs`, the time its entry shows; `album`,
  null or its `key` and `index`), on a clock `zone` minutes east of UTC at `nowMs`; expects `sections`, each with its
  `day` (YYYY-MM-DD), its `mark` (`today`, `yesterday`, `sameYear`, `otherYear`) and its `items`.
- `state`: an item (`kind`; `ours`; `transfer`: `done`, `offered`, `moving`, `waitsConnection`, `stopped`, `declined`
  or `preparing`; `unshown`); expects its `state`, its `mark` (null for one that is here), its `tap` and, since version
  2 of this contract, `inPlace` (section 6, item 5: `download` for one waiting or stopped, `show` for one unshown, `wait`
  for one coming or preparing, null for one that is here). The cases keep `version` 1: `inPlace` is a key more, which a
  client that does not do it yet leaves unread; both phones read it.

`pending`, by client, names the parts (`tab`, `shown`, `order`, `state`, and `tap.play`: the tap of the cases whose tap
is `play`) a client does not do yet: its tests leave them out, and nothing else; a client takes its name out in the
commit that brings them. Version 1 named the desktop, which had no gallery; its rules read every part since
27.12.2026 (`test_airchatgallery`), and no client leaves a part out.

## 10. The clients

| Client | The gallery |
|---|---|
| Android | `ChatMediaGalleryActivity` (on `AirScreenActivity`), opened by the conversation for a result (`ChatGalleryReturn.open`, `REQUEST_CODE` 0x4B47, with `EXTRA_CHAT_KEY` and `EXTRA_GROUP`): `MessageListActivity` from the person's dossier (`AirChatPanel.onDossierFiles`), `GroupMessageListActivity` on the group dossier's `ACTION_FILES`. It reads with the queries of the files filter (`MessageListFragment`, `GroupMessageListFragment`) and the rules of `ChatGallery` (`AutoDeleteFriend.expiresOf`, `AutoDeleteGroup.expiresOf`, `GroupHiddenMembers.hides`, `AirTranscript.isTrayRow`), on a worker (`ChatGalleryRead`) at the pace of `ChatGalleryPace`: as it starts, on what the open chat hears (`AirRepository.chatWatcher`, held while the gallery is started, the conversation under it stopped: a message that came, changed or went, a receipt, the state of a file), on `AutoDeleteFriend.watch` and `GroupHiddenMembers`, and at the next end; changes within 300 ms make one read, and at most one read comes in 2 s; while an item is prepared or comes its progress alone is read every 2 s (`ChatGalleryRead.progress`, by its row), a state that changed there reading all again; the state of a file not here as its entry reads it (`AirFileEntry.directState`, `HelperFiletransfer.direct_file_wait`; a group's without the snapshot of its transfer, which may start one); the kinds as `AirFileEntry` draws them (`CircleRows`, `HelperFiletransfer.isVoiceMessage`, the type of the name once here, `AirFileEntry.beforeBytes` before); the albums by `MediaAlbum.assemble`. A voice note and an audio file play in their row with `ChatVoicePlaybackManager`, the one player of the app; the conversation, stopped under the gallery, starts nothing after it (`PlayNextChain`). The viewers: a photo or a video opens on `MediaAlbumViewer.pages` with every photo and video of the tab that is here, in the gallery's order (`ChatMediaGalleryActivity.view`, `ChatGallery.viewerPages`: an album's items numbered among those here, 2 of 5, with the album's caption; an item alone without a number), each page opened as the log opens it (`ChatMediaHelper`), a throw sideways turning it, or Previous and Next of its bottom bar (accessibility A-12); a file as the log opens it (`PdfViewerActivity` for a PDF); they have Share, Save to the phone and Open in another app as from the log, and no Forward or Delete anywhere. A tap on an item that is not here (section 6, item 5; `ChatGallery.inPlace`): Download and Download again as the entries start them, a person's file by `HelperFiletransfer.accept_incoming_filetransfer_by_person` (offered) or the entry's Download again (`ChatTransferProgressHelper.directCallbacks`), the gallery saying `air_file_waits_connection` while the person is away, a member's by the entry's call (`ChatTransferProgressHelper.groupCallbacks`) only while its sender is online (`HelperGroup.is_group_message_sender_online`), else the entry's note (`AirFileEntry.stoppedText`, `air_file_stopped_sender_offline_format`); first the room for the bytes still to come where the files are kept (`OutgoingFileLimit.noSpace`, the words `air_file_no_space_format` as the conversation's); the item stands coming at once (`ChatGalleryRead.Item.coming`) until the next read, which the change of the store brings; the words in an `AirToast` over the gallery. Android holds no unshown file of Khandaq Community (its files come only with Show), so `show` goes to the item's message, where its entry's Show is. A day is the mark over its items; a row says its time. Screenshots: `ScreenshotGuard` marks every screen from one place; the menu is the system's small menu, which shows only the app's words (SEC-02). The lock: any screen that starts with the lock's gate up (`AppLockHelper.isGateUp`, read only) closes the gallery and the viewers it opened; the second space's lock ends its process. Show in chat answers `RESULT_OK` with `ChatGalleryReturn.EXTRA_MESSAGE_ID`, `EXTRA_CHAT_KEY` and `EXTRA_GROUP`. Tests: the vectors (`ChatGalleryVectorsTest`, `inPlace` too), the answer and the read on the worker (`ChatMediaGalleryActivityTest`), the pace: one read in 30 s without a change (`ChatGalleryPaceTest`), the viewer's pages and a tap in place (`ChatGalleryInPlaceTest`), a photo sent with File in Photos and videos (`ChatGalleryPhotoFilesTest`: the rows this app keeps of a file of iOS, of the desktop and of Android, a person's and a member's, ours picked where it lies and copied, before and after the bytes). |
| Android, the conversation (dsg-chat) | The result of item 7 of section 6: `RESULT_OK` and an `Intent` with `ChatMediaGalleryActivity.EXTRA_MESSAGE_ID` (long: `Message.id` or `GroupMessage.id`), `EXTRA_CHAT_KEY` (String: `Message.tox_friendpubkey` of a person or Saved Messages, `GroupMessage.group_identifier` of a group) and `EXTRA_GROUP` (boolean). The conversation takes it only for its own chat (the key and the kind its own); a log cut down by a filter (`show_only_files`, a group's filter) goes back to All messages. The result comes before `onResume`, while the fragment of the log is paused and `MainActivity` holds none: the screen keeps the message (`take_landing` of `MessageListActivity` and of `GroupMessageListActivity`, a group's read for the group the screen keeps while it is paused, `shown_group_id`, which its dossier's Files opens the gallery of too), and the log takes it as it resumes. Once the log that loads on the return is there, it brings the message up as a search does (`bring_up_search_match`: `shown_position_of_id`, `ReplyTargetJump.show`), and says `ReplyTargetJump.notInChat` when the log does not hold it; in a group with topics, General and a topic whose log does not hold it open the place it stands in, at it, in place of the one shown (`ForumTopicScreens.openGalleryMessage`, DESIGN-group-topics.md rule 51). Until 25.12.2026 both conversations handed the message to the log `MainActivity` holds, none at that moment, and a group's dossier opened the gallery of `-1`: Show in chat brought nothing up. Back from the gallery without a result leaves the conversation as it was. |
| iOS (dsg-ios-media) | In place of `ChatAttachmentsController` (its folders Files, Audio and Voice go; an audio file stands in Files). It opens from the person's dossier (`AirDossierView.onAttachments`) and from the header's Files of Saved Messages and of a removed contact, both through the conversation (`chatPrivateControllerShowAttachments`: `ChatsTabCoordinator`, on an iPad `ActiveSessionCoordinator`), and from the row of the group dossier, which opens it itself (`AirGroupDossierController`); that dossier opens from the list's Group info too, with no conversation under it (section 11, item 6). It shows a person's chat by `AutoDeleteSweeper.shown`, less the rows the In transit tray holds while the person is away (`ChatPrivateController.trayMessages`, `AirListDataSource.transitMessages`), and a group's by `AutoDeleteSweeper.shown` and `AirHiddenMembers.shown` (a group has no tray on iOS), in the chat's order (`chatOrderSortDescriptors`), dated by `shownDate()` (GRP-24). The kinds are the log's own: a circle by `VideoMessage.isCircle` (its tag read from the Tox file id of a person's file, from the group file's id in a group), a voice note by `VoiceMessageHelper.isVoiceMessage`, before the bytes by `LargeFileRules.kindBeforeBytes`, once they are here as the log draws an entry as a picture (`ChatFileMediaLoader.inferredUTI`: the type the file kept, else its name's; `isDrawnImage`, an AVIF from iOS 16; `isVideoFile`). A difference of the client, with no case (section 3): once the bytes are here, the log reads a file whose name gives no type it draws by its bytes, so a picture named `noname` or `.jpg` is a photo there and stands in Photos and videos, and `isVideoFile` takes a name of an extension alone as that type (`.mp4`, a video). A file named without a known extension carries the type the system makes up for its name (`dyn.age8u` for `Photo_0412` of a person's chat, objcTox `fileUTIFromFileName`), which counts as none: it is read by its first bytes as the log reads it (`ChatGalleryReading.isMadeUpType`; inbox #176, 21.12.2026: such a picture stood in Files though the log drew it). The viewer: `MediaGalleryViewController` with every photo and video of the tab that is here, in the gallery's order, from the one tapped (`ChatAttachmentsController.viewerItems`; an album's items numbered among those here, `GalleryAlbumPlace`, 2 of 5, with the album's caption from `MediaAlbumLog`), and Share, nothing that acts on the message (section 6, item 1; no delegate: no Forward, no Delete); it closes when an item it holds goes (section 2, item 2); a file opens in QuickLook as from the log, a file of the second space as its temporary copy. A voice note and an audio file play in their row with `ChatVoiceMessagePlayer.shared`, the one player of the app (`togglePlayback`, `seek`, `state(for:)`; an audio file at its own speed): `tap.play` is done. Nothing starts at its end: the conversation's chain (`PlayNextChain`) goes on only after a note that started while the conversation stood on the screen (`shown()`, as it appears), so a note started in the gallery starts nothing after Back either. To its message: Show in chat hands the message to the conversation as a hit of the global search does (`GlobalSearchScrollTarget`), goes back to the conversation where it stands under the gallery or else opens it (`showChat`), and the conversation, as it appears, closes a search that is open (`closeMessageSearch`) and brings the message up to the middle of the log, lit (`scrollToMessageAndLight`: the row that shows it, an album's grid, a caption's picture), or says This message is not on this device (`chat_reply_target_missing`) when its log does not hold it. The lock: the main space's lock is a cover over the app (`PinAuthorizationCoordinator.showCover`) that closes nothing under it, and the app leaving the screen within the interval asks for nothing yet; as the lock asks for the PIN, by hand (`lockNow`) or once its interval passed (`challengeUserToAuthorize`), it posts `khandaqLockDidEngage`, never for the cover of a call, and the gallery, its viewer and QuickLook close under the cover, back to the conversation, or to the dossier where no conversation stands under it. The second space's lock closes the space and all it showed (`closeSecond`). Screenshots: no API keeps a window out of a screenshot, and iOS has no Block screenshots (SEC-02 n/a, PARITY G-26); while a lock is set, the cover hides the app, the gallery and its viewers with it, from the recent apps as the app leaves the screen (`lockIfNeeded`, `air_lock_switcher_note`). The screen: `ChatAttachmentsController` (its init and its callers kept), the rows of the store read on the main thread into plain values (`ChatGalleryReading.rows`: the tray by `ChatPrivateController.trayHeldIds`, a picture of a new member by `isNewMemberHistoryPreview`), the files on this device on a worker (`ChatGalleryReading.entry`: whether the bytes are there, the first bytes of a name without a type, the length of a voice note or an audio file); changes within 0.3 s make one read and at most one read comes in 2 s; a member hidden or shown (`airLocalStoreDidChange`) and the next end read again; the tiles and rows are `ChatGalleryCells`, the pictures made as the log makes them (`ChatFileMediaLoader`) and forgotten with a space (`ChatGalleryPictures.forget`). Where no conversation stands under the gallery, Show in chat opens it through `onOpenChat` (`AirGroupDossierController.onOpenChat`, set by both coordinators). Two differences of the client: the progress of a person's file that comes is the share the store keeps (`transferredBytes`; a group's `groupTransferProgress`), read again with the chat's changes, so it may stand at its last kept share while the transfer runs (the gallery does not follow a transfer, `OCTSubmanagerFiles`, as an entry on the screen does); and no read fails (the store on the main thread, the files on a worker), so The attachments could not be read. is never said and `chat_gallery_read_failed` waits for a read that can fail. A tap on an item that is not here (section 6, item 5; `ChatGallery.inPlace`): Download and Download again as the entries start them, a person's file by `OCTSubmanagerFiles.acceptFileTransfer` once `AirFileLimits.noRoomText` finds room (as `ChatPrivateController.acceptIncomingFile`), a member's by `ChatGroupController.memberFileFetch` while its sender is online (`AirGroupMembers.peer`, `isGroupPeerOnline`, as the entry's note reads it); the screen that opens the gallery hands it the managers (`submanagerFiles` from both coordinators, `submanagerGroups` from the group's conversation and dossier), without which a tap goes to the message as in version 1; the item stands coming at once (`ChatGalleryEntry.coming`) until the read that the store's change brings, or the next read where the core refused the download; Show by `KhandaqCommunity.take`, read again at once; the words in an `AirToast` over the gallery. A person's file accepted while they are away reads as coming (`waitingConfirmation` with `pausedBy` connection is `waitsConnection`, as its entry's `waitingState` shows it with its bar). Tests: `ChatGalleryVectorTests` (`inPlace` too), `ChatGalleryReadingTests`, `ChatGalleryScreenTests`, `ChatGallerySnapshotTest`, and the UI tests `testChatGalleryScrollsAndItsViewerPages` (the mock's `DEMO_GALLERY`: a grid of fifteen days scrolled by the finger, the viewer paged) and `testChatGalleryDownloadsInPlace` (an offered photo starts coming in its tile). |
| Desktop | The rules since 27.12.2026, the screen since 28.12.2026 (version 1 of section 6): `Air::ChatGallery` (`src/model/air/airchatgallery.h`), a port of the reference: the tab by `VideoMessage::kindOf`, `isVoiceNote` and `LargeFiles::kindBeforeBytes` (`tabOf`), what is shown (`shownOf`), the order and the days in the zone given, with the marks of `dayMarkKind` (`sectionsOf`), where an item stands and what a tap does, `inPlace` too (`standingOf`). A difference of the client, with no case (section 3): a photo is one only where this computer draws it, as the `draws` that `tabOf` is given says (the log's own is `LargeFiles::drawsPhoto`, the image formats of Qt there), so a HEIC, a HEIF, a WebP or an AVIF that Qt has no reader for stands in Files by its name, as its log shows it as a file. Tests: `test_airchatgallery` (every case, and what the cases leave to a computer, asked of a stand-in and never of the image formats of Qt where the tests run). The screen: `AirAttachmentsPanel` over the dossier, opened by its row Attachments of a person and of a group (`openOnMedia`), on Photos and videos every time. The rows of the log are read on the main thread, 60 at a time (`Air::AttachmentList`, `IChatLog::attachments`, `History::getAttachments`), as on iOS, and the pictures and the lengths off it, on the pool of the reads of files (`Air::fileReads`); a change of the log is read again once it settles, 250 ms, as far as the rows were read (`filesChanged`), and the next end of an auto-delete takes its item away without a read. The tiles, three to a row, and the mosaic of the newest day by `placesOf`. The viewer is the log's (`ImageViewerWidget`), over the photos and videos of the tab that are here in the gallery's order, an album's item with its place, "2 of 5" (`setPlaces`), and the album's caption as the log finds it (`ChatWidget::albumCaptionOf`); it has Save and Open in another app, as from the log, and nothing that acts on the message. A file opens as from the log, a voice note plays with the one player, a circle and an item that is not here go to their message, and Show in chat in the menu of every item (`messageRequested`) folds the dossier and brings the entry up in the conversation (`ChatWidget::showFileEntry`), or says that the message is not on this device. A read that fails says so with Retry. Tests: `test_airattachments`, `test_airattachmentspanel`, `test_chatattachments`, `test_airdossier`. Not yet: a tap in place (version 2), the lock and the second space. |

## 11. Choices made here that main's answers do not settle

1. A circle goes to its message (section 6, item 4): it plays only in its round tile in the log, which the gallery does
   not have, and a second player of circles is what main's answer to question 6 rules out.
2. An audio file plays in its row in Files, as its entry plays it in the log, with the same one player.
3. Every empty tab says Nothing here yet: no line of its own for each tab, so no new text to translate.
4. Under a day, the items stand in the reverse of the log's order, never sorted again by their times: the gallery
   never disagrees with the log about which came first.
5. The gallery opens on Photos and videos every time.
6. The conversation opens the gallery (both dossiers already hand their Files row back to it), so Back and Show in
   chat land in the conversation, as the files filter left the person there before. On iOS the group dossier opens the
   gallery itself and opens from the list too, with no conversation under it: Show in chat goes back to the
   conversation where it stands under the gallery and opens it where it does not, and Back lands where the gallery
   was opened from (main, 17.12.2026).
7. An item that is not here shows no poster, not even the blurred one the log shows (MED-21): the gallery shows nothing
   of a file before its bytes.
8. The group dossier's row says Attachments, as the person's does.
