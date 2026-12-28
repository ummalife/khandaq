# The line under a chat's name (v1)

Task 54 (the owner, 28.12.2026): a row of the list of chats showed an empty line under the name, beside its time and
an unread count of 1. The line under the name shows the last message, short and on one line, as each new message
comes; a long text is cut to the width of the row, and the time and the count stay in view.

**Status:** contract, version 1 (28.12.2026); its decisions approved by the coordinator the same day. iOS follows it
first, then Android, then the desktop (section 5). **PARITY:** MSG-48, beside MSG-12 (drafts) and MSG-26 (a file in
the list of chats). Nothing new travels: the line is read from what each client keeps.

| File | What it is |
|---|---|
| `tools/chatlist-line/build_line_vectors.py` | the reference (Python, standard library, with the tables of `tools/names` and the blank of `tools/emoji`) and the cases |
| `tools/chatlist-line/line_vectors.json` | the vectors the clients' tests read; `python3 -I tools/chatlist-line/build_line_vectors.py --check` checks them (run by `design/check.sh`) |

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
3. **A text with no words** says "Message" (`chat_list_preview_empty`), unless it is the caption of an album: an album
   whose caption has no words says what it holds, as an album without a caption does ("Album: 5 photos"), whichever of
   its messages is the last. In a group the caption carries no mark of its album, so there it says "Message" when it
   is the last.
4. **The ends.** What is no word before the first word and after the last one goes. The points of the set that join
   the point before them, as a grapheme cluster takes them, stay with the last word when they follow it ("joining":
   the combining grapheme joiner, the inherent vowels of Khmer, the free variation selectors of Mongolian, the zero
   width non-joiner and joiner, the variation selectors and the tags): the selector of an emoji and the tags of a flag
   are part of it. The marks and controls of direction at the ends stay where they are, in their order ("direction":
   U+061C, U+200E, U+200F, U+202A to U+202E, U+2066 to U+2069), and only they: these marks set the direction of the
   line. A right-to-left mark, a Hangul filler and a word make the mark and the word; a text of such marks alone has
   no words (rule 3).
5. **Inside.** Between two words everything stays as it is. The row cuts the line to its width as before.

## 2. Drafts

6. A draft with no words is no draft: the line shows the last message, as with an empty draft or a draft of spaces.

## 3. A chat with nothing to show

7. When no message is there to show, the line says "no messages yet" (`air_hint_no_messages`), as a hint: no message
   came yet, the only one was deleted, the history was cleared, or every one is past its end before the sweep took
   them (the sweep is [AUTO-DELETE.md](AUTO-DELETE.md) 7.4). A request still waiting for an answer says "request
   sent", and Saved Messages keeps its own words, as before.

## 4. The time

8. The row says the time of the message its line shows, as the bubble of that message says it
   ([MESSAGE-TIME-AND-EDITS.md](MESSAGE-TIME-AND-EDITS.md) 2.4), and no time when the line shows no message. The row
   keeps its place in the list by when its chat last had something, as before. Every list of chats of a client says
   it so, the one beside a conversation on a wide screen too.

## 5. Clients

- **iOS** (task 54, first): `ChatListContent.lineWords` (rules 1 to 4), the line of a text and of an album
  (`ChatListContent.line`, `MediaAlbumLog.listPreview`), the draft (`draftPreview`), the hint (`Preview.Kind.hint`, in
  the list of chats and in the list of topics) and the time (`AirListDataSource.shownDate`, which the list of chats
  of the iPad, `ChatListTableManager.dateText`, says too).
- **Android** (next): the same set and the same cases, read from the vectors by its tests.
- **The desktop** (after Android): the same.

## 6. Not in this version

- An unread count kept for up to a minute after the message it counted went past its end (iOS `AirUnreadCounts`) is
  noted for later; it is not part of this version.
