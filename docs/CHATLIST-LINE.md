# The line under a chat's name (v4)

Task 54 (the owner, 28.12.2026): a row of the list of chats showed an empty line under the name, beside its time and
an unread count of 1. The line under the name shows the last message, short and on one line, as each new message
comes; a long text is cut to the width of the row, and the time and the count stay in view.

Inbox #256 (29.12.2026): a photo with its caption read in the list as the caption alone, as a text would, on every
client. Since version 2 the line of a photo, a video, a voice message and an album opens with the glyph of its kind,
and that of a picture with its caption says both (section 5).

Inbox #285 (30.12.2026): since version 3 the line of a chat shows the message its conversation shows last, in the
order of the conversation, and the row keeps its place in the list by when the chat last had something (rule 8).

Task 59 (the owner, 01.01.2027): on iOS the mark of our last message stood over the first letter of a draft. Since
version 4 that mark stands before the words of a message only, on the phones as on the desktop: a line that shows a
draft or typing has none (rule 14).

**Status:** contract, version 4 (01.01.2027): version 1 (28.12.2026), section 5 (version 2, 29.12.2026), rule 8
(version 3, 30.12.2026) and rule 14 (version 4), the decisions of each approved by the coordinator. iOS follows
versions 1 and 2 first, then Android, then the desktop; version 3 goes on Android first, then on iOS; version 4 on
both phones at once, the desktop having it already (section 6). **PARITY:** MSG-48 (versions 1 and 3) and MSG-49
(section 5), beside MSG-12 (drafts, and rule 14), MSG-20 (a photo and its caption as one message) and MSG-26 (a file
in the list of chats). Nothing new travels: the line is read from what each client keeps.

| File | What it is |
|---|---|
| `tools/chatlist-line/build_line_vectors.py` | the reference (Python, standard library, with the tables of `tools/names` and the blank of `tools/emoji`) and the cases |
| `tools/chatlist-line/line_vectors.json` | the vectors the clients' tests read; `python3 -I tools/chatlist-line/build_line_vectors.py --check` checks them (run by `design/check.sh`) |
| `tools/chatlist-line/build_caption_vectors.py` | the reference of section 5, on the logs and the caption rule of `tools/replies`, and its cases |
| `tools/chatlist-line/caption_vectors.json` | its vectors, version 1 of their own; `python3 -I tools/chatlist-line/build_caption_vectors.py --check` checks them (run by `design/check.sh`) |

Where this document and the vectors disagree, the vectors win and the document gets fixed.

## 0. Why the line was empty

A text can hold no visible word and still not be empty: a Hangul filler (U+3164), a blank Braille pattern (U+2800), a
zero width space, a lone variation selector. No client refuses to send one (iOS trims the spaces and line breaks of
Foundation, Android the white space of Java and a few zero width points, the desktop the white space of Qt), and none
of them took such a text for an empty one in the list: the row drew the points, which show nothing. The same row
showed nothing for a message it could not name, and for a chat whose messages had all gone.

## 1. The words

1. **Line breaks.** U+000A, U+000D, U+0085, U+2028 and U+2029 each become one space; CR LF is one line break.
2. **No words.** A code point is no word when it is White_Space or Default_Ignorable_Code_Point of Unicode 15.1, or
   U+2800. The vectors hold the set as ranges ("noWords"); the blank of the emoji rules
   ([DESIGN-emoji.md](DESIGN-emoji.md)) is part of it and stays as it is.
3. **A text with no words** says "Message" (`chat_list_preview_empty`), unless it is the caption of a picture or of an
   album (rules 10 and 11): a picture or an album whose caption has no words says what it is, as one without a caption
   does ("Photo", "Album: 5 photos"), whichever of their messages is the last. Version 1 said "Message" for the caption
   of an album in a group, which carries no mark of its album; since version 2 the line knows it as the conversation
   does (rule 11).
4. **The ends.** What is no word before the first word and after the last one goes. The points of the set that join
   the point before them, as a grapheme cluster takes them, stay with the last word when they follow it ("joining":
   the combining grapheme joiner, the inherent vowels of Khmer, the free variation selectors of Mongolian, the zero
   width non-joiner and joiner, the variation selectors and the tags): the selector of an emoji and the tags of a flag
   are part of it. The marks and controls of direction at the ends stay where they are, in their order ("direction":
   U+061C, U+200E, U+200F, U+202A to U+202E, U+2066 to U+2069), and only they: these marks set the direction of the
   line. A right-to-left mark, a Hangul filler and a word make the mark and the word; a text of such marks alone has
   no words (rule 3).
5. **Inside.** Between two words everything stays as it is. The row cuts the line to its width as before.

## 2. Drafts and typing

6. A draft with no words is no draft: the line shows the last message, as with an empty draft or a draft of spaces.

Version 4 (task 59, 01.01.2027) takes the mark of our last message off a line that shows no message. It has no
vectors: the tests of each phone's row hold it (section 6).

14. **No mark before a draft or typing.** The mark of our last message (in transit, sent, delivered, seen) stands
    before the words of a message only. A line that shows a draft or typing has none, whatever our last message is:
    nothing of a draft went anywhere, and typing is the other side's. A hint of rule 7 has no message to mark. The
    row keeps what it knows of our last message, and the mark comes back once the line shows the message again. A
    screen reader hears the mark the row shows and no other. The desktop's row has none there already.

## 3. A chat with nothing to show

7. When no message is there to show, the line says "no messages yet" (`air_hint_no_messages`), as a hint: no message
   came yet, the only one was deleted, the history was cleared, or every one is past its end before the sweep took
   them (the sweep is [AUTO-DELETE.md](AUTO-DELETE.md) 7.4). A request still waiting for an answer says "request
   sent", and Saved Messages keeps its own words, as before.

## 4. The last message and its time

8. The line shows the message the chat's conversation shows last, in its order (version 3): a person's text that
   came late stands at the second it says, one that came live where it came
   ([MESSAGE-TIME-AND-EDITS.md](MESSAGE-TIME-AND-EDITS.md) 2.4.3), and a message past its end is not shown. The row
   says the time of that message, as the bubble of that message says it (2.4 there), and no time when the line shows
   no message. The row keeps its place in the list by when its chat last had something, as before: a message that
   came late lifts its chat, whatever its line shows. Every list of chats of a client says it so, the one beside a
   conversation on a wide screen too.

## 5. A picture and its caption

Inbox #256 (29.12.2026, a report from an iOS phone): a photo sent to Saved Messages with a caption read in the list as
the caption alone, as a text would, and so on every client: nothing said that a photo had come. The tester's example
drew a small picture of the photo before the words; this version draws the glyph of its kind (the list reads no
picture, section 7).

9. **The glyph.** The line of a photo, a video, a voice message and an album opens with the kit's glyph of its kind
   (`design/system/icons`): `image` for a photo, `video` for a video, `mic` for a voice message and `images` for an
   album, whatever it holds. It is drawn at the kit's small icon size (`icon-small`), in `ink-2` whatever the colour of
   the words, centred on their letters, a space after it; the row cuts the words at their end and never the glyph
   (rule 5). In a group it stands after the member's name and the dot, before the words. Every other line has none: a
   text, a place, a video message ("Video message, 0:12"), any other file, a draft, typing and the hints of rule 7.
   Android's row drew the first three since the redesign v2 (MSG-26); iOS and the desktop draw them as it does, and
   the three draw the fourth.
10. **A picture with its caption.** When the message the line shows is a photo or a video with its caption, which the
    conversation shows as one message (MSG-20, "shownBy" of `tools/replies`), the line is the glyph of the picture and
    the words of the caption by rules 1 to 4, whichever of the two is the last. The caption is the text right after the
    picture, of its author, 0 to 5 s after it, neither forwarded nor private nor a place; between two people also the
    words of the person that came 0 to 5 s after their picture and that the phone stands before it
    ([MESSAGE-TIME-AND-EDITS.md](MESSAGE-TIME-AND-EDITS.md) 2.4.4). Words of another author, words with another message
    between them and the picture, and words after a voice message, a video message or any other file are no caption.
    A picture whose caption has not come yet says what it is, "Photo" or "Video", and the line changes when it comes,
    as with any new message: in a group the caption comes up to 5 s after the picture.
11. **An album.** The line of an album is the glyph `images` and the words of its caption, else what the album holds:
    "Album: 5 photos", "Album: 3 photos, 2 videos", "Album: 4 videos"
    ([DESIGN-media-albums.md](../DESIGN-media-albums.md) 5.5), whichever of its messages is the last. Its caption is,
    between two people, the text that names the album, whenever it came; in a group, the first text of the album's
    author, neither private nor a place, 0 to 5 s after the row of its item count minus 1, when the album's items say
    that it has a caption, whatever stands between them (2.3 there).
12. **What is spoken.** The glyph says nothing to a screen reader. A picture or an album with its caption is heard as
    its kind, then the words, as a label and what it labels ([SPOKEN.md](SPOKEN.md) section 1: the colon of
    `air_spoken_label_format`, ": " in English): "Photo: The sea this morning", "Album: 5 photos: The sea this
    morning". No string is new. A line without a caption is heard as it reads ("Photo", "Voice message", "Album: 5
    photos"). In a group the member's name comes first, as before. The row's one sentence says it where it said the
    words.
13. **Old clients.** Nothing new travels, and no caption of a single picture is marked on the wire: the line knows a
    caption by the rule of the conversation alone, so the photos and the words of a client from before albums, or of
    an album sent with "Group" off, read as the last photo with its caption (DESIGN-media-albums.md 2.7).

## 6. Clients

- **iOS** (task 54, first): `ChatListContent.lineWords` (rules 1 to 4), the line of a text and of an album
  (`ChatListContent.line`, `MediaAlbumLog.listPreview`), the draft (`draftPreview`), the hint (`Preview.Kind.hint`, in
  the list of chats and in the list of topics) and the time (`AirListDataSource.shownDate`, which the list of chats
  of the iPad, `ChatListTableManager.dateText`, says too).
- **Android** (next): the same set and the same cases, read from the vectors by its tests.
- **The desktop** (after Android): the same.

Version 2 (section 5) goes in the same order. **iOS** first, in each list that draws a chat's row:
`ChatListMedia.of`, the glyph of the kind and the caption the conversation shows with the picture or the album, found
among the rows its log shows around the message, through `ChatListContent.preview` in the list of chats of the phone
(`AirListDataSource`, `AirRowCell`) and of the iPad (`ChatListTableManager`, `ChatListCell`) and in the list of
topics (`ForumTopicListController`); the glyph drawn by `ChatListMedia.drawn`, the kind before the words for a screen
reader (`ChatListMedia.spokenKind`). **Android** by the same vectors: `ChatListMediaLine`, in the row of a person, of
Saved Messages, of a group, of a topic and of General (`AirRepository`, `ChatListUiHelper`, `ForumTopicScreens`), the
kind before the words for a screen reader (`AirRowPreview.spoken`). **The desktop** after the phones, in the row of
a person, of Saved Messages and of a group: `AirChatListMedia::lineOf`, the glyph of the kind and the caption the
conversation shows with the picture or the album, found by the conversation's own rule
(`ChatFileLines::isCaptionOf`, `ChatAlbums`) among the last 100 entries the history keeps in memory
(`AirSource::rowLine`); the glyph drawn by `AirListView::paintGlyphLine`, in a group after the member's name and
its colon, as the row writes them (`AirStrings::groupRowWords`), and the kind before the words for a screen reader
(`Air::Entry::previewSpoken`, `AirStrings::spokenRow`). Its set of glyphs (`img/air`) gains `images`. Each reads
`tools/chatlist-line/caption_vectors.json` in its tests, its logs built as its tests of `tools/replies` build
them; the desktop's keeps a text of a person by when it came, so one case goes as it shows it there
([MESSAGE-TIME-AND-EDITS.md](MESSAGE-TIME-AND-EDITS.md) 2.4.4 is not on the desktop yet).

Version 3 (rule 8) goes on **Android** first: the row of a person and of Saved Messages (`AirRepository.directLast`)
takes, of the newest messages it reads (two by the time they were sent, one by the time it came), the one that stands
last in the conversation's order (`ChatListMediaLine.inLogOrder`), and keeps its place by the later time of those two
newest; the row of a group takes the newest in its conversation's order already (`ChatListUiHelper`, by
`GroupMessageLayoutHelper.effectiveSortTimestampMs`). **iOS** next: while the last message of a chat with a person is
a text of theirs that came late, its row (`ChatListContent.shownLastMessage`) takes the newest of the messages that
stand from that text on in the conversation's order, and its mark is that message's
(`AirListDataSource.directEntry`); the chat keeps the text as its last message (`OCTRealmManager`), by which the
badges and the dot of the iPad tell what is unread, and its place by when it came. Saved Messages and a group keep
the last in their conversation's order already. Its tests read the vectors of `tools/chatlist-line` with the rows of
each case of a person stored as they came, the one that came last the chat's last message (`ChatListCaptionTests`).
A delete in a chat with a person and the cut of a whole text of ours that waited leave the chat the last its adds
left it (`OCTRealmManager`, `OCTSubmanagerChatsImpl`): a file of ours sent right after a long text, whose rows are
written after the file's ([LONG-TEXTS.md](LONG-TEXTS.md) 4.5), stays its last, and the chat keeps its place by the
row written last. **The desktop** keeps a person's text by when it came, in the row and the conversation alike.

Version 4 (rule 14) goes on both phones at once. The mark a row draws and says is its entry's `shownDelivery`: the
delivery of the last message while the line shows a message, and none before a draft, typing or a hint; the entry
keeps the delivery of its last message (`lastDelivery`). **iOS**: `AirEntry.shownDelivery`, drawn and said by
`AirRowCell` in the list of chats and in the list of topics (`ChatBadgesTests`). **Android**:
`AirModel.Entry.shownDelivery`, drawn by `AirAdapter` in the list of chats and in the list of topics and said by
`AirUi.rowDescription` (`ChatListLineMarkTest`). **The desktop** draws the mark before a message only
(`AirListView`); its draft has none (`AirSource`) and says none (`AirStrings::spokenRow`).

## 7. Not in this version

- An unread count kept for up to a minute after the message it counted went past its end (iOS `AirUnreadCounts`) is
  noted for later; it is not part of this version.
- The count of unread messages: a photo or a video with its caption counts as two on every client, and an album with
  its caption as one (DESIGN-media-albums.md 5.5). Version 2 does not change it.
- A file forwarded with its line ([DESIGN-forward-multi.md](DESIGN-forward-multi.md) 5.1): the list shows the line of
  the forward, as before.
- A small picture of the photo before the words, as in the tester's example: the list reads no picture.
- Notifications, the band and the push previews ([PUSH_PREVIEWS.md](PUSH_PREVIEWS.md)) keep their words, and a message
  found by the command line its own, without a glyph.
