#!/usr/bin/env python3
"""Builds, checks and exports Khandaq's event sounds.

The masters in brand/sounds/ are 48 kHz mono 16-bit WAV files. The chat sounds (message_in,
message_out, notification) come in sets the user picks from: "drops", the default, is made from two
CC0 water drops by Kenney; the other sets are made from CC0 recordings by Kenney or synthesized here.
The call sounds are the same in every set and are synthesized here. brand/sounds/README.md lists each
source and its license; docs/SOUNDS.md says when each sound plays.

    python3 scripts/build-sounds.py build              rebuild every master from its source
    python3 scripts/build-sounds.py verify             check the masters: format, length, loudness, edges
    python3 scripts/build-sounds.py export PLATFORM    write one platform's copies (android, ios, desktop)
    python3 scripts/build-sounds.py export PLATFORM --dir DIR    the same, into DIR

Masters of the default set and the call sounds sit in brand/sounds/; another set's are in
brand/sounds/<set>/. Platform copies are named khandaq_<sound> for the default set and the calls (the
names clients shipped before there were sets) and khandaq_<set>_<sound> for the other sets.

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
SOURCE = MASTERS / "source"
KENNEY = SOURCE / "kenney"  # Interface Sounds: the drops
KENNEY_UI = SOURCE / "kenney-ui-audio"  # UI Audio: the clicks
KENNEY_RPG = SOURCE / "kenney-rpg-audio"  # RPG Audio: wood and paper
RATE = 48000
TRUE_PEAK_CEILING = -1.0
LOUDNESS_TOLERANCE = 0.5
DURATION_TOLERANCE = 0.005


@dataclass(frozen=True)
class Sound:
    target_lufs: float
    duration_s: float
    loop: bool


CHAT_SOUNDS = ("message_in", "message_out", "notification")
CHAT_LUFS = {"message_in": -26.0, "message_out": -26.0, "notification": -20.0}
# The longest each chat sound may be, in any set (docs/SOUNDS.md, "Sound sets").
CHAT_MAX_S = {"message_in": 0.25, "message_out": 0.35, "notification": 0.60}

DEFAULT_SET = "drops"
# Each set's chat sounds and their lengths in seconds, in the order the settings list the sets.
SETS = {
    "drops": {"message_in": 0.193, "message_out": 0.288, "notification": 0.600},
    "clicks": {"message_in": 0.120, "message_out": 0.140, "notification": 0.450},
    "wood": {"message_in": 0.180, "message_out": 0.200, "notification": 0.550},
    "paper": {"message_in": 0.200, "message_out": 0.320, "notification": 0.500},
    "bubbles": {"message_in": 0.140, "message_out": 0.200, "notification": 0.450},
}

CALLS = {
    "call_incoming": Sound(-16.0, 3.000, True),
    "call_outgoing": Sound(-24.0, 4.000, True),
    "call_waiting": Sound(-28.0, 4.000, True),
    "call_connected": Sound(-24.0, 0.400, False),
    "call_ended": Sound(-24.0, 0.400, False),
}


@dataclass(frozen=True)
class Master:
    name: str  # as build and verify print it: "wood/notification", "call_ended"
    sound: Sound
    path: pathlib.Path
    stem: str  # the platform copies' name without the suffix


def masters():
    out = []
    for set_id, lengths in SETS.items():
        for sound in CHAT_SOUNDS:
            spec = Sound(CHAT_LUFS[sound], lengths[sound], False)
            if set_id == DEFAULT_SET:
                out.append(Master(f"{set_id}/{sound}", spec, MASTERS / f"{sound}.wav", f"khandaq_{sound}"))
            else:
                out.append(Master(f"{set_id}/{sound}", spec, MASTERS / set_id / f"{sound}.wav",
                                  f"khandaq_{set_id}_{sound}"))
    for name, spec in CALLS.items():
        out.append(Master(name, spec, MASTERS / f"{name}.wav", f"khandaq_{name}"))
    return out


# Every platform ships every set's chat sounds. Android rings incoming calls with the phone's own
# ringtone, so it has no call_incoming. It has no call_waiting either: the Android client turns away a
# second call while one is ringing or going on (MainActivity.android_toxav_callback_call_cb_method), so
# no call ever waits there.
PLATFORMS = {
    "android": {
        "dir": ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/res/raw",
        "suffix": ".wav",
        "calls": ("call_outgoing", "call_connected", "call_ended"),
        "args": ("-c:a", "pcm_s16le", "-f", "wav"),
    },
    "ios": {
        "dir": ROOT / "khandaq-ios/Antidote/Sounds",
        "suffix": ".caf",
        "calls": tuple(CALLS),
        "args": ("-c:a", "pcm_s16le", "-f", "caf"),
    },
    "desktop": {
        "dir": ROOT / "khandaq-desktop/audio/resources",
        "suffix": ".s16le.pcm",
        "calls": tuple(CALLS),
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


def pop(low, high, start=0.0, glide=0.012, attack=0.0015, tau=0.016, length=0.12):
    """A bubble's pop: a sine that glides up from `low` to `high` Hz in `glide` seconds (exponentially,
    so it never settles on a note before it dies), a raised-cosine attack and an exponential decay.

    The phase of the glide f(u) = low * (high / low) ** (u / glide) is low * glide / k * (e^(k u / glide)
    - 1) cycles with k = ln(high / low); after the glide the sine goes on at `high`.
    """
    u = f"(t-{start})"
    k = math.log(high / low)
    scale = low * glide / k
    phase = (f"if(lt({u},{glide}),{scale:.6f}*(exp({k / glide:.6f}*{u})-1),"
             f"{scale * (high / low - 1):.6f}+{high}*({u}-{glide}))")
    envelope = f"if(lt({u},{attack}),0.5-0.5*cos(PI*{u}/{attack}),exp(-({u}-{attack})/{tau}))"
    return f"between({u},0,{length})*sin(2*PI*{phase})*{envelope}"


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


def synth(expr, out, length):
    ffmpeg("-f", "lavfi", "-i", f"aevalsrc=exprs='{expr}':s={RATE}:d={length}", "-c:a", "pcm_f32le",
           str(out))


# --- Recordings -----------------------------------------------------------------------------------------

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


def cut(src, out, start, length, pitch=1.0, eq="", fade_in=0.003, fade_out=0.04):
    """`length` seconds of a recording from `start` (both in the source's time), resampled by `pitch`,
    filtered by `eq`, faded in and out. The result lasts exactly length / pitch seconds.

    The recordings start with room noise before the hit, so the cut starts a few ms before the onset
    and the fade-in hides the noise. The cut counts samples: the Vorbis decoder's timestamps drift by
    several ms, so a cut by time would come out longer than asked.
    """
    first, count = round(start * RATE), round(length / pitch * RATE)
    shift = f"asetrate={RATE * pitch:.0f},aresample={RATE}," if pitch != 1.0 else ""
    ffmpeg("-i", str(src), "-af",
           f"aformat=sample_fmts=fltp:sample_rates={RATE}:channel_layouts=mono,"
           f"atrim=start_sample={first}:end_sample={first + round(length * RATE)},asetpts=N/SR/TB,{shift}"
           f"{eq + ',' if eq else ''}apad=whole_len={count},atrim=end_sample={count},"
           f"afade=t=in:d={fade_in},afade=t=out:st={count / RATE - fade_out:.4f}:d={fade_out}",
           "-c:a", "pcm_f32le", str(out))


def room(work):
    """A decaying-noise impulse response: a smooth tail of about 0.4 s. Discrete echoes would repeat
    each hit's click."""
    ir = work / "room.wav"
    if not ir.exists():
        ffmpeg("-f", "lavfi", "-i", f"aevalsrc=exprs='(random(0)*2-1)*exp(-t/0.08)':s={RATE}:d=0.4",
               "-af", "lowpass=f=2500,lowpass=f=2500", "-c:a", "pcm_f32le", str(ir))
    return ir


def in_room(parts, out, work, length, room_db=-14, tail=0.15):
    """Mixes `parts`, a list of (file, delay in ms, gain), puts them in the small room `room_db` dB under
    the dry sound, and cuts the mix to `length` s with a `tail` s fade."""
    inputs, labels, graph = [], [], ""
    for index, (path, delay, gain) in enumerate(parts):
        inputs += ["-i", str(path)]
        steps = ([f"adelay={delay}|{delay}"] if delay else []) + ([f"volume={gain}"] if gain != 1 else [])
        if steps:
            graph += f"[{index}:a]{','.join(steps)}[p{index}];"
            labels.append(f"[p{index}]")
        else:
            labels.append(f"[{index}:a]")
    mix = (f"{''.join(labels)}amix=inputs={len(parts)}:duration=longest:normalize=0," if len(parts) > 1
           else labels[0])
    graph += (f"{mix}apad=pad_dur=0.5,asplit[dry][send];[send][{len(parts)}:a]afir=dry=1:wet=1:irnorm=2,"
              f"volume={room_db}dB[wet];[dry][wet]amix=inputs=2:duration=first:normalize=0,"
              f"atrim=0:{length},afade=t=out:st={length - tail:.3f}:d={tail}")
    ffmpeg(*inputs, "-i", str(room(work)), "-filter_complex", graph, "-c:a", "pcm_f32le", str(out))


# --- The sets ---------------------------------------------------------------------------------------

def drops(sound, work, out):
    """Drops: water drops. The notification is two drops a fourth apart, higher than the chat drop and
    95 ms apart, in the small room."""
    if sound == "message_in":
        drop(KENNEY / "drop_003.wav", out)
    elif sound == "message_out":
        drop(KENNEY / "drop_004.wav", out)
    else:
        first, second = work / "first.wav", work / "second.wav"
        drop(KENNEY / "drop_003.wav", first, 1.26)
        drop(KENNEY / "drop_003.wav", second, 1.68)
        in_room([(first, 0, 1.0), (second, 95, 0.85)], out, work, 0.6)


def clicks(sound, work, out):
    """Clicks: small plastic buttons. Each click is a few ms long, so the room carries it; the
    notification is a double click in a fuller room, which also gives the clicks the body to reach the
    notification's loudness without squashing them."""
    soft = "lowpass=f=7000"
    if sound == "message_in":
        cut(KENNEY_UI / "click5.wav", work / "a.wav", 0.0, 0.034, eq=soft, fade_in=0.001, fade_out=0.008)
        in_room([(work / "a.wav", 0, 1.0)], out, work, 0.12, room_db=-18, tail=0.06)
    elif sound == "message_out":
        cut(KENNEY_UI / "switch12.wav", work / "a.wav", 0.0, 0.066, eq=soft, fade_in=0.001, fade_out=0.015)
        in_room([(work / "a.wav", 0, 1.0)], out, work, 0.14, room_db=-18, tail=0.06)
    else:
        cut(KENNEY_UI / "click4.wav", work / "a.wav", 0.0, 0.036, eq=soft, fade_in=0.001, fade_out=0.008)
        cut(KENNEY_UI / "click5.wav", work / "b.wav", 0.0, 0.034, eq=soft, fade_in=0.001, fade_out=0.008)
        in_room([(work / "a.wav", 0, 1.0), (work / "b.wav", 110, 0.9)], out, work, 0.45, room_db=-10)


def wood(sound, work, out):
    """Wood: a quiet knock. A book set down on a wooden table for a message in, a chop into wood for
    one sent, and a knock-knock (the chop twice, the second a semitone lower) for the notification.
    Under 150 Hz the table's thud would only boom, so it goes."""
    eq = "highpass=f=150,highpass=f=150"
    if sound == "message_in":
        cut(KENNEY_RPG / "bookPlace1.ogg", out, 0.045, 0.18, eq=eq, fade_out=0.06)
    elif sound == "message_out":
        cut(KENNEY_RPG / "chop.ogg", out, 0.044, 0.20, eq=eq, fade_out=0.07)
    else:
        cut(KENNEY_RPG / "chop.ogg", work / "a.wav", 0.044, 0.16, eq=eq, fade_out=0.06)
        cut(KENNEY_RPG / "chop.ogg", work / "b.wav", 0.044, 0.16, pitch=0.944, eq=eq, fade_out=0.06)
        in_room([(work / "a.wav", 0, 1.0), (work / "b.wav", 160, 0.85)], out, work, 0.55, room_db=-18)


def paper(sound, work, out):
    """Paper: a page. A page flicked for a message in, a sheet swept away for one sent, and for the
    notification a soft flick that runs into pages riffling: a riffle is dense, so it reaches the
    notification's loudness without its peaks being squashed. The top above 9 kHz would hiss."""
    eq = "highpass=f=250,lowpass=f=9000"
    if sound == "message_in":
        cut(KENNEY_RPG / "bookFlip3.ogg", out, 0.029, 0.20, eq=eq, fade_out=0.06)
    elif sound == "message_out":
        cut(KENNEY_RPG / "bookFlip2.ogg", out, 0.034, 0.32, eq=eq, fade_out=0.10)
    else:
        cut(KENNEY_RPG / "bookFlip3.ogg", work / "a.wav", 0.029, 0.15, eq=eq, fade_out=0.05)
        cut(KENNEY_RPG / "bookFlip1.ogg", work / "b.wav", 0.285, 0.22, eq=eq, fade_in=0.01, fade_out=0.04)
        in_room([(work / "a.wav", 0, 0.4), (work / "b.wav", 60, 1.0)], out, work, 0.5, room_db=-20)


def bubbles(sound, work, out):
    """Bubbles: synthesized pops. Each pop glides up more than an octave and has died by 18 dB when the
    glide ends, so it is heard as a chirp and never as a note. The notification is two pops 1.3 times
    apart, between the intervals a tune would use, in a room 18 dB down so no tone hangs on."""
    if sound == "message_in":
        synth(pop(350, 1050, glide=0.03, tau=0.012, length=0.12), out, SETS["bubbles"]["message_in"])
    elif sound == "message_out":
        synth(pop(300, 1200, glide=0.05, tau=0.018, length=0.16), out, SETS["bubbles"]["message_out"])
    else:
        first = pop(400, 1200, glide=0.03, tau=0.014)
        second = pop(520, 1560, start=0.11, glide=0.03, tau=0.014)
        synth(f"{first}+0.85*{second}", work / "a.wav", 0.3)
        in_room([(work / "a.wav", 0, 1.0)], out, work, 0.45, room_db=-18)


RECIPES = {"drops": drops, "clicks": clicks, "wood": wood, "paper": paper, "bubbles": bubbles}


def render(master, work):
    """Writes the unnormalized float version of `master` into `work` and returns its path."""
    raw = work / "raw.wav"
    set_id, _, sound = master.name.partition("/")
    if sound:
        RECIPES[set_id](sound, work, raw)
    else:
        synth(SYNTH[master.name], raw, master.sound.duration_s)
    return raw


def limited(raw, work, target):
    """Returns (`raw`, 0), or a copy whose peaks a 1 ms look-ahead limiter lowers just enough that the
    sound reaches `target` LUFS under the true-peak ceiling, and by how many dB. A click or a page flick
    peaks far above its body; the drops and the call tones never need it.

    Limiting lifts loudness by less than it takes off the peaks, so the cut is found by bisection:
    the smallest of 0 to 24 dB, to within 0.2 dB, that fits.
    """
    def over(path):
        momentary, peak = loudness(path)
        return peak + target - momentary - TRUE_PEAK_CEILING, peak

    excess, peak = over(raw)
    if excess <= 0:
        return raw, 0.0
    out = work / "limited.wav"

    def limit(cut_db):
        # The limiter holds sample peaks 1.5 dB under full scale, so that the peaks between samples
        # mostly stay under it too; over() measures the true peak either way.
        ffmpeg("-i", str(raw), "-af", f"volume={-peak:.2f}dB,alimiter=level_in={10 ** (cut_db / 20):.4f}"
               f":limit={10 ** (-1.5 / 20):.4f}:attack=1:release=40:level=0:latency=1", "-c:a", "pcm_f32le",
               str(out))
        return over(out)[0] <= 0

    low, high = 0.0, 24.0
    if not limit(high):
        raise SystemExit("cannot reach the loudness target under the true-peak ceiling")
    while high - low > 0.2:
        middle = (low + high) / 2
        low, high = (low, middle) if limit(middle) else (middle, high)
    limit(high)
    return out, high


def build(_args):
    for master in masters():
        master.path.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory() as tmp:
            work = pathlib.Path(tmp)
            raw, cut_db = limited(render(master, work), work, master.sound.target_lufs)
            if cut_db:
                print(f"limited {master.name}: peaks {cut_db:.1f} dB down")
            momentary, peak = loudness(raw)
            gain = master.sound.target_lufs - momentary
            if peak + gain > TRUE_PEAK_CEILING:
                gain = TRUE_PEAK_CEILING - peak
            ffmpeg("-i", str(raw), "-af", f"volume={gain:.2f}dB", "-c:a", "pcm_s16le", "-ar", str(RATE),
                   "-ac", "1", "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact",
                   str(master.path))
        print(f"built {master.path.relative_to(MASTERS)}")
    return verify(None)


def verify(_args):
    problems = []
    if set(RECIPES) != set(SETS) or DEFAULT_SET not in SETS:
        problems.append("every set needs a recipe, and the default set must exist")
    for set_id, lengths in SETS.items():
        if tuple(lengths) != CHAT_SOUNDS:
            problems.append(f"{set_id}: has {', '.join(lengths)}, want {', '.join(CHAT_SOUNDS)}")
        if not re.fullmatch(r"[a-z]+", set_id):
            problems.append(f"{set_id}: a set id is lowercase letters (Android resource names)")
    for master in masters():
        name, sound, path = master.name, master.sound, master.path
        if not path.exists():
            problems.append(f"{name}: missing {path.relative_to(ROOT)}")
            continue
        codec, rate, channels, duration = probe(path)
        if (codec, rate, channels) != ("pcm_s16le", RATE, 1):
            problems.append(f"{name}: {codec} {rate} Hz {channels} ch, want pcm_s16le {RATE} Hz mono")
        if abs(duration - sound.duration_s) > DURATION_TOLERANCE:
            problems.append(f"{name}: {duration:.3f} s, want {sound.duration_s:.3f} s")
        chat_sound = name.partition("/")[2]
        if chat_sound and duration > CHAT_MAX_S[chat_sound] + DURATION_TOLERANCE:
            limit = CHAT_MAX_S[chat_sound]
            problems.append(f"{name}: {duration:.3f} s, a {chat_sound} is at most {limit} s")
        momentary, peak = loudness(path)
        if abs(momentary - sound.target_lufs) > LOUDNESS_TOLERANCE:
            problems.append(f"{name}: {momentary:.1f} LUFS, want {sound.target_lufs:.1f}")
        if peak > TRUE_PEAK_CEILING:
            problems.append(f"{name}: true peak {peak:.1f} dBTP, ceiling {TRUE_PEAK_CEILING}")
        first, tail = edges(path)
        if abs(first) > 0.01:
            problems.append(f"{name}: starts at {first:.3f}, would click")
        if tail > -40:
            problems.append(f"{name}: last 10 ms at {tail:.1f} dBFS, would click"
                            + (" when it loops" if sound.loop else ""))
        print(f"{name:20} {duration:5.3f} s  {momentary:6.1f} LUFS  {peak:6.1f} dBTP  tail {tail:6.1f} dBFS")
    for problem in problems:
        print(f"FAIL {problem}", file=sys.stderr)
    return 1 if problems else 0


def export(args):
    platform = PLATFORMS[args.platform]
    target = pathlib.Path(args.dir).resolve() if args.dir else platform["dir"]
    target.mkdir(parents=True, exist_ok=True)
    for master in masters():
        if "/" not in master.name and master.name not in platform["calls"]:
            continue
        out = target / f"{master.stem}{platform['suffix']}"
        ffmpeg("-i", str(master.path), "-ar", str(RATE), "-ac", "1", "-map_metadata", "-1",
               "-fflags", "+bitexact", "-flags:a", "+bitexact", *platform["args"], str(out))
        print(f"wrote {out.relative_to(ROOT) if out.is_relative_to(ROOT) else out}")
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
    export_parser.add_argument("--dir", help="write into DIR instead of the platform's folder")
    export_parser.set_defaults(run=export)
    args = parser.parse_args()
    return args.run(args)


if __name__ == "__main__":
    sys.exit(main())
