#!/usr/bin/env python3
"""The shared cases of docs/GROUP-PHOTO.md (GRP-25): the photo of a group, as a reference implementation, the cases,
and group_photo_vectors.json, which the tests of the clients read.

    python3 -I build_group_photo_vectors.py [--check] [FILE]     FILE: group_photo_vectors.json next to this script

"packets" build each packet from its fields, byte by byte, and read it back; "reads" are packets a receiver reads or
drops by their bytes alone (section 4); "state" says what a member holds after a state packet from a peer of a role
(sections 3 and 5); "setAt" the time a setter writes (section 3); "photo" whether the bytes of a photo are taken
(sections 2, 5 and 6); "answer" what a member asked answers (sections 5 and 6); "join" what a founder or a
moderator sends to a peer that joins (section 5); "asks" whom a member asks next (section 5); "ladder" which step of
the encoder a sender keeps (section 2).

What a case comes to is written by hand (BY_HAND) and must be what the reference says.
"""
import hashlib
import json
import struct
import sys
from pathlib import Path

RULE = "docs/GROUP-PHOTO.md"
MAGIC = bytes.fromhex("667788113435")
VERSION = 0x02
PKT_STATE = 0x6A
PKT_ASK = 0x6B
PKT_PHOTO = 0x6C
STATE_SIZE = 53
ASK_SIZE = 40
PHOTO_HEAD = 40
PHOTO_MAX = 36_701
SIDE = 512
SIDE_MAX = 1_024
SOURCE_SIDE_MIN = 64
CLOCK_SLACK_SECONDS = 300
JOIN_DELAY_SECONDS = 5
JOIN_JITTER_SECONDS = 6
ASK_WAIT_SECONDS = 10
ASKS_PER_STATE = 3
TAKES_PER_DAY = 20
ANSWER_PEER_SECONDS = 60
ANSWERS_PER_MINUTE = 30
CHANGE_SECONDS = 30
FLAG_CHANGE = 0x01
ZERO = bytes(32)
COMMUNITY = "CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F"
LADDER = ((512, 85), (512, 75), (512, 65), (512, 55), (384, 65), (320, 60), (256, 55))

NOW = 1_765_843_200  # 16.12.2025 00:00 UTC, a fixed time for every case
MINUTE = 60
HOUR = 3_600
DAY = 86_400
ROLES = ("founder", "moderator", "user", "observer")

# Pictures made once with ImageMagick 7 (`magick -size WxH gradient:... -strip -quality 80`), kept as bytes so the
# reference needs nothing but the standard library.
JPEG_SQUARE = bytes.fromhex(
    "ffd8ffe000104a46494600010100000100010000ffdb00430006040506050406060506070706080a100a0a09090a140e0f0c1017141818"
    "171416161a1d251f1a1b231c1616202c20232627292a29191f2d302d283025282928ffdb0043010707070a080a130a0a13281a161a2828"
    "282828282828282828282828282828282828282828282828282828282828282828282828282828282828282828282828ffc00011080010"
    "001003012200021101031101ffc400160001010100000000000000000000000000000507ffc4001710000301000000000000000000000000"
    "00001662a1ffc4001501010100000000000000000000000000000405ffc40017110100030000000000000000000000000000141561ffda00"
    "0c03010002110311003f009cbf1817e30d7d7e302fc604929f5d8fffd9")
JPEG_WIDE = bytes.fromhex(
    "ffd8ffe000104a46494600010100000100010000ffdb00430006040506050406060506070706080a100a0a09090a140e0f0c1017141818"
    "171416161a1d251f1a1b231c1616202c20232627292a29191f2d302d283025282928ffdb0043010707070a080a130a0a13281a161a2828"
    "282828282828282828282828282828282828282828282828282828282828282828282828282828282828282828282828ffc0001108000c"
    "001803012200021101031101ffc400160001010100000000000000000000000000000705ffc4001a10000105010000000000000000000000"
    "00000415165262a1ffc400160101010100000000000000000000000000000405ffc40018110002030000000000000000000000000000020315"
    "16ffda000c03010002110311003f00c98b63822d8e1646e4f40dc9e86169e62eaa423716c701646e4f4034f30aa43fffd9")
JPEG_PROGRESSIVE = bytes.fromhex(
    "ffd8ffe000104a46494600010100000100010000ffdb00430006040506050406060506070706080a100a0a09090a140e0f0c1017141818"
    "171416161a1d251f1a1b231c1616202c20232627292a29191f2d302d283025282928ffc2000b080010001001011100ffc4001600010101"
    "00000000000000000000000000000607ffda0008010100000001916b6fffc4001510010100000000000000000000000000000014ffda0008"
    "0101000105028102040fffc4001510010100000000000000000000000000000031ffda0008010100063f028888ffc4001410010000000000"
    "0000000000000000000020ffda0008010100013f21155fffda0008010100000010cfffc4001610000300000000000000000000000000000011"
    "f0ffda0008010100013f10944a25128fffd9")
JPEG_TOO_WIDE = bytes.fromhex(
    "ffd8ffe000104a46494600010100000100010000ffdb00430006040506050406060506070706080a100a0a09090a140e0f0c1017141818"
    "171416161a1d251f1a1b231c1616202c20232627292a29191f2d302d283025282928ffc0000b080004044c01011100ffc4001400010000"
    "0000000000000000000000000000ffc40014100100000000000000000000000000000000ffda0008010100003f0000000000000000000000"
    "00000000000000000000000000000000000000000000000000000000000fffd9")
PNG_SMALL = bytes.fromhex(
    "89504e470d0a1a0a0000000d4948445200000008000000080103000000fec12cc800000003504c5445c0392b94eddf600000000b49444154"
    "08d7636040050000100001a1c521c10000000049454e44ae426082")
PICTURES = {"square": JPEG_SQUARE, "wide": JPEG_WIDE, "progressive": JPEG_PROGRESSIVE, "tooWide": JPEG_TOO_WIDE,
            "png": PNG_SMALL}


def sha256(data):
    return hashlib.sha256(data).digest()


def key(number):
    """A member's public key in the group, made up for a case: 32 bytes of one value."""
    return bytes([number]) * 32


def head(packet_id):
    return MAGIC + bytes([VERSION, packet_id])


# ---------------------------------------------------------------------------------------------------------------
# The reference: packets (section 4).


def build_state(flags, set_at, size, digest):
    return head(PKT_STATE) + struct.pack(">BQI", flags, set_at, size) + digest


def build_ask(digest):
    return head(PKT_ASK) + digest


def build_photo(digest, jpeg):
    return head(PKT_PHOTO) + digest + jpeg


def ours(data, packet_id):
    return len(data) >= 8 and data[:6] == MAGIC and data[6] == VERSION and data[7] == packet_id


def read_state(data):
    """A state packet as its fields, or the reason it is dropped (rule 17)."""
    if not ours(data, PKT_STATE):
        return None, "notThisPacket"
    if len(data) != STATE_SIZE:
        return None, "length"
    flags, set_at, size = struct.unpack(">BQI", data[8:21])
    digest = data[21:53]
    if set_at == 0:
        return None, "time"
    if size > PHOTO_MAX:
        return None, "size"
    if (size == 0) != (digest == ZERO):
        return None, "removalMismatch"
    return {"change": bool(flags & FLAG_CHANGE), "setAt": set_at, "size": size, "hash": digest.hex().upper()}, None


def read_ask(data):
    if not ours(data, PKT_ASK):
        return None, "notThisPacket"
    if len(data) != ASK_SIZE:
        return None, "length"
    if data[8:40] == ZERO:
        return None, "hash"
    return {"hash": data[8:40].hex().upper()}, None


def jpeg_sides(data):
    """The width and height of the first frame header of a JPEG, or None (section 2, rule 9)."""
    if data[:3] != b"\xff\xd8\xff":
        return None
    i = 2
    while i + 4 <= len(data):
        if data[i] != 0xFF:
            return None
        marker = data[i + 1]
        if marker == 0xFF:
            i += 1
            continue
        if marker in (0x01, 0xD8) or 0xD0 <= marker <= 0xD7:
            i += 2
            continue
        if marker in (0xD9, 0xDA):
            return None
        length = struct.unpack(">H", data[i + 2:i + 4])[0]
        if length < 2:
            return None
        if marker in (0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF):
            if i + 9 > len(data):
                return None
            height, width = struct.unpack(">HH", data[i + 5:i + 9])
            return width, height
        i += 2 + length
    return None


def read_photo(data):
    """A photo packet as its fields, or the reason it is dropped (rule 17). Zero bytes of picture say "not held"."""
    if not ours(data, PKT_PHOTO):
        return None, "notThisPacket"
    if len(data) < PHOTO_HEAD or len(data) > PHOTO_HEAD + PHOTO_MAX:
        return None, "length"
    digest, jpeg = data[8:40], data[40:]
    if digest == ZERO:
        return None, "hash"
    if not jpeg:
        return {"hash": digest.hex().upper(), "held": False}, None
    if jpeg[:3] != b"\xff\xd8\xff":
        return None, "notJpeg"
    if sha256(jpeg) != digest:
        return None, "hashMismatch"
    sides = jpeg_sides(jpeg)
    if sides is None:
        return None, "undecodable"
    width, height = sides
    if not (1 <= width <= SIDE_MAX and 1 <= height <= SIDE_MAX):
        return None, "sides"
    return {"hash": digest.hex().upper(), "held": True, "width": width, "height": height, "size": len(jpeg)}, None


# ---------------------------------------------------------------------------------------------------------------
# The reference: the state a member holds (sections 3 and 5).


def order_key(state):
    return state["setAt"], bytes.fromhex(state["hash"])


def take_state(case):
    """What a member holds after a state packet (rules 12 to 15)."""
    held = case.get("held")
    if case.get("community", False):
        return {"outcome": "dropped", "reason": "community", "held": held}
    incoming, reason = read_state(bytes.fromhex(case["hex"]))
    if incoming is None:
        return {"outcome": "dropped", "reason": reason, "held": held}
    if case["role"] not in ("founder", "moderator"):
        return {"outcome": "dropped", "reason": "role", "held": held}
    if incoming["setAt"] > case["now"] + CLOCK_SLACK_SECONDS:
        return {"outcome": "dropped", "reason": "future", "held": held}
    state = {"setAt": incoming["setAt"], "size": incoming["size"], "hash": incoming["hash"]}
    if held is None or order_key(state) > order_key(held):
        return {"outcome": "newer", "held": state, "change": incoming["change"],
                "wantPhoto": state["size"] > 0, "photoGone": held is not None and held["size"] > 0}
    if order_key(state) == order_key(held):
        return {"outcome": "same", "held": held, "change": False,
                "wantPhoto": held["size"] > 0 and not case.get("havePhoto", False), "photoGone": False}
    return {"outcome": "older", "held": held}


def set_at(case):
    """The time a setter writes into a change (rule 13)."""
    held = case.get("heldSetAt")
    return case["now"] if held is None else max(case["now"], held + 1)


def take_photo(case):
    """Whether the bytes of a photo are taken (rules 9, 17 and 23)."""
    photo, reason = read_photo(bytes.fromhex(case["hex"]))
    if photo is None:
        return {"outcome": "dropped", "reason": reason}
    held = case.get("held")
    if held is None or held["size"] == 0 or photo["hash"] != held["hash"]:
        return {"outcome": "dropped", "reason": "notTheStateHeld"}
    if not photo["held"]:
        return {"outcome": "askNext"}
    if case.get("havePhoto", False):
        return {"outcome": "dropped", "reason": "alreadyHeld"}
    if photo["size"] != held["size"]:
        return {"outcome": "dropped", "reason": "size"}
    recent = [t for t in case.get("takenAt", []) if case["now"] - t < DAY]
    if len(recent) >= TAKES_PER_DAY:
        return {"outcome": "dropped", "reason": "budget"}
    return {"outcome": "taken", "width": photo["width"], "height": photo["height"]}


def answer(case):
    """What a member asked answers (rules 22 and 25)."""
    ask, reason = read_ask(bytes.fromhex(case["hex"]))
    if ask is None:
        return {"outcome": "silent", "reason": reason}
    if case.get("community", False) or case.get("ourRole") == "observer":
        return {"outcome": "silent", "reason": "cannotSend"}
    last = case.get("lastAnswerToPeer")
    if last is not None and case["now"] - last < ANSWER_PEER_SECONDS:
        return {"outcome": "silent", "reason": "peerPace"}
    if len([t for t in case.get("answeredAt", []) if case["now"] - t < MINUTE]) >= ANSWERS_PER_MINUTE:
        return {"outcome": "silent", "reason": "pace"}
    held = case.get("held")
    if held is None or held["hash"] != ask["hash"] or not case.get("havePhoto", False):
        return {"outcome": "notHeld"}
    return {"outcome": "photo"}


def join(case):
    """What a device sends to a peer that joins (rule 20)."""
    if case.get("community", False) or case["ourRole"] not in ("founder", "moderator") or case.get("held") is None:
        return {"state": False, "photo": False}
    photo = (case["peerRole"] == "observer" and case["held"]["size"] > 0 and case.get("havePhoto", False)
             and case["ourKey"] == min(case["managersOnline"]))
    return {"state": True, "photo": photo}


def next_ask(case):
    """Whom a member asks next for the photo of the state it holds (rule 21): the senders of that state, in the order
    they sent it, one at a time, at most three."""
    asked = case["asked"]
    if len(asked) >= ASKS_PER_STATE:
        return None
    for peer in case["senders"]:
        if peer not in asked and peer in case["online"]:
            return peer
    return None


def ladder(sizes):
    """The step a sender keeps: the first whose JPEG fits (rule 7); None when none does."""
    for index, size in enumerate(sizes):
        if size <= PHOTO_MAX:
            return index
    return None


# ---------------------------------------------------------------------------------------------------------------
# The cases.

SQUARE_HASH = sha256(JPEG_SQUARE)
WIDE_HASH = sha256(JPEG_WIDE)


def held(picture=None, at=NOW - HOUR):
    if picture is None:
        return {"setAt": at, "size": 0, "hash": ZERO.hex().upper()}
    return {"setAt": at, "size": len(picture), "hash": sha256(picture).hex().upper()}


def packet_cases():
    cases = []
    for ident, flags, at, picture in (("state-photo", 0, NOW, JPEG_SQUARE),
                                      ("state-change", FLAG_CHANGE, NOW, JPEG_SQUARE),
                                      ("state-removed", FLAG_CHANGE, NOW, None)):
        size = len(picture) if picture else 0
        digest = sha256(picture) if picture else ZERO
        data = build_state(flags, at, size, digest)
        cases.append({"id": ident, "kind": "state",
                      "fields": {"flags": flags, "setAt": at, "size": size, "hash": digest.hex().upper()},
                      "hex": data.hex().upper(), "read": read_state(data)[0]})
    data = build_ask(SQUARE_HASH)
    cases.append({"id": "ask", "kind": "ask", "fields": {"hash": SQUARE_HASH.hex().upper()}, "hex": data.hex().upper(),
                  "read": read_ask(data)[0]})
    for ident, picture in (("photo-square", JPEG_SQUARE), ("photo-wide", JPEG_WIDE),
                           ("photo-progressive", JPEG_PROGRESSIVE)):
        data = build_photo(sha256(picture), picture)
        cases.append({"id": ident, "kind": "photo", "fields": {"hash": sha256(picture).hex().upper(),
                                                               "jpeg": picture.hex().upper()},
                      "hex": data.hex().upper(), "read": read_photo(data)[0]})
    data = build_photo(SQUARE_HASH, b"")
    cases.append({"id": "photo-not-held", "kind": "photo", "fields": {"hash": SQUARE_HASH.hex().upper(), "jpeg": ""},
                  "hex": data.hex().upper(), "read": read_photo(data)[0]})
    return cases


def read_cases():
    state = build_state(0, NOW, len(JPEG_SQUARE), SQUARE_HASH)
    raw = [
        ("state-short", "state", state[:-1]),
        ("state-long", "state", state + b"\x00"),
        ("state-version-1", "state", MAGIC + bytes([0x01, PKT_STATE]) + state[8:]),
        ("state-other-magic", "state", bytes.fromhex("667788113436") + state[6:]),
        ("state-time-zero", "state", build_state(0, 0, len(JPEG_SQUARE), SQUARE_HASH)),
        ("state-size-over", "state", build_state(0, NOW, 36_702, SQUARE_HASH)),
        ("state-size-max", "state", build_state(0, NOW, 36_701, SQUARE_HASH)),
        ("state-size-zero-hash-set", "state", build_state(0, NOW, 0, SQUARE_HASH)),
        ("state-hash-zero-size-set", "state", build_state(0, NOW, 306, ZERO)),
        ("state-flags-unknown-bits", "state", build_state(0xFE, NOW, len(JPEG_SQUARE), SQUARE_HASH)),
        ("state-flags-all", "state", build_state(0xFF, NOW, len(JPEG_SQUARE), SQUARE_HASH)),
        ("state-time-top-bit", "state", build_state(0, 0xFFFFFFFFFFFFFFFF, len(JPEG_SQUARE), SQUARE_HASH)),
        ("ask-short", "ask", build_ask(SQUARE_HASH)[:-1]),
        ("ask-long", "ask", build_ask(SQUARE_HASH) + b"\x00"),
        ("ask-hash-zero", "ask", build_ask(ZERO)),
        ("photo-head-only-hash-zero", "photo", build_photo(ZERO, b"")),
        ("photo-short", "photo", build_photo(SQUARE_HASH, b"")[:-1]),
        ("photo-png", "photo", build_photo(sha256(PNG_SMALL), PNG_SMALL)),
        ("photo-hash-mismatch", "photo", build_photo(WIDE_HASH, JPEG_SQUARE)),
        ("photo-too-wide", "photo", build_photo(sha256(JPEG_TOO_WIDE), JPEG_TOO_WIDE)),
        ("photo-over-max", "photo", build_photo(SQUARE_HASH, b"\xff\xd8\xff" + bytes(36_699))),
        ("photo-cut", "photo", build_photo(sha256(JPEG_SQUARE[:20]), JPEG_SQUARE[:20])),
    ]
    readers = {"state": read_state, "ask": read_ask, "photo": read_photo}
    cases = []
    for ident, kind, data in raw:
        value, reason = readers[kind](data)
        case = {"id": ident, "kind": kind, "hex": data.hex().upper(), "read": value}
        if value is None:
            case["reason"] = reason
        cases.append(case)
    return cases


def state_cases():
    photo = build_state(0, NOW, len(JPEG_SQUARE), SQUARE_HASH).hex().upper()
    change = build_state(FLAG_CHANGE, NOW, len(JPEG_SQUARE), SQUARE_HASH).hex().upper()
    removed = build_state(FLAG_CHANGE, NOW, 0, ZERO).hex().upper()
    wide_same_time = build_state(0, NOW - HOUR, len(JPEG_WIDE), WIDE_HASH).hex().upper()
    square_same_time = build_state(0, NOW - HOUR, len(JPEG_SQUARE), SQUARE_HASH).hex().upper()
    progressive_same_time = build_state(0, NOW - HOUR, len(JPEG_PROGRESSIVE), sha256(JPEG_PROGRESSIVE)).hex().upper()
    raw = [
        ("founder-first", {"role": "founder", "hex": photo}),
        ("moderator-first", {"role": "moderator", "hex": change}),
        ("user-dropped", {"role": "user", "hex": change}),
        ("observer-dropped", {"role": "observer", "hex": change}),
        ("community-dropped", {"role": "founder", "hex": change, "community": True}),
        ("newer-over-held", {"role": "moderator", "hex": change, "held": held(JPEG_WIDE)}),
        ("older-than-held", {"role": "founder", "hex": square_same_time, "held": held(JPEG_WIDE, at=NOW)}),
        ("same-time-greater-hash", {"role": "founder", "hex": square_same_time, "held": held(JPEG_WIDE)}),
        ("same-time-lower-hash", {"role": "founder", "hex": wide_same_time, "held": held(JPEG_SQUARE)}),
        # The hash compared unsigned: one whose first byte has its top bit set is the greater (a signed compare would
        # take it for the lower), over a photo and over a removal of the same second.
        ("same-time-hash-top-bit", {"role": "founder", "hex": progressive_same_time, "held": held(JPEG_SQUARE)}),
        ("removal-loses-tie-to-hash-top-bit", {"role": "founder", "hex": build_state(
            0, NOW - HOUR, 0, ZERO).hex().upper(), "held": held(JPEG_PROGRESSIVE)}),
        ("same-without-photo", {"role": "moderator", "hex": square_same_time, "held": held(JPEG_SQUARE)}),
        ("same-with-photo", {"role": "moderator", "hex": square_same_time, "held": held(JPEG_SQUARE),
                             "havePhoto": True}),
        ("removed-over-photo", {"role": "founder", "hex": removed, "held": held(JPEG_SQUARE)}),
        ("removed-again", {"role": "founder", "hex": removed, "held": held(None, at=NOW)}),
        ("photo-after-removal", {"role": "founder", "hex": change, "held": held(None)}),
        ("removal-loses-tie", {"role": "founder", "hex": build_state(0, NOW - HOUR, 0, ZERO).hex().upper(),
                               "held": held(JPEG_SQUARE)}),
        ("future-within-slack", {"role": "founder", "hex": build_state(
            0, NOW + 300, len(JPEG_SQUARE), SQUARE_HASH).hex().upper()}),
        ("future-past-slack", {"role": "founder", "hex": build_state(
            0, NOW + 301, len(JPEG_SQUARE), SQUARE_HASH).hex().upper()}),
        ("time-top-bit", {"role": "founder", "hex": build_state(
            0, 0xFFFFFFFFFFFFFFFF, len(JPEG_SQUARE), SQUARE_HASH).hex().upper(), "held": held(JPEG_WIDE)}),
        ("bad-length", {"role": "founder", "hex": photo[:-2]}),
    ]
    cases = []
    for ident, case in raw:
        case = dict(case, now=NOW)
        cases.append(dict({"id": ident}, **case, expect=take_state(case)))
    return cases


def set_at_cases():
    raw = [("nothing-held", None, NOW), ("held-earlier", NOW - DAY, NOW), ("held-same-second", NOW, NOW),
           ("held-ahead-of-our-clock", NOW + 120, NOW)]
    return [{"id": ident, "heldSetAt": held_at, "now": now, "expect": set_at({"heldSetAt": held_at, "now": now})}
            for ident, held_at, now in raw]


def photo_cases():
    square = build_photo(SQUARE_HASH, JPEG_SQUARE).hex().upper()
    raw = [
        ("taken", {"hex": square, "held": held(JPEG_SQUARE)}),
        ("taken-wide", {"hex": build_photo(WIDE_HASH, JPEG_WIDE).hex().upper(), "held": held(JPEG_WIDE)}),
        ("taken-progressive", {"hex": build_photo(sha256(JPEG_PROGRESSIVE), JPEG_PROGRESSIVE).hex().upper(),
                               "held": held(JPEG_PROGRESSIVE)}),
        ("already-held", {"hex": square, "held": held(JPEG_SQUARE), "havePhoto": True}),
        ("not-the-state-held", {"hex": square, "held": held(JPEG_WIDE)}),
        ("nothing-held", {"hex": square}),
        ("removal-held", {"hex": square, "held": held(None)}),
        ("size-differs", {"hex": square, "held": dict(held(JPEG_SQUARE), size=len(JPEG_SQUARE) + 1)}),
        ("not-held-answer", {"hex": build_photo(SQUARE_HASH, b"").hex().upper(), "held": held(JPEG_SQUARE)}),
        ("budget-full", {"hex": square, "held": held(JPEG_SQUARE),
                         "takenAt": [NOW - HOUR * i for i in range(1, 21)]}),
        ("budget-oldest-out", {"hex": square, "held": held(JPEG_SQUARE),
                               "takenAt": [NOW - DAY] + [NOW - HOUR * i for i in range(1, 20)]}),
        ("too-wide", {"hex": build_photo(sha256(JPEG_TOO_WIDE), JPEG_TOO_WIDE).hex().upper(),
                      "held": held(JPEG_TOO_WIDE)}),
        ("hash-mismatch", {"hex": build_photo(SQUARE_HASH, JPEG_WIDE).hex().upper(), "held": held(JPEG_SQUARE)}),
    ]
    cases = []
    for ident, case in raw:
        case = dict(case, now=NOW)
        cases.append(dict({"id": ident}, **case, expect=take_photo(case)))
    return cases


def answer_cases():
    ask = build_ask(SQUARE_HASH).hex().upper()
    raw = [
        ("photo", {"hex": ask, "held": held(JPEG_SQUARE), "havePhoto": True}),
        ("not-held-other-hash", {"hex": ask, "held": held(JPEG_WIDE), "havePhoto": True}),
        ("not-held-no-bytes", {"hex": ask, "held": held(JPEG_SQUARE)}),
        ("not-held-nothing", {"hex": ask}),
        ("peer-pace", {"hex": ask, "held": held(JPEG_SQUARE), "havePhoto": True, "lastAnswerToPeer": NOW - 59}),
        ("peer-pace-over", {"hex": ask, "held": held(JPEG_SQUARE), "havePhoto": True, "lastAnswerToPeer": NOW - 60}),
        ("pace", {"hex": ask, "held": held(JPEG_SQUARE), "havePhoto": True,
                  "answeredAt": [NOW - i for i in range(30)]}),
        ("observer-cannot-send", {"hex": ask, "held": held(JPEG_SQUARE), "havePhoto": True, "ourRole": "observer"}),
        ("community", {"hex": ask, "held": held(JPEG_SQUARE), "havePhoto": True, "community": True}),
        ("bad-ask", {"hex": build_ask(ZERO).hex().upper(), "held": held(JPEG_SQUARE), "havePhoto": True}),
    ]
    cases = []
    for ident, case in raw:
        case = dict(case, now=NOW)
        cases.append(dict({"id": ident}, **case, expect=answer(case)))
    return cases


def join_cases():
    managers = [key(0x22).hex().upper(), key(0x44).hex().upper()]
    low, high = managers
    raw = [
        ("user-sends-nothing", {"ourRole": "user", "peerRole": "user", "held": held(JPEG_SQUARE), "havePhoto": True}),
        ("moderator-nothing-held", {"ourRole": "moderator", "peerRole": "user"}),
        ("moderator-state", {"ourRole": "moderator", "peerRole": "user", "held": held(JPEG_SQUARE),
                             "havePhoto": True}),
        ("founder-removal", {"ourRole": "founder", "peerRole": "user", "held": held(None)}),
        ("observer-lowest-key", {"ourRole": "moderator", "peerRole": "observer", "held": held(JPEG_SQUARE),
                                 "havePhoto": True, "ourKey": low}),
        ("observer-not-lowest", {"ourRole": "founder", "peerRole": "observer", "held": held(JPEG_SQUARE),
                                 "havePhoto": True, "ourKey": high}),
        ("observer-no-bytes", {"ourRole": "moderator", "peerRole": "observer", "held": held(JPEG_SQUARE),
                               "ourKey": low}),
        ("community", {"ourRole": "founder", "peerRole": "user", "held": held(JPEG_SQUARE), "havePhoto": True,
                       "community": True}),
    ]
    cases = []
    for ident, case in raw:
        case = dict(case, managersOnline=managers)
        case.setdefault("ourKey", low)
        cases.append(dict({"id": ident}, **case, expect=join(case)))
    return cases


def ask_cases():
    a, b, c, d = (key(n).hex().upper() for n in (0x31, 0x32, 0x33, 0x34))
    raw = [
        ("first-sender", {"senders": [b, a], "asked": [], "online": [a, b]}),
        ("second-after-silence", {"senders": [b, a], "asked": [b], "online": [a, b]}),
        ("sender-gone", {"senders": [b, a, c], "asked": [], "online": [a, c]}),
        ("all-asked", {"senders": [b, a], "asked": [b, a], "online": [a, b]}),
        ("three-at-most", {"senders": [a, b, c, d], "asked": [a, b, c], "online": [a, b, c, d]}),
    ]
    return [dict({"id": ident}, **case, expect=next_ask(case)) for ident, case in raw]


def ladder_cases():
    raw = [("first-fits", [30_000, 25_000, 20_000, 16_000, 12_000, 9_000, 6_000]),
           ("third-fits", [52_000, 41_000, 34_000, 28_000, 22_000, 16_000, 11_000]),
           ("exactly-max", [36_701, 30_000, 25_000, 20_000, 15_000, 10_000, 5_000]),
           ("smaller-side", [90_000, 75_000, 61_000, 49_000, 33_000, 24_000, 16_000]),
           ("none-fits", [90_000, 80_000, 70_000, 60_000, 50_000, 45_000, 40_000])]
    return [{"id": ident, "sizes": sizes, "expect": ladder(sizes)} for ident, sizes in raw]


# What each case comes to, written by hand from the contract: the reference must say the same, or nothing is written.
BY_HAND = {
    "reads": {
        "state-short": "length", "state-long": "length", "state-version-1": "notThisPacket",
        "state-other-magic": "notThisPacket", "state-time-zero": "time", "state-size-over": "size",
        "state-size-max": "read", "state-size-zero-hash-set": "removalMismatch",
        "state-hash-zero-size-set": "removalMismatch", "state-flags-unknown-bits": "read", "state-flags-all": "read",
        "state-time-top-bit": "read", "ask-short": "length", "ask-long": "length", "ask-hash-zero": "hash",
        "photo-head-only-hash-zero": "hash", "photo-short": "length", "photo-png": "notJpeg",
        "photo-hash-mismatch": "hashMismatch", "photo-too-wide": "sides", "photo-over-max": "length",
        "photo-cut": "undecodable",
    },
    "state": {
        "founder-first": "newer", "moderator-first": "newer", "user-dropped": "dropped:role",
        "observer-dropped": "dropped:role", "community-dropped": "dropped:community", "newer-over-held": "newer",
        "older-than-held": "older", "same-time-greater-hash": "newer", "same-time-lower-hash": "older",
        "same-time-hash-top-bit": "newer", "removal-loses-tie-to-hash-top-bit": "older", "same-without-photo": "same", "same-with-photo": "same", "removed-over-photo": "newer",
        "removed-again": "same", "photo-after-removal": "newer", "removal-loses-tie": "older",
        "future-within-slack": "newer", "future-past-slack": "dropped:future", "time-top-bit": "dropped:future",
        "bad-length": "dropped:length",
    },
    "setAt": {"nothing-held": 0, "held-earlier": 0, "held-same-second": 1, "held-ahead-of-our-clock": 121},
    "photo": {
        "taken": "taken", "taken-wide": "taken", "taken-progressive": "taken", "already-held": "dropped:alreadyHeld",
        "not-the-state-held": "dropped:notTheStateHeld", "nothing-held": "dropped:notTheStateHeld",
        "removal-held": "dropped:notTheStateHeld", "size-differs": "dropped:size", "not-held-answer": "askNext",
        "budget-full": "dropped:budget", "budget-oldest-out": "taken", "too-wide": "dropped:sides",
        "hash-mismatch": "dropped:hashMismatch",
    },
    "answer": {
        "photo": "photo", "not-held-other-hash": "notHeld", "not-held-no-bytes": "notHeld",
        "not-held-nothing": "notHeld", "peer-pace": "silent:peerPace", "peer-pace-over": "photo",
        "pace": "silent:pace", "observer-cannot-send": "silent:cannotSend", "community": "silent:cannotSend",
        "bad-ask": "silent:hash",
    },
    "join": {
        "user-sends-nothing": "nothing", "moderator-nothing-held": "nothing", "moderator-state": "state",
        "founder-removal": "state", "observer-lowest-key": "state+photo", "observer-not-lowest": "state",
        "observer-no-bytes": "state", "community": "nothing",
    },
    "asks": {"first-sender": 0x32, "second-after-silence": 0x31, "sender-gone": 0x31, "all-asked": None,
             "three-at-most": None},
    "ladder": {"first-fits": 0, "third-fits": 2, "exactly-max": 0, "smaller-side": 4, "none-fits": None},
}


def summary(kind, case):
    """A case's outcome in the words of BY_HAND."""
    expect = case.get("expect")
    if kind == "reads":
        return "read" if case["read"] is not None else case["reason"]
    if kind in ("state", "photo", "answer"):
        return expect["outcome"] + (":" + expect["reason"] if "reason" in expect else "")
    if kind == "setAt":
        return expect - case["now"]
    if kind == "join":
        return "state+photo" if expect["photo"] else "state" if expect["state"] else "nothing"
    if kind == "asks":
        return None if expect is None else bytes.fromhex(expect)[0]
    return expect


def checked(kind, cases):
    hand = BY_HAND[kind]
    if [case["id"] for case in cases] != list(hand):
        raise SystemExit("%s: the cases and the hand-written outcomes name different ids" % kind)
    for case in cases:
        if summary(kind, case) != hand[case["id"]]:
            raise SystemExit("%s %s: the reference says %r, the contract %r"
                             % (kind, case["id"], summary(kind, case), hand[case["id"]]))
    return cases


def vectors():
    return {
        "rule": RULE,
        "constants": {
            "magic": MAGIC.hex().upper(), "version": VERSION, "packets": {"state": PKT_STATE, "ask": PKT_ASK,
                                                                         "photo": PKT_PHOTO},
            "stateSize": STATE_SIZE, "askSize": ASK_SIZE, "photoHead": PHOTO_HEAD, "photoMax": PHOTO_MAX,
            "side": SIDE, "sideMax": SIDE_MAX, "sourceSideMin": SOURCE_SIDE_MIN,
            "clockSlackSeconds": CLOCK_SLACK_SECONDS, "joinDelaySeconds": JOIN_DELAY_SECONDS,
            "joinJitterSeconds": JOIN_JITTER_SECONDS, "askWaitSeconds": ASK_WAIT_SECONDS,
            "asksPerState": ASKS_PER_STATE, "takesPerDay": TAKES_PER_DAY, "answerPeerSeconds": ANSWER_PEER_SECONDS,
            "answersPerMinute": ANSWERS_PER_MINUTE, "changeSeconds": CHANGE_SECONDS,
            "ladder": [list(step) for step in LADDER], "communityChatId": COMMUNITY, "now": NOW,
        },
        "pictures": {name: data.hex().upper() for name, data in PICTURES.items()},
        "packets": packet_cases(),
        "reads": checked("reads", read_cases()),
        "state": checked("state", state_cases()),
        "setAt": checked("setAt", set_at_cases()),
        "photo": checked("photo", photo_cases()),
        "answer": checked("answer", answer_cases()),
        "join": checked("join", join_cases()),
        "asks": checked("asks", ask_cases()),
        "ladder": checked("ladder", ladder_cases()),
    }


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("group_photo_vectors.json"))]
    text = json.dumps(vectors(), ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_group_photo_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8", newline="\n") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
