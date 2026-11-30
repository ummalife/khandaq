#!/usr/bin/env python3
"""Write the files the operating systems read before they let Khandaq open khandaq.org links.

KHANDAQ (links, task 11). docs/LINKS.md section 3: iOS opens https://khandaq.org/<kind>#<body> in
the app (a Universal Link) only when https://khandaq.org/.well-known/apple-app-site-association names
the app. A wrong team, a wrong bundle id or a pattern wider than the contract's fails silently: the
link opens the invitation page in Safari and nobody is told why. So the file is not typed. It is
written here from the places the app's identity already lives:

  * the team: DEVELOPMENT_TEAM of khandaq-ios/Antidote.xcodeproj/project.pbxproj, one value across
    every target;
  * the bundle id: ios.bundleId of web/release-manifest.json, which check-release-metadata.py holds
    to the project;
  * the paths: the contract's single component, "/" "/?", every one-character path, the same set the
    nginx location ^/[a-z]$ serves the invitation page for (a capital letter or a digit opens the app,
    which rejects it as unknown_kind, rather than a 404 page).

    scripts/generate-app-links.py           # write the file
    scripts/generate-app-links.py --check   # fail when the committed file differs or breaks the rules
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
MANIFEST = WEB / "release-manifest.json"
PBXPROJ = ROOT / "khandaq-ios" / "Antidote.xcodeproj" / "project.pbxproj"

TEAM_ID = re.compile(r"[A-Z0-9]{10}")
BUNDLE_ID = re.compile(r"[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+")
COMPONENT = {"/": "/?", "comment": "Khandaq links: /<kind>#<body>, docs/LINKS.md"}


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


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    ap.add_argument("--check", action="store_true", help="fail when the committed files are stale; write nothing")
    args = ap.parse_args()
    try:
        outputs = [(AASA, render_aasa(), check_aasa)]
    except (AppLinksError, OSError, KeyError, ValueError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1

    if args.check:
        problems = []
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
              + " name the app as the project does and keep to docs/LINKS.md section 3")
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
