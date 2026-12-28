#!/usr/bin/env python3
"""The shared test vectors of one text up to 4096 characters (task 50, docs/LONG-TEXTS.md, parity MSG-44): the rules
of the contract as a reference implementation, the cases, and long_text_vectors.json, which the tests of the clients
read.

    python3 -I build_long_text_vectors.py [--check] [FILE]     FILE: long_text_vectors.json next to this script

Every expected value is written by hand and must be what the reference says; --check also fails when the file differs
from what this script writes. Standard library only.

A length is counted in UTF-16 code units, as Java's String, Foundation's NSString and Qt's QString count it, and a
place in a text is an index in those units. The JSON writes every character that is invisible, combining, a space
other than U+0020, or a glyph scripts/check-forbidden-glyphs.py bans as a \\u escape, so the file reads and checks
clean; a JSON reader gets the same text either way.
"""
import hashlib
import json
import struct
import sys
import unicodedata
from pathlib import Path

RULE = "docs/LONG-TEXTS.md"
PARITY_ROW = "MSG-44"

# ---- the cut (section 2) ----
LIMIT = 4096                # UTF-16 code units of one message, the head not counted
LINE_BREAKS = (0x000A, 0x000D, 0x2028, 0x2029)
SPACES = (0x0009, 0x0020, 0x3000)
STOPS = (0x0021, 0x002E, 0x003F, 0x061F, 0x06D4, 0x0964, 0x0965, 0x2026)    # a space follows them
FULL_STOPS = (0x3002, 0xFF01, 0xFF1F, 0xFF61)                               # nothing needs to follow them
CLOSERS = (0x0022, 0x0027, 0x0029, 0x005D, 0x007D, 0x00BB, 0x2019, 0x201D,
           0x3009, 0x300B, 0x300D, 0x300F, 0x3011, 0xFF09, 0xFF3D, 0xFF5D)
ZWJ = 0x200D
SKIN_TONES = (0x1F3FB, 0x1F3FF)
TAGS = (0xE0020, 0xE007F)
REGIONAL_INDICATORS = (0x1F1E6, 0x1F1FF)

# ---- the counter (section 3) ----
COUNTER_LEFT = 409          # shown once at most this many are left: left * 10 < LIMIT

# ---- a text to a person (section 4) ----
MESSAGE_BYTES = 1334        # the text one Tox message holds: 1372 less the 38 msgV3 keeps for its id and time
GRACE_MS = 10_000           # how long a whole text that waits gives a friend's first keepalive after its link came
KEEPALIVE_MS = 30_000       # a keepalive every 30 s while the link is up, the first at once
PKT_CHUNK = 182
PKT_CHUNK_ACK = 183
PKT_KEEPALIVE = 185
FLAG_REASSEMBLES = 0x01
CHUNK_HEADER = 13           # [182][message id 8][index u16][count u16]
CHUNK_PAYLOAD_MAX = 1360    # 1373, the most a lossless packet carries, less the header
CHUNK_SEND = 1024           # what a sender puts in a chunk (Android takes 256 or 512 on a weak link)
CHUNK_COUNT_MAX = 4096
CHUNKED_BYTES_MAX = 1024 * 1024
PAYLOAD_PREFIX = 36         # [hash 32][sent u32]
ASSEMBLIES_PER_FRIEND = 4
ASSEMBLIES_ALL = 24
ASSEMBLY_BYTES_ALL = 8 * 1024 * 1024
ASSEMBLY_IDLE_MS = 120_000

# ---- an edit (section 6) ----
PKT_EDIT = 186
EDIT_MAGIC = b"KQ"
EDIT_V1_HEADER = 40         # [186]['K']['Q'][1][hash 32][edit time u32]
EDIT_V1_BYTES = 1300
EDIT_V2_HEADER = 42         # [186]['K']['Q'][2][hash 32][edit time u32][index u8][count u8]
EDIT_V2_SLICE = 1331        # 1373 less the header
EDIT_V2_COUNT_MAX = 16
EDIT_ASSEMBLIES_PER_FRIEND = 2
EDIT_ASSEMBLIES_ALL = 16
EDIT_ASSEMBLY_IDLE_MS = 60_000

# ---- a group (section 7, version 2) ----
PART_BYTES = 1372           # the most one message of a group holds, toxcore's TOX_GROUP_MAX_MESSAGE_LENGTH
PART_FLOOR = 1029           # a part ends in the last quarter of its room: never shorter than 1030 bytes for a better
                            # place
GROUP_MAGIC = bytes.fromhex("667788113435")
GROUP_VERSION = 0x02
PKT_WHOLE = 0x6E
MAP_HEAD = 10               # [magic 6][version][6E][flags][count]
MAP_COUNT_MIN = 2
MAP_COUNT_MAX = 16
SHA256_SIZE = 32
SIGNATURE_SIZE = 64
KEY_SIZE = 32
ID_SIZE = 4
WHOLE_BYTES_MAX = 3 * LIMIT + PART_BYTES    # 4096 units of three bytes each and a head of 1372: 13660
WHOLE_DOMAIN = b"KQ-WHOLE-1"
MAPS_PER_MEMBER = 8
MAPS_PER_GROUP = 64
MAP_WAIT_MS = 60_000
TOPIC_HEAD = b"[KQ|t|"     # the block of a topic (docs/DESIGN-group-topics.md 12.2): every message of it opens with it
TOPIC_ID_SIZE = 16
TOPIC_BLOCK = len(TOPIC_HEAD) + TOPIC_ID_SIZE + 2   # 24: the head, the id, "]" and a line feed
TOPIC_ROOM = PART_BYTES - TOPIC_BLOCK              # 1348: the room of a part in a topic


# =====================================================================================================================
# UTF-16


def utf16(text):
    raw = text.encode("utf-16-le", "surrogatepass")
    return list(struct.unpack("<%dH" % (len(raw) // 2), raw))


def is_high(unit):
    return 0xD800 <= unit <= 0xDBFF


def is_low(unit):
    return 0xDC00 <= unit <= 0xDFFF


def code_point_at(units, i):
    """The code point that starts at i."""
    if is_high(units[i]) and i + 1 < len(units) and is_low(units[i + 1]):
        return 0x10000 + ((units[i] - 0xD800) << 10) + (units[i + 1] - 0xDC00)
    return units[i]


def code_point_before(units, i):
    """The code point that ends at i, and where it starts."""
    if is_low(units[i - 1]) and i >= 2 and is_high(units[i - 2]):
        return 0x10000 + ((units[i - 2] - 0xD800) << 10) + (units[i - 1] - 0xDC00), i - 2
    return units[i - 1], i - 1


def inside_pair(units, i):
    return 0 < i < len(units) and is_high(units[i - 1]) and is_low(units[i])


# =====================================================================================================================
# The cut (section 2)


def extends(cp):
    """A code point that belongs to the one before it: a mark, ZWJ, a skin tone, a tag."""
    return (unicodedata.category(chr(cp)) in ("Mn", "Me", "Mc") or cp == ZWJ
            or SKIN_TONES[0] <= cp <= SKIN_TONES[1] or TAGS[0] <= cp <= TAGS[1])


def is_regional(cp):
    return REGIONAL_INDICATORS[0] <= cp <= REGIONAL_INDICATORS[1]


def holds_together(units, i):
    """Whether the code points on both sides of i stay in one message (rule 4 never cuts there)."""
    if i <= 0 or i >= len(units):
        return False
    if inside_pair(units, i):
        return True
    before, start = code_point_before(units, i)
    after = code_point_at(units, i)
    if before == 0x000D and after == 0x000A:
        return True
    if before == ZWJ or extends(after):
        return True
    if is_regional(before) and is_regional(after):
        count = 1
        j = start
        while j > 0:
            cp, j = code_point_before(units, j)
            if not is_regional(cp):
                break
            count += 1
        return count % 2 == 1
    return False


def dropped(unit):
    return unit in LINE_BREAKS or unit in SPACES


def trim_end(units, floor, end):
    while end > floor and dropped(units[end - 1]):
        end -= 1
    return end


def skip_space(units, i):
    while i < len(units) and dropped(units[i]):
        i += 1
    return i


def starts_well(units, i):
    """Whether a message may start at i: never with a code point that belongs to the one before it."""
    return i >= len(units) or not extends(code_point_at(units, i))


def at_space(units, a, i):
    """A cut at the white space at i: the message ends before its run and the next starts after it."""
    end = trim_end(units, a, i)
    following = skip_space(units, i)
    return (end, following) if end > a and starts_well(units, following) else None


def at_stop(units, a, p):
    """A cut right after a sentence: a stop and the closers after it, before a space unless a full stop ends it."""
    marks = STOPS + FULL_STOPS + CLOSERS
    if units[p - 1] not in marks or units[p] in marks:
        return None
    j = p
    stop = full = False
    while j > a and units[j - 1] in marks:
        j -= 1
        stop = stop or units[j] in STOPS + FULL_STOPS
        full = full or units[j] in FULL_STOPS
    if not stop or (not full and not dropped(units[p])):
        return None
    following = skip_space(units, p)
    return (p, following) if starts_well(units, following) else None


def best_cut(units, a, limit):
    """Where the message whose counted part starts at a ends, and where the next one starts."""
    end = a + limit
    floor = a + limit // 2
    for i in range(end, floor, -1):
        if units[i] in LINE_BREAKS:
            cut = at_space(units, a, i)
            if cut:
                return cut
    for p in range(end, floor, -1):
        cut = at_stop(units, a, p)
        if cut:
            return cut
    for i in range(end, floor, -1):
        if units[i] in SPACES:
            cut = at_space(units, a, i)
            if cut:
                return cut
    for p in range(end, a, -1):
        if not holds_together(units, p):
            return p, p
    for p in range(end, a, -1):
        if not inside_pair(units, p):
            return p, p
    raise ValueError("a limit of %d cannot hold a code point" % limit)


def ranges(text, head, limit=LIMIT):
    """Where each message of text lies, as [start, end) in UTF-16 units: the head (the reply header and what else
    opens the text before the words) stays in the first and is not counted."""
    units = utf16(text)
    n = len(units)
    if n == 0:
        return []
    head = max(0, min(head, n))
    out = []
    start = 0
    counted = head
    while True:
        if n - counted <= limit:
            out.append([start, n])
            return out
        end, following = best_cut(units, counted, limit)
        out.append([start, end])
        if following >= n:
            return out
        start = counted = following


# =====================================================================================================================
# The counter (section 3)


def counter(text, head, edit):
    """What the counter under the field says: None, or what it shows and its number."""
    body = len(utf16(text)) - head
    left = LIMIT - body
    if left * 10 >= LIMIT:
        return None
    if left >= 0:
        return {"shows": "left", "n": left}
    if edit:
        return {"shows": "over", "n": -left}
    return {"shows": "messages", "n": len(ranges(text, head))}


# =====================================================================================================================
# A text to a person (section 4)


def goes(case):
    """How one message of a text to a person goes: one Tox message, chunks, a whole row that waits, or parts."""
    if case["bytes"] <= MESSAGE_BYTES:
        return "one"
    if case["online"]:
        if case["live"] is True:
            return "chunks"
        if case["live"] is None and case["remembered"] is True and case["onlineMs"] < GRACE_MS:
            return "waits"
        return "parts"
    return "waits" if case["remembered"] is True else "parts"


def keepalive_reassembles(packet):
    return len(packet) >= 2 and packet[0] == PKT_KEEPALIVE and (packet[1] & FLAG_REASSEMBLES) != 0


def chunk_packets(hash_, sent, text, size):
    payload = hash_ + struct.pack(">I", sent) + text.encode("utf-8")
    count = (len(payload) + size - 1) // size
    return [bytes([PKT_CHUNK]) + hash_[:8] + struct.pack(">HH", i, count) + payload[i * size:(i + 1) * size]
            for i in range(count)]


def read_chunks(packets):
    """What a receiver takes of these packets, in the order they came: the texts it shows, each once complete."""
    assemblies = {}
    texts = []
    for packet in packets:
        if len(packet) < CHUNK_HEADER or packet[0] != PKT_CHUNK:
            continue
        message_id = packet[1:9]
        index, count = struct.unpack(">HH", packet[9:13])
        piece = packet[CHUNK_HEADER:]
        if not (1 <= count <= CHUNK_COUNT_MAX and index < count and 1 <= len(piece) <= CHUNK_PAYLOAD_MAX):
            continue
        assembly = assemblies.setdefault(message_id, {"count": count, "pieces": {}})
        if assembly["count"] != count or index in assembly["pieces"]:
            continue
        assembly["pieces"][index] = piece
        if sum(len(p) for p in assembly["pieces"].values()) > CHUNKED_BYTES_MAX:
            del assemblies[message_id]
            continue
        if len(assembly["pieces"]) < count:
            continue
        del assemblies[message_id]
        payload = b"".join(assembly["pieces"][i] for i in range(count))
        if len(payload) >= PAYLOAD_PREFIX and payload[:8] == message_id:
            hash_, sent, words = payload[:32], struct.unpack(">I", payload[32:36])[0], payload[36:]
        else:
            hash_, sent, words = hashlib.sha256(message_id + payload).digest(), 0, payload
        try:
            texts.append({"hash": hash_.hex().upper(), "sent": sent, "text": words.decode("utf-8")})
        except UnicodeDecodeError:
            continue
    return texts


# =====================================================================================================================
# An edit (section 6)


def edit_way(text):
    size = len(text.encode("utf-8"))
    if size <= EDIT_V1_BYTES:
        return {"version": 1, "packets": 1}
    count = (size + EDIT_V2_SLICE - 1) // EDIT_V2_SLICE
    return {"version": 2, "packets": count} if count <= EDIT_V2_COUNT_MAX else None


def edit_packets(hash_, edit_time, text):
    words = text.encode("utf-8")
    way = edit_way(text)
    head = bytes([PKT_EDIT]) + EDIT_MAGIC
    if way["version"] == 1:
        return [head + b"\x01" + hash_ + struct.pack(">I", edit_time) + words]
    count = way["packets"]
    return [head + b"\x02" + hash_ + struct.pack(">IBB", edit_time, i, count)
            + words[i * EDIT_V2_SLICE:(i + 1) * EDIT_V2_SLICE] for i in range(count)]


def read_edits(packets):
    """The edits a receiver applies of these packets, in the order they came."""
    assemblies = {}
    edits = []
    for packet in packets:
        if len(packet) < 5 or packet[0] != PKT_EDIT or packet[1:3] != EDIT_MAGIC:
            continue
        if packet[3] == 1:
            words = packet[EDIT_V1_HEADER:]
            if len(packet) < EDIT_V1_HEADER + 1 or len(words) > EDIT_V1_BYTES:
                continue
            hash_, edit_time = packet[4:36], struct.unpack(">I", packet[36:40])[0]
        elif packet[3] == 2:
            if len(packet) < EDIT_V2_HEADER + 1:
                continue
            hash_ = packet[4:36]
            edit_time, index, count = struct.unpack(">IBB", packet[36:42])
            piece = packet[EDIT_V2_HEADER:]
            if not (1 <= count <= EDIT_V2_COUNT_MAX and index < count and len(piece) <= EDIT_V2_SLICE):
                continue
            key = (hash_, edit_time)
            assembly = assemblies.setdefault(key, {"count": count, "pieces": {}})
            if assembly["count"] != count or index in assembly["pieces"]:
                continue
            assembly["pieces"][index] = piece
            if len(assembly["pieces"]) < count:
                continue
            del assemblies[key]
            words = b"".join(assembly["pieces"][i] for i in range(count))
        else:
            continue
        try:
            edits.append({"version": packet[3], "hash": hash_.hex().upper(), "editTime": edit_time,
                          "text": words.decode("utf-8")})
        except UnicodeDecodeError:
            continue
    return edits


# =====================================================================================================================
# Ed25519 (RFC 8032, section 6), for the signature of a map: the clients sign and check with libsodium or their JDK


ED_P = 2 ** 255 - 19
ED_Q = 2 ** 252 + 27742317777372353535851937790883648493


def _ed_inv(x):
    return pow(x, ED_P - 2, ED_P)


ED_D = -121665 * _ed_inv(121666) % ED_P
ED_SQRT_M1 = pow(2, (ED_P - 1) // 4, ED_P)


def _ed_add(a, b):
    """The sum of two points in extended coordinates (X, Y, Z, T)."""
    p1 = (a[1] - a[0]) * (b[1] - b[0]) % ED_P
    p2 = (a[1] + a[0]) * (b[1] + b[0]) % ED_P
    p3 = 2 * a[3] * b[3] * ED_D % ED_P
    p4 = 2 * a[2] * b[2] % ED_P
    e, f, g, h = p2 - p1, p4 - p3, p4 + p3, p2 + p1
    return (e * f, g * h, f * g, e * h)


def _ed_mul(s, point):
    out = (0, 1, 1, 0)
    while s > 0:
        if s & 1:
            out = _ed_add(out, point)
        point = _ed_add(point, point)
        s >>= 1
    return out


def _ed_equal(a, b):
    return (a[0] * b[2] - b[0] * a[2]) % ED_P == 0 and (a[1] * b[2] - b[1] * a[2]) % ED_P == 0


def _ed_x(y, sign):
    if y >= ED_P:
        return None
    x2 = (y * y - 1) * _ed_inv(ED_D * y * y + 1)
    if x2 == 0:
        return None if sign else 0
    x = pow(x2, (ED_P + 3) // 8, ED_P)
    if (x * x - x2) % ED_P != 0:
        x = x * ED_SQRT_M1 % ED_P
    if (x * x - x2) % ED_P != 0:
        return None
    if (x & 1) != sign:
        x = ED_P - x
    return x


_ED_GY = 4 * _ed_inv(5) % ED_P
_ED_GX = _ed_x(_ED_GY, 0)
ED_G = (_ED_GX, _ED_GY, 1, _ED_GX * _ED_GY % ED_P)


def _ed_compress(point):
    zinv = _ed_inv(point[2])
    x = point[0] * zinv % ED_P
    y = point[1] * zinv % ED_P
    return int.to_bytes(y | ((x & 1) << 255), 32, "little")


def _ed_decompress(data):
    y = int.from_bytes(data, "little")
    sign = y >> 255
    y &= (1 << 255) - 1
    x = _ed_x(y, sign)
    return None if x is None else (x, y, 1, x * y % ED_P)


def _ed_expand(seed):
    digest = hashlib.sha512(seed).digest()
    a = int.from_bytes(digest[:32], "little")
    a &= (1 << 254) - 8
    a |= 1 << 254
    return a, digest[32:]


def _ed_hash(data):
    return int.from_bytes(hashlib.sha512(data).digest(), "little") % ED_Q


def ed25519_public(seed):
    return _ed_compress(_ed_mul(_ed_expand(seed)[0], ED_G))


def ed25519_sign(seed, message):
    a, prefix = _ed_expand(seed)
    public = _ed_compress(_ed_mul(a, ED_G))
    r = _ed_hash(prefix + message)
    big_r = _ed_compress(_ed_mul(r, ED_G))
    s = (r + _ed_hash(big_r + public + message) * a) % ED_Q
    return big_r + int.to_bytes(s, 32, "little")


def ed25519_verify(public, message, signature):
    if len(public) != 32 or len(signature) != 64:
        return False
    a = _ed_decompress(public)
    r = _ed_decompress(signature[:32])
    s = int.from_bytes(signature[32:], "little")
    if a is None or r is None or s >= ED_Q:
        return False
    k = _ed_hash(signature[:32] + public + message)
    return _ed_equal(_ed_mul(s, ED_G), _ed_add(r, _ed_mul(k, a)))


# RFC 8032 section 7.1, TEST 1: the reference signs as the standard does, or nothing is written.
RFC8032_SEED = bytes.fromhex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
RFC8032_PUBLIC = bytes.fromhex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
RFC8032_SIGNATURE = bytes.fromhex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a3"
                                  "3bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")


# =====================================================================================================================
# A group (section 7)


def from_units(units):
    return struct.pack("<%dH" % len(units), *units).decode("utf-16-le", "surrogatepass")


def spots(text):
    """Every place between two code points of text, its ends too: (the byte of its UTF-8, the unit)."""
    out = [(0, 0)]
    byte = unit = 0
    for char in text:
        byte += len(char.encode("utf-8"))
        unit += 1 if ord(char) < 0x10000 else 2
        out.append((byte, unit))
    return out


def ends_white_run(units, start, u, paragraph):
    """Whether a run of white space of a part that starts at the unit start ends at the unit u: the unit before u is
    white space, the one at u is neither white space nor a code point that belongs to the one before it, and, for a
    paragraph, a line break is in the run."""
    if u <= start or u >= len(units) or not dropped(units[u - 1]) or dropped(units[u]):
        return False
    if extends(code_point_at(units, u)):
        return False
    if not paragraph:
        return True
    j = u
    while j > start and dropped(units[j - 1]):
        j -= 1
        if units[j] in LINE_BREAKS:
            return True
    return False


def part_end(units, places, a, head, room):
    """Where the part that starts at the byte a of a message of a group ends (section 7.2); head is the bytes of the
    head, which the first part holds whole, and room the bytes a part holds."""
    start = next(u for b, u in places if b == a)
    low = max(a + PART_FLOOR, head)
    window = [(b, u) for b, u in places if low < b <= a + room]
    for b, u in reversed(window):
        if ends_white_run(units, start, u, True):
            return b
    for b, u in reversed(window):
        if ends_white_run(units, start, u, False):
            return b
    for b, u in reversed(window):
        if not holds_together(units, u):
            return b
    if window:
        return window[-1][0]
    if a == 0 and 0 < head < room:
        return head
    raise ValueError("no end for a part at byte %d" % a)


def part_ranges(text, head, room=PART_BYTES):
    """The parts of one message of a group, [start, end) in bytes of its UTF-8: they put together are the message.
    room is the bytes a part holds: 1372, or 1348 in a topic, whose block opens every part (section 7.1)."""
    units = utf16(text)
    places = spots(text)
    size = places[-1][0]
    if size <= room:
        return [[0, size]] if size else []
    if head >= room:
        head = 0  # a head that leaves the first part no room is cut as the words are (section 7.1)
    out = []
    a = 0
    while size - a > room:
        q = part_end(units, places, a, head if a == 0 else 0, room)
        out.append([a, q])
        a = q
    out.append([a, size])
    return out


def group_messages(text, head, room=PART_BYTES):
    """A text to a group (section 7.1): its messages by section 2, the range of each in units of the text, and its
    parts in bytes of its own UTF-8; head is the units of the head, which stays in the first, and room the bytes a
    part holds."""
    units = utf16(text)
    out = []
    for i, (start, end) in enumerate(ranges(text, head)):
        own = len(from_units(units[:head]).encode("utf-8")) if i == 0 else 0
        out.append({"range": [start, end], "parts": part_ranges(from_units(units[start:end]), own, room)})
    return out


def topic_block(data):
    """The block of a topic a text of the group opens with (docs/DESIGN-group-topics.md 12.2, rule 4), as bytes:
    "[KQ|t|", 16 of 0123456789abcdef not all 0, "]" and the line feed after it when one is there; b"" for none."""
    end = len(TOPIC_HEAD) + TOPIC_ID_SIZE
    tid = data[len(TOPIC_HEAD):end]
    if (not data.startswith(TOPIC_HEAD) or len(tid) != TOPIC_ID_SIZE or data[end:end + 1] != b"]"
            or any(c not in b"0123456789abcdef" for c in tid) or tid == b"0" * TOPIC_ID_SIZE):
        return b""
    return data[:end + 2] if data[end + 1:end + 2] == b"\n" else data[:end + 1]


def whole_signed(parts, flags=0):
    """What the map of these parts says and its author signs after the group and its own key: flags, count, the length
    of each part and the SHA-256 of them put together."""
    return (bytes([flags, len(parts)]) + b"".join(struct.pack(">H", len(p)) for p in parts)
            + hashlib.sha256(b"".join(parts)).digest())


def whole_map(group_id, author, seed, parts):
    """The map 02 6E of a whole (section 7.3): its author's, signed with their history-signing key of the group."""
    signed = whole_signed(parts)
    return (GROUP_MAGIC + bytes([GROUP_VERSION, PKT_WHOLE]) + signed
            + ed25519_sign(seed, WHOLE_DOMAIN + group_id + author + signed))


def read_map(packet):
    """A map as a receiver takes it (section 7.3, rule 1): the lengths of its parts, their hash, what its author signed
    after the group and their key, and the signature; None to drop it."""
    if len(packet) < MAP_HEAD or packet[:6] != GROUP_MAGIC or packet[6] != GROUP_VERSION or packet[7] != PKT_WHOLE:
        return None
    flags, count = packet[8], packet[9]
    if flags != 0 or not MAP_COUNT_MIN <= count <= MAP_COUNT_MAX:
        return None
    sha_at = MAP_HEAD + 2 * count
    if len(packet) != sha_at + SHA256_SIZE + SIGNATURE_SIZE:
        return None
    lengths = list(struct.unpack(">%dH" % count, packet[MAP_HEAD:sha_at]))
    if min(lengths) < 1 or max(lengths) > PART_BYTES or sum(lengths) > WHOLE_BYTES_MAX:
        return None
    return {"lengths": lengths, "sha": packet[sha_at:sha_at + SHA256_SIZE],
            "signed": packet[8:sha_at + SHA256_SIZE], "sig": packet[sha_at + SHA256_SIZE:]}


def map_verifies(group_id, author, read, hsk):
    return ed25519_verify(hsk, WHOLE_DOMAIN + group_id + author + read["signed"], read["sig"])


def relayed_map(packet, author, ids):
    """The map of a whole as the history serves it (section 7.5): its author's map as it came, their key and the
    message id of each part."""
    return packet + author + b"".join(ids)


def read_relayed(packet):
    """A map that came with the history: the author's map read as on the group, the author's key and the ids of the
    parts; None to drop it."""
    if len(packet) < MAP_HEAD:
        return None
    count = packet[9]
    size = MAP_HEAD + 2 * count + SHA256_SIZE + SIGNATURE_SIZE
    read = read_map(packet[:size])
    if read is None or len(packet) != size + KEY_SIZE + ID_SIZE * count:
        return None
    read["author"] = packet[size:size + KEY_SIZE]
    read["ids"] = [packet[size + KEY_SIZE + ID_SIZE * i:size + KEY_SIZE + ID_SIZE * (i + 1)] for i in range(count)]
    return read


class Receiver:
    """What a member of this version shows of a group, by what reaches it in order (sections 7.4 to 7.6): every text
    a row, the rows a whole is made of put together, and the notifications.

    known: the members whose history-signing key this member knows, each key to its key."""

    def __init__(self, group_id, known):
        self.group_id = group_id
        self.known = known
        self.rows = []
        self.waiting = []
        self.relayed = []
        self.notified = []

    def notify(self, rows, at):
        self.notified.append({"at": at, "ids": [row["id"] for row in rows]})

    def tick(self, now):
        """A map waits 60 s from when it came (rule 4.5): then it ends."""
        for waits in [m for m in self.waiting if m["at"] + MAP_WAIT_MS <= now]:
            self.end(waits, waits["at"] + MAP_WAIT_MS)
        self.relayed = [r for r in self.relayed if r["at"] + MAP_WAIT_MS > now]

    def end(self, waits, at):
        """A map that ends: the texts it took are messages of their own, each notified now; one deleted by then
        notifies nothing (7.4)."""
        self.waiting.remove(waits)
        for row in waits["taken"]:
            row["held"] = False
            if self.here(row):
                self.notify([row], at)

    def here(self, row):
        """Whether a text is a row here still: one deleted for everyone is not (on_delete)."""
        return any(r is row for r in self.rows)

    def link(self, rows):
        for row in rows:
            row["whole"] = rows
            row["held"] = False

    def on_map(self, member, packet, at):
        read = read_map(packet)
        if read is None:
            return
        hsk = self.known.get(member)
        if hsk is not None and not map_verifies(self.group_id, member, read, hsk):
            return
        theirs = [m for m in self.waiting if m["member"] == member]
        if len(theirs) >= MAPS_PER_MEMBER:
            self.end(theirs[0], at)
        if len(self.waiting) >= MAPS_PER_GROUP:
            self.end(self.waiting[0], at)
        self.waiting.append({"member": member, "at": at, "read": read, "taken": []})

    def copy(self, member, id_, words):
        return any(r["member"] == member and r["id"] == id_ and r["bytes"] == words for r in self.rows)

    @staticmethod
    def row(member, id_, words):
        """A text as a row: its words, the block of a topic they open with, and its part, the words without it."""
        block = topic_block(words)
        return {"member": member, "id": id_, "bytes": words, "block": block, "part": words[len(block):],
                "whole": None, "held": False}

    def on_text(self, member, id_, words, at):
        """A text of a member to the group (rule 4.1 to 4.3): tried against the map of theirs that took a part, then
        against those that took none, in the order they came. The one that took a part ends when the text is not its
        next part; one that took none waits on, passed over."""
        if self.copy(member, id_, words):
            return
        row = self.row(member, id_, words)
        self.rows.append(row)
        theirs = [m for m in self.waiting if m["member"] == member]
        for waits in [m for m in theirs if m["taken"]] + [m for m in theirs if not m["taken"]]:
            k = len(waits["taken"])
            same_topic = k == 0 or row["block"] == waits["taken"][0]["block"]
            if len(row["part"]) == waits["read"]["lengths"][k] and same_topic:
                waits["taken"].append(row)
                row["held"] = True
                if k + 1 == len(waits["read"]["lengths"]):
                    self.waiting.remove(waits)
                    self.finish(waits["taken"], waits["read"]["sha"], at)
                return
            if k > 0:
                self.end(waits, at)
        self.notify([row], at)

    def finish(self, rows, sha, at):
        """The last part of a map came: its texts make a whole when each is a row here still and their bytes hash to
        the map's; else they are messages of their own, each notified now, but for one deleted, which notifies
        nothing (7.4, 7.6 rule 3)."""
        there = all(self.here(row) for row in rows)
        if not there or hashlib.sha256(b"".join(row["part"] for row in rows)).digest() != sha:
            for row in rows:
                row["held"] = False
                if self.here(row):
                    self.notify([row], at)
            return
        self.link(rows)
        self.notify(rows, at)

    def on_relayed(self, packet, at):
        """A map that came with the history (section 7.5)."""
        read = read_relayed(packet)
        if read is None:
            return
        hsk = self.known.get(read["author"])
        if hsk is None or not map_verifies(self.group_id, read["author"], read, hsk):
            return
        if len(self.relayed) >= MAPS_PER_GROUP:
            self.relayed.pop(0)
        read["ids"] = [i.hex() for i in read["ids"]]
        read["at"] = at
        self.relayed.append(read)
        self.try_relayed(read)

    def on_history(self, member, id_, words):
        """A row the history brought: no notification; a copy of one here is the one here."""
        if not self.copy(member, id_, words):
            self.rows.append(self.row(member, id_, words))
        for read in [r for r in self.relayed if r["author"] == member and id_ in r["ids"]]:
            self.try_relayed(read)

    def on_signed(self, member, id_, words):
        """The signed copy (02 02) of a row the history brings, which proves who wrote it: no row, and no map looks
        for its texts, wherever it goes in the serve (7.5)."""

    def try_relayed(self, read):
        rows = []
        for id_ in read["ids"]:
            found = [row for row in self.rows if row["member"] == read["author"] and row["id"] == id_]
            if not found:
                return
            rows.append(found[0])
        self.relayed.remove(read)
        if any(row["whole"] is not None or row["held"] for row in rows):
            return
        if [len(row["part"]) for row in rows] != read["lengths"] or len({row["block"] for row in rows}) != 1:
            return
        if hashlib.sha256(b"".join(row["part"] for row in rows)).digest() == read["sha"]:
            self.link(rows)

    def on_delete(self, member, id_):
        """A delete for everyone (0x42) of a text: a part of a whole takes the whole; a text a map took goes alone, and
        the map makes no whole of the others (7.6 rule 3)."""
        for row in [r for r in self.rows if r["member"] == member and r["id"] == id_]:
            gone = row["whole"] or [row]
            self.rows = [r for r in self.rows if all(r is not g for g in gone)]

    def on_edit(self, member, id_, words):
        """An edit (0x41) of a text: of a part of a whole, its parts are messages of their own again (rule 6.5)."""
        for row in [r for r in self.rows if r["member"] == member and r["id"] == id_]:
            for part in row["whole"] or []:
                part["whole"] = None
            row.update({k: v for k, v in self.row(member, id_, words).items() if k in ("bytes", "block", "part")})

    def shown(self):
        """The messages the log shows, in the order their first texts came: each its author, its ids and its words."""
        out = []
        for row in self.rows:
            if row["whole"] is not None and row["whole"][0] is not row:
                continue
            if row["whole"] is None:
                words = row["bytes"]
            else:
                words = row["block"] + b"".join(r["part"] for r in row["whole"])
            out.append({"member": row["member"], "ids": [r["id"] for r in row["whole"] or [row]],
                        "words": words.decode("utf-8")})
        return out


# =====================================================================================================================
# The cases


def text_of(case):
    if "pieces" in case:
        return "".join(piece * count for piece, count in case["pieces"])
    return case["text"]


def full_text(case):
    return case.get("head", "") + text_of(case)


def head_units(case):
    return len(utf16(case.get("head", "")))


HEAD = "[KQ|12|A1B2C3D4|1798106400000|Friend]\nSee you at five\n[KQ/end]\n"
FAMILY = "\U0001F468\u200D\U0001F469\u200D\U0001F467"
FLAGS = "\U0001F1F7\U0001F1FA\U0001F1FA\U0001F1F8\U0001F1E9\U0001F1EA"
THUMB_TONE = "\U0001F44D\U0001F3FD"
GRIN = "\U0001F600"


def cut_cases():
    return [
        {"name": "c01", "why": "a text that fits is one message", "limit": 20,
         "text": "Peace be upon you", "ranges": [[0, 17]]},
        {"name": "c02", "why": "an empty text is no message", "limit": 20, "text": "", "ranges": []},
        {"name": "c03", "why": "a text of the limit exactly is one message", "limit": 20,
         "text": "abcdefghijklmnopqrst", "ranges": [[0, 20]]},
        {"name": "c04", "why": "nothing to cut at: the limit itself", "limit": 20,
         "text": "abcdefghijklmnopqrstu", "ranges": [[0, 20], [20, 21]]},
        {"name": "c05", "why": "a paragraph before a later space wins", "limit": 20,
         "text": "Line one is here\nand two more words", "ranges": [[0, 16], [17, 35]]},
        {"name": "c06", "why": "a paragraph within the first half is not taken: the last space is", "limit": 20,
         "text": "Short\nthen a long line goes on", "ranges": [[0, 17], [18, 30]]},
        {"name": "c07", "why": "a sentence before a later space wins", "limit": 20,
         "text": "It is done. Now we go on and on", "ranges": [[0, 11], [12, 31]]},
        {"name": "c08", "why": "a sentence that ends at half the limit is not taken: the last space is", "limit": 20,
         "text": "Now I see. Then we go on and on", "ranges": [[0, 18], [19, 31]]},
        {"name": "c09", "why": "the closing quote stays with its sentence", "limit": 20,
         "text": "He said \"Stop!\" and left at once", "ranges": [[0, 15], [16, 32]]},
        {"name": "c10", "why": "a full stop of Chinese needs no space after it", "limit": 12,
         "text": "\u6211\u4eec\u5230\u4e86\u3002\u73b0\u5728\u5f00\u59cb\u5427\u3002\u597d\u7684",
         "ranges": [[0, 11], [11, 13]]},
        {"name": "c11", "why": "a full stop inside a number ends no sentence", "limit": 20,
         "text": "We say pi is 3.14 more or less", "ranges": [[0, 17], [18, 30]]},
        {"name": "c12", "why": "the run of spaces at a cut goes", "limit": 20,
         "text": "One two three    four five six", "ranges": [[0, 13], [17, 30]]},
        {"name": "c13", "why": "CR LF goes whole at a paragraph", "limit": 20,
         "text": "First line here\r\nsecond line is longer", "ranges": [[0, 15], [17, 31], [32, 38]]},
        {"name": "c14", "why": "U+2028 ends a paragraph", "limit": 20,
         "text": "First part ends\u2028and the second goes on", "ranges": [[0, 15], [16, 35], [36, 38]]},
        {"name": "c15", "why": "U+3000 is a space", "limit": 12,
         "text": "\u6771\u4eac\u306f\u6674\u308c\u3000\u5927\u962a\u306f\u96e8\u3000\u540d\u53e4\u5c4b\u306f\u66c7\u308a",
         "ranges": [[0, 10], [11, 17]]},
        {"name": "c16", "why": "a no-break space is no space: nothing to cut at but the limit", "limit": 20,
         "text": "Total: 100\u00a0000\u00a0000\u00a0000 units", "ranges": [[0, 20], [20, 28]]},
        {"name": "c17", "why": "a space a mark follows is no cut: the mark would open the next message", "limit": 20,
         "text": "Marks: aaaa bbbbb \u0301cccccccccc", "ranges": [[0, 11], [12, 29]]},
        {"name": "c18", "why": "a family joined by ZWJ stays whole", "limit": 10,
         "text": "abcdefg" + FAMILY + "hij", "ranges": [[0, 7], [7, 17], [17, 18]]},
        {"name": "c19", "why": "the two regional indicators of a flag stay together, counted in pairs", "limit": 9,
         "text": "ab" + FLAGS, "ranges": [[0, 6], [6, 14]]},
        {"name": "c20", "why": "a skin tone stays with its hand", "limit": 6,
         "text": "abcd" + THUMB_TONE + "ef", "ranges": [[0, 4], [4, 10]]},
        {"name": "c21", "why": "a combining accent stays with its letter", "limit": 4,
         "text": "Cafe\u0301s ok", "ranges": [[0, 3], [3, 6], [7, 9]]},
        {"name": "c22", "why": "a surrogate pair is never split", "limit": 5,
         "text": GRIN * 4, "ranges": [[0, 4], [4, 8]]},
        {"name": "c23", "why": "one cluster longer than a message is cut between code points", "limit": 6,
         "text": "x" + "\u0301" * 8 + " y", "ranges": [[0, 6], [6, 11]]},
        {"name": "c24", "why": "one cluster of pairs longer than a message is cut between code points, never inside a pair",
         "limit": 5, "text": "\U0001F44D" + "\U0001F3FD" * 5, "ranges": [[0, 4], [4, 8], [8, 12]]},
        {"name": "c25", "why": "the head is not counted", "limit": 10,
         "head": HEAD, "text": "0123456789", "ranges": [[0, 73]]},
        {"name": "c26", "why": "the head stays in the first message and the words are cut after it", "limit": 10,
         "head": HEAD, "text": "0123456789ab", "ranges": [[0, 73], [73, 75]]},
        {"name": "c27", "why": "white space that is all that is left makes no message", "limit": 10,
         "text": "abcdefgh     ", "ranges": [[0, 8]]},
        {"name": "c28", "why": "a paragraph wins over a sentence and a space after it", "limit": 30,
         "text": "aaaa bbbb cccc dddd\neee. fff ggg hhh iii jjj", "ranges": [[0, 19], [20, 44]]},
        {"name": "c29", "why": "U+2026 ends a sentence", "limit": 20,
         "text": "Wait for it\u2026 then it comes", "ranges": [[0, 12], [13, 26]]},
        {"name": "c30", "why": "the Arabic question mark ends a sentence", "limit": 20,
         "text": "\u0647\u0644 \u0623\u0646\u062a \u0647\u0646\u0627\u061f \u0646\u0639\u0645 "
                 "\u0623\u0646\u0627 \u0647\u0646\u0627 \u0627\u0644\u0622\u0646",
         "ranges": [[0, 11], [12, 28]]},
        {"name": "c31", "why": "a full question mark and the bracket that closes it need no space", "limit": 10,
         "text": "\u5f7c\u306f\u300c\u672c\u5f53\uff1f\u300d\u3068\u805e\u3044\u305f\u3002\u305d\u308c\u3067",
         "ranges": [[0, 7], [7, 15]]},
        {"name": "c32", "why": "a closing quote with no stop before it ends no sentence", "limit": 20,
         "text": "He said \"fine\" and we went home", "ranges": [[0, 18], [19, 31]]},
        {"name": "b01", "why": "words: the last space within the limit", "limit": LIMIT,
         "pieces": [["word ", 999], ["end", 1]], "ranges": [[0, 4094], [4095, 4998]]},
        {"name": "b02", "why": "paragraphs: the last paragraph within the limit, its empty line gone", "limit": LIMIT,
         "pieces": [["\u0410\u0431\u0437\u0430\u0446 \u0442\u0435\u043a\u0441\u0442\u0430 \u0438\u0434\u0435\u0442 "
                     "\u0437\u0434\u0435\u0441\u044c.\n\n", 199], ["\u041a\u043e\u043d\u0435\u0446.", 1]],
         "ranges": [[0, 4080], [4082, 5180]]},
        {"name": "b03", "why": "emoji alone: cut at the limit between two of them", "limit": LIMIT,
         "pieces": [[GRIN, 2100]], "ranges": [[0, 4096], [4096, 4200]]},
        {"name": "b04", "why": "emoji alone: a pair across the limit goes to the next message", "limit": LIMIT,
         "pieces": [["a", 1], [GRIN, 2100]], "ranges": [[0, 4095], [4095, 4201]]},
        {"name": "b05", "why": "Chinese sentences: the last full stop within the limit", "limit": LIMIT,
         "pieces": [["\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u3002", 500]],
         "ranges": [[0, 4090], [4090, 5000]]},
        {"name": "b06", "why": "the limit after the head is one message", "limit": LIMIT,
         "head": HEAD, "pieces": [["x", 4096]], "ranges": [[0, 4159]]},
        {"name": "b07", "why": "one more after the head is two", "limit": LIMIT,
         "head": HEAD, "pieces": [["x", 4097]], "ranges": [[0, 4159], [4159, 4160]]},
        {"name": "b08", "why": "a long text is several messages, each cut at its last space", "limit": LIMIT,
         "pieces": [["\u0421\u043b\u043e\u0432\u043e ", 1999], ["\u043a\u043e\u043d\u0435\u0446", 1]],
         "ranges": [[0, 4091], [4092, 8183], [8184, 11999]]},
    ]


def counter_cases():
    return [
        {"name": "n01", "why": "plenty of room: no counter", "edit": False, "pieces": [["x", 3686]], "shows": None},
        {"name": "n02", "why": "a tenth of the limit left", "edit": False, "pieces": [["x", 3687]],
         "shows": "left", "n": 409},
        {"name": "n03", "why": "the limit exactly", "edit": False, "pieces": [["x", 4096]], "shows": "left", "n": 0},
        {"name": "n04", "why": "past the limit a new text says how many messages it goes as", "edit": False,
         "pieces": [["x", 4097]], "shows": "messages", "n": 2},
        {"name": "n05", "why": "three messages", "edit": False,
         "pieces": [["\u0421\u043b\u043e\u0432\u043e ", 1999], ["\u043a\u043e\u043d\u0435\u0446", 1]],
         "shows": "messages", "n": 3},
        {"name": "n06", "why": "past the limit an edit says by how much", "edit": True, "pieces": [["x", 4097]],
         "shows": "over", "n": 1},
        {"name": "n07", "why": "an edit of the limit exactly", "edit": True, "pieces": [["x", 4096]],
         "shows": "left", "n": 0},
        {"name": "n08", "why": "an edit with plenty of room", "edit": True, "pieces": [["x", 3686]], "shows": None},
        {"name": "n09", "why": "the head is not counted", "edit": False, "head": HEAD, "pieces": [["x", 3686]],
         "shows": None},
        {"name": "n10", "why": "the head is not counted past the limit either", "edit": False, "head": HEAD,
         "pieces": [["x", 4097]], "shows": "messages", "n": 2},
        {"name": "n11", "why": "an edit with a head", "edit": True, "head": HEAD, "pieces": [["x", 4100]],
         "shows": "over", "n": 4},
        {"name": "n12", "why": "an emoji counts as the two units of its pair", "edit": False,
         "pieces": [[GRIN, 1844]], "shows": "left", "n": 408},
        {"name": "n13", "why": "emoji past the limit", "edit": False, "pieces": [[GRIN, 2100]],
         "shows": "messages", "n": 2},
        {"name": "n14", "why": "an empty field", "edit": False, "text": "", "shows": None},
    ]


def goes_cases():
    return [
        {"name": "g01", "bytes": 1334, "online": True, "onlineMs": 60000, "live": True, "remembered": True,
         "goes": "one"},
        {"name": "g02", "bytes": 1334, "online": False, "onlineMs": 0, "live": None, "remembered": None,
         "goes": "one"},
        {"name": "g03", "bytes": 1335, "online": True, "onlineMs": 60000, "live": True, "remembered": True,
         "goes": "chunks"},
        {"name": "g04", "bytes": 1335, "online": True, "onlineMs": 3000, "live": None, "remembered": True,
         "goes": "waits"},
        {"name": "g05", "bytes": 1335, "online": True, "onlineMs": 9999, "live": None, "remembered": True,
         "goes": "waits"},
        {"name": "g06", "bytes": 1335, "online": True, "onlineMs": 10000, "live": None, "remembered": True,
         "goes": "parts"},
        {"name": "g07", "bytes": 1335, "online": True, "onlineMs": 3000, "live": None, "remembered": None,
         "goes": "parts"},
        {"name": "g08", "bytes": 1335, "online": True, "onlineMs": 3000, "live": False, "remembered": False,
         "goes": "parts"},
        {"name": "g09", "bytes": 1335, "online": False, "onlineMs": 0, "live": None, "remembered": True,
         "goes": "waits"},
        {"name": "g10", "bytes": 1335, "online": False, "onlineMs": 0, "live": None, "remembered": False,
         "goes": "parts"},
        {"name": "g11", "bytes": 1335, "online": False, "onlineMs": 0, "live": None, "remembered": None,
         "goes": "parts"},
        {"name": "g12", "bytes": 12288, "online": True, "onlineMs": 60000, "live": True, "remembered": True,
         "goes": "chunks"},
    ]


def keepalive_cases():
    return [
        {"name": "k01", "hex": "B901", "reassembles": True},
        {"name": "k02", "hex": "B900", "reassembles": False},
        {"name": "k03", "hex": "B9", "reassembles": False},
        {"name": "k04", "hex": "B90103", "reassembles": True},
        {"name": "k05", "hex": "B902", "reassembles": False},
        {"name": "k06", "hex": "B9FF", "reassembles": True},
    ]


def hash_of(label):
    return hashlib.sha256(("long-texts " + label).encode("ascii")).digest()


SENT = 1798106400


def chunk_write_cases():
    return [
        {"name": "w01", "hash": hash_of("w01").hex().upper(), "sent": SENT, "text": "Hello, long text", "chunk": 16,
         "packets": [
             "B6" + "6D6DBC636385612D00000004" + "6D6DBC636385612DD32C63750497C83B",
             "B6" + "6D6DBC636385612D00010004" + "BEC56A78AE8869BE94197D777AF6B28D",
             "B6" + "6D6DBC636385612D00020004" + "6B2CED2048656C6C6F2C206C6F6E6720",
             "B6" + "6D6DBC636385612D00030004" + "74657874",
         ]},
        {"name": "w02", "hash": hash_of("w02").hex().upper(), "sent": SENT,
         "text": "\u041f\u0440\u0438\u0432\u0435\u0442, \u043c\u0438\u0440", "chunk": 9,
         "packets": [
             "B6" + "544F3168A7EBD55300000007" + "544F3168A7EBD5536E",
             "B6" + "544F3168A7EBD55300010007" + "8C74AFEE0C561B127F",
             "B6" + "544F3168A7EBD55300020007" + "8C3C44EBB823E3ACA1",
             "B6" + "544F3168A7EBD55300030007" + "5C1B510D656B2CED20",
             "B6" + "544F3168A7EBD55300040007" + "D09FD180D0B8D0B2D0",
             "B6" + "544F3168A7EBD55300050007" + "B5D1822C20D0BCD0B8",
             "B6" + "544F3168A7EBD55300060007" + "D180",
         ]},
    ]


def bare_packets(text):
    words = text.encode("utf-8")
    message_id = hashlib.sha256(words).digest()[:8]
    return [bytes([PKT_CHUNK]) + message_id + struct.pack(">HH", 0, 1) + words]


def chunk_read_cases(writes):
    w01 = [bytes.fromhex(p) for p in writes[0]["packets"]]
    w02 = [bytes.fromhex(p) for p in writes[1]["packets"]]
    bare = bare_packets("Salam from an old build")
    short = [bytes([PKT_CHUNK]) + b"Khandaq!" + struct.pack(">HH", 0, 1) + b"Khandaq! ok"]
    return [
        {"name": "r01", "why": "in order", "packets": w01, "texts": [w01]},
        {"name": "r02", "why": "out of order, one twice", "packets": [w01[2], w01[0], w01[3], w01[0], w01[1]],
         "texts": [w01]},
        {"name": "r03", "why": "UTF-8 cut across chunks", "packets": list(reversed(w02)), "texts": [w02]},
        {"name": "r04", "why": "an earlier sender's bare text: a hash of what came, no time", "packets": bare,
         "texts": [bare]},
        {"name": "r05", "why": "a payload that opens with its id but is shorter than the prefix is a bare text",
         "packets": short, "texts": [short]},
        {"name": "r06", "why": "two texts at once, their chunks between each other",
         "packets": [w01[0], w02[0], w01[1], w02[1], w01[2], w02[2], w01[3]] + w02[3:], "texts": [w01, w02]},
    ]


def chunk_drop_cases(writes):
    w01 = [bytes.fromhex(p) for p in writes[0]["packets"]]
    message_id = w01[0][1:9]

    def packet(index, count, piece):
        return bytes([PKT_CHUNK]) + message_id + struct.pack(">HH", index, count) + piece

    bad = hash_of("d07")
    not_utf8 = bytes([PKT_CHUNK]) + bad[:8] + struct.pack(">HH", 0, 1) + bad + struct.pack(">I", SENT) + b"\xc3\x28"
    return [
        {"name": "d01", "why": "shorter than the header", "packets": [w01[0][:12]]},
        {"name": "d02", "why": "no payload", "packets": [w01[0][:13]]},
        {"name": "d03", "why": "a count of none", "packets": [packet(0, 0, b"x")]},
        {"name": "d04", "why": "an index past the count", "packets": [packet(1, 1, b"x")]},
        {"name": "d05", "why": "more chunks than any text needs", "packets": [packet(0, CHUNK_COUNT_MAX + 1, b"x")]},
        {"name": "d06", "why": "a chunk longer than a packet carries",
         "packets": [packet(0, 1, b"x" * (CHUNK_PAYLOAD_MAX + 1))]},
        {"name": "d07", "why": "words that are not UTF-8", "packets": [not_utf8]},
        {"name": "d08", "why": "a chunk whose count differs from the first one's is dropped, and the text never completes",
         "packets": [w01[0], w01[1], packet(2, 5, w01[2][13:]), w01[1]]},
        {"name": "d09", "why": "an acknowledgement is read by nobody",
         "packets": [bytes([PKT_CHUNK_ACK]) + message_id + struct.pack(">HH", 0, 0)]},
    ]


EDIT_TIME = 1798110000


def edit_write_cases():
    return [
        {"name": "e01", "why": "up to 1300 bytes: version 1", "hash": hash_of("e01").hex().upper(),
         "editTime": EDIT_TIME, "pieces": [["Fixed words", 1]], "version": 1, "packets": 1},
        {"name": "e02", "why": "1300 bytes exactly: version 1", "hash": hash_of("e02").hex().upper(),
         "editTime": EDIT_TIME, "pieces": [["x", 1300]], "version": 1, "packets": 1},
        {"name": "e03", "why": "1301 bytes: version 2 in one packet", "hash": hash_of("e03").hex().upper(),
         "editTime": EDIT_TIME, "pieces": [["x", 1301]], "version": 2, "packets": 1},
        {"name": "e04", "why": "1332 bytes: version 2 in two packets", "hash": hash_of("e04").hex().upper(),
         "editTime": EDIT_TIME, "pieces": [["x", 1332]], "version": 2, "packets": 2},
        {"name": "e05", "why": "4096 characters of three bytes each, cut inside a character",
         "hash": hash_of("e05").hex().upper(), "editTime": EDIT_TIME,
         "pieces": [["\u4e00", 4096]], "version": 2, "packets": 10},
        {"name": "e06", "why": "16 packets is the most", "hash": hash_of("e06").hex().upper(),
         "editTime": EDIT_TIME, "pieces": [["x", 16 * EDIT_V2_SLICE]], "version": 2, "packets": 16},
        {"name": "e07", "why": "past 16 packets: no edit", "hash": hash_of("e07").hex().upper(),
         "editTime": EDIT_TIME, "pieces": [["x", 16 * EDIT_V2_SLICE + 1]], "version": None, "packets": 0},
    ]


def edit_read_cases():
    h = hash_of("v01")
    t = struct.pack(">I", EDIT_TIME)

    def v2(index, count, piece, hash_=h, time_=t):
        return bytes([PKT_EDIT]) + EDIT_MAGIC + b"\x02" + hash_ + time_ + bytes([index, count]) + piece

    v1 = bytes([PKT_EDIT]) + EDIT_MAGIC + b"\x01" + h + t + "new words".encode("utf-8")
    later = struct.pack(">I", EDIT_TIME + 60)
    return [
        {"name": "v01", "why": "version 1", "packets": [v1], "edits": 1},
        {"name": "v02", "why": "version 2 in any order, one packet twice, slices of any length",
         "packets": [v2(2, 3, b"ef"), v2(0, 3, b"ab"), v2(2, 3, b"zz"), v2(1, 3, b"cd")], "edits": 1},
        {"name": "v03", "why": "a character cut between two slices",
         "packets": [v2(0, 2, "\u0436".encode("utf-8")[:1]), v2(1, 2, "\u0436".encode("utf-8")[1:])], "edits": 1},
        {"name": "v04", "why": "two edits of one message at two times are two assemblies",
         "packets": [v2(0, 2, b"one "), v2(0, 2, b"two ", time_=later), v2(1, 2, b"done", time_=later),
                     v2(1, 2, b"done")], "edits": 2},
        {"name": "v05", "why": "no count", "packets": [v2(0, 0, b"x")], "edits": 0},
        # All 17 of them: a receiver that took a count of 17 would put them together, and show it.
        {"name": "v06", "why": "more than 16 packets, all of them sent",
         "packets": [v2(index, 17, b"x") for index in range(17)], "edits": 0},
        {"name": "v07", "why": "an index past the count", "packets": [v2(1, 1, b"x")], "edits": 0},
        {"name": "v08", "why": "an empty slice", "packets": [v2(0, 1, b"")], "edits": 0},
        {"name": "v09", "why": "a count that differs from the first packet's is dropped",
         "packets": [v2(0, 2, b"ab"), v2(1, 3, b"cd")], "edits": 0},
        {"name": "v10", "why": "words that are not UTF-8", "packets": [v2(0, 1, b"\xc3\x28")], "edits": 0},
        {"name": "v11", "why": "version 3 is not read",
         "packets": [bytes([PKT_EDIT]) + EDIT_MAGIC + b"\x03" + h + t + b"\x00\x01x"], "edits": 0},
        {"name": "v12", "why": "version 1 over 1300 bytes is not read",
         "packets": [bytes([PKT_EDIT]) + EDIT_MAGIC + b"\x01" + h + t + b"x" * 1301], "edits": 0},
    ]


LONG_HEAD = "[KQ|12|A1B2C3D4|1798106400000|Friend]\n" + "q" * 1323 + "\n[KQ/end]\n"
HUGE_HEAD = "[KQ|12|A1B2C3D4|1798106400000|Friend]\n" + "q" * 1352 + "\n[KQ/end]\n"
TOPIC_ONE = "91afa260d5159acd"
TOPIC_TWO = "5d9a2b7c41e08f36"
BLOCK_ONE = "[KQ|t|%s]\n" % TOPIC_ONE
BLOCK_TWO = "[KQ|t|%s]\n" % TOPIC_TWO
MENTION_HEAD = "[KQ|m|" + "C4" * 32 + ":amina;][KQ/m]\n"


def group_text_cases():
    return [
        {"name": "t01", "why": "a text of 1372 bytes is one message", "pieces": [["x", 1372]],
         "messages": [{"range": [0, 1372], "parts": [[0, 1372]]}]},
        {"name": "t02", "why": "nothing to end at but a character: the room exactly", "pieces": [["x", 1373]],
         "messages": [{"range": [0, 1373], "parts": [[0, 1372], [1372, 1373]]}]},
        {"name": "t03", "why": "words: the space stays at the end of its part", "pieces": [["word ", 299], ["word", 1]],
         "messages": [{"range": [0, 1499], "parts": [[0, 1370], [1370, 1499]]}]},
        {"name": "t04", "why": "a paragraph before a later space wins",
         "pieces": [["a", 1100], ["\n", 1], ["b ", 199], ["b", 1]],
         "messages": [{"range": [0, 1500], "parts": [[0, 1101], [1101, 1500]]}]},
        {"name": "t05", "why": "a paragraph before byte 1030 is not taken: the last space is",
         "pieces": [["a", 1000], ["\n", 1], ["b ", 249], ["b", 1]],
         "messages": [{"range": [0, 1500], "parts": [[0, 1371], [1371, 1500]]}]},
        {"name": "t06", "why": "a run of white space with a line break stays whole at the end of its part",
         "pieces": [["a", 1200], ["\n\n  ", 1], ["c", 400]],
         "messages": [{"range": [0, 1604], "parts": [[0, 1204], [1204, 1604]]}]},
        {"name": "t07", "why": "a space a mark follows is no end, as the mark would open the next part: the one before",
         "pieces": [["a", 1100], [" ", 1], ["b", 200], [" \u0301", 1], ["c", 200]],
         "messages": [{"range": [0, 1503], "parts": [[0, 1101], [1101, 1504]]}]},
        {"name": "t08", "why": "Chinese, three bytes each: the last whole character", "pieces": [["\u4e00", 458]],
         "messages": [{"range": [0, 458], "parts": [[0, 1371], [1371, 1374]]}]},
        {"name": "t09", "why": "emoji of four bytes: a pair is never cut", "pieces": [[GRIN, 344]],
         "messages": [{"range": [0, 688], "parts": [[0, 1372], [1372, 1376]]}]},
        {"name": "t10", "why": "the two regional indicators of a flag stay together",
         "pieces": [["x", 1368], [FLAGS, 1]],
         "messages": [{"range": [0, 1380], "parts": [[0, 1368], [1368, 1392]]}]},
        {"name": "t11", "why": "a family joined by ZWJ stays whole",
         "pieces": [["x", 1360], [FAMILY, 1], ["y", 20]],
         "messages": [{"range": [0, 1388], "parts": [[0, 1360], [1360, 1398]]}]},
        {"name": "t12", "why": "the head stays whole in the first part, which ends after it", "head": HEAD,
         "pieces": [["word ", 299], ["word", 1]],
         "messages": [{"range": [0, 1562], "parts": [[0, 1368], [1368, 1562]]}]},
        {"name": "t13", "why": "a head that leaves no room for the code point after it is the first part alone",
         "head": LONG_HEAD, "pieces": [[GRIN, 400]],
         "messages": [{"range": [0, 2171], "parts": [[0, 1371], [1371, 2743], [2743, 2971]]}]},
        {"name": "t14", "why": "4096 characters of Chinese: one message in nine parts", "pieces": [["\u4e00", 4096]],
         "messages": [{"range": [0, 4096], "parts": [[0, 1371], [1371, 2742], [2742, 4113], [4113, 5484],
                                                     [5484, 6855], [6855, 8226], [8226, 9597], [9597, 10968],
                                                     [10968, 12288]]}]},
        {"name": "t15", "why": "past 4096 units: two messages of section 2, each in its parts, the space between gone",
         "head": MENTION_HEAD,
         "pieces": [["\u0421\u043b\u043e\u0432\u043e ", 999], ["\u043a\u043e\u043d\u0435\u0446", 1]],
         "messages": [{"range": [0, 4176], "parts": [[0, 1372], [1372, 2736], [2736, 4100], [4100, 5464],
                                                     [5464, 6828], [6828, 7586]]},
                      {"range": [4177, 6084], "parts": [[0, 1364], [1364, 2728], [2728, 3497]]}]},
        {"name": "t16", "why": "lines of 1100 bytes: each part a line with its line break",
         "pieces": [["a" * 1099 + "\n", 2], ["a" * 1099, 1]],
         "messages": [{"range": [0, 3299], "parts": [[0, 1100], [1100, 2200], [2200, 3299]]}]},
        {"name": "t17", "why": "a part is never cut shorter than 1030 bytes for a better place",
         "pieces": [["a", 1000], ["\n", 1], ["b", 500]],
         "messages": [{"range": [0, 1501], "parts": [[0, 1372], [1372, 1501]]}]},
        {"name": "t18", "why": "a run of white space longer than the room is cut inside it",
         "pieces": [["a", 1000], [" ", 600], ["b", 10]],
         "messages": [{"range": [0, 1610], "parts": [[0, 1372], [1372, 1610]]}]},
        {"name": "t19", "why": "CR LF stays whole at the end of its part",
         "pieces": [["a", 1100], ["\r\n", 1], ["b", 400]],
         "messages": [{"range": [0, 1502], "parts": [[0, 1102], [1102, 1502]]}]},
        {"name": "t20", "why": "a head of 1372 bytes or more is cut as the words are",
         "head": HUGE_HEAD, "pieces": [["w", 200]],
         "messages": [{"range": [0, 1600], "parts": [[0, 1372], [1372, 1600]]}]},
        {"name": "t21", "why": "in a topic a part holds 1348 bytes: its block takes 24 of the 1372",
         "topic": TOPIC_ONE, "pieces": [["x", 1400]],
         "messages": [{"range": [0, 1400], "parts": [[0, 1348], [1348, 1400]]}]},
        {"name": "t22", "why": "in a topic a message of 1348 bytes is one message", "topic": TOPIC_ONE,
         "pieces": [["x", 1348]], "messages": [{"range": [0, 1348], "parts": [[0, 1348]]}]},
        {"name": "t23", "why": "in a topic the last space within 1348 bytes ends the part", "topic": TOPIC_ONE,
         "pieces": [["word ", 280]], "messages": [{"range": [0, 1400], "parts": [[0, 1345], [1345, 1400]]}]},
    ]


GROUP_ID = hashlib.sha256(b"long-texts group").digest()
MEMBERS = ("A", "B", "C")


def member_key(label):
    return hashlib.sha256(("long-texts member " + label).encode("ascii")).digest()


def member_seed(label):
    return hashlib.sha256(("long-texts history-signing key " + label).encode("ascii")).digest()


def part_bytes(parts):
    return [(piece * count).encode("utf-8") for piece, count in parts]


def map_write_cases():
    return [
        {"name": "m01", "why": "a whole of three short parts", "author": "A",
         "parts": [["Peace be ", 1], ["upon you ", 1], ["all", 1]]},
        {"name": "m02", "why": "a part of 1372 bytes and one of 1", "author": "B", "parts": [["x", 1372], ["y", 1]]},
        {"name": "m03", "why": "sixteen parts, the most", "author": "A", "parts": [["%x" % i, 800] for i in range(16)]},
    ]


def with_form(packet, flags=None, count=None, lengths=None):
    """A map packet with its flags, its count or its lengths written over, the rest of it kept."""
    out = bytearray(packet)
    if flags is not None:
        out[8] = flags
    if lengths is not None:
        old = packet[9]
        out = out[:10] + b"".join(struct.pack(">H", n) for n in lengths) + out[10 + 2 * old:]
        out[9] = len(lengths)
    if count is not None:
        out[9] = count
    return bytes(out)


def map_read_cases(m01):
    tail = m01[-SHA256_SIZE - SIGNATURE_SIZE:]
    flipped = m01[:-1] + bytes([m01[-1] ^ 0x01])
    by_b = whole_map(GROUP_ID, member_key("A"), member_seed("B"), part_bytes([["Peace be ", 1], ["upon you ", 1],
                                                                               ["all", 1]]))
    head = GROUP_MAGIC + bytes([GROUP_VERSION, PKT_WHOLE])
    most = head + bytes([0, 10]) + struct.pack(">10H", *([1372] * 9 + [1312])) + tail
    return [
        {"name": "p01", "why": "a map", "packet": m01, "reads": True, "verifies": True},
        {"name": "p02", "why": "a signature that does not verify", "packet": flipped, "reads": True,
         "verifies": False},
        {"name": "p03", "why": "signed with the key of another member", "packet": by_b, "reads": True,
         "verifies": False},
        {"name": "p04", "why": "a count of none", "packet": head + bytes([0, 0]) + tail, "reads": False},
        {"name": "p05", "why": "a count of one: a message of its own needs no map",
         "packet": with_form(m01, lengths=[9]), "reads": False},
        {"name": "p06", "why": "a count of seventeen", "packet": with_form(m01, lengths=[9] * 17), "reads": False},
        {"name": "p07", "why": "a part of no bytes", "packet": with_form(m01, lengths=[9, 0, 3]), "reads": False},
        {"name": "p08", "why": "a part longer than a message of the group",
         "packet": with_form(m01, lengths=[9, 1373, 3]), "reads": False},
        {"name": "p09", "why": "parts that add up to 13660 bytes, the most", "packet": most, "reads": True,
         "verifies": False},
        {"name": "p10", "why": "parts that add up to more than 13660 bytes",
         "packet": with_form(most, lengths=[1372] * 9 + [1313]), "reads": False},
        {"name": "p11", "why": "a flag", "packet": with_form(m01, flags=1), "reads": False},
        {"name": "p12", "why": "one byte short", "packet": m01[:-1], "reads": False},
        {"name": "p13", "why": "one byte more", "packet": m01 + b"\x00", "reads": False},
        {"name": "p14", "why": "a count that says more than the packet holds", "packet": with_form(m01, count=4),
         "reads": False},
        {"name": "p15", "why": "version 1", "packet": GROUP_MAGIC + b"\x01" + m01[7:], "reads": False},
    ]


def relayed_read_cases(m01, relayed):
    return [
        {"name": "q01", "why": "the map, its author's key and the ids of its parts", "packet": relayed, "reads": True},
        {"name": "q02", "why": "an id short", "packet": relayed[:-1], "reads": False},
        {"name": "q03", "why": "no ids", "packet": m01 + member_key("A"), "reads": False},
        {"name": "q04", "why": "an id more", "packet": relayed + bytes.fromhex("00000009"), "reads": False},
        {"name": "q05", "why": "its map is not one", "packet": with_form(m01, flags=1) + relayed[len(m01):],
         "reads": False},
    ]


P1, P2, P3 = "Peace be ", "upon you ", "all"


def ev(kind, member=None, at=None, **fields):
    out = {"kind": kind}
    if member is not None:
        out["from"] = member
    if at is not None:
        out["at"] = at
    out.update(fields)
    return out


def run_cases():
    whole = [[P1, 1], [P2, 1], [P3, 1]]
    # A whole whose parts are of three lengths, and maps that wait with no part taken: of a text whose first part
    # toxcore did not take, or of its words before they were changed in place.
    salam = [["Salam ", 1], ["alaykum ", 1], ["wa rahmatullah", 1]]
    salam_texts = ((1, "Salam "), (2, "alaykum "), (3, "wa rahmatullah"))

    def live(*texts):
        return [ev("text", "A", id=i, words=w) for i, w in texts]

    def history(*texts, member="A"):
        return [ev("history", member, id=i, words=w) for i, w in texts]

    def signed(*texts):
        return [ev("signed", member, id=i, words=w) for member, i, w in texts]

    return [
        {"name": "j01", "why": "a map and its parts: one whole, one notification", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, P1), (2, P2), (3, P3)),
         "shown": [["A", [1, 2, 3]]], "notified": [[3, [1, 2, 3]]]},
        {"name": "j02", "why": "another member's text between the parts is a message of its own", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, P1)) + [ev("text", "B", id=11, words="Salam")]
                   + live((2, P2), (3, P3)),
         "shown": [["A", [1, 2, 3]], ["B", [11]]], "notified": [[2, [11]], [4, [1, 2, 3]]]},
        {"name": "j03", "why": "another text of the author between the parts ends the map", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, P1), (9, "ok"), (2, P2), (3, P3)),
         "shown": [["A", [1]], ["A", [9]], ["A", [2]], ["A", [3]]],
         "notified": [[2, [1]], [2, [9]], [3, [2]], [4, [3]]]},
        {"name": "j04", "why": "a text of the author written before the map and held by the group comes after it",
         "known": ["A"], "events": [ev("map", "A", parts=whole)] + live((7, "Hi"), (1, P1), (2, P2), (3, P3)),
         "shown": [["A", [7]], ["A", [1, 2, 3]]], "notified": [[1, [7]], [4, [1, 2, 3]]]},
        {"name": "j05", "why": "parts whose hash is not the map's are messages of their own", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, "Peace to "), (2, P2), (3, P3)),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": [[3, [1]], [3, [2]], [3, [3]]]},
        {"name": "j06", "why": "a map waits 60 s at most, its first part notified then", "known": ["A"],
         "events": [ev("map", "A", at=0, parts=whole), ev("text", "A", at=1, id=1, words=P1),
                    ev("text", "A", at=60001, id=2, words=P2), ev("text", "A", at=60002, id=3, words=P3)],
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": [[60000, [1]], [60001, [2]], [60002, [3]]]},
        {"name": "j07", "why": "two maps, then the parts of both", "known": ["A"],
         "events": [ev("map", "A", parts=[[P1, 1], [P2, 1]]), ev("map", "A", parts=[["Second ", 1], ["whole", 1]])]
                   + live((1, P1), (2, P2), (3, "Second "), (4, "whole")),
         "shown": [["A", [1, 2]], ["A", [3, 4]]], "notified": [[3, [1, 2]], [5, [3, 4]]]},
        {"name": "j08", "why": "parts with no map, as a client before this version sends them", "known": ["A"],
         "events": live((1, P1), (2, P2), (3, P3)),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": [[0, [1]], [1, [2]], [2, [3]]]},
        {"name": "j09", "why": "a map takes only its author's texts", "known": ["A", "B"],
         "events": [ev("map", "A", parts=whole)] + [ev("text", "B", id=11 + i, words=w) for i, w in
                                                    enumerate((P1, P2, P3))] + live((1, P1), (2, P2), (3, P3)),
         "shown": [["B", [11]], ["B", [12]], ["B", [13]], ["A", [1, 2, 3]]],
         "notified": [[1, [11]], [2, [12]], [3, [13]], [6, [1, 2, 3]]]},
        {"name": "j10", "why": "a map signed with another member's key is dropped", "known": ["A"],
         "events": [ev("map", "A", parts=whole, signer="B")] + live((1, P1), (2, P2), (3, P3)),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": [[1, [1]], [2, [2]], [3, [3]]]},
        {"name": "j11", "why": "a map of a member whose key is not known here is taken unchecked", "known": [],
         "events": [ev("map", "A", parts=whole)] + live((1, P1), (2, P2), (3, P3)),
         "shown": [["A", [1, 2, 3]]], "notified": [[3, [1, 2, 3]]]},
        {"name": "j12", "why": "two parts with the same words: no copy by the words alone", "known": ["A"],
         "events": [ev("map", "A", parts=[["la la ", 1], ["la la ", 1], ["end", 1]])]
                   + live((1, "la la "), (2, "la la "), (3, "end")),
         "shown": [["A", [1, 2, 3]]], "notified": [[3, [1, 2, 3]]]},
        {"name": "j13", "why": "a copy of a part, its id and its words, is dropped and taken by no map", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, P1), (1, P1), (2, P2), (3, P3)),
         "shown": [["A", [1, 2, 3]]], "notified": [[4, [1, 2, 3]]]},
        {"name": "j14", "why": "a ninth map of one member pushes out their first", "known": ["A"],
         "events": [ev("map", "A", parts=[["Xa", 1], ["Xb", 1]])] + live((1, "Xa"))
                   + [ev("map", "A", parts=[["n" * (10 + i), 1], ["m", 1]]) for i in range(8)] + live((2, "Xb")),
         "shown": [["A", [1]], ["A", [2]]], "notified": [[9, [1]], [10, [2]]]},
        {"name": "j15", "why": "a delete for everyone of any part takes the whole", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, P1), (2, P2), (3, P3)) + [ev("delete", "A", id=2)],
         "shown": [], "notified": [[3, [1, 2, 3]]]},
        {"name": "j16", "why": "an edit of a part makes the parts messages of their own again", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, P1), (2, P2), (3, P3))
                   + [ev("edit", "A", id=1, words="Peace to ")],
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": [[3, [1, 2, 3]]]},
        {"name": "j17", "why": "a map of one part is dropped", "known": ["A"],
         "events": [ev("map", "A", parts=[[P1, 1]])] + live((1, P1)),
         "shown": [["A", [1]]], "notified": [[1, [1]]]},
        {"name": "j18", "why": "parts in a topic each open with its block: one whole in that topic", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, BLOCK_ONE + P1), (2, BLOCK_ONE + P2), (3, BLOCK_ONE + P3)),
         "shown": [["A", [1, 2, 3]]], "notified": [[3, [1, 2, 3]]], "words": [BLOCK_ONE + P1 + P2 + P3]},
        {"name": "j19", "why": "a part in another topic ends the map: messages of their own", "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, BLOCK_ONE + P1), (2, BLOCK_TWO + P2), (3, BLOCK_ONE + P3)),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": [[2, [1]], [2, [2]], [3, [3]]],
         "words": [BLOCK_ONE + P1, BLOCK_TWO + P2, BLOCK_ONE + P3]},
        {"name": "j20", "why": "a map that took no part waits on, passed over, while the parts of the map after it "
                               "make a whole", "known": ["A"],
         "events": [ev("map", "A", parts=[["Gone ", 1], ["away", 1]]), ev("map", "A", parts=salam)]
                   + live(*salam_texts),
         "shown": [["A", [1, 2, 3]]], "notified": [[4, [1, 2, 3]]]},
        {"name": "j21", "why": "a map passed over ends at its 60 s all the same: a text of its first part's length is "
                               "then a message of its own", "known": ["A"],
         "events": [ev("map", "A", parts=[["Gone ", 1], ["away", 1]]), ev("map", "A", parts=salam)]
                   + live(*salam_texts) + [ev("text", "A", at=60001, id=4, words="Gone ")],
         "shown": [["A", [1, 2, 3]], ["A", [4]]], "notified": [[4, [1, 2, 3]], [60001, [4]]]},
        {"name": "j22", "why": "a text of the length of a waiting map's first part is taken for it until the next text "
                               "of its author ends that map", "known": ["A"],
         "events": [ev("map", "A", parts=[["Gone ", 1], ["away", 1]]), ev("map", "A", parts=salam),
                    ev("text", "A", id=7, words="Hello")] + live(*salam_texts),
         "shown": [["A", [7]], ["A", [1, 2, 3]]], "notified": [[3, [7]], [5, [1, 2, 3]]]},
        {"name": "j23", "why": "the map that took a part is tried first: a map that took none and names the length of "
                               "a later part takes nothing", "known": ["A"],
         "events": [ev("map", "A", parts=[["Not this", 1], ["one", 1]]), ev("map", "A", parts=salam)]
                   + live(*salam_texts),
         "shown": [["A", [1, 2, 3]]], "notified": [[4, [1, 2, 3]]]},
        {"name": "j24", "why": "a map that took no part and names the first part's length takes it: the parts are then "
                               "messages of their own, as with no map, never other words", "known": ["A"],
         "events": [ev("map", "A", parts=[["Salam ", 1], ["alaykum wa", 1]]), ev("map", "A", parts=salam)]
                   + live(*salam_texts),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": [[3, [1]], [3, [2]], [4, [3]]]},
        {"name": "j25", "why": "a delete for everyone of a text a map took, before its last part: no whole, and the "
                               "texts there notify each as a message of its own when the last part comes",
         "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, P1), (2, P2)) + [ev("delete", "A", id=1)] + live((3, P3)),
         "shown": [["A", [2]], ["A", [3]]], "notified": [[4, [2]], [4, [3]]]},
        {"name": "j26", "why": "a map that ends after a text it took is deleted: that text notifies nothing",
         "known": ["A"],
         "events": [ev("map", "A", parts=whole)] + live((1, P1)) + [ev("delete", "A", id=1)]
                   + live((9, "ok"), (2, P2), (3, P3)),
         "shown": [["A", [9]], ["A", [2]], ["A", [3]]], "notified": [[3, [9]], [4, [2]], [5, [3]]]},
        {"name": "h01", "why": "a map of the history, then its rows with another's between: one whole, no notification",
         "known": ["A"], "events": [ev("relayed", "C", parts=whole, author="A", ids=[1, 2, 3])]
                                   + history((1, P1)) + history((21, "x"), member="B") + history((2, P2), (3, P3)),
         "shown": [["A", [1, 2, 3]], ["B", [21]]], "notified": []},
        {"name": "h02", "why": "rows that came live with no map are one whole once the history's map comes",
         "known": ["A"], "events": live((1, P1), (2, P2), (3, P3))
                                   + [ev("relayed", "C", parts=whole, author="A", ids=[1, 2, 3])],
         "shown": [["A", [1, 2, 3]]], "notified": [[0, [1]], [1, [2]], [2, [3]]]},
        {"name": "h03", "why": "a map of the history whose author's key is not known here is dropped", "known": [],
         "events": [ev("relayed", "C", parts=whole, author="A", ids=[1, 2, 3])] + history((1, P1), (2, P2), (3, P3)),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": []},
        {"name": "h04", "why": "a map of the history signed with another member's key is dropped", "known": ["A"],
         "events": [ev("relayed", "C", parts=whole, author="A", ids=[1, 2, 3], signer="B")]
                   + history((1, P1), (2, P2), (3, P3)),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": []},
        {"name": "h05", "why": "a map of the history makes no whole of another member's rows", "known": ["A", "B"],
         "events": [ev("relayed", "C", parts=whole, author="A", ids=[1, 2, 3])]
                   + history((1, P1), (2, P2), (3, P3), member="B"),
         "shown": [["B", [1]], ["B", [2]], ["B", [3]]], "notified": []},
        {"name": "h06", "why": "a row of another length makes no whole", "known": ["A"],
         "events": [ev("relayed", "C", parts=whole, author="A", ids=[1, 2, 3])]
                   + history((1, P1), (2, "upon all"), (3, P3)),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": []},
        {"name": "h07", "why": "a map of the history waits 60 s for its rows", "known": ["A"],
         "events": [ev("relayed", "C", at=0, parts=whole, author="A", ids=[1, 2, 3]),
                    ev("history", "A", at=1, id=1, words=P1), ev("history", "A", at=2, id=2, words=P2),
                    ev("history", "A", at=60000, id=3, words=P3)],
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": []},
        {"name": "h08", "why": "a map of the history puts together no rows of two topics", "known": ["A"],
         "events": [ev("relayed", "C", parts=whole, author="A", ids=[1, 2, 3])]
                   + history((1, BLOCK_ONE + P1), (2, BLOCK_TWO + P2), (3, BLOCK_ONE + P3)),
         "shown": [["A", [1]], ["A", [2]], ["A", [3]]], "notified": []},
        {"name": "h09", "why": "a serve that sends the signed copies of its rows ahead of them as one block sends the "
                               "map after that block, right before the row of the whole's first part: one whole",
         "known": ["A"],
         "events": signed(("B", 20, "Salam"), ("A", 1, P1), ("B", 21, "x"), ("A", 2, P2), ("A", 3, P3))
                   + history((20, "Salam"), member="B") + [ev("relayed", "C", parts=whole, author="A", ids=[1, 2, 3])]
                   + history((1, P1)) + history((21, "x"), member="B") + history((2, P2), (3, P3)),
         "shown": [["B", [20]], ["A", [1, 2, 3]], ["B", [21]]], "notified": []},
    ]


def search_cases():
    return [
        {"name": "s01", "why": "a word across a cut is found", "parts": ["Peace be up", "on you all"], "query": "upon",
         "found": True},
        {"name": "s02", "why": "a word in a later part finds the whole", "parts": ["Peace be ", "upon you all"],
         "query": "ALL", "found": True},
        {"name": "s03", "why": "a word in no part", "parts": ["Peace be ", "upon you all"], "query": "salam",
         "found": False},
    ]


def run_events(case):
    """The events of a run as the vectors write them, every packet made, each with its time."""
    out = []
    at = -1
    for event in case["events"]:
        at = event.get("at", at + 1)
        made = {"at": at, "kind": event["kind"]}
        if "from" in event:
            made["from"] = event["from"]
        if event["kind"] in ("map", "relayed"):
            author = event.get("author", event["from"])
            packet = whole_map(GROUP_ID, member_key(author), member_seed(event.get("signer", author)),
                               part_bytes(event["parts"]))
            if event["kind"] == "relayed":
                packet = relayed_map(packet, member_key(author), [struct.pack(">I", i) for i in event["ids"]])
            made["packet"] = packet.hex().upper()
        if "id" in event:
            made["id"] = "%08x" % event["id"]
        if "words" in event:
            made["words"] = event["words"]
        out.append(made)
    return out


def play(case, events):
    """What the reference's receiver shows of a run, and what it notifies."""
    receiver = Receiver(GROUP_ID, {member_key(m): ed25519_public(member_seed(m)) for m in case["known"]})
    for event in events:
        receiver.tick(event["at"])
        member = member_key(event["from"]) if "from" in event else None
        kind = event["kind"]
        if kind == "map":
            receiver.on_map(member, bytes.fromhex(event["packet"]), event["at"])
        elif kind == "relayed":
            receiver.on_relayed(bytes.fromhex(event["packet"]), event["at"])
        elif kind == "text":
            receiver.on_text(member, event["id"], event["words"].encode("utf-8"), event["at"])
        elif kind == "history":
            receiver.on_history(member, event["id"], event["words"].encode("utf-8"))
        elif kind == "signed":
            receiver.on_signed(member, event["id"], event["words"].encode("utf-8"))
        elif kind == "delete":
            receiver.on_delete(member, event["id"])
        elif kind == "edit":
            receiver.on_edit(member, event["id"], event["words"].encode("utf-8"))
    labels = {member_key(m): m for m in MEMBERS}
    shown = [{"from": labels[s["member"]], "ids": s["ids"], "words": s["words"]} for s in receiver.shown()]
    return shown, receiver.notified


# =====================================================================================================================
# The file


INVISIBLE = ("Mn", "Mc", "Me", "Cf", "Cc", "Co", "Cs", "Cn", "Zs", "Zl", "Zp")
BANNED = {0x2012, 0x2013, 0x2014, 0x2015, 0x2026, 0x00D7, 0x00B7, 0x2022, 0x2219, 0x22C5, 0x30FB}


def escaped(text):
    """JSON text with what does not read or check well written as \\u escapes."""
    out = []
    for char in text:
        cp = ord(char)
        if cp > 0x7F and (unicodedata.category(char) in INVISIBLE or cp in BANNED or 0x2190 <= cp <= 0x2BFF
                          or 0x1F3FB <= cp <= 0x1F3FF or 0x1F1E6 <= cp <= 0x1F1FF):
            for unit in utf16(char):
                out.append("\\u%04x" % unit)
        else:
            out.append(char)
    return "".join(out)


def build():
    wrong = []
    cuts = []
    for case in cut_cases():
        got = ranges(full_text(case), head_units(case), case["limit"])
        if got != case["ranges"]:
            wrong.append("%s: the reference says %s" % (case["name"], got))
        if case["limit"] < 2:
            wrong.append("%s: a limit below 2 cannot hold a pair" % case["name"])
        cuts.append(case)
    counters = []
    for case in counter_cases():
        said = counter(full_text(case), head_units(case), case["edit"])
        expected = None if case["shows"] is None else {"shows": case["shows"], "n": case["n"]}
        if said != expected:
            wrong.append("%s: the reference says %s" % (case["name"], said))
        counters.append(case)
    goes_out = []
    for case in goes_cases():
        if goes(case) != case["goes"]:
            wrong.append("%s: the reference says %s" % (case["name"], goes(case)))
        goes_out.append(case)
    keepalives = []
    for case in keepalive_cases():
        if keepalive_reassembles(bytes.fromhex(case["hex"])) != case["reassembles"]:
            wrong.append("%s: the reference says otherwise" % case["name"])
        keepalives.append(case)
    writes = []
    for case in chunk_write_cases():
        made = [p.hex().upper() for p in chunk_packets(bytes.fromhex(case["hash"]), case["sent"], case["text"],
                                                       case["chunk"])]
        if made != case["packets"]:
            wrong.append("%s: the reference writes %s" % (case["name"], made))
        if any(len(bytes.fromhex(p)) > CHUNK_HEADER + CHUNK_PAYLOAD_MAX for p in made):
            wrong.append("%s: a packet too long" % case["name"])
        writes.append(case)
    reads = []
    for case in chunk_read_cases(writes):
        expected = []
        for source in case["texts"]:
            payload = b"".join(p[CHUNK_HEADER:] for p in source)
            if len(payload) >= PAYLOAD_PREFIX and payload[:8] == source[0][1:9]:
                expected.append({"hash": payload[:32].hex().upper(), "sent": struct.unpack(">I", payload[32:36])[0],
                                 "text": payload[36:].decode("utf-8")})
            else:
                expected.append({"hash": hashlib.sha256(source[0][1:9] + payload).hexdigest().upper(), "sent": 0,
                                 "text": payload.decode("utf-8")})
        if read_chunks(case["packets"]) != expected:
            wrong.append("%s: the reference reads %s" % (case["name"], read_chunks(case["packets"])))
        reads.append({"name": case["name"], "why": case["why"], "packets": [p.hex().upper() for p in case["packets"]],
                      "texts": expected})
    drops = []
    for case in chunk_drop_cases(writes):
        if read_chunks(case["packets"]):
            wrong.append("%s: the reference takes a text" % case["name"])
        drops.append({"name": case["name"], "why": case["why"], "packets": [p.hex().upper() for p in case["packets"]]})
    edit_writes = []
    for case in edit_write_cases():
        text = text_of(case)
        way = edit_way(text)
        if (way or {}).get("version") != case["version"] or (way or {}).get("packets", 0) != case["packets"]:
            wrong.append("%s: the reference says %s" % (case["name"], way))
        made = [] if way is None else edit_packets(bytes.fromhex(case["hash"]), case["editTime"], text)
        heads = []
        start = 0
        for packet in made:
            header = EDIT_V1_HEADER if packet[3] == 1 else EDIT_V2_HEADER
            heads.append({"head": packet[:header].hex().upper(), "from": start, "bytes": len(packet) - header})
            start += len(packet) - header
            if len(packet) > EDIT_V2_HEADER + EDIT_V2_SLICE:
                wrong.append("%s: a packet too long" % case["name"])
        if made and read_edits(made) != [{"version": way["version"], "hash": case["hash"],
                                          "editTime": case["editTime"], "text": text}]:
            wrong.append("%s: the reference does not read back what it writes" % case["name"])
        out = dict(case)
        out["slices"] = heads
        edit_writes.append(out)
    edit_reads = []
    for case in edit_read_cases():
        got = read_edits(case["packets"])
        if len(got) != case["edits"]:
            wrong.append("%s: the reference applies %d" % (case["name"], len(got)))
        edit_reads.append({"name": case["name"], "why": case["why"],
                           "packets": [p.hex().upper() for p in case["packets"]], "edits": got})
    if ed25519_public(RFC8032_SEED) != RFC8032_PUBLIC or ed25519_sign(RFC8032_SEED, b"") != RFC8032_SIGNATURE:
        wrong.append("the reference's Ed25519 is not RFC 8032's")
    group_texts = []
    for case in group_text_cases():
        room = TOPIC_ROOM if "topic" in case else PART_BYTES
        got = group_messages(full_text(case), head_units(case), room)
        if got != case["messages"]:
            wrong.append("%s: the reference says %s" % (case["name"], got))
        for message in got:
            words = from_units(utf16(full_text(case))[message["range"][0]:message["range"][1]]).encode("utf-8")
            if message["parts"][-1][1] != len(words) or any(
                    b - a > room or (i and message["parts"][i - 1][1] != a)
                    for i, (a, b) in enumerate(message["parts"])):
                wrong.append("%s: parts that are not the message" % case["name"])
            if len(message["parts"]) > MAP_COUNT_MAX:
                wrong.append("%s: more parts than a map holds" % case["name"])
        group_texts.append(case)
    map_writes = []
    for case in map_write_cases():
        parts = part_bytes(case["parts"])
        author = member_key(case["author"])
        packet = whole_map(GROUP_ID, author, member_seed(case["author"]), parts)
        read = read_map(packet)
        if read is None or read["lengths"] != [len(p) for p in parts] or not map_verifies(
                GROUP_ID, author, read, ed25519_public(member_seed(case["author"]))):
            wrong.append("%s: the reference does not read back what it writes" % case["name"])
        out = dict(case)
        out["preimage"] = (WHOLE_DOMAIN + GROUP_ID + author + whole_signed(parts)).hex().upper()
        out["packet"] = packet.hex().upper()
        map_writes.append(out)
    m01 = bytes.fromhex(map_writes[0]["packet"])
    map_reads = []
    hsk_a = ed25519_public(member_seed("A"))
    for case in map_read_cases(m01):
        read = read_map(case["packet"])
        verifies = None if read is None else map_verifies(GROUP_ID, member_key("A"), read, hsk_a)
        if (read is not None) != case["reads"] or verifies != case.get("verifies"):
            wrong.append("%s: the reference reads %s, verifies %s" % (case["name"], read, verifies))
        out = {"name": case["name"], "why": case["why"], "packet": case["packet"].hex().upper(),
               "reads": None if read is None else {"lengths": read["lengths"], "sha": read["sha"].hex().upper()}}
        if read is not None:
            out["verifies"] = verifies
        map_reads.append(out)
    ids = [struct.pack(">I", i) for i in (1, 2, 3)]
    relayed = relayed_map(m01, member_key("A"), ids)
    relayed_writes = [{"name": "u01", "why": "the map of m01 as the history serves it", "map": m01.hex().upper(),
                       "author": "A", "ids": [i.hex() for i in ids], "packet": relayed.hex().upper()}]
    relayed_reads = []
    for case in relayed_read_cases(m01, relayed):
        read = read_relayed(case["packet"])
        if (read is not None) != case["reads"]:
            wrong.append("%s: the reference reads %s" % (case["name"], read))
        relayed_reads.append({"name": case["name"], "why": case["why"], "packet": case["packet"].hex().upper(),
                              "reads": None if read is None else {
                                  "lengths": read["lengths"], "author": read["author"].hex().upper(),
                                  "ids": [i.hex() for i in read["ids"]]}})
    runs = []
    for case in run_cases():
        events = run_events(case)
        shown, notified = play(case, events)
        if [[s["from"], [int(i, 16) for i in s["ids"]]] for s in shown] != case["shown"]:
            wrong.append("%s: the reference shows %s" % (case["name"], shown))
        if [[n["at"], [int(i, 16) for i in n["ids"]]] for n in notified] != case["notified"]:
            wrong.append("%s: the reference notifies %s" % (case["name"], notified))
        if "words" in case and [s["words"] for s in shown] != case["words"]:
            wrong.append("%s: the reference shows the words %s" % (case["name"], [s["words"] for s in shown]))
        runs.append({"name": case["name"], "why": case["why"], "known": case["known"], "events": events,
                     "shown": shown, "notified": notified})
    searches = []
    for case in search_cases():
        if (case["query"].casefold() in "".join(case["parts"]).casefold()) != case["found"]:
            wrong.append("%s: the reference finds otherwise" % case["name"])
        searches.append(case)
    if wrong:
        return None, wrong
    text = json.dumps({
        "rule": RULE, "parity": PARITY_ROW,
        "limit": LIMIT, "counterLeft": COUNTER_LEFT,
        "lineBreaks": ["%04X" % c for c in LINE_BREAKS], "spaces": ["%04X" % c for c in SPACES],
        "stops": ["%04X" % c for c in STOPS], "fullStops": ["%04X" % c for c in FULL_STOPS],
        "closers": ["%04X" % c for c in CLOSERS],
        "person": {"messageBytes": MESSAGE_BYTES, "graceMs": GRACE_MS, "keepaliveMs": KEEPALIVE_MS,
                   "chunkSend": CHUNK_SEND, "chunkPayloadMax": CHUNK_PAYLOAD_MAX, "chunkCountMax": CHUNK_COUNT_MAX,
                   "chunkedBytesMax": CHUNKED_BYTES_MAX, "assembliesPerFriend": ASSEMBLIES_PER_FRIEND,
                   "assembliesAll": ASSEMBLIES_ALL, "assemblyBytesAll": ASSEMBLY_BYTES_ALL,
                   "assemblyIdleMs": ASSEMBLY_IDLE_MS},
        "edit": {"v1Bytes": EDIT_V1_BYTES, "v2Slice": EDIT_V2_SLICE, "v2CountMax": EDIT_V2_COUNT_MAX,
                 "assembliesPerFriend": EDIT_ASSEMBLIES_PER_FRIEND, "assembliesAll": EDIT_ASSEMBLIES_ALL,
                 "assemblyIdleMs": EDIT_ASSEMBLY_IDLE_MS},
        "group": {"partBytes": PART_BYTES, "partFloor": PART_FLOOR, "mapCountMin": MAP_COUNT_MIN,
                  "mapCountMax": MAP_COUNT_MAX, "wholeBytesMax": WHOLE_BYTES_MAX, "mapsPerMember": MAPS_PER_MEMBER,
                  "mapsPerGroup": MAPS_PER_GROUP, "mapWaitMs": MAP_WAIT_MS, "groupId": GROUP_ID.hex().upper(),
                  "members": {m: {"key": member_key(m).hex().upper(), "seed": member_seed(m).hex().upper(),
                                  "hsk": ed25519_public(member_seed(m)).hex().upper()} for m in MEMBERS}},
        "cases": {"cuts": cuts, "counter": counters, "goes": goes_out, "keepalive": keepalives,
                  "chunkWrites": writes, "chunkReads": reads, "chunkDrops": drops,
                  "editWrites": edit_writes, "editReads": edit_reads,
                  "groupTexts": group_texts, "mapWrites": map_writes, "mapReads": map_reads,
                  "relayedWrites": relayed_writes, "relayedReads": relayed_reads, "wholeRuns": runs,
                  "wholeSearch": searches},
    }, ensure_ascii=False, indent=1) + "\n"
    return escaped(text), [len(cuts), len(counters), len(goes_out), len(keepalives), len(writes), len(reads),
                           len(drops), len(edit_writes), len(edit_reads), len(group_texts), len(map_writes),
                           len(map_reads), len(relayed_writes), len(relayed_reads), len(runs), len(searches)]


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("long_text_vectors.json"))]
    text, counts = build()
    if text is None:
        print("\n".join(counts), file=sys.stderr)
        return 1
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_long_text_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8", newline="\n") as handle:
                handle.write(text)
    print("%d cuts, %d counter, %d goes, %d keepalive, %d chunk writes, %d chunk reads, %d chunk drops, "
          "%d edit writes, %d edit reads, %d group texts, %d map writes, %d map reads, %d relayed writes, "
          "%d relayed reads, %d whole runs, %d whole searches" % tuple(counts))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
