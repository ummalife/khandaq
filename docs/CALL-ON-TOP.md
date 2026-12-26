# The call stays on screen over other programs (CALL-04)

A call with a person stays in sight while the person works in another program: on a phone the call shrinks into
picture in picture; on a computer a small window of the call stays over the other programs. This document is the
contract of that small window on the desktop, and what each system allows.

**Status:** contract, 13.12.2026; the desktop builds it, iOS since 15.12.2026 (section 8). **Clients:** the desktop
(`khandaq-desktop`: macOS, Windows, Linux) and iOS. Android has it already (below), how it goes in since 26.12.2026
and our camera out of sight since 27.12.2026 (section 9). **PARITY:** CALL-04. Nothing travels: no packet, no file;
one setting of this computer or phone.

Paths are short: the desktop under `khandaq-desktop/src/`, Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`. Line numbers are those
of master `a971c8a5f`.

The rule of section 2 has cases. iOS took the rule second, so they are vectors: `tools/call-on-top/call_on_top_vectors.json`, written by `build_call_on_top_vectors.py` with the rule of each client as a reference: the scene of the desktop and its small window, the scene of iOS and its picture in picture. iOS's test reads them; the desktop's test still holds the table in its own code (PARITY CALL-04: next).

## 0. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| Leaving the call | picture in picture when the person leaves the call screen during a call, from the minimise and from Back (section 9; 9:16), the controls of the screen hidden in it; a tap brings the call screen back (the system) | the call screen goes with the app; CallKit keeps the call in the system's bar | the call stays in its conversation, in the band under the name (`widget/air/airmediaparts.h` `AirCallBand`) and, for video, the stage (`video/netcamview.h`); nothing of it shows once the window is minimised, hidden or behind another program |
| A window over other programs | the system's picture in picture | none until 15.12.2026; now the system's picture in picture of a video call (section 8) | none: no `Qt::WindowStaysOnTopHint` anywhere |
| The camera in a call | a switch on the call screen | Camera on the call screen | none: a call that is on takes no change of its video (`widget/form/chatform.cpp:1341`) |

## 1. The small window of a call (desktop)

A window of its own, without a frame or a title bar, that stays over the other programs, takes no keyboard focus and
has no button on the taskbar or in the Dock. It belongs to Khandaq's window: it goes with it when Khandaq quits.

### 1.1 What it shows

On the ground of the call screens in both themes (`lock-top`, words and glyphs `fixed-white`; DESIGN.md, "The call
screens"): the same window in light and in dark, but for the person's tile, in their tone of the theme as the list
draws it.

- **An audio call:** 280 by 64 px. At the start edge the person's tile at 40 px (their photo, else their initials in
  their tone, as the list draws them); beside it their name in the body size, elided at the end, over the time of the
  call in tabular figures in the caption size, `fixed-white` at 70 %; at the end edge the controls.
- **A video call:** their video fills the window and is never stretched (`VideoSurface`, Fill: the edges that do not
  fit are cut). The longer side is 320 px and the shorter one follows the shape of their picture, never under 180 px;
  before their first picture, 320 by 180. Their name and the time stand at the top start corner with the shadow of
  the call screens (`AirShadowedText`); the controls stand centred at the bottom, 12 px over the edge. Until their
  first picture, and while they send none (their camera off), their tile at 64 px in the middle, as an audio call of
  the stage shows it.
- **While ours rings** (before they answer): "Calling" in the place of the time, and End only.
- **The controls:** circles of 36 px (`Size::control`), 8 px apart, without words under them: the words are their
  tooltips and the names a screen reader says.
  - Microphone: a switch, white with a dark glyph while the microphone is off (a crossed microphone), translucent
    while it is on, as the stage draws it (`AirCallControl`); tooltip "Mute the microphone" or "Unmute the
    microphone".
  - Camera, in a video call only: the same switch; off stops our video (section 4); tooltip "Turn the camera off" or
    "Turn the camera on".
  - End: filled red (`danger-fill`), as End of the stage; ends the call (or stops ours that rings), as End of the
    band.
  - In that order from the start edge: Microphone, Camera, End.

### 1.2 What it does

- **A click** on the window outside its controls brings Khandaq's window back in front, with the conversation of the
  call open, as Show of the tray menu does; the small window then goes (section 2). A press that moves further than
  the system's drag distance is a drag, not a click.
- **A drag** from anywhere outside the controls moves it. Let go, it is moved back whole into the work area of the
  screen it is on (never under the menu bar, the Dock or the taskbar, never past an edge).
- **Its place is kept per screen:** where it was let go on a screen is remembered for that screen (by the screen's
  name and size) in `khandaq.ini`, the computer's settings and not the profile's, as the screens are the computer's.
  It opens on the screen it was last let go on while that screen is there, else on the screen Khandaq's window is on,
  at its place there; on a screen it has no place for yet, in the top end corner of the work area, 16 px in from both
  edges (the top right in a left-to-right language, the top left in a right-to-left one). A place that no longer fits
  (the screen changed size) is moved whole into the work area. When their picture takes another shape it keeps its
  top left corner, moved whole into the work area.
- **The keyboard:** it never takes the keyboard from the program in front. Its controls are for the pointer and a
  screen reader; the keyboard reaches the same controls in the call band and the stage of Khandaq's window.
- **A press on it leaves Khandaq where it is.** Where a system still makes the program of a pressed window the active
  one, Khandaq taken to the front that way does not count as Khandaq in front (section 2), until a press or a key in
  a window of Khandaq, or Khandaq let go and taken again.
- **Block screenshots** (Settings > Privacy) keeps it out of captures as every window of Khandaq.

## 2. When it shows

It shows while all of this holds, and goes as soon as one stops holding:

1. A call with a person is on, or ours rings (the band's Active or Outgoing). Not while theirs rings for us (the
   notification of the call does that, and Answer is in Khandaq's window), not while we wait for them to come
   online (Wait and call, CALL-02), not for a group's call.
2. Khandaq's window is not in front: it is minimised, or hidden (closed to the tray or the menu bar), or Khandaq is
   not the active program (another program is in front). While Khandaq is the active program and its window is shown
   and not minimised, the call is in sight in it, so the small window goes; another window of Khandaq in front of it
   (a picture opened, a dialog) counts as Khandaq in front.
3. The lock is open. While the lock is up, the lock screen carries the call (DESIGN-spaces.md 9.4), and nothing of
   the chats shows over other programs.
4. Settings > Calls > Keep the call on top is on (section 3).
5. The system can keep a window on top (section 5).

With two calls at once (one on, one ringing for us), it shows the one that is on: the band's order of Widget's
`followCall` without a ringing call.

The cases, which the desktop's test runs as they stand:

| # | Call | Khandaq's window | Khandaq active | Lock | Setting | System | Small window |
|---|---|---|---|---|---|---|---|
| 1 | none | minimised | no | open | on | can | no |
| 2 | on (audio) | shown | yes | open | on | can | no |
| 3 | on (audio) | minimised | no | open | on | can | yes |
| 4 | on (video) | shown | no | open | on | can | yes |
| 5 | on (audio) | hidden | no | open | on | can | yes |
| 6 | on (audio) | minimised | yes (another window of Khandaq in front) | open | on | can | yes |
| 7 | ours rings | shown | no | open | on | can | yes, "Calling" and End |
| 8 | theirs rings | minimised | no | open | on | can | no |
| 9 | waiting for them | minimised | no | open | on | can | no |
| 10 | on (audio) | minimised | no | up | on | can | no |
| 11 | on (audio) | minimised | no | open | off | can | no |
| 12 | on (audio) | minimised | no | open | on | cannot (Wayland) | no |
| 13 | on, then ended | minimised | no | open | on | can | yes, then no |
| 14 | on (video) | shown, a picture opened in front | yes | open | on | can | no |

## 3. The setting

Settings > Calls, at the head of the page, above the devices, whose part of the page scrolls by itself
(PARITY-settings.md, Calls, row 8): **Keep the call on top**, a switch, on by default, with its line under it: "A small window of the call stays over other programs
while Khandaq's window is minimised or behind them." It takes effect at once, in a call too. Where the system cannot
keep a window on top (section 5) the switch is off and cannot be turned, and its line says why: "Wayland does not let
a program keep its window over others." It is kept in `khandaq.ini` (the computer's), like the other rows of Calls.

iOS keeps the setting on the phone, and shows it only where the device has picture in picture (8.4).

## 4. The camera in a video call (desktop)

The small window offers Camera in a video call, so the stage gets it too (the row of the stage in the window: Camera,
Self view, Messages, Full screen; in full screen Microphone, Sound, Camera, Self view, Full screen, End), with the
word "Camera" under its circle:

- **Off:** our video stops going (toxav's video bit rate 0, which toxav tells the other side as a state without
  sending video; the desktop shows our photo then, `CoreAV::stateCallback`), and the camera is let go, so its light
  goes out; our own box shows our photo. A picture of the camera already on its way neither goes nor starts our
  video again (`CallVideoSetup::prepare`). Nothing else of the call changes.
- **On:** the camera opens again and the next picture starts our video again (`CallVideoSetup::prepare`).
- Only a call that started with video has it: an audio call takes no video in this version, as today.
- Each call starts with the camera on; the switch is not kept.

## 5. What each system allows

| System | Kept on top | How | Limits |
|---|---|---|---|
| Android | yes | the system's picture in picture | as the system draws it: its own buttons, no controls of ours; our camera goes on in it, and stops as it is closed (section 9.2) |
| iOS | yes, for a video call | the system's picture in picture (`AVPictureInPictureVideoCallViewController`, iOS 15), started by itself as Khandaq leaves the screen (section 8); an audio call in the background is the system's call bar (CallKit), not a window of ours | its own buttons, no controls of ours; our camera goes on in it on iOS 18 and later, not on iOS 15 to 17 (section 8.3) |
| macOS | yes | a floating panel (`Qt::Tool`, `Qt::WindowStaysOnTopHint`, shown while Khandaq is not active: `Qt::WA_MacAlwaysShowToolWindow`); a panel that does not make Khandaq the active program when its controls are pressed, on every desktop (Space) and over a program in full screen (`NSWindowCollectionBehaviorCanJoinAllSpaces`, `FullScreenAuxiliary`) | |
| Windows | yes | a topmost tool window without a taskbar button (`WS_EX_TOPMOST`, `WS_EX_TOOLWINDOW` through Qt) that a click does not activate (`WS_EX_NOACTIVATE`, set by Khandaq: Qt's `Qt::WindowDoesNotAcceptFocus` does not set it) | a program in exclusive full screen (some games) covers it |
| Linux, X11 (also XWayland, where Qt 5 runs as an X11 program, as under GNOME) | yes | `_NET_WM_STATE_ABOVE` and a utility window through Qt | the window manager decides: one that ignores the hint leaves it in the stack as any window |
| Linux, Wayland (Qt's `wayland` platform) | n/a | | Wayland gives a program no way to keep its window over others (no such request in its protocols), so the small window does not show and the setting says why; the app finds it by its platform (`QGuiApplication::platformName()`, as `AirQrButton::seesScreen` does for the screen). |

## 6. Accessibility and languages

- The window's title and the name a screen reader says: "Call with %1" (the person's name); the time is read as it
  shows. Each control has its name (Microphone, Camera, End) and says its state: the two switches are checked while
  what they turn is on, as on the stage.
- Right to left: the tile, the words and the order of the controls from the start edge, and the first place in the
  top left corner (1.2).
- The words of section 1 and 3 in every language of the app, from the translation memory where it holds them.

## 7. How it is checked

- The rule of section 2: the 14 cases, each red on a mutant of its own clause.
- The window: shown and hidden by the rule as Khandaq's window is minimised, hidden and shown again and as a call
  starts, rings and ends; its controls wired to the call (Microphone mutes what the band's Microphone mutes, Camera
  turns our video off and on, End ends it, a click brings Khandaq's window back); the place kept per screen and moved
  whole into the work area; the setting; right to left; the names a screen reader says.
- The camera: two nodes of this computer in a video call (`coreavcalls_test`), the other side told that we stopped
  sending video and our camera let go, then our video again.
- By hand: two test profiles of this computer calling each other with made-up sources (a made-up camera of pictures
  and a microphone that reads a file; never the computer's own camera or microphone), on macOS with a real window
  over another program, on Windows (the hidden desktop of a service session has no windows in sight: what can be
  checked there is said), on Linux in X in a container.
- Not checkable here: how it looks over a person's own programs on a screen someone looks at, Wayland on a real
  desktop, a program in exclusive full screen on Windows.

## 8. iOS: picture in picture of a video call

Since 15.12.2026 (`khandaq-ios/Antidote/AirCallOnTop.swift`).

### 8.1 When it shows

The rule of section 2 with the scene of a phone (`AirCallOnTop.pictureInPicture`, the vectors' `ios`): a call that is
on or ours that rings; a video call (their video comes or our camera is on; for ours that rings, it started with
video); Khandaq out of the screen; the lock not up (it asks for the PIN or reads biometrics; during a call the lock
waits for the call's end, DESIGN-spaces.md 13.1); Keep the call on top on (8.4); the device has picture in picture
(`AVPictureInPictureController.isPictureInPictureSupported`). The cover of a call, which hides the app in the app
switcher while a lock is on (DESIGN-spaces.md 9.7), is a window of the lock with nothing locked, not the lock up: the
call stays in picture in picture under it (`PinAuthorizationCoordinator.isLockUp`, task 53, 26.12.2026; before, the
cover kept the picture from starting by itself and took one that showed at the next second of the call). The phone
takes the cases of section 2 so:

- 3 and 5, a call with sound alone in the background: no picture. Apple's picture in picture of a call is for a video
  call (`AVPictureInPictureController_VideoCallSupport.h`); the system's call bar (CallKit: the green bar, the Dynamic
  Island) carries a call with sound alone, ours as theirs since 16.12.2026 (`OurCallKitCall`): the app starts our
  call in toxav as before and gives it to CallKit under the person's opaque key (NAMES.md 6.1), with the name the
  open space's level allows and, in the second space, out of the phone's Recents (DESIGN-spaces.md 9.4); CallKit is
  told when it rings on the other side and when it connects. Its ringback plays in the audio session CallKit
  activates for it (SOUNDS.md rules 5 and 6). The system's End and microphone reach the call, ours and theirs. The
  call is never lost to CallKit: one that CallKit does not take, or whose start it does not perform in 3 s, goes on
  without it, in a session of the app, as before; where CallKit activates no session in 5 s, the call stays in it
  and the ringback plays in a session of the app. On the simulator ours do not go through CallKit, whose CallKit
  activates no session.
- 6 does not occur: a phone shows one window of Khandaq.
- 7, ours that rings: the picture with "Calling", and no End in it (8.2).
- 12: a device without picture in picture. Every one that runs iOS 15 has it; the simulator has none.

It starts by itself as Khandaq leaves the screen (`canStartPictureInPictureAutomaticallyFromInline`, set from the rule
whenever the call screen changes and again as Khandaq is about to leave); a person who turned off Start Automatically
in the system's settings (General > Picture in Picture) keeps it from starting, which Khandaq cannot see. It goes as
soon as the rule stops holding (the setting turned off, the lock up), when the call ends (with its content: the content
of a video call only while the call is on), and as Khandaq comes back to the screen (the system); a tap on it brings the
call screen back.

### 8.2 What it shows

`AirCallPictureContent`, an `AVPictureInPictureVideoCallViewController`: their video fills it (the call screen's feed,
lent while the picture shows and given back after; a feed that comes or goes meanwhile goes to the picture). Until their
first picture, and while they send none, their tile at 64 pt (their photo, else their initials in their tone) on
`lock-top`, their name under it in the body size and, while ours rings, "Calling" in the caption size, `fixed-white`.
It takes no touches: the system draws its own buttons over it (back to Khandaq, close); the microphone, the camera and
End stay on the call screen and in the system's call bar, as Android's picture in picture has no controls of ours.

### 8.3 Our camera

- iOS 18 and later: our camera keeps sending while the picture shows. `AVCaptureSession.multitaskingCameraAccessEnabled`
  is open to a voip app linked on iOS 18 or later without an entitlement (AVCaptureSession.h,
  `multitaskingCameraAccessSupported`); objcTox sets it before the session runs (`OCTVideoEngine
  allowCameraWhileMultitasking`). Not while the phone is locked or the picture is moved off the screen (AVKit).
- iOS 15 to 17: only with the entitlement `com.apple.developer.avfoundation.multitasking-camera-access`, given by Apple
  on request (developer.apple.com/contact/request/multitasking-camera-access), which only the owner of the account can
  make; not requested (decided 15.12.2026). There our video stops in the background, and the call goes on with sound.
- While the camera gives no pictures in the middle of a video call (its session interrupted: the background without
  picture in picture, iOS 15 to 17, the phone locked, another app took the camera), our video goes at a rate of 0,
  which toxav tells the other side as a state without our video, so they show our photo and not our last picture; when
  it gives pictures again, the call's rate again (`OCTSubmanagerCallsImpl cameraPaused:`). The call screen's Camera
  stays as it was.

### 8.4 The setting

Settings > Calls, at the head of the page: Keep the call on top (the desktop's words), on by default, a setting of the
phone (`UserDefaults`, `KhandaqKeepCallOnTop`), with its line: "A video call stays on the screen in picture in picture
while you use other apps." A device without picture in picture has no such row.

### 8.5 How it is checked

- The rule: the vectors (`AirCallOnTopTests`), each clause red on a mutant of its own.
- The life of the picture with a made-up controller in place of the system's (`AirCallPictureLifeTests`): built with
  the call screen where the device has picture in picture; started by itself only as the rule says; none while the
  lock is up or the setting is off, and the one that shows goes; the end of the call takes it and its content; their
  video lent and given back. A mutant on each. What it shows: `AirCallPictureTests`.
- The lock and the picture, with the lock of the tests and the made-up controller (`AirLockSettingsTests`, task 53):
  under the cover of a call the picture starts by itself and stays through the seconds of the call, the return of the
  app and a second leave; the lock up, raised before the call, takes the one that shows and keeps any from starting,
  and past the PIN it starts again; a lock that left keeps nothing away. A mutant on each.
- Our calls through CallKit, with stand-ins for the system's CXCallController and CXProvider
  (`OurCallKitTests`): the start under the opaque key, what the call bar is told and when, the ringback waiting for
  CallKit's session, that session ours and not an answer, their call answered in CallKit, the system's End and
  microphone, the second space out of Recents and its name, the call going on without CallKit where it does not
  take or start it in time, the ringback in a session of the app where CallKit activates none. A mutant on each.
- The camera's pause: a walk on the simulator with the drawn camera (the QA link `camera_pause`) against a toxcore peer
  of the walk: the peer told there is no video, then video again.
- Not checked here: the system's window and its start by itself (the simulator has no picture in picture:
  `isPictureInPictureSupported` is false there), our real camera in it, iOS 15 to 17, the system's call bar with a
  call of ours (the simulator's CallKit activates no session for it). The owner checks them on a phone, in
  TestFlight.

## 9. Android: picture in picture of a call

Since 29.06.2026 (`CallingActivity`); how it goes in since 26.12.2026, our camera out of sight since 27.12.2026
(`AirCallOnTop.java`, task 53).

### 9.1 When it goes in

A call that rings or is on goes into the system's picture in picture on a device that has it (Android 8 and later
with `PackageManager.FEATURE_PICTURE_IN_PICTURE`), never a call that is over, a call screen that closes or one that
says why a call could not go on (`AirCallOnTop.pictureInPicture`). An audio call shows the person's tile there, a
video call their picture. It goes in:

- As the person leaves the call screen for Home, Recents or another app. Android 12 and later take the screen in
  themselves (`PictureInPictureParams.Builder.setAutoEnterEnabled`, `AirCallOnTop.autoEnter`): the screen tells them
  so as it comes back, and no more as it starts to say why a call could not go on and as the call ends; each request
  for picture in picture carries the same answer, so the minimise does not take it back. Android 8 to 11 are asked
  as the person leaves (`onUserLeaveHint`, `AirCallOnTop.enterAsLeaving`).
- From the minimise at the start of the call's top bar, which a device without picture in picture does not show.
- From Back on the call screen, as from the minimise (`AirCallOnTop.backMinimises`). Where picture in picture cannot
  take the call, Back does nothing: the call screen never closes on Back.

A person who turned off picture in picture for Khandaq in the system's settings keeps it from going in; Khandaq does
not read that choice. A tap on the picture brings the call screen back (the system).

### 9.2 Our camera

Our camera keeps sending while the call is in picture in picture: Android keeps the screen started there. It stops as
the call screen goes out of sight: as the screen stops outside the picture (Home where picture in picture cannot take
the call, the screen turned off) and as the picture is closed with its close. Android stops the screen while it is
still in the picture, where the screen keeps our camera, and takes it out of the picture after; the screen notes that
it left the picture without being started (`AirCallOnTop.pictureClosed`) and does what it does as it stops outside
the picture (`CallingActivity.screen_gone`): our camera stops, and the accelerometer and the display listener let go.

With our camera stopped there, our video pauses for the other side with one rate of 0, as Camera off gives
(`CallingActivity.pause_our_video`): toxav tells the other side that we send no video, so they show our tile and not
our last picture. Only in an answered call whose camera is on, and once (`AirCallOnTop.pausesOurVideo`); the call
screen's Camera stays as it was. As our camera opens again with the call screen, our video goes on with the rates of
Camera on (`AirCallOnTop.resumesOurVideo`, `AirCallStage.cameraOnRates`).

toxav flips its video capability with a rate of 0 (an XOR, `AirCallStage.givesVideoRate`) and turns it on with any
video rate given onto a rate of 0, so the pause is kept with the call's state (`Callstate.our_video_paused`), and
only where toxav took its rate of 0: it refuses a rate while its call signalling is busy. Camera off gives no second
rate of 0 to a paused video; the rates of the settings and of toxav's own suggestions wait while it is paused, as
they wait for a camera that is off (`HelperGeneric.applyActiveCallVideoBitrate`, `adaptVideoBitrateFromSuggestion`),
and the rate they leave is the one our video goes on with; a call screen made again gives our video back as its
camera opens; the pause ends with the call.

Where our camera does not open again (another app holds it, its permission was taken back), our video stays paused
and the other side keeps our tile while the call goes on with sound; Camera off and on gives it back. A rate of 0
that toxav refuses at the pause is not given again: the other side then keeps our last picture, as before.

### 9.3 How it is checked

- The rule (`AirCallOnTopTest`) and its uses on the call screen (`CallOnTopWiringTest`, `CallOnTopCameraWiringTest`,
  `CallSelfViewWiringTest`), each red on a mutant of its own.
- Not checked here, on an emulator or a phone: the system's window and its taking the screen in by itself, our camera
  as the picture is closed, and what the other side shows while our video is paused.
