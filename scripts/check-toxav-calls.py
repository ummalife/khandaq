#!/usr/bin/env python3
"""The call fixes of the desktop and Android toxav (zoff99 c-toxcore) must be in both copies, as one text.

KHANDAQ (calls, stage A, 30.11.2026). Measured on a loopback bench of two toxes (speech and a test video, the network
loss applied to the A/V packets), the shared toxav of the desktop and Android clients lost what it did not have to:

- C1, audio loss concealment: after a lost audio packet ac_iterate played one PLC frame and threw away the packet
  that showed the gap; 86 % of speech was heard at 5 % loss and 68-70 % at 15 %. It now decodes the in-band FEC copy
  of the last missing frame that the next packet carries, conceals those before it, and plays the packet. The queue
  lock of the audio length guard is taken again before its `continue` (scripts/check-audio-length-gate.py).
- C2, VP8 rate control: encode_frame_vpx gave the encoder milliseconds for its 1/10000 s timebase and 41 ms for
  every frame, so it kept the quantizer at its maximum and sent 744 kbit/s whatever it was set to. The time now
  goes in timebase units with the mean frame duration; the desktop encodes at cpu-used 8, Android keeps 16.
- C3, video keyframe recovery: every frame was decoded, whole or not, and every frame after a lost one, so the
  picture stayed broken until the sender's own keyframe. The receiver now asks for a keyframe while a frame is
  damaged (at most once a second), and a damaged H264 frame and those after it are not decoded until a whole
  IDR, 1.5 s at most; VP8 is decoded as before.
- C4, H264 decode latency (desktop alone): the default H264 decoder config, which the desktop builds, decoded with
  frame threads, 3 frames (120 ms) behind on every frame of a call. Android builds HW_CODEC_CONFIG_TRIFA, which
  had them off already, so C4 has no Android script.

Both clients build this toxav:
- desktop: khandaq-desktop/buildscripts/toxcore/toxav and the amalgamation that includes toxav;
- Android: circle_scripts/deps.sh clones zoff99/c-toxcore for each of the 4 ABIs and runs a patch script from
  khandaq-android-trifa/patches on it.
A change for the desktop alone has no script; Android builds with a config of its own (HW_CODEC_CONFIG_TRIFA).
iOS has a toxav of its own (TokTok, objcTox) and is not held here.

This check holds the text of each change, as its Android script carries it, in every desktop copy, and the lines that
make it work; makes deps.sh run each script once per ABI after the script it builds on; makes the toxcore version of
scripts/build-macos-deps.sh name each change, or a Mac built on a kept prefix ships the old toxav; and proves that each
Android script turns the desktop files without its change into exactly the desktop files.

    scripts/check-toxav-calls.py
    scripts/check-toxav-calls.py --self-test    # every check must catch the mutant made for it (CI)
"""
from __future__ import annotations

import ast
import re
import subprocess
import sys
import tempfile
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

DESKTOP_DIR = "khandaq-desktop/buildscripts/toxcore/toxav"
AMALGAMATION = "khandaq-desktop/buildscripts/toxcore/amalgamation/toxcore_amalgamation.c"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_PATCHES = "khandaq-android-trifa/patches"
ANDROID_ABIS = 4
MACOS_DEPS = "scripts/build-macos-deps.sh"


@dataclass(frozen=True)
class Mutant:
    """A copy of one file with `old` (found `occurrences` times) replaced once by `new`; the check must report a
    problem that starts with `expected`."""
    name: str
    rel: str
    old: str
    new: str
    expected: str
    occurrences: int = 1


@dataclass(frozen=True)
class Change:
    """One change of toxav: its Android script (None for the desktop alone), what deps.sh runs it after, the lines it
    works by and the mutants its checks must catch."""
    name: str
    stamp: str  # the name of the change in the toxcore version of MACOS_DEPS
    script: str | None  # file name under ANDROID_PATCHES
    after: str | None  # the deps.sh run this script must follow within each ABI
    essentials: tuple[tuple[str, str], ...]  # (what, text that must be once in every desktop copy)
    mutants: tuple[Mutant, ...]

    @property
    def run(self) -> str:
        return f"python3 /root/work/patches/{self.script} toxav || exit 1"


CHANGES = (
    Change(
        name="C1, audio loss concealment",
        stamp="av-audio-conceal",
        script="apply_khandaq_toxav_audio_conceal.py",
        after="python3 /root/work/patches/apply_khandaq_audio_length.py toxav/audio.c || exit 1",
        essentials=(
            ("jbuf_read counts the frames missing before a packet",
             "                        ac->lp_missing_frames = (int32_t)(diff - 1);\n"),
            ("the last missing frame is decoded from the FEC copy in the next packet",
             "            rc = opus_decode(ac->decoder, msg->data + 4, (opus_int32)(msg->len - 4), "
             "ac->temp_audio_buffer,\n                             frame_size, 1);\n"),
            ("the frames before it are concealed",
             "            rc = opus_decode(ac->decoder, nullptr, 0, ac->temp_audio_buffer, frame_size, 1);\n"),
            ("a gap that came with a packet no longer takes the branch that throws the packet away",
             "        if (rc == AUDIO_LOST_FRAME_INDICATOR && msg == nullptr) {\n"),
            ("the gap is made up for, then the packet decoded",
             "            if (rc == AUDIO_LOST_FRAME_INDICATOR) {\n"
             "                ac_conceal_lost_frames(ac, msg);\n"),
        ),
        mutants=(
            Mutant("the desktop conceals the last missing frame instead of decoding its FEC copy",
                   f"{DESKTOP_DIR}/audio.c", "ac->temp_audio_buffer,\n                             frame_size, 1);\n",
                   "ac->temp_audio_buffer,\n                             frame_size, 0);\n", "desktop:"),
            Mutant("the amalgamation throws the packet after a gap away again", AMALGAMATION,
                   "        if (rc == AUDIO_LOST_FRAME_INDICATOR && msg == nullptr) {\n",
                   "        if (rc == AUDIO_LOST_FRAME_INDICATOR) {\n", "desktop amalgamation:"),
            Mutant("the Android script counts one missing frame for any gap",
                   f"{ANDROID_PATCHES}/apply_khandaq_toxav_audio_conceal.py",
                   "ac->lp_missing_frames = (int32_t)(diff - 1);", "ac->lp_missing_frames = 1;", "desktop:"),
        ),
    ),
    Change(
        name="C2, VP8 rate control",
        stamp="av-vp8-rate",
        script="apply_khandaq_toxav_vp8_rate.py",
        after="python3 /root/work/patches/apply_khandaq_toxav_audio_conceal.py toxav || exit 1",
        essentials=(
            ("the encoder is given the record time in its timebase (0.1 ms)",
             "    int64_t pts = (int64_t)(*video_frame_record_timestamp) * 10;\n"),
            ("and the mean time between frames as the frame duration",
             "    vpx_codec_err_t vrc = vpx_codec_encode(vc->encoder, &img, pts, vc->vpx_frame_duration,\n"),
            ("the pts of an encoded frame goes back into milliseconds",
             "            *video_frame_record_timestamp = (uint64_t)pkt->data.frame.pts / 10;\n"),
            ("the desktop encodes at cpu-used 8",
             "#else\n#define VP8E_SET_CPUUSED_VALUE (8)\n#endif\n"),
        ),
        mutants=(
            Mutant("the desktop gives the encoder milliseconds again", f"{DESKTOP_DIR}/codecs/vpx/codec.c",
                   "(*video_frame_record_timestamp) * 10;\n", "(*video_frame_record_timestamp);\n", "desktop:"),
            Mutant("the amalgamation sends the pts in the encoder's timebase", AMALGAMATION,
                   "(uint64_t)pkt->data.frame.pts / 10;\n", "(uint64_t)pkt->data.frame.pts;\n",
                   "desktop amalgamation:"),
            Mutant("the Android script keeps the desktop at cpu-used 16",
                   f"{ANDROID_PATCHES}/apply_khandaq_toxav_vp8_rate.py",
                   '"#define VP8E_SET_CPUUSED_VALUE (8)\\n"', '"#define VP8E_SET_CPUUSED_VALUE (16)\\n"', "desktop:"),
        ),
    ),
    Change(
        name="C3, video keyframe recovery",
        stamp="av-keyframe-wait",
        script="apply_khandaq_toxav_keyframe_wait.py",
        after="python3 /root/work/patches/apply_khandaq_toxav_vp8_rate.py toxav || exit 1",
        essentials=(
            ("vc_iterate counts the frames lost before a frame",
             "            frames_lost_before = missing_frames_count;\n"),
            ("a damaged frame is not decoded",
             "        if (vc_hold_for_keyframe(vc, tox, header_v3, p, full_data_len,\n"),
            ("the frame held is freed and the queue unlocked",
             "            free(p);\n            pthread_mutex_unlock(vc->queue_mutex);\n            return 0;\n"),
            ("the sender is asked for a keyframe",
             "        request[1] = PACKET_TOXAV_COMM_CHANNEL_REQUEST_KEYFRAME;\n"),
            ("a peer that does not answer freezes the picture for 1.5 s at most",
             "#define VIDEO_KEYFRAME_WAIT_FUSE_MS (1500)\n"),
            ("the wait ends at that time",
             "    if (now - vc->keyframe_wait_since_ms >= VIDEO_KEYFRAME_WAIT_FUSE_MS) {\n"),
            ("an H264 keyframe ends the wait only when it is an IDR", "                return nal_type == 5;\n"),
            ("VP8 is decoded as it comes, only asking for a keyframe",
             "    if (!h264_frame || vc->keyframe_wait_state != VIDEO_KEYFRAME_WAIT_HOLDING) {\n"),
        ),
        mutants=(
            Mutant("the desktop never stops waiting for a keyframe", f"{DESKTOP_DIR}/video.c",
                   "#define VIDEO_KEYFRAME_WAIT_FUSE_MS (1500)\n", "#define VIDEO_KEYFRAME_WAIT_FUSE_MS (150000)\n",
                   "desktop:"),
            Mutant("the amalgamation does not ask for a keyframe", AMALGAMATION,
                   "        request[1] = PACKET_TOXAV_COMM_CHANNEL_REQUEST_KEYFRAME;\n",
                   "        request[1] = 0;\n", "desktop amalgamation:"),
            Mutant("the desktop holds VP8 too", f"{DESKTOP_DIR}/video.c",
                   "    if (!h264_frame || vc->keyframe_wait_state != VIDEO_KEYFRAME_WAIT_HOLDING) {\n",
                   "    if (vc->keyframe_wait_state != VIDEO_KEYFRAME_WAIT_HOLDING) {\n", "desktop:"),
            Mutant("the Android script takes the intra refresh recovery point for an IDR",
                   f"{ANDROID_PATCHES}/apply_khandaq_toxav_keyframe_wait.py",
                   "return nal_type == 5;", "return true;", "desktop:"),
        ),
    ),
    Change(
        name="C4, H264 decode latency (desktop)",
        stamp="av-h264-no-frame-threads",
        script=None,
        after=None,
        essentials=(
            ("the default H264 decoder config, which the desktop builds, has no frame threads",
             " * still decode in parallel. Android (HW_CODEC_CONFIG_TRIFA) had frame threads off already. */\n"
             "#define H264_DECODER_THREAD_FRAME_ACTIVE 0\n"),
        ),
        mutants=(
            Mutant("the desktop decodes H264 with frame threads again", f"{DESKTOP_DIR}/codecs/h264/codec.c",
                   "already. */\n#define H264_DECODER_THREAD_FRAME_ACTIVE 0\n",
                   "already. */\n#define H264_DECODER_THREAD_FRAME_ACTIVE 1\n", "desktop:"),
            Mutant("the amalgamation decodes H264 with frame threads again", AMALGAMATION,
                   "already. */\n#define H264_DECODER_THREAD_FRAME_ACTIVE 0\n",
                   "already. */\n#define H264_DECODER_THREAD_FRAME_ACTIVE 1\n", "desktop amalgamation:"),
        ),
    ),
)

Read = Callable[[str], "str | None"]
Edit = tuple[str, str, str]  # (file name, original, changed)


def script_edits(change: Change, read: Read) -> list[Edit]:
    """The edits of the Android script of `change`, from its PATCHES constant, without running it."""
    if change.script is None:
        return []
    rel = f"{ANDROID_PATCHES}/{change.script}"
    text = read(rel)
    if text is None:
        raise ValueError(f"{rel} is missing")
    tree = ast.parse(text)
    constants: dict[str, str] = {}
    patches = None
    for node in tree.body:
        if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
            target = node.targets[0].id
            if target == "PATCHES":
                patches = node.value
            else:
                try:
                    value = ast.literal_eval(node.value)
                except ValueError:
                    continue
                if isinstance(value, str):
                    constants[target] = value
    if not isinstance(patches, ast.Tuple):
        raise ValueError(f"{rel} has no PATCHES tuple")
    edits = []
    for entry in patches.elts:
        if not (isinstance(entry, ast.Tuple) and len(entry.elts) == 2 and isinstance(entry.elts[1], ast.Tuple)):
            raise ValueError(f"{rel}: PATCHES entries must be (file, ((ORIG, REPL), ...))")
        name = ast.literal_eval(entry.elts[0])
        for pair in entry.elts[1].elts:
            if not (isinstance(pair, ast.Tuple) and len(pair.elts) == 2
                    and all(isinstance(elt, ast.Name) and elt.id in constants for elt in pair.elts)):
                raise ValueError(f"{rel}: a PATCHES pair of {name} is not two string constants")
            edits.append((name, constants[pair.elts[0].id], constants[pair.elts[1].id]))
    return edits


def desktop_files(change: Change, edits: list[Edit]) -> list[str]:
    """The files of the desktop tree a change is held in: those its Android script edits, or all of toxav."""
    if edits:
        return sorted({name for name, _orig, _changed in edits})
    return ["audio.c", "audio.h", "bwcontroller.c", "rtp.c", "rtp.h", "toxav.c", "video.c", "video.h",
            "codecs/h264/codec.c", "codecs/vpx/codec.c"]


def check_copy(label: str, text: str, change: Change, edits: list[Edit]) -> list[str]:
    problems = []
    for what, line in change.essentials:
        if text.count(line) != 1:
            problems.append(f"{label}: {change.name}: {what}: expected once, found {text.count(line)} time(s)")
    for name, original, changed in edits:
        if text.count(changed) != 1:
            problems.append(f"{label}: {change.name}: an edit of {name} differs from the Android script (found "
                            f"{text.count(changed)} copies of its text)")
        # Most edits add lines around what toxcore had, so the original text is inside the changed one.
        elif original in text.replace(changed, ""):
            problems.append(f"{label}: {change.name}: an edit of {name} is still as toxcore had it")
    return problems


def check_copies(read: Read, change: Change, edits: list[Edit]) -> tuple[list[str], bool]:
    """The problems of the desktop copies, and whether the desktop tree is good."""
    tree_texts = {name: read(f"{DESKTOP_DIR}/{name}") for name in desktop_files(change, edits)}
    problems = [f"desktop: {DESKTOP_DIR}/{name} is missing" for name, text in tree_texts.items() if text is None]
    desktop_ok = not problems
    if desktop_ok:
        found = check_copy("desktop", "".join(text or "" for text in tree_texts.values()), change, edits)
        problems += found
        desktop_ok = not found
    amalgamation = read(AMALGAMATION)
    if amalgamation is None:
        problems.append(f"desktop amalgamation: {AMALGAMATION} is missing")
    else:
        problems += check_copy("desktop amalgamation", amalgamation, change, edits)
    return problems, desktop_ok


def check_wiring(read: Read, change: Change) -> list[str]:
    if change.script is None or change.after is None:
        return []
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    runs = [i for i in range(len(deps)) if deps.startswith(change.run, i)]
    if len(runs) != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs {change.script} at {len(runs)} site(s), expected one per ABI "
                        f"({ANDROID_ABIS})")
    befores = [i for i in range(len(deps)) if deps.startswith(change.after, i)]
    if len(befores) == len(runs) and any(
            not (before < run and (k + 1 == len(befores) or run < befores[k + 1]))
            for k, (before, run) in enumerate(zip(befores, runs))):
        problems.append(f"Android: {ANDROID_DEPS} runs {change.script} before the patch it builds on in its ABI "
                        f"({change.after.split()[1].rsplit('/', 1)[-1]})")
    return problems


def check_macos(read: Read, change: Change) -> list[str]:
    deps = read(MACOS_DEPS)
    if deps is None:
        return [f"macOS: {MACOS_DEPS} is missing"]
    versions = re.findall(r'"toxcore ([^" ]+)"', deps)
    if len(versions) != 1:
        return [f"macOS: {MACOS_DEPS} names toxcore {len(versions)} time(s), expected once"]
    if change.stamp not in versions[0].split("+"):
        return [f"macOS: the toxcore version in {MACOS_DEPS} ({versions[0]}) does not name {change.stamp}, so a Mac "
                "built on a kept prefix keeps its old toxav"]
    return []


def check_android_script(change: Change, edits: list[Edit]) -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop files without the change into them."""
    if change.script is None:
        return []
    desktop = {name: (ROOT / DESKTOP_DIR / name).read_text(encoding="utf-8") for name in desktop_files(change, edits)}
    script = ROOT / ANDROID_PATCHES / change.script
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxav"
        for name, text in desktop.items():
            for edit_name, original, changed in reversed(edits):
                if edit_name == name:
                    text = text.replace(changed, original)
            (tree / name).parent.mkdir(parents=True, exist_ok=True)
            (tree / name).write_text(text, encoding="utf-8")
        result = subprocess.run([sys.executable, "-I", str(script), str(tree)], capture_output=True, text=True,
                                check=False)
        if result.returncode != 0:
            return [f"Android: {change.script} failed on the desktop files without the change: "
                    f"{result.stderr.strip()}"]
        return [f"Android: {change.script} does not produce the desktop {name}, so Android would build "
                f"{change.name} otherwise"
                for name, text in desktop.items() if (tree / name).read_text(encoding="utf-8") != text]


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> tuple[list[str], list[tuple[Change, list[Edit], bool]]]:
    problems: list[str] = []
    results = []
    for change in CHANGES:
        try:
            edits = script_edits(change, read)
        except ValueError as error:
            problems.append(f"Android: {change.name}: {error}")
            continue
        found, desktop_ok = check_copies(read, change, edits)
        problems += found + check_wiring(read, change) + check_macos(read, change)
        results.append((change, edits, desktop_ok))
    return problems, results


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems, _results = problems_of(read)
    if problems:
        print("FAIL: check-toxav-calls.py self-test: the files as they are do not pass:", file=sys.stderr)
        for problem in problems:
            print(f"  - {problem}", file=sys.stderr)
        return 1

    def mutant(rel: str, old: str, new: str, occurrences: int = 1) -> Read:
        """`rel` with the first of the `occurrences` of `old` in it replaced by `new`."""
        original = read(rel)
        if original is None or original.count(old) != occurrences:
            raise AssertionError(f"self-test: `{old.strip()}` is not {occurrences} time(s) in {rel}")
        changed = original.replace(old, new, 1)
        return lambda path: changed if path == rel else read(path)

    def moved_run(change: Change) -> Read:
        """deps.sh with the first run of `change` moved before the run it must follow."""
        original = read(ANDROID_DEPS) or ""
        without = original.replace(change.run, "true", 1)
        changed = without.replace(change.after or "", change.run + " ; " + (change.after or ""), 1)
        return lambda path: changed if path == ANDROID_DEPS else read(path)

    mutants: list[tuple[str, Read, str]] = []
    for change in CHANGES:
        short = change.name.split(",")[0]
        for m in change.mutants:
            mutants.append((f"{short}: {m.name}", mutant(m.rel, m.old, m.new, m.occurrences), m.expected))
        mutants.append((f"{short}: macOS keeps a toxcore built without it", mutant(MACOS_DEPS, f"+{change.stamp}", ""),
                        "macOS:"))
        if change.script is not None:
            mutants.append((f"{short}: Android runs {change.script} for {ANDROID_ABIS - 1} ABIs",
                            mutant(ANDROID_DEPS, change.run, "true", ANDROID_ABIS), "Android:"))
            mutants.append((f"{short}: Android runs {change.script} before the patch it builds on",
                            moved_run(change), "Android:"))
    failed = []
    for name, mutant_read, expected in mutants:
        found, _results = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    if failed:
        print("FAIL: check-toxav-calls.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-toxav-calls.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    problems, results = problems_of(read_from(ROOT))
    for change, edits, desktop_ok in results:
        if desktop_ok:
            problems += check_android_script(change, edits)

    if problems:
        print("A call fix of toxav is missing from a copy, or differs between them:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"toxav calls: {'; '.join(change.name for change in CHANGES)} in the desktop tree and amalgamation, and in "
          f"the Android build ({ANDROID_ABIS} ABIs) where it applies, as the same text")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-toxav-calls.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
