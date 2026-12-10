# The time of a message, and when a text of ours may be edited

Version 1, 10.12.2026 (parity X-9), written against master `9a8193f09` from what the three clients do, with the
coordinator's decision of 10.12.2026: the time of a message is written by the system's 12 or 24 hours and never with
its seconds, on every client; a text of ours may be edited by one rule (MSG-03). It follows docs/MESSAGE-MENU.md, whose
section 9 found both. Nothing here changes what goes over the wire: an edit is still the packet 186 to a person and
0x41 in a group (design/DESIGN.md, "Unknown markup" and "Edits").

| File | What |
|---|---|
| `docs/MESSAGE-TIME-AND-EDITS.md` | this document |
| `tools/message-time-edit/build_time_edit_vectors.py` | the reference (Python, standard library) and the cases |
| `tools/message-time-edit/time_edit_vectors.json` | the vectors the clients' tests read; `python3 -I tools/message-time-edit/build_time_edit_vectors.py --check` checks them |

The words MUST / SHOULD are used as usual. Where this document and the vectors disagree, the vectors win and the
document gets fixed. Paths:
A = `khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`,
I = `khandaq-ios/Antidote/`, D = `khandaq-desktop/src/`.

## 1. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| The time in a bubble | `HH:mm`, always 24 hours (A MainActivity.java:478, HelperGeneric.java:3166-3180) | `H:mm`, always 24 hours (I NSDateFormatterExtension.swift:23-24) | `H:mm`, always 24 hours (D chatlog/chatmessage.cpp:72-77) |
| The line under the menu | `HH:mm` (A AirMessageMenu.java:304) | the template `jmm` in the app's language: 12 hours in English whatever the phone says, so it disagrees with the bubble above it (I ChatMessageMenu.swift:649-656) | the hidden setting Timestamp format, `hh:mm:ss` by default: seconds, and a clock other than the bubble's (D widget/form/chatform.cpp:899, persistence/settings.cpp:336) |
| The chat list, a row of today | `HH:mm` (A ChatListUiHelper.java:433) | `H:mm` (I AirListDataSource.swift:38) | `H:mm` (D widget/air/airsource.cpp:910) |
| Attachments | | `timeStyle = .short` in the app's language (I ChatAttachmentsController.swift:208-212) | the Timestamp format again (D widget/form/chatform.cpp:655, widget/air/airattachmentspanel.cpp:70-72) |
| Edit of a text of ours to a person | once it left with its msgV3 hash and within 48 hours; a text still waiting is refused on the tap, though the tray changes it in place (A HelperMessageEdit.java:547-585; design/DESIGN.md "In transit tray") | once it has its msgV3 hash, which it may have before it leaves, within 48 hours (I ChatMessageEditor.swift:17-25) | only once its receipt came, within 48 hours (D widget/form/genericchatform.cpp:1311-1333) |
| Edit of a text of ours in a group | once it has its message id, within 48 hours (A HelperMessageEdit.java:593-610) | the same (I ChatMessageEditor.swift:28-36) | the same, with the right to write (D widget/form/groupchatform.cpp:1993-1999) |

The desktop's Timestamp format has had no row in Settings since the redesign: nothing calls `setTimestampFormat`. It
is read in two places only and puts seconds into both.

## 2. The time of a message

### 2.1 Which clock

The app writes a time of day in the clock the system uses, 12 or 24 hours:

- **Android:** `android.text.format.DateFormat.is24HourFormat(context)`: the phone's "Use 24-hour format", or the
  default of its region while it is automatic.
- **iOS:** the clock of `Locale.current`, which carries the phone's 24-Hour Time switch: the template `j` of
  `DateFormatter.dateFormat(fromTemplate:options:locale:)` with `Locale.current` holds `H` or `k` for 24 hours, `h`
  or `K` for 12. Not the app's language locale, which knows nothing of the switch.
- **Desktop:** `QLocale::system().timeFormat(QLocale::ShortFormat)`: 12 hours when it holds `AP` or `ap`, else 24.
  On Windows and macOS this is the clock of the system's region settings; on Linux the clock of `LC_TIME`.

The desktop's hidden setting Timestamp format has no meaning on a phone and no row in Settings, so the desktop stops
reading it for a time of day (the coordinator: a desktop setting stays only when its meaning holds on every client).
It stays in the settings file, unread, so an older version that reads it finds it.

### 2.2 How it is written

- The hour and the minutes, **never the seconds**.
- In the app's language, by its pattern for that clock: the skeleton `Hm` for 24 hours, `hm` for 12 (Android
  `DateFormat.getBestDateTimePattern`, iOS `setLocalizedDateFormatFromTemplate`; the desktop, whose Qt 5 has no
  skeletons, takes `QLocale(app language).timeFormat(QLocale::ShortFormat)` and turns it to the system's clock: the
  hour `h` with `AP` for 12 hours, `H` without it for 24, the minutes `mm`, the seconds and anything between them and
  the minutes taken away). So the order of the hour and the half of the day, and the words for that half, are the
  language's: "3:32 PM", "15:32", "下午3:32", "٣:٣٢ م".
- In the digits of the app's language (CNT-10).
- The vectors check what the words say, not their letters, which follow each platform's copy of CLDR: the hour, the
  minute, the half of the day for 12 hours (the same digits at 00:30 and at 12:30 must read differently), and no
  third number.

### 2.3 Where

Every time of day the app writes for a message or the last message of a chat, the same on every client:

- the time in a bubble, of every kind of entry (text, file, album, voice and video message, call line, service line);
- the line under the menu of a message (docs/MESSAGE-MENU.md section 3.4, which takes the bubble's);
- the time of a row of the chat list for a message of today, and of the In transit tray;
- the lines of Attachments.

A date (a day plate, "12 Nov") is not a time of day and stays as docs/MESSAGE-MENU.md section 3.4 and each screen
say. A clock the person sets (the time of a mute, Until a date and time) uses the system's own picker.

## 3. When a text of ours may be edited

### 3.1 The rule

The menu of a message offers Edit (docs/MESSAGE-MENU.md, 2.1) exactly when this rule says so, and Save asks it again.

1. **Ours, and a text.** A text we wrote, or the caption of a photo, a video, a file or an album of ours (MSG-27).
   Never a location, a call line, a service line or a private message of a group, and never a text whose words this
   client cannot tell from the markup before them (a reply's header and a mention block it does not know).
2. **Saved Messages:** always, at any age and any length: the note changes on this device only (`local`).
3. **Not left yet** (it waits in the queue for the person or for the group, and was never handed to the network):
   always, at any age: its words change where it waits, and it goes with the new words later (`inPlace`). Nobody saw
   the old words, so the log shows no "edited" mark, and no edit packet goes. The limits of a new message hold, not
   those of an edit.
4. **Reached them:** to a person, once its receipt came (delivered or read); in a group, once it has its message id
   (it went to the group). Then, within **48 hours** of its sending on this device's clock (`ageMs` below 48 hours;
   at 48 hours exactly no more), the edit goes as the packet, at most 1300 bytes (`packet`), and waits as edits wait
   today while the person or the group is away. A long text that went in pieces under one id (Android's
   `MessageChunker`) has no single message to change: no Edit.
5. **Anything else, no Edit:** a text that left without a receipt yet (one check), a text the network refused (it has
   Retry and Delete), someone else's message.

Why a text that left without a receipt waits for it: an edit packet sent then may reach the person before the text
itself does (both wait for them; the text goes again when they come back), and an edit that finds no message is
dropped there. Once the receipt came the text is surely there; while it never left, nothing of it is anywhere else.
With the person online the receipt comes within a second.

### 3.2 Save

At Save the rule is asked again. When the way changed meanwhile (the text left and its receipt came: the packet in
place of the change in place), the client uses the new way. When there is none any more (it left and waits for its
receipt, the 48 hours ended, the message was deleted), nothing goes, the edit ends and the field keeps the words to
send as a new message, with the words each client says for it today.

A text being changed in place MUST NOT leave in between with its old words: the client changes the queued text and
its row in one step, before the queue may send it.

### 3.3 What changes in each client

| Client | Time of a message | Edit |
|---|---|---|
| Android | every place of 2.3 by the system's clock and the language's pattern (`HH:mm` today); the line under the menu as the bubble | a text still queued, to a person or a group, is changed in place from the menu as the tray does it (today the menu refuses it: `chat_edit_blocked_not_delivered`); a text that left without a receipt has no Edit (today it has one); Edit is offered only when editable (docs/MESSAGE-MENU.md section 8, item 2) |
| iOS | every place of 2.3 by the system's clock (`H:mm` today in the bubble, the list, Attachments by the app's locale, the line under the menu `jmm` of the app's locale) | a text still waiting (`messageId == -1`, or 0 in a group) is changed in place; a text that left without a receipt has no Edit (today its stored hash makes it editable) |
| Desktop | every place of 2.3 by the system's clock (`H:mm` today in the bubble and the list); the line under the menu and Attachments stop reading Timestamp format (no seconds) | a text still queued in the dispatcher, to a person or a group, is changed in place (today no Edit until the receipt); otherwise as today |

docs/PARITY.md MSG-03 and MSG-31 follow each client's commit.

## 4. Cases

`tools/message-time-edit/time_edit_vectors.json`, made by `tools/message-time-edit/build_time_edit_vectors.py`
(4 cycle, 10 clock and 23 edit cases):

- `cycle`: the system's `setting` (`24`, `12` or `auto`) and the `regionDefault` (`h23` or `h12`); the clock, `h23` or
  `h12`. A client's test feeds its own reading of the setting (Android `is24HourFormat` with a stubbed setting, iOS a
  locale with `@hours=h23` or `h12`, the desktop a system format with or without `AP`).
- `clock`: the `cycle` and a time (`hour`, `minute`, `second`); the `hour` and `minute` the words write, the
  `dayPeriod` (`am`, `pm`, or none for 24 hours) and `seconds` (always false). A test formats the time with the
  client's own function in en, ru, ar and zh and checks the numbers it reads back (digits of any system), that there
  is no third number, and for 12 hours that `am` and `pm` at the same numbers read differently.
- `edit`: `chat` (person, group, saved), `ours`, `kind` (text, caption, location, call), `state` (person: queued,
  left, delivered, read, failed; group: queued, sent, failed; saved: saved), `groupPrivate`, `chunked`, `wordsApart`
  (true when left out), `ageMs`; whether Edit is offered (`editable`) and `how` (`local`, `inPlace`, `packet`).

## 5. Choices made here that the coordinator's words do not settle

1. **A text that left without a receipt has no Edit** until its receipt comes (the desktop's rule for that moment),
   so an edit never races the text it changes. Android and iOS offer one today.
2. **A text that never left is changed in place, at any age**, from the menu on every client, as Android's In
   transit tray already does: no packet, no "edited" mark.
3. **The clock is the system's, the pattern the app language's** ("3:32 PM" in Russian words on a phone set to 12
   hours); and it covers the chat list, the tray and Attachments too, so a screen never shows two clocks.
