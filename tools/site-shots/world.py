#!/usr/bin/env python3
"""The made-up demo world of the site's screenshots, in every language of khandaq.org (site shots, 09.12.2026).

tools/site-shots/world/<code>.json holds, for each language of tools/site-i18n/languages.json, the names and texts
of the demo world the apps show in their screenshots: the keys of the iOS mock (OCTManagerMock, AppStoreLocalizable
demo_*) and a few of the site's own (site_*). No real people: the names are the made-up ones of the store frames,
written in each language's script.

The phones' screens of the site come from Android, whose release speaks all 37 languages, and the computer's from
the desktop:
- Android: this script writes the strings into the debug build's resources (src/debug/res/values-*/air_demo_world.xml),
  which a release build never holds;
- desktop: tools/site-shots/desk_seed.py seeds test profiles from it.
The iPad screen keeps the mock's own texts (khandaq-ios AppStoreLocalizable), in the four languages the App Store
version speaks.

    python3 -I tools/site-shots/world.py --check     # every language whole, and the Android files up to date
    python3 -I tools/site-shots/world.py --android   # write the Android debug strings
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path
from xml.sax.saxutils import escape

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORLD = HERE / "world"
LANGUAGES = ROOT / "tools" / "site-i18n" / "languages.json"
ANDROID_RES = ROOT / "khandaq-android-trifa" / "android-refimpl-app" / "app" / "src" / "debug" / "res"
FORBIDDEN = re.compile("[\u2014\u2013\u2026]")
PLACEHOLDERS = ("%d", "%@")

# The Android resource qualifier of a site language where the two differ.
ANDROID_QUALIFIER = {"id": "in", "zh": "zh-rCN", "pnb": "pa-rPK"}
# Written by hand before this file: values/ (English) and values-ru/.
ANDROID_HAND = {"en", "ru"}

# The Android demo world's string names (AirDemoWorld) and the key of the world each one takes. Android has
# Ibrahim Gasanov where iOS has Bilal Haddad, so Bilal's lines are Ibrahim's there.
ANDROID_KEYS = {
    "air_demo_name_self": "demo_s3_self",
    "air_demo_self_status": "demo_s3_self_status",
    "air_demo_name_amina": "demo_s2_amina",
    "air_demo_amina_status": "demo_s2_amina_status",
    **{f"air_demo_amina_{n}": f"demo_s2_amina_{n}" for n in range(1, 9)},
    "air_demo_name_yusuf": "demo_s2_yusuf",
    **{f"air_demo_yusuf_{n}": f"demo_s2_yusuf_{n}" for n in range(1, 6)},
    # The days before in Yusuf's chat: his photo's caption, our question, his list (texts of other frames).
    "air_demo_yusuf_caption": "demo_s3_bilal_caption",
    "air_demo_yusuf_train": "demo_s2_bilal_failed",
    "air_demo_yusuf_packing": "site_doc_caption",
    "air_demo_name_ibrahim": "demo_s3_peer_ibrahim",
    "air_demo_ibrahim_1": "demo_s2_bilal_1",
    "air_demo_ibrahim_2": "demo_s2_bilal_2",
    "air_demo_name_long": "demo_s2_long",
    "air_demo_long_1": "demo_s2_long_1",
    "air_demo_name_leila": "demo_s2_leila",
    "air_demo_request_1": "demo_s3_request_1",
    "air_demo_saved_1": "demo_s2_saved_1",
    "air_demo_saved_2": "demo_s2_saved_2",
    "air_demo_name_hiking": "demo_s2_group_founder",
    "air_demo_name_khadija": "demo_s3_peer_khadija",
    "air_demo_name_omar": "demo_s3_peer_omar",
    "air_demo_name_zaynab": "demo_s3_peer_zaynab",
    "air_demo_name_hamza": "demo_s3_peer_hamza",
    "air_demo_name_maryam": "demo_s3_peer_maryam",
    "air_demo_group_1": "demo_s2_group_1",
    "air_demo_group_ibrahim": "demo_s3_group_bilal",
    "air_demo_group_omar": "demo_s3_group_omar",
    "air_demo_group_khadija_format": "demo_s3_group_khadija_format",
    "air_demo_group_self": "demo_s3_group_self",
    "air_demo_name_mosque": "demo_s2_group_observer",
    "air_demo_name_imam": "demo_s2_group_peer_imam",
    "air_demo_listener_format": "demo_s3_listener_format",
    "air_demo_group_2": "demo_s2_group_2",
    "air_demo_group_hamza": "demo_s3_group_hamza",
    "air_demo_contact_format": "demo_s2_bulk_format",
    "air_demo_bulk_message": "demo_s2_bulk_message",
}


# The keys that name a person or a group.
NAME_KEYS = ("demo_s3_self", "demo_s2_amina", "demo_s2_yusuf", "demo_s2_bilal", "demo_s2_long", "demo_s2_leila",
             "demo_s3_peer_khadija", "demo_s3_peer_omar", "demo_s3_peer_zaynab", "demo_s3_peer_ibrahim",
             "demo_s3_peer_maryam", "demo_s3_peer_hamza", "demo_s3_timur", "demo_s2_group_founder",
             "demo_s2_group_observer", "demo_s2_group_peer_imam", "demo_s3_invite_book", "demo_s3_invite_family",
             "demo_s3_band_invite_group")


def languages() -> list[str]:
    return [lang["code"] for lang in json.loads(LANGUAGES.read_text(encoding="utf-8"))["languages"]]


def load(code: str) -> dict[str, str]:
    return json.loads((WORLD / f"{code}.json").read_text(encoding="utf-8"))["strings"]


def problems() -> list[str]:
    # Letters a language writes otherwise, as the apps write them (19.12.2026: Uzbek ‘, not ʻ, which IBM
    # Plex draws at a monospaced width).
    sys.path.insert(0, str(ROOT / "tools" / "app-languages"))
    from check_app_languages import LANGUAGE_LETTERS
    found = []
    english = load("en")
    for code in languages():
        path = WORLD / f"{code}.json"
        if not path.is_file():
            found.append(f"{code}: no {path.relative_to(ROOT)}")
            continue
        strings = load(code)
        for key in sorted(set(english) - set(strings)):
            found.append(f"{code}: {key} missing")
        for key in sorted(set(strings) - set(english)):
            found.append(f"{code}: {key} is not a key of en.json")
        for key, text in strings.items():
            if not text.strip():
                found.append(f"{code}: {key} is empty")
            if FORBIDDEN.search(text):
                found.append(f"{code}: {key} holds a long dash or an ellipsis")
            for letter, instead in LANGUAGE_LETTERS.get(code, {}).items():
                if letter in text:
                    found.append(f"{code}: {key} holds U+{ord(letter):04X}, written U+{ord(instead):04X} (LANGUAGE_LETTERS)")
            for placeholder in PLACEHOLDERS:
                if key in english and text.count(placeholder) != english[key].count(placeholder):
                    found.append(f"{code}: {key} must hold {placeholder} as en.json does")
    # The names are those of people and groups in the apps: each must pass the apps' own name rules
    # (tools/names, docs/NAMES.md), or Android shows a band asking to fix your own name.
    sys.path.insert(0, str(ROOT / "tools" / "names"))
    import name_vectors_check as names
    for code in languages():
        if not (WORLD / f"{code}.json").is_file():
            continue
        strings = load(code)
        for key in NAME_KEYS:
            verdict = names.validate_own_name(strings[key])
            if not verdict.get("valid", True):
                found.append(f"{code}: {key} breaks the name rules ({verdict.get('code')})")
    for name, key in ANDROID_KEYS.items():
        if key not in english:
            found.append(f"android {name}: no key {key} in en.json")
    return found


def android_text(text: str) -> str:
    """A string resource value: the iOS placeholders as Android's, and what aapt would read otherwise escaped."""
    text = text.replace("%@", "%1$s").replace("%d", "%1$d")
    text = escape(text).replace("\\", "\\\\").replace("'", "\\'").replace('"', '\\"')
    if text[:1] in ("@", "?"):
        text = "\\" + text
    return text


def android_files() -> dict[Path, str]:
    files = {}
    for code in languages():
        if code in ANDROID_HAND:
            continue
        strings = load(code)
        qualifier = ANDROID_QUALIFIER.get(code, code)
        lines = [
            '<?xml version="1.0" encoding="utf-8"?>',
            "<!-- Written by tools/site-shots/world.py from tools/site-shots/world/" + code + ".json, do not edit:",
            "     the made-up demo world of AirDemoWorld in this language, debug builds only (see values/). -->",
            '<resources xmlns:tools="http://schemas.android.com/tools" tools:ignore="MissingTranslation">',
        ]
        for name, key in ANDROID_KEYS.items():
            lines.append(f'    <string name="{name}">{android_text(strings[key])}</string>')
        lines.append("</resources>")
        files[ANDROID_RES / f"values-{qualifier}" / "air_demo_world.xml"] = "\n".join(lines) + "\n"
    return files


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--android", action="store_true")
    args = parser.parse_args()
    found = problems()
    if found:
        print(f"ERROR: {len(found)} problem(s) in tools/site-shots/world:", file=sys.stderr)
        for line in found[:60]:
            print(f"  {line}", file=sys.stderr)
        return 1
    files = android_files()
    stale = [path for path, text in files.items()
             if not path.is_file() or path.read_text(encoding="utf-8") != text]
    if args.android:
        for path in stale:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(files[path], encoding="utf-8")
        print(f"wrote {len(stale)} of {len(files)} Android debug string files")
        return 0
    if stale:
        print("ERROR: stale; run python3 -I tools/site-shots/world.py --android:", file=sys.stderr)
        for path in stale[:40]:
            print(f"  {path.relative_to(ROOT)}", file=sys.stderr)
        return 1
    print(f"ok: the demo world in {len(languages())} languages, {len(files)} Android debug string files up to date")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
