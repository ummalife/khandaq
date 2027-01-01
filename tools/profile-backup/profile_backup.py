#!/usr/bin/env python3
"""The encrypted backup of a whole profile (docs/PROFILE-BACKUP.md, PRF-02): the reference every client is ported from.

One file, `.kbk`, made and read the same way by Android, iOS and the desktop. Version 2 (scheme byte 2) is the one
every client writes: Argon2id v1.3 and HKDF-SHA256 make the keys from the password, XChaCha20-Poly1305 (IETF) seals the
content in chunks of 64 KiB, and the content is a run of sections (the identity, the appearance, the chats, the
files). Version 1 (scheme byte 1) is the backup Android writes until it writes version 2 (PBKDF2-HMAC-SHA256 and
AES-256-GCM over its own database): only Android restores it, and this file reads and writes it so that its layout
stays pinned.

Standard library only. Argon2id, XChaCha20-Poly1305 and HKDF come from tools/spaces/spaces_reference.py (the lock's
reference, written out by hand), AES-256-GCM is written out below for version 1; libsodium, when found, is only a
second opinion in build_profile_backup_vectors.py.

    python3 -I tools/profile-backup/profile_backup.py --show FILE PASSWORD    reads a backup and prints what it holds
"""
from __future__ import annotations

import hashlib
import hmac
import importlib.util
import json
import struct
import sys
from pathlib import Path
from typing import Optional

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True


def _load(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


# The lock's primitives, the same code the lock vectors come from (docs/DESIGN-spaces.md 5.2, 5.4).
spaces = _load("spaces_reference", HERE.parent / "spaces" / "spaces_reference.py")
# The periods of auto-delete and whether a backup holds a message, as its vectors say (docs/AUTO-DELETE.md 1, 8).
auto_delete = _load("auto_delete_reference", HERE.parent / "auto-delete" / "build_auto_delete_vectors.py")

# ---- the container ------------------------------------------------------------------------------------------------

MAGIC = b"KHQBK1\n"
SCHEME_V1 = 1
SCHEME_V2 = 2
EXTENSION = ".kbk"

# Version 2: the header is 64 bytes, every byte of it bound to every chunk.
HEADER_SIZE = 64
SALT_SIZE = 16
PREFIX_SIZE = 16
CHECK_SIZE = 16
CHUNK = 65536
TAG = 16
# What a client writes (the lock vault's parameters, docs/DESIGN-spaces.md 5.2) and what a reader takes: libsodium's
# own floor (crypto_pwhash_argon2id_OPSLIMIT_MIN, MEMLIMIT_MIN) up to a ceiling that keeps a made-up header from
# asking a phone for more memory than it has.
T_WRITE, M_WRITE_KIB = 3, 64 * 1024
T_MIN, T_MAX = 1, 10
M_MIN_KIB, M_MAX_KIB = 8, 256 * 1024
DATA_INFO = b"khandaq backup v2 data"
CHECK_INFO = b"khandaq backup v2 check"

# Version 1 (Android's until it writes version 2, BackupHelper.java), as its reader takes it.
V1_ITERS_WRITE = 210_000
V1_ITERS_MIN, V1_ITERS_MAX = 10_000, 10_000_000
V1_FIELD_MAX = 1024 * 1024
V1_HEADER_MAX = 128 * 1024 * 1024
V1_TOX_MAX = 64 * 1024 * 1024


class Refused(Exception):
    """A file that is not restored. code is one of: not_backup, android_v1, newer, wrong_password, damaged."""

    def __init__(self, code: str, detail: Optional[str] = None):
        super().__init__(code)
        self.code = code
        self.detail = detail


def kind_of_file(head: bytes) -> str:
    """What Import profile does with a file, from its first bytes alone: "backup" (MAGIC), "save" (a plain Tox save),
    "encrypted_save" (toxencryptsave), else "unknown". Nothing else of the file is read for this."""
    if head[:len(MAGIC)] == MAGIC:
        return "backup"
    if head[:8] == b"toxEsave":
        return "encrypted_save"
    if head[:8] == SAVE_HEADER:
        return "save"
    return "unknown"


def scheme_of(data: bytes) -> int:
    """The scheme byte of a backup, or -1 when the file is too short to have one."""
    if len(data) < len(MAGIC) + 1 or data[:len(MAGIC)] != MAGIC:
        return -1
    return data[len(MAGIC)]


# ---- version 2: keys ---------------------------------------------------------------------------------------------

def keys(password: str, salt: bytes, t: int, m_kib: int, x: Optional[bytes] = None) -> dict:
    """X = Argon2id(NFC UTF-8 password, salt, t, m KiB, p = 1, 32 bytes); the key of the chunks and the check of the
    password are HKDF-SHA256 of X (empty salt) under their own labels. x short-cuts the Argon2id run (tests)."""
    if x is None:
        x = spaces.argon2id(spaces.normalize_password(password), salt, t, m_kib)
    return {"x": x, "data": spaces.hkdf_sha256(x, DATA_INFO, 32),
            "check": spaces.hkdf_sha256(x, CHECK_INFO, CHECK_SIZE)}


def header(t: int, m_kib: int, salt: bytes, prefix: bytes, check: bytes) -> bytes:
    if len(salt) != SALT_SIZE or len(prefix) != PREFIX_SIZE or len(check) != CHECK_SIZE:
        raise ValueError("header fields")
    made = MAGIC + bytes([SCHEME_V2]) + struct.pack(">II", t, m_kib) + salt + prefix + check
    assert len(made) == HEADER_SIZE
    return made


def read_header(data: bytes) -> dict:
    """The fields of a version 2 header, before any password: refused as newer or damaged by its bytes alone."""
    scheme = scheme_of(data)
    if scheme < 0:
        raise Refused("not_backup")
    if scheme == SCHEME_V1:
        raise Refused("android_v1")
    if scheme != SCHEME_V2:
        raise Refused("newer", "scheme")
    if len(data) < HEADER_SIZE:
        raise Refused("damaged", "header")
    t, m_kib = struct.unpack(">II", data[8:16])
    if not (T_MIN <= t <= T_MAX and M_MIN_KIB <= m_kib <= M_MAX_KIB):
        raise Refused("damaged", "kdf")
    return {"t": t, "m": m_kib, "salt": data[16:32], "prefix": data[32:48], "check": data[48:64],
            "bytes": data[:HEADER_SIZE]}


def nonce(prefix: bytes, index: int) -> bytes:
    return prefix + struct.pack(">Q", index)


def seal(content: bytes, password: str, salt: bytes, prefix: bytes, t: int = T_WRITE, m_kib: int = M_WRITE_KIB,
         x: Optional[bytes] = None) -> bytes:
    """A whole version 2 file: the header, then the content in chunks of 64 KiB. A chunk is its flag (0 another
    follows, 1 the last), the length of its plain text (u32, big endian) and the sealed text (the plain text and its
    tag of 16 bytes); nonce = prefix || u64 index, associated data = the header || the flag. The last chunk holds
    0 to 65536 bytes, every other exactly 65536; an empty content is one empty last chunk."""
    k = keys(password, salt, t, m_kib, x)
    head = header(t, m_kib, salt, prefix, k["check"])
    out = [head]
    pieces = [content[i:i + CHUNK] for i in range(0, len(content), CHUNK)] or [b""]
    if len(content) and len(content) % CHUNK == 0:
        pieces.append(b"")
    for index, piece in enumerate(pieces):
        flag = 1 if index == len(pieces) - 1 else 0
        sealed = spaces.xchacha_seal(k["data"], nonce(prefix, index), piece, head + bytes([flag]))
        out.append(bytes([flag]) + struct.pack(">I", len(piece)) + sealed)
    return b"".join(out)


def open_content(data: bytes, password: str, x: Optional[bytes] = None) -> bytes:
    """The content of a version 2 file, or Refused. The password is checked before any chunk; then every chunk in
    turn, its flag, its length and its place; the file must end right after the last chunk."""
    head = read_header(data)
    k = keys(password, head["salt"], head["t"], head["m"], x)
    if not hmac.compare_digest(k["check"], head["check"]):
        raise Refused("wrong_password")
    out = []
    at, index = HEADER_SIZE, 0
    while True:
        if at + 5 > len(data):
            raise Refused("damaged", "truncated")
        flag = data[at]
        (length,) = struct.unpack(">I", data[at + 1:at + 5])
        if flag not in (0, 1) or length > CHUNK or (flag == 0 and length != CHUNK):
            raise Refused("damaged", "chunk")
        end = at + 5 + length + TAG
        if end > len(data):
            raise Refused("damaged", "truncated")
        plain = spaces.xchacha_open(k["data"], nonce(head["prefix"], index), data[at + 5:end],
                                    head["bytes"] + bytes([flag]))
        if plain is None:
            raise Refused("damaged", "chunk %d" % index)
        out.append(plain)
        at, index = end, index + 1
        if flag == 1:
            break
    if at != len(data):
        raise Refused("damaged", "trailing")
    return b"".join(out)


# ---- version 2: sections -----------------------------------------------------------------------------------------

SECTION_HEAD = 10
NEEDED = 0x01
KINDS = {1: "meta", 2: "identity", 3: "profile", 4: "avatar", 5: "appearance", 6: "chat-looks", 7: "chat-picture",
         8: "chat", 9: "file"}
KIND_OF = {name: kind for kind, name in KINDS.items()}
# The largest body a reader takes for a section before it reads it (a file has no cap of its own: its length is
# what the file holds).
SECTION_MAX = {1: 64 * 1024, 2: 64 * 1024 * 1024, 3: 4 * 1024 * 1024, 4: 1024 * 1024, 5: 2162688,
               6: 4 * 1024 * 1024, 7: 64 + 2 * 1024 * 1024}
FORMAT = "khandaq-backup"
SAVE_HEADER = bytes.fromhex("000000001f1bed15")


def section(kind: int, body: bytes, needed: bool = False) -> bytes:
    """kind (u8), flags (u8, bit 0 = a reader that does not know the kind must refuse the file), length (u64, big
    endian), body."""
    return bytes([kind, NEEDED if needed else 0]) + struct.pack(">Q", len(body)) + body


def split_sections(content: bytes) -> list:
    """The sections of a content in their order: [(kind, flags, body)], or Refused("damaged") for one that runs past
    the end."""
    out, at = [], 0
    while at < len(content):
        if at + SECTION_HEAD > len(content):
            raise Refused("damaged", "section head")
        kind, flags = content[at], content[at + 1]
        (length,) = struct.unpack(">Q", content[at + 2:at + 10])
        if kind in SECTION_MAX and length > SECTION_MAX[kind]:
            raise Refused("damaged", "%s too large" % KINDS[kind])
        if at + SECTION_HEAD + length > len(content):
            raise Refused("damaged", "section length")
        out.append((kind, flags, content[at + SECTION_HEAD:at + SECTION_HEAD + length]))
        at += SECTION_HEAD + length
    return out


# ---- JSON as every section reads it --------------------------------------------------------------------------------

JSON_DEPTH_MAX = 16
LINE_MAX = 256 * 1024
SAFE_INTEGER = (1 << 53) - 1


def _depth(data: bytes) -> int:
    depth = deepest = 0
    in_string = escaped = False
    for byte in data:
        if in_string:
            if escaped:
                escaped = False
            elif byte == 0x5C:
                escaped = True
            elif byte == 0x22:
                in_string = False
        elif byte == 0x22:
            in_string = True
        elif byte in (0x5B, 0x7B):
            depth += 1
            deepest = max(deepest, depth)
        elif byte in (0x5D, 0x7D):
            depth -= 1
    return deepest


def parse_object(data: bytes, what: str) -> dict:
    """A JSON object read as untrusted input: UTF-8 without a byte order mark, nesting at most 16 deep (counted over
    the bytes before any parser runs), no NaN or Infinity, the last of two equal keys kept (as json.loads,
    JSONSerialization, QJsonDocument and android.util.JsonReader keep it), an object at the top."""
    if _depth(data) > JSON_DEPTH_MAX:
        raise Refused("damaged", what + " depth")
    try:
        text = data.decode("utf-8", errors="strict")
    except UnicodeDecodeError:
        raise Refused("damaged", what + " utf8")
    if text.startswith("﻿"):
        raise Refused("damaged", what + " bom")

    def no_constant(name):
        raise ValueError(name)

    try:
        obj = json.loads(text, parse_constant=no_constant)
    except ValueError:
        raise Refused("damaged", what + " json")
    if not isinstance(obj, dict):
        raise Refused("damaged", what + " not an object")
    return obj


def dump(obj) -> bytes:
    """JSON as the reference writes it: keys in the order given, no spaces, characters outside ASCII as they are."""
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode("utf-8")


def _integer(value, low: int, high: int) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and low <= value <= high


def _text(value, max_bytes: int, empty: bool = False) -> bool:
    if not isinstance(value, str) or (value == "" and not empty):
        return False
    return not any(0xD800 <= ord(ch) <= 0xDFFF for ch in value) and len(value.encode("utf-8")) <= max_bytes


HEX64 = frozenset("0123456789ABCDEF")


def _key(value) -> bool:
    """A public key, a group's chat id or a hash of a file: 64 hexadecimal digits in upper case."""
    return isinstance(value, str) and len(value) == 64 and set(value) <= HEX64


def _hashed(value) -> bool:
    """A key by its hash (docs/PROFILE-BACKUP.md 5.6): 32 hexadecimal digits in upper case."""
    return isinstance(value, str) and len(value) == 32 and set(value) <= HEX64


def hashed_key(key: str) -> str:
    """The hash of a key as the desktop and iOS keep it in their local stores: the first 16 bytes of SHA-256 over the
    key in upper case, as hexadecimal (upper case here)."""
    return hashlib.sha256(key.upper().encode("ascii")).digest()[:16].hex().upper()


# ---- the meta section ----------------------------------------------------------------------------------------------

CLIENTS = ("android", "ios", "desktop")
NAME_MAX = 255


def meta_body(made_ms: int, client: str, app: str, name: str, counts: dict) -> bytes:
    return dump({"format": FORMAT, "made": made_ms, "client": client, "app": app, "name": name, "counts": counts})


def read_meta(body: bytes) -> dict:
    obj = parse_object(body, "meta")
    if obj.get("format") != FORMAT:
        raise Refused("damaged", "meta format")
    if not _integer(obj.get("made"), 0, SAFE_INTEGER) or obj.get("client") not in CLIENTS \
            or not _text(obj.get("app"), 64) or not _text(obj.get("name"), NAME_MAX, empty=True):
        raise Refused("damaged", "meta")
    counts = obj.get("counts")
    if not isinstance(counts, dict) or any(not _integer(counts.get(k), 0, SAFE_INTEGER)
                                           for k in ("chats", "messages", "files", "fileBytes")):
        raise Refused("damaged", "meta counts")
    return {"made": obj["made"], "client": obj["client"], "app": obj["app"], "name": obj["name"],
            "counts": {k: counts[k] for k in ("chats", "messages", "files", "fileBytes")}}


# ---- the identity section ------------------------------------------------------------------------------------------

def read_identity(body: bytes) -> bytes:
    """The plain Tox save: it begins as one (eight bytes: four zero bytes and the cookie 0x15ED1B1F little endian).
    A client then loads it in toxcore without network, as the desktop's ProfileFile::read does, and refuses the backup
    as damaged when toxcore does not; this reference stops at the bytes."""
    if len(body) < 8 or body[:8] != SAVE_HEADER:
        raise Refused("damaged", "identity")
    return body


# ---- the profile and avatar sections -------------------------------------------------------------------------------

BLOCKED_MAX = 10_000
AVATAR_MAX = 1024 * 1024
# Who sees that the person is online (docs/DESIGN-online-badge.md 12.9): the values of "onlineSeenBy".
ONLINE_SEEN_BY = ("everyone", "contacts", "nobody")


def read_profile(body: bytes) -> dict:
    """The choices about people that belong to no chat: "blocked", the keys this profile blocks,
    "autoDeleteDefault", the default timer of auto-delete (kept when it reads, left out when it does not), and
    "communityHintSeen", the card of Khandaq Community dismissed (kept only as the JSON value true,
    docs/COMMUNITY-HINT.md rule 9), and "onlineSeenBy", who sees that the person is online (kept only as one of
    ONLINE_SEEN_BY, docs/DESIGN-online-badge.md 12.9)."""
    obj = parse_object(body, "profile")
    blocked = obj.get("blocked", [])
    if not isinstance(blocked, list) or len(blocked) > BLOCKED_MAX or not all(_key(k) for k in blocked) \
            or len(set(blocked)) != len(blocked):
        raise Refused("damaged", "profile blocked")
    out = {"blocked": blocked}
    if "autoDeleteDefault" in obj and auto_delete_period(obj["autoDeleteDefault"]):
        out["autoDeleteDefault"] = obj["autoDeleteDefault"]
    if obj.get("communityHintSeen") is True:
        out["communityHintSeen"] = True
    if isinstance(obj.get("onlineSeenBy"), str) and obj["onlineSeenBy"] in ONLINE_SEEN_BY:
        out["onlineSeenBy"] = obj["onlineSeenBy"]
    return out


def picture_kind(data: bytes) -> Optional[str]:
    """"png" or "jpeg" by the first bytes; None for anything else. A client decodes the picture and writes it again
    as it writes a picture the person chose; the bytes are never stored as they come."""
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "png"
    if data[:3] == b"\xff\xd8\xff":
        return "jpeg"
    return None


# ---- the appearance sections ---------------------------------------------------------------------------------------

_appearance = None


def appearance():
    """tools/appearance: exchange.py reads the look as Import appearance does, derive.py the entries of "chats"."""
    global _appearance
    if _appearance is None:
        sys.path.insert(0, str(HERE.parent / "appearance"))
        sys.path.insert(0, str(HERE.parent / "links"))
        import derive  # noqa: E402
        import exchange  # noqa: E402
        _appearance = (derive, exchange, derive.Model.load())
    return _appearance


def read_appearance(body: bytes) -> dict:
    """A .khandaq-appearance file (docs: design/DESIGN.md "Export and import, in detail"), read by exchange.read_file
    exactly as Import appearance reads one. Its refusal does not refuse the backup: the look is then not restored."""
    _, exchange, model = appearance()
    got = exchange.read_file(model, body)
    if not got["ok"]:
        return {"ok": False, "code": got["code"]}
    return {"ok": True, "look": got["look"], "picture": got["picture"] is not None}


CHAT_LOOKS_MAX = 10_000


def read_chat_looks(body: bytes) -> dict:
    """{"chats": {KEY: entry}}: the per-chat map of the appearance document, each entry read as derive.read_background
    reads a stored one (an entry it cannot draw is none)."""
    derive, _, model = appearance()
    obj = parse_object(body, "chat-looks")
    chats = obj.get("chats")
    if not isinstance(chats, dict) or len(chats) > CHAT_LOOKS_MAX or not all(_key(k) for k in chats):
        raise Refused("damaged", "chat-looks")
    return {key: derive.read_background(model, entry) for key, entry in chats.items()}


def read_chat_picture(body: bytes) -> tuple:
    """The picture of a chat's photo wallpaper: the chat's key (64 ASCII bytes), then a JPEG."""
    key = body[:64].decode("ascii", errors="replace")
    if not _key(key) or picture_kind(body[64:]) != "jpeg":
        raise Refused("damaged", "chat-picture")
    return key, body[64:]


# ---- the chat sections ---------------------------------------------------------------------------------------------

CHAT_KINDS = ("person", "group", "saved")
STATES = ("unsent", "sent", "delivered", "read")
TEXT_MAX = 64 * 1024
DRAFT_MAX = 64 * 1024
FILE_NAME_MAX = 255
SOUND_MAX = 64
HIDDEN_MAX = 10_000
REACTIONS_MAX = 64
ACTORS_MAX = 1_000
EMOJI_MAX = 32
# The drafts of a group's topics (GRP-16, docs/PROFILE-BACKUP.md 4.7): at most as many as a group holds topics
# (docs/DESIGN-group-topics.md 12.5, rule 19).
TOPIC_DRAFTS_MAX = 100
ZERO_TOPIC = "0" * 16


# ---- auto-delete (docs/AUTO-DELETE.md section 8, rule 3) -------------------------------------------------------------
# Its four keys ("autoDeleteDefault" of the profile, "autoDelete" of a person's chat line, "autoDeleteOwn" of a
# group's, "expires" of a message line) are kept when their value reads and left out when it does not, as a reader
# that does not know them leaves them: never a refusal.

def auto_delete_period(value) -> bool:
    """A timer in seconds as a backup carries it: 0 (off) or a period a packet may carry (whole minutes from 1 minute
    to 365 days)."""
    return _integer(value, 0, auto_delete.MAX_PERIOD) and (value == 0 or auto_delete.valid_period(value))


def auto_delete_changes(value, person: str) -> bool:
    """The "autoDelete" of a person's chat: the kept changes, oldest first, 1 to 16, each {"period", "version", "at",
    "by", "default"}; "by" is "me" or the person's key (in upper case, as every key of a backup). The last is the
    timer of the chat."""
    if not isinstance(value, list) or not 1 <= len(value) <= auto_delete.KEPT_CHANGES:
        return False
    return all(isinstance(change, dict) and auto_delete_period(change.get("period"))
               and _integer(change.get("version"), 1, 0xFFFFFFFF) and _integer(change.get("at"), 1, SAFE_INTEGER)
               and change.get("by") in ("me", person) and isinstance(change.get("default"), bool)
               for change in value)


def auto_deleted(chats: list, now_ms: int) -> tuple:
    """What a restore at now_ms writes of the chats it read: no message whose "expires" is past (the one a backup
    would not hold, auto_delete.backup), the others as they were with their "expires". Returns the chats as written
    and how many messages had ended, which the restore says ("%1 messages had been auto-deleted")."""
    written, ended = [], 0
    for chat in chats:
        kept = [m for m in chat["messages"] if auto_delete.backup(m.get("expires"), now_ms)]
        ended += len(chat["messages"]) - len(kept)
        written.append({**chat, "messages": kept})
    return written, ended


def _muted(value) -> bool:
    return value == -1 or _integer(value, 1, SAFE_INTEGER)


def _topic_id(value) -> bool:
    """A topic's id as a backup writes it: 16 hexadecimal digits in upper case, not all 0."""
    return isinstance(value, str) and len(value) == 16 and set(value) <= HEX64 and value != ZERO_TOPIC


def topic_drafts(value) -> bool:
    """The "topicDrafts" of a group's chat line (GRP-16): 1 to TOPIC_DRAFTS_MAX topics, each by its id to the words left
    in its field, without a reply (a text of 1 byte to DRAFT_MAX), and those words together at most DRAFT_MAX bytes.
    Kept whole when it reads and left out whole when it does not, as a reader that does not know it leaves it: never a
    refusal."""
    if not isinstance(value, dict) or not 1 <= len(value) <= TOPIC_DRAFTS_MAX:
        return False
    if not all(_topic_id(topic) and _text(words, DRAFT_MAX) for topic, words in value.items()):
        return False
    return sum(len(words.encode("utf-8")) for words in value.values()) <= DRAFT_MAX


def read_chat_header(line: bytes) -> dict:
    obj = parse_object(line, "chat header")
    chat = obj.get("chat")
    if chat not in CHAT_KINDS:
        raise Refused("damaged", "chat kind")
    out = {"chat": chat}
    if chat == "saved":
        if "key" in obj:
            raise Refused("damaged", "saved key")
    elif not _key(obj.get("key")):
        raise Refused("damaged", "chat key")
    else:
        out["key"] = obj["key"]
    checks = {
        "alias": lambda v: chat == "person" and _text(v, NAME_MAX),
        "note": lambda v: chat == "person" and _text(v, TEXT_MAX),
        "verified": lambda v: chat == "person" and _integer(v, 0, SAFE_INTEGER),
        "name": lambda v: chat == "group" and _text(v, NAME_MAX, empty=True),
        "selfName": lambda v: chat == "group" and _text(v, NAME_MAX),
        "left": lambda v: chat == "group" and isinstance(v, bool),
        "hidden": lambda v: chat == "group" and isinstance(v, list) and len(v) <= HIDDEN_MAX
        and all(_key(k) for k in v) and len(set(v)) == len(v),
        "newMemberHistory": lambda v: chat == "group" and v in ("visible", "hidden"),
        "signKey": lambda v: chat == "group" and _key(v),
        "muted": lambda v: chat != "saved" and _muted(v),
        "sound": lambda v: chat != "saved" and _text(v, SOUND_MAX),
        "pinned": lambda v: isinstance(v, bool),
        "favourite": lambda v: chat != "saved" and isinstance(v, bool),
        "draft": lambda v: _text(v, DRAFT_MAX),
    }
    for name, ok in checks.items():
        if name in obj:
            if not ok(obj[name]):
                raise Refused("damaged", "chat " + name)
            out[name] = obj[name]
    if chat == "person" and auto_delete_changes(obj.get("autoDelete"), out["key"]):
        out["autoDelete"] = obj["autoDelete"]
    if chat == "group" and "autoDeleteOwn" in obj and auto_delete_period(obj["autoDeleteOwn"]):
        out["autoDeleteOwn"] = obj["autoDeleteOwn"]
    if chat == "group" and topic_drafts(obj.get("topicDrafts")):
        out["topicDrafts"] = obj["topicDrafts"]
    return out


def _reactions(value) -> bool:
    if not isinstance(value, list) or len(value) > REACTIONS_MAX:
        return False
    seen = set()
    for item in value:
        if not isinstance(item, dict) or not _text(item.get("e"), EMOJI_MAX) or item["e"] in seen:
            return False
        seen.add(item["e"])
        by = item.get("by")
        if not isinstance(by, list) or not 1 <= len(by) <= ACTORS_MAX or len(set(by)) != len(by) \
                or not all(a == "me" or _key(a) or _hashed(a) for a in by):
            return False
    return True


def read_message(line: bytes, chat: str) -> Optional[dict]:
    """A line of a chat after its header: a text, a file or a call. A line of none of the three is a kind a newer
    version writes: skipped (None). Keys this version does not know are left out."""
    obj = parse_object(line, "message")
    kinds = [k for k in ("text", "file", "call") if k in obj]
    if not kinds:
        return None
    if len(kinds) != 1:
        raise Refused("damaged", "message kinds")
    kind = kinds[0]
    if not _integer(obj.get("t"), 0, SAFE_INTEGER):
        raise Refused("damaged", "message t")
    sender = obj.get("from")
    if not (sender == "me" or (_key(sender) and chat != "saved")):
        raise Refused("damaged", "message from")
    out = {"t": obj["t"], "from": sender}
    if kind == "text":
        if not _text(obj["text"], TEXT_MAX):
            raise Refused("damaged", "message text")
        out["text"] = obj["text"]
    elif kind == "file":
        f = obj["file"]
        if not isinstance(f, dict) or not _text(f.get("name"), FILE_NAME_MAX) \
                or not _integer(f.get("size"), 0, SAFE_INTEGER) or not _key(f.get("id")) \
                or ("sha256" in f and not _key(f["sha256"])):
            raise Refused("damaged", "message file")
        out["file"] = {k: f[k] for k in ("name", "size", "id", "sha256") if k in f}
    else:
        c = obj["call"]
        if chat != "person" or not isinstance(c, dict) or not _integer(c.get("seconds"), 0, SAFE_INTEGER) \
                or not isinstance(c.get("answered"), bool):
            raise Refused("damaged", "message call")
        out["call"] = {"seconds": c["seconds"], "answered": c["answered"]}
    ours = sender == "me"
    checks = {
        "name": lambda v: chat == "group" and _text(v, NAME_MAX, empty=True),
        "state": lambda v: ours and chat != "saved" and kind != "call" and v in STATES,
        "v3": lambda v: chat == "person" and kind == "text" and _key(v),
        "gid": lambda v: chat == "group" and kind == "text" and isinstance(v, str) and len(v) == 8
        and set(v) <= HEX64,
        "private": lambda v: chat == "group" and kind != "call" and _key(v),
        "synced": lambda v: chat == "group" and not ours and v is True,
        "unconfirmed": lambda v: chat == "group" and not ours and v is True,
        "edited": lambda v: kind == "text" and _integer(v, 0, SAFE_INTEGER),
        "reply": lambda v: kind == "file" and _text(v, TEXT_MAX),
        "caption": lambda v: kind == "text" and v is True,
        "action": lambda v: kind == "text" and v is True,
        "pinned": lambda v: kind != "call" and v is True,
        "reactions": lambda v: kind != "call" and _reactions(v),
    }
    for name, ok in checks.items():
        if name in obj:
            if not ok(obj[name]):
                raise Refused("damaged", "message " + name)
            out[name] = obj[name]
    if chat != "saved" and _integer(obj.get("expires"), 1, SAFE_INTEGER):
        out["expires"] = obj["expires"]
    # Since 15.12.2026 (GRP-24, docs/LARGE-FILES.md section 12): the time a group's file of another member said it was
    # sent, which it is dated by while it stands at t, when it came; kept when it reads (1 to t), else left out.
    if chat == "group" and not ours and kind == "file" and _integer(obj.get("sentAt"), 1, obj["t"]):
        out["sentAt"] = obj["sentAt"]
    # Since 16.12.2026 (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): the time a group's text of another member
    # said it was written (its author's 02 69), which it is dated by while it stands at t, when it came; kept when it
    # reads (1 to t), else left out.
    if chat == "group" and not ours and kind == "text" and _integer(obj.get("written"), 1, obj["t"]):
        out["written"] = obj["written"]
    # Since 31.12.2026 (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): on a group's file of ours, the way its
    # caption took as its first BEGIN went, the SHA-256 of the bytes it went in, in the fields of that BEGIN, or "" for
    # none that went there; on a group's text of ours that never went as a text (no gid, not unsent), the id of the
    # file whose caption it is a row of. Since 01.01.2027 (GRP-37, section 11.4, The mark): on a group's file of
    # another member, the SHA-256 of the bytes its caption came in, in the fields of a BEGIN or the tail of a record;
    # and captionOf on a group's text of another member with no gid too, the id of the file of that member whose
    # caption it is a row of. Each kept when it reads, else left out.
    if chat == "group" and ours and kind == "file" and (obj.get("captionWay") == "" or _key(obj.get("captionWay"))):
        out["captionWay"] = obj["captionWay"]
    if chat == "group" and not ours and kind == "file" and _key(obj.get("captionTail")):
        out["captionTail"] = obj["captionTail"]
    if chat == "group" and kind == "text" and _key(obj.get("captionOf")) and "gid" not in obj \
            and obj.get("state") != "unsent":
        out["captionOf"] = obj["captionOf"]
    return out


def caption_marks(messages: list) -> dict:
    """What a restore applies of the ways of the captions of a group's chat it read (GRP-37, docs/PROFILE-BACKUP.md
    4.7): on the row of each file of ours whose line keeps a way, that way, "" or the hash; on the row of a file of
    ours whose line keeps none and that the captionOf of a row of ours names, "", as for a caption that did not go
    (one that waited for the first BEGIN of its file); and on each row of ours whose captionOf names such a file of
    the chat, before or after it, the mark of that file's row. The device restored keeps none of the bytes a hash
    names, as no backup carries them: every BEGIN of such a file goes with no fields (docs/LARGE-FILES.md section 11.4,
    Not sent). Since 01.01.2027 (section 11.4, The mark): on the row of each file of another member whose line keeps
    captionTail, that hash; and on each row of a member whose captionOf names a file of that member in the chat,
    before or after it, with its tail or without (a write cut short before the mark), the mark of that file's row. A
    row of a member that names a file of ours or of another member, and a row of ours that names a member's file, take
    nothing. Returns {"ways": [[the index of a file of ours, its way], ...], "tails": [[the index of a member's file,
    its tail], ...], "marks": [[the index of a row, the index of its file], ...]}, indexes into messages, each list by
    its first index."""
    ours = [i for i, m in enumerate(messages) if m.get("from") == "me" and "file" in m]
    rows_of_ours = [i for i, m in enumerate(messages) if m.get("from") == "me" and "captionOf" in m]
    named = {messages[i]["captionOf"] for i in rows_of_ours}
    files = {messages[i]["file"]["id"]: i for i in ours if "captionWay" in messages[i]}
    waited = {messages[i]["file"]["id"]: i for i in ours if "captionWay" not in messages[i]}
    waited = {file_id: i for file_id, i in waited.items() if file_id in named and file_id not in files}
    ways = sorted([[i, messages[i]["captionWay"]] for i in ours if "captionWay" in messages[i]]
                  + [[i, ""] for i in waited.values()])
    files.update(waited)
    marks = [[i, files[messages[i]["captionOf"]]] for i in rows_of_ours if messages[i]["captionOf"] in files]
    theirs = {(m["from"], m["file"]["id"]): i for i, m in enumerate(messages) if m.get("from") != "me" and "file" in m}
    tails = [[i, m["captionTail"]] for i, m in enumerate(messages) if "captionTail" in m]
    marks += [[i, theirs[(m["from"], m["captionOf"])]] for i, m in enumerate(messages)
              if m.get("from") != "me" and (m["from"], m.get("captionOf")) in theirs]
    return {"ways": ways, "tails": tails, "marks": sorted(marks)}


def read_chat(body: bytes) -> dict:
    """A chat section: JSON lines, each ended by a line feed (no carriage return, no empty line), each at most 256 KiB;
    the header first, then the messages in the order of their t (equal times keep their order)."""
    if not body.endswith(b"\n"):
        raise Refused("damaged", "chat end")
    lines = body[:-1].split(b"\n")
    if any(len(line) > LINE_MAX or not line or line.endswith(b"\r") for line in lines):
        raise Refused("damaged", "chat line")
    head = read_chat_header(lines[0])
    messages, skipped, last = [], 0, 0
    for line in lines[1:]:
        message = read_message(line, head["chat"])
        if message is None:
            skipped += 1
            continue
        if message["t"] < last:
            raise Refused("damaged", "message order")
        last = message["t"]
        messages.append(message)
    return {"header": head, "messages": messages, "skipped": skipped, "lines": len(lines) - 1}


def read_file_section(body: bytes) -> tuple:
    """A file the history names: its SHA-256 (32 bytes), then its bytes, which must hash to it."""
    if len(body) < 32:
        raise Refused("damaged", "file")
    digest, data = body[:32], body[32:]
    if hashlib.sha256(data).digest() != digest:
        raise Refused("damaged", "file hash")
    return digest.hex().upper(), data


# ---- the content as a whole ----------------------------------------------------------------------------------------

def read_content(content: bytes) -> dict:
    """What a restore takes from the content: every rule of section 4 of the contract. Raises Refused."""
    sections = split_sections(content)
    if len(sections) < 2 or sections[0][0] != KIND_OF["meta"] or sections[1][0] != KIND_OF["identity"]:
        raise Refused("damaged", "meta and identity first")
    out = {"meta": read_meta(sections[0][2]), "identity": read_identity(sections[1][2]), "profile": None,
           "avatar": None, "appearance": None, "chatLooks": None, "chatPictures": {}, "chats": [], "files": {},
           "unknown": 0}
    last, single, keys_seen = 2, set(), set()
    for kind, flags, body in sections[2:]:
        if kind not in KINDS:
            if flags & NEEDED:
                raise Refused("newer", "section %d" % kind)
            out["unknown"] += 1
            continue
        if kind < last or kind in (1, 2):
            raise Refused("damaged", "section order")
        last = kind
        name = KINDS[kind]
        if kind in (3, 4, 5, 6):
            if kind in single:
                raise Refused("damaged", "two %s sections" % name)
            single.add(kind)
        if name == "profile":
            out["profile"] = read_profile(body)
        elif name == "avatar":
            if len(body) > AVATAR_MAX or picture_kind(body) is None:
                raise Refused("damaged", "avatar")
            out["avatar"] = picture_kind(body)
        elif name == "appearance":
            out["appearance"] = read_appearance(body)
        elif name == "chat-looks":
            out["chatLooks"] = read_chat_looks(body)
        elif name == "chat-picture":
            key, picture = read_chat_picture(body)
            if key in out["chatPictures"]:
                raise Refused("damaged", "two pictures of a chat")
            out["chatPictures"][key] = len(picture)
        elif name == "chat":
            chat = read_chat(body)
            ident = chat["header"].get("key", "saved")
            if ident in keys_seen:
                raise Refused("damaged", "two sections of a chat")
            keys_seen.add(ident)
            out["chats"].append(chat)
        else:
            digest, data = read_file_section(body)
            if digest in out["files"]:
                raise Refused("damaged", "two sections of a file")
            out["files"][digest] = len(data)
    counts = out["meta"]["counts"]
    if counts != {"chats": len(out["chats"]), "messages": sum(c["lines"] for c in out["chats"]),
                  "files": len(out["files"]), "fileBytes": sum(out["files"].values())}:
        raise Refused("damaged", "counts")
    return out


def restore(data: bytes, password: str, x: Optional[bytes] = None) -> dict:
    """A version 2 file as a restore reads it: {"ok": True, ...what read_content gives} or {"ok": False, "code",
    "detail"}. Nothing of the profile on the device is touched before this returns ok (section 6)."""
    try:
        return {"ok": True, **read_content(open_content(data, password, x))}
    except Refused as refused:
        return {"ok": False, "code": refused.code, "detail": refused.detail}


def counts_of(chats: list, files: dict) -> dict:
    """The counts of meta for the chats (lists of lines after their header) and the files (sha256 -> bytes)."""
    return {"chats": len(chats), "messages": sum(len(lines) for lines in chats), "files": len(files),
            "fileBytes": sum(len(data) for data in files.values())}


def content(meta: bytes, identity: bytes, profile: Optional[bytes] = None, avatar: Optional[bytes] = None,
            look: Optional[bytes] = None, chat_looks: Optional[bytes] = None, chat_pictures: Optional[dict] = None,
            chats: Optional[list] = None, files: Optional[dict] = None, extra: Optional[list] = None) -> bytes:
    """The content as a writer lays it out: the sections in the order of their kind. chats are (header, [lines])
    of JSON objects; files map their SHA-256 (upper case hex) to their bytes; extra are (kind, needed, body) of a
    newer version, put after the identity."""
    out = [section(1, meta, needed=True), section(2, identity, needed=True)]
    for kind, needed, body in extra or []:
        out.append(section(kind, body, needed))
    if profile is not None:
        out.append(section(3, profile))
    if avatar is not None:
        out.append(section(4, avatar))
    if look is not None:
        out.append(section(5, look))
    if chat_looks is not None:
        out.append(section(6, chat_looks))
    for key, picture in sorted((chat_pictures or {}).items()):
        out.append(section(7, key.encode("ascii") + picture))
    for head, lines in chats or []:
        out.append(section(8, b"".join(dump(obj) + b"\n" for obj in [head] + lines)))
    for digest, data in (files or {}).items():
        out.append(section(9, bytes.fromhex(digest) + data))
    return b"".join(out)


# ---- version 1: AES-256-GCM (NIST SP 800-38D), written out ---------------------------------------------------------

def _xtime(a: int) -> int:
    return ((a << 1) ^ 0x1B) & 0xFF if a & 0x80 else a << 1


def _make_sbox() -> list:
    """The AES S-box, made from the inverse in GF(2^8) and the affine map (FIPS 197 5.1.1)."""
    sbox, p, q = [0] * 256, 1, 1
    while True:
        p = p ^ _xtime(p)
        q ^= q << 1
        q ^= q << 2
        q ^= q << 4
        q &= 0xFF
        if q & 0x80:
            q ^= 0x09
        rotl = lambda v, n: ((v << n) | (v >> (8 - n))) & 0xFF  # noqa: E731
        sbox[p] = q ^ rotl(q, 1) ^ rotl(q, 2) ^ rotl(q, 3) ^ rotl(q, 4) ^ 0x63
        if p == 1:
            break
    sbox[0] = 0x63
    return sbox


_SBOX = _make_sbox()


def _expand_key(key: bytes) -> list:
    """The 15 round keys of AES-256 (FIPS 197 5.2), each 16 bytes."""
    assert len(key) == 32
    words = [list(key[i:i + 4]) for i in range(0, 32, 4)]
    rcon = 1
    for i in range(8, 60):
        temp = list(words[i - 1])
        if i % 8 == 0:
            temp = [_SBOX[b] for b in temp[1:] + temp[:1]]
            temp[0] ^= rcon
            rcon = _xtime(rcon)
        elif i % 8 == 4:
            temp = [_SBOX[b] for b in temp]
        words.append([a ^ b for a, b in zip(words[i - 8], temp)])
    return [sum(words[4 * r:4 * r + 4], []) for r in range(15)]


def _encrypt_block(round_keys: list, block: bytes) -> bytes:
    s = [a ^ b for a, b in zip(block, round_keys[0])]
    for r in range(1, 15):
        s = [_SBOX[b] for b in s]
        s = [s[(i + 4 * (i % 4)) % 16] for i in range(16)]
        if r != 14:
            mixed = []
            for c in range(4):
                a = s[4 * c:4 * c + 4]
                total = a[0] ^ a[1] ^ a[2] ^ a[3]
                mixed += [a[i] ^ total ^ _xtime(a[i] ^ a[(i + 1) % 4]) for i in range(4)]
            s = mixed
        s = [a ^ b for a, b in zip(s, round_keys[r])]
    return bytes(s)


def _gf_mult(x: int, y: int) -> int:
    r = 0xE1 << 120
    z, v = 0, y
    for i in range(127, -1, -1):
        if (x >> i) & 1:
            z ^= v
        v = (v >> 1) ^ r if v & 1 else v >> 1
    return z


def _ghash(h: int, associated: bytes, ciphertext: bytes) -> int:
    y = 0
    def blocks(data):
        padded = data + b"\x00" * (-len(data) % 16)
        return [int.from_bytes(padded[i:i + 16], "big") for i in range(0, len(padded), 16)]
    for block in blocks(associated) + blocks(ciphertext) + [((8 * len(associated)) << 64) | (8 * len(ciphertext))]:
        y = _gf_mult(y ^ block, h)
    return y


def _gcm(key: bytes, iv: bytes, data: bytes, associated: bytes, decrypt: bool) -> tuple:
    keys_ = _expand_key(key)
    h = int.from_bytes(_encrypt_block(keys_, b"\x00" * 16), "big")
    if len(iv) == 12:
        j0 = iv + b"\x00\x00\x00\x01"
    else:
        j0 = _ghash(h, b"", iv).to_bytes(16, "big")
    counter = int.from_bytes(j0, "big")
    out = bytearray()
    for i in range(0, len(data), 16):
        counter = (counter & ~0xFFFFFFFF) | ((counter + 1) & 0xFFFFFFFF)
        stream = _encrypt_block(keys_, counter.to_bytes(16, "big"))
        out += bytes(a ^ b for a, b in zip(data[i:i + 16], stream))
    ciphertext = data if decrypt else bytes(out)
    tag = (_ghash(h, associated, ciphertext) ^ int.from_bytes(_encrypt_block(keys_, j0), "big")).to_bytes(16, "big")
    return bytes(out), tag


def aes_gcm_seal(key: bytes, iv: bytes, plaintext: bytes, associated: bytes) -> bytes:
    ciphertext, tag = _gcm(key, iv, plaintext, associated, decrypt=False)
    return ciphertext + tag


def aes_gcm_open(key: bytes, iv: bytes, sealed: bytes, associated: bytes) -> Optional[bytes]:
    if len(sealed) < 16:
        return None
    plaintext, tag = _gcm(key, iv, sealed[:-16], associated, decrypt=True)
    return plaintext if hmac.compare_digest(tag, sealed[-16:]) else None


# ---- version 1: the file Android writes until it writes version 2 --------------------------------------------------

def v1_key(password: str, salt: bytes, iters: int) -> bytes:
    """PBKDF2-HMAC-SHA256 over the UTF-8 of the password as typed (Java's PBEKeySpec: no normalization), 32 bytes."""
    return hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, iters, 32)


def v1_associated(iters: int, salt: bytes, iv: bytes) -> bytes:
    return MAGIC + bytes([SCHEME_V1]) + struct.pack(">iH", iters, len(salt)) + salt + struct.pack(">H", len(iv)) + iv


def v1_manifest(created_ms: int, version_code: int, db_key: str, tox: bytes, db: bytes, vfs: bytes,
                version: int = 1) -> bytes:
    key = db_key.encode("utf-8")
    return (struct.pack(">Hqi", version, created_ms, version_code) + struct.pack(">H", len(key)) + key
            + struct.pack(">i", len(tox)) + tox + hashlib.sha256(db).digest() + hashlib.sha256(vfs).digest())


def v1_seal(password: str, salt: bytes, iv: bytes, created_ms: int, version_code: int, db_key: str, tox: bytes,
            db: bytes, vfs: bytes, iters: int = V1_ITERS_WRITE, version: int = 1) -> bytes:
    """BackupHelper.writeBackup: the header (its bytes before the length of the sealed manifest are the associated
    data), the sealed manifest, then the database and the media store as they are on disk, each after its length.
    version is the manifest's (1; another one only for the vectors of section 2.6)."""
    head = v1_associated(iters, salt, iv)
    sealed = aes_gcm_seal(v1_key(password, salt, iters), iv,
                          v1_manifest(created_ms, version_code, db_key, tox, db, vfs, version), head)
    return (head + struct.pack(">i", len(sealed)) + sealed + struct.pack(">q", len(db)) + db
            + struct.pack(">q", len(vfs)) + vfs)


def v1_open(data: bytes, password: str, running_version_code: int) -> dict:
    """BackupHelper.readHeader and ProfileRestore.stageV1 as Android reads a version 1 file: {"ok": True, "manifest",
    "db", "vfs", "store"} or {"ok": False, "code", "detail"}.

    Once the manifest opened and the database matched its digest, the profile comes (section 2.6, since 26.12.2026):
    "store" says what comes of the media store. "kept": it matched its digest ("vfs" its bytes; Android also opens
    it with the database key, else it is empty there). "empty" ("vfs" None): it did not match, or was cut short, or
    its length did not read. Android keeps such a store as copied only when IOCipher opens it with the database key
    and its integrity check passes, which the reference cannot do: a store of the vectors is no IOCipher database.
    Bytes after the media store are not read (Android does not look past it)."""
    try:
        at = len(MAGIC) + 1
        if scheme_of(data) != SCHEME_V1:
            raise Refused("not_backup")

        def take(n: int) -> bytes:
            nonlocal at
            if n < 0 or at + n > len(data):
                raise Refused("damaged", "truncated")
            at += n
            return data[at - n:at]

        (iters,) = struct.unpack(">i", take(4))
        if not V1_ITERS_MIN <= iters <= V1_ITERS_MAX:
            raise Refused("damaged", "iterations")
        (salt_len,) = struct.unpack(">H", take(2))
        salt = take(salt_len)
        (iv_len,) = struct.unpack(">H", take(2))
        iv = take(iv_len)
        head = data[:at]
        (sealed_len,) = struct.unpack(">i", take(4))
        if not 0 <= sealed_len <= V1_HEADER_MAX:
            raise Refused("damaged", "header length")
        plain = aes_gcm_open(v1_key(password, salt, iters), iv, take(sealed_len), head)
        if plain is None:
            raise Refused("wrong_password")
        version, created, version_code, key_len = struct.unpack(">HqiH", plain[:16])
        db_key = plain[16:16 + key_len].decode("utf-8")
        (tox_len,) = struct.unpack(">i", plain[16 + key_len:20 + key_len])
        if not 0 <= tox_len <= V1_TOX_MAX:
            raise Refused("damaged", "identity length")
        tox = plain[20 + key_len:20 + key_len + tox_len]
        digests = plain[20 + key_len + tox_len:84 + key_len + tox_len]
        if len(digests) != 64:
            raise Refused("damaged", "manifest")
        if version != 1:
            raise Refused("newer", "manifest version")
        if version_code > running_version_code:
            raise Refused("newer", "app version")
        (db_len,) = struct.unpack(">q", take(8))
        db = take(db_len)
        if hashlib.sha256(db).digest() != digests[:32]:
            raise Refused("damaged", "database")
        # Android hashed the media store in a pass of its own while the app ran, then copied it to its end: a store
        # written to between the two never matched, and one that grew went on past its length.
        vfs = None
        if len(data) - at >= 8:
            (vfs_len,) = struct.unpack(">q", data[at:at + 8])
            if 0 <= vfs_len <= len(data) - at - 8:
                copied = data[at + 8:at + 8 + vfs_len]
                if hashlib.sha256(copied).digest() == digests[32:]:
                    vfs = copied
        return {"ok": True, "manifest": {"version": version, "created": created, "versionCode": version_code,
                                         "dbKey": db_key, "tox": tox}, "db": db, "vfs": vfs,
                "store": "kept" if vfs is not None else "empty"}
    except Refused as refused:
        return {"ok": False, "code": refused.code, "detail": refused.detail}


# ---- what the person is told ---------------------------------------------------------------------------------------

def read_any(data: bytes, password: str, client: str, running_version_code: int = 0) -> dict:
    """Import profile with a file that begins as a backup, on one client: version 1 only on Android, version 2
    everywhere, a scheme from the future refused as newer before the password is used."""
    scheme = scheme_of(data)
    if scheme == SCHEME_V1:
        if client != "android":
            return {"ok": False, "code": "android_v1", "detail": None}
        return v1_open(data, password, running_version_code)
    return restore(data, password)


def _main(argv: list) -> int:
    if len(argv) == 4 and argv[1] == "--show":
        got = read_any(Path(argv[2]).read_bytes(), argv[3], "desktop")
        if not got["ok"]:
            print("refused: %s%s" % (got["code"], " (%s)" % got["detail"] if got.get("detail") else ""))
            return 1
        print(json.dumps({"meta": got["meta"], "chats": [{"header": c["header"], "messages": len(c["messages"])}
                                                          for c in got["chats"]],
                          "files": len(got["files"]), "appearance": got["appearance"],
                          "chatLooks": sorted(got["chatLooks"] or {}), "avatar": got["avatar"]},
                         indent=1, ensure_ascii=False))
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(_main(sys.argv))
