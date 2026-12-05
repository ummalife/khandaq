#!/usr/bin/env python3
"""Khandaq lock and spaces contract (docs/DESIGN-spaces.md): the reference the clients are ported from.

Every rule a client applies to the lock lives here once: how a PIN or password is read (normalize), which PINs are
refused, the key derivation (Argon2id), the slot keys (HKDF), the vault of 456 bytes and its slots
(XChaCha20-Poly1305), the recovery key as text, the waits after wrong tries, the auto-lock, and what a notification
shows at each level. spaces_vectors.json (build_spaces_vectors.py) is made from these functions and run by the tests
of the desktop, Android and iOS clients.

Standard library only. Argon2id (RFC 9106) is written out on hashlib.blake2b, and ChaCha20, Poly1305 and HChaCha20
(RFC 8439, draft-irtf-cfrg-xchacha) by hand, so that the vectors do not rest on the library the clients use. When a
libsodium is found (sodium() below), build_spaces_vectors.py checks every KDF and AEAD case against it as well.
The binding of section 5.3 runs in hardware and has no vectors: here it is always "none", Y = X.
"""
from __future__ import annotations

import array
import ctypes
import ctypes.util
import hashlib
import hmac
import struct
import unicodedata
from typing import Optional

CONTRACT_VERSION = 1

# ---- reading what is typed (section 5.2) ------------------------------------------------------------------------

PIN_LENGTHS = (4, 6)
PASSWORD_FORMAT = 0
PASSWORD_MIN_LENGTH = 8
# The digit blocks a PIN may be typed in, beside ASCII: Arabic-Indic, Extended Arabic-Indic and fullwidth.
DIGIT_BLOCKS = (0x0660, 0x06F0, 0xFF10)


def ascii_digit(ch: str) -> Optional[str]:
    """The ASCII digit ch stands for, when it is one of the digits a PIN takes; else None."""
    code = ord(ch)
    if 0x30 <= code <= 0x39:
        return ch
    for zero in DIGIT_BLOCKS:
        if zero <= code <= zero + 9:
            return chr(0x30 + code - zero)
    return None


def normalize_pin(text: str, length: int) -> Optional[str]:
    """A PIN as the vault reads it: exactly `length` ASCII digits. None for anything else, which the keypad cannot
    give and a desktop keyboard's other keys never add."""
    if length not in PIN_LENGTHS:
        raise ValueError("a PIN has 4 or 6 digits")
    digits = []
    for ch in text:
        digit = ascii_digit(ch)
        if digit is None:
            return None
        digits.append(digit)
    return "".join(digits) if len(digits) == length else None


def visible_length(text: str) -> int:
    """What a person counts as characters, as the desktop's rule does with grapheme clusters. Python has no grapheme
    segmentation: marks, a zero-width joiner with what it joins, variation selectors and skin tones are not counted,
    and two regional indicators make one flag. The vectors keep to text where this and Unicode agree."""
    count = 0
    joined = False
    flag_half = False
    for ch in text:
        code = ord(ch)
        if joined:
            joined = False
            continue
        if code == 0x200D:
            joined = True
            continue
        if unicodedata.category(ch) in ("Mn", "Me", "Mc") or 0xFE00 <= code <= 0xFE0F or 0x1F3FB <= code <= 0x1F3FF:
            continue
        if 0x1F1E6 <= code <= 0x1F1FF:
            flag_half = not flag_half
            if not flag_half:
                continue
        count += 1
    return count


def password_problem(text: str) -> Optional[str]:
    """Why a new password is refused: "empty", "short" (fewer than 8 characters seen) or "weak" (no letter or no
    digit); None when it is accepted. The desktop's rule (airstart.cpp newPasswordProblem), on every client."""
    if not text:
        return "empty"
    if visible_length(text) < PASSWORD_MIN_LENGTH:
        return "short"
    letter = any(unicodedata.category(ch).startswith("L") for ch in text)
    digit = any(unicodedata.category(ch) == "Nd" for ch in text)
    return None if letter and digit else "weak"


def normalize_password(text: str) -> bytes:
    """A password as the KDF reads it: NFC, then UTF-8. Nothing is trimmed."""
    return unicodedata.normalize("NFC", text).encode("utf-8")


# ---- PINs refused when they are set (section 7.2) ---------------------------------------------------------------

# Frequent choices that the rules below do not catch.
COMMON_PINS = frozenset({
    "1004", "2000", "2001", "1122", "2580", "0852", "1313",
    "159753", "147258", "258369", "147852", "123321", "112233",
})


def weak_reason(pin: str) -> Optional[str]:
    """Why a PIN is refused when it is set; None when it is allowed. Every reason shows the same words."""
    if len(pin) not in PIN_LENGTHS or not pin.isascii() or not pin.isdigit():
        raise ValueError("a normalized PIN")
    if len(set(pin)) == 1:
        return "repeated"
    steps = {(int(b) - int(a)) for a, b in zip(pin, pin[1:])}
    if steps in ({1}, {-1}):
        return "run"
    if len(set(pin[0::2])) == 1 and len(set(pin[1::2])) == 1:
        return "alternating"
    if len(pin) == 6 and pin[:3] == pin[3:]:
        return "repeated_half"
    if pin in COMMON_PINS:
        return "common"
    return None


# ---- Argon2id (RFC 9106) ----------------------------------------------------------------------------------------

ARGON2_VERSION = 0x13
ARGON2_ID = 2
BLOCK_WORDS = 128
_MASK64 = (1 << 64) - 1
_MASK32 = 0xFFFFFFFF


def _le32(n: int) -> bytes:
    return struct.pack("<I", n)


def _blake2b(data: bytes, size: int) -> bytes:
    return hashlib.blake2b(data, digest_size=size).digest()


def _h_prime(data: bytes, size: int) -> bytes:
    """H' of RFC 9106 section 3.3: BLAKE2b of variable length."""
    if size <= 64:
        return _blake2b(_le32(size) + data, size)
    rounds = -(-size // 32) - 2
    v = _blake2b(_le32(size) + data, 64)
    out = [v[:32]]
    for _ in range(rounds - 1):
        v = _blake2b(v, 64)
        out.append(v[:32])
    out.append(_blake2b(v, size - 32 * rounds))
    return b"".join(out)


def _gb(v: list, a: int, b: int, c: int, d: int) -> None:
    va, vb, vc, vd = v[a], v[b], v[c], v[d]
    va = (va + vb + 2 * (va & _MASK32) * (vb & _MASK32)) & _MASK64
    vd ^= va
    vd = ((vd >> 32) | (vd << 32)) & _MASK64
    vc = (vc + vd + 2 * (vc & _MASK32) * (vd & _MASK32)) & _MASK64
    vb ^= vc
    vb = ((vb >> 24) | (vb << 40)) & _MASK64
    va = (va + vb + 2 * (va & _MASK32) * (vb & _MASK32)) & _MASK64
    vd ^= va
    vd = ((vd >> 16) | (vd << 48)) & _MASK64
    vc = (vc + vd + 2 * (vc & _MASK32) * (vd & _MASK32)) & _MASK64
    vb ^= vc
    vb = ((vb >> 63) | (vb << 1)) & _MASK64
    v[a], v[b], v[c], v[d] = va, vb, vc, vd


def _permute(v: list, idx: tuple) -> None:
    """The permutation P of RFC 9106 section 3.6 on the 16 words idx of v."""
    i = idx
    _gb(v, i[0], i[4], i[8], i[12])
    _gb(v, i[1], i[5], i[9], i[13])
    _gb(v, i[2], i[6], i[10], i[14])
    _gb(v, i[3], i[7], i[11], i[15])
    _gb(v, i[0], i[5], i[10], i[15])
    _gb(v, i[1], i[6], i[11], i[12])
    _gb(v, i[2], i[7], i[8], i[13])
    _gb(v, i[3], i[4], i[9], i[14])


_ROWS = tuple(tuple(range(16 * r, 16 * r + 16)) for r in range(8))
_COLUMNS = tuple(tuple(w for k in range(8) for w in (2 * c + 16 * k, 2 * c + 16 * k + 1)) for c in range(8))


def _compress(x: list, y: list) -> list:
    """G of RFC 9106 section 3.5."""
    r = [a ^ b for a, b in zip(x, y)]
    q = r[:]
    for row in _ROWS:
        _permute(q, row)
    for column in _COLUMNS:
        _permute(q, column)
    return [a ^ b for a, b in zip(q, r)]


def _words(data: bytes) -> list:
    return list(struct.unpack("<128Q", data))


def _bytes(words: list) -> bytes:
    return struct.pack("<128Q", *words)


def argon2id(password: bytes, salt: bytes, t: int, m_kib: int, p: int = 1, length: int = 32,
             secret: bytes = b"", associated: bytes = b"") -> bytes:
    """Argon2id v1.3, RFC 9106. The lock calls it with p = 1, no secret and no associated data, as libsodium's
    crypto_pwhash does; the other arguments are there for the RFC's own test vector."""
    if t < 1 or p < 1 or m_kib < 8 * p or length < 4:
        raise ValueError("Argon2 parameters")
    h0 = _blake2b(b"".join([
        _le32(p), _le32(length), _le32(m_kib), _le32(t), _le32(ARGON2_VERSION), _le32(ARGON2_ID),
        _le32(len(password)), password, _le32(len(salt)), salt, _le32(len(secret)), secret,
        _le32(len(associated)), associated,
    ]), 64)
    blocks_total = 4 * p * (m_kib // (4 * p))
    q = blocks_total // p
    segment = q // 4
    memory = [[None] * q for _ in range(p)]
    # Kept as arrays of 64-bit words: 1 KiB a block, where a list of ints would take five times as much.
    for lane in range(p):
        memory[lane][0] = array.array("Q", _words(_h_prime(h0 + _le32(0) + _le32(lane), 1024)))
        memory[lane][1] = array.array("Q", _words(_h_prime(h0 + _le32(1) + _le32(lane), 1024)))
    zero = [0] * BLOCK_WORDS
    for r in range(t):
        for s in range(4):
            independent = r == 0 and s < 2
            for lane in range(p):
                addresses = None
                counter = 0
                start = 2 if (r == 0 and s == 0) else 0
                for index in range(start, segment):
                    column = s * segment + index
                    previous = list(memory[lane][column - 1 if column > 0 else q - 1])
                    if independent:
                        if addresses is None or index % BLOCK_WORDS == 0:
                            counter += 1
                            block = [r, lane, s, blocks_total, t, ARGON2_ID, counter] + [0] * (BLOCK_WORDS - 7)
                            addresses = _compress(zero, _compress(zero, block))
                        pseudo = addresses[index % BLOCK_WORDS]
                    else:
                        pseudo = previous[0]
                    j1 = pseudo & _MASK32
                    ref_lane = lane if (r == 0 and s == 0) else (pseudo >> 32) % p
                    same = ref_lane == lane
                    if r == 0:
                        if s == 0:
                            area = index - 1
                        elif same:
                            area = s * segment + index - 1
                        else:
                            area = s * segment - (1 if index == 0 else 0)
                    elif same:
                        area = q - segment + index - 1
                    else:
                        area = q - segment - (1 if index == 0 else 0)
                    relative = (j1 * j1) >> 32
                    relative = area - 1 - ((area * relative) >> 32)
                    first = 0 if (r == 0 or s == 3) else (s + 1) * segment
                    reference = list(memory[ref_lane][(first + relative) % q])
                    made = _compress(previous, reference)
                    if r > 0:
                        made = [a ^ b for a, b in zip(made, memory[lane][column])]
                    memory[lane][column] = array.array("Q", made)
    last = list(memory[0][q - 1])
    for lane in range(1, p):
        last = [a ^ b for a, b in zip(last, memory[lane][q - 1])]
    return _h_prime(_bytes(last), length)


# ---- ChaCha20, Poly1305, HChaCha20 (RFC 8439, draft-irtf-cfrg-xchacha-03) --------------------------------------

def _rotl32(x: int, n: int) -> int:
    return ((x << n) | (x >> (32 - n))) & _MASK32


def _quarter(s: list, a: int, b: int, c: int, d: int) -> None:
    s[a] = (s[a] + s[b]) & _MASK32
    s[d] = _rotl32(s[d] ^ s[a], 16)
    s[c] = (s[c] + s[d]) & _MASK32
    s[b] = _rotl32(s[b] ^ s[c], 12)
    s[a] = (s[a] + s[b]) & _MASK32
    s[d] = _rotl32(s[d] ^ s[a], 8)
    s[c] = (s[c] + s[d]) & _MASK32
    s[b] = _rotl32(s[b] ^ s[c], 7)


_SIGMA = (0x61707865, 0x3320646E, 0x79622D32, 0x6B206574)


def _rounds(state: list) -> list:
    s = state[:]
    for _ in range(10):
        _quarter(s, 0, 4, 8, 12)
        _quarter(s, 1, 5, 9, 13)
        _quarter(s, 2, 6, 10, 14)
        _quarter(s, 3, 7, 11, 15)
        _quarter(s, 0, 5, 10, 15)
        _quarter(s, 1, 6, 11, 12)
        _quarter(s, 2, 7, 8, 13)
        _quarter(s, 3, 4, 9, 14)
    return s


def chacha20_block(key: bytes, counter: int, nonce: bytes) -> bytes:
    state = list(_SIGMA) + list(struct.unpack("<8I", key)) + [counter] + list(struct.unpack("<3I", nonce))
    mixed = _rounds(state)
    return struct.pack("<16I", *[(a + b) & _MASK32 for a, b in zip(mixed, state)])


def chacha20_xor(key: bytes, counter: int, nonce: bytes, data: bytes) -> bytes:
    out = bytearray()
    for i in range(0, len(data), 64):
        stream = chacha20_block(key, counter + i // 64, nonce)
        out += bytes(a ^ b for a, b in zip(data[i:i + 64], stream))
    return bytes(out)


def hchacha20(key: bytes, nonce16: bytes) -> bytes:
    state = list(_SIGMA) + list(struct.unpack("<8I", key)) + list(struct.unpack("<4I", nonce16))
    mixed = _rounds(state)
    return struct.pack("<8I", *(mixed[0:4] + mixed[12:16]))


def poly1305(key: bytes, message: bytes) -> bytes:
    r = int.from_bytes(key[:16], "little") & 0x0FFFFFFC0FFFFFFC0FFFFFFC0FFFFFFF
    s = int.from_bytes(key[16:], "little")
    prime = (1 << 130) - 5
    acc = 0
    for i in range(0, len(message), 16):
        chunk = message[i:i + 16] + b"\x01"
        acc = ((acc + int.from_bytes(chunk, "little")) * r) % prime
    return ((acc + s) & ((1 << 128) - 1)).to_bytes(16, "little")


def _pad16(data: bytes) -> bytes:
    return b"\x00" * (-len(data) % 16)


def _aead_tag(key: bytes, nonce12: bytes, associated: bytes, ciphertext: bytes) -> bytes:
    one_time = chacha20_block(key, 0, nonce12)[:32]
    mac_data = (associated + _pad16(associated) + ciphertext + _pad16(ciphertext)
                + struct.pack("<QQ", len(associated), len(ciphertext)))
    return poly1305(one_time, mac_data)


def _x_key_nonce(key: bytes, nonce24: bytes) -> tuple:
    if len(key) != 32 or len(nonce24) != 24:
        raise ValueError("XChaCha20-Poly1305 takes a 32-byte key and a 24-byte nonce")
    return hchacha20(key, nonce24[:16]), b"\x00\x00\x00\x00" + nonce24[16:]


def xchacha_seal(key: bytes, nonce24: bytes, plaintext: bytes, associated: bytes) -> bytes:
    """XChaCha20-Poly1305 (IETF), as libsodium's crypto_aead_xchacha20poly1305_ietf_encrypt: ciphertext, then tag."""
    subkey, nonce12 = _x_key_nonce(key, nonce24)
    ciphertext = chacha20_xor(subkey, 1, nonce12, plaintext)
    return ciphertext + _aead_tag(subkey, nonce12, associated, ciphertext)


def xchacha_open(key: bytes, nonce24: bytes, sealed: bytes, associated: bytes) -> Optional[bytes]:
    if len(sealed) < 16:
        return None
    subkey, nonce12 = _x_key_nonce(key, nonce24)
    ciphertext, tag = sealed[:-16], sealed[-16:]
    if not hmac.compare_digest(tag, _aead_tag(subkey, nonce12, associated, ciphertext)):
        return None
    return chacha20_xor(subkey, 1, nonce12, ciphertext)


# ---- HKDF (RFC 5869, SHA-256) -----------------------------------------------------------------------------------

def hkdf_sha256(ikm: bytes, info: bytes, length: int = 32, salt: bytes = b"") -> bytes:
    """RFC 5869 with SHA-256. The lock always passes an empty salt (HashLen zero bytes as the HMAC key) and wants 32
    bytes."""
    prk = hmac.new(salt or b"\x00" * 32, ikm, hashlib.sha256).digest()
    out, block, counter = b"", b"", 1
    while len(out) < length:
        block = hmac.new(prk, block + info + bytes([counter]), hashlib.sha256).digest()
        out += block
        counter += 1
    return out[:length]


UNLOCK_INFO = b"khandaq lock unlock v1"
RECOVERY_INFO = b"khandaq lock recovery v1"


def unlock_key(y: bytes, index: int) -> bytes:
    return hkdf_sha256(y, UNLOCK_INFO + bytes([index]))


def recovery_slot_key(recovery: bytes, index: int) -> bytes:
    return hkdf_sha256(recovery, RECOVERY_INFO + bytes([index]))


# ---- the vault (section 5.4) ------------------------------------------------------------------------------------

MAGIC = b"KHQLOCK1"
VAULT_VERSION = 1
KDF_ARGON2ID = 1
BINDING_NONE, BINDING_ANDROID, BINDING_APPLE, BINDING_WINDOWS = 0, 1, 2, 3
HEADER_SIZE = 40
SLOT_SIZE = 104
SLOT_PLAIN = 64
VAULT_SIZE = HEADER_SIZE + 4 * SLOT_SIZE
UNLOCK, RECOVERY = b"u", b"r"
KIND_MAIN, KIND_SECOND = 1, 2
# The floor a client keeps when it makes a vault (5.2): never below t = 2 and 19 MiB.
T_FLOOR, M_FLOOR_KIB = 2, 19 * 1024
T_DEFAULT, M_DEFAULT_KIB = 3, 64 * 1024


def slot_offset(kind: bytes, index: int) -> int:
    return HEADER_SIZE + SLOT_SIZE * ((0 if kind == UNLOCK else 2) + index)


def header(t: int, m_kib: int, salt: bytes, binding: int, input_format: int) -> bytes:
    if len(salt) != 16 or input_format not in (0, 4, 6):
        raise ValueError("vault header")
    made = MAGIC + bytes([VAULT_VERSION, KDF_ARGON2ID]) + struct.pack(">II", t, m_kib) + salt
    made += bytes([binding, input_format]) + b"\x00" * 4
    assert len(made) == HEADER_SIZE
    return made


def read_header(vault: bytes) -> Optional[dict]:
    """The header's fields, or None for a vault this version does not read."""
    if len(vault) != VAULT_SIZE or vault[:8] != MAGIC or vault[8] != VAULT_VERSION or vault[9] != KDF_ARGON2ID:
        return None
    t, m_kib = struct.unpack(">II", vault[10:18])
    if vault[35] not in (0, 4, 6) or vault[36:40] != b"\x00" * 4 or t < 1 or m_kib < 8:
        return None
    return {"t": t, "m": m_kib, "salt": vault[18:34], "binding": vault[34], "format": vault[35]}


def slot_associated(head: bytes, kind: bytes, index: int) -> bytes:
    return head[:HEADER_SIZE] + kind + bytes([index])


def slot_plain(kind: int, level: int, space_id: bytes, sk: bytes) -> bytes:
    if kind not in (KIND_MAIN, KIND_SECOND) or level not in (1, 2) or len(space_id) != 16 or len(sk) != 32:
        raise ValueError("slot contents")
    made = bytes([kind, level, 0, 0]) + space_id + sk + b"\x00" * 12
    assert len(made) == SLOT_PLAIN
    return made


def read_slot_plain(plain: bytes) -> Optional[dict]:
    if len(plain) != SLOT_PLAIN or plain[0] not in (KIND_MAIN, KIND_SECOND) or plain[1] not in (1, 2):
        return None
    if plain[2:4] != b"\x00\x00" or plain[52:] != b"\x00" * 12:
        return None
    return {"kind": plain[0], "level": plain[1], "space": plain[4:20], "sk": plain[20:52]}


def seal_slot(head: bytes, kind: bytes, index: int, key: bytes, nonce: bytes, plain: bytes) -> bytes:
    sealed = nonce + xchacha_seal(key, nonce, plain, slot_associated(head, kind, index))
    assert len(sealed) == SLOT_SIZE
    return sealed


def open_slot(vault: bytes, kind: bytes, index: int, key: bytes) -> Optional[dict]:
    at = slot_offset(kind, index)
    slot = vault[at:at + SLOT_SIZE]
    plain = xchacha_open(key, slot[:24], slot[24:], slot_associated(vault, kind, index))
    if plain is None:
        return None
    opened = read_slot_plain(plain)
    if opened is None:
        return None
    # The slot of the main space holds the main space, and the other the second.
    if opened["kind"] != (KIND_MAIN if index == 0 else KIND_SECOND):
        return None
    return opened


def derive_x(pin_or_password: bytes, head: dict) -> bytes:
    return argon2id(pin_or_password, head["salt"], head["t"], head["m"])


def unlock(vault: bytes, typed: bytes, x: Optional[bytes] = None) -> Optional[dict]:
    """Section 5.5 with binding none: both unlock slots are tried, in this order, whatever the first gives. Returns
    the slot that opened, with its index, or None for a wrong PIN. x may be given when it was derived already."""
    head = read_header(vault)
    if head is None or head["binding"] != BINDING_NONE:
        return None
    y = x if x is not None else derive_x(typed, head)
    a = open_slot(vault, UNLOCK, 0, unlock_key(y, 0))
    b = open_slot(vault, UNLOCK, 1, unlock_key(y, 1))
    if a is not None:
        return dict(a, slot=0)
    if b is not None:
        return dict(b, slot=1)
    return None


def unlock_with_recovery(vault: bytes, recovery: bytes) -> Optional[dict]:
    """A recovery key: the same shape on the recovery slots, without Argon2id and without binding."""
    if read_header(vault) is None:
        return None
    a = open_slot(vault, RECOVERY, 0, recovery_slot_key(recovery, 0))
    b = open_slot(vault, RECOVERY, 1, recovery_slot_key(recovery, 1))
    if a is not None:
        return dict(a, slot=0)
    if b is not None:
        return dict(b, slot=1)
    return None


def build_vault(head: bytes, slots: dict, fillers: dict) -> bytes:
    """A whole vault: slots maps (kind, index) to its 104 sealed bytes; every other slot is its filler of 104 random
    bytes. A client draws new fillers whenever it rewrites a slot."""
    out = bytearray(head)
    for kind in (UNLOCK, RECOVERY):
        for index in (0, 1):
            made = slots.get((kind, index), fillers[(kind, index)])
            if len(made) != SLOT_SIZE:
                raise ValueError("a slot is 104 bytes")
            out += made
    assert len(out) == VAULT_SIZE
    return bytes(out)


def pin_refused(vault: bytes, typed: bytes, setting_index: int, length: int, x: Optional[bytes] = None) -> Optional[str]:
    """Whether a PIN may be set for the slot setting_index: refused when weak, and when it opens the other slot. The
    reason is for tests only: the person sees the same words for both."""
    if length and weak_reason(typed.decode("ascii")):
        return "weak"
    opened = unlock(vault, typed, x)
    if opened is not None and opened["slot"] != setting_index:
        return "opens_other"
    return None


# ---- key.bin (section 5.4) --------------------------------------------------------------------------------------

KEY_MAGIC = b"KHQSKEY1"


def seal_profile_secret(sk: bytes, space_id: bytes, nonce: bytes, secret: bytes) -> bytes:
    return KEY_MAGIC + nonce + xchacha_seal(sk, nonce, secret, KEY_MAGIC + space_id)


def open_profile_secret(sk: bytes, space_id: bytes, data: bytes) -> Optional[bytes]:
    if data[:8] != KEY_MAGIC or len(data) < 8 + 24 + 16:
        return None
    return xchacha_open(sk, data[8:32], data[32:], KEY_MAGIC + space_id)


# ---- the recovery key as text (section 11) ----------------------------------------------------------------------

CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
RECOVERY_BYTES = 16
RECOVERY_CHARS = 28
RECOVERY_GROUP = 4
_READ_AS = {"O": "0", "I": "1", "L": "1"}


def recovery_check(key: bytes) -> int:
    return hashlib.sha256(key).digest()[0]


def recovery_text(key: bytes) -> str:
    """16 bytes and their check byte as 28 characters of Crockford base32 (the last 4 bits zero), in seven groups of
    four joined by "-"."""
    if len(key) != RECOVERY_BYTES:
        raise ValueError("a recovery key is 16 bytes")
    number = int.from_bytes(key + bytes([recovery_check(key)]), "big") << 4
    chars = [CROCKFORD[(number >> (5 * (RECOVERY_CHARS - 1 - i))) & 31] for i in range(RECOVERY_CHARS)]
    text = "".join(chars)
    return "-".join(text[i:i + RECOVERY_GROUP] for i in range(0, RECOVERY_CHARS, RECOVERY_GROUP))


def read_recovery(text: str) -> tuple:
    """(key, None) for a recovery key read from text, else (None, why): "length", "character" or "check". Case,
    white space and "-" are ignored, O reads as 0, I and L as 1, and the digits of 5.2 as ASCII digits."""
    chars = []
    for ch in text:
        if ch == "-" or ch.isspace():
            continue
        digit = ascii_digit(ch)
        if digit is not None:
            chars.append(digit)
            continue
        upper = ch.upper()
        if not upper.isascii():
            return None, "character"
        upper = _READ_AS.get(upper, upper)
        if upper not in CROCKFORD:
            return None, "character"
        chars.append(upper)
    if len(chars) != RECOVERY_CHARS:
        return None, "length"
    number = 0
    for ch in chars:
        number = (number << 5) | CROCKFORD.index(ch)
    if number & 0xF:
        return None, "check"
    data = (number >> 4).to_bytes(RECOVERY_BYTES + 1, "big")
    if recovery_check(data[:RECOVERY_BYTES]) != data[RECOVERY_BYTES]:
        return None, "check"
    return data[:RECOVERY_BYTES], None


# ---- wrong tries (section 6) ------------------------------------------------------------------------------------

STEP_WAITS = {5: 30, 6: 60, 7: 300, 8: 900, 9: 1800}
LONG_WAIT = 3600
BUDGET_WINDOW = 24 * 3600
BUDGET_TRIES = 20
ERASE_AFTER = 10
REMAINING_FROM = 7
KEPT_WRONG_TIMES = 20


def step_wait(n: int) -> int:
    """The wait after the n-th wrong try in a row."""
    if n < 5:
        return 0
    return STEP_WAITS.get(n, LONG_WAIT)


class Tries:
    """The device's counter of wrong tries: n in a row, the times of the last 20 wrong ones, and the time until which a
    try is refused. Times are seconds of the device's running time (RunningClock), never of the wall clock: n goes
    back to 0 only with a right PIN (or the erase), and the budget's day is 24 hours of running time."""

    def __init__(self, erase_on: bool = False):
        self.erase_on = erase_on
        self.n = 0
        self.wrong_times: list = []
        self.until = 0

    def attempt(self, at: int, right: bool) -> dict:
        if at < self.until:
            # Refused before the PIN is even read: it counts for nothing.
            return {"accepted": False, "n": self.n, "wait": self.until - at, "erase": False, "remaining": None}
        if right:
            self.n = 0
            self.until = 0
            return {"accepted": True, "n": 0, "wait": 0, "erase": False, "remaining": None}
        self.n += 1
        self.wrong_times = (self.wrong_times + [at])[-KEPT_WRONG_TIMES:]
        in_window = sum(1 for when in self.wrong_times if at - when < BUDGET_WINDOW)
        wait = step_wait(self.n)
        if in_window >= BUDGET_TRIES:
            wait = max(wait, LONG_WAIT)
        erase = self.erase_on and self.n >= ERASE_AFTER
        remaining = (ERASE_AFTER - self.n) if (self.erase_on and REMAINING_FROM <= self.n < ERASE_AFTER) else None
        result = {"accepted": True, "n": self.n, "wait": wait, "erase": erase, "remaining": remaining}
        if erase:
            # Every space, the vault and the keys go; the counter starts again with the lock that is made next.
            self.n, self.wrong_times, self.until = 0, [], 0
        else:
            self.until = at + wait
        return result


class RunningClock:
    """The device's running time, in seconds: what the monotonic clock of each boot counted (one that counts sleep),
    boots one after another. The time the device was off does not count, nor the time since the last write before it
    went off; the wall clock plays no part.

    Kept with the counter: the boot id, the monotonic time at which this boot's count began (mono_base), the running
    time then (base), and the running time written last. A boot id that changed, or a monotonic time below mono_base,
    is a new boot: the count goes on from the running time written last. Neither misreading gives time the device did
    not run: a reboot taken for the same boot counts from mono_base with a monotonic clock that began again at 0."""

    def __init__(self):
        self.boot: Optional[str] = None
        self.mono_base = 0
        self.base = 0
        self.written = 0

    def now(self, boot: str, mono: int) -> int:
        if boot != self.boot or mono < self.mono_base:
            self.boot, self.mono_base, self.base = boot, mono, self.written
        return max(self.written, self.base + mono - self.mono_base)

    def write(self, boot: str, mono: int) -> int:
        """At the start of a wait (every try), each time the lock screen is shown or leaves the screen, and about once
        a minute while it is up."""
        self.written = self.now(boot, mono)
        return self.written


class Lock:
    """The counter on the running clock, as a client keeps them. `wall` is taken and not used: moving the wall clock
    changes nothing here."""

    def __init__(self, erase_on: bool = False):
        self.clock = RunningClock()
        self.tries = Tries(erase_on)

    def attempt(self, boot: str, mono: int, wall: int, right: bool) -> dict:
        at = self.clock.write(boot, mono)
        return dict(self.tries.attempt(at, right), running=at)

    def show(self, boot: str, mono: int, wall: int) -> dict:
        """The lock screen shown, or its minute tick: what is left of the wait."""
        at = self.clock.write(boot, mono)
        return {"left": max(0, self.tries.until - at), "running": at}


# ---- auto-lock (13.1, SEC-07) -----------------------------------------------------------------------------------

AUTOLOCK_INTERVALS = (0, 60, 300, 900, 1800, 3600)


def autolock_due(interval: int, left_wall: int, left_mono: Optional[int], now_wall: int,
                 now_mono: Optional[int], screen_off: bool = False, lock_at_screen_off: bool = False) -> bool:
    """Whether a space that went to the background at (left_wall, left_mono) is locked now. Either clock having
    counted the interval locks it: moving the wall clock forward locks sooner, moving it back does not keep it open,
    since the monotonic clock still counts. A new boot (now_mono None) always finds it locked.

    The screen turning off starts the interval as leaving the screen does (13.1), as Android and iOS have it today:
    their interval runs from the app leaving the screen, which the screen turning off is. lock_at_screen_off, off by
    default, is for a client that would lock at screen off whatever the interval."""
    if interval not in AUTOLOCK_INTERVALS:
        raise ValueError("an interval the settings offer")
    if now_mono is None or left_mono is None:
        return True
    if screen_off and lock_at_screen_off:
        return True
    return now_mono - left_mono >= interval or now_wall - left_wall >= interval


# ---- notifications (section 9.2) --------------------------------------------------------------------------------

LEVELS = ("off", "no_text", "no_sender", "normal")
EVENTS = ("message", "group_message", "reaction", "group_reaction", "call", "file", "group_file")
_GROUP_EVENTS = ("group_message", "group_reaction", "group_file")
_NO_TEXT_BODY = {
    "message": "new_message", "group_message": "new_message", "reaction": "new_reaction",
    "group_reaction": "new_reaction", "call": "incoming_call", "file": "new_file", "group_file": "new_file",
}
_CONTENT_BODY = {
    "message": "text", "group_message": "text", "reaction": "reaction", "group_reaction": "reaction",
    "call": "incoming_call", "file": "file_kind", "group_file": "file_kind",
}


def notification(level: str, event: str, second_space: bool) -> Optional[dict]:
    """What a notification of `event` shows at `level`, as keys the clients turn into words: the title ("sender",
    "group" or "khandaq"), the body, whether the author's name leads a group's line, the avatar ("sender" or None),
    and the public version shown on the device's lock screen (None: the system's own rule, as today). None when
    nothing is shown."""
    if level not in LEVELS or event not in EVENTS:
        raise ValueError("level and event")
    if level == "off":
        return None
    group = event in _GROUP_EVENTS
    if level == "no_text":
        shown = {"title": "group" if group else "sender", "body": _NO_TEXT_BODY[event], "author": False,
                 "avatar": "sender"}
    elif level == "no_sender":
        shown = {"title": "khandaq", "body": _CONTENT_BODY[event], "author": False, "avatar": None}
    else:
        # As today: a group's message, reaction or file is led by the name of who wrote, reacted or sent it.
        shown = {"title": "group" if group else "sender", "body": _CONTENT_BODY[event],
                 "author": group, "avatar": "sender"}
    shown["public"] = {"title": "khandaq", "body": "new_message"} if second_space else None
    return shown


# ---- libsodium, for the cross-check -----------------------------------------------------------------------------

def sodium():
    """libsodium through ctypes when one is installed (1.0.18 or later, for Argon2id), else None."""
    names = [ctypes.util.find_library("sodium"), "/opt/homebrew/lib/libsodium.dylib", "/usr/local/lib/libsodium.dylib",
             "libsodium.so.23", "libsodium.so.26"]
    for name in names:
        if not name:
            continue
        try:
            lib = ctypes.CDLL(name)
        except OSError:
            continue
        if lib.sodium_init() < 0:
            continue
        return lib
    return None


def sodium_argon2id(lib, password: bytes, salt: bytes, t: int, m_kib: int, length: int = 32) -> bytes:
    out = ctypes.create_string_buffer(length)
    alg = lib.crypto_pwhash_alg_argon2id13()
    status = lib.crypto_pwhash(out, ctypes.c_ulonglong(length), password, ctypes.c_ulonglong(len(password)), salt,
                               ctypes.c_ulonglong(t), ctypes.c_size_t(m_kib * 1024), ctypes.c_int(alg))
    if status != 0:
        raise RuntimeError("crypto_pwhash failed")
    return out.raw


def sodium_xchacha_seal(lib, key: bytes, nonce: bytes, plaintext: bytes, associated: bytes) -> bytes:
    out = ctypes.create_string_buffer(len(plaintext) + 16)
    out_len = ctypes.c_ulonglong(0)
    status = lib.crypto_aead_xchacha20poly1305_ietf_encrypt(
        out, ctypes.byref(out_len), plaintext, ctypes.c_ulonglong(len(plaintext)), associated,
        ctypes.c_ulonglong(len(associated)), None, nonce, key)
    if status != 0:
        raise RuntimeError("xchacha encrypt failed")
    return out.raw[:out_len.value]
