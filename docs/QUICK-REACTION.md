# The double-tap reaction (v1)

Task 52. The owner, 24.12.2026: «Также добавь возможность, пожалуйста, чтобы при двойном тапе на сообщение или при
двойном клике на компьютере можно было бы ставить по умолчанию реакцию. Лайк, например. Вот если двойной тап сделали,
то ставишь лайк, палец вверх. И в настройках где-нибудь указать, сам придумай, где настроить при двойном тапе, какой
смайл, то есть какая реакция должна быть при двойном тапе, чтобы пользователь сам мог выбирать.» ("A double tap on a
message, a double click on a computer, puts a reaction, a thumbs up by default; a setting chooses which one.")

**Status:** contract, version 1 (24.12.2026); its decisions (section 10) approved by the coordinator the same day.
Android, iOS and the desktop follow it (their series of task 52, section 7).
**Clients:** Android, iOS, the desktop (macOS, Windows, Linux), in that order (section 9). **PARITY:**
MSG-45, beside MSG-07 (reactions); Settings > Chats, row 6, in [PARITY-settings.md](PARITY-settings.md). Nothing new
travels: a double tap sends what a pick in the bar of the menu sends (MSG-07), and the setting stays with the profile on
this device.

| File | What it is |
|---|---|
| `tools/quick-reaction/build_quick_reaction_vectors.py` | the reference (Python, standard library, with `tools/emoji/emoji_reference.py`) and the cases |
| `tools/quick-reaction/quick_reaction_vectors.json` | the vectors the clients' tests read; `python3 -I tools/quick-reaction/build_quick_reaction_vectors.py --check` checks them (run by `design/check.sh`) |

Where this document and the vectors disagree, the vectors win and the document gets fixed.

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, iOS under
`khandaq-ios/Antidote/`, the desktop under `khandaq-desktop/src/`. Line numbers are those of master `fdf5c2901`.

## 0. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| A pick in the bar of the menu | `HelperMessageReaction.toggleOwnReaction` (:1292-1315): ours goes wherever it was, then the pick goes on unless it was ours; to a person by packet 188, in a group by 0x43, in Saved Messages here only | the same rule in objcTox: `toggleReactionOnMessage:emoji:` (`OCTSubmanagerChatsImpl.m:2869-2914`) and the group's `toggleReaction(onGroupMessage:emoji:in:)` | each form's `reactTo` (`widget/form/chatform.cpp`, `groupchatform.cpp`, `notesform.cpp:342`) through `SessionChatLog::toggleOwnReaction` (`model/sessionchatlog.cpp:650-676`) |
| Where the bar shows | `canReactToCurrentSelection` (:1180-1219): Saved Messages; a person's text with its msgV3 hash; any file of a person; a group's text or file with its id while `HelperGroup.group_may_react` | a person's chat and Saved Messages: always (`ChatPrivateController.presentContextPopup`, :2898-2932); a group: `offersQuickReactions(on:)` (`ChatGroupController+MessageTools.swift:130-138`), not a private message; the private chat with a member: never | `canReactTo` (`chatform.cpp:928`, `groupchatform.cpp:2528`, `notesform.cpp:337`): an anchor of the right size; in a group not left, not an observer, with the author's key |
| A double tap, a double click | nothing listens for one (no `onDoubleTap` in the app); a tap on the words does nothing outside Select | the table's tap puts the keyboard away; the bubble's text view is selectable, so the system's own double tap may choose a word (to be seen in the iOS series) | `ChatWidget::mouseDoubleClickEvent` (`chatlog/chatwidget.cpp:1305-1334`) chooses the word under the pointer, a third click the paragraph |
| A tap on a photo or a video | `MediaTap` opens it at the lift (`onSingleTapUp`, `MediaTap.java:52-56`) | the picture's button opens it at its touch up (`LoadingImageView.swift:155-164`); UIKit keeps a button's tap from the recognizers of the views above it | the first click opens it (`chatlog/content/filetransferwidget.cpp:956-986`); the viewer takes no press for one double-click interval |
| Haptics | swipe to reply only (`ReplySwipeCallback.java:233-236`) | a light impact as a long press opens the menu (`ChatPrivateController.swift:2871`) | none |
| A chip that comes or goes | not animated | not animated | not animated |
| A screen reader | no action to react; Who reacted on a group's chip (`AirReactionWho`) | no action to react; Who reacted, an action of the entry in a group (`ChatMovableDateCell`) | the line has one action, to go to the quoted message (`widget/air/airaccessible.cpp:708-737`) |
| Settings > Chats | `SettingsTabFragment` CHATS (:510-523): one card, then Mirror video messages on a card of its own | `AirChatsController` (`AirSettingsScreens.swift:628-676`): Mirror video messages last, on a card of its own | `AirSettingsPage::buildChats` (`widget/air/airsettingspage.cpp:1891-1965`) |

MSG-07 holds for all of it: one reaction of ours on a message; at most 12 emoji on a message and 128 people under one;
an emoji of at most 16 bytes in UTF-8 (`MAX_EMOJI_BYTES`, objcTox, `maxEmojiBytes`), a longer one refused when it would
be sent; no sound.

## 1. Words

- **The double-tap reaction:** the reaction Settings > Chats > Double-tap reaction names; a thumbs up (U+1F44D) until
  the person chooses another, or Off.
- **A double tap:** two taps of one finger on one message within the system's window (Android
  `ViewConfiguration.getDoubleTapTimeout()`, 300 ms from the first touch; iOS the window of a tap recognizer of two
  taps); on a computer a double click of the main button within `QApplication::doubleClickInterval()`. Below, a
  double tap means a double click too unless the desktop is named.
- **Ours:** our reaction on a message (MSG-07, the actor `-OWN-`).
- **Takes a reaction:** what section 2.2 says of a line, the same lines over which the menu offers the bar.

## 2. The gesture

### 2.1 What a double tap does

Exactly what a pick of the double-tap reaction E in the bar of the menu does, through the same function, with the
same packet (`toggle` cases):

- no reaction of ours on the message: E goes on;
- ours is E: it is taken back;
- ours is another emoji: E takes its place.

A message that holds 12 emoji takes no 13th: with E not among them a double tap puts nothing, unless ours stood alone
under its emoji (E then takes its place); ours shared with others is only taken back (as a pick in the bar does today,
section 11). Two double taps in a row are two picks in a
row: on and off, with the order of MSG-07 in a group. In Saved Messages it stays on this device. Nothing opens, nothing
is asked. Off (section 4): a double tap is two taps, as before this contract.

### 2.2 Which messages take it

One function of each client answers for the bar of the menu, a tap on a chip and the double tap (`takes` cases):

- **Takes:** a text or a file of a person (a photo, a video, an album, a voice note, a circle, a location, a file),
  ours or theirs, with its id (the msgV3 hash, the file's id); every note of Saved Messages; a text or a file of a
  group with its id, ours or a member's, while we are a member who may react (not an observer, not out of the group).
  An album takes it on its item 0, as its menu does ([DESIGN-media-albums.md](../DESIGN-media-albums.md) 5.4).
- **Takes none:** a call line; a service line (a line nobody wrote); a group's text still in transit (no id yet); a
  person's message without its id; a private message of a group, and on iOS the private chat with a member; any line
  while messages are being chosen.

Our own messages take it, as the menu offers the bar on them on every client.

The clients' known differences were the vectors' `pending` (section 10, D10): the iOS bar showed on a call line, on a
group's text in transit and on a person's message without its id, and kept such a reaction on this device only;
Android's showed on a person's file without its id. Each phone took its cases out of `pending` in the commit that
brought its function to the rule, and `pending` is empty now. A client takes a case out of `pending` in the commit that
brings its function to the rule.

### 2.3 Where on the message (`targets` cases)

| What the finger or the pointer is on | Phone: a tap | Phone: a double tap | Computer: a click | Computer: a double click |
|---|---|---|---|---|
| The words, the time and the marks, a large emoji, the bubble around them | nothing, as today | the reaction; no word is chosen | as today | the reaction; no word is chosen |
| A link, a mention, the author's name, the quote, "edited", Read more, a chip, a button of a file or a voice note, the wave of a voice note where it seeks | its action at once, as today | its action, twice where a tap repeats; no reaction | its action, as today | its action; no reaction |
| A photo or a video, an item of an album, a circle, the map of a location, the row of a file | opens it once the window of a double tap has passed (2.4) | the reaction; nothing opens | opens it at once, as today | opens it once, as today; no reaction |

The empty width of the row beside the bubble, the line of a day, the author's tile: nothing. On a line that takes no
reaction, while messages are being chosen, and with the setting Off, nothing waits: a tap acts at once, a double tap is
two taps, and the desktop's double click chooses a word as before.

### 2.4 The tap that waits (phones)

What opens on a tap (the last row of 2.3) waits on a phone until a second tap can no longer come, so that a double tap
opens nothing:

- **Android:** the row of the message sees every touch before its parts do (`AirBubbleRow.dispatchTouchEvent`,
  `AirQuickReaction.Taps`). On what opens (a photo through `MediaTap`, an item of an album, the row of a file, the
  circle, the map), where the line takes the double tap, it hands the lift of a tap on to them as a cancel and clicks
  the part itself when the window of a double tap ends, 300 ms after the touch went down
  (`ViewConfiguration.getDoubleTapTimeout`), as `GestureDetector.onSingleTapConfirmed` would; a tap held longer
  passes at its lift. After a tap of 100 ms it opens about 200 ms later than today; the test measures 250 ms after a
  tap of 50 ms. A second touch within the window, as close as a double tap's, is the double tap: nothing opens.
- **iOS:** the double tap of the log is a recognizer of its own (`QuickReactionDoubleTap` in `QuickReactionTaps.swift`):
  two taps of one finger, the second down within 300 ms of the first one's lift (`QuickReaction.window`) and within 44
  points of it, neither moved more than 16 points nor held 0.35 s, which the menu's long press takes at 0.4 s. It gives
  up 300 ms after the lift, by a timer of every mode of the loop, so a scroll does not hold it. The single tap of what
  opens requires it to fail: the taps of a picture, of an item of an album, of a circle, of the row of a file and of
  the map are named `kq.quickReaction.waits`, and the double tap's delegate says they wait for it, as the viewer's
  single tap already waits for its double tap (`MediaGalleryCells.swift:82-90`); the text view's own double tap, which
  would choose a word, waits for it too. The picture's button (`AirWaitingTapButton`) and an item of an album take a
  finger's tap through such a tap and drop the action of their own tracking, so the press still shows; they keep their
  name and their role of a button, and VoiceOver's activation, Switch Control and a keyboard open them at once
  (MEDIA-BOX.md 7.3). A tap of UIKit of two taps is not used: its window is not documented.
- **The limit:** a single tap opens at most 350 ms after the lift. iOS measures UIKit's window in a window of the
  simulator; where it is longer, a recognizer of its own takes its place, whose window ends 350 ms after the lift.
- **What does not wait:** a long press (the menu, 0.4 s); a screen reader's activation, Switch Access and a
  keyboard's Enter (MEDIA-BOX.md 7.3), which are one action each; every line that takes no reaction; the desktop.

### 2.5 Choosing (Select)

While messages are being chosen, a tap chooses its message or lets it go at once, a double tap is two taps, nothing
reacts and nothing waits (Android `AirBubbles.choosing`, iOS `tableView.isEditing`, the desktop
`ChatSelection::isActive`, which takes the double click today).

### 2.6 A screen reader

VoiceOver's and TalkBack's double tap stays the activation; nothing of it changes. The reaction is an action of its own
on the message: a custom action of the entry (iOS `accessibilityCustomActions`, VoiceOver reads an entry as one element;
Android a custom `AccessibilityAction` of the bubble), named "React with {1}", or "Remove reaction {1}" when ours is
that emoji already; {1} is the emoji, which the screen reader names. It is offered where the line takes a reaction and
the setting is not Off, and it does what the double tap does. It stands first among the actions of the message: it
takes the place of the gesture (D8).

The desktop adds no action: the Menu key or Shift+F10 opens the menu with its bar (`chatlog/chatwidget.cpp:2831-2840`).

### 2.7 The desktop

A double click of the main button on the words or the bubble of a line that takes a reaction puts the reaction in
place of choosing a word, and a third click chooses nothing. A word is still chosen by dragging over it, and Copy in
the menu copies the text. A picture, a file, a circle and the map keep their click at once: a double click there opens
once, as today, and puts nothing.

## 3. Feedback

Only when ours changed (a `toggle` case with `changed` true); nothing at all when a double tap changes nothing.

- **Haptic (the phones):** one light tick as ours goes on, changes or is taken back. Android
  `performHapticFeedback(HapticFeedbackConstants.CONFIRM)` on the bubble on Android 11 and later, `KEYBOARD_TAP`
  before, so the system's touch feedback setting holds; iOS `UIImpactFeedbackGenerator(style: .light)`, as the long
  press's. The desktop: none.
- **Motion (the phones):** the chip that holds ours after the double tap comes in with a scale from 0.6 to 1 and a
  fade, in the `state` time (200 ms) on `out`; a chip that goes fades in the `tap` time (120 ms). With reduced motion
  no scale, a fade of at most 120 ms. Only transform and opacity move (design/DESIGN.md, Motion). The desktop's chips
  come and go as a pick in the bar makes them.
- **Sound:** none, as for every reaction (SOUNDS.md).

## 4. The setting

### 4.1 The row

Settings > Chats, row 6, after Mirror video messages: "Double-tap reaction" on the phones, "Double-click reaction" on
the desktop (the gesture is named as each platform names it). Its end shows the reaction, or "Off". On the phones it
stands on a card of its own with its line as the note under it, as Mirror video messages; on the desktop its control
is at its end and the line under it.

The line: "Double-tap a message to put this reaction on it, and again to remove it." On the desktop "Double-click a
message to put this reaction on it, and again to remove it."

### 4.2 The value (`value` cases)

Kept as the emoji's text, or `off`; nothing kept is a thumbs up. What a double tap puts:

- `off`: nothing (Off);
- one emoji (one unit of `units`, DESIGN-emoji.md 2.3) the rules offer now (`offered`, with Hide emoji of living beings
  as it is now) of at most 16 bytes in UTF-8: that emoji;
- anything else (an emoji the setting hides now, one removed for everyone, two emoji, words, more than 16 bytes): a
  thumbs up.

What is kept is never rewritten by the rule: an emoji Hide emoji of living beings hides comes back when it is turned
off. The row shows what a double tap puts.

### 4.3 The choice (`choices` cases)

A tap on the row (a click on its control) opens the bar of the menu over it: the quick reactions the rules offer now,
in their order, the one chosen marked as ours is in the menu; the button at their end opens the full list, as in the
menu (MSG-07); under the bar one item, Off. A pick is kept at once and closes it; a tap off it closes it and keeps what
was. The full list offers no emoji of more than 16 bytes, here and in the menu (section 11).

### 4.4 Where it is kept

With the profile open, on this device, as the other rows of Chats: Android the space's default SharedPreferences,
`double_tap_reaction`; iOS `UserDefaultsManager` through `SpaceDefaults`, `user-info/double-tap-reaction`; the desktop
the profile's own `<profile>.ini`, `[GUI] doubleTapReaction` (its other rows of Chats are in `khandaq.ini`, which every
profile shares). Each space keeps its own (DESIGN-spaces.md 3.1). The profile backup does not carry it
([PROFILE-BACKUP.md](PROFILE-BACKUP.md) section 5): a restored profile has the thumbs up until another is chosen.

## 5. Strings

| What | English | Russian |
|---|---|---|
| the row, the phones | Double-tap reaction | Реакция двойным нажатием |
| the row, the desktop | Double-click reaction | Реакция двойным нажатием |
| the line, the phones | Double-tap a message to put this reaction on it, and again to remove it. | Дважды нажмите на сообщение, чтобы поставить эту реакцию, и ещё раз, чтобы убрать её. |
| the line, the desktop | Double-click a message to put this reaction on it, and again to remove it. | Дважды нажмите на сообщение, чтобы поставить эту реакцию, и ещё раз, чтобы убрать её. |
| the choice Off | Off (a key of its own, with the translations "Off" has) | Выкл. |
| the action, ours not that emoji | React with {1} | Поставить реакцию {1} |
| the action, ours that emoji | Remove reaction {1} | Убрать реакцию {1} |

The translation memory says a tap and a click «нажатие» and never «тап». Every language the app offers (the 37 of
`tools/app-languages/offered.json`, the same on the three clients) gets them through the memory (`tm.py`), with the
second reading new sentences get (APP-LANGUAGES.md section 6). The phones' actions have no desktop key. The words go
into `tools/settings/settings_words.json` (`chats.double_tap_reaction`, `.line`); each client writes its key there in
the commit that adds the row.

## 6. Vectors

`quick_reaction_vectors.json`, version 1, 89 cases:

- `value` (25): `kept` and `hideLiving`, what a double tap `puts` (null: Off).
- `choices` (2): what the setting offers with `hideLiving`, `every` being the button of the full list and `off` Off.
- `toggle` (9): `reactions` (each emoji and how many hold it, ours counted), `own`, `picked`; `ownAfter`,
  `reactionsAfter`, `changed` (the feedback of section 3).
- `takes` (20): the facts of a line (`chat`: person, group, saved, memberPrivate; `line`: message, call, service;
  `kind`; `hasId`; `ours`; `groupPrivate`; `role`: member, observer, left; `choosing`), whether it `reacts`; `only`
  names the clients a case is for.
- `targets` (33): `part`, `device` (phone, computer), `active` (the line takes it, nothing is chosen, not Off),
  whether a double tap there `reacts` and whether a tap there `waits`.
- `pending`: the `takes` cases a client does not follow yet (2.2).

## 7. What each client changes

- **Android:** `QuickReaction`, the rules: the value of 4.2, the choices of 4.3, the one function of the lines (2.2)
  that `canReactToCurrentSelection` asks too, and the parts of 2.3. `AirQuickReaction`, the gesture: each row that
  draws chips attaches it (`attachDirect`, `attachGroup`, an album's `attachAlbum` on its item 0), and the row of the
  message (`AirBubbleRow`) hands it every touch first. It finds the part under the finger from the deepest view out:
  a part the row names (the words, a picture, the circle, the map, the row of a file, the player of a voice note as a
  control), a chip by its emoji, a link or a mention where a span takes the tap, a control by its own click or long
  click, the bubble around the words; never one beside it. The double tap calls `HelperMessageReaction
  .toggleOwnReaction` with the value of 4.2, which both toggles compute through `toggledOwn`; the tap that waits of
  2.4; the haptic and the chip's motion; the custom action, the row's only one; the row in `SettingsTabFragment`
  CHATS with the bar of `AirMessagePopup` (`AirReactionBar.pill`) and `AirReactionList`, which leaves out the emoji of
  more than 16 bytes (D13).
- **iOS:** `QuickReaction`, the rules: the value of 4.2, the choices of 4.3, the one function of the lines (2.2) that
  the bar of the menu asks too (`presentContextPopup`, the React action and a pick in a person's chat,
  `offersQuickReactions` in a group), and the parts of 2.3; open to the tests by its name in the runtime,
  `KQQuickReaction`. `QuickReactionTaps`, the gesture: the double tap on the log of a person's chat, of Saved Messages
  and of a group, which takes a touch only on a part that reacts, on a line that takes a reaction, with the setting not
  Off, nothing chosen and no VoiceOver nor Switch Control running. It finds the part from the view the finger landed on
  out to the bubble: a view inside the text view is the words; a tap that waits names its part; a quote, a control,
  the author's name and a view with a tap of its own keep their taps; a chip by its plate; a link or a mention where
  the words take the tap; "edited" by its mark; else the words and the bubble around them. The double tap calls the
  same `toggleReaction` a pick in the bar calls, with the value of 4.2, and chooses no word. The waiting taps of 2.4;
  the tick and the chip's motion (`QuickReactionFeedback`, `KQQuickReactionFeedback` to the tests); the custom action
  first, before Who reacted (`ChatMovableDateCell.quickReactionAction`). A row keeps the message a reaction on it goes
  to as it is drawn (`ChatMovableDateCell.quickReactionTarget`, an album's item 0): a touch, the action and the chip's
  motion read it, and only a double tap and the action find the message again in the log by its id, once each; a group
  reads whether ours can go once in a turn of the main loop (`quickReactionRight`). The row in `AirChatsController`
  with the bar of `ChatReactionPopup.presentMenu` and Off under it; the full list
  (`EmojiKeyboardView(theme:forReaction:)`) without the emoji of more than 16 bytes, its recents too (D13); the bar says
  to VoiceOver which reaction is ours and names the button of the full list (`air_emoji_all`, D8); the words in the 37
  languages the app ships.
- **The desktop:** `Air::QuickReaction`, the rules: the value of 4.2, the choices of 4.3, the one function of the
  lines (2.2) that `canReactTo` of each form asks, the bar of the menu with it, and the parts of 2.3 a click reacts
  on. `ChatWidget::mouseDoubleClickEvent` finds the part under the pointer (`quickReactionPartAt`): the name of the
  author, a mention, a quote, Read more, a chip, a link, "edited", the map, and in the entry of a file or an album a
  button, the player of a voice note, the circle, the picture and the row of the file keep their clicks; the words,
  the time and the marks, a large emoji and the bubble around them react. There, with no words chosen by a drag, it
  asks the form's `quickReact`, which puts the value of 4.2 through `reactTo`, the function a pick in the bar calls,
  on the entry the bar of that message names (an album and a picture with words on their first item); it then
  chooses no word and counts the clicks again, so a third chooses no paragraph. Else it chooses a word as before.
  What opens at a click opened at the first one: a picture opens once. The row in `AirSettingsPage::buildChats`
  after Colored names in groups, its value what a double click puts now, with the bar of `AirMessagePopup`
  (`setReactions`, `setEveryReaction` with the full list the window gives, the pictures of the pack) and Off; a pick
  is kept at once in `<profile>.ini`, `[GUI] doubleTapReaction`. The full list (`Air::QuickReaction::everyReaction`)
  leaves out the emoji of more than 16 bytes, in the menu of a message too (D13); the words in the languages the app
  ships.

## 8. Tests every client adds

- **The vectors whole**, through the client's own code: `value`, `choices`, `toggle` (through the function a pick in
  the bar calls), `takes` (through the one function of 2.2, `pending` taken out), `targets` (through the code that
  routes a touch or a click to a part). Android `QuickReactionVectorsTest`, iOS `QuickReactionVectorsTests`, the
  desktop `test/model/airquickreaction_test.cpp`.
- **On the client's own path:** a double tap on the words puts a thumbs up and a second takes it back, with one packet
  each (a person, a group, Saved Messages without a packet); a double tap on a photo puts the reaction and opens no
  viewer, a tap opens it once and within the limit of 2.4 (measured, the number written); a double tap on a link, a
  chip and a button does what their taps do and puts nothing; Select, Off, an observer and a line that takes none put
  nothing and wait for nothing; the screen reader's action is there with its name and does the same; the haptic and the
  motion only when ours changed; the setting: its place, its words in English, Russian, Arabic and Chinese, its choices
  with Hide emoji of living beings on and off, the value kept per space, the full list without emoji of more than 16
  bytes.
- **The desktop besides:** a double click on the words reacts and chooses no word, with Off it chooses the word as
  before, on a picture it opens once.
- **Red first:** each series starts with the tests on the code of today, red, the failures it expects written in its
  commit, then the code, green; then mutants, each red in the tests named for it: the take-back left out (always add),
  the tap that opens without waiting, a reaction in Select, the setting not read, Hide emoji of living beings not read,
  a reaction on a line that takes none.

## 9. Order of the work

Android, then iOS, then the desktop, each a series of its own with its tests, its mutants and a bundle: a red
commit first, with the failures it expects written down before the run, then the code. PARITY MSG-45 says `yes` for a
client once its series is in master.

## 10. Decisions to take

Taken for v1 where the owner's words do not settle it. The coordinator approved each as proposed on 24.12.2026 (D2
is what the owner asked), with the additions under the table.

| | Question | Decided | Other way |
|---|---|---|---|
| D1 | Off among the choices | yes, last; the desktop's double click then chooses a word as before | the seven and the full list only |
| D2 | The desktop's double click on words | the reaction; a word is chosen by dragging | the word, and the reaction only on the bubble around it |
| D3 | The desktop's pictures and files | open at the first click; a double click there puts nothing | wait for the double-click interval (500 ms by default on Windows) |
| D4 | The place of the row | Chats, row 6, after Mirror video messages, on a card of its own | after Hide emoji of living beings, whose setting narrows its choices |
| D5 | The Russian words | «Реакция двойным нажатием» on every client (the memory has no «тап») | «Реакция двойным тапом» on the phones |
| D6 | Languages | the 37 the app offers; the 14 partial iOS folders the build does not ship stay as they are | all 51 iOS folders |
| D7 | The profile backup | does not carry it, as the other rows of Chats (B5) | a key of its own in the `profile` section, with vectors |
| D8 | The screen reader's action | "React with {1}" and "Remove reaction {1}", on the phones, first among the actions of a message | one name, "Double-tap reaction", for both |
| D9 | Our own messages | take it, as the menu offers the bar on them | theirs only |
| D10 | The differences of 2.2 | each client's series brings its bar to the rule (the iOS bar leaves call lines, a group's text in transit and a person's message without its id; Android's a person's file without its id) | the double tap follows the rule and the bars keep their way |
| D11 | The tap that waits | on the phones, for what opens on a tap: on Android 300 ms from the first touch, about 200 ms after a usual tap; on iOS measured; never more than 350 ms after the lift | no wait: a double tap there opens and reacts |
| D12 | Controls | a double tap on a link, a mention, a chip or a button is two taps of it, never a reaction | the reaction wins over every control |
| D13 | Emoji of more than 16 bytes | the full list leaves them out, in the menu and here | offered, and a pick does nothing, as today |
| D14 | Motion | the chip in from 0.6 and a fade, 200 ms; out with a fade, 120 ms; the phones only | a larger emoji over the bubble, flying to the chip |

- **D8:** the action stands first among the actions of a message, as the gesture's replacement. The iOS series also
  makes the bar of the quick reactions say to VoiceOver which reaction is ours, and gives the button of the full list
  a name, with its words in every language, a test and a mutant; it is built on master once APP-13 is in.
- **D10:** in each client's series, its cases taken out of `pending` there.
- **D11:** iOS measures UIKit's window in a window of the simulator; longer than the limit, a recognizer of its own of
  350 ms takes its place.
- **Section 11, the 13th emoji:** written in PARITY (MSG-45) as known; its fix is a later item of its own.

## 11. Found on the way

- **The full list offers emoji a packet cannot carry.** Of the emoji the rules offer, 18 are longer than 16 bytes with
  Hide emoji of living beings off (families, couples, people holding hands, the eye in a speech bubble), 3 with it on
  (the eye in a speech bubble, two flags of a tag sequence), and more among the skin tones; a pick of one in the menu
  is refused when it would be sent and does nothing (`toggleOwnFriendReaction` asks `validEmoji`, objcTox refuses more
  than 16 bytes, the desktop `maxEmojiBytes`). The full list leaves them out (D13).
- **A full message:** a pick of a 13th emoji on a message that holds 12 takes ours back where ours was shared and puts
  nothing (case "toggle a full message: ours shared goes and the new one finds no room"), on every client, from the bar
  and so from a double tap; written in PARITY (MSG-45) as known, its fix a later item of its own.
- **The iOS bar tells VoiceOver less than it shows** (`BubbleView.swift`, `ChatReactionBar`): an emoji's button is
  named by its emoji, but the one that holds ours is not said to be chosen, and the button of the full list is a glyph
  without a name. The setting's choice reuses the bar; the iOS series of this contract mends both (D8).
- **iOS looked the message of a row up in the log as it drew the row** (found after the series, 25.12.2026): the
  action of a screen reader and the chip's motion found the message of each row drawn again by its id, a query of the
  log and a search of the row in it, three to five times a row, and every touch once; a group asked for each row too
  whether we left it, which objcTox reads on the queue of its database and waits for. A row keeps its message as it is
  drawn since (section 7), checked by `QuickReactionLookupTests`, and a message is found again by its key, with no
  query of the log run (`PortraitChatController.loggedEntry`, `LogEntryByKeyTests`). Android looks nothing up as it
  binds a row (`AirQuickReaction.attachGroup` keeps what to ask, and asks it at a touch); the desktop draws no action.
