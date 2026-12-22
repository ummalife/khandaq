# What a screen reader hears: between the parts of one text, and when something changes

Version 1, 22.12.2026 (accessibility, B of the audit of 21.12.2026; WCAG 3.1.2, related). Where the app builds what a
screen reader says of one thing out of several parts, as "Amina, 9:41, See you" for an entry of a chat or "Photo, Not
sent" for a cell of an album, and not where a text is shown.

Version 2, 22.12.2026 (accessibility, A of the same audit; WCAG 4.1.3): sections 4 to 7, what a screen reader is told
when something changes on the screen, as a failure, a band that comes or the next step of a page.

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

## 4. When something changes: the element that shows it says it

Android's accessibility takes what a screen reader is told of a change from the element on the screen that shows it.
`View.announceForAccessibility`, an announcement with no element behind it, is deprecated since API 36, and services
may ignore its events. The app says a change in one of three ways, by what shows it:

1. **A line that shows the words** says them through its own live region, once (`SpokenOnce`). For 2 seconds the line
   is a polite live region described as the words: the first change of it that tells this description goes out, and
   its other changes in that time are held back (a new page of a counter, a key typed); then it is no live region and
   has no description again, and reads as it shows. A screen reader reads a change of a live region a moment after it
   comes, from the element as it is then, so the words are said once the line shows them in its place, not while it
   is still coming into sight. The same words coming again are said again. A band says only what it says now (the
   title of the band of no network, not what follows it): the line is described as those words.
2. **The step of a page** is the title of its pane (`setAccessibilityPaneTitle`): a screen reader says a new title of a
   pane as it says the title of a new screen. A title that stays the same is not said again.
3. **What the person moved** takes the screen reader's focus, and the screen reader says it as it says any element it
   comes to. Only after the person's own action: nothing the other side does moves the focus.

Where no element on the screen shows the words, the announcement stays (section 6). The look does not change: what
the screen shows and when stays as it was; only what is said, and when it is said, as below.

## 5. What is said

| Where | What is said | How (section 4) |
|---|---|---|
| A photo of an album could not be edited | "Couldn't edit photo" | the plate of the counter, which shows it (1) |
| New contact: the offer to a member of a group did not go | the words that stand under Send | the line under Send (1) |
| New contact: the request was not sent | the error | the line over Send (1) |
| The band of no network comes | its title: "No network", "Connecting" or "Back online" | the title of the band, once the band is open (1) |
| The band of a new message, a request or an invitation comes | the sender, then the text, as its own description | the words of the band, once the band came down (1) |
| Each step of the PIN and the recovery key | the title of the step | the pane of the PIN (2) |
| New contact: "Request on its way", then "Request accepted" | the title of the page | the pane of the page (2) |
| The two pictures of a call swapped by a tap | the small picture: its name and what a tap on it does | the focus, on the small picture (3) |

## 6. Where the announcement stays

`SpokenAnnounceTest` holds every call of `announceForAccessibility` in the app's code to this list, by its file and
its method: a new one fails the test, which points here. The helpers that announce (`AirChatPanel.announce`,
`AirChatSpeech`) are not calls of their own.

- **No element shows the words.** A copy, which the app names in its own language (on Android 13 and later the plate
  of the system says only "Text copied", in the language of the system): `AirAppearanceExchange`, `AirErrorDetails`,
  `AirGroupDossierActivity`, `AirIdReadyActivity`, `AirNetworkActivity`, `AirQrFullScreen`, `GroupMemberActions`,
  `GroupPeerInfoActivity`, `ProfileContentFragment` (a copy and "Saved"), `AirChatPanel.announce` (a copy and the tray
  of messages not sent going). The chat's words of `AirChatSpeech` (the audit's A-10 and A-06), the mark of the first
  message not read (`AirUnreadMark`), videos asked for (`TheirVideosAskedFor`), the next voice note (`PlayNextChain`).
- **A live region would say more than the words.** A busy step's button (`AirStepKit.setBusy`: it would add "button,
  disabled"); the card of a link drawn again whole (`LinkCardActivity`); the verdict of New contact, which changes
  with every key and says only a change of its kind, and the offer that waits (`AirNewContactActivity.refreshVerdict`
  and `followVerdict`).
- **A title that does not change.** The end of a wait of the PIN (`PinActivity.endWait`): the step stays.
- **Until a phone shows it.** The line of `AirUi.sayOnLine` (52 places, which come in with a fade from nothing),
  "Call ended" on the call screen (`CallingActivity.show_call_ended`), and the speed of a voice note (`VoicePlayerView`
  and `vVoicePlayerView`): their way of section 4 waits for a window on a phone that shows a screen reader gets it.

## 7. The clients

| Client | What it does |
|---|---|
| Android | Section 5, since 22.12.2026. `SpokenOnce` (a line said once; the state line of a call, `CallStateSpeech`, docs/CALL-SPEECH.md, says "Connected" through it), the pane titles of `PinActivity.moveTo` and `showKey` and of `AirNewContactActivity.showSent` and `watchFriend`, the focus of `AirCallStageController.swap`. Tests: `SpokenOnceTest` (a line in a window, on Android 11 to 14: what goes out and when, with the words and with a live region; the same words again; the other changes held back; nothing out of a line not in sight), `SpokenChangesTest` (the pane title and the focus as they go out), `SpokenWiringTest` (each place of section 5 by its source), `SpokenAnnounceTest` (section 6). Not on a phone with TalkBack: the JVM only. |
| iOS | Not checked against this document yet: VoiceOver's announcement is no deprecated way there. |
| Desktop | Not checked against this document yet. |
