#!/usr/bin/env python3
"""Builds, checks and exports Khandaq's event sounds.

The masters in brand/sounds/ are 48 kHz mono 16-bit WAV files. The chat sounds and the notification
are made from two CC0 water drops by Kenney (brand/sounds/source/kenney/); the call sounds are
synthesized here. docs/SOUNDS.md says when each sound plays.

    python3 scripts/build-sounds.py build              rebuild every master from its source
    python3 scripts/build-sounds.py verify             check the masters: format, length, loudness, edges
    python3 scripts/build-sounds.py export PLATFORM    write one platform's copies (android, ios, desktop)

Loudness is the highest momentary loudness (EBU R128, 400 ms window), measured with 400 ms of silence
around the sound so that short and long sounds compare. True peak never exceeds -1 dBTP.
Needs ffmpeg and ffprobe on PATH.
"""

import argparse
import math
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
from dataclasses import dataclass

ROOT = pathlib.Path(__file__).resolve().parent.parent
MASTERS = ROOT / "brand" / "sounds"
KENNEY = MASTERS / "source" / "kenney"
RATE = 48000
TRUE_PEAK_CEILING = -1.0
LOUDNESS_TOLERANCE = 0.5
DURATION_TOLERANCE = 0.005


@dataclass(frozen=True)
class Sound:
    target_lufs: float
    duration_s: float
    loop: bool


SOUNDS = {
    "message_in": Sound(-26.0, 0.193, False),
    "message_out": Sound(-26.0, 0.288, False),
    "notification": Sound(-20.0, 0.600, False),
    "call_incoming": Sound(-16.0, 3.000, True),
    "call_outgoing": Sound(-24.0, 4.000, True),
    "call_waiting": Sound(-28.0, 4.000, True),
    "call_connected": Sound(-24.0, 0.400, False),
    "call_ended": Sound(-24.0, 0.400, False),
}

# Android rings incoming calls with the phone's own ringtone, so it has no call_incoming. It has no
# call_waiting either: the Android client turns away a second call while one is ringing or going on
# (MainActivity.android_toxav_callback_call_cb_method), so no call ever waits there.
PLATFORMS = {
    "android": {
        "dir": ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/res/raw",
        "suffix": ".wav",
        "sounds": ("message_in", "message_out", "notification", "call_outgoing", "call_connected",
                   "call_ended"),
        "args": ("-c:a", "pcm_s16le", "-f", "wav"),
    },
    "ios": {
        "dir": ROOT / "khandaq-ios/Antidote/Sounds",
        "suffix": ".caf",
        "sounds": tuple(SOUNDS),
        "args": ("-c:a", "pcm_s16le", "-f", "caf"),
    },
    "desktop": {
        "dir": ROOT / "khandaq-desktop/audio/resources",
        "suffix": ".s16le.pcm",
        "sounds": tuple(SOUNDS),
        "args": ("-c:a", "pcm_s16le", "-f", "s16le"),
    },
}


def ffmpeg(*args):
    result = subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", *args],
                            capture_output=True, text=True)
    if result.returncode != 0:
        raise SystemExit(f"ffmpeg failed: {result.stderr.strip()}")


def probe(path):
    out = subprocess.run(["ffprobe", "-v", "error", "-show_entries",
                          "stream=codec_name,sample_rate,channels:format=duration", "-of",
                          "default=nw=1", str(path)], capture_output=True, text=True, check=True).stdout
    fields = dict(line.split("=", 1) for line in out.splitlines() if "=" in line)
    return fields.get("codec_name"), int(fields.get("sample_rate", 0)), int(fields.get("channels", 0)), \
        float(fields.get("duration", "nan"))


def loudness(path):
    """Returns (highest momentary loudness in LUFS, true peak in dBTP)."""
    err = subprocess.run(["ffmpeg", "-hide_banner", "-nostats", "-i", str(path), "-af",
                          "adelay=400|400,apad=pad_dur=0.4,ebur128=peak=true", "-f", "null", "-"],
                         capture_output=True, text=True).stderr
    momentary = [float(m) for m in re.findall(r"\bM:\s*(-?[\d.]+)", err)]
    summary = err[err.rfind("Summary:"):]
    peak = re.search(r"Peak:\s+(-?[\d.]+|-inf) dBFS", summary)
    if not momentary or not peak:
        raise SystemExit(f"cannot measure {path}")
    return max(momentary), (float(peak.group(1)) if peak.group(1) != "-inf" else -math.inf)


def edges(path):
    """Returns (first sample, RMS of the last 10 ms in dBFS) of a 16-bit mono file."""
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-f", "s16le", "-ac", "1", "-"],
                         capture_output=True, check=True).stdout
    samples = memoryview(raw).cast("h")
    if len(samples) == 0:
        return 0.0, -math.inf
    tail = samples[-RATE // 100:]
    rms = math.sqrt(sum(s * s for s in tail) / len(tail)) / 32768
    return samples[0] / 32768, 20 * math.log10(rms) if rms > 0 else -math.inf


# --- Synthesis helpers (aevalsrc expressions of t) ---------------------------------------------------

def raised_cosine_burst(start, on, fade=0.02):
    u = f"(t-{start})"
    return (f"between({u},0,{on})*if(lt({u},{fade}),0.5-0.5*cos(PI*{u}/{fade}),"
            f"if(gt({u},{on}-{fade}),0.5-0.5*cos(PI*({on}-{u})/{fade}),1))")


def tone(freq, start, on):
    return f"sin(2*PI*{freq}*(t-{start}))*{raised_cosine_burst(start, on)}"


def blip(freq, start, length=0.25, attack=0.005, tau=0.03):
    """A soft sine blip: 5 ms raised-cosine attack, then an exponential decay (-70 dB by `length`)."""
    u = f"(t-{start})"
    return (f"between({u},0,{length})*sin(2*PI*{freq}*{u})*"
            f"if(lt({u},{attack}),0.5-0.5*cos(PI*{u}/{attack}),exp(-({u}-{attack})/{tau}))")


# The trill swaps 700 and 875 Hz (5:4) 14 times a second. squish(x) = 1/(1+exp(4x)) switches in
# about 3 ms, so the two tones rarely sound together and do not beat.
TRILL = "squish(-1.2*sin(2*PI*14*t))*sin(2*PI*700*t)+squish(1.2*sin(2*PI*14*t))*sin(2*PI*875*t)"

SYNTH = {
    # Two 0.4 s bursts 0.2 s apart, then a pause: one 3 s ring cycle.
    "call_incoming": f"0.5*({TRILL})*({raised_cosine_burst(0, 0.4)}+{raised_cosine_burst(0.6, 0.4)})",
    # Ringback: 425 Hz, 0.8 s on, 3.2 s off, the cadence callers in Russia know.
    "call_outgoing": f"0.5*{tone(425, 0, 0.8)}",
    # Call waiting: two short 425 Hz beeps, then a pause.
    "call_waiting": f"0.5*({tone(425, 0, 0.2)}+{tone(425, 0.4, 0.2)})",
    # Connected: two soft blips going up a fifth. Ended: the same going down.
    "call_connected": f"0.6*({blip(587, 0)}+{blip(880, 0.11)})",
    "call_ended": f"0.6*({blip(880, 0)}+{blip(587, 0.11)})",
}


def drop(src, out, pitch=1.0):
    """A drop resampled by `pitch` (higher and shorter), silence trimmed, 2 ms in and 25 ms out."""
    shift = f"asetrate={RATE * pitch:.0f},aresample={RATE}," if pitch != 1.0 else ""
    trimmed = out.with_suffix(".trim.wav")
    ffmpeg("-i", str(src), "-af",
           f"aformat=sample_fmts=fltp:sample_rates={RATE}:channel_layouts=mono,{shift}"
           "silenceremove=start_periods=1:start_threshold=-60dB,"
           "areverse,silenceremove=start_periods=1:start_threshold=-60dB,areverse,afade=t=in:d=0.002",
           "-c:a", "pcm_f32le", str(trimmed))
    length = probe(trimmed)[3]
    ffmpeg("-i", str(trimmed), "-af", f"afade=t=out:st={max(length - 0.025, 0):.3f}:d=0.025",
           "-c:a", "pcm_f32le", str(out))
    trimmed.unlink()


def notification(work, out):
    """Two drops a fourth apart, higher than the chat drop and 95 ms apart, in a small room.

    The room is a decaying-noise impulse response mixed 14 dB under the drops: a smooth tail of about
    0.4 s. Discrete echoes would repeat each drop's click.
    """
    first, second, room = work / "first.wav", work / "second.wav", work / "room.wav"
    drop(KENNEY / "drop_003.wav", first, 1.26)
    drop(KENNEY / "drop_003.wav", second, 1.68)
    ffmpeg("-f", "lavfi", "-i", f"aevalsrc=exprs='(random(0)*2-1)*exp(-t/0.08)':s={RATE}:d=0.4",
           "-af", "lowpass=f=2500,lowpass=f=2500", "-c:a", "pcm_f32le", str(room))
    ffmpeg("-i", str(first), "-i", str(second), "-i", str(room), "-filter_complex",
           "[1:a]adelay=95|95,volume=0.85[b];[0:a][b]amix=inputs=2:duration=longest:normalize=0,"
           "apad=pad_dur=0.5,asplit[dry][send];[send][2:a]afir=dry=1:wet=1:irnorm=2,volume=-14dB[wet];"
           "[dry][wet]amix=inputs=2:duration=first:normalize=0,atrim=0:0.6,afade=t=out:st=0.45:d=0.15",
           "-c:a", "pcm_f32le", str(out))


def render(name, work):
    """Writes the unnormalized float version of `name` into `work` and returns its path."""
    raw = work / f"{name}.raw.wav"
    if name == "message_in":
        drop(KENNEY / "drop_003.wav", raw)
    elif name == "message_out":
        drop(KENNEY / "drop_004.wav", raw)
    elif name == "notification":
        notification(work, raw)
    else:
        ffmpeg("-f", "lavfi", "-i",
               f"aevalsrc=exprs='{SYNTH[name]}':s={RATE}:d={SOUNDS[name].duration_s}",
               "-c:a", "pcm_f32le", str(raw))
    return raw


def build(_args):
    MASTERS.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        work = pathlib.Path(tmp)
        for name, sound in SOUNDS.items():
            raw = render(name, work)
            momentary, peak = loudness(raw)
            gain = sound.target_lufs - momentary
            if peak + gain > TRUE_PEAK_CEILING:
                gain = TRUE_PEAK_CEILING - peak
            ffmpeg("-i", str(raw), "-af", f"volume={gain:.2f}dB", "-c:a", "pcm_s16le", "-ar", str(RATE),
                   "-ac", "1", "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact",
                   str(MASTERS / f"{name}.wav"))
            print(f"built {name}.wav")
    return verify(None)


def verify(_args):
    problems = []
    for name, sound in SOUNDS.items():
        path = MASTERS / f"{name}.wav"
        if not path.exists():
            problems.append(f"{name}: missing {path.relative_to(ROOT)}")
            continue
        codec, rate, channels, duration = probe(path)
        if (codec, rate, channels) != ("pcm_s16le", RATE, 1):
            problems.append(f"{name}: {codec} {rate} Hz {channels} ch, want pcm_s16le {RATE} Hz mono")
        if abs(duration - sound.duration_s) > DURATION_TOLERANCE:
            problems.append(f"{name}: {duration:.3f} s, want {sound.duration_s:.3f} s")
        momentary, peak = loudness(path)
        if abs(momentary - sound.target_lufs) > LOUDNESS_TOLERANCE and peak < TRUE_PEAK_CEILING - 0.3:
            problems.append(f"{name}: {momentary:.1f} LUFS, want {sound.target_lufs:.1f}")
        if peak > TRUE_PEAK_CEILING:
            problems.append(f"{name}: true peak {peak:.1f} dBTP, ceiling {TRUE_PEAK_CEILING}")
        first, tail = edges(path)
        if abs(first) > 0.01:
            problems.append(f"{name}: starts at {first:.3f}, would click")
        if tail > -40:
            problems.append(f"{name}: last 10 ms at {tail:.1f} dBFS, would click"
                            + (" when it loops" if sound.loop else ""))
        print(f"{name:15} {duration:5.3f} s  {momentary:6.1f} LUFS  {peak:6.1f} dBTP  tail {tail:6.1f} dBFS")
    for problem in problems:
        print(f"FAIL {problem}", file=sys.stderr)
    return 1 if problems else 0


def export(args):
    platform = PLATFORMS[args.platform]
    target = platform["dir"]
    target.mkdir(parents=True, exist_ok=True)
    for name in platform["sounds"]:
        out = target / f"khandaq_{name}{platform['suffix']}"
        ffmpeg("-i", str(MASTERS / f"{name}.wav"), "-ar", str(RATE), "-ac", "1", "-map_metadata", "-1",
               "-fflags", "+bitexact", "-flags:a", "+bitexact", *platform["args"], str(out))
        print(f"wrote {out.relative_to(ROOT)}")
    return 0


def main():
    for tool in ("ffmpeg", "ffprobe"):
        if shutil.which(tool) is None:
            raise SystemExit(f"{tool} is not on PATH")
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("build", help="rebuild every master").set_defaults(run=build)
    commands.add_parser("verify", help="check the masters").set_defaults(run=verify)
    export_parser = commands.add_parser("export", help="write one platform's copies")
    export_parser.add_argument("platform", choices=sorted(PLATFORMS))
    export_parser.set_defaults(run=export)
    args = parser.parse_args()
    return args.run(args)


if __name__ == "__main__":
    sys.exit(main())
