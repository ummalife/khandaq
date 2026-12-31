# Voice notes at the ear (v1)

Task 49 (the owner, 23.12.2026): a voice note, an audio file or a circle played in a chat always came out of the
loudspeaker, also with the phone at the ear. Raised to the ear, the sound should go on through the earpiece with the
screen off; taken from the ear, it should stop being heard.

**Status:** the rule for both phones (§1). Android has it (§2), iOS too (§3). **Clients:** Android
(`khandaq-android-trifa`), iOS (`khandaq-ios`). The desktop (macOS, Windows, Linux) has no earpiece and no proximity
sensor: `n/a`. **PARITY:** a new row MED-30. Nothing travels: no packet, no setting.

Paths below are short: Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, iOS under
`khandaq-ios/Antidote/`.

## 0. Before

| | Android | iOS |
|---|---|---|
| A voice note, an audio file of a chat | `ChatVoicePlaybackManager`: a `MediaPlayer` in the media stream | `ChatVoiceMessagePlayer`: the session `.playback`, the loudspeaker |
| A circle with sound | `CirclePlayback`: an ExoPlayer with the media usage | `VideoCirclePlayer` in `ChatCircleCell`: the same session |
| The proximity sensor | only in a call (`CallingActivity`) | only in a call (`CallBaseController`) |

## 1. The rule

1. **Watched:** while a voice note, an audio file of a chat or a circle plays with sound in a chat with a person or a
   group, and that chat is on the screen, the proximity sensor is read. "Plays" runs from the moment the audio focus is
   taken to its release: a chain that waits between two messages ([PLAY-NEXT.md](PLAY-NEXT.md)) still plays. A voice
   note from one chat that plays on in another chat on the screen counts there. Nothing is read while nothing plays,
   while no chat is on the screen, or in the gallery of a chat, the full-screen viewer, a call or a recording.
2. **To the ear:** the sensor says near, no output outside the phone is connected (wired or USB headphones, Bluetooth,
   a hearing aid, HDMI, a dock and the like) and no call holds the audio (ours, the phone's, or another app's voice
   call): the sound goes on through the earpiece from the same place and at the same speed, without starting again, and
   the screen goes off. A near that is there as the sensor starts being read (within its first 300 ms) is a finger, a
   case or a pocket, not the ear: the two phones differ here (§4).
3. **At the ear:** the next voice note or circle of a chain plays in the earpiece too. The sounds of new messages keep
   quiet, as in a call ([SOUNDS.md](SOUNDS.md)).
4. **Away:** a far that lasts 250 ms pauses what plays and ends the chain, then the sound goes back to the loudspeaker
   and the screen comes on. A shorter far is nothing (the hand moved). A private message never turns loud by itself:
   play goes on through the loudspeaker from where it paused, by a tap.
5. **The end at the ear** (nothing plays any more and no chain waits): the sound goes back, and the screen stays off
   until the phone leaves the ear, as after a call.
6. **Headphones or Bluetooth that come at the ear:** the sound goes to them without a pause; the screen stays off until
   the phone leaves the ear.
7. **The chat leaves the screen at the ear** (the power key, another screen over it): what plays pauses, then the sound
   goes back.
8. **A recording that starts** (a voice note or a circle): it pauses what plays as before, and the ear goes at once,
   before the recording sets up its audio.
9. **Unchanged:** calls, recording a voice note or a circle, the full-screen viewer, the gallery of a chat (it stays on
   the loudspeaker), anything with headphones. No setting.
10. **After:** the audio mode or session, the output and the screen are as they were before the ear.

## 2. Android

`EarState` decides, with nothing of Android in it (`EarStateTest` gives it a clock and a phone of its own).
`EarPlayback` is the phone it asks. Both run on the main thread; what the ear asks of the audio runs on a thread of its
own (below).

- **Hooks:** `PlaybackFocus.take` and its release (rule 1), `ChatVoiceSessionHelper.onVoiceRecordingStarting` (rule 8),
  and `onResume` and `onPause` of `MessageListActivity` and `GroupMessageListActivity` (rules 1 and 7).
- **Able to:** a proximity sensor, the screen lock `PROXIMITY_SCREEN_OFF_WAKE_LOCK`, and an earpiece (from Android 12
  among the communication devices, before it among the outputs). A phone without one of them changes nothing.
- **The sensor:** near is closer than 5 cm, or than the sensor's whole range when it is shorter, as the system reads it
  for its own screen in a call; a sensor that says only 0 or its range works the same way. A sensor that says its
  reading again and again, not only when it changes (some phones' do, about five times a second), says one far: the
  250 ms of rule 4 run from its first reading, and only a near ends them.
- **To the ear:** the audio mode `MODE_IN_COMMUNICATION`; from Android 12 the earpiece as the communication device
  (`setCommunicationDevice`), on Android 8 to 11 the speakerphone off, its state kept. A `MediaPlayer` takes its stream
  before it prepares, so the voice note gets a player made again for the voice call stream (the voice usage), prepared
  while the old one plays on, then the old one pauses and the new one goes on from its place
  (`seekTo(..., SEEK_CLOSEST)`) at the same speed; the old one is let go. A circle's ExoPlayer takes the voice usage
  where it is (`setAudioAttributes` without the focus; the player names a short gap). The system keeps an app's
  communication mode only while it plays with the voice usage, so both players take it. Then the screen lock.
- **Back:** the earpiece given back (`clearCommunicationDevice`) or the speakerphone as it was; then `MODE_NORMAL`,
  which takes back only this app's request: a call of the phone keeps its own; then the players for the media again, a
  paused voice note too (it stays paused, at its place). The screen lock is let go with
  `RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY` while the phone is near (rules 5, 6, 7), and without it once the phone left the
  ear (rule 4). If the earpiece or a player cannot be had, everything stays on the loudspeaker until the phone is raised
  again.
- **The audio's thread:** the mode, the device and the speakerphone are asked on a thread of their own
  (`khandaq-ear-audio`), one ask after the other in the order asked, and the main thread does not wait for them (a
  phone's audio takes about a fifth of a second for `MODE_NORMAL`). To the ear, the players and the screen lock follow
  once the audio is there; back, the screen lock goes at once and the players once the audio is back. Each ask is
  numbered on the main thread, and only the last one's answer counts there: a route that the phone left before it was
  done brings nothing, and the unroute that follows it is still asked. A route that the audio refuses, or that a call of
  the app's own came during, leaves the sound on the loudspeaker (`EarState.earRefused`): that call keeps the mode and
  the device it found, and its end puts them back.
- **What waits for the audio:** a recording that starts (rule 8) and a call or a group's voice chat of the app's own,
  where it sets its audio (`HelperGeneric.set_calling_audio_mode`, `set_audio_to_loudspeaker`, `set_audio_to_ear`,
  `set_audio_to_headset`), wait for what the ear asked of the audio first, at most a second, with a line in the log
  when they waited (`EarPlayback.awaitAudio`). They wait for the audio's thread only, not for what it tells the main
  thread after; on that thread itself nothing waits.
- **The players' threads:** each voice note's `MediaPlayer` is made on a thread of its own and tells its events there
  (its end, an error, a seek done), so that what it is told as the route changes waits on nothing on the main thread;
  what it tells is done on the main thread, as before. The thread ends as its player is let go. When the thread has
  not made its player within half a second, one is made where it was asked for, as before, with a line in the log, and
  the late one is let go on its thread.
- **The screen:** the lock turns the screen off near the ear without pausing the activity, so the chat stays on the
  screen for rule 1; the device does not sleep while it is near.
- **Volume:** at the ear the sound has the volume of a call, as the communication mode gives it.
- **Calls and sounds:** `KhandaqSounds.inCall` reads the audio mode, so a call (any) keeps the ear away (rule 2) and
  the communication mode of the ear keeps the sounds of new messages quiet (rule 3). Once the ear's route is done, the
  mode is the ear's own, so only a call of the app's own (`KhandaqSounds.ourCall`) keeps the ear away then.

Tests: `EarStateTest` (the rule, with its times), `EarPlaybackTest` (Robolectric: the mode, the earpiece, the lock, the
players, Android 11's speakerphone, headphones, a phone without the sensor, the earpiece or the lock),
`EarAudioThreadTest` (the audio's thread: the order of the asks, the last answer, what waits for it, a call that comes
meanwhile), `VoicePlayerThreadsTest` (the players' threads), `CirclePlaybackTest` (a circle at the ear),
`EarWiringTest` (the two conversations).

## 3. iOS

`EarPlayback` decides and asks a phone (`EarPhone`): the app's is `IPhoneEar`; the tests give one of their own with a
clock, so that no test turns the sensor on or sets up a session that records. Everything runs on the main queue.

- **Hooks:** the voice notes' player (its notification of every change, and the session it plays in), the circle with
  sound (`VideoCirclePlayer`: it plays, pauses and stops, and the session it plays in), a chain that waits
  (`PlayNextChain`), `PlayNext.recordingStarts` (rule 8), `viewDidAppear` and `viewWillDisappear` of
  `ChatPrivateController` and `ChatGroupController`, and the app going to the background (rules 1 and 7).
- **Plays:** a voice note or an audio file plays, a circle plays with sound, or a chain waits for the next one.
  Silence counts after 300 ms, within which the next one of a chain starts.
- **Able to:** proximity monitoring that turns on, only the phone's own loudspeaker or earpiece in the route, no call
  (ours or the phone's), and the microphone's permission granted or denied. With no answer yet a session for recording
  could make the system ask, and the app never asks for it to play a message, so the ear does not work then. A
  constant (`EarPlayback.onIOS`) switches the ear off on iOS as a whole, for the case that a phone shows the
  microphone in use for such a session; it is on.
- **The screen:** proximity monitoring (`UIDevice.isProximityMonitoringEnabled`), on only while rule 1 holds, turns the
  screen off near the ear by itself; it is left alone while a call of ours has it. At the ear the idle timer is off, so
  that the phone does not lock by itself, and as it was after.
- **To the ear:** the session `.playAndRecord` with `.allowBluetoothA2DP` and without `.defaultToSpeaker`, the mode
  `.default`, the output not overridden, active; the players go on in it from where they are. What starts at the ear
  (the next one of a chain) plays in that session.
- **Back:** what plays pauses first (rules 4 and 7), the way it pauses when headphones go
  (`PlayNext.observeAudioTakenAway`), then the session's category, options and mode are as before the ear (left alone
  when a call of ours set the session up meanwhile), and the session goes once nothing plays, as before.
- **Sounds:** `AlertAudioPlayer.play` plays no chat sound at the ear (rule 3).

Tests: `EarPlaybackStateTests` (the rule, with its times), `EarPlaybackSessionTests` (the session of the ear and the
one after it), `EarPlaybackPlayersTests` (the two conversations, a voice note, a circle, a chain, a recording, the
chat sounds).

## 4. Where the two phones differ

A sensor that says near as it starts being read (rule 2):

- **Android** keeps reading it: the ear comes after a far and then a near.
- **iOS** cannot read the sensor without turning the screen off near it, so it stops reading for that sound and leaves
  it on the loudspeaker; the next sound reads it again.

## 5. Not checked

Neither phone was used at the ear for this change: see "Not tested" in [PARITY.md](PARITY.md).
