# Khandaq Sounds

Every Khandaq client plays the same small set of sounds, at the same moments. This file is the
contract for Android, iOS and the desktop. The sound files and how they are made are in
[`brand/sounds/`](../brand/sounds/README.md).

Version 2 (30.11.2026) adds sound sets to pick from, a chat's own sound, muting a chat for a time or
for good, and vibration: rules 9 to 16. Rules 1 to 8 stand as they were.

## The sounds

Chat sounds are water drops by default; the person can pick another set (rule 9). Call sounds are
telephone tones, the same in every set. Each one is short and quiet, and there are no bells and no
tunes: many of our users avoid bells and music, and a drop or a telephone tone suits everyone. The
lengths below are the Drops set's; the other sets' are under "Sound sets".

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
   - A text a push told of (PUSH_PREVIEWS.md, "A text's preview in its chat"), on Android and
     iOS: where the push showed nothing (Android: its chat open on screen; iOS: the app in front),
     its row sounds once as it goes in, by rules 1 and 3, as the message would; the message that
     takes the row plays nothing.
   - On the desktop it plays with the notification while the window is inactive or another chat is
     open. On Windows the toast is shown with `-silent` (SnoreToast, snore's hint "silent";
     inbox #85), so only the app's own sound plays, once.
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

## Sound sets

Each set gives the three chat sounds: `message_in`, `message_out` and `notification`. The call sounds
are the same in every set. A set id is lowercase letters; it names the files and is what clients store.

| Id | English | Russian | Arabic | Chinese (zh-CN) | `message_in` | `message_out` | `notification` |
|---|---|---|---|---|---|---|---|
| `drops` (default) | Drops | Капли | قطرات | 水滴 | a water drop | a drop that rises | two drops in a small room |
| `clicks` | Clicks | Щелчки | نقرات | 咔嗒 | a small plastic click | a light switch-like click | a double click |
| `wood` | Wood | Дерево | خشب | 木头 | a book set down on a wooden table | a chop into wood | knock-knock |
| `paper` | Paper | Бумага | ورق | 纸张 | a page flicked | a sheet swept away | a flick running into riffling pages |
| `bubbles` | Bubbles | Пузырьки | فقاعات | 气泡 | a bubble's pop | a longer pop going up | two pops in a small room |

| Set | `message_in` | `message_out` | `notification` |
|---|---|---|---|
| `drops` | 0.193 s | 0.288 s | 0.600 s |
| `clicks` | 0.120 s | 0.140 s | 0.450 s |
| `wood` | 0.180 s | 0.200 s | 0.550 s |
| `paper` | 0.200 s | 0.320 s | 0.500 s |
| `bubbles` | 0.140 s | 0.200 s | 0.450 s |

Every set keeps the loudness of the table above (`message_in` and `message_out` -26 LUFS,
`notification` -20 LUFS, highest momentary loudness), true peak at or under -1 dBTP and silent edges,
so switching sets never makes Khandaq louder or quieter. No chat sound is longer than these limits:
`message_in` 0.25 s, `message_out` 0.35 s, `notification` 0.60 s. A new set has no bell and no tune:
nothing that rings on with clean harmonics, and no held notes one after another. Glass is checked on
its spectrum: a long ring with clean harmonics is a bell and stays out. Sources are CC0 or synthesized
here, never CC-BY-SA or a license we cannot name.

## Rules, version 2

9. **Sound set.**
   - Settings get a section **Sounds** with three rows: **Sound set**, the switch **Sounds in chat**
     (rule 7; it moves here and keeps its stored key) and, on Android, **Vibration** (rule 12).
   - **Sound set** opens the list of sets above, in that order, the chosen one marked. Tapping a set
     picks it and plays its `notification` once; tapping the chosen set plays it again. Leaving the
     screen stops a preview that still plays. A preview plays as the notification would: Android with
     `USAGE_NOTIFICATION` (the notification volume), iOS as a system sound (the Ring/Silent switch
     applies), the desktop on the notification output device. It plays even when "Sounds in chat" is
     off, since the person asked for it.
   - The set gives all three chat sounds: `message_in` and `message_out` in chats, and `notification`
     wherever rule 3 plays it, including the system notification's sound. Rules 1 to 8 decide when a
     sound plays; the set decides which file.
   - The default is `drops`. The choice is per device, stored as the set id: Android in the app's
     preferences under `khandaq_sound_set`, iOS in `UserDefaults` under `user-info/sound-set` and in
     the push extension's shared record (rule 14), the desktop in the settings under `soundSet`
     (group General). An id the client does not know (a set a newer version added) counts as `drops`.
10. **A chat's own sound.**
    - "Choose sound" in a chat's menu (rule 11) opens a list: **Default** (with the set's name, "Default
      (Drops)"), then each set by name, then **No sound**. Tapping a row picks it and plays it, as in
      rule 9.
    - A set picked here gives this chat's `notification` only. `message_in` and `message_out` stay with
      the global set.
    - **No sound** is the same as "Turn off sound" (rule 11): the chat's notifications show without
      sound and without vibration, and `message_in` does not play in it either.
    - It is stored with the chat, on this device only, as a string: `""` for Default, a set id, `none`
      for No sound, or `vibrate` for Vibrate only (rule 12). It is never sent to anyone. Deleting the
      chat deletes it.
11. **Muting a chat.**
    - A chat's menu (the chat list's context menu and the chat's header menu) and its dossier hold
      **Mute notifications**, with: "Choose sound" (rule 10); "Turn off sound" (or "Turn on sound"
      while it is off); "Vibrate only" (Android, rule 12); for 1 hour, 8 hours, 12 hours, 1 day, 3 days;
      "Until a date and time"; "Forever". A muted chat shows "Unmute" first, then the same items. The
      dossier's switch "Mute" becomes the row **Notifications**, whose value says how things stand:
      "On", "Sound off", "Vibrate only", "Muted until 18:30" or "Muted".
    - Muting is stored with the chat as `muted_until`, a Unix time in seconds: `0` is not muted, and
      `2147483647` (`FOREVER`, the largest 32-bit value) and anything above it is muted for good. The
      fixed times set `now + 3600`, `+ 28800`, `+ 43200`, `+ 86400`, `+ 259200`. "Until a date and time"
      opens the platform's date and time picker; a time not later than now is refused with "Pick a time
      later than now", and a time more than a year ahead counts as Forever. Unmute sets `0`.
    - A chat is muted at `now` when `now < muted_until`. Nothing runs when a time runs out: every
      decision reads the field with the clock of the moment, so the chat is heard again on its own.
      Screens that show the state (the chat list's muted icon, the dossier row) refresh at the earliest
      `muted_until` still ahead while they are open, and on returning to the app.
    - A muted chat: no system notification, no in-app banner, no sound, no vibration, no `message_in`.
      Its unread count still grows and shows in the chat list. The app icon badge and the desktop's
      taskbar count leave muted chats out, as they leave out muted groups today. A muted chat does not
      count for rule 4's burst clock.
    - A mention of you in a muted group still notifies, as today, whether it is muted for a time or for
      good; in Khandaq Community it does not (`KhandaqCommunity.mentionBreaksMute`).
    - It works the same in contacts' chats, groups and conferences. A member's mute inside a group
      (`GroupPeerDB.notification_silent`, `OCTGroupPeer.peerNotificationsSilent`) stays as it is: a
      switch, for good.
    - **Today's mute.** The switch "Mute" ("Без звука" in Russian) turned all notifications off for
      good; it is `muted_until = FOREVER`. On the first start of version 2 each client turns the old
      field into the new one once: `FriendList`, `GroupDB` and `ConferenceDB.notification_silent` on
      Android, `AirLocalStore.Contact.muted` and `OCTChat.groupNotificationsSilent` on iOS,
      `Air::LocalStore` `muted` on the desktop. Afterwards the old field is still written, as
      `muted_until >= FOREVER`, so a downgrade and the paths that only know "muted for good" keep
      working: wake sets for group pushes leave out chats muted for good only (a chat muted for a time
      stays in them, and the device holds its push back on Android and makes it passive on iOS, rules
      13 and 14), because the relay must not learn our mute times.
    - **Khandaq Community.** `restoreSound` (Android `KhandaqCommunity.restoreSoundOnce`, iOS
      `KhandaqCommunity.restoreSound`, desktop `Air::Community::restoreSound`) still runs once per
      profile and lifts only a mute for good (`muted_until >= FOREVER`), the kind the auto-join of 0.2.57
      to 0.2.59 left. It never lifts a mute for a time: only the person sets one. It runs before the
      conversion above on the same start, and both are idempotent. The profile's remembered choice for
      a rejoined Community row (`keptMuted`, `noteSoundChoice`) keeps the chat's `muted_until` value in
      place of the old switch, and a value that has run out applies nothing.
12. **Vibration.**
    - Android: **Vibration** in Sounds, with "Always" (the default, as the channels vibrate today),
      "Only in silent mode" (the ringer is set to vibrate; fully silent, Android itself does not
      vibrate) and "Never". It is stored under the new key `khandaq_vibration` as `always`, `silent`
      or `never`. On the first start it takes the old
      boolean `notifications_new_message_vibrate` (`false` gives `never`, `true` or none gives
      `always`), which stays a boolean for older code and a downgrade.
    - Android: "Vibrate only" in a chat's menu gives that chat's notifications no sound and a vibration,
      whatever the global row says: the chat's own choice wins.
    - iOS: no vibration row and no "Vibrate only". An app cannot set the vibration of a notification
      there; Settings, Sounds and Haptics decides, as the system allows.
    - Desktop: no vibration.
13. **Android.**
    - A channel's sound and vibration are fixed when it is made, so each variant gets its own channel:
      one per set and vibration (`khandaq_msg_<set>_vibrate_<n>` and `khandaq_msg_<set>_still_<n>`), made
      when first needed. With "Only in silent mode" both of the set's variants exist, and each
      notification picks one by the ringer mode at that moment.
    - `<n>` is a serial number from the preference `khandaq_channel_serial`, raised for every channel
      the app makes and never reused. Android keeps a deleted channel's settings and gives them back to
      a channel made again with the same id, so an id must never come back.
    - The Drops channels of version 1 (`khandaq_msg_sound_vibrate_v3`, `khandaq_msg_sound_v3`) keep
      their ids until the first change, so an update alone remakes no channel.
    - Changing the set or the vibration makes the new variant's channel and deletes the old one. The
      new channel takes the old one's importance, lock-screen visibility and badge, as
      `create_replacing_channel` does since 0.2.88 (commit `3d0e5698`). A set change also takes the
      old channel's vibration (the person may have changed it in the phone's settings); a vibration
      change keeps the sound.
    - A sound the person picked in the phone's settings for the current channel (its sound is not a
      Khandaq file) is carried to the next channel by a vibration change. The Sound set list then
      shows it first, marked, as "Set in phone settings: <name>"; picking a set replaces it, since that
      is the newer choice. A sound saved by the old in-app picker (`notifications_new_message_ringtone`)
      counts the same way.
    - A chat gets its own channel only while it has its own set (rule 10):
      `khandaq_chat_<key>_<set>_<vibrate|still>_<n>`, where `<key>` is the first 8 hex digits of the
      SHA-256 of the chat's key, named after the chat and renamed with it. It is deleted when the chat
      goes back to Default, changes variant (a new id) or is deleted. `none` posts to
      `khandaq_msg_silent_v2` and `vibrate` to `khandaq_msg_vibrate_v2`, the channels that exist for
      those today.
    - The friend request channel follows the global set the same way
      (`khandaq_requests_<set>_<vibrate|still>_<n>`). FCM's fallback channel `khandaq_fcm_wake_v2` keeps
      Drops: the manifest names it and cannot follow a setting.
    - Muting for a time is not a channel: it is the chat's field, read when a notification is about to
      be posted, in the app and in `PushPreviewReceiver`. The push preview store
      (`khandaq_push_preview_muted`) keeps each muted chat with its `muted_until` in place of a plain
      list, so a push for a chat muted for a time is held back until the time passes.
    - Wherever the app plays the notification sound itself (`play_message_sound_only`), it plays the
      file the decision names (see Tests), not a fixed `khandaq_notification`.
14. **iOS.**
    - A local notification's sound (`soundName` today) is the file of the decision: the chat's own set,
      else the global set; none when the chat's sound is `none`. A muted chat gets no local
      notification, as today (`shouldEnqueueMessage`).
    - The push extension (`pushextension`, `PushSound.sound(for:)`) names the same file. It cannot read
      the app's `UserDefaults` and has no App Group, so the app writes the global set id, and every chat
      whose sound or `muted_until` is not the default, into the record the two already share in the
      keychain (`PushPreviewStore`, service `org.khandaq.push.preview`), keyed as the preview keys its
      chats. When the extension cannot tell the chat (no preview), it uses the global set.
    - A push for a muted chat cannot be dropped: an extension may change a notification but not
      withdraw it without Apple's filtering entitlement, which we do not have. It is delivered with no
      sound and `interruptionLevel = .passive` (iOS 15, our minimum): no banner, no sound, the screen
      stays dark, and it waits in Notification Center. Another messenger shows no banner for a muted chat, and
      this is the nearest an extension gets. The app removes such notifications when it next runs.
      Chats muted for good get no push at all (wake sets, rule 11).
    - The sound files today are only in the app target's resources, and the extension finds
      `khandaq_notification.caf` by name in the app's bundle. Every set's `notification` also goes into
      the extension target's resources, so the sound is found whichever bundle the system looks in.
15. **Desktop.**
    - `IAudioSink::getSound` takes the set: `:/audio/khandaq_<sound>.s16le.pcm` for Drops and the calls,
      `:/audio/khandaq_<set>_<sound>.s16le.pcm` for the other sets. The settings' test sound plays the
      chosen set's `notification`.
    - A muted chat: no sound, no popup notification, no band and no taskbar alert; its unread count
      stays. "Turn off sound": the popup shows, silently. The mute menu (rule 11) is added to the
      context menus of the friend and group lists, which have none today, and to the chat's header.
    - The dossiers of a contact and of a group hold **Mute notifications**, which opens the same menu,
      and under it the value of the dossier's row of rule 11 ("On", "Sound off", "Muted until 18:30",
      "Muted"), which changes by itself when a mute for a time ends (10.12.2026: a group's dossier had a
      switch that muted for good).
    - `Air::LocalStore` keeps `mutedUntil` and `sound` per chat, keyed as `muted` is.
16. **Strings.** Without long dashes, without "100%" and without the one-character ellipsis (the
    redesign's banned glyphs). `<set>`, `<time>` and `<name>` are filled in. The time is the clock time
    for today and a date with the time otherwise, in the person's locale.

    | Where | English | Russian | Arabic | Chinese (zh-CN) |
    |---|---|---|---|---|
    | Section | Sounds | Звуки | الأصوات | 声音 |
    | Row, list title | Sound set | Набор звуков | مجموعة الأصوات | 提示音方案 |
    | Note under the list | Tap a set to hear its notification | Нажмите на набор, чтобы услышать его уведомление | اضغط على مجموعة لسماع صوت إشعارها | 点按方案即可试听通知音 |
    | Phone's sound row | Set in phone settings: <name> | Из настроек телефона: <name> | من إعدادات الهاتف: <name> | 手机设置中的提示音：<name> |
    | Vibration row | Vibration | Вибрация | الاهتزاز | 振动 |
    | Vibration choices | Always / Only in silent mode / Never | Всегда / Только в беззвучном режиме / Никогда | دائمًا / في الوضع الصامت فقط / أبدًا | 始终 / 仅在静音模式下 / 从不 |
    | Chat menu | Mute notifications | Выключить уведомления | كتم الإشعارات | 关闭通知 |
    | | Unmute | Включить уведомления | إلغاء كتم الإشعارات | 开启通知 |
    | | Choose sound | Выбрать звук | اختيار الصوت | 选择提示音 |
    | | Turn off sound | Выключить звук | إيقاف الصوت | 关闭声音 |
    | | Turn on sound | Включить звук | تشغيل الصوت | 开启声音 |
    | | Vibrate only | Только вибрация | الاهتزاز فقط | 仅振动 |
    | | For 1 hour | На 1 час | لمدة ساعة واحدة | 1 小时 |
    | | For 8 hours | На 8 часов | لمدة 8 ساعات | 8 小时 |
    | | For 12 hours | На 12 часов | لمدة 12 ساعة | 12 小时 |
    | | For 1 day | На 1 день | لمدة يوم واحد | 1 天 |
    | | For 3 days | На 3 дня | لمدة 3 أيام | 3 天 |
    | | Until a date and time | До даты и времени | حتى تاريخ ووقت محددين | 至指定日期和时间 |
    | | Forever | Навсегда | إلى الأبد | 永久 |
    | Picker | Mute until | Выключить до | كتم حتى | 静音至 |
    | Picker button | Mute | Выключить | كتم | 静音 |
    | Picker error | Pick a time later than now | Выберите время позже текущего | اختر وقتًا بعد الآن | 请选择晚于现在的时间 |
    | Chat sound list | Default (<set>) | По умолчанию (<set>) | الافتراضي (<set>) | 默认（<set>） |
    | | No sound | Без звука | بلا صوت | 无声音 |
    | Dossier row | Notifications | Уведомления | الإشعارات | 通知 |
    | Dossier values | On | Включены | مفعّلة | 已开启 |
    | | Sound off | Без звука | بلا صوت | 无声音 |
    | | Muted until <time> | Выключены до <time> | مكتومة حتى <time> | 已静音至 <time> |
    | | Muted | Выключены | مكتومة | 已静音 |

    The set names are in "Sound sets". iOS has no vibration strings. Each platform adds these where it
    has the language (Android `values`, `values-ru`, `values-ar`, `values-zh-rCN`; iOS `en`, `ru`, `ar`,
    `zh`; desktop `ru.ts`, `ar.ts`, `zh_CN.ts`).

## Files on each platform

`python3 scripts/build-sounds.py export <platform>` writes a platform's copies of every set from the
masters: `khandaq_<sound>` for Drops and the calls (the names version 1 shipped, which stay so that
older clients and Android's channels keep finding them) and `khandaq_<set>_<sound>` for the other
sets, with the platform's suffix. `--dir DIR` writes them elsewhere, to look at them first. The masters
are 48 kHz mono 16-bit, and every copy keeps that format. All five sets' chat sounds come to about
450 KB per platform.

| Platform | Folder | Format | Sounds |
|---|---|---|---|
| Android | `khandaq-android-trifa/android-refimpl-app/app/src/main/res/raw/` | WAV | every set's chat sounds, and the calls but `call_incoming` and `call_waiting` (Android turns away a second call while one rings or goes on) |
| iOS | `khandaq-ios/Antidote/Sounds/` | CAF, 16-bit PCM (valid for system sounds and notifications) | all; every set's `notification` also in the push extension's target (rule 14) |
| Desktop | `khandaq-desktop/audio/resources/` | raw s16le, as `audio/resources/format.md` says | all, each listed in `audio_res.qrc` |

Loops are whole cycles, silence included, so a player loops the file as it is, with no gap of its own.
A client that adds the sets runs the export and updates what pins its file list: Android's
`SoundWiringTest.android_has_the_sounds_it_plays_and_no_others`, the iOS project's resources, the
desktop's `audio_res.qrc`.

## Tests

- Each client keeps the decision "which sound, if any, plays now" in one pure function of its inputs:
  the event, whether it is our own message, backlog or a system line, whether the chat is open and
  visible, app state, muted, in a call, the ringer and Do Not Disturb state, the setting, and the
  time of the last chat sound. Unit tests cover every rule above.
- Version 2 widens that function (Android `SoundPolicy`, iOS `ChatSoundPolicy`, desktop
  `Air::Sounds::soundFor`) rather than adding a second one. New inputs: the global set id, the chat's
  sound, the chat's `muted_until` and the clock, whether the message mentions us and whether the chat
  is Khandaq Community, the vibration setting (Android), and whether the decision is made in the push
  extension (iOS). It returns the whole decision: whether to show the notification (and on iOS how:
  normal or passive), the sound file or none, and on Android whether it vibrates and which channel
  variant posts it. Unit tests cover at least:
  - each set id gives its three files, `drops` gives the version 1 names, and an unknown or empty id
    gives Drops;
  - a chat's own set changes `notification` only; `none` silences the notification and `message_in`;
    `vibrate` gives no sound and a vibration even when the global vibration is Never;
  - `muted_until`: `0` shows; `now < muted_until` holds back the notification, the sound, the vibration
    and `message_in`; `now == muted_until` and any later `now` show again with no other change;
    `FOREVER` and above mute at any `now`; a mention breaks a mute for a time and for good, except in
    Khandaq Community; a muted chat does not move the burst clock;
  - each of 1 hour, 8 hours, 12 hours, 1 day and 3 days gives `now` plus its seconds; a picked time
    not later than now is refused and one more than a year ahead gives `FOREVER`;
  - vibration Always, Only in silent mode (ringer normal, vibrate, silent) and Never;
  - the conversion of the old switch to `FOREVER` runs once and keeps writing the old field;
    `restoreSound` lifts `FOREVER` but never a mute for a time;
  - Android: the channel id for each variant; serial numbers only grow; a change carries importance,
    lock-screen visibility, badge and (for a set change) vibration; a sound picked in the phone's
    settings survives a vibration change; a chat's own channel exists only while it has its own set;
  - iOS: the extension's decision from the shared record, and a passive notification with no sound for
    a muted chat.
- `python3 scripts/build-sounds.py verify` checks every set's masters and the call sounds: format,
  length (and the chat sounds' limits), loudness, true peak and silent edges.
