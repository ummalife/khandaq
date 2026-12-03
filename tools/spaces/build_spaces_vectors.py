#!/usr/bin/env python3
"""The shared test vectors of the lock and spaces contract (docs/DESIGN-spaces.md, section 15): how a PIN or a
password is read, the refused PINs, Argon2id, HKDF, XChaCha20-Poly1305, whole vaults, key.bin, the recovery key as
text, the waits after wrong tries, the running clock, the auto-lock and the notification levels. The answers come from
spaces_reference.py, and every case also carries the answer written here by hand (for the KDF and AEAD cases: the
answer of libsodium 1.0.22 when this file was written): the file is written only when the two agree. When a libsodium
is found, every KDF and AEAD case is checked against it too.

    python3 -I build_spaces_vectors.py [--check] [--slow] [FILE]     FILE: spaces_vectors.json next to this script

--slow also runs the pure-Python Argon2id on the cases with the real parameters (3 passes, 64 MiB): about two
minutes and 150 MB on a Mac. Without it those cases rest on the answers written here and, when found, on libsodium.
"""
import hashlib
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import spaces_reference as ref  # noqa: E402

h = bytes.fromhex


def det(label: str, size: int) -> bytes:
    """Bytes a client would draw at random, fixed here by their label."""
    out = b""
    counter = 0
    while len(out) < size:
        out += hashlib.sha256(("khandaq spaces vectors|%s|%d" % (label, counter)).encode()).digest()
        counter += 1
    return out[:size]


# ---- normalize -----------------------------------------------------------------------------------------------------

NORMALIZE = [
    # (typed, length, the PIN read, or None)
    ("123456", 6, "123456"),
    ("0459", 4, "0459"),
    ("\u0665\u0668\u0662\u0660\u0663\u0669", 6, "582039"),
    ("\u06f9\u06f0\u06f7\u06f3\u06f1\u06f5", 6, "907315"),
    ("\uff12\uff10\uff12\uff16", 4, "2026"),
    ("12\u0663\u06f4", 4, "1234"),
    ("12345", 6, None),
    ("1234567", 6, None),
    ("123456", 4, None),
    ("12 34", 4, None),
    ("12a4", 4, None),
    ("\u0967\u0968\u0969\u096a", 4, None),
    ("", 4, None),
]

PASSWORDS = [
    # (typed, UTF-8 the KDF reads, the problem or None)
    ("correct horse 9", "636f727265637420686f7273652039", None),
    ("Caf\u00e9 2026 ok", "436166c3a92032303236206f6b", None),
    ("Cafe\u0301 2026 ok", None, None),
    ("\u041f\u0430\u0440\u043e\u043b\u044c 2026", "d09fd0b0d180d0bed0bbd18c2032303236", None),
    ("\u0642\u0645\u0631 \u0661\u0664 \u0631\u0645\u0636\u0627\u0646", "d982d985d8b120d9a1d9a420d8b1d985d8b6d8a7d986", None),
    (" spaces 1 ", "20737061636573203120", None),
    ("short1", None, "short"),
    # Twelve code points, seven characters.
    ("e\u0301e\u0301e\u0301e\u0301e\u03011a", None, "short"),
    ("onlyletters", None, "weak"),
    ("1234567890", None, "weak"),
    ("", None, "empty"),
]

WEAK = [
    ("0000", "repeated"), ("1111", "repeated"), ("999999", "repeated"), ("1234", "run"), ("6789", "run"),
    ("0123", "run"), ("9876", "run"), ("3210", "run"), ("123456", "run"), ("987654", "run"), ("456789", "run"),
    ("1212", "alternating"), ("1010", "alternating"), ("121212", "alternating"), ("123123", "repeated_half"),
    ("147147", "repeated_half"), ("2580", "common"), ("1004", "common"), ("6969", "alternating"), ("696969", "alternating"),
    ("654321", "run"), ("112233", "common"),
    # Allowed neighbours.
    ("1235", None), ("0001", None), ("1213", None), ("8520", None), ("582039", None), ("907315", None),
    ("123457", None), ("121213", None), ("9870", None), ("2468", None), ("4590", None), ("1122334", "length"),
]

# ---- KDF, HKDF, AEAD -----------------------------------------------------------------------------------------------

# (password bytes, salt, t, m KiB, answer). The first three are small (1 pass, 8 MiB), the last two real.
KDF = [
    (b"123456", bytes(range(16)), 1, 8192, "7e718ad2fb23cc915b2f6381dfdf7271301d622f46d8a98a2732ac97bf6b6930"),
    (b"582039", b"\x5a" * 16, 1, 8192, "ce2c03cc18a4222f5d06a42562e2ba700474f551ec3b174f2e27e44532bcf67d"),
    (h("d09fd0b0d180d0bed0bbd18c2032303236"), b"\xff" * 16, 1, 8192,
     "253f2f440c8d49f87a8bac8b2f0c61fc5ec54d7aa6b054370bc0b9b9d9877537"),
    (b"123456", bytes(range(16)), 3, 65536, "9b0a9f24be07d83998f657d86a216621de37af21b9d3133fab03035e94fd58ec"),
    (h("d982d985d8b120d9a1d9a420d8b1d985d8b6d8a7d986"), bytes(range(16, 32)), 3, 65536,
     "30bf9b562fb1b05452e271190d1f0b059f00408189d40cf3e4fb4af117a31bfc"),
]
# RFC 9106 section 5.3: Argon2id with a secret and associated data, 4 lanes. Not a lock case: it checks the
# reference itself.
RFC9106 = "0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"

HKDF_RFC5869_CASE3 = ("0b" * 22, "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8")
PRIMITIVES = {
    "chacha20_block": ("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", 1,
                       "000000090000004a00000000",
                       "10f1e7e4d13b5915500fdd1fa32071c4c7d1f4c733c068030422aa9ac3d46c4e"),
    "poly1305": ("85d6be7857556d337f4452fe42d506a80103808afb0db2fd4abff6af4149f51b",
                 "Cryptographic Forum Research Group", "a8061dc1305136c6c22b8baf0c0127a9"),
    "hchacha20": ("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f",
                  "000000090000004a0000000031415927",
                  "82413b4227b27bfed30e42508a877d73a0f9e4d58a74a853c12ec41326d3ecdc"),
}

# ---- vaults --------------------------------------------------------------------------------------------------------

# Small parameters so that every client runs every case quickly; a client making a vault keeps the floor of 5.2.
VAULTS = {
    "six": {"format": 6, "t": 1, "m": 1024, "main": "582039", "second": "907315", "recovery": True},
    "four": {"format": 4, "t": 1, "m": 1024, "main": "4590", "second": None, "recovery": False},
    "password": {"format": 0, "t": 2, "m": 256, "main": "\u041c\u043e\u0439 \u043a\u043b\u044e\u0447 2026",
                 "second": None, "recovery": True},
}
# (vault, typed, the slot it opens or None)
UNLOCKS = [
    ("six", "582039", 0), ("six", "907315", 1), ("six", "\u0669\u0660\u0667\u0663\u0661\u0665", 1),
    ("six", "582038", None), ("six", "123456", None), ("four", "4590", 0), ("four", "4591", None),
    ("four", "907315", None), ("password", "\u041c\u043e\u0439 \u043a\u043b\u044e\u0447 2026", 0),
    # The same password typed in NFD: the KDF reads NFC.
    ("password", "\u041c\u043e\u0438\u0306 \u043a\u043b\u044e\u0447 2026", 0),
    ("password", "\u041c\u043e\u0439 \u043a\u043b\u044e\u0447 2027", None),
    ("password", "\u041c\u043e\u0439 \u043a\u043b\u044e\u0447 2026 ", None),
]
# (vault, the slot being set, typed, refused: None, "weak" or "opens_other")
SETS = [
    ("six", 1, "582039", "opens_other"), ("six", 0, "907315", "opens_other"), ("six", 1, "111111", "weak"),
    ("six", 1, "246813", None), ("six", 0, "582039", None), ("four", 1, "4590", "opens_other"),
    ("four", 1, "1234", "weak"), ("four", 1, "7319", None),
]


def make_vault(name: str) -> dict:
    spec = VAULTS[name]
    salt = det(name + " salt", 16)
    head = ref.header(spec["t"], spec["m"], salt, ref.BINDING_NONE, spec["format"])
    spaces = {0: {"kind": ref.KIND_MAIN, "level": 1, "space": bytes(16), "sk": det(name + " sk 0", 32)}}
    if spec["second"]:
        spaces[1] = {"kind": ref.KIND_SECOND, "level": 2, "space": det(name + " space 1", 16),
                     "sk": det(name + " sk 1", 32)}
    typed = {0: spec["main"], 1: spec["second"]}
    slots = {}
    recovery_keys = {}
    for index, space in spaces.items():
        secret = typed_bytes(typed[index], spec["format"])
        x = ref.argon2id(secret, salt, spec["t"], spec["m"])
        plain = ref.slot_plain(space["kind"], space["level"], space["space"], space["sk"])
        slots[(ref.UNLOCK, index)] = ref.seal_slot(head, ref.UNLOCK, index, ref.unlock_key(x, index),
                                                   det("%s nonce u %d" % (name, index), 24), plain)
        if spec["recovery"]:
            recovery = det("%s recovery %d" % (name, index), 16)
            recovery_keys[index] = recovery
            slots[(ref.RECOVERY, index)] = ref.seal_slot(head, ref.RECOVERY, index,
                                                         ref.recovery_slot_key(recovery, index),
                                                         det("%s nonce r %d" % (name, index), 24), plain)
    fillers = {(kind, index): det("%s filler %s %d" % (name, kind.decode(), index), ref.SLOT_SIZE)
               for kind in (ref.UNLOCK, ref.RECOVERY) for index in (0, 1)}
    vault = ref.build_vault(head, slots, fillers)
    return {"bytes": vault, "spaces": spaces, "recovery": recovery_keys, "spec": spec}


def typed_bytes(text: str, input_format: int) -> bytes:
    if input_format:
        pin = ref.normalize_pin(text, input_format)
        if pin is None:
            raise ValueError("a PIN of the vault's length: %r" % text)
        return pin.encode()
    return ref.normalize_password(text)


# ---- recovery keys -------------------------------------------------------------------------------------------------

# A key worked by hand: 16 zero bytes, check byte 0x37 (SHA-256 of them starts 37 47 08 ...), 0x370 in the last
# 10 bits after the 4 zero bits of padding: V (27) and G (16).
RECOVERY_BY_HAND = (bytes(16), "0000-0000-0000-0000-0000-0000-00VG")
RECOVERY_KEYS = [det("recovery text %d" % i, 16) for i in range(3)] + [b"\xff" * 16]


def recovery_reads(text: str) -> list:
    """(typed, the key or None, why) for the text of a key: as a person may type it, and with mistakes."""
    plain = text.replace("-", "")
    swapped = plain.replace("0", "O").replace("1", "L")
    arabic = "".join(chr(0x0660 + int(c)) if c.isdigit() else c for c in plain)
    wrong_last = plain[:-2] + ("0" if plain[-2] != "0" else "1") + plain[-1]
    return [
        (text, True, None),
        (text.lower(), True, None),
        (" ".join(plain[i:i + 4] for i in range(0, 28, 4)), True, None),
        (swapped, True, None),
        (arabic, True, None),
        (plain[:-1], False, "length"),
        (plain + "0", False, "length"),
        (plain[:5] + "U" + plain[6:], False, "character"),
        (wrong_last, False, "check"),
        (plain[:-1] + ("1" if plain[-1] == "0" else "0"), False, "check"),
    ]


# ---- wrong tries, clocks, auto-lock ----------------------------------------------------------------------------------

M, HR = 60, 3600


def wrongs(times):
    return [(at, False) for at in times]


# (name, erase on, [(at, right)], [(accepted, n, wait, erase, remaining)] by hand); at: seconds of running time
DELAY = [
    ("four free, then the steps", False,
     wrongs([0, 1, 2, 3, 4, 40, 110, 420, 1330, 3140, 6750, 10360]),
     [(True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None), (True, 4, 0, False, None),
      (True, 5, 30, False, None), (True, 6, 60, False, None), (True, 7, 300, False, None),
      (True, 8, 900, False, None), (True, 9, 1800, False, None), (True, 10, HR, False, None),
      (True, 11, HR, False, None), (True, 12, HR, False, None)]),
    ("a try during a wait is refused and not counted", False,
     wrongs([0, 1, 2, 3, 4, 10, 33, 34]),
     [(True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None), (True, 4, 0, False, None),
      (True, 5, 30, False, None), (False, 5, 24, False, None), (False, 5, 1, False, None),
      (True, 6, 60, False, None)]),
    ("a right PIN starts the count again", False,
     wrongs([0, 1, 2, 3]) + [(4, True)] + wrongs([5, 6, 7, 8, 9]),
     [(True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None), (True, 4, 0, False, None),
      (True, 0, 0, False, None), (True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None),
      (True, 4, 0, False, None), (True, 5, 30, False, None)]),
    ("the budget: from the 20th wrong try in 24 hours, an hour each", False,
     # Four wrong tries and a right one, five times, an hour apart: n never passes 4, and the 20th wrong try waits
     # an hour, so the right one after it is refused.
     [item for k in range(5) for item in wrongs([k * HR + i for i in range(4)]) + [(k * HR + 4, True)]]
     + wrongs([5 * HR + 10, 6 * HR + 11]),
     [(True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None), (True, 4, 0, False, None),
      (True, 0, 0, False, None)] * 4
     + [(True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None), (True, 4, HR, False, None),
        (False, 4, HR - 1, False, None)]
     + [(True, 5, HR, False, None), (True, 6, HR, False, None)]),
    ("the budget forgets a day", False,
     [item for k in range(4) for item in wrongs([k * 10 + i for i in range(4)]) + [(k * 10 + 4, True)]]
     + wrongs([100, 101, 102, 103, 24 * HR + 200]),
     [r for k in range(4) for r in
      ([(True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None), (True, 4, 0, False, None),
        (True, 0, 0, False, None)])]
     + [(True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None), (True, 4, HR, False, None),
        (True, 5, 30, False, None)]),
    ("erase after ten, said from the seventh", True,
     wrongs([0, 1, 2, 3, 4, 40, 110, 420, 1330, 3140, 3141]),
     [(True, 1, 0, False, None), (True, 2, 0, False, None), (True, 3, 0, False, None), (True, 4, 0, False, None),
      (True, 5, 30, False, None), (True, 6, 60, False, None), (True, 7, 300, False, 3),
      (True, 8, 900, False, 2), (True, 9, 1800, False, 1), (True, 10, HR, True, None),
      (True, 1, 0, False, None)]),
]

# The counter on the device's running time (RunningClock): (do, boot id, monotonic, wall, answer by hand). For a try,
# do is "wrong" or "right" and the answer (accepted, n, wait, erase, remaining, running); for "show" (the lock screen
# shown, or its minute tick) it is (seconds left, running).
W, D, Y = 1800000000, 86400, 365 * 86400


def five_wrong(boot, mono, wall):
    """Five wrong tries a second apart from a running time of 0: the fifth waits 30 s."""
    return [("wrong", boot, mono + i, wall + i, (True, i + 1, 30 if i == 4 else 0, False, None, i)) for i in range(5)]


CLOCKS = [
    ("the same boot: the wall clock moved either way changes nothing", False,
     five_wrong("a", 1000, W)
     + [("show", "a", 1010, W + D, (24, 10)), ("show", "a", 1020, W - D, (14, 20)),
        ("wrong", "a", 1020, W - D, (False, 5, 14, False, None, 20)),
        ("wrong", "a", 1034, W + Y, (True, 6, 60, False, None, 34))]),
    ("a reboot in the middle of a wait keeps what was left", False,
     five_wrong("a", 50, W)
     + [("wrong", "a", 84, W + 34, (True, 6, 60, False, None, 34)),
        ("wrong", "a", 144, W + 94, (True, 7, 300, False, None, 94)),
        ("show", "a", 200, W + 150, (244, 150)), ("show", "a", 260, W + 210, (184, 210)),
        # Off for a year by the wall clock; the new boot's monotonic clock began again.
        ("show", "b", 7, W + Y, (184, 210)),
        ("wrong", "b", 8, W + Y + 1, (False, 7, 183, False, None, 211)),
        ("show", "b", 191, W + Y + 184, (0, 394)),
        ("wrong", "b", 191, W + Y + 184, (True, 8, 900, False, None, 394))]),
    ("reboots and the wall clock moved forward shorten nothing", False,
     five_wrong("a", 0, W)
     + [("wrong", "b", 3, W + 10 * D, (False, 5, 30, False, None, 4)),
        ("wrong", "c", 2, W + 20 * D, (False, 5, 30, False, None, 4)),
        ("wrong", "c", 32, W + 20 * D + 30, (True, 6, 60, False, None, 34))]),
    ("the time since the last write before the device went off does not count", False,
     five_wrong("a", 100, W)
     + [("show", "a", 110, W + 10, (24, 10)),
        # The device ran on to a monotonic 130 with nothing written, and went off.
        ("show", "b", 1, W + 600, (24, 10)), ("show", "b", 25, W + 624, (0, 34))]),
    ("a reboot the boot id misses: a monotonic clock below the start is a new boot", False,
     five_wrong("a", 500, W)
     + [("show", "a", 510, W + 10, (24, 10)), ("show", "a", 20, W + 900, (24, 10)),
        ("show", "a", 44, W + 924, (0, 34))]),
    ("a reboot the boot id misses gives no time the device did not run", False,
     five_wrong("x", 5, W)
     + [("show", "x", 15, W + 10, (24, 10)),
        # The new boot reports the same id, and the app starts at a monotonic 25: 20 s of running time are counted
        # from the start of the count, less than the 10 + 25 the device ran.
        ("show", "x", 25, W + 3 * D, (14, 20)), ("show", "x", 39, W + 3 * D + 14, (0, 34))]),
    ("the budget's day is running time: days off do not count", False,
     [step for k in range(4) for step in
      [("wrong", "a", k * 100 + i, W + k * 100 + i, (True, i + 1, 0, False, None, k * 100 + i)) for i in range(4)]
      + [("right", "a", k * 100 + 4, W + k * 100 + 4, (True, 0, 0, False, None, k * 100 + 4))]]
     + [("wrong", "b", 10, W + 3 * D, (True, 1, 0, False, None, 304)),
        ("wrong", "b", 11, W + 3 * D + 1, (True, 2, 0, False, None, 305)),
        ("wrong", "b", 12, W + 3 * D + 2, (True, 3, 0, False, None, 306)),
        # The 20th wrong try of the last 24 hours of running time.
        ("wrong", "b", 13, W + 3 * D + 3, (True, 4, HR, False, None, 307)),
        ("right", "b", 14, W + 3 * D + 4, (False, 4, HR - 1, False, None, 308)),
        ("show", "b", 3613, W + 3 * D + 3603, (0, 3907)),
        ("right", "b", 3613, W + 3 * D + 3603, (True, 0, 0, False, None, 3907)),
        # A day of running time later every one of them is out of the budget.
        ("wrong", "b", 86710, W + 4 * D + 700, (True, 1, 0, False, None, 87004))]),
    ("the count goes back to 0 only with a right PIN", True,
     five_wrong("a", 0, W)
     + [("wrong", "a", 34, W + 34, (True, 6, 60, False, None, 34)),
        ("wrong", "a", 94, W + 94, (True, 7, 300, False, 3, 94)),
        ("show", "b", 5, W - D, (300, 94)),
        ("wrong", "b", 305, W - D + 300, (True, 8, 900, False, 2, 394)),
        ("right", "b", 1205, W - D + 1200, (True, 0, 0, False, None, 1294)),
        ("wrong", "b", 1206, W - D + 1201, (True, 1, 0, False, None, 1295))]),
]

# (interval, left wall, left mono, now wall, now mono, screen off, lock at screen off, due by hand)
AUTOLOCK = [
    (0, 1000, 50, 1000, 50, False, True, True),
    (60, 1000, 50, 1059, 109, False, True, False),
    (60, 1000, 50, 1060, 110, False, True, True),
    (300, 1000, 50, 1000 + 86400, 60, False, True, True),   # the wall clock forward: locks sooner
    (300, 1000, 50, 1000 - 86400, 400, False, True, True),  # back: the monotonic clock still counts
    (300, 1000, 50, 1000 - 86400, 100, False, True, False),
    (3600, 1000, 50, 1000, 60, True, True, True),
    (3600, 1000, 50, 1000, 60, True, False, False),
    (900, 1000, 50, 1001, None, False, True, True),          # a new boot
    (1800, 1000, 50, 2799, 1849, False, True, False),
]

# ---- notifications -------------------------------------------------------------------------------------------------

# Section 9.2 by hand: level -> event -> (title, body, author, avatar).
NOTIFY = {
    "no_text": {
        "message": ("sender", "new_message", False, "sender"), "group_message": ("group", "new_message", False, "sender"),
        "reaction": ("sender", "new_reaction", False, "sender"),
        "group_reaction": ("group", "new_reaction", False, "sender"),
        "call": ("sender", "incoming_call", False, "sender"), "file": ("sender", "new_file", False, "sender"),
        "group_file": ("group", "new_file", False, "sender"),
    },
    "no_sender": {
        "message": ("khandaq", "text", False, None), "group_message": ("khandaq", "text", False, None),
        "reaction": ("khandaq", "reaction", False, None), "group_reaction": ("khandaq", "reaction", False, None),
        "call": ("khandaq", "incoming_call", False, None), "file": ("khandaq", "file_kind", False, None),
        "group_file": ("khandaq", "file_kind", False, None),
    },
    "normal": {
        "message": ("sender", "text", False, "sender"), "group_message": ("group", "text", True, "sender"),
        "reaction": ("sender", "reaction", False, "sender"), "group_reaction": ("group", "reaction", False, "sender"),
        "call": ("sender", "incoming_call", False, "sender"), "file": ("sender", "file_kind", False, "sender"),
        "group_file": ("group", "file_kind", False, "sender"),
    },
}


# ---- the file --------------------------------------------------------------------------------------------------------

def body(slow: bool):
    wrong = []
    lib = ref.sodium()

    def expect(what, got, want):
        if got != want:
            wrong.append("%s: the reference gives %r, the answer here is %r" % (what, got, want))

    out = {"contract": ref.CONTRACT_VERSION, "source": "tools/spaces/spaces_reference.py",
           "about": "docs/DESIGN-spaces.md section 15. Bytes are lowercase hex; times are seconds."}

    out["normalize"] = []
    for typed, length, pin in NORMALIZE:
        expect("normalize %r" % typed, ref.normalize_pin(typed, length), pin)
        out["normalize"].append({"typed": typed, "length": length, "pin": pin})

    out["passwords"] = []
    for typed, utf8, problem in PASSWORDS:
        got_problem = ref.password_problem(typed)
        expect("password problem %r" % typed, got_problem, problem)
        made = ref.normalize_password(typed).hex()
        if utf8 is not None:
            expect("password bytes %r" % typed, made, utf8)
        out["passwords"].append({"typed": typed, "utf8": made, "problem": problem})
    # NFD and NFC give the same bytes.
    expect("NFD", ref.normalize_password("Cafe\u0301 2026 ok"), ref.normalize_password("Caf\u00e9 2026 ok"))

    out["weak"] = []
    for pin, reason in WEAK:
        if reason == "length":
            try:
                ref.weak_reason(pin)
                wrong.append("weak %s: a PIN of 7 digits is not refused as such" % pin)
            except ValueError:
                pass
            continue
        expect("weak %s" % pin, ref.weak_reason(pin), reason)
        out["weak"].append({"pin": pin, "refused": reason is not None, "reason": reason})

    out["kdf"] = []
    for password, salt, t, m, answer in KDF:
        real = m >= ref.M_FLOOR_KIB
        if lib is not None:
            expect("kdf libsodium %s t=%d m=%d" % (password.hex(), t, m),
                   ref.sodium_argon2id(lib, password, salt, t, m).hex(), answer)
        if not real or slow:
            expect("kdf %s t=%d m=%d" % (password.hex(), t, m), ref.argon2id(password, salt, t, m).hex(), answer)
        out["kdf"].append({"password": password.hex(), "salt": salt.hex(), "t": t, "m": m, "p": 1, "length": 32,
                           "x": answer})
    expect("RFC 9106 Argon2id", ref.argon2id(b"\x01" * 32, b"\x02" * 16, 3, 32, p=4, secret=b"\x03" * 8,
                                             associated=b"\x04" * 12).hex(), RFC9106)

    key, counter, nonce, block = PRIMITIVES["chacha20_block"]
    expect("ChaCha20 block", ref.chacha20_block(h(key), counter, h(nonce)).hex()[:64], block)
    key, text, tag = PRIMITIVES["poly1305"]
    expect("Poly1305", ref.poly1305(h(key), text.encode()).hex(), tag)
    key, nonce, sub = PRIMITIVES["hchacha20"]
    expect("HChaCha20", ref.hchacha20(h(key), h(nonce)).hex(), sub)
    ikm, okm = HKDF_RFC5869_CASE3
    expect("HKDF RFC 5869 case 3", ref.hkdf_sha256(h(ikm), b"", 42).hex(), okm)

    out["hkdf"] = []
    ikm = det("hkdf ikm", 32)
    for label, info in (("unlock", ref.UNLOCK_INFO), ("recovery", ref.RECOVERY_INFO)):
        for index in (0, 1):
            made = ref.hkdf_sha256(ikm, info + bytes([index]))
            out["hkdf"].append({"ikm": ikm.hex(), "info": (info + bytes([index])).hex(), "label": label,
                                "index": index, "okm": made.hex()})
    ikm3, okm3 = HKDF_RFC5869_CASE3
    out["hkdf"].append({"ikm": ikm3, "info": "", "label": "rfc5869 case 3", "index": None, "okm": okm3})

    out["aead"] = []
    for i, (plain, associated) in enumerate(((b"", b""), (det("aead plain", 64), ref.MAGIC + b"\x01"),
                                             (det("aead long", 131), det("aead ad", 41)))):
        key, nonce = det("aead key %d" % i, 32), det("aead nonce %d" % i, 24)
        sealed = ref.xchacha_seal(key, nonce, plain, associated)
        if lib is not None:
            expect("XChaCha20-Poly1305 libsodium %d" % i, ref.sodium_xchacha_seal(lib, key, nonce, plain, associated),
                   sealed)
        expect("XChaCha20-Poly1305 open %d" % i, ref.xchacha_open(key, nonce, sealed, associated), plain)
        tampered = bytes([sealed[0] ^ 1]) + sealed[1:]
        expect("XChaCha20-Poly1305 tampered %d" % i, ref.xchacha_open(key, nonce, tampered, associated), None)
        out["aead"].append({"key": key.hex(), "nonce": nonce.hex(), "associated": associated.hex(),
                            "plain": plain.hex(), "sealed": sealed.hex()})

    vaults = {name: make_vault(name) for name in VAULTS}
    out["vaults"] = {}
    for name, made in vaults.items():
        spec = made["spec"]
        out["vaults"][name] = {
            "bytes": made["bytes"].hex(), "format": spec["format"], "t": spec["t"], "m": spec["m"],
            "spaces": {str(i): {"kind": s["kind"], "level": s["level"], "space": s["space"].hex(), "sk": s["sk"].hex()}
                       for i, s in made["spaces"].items()},
            "recovery": {str(i): ref.recovery_text(k) for i, k in made["recovery"].items()},
        }
        expect("vault %s size" % name, len(made["bytes"]), 456)

    out["unlock"] = []
    for name, typed, slot in UNLOCKS:
        made = vaults[name]
        opened = ref.unlock(made["bytes"], typed_bytes_or_raw(typed, made["spec"]["format"]))
        got = opened["slot"] if opened else None
        expect("unlock %s %r" % (name, typed), got, slot)
        if opened:
            space = made["spaces"][slot]
            expect("unlock %s %r contents" % (name, typed), (opened["kind"], opened["level"], opened["space"],
                                                             opened["sk"]),
                   (space["kind"], space["level"], space["space"], space["sk"]))
        out["unlock"].append({"vault": name, "typed": typed, "slot": slot})

    out["recovery_unlock"] = []
    for name, made in vaults.items():
        for index, key in made["recovery"].items():
            opened = ref.unlock_with_recovery(made["bytes"], key)
            expect("recovery %s %d" % (name, index), opened["slot"] if opened else None, index)
            out["recovery_unlock"].append({"vault": name, "text": ref.recovery_text(key), "slot": index})
        if made["recovery"]:
            stranger = det(name + " not a recovery key", 16)
            expect("recovery %s stranger" % name, ref.unlock_with_recovery(made["bytes"], stranger), None)
            out["recovery_unlock"].append({"vault": name, "text": ref.recovery_text(stranger), "slot": None})

    out["tampered"] = []
    six = vaults["six"]["bytes"]
    for at, value, why in ((35, 0, "input format"), (34, 1, "binding"), (9, 2, "kdf"), (36, 1, "reserved"),
                           (17, six[17] ^ 1, "memory"), (40 + 30, six[70] ^ 1, "slot 0 ciphertext")):
        changed = bytearray(six)
        changed[at] = value
        typed = "582039"
        # With the format byte changed to a password, the same six characters reach the same Argon2id input.
        got = ref.unlock(bytes(changed), typed.encode())
        expect("tampered %s" % why, got, None)
        out["tampered"].append({"vault": "six", "offset": at, "value": value, "typed": typed, "slot": None,
                                "why": why})

    out["set_pin"] = []
    for name, index, typed, refused in SETS:
        made = vaults[name]
        got = ref.pin_refused(made["bytes"], typed_bytes(typed, made["spec"]["format"]), index,
                              made["spec"]["format"])
        expect("set %s %d %s" % (name, index, typed), got, refused)
        out["set_pin"].append({"vault": name, "slot": index, "typed": typed, "refused": refused is not None,
                               "reason": refused})

    out["key_bin"] = []
    for name, made in vaults.items():
        for index, space in made["spaces"].items():
            secret = det("%s profile secret %d" % (name, index), 32)
            nonce = det("%s key nonce %d" % (name, index), 24)
            data = ref.seal_profile_secret(space["sk"], space["space"], nonce, secret)
            expect("key.bin %s %d" % (name, index), ref.open_profile_secret(space["sk"], space["space"], data),
                   secret)
            expect("key.bin %s %d other space" % (name, index),
                   ref.open_profile_secret(space["sk"], det("another space", 16), data), None)
            out["key_bin"].append({"sk": space["sk"].hex(), "space": space["space"].hex(), "secret": secret.hex(),
                                   "nonce": nonce.hex(), "file": data.hex()})

    out["recovery_key"] = []
    key, text = RECOVERY_BY_HAND
    expect("recovery by hand", ref.recovery_text(key), text)
    for key in [RECOVERY_BY_HAND[0]] + RECOVERY_KEYS:
        text = ref.recovery_text(key)
        reads = []
        for typed, ok, why in recovery_reads(text):
            got, got_why = ref.read_recovery(typed)
            expect("recovery read %r" % typed, (got, got_why), (key if ok else None, why))
            reads.append({"typed": typed, "key": key.hex() if ok else None, "why": why})
        out["recovery_key"].append({"key": key.hex(), "text": text, "reads": reads})

    out["delay"] = []
    for name, erase_on, tries, answers in DELAY:
        counter = ref.Tries(erase_on)
        steps = []
        if len(tries) != len(answers):
            wrong.append("delay %s: %d tries, %d answers" % (name, len(tries), len(answers)))
        for (at, right), answer in zip(tries, answers):
            got = counter.attempt(at, right)
            accepted, n, wait, erase, remaining = answer
            expect("delay %s at %d" % (name, at), got,
                   {"accepted": accepted, "n": n, "wait": wait, "erase": erase, "remaining": remaining})
            steps.append(dict(got, at=at, right=right))
        out["delay"].append({"name": name, "erase_on": erase_on, "tries": steps})

    out["clocks"] = []
    for name, erase_on, steps in CLOCKS:
        lock = ref.Lock(erase_on)
        made = []
        for do, boot, mono, wall, answer in steps:
            where = "clocks %s: %s on %s at %d" % (name, do, boot, mono)
            if do == "show":
                got = lock.show(boot, mono, wall)
                left, running = answer
                expect(where, got, {"left": left, "running": running})
            else:
                got = lock.attempt(boot, mono, wall, do == "right")
                accepted, n, wait, erase, remaining, running = answer
                expect(where, got, {"accepted": accepted, "n": n, "wait": wait, "erase": erase,
                                    "remaining": remaining, "running": running})
            made.append(dict(got, do=do, boot=boot, mono=mono, wall=wall))
        out["clocks"].append({"name": name, "erase_on": erase_on, "steps": made})

    out["autolock"] = []
    for interval, left_wall, left_mono, now_wall, now_mono, screen_off, at_off, due in AUTOLOCK:
        expect("autolock %r" % ((interval, left_wall, left_mono, now_wall, now_mono, screen_off, at_off),),
               ref.autolock_due(interval, left_wall, left_mono, now_wall, now_mono, screen_off, at_off), due)
        out["autolock"].append({"interval": interval, "left_wall": left_wall, "left_mono": left_mono,
                                "now_wall": now_wall, "now_mono": now_mono, "screen_off": screen_off,
                                "lock_at_screen_off": at_off, "due": due})

    out["notify"] = []
    for second in (False, True):
        for level in ref.LEVELS:
            for event in ref.EVENTS:
                got = ref.notification(level, event, second)
                if level == "off":
                    expect("notify off %s" % event, got, None)
                else:
                    title, text, author, avatar = NOTIFY[level][event]
                    expect("notify %s %s %s" % (level, event, second), got,
                           {"title": title, "body": text, "author": author, "avatar": avatar,
                            "public": {"title": "khandaq", "body": "new_message"} if second else None})
                out["notify"].append({"level": level, "event": event, "second_space": second, "shown": got})

    text = json.dumps(out, ensure_ascii=False, indent=1, sort_keys=True) + "\n"
    return text, wrong


def typed_bytes_or_raw(text: str, input_format: int) -> bytes:
    """What a client hands the KDF for text typed on a vault of input_format; a PIN that does not read as one is
    tried as its own bytes, which opens nothing."""
    if input_format:
        pin = ref.normalize_pin(text, input_format)
        return (pin if pin is not None else text).encode()
    return ref.normalize_password(text)


def main(argv):
    check = "--check" in argv
    slow = "--slow" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("spaces_vectors.json"))]
    text, wrong = body(slow)
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_spaces_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    print("ok: %s" % ", ".join(files))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
