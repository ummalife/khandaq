# The call stays on screen over other programs (CALL-04)

A call with a person stays in sight while the person works in another program: on a phone the call shrinks into
picture in picture; on a computer a small window of the call stays over the other programs. This document is the
contract of that small window on the desktop, and what each system allows.

**Status:** contract, 13.12.2026; the desktop builds it. **Clients:** the desktop (`khandaq-desktop`: macOS, Windows,
Linux). Android has it already (below); iOS is wave 3 of [PARITY.md](PARITY.md). **PARITY:** CALL-04. Nothing travels:
no packet, no file; one setting of this computer.

Paths are short: the desktop under `khandaq-desktop/src/`, Android under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`. Line numbers are those
of master `a971c8a5f`.

The rule of section 2 has cases, but one client draws a window of its own for it, so they are a table here and in the
desktop's test, not vectors in `tools/`. A second client that takes the rule takes the table into `tools/` first.

## 0. What the clients do today

| | Android | iOS | Desktop |
|---|---|---|---|
| Leaving the call | picture in picture when the person leaves the call screen during a call (`CallingActivity.onUserLeaveHint`, `enterPipIfPossible`, 9:16), the controls of the screen hidden in it; a tap brings the call screen back (the system) | the call screen goes with the app; CallKit keeps the call in the system's bar | the call stays in its conversation, in the band under the name (`widget/air/airmediaparts.h` `AirCallBand`) and, for video, the stage (`video/netcamview.h`); nothing of it shows once the window is minimised, hidden or behind another program |
| A window over other programs | the system's picture in picture | none | none: no `Qt::WindowStaysOnTopHint` anywhere |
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
| Android | yes | the system's picture in picture | as the system draws it: its own buttons, no controls of ours |
| iOS | no | wave 3 (PARITY CALL-04) | |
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
