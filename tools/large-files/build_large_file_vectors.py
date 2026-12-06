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
SPACE_MARGIN_MIN = 100 * 1000 * 1000
PHONE_AUTO_BYTES = V1_GROUP_CAP_BYTES  # the most a phone takes without a tap (section 2, automatic download)
VOICE_AUTO_BYTES = 4 * MIB          # a voice note comes by itself up to this, under every choice
LONG_SEND_ASK_BYTES = 500_000_000   # a group send with a file over this asks first, with its time (section 3)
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


def long_send(size, largest, members, relayed):
    """A send to a group of `size` bytes in all, its largest file `largest`: whether it asks first, and the seconds it
    takes at the pace of the sender, to `members` members (at least 1), over a relay to one of them or not."""
    seconds = -(-size * max(1, members) // PACE_BYTES)
    if relayed:
        seconds = max(seconds, -(-size // RELAY_PACE_BYTES))
    return {"ask": largest > LONG_SEND_ASK_BYTES, "seconds": seconds, "words": eta_words(seconds)}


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


# KHANDAQ (task 24, section 11): what a file of a person or a group is before its bytes are here, told by its name.
PHOTO_NAMES = ("jpg", "jpeg", "png", "gif", "webp", "heic", "heif")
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
                      "spaceMarginMinBytes": SPACE_MARGIN_MIN, "phoneAutoBytes": PHONE_AUTO_BYTES,
                      "voiceAutoBytes": VOICE_AUTO_BYTES, "longSendAskBytes": LONG_SEND_ASK_BYTES,
                      "paceBytesPerSecond": PACE_BYTES, "relayPaceBytesPerSecond": RELAY_PACE_BYTES,
                      "reofferPacketId": REOFFER_ID, "reofferFileGapMs": REOFFER_FILE_GAP_MS,
                      "reofferWindowMs": REOFFER_WINDOW_MS, "reofferWindowMax": REOFFER_WINDOW_MAX,
                      "reofferWaitMs": REOFFER_WAIT_MS},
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
        "longSend": [{"size": z, "largest": lg, "members": m, "relayed": r, "expect": long_send(z, lg, m, r)}
                     for z, lg, m, r in LONG_SEND_CASES],
        "reofferPacket": {"fileIdHex": msg_id.hex(), "expectHex": reoffer_packet(msg_id).hex()},
        "reofferParse": [{"hex": h, "expect": reoffer_parse(bytes.fromhex(h))} for h in REOFFER_PARSE_CASES],
        "reofferServes": [{"offeredToThem": o, "here": h, "same": m, "cancelledHere": c, "friend": f,
                           "deletedHere": d, "expect": reoffer_serves(o, h, m, c, f, d)}
                          for o, h, m, c, f, d in REOFFER_SERVE_CASES],
        "reofferBudget": [{"events": ev, "expect": reoffer_budget(ev)} for ev in REOFFER_BUDGET_CASES],
        "fileKind": [{"name": n, "expect": {"kind": file_kind(n), "box": tile_box(n)}} for n in FILE_KIND_CASES],
        "stoppedNote": [{"byYou": y, "appClosed": c, "senderOnline": o, "expect": stopped_note(y, c, o)}
                        for y, c, o in STOPPED_CASES],
        "beginV2": {"msgIdHex": msg_id.hex(), "name": "clip.mp4", "size": 1_200_000_000,
                    "sha256Hex": hashlib.sha256(b"clip").hexdigest(), "noticeText": text,
                    "expectLength": len(begin), "expectNoticeHashHex": notice_hash(text).hex(),
                    "expectHex": begin.hex()},
    }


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


LONG_SEND_CASES = [
    # bytes of the send, its largest file, members, over a relay
    (500_000_000, 500_000_000, 1, False),
    (500_000_001, 500_000_001, 1, False),
    (1_000_000_000, 1_000_000_000, 3, False),
    (CAP_BYTES, CAP_BYTES, 1, True),
    (CAP_BYTES, CAP_BYTES, 9, True),
    (CAP_BYTES, CAP_BYTES, 0, False),
    (CAP_BYTES, CAP_BYTES, 30, False),
    (900_000_000, 300_000_000, 5, False),
    (1_300_000_000, 600_000_000, 2, False),
]


FILE_KIND_CASES = ["IMG_2041.JPG", "photo.jpeg", "scan.png", "a.gif", "pic.webp", "IMG_0001.HEIC", "x.heif",
                   "how to get round the blocks.mp4", "clip.MOV", "v.m4v", "call.3gp", "w.webm", "film.mkv",
                   "old.avi", "notes.pdf", "voice.file.m4a", "mp4", ".mp4", "archive.mp4.zip", "noname"]

STOPPED_CASES = [
    # stopped here, under way as the app closed, its sender online now
    (True, True, False),
    (True, False, True),
    (False, True, False),
    (False, True, True),
    (False, False, False),
    (False, False, True),
]


REOFFER_PARSE_CASES = [
    reoffer_packet(bytes(range(32))).hex(),
    reoffer_packet(bytes(range(32))).hex()[:-2],
    reoffer_packet(bytes(range(32))).hex() + "00",
    "a5" + reoffer_packet(bytes(range(32))).hex()[2:],
    "a44b5102" + bytes(range(32)).hex(),
    "a4414101" + bytes(range(32)).hex(),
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
    "reofferHex": "a44b5101000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f",
    "reofferParse": ["000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", None, None, None, None, None],
    "reofferServes": [True, False, False, False, False, False, False],
    "reofferBudget": [[True, False, True], [True] * 8 + [False], [True] * 8 + [True]],
    "shownBytes": [200_000_000, 500_000_000, 1_536_000_000, 2_000_000_000, 12_345],
    "verdicts.group": ["empty", "v1", "v1", "v2", "v2", "v2", "v2", "v2", "v2", "tooLarge"],
    "chunks": [1, 1, 2, 5_676, 58_116],
    "etaWords": [["lessThanMinute"], ["lessThanMinute"], ["lessThanMinute"], ["minutes", 1], ["minutes", 1],
                 ["minutes", 2], ["minutes", 59], ["hoursMinutes", 1, 0], ["hoursMinutes", 1, 0],
                 ["hoursMinutes", 1, 0], ["hoursMinutes", 1, 30], ["hoursMinutes", 23, 59], ["moreThanDay"],
                 ["moreThanDay"]],
    "percent": [0, 1, 99, 99, 100, 99, 0],
    "notice": [False, False, False, True, True],
    "nack.first": [True] * 24 + [False],
    "beginLength": 6 + 2 + 32 + 4 + 255 + 8 + 4 + 4 + 32 + 8,
    "autoDownload": ["auto", "tap", "tap", "tap", "auto", "tap", "auto", "tap", "auto", "tap", "auto", "tap", "tap",
                     "refuse", "refuse", "auto", "tap", "auto", "auto", "tap", "auto", "tap"],
    "fileKind": ["photo"] * 7 + ["video"] * 7 + ["file"] * 6,
    "fileBox.video": [16, 9],
    "stoppedNote": ["byYou", "byYou", "appClosed", "appClosed", "senderOffline", "silence"],
    "longSend.ask": [False, True, True, True, True, True, True, False, True],
    "longSend.seconds": [954, 954, 5_723, 32_768, 36_864, 4_096, 122_880, 8_584, 4_960],
    "longSend.words": [["minutes", 16], ["minutes", 16], ["hoursMinutes", 1, 35], ["hoursMinutes", 9, 6],
                       ["hoursMinutes", 10, 14], ["hoursMinutes", 1, 8], ["moreThanDay"], ["hoursMinutes", 2, 23],
                       ["hoursMinutes", 1, 23]],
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
    same("nack.first", v["nack"][0]["expect"], HAND["nack.first"])
    same("beginLength", v["beginV2"]["expectLength"], HAND["beginLength"])
    same("autoDownload", [c["expect"] for c in v["autoDownload"]], HAND["autoDownload"])
    same("longSend.ask", [c["expect"]["ask"] for c in v["longSend"]], HAND["longSend.ask"])
    same("longSend.seconds", [c["expect"]["seconds"] for c in v["longSend"]], HAND["longSend.seconds"])
    same("longSend.words", [c["expect"]["words"] for c in v["longSend"]], HAND["longSend.words"])
    same("reofferPacket", v["reofferPacket"]["expectHex"], HAND["reofferHex"])
    same("reofferParse", [c["expect"] for c in v["reofferParse"]], HAND["reofferParse"])
    same("reofferServes", [c["expect"] for c in v["reofferServes"]], HAND["reofferServes"])
    same("reofferBudget", [c["expect"] for c in v["reofferBudget"]], HAND["reofferBudget"])
    same("fileKind", [c["expect"]["kind"] for c in v["fileKind"]], HAND["fileKind"])
    same("fileBox.video", v["fileKind"][7]["expect"]["box"], HAND["fileBox.video"])
    same("stoppedNote", [c["expect"] for c in v["stoppedNote"]], HAND["stoppedNote"])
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
