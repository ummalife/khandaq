#!/usr/bin/env python3
"""Task 15: write web/downloads/khandaq-update.json, the update manifest of every platform
(docs/UPDATES.md, section 12).

What it is made from, and nothing else:

  * config/updates/policy.json: per channel, the type (regular or important), the rollout, the
    reminder interval, the minimum version and, for the phones, the build that is live;
  * the desktop manifest of the same deploy (khandaq-desktop-update.json, written from the artifacts
    by generate-desktop-update-manifest.py): version, file, size and SHA-256 of each desktop channel
    are copied from it, so the two never name different bytes;
  * the projects: versionCode, versionName and minSdk of the Android app; the build, version and
    deployment target of the iOS app;
  * what the stores say (--store-state, written by update-store-state.py on the release machine): a
    phone build is offered only once its store has it. Without it, every phone entry stays as the
    manifest before has it;
  * the APK this deploy publishes on khandaq.org (--direct-apk, checked again by site_apk.py): the
    channel android/direct offers a new build only once the site has its APK;
  * the notes the stores and the changelog already have: the Play notes of the versionCode, the App
    Store's whatsNew, the TestFlight What to Test, and the desktop changes of the release.

A manifest that changes gets a higher serial (the UTC time in seconds) and loses its old signature;
written again with nothing changed it keeps its serial, its bytes and its signature. Its mtime is
set to its serial, which nginx sends as Last-Modified and compares If-Modified-Since with.

    generate-update-manifest.py [--store-state FILE] [--direct-apk APK] [--allow-minimum PLATFORM/CHANNEL ...]
    generate-update-manifest.py --check                  the policy and the committed manifest
    generate-update-manifest.py --against-live FILE      would publishing take anything back?
    generate-update-manifest.py --self-test
"""
from __future__ import annotations

import argparse
import copy
import datetime
import json
import os
import sys
import tempfile
import time
from pathlib import Path
from typing import Callable

sys.path.insert(0, str(Path(__file__).resolve().parent))
import desktop_update_manifest as dum  # noqa: E402
import site_apk  # noqa: E402
import update_manifest as um  # noqa: E402
from update_manifest import Refused, ref  # noqa: E402

ROOT = um.ROOT
DOWNLOADS = Path("web/downloads")


def load(path: Path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        return None
    except (OSError, ValueError) as exc:
        raise Refused(f"{path}: {exc}") from exc


def utc_date(seconds: int) -> str:
    return datetime.datetime.fromtimestamp(seconds, datetime.timezone.utc).strftime("%Y-%m-%d")


def next_serial(previous: dict | None, manifest: dict, clock: int) -> int:
    """The serial before when nothing else changed; otherwise the time, and above the serial before."""
    if previous is None:
        return clock
    if {key: value for key, value in previous.items() if key != "serial"} == manifest:
        return previous["serial"]
    return max(clock, previous["serial"] + 1)


def apply_policy(platform: str, channel: str, entry: dict, wanted: dict, before: dict | None,
                 allowed: set[str]) -> None:
    key = f"{platform}/{channel}"
    for field in ("kind", "rollout", "remindHours"):
        entry[field] = int(wanted[field]) if field != "kind" else wanted[field]
    if "minOs" in wanted:
        entry["minOs"] = wanted["minOs"]
    minimum = wanted["minimum"]
    entry.pop("minimum", None)
    if minimum is None:
        return
    if (before or {}).get("minimum") != minimum and key not in allowed:
        raise Refused(f"{key}: a new minimum blocks every copy below it until it updates. Required is only "
                      f"for a critical vulnerability, a serious security bug or an incompatibility; to "
                      f"publish it, run again with --allow-minimum {key}")
    entry["minimum"] = copy.deepcopy(minimum)


def phone_entry(root: Path, platform: str, channel: str, wanted: dict, before: dict | None, truth: dict,
                stores: dict | None, checked: int | None, notes_of: dict[str, Callable], warnings: list[str]):
    """(entry, follows the policy): the entry before is kept as it is when the store has not
    confirmed the build the policy names."""
    key = f"{platform}/{channel}"
    build = int(wanted["build"])
    if before is not None and build < before["build"]:
        raise Refused(f"{key}: the policy names build {build}, below the {before['build']} the manifest before "
                      f"offers; apps never go back")
    if before is not None and build == before["build"]:
        kept = copy.deepcopy(before)
        # What the store says of that build still caps a staged Play release (play_rollout): without it a
        # second deploy during the rollout gave the policy's rollout (06.12.2026: 20 became 100).
        store = um.store_confirms(stores, platform, channel, build)
        if store is not None:
            kept["_store"] = store
        return kept, True
    if build != truth["build"]:
        raise Refused(f"{key}: the policy names build {build}, and the project builds {truth['build']}; name the "
                      f"build that is live, from the commit that built it")
    store = um.store_confirms(stores, platform, channel, build)
    if store is None:
        source = ("not the APK this deploy publishes on khandaq.org (--direct-apk)" if channel == "direct"
                  else "not confirmed live in its store (--store-state)")
        warnings.append(f"{key}: build {build} is {source}; "
                        + ("the entry stays at build %d" % before["build"] if before else "no entry is written"))
        return (copy.deepcopy(before), False) if before is not None else (None, False)
    entry = {"build": build, "version": truth["version"], "released": utc_date(checked), "minOs": truth["minOs"],
             "notesUrl": um.NOTES_URL}
    notes = notes_of[channel](root, build if channel != "appstore" else truth["version"])
    if notes:
        entry["notes"] = notes
    else:
        warnings.append(f"{key}: no notes for build {build}")
    entry["_store"] = store
    return entry, True


def desktop_entry(root: Path, platform: str, channel: str, before: dict | None, v1: dict | None,
                  warnings: list[str]):
    key = f"{platform}/{channel}"
    source = ((v1 or {}).get("platforms") or {}).get(um.FROM_V1[(platform, channel)])
    if source is None:
        if before is not None:
            raise Refused(f"{key}: the desktop manifest has no {um.FROM_V1[(platform, channel)]}, and the manifest "
                          f"before offers {before['version']}")
        return None
    same = {field: source[field] for field in ("version", "file", "size", "sha256")}
    if before is not None:
        if dum.version_key(same["version"]) < dum.version_key(before["version"]):
            raise Refused(f"{key}: the desktop manifest has {same['version']}, below the {before['version']} the "
                          f"manifest before offers")
        if all(before.get(field) == value for field, value in same.items()):
            return copy.deepcopy(before)
    entry = dict(same, released=utc_date(v1["serial"]), notesUrl=um.NOTES_URL)
    notes = um.desktop_notes(root, same["version"])
    if notes:
        entry["notes"] = notes
    else:
        warnings.append(f"{key}: no changelog entry names the desktop for {same['version']}")
    return entry


def generate(root: Path, policy: dict, v1: dict | None, previous: dict | None, truth: dict | None,
             stores: dict | None, allowed: set[str], clock: int, warnings: list[str],
             direct: dict | None = None) -> dict:
    """direct: {"build", "version"} of the APK this deploy publishes on khandaq.org (site_apk.py has let it through),
    or None when it publishes none."""
    errors = um.check_policy(policy)
    if errors:
        raise Refused("; ".join(errors))
    if stores is not None:
        errors = um.check_store_state(stores, clock)
        if errors:
            raise Refused("; ".join(errors))
    checked = um.parse_time(stores["checked"]) if stores is not None else None
    notes_of = {"play": um.android_notes, "direct": um.android_notes, "appstore": um.appstore_notes,
                "testflight": um.testflight_notes}
    if direct is not None:
        # The APK goes up with its entry: an APK the apps are not offered, or offered at another build, is a
        # release half done.
        offered = ((policy["platforms"].get("android") or {}).get("channels") or {}).get("direct")
        if offered is None:
            raise Refused(f"android/direct: this deploy publishes the APK of build {direct['build']} on khandaq.org, "
                          f"and the policy offers none: name it in {um.POLICY}")
        if int(offered["build"]) != direct["build"]:
            raise Refused(f"android/direct: this deploy publishes the APK of build {direct['build']}, and the policy "
                          f"names build {offered['build']}")
    old = (previous or {}).get("platforms") or {}
    platforms = {}
    for platform, channels in ref.CHANNELS.items():
        wanted_group = policy["platforms"].get(platform)
        old_group = old.get(platform) or {}
        made = {}
        for channel in channels:
            key = f"{platform}/{channel}"
            wanted = (wanted_group or {}).get("channels", {}).get(channel)
            before = (old_group.get("channels") or {}).get(channel)
            if wanted is None:
                if before is not None:
                    raise Refused(f"{key}: the manifest before offers it and the policy has none; an entry is "
                                  f"not taken away, pause it with rollout 0")
                continue
            if platform in ref.PHONES:
                if truth is None:
                    truth = um.project_truth(root)
                if channel == "direct":
                    # Its "store" is khandaq.org itself: the APK this deploy publishes, from the day of the deploy.
                    confirmed = {"android": {"direct": {"build": direct["build"]}}} if direct is not None else None
                    entry, follows = phone_entry(root, platform, channel, wanted, before, truth[platform],
                                                 confirmed, clock, notes_of, warnings)
                else:
                    entry, follows = phone_entry(root, platform, channel, wanted, before, truth[platform], stores,
                                                 checked, notes_of, warnings)
                if entry is None:
                    continue
                store = entry.pop("_store", None)
                if follows:
                    apply_policy(platform, channel, entry, wanted, before, allowed)
                    if channel == "play" and store is not None:
                        entry["rollout"] = um.play_rollout(entry["rollout"], store, entry["build"])
            else:
                entry = desktop_entry(root, platform, channel, before, v1, warnings)
                if entry is None:
                    continue
                apply_policy(platform, channel, entry, wanted, before, allowed)
            made[channel] = entry
        if made or old_group:
            if wanted_group is None:
                raise Refused(f"{platform}: the manifest before has it and the policy does not")
            platforms[platform] = {"enabled": wanted_group["enabled"], "channels": made}
    manifest = {"schema": um.SCHEMA, "enabled": policy["enabled"], "platforms": platforms}
    manifest["serial"] = next_serial(previous, manifest, clock)
    errors = um.validate(manifest)
    if errors:
        raise Refused("; ".join(errors))
    return manifest


def write(manifest: dict, path: Path) -> bool:
    """Write the manifest when its bytes changed, and drop the signature of the bytes before. The mtime
    is the serial either way. True when the file changed."""
    data = um.serialize(manifest)
    changed = not path.is_file() or path.read_bytes() != data
    if changed:
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = path.with_name(path.name + ".tmp")
        temporary.write_bytes(data)
        os.replace(temporary, path)
        signature = path.with_name(path.name + ".sig")
        if signature.exists():
            signature.unlink()
    os.utime(path, (manifest["serial"], manifest["serial"]))
    return changed


def direct_of(root: Path, apk: Path) -> dict:
    """The build and version of the APK this deploy publishes, once site_apk.py lets it through again."""
    try:
        facts, errors = site_apk.check(apk, root)
    except site_apk.GuardError as exc:
        raise Refused(f"{apk.name}: {exc}") from exc
    if errors:
        raise Refused(f"{apk.name} may not go to khandaq.org: " + "; ".join(errors))
    return {"build": facts.version_code, "version": facts.version_name}


def run(root: Path, stores_path: Path | None, allowed: set[str], clock: int, direct_apk: Path | None = None) -> int:
    downloads = root / DOWNLOADS
    warnings: list[str] = []
    try:
        previous = load(downloads / um.MANIFEST_NAME)
        if previous is not None and um.validate(previous):
            raise Refused("the manifest in web/downloads is not one this writer made: "
                          + "; ".join(um.validate(previous)))
        direct = direct_of(root, direct_apk) if direct_apk is not None else None
        manifest = generate(root, load(root / um.POLICY), load(downloads / dum.MANIFEST_NAME), previous, None,
                            load(stores_path) if stores_path else None, allowed, clock, warnings, direct)
    except Refused as exc:
        print(f"ERROR: {um.MANIFEST_NAME}: {exc}", file=sys.stderr)
        return 1
    for warning in warnings:
        print(f"    note: {warning}")
    changed = write(manifest, downloads / um.MANIFEST_NAME)
    print(f"    {um.MANIFEST_NAME}: serial {manifest['serial']}, {'written' if changed else 'unchanged'}, "
          f"{len(um.entries(manifest))} channels")
    return 0


def phone_policy_errors(root: Path, policy: dict, previous: dict | None, truth: dict | None) -> list[str]:
    """What phone_entry refuses whatever the stores say: a build below the one the manifest before offers, and
    a new build that is not the project's. The deploy writes from the committed manifest, so --check finds these
    in the pull request instead of the deploy (07.12.2026: #958 raised the iOS project to 143035 while
    ios/appstore still named 143033, --check passed, and every deploy of master stopped before its upload)."""
    errors = []
    old = (previous or {}).get("platforms") or {}
    for platform in ref.PHONES:
        for channel in ref.CHANNELS[platform]:
            wanted = ((policy["platforms"].get(platform) or {}).get("channels") or {}).get(channel)
            if wanted is None:
                continue
            if truth is None:
                truth = um.project_truth(root)
            before = ((old.get(platform) or {}).get("channels") or {}).get(channel)
            try:
                # Without a store state phone_entry reads no notes: it keeps the entry before or writes none.
                phone_entry(root, platform, channel, wanted, before, truth[platform], None, None, {}, [])
            except Refused as exc:
                errors.append(str(exc))
    return errors


def check(root: Path) -> list[str]:
    """For every pull request: the policy is one the generator takes, with phone builds it can write from
    this checkout, and the committed manifest is in the writer's form, read whole by the apps, and names the
    bytes the desktop manifest names."""
    policy = load(root / um.POLICY)
    errors = um.check_policy(policy)
    path = root / DOWNLOADS / um.MANIFEST_NAME
    if not path.is_file():
        return errors or phone_policy_errors(root, policy, None, None)
    data = path.read_bytes()
    try:
        manifest = json.loads(data)
    except ValueError as exc:
        return errors + [f"{um.MANIFEST_NAME} does not parse: {exc}"]
    errors += um.validate(manifest)
    if not errors:
        errors += phone_policy_errors(root, policy, manifest, None)
    if not errors and um.serialize(manifest) != data:
        errors.append(f"{um.MANIFEST_NAME} is not in the form the generator writes")
    v1 = load(root / DOWNLOADS / dum.MANIFEST_NAME) or {}
    for (platform, channel), name in um.FROM_V1.items():
        entry = (((manifest.get("platforms") or {}).get(platform) or {}).get("channels") or {}).get(channel)
        source = (v1.get("platforms") or {}).get(name)
        if entry is None:
            continue
        if source is None or any(entry.get(f) != source.get(f) for f in ("version", "file", "size", "sha256")):
            errors.append(f"{platform}/{channel} does not name the bytes {dum.MANIFEST_NAME} gives {name}")
    return errors


def check_live(root: Path, live_path: Path) -> list[str]:
    data = live_path.read_bytes()
    if not data.strip():
        return []
    live = json.loads(data)
    manifest = load(root / DOWNLOADS / um.MANIFEST_NAME)
    if manifest is None:
        return [f"a {um.MANIFEST_NAME} is live and this checkout has none"]
    return um.against_live(manifest, live)


# ---- self-test -----------------------------------------------------------------------------------

CLOCK = 1_796_180_000
SHA = "b" * 64


def fake_root(folder: Path) -> Path:
    root = folder / "root"
    (root / "config" / "updates").mkdir(parents=True)
    (root / "web" / "downloads").mkdir(parents=True)
    notes = root / "khandaq-android-trifa" / "scripts" / "release-notes"
    notes.mkdir(parents=True)
    (notes / "10840.json").write_text(json.dumps({"en-US": "Fixes.", "ru-RU": "Исправления.", "fr-FR": "Non."}),
                                      encoding="utf-8")
    (notes / "10850.json").write_text(json.dumps({"en-US": "More fixes.", "ar": "إصلاحات.", "zh-CN": "修复。"}),
                                      encoding="utf-8")
    ios = root / "khandaq-ios" / "scripts"
    (ios / "testflight-notes").mkdir(parents=True)
    (ios / "testflight-notes" / "143031.json").write_text(json.dumps({
        "en-US": "What to test in 143031:\n- Calls: one.\n- Groups: two.\nHow to check:\n1. Open a chat.",
        "ru": "Что проверить в 143031:\n- Звонки.\nКак проверить:\n1. Открыть чат."}), encoding="utf-8")
    (ios / "appstore-metadata.json").write_text(json.dumps({"versionString": "1.4.31", "locales": {
        "en-US": {"whatsNew": "A new look."}, "ar-SA": {"whatsNew": "مظهر جديد."}}}), encoding="utf-8")
    releases = root / "changelog" / "releases"
    releases.mkdir(parents=True)
    (releases / "2026-12-02-v0.2.98.json").write_text(json.dumps({"version": "0.2.98", "changes": [
        {"title": "Desktop: albums open", "platforms": ["desktop"]},
        {"title": "Android: battery", "platforms": ["android"]}]}), encoding="utf-8")
    return root


def fake_v1(version="0.2.98", serial=CLOCK - 86400, sha=SHA) -> dict:
    return {"schema": dum.SCHEMA, "serial": serial, "notesUrl": dum.NOTES_URL, "platforms": {
        name: {"version": version, "file": dum.PLATFORM_FILES[name], "size": 1000, "sha256": sha}
        for name in dum.PLATFORM_FILES}}


def fake_policy(**changes) -> dict:
    channel = {"kind": "regular", "rollout": 100, "remindHours": 72, "minimum": None}
    policy = {"enabled": True, "platforms": {
        "android": {"enabled": True, "channels": {"play": dict(channel, build=10840)}},
        "ios": {"enabled": True, "channels": {"appstore": None, "testflight": dict(channel, build=143031)}},
        "windows": {"enabled": True, "channels": {"installer": dict(channel), "zip": dict(channel)}},
        "macos": {"enabled": True, "channels": {"zip": dict(channel)}},
        "linux": {"enabled": True, "channels": {"deb": dict(channel), "portable": dict(channel)}}}}
    for path, value in changes.items():
        node = policy
        keys = path.split("__")
        for key in keys[:-1]:
            node = node[key]
        node[keys[-1]] = value
    return policy


TRUTH = {"android": {"build": 10840, "version": "0.2.98", "minOs": 26},
         "ios": {"build": 143031, "version": "1.4.34", "minOs": "15.0"}}


def stores(checked=CLOCK - 600, play=None, testflight=None, appstore=None) -> dict:
    state = {"checked": datetime.datetime.fromtimestamp(checked, datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")}
    if play:
        state["android"] = {"play": play}
    ios = {}
    if testflight:
        ios["testflight"] = testflight
    if appstore:
        ios["appstore"] = appstore
    if ios:
        state["ios"] = ios
    return state


def self_test() -> int:
    failures: list[str] = []

    def expect_refusal(name: str, needle: str, **kwargs):
        args = dict(policy=fake_policy(), v1=fake_v1(), previous=None, truth=TRUTH, stores=None, allowed=set(),
                    clock=CLOCK, direct=None)
        args.update(kwargs)
        try:
            generate(root, args["policy"], args["v1"], args["previous"], args["truth"], args["stores"],
                     args["allowed"], args["clock"], [], args["direct"])
        except Refused as exc:
            if needle not in str(exc):
                failures.append(f"{name}: refused, but for something else: {exc}")
            return
        failures.append(f"{name}: not refused")

    def make(**kwargs) -> tuple[dict, list[str]]:
        args = dict(policy=fake_policy(), v1=fake_v1(), previous=None, truth=TRUTH, stores=None, allowed=set(),
                    clock=CLOCK, direct=None)
        args.update(kwargs)
        warnings: list[str] = []
        manifest = generate(root, args["policy"], args["v1"], args["previous"], args["truth"], args["stores"],
                            args["allowed"], args["clock"], warnings, args["direct"])
        return manifest, warnings

    with tempfile.TemporaryDirectory(prefix="khandaq-update-manifest-") as folder:
        root = fake_root(Path(folder))
        # 1. Desktop only: the phones wait for their stores.
        first, warnings = make()
        keys = sorted(um.entries(first))
        if keys != ["linux/deb", "linux/portable", "macos/zip", "windows/installer", "windows/zip"]:
            failures.append(f"without the stores: channels {keys}, expected the five desktop ones")
        if not any("android/play" in w and "not confirmed" in w for w in warnings):
            failures.append("a phone build the stores did not confirm is not named in the notes")
        installer = first["platforms"]["windows"]["channels"]["installer"]
        if (installer["sha256"], installer["size"], installer["version"]) != (SHA, 1000, "0.2.98"):
            failures.append("the desktop entry is not the /1 entry's bytes")
        if installer["released"] != utc_date(CLOCK - 86400):
            failures.append(f"released {installer['released']}: not the day the /1 manifest was written")
        if installer.get("notes") != {"en": "- Desktop: albums open"}:
            failures.append(f"desktop notes {installer.get('notes')}: not the desktop changes of the release")
        if first["serial"] != CLOCK:
            failures.append(f"serial {first['serial']}, not the time it was written")
        if ref.read_manifest(um.serialize(first))["dropped"]:
            failures.append("the apps drop part of what was written")

        # 2. With the stores: phone entries from the project and the notes.
        confirmed = stores(play={"build": 10840, "status": "completed"}, testflight={"build": 143031})
        second, _ = make(stores=confirmed, previous=first)
        play = second["platforms"]["android"]["channels"].get("play")
        flight = second["platforms"]["ios"]["channels"].get("testflight")
        if play is None or flight is None:
            failures.append("confirmed builds were not written")
        else:
            if (play["build"], play["version"], play["minOs"], play["rollout"]) != (10840, "0.2.98", 26, 100):
                failures.append(f"the Play entry is not the project's: {play}")
            if play.get("notes") != {"en": "Fixes.", "ru": "Исправления."}:
                failures.append(f"Play notes {play.get('notes')}: not the Play notes of the versionCode")
            if flight.get("notes") != {"en": "- Calls: one.\n- Groups: two.", "ru": "- Звонки."}:
                failures.append(f"TestFlight notes {flight.get('notes')}: not What to Test before How to check")
            if flight["minOs"] != "15.0" or flight["released"] != utc_date(CLOCK - 600):
                failures.append(f"TestFlight entry: {flight}")
        if second["serial"] <= first["serial"]:
            failures.append("a changed manifest did not get a higher serial")

        # 3. A staged Play release: the rollout of apps that cannot ask Play follows its share.
        staged, _ = make(stores=stores(play={"build": 10840, "status": "inProgress", "userFraction": 0.123}))
        if staged["platforms"]["android"]["channels"]["play"]["rollout"] != 13:
            failures.append(f"staged at 12.3 %: rollout {staged['platforms']['android']['channels']['play']['rollout']}")
        tiny, _ = make(stores=stores(play={"build": 10840, "status": "inProgress", "userFraction": 0.001}))
        if tiny["platforms"]["android"]["channels"]["play"]["rollout"] != 1:
            failures.append("a staged release at 0.1 % paused the apps Play has chosen (rollout 0)")
        paused, _ = make(policy=fake_policy(platforms__android__channels__play__rollout=0),
                         stores=stores(play={"build": 10840, "status": "inProgress", "userFraction": 0.5}))
        if paused["platforms"]["android"]["channels"]["play"]["rollout"] != 0:
            failures.append("rollout 0 in the policy did not pause a staged Play release")
        # A deploy during the same staged release keeps the share: the build is the one before, the store the same.
        still, _ = make(stores=stores(play={"build": 10840, "status": "inProgress", "userFraction": 0.123}),
                        previous=staged, clock=CLOCK + 3600)
        if still["platforms"]["android"]["channels"]["play"]["rollout"] != 13 or still["serial"] != staged["serial"]:
            failures.append(f"a deploy during the staged release: rollout "
                            f"{still['platforms']['android']['channels']['play']['rollout']}, serial {still['serial']}")

        # 4. The same inputs again: the same serial; the file and its signature stay.
        again, _ = make(stores=confirmed, previous=second, clock=CLOCK + 3600)
        next_day, _ = make(previous=second, clock=CLOCK + 86400)
        if again != second or next_day != second:
            failures.append("the same manifest written again changed")
        path = root / DOWNLOADS / um.MANIFEST_NAME
        write(second, path)
        signature = path.with_name(path.name + ".sig")
        signature.write_bytes(b"signature")
        if write(again, path) or not signature.exists():
            failures.append("writing the same manifest again rewrote it or dropped its signature")
        if int(path.stat().st_mtime) != second["serial"]:
            failures.append("the file's mtime is not its serial")
        # The build before, once confirmed, needs no store any more; a policy change raises the serial.
        later, _ = make(policy=fake_policy(platforms__android__channels__play__rollout=50), previous=second,
                        clock=CLOCK - 5)
        if later["platforms"]["android"]["channels"]["play"]["rollout"] != 50 or later["serial"] != second["serial"] + 1:
            failures.append(f"a policy change: rollout or serial wrong ({later['serial']})")
        if write(later, path) or signature.exists():
            if signature.exists():
                failures.append("a changed manifest kept the old signature")
        else:
            failures.append("a changed manifest was not written")

        # 5. A newer build the store has not confirmed: the entry before stays whole.
        newer_policy = fake_policy(platforms__android__channels__play__build=10850,
                                   platforms__android__channels__play__kind="important")
        newer_truth = dict(TRUTH, android={"build": 10850, "version": "0.2.99", "minOs": 26})
        kept, warnings = make(policy=newer_policy, truth=newer_truth, previous=second)
        if kept["platforms"]["android"]["channels"]["play"] != second["platforms"]["android"]["channels"]["play"]:
            failures.append("an unconfirmed build changed the entry before")
        raised, _ = make(policy=newer_policy, truth=newer_truth, previous=second,
                         stores=stores(play={"build": 10850, "status": "completed"}))
        entry = raised["platforms"]["android"]["channels"]["play"]
        if (entry["build"], entry["kind"], sorted(entry.get("notes", {}))) != (10850, "important", ["ar", "en", "zh-Hans"]):
            failures.append(f"a confirmed newer build: {entry}")
        behind, warnings = make(policy=newer_policy, truth=newer_truth, previous=None,
                                stores=stores(play={"build": 10840, "status": "completed"}))
        if "play" in behind["platforms"].get("android", {}).get("channels", {}):
            failures.append("a build the store does not have yet was written")

        # 6. Refusals.
        expect_refusal("a build that is not the project's", "the project builds",
                       policy=newer_policy, stores=stores(play={"build": 10850, "status": "completed"}))
        expect_refusal("a build going back", "apps never go back",
                       policy=fake_policy(platforms__android__channels__play__build=10830), previous=second)
        expect_refusal("a channel taken away", "an entry is not taken away",
                       policy=fake_policy(platforms__android__channels__play=None), previous=second)
        expect_refusal("a desktop going back", "below the 0.2.98",
                       v1=fake_v1(version="0.2.97"), previous=first)
        lost = fake_v1()
        del lost["platforms"]["macos-zip"]
        expect_refusal("a desktop channel the /1 manifest lost", "has no macos-zip", v1=lost, previous=first)
        expect_refusal("a stale store state", "more than a day ago",
                       stores=stores(checked=CLOCK - 2 * 86400, play={"build": 10840, "status": "completed"}))
        expect_refusal("a staged release without its share", "userFraction",
                       stores=stores(play={"build": 10840, "status": "inProgress"}))
        expect_refusal("a halted release", "completed or inProgress",
                       stores=stores(play={"build": 10840, "status": "halted"}))
        minimum = {"build": 10835, "reason": "security", "detail": {"en": "A key could leak."}}
        with_minimum = fake_policy(platforms__android__channels__play__minimum=minimum)
        expect_refusal("a new minimum without --allow-minimum", "--allow-minimum android/play",
                       policy=with_minimum, stores=confirmed)
        try:
            allowed, _ = make(policy=with_minimum, stores=confirmed, allowed={"android/play"})
            if allowed["platforms"]["android"]["channels"]["play"].get("minimum") != minimum:
                failures.append("an allowed minimum was not written")
            make(policy=with_minimum, previous=allowed)
        except Refused as exc:
            failures.append(f"a minimum already published needed --allow-minimum again: {exc}")
        expect_refusal("a minimum above its entry", "drop the minimum",
                       policy=fake_policy(platforms__android__channels__play__minimum={"build": 10841, "reason": "security"}),
                       stores=confirmed, allowed={"android/play"})
        expect_refusal("a minimum without a reason", "needs a reason",
                       policy=fake_policy(platforms__android__channels__play__minimum={"build": 10835}))
        expect_refusal("a kind of required", "kind must be",
                       policy=fake_policy(platforms__windows__channels__zip__kind="required"))
        # 6a. The APK on khandaq.org (SYS-07): android/direct offers a new build only once this deploy publishes it.
        site = {"build": 10840, "kind": "regular", "rollout": 100, "remindHours": 72, "minimum": None}
        with_site = fake_policy(platforms__android__channels__direct=dict(site))
        waiting, warnings = make(policy=with_site, previous=first)
        if "direct" in waiting["platforms"].get("android", {}).get("channels", {}):
            failures.append("android/direct was written with no APK published")
        if not any("android/direct" in w and "--direct-apk" in w for w in warnings):
            failures.append(f"a direct build with no APK is not named in the notes: {warnings}")
        published, _ = make(policy=with_site, previous=first, direct={"build": 10840, "version": "0.2.98"})
        apk_entry = published["platforms"]["android"]["channels"].get("direct")
        if apk_entry != {"build": 10840, "version": "0.2.98", "released": utc_date(CLOCK), "minOs": 26,
                         "notesUrl": um.NOTES_URL, "notes": {"en": "Fixes.", "ru": "Исправления."}, "kind": "regular",
                         "rollout": 100, "remindHours": 72}:
            failures.append(f"the entry of the APK published: {apk_entry}")
        if "play" in published["platforms"]["android"]["channels"]:
            failures.append("the APK on khandaq.org confirmed the Play build")
        # A later deploy with no APK of its own keeps the entry as published, serial and all.
        kept_site, _ = make(policy=with_site, previous=published, clock=CLOCK + 86400)
        if kept_site != published:
            failures.append("a deploy without the APK changed android/direct")
        raised_site = fake_policy(platforms__android__channels__direct=dict(site, build=10850),
                                  platforms__android__channels__play=None)
        newer_apk = dict(TRUTH, android={"build": 10850, "version": "0.2.99", "minOs": 26})
        still_site, warnings = make(policy=raised_site, truth=newer_apk, previous=published)
        if still_site["platforms"]["android"]["channels"]["direct"] != apk_entry:
            failures.append("a direct build whose APK is not published changed the entry before")
        moved, _ = make(policy=raised_site, truth=newer_apk, previous=published,
                        direct={"build": 10850, "version": "0.2.99"}, clock=CLOCK + 60)
        if (moved["platforms"]["android"]["channels"]["direct"]["build"], moved["serial"] > published["serial"]) != (
                10850, True):
            failures.append(f"the APK of a newer build did not move android/direct: {moved['platforms']['android']}")
        expect_refusal("an APK the policy does not offer", "the policy offers none",
                       previous=first, direct={"build": 10840, "version": "0.2.98"})
        expect_refusal("an APK of another build than the policy's", "the policy names build 10840",
                       policy=with_site, previous=first, direct={"build": 10850, "version": "0.2.99"})
        expect_refusal("android/direct going back", "apps never go back",
                       policy=fake_policy(platforms__android__channels__direct=dict(site, build=10830)),
                       previous=published)
        expect_refusal("android/direct taken away", "an entry is not taken away", previous=published)
        if not any("below the live" in e for e in um.against_live(
                published, dict(moved, serial=published["serial"] - 1))):
            failures.append("against the live file: android/direct below the live one was taken")
        expect_refusal("a field the writer does not know", "does not know",
                       policy=fake_policy(platforms__linux__channels__deb__beta=True))
        (root / "khandaq-android-trifa" / "scripts" / "release-notes" / "10840.json").write_text(
            json.dumps({"en-US": "Fixes.\tTabbed."}), encoding="utf-8")
        expect_refusal("notes with a tab", "control character", stores=confirmed)

        # 6b. --check finds the refusals no store state changes (phone_policy_errors).
        for name, policy, previous, needle in (
                ("the project's builds", fake_policy(), None, None),
                ("the build the manifest before offers", newer_policy, raised, None),
                ("a Play build that is not the project's", newer_policy, None, "android/play: the policy names "
                                                                                  "build 10850, and the project builds"),
                ("an App Store build that is not the project's",
                 fake_policy(platforms__ios__channels__appstore=dict(fake_policy()["platforms"]["ios"]["channels"]
                                                                     ["testflight"], build=143030)),
                 None, "ios/appstore: the policy names build 143030, and the project builds 143031"),
                ("a build going back", fake_policy(platforms__android__channels__play__build=10830), second,
                 "apps never go back")):
            errors = phone_policy_errors(root, policy, previous, TRUTH)
            if needle is None and errors:
                failures.append(f"--check, {name}: refused: {errors}")
            if needle is not None and not any(needle in e for e in errors):
                failures.append(f"--check, {name}: {errors}")

        # 7. Against the live file.
        if um.against_live(second, second) or um.against_live(later, second):
            failures.append("the live file itself, or a newer one, was refused")
        for name, mine, live, needle in (
                ("a lower serial", second, later, "below the live"),
                ("the same serial, other content", dict(later, serial=second["serial"]), second, "other content"),
                ("a channel dropped", first, dict(second, serial=first["serial"] - 1), "drops it"),
                ("a lower build", raised, dict(raised, serial=raised["serial"] - 1, platforms=dict(
                    raised["platforms"], android={"enabled": True, "channels": {"play": dict(
                        raised["platforms"]["android"]["channels"]["play"], build=10860)}})), "below the live")):
            errors = um.against_live(mine, live)
            if not any(needle in e for e in errors):
                failures.append(f"against the live file, {name}: {errors}")

        # 8. What the writer refuses on its own.
        for name, broken, needle in (
                ("an unknown field", dict(second, beta=1), "does not know"),
                ("notes in an unknown language", copy.deepcopy(second), "pass over the notes"),
                ("a notesUrl elsewhere", copy.deepcopy(second), "not a page of"),
                ("too big", copy.deepcopy(second), "over the")):
            if name == "notes in an unknown language":
                broken["platforms"]["windows"]["channels"]["zip"]["notes"] = {"fr": "Non."}
            if name == "a notesUrl elsewhere":
                broken["platforms"]["windows"]["channels"]["zip"]["notesUrl"] = "https://example.org/"
            if name == "too big":
                for channel in broken["platforms"]["linux"]["channels"].values():
                    channel["notes"] = {"en": "x" * 500, "ru": "ы" * 500, "ar": "ع" * 500, "zh-Hans": "中" * 500}
                broken["platforms"]["linux"]["channels"]["deb"]["minimum"] = {
                    "version": "0.2.90", "reason": "security", "detail": {"en": "y" * 300}}
                broken["platforms"]["windows"]["future"] = "z" * ref.MANIFEST_LIMIT
            if not any(needle in e for e in um.validate(broken)):
                failures.append(f"the writer took {name}: {um.validate(broken)}")

        # 9. what_to_test and the cut to 500.
        cut = um.what_to_test("What to test in 1:\n- A.\n- Open:\n  more\nHow to check:\n1. B.")
        if cut != "- A.\n- Open:\n  more":
            failures.append(f"what_to_test: {cut!r}")
        long_lines = "\n".join(f"- line {n} " + "x" * 80 for n in range(10))
        short = ref.shorten(long_lines)
        if short is None or ref.utf16_length(short) > ref.NOTES_LIMIT or not long_lines.startswith(short) \
                or not short.endswith("x"):
            failures.append(f"a long text is not cut at its last whole line: {short!r}")

    if failures:
        for failure in failures:
            print(f"FAIL: {failure}", file=sys.stderr)
        return 1
    print("ok: generate-update-manifest.py self-test")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--store-state", type=Path)
    parser.add_argument("--direct-apk", type=Path, help="the APK this deploy publishes on khandaq.org")
    parser.add_argument("--allow-minimum", action="append", default=[])
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--against-live", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        return self_test()
    if args.check:
        errors = check(ROOT)
        for error in errors:
            print(f"::error::{error}", file=sys.stderr)
        if not errors:
            print(f"ok: the update policy, and {um.MANIFEST_NAME} if committed, are what the apps read")
        return 1 if errors else 0
    if args.against_live:
        errors = check_live(ROOT, args.against_live)
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        return 1 if errors else 0
    return run(ROOT, args.store_state, set(args.allow_minimum), int(time.time()), args.direct_apk)


if __name__ == "__main__":
    sys.exit(main())
