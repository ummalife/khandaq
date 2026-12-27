# Text formatting and Colored names in groups (X-6)

Version 1, 10.12.2026, written against master `ed6dea667` from what the desktop does: `TextFormatter::applyMarkdown`
and `highlightURI` (`khandaq-desktop/src/chatlog/textformatter.cpp`), called by `ChatMessage::createBody`
(`src/chatlog/chatmessage.cpp`); Settings > Chats "Text formatting" and "Colored names in groups"
(`AirSettingsPage::buildChats`, `airsettingspage.cpp`; `Settings::stylePreference`, `nameColors`). Decision X-6 of the
coordinator (10.12.2026): the phones draw the marks too, from this contract; design/DESIGN.md ("Settings on the phone",
Chats) already puts both settings on every client. Where the desktop is not what a person expects, this contract says
what every client does and section 9 lists how the desktop differs today. The coordinator's decisions of 10.12.2026 on
the first version: a sign of punctuation bounds a span, and so does an emoji after it (3.1), and the desktop's quote
lines are every client's (3.8). Its row of docs/PARITY.md is MSG-32.

Nothing here travels: the marks are characters of the words, sent and stored as typed. A client that draws no
formatting (an older one, a phone before this contract) shows them as typed, and so does every client under Off.

| File | What |
|---|---|
| `docs/TEXT-FORMATTING.md` | this document |
| `tools/text-formatting/build_format_vectors.py` | the reference (Python, standard library, with the reference of `tools/links`) and the cases |
| `tools/text-formatting/format_vectors.json` | the vectors the clients' tests read; `python3 -I tools/text-formatting/build_format_vectors.py --check` checks them |

The words MUST / SHOULD are used as usual. Where this document and the vectors disagree, the vectors win and the
document gets fixed.

## 1. The settings

1. **Where.** Settings > Chats, after Hide emoji of living beings, in this order: **Text formatting**, a segment of
   three choices **Off**, **Keep the marks**, **Hide the marks**; then **Colored names in groups**, a switch. Neither
   has a line under it (as on the desktop). The desktop's words are the words; design/DESIGN.md (Chats) still calls the
   first choice "Plain", which the next change of that file corrects to "Off".
2. **Defaults.** Text formatting: **Keep the marks**. Colored names in groups: **on**, which is how every client draws
   the names of a group today (section 7).
3. **Stored** on this device, never sent:
   - Android: the app's preferences, `text_formatting` (int: 0 Off, 1 Keep the marks, 2 Hide the marks; default 1)
     and `colored_names_in_groups` (boolean, default `true`);
   - iOS: `UserDefaults`, `user-info/text-formatting` (integer, the same values, default 1) and
     `user-info/colored-names-in-groups` (boolean, default `true`);
   - the desktop: `General/stylePreference` as today (the values of `Settings::StyleType`: 0 `NONE`, 1 `WITH_CHARS`,
     2 `WITHOUT_CHARS`; default 1), and a new `GUI/coloredNamesInGroups` (default `true`), both in the settings file of
     the computer, for every profile on it. The old `GUI/nameColors` is not read: nothing drew from it since the
     redesign, and nearly every file holds the `false` that was written by default, which nobody chose.
4. **A new choice** redraws at once every message and every name on the screen; nothing waits for the next message or
   for the chat to be opened again.

## 2. What is formatted, and what is not

1. **Formatted:** the words of a message where its bubble draws them, in every chat (a person, a group, Saved
   Messages, Khandaq Community): a text, and the caption of a photo, a video, a file or an album (docs/PARITY.md
   MSG-20, MSG-27). A preview that is a picture of the bubble (the preview of a long press) draws it as the bubble does.
2. **Never formatted** (drawn as they are, whatever the choice): the author's name, the forward line, the quote of a
   reply inside a bubble, a system line, a call entry, a place, a file's name.
3. **Shown as typed, marks included, whatever the choice:** the row of the chat list, notifications and push previews,
   the quote of a reply and the edit bar over the field, the pinned bar, search results.
4. **Used as typed, marks included:** Copy Text, Edit (the field gets the words with their marks), Forward, the quote
   a reply carries, search. The field shows what is typed, never formatted.
5. **Long words.** What a bubble shows is formatted as it is shown: the start shown before Read more is formatted on its
   own, so a span the cut splits is no span there; after Read more the whole words are. Words longer than
   **16000** UTF-16 code units are shown as under Off.

## 3. The marks

### 3.1 Words used here

- **White space:** a character of Unicode's White_Space property: U+0009 to U+000D, U+0020, U+0085, U+00A0, U+1680,
  U+2000 to U+200A, U+2028, U+2029, U+202F, U+205F, U+3000 (the vectors list them). On Android a Java pattern needs
  `UNICODE_CHARACTER_CLASS` for `\s` to mean this; `Character.isWhitespace` leaves out the no-break spaces.
- **Line break:** U+000A.
- **Bounded before** an opening mark: the mark is the first character of the words, or follows white space, an opening
  bracket or quotation mark (Unicode's categories Ps and Pi: `(`, `[`, `{`, `«`, `“` and the like), or one of the
  keyboard's quotation marks `"` and `'`.
- **Bounded after** a closing mark: the mark is the last character of the words, or what follows it is white space,
  a sign of punctuation (Unicode's categories Pc, Pd, Ps, Pe, Pi, Pf, Po: `.`, `,`, `!`, `?`, `:`, `)`, `»`, `-`,
  `،`, `。` and the like, but the signs of the marks themselves, `*`, `/`, `_`, `~` and `` ` ``), or an emoji: a code
  point of the emoji of docs/NAMES.md's tables (`EMOJI_RANGES` of `tools/names/name_vectors_check.py`:
  Extended_Pictographic and the skin tones of Unicode 15.1, with the letters of flags; the vectors list them), which
  starts every emoji sequence but a keycap, or a keycap (a digit, `#` or `*`, then U+FE0F or not, then U+20E3).
- A mark of a span found before (3.4) is neither white space nor punctuation.
- **Can be a mark:** the character is the sign, stands in the words themselves, and is not part of a link, of a mention
  (3.6), of code (3.5) or of a span found before.

### 3.2 Single marks: `/italic/`, `*bold*`, `_underline_`, `~strike~`, `` `code` ``

A span is an opening mark, what it holds, and a closing mark of the same sign:

1. the opening mark is bounded before, and the character after it is not white space;
2. what it holds is at least one character, and holds no line break and nothing that can be a mark of its sign;
3. so the closing mark is the first character after the opening one that can be a mark of the sign; it follows a
   character that is not white space and is bounded after. If it is not, there is no span at this opening mark.

`a*b*c`, `x*a* y`, `my_long_name`, `2*3*4`, `* a*`, `*a *`, `*a*b*`, `*a\nb*`, `a,*b*`, `*a*_` and `*thanks*` with
an emoji glued before it are no spans (cases n01 to n36); `it is *bold*, right`, `it is *bold*.`, `(*bold*)`,
`"*bold*"`, `«*bold*»!` and `*thanks*` with an emoji, a skin tone, a flag or a keycap glued after it are (p01 to
p15). So `self.__init__()` shows as typed, while `call __init__() now` underlines `init` (n21,
n36), and `/tmp/` is italic alone, between spaces and before a full stop, while `/usr/local/bin` is not (n26, n33 to
n35).

### 3.3 Doubled marks: `**bold**`, `//italic//`, `__underline__`, `~~strike~~`

As 3.2 with two signs for each mark, except that what a span holds may hold its sign alone (`**a*b**` is bold
`a*b`): the closing pair is the nearest one after the opening pair that follows a character that is not white space
and is bounded after. A line break ends the search.

### 3.4 The order, and spans in spans

1. Spans are found one sign after another in this order: ```` ``` ````, `` ` ``, `/`, `*`, `_`, `~`, `**`, `//`, `__`,
   `~~` (the desktop's order, with code moved first: 3.5).
2. For one sign, from the start of the words to the end: the first opening mark that makes a span makes it, and the
   search goes on after its closing mark.
3. A span that would hold one mark of a span found before and not the other (they cross) is not made; the search goes
   on after its closing mark as if it were.
4. What a span holds takes its style on top of the styles it has: `*a /b/ c*` is bold with an italic bold `b`.

So a span inside another needs white space around its own marks: `*/a/*` is bold `/a/` (the inner marks are glued
to the outer ones), `/*a*/` is italic `*a*`, `***a***` is bold `*a*`. Of two crossing spans the one found first wins:
`*a _b* c_` is bold `a _b` and then ` c_` (cases s01 to s09).

### 3.5 Code

1. **A code span** is a single mark `` ` `` as 3.2. **A code block** is ```` ``` ````, what it holds, and
   ```` ``` ````: the opening fence is bounded before and the character after it is not a backtick; what it holds is
   1 to **8000** UTF-16 code units, any characters, line breaks and white space included, and does not end in a
   backtick; the closing fence is the nearest one after it that is bounded after.
2. Code is found before every other sign, and **nothing inside code is a mark**: `` `a *b* c` `` shows `a *b* c` in
   code. A span of another sign may hold code (``*run `make` now*``, ``**run `make` now**``).
3. A link inside code stays a link (3.6).

### 3.6 Links and mentions

1. The web addresses are found first, by docs/LINKS.md section 16, on the words as typed; the mentions as docs/NAMES.md
   section 4 finds them. A character of a link or of a mention is never a mark, so a span never begins or ends inside
   one.
2. A span holds a link or a mention whole and gives it its style, which adds to what a link or a mention looks like:
   `*https://example.com/page*` is a bold link to `https://example.com/page`; `*@Member*` a bold mention.
3. Section 16 decides what is an address, also next to marks: `_https://example.com/page_` is underlined and no link
   (an underscore glues a word to the scheme, rule 1); in `~https://example.com/page~` and `/https://example.com/`
   the last sign is part of the address, so neither is a span (cases l07 to l09).

### 3.7 No escapes, no markup

There is no escape character: `\*a\*` shows as typed, backslashes included. A mark glued to a letter or a sign is a
word, so marks are written as words by gluing them (`a*b`), or shown as typed with Off. The words are never read as
markup: `<b>a</b>` and `&lt;` are shown as typed, in a span or not.

### 3.8 Quote lines

1. A line (the words between two line breaks, or the start or the end of the words) whose first character is `>` or
   the full-width `＞` (U+FF1E) is a **quote line**, the sign included, unless that first character is held by code
   (3.5). A space before the sign, or a sign inside the line, makes no quote line.
2. Quote lines are drawn under **every choice, Off included** (as on the desktop), in the bubble only: everywhere else
   the words are shown as typed (section 2).
3. They are not marks: the marks inside a quote line make their spans as anywhere else, and a code block may start on
   one (q09 to q12). A line inside a code block is code, not a quote line, under Keep and Hide the marks; under Off
   there is no code, so it is a quote line (c08).
4. The desktop draws a quote line of a message whose first line is an action (`/me`) from its second line on; the
   phones send no actions.

## 4. What each choice shows

- **Off:** the words as typed; links, mentions and quote lines as always.
- **Keep the marks** (the default): each span in its style, its marks shown, in the style of their span.
- **Hide the marks:** each span in its style, its marks not drawn. A code block's line break right after its opening
  fence, and the one right before its closing fence, are not drawn either, unless the block holds nothing but line
  breaks: ```` ```\nint a;\n``` ```` shows the one line `int a;` in code.

The vectors give, for every case, the runs each choice draws.

## 5. How the styles look

As design/DESIGN.md has it for the themes ("Formatting"): bold at weight 600 (the bundle has no 700); italic in the
face's italic, or slanted where the app carries none; underline and strike in the colour of the words; code in IBM
Plex Mono on the bubble's plate (`bubble-own-plate`, `bubble-other-plate`) in the bubble's ink, a script Plex Mono
lacks (Arabic) in the face its script takes; a link keeps the link colour and its underline, a mention its weight
600 in the ink. Styles add up: a bold link inside italic words is bold, italic and a link. A quote line is in the
bubble's meta colour, the colour the desktop gives it inside a bubble (`Text::bubbleRules`; DESIGN.md has none of its
own); a link, a mention and code inside it keep their own colours.

## 6. Where it goes in the clients

- Android (since 12.12.2026): `TextFormat`, the formatter, read from the vectors in a JVM test
  (`TextFormatVectorsTest`); `TextFormatOnWords` puts its spans on the words of `EmojiTextViewLinks` before their links
  and takes the hidden marks out after them, for the words its binders ask (`formatNextWords`: the text holders of the
  chat, the group's binding with its mentions, the caption, the long text); `ChatWordsLook` holds the two settings.
- iOS (since 12.12.2026): `TextFormat`, the formatter, read from the vectors in a unit test (`TextFormatTests`);
  `BubbleView.showText(formatted:)` puts its styles on the attributed words, sets the links of the words as typed
  (`ChatMessageLinks.shown`) and takes the hidden marks out after them, for the words that ask (the entries of the
  transcript with their mentions, the caption of a file and of an album); `BubbleView.formattedWords` draws the preview
  of a long press the same way; `ChatWordsLook` holds the two settings. A bubble on iOS shows the whole words (no Read
  more), so section 2.5 is the limit of 16000 alone.
- The desktop (since 12.12.2026): `Air::TextFormat` (`airtextformat.cpp`), the formatter, read from the vectors in a
  QtTest (`test_airtextformat`); `TextFormatter::wordsHtml` draws its runs as the HTML of a bubble, each run whole (the
  quote line outermost, then code, then the link or the mention, then the styles), with the links the bubble draws
  (`Air::bubbleLinks`, the same as Copy Link) and the mentions never marks; `ChatMessage::createBody` asks it for the
  words of a message (the start before Read more on its own), `AirAlbumGrid`'s caption for an album's caption, whose
  links a click opens. Code is `.code` of the bubble's rules (`Text::bubbleRulesOf`: Plex Mono on the plate, in the
  ink; Arabic in it in Plex Sans Arabic). The two settings are `General/stylePreference` and
  `GUI/coloredNamesInGroups`; a new choice draws the shown messages again (`ChatWidget::refreshNamedParts`).

## 7. Colored names in groups

1. **On** (the default): in a group, the author's name over a run is in the tone of the member's key (design/DESIGN.md,
   "The author's name", and "Colour" for the tones), and the name of a quote is in the tone of the quoted member,
   "You" in `tone-5`.
2. **Off:** both are in the bubble's ink, still at 600.
3. **Either way:** "Author not confirmed" and the quote of somebody nobody here knows are in the bubble's meta colour;
   the tiles keep their tones; mentions stay at 600 in the ink; in a chat with a person and in Saved Messages the names
   of quotes keep their tones (the switch is about groups).
4. The vectors' "names" cases give the ink of each.

## 8. The vectors

`format_vectors.json` holds:

- `marks`, `whiteSpace`, what bounds a mark `before` and `after` (3.1, with the emoji ranges and the keycap bases), `quoteSigns` (3.8), `blockMax` (8000) and
  `wordsMax` (16000), as sections 3 and 2 give them;
- `cases.format`: the words (`text`), the mentions (`mentions`, [start, end) in UTF-16 code units), the links section 16
  finds (`links`, [start, end, the address it opens]), and for `off`, `keep` and `hide` the runs drawn, in order: the
  `text` of a piece as shown, its `styles` (of bold, italic, underline, strike, code), the `link` it opens and the
  `mention` (its index) it is, and `quote` when it is a quote line. Runs next to each other never have the same
  styles, link, mention and quote, so a client
  joins its own pieces the same way before it compares. A client's test feeds its formatter the words with these links
  and mentions (or its own finder's, which its own tests hold to section 16) and compares the runs;
- `cases.limits`: words made of `unit` said `times` times (in a block when `fenced`): whether they are `formatted`;
- `cases.names`: the chat, the switch, whose name and where: the `ink` it is drawn in.

`desktop` in a case is what the desktop draws today where it differs (section 9), as compact runs (`text` and `flags`:
b, i, u, s, c for the styles, L a link, M a mention, Q a quote line): not what a client should do.

## 9. The desktop before X-6 reached it

Every point below was fixed on 12.12.2026 (section 6, docs/PARITY.md MSG-32): the desktop formats the words
themselves, never their HTML, by the port of the reference, and passes every case of the vectors. The `desktop`
records of the vectors keep what it drew before, as a history; no client should draw them.

Checked 10.12.2026 by running the desktop's own `TextFormatter` (QtCore 5.15, `textformatter.cpp` as on master) over
every case the way `createBody` calls it: escaped, quote lines, `highlightURI`, `applyMarkdown`, then the mentions.
Of 362 checks (119 cases, three choices each, and 5 limits) 296 agree and 66 differ, each recorded as `desktop` in
its case. Not run: Smileys as pictures beyond the one step that sets an emoji with a skin tone in the emoji font (case
m23, simulated); the screen itself (only the HTML was compared); Windows and Linux, which run the same code. Where the
desktop differs:

1. **A span that holds a link or an emoji set in the emoji font is not made, nor a doubled span or a block that holds
   a code span** (l01 to l05, m23, c04, c09): `applyMarkdown` runs on HTML and `isTagIntersection` counts only tags
   without attributes, so `<a href=...>`, `<font color=...>` and `<span style=...>` count as closed and never opened.
   A single span is found before the code inside it, so ``*run `make` now*`` works (c03). With Smileys as pictures on
   (the default) a thumb or a face with a skin tone breaks a span around it.
2. **Marks inside code are formatted** (c01, c02, c07): the code span is found after the other single marks, and the
   block after everything.
3. **A code block that holds or crosses a line starting with `>` is no block** (c08, q12): the quote line becomes a
   `<span class=quote>` first (point 1). The desktop also adds a space at the end of every quote line (not seen; Copy
   takes the words as typed).
4. **Hide the marks leaves an empty line above and below a block** written on lines of its own (c06, c07).
5. **A mark inside a mention pairs with one outside** (t03).
6. **The limit of 16000** counts the escaped HTML, so words full of `<`, `>`, `&` and `"` lose their formatting sooner
   (x03); the block's 8000 likewise.
7. **The caption of an album is drawn as plain text** (`AlbumParts::Caption`, `setPlainText` in `airalbumgrid.cpp`):
   no formatting, and no links either, while the caption of one photo, which is a text message, has both.
8. **A new choice of Text formatting reaches only the messages drawn after it:** nothing listens to
   `Settings::stylePreferenceChanged`.
9. **Code is drawn in a fixed grey** (`<font color=#595959><code>`, the system's monospace face), grey on grey on the
   dark bubbles; section 5 asks Plex Mono on the bubble's plate in its ink.
10. **Colored names in groups changes nothing:** `ChatWidget::renderItem` ignores it (`std::ignore = colorizeNames_`,
    "every author has a tone of their own in the redesign"), every name is in its tone, and the switch shows the
    `false` it was saved with. docs/PARITY-settings.md (D-019) says "works".
11. **Punctuation and emoji bound no span** (p01 to p15, n34, n36, q09): the desktop bounds a mark only by white space
    and the start or the end of the words, so `*bold*,`, `(*bold*)`, `"*bold*"` and `*thanks*` with an emoji glued
    after it show as typed.

## 10. Left as the rules make them (a person may expect otherwise)

These follow from the rules above, as the coordinator accepted them on 10.12.2026; they are recorded as cases, and
changing one is a change of this contract on every client:

- an emoji right before an opening mark opens no span (an emoji glued before `*thanks*`, n31), nor a sign that opens
  nothing (`a,*b*`, n30): only white space and an opening bracket or quotation mark stand before a span (3.1);
- marks glued to marks: only the outer span (s05 to s07);
- a folder name is italic: `/tmp/`, `open /tmp/ now`, `files in /tmp/.` (n26, n33, n34), while `/usr/bin/`,
  `/usr/local/bin` and `and/or` are not;
- the chat list, the notifications and the quotes show the marks under Hide the marks too (section 2).
