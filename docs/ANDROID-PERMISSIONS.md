# Android permission-to-feature matrix

KHANDAQ (re-audit 2026-08-22, M-01). Every permission the release manifest requests, what asks for
it, and the narrowest API range it is meaningful over. `scripts/check-android-permissions.py` fails
the build when the manifest and this table disagree — so a permission cannot be added without a line
here saying what it is for, and one cannot be documented without actually being requested.

Owner for all of these: **@UMMAPROJECTS**. The column exists because the audit asked for it and
because a matrix with no owner is a list, not an accountability.

| Permission | API range | Feature | Where it is used |
|---|---|---|---|
| `INTERNET` | all | Reaching the Tox DHT and the push relay | everywhere |
| `USE_BIOMETRIC` | 28+ | Unlocking the lock vault with biometrics (task 18, A5, #1009): the platform's `BiometricPrompt` over a Keystore key that needs strong biometrics; a normal permission, nothing is asked of the person; below API 28 there is no `BiometricPrompt` and the lock takes the PIN only | `LockBiometric`, `PinActivity` |
| `USE_FINGERPRINT` | ≤ 28 | Same lock, on Android 9 only: whether a fingerprint is enrolled (`FingerprintManager.hasEnrolledFingerprints`), before `BiometricManager` existed; a normal permission | `LockBiometric.available` |
| `CAMERA` | all | Video calls; scanning a Tox ID QR code | `CallActivity`, QR scanner |
| `RECORD_AUDIO` | all | Audio/video calls; voice messages | `CallActivity`, voice recorder |
| `MODIFY_AUDIO_SETTINGS` | all | Speaker/earpiece routing during a call | `HeadsetStateReceiver` |
| `WAKE_LOCK` | all | Keeping the CPU up for the duration of a call; while the bytes of a file move, until 20 s after the last (task 14); for one wake, a wake push or the service's alarm, 20 s, and for a new push token, 10 s (`EXTERN_RECV` holds 10 s too, but nothing in the app sends it); while Khandaq starts by itself after an update or a restart, until it is online, 3 minutes at most (SYS-03) | Tox service, `TransferWakeLock`, `WakeupAlarmReceiver`, `MyTokenReceiver`, `MyExternReceiver`, `StartWakeLock` |
| `BLUETOOTH` | ≤ 30 | Detecting a connected headset during a call | `HeadsetStateReceiver` |
| `BLUETOOTH_CONNECT` | 31+ | Same, under the API-31 permission split | `HeadsetStateReceiver` |
| `USE_FULL_SCREEN_INTENT` | all | Ringing an incoming call over the lock screen | `HelperNotification` |
| `FOREGROUND_SERVICE` | all | The Tox connection is a foreground service | `TrifaToxService` |
| `FOREGROUND_SERVICE_SPECIAL_USE` | 34+ | Type declaration required from API 34; each of these services says what it does in its subtype | `TrifaToxService`, `CallAudioService`, `ConfGroupAudioService`, `GroupGroupAudioService` |
| `FOREGROUND_SERVICE_MICROPHONE` | 34+ | A call keeps its microphone when the app goes to the background: the call's service is a `microphone` service as well (the type from API 30, its permission from API 34) | `CallAudioService` |
| `RECEIVE_BOOT_COMPLETED` | all | After a restart of the phone: Khandaq starts by itself, with no screen, while Start after a restart is on and nothing needs the person; else a notification that asks to open it (SYS-03) | `BootReceiver` |
| `SCHEDULE_EXACT_ALARM` | all | DHT keepalive/re-bootstrap | `TrifaToxService` alarm |
| `POST_NOTIFICATIONS` | 33+ | Message and call notifications: asked once on the device, never again after a refusal; Settings > Notifications > Allow notifications is the way back (PARITY NOT-10) | `NotificationPermission`, from `MainActivity` and `SettingsTabFragment` |
| `ACCESS_FINE_LOCATION` | all | "Share my location" as a chat message | `ShareLocationHelper` |
| `ACCESS_COARSE_LOCATION` | all | Same, when the user grants only approximate | `ShareLocationHelper` |
| `READ_MEDIA_IMAGES` | 33+ | In-app media picker | `MediaSendPreviewHelper` |
| `READ_MEDIA_VIDEO` | 33+ | In-app media picker | `MediaSendPreviewHelper` |
| `READ_MEDIA_VISUAL_USER_SELECTED` | 34+ | The attach sheet's row of recent photos when the person lets the app read only the photos and videos they chose (Android 14's partial access, which counts as access); asked with the two above by the tile "Show recent photos", and again by "Select more", the first cell of the row while the access is partial, where the system lets them choose more or allow all | `RecentMediaAccess`, `AttachSheet` |
| `WRITE_EXTERNAL_STORAGE` | ≤ 28 | Saving received media to the gallery, pre-scoped-storage | `HelperGeneric.export_stream_to_public_storage` |
| `READ_EXTERNAL_STORAGE` | ≤ 32 | Reading a picked file, before `READ_MEDIA_*` existed | `MediaSendPreviewHelper` |

## The ones that look surprising

**`SCHEDULE_EXACT_ALARM`.** Play scrutinises this, and rightly. An inexact alarm is batched by Doze
into a window of up to fifteen minutes; a Tox peer treats us as offline well before that, so a
delayed re-bootstrap is a message the user does not receive. It fires the keepalive and nothing else.

**Location.** It is a chat feature — "share my location" — not a background capability. The
permission is requested at the moment the user taps the button and never at start-up, a single fix
is taken rather than a subscription, and nothing about it runs while the app is in the background.

**Both storage permissions.** They are bounded rather than removed because the app still supports
API 21. Above their bounds they grant nothing: `requestLegacyExternalStorage` is `false`, so
`WRITE_EXTERNAL_STORAGE` has been inert since API 29, and the media picker already branches to
`READ_MEDIA_*` on API 33+.

## Removed on 2026-08-22

| Permission | Why it went |
|---|---|
| `SYSTEM_ALERT_WINDOW` | No `TYPE_APPLICATION_OVERLAY` and no `canDrawOverlays` anywhere in the app. Incoming calls use a full-screen intent, which is the approved path. Drawing over other apps is the single most abusable permission a messenger can hold, and this one was granting that power for nothing. |
| `DISABLE_KEYGUARD` | Nothing dismisses the lock screen. The only `KeyguardManager` use is `PlaintextExportGate` asking whether the device has a credential at all, which needs no permission. |
| `RAISED_THREAD_PRIORITY` | Not an AOSP permission — a vendor string that has never existed on any device this app ships to. It granted nothing and only widened what a reviewer had to account for. |

## A known edge: the microphone of an audio conference in the background

`ConfGroupAudioService`, the service of an audio conference, records the microphone itself and goes on
in the background: its notification plays, pauses and stops it. It is a `specialUse` service only, with
no `microphone` type, so on Android 11 and later what it records while Khandaq is in the background may
be silence, and the others in the conference would stop hearing you. Not checked on a device: that needs
a second participant online (23.12.2026). The type is not added here, as it changes what the review of
Google Play sees and the declaration there. The call between two people has the type for this
(`CallAudioService`, `FOREGROUND_SERVICE_MICROPHONE` above), and `GroupGroupAudioService` needs none: a
group's video call stops with the group's screen (`GroupMessageListActivity.onPause`).

## What is deliberately still open

Nothing here is a placeholder, but two things are worth revisiting when the minimum API rises:

* dropping `WRITE_EXTERNAL_STORAGE` and `READ_EXTERNAL_STORAGE` entirely once `minSdkVersion` reaches
  33, at which point both bounds cover nothing;
* moving the media picker to `ACTION_PICK_IMAGES` (the photo picker), which needs no permission at
  all on API 33+ and would let `READ_MEDIA_*` go as well.
