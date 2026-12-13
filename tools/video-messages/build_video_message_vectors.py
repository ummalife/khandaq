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
"""

import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE))

import video_messages as vm  # noqa: E402

OUT = HERE / "video_message_vectors.json"
R20 = bytes(range(1, 21))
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
                          "live": corners(vm.preview(sensor, turn, camera == "front"))})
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
    }


def main():
    data = build()
    assert vm.budget_bytes(vm.LIMITS["max-ms"], vm.LIMITS["video-max-kbps"]) <= vm.LIMITS["cap-bytes"]
    for item in data["names"]:
        assert vm.NAME.fullmatch(item["name"])
    for item in data["uprights"]:
        # The file stands as the scene does and is never mirrored; the front camera's live circle is a mirror.
        assert tuple(item["file"].values()) == SCENE
        assert tuple(item["live"].values()) == (vm.mirrored(SCENE) if item["camera"] == "front" else SCENE)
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
