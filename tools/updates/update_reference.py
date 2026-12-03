#!/usr/bin/env python3
"""Khandaq update contract (docs/UPDATES.md): the reference the clients are ported from.

Every rule a client applies to https://khandaq.org/downloads/khandaq-update.json lives here once:
the versions and builds it compares, what it reads of the manifest once the signature has verified,
the rollout bucket, the notes it shows, and whether it shows the window at all. The vectors in
update_vectors.json (build_update_vectors.py) and sshsig_vectors.json (build_sshsig_vectors.py) are
made from these functions and run by the tests of the desktop, Android and iOS clients; the release
scripts (scripts/update_manifest.py) use them to refuse a manifest a client would refuse.

Standard library only. verify_sshsig also runs ssh-keygen, for the Ed25519 arithmetic.
"""
from __future__ import annotations

import base64
import binascii
import datetime
import hashlib
import json
import os
import re
import subprocess
import tempfile
from pathlib import Path

CONTRACT_VERSION = 2

# ---- names ---------------------------------------------------------------------------------------

MANIFEST_NAME = "khandaq-update.json"
SIGNATURE_NAME = MANIFEST_NAME + ".sig"
MANIFEST_URL = "https://khandaq.org/downloads/" + MANIFEST_NAME
SCHEMA = "khandaq-update/2"
NAMESPACE = "khandaq-update"
NOTES_HOST = "khandaq.org"

# Each platform and the channels a copy can be on. The phones compare an integer build, the desktop
# the version of its release tag.
PHONES = ("android", "ios")
CHANNELS = {
    "android": ("play", "direct"),
    "ios": ("appstore", "testflight"),
    "windows": ("installer", "zip"),
    "macos": ("zip",),
    "linux": ("deb", "portable"),
}
# The one file each desktop channel downloads, beside the manifest: the files of /1.
DESKTOP_FILES = {
    ("windows", "installer"): "khandaq-windows-installer.exe",
    ("windows", "zip"): "khandaq-windows-x86_64.zip",
    ("macos", "zip"): "khandaq-macos.zip",
    ("linux", "deb"): "khandaq-messenger_amd64.deb",
    ("linux", "portable"): "khandaq-linux-x86_64-portable.tar.gz",
}
KINDS = ("regular", "important")
REASONS = ("security", "compatibility")
LANGUAGES = ("en", "ru", "ar", "zh-Hans")

# ---- limits --------------------------------------------------------------------------------------

MANIFEST_LIMIT = 128 * 1024
SIGNATURE_LIMIT = 4 * 1024
SERIAL_LIMIT = (1 << 53) - 1
BUILD_LIMIT = 2_100_000_000
ARTIFACT_LIMIT = 1 << 30
NOTES_LIMIT = 500           # UTF-16 code units, as Java, Qt and Swift's utf16 count them
DETAIL_LIMIT = 300
REMIND_LIMIT = 8760         # hours a manifest may name; the client clamps further
REMIND_CLAMP = {"regular": (24, 720), "important": (8, 168)}
FRESH_SECONDS = 7 * 24 * 3600
SKEW_SECONDS = 300

# ---- versions and builds -------------------------------------------------------------------------

# \A and \Z: $ would let a final newline through.
VERSION = re.compile(r"\A(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\Z")
BUILD = re.compile(r"\A[1-9][0-9]{0,9}\Z")
OS_VERSION = re.compile(r"\A(0|[1-9][0-9]{0,5})(?:\.(0|[1-9][0-9]{0,5})){0,2}\Z")
DATE = re.compile(r"\A([0-9]{4})-([0-9]{2})-([0-9]{2})\Z")
SHA256 = re.compile(r"\A[0-9a-f]{64}\Z")
NOTES_URL = re.compile(r"\Ahttps://khandaq\.org(?:[/?#][\x21-\x7E]*)?\Z")


def parse_version(text):
    """A desktop version, "0.2.98": three decimal parts without leading zeros, nothing else."""
    if not isinstance(text, str):
        return None
    found = VERSION.match(text)
    return tuple(int(part) for part in found.groups()) if found else None


def parse_build(value):
    """A phone build: an integer from 1 to BUILD_LIMIT. As text (CFBundleVersion on iOS) only plain
    digits without a leading zero; as a JSON number a whole one, never a boolean."""
    if isinstance(value, bool):
        return None
    if isinstance(value, str):
        if not BUILD.match(value):
            return None
        number = int(value)
    elif isinstance(value, int):
        number = value
    elif isinstance(value, float) and value.is_integer():
        number = int(value)
    else:
        return None
    return number if 1 <= number <= BUILD_LIMIT else None


def axis(platform, value):
    """The value a platform compares, from a manifest or a running copy, or None."""
    return parse_build(value) if platform in PHONES else parse_version(value)


def compare(a, b):
    """-1, 0 or 1 as a is older than, the same as or newer than b (both from axis())."""
    return (a > b) - (a < b)


def axis_text(platform, value):
    """The axis as the bucket and the reminder key spell it: "10840", "0.2.98"."""
    return str(value) if platform in PHONES else ".".join(str(part) for part in value)


def parse_os(platform, value):
    """minOs and a device's system: an API level on Android, "N[.N[.N]]" elsewhere."""
    if platform == "android":
        return parse_build(value)
    if not isinstance(value, str) or not OS_VERSION.match(value):
        return None
    parts = [int(part) for part in value.split(".")]
    return tuple(parts + [0] * (3 - len(parts)))


def utf16_length(text):
    return len(text.encode("utf-16-le")) // 2


def plain_text(text, limit):
    """Text a window may show as it is: at most limit UTF-16 units, no control character but \\n."""
    if not isinstance(text, str) or not text.strip() or utf16_length(text) > limit:
        return False
    return not any((ord(c) < 0x20 and c != "\n") or 0x7F <= ord(c) <= 0x9F for c in text)


def whole_number(value, low, high):
    """A JSON number that is a whole number in [low, high]: 7 and 7.0 alike, never true."""
    if isinstance(value, bool):
        return None
    if isinstance(value, int):
        number = value
    elif isinstance(value, float) and value.is_integer():
        number = int(value)
    else:
        return None
    return number if low <= number <= high else None


def valid_date(text):
    found = DATE.match(text) if isinstance(text, str) else None
    if not found:
        return False
    try:
        datetime.date(*(int(part) for part in found.groups()))
    except ValueError:
        return False
    return True


def notes_url_ok(value):
    """https://khandaq.org, then nothing or a path, query or fragment of printable ASCII: no user
    info, no port, no other host, no space or control character."""
    return isinstance(value, str) and NOTES_URL.match(value) is not None


# ---- the manifest, as a client reads it once its signature verified -----------------------------

def _texts(value, limit):
    """A language -> text object: the languages the contract knows with a text a window may show.
    Anything else is passed over, and so is a value that is not an object."""
    if not isinstance(value, dict):
        return {}
    return {lang: value[lang] for lang in LANGUAGES if lang in value and plain_text(value[lang], limit)}


def _min_os(platform, value):
    """minOs as a manifest gives it: a JSON number (API level) on Android, "N[.N[.N]]" text on iOS,
    macOS and Windows; Linux has none."""
    if platform == "linux":
        return None
    if platform == "android":
        return None if isinstance(value, str) else parse_build(value)
    return parse_os(platform, value) if isinstance(value, str) else None


def read_entry(platform, channel, value):
    """(entry, why): the entry a client keeps, or None and the reason it was dropped. What only the
    window shows (notes, notesUrl, a minimum's detail) is passed over when it is not right, and a
    minimum that is not right is dropped alone: neither ever drops an offer or blocks anyone."""
    if not isinstance(value, dict):
        return None, "not an object"
    entry = {}
    if platform in PHONES:
        build = parse_build(value.get("build"))
        if build is None or isinstance(value.get("build"), str):
            return None, "no build"
        entry["axis"] = build
    version = value.get("version")
    if parse_version(version) is None:
        return None, "no version"
    entry["version"] = version
    if platform not in PHONES:
        entry["axis"] = parse_version(version)
    if not valid_date(value.get("released")):
        return None, "no released date"
    entry["released"] = value["released"]
    if value.get("kind") not in KINDS:
        return None, "no kind"
    entry["kind"] = value["kind"]
    rollout = whole_number(value.get("rollout"), 0, 100)
    if rollout is None:
        return None, "no rollout"
    entry["rollout"] = rollout
    remind = whole_number(value.get("remindHours"), 1, REMIND_LIMIT)
    if remind is None:
        return None, "no remindHours"
    entry["remindHours"] = remind
    if "minOs" in value:
        # A system floor that cannot be read could be one the device is below: no offer.
        floor = _min_os(platform, value["minOs"])
        if floor is None:
            return None, "bad minOs"
        entry["minOs"] = floor
    notes = _texts(value.get("notes"), NOTES_LIMIT)
    if notes:
        entry["notes"] = notes
    if notes_url_ok(value.get("notesUrl")):
        entry["notesUrl"] = value["notesUrl"]
    if platform not in PHONES:
        if value.get("file") != DESKTOP_FILES[(platform, channel)]:
            return None, "not the file of this channel"
        size = whole_number(value.get("size"), 1, ARTIFACT_LIMIT)
        if size is None:
            return None, "no size"
        if not isinstance(value.get("sha256"), str) or not SHA256.match(value["sha256"]):
            return None, "no sha256"
        entry.update(file=value["file"], size=size, sha256=value["sha256"])
    minimum = read_minimum(platform, value.get("minimum"), entry["axis"])
    if minimum is not None:
        entry["minimum"] = minimum
    return entry, None


def read_minimum(platform, value, latest):
    """The minimum of an entry, or None: absent, malformed, of an unknown reason, or above the entry
    itself (a version nobody can update to)."""
    if not isinstance(value, dict) or value.get("reason") not in REASONS:
        return None
    field = "build" if platform in PHONES else "version"
    raw = value.get(field)
    if platform in PHONES and isinstance(raw, str):
        return None
    floor = axis(platform, raw)
    if floor is None or compare(floor, latest) > 0:
        return None
    minimum = {"axis": floor, "reason": value["reason"]}
    detail = _texts(value.get("detail"), DETAIL_LIMIT)
    if detail:
        minimum["detail"] = detail
    return minimum


def read_manifest(data):
    """What a client keeps of manifest bytes whose signature verified: None for a file it refuses
    whole, else {"serial", "enabled", "platforms": {platform: {"enabled", "channels": {channel:
    entry}}}, "dropped": ["platform/channel: why", ...]}."""
    if not isinstance(data, (bytes, bytearray)) or len(data) > MANIFEST_LIMIT:
        return None
    try:
        root = json.loads(bytes(data).decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        return None
    if not isinstance(root, dict) or root.get("schema") != SCHEMA:
        return None
    serial = whole_number(root.get("serial"), 1, SERIAL_LIMIT)
    if serial is None or not isinstance(root.get("enabled"), bool):
        return None
    platforms = root.get("platforms")
    if not isinstance(platforms, dict):
        return None
    kept = {"serial": serial, "enabled": root["enabled"], "platforms": {}, "dropped": []}
    for platform, channels in CHANNELS.items():
        value = platforms.get(platform)
        if value is None:
            continue
        if not isinstance(value, dict) or not isinstance(value.get("enabled"), bool) \
                or not isinstance(value.get("channels"), dict):
            kept["dropped"].append(f"{platform}: not a platform")
            continue
        entries = {}
        for channel in channels:
            if channel not in value["channels"]:
                continue
            entry, why = read_entry(platform, channel, value["channels"][channel])
            if entry is None:
                kept["dropped"].append(f"{platform}/{channel}: {why}")
            else:
                entries[channel] = entry
        kept["platforms"][platform] = {"enabled": value["enabled"], "channels": entries}
    return kept


def serial_ok(serial, highest):
    """A verified manifest is taken only at or above the highest serial verified before: an old
    signed file served again takes nobody back. The same serial is the same file fetched again."""
    return highest is None or serial >= highest


def os_text(platform, value):
    """minOs as the vectors spell it: the API level on Android, "N.N.N" elsewhere."""
    if value is None:
        return None
    return value if platform == "android" else ".".join(str(part) for part in value)


def summary(kept):
    """read_manifest's result in the form the vectors give it, for every client to compare with."""
    if kept is None:
        return None
    channels = {}
    for platform, group in kept["platforms"].items():
        for channel, entry in group["channels"].items():
            minimum = entry.get("minimum")
            channels[f"{platform}/{channel}"] = {
                "axis": axis_text(platform, entry["axis"]),
                "version": entry["version"],
                "released": entry["released"],
                "kind": entry["kind"],
                "rollout": entry["rollout"],
                "remindHours": entry["remindHours"],
                "minOs": os_text(platform, entry.get("minOs")),
                "notes": sorted(entry.get("notes", {})),
                "notesUrl": entry.get("notesUrl"),
                "file": entry.get("file"),
                "size": entry.get("size"),
                "sha256": entry.get("sha256"),
                "minimum": None if minimum is None else {
                    "axis": axis_text(platform, minimum["axis"]),
                    "reason": minimum["reason"],
                    "detail": sorted(minimum.get("detail", {})),
                },
            }
    return {
        "serial": kept["serial"],
        "enabled": kept["enabled"],
        "platforms": {platform: group["enabled"] for platform, group in kept["platforms"].items()},
        "channels": channels,
        "dropped": sorted(why.split(":", 1)[0] for why in kept["dropped"]),
    }


# ---- rollout -------------------------------------------------------------------------------------

def bucket(seed, platform, channel, axis_value):
    """0..99 from the install's own 32 random bytes and the release: the same release keeps its
    bucket, so raising the rollout only adds people, and each release starts with other ones."""
    if not isinstance(seed, (bytes, bytearray)) or len(seed) != 32:
        raise ValueError("the seed is 32 bytes")
    salt = f"khandaq-update-rollout/{platform}/{channel}/{axis_value}".encode("ascii")
    return int.from_bytes(hashlib.sha256(bytes(seed) + salt).digest()[:4], "big") % 100


# ---- notes ---------------------------------------------------------------------------------------

def notes_language(tag):
    """The notes language for an interface language: zh-Hans for simplified Chinese (zh, zh_CN,
    zh-rCN, zh-Hans...), nothing for traditional; else the base language."""
    if not isinstance(tag, str) or not tag:
        return None
    parts = re.split(r"[-_]", tag.strip())
    base = parts[0].lower()
    rest = [part.lower().lstrip("r") if len(part) == 3 and part[0] in "rR" else part.lower()
            for part in parts[1:]]
    if base == "zh":
        if "hant" in rest or any(region in rest for region in ("tw", "hk", "mo")):
            return None
        return "zh-Hans"
    return base


def pick_notes(notes, tag):
    """(language, text) a window shows: the interface's, else English, else nothing."""
    if not notes:
        return None
    wanted = notes_language(tag)
    for lang in (wanted, "en"):
        if lang in notes:
            return lang, notes[lang]
    return None


def shorten(text, limit=NOTES_LIMIT):
    """Release-script side: a text cut to whole lines within limit, or to whole sentences of its
    first line when no line fits; None when not even one sentence does."""
    text = text.strip()
    if utf16_length(text) <= limit:
        return text
    kept = []
    for line in text.split("\n"):
        candidate = "\n".join(kept + [line])
        if utf16_length(candidate) > limit:
            break
        kept.append(line)
    if kept:
        return "\n".join(kept).strip()
    first = text.split("\n", 1)[0]
    sentences = re.findall(r".+?[.!?。؟](?:\s+|$)", first)
    out = ""
    for sentence in sentences:
        if utf16_length(out + sentence) > limit:
            break
        out += sentence
    return out.strip() or None


# ---- the decision --------------------------------------------------------------------------------

def remind_seconds(kind, hours):
    low, high = REMIND_CLAMP[kind]
    return min(max(hours, low), high) * 3600


def fresh(fetched_at, now):
    """The last verified fetch is recent enough to block: at most 7 days ago, and not ahead of the
    clock by more than the skew."""
    return fetched_at is not None and fetched_at <= now + SKEW_SECONDS \
        and now - fetched_at <= FRESH_SECONDS


def decide(case):
    """What the client does now. case: manifest (bytes of a verified manifest, or None), fetched_at,
    now, platform, channel (None when this copy has none), running, os, seed (32 bytes),
    highest_seen, later_until ({axis_text: seconds}), shown_this_session, busy, manual, and store:
    what the store itself says of this device ("available", "not-available" or "unknown"; only
    Google Play on the play channel can say, through Play Core, and every other channel is
    "unknown").

    Returns {"action": "none" | "badge" | "prompt" | "required", "kind", "reason", "why"}."""
    def out(action, why, kind=None, reason=None):
        return {"action": action, "kind": kind, "reason": reason, "why": why}

    platform = case["platform"]
    manifest = read_manifest(case["manifest"]) if case.get("manifest") is not None else None
    if manifest is None:
        return out("none", "no-manifest")
    if not manifest["enabled"]:
        return out("none", "disabled")
    if case.get("channel") is None:
        return out("none", "no-channel")
    group = manifest["platforms"].get(platform)
    if group is None:
        return out("none", "no-entry")
    if not group["enabled"]:
        return out("none", "platform-disabled")
    entry = group["channels"].get(case["channel"])
    if entry is None:
        return out("none", "no-entry")
    running = axis(platform, case["running"])
    if running is None:
        return out("none", "no-channel")
    if compare(entry["axis"], running) <= 0:
        return out("none", "up-to-date")
    seen = axis(platform, case.get("highest_seen")) if case.get("highest_seen") is not None else None
    if seen is not None and compare(entry["axis"], seen) < 0:
        return out("none", "older-than-seen")
    if "minOs" in entry:
        device = parse_os(platform, case.get("os")) if case.get("os") is not None else None
        if device is None or device < entry["minOs"]:
            return out("none", "os-too-old")

    # Play knows its staged rollout and its device targeting: when it says this device gets no update
    # now, nothing is offered and nothing is required. When it cannot say, the manifest decides.
    store = case.get("store") or "unknown"
    if platform != "android" or case["channel"] != "play":
        store = "unknown"
    if store == "not-available":
        return out("none", "store-not-ready")

    now = case["now"]
    minimum = entry.get("minimum")
    below = minimum is not None and compare(running, minimum["axis"]) < 0
    if below and fresh(case.get("fetched_at"), now):
        if case.get("busy"):
            return out("badge", "required-busy", reason=minimum["reason"])
        return out("required", "required", reason=minimum["reason"])
    # A minimum known only from a stale fetch asks as an important update, of everyone.
    kind = "important" if below else entry["kind"]
    if not below and not case.get("manual"):
        if store == "available":
            # Play's rollout already chose this device; the manifest's rollout 0 still pauses.
            if entry["rollout"] == 0:
                return out("none", "rollout")
        elif bucket(case["seed"], platform, case["channel"], axis_text(platform, entry["axis"])) \
                >= entry["rollout"]:
            return out("none", "rollout")
    if case.get("busy"):
        return out("badge", "busy", kind=kind)
    if case.get("manual"):
        return out("prompt", "manual", kind=kind)
    if case.get("shown_this_session"):
        return out("badge", "session", kind=kind)
    until = (case.get("later_until") or {}).get(axis_text(platform, entry["axis"]))
    if until is not None and now < until <= now + REMIND_CLAMP[kind][1] * 3600:
        return out("badge", "later", kind=kind)
    return out("prompt", "prompt", kind=kind)


def later_until(kind, remind_hours, now):
    """What Later keeps for the version shown."""
    return now + remind_seconds(kind, remind_hours)


# ---- the signature (OpenSSH PROTOCOL.sshsig, as SshSig::verify on the desktop) -------------------

BEGIN = b"-----BEGIN SSH SIGNATURE-----"
END = b"-----END SSH SIGNATURE-----"
ARMOUR_LIMIT = 16 * 1024
WHITESPACE = b" \t\n\v\f\r"


def _canonical_base64(text):
    if not text or len(text) % 4 or not re.fullmatch(rb"[A-Za-z0-9+/=]+", text):
        return None
    try:
        out = base64.b64decode(text, validate=True)
    except (binascii.Error, ValueError):
        return None
    return out if base64.b64encode(out) == text else None


def _ssh_string(data, at):
    if len(data) - at < 4:
        return None, at
    length = int.from_bytes(data[at:at + 4], "big")
    if length > len(data) - at - 4:
        return None, at
    return data[at + 4:at + 4 + length], at + 4 + length


def ssh_string(value):
    return len(value).to_bytes(4, "big") + value


def ed25519_key(blob_base64):
    """The 32 bytes of an Ed25519 key from the base64 blob of an OpenSSH public key line."""
    blob = _canonical_base64(blob_base64.encode("ascii") if isinstance(blob_base64, str) else blob_base64)
    if blob is None:
        return None
    kind, at = _ssh_string(blob, 0)
    key, at = _ssh_string(blob, at) if kind is not None else (None, at)
    if kind != b"ssh-ed25519" or key is None or len(key) != 32 or at != len(blob):
        return None
    return key


def dearmor(armoured):
    """The SSHSIG blob of an armoured signature, or None: at most 16 KiB, the armour lines on lines of
    their own (LF or CRLF), surrounding ASCII whitespace ignored, canonical base64 in between."""
    if not isinstance(armoured, (bytes, bytearray)) or len(armoured) > ARMOUR_LIMIT:
        return None
    text = bytes(armoured).strip(WHITESPACE)
    if not text.startswith(BEGIN) or not text.endswith(END) or len(text) < len(BEGIN) + len(END):
        return None
    body = text[len(BEGIN):len(text) - len(END)]
    if not (body.startswith(b"\n") or body.startswith(b"\r\n")) or not body.endswith(b"\n"):
        return None
    return _canonical_base64(body.replace(b"\r", b"").replace(b"\n", b""))


def armour(blob):
    """The armour ssh-keygen writes: base64 in lines of 70."""
    text = base64.b64encode(blob)
    lines = [text[i:i + 70] for i in range(0, len(text), 70)]
    return BEGIN + b"\n" + b"\n".join(lines) + b"\n" + END + b"\n"


def sshsig_fields(blob, public_key, namespace):
    """The raw 64-byte Ed25519 signature of an SSHSIG blob, or None unless the blob is exactly: the
    magic, version 1, this ssh-ed25519 key, this namespace, an empty reserved field, sha512, and an
    ssh-ed25519 signature of 64 bytes, with nothing after any of it."""
    if blob is None or len(public_key) != 32 or not namespace or blob[:6] != b"SSHSIG" or len(blob) < 10:
        return None
    if int.from_bytes(blob[6:10], "big") != 1:
        return None
    at = 10
    fields = []
    for _ in range(5):
        value, at = _ssh_string(blob, at)
        if value is None:
            return None
        fields.append(value)
    if at != len(blob):
        return None
    signer, signed_namespace, reserved, hash_name, signature = fields
    if signer != ssh_string(b"ssh-ed25519") + ssh_string(public_key) \
            or signed_namespace != namespace.encode("ascii") or reserved or hash_name != b"sha512":
        return None
    kind, inner = _ssh_string(signature, 0)
    raw, inner = _ssh_string(signature, inner) if kind is not None else (None, inner)
    if kind != b"ssh-ed25519" or raw is None or len(raw) != 64 or inner != len(signature):
        return None
    return raw


def signed_data(message, namespace):
    """What the key signs (PROTOCOL.sshsig): the magic, then the namespace, the empty reserved field,
    the hash name and the SHA-512 of the message, each as an SSH string."""
    return (b"SSHSIG" + ssh_string(namespace.encode("ascii")) + ssh_string(b"") + ssh_string(b"sha512")
            + ssh_string(hashlib.sha512(message).digest()))


def verify_sshsig(message, armoured, public_key_blob, namespace):
    """Whether armoured is a signature over message by the key in namespace, as every client decides
    it: the strict shape here, then the Ed25519 arithmetic, done by ssh-keygen on the same blob in
    the armour it writes itself (so that its own armour rules play no part)."""
    key = ed25519_key(public_key_blob)
    blob = dearmor(armoured)
    if key is None or sshsig_fields(blob, key, namespace) is None:
        return False
    with tempfile.TemporaryDirectory(prefix="khandaq-sshsig-") as work:
        signers = Path(work) / "allowed_signers"
        signers.write_text(f"releases@khandaq.org ssh-ed25519 {public_key_blob}\n")
        signature = Path(work) / "message.sig"
        signature.write_bytes(armour(blob))
        proc = subprocess.run(
            ["ssh-keygen", "-Y", "verify", "-f", str(signers), "-I", "releases@khandaq.org",
             "-n", namespace, "-s", str(signature)],
            input=message, capture_output=True, timeout=60, env={**os.environ, "LC_ALL": "C"})
    return proc.returncode == 0
