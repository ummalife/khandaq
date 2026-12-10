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
| Video codec | VP8 (forced) | VP8 | VP8; H.264 between two desktops |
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

Not changed: the codecs (VP8 between unlike clients, H.264 between desktops), the echo engines, the playout buffers, the
VP8 constant rate and buffers, cpu-used per platform, the FEC and PLC receive paths.

## 3. CALL-05: the call settings of every client

One section, Settings > Calls, with these rows in this order. "System" marks what the platform decides.

| Row | Android | iOS | Desktop | Default |
|---|---|---|---|---|
| Audio quality: High 64, Medium 32, Low 16 kbit/s | the list (new values) | new | the list (Very low 8 goes) | High 64 |
| Echo cancellation | **new**: AECM and NSx | "Echo cancellation and noise reduction": VoiceProcessingIO on or off (Apple bundles them; noise cannot be turned off alone) | as today, but it no longer takes noise and level with it | on |
| Noise reduction | made real: RNNoise | in the row above (system) | **new**: the SpeexDSP denoiser, also with echo cancellation off | on (Android's was off and calls ignored it) |
| Automatic microphone level | made real: the own AGC | **new**: `kAUVoiceIOProperty_VoiceProcessingEnableAGC` | **new**: the SpeexDSP AGC | on |
| Microphone level, voice threshold | removed: the boost rows never worked (F2) | system | as today (-30 to +30 dB, 0 to 0.4) | 0 dB, 0 |
| Camera resolution | Standard, HD | Standard, HD | the camera's list | Standard 640x480 |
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
- **F3**: a video cap of 1200 kbit/s on every client.
- **F4**: Standard 640x480 by default, HD selectable.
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
