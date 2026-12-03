#!/usr/bin/env python3
"""The shared test vectors of the update contract (docs/UPDATES.md): what a client reads of a verified
khandaq-update.json, how it compares versions and builds, its rollout bucket, the notes it shows, and
whether it shows the window. The answers come from update_reference.py, and every case also carries
the answer written here by hand: the file is written only when the two agree, so a mistake in the
reference stops here instead of reaching three clients as a vector.

    python3 -I build_update_vectors.py [--check] [FILE]     FILE: update_vectors.json next to this script
"""
import hashlib
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import update_reference as ref  # noqa: E402

HOUR = 3600
DAY = 24 * HOUR
SERIAL = 1_796_180_000
NOW = SERIAL + HOUR
SEEDS = {
    "zero": "00" * 32,
    "count": "".join("%02x" % n for n in range(1, 33)),
    "ff": "ff" * 32,
    "mixed": "5a17c0de" * 8,
}
SHA_A = "a" * 64
SHA_B = "0123456789abcdef" * 4


def entry_phone(build, version, **extra):
    entry = {"build": build, "version": version, "released": "2026-12-02", "kind": "regular",
             "rollout": 100, "remindHours": 72, "notes": {"en": "Fixes.", "ru": "Исправления."},
             "notesUrl": "https://khandaq.org/changelog"}
    entry.update(extra)
    return entry


def entry_desktop(version, file, **extra):
    entry = {"version": version, "released": "2026-12-02", "kind": "regular", "rollout": 100,
             "remindHours": 72, "file": file, "size": 18707924, "sha256": SHA_A,
             "notes": {"en": "- Fixes."}, "notesUrl": "https://khandaq.org/changelog"}
    entry.update(extra)
    return entry


def full_manifest():
    """Every platform and every channel, as the release writes it."""
    return {
        "schema": ref.SCHEMA,
        "serial": SERIAL,
        "enabled": True,
        "platforms": {
            "android": {"enabled": True, "channels": {
                "play": entry_phone(10840, "0.2.98", minOs=26),
                "direct": entry_phone(10840, "0.2.98", minOs=26)}},
            "ios": {"enabled": True, "channels": {
                "appstore": entry_phone(143006, "1.4.31", minOs="15.0"),
                "testflight": entry_phone(143031, "1.4.34", minOs="15.0")}},
            "windows": {"enabled": True, "channels": {
                "installer": entry_desktop("0.2.98", "khandaq-windows-installer.exe", minOs="10.0"),
                "zip": entry_desktop("0.2.98", "khandaq-windows-x86_64.zip", sha256=SHA_B)}},
            "macos": {"enabled": True, "channels": {
                "zip": entry_desktop("0.2.98", "khandaq-macos.zip", minOs="12.0")}},
            "linux": {"enabled": True, "channels": {
                "deb": entry_desktop("0.2.98", "khandaq-messenger_amd64.deb"),
                "portable": entry_desktop("0.2.98", "khandaq-linux-x86_64-portable.tar.gz")}},
        },
    }


def phone_manifest():
    """The base of the cases about the file and the phones' fields: small, so the vectors stay small."""
    return {"schema": ref.SCHEMA, "serial": SERIAL, "enabled": True, "platforms": {
        "android": {"enabled": True, "channels": {"play": entry_phone(10840, "0.2.98", minOs=26)}},
        "ios": {"enabled": True, "channels": {"testflight": {
            "build": 143031, "version": "1.4.34", "released": "2026-12-02", "kind": "regular", "rollout": 100,
            "remindHours": 72, "minOs": "15.0"}}}}}


def desktop_manifest():
    """The base of the cases about the desktop's fields."""
    def bare(file):
        return {"version": "0.2.98", "released": "2026-12-02", "kind": "regular", "rollout": 100,
                "remindHours": 72, "file": file, "size": 26869444, "sha256": SHA_B}
    return {"schema": ref.SCHEMA, "serial": SERIAL, "enabled": True, "platforms": {
        "windows": {"enabled": True, "channels": {
            "installer": entry_desktop("0.2.98", "khandaq-windows-installer.exe", minOs="10.0"),
            "zip": bare("khandaq-windows-x86_64.zip")}},
        "macos": {"enabled": True, "channels": {"zip": bare("khandaq-macos.zip")}},
        "linux": {"enabled": True, "channels": {"deb": bare("khandaq-messenger_amd64.deb")}}}}


BASES = {"full": full_manifest, "phone": phone_manifest, "desktop": desktop_manifest}


class Text(str):
    """A manifest's text, and the base it was made from."""
    base = "full"


def canonical(manifest):
    return json.dumps(manifest, indent=2, sort_keys=True, ensure_ascii=True) + "\n"


def compact(manifest):
    return json.dumps(manifest, sort_keys=True, ensure_ascii=False, separators=(",", ":"))


def channels_of(manifest):
    return sorted(f"{p}/{c}" for p, cs in manifest["platforms"].items() for c in cs["channels"])


# ---- versions, builds, serials, systems -----------------------------------------------------------

VERSION_PAIRS = [
    ("0.2.9", "0.2.10", -1),
    ("0.2.10", "0.2.9", 1),
    ("1.0.0", "0.99.99", 1),
    ("0.10.0", "0.9.99", 1),
    ("0.2.98", "0.2.98", 0),
    ("999999999.0.0", "1.0.0", 1),
    ("0.0.0", "0.0.1", -1),
]
BAD_VERSIONS = ["", "0.2", "0.2.98.1", "v0.2.98", "V0.2.98", "00.2.98", "0.02.98", "0.2.098", " 0.2.98",
                "0.2.98 ", "0.2.98\n", "0.2.-1", "+0.2.98", "1000000000.0.0", "0.2.9a", "0..98",
                "0.2.98-rc1", "٠.2.98", "０.2.98"]
GOOD_BUILDS = [("1", 1), ("10840", 10840), ("143031", 143031), ("2100000000", 2100000000)]
BAD_BUILDS = ["", "0", "01", "-1", "+1", "1.2", "1.0", " 1", "1 ", "1\n", "2100000001", "12345678901",
              "1e3", "0x10", "٣"]
BUILD_PAIRS = [(10840, 10839, 1), (143031, 99999, 1), (99, 100, -1), (10840, 10840, 0)]
SERIALS = [(5, None, True), (5, 5, True), (6, 5, True), (4, 5, False)]
OS_VERSIONS = [
    ("ios", "15.0", "15.0.0"), ("ios", "15", "15.0.0"), ("ios", "26.5.1", "26.5.1"),
    ("macos", "12.7", "12.7.0"), ("windows", "10.0.19045", "10.0.19045"), ("android", "26", 26),
    ("ios", "", None), ("ios", "15.0.0.1", None), ("ios", "15.a", None), ("ios", "015.0", None),
    ("ios", " 15.0", None), ("android", "26.0", None), ("android", "0", None),
]


def wrong_basics():
    for a, b, want in VERSION_PAIRS:
        got = ref.compare(ref.parse_version(a), ref.parse_version(b))
        if got != want:
            yield "versions %s, %s: the reference says %s, by hand %s" % (a, b, got, want)
    for text in BAD_VERSIONS:
        if ref.parse_version(text) is not None:
            yield "version %r: the reference takes it" % text
    for text, want in GOOD_BUILDS:
        if ref.parse_build(text) != want:
            yield "build %r: the reference says %s" % (text, ref.parse_build(text))
    for text in BAD_BUILDS:
        if ref.parse_build(text) is not None:
            yield "build %r: the reference takes it" % text
    for a, b, want in BUILD_PAIRS:
        if ref.compare(a, b) != want:
            yield "builds %s, %s: the reference says %s" % (a, b, ref.compare(a, b))
    for serial, highest, want in SERIALS:
        if ref.serial_ok(serial, highest) != want:
            yield "serial %s after %s: the reference says %s" % (serial, highest, ref.serial_ok(serial, highest))
    for platform, text, want in OS_VERSIONS:
        got = ref.os_text(platform, ref.parse_os(platform, text))
        if got != want:
            yield "system %s %r: the reference says %r, by hand %r" % (platform, text, got, want)


# ---- reading a manifest ---------------------------------------------------------------------------

def changed(path, value=None, delete=False):
    """A base manifest with one value set (or deleted) at a dotted path, compact. The desktop's fields
    are changed in desktop_manifest(), everything else in phone_manifest()."""
    base = "desktop" if path.split(".")[1:2] in (["windows"], ["macos"], ["linux"]) else "phone"
    manifest = BASES[base]()
    keys = path.split(".")
    node = manifest
    for key in keys[:-1]:
        node = node[key]
    if delete:
        del node[keys[-1]]
    else:
        node[keys[-1]] = value
    text = Text(compact(manifest))
    text.base = base
    return text


PLAY = "platforms.android.channels.play"
TESTFLIGHT = "platforms.ios.channels.testflight"
INSTALLER = "platforms.windows.channels.installer"


def channel_field(summary, name, field):
    return summary["channels"][name][field]


# (name, manifest text, by hand: None for a file refused whole, else (dropped, {channel: {field: value}}))
def manifest_cases():
    yield "every platform and channel, as the release writes it", Text(canonical(full_manifest())), ([], {
        "android/play": {"axis": "10840", "minOs": 26, "notes": ["en", "ru"], "minimum": None},
        "ios/testflight": {"axis": "143031", "minOs": "15.0.0"},
        "windows/installer": {"axis": "0.2.98", "minOs": "10.0.0", "size": 18707924},
        "linux/deb": {"minOs": None}})
    yield "every platform and channel, compact", Text(compact(full_manifest())), ([], {})
    for kind, fields in (("phone", {"ios/testflight": {"notes": [], "notesUrl": None, "minOs": "15.0.0"}}),
                         ("desktop", {"windows/zip": {"notes": [], "minOs": None, "size": 26869444}})):
        text = Text(compact(BASES[kind]()))
        text.base = kind
        yield "the base of the %s cases" % kind, text, ([], fields)
    for schema in ("khandaq-update/1", "khandaq-desktop-update/1", "khandaq-update/3", None):
        yield "schema %s" % schema, (changed("schema", schema)), None
    yield "no schema", (changed("schema", delete=True)), None
    for serial in (0, -1, 1.5, "1796180000", True, (1 << 53)):
        yield "serial %r" % (serial,), (changed("serial", serial)), None
    yield "no serial", (changed("serial", delete=True)), None
    yield "the largest serial", (changed("serial", (1 << 53) - 1)), ([], {})
    yield "a serial written 1796180000.0", (changed("serial", float(SERIAL))), ([], {})
    for enabled in ("true", 1, None):
        yield "enabled %r" % (enabled,), (changed("enabled", enabled)), None
    yield "no enabled", (changed("enabled", delete=True)), None
    yield "platforms is a list", (changed("platforms", [])), None
    yield "a list, not an object", Text("[]"), None
    yield "null", Text("null"), None
    yield "not JSON", Text("{\"schema\": \"khandaq-update/2\","), None
    yield "empty", Text(""), None
    yield "an unknown top-level field is passed over", (changed("future", {"x": 1})), ([], {})
    yield "an unknown platform is passed over", (changed("platforms.tvos", {"enabled": True, "channels": {}})), ([], {})
    yield "an unknown channel is passed over", (changed(PLAY.replace("play", "beta"), entry_phone(1, "0.0.1"))), ([], {})
    yield "an unknown entry field is passed over", (changed(PLAY + ".future", 1)), ([], {})
    yield "a platform without enabled", (changed("platforms.android.enabled", delete=True)), (["android"], {})
    yield "a platform that is not an object", (changed("platforms.android", True)), (["android"], {})
    yield "channels that are not an object", (changed("platforms.ios.channels", [])), (["ios"], {})
    yield "an entry that is not an object", (changed(PLAY, "10840")), (["android/play"], {})
    yield "a platform switched off is read", (changed("platforms.android.enabled", False)), ([], {})
    for build in ("10840", True, 0, -1, 10840.5, 2100000001, None):
        yield "build %r" % (build,), (changed(PLAY + ".build", build)), (["android/play"], {})
    yield "no build", (changed(PLAY + ".build", delete=True)), (["android/play"], {})
    yield "build 10840.0", (changed(PLAY + ".build", 10840.0)), ([], {"android/play": {"axis": "10840"}})
    for version in ("v0.2.98", "0.2", 98, None):
        yield "version %r" % (version,), (changed(PLAY + ".version", version)), (["android/play"], {})
    yield "desktop version 0.2.098", (changed(INSTALLER + ".version", "0.2.098")), (["windows/installer"], {})
    for released in ("2026-02-30", "2026-12-2", "02.12.2026", "2026-12-02T00:00:00Z", 20261202):
        yield "released %r" % (released,), (changed(PLAY + ".released", released)), (["android/play"], {})
    for kind in ("required", "critical", "Regular", None):
        yield "kind %r" % (kind,), (changed(PLAY + ".kind", kind)), (["android/play"], {})
    yield "kind important", (changed(PLAY + ".kind", "important")), ([], {"android/play": {"kind": "important"}})
    for rollout in (101, -1, 50.5, "100", True):
        yield "rollout %r" % (rollout,), (changed(PLAY + ".rollout", rollout)), (["android/play"], {})
    yield "rollout 100.0", (changed(PLAY + ".rollout", 100.0)), ([], {"android/play": {"rollout": 100}})
    yield "rollout 0", (changed(PLAY + ".rollout", 0)), ([], {"android/play": {"rollout": 0}})
    for hours in (0, 8761, 72.5, "72"):
        yield "remindHours %r" % (hours,), (changed(PLAY + ".remindHours", hours)), (["android/play"], {})
    yield "remindHours 8760", (changed(PLAY + ".remindHours", 8760)), ([], {"android/play": {"remindHours": 8760}})
    yield "Android minOs as text", (changed(PLAY + ".minOs", "26")), (["android/play"], {})
    yield "iOS minOs as a number", (changed(TESTFLIGHT + ".minOs", 15)), (["ios/testflight"], {})
    yield "iOS minOs 15.0.0.1", (changed(TESTFLIGHT + ".minOs", "15.0.0.1")), (["ios/testflight"], {})
    yield "a Linux minOs", (changed("platforms.linux.channels.deb.minOs", "22.04")), (["linux/deb"], {})
    yield "no minOs", (changed(PLAY + ".minOs", delete=True)), ([], {"android/play": {"minOs": None}})
    long_en = "x" * 501
    yield "notes of 501 characters are passed over", \
        (changed(PLAY + ".notes", {"en": long_en, "ru": "Да."})), ([], {"android/play": {"notes": ["ru"]}})
    yield "notes of 500 characters", (changed(PLAY + ".notes", {"en": "x" * 500})), \
        ([], {"android/play": {"notes": ["en"]}})
    yield "notes of 250 characters outside the BMP (500 UTF-16 units)", \
        (changed(PLAY + ".notes", {"en": "\U0001F600" * 250})), ([], {"android/play": {"notes": ["en"]}})
    yield "notes of 251 characters outside the BMP (502 UTF-16 units)", \
        (changed(PLAY + ".notes", {"en": "\U0001F600" * 251})), ([], {"android/play": {"notes": []}})
    yield "Arabic and Chinese notes", (changed(PLAY + ".notes", {
        "ar": "إصلاحات وتحسينات.\n- رسائل أسرع.", "zh-Hans": "修复和改进。"})), ([], {"android/play": {"notes": ["ar", "zh-Hans"]}})
    for name, text in (("a tab", "a\tb"), ("a carriage return", "a\r\nb"), ("NEL", "a\u0085b"),
                       ("DEL", "a\u007fb"), ("NUL", "a\u0000b"), ("only spaces", "   "), ("empty", "")):
        yield "notes with %s are passed over" % name, (changed(PLAY + ".notes", {"en": text, "ru": "Да."})), \
            ([], {"android/play": {"notes": ["ru"]}})
    yield "notes with a line break", (changed(PLAY + ".notes", {"en": "- One.\n- Two."})), \
        ([], {"android/play": {"notes": ["en"]}})
    yield "notes in a language the contract does not know", \
        (changed(PLAY + ".notes", {"fr": "Corrections.", "zh": "修复", "en-US": "Fixes."})), \
        ([], {"android/play": {"notes": []}})
    yield "notes that are not an object", (changed(PLAY + ".notes", "Fixes.")), ([], {"android/play": {"notes": []}})
    yield "a notes text that is not text", (changed(PLAY + ".notes", {"en": 1, "ru": "Да."})), \
        ([], {"android/play": {"notes": ["ru"]}})
    for url in ("https://khandaq.org.evil.example/changelog", "https://khandaq.org:8443/changelog",
                "https://user@khandaq.org/changelog", "http://khandaq.org/changelog", "https://evil.example",
                "https://khandaq.org/change log", "https://KHANDAQ.ORG/changelog", "javascript:alert(1)", 1):
        yield "notesUrl %r is passed over" % (url,), (changed(PLAY + ".notesUrl", url)), \
            ([], {"android/play": {"notesUrl": None}})
    for url in ("https://khandaq.org", "https://khandaq.org/ru/changelog.html#v0.2.98"):
        yield "notesUrl %s" % url, (changed(PLAY + ".notesUrl", url)), ([], {"android/play": {"notesUrl": url}})
    minimum = {"build": 10835, "reason": "security", "detail": {"en": "A key could leak.", "ru": "Ключ мог утечь."}}
    yield "a minimum", (changed(PLAY + ".minimum", minimum)), \
        ([], {"android/play": {"minimum": {"axis": "10835", "reason": "security", "detail": ["en", "ru"]}}})
    yield "a minimum equal to its entry", (changed(PLAY + ".minimum", dict(minimum, build=10840))), \
        ([], {"android/play": {"minimum": {"axis": "10840", "reason": "security", "detail": ["en", "ru"]}}})
    yield "a minimum without detail", (changed(PLAY + ".minimum", {"build": 10835, "reason": "compatibility"})), \
        ([], {"android/play": {"minimum": {"axis": "10835", "reason": "compatibility", "detail": []}}})
    for name, wrong in (("above its entry", dict(minimum, build=10841)), ("without a reason", {"build": 10835}),
                        ("of an unknown reason", dict(minimum, reason="policy")),
                        ("with its build as text", dict(minimum, build="10835")),
                        ("with a version instead of a build", {"version": "0.2.90", "reason": "security"}),
                        ("that is not an object", 10835)):
        yield "a minimum %s is dropped alone" % name, (changed(PLAY + ".minimum", wrong)), \
            ([], {"android/play": {"minimum": None, "axis": "10840"}})
    yield "a minimum detail of 301 characters is passed over", \
        (changed(PLAY + ".minimum", dict(minimum, detail={"en": "x" * 301, "ru": "Да."}))), \
        ([], {"android/play": {"minimum": {"axis": "10835", "reason": "security", "detail": ["ru"]}}})
    yield "a desktop minimum", (changed(INSTALLER + ".minimum", {"version": "0.2.90", "reason": "security"})), \
        ([], {"windows/installer": {"minimum": {"axis": "0.2.90", "reason": "security", "detail": []}}})
    yield "a desktop minimum above its entry", \
        (changed(INSTALLER + ".minimum", {"version": "0.2.99", "reason": "security"})), \
        ([], {"windows/installer": {"minimum": None}})
    yield "a desktop file of another channel", \
        (changed("platforms.windows.channels.zip.file", "khandaq-windows-installer.exe")), (["windows/zip"], {})
    yield "a desktop file in a folder", \
        (changed("platforms.macos.channels.zip.file", "../khandaq-macos.zip")), (["macos/zip"], {})
    for size in (0, (1 << 30) + 1, 1.5, "1"):
        yield "size %r" % (size,), (changed(INSTALLER + ".size", size)), (["windows/installer"], {})
    for sha in ("A" * 64, "a" * 63, "g" * 64, None):
        yield "sha256 %r" % (sha,), (changed(INSTALLER + ".sha256", sha)), (["windows/installer"], {})
    yield "a desktop entry without a file", (changed(INSTALLER + ".file", delete=True)), (["windows/installer"], {})
    yield "a desktop entry with a build is still a desktop entry", (changed(INSTALLER + ".build", 1)), ([], {})


def wrong_manifests(cases):
    for name, text, want in cases:
        got = ref.summary(ref.read_manifest(text.encode("utf-8")))
        if want is None:
            if got is not None:
                yield "manifest %s: the reference reads it, by hand it is refused" % name
            continue
        if got is None:
            yield "manifest %s: the reference refuses it" % name
            continue
        dropped, fields = want
        if got["dropped"] != sorted(dropped):
            yield "manifest %s: the reference drops %s, by hand %s" % (name, got["dropped"], sorted(dropped))
        lost = [key for key in channels_of(BASES[text.base]()) if key not in got["channels"]
                and key not in dropped and key.split("/")[0] not in dropped]
        if lost:
            yield "manifest %s: the reference lost %s" % (name, lost)
        for channel, values in fields.items():
            for field, value in values.items():
                if got["channels"][channel][field] != value:
                    yield "manifest %s: %s %s is %r, by hand %r" % (
                        name, channel, field, got["channels"][channel][field], value)


# ---- rollout --------------------------------------------------------------------------------------

BUCKET_CASES = [(seed, platform, channel, axis)
                for seed in sorted(SEEDS)
                for platform, channel, axis in (("android", "play", "10840"), ("android", "play", "10850"),
                                                ("ios", "testflight", "143031"), ("windows", "installer", "0.2.98"),
                                                ("linux", "deb", "0.2.98"))]


def wrong_buckets():
    seen = {}
    for seed, platform, channel, axis in BUCKET_CASES:
        value = ref.bucket(bytes.fromhex(SEEDS[seed]), platform, channel, axis)
        if not 0 <= value < 100:
            yield "bucket out of range"
        seen[(seed, platform, channel, axis)] = value
    # The per-release salt: one install lands elsewhere for the next release.
    if all(seen[(s, "android", "play", "10840")] == seen[(s, "android", "play", "10850")] for s in SEEDS):
        yield "no seed moves between two releases: the salt is not per release"
    # Worked by hand once: SHA-256 of 32 zero bytes and the salt, first four bytes, modulo 100.
    digest = hashlib.sha256(bytes(32) + b"khandaq-update-rollout/android/play/10840").digest()
    if seen[("zero", "android", "play", "10840")] != int.from_bytes(digest[:4], "big") % 100:
        yield "bucket of the zero seed is not the formula of docs/UPDATES.md"


# ---- notes ----------------------------------------------------------------------------------------

ALL_NOTES = {"en": "Fixes.", "ru": "Исправления.", "ar": "إصلاحات.", "zh-Hans": "修复。"}
NOTES_CASES = [
    (ALL_NOTES, "ru", "ru"), (ALL_NOTES, "ru-RU", "ru"), (ALL_NOTES, "ru_RU", "ru"), (ALL_NOTES, "en-US", "en"),
    (ALL_NOTES, "fr", "en"), (ALL_NOTES, "ar", "ar"), (ALL_NOTES, "ar-SA", "ar"), (ALL_NOTES, "ar_EG", "ar"),
    (ALL_NOTES, "zh", "zh-Hans"), (ALL_NOTES, "zh_CN", "zh-Hans"), (ALL_NOTES, "zh-rCN", "zh-Hans"),
    (ALL_NOTES, "zh-Hans", "zh-Hans"), (ALL_NOTES, "zh-Hans-CN", "zh-Hans"), (ALL_NOTES, "zh-CN", "zh-Hans"),
    (ALL_NOTES, "zh-Hant", "en"), (ALL_NOTES, "zh-Hant-TW", "en"), (ALL_NOTES, "zh-TW", "en"), (ALL_NOTES, "zh_HK", "en"),
    (ALL_NOTES, "zh-rTW", "en"), (ALL_NOTES, "", "en"), (ALL_NOTES, "RU", "ru"),
    ({"en": "Fixes."}, "ru", "en"), ({"ru": "Исправления."}, "fr", None), ({"ru": "Исправления."}, "ru-RU", "ru"),
    ({}, "en", None),
]


def wrong_notes():
    for notes, tag, want in NOTES_CASES:
        got = ref.pick_notes(notes, tag)
        if (got[0] if got else None) != want:
            yield "notes for %r from %s: the reference says %s, by hand %s" % (tag, sorted(notes), got, want)


# ---- the decision ---------------------------------------------------------------------------------

def decide_manifest(platform="android", channel="play", base=None, **entry):
    """A manifest with one entry, compact: every client reads any JSON whitespace."""
    if base is None:
        if platform in ref.PHONES:
            base = entry_phone({"android": 10840, "ios": 143031}[platform],
                               {"android": "0.2.98", "ios": "1.4.34"}[platform])
        else:
            base = entry_desktop("0.2.98", ref.DESKTOP_FILES[(platform, channel)])
    value = dict(base)
    for key, item in entry.items():
        if item is None:
            value.pop(key, None)
        else:
            value[key] = item
    return {"schema": ref.SCHEMA, "serial": SERIAL, "enabled": True,
            "platforms": {platform: {"enabled": True, "channels": {channel: value}}}}


def bucket_of(seed, platform="android", channel="play", axis="10840"):
    return ref.bucket(bytes.fromhex(SEEDS[seed]), platform, channel, axis)


MINIMUM = {"build": 10835, "reason": "security"}


def decide_cases():
    """(name, case, by hand: (action, why, kind, reason))."""
    base = {"manifest": decide_manifest(), "fetchedAt": NOW - HOUR, "now": NOW, "platform": "android",
            "channel": "play", "running": "10830", "os": "26", "seed": "mixed", "highestSeen": None,
            "laterUntil": {}, "shownThisSession": False, "busy": False, "manual": False, "store": "unknown"}

    def case(name, want, **changes):
        one = dict(base)
        one.update(changes)
        return name, one, want

    off = decide_manifest()
    off["enabled"] = False
    platform_off = decide_manifest()
    platform_off["platforms"]["android"]["enabled"] = False
    other_platform = decide_manifest("ios", "testflight")
    bad_entry = decide_manifest(rollout=101)
    minimum = decide_manifest(minimum=MINIMUM)
    minimum_rollout0 = decide_manifest(minimum=MINIMUM, rollout=0)
    mixed = bucket_of("mixed")

    yield case("an offer", ("prompt", "prompt", "regular", None))
    yield case("an important offer", ("prompt", "prompt", "important", None), manifest=decide_manifest(kind="important"))
    yield case("no manifest", ("none", "no-manifest", None, None), manifest=None)
    yield case("a manifest the client refuses", ("none", "no-manifest", None, None),
               manifest=dict(decide_manifest(), schema="khandaq-update/3"))
    yield case("switched off for everyone", ("none", "disabled", None, None), manifest=off)
    yield case("switched off for the platform", ("none", "platform-disabled", None, None), manifest=platform_off)
    yield case("a copy on no channel", ("none", "no-channel", None, None), channel=None)
    yield case("no entry for the channel", ("none", "no-entry", None, None), channel="direct")
    yield case("no entry for the platform", ("none", "no-entry", None, None), manifest=other_platform)
    yield case("an entry the client dropped", ("none", "no-entry", None, None), manifest=bad_entry)
    yield case("up to date", ("none", "up-to-date", None, None), running="10840")
    yield case("newer than the manifest", ("none", "up-to-date", None, None), running="10850")
    yield case("a running build that is not one", ("none", "no-channel", None, None), running="10830.1")
    yield case("below the highest seen", ("none", "older-than-seen", None, None), highestSeen="10850")
    yield case("at the highest seen", ("prompt", "prompt", "regular", None), highestSeen="10840")
    yield case("below minOs", ("none", "os-too-old", None, None), manifest=decide_manifest(minOs=27))
    yield case("at minOs", ("prompt", "prompt", "regular", None), manifest=decide_manifest(minOs=26))
    yield case("minOs and a system that cannot be read", ("none", "os-too-old", None, None),
               manifest=decide_manifest(minOs=26), os=None)
    yield case("no minOs and a system that cannot be read", ("prompt", "prompt", "regular", None), os=None)
    yield case("required", ("required", "required", None, "security"), manifest=minimum)
    yield case("required for compatibility", ("required", "required", None, "compatibility"),
               manifest=decide_manifest(minimum={"build": 10835, "reason": "compatibility"}))
    yield case("required waits for a call", ("badge", "required-busy", None, "security"), manifest=minimum, busy=True)
    yield case("required ignores rollout", ("required", "required", None, "security"), manifest=minimum_rollout0)
    yield case("required ignores Later", ("required", "required", None, "security"), manifest=minimum,
               laterUntil={"10840": NOW + HOUR})
    yield case("required ignores the session", ("required", "required", None, "security"), manifest=minimum,
               shownThisSession=True)
    yield case("required when checked by hand", ("required", "required", None, "security"), manifest=minimum,
               manual=True)
    yield case("at the minimum", ("prompt", "prompt", "regular", None), manifest=minimum, running="10835")
    yield case("required, fetched 7 days ago", ("required", "required", None, "security"), manifest=minimum,
               fetchedAt=NOW - 7 * DAY)
    yield case("a stale minimum asks as important", ("prompt", "prompt", "important", None), manifest=minimum,
               fetchedAt=NOW - 7 * DAY - 1)
    yield case("a minimum fetched in the future asks as important", ("prompt", "prompt", "important", None),
               manifest=minimum, fetchedAt=NOW + HOUR)
    yield case("a minimum fetched within the clock skew", ("required", "required", None, "security"),
               manifest=minimum, fetchedAt=NOW + 300)
    yield case("a minimum fetched just past the clock skew", ("prompt", "prompt", "important", None),
               manifest=minimum, fetchedAt=NOW + 301)
    yield case("a minimum with no fetch time asks as important", ("prompt", "prompt", "important", None),
               manifest=minimum, fetchedAt=None)
    yield case("a stale minimum ignores rollout", ("prompt", "prompt", "important", None), manifest=minimum_rollout0,
               fetchedAt=NOW - 30 * DAY)
    yield case("a stale minimum waits for a call", ("badge", "busy", "important", None), manifest=minimum,
               fetchedAt=NOW - 30 * DAY, busy=True)
    yield case("a minimum above its entry is no minimum", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest(minimum={"build": 10841, "reason": "security"}))
    yield case("a minimum without a reason is no minimum", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest(minimum={"build": 10835}))
    yield case("a minimum below minOs blocks nobody", ("none", "os-too-old", None, None),
               manifest=decide_manifest(minimum=MINIMUM, minOs=27))
    yield case("rollout 0", ("none", "rollout", None, None), manifest=decide_manifest(rollout=0))
    yield case("rollout just above the bucket", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest(rollout=mixed + 1))
    yield case("rollout at the bucket", ("none", "rollout", None, None), manifest=decide_manifest(rollout=mixed))
    yield case("a check by hand ignores rollout", ("prompt", "manual", "regular", None),
               manifest=decide_manifest(rollout=0), manual=True)
    yield case("a check by hand ignores Later", ("prompt", "manual", "regular", None),
               laterUntil={"10840": NOW + HOUR}, manual=True)
    yield case("a check by hand ignores the session", ("prompt", "manual", "regular", None), shownThisSession=True,
               manual=True)
    yield case("a check by hand during a call", ("badge", "busy", "regular", None), manual=True, busy=True)
    yield case("busy", ("badge", "busy", "regular", None), busy=True)
    yield case("busy and out of the rollout", ("none", "rollout", None, None), manifest=decide_manifest(rollout=0),
               busy=True)
    yield case("shown this session", ("badge", "session", "regular", None), shownThisSession=True)
    yield case("Later", ("badge", "later", "regular", None), laterUntil={"10840": NOW + HOUR})
    yield case("Later over", ("prompt", "prompt", "regular", None), laterUntil={"10840": NOW - 1})
    yield case("Later ends now", ("prompt", "prompt", "regular", None), laterUntil={"10840": NOW})
    yield case("Later for the version before", ("prompt", "prompt", "regular", None), laterUntil={"10830": NOW + HOUR})
    yield case("Later at the longest a regular update waits", ("badge", "later", "regular", None),
               laterUntil={"10840": NOW + 720 * HOUR})
    yield case("Later beyond it: a clock moved back", ("prompt", "prompt", "regular", None),
               laterUntil={"10840": NOW + 720 * HOUR + 1})
    yield case("Later at the longest an important update waits", ("badge", "later", "important", None),
               manifest=decide_manifest(kind="important"), laterUntil={"10840": NOW + 168 * HOUR})
    yield case("Later beyond it for an important update", ("prompt", "prompt", "important", None),
               manifest=decide_manifest(kind="important"), laterUntil={"10840": NOW + 168 * HOUR + 1})
    yield case("iOS TestFlight", ("prompt", "prompt", "regular", None), manifest=decide_manifest("ios", "testflight"),
               platform="ios", channel="testflight", running="143030", os="18.0")
    yield case("iOS builds compare as numbers", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest("ios", "testflight"), platform="ios", channel="testflight", running="99999",
               os="18.0")
    yield case("iOS build with a leading zero", ("none", "no-channel", None, None),
               manifest=decide_manifest("ios", "testflight"), platform="ios", channel="testflight", running="0143030",
               os="18.0")
    yield case("iOS minOs 15.0 on 15", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest("ios", "testflight", minOs="15.0"), platform="ios", channel="testflight",
               running="143030", os="15")
    yield case("iOS minOs 15.1 on 15.0.9", ("none", "os-too-old", None, None),
               manifest=decide_manifest("ios", "testflight", minOs="15.1"), platform="ios", channel="testflight",
               running="143030", os="15.0.9")
    yield case("Windows installer", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest("windows", "installer"), platform="windows", channel="installer",
               running="0.2.97", os="10.0.19045")
    yield case("desktop versions compare part by part", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest("linux", "deb", version="0.2.10"), platform="linux", channel="deb",
               running="0.2.9", os=None)
    yield case("desktop up to date", ("none", "up-to-date", None, None),
               manifest=decide_manifest("linux", "deb", version="0.2.10"), platform="linux", channel="deb",
               running="0.2.10", os=None)
    yield case("desktop ahead of the manifest", ("none", "up-to-date", None, None),
               manifest=decide_manifest("linux", "portable"), platform="linux", channel="portable",
               running="0.2.100", os=None)
    yield case("desktop below the highest seen", ("none", "older-than-seen", None, None),
               manifest=decide_manifest("macos", "zip"), platform="macos", channel="zip", running="0.2.97",
               os="14.0", highestSeen="0.2.99")
    yield case("desktop required", ("required", "required", None, "security"),
               manifest=decide_manifest("windows", "zip", minimum={"version": "0.2.98", "reason": "security"}),
               platform="windows", channel="zip", running="0.2.97", os="10.0")
    yield case("macOS below minOs", ("none", "os-too-old", None, None),
               manifest=decide_manifest("macos", "zip", minOs="13.0"), platform="macos", channel="zip",
               running="0.2.97", os="12.7.1")
    yield case("desktop running a version that is not one", ("none", "no-channel", None, None),
               manifest=decide_manifest("windows", "installer"), platform="windows", channel="installer",
               running="v0.2.97", os="10.0")
    yield case("Play says available", ("prompt", "prompt", "regular", None), store="available")
    yield case("Play says not available", ("none", "store-not-ready", None, None), store="not-available")
    yield case("Play says not available, checked by hand", ("none", "store-not-ready", None, None),
               store="not-available", manual=True)
    yield case("Play says not available to a copy below the minimum", ("none", "store-not-ready", None, None),
               manifest=minimum, store="not-available")
    yield case("Play says available to a copy below the minimum", ("required", "required", None, "security"),
               manifest=minimum, store="available")
    yield case("Play cannot say, below the minimum", ("required", "required", None, "security"),
               manifest=minimum, store="unknown")
    yield case("Play says available outside the manifest's bucket", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest(rollout=mixed), store="available")
    yield case("Play says available, the manifest paused", ("none", "rollout", None, None),
               manifest=decide_manifest(rollout=0), store="available")
    yield case("Play cannot say: the manifest's bucket decides", ("none", "rollout", None, None),
               manifest=decide_manifest(rollout=mixed), store="unknown")
    yield case("only Play's channel listens to the store", ("prompt", "prompt", "regular", None),
               manifest=decide_manifest("ios", "testflight"), platform="ios", channel="testflight",
               running="143030", os="18.0", store="not-available")
    yield case("desktop Later", ("badge", "later", "regular", None),
               manifest=decide_manifest("windows", "installer"), platform="windows", channel="installer",
               running="0.2.97", os="10.0", laterUntil={"0.2.98": NOW + HOUR})


def run_decide(one):
    case = {"manifest": None if one["manifest"] is None else compact(one["manifest"]).encode("utf-8"),
            "fetched_at": one["fetchedAt"], "now": one["now"], "platform": one["platform"],
            "channel": one["channel"], "running": one["running"], "os": one["os"],
            "seed": bytes.fromhex(SEEDS[one["seed"]]), "highest_seen": one["highestSeen"],
            "later_until": one["laterUntil"], "shown_this_session": one["shownThisSession"],
            "busy": one["busy"], "manual": one["manual"], "store": one["store"]}
    return ref.decide(case)


def wrong_decisions(cases):
    for name, one, want in cases:
        got = run_decide(one)
        if (got["action"], got["why"], got["kind"], got["reason"]) != want:
            yield "decide %s: the reference says %s, by hand %s" % (name, got, want)


LATER = [("regular", 72, NOW + 72 * HOUR), ("regular", 1, NOW + 24 * HOUR), ("regular", 8760, NOW + 720 * HOUR),
         ("important", 1, NOW + 8 * HOUR), ("important", 24, NOW + 24 * HOUR), ("important", 500, NOW + 168 * HOUR)]


def wrong_later():
    for kind, hours, want in LATER:
        if ref.later_until(kind, hours, NOW) != want:
            yield "Later %s %sh: the reference says %s" % (kind, hours, ref.later_until(kind, hours, NOW))


# ---- the file -------------------------------------------------------------------------------------

def expected(text):
    """What a client must read: None for a file refused whole; else the serial, the switches, the
    channels kept and dropped, and every field of each channel this case changed (of every channel
    for the full manifest; the others are pinned by the first cases of their base)."""
    got = ref.summary(ref.read_manifest(text.encode("utf-8")))
    if got is None or text.base == "full" or text == compact(BASES[text.base]()):
        return got
    base = ref.summary(ref.read_manifest(compact(BASES[text.base]()).encode("utf-8")))
    got["kept"] = sorted(got["channels"])
    got["channels"] = {key: value for key, value in got["channels"].items() if base["channels"].get(key) != value}
    return got


def body():
    manifests = list(manifest_cases())
    decisions = list(decide_cases())
    wrong = (list(wrong_basics()) + list(wrong_manifests(manifests)) + list(wrong_buckets()) + list(wrong_notes())
             + list(wrong_decisions(decisions)) + list(wrong_later()))
    if wrong:
        return None, wrong
    out = {
        "contract": "docs/UPDATES.md",
        "version": ref.CONTRACT_VERSION,
        "schema": ref.SCHEMA,
        "limits": {"manifestBytes": ref.MANIFEST_LIMIT, "signatureBytes": ref.SIGNATURE_LIMIT,
                   "notesUtf16": ref.NOTES_LIMIT, "detailUtf16": ref.DETAIL_LIMIT, "freshSeconds": ref.FRESH_SECONDS,
                   "skewSeconds": ref.SKEW_SECONDS, "remindHours": ref.REMIND_CLAMP},
        "versions": [{"a": a, "b": b, "compare": c} for a, b, c in VERSION_PAIRS],
        "badVersions": BAD_VERSIONS,
        "builds": [{"text": t, "value": v} for t, v in GOOD_BUILDS] + [{"text": t, "value": None} for t in BAD_BUILDS],
        "buildPairs": [{"a": a, "b": b, "compare": c} for a, b, c in BUILD_PAIRS],
        "serials": [{"serial": s, "highest": h, "ok": ok} for s, h, ok in SERIALS],
        "systems": [{"platform": p, "text": t, "parsed": w} for p, t, w in OS_VERSIONS],
        "manifests": [{"name": name, "text": text, "expect": expected(text)} for name, text, _ in manifests],
        "seeds": SEEDS,
        "buckets": [{"seed": s, "platform": p, "channel": c, "axis": a,
                     "bucket": ref.bucket(bytes.fromhex(SEEDS[s]), p, c, a)} for s, p, c, a in BUCKET_CASES],
        "notes": [{"notes": n, "language": t, "expect": w,
                   "text": None if w is None else n[w]} for n, t, w in NOTES_CASES],
        "decide": [dict({k: v for k, v in one.items() if k != "manifest"},
                        name=name,
                        manifest=None if one["manifest"] is None else compact(one["manifest"]),
                        expect=run_decide(one))
                   for name, one, _ in decisions],
        "later": [{"kind": k, "remindHours": h, "now": NOW, "until": w} for k, h, w in LATER],
    }
    return json.dumps(out, ensure_ascii=False, indent=1, sort_keys=True) + "\n", []


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("update_vectors.json"))]
    text, wrong = body()
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_update_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    print("ok: %s" % ", ".join(files))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
