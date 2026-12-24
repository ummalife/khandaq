# What a screen reader hears: between the parts of one text, and when something changes

Version 1, 22.12.2026 (accessibility, B of the audit of 21.12.2026; WCAG 3.1.2, related). Where the app builds what a
screen reader says of one thing out of several parts, as "Amina, 9:41, See you" for an entry of a chat or "Photo, Not
sent" for a cell of an album, and not where a text is shown.

Version 2, 22.12.2026 (accessibility, A of the same audit; WCAG 4.1.3): sections 4 to 7, what a screen reader is told
when something changes on the screen, as a failure, a band that comes or the next step of a page.

Version 3, 23.12.2026 (A, part 2): the line of a refusal or a failure (`AirUi.sayOnLine`) and the note under a field
say their words themselves, once each time they come; why the speed of a voice note and "Call ended" stay
announcements.

Version 4, 23.12.2026 (A-11, A-37): a control that goes from under the focus gives it to the one in its place, as
Listen and Pause of a voice note do; the wave of a voice note says its name and its place in words, and its name
alone while the note has no length yet: no range and no place, not "0%".

Version 5, 23.12.2026 (A-07, A-34): the bar of a voice note that records is a pane with its words; the row it covers
leaves what a screen reader reads while it covers it; the focus of the microphone goes to the bar and comes back.

Version 6, 23.12.2026 (SEC-01): under a lock a line said once tells nothing and says its words once after it, if still
to the point; every other live region of the app keeps as quiet (section 6).

Version 7, 23.12.2026 (A-19): a card of a list that its own button answers, as a request's card at Accept, gives the
focus that stood in it to the row in its place; Accept says "Request accepted" as Decline says "Request declined".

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
   of its own and gets a format of its own (the audit's A-59). On iOS the title and the message of a failure show
   as one line of two sentences since 24.12.2026, with the full stop of `air_failure_line_format`, as Android shows
   a failure in one text of two sentences (`ErrorAlert.line`).
5. **The look does not change.** Nothing on the screen moves or changes; only what a screen reader says.

## 3. The clients

| Client | What it does |
|---|---|
| Android | `SpokenJoin`: `SpokenJoin.of(context)` reads the three formats of the language, `SpokenJoin.between` keeps the English separator for a format that breaks rule 2, `SpokenJoin.ENGLISH` is for the tests of a helper. The comma: every place that says a thing in parts (the rows of the list of chats, of contacts, of calls and of members, the entries of a chat, their quotes, files, albums, circles and reactions, the tray of messages not sent, the gallery of a chat, the search, the forward picker, the dossiers and the mentions). The colon: every label said before what it labels (the cards and lines of an ID or a key, the key check, the name of a profile to import, the connection, the options of a choice). The full stop: every second sentence (the head of a chat after its name, the band of a group, the tray's heading, the hints under the field, a choice and its detail, a photo or a QR code and what a tap on it does, Retry, the pinned message, asking a moderator, the offer of a new version on Settings, the rows of About and of a group's information). Tests: `SpokenJoinTest` (every language's three formats against its own lines, the separators of a language as the interface gives them, the formats that break rule 2, and a guard: no call that sets what a view says glues two parts with a separator written in the code), `SpokenPunctuationTest` (an entry, a message not sent and a row of the list in Arabic, Persian and Urdu; the offer on Settings and the band of a group in Japanese, Chinese, Urdu, Bengali and Amharic). |
| iOS | `SpokenJoin`, as Android's: `SpokenJoin.current` reads the three formats of the app's language (one for the whole app at a time, `AppLanguage`) each time a text is said, `SpokenJoin.between` keeps the English separator for a format that breaks rule 2, `SpokenJoin.english` is for the tests; a static helper takes them as its last parameter, `SpokenJoin.current` by default. The comma: every place that says a thing in parts (the rows of the list of chats, of contacts, of calls, of a search and of the people who reacted, the heads of the sections of the list, the entries of a chat, their quotes, files, albums, circles, calls and reactions, the marks over an entry, the tray of messages in transit and the messages not sent, the gallery of a chat and its title, the footer of the menu of a message, your own card on the list and on Settings, the head of a chat, a row of the settings, the mentions, the contacts to invite, a request of a contact, the band of a notification, the recovery key group by group). The colon: the pinned message after its title, the message and the key of a request of a contact. The full stop: the band of no network, the hints under the field, the card of the encryption of a chat, a toast and its action (`AirToast.show`, since 23.12.2026; it said the English full stop); the title and the message of a failure of a group's settings, under its section and under a field, and of a profile that did not open, on the sign-in and on the page of a password of a profile made or moved, which the screen shows as two sentences too, with the full stop of a format of its own (rule 4; since 24.12.2026, APP-13 i10 and i11: VoiceOver heard them glued, with no stop between them, and the screen showed them glued by a space). After a part that ends with a stop of its own comes a space, and nothing after a full-width one (Japanese, Chinese). Known difference: the pinned message keeps the colon iOS said there, where Android says a full stop (rule 1 changes the mark, not the kind of separator). Tests: `SpokenJoinTests` (every language's three formats against its own lines, the separators of eleven languages written out, a change of the language heard at once, the formats that break rule 2, the helpers given separators), `SpokenPunctuationTests` (an entry, a message not sent and a row of the list in Arabic, Persian and Urdu; the band of no network, the hints under the field and a toast with its action in Japanese, Chinese, Urdu, Bengali and Amharic; the pinned message in French, Japanese, Chinese and Amharic; a failure of a group's settings and of a profile that did not open in Japanese, Chinese, Urdu, Bengali and Amharic, shown and said; the line of a failure in every language against its own line of two sentences), `FriendListDataSourceTest` (a request of a contact on the list of contacts of the iPad, in English and in Japanese), `AirNamesIsolatedTests`, `AppDigitsTests` and `AutoDeleteScreensSnapshotTest` (the Arabic comma where they speak Arabic). A gate in design/check.sh, `scripts/check-ios-spoken-joins.py`: no Swift code of the app joins parts with a comma, a colon or a full stop written in it, nor the parts of an array written in it with a space (since 24.12.2026), but on the lines it lists with their reasons (a text shown, the wire, a log, code nothing runs); and its own cases. |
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
   title of the band of no network, not what follows it): the line is described as those words. A line that is a
   polite live region of its own, as the note under a field, stays one as it is, whoever changes it meanwhile (a wait
   of the PIN takes it off): only its description tells the words. A line that comes into sight with its words (a
   fade from nothing with a 4 dp rise) tells nothing on its way, its text set again the same neither: it says them
   as the fade ends, at once with reduced motion; a fade cut short by other words or by the line's end says nothing.
2. **The step of a page** is the title of its pane (`setAccessibilityPaneTitle`): a screen reader says a new title of a
   pane as it says the title of a new screen. A title that stays the same is not said again. A bar that comes over a
   part of the screen for a task of its own is a pane too, with ViewCompat on every Android the app runs on: the bar
   of a voice note that records. Its title goes as it goes, so it is said each time it comes.
3. **What the person moved** takes the screen reader's focus, and the screen reader says it as it says any element it
   comes to. Only after the person's own action: nothing the other side does moves the focus. A control that goes
   from under the focus, TalkBack's or a keyboard's, gives it to the control that takes its place before it goes
   (`AirFocusKeep.handOver`), as Pause takes Listen's place at a tap on a voice note and Listen takes Pause's at the
   note's end: the person stays where they stood. A focus that stood elsewhere stays there. A card of a list that
   its own button answers, as a request's card at Accept or Decline, gives the focus that stood in it to the row that
   takes its place in the list: a keyboard's as RecyclerView gives it, TalkBack's once the list is laid out without
   the card (`AirFocusKeep.giveRow`), on what TalkBack comes to first in that row, the row itself when it reads as
   one; a row that reads nothing passes it to the next, and with none after it the row before takes it. A card that
   Undo brings back takes TalkBack's focus, which went with Undo, once its fade in is done
   (`AirFocusKeep.giveRowShown`). A bar that comes over the control with the focus takes it on its own control in
   that place, and gives it back as it goes (`AirFocusKeep.pass`): the bar of a voice note that records, over the
   microphone, and its Send. What the bar covers leaves what a screen reader reads while it covers it, as it leaves
   the eye, and comes back with the value it had (`importantForAccessibility`, `noHideDescendants` while covered); a
   finger that holds a control there keeps its touch.

Every move of a focus in the app's code, TalkBack's or a keyboard's, every title of a pane and every event the app
sends a screen reader of its own says a row of section 5, or stands on one of the reasons below (APP-13 a5:
`SpokenFocusSitesTest` holds each by its file and method, and a new one fails it, which points here). A pane that is
**the step of a page** says its title as the page comes in: the pages of the first start, the steps of checking the
password.

- **A panel the person opened** says its title as its pane's as it comes, the actions over a message and the plate
  of the reactions, or gives TalkBack's focus to its heading, the dossier of a contact.
- **Back where the person was**: the page of a group's value that closes gives TalkBack's focus back to the row it was
  opened from; a key of the PIN that went off for a wait takes back a keyboard's focus that fell from it.
- **A screen drawn anew** at a choice, or made again, keeps the focus on the control in its place, and a picker
  cancelled gives it back to the control that opened it (accessibility A-20 to A-22, docs/PARITY-settings.md, "Where
  the focus stays").
- **The field a page opens on** takes a keyboard's focus, to type in at once: New contact and joining a group with
  nothing handed over, a new group, a group's new name, the search of all chats and the field of the chats' list, the
  label of a photo's markup, a value of the settings, a sheet of the chat that asks for words, the password of the
  first start once it is chosen (`AirStepKit.showKeyboard`); before a verb that cannot be taken back, Cancel (decision
  X-8 of design/DESIGN.md).
- **The field the person asked for** takes it: a search opened, a reply or an edit chosen, the emoji of a caption, a
  field of the profile to edit; Clear, which goes as its field empties, gives it to the field.
- **A field refused** takes it: the first one refused of own nodes and of a new password; a wrong password, whose next
  try is typed in the same field.
- **Next and Done of the keyboard**: Next gives the focus to the next field; Done, or a step that goes on, gives it to
  the page, so that no field takes it and raises the keyboard again.
- **Not yet as this section says**, found in APP-13 a5 and left as they are until they are checked on a phone: with
  TalkBack on, the overlay of a video message sends an event of a focus from Stop as the circle locks and from Send as
  its preview comes, wherever the focus stood and with no view taking it; Brightness of My QR code sends an event of a
  click of its own besides the system's.

Where no element on the screen shows the words, the announcement stays (section 6). The look does not change: what
the screen shows and when stays as it was; only what is said, and when it is said, as below.

## 5. What is said

| Where | What is said | How (section 4) |
|---|---|---|
| A photo of an album could not be edited | "Couldn't edit photo" | the plate of the counter, which shows it (1) |
| A page of the viewer of an album or of a chat's gallery turned by Previous or Next, or by a throw, with TalkBack on (accessibility A-12) | its new place: "3 of 5", once | the line of the page, which shows it, as its window has the focus (1); the focus that stood on Previous or Next, TalkBack's or a keyboard's, stands on it on the page that comes (3); none moves when it stood elsewhere; on iOS, where VoiceOver turns the pages with three fingers, the status of its scroll says the place the counter of an album shows, "2 of 5", the page's sender, date and counter following the page first; out of an album VoiceOver's own "Page 3 of 5" |
| A thumbnail of the preview's strip moved by its action, Move earlier or Move later (accessibility A-14) | its words at its new place: "Photo, 3 of 5" | the focus, which the thumbnail moved takes again where TalkBack's focus stood on it (3); none moves when it stood elsewhere; on iOS VoiceOver's focus goes with the thumbnail by a layout change that names it at its new place |
| The item on screen of the preview moved by Move earlier or Move later at the sides of the strip, with TalkBack on (accessibility A-14, WCAG 2.5.7) | its new place: "3 of 5", once, in the words a thumbnail says its place with; the counter shows "3 / 5" | the counter, which shows it (1); the focus, TalkBack's or a keyboard's, stays on the button: at an end TalkBack's stays on it, now off, and a keyboard's goes to the other one; on iOS, where the counter of an album shows how many are chosen and the ring of the strip the place, an announcement of the place after what VoiceOver says, with VoiceOver on, VoiceOver's focus left on the button, at an end too |
| A caption too long for an album, on the preview of what goes (accessibility A-13) | "The caption is too long: shorten it", once as it comes, not again at a key while it stays | the line under the field, which shows it (1); the field reads it as its error while it stays; on iOS the line over Send, which shows it, after what VoiceOver says (the key typed), and the field reads it as its hint while it stays |
| The card of a link: Add to contacts sends the request (APP-13 a2) | the control in its place, "Open chat", then "Request sent, waiting for a reply." | the line of the relation under the ID, which shows it (1), after the focus that stood on Add to contacts, TalkBack's or a keyboard's, on Open chat in its place (3); the card is drawn anew whole at each change, and a focus that stood on one of its two controls stands on the control in that place, as Hide the ID in the place of Show the whole ID; none moves when it stood elsewhere |
| New contact: the ID typed or pasted turns the verdict into another kind (APP-13 a3) | the verdict, once as it comes: "The ID is fine. The request goes as soon as they are online.", "The check does not match: the ID has a typo or was not copied whole. Copy it again."; not the count of what is left as each key goes, nor a verdict of the same kind | the line of the verdict under the field, which shows it (1); its other changes in the 2 seconds of its words are held back |
| New contact: the offer to a member of a group waits for them (APP-13 a3) | "The request goes when «name» is back in «group».", the words the line of the verdict now shows | the line of the verdict, which shows them (1) |
| New contact: the offer to a member of a group did not go | the words that stand under Send | the line under Send (1) |
| New contact: the request was not sent | the error | the line over Send (1) |
| A refusal or a failure on the line under a field or a button (`AirUi.sayOnLine` and `sayUnder`) | the words | the line, as its fade ends (1) |
| A refusal or a failure in the note under a field (`AirStepKit.fieldNote`: the PIN, the passwords, the key of a group, the fields of a group's settings; on iOS `AirFieldNote`, every note under a field) | the words, and Details after them when they have a code for support; the same words again each time they come; on iOS a refusal that follows the keys once as it comes, not again at a key while it stays | the note, as its fade ends (1); on iOS an announcement of its words that waits for what VoiceOver says; the notes of own nodes on iOS say nothing, their fields read the words as their hint and VoiceOver's focus goes to the first (rule 53) |
| The band of no network comes | its title: "No network", "Connecting" or "Back online" | the title of the band, once the band is open (1); on iOS an announcement of the title once the band is open, after what VoiceOver says |
| The band of a new message, a request or an invitation comes | the sender, then the text, as its own description | the words of the band, once the band came down (1) |
| Each step of the PIN and the recovery key | the title of the step | the pane of the PIN (2) |
| New contact: "Request on its way", then "Request accepted" | the title of the page | the pane of the page (2); on iOS "Request on its way" after Send takes VoiceOver's focus to the title (3), "Request accepted" is an announcement after what VoiceOver says, the focus left where it was |
| Accept on a request's card in the list of chats (accessibility A-19; on iOS I-56) | what the row in the card's place says, then "Request accepted", as Decline says "Request declined"; on Android the row alone when the card said why as it went (a member of a group already a contact) | the focus that stood in the card, TalkBack's or a keyboard's, on iOS VoiceOver's, on the row that takes its place (3); the toast, which shows the words (1), on iOS an announcement that waits for what VoiceOver says of the row; none moves when it stood elsewhere |
| Decline on a request's or an invitation's card in the list of chats, and its Undo (accessibility A-61; on iOS I-64) | what the row in the card's place says, then "Request declined" or "Invitation declined" and "Undo"; after Undo, what the card that came back says, as one | the focus that stood in the card, TalkBack's or a keyboard's, on iOS VoiceOver's, on the row that takes its place (3); the toast, which shows the words and Undo (1), after that row, on iOS an announcement that waits for what VoiceOver says of the row; the screen reader's focus that stood on Undo, on the card back once it is shown (3); none moves when it stood elsewhere |
| The two pictures of a call swapped by a tap | the small picture: its name and what a tap on it does | the focus, on the small picture (3); on iOS VoiceOver's, after its double tap on the small picture, a button that says "Swap the pictures" while the other one shows; their video coming or going moves none |
| Listen and Pause of a voice note take each other's place, at a tap, Enter or the note's end; its speed goes at the end | the control in its place: "Pause", "Listen" | the focus, TalkBack's or a keyboard's, from the control that held it to the one in its place (3); none moves when it stood elsewhere; on iOS one button takes the other name, said again where VoiceOver's focus stands on it, by a layout change that names it, and the speed that goes gives VoiceOver's focus on it to that button |
| A voice note records: its bar comes over the row of the field | "Recording a voice message"; "Recording locked: tap the button to send" when a tap of TalkBack or Enter started it | the pane of the bar (2); the focus of the microphone, TalkBack's or a keyboard's, goes to the bar's Send, and a focus in the bar or in the row of Cancel and Lock comes back to the microphone as the bar goes (3); none moves when it stood elsewhere; the row under the bar is not read |
| The recording locks: the slide up, Lock | "Recording locked: tap the button to send" | the new title of the pane (2); the focus Lock held goes to Pause, which takes its place (3) |

## 6. Where the announcement stays

`SpokenAnnounceTest` holds every call of `announceForAccessibility` in the app's code to this list, by its file and
its method: a new one fails the test, which points here. The helpers that announce (`AirChatPanel.announce`,
`AirChatSpeech`, `ToastGate.say`) are not calls of their own.

- **No element shows the words.** A copy, which the app names in its own language (on Android 13 and later the plate
  of the system says only "Text copied", in the language of the system): `AirAppearanceExchange`, `AirErrorDetails`,
  `AirGroupDossierActivity`, `AirIdReadyActivity`, `AirNetworkActivity`, `AirQrFullScreen`, `GroupMemberActions`,
  `GroupPeerInfoActivity`, `ProfileContentFragment` (a copy and "Saved"), `AirChatPanel.announce` (a copy and the tray
  of messages not sent going). The chat's words of `AirChatSpeech` (the audit's A-10 and A-06), the mark of the first
  message not read (`AirUnreadMark`), videos asked for (`TheirVideosAskedFor`), the next voice note (`PlayNextChain`).
- **A live region would say more than the words.** A busy step's button (`AirStepKit.setBusy`: it would add "button,
  disabled"); a line of `AirUi.sayOnLine` that is no note under a field and opens a code for support: it is a button
  (Details), and a live region is read with its role.
- **A screen reader does not reach the line.** The line of the composer (`AirComposerNotice`, through
  `AirUi.sayOnLine`): the row under the field reads it.
- **The change goes out from another element.** The speed of a voice note (`VoicePlayerView` and `vVoicePlayerView`):
  a tap on its pill shows the next speed, a label of another width at three steps of the four (1x, 1.25x, 1.5x, 2x),
  and its new width moves the bar and the time beside it. The framework sends one change of a window's content in
  100 ms at most, from an element around all that changed in that time: the change of the pill's description goes out
  from around it, while the note waits and while it plays (`SpokenSpeedTest`, Android 11 to 14). A screen reader on
  the pill speaks a change only of what it stands on.
- **A title that does not change.** The end of a wait of the PIN (`PinActivity.endWait`): the step stays.
- **The element goes before it is read.** "Call ended" on the call screen (`CallingActivity.show_call_ended`): the
  screen closes 0.54 to 0.61 s after the change of the line (0.12 to 0.24 s with animations off; an emulator with
  Android 11, 23.12.2026), and a screen reader reads a change of a live region from the element a moment after it
  comes (`SpokenOnce` keeps the words 2 s for it). The announcement carries its words with it.

**Under a lock** (docs/DESIGN-spaces.md 7.1, since 23.12.2026). What a screen says by itself goes through the lock's
gate: `ToastGate.say`, an element's announcement (`AirChatPanel.announce`, the mark of `AirUnreadMark`, "Saved" of
`ProfileContentFragment`), and `ToastGate.later`, what a screen shows and says (a snackbar of `AirToast.show`, the words
of `AirComposerNotice` and of `AirSheet.sayUnderOrTell`). While a lock is up or due, a page of a lock is started or the
phone is locked, they wait, in memory only, ten minutes at most, and come once after it, right after a screen of the app
shows with no lock up; an announcement or a snackbar only if its element is on the screen then, a snackbar with an
action only within its own time; the same words once, three at most. `LockHoldsWordsSitesTest` holds each call of this
list, each line said once (`SpokenOnce`) and each snackbar made past `AirToast.show` to what it does under a lock: the
answer to a touch, which no lock comes between; the lock's own words; the call screen, which comes over the lock; a gate
of its own (`AirChatSpeech` asks the gate, `TheirVideosAskedFor` the focus of its window); or not yet, the next step:
the next voice note (`PlayNextChain`). A line said once (`SpokenOnce`) has the gate in it (SEC-01, since 23.12.2026):
under a lock it tells nothing, its own live region either, and its words wait as above, said once after the lock only
if nothing was said, held or ended on the line since, it is on the screen and it shows what it showed; a line of a
lock's own page and the call's line speak over the lock. Every other live region of the app is as quiet
(`SpokenOnce.quietUnderLock`; `LockHoldsWordsSitesTest` lists each with what it tells), and a line of
`AirUi.sayOnLine` that announces goes through `ToastGate.say`. Words told an instant before a lock, whose change goes
out once it is up, are lost (`SpokenOnceLockTest`).

**On iOS** (APP-13 i3, since 24.12.2026). iOS has no live region: an element says its words there by an announcement
once it shows them (section 7), so what an announcement decides is when its words come and what they do under a lock
(docs/DESIGN-spaces.md 7.1). `scripts/check-ios-announcements.py`, in design/check.sh, holds every announcement of the
app's code to this list, by its file, its type and its function, with what it does under a lock: a new one fails the
check, which points here, and one taken away is taken off the list.

- **The lock's gate** (`SpokenGate.say` and `later`, as Android's `ToastGate.say` and `later`), for what a screen says
  by itself: the messages in transit gone and a send that failed again (`ChatPrivateController`), "Saved" of the
  profile's name and status (`ProfileMainController`), the failure line of a group's settings (`GroupInfoController`),
  of a private message in a group (`GroupPeerPrivateController`) and of a group's photo (`AirGroupDossier`), the next
  voice or video message (`PlayNextChain`) and a video downloaded (`TheirVideosAskedFor`), these two only from what
  `SpokenGate.later` says, where the check holds their callers. Under a lock the words wait, in memory only, and come
  once after the last lock goes, after what VoiceOver says there: within ten minutes, only if what says them still shows
  and they are still to the point (the line still shows them, the next one still plays); the same words once, three at
  most. A lock's own window speaks with the lock up.
- **A gate of its own**, the same under a lock: a toast (`AirToast`), the in-app band (`NotificationWindow`), the band
  of no network (`AirNetworkBandView`), a note under a field (`AirFieldNote`), "Request accepted"
  (`AirNewContactController`).
- **The answer to a touch of the person's**, which no lock comes between: a copy (`ChatPrivateController`, `CopyLabel`);
  the verdict of New contact as keys change it, and its refusal at Send (`AirNewContactController`); the refusals of own
  nodes at Save (`AirOwnNodeController`); "Opening the profile" at a sign-in (`AirSignInController`); the choice of a
  password at the first start (`AirPasswordChoiceController`); a time to mute not later than now
  (`ChatMuteUntilController`); a message in transit that cannot be edited (`ChatPrivateController`); a file that opens
  (`QuickLookPreviewController`); the new place of the item on screen of the preview moved by Move earlier or Move
  later, with VoiceOver on, and "Couldn't edit photo" on the plate of its counter (`MediaSendPreviewController`).
- **A lock's own words**, said with the lock up: the PIN's (`EnterPinController`), an erase after ten wrong tries that
  did not start (`PinAuthorizationCoordinator`), the hold of Erase everything (`AirEraseController`).
- **The call screen**, which comes over the lock (docs/DESIGN-spaces.md 9.4): "Call ended" (`CallBaseController`).

## 7. The clients

| Client | What it does |
|---|---|
| Android | Section 5, since 22.12.2026; the lines of `AirUi.sayOnLine` and the notes under a field and the hand-over of a voice note's Listen and Pause since 23.12.2026. `SpokenOnce` (a line said once; the state line of a call, `CallStateSpeech`, docs/CALL-SPEECH.md, says "Connected" through it), the pane titles of `PinActivity.moveTo` and `showKey` and of `AirNewContactActivity.showSent` and `watchFriend`, the focus of `AirCallStageController.swap` and of `AirFocusKeep.handOver`; the pane and the focus of the bar of a voice note that records since 23.12.2026 (`ChatVoiceRecordingUiHelper`, `AirFocusKeep.pass`); Accept on a request's card since 23.12.2026 (`AirFragment.sayAccepted`, `AirFocusKeep.spokenRow` and `giveRow`); Decline on a request's or an invitation's card and its Undo since 23.12.2026 (`AirFragment.sayDeclined` and `sayUndone`, `AirFocusKeep.giveRowShown`). Tests: `SpokenOnceTest` (a line in a window, on Android 11 to 14: what goes out and when, with the words and with a live region; the same words again; the other changes held back; nothing out of a line not in sight; nothing of a line's way into sight; a live region of its own kept as it is, the same words on it said again each time, also from Android 13, where its text set again the same is no change; under Details, and its Details going and coming held back too), `SpokenSpeedTest` (the change of the pill of a voice note goes out from around it), `SpokenChangesTest` (the pane title and the focus as they go out), `VoiceFocusTest` (the hand-over on Android 11 to 14: TalkBack's focus and a keyboard's go straight to the control in the place of the one that held them, and none moves when it stood elsewhere; both players by their sources), `VoiceRecordingBarSpeechTest` (the bar of a voice note that records, on Android 8.1 and 11 to 14: the row out of the reading and back with its own value; the pane's words, at the lock and again at the next show; the microphone's focus to Send and back, a focus elsewhere left; Lock's to Pause; Cancel and Lock as buttons; the microphone held keeps its touch), `VoiceRecordingBarWiringTest` (each end of a recording through the bar's end, in both chats; its words in the 37 languages), `AcceptedCardFocusTest` (Accept on a request's card, on Android 11 to 14: TalkBack's focus from the card to the row in its place once the list is laid out without it, then the answer; the row read as one, else its first words or its first button; past a row that reads nothing, and to the row before with none after; once, a later drawing pulling nobody back; none moved when it stood elsewhere or with no screen reader; a keyboard's to Accept of the next card as RecyclerView gives it; the fragment by its source), `DeclinedCardFocusTest` (Decline on a request's card, on Android 11 to 14: a card that Undo brings back takes TalkBack's focus once it is shown, not while it fades in, and as it is laid out in a list with no animations; past a row that reads nothing; Undo knows TalkBack's focus on itself alone; the fragment by its source: the toast after the row in the card's place took the focus, and a decline whose toast has not come ends as declined when another comes or the screen goes), `SpokenWiringTest` (each place of section 5 by its source), `SpokenAnnounceTest` (section 6), `SpokenFocusSitesTest` (each move of a focus and each pane of the app's code, with its row of section 5 or its reason of section 4, since 24.12.2026). On an emulator with Android 11, the test's own UiAutomation as the screen reader: `SpokenLineDeviceTest` (each kind of line of `AirUi.sayOnLine` shows the same words twice, with animations on and off: what reaches the service and the line's node then), `PinKeyboardDeviceTest` (a wrong PIN twice said once each time by its note, the same words; a wait of the PIN said by its note), `VoiceFocusDeviceTest` (the players of a sent and a received voice note as a chat's row has them: a tap, Enter and the note's end on Listen, Pause and the speed, with the focus there or elsewhere; the wave's name and place before and after a step), `VoiceRecordingDeviceTest` (the bar of a voice note that records, from the chats' own layouts over a row of the field, shown, locked and hidden as the chats do it, with nothing recorded: TalkBack's focus and a keyboard's from the microphone to Send and back, a focus elsewhere left, Lock's to Pause; the row under the bar out of what the service reads; the pane's words as the bar comes, at the lock and at the next show; Cancel and Lock as buttons), `SpokenPlacesDeviceTest` (the places of section 5 the JVM checks by their source alone: the band of no network says its title once it stands open, with animations on and off, and not "Connecting" after it; the band of a message says its words once it came down and nothing put away on its way; the plate of the counter says a failed edit each time; the line over Send of New contact says a request that did not go each time; the page of a request on its way says its title as its pane's; a double tap on the small picture of a call gives the focus to the picture that takes its place, and the swap back from the other side moves none). Not with TalkBack itself. |
| iOS | The bar of a recording in the composer since 23.12.2026 (accessibility I-09 and I-37), with no announcement: its time says the bar's words before the time, "Recording a voice message", "Recording locked: tap the button to send" once it records hands-free, "Video message" for a circle, and is read again as it goes (`UIAccessibilityTraitUpdatesFrequently`); VoiceOver's focus goes only after the person's own action and only from what goes from under it (section 4, the third way), by a layout change (`ChatInputView.post`): from the microphone to the time as a recording starts, from Lock of the row over the field to Pause and from the row's Cancel to the bar's as a held voice note locks, from the bar or the row back to the microphone as the bar goes. A focus that stood elsewhere stays there. Tests: `AirVoiceHoldTests` (each move and each stay, what is said, through `ChatInputView.post` and `isFocused`), on the iPhone 17 Pro simulator; not with VoiceOver on a live iPhone. Accept on a request's card in the list of chats since 23.12.2026 (accessibility I-56, section 5): once the list is built without the card, VoiceOver's focus that stood in the card goes by a layout change (`AirListDataSource.post`) to what VoiceOver comes to first in its place, a section's heading or the first element of a row (a card's title), past what reads nothing, and with nothing after it to what stands before; then "Request accepted" comes as the toast's announcement, which waits for what VoiceOver says there (`AirToast.show`, `queued`). A focus that stood elsewhere stays, and the words are said at once, as Decline's. Tests: `AcceptedCardFocusTests` (the app's cards in the app's list over a profile of the test's own: each move and each stay, what is said and when, once; nothing for a card accepted just before the list was left), on the iPhone 17 Pro simulator; not with VoiceOver on a live iPhone. Decline on a request's or an invitation's card and its Undo since 23.12.2026 (accessibility I-64, section 5): VoiceOver's focus that stood in the card goes the same way as the list is built without the card (`AirListDataSource.decline`, `focus(atStop:)`), and the toast's words and Undo wait for what VoiceOver says there; Undo taken with VoiceOver's focus on it gives the focus to the card back, on what VoiceOver comes to first in it (`focus(onRow:)`). A focus that stood elsewhere stays, and the words are said at once, as before. Tests: `AcceptedCardFocusTests` (the next card, the card before the last, a focus elsewhere, Undo with the focus on it and elsewhere), on the iPhone 17 Pro simulator; not with VoiceOver on a live iPhone. The band of a new message, a request or an invitation since 23.12.2026 (section 5, APP-13): its words once it came down, the sender and then the text as VoiceOver reads the band, after what VoiceOver is saying (`NotificationWindow.sayCame`); under a lock they wait for the last lock to go, and are said then if the band still shows (DESIGN-spaces.md 7.1). iOS has no live region: what a line says through its own on Android, VoiceOver hears as an announcement of the same words once the element shows them. Tests: `InAppBandSpeechTests` (once, once it came down; nothing of a band replaced or put away on its way; the same words again; the comma of Arabic) and `LockQuietTests` (under a lock), on the simulator; not with VoiceOver on a live iPhone. The note under a field since 24.12.2026 (section 5, APP-13; `AirFieldNote`, on every page with one): a refusal or an error says its words once its fade ends, at once with Reduce Motion, after what VoiceOver is saying, and "Details" after them while it shows, with the full stop of the language (`AirFieldNote.words`); the same error coming again is said again, and so is a refusal that answers a tap (Save of a group's field, of the proxy), but a refusal the next key leaves as it is is not, and a fade cut short by other words or by a clearing says nothing; under a lock the words wait for the last lock to go, and are said then if the note still shows them. The notes of own nodes say nothing: their fields read the words as their hint, and VoiceOver's focus goes to the first field refused (rule 53). Before, an error was announced as it began to come, without Details and under a lock too, and a refusal said nothing. Tests: `FieldNoteSpeechTests` (once, as the fade ends; at once with Reduce Motion; Details and the full stop of Japanese; the same error and a tap's refusal again, a key's not; nothing of a fade cut short, a hint, a clearing, a note off the screen or the notes of own nodes) and `LockQuietTests` (under a lock), on the simulator; not with VoiceOver on a live iPhone. The band of no network since 24.12.2026 (section 5, APP-13): its title once the band is open, after what VoiceOver is saying, at once with Reduce Motion or with no motion, from the first screen with the band on it, once each time it comes; a band that goes before it is open says nothing; under a lock the title waits for the last lock to go, and is said then if the band still shows (`AirNetworkBandView.follow`). Before, the title was said as the band began to come, under a lock too. "Request accepted" on New contact since 24.12.2026 (section 5, APP-13): an announcement of the new title after what VoiceOver is saying, once; under a lock once the last lock goes, if the screen still shows it (`AirNewContactController.sayAccepted`). VoiceOver's focus stays where the person left it (rule 3), where before it went to the title. Tests: `AirNetworkTests` (once the band is open; at once with Reduce Motion or no motion; nothing of a band gone on its way; once each time, by the first screen), `ContactIdTests` (Request accepted once, queued; no change of layout or screen posted for it) and `LockQuietTests` (both under a lock), on the simulator; not with VoiceOver on a live iPhone. What a screen says by itself under a lock since 24.12.2026 (APP-13 i3, DESIGN-spaces.md 7.1): the messages in transit gone, a send that failed again, "Saved" of the profile, the failure lines of a group's settings, of a private message in a group and of a group's photo, the next voice or video message and a video downloaded go through the lock's gate (`SpokenGate.say` and `later`, Android's `ToastGate.say` and `later`): at once with no lock up, and from a lock's own window; under a lock they wait, in memory only, and are said once after the last lock goes, after what VoiceOver says there, within ten minutes, only if what says them still shows and they are still to the point; the same words once, three at most. Before, each was said over the lock. Every announcement of the app is on the list of section 6 with what it does under a lock (`scripts/check-ios-announcements.py`). Tests: `LockQuietTests` (at once with no lock up; once after the lock, queued, and not again; nothing of words whose source went or that are no longer to the point, nor of words older than ten minutes; the same words once, three at most, the newest; at once from a lock's own window; "Saved" of the profile's status under a lock), on the simulator, and the script's own (`--self-test`); not with VoiceOver on a live iPhone. Listen and Pause of a voice note since 24.12.2026 (APP-13 i4, section 5): one button whose name changes at a tap and as the note ends; VoiceOver says an element's name as its focus comes to it, not as it changes under it, so a new name under its focus is said again by a layout change that names the button (`ChatVoiceMessageView.relabel`, in the conversation and in the gallery's Voice), and the speed that goes as the note ends gives VoiceOver's focus on it to the button; a focus elsewhere stays and hears nothing. Before, the new name was heard only by coming to the button again. Tests: `VoiceFocusTests` (Pause after a tap and Listen at the end under the focus, once each; a note that plays on says nothing more; a focus elsewhere; the speed that goes; a row of the gallery), on the simulator; not with VoiceOver on a live iPhone. A caption too long for an album and the pages of the viewer since 24.12.2026 (APP-13 i5, section 5): the line over Send says "The caption is too long: shorten it" once as it comes, after what VoiceOver says, not again at the keys that leave it, through the lock's gate, and the field reads it as its hint while it stays; VoiceOver's scroll of three fingers through the viewer says the place the counter of an album shows (`accessibilityScrollStatus`), and the page's sender, date and counter follow the page first, out of an album VoiceOver's own words. Before, the line was not said, the field did not read it, and the scroll said "Page 3 of 5" of the viewer's pages, not the place in the album. Tests: `MediaAlbumPreviewTests` (said once as the line comes, queued, again only as it comes again; the field's hint while it stays), `MediaAlbumViewerTests` (the album's place as VoiceOver asks it, the counter following, VoiceOver's own words out of an album and on the thumbnails) and `ChatGalleryScreenTests` (the viewer of the gallery shows the page VoiceOver turned to), on the simulator; not with VoiceOver on a live iPhone. The two pictures of a call since 24.12.2026 (APP-13 i6, section 5): the small picture is an element with its name, "Your camera" or "Their video", and a button with the hint "Swap the pictures" while the other picture shows; the big one is no element, as on Android. VoiceOver's double tap on the small picture swaps them as a tap does, and VoiceOver's focus goes by a layout change to the small picture, the other one now (`CallActiveController.swapForVoiceOver`, `post`); their video coming or going moves no focus, and your camera alone is named and swaps nothing. Before, VoiceOver found neither picture, and only a finger's tap swapped them. Tests: `AirCallPicturesVoiceOverTests` (the small picture a button, the big one none; the double tap, the swap and the focus, there and back; your camera alone; their video coming and going), on the simulator; not with VoiceOver on a live iPhone. Move earlier and Move later of the preview's strip since 24.12.2026 (accessibility A-14, WCAG 2.5.7, section 5): a thumbnail says its kind and its place ("Photo, 2 of 5"), the one on screen selected, and has the actions Move earlier and Move later, none past an end, in place of the hint of a drag; the thumbnail moved by its action keeps VoiceOver's focus, by a layout change that names it at its new place (`MediaSendPreviewController.moveThumbnail`, `post`), a focus on another thumbnail staying there; Move earlier and Move later at the sides of the strip move the item on screen one place, each off and dimmed at its end, and with VoiceOver on its new place is said once after what VoiceOver says ("3 of 5"), the focus left on the button (`moveShown`). Before, a thumbnail said its place and the hint of a drag, and only a drag moved it. Tests: `MediaPreviewMovesTests` (the words, the selection and the actions of the thumbnails; a move by an action with the focus on the thumbnail and on another; the buttons' place, size and arrows, a tap at each end, one item and right to left; the place said once, queued, and only with VoiceOver), on the simulator; not with VoiceOver on a live iPhone. A photo of the preview that could not be edited since 24.12.2026 (section 5, as Android's): "Couldn't edit photo" on the plate of the counter, which grows to the lines the words take, said once by an announcement after what VoiceOver says, in place of the general alert that said a failure in other words; when the markup cannot start, at once, and for an edit QuickLook saved that cannot be read, once QuickLook has closed, nothing for an edit read after it; the counter comes back on one line six seconds after the last failure, or at once with another page (`MediaSendPreviewController.showEditFailed`, `MediaMarkupEditor.onFailed`). Tests: `MediaPreviewEditFailedTests` (each way an edit fails, what is said and when, the counter's return, the plate in each of the 37 languages that have the words), on the simulator; not with VoiceOver on a live iPhone. The rest is not checked against this document yet: VoiceOver's announcement is no deprecated way there. |
| Desktop | Not checked against this document yet. |
