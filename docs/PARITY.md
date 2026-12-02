# Feature parity

Khandaq is one messenger on Android, iOS, macOS, Windows and Linux. Whatever one of them can do, the others can do
too, unless the operating system makes it impossible. The behaviour is the same; the way to reach it follows the
platform: a long press on a phone, a right click, the keyboard and shortcuts on a computer.

This is a rule of the project (owner, 1 December 2026). It covers earlier, current and future work.

## Definition of done

A feature, a fix or an improvement is done when all of this holds:

1. It is in every client it applies to, or the pull request names the client that comes next and its issue here.
2. A platform left out has a reason that lies in its operating system, written in the matrix (`n/a`).
3. It was built for every platform it touches, and used there by hand: a build that succeeds is not a test.
4. What could not be tested is named, with the reason, in the pull request and in "Not tested" below.
5. Data made by one client (messages, files, links, settings that travel) is read by the others.
6. The matrix below is changed in the same pull request.

Shared rules live in one place and are ported, not reinvented: a contract in `docs/` or `design/`, a reference with
vectors in `tools/`, and a check in `scripts/`. [NAMES.md](NAMES.md), [LINKS.md](LINKS.md), [MEMBERS.md](MEMBERS.md)
and [SOUNDS.md](SOUNDS.md) work this way. A new feature that more than one client has starts with such a contract.

## Matrix

`yes`: in the code of `master`. `part`: some of it, see the last column. `no`: missing. `n/a`: the system cannot, or
has no such thing. `?`: not looked at yet. macOS, Windows and Linux are one Qt client, so they differ only where the
system does. "Used by hand" is in "Practical testing", not here.

`python3 scripts/check-parity.py` checks the table: known marks, unique ids, and a next step for each `part`, `no`
and `?`.

| Id | Feature | Android | iOS | macOS | Windows | Linux | Next step or reason |
|---|---|---|---|---|---|---|---|
| MSG-01 | Translate a message | yes | yes | no | no | no | Wave 1. The phones hand the text to the translator of the system. The desktop gets one of its own that works on the computer: the text of a message does not leave it, and only the language model is downloaded, by the person's own choice. |
| MSG-02 | Reply, quote, go to the quoted message | yes | yes | yes | yes | yes | |
| MSG-03 | Edit a sent message | yes | yes | yes | yes | yes | |
| MSG-04 | Delete for me, delete for everyone | yes | yes | yes | yes | yes | |
| MSG-05 | Forward, Saved Messages | yes | yes | yes | yes | yes | |
| MSG-06 | Copy text, photo, link | part | yes | part | part | part | Android: Copy Link is written and waits for its tests. Wave 1: the desktop copies a link only under the pointer, the phones also the first link of a message pressed elsewhere. |
| MSG-07 | Reactions | yes | yes | yes | yes | yes | |
| MSG-08 | Pin a message | yes | yes | yes | yes | yes | |
| MSG-09 | Select several messages | yes | yes | yes | yes | yes | |
| MSG-10 | Report a message of a group | yes | yes | yes | yes | yes | |
| MSG-11 | Read and delivered, with the time | yes | yes | yes | yes | yes | |
| MSG-12 | Drafts, the tray of messages in transit | yes | yes | yes | yes | yes | |
| MSG-13 | Search in a conversation and in everything | yes | yes | yes | yes | yes | |
| MSG-14 | Files, audio and voice notes of one conversation | yes | yes | part | part | part | Wave 1. The desktop lists only the latest files of a person, with no kinds and no dates, and nothing for a group. |
| MSG-15 | Bubbles, mine and theirs on their own side | no | no | no | no | no | 0.2.99, all clients (#494). |
| MSG-16 | The unread line over what came while an open conversation was out of sight | ? | no | no | no | no | Wave 1 (#104). iOS and the desktop draw the line only when the conversation is opened. Android is being read. |
| MED-01 | Albums of up to ten photos and videos | yes | yes | yes | yes | yes | |
| MED-02 | Crop, rotate, draw and write on a photo before sending | yes | yes | no | no | no | Wave 2. |
| MED-03 | Photo viewer | yes | yes | yes | yes | yes | |
| MED-04 | Video plays in the app, with a seek bar | yes | yes | no | no | no | Wave 2. The desktop hands the file to the player of the system. |
| MED-05 | Voice notes: record, pause, seek, 1x to 2x | yes | yes | yes | yes | yes | |
| MED-06 | Audio files: seek, 1x to 2x, pitch kept | yes | yes | yes | yes | yes | |
| MED-07 | Take a photo or a video with the camera | yes | yes | no | no | no | Wave 3. |
| MED-08 | Send a location | yes | yes | no | no | no | Wave 2. All clients show a location that came. |
| MED-09 | Read a PDF | yes | yes | n/a | n/a | n/a | A computer opens it in the program its owner chose for PDF. |
| MED-10 | Send a picture of the screen | n/a | n/a | yes | yes | yes | A phone has its own screenshots, sent as photos. |
| CALL-01 | Audio and video calls between two people | yes | yes | yes | yes | yes | |
| CALL-02 | Wait for someone offline and call once they come | yes | yes | part | part | part | The desktop waits but does not wake their phone, see NOT-03. |
| CALL-03 | Live audio and video in a group | yes | yes | no | no | no | Wave 3. Needs the group media packets in the desktop core. |
| CALL-04 | The call stays on screen over other programs | yes | no | ? | ? | ? | iOS: wave 3. Desktop: to be looked at. |
| GRP-01 | Create, join by key, invite | yes | yes | yes | yes | yes | |
| GRP-02 | Roles, remove a member, mute a member | yes | yes | yes | yes | yes | |
| GRP-03 | Private messages to a member | yes | yes | yes | yes | yes | |
| GRP-04 | Name of the group, own name in it | yes | yes | yes | yes | yes | |
| GRP-05 | Password, member limit, who may write, topic lock | part | yes | part | part | part | Wave 1. The desktop changes only who can join, and cannot join a group with a password. Android and the desktop ask again without end after a wrong password: wave 1. |
| GRP-06 | Clear the history of a group, remove service messages | yes | yes | no | no | no | Wave 1. |
| GRP-07 | History while you were away | yes | yes | yes | yes | yes | |
| GRP-08 | Notify only when someone mentions you | no | no | yes | yes | yes | Wave 2. |
| GRP-09 | Hide the messages of a member | no | no | yes | yes | yes | Wave 2. |
| GRP-10 | Accept an invitation to a group with a password | no | no | no | no | no | Wave 2. Every client answers an invitation without a password. |
| GRP-11 | How many are in the group, the same words on every client (MEMBERS.md) | part | part | part | part | part | 0.2.99 (#105), all clients. Until then each one counts what it remembers itself. |
| CNT-01 | Personal links and invitations | yes | yes | yes | yes | yes | iOS: first in TestFlight 143030. |
| CNT-02 | Show a QR code of the link | yes | yes | yes | yes | yes | |
| CNT-03 | Read a QR code: the camera, a picture | yes | yes | no | no | no | Wave 1 for a picture and the screen, wave 3 for the camera. |
| CNT-04 | Key check, block, rename | yes | yes | yes | yes | yes | |
| CNT-05 | Change antispam, reset the link | yes | yes | yes | yes | yes | |
| CNT-06 | Pinned chats, favourites, requests, folders by kind | yes | yes | yes | yes | yes | |
| CNT-07 | Select several chats | yes | yes | no | no | no | Wave 2. |
| CNT-08 | Names: digits, hyphen, apostrophe | part | part | part | part | part | Written on all clients, in tests. |
| PRF-01 | Export and import a profile file | yes | yes | yes | yes | yes | |
| PRF-02 | Encrypted backup of the whole profile | yes | no | no | no | no | Wave 3, with one format for all. |
| PRF-03 | Password of the profile | yes | yes | yes | yes | yes | |
| NOT-01 | Sound sets, a sound per chat, mute for a time | yes | yes | yes | yes | yes | |
| NOT-02 | Hide the text of a notification | yes | yes | yes | yes | yes | |
| NOT-03 | Wake the phone of someone offline | yes | yes | no | no | no | Wave 3, with a security review of its own. |
| NOT-04 | A call and a message sound while another notification of Khandaq is shown | yes | n/a | n/a | n/a | n/a | Android 16 gathers the notifications of an app and mutes the one that joins; the other systems do not. |
| SEC-01 | Lock the app: PIN, password, biometrics | yes | yes | no | no | no | Wave 2. |
| SEC-02 | Keep the window out of screenshots | yes | n/a | no | no | n/a | Wave 2. iOS and Linux offer no such switch to a program. |
| NET-01 | State of the network, diagnostics | yes | yes | yes | yes | yes | |
| NET-02 | Proxy | yes | no | yes | yes | yes | iOS: wave 3. |
| SET-01 | Language, theme | yes | yes | yes | yes | yes | |
| SET-02 | Size of the text | yes | yes | yes | yes | yes | |
| SET-03 | Hide emoji of living beings | yes | no | no | no | no | Wave 2. |
| SET-04 | Download rules, service messages on or off | yes | yes | yes | yes | yes | |
| SYS-01 | Share into Khandaq from another program | yes | yes | part | part | part | Wave 3. A computer takes dropped and pasted files. |
| SYS-02 | Updates | n/a | n/a | yes | yes | yes | The stores update the phones. |
| PWR-01 | Little work in the background | part | part | part | part | part | Android in tests, the desktop and iOS written. |

## Waves

- **Wave 1 (desktop 0.2.99):** MSG-01, MSG-06, MSG-14, MSG-16, GRP-05, GRP-06, CNT-03 (a picture and the screen).
- **Wave 2:** GRP-10, MED-02, MED-04, MED-08, CNT-07, SEC-01, SEC-02, SET-03, and on the phones GRP-08 and GRP-09.
- **Wave 3:** CALL-03, CALL-04, MED-07, PRF-02, NOT-03, NET-02, SYS-01, CNT-03 (the camera).

## Practical testing

A row of the matrix says that the code is there. Whether it was used by hand on each platform is written here, per
release. Nothing is listed as tested without a run.

| Release | Platform | Used by hand | Not tested, and why |
|---|---|---|---|
| 0.2.98 | all | filled in with the release | |

## Not tested

- The matrix was made on 1 December 2026 by reading the code and the texts of the three clients at `007466de`. It was
  not made by running them, so a `yes` can still hide a defect on one platform.
- Linux: the client is built and its tests run in a container. No run on a Linux desktop is recorded here yet.
- MED-01 and MED-03 (#107): a click on a photo, a video or a cell of an album was used with a pointer on Linux (X in a
  container, light and dark, left to right and right to left). macOS and Windows: tests and builds, no pointer yet.
- Albums on iOS (MED-01): unit tests, the shared vectors and snapshots on a simulator. Not used by hand: two phones, a
  real network, the order by drag, Save all, the choice of where to forward, VoiceOver by ear.
- NOT-04 (#510): used by hand with the release build on emulators. Android 16 (API 36): two chats in a row, a call
  over one, two and three unread messages with the screen off, a call with the full screen denied, the summary taken
  away with the last notification, a chat set to No sound. Android 13 (API 33): with the screen off a call wakes it
  and shows full screen; with the screen on it shows as a call with Decline and Answer, a video call with Video. Not
  tried: a phone (vibration was not felt, no shade of a phone maker) and a push of the relay to an app that was
  stopped. The buttons of a call are drawn in the language of the phone, not in that of the app.
