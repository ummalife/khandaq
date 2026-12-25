# The search in a conversation

Version 1, 15.12.2026 (inbox #114, the owner's coordinator's decision of 15.12.2026: the phones as the desktop). A
search in a conversation (with a person, a group, Saved Messages) finds its messages the same way on Android, iOS and
the desktop, and shows them where they stand in the conversation, which it never hides.

| File | What it is |
|---|---|
| `tools/chat-search/build_case_folding.py` | the folding of section 2 from Unicode's CaseFolding.txt |
| `tools/chat-search/case_folding.json` | that folding, the table every client folds by |
| `tools/chat-search/build_chat_search_vectors.py` | the reference of sections 2 to 4 and its cases |
| `tools/chat-search/chat_search_vectors.json` | the vectors every client's tests read; `--check` keeps both as made |

## 1. What it covers

The search a conversation opens from its header, on every client. Not the search of the list of chats, but for the
events of the topics of a group (section 2, rule 2), which both searches find alike.

## 2. What a query finds

1. **The query** is what was typed without the white space at its ends: every code point of Unicode's White_Space
   (`whiteSpace` in the vectors), the no-break space and the ideographic space among them. White space inside stays. A
   query that nothing is left of looks for nothing (section 4).
2. **What is searched.** A text, a caption among them, by the words its bubble shows: a reply without its quote, a
   mention without its markup, formatted words without the marks of their format. A file of any kind, a photo, a video
   and a voice note among them, by its name as its entry shows it. A line of the service (a member joined, a photo
   changed) by nothing: it is never found. So an event of a topic of a group (docs/DESIGN-group-topics.md 12.3) that the
   client takes is never found; one that it does not take is found by the sentence it shows after its markup alone,
   never by its markup. Both hold for the search of the list of chats too (section 1).
3. **Letters in any case.** The words and the query are compared once both are folded by Unicode's simple case folding,
   the mappings of status C and S of CaseFolding.txt of Unicode 15.1.0 (`case_folding.json`), one code point for one,
   whatever the language of the device or the system: Привет is привет, Σ and ς are σ, the Kelvin sign is k, a capital
   sharp s is a sharp s. What simple folding leaves alone stays apart: a capital I with a dot above is not i, a dotless
   ı is not I, a sharp s is not ss. A client folds by this table, not by its system, wherever the two differ.
4. **Nothing else is the same.** Accents and other marks count (café is not cafe, a word with its harakat is not one
   without); no normalization of Unicode is made, so an e and its accent written apart are an e and an accent.
5. **The places** of the query in the words are found from the start, each after the end of the one before, never
   overlapping; each is its start and its length in UTF-16 code units of the words (folding never changes a length
   there, `build_case_folding.py` checks it). A message is found when the query has a place in it.

## 3. The conversation stays whole

Nothing of the conversation is hidden while a search is open. The message the search stands at is brought to the middle
of the conversation, loading its history down to it, and glows as the message a tap on a quote brings up; the places of
the query are highlighted in every message on the screen that it finds.

## 4. The steps and the counter

1. A step goes from one message found to the next: a message with several places of the query is one step, all its
   places highlighted.
2. The first step is the newest message found. Up goes to an older one, down to a newer one; up stands still at the
   oldest, down at the newest.
3. The counter says where the search stands: "%1 of %2" (`counter` in the vectors), %1 counted from the newest message
   found (1 is the newest), %2 every message of the conversation that the query finds, its history the client has not
   loaded yet included.
4. A query that finds no message says Nothing found (`nothing`) in place of the counter, at once; a query that looks for
   nothing says nothing, steps nowhere and highlights nothing.

## 5. The desktop's options

The desktop's own options of a search (match the case, whole words, a regular expression) stay on the desktop only, all
off at the start of a search; with one of them on, the desktop finds by its own rule.

## 6. The vectors

`chat_search_vectors.json`: `words` (the English of section 4), `whiteSpace` (section 2, rule 1), `fold` (two words and
whether they are the same folded), `match` (a query, the words of a message and the places of the query, null for a
query that looks for nothing), `steps` (the messages of a conversation, the newest first, each a text, a file by its
name or a line of the service, and a query: the messages found by their place in that list, the newest first, with the
counter at each; `nothing` when none is found; null for a query that looks for nothing). A client reads all of them in
its tests.

## 7. The clients before this contract

| Client | Before |
|---|---|
| Android | The conversation showed the messages found alone, by SQLite's LIKE: letters in any case only in ASCII (привет did not find Привет); a file's name not searched; no steps and no counter. |
| iOS | The conversation showed the messages found alone, with steps and a counter; letters in any case by the system's folding; a file by its name. |
| Desktop | The conversation whole, a step for each place of the query, no counter, a file's name not searched, "The text could not be found." |
