# Video messages (circles)

Version 1, 6 December 2026 (task 26). The owner, 06.12.2026: «Сделай возможность записывать кружки как в
[другом мессенджере] в мессенджере» ("Make it possible to record circles in the messenger, as in [another messenger]").

Version 1.1, 13 December 2026 (task 30). The owner, 13.12.2026, on a real iPhone: a circle they sent stood turned a
quarter to the side, in a group they could not send one, and circles are to work everywhere: with a person, in a group
and in Saved Messages, on iOS, Android and the desktop. What changed: how the picture is stood upright (section 2,
vectors `uprights`), and Saved Messages (sections 0, 1, 3, 4 and 7).

Version 1.2, 22 December 2026 (task 43). The owner: «Добавить настройку отзеркаливания видеокружков» ("Add a setting
that mirrors video circles"). What changed: on the phones, Settings > Chats > Mirror video messages, off by default,
sends a circle of the front camera as its live circle shows it (sections 1, 2, 6 and 8, `sent`, vectors `uprights`:
`mirrored_file`; SET-16). The desktop is as it was: new things come to the phones first.

Version 1.3, 22 December 2026 (task 47). The owner, 22.12.2026, on a circle recorded and then sent: both stood dark
until they played; «сделай как в [другом мессенджере] что бы сразу играл кружочек или нормально выглядел» ("make
it as in [another messenger], so that the circle plays at once or looks right"). The first frames a camera gives as
it starts are dark
until its exposure settles, and a circle showed its first frame. What changed: a circle shows its **cover**, a second
in (section 5, vectors `covers`), in the log, in a reply's quote, in the gallery and as the poster of its BEGIN, whose
tail iOS now writes with the tag's length and side (section 4); on iOS Play stands on a disc of `media-shade`, as on a
video, where it was the outline alone (Android had its dark disc already); iOS autoplays no circle while the system's
Auto-Play Video Previews is off; a tap on the circle of the preview pauses it and the next plays it on (section 1).
No packet and no field changes. The phones first: the desktop shows its first frame until its stage.

A video message, a "circle", is a short square video recorded in the conversation and shown round. This is the contract
the three clients follow for it: recording, the file, how it travels, how it plays, and the words. What the clients share
and can test is in `tools/video-messages/video_messages.py`, with its vectors in `video_message_vectors.json`
(`build_video_message_vectors.py`, checked by `design/check.sh`). Every client's tests read that file.

## 0. Decisions taken for v1

- **A circle is an MP4 file sent as any file is**, to a person or into a group, under the transfers, limits and rules
  of `docs/LARGE-FILES.md`. No packet is added and none changes.
- **What makes it a circle is the file id** (section 3), as the album tag is (`DESIGN-media-albums.md` 2.2 and 2.4): the
  32 bytes the sender chooses travel in every transport and in history sync, survive every resend, and every client
  keeps them, compares them and sends them back without parsing them. A client without circles shows the file as the
  video it is (an `.mp4` is a video to every client and to the push previews) and plays it as one. A name suffix was
  ruled out for the reasons of the albums contract: old clients show the whole name, and iOS drops a group file whose
  name and size a recent one had.
- **The length travels in the id**, so a circle not yet downloaded shows how long it is. A poster frame cannot travel
  (no field carries it): every client takes the picture of the file once it is here, its cover (section 5, v1.3; the
  first picture before it, and on the desktop until its stage). A group BEGIN in chunks may carry a small poster of it
  (section 4).
- **H.264 and AAC-LC in MP4**: the one pair every platform can encode with its own system codecs (iOS AVFoundation,
  Android MediaCodec) and every client can decode (the phones' players; the desktop's FFmpeg has the H.264 and AAC
  decoders and the MOV/MP4 demuxer). Opus in MP4 is out: the desktop's FFmpeg has no Opus decoder.
- **Saved Messages keeps circles too** (decided 13.12.2026, task 30): the button records a circle there as in any
  conversation, and the circle is kept as a saved file is, its tag the id it is kept under; nothing is sent (section
  4). Until then iOS and the desktop kept the button the microphone in Saved Messages.
- **The desktop records circles too** (decided 07.12.2026, after playback): the pictures coded by x264 itself, the
  library every desktop build already ships for the H.264 of calls, the sound by FFmpeg's own AAC encoder, the MP4
  written by the app's own box writer, as its voice notes are (section 7). The FFmpeg the desktop ships does not
  change.
- **No warm-up of the camera** (decided 22.12.2026, task 47): it never starts at the touch, which would light its
  indicator at every tap, and the file never starts late, which would lose the person's first words; the cover
  (section 5) hides the camera's dark start.

## 1. Recording on the phones

**The button.** The microphone at the end of the field (where a voice note is recorded today) becomes a two-way
button, as in another messenger, in every conversation: with a person, in a group and in Saved Messages:
- a short tap (released within 250 ms, without moving) switches it between the microphone and the camera (the
  `video` glyph), with a light haptic tick; the choice stays on this device until it is switched again;
- the button records what it shows, with the gesture the voice note has on that phone: hold to record, slide up to lock,
  slide towards the start edge to cancel (towards the left in a left-to-right interface, the right in Arabic);
- a client whose tap on the microphone did something else before (a hint to hold) shows that hint on the first
  switch instead, once.

**While a circle records** (held or locked):
- the live picture fills a circle in the middle of the screen, as large as fits (at most 320 pt or dp across), over a
  dimmed conversation;
- a progress ring around it fills in a minute, in `accent`, 3 wide; the time in tabular figures and a red dot in the
  field's row (the dot does not blink);
- "Slide to cancel" while held; once locked, Stop, the camera switch and Cancel (the trash glyph);
- the front camera first; **Switch camera** turns to the back camera and back, before the hold and on a locked
  recording, which goes on (a short freeze of the picture is allowed);
- the front camera's picture is shown mirrored, as a mirror is; **the file is not mirrored**, so writing behind the
  person reads right to whoever plays it. On the phones **Mirror video messages** (Settings > Chats, off by default;
  section 2) sends the front camera's file as the live circle shows it instead.

**The limits** (vectors `recordings`, `limits`):
- a recording that ends under a second (`min-ms`) is dropped, sending nothing;
- at a minute (`max-ms`) the recording stops: a held one is sent at once, a locked one goes to its preview;
- the finger lifted on a held recording sends it; Stop on a locked one opens the preview.

**The preview** (a locked recording only): the circle plays with sound, looping, in the middle of the screen; Send and
Delete (Delete asks nothing: recording again is as easy). Nothing goes until Send. A tap on the circle pauses it where
it stands and the next plays it on from there (v1.3, task 47; Send and Delete stay as they are); off the screen it is
silent and back on it plays on, unless a tap paused it, where on Android a screen over the conversation pauses it
until a tap (APP-13 a15, below). To a screen reader the circle is a button that says what it does, Pause while it
plays and Play while it is paused, in the words a circle in the log has for them, and its double tap is the tap.

**A call's screen** coming over the app drops a live voice note or circle, held or locked, with nothing said and
nothing sent, so that the finger lifted to answer sends nothing, as Android's going screen does; the preview of a
circle pauses with no sound and stays with its Send and Delete (APP-13 i25, 26.12.2026; on iOS
`CallScreen.willShow`). On Android any screen that comes over the conversation, a call's, a dialog or the recent
apps, holds the preview so (APP-13 a15, 29.12.2026, `CircleRecorder.away` from `onPause`): paused, it says Play and
keeps its Send and Delete, and with a call on its sound is off from then on, the file keeping its sound; back on the
conversation it stays paused until a tap. A circle stopped and still being finished when the screen comes over goes
on to its preview, held so; a live one is dropped as before. A circle stopped for its preview whose conversation goes
while it is finished (Back, another conversation, the screen built again) is not kept: its file is deleted, and
nothing is said; one let go to be sent still goes.

**Access.** The camera and the microphone are both needed. The first hold asks for what is missing (the camera first,
then the microphone); the answer comes after the finger has left, so a recording starts only while its hold is on and
the next hold records, as for the voice note (DESIGN.md "Files, voice and calls on the phone"). Denied, a hold says
**Khandaq needs the camera and the microphone to record a video message.** with Open Settings, and records nothing. A
camera that another app holds, or one that fails, says **The video message could not be recorded.**

**To a person who is offline** a circle is recorded and queued as any file is (it waits in the tray and goes when they
are back); in a group it goes as any group file; in Saved Messages it is kept at once (section 4).

**With a screen reader** the gestures have plain ways: the button's label says what it records ("Record a video
message" or "Record a voice message"), a custom action switches it ("Switch to voice messages", "Switch to video
messages"), and a double tap starts a locked recording at once, with Stop, Switch camera and Cancel as buttons. On iOS
(accessibility I-01, 23.12.2026) every activation through accessibility, no touch (`accessibilityActivate`, as
VoiceOver's double tap is), records so, not VoiceOver's alone, and two more custom actions record a voice note and a
circle at once, locked, whatever the button shows ("Record a voice message", "Record a video message"); a touch
switches it.

## 2. The file

- **Video:** H.264 (Baseline or Main profile, level 3.1 at most), square, `side-px` 480 by 480, `fps` 30 frames a
  second, the centre square of the camera's picture, upright (the turn applied to the pixels, not left in a rotation
  flag; see "Upright" below), at a target of `video-kbps` 1000 kbit/s and a peak of `video-max-kbps` 1200.
- **Audio:** AAC-LC, one channel, 48 kHz (44.1 where the phone records only that), `audio-kbps` 64 kbit/s.
- **Container:** MP4. The metadata of the camera is not written: no place, no date beyond the container's own, no
  device name.
- **Size:** about 8 MB a minute (`budget_bytes`: 7,980,000 bytes at the target, 9,480,000 at the peak), under the cap
  `cap-bytes`, 10 MiB. An encode that comes out over the cap is made once more at `retry-video-kbps` (600); still over,
  it is not sent and says **The video message could not be recorded.** A file over the cap that comes from someone is
  shown as an ordinary video.
- **The name:** `circle_` and 8 lower-case hex digits of 4 random bytes, `.mp4` (`file_name`): what a client without
  circles shows on the video.
**Upright** (task 30, 13.12.2026; `upright`, `preview`, vectors `uprights`). The file stands as the phone is held:
level with the horizon, the person's head up, whether the phone stands upright, lies on its side or stands upside
down; a phone lying flat keeps the turn it had. The picture as the camera's sensor gives it is turned clockwise by the
turn the system gives for a picture level with the horizon, by the camera's own connection where the platform has
one that takes it, else by the client, never mirrored; then its centre square is cut. Nothing of that turn is
assumed:
- **iOS**: the angle is `AVCaptureDevice.RotationCoordinator`'s `videoRotationAngleForHorizonLevelCapture` for the
  camera in use, and the video data output's connection takes it (`videoRotationAngle`): the system turns the pixels
  as each camera needs, front and back alike, and mirrors nothing; the live circle's layer takes the coordinator's
  `videoRotationAngleForHorizonLevelPreview`. Both follow the coordinator as the phone turns. Whatever the connection
  did not turn (an angle it does not take, or not yet) the writer turns: the angle less the connection's. Before iOS
  17, which has no coordinator, the angle comes from how the phone is held (`UIDevice`: upright 90, upside down 270, on
  its side 0 or 180, lying flat the last one) and the connection takes it as its `videoOrientation`; the live circle
  follows the screen. Before 13.12.2026 the connection was turned a fixed quarter from the sensor: right for most
  iPhone cameras held upright, a quarter to the side for a camera mounted otherwise (Apple: the Center Stage front
  camera of the iPhone 17 line) and for a phone held on its side.
  The camera at a side is the one a call takes there since 29.12.2026 (task 55, `OCTCameraChoice`): at the front the
  Center Stage front camera where the phone has one, a builtInUltraWideCamera by Apple's account, where the wide-angle
  camera was asked for alone. The session takes it first and its preset after it, only where it can take the preset
  with that camera; else the wide-angle camera takes its place with the preset, as before, else it takes the smallest
  format of 480 lines or more (`OCTCameraShape`). The shape of its pictures stays as it was, and the centre square is
  cut of whatever shape they come in.
- **Android**: the turn of the file is CameraX's turn of the bound camera for the rotation of how the phone is held
  (`CameraInfo.getSensorRotationDegrees` of the rotation an orientation listener reads while the camera records),
  applied to the picture as the sensor gives it; the live circle takes CameraX's turn for the screen (the Preview's
  target rotation follows the display). A SurfaceTexture fed by the camera carries the camera's own turn in its
  transform (and, for the front camera, a mirror, as a SurfaceView shows a preview: the camera service's buffer
  transform with the mirror mode AUTO): that part of the transform is taken out first, so the turn is applied once
  and nothing is mirrored. Before 13.12.2026 it stayed in and CameraX's turn came on top: a circle of a phone's camera
  came out turned, the front one mirrored too (the made-up source of debug builds has no transform, so it never
  showed).
- **The desktop**: a computer's camera gives its pictures upright; they are taken as they come, never turned.
- The front camera's picture is shown mirrored in the live circle and never in the file (section 1), unless Mirror
  video messages is on (below).

**Mirror video messages** (task 43, 22.12.2026; the phones; `sent`, vectors `uprights`: `mirrored_file`). Settings >
Chats > Mirror video messages, off by default (section 6). On, the front camera's file is what its live circle shows:
the upright picture mirrored left to right after its turn, then its centre square cut (the same square either way).
The back camera's file is never mirrored, whatever the setting, and nothing else changes: the file says nothing of it,
so whoever plays the circle sees it as it was written, writing behind the sender backwards, as the line under the
switch says. The setting is read as a recording starts and holds until it ends; each picture is mirrored by the camera
it came from, so on a locked recording Switch camera mirrors the front camera's and not the back one's. The preview
after Stop plays the file, so it shows what goes.
- **iOS**: the writer mirrors each picture after its leftover turn (`VideoMessageUpright.mirrored`) when the live
  circle shows it mirrored, which the camera reads from the port of the connection the picture came through (the front
  camera's); the connection itself still mirrors nothing, so the leftover turn stays the angle less the connection's.
- **Android**: the encoder's square of the file is mirrored about its middle (`CircleGeometry.fileSquare`) while
  CameraX says the live circle is mirrored (`TransformationInfo.isMirroring`, the flag that mirrors its view), told
  again with each camera it binds.
- **The desktop** has no such setting (SET-16): its file is never mirrored.

- Encoding uses the system's codecs only: iOS AVFoundation (`AVCaptureSession`, `AVAssetWriter`), Android Camera2 or
  the CameraX already in the app for the picture, `MediaCodec` for H.264 and AAC and `MediaMuxer` for the MP4, the
  square cut by OpenGL ES on the encoder's input surface. CameraX's `camera-video` would be a new dependency and is not
  used.

## 3. The tag: the file id of a circle

32 bytes (`write_tag`, `read_tag`; vectors `tags_written`, `tags_read`):

| offset | size | field |
|---|---|---|
| 0 | 3 | magic `4B 51 56` ("KQV") |
| 3 | 1 | version `01` |
| 4 | 4 | length in milliseconds, big-endian, 1000 to 60000 |
| 8 | 2 | side in pixels, big-endian, 1 to 2160 |
| 10 | 1 | flags: bit 0, the circle is forwarded and its line follows, its bytes 12 to 19 its forward id (docs/DESIGN-forward-multi.md 5.1, 15.12.2026); bit 1, the circle is in a topic of the group, its bytes 20 to 27 the topic's id (docs/DESIGN-group-topics.md 12.4, 24.12.2026); bits 2 to 7 are 0 when sent and ignored when read |
| 11 | 1 | 0 when sent, ignored when read |
| 12 | 20 | random, made anew for each circle |

**Reading.** An id is a circle's when bytes 0 to 3 are `4B 51 56 01`, the length is 1000 to 60000 and the side 1 to 2160;
anything else is an ordinary id. A tag of another version is an ordinary id here: a later version comes with its own
rules. The album tag (`4B 51 41`) is never a circle's, and a circle is never an item of an album.

**What a client shows** (`kind_of`, vectors `kinds`): a circle when the id reads as one, the name is a video's by the
rule every client already has (`kind_of_name`: the extension `mp4`, any case) and the size is 1 byte to the cap; else
what the name says (a voice note, a video, a photo, a file), exactly as today. A random id reads as a circle's once in
2^32 at most, and only on an `.mp4`: then a video is shown round.

**Where the tag goes:** where the album tag goes (`DESIGN-media-albums.md` 2.2): the Tox file id of `tox_file_send` to a
person, the 32 bytes at `[8..39]` of the group file packets, copied into history sync; in Saved Messages the id the
saved file is kept under (task 30). The sender passes it as the
album sender does; Send again and every resend pass the same id. Forwarding a circle (the phones) sends a new circle:
a new tag with the same length and side.

## 4. How it travels

- **To a person:** a Tox file transfer as any file (`docs/LARGE-FILES.md`).
- **In Saved Messages** (task 30): nothing travels. The file is kept on this device as any saved file is
  (`docs/LARGE-FILES.md` section 4: moved or copied into the saved files, a copy over a second says it saves), with the
  tag as its id, and it stands as one of ours: round, its cover (section 5), autoplayed and played with sound as in a
  conversation, with no transfer ring and no unread dot, its plate as any saved file's. Forward of a circle into Saved Messages
  keeps a new circle there, as into any conversation (section 6).
- **In a group:** a v1 group file. A circle is at most 10 MiB, under the 200 MiB of v1, so `LargeFileRules.GROUP_V2_SEND`
  (off) never comes into it, and every member gets it. When it goes in chunks its BEGIN carries the tail of
  `docs/LARGE-FILES.md` section 11.3 with the tag's length and its side as width and height, and a poster of its cover
  (section 5, v1.3; of its first frame before it, and on the desktop until its stage); a receiver ignores a tail on a
  circle's id that says another length or side, and the tag decides. Until v1.3 iOS wrote the file's own length and
  shape there, which a receiver ignored as it should; its tail now says the tag's (objcTox `OCTBeginTail`, by the id).
- **Automatic download:** the rule of `docs/LARGE-FILES.md` section 2 for any file: it comes by itself under Always and
  under Wi-Fi only on Wi-Fi, up to the phone limit; under Never it waits for a tap. It is not a voice note there.
  Khandaq Community: only on a tap, as every file of another member.
- **History for new members** (`docs/DESIGN-history-new-members.md`): as any file that is not a voice note.
- **Push previews** (`docs/PUSH_PREVIEWS.md`): the kind `video`, as any `.mp4`; the push contract does not change, so
  the notification says what it says for a video.
- **Replies, reactions, delete, read receipts, the push event key:** by the file id, as for any file.

## 5. Playback

**In the conversation** a circle is a round tile with no bubble around it:
- 200 across on the phones (pt or dp), 240 on the desktop; on the start side for theirs and the end side for ours, as
  bubbles stand; its meta (the time, our marks) on a `service-plate` at its lower end corner; a reply header or a
  forwarded line, when it has one, on a plate above it;
- before it is here: `sunken`, the length from the tag in the middle (tabular figures), the size, and Download or the
  transfer's ring, as a file shows them;
- once here: its cover, then **autoplay, muted and looping, while it is at least half on screen**. At most one
  circle autoplays, the one nearest the end of the log; none when the system asks for reduced motion, in Low Power
  Mode (iOS), while Auto-Play Video Previews is off (iOS, Settings > Accessibility > Motion; v1.3), in Battery Saver
  (Android), or while the window is not active (the desktop). Then it shows its cover with a play mark: the glyph of
  Play in `fixed-white` on a dark disc (iOS a disc of `media-shade` the size of a control, 36, as on a video,
  design/DESIGN.md "Play on a video"; Android its own), never the outline alone, which a light picture hid (v1.3).

**The cover** (v1.3, task 47; `cover_ms`, vectors `covers`) is the picture a circle shows wherever it stands still: its
tile before and between plays, a reply's quote, the gallery, the poster of its BEGIN. It is the frame a second in, or
the middle of a circle shorter than two seconds, decoded at that time exactly, never at a sync frame before it, which
may be the first; the first frame when that one is blank by the rule of `docs/LARGE-FILES.md` section 11.1 (the spread
of its brightness under 6 of 255) or cannot be read, and when the length is not known. The first frames a camera gives
as it starts are dark until its exposure settles; dark is not blank, so the first frame stood as the picture until
v1.3. The length read is the file's own, as the player reads it. Android `VideoPreview.coverOf`, iOS
`ChatFileMediaLoader.cover` and objcTox's tail of a circle; each keeps the cover apart from the picture of the same file
as a video.

**A tap plays it with sound** from the start: it grows to 280 across on the phones and 320 on the desktop (with reduced
motion, at once), a progress ring in `accent`, 3 wide, runs around it, and the time left counts down on its plate. A
second tap pauses; scrolling it away, playing another one or leaving the conversation stops it and it shrinks back.
**A recording** that starts, of a voice note or of a circle, silences a circle that plays with sound at once, as the
microphone would hear it, and nothing follows it (`PLAY-NEXT.md` e13): it pauses where it stands, as a second tap
pauses it (iOS, and the voice note of Android and of the desktop since 12.12.2026), or stops (the circle recording
of Android and of the desktop, its camera taking the place); a muted autoplay, which makes no sound, may go on.
Sound follows the voice note's way of playing on each platform (iOS the playback session it uses; Android the
media stream; the desktop OpenAL).
**One of ours is here while it goes** (its file is on the device): a tap plays it as above, the ring of its transfer
under its play mark until it plays; nothing on the tile stops its sending, the menu's Delete does (`MESSAGE-MENU.md`
2.2); one that failed is sent again by a tap (iOS `ChatCircleCell.middleAction`, Android
`AirFileEntry.circleBinding`; the desktop since 12.12.2026, where a tap had stopped it).

**One after another** (task 29, 10.12.2026): a circle or a voice note that plays to its end on its own starts the
next voice note or circle below in the conversation, as `docs/PLAY-NEXT.md` says (MED-24).

**Played or not:** a circle of theirs not yet played with sound to its end has the unread dot (`accent`, 8 across) at
its end edge, as another messenger does; it is a mark of this device only and nothing is sent. Ours shows the
delivery marks any file shows.

**Elsewhere:**
- the chat list says **Video message** with its length ("Video message, 0:12"; in a group
  "Member: Video message, 0:12");
- a reply quotes it as a small circle (its cover, round, 32 across) and **Video message**;
- the notifications follow the push kind `video` (section 4).

**The desktop plays circles in the app** (no new dependency): the frames with its FFmpeg (the H.264 decoder, the MOV/MP4
demuxer, `libswscale`), the sound with the AAC decoder into OpenAL, which its calls and voice notes already use; FFmpeg's
resampler is not in its build, so the decoded float samples are turned into 16-bit by the client. Other videos play
in its viewer with the same libraries since MED-04 (10.12.2026); a circle keeps its round player in the conversation.

## 6. The rest

- **Save to the phone's gallery:** as a video (the phones). **Forward:** a new circle (section 3; the desktop forwards
  nothing), into Saved Messages too. **Delete:** as any file, a saved one as any saved file.
- **Hide emoji of living beings** (SET-03) is about emoji only. A circle is the person's own camera: no setting hides
  it, and none is added.
- **Mirror video messages** (task 43, SET-16; the phones): Settings > Chats, after Colored names in groups, a switch
  on a card of its own with its line under it (section 8), off by default. A setting of the device, as the other rows
  of Chats: no backup of the profile carries it (`PROFILE-BACKUP.md` section 5), and the second space keeps its own
  (`DESIGN-spaces.md` 3.1). The desktop has none yet (phones first).
- **Accessibility:** a circle is one element: "Video message, 0:12, from Sender" (theirs), "Video message, 0:12" (ours),
  "not played yet" while it is not; actions Play and Pause; its autoplay says nothing. The recording button as in
  section 1. Sizes do not grow with the text size; its plate's text does.
- **Right to left:** the tile on the start side for theirs; slide to cancel towards the start edge; the picture never
  mirrors for the interface, only the front camera's preview, as a mirror (and its file with Mirror video messages on,
  in any direction of the interface).
- **Privacy:** recording happens only while the hold or the lock is on; the camera is released the moment it ends.
  Nothing of a circle is written before Send but its own file in the app's private storage, deleted on Delete or
  Cancel; on Android also as its conversation goes, and one an app stopped before left as a conversation next opens
  (APP-13 a15). Logs name no path, no file name and no length of a person's circle beyond the step that failed.

## 7. The desktop: what its build has, and how it records

Measured on the build scripts at `59aaee991`, and again at `256da196c`:
- Qt Multimedia is not linked (`cmake/Dependencies.cmake`); the camera comes from FFmpeg's `libavdevice`
  (`video/camerasource.cpp`: AVFoundation, DirectShow, V4L2), the microphone from OpenAL.
- macOS releases (`scripts/build-macos-deps.sh`; `buildscripts/build_ffmpeg.sh` is the qTox CI path on macOS, which
  the monorepo does not run): encoders `aac, libx264`; muxers none; VideoToolbox off on purpose.
- Windows (`buildscripts/build_ffmpeg.sh`): encoders `aac` only; muxers none; decoders `aac, h264, mjpeg, rawvideo`
  (and `hevc` since MED-04, 10.12.2026); demuxers `h264, mjpeg, mov`. x264 (build 165) is in the image for toxav, and `libx264-165.dll` ships.
- Linux (`buildscripts/build_ffmpeg_linux.sh`): encoders `aac, libx264`; muxers none; decoders as above with `hevc`;
  demuxer `mov`.
- About 40 FFmpeg advisories are waived in `security-waivers.json` on the fact that no muxer is built.

So the desktop records without changing its FFmpeg (decided 07.12.2026, task 26):
- **the pictures** by x264 itself (`x264_encoder_open`, as toxav calls it), linked through pkg-config as vpx is: the
  same file the bundle, the installer and the AppImage already carry for calls. H.264 Main at level 3.1, 480 by 480,
  30 frames a second, ABR at 1000 kbit/s held under 1200 by a VBV of 1200 kbit, no B pictures, a picture that needs
  no other every two seconds, one thread, lengths before the units (`AirCircleEncoder`);
- **the sound** by FFmpeg's own AAC encoder, as a voice note's: AAC-LC, one channel, at the microphone's rate (48 kHz
  where it gives that), 64 kbit/s;
- **the file** by the app's own box writer (`AirMp4::Boxes`, shared with the voice notes): `ftyp` (isom), `moov`
  first (the pictures as track 1 with `avc1`/`avcC`, the sound as track 2 with `mp4a`/`esds` and the edit list of the
  voice notes), then `mdat`, the two interleaved a second at a time; no times, no `udta`, no metadata;
- **the camera** of calls (`CameraSource`), its centre square scaled to 480, not mirrored in the file and mirrored on
  the screen; Switch camera turns to the next camera that is not a screen. **The microphone** of calls, every frame
  heard. The microphone is the clock: the recording starts with the first picture, and for each 30th of a second of
  sound the latest picture is coded, so the pictures last as long as the sound;
- over the cap the pictures are decoded with FFmpeg's H.264 decoder and coded again at 600 kbit/s (section 2);
- the tag says the length the file says (its `mvhd`), so the tail of a group's BEGIN made from the file says the
  same (`docs/LARGE-FILES.md` 11.3).

**The button on the desktop** is the phones' (section 1), with a mouse: a click (let go within 250 ms without moving)
switches it between the microphone and the camera, kept on the computer; held, it records what it shows and let go it
sends; slid up 48 px it locks, slid 96 px towards the start edge it cancels. Enter, Space and a screen reader start a
recording locked at once; its menu offers the switch; its tooltip says what a click and a hold do. A click recorded a
voice note on the desktop before, so the first switch says so once ("Hold to record. Click to switch between voice and
video messages.") and the button lights up a moment at every switch. While held, a lock stands above the button and
the row says "Slide to cancel"; locked, a voice note keeps the bar it had (the cross, the pause, Send), a circle has the
trash, its red dot and time, and Stop; Stop shows the preview (it plays with sound, looping) with the trash (Delete)
and Send. To a person offline no recording starts, as for a voice note. In Saved Messages the button is the same
(task 30, 13.12.2026; it stayed the microphone there before) and a circle is kept as a saved file, with its tag.

## 8. Words

Four languages now (task 25 adds more later); the Arabic and Chinese ones wait for proof-reading.

| Where | English | Russian | Arabic | Chinese |
|---|---|---|---|---|
| The kind | Video message | Видеосообщение | رسالة فيديو | 视频消息 |
| The chat list | Video message, %1 | Видеосообщение, %1 | رسالة فيديو، %1 | 视频消息，%1 |
| The button | Record a video message | Записать видеосообщение | تسجيل رسالة فيديو | 录制视频消息 |
| | Record a voice message | Записать голосовое сообщение | تسجيل رسالة صوتية | 录制语音消息 |
| | Switch to video messages | Переключить на видеосообщения | التبديل إلى رسائل الفيديو | 切换到视频消息 |
| | Switch to voice messages | Переключить на голосовые сообщения | التبديل إلى الرسائل الصوتية | 切换到语音消息 |
| Recording | Slide to cancel | Сдвиньте для отмены | اسحب للإلغاء | 滑动取消 |
| | Switch camera | Сменить камеру | تبديل الكاميرا | 切换摄像头 |
| | Stop | Остановить | إيقاف | 停止 |
| Access | Khandaq needs the camera and the microphone to record a video message. | Khandaq нужен доступ к камере и микрофону, чтобы записать видеосообщение. | يحتاج Khandaq إلى الكاميرا والميكروفون لتسجيل رسالة فيديو. | Khandaq 需要使用摄像头和麦克风来录制视频消息。 |
| Failure | The video message could not be recorded. | Не удалось записать видеосообщение. | تعذّر تسجيل رسالة الفيديو. | 无法录制视频消息。 |
| A screen reader | Video message, %1, from %2 | Видеосообщение, %1, от %2 | رسالة فيديو، %1، من %2 | 视频消息，%1，来自 %2 |
| | Not played yet | Ещё не просмотрено | لم يُشاهَد بعد | 尚未播放 |
| Settings > Chats (the phones) | Mirror video messages | Зеркальные видеосообщения | رسائل الفيديو كما في المرآة | 镜像视频消息 |
| | Video messages from the front camera are sent mirrored, as you see yourself while recording. Writing behind you then reads backwards. | Видеосообщения с фронтальной камеры отправляются зеркально, как вы видите себя при записи. Надписи за вами при этом читаются наоборот. | تُرسل رسائل الفيديو من الكاميرا الأمامية معكوسة كما ترى نفسك أثناء التسجيل. وتظهر الكتابة خلفك عندئذٍ مقلوبة. | 前置摄像头录制的视频消息将以镜像发送，与你录制时看到的自己一致。你身后的文字会左右颠倒。 |

Send, Delete, Cancel, Play, Pause, Download and Open Settings keep the words the clients have.

## 9. Tests every client adds

- `video_message_vectors.json` whole: `tags_written` (exactly), `tags_read`, `kinds`, `names`, `recordings`,
  `budgets`, `lengths`, `covers`, against the client's port; `uprights` through the client's own turning step: a
  picture with the vector's four corners as the sensor gives it, turned by its turn, makes a file with the vector's
  corners for both cameras and every turn, and the live circle of the front camera is mirrored (the phones; the
  desktop: the turn 0). Mutants the tests catch: no turn, a fixed quarter turn, the file mirrored, and on Android the
  surface's own turn applied with CameraX's on top. With Mirror video messages on (the phones, task 43), the same
  step makes `mirrored_file` for both cameras and every turn: the front camera's file is its live circle, the back
  camera's the file of before; off, nothing changes. Mutants: no mirror, the back camera mirrored too, the mirror
  before the turn.
- On the client's own path: a circle it writes is H.264 and AAC in MP4, square at 480, at most the cap, its id a tag
  whose length is within 100 ms of the file's own and whose side is the file's; a circle under a second sends nothing;
  the minute stops a recording; a circle of theirs before and after download (the length from the tag, then its
  cover: a file dark for its first second shows the frame a second in, one of 1.5 s its middle, one blank a second in
  its first frame; the BEGIN of one of ours in a group carries that cover with the tag's length and side, and one that
  is no circle its first frame); a tap on the circle of the preview pauses it and the next plays it on; autoplay off
  with reduced motion, in the power savers and, on iOS, with Auto-Play Video Previews off; one autoplay at a time; a
  tap with sound and the ring; the unread dot until played to the end; the chat list's and the reply's words; an
  `.mp4` with an ordinary id stays a video; a circle sent to a client without circles is a video there (the old
  client's behaviour, by reading); a circle recorded in Saved Messages is kept with its tag, nothing sent, and stands
  round as ours.
- Red on the old code or on mutants, then green, with numbers.

A circle's file and the id it is sent with can be checked against section 2 and the tag rule above with
`python3 -I tools/video-messages/check_circle_file.py FILE --id <64 hex>`. It reads the headers only (the boxes, the
sample entries, the AAC config, the metadata keys) and names each rule a file breaks: an MP4 that begins with `ftyp`,
no place, date or device name, H.264 Baseline or Main at level 3.1 at most, 480 by 480 in the sample entry and the track
header with no turn in its matrix, at most 30 pictures a second (with one of slack; fewer is not checked), AAC-LC with
one channel at 48 or 44.1 kHz, at most the cap, the tag's length within 100 ms of `mvhd` and its side the file's. With
`--sender desktop` it checks what section 7 adds for the desktop's own files too (`moov` before `mdat`, no `udta`);
without it the order of the boxes is told, not checked. `design/check.sh` runs its self-test: a sample of the desktop's
encoder (`samples/`) keeps every rule, and one mutation of its headers or of its id for each rule breaks that rule alone.

## 10. Not in v1

Pausing a recording; a seek bar on a circle; telling the sender a circle was played; a push kind of its own; circles
in Khandaq Community's history.
