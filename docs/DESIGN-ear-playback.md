# Voice notes at the ear (v1)

Task 49 (the owner, 23.12.2026): a voice note, an audio file or a circle played in a chat always came out of the
loudspeaker, also with the phone at the ear. Raised to the ear, the sound should go on through the earpiece with the
screen off; taken from the ear, it should stop being heard.

**Status:** the rule for both phones (§1). Android has it (§2); iOS comes in its own change (§3). **Clients:** Android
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
`EarPlayback` is the phone it asks; everything runs on the main thread.

- **Hooks:** `PlaybackFocus.take` and its release (rule 1), `ChatVoiceSessionHelper.onVoiceRecordingStarting` (rule 8),
  and `onResume` and `onPause` of `MessageListActivity` and `GroupMessageListActivity` (rules 1 and 7).
- **Able to:** a proximity sensor, the screen lock `PROXIMITY_SCREEN_OFF_WAKE_LOCK`, and an earpiece (from Android 12
  among the communication devices, before it among the outputs). A phone without one of them changes nothing.
- **The sensor:** near is closer than 5 cm, or than the sensor's whole range when it is shorter, as the system reads it
  for its own screen in a call; a sensor that says only 0 or its range works the same way.
- **To the ear:** the audio mode `MODE_IN_COMMUNICATION`; from Android 12 the earpiece as the communication device
  (`setCommunicationDevice`), on Android 8 to 11 the speakerphone off, its state kept. A `MediaPlayer` takes its stream
  before it prepares, so the voice note gets a player made again for the voice call stream (the voice usage), prepared
  while the old one plays on, then the old one pauses and the new one goes on from its place
  (`seekTo(..., SEEK_CLOSEST)`) at the same speed; the old one is let go. A circle's ExoPlayer takes the voice usage
  where it is (`setAudioAttributes` without the focus; the player names a short gap). The system keeps an app's
  communication mode only while it plays with the voice usage, so both players take it. Then the screen lock.
- **Back:** the players for the media again, a paused voice note too (it stays paused, at its place); the earpiece
  given back (`clearCommunicationDevice`) or the speakerphone as it was; then `MODE_NORMAL`, which takes back only this
  app's request: a call of the phone keeps its own. The screen lock is let go with
  `RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY` while the phone is near (rules 5, 6, 7), and without it once the phone left the
  ear (rule 4). If the earpiece or a player cannot be had, everything stays on the loudspeaker until the phone is raised
  again.
- **The screen:** the lock turns the screen off near the ear without pausing the activity, so the chat stays on the
  screen for rule 1; the device does not sleep while it is near.
- **Volume:** at the ear the sound has the volume of a call, as the communication mode gives it.
- **Calls and sounds:** `KhandaqSounds.inCall` reads the audio mode, so a call (any) keeps the ear away (rule 2) and
  the communication mode of the ear keeps the sounds of new messages quiet (rule 3).

Tests: `EarStateTest` (the rule, with its times), `EarPlaybackTest` (Robolectric: the mode, the earpiece, the lock, the
players, Android 11's speakerphone, headphones, a phone without the sensor, the earpiece or the lock),
`CirclePlaybackTest` (a circle at the ear), `EarWiringTest` (the two conversations).

## 3. iOS

The rule of §1 with the means of iOS, in its own change:

- The earpiece needs the session `.playAndRecord` without `.defaultToSpeaker`, the output not overridden. The session
  is set so only while the microphone's permission is granted or denied: with no answer yet, a session for recording
  could make the system ask, and the app never asks for it to play a message, so the ear does not work then. A constant
  switches the ear off on iOS as a whole, for the case that a phone shows the microphone in use for such a session; it
  is on.
- The screen: proximity monitoring (`UIDevice.isProximityMonitoringEnabled`), on only while rule 1 holds, which turns
  the screen off near the ear by itself; not touched while a call has it.
- Back: the session's category, mode and options as they were.

## 4. Where the two phones differ

A sensor that says near as it starts being read (rule 2):

- **Android** keeps reading it: the ear comes after a far and then a near.
- **iOS** cannot read the sensor without turning the screen off near it, so it stops reading for that sound and leaves
  it on the loudspeaker; the next sound reads it again.

## 5. Not checked

Neither phone was used at the ear for this change: see "Not tested" in [PARITY.md](PARITY.md).
