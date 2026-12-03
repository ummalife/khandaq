#!/usr/bin/env python3
"""Task 15: ask Google Play and App Store Connect which phone builds are live, for
generate-update-manifest.py --store-state (docs/UPDATES.md, section 12.2).

An update manifest names a phone build only once its store gives it to people: the app would
otherwise send them to a store page with nothing to install. This writes what the stores say now:

    {"checked": "2026-12-03T10:00:00Z",
     "android": {"play": {"build": 10840, "status": "completed"}},
     "ios": {"appstore": {"build": 143006, "version": "1.4.31"}, "testflight": {"build": 143031}}}

  * play: the highest versionCode of the production track whose release is completed or staged
    (inProgress, with its userFraction); a halted or draft release is not live;
  * appstore: the build of the App Store version that is ready for sale;
  * testflight: the highest valid, unexpired build in the testers' group "Khandaq Alpha".

It only reads. The Play edit it opens to read the track is deleted again without a commit, as
khandaq-android-trifa/scripts/play-api.py does. It runs on the release machine, which has the Play
service account and the App Store Connect key those scripts use; a store it cannot ask is left out,
and the generator then keeps that store's entry as the live manifest has it.

    update-store-state.py --out FILE
    update-store-state.py --self-test
"""
from __future__ import annotations

import argparse
import datetime
import importlib.util
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PLAY_SCRIPT = ROOT / "khandaq-android-trifa" / "scripts" / "play-api.py"
ASC_SCRIPT = ROOT / "khandaq-ios" / "scripts" / "distribute-testflight.py"


def module(path: Path, name: str):
    spec = importlib.util.spec_from_file_location(name, path)
    loaded = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(loaded)
    return loaded


def whole(text) -> int | None:
    text = str(text)
    return int(text) if text.isascii() and text.isdigit() and not text.startswith("0") else None


def play_state(track: dict) -> dict | None:
    """The production track (edits.tracks.get) to {build, status, userFraction?}."""
    best = None
    for release in track.get("releases") or []:
        status = release.get("status")
        if status not in ("completed", "inProgress"):
            continue
        for code in release.get("versionCodes") or []:
            build = whole(code)
            if build is None or (best is not None and build <= best["build"]):
                continue
            candidate = {"build": build, "status": status}
            if status == "inProgress":
                fraction = release.get("userFraction")
                if isinstance(fraction, bool) or not isinstance(fraction, (int, float)) or not 0 < fraction < 1:
                    continue
                candidate["userFraction"] = fraction
            best = candidate
    return best


def appstore_state(versions: list[dict], build_of) -> dict | None:
    """The iOS App Store version ready for sale, and its build (build_of(version id) -> build)."""
    for version in versions:
        attributes = version.get("attributes") or {}
        if attributes.get("platform") == "IOS" and attributes.get("appStoreState") == "READY_FOR_SALE":
            build = build_of(version["id"])
            if build is None:
                return None
            return {"build": build, "version": attributes.get("versionString")}
    return None


def testflight_state(builds: list[dict]) -> dict | None:
    """The builds of the testers' group to the highest that is valid and not expired."""
    found = [whole((b.get("attributes") or {}).get("version")) for b in builds
             if (b.get("attributes") or {}).get("processingState") == "VALID"
             and (b.get("attributes") or {}).get("expired") is False]
    found = [build for build in found if build is not None]
    return {"build": max(found)} if found else None


def ask_play() -> dict | None:
    play = module(PLAY_SCRIPT, "play_api")
    token = play.access_token()
    edit = play.api(token, "POST", f"/applications/{play.PACKAGE}/edits", {})
    try:
        track = play.api(token, "GET", f"/applications/{play.PACKAGE}/edits/{edit['id']}/tracks/production")
    finally:
        play.api(token, "DELETE", f"/applications/{play.PACKAGE}/edits/{edit['id']}")
    return play_state(track)


def ask_app_store() -> dict:
    asc = module(ASC_SCRIPT, "distribute_testflight")
    config = asc.load_config()
    app_id = asc.resolve_app_id(config)

    def build_of(version_id: str) -> int | None:
        data = asc.api(config, "GET", f"/v1/appStoreVersions/{version_id}/build").get("data") or {}
        return whole((data.get("attributes") or {}).get("version"))

    out = {}
    versions = asc.api(config, "GET", f"/v1/apps/{app_id}/appStoreVersions?limit=20").get("data", [])
    appstore = appstore_state(versions, build_of)
    if appstore is not None:
        out["appstore"] = appstore
    groups = asc.api(config, "GET", f"/v1/apps/{app_id}/betaGroups?limit=50").get("data", [])
    group = next((g for g in groups if (g.get("attributes") or {}).get("name") == asc.TARGETED_GROUP_NAME), None)
    if group is not None:
        builds = asc.api(config, "GET", f"/v1/betaGroups/{group['id']}/builds?limit=200").get("data", [])
        testflight = testflight_state(builds)
        if testflight is not None:
            out["testflight"] = testflight
    return out


def ask(now: datetime.datetime) -> dict:
    state = {"checked": now.strftime("%Y-%m-%dT%H:%M:%SZ")}
    try:
        play = ask_play()
        if play is not None:
            state["android"] = {"play": play}
    except Exception as exc:  # noqa: BLE001 - a store that cannot be asked is left out, never guessed
        print(f"    note: Google Play was not asked ({type(exc).__name__}: {exc})", file=sys.stderr)
    try:
        ios = ask_app_store()
        if ios:
            state["ios"] = ios
    except Exception as exc:  # noqa: BLE001
        print(f"    note: App Store Connect was not asked ({type(exc).__name__}: {exc})", file=sys.stderr)
    return state


def self_test() -> int:
    failures = []
    track = {"track": "production", "releases": [
        {"versionCodes": ["10830"], "status": "completed"},
        {"versionCodes": ["10840"], "status": "inProgress", "userFraction": 0.2},
        {"versionCodes": ["10850"], "status": "halted", "userFraction": 0.05},
        {"versionCodes": ["10860"], "status": "draft"}]}
    if play_state(track) != {"build": 10840, "status": "inProgress", "userFraction": 0.2}:
        failures.append(f"play: {play_state(track)}")
    if play_state({"releases": [{"versionCodes": ["10840"], "status": "completed"}]}) != \
            {"build": 10840, "status": "completed"}:
        failures.append("play: a completed release")
    if play_state({"releases": [{"versionCodes": ["10840"], "status": "inProgress"}]}) is not None:
        failures.append("play: a staged release without its share was taken")
    if play_state({"releases": []}) is not None:
        failures.append("play: an empty track")
    versions = [{"id": "a", "attributes": {"platform": "IOS", "appStoreState": "PREPARE_FOR_SUBMISSION",
                                           "versionString": "1.4.34"}},
                {"id": "b", "attributes": {"platform": "IOS", "appStoreState": "READY_FOR_SALE",
                                           "versionString": "1.4.31"}}]
    if appstore_state(versions, {"b": 143006}.get) != {"build": 143006, "version": "1.4.31"}:
        failures.append(f"appstore: {appstore_state(versions, {'b': 143006}.get)}")
    if appstore_state(versions[:1], {"a": 143031}.get) is not None:
        failures.append("appstore: a version not on sale was taken")
    builds = [{"attributes": {"version": "143031", "processingState": "VALID", "expired": False}},
              {"attributes": {"version": "143032", "processingState": "PROCESSING", "expired": False}},
              {"attributes": {"version": "143040", "processingState": "VALID", "expired": True}},
              {"attributes": {"version": "143029", "processingState": "VALID", "expired": False}}]
    if testflight_state(builds) != {"build": 143031}:
        failures.append(f"testflight: {testflight_state(builds)}")
    for failure in failures:
        print(f"FAIL: {failure}", file=sys.stderr)
    if not failures:
        print("ok: update-store-state.py self-test")
    return 1 if failures else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        return self_test()
    if args.out is None:
        parser.error("--out FILE or --self-test")
    state = ask(datetime.datetime.now(datetime.timezone.utc))
    args.out.write_text(json.dumps(state, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(json.dumps(state, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
