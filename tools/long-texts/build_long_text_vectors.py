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
        "cases": {"cuts": cuts, "counter": counters, "goes": goes_out, "keepalive": keepalives,
                  "chunkWrites": writes, "chunkReads": reads, "chunkDrops": drops,
                  "editWrites": edit_writes, "editReads": edit_reads},
    }, ensure_ascii=False, indent=1) + "\n"
    return escaped(text), [len(cuts), len(counters), len(goes_out), len(keepalives), len(writes), len(reads),
                           len(drops), len(edit_writes), len(edit_reads)]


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
          "%d edit writes, %d edit reads" % tuple(counts))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
