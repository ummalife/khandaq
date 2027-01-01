#!/usr/bin/env python3
"""The shared test vectors of the encrypted profile backup (docs/PROFILE-BACKUP.md): the keys, the chunks, whole
backups and what a restore reads from them, every refusal, the kind of a file by its first bytes, and Android's
version 1 file. Every byte is made here from plain bytes (fixed salts, nonces and keys, a made-up Tox save whose
public key is computed from its secret key); nothing is read from a device or the network.

    python3 -I build_profile_backup_vectors.py [--check] [--slow] [FILE]   FILE: profile_backup_vectors.json here

The Argon2id cases run with small parameters (a reader takes t >= 1 and m >= 8 KiB, docs/PROFILE-BACKUP.md 3.2), so
that the pure-Python reference makes them in seconds. The case with the parameters a client writes (t = 3, 64 MiB)
carries the answer libsodium gave when this file was written; --slow also runs the pure-Python Argon2id on it (about
two minutes). When a libsodium is found, every KDF and AEAD case and the made-up save's public key are checked against
it as well.
"""
import base64
import hashlib
import json
import struct
import sys
import zlib
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE))
import profile_backup as ref  # noqa: E402

spaces = ref.spaces
RULE = "docs/PROFILE-BACKUP.md"


def det(label: str, size: int) -> bytes:
    """Bytes a client would draw at random, fixed here by their label."""
    out, counter = b"", 0
    while len(out) < size:
        out += hashlib.sha256(("khandaq backup vectors|%s|%d" % (label, counter)).encode()).digest()
        counter += 1
    return out[:size]


def pattern(size: int) -> bytes:
    """The content of the chunk cases: byte i is (7 i + 3) mod 251."""
    return bytes((7 * i + 3) % 251 for i in range(size))


# ---- a made-up Tox save --------------------------------------------------------------------------------------------

_P = 2 ** 255 - 19


def x25519_base(secret: bytes) -> bytes:
    """RFC 7748 X25519 of the base point 9, as toxcore derives a public key from a secret key."""
    k = bytearray(secret)
    k[0] &= 248
    k[31] &= 127
    k[31] |= 64
    scalar = int.from_bytes(k, "little")
    x1, x2, z2, x3, z3, swap = 9, 1, 0, 9, 1, 0
    for t in reversed(range(255)):
        bit = (scalar >> t) & 1
        swap ^= bit
        if swap:
            x2, x3, z2, z3 = x3, x2, z3, z2
        swap = bit
        a, b, c, d = x2 + z2, x2 - z2, x3 + z3, x3 - z3
        aa, bb = a * a % _P, b * b % _P
        e = (aa - bb) % _P
        da, cb = d * a % _P, c * b % _P
        x3, z3 = (da + cb) ** 2 % _P, x1 * (da - cb) ** 2 % _P
        x2, z2 = aa * bb % _P, e * (aa + 121665 * e) % _P
    if swap:
        x2, z2 = x3, z3
    return (x2 * pow(z2, _P - 2, _P) % _P).to_bytes(32, "little")


def save_section(kind: int, data: bytes) -> bytes:
    return struct.pack("<II", len(data), (0x01CE << 16) | kind) + data


def tox_save(label: str, name: str) -> dict:
    """A Tox save toxcore loads: the header, NOSPAMKEYS (nospam, public key, secret key), NAME, END."""
    secret = det(label + " secret", 32)
    public = x25519_base(secret)
    nospam = det(label + " nospam", 4)
    data = (ref.SAVE_HEADER + save_section(1, nospam + public + secret) + save_section(4, name.encode("utf-8"))
            + save_section(255, b""))
    return {"bytes": data, "public": public.hex().upper(), "nospam": nospam.hex().upper()}


def png_1x1() -> bytes:
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"\x00\x5f\x84\x66", 9)) + chunk(b"IEND", b""))


JPEG = base64.b64decode(json.loads((HERE.parent / "appearance" / "exchange_vectors.json").read_text(
    encoding="utf-8"))["jpegs"]["clean"])

# ---- the people and the things of the cases -------------------------------------------------------------------------

ME = tox_save("amina", "Amina")
BILAL = tox_save("bilal", "Bilal")["public"]
CHAT_ID = det("group chat id", 32).hex().upper()
MEMBER = det("member key", 32).hex().upper()
OTHER = det("other member key", 32).hex().upper()
STRANGER = det("blocked stranger", 32).hex().upper()
SIGN_SEED = det("history signing seed", 32).hex().upper()
PHOTO = b"photo of the cases: " + det("photo bytes", 300)
VOICE = b"voice of the cases: " + det("voice bytes", 200)
PHOTO_SHA = hashlib.sha256(PHOTO).hexdigest().upper()
VOICE_SHA = hashlib.sha256(VOICE).hexdigest().upper()
FILE_ID = det("file id", 32).hex().upper()
VOICE_ID = det("voice id", 32).hex().upper()
GROUP_FILE_ID = det("group file id", 32).hex().upper()
T0 = 1_765_500_000_000   # 12.12.2025 00:40 UTC, the start of every case's log

PASSWORD = "Sabr 2026 hikmah"
SALT = det("salt", 16)
PREFIX = det("prefix", 16)
T, M = 1, 8


def meta(counts: dict, client: str = "android", name: str = "") -> bytes:
    return ref.meta_body(T0 + 3_600_000, client, "0.2.110", name, counts)


def person_chat() -> tuple:
    head = {"chat": "person", "key": BILAL, "alias": "Bilal (work)", "verified": T0 - 86_400_000,
            "muted": T0 + 7 * 86_400_000, "sound": "chime", "pinned": True, "favourite": True,
            "draft": "See you after Asr"}
    lines = [
        {"t": T0, "from": BILAL, "text": "Assalamu alaikum", "reactions": [{"e": "\U0001F44D", "by": ["me"]}]},
        {"t": T0 + 60_000, "from": "me", "text": "Wa alaikum assalam", "state": "read",
         "v3": det("v3 a", 32).hex().upper(), "edited": T0 + 120_000, "pinned": True},
        {"t": T0 + 61_000, "from": "me",
         "text": "[KQ|17|%s|%d|Bilal]\nAssalamu alaikum\n[KQ/end]\nHow is the family?" % (BILAL[-8:], T0),
         "state": "delivered", "v3": det("v3 b", 32).hex().upper()},
        {"t": T0 + 62_000, "from": BILAL, "text": "↪ Forwarded from Yusuf\nThe lesson is at 8",
         "v3": det("v3 c", 32).hex().upper(),
         "reactions": [{"e": "❤️", "by": ["me", BILAL]}, {"e": "\U0001F64F", "by": [ref.hashed_key(BILAL)]}]},
        {"t": T0 + 63_000, "from": BILAL, "file": {"name": "garden.jpg", "size": len(PHOTO), "id": FILE_ID,
                                                   "sha256": PHOTO_SHA}},
        {"t": T0 + 63_000, "from": BILAL, "text": "Our garden", "caption": True},
        {"t": T0 + 64_000, "from": "me", "file": {"name": "a1b2.file.m4a", "size": len(VOICE), "id": VOICE_ID,
                                                  "sha256": VOICE_SHA},
         "state": "sent", "reply": "[KQ|0|%s|%d|Bilal]\nOur garden\n[KQ/end]" % (BILAL[-8:], T0 + 63_000)},
        {"t": T0 + 65_000, "from": BILAL, "file": {"name": "lecture.pdf", "size": 4_200_000,
                                                   "id": det("pdf id", 32).hex().upper()}},
        {"t": T0 + 70_000, "from": "me", "call": {"seconds": 95, "answered": True}},
        {"t": T0 + 71_000, "from": BILAL, "call": {"seconds": 0, "answered": False}},
        {"t": T0 + 72_000, "from": BILAL, "poll": {"question": "a kind of a newer version"}},
        {"t": T0 + 73_000, "from": "me", "text": "Not sent yet", "state": "unsent", "futureKey": [1, 2]},
        {"t": T0 + 74_000, "from": "me", "text": "waves", "action": True, "state": "sent"},
    ]
    return head, lines


def group_chat() -> tuple:
    head = {"chat": "group", "key": CHAT_ID, "name": "Study circle", "selfName": "Amina S.", "muted": -1,
            "hidden": [OTHER], "newMemberHistory": "visible", "signKey": SIGN_SEED, "pinned": False}
    lines = [
        {"t": T0 + 1_000, "from": MEMBER, "name": "Hafsa", "text": "Today: Surah Al-Kahf", "gid": "0A1B2C3D",
         "pinned": True},
        {"t": T0 + 2_000, "from": "me", "text": "I will bring the tafsir", "gid": "00000102", "state": "delivered",
         "reactions": [{"e": "\U0001F44D", "by": [MEMBER, OTHER]}]},
        {"t": T0 + 3_000, "from": OTHER, "name": "Contact #A1B2C3", "text": "Synced from before", "gid": "FFFFFFFF",
         "synced": True, "unconfirmed": True},
        {"t": T0 + 4_000, "from": MEMBER, "name": "Hafsa", "text": "Only to you", "gid": "0A1B2C3E",
         "private": MEMBER},
        {"t": T0 + 5_000, "from": "me", "text": "Thank you", "private": MEMBER, "gid": "00000103", "state": "sent"},
        {"t": T0 + 6_000, "from": MEMBER, "name": "Hafsa", "file": {"name": "notes.txt", "size": 12,
                                                                   "id": GROUP_FILE_ID}},
    ]
    return head, lines


def saved_chat() -> tuple:
    head = {"chat": "saved", "pinned": True, "draft": "milk, dates"}
    lines = [{"t": T0 + 10_000, "from": "me", "text": "Passport number is in the drawer"},
             {"t": T0 + 11_000, "from": "me", "text": "Call the clinic", "edited": T0 + 12_000}]
    return head, lines


def look_file(with_picture: bool) -> bytes:
    _, exchange, _ = ref.appearance()
    look = {"mode": "dark", "theme": "sand", "black": False, "custom": None,
            "background": ({"kind": "photo", "dim": {"light": 0.1, "dark": 0.3}, "blur": 4} if with_picture
                           else {"kind": "pattern", "pattern": "zellij", "intensity": 0.5, "scale": 1.0,
                                 "brightness": 0.0}),
            "density": "compact"}
    return exchange.file_bytes(look, JPEG if with_picture else None)


def chat_looks() -> bytes:
    return ref.dump({"chats": {
        BILAL: {"kind": "photo", "photo": "a1b2c3d4e5f60718", "dim": 0.2, "blur": 2},
        CHAT_ID: {"kind": "solid", "colour": "#2F5D50", "brightness": 0.0},
    }})


def full_content(extra=None, mutate=None) -> bytes:
    chats = [person_chat(), group_chat(), saved_chat()]
    files = {PHOTO_SHA: PHOTO, VOICE_SHA: VOICE}
    parts = dict(meta=meta(ref.counts_of([lines for _, lines in chats], files), "ios", "Amina"),
                 identity=ME["bytes"], profile=ref.dump({"blocked": [STRANGER]}), avatar=png_1x1(),
                 look=look_file(True), chat_looks=chat_looks(), chat_pictures={BILAL: JPEG}, chats=chats,
                 files=files, extra=extra)
    if mutate:
        mutate(parts)
    return ref.content(**parts)


def minimal_content() -> bytes:
    return ref.content(meta(ref.counts_of([], {})), ME["bytes"])


# ---- the keys --------------------------------------------------------------------------------------------------------

KDF = [
    # (case, password, salt label, t, m KiB)
    ("ASCII with a digit", PASSWORD, "salt", 1, 8),
    ("a decomposed e and its acute accent read as the composed one (NFC)", "Café au lait 7", "salt 2", 1, 8),
    ("Arabic letters and Arabic-Indic digits", "صبر ٢٠٢٦ حكمة",
     "salt 3", 2, 16),
    ("Cyrillic with an emoji", "Терпение 9 \U0001F33F", "salt 4", 1, 64),
]
# The parameters every client writes. The answer is libsodium 1.0.22's crypto_pwhash(ALG_ARGON2ID13) on 12.12.2026.
WRITER = ("the parameters a client writes", PASSWORD, "salt", 3, 64 * 1024,
          "9430b37d5317ab9dba8c4e12140de6b64956fc1056f066ea66ff266290ca6f52")


def kdf_case(case, password, salt_label, t, m, x=None):
    salt = det(salt_label, 16)
    k = ref.keys(password, salt, t, m, x)
    return {"case": case, "password": password, "passwordUtf8": spaces.normalize_password(password).hex(),
            "salt": salt.hex(), "t": t, "m": m, "x": k["x"].hex(), "dataKey": k["data"].hex(),
            "check": k["check"].hex()}


PASSWORD_RULE = [
    ("Sabr 2026 hikmah", None), ("short1", "short"), ("onlyletters", "weak"), ("12345678", "weak"), ("", "empty"),
    ("صبر ٢٠٢٦", None), ("Зима 2026", None),
]


# ---- the chunks ------------------------------------------------------------------------------------------------------

CHUNK_SIZES = [0, 1, 100, 65535, 65536, 65537, 131077]
FULL_HEX_MAX = 2048


def chunk_case(size: int, x: bytes) -> dict:
    data = ref.seal(pattern(size), PASSWORD, SALT, PREFIX, T, M, x)
    out = {"case": "%d bytes of content" % size, "contentSize": size, "fileSize": len(data),
           "chunks": max(1, -(-size // ref.CHUNK) + (1 if size and size % ref.CHUNK == 0 else 0)),
           "sha256": hashlib.sha256(data).hexdigest(), "header": data[:ref.HEADER_SIZE].hex(),
           "tail": data[-40:].hex()}
    if len(data) <= FULL_HEX_MAX:
        out["file"] = data.hex()
    assert ref.open_content(data, PASSWORD, x) == pattern(size)
    return out


# ---- whole backups ---------------------------------------------------------------------------------------------------

def reading(got: dict) -> dict:
    """What a restore reads, as the vectors write it: the identity by its hash, pictures and files by their size."""
    if not got["ok"]:
        return {"ok": False, "code": got["code"]}
    return {"ok": True, "meta": got["meta"], "identitySha256": hashlib.sha256(got["identity"]).hexdigest(),
            "profile": got["profile"], "avatar": got["avatar"], "appearance": got["appearance"],
            "chatLooks": got["chatLooks"], "chatPictures": got["chatPictures"],
            "chats": [{"header": c["header"], "messages": c["messages"], "skipped": c["skipped"]}
                      for c in got["chats"]],
            "files": got["files"], "unknownSections": got["unknown"]}


def backup_case(case: str, content: bytes, x: bytes, password: str = PASSWORD) -> dict:
    data = ref.seal(content, PASSWORD, SALT, PREFIX, T, M, x)
    got = ref.restore(data, password, x_for(data, password, x))
    return {"case": case, "password": password, "file": data.hex(), "reads": reading(got)}


# ---- auto-delete (docs/AUTO-DELETE.md section 8, rule 3) -------------------------------------------------------------

AD = ref.auto_delete
# The moment the restore of the auto-delete backup runs: a day after the start of the log.
AD_NOW = T0 + 86_400_000


def community_hint_lines() -> list:
    """Lines of the profile section with the mark of the card of Khandaq Community (docs/COMMUNITY-HINT.md rule 9) and
    what a reader keeps of each: only the JSON value true; any other value is left out and the line read without it."""
    cases = [
        ("the card dismissed", {"blocked": [], "communityHintSeen": True}),
        ("with a default of auto-delete", {"blocked": [], "autoDeleteDefault": AD.DAY, "communityHintSeen": True}),
        ("false: left out", {"blocked": [], "communityHintSeen": False}),
        ("as a string: left out", {"blocked": [], "communityHintSeen": "true"}),
        ("as 1: left out", {"blocked": [], "communityHintSeen": 1}),
        ("null: left out", {"blocked": [], "communityHintSeen": None}),
        ("absent", {"blocked": []}),
    ]
    out = []
    for case, obj in cases:
        line = ref.dump(obj)
        out.append({"case": case, "section": "profile", "line": line.decode("utf-8"), "reads": ref.read_profile(line)})
    return out


def online_seen_by_lines() -> list:
    """Lines of the profile section with who sees that the person is online (docs/DESIGN-online-badge.md 12.9) and
    what a reader keeps of each: "everyone", "contacts" or "nobody"; any other value is left out and the line read
    without it, as a profile that never changed the setting."""
    cases = [
        ("everyone", {"blocked": [], "onlineSeenBy": "everyone"}),
        ("my contacts", {"blocked": [], "onlineSeenBy": "contacts"}),
        ("nobody", {"blocked": [], "onlineSeenBy": "nobody"}),
        ("with the card of Khandaq Community dismissed", {"blocked": [], "communityHintSeen": True,
                                                          "onlineSeenBy": "nobody"}),
        ("a value nobody knows: left out", {"blocked": [], "onlineSeenBy": "friends"}),
        ("in other letters: left out", {"blocked": [], "onlineSeenBy": "Nobody"}),
        ("not text: left out", {"blocked": [], "onlineSeenBy": 2}),
        ("a list: left out", {"blocked": [], "onlineSeenBy": ["nobody"]}),
        ("null: left out", {"blocked": [], "onlineSeenBy": None}),
        ("absent", {"blocked": []}),
    ]
    out = []
    for case, obj in cases:
        line = ref.dump(obj)
        out.append({"case": case, "section": "profile", "line": line.decode("utf-8"), "reads": ref.read_profile(line)})
    return out


def auto_delete_lines() -> list:
    """Lines with the keys of auto-delete and what a reader keeps of each: a value that reads is kept, one that does
    not is left out and the line is read without it."""
    changes = [{"period": AD.DAY, "version": 1, "at": T0 - 3_600_000, "by": "me", "default": True},
               {"period": AD.HOUR, "version": 2, "at": T0 - 60_000, "by": BILAL, "default": False}]

    def change(**edit):
        return [dict(changes[0], **edit)]

    person = {"chat": "person", "key": BILAL}
    group = {"chat": "group", "key": CHAT_ID}
    text = {"t": T0, "from": BILAL, "text": "Assalamu alaikum"}
    cases = [
        ("profile", None, "a default of a day", {"blocked": [], "autoDeleteDefault": AD.DAY}),
        ("profile", None, "a default of 0: off", {"blocked": [], "autoDeleteDefault": 0}),
        ("profile", None, "a default of 30 s, under a minute: left out", {"blocked": [], "autoDeleteDefault": 30}),
        ("profile", None, "a default of 90 s, not whole minutes: left out", {"blocked": [], "autoDeleteDefault": 90}),
        ("profile", None, "a default above a year: left out",
         {"blocked": [], "autoDeleteDefault": AD.YEAR + AD.MINUTE}),
        ("profile", None, "a default as a string: left out", {"blocked": [], "autoDeleteDefault": "86400"}),
        ("profile", None, "a default of true: left out", {"blocked": [], "autoDeleteDefault": True}),
        ("chat", None, "a person's timer: two changes, ours by the default, then theirs",
         dict(person, autoDelete=changes)),
        ("chat", None, "a person's timer turned off", dict(person, autoDelete=change(period=0))),
        ("chat", None, "16 changes", dict(person, autoDelete=[dict(changes[0], version=v + 1) for v in range(16)])),
        ("chat", None, "17 changes: left out",
         dict(person, autoDelete=[dict(changes[0], version=v + 1) for v in range(17)])),
        ("chat", None, "no change: left out", dict(person, autoDelete=[])),
        ("chat", None, "a change by another key: left out", dict(person, autoDelete=change(by=MEMBER))),
        ("chat", None, "a change by the person's key in lower case: left out",
         dict(person, autoDelete=change(by=BILAL.lower()))),
        ("chat", None, "a change of version 0: left out", dict(person, autoDelete=change(version=0))),
        ("chat", None, "a change of version 2^32: left out", dict(person, autoDelete=change(version=1 << 32))),
        ("chat", None, "a change at 0: left out", dict(person, autoDelete=change(at=0))),
        ("chat", None, "a change of 45 s: left out", dict(person, autoDelete=change(period=45))),
        ("chat", None, "a change without default: left out",
         dict(person, autoDelete=[{k: v for k, v in changes[0].items() if k != "default"}])),
        ("chat", None, "one change of two that does not read leaves out both",
         dict(person, autoDelete=[changes[0], dict(changes[1], by="them")])),
        ("chat", None, "a timer as an object, not a list: left out", dict(person, autoDelete=changes[0])),
        ("chat", None, "a person's timer on a group, though it would read on a person: left out",
         dict(group, autoDelete=change())),
        ("chat", None, "our own timer in a group, a week", dict(group, autoDeleteOwn=AD.WEEK)),
        ("chat", None, "our own timer in a group of 0: off", dict(group, autoDeleteOwn=0)),
        ("chat", None, "our own timer of -1: left out", dict(group, autoDeleteOwn=-1)),
        ("chat", None, "our own timer of 61 s: left out", dict(group, autoDeleteOwn=61)),
        ("chat", None, "our own timer on a person: left out", dict(person, autoDeleteOwn=AD.WEEK)),
        ("message", "person", "the end of a text", dict(text, expires=T0 + 3_600_000)),
        ("message", "group", "the end of a file of ours",
         {"t": T0, "from": "me", "file": {"name": "notes.txt", "size": 12, "id": GROUP_FILE_ID}, "state": "sent",
          "expires": T0 + 86_400_000}),
        ("message", "person", "the end of a call", {"t": T0, "from": "me", "call": {"seconds": 5, "answered": True},
                                                    "expires": T0 + 3_600_000}),
        ("message", "person", "an end of 0: left out", dict(text, expires=0)),
        ("message", "person", "an end of 2^53: left out", dict(text, expires=1 << 53)),
        ("message", "person", "an end as a string: left out", dict(text, expires=str(T0))),
        ("message", "saved", "an end in Saved Messages: left out",
         {"t": T0, "from": "me", "text": "Call the clinic", "expires": T0 + 3_600_000}),
    ]
    out = []
    for where, chat, case, obj in cases:
        line = ref.dump(obj)
        if where == "profile":
            reads = ref.read_profile(line)
        elif where == "chat":
            reads = ref.read_chat_header(line)
        else:
            reads = ref.read_message(line, chat)
        entry = {"case": case, "section": where, "line": line.decode("utf-8"), "reads": reads}
        if chat:
            entry["chat"] = chat
        out.append(entry)
    return out


def file_sent_lines() -> list:
    """Message lines with the time a group's file of another member said it was sent (GRP-24, sentAt) and what a
    reader keeps: a time of 1 to the line's t is kept; any other value, and the key on any other line, is left out and
    the line read without it."""
    came = T0 + 90 * 60_000
    theirs = {"t": came, "from": MEMBER, "name": "Bilal",
              "file": {"name": "voice.opus", "size": 6, "id": GROUP_FILE_ID}}
    cases = [
        ("group", "a member's voice note sent 71 minutes before it came", dict(theirs, sentAt=came - 71 * 60_000)),
        ("group", "said the time it came", dict(theirs, sentAt=came)),
        ("group", "a millisecond after it came: left out", dict(theirs, sentAt=came + 1)),
        ("group", "0: left out", dict(theirs, sentAt=0)),
        ("group", "as a string: left out", dict(theirs, sentAt=str(came - 60_000))),
        ("group", "as a fraction: left out", dict(theirs, sentAt=came - 0.5)),
        ("group", "on a file of ours: left out",
         {"t": came, "from": "me", "file": {"name": "notes.txt", "size": 12, "id": GROUP_FILE_ID}, "state": "sent",
          "sentAt": came - 60_000}),
        ("group", "on a member's text: left out",
         {"t": came, "from": MEMBER, "name": "Bilal", "text": "Salam", "sentAt": came - 60_000}),
        ("person", "on a file of a person: left out",
         {"t": came, "from": BILAL, "file": {"name": "voice.opus", "size": 6, "id": GROUP_FILE_ID},
          "sentAt": came - 60_000}),
    ]
    out = []
    for chat, case, obj in cases:
        line = ref.dump(obj)
        out.append({"case": case, "section": "message", "chat": chat, "line": line.decode("utf-8"),
                    "reads": ref.read_message(line, chat)})
    return out


def text_written_lines() -> list:
    """Message lines with the time a group's text of another member said it was written (MSG-35, written) and what a
    reader keeps: a time of 1 to the line's t is kept; any other value, and the key on any other line, is left out and
    the line read without it."""
    came = T0 + 95 * 60_000
    theirs = {"t": came, "from": MEMBER, "name": "Bilal", "text": "Salam", "gid": "0A0B0C0D"}
    cases = [
        ("group", "a member's text written 25 minutes before it came", dict(theirs, written=came - 25 * 60_000)),
        ("group", "written the moment it came", dict(theirs, written=came)),
        ("group", "with sentAt beside it: sentAt left out, written kept",
         dict(theirs, written=came - 60_000, sentAt=came - 60_000)),
        ("group", "a millisecond after it came: left out", dict(theirs, written=came + 1)),
        ("group", "0: left out", dict(theirs, written=0)),
        ("group", "as a string: left out", dict(theirs, written=str(came - 60_000))),
        ("group", "as a fraction: left out", dict(theirs, written=came - 0.5)),
        ("group", "on a text of ours: left out",
         {"t": came, "from": "me", "text": "Salam", "state": "sent", "gid": "0A0B0C0E", "written": came - 60_000}),
        ("group", "on a member's file: left out",
         {"t": came, "from": MEMBER, "name": "Bilal", "file": {"name": "voice.opus", "size": 6, "id": GROUP_FILE_ID},
          "written": came - 60_000}),
        ("person", "on a text of a person: left out",
         {"t": came, "from": BILAL, "text": "Salam", "written": came - 60_000}),
        ("saved", "in Saved Messages: left out", {"t": came, "from": "me", "text": "Salam", "written": came - 60_000}),
    ]
    out = []
    for chat, case, obj in cases:
        line = ref.dump(obj)
        out.append({"case": case, "section": "message", "chat": chat, "line": line.decode("utf-8"),
                    "reads": ref.read_message(line, chat)})
    return out


def caption_way_lines() -> list:
    """Message lines of a group with the way of the caption of a file of ours (GRP-37, captionWay) or the file a row of
    such a caption names (captionOf), and what a reader keeps: captionWay on a file of ours, the SHA-256 of the bytes
    the caption went in (64 hexadecimal digits in upper case) or ""; captionOf on a text of ours with no gid that is not
    unsent, the id of its file. Any other value, and either key on any other line, is left out and the line read
    without it, but captionOf on a member's text (caption_tail_lines)."""
    came = T0 + 97 * 60_000
    ours_id = det("a group file of ours with a caption", 32).hex().upper()
    went_in = det("the bytes a caption went in", 32).hex().upper()
    our_file = {"t": came, "from": "me", "file": {"name": "IMG_4101.jpg", "size": 48_213, "id": ours_id},
                "state": "sent"}
    our_row = {"t": came + 1, "from": "me", "text": "At the river", "state": "sent"}
    cases = [
        ("group", "the way of a caption that went in the fields: kept, and a restore applies it",
         dict(our_file, captionWay=went_in)),
        ("group", "the way of one that did not go there (\"\"): kept, and a restore applies it",
         dict(our_file, captionWay="")),
        ("group", "a row of such a caption names its file: kept", dict(our_row, captionOf=ours_id)),
        ("group", "delivered, named: kept", dict(our_row, state="delivered", captionOf=ours_id)),
        ("group", "a hash in lower case: left out", dict(our_file, captionWay=went_in.lower())),
        ("group", "a hash of 63 digits: left out", dict(our_file, captionWay=went_in[:63])),
        ("group", "the way as true: left out", dict(our_file, captionWay=True)),
        ("group", "the way on a text of ours: left out", dict(our_row, captionWay=went_in)),
        ("group", "the file named on a file of ours: left out", dict(our_file, captionOf=ours_id)),
        ("group", "the way on a member's file: left out",
         {"t": came, "from": MEMBER, "name": "A member", "file": {"name": "IMG_4101.jpg", "size": 48_213,
                                                              "id": GROUP_FILE_ID}, "captionWay": went_in}),
        ("group", "the file named on a text of ours that went as a text (gid): left out",
         dict(our_row, gid="0A0B0C0D", captionOf=ours_id)),
        ("group", "the file named on a text of ours not sent: left out",
         dict(our_row, state="unsent", captionOf=ours_id)),
        ("group", "the file named in lower case: left out", dict(our_row, captionOf=ours_id.lower())),
        ("person", "in a chat with a person: left out",
         {"t": came, "from": "me", "file": {"name": "IMG_4101.jpg", "size": 48_213, "id": FILE_ID}, "state": "sent",
          "captionWay": went_in}),
        ("saved", "in Saved Messages: left out", {"t": came, "from": "me", "text": "At the river",
                                                  "captionOf": ours_id}),
    ]
    out = []
    for chat, case, obj in cases:
        line = ref.dump(obj)
        out.append({"case": case, "section": "message", "chat": chat, "line": line.decode("utf-8"),
                    "reads": ref.read_message(line, chat)})
    return out


def caption_way_restore() -> dict:
    """A group's chat of a backup with the ways of captions, in the order of its lines, and what a restore applies of
    them (caption_marks): the way "" of a file of ours and the mark of each row of its caption, one before its file's
    line too; a hash and the mark of the row of its caption; the way "" of a file of ours with no way that a row
    names, and the mark of that row; a row that names a file not in the chat and one that names a member's file,
    each as before."""
    came = T0 + 98 * 60_000
    not_gone = det("a group file of ours whose caption did not go", 32).hex().upper()
    later = det("a group file of ours whose caption did not go, after its row", 32).hex().upper()
    in_fields = det("a group file of ours whose caption went in the fields", 32).hex().upper()
    elsewhere = det("a group file of ours in no line of the chat", 32).hex().upper()
    no_way = det("a group file of ours with no way", 32).hex().upper()
    went_in = det("the bytes a caption went in", 32).hex().upper()

    def file_of_ours(t: int, name: str, file_id: str, **way) -> dict:
        return dict({"t": t, "from": "me", "file": {"name": name, "size": 48_213, "id": file_id}, "state": "sent"},
                    **way)

    def row_of_ours(t: int, words: str, file_id: str) -> dict:
        return {"t": t, "from": "me", "text": words, "state": "sent", "captionOf": file_id}

    lines = [
        file_of_ours(came, "IMG_4201.jpg", not_gone, captionWay=""),
        row_of_ours(came + 1, "At the river", not_gone),
        row_of_ours(came + 5_000, "Before its file", later),
        file_of_ours(came + 10_000, "IMG_4202.jpg", later, captionWay=""),
        file_of_ours(came + 20_000, "IMG_4203.jpg", in_fields, captionWay=went_in),
        row_of_ours(came + 20_001, "In the fields", in_fields),
        row_of_ours(came + 30_000, "Of no file here", elsewhere),
        {"t": came + 40_000, "from": MEMBER, "name": "A member",
         "file": {"name": "IMG_4204.jpg", "size": 48_213, "id": GROUP_FILE_ID}},
        row_of_ours(came + 40_001, "Of a member's file", GROUP_FILE_ID),
        file_of_ours(came + 50_000, "IMG_4205.jpg", no_way),
        row_of_ours(came + 50_001, "Of a file with no way", no_way),
    ]
    dumped = [ref.dump(obj) for obj in lines]
    reads = [ref.read_message(line, "group") for line in dumped]
    return {"chat": "group", "lines": [line.decode("utf-8") for line in dumped], "reads": reads,
            "applies": ref.caption_marks(reads)}


def caption_tail_lines() -> list:
    """Message lines of a group with the tail of the caption of a member's file (GRP-37, captionTail) or the file of
    that member a row of such a caption names (captionOf on a member's text), and what a reader keeps: captionTail on a
    file of another member, the SHA-256 of the bytes its caption came in (64 hexadecimal digits in upper case);
    captionOf on a text of another member with no gid, the id of its file. Any other value, and captionTail on any
    other line, is left out and the line read without it."""
    came = T0 + 99 * 60_000
    tail = det("the bytes a member's caption came in", 32).hex().upper()
    ours_id = det("a group file of ours with a caption", 32).hex().upper()
    their_file = {"t": came, "from": MEMBER, "name": "A member",
                  "file": {"name": "IMG_4101.jpg", "size": 48_213, "id": GROUP_FILE_ID}}
    their_row = {"t": came + 1, "from": MEMBER, "name": "A member", "text": "At the river"}
    cases = [
        ("group", "the tail of a member's caption on the line of its file: kept, and a restore applies it",
         dict(their_file, captionTail=tail)),
        ("group", "a row of that caption names its file: kept", dict(their_row, captionOf=GROUP_FILE_ID)),
        ("group", "a row of it nothing proved (unconfirmed), named: kept",
         dict(their_row, unconfirmed=True, captionOf=GROUP_FILE_ID)),
        ("group", "a row of it that came through the history (synced), named: kept",
         dict(their_row, synced=True, captionOf=GROUP_FILE_ID)),
        ("group", "a tail in lower case: left out", dict(their_file, captionTail=tail.lower())),
        ("group", "a tail of 63 digits: left out", dict(their_file, captionTail=tail[:63])),
        ("group", "a tail of \"\": left out", dict(their_file, captionTail="")),
        ("group", "the tail on a file of ours: left out",
         {"t": came, "from": "me", "file": {"name": "IMG_4101.jpg", "size": 48_213, "id": ours_id}, "state": "sent",
          "captionTail": tail}),
        ("group", "the tail on a member's text: left out", dict(their_row, captionTail=tail)),
        ("group", "the file named on a member's text that went as a text (gid): left out",
         dict(their_row, gid="0A0B0C0E", captionOf=GROUP_FILE_ID)),
        ("group", "the file named on a member's file: left out", dict(their_file, captionOf=GROUP_FILE_ID)),
        ("group", "the file named in lower case on a member's text: left out",
         dict(their_row, captionOf=GROUP_FILE_ID.lower())),
        ("person", "in a chat with a person: left out",
         {"t": came, "from": MEMBER, "file": {"name": "IMG_4101.jpg", "size": 48_213, "id": FILE_ID},
          "captionTail": tail}),
        ("saved", "in Saved Messages: left out",
         {"t": came, "from": "me", "file": {"name": "IMG_4101.jpg", "size": 48_213, "id": FILE_ID},
          "captionTail": tail}),
    ]
    out = []
    for chat, case, obj in cases:
        line = ref.dump(obj)
        out.append({"case": case, "section": "message", "chat": chat, "line": line.decode("utf-8"),
                    "reads": ref.read_message(line, chat)})
    return out


def caption_tail_restore() -> dict:
    """A group's chat of a backup with the tails of the captions of members' files, in the order of its lines, and
    what a restore applies of them (caption_marks): a member's file with its tail and the marks of the rows of its
    caption; a row before its file's line; a caption nothing proved, its rows unconfirmed; a file with no tail whose
    row names it, as a write cut short before its mark leaves it; a row of another member that names that member's
    own file; a row that names the file of another member, one that names a file of ours and one that names a file
    not in the chat, each as before."""
    came = T0 + 100 * 60_000
    proved = det("a member's file whose caption came in the fields", 32).hex().upper()
    later = det("a member's file after a row of its caption", 32).hex().upper()
    unproved = det("a member's file whose caption nothing proved", 32).hex().upper()
    cut_short = det("a member's file whose caption was written before its tail", 32).hex().upper()
    others = det("a file of another member with a caption", 32).hex().upper()
    ours_id = det("a group file of ours a member's row names", 32).hex().upper()
    elsewhere = det("a member's file in no line of the chat", 32).hex().upper()
    names = {MEMBER: "A member", OTHER: "Another member"}

    def tail_of(what: str) -> str:
        return det("the bytes the caption of " + what + " came in", 32).hex().upper()

    def file_of(sender: str, t: int, name: str, file_id: str, **keys) -> dict:
        return dict({"t": t, "from": sender, "name": names[sender],
                     "file": {"name": name, "size": 48_213, "id": file_id}}, **keys)

    def row_of(sender: str, t: int, words: str, file_id: str, **keys) -> dict:
        return dict({"t": t, "from": sender, "name": names[sender], "text": words}, **keys, captionOf=file_id)

    lines = [
        file_of(MEMBER, came, "IMG_4301.jpg", proved, captionTail=tail_of("a proved file")),
        row_of(MEMBER, came + 1, "At the river", proved),
        row_of(MEMBER, came + 2, "Seen from the hill", proved),
        row_of(MEMBER, came + 5_000, "Before its file", later),
        file_of(MEMBER, came + 10_000, "IMG_4302.jpg", later, captionTail=tail_of("a later file")),
        file_of(MEMBER, came + 20_000, "IMG_4303.jpg", unproved, unconfirmed=True,
                captionTail=tail_of("a file nothing proved")),
        row_of(MEMBER, came + 20_001, "Nothing proved it", unproved, unconfirmed=True),
        file_of(MEMBER, came + 30_000, "IMG_4304.jpg", cut_short),
        row_of(MEMBER, came + 30_001, "Written before its tail", cut_short),
        file_of(OTHER, came + 40_000, "IMG_4305.jpg", others, captionTail=tail_of("a file of another member")),
        row_of(OTHER, came + 40_001, "Of their own file", others),
        row_of(MEMBER, came + 40_002, "Of another member's file", others),
        {"t": came + 50_000, "from": "me", "file": {"name": "IMG_4306.jpg", "size": 48_213, "id": ours_id},
         "state": "sent"},
        row_of(MEMBER, came + 50_001, "Of a file of ours", ours_id),
        row_of(MEMBER, came + 60_000, "Of no file here", elsewhere),
    ]
    dumped = [ref.dump(obj) for obj in lines]
    reads = [ref.read_message(line, "group") for line in dumped]
    return {"chat": "group", "lines": [line.decode("utf-8") for line in dumped], "reads": reads,
            "applies": ref.caption_marks(reads)}


def auto_delete_backup(x: bytes) -> dict:
    """A whole backup with every key of auto-delete, what a restore reads from it, and what a restore at AD_NOW
    writes: no message whose end is past (counted), the others with their end."""
    person_head = {"chat": "person", "key": BILAL,
                   "autoDelete": [{"period": AD.DAY, "version": 1, "at": T0 - 3_600_000, "by": "me", "default": True},
                                  {"period": AD.HOUR, "version": 2, "at": T0 - 60_000, "by": BILAL,
                                   "default": False}]}
    person_lines = [
        {"t": T0, "from": BILAL, "text": "Before the timer"},
        {"t": T0 + 1_000, "from": "me", "text": "Ended an hour ago", "state": "read", "expires": AD_NOW - 3_600_000},
        {"t": T0 + 2_000, "from": BILAL, "text": "Ends right now", "expires": AD_NOW},
        {"t": T0 + 3_000, "from": BILAL, "text": "A millisecond left", "expires": AD_NOW + 1},
        {"t": T0 + 4_000, "from": "me", "file": {"name": "garden.jpg", "size": len(PHOTO), "id": FILE_ID,
                                                 "sha256": PHOTO_SHA}, "state": "delivered",
         "expires": AD_NOW + 3_600_000},
        {"t": T0 + 5_000, "from": "me", "call": {"seconds": 40, "answered": True}, "expires": AD_NOW - 1},
    ]
    group_head = {"chat": "group", "key": CHAT_ID, "name": "Study circle", "autoDeleteOwn": AD.WEEK}
    group_lines = [
        {"t": T0 + 6_000, "from": MEMBER, "name": "Hafsa", "text": "Her timer, a day", "gid": "0A1B2C3D",
         "expires": T0 + 6_000 + 86_400_000},
        {"t": T0 + 7_000, "from": "me", "text": "Ours, a week", "gid": "00000102", "state": "delivered",
         "expires": T0 + 7_000 + 7 * 86_400_000},
        {"t": T0 + 8_000, "from": OTHER, "name": "Yusuf", "text": "No timer", "gid": "0A1B2C3F"},
    ]
    saved_head = {"chat": "saved"}
    saved_lines = [{"t": T0 + 9_000, "from": "me", "text": "Saved Messages never end", "expires": AD_NOW - 1}]
    chats = [(person_head, person_lines), (group_head, group_lines), (saved_head, saved_lines)]
    files = {PHOTO_SHA: PHOTO}
    content = ref.content(meta(ref.counts_of([lines for _, lines in chats], files), "desktop", "Amina"), ME["bytes"],
                          profile=ref.dump({"blocked": [], "autoDeleteDefault": AD.DAY}), chats=chats, files=files)
    case = backup_case("auto-delete: the default, a person's timer, our own timer in a group, the ends of messages",
                       content, x)
    got = ref.restore(bytes.fromhex(case["file"]), PASSWORD, x)
    written, ended = ref.auto_deleted(got["chats"], AD_NOW)
    case.update({"now": AD_NOW, "written": [[m["t"] for m in chat["messages"]] for chat in written],
                 "autoDeleted": ended})
    return case


def x_for(data: bytes, password: str, x: bytes):
    """The Argon2id output of the cases' password, salt and parameters when a file's header holds them (it saves the
    run); None makes the reference run Argon2id on what the header says."""
    same = data[16:32] == SALT and data[8:16] == struct.pack(">II", T, M)
    return x if password == PASSWORD and same else None


def refusals(x: bytes) -> list:
    base = ref.seal(minimal_content(), PASSWORD, SALT, PREFIX, T, M, x)
    out = []

    def add(case, data, code, password=PASSWORD):
        got = ref.restore(data, password, x_for(data, password, x))
        assert not got["ok"] and got["code"] == code, (case, got)
        out.append({"case": case, "password": password, "file": data.hex(), "code": code})

    def sealed(content):
        return ref.seal(content, PASSWORD, SALT, PREFIX, T, M, x)

    def flip(data, at):
        b = bytearray(data)
        b[at] ^= 0x01
        return bytes(b)

    two = ref.counts_of([], {})
    add("the wrong password", base, "wrong_password", password="Sabr 2026 hikmaH")
    add("a space after the password makes another password (nothing is trimmed)", base, "wrong_password",
        password=PASSWORD + " ")
    add("a scheme from the future", base[:7] + b"\x03" + base[8:], "newer")
    add("a header cut short", base[:40], "damaged")
    add("Argon2id passes 0", base[:8] + struct.pack(">I", 0) + base[12:], "damaged")
    add("Argon2id memory above 256 MiB", base[:12] + struct.pack(">I", 256 * 1024 + 1) + base[16:], "damaged")
    add("a changed salt reads as a wrong password", flip(base, 20), "wrong_password")
    add("a byte of the sealed text changed", flip(base, ref.HEADER_SIZE + 5 + 3), "damaged")
    add("the tag changed", flip(base, len(base) - 1), "damaged")
    add("the flag of the last chunk set to 0", base[:ref.HEADER_SIZE] + b"\x00" + base[ref.HEADER_SIZE + 1:],
        "damaged")
    add("the last chunk cut", base[:-1], "damaged")
    add("a byte after the last chunk", base + b"\x00", "damaged")
    add("no chunk at all", base[:ref.HEADER_SIZE], "damaged")
    add("the length of a chunk above 65536", base[:ref.HEADER_SIZE + 1] + struct.pack(">I", 65537)
        + base[ref.HEADER_SIZE + 5:], "damaged")
    # Every chunk sealed as it should be, but the first, not the last, holds 100 bytes: the length rule alone refuses it.
    k = ref.keys(PASSWORD, SALT, T, M, x)
    head = ref.header(T, M, SALT, PREFIX, k["check"])
    plain = minimal_content()
    pieces = [(0, plain[:100]), (1, plain[100:])]
    short = head + b"".join(bytes([flag]) + struct.pack(">I", len(piece))
                            + spaces.xchacha_seal(k["data"], ref.nonce(PREFIX, i), piece, head + bytes([flag]))
                            for i, (flag, piece) in enumerate(pieces))
    add("a chunk that is not the last holds fewer than 65536 bytes", short, "damaged")
    add("the meta section is not first", sealed(ref.section(2, ME["bytes"], True) + ref.section(1, meta(two), True)),
        "damaged")
    add("no identity", sealed(ref.section(1, meta(two), True)), "damaged")
    add("an identity that is not a Tox save", sealed(ref.content(meta(two), b"toxEsave" + det("x", 80))), "damaged")
    add("meta of another format", sealed(ref.content(ref.dump({"format": "khandaq-appearance"}), ME["bytes"])),
        "damaged")
    add("meta whose counts are not those of the content", sealed(ref.content(meta({"chats": 1, "messages": 0,
                                                                                  "files": 0, "fileBytes": 0}),
                                                                             ME["bytes"])), "damaged")
    add("a section the reader does not know, marked needed", sealed(ref.content(
        meta(two), ME["bytes"], extra=[(42, True, b"{}")])), "newer")
    add("a section longer than the content", sealed(minimal_content() + bytes([3, 0]) + struct.pack(">Q", 10) + b"{}"),
        "damaged")
    add("the sections out of order (a chat before the profile)", sealed(
        ref.section(1, meta(ref.counts_of([[]], {})), True) + ref.section(2, ME["bytes"], True)
        + ref.section(8, ref.dump({"chat": "saved"}) + b"\n") + ref.section(3, ref.dump({"blocked": []}))), "damaged")
    add("two profile sections", sealed(ref.content(meta(two), ME["bytes"], profile=b"{}")
                                       + ref.section(3, b"{}")), "damaged")
    add("JSON with a byte order mark", sealed(ref.content(meta(two), ME["bytes"], profile=b"\xef\xbb\xbf{}")),
        "damaged")
    add("JSON nested 17 deep", sealed(ref.content(meta(two), ME["bytes"],
                                                  profile=b'{"a":' * 17 + b"1" + b"}" * 17)), "damaged")
    add("NaN in JSON", sealed(ref.content(meta(two), ME["bytes"], profile=b'{"a":NaN}')), "damaged")
    add("a blocked key in lower case", sealed(ref.content(meta(two), ME["bytes"],
                                                          profile=ref.dump({"blocked": [STRANGER.lower()]}))),
        "damaged")
    add("an avatar that is no picture", sealed(ref.content(meta(two), ME["bytes"], avatar=b"GIF89a")), "damaged")

    def chat_refusal(case, head, lines, raw=None):
        body = raw if raw is not None else b"".join(ref.dump(o) + b"\n" for o in [head] + lines)
        counts = {"chats": 1, "messages": len(lines) if raw is None else body.count(b"\n") - 1, "files": 0,
                  "fileBytes": 0}
        add(case, sealed(ref.section(1, meta(counts), True) + ref.section(2, ME["bytes"], True)
                         + ref.section(8, body)), "damaged")

    chat_refusal("a chat key in lower case", {"chat": "person", "key": BILAL.lower()}, [])
    chat_refusal("Saved Messages with a key", {"chat": "saved", "key": BILAL}, [])
    chat_refusal("an alias on a group", {"chat": "group", "key": CHAT_ID, "alias": "x"}, [])
    chat_refusal("a message out of order", {"chat": "person", "key": BILAL},
                 [{"t": T0 + 1, "from": "me", "text": "b"}, {"t": T0, "from": "me", "text": "a"}])
    chat_refusal("a message with both a text and a file", {"chat": "person", "key": BILAL},
                 [{"t": T0, "from": "me", "text": "a", "file": {"name": "a", "size": 1, "id": FILE_ID}}])
    chat_refusal("an empty text", {"chat": "person", "key": BILAL}, [{"t": T0, "from": "me", "text": ""}])
    chat_refusal("a text with a lone surrogate", None, None,
                 raw=ref.dump({"chat": "person", "key": BILAL}) + b"\n"
                 + b'{"t":%d,"from":"me","text":"a\\ud800b"}\n' % T0)
    chat_refusal("a time that is not an integer", {"chat": "person", "key": BILAL},
                 [{"t": 1.5, "from": "me", "text": "a"}])
    chat_refusal("somebody else's message in Saved Messages", {"chat": "saved"},
                 [{"t": T0, "from": BILAL, "text": "a"}])
    chat_refusal("a state on somebody else's message", {"chat": "person", "key": BILAL},
                 [{"t": T0, "from": BILAL, "text": "a", "state": "read"}])
    chat_refusal("a group message id of 7 digits", {"chat": "group", "key": CHAT_ID},
                 [{"t": T0, "from": MEMBER, "text": "a", "gid": "0A1B2C3"}])
    chat_refusal("a call in a group", {"chat": "group", "key": CHAT_ID},
                 [{"t": T0, "from": "me", "call": {"seconds": 1, "answered": True}}])
    chat_refusal("an actor of a reaction that is neither me, a key nor its hash", {"chat": "person", "key": BILAL},
                 [{"t": T0, "from": BILAL, "text": "a", "reactions": [{"e": "x", "by": ["bilal"]}]}])
    chat_refusal("a file without its id", {"chat": "person", "key": BILAL},
                 [{"t": T0, "from": BILAL, "file": {"name": "a", "size": 1}}])
    chat_refusal("a line ending in a carriage return", None, None,
                 raw=ref.dump({"chat": "person", "key": BILAL}) + b"\r\n")
    chat_refusal("an empty line", None, None, raw=ref.dump({"chat": "person", "key": BILAL}) + b"\n\n")
    chat_refusal("a chat without its last line feed", None, None, raw=ref.dump({"chat": "person", "key": BILAL}))
    # Too large to write out: its content in parts, which a client seals with "sealedWith" and checks by the hash.
    filler = ref.LINE_MAX - 30
    head = ref.dump({"chat": "person", "key": BILAL}) + b"\n" + b'{"t":%d,"from":"me","text":"' % T0
    tail = b'"}\n'
    body = head + b"a" * filler + tail
    counts = {"chats": 1, "messages": 1, "files": 0, "fileBytes": 0}
    lead = ref.section(1, meta(counts), True) + ref.section(2, ME["bytes"], True) + bytes([8, 0]) \
        + struct.pack(">Q", len(body)) + head
    data = sealed(lead + b"a" * filler + tail)
    got = ref.restore(data, PASSWORD, x)
    assert not got["ok"] and got["code"] == "damaged", got
    out.append({"case": "a line above 256 KiB", "password": PASSWORD,
                "contentParts": [{"hex": lead.hex()}, {"byte": "61", "count": filler}, {"hex": tail.hex()}],
                "sha256": hashlib.sha256(data).hexdigest(), "code": "damaged"})
    counts = {"chats": 2, "messages": 0, "files": 0, "fileBytes": 0}
    add("two sections of one chat", sealed(ref.section(1, meta(counts), True) + ref.section(2, ME["bytes"], True)
                                            + ref.section(8, ref.dump({"chat": "saved"}) + b"\n")
                                            + ref.section(8, ref.dump({"chat": "saved"}) + b"\n")), "damaged")
    wrong = {PHOTO_SHA: VOICE}
    add("a file whose bytes do not hash to its name", sealed(ref.content(meta(ref.counts_of([], wrong)), ME["bytes"],
                                                                         files=wrong)), "damaged")
    return out


def multi_chunk_refusals(x: bytes) -> list:
    """Cases on a file of three chunks (content 131077 bytes, the chunk case above): what to do to it, and the code."""
    data = ref.seal(pattern(131077), PASSWORD, SALT, PREFIX, T, M, x)
    size = ref.CHUNK + ref.TAG + 5
    first = data[ref.HEADER_SIZE:ref.HEADER_SIZE + size]
    second = data[ref.HEADER_SIZE + size:ref.HEADER_SIZE + 2 * size]
    cases = [
        ("the second chunk dropped", {"drop": [1]},
         data[:ref.HEADER_SIZE] + first + data[ref.HEADER_SIZE + 2 * size:]),
        ("the first two chunks swapped", {"swap": [0, 1]},
         data[:ref.HEADER_SIZE] + second + first + data[ref.HEADER_SIZE + 2 * size:]),
        ("cut right after the second chunk", {"cutAfter": 1}, data[:ref.HEADER_SIZE + 2 * size]),
        ("the second chunk marked last", {"flagLast": 1},
         data[:ref.HEADER_SIZE + size] + b"\x01" + data[ref.HEADER_SIZE + size + 1:]),
    ]
    out = []
    for case, edit, edited in cases:
        got = ref.restore(edited, PASSWORD, x)
        assert not got["ok"] and got["code"] == "damaged", (case, got)
        out.append({"case": case, "base": "131077 bytes of content", "edit": edit,
                    "sha256": hashlib.sha256(edited).hexdigest(), "code": "damaged"})
    return out


# ---- version 1 -------------------------------------------------------------------------------------------------------

V1_PASSWORD = "Gülnar 2026"   # a decomposed u-umlaut: version 1 reads it as typed, without NFC


def v1_cases() -> dict:
    salt, iv = det("v1 salt", 16), det("v1 iv", 12)
    db, vfs = b"SQLite format 3\x00" + det("v1 db", 200), det("v1 vfs", 300)
    data = ref.v1_seal(V1_PASSWORD, salt, iv, T0, 10_9000, "0123abcdEF_keyString_with_=symbols/and+stuff",
                       ME["bytes"], db, vfs)
    got = ref.v1_open(data, V1_PASSWORD, 10_9000)
    assert got["ok"] and got["store"] == "kept", got
    cases = []

    def case(name, blob, password, client, running, code, store=None):
        result = ref.read_any(blob, password, client, running)
        assert (result["ok"] and code is None) or (not result["ok"] and result["code"] == code), (name, result)
        one = {"case": name, "file": "the file" if blob is data else blob.hex(), "password": password,
               "client": client, "runningVersionCode": running, "code": code}
        # Since 26.12.2026 (section 2.6): what comes of the media store when Android restores the file.
        if code is None:
            assert result["store"] == store, (name, result["store"])
            one["store"] = store
        cases.append(one)

    case("Android restores it", data, V1_PASSWORD, "android", 10_9000, None, "kept")
    case("iOS does not read it", data, V1_PASSWORD, "ios", 0, "android_v1")
    case("the desktop does not read it", data, V1_PASSWORD, "desktop", 0, "android_v1")
    case("the password in NFC is another password in version 1", data,
         "Gülnar 2026", "android", 10_9000, "wrong_password")
    case("made by a newer Android", data, V1_PASSWORD, "android", 10_8999, "newer")
    newer = ref.v1_seal(V1_PASSWORD, salt, iv, T0, 10_9000, "0123abcdEF_keyString_with_=symbols/and+stuff",
                        ME["bytes"], db, vfs, version=2)
    case("a manifest of another version", newer, V1_PASSWORD, "android", 10_9000, "newer")
    bad = bytearray(data)
    bad[-len(vfs) - 9 - 10] ^= 1
    case("a byte of the database changed", bytes(bad), V1_PASSWORD, "android", 10_9000, "damaged")
    case("the media store cut short", data[:-1], V1_PASSWORD, "android", 10_9000, None, "empty")
    changed = bytearray(data)
    changed[-10] ^= 1
    case("a byte of the media store changed", bytes(changed), V1_PASSWORD, "android", 10_9000, None, "empty")
    return {"file": data.hex(), "password": V1_PASSWORD, "passwordUtf8": V1_PASSWORD.encode("utf-8").hex(),
            "iterations": ref.V1_ITERS_WRITE, "salt": salt.hex(), "iv": iv.hex(),
            "key": ref.v1_key(V1_PASSWORD, salt, ref.V1_ITERS_WRITE).hex(),
            "manifest": {"version": 1, "created": T0, "versionCode": 10_9000,
                         "dbKey": got["manifest"]["dbKey"], "toxSha256": hashlib.sha256(ME["bytes"]).hexdigest()},
            "dbSha256": hashlib.sha256(db).hexdigest(), "vfsSha256": hashlib.sha256(vfs).hexdigest(),
            "cases": cases}


# ---- the whole file --------------------------------------------------------------------------------------------------

def topic_drafts_lines() -> list:
    """Chat lines of a group with the drafts of its topics (GRP-16, topicDrafts) and what a reader keeps of each: 1 to
    100 topics, each by its id (16 hexadecimal digits in upper case, not all 0) to its words (a text of 1 byte to
    64 KiB), the words together at most 64 KiB, on a group's line alone; kept whole or left out whole, never refused."""
    group = {"chat": "group", "key": CHAT_ID, "draft": "Bring the charger"}
    one, two = "0A1B2C3D4E5F6071", "7F00000000000001"
    many = ["%016X" % (i + 1) for i in range(ref.TOPIC_DRAFTS_MAX + 1)]
    cases = [
        ("two topics", dict(group, topicDrafts={one: "Tickets for the train", two: "Photos from the trip"})),
        ("a line feed and a word in Arabic", dict(group, topicDrafts={one: "Two points:\nملاحظة"})),
        ("without a draft of General", {"chat": "group", "key": CHAT_ID, "topicDrafts": {two: "Photos from the trip"}}),
        ("100 topics", dict(group, topicDrafts={topic: "x" for topic in many[:ref.TOPIC_DRAFTS_MAX]})),
        ("101 topics: left out", dict(group, topicDrafts={topic: "x" for topic in many})),
        ("one topic of 64 KiB", dict(group, topicDrafts={one: "a" * ref.DRAFT_MAX})),
        ("64 KiB and 1 byte together: left out",
         dict(group, topicDrafts={one: "a" * (ref.DRAFT_MAX // 2), two: "b" * (ref.DRAFT_MAX // 2 + 1)})),
        ("no topic: left out", dict(group, topicDrafts={})),
        ("an id in small letters: left out", dict(group, topicDrafts={one.lower(): "Tickets for the train"})),
        ("an id of 15 digits: left out", dict(group, topicDrafts={one[:15]: "Tickets for the train"})),
        ("an id of 17 digits: left out", dict(group, topicDrafts={one + "0": "Tickets for the train"})),
        ("an id of 16 zeros: left out", dict(group, topicDrafts={ref.ZERO_TOPIC: "Tickets for the train"})),
        ("empty words: left out", dict(group, topicDrafts={one: ""})),
        ("words that are not text: left out", dict(group, topicDrafts={one: 7})),
        ("one topic that does not read leaves out all",
         dict(group, topicDrafts={one: "Tickets for the train", two: ""})),
        ("a list, not an object: left out",
         dict(group, topicDrafts=[{"topic": one, "draft": "Tickets for the train"}])),
        ("on a person's line: left out",
         {"chat": "person", "key": BILAL, "topicDrafts": {one: "Tickets for the train"}}),
        ("in Saved Messages: left out", {"chat": "saved", "topicDrafts": {one: "Tickets for the train"}}),
    ]
    out = []
    for case, obj in cases:
        line = ref.dump(obj)
        out.append({"case": case, "section": "chat", "line": line.decode("utf-8"), "reads": ref.read_chat_header(line)})
    return out


def build(slow: bool) -> dict:
    x = ref.keys(PASSWORD, SALT, T, M)["x"]
    writer_case, writer_password, writer_salt, wt, wm, writer_x = WRITER
    if slow:
        assert spaces.argon2id(spaces.normalize_password(writer_password), det(writer_salt, 16), wt, wm).hex() \
            == writer_x, "the pure-Python Argon2id disagrees with the answer written here"
    kdf = [kdf_case(*c) for c in KDF] + [kdf_case(writer_case, writer_password, writer_salt, wt, wm,
                                                  bytes.fromhex(writer_x))]
    unknown_optional = full_content(extra=[(42, False, b"a section of a newer version")])
    return {
        "how_to_read": [
            "The vectors of %s; made by build_profile_backup_vectors.py from plain bytes." % RULE,
            "kdf: X = Argon2id(passwordUtf8 = NFC of password, salt, t, m KiB, p = 1, 32 bytes), dataKey and check "
            "= HKDF-SHA256(X, empty salt, 'khandaq backup v2 data' / 'khandaq backup v2 check'), 32 and 16 bytes.",
            "passwords: the rule of a new backup password (spaces_reference.password_problem): null, short, weak or "
            "empty.",
            "chunks: the content is pattern(n), byte i = (7 i + 3) mod 251, sealed with the password, salt, prefix, "
            "t and m of 'sealedWith'; file is given whole when it is small, else its size, SHA-256, header and the "
            "last 40 bytes.",
            "backups: whole files and what a restore reads from them ('reads'); a client's restore reads the same.",
            "refusals: whole files a restore refuses, with the code; one too large to write out gives its content "
            "in parts (hex, or a byte repeated count times) to seal with sealedWith, and the SHA-256 of the file. "
            "multiChunk: edits of the 131077-byte chunk case (drop or swap chunks by index, cut after a chunk, mark "
            "a chunk last), the SHA-256 of the result.",
            "kindOfFile: what Import profile does with a file from its first bytes.",
            "v1: Android's version 1 file and how each client takes it.",
            "autoDelete (docs/AUTO-DELETE.md 8.3): lines: a line of the profile section, a chat line or a message "
            "line (of the chat named) and what a reader keeps of it ('reads'): a value of auto-delete that does not "
            "read is left out, never refused. backup: a whole file read as in backups, and what a restore at 'now' "
            "writes: 'written', the t of the messages of each chat in order, and 'autoDeleted', how many had ended.",
            "communityHint (docs/COMMUNITY-HINT.md rule 9): lines: a line of the profile section with communityHintSeen "
            "and what a reader keeps of it ('reads'): only the JSON value true; any other value is left out.",
            "onlineSeenBy (docs/DESIGN-online-badge.md 12.9): lines: a line of the profile section with onlineSeenBy "
            "and what a reader keeps of it ('reads'): everyone, contacts or nobody; any other value is left out.",
            "captionWay (GRP-37, docs/PROFILE-BACKUP.md 4.7): lines: a group's message line with captionWay or "
            "captionOf and what a reader keeps of it ('reads'): each kept when it reads, else left out. restore: the "
            "message lines of a group's chat, what a reader keeps of each ('reads') and what a restore applies of them "
            "('applies'): 'ways', [the index of a file of ours, the way its row takes]: its line's, \"\" or the hash, "
            "or \"\" for one with none that the captionOf of a row of ours names; 'tails', [the index of a member's "
            "file, the hash its row takes] (captionTail); and 'marks', [the index of a row, the index of the file "
            "whose row it names].",
            "captionTail (GRP-37, docs/PROFILE-BACKUP.md 4.7): lines: a group's message line with captionTail, or "
            "captionOf on a member's text, and what a reader keeps of it ('reads'): each kept when it reads, else left "
            "out. restore: the message lines of a group's chat, what a reader keeps of each ('reads') and what a "
            "restore applies of them ('applies', as in captionWay): 'tails', [the index of a member's file, the hash "
            "its row takes]; and 'marks', [the index of a member's row, the index of the file of that member whose "
            "row it names].",
            "topicDrafts (GRP-16, docs/PROFILE-BACKUP.md 4.7): lines: a group's chat line with the drafts of its "
            "topics and what a reader keeps of it ('reads'): the key whole when it reads, else none of it.",
        ],
        "sealedWith": {"password": PASSWORD, "salt": SALT.hex(), "prefix": PREFIX.hex(), "t": T, "m": M,
                       "x": x.hex()},
        "limits": {"chunk": ref.CHUNK, "tMin": ref.T_MIN, "tMax": ref.T_MAX, "mMinKib": ref.M_MIN_KIB,
                   "mMaxKib": ref.M_MAX_KIB, "tWrite": ref.T_WRITE, "mWriteKib": ref.M_WRITE_KIB,
                   "lineMax": ref.LINE_MAX, "jsonDepthMax": ref.JSON_DEPTH_MAX,
                   "sectionMax": {ref.KINDS[k]: v for k, v in ref.SECTION_MAX.items()}},
        "people": {"me": {"public": ME["public"], "nospam": ME["nospam"], "save": ME["bytes"].hex()},
                   "bilal": BILAL, "group": CHAT_ID, "member": MEMBER, "other": OTHER, "stranger": STRANGER},
        "hashedKeys": [{"key": k, "hashed": ref.hashed_key(k)} for k in (BILAL, MEMBER, BILAL.lower())],
        "kdf": kdf,
        "passwords": [{"password": p, "problem": spaces.password_problem(p)} for p, _ in PASSWORD_RULE],
        "chunks": [chunk_case(n, x) for n in CHUNK_SIZES],
        "backups": [
            backup_case("the identity alone", minimal_content(), x),
            backup_case("everything: profile, avatar, look with its photo, chat looks, a chat picture, a person, a "
                        "group, Saved Messages and two files", full_content(), x),
            backup_case("an optional section of a newer version is skipped", unknown_optional, x),
            backup_case("the look of a newer version is not restored, the rest is",
                        full_content(mutate=lambda parts: parts.update(
                            look=look_file(False).replace(b'"version": 1', b'"version": 3'))), x),
            backup_case("no files: the history names them, they are not here",
                        full_content(mutate=lambda parts: parts.update(
                            files={}, meta=meta(ref.counts_of([l for _, l in parts["chats"]], {}), "ios",
                                                "Amina"))), x),
        ],
        "refusals": refusals(x),
        "multiChunk": multi_chunk_refusals(x),
        "kindOfFile": [{"head": h.hex(), "kind": ref.kind_of_file(h)} for h in (
            ref.MAGIC + b"\x02", ref.MAGIC + b"\x01", ME["bytes"][:8], b"toxEsave", b"KHQBK2\n\x02",
            b"\x89PNG\r\n\x1a\n")],
        "v1": v1_cases(),
        "autoDelete": {"lines": auto_delete_lines(), "backup": auto_delete_backup(x)},
        "communityHint": {"lines": community_hint_lines()},
        "fileSent": {"lines": file_sent_lines()},
        "textWritten": {"lines": text_written_lines()},
        "captionWay": {"lines": caption_way_lines(), "restore": caption_way_restore()},
        "captionTail": {"lines": caption_tail_lines(), "restore": caption_tail_restore()},
        "onlineSeenBy": {"lines": online_seen_by_lines()},
        "topicDrafts": {"lines": topic_drafts_lines()},
    }


def sodium_checks(vectors: dict) -> int:
    lib = spaces.sodium()
    if lib is None:
        print("libsodium not found: the KDF and AEAD cases rest on the pure-Python reference")
        return 0
    import ctypes
    checked = 0
    for case in vectors["kdf"]:
        x = spaces.sodium_argon2id(lib, bytes.fromhex(case["passwordUtf8"]), bytes.fromhex(case["salt"]), case["t"],
                                   case["m"])
        assert x.hex() == case["x"], case["case"]
        checked += 1
    sealed_with = vectors["sealedWith"]
    k = ref.keys(sealed_with["password"], bytes.fromhex(sealed_with["salt"]), sealed_with["t"], sealed_with["m"],
                 bytes.fromhex(sealed_with["x"]))
    data = bytes.fromhex(vectors["backups"][1]["file"])
    head, at, index = data[:ref.HEADER_SIZE], ref.HEADER_SIZE, 0
    while at < len(data):
        flag = data[at]
        (length,) = struct.unpack(">I", data[at + 1:at + 5])
        plain = data[at + 5:at + 5 + length + ref.TAG]
        opened = ctypes.create_string_buffer(length)
        out_len = ctypes.c_ulonglong(0)
        status = lib.crypto_aead_xchacha20poly1305_ietf_decrypt(
            opened, ctypes.byref(out_len), None, plain, ctypes.c_ulonglong(len(plain)), head + bytes([flag]),
            ctypes.c_ulonglong(len(head) + 1), ref.nonce(bytes.fromhex(sealed_with["prefix"]), index), k["data"])
        assert status == 0, "libsodium does not open chunk %d" % index
        at, index, checked = at + 5 + length + ref.TAG, index + 1, checked + 1
    public = ctypes.create_string_buffer(32)
    secret = bytes.fromhex(vectors["people"]["me"]["save"])[16 + 4 + 32:16 + 4 + 64]
    assert lib.crypto_scalarmult_curve25519_base(public, secret) == 0
    assert public.raw.hex().upper() == vectors["people"]["me"]["public"], "X25519"
    return checked + 1


def main(argv: list) -> int:
    check = "--check" in argv
    slow = "--slow" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(HERE / "profile_backup_vectors.json")]
    vectors = build(slow)
    text = json.dumps(vectors, indent=1, ensure_ascii=False) + "\n"
    sodium = sodium_checks(vectors)
    target = Path(files[0])
    summary = ("%d kdf, %d chunk, %d backup, %d refusal, %d multi-chunk, %d v1, %d auto-delete line, %d community "
               "hint line, %d file sent line, %d text written line, %d caption way line, %d caption tail line, "
               "%d online seen by line, %d topic drafts line cases; %d checked against libsodium") % (
        len(vectors["kdf"]), len(vectors["chunks"]), len(vectors["backups"]), len(vectors["refusals"]),
        len(vectors["multiChunk"]), len(vectors["v1"]["cases"]), len(vectors["autoDelete"]["lines"]),
        len(vectors["communityHint"]["lines"]), len(vectors["fileSent"]["lines"]),
        len(vectors["textWritten"]["lines"]), len(vectors["captionWay"]["lines"]),
        len(vectors["captionTail"]["lines"]),
        len(vectors["onlineSeenBy"]["lines"]),
        len(vectors["topicDrafts"]["lines"]), sodium)
    if check:
        if not target.exists() or target.read_text(encoding="utf-8") != text:
            print("%s is not what the reference makes: run without --check" % target.name)
            return 1
        print("%s: ok (%s)" % (target.name, summary))
        return 0
    target.write_text(text, encoding="utf-8")
    print("wrote %s (%s)" % (target.name, summary))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
