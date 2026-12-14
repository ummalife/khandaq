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

KHANDAQ (07.12.2026): the App Store is also asked without any key, by Apple's public lookup
(https://itunes.apple.com/lookup?id=6778094710), which says the version on sale but not its build. An
App Store version has exactly one build, so when that version is the project's MARKETING_VERSION the
build on sale is the project's CURRENT_PROJECT_VERSION; when it is another version, the project's
build is not on sale and the appstore entry is left out. With the key, App Store Connect's answer is
taken, and the public one must agree with it on the version.

    update-store-state.py --out FILE
    update-store-state.py --self-test
"""
from __future__ import annotations

import argparse
import datetime
import importlib.util
import json
import secrets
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


APP_STORE_LOOKUP = "https://itunes.apple.com/lookup?id=6778094710"


def fresh_lookup_url(base: str = APP_STORE_LOOKUP) -> str:
    """The lookup with a query parameter of its own (&t=), so the answer is Apple's now, never a CDN's copy.

    KHANDAQ (iOS 1.4.41, 14-15.12.2026): the bare URL is served from Akamai's cache with max-age 74676 s. For hours
    after 1.4.41 went on sale it gave 1.4.40 while App Store Connect said 1.4.41, so the appstore entry was left out
    as a disagreement. The same helper is in scripts/generate-release-manifest.py."""
    return f"{base}&t={secrets.token_hex(8)}"
PBX = ROOT / "khandaq-ios" / "Antidote.xcodeproj" / "project.pbxproj"


def public_appstore_state(answer: dict, project: dict) -> dict | None:
    """The public lookup's answer to the appstore state: the project's build when the version on sale is the
    project's version; None when another version is on sale or the answer is not about Khandaq."""
    results = answer.get("results") if isinstance(answer, dict) else None
    if not results:
        return None
    app = results[0]
    if str(app.get("trackId")) != "6778094710" or app.get("bundleId") != "org.khandaq.messenger":
        return None
    if app.get("version") != project["version"]:
        return None
    return {"build": project["build"], "version": project["version"]}


def project_ios() -> dict:
    import re

    text = PBX.read_text(encoding="utf-8")
    versions = set(re.findall(r"^\s*MARKETING_VERSION = ([0-9.]+);", text, re.M))
    builds = set(re.findall(r"^\s*CURRENT_PROJECT_VERSION = (\d+);", text, re.M))
    if len(versions) != 1 or len(builds) != 1:
        raise ValueError(f"the project's iOS version {sorted(versions)} or build {sorted(builds)} is not one value")
    return {"version": versions.pop(), "build": int(builds.pop())}


def ask_app_store_public() -> tuple[dict | None, str | None]:
    """(the appstore state the public lookup supports, the version it says is on sale)."""
    import urllib.request

    request = urllib.request.Request(fresh_lookup_url(), headers={"User-Agent": "khandaq-store-state"})
    with urllib.request.urlopen(request, timeout=30) as response:
        answer = json.loads(response.read().decode("utf-8"))
    on_sale = ((answer.get("results") or [{}])[0]).get("version")
    return public_appstore_state(answer, project_ios()), on_sale


def ask(now: datetime.datetime) -> dict:
    state = {"checked": now.strftime("%Y-%m-%dT%H:%M:%SZ")}
    try:
        play = ask_play()
        if play is not None:
            state["android"] = {"play": play}
    except Exception as exc:  # noqa: BLE001 - a store that cannot be asked is left out, never guessed
        print(f"    note: Google Play was not asked ({type(exc).__name__}: {exc})", file=sys.stderr)
    ios = {}
    try:
        ios = ask_app_store()
    except Exception as exc:  # noqa: BLE001
        print(f"    note: App Store Connect was not asked ({type(exc).__name__}: {exc})", file=sys.stderr)
    try:
        public, on_sale = ask_app_store_public()
        print(f"    the App Store's public lookup: {on_sale} on sale", file=sys.stderr)
        if "appstore" in ios:
            if ios["appstore"].get("version") != on_sale:
                # The two answers disagree (one of them lags): neither is taken.
                print(f"    note: App Store Connect says {ios['appstore'].get('version')} is on sale, the public "
                      f"lookup {on_sale}; the appstore entry is left out", file=sys.stderr)
                del ios["appstore"]
        elif public is not None:
            ios["appstore"] = public
    except Exception as exc:  # noqa: BLE001
        print(f"    note: the App Store's public lookup was not asked ({type(exc).__name__}: {exc})", file=sys.stderr)
    if ios:
        state["ios"] = ios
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
    project = {"version": "1.4.34", "build": 143033}
    sale = {"results": [{"trackId": 6778094710, "bundleId": "org.khandaq.messenger", "version": "1.4.34"}]}
    if public_appstore_state(sale, project) != {"build": 143033, "version": "1.4.34"}:
        failures.append(f"public: the project's version on sale: {public_appstore_state(sale, project)}")
    behind = {"results": [{"trackId": 6778094710, "bundleId": "org.khandaq.messenger", "version": "1.4.33"}]}
    if public_appstore_state(behind, project) is not None:
        failures.append("public: an older version on sale was taken for the project's build")
    other = {"results": [{"trackId": 1, "bundleId": "com.example", "version": "1.4.34"}]}
    if public_appstore_state(other, project) is not None or public_appstore_state({"results": []}, project) is not None:
        failures.append("public: an answer about another app, or none, was taken")
    # Each ask is a query of its own, past the CDN's copy of the bare URL (1.4.41, 14-15.12.2026).
    first, second = fresh_lookup_url(), fresh_lookup_url()
    if first == second or not all(url.startswith(APP_STORE_LOOKUP + "&t=") and len(url) > len(APP_STORE_LOOKUP) + 3
                                  for url in (first, second)):
        failures.append(f"public: the lookup is not a query of its own each time: {first} {second}")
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
