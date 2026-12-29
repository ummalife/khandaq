# The quality of calls and their settings (owner's item of 30.11, CALL-05)

What a 1:1 call sends and how it is cleaned up, on Android, iOS, macOS, Windows and Linux, and the call settings every
client shows. The owner asked for better sound and picture in calls; CALL-05 of [PARITY-settings.md](PARITY-settings.md)
says the settings differ: no echo switch on Android, no noise reduction on the desktop, one switch on iOS.

Status: **contract, 4 December 2026.** The lead decided the forks F1 to F5 the same day (section 6). It rests on a
read-only audit of `origin/master` 1d034e6eb; nothing was built, called or recorded. It continues the merged work on
calls: #357, #429, #433, #436, #437, #446, #471 (echo cancellers, playout buffers, in-band FEC decoding, VP8 at a
constant rate).

Short names: ZF is the toxav fork the desktop vendors (`khandaq-desktop/buildscripts/toxcore/toxav/`) and Android
builds from the same commit with the `patches/apply_khandaq_*.py` scripts; IT is the toxav of iOS (TokTok v0.2.18 with
local patches, `khandaq-ios/local_pod_repo/toxcore/toxcore/toxav/`).

## 1. What a call does today

| | Android | iOS | Desktop |
|---|---|---|---|
| Opus bitrate | 64 kbit/s (setting 64 / 20 / 8) | 48, fixed, no setting | 64 (setting 64 / 32 / 16 / 8) |
| Frame | **40 ms** | 20 ms | 20 ms |
| Opus expected loss, FEC | **2 %**, FEC on | 10 %, FEC on | 2 %, FEC on |
| VBR, DTX | CBR, DTX off | **VBR** (libopus default), DTX off | CBR, DTX off |
| Lost frames | FEC copy, then PLC (#436) | the same (#446) | as Android |
| Echo, noise, level | WebRTC AECM + NSx, RNNoise, own AGC; **forced on at every call** | Apple VoiceProcessingIO (echo, noise, level together) | SpeexDSP echo, denoise -20 dB, AGC; **all three only while echo cancellation is on** |
| Playout | 40 to 200 ms adaptive | 20 to 300 ms adaptive | 40 to 240 ms adaptive |
| Video codec | VP8 (forced) | VP8 | VP8 to iOS; H.264 to the desktop and to Android, whose toxav announces it |
| Video start, cap | **3000 kbit/s on Wi-Fi**, 1000 on mobile, cap about 4500 to 6000 | 600, 150 to 1200 | 600, cap 1200 |
| Video adaptation | ZF: +20 kbit/s per clean report (200 ms), down with loss | own: +10 % every 2 s after 4 s clean, down at 10 % loss | ZF, as Android |
| Camera | "Standard" and "HD" are both **1280x720**, "Full HD" 1920x1080 | 960x540 preset, no setting | 640x480 unless a mode is saved; frames scaled to at most 1280x720 |
| VP8 keyframes | first, every 6 s, on request; auto every 100 frames | first, on request; auto every **40** frames | as Android |

Defects the audit found (each spot-checked in the code):

- Android: "Automatic microphone level" and "Reduce background noise" are overwritten when a call starts
  (`CallingActivity.applyCallAudioProcessing` forces AEC, RNNoise and AGC on): in a call they do nothing.
- Android: "Microphone boost" and "Boost lowers the volume" write `wanted_mic_gain*`, which nothing reads
  (`native-audio-jni.c:196-198, 1264-1310`).
- Desktop: turning echo cancellation off also turns noise reduction and the level control off, and the three run only
  once the far end plays (`openal.cpp:868-869, 1118-1121`).
- Desktop: opening Settings > Calls with no saved camera mode selects and saves the middle mode of the list
  (`avform.cpp:440-447`): looking at the page changes what the camera sends.
- No client changes the audio bitrate during a call; `toxav_audio_set_bit_rate` is unused everywhere. In ZF the bit rate
  callbacks are stored and never called, so Android's bit rate handler never runs.

## 2. Changes to what is sent

| # | Client | Today | New | Why |
|---|---|---|---|---|
| AU1 | Android | 40 ms frames | **20 ms** | The other clients send 20 ms. A 40 ms frame waits 20 ms longer before it is sent, every call long; in a run of lost packets only the last comes back from the FEC copy, and each one before it is 40 ms made up by PLC instead of 20. |
| AU2 | ZF (desktop, Android patch script) | expected loss 2 % | **10 %**, as IT and upstream toxav | libopus quantises the in-band FEC copy more coarsely the lower the expected loss: `LBRR_GainIncreases = max(7 - 0.4 x loss, 2)` (`silk/control_codec.c`, v1.3.1), 7 at 2 %, 3 at 10 %; since #436 and #446 the receivers decode that copy. To be confirmed on the bench (section 5) before it ships. |
| AU3 | IT (iOS) | VBR | **CBR**, `OPUS_SET_VBR(0)`, as ZF | One behaviour on the wire. The sizes of VBR packets follow the sounds spoken and reveal words through the encryption (Wright et al., "Spot me if you can", IEEE S&P 2008). Same bitrate, no cost. |
| AU4 | all | DTX off | DTX stays off | The same leak, and the toxav queues count the missing sequence numbers as loss. Written down so it is not "fixed". |
| AU5 | all | 64 / 20 / 8, 48 fixed, 64 / 32 / 16 / 8 | **High 64, Medium 32, Low 16** on every client, **64 by default** (F1) | One list. Opus carries full-band speech at about 28 to 40 kbit/s; 16 is wideband; 8 is narrowband and was the default of no client. |
| VI1 | Android | starts at 3000 (Wi-Fi) or 1000, cap 4500 to 6000 | **starts at 600, cap 1200** (F3), floor 150 | As iOS and the desktop. ZF climbs 100 kbit/s a second on a clean link (600 to 1200 in about 6 s); starting at 3000 sends the first keyframes at that budget before any loss report, often through a TCP relay. |
| VI2 | Android | Standard = HD = 1280x720, Full HD | **Standard 640x480, HD 1280x720**; Full HD goes, a saved Full HD reads as HD | Standard was HD. Under a cap of 1200 to 1500 kbit/s 1080p only costs the phone; the desktop also scales to 720p at most. |
| VI3 | iOS | 960x540 preset, no setting | **Standard 640x480 (the default, F4), HD 1280x720** (presets) | CALL-05 lists camera resolution; iOS has none. |
| VI4 | IT (iOS) | VP8 keyframe every 40 frames | **every 100 frames**, as ZF; first and requested keyframes as today | A VP8 keyframe of a busy picture is about forty average frames (#446): one every 1.3 s at 30 fps is a burst every 1.3 s. |
| VI5 | Desktop | opening Settings saves a camera mode | **only the person's choice is saved** (signals blocked while the list fills) | The default of 640x480 stays until someone picks a mode. |

Not changed: the codecs (VP8, and H.264 from the desktop to the desktop and to Android), the echo engines, the
playout buffers, the VP8 constant rate and buffers, cpu-used per platform, the FEC and PLC receive paths.

## 3. CALL-05: the call settings of every client

One section, Settings > Calls, with these rows in this order. "System" marks what the platform decides.

| Row | Android | iOS | Desktop | Default |
|---|---|---|---|---|
| Audio quality: High 64, Medium 32, Low 16 kbit/s | the list (new values) | new | the list (Very low 8 goes) | High 64 |
| Echo cancellation | **new**: AECM and NSx | "Echo cancellation and noise reduction": VoiceProcessingIO on or off (Apple bundles them; noise cannot be turned off alone) | as today, but it no longer takes noise and level with it | on |
| Noise reduction | made real: RNNoise | in the row above (system) | **new**: the SpeexDSP denoiser, also with echo cancellation off | on (Android's was off and calls ignored it) |
| Automatic microphone level | made real: the own AGC | **new**: `kAUVoiceIOProperty_VoiceProcessingEnableAGC` | **new**: the SpeexDSP AGC | on |
| Microphone level, voice threshold | removed: the boost rows never worked (F2) | system | as today (-30 to +30 dB, 0 to 0.4) | 0 dB, 0 |
| Camera quality (section 8; Camera resolution before it) | HD, Full HD (28.12.2026) | HD, Full HD (28.12.2026) | HD, Full HD (29.12.2026) | HD; Standard 640x480 before section 8 |
| Microphone, speaker, camera | system (CALL-06) | system | as today | |

Each switch is read when a call starts; changing it in a call takes effect at the next call, and the row says so
under it. No hidden debug toggle decides what a call does. The desktop is the exception for its three switches (read
from the code, 10.12.2026): `OpenAL::setEchoCancellation`, `setNoiseReduction` and `setAutoMicLevel` act on the call
that runs, so their lines say nothing of the next call; its audio quality is taken as a call starts (`toxav_call`,
`toxav_answer`) and says so. The words of the lines: PARITY-settings.md "One order, one set of names", Calls.

## 4. Order of the work

One commit per client and group of items, each with the unit test that is red on the code before it (the lead, 4
December):

1. Android: the forced echo, noise and level (the switches of section 3), the dead boost rows (F2), 20 ms frames (AU1),
   the quality list (AU5), the video start and cap (VI1), the resolutions (VI2).
2. Desktop: the separate noise and level switches, the preprocessor run without echo cancellation, the quality list
   (AU5), the camera mode saved only on a choice (VI5).
3. iOS: CBR (AU3), the keyframe distance (VI4), the Standard and HD setting (VI3), the quality list (AU5), the
   level row, the stale comment in `OCTAudioEngine.m:531-537`.
4. The toxav fork last: the bench of section 5 first, then AU2 if the bench shows the gain; one commit for the
   desktop tree and the Android patch script (`scripts/check-toxav-calls.py` keeps them one text).

PARITY-settings.md: CALL-05 `yes` per client in its commit; Android's note says the manual gain is the desktop's only
(F2).

## 5. How it is checked (no microphone, camera or sound)

- **Bench** (new, `scripts/check-call-opus.py`, CI): libopus 1.3.1 as Android and iOS build it; the synthetic speech
  of `scripts/android_call_audio_harness.c`; each client's encoder settings (20 or 40 ms, loss 2 or 10 %, CBR or VBR);
  loss traces of 0, 5 and 15 % random and in bursts, 60 ms jitter (within the receivers' buffers, so only lost packets
  are missing); decoding through the ZF and IT receive logic. It reports frames matched, segmental SNR, log-spectral
  distance, bytes sent, the spread of packet sizes and the CELT-only packets (which carry no FEC copy). AU2 ships only
  if it recovers more speech at 5 and 15 % and nothing less at 0 %; AU3 makes the packet sizes constant; AU1 halves
  the speech a lost packet takes.
- **Unit tests** per client: the quality list and its bitrates, the switches read at call start (red today on
  Android, where the forcing ignores them), the camera mapping (red today: Standard is 720p), the video start and
  cap, the desktop page that saves no mode by itself (red today), iOS VP8 keyframe distance.
- The existing checks stay green: `check-android-call-audio.py`, `check-ios-toxav-media.py`, `check-toxav-calls.py`,
  the desktop `echocanceller_test`, `openal_test` and `coreavcalls_test` (two nodes, audio both ways).
- A call to the demo bot on the emulator without sound, only to see that a call still connects. Nobody else is called.
- Not checkable here: how it sounds and looks to a person. Owner's hand checks: an Android-to-iPhone call on Wi-Fi and
  on mobile data, speaker and earpiece; each switch off and on; HD on both.

## 6. Decisions (the lead, 4 December 2026)

- **F1**: High 64 kbit/s by default, with High 64, Medium 32, Low 16 on every client.
- **F2**: Android's microphone boost rows go; they never worked. A manual microphone level stays on the desktop only,
  where microphones differ widely; PARITY says so.
- **F3**: a video cap of 1200 kbit/s on every client (Camera quality's ceilings since task 55, section 8).
- **F4**: Standard 640x480 by default, HD selectable (HD by default and Full HD since task 55, section 8).
- **F5**: lowering the audio bitrate under sustained loss is the second round.
- **AU2** ships only once `scripts/check-call-opus.py` shows the gain at 5 and 15 % random loss and in bursts. The
  bench (5 December) does not show it, so zoff's toxav keeps 2 %. At 2 % the synthetic speech goes out at 64 and 32
  kbit/s almost all CELT-only (1483 and 1481 packets of 1500), which carries no FEC copy; at 10 % it is all SILK or
  hybrid, so the copy is there (at 15 % and 64 kbit/s, 98 % of frames play as the lossless stream plays them, against
  87 %) but the primary frame pays on every packet: log-spectral distance 2.23 to 3.24 dB without loss and worse at
  every loss, segmental SNR worse at 0 %, 5 % and in bursts. Encoded as a voice libopus is sure of (the signal hint,
  both SILK or hybrid), 10 % gains 0.1 to 0.6 dB of SNR and, except at 16 kbit/s and 15 %, loses 0.06 to 0.5 dB of
  log-spectral distance: the two measures disagree, and a listening measure (PESQ, ViSQOL) is not available here. 16
  kbit/s at 15 % is the only case better by one measure and no worse by the other.
- **AU3** is approved for the privacy reason.

## 7. Open for the second round

- **Adaptive audio bitrate** (F5): lowering the audio bitrate under sustained loss, and raising it back.
- **Expected loss, one value on the wire**: iOS keeps expecting 10 % and zoff's toxav 2 % (decided 5 December). The
  bench shows the difference but cannot say which sounds better: at 2 % the synthetic speech goes out at 64 and
  32 kbit/s almost all CELT-only, with no FEC copy, at 10 % it is SILK or hybrid with the copy, and segmental SNR and
  log-spectral distance disagree on which plays more speech. Changing either side without a listener measure would
  be a blind change. Needs PESQ or ViSQOL in `scripts/check-call-opus.py`, or a listening test, first.

## 8. Camera quality, HD or Full HD (task 55, 28.12.2026)

HD by default and Full HD (1920x1080) by choice, kept and applied; where the device cannot give Full HD, the choice
says so. It covers the camera of the app (the videos recorded in it; circles keep 480 lines, 8.3) and the picture a
video call sends, which still sends no more than the network carries (the adaptation of section 1). Android first and
iOS next, 28.12.2026; the desktop after the phones, 29.12.2026, with its call, its video (MED-07) and its circle.
The desktop sends the whole picture of its camera, as before, and no longer fits it into 1280x720; how the window of
a call shows a picture of another shape (Fill, the rule of the call stage on every client) is not changed here. On a
client that has it, it takes the place of the camera row of section 3 and of F3 and F4 (section 6).

**The row.** Settings > Calls > Camera quality, a segment of HD and Full HD, with the line "For calls and for videos
you record in Khandaq. Full HD is sharper and takes more data; a call still sends what the network carries. Applies
from the next call." Android keeps the key `video_cam_resolution`: "2" reads as Full HD, any other value (the "0" of
Standard, "1", one that cannot be read) as HD, written back as "1". iOS keeps the key `KhandaqCallVideoResolution`:
"fullhd" reads as Full HD, any other value (the "standard" of Camera resolution, "hd", none) as HD
(`OCTCameraQuality`). The desktop has a key of its own, `Video/cameraQuality`, written "hd" or "fullhd" as on iOS:
"fullhd" reads as Full HD, any other value or none as HD (`Air::CameraQuality`). Its Camera resolution
(`Video/camVideoRes`) no longer sets a camera, a 1080p kept there neither; it keeps the mode of a screen shared in a
call, whose list stands under the device, with no name of its own, for a screen alone.

**In a call going on** nothing changes, as the line says: neither its camera, nor its ceiling, nor the top of its
ladder. On the desktop a choice made then opens the camera at its size once no call with a person is left; out of a
call it opens it at once, and the preview of Settings shows it.

**Where Full HD is not available.** The camera of calls is the front one, else the first at the back, as a call opens
it. Where its sizes for a preview hold no 1920x1080 (camera2 gives them without opening the camera or asking for a
permission), Full HD stands greyed in the segment and takes no tap, the line "Full HD is not available on this
device." stands under the segment, and a Full HD kept from before acts as HD. On iOS the camera's device says whether
it takes the session preset of 1920x1080 (`AVCaptureDevice`, asked once: no capture session, no permission, no
question to the person), VoiceOver says the option dimmed, and the simulator, which has no camera, has no Full HD.
Of the front camera that stands upright, Full HD is a square format of 1920 or larger in 9x16 (8.5).
On the desktop the camera of calls is the Video device of Settings > Calls; it gives Full HD where its modes hold
1920x1080 at 24 to 60 frames a second (`CallVideoMode::givesFullHd`; the modes are read from the device, which is
not opened for them). Full HD stands in `ink-3` there and takes neither a click nor an arrow; a computer with no
camera has no Full HD. For a screen shared in a call Full HD stands as a choice, and acts where the screen has 1080
lines or more.

| | HD | Full HD |
|---|---|---|
| The camera of a call opens at | 1280x720, else 640x480 | 1920x1080, else 1280x720, else 640x480 |
| A call's video climbs to, on Wi-Fi and on a network the phone does not name | 2000 kbit/s | 4000 kbit/s |
| A call's video climbs to on a mobile network | 1000 kbit/s, 400 on a link under 1500 (as before) | the same |
| A video recorded in the app | into 1280x720, at 2000 kbit/s | into 1920x1080, at 4000 kbit/s |

On iOS the front camera that stands upright opens at a square in 9x16 in place of these presets (8.5).

A call's video starts at 600 kbit/s as before (VI1). A network the phone does not name took the mobile ceiling; it
takes the ceiling of Wi-Fi now, as on iOS and the desktop. iOS takes the same ceilings as Android (`OCTCallNetwork`):
a path over a mobile network alone by its path monitor (`NWPathMonitor`), a slow link by the radio Core Telephony names
for the data service (GPRS, EDGE, WCDMA, CDMA 1x, EV-DO 0 and A, eHRPD: those Android's own estimate puts under 1500
kbit/s). It reads them at every second of a call's video, so a change of network lowers the rate within a second.

The desktop opens its camera as the table says, each size at 24 to 60 frames a second, the nearest to 30, else the
largest inside the box of the choice, else the smallest (`CallVideoMode::preferred`), for a call, a video and a
circle alike. It names no network: a call climbs to 2000 or 4000 kbit/s by the choice in force as it starts
(`CallVideoSetup::CallVideoQuality`).

zoff's toxav, the desktop's and Android's, raises the rate of a call only while it is under 2700 kbit/s
(`VIDEO_BITRATE_MAX_AUTO_VALUE_H264` in its `callback_bwc`, for VP8 too), so a call of either climbs to 2700 at most
and the ceiling of Full HD, 4000, is not reached there; the ladder reaches 1080 lines all the same (8.1). By the
code, not measured. Raising that limit is an item of its own (8.4).

### 8.1 The ladder of a call's picture

The same numbers on every client (`CallVideoLadder` on Android and on the desktop, `OCTCallVideoLadder` on iOS). The
rate the encoder reported last (zoff's toxav on Android and on the desktop, about every 500 ms; on iOS the rate its
adaptation last set on toxav) picks the short side of the frames sent, never more than the camera's, and on the
desktop, whose camera or screen may give more, never more than the choice's:

| Rate | Lines |
|---|---|
| 1500 kbit/s and more | 1080 |
| 600 to 1499 kbit/s | 720 |
| under 600 kbit/s | 480 |

- **Down** at once, as many rungs as the rate says.
- **Up** one rung at a time, only once the rate has stood at the next rung's threshold and a fifth more (1800 for
  1080, 720 for 720) for 10 s, counted from the last step either way; a dip under it starts the 10 s again. Each
  step is a new size at the receiver, so a rate that wavers about a threshold does not change the size each time.
- **The time of an encode:** when the last 30 encodes of the app's own encoder took more than 40 ms on average, the
  ladder goes one rung down and stays under it for the rest of the call. The phone's video chip is not timed. On
  iOS libvpx encodes every frame in its send, and each send is timed; so on the desktop, whose VP8 and H.264 encode
  in the send of each frame to toxav.
- On the desktop the 180 kbit/s zoff's toxav reports as it starts H.264, before the desktop takes the switch, moves
  nothing; the switch taken sets the video to 600 kbit/s, as before, and the ladder goes on from there.
- A camera of fewer lines than the lowest rung gives way to a larger one at once (a switch of camera).
- A frame keeps its proportions and its turn, its long side on a multiple of 16: 1920x1080 is 1280x720 at 720 lines
  and 848x480 at 480. Android takes the mean of each square of 2 by 2 of the camera's picture, as YV12 or NV21; iOS
  the same of its NV12 (`OCTYuvScale`); the desktop scales with swscale, bilinear, as it did into 1280x720, both
  sides even, as H.264 needs.

### 8.2 The receiver of a new size

A new size starts a new encoder at the sender, and libvpx makes the first frame of an encoder a keyframe (by the code
of zoff's toxav and of the toxav of iOS). Android, iOS and the desktop take a picture of another size in a call as
they do when the other side turns its phone, the versions in the field too (Android 0.2.119, iOS 1.4.45, the desktop
0.2.116; by the code). Android since this change does not draw the frame on which it makes room for a new size: the
picture before it stays until the next frame. A receiver on Android 0.2.119 shows one green picture at each step of
the size, as it does when the other side turns its phone; the 10 s before a step up keep such steps few.

The desktop sends H.264 to the desktop and to Android, which announce it, and VP8 to iOS. At a new size zoff's toxav
closes x264 and opens it again with its headers repeated, and its first frame is an IDR, as that of libvpx is a
keyframe (by the code). Not settled by the code, for a call with steps to tell: whether the
AVSampleBufferDisplayLayer of iOS takes a new size without a flush, and whether a receiver keeps up with 1080 lines
(Android decodes H.264 in software on one thread; iOS decodes VP8 on the tick of its sound).

### 8.3 Videos recorded in the app

A video recorded from the attach menu (Video: the phone's camera writes it into a file of the app) that is larger than
the box of the choice in force, or whose rate is more than a quarter over the choice's, is made again before it goes:
H.264 by the phone's encoder, inside the box with its proportions, its turn and its sound as they were, at the rate of
the choice. One inside both goes as recorded, byte for byte. Cancel while it is made keeps the file as it was; a video
that cannot be made again goes as recorded. A video picked from the gallery or as a file is not touched.

iOS since 28.12.2026: the camera of a chat and of a group records at its highest (`UIImagePickerController`, which
recorded at medium), and the preparation of the send makes its video again when it is over the box or the rate, as on
Android: H.264 by the phone's encoder with a key frame every second, inside the box with its proportions, its sound as
it was and its turn as the flag of the file, moved for the new size (`RecordedVideoShrink`); the bar of the preparation
follows and its Cancel stops it. One inside both goes as recorded. A video picked from the library goes by the rules
of MED-16 (LARGE-FILES.md section 2) as before, and so does one recorded here that cannot be read or made again. Saved
Messages prepares its videos as a send does, so a video recorded there is made again too.

The desktop since 29.12.2026: the camera of the attach menu opens at the size of the choice, and the x264 of circles
writes its video inside the box of the choice in force with its proportions, at its rate (HD: 2000 kbit/s, at most
2400, level 3.1, one thread; Full HD: 4000, at most 4800, level 4, four threads), with its sound; nothing is made
again.

**How long a recording may be.** A recording in the app stays within what its client can send to a group. The phones
send a file over 200 MiB to a person up to 2 GiB and to a group as v2 (LARGE-FILES.md sections 3 and 8: a phone that
receives it waits for a tap, a client older than 0.2.102 says to update), so they keep no limit of their own beyond
their camera's: Android none (no `EXTRA_DURATION_LIMIT`), iOS the system's 600 s, as before. A client that does not
send v2 to a group keeps a recording under 200 MiB: its limit times the rate of the choice and a quarter more stays
under it for each choice. The desktop, whose sending of v2 to a group is off (`Air::LargeFiles::groupV2Send`): HD up
to 10 minutes, as before, and Full HD up to 5, the clock saying "/ 5:00" (10 min x 2000 kbit/s x 1.25 and 5 min x
4000 kbit/s x 1.25 are 179 MiB each); Full HD goes back to 10 minutes once that sending is on
(`Air::CameraShot::videoLimitMs`, its test taking both states of the switch).

Circles keep 480 lines in this task: at 720 lines, at a rate to match, a circle of 60 s passes the cap of 10 MiB. Their
next version (contract v2) is a later item: first received by the three clients, then sent. On the desktop the camera
of a circle opens at the size of the choice, and the circle is the square of the middle of its picture at 480.

### 8.4 Not handled here

- The live video of a group (CALL-03) keeps its own 640x480 (from the front camera that stands upright, 3x4 of a
  square of 1280, which 480x640 takes whole, 8.5).
- The limit of 2700 kbit/s of zoff's toxav (section 8, under the table), on the desktop and on Android: raising it is
  an item of its own (the two copies of the fork, `scripts/check-toxav-calls.py`, the native libraries of Android).
- Android keeps a video recorded in Saved Messages as the camera wrote it: its copy into Saved Messages does not go
  through the preparation of a send (by the code).
- The second space (DESIGN-spaces.md): on Android Camera quality is the space's own, as its other settings; on iOS the
  call settings are the device's, one for both spaces. Both spaces stay behind the switch of the build.

### 8.5 The front camera that stands upright (iOS, 29.12.2026)

The Center Stage front camera, by Apple's account (WWDC26 session 341), is a builtInUltraWideCamera at the front with a
square sensor mounted upright: its pictures stand level at the turn of 0, and with a preset an upright phone showed
and sent them wider than tall. Its square formats, 1280 up to 4032 a side, switch the shape of their pictures while it
runs (`dynamicAspectRatio`, iOS 26), cutting it out of the square. From iOS 26 that camera takes, in place of the
preset, the smallest square format of the side asked or larger that switches to the tall shape, takes 30 frames a
second and gives 8 bits 4:2:0, and is asked for that shape under the same lock, the format first (`OCTCameraShape`):

| | HD | Full HD |
|---|---|---|
| A call | 9x16 of a square of 1280 | 9x16 of a square of 1920, else of 1280 |
| A group's live video | 3x4 of a square of 1280 | the same |

A session takes its camera in one place (`OCTCameraShape`): a call as it sets its camera up and on a switch of camera, a
group's live video as it starts and on Flip, a circle as it opens. The camera comes first; then its square in place of
the preset, or a preset, set only where the session can take it with that camera (`canSetSessionPreset`), so that no
preset set before keeps a camera out. A camera that takes none of the presets gives its place to the wide-angle camera
at its side, which takes the preset as before; where there is none, or it takes none either, the camera takes the
smallest format of 480 lines or more, at 30 frames a second in 8 bits, through its format. The session holds a camera
wherever one can be added. As a call starts, its camera in use takes its square again, else its preset; a preset is
never set over the square. Where no square fits, and on every other camera, the preset as before. A call, a group's
live video and a circle take their camera by one rule (`OCTCameraChoice`): the first the system lists at the side, as a
call took it; at the front, with the wide-angle and ultra-wide cameras a discovery finds there after them, the first
that stands upright. A circle asks no square, keeps its shape and cuts its centre square as before. Each session writes
one line in the log, a Release build too ("camera shape": the use, the side, type and format of the camera, its square
formats, what was asked, what was done and the way the session took). Not seen on a device here: the simulator has no
camera; to be checked in TestFlight on a phone with such a camera.
