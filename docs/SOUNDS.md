# Khandaq Sounds

Every Khandaq client plays the same small set of sounds, at the same moments. This file is the
contract for Android, iOS and the desktop. The sound files and how they are made are in
[`brand/sounds/`](../brand/sounds/README.md).

## The set

Chat sounds are water drops. Call sounds are telephone tones. Each one is short and quiet, and there
are no bells and no tunes: many of our users avoid bells and music, and a drop or a telephone tone
suits everyone.

| Sound | Plays when | Length | Loudness |
|---|---|---|---|
| `message_in` | A message arrives in the chat that is open on screen | 0.19 s | -26 LUFS |
| `message_out` | You send a message | 0.29 s | -26 LUFS |
| `notification` | A message arrives in any other chat, or while the app is in the background | 0.60 s | -20 LUFS |
| `call_incoming` | An incoming call rings (desktop; iOS when CallKit does not ring) | 3 s loop | -16 LUFS |
| `call_waiting` | An incoming call rings while you are already in a call | 4 s loop | -28 LUFS |
| `call_outgoing` | Your call rings on the other side (ringback, 425 Hz 0.8 s on, 3.2 s off) | 4 s loop | -24 LUFS |
| `call_connected` | A call connects | 0.40 s | -24 LUFS |
| `call_ended` | A call ends | 0.40 s | -24 LUFS |

Loudness is the highest momentary loudness (EBU R128, 400 ms), so the chat drops sit 6 dB under the
notification and the ringtone is the loudest. Clients play the files at full scale and never boost
them; the system volume does the rest.

## Rules

1. **`message_in`.** A message from someone else arrives in the chat that is open and visible: the app
   is in the foreground (on the desktop, its window is active) and the chat is not muted. Never for:
   - our own messages, including those our other devices send and those that come back from a
     relay or a history sync;
   - messages fetched as history or backlog: a group's history sync, a relay's backlog, or the
     messages a contact had queued while we were offline. Only a message that arrives as new plays;
   - system lines (joined, left, renamed), edits, reactions and deletions.
2. **`message_out`.** You send a message from this device: text, a photo or file, a voice message, a
   location, or a forward. It plays once per send action, when the message is queued, not when it is
   delivered. Retries and resends are silent. Forwarding many messages at once plays one sound.
3. **`notification`.** A message that passes rule 1's filters arrives anywhere else: in a chat that is
   not open, or while the app is in the background. It plays instead of `message_in`, never with it.
   - On Android and iOS in the background it is the notification's own sound (Android: the
     notification channel's sound; iOS: `UNNotificationSound` of the local notification, or the
     notification service extension's content for a push), so Do Not Disturb, Focus and the
     system's per-app settings apply.
   - In the foreground it plays once, with whatever shows the message (the system notification or an
     in-app banner), never twice.
   - On the desktop it plays with the notification while the window is inactive or another chat is
     open.
4. **Bursts.** At most one chat sound (`message_in` or `notification`) plays per 1.5 s, across all
   chats. A burst of messages after a reconnect plays one sound. `message_out` is not throttled: each
   send is a deliberate action.
5. **Calls.**
   - `call_incoming` loops while an incoming call rings. Android always rings with the phone's own
     ringtone, as other messengers do there, and never plays `call_incoming`. On iOS, CallKit rings
     with the system ringtone; Khandaq plays `call_incoming` only where it rings without CallKit.
   - `call_waiting` loops instead of `call_incoming` when a call is already active.
   - `call_outgoing` loops from the moment our call rings on the other side until it is answered,
     declined, cancelled or fails.
   - `call_connected` plays once when a call connects, on both sides.
   - `call_ended` plays once when a connected call ends (either side hangs up), and when our
     outgoing call is declined, cancelled or fails. It does not play for an incoming call that we
     missed or declined.
   - A ringing or ringback loop stops at once when its state ends, on every path: answer, decline,
     hang-up, failure, or the call screen closing. Going to the background does not stop a call's
     tones while the call goes on.
6. **Silence.**
   - During a call no chat sound plays: `message_in`, `message_out` and `notification` stay silent.
     Notifications still show, without sound.
   - **Android:** chat sounds play with `AudioAttributes` `USAGE_ASSISTANCE_SONIFICATION` and
     `CONTENT_TYPE_SONIFICATION`, and only when the ringer mode is normal and Do Not Disturb is off
     (interruption filter `ALL`). Call tones use `USAGE_VOICE_COMMUNICATION_SIGNALLING`, so they
     follow the call's route and volume.
   - **iOS:** chat sounds are system sounds (`AudioServicesPlaySystemSound`). They respect the
     Ring/Silent switch, play at ringer volume and mix with other audio. Call tones play in the
     call's audio session.
   - **Desktop:** chat and notification sounds keep obeying the existing settings "Play sound"
     (`notifySound`) and "Play sound while Busy" (`busySound`). Call tones always play, on the call
     output device.
7. **Settings.**
   - One new switch, **Sounds in chat**, on by default. It controls `message_in` and `message_out`
     only.
   - The notification sound stays where it is today: the system's notification settings on mobile,
     and "Play sound" on the desktop.
   - **Android:** `notification` becomes the default sound of the message channels. Someone who
     picked another sound in the app's notification-sound picker keeps it, and the picker lists
     "Khandaq" first. A channel's sound cannot change after it is created, so this needs new
     channel ids. Their importance and vibration are carried over from the old channels, which are
     then deleted.
8. **Strings.** The switch is "Sounds in chat", with the note "A sound when you send or receive a
   message in an open chat". In Russian: «Звуки в чате», «Звук при отправке и получении сообщения в
   открытом чате». Arabic and Chinese (zh-CN) get the same text, translated, where the platform has
   those languages.

## Files on each platform

`python3 scripts/build-sounds.py export <platform>` writes a platform's copies from the masters, named
`khandaq_<sound>` with the platform's suffix. The masters are 48 kHz mono 16-bit, and every copy keeps
that format.

| Platform | Folder | Format | Sounds |
|---|---|---|---|
| Android | `khandaq-android-trifa/android-refimpl-app/app/src/main/res/raw/` | WAV | all but `call_incoming` and `call_waiting` (Android turns away a second call while one rings or goes on) |
| iOS | `khandaq-ios/Antidote/Sounds/` | CAF, 16-bit PCM (valid for system sounds and notifications) | all |
| Desktop | `khandaq-desktop/audio/resources/` | raw s16le, as `audio/resources/format.md` says | all |

Loops are whole cycles, silence included, so a player loops the file as it is, with no gap of its own.

## Tests

- Each client keeps the decision "which sound, if any, plays now" in one pure function of its inputs:
  the event, whether it is our own message, backlog or a system line, whether the chat is open and
  visible, app state, muted, in a call, the ringer and Do Not Disturb state, the setting, and the
  time of the last chat sound. Unit tests cover every rule above.
- `python3 scripts/build-sounds.py verify` checks the masters' format, length, loudness, true peak and
  silent edges.
