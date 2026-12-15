#!/usr/bin/env python3
"""The shared test vectors of waking a contact's phone (docs/WAKE.md, NOT-03): the rules of the contract as a reference
implementation, the cases, and wake_vectors.json, which the tests of the clients read.

    python3 -I build_wake_vectors.py [--check] [FILE]     FILE: wake_vectors.json next to this script

"addresses": the bytes of a packet 181 after its id (as UTF-8 text, or "hex" for bytes that are not), and what a client
keeps of them: the kind, the id or route id, the capability; or the rule that refuses them (section 2 of the contract).

"requests": an address, our key and a time, and the body and the signature of the wake under the test secret
(section 4). The body is compared byte for byte.

"answers": an HTTP status (-1: none came) and what it means for the address and the schedule (rule W7).

"schedules": a profile in time (section 3). "start" is the state at 0 ms; "events" change it at their time, before the
check made at that time; the client checks at 0 ms, at every event, and when its own next check falls due, and every
wake it makes takes the next of "answers" at once. "wakes" are the wakes it makes: [time, contact, answer]. A client
that checked more often would make the same wakes; one that slept past a due time would not.

Standard library only.
"""
import hashlib
import hmac
import json
import re
import sys
from pathlib import Path

SECOND = 1_000
MINUTE = 60 * SECOND
HOUR = 60 * MINUTE
DAY = 24 * HOUR

RELAY = "https://push.khandaq.org"
TOKEN_PREFIX = RELAY + "/toxfcm/fcm.php?"
ROUTE_PREFIX = RELAY + "/wake?"
WAKE_URL = RELAY + "/wake"
MAX_BYTES = 1372
ROUTE_RE = re.compile(r"[0-9a-f]{32}")
TOKEN_RE = re.compile(r"[A-Za-z0-9_\-:.]{10,4096}")
CAP_RE = re.compile(r"[A-Za-z0-9_\-]{16,256}")
FORBIDDEN = set("@\\#")

SLOTS_MS = [0, 45 * SECOND, 2 * MINUTE, 5 * MINUTE, 12 * MINUTE, 30 * MINUTE, HOUR, 2 * HOUR, 4 * HOUR, 6 * HOUR]
COALESCE_MS = 45 * SECOND
RETRY_MS = 60 * SECOND
BACKOFF_FIRST_MS = MINUTE
BACKOFF_MAX_MS = 2 * HOUR
ADDRESS_DAYS = 180
CALL_TTL_S = 3600     # W10: what a call's wake asks the push services to keep it for (section 4)

T0 = 1_765_700_000_000  # 14 December 2026, 08:13:20 UTC: the clock of every schedule starts here
TEST_SECRET = "khandaq wake test secret"
OUR_KEY = "7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334"
ROUTE = "0123456789abcdef0123456789abcdef"
TOKEN = "fT3x9aQ_Rk-2:APA91bH.example-token_0123456789"
CAP = "Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0"

TEST_FILES = {
    "desktop": "khandaq-desktop/test/model/airwake_test.cpp",
    "ios": "khandaq-ios/AntidoteTests/WakeVectorsTests.swift",
    "android": "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/WakeVectorsTest.java",
}


# ---------------------------------------------------------------------------------------------- the address

def read_address(raw):
    """(address, refusal): what is kept of the bytes after the id of a packet 181, or why they are refused."""
    if len(raw) == 0 or len(raw) > MAX_BYTES:
        return None, "size"
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError:
        return None, "utf8"
    if any(not (0x21 <= ord(c) <= 0x7E) or c in FORBIDDEN for c in text):
        return None, "character"
    if text.startswith(TOKEN_PREFIX):
        kind = "token"
    elif text.startswith(ROUTE_PREFIX):
        kind = "route"
    else:
        return None, "prefix"
    pairs = {}
    for pair in text[text.index("?") + 1:].split("&"):
        name, eq, value = pair.partition("=")
        if not eq or not name:
            return None, "query"
        if name in pairs:
            return None, "twice"
        pairs[name] = value
    if kind == "token" and ("id" not in pairs or "r" in pairs):
        return None, "shape"
    if kind == "route" and ("r" not in pairs or "id" in pairs):
        return None, "shape"
    if kind == "route":
        name = pairs["r"]
        if not ROUTE_RE.fullmatch(name):
            return None, "route"
    else:
        name = percent_decoded(pairs["id"])
        if name is None or not TOKEN_RE.fullmatch(name):
            return None, "token"
    cap = pairs.get("cap")
    if cap is not None and not CAP_RE.fullmatch(cap):
        return None, "cap"
    return {"kind": kind, "id": name, "cap": cap or ""}, ""


def percent_decoded(value):
    """%XX of two hex digits each, as the relay's query parser reads them; anything else in a % is refused (None)."""
    out = bytearray()
    at = 0
    while at < len(value):
        c = value[at]
        if c == "%":
            pair = value[at + 1:at + 3]
            if len(pair) != 2 or not all(d in "0123456789abcdefABCDEF" for d in pair):
                return None
            out.append(int(pair, 16))
            at += 3
        else:
            out += c.encode("utf-8")
            at += 1
    try:
        return out.decode("utf-8")
    except UnicodeDecodeError:
        return None


# ---------------------------------------------------------------------------------------------- the request

def body(address, sender, preview="", pid="", ttl=0):
    """Section 4: the address, our key, the capability; the preview and its event id when there are both
    (PUSH_PREVIEWS.md); the lifetime of a call's wake (W10) when there is one."""
    first = '"r"' if address["kind"] == "route" else '"token"'
    text = "{" + first + ":" + json.dumps(address["id"]) + ',"sender":' + json.dumps(sender)
    if address["cap"]:
        text += ',"cap":' + json.dumps(address["cap"])
    if preview and pid:
        text += ',"preview":' + json.dumps(preview) + ',"pid":' + json.dumps(pid)
    if ttl:
        text += ',"ttl":' + str(ttl)
    return (text + "}").encode("utf-8")


def signature(secret, address, sender, ts):
    message = (address["id"] + "\n" + sender + "\n" + str(ts)).encode("utf-8")
    return hmac.new(secret.encode("utf-8"), message, hashlib.sha256).hexdigest()


# ---------------------------------------------------------------------------------------------- the answers

def answer_of(status):
    """W7: what an answer means. -1: none came (no network, a timeout, a TLS refused)."""
    if 200 <= status <= 299:
        return "through"
    if status == 429:
        return "address_backoff"
    if status in (401, 403):
        return "profile_backoff"
    if status in (400, 404, 410):
        return "dead"
    if status < 0:
        return "none"
    return "used"


def backoff_ms(strikes):
    return min(BACKOFF_FIRST_MS << min(max(strikes, 1) - 1, 20), BACKOFF_MAX_MS)


def miss_ms(misses):
    """W7: how long the address waits after no answer, counting those in a row: 1 min, doubling, at most 2 h."""
    return min(RETRY_MS << min(max(misses, 1) - 1, 20), BACKOFF_MAX_MS)


def slot_to_send(newest, now, next_slot):
    """The last slot reached since newest, never one missed before it (Android's slotToSend); -1 for none."""
    if next_slot >= len(SLOTS_MS):
        return -1
    age = now - newest
    if age < SLOTS_MS[next_slot]:
        return -1
    slot = next_slot
    while slot + 1 < len(SLOTS_MS) and age >= SLOTS_MS[slot + 1]:
        slot += 1
    return slot


# ---------------------------------------------------------------------------------------------- the schedule

class Contact:
    def __init__(self):
        self.online = False
        self.waiting = 0       # the newest message of ours that waits for them (ms), 0: none
        self.call = 0          # Wait and call runs since (ms), 0: not
        self.address_at = None  # when the address came, None: none
        self.dead = False
        # In memory only (W9): gone at a restart.
        self.newest = 0
        self.next_slot = 0
        self.last_through = None
        # The address's waits (W7), as 429's: a new message does not end them; an answer, a new address or a restart
        # does.
        self.strikes = 0
        self.blocked_until = 0
        self.misses = 0        # no answer, in a row
        self.retry_at = 0


class Plan:
    """The rule of docs/WAKE.md section 3 for one profile."""

    def __init__(self):
        self.contacts = {}
        self.node = False
        self.auth_strikes = 0
        self.auth_until = 0
        self.rings = []        # W10: the contacts a call started to, in order, each for one wake outside the plan

    def restart(self):
        for c in self.contacts.values():
            c.newest = c.next_slot = 0
            c.last_through = None
            c.strikes = c.blocked_until = c.misses = c.retry_at = 0
        self.auth_strikes = self.auth_until = 0

    def usable(self, c, now):
        return c.address_at is not None and not c.dead and now - c.address_at < ADDRESS_DAYS * DAY

    def open_episode(self, c):
        """The newest thing that waits for them, or 0 when the schedule ends (W6)."""
        newest = max(c.waiting, c.call)
        if c.online or newest == 0:
            c.newest = c.next_slot = 0
            return 0
        if newest > c.newest:
            c.newest, c.next_slot = newest, 0
        return newest

    def check(self, now, answers):
        made = []
        for key in sorted(self.contacts):
            c = self.contacts[key]
            if not self.open_episode(c) or not self.node or not self.usable(c, now):
                continue
            if now < self.auth_until or now < c.blocked_until or now < c.retry_at:
                continue
            slot = slot_to_send(c.newest, now, c.next_slot)
            if slot < 0:
                continue
            if c.last_through is not None and now - c.last_through < COALESCE_MS:
                c.next_slot = slot + 1
                continue
            meaning = answer_of(answers.pop(0))
            made.append([now, key, meaning])
            self.take(c, meaning, now, slot)
        # W10: a call that started wakes once, outside the plan, whether they are online or not: our node online
        # and their address usable (W3), no wait of W7 on it. One that cannot go now is dropped. An answer comes at
        # once here, so W8's one in flight per contact never holds one.
        rings, self.rings = self.rings, []
        for key in rings:
            c = self.contacts[key]
            if not self.node or not self.usable(c, now):
                continue
            if now < self.auth_until or now < c.blocked_until or now < c.retry_at:
                continue
            meaning = answer_of(answers.pop(0))
            made.append([now, key, meaning])
            self.take(c, meaning, now, None)
        return made

    def take(self, c, meaning, now, slot):
        """W7 for a wake of the plan's slot, or of none (a wake outside the plan, which moves no slot)."""
        if meaning != "none":
            # An answer: the relay is there, the waits of no answer end.
            c.misses = c.retry_at = 0
        if meaning == "through":
            if slot is not None:
                c.next_slot = slot + 1
            c.last_through, c.strikes = now, 0
            self.auth_strikes = 0
        elif meaning == "used":
            if slot is not None:
                c.next_slot = slot + 1
        elif meaning == "address_backoff":
            c.strikes += 1
            c.blocked_until = now + backoff_ms(c.strikes)
        elif meaning == "profile_backoff":
            self.auth_strikes += 1
            self.auth_until = now + backoff_ms(self.auth_strikes)
        elif meaning == "dead":
            c.dead = True
        else:
            c.misses += 1
            c.retry_at = now + miss_ms(c.misses)

    def next_check(self, now):
        """The earliest time after now at which a check could wake somebody, None for never (until an event)."""
        best = None
        for c in self.contacts.values():
            if c.online or max(c.waiting, c.call) == 0 or not self.node or not self.usable(c, now):
                continue
            if c.newest == 0 or c.next_slot >= len(SLOTS_MS):
                continue
            at = max(c.newest + SLOTS_MS[c.next_slot], c.retry_at, c.blocked_until, self.auth_until)
            at = max(at, now + 1)
            best = at if best is None else min(best, at)
        return best


def apply(plan, event):
    if "restart" in event:
        plan.restart()
        plan.node = False
        return
    if "node" in event:
        plan.node = event["node"]
        return
    c = plan.contacts.setdefault(event["contact"], Contact())
    if "online" in event:
        c.online = event["online"]
    if "waiting" in event:
        c.waiting = event["waiting"]
    if "call" in event:
        c.call = event["call"]
    if event.get("ring"):
        plan.rings.append(event["contact"])
    if "address" in event:
        if event["address"]:
            c.address_at, c.dead = event["t"], False
            c.strikes = c.blocked_until = c.misses = c.retry_at = 0
        else:
            plan.contacts[event["contact"]] = Contact()


def run(schedule):
    plan = Plan()
    plan.node = schedule["start"]["node"]
    for key, state in schedule["start"]["contacts"].items():
        c = plan.contacts.setdefault(key, Contact())
        c.online = state.get("online", False)
        c.waiting = state.get("waiting", 0)
        c.call = state.get("call", 0)
        if state.get("address", True):
            c.address_at = state.get("addressAt", schedule["startMs"])
        c.dead = state.get("dead", False)
    answers = list(schedule["answers"])
    events = sorted(schedule["events"], key=lambda e: e["t"])
    wakes = []
    now, at = schedule["startMs"], 0
    while True:
        while at < len(events) and events[at]["t"] == now:
            apply(plan, events[at])
            at += 1
        wakes += plan.check(now, answers)
        nxt = plan.next_check(now)
        if at < len(events):
            nxt = events[at]["t"] if nxt is None else min(nxt, events[at]["t"])
        if nxt is None or nxt > schedule["endMs"]:
            break
        now = nxt
    return wakes


# ---------------------------------------------------------------------------------------------- the cases

def address_cases():
    t = TOKEN_PREFIX
    r = ROUTE_PREFIX
    return [
        ("a route address with its capability", r + "r=" + ROUTE + "&cap=" + CAP),
        ("a route address without a capability", r + "r=" + ROUTE),
        ("the capability first", r + "cap=" + CAP + "&r=" + ROUTE),
        ("a token address as the phones publish it", t + "id=" + TOKEN + "&cap=" + CAP),
        ("a token address with type=1 first", t + "type=1&id=" + TOKEN),
        ("a from= in the address is kept out of the request", r + "r=" + ROUTE + "&from=" + "AB" * 32),
        ("an unknown name is ignored", r + "r=" + ROUTE + "&v=2"),
        ("a token with percent-escapes is read decoded", t + "id=" + TOKEN.replace(":", "%3A")),
        ("empty", ""),
        ("one byte over the packet", r + "r=" + ROUTE + "&pad=" + "x" * (MAX_BYTES - len(r + "r=" + ROUTE + "&pad=") + 1)),
        ("exactly the packet", r + "r=" + ROUTE + "&pad=" + "x" * (MAX_BYTES - len(r + "r=" + ROUTE + "&pad="))),
        ("http, not https", "http://push.khandaq.org/wake?r=" + ROUTE),
        ("another host", "https://push.khandaq.org.example.com/wake?r=" + ROUTE),
        ("the legacy relay of others", "https://tox.zoff.xyz/toxfcm/fcm.php?id=" + TOKEN),
        ("an upper-case host", "https://PUSH.khandaq.org/wake?r=" + ROUTE),
        ("a port", "https://push.khandaq.org:443/wake?r=" + ROUTE),
        ("a path below", "https://push.khandaq.org/wake/x?r=" + ROUTE),
        ("ntfy", "https://ntfy.sh/khandaq"),
        ("userinfo", "https://push.khandaq.org@evil.example/wake?r=" + ROUTE),
        ("an at sign in the query", r + "r=" + ROUTE + "&x=a@b"),
        ("a backslash", r + "r=" + ROUTE + "&x=a\\b"),
        ("a fragment", r + "r=" + ROUTE + "#x"),
        ("a space", r + "r=" + ROUTE + " "),
        ("a line feed", r + "r=" + ROUTE + "\n"),
        ("a letter outside ASCII", r + "r=" + ROUTE + "&n=é"),
        ("a pair without =", r + "r=" + ROUTE + "&cap"),
        ("an empty name", r + "=x&r=" + ROUTE),
        ("an empty pair", r + "r=" + ROUTE + "&&cap=" + CAP),
        ("r twice", r + "r=" + ROUTE + "&r=" + ROUTE),
        ("cap twice", r + "r=" + ROUTE + "&cap=" + CAP + "&cap=" + CAP),
        ("a route address with an id", r + "r=" + ROUTE + "&id=" + TOKEN),
        ("a token address with r", t + "id=" + TOKEN + "&r=" + ROUTE),
        ("a route address without r", r + "cap=" + CAP),
        ("a token address without id", t + "type=1"),
        ("a route id in upper case", r + "r=" + ROUTE.upper()),
        ("a route id of 31", r + "r=" + ROUTE[:31]),
        ("a route id of 33", r + "r=" + ROUTE + "0"),
        ("a route id with a letter past f", r + "r=" + ROUTE[:31] + "g"),
        ("a token of 9", t + "id=" + TOKEN[:9]),
        ("a token of 10", t + "id=" + TOKEN[:10]),
        ("a plus in a token", t + "id=abc+defghijkl"),
        ("a broken escape", t + "id=" + TOKEN + "%4"),
        ("an escape that is not hex", t + "id=" + TOKEN + "%zz"),
        ("an escape of a line feed", t + "id=" + TOKEN + "%0A"),
        ("an empty capability", r + "r=" + ROUTE + "&cap="),
        ("a capability of 15", r + "r=" + ROUTE + "&cap=" + CAP[:15]),
        ("a capability of 16", r + "r=" + ROUTE + "&cap=" + CAP[:16]),
        ("a capability of 257", r + "r=" + ROUTE + "&cap=" + "A" * 257),
        ("a capability with base64 padding", r + "r=" + ROUTE + "&cap=" + CAP + "="),
        ("a capability with a plus", r + "r=" + ROUTE + "&cap=" + CAP[:20] + "+" + CAP[21:]),
    ]


def address_vectors():
    out = []
    for says, text in address_cases():
        address, refusal = read_address(text.encode("utf-8"))
        entry = {"says": says, "text": text}
        if address:
            entry["address"] = address
        else:
            entry["refused"] = refusal
        out.append(entry)
    out.append({"says": "bytes that are not UTF-8", "hex": (ROUTE_PREFIX.encode() + b"r=\xff").hex(),
                "refused": read_address(ROUTE_PREFIX.encode() + b"r=\xff")[1]})
    return out


def request_vectors():
    out = []
    preview = "AQABAgMEBQYHCAkKC0cuZhE-AbCdEfGh"  # what the relay keeps as a preview: 24 to 1400 of base64url
    pid = "0123456789abcdef0123456789abcdef"
    for says, text, sender, extra in [
        ("a route with its capability", ROUTE_PREFIX + "r=" + ROUTE + "&cap=" + CAP, OUR_KEY, {}),
        ("a route without one", ROUTE_PREFIX + "r=" + ROUTE, OUR_KEY, {}),
        ("a token with its capability", TOKEN_PREFIX + "type=1&id=" + TOKEN + "&cap=" + CAP, OUR_KEY, {}),
        ("a from= of the address is not the sender", ROUTE_PREFIX + "r=" + ROUTE + "&from=" + "AB" * 32, OUR_KEY, {}),
        ("W10: a call's wake with its preview asks for an hour", ROUTE_PREFIX + "r=" + ROUTE + "&cap=" + CAP, OUR_KEY,
         {"preview": preview, "pid": pid, "ttl": CALL_TTL_S}),
        ("W10: a call's wake without a preview asks for its hour all the same", TOKEN_PREFIX + "type=1&id=" + TOKEN,
         OUR_KEY, {"ttl": CALL_TTL_S}),
    ]:
        address, _ = read_address(text.encode("utf-8"))
        ts = 1765700000
        case = {"says": says, "text": text, "sender": sender, "ts": ts, "url": WAKE_URL}
        case.update(extra)
        case.update({"body": body(address, sender, extra.get("preview", ""), extra.get("pid", ""),
                                  extra.get("ttl", 0)).decode("utf-8"),
                     "authorization": "Bearer " + signature(TEST_SECRET, address, sender, ts),
                     "preimage": address["id"] + "\n" + sender + "\n" + str(ts)})
        out.append(case)
    return out


def answer_vectors():
    return [{"status": s, "means": answer_of(s)} for s in (200, 201, 204, 299, 300, 302, 400, 401, 403, 404, 410, 429,
                                                           500, 502, 503, -1)]


def schedule_cases():
    one = {"node": True, "contacts": {"A": {}}}
    cases = []

    def at(value):
        return 0 if value is None else T0 + value

    def case(says, start, events, answers, end):
        """Times are offsets from T0 here; None is "nothing waits". The vectors hold them as epoch milliseconds."""
        start = {"node": start["node"], "contacts": {k: {n: (at(v) if n in ("waiting", "call") else v)
                                                          for n, v in c.items()}
                                                      for k, c in start["contacts"].items()}}
        events = [{n: (T0 + v if n == "t" else at(v) if n in ("waiting", "call") else v) for n, v in e.items()}
                  for e in events]
        cases.append({"says": says, "startMs": T0, "start": start, "events": events, "answers": answers,
                      "endMs": T0 + end})

    case("A message waits: a wake now, then the slots to 6 h, then nothing", one,
         [{"t": 0, "contact": "A", "waiting": 0}], [200] * 12, 8 * HOUR)
    case("They come online at 3 min: the schedule ends", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 3 * MINUTE, "contact": "A", "online": True}], [200] * 12,
         8 * HOUR)
    case("Delivered or cancelled at 3 min: nothing waits, nothing more", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 3 * MINUTE, "contact": "A", "waiting": None}], [200] * 12,
         8 * HOUR)
    case("A new message 10 s after a wake: inside 45 s, skipped; its 45 s slot goes", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 10 * SECOND, "contact": "A", "waiting": 10 * SECOND}],
         [200] * 12, 3 * MINUTE)
    case("A new message 20 min later starts the slots again", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 20 * MINUTE, "contact": "A", "waiting": 20 * MINUTE}],
         [200] * 30, 2 * HOUR)
    case("Our node offline: nothing; back at 3 min: the last slot reached, not the ones missed",
         {"node": False, "contacts": {"A": {}}},
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 3 * MINUTE, "node": True}], [200] * 12, 20 * MINUTE)
    case("Back after 20 min and refused (500): the 12 min slot, then the 30 min slot, never the ones missed",
         {"node": False, "contacts": {"A": {}}},
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 20 * MINUTE, "node": True}], [500, 200, 200], 40 * MINUTE)
    case("No address: nothing", {"node": True, "contacts": {"A": {"address": False}}},
         [{"t": 0, "contact": "A", "waiting": 0}], [200], HOUR)
    case("An address that came at 1 min takes the wake then", {"node": True, "contacts": {"A": {"address": False}}},
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": MINUTE, "contact": "A", "address": True}], [200] * 3,
         3 * MINUTE)
    case("An address older than 180 days wakes nobody", {"node": True, "contacts": {"A": {}}},
         [{"t": ADDRESS_DAYS * DAY, "contact": "A", "waiting": ADDRESS_DAYS * DAY}], [200], ADDRESS_DAYS * DAY + HOUR)
    case("404: the address is dead, nothing more", one, [{"t": 0, "contact": "A", "waiting": 0}], [404, 200],
         HOUR)
    case("410 and 400 too", {"node": True, "contacts": {"A": {}, "B": {}}},
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 0, "contact": "B", "waiting": 0}], [410, 400, 200], HOUR)
    case("A dead address lives again with a new packet 181", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 10 * MINUTE, "contact": "A", "address": True}],
         [404, 200, 200], 15 * MINUTE)
    case("429: this address waits 1 min, then 2, then 4; the slot is kept", one,
         [{"t": 0, "contact": "A", "waiting": 0}], [429, 429, 429, 200, 200], 15 * MINUTE)
    case("429 of one contact does not hold another", {"node": True, "contacts": {"A": {}, "B": {}}},
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 0, "contact": "B", "waiting": 0}], [429] + [200] * 6,
         2 * MINUTE)
    case("401: our signature, not the address: the whole profile waits, the address stays",
         {"node": True, "contacts": {"A": {}, "B": {}}},
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 0, "contact": "B", "waiting": 0}],
         [401, 200, 200, 200, 200], 3 * MINUTE)
    case("403 as 401, doubling", one, [{"t": 0, "contact": "A", "waiting": 0}], [403, 403, 200, 200], 6 * MINUTE)
    case("500: the slot is used", one, [{"t": 0, "contact": "A", "waiting": 0}], [500, 502, 200], 3 * MINUTE)
    case("No answer: again in 1 min, then in 2, the slot kept", one, [{"t": 0, "contact": "A", "waiting": 0}],
         [-1, -1, 200, 200], 3 * MINUTE)
    case("No answer for hours (the relay blocked): the waits double, 1 min to 2 h, and stay at 2 h", one,
         [{"t": 0, "contact": "A", "waiting": 0}], [-1] * 14, 10 * HOUR)
    case("An answer ends the doubling: the next no answer waits 1 min again", one,
         [{"t": 0, "contact": "A", "waiting": 0}], [-1, -1, -1, 500, -1, 200, 200], 20 * MINUTE)
    case("The waits of no answer are the address's, as 429's: a new message waits for them too", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 2 * MINUTE, "contact": "A", "waiting": 2 * MINUTE}],
         [-1, -1, 200, 200, 200], 5 * MINUTE)
    case("A new packet 181 ends the waits of no answer", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 4 * MINUTE, "contact": "A", "address": True}],
         [-1, -1, -1, 200, 200], 6 * MINUTE)
    case("Wait and call wakes as a message does; its end ends it", one,
         [{"t": 0, "contact": "A", "call": 0}, {"t": 4 * MINUTE, "contact": "A", "call": None}], [200] * 12, HOUR)
    case("Wait and call while a message already waits: a new thing, a wake now", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 10 * MINUTE, "contact": "A", "call": 10 * MINUTE}],
         [200] * 12, 13 * MINUTE)
    case("Online contacts are not woken", {"node": True, "contacts": {"A": {"online": True}}},
         [{"t": 0, "contact": "A", "waiting": 0}], [200], HOUR)
    case("They go offline with a message of 5 min without its receipt: its 5 min slot now",
         {"node": True, "contacts": {"A": {"online": True}}},
         [{"t": 5 * MINUTE, "contact": "A", "waiting": 0}, {"t": 5 * MINUTE + SECOND, "contact": "A", "online": False}],
         [200] * 4, 13 * MINUTE)
    case("A restart with a message of 3 days: one wake once our node is online, then nothing",
         {"node": False, "contacts": {"A": {"waiting": 0}}},
         [{"t": 3 * DAY, "restart": True}, {"t": 3 * DAY + 30 * SECOND, "node": True}], [200] * 3, 4 * DAY)
    case("A restart with a message of 20 min: the 12 min slot at once, then 30 min",
         {"node": False, "contacts": {"A": {"waiting": 0}}},
         [{"t": 20 * MINUTE, "restart": True}, {"t": 20 * MINUTE + 5 * SECOND, "node": True}], [200] * 3,
         45 * MINUTE)
    case("The contact removed: nothing more", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": MINUTE, "contact": "A", "address": False}], [200] * 3,
         HOUR)
    case("Two contacts keep their own slots", {"node": True, "contacts": {"A": {}, "B": {}}},
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": MINUTE, "contact": "B", "waiting": MINUTE}], [200] * 8,
         4 * MINUTE)
    online = {"node": True, "contacts": {"A": {"online": True}}}
    case("W10: a call to someone online wakes their phone once, at once", online,
         [{"t": 0, "contact": "A", "ring": True}], [200] * 3, HOUR)
    case("W10: a call while their address waits after no answer wakes nobody; one after the wait does", online,
         [{"t": 0, "contact": "A", "ring": True}, {"t": 30 * SECOND, "contact": "A", "ring": True},
          {"t": 90 * SECOND, "contact": "A", "ring": True}], [-1, 200, 200], HOUR)
    case("W10: a call with our node offline wakes nobody", {"node": False, "contacts": {"A": {"online": True}}},
         [{"t": 0, "contact": "A", "ring": True}], [200], HOUR)
    case("W10: a call to a dead address wakes nobody", {"node": True, "contacts": {"A": {"online": True, "dead": True}}},
         [{"t": 0, "contact": "A", "ring": True}], [200], HOUR)
    case("W10: a call's wake moves no slot, and one that got through counts for W5", one,
         [{"t": 0, "contact": "A", "waiting": 0}, {"t": 10 * SECOND, "contact": "A", "ring": True}], [200] * 6,
         13 * MINUTE)
    return cases


def schedule_vectors():
    out = []
    for case in schedule_cases():
        case = dict(case)
        case["wakes"] = run(case)
        out.append(case)
    return out


def build():
    return {
        "contract": "docs/WAKE.md",
        "relay": RELAY,
        "maxBytes": MAX_BYTES,
        "slotsMs": SLOTS_MS,
        "coalesceMs": COALESCE_MS,
        "retryMs": RETRY_MS,
        "backoffFirstMs": BACKOFF_FIRST_MS,
        "backoffMaxMs": BACKOFF_MAX_MS,
        "addressDays": ADDRESS_DAYS,
        "callTtlS": CALL_TTL_S,
        "testSecret": TEST_SECRET,
        "tests": TEST_FILES,
        "addresses": address_vectors(),
        "requests": request_vectors(),
        "answers": answer_vectors(),
        "schedules": schedule_vectors(),
    }


def main(argv):
    check = "--check" in argv
    paths = [a for a in argv if not a.startswith("--")]
    path = Path(paths[0]) if paths else Path(__file__).with_name("wake_vectors.json")
    text = json.dumps(build(), ensure_ascii=False, indent=1) + "\n"
    if check:
        if path.read_text(encoding="utf-8") != text:
            print(f"{path} is not what {Path(__file__).name} makes: run it again")
            return 1
        root = Path(__file__).resolve().parents[2]
        for client, test in TEST_FILES.items():
            if not (root / test).is_file():
                print(f"{client}: {test} is missing")
                return 1
        print(f"{path}: as made, {len(build()['schedules'])} schedules")
        return 0
    path.write_text(text, encoding="utf-8")
    print(f"wrote {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
