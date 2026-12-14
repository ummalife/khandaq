#!/usr/bin/env python3
"""Write the files the operating systems read before they let Khandaq open khandaq.org links.

KHANDAQ (links, task 11). docs/LINKS.md section 3: iOS opens https://khandaq.org/<kind>#<body> in
the app (a Universal Link) only when https://khandaq.org/.well-known/apple-app-site-association names
the app, and Android opens it in the app (a verified App Link) only when
https://khandaq.org/.well-known/assetlinks.json names the package and the certificate it is signed
with. A wrong team, bundle id, package or fingerprint, or a pattern wider than the contract's, fails
silently: the link opens the invitation page in the browser and nobody is told why. So the files are
not typed.

The AASA is written from the places the app's identity already lives:

  * the team: DEVELOPMENT_TEAM of khandaq-ios/Antidote.xcodeproj/project.pbxproj, one value across
    every target;
  * the bundle id: ios.bundleId of web/release-manifest.json, which check-release-metadata.py holds
    to the project;
  * the paths: the contract's single component, "/" "/?", every one-character path, the same set the
    nginx location ^/[a-z]$ serves the invitation page for (a capital letter or a digit opens the app,
    which rejects it as unknown_kind, rather than a 404 page).

assetlinks.json names android.applicationId of web/release-manifest.json (com.khandaq.messenger:
Play and every install use it; org.khandaq.messenger is only the code namespace) and the SHA-256 of
two certificates, in this order, as the release session read them from the Play Console:

  1. the Play App Signing key: Google re-signs every install from Play with it, and the APK on
     khandaq.org/downloads is Google Play's own (since 0.2.111, scripts/site_apk.py);
  2. the upload key: the release builds installed outside Play (the release session's emulator).

Testers' APKs are signed with another key: they fall back to the khandaq:// filter, which needs no
verification. A fingerprint is 32 bytes as upper-case hex pairs
joined by colons, the form the Play Console and keytool print; any other form, a third value or a
missing one fails the check. Changing a certificate means changing APP_SIGNING_FINGERPRINTS here.

    scripts/generate-app-links.py           # write the files
    scripts/generate-app-links.py --check   # fail when a committed file differs or breaks the rules
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / "web"
WELL_KNOWN = WEB / ".well-known"
AASA = WELL_KNOWN / "apple-app-site-association"
ASSETLINKS = WELL_KNOWN / "assetlinks.json"
MANIFEST = WEB / "release-manifest.json"
PBXPROJ = ROOT / "khandaq-ios" / "Antidote.xcodeproj" / "project.pbxproj"

TEAM_ID = re.compile(r"[A-Z0-9]{10}")
BUNDLE_ID = re.compile(r"[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+")
COMPONENT = {"/": "/?", "comment": "Khandaq links: /<kind>#<body>, docs/LINKS.md"}

# The certificates Android checks an app against before it hands it khandaq.org links, in this order.
APP_SIGNING_FINGERPRINTS = (
    # Play App Signing key (Play Console, App integrity): what every install from Play is signed with, and the APK of
    # khandaq.org (scripts/site_apk.py CERTIFICATE, which its self-test holds to this one).
    "F6:FA:D4:E9:5D:EC:C5:9B:B9:DF:36:71:0B:F1:88:A1:9D:E9:B2:A6:2E:CF:70:98:08:20:EE:FC:2C:C7:84:2A",
    # Upload key: the release builds installed without Play, on the release session's emulator.
    "D9:AF:BB:34:AD:2E:D1:8D:48:26:38:12:14:3E:B0:4A:9D:E9:44:B6:CA:1E:88:AA:CA:A5:63:58:48:BF:4C:5E",
)
# SHA-256: 32 bytes, upper-case hex, colons between them.
FINGERPRINT = re.compile(r"[0-9A-F]{2}(?::[0-9A-F]{2}){31}")
HANDLE_ALL_URLS = "delegate_permission/common.handle_all_urls"
PACKAGE = re.compile(r"[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*)+")


class AppLinksError(Exception):
    pass


def team_id() -> str:
    teams = set(re.findall(r"DEVELOPMENT_TEAM = ([^;]+);", PBXPROJ.read_text(encoding="utf-8")))
    if len(teams) != 1:
        raise AppLinksError(f"{PBXPROJ.relative_to(ROOT)} names {len(teams)} development teams "
                            f"({', '.join(sorted(teams)) or 'none'}); the AASA can name only the app's one")
    team = teams.pop().strip().strip('"')
    if not TEAM_ID.fullmatch(team):
        raise AppLinksError(f"DEVELOPMENT_TEAM {team!r} is not an Apple team id (ten capitals and digits)")
    return team


def manifest() -> dict:
    return json.loads(MANIFEST.read_text(encoding="utf-8"))


def render_aasa() -> str:
    bundle = manifest()["ios"]["bundleId"]
    if not BUNDLE_ID.fullmatch(bundle):
        raise AppLinksError(f"release-manifest.json ios.bundleId {bundle!r} is not a bundle id")
    data = {"applinks": {"details": [{"appIDs": [f"{team_id()}.{bundle}"], "components": [COMPONENT]}]}}
    return json.dumps(data, indent=2, ensure_ascii=True) + "\n"


def check_aasa(text: str) -> list[str]:
    """What Apple's reader and the contract require of the file, beyond matching render_aasa()."""
    problems = []
    try:
        data = json.loads(text)
    except ValueError as exc:
        return [f"{AASA.relative_to(ROOT)} is not JSON ({exc})"]
    details = data.get("applinks", {}).get("details") if isinstance(data, dict) else None
    if set(data) != {"applinks"} or not isinstance(details, list) or len(details) != 1:
        return [f"{AASA.relative_to(ROOT)}: one applinks entry with one detail, and nothing else "
                f"(no webcredentials, no appclips: the contract asks for links only)"]
    detail = details[0]
    if set(detail) != {"appIDs", "components"}:
        problems.append(f"the detail carries {sorted(detail)}, not appIDs and components "
                        f"(the old paths key is for iOS 12 and would widen the match)")
    if detail.get("components") != [COMPONENT]:
        problems.append("components is not the contract's single {\"/\": \"/?\"}: any wider pattern "
                        "hands the app khandaq.org pages it cannot open")
    if len(text.encode("utf-8")) > 128 * 1024:
        problems.append("the file is over Apple's 128 KB limit")
    return problems


def fingerprint_problems(values: object) -> list[str]:
    """Why a list of certificate fingerprints is not the two this app is signed with, if it is not."""
    if not isinstance(values, list) or not all(isinstance(v, str) for v in values):
        return ["sha256_cert_fingerprints is not a list of strings"]
    problems = [f"fingerprint {v!r} is not 32 bytes of upper-case hex joined by colons"
                for v in values if not FINGERPRINT.fullmatch(v)]
    if len(set(values)) != len(values):
        problems.append("a fingerprint is listed twice")
    if values != list(APP_SIGNING_FINGERPRINTS):
        problems.append(f"the fingerprints are not exactly these {len(APP_SIGNING_FINGERPRINTS)}, in this order: "
                        f"{', '.join(APP_SIGNING_FINGERPRINTS)}")
    return problems


def android_package() -> str:
    package = manifest()["android"]["applicationId"]
    if not PACKAGE.fullmatch(package):
        raise AppLinksError(f"release-manifest.json android.applicationId {package!r} is not a package name")
    return package


def render_assetlinks() -> str:
    for value in APP_SIGNING_FINGERPRINTS:
        if not FINGERPRINT.fullmatch(value):
            raise AppLinksError(f"APP_SIGNING_FINGERPRINTS: {value!r} is not 32 bytes of upper-case hex joined by colons")
    data = [{
        "relation": [HANDLE_ALL_URLS],
        "target": {
            "namespace": "android_app",
            "package_name": android_package(),
            "sha256_cert_fingerprints": list(APP_SIGNING_FINGERPRINTS),
        },
    }]
    return json.dumps(data, indent=2, ensure_ascii=True) + "\n"


def check_assetlinks(text: str) -> list[str]:
    """What Android's verifier and the contract require of the file, beyond matching render_assetlinks()."""
    try:
        data = json.loads(text)
    except ValueError as exc:
        return [f"{ASSETLINKS.relative_to(ROOT)} is not JSON ({exc})"]
    if not isinstance(data, list) or len(data) != 1 or not isinstance(data[0], dict):
        return ["one statement, for the app, and nothing else"]
    statement = data[0]
    target = statement.get("target")
    problems = []
    if set(statement) != {"relation", "target"} or statement.get("relation") != [HANDLE_ALL_URLS]:
        problems.append(f"the statement is not relation [{HANDLE_ALL_URLS}] and a target")
    if not isinstance(target, dict) or set(target) != {"namespace", "package_name", "sha256_cert_fingerprints"}:
        return problems + ["the target is not namespace, package_name and sha256_cert_fingerprints"]
    if target["namespace"] != "android_app":
        problems.append(f"namespace is {target['namespace']!r}, not android_app")
    if target["package_name"] != android_package():
        problems.append(f"package_name is {target['package_name']!r}, not {android_package()} (release-manifest.json)")
    return problems + fingerprint_problems(target["sha256_cert_fingerprints"])


def malformed_samples() -> dict[str, object]:
    """Fingerprint lists the check must refuse: wrong forms of the app's values, and wrong sets."""
    play, upload = APP_SIGNING_FINGERPRINTS
    return {
        "lower case": [play.lower(), upload],
        "31 bytes": [play[:-3], upload],
        "33 bytes": [play + ":00", upload],
        "no colons": [play.replace(":", ""), upload],
        "dashes": [play.replace(":", "-"), upload],
        "spaces": [play, " " + upload],
        "one value": [play],
        "a third value": [play, upload, "00:" * 31 + "00"],
        "the order swapped": [upload, play],
        "twice": [play, play],
        "another byte": [play[:-2] + ("2B" if play[-2:] != "2B" else "2C"), upload],
        "a string": play,
    }


def self_test() -> list[str]:
    """The fingerprint check must refuse what is not the app's two values, or it proves nothing."""
    failed = [f"the check accepts {what}" for what, values in malformed_samples().items()
              if not fingerprint_problems(values)]
    if fingerprint_problems(list(APP_SIGNING_FINGERPRINTS)):
        failed.append("the check refuses the app's own two fingerprints")
    return failed


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    ap.add_argument("--check", action="store_true", help="fail when the committed files are stale; write nothing")
    args = ap.parse_args()
    try:
        outputs = [(AASA, render_aasa(), check_aasa), (ASSETLINKS, render_assetlinks(), check_assetlinks)]
    except (AppLinksError, OSError, KeyError, ValueError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1

    if args.check:
        problems = [f"self-test: {line}" for line in self_test()]
        for path, want, rules in outputs:
            name = path.relative_to(ROOT)
            if not path.is_file():
                problems.append(f"{name} is missing; run scripts/generate-app-links.py")
                continue
            have = path.read_text(encoding="utf-8")
            problems += [f"{name}: {line}" for line in rules(have)]
            if have != want:
                problems.append(f"{name} is not what scripts/generate-app-links.py writes from the project")
        if problems:
            for line in problems:
                print(f"FAIL: {line}", file=sys.stderr)
            return 1
        print("ok: " + ", ".join(str(path.relative_to(ROOT)) for path, _, _ in outputs)
              + " name the app as the project does and keep to docs/LINKS.md section 3; assetlinks.json "
              f"holds exactly the {len(APP_SIGNING_FINGERPRINTS)} certificate fingerprints, each 32 upper-case "
              f"bytes joined by colons; the fingerprint check refused all {len(malformed_samples())} malformed samples")
        return 0

    WELL_KNOWN.mkdir(parents=True, exist_ok=True)
    for path, want, rules in outputs:
        problems = rules(want)
        if problems:
            for line in problems:
                print(f"FAIL: {line}", file=sys.stderr)
            return 1
        changed = not path.is_file() or path.read_text(encoding="utf-8") != want
        path.write_text(want, encoding="utf-8")
        print(f"{'written' if changed else 'unchanged'}: {path.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
