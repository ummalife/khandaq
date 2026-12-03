"""Task 15: the update manifest of every platform, as the release scripts write and check it.

https://khandaq.org/downloads/khandaq-update.json (docs/UPDATES.md) tells the Android, iOS and desktop
apps which version each channel offers, with its notes, its type and its rollout. The apps believe it
only once the release key's signature over it, khandaq-update.json.sig, verifies in the namespace
khandaq-update. What a client reads of it is tools/updates/update_reference.py; this module is the
writer's side: stricter (no field the writer does not know, and nothing a client would pass over),
the one canonical form, the comparison with the live file, and the sources the notes come from.
The old desktop manifest (khandaq-desktop-update.json, desktop_update_manifest.py) stays as it is for
the desktops that read it, and the desktop entries here are copied from it.
"""
from __future__ import annotations

import datetime
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools" / "updates"))
import update_reference as ref  # noqa: E402

MANIFEST_NAME = ref.MANIFEST_NAME
SIGNATURE_NAME = ref.SIGNATURE_NAME
SCHEMA = ref.SCHEMA
NAMESPACE = ref.NAMESPACE
IDENTITY = "releases@khandaq.org"
NOTES_URL = "https://khandaq.org/changelog"
POLICY = Path("config/updates/policy.json")
# The desktop channels and the /1 platform each is copied from.
FROM_V1 = {
    ("windows", "installer"): "windows-x86_64-installer",
    ("windows", "zip"): "windows-x86_64-zip",
    ("macos", "zip"): "macos-zip",
    ("linux", "deb"): "linux-deb-amd64",
    ("linux", "portable"): "linux-portable-x86_64",
}
POLICY_FIELDS = ("kind", "rollout", "remindHours", "minimum")
TOP_FIELDS = {"schema", "serial", "enabled", "platforms"}
PLATFORM_FIELDS = {"enabled", "channels"}
COMMON_FIELDS = {"version", "released", "kind", "rollout", "remindHours", "minOs", "notes", "notesUrl", "minimum"}
REQUIRED_FIELDS = {"version", "released", "kind", "rollout", "remindHours"}
PHONE_FIELDS = COMMON_FIELDS | {"build"}
DESKTOP_FIELDS = COMMON_FIELDS | {"file", "size", "sha256"}
STORE_STALE_SECONDS = 24 * 3600
# Store locales of the notes sources, to the languages of the contract.
PLAY_LOCALES = {"en-US": "en", "ru-RU": "ru", "ar": "ar", "zh-CN": "zh-Hans"}
ASC_LOCALES = {"en-US": "en", "ru": "ru", "ar-SA": "ar", "zh-Hans": "zh-Hans"}


class Refused(Exception):
    """The manifest cannot be written: the message says why."""


# ---- the form ------------------------------------------------------------------------------------

def serialize(manifest: dict) -> bytes:
    """The one form the manifest is published in: sorted keys, two spaces, UTF-8 (the notes of four
    languages would take six bytes a character as ASCII escapes), and a final newline. Writing it
    again changes no byte."""
    return (json.dumps(manifest, indent=2, sort_keys=True, ensure_ascii=False) + "\n").encode("utf-8")


def _unknown(where: str, value: dict, known: set[str]) -> list[str]:
    extra = sorted(set(value) - known)
    return [f"{where}: fields the writer does not know: {', '.join(extra)}"] if extra else []


def validate(manifest) -> list[str]:
    """Why a client, or the writer, would refuse this manifest or pass over part of it; empty when
    neither would. Every field written must reach the apps."""
    if not isinstance(manifest, dict):
        return ["the manifest is not a JSON object"]
    errors = _unknown("the manifest", manifest, TOP_FIELDS)
    data = serialize(manifest)
    if len(data) > ref.MANIFEST_LIMIT:
        errors.append(f"{len(data)} bytes, over the {ref.MANIFEST_LIMIT} the apps read")
    kept = ref.read_manifest(data)
    if kept is None:
        return errors + ["the apps refuse the whole file (schema, serial, enabled or platforms)"]
    platforms = manifest["platforms"]
    for platform in sorted(platforms):
        group = platforms[platform]
        if platform not in ref.CHANNELS:
            errors.append(f"{platform}: a platform the apps do not know")
            continue
        if not isinstance(group, dict):
            errors.append(f"{platform}: not an object")
            continue
        errors += _unknown(platform, group, PLATFORM_FIELDS)
        if platform not in kept["platforms"]:
            errors.append(f"{platform}: the apps drop the platform (it needs enabled and channels)")
            continue
        for channel in sorted(group["channels"]):
            where = f"{platform}/{channel}"
            entry = group["channels"][channel]
            if channel not in ref.CHANNELS[platform]:
                errors.append(f"{where}: a channel the apps do not know")
                continue
            if not isinstance(entry, dict):
                errors.append(f"{where}: not an object")
                continue
            phone = platform in ref.PHONES
            errors += _unknown(where, entry, PHONE_FIELDS if phone else DESKTOP_FIELDS)
            needed = REQUIRED_FIELDS | ({"build"} if phone else {"file", "size", "sha256"})
            missing = sorted(needed - set(entry))
            if missing:
                errors.append(f"{where}: no {', '.join(missing)}")
            read = kept["platforms"].get(platform, {}).get("channels", {}).get(channel)
            if read is None:
                why = [d for d in kept["dropped"] if d.startswith(where + ":") or d.startswith(platform + ":")]
                errors.append(f"{where}: the apps drop this entry ({'; '.join(why) or 'unreadable'})")
                continue
            errors += _lost(where, entry, read, phone)
    return errors


def _lost(where: str, entry: dict, read: dict, phone: bool) -> list[str]:
    """What a client would pass over of an entry it keeps: written, so it must be read."""
    errors = []
    notes = entry.get("notes")
    if notes is not None:
        if not isinstance(notes, dict) or not notes:
            errors.append(f"{where}: notes must be an object of at least one language")
        else:
            lost = sorted(set(notes) - set(read.get("notes", {})))
            if lost:
                errors.append(f"{where}: the apps pass over the notes in {', '.join(lost)} (a language the "
                              f"contract does not know, a control character, or over {ref.NOTES_LIMIT} UTF-16 units)")
    if "notesUrl" in entry and entry["notesUrl"] != read.get("notesUrl"):
        errors.append(f"{where}: notesUrl {entry['notesUrl']!r} is not a page of https://khandaq.org")
    minimum = entry.get("minimum")
    if minimum is not None:
        field = "build" if phone else "version"
        if not isinstance(minimum, dict):
            errors.append(f"{where}: minimum is not an object")
        else:
            errors += _unknown(f"{where} minimum", minimum, {field, "reason", "detail"})
            if "minimum" not in read:
                errors.append(f"{where}: the apps drop the minimum (no {field}, a reason other than "
                              f"{' or '.join(ref.REASONS)}, or above the entry itself)")
            elif "detail" in minimum:
                detail = minimum["detail"]
                lost = sorted(set(detail) - set(read["minimum"].get("detail", {}))) if isinstance(detail, dict) else ["all"]
                if lost or not detail:
                    errors.append(f"{where}: the apps pass over the minimum's detail in {', '.join(lost) or 'all'}")
    return errors


def entries(manifest: dict) -> dict[str, dict]:
    """platform/channel -> entry."""
    return {f"{platform}/{channel}": entry
            for platform, group in sorted((manifest.get("platforms") or {}).items())
            for channel, entry in sorted((group.get("channels") or {}).items())}


def axis_of(key: str, entry: dict):
    platform = key.split("/")[0]
    return ref.axis(platform, entry["build"] if platform in ref.PHONES else entry["version"])


def against_live(manifest: dict, live: dict) -> list[str]:
    """Why publishing manifest in place of the live one would take something back. A lower serial is
    refused by every app that verified the live one; a channel at a lower version or build, or gone,
    holds its apps back; the same serial must mean the same bytes. Switching a platform or everything
    off is allowed: that is what the switches are for."""
    errors = []
    if manifest["serial"] < live["serial"]:
        errors.append(f"serial {manifest['serial']} is below the live {live['serial']}: the live manifest is "
                      f"newer than this checkout's (published from another checkout?)")
    elif manifest["serial"] == live["serial"] and serialize(manifest) != serialize(live):
        errors.append(f"serial {manifest['serial']} is the live manifest's, with other content")
    mine = entries(manifest)
    for key, entry in entries(live).items():
        try:
            live_axis = axis_of(key, entry)
        except (KeyError, TypeError):
            continue
        if key not in mine:
            errors.append(f"{key}: live, and this manifest drops it (pause it with rollout 0 instead)")
        elif live_axis is not None and ref.compare(axis_of(key, mine[key]), live_axis) < 0:
            errors.append(f"{key}: {ref.axis_text(key.split('/')[0], axis_of(key, mine[key]))} is below the live "
                          f"{ref.axis_text(key.split('/')[0], live_axis)}")
    return errors


def verify_signature(allowed_signers: Path, signature: Path, data: bytes) -> tuple[bool, str]:
    """ssh-keygen -Y verify of data, for the release identity in this manifest's namespace."""
    proc = subprocess.run(
        ["ssh-keygen", "-Y", "verify", "-f", str(allowed_signers), "-I", IDENTITY, "-n", NAMESPACE,
         "-s", str(signature)],
        input=data, capture_output=True, timeout=60)
    detail = (proc.stdout or proc.stderr).decode("utf-8", "replace").strip()
    return proc.returncode == 0, detail.splitlines()[0] if detail else ""


# ---- the policy ----------------------------------------------------------------------------------

def check_policy(policy) -> list[str]:
    """config/updates/policy.json: what the release manager decides for each channel."""
    if not isinstance(policy, dict):
        return ["the policy is not a JSON object"]
    errors = _unknown("the policy", policy, {"enabled", "platforms"})
    if not isinstance(policy.get("enabled"), bool):
        errors.append("the policy: enabled must be true or false")
    platforms = policy.get("platforms")
    if not isinstance(platforms, dict):
        return errors + ["the policy: platforms is not an object"]
    for platform, group in sorted(platforms.items()):
        if platform not in ref.CHANNELS:
            errors.append(f"the policy: {platform} is not a platform")
            continue
        if not isinstance(group, dict) or not isinstance(group.get("enabled"), bool) \
                or not isinstance(group.get("channels"), dict):
            errors.append(f"the policy: {platform} needs enabled (true or false) and channels")
            continue
        errors += _unknown(f"the policy: {platform}", group, PLATFORM_FIELDS)
        for channel, value in sorted(group["channels"].items()):
            where = f"the policy: {platform}/{channel}"
            if channel not in ref.CHANNELS[platform]:
                errors.append(f"{where} is not a channel")
                continue
            if value is None:
                continue
            if (platform, channel) == ("android", "direct"):
                errors.append(f"{where}: khandaq.org publishes no APK (KHQ-01), so there is nothing to offer")
                continue
            if not isinstance(value, dict):
                errors.append(f"{where}: not an object or null")
                continue
            phone = platform in ref.PHONES
            errors += _unknown(where, value, set(POLICY_FIELDS) | ({"build"} if phone else {"minOs"}))
            if phone and (ref.parse_build(value.get("build")) is None or isinstance(value.get("build"), str)):
                errors.append(f"{where}: build must be the build number live in the store")
            if value.get("kind") not in ref.KINDS:
                errors.append(f"{where}: kind must be {' or '.join(ref.KINDS)} (required comes only from a minimum)")
            if ref.whole_number(value.get("rollout"), 0, 100) is None:
                errors.append(f"{where}: rollout must be a whole number from 0 to 100")
            if ref.whole_number(value.get("remindHours"), 1, ref.REMIND_LIMIT) is None:
                errors.append(f"{where}: remindHours must be a whole number from 1 to {ref.REMIND_LIMIT}")
            if "minOs" in value and ref.parse_os(platform, value["minOs"]) is None:
                errors.append(f"{where}: minOs must be N[.N[.N]]")
            if "minimum" not in value:
                errors.append(f"{where}: minimum must be given, null when there is none")
            elif value["minimum"] is not None:
                minimum = value["minimum"]
                field = "build" if phone else "version"
                if not isinstance(minimum, dict) or ref.axis(platform, minimum.get(field)) is None \
                        or (phone and isinstance(minimum.get(field), str)):
                    errors.append(f"{where}: minimum needs the {field} below which the app must update")
                elif minimum.get("reason") not in ref.REASONS:
                    errors.append(f"{where}: minimum needs a reason, {' or '.join(ref.REASONS)}: required is "
                                  f"only for a critical vulnerability or an incompatibility")
                else:
                    errors += _unknown(f"{where} minimum", minimum, {field, "reason", "detail"})
    return errors


# ---- what the stores say -------------------------------------------------------------------------

def parse_time(text) -> int | None:
    if not isinstance(text, str) or not re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ", text):
        return None
    try:
        when = datetime.datetime.strptime(text, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=datetime.timezone.utc)
    except ValueError:
        return None
    return int(when.timestamp())


def check_store_state(state, now: int) -> list[str]:
    """The file update-store-state.py writes: when the stores were asked, and what each channel has."""
    if not isinstance(state, dict):
        return ["the store state is not a JSON object"]
    errors = _unknown("the store state", state, {"checked", "android", "ios"})
    checked = parse_time(state.get("checked"))
    if checked is None:
        errors.append("the store state: checked must be a UTC time, YYYY-MM-DDTHH:MM:SSZ")
    elif not now - STORE_STALE_SECONDS <= checked <= now + ref.SKEW_SECONDS:
        errors.append(f"the store state was checked at {state['checked']}: more than a day ago, or ahead of "
                      f"this clock; ask the stores again (scripts/update-store-state.py)")
    shapes = {("android", "play"): {"build", "status", "userFraction"},
              ("ios", "appstore"): {"build", "version"}, ("ios", "testflight"): {"build"}}
    for platform in ("android", "ios"):
        group = state.get(platform, {})
        if not isinstance(group, dict):
            errors.append(f"the store state: {platform} is not an object")
            continue
        for channel, value in group.items():
            where = f"the store state: {platform}/{channel}"
            if (platform, channel) not in shapes:
                errors.append(f"{where} is not a store channel")
                continue
            if not isinstance(value, dict) or ref.parse_build(value.get("build")) is None \
                    or isinstance(value.get("build"), str):
                errors.append(f"{where}: no build")
                continue
            errors += _unknown(where, value, shapes[(platform, channel)])
            if channel == "play":
                if value.get("status") not in ("completed", "inProgress"):
                    errors.append(f"{where}: status must be completed or inProgress")
                elif value["status"] == "inProgress":
                    fraction = value.get("userFraction")
                    if isinstance(fraction, bool) or not isinstance(fraction, (int, float)) or not 0 < fraction < 1:
                        errors.append(f"{where}: a staged release needs its userFraction, above 0 and below 1")
    return errors


def store_confirms(state: dict | None, platform: str, channel: str, build: int) -> dict | None:
    """What the store says of a build the policy names, or None when it is not live there: the build,
    or a later one, is live (in Play, completed or staged; in the App Store, ready for sale; in
    TestFlight, valid in the testers' group)."""
    if state is None:
        return None
    value = (state.get(platform) or {}).get(channel)
    if value is None or value["build"] < build:
        return None
    return value


def play_rollout(policy_rollout: int, store: dict, build: int) -> int:
    """The rollout of a Play entry. Play Core tells each app whether Play has the update for it; an
    app that cannot ask (no Play Core answer) goes by this number, so during a staged release it is
    not above the share Play gives the update to, and 0 stays a pause."""
    if policy_rollout == 0 or store.get("status") != "inProgress" or store["build"] != build:
        return policy_rollout
    staged = -(-int(store["userFraction"] * 10000) // 100)
    return min(policy_rollout, max(1, staged))


# ---- what's new ----------------------------------------------------------------------------------

def _read_json(path: Path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        return None
    except (OSError, ValueError) as exc:
        raise Refused(f"{path}: {exc}") from exc


def _notes(texts: dict, locales: dict[str, str], where: str, cut) -> dict[str, str]:
    notes = {}
    for locale, text in sorted(texts.items()):
        lang = locales.get(locale)
        if lang is None or not isinstance(text, str):
            continue
        short = ref.shorten(cut(text))
        if short is None:
            raise Refused(f"{where} {locale}: not one sentence fits in {ref.NOTES_LIMIT} characters")
        if not ref.plain_text(short, ref.NOTES_LIMIT):
            raise Refused(f"{where} {locale}: a control character other than a line break")
        notes[lang] = short
    return notes


def what_to_test(text: str) -> str:
    """The TestFlight text up to its second part: its first line when it is a heading ("What to test
    in 143031:") is dropped, and it ends before the next heading ("How to check:"). A heading is a
    line that ends with a colon and does not start like a list item."""
    def heading(line: str) -> bool:
        line = line.strip()
        return line.endswith((":", "\uff1a")) and not re.match(r"[-\u2022*\d]", line)
    lines = text.strip().split("\n")
    if lines and heading(lines[0]):
        lines = lines[1:]
    kept = []
    for line in lines:
        if heading(line):
            break
        kept.append(line.rstrip())
    return "\n".join(kept).strip()


def android_notes(root: Path, build: int) -> dict[str, str]:
    """The Play notes of exactly this versionCode."""
    path = root / "khandaq-android-trifa" / "scripts" / "release-notes" / f"{build}.json"
    texts = _read_json(path)
    return {} if texts is None else _notes(texts, PLAY_LOCALES, path.name, lambda t: t)


def appstore_notes(root: Path, version: str) -> dict[str, str]:
    """The App Store's whatsNew, when the metadata is of this version."""
    path = root / "khandaq-ios" / "scripts" / "appstore-metadata.json"
    metadata = _read_json(path) or {}
    if metadata.get("versionString") != version:
        return {}
    texts = {locale: value.get("whatsNew") for locale, value in (metadata.get("locales") or {}).items()
             if isinstance(value, dict)}
    return _notes(texts, ASC_LOCALES, path.name, lambda t: t)


def testflight_notes(root: Path, build: int) -> dict[str, str]:
    """khandaq-ios/scripts/testflight-notes/<build>.json, the What to Test of that build."""
    path = root / "khandaq-ios" / "scripts" / "testflight-notes" / f"{build}.json"
    texts = _read_json(path)
    return {} if texts is None else _notes(texts, ASC_LOCALES, path.name, what_to_test)


def desktop_notes(root: Path, version: str) -> dict[str, str]:
    """The titles of the changes of this release that name the desktop, one per line."""
    found = sorted((root / "changelog" / "releases").glob(f"*-v{version}.json"))
    if not found:
        return {}
    release = _read_json(found[-1]) or {}
    titles = [change.get("title") for change in release.get("changes") or []
              if "desktop" in (change.get("platforms") or []) and isinstance(change.get("title"), str)]
    if not titles:
        return {}
    return _notes({"en": "\n".join(f"- {title.strip()}" for title in titles)}, {"en": "en"}, found[-1].name,
                  lambda t: t)


# ---- what the projects build ---------------------------------------------------------------------

def project_truth(root: Path) -> dict:
    """versionCode, versionName and minSdk of the Android app; the build, version and lowest system of
    the iOS app. The same parse as generate-release-manifest.py, which fails on any doubt."""
    gradle = (root / "khandaq-android-trifa" / "android-refimpl-app" / "app" / "build.gradle").read_text(encoding="utf-8")
    pbx = (root / "khandaq-ios" / "Antidote.xcodeproj" / "project.pbxproj").read_text(encoding="utf-8")

    def one(pattern: str, text: str, what: str) -> str:
        values = set(re.findall(pattern, text, re.M))
        if len(values) != 1:
            raise Refused(f"{what}: {len(values)} different values ({sorted(values)}), expected one")
        return values.pop()

    targets = sorted({ref.parse_os("ios", t) for t in re.findall(r"^\s*IPHONEOS_DEPLOYMENT_TARGET = ([0-9.]+);", pbx, re.M)}
                     - {None})
    if not targets:
        raise Refused("project.pbxproj: no IPHONEOS_DEPLOYMENT_TARGET")
    highest = targets[-1]
    return {
        "android": {"build": int(one(r"^\s*versionCode\s+(\d+)", gradle, "versionCode")),
                    "version": one(r'^\s*versionName\s+"([^"]+)"', gradle, "versionName"),
                    "minOs": int(one(r"^\s*minSdkVersion\s+(\d+)", gradle, "minSdkVersion"))},
        "ios": {"build": int(one(r"^\s*CURRENT_PROJECT_VERSION = (\d+);", pbx, "CURRENT_PROJECT_VERSION")),
                "version": one(r"^\s*MARKETING_VERSION = ([0-9.]+);", pbx, "MARKETING_VERSION"),
                # The highest target of the project: no device is offered a build part of which it cannot run.
                "minOs": ".".join(str(part) for part in highest[:2]) if highest[2] == 0
                else ".".join(str(part) for part in highest)},
    }
