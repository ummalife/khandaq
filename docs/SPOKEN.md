# What a screen reader hears between the parts of one text

Version 1, 22.12.2026 (accessibility, B of the audit of 21.12.2026; WCAG 3.1.2, related). Where the app builds what a
screen reader says of one thing out of several parts, as "Amina, 9:41, See you" for an entry of a chat or "Photo, Not
sent" for a cell of an album, and not where a text is shown.

## 1. The separators

A text the app says of one thing is its parts in a row, with one of three separators between two parts:

| Separator | Between | English | Its format |
|---|---|---|---|
| The comma | two parts of one thing: a name, a time, a state, the words | `, ` | `air_spoken_parts_format` |
| The colon | a label and what it labels | `: ` | `air_spoken_label_format` |
| The full stop | two sentences | `. ` | `air_spoken_sentences_format` |

Each is the punctuation of the language of the interface, the very one its own lines show with it
(`air_group_member_status_format`, `chat_list_preview_sender` and `air_signin_window_title`). Arabic, Persian, Urdu,
Punjabi in Shahmukhi, Pashto, Sindhi and Uyghur say `، `; Urdu and Punjabi in Shahmukhi end a sentence with `۔ `;
Japanese and Chinese have full-width marks with no space after them (`、`, `，`, `：`, `。`); Amharic has `፣ `, `፦ ` and
`። `; Bengali ends a sentence with `। `; French puts a no-break space before its colon. A screen reader pauses and
reads by them in that language, as the person hears every other line of the app.

## 2. The rules

1. **The separator only.** The language gives what stands between two parts and nothing else: which parts are said,
   in what order, and what a place does with an empty part or with one that already ends with its own full stop stay
   that place's own. Two places that treat them differently are not made alike by this.
2. **Each format is two places around its separator.** `%1$s`, the separator, `%2$s`, in this order, and nothing
   else. A format that is not so (a translation that dropped a place, added a word or moved the parts) is not used:
   the English separator is said instead.
3. **Where it comes from.** A place that has a Context takes the separators from it, at the moment it says the text,
   so a change of the language is heard at once. A helper with no Context takes them as a parameter, its last one
   unless it takes any number of parts, and its callers give them from the Context they have.
4. **Shown text is not this.** A text on the screen or in a notification glued with a Latin `: ` or ` · ` is a text
   of its own and gets a format of its own (the audit's A-59).
5. **The look does not change.** Nothing on the screen moves or changes; only what a screen reader says.

## 3. The clients

| Client | What it does |
|---|---|
| Android | `SpokenJoin`: `SpokenJoin.of(context)` reads the three formats of the language, `SpokenJoin.between` keeps the English separator for a format that breaks rule 2, `SpokenJoin.ENGLISH` is for the tests of a helper. The comma: every place that says a thing in parts (the rows of the list of chats, of contacts, of calls and of members, the entries of a chat, their quotes, files, albums, circles and reactions, the tray of messages not sent, the gallery of a chat, the search, the forward picker, the dossiers and the mentions). The colon: every label said before what it labels (the cards and lines of an ID or a key, the key check, the name of a profile to import, the connection, the options of a choice). The full stop: every second sentence (the head of a chat after its name, the band of a group, the tray's heading, the hints under the field, a choice and its detail, a photo or a QR code and what a tap on it does, Retry, the pinned message, asking a moderator, the offer of a new version on Settings, the rows of About and of a group's information). Tests: `SpokenJoinTest` (every language's three formats against its own lines, the separators of a language as the interface gives them, the formats that break rule 2, and a guard: no call that sets what a view says glues two parts with a separator written in the code), `SpokenPunctuationTest` (an entry, a message not sent and a row of the list in Arabic, Persian and Urdu; the offer on Settings and the band of a group in Japanese, Chinese, Urdu, Bengali and Amharic). |
| iOS | Not yet: the English comma, colon and full stop in every language (the iOS part of the audit). |
| Desktop | Not checked against this document yet. |
