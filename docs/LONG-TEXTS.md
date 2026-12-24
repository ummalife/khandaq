# One text up to 4096 characters

Version 1, 24.12.2026 (task 50, parity MSG-44), written against the queue head `c43679475` from what the three
clients do, with the coordinator's decisions of 24.12.2026: a text sent to a person or a group goes as one text; one
message holds up to **4096 characters counted in UTF-16 code units**, as Java's `String`, Foundation's `NSString` and
Qt's `QString` count them; a longer text goes on by itself as further messages of up to 4096 each. Saved Messages
follow the same rule. This version is the rule of the cut and of the counter for every chat, and what a text to a
person and its edit carry on the wire. A group keeps its parts of today until version 2 (section 7).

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

The counter under the field of a chat with a person, of Saved Messages and of the comment of a forward:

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

A text that never left and changes where it waits (docs/MESSAGE-TIME-AND-EDITS.md 3.1) goes under a new hash when its
old words were longer than one Tox message: chunks of a send of them that failed may lie with the receiver, which would
put the new words together with them (2 below). Android keeps no hash for a text whose send failed, so it goes again
under a new one. The caption of an album keeps the tag that pairs it with the album, so when one longer than one Tox
message changes where it waits within 120 s of a send of it that failed, the receiver may put it together from old and
new words.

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

## 5. Saved Messages

A note follows section 2: one longer than 4096 is kept as several notes, in order, with the counter of section 3. A
note kept before stays as it is. An edit of a note keeps no limit and no counter (docs/MESSAGE-TIME-AND-EDITS.md 3.1,
rule 2): it changes this device only.

## 6. An edit

### 6.1 The rule

1. An edit of a text to a person holds at most 4096 units without its head, whether it goes as a packet or changes
   a text that never left; past it the counter says so (section 3), and Save saves nothing: it says the same and the
   edit stays open.
2. To a person, an edit of up to 1300 bytes goes as the packet 186 of version 1, as today; a longer one as version 2
   (6.2), in up to 16 packets. One longer than those can carry, 21296 bytes, is refused as too long.
3. A text that went in chunks is one row with one hash: it is edited as any other text of ours that reached them
   (docs/MESSAGE-TIME-AND-EDITS.md 3.1, rule 4, its version 9).
4. In a group an edit stays as today (0x41, 1300 bytes) until version 2 of this document.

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

Unchanged in version 1: a group text goes as messages of up to 1372 bytes and its counter counts bytes. Version 2 of
this document gives groups the rule of section 2 and its counter.

## 8. What changes in each client

| Client | What |
|---|---|
| Android | the cut of section 2 for a text to a person, a caption and a forward, and for Saved Messages; the counter of section 3 in the field of a person's chat, of Saved Messages and of a forward's comment; the flag of a friend remembered by key, the 10 s of 4.1 and the order of a friend's texts; a text that went in chunks editable, version 2 of 186 both ways; the reading of 182 drops what is not UTF-8 |
| iOS | 182 put together and taken as one text, 185 sent from the loop that runs Tox and read, the flag remembered, chunks sent to a friend that takes them, the 10 s of 4.1; the cut of section 2 and the counter of section 3; version 2 of 186 both ways |
| Desktop | the same as iOS, after the phones (stage 3 of task 50); until then a phone sees it as a friend that does not put chunks together and sends it parts |

docs/PARITY.md MSG-44 follows each client's commit; MSG-03 follows section 6.

## 9. Cases

`tools/long-texts/long_text_vectors.json`, made by `tools/long-texts/build_long_text_vectors.py`. A text is `text`, or
`pieces`, a list of `[string, count]` whose strings, each repeated `count` times, make it; `head` is a string that
opens it. Its numbers: `limit`, `counterLeft`, the sets of section 2.1 (`lineBreaks`, `spaces`, `stops`,
`fullStops`, `closers`, as hex code points), `person` (section 4) and `edit` (section 6).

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

A client's test feeds `cuts` and `counter` to its own cut and counter, `goes` and `keepalive` to its own rule and
reader, and the packets to its own writer and readers; the caps of 4.3 and 6.2 and the 10 s of 4.1 are its own tests.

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
