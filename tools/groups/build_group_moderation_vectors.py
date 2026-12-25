#!/usr/bin/env python3
"""The shared cases of docs/GROUP-MODERATION.md (GRP-33): the moderation of a group by its founder and moderators,
and the founder of Khandaq Community, as a reference implementation, the cases, and group_moderation_vectors.json,
which the tests of the clients and of the founder read.

    python3 -I build_group_moderation_vectors.py [--check] [FILE]     FILE: group_moderation_vectors.json next to it

"packets" build each packet from its fields, byte by byte, and read it back; "reads" are packets and entries that a
receiver drops or passes over by their bytes alone (rules 18, 20 and 58); "take" says whether an entry is taken from
a sender of a role about a key of a role (rule 14); "merge" what is held after entries come in different orders
(rule 12); "writeAt" the `at` a writer sets (rule 13); "digest" the count and the digest of what is held (rule 19);
"limits" what goes past 512 and 256 (rule 16); "purge" the messages a purge takes (rule 31); "history" whether a
message is stored, live or by history, and whether a row held is served (rules 32, 36 and 37); "join" what a manager
sends to a peer that joins (rule 24); "ask" whom a joiner asks (rule 25); "answer" the packets of an answer and "rate"
which asks are answered (rule 27); "banJoin" what a manager does at the join of a banned key (rule 28); "self" what our
device does when it is removed or banned (rules 39 to 41); "sheet" what the sheet offers (rules 6 to 10); "menu" and
"banList" the member menu and the row of the ban list (rules 43 to 45); "bans" the keys of the ban list in its order
(rule 44); "questions" the order and the times of the founder's questions (rule 47); "roleAsk" the founder's answer
to why 07 (rules 53 and 57); "word" whether the app offers Make moderator and Make member (rules 51 and 52).

A "limits" case writes its many entries as a rule ("fill"), which the tests make again: entry i, from 1 to count,
has the kind given, the key made of the two bytes of i (big-endian) sixteen times, `at` = atFrom + atStep * i, and,
for a deletion, the anchor of a text whose id is i.

What a case comes to is written by hand (BY_HAND) and must be what the reference says. Each run also makes 3000
random cases of entries, with a fixed seed, and fails when two devices that met hold different entries (rule 16).
"""
import hashlib
import json
import random
import struct
import sys
from pathlib import Path

RULE = "docs/GROUP-MODERATION.md"
MAGIC = bytes.fromhex("667788113435")
VERSION = 0x02
PKT_ENTRIES = 0x6F
PKT_STATE = 0x70
HEAD_SIZE = 10
ENTRY_SIZE = 74
ENTRIES_PER_PACKET = 18
STATE_SIZE = 43
FLAG_CHANGE = 0x01
FLAG_LAST = 0x02
KINDS = {1: "ban", 2: "unban", 3: "purge", 4: "deletion"}
BAN, UNBAN, PURGE, DELETION = 1, 2, 3, 4
ANCHOR_NONE, ANCHOR_TEXT, ANCHOR_FILE = 0, 1, 2
STATE_KINDS = {1: "state", 2: "ask"}
DIGEST_LABEL = b"KQ moderation 1"
CLOCK_SLACK_SECONDS = 300
LIMIT_REGISTERS = 512
LIMIT_DELETIONS = 256
JOIN_DELAY_SECONDS = 5
JOIN_JITTER_SECONDS = 6
ASK_WAIT_SECONDS = 10
ASKS_PER_JOIN = 3
ANSWER_PEER_SECONDS = 60
ANSWERS_PER_MINUTE = 10
FOUNDER_ANSWERS_PER_MINUTE = 60
FOUNDER_REMOVE_SECONDS = 3
REMOVE_DELAY_SECONDS = 5
REMOVE_JITTER_SECONDS = 4
PROOF_PREFIX = bytes.fromhex("A24B5101")
WHY_WORD, WHY_ROLE, WHY_RESULT = 0x06, 0x07, 0x08
PROOF_SIZES = {WHY_WORD: 38, WHY_ROLE: 74, WHY_RESULT: 10}
QUESTION_SECONDS = 3
WORD_CHECK_SECONDS = 10
ROLE_ANSWER_SECONDS = 10
ROLE_ASKS_PER_MINUTE = 10
TOX_ROLES = {"founder": 0, "moderator": 1, "user": 2, "observer": 3}
RESULTS = {0: "done", 1: "notInGroup", 2: "notAllowed", 3: "already", 4: "refused", 5: "notAdmin", 6: "tooMany"}
RESULT_WORDS = {"done": "the toast of a change of role", "notInGroup": "%1 is not in the group now",
                "other": "the failure of a change of role", "none": "The founder did not answer"}

NOW = 1_766_361_600  # 22.12.2025 00:00 UTC, a fixed time for every case
ORDER_TRIALS = 3000
ORDER_SEED = 51
ORDER_LIMITS = (4, 3)  # small, so that most random cases go past them
MANAGERS = ("founder", "moderator")


def key(number):
    """A member's public key in the group, made up for a case: 32 bytes of one value."""
    return (bytes([number]) * 32).hex().upper()


def fill_key(index):
    """The key of entry `index` of a fill: the two bytes of the index, big-endian, sixteen times."""
    return (struct.pack(">H", index) * 16).hex().upper()


def head(packet_id):
    return MAGIC + bytes([VERSION, packet_id])


def text_anchor(msg_id):
    return struct.pack(">I", msg_id) + bytes(28)


def file_anchor(value):
    return bytes([value]) * 32


# ---------------------------------------------------------------------------------------------------------------
# The reference: the packets (section 4 and section 10.4).


def entry(kind, member, at, anchor_kind=ANCHOR_NONE, anchor=bytes(32)):
    return struct.pack(">B32sQB32s", kind, bytes.fromhex(member), at, anchor_kind, anchor)


def read_entry(data):
    """An entry as its fields, or the reason it is passed over, the first check that fails (rule 20)."""
    kind, member, at, anchor_kind, anchor = struct.unpack(">B32sQB32s", data)
    if kind not in KINDS:
        return None, "kind"
    if member == bytes(32):
        return None, "key"
    if at == 0:
        return None, "time"
    if kind != DELETION:
        good = anchor_kind == ANCHOR_NONE and anchor == bytes(32)
    elif anchor_kind == ANCHOR_TEXT:
        good = anchor[:4] != bytes(4) and anchor[4:] == bytes(28)
    elif anchor_kind == ANCHOR_FILE:
        good = anchor != bytes(32)
    else:
        good = False
    if not good:
        return None, "anchor"
    return {"kind": KINDS[kind], "key": member.hex().upper(), "at": at, "anchorKind": anchor_kind,
            "anchor": anchor.hex().upper()}, None


def build_entries(flags, entries):
    return head(PKT_ENTRIES) + struct.pack(">BB", flags, len(entries)) + b"".join(entries)


def read_entries(data):
    """A `02 6F` as its flags and its entries (each read, or passed over with its reason), or why it is dropped."""
    if len(data) < 8 or data[:6] != MAGIC or data[6] != VERSION or data[7] != PKT_ENTRIES:
        return None, "notThisPacket"
    if len(data) < HEAD_SIZE:
        return None, "length"
    flags, count = data[8], data[9]
    if count > ENTRIES_PER_PACKET:
        return None, "count"
    if len(data) != HEAD_SIZE + ENTRY_SIZE * count:
        return None, "length"
    entries = []
    for index in range(count):
        start = HEAD_SIZE + ENTRY_SIZE * index
        fields, reason = read_entry(data[start:start + ENTRY_SIZE])
        entries.append(fields if fields is not None else {"passedOver": reason})
    return {"change": bool(flags & FLAG_CHANGE), "last": bool(flags & FLAG_LAST), "entries": entries}, None


def build_state(kind, count, digest_bytes):
    return head(PKT_STATE) + struct.pack(">BH", kind, count) + digest_bytes


def read_state(data):
    if len(data) < 8 or data[:6] != MAGIC or data[6] != VERSION or data[7] != PKT_STATE:
        return None, "notThisPacket"
    if len(data) != STATE_SIZE:
        return None, "length"
    kind, count = struct.unpack(">BH", data[8:11])
    if kind not in STATE_KINDS:
        return None, "kind"
    return {"kind": STATE_KINDS[kind], "count": count, "digest": data[11:].hex().upper()}, None


def build_word(chat_id, admin):
    return PROOF_PREFIX + bytes([WHY_WORD]) + bytes.fromhex(chat_id) + bytes([admin])


def build_role_ask(chat_id, member, role, nonce):
    return PROOF_PREFIX + bytes([WHY_ROLE]) + bytes.fromhex(chat_id) + bytes.fromhex(member) + struct.pack(
        ">BI", role, nonce)


def build_result(nonce, result):
    return PROOF_PREFIX + bytes([WHY_RESULT]) + struct.pack(">IB", nonce, result)


def read_proof(data):
    """Packet 162 why 06 to 08 as its fields, or why it is dropped (rule 58)."""
    if len(data) < 5 or data[:4] != PROOF_PREFIX or data[4] not in PROOF_SIZES:
        return None, "notThisPacket"
    why = data[4]
    if len(data) != PROOF_SIZES[why]:
        return None, "length"
    if why == WHY_WORD:
        if data[37] > 1:
            return None, "admin"
        return {"why": "word", "chatId": data[5:37].hex().upper(), "admin": data[37]}, None
    if why == WHY_ROLE:
        role, nonce = struct.unpack(">BI", data[69:74])
        return {"why": "roleAsk", "chatId": data[5:37].hex().upper(), "member": data[37:69].hex().upper(),
                "role": role, "nonce": nonce}, None
    nonce, value = struct.unpack(">IB", data[5:10])
    return {"why": "result", "nonce": nonce, "value": value, "result": RESULTS.get(value, "refused")}, None


# ---------------------------------------------------------------------------------------------------------------
# The reference: what a device holds (section 3).


def slot(raw):
    """Which entries replace each other (rule 12): a key's register, a key's purge, a key's deletion of an anchor."""
    kind = raw[0]
    if kind in (BAN, UNBAN):
        return "register", raw[1:33]
    if kind == PURGE:
        return "purge", raw[1:33]
    return "deletion", raw[1:33], raw[41:74]


def at_of(raw):
    return struct.unpack(">Q", raw[33:41])[0]


def newer_rank(raw):
    """Rule 12: the greater `at`; at an equal `at` in a register, the ban."""
    return at_of(raw), 1 if raw[0] == BAN else 0


def keep_rank(raw):
    """Rule 16: the smallest `at` goes first, and of two at the same `at`, the one whose bytes are greater."""
    return at_of(raw), bytes(255 - value for value in raw)


class Store:
    """The entries of one group on one device: 512 of ban, unban and purge, 256 deletions (rule 16)."""

    def __init__(self, entries=(), limits=None):
        registers, deletions = limits or (LIMIT_REGISTERS, LIMIT_DELETIONS)
        self.limits = {"registers": registers, "deletions": deletions}
        self.pools = {"registers": {}, "deletions": {}}
        for raw in entries:
            self.offer(raw)

    @staticmethod
    def pool_name(raw):
        return "deletions" if raw[0] == DELETION else "registers"

    def offer(self, raw):
        """An entry that passed every other check of rule 14: newer, same, older, or past the limit."""
        name = self.pool_name(raw)
        pool = self.pools[name]
        here = slot(raw)
        held = pool.get(here)
        if held is not None:
            if newer_rank(raw) > newer_rank(held):
                pool[here] = raw
                return "taken", None
            return ("same" if raw == held else "older"), None
        pool[here] = raw
        if len(pool) <= self.limits[name]:
            return "taken", None
        gone = min(pool.values(), key=keep_rank)
        del pool[slot(gone)]
        if gone == raw:
            return "limit", None
        return "taken", gone

    def entries(self):
        return sorted(list(self.pools["registers"].values()) + list(self.pools["deletions"].values()))

    def register(self, member):
        return self.pools["registers"].get(("register", bytes.fromhex(member)))

    def purge(self, member):
        return self.pools["registers"].get(("purge", bytes.fromhex(member)))

    def deletion(self, member, anchor_kind, anchor):
        raw = self.pools["deletions"].get(("deletion", bytes.fromhex(member), bytes([anchor_kind]) + anchor))
        return raw

    def banned(self, member):
        raw = self.register(member)
        return raw is not None and raw[0] == BAN

    def bans(self):
        """Rule 44: the bans held, the newest first, and of two at the same second the smaller key first."""
        held = [raw for raw in self.pools["registers"].values() if raw[0] == BAN]
        return sorted(held, key=lambda raw: (-at_of(raw), raw[1:33]))


def digest(entries):
    """Rule 19: SHA-256 over the label and every entry held, in ascending order of its bytes."""
    hasher = hashlib.sha256(DIGEST_LABEL)
    for raw in sorted(entries):
        hasher.update(raw)
    return hasher.digest()


def may_moderate(actor, target):
    """Rule 1, by roles: the founder anyone but the founder, a moderator a member or an observer."""
    if actor == "founder":
        return target != "founder"
    if actor == "moderator":
        return target in ("user", "observer")
    return False


def take(case, store=None):
    """Rule 14, in its order, for one entry from one sender."""
    raw = bytes.fromhex(case["hex"])
    if case["senderRole"] not in MANAGERS:
        return {"outcome": "dropped", "reason": "role"}
    fields, reason = read_entry(raw)
    if fields is None:
        return {"outcome": "passedOver", "reason": reason}
    if fields["at"] > case["now"] + CLOCK_SLACK_SECONDS:
        return {"outcome": "dropped", "reason": "future"}
    if fields["key"] == case["senderKey"]:
        return {"outcome": "dropped", "reason": "self"}
    if case["targetRole"] == "founder":
        return {"outcome": "dropped", "reason": "founder"}
    if case["senderRole"] == "moderator" and case["targetRole"] == "moderator":
        return {"outcome": "dropped", "reason": "moderator"}
    if store is None:
        store = Store(bytes.fromhex(value) for value in case.get("held", []))
    outcome, gone = store.offer(raw)
    result = {"outcome": outcome}
    if gone is not None:
        result["gone"] = gone.hex().upper()
    return result


def write_at(case):
    """Rule 13: a ban, an unban or a purge after what its key holds; a deletion now."""
    if case["kind"] == "deletion" or case.get("heldAt") is None:
        return case["now"]
    return max(case["now"], case["heldAt"] + 1)


# ---------------------------------------------------------------------------------------------------------------
# The reference: how the entries travel and what a device does (sections 5 to 10).


def purge_takes(case):
    """Rule 31: at the moment, every message of K held; late, those of K whose time is at most T."""
    return [message["id"] for message in case["messages"]
            if message["author"] == case["key"] and (case["moment"] or message["time"] <= case["at"])]


def admits(store, message, now):
    """Rules 32 and 36: whether a message is stored (live or by history); the first entry that keeps it out."""
    author = message["author"]
    if message.get("what", "message") == "delete":
        return True, None
    anchor = bytes.fromhex(message["anchor"]) if "anchor" in message else None
    if anchor is not None and store.deletion(author, message["anchorKind"], anchor) is not None:
        return False, "deletion"
    time = now if message["way"] == "live" else message["time"]
    purge = store.purge(author)
    if purge is not None and at_of(purge) >= time:
        return False, "purge"
    if store.banned(author) and (message["way"] == "live" or at_of(store.register(author)) < time):
        return False, "ban"
    return True, None


def history(case):
    """Live or by history: whether the message is taken and stored; for a row held: whether it is served."""
    store = Store(bytes.fromhex(value) for value in case["held"])
    admitted, reason = admits(store, case["message"], case["now"])
    return {"admitted": admitted, "reason": reason}


def join(case):
    """Rule 24: a manager that holds an entry sends the state to a peer that joins and is not an observer."""
    if case["ourRole"] not in MANAGERS or case["held"] == 0 or case["peerRole"] == "observer":
        return "nothing"
    return "state"


def asks(case):
    """Rule 25: one ask at a time, at most 3, each state compared with what is held when its turn comes. The states of
    a case wait in the order they came, and a later state of a manager replaces its earlier one and goes last."""
    waiting = []
    for manager, role, theirs in case["states"]:
        if role in MANAGERS:
            waiting = [state for state in waiting if state[0] != manager] + [(manager, theirs)]
    current = case["ours"]
    asked = []
    for manager, theirs in waiting:
        if theirs == current:
            continue
        if len(asked) == ASKS_PER_JOIN:
            break
        asked.append(manager)
        after = case["after"].get(manager)
        if after is not None:
            current = after
    return asked


def answer_packets(entries):
    """Rule 27: every entry held, in ascending order of its bytes, 18 to a packet, the last with bit 1."""
    ordered = sorted(entries)
    parts = [ordered[start:start + ENTRIES_PER_PACKET] for start in range(0, len(ordered), ENTRIES_PER_PACKET)]
    parts = parts or [[]]
    return [build_entries(FLAG_LAST if index == len(parts) - 1 else 0, part) for index, part in enumerate(parts)]


def answers(case):
    """Rule 27: which asks are answered; only an ask answered counts."""
    if case["ourRole"] not in MANAGERS:
        return [False] * len(case["asks"])
    limit = FOUNDER_ANSWERS_PER_MINUTE if case.get("communityFounder", False) else ANSWERS_PER_MINUTE
    answered = []
    out = []
    for peer, second, same in case["asks"]:
        recent = [(who, when) for who, when in answered if second - when < ANSWER_PEER_SECONDS]
        if same or any(who == peer for who, _ in recent) or len(recent) >= limit:
            out.append(False)
            continue
        answered.append((peer, second))
        out.append(True)
    return out


def ban_join(case):
    """Rule 28: the ban sent at the join and again right before the removal, which comes 3 s or 5 + 0..4 s on."""
    if case["ourRole"] not in MANAGERS or not case["banned"] or case["peerRole"] not in ("user", "observer"):
        return None
    if case["ourRole"] == "founder":
        removal = {"after": FOUNDER_REMOVE_SECONDS, "jitter": 0}
    else:
        removal = {"after": REMOVE_DELAY_SECONDS, "jitter": REMOVE_JITTER_SECONDS}
    return {"send": ["atJoin", "beforeRemoval"], "remove": removal}


def self_event(case):
    """Rules 39 to 41: what our device does when toxcore removes us or a ban of our key is taken."""
    nothing = {"leave": False, "line": None, "joinAgain": None, "byItself": None}
    if not case["ourKey"]:
        return nothing
    if case["event"] == "kick":
        line = "removed"
    else:
        sender = case["senderRole"]
        if sender not in MANAGERS or case["ourRole"] == "founder" or (
                sender == "moderator" and case["ourRole"] == "moderator"):
            return nothing
        line = "banned"
    refused = line == "banned" and not case.get("deleted", False)
    return {"leave": True, "line": line, "joinAgain": "refused" if refused else "allowed", "byItself": False}


def sheet(case):
    """Rules 6 to 10: the sheet and its boxes, or today's question."""
    if case["ourRole"] not in MANAGERS or not case["connected"]:
        return "question"
    messages = case["messages"]
    members = []
    for message in messages:
        if message.get("private", False) or not message["named"]:
            return "question"
        if message["author"] == "us":
            continue
        if not may_moderate(case["ourRole"], message["role"]):
            return "question"
        members.append(message)
    if not members:
        return "question"
    authors = []
    for message in members:
        if message["author"] not in authors:
            authors.append(message["author"])
    one = len(messages) == 1
    boxes = []
    if len(authors) == 1:
        if one:
            boxes.append("report")
        boxes += ["deleteAll", "ban"]
        if one and members[0]["listed"] and members[0]["role"] == "user":
            boxes.append("makeObserver")
    return {"title": "one" if one else "several", "boxes": boxes, "deletions": len(members),
            "own": len(messages) - len(members), "authors": authors if len(authors) == 1 else []}


def menu(case):
    """Rule 43: Ban, or Unban for a key banned here."""
    if case["self"] or case["ourRole"] not in MANAGERS or not case["connected"] or not case["keyKnown"]:
        return None
    if not may_moderate(case["ourRole"], case["targetRole"]):
        return None
    return "unban" if case["banned"] else "ban"


def ban_list(case):
    """Rules 44 and 45: the row Banned, with how many, for a manager while one is banned here."""
    if case["ourRole"] not in MANAGERS or case["banned"] == 0:
        return None
    return case["banned"]


def bans(case):
    """Rule 44: the keys of the ban list, in its order, from the entries held."""
    return [raw[1:33].hex().upper() for raw in Store(bytes.fromhex(value) for value in case["held"]).bans()]


def questions(case):
    """Rule 47: newest join first (of two at one second, the smaller key), each key once, one every 3 s."""
    joined = {member["key"]: member["joinedAt"] for member in case["members"]}
    joins = sorted(case.get("joins", []), key=lambda join_: join_["at"])
    skip = set(case.get("linked", [])) | set(case.get("no", [])) | {case["founderKey"]}
    asked = []
    second = 0
    while True:
        for join_ in joins:
            if join_["at"] <= second:
                joined[join_["key"]] = join_["at"]
        waiting = [member for member in joined if member not in skip and member not in [a["key"] for a in asked]]
        if not waiting:
            later = [join_["at"] for join_ in joins if join_["at"] > second]
            if not later:
                return asked
            second = later[0]
            continue
        chosen = sorted(waiting, key=lambda member: (-joined[member], member))[0]
        asked.append({"key": chosen, "at": second})
        second += QUESTION_SECONDS


def role_ask(case):
    """Rules 53 and 57, in their order: the result of the founder's why 08."""
    if case["earlierInMinute"] >= ROLE_ASKS_PER_MINUTE:
        return 6
    if not case["fromAdmin"]:
        return 5
    if not case["ourGroup"] or case["role"] not in (1, 2):
        return 2
    if case["targetRole"] is None:
        return 1
    if case["targetRole"] == "founder":
        return 2
    if TOX_ROLES[case["targetRole"]] == case["role"]:
        return 3
    if case["toxcoreRefuses"]:
        return 4
    return 0


def word(case):
    """Rules 51 and 52: the items while the founder's word stands, checked, and toxcore gives us moderator. Make
    moderator is for a member or an observer, Make member for a moderator: neither for the founder, nor for a peer
    whose role toxcore does not know yet."""
    if case["admin"] != 1 or case["proof"] != "yes" or case["ourRole"] != "moderator":
        return None
    if case["self"] or not case["listed"]:
        return None
    if case["targetRole"] == "moderator":
        return "makeMember"
    if case["targetRole"] in ("user", "observer"):
        return "makeModerator"
    return None


# ---------------------------------------------------------------------------------------------------------------
# The cases.

FOUNDER = key(0x11)
MODERATOR = key(0x22)
MEMBER = key(0x33)
OTHER = key(0x44)
OBSERVER = key(0x55)
US = key(0x66)
MODERATOR_TWO = key(0x77)
CHAT = key(0xC1)
OTHER_CHAT = key(0xC2)


def hexed(raw):
    return raw.hex().upper()


def packet_cases():
    ban = entry(BAN, MEMBER, NOW)
    text = entry(DELETION, MEMBER, NOW - 60, ANCHOR_TEXT, text_anchor(7))
    file_ = entry(DELETION, OTHER, NOW - 30, ANCHOR_FILE, file_anchor(0xF1))
    purge = entry(PURGE, OTHER, NOW - 90)
    eighteen = [entry(BAN, fill_key(index), NOW - index) for index in range(1, 19)]
    held = [ban, text, purge]
    cases = []
    for ident, flags, entries in (("entries-change-one-ban", FLAG_CHANGE, [ban]),
                                  ("entries-answer-none", FLAG_LAST, []),
                                  ("entries-private-ban", 0, [ban]),
                                  ("entries-change-text-and-file", FLAG_CHANGE, [text, file_]),
                                  ("entries-last-three", FLAG_LAST, sorted(held)),
                                  ("entries-eighteen", FLAG_CHANGE, eighteen)):
        data = build_entries(flags, entries)
        cases.append({"id": ident, "fields": {"flags": flags, "entries": [hexed(raw) for raw in entries]},
                      "size": len(data), "hex": hexed(data), "read": read_entries(data)[0]})
    for ident, kind, entries in (("state-three", 1, held), ("ask-none", 2, [])):
        data = build_state(kind, len(entries), digest(entries))
        cases.append({"id": ident, "fields": {"kind": kind, "count": len(entries),
                                              "digest": hexed(digest(entries))},
                      "size": len(data), "hex": hexed(data), "read": read_state(data)[0]})
    for ident, data, fields in (
            ("word-admin", build_word(CHAT, 1), {"chatId": CHAT, "admin": 1}),
            ("word-not-admin", build_word(CHAT, 0), {"chatId": CHAT, "admin": 0}),
            ("role-ask-moderator", build_role_ask(CHAT, MEMBER, 1, 0x01020304),
             {"chatId": CHAT, "member": MEMBER, "role": 1, "nonce": 0x01020304}),
            ("role-ask-member", build_role_ask(CHAT, MODERATOR_TWO, 2, 0xFFFFFFFF),
             {"chatId": CHAT, "member": MODERATOR_TWO, "role": 2, "nonce": 0xFFFFFFFF}),
            ("result-done", build_result(0x01020304, 0), {"nonce": 0x01020304, "result": 0}),
            ("result-too-many", build_result(7, 6), {"nonce": 7, "result": 6})):
        cases.append({"id": ident, "fields": fields, "size": len(data), "hex": hexed(data),
                      "read": read_proof(data)[0]})
    return cases


def one(raw):
    return build_entries(FLAG_CHANGE, [raw])


def read_cases():
    good = one(entry(BAN, MEMBER, NOW))
    nineteen = build_entries(0, [entry(BAN, fill_key(index), NOW) for index in range(1, 19)])
    nineteen = nineteen[:9] + bytes([19]) + nineteen[10:] + entry(BAN, fill_key(19), NOW)
    state = build_state(1, 1, digest([entry(BAN, MEMBER, NOW)]))
    text_tail = bytearray(text_anchor(7))
    text_tail[31] = 1
    raw = [
        ("entries-head-only", good[:8]),
        ("entries-short", good[:9]),
        ("entries-count-19", nineteen),
        ("entries-length-short", good[:-1]),
        ("entries-length-long", good + b"\x00"),
        ("entries-version-1", MAGIC + bytes([0x01, PKT_ENTRIES]) + good[8:]),
        ("entries-other-magic", bytes.fromhex("667788113436") + good[6:]),
        ("entries-topics-id", head(0x71) + good[8:]),
        ("entries-flags-unknown-bits", build_entries(0xFC, [entry(BAN, MEMBER, NOW)])),
        ("state-short", state[:-1]),
        ("state-long", state + b"\x00"),
        ("state-kind-0", state[:8] + b"\x00" + state[9:]),
        ("state-kind-3", state[:8] + b"\x03" + state[9:]),
        ("state-version-1", MAGIC + bytes([0x01, PKT_STATE]) + state[8:]),
        ("state-count-past-768", build_state(1, 0xFFFF, digest([]))),
        ("entry-kind-0", one(entry(0, MEMBER, NOW))),
        ("entry-kind-5", one(entry(5, MEMBER, NOW))),
        ("entry-kind-5-zero-key", one(entry(5, "00" * 32, NOW))),
        ("entry-key-zero", one(entry(BAN, "00" * 32, NOW))),
        ("entry-at-zero", one(entry(UNBAN, MEMBER, 0))),
        ("entry-ban-anchor-kind", one(entry(BAN, MEMBER, NOW, ANCHOR_TEXT, bytes(32)))),
        ("entry-purge-anchor-bytes", one(entry(PURGE, MEMBER, NOW, ANCHOR_NONE, file_anchor(1)))),
        ("entry-deletion-no-anchor", one(entry(DELETION, MEMBER, NOW))),
        ("entry-deletion-text-id-0", one(entry(DELETION, MEMBER, NOW, ANCHOR_TEXT, bytes(32)))),
        ("entry-deletion-text-tail", one(entry(DELETION, MEMBER, NOW, ANCHOR_TEXT, bytes(text_tail)))),
        ("entry-deletion-file-zero", one(entry(DELETION, MEMBER, NOW, ANCHOR_FILE, bytes(32)))),
        ("entry-deletion-anchor-kind-3", one(entry(DELETION, MEMBER, NOW, 3, file_anchor(1)))),
        ("entry-deletion-text", one(entry(DELETION, MEMBER, NOW, ANCHOR_TEXT, text_anchor(0xFFFFFFFF)))),
        ("entry-deletion-file", one(entry(DELETION, MEMBER, NOW, ANCHOR_FILE, file_anchor(0x80)))),
        ("entry-at-top-bit", one(entry(BAN, MEMBER, 0xFFFFFFFFFFFFFFFF))),
        ("word-short", build_word(CHAT, 1)[:-1]),
        ("word-admin-2", build_word(CHAT, 2)),
        ("role-ask-long", build_role_ask(CHAT, MEMBER, 1, 1) + b"\x00"),
        ("role-ask-role-3", build_role_ask(CHAT, MEMBER, 3, 1)),
        ("result-short", build_result(1, 0)[:-1]),
        ("result-value-7", build_result(1, 7)),
        ("why-03", PROOF_PREFIX + bytes([0x03]) + bytes(32)),
    ]
    cases = []
    for ident, data in raw:
        if ident.startswith(("word", "role", "result", "why")):
            read, reason = read_proof(data)
        elif ident.startswith("state"):
            read, reason = read_state(data)
        else:
            read, reason = read_entries(data)
        cases.append({"id": ident, "hex": hexed(data), "read": read, "reason": reason})
    return cases


def take_cases():
    ban = entry(BAN, MEMBER, NOW).hex().upper()
    raw = [
        ("founder-bans-member", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "user", "hex": ban}),
        ("moderator-bans-member", {"senderRole": "moderator", "targetRole": "user", "hex": ban}),
        ("moderator-bans-observer", {"senderRole": "moderator", "targetRole": "observer", "hex": ban}),
        ("moderator-bans-moderator", {"senderRole": "moderator", "targetRole": "moderator", "hex": ban}),
        ("founder-bans-moderator", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "moderator",
                                    "hex": ban}),
        ("founder-names-itself", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "founder",
                                  "hex": entry(BAN, FOUNDER, NOW).hex().upper()}),
        ("moderator-names-founder", {"senderRole": "moderator", "targetRole": "founder",
                                     "hex": entry(PURGE, FOUNDER, NOW).hex().upper()}),
        ("member-sends", {"senderRole": "user", "senderKey": OTHER, "targetRole": "user", "hex": ban}),
        ("observer-sends", {"senderRole": "observer", "senderKey": OBSERVER, "targetRole": "user", "hex": ban}),
        # toxcore does not know the sender's role yet: the entry may come before the group synced here.
        ("role-not-known", {"senderRole": "unknown", "senderKey": OTHER, "targetRole": "user", "hex": ban}),
        ("about-the-sender", {"senderRole": "moderator", "targetRole": "moderator",
                              "hex": entry(PURGE, MODERATOR, NOW).hex().upper()}),
        ("about-our-key", {"senderRole": "moderator", "targetRole": "user",
                           "hex": entry(BAN, US, NOW).hex().upper()}),
        # A member that toxcore does not list has the role this device kept for its key (rule 1).
        ("kept-role-moderator", {"senderRole": "moderator", "targetRole": "moderator", "targetListed": False,
                                 "hex": hexed(entry(DELETION, MODERATOR_TWO, NOW, ANCHOR_TEXT, text_anchor(9)))}),
        ("moderator-deletes-text", {"senderRole": "moderator", "targetRole": "user",
                                    "hex": entry(DELETION, MEMBER, NOW, ANCHOR_TEXT, text_anchor(9)).hex().upper()}),
        ("at-within-slack", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "user",
                             "hex": entry(BAN, MEMBER, NOW + 300).hex().upper()}),
        ("at-past-slack", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "user",
                           "hex": entry(BAN, MEMBER, NOW + 301).hex().upper()}),
        # Compared unsigned: a value with the top bit set is in the future, not before 1970.
        ("at-top-bit", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "user",
                        "hex": entry(BAN, MEMBER, 0xFFFFFFFFFFFFFFFF).hex().upper()}),
        ("older-than-held", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "user",
                             "hex": entry(UNBAN, MEMBER, NOW - 100).hex().upper(), "held": [ban]}),
        ("same-as-held", {"senderRole": "moderator", "targetRole": "user", "hex": ban, "held": [ban]}),
        # A moderator lifts the founder's ban of a member: one register, whoever made it.
        ("moderator-unbans-founders-ban", {"senderRole": "moderator", "targetRole": "user",
                                           "hex": entry(UNBAN, MEMBER, NOW + 1).hex().upper(), "held": [ban]}),
        ("unban-same-second-as-ban", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "user",
                                      "hex": entry(UNBAN, MEMBER, NOW).hex().upper(), "held": [ban]}),
        ("ban-same-second-as-unban", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "user",
                                      "hex": ban, "held": [entry(UNBAN, MEMBER, NOW).hex().upper()]}),
        ("unknown-kind-from-founder", {"senderRole": "founder", "senderKey": FOUNDER, "targetRole": "user",
                                       "hex": entry(5, MEMBER, NOW).hex().upper()}),
        ("member-sends-bad-entry", {"senderRole": "user", "senderKey": OTHER, "targetRole": "user",
                                    "hex": entry(5, MEMBER, NOW).hex().upper()}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"senderKey": MODERATOR, "targetListed": True}, **case, now=NOW)
        cases.append(dict({"id": ident}, **case, expect=take(case)))
    return cases


def mark(raw):
    """An entry as BY_HAND writes it: kind, the first two bytes of its key, `at` from NOW, and a text's id."""
    words = "%s:%s@%+d" % (KINDS[raw[0]], raw[1:3].hex().upper(), at_of(raw) - NOW)
    if raw[0] == DELETION:
        words += "#" + ("t%d" % struct.unpack(">I", raw[42:46])[0] if raw[41] == ANCHOR_TEXT
                        else "f" + raw[42:43].hex().upper())
    return words


def merge_cases():
    ban = entry(BAN, MEMBER, NOW - 100)
    raw = [
        ("ban-then-unban", [ban, entry(UNBAN, MEMBER, NOW - 50)]),
        ("same-second-ban-holds", [ban, entry(UNBAN, MEMBER, NOW - 100)]),
        ("purge-newer-holds", [entry(PURGE, MEMBER, NOW - 100), entry(PURGE, MEMBER, NOW - 50)]),
        ("deletion-twice-greater-at-kept", [entry(DELETION, MEMBER, NOW - 100, ANCHOR_TEXT, text_anchor(7)),
                                            entry(DELETION, MEMBER, NOW - 50, ANCHOR_TEXT, text_anchor(7))]),
        ("register-and-purge-apart", [ban, entry(PURGE, MEMBER, NOW - 200)]),
        ("anchors-apart", [entry(DELETION, MEMBER, NOW - 10, ANCHOR_TEXT, text_anchor(7)),
                           entry(DELETION, MEMBER, NOW - 10, ANCHOR_FILE, file_anchor(7)),
                           entry(DELETION, OTHER, NOW - 10, ANCHOR_TEXT, text_anchor(7))]),
        ("keys-apart", [ban, entry(UNBAN, OTHER, NOW - 100), entry(BAN, OBSERVER, NOW - 300)]),
    ]
    cases = []
    for ident, entries in raw:
        orders = [entries, list(reversed(entries))]
        results = []
        for order in orders:
            store = Store()
            outcomes = [store.offer(item)[0] for item in order]
            results.append((outcomes, store.entries()))
        held = results[0][1]
        if any(result[1] != held for result in results):
            raise SystemExit("merge %s: two orders hold different entries" % ident)
        cases.append({"id": ident, "orders": [[hexed(item) for item in order] for order in orders],
                      "expect": {"outcomes": [result[0] for result in results], "held": [hexed(item) for item in held],
                                 "count": len(held), "digest": hexed(digest(held))}})
    return cases


def write_at_cases():
    raw = [
        ("ban-nothing-held", {"kind": "ban", "heldAt": None}),
        ("ban-held-earlier", {"kind": "ban", "heldAt": NOW - 100}),
        ("unban-held-same-second", {"kind": "unban", "heldAt": NOW}),
        # The clock of this device is behind the one that made the ban.
        ("unban-held-ahead-of-our-clock", {"kind": "unban", "heldAt": NOW + 120}),
        ("purge-held-same-second", {"kind": "purge", "heldAt": NOW}),
        ("deletion-whatever-held", {"kind": "deletion", "heldAt": NOW + 120}),
    ]
    return [dict({"id": ident}, **case, now=NOW, expect=write_at(dict(case, now=NOW))) for ident, case in raw]


def digest_cases():
    ban = entry(BAN, MEMBER, NOW)
    text = entry(DELETION, OTHER, NOW - 60, ANCHOR_TEXT, text_anchor(7))
    purge = entry(PURGE, OTHER, NOW - 90)
    raw = [
        ("none", []),
        ("one-ban", [ban]),
        ("three", [ban, text, purge]),
        ("three-other-order", [purge, ban, text]),
        ("ban-replaced-by-unban", [ban, entry(UNBAN, MEMBER, NOW + 1)]),
    ]
    cases = []
    for ident, entries in raw:
        store = Store(entries)
        held = store.entries()
        cases.append({"id": ident, "entries": [hexed(item) for item in entries],
                      "expect": {"count": len(held), "digest": hexed(digest(held)),
                                 "preimage": hexed(DIGEST_LABEL + b"".join(held))}})
    return cases


def fill(kind, count, at_from, at_step):
    return {"kind": kind, "count": count, "atFrom": at_from, "atStep": at_step}


def filled(spec):
    out = []
    for index in range(1, spec["count"] + 1):
        at = spec["atFrom"] + spec["atStep"] * index
        if spec["kind"] == DELETION:
            out.append(entry(DELETION, fill_key(index), at, ANCHOR_TEXT, text_anchor(index)))
        else:
            out.append(entry(spec["kind"], fill_key(index), at))
    return out


def limit_cases():
    bans = fill(BAN, 512, NOW - 1000, 1)
    deletions = fill(DELETION, 256, NOW - 1000, 1)
    fresh = entry(BAN, MEMBER, NOW)
    raw = [
        ("registers-full-newer", [bans], [fresh]),
        ("registers-full-older", [bans], [entry(BAN, MEMBER, NOW - 1000)]),
        ("registers-same-at-new-greater", [fill(BAN, 512, NOW - 500, 0)], [entry(UNBAN, MEMBER, NOW - 500)]),
        ("registers-same-at-new-smaller", [fill(UNBAN, 512, NOW - 500, 0)], [entry(BAN, MEMBER, NOW - 500)]),
        ("registers-full-replace", [bans], [entry(UNBAN, fill_key(1), NOW)]),
        # A purge is a store of its own key, in the same 512 as the registers.
        ("purge-takes-a-place", [bans], [entry(PURGE, fill_key(1), NOW)]),
        # The ban that went comes again in an answer: it is no newer than what the store keeps.
        ("gone-comes-again", [bans], [fresh, entry(BAN, fill_key(1), NOW - 999)]),
        ("deletions-full-newer", [deletions], [entry(DELETION, MEMBER, NOW, ANCHOR_TEXT, text_anchor(7))]),
        ("deletions-full-older", [deletions], [entry(DELETION, MEMBER, NOW - 1000, ANCHOR_TEXT, text_anchor(7))]),
        ("stores-apart", [bans, deletions], [entry(DELETION, MEMBER, NOW, ANCHOR_FILE, file_anchor(7)), fresh]),
    ]
    cases = []
    for ident, specs, comes in raw:
        store = Store()
        for spec in specs:
            for item in filled(spec):
                if store.offer(item)[0] != "taken":
                    raise SystemExit("limits %s: a fill entry was not taken" % ident)
        steps = []
        for item in comes:
            outcome, gone = store.offer(item)
            steps.append({"outcome": outcome, "gone": None if gone is None else hexed(gone)})
        held = store.entries()
        cases.append({"id": ident, "fill": specs, "comes": [hexed(item) for item in comes],
                      "expect": {"steps": steps, "count": len(held), "digest": hexed(digest(held))}})
    return cases


def purge_cases():
    messages = [{"id": 1, "author": MEMBER, "time": NOW - 100}, {"id": 2, "author": MEMBER, "time": NOW},
                {"id": 3, "author": MEMBER, "time": NOW + 50}, {"id": 4, "author": OTHER, "time": NOW - 10}]
    raw = [
        ("at-the-moment", {"moment": True}),
        ("late", {"moment": False}),
        ("late-earlier-purge", {"moment": False, "at": NOW - 101}),
        ("nothing-of-theirs", {"moment": True, "key": OBSERVER}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"key": MEMBER, "at": NOW, "messages": messages}, **case)
        cases.append(dict({"id": ident}, **case, expect=purge_takes(case)))
    return cases


def history_cases():
    text = text_anchor(7).hex().upper()
    file_ = file_anchor(0xF1).hex().upper()
    deletion_text = hexed(entry(DELETION, MEMBER, NOW - 60, ANCHOR_TEXT, text_anchor(7)))
    deletion_file = hexed(entry(DELETION, MEMBER, NOW - 60, ANCHOR_FILE, file_anchor(0xF1)))
    purge = hexed(entry(PURGE, MEMBER, NOW - 100))
    ban = hexed(entry(BAN, MEMBER, NOW - 100))
    ban_ahead = hexed(entry(BAN, MEMBER, NOW + 200))
    unban = hexed(entry(UNBAN, MEMBER, NOW - 50))

    def message(way, time=None, author=MEMBER, anchor_kind=ANCHOR_TEXT, anchor=text, what="message"):
        out = {"way": way, "author": author, "anchorKind": anchor_kind, "anchor": anchor, "what": what}
        if time is not None:
            out["time"] = time
        return out

    raw = [
        ("deletion-names-text", [deletion_text], message("history", NOW - 300)),
        ("deletion-other-author", [deletion_text], message("history", NOW - 300, author=OTHER)),
        ("deletion-names-file", [deletion_file], message("history", NOW - 300, anchor_kind=ANCHOR_FILE,
                                                         anchor=file_)),
        ("deletion-names-live", [deletion_text], message("live")),
        ("purge-before", [purge], message("history", NOW - 101, anchor=hexed(text_anchor(8)))),
        ("purge-at", [purge], message("history", NOW - 100, anchor=hexed(text_anchor(8)))),
        ("purge-after", [purge], message("history", NOW - 99, anchor=hexed(text_anchor(8)))),
        ("purge-live-later", [purge], message("live", anchor=hexed(text_anchor(8)))),
        ("ban-history-before", [ban], message("history", NOW - 101)),
        ("ban-history-at", [ban], message("history", NOW - 100)),
        ("ban-history-after", [ban], message("history", NOW - 99)),
        ("ban-live", [ban], message("live")),
        # The ban's clock is ahead of ours: live, its time does not matter.
        ("ban-ahead-live", [ban_ahead], message("live")),
        ("ban-ahead-history", [ban_ahead], message("history", NOW)),
        ("ban-live-file", [ban], message("live", anchor_kind=ANCHOR_FILE, anchor=file_, what="file")),
        ("ban-live-edit", [ban], message("live", what="edit")),
        ("ban-live-reaction", [ban], message("live", what="reaction")),
        ("ban-live-own-delete", [ban], message("live", what="delete")),
        ("unban-live", [unban], message("live")),
        ("unban-history-after", [unban], message("history", NOW - 10)),
        ("ban-other-author", [ban], message("live", author=OTHER)),
        ("nothing-held", [], message("history", NOW - 300)),
        ("deletion-and-ban", [deletion_text, ban], message("history", NOW - 300)),
        # A row this device holds, asked for by a peer (rule 37): one stored before the entry came included.
        ("serve-before-ban", [ban], message("held", NOW - 101)),
        ("serve-after-ban", [ban], message("held", NOW - 99)),
        ("serve-purged", [purge], message("held", NOW - 100, anchor=hexed(text_anchor(8)))),
        ("serve-named", [deletion_text], message("held", NOW - 300)),
        ("serve-other-author", [ban], message("held", NOW - 99, author=OTHER)),
    ]
    cases = []
    for ident, held, msg in raw:
        case = {"held": held, "message": msg, "now": NOW}
        cases.append(dict({"id": ident}, **case, expect=history(case)))
    return cases


def join_cases():
    raw = [
        ("founder-holds", {"ourRole": "founder", "held": 3, "peerRole": "user"}),
        ("moderator-holds", {"ourRole": "moderator", "held": 1, "peerRole": "moderator"}),
        ("moderator-holds-none", {"ourRole": "moderator", "held": 0, "peerRole": "user"}),
        ("member-holds", {"ourRole": "user", "held": 3, "peerRole": "user"}),
        ("peer-observer", {"ourRole": "founder", "held": 3, "peerRole": "observer"}),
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
        ("equal-first-then-differs", {"ours": "a", "states": [["m1", "founder", "a"], ["m2", "moderator", "b"]],
                                      "after": {"m2": "b"}}),
        # A later state of a manager replaces its earlier one that waits, and goes last.
        ("same-manager-again", {"ours": "a", "states": [["m1", "moderator", "b"], ["m1", "moderator", "a"]],
                                "after": {}}),
        ("same-manager-again-goes-last", {"ours": "a", "states": [["m1", "moderator", "b"], ["m2", "moderator", "c"],
                                                                  ["m1", "moderator", "d"]], "after": {}}),
    ]
    return [dict({"id": ident}, **case, expect=asks(case)) for ident, case in raw]


def answer_cases():
    cases = []
    for count in (0, 1, 18, 19, 36, 37, 768):
        held = filled(fill(DELETION, 256, NOW - 1000, 1)) + filled(fill(BAN, 512, NOW - 1000, 1))
        held = sorted(held)[:count]
        packets = answer_packets(held)
        cases.append({"id": "packets-%d" % count, "held": count,
                      "expect": [{"n": packet[9], "flags": packet[8]} for packet in packets]})
    three = sorted([entry(BAN, MEMBER, NOW), entry(PURGE, OTHER, NOW - 90),
                    entry(DELETION, OTHER, NOW - 60, ANCHOR_TEXT, text_anchor(7))])
    packets = answer_packets(three)
    cases.append({"id": "packets-three-bytes", "held": 3, "entries": [hexed(item) for item in three],
                  "hex": [hexed(packet) for packet in packets],
                  "expect": [{"n": packet[9], "flags": packet[8]} for packet in packets]})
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
        ("founder-of-khandaq-community", {"communityFounder": True,
                                          "asks": [["p%d" % index, index // 2, False] for index in range(61)]}),
        ("member-never", {"ourRole": "user", "asks": [["a", 0, False]]}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"ourRole": "moderator", "communityFounder": False}, **case)
        cases.append(dict({"id": ident}, **case, expect=answers(case)))
    return cases


def ban_join_cases():
    raw = [
        ("founder-member", {"ourRole": "founder", "banned": True, "peerRole": "user"}),
        ("founder-observer", {"ourRole": "founder", "banned": True, "peerRole": "observer"}),
        ("moderator-member", {"ourRole": "moderator", "banned": True, "peerRole": "user"}),
        ("moderator-observer", {"ourRole": "moderator", "banned": True, "peerRole": "observer"}),
        ("banned-moderator", {"ourRole": "founder", "banned": True, "peerRole": "moderator"}),
        ("not-banned", {"ourRole": "founder", "banned": False, "peerRole": "user"}),
        ("member-sees-it", {"ourRole": "user", "banned": True, "peerRole": "user"}),
    ]
    return [dict({"id": ident}, **case, expect=ban_join(case)) for ident, case in raw]


def self_cases():
    raw = [
        ("removed", {"event": "kick", "ourRole": "user"}),
        ("removed-from-khandaq-community", {"event": "kick", "ourRole": "user", "community": True}),
        ("removed-moderator", {"event": "kick", "ourRole": "moderator"}),
        ("banned-by-founder", {"event": "ban", "senderRole": "founder", "ourRole": "user"}),
        ("banned-moderator-by-founder", {"event": "ban", "senderRole": "founder", "ourRole": "moderator"}),
        ("banned-by-moderator", {"event": "ban", "senderRole": "moderator", "ourRole": "observer"}),
        ("moderator-bans-moderator", {"event": "ban", "senderRole": "moderator", "ourRole": "moderator"}),
        ("founder-banned", {"event": "ban", "senderRole": "moderator", "ourRole": "founder"}),
        ("member-bans", {"event": "ban", "senderRole": "user", "ourRole": "user"}),
        ("banned-then-deleted", {"event": "ban", "senderRole": "founder", "ourRole": "user", "deleted": True}),
        ("another-removed", {"event": "kick", "ourRole": "user", "ourKey": False}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"ourKey": True, "community": False, "senderRole": "founder"}, **case)
        cases.append(dict({"id": ident}, **case, expect=self_event(case)))
    return cases


def sheet_cases():
    def member(author=MEMBER, role="user", listed=True, named=True, private=False):
        return {"author": author, "role": role, "listed": listed, "named": named, "private": private}

    ours = {"author": "us", "named": True}
    raw = [
        ("founder-one-member", {"ourRole": "founder", "messages": [member()]}),
        ("moderator-one-member-not-listed", {"ourRole": "moderator", "messages": [member(listed=False)]}),
        ("moderator-one-observer", {"ourRole": "moderator", "messages": [member(role="observer")]}),
        ("founder-one-moderator", {"ourRole": "founder", "messages": [member(author=MODERATOR, role="moderator")]}),
        ("moderator-one-moderator", {"ourRole": "moderator",
                                     "messages": [member(author=MODERATOR_TWO, role="moderator")]}),
        ("moderator-one-founder", {"ourRole": "moderator", "messages": [member(author=FOUNDER, role="founder")]}),
        ("member-one-member", {"ourRole": "user", "messages": [member()]}),
        ("observer-one-member", {"ourRole": "observer", "messages": [member()]}),
        ("not-connected", {"ourRole": "founder", "connected": False, "messages": [member()]}),
        ("private-message", {"ourRole": "founder", "messages": [member(private=True)]}),
        ("text-id-0", {"ourRole": "founder", "messages": [member(named=False)]}),
        ("several-one-author", {"ourRole": "moderator", "messages": [member(), member()]}),
        ("several-one-author-and-ours", {"ourRole": "moderator", "messages": [member(), ours]}),
        ("several-two-authors", {"ourRole": "founder", "messages": [member(), member(author=OTHER)]}),
        ("only-ours", {"ourRole": "founder", "messages": [ours, ours]}),
        ("ours-without-id-among", {"ourRole": "founder", "messages": [member(), {"author": "us", "named": False}]}),
        ("one-of-several-not-named", {"ourRole": "founder", "messages": [member(), member(named=False)]}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"connected": True}, **case)
        cases.append(dict({"id": ident}, **case, expect=sheet(case)))
    return cases


def menu_cases():
    raw = [
        ("founder-member", {"ourRole": "founder", "targetRole": "user"}),
        ("founder-member-banned", {"ourRole": "founder", "targetRole": "user", "banned": True}),
        ("moderator-member", {"ourRole": "moderator", "targetRole": "user"}),
        ("moderator-observer", {"ourRole": "moderator", "targetRole": "observer"}),
        ("moderator-moderator", {"ourRole": "moderator", "targetRole": "moderator"}),
        ("founder-moderator", {"ourRole": "founder", "targetRole": "moderator"}),
        ("moderator-founder", {"ourRole": "moderator", "targetRole": "founder"}),
        ("member", {"ourRole": "user", "targetRole": "user"}),
        ("ourselves", {"ourRole": "founder", "targetRole": "founder", "self": True}),
        ("not-connected", {"ourRole": "founder", "targetRole": "user", "connected": False}),
        ("key-not-known", {"ourRole": "founder", "targetRole": "user", "keyKnown": False}),
        ("not-listed-key-known", {"ourRole": "moderator", "targetRole": "user", "listed": False}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"self": False, "banned": False, "connected": True, "keyKnown": True, "listed": True}, **case)
        cases.append(dict({"id": ident}, **case, expect=menu(case)))
    return cases


def ban_list_cases():
    raw = [
        ("founder-two", {"ourRole": "founder", "banned": 2}),
        ("moderator-one", {"ourRole": "moderator", "banned": 1}),
        ("moderator-none", {"ourRole": "moderator", "banned": 0}),
        ("member-two", {"ourRole": "user", "banned": 2}),
        ("observer-one", {"ourRole": "observer", "banned": 1}),
    ]
    return [dict({"id": ident}, **case, expect=ban_list(case)) for ident, case in raw]


def bans_cases():
    raw = [
        # Two bans of one second, a newer ban, and an unban, which the list leaves out.
        ("newest-first-of-one-second-the-smaller-key",
         [entry(BAN, key(0x88), NOW - 10), entry(BAN, key(0x77), NOW), entry(BAN, key(0x66), NOW - 10),
          entry(UNBAN, key(0x33), NOW)]),
        # An `at` of 2^63 or more is the newest; compared signed, it would be the oldest.
        ("at-compared-unsigned", [entry(BAN, key(0x44), NOW), entry(BAN, key(0x55), 1 << 63)]),
    ]
    cases = []
    for ident, held in raw:
        case = {"held": [hexed(item) for item in held]}
        cases.append(dict({"id": ident}, **case, expect=bans(case)))
    return cases


def question_cases():
    a, b, c, d, e = key(0x0A), key(0x0B), key(0x0C), key(0x0D), key(0x0E)
    raw = [
        ("newest-first", {"members": [[a, -300], [b, -100], [c, -200]]}),
        ("linked-and-no-skipped", {"members": [[a, -300], [b, -100], [c, -200]], "linked": [b], "no": [c]}),
        ("own-key-skipped", {"members": [[FOUNDER, -900], [a, -300]]}),
        ("same-second-smaller-key", {"members": [[b, -100], [a, -100]]}),
        ("join-goes-to-the-front", {"members": [[a, -300], [b, -200]], "joins": [[d, 2]]}),
        ("join-after-the-queue", {"members": [[a, -100]], "joins": [[e, 10]]}),
        ("nothing-to-ask", {"members": [[a, -100]], "linked": [a]}),
    ]
    cases = []
    for ident, case in raw:
        case = {"founderKey": FOUNDER, "members": [{"key": k, "joinedAt": at} for k, at in case["members"]],
                "joins": [{"key": k, "at": at} for k, at in case.get("joins", [])],
                "linked": case.get("linked", []), "no": case.get("no", [])}
        cases.append(dict({"id": ident}, **case, expect=questions(case)))
    return cases


def role_ask_cases():
    raw = [
        ("member-made-moderator", {"targetRole": "user", "role": 1}),
        ("observer-made-moderator", {"targetRole": "observer", "role": 1}),
        ("moderator-made-member", {"targetRole": "moderator", "role": 2}),
        ("observer-made-member", {"targetRole": "observer", "role": 2}),
        ("not-an-admin", {"targetRole": "user", "role": 1, "fromAdmin": False}),
        ("eleventh-in-a-minute", {"targetRole": "user", "role": 1, "earlierInMinute": 10}),
        ("tenth-in-a-minute", {"targetRole": "user", "role": 1, "earlierInMinute": 9}),
        ("not-an-admin-eleventh", {"targetRole": "user", "role": 1, "fromAdmin": False, "earlierInMinute": 10}),
        ("another-group", {"targetRole": "user", "role": 1, "ourGroup": False}),
        ("role-founder", {"targetRole": "user", "role": 0}),
        ("role-observer", {"targetRole": "user", "role": 3}),
        ("not-listed", {"targetRole": None, "role": 1}),
        ("the-founder-itself", {"targetRole": "founder", "role": 2}),
        ("moderator-already", {"targetRole": "moderator", "role": 1}),
        ("member-already", {"targetRole": "user", "role": 2}),
        ("toxcore-refuses", {"targetRole": "user", "role": 1, "toxcoreRefuses": True}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"fromAdmin": True, "earlierInMinute": 0, "ourGroup": True, "toxcoreRefuses": False}, **case)
        cases.append(dict({"id": ident}, **case, expect=role_ask(case)))
    return cases


def word_cases():
    raw = [
        ("member", {"targetRole": "user"}),
        ("observer", {"targetRole": "observer"}),
        ("moderator", {"targetRole": "moderator"}),
        ("founder", {"targetRole": "founder"}),
        ("role-not-known", {"targetRole": "unknown"}),
        ("ourselves", {"targetRole": "moderator", "self": True}),
        ("not-listed", {"targetRole": "user", "listed": False}),
        ("no-answer", {"targetRole": "user", "proof": "none"}),
        ("answer-no", {"targetRole": "user", "proof": "no"}),
        ("not-admin-word", {"targetRole": "user", "admin": 0}),
        ("we-are-founder", {"targetRole": "user", "ourRole": "founder"}),
        ("we-are-member", {"targetRole": "user", "ourRole": "user"}),
        ("we-are-observer", {"targetRole": "user", "ourRole": "observer"}),
    ]
    cases = []
    for ident, case in raw:
        case = dict({"admin": 1, "proof": "yes", "ourRole": "moderator", "self": False, "listed": True}, **case)
        cases.append(dict({"id": ident}, **case, expect=word(case)))
    return cases


BY_HAND = {
    "reads": {
        "entries-head-only": "length", "entries-short": "length", "entries-count-19": "count",
        "entries-length-short": "length", "entries-length-long": "length", "entries-version-1": "notThisPacket",
        "entries-other-magic": "notThisPacket", "entries-topics-id": "notThisPacket",
        "entries-flags-unknown-bits": "read", "state-short": "length", "state-long": "length",
        "state-kind-0": "kind", "state-kind-3": "kind", "state-version-1": "notThisPacket",
        "state-count-past-768": "read", "entry-kind-0": "passed:kind", "entry-kind-5": "passed:kind",
        "entry-kind-5-zero-key": "passed:kind", "entry-key-zero": "passed:key", "entry-at-zero": "passed:time",
        "entry-ban-anchor-kind": "passed:anchor", "entry-purge-anchor-bytes": "passed:anchor",
        "entry-deletion-no-anchor": "passed:anchor", "entry-deletion-text-id-0": "passed:anchor",
        "entry-deletion-text-tail": "passed:anchor", "entry-deletion-file-zero": "passed:anchor",
        "entry-deletion-anchor-kind-3": "passed:anchor", "entry-deletion-text": "read",
        "entry-deletion-file": "read", "entry-at-top-bit": "read", "word-short": "length", "word-admin-2": "admin",
        "role-ask-long": "length", "role-ask-role-3": "read", "result-short": "length",
        "result-value-7": "read:refused", "why-03": "notThisPacket",
    },
    "take": {
        "founder-bans-member": "taken", "moderator-bans-member": "taken", "moderator-bans-observer": "taken",
        "moderator-bans-moderator": "dropped:moderator", "founder-bans-moderator": "taken",
        "founder-names-itself": "dropped:self", "moderator-names-founder": "dropped:founder",
        "member-sends": "dropped:role", "observer-sends": "dropped:role", "role-not-known": "dropped:role",
        "about-the-sender": "dropped:self", "about-our-key": "taken", "kept-role-moderator": "dropped:moderator",
        "moderator-deletes-text": "taken", "at-within-slack": "taken", "at-past-slack": "dropped:future",
        "at-top-bit": "dropped:future", "older-than-held": "older", "same-as-held": "same",
        "moderator-unbans-founders-ban": "taken", "unban-same-second-as-ban": "older",
        "ban-same-second-as-unban": "taken", "unknown-kind-from-founder": "passedOver:kind",
        "member-sends-bad-entry": "dropped:role",
    },
    # What is held after the entries, in either order.
    "merge": {
        "ban-then-unban": ["unban:3333@-50"], "same-second-ban-holds": ["ban:3333@-100"],
        "purge-newer-holds": ["purge:3333@-50"], "deletion-twice-greater-at-kept": ["deletion:3333@-50#t7"],
        "register-and-purge-apart": ["ban:3333@-100", "purge:3333@-200"],
        "anchors-apart": ["deletion:3333@-10#t7", "deletion:3333@-10#f07", "deletion:4444@-10#t7"],
        "keys-apart": ["ban:3333@-100", "ban:5555@-300", "unban:4444@-100"],
    },
    "writeAt": {
        "ban-nothing-held": 0, "ban-held-earlier": 0, "unban-held-same-second": 1,
        "unban-held-ahead-of-our-clock": 121, "purge-held-same-second": 1, "deletion-whatever-held": 0,
    },
    "digest": {"none": 0, "one-ban": 1, "three": 3, "three-other-order": 3, "ban-replaced-by-unban": 1},
    # Each entry that comes: taken or not, and the entry that went for it; then the count held.
    "limits": {
        "registers-full-newer": (["taken, ban:0001@-999 gone"], 512),
        "registers-full-older": (["limit"], 512),
        "registers-same-at-new-greater": (["limit"], 512),
        "registers-same-at-new-smaller": (["taken, unban:0200@-500 gone"], 512),
        "registers-full-replace": (["taken"], 512),
        "purge-takes-a-place": (["taken, ban:0001@-999 gone"], 512),
        "gone-comes-again": (["taken, ban:0001@-999 gone", "limit"], 512),
        "deletions-full-newer": (["taken, deletion:0001@-999#t1 gone"], 256),
        "deletions-full-older": (["limit"], 256),
        "stores-apart": (["taken, deletion:0001@-999#t1 gone", "taken, ban:0001@-999 gone"], 768),
    },
    # The ids of the messages that go.
    "purge": {"at-the-moment": [1, 2, 3], "late": [1, 2], "late-earlier-purge": [], "nothing-of-theirs": []},
    "history": {
        "deletion-names-text": "out:deletion", "deletion-other-author": "stored",
        "deletion-names-file": "out:deletion", "deletion-names-live": "out:deletion",
        "purge-before": "out:purge", "purge-at": "out:purge", "purge-after": "stored",
        "purge-live-later": "stored", "ban-history-before": "stored", "ban-history-at": "stored",
        "ban-history-after": "out:ban", "ban-live": "out:ban", "ban-ahead-live": "out:ban",
        "ban-ahead-history": "stored", "ban-live-file": "out:ban", "ban-live-edit": "out:ban",
        "ban-live-reaction": "out:ban", "ban-live-own-delete": "stored", "unban-live": "stored",
        "unban-history-after": "stored", "ban-other-author": "stored", "nothing-held": "stored",
        "deletion-and-ban": "out:deletion", "serve-before-ban": "served", "serve-after-ban": "out:ban",
        "serve-purged": "out:purge", "serve-named": "out:deletion", "serve-other-author": "served",
    },
    "join": {
        "founder-holds": "state", "moderator-holds": "state", "moderator-holds-none": "nothing",
        "member-holds": "nothing", "peer-observer": "nothing", "made-member-from-observer": "state",
        "left-group": "nothing",
    },
    "ask": {
        "equal": [], "one-differs": ["m1"], "first-answer-settles": ["m1"], "first-answer-does-not": ["m1", "m2"],
        "no-answer-then-next": ["m1", "m2"], "three-at-most": ["m1", "m2", "m3"], "state-from-a-member": [],
        "equal-first-then-differs": ["m2"], "same-manager-again": [], "same-manager-again-goes-last": ["m2", "m1"],
    },
    # How many packets, and how many entries the last one holds; every packet but the last has no flag.
    "answer": {
        "packets-0": (1, 0), "packets-1": (1, 1), "packets-18": (1, 18), "packets-19": (2, 1), "packets-36": (2, 18),
        "packets-37": (3, 1), "packets-768": (43, 12), "packets-three-bytes": (1, 3),
    },
    # The asks answered, by their place in the case.
    "rate": {
        "peer-twice-within-60": [0], "peer-again-after-60": [0, 1], "eleven-peers-a-minute": list(range(10)),
        "eleventh-after-the-minute": list(range(11)), "dropped-does-not-count": list(range(10)) + [11],
        "same-digest-not-answered": [1], "founder-of-khandaq-community": list(range(60)), "member-never": [],
    },
    "banJoin": {
        "founder-member": "3", "founder-observer": "3", "moderator-member": "5+0..4", "moderator-observer": "5+0..4",
        "banned-moderator": None, "not-banned": None, "member-sees-it": None,
    },
    # Leaves, the line, and whether joining again by a link or an invitation is refused.
    "self": {
        "removed": "removed, allowed", "removed-from-khandaq-community": "removed, allowed",
        "removed-moderator": "removed, allowed", "banned-by-founder": "banned, refused",
        "banned-moderator-by-founder": "banned, refused", "banned-by-moderator": "banned, refused",
        "moderator-bans-moderator": None, "founder-banned": None, "member-bans": None,
        "banned-then-deleted": "banned, allowed", "another-removed": None,
    },
    "sheet": {
        "founder-one-member": "one: report deleteAll ban makeObserver",
        "moderator-one-member-not-listed": "one: report deleteAll ban",
        "moderator-one-observer": "one: report deleteAll ban", "founder-one-moderator": "one: report deleteAll ban",
        "moderator-one-moderator": "question", "moderator-one-founder": "question", "member-one-member": "question",
        "observer-one-member": "question", "not-connected": "question", "private-message": "question",
        "text-id-0": "question", "several-one-author": "several: deleteAll ban",
        "several-one-author-and-ours": "several: deleteAll ban", "several-two-authors": "several:",
        "only-ours": "question", "ours-without-id-among": "question", "one-of-several-not-named": "question",
    },
    "menu": {
        "founder-member": "ban", "founder-member-banned": "unban", "moderator-member": "ban",
        "moderator-observer": "ban", "moderator-moderator": None, "founder-moderator": "ban",
        "moderator-founder": None, "member": None, "ourselves": None, "not-connected": None, "key-not-known": None,
        "not-listed-key-known": "ban",
    },
    "banList": {"founder-two": 2, "moderator-one": 1, "moderator-none": None, "member-two": None,
                "observer-one": None},
    # The repeated byte of each key, in the order of the list.
    "bans": {"newest-first-of-one-second-the-smaller-key": "77 66 88", "at-compared-unsigned": "55 44"},
    # Each question: the repeated byte of the key, and the second it goes.
    "questions": {
        "newest-first": "0B@0 0C@3 0A@6", "linked-and-no-skipped": "0A@0", "own-key-skipped": "0A@0",
        "same-second-smaller-key": "0A@0 0B@3", "join-goes-to-the-front": "0B@0 0D@3 0A@6",
        "join-after-the-queue": "0A@0 0E@10", "nothing-to-ask": "",
    },
    "roleAsk": {
        "member-made-moderator": 0, "observer-made-moderator": 0, "moderator-made-member": 0,
        "observer-made-member": 0, "not-an-admin": 5, "eleventh-in-a-minute": 6, "tenth-in-a-minute": 0,
        "not-an-admin-eleventh": 6, "another-group": 2, "role-founder": 2, "role-observer": 2, "not-listed": 1,
        "the-founder-itself": 2, "moderator-already": 3, "member-already": 3, "toxcore-refuses": 4,
    },
    "word": {
        "member": "makeModerator", "observer": "makeModerator", "moderator": "makeMember", "founder": None,
        "role-not-known": None, "ourselves": None, "not-listed": None, "no-answer": None, "answer-no": None,
        "not-admin-word": None, "we-are-founder": None, "we-are-member": None, "we-are-observer": None,
    },
}


def order_trials(trials=ORDER_TRIALS, seed=ORDER_SEED):
    """Rule 16: two devices that met hold the same entries, whatever came first. Random entries of five keys, four
    seconds and three anchors, under limits small enough that most cases go past them; each case taken in five
    orders, and split between two devices that then take what the other holds, as an answer gives it. The number of
    cases in which any of these holds other entries than the case taken in its own order."""
    rng = random.Random(seed)

    def made():
        kind = rng.choice((BAN, UNBAN, PURGE, DELETION))
        member = key(rng.choice((0x31, 0x32, 0x33, 0x34, 0x35)))
        at = NOW + rng.choice((0, 0, 1, 2, 3))
        if kind == DELETION:
            return entry(DELETION, member, at, ANCHOR_TEXT, text_anchor(rng.choice((1, 2, 3))))
        return entry(kind, member, at)

    def held(entries):
        return Store(entries, limits=ORDER_LIMITS)

    wrong = 0
    for _ in range(trials):
        entries = [made() for _ in range(rng.randint(1, 14))]
        whole = held(entries).entries()
        same = True
        for _ in range(4):
            shuffled = entries[:]
            rng.shuffle(shuffled)
            same = same and held(shuffled).entries() == whole
        cut = rng.randint(0, len(entries))
        first, second = held(entries[:cut]), held(entries[cut:])
        first_held, second_held = first.entries(), second.entries()
        for raw in second_held:
            first.offer(raw)
        for raw in first_held:
            second.offer(raw)
        if not (same and first.entries() == whole and second.entries() == whole):
            wrong += 1
    return wrong


def summary(kind, case):
    """A case's outcome in the words of BY_HAND."""
    expect = case.get("expect")
    if kind == "reads":
        if case["read"] is None:
            return case["reason"]
        if "entries" in case["read"]:
            passed = [item["passedOver"] for item in case["read"]["entries"] if "passedOver" in item]
            return "passed:" + passed[0] if passed else "read"
        if case["read"].get("why") == "result":
            return "read:" + case["read"]["result"]
        return "read"
    if kind == "take":
        return expect["outcome"] + (":" + expect["reason"] if "reason" in expect else "")
    if kind == "merge":
        return [mark(bytes.fromhex(item)) for item in expect["held"]]
    if kind == "writeAt":
        return expect - case["now"]
    if kind == "digest":
        return expect["count"]
    if kind == "limits":
        steps = []
        for step in expect["steps"]:
            words = step["outcome"]
            if step["gone"] is not None:
                words += ", %s gone" % mark(bytes.fromhex(step["gone"]))
            steps.append(words)
        return steps, expect["count"]
    if kind == "history":
        if not expect["admitted"]:
            return "out:" + expect["reason"]
        return "served" if case["message"]["way"] == "held" else "stored"
    if kind == "answer":
        return len(expect), expect[-1]["n"]
    if kind == "rate":
        return [index for index, answered in enumerate(expect) if answered]
    if kind == "banJoin":
        if expect is None:
            return None
        removal = expect["remove"]
        return "%d" % removal["after"] + ("+0..%d" % removal["jitter"] if removal["jitter"] else "")
    if kind == "self":
        return None if not expect["leave"] else "%s, %s" % (expect["line"], expect["joinAgain"])
    if kind == "sheet":
        if expect == "question":
            return expect
        return ("%s: %s" % (expect["title"], " ".join(expect["boxes"]))).rstrip()
    if kind == "questions":
        return " ".join("%s@%d" % (item["key"][:2], item["at"]) for item in expect)
    if kind == "bans":
        return " ".join(item[:2] for item in expect)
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
            "magic": MAGIC.hex().upper(), "version": VERSION, "packets": {"entries": PKT_ENTRIES, "state": PKT_STATE},
            "headSize": HEAD_SIZE, "entrySize": ENTRY_SIZE, "entriesPerPacket": ENTRIES_PER_PACKET,
            "stateSize": STATE_SIZE, "flagChange": FLAG_CHANGE, "flagLast": FLAG_LAST,
            "kinds": {name: value for value, name in KINDS.items()},
            "anchorKinds": {"none": ANCHOR_NONE, "text": ANCHOR_TEXT, "file": ANCHOR_FILE},
            "stateKinds": {name: value for value, name in STATE_KINDS.items()},
            "digestLabel": DIGEST_LABEL.decode("ascii"), "emptyDigest": hexed(digest([])),
            "clockSlackSeconds": CLOCK_SLACK_SECONDS, "limitRegisters": LIMIT_REGISTERS,
            "limitDeletions": LIMIT_DELETIONS, "joinDelaySeconds": JOIN_DELAY_SECONDS,
            "joinJitterSeconds": JOIN_JITTER_SECONDS, "askWaitSeconds": ASK_WAIT_SECONDS, "asksPerJoin": ASKS_PER_JOIN,
            "answerPeerSeconds": ANSWER_PEER_SECONDS, "answersPerMinute": ANSWERS_PER_MINUTE,
            "founderAnswersPerMinute": FOUNDER_ANSWERS_PER_MINUTE, "founderRemoveSeconds": FOUNDER_REMOVE_SECONDS,
            "removeDelaySeconds": REMOVE_DELAY_SECONDS, "removeJitterSeconds": REMOVE_JITTER_SECONDS,
            "proofPrefix": PROOF_PREFIX.hex().upper(),
            "whys": {"word": WHY_WORD, "roleAsk": WHY_ROLE, "result": WHY_RESULT},
            "whySizes": {"word": PROOF_SIZES[WHY_WORD], "roleAsk": PROOF_SIZES[WHY_ROLE],
                         "result": PROOF_SIZES[WHY_RESULT]},
            "questionSeconds": QUESTION_SECONDS, "wordCheckSeconds": WORD_CHECK_SECONDS,
            "roleAnswerSeconds": ROLE_ANSWER_SECONDS, "roleAsksPerMinute": ROLE_ASKS_PER_MINUTE,
            "toxRoles": TOX_ROLES, "results": {"%02d" % value: name for value, name in RESULTS.items()},
            "resultWords": RESULT_WORDS, "now": NOW,
        },
        "packets": packet_cases(),
        "reads": checked("reads", read_cases()),
        "take": checked("take", take_cases()),
        "merge": checked("merge", merge_cases()),
        "writeAt": checked("writeAt", write_at_cases()),
        "digest": checked("digest", digest_cases()),
        "limits": checked("limits", limit_cases()),
        "purge": checked("purge", purge_cases()),
        "history": checked("history", history_cases()),
        "join": checked("join", join_cases()),
        "ask": checked("ask", ask_cases()),
        "answer": checked("answer", answer_cases()),
        "rate": checked("rate", rate_cases()),
        "banJoin": checked("banJoin", ban_join_cases()),
        "self": checked("self", self_cases()),
        "sheet": checked("sheet", sheet_cases()),
        "menu": checked("menu", menu_cases()),
        "banList": checked("banList", ban_list_cases()),
        "bans": checked("bans", bans_cases()),
        "questions": checked("questions", question_cases()),
        "roleAsk": checked("roleAsk", role_ask_cases()),
        "word": checked("word", word_cases()),
    }


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("group_moderation_vectors.json"))]
    text = json.dumps(vectors(), ensure_ascii=False, indent=1) + "\n"
    wrong = order_trials()
    if wrong:
        print("rule 16: in %d of %d random cases two devices that met hold different entries" % (wrong, ORDER_TRIALS),
              file=sys.stderr)
        return 1
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_group_moderation_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8", newline="\n") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
