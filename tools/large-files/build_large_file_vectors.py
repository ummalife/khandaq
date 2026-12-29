#!/usr/bin/env python3
"""The shared test vectors of files up to 2 GB (task 14, docs/LARGE-FILES.md): the rules of the contract as a reference
implementation, the cases, and large_file_vectors.json, which the tests of the clients read.

    python3 -I build_large_file_vectors.py [--check] [FILE]     FILE: large_file_vectors.json next to this script

Every "expect" is written by hand and must be what the reference says; --check also fails when the file differs from
what this script writes.
"""
import hashlib
import json
import struct
import sys
from pathlib import Path

KIB = 1024
MIB = 1024 * KIB
GIB = 1024 * MIB

CAP_BYTES = 2 * GIB                 # one cap a client, both kinds of chat, both directions (section 2)
V1_GROUP_CAP_BYTES = 200 * MIB      # what every shipped client takes in a group (section 3)
CHUNK_PAYLOAD = 36_952              # TOX_MAX_NGC_FILE_AND_HEADER_SIZE 37000 - the chunk header 48
MAGIC = bytes([0x66, 0x77, 0x88, 0x11, 0x34, 0x35])
NAME_FIELD = 255
NOTICE_HOLD_MS = 10_000
NACK_REQUESTS = 24
NACK_WINDOW_MS = 10 * 60 * 1000
NACK_INDICES = 256
RATE_ALPHA = 0.3
ETA_AFTER_S = 3
KEEP_OPEN_OVER_S = 300              # iOS says "Keep Khandaq open until the file is sent" above this time left
SPACE_MARGIN_MIN = 100 * 1000 * 1000
PHONE_AUTO_BYTES = V1_GROUP_CAP_BYTES  # the most a phone takes without a tap (section 2, automatic download)
VOICE_AUTO_BYTES = 4 * MIB          # a voice note comes by itself up to this, under every choice
LONG_SEND_ASK_SECONDS = 15 * 60     # D2: a group send asks first when it takes longer than this (section 3)
PACE_BYTES = 512 * KIB              # what a sender uploads of group files a second, a packet once a member
RELAY_PACE_BYTES = 64 * KIB         # what goes over relays a second, a packet once whatever its members


def shown_bytes(cap):
    """A cap as the words say it: whole GiB or MiB in the decimal units sizes are shown in."""
    if cap >= GIB and cap % GIB == 0:
        return cap // GIB * 1_000_000_000
    if cap >= MIB and cap % MIB == 0:
        return cap // MIB * 1_000_000
    return cap


def verdict(size):
    """What a file of `size` bytes is: refused, or sent in a person's chat and in a group as v1 or v2."""
    if size <= 0:
        return {"person": "empty", "group": "empty"}
    if size > CAP_BYTES:
        return {"person": "tooLarge", "group": "tooLarge"}
    return {"person": "send", "group": "v1" if size <= V1_GROUP_CAP_BYTES else "v2"}


def chunks(size):
    return (size + CHUNK_PAYLOAD - 1) // CHUNK_PAYLOAD


def eta_words(seconds):
    """The words of a time left: ["lessThanMinute"], ["minutes", m], ["hoursMinutes", h, m] or ["moreThanDay"]."""
    if seconds <= 45:
        return ["lessThanMinute"]
    minutes = (seconds + 30) // 60
    if minutes < 60:
        return ["minutes", max(1, minutes)]
    if minutes < 24 * 60:
        return ["hoursMinutes", minutes // 60, minutes % 60]
    return ["moreThanDay"]


def percent(done, size):
    """Never 100 before the last byte."""
    if size <= 0:
        return 0
    if done >= size:
        return 100
    return min(99, done * 100 // size)


def rates(samples):
    """Bytes per second after each 1 s sample: an exponential average, the first sample taken as it is."""
    out = []
    rate = None
    for sample in samples:
        rate = float(sample) if rate is None else RATE_ALPHA * sample + (1 - RATE_ALPHA) * rate
        out.append(round(rate, 3))
    return out


def eta_seconds(size, done, rate, elapsed_s):
    """Seconds left, or None while there is no ETA to show: the first 3 s, and a rate of 0."""
    if elapsed_s < ETA_AFTER_S or rate <= 0:
        return None
    return int(-(-(size - done) // rate))


def keep_open(moving, eta):
    """Under a file of ours, to a person or a group (iOS, section 5): "Keep Khandaq open until the file is sent" while
    it moves and its time left (section 6; None while there is none) is over 300 s; paused, ended or cancelled, not."""
    return moving and eta is not None and eta > KEEP_OPEN_OVER_S


def notice_shown(text_at_ms, begin_at_ms):
    """A group text whose hash a v2 BEGIN names: hidden when that BEGIN came before it or within 10 s after it;
    otherwise shown 10 s after it came. begin_at_ms None: no BEGIN came."""
    if begin_at_ms is not None and begin_at_ms <= text_at_ms + NOTICE_HOLD_MS:
        return {"shown": False}
    return {"shown": True, "atMs": text_at_ms + NOTICE_HOLD_MS}


def nack_allowed(events):
    """REQUESTs of one receiver for one file: at most 24 in a window of 10 minutes that starts at the last progress
    (a chunk that was missing came). events: [ms, "progress"|"request"]; the answer for each request."""
    out = []
    window_start = 0
    sent = []
    for at, kind in events:
        if kind == "progress":
            window_start = at
            sent = []
            continue
        sent = [t for t in sent if t >= window_start and t > at - NACK_WINDOW_MS]
        ok = len(sent) < NACK_REQUESTS
        if ok:
            sent.append(at)
        out.append(ok)
    return out


def notice_hash(text):
    return hashlib.sha256(text.encode("utf-8")).digest()[:8]


def begin_v2(msg_id, name, size, sha256, text, flags=0):
    raw = name.encode("utf-8")[:NAME_FIELD]
    return (MAGIC + bytes([0x02, 0x12]) + msg_id + struct.pack(">I", flags) + raw + bytes(NAME_FIELD - len(raw))
            + struct.pack(">QII", size, CHUNK_PAYLOAD, chunks(size)) + sha256 + notice_hash(text))


def auto_download(device, choice, on_wifi, size, voice=False, community=False, limit=0):
    """Whether a file of theirs, a person's or a group's, comes by itself ("auto"), waits for a tap ("tap"), or is
    refused at its offer ("refuse": empty or over the cap). device: "phone" or "computer"; choice: "never",
    "wifiOnly" or "always" on a phone, "never", "small" or "always" on a computer; limit: the size of "small" in bytes.
    A computer has no metered network: on_wifi is true there."""
    if size <= 0 or size > CAP_BYTES:
        return "refuse"
    if community:
        return "tap"
    if voice and size <= VOICE_AUTO_BYTES:
        return "auto"
    if choice == "never" or (choice == "wifiOnly" and not on_wifi):
        return "tap"
    if device == "phone":
        most = PHONE_AUTO_BYTES
    elif choice == "small":
        most = min(limit, CAP_BYTES)
    else:
        most = CAP_BYTES
    return "auto" if size <= most else "tap"


# SET-10 (section 2, "The choice"): one set of choices a kind of device, for a person's file and a group file alike,
# from least to most; its default; the size of Small files on a computer. Android's older switches (Advanced > Files)
# are gone into the choice (decision of 13.12.2026): all files on keeps the choice, all files off makes it Never.
DOWNLOAD_CHOICE = {
    "phone": {"choices": ["never", "wifiOnly", "always"], "default": "always", "limitBytes": PHONE_AUTO_BYTES},
    "computer": {"choices": ["never", "small", "always"], "default": "small", "smallDefaultBytes": 200_000_000,
                 "smallMinMegabytes": 1, "smallMaxMegabytes": 4000, "megabyteBytes": 1_000_000},
}


def older_switches(choice, pictures, videos, all_files):
    """The choice an Android install keeps once its three older switches are gone (Advanced > Files: pictures up to
    12 MiB, videos and all files up to 200 MiB, which narrowed a person's file alone): all files on, the choice as it
    was; all files off, Never, whatever the other two say, so that nobody gets by itself more than they chose."""
    return choice if all_files else "never"


OLDER_SWITCH_CASES = [(c, p, v, a) for c in ("never", "wifiOnly", "always")
                      for p, v, a in [(True, True, True), (False, False, False), (True, True, False),
                                      (True, False, False), (False, True, False), (False, False, True)]]


def long_send_seconds(size, members, relayed):
    """The seconds a send to a group of `size` bytes in all takes at the pace of the sender, to `members` members (at
    least 1), over a relay to one of them or not: an estimate."""
    seconds = -(-size * max(1, members) // PACE_BYTES)
    if relayed:
        seconds = max(seconds, -(-size // RELAY_PACE_BYTES))
    return seconds


def long_send_ask(size, members, relayed):
    """D2 (section 3): a send to a group asks first when the time it takes is over 15 minutes, whatever the size of
    its files, and the question says that time as an estimate."""
    seconds = long_send_seconds(size, members, relayed)
    return {"ask": seconds > LONG_SEND_ASK_SECONDS, "seconds": seconds, "words": eta_words(seconds)}


# KHANDAQ (inbox #106, section 10): asking a person for a file again.
REOFFER_ID = 164
REOFFER_VERSION = 1
REOFFER_FILE_GAP_MS = 60_000
REOFFER_WINDOW_MS = 600_000
REOFFER_WINDOW_MAX = 8
REOFFER_WAIT_MS = 30_000


def reoffer_packet(file_id):
    """The ask of a person for the file of Tox file id `file_id` again: id 164, 'K' 'Q', version 1, the id."""
    return bytes([REOFFER_ID, 0x4B, 0x51, REOFFER_VERSION]) + file_id


def reoffer_parse(data):
    """The file id an ask names, in hex; None for anything else (another length, id, mark or version)."""
    if len(data) != 36 or data[0] != REOFFER_ID or data[1:3] != b"KQ" or data[3] != REOFFER_VERSION:
        return None
    return data[4:].hex()


def reoffer_serves(offered_to_them, here, same, cancelled_here, friend, deleted_here):
    """Whether the sender offers the file again: one it offered to that person, still at its path as it went
    (its size and its last change), not one it cancelled itself, to a person still its friend and not blocked, and not
    one whose message it deleted from its own history."""
    return offered_to_them and here and same and not cancelled_here and friend and not deleted_here


def reoffer_budget(events):
    """The asks of one person the sender answers: a file once in 60 s at most, and 8 in 10 minutes in all.
    events: [ms, file]; the answer for each."""
    out = []
    last = {}
    answered = []
    for at, tag in events:
        answered = [t for t in answered if t > at - REOFFER_WINDOW_MS]
        ok = (tag not in last or at - last[tag] >= REOFFER_FILE_GAP_MS) and len(answered) < REOFFER_WINDOW_MAX
        if ok:
            last[tag] = at
            answered.append(at)
        out.append(ok)
    return out


# KHANDAQ (MED-16, sections 3 and 5): a member stops a group file it gets, to the member that sends it alone.
STOP_ID = 0x15
STOP_LENGTH = 6 + 1 + 1 + 32


def stop_packet(version, msg_id):
    """The STOP of a group file: magic, the version of the file (1, or 2 over 200 MiB), id 0x15, its message id."""
    return MAGIC + bytes([version, STOP_ID]) + msg_id


def stop_parse(data):
    """The message id a STOP names, in hex; None for anything else (another length, magic, version or id)."""
    if len(data) != STOP_LENGTH or data[:6] != MAGIC or data[6] not in (0x01, 0x02) or data[7] != STOP_ID:
        return None
    return data[8:].hex()


# KHANDAQ (task 24, section 11): what a file of a person or a group is before its bytes are here, told by its name.
# AVIF (12.12.2026): a photo for a client that can decode it; one that cannot shows it as a file (section 11.1).
PHOTO_NAMES = ("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif")
VIDEO_NAMES = ("mp4", "mov", "m4v", "3gp", "3gpp", "webm", "mkv", "avi")
# The box of a picture whose shape is not known yet: width by height.
PHOTO_BOX = (4, 3)
VIDEO_BOX = (16, 9)


def file_kind(name):
    """"photo", "video" or "file": by the letters after the last dot of the name, in any case. A voice note
    (.file.m4a) and a name without a dot are files."""
    stem, dot, ext = name.strip().rpartition(".")
    if not dot or not stem:
        return "file"
    ext = ext.lower()
    if ext in PHOTO_NAMES:
        return "photo"
    if ext in VIDEO_NAMES:
        return "video"
    return "file"


def tile_box(name):
    """The box a photo or a video is drawn in before its shape is known; None for a file."""
    kind = file_kind(name)
    return list(PHOTO_BOX) if kind == "photo" else list(VIDEO_BOX) if kind == "video" else None


def stopped_note(by_you, app_closed, sender_online):
    """Why a file of theirs stopped coming, as its entry says it (section 11.2): "byYou" when the person stopped or
    declined it here; "appClosed" when it was under way as the app closed; "senderOffline" while its sender is offline
    now; "silence" otherwise, nothing having come from its sender for the time its client waits."""
    if by_you:
        return "byYou"
    if app_closed:
        return "appClosed"
    if not sender_online:
        return "senderOffline"
    return "silence"


# KHANDAQ (task 24, D1, section 11.3): what a v1 BEGIN of a group says of its photo or video before the bytes come.
BEGIN_V1_LENGTH = 6 + 2 + 32 + 4 + NAME_FIELD + 8 + 4 + 4      # 315
TAIL_MAGIC = bytes([0x4B, 0x51, 0x4D])                          # "KQM"
TAIL_VERSION = 0x01
TAIL_HEADER = 15
TAIL_KINDS = {"photo": 0x01, "video": 0x02}
POSTER_MAX_BYTES = 12_288
POSTER_MAX_SIDE = 160
# The markers a poster may hold: those of a written photo of stage 3 (derive.jpeg_is_clean, backgrounds.photo.markers).
POSTER_MARKERS = ("SOI", "APP0", "DQT", "SOF0", "SOF1", "SOF2", "DHT", "DRI", "SOS", "EOI")
JPEG_NAMES = {0xD8: "SOI", 0xD9: "EOI", 0xDA: "SOS", 0xDB: "DQT", 0xC4: "DHT", 0xDD: "DRI", 0xFE: "COM",
              0xC0: "SOF0", 0xC1: "SOF1", 0xC2: "SOF2"}
CIRCLE_MAGIC = bytes([0x4B, 0x51, 0x56, 0x01])                  # a circle's file id (docs/VIDEO-MESSAGES.md section 3)


def jpeg_markers(data):
    """The markers of a JPEG in order, as derive.jpeg_markers names them; the entropy coded data after SOS and the
    restart markers are passed over."""
    out, i = [], 0
    if data[:2] != b"\xff\xd8":
        return ["NOT-JPEG"]
    while i < len(data) - 1:
        if data[i] != 0xFF:
            i += 1
            continue
        marker = data[i + 1]
        if marker in (0x00, 0xFF) or 0xD0 <= marker <= 0xD7:
            i += 1 if marker == 0xFF else 2
            continue
        name = JPEG_NAMES.get(marker) or (f"APP{marker - 0xE0}" if 0xE0 <= marker <= 0xEF else f"0x{marker:02X}")
        out.append(name)
        if marker in (0xD8, 0xD9):
            i += 2
            if marker == 0xD9:
                break
            continue
        length = int.from_bytes(data[i + 2:i + 4], "big")
        if marker == 0xDA:
            i += 2 + length
            while i < len(data) - 1 and not (data[i] == 0xFF and data[i + 1] != 0x00
                                             and not 0xD0 <= data[i + 1] <= 0xD7):
                i += 1
            continue
        if marker == 0xE0 and data[i + 4:i + 9] != b"JFIF\x00":
            out[-1] = "APP0-NOT-JFIF"
        i += 2 + length
    return out


def jpeg_sides(data):
    """Width and height of the first SOF0, SOF1 or SOF2 of a JPEG; None without one."""
    i = 2
    while i + 9 <= len(data):
        if data[i] != 0xFF:
            return None
        marker = data[i + 1]
        length = int.from_bytes(data[i + 2:i + 4], "big")
        if marker in (0xC0, 0xC1, 0xC2):
            return int.from_bytes(data[i + 7:i + 9], "big"), int.from_bytes(data[i + 5:i + 7], "big")
        if marker == 0xDA:
            return None
        i += 2 + length
    return None


def poster_drawn(data):
    """Whether a poster may go to a decoder: its markers first (only those of POSTER_MARKERS, ending with EOI), then its
    sides (1 to POSTER_MAX_SIDE each, by its SOF). A poster that fails either is dropped without a word."""
    markers = jpeg_markers(data)
    if not markers or markers[-1] != "EOI" or any(m not in POSTER_MARKERS for m in markers):
        return False
    sides = jpeg_sides(data)
    return sides is not None and all(1 <= side <= POSTER_MAX_SIDE for side in sides)


def circle_tag(file_id):
    """The length in ms and the side of a circle's file id, or None when the id is not a circle's."""
    if len(file_id) != 32 or file_id[:4] != CIRCLE_MAGIC:
        return None
    length = int.from_bytes(file_id[4:8], "big")
    side = int.from_bytes(file_id[8:10], "big")
    return (length, side) if 1000 <= length <= 60000 and 1 <= side <= 2160 else None


def write_tail(kind, width, height, duration_ms, poster=b""):
    """The tail of a v1 BEGIN; None when it cannot be written (a poster over the cap, a photo with a length)."""
    if kind not in TAIL_KINDS or len(poster) > POSTER_MAX_BYTES or (kind == "photo" and duration_ms):
        return None
    if (width == 0) != (height == 0) or not 0 <= width <= 0xFFFF or not 0 <= height <= 0xFFFF:
        return None
    return (TAIL_MAGIC + bytes([TAIL_VERSION, TAIL_KINDS[kind]]) + struct.pack(">HHIH", width, height, duration_ms,
                                                                               len(poster)) + poster)


SINGLE_HEADER = 6 + 2 + 32 + 4 + NAME_FIELD                    # 299
CREATED_OFFSET = 6 + 2 + 32                                    # 40
CREATED_MAX = 0xFFFF_FFFF
# GRP-24 (section 12): 15.12.2026 09:30:00.123 UTC, a time a file was sent.
SENT_MS = 1_797_327_000_123


def created_of(sent_ms):
    """Section 12: what a sender writes in `created`: the whole seconds of the time its row says the file was sent;
    0, no time, for a time before 1970 or past what four bytes hold."""
    if sent_ms < 0 or sent_ms // 1000 > CREATED_MAX:
        return 0
    return sent_ms // 1000


def created_for_forward(forward_ms, original_sent_ms):  # pylint: disable=unused-argument
    """A forward is a new file under a new message id: its packets carry the time of the forward, whatever the time of
    the file it forwards (original_sent_ms, never written), so that a forward is never dated a day long past at the end
    of the log."""
    return created_of(forward_ms)


def single_v1(msg_id, name, data, created=0):
    """A single-packet file of v1 (0x11): its 299 bytes of header, then the file's bytes to the end of the packet."""
    raw = name.encode("utf-8")[:NAME_FIELD]
    return MAGIC + bytes([0x01, 0x11]) + msg_id + struct.pack(">I", created) + raw + bytes(NAME_FIELD - len(raw)) + data


def created_sent_ms(packet):
    """Section 12: the time a group's file says it was sent, in milliseconds, or None: only a single-packet file
    holding at least one byte of file and a BEGIN of v1 of its 315 bytes or more say one, and 0 says none. A CHUNK,
    a REQUEST, a BEGIN of v2 (whose offset 40 holds its flags) and anything cut short say none."""
    if packet[:6] != MAGIC or len(packet) < 8 or packet[6] != 0x01:
        return None
    single = packet[7] == 0x11 and len(packet) > SINGLE_HEADER
    begin = packet[7] == 0x12 and len(packet) >= BEGIN_V1_LENGTH
    if not (single or begin):
        return None
    created = struct.unpack(">I", packet[CREATED_OFFSET:CREATED_OFFSET + 4])[0]
    return created * 1000 if created else None


def begin_v1(msg_id, name, size, created=0):
    """A BEGIN of v1 (0x12), 315 bytes, as every client writes it; `created` the time of section 12."""
    raw = name.encode("utf-8")[:NAME_FIELD]
    return (MAGIC + bytes([0x01, 0x12]) + msg_id + struct.pack(">I", created) + raw + bytes(NAME_FIELD - len(raw))
            + struct.pack(">QII", size, CHUNK_PAYLOAD, chunks(size)))


def read_tail(begin):
    """What the tail of a group BEGIN says, or None when it says nothing here: not a v1 BEGIN (a v2 one is never read
    so), no tail, a tail cut short, another magic or version, a kind not known, one side without the other, a photo
    with a length, a poster over the cap or past the end. Bytes after the poster are passed over. The poster is kept
    only when poster_drawn holds; the rest stands without it. The name and the id are checked by tail_for."""
    if len(begin) <= BEGIN_V1_LENGTH or begin[:6] != MAGIC or begin[6] != 0x01 or begin[7] != 0x12:
        return None
    tail = begin[BEGIN_V1_LENGTH:]
    if len(tail) < TAIL_HEADER or tail[:3] != TAIL_MAGIC or tail[3] != TAIL_VERSION:
        return None
    kinds = {v: k for k, v in TAIL_KINDS.items()}
    if tail[4] not in kinds:
        return None
    width, height, duration_ms, poster_length = struct.unpack(">HHIH", tail[5:TAIL_HEADER])
    kind = kinds[tail[4]]
    if (width == 0) != (height == 0) or (kind == "photo" and duration_ms):
        return None
    if poster_length > POSTER_MAX_BYTES or TAIL_HEADER + poster_length > len(tail):
        return None
    poster = tail[TAIL_HEADER:TAIL_HEADER + poster_length]
    return {"kind": kind, "width": width, "height": height, "durationMs": duration_ms,
            "posterHex": poster.hex() if poster and poster_drawn(poster) else None}


def tail_for(begin):
    """The tail a receiver uses for a file: read_tail, kept only when its kind is the kind of the file's name
    (file_kind) and, for a circle's id on an .mp4, when it says the circle's length and side; else None, the whole
    tail ignored."""
    read = read_tail(begin)
    if read is None:
        return None
    name = begin[44:44 + NAME_FIELD].rstrip(b"\x00").decode("utf-8", "replace")
    if read["kind"] != file_kind(name):
        return None
    circle = circle_tag(begin[8:40]) if name.lower().endswith(".mp4") else None
    if circle is not None and (read["durationMs"], read["width"], read["height"]) != (circle[0], circle[1], circle[1]):
        return None
    return read


# KHANDAQ (GRP-37, section 11.4): the fields of a group BEGIN, after the poster of a v1 tail and after the 355 bytes of
# a BEGIN of v2; the first of them the caption of the file, or the line of a forward of it.
TAIL_MAX_BYTES = TAIL_HEADER + POSTER_MAX_BYTES                 # 12,303, the most the history keeps of a tail
TAIL_KIND_NONE = 0x00                                           # a tail that holds fields alone
FIELD_HEADER = 3                                                # its type, then the length of its value
FIELD_CAPTION = 0x01
CAPTION_MAX_MESSAGES = 14
GROUP_MESSAGE_MAX_BYTES = 1372                                  # the most one message of a group holds
BEGIN_V2_LENGTH = 6 + 2 + 32 + 4 + NAME_FIELD + 8 + 4 + 4 + 32 + 8  # 355
BEGIN_V2_MAX_BYTES = 37_000                                     # TOX_MAX_NGC_FILE_AND_HEADER_SIZE: Android drops more


def caption_field(messages):
    """The field of a caption, type 01: its count, then each message of the group as it would go as a text, with its
    length. None when it is never written: no message or more than 14, a message empty or over 1,372 bytes."""
    if not 1 <= len(messages) <= CAPTION_MAX_MESSAGES:
        return None
    if any(not 1 <= len(m) <= GROUP_MESSAGE_MAX_BYTES for m in messages):
        return None
    value = bytes([len(messages)]) + b"".join(struct.pack(">H", len(m)) + m for m in messages)
    return bytes([FIELD_CAPTION]) + struct.pack(">H", len(value)) + value


def poster_room(fields):
    """The most bytes the poster of a v1 tail may take beside these fields, so that the tail stays within 12,303
    bytes; None when the fields alone pass that, and the caption does not go."""
    room = POSTER_MAX_BYTES - len(fields)
    return room if room >= 0 else None


def write_tail_with_fields(kind, width, height, duration_ms, poster, fields):
    """A v1 tail with its fields after the poster. Kind "none" (00) is the tail of a file without a picture: no sides,
    no length, no poster. None when it cannot be written: by the rules of write_tail, or past 12,303 bytes."""
    if kind == "none":
        if width or height or duration_ms or poster:
            return None
        head = TAIL_MAGIC + bytes([TAIL_VERSION, TAIL_KIND_NONE]) + bytes(TAIL_HEADER - 5)
    else:
        head = write_tail(kind, width, height, duration_ms, poster)
        if head is None:
            return None
    tail = head + fields
    return tail if len(tail) <= TAIL_MAX_BYTES else None


def begin_v2_takes(begin):
    """Whether a receiver takes a BEGIN of v2 (section 3): 355 bytes or more, a size of 1 byte up to the cap, the chunk
    payload, and the chunks its size makes. Bytes after its 355 are not read here."""
    if len(begin) < BEGIN_V2_LENGTH or begin[:6] != MAGIC or begin[6] != 0x02 or begin[7] != 0x12:
        return False
    size, payload, count = struct.unpack(">QII", begin[299:315])
    return 0 < size <= CAP_BYTES and payload == CHUNK_PAYLOAD and count == chunks(size)


def fields_at(begin):
    """Where the fields of a group BEGIN start, or None when it holds none to read: a BEGIN of v2 that section 3 takes,
    from its byte 355; a BEGIN of v1 with a tail of at most 12,303 bytes that tail_for takes, from the end of its
    poster, or that is of kind 00 with no sides, no length and no poster, from the end of its header."""
    if len(begin) < 8 or begin[:6] != MAGIC or begin[7] != 0x12:
        return None
    if begin[6] == 0x02:
        return BEGIN_V2_LENGTH if begin_v2_takes(begin) else None
    if begin[6] != 0x01 or len(begin) < BEGIN_V1_LENGTH + TAIL_HEADER:
        return None
    tail = begin[BEGIN_V1_LENGTH:]
    if tail[:3] != TAIL_MAGIC or tail[3] != TAIL_VERSION or len(tail) > TAIL_MAX_BYTES:
        return None
    if tail[4] == TAIL_KIND_NONE:
        return BEGIN_V1_LENGTH + TAIL_HEADER if tail[5:TAIL_HEADER] == bytes(TAIL_HEADER - 5) else None
    if tail_for(begin) is None:
        return None
    return BEGIN_V1_LENGTH + TAIL_HEADER + int.from_bytes(tail[13:TAIL_HEADER], "big")


def read_fields(data):
    """The fields in `data`, the first of each type: {type: value}. A field whose header or value runs past the end
    ends the reading there: it and all after it are passed over, those before it stand."""
    out, i = {}, 0
    while i + FIELD_HEADER <= len(data):
        length = int.from_bytes(data[i + 1:i + FIELD_HEADER], "big")
        if i + FIELD_HEADER + length > len(data):
            break
        out.setdefault(data[i], data[i + FIELD_HEADER:i + FIELD_HEADER + length])
        i += FIELD_HEADER + length
    return out


def caption_messages(value):
    """The messages of the value of a caption field, or None when it does not hold: a count of 0 or over 14, a message
    empty, over 1,372 bytes or past the end of the value, or bytes left after the last message."""
    if not value or not 1 <= value[0] <= CAPTION_MAX_MESSAGES:
        return None
    messages, i = [], 1
    for _ in range(value[0]):
        length = int.from_bytes(value[i:i + 2], "big") if i + 2 <= len(value) else 0
        if not 1 <= length <= GROUP_MESSAGE_MAX_BYTES or i + 2 + length > len(value):
            return None
        messages.append(value[i + 2:i + 2 + length])
        i += 2 + length
    return messages if i == len(value) else None


def read_caption(begin):
    """The messages of the caption a group BEGIN carries in its fields, or None: only the first field of type 01
    counts, and one that does not hold says nothing."""
    at = fields_at(begin)
    if at is None:
        return None
    value = read_fields(begin[at:]).get(FIELD_CAPTION)
    return None if value is None else caption_messages(value)


def caption_rows_ms(file_row_ms, count):
    """The times of the rows a member writes for the messages of a caption that came in the fields: 1 + j ms after the
    row of its file, j from 0, as the author dates its own (docs/LONG-TEXTS.md 7.1)."""
    return [file_row_ms + 1 + j for j in range(count)]


def free_space_needed(size):
    return size + max(size * 5 // 100, SPACE_MARGIN_MIN)


def build():
    caps = [200 * MIB, 500 * MIB, 1536 * MIB, 2 * GIB, 12_345]
    sizes = [0, 1, V1_GROUP_CAP_BYTES, V1_GROUP_CAP_BYTES + 1, 300_000_000, 500_000_000, 1_000_000_000,
             CAP_BYTES - 1, CAP_BYTES, CAP_BYTES + 1]
    msg_id = bytes(range(32))
    text = "⁨clip.mp4⁩ (1.2 GB): update Khandaq to get this file."
    begin = begin_v2(msg_id, "clip.mp4", 1_200_000_000, hashlib.sha256(b"clip").digest(), text)
    return {
        "constants": {"capBytes": CAP_BYTES, "v1GroupCapBytes": V1_GROUP_CAP_BYTES, "chunkPayload": CHUNK_PAYLOAD,
                      "noticeHoldMs": NOTICE_HOLD_MS, "nackRequests": NACK_REQUESTS, "nackWindowMs": NACK_WINDOW_MS,
                      "nackIndices": NACK_INDICES, "rateAlpha": RATE_ALPHA, "etaAfterSeconds": ETA_AFTER_S,
                      "keepOpenOverSeconds": KEEP_OPEN_OVER_S,
                      "spaceMarginMinBytes": SPACE_MARGIN_MIN, "phoneAutoBytes": PHONE_AUTO_BYTES,
                      "voiceAutoBytes": VOICE_AUTO_BYTES, "longSendAskSeconds": LONG_SEND_ASK_SECONDS,
                      "paceBytesPerSecond": PACE_BYTES, "relayPaceBytesPerSecond": RELAY_PACE_BYTES,
                      "reofferPacketId": REOFFER_ID, "reofferFileGapMs": REOFFER_FILE_GAP_MS,
                      "reofferWindowMs": REOFFER_WINDOW_MS, "reofferWindowMax": REOFFER_WINDOW_MAX,
                      "reofferWaitMs": REOFFER_WAIT_MS, "beginV1Length": BEGIN_V1_LENGTH,
                      "tailMagicHex": TAIL_MAGIC.hex(), "tailVersion": TAIL_VERSION, "tailHeader": TAIL_HEADER,
                      "tailKinds": TAIL_KINDS, "posterMaxBytes": POSTER_MAX_BYTES, "posterMaxSide": POSTER_MAX_SIDE,
                      "posterMarkers": list(POSTER_MARKERS), "stopPacketId": STOP_ID, "stopLength": STOP_LENGTH},
        "shownBytes": [{"cap": c, "expect": shown_bytes(c)} for c in caps],
        "verdicts": [{"size": s, "expect": verdict(s)} for s in sizes],
        "chunks": [{"size": s, "expect": chunks(s)} for s in [1, CHUNK_PAYLOAD, CHUNK_PAYLOAD + 1, V1_GROUP_CAP_BYTES,
                                                              CAP_BYTES]],
        "etaWords": [{"seconds": s, "expect": eta_words(s)} for s in
                     [0, 44, 45, 46, 89, 90, 3569, 3570, 3599, 3600, 5399, 86369, 86370, 90000]],
        "percent": [{"done": d, "size": z, "expect": percent(d, z)} for d, z in
                    [(0, 100), (1, 100), (99, 100), (999, 1000), (1000, 1000), (CAP_BYTES - 1, CAP_BYTES), (5, 0)]],
        "rates": [{"samples": s, "expect": rates(s)} for s in [[1000], [1000, 0, 0], [524288, 524288, 65536]]],
        "eta": [{"size": z, "done": d, "rate": r, "elapsedSeconds": e, "expect": eta_seconds(z, d, r, e)}
                for z, d, r, e in [(1000, 0, 100, 2), (1000, 0, 100, 3), (1000, 0, 0, 10), (1000, 999, 100, 10),
                                   (CAP_BYTES, 0, 65536, 5)]],
        "keepOpen": [{"moving": m, "etaSeconds": e, "expect": keep_open(m, e)}
                     for m, e in [(True, None), (True, 299), (True, 300), (True, 301), (False, 3600), (True, 3600)]],
        "notice": [{"textAtMs": t, "beginAtMs": b, "expect": notice_shown(t, b)}
                   for t, b in [(1000, 500), (1000, 1000), (1000, 11000), (1000, 11001), (1000, None)]],
        "nack": [{"events": ev, "expect": nack_allowed(ev)} for ev in [
            [[i * 1000, "request"] for i in range(25)],
            [[i * 1000, "request"] for i in range(24)] + [[30_000, "progress"], [31_000, "request"]],
            [[i * 1000, "request"] for i in range(24)] + [[24_000 + NACK_WINDOW_MS, "request"]],
        ]],
        "freeSpace": [{"size": s, "expect": free_space_needed(s)} for s in [1_000_000, 300_000_000, CAP_BYTES]],
        "autoDownload": [{"device": d, "choice": c, "onWifi": w, "size": z, "voice": vo, "community": cm, "limit": lm,
                          "expect": auto_download(d, c, w, z, vo, cm, lm)}
                         for d, c, w, z, vo, cm, lm in AUTO_CASES],
        "downloadChoice": DOWNLOAD_CHOICE,
        "olderSwitches": [{"choice": c, "pictures": p, "videos": v, "allFiles": a, "expect": older_switches(c, p, v, a)}
                          for c, p, v, a in OLDER_SWITCH_CASES],
        "longSendAsk": [{"size": z, "members": m, "relayed": r, "expect": long_send_ask(z, m, r)}
                        for z, m, r in LONG_SEND_ASK_CASES],
        "reofferPacket": {"fileIdHex": msg_id.hex(), "expectHex": reoffer_packet(msg_id).hex()},
        "reofferParse": [{"hex": h, "expect": reoffer_parse(bytes.fromhex(h))} for h in REOFFER_PARSE_CASES],
        "reofferServes": [{"offeredToThem": o, "here": h, "same": m, "cancelledHere": c, "friend": f,
                           "deletedHere": d, "expect": reoffer_serves(o, h, m, c, f, d)}
                          for o, h, m, c, f, d in REOFFER_SERVE_CASES],
        "reofferBudget": [{"events": ev, "expect": reoffer_budget(ev)} for ev in REOFFER_BUDGET_CASES],
        "stopPacket": [{"version": ver, "msgIdHex": msg_id.hex(), "expectHex": stop_packet(ver, msg_id).hex()}
                       for ver in (0x01, 0x02)],
        "stopParse": [{"what": what, "hex": h, "expect": stop_parse(bytes.fromhex(h))} for what, h in STOP_PARSE_CASES],
        "fileKind": [{"name": n, "expect": {"kind": file_kind(n), "box": tile_box(n)}} for n in FILE_KIND_CASES],
        "stoppedNote": [{"byYou": y, "appClosed": c, "senderOnline": o, "expect": stopped_note(y, c, o)}
                        for y, c, o in STOPPED_CASES],
        "beginTail": {"msgIdHex": TAIL_ID.hex(), "name": "lesson.mp4", "size": 155_100_000, "kind": "video",
                      "width": 1920, "height": 1080, "durationMs": 3_723_000, "posterHex": POSTER_CLEAN.hex(),
                      "expectTailHex": write_tail("video", 1920, 1080, 3_723_000, POSTER_CLEAN).hex(),
                      "expectLength": len(begin_v1(TAIL_ID, "lesson.mp4", 155_100_000)
                                          + write_tail("video", 1920, 1080, 3_723_000, POSTER_CLEAN)),
                      "expectHex": (begin_v1(TAIL_ID, "lesson.mp4", 155_100_000)
                                    + write_tail("video", 1920, 1080, 3_723_000, POSTER_CLEAN)).hex()},
        "beginTailWrite": [{"kind": k, "width": w, "height": h, "durationMs": d, "posterLength": n,
                            "expectLength": None if write_tail(k, w, h, d, bytes(n)) is None
                            else len(write_tail(k, w, h, d, bytes(n)))}
                           for k, w, h, d, n in [("video", 1920, 1080, 3_723_000, POSTER_MAX_BYTES),
                                                 ("video", 1920, 1080, 3_723_000, POSTER_MAX_BYTES + 1),
                                                 ("photo", 4032, 3024, 5_000, 0), ("photo", 4032, 0, 0, 0),
                                                 ("file", 0, 0, 0, 0)]],
        "posterChecks": [{"what": what, "hex": data.hex(), "expectMarkers": jpeg_markers(data),
                          "expectSides": list(jpeg_sides(data)) if jpeg_sides(data) else None,
                          "expectDrawn": poster_drawn(data)}
                         for what, data in [("clean", POSTER_CLEAN), ("EXIF and GPS", POSTER_EXIF),
                                            ("a comment", POSTER_COMMENT), ("320 by 180", POSTER_OVERSIZED)]],
        "beginTailRead": [{"what": what, "hex": data.hex(), "expect": tail_for(data)} for what, data in tail_cases()],
        "createdWrite": [{"what": what, "sentMs": sent, "originalSentMs": original,
                          "expectCreated": (created_of(sent) if original is None
                                            else created_for_forward(sent, original))}
                         for what, sent, original in CREATED_WRITE_CASES],
        "createdRead": [{"what": what, "hex": data.hex(), "expectSentMs": created_sent_ms(data)}
                        for what, data in created_read_cases()],
        "singleCreated": {"msgIdHex": TAIL_ID.hex(), "name": "voice.opus", "dataHex": SINGLE_DATA.hex(),
                          "sentMs": SENT_MS, "expectCreated": created_of(SENT_MS),
                          "expectHex": single_v1(TAIL_ID, "voice.opus", SINGLE_DATA, created_of(SENT_MS)).hex(),
                          "expectSentMs": created_sent_ms(single_v1(TAIL_ID, "voice.opus", SINGLE_DATA,
                                                                    created_of(SENT_MS)))},
        "beginCreated": {"msgIdHex": TAIL_ID.hex(), "name": "lesson.mp4", "size": 155_100_000, "sentMs": SENT_MS,
                         "expectCreated": created_of(SENT_MS),
                         "expectHex": begin_v1(TAIL_ID, "lesson.mp4", 155_100_000, created_of(SENT_MS)).hex(),
                         "expectSentMs": created_sent_ms(begin_v1(TAIL_ID, "lesson.mp4", 155_100_000,
                                                                  created_of(SENT_MS)))},
        "beginV2": {"msgIdHex": msg_id.hex(), "name": "clip.mp4", "size": 1_200_000_000,
                    "sha256Hex": hashlib.sha256(b"clip").hexdigest(), "noticeText": text,
                    "expectLength": len(begin), "expectNoticeHashHex": notice_hash(text).hex(),
                    "expectHex": begin.hex()},
        "fieldsConstants": {"fieldHeader": FIELD_HEADER, "captionType": FIELD_CAPTION,
                            "captionMaxMessages": CAPTION_MAX_MESSAGES, "messageMaxBytes": GROUP_MESSAGE_MAX_BYTES,
                            "tailKindNone": TAIL_KIND_NONE, "tailMaxBytes": TAIL_MAX_BYTES,
                            "beginV2Length": BEGIN_V2_LENGTH, "beginV2MaxBytes": BEGIN_V2_MAX_BYTES},
        "tailFields": tail_fields_example(),
        "tailFieldsWrite": [{"what": what, "messageLengths": lengths,
                             "expectFieldsLength": None if field is None else len(field),
                             "expectPosterRoom": None if field is None else poster_room(field)}
                            for what, lengths, field in tail_fields_write_cases()],
        "tailFieldsRead": [{"what": what, "hex": data.hex(),
                            "expect": None if read_caption(data) is None
                            else {"captionHex": [m.hex() for m in read_caption(data)]}}
                           for what, data in tail_fields_read_cases()],
        "beginV2Fields": begin_v2_fields_example(),
        "beginV2FieldsRead": [{"what": what, "hex": data.hex(),
                               "expect": None if read_caption(data) is None
                               else {"captionHex": [m.hex() for m in read_caption(data)]}}
                              for what, data in begin_v2_fields_read_cases()],
        "captionRows": [{"fileRowMs": SENT_MS, "messages": n, "expect": caption_rows_ms(SENT_MS, n)} for n in (1, 3)],
    }


# GRP-37 (section 11.4): the messages of the cases, as a sender of a group would send them as texts.
CAPTION_ONE = ["The sea this morning".encode("utf-8")]
CAPTION_THREE = ["Lesson 4: the verbs of motion.".encode("utf-8"),
                 "\u041c\u043e\u0440\u0435 \u0441\u0435\u0433\u043e\u0434\u043d\u044f".encode("utf-8"),
                 "\u0627\u0644\u0628\u062d\u0631 \u0627\u0644\u064a\u0648\u0645".encode("utf-8")]
# In a topic every message opens with the block of the topic (docs/DESIGN-group-topics.md 12.2).
CAPTION_TOPIC = ["[KQ|t|91afa260d5159acd]\nThe sea this morning".encode("utf-8")]
# The line of a forwarded file with no caption: the header lines of tools/forwards alone (DESIGN-forward-multi.md 5.1).
FORWARD_LINE = ["\u21aa Forwarded from Author".encode("utf-8")]
# A forwarded circle: its tag with flags bit 0, its bytes 12 to 19 the forward id (docs/VIDEO-MESSAGES.md section 3).
FORWARDED_CIRCLE_ID = CIRCLE_MAGIC + struct.pack(">IH", 12_000, 480) + bytes([0x01, 0x00]) + bytes(range(1, 21))
# A forwarded file: the forward tag, "KQF", version 1, its forward id, index 00 for the file, no flags.
FORWARD_TAG_ID = b"KQF\x01" + bytes(range(1, 9)) + bytes([0x00, 0x00]) + bytes(range(100, 118))


def tail_fields_example():
    """tailFields: every byte of a BEGIN of a photo with its poster and a caption of three messages."""
    begin = begin_v1(TAIL_ID, "IMG_2041.jpg", 3_600_000)
    field = caption_field(CAPTION_THREE)
    tail = write_tail_with_fields("photo", 4032, 3024, 0, POSTER_CLEAN, field)
    return {"msgIdHex": TAIL_ID.hex(), "name": "IMG_2041.jpg", "size": 3_600_000, "kind": "photo", "width": 4032,
            "height": 3024, "durationMs": 0, "posterHex": POSTER_CLEAN.hex(),
            "captionHex": [m.hex() for m in CAPTION_THREE], "expectFieldsHex": field.hex(),
            "expectPosterRoom": poster_room(field), "expectTailHex": tail.hex(), "expectLength": len(begin + tail),
            "expectHex": (begin + tail).hex()}


def tail_fields_write_cases():
    """(what, the lengths of the messages, the caption field or None when it is never written) for tailFieldsWrite.
    expectPosterRoom None: the field does not fit in the tail of a BEGIN of v1, and the caption does not go so."""
    cases = [
        ("one message of 20 bytes", [20]),
        ("three messages of 1,372 bytes", [1372] * 3),
        ("nine messages that leave no room for a poster", [1372] * 8 + [1290]),
        ("one byte more: no room in a tail of v1", [1372] * 8 + [1291]),
        ("fourteen messages of 875 bytes", [875] * 14),
        ("fourteen messages of 1,372 bytes: no room in a tail of v1", [1372] * 14),
        ("fifteen messages: never written", [20] * 15),
        ("a message of 1,373 bytes: never written", [1373]),
        ("an empty message: never written", [20, 0]),
        ("no message: never written", []),
    ]
    return [(what, lengths, caption_field([b"a" * n for n in lengths])) for what, lengths in cases]


def tail_fields_read_cases():
    """(what the case is, the bytes of a group BEGIN) for tailFieldsRead."""
    photo = begin_v1(TAIL_ID, "IMG_2041.jpg", 3_600_000)
    video = begin_v1(TAIL_ID, "lesson.mp4", 155_100_000)
    pdf = begin_v1(TAIL_ID, "notes.pdf", 2_400_000)
    voice = begin_v1(FORWARD_TAG_ID, "voice.file.m4a", 1_800_000)
    one = caption_field(CAPTION_ONE)
    three = caption_field(CAPTION_THREE)
    line = caption_field(FORWARD_LINE)
    photo_tail = write_tail("photo", 4032, 3024, 0, POSTER_CLEAN)
    video_tail = write_tail("video", 1920, 1080, 3_723_000, POSTER_CLEAN)
    none_head = TAIL_MAGIC + bytes([TAIL_VERSION, TAIL_KIND_NONE])
    value = lambda raw: bytes([FIELD_CAPTION]) + struct.pack(">H", len(raw)) + raw
    unknown = bytes([0x7F]) + struct.pack(">H", 4) + b"next"
    pad = TAIL_MAX_BYTES + 1 - len(photo_tail) - len(one) - FIELD_HEADER
    return [
        ("a photo with its poster and a caption of one message", photo + photo_tail + one),
        ("a video with its poster and a caption of three messages", video + video_tail + three),
        ("a photo with no poster and its caption", photo + write_tail("photo", 4032, 3024, 0) + one),
        ("a photo in a topic: its caption opens with the block of the topic",
         photo + photo_tail + caption_field(CAPTION_TOPIC)),
        ("a file without a picture, a tail of kind 00, and the text sent with it",
         pdf + write_tail_with_fields("none", 0, 0, 0, b"", one)),
        ("a forwarded voice note, a tail of kind 00, and its line",
         voice + write_tail_with_fields("none", 0, 0, 0, b"", line)),
        ("a tail of kind 00 with a poster length: ignored", pdf + none_head + struct.pack(">HHIH", 0, 0, 0, 5)
         + b"abcde" + one),
        ("a tail of kind 00 with sides: ignored", pdf + none_head + struct.pack(">HHIH", 640, 480, 0, 0) + one),
        ("a field of a type not known before the caption: passed over", photo + photo_tail + unknown + one),
        ("a caption cut short: passed over", photo + photo_tail + three[:-1]),
        ("a field cut in its header after the caption: the caption stands", photo + photo_tail + one + b"\x7f\x00"),
        ("a tail of more than 12,303 bytes: no field is read",
         photo + photo_tail + one + bytes([0x7F]) + struct.pack(">H", pad) + bytes(pad)),
        ("two captions: the first is read", photo + photo_tail + one + three),
        ("a caption of no message", photo + photo_tail + value(bytes([0]))),
        ("a caption of fifteen messages", photo + photo_tail + value(bytes([15]) + (struct.pack(">H", 1) + b"a") * 15)),
        ("an empty message",
         photo + photo_tail + value(bytes([2]) + struct.pack(">H", 1) + b"a" + struct.pack(">H", 0))),
        ("a message over 1,372 bytes", photo + photo_tail + value(bytes([1]) + struct.pack(">H", 1373) + b"a" * 1373)),
        ("bytes left after its last message", photo + photo_tail + value(bytes([1]) + struct.pack(">H", 1) + b"ab")),
        ("a caption in a tail that is ignored: a photo's on an .mp4", video + photo_tail + one),
        ("a tail with no fields", photo + photo_tail),
        ("no tail", photo),
        ("an unknown version of the tail with a caption", photo + TAIL_MAGIC + bytes([0x02]) + photo_tail[4:] + one),
        ("a forwarded circle whose tail says its length and side, and its line",
         begin_v1(FORWARDED_CIRCLE_ID, "VID_20261207_0910.mp4", 2_400_000)
         + write_tail("video", 480, 480, 12_000, POSTER_CLEAN) + line),
    ]


def begin_v2_fields_example():
    """beginV2Fields: every byte of the BEGIN of v2 of beginV2 with a caption of three messages, and the length of one
    with the largest caption a sender writes, within the 37,000 bytes of a packet of a file."""
    text = "\u2068clip.mp4\u2069 (1.2 GB): update Khandaq to get this file."
    begin = begin_v2(bytes(range(32)), "clip.mp4", 1_200_000_000, hashlib.sha256(b"clip").digest(), text)
    field = caption_field(CAPTION_THREE)
    largest = caption_field([b"a" * GROUP_MESSAGE_MAX_BYTES] * CAPTION_MAX_MESSAGES)
    return {"beginHex": begin.hex(), "captionHex": [m.hex() for m in CAPTION_THREE], "expectFieldsHex": field.hex(),
            "expectLength": len(begin + field), "expectHex": (begin + field).hex(),
            "largestCaptionLength": len(begin + largest), "maxBytes": BEGIN_V2_MAX_BYTES}


def begin_v2_fields_read_cases():
    """(what the case is, the bytes of a BEGIN of v2) for beginV2FieldsRead."""
    text = "\u2068clip.mp4\u2069 (1.2 GB): update Khandaq to get this file."
    begin = begin_v2(bytes(range(32)), "clip.mp4", 1_200_000_000, hashlib.sha256(b"clip").digest(), text)
    one = caption_field(CAPTION_ONE)
    unknown = bytes([0x7F]) + struct.pack(">H", 4) + b"next"
    wrong_chunks = begin[:311] + struct.pack(">I", chunks(1_200_000_000) + 1) + begin[315:]
    return [
        ("a BEGIN of v2 with no fields", begin),
        ("a BEGIN of v2 with a caption", begin + one),
        ("a field of a type not known before the caption: passed over", begin + unknown + one),
        ("a caption cut short: passed over", begin + one[:-1]),
        ("a BEGIN of v2 cut short: no file, no fields", (begin + one)[:BEGIN_V2_LENGTH - 1]),
        ("a BEGIN of v2 whose chunks do not match its size: no file, no fields", wrong_chunks + one),
    ]


AUTO_CASES = [
    # device, choice, on Wi-Fi, size, voice note, Khandaq Community, limit of "small"
    ("phone", "always", False, PHONE_AUTO_BYTES, False, False, 0),
    ("phone", "always", True, PHONE_AUTO_BYTES + 1, False, False, 0),
    ("phone", "always", True, 1_000_000_000, False, False, 0),
    ("phone", "always", True, CAP_BYTES, False, False, 0),
    ("phone", "wifiOnly", True, 100_000_000, False, False, 0),
    ("phone", "wifiOnly", False, 100_000_000, False, False, 0),
    ("phone", "wifiOnly", False, 1_000_000, True, False, 0),
    ("phone", "never", True, 1_000_000, False, False, 0),
    ("phone", "never", False, VOICE_AUTO_BYTES, True, False, 0),
    ("phone", "never", True, VOICE_AUTO_BYTES + 1, True, False, 0),
    ("phone", "always", False, VOICE_AUTO_BYTES + 1, True, False, 0),
    ("phone", "always", True, 1_000_000, False, True, 0),
    ("phone", "always", True, 100_000, True, True, 0),
    ("phone", "always", True, 0, False, False, 0),
    ("phone", "always", True, CAP_BYTES + 1, False, False, 0),
    ("computer", "small", True, 200_000_000, False, False, 200_000_000),
    ("computer", "small", True, 200_000_001, False, False, 200_000_000),
    ("computer", "small", True, CAP_BYTES, False, False, 4_000_000_000),
    ("computer", "always", True, CAP_BYTES, False, False, 0),
    ("computer", "never", True, 1_000_000, False, False, 200_000_000),
    ("computer", "never", True, 1_000_000, True, False, 200_000_000),
    ("computer", "always", True, 1_000_000, False, True, 0),
]


LONG_SEND_ASK_CASES = [
    # D2: bytes of the send, members, over a relay
    (900 * PACE_BYTES, 1, False),          # 15 min to one member: goes
    (900 * PACE_BYTES + 1, 1, False),      # a second more: asks
    (900 * RELAY_PACE_BYTES, 1, True),     # 15 min over a relay: goes
    (900 * RELAY_PACE_BYTES + 1, 1, True),
    (155_100_000, 186, False),             # the owner's screenshot: a video of 155.1 MB to 186 members
    (155_100_000, 3, False),               # the same video to 3: about 15 min, under the line
    (155_100_000, 4, False),
    (30_000_000, 10, False),
    (30_000_000, 20, False),
    (500_000_000, 1, False),               # exactly the old line: asks now
    (CAP_BYTES, 0, False),                 # nobody online counts as one
    (1_000_000, 0, False),
    (CAP_BYTES, 30, False),
    (0, 5, False),
    (100_000_000, 2, True),                # the relay decides
]


FILE_KIND_CASES = ["IMG_2041.JPG", "photo.jpeg", "scan.png", "a.gif", "pic.webp", "IMG_0001.HEIC", "x.heif",
                   "how to get round the blocks.mp4", "clip.MOV", "v.m4v", "call.3gp", "w.webm", "film.mkv",
                   "old.avi", "notes.pdf", "voice.file.m4a", "mp4", ".mp4", "archive.mp4.zip", "noname",
                   "photo_7f3a91c0.AVIF"]

STOPPED_CASES = [
    # stopped here, under way as the app closed, its sender online now
    (True, True, False),
    (True, False, True),
    (False, True, False),
    (False, True, True),
    (False, False, False),
    (False, False, True),
]


# A poster as a sender writes it: 32 by 18 px, JFIF and the pixels only (682 bytes, made once with a JPEG encoder).
POSTER_CLEAN = bytes.fromhex(
    "ffd8ffe000104a46494600010100000100010000ffdb004300140e0f120f0d14121012171514181e32211e1c1c1e3d2c2e24"
    "3249404c4b47404645505a736250556d5645466488656d777b8182814e608d978c7d96737e817cffdb0043011517171e1a1e"
    "3b21213b7c5346537c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c"
    "7c7c7c7c7c7c7c7cffc00011080012002003012200021101031101ffc4001f00000105010101010101000000000000000001"
    "02030405060708090a0bffc400b5100002010303020403050504040000017d01020300041105122131410613516107227114"
    "328191a1082342b1c11552d1f02433627282090a161718191a25262728292a3435363738393a434445464748494a53545556"
    "5758595a636465666768696a737475767778797a838485868788898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4b5"
    "b6b7b8b9bac2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9dae1e2e3e4e5e6e7e8e9eaf1f2f3f4f5f6f7f8f9faffc4001f010003"
    "0101010101010101010000000000000102030405060708090a0bffc400b51100020102040403040705040400010277000102"
    "031104052131061241510761711322328108144291a1b1c109233352f0156272d10a162434e125f11718191a262728292a35"
    "363738393a434445464748494a535455565758595a636465666768696a737475767778797a82838485868788898a92939495"
    "969798999aa2a3a4a5a6a7a8a9aab2b3b4b5b6b7b8b9bac2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9dae2e3e4e5e6e7e8e9ea"
    "f2f3f4f5f6f7f8f9faffda000c03010002110311003f00ab494d76da38eb518620e45754aa28bb1cca2da27a4041e951b3e4"
    "60511b60e3d68f68b9ac1caed71adf78fd6928a2b9a5bb355b0514515233ffd9")


def with_segment(jpeg, marker, body):
    """The JPEG with one more segment right after its APP0."""
    at = 4 + int.from_bytes(jpeg[4:6], "big")
    return jpeg[:at] + bytes([0xFF, marker]) + struct.pack(">H", len(body) + 2) + body + jpeg[at:]


def with_sides(jpeg, width, height):
    """The JPEG with its SOF saying another width and height."""
    at = jpeg.index(b"\xff\xc0")
    return jpeg[:at + 5] + struct.pack(">HH", height, width) + jpeg[at + 9:]


POSTER_EXIF = with_segment(POSTER_CLEAN, 0xE1, b"Exif\x00\x00GPS 41.0082 N 28.9784 E")
POSTER_COMMENT = with_segment(POSTER_CLEAN, 0xFE, b"made on a phone")
POSTER_OVERSIZED = with_sides(POSTER_CLEAN, 320, 180)
TAIL_ID = bytes(range(32))
CIRCLE_ID = CIRCLE_MAGIC + struct.pack(">IH", 12_000, 480) + bytes(2) + bytes(range(20))


SINGLE_DATA = bytes([0x4F, 0x67, 0x67, 0x53, 0x00, 0x02])

# What a sender writes in `created` (section 12): (what, sentMs, the forwarded file's sentMs or None).
CREATED_WRITE_CASES = [
    ("a file sent at 09:30:00.123", SENT_MS, None),
    ("its last millisecond of that second", SENT_MS - 123 + 999, None),
    ("the next second", SENT_MS - 123 + 1000, None),
    ("the last second four bytes hold", CREATED_MAX * 1000 + 999, None),
    ("past what four bytes hold: no time", (CREATED_MAX + 1) * 1000, None),
    ("before 1970: no time", -1, None),
    ("a forward made a day after the file it forwards: the forward's time", SENT_MS + 24 * 3600 * 1000, SENT_MS),
]


def created_read_cases():
    """(what, packet) for createdRead: the packets of section 12 and those that say no time."""
    created = created_of(SENT_MS)
    single = single_v1(TAIL_ID, "voice.opus", SINGLE_DATA, created)
    begin = begin_v1(TAIL_ID, "lesson.mp4", 155_100_000, created)
    tail = write_tail("video", 1920, 1080, 3_723_000, POSTER_CLEAN)
    chunk = MAGIC + bytes([0x01, 0x13]) + TAIL_ID + struct.pack(">II", 7, 3) + b"abc"
    return [
        ("a single-packet file with its time", single),
        ("a single-packet file of an older sender: 0", single_v1(TAIL_ID, "voice.opus", SINGLE_DATA)),
        ("a single-packet file of its header alone, no byte of file", single[:SINGLE_HEADER]),
        ("a BEGIN of v1 with its time", begin),
        ("a BEGIN of v1 with its time and its tail", begin + tail),
        ("a BEGIN of v1 of an older sender: 0", begin_v1(TAIL_ID, "lesson.mp4", 155_100_000)),
        ("a BEGIN of v1 cut short", begin[:BEGIN_V1_LENGTH - 1]),
        ("a BEGIN of v2: its flags at offset 40 are no time",
         begin_v2(TAIL_ID, "clip.mp4", 1_200_000_000, hashlib.sha256(b"clip").digest(), "n", flags=1)),
        ("a CHUNK: its index at offset 40 is no time", chunk),
        ("another magic", bytes([0x66, 0x77, 0x88, 0x11, 0x34, 0x36]) + single[6:]),
    ]


def tail_cases():
    """(what the case is, the bytes of a group BEGIN) for beginTailRead."""
    video = begin_v1(TAIL_ID, "lesson.mp4", 155_100_000)
    photo = begin_v1(TAIL_ID, "IMG_2041.jpg", 3_600_000)
    good = write_tail("video", 1920, 1080, 3_723_000, POSTER_CLEAN)
    raw = lambda kind, w, h, ms, poster, version=TAIL_VERSION, magic=TAIL_MAGIC: (
        magic + bytes([version, kind]) + struct.pack(">HHIH", w, h, ms, len(poster)) + poster)
    return [
        ("a video with its poster", video + good),
        ("a photo with its poster", photo + write_tail("photo", 4032, 3024, 0, POSTER_CLEAN)),
        ("a poster with EXIF and a GPS place: dropped", video + write_tail("video", 1920, 1080, 3_723_000,
                                                                           POSTER_EXIF)),
        ("a poster with a comment: dropped", video + write_tail("video", 1920, 1080, 3_723_000, POSTER_COMMENT)),
        ("a poster of 320 by 180 px: dropped", video + write_tail("video", 1920, 1080, 3_723_000, POSTER_OVERSIZED)),
        ("not a JPEG: dropped", video + write_tail("video", 1920, 1080, 3_723_000, b"GIF89a" + bytes(10))),
        ("the tail of a photo on an .mp4: ignored", video + write_tail("photo", 1920, 1080, 0, POSTER_CLEAN)),
        ("the tail of a video on a .pdf", begin_v1(TAIL_ID, "notes.pdf", 155_100_000) + good),
        ("no tail", video),
        ("a tail cut in its header", video + good[:10]),
        ("a tail cut in its poster", video + good[:-100]),
        ("an unknown version of the tail", video + raw(2, 1920, 1080, 3_723_000, POSTER_CLEAN, version=0x02)),
        ("another magic", video + raw(2, 1920, 1080, 3_723_000, POSTER_CLEAN, magic=b"KQA")),
        ("a BEGIN of v2", begin_v2(TAIL_ID, "lesson.mp4", 1_200_000_000, hashlib.sha256(b"clip").digest(),
                                   "\u2068lesson.mp4\u2069 (1.2 GB): update Khandaq to get this file.")),
        ("a poster over the cap", video + raw(2, 1920, 1080, 3_723_000, bytes(POSTER_MAX_BYTES + 1))),
        ("a photo with a length", photo + raw(1, 4032, 3024, 5_000, b"")),
        ("one side without the other", video + raw(2, 1920, 0, 3_723_000, b"")),
        ("an unknown kind", video + raw(3, 1920, 1080, 3_723_000, b"")),
        ("bytes after the poster: passed over", video + good + b"later"),
        ("a circle whose tail says its length and side",
         begin_v1(CIRCLE_ID, "VID_20261207_0910.mp4", 2_400_000) + write_tail("video", 480, 480, 12_000, POSTER_CLEAN)),
        ("a circle whose tail says another length",
         begin_v1(CIRCLE_ID, "VID_20261207_0910.mp4", 2_400_000) + write_tail("video", 480, 480, 13_000, POSTER_CLEAN)),
        ("a video with no poster and its size not known", video + write_tail("video", 0, 0, 0)),
    ]


REOFFER_PARSE_CASES = [
    reoffer_packet(bytes(range(32))).hex(),
    reoffer_packet(bytes(range(32))).hex()[:-2],
    reoffer_packet(bytes(range(32))).hex() + "00",
    "a5" + reoffer_packet(bytes(range(32))).hex()[2:],
    "a44b5102" + bytes(range(32)).hex(),
    "a4414101" + bytes(range(32)).hex(),
]

STOP_PARSE_CASES = [
    ("a STOP of a file of v1", stop_packet(0x01, bytes(range(32))).hex()),
    ("a STOP of a file of v2", stop_packet(0x02, bytes(range(32))).hex()),
    ("one byte short", stop_packet(0x01, bytes(range(32))).hex()[:-2]),
    ("one byte more", stop_packet(0x01, bytes(range(32))).hex() + "00"),
    ("a version this contract does not have", stop_packet(0x03, bytes(range(32))).hex()),
    ("another id at the length of a STOP", (MAGIC + bytes([0x01, 0x14]) + bytes(range(32))).hex()),
    ("another magic", (bytes([0x66, 0x77, 0x88, 0x11, 0x34, 0x36, 0x01, STOP_ID]) + bytes(range(32))).hex()),
]

REOFFER_SERVE_CASES = [
    # offered to them, at its path, as it went, cancelled here by its sender, a friend not blocked, its message deleted
    (True, True, True, False, True, False),
    (False, True, True, False, True, False),
    (True, False, True, False, True, False),
    (True, True, False, False, True, False),
    (True, True, True, True, True, False),
    (True, True, True, False, False, False),
    (True, True, True, False, True, True),
]

REOFFER_BUDGET_CASES = [
    [[0, "a"], [59_999, "a"], [60_000, "a"]],
    [[i * 1000, f"f{i}"] for i in range(9)],
    [[i * 1000, f"f{i}"] for i in range(8)] + [[REOFFER_WINDOW_MS + 1, "f8"]],
]


HAND = {
    # all three on, all off, all but all files, pictures alone, videos alone, all files alone: per choice
    "olderSwitches": ["never", "never", "never", "never", "never", "never",
                      "wifiOnly", "never", "never", "never", "never", "wifiOnly",
                      "always", "never", "never", "never", "never", "always"],
    "reofferHex": "a44b5101000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f",
    "reofferParse": ["000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", None, None, None, None, None],
    "reofferServes": [True, False, False, False, False, False, False],
    "reofferBudget": [[True, False, True], [True] * 8 + [False], [True] * 8 + [True]],
    "stopHex": ["6677881134350115000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f",
                "6677881134350215000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"],
    "stopParse": ["000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f",
                  "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", None, None, None, None, None],
    "shownBytes": [200_000_000, 500_000_000, 1_536_000_000, 2_000_000_000, 12_345],
    "verdicts.group": ["empty", "v1", "v1", "v2", "v2", "v2", "v2", "v2", "v2", "tooLarge"],
    "chunks": [1, 1, 2, 5_676, 58_116],
    "etaWords": [["lessThanMinute"], ["lessThanMinute"], ["lessThanMinute"], ["minutes", 1], ["minutes", 1],
                 ["minutes", 2], ["minutes", 59], ["hoursMinutes", 1, 0], ["hoursMinutes", 1, 0],
                 ["hoursMinutes", 1, 0], ["hoursMinutes", 1, 30], ["hoursMinutes", 23, 59], ["moreThanDay"],
                 ["moreThanDay"]],
    "percent": [0, 1, 99, 99, 100, 99, 0],
    "notice": [False, False, False, True, True],
    "keepOpen": [False, False, False, True, False, True],
    "nack.first": [True] * 24 + [False],
    "beginLength": 6 + 2 + 32 + 4 + 255 + 8 + 4 + 4 + 32 + 8,
    "autoDownload": ["auto", "tap", "tap", "tap", "auto", "tap", "auto", "tap", "auto", "tap", "auto", "tap", "tap",
                     "refuse", "refuse", "auto", "tap", "auto", "auto", "tap", "auto", "tap"],
    "fileKind": ["photo"] * 7 + ["video"] * 7 + ["file"] * 6 + ["photo"],
    "fileBox.video": [16, 9],
    "stoppedNote": ["byYou", "byYou", "appClosed", "appClosed", "senderOffline", "silence"],
    "beginTailLength": 315 + 15 + 682,
    "beginTailWrite": [15 + 12_288, None, None, None, None],
    "posterDrawn": [True, False, False, False],
    "createdWrite": [1_797_327_000, 1_797_327_000, 1_797_327_001, 4_294_967_295, 0, 0, 1_797_413_400],
    "createdRead": [1_797_327_000_000, None, None, 1_797_327_000_000, 1_797_327_000_000, None, None, None, None, None],
    "singleCreatedLength": 299 + 6,
    "beginCreatedOffset40Hex": "6b210898",
    "beginTailRead": ["poster", "poster", "noPoster", "noPoster", "noPoster", "noPoster", "ignored", "ignored",
                      "ignored", "ignored", "ignored", "ignored", "ignored", "ignored", "ignored", "ignored", "ignored",
                      "ignored", "poster", "poster", "ignored", "noPoster"],
    "longSendAsk.ask": [False, True, False, True, True, False, True, False, True, True, True, False, True, False, True],
    "longSendAsk.seconds": [900, 901, 900, 901, 55_025, 888, 1_184, 573, 1_145, 954, 4_096, 2, 122_880, 0, 1_526],
    "longSendAsk.words": [["minutes", 15], ["minutes", 15], ["minutes", 15], ["minutes", 15], ["hoursMinutes", 15, 17],
                          ["minutes", 15], ["minutes", 20], ["minutes", 10], ["minutes", 19], ["minutes", 16],
                          ["hoursMinutes", 1, 8], ["lessThanMinute"], ["moreThanDay"], ["lessThanMinute"],
                          ["minutes", 25]],
    "tailFieldsLength": 315 + 15 + 682 + 3 + 1 + (2 + 30) + (2 + 23) + (2 + 21),
    "tailFieldsWrite.length": [26, 4 + 3 * 1374, 12_288, 12_289, 4 + 14 * 877, 4 + 14 * 1374, None, None, None, None],
    "tailFieldsWrite.room": [12_262, 8_162, 0, None, 6, None, None, None, None, None],
    # the messages of the caption each case reads, None for none
    "tailFieldsRead": [1, 3, 1, 1, 1, 1, None, None, 1, None, 1, None, 1, None, None, None, None, None, None, None,
                       None, None, 1],
    "beginV2FieldsLength": 355 + 84,
    "beginV2FieldsLargest": 355 + 3 + 1 + 14 * (2 + 1372),
    "beginV2FieldsRead": [None, 1, 1, None, None, None],
    "captionRows": [[1_797_327_000_124], [1_797_327_000_124, 1_797_327_000_125, 1_797_327_000_126]],
}


def check_hand(v):
    errors = []
    def same(label, got, want):
        if got != want:
            errors.append(f"{label}: the reference says {got}, written by hand {want}")
    same("shownBytes", [c["expect"] for c in v["shownBytes"]], HAND["shownBytes"])
    same("verdicts.group", [c["expect"]["group"] for c in v["verdicts"]], HAND["verdicts.group"])
    same("chunks", [c["expect"] for c in v["chunks"]], HAND["chunks"])
    same("etaWords", [c["expect"] for c in v["etaWords"]], HAND["etaWords"])
    same("percent", [c["expect"] for c in v["percent"]], HAND["percent"])
    same("notice", [c["expect"]["shown"] for c in v["notice"]], HAND["notice"])
    same("keepOpen", [c["expect"] for c in v["keepOpen"]], HAND["keepOpen"])
    same("nack.first", v["nack"][0]["expect"], HAND["nack.first"])
    same("beginLength", v["beginV2"]["expectLength"], HAND["beginLength"])
    same("autoDownload", [c["expect"] for c in v["autoDownload"]], HAND["autoDownload"])
    same("olderSwitches", [c["expect"] for c in v["olderSwitches"]], HAND["olderSwitches"])
    same("longSendAsk.ask", [c["expect"]["ask"] for c in v["longSendAsk"]], HAND["longSendAsk.ask"])
    same("longSendAsk.seconds", [c["expect"]["seconds"] for c in v["longSendAsk"]], HAND["longSendAsk.seconds"])
    same("longSendAsk.words", [c["expect"]["words"] for c in v["longSendAsk"]], HAND["longSendAsk.words"])
    same("reofferPacket", v["reofferPacket"]["expectHex"], HAND["reofferHex"])
    same("reofferParse", [c["expect"] for c in v["reofferParse"]], HAND["reofferParse"])
    same("reofferServes", [c["expect"] for c in v["reofferServes"]], HAND["reofferServes"])
    same("reofferBudget", [c["expect"] for c in v["reofferBudget"]], HAND["reofferBudget"])
    same("stopPacket", [c["expectHex"] for c in v["stopPacket"]], HAND["stopHex"])
    same("stopParse", [c["expect"] for c in v["stopParse"]], HAND["stopParse"])
    same("fileKind", [c["expect"]["kind"] for c in v["fileKind"]], HAND["fileKind"])
    same("fileBox.video", v["fileKind"][7]["expect"]["box"], HAND["fileBox.video"])
    same("stoppedNote", [c["expect"] for c in v["stoppedNote"]], HAND["stoppedNote"])
    same("beginTailLength", v["beginTail"]["expectLength"], HAND["beginTailLength"])
    same("beginTailWrite", [c["expectLength"] for c in v["beginTailWrite"]], HAND["beginTailWrite"])
    same("createdWrite", [c["expectCreated"] for c in v["createdWrite"]], HAND["createdWrite"])
    same("createdRead", [c["expectSentMs"] for c in v["createdRead"]], HAND["createdRead"])
    same("singleCreatedLength", len(bytes.fromhex(v["singleCreated"]["expectHex"])), HAND["singleCreatedLength"])
    same("beginCreatedOffset40Hex", v["beginCreated"]["expectHex"][80:88], HAND["beginCreatedOffset40Hex"])
    same("posterDrawn", [c["expectDrawn"] for c in v["posterChecks"]], HAND["posterDrawn"])
    same("beginTailRead", ["ignored" if c["expect"] is None else "poster" if c["expect"]["posterHex"] else "noPoster"
                           for c in v["beginTailRead"]], HAND["beginTailRead"])
    same("tailFieldsLength", v["tailFields"]["expectLength"], HAND["tailFieldsLength"])
    same("tailFieldsWrite.length", [c["expectFieldsLength"] for c in v["tailFieldsWrite"]],
         HAND["tailFieldsWrite.length"])
    same("tailFieldsWrite.room", [c["expectPosterRoom"] for c in v["tailFieldsWrite"]], HAND["tailFieldsWrite.room"])
    same("tailFieldsRead", [None if c["expect"] is None else len(c["expect"]["captionHex"])
                            for c in v["tailFieldsRead"]], HAND["tailFieldsRead"])
    same("beginV2FieldsLength", v["beginV2Fields"]["expectLength"], HAND["beginV2FieldsLength"])
    same("beginV2FieldsLargest", v["beginV2Fields"]["largestCaptionLength"], HAND["beginV2FieldsLargest"])
    same("beginV2FieldsRead", [None if c["expect"] is None else len(c["expect"]["captionHex"])
                               for c in v["beginV2FieldsRead"]], HAND["beginV2FieldsRead"])
    same("captionRows", [c["expect"] for c in v["captionRows"]], HAND["captionRows"])
    return errors


def main(argv):
    check = "--check" in argv
    args = [a for a in argv if a != "--check"]
    path = Path(args[0]) if args else Path(__file__).resolve().with_name("large_file_vectors.json")
    vectors = build()
    errors = check_hand(vectors)
    text = json.dumps(vectors, indent=1, ensure_ascii=False) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            errors.append(f"{path} is not what this script writes: run it without --check")
    else:
        path.write_text(text, encoding="utf-8")
    for e in errors:
        print(e)
    print("large-file vectors:", "FAIL" if errors else "ok")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
