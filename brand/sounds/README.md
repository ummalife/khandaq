# Sounds

Khandaq's event sounds. [`docs/SOUNDS.md`](../../docs/SOUNDS.md) says when each one plays.
`scripts/build-sounds.py build` makes these masters, and `export <platform>` writes the copies each
app ships.

| File | What it is | Made from |
|---|---|---|
| `message_in.wav` | One water drop | Kenney `drop_003` |
| `message_out.wav` | A drop that rises | Kenney `drop_004` |
| `notification.wav` | Two drops a fourth apart, in a small room | Kenney `drop_003`, raised 4 and 9 semitones; the room is a 0.4 s decaying-noise reverb |
| `call_incoming.wav` | A soft telephone trill, two bursts per 3 s | Synthesized: 700 and 875 Hz swapped 14 times a second |
| `call_waiting.wav` | Two short beeps per 4 s | Synthesized: 425 Hz |
| `call_outgoing.wav` | Ringback, 0.8 s on, 3.2 s off | Synthesized: 425 Hz |
| `call_connected.wav` | Two soft blips going up | Synthesized: 587 then 880 Hz |
| `call_ended.wav` | Two soft blips going down | Synthesized: 880 then 587 Hz |

All masters are 48 kHz mono 16-bit WAV, with true peak at or under -1 dBTP.

## Sources and licenses

- `source/kenney/drop_003.wav` and `drop_004.wav` come from **Interface Sounds 1.0 by Kenney**
  (www.kenney.nl), released under **CC0 1.0** (public domain). The pack's license text is in
  `source/kenney/License.txt`. Credit is not required; we give it anyway.
  - Downloaded from the pack's mirror at
    `https://github.com/Calinou/kenney-interface-sounds`, commit `4596a49eaf5a`.
  - SHA-256 `c62109152dd126f65fcae62775c5f42e7ccc646edeae770a2b62e33e82f054a0` (`drop_003.wav`)
    and `8bec0bc73a2536c81467790f41529a0c335b3915baa2caf3d248b6ebacce93a2` (`drop_004.wav`).
- The synthesized sounds and the changes to the drops are Khandaq's own work; the repository's
  `LICENSE` covers them.
