"""Checks the file of a circle, and the id it is sent with, against docs/VIDEO-MESSAGES.md (task 26): the file by
section 2, its tag against the file by section 9, and with --sender desktop what section 7 adds for the desktop's
own files. It reads the headers only (the boxes, the sample entries, the AAC config, the metadata keys); it decodes no
picture and no sound.

    python3 -I tools/video-messages/check_circle_file.py FILE [--id <64 hex>] [--sender desktop]
        one file; without --id the tag rules are not checked
    python3 -I -W error tools/video-messages/check_circle_file.py --self-test
        the samples, and one mutation a rule

The rules of every circle (sections 2 and 9), each named in what it prints:

- "boxes": the file is whole MP4 boxes, each inside the one that holds it.
- "ftyp-first": the first box is ftyp, as an MP4 begins ("Container: MP4").
- "no-camera-metadata": no place, no date beyond the container's own, no device name: no ©xyz, loci, ©day, ©mak or
  ©mod box anywhere, and no QuickTime key of a place, a date, a make or a model.
- "video-h264": one video track, its sample entry avc1 with its avcC.
- "video-profile": Baseline (66) or Main (77).
- "video-level": at most 3.1.
- "video-side": 480 by 480, in the sample entry and in the track header.
- "video-upright": the track header's matrix is the identity: the turn is in the pixels, not in a flag.
- "video-fps": at most 30 pictures a second over the track, with one of slack; fewer is not checked, as the phones'
  cameras give a variable rate.
- "audio-aac-lc": one sound track, its sample entry mp4a, MPEG-4 audio (esds 0x40) of object type 2, AAC-LC.
- "audio-mono": one channel, in the AAC config and in the sample entry.
- "audio-rate": 48 kHz, or 44.1 where a phone records only that.
- "size-cap": 1 byte to the cap, 10 MiB.
- "tag": the id reads as a circle's (video_messages.read_tag).
- "tag-length": the tag's length is within 100 ms of the file's own (mvhd).
- "tag-side": the tag's side is the file's.

The rules of the desktop's own files (section 7), with --sender desktop:

- "moov-first": the index (moov) comes before the media (mdat).
- "no-udta": no udta box anywhere.

Without --sender desktop the order of the boxes is told as information, not as a rule. A rule that needs what an
earlier one could not find is not checked (no avcC, no profile), so one fault is one line.
"""

import argparse
import contextlib
import hashlib
import io
import struct
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE))

import video_messages as vm  # noqa: E402

SECTION_RULES = ("boxes", "ftyp-first", "no-camera-metadata", "video-h264", "video-profile", "video-level",
                 "video-side", "video-upright", "video-fps", "audio-aac-lc", "audio-mono", "audio-rate", "size-cap",
                 "tag", "tag-length", "tag-side")
DESKTOP_RULES = ("moov-first", "no-udta")
RULES = SECTION_RULES + DESKTOP_RULES
SENDERS = ("desktop",)

PROFILES = {66: "Baseline", 77: "Main"}
MAX_LEVEL = 31
AUDIO_RATES = (48000, 44100)
FPS_TOLERANCE = 1.0
LENGTH_TOLERANCE_MS = 100
IDENTITY = (0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)
AAC_RATES = (96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

# Section 2: "no place, no date beyond the container's own, no device name". The boxes (QuickTime user data and
# iTunes-style items) and the QuickTime metadata keys that carry them in an MP4.
CAMERA_BOXES = {b"\xa9xyz": "a place", b"loci": "a place", b"\xa9day": "a date", b"\xa9mak": "a device name",
                b"\xa9mod": "a device name"}
CAMERA_KEYS = {b"com.apple.quicktime.location.ISO6709": "a place", b"com.apple.quicktime.creationdate": "a date",
               b"com.apple.quicktime.make": "a device name", b"com.apple.quicktime.model": "a device name"}

# Boxes that hold boxes, and where the children of a sample entry start (after its own fields).
CONTAINERS = {b"moov", b"trak", b"mdia", b"minf", b"stbl", b"edts", b"dinf", b"udta", b"mvex", b"moof", b"traf",
              b"ilst"}
VISUAL_ENTRY_FIELDS = 78
SOUND_ENTRY_FIELDS = {0: 28, 1: 44, 2: 64}

# The samples: circles a client wrote, with the id each was sent with. Each must keep every rule.
SAMPLES = (
    {"file": "samples/circle_3a0c0003.mp4",
     "id": "4b51560100000bb801e000000303030303030303030303030303030303030303",
     "sha256": "9e8a77a3edd5330aed3c0b2475eac86bf81d69b67a738382d152235d8ce7c869",
     "made_by": "the desktop's encoder (AirCircleEncoder, #1060) from made-up pictures and a 440 Hz tone, 3 s"},
)


class Malformed(Exception):
    """The file is not whole MP4 boxes."""


class Box:
    def __init__(self, kind, start, size, head, parent):
        self.kind, self.start, self.size, self.head, self.parent = kind, start, size, head, parent
        self.children = []

    @property
    def end(self):
        return self.start + self.size

    @property
    def body(self):
        return self.start + self.head

    def child(self, kind):
        return next((box for box in self.children if box.kind == kind), None)

    def path(self, *kinds):
        box = self
        for kind in kinds:
            box = box.child(kind) if box is not None else None
        return box

    def walk(self):
        for box in self.children:
            yield box
            yield from box.walk()


def parse(data):
    """The tree of boxes of a file; Malformed when a size runs out of the box that holds it."""
    root = Box(b"", 0, len(data), 0, None)
    _parse_into(data, root, 0, len(data), top=True)
    return root


def _parse_into(data, parent, start, end, top=False):
    pos = start
    while pos < end:
        if end - pos < 8:
            # QuickTime may end a udta with a 32-bit zero.
            if parent.kind == b"udta" and data[pos:end] == bytes(4):
                break
            raise Malformed("%d stray bytes at %d" % (end - pos, pos))
        size, kind = struct.unpack(">I4s", data[pos:pos + 8])
        head = 8
        if size == 1:
            if end - pos < 16:
                raise Malformed("a large size cut at %d" % pos)
            size = struct.unpack(">Q", data[pos + 8:pos + 16])[0]
            head = 16
        elif size == 0:
            if not top:
                raise Malformed("a box to the end of the file inside %s" % parent.kind.decode("latin-1"))
            size = end - pos
        if size < head or pos + size > end:
            raise Malformed("%s at %d runs past its end" % (kind.decode("latin-1"), pos))
        box = Box(kind, pos, size, head, parent)
        parent.children.append(box)
        if kind in CONTAINERS:
            _parse_into(data, box, box.body, box.end)
        elif kind == b"stsd":
            _parse_into(data, box, box.body + 8, box.end)
        elif kind == b"meta":
            # An ISO meta is a full box (four bytes of version and flags first); a QuickTime one is not.
            _parse_into(data, box, box.body + (4 if data[box.body:box.body + 4] == bytes(4) else 0), box.end)
        elif kind in (b"avc1", b"avc3"):
            _parse_into(data, box, box.body + VISUAL_ENTRY_FIELDS, box.end)
        elif kind == b"mp4a":
            version = struct.unpack(">H", data[box.body + 8:box.body + 10])[0] if box.size >= box.head + 10 else 0
            _parse_into(data, box, box.body + SOUND_ENTRY_FIELDS.get(version, 28), box.end)
        pos += size


def _full_box_version(data, box):
    return data[box.body]


def _header_times(data, box):
    """(timescale, duration) of an mvhd or an mdhd, version 0 or 1."""
    at = box.body + 4
    if _full_box_version(data, box) == 1:
        timescale, duration = struct.unpack(">IQ", data[at + 16:at + 28])
    else:
        timescale, duration = struct.unpack(">II", data[at + 8:at + 16])
    return timescale, duration


def _track_header(data, tkhd):
    """(the matrix, the width and the height in 16.16) of a tkhd."""
    at = tkhd.body + 4 + (32 if _full_box_version(data, tkhd) == 1 else 20)
    at += 8 + 2 + 2 + 2 + 2
    matrix = struct.unpack(">9I", data[at:at + 36])
    width, height = struct.unpack(">II", data[at + 36:at + 44])
    return matrix, width, height


def _handler(data, trak):
    hdlr = trak.path(b"mdia", b"hdlr")
    return data[hdlr.body + 8:hdlr.body + 12] if hdlr is not None and hdlr.size >= hdlr.head + 12 else None


def _keys(data, keys):
    """The names of a QuickTime keys box."""
    count = struct.unpack(">I", data[keys.body + 4:keys.body + 8])[0]
    at, names = keys.body + 8, []
    for _ in range(count):
        size = struct.unpack(">I", data[at:at + 4])[0] if at + 4 <= keys.end else 0
        if size < 8 or at + size > keys.end:
            raise Malformed("a keys entry runs past its end")
        names.append(bytes(data[at + 8:at + size]))
        at += size
    return names


def _descriptor(data, at, end):
    """(tag, the start of its body, the end of its body) of an MPEG-4 descriptor at `at`."""
    if at + 2 > end:
        raise Malformed("an esds descriptor cut")
    tag, length, at = data[at], 0, at + 1
    for _ in range(4):
        byte = data[at]
        at += 1
        length = (length << 7) | (byte & 0x7F)
        if not byte & 0x80:
            break
    if at + length > end:
        raise Malformed("an esds descriptor runs past its end")
    return tag, at, at + length


def _esds(data, esds):
    """(objectTypeIndication, the AudioSpecificConfig bytes) of an esds box."""
    tag, at, end = _descriptor(data, esds.body + 4, esds.end)
    if tag != 0x03:
        raise Malformed("an esds without its ES descriptor")
    flags = data[at + 2]
    at += 3
    if flags & 0x80:
        at += 2
    if flags & 0x40:
        at += 1 + data[at]
    if flags & 0x20:
        at += 2
    tag, at, config_end = _descriptor(data, at, end)
    if tag != 0x04:
        raise Malformed("an esds without its decoder config")
    object_type = data[at]
    at += 13
    if at >= config_end:
        return object_type, b""
    tag, at, info_end = _descriptor(data, at, config_end)
    return object_type, (data[at:info_end] if tag == 0x05 else b"")


def _audio_config(config):
    """(object type, rate, channels) of an AudioSpecificConfig; rate None for an index with no rate."""
    bits = int.from_bytes(config[:8].ljust(8, b"\x00"), "big")
    taken = 0

    def take(count):
        nonlocal taken
        taken += count
        return (bits >> (64 - taken)) & ((1 << count) - 1)

    object_type = take(5)
    if object_type == 31:
        object_type = 32 + take(6)
    index = take(4)
    rate = take(24) if index == 15 else (AAC_RATES[index] if index < len(AAC_RATES) else None)
    return object_type, rate, take(4)


class Report:
    def __init__(self):
        self.failures = []
        self.facts = {}

    def fail(self, rule, why):
        self.failures.append((rule, why))

    @property
    def rules(self):
        return [rule for rule, _ in self.failures]


def check(data, file_id=None, sender=None):
    """What a file of a circle breaks: a Report whose failures are [(rule, why)], empty when it keeps every rule.
    file_id None: the tag rules are not checked; sender "desktop": section 7's rules too."""
    if sender is not None and sender not in SENDERS:
        raise ValueError("a sender is one of %s" % ", ".join(SENDERS))
    report = Report()
    report.facts["bytes"] = len(data)
    if not 0 < len(data) <= vm.LIMITS["cap-bytes"]:
        report.fail("size-cap", "%d bytes, the cap is %d" % (len(data), vm.LIMITS["cap-bytes"]))
    tag = None
    if file_id is not None:
        tag = vm.read_tag(file_id)
        if not tag["circle"]:
            report.fail("tag", "the id does not read as a circle's")
            tag = None
    try:
        root = parse(data)
        _check_boxes(data, root, tag, sender, report)
    except Malformed as error:
        report.fail("boxes", str(error))
    except (struct.error, IndexError):
        report.fail("boxes", "a header is cut short")
    return report


def _check_boxes(data, root, tag, sender, report):
    kinds = [box.kind for box in root.children]
    report.facts["order"] = ", ".join(kind.decode("latin-1") for kind in kinds) or "none"
    if not kinds or kinds[0] != b"ftyp":
        report.fail("ftyp-first", "the first box is %s" % (kinds[0].decode("latin-1") if kinds else "none"))
    moov = root.child(b"moov")
    if sender == "desktop":
        if moov is None or b"mdat" in kinds[:kinds.index(b"moov")]:
            report.fail("moov-first", "no moov" if moov is None else "moov comes after mdat")
        if any(box.kind == b"udta" for box in root.walk()):
            report.fail("no-udta", "a udta box is there")
    found = sorted({CAMERA_BOXES[box.kind] for box in root.walk() if box.kind in CAMERA_BOXES} |
                   {CAMERA_KEYS[name] for box in root.walk() if box.kind == b"keys"
                    for name in _keys(data, box) if name in CAMERA_KEYS})
    if found:
        report.fail("no-camera-metadata", "it names %s" % " and ".join(found))
    if moov is None:
        return
    mvhd = moov.child(b"mvhd")
    if mvhd is None:
        raise Malformed("a moov without its mvhd")
    timescale, duration = _header_times(data, mvhd)
    if timescale == 0:
        raise Malformed("an mvhd whose timescale is 0")
    length_ms = duration * 1000 / timescale
    report.facts["length_ms"] = length_ms
    tracks = {}
    for trak in moov.children:
        if trak.kind == b"trak":
            tracks.setdefault(_handler(data, trak), []).append(trak)
    side = _check_video(data, tracks.get(b"vide", []), report)
    _check_audio(data, tracks.get(b"soun", []), report)
    if tag is not None:
        report.facts["tag"] = (tag["duration_ms"], tag["side"])
        if abs(tag["duration_ms"] - length_ms) > LENGTH_TOLERANCE_MS:
            report.fail("tag-length", "the tag says %d ms, the file %.1f ms" % (tag["duration_ms"], length_ms))
        if side is not None and tag["side"] != side:
            report.fail("tag-side", "the tag says %d, the file is %d wide" % (tag["side"], side))


def _check_video(data, tracks, report):
    """The video rules; the file's side (the sample entry's width) once its avc1 is found, else None."""
    entry = tracks[0].path(b"mdia", b"minf", b"stbl", b"stsd") if len(tracks) == 1 else None
    avc1 = entry.child(b"avc1") if entry is not None else None
    avcc = avc1.child(b"avcC") if avc1 is not None else None
    if avcc is None or avcc.size < avcc.head + 4:
        report.fail("video-h264", "%d video tracks" % len(tracks) if len(tracks) != 1 else
                    "its sample entry is not avc1 with an avcC")
        return None
    trak = tracks[0]
    profile, level = data[avcc.body + 1], data[avcc.body + 3]
    report.facts["video"] = "H.264 %s %d.%d" % (PROFILES.get(profile, str(profile)), level // 10, level % 10)
    if profile not in PROFILES:
        report.fail("video-profile", "profile %d, not Baseline (66) or Main (77)" % profile)
    if level > MAX_LEVEL:
        report.fail("video-level", "level %d.%d, over 3.1" % (level // 10, level % 10))
    width, height = struct.unpack(">HH", data[avc1.body + 24:avc1.body + 28])
    tkhd = trak.child(b"tkhd")
    if tkhd is None:
        raise Malformed("a video track without its tkhd")
    matrix, track_width, track_height = _track_header(data, tkhd)
    report.facts["side"] = "%dx%d" % (width, height)
    side = vm.LIMITS["side-px"]
    if (width, height, track_width, track_height) != (side, side, side << 16, side << 16):
        report.fail("video-side", "%dx%d in its sample entry, %gx%g in its track header, not %dx%d" % (
            width, height, track_width / 65536, track_height / 65536, side, side))
    if matrix != IDENTITY:
        report.fail("video-upright", "its track header turns or mirrors it")
    stts = trak.path(b"mdia", b"minf", b"stbl", b"stts")
    mdhd = trak.path(b"mdia", b"mdhd")
    if stts is None or mdhd is None:
        raise Malformed("a video track without its stts or mdhd")
    timescale, _ = _header_times(data, mdhd)
    count = struct.unpack(">I", data[stts.body + 4:stts.body + 8])[0]
    if stts.body + 8 + 8 * count > stts.end:
        raise Malformed("an stts of %d entries runs past its end" % count)
    pictures, ticks = 0, 0
    for at in range(stts.body + 8, stts.body + 8 + 8 * count, 8):
        samples, delta = struct.unpack(">II", data[at:at + 8])
        pictures += samples
        ticks += samples * delta
    fps = pictures * timescale / ticks if ticks and timescale else 0.0
    report.facts["fps"] = fps
    if fps > vm.LIMITS["fps"] + FPS_TOLERANCE:
        report.fail("video-fps", "%.2f pictures a second, over %d" % (fps, vm.LIMITS["fps"]))
    return width


def _check_audio(data, tracks, report):
    entry = tracks[0].path(b"mdia", b"minf", b"stbl", b"stsd") if len(tracks) == 1 else None
    mp4a = entry.child(b"mp4a") if entry is not None else None
    esds = mp4a.child(b"esds") if mp4a is not None else None
    if esds is None:
        report.fail("audio-aac-lc", "%d sound tracks" % len(tracks) if len(tracks) != 1 else
                    "its sample entry is not mp4a with an esds")
        return
    object_type, config = _esds(data, esds)
    audio_type, rate, channels = _audio_config(config) if config else (None, None, None)
    if object_type != 0x40 or audio_type != 2:
        report.fail("audio-aac-lc", "esds object type 0x%02X, audio object type %s, not 0x40 and 2 (AAC-LC)" % (
            object_type, audio_type))
        return
    entry_channels = struct.unpack(">H", data[mp4a.body + 16:mp4a.body + 18])[0]
    report.facts["audio"] = "AAC-LC, %d channel%s, %s Hz" % (channels, "" if channels == 1 else "s", rate)
    if channels != 1 or entry_channels != 1:
        report.fail("audio-mono", "%d channels in its AAC config, %d in its sample entry" % (channels, entry_channels))
    if rate not in AUDIO_RATES:
        report.fail("audio-rate", "%s Hz, not 48000 or 44100" % rate)


def summary(report):
    facts = report.facts
    parts = ["%s, %s, %.2f a second" % (facts.get("video"), facts.get("side"), facts.get("fps", 0.0)),
             str(facts.get("audio")), "%.1f ms, %d bytes" % (facts.get("length_ms", 0.0), facts["bytes"])]
    if "tag" in facts:
        parts.append("tag %d ms, %d" % facts["tag"])
    return "; ".join(parts)


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("file", nargs="?", type=Path)
    parser.add_argument("--id", help="the 32-byte id the file is sent with, 64 hex digits")
    parser.add_argument("--sender", choices=SENDERS, help="also the rules section 7 sets for this sender's files")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        suite = unittest.defaultTestLoader.loadTestsFromTestCase(SelfTest)
        return 0 if unittest.TextTestRunner(stream=sys.stdout, verbosity=1).run(suite).wasSuccessful() else 1
    if args.file is None:
        parser.error("a file, or --self-test")
    try:
        file_id = bytes.fromhex(args.id) if args.id is not None else None
    except ValueError:
        parser.error("--id is 64 hex digits")
    if file_id is not None and len(file_id) != vm.TAG_BYTES:
        parser.error("--id is 64 hex digits")
    report = check(args.file.read_bytes(), file_id, args.sender)
    sections = "sections 2, 7 and 9" if args.sender else "sections 2 and 9"
    if report.failures:
        print("%s: breaks %d rule%s of %s" % (args.file.name, len(report.failures),
                                              "" if len(report.failures) == 1 else "s", sections))
        for rule, why in report.failures:
            print("  %s: %s" % (rule, why))
    else:
        print("%s: keeps every rule of %s (%s)" % (args.file.name, sections, summary(report)))
    if file_id is None:
        print("  tag, tag-length, tag-side: not checked (no --id)")
    if "order" in report.facts:
        print("  info: the boxes in order: %s" % report.facts["order"])
    return 1 if report.failures else 0


# ---- self-test ----------------------------------------------------------------------------------------------------

def _find(data, *kinds, handler=None):
    """The box at a path of kinds from the top; with handler, the path starts at that track of the moov."""
    root = parse(bytes(data))
    if handler is None:
        return root.path(*kinds)
    trak = next(t for t in root.path(b"moov").children if t.kind == b"trak" and _handler(data, t) == handler)
    return trak.path(*kinds)


def _shift_chunks(data, delta):
    """Moves every chunk offset (stco, co64) by delta: the media moved by that many bytes."""
    for box in parse(bytes(data)).walk():
        if box.kind in (b"stco", b"co64"):
            count = struct.unpack(">I", data[box.body + 4:box.body + 8])[0]
            width, form = (4, ">I") if box.kind == b"stco" else (8, ">Q")
            for at in range(box.body + 8, box.body + 8 + width * count, width):
                data[at:at + width] = struct.pack(form, struct.unpack(form, data[at:at + width])[0] + delta)


def _splice(data, holder, at, removed, inserted):
    """The file with `removed` bytes at `at`, inside the box holder, replaced by `inserted`: the sizes of holder and
    of the boxes above it follow, and so do the chunk offsets (the media after the index)."""
    delta = len(inserted) - removed
    out = bytearray(data[:at] + inserted + data[at + removed:])
    box = holder
    while box is not None and box.kind:
        size = struct.unpack(">I", out[box.start:box.start + 4])[0]
        out[box.start:box.start + 4] = struct.pack(">I", size + delta)
        box = box.parent
    _shift_chunks(out, delta)
    return out


def _patch(data, at, value):
    out = bytearray(data)
    out[at:at + len(value)] = value
    return out


def _box(kind, body):
    return struct.pack(">I4s", 8 + len(body), kind) + body


def _audio_config_at(data):
    esds = _find(data, b"mdia", b"minf", b"stbl", b"stsd", b"mp4a", b"esds", handler=b"soun")
    _, at, end = _descriptor(data, esds.body + 4, esds.end)
    at += 3
    _, at, end = _descriptor(data, at, end)
    _, at, _ = _descriptor(data, at + 13, end)
    return at


def _with_config(data, object_type=None, index=None, channels=None):
    """The file with its AudioSpecificConfig's first 13 bits changed (object type 5, rate index 4, channels 4)."""
    at = _audio_config_at(data)
    bits = int.from_bytes(data[at:at + 2], "big")
    old = (bits >> 11, (bits >> 7) & 0xF, (bits >> 3) & 0xF)
    new = (old[0] if object_type is None else object_type, old[1] if index is None else index,
           old[2] if channels is None else channels)
    value = (new[0] << 11) | (new[1] << 7) | (new[2] << 3) | (bits & 0x7)
    return _patch(data, at, value.to_bytes(2, "big"))


def _moov_last(data):
    root = parse(bytes(data))
    moov = root.child(b"moov")
    out = bytearray(data[:moov.start] + data[moov.end:] + data[moov.start:moov.end])
    _shift_chunks(out, -moov.size)
    return out


def _text(kind, text):
    """A QuickTime user data text item: its length, its language, its text."""
    return _box(kind, struct.pack(">HH", len(text), 0) + text)


def _in_moov(data, box):
    """The file with a box added at the end of its moov."""
    moov = parse(bytes(data)).child(b"moov")
    return _splice(data, moov, moov.end, 0, box)


def _mdta(pairs, full_box=True):
    """A QuickTime metadata box of keys and their text values; full_box False writes it as QuickTime does, with no
    version and flags."""
    keys = b"".join(struct.pack(">I4s", 8 + len(name), b"mdta") + name for name, _ in pairs)
    items = b"".join(_box(struct.pack(">I", index + 1), _box(b"data", struct.pack(">II", 1, 0) + value))
                     for index, (_, value) in enumerate(pairs))
    body = (_box(b"hdlr", bytes(8) + b"mdta" + bytes(13)) + _box(b"keys", struct.pack(">II", 0, len(pairs)) + keys) +
            _box(b"ilst", items))
    return _box(b"meta", (bytes(4) if full_box else b"") + body)


def _itunes(kind, text):
    """An iTunes-style item in udta/meta/ilst."""
    item = _box(kind, _box(b"data", struct.pack(">II", 1, 0) + text))
    return _box(b"udta", _box(b"meta", bytes(4) + _box(b"hdlr", bytes(8) + b"mdir" + bytes(13)) + _box(b"ilst", item)))


def _pictures_every(data, delta):
    """The file with every picture of its video lasting delta ticks of its track."""
    stts = _find(data, b"mdia", b"minf", b"stbl", b"stts", handler=b"vide")
    out = bytearray(data)
    count = struct.unpack(">I", out[stts.body + 4:stts.body + 8])[0]
    for at in range(stts.body + 8, stts.body + 8 + 8 * count, 8):
        samples, _ = struct.unpack(">II", out[at:at + 8])
        out[at:at + 8] = struct.pack(">II", samples, delta)
    return out


def _entry_side(data, side):
    avc1 = _find(data, b"mdia", b"minf", b"stbl", b"stsd", b"avc1", handler=b"vide")
    return _patch(data, avc1.body + 24, struct.pack(">HH", side, side))


def _track_side(data, side):
    tkhd = _find(data, b"tkhd", handler=b"vide")
    at = tkhd.body + 4 + (32 if data[tkhd.body] == 1 else 20) + 16 + 36
    return _patch(data, at, struct.pack(">II", side << 16, side << 16))


def _entry_channels(data, channels):
    mp4a = _find(data, b"mdia", b"minf", b"stbl", b"stsd", b"mp4a", handler=b"soun")
    return _patch(data, mp4a.body + 16, struct.pack(">H", channels))


def _turned(data):
    tkhd = _find(data, b"tkhd", handler=b"vide")
    at = tkhd.body + 4 + (32 if data[tkhd.body] == 1 else 20) + 16
    return _patch(data, at, struct.pack(">9I", 0, 0x10000, 0, 0xFFFF0000, 0, 0, 0, 0, 0x40000000))


def _avcc_byte(data, offset, value):
    avcc = _find(data, b"mdia", b"minf", b"stbl", b"stsd", b"avc1", b"avcC", handler=b"vide")
    return _patch(data, avcc.body + offset, bytes([value]))


def _without_sound(data):
    moov = parse(bytes(data)).child(b"moov")
    trak = next(t for t in moov.children if t.kind == b"trak" and _handler(data, t) == b"soun")
    return _splice(data, moov, trak.start, trak.size, b"")


def _padded_to(data, size):
    return bytearray(data) + _box(b"free", bytes(size - len(data) - 8))


def _tag(length_ms, side=480):
    return vm.write_tag(length_ms, side, bytes(range(1, 21)))


# The sample's video runs at 15360 ticks a second: 512 a picture is 30 a second, 496 is 30.97, 495 is 31.03.
TICKS_31_03, TICKS_30_97, TICKS_15 = 495, 496, 1024


class SelfTest(unittest.TestCase):
    """The samples keep every rule; one mutation of a sample's headers (or of its id) breaks exactly one rule, and
    every rule has one; what the contract does not ask breaks nothing."""

    def sample(self):
        item = SAMPLES[0]
        data = (HERE / item["file"]).read_bytes()
        return data, bytes.fromhex(item["id"])

    def mutations(self):
        """(rule, what, the file, its id, the sender whose rules are checked)."""
        data, file_id = self.sample()
        length = vm.read_tag(file_id)["duration_ms"]
        place = [(b"com.apple.quicktime.location.ISO6709", b"+41.0100+028.9700/")]
        return (
            ("boxes", "the file cut by a byte", data[:-1], file_id, None),
            ("ftyp-first", "ftyp named free", _patch(data, 4, b"free"), file_id, None),
            ("no-camera-metadata", "a place in the QuickTime keys of the moov", _in_moov(data, _mdta(place)),
             file_id, None),
            ("video-h264", "the video's sample entry named hvc1",
             _patch(data, _find(data, b"mdia", b"minf", b"stbl", b"stsd", b"avc1", handler=b"vide").start + 4,
                    b"hvc1"), file_id, None),
            ("video-profile", "the avcC says High (100)", _avcc_byte(data, 1, 100), file_id, None),
            ("video-level", "the avcC says level 4.0", _avcc_byte(data, 3, 40), file_id, None),
            ("video-side", "640 by 640 in the sample entry and the track header, the tag says 640",
             _track_side(_entry_side(data, 640), 640), _tag(length, 640), None),
            ("video-upright", "the track header turns it a quarter", _turned(data), file_id, None),
            ("video-fps", "31.03 pictures a second", _pictures_every(data, TICKS_31_03), file_id, None),
            ("audio-aac-lc", "the AAC config says AAC Main (1)", _with_config(data, object_type=1), file_id, None),
            ("audio-mono", "the AAC config says two channels", _with_config(data, channels=2), file_id, None),
            ("audio-rate", "the AAC config says 16 kHz", _with_config(data, index=8), file_id, None),
            ("size-cap", "a free box takes it a byte over the cap",
             _padded_to(data, vm.LIMITS["cap-bytes"] + 1), file_id, None),
            ("tag", "an ordinary id", data, bytes.fromhex("5d0f7a1c" * 8), None),
            ("tag-length", "the tag says 101 ms more", data, _tag(length + 101), None),
            ("tag-side", "the tag says 481", data, _tag(length, 481), None),
            ("moov-first", "moov moved after mdat, the chunk offsets with it", _moov_last(data), file_id, "desktop"),
            ("no-udta", "a udta naming the encoder", _in_moov(data, _box(b"udta", _text(b"\xa9too", b"Lavf61"))),
             file_id, "desktop"),
        )

    def test_the_samples_are_the_files_named_and_keep_every_rule(self):
        for item in SAMPLES:
            for sender in (None,) + SENDERS:
                with self.subTest(sample=item["file"], sender=sender):
                    data = (HERE / item["file"]).read_bytes()
                    self.assertEqual(hashlib.sha256(data).hexdigest(), item["sha256"])
                    report = check(data, bytes.fromhex(item["id"]), sender)
                    self.assertEqual(report.failures, [])
                    self.assertEqual(report.facts["side"], "480x480")
                    self.assertAlmostEqual(report.facts["fps"], 30.0)
                    self.assertEqual(report.facts["order"], "ftyp, moov, mdat")

    def test_each_mutation_breaks_exactly_its_rule(self):
        for rule, what, data, file_id, sender in self.mutations():
            with self.subTest(rule=rule, what=what):
                self.assertEqual(check(bytes(data), file_id, sender).rules, [rule])

    def test_a_rule_of_every_circle_breaks_alone_for_the_desktop_too(self):
        for rule, what, data, file_id, sender in self.mutations():
            if sender is None:
                with self.subTest(rule=rule, what=what):
                    self.assertEqual(check(bytes(data), file_id, "desktop").rules, [rule])

    def test_the_desktop_rules_are_only_the_desktops(self):
        for rule, what, data, file_id, sender in self.mutations():
            if sender is not None:
                with self.subTest(rule=rule, what=what):
                    report = check(bytes(data), file_id)
                    self.assertEqual(report.failures, [])
        self.assertEqual(check(bytes(_moov_last(self.sample()[0])), None).facts["order"], "ftyp, mdat, moov")

    def test_a_rule_reads_each_header_it_names(self):
        data, file_id = self.sample()
        length = vm.read_tag(file_id)["duration_ms"]
        cases = (
            ("video-side", "the track header alone says 640", _track_side(data, 640), file_id),
            ("video-side", "the sample entry alone says 640, the tag 640", _entry_side(data, 640), _tag(length, 640)),
            ("audio-mono", "the sample entry alone says two channels", _entry_channels(data, 2), file_id),
        )
        for rule, what, mutated, mutated_id in cases:
            with self.subTest(what=what):
                self.assertEqual(check(bytes(mutated), mutated_id).rules, [rule])

    def test_every_place_date_and_device_name_is_seen(self):
        data, file_id = self.sample()
        cases = (
            ("a place in udta", _box(b"udta", _text(b"\xa9xyz", b"+41.01+028.97/")), "a place"),
            ("a place as loci", _box(b"udta", _box(b"loci", bytes(18))), "a place"),
            ("a date in udta", _box(b"udta", _text(b"\xa9day", b"2026-12-09")), "a date"),
            ("a make in udta", _box(b"udta", _text(b"\xa9mak", b"Apple")), "a device name"),
            ("a model in udta", _box(b"udta", _text(b"\xa9mod", b"iPhone")), "a device name"),
            ("a date as an iTunes item", _itunes(b"\xa9day", b"2026-12-09"), "a date"),
            ("a date key", _mdta([(b"com.apple.quicktime.creationdate", b"2026-12-09T10:00:00+0300")]), "a date"),
            ("a make key", _mdta([(b"com.apple.quicktime.make", b"Apple")]), "a device name"),
            ("a model key, QuickTime's meta", _mdta([(b"com.apple.quicktime.model", b"iPhone")], full_box=False),
             "a device name"),
        )
        for what, box, says in cases:
            with self.subTest(what=what):
                report = check(bytes(_in_moov(data, box)), file_id)
                self.assertEqual(report.failures, [("no-camera-metadata", "it names %s" % says)])

    def test_every_rule_has_a_mutation(self):
        self.assertEqual(sorted(rule for rule, _, _, _, _ in self.mutations()), sorted(RULES))

    def test_the_mutated_boxes_still_parse_where_only_a_value_changed(self):
        for rule, what, data, file_id, sender in self.mutations():
            if rule != "boxes":
                with self.subTest(rule=rule):
                    parse(bytes(data))

    def test_what_the_contract_allows_passes(self):
        data, file_id = self.sample()
        length = vm.read_tag(file_id)["duration_ms"]
        cases = (
            ("Baseline (66), as Android's MediaCodec writes", _avcc_byte(data, 1, 66), file_id),
            ("level 3.0", _avcc_byte(data, 3, 30), file_id),
            ("44.1 kHz", _with_config(data, index=4), file_id),
            ("30.97 pictures a second", _pictures_every(data, TICKS_30_97), file_id),
            ("15 pictures a second: fewer is not checked", _pictures_every(data, TICKS_15), file_id),
            ("the tag 100 ms over the file", data, _tag(length + 100)),
            ("the tag 100 ms under the file", data, _tag(length - 100)),
            ("exactly the cap", _padded_to(data, vm.LIMITS["cap-bytes"]), file_id),
            ("no id: the tag is not checked", data, None),
            ("moov after mdat: section 2 asks no order", _moov_last(data), file_id),
            ("a udta naming the encoder", _in_moov(data, _box(b"udta", _text(b"\xa9too", b"Lavf61"))), file_id),
            ("a udta ended by a 32-bit zero",
             _in_moov(data, _box(b"udta", _text(b"\xa9too", b"Lavf61") + bytes(4))), file_id),
            ("Android's keys: the system's version and the capture rate",
             _in_moov(data, _mdta([(b"com.android.version", b"14"), (b"com.android.capture.fps", b"30")])),
             file_id),
        )
        for what, mutated, mutated_id in cases:
            with self.subTest(what=what):
                self.assertEqual(check(bytes(mutated), mutated_id).failures, [])

    def test_what_a_rule_needs_is_not_checked_twice(self):
        data, file_id = self.sample()
        self.assertEqual(check(bytes(_without_sound(data)), file_id).rules, ["audio-aac-lc"])
        self.assertEqual(check(bytes(_with_config(data, object_type=1, channels=2)), file_id).rules, ["audio-aac-lc"])
        self.assertEqual(check(b"", file_id).rules, ["size-cap", "ftyp-first"])
        self.assertEqual(check(b"", file_id, "desktop").rules, ["size-cap", "ftyp-first", "moov-first"])
        self.assertEqual(check(struct.pack(">I4s", 4, b"ftyp") + bytes(8), file_id).rules, ["boxes"])
        with self.assertRaises(ValueError):
            check(data, file_id, "android")

    def test_a_count_past_its_box_is_malformed(self):
        data, file_id = self.sample()
        stts = _find(data, b"mdia", b"minf", b"stbl", b"stts", handler=b"vide")
        count = struct.unpack(">I", data[stts.body + 4:stts.body + 8])[0]
        for more in (1, 0xFFFFFFFF - count):
            with self.subTest(more=more):
                mutated = _patch(data, stts.body + 4, struct.pack(">I", count + more))
                self.assertEqual(check(bytes(mutated), file_id).rules, ["boxes"])
        keys = _mdta([(b"com.android.version", b"14")])
        at = keys.index(b"keys") + 8
        cut = keys[:at] + struct.pack(">I", 2) + keys[at + 4:]
        self.assertEqual(check(bytes(_in_moov(data, cut)), file_id).rules, ["boxes"])

    def test_the_command_line(self):
        item = SAMPLES[0]
        path = str(HERE / item["file"])

        def run(*argv):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                code = main(list(argv))
            return code, out.getvalue()

        code, text = run(path, "--id", item["id"])
        self.assertEqual(code, 0)
        self.assertIn("keeps every rule of sections 2 and 9 (H.264 Main 3.1, 480x480, 30.00 a second; AAC-LC, "
                      "1 channel, 48000 Hz; 3000.0 ms, 31186 bytes; tag 3000 ms, 480)", text)
        self.assertIn("  info: the boxes in order: ftyp, moov, mdat", text)
        code, text = run(path, "--id", item["id"], "--sender", "desktop")
        self.assertEqual(code, 0)
        self.assertIn("keeps every rule of sections 2, 7 and 9", text)
        code, text = run(path, "--id", _tag(3200).hex())
        self.assertEqual(code, 1)
        self.assertIn("breaks 1 rule of sections 2 and 9\n  tag-length: the tag says 3200 ms, the file 3000.0 ms",
                      text)
        code, text = run(path)
        self.assertEqual(code, 0)
        self.assertIn("tag, tag-length, tag-side: not checked (no --id)", text)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
