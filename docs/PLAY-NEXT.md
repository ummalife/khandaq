# Voice notes and circles play one after another (v1)

Task 29. The owner, 10.12.2026: «когда мы слушаем голосовые или видео в кружочках, у других мессенджеров реализован
таким образом. Когда ты слушаешь, если несколько голосовых сообщений, то когда заканчивается прослушивание одного
голосового сообщения, он автоматически переключается на следующее голосовое сообщение. С кружками видео то же самое.
[...] Реализуй, пожалуйста, у себя тоже на всех платформах именно таким образом» ("when one voice note ends, the next
one starts by itself; the same with video circles; do it on every platform").

**Status:** contract for every client, ready to build (10.12.2026). **Clients:** Android (`khandaq-android-trifa`), iOS
(`khandaq-ios`), the desktop (`khandaq-desktop`: macOS, Windows, Linux). **PARITY:** a new row MED-24, linked from
MED-05 (voice notes) and MED-19 (circles, [VIDEO-MESSAGES.md](VIDEO-MESSAGES.md)). Nothing travels: no packet, no
file and no setting changes; each device decides alone what it plays.

| File | What it is |
|---|---|
| `tools/play-next/build_play_next_vectors.py` | the reference (Python, standard library) and the cases |
| `tools/play-next/play_next_vectors.json` | the vectors the clients' tests read; `python3 -I tools/play-next/build_play_next_vectors.py --check` checks them (run by `design/check.sh`) |

Where this document and the vectors disagree, the vectors win and the document gets fixed.

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, iOS under
`khandaq-ios/Antidote/`, the desktop under `khandaq-desktop/src/`. Line numbers are those of master `d935bb250`.

## 0. What the clients do today

No client has a queue or a next one: each plays what was tapped and stops.

| | Android | iOS | Desktop |
|---|---|---|---|
| The players | one `MediaPlayer` for the app plays voice notes and audio files, keyed by the file's path (`ChatVoicePlaybackManager.java:26-51`); one ExoPlayer for circles (`CirclePlayback.java:61-77`) | `ChatVoiceMessagePlayer.shared` (AVAudioPlayer) for voice notes and audio files, keyed by the message (`ChatVoiceMessagePlayer.swift:73-91`); `VideoCirclePlayer.shared` (AVQueuePlayer) for circles (`ChatCircleCell.swift:638-650`) | `AirVoicePlayer::instance()` for voice notes and audio files, keyed by the path (`widget/air/airmediaparts.cpp:496-500`); `AirCirclePlayer::instance()` for circles (`widget/air/aircircleplayer.cpp:52-56`) |
| A voice note ends | `OnCompletionListener`: back to 0, nothing else (`ChatVoicePlaybackManager.java:117-139`) | `audioPlayerDidFinishPlaying`: back to 0 (`ChatVoiceMessagePlayer.swift:344-355`) | a 200 ms tick sees the clock past the length: back to 0, the same `changed` signal as a pause or a stop (`airmediaparts.cpp:889-908`) |
| A seek by hand to the end | the same completion as a real end (`ChatVoicePlaybackManager.java:227-247`) | calls the same end method (`ChatVoiceMessagePlayer.swift:311-316`) | starts the note again from 0 (`airmediaparts.cpp:818-823`) |
| A circle ends with sound | `STATE_ENDED`: the played mark, back to rest, the muted autoplay may start again (`CirclePlayback.java:361-403`) | `DidPlayToEndTime`: `.ended`, the played mark (`ChatCircleCell.swift:731-733`, `:853-861`) | `playedToEnd`, the played mark (`aircircleplayer.cpp:400-415`) |
| The chat left | a voice note plays on, on purpose (`MessageListFragment.java:794-795`); circles stop (`MessageListActivity.java:1163`) | a voice note plays on, on purpose (`ChatGroupController.swift:1188-1189`); a circle stops (`ChatCircleCell.swift:230-245`) | a voice note plays on (`widget/form/genericchatform.cpp:1666-1678`); circles stop (`chatlog/chatwidget.cpp:2612-2615`) |
| Background, the screen locked | a voice note plays on | a voice note plays on (background `audio`, category `.playback`: `Antidote-Info.plist:165-171`, `ChatVoiceMessagePlayer.swift:212-220`) | the computer's lock: a voice note plays on |
| A call | nothing stops it | nothing stops it | a call with a person stops a voice note (`widget/form/chatform.cpp:1196-1198`); a group call does not |
| Another sound, the output gone | no audio focus is asked; circles turn ExoPlayer's off (`CirclePlayback.java:343-345`); no headphones rule | no interruption or route observer | a lost output is not seen: the clock runs on silently to the "end" |
| A recording starts | voice notes pause, and a circle with sound pauses where it stands (12.12.2026), a muted autoplay going on (`ChatVoiceSessionHelper.java:39-51`); a circle recording then stops every circle (`CircleRecorder.java:144`) | a voice recording pauses them; a circle recording does not; either pauses a circle with sound (`PlayNext.swift:210-216`) | both stop the voice notes (`widget/form/genericchatform.cpp:913`, `widget/form/genericchatformrecord.cpp:338`); a voice recording pauses a circle with sound (`genericchatform.cpp:914`, 12.12.2026), a circle recording stops every circle (`genericchatformrecord.cpp:339`) |
| Speed | one global value, 1, 1.25, 1.5, 2 (`VoicePlaybackSpeed.java:18-69`); circles at 1x | the same steps, kept per space (`UserDefaultsManager.swift:365-382`); circles at 1x | the same steps in the settings (`model/air/airplaybackspeed.h:38`); circles at 1x |
| Played marks | none for voice notes; a circle of theirs played with sound to its end (`CircleRows.java:154-174`) | the same (`ChatCircleCell.swift:866-905`) | the same (`model/air/airlocalstore.cpp:3128-3148`) |
| A voice note is | for the player, a path that contains `.file.m4a` or any `audio/*` type (`HelperFiletransfer.java:3260-3267`, `:3580-3588`) | a name or path that contains `.file.m4a` (`VoiceMessageHelper.swift:10-20`) | a name that ends in `.file.m4a`, any case (`model/air/airmedia.cpp:193-197`) |
| Not here | no player until the bytes are here (`HelperFiletransfer.java:3517-3540`) | Play off until the bytes are here (`ChatGenericFileCell.swift:485-503`) | a click accepts it and plays it once here (`chatlog/content/filetransferwidget.cpp:1843-1848`) |
| A screen reader | nothing is said at a start or an end | nothing is said | nothing is said; Qt 5 has no announcement event, toasts raise `QAccessible::Alert` (`widget/air/airoverlay.cpp:752-753`) |

## 1. Words

- **The chain:** what plays one after another, from a voice note or a circle the person started (a tap, a key, a
  screen reader's action) or resumed, to the last one that follows it by itself.
- **Chained kinds:** a **voice note** (a name ending in `.file.m4a` by the one rule of design/DESIGN.md "Files, voice
  and calls on the phone", `kind_of_name` of `tools/video-messages`) and a **circle** (`kind_of` there: its id a
  circle's tag, an `.mp4`, at most the cap). An audio file, a video that is not a circle, a photo, a file, a text and a
  service line are not.
- **Below:** later in the conversation's log, in the order the log shows (the newest at the end).
- **The conversation stays open:** on a phone, its screen is the one the app shows, the app in front and the screen
  on (a menu or a sheet over it does not count); on the desktop, it is the conversation open in its window and the
  window is not minimised or hidden (it may be behind another window: one listens on a computer while working in
  another). A call's screen over it, another chat, the list or the settings take it off.
- **Seen:** at least half of a row's height inside the visible part of the log, or half of the log's height for a row
  taller than it, measured as `DESIGN-chatlist-badges.md` §1 measures it (`is_seen`).
- **Its bytes:** **here** (whole on this device: ours always, even when its sending failed; theirs once downloaded),
  **coming** (theirs, fetched by the client by itself as `LARGE-FILES.md` §2 says, now or as soon as it can),
  **waiting** for a tap (Download, Accept or Show: under Never, off Wi-Fi under Wi-Fi only, over a limit, Khandaq
  Community, a hidden member's after Show) or **stopped** (its download stopped or failed: Download again).

## 2. When the next one is looked for

Only when the one that played **reached the end of its file by playing**, with the conversation open all the while
(`goes_on`, cases `ends`). Nothing follows:

| Case | What stopped it |
|---|---|
| e2 | Pause: the button, Space, a headset button |
| e3 | Stop: another one played by a tap, or Stop |
| e4, e5 | a seek by hand that left less than 400 ms (`hand-seek-tail-ms`): the end is the hand's (a seek that left 400 ms or more and then played to the end is the file's own end, e6 and e7) |
| e8 | the player failed (a decode error, a file that cannot be read, a piece that cannot be read part way) |
| e9 | a call, ours or theirs, with a person or a group, ringing or connected |
| e10 | another sound took the audio: an interruption of the system (iOS), a loss of audio focus (Android; a short duck is no loss) |
| e17 | the headphones or the output device went: nothing goes on aloud through the loudspeaker |
| e11, e16 | the conversation was left, whether that stopped it (a circle) or it played on behind (a voice note) |
| e12 | the app went to the background or the screen locked |
| e13 | a recording of a voice note or a circle started |
| e14 | the message that played was deleted |
| e15 | a search or Select took the log, or the files alone are shown |

Why: the person's hand, another sound or another screen means they turned away; only an end the file reaches itself
means they listened through. A seek to the very end is a way to skip it, not to hear it. The conversation must stay
open because a circle can only be seen there, and because no client shows a control on the lock screen or over another
screen that would stop a chain nobody sees (none uses the system's Now Playing).

Khandaq's own sounds (`SOUNDS.md`, `message_in` for a message that comes while it plays) are not another sound: they
take no audio focus from the player and end nothing.

A circle's muted autoplay (`VIDEO-MESSAGES.md` §5) loops and starts nothing; the preview of a recording neither.

## 3. Which one is next

The first voice note or circle below the one that ended, of either kind, ours and theirs alike (`next_step`, cases
`next`), found in the log as it stands at that moment, so one that came while the last one played counts (n1 to n5):

- **passed over:** every kind that is not chained (n5); **an audio file** (MED-06, n6): it is a document with its own
  player and speed, often long (a lecture, a recitation), not a spoken message of the conversation, and another
  messenger does not chain it either; **a video** that is not a circle (n7); **a message the log does not show**: a
  hidden member's (GRP-09, `DESIGN-group-mentions-hidden.md` §3.3, n8 and n16), one deleted since (n9);
- never one above (n11): the chain goes down the conversation, as it is read;
- the conversation's own log only: a group's topic its own (once `DESIGN-group-topics.md` lands); nothing of another
  chat;
- found in the stored conversation, not only in the rows the view holds (iOS and the desktop hold a window of the log):
  everything newer than a row on the screen is loaded already on every client, so this costs no loading;
- the one that ended gone from the log (deleted as it ended): the chain ends (n17).

Then by its bytes:

| Its bytes | What follows | Case |
|---|---|---|
| here | it plays (section 5) | n1 to n9, n15 |
| coming | the chain waits for it (section 4) | n12 |
| waiting for a tap, stopped | **the chain ends at it**: it stays as it is, nothing is fetched | n13, n14 |
| none below | the chain ends | n10 |

Why it ends rather than passes over one that waits: a later message played first would answer before the question; the
one that waits stands right there to be tapped. Why nothing is fetched: a tap on the first one is no tap on the others,
and the download choice (Never, Wi-Fi only, the computer's limit) and Khandaq Community's rule (a file of another member
only on a tap) are the person's, so the chain takes only what would come by itself anyway. Voice notes up to 4 MiB come
by themselves under every choice, so in practice only Khandaq Community, a circle under Never or off Wi-Fi, and a
stopped download end a chain this way.

## 4. Waiting for one that comes

A next one whose bytes are coming plays as soon as they are whole, if that is within `wait-ms`, 30 s, from the end of
the one before (`after_wait`, cases `wait`). The chain ends, and the next one stays as it is, when the 30 s pass
(w3, w4), when its download stops (w5), or when anything of section 2 comes first (the conversation left, a recording,
a call, w6 to w8; at the same moment the end wins). While it waits the next one shows what any download shows (its ring
or its bar); nothing else is added.

Why 30 s: a minute of voice is about 480 KB (64 kbit/s), which needs no more than 16 KB/s to come within it, a pace a
relayed connection keeps; and a sound must not start long after the person turned to something else.

## 5. How the next one plays

As a tap would play it, with nothing of its own:

- **a voice note** from where a tap would start it (the place a client keeps for a note left part way, else the start),
  at the speed of voice notes: the one value each client keeps (1x, 1.25x, 1.5x, 2x), so a change during the chain holds
  for the rest (`speeds`, the speed each one starts at, cases `speed`, s1, s2);
- **a circle** from the start, with sound, round, grown (280 on the phones, 320 on the desktop, at once with reduced
  motion), with its ring and the time left, at 1x (`circle-speed`: a circle has no speed in v1); the voice note after it
  plays at the voice notes' speed again (s3, s4). What a tap does to the muted autoplay it does too;
- the one that ended goes back to rest as today (Play, its length; a circle shrinks back);
- **played marks:** a circle of theirs played with sound to its end loses its unread dot, as after a tap (written by the
  player when it ends, not by a cell that may be gone by then). Voice notes have no played mark on any client, and the
  chain adds none (section 11).

## 6. The log follows only a person who follows

When the next one starts (`follow`, cases `follow`):

- if the one that ended was **seen** when it ended and the person is not scrolling the log at that moment (no finger on
  it, no fling, wheel or touchpad still moving it), the log moves the least that puts the next one whole in the visible
  part, its top at the top when it is taller (f2, f7, f9), taking a circle at the size it plays at; one already whole in
  view moves nothing (f1, f8);
- else the log stays where the person put it (f4, f5): a voice note plays where it stands, off the screen too, as the
  one before did; **a circle plays only when at least half of it is on the screen** (`VIDEO-MESSAGES.md` §5: it plays in
  its tile and stops when scrolled away), so a circle out of view ends the chain at it (f6, f11);
- the move is the platform's own scroll; with reduced motion it is a placement, with no motion (f3). The button down to
  the latest messages (MSG-25) shows and hides by its own rule.

Why: someone who watches the one that plays wants to see the next; someone who scrolled up to read must not be pulled
away from what they read.

## 7. A screen reader and the keyboard

- When the next one starts by itself, a screen reader says **Next voice message** or **Next video message** (Android
  `announceForAccessibility` or a live region; iOS an `.announcement` posted with `UIAccessibility.post`; the desktop
  the way its toasts reach a screen reader, `QAccessible::Alert`, with nothing shown). The first one, started by the
  person, says nothing new; the end says nothing.
- **The keyboard (the desktop):** no new key. When the keyboard focus is on the one that ended (its Play button, its
  wave, its speed button, or the circle), it moves to the next one's Play button or circle, so Space pauses what plays
  and ends the chain; anywhere else it stays. The arrows keep seeking the note that has the focus.
- Reduced motion: section 6, and a circle grows at once.

## 8. The end

After the last one nothing more plays and it rests as today. **No sound and no words** mark the end: another
messenger has none, and `SOUNDS.md` keeps a closed set of short sounds for messages and calls, with no tunes.

## 9. What each client changes

The work of step 2 of task 29, in each client's existing players (no second player):

- **Every client:** a chain owner per conversation that hears the players' ends with their reason (section 2), keeps how
  much was left after the last seek by hand, finds the next one (section 3) from the row of the one that ended (the
  players know a path or an id only), waits (section 4), plays it through the tap's own path (section 5), moves the log
  (section 6) and says it (section 7). The voice-note rule of section 1 (`.file.m4a` at the end), not "the voice player
  plays it": Android's player takes any `audio/*` and two clients test "contains".
- **Android:** a seek by hand to the end tells itself from the file's end (today one completion); audio focus taken
  (`AUDIOFOCUS_GAIN_TRANSIENT`) when a voice note or a circle with sound starts and given up when the chain ends, a loss
  of it pausing what plays and ending the chain; `ACTION_AUDIO_BECOMING_NOISY` the same; the chat's own sounds take no
  focus.
- **iOS:** a seek by hand to the end tells itself from the end; `AVAudioSession.interruptionNotification` and a route
  change with `oldDeviceUnavailable` end the chain (and pause what plays); a circle recording ends it; the played mark
  of a circle written by the player, not the cell.
- **The desktop:** the tick's end told from a pause, a stop and a piece that cannot be read (today one `changed`
  signal, and an unreadable piece ends the file); the sink's `invalidated` (the output gone) ends the chain instead of a
  silent clock; a group call ends it as a call with a person does; the focus moves (section 7).

## 10. Words

| What | English | Russian |
|---|---|---|
| spoken when a voice note starts by itself | Next voice message | Следующее голосовое сообщение |
| spoken when a circle starts by itself | Next video message | Следующее видеосообщение |

Every other language the app offers through the translation memory (`tools/app-languages/tm.py`), with the second
reading new sentences get (`APP-LANGUAGES.md` §6). "Video message" and "Voice message" keep the words the clients have.

## 11. Decisions (10.12.2026)

Taken for v1 where the owner's words do not settle it; the owner may change them.

| | Question | Decided | Other way |
|---|---|---|---|
| P1 | Which messages chain | voice notes and circles, ours and theirs, either after the other | theirs only; only those not heard yet |
| P2 | An audio file between | passed over, never played | played in the chain; or the chain ends at it |
| P3 | A next one waiting for a tap, or stopped | the chain ends at it; nothing fetched | fetched by the chain (as another messenger does), against the download choice |
| P4 | A next one whose bytes are coming | waited for up to 30 s | not waited for; waited for without a limit |
| P5 | The conversation left, the app in the background, the screen locked | nothing more starts (the one that plays goes on where it does today) | another messenger's way, which plays on behind with a player bar and lock-screen controls no client has |
| P6 | The log | follows only when the one that ended was seen, never while the person scrolls | always follows; never follows |
| P7 | A circle in the chain | with sound, grown, at 1x | at the voice notes' speed (a circle has no speed control in v1) |
| P8 | The end | no sound, no words | a short sound |
| P9 | A played mark for voice notes | none added (none of the clients has one); circles keep theirs | a mark of its own, with a chain of only those not heard yet (P1) |
| P10 | Another app's sound on Android | a voice note or a circle with sound takes transient audio focus and pauses on its loss, which ends the chain (section 9) | plays on over it as today, and a chain cannot tell |

The decisions were approved whole by the coordinator on 10.12.2026.

**Next step (v2, not now):** a small player over the log, and the system's Now Playing with controls on the lock
screen. With them the chain can go on after the person leaves the chat, the app goes to the background or the screen
locks, as in the common messengers: P5 then takes its other way, and the player and the lock screen are where it is
paused and stopped.

## 12. Tests every client adds

- The vectors whole, through the client's own code: `ends`, `next`, `wait`, `follow`, `speed`, by the tests the glue
  names (Android `PlayNextVectorsTest`, iOS `PlayNextVectorsTests`, the desktop `test/model/airplaynext_test.cpp`); the
  check names them once a client's test file is in the tree.
- On the client's own path: two voice notes and a circle in one chat: the next starts by itself; a pause, a seek to the
  end, leaving the chat, a call and a recording end the chain; the speed carries on; a circle plays with sound and its
  dot goes; a voice note above is never played; an audio file between is passed over; a circle off the screen ends the
  chain; the announcement is made.
- Red on the old code or on mutants, then green, with numbers; and a pass by hand (task 29, step 2).

## 13. Not in v1

A player bar over the log for a note that plays off the screen; lock-screen and Now Playing controls; a chain that goes
on behind the app or in another chat (these three are the next step, section 11); a played mark for voice notes; a speed
for circles; fetching a next one that waits for a tap.
