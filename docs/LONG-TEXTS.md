# One text up to 4096 characters

Version 1, 24.12.2026 (task 50, parity MSG-44), written against the queue head `c43679475` from what the three
clients do, with the coordinator's decisions of 24.12.2026: a text sent to a person or a group goes as one text; one
message holds up to **4096 characters counted in UTF-16 code units**, as Java's `String`, Foundation's `NSString` and
Qt's `QString` count them; a longer text goes on by itself as further messages of up to 4096 each. Saved Messages
follow the same rule. This version is the rule of the cut and of the counter for every chat, and what a text to a
person and its edit carry on the wire. Version 2, 24.12.2026 (stage 2 of task 50), written against master
`3beb9ce63` with the coordinator's decisions of the same day: a group's text follows the cut and the counter too, and
a message of it longer than a message of the group holds goes as its parts with their map before them, which a client
of this version shows as one message, one notification and one unread, and a client before it as the parts
(section 7).

| File | What |
|---|---|
| `docs/LONG-TEXTS.md` | this document |
| `tools/long-texts/build_long_text_vectors.py` | the reference (Python, standard library) and the cases |
| `tools/long-texts/long_text_vectors.json` | the vectors the clients' tests read; `python3 -I tools/long-texts/build_long_text_vectors.py --check` checks them |

The words MUST / SHOULD are used as usual. Where this document and the vectors disagree, the vectors win and the
document gets fixed. A length or a place in a text is a count of UTF-16 code units ("units"); a size on the wire is
a count of bytes of UTF-8. Paths:
A = `khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`,
I = `khandaq-ios/Antidote/`, O = `khandaq-ios/local_pod_repo/objcTox/Classes/`, D = `khandaq-desktop/src/`.

## 1. What the clients do today

One Tox message holds 1372 bytes, and msgV3 keeps 38 of them for the id and the time of the message: 1334 bytes of
text.

- **Android** sends a longer text whole, in chunks (the packet 182, section 4.3), to a friend whose keepalive (185)
  since their link came up says that it puts chunks together; to anyone else, and to every friend who is away, it
  sends messages of up to 1334 bytes cut by `MessageSplitter` (A), each a row of its own, dated one second apart.
  What a keepalive said is kept in memory only: it is gone when the link goes, and a whole text that waited is cut
  into parts as soon as the friend comes back, before their keepalive can say anything
  (A TrifaToxService.java `split_waiting_texts_that_cannot_go_whole`).
- **iOS** cuts at 1334 bytes too (I AirConversationModel.swift, `AirComposeLimit`), dates the parts one second
  apart, and neither sends nor reads 182, 183 and 185.
- **The desktop** cuts at 1322 bytes, between two code points (D model/message.cpp).
- **A group text** goes as messages of up to 1372 bytes on every client.
- Every part arrives as a message of its own: a row, a notification and an unread each.
- **An edit** holds at most 1300 bytes (186 to a person, 0x41 in a group). Android offers none on a text that went in
  chunks (docs/MESSAGE-TIME-AND-EDITS.md 3.1, rule 4).
- The counter under the field counts bytes (1334 to a person, 1372 in a group).

## 2. The cut

### 2.1 The rule

1. **The head is not counted.** What opens a text before the words the person wrote is its head: the header of a
   reply (`[KQ|` up to its `[KQ/end]` line, design/DESIGN.md "Replies, forwards, reactions") and the header lines of
   a forward; in a group the mention block too. The head always stays in the first message and never counts towards
   its 4096.
2. **A text whose words are at most 4096 units is one message.** An empty text is none.
3. **A longer text is cut.** The first message holds the head and at most 4096 units after it; every next one holds
   at most 4096. Where a message's counted part starts at `a`, its cut is the last place `p` of the first kind below
   that has one, looked for only in the second half of its room, `a + 2048 < p <= a + 4096`:
   1. **A paragraph:** a line break at `p`: U+000A, U+000D, U+2028 or U+2029.
   2. **A sentence:** `p` right after a stop and the closers that follow it, the run of stops and closers ending at
      `p`. The stops are `.` `!` `?` U+2026, U+061F, U+06D4, U+0964 and U+0965, and after them the unit at `p` MUST be
      white space; the full stops U+3002, U+FF01, U+FF1F and U+FF61 need nothing after them. The closers are
      U+0022, U+0027, U+0029, U+005D, U+007D, U+00BB, U+2019, U+201D, U+3009, U+300B, U+300D, U+300F, U+3011,
      U+FF09, U+FF3D and U+FF5D. A run of closers without a stop ends no sentence; neither does a stop before a
      digit, as in "3.14".
   3. **A space:** U+0020, U+0009 or U+3000 at `p`. A no-break space is no space.
   4. **Otherwise** the last place `p` with `a < p <= a + 4096` between two grapheme clusters (2.2). When there is none,
      one cluster being longer than a message, the last place between two code points: never inside a surrogate
      pair.
4. **White space goes at a cut of kinds 1 to 3.** White space is the line breaks and the spaces above. The message
   ends before the run of white space around `p`, and the next one starts after it, so no message starts or ends
   with white space there (and the indent of the line after a paragraph goes too). A cut of kind 4 drops nothing.
5. **A message never starts with a code point that belongs to the one before it:** a mark (Mn, Mc, Me), ZWJ, a skin
   tone (U+1F3FB to U+1F3FF) or a tag (U+E0020 to U+E007F). A place of kinds 1 to 3 after which one would open the
   next message is no cut.
6. White space that is all that is left after a cut makes no message.

The run of rule 3.2 is looked for within the message, never before its counted part.

### 2.2 Grapheme clusters

Each client takes its platform's extended grapheme clusters (Android `java.text.BreakIterator`, iOS `Character`, the
desktop `QTextBoundaryFinder`) and keeps these together besides, whatever its platform says: CR LF; ZWJ with the code
points on both sides of it; a mark, a skin tone or a tag with the code point before it; the two regional indicators of
a flag, counted in pairs from the start of their run. Android's `MessageSplitter.holdsTogether` is this list. The
reference has only the list, and the vectors hold only text where the list and the platforms agree (an emoji family,
flags, skin tones, accents, surrogate pairs): a platform may keep more together (a Hangul syllable written in jamo, an
Indic conjunct), which only moves a cut of kind 4 a little earlier.

## 3. The counter

The counter under the field of a chat with a person, of a group (since version 2, its edit in 7.7), of Saved Messages
and of the comment of a forward:

1. It counts the words of the field in units. The header of a reply is not in the field and is not counted.
2. It says nothing while more than 409 units are left (shown once the left units, times 10, are fewer than 4096).
3. Up to the limit: **"N characters left"**, N being 4096 less the count.
4. Past the limit, a new text: **"Goes as N messages"**, N being the number of messages of section 2.
5. Past the limit, an edit (section 6): **"N characters over the limit: too long to save"**, in the colour of a fault,
   and Save does nothing.

An emoji outside the Basic Multilingual Plane counts 2, as the units count it.

## 4. A text to a person

### 4.1 How each message goes

Each message of section 2 goes as one of these (`goes` in the vectors):

1. **One:** at most 1334 bytes with its head: one Tox message, as today.
2. **Chunks:** longer, to a friend whose keepalive since their link came up says they put chunks together: one row,
   sent whole in chunks (4.3), at once.
3. **Waits:** longer, to a friend who is away or whose link came up less than 10 s ago with no keepalive yet, and who
   is remembered as putting chunks together (4.2): one row that waits whole and goes as chunks once their keepalive
   says so. When their link has been up for 10 s with no keepalive, or one came without the flag, it is cut into the
   parts of 4 then and there, its time kept.
4. **Parts:** longer, to anyone else: messages of up to 1334 bytes cut as today (Android `MessageSplitter`, iOS
   `AirConversationModel`, the desktop message.cpp), each a row of its own, the head in the first. They wait while
   the friend is away.

A friend's texts go in the order they were written: while a whole text waits for a keepalive (3), the texts written
after it wait with it.

### 4.2 The keepalive, 185

`[185][flags]`. The flag 0x01: this client puts chunks together. A packet of one byte, or one without the flag,
says no; the bits besides 0x01 and the bytes after the second are not read.

1. A client that puts chunks together sends it to every friend whose link is up: as soon as the link comes up
   (Android at the next tick of its monitor, within 5 s), then every 30 s, from the loop that runs Tox and from
   nothing else. On iOS that is while Tox runs: in the foreground, in the background while iOS lets it, and during a
   push wake (PushWake.swift; the notification extension runs no Tox).
2. **Live:** what the friend's last keepalive since their link came up said; unknown until one comes.
3. **Remembered:** what the last keepalive of a friend said, kept with the profile by their public key, across links
   and runs: Android in its options table (`g_opts`), iOS and the desktop in the profile's settings. Every keepalive
   writes it; silence never does. A friend never heard is not remembered as putting chunks together.

### 4.3 Chunks, 182 and 183

The payload is `[msgV3 hash 32][sent, unix seconds, u32 big-endian][the text, UTF-8]`, cut into chunks in its order:

| Bytes | What |
|---|---|
| 0 | 182 |
| 1 to 8 | the message id: the first 8 bytes of the hash |
| 9 to 10 | the index of the chunk, from 0, u16 big-endian |
| 11 to 12 | the count of chunks, u16 big-endian |
| 13 on | the chunk: 1 to 1360 bytes of the payload |

A sender puts 1024 bytes in every chunk but the last (Android 256 or 512 on a weak link) and sends them all at once,
in order, each tried up to three times. The hash is the msgV3 hash of the text's row: its receipt comes as for any
msgV3 text, and a text sent again goes under the same hash.

A text that never left and changes where it waits (docs/MESSAGE-TIME-AND-EDITS.md 3.1) goes on iOS under a new hash
when its old words were longer than one Tox message: chunks of a send of them that failed may lie with the receiver,
which would put the new words together with them (2 below). On Android a waiting text goes under one id, the same at
every attempt and in every wake, whatever its words (docs/PUSH_PREVIEWS.md, "A text's preview in its chat"). The
caption of an album keeps the tag that pairs it with the album. So on Android, and for such a caption, when one longer
than one Tox message changes where it waits within 120 s of a send of it that failed, the receiver may put it together
from old and new words.

A receiver:

1. drops a packet shorter than 13 bytes, with a count of 0 or more than 4096, an index not below its count, or with
   no chunk or a chunk of more than 1360 bytes;
2. puts chunks together by friend and message id; drops a chunk whose count differs from the first one's, and a
   chunk it holds already;
3. holds at most 4 texts being put together for a friend and 24 in all (a new one pushes out the one fed longest ago,
   of the same friend first), at most 1 MiB of one text and 8 MiB in all (a text over it is dropped), and drops one
   fed nothing for 120 s;
4. reads a complete payload that opens with its message id and is at least 36 bytes long as hash, time and text;
   any other is the bare text of an earlier sender, its hash SHA-256 of the message id and the payload, its time none;
5. drops a text that is not UTF-8;
6. takes the text as a msgV3 text with that hash and time: one row, one notification, one unread, and its receipt; a
   copy that comes again (the sender sends until the receipt comes) is dropped by its hash, and the receipt goes
   again.

Android sends `[183][message id][index][index]` for every chunk it takes. No sender reads it, and another client
need not send it.

### 4.4 A phone asleep

Android starts the network again (`ConnectionHealthMonitor.tickFriendKeepalives`) when a friend that sends keepalives
has been silent for 60 s and three more ticks of 5 s pass: at least 70 s after the last thing it heard from them. A
phone that sleeps stops its keepalive and toxcore's own pings together; toxcore drops the link 32 s after the last
ping it heard (`FRIEND_CONNECTION_TIMEOUT`, four pings of 8 s), which is at most 62 s after the phone's last keepalive
(the next one was due within 30 s), and a link that went resets the silence. So a phone asleep never makes Android
start the network again; this holds because iOS sends the keepalive only from the loop that runs Tox (4.2). Android's
FriendKeepaliveTickTest plays it.

### 4.5 Order and time

Each message, and each part, says a second of its own: the first the second it was written, every next one a second
later, as Android's parts do today (`MessageSplitter.PART_GAP_MS`). A receiver stands them in that order, whether they
came live or late (docs/MESSAGE-TIME-AND-EDITS.md 2.4.3).

In the author's log a text or a file of ours sent to the person right after a text of ours of several messages
stands after its last message.

In the author's log a file of ours to the person stands after the text sent to them before it, and a text sent
after the file stands after it: the row of a file is dated when it was sent, but at least 1 ms after the last
message of the text before it, which may say a second to come, and the next text at least 1 ms after the file. So
a file sent or forwarded right after a text of several messages stands after its last message, and a caption
written right after the file stands right under it: the words a chat draws as its caption, which wait for its
offer (docs/MESSAGE-TIME-AND-EDITS.md 2.4.4, rule 1). A file says no time to the person, who stands it where it
came (2.4.3 there, rule 4).

## 5. Saved Messages

A note follows section 2: one longer than 4096 is kept as several notes, in order, with the counter of section 3. A
note kept before stays as it is. An edit of a note keeps no limit and no counter (docs/MESSAGE-TIME-AND-EDITS.md 3.1,
rule 2): it changes this device only.
A file kept right after a text of several notes stands after its last note, as a file of ours to a person (4.5).

## 6. An edit

### 6.1 The rule

1. An edit of a text to a person holds at most 4096 units without its head, whether it goes as a packet or changes
   a text that never left; past it the counter says so (section 3), and Save saves nothing: it says the same and the
   edit stays open.
2. To a person, an edit of up to 1300 bytes goes as the packet 186 of version 1, as today; a longer one as version 2
   (6.2), in up to 16 packets. One longer than those can carry, 21296 bytes, is refused as too long.
3. A text that went in chunks is one row with one hash: it is edited as any other text of ours that reached them
   (docs/MESSAGE-TIME-AND-EDITS.md 3.1, rule 4, its version 9).
4. In a group an edit is 7.6's: 0x41 of up to 1300 bytes, and none of a whole of more than one part.

### 6.2 The packet 186, version 2

| Bytes | What |
|---|---|
| 0 | 186 |
| 1 to 2 | `K` `Q` |
| 3 | 2 |
| 4 to 35 | the msgV3 hash of the text it changes |
| 36 to 39 | the time of the edit, unix seconds, u32 big-endian |
| 40 | the index of the packet, from 0 |
| 41 | the count of packets, 1 to 16 |
| 42 on | the slice: 1 to 1331 bytes of the new text's UTF-8 |

The sender cuts the UTF-8 every 1331 bytes, through a character where one falls there, and sends the packets at
once, in order. While the friend is away the edit waits as an edit of version 1 waits, and goes whole when they come.

A receiver:

1. drops a packet shorter than 43 bytes, with a count of 0 or more than 16, an index not below its count, or a slice
   of more than 1331 bytes;
2. puts slices together by friend, hash and time; drops a slice whose count differs from the first one's, and one it
   holds already;
3. holds at most 2 edits being put together for a friend and 16 in all (a new one pushes out the one fed longest ago)
   and drops one fed nothing for 60 s;
4. drops a new text that is not UTF-8, and takes any other as an edit of version 1 is taken: on an incoming text of
   that friend with that hash, the later time winning, and kept until its text comes when it comes first.

### 6.3 Clients before this version

Every client before this version reads only version 1 and drops version 2 (Android `HelperMessageEdit`, objcTox
`OCTTox`, the desktop `airmessagemarks.cpp`). An edit of more than 1300 bytes therefore reaches only clients of this
version: one before it keeps the words it had, while the author's chat shows the new ones. An edit of up to 1300
bytes reaches every client, a text that went in chunks included.

## 7. A group

Version 2. Before it every client sent a group's text as messages of up to 1372 bytes, each a row, a notification and
an unread, and its counter counted bytes (section 1).

### 7.1 How a text goes

A text to a group is cut by section 2: its head (the header of a reply, the header lines of a forward and the mention
block) stays in the first message and is counted in none. Each message goes as one of these (`groupTexts` in the
vectors):

1. **One:** at most `r` bytes with its head: one message of the group, as before. `r`, the room of a message, is
   1372 bytes, the most a message of the group holds, and 1348 in a topic (docs/DESIGN-group-topics.md 12.2), whose
   block takes 24 of them.
2. **Parts:** longer: its **map**, the packet `02 6E` (7.3), and right after it its **parts** (7.2), each a message of
   the group, in their order. Between the map and the last part its author sends no other text to the group, a
   caption or the notice of a large file included.

Each part goes with what every text of the group goes with (`02 51`, `02 69` when it goes more than 10 s after it was
written, `02 68` under a timer, docs/MESSAGE-TIME-AND-EDITS.md 2.5 and docs/AUTO-DELETE.md 4), but the push wake goes
once, with the first part. The messages of one text go one after the other.

Every text of ours to a group that goes with no file goes so, whatever sends it: one from the field, a forwarded text,
the location pin, a caption whose files were all refused; the head of a forwarded one is its header lines. A caption
that goes with its file goes as before this version, in messages of the group of its own, and is never a whole.
A client of this version draws the line there: by whether a file goes with the text, not by what sends it. iOS and
the desktop send no whole yet (docs/PARITY.md, MSG-44).

In a group where the first sight decides for its file (DESIGN-ngc-signed-history-sync.md section 12, rule 7), a
caption goes by the contract of docs/LARGE-FILES.md section 11.4 (29.12.2026), which no client writes yet: the same
messages, each as it would go here, in the fields of its file's BEGIN, never as texts of the group. A receiver
writes them at the row of the file plus `1 + j` ms, as the author dates its own.

In a topic every part opens with the topic's block, as every message of a topic does
(docs/DESIGN-group-topics.md 12.2, rule 2). The block is no part of the message here: the message, its parts, their
lengths and their hash (7.3) are its words without it, and a whole is in the topic of its first part (7.4).

The head stays whole in the first part when it holds fewer than `r` bytes. A sender leaves out the mention block when
the head would hold `r` bytes or more with it, its mentions then being the `@` names of the words alone, as Android
does; a head that still holds `r` bytes or more is cut as the words are (7.2, with `h` 0).

The author's own log shows the message as one from when it is sent (7.4). Waiting for the group
(docs/MESSAGE-TIME-AND-EDITS.md 2.5) it waits whole, and when it goes, it goes as above: its parts cut from its words
as they are then, the map right before the first.
When a part after the first waits for the group, the parts from it on wait, each a row of its own, and then go in
their order, one right after the other with no map, before any other text of ours to the group: until they went,
every other text of ours to that group waits behind them, the notice of a large file excepted, which goes right after
its file's BEGIN (docs/LARGE-FILES.md section 3). A receiver whose map still waits takes them as its parts (7.4); one
whose map ended shows them as messages of their own, and the history puts them together (7.5).
Every text of ours that waits for the group holds the texts of ours sent after it back the same way: one sent while
it waits, a caption with its file too, waits behind it and goes after it from the queue, in the order they were sent,
the notice of a large file again excepted. A caption that waits for its file's offer holds no text back, nor does a
text that toxcore refused.
When toxcore refuses a part, the text stops there as before: the parts that went stay in the log as messages of their
own, and the field takes the words from that part on. A text that waited is the exception, having no field: its
whole stops at that part and stays a whole, and that part and those after it wait as its rest, rows in their
order, so none of its words is lost.
What toxcore refused as the queue sent it, a text or the rest of a whole from the part refused on, waits with its
clock: the queue goes past it to the texts after it, and no text waits behind it. A client may keep that in memory
alone, its passes then going past it without trying it, or keep nothing and try it at each pass, going past it when
it is refused again. After a restart the first pass of the queue tries it once more, a refusal again stopping a whole
at that same part; until then it holds texts back as any text that waits.
While a part of a whole of ours waits as its rest, for the group or refused, the author's log shows the whole as
its parts, each a message of its own and those that wait with their clock; once its rest went, it is one message
again (7.4).

In the author's log the rows of a text are dated by when it was written, `t`: its message `m`, from 0, at `t + 16m`
ms and the part `k` of that message, from 0, at `t + 16m + k`, 16 being the most parts a map names; and `t` is at
least 16 ms for each message after the `t` of the text of ours to the group before it. So no row of another text
stands among them, also when a message changed in place as it waits (7.6, rule 2) goes in more parts than before,
and a queue that takes the oldest first sends them in their order.
The row of a file of ours to the group is dated by the same rule, as a text of one message, at its `t`, and its
`created` (docs/LARGE-FILES.md section 12) is the whole seconds of that `t`; the rows of a caption with it, `j`
from 0, are at `t + 1 + j`, and the `t` of the next text or file of ours is also at least 1 ms after the last of
them. So no file of ours stands among the messages of a text, nor a text of ours between a file and its caption.

### 7.2 The parts

A part starts where the one before it ended, the first at the start of the message, and the last ends at its end.
Where a part starts at the byte `a` of the message's UTF-8 and more than `r` bytes are left (7.1), it ends at the
last place `q` between two code points of the first kind below that has one in the end of its room,
`a + 1029 < q <= a + r`, and in the first part after the head, `q > h` (`h` the bytes of the head, 0 for a head of
`r` bytes or more):

1. **A paragraph:** `q` ends a run of white space (the line breaks and spaces of 2.1) that holds a line break.
2. **A space:** `q` ends a run of white space.
3. **A whole character:** `q` lies between two grapheme clusters (2.2).
4. **Otherwise** any `q`. When there is none, the first part is the head alone.

A run of white space ends at `q` when the code point before `q` is white space and the one at `q` is neither white
space nor one that belongs to the one before it (2.1, rule 5). So the parts put together are the message byte for
byte, the white space of a cut ends the part before it, and a part starts with white space only after a cut of kind 3
or 4. A part is never cut shorter than 1030 bytes for a better place, so a message of 4096 units, at most 12288 bytes
and a head of fewer than 1372, goes in at most 14 parts.

### 7.3 The map, 02 6E

The map goes to the group as a custom packet of its own, lossless:

| Bytes | What |
|---|---|
| 0 to 5 | `66 77 88 11 34 35`, the magic of the group's packets |
| 6 | 2 |
| 7 | `6E` |
| 8 | flags: 0 |
| 9 | N, the count of parts, 2 to 16 |
| 10 to 9 + 2N | the bytes of each part, in their order, u16 big-endian |
| 32 bytes | SHA-256 of the parts put together |
| 64 bytes | the author's signature |

106 + 2N bytes. The signature is Ed25519, by the author's history-signing key of the group
(DESIGN-ngc-signed-history-sync.md 4.1, the key of `02 51` and `02 02`), over

```
"KQ-WHOLE-1" || group_id(32) || author_pub(32) || the bytes 8 to 41 + 2N of the map
```

`group_id` being the group's chat id and `author_pub` the author's key in the group, as in the pre-image of `02 02`.

A receiver drops a map:

1. not of 106 + 2N bytes; with a flag; with a count below 2 or above 16; with a part of 0 bytes or of more than 1372;
   or with parts of more than 13660 bytes in all (4096 units of three bytes each and a head of 1372);
2. when it knows the author's history-signing key and the signature does not verify with it.

It takes a map whose author's key it does not know yet unchecked: the group's connection says who sent it, as it says
who sent a text.

### 7.4 A receiver

A receiver of this version keeps the maps that wait for their parts in the order they came: at most 8 of one member and
64 of a group, a new one pushing out the one that came first, each for 60 s from when it came. A text of a member to
the group (a private message is none, and neither is a copy of a text here, which is dropped as before):

1. when no map of theirs waits, is a message of its own;
2. is the next part of a map of theirs that waits when its UTF-8 has that part's length, the block of a topic it
   opens with (docs/DESIGN-group-topics.md 12.2, rule 4) not counted, and, after the first part, it opens with the
   block the first part opened with, or with none as that one did. It is tried against the map of theirs that took a
   part, when one did, and then against those that took none, in the order they came;
3. ends a map that took a part when it is not that map's next part; a map that took none waits on. A text that no
   map takes is a message of its own.

A map that ends, pushed out, past its 60 s or by 3, gives the texts it took back as messages of their own. When a map
has all its parts they are a **whole** when the SHA-256 of them put together, without their blocks, is the map's, and
messages of their own otherwise. They are the texts as they are when the last part comes: one that an edit (0x41)
changed after the map took it counts with its new words (7.6, rule 5).

A map names the bytes of each part and the hash of them all, not a hash of each, so a text is taken for a part by its
length: one of the length of a waiting map's first part that is no part of it waits for its notification until the next
text of its author ends that map by 3, or until the map's 60 s, and is then a message of its own (`j22` of `wholeRuns`,
section 9). Since a whole is made only of parts whose hash is the map's, the worst such a text does is a whole whose
parts are messages of their own, as with no map (`j24`), until the history puts them together (7.5). A map that took
none is passed over, not ended, for two cases. Toxcore holds back the texts of a member it has not confirmed yet, not
their packets (docs/DESIGN-online-badge.md 12.2, rule 5), so from such a member the maps of two wholes can come before
the parts of the first (`j07`). And a map whose first part toxcore did not take (7.1) waits its 60 s with no part, while
a whole after it is put together all the same (`j20`, `j21`).

A whole is one message. Its words are the block of its first part, when it has one, and its parts put together
without theirs (each part was cut between two code points, so they are UTF-8). It stands where its first part
stands, its head read from it as from any message, with one notification, one unread and one mark of a mention of
us. Its parts stay rows of their own, each with its id, its signature (`02 51`), its receipt, its end under a timer
and its tombstone, as every text of a group keeps them; but the first stands for the whole in the log, the chat
list, the count of unread and the search, and the others stand nowhere.

A text a map takes waits for its notification until the whole is made, 60 s at most, and a whole notifies once; texts
a map gives back notify then, each as a message of its own. The checks that take a text for a copy by its words alone,
without its id (iOS has two, of 15 and 45 s), pass a text that a waiting map takes as its next part: two parts of a
whole may hold the same words. A copy by its id is dropped as before, and no map takes it.

A whole notifies when any of its parts would have notified as a message of its own, so a mention of us in a later
part counts as one in the first. It notifies with its words, as a mention of us when they mention us, and as the
event of its first part, the one a push of its author woke for (docs/PUSH_PREVIEWS.md). A text whose row is gone
when it would notify (deleted, its history cleared, its group left) notifies nothing, and a whole with a row gone
is none: its texts that are there notify each as a message of its own.

While a map waits, a text it took is shown as it came, a message of its own: in the log and the chat list, counted
unread and marked for a mention of us as any text; only its notification waits. When the whole is made, its rows
become one message where the first stands: the first shows the whole's words, the others leave the log, the chat list
and the search, and they count as unread, or as a mention of us, no more: the whole is unread when its first part
is, and it is a mention of us when any of its parts was, its one mark moved to the first. A map that ends with no
whole leaves its texts shown as they are, each notifying then.

The maps that wait are kept in memory alone. When a client stops they end as at their 60 s, the texts they took
notifying then; after a restart none waits, and a text one took before it stays a message of its own, its
notification not given, which the history may make a part of its whole (7.5).

**The search** (docs/CHAT-SEARCH.md, and the search of all chats) looks in a whole's words as in one text: a word in
any of its parts finds the whole, and so does a word a cut went through; the whole is found once.

### 7.5 The history

A member that serves the history of a group (DESIGN-ngc-signed-history-sync.md 4.3, docs/DESIGN-history-new-members.md)
sends, on the same private path and right before the first of a whole's parts that goes in that serve, the private
packet `02 6E`: the whole's map as its author sent it, the author's key (32 bytes) and the message id of each part in
their order (4 bytes each), 138 + 6N bytes. That is the first part when the serve sends it; a serve that leaves the
first part out (one the member is known to hold, or one past the bounds of the serve) sends the map before the first
part it does send, and a serve that sends no part of a whole sends no map of it. It sends one only for a whole whose
every part it holds, each under its id (a part of ours that waits as the rest of its whole has none yet, 7.1), and
serves the parts as before. The map goes before all that goes with that part: its end (`02 68`, docs/AUTO-DELETE.md
section 8, rule 1) and its signed copy (`02 02`), and in a new member's session the records (`02 53`) of the files
that go right before it too. A serve that sends the signed copies of its rows ahead of them, as one block, sends the
map after that block, so after that part's signed copy, and before the rest that goes with that part: its end, the
records that go right before it and its row (`01 02`). A receiver puts the whole together in either order (`h01` and
`h09` of `wholeRuns`, section 9). One serve sends the map of a whole once: the 130 minutes and their long part
(docs/NETWORK.md C6, rule 36) are one serve, and as the long part goes newest first, there the map goes before the
newest of the parts it sends. The private part of the long catch-up in a private group (docs/NETWORK.md rule 74) is a
serve of its own and goes newest first up to now: there too the map goes before the newest of the parts it sends.
When toxcore refuses the map, the 130 minutes and the private part try it no more in that serve and serve its parts
all the same; a new member's session tries it as it tries each of its packets, and ends with `02 65` status 1 when
toxcore refused it ten times (docs/DESIGN-history-new-members.md rule 23). The map is no row of the serve: as a
record (`02 53`), it takes no place among the 500 rows of a new member's serve and counts nothing toward its 8 MiB
(docs/DESIGN-history-new-members.md rule 11).

A member that gets one drops it when its map is to be dropped by 7.3 rule 1, when it does not know the author's
history-signing key, or when the signature does not verify. Otherwise it keeps it, at most 64 for a group, a new one
pushing out the one that came first, and each for 60 s, until it holds a text of that author under each of its ids,
live or of the history. It looks for them when the map comes and when a text of that author under one of its ids
comes with the history; a live text that comes after the map does not make it look, nor does a signed copy, which
proves who wrote a row and is no row. A text of the history that the client does not hold as ours is the text of the
member it names, whether a signed copy proved it or not. Once it holds them all, the map is done: those texts are a
whole when they open with one block or with none, and their lengths and the SHA-256 of them put together, without
their blocks, are the map's; texts of a whole already, a text that a map of the group that waits took (7.4), or a
text of ours never are. A whole made so notifies nothing, and its parts after the first count as unread no
more. So the parts of a whole whose map did not come live are put together by the next serve of the history that
has it.

### 7.6 An edit, a delete, a reaction

1. A whole of more than one part that went has no Edit in this version (docs/MESSAGE-TIME-AND-EDITS.md 3.1, rule 5,
   its `whole` cases): the edit 0x41 names one message, so a client before this version would put the new words of
   one part in place of its old ones. No row of it has one, its first part or a part after it, nor a part that
   waits as its rest (7.1): its map went, with the bytes and the hash of its parts. A later version may edit one as
   the same N parts cut again, a 0x41 for each and a new map.
2. A text of one message that went is edited as before: 0x41, at most 1300 bytes. A text that waits for the group,
   of one message or of more, changes in place (rule 3 there), its words held to the 4096 units of a new message;
   it goes as 7.1 says. A caption that waits, each row of it, changes in place within one message of the group, `r`
   bytes with its head: it goes with its file in messages of its own and is never a whole (7.1). Android tells a
   row of a caption by its date (7.1), 1 ms after the row of its file or after the row of the caption before it,
   or by the edit opened on its picture; so a text of ours dated 1 ms after the last row of a caption is one too.
   A caption that went in the fields of its file's BEGIN (docs/LARGE-FILES.md section 11.4) has no Edit, on any
   row of it. Where rule 7 decides for its file as its first BEGIN goes (11.4 there), a row of a caption that waits
   changes only within the room of that BEGIN's fields, with the words of the other rows: past it, the Save says
   Too long.
3. **Delete for everyone** sends 0x42 for each part, which a client before this version takes part by part. A client
   of this version takes any delete of a part of a whole, 0x42, a moderator's or the end of its timer, as the delete of
   the whole: all of its parts go, each with its tombstone. **Delete for me** takes all its parts too. A delete of a
   text a map took, while the map waits for the rest, takes that text alone: the map makes no whole with a text gone
   (7.4), and the texts it took that are there notify each as a message of its own when its last part comes or when
   it ends (`j25`, `j26` of `wholeRuns`).
4. A reaction (0x43), a reply and a forward of a whole name its first part; a forward and a copy take its whole words.
   A reaction or a reply that names another part, as a client before this version may send one, stands on the whole.
5. An edit 0x41 of a part of a whole, which a client of this version never sends, makes its parts messages of their
   own again, and then changes its part. An edit of a text a map took, while the map waits for the rest, changes the
   text where it stands: the whole is made of the texts as they are when its last part comes (7.4), so new words make
   none, and its texts are messages of their own.

### 7.7 The counter of a group

As section 3: the units of the field's words, the head not in them (the mention block is made at Send), and "Goes as N
messages" by section 2. An edit of a text of one message counts as before, against the 1300 bytes of 0x41. One that
changes a text in place as it waits counts the units of its words against 4096, and one of a caption that waits
its bytes with its head against `r` (7.6, rule 2).

### 7.8 A client before this version

It shows a whole's parts as messages of their own, each a row, a notification and an unread, the white space of a cut
at the end of the part before it; it drops `02 6E` on the group and on the private path alike, by its version and id
(DESIGN-ngc-signed-history-sync.md section 5). Its own long text goes in parts with no map, which a client of this
version shows as parts. What it does to a part, an edit, a delete or a reaction, is 7.6's.

### 7.9 Where a client keeps a whole

1. **Android:** GroupMessage keeps, on each row of a whole, `whole_first`, the id of the row of its first part, and
   `whole_index`, the place of its part from 1; both are 0 on every other row. The table `GroupWholeBook` keeps, by
   the row of the first part, the whole's words and its map as it came or as we sent it; its trigger deletes it with
   its row. Schema step 10265.
2. **iOS:** OCTMessageAbstract keeps `groupWholeFirst`, the uniqueIdentifier of the message of its first part, and
   `groupWholeIndex`; the OCTMessageText of the first part keeps the whole's words, `groupWholeWords`, and its map,
   `groupWholeMap`. Realm schema 59.

## 8. What changes in each client

| Client | What |
|---|---|
| Android | the cut of section 2 for a text to a person, a caption and a forward, and for Saved Messages; the counter of section 3 in the field of a person's chat, of Saved Messages and of a forward's comment; the flag of a friend remembered by key, the 10 s of 4.1 and the order of a friend's texts; a text that went in chunks editable, version 2 of 186 both ways; the reading of 182 drops what is not UTF-8 |
| iOS | 182 put together and taken as one text, 185 sent from the loop that runs Tox and read, the flag remembered, chunks sent to a friend that takes them, the 10 s of 4.1; the cut of section 2 and the counter of section 3; version 2 of 186 both ways |
| Android, version 2 | a group's text cut by section 2 with the counter of 7.7; its messages over 1372 bytes as parts (7.2) with their map before them (7.3), one wake; the receiver of 7.4, one notification and one unread for a whole, the search in its words; the map served and taken with the history (7.5); Edit, delete and reaction by 7.6; a whole kept by 7.9 |
| iOS, version 2 | the same |
| Desktop | the same as iOS, after the phones (stage 3 of task 50). Until then a phone sees it as a friend that does not put chunks together and sends it parts, and in a group it is a client before version 2 (7.8) |

docs/PARITY.md MSG-44 follows each client's commit; MSG-03 follows sections 6 and 7.6.

## 9. Cases

`tools/long-texts/long_text_vectors.json`, made by `tools/long-texts/build_long_text_vectors.py`. A text is `text`, or
`pieces`, a list of `[string, count]` whose strings, each repeated `count` times, make it; `head` is a string that
opens it. Its numbers: `limit`, `counterLeft`, the sets of section 2.1 (`lineBreaks`, `spaces`, `stops`,
`fullStops`, `closers`, as hex code points), `person` (section 4), `edit` (section 6) and `group` (section 7: its
numbers, `groupId`, and the `members` of the runs, each its `key` in the group, the `seed` of its history-signing key
and that key's public `hsk`).

- `cuts` (40): `head` and the text, a `limit` (4096, or a small one that shows a rule in a short text) and the
  `ranges` of its messages, `[start, end)` in units of the whole text.
- `counter` (14): `head`, the text of the field and whether it is an `edit`; what the counter `shows` (`left`,
  `messages`, `over`, or null for nothing) and its `n`.
- `goes` (12): the `bytes` of a message, whether the friend is `online` and for how long (`onlineMs`), what their
  keepalive said on this link (`live`: true, false, or null for none yet) and what is `remembered` (true, false, or
  null); how the message `goes` (`one`, `chunks`, `waits`, `parts`).
- `keepalive` (6): the `hex` of a 185 and whether it says the friend `reassembles` chunks.
- `chunkWrites` (2): `hash`, `sent`, `text` and the size of a `chunk`; the `packets` a sender writes.
- `chunkReads` (6): `packets` in the order they come; the `texts` a receiver takes, each with its `hash`, `sent` and
  `text`.
- `chunkDrops` (9): `packets` of which a receiver takes nothing.
- `editWrites` (7): `hash`, `editTime` and the text of an edit; its `version` (null for none) and its `packets`,
  each in `slices` as its header (`head`, hex) and the `bytes` of the new text's UTF-8 `from` an offset.
- `editReads` (12): `packets` in the order they come; the `edits` a receiver takes, each with its `version`, `hash`,
  `editTime` and `text`.
- `groupTexts` (23): `head` and the text of a group and, for a message in a topic, its `topic` (the room of a part is
  then 1348 bytes); its `messages` by section 2, each with its `range` in units of the text and its `parts` (7.2),
  `[start, end)` in bytes of the message's UTF-8, the block not in them.
- `mapWrites` (3): the `author` (a member of `group.members`) and the `parts` of a whole, each `[string, count]`; the
  `preimage` its author signs and the map, `packet`.
- `mapReads` (15): a `packet`; what a receiver `reads` of it (null: it drops it; else its `lengths` and `sha`) and,
  where it reads one, whether it `verifies` with the history-signing key of member A.
- `relayedWrites` (1) and `relayedReads` (5): the private `02 6E` of the history (7.5), its `map`, `author`, `ids`
  and `packet`; what a receiver `reads` of one (`lengths`, `author`, `ids`), or null.
- `wholeRuns` (35): what reaches a receiver that knows (`known`) the history-signing keys of these members, in
  `events`, each its time `at` in ms, the member it comes `from` (the author, for a text of the history and its
  signed copy) and its `kind`: `map` and `relayed` with their `packet`, `text` and `history` with the `id` and
  `words` of a text (the block of a topic opening them where it is in one), `signed`, the signed copy (`02 02`) of a
  text of the history with its `id` and `words`, `delete` of an `id` and `edit` of an `id` to its `words`; the
  messages it shows, `shown`, in the order of the log, each `from`, `ids` and `words` (a whole's by 7.4), and its
  notifications, `notified`, each its `at` and the `ids` of its message.
- `wholeSearch` (3): the `parts` of a whole, as strings, and a `query`; whether the search finds the whole, `found`.

A client's test feeds `cuts` and `counter` to its own cut and counter, `goes` and `keepalive` to its own rule and
reader, and the packets to its own writer and readers; the caps of 4.3 and 6.2 and the 10 s of 4.1 are its own tests.
It feeds `groupTexts` to its own cut of a group's text, signs `mapWrites` with the seed and reads the maps, plays
`wholeRuns` through its own receiver (its stand-ins for toxcore and the database where it needs them) and looks for
`wholeSearch` with its own search.

## 10. Choices made here that the coordinator's words do not settle

1. **The order of the cut** (a paragraph, a sentence, a space, then a whole character) and **its window**, the second
   half of the room: a message is never cut shorter than 2048 units for a better place.
2. **The head is not counted**, so a text that fits 4096 with a reply's header is still one message.
3. **Units, not characters as a person counts them:** an emoji of a surrogate pair counts 2, as the owner's words
   about Java's String, NSString and QString say.
4. **A friend is remembered by what their keepalive said**, and silence forgets nothing: a friend whose key moved to
   a client without chunks costs a text that waits 10 s when their link comes, then the parts.
5. **The texts after a waiting whole text wait with it,** so a friend reads them in their order on every client.
6. **An edit of a note keeps no limit,** as before: a note changes this device only.
7. **183 is not required** of a client: no sender reads it.
8. **Text that is not UTF-8 is dropped**, in 182 and in 186 of version 2 alike. Android read 182 leniently before.

Version 2:

9. **The map goes before the parts**, so a receiver knows at the first part that a whole comes and holds its
   notification; a map after them could name their ids, but would come after their notifications. A text of
   another length than the first part does not end a map that took nothing yet (7.4, rule 2): a text written
   before the map, which the group held while the receiver did not know its author yet, stands on its own. Nor
   does such a map stop the next: it is passed over, so the maps of two wholes that came before their parts make
   both, and a map whose first part never came stops no whole after it.
10. **The map holds no words:** the parts are the words, and their lengths and their hash say which they are;
    its author's signature over the hash confirms the whole as `02 02` confirms a row.
11. **A part ends in the last quarter of its room**, so a message of 4096 units goes in at most 14 parts, within
    the 16 a map holds.
12. **The white space of a cut stays**, at the end of the part before it, so the parts put together are the
    message; a client before this version shows it at the end of a part, where it shows nothing.
13. **A map of a member whose key is not known yet is taken live**, the connection saying who sent it, and **one of
    the history only with a signature that verifies**: a member that serves the history could put another's rows
    together otherwise.
14. **The history's map names the ids**, so a receiver puts together the rows it has, whenever and by whomever they
    came; the author cannot sign them, since they are made as the parts go.
15. **No Edit of a whole of several parts** in this version (7.6).
16. **A word a cut went through is found** by the search: a whole is one text.
17. **In a topic the block opens every part** (docs/DESIGN-group-topics.md 12.2) and is not in the map's lengths and
    hash: a client before this version shows each part in its topic, and a whole is of one topic.
18. **The rest of a whole goes before any other text of ours** (7.1), so a receiver whose map still waits puts the
    whole together; a text sent meanwhile waits for the next pass of the queue.
19. **A message has 16 ms of the author's log** (7.1), the most parts a map names, so a message changed in place as
    it waits never dates a part past the next text.
20. **A file of ours has the 16 ms of a message** (7.1), its caption the rows after it, so a file sent right after a
    text of several messages stands after it in its author's log, and a text sent right after a file stands after its
    caption.
21. **A file of ours to a person stands at least 1 ms after the text before it** (4.5), and is not dated as a text
    of one message as in a group (7.1): a text of one message to a person says a later second than the text
    before it, which would put each file of a Send in a later second than the one before it. Android dates the
    messages of a text a second apart, so a file sent within the seconds they say stood among them in its
    author's log, and the caption of the file after the last of them; it dates the file no earlier than 101 ms
    after that message, the least time between two of its texts to a person, by which the wake of the file
    finds its own row.
