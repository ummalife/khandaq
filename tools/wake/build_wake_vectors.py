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

R2, which address a phone gives (section 2.1), in five more:

"routeAbility": the bytes of a packet 190/04, its id first, and what they say (P1): true, false or null (nothing).

"addressChoice": a space, its level, a friend's wakesRoute, whether a route id is held and whether the last request for
one failed, and what packet 181 carries to that friend (P4): "route", "token", "none" (no address) or "keep" (nothing
new).

"giving": one space in time (P3, P5): its friends come online, send 190/04 and go; the space gets a route id, a new
token, a request for a route id that failed ("routeFailed"), or the level Off. "sent" are the packets 181 it sends:
[time, friend, "route" or "token"]. The 10 s of a friend that came online end before anything else that happens at
that moment.

"routeKeeping": the route id of one space in time (P6): "requests" are the calls it makes, [time, "new", "refresh" or
"revoke", the status it took from "answers"]. "new" is the challenge and POST /route as one call. "told" is what the
calls tell the space's giving (P5): [time, "route"] for a new route id, [time, "routeFailed"] for a request for one
that failed in any way.

"placing": a wake that came to a phone, by the levels of its two spaces and the key its preview opens under, and what
the phone shows of it (P9).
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
ROUTE_PACKET = bytes([0xBE, 0x04, 0x01])  # P1: packet 190/04, version 1, then one byte of abilities
WAKES_ROUTE = 0x01                        # P1: bit 0, the friend wakes a route address of our relay
ABILITY_WAIT_MS = 10 * SECOND             # P3, P5: how long a friend that came online has to send 190/04
ROUTE_REFRESH_DAYS = 30                   # P6: a route id made or refreshed longer ago is refreshed at a start
LEVELS = ("off", "no_text", "no_sender", "normal")  # DESIGN-spaces.md 9.2, as tools/spaces names them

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


# ---------------------------------------------------------------------------------------------- R2 (section 2.1)

def read_route_ability(packet):
    """P1: what a packet 190/04 says, its id first: True (it wakes a route address), False (it does not), None for any
    other length or version (nothing: what was kept stays)."""
    if len(packet) != 4 or packet[:3] != ROUTE_PACKET:
        return None
    return bool(packet[3] & WAKES_ROUTE)


def address_choice(space, off, wakes_route, route_held, route_failed):
    """P4: what packet 181 carries to a friend: "route", "token", "none" (no address) or "keep" (nothing new: the
    friend keeps the address it has while a request for a route id is under way). Only "route" and "token" send a
    packet. route_failed: the last request for a route id failed, in any way, and none is held since."""
    if off:
        return "none"
    if wakes_route and route_held:
        return "route"
    if space == "second":
        return "none"
    if not wakes_route:
        return "token"
    return "token" if route_failed else "keep"


class Friend:
    def __init__(self, wakes_route=False):
        self.wakes_route = wakes_route
        self.online = False
        self.confirmed = False   # a 190/04 with bit 0 came since its link came up
        self.deferred = False    # its packet 181 of this connection waits for its 190/04
        self.ends = None         # when its 10 s end


class Giving:
    """P3 and P5 for one space: when packet 181 goes to each friend, and with which address (P4)."""

    def __init__(self, start):
        self.space = start["space"]
        self.off = start.get("off", False)
        self.route_held = start.get("routeHeld", False)
        self.route_failed = start.get("routeFailed", False)
        self.friends = {key: Friend(state.get("wakesRoute", False)) for key, state in start["friends"].items()}
        self.sent = []

    def give(self, now, key):
        friend = self.friends[key]
        kind = address_choice(self.space, self.off, friend.wakes_route, self.route_held, self.route_failed)
        friend.deferred = False
        if kind in ("route", "token"):
            self.sent.append([now, key, kind])

    def to_everyone(self, now, only_wakes_route):
        for key in sorted(self.friends):
            friend = self.friends[key]
            if friend.online and not friend.deferred and (friend.wakes_route or not only_wakes_route):
                self.give(now, key)

    def wakes_route_now(self, now, key, wakes):
        friend = self.friends[key]
        was = friend.wakes_route
        friend.wakes_route = wakes
        if was != wakes or friend.deferred:
            self.give(now, key)

    def end_waits(self, now):
        """The 10 s of each friend that came online, ending now: without a 190/04 with bit 0, wakesRoute is cleared."""
        for key in sorted(self.friends):
            friend = self.friends[key]
            if friend.online and friend.ends == now:
                friend.ends = None
                if not friend.confirmed:
                    self.wakes_route_now(now, key, False)

    def apply(self, now, event):
        if "friend" in event:
            key = event["friend"]
            friend = self.friends.setdefault(key, Friend())
            if "online" in event:
                friend.online = event["online"]
                friend.confirmed = False
                friend.ends = now + ABILITY_WAIT_MS if friend.online else None
                friend.deferred = friend.online and not friend.wakes_route
                if friend.online and friend.wakes_route:
                    self.give(now, key)
            if "ability" in event and friend.online:
                says = read_route_ability(bytes.fromhex(event["ability"]))
                if says is None:
                    return
                friend.confirmed = friend.confirmed or says
                if not says:
                    friend.ends = None
                self.wakes_route_now(now, key, says)
            return
        if event.get("route"):
            self.route_held, self.route_failed = True, False
            self.to_everyone(now, only_wakes_route=True)
        if event.get("token"):
            # The route id named the old token; a new one is asked for at once (P6), and is under way.
            self.route_held, self.route_failed = False, False
            self.to_everyone(now, only_wakes_route=False)
        if event.get("routeFailed") and (self.route_held or not self.route_failed):
            # The first failure since a route id was held or asked for: the token address to the friends that
            # wake routes; a failure after it changes nothing they hold.
            self.route_held, self.route_failed = False, True
            self.to_everyone(now, only_wakes_route=True)
        if "off" in event:
            self.off = event["off"]
            if self.off:
                self.route_held = False

    def next_end(self):
        ends = [f.ends for f in self.friends.values() if f.online and f.ends is not None]
        return min(ends) if ends else None


def run_giving(case):
    giving = Giving(case["start"])
    events = sorted(case["events"], key=lambda e: e["t"])
    now, at = 0, 0
    while True:
        giving.end_waits(now)
        while at < len(events) and events[at]["t"] == now:
            giving.apply(now, events[at])
            at += 1
        nxt = giving.next_end()
        if at < len(events):
            nxt = events[at]["t"] if nxt is None else min(nxt, events[at]["t"])
        if nxt is None or nxt > case["endMs"]:
            break
        now = nxt
    return giving.sent


class RouteKeeper:
    """P6 for one space: when it asks the relay for its route id, refreshes it and revokes it."""

    def __init__(self, start):
        self.space = start["space"]
        self.token = start.get("token", True)
        self.off = start.get("off", False)
        self.main_off = start.get("mainOff", False)
        self.route_at = start.get("routeAt")   # when the route id held was made or refreshed; None: none held
        self.capability = self.route_at is not None or start.get("capability", False)
        self.routes_unknown = False
        self.refresh_due = False
        self.revoke_due = False
        self.misses = 0
        self.retry_at = 0

    def closed(self):
        """Off, or the second space while the main space is at Off (no token on the device until R3)."""
        return self.off or (self.space == "second" and self.main_off)

    def wait(self, now):
        self.misses += 1
        self.retry_at = now + miss_ms(self.misses)

    def answered(self):
        self.misses, self.retry_at = 0, 0

    def step(self, now, answers):
        if now < self.retry_at:
            return None
        if self.closed():
            if not self.revoke_due:
                return None
            status = answers.pop(0)
            if 200 <= status <= 299:
                self.revoke_due = False
                self.answered()
            else:
                self.wait(now)
            return [now, "revoke", status]
        if not self.token or self.routes_unknown:
            return None
        if self.route_at is None:
            status = answers.pop(0)
            self.capability = True
            if 200 <= status <= 299:
                self.route_at = now
                self.answered()
            elif status in (404, 501):
                self.routes_unknown = True
                self.answered()
            else:
                self.wait(now)
            return [now, "new", status]
        if self.refresh_due:
            status = answers.pop(0)
            if 200 <= status <= 299:
                self.route_at, self.refresh_due = now, False
                self.answered()
            elif status == 404:
                self.route_at, self.refresh_due = None, False
                self.answered()
            else:
                self.wait(now)
            return [now, "refresh", status]
        return None

    def check(self, now, answers):
        out = []
        while True:
            request = self.step(now, answers)
            if request is None:
                return out
            out.append(request)

    def close(self):
        self.revoke_due = self.capability
        self.route_at, self.refresh_due = None, False
        self.answered()

    def apply(self, now, event):
        was_closed = self.closed()
        if event.get("start"):
            self.routes_unknown = False
            self.answered()
            if self.route_at is not None and now - self.route_at > ROUTE_REFRESH_DAYS * DAY:
                self.refresh_due = True
        if "token" in event:
            self.token = event["token"]
            self.route_at, self.refresh_due = None, False
            self.answered()
        if "off" in event:
            self.off = event["off"]
        if "mainOff" in event:
            self.main_off = event["mainOff"]
        if self.closed() and not was_closed:
            self.close()
        elif was_closed and not self.closed():
            self.revoke_due = False
            self.answered()


def told_of(requests):
    """P5: what the calls of P6 tell the space's giving: a new route id that came ("route"), or a request for one
    that failed in any way ("routeFailed": no answer, a 5xx, 400, 403, no nonce, 404 or 501). A refresh tells
    nothing: one answered 404 is followed at once by a request for a new route id, whose answer tells; a revoke
    tells nothing either."""
    return [[t, "route" if 200 <= status <= 299 else "routeFailed"] for t, kind, status in requests if kind == "new"]


def run_keeping(case):
    keeper = RouteKeeper(case["start"])
    answers = list(case["answers"])
    events = sorted(case["events"], key=lambda e: e["t"])
    out = []
    now, at = case["startMs"], 0
    while True:
        while at < len(events) and events[at]["t"] == now:
            keeper.apply(now, events[at])
            at += 1
        out += keeper.check(now, answers)
        nxt = keeper.retry_at if keeper.retry_at > now else None
        if at < len(events):
            nxt = events[at]["t"] if nxt is None else min(nxt, events[at]["t"])
        if nxt is None or nxt > case["endMs"]:
            break
        now = nxt
    return out


def place_wake(main_level, second_level, opens_under):
    """P9: what a phone shows of a wake. main_level and second_level are the levels of its spaces (second_level None:
    no second space); opens_under is the space whose key M opens the wake's preview, None when it has none or none
    opens it. "main" and "second": shown by that space's level with its preview; "generic-main": the generic text, as
    a wake without a preview shows today, by the main space's rules; "generic-second": the generic text as the second
    space's notification (its neutral channel, private on the lock screen, no badge); "nothing"."""
    if opens_under == "main":
        return "nothing" if main_level == "off" else "main"
    if opens_under == "second":
        return "nothing" if second_level in (None, "off") else "second"
    if second_level is None:
        return "nothing" if main_level == "off" else "generic-main"
    if main_level == "off" and second_level == "off":
        return "nothing"
    if main_level == "off":
        return "generic-second"
    if second_level == "off":
        return "generic-main"
    return "generic-second"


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


def route_ability_vectors():
    packets = ["BE040101", "BE0401FF", "BE040103", "BE040100", "BE0401FE", "BE0401", "BE04010100", "BE040201",
               "BE04", "BE030101", "BF040101"]
    return [{"packet": p, "wakesRoute": read_route_ability(bytes.fromhex(p))} for p in packets]


def address_choice_vectors():
    out = []
    for space in ("main", "second"):
        for off in (False, True):
            for wakes_route in (False, True):
                for route_held in (False, True):
                    for route_failed in (False, True):
                        if route_held and route_failed:
                            continue
                        out.append({"space": space, "off": off, "wakesRoute": wakes_route, "routeHeld": route_held,
                                    "routeFailed": route_failed,
                                    "gives": address_choice(space, off, wakes_route, route_held, route_failed)})
    return out


def giving_cases():
    s = SECOND
    main = {"space": "main", "routeHeld": True, "friends": {"F": {}}}
    cases = []

    def case(says, start, events, end):
        cases.append({"says": says, "start": start, "events": events, "endMs": end})

    case("A friend on a build with 190/04: its bit 0 at 2 s, the route address at once", main,
         [{"t": 0, "friend": "F", "online": True}, {"t": 2 * s, "friend": "F", "ability": "BE040101"}], 30 * s)
    case("A friend that sends no 190/04: the token address 10 s after it came online", main,
         [{"t": 0, "friend": "F", "online": True}], 30 * s)
    case("A friend that says it does not wake routes: the token address at once", main,
         [{"t": 0, "friend": "F", "online": True}, {"t": 3 * s, "friend": "F", "ability": "BE040100"}], 30 * s)
    case("A packet 190/04 of another length or version changes nothing: the token address at 10 s", main,
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE04010100"},
          {"t": 2 * s, "friend": "F", "ability": "BE040201"}], 30 * s)
    case("A 190/04 at exactly 10 s comes after the 10 s: the token address, then the route address", main,
         [{"t": 0, "friend": "F", "online": True}, {"t": 10 * s, "friend": "F", "ability": "BE040101"}], 30 * s)
    case("wakesRoute kept from before: the route address at once, and its 190/04 confirms it",
         {"space": "main", "routeHeld": True, "friends": {"F": {"wakesRoute": True}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE040101"}], 30 * s)
    case("wakesRoute kept from before, gone back to a build without 190/04: the token address 10 s later",
         {"space": "main", "routeHeld": True, "friends": {"F": {"wakesRoute": True}}},
         [{"t": 0, "friend": "F", "online": True}], 30 * s)
    case("wakesRoute kept, the bit cleared at 4 s: the token address at once, nothing more at 10 s",
         {"space": "main", "routeHeld": True, "friends": {"F": {"wakesRoute": True}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 4 * s, "friend": "F", "ability": "BE040100"}], 30 * s)
    case("It goes offline within its 10 s: nothing goes", main,
         [{"t": 0, "friend": "F", "online": True}, {"t": 5 * s, "friend": "F", "online": False}], 30 * s)
    case("No route id held yet: a friend with bit 0 keeps what it has until the route id comes",
         {"space": "main", "friends": {"F": {}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE040101"},
          {"t": 20 * s, "route": True}], 30 * s)
    case("A request for a route id fails: the token address to a friend with bit 0, the route address when one comes",
         {"space": "main", "friends": {"F": {}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE040101"},
          {"t": 5 * s, "routeFailed": True}, {"t": 20 * s, "route": True}], 30 * s)
    case("A route id lost (a refresh answered 404, no new one given): the token address once, the route id later",
         main,
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE040101"},
          {"t": 20 * s, "routeFailed": True}, {"t": 40 * s, "routeFailed": True}, {"t": 60 * s, "route": True}],
         90 * s)
    case("After a failure a friend that comes online with wakesRoute gets the token address at once",
         {"space": "main", "routeFailed": True, "friends": {"F": {"wakesRoute": True}, "G": {}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 0, "friend": "G", "online": True},
          {"t": 1 * s, "friend": "F", "ability": "BE040101"}, {"t": 30 * s, "route": True}], 60 * s)
    case("A new token after a failure: a request is under way again, a friend with wakesRoute gets nothing new",
         {"space": "main", "routeFailed": True, "friends": {"F": {"wakesRoute": True}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE040101"},
          {"t": 10 * s, "token": True}, {"t": 20 * s, "route": True}], 30 * s)
    case("A new route id at 60 s goes to every online friend with wakesRoute, and to no other",
         {"space": "main", "routeHeld": True, "friends": {"F": {}, "G": {}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 0, "friend": "G", "online": True},
          {"t": 1 * s, "friend": "F", "ability": "BE040101"}, {"t": 1 * s, "friend": "G", "ability": "BE040100"},
          {"t": 60 * s, "route": True}], 90 * s)
    case("A new token: its address to a friend without wakesRoute; one with it waits for the new route id",
         {"space": "main", "routeHeld": True, "friends": {"F": {}, "G": {}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 0, "friend": "G", "online": True},
          {"t": 1 * s, "friend": "F", "ability": "BE040101"}, {"t": 1 * s, "friend": "G", "ability": "BE040100"},
          {"t": 60 * s, "token": True}, {"t": 70 * s, "route": True}], 90 * s)
    case("At Off nothing goes, to anyone", {"space": "main", "off": True, "friends": {"F": {}, "G": {}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 0, "friend": "G", "online": True},
          {"t": 1 * s, "friend": "F", "ability": "BE040101"}], 30 * s)
    case("Off while online: nothing more goes, the route id is gone with the token", main,
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE040101"},
          {"t": 20 * s, "off": True}, {"t": 25 * s, "route": True}], 30 * s)
    case("The second space: the route address to a friend with bit 0, nothing to one without",
         {"space": "second", "routeHeld": True, "friends": {"F": {}, "G": {}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 0, "friend": "G", "online": True},
          {"t": 1 * s, "friend": "F", "ability": "BE040101"}], 30 * s)
    case("The second space without a route id: nothing, whatever the friend says",
         {"space": "second", "routeFailed": True, "friends": {"F": {}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE040101"}], 30 * s)
    case("The second space: a friend that clears its bit is given nothing more",
         {"space": "second", "routeHeld": True, "friends": {"F": {"wakesRoute": True}}},
         [{"t": 0, "friend": "F", "online": True}, {"t": 2 * s, "friend": "F", "ability": "BE040100"},
          {"t": 30 * s, "route": True}], 60 * s)
    case("A friend that comes back online goes through its 10 s again", main,
         [{"t": 0, "friend": "F", "online": True}, {"t": 1 * s, "friend": "F", "ability": "BE040101"},
          {"t": 60 * s, "friend": "F", "online": False}, {"t": 120 * s, "friend": "F", "online": True}], 180 * s)
    return cases


def giving_vectors():
    out = []
    for case in giving_cases():
        case = dict(case)
        case["sent"] = run_giving(case)
        out.append(case)
    return out


def keeping_cases():
    cases = []

    def case(says, start, events, answers, end):
        start = dict(start)
        if start.get("routeAt") is not None:
            start["routeAt"] = T0 + start["routeAt"]
        cases.append({"says": says, "startMs": T0, "start": start,
                      "events": [{n: (T0 + v if n == "t" else v) for n, v in e.items()} for e in events],
                      "answers": answers, "endMs": T0 + end})

    main = {"space": "main"}
    case("A token and no route id: a new one at once", main, [{"t": 0, "start": True}], [200], HOUR)
    case("No answer, then 5xx, then a challenge refused: asked again 1 min later, doubling", main,
         [{"t": 0, "start": True}], [-1, 503, 403, 400, 200], 4 * HOUR)
    case("The waits stop at 2 h", main, [{"t": 0, "start": True}], [-1] * 9 + [200], 16 * HOUR)
    for status, why in ((-1, "no answer, or no nonce within 30 s"), (503, "a 5xx"), (400, "a challenge refused, 400"),
                        (403, "a challenge refused, 403")):
        case("A new route id fails by " + why + ": told it failed, then the route id 1 min later", main,
             [{"t": 0, "start": True}], [status, 200], HOUR)
    case("A relay without routes (404): told it failed, and the route id the next start gets", main,
         [{"t": 0, "start": True}, {"t": DAY, "start": True}], [404, 200], 2 * DAY)
    case("A route id lost: a refresh answered 404, the new one refused, then given",
         {"space": "main", "routeAt": -40 * DAY},
         [{"t": 0, "start": True}], [404, 503, 200], HOUR)
    case("A start ends a wait: what waited is asked at once", main,
         [{"t": 0, "start": True}, {"t": 30 * SECOND, "start": True}], [503, 200], HOUR)
    case("A relay that knows no routes (404 or 501): asked again at the next start only", main,
         [{"t": 0, "start": True}, {"t": DAY, "start": True}], [501, 200], 2 * DAY)
    case("No token: nothing is asked", {"space": "main", "token": False}, [{"t": 0, "start": True}], [200], HOUR)
    case("A route id of 31 days is refreshed at a start", {"space": "main", "routeAt": -31 * DAY},
         [{"t": 0, "start": True}], [200], HOUR)
    case("A route id of 29 days is not", {"space": "main", "routeAt": -29 * DAY}, [{"t": 0, "start": True}], [200],
         HOUR)
    case("A refresh answered 404: a new route id at once", {"space": "main", "routeAt": -40 * DAY},
         [{"t": 0, "start": True}], [404, 200], HOUR)
    case("A refresh without an answer is asked again 1 min later", {"space": "main", "routeAt": -40 * DAY},
         [{"t": 0, "start": True}], [-1, 200], HOUR)
    case("A refresh is asked only at a start, however old the route id grows",
         {"space": "main", "routeAt": -29 * DAY}, [{"t": 0, "start": True}], [200], 5 * DAY)
    case("The token changes: the route id is dropped and a new one asked at once", {"space": "main", "routeAt": 0},
         [{"t": HOUR, "token": True}], [200], 2 * HOUR)
    case("Off: the route id is revoked, and nothing else is asked", {"space": "main", "routeAt": 0},
         [{"t": HOUR, "off": True, "token": False}], [200], 2 * HOUR)
    case("Off with no answer to the revoke: asked again 1 min later, doubling, while Off",
         {"space": "main", "routeAt": 0}, [{"t": HOUR, "off": True, "token": False}], [-1, 500, 200], 3 * HOUR)
    case("Off while a new route id was asked and no answer came: revoked all the same", main,
         [{"t": 0, "start": True}, {"t": 30 * SECOND, "off": True, "token": False}], [-1, 200], HOUR)
    case("Off before any route id was ever asked: nothing to revoke", {"space": "main", "token": False, "off": True},
         [{"t": 0, "start": True}], [200], HOUR)
    case("Leaving Off: a new token, then a new route id", {"space": "main", "off": True, "token": False},
         [{"t": 0, "start": True}, {"t": HOUR, "off": False}, {"t": HOUR + 5 * SECOND, "token": True}], [200],
         2 * HOUR)
    case("Leaving Off while a revoke waits: it is dropped, the new route id replaces the old",
         {"space": "main", "routeAt": 0},
         [{"t": HOUR, "off": True, "token": False}, {"t": HOUR + 30 * SECOND, "off": False},
          {"t": HOUR + 40 * SECOND, "token": True}], [-1, 200], 3 * HOUR)
    case("The second space while the main space is at Off: its route id is revoked, none asked",
         {"space": "second", "routeAt": 0}, [{"t": HOUR, "mainOff": True, "token": False}], [200], 2 * HOUR)
    case("The second space at Off: revoked, while the main space keeps its own",
         {"space": "second", "routeAt": 0}, [{"t": HOUR, "off": True}], [200], 2 * HOUR)
    return cases


def keeping_vectors():
    out = []
    for case in keeping_cases():
        case = dict(case)
        case["requests"] = run_keeping(case)
        case["told"] = told_of(case["requests"])
        out.append(case)
    return out


def placing_vectors():
    out = []
    for main_level in LEVELS:
        for second_level in (None,) + LEVELS:
            for opens_under in (None, "main", "second"):
                out.append({"main": main_level, "second": second_level, "opensUnder": opens_under,
                            "shows": place_wake(main_level, second_level, opens_under)})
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
        "abilityWaitMs": ABILITY_WAIT_MS,
        "routeRefreshDays": ROUTE_REFRESH_DAYS,
        "routeAbility": route_ability_vectors(),
        "addressChoice": address_choice_vectors(),
        "giving": giving_vectors(),
        "routeKeeping": keeping_vectors(),
        "placing": placing_vectors(),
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
