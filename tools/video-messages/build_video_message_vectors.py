"""Writes tools/video-messages/video_message_vectors.json, the vectors of video messages (task 26;
docs/VIDEO-MESSAGES.md; video_messages.py the reference). --check compares without writing; design/check.sh runs it.

What a client's port must give, exactly:

- "limits": the numbers of the contract.
- "tags_written": the 32-byte id of a circle from its length, its side and 20 random bytes (hex).
- "tags_read": what an id says (a circle with its length and side, or an ordinary id).
- "kinds": what a client shows for a file from its name, its size and its id.
- "names": the name a circle is sent under from 4 random bytes.
- "recordings": what happens when a recording ends, and whether it stops by itself.
- "budgets": the bytes of a circle of a length at a bit rate.
- "lengths": a length as it is shown and said.
- "uprights": the file's picture and the live circle's from the picture as a camera's sensor gives it and the clockwise
  turn the platform gives for it (section 2): four corners of different colours, left and right as the pixels are
  stored. The file is the sensor's picture turned, never mirrored; the live circle of the front camera is it mirrored.
  "mirrored_file" (task 43, the phones): the file with Mirror video messages on, the live circle's picture for the
  front camera and the file as ever for the back one.
- "voiceNames" (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone"): whether the name a file came with
  is a voice note's, and its kind: the names every client sent its voice notes under, Android's for one whose name was
  taken too, and the names that are not one.
- "covers" (task 47, section 5): the time in milliseconds of a circle's cover from its length and whether the frame
  there is blank (or cannot be read): a second in, or its middle when it is shorter than two seconds; its first frame
  when that one is blank or the length is not known.
"""

import base64
import hashlib
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE))

import video_messages as vm  # noqa: E402

OUT = HERE / "video_message_vectors.json"
R20 = bytes(range(1, 21))

# The names past and present versions sent their voice notes under (the senders: iOS VoiceMessageHelper
# .makeOutgoingFileName since the first public release, the desktop AirVoiceEncoder::newNoteName, Android the recorder of
# MessageListActivity and GroupMessageListActivity: the key of the contact or the group's id, System.nanoTime() and
# HelperGeneric.get_uniq_tmp_filename, an MD5 in hex or "temp__" and a time when it failed; Android also the name it
# keeps one under when its own is taken, which it forwards under that name, and before 0.2.102 under a copy's), then the
# names that are not a voice note's. Each with what it must come to, written by hand.
KEY = "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71"
GROUP = "%064x" % 0xD101
MD5 = "0cc175b9c0f1b6a831c399e269772661"


def taken(name, random_long=2147483648):
    """The name Android keeps a file under when name is taken already
    (HelperFiletransfer.get_incoming_filetransfer_local_filename)."""
    addon = "".join(c for c in base64.b64encode(hashlib.sha256(str(random_long).encode()).digest()).decode()
                    if c.isalnum())
    dot = name.rfind(".")
    extension = name[dot:] if dot >= 0 and name[dot:] != "." else ""
    return name + "_" + addon + extension


VOICE_NAMES = [
    ("iOS: voice_ and 8 hex digits of a UUID", "voice_1A2B3C4D.file.m4a", True),
    ("the desktop: voice_ and 8 hex digits", "voice_00A1B2C3.file.m4a", True),
    ("lower-case hex digits", "voice_0a0b0c0d.file.m4a", True),
    ("Android to a person: the contact's key, the time and an MD5", KEY + "_1734190000123456789_" + MD5 + ".file.m4a", True),
    ("Android into a group: the group's id, the time and an MD5", GROUP + "_1734190000123456789_" + MD5 + ".file.m4a", True),
    ("Android when the MD5 failed", KEY + "_1734190000123456789_temp__17341900001231234.file.m4a", True),
    ("in any case", "Voice_1A2B3C4D.FILE.M4A", True),
    ("one character before it", "a.file.m4a", True),
    ("a line break before it is a character as any other", "voice\n1A2B3C4D.file.m4a", True),
    ("the desktop's own copy of a name taken, numbered before its first dot", "voice_1A2B3C4D (1).file.m4a", True),
    ("Android: a voice note kept under another name, its own being taken, and forwarded under it",
     taken("voice_1A2B3C4D.file.m4a"), True),
    ("Android before 0.2.102: such a voice note forwarded under its copy's name",
     MD5 + "_fav_" + taken("voice_1A2B3C4D.file.m4a"), True),
    ("Android: in any case", taken("Voice_1A2B3C4D.FILE.M4A"), True),
    ("Android: a line break before the letters, kept so", taken("voice\n1A2B3C4D.file.m4a"), True),
    ("nothing before it", ".file.m4a", False),
    ("a picture with the letters inside its name", "x.file.m4a.jpg", False),
    ("an audio file", "song.m4a", False),
    ("no dot before file", "xfile.m4a", False),
    ("a space after it", "voice_1A2B3C4D.file.m4a ", False),
    ("the desktop's copy of a group file whose name was taken, numbered before its last dot",
     "voice_1A2B3C4D.file (1).m4a", False),
    ("a dotted capital I is no I", "voice_1A2B3C4D.F\u0130LE.M4A", False),
    ("an old iOS forward under the name it kept: no client took it for a voice note", "voice_1A2B3C4D.file 2.m4a", False),
    ("Android: a photo kept under another name", taken("photo.jpg"), False),
    ("Android: a picture with the letters inside its name, kept so", taken("x.file.m4a.jpg"), False),
    ("Android: nothing before the letters, kept so", taken(".file.m4a"), False),
    ("a short addition is never Android's", "x.file.m4a_abc.m4a", False),
    ("a letter only like a Latin one is never Android's: a Kelvin sign for its K",
     taken("voice_1A2B3C4D.file.m4a").replace("K", "\u212a"), False),
]
R20B = bytes.fromhex("9f" * 20)
ALBUM_ID = bytes.fromhex("4B51410100112233445566770203010000000000000000000000000000000000")


def tag(duration, side, tail=R20):
    return vm.write_tag(duration, side, tail)


def raw(magic, version, duration, side, flags=b"\x00\x00", tail=R20):
    return magic + bytes([version]) + duration.to_bytes(4, "big") + side.to_bytes(2, "big") + flags + tail


TAGS_READ = [
    ("a circle of 12.5 s at 480", tag(12500, 480)),
    ("the shortest, a second", tag(1000, 480)),
    ("the longest, a minute", tag(60000, 480)),
    ("a side of 1", tag(5000, 1)),
    ("a side of 2160", tag(5000, 2160)),
    ("flags and the byte after them set: passed over", raw(vm.MAGIC, 1, 5000, 480, b"\xff\xff")),
    ("under a second: an ordinary id", raw(vm.MAGIC, 1, 999, 480)),
    ("over a minute: an ordinary id", raw(vm.MAGIC, 1, 60001, 480)),
    ("a length of 0", raw(vm.MAGIC, 1, 0, 480)),
    ("a side of 0", raw(vm.MAGIC, 1, 5000, 0)),
    ("a side over 2160", raw(vm.MAGIC, 1, 5000, 2161)),
    ("version 2: an ordinary id here", raw(vm.MAGIC, 2, 5000, 480)),
    ("another magic", raw(bytes.fromhex("4B5157"), 1, 5000, 480)),
    ("an album tag", ALBUM_ID),
    ("random", bytes.fromhex("5d0f7a1c" * 8)),
    ("all zero", bytes(32)),
    ("31 bytes", tag(5000, 480)[:31]),
]

KINDS = [
    ("a circle", "circle_1a2b3c4d.mp4", 1600000, tag(12500, 480)),
    ("a circle under another name that ends in .MP4", "Video.MP4", 1600000, tag(8000, 480)),
    ("a circle of exactly the cap", "circle_00000000.mp4", 10485760, tag(60000, 480)),
    ("one byte over the cap: an ordinary video", "circle_00000000.mp4", 10485761, tag(60000, 480)),
    ("empty: an ordinary video", "circle_00000000.mp4", 0, tag(5000, 480)),
    ("a circle's id on a .mov: an ordinary video", "clip.mov", 1600000, tag(5000, 480)),
    ("a circle's id on a voice note: the voice note", "voice_0a0b0c0d.file.m4a", 300000, tag(5000, 480)),
    ("a circle's id on a picture: the picture", "photo.jpg", 300000, tag(5000, 480)),
    ("an mp4 with an ordinary id: a video", "circle_1a2b3c4d.mp4", 1600000, bytes.fromhex("5d0f7a1c" * 8)),
    ("an album item: a video, the album's rules", "IMG_0001.mp4", 1600000, ALBUM_ID),
    ("a voice note", "voice_0a0b0c0d.file.m4a", 300000, bytes(32)),
    ("a photo", "IMG_0002.HEIC", 900000, bytes(32)),
    ("an AVIF photo", "photo_7f3a91c0.avif", 900000, bytes(32)),
    ("a document", "report.pdf", 900000, bytes(32)),
    ("an audio file that is not a voice note", "song.m4a", 900000, bytes(32)),
    ("no extension", "README", 900, bytes(32)),
    ("a dot first", ".mp4", 900, tag(5000, 480)),
]

RECORDINGS = [(0, False), (999, False), (999, True), (1000, False), (1000, True), (59999, False),
              (60000, False), (60000, True), (61000, True)]

BUDGETS = [(1000, None, None), (12500, None, None), (60000, None, None), (60000, 1200, 64), (60000, 600, 64),
           (1, None, None), (1, 1001, 64)]

LENGTHS = [1, 999, 1000, 1999, 12500, 59999, 60000, 61000]

# Task 47: lengths of circles (1 s to 60 s, as their tags say), a length not known, and a cover frame that is blank.
COVERS = (
    ("a circle of 12.5 s: a second in", 12500, False),
    ("the longest, a minute: a second in", 60000, False),
    ("2 s: a second in, its middle", 2000, False),
    ("1.999 s: its middle", 1999, False),
    ("1.5 s: its middle", 1500, False),
    ("the shortest, a second: its middle", 1000, False),
    ("the frame a second in is blank: the first frame", 12500, True),
    ("the middle of a short one is blank: the first frame", 1500, True),
    ("no length known: the first frame", 0, False),
)

# What the camera looks at, upright and as anyone in front of it sees it: four corners of different colours.
SCENE = ("red", "green", "blue", "white")


def corners(values):
    return dict(zip(vm.CORNERS, values))


def uprights():
    cases = []
    for camera in ("back", "front"):
        for turn in (90, 0, 180, 270):
            # The sensor gives the scene turned back by the turn the platform says it needs.
            sensor = vm.turned(SCENE, (360 - turn) % 360)
            cases.append({"case": f"the {camera} camera, a turn of {turn}", "camera": camera, "turn": turn,
                          "sensor": corners(sensor), "file": corners(vm.upright(sensor, turn)),
                          "live": corners(vm.preview(sensor, turn, camera == "front")),
                          "mirrored_file": corners(vm.sent(sensor, turn, camera == "front", True))})
    return cases


def build():
    return {
        "how_to_read": __doc__,
        "limits": dict(vm.LIMITS, **{"magic": vm.MAGIC.hex().upper(), "version": vm.VERSION,
                                     "voice-suffix": vm.VOICE_SUFFIX, "video-extensions": list(vm.VIDEO_EXTENSIONS),
                                     "photo-extensions": list(vm.PHOTO_EXTENSIONS)}),
        "tags_written": [{"duration_ms": d, "side": s, "random": r.hex().upper(),
                          "tag": vm.write_tag(d, s, r).hex().upper()}
                         for d, s, r in ((12500, 480, R20), (1000, 480, R20B), (60000, 480, R20), (7300, 2160, R20B))],
        "tags_read": [{"case": name, "id": value.hex().upper(), **vm.read_tag(value)} for name, value in TAGS_READ],
        "kinds": [{"case": case, "name": name, "size": size, "id": value.hex().upper(),
                   **vm.kind_of(name, size, value)} for case, name, size, value in KINDS],
        "names": [{"random": r.hex().upper(), "name": vm.file_name(r)}
                  for r in (bytes.fromhex("1a2b3c4d"), bytes(4), bytes.fromhex("ffffffff"))],
        "recordings": [{"elapsed_ms": ms, "locked": locked, "after": vm.after_recording(ms, locked),
                        "stops": vm.stops_at(ms)} for ms, locked in RECORDINGS],
        "budgets": [{"duration_ms": ms, "video_kbps": v, "audio_kbps": a, "bytes": vm.budget_bytes(ms, v, a)}
                    for ms, v, a in BUDGETS],
        "lengths": [{"duration_ms": ms, "text": vm.length_text(ms)} for ms in LENGTHS],
        "uprights": uprights(),
        "voiceNames": [{"case": case, "name": name, "voice": vm.is_voice_note_name(name), "kind": vm.kind_of_name(name)}
                       for case, name, _ in VOICE_NAMES],
        "covers": [{"case": case, "duration_ms": ms, "blank": blank, "cover_ms": vm.cover_ms(ms, blank)}
                   for case, ms, blank in COVERS],
    }


def main():
    data = build()
    for case, name, voice in VOICE_NAMES:
        assert vm.is_voice_note_name(name) == voice, case
    assert vm.budget_bytes(vm.LIMITS["max-ms"], vm.LIMITS["video-max-kbps"]) <= vm.LIMITS["cap-bytes"]
    for item in data["names"]:
        assert vm.NAME.fullmatch(item["name"])
    for case, ms, blank in COVERS:
        # Never past the middle nor past a second, at the start only for a blank frame or no length.
        cover = vm.cover_ms(ms, blank)
        assert 0 <= cover <= min(vm.COVER_AT_MS, max(0, ms) // 2), case
        assert (cover == 0) == (blank or ms <= 0), case
    for item in data["uprights"]:
        # The file stands as the scene does and is never mirrored; the front camera's live circle is a mirror.
        assert tuple(item["file"].values()) == SCENE
        assert tuple(item["live"].values()) == (vm.mirrored(SCENE) if item["camera"] == "front" else SCENE)
        # Mirror video messages on: the file is what the live circle showed, for either camera.
        assert item["mirrored_file"] == item["live"]
        sensor = tuple(item["sensor"].values())
        assert vm.sent(sensor, item["turn"], item["camera"] == "front", False) == SCENE
    text = json.dumps(data, indent=1, ensure_ascii=False) + "\n"
    if "--check" in sys.argv[1:]:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            print("video_message_vectors.json: out of date; run tools/video-messages/build_video_message_vectors.py",
                  file=sys.stderr)
            return 1
        print("video_message_vectors.json: up to date")
        return 0
    OUT.write_text(text, encoding="utf-8")
    print(f"wrote {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
