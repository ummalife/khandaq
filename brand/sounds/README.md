# Sounds

Khandaq's event sounds. [`docs/SOUNDS.md`](../../docs/SOUNDS.md) says when each one plays.
`scripts/build-sounds.py build` makes these masters, and `export <platform>` writes the copies each
app ships.

## Chat sounds, by set

The user picks one set in the settings; it gives all three chat sounds. Drops is the default. Its
masters sit in this folder, and each other set's in its own folder (`clicks/`, `wood/`, `paper/`,
`bubbles/`). None of them has a bell or a tune.

| Set | File | What it is | Made from |
|---|---|---|---|
| Drops | `message_in.wav` | One water drop | Kenney `drop_003` |
| | `message_out.wav` | A drop that rises | Kenney `drop_004` |
| | `notification.wav` | Two drops a fourth apart, in a small room | Kenney `drop_003`, raised 4 and 9 semitones; the room is a 0.4 s decaying-noise reverb |
| Clicks | `clicks/message_in.wav` | One small plastic click | Kenney UI Audio `click5`, softened over 7 kHz, in the room 18 dB down |
| | `clicks/message_out.wav` | A light switch-like click | Kenney UI Audio `switch12`, the same way |
| | `clicks/notification.wav` | A double click, 110 ms apart | Kenney UI Audio `click4` and `click5`, in the room 10 dB down |
| Wood | `wood/message_in.wav` | A book set down on a wooden table | Kenney RPG Audio `bookPlace1`, without the boom under 150 Hz |
| | `wood/message_out.wav` | A chop into wood | Kenney RPG Audio `chop`, the same way |
| | `wood/notification.wav` | Knock-knock, the second knock a semitone lower | Kenney RPG Audio `chop` twice, 160 ms apart, in the room 18 dB down |
| Paper | `paper/message_in.wav` | A page flicked | Kenney RPG Audio `bookFlip3`, between 250 Hz and 9 kHz |
| | `paper/message_out.wav` | A sheet swept away | Kenney RPG Audio `bookFlip2`, the same way |
| | `paper/notification.wav` | A soft flick running into riffling pages | Kenney RPG Audio `bookFlip3` and the riffle of `bookFlip1`, in the room 20 dB down |
| Bubbles | `bubbles/message_in.wav` | A bubble's pop | Synthesized: a sine gliding 350 to 1050 Hz in 30 ms, gone by -18 dB when the glide ends |
| | `bubbles/message_out.wav` | A longer pop going up | Synthesized: 300 to 1200 Hz in 50 ms |
| | `bubbles/notification.wav` | Two pops 1.3 times apart, in a small room | Synthesized: 400 to 1200 Hz, then 520 to 1560 Hz 110 ms later, in the room 18 dB down |

A pop glides more than an octave and dies while it glides, so it never settles on a note, and the two
pops of the notification are 1.3 times apart, between the intervals a tune would use.

## Call sounds, the same in every set

| File | What it is | Made from |
|---|---|---|
| `call_incoming.wav` | A soft telephone trill, two bursts per 3 s | Synthesized: 700 and 875 Hz swapped 14 times a second |
| `call_waiting.wav` | Two short beeps per 4 s | Synthesized: 425 Hz |
| `call_outgoing.wav` | Ringback, 0.8 s on, 3.2 s off | Synthesized: 425 Hz |
| `call_connected.wav` | Two soft blips going up | Synthesized: 587 then 880 Hz |
| `call_ended.wav` | Two soft blips going down | Synthesized: 880 then 587 Hz |

All masters are 48 kHz mono 16-bit WAV, with true peak at or under -1 dBTP. A click or a page peaks far
above its body; where that would keep a sound under its loudness at -1 dBTP, the build lowers its
peaks with a 1 ms look-ahead limiter, just as far as it must (at most 3.9 dB, for the paper
notification). The drops and the call tones are not limited.

## Sources and licenses

Every recording is CC0 1.0 (public domain). Credit is not required; we give it anyway. Only the files
the build uses are kept here, unchanged, next to their pack's license text (kept with Unix line
ends).

- `source/kenney/drop_003.wav` and `drop_004.wav` come from **Interface Sounds 1.0 by Kenney**
  (www.kenney.nl), released under **CC0 1.0**. The pack's license text is in
  `source/kenney/License.txt`.
  - Downloaded from the pack's mirror at
    `https://github.com/Calinou/kenney-interface-sounds`, commit `4596a49eaf5a`.
  - SHA-256 `c62109152dd126f65fcae62775c5f42e7ccc646edeae770a2b62e33e82f054a0` (`drop_003.wav`)
    and `8bec0bc73a2536c81467790f41529a0c335b3915baa2caf3d248b6ebacce93a2` (`drop_004.wav`).
- `source/kenney-ui-audio/click4.wav`, `click5.wav` and `switch12.wav` come from **UI Audio by
  Kenney** ("UI SFX Set"), released under **CC0 1.0**. The license text is in
  `source/kenney-ui-audio/License.txt`.
  - Downloaded from the pack's mirror at `https://github.com/Calinou/kenney-ui-audio`, commit
    `8c3d81b9159d`, folder `addons/kenney_ui_audio/`.
  - SHA-256 `0d80e2c82426316b140b0686e10f83924ef794e9a9dfe13aaaa794b18200b048` (`click4.wav`),
    `8a6f69fef5d241794a98d0b71baf0c7f51743c9e54ee4dd010a0323a8edeca83` (`click5.wav`) and
    `266a9ea6596cfee50e2970ca047b4485802678aecf7a25e6b60feff9c4c523ee` (`switch12.wav`).
- `source/kenney-rpg-audio/bookFlip1.ogg`, `bookFlip2.ogg`, `bookFlip3.ogg`, `bookPlace1.ogg` and
  `chop.ogg` come from **RPG Audio by Kenney** ("RPG sounds"), released under **CC0 1.0**. The license
  text is in `source/kenney-rpg-audio/License.txt`.
  - Downloaded from Kenney's own upload to OpenGameArt,
    `https://opengameart.org/content/50-rpg-sound-effects`, file
    `https://opengameart.org/sites/default/files/RPGsounds_Kenney.zip` (SHA-256
    `3ae398ad63e293f9c450bda22d5d81c3af69c74df66fc1400f33c012c0bbc231`). Only the `.ogg` files above
    and `license.txt` were taken from the archive.
  - SHA-256 `fa81ac2fedc8c641661b87e349630a36c9800e795e0c800e029214efdbe26a7d` (`bookFlip1.ogg`),
    `3409042acbfaebc24c1a6327dc073e36f9250841712e96c5040da566a97df73c` (`bookFlip2.ogg`),
    `c85db5dceb3f1df073e960630277eaa88a5afda0477c1ddd68dad707621767be` (`bookFlip3.ogg`),
    `26f3ce60fbde85b678b0ad7f6624d80535fe540d88232ad1e38e47a96662d977` (`bookPlace1.ogg`) and
    `d00c2b3c9fff07e376145c8c8c45c90e5084ec192f6ce0387db233f7b86f1486` (`chop.ogg`).
- The synthesized sounds and every change to the recordings are Khandaq's own work; the
  repository's `LICENSE` covers them.
