# Files up to 2 GB

Version 1, 3 December 2026 (task 14). This is the contract the three clients follow for files up to 2 GB in a chat with
a person and in a group:
- the limits;
- the group protocol for a file over 200 MiB;
- storage, resume, cancel and retry;
- progress, speed and time left;
- the texts, the old clients, and the tests;
- a file of theirs before its bytes are here, drawn as media, and why one stopped (section 11, task 24, 6 December
  2026);
- a send to a group that asks first by the time it takes, not by the size of a file (section 3, task 24, D2, 9 December
  2026);
- the time a group's file was sent, in the packets that start it, and the moment every member dates it by (section 12,
  GRP-24, 15 December 2026).

The rules are given as a reference implementation with vectors in `tools/large-files/build_large_file_vectors.py`. That
script writes `large_file_vectors.json`, and the tests of each client read that file. Run it with `--check` to compare
the file with what the script writes. Numbers are taken from the code at `7dec5db5d`.

The decisions were taken on 3 December 2026:
- group protocol: option A (section 3);
- receiving and sending v2 ship in **one** release, together with personal chats up to 2 GiB;
- a swarm (members serving each other) comes later, as a part of its own.

## 1. Where the clients stand (audit)

**Personal chats** use Tox file transfer: a 64-bit size, a file id and `tox_file_seek`. The protocol allows 2 GB; the
limits are in the clients:

| Client | Limit | Where |
|---|---|---|
| Android, outgoing | 200 MiB | `KHANDAQ_MAX_FILE_TRANSFER_BYTES`, `FT_OUTGOING_FILESIZE_FRIEND_MAX_TOTAL` |
| Android, incoming | an offer of 200 MiB or more is cancelled. The check is `>=`, while the outgoing one is `>`, so they disagree by one byte | `MAX_ALLOWED_INCOMING_FILESIZE_BYTES`, `MainActivity` |
| Desktop | 200 MiB | `khandaqlimits.h` |
| iOS, outgoing | no cap for a file | none |
| iOS, video | made smaller from at most 500 MiB, down to 200 MiB | `VideoSendPreprocessor` |

**Groups** use NGC custom packets:
- BEGIN `0x12`, CHUNK `0x13`, REQUEST `0x14`;
- chunk payload 36,952 bytes; numbers big-endian;
- every shipped receiver drops a BEGIN over 200 MiB without a word, and the sender sees "sent" (the audit, before v2:
  the v2 offer of section 3 carries a file over 200 MiB, which every client takes from 0.2.102, section 8).

The sender paces at 512 KiB/s direct and 64 KiB/s when a member is reached over a TCP relay, times the number of
members. 2 GiB to one member takes about 68 minutes direct and about 9.1 hours relayed.

**What part 2 changes on each client:**

- **Android**
  - The group request budget (`NgcFileNackBudget`, 24 requests) lasts for the whole life of a file.
  - After a restart the sender began again at chunk 0. Since 27.12.2026 (MED-16) it goes on after its BEGIN from
    the chunk its send kept, once every 32 chunks (section 5).
  - A REQUEST is served by reading the stream from the start (`skipFully`).
  - The watchdog of an incoming group file runs on the main thread, loads every message of the group, and waits up to
    2 s per member.
  - No wake lock is held during a transfer.
  - Group chunks do not refresh the activity mark of the battery-saving mode.
  - An incoming video takes up to 3 times its size on disk (the store, `_vthumb`, `_play`).
  - The speed of the old view is counted from position 0, so it is wrong after a resume.
  - The old progress overlay is never seen. `ChatTransferProgressHelper.bindMediaOverlay` and `formatProgressLine`
    (binary MiB/s, the strings `file_transfer_progress_format` and `file_transfer_progress_with_speed`) still draw
    it, but every file layout is an Air entry: in the same pass it hides `ft_transfer_overlay` (LEGACY) and writes its
    own size and note over the row's. The overlay still costs an inflation, and `wrapPreviewWithOverlay` puts the
    preview of a photo or a video under way in a frame of its own, which `AirFileEntry.boxOf` allows for. Taking it
    out changes the frames of every media row, so it waits for a commit of its own, checked on screen.
  - An incoming group file has no Cancel.
  - Fixed already in part 1: a copy out of the store cut short by a full storage (`WholeFileCopy`), and
    `MiByte_BYTES = 1014 * 1024`.
- **Desktop**
  - A finished group file is read whole with `readAll` and passed on as a `QByteArray`. Qt 5 cannot hold 2 GiB there.
  - Parts are deleted after 60 to 120 s of silence.
  - Nothing of a member's file resumes after a restart (section 11.2). Since 13.12.2026 a file of ours that did not
    go whole goes again from its start once the group can take it, as on Android, and its entry waits in transit
    until then: it said "Not sent" after a start, though it had said it would go on its own.
  - Write results go unchecked (`corefile.cpp`).
  - A group without the right to write drops a paste or a drop without a word.
- **iOS**
  - The stall watcher and `kDownloadStallTimeout` deleted the `.part`, so a 1:1 transfer could not resume. Since
    17.12.2026 a stall pauses it and keeps the part (section 5).
  - By the code, a group file of ours sent straight read as sent after a restart: the start took it for a member's
    file that had come whole and marked it ready, and it went on only through the requests of a member that kept a
    part. One from the queue of files that wait for their group went again from its first chunk. Since 27.12.2026
    (MED-16) both wait for their group after the start and go on after their BEGIN from the chunk their send kept,
    once every 32 chunks (section 5).
  - In the background the app has about 25 to 30 s.
  - The sender writes to Realm twice per chunk, on the main thread.
  - A group part is deleted on dealloc.
  - `moveToUploads` runs before the size check.
  - `updateEta` and `updateBytesPerSecond` are empty.

**Part 1 (the urgent part), MED-14:**
- Every client refuses a file over the limit at once, with its name, its size and the limit, and without the sound of a
  send.
- Android shows a group file's entry from Send on.
- iOS names what it could not take.

## 2. Limits

**The cap.** There is one cap per client, for both kinds of chat and both directions:
`KHANDAQ_MAX_FILE_TRANSFER_BYTES = 2 GiB = 2,147,483,648`.
- Android: `TRIFAGlobals`.
- Desktop: `khandaqlimits.h`.
- iOS: one constant in objcTox, which the app reads (`AirFileLimits`).

A file of exactly the cap goes; one byte more is refused. The sender refuses before anything is copied, and the
receiver refuses at the offer. Android's incoming `>=` becomes `>`.

**The words.** The limit is said as `shownBytes(cap)`: a cap of whole GiB or MiB is written in the decimal units used
for every size, so 2 GiB is "2 GB" and 200 MiB is "200 MB". Vectors: `shownBytes`.

**A file of 2 GiB on Android.** It would reach the Storage Access Framework path, because
`file_size < FT_OUTGOING_FILESIZE_BYTE_USE_STORAGE_FRAMEWORK` (2 GiB). That path builds a `java.io.File` from a content
URI and cannot be resumed. It goes: every file is copied in chunks (section 4).

**Other limits:**
- iOS video: originals of up to 2 GiB are made smaller to at most 200 MiB, and the 600 s length limit goes. Making a
  video smaller is a choice about size, no longer a gate.
- What comes without a tap: "Automatic download" below.

**Free space.**
- Before an accept, an outgoing copy or a transcode, the device needs size + max(5 %, 100 MB) free (vectors:
  `freeSpace`).
- Otherwise the file is refused with words (section 7).
- A copy is never left cut short.

**Verdicts.** Vectors: `verdicts`. A size of 0 is "empty"; over the cap is "tooLarge". Otherwise a person gets "send",
and a group gets "v1" up to 200 MiB and "v2" above.

**An empty file.** A file of 0 bytes is refused at once, to a person and in a group, on every way a file is chosen
(File, a share, a forward, the send of picked media), before the core takes it:
- It is named, in words of its own (section 7), never as too large.
- Nothing of it goes, and no sound of a send plays for it.
- The other files of the same Send go.
- Android counts a file whose provider gives no size by its copy (section 4). Its entry stands from Send while it is
  copied, and goes with those words once the copy ends before its first byte.

### Automatic download

One rule on every client, for a person's file and a group file alike. A file of theirs either comes by itself or waits
for a tap on Download, which says its size. "By itself" means the receiver accepts a person's offer, or keeps the chunks
of a group file and asks for the missing ones, with no tap. A tap takes any file up to the cap. The settings rows (their
names, order and place) belong to the settings work (task 19C); this is what each choice means.

| Choice | Comes by itself |
|---|---|
| Never | voice notes only |
| Wi-Fi only (phones) | on Wi-Fi, up to the phone limit; elsewhere voice notes only |
| Always (phones, the default) | up to the phone limit, on any network |
| Small files (computer, the default) | up to the size set there (1 to 4000 MB, 200 MB at first), at most the cap |
| Always (computer) | up to the cap |

- **The phone limit** is 200 MiB (209,715,200 bytes), said "200 MB": the v1 cap of a group file. In a group, a file
  every member can get (v1) comes by itself, and a v2 file waits for a tap on a phone. Constants: Android
  `KHANDAQ_V1_FILE_TRANSFER_BYTES`; iOS `AirAutoDownload.phoneLimit`.
- **A computer's limit is the person's.** A computer has the disk for it, and no metered network to guard, so it has no
  Wi-Fi choice either. A size set over the cap counts as the cap. The field counts MB of 1,000,000 bytes, so its first
  200 MB is 200,000,000 bytes, 9.7 MB under the phone limit; both are said "200 MB".
- A file of exactly the limit comes; one byte more waits.
- **A file of one packet** (up to 36,701 bytes, which a group pushes whole to every member, live or relayed from the
  history) follows the rule too: one it does not take keeps nothing, and its entry waits for the tap, which asks its
  sender as for a file of chunks (decision of 10.12.2026; under Never only a voice note of one packet comes).
  On Android (28.12.2026) one that comes as a BEGIN and its one chunk (the answer to that tap, or a send of its
  sender) asks for its chunk by itself once its BEGIN is here, as a file of chunks asks for those it misses
  (section 5); a live one whose BEGIN is not here in this run, after a restart too, waits for the tap whatever
  its sender.
- **A voice note** (a name ending in `.file.m4a` by the one rule of design/DESIGN.md "Files, voice and calls on the
  phone", up to 4 MiB) comes by itself under every choice and on any network, in a person's chat and in a group. A
  larger one is a file like any other.
- **Khandaq Community:** a file of another member comes only on a tap, under every choice, a voice note too
  (SPEC-community, item 6). A file that came whole without a tap (one packet of up to 36,701 bytes, or one a member
  relayed from the history) keeps nothing either: its entry waits for the tap, which asks its sender, for a relayed
  one the author it names (REQUEST `0x14`), or a member that holds it when its author signed it
  (DESIGN-ngc-signed-history-sync.md section 12). Every sender keeps a file of one packet for such a request as it keeps a
  file of chunks, by its path, and answers it with a BEGIN and its one chunk, read again from the file (decision X-5,
  10.12.2026).
- **A row of the history** of a file in chunks (the row a record makes of a file before its bytes,
  DESIGN-ngc-signed-history-sync.md section 12 rule 5) follows the rule too, with cases of its own, on every client
  that takes records. It comes by itself only while fewer than 4 rows of the history of its chat are coming: a serve
  brings up to 64 records, and the network, the battery, the members that hold the files and a phone's memory take
  them 4 at a time. Past them, in a new member's session, and, for a row that does not keep its author's signature,
  with its author not in the group as its record comes, a row that never asked here waits for a tap, after the app
  starts again too; one that asked here, by itself or on a tap, waits for a tap no more, given up or after a restart
  too. A row is coming from its first ask, by itself or on a tap, until its bytes are whole or it stops; a tap is
  never refused, and counts. A BEGIN takes such a row only when it asked here, whatever the count: one that comes,
  one tapped, one given up, one that asked before a restart, and one tapped before a restart, by the downloads
  setting; one that never asked, or that waits for a tap, it takes not, even under the count. A row that only this
  rule or a hidden member keep back as its record comes does not wait for a tap, and comes by itself once they take
  it, under the count; and a row that asked here, is not whole and did not stop asks again by itself after a restart,
  by this rule and under the count; each when it is drawn or its author or a source comes. Android since 27.12.2026
  (`GroupFileRecordClient.COMING_MOST`), iOS since 27.12.2026 too (`kOCTGroupFileRecordFetchesMost`); the desktop
  takes no record yet.
- **A file that waits tells its sender** (Android, 30.12.2026): a member's group file of more than one chunk that
  waits here for a tap answers its sender's BEGIN with a STOP, unless that member is hidden here, so that the chunks
  of that send, which nothing here keeps, stop coming (section 5). The file is not stopped: its tap asks for it as
  before.
- A file that would come by itself needs the free space of this section too; without it, it waits with the words of
  section 7.
- **The choice (SET-10, 13.12.2026).** One choice a client, for a person's file and a group file alike, and nothing
  beside it: from least to most, Never, Wi-Fi only, Always on a phone, Always the default; Never, Small files, Always
  on a computer, Small files the default with its size at 200 MB (a field of 1 to 4000 MB). Vectors: `downloadChoice`.
- **Android's older switches** (Advanced > Files: pictures up to 12 MiB, videos and all files up to 200 MiB) narrowed
  a person's file alone, so a person's file and a group file followed two rules. They are gone into the choice
  (decision of 13.12.2026): an install with all files on keeps its choice; one with all files off gets Never, whatever
  pictures and videos said, so that nobody gets by itself more than they chose. Vectors: `olderSwitches`.
- A folder chosen for a contact on the desktop takes that contact's files by itself under every choice, up to the
  computer's limit.

Vectors: `autoDownload` (the phone limit and the voice note size are in `constants`), `downloadChoice`, `olderSwitches`.

| Client | Today | Changes |
|---|---|---|
| Android | the rule, for a person's file and a group file (MED-17); since 12.12.2026 a file the history sync relays and the rule does not take waits for its tap (it was refused with no entry), and the tap on a file of one packet asks its author (REQUEST 0x14); since 27.12.2026 a row of the history in chunks comes by itself only while fewer than 4 of its chat are coming, and one of a new member's session waits for its tap | none |
| iOS | the rule for a person's file and a group file (inbox #106), the same function for both since 10.12 (MED-17: a voice note of a person comes on any network); Khandaq Community's waits for a tap whatever its size, a voice note too, and is fetched on it, the person's from then on (decision X-5, 10.12); one that came whole without a tap (one packet, or relayed by the history sync) keeps nothing and waits for the tap too, and a file of ours of one packet is kept for a member who asks, from the history too, by its path, and goes as a BEGIN and its one chunk; one that came by itself before waits for Show; a row of the history in chunks comes by itself only while fewer than 4 of its chat are coming, and one of a new member's session waits for its tap | none |
| Desktop | the rule for a person's file and a group file (inbox #106); Khandaq Community's is fetched on the tap, as on Android, of any size (X-5, 10.12.2026; it came and was held until Show up to 200 MiB) | none |

## 3. Groups: the v2 offer

Up to 200 MiB a file goes as v1, as today, so every member gets it.

**Packets.** Above 200 MiB the sender uses version `0x02`. Every shipped client takes a file packet only with version
`0x01` (Android `MainActivity`, the branch of `0x11` to `0x14`; iOS `OCTNgcGroupFileTransfer.m`; the desktop
`core.cpp`; DESIGN-ngc-signed-history-sync.md section 5), so it drops `02 12`, `02 13` and `02 14` without a word. The
three ids are reserved in section 5.1 of that document. All numbers are big-endian.

- **BEGIN `02 12`**, 355 bytes:

  ```
  magic(6) 66 77 88 11 34 35 | 02 | 12 | msgId(32) | flags u32 | name(255, zero padded)
  | size u64 | chunkPayload u32 | chunks u32 | sha256(32) | noticeHash(8)
  ```

  - `sha256` is the hash of the whole file. The receiver checks the assembled file with it, including after a restart or
    a resume.
  - `noticeHash` is the first 8 bytes of SHA-256 over the UTF-8 bytes of the notice text, exactly as sent.
  - `flags` is 0 for now. A receiver ignores bits it does not know.
  - The vector `beginV2` gives every byte.
  - Fields may follow its 355 bytes, the caption of section 11.4 (GRP-37, which no client writes yet), the
    BEGIN with them within 37,000 bytes. A receiver reads the 355 bytes at their offsets, whatever follows.
- **CHUNK `02 13`** and **REQUEST `02 14`** have the layout of v1:
  `magic | 02 | 13 | msgId | u32 index | u32 len | payload`, and `magic | 02 | 14 | msgId | n | u32 indices`, at most
  256 indices.
- **STOP `01 15` and `02 15`**, 40 bytes, in the version of the file it names (MED-16):

  ```
  magic(6) 66 77 88 11 34 35 | 01 or 02 | 15 | msgId(32)
  ```

  - A member that gets a file and stops it says so to a member that sends it, to that member alone, as a lossless
    private packet. Section 5 says when it goes and what the sender does.
  - A STOP is exactly 40 bytes and comes to one member. One that comes to the whole group is dropped.
  - The vectors `stopPacket` and `stopParse` give every byte, and what is not a STOP.
  - Clients before it drop a STOP: Android and the desktop by its id, and iOS since #1983. iOS before #1983 takes
    `01 15` for data of a file (section 5, Not handled).

**Numbers.** `chunks = ceil(size / 36,952)`, which is 58,116 for 2 GiB. A receiver refuses a BEGIN whose size is over
the cap, or whose `chunks` or `chunkPayload` does not match its size.

**The notice for old members.**
- The sender sends a text in its own language, with the name isolated (section 7):
  `name (1.2 GB): update Khandaq to get this file.`
- In a group where DESIGN-ngc-signed-history-sync.md section 12 rule 7 decides for the file as an attempt of its send
  begins, the notice goes to each member alone, as a private text of the group, right after each BEGIN that goes to
  that member: in each attempt of the send, to a member that comes while it goes, and in a send to a member that
  asked for the file. Nothing goes to the group, so a member the file does not go to gets no notice either. The way
  of the notice is taken once, as an attempt begins, and kept to its end. A notice longer than the 1,371 bytes a
  private text holds goes to no member: the member's toxcore would never take it, and would hold back all that
  follows it.
- Elsewhere it goes as one ordinary group text, right after the BEGIN of the first attempt that sends it so.
- An old client shows this text: the file is not lost without a word.

**The new receiver and the notice.** The new receiver hides the text whose hash a v2 BEGIN named, one that came to
the group and one that came to it alone:
- if that BEGIN came before the text, or within 10 s after it, the text is hidden;
- otherwise the text is shown 10 s after it came.

A new client therefore holds such a text back for up to 10 s, and the notification of a text waits with it. Vectors:
`notice`.

**Order (checked in toxcore before any code).**
- A group text (`GP_BROADCAST`) and a lossless custom packet (`GP_CUSTOM_PACKET`) both go through
  `gcc_send_lossless_packet`. They take one `send_message_id` sequence per peer connection (`group_connection.c`,
  `add_to_send_array`). So do a text to one member alone (`GP_BROADCAST` of `GM_PRIVATE_MESSAGE`, to its connection)
  and a lossless custom packet to it alone (`GP_CUSTOM_PRIVATE_PACKET`).
- The receiver hands them over in that order: `gcc_handle_received_message` keeps a later id in `recv_array` until the
  gap is filled.
- So on one connection the BEGIN comes before its text.
- The 10 s rule covers what this does not:
  - a member confirmed between the two sends, who gets the text without the BEGIN;
  - a text that comes through history sync from another member.

**Asking before a long send.** A send to a group asks first, once for the send, when the time it takes at the pace of
the sender is more than 15 minutes (900 s), whatever the size of its files (task 24, D2, decided by the owner on 9
December 2026):
- seconds = ceil(max(size × members / 524,288, size / 65,536 when a member is reached over a relay)), where size is
  the bytes of the whole send and members those it goes to now, at least 1;
- that is how the pace counts it: 512 KiB/s for all the packets of group files, a packet once a member, and 64 KiB/s
  for what goes over relays, a packet once;
- 15 minutes, because the threshold before D2, a file of more than 500 MB, took 954 s to one member direct: for one
  member the question comes about where it came (from 472 MB direct, from 59 MB over a relay), and for many members
  it comes as they multiply the time. A video of 155.1 MB goes to 3 members in about 15 min without a question; to
  186 members it takes about 15 h 17 min, and asks;
- the time is an estimate and is said as one, in the words of section 6, as the time the send takes to reach everyone
  it goes to: "About 15 h 17 min to reach everyone.", and "More than a day to reach everyone." past a day. The words
  hold for one file and for several;
- the question, "Send to the group?", says the name and the size of the file when the send holds one, then the time,
  and offers Send, Send in a personal chat and Cancel;
- Send in a personal chat opens a list of people only (no group, no Khandaq Community, no Saved Messages); the files
  go to the one chosen as a person's files, at the pace of a personal chat, with the caption of the send;
- the button is there only when every file of the send fits a personal chat; otherwise the sheet says "A personal
  chat takes files up to %1." in its place. A person blocked on this device is not sent to: the sheet says so;
- it asks for files a person chose for the group: picked (the gallery or the library, the camera, File, the
  paperclip), pasted, dropped, or shared from another app. A voice note and a video message recorded in the chat go
  as before, and so do Forward and Send again: a question there is a part of its own;
- a video the client makes smaller before it goes (iOS) counts with the size it is expected to have once made smaller
  (the estimate of its export), or its own size when it goes as it is;
- the members and the relay are read when the send is asked for; the time is not said again while the files go.

Before D2 a send asked only when it held a file of more than 500 MB; while v2 sending is off a group takes 200 MiB, so
nothing asked, and 155 MB to 186 members went without a question (section 11).

Vectors: `longSendAsk` (the threshold and both paces are in `constants`: `longSendAskSeconds`, `paceBytesPerSecond`,
`relayPaceBytesPerSecond`).

**Later:** members who hold the whole file serve the REQUESTs of others (a swarm).

## 4. Storage

**Never whole in memory.**
- Every read and write goes in chunks of at most 256 KiB, or one chunk of the protocol: the copy, the transcode, the
  assembly, the hash, the preview and the export.
- Desktop: a finished group file goes on as a path to the assembled file, and `HeldFiles` keeps paths.
- iOS: no `Data(contentsOf:)` of a user's file.

**At the receiver.**
- A part file sized in advance, and a bitmap of the chunks that came (`.rxmap`, as on Android): 7.3 KB for 2 GiB. It is
  written every 16 chunks and on pause.
- Both survive a restart on all three clients.
- At start, parts without a row, and parts older than 7 days, are deleted.
- iOS keeps parts out of the iCloud backup (`isExcludedFromBackup`); a received file is in it like any other.

**Copies.**
- An outgoing copy is moved onto its place only when it is complete.
- A copy out of the store is whole or deleted (Android `WholeFileCopy`).
- A file whose provider gives no size, or a wrong one (a file the media scanner has not finished), is counted by its
  copy: the copy stops at the cap and the refusal says the real size. Part 1 does this on Android for a person and a
  group. Only a file whose stream ends before its first byte is called empty.
- Android takes a video's frame from a stream of the store, not from a whole copy. This is an assumption: it is to be
  measured with `MediaDataSource`.
- A copy into Saved Messages never runs on the main thread. Android copies a file sent in Saved Messages and the files
  of Forward to Saved Messages on the thread of the outgoing copies, one at a time, so a caption still comes after its
  files; a copy still running after 1 s says "Saving to Saved Messages", and one that fails says "Could not save 1 of 1
  files to Saved Messages", the words of a share there. A file over the limit or without room is refused at once, as a
  file sent to a person. iOS copied on the main thread (`storeSavedFileByCopying`, Forward to Saved Messages);
  within its container APFS mostly clones a file, but a clone is not certain (another volume, a file of iCloud Drive
  not yet on the device), so its part 2 moves these copies off the main thread, the row written back on it, and the
  share extension copies a file it reads by URL as a stream instead of `Data(contentsOf:)`. The desktop (part 2, G6)
  copies a file kept in Saved Messages, a voice note recorded there and the files of Forward to Saved Messages on the
  threads of the files of the user, one at a time, into a folder of the profile beside its files (`<profile>.saved`,
  which goes and is renamed with it), whole or not at all, with the same words and the same refusals.

## 5. Resume, cancel, retry, the network, the background

**Resume.** After a cut, a change of network or a restart, a transfer goes on from the byte or chunk it reached, never
from zero while the part is there.

- **Personal chats**
  - The same file id is kept, and the receiver seeks.
  - iOS pauses instead of cancelling on a stall, and keeps a `.part` whose file id may come again. A file of theirs
    that brings no chunk for 90 s (a pause of the person's or of the sender's is none) waits for the connection with
    its bar and its part until it is offered again, as on Android: the time its sender has to offer it again counts
    from the next connection, as the sender only paused it. A download held in memory, as an avatar, is cancelled.
  - The desktop checks its writes.
- **Groups**
  - The sender keeps on disk each `msgId` with its path, its size and the chunks sent (Android `kqngcsend_`; the
    desktop and iOS gain it). What each keeps now: Android the mark `kqngcsend_` until a file went whole, and with
    it the last chunk its send reached, `kqngcresume_`, written once every 32 chunks while the file is pending and
    removed with the mark (MED-16, 27.12.2026); iOS the row's `groupPendingSend` while a file waits for the group,
    and with it the last chunk its send reached, `kqngcresume_` in the profile under the group and the file, written
    once every 32 chunks while the file goes and removed once it went whole or was cancelled (MED-16, 27.12.2026);
    the desktop its row in the history, PAUSED from its entry until it went whole, was cancelled or failed
    (13.12.2026). After a restart a file goes again from its start on the desktop. On iOS, by the code, a file of
    ours sent straight read as sent after a restart: the start took it for a member's file that had come whole and
    marked it ready, and it went on only through the requests of a member that kept a part; one from the queue of
    files that wait for their group went again from its first chunk. Since 27.12.2026 such a file waits for its
    group after the start, as one queued for it, its entry "Waiting for the connection" with its progress, and once
    somebody can get it, it goes on as on Android; the chunks a member asked for of it after the start go once, those
    before its place by the resend of the send and the others with the send. On Android it goes on
    after its BEGIN from the place its send kept last, the chunks sent since that place going again, and a member
    asks for what it missed; it went again from its start, and in a walk a member on iOS with 181.5 MB of a file
    of 215 MB got nothing new for 5 min 38 s after the app on Android was stopped and started again, while the
    chunks it had came to it a second time. In a walk with the place kept (27.12.2026), the app on Android stopped
    at 80 % of a file of the same size and started again, its send went on from the chunk it had kept, 4672 of
    5818, and the file came whole on iOS by its hash 1 min 50 s after the app was back. On Android (MED-16,
    24.12.2026) a file that waits for a member, all of
    them gone, goes on from the chunk it reached in this run once one is back, after its BEGIN, and a member asks for
    what it missed; it went again from its start. On iOS (MED-16, 24.12.2026) a file of ours, one of one packet too,
    stops before its next packet once its group has had no member to send to for 5 s (none confirmed by toxcore but
    this device, or our own node offline: toxcore keeps the members confirmed for a while after the network goes),
    and waits in the group's queue, its entry "Waiting for the connection" with its bar and Cancel. Once one is there
    it goes on from the chunk it reached in this run, after its BEGIN, and a member asks for what it missed. A member
    away for less than 5 s stops nothing. It went on to nobody, at the pace of one member, to its end, and was marked
    sent.
  - On iOS a request for a file here is answered, and each packet of a send of it goes, only while the group's number
    still names the group of the file, as on Android and the desktop; a packet to one member alone, only while its
    peer id still names that member. A request that waits for its file to be found keeps the key of the member that
    asked; the file goes to that member, or nowhere (28.12.2026).
  - It serves REQUESTs for 24 h, not 10 min, and serves each one by seeking to the offset. In a private group it
    serves them only as DESIGN-ngc-signed-history-sync.md section 12 rule 7 says for the author (28.12.2026, a
    contract both phones have; Android weighs it in `GroupFileHolderServe.authorServes`). A `02 14` of a file of v2
    goes by that rule too, by the time its row shows in place of the signed `ts`, as no one signs a file of v2.
    On Android (28.12.2026) its own send there goes by that rule too, at its first send, a send again and its
    resume: its BEGIN and what follows it go only to a member the author would answer there, asked before each
    packet (`GroupFileHolderServe.ownSend`), and the send waits while none of them is online. A file of one packet
    goes so too while the first sight of that rule decides for it (`OwnSend.holds`): as its BEGIN and its one
    chunk, in place of its `01 11` to the group.
    A member removed there, kicked or banned while that send goes (our removal, toxcore's kick naming its key, a ban
    that came to hold here) gets nothing more of it, to its end, also once back in the group
    (`GroupFileHolderServe.memberExcluded`, 29.12.2026); each packet asks again, right before it goes to toxcore,
    whether it goes to each member, so that one banned while the packet waited for the pace gets none of it
    (`PeerSendTargets.goesNow`).
    On iOS (29.12.2026) its own send of a file there goes by that rule too, at its first send, a send
    again and its resume (`OCTGroupFileOwnSendRule`): from the first packet the rule decides for, the file goes only
    to the members the author would answer there, to each alone, and nothing more of it to the group. The rule and
    the group's privacy are asked before each packet and again as the pace lets it go, so a ban or a removal of a
    member there and a change of the group's history for new members count from the next packet; once the rule no
    longer decides, the file goes on alone to each member online to the end of the send. A member it goes to for the
    first time in the send, or again, gets its BEGIN and its `02 52` first; one that stopped it gets nothing more
    until it asks again. While none of them is online the file waits in the group's queue; a send with none for 5 s
    stops and waits there, and goes on from the chunk it reached. A file of one packet goes so too, as its BEGIN and
    its one chunk, in place of its `01 11` to the group, when the rule decides for it as its send starts or as the
    pace lets its `01 11` go.
    A send to one member, the whole file again or the chunks it asked for, goes to that member only while its peer
    id names the key it named as the member asked: Android (28.12.2026) reads that key as the request comes and
    asks before each packet; the desktop finds the member by that key before each packet.
    On Android (29.12.2026) such a send, of our file or of another member's held here, goes only while
    DESIGN-ngc-signed-history-sync.md section 12 rule 7 lets the file go to that member, asked before each packet as
    for our own send (`GroupFileHolderServe.toMember`): a member removed there, kicked or banned while it goes gets
    nothing more of it, and the send ends as it does once its member left.
    On iOS (29.12.2026) such a send, of our file or of another member's held here, goes so too: what that rule says
    of it is read on the main thread as the request is answered, the first sight of that member and a ban of it with
    it, after a restart too (`memberSendRuleBlock`, `serveTheirFileAtPath:...rule:`), and asked before each packet as
    the pace lets it go; once it no longer lets the file go to that member, nothing more of the send goes to it.
  - The receiver keeps its part and its bitmap, and asks for what is missing when the sender is back. On iOS (MED-16,
    24.12.2026) a member's file whose sender is not in the group keeps its part and waits for them, its entry
    "Waiting for the connection" with its bar and Cancel: it sends no request and counts no silence meanwhile, and
    once they are back it asks at once for what it misses, from its first missing chunk, with a new window of
    requests. It is given up after a minute without a packet of its sender while they are in the group (a chunk or a
    BEGIN that comes again counts, as on Android), after 24 hours of waiting, or without room for what it misses and
    max(5 %, 100 MB), looked at when the wait starts, each minute of it and before it asks again ("Not enough space"
    says so). At most 16 files come at once, those that wait counted; a restart of the app still ends them. Its
    sender is in the group only as a member toxcore has confirmed, as Android and the count of members have
    them: toxcore drops a member silent for 58 s and lists them again at once, unconfirmed, while it tries to reach
    them (the saved members of a group this device is left alone in, the announces of a public one). Such a file
    took its sender for there and was given up 63 s after their last packet, instead of waiting. In a walk with
    that rule (27.12.2026), through a cut of the sending phone's network both ways for 3 minutes at 55 % of a file
    of 215 MB from Android, iOS took its sender for away 60 s after the cut and waited for them, its part kept,
    and asked for the 2575 chunks it missed 10 s after the network was back; the file went on from where it was.
  - Requests are limited per receiver per file: at most 24 in a window of 10 minutes that starts again at every
    progress, a missing chunk that came. A file that makes progress never runs out of requests. Vectors: `nack`.
  - On Android (MED-16, 24.12.2026) a member's file with part of it here whose sender is not in the group waits for
    them from the first round that finds nothing of it for 2 s, as iOS in its round of 2.5 s; it was given up 30 s
    after its last chunk. Its part is kept as before, its entry says "Waiting for the connection" with its bar and
    Cancel, its item in the gallery is coming. It sends no request and counts no silence meanwhile, a round every
    15 s. Once they are back, by their join or by a round that finds them, it asks at once for every chunk it misses,
    with a new window of requests. After 24 hours of waiting, on a clock that goes on while the phone sleeps, it is
    given up as before: its part kept, and its sender's return still takes it up. A file with nothing here, and a row
    of the history that its sources bring, are given up as before. Android looks at no room while a file waits: its
    part was kept until Cancel before too.
  - On Android (28.12.2026) a member's file of one packet whose BEGIN is here asks for its one chunk as a file of
    chunks asks for what it misses: from the first round that finds nothing of it for 2 s while its sender is in
    the group, and on an automatic retry, within the same window of requests. It is given up after a minute
    without a packet of its sender while they are in the group, its sender told with a STOP; one whose sender is
    not in the group is given up as a file of chunks with nothing here is. One whose BEGIN is not here in this
    run, after a restart too, asks nothing by itself; unless it is a row of the history, its entry waits for a
    tap whatever its sender (Download again, or Accept for one the rule does not take), and the tap asks its
    sender (section 2).

**The watchdog** of an incoming file runs off the main thread on every client.

**Network.** A switch between Wi-Fi and mobile is treated as the network going and coming back:
- Android: `ConnectivityManager.NetworkCallback` for a new default network;
- iOS: `NWPathMonitor`.

The transfer is offered again with its id.

**Cancel.**
- Both sides can cancel every kind of transfer, including an incoming group file.
- The part is deleted. For a person's file nothing is sent to say so (as MED-12).
- On Android and on iOS (MED-16, 28.12.2026) a member's file in a group that stops here before all of it came is said
  stopped to the members that send it, each alone and once, with a STOP (section 3) in the version of the file: its
  author, and the member its bytes come from when that is another (one that holds a row of the history). Nothing
  goes to the group. The desktop sends no STOP yet, and drops one.
  - It goes on Cancel and Decline; when its row is deleted here (Delete for me, its author's delete, the group's
    moderation, the end of its auto-delete timer); when a file over 200 MiB has no room
    on Android, and on iOS when a file that waits for its sender has no room once they are back; and when the file
    is given up after a minute without a packet of its sender while they are in the group.
  - On Android and on iOS Clear history of the group stops each member's file of it that still comes, as Cancel does,
    before the copies go (28.12.2026): one whose bytes come here, whatever its age (on Android its part is open, a
    tap or its row of the history asked for it, it was given up after a minute of silence; on iOS its row is loading,
    one that waits for its sender too), and one that waits for a tap, sent within 210 minutes (a history brings back
    rows up to 200 minutes old). An older one that waits for a tap tells nobody then: on Android it is kept as
    deleted here, so its sender's next BEGIN is answered with a STOP and makes no row. A file stopped here before is
    not told again. A serve here of a member's file here whole stops, and the clear waits for its end (3 s at most),
    so nothing of the file is read after its copy goes.
  - On both phones Clear history of the group lets a send of ours to it that goes then go on to its end in that run
    (on iOS since 29.12.2026; before, it was called off there): it reads the file it opened, while its row and its
    copy go with the history, and no STOP goes for it. One that waits for a member of the group then, or comes to
    wait for one after, goes no more. A member that asks for one of our files of the group once its row went gets
    nothing. The place its send kept for a restart of the app goes with its row, so no restart goes on with it.
    Delete and Leave the group call such a send off, as below.
  - Delete of a group while we are a member (GROUP-SETTINGS.md section 8 rule 5) stops its files before the group is
    left, while its members still hear us (28.12.2026). Each member's file of it that still comes stops, and its
    senders are told: one whose bytes come here, whatever its age (its part is open, a tap or its row of the history
    asked for it, it was given up after a minute of silence), and one that waits for a tap, sent within 210 minutes;
    an older one that waits for a tap tells nobody, and nothing is kept as deleted, as the group goes. A send of ours
    to the group ends there and waits for no member after it, its mark gone with it (one an earlier run of the app
    kept too), and so does a serve here of a file here whole to a member; the group's files go once those sends
    ended (3 s at most). Only the rows of these files are read, not every row of the group.
  - Leave the group on Android (GROUP-SETTINGS.md section 8 rules 2 and 3) stops its files before the group is left
    too (28.12.2026): each member's file of it that still comes stops and its senders are told, as at Delete of the
    group, its row staying while the history stays. A send of ours to the group ends there and is said not sent,
    with Send again, as its Cancel says it, its mark gone (one an earlier run of the app kept too); a file of ours
    that went whole stays sent. A serve here of a file here whole to a member ends, and serves again when asked once
    the group lets us in again in that run. Nothing waits for these sends to end. Leave and delete the history tells
    the senders so before the group is left, and its delete does not look at the files again.
  - Leave the group on iOS stops its files so before the group is left too (28.12.2026): each member's file of it
    that still comes, and one that waits for a tap, sent within 210 minutes, stops as its Cancel stops it and its
    senders are told, its row staying while the history stays. A send of ours to the group that has not gone whole
    ends there and is said not sent, with Send again, as its Cancel says it, the place it kept gone (one an earlier
    run of the app kept too); a file of ours whose last packet went to toxcore in that run stays sent. A serve here
    to a member, of a file of ours or of a member's file here whole, ends, and nothing marks the file: a member
    that asks for it once the group lets us in again is served, under the number the group has then. What was
    kept in memory of our files of the group is forgotten as it is left, as at a restart of the app. The group is
    left at once when no STOP is to go, else once those STOPs went to toxcore, 2 s at most, as at Delete; a second
    Leave meanwhile does nothing more, and a Delete meanwhile waits for them too. Leave and delete the history is
    Delete of the group, which tells the senders so before the group is left.
  - None goes when the app stops, for a file here whole, or to a sender not in the group. A BEGIN of a file stopped
    or deleted here is answered with a STOP, at most once in 5 s for a file and its sender: a sender keeps a STOP in
    memory only, and one that was away or started again sends the file again.
  - On Android (30.12.2026) a member's file of more than one chunk that waits here for a tap answers its sender's
    BEGIN with a STOP too, to that member alone and at most once in 5 s for the file and that member, so that the
    chunks of that send, which nothing here keeps, stop coming: one the downloads setting keeps back, one over
    200 MiB not tapped, one in Khandaq Community, one after a refusal for room, and a row of the history that waits
    for a tap. The STOP goes to the member whose BEGIN it is: a row of the history takes a BEGIN only from its
    author or from the source asked, and drops the others before. The file is not stopped here: the REQUEST of its
    tap takes the STOP back, and its sender sends it from its BEGIN. A send that every member it goes to stopped
    ends as one that went whole (below), so a tap after that asks its sender, which must be in the group then, as
    after the end of any send. A member hidden here is told nothing: a STOP of each of its files, while the other
    members hear none, would tell it that it is hidden. A file of one chunk tells nothing: its BEGIN comes with its
    one chunk.
  - A sender takes a STOP only when it came to it alone, and only while a send of that file goes from it: its own
    send of its file, or an answer to a member's request. The file goes to that member no more, from the next packet,
    until the member asks for it again (a REQUEST, or `02 54` to a member that holds it), and then from its BEGIN.
    The own send goes on to the members that did not stop it. Once every member it goes to stopped it, it ends as a
    send that went whole, and the file is said sent: a member that wants it later asks for it.
  - On iOS the own send to the group goes to every member in one packet: it goes on to all while one member it goes
    to did not stop the file, and ends as above once every member did. The whole of a file to a member, the chunks a
    member asked for again, and a member's file served to a member, end at that member's STOP.
  - The chunks a member asks for again (a REQUEST that names them) go to that member alone, by its key, on Android,
    the desktop and iOS (28.12.2026; on iOS they went to every member in one packet, as its own send): the members
    that asked take turns, a chunk each, and a chunk asked for twice goes once more. What goes to a member ends at
    its STOP, at a packet toxcore does not take for it (it asks again while it lacks them), and once its peer id
    names another member; a peer id that names no member gets nothing.
  - The STOP stays in memory until that member asks again, after the send ends too: Send again of the file in that
    run skips that member (on iOS it sends nothing, and the file is said sent, while every member it goes to
    stopped it), and a file given up there for silence comes again by Download again.
  - Before, a sender was never told, and went on sending the file to that member. Delete for me on Android and on
    iOS did not stop the file either: it came to its end, and its bytes were thrown away; on iOS so did a file
    deleted here whose BEGIN came again.
- Not handled:
  - a member that sends no STOP gets the file to its end, as before (the desktop, an earlier Android or iOS, and a
    member toxcore still confirms that no longer answers), and the own send goes on while one is among those it goes
    to;
  - on iOS the own send to the group still goes to a member that stopped the file while another did not: each
    packet goes to every member;
  - on iOS and on the desktop (which sends no STOP) a file that waits for a tap (by the download setting, over
    200 MiB, in Khandaq Community, from a member hidden here, after a refusal for room) tells its sender nothing,
    and the chunks of its sender's own send still come to it and are dropped; so on Android do the files of a member
    hidden here;
  - on Android a BEGIN that a row of the history does not take while the rule would take its file (a row that has
    not asked here, DESIGN-ngc-signed-history-sync.md section 12 rule 5) is not answered: the chunks of that send
    still come and are dropped (by the code);
  - Clear history on Android keeps an older file that waits for a tap as deleted only while the group's tombstones
    have room (512; those kept before stay): past it, its sender's next BEGIN makes its row again, and a STOP
    answers it only as it answers any file that waits for a tap (by the code); a request for a member's file here
    whole that comes while the clear goes on, before its copy goes, may still be served (by the code);
  - on Android a leave the app makes on its own stops no file of the group: we were removed or banned
    (GROUP-MODERATION.md rules 39 to 41), so no STOP could go, or Khandaq Community is left again after a join
    that came back (by the code);
  - Delete of a group on Android keeps in the profile the marks of its files stopped here, as it keeps those of a
    Cancel before it, and so does Leave and delete the history, with those of our files it said not sent too (by
    the code); on Android a request of a member that comes after its files stopped, before the group is left and
    its rows go, may still be served (by the code);
  - on iOS Delete, and Leave the group, leave the group once the STOPs of its files went to toxcore, 2 s at most:
    held past that (a busy queue of the files), each leaves all the same, and those STOPs are then refused (by the
    code); at Delete, and at Clear history, the group's files go once a serve here of one ended (3 s at most), not a
    send of ours: one Delete called off ends at its next packet, and one that goes on after Clear history reads the
    file it opened (by the code);
  - on iOS a STOP that comes for a send of ours that goes on after Clear history is not taken, so it goes on to its
    end even once every member it goes to stopped it; on Android each such STOP is taken, as before the clear (by
    the code);
  - Clear history on the desktop calls off no send of ours either, and does otherwise in three things: a send of ours
    that waits for the group then still goes once a member comes, within a day; a member that asks for one of our
    files of the group in that run is served; and the copy of a file of ours stays on the disk after its send ends
    (by the code);
  - on iOS Clear history keeps as deleted only the rows of the last 210 minutes: an older file that waits for a tap
    is not, and its sender's next BEGIN makes its row again with no STOP (by the code);
  - a STOP that toxcore does not send is not sent again before the sender's next BEGIN of the file;
  - a source that gives way to the next (DESIGN-ngc-signed-history-sync.md section 12 rule 6) is not told;
  - on Android, without room on the path of a chunk or of a tap, and for a file an entry of the group's moderation
    keeps out, only its author is told; on both phones a BEGIN of a file kept out is not answered;
  - a STOP from a member muted here (on iOS, an observer of the group) is dropped, as its other packets are;
  - on iOS a file dropped to make room for another, when more come at once than the device takes, tells nobody;
  - iOS before #1983 takes a `01 15` for data of a file and keeps toxcore at the pace of a transfer for 30 s, for
    each STOP it is sent, the STOP of a file that waits for a tap on Android as that of a Cancel.

**Retry** keeps the same id and what is there. It never makes a new message. In a group, Download again on a file
of a member that stopped, was declined or was cancelled asks its sender with REQUEST: the 44 bytes of the whole file,
a count of 0, while nothing of it is here (every client answers them with the BEGIN and every chunk, to that member
alone), then the chunks still missing; it comes while its sender keeps the file (inbox #106). With part of it here,
Android lists every chunk it misses at once, 256 to a packet, and iOS the first 256; the senders of every client serve
such a list as any REQUEST. A file its author signed
comes from a member that holds it too, asked alone (DESIGN-ngc-signed-history-sync.md section 12, 22.12.2026).

**Background.**
- Android holds a partial wake lock while the bytes of a file move, to a person or in a group, in or out. Each chunk
  holds it 20 s more, asked of the system at most once in 5 s, so it goes by its own timeout 20 s after the last byte:
  a transfer that stalls does not keep the phone awake. The chunks of a group file, in and out, also keep the
  battery-saving mode from going offline, as those of a person's file do.
- iOS pauses a transfer when it is suspended and resumes in front. Under a file of ours, to a person or a group, it
  says "Keep Khandaq open until the file is sent" while the file moves and its time left (section 6) is over 300 s;
  the line goes on pause, at the end, on cancel and at 300 s or less. Vectors: `keepOpen`. This is an assumption: a
  `BGProcessingTask` cannot hold a Tox connection.

## 6. Progress, speed, time left

| Quantity | Rule |
|---|---|
| done | Personal chat: the position of toxcore. Group sender: the chunks sent in this pass times chunk size. Group receiver: the chunks in the bitmap times chunk size. |
| percent | The floor, and never 100 before the last byte. Vectors: `percent`. |
| speed | An exponential average of 1 s samples, α = 0.3. The first sample is taken as it is; a second with nothing counts as 0; it starts again after a resume. Vectors: `rates`. |
| time left | ceil((size - done) / speed), shown after 3 s and while speed > 0; a speed under 1 kB/s counts as 0. While the connection is away: "Waiting for the connection". Vectors: `eta`. |
| words | 45 s or less: "less than a minute". Otherwise in whole minutes, rounded half up: "N min" under an hour, "N h M min" under a day, then "more than a day". Vectors: `etaWords`. |

Sizes and speed are in decimal units ("1.2 MB/s"). The figures are redrawn at most twice a second. A file under way
on screen is drawn again once a second when no bytes come, so its speed falls and its time left goes, never kept
frozen; nothing runs for a file off screen, and one back on screen is drawn again at once.

## 7. Texts

| Client | Strings | Check |
|---|---|---|
| Android | `res/values{,-ru,-ar,-zh-rCN}/strings_air*.xml` | `AirModelTest` for `strings_air.xml`, or a test of its own |
| iOS | `Localizable.strings` in en, ru, ar, zh | `AirListModelTests` for `air_*` keys |
| Desktop | `AirStrings` and `translations/ru.ts`, `ar.ts`, `zh_CN.ts` | `airmodel_test` |

| en | ru | ar | zh |
|---|---|---|---|
| The file wasn't sent | Файл не отправлен | لم يُرسَل الملف | 文件未发送 |
| %1 (%2) is too large: a file can be up to %3. | %1 (%2) слишком большой: можно отправить файл до %3. | %1 (%2) كبير جدًا: يمكن إرسال ملف حتى %3. | %1（%2）太大：可发送的文件最大为 %3。 |
| %1 is empty: there is nothing to send. | Файл %1 пустой: отправлять нечего. | الملف %1 فارغ: لا يوجد ما يُرسل. | %1 是空文件，没有可发送的内容。 |
| Not enough space: %1 needs %2, %3 free. | Не хватает места: %1 нужно %2, свободно %3. | لا توجد مساحة كافية: يحتاج %1 إلى %2، والمتاح %3. | 空间不足：%1 需要 %2，可用 %3。 |
| Their Khandaq takes files up to %1. | Их Khandaq принимает файлы до %1. | يقبل Khandaq لديهم ملفات حتى %1. | 对方的 Khandaq 只接收最大 %1 的文件。 |
| %1 (%2): update Khandaq to get this file. | %1 (%2): обновите Khandaq, чтобы получить этот файл. | %1 (%2): حدّث Khandaq لتحصل على هذا الملف. | %1（%2）：请更新 Khandaq 以接收此文件。 |
| About %1 to reach everyone. | Доставка всем займёт около %1. | سيستغرق الوصول إلى الجميع نحو %1. | 送达所有人大约需要 %1。 |
| More than a day to reach everyone. | Доставка всем займёт больше суток. | سيستغرق الوصول إلى الجميع أكثر من يوم. | 送达所有人需要超过一天。 |
| Send to the group? | Отправить в группу? | إرسال إلى المجموعة؟ | 发送到群组？ |
| Send in a personal chat | Отправить в личный чат | أرسِل في محادثة خاصة | 在私聊中发送 |
| A personal chat takes files up to %1. | В личный чат можно отправить файл до %1. | تقبل المحادثة الخاصة ملفات حتى %1. | 私聊可发送的文件最大为 %1。 |
| %1 is blocked on this device: the files were not sent. | Контакт %1 заблокирован на этом устройстве: файлы не отправлены. | %1 محظور على هذا الجهاز: لم تُرسَل الملفات. | %1 已在此设备上被屏蔽：文件未发送。 |
| %1 of %2, %3/s, %4 left | %1 из %2, %3/с, осталось %4 | %1 من %2، %3/ث، المتبقي %4 | %1 / %2，%3/秒，剩余 %4 |
| less than a minute | меньше минуты | أقل من دقيقة | 不到一分钟 |
| %1 min | %1 мин | %1 دقيقة (two: %1 دقيقتان, 3 to 10: %1 دقائق) | %1 分钟 |
| %1 h | %1 ч | %1 ساعة (two: %1 ساعتان, 3 to 10: %1 ساعات) | %1 小时 |
| %1 %2 (hours, then minutes: "1 h 30 min") | %1 %2 | %1 و%2 | %1 %2 |
| more than a day | больше суток | أكثر من يوم | 超过一天 |
| Waiting for the connection | Ждёт связи | بانتظار الاتصال | 等待连接 |
| Keep Khandaq open until the file is sent | Не закрывайте Khandaq, пока файл не отправится | أبقِ Khandaq مفتوحًا حتى يُرسَل الملف | 请保持 Khandaq 打开，直到文件发送完成 |
| %1 did not send it again. It may no longer be on their device. | %1 не отправил(а) файл снова. Возможно, его уже нет на устройстве. | لم يُرسل %1 الملف مجددًا. ربما لم يعد على جهازه. | %1 没有再次发送此文件。它可能已不在对方的设备上。 |
| You stopped the download. | Вы остановили загрузку. | أوقفتَ التنزيل. | 你停止了下载。 |
| The download stopped when Khandaq was closed. | Загрузка прервалась, когда Khandaq был закрыт. | توقّف التنزيل عند إغلاق Khandaq. | Khandaq 关闭时下载已停止。 |
| %1 is offline. Download it again when they are back. | %1 не в сети. Скачайте снова, когда он(а) вернётся. | %1 غير متصل. نزّله مجددًا عند عودته. | %1 已离线。等对方回来后再下载。 |
| Nothing came from %1 for a minute. | От %1 ничего не приходило целую минуту. | لم يصل شيء من %1 منذ دقيقة. | 一分钟内没有收到 %1 的任何数据。 |

- Names are isolated (U+2068 and U+2069). A name that holds `%2` stays a name.
- The minutes and hours take the plural rules of each platform.

## 8. Old clients and old messages

| Pair | Personal chat | Group |
|---|---|---|
| New, up to 200 MiB, to any client | as today | v1, as today |
| New, over 200 MiB, to old Android | cancelled at the offer; the sender says "Their Khandaq takes files up to 200 MB." when the cancel comes before the first byte | v2 is dropped; the notice is shown |
| New, over 200 MiB, to old desktop or iOS | taken (assumption: they have no incoming cap) | v2 is dropped; the notice is shown |
| Old to new | as today | as today |

Sending v2, in place of one release for both (16 December 2026, MED-16): every client takes v2 from release 0.2.102;
the phones send it from Android 0.2.112 and iOS 1.4.42, the desktop from its own next release.

Rows written by earlier versions keep their paths and states. A part left by an earlier version is resumed if its id
comes again; otherwise it is removed at the cleanup of section 4.

## 9. Tests and measurements

**Files.** Sparse files, deleted by path afterwards: 300 MB, 500 MB, 1 GB, 2 GiB and 2 GiB + 1.
- Android: pushed into Download of an emulator.
- iOS: through Files of the simulator.
- Real videos of 300 MB and 500 MB for making smaller, kept outside the repository.

**Cases.** Each size is tried in a personal chat and in a group, through every way of choosing a file.

| Case | What it checks |
|---|---|
| Over the limit | the refusal |
| Network cut | network off for 30 s and for 5 min in the middle; the transfer goes on from the same byte |
| Network switch | Wi-Fi to mobile and back on the emulator |
| Slow network | Network Link Conditioner "3G" and "Edge"; `tc` in a container of our own for the desktop |
| Restart | the app killed at 50 % |
| Free space | a small data partition |
| Old clients | a v1-only build (tag 0.2.98), against the new one, both ways |
| Long group send | a send just under 15 minutes and one just over, to one member (472 MB) and to several (a video of 30 MB to 10 and to 20 members), one file and with others; the time on the sheet against a stopwatch, direct and over a relay; Send in a personal chat, and its list without groups |

**Measures, before and after**, written into docs/PARITY.md "Practical testing":
- the peak of RAM, which must not grow with the size;
- CPU per chunk;
- stalls of the main thread (StrictMode, the Hang detector);
- battery over 1 GB (`dumpsys batterystats` on the emulator; on phones, by the testers);
- the time to the first byte;
- throughput, direct and relayed.

## 10. Asking a person for a file again (inbox #106)

Between two people the receiver cannot pull a file: toxcore lets only its sender offer it. Download again on a file of
a person that stopped, was declined or was cancelled here asks the sender to offer it again, with the id it went with,
so the receiver goes on with what it has of it (section 5).

As a file declined or cancelled can be asked for again, neither Decline nor Cancel of a file asks first, on any client:
iOS (`ChatGenericFileCell.perform`), the desktop (`FileTransferWidget::act`) and Android, whose Decline of a person's
file asked "Decline the file?" from below until 12.12.2026 (`AirFileEntry.askDecline`, gone; a group's file never did).

**The packet.** A friend custom lossless packet in the shape of 161 and 186 to 191, id 164, which no client uses:
`A4 4B 51 01 <Tox file id, 32 bytes>`, 36 bytes exactly. Another length, id, mark or version is dropped. Clients that do
not know 164 drop it without a word (each one hands an id it does not know to nothing). Vectors: `reofferPacket`,
`reofferParse`.

**The sender** offers the file again (`tox_file_send` with the same file id and size) only when all of these hold, and
answers nothing otherwise (vectors `reofferServes`):
- the id is one of a file it offered to that same person (its history row of an outgoing file to them);
- the file is still at its path as it went: its size and its last change (the check of Send again);
- it is not a file its sender cancelled itself (as a group file of ours cancelled goes to nobody, MED-12);
- the person is still its friend, and not blocked on its device;
- its message is still in its own history: one deleted there is a file its sender no longer wants out, though the file
  may still be on the disk;
- the person asks within the budget: one file once in 60 s at most, and 8 asks of one person in 10 minutes in all
  (vectors `reofferBudget`); an ask past it is dropped.

**The asker.**
- Download again marks the entry wanted: the next offer of that id is accepted by itself and goes on from what is here
  (Android and iOS do so already; the desktop does since its client of this section).
- The ask goes at once while the person is online, else once when they come online next; a tap asks once.
- If no offer of the id comes within 30 s of an ask that went, the entry says "%1 did not send it again. It may no
  longer be on their device." (section 7) and offers Download again; a later offer is still taken.
- An old client of the person, which drops 164, never answers: the entry says the same, and the file comes when they
  send it again themselves (Send again on their side keeps its id).

Constants (vectors `constants`): `reofferPacketId` 164, `reofferFileGapMs` 60,000, `reofferWindowMs` 600,000,
`reofferWindowMax` 8, `reofferWaitMs` 30,000.

## 11. A file of theirs before its bytes are here, and why it stopped (task 24)

The owner's screenshot of 6 December 2026: in Khandaq Community a video of 155 MB that a member sent from a computer
stood on an iPhone as a file row (the icon of a file, its name, "155.1 MB") with a red "The download stopped" and no
button, while a video from a phone above it stood as a video with its picture and its length. Nothing on the wire tells
a video from a file, on any client: the receiver tells it by the name, and reads the picture and the length from the
bytes once they are all here. A phone's video came at once (iOS makes a video smaller before it goes); the computer's
went whole, and 155 MB to 186 members at the pace of a group (section 3) take hours. Meanwhile every client drew the
entry as a file, and iOS took the file still coming for one whose bytes were gone (its bytes wait in a part file).

### 11.1 Media before its bytes

- **Kind by name.** Before its bytes are here, a file of theirs (a person's or a group's) is a photo or a video by the
  letters after the last dot of its name, in any case: photo `jpg`, `jpeg`, `png`, `gif`, `webp`, `heic`, `heif`,
  `avif`; video `mp4`, `mov`, `m4v`, `3gp`, `3gpp`, `webm`, `mkv`, `avi`. Anything else, a name without a dot, and a
  voice note (`.file.m4a`) are files. Once the bytes are here, each client keeps its own reading of the file (a
  picture its system cannot decode is drawn as a file then). Vectors: `fileKind`.
- **AVIF** (12.12.2026; a HEIF or an AVIF photo goes as `photo_*.avif` when its brand is `avif`, MEDIA-METADATA.md):
  a photo only on a client that can decode it, and from its offer on; one that cannot (whether it can is the
  client's: Android 12 and later whose decoder draws a small 10-bit AVIF it is asked once per start, iOS 16 and later,
  a desktop whose Qt reads AVIF) shows it as a file with its name,
  before and after its bytes, never as a box that stays empty or a broken picture. The vectors say `photo`, as for a
  client that decodes it.
- **HEIC, HEIF and WebP** (12.12.2026): the same rule as AVIF, a photo only on a client that draws it, from its offer
  on and once its bytes are here, a file with its name elsewhere. The phones draw WebP; iOS draws HEIC and HEIF,
  Android from Android 9 (API 28). The desktop draws them where its Qt reads them through an image format plugin: the
  macOS build has HEIF and WebP (qmacheif, qwebp), the Windows build neither, Linux as its Qt has them. The vectors say
  `photo`, as for a client that draws them.
- **SVG** (28.12.2026): a file on every client, before and after its bytes, never a photo: by its name (`svg`,
  `svgz`, in any case) or by the type its system or a provider gives it (`public.svg-image` on iOS, `image/svg+xml` on
  Android). No client draws a picture from one: iOS draws none from a file (UIImage), Android and Glide have no decoder
  of it, and the desktop draws only the formats above (`jpg`, `jpeg`, `png`, `gif`, and `webp`, `heic`, `heif`, `avif`
  where its Qt reads them), its preview of a picture `png`, `jpeg` and `gif` alone. A tap opens it as a file: QuickLook
  on iOS, another app on Android. It goes as a file too, byte for byte, never through the preview of photos; pasted
  into the field of a chat on Android it is asked about as a document picked with File is, one at a time, and the
  photos and videos pasted with it go to the preview. On iOS, where the field of a chat takes pictures alone from a
  paste, an SVG copied alone is no photo to paste, and a photo copied with one is pasted alone, as a photo: the field
  counts no words in an SVG (`ChatInputTextView.holdsWords`).
- **The tile.** Such a file is drawn as media from its offer on, never as a file row: a box as wide as a picture of
  the chat (docs/MEDIA-BOX.md), 4:3 for a photo and 16:9 for a video until its shape is known (vectors: `fileKind`,
  `box`), on the plate of a picture, with one mark in its middle: a play mark for a video and a picture mark for a
  photo while it waits for a tap (to be accepted, or to go on after a pause), the share that came while it comes or
  waits for its connection, and the mark of Download again once it stopped. The mark is light on the media shade, the
  size of a control (36), as on a cell of an album. Its size, and while it comes how much is left, stand under the box
  as for any picture under way. Its caption folds under it as under a picture.
- **The tap** on the box (task 35b, 22.12.2026) starts the file, goes on with it or asks for it again, as the first of
  these actions its entry offers: Accept (or Show in Khandaq Community, where the box shows nothing of the file before
  that tap), Resume once it was paused, Download again once it stopped. It never pauses, cancels or declines it: the
  buttons of its row do (a tap on a box under way cancelled it until then). Nothing opens by itself once all the
  bytes of a video are here: a player that took the screen then would change it under what the person does meanwhile,
  as typing or scrolling (WCAG 3.2.1, 3.2.5). Its box shows its picture and Play, and a tap opens it, as a picture
  does. A screen reader hears "Video downloaded", after what it is saying and never over it, when a video the person
  asked for (the tap on its box, or Accept, Resume or Download again of its row) is all here while its bubble is on
  the screen; a video that stops coming is asked for no more, and one that comes while its bubble is not on the
  screen is not said.
- **Its picture and its length** come once its bytes are here. The picture of a video (the owner's screenshot of
  22.12.2026, task 35b) is the first of these frames that is not blank: its first frame; the frame at 1 s, or the first
  after it; its middle, when it is longer than 2 s. A frame is blank when it is nearly one colour: the standard
  deviation of its brightness (0.299 R + 0.587 G + 0.114 B, from 0 to 255) over a copy of it 32 pixels a side is under
  6. When all of them are blank the first is its picture (a video of one colour shows that colour); when none can be
  read its box stays the plate of a video with Play, and a tap opens it in the player all the same. Measured: the
  owner's video, a screen recording that opened on a page still loading (a light ground, a scroll bar, two grey lines),
  has a spread of about 2 at its start; a street at night about 30; an even sky, its blue a little deeper at the top
  than at the horizon, about 11. Play stands in the middle of a video that is here, over its picture or on its plate,
  as the mark before its bytes does: light on the media shade, so that a light picture does not hide it. Before its
  bytes a file of a group may bring a poster, its shape and its length in the tail of its BEGIN (section 11.3); a file
  of a person brings none. A member who was away gets that tail with the file's record in the history
  (DESIGN-ngc-signed-history-sync.md section 12). A circle that is here (`docs/VIDEO-MESSAGES.md` section 5, task 47)
  shows its cover, not the picture above: the frame a second in, or its middle when it is shorter than two seconds,
  and its first frame when that one is blank by the rule above; the first frames of a camera that has only just
  started are dark, not blank.

### 11.2 Why it stopped

A file of theirs that stopped coming says why, by the first that holds, and offers Download again (sections 5 and 10):

| Holds | Says (section 7) | Vectors |
|---|---|---|
| The person stopped it here, or declined it | You stopped the download. | `byYou` |
| It was under way when the app was closed, and nothing of it is kept across a start | The download stopped when Khandaq was closed. | `appClosed` |
| Its sender is offline now | %1 is offline. Download it again when they are back. | `senderOffline` |
| Otherwise: nothing came from its sender for the time the client waits (a minute) | Nothing came from %1 for a minute. | `silence` |

- `%1` is the sender as this device names them (docs/NAMES.md), isolated.
- A file of a group's history whose author nobody confirmed names nobody (DESIGN-ngc-signed-history-sync.md section 13,
  rule 5): its notes say "its sender" in place of `%1` ("Its sender is offline. Download it again when they are
  back.", "Nothing came from its sender for a minute.", "Its sender did not send it again. It may no longer be on
  their device."), and so does a tap on it in the gallery.
- A sender whose presence is approximate (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8) counts as one who is not
  offline: a group's file of theirs that stopped says `silence` and one that waits says "Waiting for the connection",
  and a person's file says no "Sender is offline" (Android and iOS since 22.12.2026).
- The words follow the sender's presence: a file that stopped while its sender was away says "Nothing came from %1 for
  a minute." once they are back, when Download again can work.
- "%1 did not send it again. It may no longer be on their device." (section 10) still comes first after a Download
  again that came to nothing.
- Vectors: `stoppedNote` (the first three columns as booleans, the key as the result).

**Khandaq Community (iOS, part A2).** A file of someone else still coming has its bar and Cancel, with nothing of it to
see, and says Show once it is whole; the specification of the Community said a waiting file has no bar, but a bar shows
nothing of the file, and the entry said "The download stopped" for the whole transfer instead. One that stopped offers
Download again, as in any other group.

**D2 (decided by the owner on 9 December 2026):** a send to a group asks first by the time it takes, no longer only for
a file over 500 MB (section 3). The video of 155 MB to 186 members asks, and says "About 15 h 17 min to reach
everyone."

### 11.3 The tail of a BEGIN: a poster, a shape and a length before the bytes (D1)

Decided on 7 December 2026. A photo or a video sent to a group as v1 in chunks (`01 12`, up to 200 MiB) carries what it
is after the 315 bytes of its BEGIN: its kind, the width and height of the original, the length of a video, and a small
poster. The receiver draws the box of section 11.1 in the shape of the original, the poster blurred in it and the
length on it, until the bytes come. A file to a person stays as it is: nothing is added to a Tox file transfer.

**Room.** A custom packet of a group holds up to 40,000 bytes (`MAX_GC_CUSTOM_PACKET_SIZE`, `group_common.h` of the
toxcore of every client); the 1,373 bytes of `TOX_MAX_CUSTOM_PACKET_SIZE` are those of a person's custom packets. A v1
CHUNK is already a packet of 37,000 bytes. A BEGIN with its tail is at most 315 + 15 + 12,288 = 12,618 bytes.

**Old clients ignore it.** Each takes a BEGIN of v1 when it holds at least its 315 bytes and reads nothing after them:
Android `length < FILE_BEGIN_HEADER` (`NgcGroupFileTransfer`), iOS `data.length >= kOCTNgcFileBeginHeader`
(`OCTNgcGroupFileTransfer.m`), the desktop `length < NGC_FILE_BEGIN_SIZE` (`core.cpp`). A BEGIN with a tail is a BEGIN
to them, and the file comes as before.

**The tail**, right after byte 315 of a BEGIN whose version is `01` and packet `12`; numbers big-endian:

| Offset in the tail | Size | Field |
|---|---|---|
| 0 | 3 | magic `4B 51 4D` ("KQM") |
| 3 | 1 | version `01` |
| 4 | 1 | kind: `01` a photo, `02` a video |
| 5 | 2 | width of the original in pixels, as it is shown (turned upright); 0 when not known |
| 7 | 2 | height, the same; 0 exactly when the width is 0 |
| 9 | 4 | length in milliseconds of a video, 0 when not known; 0 for a photo |
| 13 | 2 | poster length in bytes, 0 to 12,288 |
| 15 | n | the poster, a JPEG |

Vectors: `beginTail` (every byte of a BEGIN of a video with its tail), `beginTailWrite` (what a sender may write).

**Reading** (vectors `beginTailRead`). The whole tail is ignored, and the file is drawn as section 11.1 draws it, when:
- the BEGIN is not of v1 (a BEGIN of v2 holds its hash and notice after byte 315 and is never read as a tail);
- it holds 315 bytes or fewer (no tail), or fewer than 15 after them, or fewer than the poster length says;
- the magic is another, or the version is not `01` (a later version comes with its rules), or the kind is not `01` or
  `02`;
- one side is 0 and the other is not, a photo has a length, or the poster length is over 12,288;
- its kind is not the kind of the file's name (section 11.1, `fileKind`): the name decides, so a tail cannot make a
  file of another kind look like a picture;
- the file id is a circle's on an `.mp4` (docs/VIDEO-MESSAGES.md section 3) and the tail does not say the circle's
  length and its side as width and height.

Bytes after the poster are passed over here: they are the fields of section 11.4.

**The poster** (vectors `posterChecks`). The receiver checks it before any decoder sees it, and drops it without a word
when a check fails; the box is drawn without it then, with the rest of the tail:
- its markers, read as stage 3 reads them (`derive.jpeg_markers`), are only SOI, APP0 holding JFIF, DQT, SOF0, SOF1,
  SOF2, DHT, DRI, SOS and EOI, and it ends with EOI: no EXIF, GPS or XMP, no ICC profile, no comment, no other APPn;
- its SOF says a width and a height of 1 to 160 pixels each; the decoder is given that cap and refuses anything larger.

**Sending.** Every client that has a picture of the file writes the tail, the phones and the desktop alike: a photo
from the photo itself, a video from its first frame, a circle from its cover (`docs/VIDEO-MESSAGES.md` section 5, the
phones since task 47; the desktop from its first frame until its stage) with its tag's length and side.
The poster is made from that picture only, never from anything else on the device: scaled so its longer side is at
most 160 px, written as a JPEG with nothing but its pixels (as a photo of stage 3), at a quality that brings it within
12,288 bytes, and left out (length 0) when it cannot. Without a picture (a video the client cannot read) the tail says
the kind, and the shape and the length when known. Send again, a resend and every BEGIN of the same file carry the
same tail. A voice note, a file and a file of v2 carry none; where the first sight decides, section 11.4 gives
them its fields (the first two in a tail of kind `00`), which no client writes yet.

**Drawing.** The box takes the shape of the original when the tail gives it, the shape of section 11.1 otherwise. The
poster fills it blurred under the mark of section 11.1, the length of a video stands on it as on a video that is here,
until the bytes come; then the picture of the file takes its place. In Khandaq Community the poster is drawn only after
Show, as everything of a file of another member there; its shape and length may stand before.

### 11.4 The caption in the BEGIN, where the first sight decides (GRP-37)

A contract of 29 December 2026. In a group where DESIGN-ngc-signed-history-sync.md section 12 rule 7 decides for a
file as its first BEGIN goes (a private group, by the first sight of each member there), the caption written with the
file, and the line of a forward of it (docs/DESIGN-forward-multi.md 5.1), go in the fields of its BEGIN, to the
members the file goes to, and never as a text of the group. A member the file does not go to gets neither the file nor
its words. Where rule 7 does not decide, a caption goes as a text, as before (docs/LONG-TEXTS.md 7.1), and a BEGIN
carries no fields.

**Who writes them.** No client writes these fields yet. iOS reads them (29.12.2026), in a BEGIN of v1 and of v2
and in the tail of the record of a file, and Android reads them. Android writes them under a switch that stays off
until the readers of iOS and the desktop are in the stores (29.12.2026): while it is off, Android sends a caption
there as section 12 rule 7 there says. With it on, the preview of a send and an edit of a caption that waits keep the
caption within its room (Too long, below), and a caption whose file sends no BEGIN stays with the file (One way a
file, below). iOS writes them under a switch of its own that stays off as well (01.01.2027), by the same rules but
for those of a caption whose file sends no BEGIN; under that switch the preview of a send and an edit of a caption
that waits keep the caption within its room (Too long, below), a caption of ours that did not go says so, and a
backup carries the way of a caption, as on Android (Not sent, below). It keeps the
bytes a caption went in among the rows of keys of the profile, under `kqfcap:` and the id of the file's row, and the
file's row keeps their hash: an empty mark for a caption that goes as texts, for a file with none and for one whose
caption did not go, and no mark while no BEGIN of the file went with the switch on. The rows of a caption in the
fields, and of one that did not go, keep the id of the file's row and wait for nothing, and each is marked delivered,
as a text of ours to the group is once it went: no push wake waits for them. A caption written after the first BEGIN
of its file went does not go: its rows take the mark of one that did not go. A caption whose file sends no BEGIN, as
when the main thread does not answer the way within 3 s and the send ends as one that failed, waits with the file as
section 12 rule 7 there makes it wait, its rows with no mark, and the first BEGIN of the file, by its Send again,
takes the way. The levels after these:
- On Android a level of one line turns the switch on.
- On iOS a level of one line turns its switch on.
- The desktop reads them. It writes none while its sends do not go by rule 7.

**The fields** follow what a group BEGIN holds today: the poster of a tail of v1 (section 11.3), and the 355 bytes of a
BEGIN of v2 (section 3). They go one after another to the end of the packet; numbers big-endian:

```
type(1) | length(2) | value(length)
```

- **Type `01`, the caption:** `count(1)`, 1 to 14, then for each message `length(2)`, 1 to 1,372, and its bytes: one
  message of the group exactly as it would go as a text there (docs/LONG-TEXTS.md 7.1), the block of a topic opening
  each (docs/DESIGN-group-topics.md 12.2), the head of the text in the first. The line of a forward is its header lines
  and the caption after them, as 5.1 there writes it.
- A sender writes the caption field once, and no field of another type yet.
- A reader passes over a field of a type it does not know, and reads only the first field of a type. A field whose
  header or value runs past the end of the packet ends the reading: it and all after it are passed over, those before
  it stand.
- A caption field says nothing, and the file comes without its caption, when its count is 0 or over 14, a message is
  empty, over 1,372 bytes or past the end of the value, or bytes are left after its last message.

Vectors: `tailFields` and `beginV2Fields` (every byte), `tailFieldsRead` and `beginV2FieldsRead` (what a reader takes),
`fieldsConstants`.

**A tail of kind `00`.** A file with no picture (a file, a voice note) carries its fields in a tail of kind `00`: the
header of section 11.3 with the width, the height, the length and the poster length all 0, then the fields, whatever
its name. A tail of kind `00` with any of the four not 0 is ignored, its fields with it. It says nothing of the file,
which is drawn as section 11.1 draws it. A client that sends a file of one packet there as its BEGIN and its one chunk
(Android, section 12 rule 7 there) writes the fields in that BEGIN.

**Room.**
- **v1:** the tail stays within 12,303 bytes, the most that the history keeps and serves of a tail
  (DESIGN-ngc-signed-history-sync.md section 12, rules 3 to 5): the poster and the fields within 12,288 together. The
  poster gives way: it is written within what the fields leave, at a quality that brings it within, and left out when
  it cannot. A caption is never cut. A reader takes no field from a tail of more than 12,303 bytes. Vectors:
  `tailFieldsWrite`.
- **v2:** the BEGIN with its fields stays within 37,000 bytes. Android passes no file packet longer than
  `TOX_MAX_NGC_FILE_AND_HEADER_SIZE`, 37,000, to its transfer (`MainActivity.routeNgcChunkedFileTransferPacket`, in
  the release 0.2.119 too), so a longer BEGIN would bring an Android member no file at all. The largest caption, 14
  messages of 1,372 bytes, makes a BEGIN of 19,595 bytes.
- **Too long.** A caption of more than 14 messages has no field, in v1 and in v2 alike (vectors `tailFieldsWrite`,
  the case of fifteen messages). In v1 the room holds as well: a caption whose messages take more than 12,284 bytes
  less 2 for each message has no room in a tail. The preview of a send of a file to a group where rule 7 would decide
  now keeps Send off for either and says "The caption is too long: shorten it", as the field of an album does
  (DESIGN-media-albums.md), and a caption that waits takes no change in place past either (docs/LONG-TEXTS.md 7.6,
  rule 2). Android weighs a caption there in the rows its send writes it in, the block of the send's topic opening
  each, in the fields of the first BEGIN of the last item: of v1 or of v2 by the size of that item, of v1 until the
  size is read, and of v1 for a video recorded in the app, which its send may make again inside the box of Camera
  quality (docs/DESIGN-call-quality.md 8.3). iOS weighs a caption there where rule 7 decides for a file sent to the
  group now, in the rows its send writes it in, the block of the send's topic opening each, over one item too and with
  Group off, the line over the caption saying why, and in the fields of a tail of v1 for every photo and video. Here iOS
  differs from Android, which weighs the last item by its size: a picked video that iOS makes smaller toward 200 MiB may
  still come out larger (`khandaq-ios/Antidote/VideoSendPreprocessor.swift`, `goesAsExport`), so the version of its
  BEGIN is known only once the video is made, and a caption with room in a tail of v1 has room in a BEGIN of v2 too.
  Neither phone weighs the block of the members a caption mentions: at Send the block stays out where it would take from
  the fields of a BEGIN of v1 or of v2 the room the words have there (GRP-38 in docs/PARITY.md), so a caption the
  preview of iOS let through goes in the fields of either version. iOS weighs an edit of a row of a caption that waits,
  the first row or one after it, with the words of its other rows in the version the size of the file makes (none where
  the file goes in no version), says "Too long to change" as for a text past its limit, and its queue refuses such a
  change too. When the group comes to be such between Send and the first BEGIN, such a caption never goes: its rows stay
  in the author's log with the mark of a message that did not go, and offer no Send again.

**One way a file.** The way is taken once for a file, as its first BEGIN goes. Then every BEGIN of the file carries the
same fields: each attempt, Send again, a resume, a BEGIN to a member that comes, the answer to a REQUEST, and the
answer of a member that holds the file, which sends the tail as it keeps it (section 12 rule 7 there). An album
carries its caption in the fields of item count minus 1 (DESIGN-media-albums.md 2.3), and its other items none.
Where rule 7 decides for a file whose offer sends no first BEGIN, its caption stays with the file once it no longer
waits for the offer: its rows take the mark of a message that did not go and offer no Send again, and the first
BEGIN of the file, by its Send again, carries them in its fields. When rule 7 no longer decides for that file as that
BEGIN goes, or a row of that caption went as a text, the BEGIN carries no fields and those rows go as texts. A
caption whose send writes no row of a file, as when every file of it was refused, goes as a text
(docs/LONG-TEXTS.md 7.1): there is no file for it to stay with.
A file Android sent before it first ran with the switch on goes as before: no BEGIN of it carries fields, and its
caption goes as texts and changes as a text does, as a BEGIN of it may have gone so already. Android keeps the time
of that first run once in the profile, in Unix seconds (`kqfcap_since`), and weighs a file by the time rule 7 weighs
it by: a file is of that time when its time is before the time kept, not at it. A file of ours of that time whose
row keeps the hash of the bytes its caption went in and none of those bytes, as a restore leaves each such file,
sends each BEGIN with no fields, and the rows of its caption stay as they stand (Not sent, below). A file of a later
time sends no BEGIN without its bytes, and no file sends one with bytes of another hash. iOS keeps that time too,
under the same key, and weighs a file by it as Android does; a file of ours there sends no BEGIN without its bytes or
with bytes of another hash. Its restore, while its switch is on, leaves a file of ours with the hash and none of the
bytes too (Not sent, below), and such a file, as every file of ours a restore wrote there, sends no BEGIN at all,
whatever its way, as before: the restore writes no group id of the file (`groupMsgIdHashHex`,
`ProfileBackupRestore.messageObject`), and the way of a BEGIN of ours finds the row of its file by that id alone
(`ownGroupFileRowForGroupNumber:msgIdHex:` in OCTSubmanagerGroupsImpl.m); rule 7 offers and serves a file of ours
by that id of 64 digits alone (`holderFileOfRow:`), the record of a file passes over a row a restore wrote
(`recordFileOfMessage:`), and the Send again of such a file sends nothing, as it needs that id
(`sendGroupFileAgainForMessage:`). So no BEGIN of a file of ours with a hash and none of its bytes goes there. A
BEGIN by the id of a file of ours a restore wrote, were one asked, goes as the transfer made it, with the switch on
and off, and writes no `kqfcap_since`.

**Signed.** The fields of a tail of v1 are bytes of that tail: the author's signature covers them (`sha256(tail)`,
section 12 rule 1 there), the record of the file carries them with the tail (rule 4), and no other member can change
them under the author's name. A BEGIN of v2 is signed by nobody and comes only from its author (section 3).

**Taking it.** A member reads the fields of each BEGIN it takes, and of the tail of each record it takes (section 12
rule 5 there), by the rules above.
- It writes the messages of the caption as texts of the file's author to the group, each a row of its own, at the row
  of the file plus 1 + j ms, j from 0, as the author dates its own (docs/LONG-TEXTS.md 7.1; vectors `captionRows`).
  So a caption, an album's caption and the line of a forward join their file by the rules that join them now
  (design/DESIGN.md "Replies, forwards, reactions", DESIGN-media-albums.md 2.3, docs/DESIGN-forward-multi.md 5.1).
- It writes them once for a file, and a later BEGIN or record of the file writes nothing, but for one case: a caption
  its author proves, by the author's own BEGIN or record of the file or by the author's signature over the tail it
  came in, takes the place of one nothing proved, and the rows of the earlier caption go with their marks in the same
  write. Nothing takes the place of a caption its author proved.
- Only that proves a caption: the author's own BEGIN or record of the file, or the author's signature over a tail
  with the hash of the one it came in. Neither the member that brought it nor the proof of the file's row proves it.
  A later BEGIN or record of the author with the same tail, or the author's signature over it, proves the rows
  written before. Rows nothing proves name nobody, and so do the rows of a file whose own row names nobody: they are
  shown as section 13 there shows such a row, and joined by its rule 6. Rows the author proves name the author from
  the time the file's own row does: a later BEGIN or record of the author, or the author's signature over the tail,
  that names the file's row names them too.
- A BEGIN whose sender's key is not known names no one as the relayer of the rows it writes, and proves nothing: the
  author's signature over its tail alone proves them.
- They make no notification and no unread of their own: the file's row does. A caption that mentions the member is
  an unread mention all the same, for the `@` of the chat list (DESIGN-chatlist-badges.md 2.2), and with Only when
  someone mentions you on, the notification of the file's row is that of a mention (DESIGN-group-mentions-hidden.md
  section 2).
- They end with the file's row, by its auto-delete end.
- A record that withholds its tail brings no caption: a BEGIN of the file that brings that tail does.
- A restore of a backup that carries the caption of a member's file with its marks (The mark, below) writes its rows
  once, as they were: a later BEGIN or record of the file with the same tail writes nothing again, and the author's
  proves the rows the restore wrote, those nothing proved too.

**Replies, reactions, deletes.** The rows of such a caption have no message id of their own (0): they never went as
messages.
- A reply or a reaction to one of them is one to the file's row, and names that row.
- A reply to the file, or to a row of its caption, quotes only the label of the file's kind ("Photo") or of its album
  ("Album: 2 photos"), never the words of the caption: the reply goes to the whole group, the caption only to the
  members the file goes to. A file whose caption came as a text is quoted by its caption, as before. Vectors:
  `heads.beginCaptions` of `tools/replies`.
- A delete of the file, for everyone (`0x42`), by a moderator, by its end or for me, takes the rows of its caption
  with it. A row of the caption alone is deleted only on the device that deletes it: no `0x42` can name it.

**The mark.** Each row of such a caption keeps a mark, on the author's device and on a member's, and with it:
- it never goes as a text of the group: not from the outbox, not by Send again, not as an edit;
- no serve sends it as a text (NETWORK.md C6 rule 36 and rule 74, docs/DESIGN-history-new-members.md rule 10). The
  record of its file carries it, in the tail, where records go;
- it has no Edit (docs/LONG-TEXTS.md 7.6, rule 2): an edit `0x41` goes to the whole group. A caption that waits for
  its file's first BEGIN changes in place, within the limits above.

Each client keeps the mark with the row in its store. iOS keeps it in `beginCaptionOf` of each row of the caption,
which names its file, and keeps the hash of the tail the caption came from in `beginCaptionTail` of the file's row:
two properties that step 60 of its Realm schema adds, nil on every row before it. Android keeps both in the column
`begin_caption` of GroupMessage, which step 10266 of its schema adds, null on every row before it: on each row of the
caption the id of its file's row on the device, in decimal, as the id of a file can be that of the rows of two
members; on the file's row the SHA-256, in hex, of the bytes the caption came in, the tail of v1 or the bytes of a
BEGIN of v2 after its first 355. On the row of a file of its own Android keeps the way its caption took as its first
BEGIN went: the SHA-256 of the bytes it went in, or "" when it went as texts, did not go, or there was none. It
keeps those bytes in `g_opts`, under `kqfcap:` and the id of the file's row, and every BEGIN of the file carries
them, but for a file a restore left with the hash and none of them (One way a file, above). The rows of a caption
that did not go keep the id of their file's row as well.

A backup carries the mark of the caption of a member's file too (01.01.2027): on the line of the file the hash of the
bytes its caption came in (`captionTail`), and on the line of each row of that caption the line of its file
(`captionOf`, docs/PROFILE-BACKUP.md 4.7); each row keeps the author it names, a row nothing proved with
`"unconfirmed"`. A restore keeps the hash on the file's row and gives each row the mark of its file's row, the file of
the same member: the rows stand under the file as before, a reply to the file quotes its label alone, a delete of the
file takes them, no serve sends them, and a later BEGIN or record with the same tail writes nothing again (Taking it,
above). Android writes and restores these keys while the switch of the fields is on; with it off, a backup and the rows
are as before. iOS and the desktop leave them out of a restore.

**Not sent.** Under the words of a caption of ours that did not go with its file, in the bubble of its file or of its
album, stand the mark of a message that did not go and its word, "not sent"; the file keeps its own mark. A screen
reader says the caption and that word as one, "At the river, not sent", before the state of the file. A row of such a
caption that stands on its own, outside the bubble of its file, takes that mark as a message that did not go does,
and the row of the chat in the list shows no mark for it. Nothing offers Retry, Send again or Edit for such a caption
(The mark, above). A caption in the fields of its file's BEGIN, one that went as texts and a member's show neither. A
backup carries the way the caption of a file of ours took and, on each row of that caption, the line of its file
(`captionWay` and `captionOf`, docs/PROFILE-BACKUP.md 4.7), never the bytes under `kqfcap:`. A restore applies the
way of each caption. The rows of a caption that did not go (`""`) stand as not sent again. The rows of a caption that
went in the fields (the hash of those bytes) stand as sent, with no Retry, Send again or Edit, and nothing sends
them; the device restored has none of those bytes. On Android the file goes again as a file of ours from before the
switch goes (One way a file, above), its BEGIN with no fields and then its chunks, to a member that asks for it and
by its Send again once its send failed or was cancelled; on iOS a file of ours a restore wrote goes to no one again,
as before (One way a file, above). A file of ours with no way that a row of a caption names, as in a backup made
while that caption waited for the first BEGIN of the file, takes the way `""`: its rows stand as not sent, and a
reply to the file quotes none of their words (Replies, reactions, deletes, above). Android (31.12.2026) and iOS
(01.01.2027) show the mark, and write and restore the keys, while the switch is on; with it off, a backup, the
bubbles and the marks are as before. The desktop leaves the keys out of a restore.

**Wakes.** A caption in the fields wakes nobody of its own. The wake of its file goes only to the contacts of the
members it goes to (docs/PUSH_PREVIEWS.md, "Who is woken", condition 5) and carries `ac` and `fc` as before, and `m`
when the caption's mention block lists the key of the woken contact's member, as the wake of the caption as a text
would (DESIGN-group-mentions-hidden.md section 4). The wake of a single photo or video carries no word of its caption:
it says only its kind.

**Old clients.** Read in the code of the last releases, Android 0.2.119, iOS 1.4.45 and the desktop 0.2.116:
- a member on one of them that the file goes to gets the file without its caption, and nothing says that one was
  there:
  - a tail of v1 with fields: Android `BeginTail.read`, iOS `OCTBeginTail readBegin:` and the desktop
    `Air::BeginTail::read` check only that the poster fits in the tail, and pass over what follows it;
  - a tail of kind `00`: the same readers give no tail for a kind other than `01` and `02`, and the BEGIN goes on as
    one without a tail;
  - a BEGIN of v2 with fields: Android `LargeFileRules.parseBeginV2`, iOS `OCTLargeFileRules parseBeginV2:` and the
    desktop `Air::LargeFiles::parseBeginV2` refuse one only when it is shorter than 355 bytes, and read it at fixed
    offsets. Android drops a file packet over 37,000 bytes before that; iOS and the desktop take any length there;
- a member the file does not go to gets nothing of it, its caption with it;
- an old client that keeps the file or its record sends the tail as it came, the fields in it;
- an old author sends a caption as a text, as before, and a member of this contract takes it as before.

## 12. The time a group's file was sent (GRP-24)

Decided on 15 December 2026 (inbox #141, parity GRP-24). A file of a group says when it was sent, and every member
dates it by that time as it dates a text of the group's history (docs/MESSAGE-TIME-AND-EDITS.md section 2.4): the
sender's moment, never later than the file came here. Until now each device dated a file of another member by when it
came: a voice note sent at 15:19 to a member who was away said 16:30 there, and the quote of a file without a caption,
which finds its file only within 5 s of the time its head carries (tools/replies, `sameTimeMs`, never wider), found
nothing on a device that took the file more than 5 s apart from the one that replied.

**The field.** The two v1 packets that start a file have held 4 bytes for this since TRIfA, at offset 40, right after
the message id: `created`, whole seconds since 1970 in UTC, big-endian as every number of these packets. Every shipped
client writes 0 there and none reads it (Android `HelperGroup.send_group_image` and
`NgcGroupFileTransfer.buildBeginPacket`; iOS `appendCreateTimestampToData:` of `OCTNgcGroupFileTransfer.m`; the desktop
`ngcBeginPacket` and the single packet of `core.cpp`).

- **Single packet `01 11`**, a file of 1 to 36,701 bytes:

  ```
  magic(6) 66 77 88 11 34 35 | 01 | 11 | msgId(32) | created u32 | name(255, zero padded) | the file's bytes
  ```

  The file's bytes run to the end of the packet, so nothing can follow them.
- **BEGIN `01 12`**, its 315 bytes and the tail of section 11.3:

  ```
  magic(6) 66 77 88 11 34 35 | 01 | 12 | msgId(32) | created u32 | name(255, zero padded)
  | size u64 | chunkPayload u32 | chunks u32 [| the tail of section 11.3]
  ```

- Nothing else says a time. A CHUNK `01 13` holds its index at offset 40, a REQUEST `01 14` its count, and a BEGIN of
  v2 `02 12` its `flags` (section 3): a file of v2 is dated by when its BEGIN came. A time for v2 would be a flag of
  its own, a later version of this section.

**Writing** (vectors `createdWrite`, `singleCreated`, `beginCreated`).
- The sender writes in `created` the whole seconds of the moment its own row of the file is dated by
  (docs/MESSAGE-TIME-AND-EDITS.md section 2.4, 1: ours when we sent it), so that it and every member date the file
  alike.
- 0, no time, for a moment before 1970 or past what 4 bytes hold (7 February 2106).
- **One time for one file.** Every packet that starts the same file, under the same message id, carries the same
  `created`: each BEGIN of it, to a member who comes later too, a resend of it, one after a restart of the app. It is
  the time of the row, never the moment a packet goes.
- **A member who passes the file on** through the history of the group (`01 03`, DESIGN-ngc-signed-history-sync.md
  section 5.1) writes in its `ts` the moment it dates the file by (below): the sender's time, when the file said one,
  goes on with it.
- **A forward is a new file.** A file forwarded, to the same group or to another chat, goes under a new message id,
  and its packets carry the time of the forward itself, never the time of the file it forwards (main, 15 December
  2026). A forward dated by its original would come at the end of the log with the time of a day long past, among
  the messages around it, and the times of the log would no longer run in order.

**Reading** (vectors `createdRead`; docs/MESSAGE-TIME-AND-EDITS.md, the `shown` cases s12 to s16).
- A receiver reads `created` from a `01 11` holding at least one byte of file after its 299 bytes, and from a `01 12`
  of at least its 315 bytes. Any other packet says no time.
- 0 says no time: the file is dated by when it came, as before.
- Otherwise the file is dated by `created` × 1000, never later than it came here: min(`created` × 1000, when it came).
  A clock of the sender's that runs ahead never dates a file after its arrival; one that runs behind dates it that far
  back, as it does the sender's texts of the group's history (accepted on 14 December 2026).
- When it came is the moment the receiver makes the file's row, as today: when its single packet came, or the first
  BEGIN of it. A later BEGIN of a file whose row is here changes nothing of its time, whatever it says.
- That moment is the file's wherever it is shown and in the head of a reply to it (docs/MESSAGE-TIME-AND-EDITS.md
  section 2.4). The rest stays as each client has it: the order of the log and of the list of chats (a file takes its
  place by when it came, at the end of the log for one that came late, on every client: main, 15 December 2026), the
  unread mark and count, the notifications, auto-delete, and the days of the log.
- A backup carries it: `sentAt` of a file's line (docs/PROFILE-BACKUP.md section 4.7), its `t` when it came.

**Older clients.** They pass over `created` as they passed over the zeros: a file of a new sender is dated by when it
came on an older client, and a file of an older sender, 0, by when it came on a new one. Nothing else in the packets
changes, so files go between old and new clients both ways as before (section 8).

Vectors: `createdWrite` (what a sender writes for a moment, a forward among them), `createdRead` (what a receiver reads
from a packet), `singleCreated` and `beginCreated` (every byte of a `01 11` and of a `01 12` with their time).
