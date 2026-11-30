These are Khandaq's event sounds, one file per sound of
[`docs/SOUNDS.md`](../../../docs/SOUNDS.md), which says when each one plays. Do not edit
them here: they are copies of the masters in [`brand/sounds/`](../../../brand/sounds/README.md),
which also says where the sounds come from.

# Format

The audio backend plays PCM with signed 16-bit integers, little endian, at a sample rate of
48 kHz and one channel (mono), with no header.

# Making them

`scripts/build-sounds.py` builds the masters and writes these copies from them, named
`khandaq_<sound>.s16le.pcm` for the calls and the chat sounds of the default set (Drops), and
`khandaq_<set>_<sound>.s16le.pcm` for the chat sounds of the other sets (`docs/SOUNDS.md`, "Sound
sets"). Each one is listed in `audio_res.qrc`.
```
python3 scripts/build-sounds.py export desktop
```

# Loudness

Each sound has its own loudness, and its true peak is at most -1 dBTP (`docs/SOUNDS.md`, "The set").
The client plays the files at full scale and never boosts them; `python3 scripts/build-sounds.py
verify` checks the masters.
