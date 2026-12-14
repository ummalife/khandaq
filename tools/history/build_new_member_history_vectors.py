#!/usr/bin/env python3
"""The shared test vectors of the history for new members (inbox #137): the rules of
docs/DESIGN-history-new-members.md as a reference implementation, the cases, and
new_member_history_vectors.json, which the tests of the clients read.

    python3 -I build_new_member_history_vectors.py [--check] [FILE]
        FILE: new_member_history_vectors.json next to this script
"""
import hashlib
import json
import struct
import sys
from pathlib import Path

# KHANDAQ (14.12.2026): a voice note by the one rule of its name on every client (design/DESIGN.md "Files, voice and
# calls on the phone"), whose reference is tools/video-messages.
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "video-messages"))
from video_messages import is_voice_note_name  # noqa: E402

MAGIC = bytes.fromhex("667788113435")
VERSION = 0x02
PKT_REQUEST = 0x60
PKT_ANSWER = 0x61
PKT_PREVIEW = 0x62
PKT_VOICE = 0x63
PKT_PART = 0x64
PKT_END = 0x65
PKT_SETTING = 0x66

WINDOW_SECONDS = 604_800
MOST_ROWS = 500
SERVE_BYTES = 8_388_608
WHOLE_FILE_MAX = 36_701
PREVIEW_MAX = 36_701
PREVIEW_SIDE_MAX = 320
VOICE_MAX = 1_048_576
CHUNK_PAYLOAD = 36_952
CLOCK_SLACK_SECONDS = 300
ANSWER_WAIT_SECONDS = 8
STALL_SECONDS = 30
SERVES_PER_ATTEMPT = 3
PROBES_PER_ATTEMPT = 8
ATTEMPT_HOURS = 24
SERVES_PER_HOUR = 4
SERVES_PER_DAY = 24
BATTERY_MIN_PERCENT = 30
NAME_BYTES = 25
FILENAME_BYTES = 255
VOICE_SUFFIX = ".file.m4a"
PHOTO_EXTENSIONS = ("jpg", "jpeg", "png", "gif", "heic", "heif", "webp")
COMMUNITY = "CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F"

SIZES = {"request": 32, "answer": 27, "preview": 376, "voice": 402, "part": 46, "end": 23, "setting": 9}
VERDICTS = ("serving", "hidden", "unknown", "busy", "nothing")
STATUSES = ("complete", "stopped")

NOW = 1_764_806_400  # 04.12.2025 00:00 UTC, a fixed time for every case
HOUR = 3_600
DAY = 86_400


def key(number):
    return ("%02X" % number) * 32


def head(packet_id):
    return MAGIC + bytes((VERSION, packet_id))


def fixed(text, size):
    raw = text.encode("utf-8")[:size]
    return raw + b"\0" * (size - len(raw))


def unfixed(raw):
    end = raw.find(b"\0")
    return raw if end < 0 else raw[:end]


# ---- packets (section 4) ----

def build(kind, f):
    if kind == "request":
        return head(PKT_REQUEST) + struct.pack(">IQQHH", f["session"], f["since"], f["until"], f["most"], f["flags"])
    if kind == "answer":
        return head(PKT_ANSWER) + struct.pack(">IBQHI", f["session"], VERDICTS.index(f["verdict"]), f["coverFrom"],
                                             f["rows"], f["bytes"])
    if kind == "preview":
        return (head(PKT_PREVIEW) + struct.pack(">I", f["session"]) + bytes.fromhex(f["msgId"])
                + bytes.fromhex(f["author"]) + struct.pack(">Q", f["ts"]) + fixed(f["name"], NAME_BYTES)
                + fixed(f["filename"], FILENAME_BYTES) + struct.pack(">QHH", f["size"], f["width"], f["height"])
                + bytes.fromhex(f["jpeg"]))
    if kind == "voice":
        return (head(PKT_VOICE) + struct.pack(">I", f["session"]) + bytes.fromhex(f["msgId"])
                + bytes.fromhex(f["author"]) + struct.pack(">Q", f["ts"]) + fixed(f["name"], NAME_BYTES)
                + fixed(f["filename"], FILENAME_BYTES) + struct.pack(">IH", f["size"], f["chunks"])
                + bytes.fromhex(f["sha256"]))
    if kind == "part":
        return (head(PKT_PART) + struct.pack(">I", f["session"]) + bytes.fromhex(f["msgId"])
                + struct.pack(">H", f["index"]) + bytes.fromhex(f["payload"]))
    if kind == "end":
        return head(PKT_END) + struct.pack(">IBHQ", f["session"], STATUSES.index(f["status"]), f["rows"], f["newest"])
    if kind == "setting":
        return head(PKT_SETTING) + bytes((1 if f["value"] == "visible" else 0,))
    raise ValueError(kind)


def is_photo(filename):
    dot = filename.rfind(".")
    return dot > 0 and filename[dot + 1:].lower() in PHOTO_EXTENSIONS


def read(kind, data):
    """The fields of a packet as a receiver takes them, or None when it drops the packet (rules 25 and 26)."""
    ids = {"request": PKT_REQUEST, "answer": PKT_ANSWER, "preview": PKT_PREVIEW, "voice": PKT_VOICE,
           "part": PKT_PART, "end": PKT_END, "setting": PKT_SETTING}
    if len(data) < 8 or data[:6] != MAGIC or data[6] != VERSION or data[7] != ids[kind]:
        return None
    size = SIZES[kind]
    if kind == "request":
        if len(data) != size:
            return None
        session, since, until, most, flags = struct.unpack(">IQQHH", data[8:])
        if session == 0 or most == 0:
            return None
        return {"session": session, "since": since, "until": until, "most": min(most, MOST_ROWS), "flags": flags}
    if kind == "answer":
        if len(data) != size:
            return None
        session, verdict, cover_from, rows, total = struct.unpack(">IBQHI", data[8:])
        if verdict >= len(VERDICTS):
            return None
        return {"session": session, "verdict": VERDICTS[verdict], "coverFrom": cover_from, "rows": rows,
                "bytes": total}
    if kind == "preview":
        if not size + 1 <= len(data) <= size + PREVIEW_MAX:
            return None
        session, = struct.unpack(">I", data[8:12])
        filename = unfixed(data[109:364]).decode("utf-8", "replace")
        picture, width, height = struct.unpack(">QHH", data[364:376])
        jpeg = data[376:]
        if (jpeg[:3] != b"\xff\xd8\xff" or not 1 <= width <= PREVIEW_SIDE_MAX
                or not 1 <= height <= PREVIEW_SIDE_MAX or not is_photo(filename)):
            return None
        return {"session": session, "msgId": data[12:44].hex().upper(), "author": data[44:76].hex().upper(),
                "ts": struct.unpack(">Q", data[76:84])[0], "name": unfixed(data[84:109]).decode("utf-8", "replace"),
                "filename": filename, "size": picture, "width": width, "height": height, "jpegBytes": len(jpeg)}
    if kind == "voice":
        if len(data) != size:
            return None
        session, = struct.unpack(">I", data[8:12])
        filename = unfixed(data[109:364]).decode("utf-8", "replace")
        voice, chunks = struct.unpack(">IH", data[364:370])
        if (not 1 <= voice <= VOICE_MAX or chunks != -(-voice // CHUNK_PAYLOAD)
                or not is_voice_note_name(filename)):
            return None
        return {"session": session, "msgId": data[12:44].hex().upper(), "author": data[44:76].hex().upper(),
                "ts": struct.unpack(">Q", data[76:84])[0], "name": unfixed(data[84:109]).decode("utf-8", "replace"),
                "filename": filename, "size": voice, "chunks": chunks, "sha256": data[370:402].hex().upper()}
    if kind == "part":
        if not size + 1 <= len(data) <= size + CHUNK_PAYLOAD:
            return None
        session, = struct.unpack(">I", data[8:12])
        return {"session": session, "msgId": data[12:44].hex().upper(),
                "index": struct.unpack(">H", data[44:46])[0], "payloadBytes": len(data) - size}
    if kind == "end":
        if len(data) != size:
            return None
        session, status, rows, newest = struct.unpack(">IBHQ", data[8:])
        if status >= len(STATUSES):
            return None
        return {"session": session, "status": STATUSES[status], "rows": rows, "newest": newest}
    if kind == "setting":
        if len(data) != size or data[8] > 1:
            return None
        return {"value": "visible" if data[8] == 1 else "hidden"}
    raise ValueError(kind)


# ---- the setting (section 1) ----

def setting_after(chat_id, role, data, held):
    """What a member holds after a packet from a peer of that role (rules 4 and 6)."""
    if chat_id.upper() == COMMUNITY:
        return "visible"
    if role != "founder":
        return held
    fields = read("setting", data)
    return held if fields is None else fields["value"]


# ---- the candidates (rule 15) ----

def candidates(peers, asked):
    asked = {k.upper() for k in asked}
    keep = [p["key"].upper() for p in peers
            if p["online"] and not p["own"] and p["role"] != "observer" and p["key"].upper() not in asked]
    return sorted(keep, key=bytes.fromhex)


# ---- what a server sends (rules 9 to 12) ----

def form_of(row):
    if row["kind"] == "text":
        return "text", row["bytes"]
    if row["bytes"] <= WHOLE_FILE_MAX:
        return "whole", row["bytes"]
    if is_voice_note_name(row["filename"]):
        return ("voice", row["bytes"]) if row["bytes"] <= VOICE_MAX else (None, 0)
    if is_photo(row["filename"]) and row.get("preview") is not None and row["preview"] <= PREVIEW_MAX:
        return "preview", row["preview"]
    return None, 0


def select(rows, request, now):
    low = max(request["since"], now - WINDOW_SECONDS)
    high = request["until"] if request["until"] else now + CLOCK_SLACK_SECONDS
    most = min(request["most"], MOST_ROWS)
    eligible = []
    for seq, row in enumerate(rows):
        if (not row["firstHand"] or row["private"] or row["deleted"] or row["pending"]
                or row["author"] == "-1" or not low <= row["ts"] < high):
            continue
        form, size = form_of(row)
        if form is not None:
            eligible.append((row["ts"], seq, row["id"], form, size))
    newest_first = sorted(eligible, reverse=True)[:most]
    kept, total = [], 0
    for _ts, _seq, ident, form, size in newest_first:
        if total + size > SERVE_BYTES:
            if form == "text":
                break
            continue
        total += size
        kept.append({"id": ident, "form": form, "bytes": size})
    kept.reverse()
    return {"send": kept, "rows": len(kept), "bytes": total}


# ---- the server's verdict (rules 17 and 22) ----

def verdict(state):
    if state["setting"] == "hidden":
        return "hidden"
    if state["setting"] == "unknown":
        return "unknown"
    phone_low = state["phone"] and not state["charging"] and (
        state["battery"] < BATTERY_MIN_PERCENT or state["saver"])
    if (state["servingNow"] or state["lastHour"] >= SERVES_PER_HOUR or state["lastDay"] >= SERVES_PER_DAY
            or state["servedAskerToday"] or phone_low):
        return "busy"
    if state["rowsInWindow"] == 0:
        return "nothing"
    return "serving"


# ---- the new member's side (rules 19 and 27) ----

def accept(case):
    """Whether a row is taken under the session's window, dropped, or left to today's rules."""
    if not case["sessionOpen"] or not case["fromServer"]:
        return "today"
    if case["since"] - CLOCK_SLACK_SECONDS <= case["ts"] <= case["now"] + CLOCK_SLACK_SECONDS:
        return "session"
    return "drop"


def next_request(case):
    request = case["request"]
    if case["servesDone"] >= SERVES_PER_ATTEMPT or case["probesDone"] >= PROBES_PER_ATTEMPT:
        return None
    left = request["most"] - case["got"]
    if case["status"] in ("stopped", "cut"):
        if case["got"] == 0:
            return dict(request)
        if left <= 0:
            return None
        return {"since": case["newest"], "until": request["until"], "most": left}
    if case["answerRows"] >= request["most"] or case["coverFrom"] <= request["since"] or left <= 0:
        return None
    return {"since": request["since"], "until": case["coverFrom"], "most": left}


# ---- the cases ----

SESSION = 0x1A2B3C4D
MSG = "A1" * 32
JPEG = "FFD8FFE000104A464946"
SHA = hashlib.sha256(b"voice").hexdigest().upper()


def packet_cases():
    builds = [
        ("request-first", "request", {"session": SESSION, "since": NOW - WINDOW_SECONDS, "until": 0, "most": 500,
                                      "flags": 0}),
        ("request-older-part", "request", {"session": 7, "since": NOW - WINDOW_SECONDS, "until": NOW - 2 * DAY,
                                           "most": 120, "flags": 0}),
        ("answer-serving", "answer", {"session": SESSION, "verdict": "serving", "coverFrom": NOW - 30 * DAY,
                                      "rows": 500, "bytes": 2_345_678}),
        ("answer-hidden", "answer", {"session": SESSION, "verdict": "hidden", "coverFrom": 0, "rows": 0, "bytes": 0}),
        ("answer-nothing", "answer", {"session": SESSION, "verdict": "nothing", "coverFrom": 0, "rows": 0,
                                      "bytes": 0}),
        ("preview", "preview", {"session": SESSION, "msgId": MSG, "author": key(0x33), "ts": NOW - 3 * DAY,
                                "name": "Amina", "filename": "IMG_0042.JPG", "size": 2_400_000, "width": 320,
                                "height": 240, "jpeg": JPEG}),
        ("preview-name-cut", "preview", {"session": SESSION, "msgId": MSG, "author": key(0x33), "ts": NOW - DAY,
                                         "name": "Абдурахман Магомедович", "filename": "photo.webp",
                                         "size": 90_000, "width": 180, "height": 320, "jpeg": JPEG}),
        ("voice", "voice", {"session": SESSION, "msgId": MSG, "author": key(0x44), "ts": NOW - 2 * HOUR,
                            "name": "Isa", "filename": "1764800000123.file.m4a", "size": 100_000, "chunks": 3,
                            "sha256": SHA}),
        ("voice-most", "voice", {"session": SESSION, "msgId": MSG, "author": key(0x44), "ts": NOW - 2 * HOUR,
                                 "name": "Isa", "filename": "a.file.m4a", "size": VOICE_MAX, "chunks": 29,
                                 "sha256": SHA}),
        ("part-first", "part", {"session": SESSION, "msgId": MSG, "index": 0, "payload": "00112233"}),
        ("end-complete", "end", {"session": SESSION, "status": "complete", "rows": 500, "newest": NOW - 60}),
        ("end-stopped", "end", {"session": SESSION, "status": "stopped", "rows": 37, "newest": NOW - 5 * DAY}),
        ("setting-visible", "setting", {"value": "visible"}),
        ("setting-hidden", "setting", {"value": "hidden"}),
    ]
    out = []
    for ident, kind, fields in builds:
        data = build(kind, fields)
        out.append({"id": ident, "kind": kind, "fields": fields, "hex": data.hex().upper(),
                    "read": read(kind, data)})
    return out


def drop_cases():
    request = build("request", {"session": SESSION, "since": NOW - DAY, "until": 0, "most": 500, "flags": 0})
    preview = {"session": SESSION, "msgId": MSG, "author": key(0x33), "ts": NOW, "name": "A", "filename": "a.jpg",
               "size": 50_000, "width": 320, "height": 200, "jpeg": JPEG}
    voice = {"session": SESSION, "msgId": MSG, "author": key(0x44), "ts": NOW, "name": "A",
             "filename": "a.file.m4a", "size": 100_000, "chunks": 3, "sha256": SHA}

    def with_(base, **change):
        fields = dict(base)
        fields.update(change)
        return fields

    raw = [
        ("request-session-zero", "request",
         build("request", {"session": 0, "since": NOW, "until": 0, "most": 5, "flags": 0})),
        ("request-most-zero", "request",
         build("request", {"session": 1, "since": NOW, "until": 0, "most": 0, "flags": 0})),
        ("request-most-over-taken-as-500", "request",
         build("request", {"session": 1, "since": NOW, "until": 0, "most": 900, "flags": 3})),
        ("request-short", "request", request[:-1]),
        ("request-long", "request", request + b"\0"),
        ("request-version-1", "request", request[:6] + b"\x01" + request[7:]),
        ("answer-verdict-5", "answer", build("answer", {"session": 1, "verdict": "nothing", "coverFrom": 0, "rows": 0,
                                                       "bytes": 0})[:12] + b"\x05" + b"\0" * 14),
        ("preview-not-jpeg", "preview", build("preview", with_(preview, jpeg="89504E470D0A1A0A"))),
        ("preview-too-wide", "preview", build("preview", with_(preview, width=321))),
        ("preview-zero-side", "preview", build("preview", with_(preview, height=0))),
        ("preview-not-a-picture", "preview", build("preview", with_(preview, filename="a.pdf"))),
        ("preview-no-jpeg", "preview", build("preview", with_(preview, jpeg=""))),
        ("preview-too-big", "preview", build("preview", with_(preview, jpeg="FFD8FF" + "00" * (PREVIEW_MAX - 2)))),
        ("voice-over-1mib", "voice", build("voice", with_(voice, size=VOICE_MAX + 1, chunks=29))),
        ("voice-chunks-wrong", "voice", build("voice", with_(voice, chunks=4))),
        ("voice-not-a-voice-note", "voice", build("voice", with_(voice, filename="a.m4a"))),
        ("part-empty", "part", build("part", {"session": 1, "msgId": MSG, "index": 0, "payload": ""})),
        ("part-too-big", "part",
         build("part", {"session": 1, "msgId": MSG, "index": 0, "payload": "00" * (CHUNK_PAYLOAD + 1)})),
        ("end-status-2", "end", build("end", {"session": 1, "status": "stopped", "rows": 0, "newest": 0})[:12]
         + b"\x02" + b"\0" * 10),
        ("setting-value-2", "setting", head(PKT_SETTING) + b"\x02"),
        ("setting-long", "setting", head(PKT_SETTING) + b"\x01\x00"),
        ("setting-version-1", "setting", MAGIC + b"\x01\x66\x01"),
    ]
    out = []
    for ident, kind, data in raw:
        result = read(kind, data)
        entry = {"id": ident, "kind": kind, "hex": data.hex().upper(), "read": result}
        if kind in ("preview", "part") and len(data) > 600:
            # The long payloads are given by their length: hex of the first 600 bytes, then a run of zero bytes.
            entry["hex"] = data[:600].hex().upper()
            entry["zeroBytesAfter"] = len(data) - 600
            assert data[600:] == b"\0" * (len(data) - 600)
        out.append(entry)
    return out


def setting_cases():
    group = key(0x5A)
    visible = build("setting", {"value": "visible"})
    hidden = build("setting", {"value": "hidden"})
    raw = [
        ("founder-visible", group, "founder", visible, "unknown"),
        ("founder-hidden-over-visible", group, "founder", hidden, "visible"),
        ("moderator-ignored", group, "moderator", visible, "unknown"),
        ("member-ignored", group, "user", hidden, "visible"),
        ("observer-ignored", group, "observer", visible, "hidden"),
        ("founder-bad-value-ignored", group, "founder", head(PKT_SETTING) + b"\x07", "visible"),
        ("community-always-visible", COMMUNITY, "founder", hidden, "visible"),
        ("community-without-packet", COMMUNITY.lower(), "user", b"", "unknown"),
    ]
    return [{"id": ident, "chatId": chat, "role": role, "hex": data.hex().upper(), "held": held,
             "expect": setting_after(chat, role, data, held)} for ident, chat, role, data, held in raw]


def candidate_cases():
    def peer(number, role="user", online=True, own=False):
        return {"key": key(number), "role": role, "online": online, "own": own}

    raw = [
        ("lowest-first", [peer(0x90), peer(0x10), peer(0x4F)], []),
        ("no-observer-no-offline-no-own", [peer(0x01, "observer"), peer(0x02, online=False), peer(0x03, own=True),
                                          peer(0x05), peer(0x04, "founder")], []),
        ("asked-left-out", [peer(0x10), peer(0x20), peer(0x30)], [key(0x10)]),
        ("byte-order-not-text-order", [{"key": "0A" * 32, "role": "user", "online": True, "own": False},
                                       {"key": "09" + "FF" * 31, "role": "user", "online": True, "own": False}], []),
        ("lower-case-key", [{"key": ("%02x" % 0xC1) * 32, "role": "moderator", "online": True, "own": False},
                            peer(0xC2)], []),
        ("nobody", [peer(0x01, "observer"), peer(0x02, online=False)], []),
    ]
    return [{"id": ident, "peers": peers, "asked": asked, "expect": candidates(peers, asked)}
            for ident, peers, asked in raw]


def row(ident, ts, kind="text", size=40, filename="", preview=None, first_hand=True, private=False, deleted=False,
        pending=False, author=None):
    return {"id": ident, "ts": ts, "kind": kind, "bytes": size, "filename": filename, "preview": preview,
            "firstHand": first_hand, "private": private, "deleted": deleted, "pending": pending,
            "author": author if author is not None else key(0x33)}


def select_cases():
    full = {"since": NOW - WINDOW_SECONDS, "until": 0, "most": 500}
    many = [row("t%03d" % n, NOW - 6 * DAY + n * 60) for n in range(520)]
    some = many[:120]
    kinds = [
        row("text", NOW - 6 * DAY),
        row("small-file", NOW - 5 * DAY, "file", 36_701, "notes.pdf"),
        row("big-file", NOW - 5 * DAY + 1, "file", 36_702, "notes.pdf"),
        row("voice", NOW - 4 * DAY, "file", 400_000, "1.file.m4a"),
        row("voice-too-big", NOW - 4 * DAY + 1, "file", VOICE_MAX + 1, "2.file.m4a"),
        row("voice-small", NOW - 4 * DAY + 2, "file", 20_000, "3.file.m4a"),
        row("picture", NOW - 3 * DAY, "file", 2_000_000, "a.HEIC", preview=30_000),
        row("picture-no-preview", NOW - 3 * DAY + 1, "file", 2_000_000, "b.png", preview=None),
        row("picture-preview-too-big", NOW - 3 * DAY + 2, "file", 2_000_000, "c.jpg", preview=36_702),
        row("small-picture", NOW - 3 * DAY + 3, "file", 30_000, "d.jpg", preview=None),
        row("video", NOW - 2 * DAY, "file", 5_000_000, "v.mp4"),
    ]
    never = [
        row("synced", NOW - DAY, first_hand=False),
        row("private", NOW - DAY + 1, private=True),
        row("deleted", NOW - DAY + 2, deleted=True),
        row("pending", NOW - DAY + 3, pending=True),
        row("no-author", NOW - DAY + 4, author="-1"),
        row("too-old", NOW - WINDOW_SECONDS - 1),
        row("oldest-in", NOW - WINDOW_SECONDS),
        row("future-in", NOW + 299),
        row("future-out", NOW + 300),
    ]
    heavy = [row("voice-%d" % n, NOW - 3 * DAY + n * 60, "file", VOICE_MAX, "%d.file.m4a" % n) for n in range(9)]
    heavy.append(row("text-last", NOW - DAY))
    text_wall = [row("small", NOW - 3 * DAY), row("wall", NOW - 2 * DAY, size=8_000_000),
                 row("big", NOW - DAY, size=500_000), row("voice-after", NOW - DAY + 1, "file", 100_000, "x.file.m4a")]
    same_time = [row("first-stored", NOW - DAY), row("second-stored", NOW - DAY), row("earlier", NOW - DAY - 1)]
    raw = [
        ("newest-500-of-520-most-700-taken-as-500", many,
         {"since": NOW - WINDOW_SECONDS, "until": 0, "most": 700}),
        ("kinds", kinds, full),
        ("never-served-and-edges", never, full),
        ("eight-mib-skips-files", heavy, full),
        ("a-text-past-eight-mib-ends-the-walk", text_wall, full),
        ("same-time-stored-order", same_time, full),
        ("older-part", some, {"since": NOW - WINDOW_SECONDS, "until": NOW - 6 * DAY + 100 * 60, "most": 30}),
        ("since-clamped-to-7-days", never, {"since": 0, "until": 0, "most": 500}),
    ]
    return [{"id": ident, "now": NOW, "rows": rows, "request": request, "expect": select(rows, request, NOW)}
            for ident, rows, request in raw]


def verdict_cases():
    base = {"setting": "visible", "servingNow": False, "lastHour": 0, "lastDay": 0, "servedAskerToday": False,
            "phone": True, "charging": False, "battery": 80, "saver": False, "rowsInWindow": 12}

    def state(**change):
        value = dict(base)
        value.update(change)
        return value

    raw = [
        ("serving", state()),
        ("hidden", state(setting="hidden")),
        ("unknown", state(setting="unknown")),
        ("hidden-before-busy", state(setting="hidden", servingNow=True)),
        ("serving-another", state(servingNow=True)),
        ("four-this-hour", state(lastHour=4)),
        ("three-this-hour", state(lastHour=3)),
        ("twenty-four-today", state(lastDay=24)),
        ("same-member-today", state(servedAskerToday=True)),
        ("battery-29", state(battery=29)),
        ("battery-30", state(battery=30)),
        ("battery-low-charging", state(battery=5, charging=True)),
        ("saver-on", state(saver=True)),
        ("saver-on-charging", state(saver=True, charging=True)),
        ("desktop-battery-ignored", state(phone=False, battery=5, saver=True)),
        ("nothing", state(rowsInWindow=0)),
        ("busy-before-nothing", state(rowsInWindow=0, lastHour=4)),
    ]
    return [{"id": ident, "state": value, "expect": verdict(value)} for ident, value in raw]


def accept_cases():
    since = NOW - WINDOW_SECONDS
    raw = [
        ("oldest-with-slack", since - 300, True, True),
        ("older-than-slack", since - 301, True, True),
        ("three-days", NOW - 3 * DAY, True, True),
        ("future-with-slack", NOW + 300, True, True),
        ("future-past-slack", NOW + 301, True, True),
        ("another-peer", NOW - 3 * DAY, False, True),
        ("session-over", NOW - 3 * DAY, True, False),
    ]
    out = []
    for ident, ts, from_server, open_ in raw:
        case = {"since": since, "now": NOW, "ts": ts, "fromServer": from_server, "sessionOpen": open_}
        case["expect"] = accept(case)
        out.append(dict(case, id=ident))
    return out


def next_cases():
    first = {"since": NOW - WINDOW_SECONDS, "until": 0, "most": 500}

    def case(ident, status, got=0, newest=0, answer_rows=0, cover_from=0, serves=1, probes=1, request=first):
        value = {"request": request, "status": status, "got": got, "newest": newest, "answerRows": answer_rows,
                 "coverFrom": cover_from, "servesDone": serves, "probesDone": probes}
        value["expect"] = next_request(value)
        value["id"] = ident
        return value

    return [
        case("complete-500", "complete", got=500, newest=NOW - 60, answer_rows=500, cover_from=NOW - 2 * DAY),
        case("complete-covers-all", "complete", got=80, newest=NOW - 60, answer_rows=80,
             cover_from=NOW - 30 * DAY),
        case("complete-joined-later", "complete", got=80, newest=NOW - 60, answer_rows=80,
             cover_from=NOW - 2 * DAY),
        case("complete-cover-equals-since", "complete", got=80, answer_rows=80, cover_from=NOW - WINDOW_SECONDS),
        case("complete-some-dropped-here", "complete", got=70, answer_rows=80, cover_from=NOW - 2 * DAY),
        case("cut-after-rows", "cut", got=120, newest=NOW - 4 * DAY),
        case("stopped-after-rows", "stopped", got=499, newest=NOW - HOUR),
        case("cut-before-rows", "cut"),
        case("cut-all-there", "cut", got=500, newest=NOW - 60),
        case("third-serve-was-the-last", "cut", got=10, newest=NOW - 4 * DAY, serves=3),
        case("eighth-ask-was-the-last", "cut", probes=8),
        case("older-part-after-older-part", "complete", got=30, answer_rows=30, cover_from=NOW - 5 * DAY,
             serves=2, probes=4, request={"since": NOW - WINDOW_SECONDS, "until": NOW - 2 * DAY, "most": 420}),
    ]


def vectors():
    return {
        "rule": "docs/DESIGN-history-new-members.md",
        "constants": {
            "windowSeconds": WINDOW_SECONDS, "mostRows": MOST_ROWS, "serveBytes": SERVE_BYTES,
            "wholeFileMax": WHOLE_FILE_MAX, "previewMax": PREVIEW_MAX, "previewSideMax": PREVIEW_SIDE_MAX,
            "voiceMax": VOICE_MAX, "chunkPayload": CHUNK_PAYLOAD, "clockSlackSeconds": CLOCK_SLACK_SECONDS,
            "answerWaitSeconds": ANSWER_WAIT_SECONDS, "stallSeconds": STALL_SECONDS,
            "servesPerAttempt": SERVES_PER_ATTEMPT, "probesPerAttempt": PROBES_PER_ATTEMPT,
            "attemptHours": ATTEMPT_HOURS, "servesPerHour": SERVES_PER_HOUR, "servesPerDay": SERVES_PER_DAY,
            "batteryMinPercent": BATTERY_MIN_PERCENT, "voiceSuffix": VOICE_SUFFIX,
            "photoExtensions": list(PHOTO_EXTENSIONS), "communityChatId": COMMUNITY, "packetSizes": SIZES,
        },
        "packets": packet_cases(),
        "drops": drop_cases(),
        "setting": setting_cases(),
        "candidates": candidate_cases(),
        "select": select_cases(),
        "verdict": verdict_cases(),
        "accept": accept_cases(),
        "next": next_cases(),
    }


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("new_member_history_vectors.json"))]
    text = json.dumps(vectors(), ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_new_member_history_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
