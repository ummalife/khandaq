#!/usr/bin/env python3
"""
KHANDAQ — frozen test vectors for NGC signed history sync (DESIGN-ngc-signed-history-sync.md).

Why this exists: the signature itself is Ed25519 from libsodium and will not diverge between
Android, iOS and desktop. What WILL diverge is the byte string each platform decides to sign —
field order, integer width, endianness, whether the message text is hashed or embedded raw. That is
exactly the class of bug that makes a signature scheme fail open in production while every unit test
passes locally.

So the pre-image is frozen here, with its SHA-256, and every implementation must reproduce these
digests before it is allowed to sign or verify anything real. The signature of a group's file and the
packets that carry a signature from member to member (sections 11 and 12 of the design) are frozen the
same way, the packets byte for byte. This is the same check that was run against the push-relay HMAC,
where all four implementations turned out to agree byte-for-byte.

Run:  python3 ngc_histsync_vectors.py            # print the vectors
      python3 ngc_histsync_vectors.py --check    # re-derive and assert they still match
      python3 ngc_histsync_vectors.py --json     # the bytes of each, and the cases of the cap ("serve-cap")

The cap of the records of one serve (section 12, rule 4) is no byte string: its cases say which files get a
record, with or without the tail of their BEGIN, and each is checked against what is written here by hand. So
are the cases of where a file's bytes come from (section 12, rules 6 and 7): what a request to a member that
holds another member's file (02 54) asks for ("holder-read"), the members a file's bytes are asked of and the
packet that asks each ("source"), and what a member that holds the file answers ("holder-serve"), in a private
group too, and the author there. And so
are the cases of the long catch-up of docs/NETWORK.md C6 (rules 35, 36 and 38): how a server reads a request
("catchup-read"), what a serve sends ("catchup-parts") and what its long part holds ("catchup-serve"), when and
from when a client asks for it ("catchup-since", "catchup-start"), whom ("catchup-ask"), and which rows it takes
by their age ("catchup-take"). And the cases of the long catch-up of a private group, docs/NETWORK.md rule 74: when
and from when a client asks ("private-since", "private-start"), what a member serves there, its texts and the
files whose signed records it offers to the cap ("private-serve", and "private-record-serve" for the records
of files), and whom it serves, by its first sight of the asker ("private-sight"), which rows and records a
client takes there ("private-take", and "private-record-take" for records) and which row ends a catch-up
("private-answer").

The vectors are deliberately NOT random: each one isolates something a careless implementation gets
wrong.
"""

import hashlib
import json
import sys

HISTSYNC_DOMAIN = b"KQ-HISTSYNC-1"
ANNOUNCE_DOMAIN = b"KQ-HSK-ANNOUNCE-1"
MAGIC = bytes([0x66, 0x77, 0x88, 0x11, 0x34, 0x35])
VERSION_SIGNED = 0x02
PKT_LIVE_SIGNATURE = 0x51
FILESIG_DOMAIN = b"KQ-FILESIG-1"
PKT_FILE_SIGNATURE = 0x52
PKT_FILE_RECORD = 0x53
# docs/LARGE-FILES.md section 11.3: the most a tail of a BEGIN holds (15 bytes and a poster of 12,288).
MAX_TAIL = 15 + 12_288
# Section 12, rule 4: the records of one serve, and the bytes of the tails they carry.
RECORDS_A_SERVE = 64
TAILS_A_SERVE = 512 * 1024
FLAG_SIGNED, FLAG_HOLDS, FLAG_WITHHELD = 0x01, 0x02, 0x04
# Section 12, rule 6: the request to a member that holds another member's file. It has the bytes of a 01 14
# (docs/LARGE-FILES.md section 5): the header of 44, then the chunks it lists, at most 256, the most a
# REQUEST of any client lists.
PKT_HOLDER_REQUEST = 0x54
REQUEST_HEADER = 44
LISTED_MAX = 256
# Section 12, rule 6: the members a device keeps as holders of one file, the first that said so.
HOLDERS_KEPT = 8
# Section 12, rule 7: a member serves another member's file within a day of its time, and the whole file to
# one member at most twice a day.
DAY_SECONDS = 24 * 3600
WHOLE_SERVES_A_DAY = 2
# Nor a file whose row has ended by auto-delete or has this many seconds or fewer left, as no member serves such a
# row of the history (docs/AUTO-DELETE.md section 8, rule 1).
SERVE_MARGIN_SECONDS = 60
# docs/NETWORK.md C6, the long catch-up of a public group's history. The request for the history, 01 01, with
# since(8) after it in its long form (rule 35).
PKT_HISTORY_REQUEST = 0x01
PLAIN_REQUEST_LENGTH = 8
LONG_REQUEST_LENGTH = 16
# Every serve sends the last 130 minutes; a row of version 1 is taken up to 200 minutes old, a row signed
# and proved up to 24 hours and 5 minutes; any row up to 5 minutes ahead of the clock (rule 38).
RECENT_SECONDS = 130 * 60
TAKEN_SECONDS = 200 * 60
PROVED_TAKEN_SECONDS = DAY_SECONDS + 5 * 60
AHEAD_SECONDS = 5 * 60
# Rule 35: since is the newest row less 5 minutes, at most a day back.
SINCE_BEFORE_NEWEST = 5 * 60
# Rule 36: the texts of a long part, and the bytes of their 01 02 and 02 02; one long part to a member in 30
# minutes; one serve to a member in 20 s (Android NgcHistoryRequestPolicy, iOS kOCTNgcHistRequestCooldown).
LONG_ROWS = 500
LONG_BYTES = 512 * 1024
LONG_PART_GAP_SECONDS = 30 * 60
SERVE_GAP_SECONDS = 20
# Rule 35: the long form goes to 2 members at a time, the next 2 after 60 s without an answer, 3 pairs at
# most; a client starts one catch-up of a group in 30 minutes.
ASKED_AT_ONCE = 2
ASK_WAIT_SECONDS = 60
ASKED_PAIRS = 3
CATCH_UP_GAP_SECONDS = 30 * 60
# The now of the cases of the catch-up and of its packets: 23 Dec 2026 12:00 UTC.
CATCH_UP_NOW = 1_798_027_200
# docs/NETWORK.md rule 74, the long catch-up of a private group: a client asks when its newest row was more than
# 60 s old as it read it (toxcore stops sending to a member it heard nothing from for 58 s, rule 73), and takes a
# row from a member it asked until 60 s pass with no row taken from it, from the request on.
PRIVATE_ABSENCE_SECONDS = 60
PRIVATE_TAKE_WAIT_SECONDS = 60


def histsync_preimage(group_id: bytes, author_pub: bytes, msg_id: bytes, ts: int, text: bytes) -> bytes:
    """
    KQ-HISTSYNC-1 || group_id(32) || author_pub(32) || msg_id(4) || ts(8, big-endian) || sha256(text)(32)

    Every field is fixed width, so no two distinct messages can share a pre-image, and the domain
    prefix keeps a history signature from ever validating as an announcement signature.
    The TEXT IS HASHED, not embedded: the pre-image stays 121 bytes regardless of message length.
    """
    assert len(group_id) == 32, "group_id must be 32 bytes"
    assert len(author_pub) == 32, "author_pub must be 32 bytes"
    assert len(msg_id) == 4, "msg_id must be 4 bytes"
    assert 0 <= ts < 2**64, "ts must fit an unsigned 64-bit integer"
    return (HISTSYNC_DOMAIN + group_id + author_pub + msg_id
            + ts.to_bytes(8, "big") + hashlib.sha256(text).digest())


def announce_preimage(tox_pub: bytes, hsk_pub: bytes, valid_from_ts: int) -> bytes:
    """KQ-HSK-ANNOUNCE-1 || tox_pubkey(32) || hsk_pub(32) || valid_from_ts(8, big-endian)"""
    assert len(tox_pub) == 32 and len(hsk_pub) == 32
    assert 0 <= valid_from_ts < 2**64
    return ANNOUNCE_DOMAIN + tox_pub + hsk_pub + valid_from_ts.to_bytes(8, "big")


def live_signature_packet(msg_id: bytes, ts: int, sig: bytes) -> bytes:
    """
    magic(6) | 02 | 51 | msg_id(4) | ts(8, big-endian) | sig(64): 84 bytes (section 11 of the design).

    The author sends it right after a text. `sig` is over histsync_preimage of the same msg_id and ts
    and the words of that text, so a member that keeps it can send the author's own 02 02 of the row.
    """
    assert len(msg_id) == 4 and len(sig) == 64
    assert 0 <= ts < 2**64
    return MAGIC + bytes([VERSION_SIGNED, PKT_LIVE_SIGNATURE]) + msg_id + ts.to_bytes(8, "big") + sig


def filesig_preimage(group_id: bytes, author_pub: bytes, file_id: bytes, ts: int, size: int,
                     file_sha256: bytes, name: bytes, tail: bytes) -> bytes:
    """
    KQ-FILESIG-1 || group_id(32) || author_pub(32) || file_id(32) || ts(8, big-endian)
    || size(8, big-endian) || sha256(file)(32) || sha256(name)(32) || sha256(tail)(32)

    220 bytes (section 12 of the design). The author hashes the file before it goes, so the pre-image
    stays 220 bytes whatever the size. `name` is the UTF-8 of the name field up to its first zero byte
    (all 255 bytes when it has none); `tail` is every byte after the 315 of a BEGIN of v1, and nothing
    for a file of one packet (01 11), which has no tail.
    """
    assert len(group_id) == 32 and len(author_pub) == 32
    assert len(file_id) == 32 and len(file_sha256) == 32
    assert 0 <= ts < 2**64 and 0 <= size < 2**64
    assert len(name) <= 255 and b"\x00" not in name
    assert len(tail) <= MAX_TAIL
    return (FILESIG_DOMAIN + group_id + author_pub + file_id + ts.to_bytes(8, "big")
            + size.to_bytes(8, "big") + file_sha256 + hashlib.sha256(name).digest()
            + hashlib.sha256(tail).digest())


def file_signature_packet(file_id: bytes, ts: int, file_sha256: bytes, sig: bytes) -> bytes:
    """magic(6) | 02 | 52 | file_id(32) | ts(8, big-endian) | sha256(32) | sig(64): 144 bytes."""
    assert len(file_id) == 32 and len(file_sha256) == 32 and len(sig) == 64
    assert 0 <= ts < 2**64
    return (MAGIC + bytes([VERSION_SIGNED, PKT_FILE_SIGNATURE]) + file_id + ts.to_bytes(8, "big")
            + file_sha256 + sig)


def file_record_packet(file_id: bytes, author_pub: bytes, ts: int, author_name: bytes, flags: int,
                       size: int, file_sha256: bytes, sig: bytes, name: bytes, tail: bytes) -> bytes:
    """
    magic(6) | 02 | 53 | file_id(32) | author_pub(32) | ts(8) | author name(25, zero padded)
    | flags(1) | size(8) | sha256(32) | sig(64) | name(255, zero padded) | sha256(tail)(32)
    | tail length(2) | tail

    499 bytes and the tail (section 12), numbers big-endian. flags: bit 0, signed (sha256 and sig
    hold); bit 1, the member that sends it holds the whole file and serves it; bit 2, the tail is
    withheld: its hash goes, its length is 0 and it does not. `tail` is the tail of the BEGIN either
    way. Unsigned, sha256 and sig are zero.
    """
    assert len(file_id) == 32 and len(author_pub) == 32
    assert len(file_sha256) == 32 and len(sig) == 64
    assert len(author_name) <= 25 and len(name) <= 255 and len(tail) <= MAX_TAIL
    assert 0 <= flags <= 7 and 0 <= ts < 2**64 and 0 <= size < 2**64
    if not flags & FLAG_SIGNED:
        assert file_sha256 == bytes(32) and sig == bytes(64), "an unsigned record carries zeros"
    sent = tail
    if flags & FLAG_WITHHELD:
        assert tail, "only a tail that is there is withheld"
        sent = b""
    return (MAGIC + bytes([VERSION_SIGNED, PKT_FILE_RECORD]) + file_id + author_pub
            + ts.to_bytes(8, "big") + author_name.ljust(25, b"\x00") + bytes([flags])
            + size.to_bytes(8, "big") + file_sha256 + sig + name.ljust(255, b"\x00")
            + hashlib.sha256(tail).digest() + len(sent).to_bytes(2, "big") + sent)


def records_of_serve(files: list, session: bool = False) -> list:
    """
    Which files of one serve get a record (section 12, rule 4), in the order given.

    `files` are the files the serve may give a record: each with its "ts", the length of the "tail" of
    its BEGIN (0 for none), whether its record is "signed", and whether it is in the "long" catch-up of
    NETWORK.md C6 (older than 130 minutes), which sends signed records only. A new member's session
    withholds every tail. The newest 64 by ts get a record (ties keep the order given); the newest of
    them carry their tails while all tails stay within 512 KiB, and from the first that would pass it
    every older one withholds its tail. Each comes to "tail", "bare" (a file with no tail),
    "withheld", or None (no record).
    """
    allowed = [i for i, f in enumerate(files) if f["signed"] or not f.get("long")]
    newest = sorted(allowed, key=lambda i: -files[i]["ts"])[:RECORDS_A_SERVE]
    out = [None] * len(files)
    spent, withholding = 0, session
    for i in newest:
        tail = files[i]["tail"]
        if tail == 0:
            out[i] = "bare"
        elif withholding or spent + tail > TAILS_A_SERVE:
            out[i], withholding = "withheld", True
        else:
            out[i], spent = "tail", spent + tail
    return out


def holder_request_packet(file_id: bytes, chunks: list) -> bytes:
    """
    magic(6) | 02 | 54 | file_id(32) | count(4) | the chunks, 4 bytes each, numbers big-endian.

    The request to a member that holds another member's file (section 12, rule 6): the bytes of a 01 14 in
    the form of a list, which every client reads, with the version 02 and the id 54. A count of 0 and
    nothing after it, 44 bytes, asks for the whole file: its BEGIN, then its chunks. A count of 1 to 256
    asks for those chunks.
    """
    assert len(file_id) == 32 and len(chunks) <= LISTED_MAX
    assert all(0 <= c < 2**32 for c in chunks)
    return (MAGIC + bytes([VERSION_SIGNED, PKT_HOLDER_REQUEST]) + file_id + len(chunks).to_bytes(4, "big")
            + b"".join(c.to_bytes(4, "big") for c in chunks))


def read_holder_request(packet: bytes, total_chunks: int):
    """
    What a 02 54 asks of a file of `total_chunks` chunks (section 12, rule 7): "whole", or the chunks it lists
    that the file has, each once and the lowest first. None drops it: a length other than 44 and 4 bytes a
    chunk, a count over 256, or not one chunk of the file.
    """
    if (len(packet) < REQUEST_HEADER or packet[:6] != MAGIC or packet[6] != VERSION_SIGNED
            or packet[7] != PKT_HOLDER_REQUEST):
        return None
    count = int.from_bytes(packet[40:REQUEST_HEADER], "big")
    if count > LISTED_MAX or len(packet) != REQUEST_HEADER + 4 * count:
        return None
    if count == 0:
        return "whole"
    at = [REQUEST_HEADER + 4 * k for k in range(count)]
    listed = {int.from_bytes(packet[a:a + 4], "big") for a in at}
    return sorted(c for c in listed if c < total_chunks) or None


def sources_of(case: dict) -> list:
    """
    The members a file's bytes are asked of now (section 12, rule 6), in their order, each with the packet
    that asks it: 01 14 the author, 02 54 any other. The first is asked, alone. None left: the file stops
    and waits for a source. The member asked before stays first while it is one.

    `case`: "signed", whether the row came from the history and keeps its author's signature (rule 5); its
    "author"; the "relayer", the member whose record made the row or named it, and "relayer_holds", whether
    that record said it holds the file; the "holders", the members whose records of the file said so after
    it, in the order they came; who is "in_group" now; who sent bytes with another hash ("wrong"); who sent
    nothing for a minute since the file was last asked from the first source ("silent"); and the member its
    bytes were asked of before, the "current" source (None for none).
    """
    author = case["author"]
    order = [author]
    if case["signed"]:
        relayer_first = case["relayer_holds"] and case["relayer"] != author
        named = ([case["relayer"]] if case["relayer_holds"] else []) + case["holders"]
        kept = []
        for member in named:
            if member != author and member not in kept and len(kept) < HOLDERS_KEPT:
                kept.append(member)
        order = kept[:1] + [author] + kept[1:] if relayer_first else [author] + kept
    sources = [m for m in order if m in case["in_group"] and m not in case["wrong"] and m not in case["silent"]]
    if case["current"] in sources:
        sources = [case["current"]] + [m for m in sources if m != case["current"]]
    return [f"{m} {'01 14' if m == author else '02 54'}" for m in sources]


def holder_answer(case: dict):
    """
    What a member does with a 02 54 (section 12, rule 7): "whole" (the BEGIN, then the chunks), "chunks"
    (those asked), "joins" (the chunks asked join the serve of this file to this member that runs),
    "author" (the file is its own: it answers as it answers a 01 14), or None (nothing).

    `case`: whether it came to the member "alone"; whether it "asks" for the "whole" file or for "chunks";
    whether the file is its "own"; whether it keeps the author's "signature" over the name it would send;
    whether the whole file is here with the signed "hash"; the file's "age" in seconds, by its signed ts;
    whether the file is "private", "deleted" here or "restored" from a backup; the seconds left before its
    row ends by auto-delete ("end_left", None for no end; docs/AUTO-DELETE.md section 8 rule 1: a row that
    has ended or has SERVE_MARGIN_SECONDS or fewer left is served by no member); whether its downloads
    setting "takes" the file by itself now; what it is "serving" of another member's file now (None, "this"
    file to this member, or "other"); how many times it sent this file whole to this member in the last
    24 hours ("whole_sent").

    In a "group" whose privacy reads as private (docs/NETWORK.md rule 74, 28 Dec 2026) and whose history for new
    members it does not hold "visible" (docs/DESIGN-history-new-members.md rules 3, 4 and 14) it answers only a
    member it first saw there before the file's signed ts ("seen_before": the seconds by which its first sight of
    that member's key comes before the ts, None when it never saw it or forgot it at a removal or a ban) and does
    not hold "banned", its own file too, as it answers a 01 14 there. The first sight decides only for a file whose
    signed ts is after the time this device first ran with that condition ("rule_before": the seconds by which
    that time comes before the ts); for an earlier file it answers as before, as it does in a group it holds
    visible.
    """
    if not case["alone"]:
        return None
    if case["group"] == "private" and not case["visible"] and case["rule_before"] > 0 \
            and (case["seen_before"] is None or case["seen_before"] <= 0 or case["banned"]):
        return None
    if case["own"]:
        return "author"
    if not case["signature"] or not case["hash"] or case["age"] >= DAY_SECONDS:
        return None
    ends = case["end_left"] is not None and case["end_left"] <= SERVE_MARGIN_SECONDS
    if case["private"] or case["deleted"] or case["restored"] or ends or not case["takes"]:
        return None
    if case["serving"] is not None:
        return "joins" if case["serving"] == "this" else None
    if case["asks"] == "whole":
        return "whole" if case["whole_sent"] < WHOLE_SERVES_A_DAY else None
    return "chunks" if case["whole_sent"] > 0 else None


def long_request_packet(since: int) -> bytes:
    """magic(6) | 01 | 01 | since(8, big-endian Unix seconds): the request for the history in its long form."""
    return MAGIC + bytes([0x01, PKT_HISTORY_REQUEST]) + since.to_bytes(8, "big")


def read_history_request(packet: bytes, now: int):
    """
    What a server makes of a request for the history (docs/NETWORK.md C6, rule 35): None (no request), "plain"
    (the 130 minutes) or ("long", since). Exactly 16 bytes are the long form, any other length from 8 on the
    plain one, as old servers read it. since is unsigned: one after `now` asks for nothing older, the plain form;
    one more than a day back counts as a day back.
    """
    if len(packet) < PLAIN_REQUEST_LENGTH or packet[:6] != MAGIC or packet[6] != 0x01 \
            or packet[7] != PKT_HISTORY_REQUEST:
        return None
    if len(packet) != LONG_REQUEST_LENGTH:
        return "plain"
    since = int.from_bytes(packet[8:16], "big")
    if since > now:
        return "plain"
    return ("long", max(since, now - DAY_SECONDS))


def serve_parts(form: str, last_serve, last_long_part):
    """
    What a serve of the history sends to a member (rule 36), in its order: "recent" (the 130 minutes) and "long"
    (the long part). `form` is "plain" or "long"; `last_serve` and `last_long_part` are the seconds since the last
    serve and the last long part to that member, None for none. A serve goes 20 s after the last one, a long part
    30 minutes after the last; a long form within the 20 s gets its long part alone.
    """
    def within(age, gap):
        return age is not None and 0 <= age < gap

    parts = [] if within(last_serve, SERVE_GAP_SECONDS) else ["recent"]
    if form == "long" and not within(last_long_part, LONG_PART_GAP_SECONDS):
        parts.append("long")
    return parts


def long_part(rows: list, since: int, now: int, first_seen):
    """
    The long part of a serve (rule 36): the texts it sends, newest first, and the files whose signed records it
    offers to the cap of the serve (section 12, rule 4), newest first. Each row has its "ts", its "kind" ("text" or
    "file"), whether it is "signed" (a text it can send with its 02 02, a file whose record's signature verifies),
    "private", "edited", "first_hand" (its own, or come from its author's peer), whether it "ends" by auto-delete
    (60 s or less left, or past) and whether it is the "asker's" own; a text has the "bytes" of its 01 02 and 02 02.
    A row goes when its time is after since and 130 minutes or more before now, and after `first_seen`, when the
    server first saw the asker in the group (None: never, and nothing goes). The texts stop at the first that would
    pass 500 rows or 512 KiB; the files have their own cap.
    """
    if first_seen is None:
        return [], []
    texts, files, count, size, full = [], [], 0, 0, False
    for i in sorted(range(len(rows)), key=lambda n: (rows[n]["ts"], n), reverse=True):
        r = rows[i]
        if not since < r["ts"] <= now - RECENT_SECONDS or not first_seen < r["ts"]:
            continue
        if not r["signed"] or r["private"] or r["edited"] or not r["first_hand"] or r["ends"] or r["asker"]:
            continue
        if r["kind"] == "file":
            files.append(r["name"])
        elif not full and count < LONG_ROWS and size + r["bytes"] <= LONG_BYTES:
            texts.append(r["name"])
            count, size = count + 1, size + r["bytes"]
        else:
            full = True
    return texts, files


def catch_up_since(rows: list, now: int):
    """
    Whether a client asks with the long form (rule 35), and from when: None or since. Its newest row is the newest
    text or file it holds of the group, of either direction, neither private nor a system line; when it is more
    than 130 minutes old, since is its time less 5 minutes, at most a day back.
    """
    times = [r["ts"] for r in rows if r["kind"] in ("text", "file") and not r["private"]]
    if not times or now - max(times) <= RECENT_SECONDS:
        return None
    return max(max(times) - SINCE_BEFORE_NEWEST, now - DAY_SECONDS)


def may_catch_up(last_catch_up, since: int, sinces_run: list) -> bool:
    """
    Whether a client starts a catch-up of a group (rule 35): once in 30 minutes (`last_catch_up`, seconds since
    the last in that group, None for none), and once a run for one value of since (`sinces_run`): in a group
    where nobody wrote for 130 minutes the newest row, and with it since, stays.
    """
    if since in sinces_run:
        return False
    return last_catch_up is None or not 0 <= last_catch_up < CATCH_UP_GAP_SECONDS


def catch_up_asks(members: list, answers: dict):
    """
    Whom a catch-up asks with the long form (rule 35), two at a time, and why it ends. `members`: in the order
    the client lists them, each "online" or not and with its history-signing key "known" or not; `answers`: for a
    member that answers, the seconds after it was asked that its first row older than 130 minutes comes (a 01 02
    whose 02 02 verified, or a 02 53 that verifies, stored or already here). It ends when such a row came from any
    member it asked, after 3 pairs, or when no member online with a known key is left.
    """
    left = [m["name"] for m in members if m["online"] and m["known"]]
    pairs, asked_at, now = [], {}, 0
    while True:
        pair = left[ASKED_AT_ONCE * len(pairs):ASKED_AT_ONCE * (len(pairs) + 1)]
        if not pair:
            return pairs, "no one left"
        pairs.append(pair)
        asked_at.update({name: now for name in pair})
        now += ASK_WAIT_SECONDS
        if any(name in answers and at + answers[name] <= now for name, at in asked_at.items()):
            return pairs, "answered"
        if len(pairs) == ASKED_PAIRS:
            return pairs, "three pairs"


def takes_row(proved: bool, age: int) -> str:
    """
    Whether a client takes a row of the history by its age (rule 38): "drop", "take" or "take, silent", since a
    row older than 130 minutes never notifies. `proved`: a 01 02 whose 02 02 verified before it, or a 02 53 whose
    signature verifies; `age`: now less its time, in seconds, below 0 ahead of the clock.
    """
    if age < -AHEAD_SECONDS or age > (PROVED_TAKEN_SECONDS if proved else TAKEN_SECONDS):
        return "drop"
    return "take, silent" if age > RECENT_SECONDS else "take"


def private_since(rows: list, now: int):
    """
    Whether a client asks a private group with the long form (rule 74), and from when: None or since. Its newest
    row is that of C6 rule 35; when it was more than 60 s old as the client read it, since is its time less 5
    minutes, at most a day back. The 130 minutes are no bound here.
    """
    times = [r["ts"] for r in rows if r["kind"] in ("text", "file") and not r["private"]]
    if not times or now - max(times) <= PRIVATE_ABSENCE_SECONDS:
        return None
    return max(max(times) - SINCE_BEFORE_NEWEST, now - DAY_SECONDS)


def may_private_catch_up(last_catch_up) -> bool:
    """
    Whether a client starts a catch-up of a private group (rule 74): once in 30 minutes (`last_catch_up`, seconds
    since the last there, None for none, below 0 after the clock was put back), whatever its since: once a run for
    one since (C6 rule 35) does not hold, as a member away again from a group nobody wrote in has the same since.
    """
    return last_catch_up is None or not 0 <= last_catch_up < CATCH_UP_GAP_SECONDS


def private_serve(case: dict):
    """
    What a member serves to a request for the history in a group whose privacy reads as private (rule 74): the
    texts it sends, newest first, each as its 02 02 and 01 02, and (28 Dec 2026) the files whose signed records it
    offers to the cap of the serve (section 12, rule 4), newest first. Only to a request of exactly 16 bytes, from a
    member it first saw there (`first_seen`, None: never or forgotten) and does not hold banned, one serve to a
    member in 30 minutes (`last_serve`, seconds since the last, None for none). Its rows are those of the long part
    of C6 rule 36 without its bound of 130 minutes: after since up to now and after the first sight; besides the
    flags of a long part, never one "deleted" or "kept_out" (GROUP-MODERATION.md rules 36 and 37). A file goes as
    its signed record alone, never as a 01 03 (a file is "signed" when its record's signature verifies), and on
    after the texts stop at 500 or 512 KiB.
    """
    got = read_history_request(case["packet"], case["now"])
    if case["privacy"] != "private" or not isinstance(got, tuple) or case["first_seen"] is None or case["banned"]:
        return [], []
    if case["last_serve"] is not None and 0 <= case["last_serve"] < LONG_PART_GAP_SECONDS:
        return [], []
    since, rows = got[1], case["rows"]
    texts, files, size, full = [], [], 0, False
    for i in sorted(range(len(rows)), key=lambda n: (rows[n]["ts"], n), reverse=True):
        r = rows[i]
        if not since < r["ts"] <= case["now"] or not case["first_seen"] < r["ts"] or r["kind"] not in ("text", "file"):
            continue
        if not r["signed"] or r["private"] or r["edited"] or not r["first_hand"] or r["ends"] or r["asker"] \
                or r["deleted"] or r["kept_out"]:
            continue
        if r["kind"] == "file":
            files.append(r["name"])
        elif not full and len(texts) < LONG_ROWS and size + r["bytes"] <= LONG_BYTES:
            texts.append(r["name"])
            size += r["bytes"]
        else:
            full = True
    return texts, files


def first_sight(events: list):
    """
    A device's first sight of a member's key in a group (rule 74), from what it saw of that key, in order, each
    (what, seconds before now): "seen" (online in the group), "quit" (an exit, as toxcore reads every exit), "kick"
    (toxcore's moderation event of a kick naming it), "removed" (this device removed it, which toxcore reports by no
    event), "ban" (a ban of it came to hold here, at the action or from a manager at a join), "unban". A removal and
    a ban forget the first sight, so that the next "seen" is the first; a quit and an unban change nothing. None:
    not seen since.
    """
    sight = None
    for what, ago in events:
        if what == "seen" and sight is None:
            sight = CATCH_UP_NOW - ago
        elif what in ("kick", "removed", "ban"):
            sight = None
    return sight


def private_takes(case: dict) -> str:
    """
    Whether a client takes a row of the history in a private group (rule 74): "drop", "take" or "take, silent", as
    it never notifies one older than 130 minutes. `kind` "text" (a 01 02), "file" (01 03) or "record" (02 53); a
    text only with its 02 02 verified, and (28 Dec 2026) a record only signed and verifying with the author's key
    this device knows (`proved`), from a member it asked with the long form (`asked`) while the catch-up is open
    there (`waited`: seconds since the request to that member or the last row taken from it, at most 60), its time
    (a record's signed ts) from since on and at most 5 minutes ahead. A 01 03 never.
    """
    if case["kind"] not in ("text", "record") or not case["proved"] or not case["asked"]:
        return "drop"
    if not 0 <= case["waited"] <= PRIVATE_TAKE_WAIT_SECONDS:
        return "drop"
    if not case["since"] <= case["ts"] <= case["now"] + AHEAD_SECONDS:
        return "drop"
    return "take, silent" if case["now"] - case["ts"] > RECENT_SECONDS else "take"


def answers_catch_up(private: bool, age: int) -> bool:
    """
    Whether a row taken from a member a catch-up asked ends it, as its answer: in a private group the first row
    taken (rule 74), in a public one a row older than 130 minutes (C6 rule 35).
    """
    return private or age > RECENT_SECONDS


def poster_tail(kind: int, width: int, height: int, length_ms: int, poster: bytes) -> bytes:
    """The tail of a BEGIN, as docs/LARGE-FILES.md section 11.3 lays it out."""
    return (b"KQM" + bytes([0x01, kind]) + width.to_bytes(2, "big") + height.to_bytes(2, "big")
            + length_ms.to_bytes(4, "big") + len(poster).to_bytes(2, "big") + poster)


# Fixed inputs. Byte 0x00 and 0xff both appear so a platform that treats the key as a C string,
# or hex-encodes where it should not, fails immediately.
GROUP_A = bytes(range(32))
GROUP_B = bytes([0xff] * 32)
AUTHOR_A = bytes([0xAA] * 32)
AUTHOR_B = bytes([0x00] * 32)
HSK_A = bytes([0x11, 0x22] * 16)
MSG_ID = bytes([0xde, 0xad, 0xbe, 0xef])

VECTORS = [
    {
        "name": "ascii-basic",
        "why": "the ordinary case",
        "group_id": GROUP_A, "author_pub": AUTHOR_A, "msg_id": MSG_ID,
        "ts": 1_754_870_400, "text": "hello".encode("utf-8"),
    },
    {
        "name": "empty-text",
        "why": "sha256 of the empty string is well defined; an implementation that skips hashing "
               "an empty body, or substitutes a null, diverges here",
        "group_id": GROUP_A, "author_pub": AUTHOR_A, "msg_id": MSG_ID,
        "ts": 1_754_870_400, "text": b"",
    },
    {
        "name": "utf8-multibyte",
        "why": "catches a platform that hashes UTF-16 (Java/Swift native strings) instead of UTF-8",
        "group_id": GROUP_A, "author_pub": AUTHOR_A, "msg_id": MSG_ID,
        "ts": 1_754_870_400, "text": "Привет, мир 👋".encode("utf-8"),
    },
    {
        "name": "ts-above-32-bit",
        "why": "the CURRENT wire format transmits only the low 4 bytes of the timestamp; the signed "
               "pre-image uses all 8. A platform that truncates to 32 bits fails only here",
        "group_id": GROUP_A, "author_pub": AUTHOR_A, "msg_id": MSG_ID,
        "ts": 0x0000_0001_0000_0001, "text": b"x",
    },
    {
        "name": "ts-max-u64",
        "why": "an implementation using a SIGNED 64-bit timestamp wraps negative here",
        "group_id": GROUP_A, "author_pub": AUTHOR_A, "msg_id": MSG_ID,
        "ts": 2**64 - 1, "text": b"x",
    },
    {
        "name": "zero-author-key",
        "why": "an all-zero pubkey must still produce a normal pre-image, not be treated as absent",
        "group_id": GROUP_B, "author_pub": AUTHOR_B, "msg_id": bytes(4),
        "ts": 0, "text": b"",
    },
]

ANNOUNCE_VECTORS = [
    {
        "name": "announce-basic",
        "why": "the ordinary case",
        "tox_pub": AUTHOR_A, "hsk_pub": HSK_A, "valid_from_ts": 1_754_870_400,
    },
    {
        "name": "announce-zero-ts",
        "why": "ts=0 must not be confused with 'field absent'",
        "tox_pub": AUTHOR_B, "hsk_pub": HSK_A, "valid_from_ts": 0,
    },
]

# A group's file (section 12). The id has 0xff first and 0x00 last, so a client that reads it as a C
# string or as signed bytes fails. The bytes stand for a photo and a voice note; a hash takes them as
# bytes, whatever they are.
FILE_ID = bytes([0xff]) + bytes(range(1, 31)) + bytes([0x00])
PHOTO = bytes([0xff, 0xd8, 0xff, 0xe0]) + bytes(range(256)) * 4 + bytes([0xff, 0xd9])
PHOTO_SHA256 = hashlib.sha256(PHOTO).digest()
VOICE = b"voice " * 100
POSTER = bytes([0xff, 0xd8]) + b"poster" + bytes([0xff, 0xd9])
PHOTO_TAIL = poster_tail(0x01, 1200, 1600, 0, POSTER)
VIDEO_TAIL = poster_tail(0x02, 1920, 1080, 15_000, POSTER)
FILE_TS = 1_766_400_000


def file_vector(name, why, **inputs):
    """A vector of the file pre-image: group A, author A, FILE_ID, FILE_TS and PHOTO unless it says."""
    v = {"name": name, "why": why, "group_id": GROUP_A, "author_pub": AUTHOR_A, "file_id": FILE_ID,
         "ts": FILE_TS, "size": len(PHOTO), "file_sha256": PHOTO_SHA256, "file_name": b"photo.jpg",
         "tail": b""}
    v.update(inputs)
    return v


FILE_VECTORS = [
    file_vector("file-photo-with-tail", "the ordinary case: a photo in chunks, its BEGIN with a tail",
                file_name=b"photo_20261222_101500.jpg", tail=PHOTO_TAIL),
    file_vector("file-one-packet-no-tail",
                "a file of one packet (01 11) has no tail: the hash of nothing, never a skipped field",
                size=len(VOICE), file_sha256=hashlib.sha256(VOICE).digest(),
                file_name=b"voice_20261222.file.m4a"),
    file_vector("file-utf8-name",
                "catches a platform that hashes the name as UTF-16 (Java/Swift strings), not UTF-8",
                file_name="Фото моря 👋.jpg".encode("utf-8")),
    file_vector("file-name-255-bytes",
                "a name that fills its field has no zero after it: all 255 bytes are the name",
                file_name=("я" * 125 + ".jpeg").encode("utf-8")),
    file_vector("file-size-above-32-bit",
                "the size is 8 bytes: a client that writes the 4 of a count fails only here",
                size=2**32 + 1, file_sha256=hashlib.sha256(b"x").digest(), file_name=b"film.mp4",
                tail=VIDEO_TAIL),
    file_vector("file-ts-above-32-bit", "the BEGIN says its time in 4 bytes (created); the pre-image takes 8",
                ts=2**32 + 1, tail=PHOTO_TAIL),
    file_vector("file-zero-everything",
                "zero keys, id, time, size and hash, an empty name and no tail: still a whole pre-image",
                group_id=GROUP_B, author_pub=AUTHOR_B, file_id=bytes(32), ts=0, size=0,
                file_sha256=bytes(32), file_name=b""),
]

# A file of 200 MiB, the largest of v1, comes in 5,676 chunks of 36,952 bytes (docs/LARGE-FILES.md).
CHUNKS_OF_200_MIB = 5_676
LAST_CHUNK_OF_200_MIB = CHUNKS_OF_200_MIB - 1

# Not a signature: a fixed pattern in its place, so that a vector of a packet freezes where each of its
# bytes goes. The signature itself is Ed25519 from libsodium on every client, over a pre-image above.
SIG_PATTERN = bytes(range(0x40, 0x80))

# Whole packets (sections 11 and 12 of the design): the bytes a client writes and the offsets a client
# reads. A client that builds one checks the SHA-256 of what it built; one that parses it checks that it
# reads these fields back.
PACKET_VECTORS = [
    {
        "name": "live-signature-basic",
        "why": "the ordinary case: 84 bytes, the id at 8, the time at 12, the signature at 20",
        "packet": live_signature_packet(MSG_ID, 1_754_870_400, SIG_PATTERN),
    },
    {
        "name": "live-signature-ts-32-bit",
        "why": "the time is 8 bytes here too: one written as the 4 of 01 02 moves the signature",
        "packet": live_signature_packet(bytes(4), 0x0000_0001_0000_0001, SIG_PATTERN),
    },
    {
        "name": "file-signature-basic",
        "why": "144 bytes: the id at 8, the time at 40, the file's hash at 48, the signature at 80",
        "packet": file_signature_packet(FILE_ID, FILE_TS, PHOTO_SHA256, SIG_PATTERN),
    },
    {
        "name": "file-record-signed",
        "why": "a signed record whose member holds the file (flags 03), with the tail of its BEGIN",
        "packet": file_record_packet(FILE_ID, AUTHOR_A, FILE_TS, b"Author", 0x03, len(PHOTO),
                                     PHOTO_SHA256, SIG_PATTERN, b"photo_20261222_101500.jpg",
                                     PHOTO_TAIL),
    },
    {
        "name": "file-record-unsigned",
        "why": "a record nobody signed (flags 00): zeros for the hash and the signature, a tail kept",
        "packet": file_record_packet(FILE_ID, AUTHOR_A, FILE_TS, b"Author", 0x00, 2**32 + 1,
                                     bytes(32), bytes(64), b"film.mp4", VIDEO_TAIL),
    },
    {
        "name": "file-record-withheld",
        "why": "499 bytes: a signed record that withholds its tail (flags 05), the tail's hash at 465",
        "packet": file_record_packet(FILE_ID, AUTHOR_A, FILE_TS, b"Author", 0x05, len(PHOTO),
                                     PHOTO_SHA256, SIG_PATTERN, b"photo_20261222_101500.jpg",
                                     PHOTO_TAIL),
    },
    {
        "name": "holder-request-whole",
        "why": "44 bytes, a count of 0 and nothing after it: the whole file, of a member that holds it",
        "packet": holder_request_packet(FILE_ID, []),
    },
    {
        "name": "holder-request-chunks",
        "why": "4 chunks of 4 bytes after the count: 300 and 5,675 catch a chunk written in 1 byte",
        "packet": holder_request_packet(FILE_ID, [0, 7, 300, LAST_CHUNK_OF_200_MIB]),
    },
    {
        "name": "holder-request-256",
        "why": "the most chunks one request lists, 1,068 bytes",
        "packet": holder_request_packet(FILE_ID, list(range(LISTED_MAX))),
    },
    {
        "name": "long-request-basic",
        "why": "16 bytes: the request of 8, then since, the newest row less 5 minutes (docs/NETWORK.md C6, rule 35)",
        "packet": long_request_packet(CATCH_UP_NOW - 3 * 3600),
    },
    {
        "name": "long-request-since-above-32-bit",
        "why": "since is 8 bytes: one written as 4 leaves the long form 4 bytes short, which servers read as plain",
        "packet": long_request_packet(0x0000_0001_0000_0001),
    },
]


def served(count, tail, newest=FILE_TS, signed=True, long=False):
    """count files of a serve a minute apart, the newest first, each with a tail of that length."""
    return [{"ts": newest - 60 * i, "tail": tail, "signed": signed, "long": long} for i in range(count)]


# The cap of one serve (section 12, rule 4), each case with what must come of it, written by hand.
FULL = MAX_TAIL
SERVE_CAP_VECTORS = [
    {"name": "serve-cap-few", "why": "under both caps: a tail, a file of one packet with none, the largest tail",
     "session": False, "files": served(1, 5_000) + served(1, 0, FILE_TS - 60) + served(1, FULL, FILE_TS - 120),
     "want": ["tail", "bare", "tail"]},
    {"name": "serve-cap-64-records", "why": "70 files: the newest 64 get a record, the 6 oldest none",
     "session": False, "files": served(70, 4_000), "want": ["tail"] * 64 + [None] * 6},
    {"name": "serve-cap-512-kib", "why": "64 of the largest tails: the newest 42 fit 524,288 bytes, 22 withheld",
     "session": False, "files": served(64, FULL), "want": ["tail"] * 42 + ["withheld"] * 22},
    {"name": "serve-cap-withheld-after", "why": "once one is withheld, an older one is too, though it would fit",
     "session": False, "files": served(43, FULL) + served(1, 1_000, FILE_TS - 43 * 60),
     "want": ["tail"] * 42 + ["withheld"] * 2},
    {"name": "serve-cap-long-signed-only", "why": "the long catch-up sends signed records only, the 130 minutes both",
     "session": False,
     "files": served(2, 5_000, signed=False) + served(1, 5_000, FILE_TS - 120, long=True)
     + served(1, 5_000, FILE_TS - 180, signed=False, long=True) + served(1, 5_000, FILE_TS - 240, long=True),
     "want": ["tail", "tail", "tail", None, "tail"]},
    {"name": "serve-cap-by-time", "why": "the newest by ts, not the first given: the oldest comes first here",
     "session": False, "files": served(1, 5_000, FILE_TS - 64 * 60) + served(64, 5_000),
     "want": [None] + ["tail"] * 64},
    {"name": "serve-cap-session", "why": "a new member's session withholds every tail; one with none is bare",
     "session": True, "files": served(1, 5_000) + served(1, 0, FILE_TS - 60) + served(1, FULL, FILE_TS - 120),
     "want": ["withheld", "bare", "withheld"]},
    {"name": "serve-cap-session-64", "why": "the same 64 records in a session: 66 files, the 2 oldest get none",
     "session": True, "files": served(66, 5_000), "want": ["withheld"] * 64 + [None] * 2},
]



def listed(count, chunks):
    """A 02 54 whose count and chunks are written apart, as a careless writer would."""
    return (MAGIC + bytes([VERSION_SIGNED, PKT_HOLDER_REQUEST]) + FILE_ID + count.to_bytes(4, "big")
            + b"".join(c.to_bytes(4, "big") for c in chunks))


# What a 02 54 asks of a file of that many chunks (section 12, rule 7), written by hand.
HOLDER_READ_VECTORS = [
    {"name": "holder-read-whole", "why": "a count of 0 and nothing after it: the whole file",
     "packet": holder_request_packet(FILE_ID, []), "chunks": CHUNKS_OF_200_MIB, "want": "whole"},
    {"name": "holder-read-chunks", "why": "each chunk once, the lowest first, in whatever order they came",
     "packet": holder_request_packet(FILE_ID, [LAST_CHUNK_OF_200_MIB, 7, 7, 0]), "chunks": CHUNKS_OF_200_MIB,
     "want": [0, 7, LAST_CHUNK_OF_200_MIB]},
    {"name": "holder-read-past-the-file", "why": "a chunk the file does not have is left out",
     "packet": holder_request_packet(FILE_ID, [3, 9]), "chunks": 5, "want": [3]},
    {"name": "holder-read-none-of-the-file", "why": "not one chunk the file has: dropped",
     "packet": holder_request_packet(FILE_ID, [9]), "chunks": 5, "want": None},
    {"name": "holder-read-byte-after", "why": "the whole file and one byte more: dropped, not read as the whole file",
     "packet": holder_request_packet(FILE_ID, []) + bytes(1), "chunks": 5, "want": None},
    {"name": "holder-read-257", "why": "a count over 256 is dropped, though its chunks are all there",
     "packet": listed(257, range(257)), "chunks": CHUNKS_OF_200_MIB, "want": None},
    {"name": "holder-read-short", "why": "a count of 3 with 2 chunks after it: dropped",
     "packet": listed(3, [0, 1]), "chunks": 5, "want": None},
    {"name": "holder-read-bitmap",
     "why": "the bitmap of an Android up to 0.2.56 (the file's count of chunks, then a bit each) is no 02 54",
     "packet": listed(5, []) + bytes([0x1f]), "chunks": 5, "want": None},
]


def source_case(name, why, want, **inputs):
    """
    A case of the sources (section 12, rule 6): a signed row that the relayer's record made, its author and
    one more holder, all in the group, unless it says.
    """
    case = {"name": name, "why": why, "signed": True, "author": "author", "relayer": "relayer",
            "relayer_holds": True, "holders": ["holder-1"], "in_group": ["author", "relayer", "holder-1"],
            "wrong": [], "silent": [], "current": None, "want": want}
    case.update(inputs)
    return case


NINE_HOLDERS = [f"holder-{i}" for i in range(1, 10)]
SOURCE_VECTORS = [
    source_case("source-relayer-first", "the member whose record made the row holds it: it, the author, another",
                ["relayer 02 54", "author 01 14", "holder-1 02 54"]),
    source_case("source-relayer-away", "a member not in the group now is not asked",
                ["author 01 14", "holder-1 02 54"], in_group=["author", "holder-1"]),
    source_case("source-relayer-holds-not", "a record that does not say it holds the file makes no source",
                ["author 01 14", "holder-1 02 54"], relayer_holds=False),
    source_case("source-author-away", "the author away: the members that hold it, the relayer first",
                ["relayer 02 54", "holder-1 02 54"], in_group=["relayer", "holder-1"]),
    source_case("source-wrong-bytes", "bytes with another hash: that member is not asked for the file again",
                ["author 01 14", "holder-1 02 54"], wrong=["relayer"]),
    source_case("source-author-wrong-bytes", "for a row of the history, the author's bytes with another hash too",
                ["relayer 02 54", "holder-1 02 54"], wrong=["author"]),
    source_case("source-silence", "a member silent for a minute gives way to the next",
                ["author 01 14", "holder-1 02 54"], silent=["relayer"]),
    source_case("source-all-silent", "every source silent: none is asked until the file is asked from the first again",
                [], silent=["relayer", "author", "holder-1"]),
    source_case("source-unsigned", "a row that keeps no signature takes its bytes from its author only",
                ["author 01 14"], signed=False),
    source_case("source-unsigned-author-away", "and waits for its author, whoever else holds the file",
                [], signed=False, in_group=["relayer", "holder-1"]),
    source_case("source-eight-holders", "8 holders a file, the relayer among them: the 8th and the 9th after it are not kept",
                ["relayer 02 54", "author 01 14"] + [f"holder-{i} 02 54" for i in range(1, 8)],
                holders=NINE_HOLDERS, in_group=["author", "relayer"] + NINE_HOLDERS),
    source_case("source-author-relays", "the author sent the record: asked as the author, once",
                ["author 01 14", "holder-1 02 54"], relayer="author", in_group=["author", "holder-1"]),
    source_case("source-named-twice", "a member named again keeps its first place; the author is never a holder here",
                ["relayer 02 54", "author 01 14", "holder-1 02 54", "holder-2 02 54"],
                holders=["holder-1", "author", "relayer", "holder-1", "holder-2"],
                in_group=["author", "relayer", "holder-1", "holder-2"]),
    source_case("source-asked-stays", "the member asked stays the source while it is one, the first of the order back",
                ["author 01 14", "relayer 02 54", "holder-1 02 54"], current="author"),
    source_case("source-asked-silent", "the member asked silent for a minute: the first of the order that is a source",
                ["author 01 14", "holder-1 02 54"], current="relayer", silent=["relayer"]),
]


def serve_case(name, why, want, **inputs):
    """
    A case of a holder's answer (section 12, rule 7): the whole file asked by a member alone, of a file of
    another member an hour old, signed and with the signed hash, that nothing keeps from going, in a public
    group, by a member first seen there an hour before the file and not banned, unless it says; in a private
    group, one whose history for new members it does not hold visible, of a file written a week after the
    device first ran with the condition of a private group.
    """
    case = {"name": name, "why": why, "alone": True, "asks": "whole", "own": False, "signature": True,
            "hash": True, "age": 3600, "private": False, "deleted": False, "restored": False, "end_left": None,
            "takes": True, "serving": None, "whole_sent": 0, "group": "public", "seen_before": 3600,
            "banned": False, "visible": False, "rule_before": 7 * DAY_SECONDS, "want": want}
    case.update(inputs)
    return case


HOLDER_SERVE_VECTORS = [
    serve_case("holder-serve-whole", "everything holds: the BEGIN, then the chunks", "whole"),
    serve_case("holder-serve-to-the-group", "a 02 54 that came to the whole group is answered by nobody", None,
               alone=False),
    serve_case("holder-serve-own-file", "its own file: answered as a 01 14 is", "author", own=True),
    serve_case("holder-serve-own-file-to-the-group", "not by its author either, when it came to the whole group",
               None, own=True, alone=False),
    serve_case("holder-serve-no-signature", "a file whose signature it does not keep is not served", None,
               signature=False),
    serve_case("holder-serve-other-hash", "nor one whose bytes do not have the signed hash", None, hash=False),
    serve_case("holder-serve-a-day-old", "a file 24 hours old is past the day its author serves it", None,
               age=DAY_SECONDS),
    serve_case("holder-serve-almost-a-day", "a second less is within it", "whole", age=DAY_SECONDS - 1),
    serve_case("holder-serve-private", "a private file is never served", None, private=True),
    serve_case("holder-serve-deleted", "nor one deleted here", None, deleted=True),
    serve_case("holder-serve-restored", "nor one a backup restored", None, restored=True),
    serve_case("holder-serve-ending", "nor one whose row ends by auto-delete in 60 s or less", None, end_left=60),
    serve_case("holder-serve-ended", "nor one whose row has ended", None, end_left=-1),
    serve_case("holder-serve-ends-later", "a row with more than 60 s left goes", "whole", end_left=61),
    serve_case("holder-serve-setting", "a network where its person takes no file by itself sends none", None,
               takes=False),
    serve_case("holder-serve-busy", "one member's file at a time", None, serving="other"),
    serve_case("holder-serve-second-whole", "the whole file to one member twice a day", "whole", whole_sent=1),
    serve_case("holder-serve-third-whole", "not a third time", None, whole_sent=2),
    serve_case("holder-serve-chunks", "the chunks a member misses of a file it was sent whole", "chunks",
               asks="chunks", whole_sent=1),
    serve_case("holder-serve-chunks-first", "no chunks of a file the member was not sent whole", None,
               asks="chunks"),
    serve_case("holder-serve-chunks-join", "chunks asked while the file goes to that member join its serve",
               "joins", asks="chunks", serving="this", whole_sent=1),
    serve_case("holder-serve-private-group", "in a private group, to a member it first saw there before the file",
               "whole", group="private"),
    serve_case("holder-serve-private-group-seen-at", "not to one first seen in the second of the file's time", None,
               group="private", seen_before=0),
    serve_case("holder-serve-private-group-late", "nor to one first seen after it", None, group="private",
               seen_before=-1),
    serve_case("holder-serve-private-group-unseen", "nor to one it never saw there, or whose first sight it "
               "forgot at a removal or a ban", None, group="private", seen_before=None),
    serve_case("holder-serve-private-group-banned", "nor to a member it holds banned", None, group="private",
               banned=True),
    serve_case("holder-serve-private-group-pre-rule", "a file written before it first ran with that condition goes "
               "as before, to a member it never saw too", "whole", group="private", seen_before=None,
               rule_before=-60),
    serve_case("holder-serve-private-group-rule-at", "and so does one written in the second it first ran with it",
               "whole", group="private", seen_before=None, rule_before=0),
    serve_case("holder-serve-private-group-visible", "a group whose history for new members it holds visible is "
               "served as a public one", "whole", group="private", visible=True, seen_before=None),
    serve_case("holder-serve-public-group-unseen", "in a public group its first sight counts for nothing",
               "whole", seen_before=None),
    serve_case("holder-serve-own-private-seen", "its own file in a private group, to a member it first saw there "
               "before it, as a 01 14 is", "author", group="private", own=True),
    serve_case("holder-serve-own-private-unseen", "not to one it never saw there", None, group="private", own=True,
               seen_before=None),
    serve_case("holder-serve-own-private-seen-at", "nor to one first seen in the second of the file's time", None,
               group="private", own=True, seen_before=0),
    serve_case("holder-serve-own-private-banned", "nor to a member it holds banned", None, group="private",
               own=True, banned=True),
    serve_case("holder-serve-own-private-pre-rule", "its own file written before it first ran with that condition "
               "goes as before", "author", group="private", own=True, seen_before=None, rule_before=-60),
    serve_case("holder-serve-own-private-visible", "and in a group it holds visible as in a public one", "author",
               group="private", own=True, visible=True, seen_before=None),
]

# The long catch-up of docs/NETWORK.md C6, each case with what must come of it, written by hand.
HOUR, MINUTE = 3600, 60


def read_case(name, why, want, packet):
    return {"name": name, "why": why, "now": CATCH_UP_NOW, "packet": packet, "want": want}


def parts_case(name, why, want, form, last_serve=None, last_long_part=None):
    return {"name": name, "why": why, "form": form, "last_serve": last_serve, "last_long_part": last_long_part,
            "want": want}


def row(name, ago, kind="text", **flags):
    """A row of the server `ago` seconds before CATCH_UP_NOW: a first-hand text it can send signed, unless it says."""
    out = {"name": name, "ts": CATCH_UP_NOW - ago, "kind": kind, "signed": True, "private": False, "edited": False,
           "first_hand": True, "ends": False, "asker": False, "bytes": 200 if kind == "text" else 0}
    out.update(flags)
    return out


def long_case(name, why, want, rows, since_ago=DAY_SECONDS, first_seen_ago=2 * DAY_SECONDS):
    """A long part of a member first seen two days ago, from a day back, unless it says."""
    return {"name": name, "why": why, "now": CATCH_UP_NOW, "since": CATCH_UP_NOW - since_ago,
            "first_seen": None if first_seen_ago is None else CATCH_UP_NOW - first_seen_ago, "rows": rows,
            "want": want}


def since_case(name, why, want, rows):
    return {"name": name, "why": why, "now": CATCH_UP_NOW, "rows": rows, "want": want}


def start_case(name, why, want, last_catch_up, since, sinces_run):
    return {"name": name, "why": why, "last_catch_up": last_catch_up, "since": since, "sinces_run": sinces_run,
            "want": want}


def member(name, online=True, known=True):
    return {"name": name, "online": online, "known": known}


def ask_case(name, why, want, members, answers):
    return {"name": name, "why": why, "members": members, "answers": answers, "want": want}


def take_case(name, why, want, kind, proved, age):
    return {"name": name, "why": why, "kind": kind, "proved": proved, "age": age, "want": want}


SIX = [member(f"m{i}") for i in range(1, 7)]
CATCH_UP_READ_VECTORS = [
    read_case("catchup-read-plain", "the request every client sends: the 130 minutes", "plain",
              MAGIC + bytes([0x01, 0x01])),
    read_case("catchup-read-long", "16 bytes: the long form, from since", "long since now - 10800",
              long_request_packet(CATCH_UP_NOW - 3 * HOUR)),
    read_case("catchup-read-15", "a byte short of the long form: the plain one, as old servers read it", "plain",
              long_request_packet(CATCH_UP_NOW - 3 * HOUR)[:15]),
    read_case("catchup-read-17", "a byte more: the plain one too", "plain",
              long_request_packet(CATCH_UP_NOW - 3 * HOUR) + b"\x00"),
    read_case("catchup-read-short", "under 8 bytes is no request", "none", MAGIC + bytes([0x01])),
    read_case("catchup-read-future", "a since after the server's time asks for nothing older: the plain form",
              "plain", long_request_packet(CATCH_UP_NOW + 1)),
    read_case("catchup-read-now", "a since of now is the long form, with nothing in its long part",
              "long since now - 0", long_request_packet(CATCH_UP_NOW)),
    read_case("catchup-read-a-day", "a day back stands", "long since now - 86400",
              long_request_packet(CATCH_UP_NOW - DAY_SECONDS)),
    read_case("catchup-read-past-a-day", "more than a day back counts as a day back", "long since now - 86400",
              long_request_packet(CATCH_UP_NOW - 30 * HOUR)),
    read_case("catchup-read-top-bit", "since is unsigned: a top bit set is far ahead, not before 1970", "plain",
              long_request_packet(2 ** 63 + 5)),
]
CATCH_UP_PARTS_VECTORS = [
    parts_case("catchup-parts-plain", "a plain request: the 130 minutes, as today", "recent", "plain"),
    parts_case("catchup-parts-plain-within-20-s", "within 20 s of the last serve to that member: nothing, as today",
               "none", "plain", last_serve=19),
    parts_case("catchup-parts-plain-after-20-s", "20 s after the last serve the next one goes", "recent", "plain",
               last_serve=20),
    parts_case("catchup-parts-long", "the long form: the 130 minutes, then the long part", "recent, long", "long"),
    parts_case("catchup-parts-long-within-20-s",
               "right after the serve a member gets when it comes back: the long part alone", "long", "long",
               last_serve=5),
    parts_case("catchup-parts-long-again", "a second long part to a member within 30 minutes does not go",
               "recent", "long", last_long_part=30 * MINUTE - 1),
    parts_case("catchup-parts-long-after-30-min", "30 minutes after the last long part the next one goes",
               "recent, long", "long", last_long_part=30 * MINUTE),
    parts_case("catchup-parts-long-within-both", "within both: nothing", "none", "long", last_serve=3,
               last_long_part=10 * MINUTE),
    parts_case("catchup-parts-clock-back", "a last serve ahead of the clock, as after the clock was put back, "
               "holds nothing back", "recent, long", "long", last_serve=-30, last_long_part=-30),
]
CATCH_UP_SERVE_VECTORS = [
    long_case("catchup-serve-newest-first", "newest first, whatever order they were stored in", "t1, t3, t2",
              [row("t1", 3 * HOUR), row("t2", 5 * HOUR), row("t3", 4 * HOUR)]),
    long_case("catchup-serve-130-minutes", "a row 130 minutes old is of the long part, a second younger of the "
              "130 minutes, which the serve sent before it", "t1",
              [row("t1", 130 * MINUTE), row("t2", 130 * MINUTE - 1)]),
    long_case("catchup-serve-since", "after since only: a row at since does not go", "t2",
              [row("t1", 10 * HOUR), row("t2", 10 * HOUR - 1)], since_ago=10 * HOUR),
    long_case("catchup-serve-unsigned", "only a text it can send with its 02 02", "t1",
              [row("t1", 3 * HOUR), row("t2", 4 * HOUR, signed=False)]),
    long_case("catchup-serve-private", "never a private row", "t1",
              [row("t1", 3 * HOUR), row("t2", 4 * HOUR, private=True)]),
    long_case("catchup-serve-edited", "never an edited one", "t1",
              [row("t1", 3 * HOUR), row("t2", 4 * HOUR, edited=True)]),
    long_case("catchup-serve-second-hand", "nor a second-hand one, as in every serve: a member serves what it got "
              "first-hand", "t1", [row("t1", 3 * HOUR), row("t2", 4 * HOUR, first_hand=False)]),
    long_case("catchup-serve-ending", "nor one that ends by auto-delete in 60 s or less, as in every serve", "t1",
              [row("t1", 3 * HOUR), row("t2", 4 * HOUR, ends=True)]),
    long_case("catchup-serve-askers-own", "nor the asker's own, as in every serve: a client drops a row that names "
              "it as the author", "t1", [row("t1", 3 * HOUR), row("t2", 4 * HOUR, asker=True)]),
    long_case("catchup-serve-before-seen", "only rows written after the server first saw the asker", "t1",
              [row("t1", 5 * HOUR), row("t2", 6 * HOUR), row("t3", 7 * HOUR)], first_seen_ago=6 * HOUR),
    long_case("catchup-serve-never-seen", "a member it never saw gets the 130 minutes alone", "none",
              [row("t1", 3 * HOUR)], first_seen_ago=None),
    long_case("catchup-serve-files", "a file goes as its signed record, offered to the cap of the serve", "t1 | f1",
              [row("f1", 3 * HOUR, kind="file"), row("f2", 4 * HOUR, kind="file", signed=False), row("t1", 5 * HOUR)]),
    long_case("catchup-serve-500-rows", "at most 500 texts; the files after them keep their own cap",
              "500 texts, r001 to r500 | f1",
              [row(f"r{i:03}", 3 * HOUR + i) for i in range(1, 502)] + [row("f1", 4 * HOUR, kind="file")]),
    long_case("catchup-serve-512-kib", "at most 512 KiB of 01 02 and 02 02: a text that would pass it ends the "
              "texts, though an older one that would fit comes after it", "374 texts, r001 to r374",
              [row(f"r{i:03}", 3 * HOUR + i, bytes=1_400) for i in range(1, 375)]
              + [row("r375", 3 * HOUR + 375, bytes=1_000), row("r376", 3 * HOUR + 376, bytes=100)]),
    long_case("catchup-serve-512-kib-exactly", "512 KiB exactly fit", "374 texts, r001 to r374",
              [row(f"r{i:03}", 3 * HOUR + i, bytes=1_400) for i in range(1, 374)]
              + [row("r374", 3 * HOUR + 374, bytes=LONG_BYTES - 373 * 1_400), row("r375", 3 * HOUR + 375, bytes=1)]),
]
CATCH_UP_SINCE_VECTORS = [
    since_case("catchup-since-no-rows", "nothing here: no long form", "none", []),
    since_case("catchup-since-130-minutes", "a newest row 130 minutes old is no absence", "none",
               [row("t1", 130 * MINUTE)]),
    since_case("catchup-since-away", "a second older: since is that row less 5 minutes", "since now - 8101",
               [row("t1", 130 * MINUTE + 1), row("t2", 5 * HOUR)]),
    since_case("catchup-since-a-day", "never more than a day back", "since now - 86400", [row("t1", 30 * HOUR)]),
    since_case("catchup-since-system", "a system line is no newest row", "since now - 18300",
               [row("s1", 10 * MINUTE, kind="system"), row("t1", 5 * HOUR)]),
    since_case("catchup-since-private", "nor a private text; a file is one", "since now - 18300",
               [row("t1", 10 * MINUTE, private=True), row("f1", 5 * HOUR, kind="file")]),
]
CATCH_UP_START_VECTORS = [
    start_case("catchup-start-first", "the first of a run", "yes", None, 100, []),
    start_case("catchup-start-within-30-min", "once in 30 minutes for a group", "no", 30 * MINUTE - 1, 200, [100]),
    start_case("catchup-start-after-30-min", "30 minutes on, for a new since", "yes", 30 * MINUTE, 200, [100]),
    start_case("catchup-start-same-since", "a group nobody wrote in keeps its since: once a run", "no", 2 * HOUR, 100,
               [100]),
]
CATCH_UP_ASK_VECTORS = [
    ask_case("catchup-ask-first-pair", "two at a time; a row older than 130 minutes from one of them ends it",
             "m1 m2, answered", SIX[:4], {"m2": 30}),
    ask_case("catchup-ask-next-pair", "60 s with no such row: the next two", "m1 m2 | m3 m4, answered", SIX[:4],
             {"m3": 10}),
    ask_case("catchup-ask-at-60-s", "a row in the 60th second still counts", "m1 m2, answered", SIX[:4],
             {"m1": 60}),
    ask_case("catchup-ask-late-row", "a row from one asked before, after its 60 s, ends it at the next look",
             "m1 m2 | m3 m4, answered", SIX[:4], {"m1": 70}),
    ask_case("catchup-ask-three-pairs", "at most three pairs", "m1 m2 | m3 m4 | m5 m6, three pairs",
             SIX + [member("m7"), member("m8")], {}),
    ask_case("catchup-ask-known-online", "only members online whose key it knows; when they run out, it ends",
             "m3 m4 | m5, no one left",
             [member("m1", known=False), member("m2", online=False), member("m3"), member("m4"), member("m5")], {}),
    ask_case("catchup-ask-nobody", "no member online with a known key: no long form", "no one left",
             [member("m1", known=False), member("m2", known=False)], {}),
]
CATCH_UP_TAKE_VECTORS = [
    take_case("catchup-take-fresh", "130 minutes old or younger: taken, and it notifies as each client does",
              "take", "text", False, 130 * MINUTE),
    take_case("catchup-take-200-minutes", "a row of version 1 up to 200 minutes, never notifying past 130",
              "take, silent", "text", False, 200 * MINUTE),
    take_case("catchup-take-201-minutes", "and no older", "drop", "text", False, 200 * MINUTE + 1),
    take_case("catchup-take-proved", "a 01 02 whose 02 02 verified: back to a day and 5 minutes", "take, silent",
              "text", True, 200 * MINUTE + 1),
    take_case("catchup-take-proved-day", "a day and 5 minutes stands", "take, silent", "text", True,
              DAY_SECONDS + 5 * MINUTE),
    take_case("catchup-take-proved-past", "a second more does not", "drop", "text", True, DAY_SECONDS + 5 * MINUTE + 1),
    take_case("catchup-take-record-proved", "a record that verifies: the same", "take, silent", "record", True,
              23 * HOUR),
    take_case("catchup-take-record-unproved", "a record unsigned, or that does not verify: 200 minutes", "drop",
              "record", False, 200 * MINUTE + 1),
    take_case("catchup-take-ahead", "5 minutes ahead of the clock stands", "take", "record", True, -5 * MINUTE),
    take_case("catchup-take-further-ahead", "a second further does not, signed or not", "drop", "text", True,
              -5 * MINUTE - 1),
]


def private_row(name, ago, kind="text", **flags):
    """A row of a private group's server: that of `row`, neither deleted nor kept out of the history, unless it says."""
    out = row(name, ago, kind)
    out.update({"deleted": False, "kept_out": False})
    out.update(flags)
    return out


def private_start_case(name, why, want, last_catch_up, since=100, sinces_run=(100,)):
    """A since and the sinces of the run that hold a public group's catch-up back (catchup-start-same-since)."""
    return {"name": name, "why": why, "last_catch_up": last_catch_up, "since": since,
            "sinces_run": list(sinces_run), "want": want}


def private_serve_case(name, why, want, rows, since_ago=DAY_SECONDS, first_seen_ago=2 * DAY_SECONDS,
                       packet=None, privacy="private", banned=False, last_serve=None):
    """A serve in a private group to the long form from a day back, of a member first seen two days ago."""
    return {"name": name, "why": why, "now": CATCH_UP_NOW,
            "packet": long_request_packet(CATCH_UP_NOW - since_ago) if packet is None else packet,
            "privacy": privacy, "first_seen": None if first_seen_ago is None else CATCH_UP_NOW - first_seen_ago,
            "banned": banned, "last_serve": last_serve, "rows": rows, "want": want}


def sight_case(name, why, want, events):
    return {"name": name, "why": why, "events": events, "want": want}


def private_take_case(name, why, want, kind="text", proved=True, asked=True, waited=10, ago=3 * HOUR,
                      since_ago=DAY_SECONDS):
    """A row 3 hours old from a member asked from a day back, 10 s after its request, unless it says."""
    return {"name": name, "why": why, "now": CATCH_UP_NOW, "since": CATCH_UP_NOW - since_ago, "kind": kind,
            "proved": proved, "asked": asked, "waited": waited, "ts": CATCH_UP_NOW - ago, "want": want}


def answer_case(name, why, want, private, age):
    return {"name": name, "why": why, "private": private, "age": age, "want": want}


PRIVATE_SINCE_VECTORS = [
    since_case("private-since-no-rows", "nothing here: no long form", "none", []),
    since_case("private-since-60-s", "a newest row 60 s old is no absence: toxcore still sends to a member it heard "
               "from 58 s ago", "none", [row("t1", 60)]),
    since_case("private-since-61-s", "a second older: since is that row less 5 minutes", "since now - 361",
               [row("t1", 61), row("t2", 5 * HOUR)]),
    since_case("private-since-130-minutes", "the 130 minutes are no bound here", "since now - 8100",
               [row("t1", 130 * MINUTE)]),
    since_case("private-since-a-day", "never more than a day back", "since now - 86400", [row("t1", 30 * HOUR)]),
    since_case("private-since-system", "a system line is no newest row", "since now - 18300",
               [row("s1", 30, kind="system"), row("t1", 5 * HOUR)]),
    since_case("private-since-private", "nor a private text; a file is one", "since now - 18300",
               [row("t1", 30, private=True), row("f1", 5 * HOUR, kind="file")]),
]
PRIVATE_START_VECTORS = [
    private_start_case("private-start-first", "the first of a run", "yes", None, sinces_run=()),
    private_start_case("private-start-within-30-min", "once in 30 minutes for a group", "no", 30 * MINUTE - 1),
    private_start_case("private-start-after-30-min", "30 minutes on", "yes", 30 * MINUTE, since=200),
    private_start_case("private-start-same-since", "the same since again, as for a member away again from a group "
                       "nobody wrote in: once a run for one since does not hold here", "yes", 2 * HOUR),
    private_start_case("private-start-clock-back", "a last start ahead of the clock holds nothing back", "yes", -30),
]
PRIVATE_SERVE_VECTORS = [
    private_serve_case("private-serve-newest-first", "newest first, whatever order they were stored in",
                       "t1, t3, t2", [private_row("t1", 3 * HOUR), private_row("t2", 5 * HOUR),
                                      private_row("t3", 4 * HOUR)]),
    private_serve_case("private-serve-up-to-now", "the last 130 minutes too, up to now: no serve of them comes "
                       "before it", "t1, t2, t3", [private_row("t1", 10), private_row("t2", 130 * MINUTE - 1),
                                                   private_row("t3", 3 * HOUR)]),
    private_serve_case("private-serve-since", "after since only: a row at since does not go", "t2",
                       [private_row("t1", 10 * HOUR), private_row("t2", 10 * HOUR - 1)], since_ago=10 * HOUR),
    private_serve_case("private-serve-plain", "the 8 bytes get nothing here: Android sends them to wake a "
                       "connection", "none", [private_row("t1", 3 * HOUR)], packet=MAGIC + bytes([0x01, 0x01])),
    private_serve_case("private-serve-15", "a byte short of the long form is the plain one: nothing", "none",
                       [private_row("t1", 3 * HOUR)], packet=long_request_packet(CATCH_UP_NOW - DAY_SECONDS)[:15]),
    private_serve_case("private-serve-future", "a since after its time is the plain form: nothing", "none",
                       [private_row("t1", 3 * HOUR)], packet=long_request_packet(CATCH_UP_NOW + 1)),
    private_serve_case("private-serve-past-a-day", "more than a day back counts as a day back", "t1",
                       [private_row("t1", 23 * HOUR), private_row("t2", DAY_SECONDS)],
                       packet=long_request_packet(CATCH_UP_NOW - 30 * HOUR)),
    private_serve_case("private-serve-unknown-privacy", "a privacy it cannot read is not private: nothing", "none",
                       [private_row("t1", 3 * HOUR)], privacy="unknown"),
    private_serve_case("private-serve-unsigned", "only a text it can send with its 02 02", "t1",
                       [private_row("t1", 3 * HOUR), private_row("t2", 4 * HOUR, signed=False)]),
    private_serve_case("private-serve-private", "never a private row", "t1",
                       [private_row("t1", 3 * HOUR), private_row("t2", 4 * HOUR, private=True)]),
    private_serve_case("private-serve-deleted", "never one deleted", "t1",
                       [private_row("t1", 3 * HOUR), private_row("t2", 4 * HOUR, deleted=True)]),
    private_serve_case("private-serve-edited", "never an edited one", "t1",
                       [private_row("t1", 3 * HOUR), private_row("t2", 4 * HOUR, edited=True)]),
    private_serve_case("private-serve-second-hand", "nor a second-hand one: a member serves what it got first-hand",
                       "t1", [private_row("t1", 3 * HOUR), private_row("t2", 4 * HOUR, first_hand=False)]),
    private_serve_case("private-serve-ending", "nor one that ends by auto-delete in 60 s or less", "t1",
                       [private_row("t1", 3 * HOUR), private_row("t2", 4 * HOUR, ends=True)]),
    private_serve_case("private-serve-askers-own", "nor the asker's own", "t1",
                       [private_row("t1", 3 * HOUR), private_row("t2", 4 * HOUR, asker=True)]),
    private_serve_case("private-serve-kept-out", "nor one that the moderation keeps out of the history", "t1",
                       [private_row("t1", 3 * HOUR), private_row("t2", 4 * HOUR, kept_out=True)]),
    private_serve_case("private-serve-files", "a file as its signed record alone, in its place, never as its 01 03 "
                       "(28 Dec 2026)", "t1 | f1",
                       [private_row("f1", 3 * HOUR, kind="file"), private_row("t1", 5 * HOUR)]),
    private_serve_case("private-record-serve-recent", "one of the last 130 minutes too: no serve of them comes "
                       "before it", "t1 | f1",
                       [private_row("f1", 10 * MINUTE, kind="file"), private_row("t1", 3 * HOUR)]),
    private_serve_case("private-record-serve-unsigned", "only a file whose record goes signed", "t1 | f2",
                       [private_row("f1", 3 * HOUR, kind="file", signed=False),
                        private_row("f2", 4 * HOUR, kind="file"), private_row("t1", 5 * HOUR)]),
    private_serve_case("private-record-serve-before-seen", "only a file written after the server first saw the asker",
                       "t1 | f1", [private_row("t1", 4 * HOUR), private_row("f1", 5 * HOUR, kind="file"),
                                   private_row("f2", 7 * HOUR, kind="file")], first_seen_ago=6 * HOUR),
    private_serve_case("private-record-serve-kept-out", "nor a file that the moderation keeps out of the history",
                       "t1 | f2", [private_row("f1", 3 * HOUR, kind="file", kept_out=True),
                                   private_row("f2", 4 * HOUR, kind="file"), private_row("t1", 5 * HOUR)]),
    private_serve_case("private-record-serve-askers-own", "nor a file of the asker's own", "t1",
                       [private_row("f1", 3 * HOUR, kind="file", asker=True), private_row("t1", 5 * HOUR)]),
    private_serve_case("private-record-serve-ending", "nor one whose row ends by auto-delete in 60 s or less", "t1",
                       [private_row("f1", 3 * HOUR, kind="file", ends=True), private_row("t1", 5 * HOUR)]),
    private_serve_case("private-record-serve-after-texts", "its files go on after its texts stop",
                       "500 texts, r001 to r500 | f1",
                       [private_row(f"r{i:03}", 3 * HOUR + i) for i in range(1, 502)]
                       + [private_row("f1", 4 * HOUR, kind="file")]),
    private_serve_case("private-serve-before-seen", "only rows written after the server first saw the asker", "t1",
                       [private_row("t1", 5 * HOUR), private_row("t2", 6 * HOUR), private_row("t3", 7 * HOUR)],
                       first_seen_ago=6 * HOUR),
    private_serve_case("private-serve-never-seen", "nothing to a member it never saw, or whose sight it forgot",
                       "none", [private_row("t1", 3 * HOUR)], first_seen_ago=None),
    private_serve_case("private-serve-banned", "nothing to a key it holds banned", "none",
                       [private_row("t1", 3 * HOUR)], banned=True),
    private_serve_case("private-serve-again", "one serve to a member in 30 minutes", "none",
                       [private_row("t1", 3 * HOUR)], last_serve=30 * MINUTE - 1),
    private_serve_case("private-serve-after-30-min", "30 minutes on the next one goes", "t1",
                       [private_row("t1", 3 * HOUR)], last_serve=30 * MINUTE),
    private_serve_case("private-serve-clock-back", "a last serve ahead of the clock holds nothing back", "t1",
                       [private_row("t1", 3 * HOUR)], last_serve=-30),
    private_serve_case("private-serve-500-rows", "at most 500 texts", "500 texts, r001 to r500",
                       [private_row(f"r{i:03}", 3 * HOUR + i) for i in range(1, 502)]),
    private_serve_case("private-serve-512-kib", "at most 512 KiB of 01 02 and 02 02: a text that would pass it ends "
                       "the texts, though an older one that would fit comes after it", "374 texts, r001 to r374",
                       [private_row(f"r{i:03}", 3 * HOUR + i, bytes=1_400) for i in range(1, 375)]
                       + [private_row("r375", 3 * HOUR + 375, bytes=1_000),
                          private_row("r376", 3 * HOUR + 376, bytes=100)]),
]
PRIVATE_SIGHT_VECTORS = [
    sight_case("private-sight-first", "the first time it saw the key online", "seen now - 172800",
               [("seen", 2 * DAY_SECONDS), ("seen", HOUR)]),
    sight_case("private-sight-quit", "a quit forgets nothing: toxcore sends the same exit at a reconnect",
               "seen now - 172800", [("seen", 2 * DAY_SECONDS), ("quit", DAY_SECONDS), ("seen", DAY_SECONDS - 60)]),
    sight_case("private-sight-kick", "a kick naming the key forgets it: the next sight is the first",
               "seen now - 86340", [("seen", 2 * DAY_SECONDS), ("kick", DAY_SECONDS), ("seen", DAY_SECONDS - 60)]),
    sight_case("private-sight-removed", "so does a removal by this device, which toxcore reports by no event",
               "seen now - 86340",
               [("seen", 2 * DAY_SECONDS), ("removed", DAY_SECONDS), ("seen", DAY_SECONDS - 60)]),
    sight_case("private-sight-ban", "and a ban that comes to hold; an unban gives nothing back", "seen now - 86280",
               [("seen", 2 * DAY_SECONDS), ("ban", DAY_SECONDS), ("unban", DAY_SECONDS - 60),
                ("seen", DAY_SECONDS - 120)]),
    sight_case("private-sight-banned-since", "a ban learned later, from a manager at a join, forgets it too",
               "none", [("seen", 2 * DAY_SECONDS), ("ban", DAY_SECONDS)]),
    sight_case("private-sight-never", "a key it never saw online", "none", []),
]
PRIVATE_TAKE_VECTORS = [
    private_take_case("private-take-asked", "a 01 02 with its 02 02 verified, from a member asked, 10 s on",
                      "take, silent"),
    private_take_case("private-take-fresh", "one of the last 130 minutes notifies, as each client does", "take",
                      ago=10 * MINUTE),
    private_take_case("private-take-at-60-s", "the 60th second with no row from it still counts", "take, silent",
                      waited=60),
    private_take_case("private-take-after-60-s", "a second more: the catch-up is closed for that member", "drop",
                      waited=61),
    private_take_case("private-take-unproved", "a 01 02 whose 02 02 did not verify", "drop", proved=False),
    private_take_case("private-take-not-asked", "from a member it did not ask", "drop", asked=False),
    private_take_case("private-take-file", "no file: a 01 03", "drop", kind="file"),
    private_take_case("private-take-record", "a record 02 53 signed and verified, as a 01 02 with its 02 02 "
                      "(28 Dec 2026)", "take, silent", kind="record"),
    private_take_case("private-record-take-fresh", "one of the last 130 minutes notifies", "take", kind="record",
                      ago=10 * MINUTE),
    private_take_case("private-record-take-unproved", "a record unsigned, one that does not verify, or one of an "
                      "author whose key it does not know", "drop", kind="record", proved=False),
    private_take_case("private-record-take-not-asked", "a record from a member it did not ask", "drop",
                      kind="record", asked=False),
    private_take_case("private-record-take-after-60-s", "nor once the catch-up is closed for that member", "drop",
                      kind="record", waited=61),
    private_take_case("private-record-take-before-since", "nor one whose signed time is before since", "drop",
                      kind="record", ago=DAY_SECONDS + 1),
    private_take_case("private-take-at-since", "from since on: a row at since stands", "take, silent",
                      ago=DAY_SECONDS),
    private_take_case("private-take-before-since", "a second before since does not", "drop", ago=DAY_SECONDS + 1),
    private_take_case("private-take-ahead", "5 minutes ahead of the clock stands", "take", ago=-5 * MINUTE),
    private_take_case("private-take-further-ahead", "a second further does not", "drop", ago=-5 * MINUTE - 1),
]
PRIVATE_ANSWER_VECTORS = [
    answer_case("private-answer-fresh", "in a private group the first row taken from a member asked ends it, "
                "whatever its age", "yes", True, 10 * MINUTE),
    answer_case("private-answer-old", "an old one too", "yes", True, 3 * HOUR),
    answer_case("private-answer-public-fresh", "in a public group a row of the 130 minutes does not (C6 rule 35)",
                "no", False, 10 * MINUTE),
]


def compact(names):
    """The names of a long part as section 9 writes them: all of them, or how many from the first to the last."""
    return ", ".join(names) if len(names) <= 6 else f"{len(names)} texts, {names[0]} to {names[-1]}"


def catch_up_cases():
    """The cases of the long catch-up, each with what the reference makes of it, as section 9 writes it."""
    out = []
    for v in CATCH_UP_READ_VECTORS:
        got = read_history_request(v["packet"], v["now"])
        out.append((v, f"long since now - {v['now'] - got[1]}" if isinstance(got, tuple) else said(got)))
    out += [(v, said(serve_parts(v["form"], v["last_serve"], v["last_long_part"])))
            for v in CATCH_UP_PARTS_VECTORS]
    for v in CATCH_UP_SERVE_VECTORS:
        texts, files = long_part(v["rows"], v["since"], v["now"], v["first_seen"])
        out.append((v, " | ".join(part for part in (compact(texts), ", ".join(files)) if part) or "none"))
    for v in CATCH_UP_SINCE_VECTORS:
        since = catch_up_since(v["rows"], v["now"])
        out.append((v, "none" if since is None else f"since now - {v['now'] - since}"))
    out += [(v, "yes" if may_catch_up(v["last_catch_up"], v["since"], v["sinces_run"]) else "no")
            for v in CATCH_UP_START_VECTORS]
    for v in CATCH_UP_ASK_VECTORS:
        pairs, end = catch_up_asks(v["members"], v["answers"])
        out.append((v, ", ".join(part for part in (" | ".join(" ".join(p) for p in pairs), end) if part)))
    out += [(v, takes_row(v["proved"], v["age"])) for v in CATCH_UP_TAKE_VECTORS]
    return out


def private_catch_up_cases():
    """The cases of the long catch-up of a private group (rule 74), each with what the reference makes of it."""
    out = []
    for v in PRIVATE_SINCE_VECTORS:
        since = private_since(v["rows"], v["now"])
        out.append((v, "none" if since is None else f"since now - {v['now'] - since}"))
    out += [(v, "yes" if may_private_catch_up(v["last_catch_up"]) else "no") for v in PRIVATE_START_VECTORS]
    for v in PRIVATE_SERVE_VECTORS:
        texts, files = private_serve(v)
        out.append((v, " | ".join(part for part in (compact(texts), ", ".join(files)) if part) or "none"))
    for v in PRIVATE_SIGHT_VECTORS:
        sight = first_sight(v["events"])
        out.append((v, "none" if sight is None else f"seen now - {CATCH_UP_NOW - sight}"))
    out += [(v, private_takes(v)) for v in PRIVATE_TAKE_VECTORS]
    out += [(v, "yes" if answers_catch_up(v["private"], v["age"]) else "no") for v in PRIVATE_ANSWER_VECTORS]
    return out


# Frozen expected digests. If a change to the pre-image is ever intended, these MUST be regenerated
# in the same commit that changes the format, and the design document's version bumped with them.
EXPECTED = {
    "ascii-basic": "33599061b75b2c487120a845450367ee880c931d6c00095960f8c3828f3457ed",
    "empty-text": "d008aea0521ebdc8ac4488263746b0c63c7819b37aa966edcdf89ff7121b711f",
    "utf8-multibyte": "752e856237a501d9bb3c278d97b445b2d428375f54edf0692ffbb80818dafd49",
    "ts-above-32-bit": "b16b06ed10ce4bec25661e486350f2b8b4018014b9ddcb8cbcc35ca51779507d",
    "ts-max-u64": "e867afdab7e3f201da8b48259530733400dce9caf5d1306e22af0989e69db055",
    "zero-author-key": "0c0a9029409cf4a617254a0f5bc2fa78119ca3f4766ce77f377ade1f38defa99",
    "announce-basic": "70b75055b020a79fbc70fe27fb7d48adebf585dcf6fd79f9a1f58d195d11a88b",
    "announce-zero-ts": "b25c730609d8e16646630ff6f8dff11046dfaa4d8f617bda18c948fa843de278",
    "live-signature-basic": "1e914b038a3e3ab389dc9b02d582b7b78519a70d59ce0b91d55bfdc52bcf5bf2",
    "live-signature-ts-32-bit": "577243e4e7081b14dc423a6f6922ab1dea368a94e3f4eec2be519adb03c6e9ae",
    "file-photo-with-tail": "2ccf2f74d149e32fe479d5491ae5d5fe71e8d64e8e8d6b4cd1536e5f077b1275",
    "file-one-packet-no-tail": "889f115a48fd5f7e6f8c6dd8313d2b8f1ba96a628c73e1e86fa732167b52f489",
    "file-utf8-name": "55f548b8fe3804a58dc7500d6148488340a5c489969cea90ced40118713995da",
    "file-name-255-bytes": "39d69817e2fbb942c298fafa2ade8ee9c384ce6149047d58b64b53622b70f9ad",
    "file-size-above-32-bit": "067e6ea66cbbf895a3d349091ba0f81fe8d63585543f1603156f347daac6aaa7",
    "file-ts-above-32-bit": "435d24448f7473961344e8239b8f36d3122b76353a63bcf42024461721af0655",
    "file-zero-everything": "05cf0aa17e1c539f04945531728c0366bbfeeedc64d72aa6b9b811d56fb5da15",
    "file-signature-basic": "b48099cd78ce2d0cc0abeee3c02ea2f5cfa643ce98f1b2555be491b3ec580594",
    "file-record-signed": "3d6b5e18c6d2ef01ea825babc5a8139827baa74745d077c574afedffd91cdff8",
    "file-record-unsigned": "9b5497664388cc3961b8a62d5cadf770bd9cea4a46714a80b4124260ed7d6b57",
    "file-record-withheld": "0829d97cce80df41e5410da5f21e135b7471eeb261232ab6d16e1e70702a4b41",
    "holder-request-whole": "24e90545ebde9cc803d240fa56a60b737f551ce93721ecfd57f5172d2df279c7",
    "holder-request-chunks": "da30b83a99907c0b34baa95bfdbc68f3139eb9e08117f0f05acb68090d408310",
    "holder-request-256": "559eedaacd861cc0c5d60fc7b55489a0cee1ff5b1913493a331cd09081147722",
    "long-request-basic": "31e1517cf39353b6997eb7d11b41f8a0ac2001ccbc938ac9e34758e7f5a0cbf4",
    "long-request-since-above-32-bit": "c08cbc5e7ff66dd6f5670120ef6cafb8a6c8620b878555e60194fd77ff203f41",
}


def compute_all():
    out = {}
    for v in VECTORS:
        pre = histsync_preimage(v["group_id"], v["author_pub"], v["msg_id"], v["ts"], v["text"])
        assert len(pre) == len(HISTSYNC_DOMAIN) + 32 + 32 + 4 + 8 + 32, "pre-image length drifted"
        out[v["name"]] = (pre, hashlib.sha256(pre).hexdigest())
    for v in ANNOUNCE_VECTORS:
        pre = announce_preimage(v["tox_pub"], v["hsk_pub"], v["valid_from_ts"])
        assert len(pre) == len(ANNOUNCE_DOMAIN) + 32 + 32 + 8, "pre-image length drifted"
        out[v["name"]] = (pre, hashlib.sha256(pre).hexdigest())
    for v in FILE_VECTORS:
        pre = filesig_preimage(v["group_id"], v["author_pub"], v["file_id"], v["ts"], v["size"],
                               v["file_sha256"], v["file_name"], v["tail"])
        assert len(pre) == len(FILESIG_DOMAIN) + 3 * 32 + 8 + 8 + 3 * 32, "pre-image length drifted"
        out[v["name"]] = (pre, hashlib.sha256(pre).hexdigest())
    for v in PACKET_VECTORS:
        out[v["name"]] = (v["packet"], hashlib.sha256(v["packet"]).hexdigest())
    return out


PACKET_NAMES = {v["name"] for v in PACKET_VECTORS}


def cap_summary(records):
    """How many records of each kind a case comes to: tail, bare, withheld, none."""
    return " ".join(f"{word} {records.count(kind)}" for word, kind in
                    (("tail", "tail"), ("bare", "bare"), ("withheld", "withheld"), ("none", None)))


def said(outcome):
    """A case's outcome as section 9 writes it."""
    if outcome is None or outcome == []:
        return "none"
    if isinstance(outcome, list):
        return ", ".join(str(o) for o in outcome)
    return outcome


def rule_cases():
    """The cases of rules 6 and 7, each with what the reference makes of it."""
    return ([(v, read_holder_request(v["packet"], v["chunks"])) for v in HOLDER_READ_VECTORS]
            + [(v, sources_of(v)) for v in SOURCE_VECTORS]
            + [(v, holder_answer(v)) for v in HOLDER_SERVE_VECTORS])


def main():
    got = compute_all()
    caps = {v["name"]: records_of_serve(v["files"], v["session"]) for v in SERVE_CAP_VECTORS}
    rules = rule_cases()
    catch_up = catch_up_cases()
    private = private_catch_up_cases()
    if "--check" in sys.argv:
        bad = [n for n, (_, d) in got.items() if EXPECTED.get(n) != d]
        for n in bad:
            print(f"MISMATCH {n}\n  expected {EXPECTED.get(n)}\n  actual   {got[n][1]}")
        wrong = [v["name"] for v in SERVE_CAP_VECTORS if caps[v["name"]] != v["want"]]
        for n in wrong:
            print(f"MISMATCH {n}\n  the reference says {cap_summary(caps[n])}")
        astray = [(v["name"], came) for v, came in rules if came != v["want"]]
        for n, came in astray:
            print(f"MISMATCH {n}\n  the reference says {said(came)}")
        behind = [(v["name"], came) for v, came in catch_up if came != v["want"]]
        for n, came in behind:
            print(f"MISMATCH {n}\n  the reference says {came}")
        apart = [(v["name"], came) for v, came in private if came != v["want"]]
        for n, came in apart:
            print(f"MISMATCH {n}\n  the reference says {came}")
        print(f"\n{len(got) - len(bad)}/{len(got)} vectors match, "
              f"{len(caps) - len(wrong)}/{len(caps)} cases of the cap, "
              f"{len(rules) - len(astray)}/{len(rules)} cases of the sources and the holders, "
              f"{len(catch_up) - len(behind)}/{len(catch_up)} cases of the catch-up, "
              f"{len(private) - len(apart)}/{len(private)} cases of a private group's catch-up")
        return 1 if bad or wrong or astray or behind or apart else 0
    if "--json" in sys.argv:
        out = {n: {("packet_hex" if n in PACKET_NAMES else "preimage_hex"): p.hex(), "sha256": d}
               for n, (p, d) in got.items()}
        out["serve-cap"] = {"records_a_serve": RECORDS_A_SERVE, "tails_a_serve": TAILS_A_SERVE,
                            "cases": [{"name": v["name"], "session": v["session"], "files": v["files"],
                                       "records": caps[v["name"]]} for v in SERVE_CAP_VECTORS]}
        out["holder-read"] = [{"name": v["name"], "packet_hex": v["packet"].hex(), "chunks": v["chunks"],
                               "asks": came} for v, came in rules if v in HOLDER_READ_VECTORS]
        out["source"] = {"holders_kept": HOLDERS_KEPT,
                         "cases": [{k: v[k] for k in v if k not in ("why", "want")} | {"asked": came}
                                   for v, came in rules if v in SOURCE_VECTORS]}
        out["holder-serve"] = {"day_seconds": DAY_SECONDS, "whole_serves_a_day": WHOLE_SERVES_A_DAY,
                               "cases": [{k: v[k] for k in v if k not in ("why", "want")} | {"answer": came}
                                         for v, came in rules if v in HOLDER_SERVE_VECTORS]}
        out["catch-up"] = {
            "recent_seconds": RECENT_SECONDS, "taken_seconds": TAKEN_SECONDS,
            "proved_taken_seconds": PROVED_TAKEN_SECONDS, "ahead_seconds": AHEAD_SECONDS,
            "since_before_newest": SINCE_BEFORE_NEWEST, "day_seconds": DAY_SECONDS, "long_rows": LONG_ROWS,
            "long_bytes": LONG_BYTES, "long_part_gap_seconds": LONG_PART_GAP_SECONDS,
            "serve_gap_seconds": SERVE_GAP_SECONDS, "asked_at_once": ASKED_AT_ONCE,
            "ask_wait_seconds": ASK_WAIT_SECONDS, "asked_pairs": ASKED_PAIRS,
            "catch_up_gap_seconds": CATCH_UP_GAP_SECONDS,
            "cases": [{k: (v[k].hex() if k == "packet" else v[k]) for k in v if k not in ("why", "want")}
                      | {"outcome": came} for v, came in catch_up]}
        out["private-catch-up"] = {
            "absence_seconds": PRIVATE_ABSENCE_SECONDS, "take_wait_seconds": PRIVATE_TAKE_WAIT_SECONDS,
            "cases": [{k: (v[k].hex() if k == "packet" else v[k]) for k in v if k not in ("why", "want")}
                      | {"outcome": came} for v, came in private]}
        print(json.dumps(out, indent=2))
        return 0
    print(f"{'vector':<30} {'len':>5}  sha256(pre-image or packet)")
    for n, (p, d) in got.items():
        print(f"{n:<30} {len(p):>5}  {d}")
    print(f"\n{'case of the cap':<30} {'files':>5}  records")
    for v in SERVE_CAP_VECTORS:
        print(f"{v['name']:<30} {len(v['files']):>5}  {cap_summary(caps[v['name']])}")
    print(f"\n{'case of the sources and the holders':<36}  outcome")
    for v, came in rules:
        print(f"{v['name']:<36}  {said(came)}")
    print(f"\n{'case of the catch-up':<36}  outcome")
    for v, came in catch_up:
        print(f"{v['name']:<36}  {came}")
    print(f"\n{'case of a private group':<36}  outcome")
    for v, came in private:
        print(f"{v['name']:<36}  {came}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
