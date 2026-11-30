# Media albums: several photos and videos in one send, shown as a grid

The owner's request of 30.11.2026, for every client: "Make it possible to choose and send a group of
photos at once: now a photo can only be sent one at a time. Do it as Telegram does."

**Status:** contract only. No client sends or reads anything described here yet.
**Clients:** iOS (`khandaq-ios`), Android (`khandaq-android-trifa/android-refimpl-app`), desktop
(`khandaq-desktop`), in one wave.

Paths below are short: Android Java under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/` (the
models `Message.java` and `GroupMessage.java` under `.../applications/sorm/`); objcTox under
`khandaq-ios/local_pod_repo/objcTox/Classes/` (`Private/Manager/` holds `Submanagers/`, `Groups/`,
`Database/` and `Objects/`, `Private/Wrapper/` holds `OCTTox.m`, `Public/Manager/Objects/` the message
headers; a file named without its folder has a name found once); the iOS app under
`khandaq-ios/Antidote/`, the push extension under `khandaq-ios/pushextension/`; the desktop under
`khandaq-desktop/src/`. Line numbers are those of master `f4906c72`.

## 0. What the clients do today

### 0.1 Choosing and sending several items

| | Android | iOS | desktop |
|---|---|---|---|
| pick several | attach sheet grid, no limit (`MessageListActivity.java:1915-1967`, `MediaGridAdapter.java:45`); system picker, `EXTRA_PICK_IMAGES_MAX` on API 33+, no limit before (`MediaSendPreviewHelper.java:68-133`) | direct: PHPicker up to 10 (`ChatInputViewManager.swift:29`); **group: 1** (`ChatGroupInputViewManager.swift:396`) | file dialog, drop and paste of several files (`widget/form/chatform.cpp:846-851`, `widget/form/groupchatform.cpp:1003-1008`) |
| preview | pager, thumbnail strip, Add, crop, markup (`MediaSendPreviewActivity.java:113-173`); **no remove, no reorder** | pager, "+", crop, markup (`MediaSendPreviewController.swift:184-380`); **no remove, no reorder** | "Send N files?" list with Add more (`widget/form/genericchatform.cpp:865-895`); **no caption field, no reorder** |
| order sent | the order picked, one file at a time per contact (`HelperFiletransfer.java:1243-1257, 2213-2249`) | direct: **all photos first, then the videos** (`ChatInputViewManager.swift:1050-1096`) | all at once (`widget/form/chatform.cpp:896-929`); in a group a file up to 36701 bytes goes at once, before bigger ones still queued (`core/core.cpp:4725-4728`) |
| photos | copied as they are | group: 1600 px, 900 KB (`GroupImagePreparer.swift`); direct: JPEG 0.9, full size (`ChatInputViewManager.swift:771-789`) | as they are: `GroupChatForm::compressImageForGroup` has no caller (`widget/form/groupchatform.cpp:1124-1162`) |

### 0.2 On the wire every item is a file of its own

**Between two people** a file is a toxcore transfer: `tox_file_send(kind, size, file_id, name)`, kind
DATA (Android sends FTV2, 16, to a contact with that capability, `HelperFiletransfer.java:1324-1339`).
The 32-byte file id is chosen by the sender and is random today:

- Android makes it at the first offer and passes the same id at every later offer
  (`HelperFiletransfer.java:1277-1310`); the push sender may make it earlier for a contact who is away
  (`PushPreviewSender.java:568-585`);
- iOS passes nil and toxcore makes one (`OCTSubmanagerFilesImpl.m:265-270`), except a file queued for
  a contact who is away, which is stamped at once (`stampNewFileIdHexOnMessage`, `:2022`);
- the desktop passes none for a new file (`core/corefile.cpp:211-213`, `widget/form/chatform.cpp:922`)
  and the old one for Send again (`chatlog/content/filetransferwidget.cpp:935-940`).

The only packet that travels with a file is 191, the reply a file carries.

**In a group** a file is the NGC packets `0x11` (one packet, up to 36701 bytes) or `0x12` BEGIN,
`0x13` CHUNK and `0x14` REQUEST. All of them carry the file's 32-byte id at `[8..39]`, made random by
the sender (`GroupMessageListActivity.java:5820`, `Groups/OCTNgcGroupFileTransfer.m:410-419`,
`core/core.cpp:4730`). History sync `0x03` carries the same id at `[8..39]`
(`Groups/OCTNgcGroupHistSync.m`, `HelperGroup.java:12683`), for files up to 36701 bytes; the desktop
reads `0x03` and never serves it.

**A caption** is a plain text after the photos. Nothing on the wire ties it to them: each receiver
takes a text of the same author 0 to 5 s after the row just above it for that row's caption
(`ChatCaptionHelper.java:35-96`, `ChatPrivateController.swift:1242-1255`,
`ChatGroupController.swift:1440-1455`, `model/air/airmedia.cpp:206-222`). iOS keeps the result as a
display hint (`OCTMessageAbstract.isCaption`, never sent). When the caption goes:

- Android, direct: once the file rows exist, not waiting for the offers
  (`MediaSendPreviewHelper.java:288-377`), while the files go one at a time: the caption can reach the
  contact before the later photos;
- Android, group: right after the offer of the batch's last file (`OutgoingAttachmentQueue.java:316`,
  called from `NgcGroupFileTransfer.java:828-832`), held meanwhile (`GroupCaptionHold.java`);
- iOS: direct, after the photos or after the last video (`ChatInputViewManager.swift:711-712,
  1076-1081`); group, from the offer block of the last item (`ChatGroupInputViewManager.swift:597-645`);
- desktop: only for a pasted picture (`widget/form/genericchatform.cpp:801-863`); in a group held until the BEGIN
  of the last queued file (`model/groupmessagedispatcher.cpp:193-215`).

### 0.3 What goes wrong today

1. **The desktop shows a member's caption as a row of its own** when it comes while a group file is
   being written. Every group-file event waits in `groupFiles` for the disk write before it
   (`widget/widget.cpp:1062-1100`), and a `0x11` makes its entry only after the write
   (`widget/widget.cpp:4150-4194`), while a text goes straight to the transcript (`widget/widget.cpp:1038`). So the
   text gets the lower index and the earlier time (`model/sessionchatlog.cpp:607-619, 913-922`), the
   0-to-5-s rule fails (`chatlog/chatwidget.cpp:2512-2526`), and the history keeps that order
   (`persistence/history.cpp:806-818`).
2. **Transfers between two people end in any order**: iOS runs them together
   (`OCTSubmanagerFilesImpl.m:79`), the desktop too (`widget/form/chatform.cpp:896-929`).
3. **Group packets may come twice.** Since #406 toxcore sends a chunk, a chunk request, an edit and a
   few more again after a new handshake (`khandaq-desktop/buildscripts/toxcore/toxcore/group_chats.c:6050-6060`);
   `0x11`, `0x12`, `0x03` and any type yet to come do not go again. Each client already drops a second
   copy of a file by its id (`core/core.cpp:3642-3672, 4232-4236, 4480-4483`;
   `OCTNgcGroupFileTransfer.m:1034-1051, 1256`; `NgcGroupFileTransfer.java:970-1019, 1314-1324`).
4. **One alert per photo**: the desktop alerts per file (`widget/widget.cpp:3976-3980`), iOS once per database
   change (`NotificationCoordinator.swift:387-398`), Android replaces the chat's one notification and
   sounds again (`HelperMsgNotification.java:96-121, 921-1023`).
5. **The viewer shows one picture** on Android (`ImageviewerActivity_SD.java:77`) and on the desktop
   (`widget/tool/imageviewerwidget.cpp:18-98`); iOS pages through every medium of the chat
   (`MediaGalleryViewController.swift`, `FilePreviewControllerDataSource.swift:18-123`).

## 1. What the person sees

### 1.1 Choosing and sending

- The attach sheet and the system picker take **up to 10 photos and videos** in a direct chat and in
  a group. Documents, voice notes and locations are never part of an album. The 11th is refused with
  "Up to 10 photos and videos at once".
- The preview shows them in the order they were picked: the pager, and the strip of thumbnails under
  it. In the strip a thumbnail is dragged to a new place; the item on screen has a remove control; Add
  stays while there is room. Removing the last item closes the preview with nothing sent.
- **One caption** for the whole album, in the field under the preview, at most 1334 bytes of UTF-8
  (§6); past it the field says "The caption is too long: shorten it" and Send stays off.
- With two items or more, a switch **"Group"**, on by default each time. On: the items go as one
  album. Off: they go as today, each a file of its own, the caption after the last.
- The line over Send says what goes: "Album: 5 photos, 12.4 MB" (the size in the clients' size
  format).

### 1.2 In the chat

- An album is **one entry**: the author as for a photo, the grid, the caption under it, the time and
  the marks after the caption (over the grid's bottom corner when there is no caption). Reactions go
  under it as under a photo.
- The grid follows §4.1: 2 side by side, 3 as one big and two small, 4 as 2x2, then rows of two and
  three. Each cell shows its photo cropped to the cell, or a video's first frame with the play glyph
  and the length.
- A cell keeps the states a file has today: waiting for Accept (a tap accepts that item; the album's
  menu has "Download all"), the bar while it moves, "Not sent" with Send again, "The download stopped"
  with Download again.
- An item that has not come yet is an empty cell of the same size while the album still moves (§2.6);
  after 90 s without anything of it moving, the grid is drawn for the items that are here, and an item
  that comes later takes its place again.
- The sender sees the album at once, each cell with its own progress, the caption under it.

### 1.3 The viewer

A tap on a cell opens the full-screen viewer on that item. It pages through the album's items in
their order, with "2 of 5" over it and the caption under it. A video plays in place. iOS keeps paging
through the chat's other media past the album's ends, as it does now.

### 1.4 Actions

| from | Reply | Forward (phones) | Delete | React | also |
|---|---|---|---|---|---|
| the album's long-press menu | the album | the album | the album | the album | Copy caption, Save all, Download all |
| the viewer, on the item shown | this item | this item | this item | this item | Save |

What each does on the wire is in §5. Deleting items down to one leaves a photo with the caption;
deleting the last deletes the caption too.

### 1.5 Strings

New strings in English and Russian; Arabic and Chinese in each client's wording, with its plural
rules.

| what | en | ru |
|---|---|---|
| the switch | Group | Группировать |
| the 11th item | Up to 10 photos and videos at once | Не больше 10 фото и видео за раз |
| a caption past the limit | The caption is too long: shorten it | Подпись слишком длинная: сократите её |
| the album (%1 what it holds) | Album: %1 | Альбом: %1 |
| what it holds | %1 photos / %1 videos / %1 photos, %2 videos | %1 фото / %1 видео / %1 фото, %2 видео |
| the viewer's counter | %1 of %2 | %1 из %2 |
| menu | Download all / Save all / Copy caption | Скачать все / Сохранить все / Копировать подпись |

## 2. The wire

### 2.1 The album tag

32 bytes that name an item of an album and the album it belongs to:

| offset | size | field |
|---|---|---|
| 0 | 3 | magic `4B 51 41` ("KQA") |
| 3 | 1 | version `01` |
| 4 | 8 | album id: random, the same for every item and the caption; never all zero |
| 12 | 1 | index: `00` to count minus 1 for an item; `FF` for the caption (§2.3) |
| 13 | 1 | count: `02` to `0A` |
| 14 | 1 | videos: how many of the items are videos, `00` to count |
| 15 | 1 | flags: bit 0, the album has a caption; bits 1 to 7 are 0 when sent and ignored when read |
| 16 | 16 | random, made anew for each item and for the caption |

**Reading.** 32 bytes are an album tag when bytes 0 to 3 are `4B 51 41 01`, the album id is not all
zero, count is 2 to 10, videos is at most count, and index is below count (an item) or `FF` (a
caption). Anything else is an ordinary id, and its file or text is shown as today. A tag of another
version is an ordinary id here: a later version comes with its own rules.

A random id is read as a tag once in 2^32 files at most, and then only as an album of which one item
came: after 90 s it is drawn as that one photo (§2.6).

### 2.2 Where the tag goes

The tag **is the id** the sender already chooses for each item, so it travels wherever the item does:

| item | field | made today by |
|---|---|---|
| a file to a person | the Tox file id of `tox_file_send` | the sender (§0.2) |
| a file to a group | the 32 bytes at `[8..39]` of `0x11`, `0x12`, `0x13`, `0x14` | the sender |
| a file relayed by history sync | the 32 bytes at `[8..39]` of `0x03` | copied from the file |
| the caption to a person | the msgV3 id of the text (`core/msgv3.h`) | the sender (`HelperGeneric.java:4011-4012`, `Submanagers/OCTSubmanagerChatsImpl.m:1068-1079`, `model/friendmessagedispatcher.cpp:116`) |

No packet is added and no packet changes its layout. The file reply (191, `0x45`), the delete (187,
`0x42`), the reaction (188, `0x43`), the read receipt (189), the push event key (`f:`, `gf:`) and every
dedup already take this id as it is.

### 2.3 The caption

- **To a person** the caption is a msgV3 text whose id is a tag with index `FF`: the album's id,
  count, videos and flags, and 16 random bytes of its own. The receiver joins it to the album with
  that id from the same author, whenever it comes, before or after the items. Until an item of its
  album is here, it is an ordinary text.
- **In a group** the text has no id the sender chooses (toxcore numbers it). The caption goes, as all
  three clients send it now, right after the offer of the item with index count minus 1, and the
  receiver takes the album's caption by the rule of today anchored on that item instead of on the row
  above it: **the first text of the album's author, not private and not a place, dated 0 to 5 s after
  the row of item count minus 1, when the album's flag says it has a caption.** Rows between the two
  (another item of the album, a member's text) do not matter; an album without the flag takes no
  caption. NGC hands one member's custom packets and texts over in the order they were sent (one
  send array per peer; since #406 even what goes again keeps that order,
  `khandaq-desktop/buildscripts/toxcore/toxcore/group_chats.c:6133-6140`), and the sender sends
  nothing between the offer and the caption.
  For that rule every client dates a member's file row when its offer comes (`0x11` or BEGIN), not
  when the file is written: Android does (`HelperGroup.java:8616-8617, 12018-12019`), iOS since #382
  (`OCTSubmanagerGroupsImpl.m:7514-7527`), the desktop since 0.2.95 (`Widget::startGroupFileEntry`,
  which ends §0.3, item 1).
- **For an old client** the caption is in both cases an ordinary text after the photos, sent when it
  is sent today.
- The caption carries no reply header: an album sent as a reply carries the reply on item 0 (§5.1).

### 2.4 Why the id, and not another field

| where | what an old client does with it | verdict |
|---|---|---|
| a suffix of the file name | shows it: Android keeps the raw name in the row's text (`MainActivity.java:8388, 8549`), iOS stores it as sent (`OCTSubmanagerFilesImpl.m:1476-1483`), the desktop shows the whole name; iOS drops a group file whose name and size a recent one had (`OCTSubmanagerGroupsImpl.m:7631-7636`) | no |
| a file kind of our own | iOS leaves `kind` unset for a kind it does not know (`Wrapper/OCTTox.m:4728-4737`); between two people only | no |
| bytes after the NUL of the 255-byte name | Android keeps bytes after a NUL in the middle (`HelperGeneric.java:2810-2850`), so does iOS for `0x03` (`OCTNgcGroupHistSync.m:1148-1163`): they land in the name; groups only | no |
| bytes after a `0x11` | file data for all three (`HelperGroup.java:11997`, `OCTNgcGroupFileTransfer.m:950-997`, `core/core.cpp:4198-4219`) | no |
| bytes after the 315 of a BEGIN | ignored by all three, but only chunked files carry it: no `0x11`, no `0x03`, nothing between two people | no |
| the time at `[40..43]` of `0x11`/`0x12` | written 0, read by nobody; 4 bytes, groups only, absent from `0x03` | no |
| a packet per item, as 191/`0x45` | dropped by old clients; but two new ids, a wait for items that come later (as `FileReplyWaits`, `model/air/airmessagemarks.h`), lost around a new handshake unless toxcore's resend list grows in four copies (#406: "a type yet to come" does not go again), and never relayed by history sync | possible, more parts and more ways to lose it |
| one manifest packet per album | as above, and the album is unknown until it comes | no |
| **the 32-byte id the sender chooses** | opaque to every client: kept, compared, sent back; never parsed | **chosen** |

The id is in every transport and in history sync, survives every resend because each resend passes the
same id (§2.5), is already stored by every client (§3), and costs no byte on the wire.

### 2.5 Sending

1. The album gets its id (8 random bytes, not all zero), count, videos and flags when Send is
   pressed. Items take their index in the order of the preview.
2. Each item's id is its tag, made when its row is written, and the same id goes with every offer,
   retry and resume of that file: Android already reuses the first id (`HelperFiletransfer.java:1279-1293`),
   iOS keeps `fileIdHex` for a retry (`OCTSubmanagerFilesImpl.m:597`), the desktop passes the old id to
   Send again.
3. Items are offered in index order. In a group they go through the group's file queue one after
   another, the small ones too (today the desktop sends a small file at once, `core/core.cpp:4725-4728`).
   Receivers never count on that order.
4. Two items of an album never share a file name: the later one gets `_2`, `_3` before its extension.
   iOS drops a group file with the name and size of a recent one (`OCTSubmanagerGroupsImpl.m:7631-7636`,
   `Database/OCTRealmManager.m:2481-2535`).
5. The caption: to a person, a text with the caption tag as its msgV3 id, kept by its row and passed
   at every resend; in a group, right after the offer of item count minus 1, as today for the last
   file.
6. One wake for the album (§5.6). A reply rides on item 0 only (§5.1).
7. No tag for a single item, with "Group" off, or for anything but a photo or a video.

### 2.6 Receiving

- **Parse** the tag of each file row's id (the Tox file id; the 32-byte id of a group file, live or
  relayed) and of each text's msgV3 id between two people.
- **Album key:** chat, author, album id. The author is the contact or ourselves between two people,
  and the member's key in the group (for a relayed row, the author the row names).
- **Cells by index.** The first item that comes fixes count, videos and flags. An item that says
  otherwise, or takes an index another id already holds, is shown on its own as an ordinary file.
- **Duplicates.** The same id is one item: a second copy of a file is dropped by its id as today
  (§0.3, item 3), and a chunk that comes again writes the same bytes. The album is a view over the rows
  that carry its id, so nothing is counted twice.
- **Waiting.** While fewer than count items are here, the grid is drawn for count, with empty cells.
  When nothing of the album has moved for 90 s (no offer, no chunk, no end of an item), it is drawn for
  the items that are here; an item that comes later joins it and the grid is drawn again. After a
  restart every album that is not moving is drawn for what is here. Nothing of this is stored.
- **Place.** The album stands where its earliest row stands; what others wrote between its items
  stays where it was.
- **One item left** (the rest never came or were deleted): a photo with the caption, as today.

### 2.7 Old and new together

| sender | receiver | the receiver shows |
|---|---|---|
| new, "Group" on | old | the photos one by one and the caption as a text, as today |
| new, "Group" on | new | the album |
| new, "Group" off | any | as today |
| old | new | as today: no id is a tag |
| new, relayed by any member (`0x03`) | new | the album; in a group the caption by the rule of §2.3 |

No packet is new, so nothing is dropped by an old client and toxcore's resend list (#406) does not
change.

## 3. Storage

Every client already keeps the ids the tag lives in, so **no schema changes**: the album is parsed
from the stored id when rows are read.

| | file to a person | file in a group | caption to a person |
|---|---|---|---|
| Android | `Message.ft_id_anchor_hex` (`Message.java:133-134`) | `GroupMessage.msg_id_hash` (`GroupMessage.java:93`) | `Message.msg_idv3_hash` (`Message.java:104`) |
| iOS | `OCTMessageFile.fileIdHex` (`OCTMessageFile.h:53`) | `OCTMessageFile.groupMsgIdHashHex` (`:47`) | `OCTMessageText.msgv3HashHex` (`OCTMessageText.h:40`) |
| desktop | `file_transfers.file_restart_id` (`persistence/history.cpp:466-480`, `core/corefile.cpp:604-606`) | the same column (`widget/widget.cpp:4157`) | `text_messages.msgv3_id` |

The group caption is not stored either: the rule of §2.3 reads the rows' times. iOS may keep its
`isCaption` hint for it as for a photo today.

That matters here: migrations have cost this project profiles before (Android #244, `NgcHskStore.java:13-21`;
iOS `OCTNgcKeyValue.h:15-19`), and the schemas stand at Android 10248 (`MainActivity.java:358`), iOS 47
(`OCTRealmManager.m:28`) and desktop 16 (`persistence/db/upgrades/dbupgrader.cpp:32`) and stay there.

Two writes change, not the schema: Android writes the tagged id into `ft_id_anchor_hex` when the row
is written, not at the first offer; and Android's path for a text never sent before
(`TrifaToxService.java:2940-2960`) takes the row's msgV3 id when it has one instead of making a new
one, so a caption written while the contact is away keeps its tag.

## 4. Showing

### 4.1 The grid

The grid is a function of the number of cells alone, on a canvas 600 units wide. Every cell is a
square and shows its item cropped to fill it.

- 1 cell: the item as a single photo today.
- 2: one row of two.
- 3: one big square on the left, two small ones stacked on the right.
- 4 to 10: `r = ceil(n / 3)` rows; the first `t = 3r - n` rows hold two cells, the others three. So
  4 = 2+2, 5 = 2+3, 6 = 3+3, 7 = 2+2+3, 8 = 2+3+3, 9 = 3+3+3, 10 = 2+2+3+3.
- A row of two has cells of 300, a row of three cells of 200.

Cells (`x, y, w, h`) in index order, and the canvas:

| n | cells | canvas |
|---|---|---|
| 2 | `0,0,300,300` `300,0,300,300` | 600 x 300 |
| 3 | `0,0,400,400` `400,0,200,200` `400,200,200,200` | 600 x 400 |
| 4 | `0,0,300,300` `300,0,300,300` `0,300,300,300` `300,300,300,300` | 600 x 600 |
| 5 | `0,0,300,300` `300,0,300,300` `0,300,200,200` `200,300,200,200` `400,300,200,200` | 600 x 500 |
| 6 | `0,0,200,200` `200,0,200,200` `400,0,200,200` `0,200,200,200` `200,200,200,200` `400,200,200,200` | 600 x 400 |
| 7 | two rows of two at `y` 0 and 300, then three at `y` 600 | 600 x 800 |
| 8 | two at `y` 0, three at `y` 300 and 500 | 600 x 700 |
| 9 | three at `y` 0, 200 and 400 | 600 x 600 |
| 10 | two at `y` 0 and 300, three at `y` 600 and 800 | 600 x 1000 |

Drawn at width `W`: an edge at unit `u` stands at `round(u * W / 600)`, edges and not sizes, so that
neighbours meet without a seam; then each cell is inset by 1 point (pt, dp, px) on every side that
touches another cell, for a gap of 2. The outer corners take the bubble's radius. In Arabic the grid
is mirrored: `x` becomes `600 - x - w`. `W` is the width of a single photo today: 240 pt on iOS
(`LoadingImageView.swift:131-143`), the box of `FileTransferWidget` on the desktop (240,
`chatlog/content/filetransferwidget.cpp:76-81`), `ChatBubbleUiHelper.media_thumb_max_w_px` on Android
(`MessageListHolder_file_incoming_state_cancel.java:358`).

Telegram also looks at the photos' shapes; this grid does not, so it needs nothing on the wire and
never moves when an item comes (§10, question 2).

### 4.2 On each client

- **Android:** `MessagelistAdapter.java` and `GroupMessagelistAdapter.java` give the album one row,
  with a new holder, at its earliest item; the rows of its other items and of its caption collapse,
  as a caption row collapses into its photo today (`ChatCaptionHelper.java:24-31`). Cells load as the
  file holders load a picture (`MessageListHolder_file_incoming_state_cancel.java:316-418`,
  `GroupMessageListHolder_file_incoming_state_cancel.java:668-744`). The group order
  (`GroupMessageLayoutHelper.java:48-86`) is unchanged.
- **iOS:** the controllers' data sources give the album one cell, a new subclass in the family of
  `ChatGenericFileCell.swift`, at its earliest item; the other rows are hidden the way a merged caption
  is (`merged` in the run keys, `ChatPrivateController.swift:3769-3777`,
  `ChatGroupController+Air.swift:465-467`).
- **Desktop:** one `ChatLine` per item stays (`chatlog/chatwidget.cpp:2077-2099, 2437-2472`): the
  line of the earliest item draws the grid and the caption under it, a new content in
  `chatlog/content/` beside `FileTransferWidget`, and the lines of the other items and of the caption
  draw nothing, since others may have written between them in a group. Today a caption is a line of its
  own in its photo's run (`model/air/airmedia.h:86-92`); in an album its reply and copy are the album's
  (§1.4).

## 5. Reply, forward, delete, reactions, unread, notifications

### 5.1 Reply

- **To the album** (its menu): the reply header names item 0's row, as a reply to a photo does today;
  its quote is the caption, or "Album: 5 photos" without one. A client that finds the quoted row in an
  album shows item 0's picture in the quote and goes to the album on a tap.
- **To one item** (the viewer): a reply to that item's row, as today.
- **An album sent as a reply** carries the reply on item 0 with 191 or `0x45`, as a file does today;
  the desktop and iOS already put a waiting reply on the first file only.

### 5.2 Forward (the phones; the desktop has none)

- The album: its items that are here go as a **new album** (a new album id and new ids, the same
  order) with the caption as its caption. Android forwards only to Saved Messages
  (`FavoritesChatHelper.java:444-529`), so the album goes there; iOS re-sends files as new files
  (`ChatMovableDateCell.swift:878-937`) and now as a new album.
- One item: as a photo or video, as today.

### 5.3 Delete

- For me: the album, its item rows and its caption row; one item, its row.
- For everyone (the phones): the album is the delete packet of each item (187 or `0x42`, by the
  item's id) and of the caption (by its msgV3 id or its group message id); one item is its own packet.
  Old clients delete each photo they have. The desktop receives deletes and sends none, as today.

### 5.4 Reactions

From the album's menu a reaction anchors on item 0 (188 or `0x43`, anchor type 2, item 0's id); from
the viewer on the item shown. The album shows the reactions of all its items and of its caption
together, one count per emoji, a person counted once for each emoji. Old clients react to single
photos, and those show on the album.

### 5.5 Unread and notifications

- **Unread:** an album with its caption counts as **one** message in the chat's count and in the
  "Unread messages" line.
- **One notification per album**, posted when the first of its rows comes (an item, or between two
  people its caption, which can come first, §0.2). Body "📷 Album: 5 photos", "📷 Album: 3 photos,
  2 videos", "🎬 Album: 4 videos" (videos from the tag, the rest photos); with the caption known, the
  caption on the next line. Later rows of the album change that notification silently (Android: the
  chat's own notification, `HelperMsgNotification.java:96-121`; iOS: the same request identifier;
  the desktop: no new alert), or nothing when it is gone.
- The tray, the band and the chat list say the same: the caption, else "Album: 5 photos"; in a group
  after "Name: ". Today iOS lists a photo as "Incoming file: name" (`ChatListContent.swift:51-54`).

### 5.6 Push previews (`docs/PUSH_PREVIEWS.md`)

- **One wake per album**, when item 0's wake goes today (between two people, when item 0 is queued or
  offered; in a group at item 0's first offer, or as it begins to wait). The other items and the
  caption wake nobody, also in a group, where a caption sent alone wakes today.
- The preview: `k` = `photo`, or `video` when every item is a video; `h` = item 0's event key (`f:` or
  `gf:` with its id, so an old app still skips its own alert for item 0); and four new optional
  fields, which an old receiver ignores as it ignores any field it does not know:

  | field | type | meaning |
  |---|---|---|
  | `al` | string | the album id, 16 lowercase hex |
  | `an` | int | count, 2 to 10 |
  | `av` | int | videos, 0 to `an` |
  | `ac` | string, optional | the caption, first 140 characters, cut as `b` is cut |

- The receiver shows `📷 Album: %1` (or 🎬, as §5.5) and `ac` on the next line; an old one shows
  "📷 Photo". The app skips its own notification for every row of an album whose `al` a delivered
  notification carries: iOS copies `al` to `userInfo["khq_al"]`, Android keeps `al:` + the album id
  with the event keys it remembers for 30 minutes (`PushPreviewSeen.java`).

| Event | Title | Body (en) | Body (ru) |
|---|---|---|---|
| album | `n` (in a group `g`, body after `n: `) | 📷 Album: 5 photos | 📷 Альбом: 5 фото |
| album with videos | as above | 📷 Album: 3 photos, 2 videos | 📷 Альбом: 3 фото, 2 видео |
| album of videos | as above | 🎬 Album: 4 videos | 🎬 Альбом: 4 видео |

Arabic and Chinese follow the same table in each client's wording, with its plural rules.

## 6. Limits and traffic

- **2 to 10 items**, photos and videos only.
- **Each item** within the limits of a file today: 200 MB (`TRIFAGlobals.java:142-143`,
  `AirFileEntry.swift:178-187`, `core/khandaqlimits.h:7`), prepared as each client prepares a photo or
  a video today (§0.1; iOS video transcoding in `VideoSendPreprocessor.swift`). No limit of its own on
  the album; in a group its items go one after another, so the preview shows the total size.
- **The caption** fits one message: at most 1334 bytes of UTF-8, `TOX_MSGV3_MAX_MESSAGE_LENGTH`
  (`khandaq-desktop/buildscripts/toxcore/toxcore/tox.h:312`, 1372 less the 38 of the trailer), so
  that it never goes in parts, each of which would get an id of its own
  (`model/friendmessagedispatcher.cpp:116`). The same limit in a group (under 1372).
- **Traffic:** nothing is added on the wire; one wake instead of one per photo.

## 7. Tests on every client, from one set of vectors

`media_album_vectors.py` at the repository root, as `ngc_histsync_vectors.py`: it holds the vectors
below, prints them (`--json` for the tests to copy) and checks them (`--check`). Every client's tests
use the same values.

**Tags** (hex, 32 bytes):

| name | tag | read as |
|---|---|---|
| `item-first` | `4B514101 0102030405060708 00 03 01 01 A0A1A2A3A4A5A6A7A8A9AAABACADAEAF` | album `0102030405060708`, index 0, count 3, videos 1, caption |
| `item-last` | `4B514101 0102030405060708 02 03 01 01 B0B1B2B3B4B5B6B7B8B9BABBBCBDBEBF` | index 2 of the same album |
| `caption` | `4B514101 0102030405060708 FF 03 01 01 C0C1C2C3C4C5C6C7C8C9CACBCCCDCECF` | the caption of that album (a text only) |
| `flags-unknown-bits` | as `item-first` with flags `81` | as `item-first`: bits 1 to 7 ignored |
| `count-ten` | `4B514101 FFFFFFFFFFFFFFFF 09 0A 0A 00` + 16 x `00` | index 9 of 10, all videos, no caption |
| `lowercase` | `item-first` in lowercase hex | as `item-first` |
| `index-equals-count` | as `item-first` with index `03` | ordinary id |
| `count-one` | count `01`, index `00` | ordinary id |
| `count-eleven` | count `0B` | ordinary id |
| `videos-over-count` | videos `04` with count `03` | ordinary id |
| `zero-album` | album id `0000000000000000` | ordinary id |
| `version-two` | `4B514102` + the rest of `item-first` | ordinary id |
| `caption-on-a-file` | `caption` as a file's id | ordinary file |
| `item-on-a-text` | `item-first` as a text's msgV3 id | ordinary text |
| `random` | 32 x `5A` | ordinary id |
| `short` | the first 31 bytes of `item-first` | ordinary id |

**Grids:** the table of §4.1 for n = 2 to 10, the edges at `W` = 240 and `W` = 257 (rounding), and the
mirrored cells of n = 3 and n = 5.

**Assembly**, on each client against its own storage: items in the order 2, 0, 1; the same item twice;
two ids on one index; an item with another count; nothing for 90 s, then the late item; a caption to a
person before its items, and one whose album never comes; a group caption with another item of the
album between it and item count minus 1; a text after an album without the caption flag; relayed
rows. **Sending:** the ids carry the tag and stay the same across a retry and a restart; the order;
the caption's msgV3 id; one wake; distinct names.

## 8. What each client changes

**Android**

- Picking: the sheet and the system picker stop at 10 (`MessageListActivity.java:1915-1967`,
  `MediaSendPreviewHelper.java:110-133`).
- Preview: remove, reorder in the strip, the "Group" switch and the caption limit
  (`MediaSendPreviewActivity.java:113-173`).
- Sending to a person: `insert_outgoing_file_rows` (`MessageListActivity.java:3012-3067`) writes the
  tagged id into `ft_id_anchor_hex`, which `start_outgoing_ft` then keeps
  (`HelperFiletransfer.java:1279-1293`); the caption (`send_caption_text`, `MessageListActivity.java:2270`)
  goes with its tag through `tox_friend_send_message_wrapper` (`HelperGeneric.java:4011-4012`) and the
  unsent path (`TrifaToxService.java:2940-2960`).
- Sending to a group: the rows (`GroupMessageListActivity.java:5819-5821`) take tagged ids; the batch
  and its caption go as now (`OutgoingAttachmentQueue.java:177-248, 316`).
- Push: `PushPreviewSender.java` (`forMessage` 172-199, `wakeForGroupFile` 349-366),
  `PushPreviewPayload.java`, `PushPreviewSeen.java`.
- Showing: a tag parser, the two adapters, an album holder, `ChatCaptionHelper.java` (the album
  rules), `ImageviewerActivity_SD.java` as a pager, `ChatListUiHelper.java:632-667`,
  `HelperMsgNotification.java:243-279, 921-1023`.
- Actions: `HelperMessageDelete.java`, `HelperMessageReaction.java`, `FavoritesChatHelper.java`.

**iOS**

- Picking: the group picker takes 10 (`ChatGroupInputViewManager.swift:331-336, 396`).
- Preview: remove, reorder, the switch and the caption limit (`MediaSendPreviewController.swift`); the
  order picked is kept (`ChatInputViewManager.swift:1050-1096` sends photos before videos today).
- Sending to a person: the tagged id instead of nil (`OCTSubmanagerFilesImpl.m:265-270`) and in
  `stampNewFileIdHexOnMessage` (`:2022`); the caption's id instead of a new one
  (`OCTSubmanagerChatsImpl.m:1068-1079`).
- Sending to a group: the tagged id instead of `generateMsgIdHex` (`OCTSubmanagerGroupsImpl.m:1473`);
  the caption from the offer block of item count minus 1 (`ChatGroupInputViewManager.swift:597-645`).
- Push: `OCTPushPreview.m`, the wakes (`OCTSubmanagerChatsImpl.m:525-550`,
  `OCTSubmanagerGroupsImpl.m:4597-4614`), `pushextension/PushPreviewContent.swift` (`messageBody`
  360-377).
- Showing: `ChatPrivateController.swift` and `ChatGroupController.swift` (cells; the caption rules at
  1242 and 1440), the album cell, `MediaGalleryViewController.swift` (the counter),
  `ChatListContent.swift:51-54`, `NotificationCoordinator.swift` (387-398, 572-588, 651-670, 725-768).
- Actions: `ChatMovableDateCell.swift:878-937`, deletes (`OCTSubmanagerChatsImpl.m:1562-1583`,
  `OCTSubmanagerGroupsImpl.m:5359-5420`).

**Desktop**

- Choosing: the "Send N files?" dialog (`OutgoingFileList`, `chatlog/content/filetransferwidget.cpp:1076-1194`)
  gets the switch, reorder, remove and a caption field; `offerFiles` and `sendPreparedFiles`
  (`widget/form/genericchatform.cpp:865-895`) send an album.
- Sending to a person: `CoreFile::sendFile` (`core/corefile.cpp:193-235`) takes the tagged id through
  its `fileId`; the caption's id at `model/friendmessagedispatcher.cpp:116`.
- Sending to a group: the tagged id at `core/core.cpp:4730`, the album through the queue in index
  order (`core/core.cpp:4725-4728`), the caption held for item count minus 1 (`captionFile`,
  `widget/form/groupchatform.cpp:1092, 1110`).
- Receiving: a member's file gets its entry, index and time at its offer, before the write
  (`widget/widget.cpp:1062-1100, 4150-4194`; `model/sessionchatlog.cpp:913-922`). This alone fixes the
  caption row of §0.3, item 1, for single photos too.
- Showing: `chatlog/chatwidget.cpp` (`renderItem`, `renderFile`, `isCaptionOf` 2512-2526),
  `chatlog/chatmessage.cpp:310-345`, the grid content, `model/air/airmedia.cpp:206-222`,
  `widget/tool/imageviewerwidget.cpp` (previous and next), `widget/air/airsource.cpp:518-531` and
  `widget/air/airstrings.cpp:1540-1567`, the alerts (`widget/widget.cpp:2865-2870, 3976-3980`,
  `model/notificationgenerator.cpp:206-240`).

## 9. Rollout

1. **The contract:** this document and `media_album_vectors.py`.
2. **The three clients in one wave**, each with the tests of §7.

Each piece is safe alone, in any order, because nothing new is on the wire:

- a receiver ships first: no sender tags yet, nothing changes;
- a sender ships first: old receivers see the photos and the caption as today, and one push instead
  of several;
- the desktop's fix of §0.3, item 1 helps single photos on its own.

What a person notices before the wave is complete is only that an album from a new client is a grid
on some receivers and a row of photos on others.

## 10. Open questions

1. **An explicit caption link in groups.** The group caption leans on order and the 5 s window
   (§2.3); a packet `0x46`, free in every client (album id, the text's message id), would name it. A member who gets the
   last item after the caption (a BEGIN sent again to one who came later) sees the caption apart, as
   today. Recommendation: not in this wave; add it only if mispaired captions show up, with its place
   in toxcore's resend list.
2. **Telegram's shapes.** Telegram lays out by the photos' proportions. That needs each item's width
   and height before the items come, that is a version 2 of the tag. Recommendation: squares now.
3. **Photos to groups are sent full size by Android and the desktop**, 1600 px and 900 KB by iOS. Ten
   photos of 4 MB go to every member. Recommendation: in this wave "as today"; then the same
   preparation on all three for groups (the desktop has the function, unused).
4. **Unread as one or as N.** Counting each item is the other choice, and the cheaper one: today
   every client counts rows. Recommendation: one, as the owner asked for one notification.
5. **Forward on Android** reaches only Saved Messages; forwarding to a chat is a task of its own.
6. **The viewer on iOS** pages through the whole chat; Android and the desktop page through the album
   only. Recommendation: keep both.
7. **The 90 s** before a waiting album is drawn for what is here matches the senders' caption watcher
   (`OutgoingAttachmentQueue.java:251-254`). Recommendation: keep it.
