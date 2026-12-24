#!/usr/bin/env python3
"""The shared cases of section 12 of docs/DESIGN-group-topics.md (inbox #126, GRP-16): the topics inside a group, as
a reference implementation, the cases, and topic_vectors.json, which the tests of the clients read.

    python3 -I build_topic_vectors.py [--check | --self-test] [FILE]     FILE: topic_vectors.json next to it

"blocks" are texts that open with the block of a topic, written and read (12.2); "events" the text of an event, its
sentence written and its block read (12.3), and the record of what it sets when EVENT_AUTHOR (constants
"eventAuthor") wrote it (12.5); "fileIds" the 32 bytes of a file, as a client of section 12 reads them and
as a client of today does (12.4); "packets" each `02 71` built from its fields and read back, and "reads" the packets
that a receiver drops by their bytes alone (12.6); "take" whether an event or a packet is taken, by the role of whoever
sent or wrote it and by its time (12.3 and 12.6); "merge" what is held after the same records come in two orders, at
equal times too (12.5); "writeAt" the time a writer sets (12.5); "digest" the count and the digest of what is held
(12.6); "limits" what goes past 100 (12.5); "join", "ask", "answer" and "rate" how the list travels (12.7); "where" the
topic that a message stands in (12.8); "placed" where each row of a group stands as the rows are stored one after
another, a caption, a line and a reply by the rules of the chat (12.8); "rows" the list on the screen (12.9); "oldView"
what a client of today shows of a message of a topic (12.11); "push" the fields of a preview and the topic its receiver
names (12.10).

A case of "placed" is a "log" of rows of one group, as those of tools/replies are, stored in its order: each has its
"row", its "kind" (photo or text), its "author" ("A" or "B"), whether that author is "confirmed", "history" when it came
by the history of the group, "via", the member that relayed such a row ("Z" or "W"), where the client keeps it, and its
date "ms" from the start of the case. A photo has its "fileId", in hex, and its part of an "album" when it is an item of
one; a text its "words", the topic of its "block" (null for none), "forwarded" when its words open with the line of a
forward (tools/forwards), "private" when it is to one member, and the "head" of a reply: the "author" whose key the tail
of the head is of (null for none), the "ms" and the "words" it quotes. A row has "before" when this device stored it
before it knew the topics: it stands in General, whatever it carries, and nothing moves it (rule 34). "standsIn" is
where each row stands once it is stored: a topic, "general" or "none". The caption is the text the chat draws as the
caption of a picture or an album (tools/replies "shownBy", DESIGN-ngc-signed-history-sync.md section 13 rule 6), the
line the text it draws over a forwarded file (tools/forwards, "relayed" for the rows of the history), and the message a
reply quotes the one its head finds among the rows stored before it (tools/replies "target"), which is never private nor
of an author nobody confirmed. The chat of a group stands its rows where they came (docs/MESSAGE-TIME-AND-EDITS.md
2.4.4, rule 5), so a log is in that order whatever the "ms" of its rows say: the caption of a picture alone is the text
stored right after it, never a text stored before it, whatever its time (rule 33).

A record is written as the bytes of a topic in a `02 71` after its flags: `id | openedAt | opener | namedAt | icon
length | icon | title length | title | stateAt | closed`, a part not known as zeros (12.6). Topic ids are written in
lowercase hex, as a text carries them; packets, file ids, records and keys in uppercase hex.

Every random byte is fixed: SHA-256 over SEED, a bar, the name of what it is for, a bar and a counter. A "limits",
"answer" or "rows" case writes its many topics as a rule ("fill"), which the tests make again: topic i, from 1 to
count, has the id made of the two bytes of i (big-endian) four times, was opened by FILL_OPENER (constants
"fillOpener") at openedFrom + i and named "T" and i at that time, with no icon, and is open since then.

What a case comes to is written by hand (BY_HAND) and must be what the reference says. --self-test makes the
reference wrong in each of the ways of MUTANTS, one at a time, and passes only when every one of them makes the
vectors disagree with BY_HAND or with the file, so that --check catches each.
"""
import base64
import hashlib
import json
import re
import struct
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "replies"))
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "forwards"))
import build_forward_vectors as forwards  # noqa: E402
import build_reply_vectors as replies  # noqa: E402

RULE = "docs/DESIGN-group-topics.md"
SEED = b"KQ topics vectors 1"
NOW = 1_798_106_400  # 24.12.2026 10:00 UTC, the time of every case

BLOCK_PREFIX = "[KQ|t|"
BLOCK_BYTES = 24
EVENT_PREFIX = "[KQ|tc|"
FOOTER = "[KQ/end]"
OPS = ("new", "edit", "close", "open")
NAMING_OPS = ("new", "edit")
HEX_DIGITS = "0123456789abcdef"
B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
ICON_ASCII = "#*0123456789"
TITLE_MAX_BYTES = 128
ICON_MAX_BYTES = 64
AT_MAX_DIGITS = 20
CLOCK_SLACK_SECONDS = 300
LIMIT_TOPICS = 100
UNKNOWN_OPENED = 1 << 64

MAGIC = bytes.fromhex("667788113435")
VERSION = 0x02
PKT_TOPICS = 0x71
KIND_STATE, KIND_ASK, KIND_TOPIC = 0x01, 0x02, 0x03
PACKET_KINDS = {KIND_STATE: "state", KIND_ASK: "ask", KIND_TOPIC: "topic"}
STATE_SIZE = 43
TOPIC_FIXED_SIZE = 77
OFFSET_ICON_LENGTH = 66
FLAG_LAST = 0x01
DIGEST_LABEL = b"KQ topics 1"

JOIN_DELAY_SECONDS = 5
JOIN_JITTER_SECONDS = 6
ASK_WAIT_SECONDS = 10
ASKS_PER_JOIN = 3
ANSWER_PEER_SECONDS = 60
ANSWERS_PER_MINUTE = 10

TAG_TOPIC = bytes.fromhex("4B515401")
TAG_ALBUM = bytes.fromhex("4B514101")
TAG_FORWARD = bytes.fromhex("4B514601")
TAG_CIRCLE = bytes.fromhex("4B515601")
ALBUM_TOPIC_BIT, ALBUM_TOPIC_AT = 0x04, 16
FORWARD_TOPIC_BIT, FORWARD_TOPIC_AT = 0x01, 14
CIRCLE_TOPIC_BIT, CIRCLE_TOPIC_AT = 0x02, 20

PREVIEW_MAX_BYTES = 900
PREVIEW_TITLE_CHARS = 48
PREVIEW_BODY_CHARS = 140
PUSH_TS = 1_763_571_600  # the `ts` of the vectors of docs/PUSH_PREVIEWS.md
DROPPED_WHOLE = ("tt", "fc", "ac")
CUT_IN_ORDER = ("b", "g")

WIRE_LANGUAGES = ("en", "ru", "ar", "zh")
SENTENCES = {
    "en": {"new": "New topic: «%1»", "edit": "Topic renamed: «%1»", "close": "Topic closed: «%1»",
           "open": "Topic reopened: «%1»"},
    "ru": {"new": "Новая тема: «%1»", "edit": "Тема переименована: «%1»", "close": "Тема закрыта: «%1»",
           "open": "Тема снова открыта: «%1»"},
    "ar": {"new": "موضوع جديد: «%1»", "edit": "تمت إعادة تسمية الموضوع: «%1»", "close": "تم إغلاق الموضوع: «%1»",
           "open": "تمت إعادة فتح الموضوع: «%1»"},
    "zh": {"new": "新话题：「%1」", "edit": "话题已重命名：「%1」", "close": "话题已关闭：「%1」",
           "open": "话题已重新开启：「%1」"},
}
UNNAMED = {"en": "Unnamed topic", "ru": "Тема без названия", "ar": "موضوع بلا اسم", "zh": "未命名话题"}
MANAGERS = ("founder", "moderator")


def seeded(name, size):
    """`size` fixed random bytes for `name`."""
    out = b""
    counter = 0
    while len(out) < size:
        out += hashlib.sha256(SEED + b"|" + name.encode("utf-8") + b"|" + str(counter).encode("ascii")).digest()
        counter += 1
    return out[:size]


def key(number):
    """A member's key in the group, made up for a case: 32 bytes of one value."""
    return bytes([number]) * 32


FOUNDER, MOD1, MOD2, MEMBER = key(0x11), key(0x22), key(0x33), key(0x44)
FILL_OPENER = FOUNDER
EVENT_AUTHOR = MOD1
KEY_NAMES = {FOUNDER: "F", MOD1: "M1", MOD2: "M2", MEMBER: "P"}
LESSONS = seeded("topic Lessons", 8)
NEWS = seeded("topic News", 8)
QA = seeded("topic Q&A", 8)
STRAY = seeded("topic stray", 8)
TOPIC_NAMES = {LESSONS: "Lessons", NEWS: "News", QA: "QA", STRAY: "Stray"}
GID = bytes(range(1, 33))
REPLY_HEAD = "[KQ|5|AB12CD34|1798106400000|Amina]\nquoted words\n[KQ/end]\n"
MENTION_BLOCK = "[KQ|m|" + MEMBER.hex().upper() + ":amina][KQ/m]\n"
FORWARD_LINE = "\u21aa Amina\n"
A = "\U0001d49c"  # one character, 4 bytes of UTF-8, as the cut of docs/PUSH_PREVIEWS.md takes it


def hexed(raw):
    return raw.hex().upper()


def fill_id(index):
    return struct.pack(">H", index) * 4


def name_of(topic):
    """A topic id as BY_HAND writes it: its name, T and its index for one of a fill, else its hex."""
    if topic in TOPIC_NAMES:
        return TOPIC_NAMES[topic]
    if topic[:2] * 4 == topic:
        return "T%d" % struct.unpack(">H", topic[:2])[0]
    return topic.hex()


# ---------------------------------------------------------------------------------------------------------------
# The reference: the block (12.2) and the event (12.3).


def write_block(topic, text):
    """The block, its line feed, then the message as it is written today."""
    return BLOCK_PREFIX + topic.hex() + "]\n" + text


def read_block(text):
    """The topic that a text names and the rest of it; or None, why, and the text whole."""
    if not text.startswith(BLOCK_PREFIX):
        return None, "prefix", text
    if len(text) < 23 or text[22] != "]":
        return None, "length", text
    digits = text[6:22]
    if any(character not in HEX_DIGITS for character in digits):
        return None, "hex", text
    if digits == "0" * 16:
        return None, "zero", text
    rest = text[23:]
    if rest.startswith("\n"):
        rest = rest[1:]
    return bytes.fromhex(digits), None, rest


def is_control(code_point):
    """Unicode category Cc: U+0000 to U+001F and U+007F to U+009F."""
    return code_point < 0x20 or 0x7F <= code_point <= 0x9F


def title_ok(raw):
    """A title: 1 to 128 bytes of UTF-8, valid, with no control character."""
    if not 1 <= len(raw) <= TITLE_MAX_BYTES:
        return False
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError:
        return False
    return not any(is_control(ord(character)) for character in text)


def icon_ok(text):
    """An icon as the text holds it: empty, or up to 64 bytes in UTF-8 of code points that are no control and no
    U+FFFD, one of them at least U+0080, and every one below U+0080 one of # * 0 to 9."""
    if text == "":
        return True
    if len(text.encode("utf-8")) > ICON_MAX_BYTES:
        return False
    if any(is_control(ord(character)) or character == "\ufffd" for character in text):
        return False
    if all(ord(character) < 0x80 for character in text):
        return False
    return all(ord(character) >= 0x80 or character in ICON_ASCII for character in text)


def icon_bytes_ok(raw):
    try:
        return icon_ok(raw.decode("utf-8"))
    except UnicodeDecodeError:
        return False


def b64(raw):
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def unb64(text):
    """Unpadded base64url, canonical: what encodes back to the same characters; else None."""
    if any(character not in B64_ALPHABET for character in text) or len(text) % 4 == 1:
        return None
    raw = base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))
    return raw if b64(raw) == text else None


def read_at(text):
    """`at`: 1 to 20 ASCII digits, the first not 0, below 2^64; else None."""
    if not 1 <= len(text) <= AT_MAX_DIGITS or any(character not in "0123456789" for character in text):
        return None
    if text[0] == "0":
        return None
    value = int(text)
    return value if value < 1 << 64 else None


def wire_language(language):
    return language if language in WIRE_LANGUAGES else "en"


def sentence(op, title, language):
    """The line for older clients: the writer's words with the title it holds, every footer taken out."""
    language = wire_language(language)
    name = title.decode("utf-8") if title is not None else UNNAMED[language]
    while FOOTER in name:
        name = name.replace(FOOTER, "")
    return SENTENCES[language][op].replace("%1", name)


def write_event(topic, op, at, icon, title, language, held_title=None):
    """An event: its block, a line feed and its sentence. Close and open carry no icon and no title."""
    naming = op in NAMING_OPS
    block = "[KQ|tc|%s|%s|%d|%s|%s]" % (topic.hex(), op, at, icon if naming else "", b64(title) if naming else "")
    return block + "\n" + sentence(op, title if naming else held_title, language)


def read_event(text):
    """The fields of an event, or None and the first check that fails."""
    if not text.startswith(EVENT_PREFIX):
        return None, "prefix"
    end = text.find("]")
    if end < 0:
        return None, "end"
    fields = text[4:end].split("|")
    if len(fields) != 6:
        return None, "fields"
    ident, op, at_text, icon, title64 = fields[1:]
    if len(ident) != 16 or any(character not in HEX_DIGITS for character in ident) or ident == "0" * 16:
        return None, "id"
    if op not in OPS:
        return None, "op"
    at = read_at(at_text)
    if at is None:
        return None, "at"
    if op in NAMING_OPS:
        if not icon_ok(icon):
            return None, "icon"
        title = unb64(title64)
        if title is None or not title_ok(title):
            return None, "title"
    else:
        if icon != "":
            return None, "icon"
        if title64 != "":
            return None, "title"
        title = None
    return {"topic": bytes.fromhex(ident), "op": op, "at": at, "icon": icon, "title": title}, None


def event_record(fields, author):
    """What an event sets (12.5): new all three parts, edit the name, close and open the state."""
    at, op = fields["at"], fields["op"]
    icon = fields["icon"].encode("utf-8")
    if op == "new":
        return {"opened": (at, author), "named": (at, icon, fields["title"]), "state": (at, False)}
    if op == "edit":
        return {"opened": None, "named": (at, icon, fields["title"]), "state": None}
    return {"opened": None, "named": None, "state": (at, op == "close")}


# ---------------------------------------------------------------------------------------------------------------
# The reference: the ids of files (12.4).


def topic_file_id(topic, random20):
    return TAG_TOPIC + topic + random20


def album_item_id(album, index, count, videos, flags, random16, topic=None):
    tail = bytearray(random16)
    if topic is not None:
        flags |= ALBUM_TOPIC_BIT
        tail[0:8] = topic
    return TAG_ALBUM + album + bytes([index, count, videos, flags]) + bytes(tail)


def forward_file_id(forward, index, random18, topic=None):
    tail = bytearray(random18)
    flags = 0
    if topic is not None:
        flags |= FORWARD_TOPIC_BIT
        tail[0:8] = topic
    return TAG_FORWARD + forward + bytes([index, flags]) + bytes(tail)


def circle_id(length_ms, side, random20, forward=None, topic=None):
    tail = bytearray(random20)
    flags = 0
    if forward is not None:
        flags |= 0x01
        tail[0:8] = forward
    if topic is not None:
        flags |= CIRCLE_TOPIC_BIT
        tail[8:16] = topic
    return TAG_CIRCLE + struct.pack(">IH", length_ms, side) + bytes([flags, 0]) + bytes(tail)


def read_today(raw):
    """A file id as a client of today reads it (DESIGN-media-albums.md 2.1, docs/DESIGN-forward-multi.md 5.1,
    docs/VIDEO-MESSAGES.md section 3)."""
    if raw[:4] == TAG_ALBUM:
        album, index, count, videos, flags = raw[4:12], raw[12], raw[13], raw[14], raw[15]
        if album != bytes(8) and 2 <= count <= 20 and videos <= count and (index < count or index == 0xFF):
            return {"kind": "album", "album": album.hex(), "index": index, "count": count, "videos": videos,
                    "caption": bool(flags & 0x01), "forwarded": bool(flags & 0x02)}
    if raw[:4] == TAG_FORWARD:
        forward, index = raw[4:12], raw[12]
        if forward != bytes(8) and index in (0x00, 0xFF):
            return {"kind": "forward", "forward": forward.hex(), "index": index}
    if raw[:4] == TAG_CIRCLE:
        length_ms, side = struct.unpack(">IH", raw[4:10])
        if 1000 <= length_ms <= 60000 and 1 <= side <= 2160:
            seen = {"kind": "circle", "lengthMs": length_ms, "side": side, "forwarded": bool(raw[10] & 0x01)}
            if seen["forwarded"]:
                seen["forward"] = raw[12:20].hex()
            return seen
    return {"kind": "ordinary"}


def file_topic(raw, chat="group"):
    """The topic that a file id names, as a client of section 12 reads it; None for General and in a person's
    chat."""
    if chat != "group":
        return None
    today = read_today(raw)["kind"]
    topic = None
    if raw[:4] == TAG_TOPIC:
        topic = raw[4:12]
    elif today == "album" and raw[15] & ALBUM_TOPIC_BIT:
        topic = raw[ALBUM_TOPIC_AT:ALBUM_TOPIC_AT + 8]
    elif today == "forward" and raw[13] & FORWARD_TOPIC_BIT:
        topic = raw[FORWARD_TOPIC_AT:FORWARD_TOPIC_AT + 8]
    elif today == "circle" and raw[10] & CIRCLE_TOPIC_BIT:
        topic = raw[CIRCLE_TOPIC_AT:CIRCLE_TOPIC_AT + 8]
    return None if topic is None or topic == bytes(8) else topic


# ---------------------------------------------------------------------------------------------------------------
# The reference: the packet `02 71` (12.6) and what is held (12.5).


def head():
    return MAGIC + bytes([VERSION, PKT_TOPICS])


def build_state(kind, count, digest_bytes):
    return head() + struct.pack(">BH", kind, count) + digest_bytes


def record_bytes(ident, topic):
    opened_at, opener = topic["opened"] or (0, bytes(32))
    named_at, icon, title = topic["named"] or (0, b"", b"")
    state_at, closed = topic["state"] or (0, False)
    return (ident + struct.pack(">Q", opened_at) + opener + struct.pack(">Q", named_at) + bytes([len(icon)]) + icon
            + bytes([len(title)]) + title + struct.pack(">QB", state_at, 1 if closed else 0))


def build_topic(flags, ident, topic):
    return head() + bytes([KIND_TOPIC, flags]) + record_bytes(ident, topic)


def read_record(record):
    """A record whose lengths were checked: its id and parts, or None and why."""
    ident = record[0:8]
    opened_at = struct.unpack(">Q", record[8:16])[0]
    opener = record[16:48]
    named_at = struct.unpack(">Q", record[48:56])[0]
    icon_length = record[56]
    icon = record[57:57 + icon_length]
    title_length = record[57 + icon_length]
    title = record[58 + icon_length:58 + icon_length + title_length]
    state_at, closed = struct.unpack(">QB", record[58 + icon_length + title_length:])
    if ident == bytes(8):
        return None, "id"
    if (opened_at == 0) != (opener == bytes(32)):
        return None, "opened"
    if named_at == 0:
        if icon_length or title_length:
            return None, "named"
    elif not title_ok(title) or not icon_bytes_ok(icon):
        return None, "named"
    if closed > 1 or (state_at == 0 and closed):
        return None, "state"
    if opened_at == 0 and named_at == 0 and state_at == 0:
        return None, "empty"
    return ident, {"opened": (opened_at, opener) if opened_at else None,
                   "named": (named_at, icon, title) if named_at else None,
                   "state": (state_at, bool(closed)) if state_at else None}


def read_packet(data):
    """A `02 71` as its fields, or None and why it is dropped."""
    if len(data) < 8 or data[:6] != MAGIC or data[6] != VERSION or data[7] != PKT_TOPICS:
        return None, "notThisPacket"
    if len(data) < 9:
        return None, "length"
    kind = data[8]
    if kind in (KIND_STATE, KIND_ASK):
        if len(data) != STATE_SIZE:
            return None, "length"
        return {"kind": PACKET_KINDS[kind], "count": struct.unpack(">H", data[9:11])[0],
                "digest": hexed(data[11:])}, None
    if kind != KIND_TOPIC:
        return None, "kind"
    if len(data) < TOPIC_FIXED_SIZE:
        return None, "length"
    icon_length = data[OFFSET_ICON_LENGTH]
    if icon_length > ICON_MAX_BYTES:
        return None, "iconLength"
    if len(data) < OFFSET_ICON_LENGTH + 2 + icon_length:
        return None, "length"
    title_length = data[OFFSET_ICON_LENGTH + 1 + icon_length]
    if title_length > TITLE_MAX_BYTES:
        return None, "titleLength"
    if len(data) != TOPIC_FIXED_SIZE + icon_length + title_length:
        return None, "length"
    ident, topic = read_record(data[10:])
    if ident is None:
        return None, topic
    return {"kind": "topic", "last": bool(data[9] & FLAG_LAST), "id": ident, "topic": topic}, None


def named_bytes(part):
    _, icon, title = part
    return bytes([len(icon)]) + icon + bytes([len(title)]) + title


def opened_newer(held, came):
    """The smaller openedAt; of two equal, the smaller key. Known beats unknown."""
    if held is None or came is None:
        return came if held is None else held
    return min(held, came)


def named_newer(held, came):
    """The greater namedAt; of two equal, the greater bytes of icon length, icon, title length and title."""
    if held is None or came is None:
        return came if held is None else held
    return max(held, came, key=lambda part: (part[0], named_bytes(part)))


def state_newer(held, came):
    """The greater stateAt; of two equal, closed."""
    if held is None or came is None:
        return came if held is None else held
    return max(held, came)


def merge_topic(held, came):
    if held is None:
        return dict(came)
    return {"opened": opened_newer(held["opened"], came["opened"]),
            "named": named_newer(held["named"], came["named"]),
            "state": state_newer(held["state"], came["state"])}


def keep_rank(ident, topic):
    """Of the topics held, the greatest goes first past the limit: by openedAt, unknown above any, then by id."""
    return (topic["opened"][0] if topic["opened"] else UNKNOWN_OPENED, ident)


class Store:
    """The topics that a device holds for one group."""

    def __init__(self, topics=None):
        self.topics = dict(topics or {})

    def offer(self, ident, came):
        held = self.topics.get(ident)
        merged = merge_topic(held, came)
        if merged == held:
            return "unchanged", None
        self.topics[ident] = merged
        if held is None and len(self.topics) > LIMIT_TOPICS:
            gone = max(self.topics, key=lambda each: keep_rank(each, self.topics[each]))
            del self.topics[gone]
            return ("limit", None) if gone == ident else ("taken", gone)
        return "taken", None

    def records(self):
        return [record_bytes(ident, self.topics[ident]) for ident in sorted(self.topics)]


def digest(records):
    """SHA-256 over the label and every record held, in ascending order of their ids."""
    hasher = hashlib.sha256(DIGEST_LABEL)
    for record in sorted(records):
        hasher.update(record)
    return hasher.digest()


def take_event(case):
    """12.3: whether an event is taken, in its order of checks."""
    fields, reason = read_event(case["text"])
    if fields is None:
        return {"outcome": "notEvent", "reason": reason}
    if case.get("private", False):
        return {"outcome": "dropped", "reason": "private"}
    if case.get("edit", False):
        return {"outcome": "dropped", "reason": "edit"}
    if case["way"] == "history" and not case["confirmed"]:
        return {"outcome": "dropped", "reason": "confirmed"}
    if case["role"] not in MANAGERS:
        return {"outcome": "dropped", "reason": "role"}
    if fields["at"] > case["now"] + CLOCK_SLACK_SECONDS:
        return {"outcome": "dropped", "reason": "future"}
    return {"outcome": "taken"}


def take_packet(case):
    """12.6: whether a state or a topic is taken from its sender."""
    if case["role"] not in MANAGERS:
        return {"outcome": "dropped", "reason": "role"}
    fields, reason = read_packet(bytes.fromhex(case["hex"]))
    if fields is None:
        return {"outcome": "dropped", "reason": "reads:" + reason}
    if fields["kind"] == "topic":
        for part in fields["topic"].values():
            if part is not None and part[0] > case["now"] + CLOCK_SLACK_SECONDS:
                return {"outcome": "dropped", "reason": "future"}
    return {"outcome": "taken"}


def write_at(case):
    """12.5: new at now; another event after the part that it sets, as this device holds it."""
    if case["op"] == "new":
        return case["now"]
    held = case.get("namedAt" if case["op"] == "edit" else "stateAt") or 0
    return max(case["now"], held + 1)


# ---------------------------------------------------------------------------------------------------------------
# The reference: how the list travels (12.7).


def join(case):
    """What a manager sends to a peer that joins: the state, to an observer every topic, else nothing."""
    if case["ourRole"] not in MANAGERS or case["held"] == 0:
        return "nothing"
    return "list" if case["peerRole"] == "observer" else "state"


def asks(case):
    """One ask at a time, at most 3, each state compared with what is held when its turn comes."""
    current = case["ours"]
    asked = []
    for manager, role, theirs in case["states"]:
        if role not in MANAGERS or theirs == current:
            continue
        if len(asked) == ASKS_PER_JOIN:
            break
        asked.append(manager)
        after = case["after"].get(manager)
        if after is not None:
            current = after
    return asked


def answer_packets(store):
    """Every topic held, in ascending order of id, one to a packet, the last with bit 0; none for none."""
    records = store.records()
    return [head() + bytes([KIND_TOPIC, FLAG_LAST if index == len(records) - 1 else 0]) + record
            for index, record in enumerate(records)]


def answers(case):
    """Which asks are answered; only an ask answered counts."""
    if case["ourRole"] not in MANAGERS:
        return [False] * len(case["asks"])
    answered = []
    out = []
    for peer, second, same in case["asks"]:
        recent = [(who, when) for who, when in answered if second - when < ANSWER_PEER_SECONDS]
        if same or any(who == peer for who, _ in recent) or len(recent) >= ANSWERS_PER_MINUTE:
            out.append(False)
            continue
        answered.append((peer, second))
        out.append(True)
    return out


# ---------------------------------------------------------------------------------------------------------------
# The reference: where a message stands (12.8) and the list on the screen (12.9).


def stands_in(message):
    """The topic of a message: "none" for a private one, "general", or the id in hex."""
    if message.get("private", False):
        return "none"
    kind = message["kind"]
    if kind in ("edit", "reaction", "deletion"):
        return message["targetStandsIn"]
    if kind in ("file", "caption", "forwardLine"):
        topic = file_topic(bytes.fromhex(message["fileId"]))
        return topic.hex() if topic is not None else "general"
    fields, _ = read_event(message["text"])
    if fields is not None:
        return fields["topic"].hex()
    quoted = message.get("quoted")
    if quoted is not None and quoted["here"]:
        return quoted["standsIn"]
    topic, _, _ = read_block(message["text"])
    return topic.hex() if topic is not None else "general"


def where(case):
    topic = stands_in(case["message"])
    return {"standsIn": topic, "held": topic in case["held"] if topic not in ("none", "general") else None}


def caption_of(one):
    """For each row of a log of a group, the row that shows it: itself, or the picture or the album whose caption the
    chat draws it as (tools/replies, shownBy: DESIGN-ngc-signed-history-sync.md section 13 rule 6 for the rows of the
    history)."""
    return replies.shown_by(one)


def quoted_row(one, head):
    """The message that a head quotes among the rows of a log, as the quote over a reply finds it (tools/replies,
    target): None for none, for a private one and for one whose author nobody confirmed."""
    return replies.target(one, head)


def line_owner(one, row):
    """The forwarded file whose line the chat draws a text of a group as (tools/forwards, the line of a file: for the
    rows of the history its "relayed"), or None."""
    rows = [dict(each, id=each.get("fileId"), text=each.get("words", "")) for each in one["log"]]
    for at, file in enumerate(rows):
        if file["kind"] != "text" and forwards.line_of(rows, at, "group") == row["row"]:
            return file["row"]
    return None


def caption_place(stored, file, places):
    """Where a caption stands: where the row of its file stands (rule 33), in General when this device stored that row
    before it knew the topics (rule 34), whatever its id names."""
    return places[file]


def line_place(stored, file, places):
    """Where the line of a forwarded file stands: where the row of that file stands, as a caption does."""
    return places[file]


def quoted_place(stored, quoted, places):
    """Where a reply stands when the message it quotes is here: where the row of that message stands."""
    return places[quoted["row"]]


def place_of(stored, row, places):
    """Where `row`, the last of `stored`, stands as it is stored, the rows before it standing where `places` says
    (rule 33): a private message in none; a row this device stored before it knew the topics in General, and nothing
    moves it (rule 34); a file by the topic of its id; a caption or a line where the row of its file stands; a reply
    where the message it quotes stands, when that message is here; else a text by its block."""
    if row.get("private", False):
        return "none"
    if row.get("before", False):
        return "general"
    if row["kind"] != "text":
        topic = file_topic(bytes.fromhex(row["fileId"]))
        return topic.hex() if topic is not None else "general"
    one = {"group": True, "log": stored}
    shown = caption_of(one)[row["row"]]
    if shown != row["row"]:
        return caption_place(stored, shown, places)
    file = line_owner(one, row)
    if file is not None:
        return line_place(stored, file, places)
    head = row.get("head")
    if head is not None:
        quoted = quoted_row(one, dict(head, id=0, reply=row["row"]))
        if quoted is not None:
            return quoted_place(stored, quoted, places)
    return row["block"] or "general"


def placed(case):
    """Where each row of a log stands, the rows stored one after another in its order. Nothing moves a row after it
    is stored (rule 34)."""
    places = {}
    for at, row in enumerate(case["log"]):
        places[row["row"]] = place_of(case["log"][:at + 1], row, places)
    return {"standsIn": {str(row["row"]): places[row["row"]] for row in case["log"]}}


def filled(spec):
    """The topics of a fill: see the docstring."""
    topics = {}
    for index in range(1, spec["count"] + 1):
        at = spec["openedFrom"] + index
        topics[fill_id(index)] = {"opened": (at, FILL_OPENER), "named": (at, b"", b"T%d" % index),
                                  "state": (at, False)}
    return topics


def rows(case):
    """General, then the topics held by their latest message here (else when opened), then the ids of messages here
    that are not held, by their latest message; of two at one time the smaller id; 100 rows of topics at most."""
    held = {}
    if "fill" in case:
        for ident, topic in filled(case["fill"]).items():
            held[ident.hex()] = topic["opened"][0]
    for item in case.get("held", []):
        held[item["id"]] = item["openedAt"]
    latest = {}
    for topic, time_ms in case["messages"]:
        if topic != "general":
            latest[topic] = max(latest.get(topic, 0), time_ms)

    def held_time(topic):
        if topic in latest:
            return latest[topic]
        return held[topic] * 1000 if held[topic] else 0

    held_rows = sorted(held, key=lambda topic: (-held_time(topic), topic))
    others = sorted((topic for topic in latest if topic not in held), key=lambda topic: (-latest[topic], topic))
    return ["general"] + held_rows + others[:max(0, LIMIT_TOPICS - len(held_rows))]


# ---------------------------------------------------------------------------------------------------------------
# The reference: what a client of today shows (12.11), and the push preview (12.10).

WHOLE_NUMBER = re.compile(r"[+-]?[0-9]+")


def today_reply(text):
    """A reply head as today's readers take it: `[KQ|`, up to the first `]`, four parts or more split by `|`, the
    first and the third whole numbers."""
    if not text.startswith("[KQ|"):
        return False
    end = text.find("]")
    if end <= 0:
        return False
    parts = text[4:end].split("|", 3)
    return len(parts) == 4 and all(WHOLE_NUMBER.fullmatch(parts[at].strip()) for at in (0, 2))


def clean(text):
    """Control characters out but the line breaks, then the ends trimmed."""
    kept = "".join(character for character in text if not is_control(ord(character)) or character in "\n\r")
    return kept.strip(" \n\r")


def old_view(text):
    """What a client of today shows of a text: by the unknown-markup rule (design/DESIGN.md "Unknown markup"),
    then its mention block, as the phones read it."""
    seen = {"reply": today_reply(text)}
    if seen["reply"]:
        raise SystemExit("oldView: a text of a topic was read as a reply")
    body = text
    if text.startswith("[KQ|") and not text.startswith("[KQ|m|") and not text.startswith("[KQ|m]"):
        footer = text.find(FOOTER)
        if footer >= 0:
            rest = text[footer + len(FOOTER):]
        else:
            end = text.find("]")
            rest = text[end + 1:] if end >= 0 else ""
        body = clean(rest)
        if body == "":
            return dict(seen, unknownFormat=True, words="", mentions=[])
    mentions = []
    if body.startswith("[KQ|m|"):
        end = body.find("][KQ/m]")
        if end > 0:
            mentions = [part.split(":", 1)[0].upper() for part in body[6:end].split(";") if part.find(":") > 0]
            body = clean(body[end + len("][KQ/m]"):])
    return dict(seen, unknownFormat=False, words=body, mentions=mentions)


def compact(fields):
    return json.dumps(fields, ensure_ascii=False, separators=(",", ":"))


def preview_size(fields):
    return len(compact(fields).encode("utf-8"))


def preview_fields(case):
    """The fields that the sender writes: those of docs/PUSH_PREVIEWS.md, and `tid` and `tt` in a topic."""
    fields = {"v": 1, "k": case["k"]}
    if "words" in case:
        fields["b"] = case["words"][:PREVIEW_BODY_CHARS]
    fields["n"] = case["n"][:PREVIEW_TITLE_CHARS]
    fields["g"] = case["g"][:PREVIEW_TITLE_CHARS]
    fields["gid"] = hexed(GID)
    fields["ts"] = PUSH_TS
    fields["h"] = case["h"]
    if "fn" in case:
        fields["fn"] = case["fn"][:PREVIEW_TITLE_CHARS]
        if "fc" in case:
            fields["fc"] = case["fc"][:PREVIEW_BODY_CHARS]
    if case["standsIn"] != "general":
        fields["tid"] = case["standsIn"]
        if case.get("titleHeld") is not None:
            fields["tt"] = case["titleHeld"][:PREVIEW_TITLE_CHARS]
    return fields


def fit(fields):
    """Over 900 bytes: tt, fc and ac dropped whole, in that order, then b and g cut; None when it still does not
    fit. Returns the fields left and what was done."""
    fields = dict(fields)
    done = []
    for name in DROPPED_WHOLE:
        if preview_size(fields) <= PREVIEW_MAX_BYTES:
            break
        if name in fields:
            del fields[name]
            done.append(name + " dropped")
    for name in CUT_IN_ORDER:
        if preview_size(fields) <= PREVIEW_MAX_BYTES or name not in fields:
            continue
        while preview_size(fields) > PREVIEW_MAX_BYTES and fields[name]:
            fields[name] = fields[name][:-1]
        done.append("%s cut to %d" % (name, len(fields[name])))
    if preview_size(fields) > PREVIEW_MAX_BYTES:
        return None, done
    return fields, done


def receiver_topic(case):
    """The topic that the receiver's title names: none for General; the title held here; else `tt`; else the
    word for a topic with no title."""
    if "tid" not in case["fields"]:
        return None
    if case.get("heldHere") is not None:
        return case["heldHere"]
    if "tt" in case["fields"]:
        return case["fields"]["tt"]
    return UNNAMED["en"]


# ---------------------------------------------------------------------------------------------------------------
# The cases.


def block_cases():
    raw = [
        ("plain", {"write": (LESSONS, "Hello")}),
        ("reply", {"write": (LESSONS, REPLY_HEAD + "my reply")}),
        ("mentions", {"write": (NEWS, MENTION_BLOCK + "Hi @amina")}),
        ("forward-line", {"write": (LESSONS, FORWARD_LINE + "The sea at dawn")}),
        ("reply-then-mentions", {"write": (QA, REPLY_HEAD + MENTION_BLOCK + "@amina see above")}),
        ("arabic-with-bar-and-bracket", {"write": (QA, "سؤال | جواب ]")}),
        ("id-of-15-digits", {"text": BLOCK_PREFIX + LESSONS.hex()[:15] + "]\nHello"}),
        ("id-of-17-digits", {"text": BLOCK_PREFIX + LESSONS.hex() + "0]\nHello"}),
        ("id-in-capitals", {"text": BLOCK_PREFIX + LESSONS.hex().upper() + "]\nHello"}),
        ("id-all-zero", {"text": BLOCK_PREFIX + "0" * 16 + "]\nHello"}),
        ("not-first", {"text": "Hello " + BLOCK_PREFIX + LESSONS.hex() + "]"}),
        ("after-a-reply-head", {"text": REPLY_HEAD + BLOCK_PREFIX + LESSONS.hex() + "]\nmy reply"}),
        ("no-line-feed", {"text": BLOCK_PREFIX + LESSONS.hex() + "]Hello"}),
        ("two-line-feeds", {"text": BLOCK_PREFIX + LESSONS.hex() + "]\n\nHello"}),
        ("nothing-after", {"text": BLOCK_PREFIX + LESSONS.hex() + "]\n"}),
        ("no-closing-bracket", {"text": BLOCK_PREFIX + LESSONS.hex()}),
        ("two-blocks", {"text": BLOCK_PREFIX + LESSONS.hex() + "]\n" + BLOCK_PREFIX + NEWS.hex() + "]\nHi"}),
    ]
    if LESSONS.hex() == LESSONS.hex().upper():
        raise SystemExit("blocks: the id of Lessons has no letter to put in capitals")
    cases = []
    for ident, spec in raw:
        case = {"id": ident}
        if "write" in spec:
            topic, words = spec["write"]
            case["write"] = {"topic": topic.hex(), "words": words}
            case["text"] = write_block(topic, words)
            if len(case["text"].encode("utf-8")) != BLOCK_BYTES + len(words.encode("utf-8")):
                raise SystemExit("blocks %s: the block is not 24 bytes" % ident)
        else:
            case["text"] = spec["text"]
        topic, reason, rest = read_block(case["text"])
        case["expect"] = ({"topic": topic.hex(), "rest": rest} if topic is not None
                          else {"topic": None, "reason": reason})
        cases.append(case)
    return cases


def event_cases():
    lessons = b"Lessons"
    good = "[KQ|tc|%s|new|%d|\U0001f4da|%s]" % (LESSONS.hex(), NOW, b64(lessons))
    later = "\nNew topic: «Lessons»"

    def text(op="new", at=str(NOW), icon="\U0001f4da", title64=b64(lessons), ident=LESSONS.hex()):
        return "[KQ|tc|%s|%s|%s|%s|%s]" % (ident, op, at, icon, title64) + later

    writes = [
        ("new-en", (LESSONS, "new", NOW, "\U0001f4da", lessons, "en", None)),
        ("edit-ru", (LESSONS, "edit", NOW, "\U0001f4d6", "Уроки".encode("utf-8"), "ru", None)),
        ("close-ar", (LESSONS, "close", NOW, "", None, "ar", lessons)),
        ("open-zh", (LESSONS, "open", NOW, "", None, "zh", lessons)),
        ("new-by-a-writer-in-turkish", (NEWS, "new", NOW, "\U0001f4f0", "Duyurular".encode("utf-8"), "tr", None)),
        ("new-with-no-icon", (QA, "new", NOW, "", "Q&A".encode("utf-8"), "en", None)),
        ("new-title-with-a-footer", (QA, "new", NOW, "", "Q[KQ/end]A".encode("utf-8"), "en", None)),
        ("new-title-of-footers", (QA, "new", NOW, "", "[KQ/[KQ/end]end]".encode("utf-8"), "en", None)),
        ("new-title-brackets-bars-arabic", (QA, "new", NOW, "\u2753", "Q&A ] | الأسئلة".encode("utf-8"), "en",
                                            None)),
        ("close-with-no-title-held", (STRAY, "close", NOW, "", None, "en", None)),
        ("close-with-no-title-held-ru", (STRAY, "close", NOW, "", None, "ru", None)),
    ]
    reads = [
        ("title-of-128-bytes", text(title64=b64("ش".encode("utf-8") * 64))),
        ("title-of-129-bytes", text(title64=b64("ش".encode("utf-8") * 64 + b"a"))),
        ("title-empty", text(title64="")),
        ("title-padded", text(title64=b64(lessons) + "==")),
        ("title-not-canonical", text(title64=b64(lessons)[:-1] + "x")),
        ("title-of-the-url-alphabet", text(title64="w7w_")),
        ("title-of-the-standard-alphabet", text(title64="w7w/")),
        ("title-not-utf8", text(title64=b64(b"\xc3\x28"))),
        ("title-a-surrogate", text(title64=b64(b"\xed\xa0\x80"))),
        ("title-overlong", text(title64=b64(b"\xc0\xaf"))),
        ("title-a-line-feed", text(title64=b64(b"Les\nsons"))),
        ("title-a-c1-control", text(title64=b64("Les\u0085sons".encode("utf-8")))),
        ("icon-a-keycap", text(icon="#\ufe0f\u20e3")),
        ("icon-a-family", text(icon="\U0001f468\u200d\U0001f469\u200d\U0001f467\u200d\U0001f466")),
        ("icon-of-64-bytes", text(icon="\U0001f4da" * 16)),
        ("icon-of-68-bytes", text(icon="\U0001f4da" * 17)),
        ("icon-a-letter", text(icon="A")),
        ("icon-a-digit-alone", text(icon="5")),
        ("icon-after-a-space", text(icon=" \U0001f4da")),
        ("icon-the-replacement-character", text(icon="\ufffd")),
        ("close-with-a-title", text(op="close", icon="")),
        ("open-with-an-icon", text(op="open", title64="")),
        ("op-unknown", text(op="pin")),
        ("op-in-capitals", text(op="NEW")),
        ("at-zero", text(at="0")),
        ("at-leading-zero", text(at="0" + str(NOW))),
        ("at-with-a-plus", text(at="+" + str(NOW))),
        ("at-the-largest", text(at=str((1 << 64) - 1))),
        ("at-past-64-bits", text(at=str(1 << 64))),
        ("at-of-21-digits", text(at="1" + "0" * 20)),
        ("five-fields", "[KQ|tc|%s|new|%d|\U0001f4da]" % (LESSONS.hex(), NOW) + later),
        ("seven-fields", good[:-1] + "|x]" + later),
        ("id-in-capitals", text(ident=LESSONS.hex().upper())),
        ("id-all-zero", text(ident="0" * 16)),
        ("no-closing-bracket", good[:-1]),
        ("behind-a-block", write_block(NEWS, good + later)),
    ]
    cases = []
    for ident, (topic, op, at, icon, title, language, held) in writes:
        made = write_event(topic, op, at, icon, title, language, held)
        fields, reason = read_event(made)
        cases.append({"id": ident, "write": {"topic": topic.hex(), "op": op, "at": at, "icon": icon,
                                             "titleHex": hexed(title) if title is not None else None,
                                             "language": language,
                                             "heldTitleHex": hexed(held) if held is not None else None},
                      "text": made, "expect": event_expect(fields, reason)})
    for ident, made in reads:
        fields, reason = read_event(made)
        cases.append({"id": ident, "text": made, "expect": event_expect(fields, reason)})
    return cases


def event_expect(fields, reason):
    """What a text reads as; for an event, also the record of what it sets (12.5) when EVENT_AUTHOR wrote it."""
    if fields is None:
        return {"event": None, "reason": reason}
    title = fields["title"]
    return {"event": {"topic": fields["topic"].hex(), "op": fields["op"], "at": fields["at"], "icon": fields["icon"],
                      "titleHex": hexed(title) if title is not None else None,
                      "title": title.decode("utf-8") if title is not None else None},
            "sets": hexed(record_bytes(fields["topic"], event_record(fields, EVENT_AUTHOR)))}


def file_cases():
    album = seeded("album", 8)
    forward = seeded("forward", 8)
    raw = [
        ("topic-file", topic_file_id(LESSONS, seeded("kqt", 20)), "group"),
        ("topic-file-zero-id", TAG_TOPIC + bytes(8) + seeded("kqt zero", 20), "group"),
        ("topic-file-version-2", bytes.fromhex("4B515402") + LESSONS + seeded("kqt v2", 20), "group"),
        ("topic-file-in-a-person-chat", topic_file_id(LESSONS, seeded("kqt person", 20)), "person"),
        ("album-item", album_item_id(album, 0, 3, 1, 0x01, seeded("kqa 0", 16), NEWS), "group"),
        ("album-item-forwarded", album_item_id(album, 2, 3, 1, 0x03, seeded("kqa 2", 16), NEWS), "group"),
        ("album-item-general", album_item_id(album, 1, 3, 1, 0x01, seeded("kqa 1", 16)), "group"),
        ("album-item-forwarded-general", album_item_id(album, 1, 3, 1, 0x03, seeded("kqa 1f", 16)), "group"),
        ("album-bit-2-zero-id", album_item_id(album, 1, 3, 1, 0x05, bytes(8) + seeded("kqa z", 8)), "group"),
        ("album-tag-that-does-not-read", album_item_id(album, 5, 3, 1, 0x01, seeded("kqa bad", 16), NEWS), "group"),
        ("forwarded-file", forward_file_id(forward, 0x00, seeded("kqf", 18), LESSONS), "group"),
        ("forwarded-file-general", forward_file_id(forward, 0x00, seeded("kqf g", 18)), "group"),
        ("circle", circle_id(12000, 640, seeded("kqv", 20), topic=QA), "group"),
        ("circle-forwarded", circle_id(12000, 640, seeded("kqv f", 20), forward=forward, topic=QA), "group"),
        ("circle-forwarded-general", circle_id(12000, 640, seeded("kqv fg", 20), forward=forward), "group"),
        ("random-id", seeded("random file", 32), "group"),
    ]
    cases = []
    for ident, file_id, chat in raw:
        topic = file_topic(file_id, chat)
        cases.append({"id": ident, "chat": chat, "hex": hexed(file_id),
                      "expect": {"topic": topic.hex() if topic is not None else None, "today": read_today(file_id)}})
    return cases


FULL = {"opened": (NOW - 100, MOD1), "named": (NOW - 100, "\U0001f4da".encode("utf-8"), b"Lessons"),
        "state": (NOW - 100, False)}


def topic_fields(topic):
    """A topic's parts as the JSON writes them."""
    opened, named, state = topic["opened"], topic["named"], topic["state"]
    return {"opened": [opened[0], hexed(opened[1])] if opened else None,
            "named": [named[0], named[1].decode("utf-8"), hexed(named[2])] if named else None,
            "state": [state[0], "closed" if state[1] else "open"] if state else None}


def read_fields(fields):
    if fields["kind"] != "topic":
        return fields
    return {"kind": "topic", "last": fields["last"], "id": fields["id"].hex(), "topic": topic_fields(fields["topic"])}


def packet_cases():
    held = Store({LESSONS: FULL})
    raw = [
        ("state", build_state(KIND_STATE, 1, digest(held.records()))),
        ("ask-holding-none", build_state(KIND_ASK, 0, digest([]))),
        ("topic-whole", build_topic(FLAG_LAST, LESSONS, FULL)),
        ("topic-with-no-icon", build_topic(0, NEWS, {"opened": (NOW - 50, MOD2), "named": (NOW - 40, b"", b"News"),
                                                     "state": (NOW - 30, True)})),
        ("topic-only-its-state", build_topic(0, QA, {"opened": None, "named": None, "state": (NOW - 10, True)})),
        ("topic-longest", build_topic(FLAG_LAST, QA, {"opened": (NOW, FOUNDER),
                                                      "named": (NOW, "\U0001f4da".encode("utf-8") * 16,
                                                                "ش".encode("utf-8") * 64),
                                                      "state": (NOW, False)})),
        ("topic-other-flag-bits", build_topic(0xFE, LESSONS, FULL)),
    ]
    cases = []
    for ident, data in raw:
        fields, reason = read_packet(data)
        if fields is None:
            raise SystemExit("packets %s: does not read (%s)" % (ident, reason))
        cases.append({"id": ident, "hex": hexed(data), "length": len(data), "expect": read_fields(fields)})
    return cases


def with_byte(data, offset, value):
    out = bytearray(data)
    out[offset] = value
    return bytes(out)


def read_cases():
    whole = build_topic(FLAG_LAST, LESSONS, FULL)
    state = build_state(KIND_STATE, 1, bytes(32))
    no_icon = {"opened": (NOW - 50, MOD2), "named": (NOW - 40, b"", b"News"), "state": (NOW - 30, False)}

    def topic(parts):
        return build_topic(0, NEWS, dict(no_icon, **parts))

    raw = [
        ("state-of-42", state[:-1]),
        ("state-of-44", state + b"\x00"),
        ("ask-of-42", build_state(KIND_ASK, 0, bytes(32))[:-1]),
        ("kind-0", with_byte(state, 8, 0x00)),
        ("kind-4", with_byte(state, 8, 0x04)),
        ("no-kind", head()),
        ("topic-of-76", topic({"named": (NOW - 40, b"", b"")})[:76]),
        ("topic-one-byte-more", whole + b"\x00"),
        ("topic-one-byte-less", whole[:-1]),
        ("icon-length-65", with_byte(whole, OFFSET_ICON_LENGTH, 65)),
        ("title-length-129", topic({"named": (NOW - 40, b"", b"a" * 129)})),
        ("record-zero-id", build_topic(0, bytes(8), no_icon)),
        ("record-opened-with-no-key", topic({"opened": (NOW - 50, bytes(32))})),
        ("record-key-with-no-time", topic({"opened": (0, MOD2)})),
        ("record-named-with-no-title", topic({"named": (NOW - 40, b"", b"")})),
        ("record-title-with-no-time", topic({"named": (0, b"", b"News")})),
        ("record-icon-with-no-time", topic({"named": (0, "\U0001f4da".encode("utf-8"), b"")})),
        ("record-title-not-utf8", topic({"named": (NOW - 40, b"", b"\xc3\x28")})),
        ("record-icon-a-letter", topic({"named": (NOW - 40, b"A", b"News")})),
        ("record-closed-2", with_byte(topic({}), len(topic({})) - 1, 2)),
        ("record-closed-with-no-time", topic({"state": (0, True)})),
        ("record-of-nothing", topic({"opened": None, "named": None, "state": None})),
        ("version-1", with_byte(whole, 6, 0x01)),
    ]
    cases = []
    for ident, data in raw:
        fields, reason = read_packet(data)
        cases.append({"id": ident, "hex": hexed(data),
                      "expect": {"read": read_fields(fields) if fields is not None else None, "reason": reason}})
    return cases


def take_cases():
    good = write_event(LESSONS, "new", NOW - 60, "\U0001f4da", b"Lessons", "en")
    events = [
        ("event-live-founder", {"way": "live", "role": "founder"}),
        ("event-live-moderator", {"way": "live", "role": "moderator"}),
        ("event-live-member", {"way": "live", "role": "user"}),
        ("event-live-observer", {"way": "live", "role": "observer"}),
        ("event-live-role-not-known-yet", {"way": "live", "role": "unknown"}),
        ("event-history-confirmed-moderator-online", {"way": "history", "confirmed": True, "role": "moderator"}),
        ("event-history-not-confirmed", {"way": "history", "confirmed": False, "role": "moderator"}),
        ("event-history-author-not-online", {"way": "history", "confirmed": True, "role": "unknown"}),
        ("event-history-author-a-member-now", {"way": "history", "confirmed": True, "role": "user"}),
        ("event-private", {"way": "live", "role": "moderator", "private": True}),
        ("event-in-an-edit", {"way": "live", "role": "moderator", "edit": True}),
        ("event-300-s-ahead", {"way": "live", "role": "moderator",
                               "text": write_event(LESSONS, "edit", NOW + 300, "", b"Lessons", "en")}),
        ("event-301-s-ahead", {"way": "live", "role": "moderator",
                               "text": write_event(LESSONS, "edit", NOW + 301, "", b"Lessons", "en")}),
        ("event-at-the-largest", {"way": "live", "role": "founder",
                                  "text": write_event(LESSONS, "close", (1 << 64) - 1, "", None, "en", b"Lessons")}),
        ("event-that-does-not-read", {"way": "live", "role": "founder", "text": good.replace("|new|", "|pin|")}),
    ]
    cases = []
    for ident, spec in events:
        case = dict({"what": "event", "text": good, "confirmed": True, "private": False, "edit": False}, **spec)
        case["now"] = NOW
        cases.append(dict({"id": ident}, **case, expect=take_event(case)))
    whole = build_topic(FLAG_LAST, LESSONS, FULL)
    state = build_state(KIND_STATE, 1, digest([record_bytes(LESSONS, FULL)]))
    ahead = dict(FULL, named=(NOW + 301, b"", b"Lessons"))
    packets = [
        ("topic-from-the-founder", "founder", whole),
        ("topic-from-a-moderator", "moderator", whole),
        ("topic-from-a-member", "user", whole),
        ("topic-from-an-observer", "observer", whole),
        ("topic-role-not-known-yet", "unknown", whole),
        ("topic-named-301-s-ahead", "moderator", build_topic(FLAG_LAST, LESSONS, ahead)),
        ("topic-state-at-the-largest", "moderator",
         build_topic(FLAG_LAST, LESSONS, dict(FULL, state=((1 << 64) - 1, True)))),
        ("topic-300-s-ahead", "moderator", build_topic(FLAG_LAST, LESSONS, dict(FULL, state=(NOW + 300, True)))),
        ("topic-that-does-not-read", "founder", with_byte(whole, len(whole) - 1, 2)),
        ("state-from-a-moderator", "moderator", state),
        ("state-from-a-member", "user", state),
    ]
    for ident, role, data in packets:
        case = {"what": "packet", "role": role, "hex": hexed(data), "now": NOW}
        cases.append(dict({"id": ident}, **case, expect=take_packet(case)))
    return cases


def merge_cases():
    lessons = "Lessons".encode("utf-8")
    raw = [
        ("edit-newer-holds", [{"named": (NOW - 50, b"", b"Classes")}, {"named": (NOW - 100, b"", lessons)}]),
        ("edits-at-one-second-greater-title", [{"named": (NOW, b"", lessons)}, {"named": (NOW, b"", b"Classes")}]),
        ("edits-at-one-second-greater-icon", [{"named": (NOW, "\U0001f4da".encode("utf-8"), lessons)},
                                              {"named": (NOW, "#\ufe0f\u20e3".encode("utf-8"), lessons)}]),
        ("close-and-open-at-one-second", [{"state": (NOW, False)}, {"state": (NOW, True)}]),
        ("two-new-at-one-second", [{"opened": (NOW, MOD2), "named": (NOW, b"", b"News"), "state": (NOW, False)},
                                   {"opened": (NOW, MOD1), "named": (NOW, b"", b"Notes"), "state": (NOW, False)}]),
        ("two-new-the-first-opens", [{"opened": (NOW - 10, MOD2), "named": (NOW - 10, b"", b"News"),
                                      "state": (NOW - 10, False)},
                                     {"opened": (NOW - 90, MOD1), "named": (NOW - 90, b"", b"Notes"),
                                      "state": (NOW - 90, False)}]),
        ("new-close-open", [{"opened": (NOW - 100, MOD1), "named": (NOW - 100, b"", lessons),
                             "state": (NOW - 100, False)}, {"state": (NOW - 50, True)}, {"state": (NOW - 10, False)}]),
        ("close-before-its-new-came", [{"state": (NOW - 50, True)},
                                       {"opened": (NOW - 100, MOD1), "named": (NOW - 100, b"", lessons),
                                        "state": (NOW - 100, False)}]),
        ("rename-and-close-apart", [{"named": (NOW - 20, b"", b"Classes")}, {"state": (NOW - 30, True)},
                                    {"opened": (NOW - 100, MOD1), "named": (NOW - 100, b"", lessons),
                                     "state": (NOW - 100, False)}]),
        ("the-same-twice", [dict(FULL), dict(FULL)]),
    ]
    cases = []
    for ident, updates in raw:
        updates = [{"opened": update.get("opened"), "named": update.get("named"), "state": update.get("state")}
                   for update in updates]
        orders = [updates, list(reversed(updates))]
        results = []
        for order in orders:
            store = Store()
            outcomes = [store.offer(LESSONS, update)[0] for update in order]
            results.append((outcomes, store.topics[LESSONS]))
        if results[0][1] != results[1][1]:
            raise SystemExit("merge %s: two orders hold different topics" % ident)
        cases.append({"id": ident,
                      "orders": [[hexed(record_bytes(LESSONS, update)) for update in order] for order in orders],
                      "expect": {"outcomes": [result[0] for result in results],
                                 "held": hexed(record_bytes(LESSONS, results[0][1])),
                                 "topic": topic_fields(results[0][1])}})
    return cases


def write_at_cases():
    raw = [
        ("new", {"op": "new"}),
        ("edit-nothing-held", {"op": "edit"}),
        ("edit-held-earlier", {"op": "edit", "namedAt": NOW - 100}),
        ("edit-held-at-this-second", {"op": "edit", "namedAt": NOW}),
        # The clock of this device is behind the one of whoever closed the topic.
        ("open-held-ahead-of-our-clock", {"op": "open", "stateAt": NOW + 120}),
        ("close-held-at-this-second", {"op": "close", "stateAt": NOW}),
        ("edit-after-its-name-not-its-state", {"op": "edit", "namedAt": NOW - 100, "stateAt": NOW + 50}),
    ]
    return [dict({"id": ident}, **case, now=NOW, expect=write_at(dict(case, now=NOW))) for ident, case in raw]


def digest_cases():
    news = {"opened": (NOW - 50, MOD2), "named": (NOW - 40, b"", b"News"), "state": (NOW - 30, True)}
    partial = {"opened": None, "named": None, "state": (NOW - 10, True)}
    raw = [
        ("none", []),
        ("one", [(LESSONS, FULL)]),
        ("three", [(LESSONS, FULL), (NEWS, news), (QA, partial)]),
        ("three-other-order", [(QA, partial), (LESSONS, FULL), (NEWS, news)]),
    ]
    cases = []
    for ident, topics in raw:
        store = Store()
        for topic, parts in topics:
            store.offer(topic, parts)
        records = store.records()
        cases.append({"id": ident, "records": [hexed(record_bytes(topic, parts)) for topic, parts in topics],
                      "expect": {"count": len(records), "digest": hexed(digest(records)),
                                 "preimage": hexed(DIGEST_LABEL + b"".join(records))}})
    return cases


def limit_cases():
    later = {"opened": (NOW, MOD1), "named": (NOW, b"", b"Later"), "state": (NOW, False)}
    earlier = {"opened": (NOW - 2000, MOD1), "named": (NOW - 2000, b"", b"Earlier"), "state": (NOW - 2000, False)}
    named_only = {"opened": None, "named": (NOW - 3000, b"", b"Named"), "state": None}
    state_only = {"opened": None, "named": None, "state": (NOW - 3000, True)}
    tie = bytes.fromhex("ff00ff00ff00ff01")
    rename = {"opened": None, "named": (NOW, b"", b"Renamed"), "state": None}
    raw = [
        ("full-then-a-later-one", {"count": 100}, [], [(LESSONS, later)]),
        ("full-then-an-earlier-one", {"count": 100}, [], [(LESSONS, earlier)]),
        ("full-then-one-not-opened", {"count": 100}, [], [(LESSONS, named_only)]),
        ("not-opened-goes-first", {"count": 99}, [(STRAY, state_only)], [(LESSONS, earlier)]),
        ("of-two-opened-together-the-greater-id-goes", {"count": 99},
         [(tie, {"opened": (NOW - 1000 + 99, MOD2), "named": None, "state": None})], [(LESSONS, earlier)]),
        ("a-change-of-one-held", {"count": 100}, [], [(fill_id(5), rename)]),
        ("one-after-another", {"count": 99}, [], [(LESSONS, later), (NEWS, earlier)]),
    ]
    cases = []
    for ident, fill, extra, offers in raw:
        spec = {"count": fill["count"], "openedFrom": NOW - 1000}
        store = Store(filled(spec))
        for topic, parts in extra:
            store.offer(topic, parts)
        steps = []
        for topic, parts in offers:
            outcome, gone = store.offer(topic, parts)
            steps.append({"outcome": outcome, "gone": hexed(gone) if gone is not None else None})
        cases.append({"id": ident, "fill": spec,
                      "held": [hexed(record_bytes(topic, parts)) for topic, parts in extra],
                      "offers": [hexed(record_bytes(topic, parts)) for topic, parts in offers],
                      "expect": {"steps": steps, "count": len(store.topics),
                                 "digest": hexed(digest(store.records()))}})
    return cases


def join_cases():
    raw = [
        ("founder-holds", {"ourRole": "founder", "held": 3, "peerRole": "user"}),
        ("moderator-holds", {"ourRole": "moderator", "held": 1, "peerRole": "moderator"}),
        ("moderator-holds-none", {"ourRole": "moderator", "held": 0, "peerRole": "user"}),
        ("member-holds", {"ourRole": "user", "held": 3, "peerRole": "user"}),
        ("peer-an-observer", {"ourRole": "founder", "held": 3, "peerRole": "observer"}),
        ("peer-an-observer-none-held", {"ourRole": "moderator", "held": 0, "peerRole": "observer"}),
        ("made-member-from-observer", {"ourRole": "moderator", "held": 3, "peerRole": "user", "event": "madeMember"}),
        ("left-group", {"ourRole": "left", "held": 3, "peerRole": "user"}),
    ]
    return [dict({"id": ident}, **dict({"event": "join"}, **case), expect=join(case)) for ident, case in raw]


def ask_cases():
    raw = [
        ("equal", {"ours": "a", "states": [["m1", "moderator", "a"]], "after": {}}),
        ("one-differs", {"ours": "a", "states": [["m1", "founder", "b"]], "after": {"m1": "b"}}),
        ("first-answer-settles", {"ours": "a", "states": [["m1", "moderator", "b"], ["m2", "founder", "b"]],
                                  "after": {"m1": "b"}}),
        ("first-answer-does-not", {"ours": "a", "states": [["m1", "moderator", "b"], ["m2", "founder", "c"]],
                                   "after": {"m1": "b", "m2": "c"}}),
        ("no-answer-then-next", {"ours": "a", "states": [["m1", "moderator", "b"], ["m2", "moderator", "b"]],
                                 "after": {"m2": "b"}}),
        ("three-at-most", {"ours": "a", "states": [["m1", "moderator", "b"], ["m2", "moderator", "c"],
                                                   ["m3", "moderator", "d"], ["m4", "founder", "e"]],
                           "after": {"m1": "b", "m2": "c", "m3": "d", "m4": "e"}}),
        ("state-from-a-member", {"ours": "a", "states": [["p1", "user", "b"]], "after": {"p1": "b"}}),
    ]
    return [dict({"id": ident}, **case, expect=asks(case)) for ident, case in raw]


def answer_cases():
    news = {"opened": (NOW - 50, MOD2), "named": (NOW - 40, b"", b"News"), "state": (NOW - 30, True)}
    partial = {"opened": None, "named": None, "state": (NOW - 10, True)}
    cases = []
    for ident, topics in (("none", {}), ("one", {LESSONS: FULL}),
                          ("three", {LESSONS: FULL, NEWS: news, QA: partial})):
        packets = answer_packets(Store(topics))
        cases.append({"id": ident, "held": [hexed(record_bytes(topic, parts)) for topic, parts in topics.items()],
                      "expect": [hexed(packet) for packet in packets]})
    count = 100
    packets = answer_packets(Store(filled({"count": count, "openedFrom": NOW - 1000})))
    cases.append({"id": "a-hundred", "fill": {"count": count, "openedFrom": NOW - 1000},
                  "expect": {"packets": len(packets), "lastFlags": [packet[9] for packet in packets[-2:]]}})
    return cases


def rate_cases():
    raw = [
        ("peer-twice-within-60", {"asks": [["a", 0, False], ["a", 59, False]]}),
        ("peer-again-after-60", {"asks": [["a", 0, False], ["a", 60, False]]}),
        ("eleven-peers-a-minute", {"asks": [["p%d" % index, index, False] for index in range(11)]}),
        ("eleventh-after-the-minute", {"asks": [["p%d" % index, index, False] for index in range(10)]
                                       + [["p10", 60, False]]}),
        ("dropped-does-not-count", {"asks": [["p%d" % index, index, False] for index in range(11)]
                                    + [["p11", 61, False]]}),
        ("same-digest-not-answered", {"asks": [["a", 0, True], ["a", 10, False]]}),
        ("member-never", {"ourRole": "user", "asks": [["a", 0, False]]}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"ourRole": "moderator"}, **case)
        cases.append(dict({"id": ident}, **case, expect=answers(case)))
    return cases


def where_cases():
    held = [LESSONS.hex(), NEWS.hex()]
    event_news = write_event(NEWS, "close", NOW, "", None, "en", b"News")
    event_stray = write_event(STRAY, "edit", NOW, "", b"Stray", "en")
    album = seeded("album", 8)
    raw = [
        ("text-of-a-topic", {"kind": "text", "text": write_block(LESSONS, "Hello")}),
        ("text-of-general", {"kind": "text", "text": "Hello"}),
        ("text-of-a-topic-not-held", {"kind": "text", "text": write_block(STRAY, "Hello")}),
        ("text-with-a-block-that-does-not-read", {"kind": "text",
                                                  "text": BLOCK_PREFIX + LESSONS.hex().upper() + "]\nHello"}),
        ("event", {"kind": "text", "text": event_news}),
        ("event-of-a-topic-not-held", {"kind": "text", "text": event_stray}),
        ("event-behind-a-block", {"kind": "text", "text": write_block(LESSONS, event_news)}),
        ("reply-quote-here", {"kind": "text", "text": write_block(NEWS, REPLY_HEAD + "my reply"),
                              "quoted": {"here": True, "standsIn": LESSONS.hex()}}),
        ("reply-quote-here-in-general", {"kind": "text", "text": write_block(LESSONS, REPLY_HEAD + "my reply"),
                                         "quoted": {"here": True, "standsIn": "general"}}),
        ("reply-quote-not-here", {"kind": "text", "text": write_block(NEWS, REPLY_HEAD + "my reply"),
                                  "quoted": {"here": False}}),
        ("reply-of-an-older-client", {"kind": "text", "text": REPLY_HEAD + "my reply",
                                      "quoted": {"here": True, "standsIn": NEWS.hex()}}),
        ("edit-with-another-block", {"kind": "edit", "text": write_block(NEWS, "Hello again"),
                                     "targetStandsIn": LESSONS.hex()}),
        ("reaction", {"kind": "reaction", "targetStandsIn": NEWS.hex()}),
        ("deletion", {"kind": "deletion", "targetStandsIn": "general"}),
        ("private-with-a-block", {"kind": "text", "text": write_block(LESSONS, "Hello"), "private": True}),
        ("file-alone", {"kind": "file", "fileId": hexed(topic_file_id(LESSONS, seeded("where kqt", 20)))}),
        ("album-item", {"kind": "file",
                        "fileId": hexed(album_item_id(album, 0, 3, 0, 0x01, seeded("where kqa", 16), NEWS))}),
        ("caption-of-an-album", {"kind": "caption", "text": write_block(LESSONS, "The sea at dawn"),
                                 "fileId": hexed(album_item_id(album, 2, 3, 0, 0x01, seeded("where kqa 2", 16),
                                                               NEWS))}),
        ("line-of-a-forwarded-file", {"kind": "forwardLine", "text": write_block(LESSONS, FORWARD_LINE.strip()),
                                      "fileId": hexed(forward_file_id(seeded("where fwd", 8), 0x00,
                                                                      seeded("where kqf", 18), LESSONS))}),
        ("circle-of-a-topic-not-held", {"kind": "file",
                                        "fileId": hexed(circle_id(9000, 480, seeded("where kqv", 20), topic=STRAY))}),
        ("file-of-general", {"kind": "file", "fileId": hexed(seeded("where random", 32))}),
    ]
    return [{"id": ident, "held": held, "message": message, "expect": where({"held": held, "message": message})}
            for ident, message in raw]


PLACED_SEA = "The sea this morning"
PLACED_ASKED = "Where do we meet?"
PLACED_OTHER = "See you there"
PLACED_LINE = forwards.MARK + "Forwarded from Amina\n" + PLACED_SEA


def placed_row(row, kind, author, ms, confirmed, history, via):
    return {"row": row, "kind": kind, "author": author, "confirmed": confirmed, "history": history, "via": via,
            "ms": ms}


def placed_photo(ident, row, author, ms, topic, confirmed=True, history=False, via=None, album=None,
                 forwarded=False, before=False):
    """A photo whose id names `topic`: a file alone, one forwarded, or item `album` of an album of two with a
    caption."""
    made = placed_row(row, "photo", author, ms, confirmed, history, via)
    if before:
        made["before"] = True
    random = seeded("placed %s %d" % (ident, row), 20)
    if forwarded:
        made["fileId"] = hexed(forward_file_id(seeded("placed %s forward" % ident, 8), 0x00, random[:18], topic))
        return made
    if album is None:
        made["fileId"] = hexed(topic_file_id(topic, random))
        return made
    made["fileId"] = hexed(album_item_id(seeded("placed %s album" % ident, 8), album, 2, 0, 0x01, random[:16], topic))
    made["album"] = {"index": album, "count": 2, "of": 1, "caption": True}
    return made


def placed_text(row, author, ms, words, block, confirmed=True, history=False, via=None, head=None, private=False,
                before=False):
    made = dict(placed_row(row, "text", author, ms, confirmed, history, via), words=words,
                block=block.hex() if block is not None else None)
    if before:
        made["before"] = True
    if forwards.parse_line(words) is not None:
        made["forwarded"] = True
    if head is not None:
        made["head"] = {"author": head[0], "ms": head[1], "words": head[2]}
    if private:
        made["private"] = True
    return made


def placed_cases():
    raw = [
        ("caption-of-a-history-photo-through-one-member",
         "From the history, a photo of News and words of Lessons that nobody confirmed, claiming one author through "
         "one member: the words are its caption, and stand in News with it.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, False, True, "Z"),
                    placed_text(2, "A", 300, PLACED_SEA, LESSONS, False, True, "Z")]),
        ("caption-of-a-history-photo-through-two-members",
         "The same two through two members: the words are no caption, and stand by their block.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, False, True, "Z"),
                    placed_text(2, "A", 300, PLACED_SEA, LESSONS, False, True, "W")]),
        ("a-history-photo-and-words-whose-author-is-proved",
         "A photo that nobody confirmed and words whose author is proved, through the same member: no caption.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, False, True, "Z"),
                    placed_text(2, "A", 300, PLACED_SEA, LESSONS, True, True, "Z")]),
        ("a-proved-photo-and-words-nobody-confirmed",
         "Nor a proved photo with words that nobody confirmed, through the same member.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, True, True, "Z"),
                    placed_text(2, "A", 300, PLACED_SEA, LESSONS, False, True, "Z")]),
        ("a-proved-photo-and-proved-words-through-two-members",
         "Both proved, each through another member: the words are its caption, as of any photo of its author.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, True, True, "Z"),
                    placed_text(2, "A", 300, PLACED_SEA, LESSONS, True, True, "W")]),
        ("a-history-photo-and-its-words-kept-without-the-member",
         "A photo and its words that nobody confirmed, kept without the member that relayed them: no caption.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, False, True, None),
                    placed_text(2, "A", 300, PLACED_SEA, LESSONS, False, True, None)]),
        ("the-caption-of-a-history-album-through-one-member",
         "An album of News that nobody confirmed, its items and its words claiming one author through one member: the "
         "words are its caption, and stand in News with it.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, False, True, "Z", album=0),
                    placed_photo(i, 2, "A", 700, NEWS, False, True, "Z", album=1),
                    placed_text(3, "A", 1200, PLACED_SEA, LESSONS, False, True, "Z")]),
        ("the-line-of-a-forwarded-photo",
         "A photo forwarded to News, and the text with its line, written with the block of Lessons: the text is its "
         "line, and stands in News with it.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, forwarded=True),
                    placed_text(2, "A", 400, PLACED_LINE, LESSONS)]),
        ("the-line-of-a-history-photo-kept-without-the-member",
         "From the history, a forwarded photo and its line that nobody confirmed, kept without the member that relayed "
         "them: the text is its line, as before, and stands in News with it.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, False, True, None, forwarded=True),
                    placed_text(2, "A", 400, PLACED_LINE, LESSONS, False, True, None)]),
        ("the-line-of-a-history-photo-through-two-members",
         "The same two through two members: the text is no line, and stands by its block.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, False, True, "Z", forwarded=True),
                    placed_text(2, "A", 400, PLACED_LINE, LESSONS, False, True, "W")]),
        ("a-reply-to-a-row-nobody-confirmed",
         "A reply to a row of the history that nobody confirmed, its head naming nobody: no message is quoted, and the "
         "reply stands by its block.",
         lambda i: [placed_text(1, "A", 0, PLACED_ASKED, NEWS, False, True, "Z"),
                    placed_text(2, "B", 60_000, "Here", LESSONS, head=(None, 0, PLACED_ASKED))]),
        ("a-reply-to-a-row-of-the-history-whose-author-is-proved",
         "A reply to a row of the history whose author is proved: it stands where that row stands.",
         lambda i: [placed_text(1, "A", 0, PLACED_ASKED, NEWS, True, True, "Z"),
                    placed_text(2, "B", 60_000, "Here", LESSONS, head=("A", 0, PLACED_ASKED))]),
        ("a-reply-whose-message-nobody-confirmed-beside-another-of-its-author",
         "The head names the author of a row of the history that nobody confirmed, and another message of that author "
         "is near its time: the head finds that row, which is not quoted, and the reply stands by its block.",
         lambda i: [placed_text(1, "A", 0, PLACED_ASKED, NEWS, False, True, "Z"),
                    placed_text(2, "A", 2_000, PLACED_OTHER, QA),
                    placed_text(3, "B", 60_000, "Here", LESSONS, head=("A", 0, PLACED_ASKED))]),
        ("a-reply-naming-nobody-to-a-message-confirmed-here",
         "A head that names nobody, as one to a row nobody confirmed is written, over a message whose author is "
         "confirmed here: it quotes that message, and the reply stands where it stands.",
         lambda i: [placed_text(1, "A", 0, PLACED_ASKED, NEWS),
                    placed_text(2, "B", 60_000, "Here", LESSONS, head=(None, 0, PLACED_ASKED))]),
        ("a-reply-whose-message-is-private-beside-another-of-its-author",
         "The head finds a private message of its author, and another message of that author is near its time: the "
         "private one is not quoted, and the reply stands by its block.",
         lambda i: [placed_text(1, "A", 0, PLACED_ASKED, NEWS, private=True),
                    placed_text(2, "A", 2_000, PLACED_OTHER, QA),
                    placed_text(3, "B", 60_000, "Here", LESSONS, head=("A", 0, PLACED_ASKED))]),
        ("a-reply-naming-a-member-over-the-same-words-of-another",
         "The head names A, whose message is not here, and B said the words it quotes at that time in QA: the words "
         "outrank the author, so the head finds the message of B, and the reply stands in QA with it.",
         lambda i: [placed_text(1, "B", 0, PLACED_ASKED, QA),
                    placed_text(2, "B", 60_000, "Here", LESSONS, head=("A", 0, PLACED_ASKED))]),
        ("a-reply-to-a-photo-with-a-caption-beside-the-same-words-of-its-author",
         "A reply to a photo of News quotes the words of its caption, and words of its author the same as those stand "
         "in QA, nearer the time of the photo than the caption: a picture says the words of its caption, so the head "
         "quotes the photo, and the reply stands in News.",
         lambda i: [placed_text(1, "A", -100, PLACED_SEA, QA),
                    placed_photo(i, 2, "A", 0, NEWS),
                    placed_text(3, "A", 300, PLACED_SEA, NEWS),
                    placed_text(4, "B", 60_000, "Here", LESSONS, head=("A", 0, PLACED_SEA))]),
        ("words-that-came-before-their-photo",
         "Words written with the block of News came before a photo of QA of their author, which is dated before them: "
         "the chat of a group stands its rows where they came, so the words are no caption of the photo, and stay "
         "where they stood. A reply quoting them at the time of the photo quotes the words, and stands in News.",
         lambda i: [placed_text(1, "A", 300, PLACED_SEA, NEWS),
                    placed_photo(i, 2, "A", 0, QA),
                    placed_text(3, "B", 60_000, "Here", LESSONS, head=("A", 0, PLACED_SEA))]),
        ("the-caption-of-a-photo-stored-before-the-topics",
         "A photo whose id names News, stored before this device knew the topics, stands in General; the words that "
         "come after the update as its caption, written with the block of Lessons, stand in General with it.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, before=True),
                    placed_text(2, "A", 300, PLACED_SEA, LESSONS)]),
        ("the-line-of-a-file-stored-before-the-topics",
         "The same with a photo forwarded to News and its line: the line stands in General with the photo.",
         lambda i: [placed_photo(i, 1, "A", 0, NEWS, forwarded=True, before=True),
                    placed_text(2, "A", 400, PLACED_LINE, LESSONS)]),
        ("a-reply-to-a-message-stored-before-the-topics",
         "A message written with the block of News, stored before this device knew the topics, stands in General; a "
         "reply to it that comes after the update stands in General with it.",
         lambda i: [placed_text(1, "A", 0, PLACED_ASKED, NEWS, before=True),
                    placed_text(2, "B", 60_000, "Here", LESSONS, head=("A", 0, PLACED_ASKED))]),
    ]
    cases = []
    for ident, says, log in raw:
        case = {"id": ident, "says": says, "log": log(ident)}
        case["expect"] = placed(case)
        cases.append(case)
    return cases


def row_cases():
    lessons, news, qa, stray = LESSONS.hex(), NEWS.hex(), QA.hex(), STRAY.hex()
    base = (NOW - 3600) * 1000
    raw = [
        ("general-only", {"messages": [["general", base]]}),
        ("held-by-latest", {"held": [{"id": lessons, "openedAt": NOW - 7200}, {"id": news, "openedAt": NOW - 7100}],
                            "messages": [[lessons, base + 5000], [news, base + 1000], [lessons, base + 2000]]}),
        ("held-with-no-message-by-its-opening", {"held": [{"id": lessons, "openedAt": NOW - 7200},
                                                          {"id": news, "openedAt": NOW - 60}],
                                                 "messages": [[lessons, base]]}),
        ("held-at-one-time-smaller-id", {"held": [{"id": lessons, "openedAt": NOW - 7200},
                                                  {"id": qa, "openedAt": NOW - 7100}],
                                         "messages": [[lessons, base], [qa, base]]}),
        ("held-with-no-time-at-all", {"held": [{"id": lessons, "openedAt": None}, {"id": qa, "openedAt": NOW - 7100}],
                                      "messages": []}),
        ("not-held-after-held", {"held": [{"id": lessons, "openedAt": NOW - 7200}],
                                 "messages": [[lessons, base], [stray, base + 9000]]}),
        ("not-held-by-latest-then-id", {"messages": [[stray, base], [qa, base], [news, base + 1]]}),
        ("room-for-two-of-five", {"fill": {"count": 98, "openedFrom": NOW - 9000},
                                  "messages": [["%016x" % (0xF0 + index), base + index] for index in range(5)]}),
        ("no-room-with-a-hundred", {"fill": {"count": 100, "openedFrom": NOW - 9000},
                                    "messages": [[stray, base]]}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"held": []}, **case)
        shown = rows(case)
        cases.append(dict({"id": ident}, **case,
                          expect=shown if len(shown) <= 12 else {"count": len(shown), "last": shown[-3:]}))
    return cases


def old_view_cases():
    raw = [
        ("plain", write_block(LESSONS, "Hello")),
        ("mentions", write_block(NEWS, MENTION_BLOCK + "Hi @amina")),
        ("reply", write_block(LESSONS, REPLY_HEAD + "my reply")),
        ("reply-then-mentions", write_block(QA, REPLY_HEAD + MENTION_BLOCK + "@amina see above")),
        ("forward-line", write_block(LESSONS, FORWARD_LINE + "The sea at dawn")),
        ("caption", write_block(NEWS, "The sea at dawn")),
        ("event-new", write_event(LESSONS, "new", NOW, "\U0001f4da", b"Lessons", "en")),
        ("event-close-ru", write_event(LESSONS, "close", NOW, "", None, "ru", "Уроки".encode("utf-8"))),
        ("event-title-with-a-footer", write_event(QA, "new", NOW, "", b"Q[KQ/end]A", "en")),
        ("block-with-nothing-after", write_block(LESSONS, "")),
        ("block-in-capitals", BLOCK_PREFIX + LESSONS.hex().upper() + "]\nHello"),
    ]
    return [{"id": ident, "text": text, "expect": old_view(text)} for ident, text in raw]


def push_cases():
    h_text = "gt:0000ABCD:" + "A1" * 32
    h_file = "gf:" + "CD" * 32
    raw = [
        ("text-of-a-topic", {"k": "text", "words": "See you at the lesson", "n": "Isa", "g": "Line walk",
                             "h": h_text, "standsIn": LESSONS.hex(), "titleHeld": "Lessons"}),
        ("text-of-general", {"k": "text", "words": "See you", "n": "Isa", "g": "Line walk", "h": h_text,
                             "standsIn": "general"}),
        ("text-of-a-topic-the-sender-has-no-title-of", {"k": "text", "words": "Hello", "n": "Isa", "g": "Line walk",
                                                        "h": h_text, "standsIn": STRAY.hex()}),
        ("photo-of-a-topic", {"k": "photo", "n": "Isa", "g": "Line walk", "h": h_file, "standsIn": NEWS.hex(),
                              "titleHeld": "News"}),
        ("title-of-60-characters", {"k": "text", "words": "Hello", "n": "Isa", "g": "Line walk", "h": h_text,
                                    "standsIn": QA.hex(), "titleHeld": "Q" * 60}),
        ("over-900", {"k": "text", "words": A * 140, "n": A * 48, "g": A * 48, "h": h_text,
                      "standsIn": LESSONS.hex(), "titleHeld": A * 48}),
        ("over-900-a-forwarded-photo", {"k": "photo", "n": "Isa", "g": A * 48, "h": h_file, "fn": A * 48,
                                        "fc": A * 40, "standsIn": NEWS.hex(), "titleHeld": A * 48}),
    ]
    cases = []
    for ident, case in raw:
        fields = preview_fields(case)
        left, done = fit(fields)
        cases.append({"id": ident, "message": case, "expect": {
            "fields": fields, "bytes": preview_size(fields), "done": done,
            "left": left, "leftBytes": preview_size(left) if left is not None else None}})
    receivers = [
        ("receiver-holds-the-title", {"fields": {"tid": LESSONS.hex(), "tt": "Old title"}, "heldHere": "Lessons"}),
        ("receiver-holds-none-takes-tt", {"fields": {"tid": LESSONS.hex(), "tt": "Lessons"}, "heldHere": None}),
        ("receiver-holds-none-no-tt", {"fields": {"tid": STRAY.hex()}, "heldHere": None}),
        ("general", {"fields": {}, "heldHere": None}),
    ]
    for ident, case in receivers:
        cases.append(dict({"id": ident}, **case, expect={"topicTitle": receiver_topic(case)}))
    return cases


# ---------------------------------------------------------------------------------------------------------------
# What each case comes to, written by hand.

BY_HAND = {
    "blocks": {
        "plain": "Lessons|Hello",
        "reply": "Lessons|[KQ|5|AB12CD34|1798106400000|Amina]\nquoted words\n[KQ/end]\nmy reply",
        "mentions": "News|[KQ|m|" + "44" * 32 + ":amina][KQ/m]\nHi @amina",
        "forward-line": "Lessons|\u21aa Amina\nThe sea at dawn",
        "reply-then-mentions": "QA|[KQ|5|AB12CD34|1798106400000|Amina]\nquoted words\n[KQ/end]\n[KQ|m|" + "44" * 32
                               + ":amina][KQ/m]\n@amina see above",
        "arabic-with-bar-and-bracket": "QA|سؤال | جواب ]",
        "id-of-15-digits": "none:length",
        "id-of-17-digits": "none:length",
        "id-in-capitals": "none:hex",
        "id-all-zero": "none:zero",
        "not-first": "none:prefix",
        "after-a-reply-head": "none:prefix",
        "no-line-feed": "Lessons|Hello",
        "two-line-feeds": "Lessons|\nHello",
        "nothing-after": "Lessons|",
        "no-closing-bracket": "none:length",
        "two-blocks": "Lessons|[KQ|t|5e36ec6f20716a9c]\nHi",
    },
    "events": {
        "new-en": "new Lessons +0 \U0001f4da Lessons sets opened M1, named, state / New topic: «Lessons»",
        "edit-ru": "edit Lessons +0 \U0001f4d6 Уроки sets named / Тема переименована: «Уроки»",
        "close-ar": "close Lessons +0 - - sets state / تم إغلاق الموضوع: «Lessons»",
        "open-zh": "open Lessons +0 - - sets state / 话题已重新开启：「Lessons」",
        "new-by-a-writer-in-turkish": "new News +0 \U0001f4f0 Duyurular sets opened M1, named, state"
                                      " / New topic: «Duyurular»",
        "new-with-no-icon": "new QA +0 - Q&A sets opened M1, named, state / New topic: «Q&A»",
        "new-title-with-a-footer": "new QA +0 - Q[KQ/end]A sets opened M1, named, state / New topic: «QA»",
        "new-title-of-footers": "new QA +0 - [KQ/[KQ/end]end] sets opened M1, named, state / New topic: «»",
        "new-title-brackets-bars-arabic": "new QA +0 \u2753 Q&A ] | الأسئلة sets opened M1, named, state"
                                          " / New topic: «Q&A ] | الأسئلة»",
        "close-with-no-title-held": "close Stray +0 - - sets state / Topic closed: «Unnamed topic»",
        "close-with-no-title-held-ru": "close Stray +0 - - sets state / Тема закрыта: «Тема без названия»",
        "title-of-128-bytes": "new Lessons +0 \U0001f4da " + "ش" * 64 + " sets opened M1, named, state",
        "title-of-129-bytes": "none:title",
        "title-empty": "none:title",
        "title-padded": "none:title",
        "title-not-canonical": "none:title",
        "title-of-the-url-alphabet": "new Lessons +0 \U0001f4da ü? sets opened M1, named, state",
        "title-of-the-standard-alphabet": "none:title",
        "title-not-utf8": "none:title",
        "title-a-surrogate": "none:title",
        "title-overlong": "none:title",
        "title-a-line-feed": "none:title",
        "title-a-c1-control": "none:title",
        "icon-a-keycap": "new Lessons +0 #\ufe0f\u20e3 Lessons sets opened M1, named, state",
        "icon-a-family": "new Lessons +0 \U0001f468\u200d\U0001f469\u200d\U0001f467\u200d\U0001f466 Lessons"
                         " sets opened M1, named, state",
        "icon-of-64-bytes": "new Lessons +0 " + "\U0001f4da" * 16 + " Lessons sets opened M1, named, state",
        "icon-of-68-bytes": "none:icon",
        "icon-a-letter": "none:icon",
        "icon-a-digit-alone": "none:icon",
        "icon-after-a-space": "none:icon",
        "icon-the-replacement-character": "none:icon",
        "close-with-a-title": "none:title",
        "open-with-an-icon": "none:icon",
        "op-unknown": "none:op",
        "op-in-capitals": "none:op",
        "at-zero": "none:at",
        "at-leading-zero": "none:at",
        "at-with-a-plus": "none:at",
        "at-the-largest": "new Lessons +18446744071911445215 \U0001f4da Lessons sets opened M1, named, state",
        "at-past-64-bits": "none:at",
        "at-of-21-digits": "none:at",
        "five-fields": "none:fields",
        "seven-fields": "none:fields",
        "id-in-capitals": "none:id",
        "id-all-zero": "none:id",
        "no-closing-bracket": "none:end",
        "behind-a-block": "none:prefix",
    },
    "fileIds": {
        "topic-file": "Lessons / ordinary",
        "topic-file-zero-id": "- / ordinary",
        "topic-file-version-2": "- / ordinary",
        "topic-file-in-a-person-chat": "- / ordinary",
        "album-item": "News / album 0 of 3, caption",
        "album-item-forwarded": "News / album 2 of 3, caption, forwarded",
        "album-item-general": "- / album 1 of 3, caption",
        "album-item-forwarded-general": "- / album 1 of 3, caption, forwarded",
        "album-bit-2-zero-id": "- / album 1 of 3, caption",
        "album-tag-that-does-not-read": "- / ordinary",
        "forwarded-file": "Lessons / forward of the file",
        "forwarded-file-general": "- / forward of the file",
        "circle": "QA / circle",
        "circle-forwarded": "QA / circle, forwarded",
        "circle-forwarded-general": "- / circle, forwarded",
        "random-id": "- / ordinary",
    },
    "packets": {
        "state": "43 state 1",
        "ask-holding-none": "43 ask 0",
        "topic-whole": "88 topic Lessons last",
        "topic-with-no-icon": "81 topic News",
        "topic-only-its-state": "77 topic QA",
        "topic-longest": "269 topic QA last",
        "topic-other-flag-bits": "88 topic Lessons",
    },
    "reads": {
        "state-of-42": "length",
        "state-of-44": "length",
        "ask-of-42": "length",
        "kind-0": "kind",
        "kind-4": "kind",
        "no-kind": "length",
        "topic-of-76": "length",
        "topic-one-byte-more": "length",
        "topic-one-byte-less": "length",
        "icon-length-65": "iconLength",
        "title-length-129": "titleLength",
        "record-zero-id": "id",
        "record-opened-with-no-key": "opened",
        "record-key-with-no-time": "opened",
        "record-named-with-no-title": "named",
        "record-title-with-no-time": "named",
        "record-icon-with-no-time": "named",
        "record-title-not-utf8": "named",
        "record-icon-a-letter": "named",
        "record-closed-2": "state",
        "record-closed-with-no-time": "state",
        "record-of-nothing": "empty",
        "version-1": "notThisPacket",
    },
    "take": {
        "event-live-founder": "taken",
        "event-live-moderator": "taken",
        "event-live-member": "dropped:role",
        "event-live-observer": "dropped:role",
        "event-live-role-not-known-yet": "dropped:role",
        "event-history-confirmed-moderator-online": "taken",
        "event-history-not-confirmed": "dropped:confirmed",
        "event-history-author-not-online": "dropped:role",
        "event-history-author-a-member-now": "dropped:role",
        "event-private": "dropped:private",
        "event-in-an-edit": "dropped:edit",
        "event-300-s-ahead": "taken",
        "event-301-s-ahead": "dropped:future",
        "event-at-the-largest": "dropped:future",
        "event-that-does-not-read": "notEvent:op",
        "topic-from-the-founder": "taken",
        "topic-from-a-moderator": "taken",
        "topic-from-a-member": "dropped:role",
        "topic-from-an-observer": "dropped:role",
        "topic-role-not-known-yet": "dropped:role",
        "topic-named-301-s-ahead": "dropped:future",
        "topic-state-at-the-largest": "dropped:future",
        "topic-300-s-ahead": "taken",
        "topic-that-does-not-read": "dropped:reads:state",
        "state-from-a-moderator": "taken",
        "state-from-a-member": "dropped:role",
    },
    "merge": {
        "edit-newer-holds": "opened - / named -50 Classes / state -",
        "edits-at-one-second-greater-title": "opened - / named +0 Lessons / state -",
        "edits-at-one-second-greater-icon": "opened - / named +0 #\ufe0f\u20e3 Lessons / state -",
        "close-and-open-at-one-second": "opened - / named - / state +0 closed",
        "two-new-at-one-second": "opened +0 M1 / named +0 Notes / state +0 open",
        "two-new-the-first-opens": "opened -90 M1 / named -10 News / state -10 open",
        "new-close-open": "opened -100 M1 / named -100 Lessons / state -10 open",
        "close-before-its-new-came": "opened -100 M1 / named -100 Lessons / state -50 closed",
        "rename-and-close-apart": "opened -100 M1 / named -20 Classes / state -30 closed",
        "the-same-twice": "opened -100 M1 / named -100 \U0001f4da Lessons / state -100 open",
    },
    "writeAt": {
        "new": 0,
        "edit-nothing-held": 0,
        "edit-held-earlier": 0,
        "edit-held-at-this-second": 1,
        "open-held-ahead-of-our-clock": 121,
        "close-held-at-this-second": 1,
        "edit-after-its-name-not-its-state": 0,
    },
    "digest": {
        "none": 0,
        "one": 1,
        "three": 3,
        "three-other-order": 3,
    },
    "limits": {
        "full-then-a-later-one": (["limit"], 100),
        "full-then-an-earlier-one": (["taken, T100 gone"], 100),
        "full-then-one-not-opened": (["limit"], 100),
        "not-opened-goes-first": (["taken, Stray gone"], 100),
        "of-two-opened-together-the-greater-id-goes": (["taken, ff00ff00ff00ff01 gone"], 100),
        "a-change-of-one-held": (["taken"], 100),
        "one-after-another": (["taken", "taken, Lessons gone"], 100),
    },
    "join": {
        "founder-holds": "state",
        "moderator-holds": "state",
        "moderator-holds-none": "nothing",
        "member-holds": "nothing",
        "peer-an-observer": "list",
        "peer-an-observer-none-held": "nothing",
        "made-member-from-observer": "state",
        "left-group": "nothing",
    },
    "ask": {
        "equal": [],
        "one-differs": ["m1"],
        "first-answer-settles": ["m1"],
        "first-answer-does-not": ["m1", "m2"],
        "no-answer-then-next": ["m1", "m2"],
        "three-at-most": ["m1", "m2", "m3"],
        "state-from-a-member": [],
    },
    "answer": {
        "none": [],
        "one": ["Lessons last"],
        "three": ["QA", "News", "Lessons last"],
        "a-hundred": (100, [0, 1]),
    },
    "rate": {
        "peer-twice-within-60": [0],
        "peer-again-after-60": [0, 1],
        "eleven-peers-a-minute": list(range(10)),
        "eleventh-after-the-minute": list(range(11)),
        "dropped-does-not-count": list(range(10)) + [11],
        "same-digest-not-answered": [1],
        "member-never": [],
    },
    "where": {
        "text-of-a-topic": "Lessons",
        "text-of-general": "general",
        "text-of-a-topic-not-held": "Stray, not held",
        "text-with-a-block-that-does-not-read": "general",
        "event": "News",
        "event-of-a-topic-not-held": "Stray, not held",
        "event-behind-a-block": "Lessons",
        "reply-quote-here": "Lessons",
        "reply-quote-here-in-general": "general",
        "reply-quote-not-here": "News",
        "reply-of-an-older-client": "News",
        "edit-with-another-block": "Lessons",
        "reaction": "News",
        "deletion": "general",
        "private-with-a-block": "none",
        "file-alone": "Lessons",
        "album-item": "News",
        "caption-of-an-album": "News",
        "line-of-a-forwarded-file": "Lessons",
        "circle-of-a-topic-not-held": "Stray, not held",
        "file-of-general": "general",
    },
    "placed": {
        "caption-of-a-history-photo-through-one-member": "News News",
        "caption-of-a-history-photo-through-two-members": "News Lessons",
        "a-history-photo-and-words-whose-author-is-proved": "News Lessons",
        "a-proved-photo-and-words-nobody-confirmed": "News Lessons",
        "a-proved-photo-and-proved-words-through-two-members": "News News",
        "a-history-photo-and-its-words-kept-without-the-member": "News Lessons",
        "the-caption-of-a-history-album-through-one-member": "News News News",
        "the-line-of-a-forwarded-photo": "News News",
        "the-line-of-a-history-photo-kept-without-the-member": "News News",
        "the-line-of-a-history-photo-through-two-members": "News Lessons",
        "a-reply-to-a-row-nobody-confirmed": "News Lessons",
        "a-reply-to-a-row-of-the-history-whose-author-is-proved": "News News",
        "a-reply-whose-message-nobody-confirmed-beside-another-of-its-author": "News QA Lessons",
        "a-reply-naming-nobody-to-a-message-confirmed-here": "News News",
        "a-reply-whose-message-is-private-beside-another-of-its-author": "none QA Lessons",
        "a-reply-naming-a-member-over-the-same-words-of-another": "QA QA",
        "a-reply-to-a-photo-with-a-caption-beside-the-same-words-of-its-author": "QA News News News",
        "words-that-came-before-their-photo": "News QA News",
        "the-caption-of-a-photo-stored-before-the-topics": "general general",
        "the-line-of-a-file-stored-before-the-topics": "general general",
        "a-reply-to-a-message-stored-before-the-topics": "general general",
    },
    "rows": {
        "general-only": ["general"],
        "held-by-latest": ["general", "Lessons", "News"],
        "held-with-no-message-by-its-opening": ["general", "News", "Lessons"],
        "held-at-one-time-smaller-id": ["general", "QA", "Lessons"],
        "held-with-no-time-at-all": ["general", "QA", "Lessons"],
        "not-held-after-held": ["general", "Lessons", "Stray"],
        "not-held-by-latest-then-id": ["general", "News", "QA", "Stray"],
        "room-for-two-of-five": (101, ["T1", "00000000000000f4", "00000000000000f3"]),
        "no-room-with-a-hundred": (101, ["T3", "T2", "T1"]),
    },
    "oldView": {
        "plain": "Hello",
        "mentions": "Hi @amina +1 mention",
        "reply": "my reply",
        "reply-then-mentions": "@amina see above +1 mention",
        "forward-line": "\u21aa Amina\nThe sea at dawn",
        "caption": "The sea at dawn",
        "event-new": "New topic: «Lessons»",
        "event-close-ru": "Тема закрыта: «Уроки»",
        "event-title-with-a-footer": "New topic: «QA»",
        "block-with-nothing-after": "unknownFormat",
        "block-in-capitals": "Hello",
    },
    "push": {
        "text-of-a-topic": "tid tt 284 bytes",
        "text-of-general": "- - 230 bytes",
        "text-of-a-topic-the-sender-has-no-title-of": "tid - 253 bytes",
        "photo-of-a-topic": "tid tt 245 bytes",
        "title-of-60-characters": "tid tt 309 bytes",
        "over-900": "tid tt 1380 bytes; tt dropped, b cut to 70: 900 bytes",
        "over-900-a-forwarded-photo": "tid tt 984 bytes; tt dropped: 784 bytes",
        "receiver-holds-the-title": "Lessons",
        "receiver-holds-none-takes-tt": "Lessons",
        "receiver-holds-none-no-tt": "Unnamed topic",
        "general": None,
    },
}


def event_words(expect):
    event = expect["event"]
    if event is None:
        return "none:" + expect["reason"]
    return "%s %s %+d %s %s" % (event["op"], name_of(bytes.fromhex(event["topic"])), event["at"] - NOW,
                                event["icon"] or "-", event["title"] if event["title"] is not None else "-")


def set_words(sets):
    """The parts that a record holds, as BY_HAND names them: the opener by its name."""
    _, topic = read_record(bytes.fromhex(sets))
    words = []
    if topic["opened"] is not None:
        words.append("opened " + KEY_NAMES[topic["opened"][1]])
    words += [part for part in ("named", "state") if topic[part] is not None]
    return ", ".join(words)


def file_words(expect):
    today = expect["today"]
    words = today["kind"]
    if today["kind"] == "album":
        words = "album %d of %d" % (today["index"], today["count"])
        words += ", caption" if today["caption"] else ""
        words += ", forwarded" if today["forwarded"] else ""
    elif today["kind"] == "forward":
        words = "forward of the file" if today["index"] == 0 else "forward of its line"
    elif today["kind"] == "circle":
        words = "circle" + (", forwarded" if today["forwarded"] else "")
    topic = expect["topic"]
    return "%s / %s" % (name_of(bytes.fromhex(topic)) if topic else "-", words)


def part_words(topic):
    opened, named, state = topic["opened"], topic["named"], topic["state"]
    words = ["opened %+d %s" % (opened[0] - NOW, KEY_NAMES[bytes.fromhex(opened[1])]) if opened else "opened -"]
    if named:
        icon = named[1] + " " if named[1] else ""
        words.append("named %+d %s%s" % (named[0] - NOW, icon, bytes.fromhex(named[2]).decode("utf-8")))
    else:
        words.append("named -")
    words.append("state %+d %s" % (state[0] - NOW, state[1]) if state else "state -")
    return " / ".join(words)


def row_name(topic):
    return topic if topic == "general" else name_of(bytes.fromhex(topic))


def summary(kind, case):
    """What BY_HAND says of a case."""
    expect = case["expect"]
    if kind == "blocks":
        if expect["topic"] is None:
            return "none:" + expect["reason"]
        return name_of(bytes.fromhex(expect["topic"])) + "|" + expect["rest"]
    if kind == "events":
        words = event_words(expect)
        if expect["event"] is not None:
            words += " sets " + set_words(expect["sets"])
        if "write" in case:
            words += " / " + case["text"].split("\n", 1)[1]
        return words
    if kind == "fileIds":
        return file_words(expect)
    if kind == "packets":
        if expect["kind"] != "topic":
            return "%d %s %d" % (case["length"], expect["kind"], expect["count"])
        return "%d topic %s%s" % (case["length"], name_of(bytes.fromhex(expect["id"])),
                                  " last" if expect["last"] else "")
    if kind == "reads":
        return expect["reason"]
    if kind == "take":
        return expect["outcome"] + (":" + expect["reason"] if "reason" in expect else "")
    if kind == "merge":
        return part_words(expect["topic"])
    if kind == "writeAt":
        return expect - case["now"]
    if kind == "digest":
        return expect["count"]
    if kind == "limits":
        steps = []
        for step in expect["steps"]:
            words = step["outcome"]
            if step["gone"] is not None:
                words += ", %s gone" % name_of(bytes.fromhex(step["gone"]))
            steps.append(words)
        return steps, expect["count"]
    if kind == "answer":
        if isinstance(expect, dict):
            return expect["packets"], expect["lastFlags"]
        out = []
        for packet in expect:
            fields, _ = read_packet(bytes.fromhex(packet))
            out.append(name_of(fields["id"]) + (" last" if fields["last"] else ""))
        return out
    if kind == "rate":
        return [index for index, answered in enumerate(expect) if answered]
    if kind == "where":
        topic = expect["standsIn"]
        if topic in ("none", "general"):
            return topic
        return name_of(bytes.fromhex(topic)) + ("" if expect["held"] else ", not held")
    if kind == "placed":
        return " ".join(topic if topic in ("none", "general") else name_of(bytes.fromhex(topic))
                        for topic in expect["standsIn"].values())
    if kind == "rows":
        if isinstance(expect, dict):
            return expect["count"], [row_name(topic) for topic in expect["last"]]
        return [row_name(topic) for topic in expect]
    if kind == "oldView":
        if expect["unknownFormat"]:
            return "unknownFormat"
        mentions = len(expect["mentions"])
        return expect["words"] + (" +%d mention%s" % (mentions, "" if mentions == 1 else "s") if mentions else "")
    if kind == "push":
        if "topicTitle" in expect:
            return expect["topicTitle"]
        fields = expect["fields"]
        words = "%s %s %d bytes" % ("tid" if "tid" in fields else "-", "tt" if "tt" in fields else "-",
                                    expect["bytes"])
        if expect["done"]:
            words += "; %s: %d bytes" % (", ".join(expect["done"]), expect["leftBytes"])
        return words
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
            "now": NOW, "seed": SEED.decode("ascii"), "blockPrefix": BLOCK_PREFIX, "blockBytes": BLOCK_BYTES,
            "eventPrefix": EVENT_PREFIX, "ops": list(OPS), "titleMaxBytes": TITLE_MAX_BYTES,
            "iconMaxBytes": ICON_MAX_BYTES, "iconAscii": ICON_ASCII, "atMaxDigits": AT_MAX_DIGITS,
            "clockSlackSeconds": CLOCK_SLACK_SECONDS, "limitTopics": LIMIT_TOPICS,
            "magic": hexed(MAGIC), "version": VERSION, "packet": PKT_TOPICS,
            "kinds": {name: value for value, name in PACKET_KINDS.items()},
            "stateSize": STATE_SIZE, "topicFixedSize": TOPIC_FIXED_SIZE, "offsetIconLength": OFFSET_ICON_LENGTH,
            "flagLast": FLAG_LAST, "digestLabel": DIGEST_LABEL.decode("ascii"), "emptyDigest": hexed(digest([])),
            "joinDelaySeconds": JOIN_DELAY_SECONDS, "joinJitterSeconds": JOIN_JITTER_SECONDS,
            "askWaitSeconds": ASK_WAIT_SECONDS, "asksPerJoin": ASKS_PER_JOIN,
            "answerPeerSeconds": ANSWER_PEER_SECONDS, "answersPerMinute": ANSWERS_PER_MINUTE,
            "tags": {"topic": hexed(TAG_TOPIC), "album": hexed(TAG_ALBUM), "forward": hexed(TAG_FORWARD),
                     "circle": hexed(TAG_CIRCLE)},
            "topicBits": {"album": [ALBUM_TOPIC_BIT, ALBUM_TOPIC_AT], "forward": [FORWARD_TOPIC_BIT, FORWARD_TOPIC_AT],
                          "circle": [CIRCLE_TOPIC_BIT, CIRCLE_TOPIC_AT]},
            "previewMaxBytes": PREVIEW_MAX_BYTES, "previewTitleChars": PREVIEW_TITLE_CHARS,
            "previewDroppedWhole": list(DROPPED_WHOLE), "previewCut": list(CUT_IN_ORDER),
            "wireLanguages": list(WIRE_LANGUAGES), "sentences": SENTENCES, "unnamed": UNNAMED,
            "keys": {name: hexed(value) for value, name in KEY_NAMES.items()},
            "fillOpener": hexed(FILL_OPENER), "eventAuthor": hexed(EVENT_AUTHOR), "gid": hexed(GID),
            "topics": {name: topic.hex() for topic, name in TOPIC_NAMES.items()},
        },
        "blocks": checked("blocks", block_cases()),
        "events": checked("events", event_cases()),
        "fileIds": checked("fileIds", file_cases()),
        "packets": checked("packets", packet_cases()),
        "reads": checked("reads", read_cases()),
        "take": checked("take", take_cases()),
        "merge": checked("merge", merge_cases()),
        "writeAt": checked("writeAt", write_at_cases()),
        "digest": checked("digest", digest_cases()),
        "limits": checked("limits", limit_cases()),
        "join": checked("join", join_cases()),
        "ask": checked("ask", ask_cases()),
        "answer": checked("answer", answer_cases()),
        "rate": checked("rate", rate_cases()),
        "where": checked("where", where_cases()),
        "placed": checked("placed", placed_cases()),
        "rows": checked("rows", row_cases()),
        "oldView": checked("oldView", old_view_cases()),
        "push": checked("push", push_cases()),
    }


def text_of_vectors():
    return json.dumps(vectors(), ensure_ascii=False, indent=1) + "\n"


# ---------------------------------------------------------------------------------------------------------------
# The self-test: each mutant makes the reference wrong in one way, and --check must catch it.


def read_block_upper(text):
    if text.startswith(BLOCK_PREFIX) and len(text) >= 23 and text[22] == "]":
        digits = text[6:22].lower()
        if all(character in HEX_DIGITS for character in digits) and digits != "0" * 16:
            rest = text[23:]
            return bytes.fromhex(digits), None, rest[1:] if rest.startswith("\n") else rest
    return ORIGINAL["read_block"](text)


def read_block_keeps_line_feed(text):
    topic, reason, rest = ORIGINAL["read_block"](text)
    return (topic, reason, "\n" + rest) if topic is not None and text[23:24] == "\n" else (topic, reason, rest)


def unb64_lenient(text):
    try:
        return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))
    except ValueError:
        return None


def read_at_leading_zero(text):
    if text and all(character in "0123456789" for character in text) and int(text) and int(text) < 1 << 64:
        return int(text)
    return None


def icon_any_ascii(text):
    return text == "" or (len(text.encode("utf-8")) <= ICON_MAX_BYTES
                          and not any(is_control(ord(character)) for character in text))


def write_event_title_on_close(topic, op, at, icon, title, language, held_title=None):
    if op in NAMING_OPS:
        return ORIGINAL["write_event"](topic, op, at, icon, title, language, held_title)
    block = "[KQ|tc|%s|%s|%d||%s]" % (topic.hex(), op, at, b64(held_title or b""))
    return block + "\n" + sentence(op, held_title, language)


def named_newer_smaller_bytes(held, came):
    if held is None or came is None:
        return came if held is None else held
    return max(held, came, key=lambda part: (part[0], [-byte for byte in named_bytes(part)]))


def state_newer_open_wins(held, came):
    if held is None or came is None:
        return came if held is None else held
    return max(held, came, key=lambda part: (part[0], not part[1]))


def opened_newer_greater_key(held, came):
    if held is None or came is None:
        return came if held is None else held
    return min(held, came, key=lambda part: (part[0], [-byte for byte in part[1]]))


def opened_newer_later_wins(held, came):
    if held is None or came is None:
        return came if held is None else held
    return max(held, came)


def keep_rank_smallest_goes(ident, topic):
    rank = ORIGINAL["keep_rank"](ident, topic)
    return (-rank[0], ident)


def take_event_unconfirmed(case):
    return ORIGINAL["take_event"](dict(case, confirmed=True))


def take_event_any_role(case):
    return ORIGINAL["take_event"](dict(case, role="moderator" if case["role"] == "observer" else case["role"]))


def write_at_no_step(case):
    if case["op"] == "new":
        return case["now"]
    return max(case["now"], case.get("namedAt" if case["op"] == "edit" else "stateAt") or 0)


def join_observer_state(case):
    return "state" if ORIGINAL["join"](case) == "list" else ORIGINAL["join"](case)


def answer_packets_descending(store):
    packets = ORIGINAL["answer_packets"](store)
    return [packet[:9] + bytes([FLAG_LAST if index == len(packets) - 1 else 0]) + packet[10:]
            for index, packet in enumerate(reversed(packets))]


def stands_in_block_first(message):
    if message.get("quoted") is not None and not message.get("private", False):
        topic, _, _ = read_block(message["text"])
        if topic is not None:
            return topic.hex()
    return ORIGINAL["stands_in"](message)


def rows_not_held_first(case):
    shown = ORIGINAL["rows"](case)
    held = {item["id"] for item in case.get("held", [])}
    if "fill" in case:
        held |= {ident.hex() for ident in filled(case["fill"])}
    return shown[:1] + [topic for topic in shown[1:] if topic not in held] + [t for t in shown[1:] if t in held]


def old_view_last_bracket(text):
    if text.startswith(BLOCK_PREFIX) or text.startswith(EVENT_PREFIX):
        rest = clean(text[text.rfind("]") + 1:])
        return {"reply": False, "unknownFormat": rest == "", "words": rest, "mentions": []}
    return ORIGINAL["old_view"](text)


def file_topic_album_bit_1(raw, chat="group"):
    if chat == "group" and raw[:4] == TAG_ALBUM and read_today(raw)["kind"] == "album":
        return raw[16:24] if raw[15] & 0x02 and raw[16:24] != bytes(8) else None
    return ORIGINAL["file_topic"](raw, chat)


def circle_id_topic_first(length_ms, side, random20, forward=None, topic=None):
    made = bytearray(ORIGINAL["circle_id"](length_ms, side, random20, forward, topic))
    if topic is not None:
        made[12:20] = topic
    return bytes(made)


def event_record_edit_reopens(fields, author):
    record = ORIGINAL["event_record"](fields, author)
    if fields["op"] == "edit":
        record["state"] = (fields["at"], False)
    return record


def digest_unsorted(records):
    hasher = hashlib.sha256(DIGEST_LABEL)
    for record in reversed(records):
        hasher.update(record)
    return hasher.digest()


def caption_of_any_proof(one):
    same_proof = replies.same_proof
    replies.same_proof = lambda file, text: True
    try:
        return replies.shown_by(one)
    finally:
        replies.same_proof = same_proof


def line_owner_none(one, row):
    return None


def line_owner_by_the_proof_of_a_caption(one, row):
    file = ORIGINAL["line_owner"](one, row)
    if file is None:
        return None
    return file if replies.same_proof(next(each for each in one["log"] if each["row"] == file), row) else None


def by_itself(row):
    """Where a row would stand by what it carries alone: a file by the topic of its id, a text by its block."""
    if row["kind"] != "text":
        topic = file_topic(bytes.fromhex(row["fileId"]))
        return topic.hex() if topic is not None else "general"
    return row["block"] or "general"


def caption_place_by_the_id(stored, file, places):
    return by_itself(next(each for each in stored if each["row"] == file))


def line_place_by_the_id(stored, file, places):
    return by_itself(next(each for each in stored if each["row"] == file))


def quoted_place_by_itself(stored, quoted, places):
    return by_itself(quoted)


def quoted_row_not_confirmed_too(one, head):
    row = replies.found(one, head, replies.words_of, replies.near(one, head))
    return row if row and not row.get("private") else None


def quoted_row_private_too(one, head):
    row = replies.found(one, head, replies.words_of, replies.near(one, head))
    return row if row and row["confirmed"] else None


def quoted_row_among_the_quoted_alone(one, head):
    rows = [row for row in replies.near(one, head) if row["confirmed"] and not row.get("private")]
    return replies.found(one, head, replies.words_of, rows)


def quoted_row_of_the_named_author_alone(one, head):
    rows = [row for row in replies.near(one, head) if head["author"] is None or row["author"] == head["author"]]
    row = replies.found(one, head, replies.words_of, rows)
    return row if row and row["confirmed"] and not row.get("private") else None


def quoted_row_pictures_say_nothing(one, head):
    row = replies.found(one, head, replies.own_words, replies.near(one, head))
    return row if row and row["confirmed"] and not row.get("private") else None


def quoted_row_named_only(one, head):
    return None if head["author"] is None else ORIGINAL["quoted_row"](one, head)


def quoted_row_by_the_times_of_the_rows(one, head):
    by_time = sorted(one["log"], key=lambda row: (row["ms"], row["row"]))
    return ORIGINAL["quoted_row"](dict(one, log=by_time), head)


MUTANTS = [
    ("a block in capitals is read", {"read_block": read_block_upper}),
    ("the line feed after a block is kept", {"read_block": read_block_keeps_line_feed}),
    ("a title in any base64", {"unb64": unb64_lenient}),
    ("a title of 129 bytes", {"TITLE_MAX_BYTES": 129}),
    ("an `at` with a leading zero", {"read_at": read_at_leading_zero}),
    ("an icon of any ASCII", {"icon_ok": icon_any_ascii}),
    ("an icon of 68 bytes", {"ICON_MAX_BYTES": 68}),
    ("close writes the title", {"write_event": write_event_title_on_close}),
    ("an edit reopens", {"event_record": event_record_edit_reopens}),
    ("at one time the smaller name", {"named_newer": named_newer_smaller_bytes}),
    ("at one time open", {"state_newer": state_newer_open_wins}),
    ("at one time the greater opener", {"opened_newer": opened_newer_greater_key}),
    ("the later opening", {"opened_newer": opened_newer_later_wins}),
    ("past the limit the earliest goes", {"keep_rank": keep_rank_smallest_goes}),
    ("a limit of 101", {"LIMIT_TOPICS": 101}),
    ("600 s of slack", {"CLOCK_SLACK_SECONDS": 600}),
    ("an event of the history not confirmed", {"take_event": take_event_unconfirmed}),
    ("an event of an observer", {"take_event": take_event_any_role}),
    ("a writer at what it holds", {"write_at": write_at_no_step}),
    ("another label of the digest", {"DIGEST_LABEL": b"KQ topics 2"}),
    ("the digest unsorted", {"digest": digest_unsorted}),
    ("an observer gets the state", {"join": join_observer_state}),
    ("an answer in descending order", {"answer_packets": answer_packets_descending}),
    ("two asks of a peer a minute", {"ANSWER_PEER_SECONDS": 30}),
    ("a reply by its block", {"stands_in": stands_in_block_first}),
    ("ids not held first", {"rows": rows_not_held_first}),
    ("the old view after the last bracket", {"old_view": old_view_last_bracket}),
    ("the topic of an album in bit 1", {"file_topic": file_topic_album_bit_1}),
    ("the topic of a circle over its forward id", {"circle_id": circle_id_topic_first}),
    ("tt dropped last", {"DROPPED_WHOLE": ("fc", "ac", "tt")}),
    ("a preview title of 60 characters", {"PREVIEW_TITLE_CHARS": 60}),
    ("a state of 44 bytes", {"STATE_SIZE": 44}),
    ("a caption whatever the proofs", {"caption_of": caption_of_any_proof}),
    ("a line by the block of its text", {"line_owner": line_owner_none}),
    ("a line by the proofs of a caption", {"line_owner": line_owner_by_the_proof_of_a_caption}),
    ("a reply to a message nobody confirmed", {"quoted_row": quoted_row_not_confirmed_too}),
    ("a reply to a private message", {"quoted_row": quoted_row_private_too}),
    ("a head found among the messages it may quote alone", {"quoted_row": quoted_row_among_the_quoted_alone}),
    ("a head that names nobody quotes nothing", {"quoted_row": quoted_row_named_only}),
    ("a head found among the messages of the author it names alone",
     {"quoted_row": quoted_row_of_the_named_author_alone}),
    ("a picture quoted by no words", {"quoted_row": quoted_row_pictures_say_nothing}),
    ("a picture quoted by the words its time puts after it", {"quoted_row": quoted_row_by_the_times_of_the_rows}),
    ("a caption by the topic of its file's id", {"caption_place": caption_place_by_the_id}),
    ("a line by the topic of its file's id", {"line_place": line_place_by_the_id}),
    ("a reply by what the message it quotes carries", {"quoted_place": quoted_place_by_itself}),
]
ORIGINAL = {}


def self_test(path):
    """Every mutant must make the vectors fail or differ from the file; the file must be what the reference
    writes; and a file changed by one character must differ too."""
    module = sys.modules[__name__]
    with open(path, encoding="utf-8") as handle:
        kept = handle.read()
    if text_of_vectors() != kept:
        print("%s is not what build_topic_vectors.py writes" % path, file=sys.stderr)
        return 1
    faults = []
    for name, changes in MUTANTS:
        saved = {attribute: getattr(module, attribute) for attribute in changes}
        ORIGINAL.clear()
        ORIGINAL.update(saved)
        for attribute, value in changes.items():
            setattr(module, attribute, value)
        try:
            caught = text_of_vectors() != kept
        except (SystemExit, Exception):
            caught = True
        finally:
            for attribute, value in saved.items():
                setattr(module, attribute, value)
        if not caught:
            faults.append(name)
    for old, new in (('"rest": "Hello"', '"rest": "Hello "'), ('"count": 100', '"count": 99')):
        if old not in kept or kept.replace(old, new, 1) == kept:
            faults.append("the file has no %s to change" % old)
    if faults:
        print("--check would not catch: " + "; ".join(faults), file=sys.stderr)
        return 1
    print("%d mutants caught" % len(MUTANTS))
    return 0


def main(argv):
    files = [arg for arg in argv[1:] if not arg.startswith("--")] or [
        str(Path(__file__).with_name("topic_vectors.json"))]
    if "--self-test" in argv:
        return max(self_test(path) for path in files)
    text = text_of_vectors()
    for path in files:
        if "--check" in argv:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_topic_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8", newline="\n") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
