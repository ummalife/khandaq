#!/usr/bin/env python3
"""Hold the Android native library to the digests that were reviewed.

KHANDAQ (internal audit 2026-08-22). libjni-c-toxcore.so is not in the repository — the release
downloads it as an artifact of the android-native-so workflow, and the run was chosen as "latest
successful, any branch". Anyone with write access could therefore build a library from a patched
circle_scripts/deps.sh on their own branch and have a tag cut from clean master pick it up, signed
and attested as if it came from reviewed source.

The release now takes the run from this release's own history AND checks these digests. This script
is the same check for a working copy, so a local build that quietly picks up a different library
fails here rather than in a shipped APK.

KHANDAQ (05.12.2026): a build without the pinned library in nativelibs/ fell back to the older one of the
AAR pkgs_ToxAndroidRefImpl:1.0.175, without khandaq_ed25519_*: a debug build ran other native code than the
release. app/native_pins.gradle now reads every packaged APK back, debug as release, and fails the build
unless each lib/<abi>/libjni-c-toxcore.so is the pinned one. This script checks that app/build.gradle
applies it to both variants, and, given APKs, checks their libraries the same way.

    scripts/check-native-lib-pins.py [APK ...]
"""
from __future__ import annotations

import hashlib
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "khandaq-android-trifa/android-refimpl-app/app"
NL = APP / "nativelibs"
SUMS = NL / "SHA256SUMS.txt"
LIBRARY = "libjni-c-toxcore.so"
# Only these reach a user's device; the others exist so the app runs on an emulator.
SHIPPED = ("arm64-v8a", "armeabi-v7a")


def gradle_wiring_problems() -> list[str]:
    """Whether every APK, debug and release, goes through the check of app/native_pins.gradle."""
    problems = []
    build = (APP / "build.gradle").read_text(encoding="utf-8")
    if not re.search(r"^apply from: 'native_pins\.gradle'\s*$", build, re.M):
        problems.append("app/build.gradle no longer applies native_pins.gradle")
    pins = APP / "native_pins.gradle"
    if not pins.is_file():
        problems.append("app/native_pins.gradle is gone")
    else:
        text = pins.read_text(encoding="utf-8")
        if "it.name ==~ /package(Debug|Release)/" not in text:
            problems.append("native_pins.gradle no longer checks packageDebug and packageRelease")
        if "apk.delete()" not in text or "throw new GradleException(" not in text:
            problems.append("native_pins.gradle no longer deletes the APK and stops the build")
    return problems


def apk_problems(apk: Path, expected: dict[str, str]) -> list[str]:
    """What is wrong with the native library of an APK, as native_pins.gradle reads it."""
    problems, slices = [], 0
    if not apk.is_file():
        return [f"{apk}: no such APK"]
    with zipfile.ZipFile(apk) as zf:
        for name in zf.namelist():
            m = re.match(rf"^lib/([^/]+)/{re.escape(LIBRARY)}$", name)
            if not m:
                continue
            slices += 1
            abi = m.group(1)
            want = expected.get(f"{abi}/{LIBRARY}")
            got = hashlib.sha256(zf.read(name)).hexdigest()
            if want is None:
                problems.append(f"{apk.name}: {abi}: SHA256SUMS.txt pins no library for this ABI")
            elif got != want:
                problems.append(f"{apk.name}: {abi}: packaged {got[:16]}..., pinned {want[:16]}...")
    if slices == 0:
        problems.append(f"{apk.name}: no lib/<abi>/{LIBRARY}")
    return problems


def main() -> int:
    wiring = gradle_wiring_problems()
    if wiring:
        for p in wiring:
            print(f"::error::{p}: a build could package a library other than the pinned one", file=sys.stderr)
        return 1

    if not SUMS.is_file():
        print(f"::error::нет {SUMS.relative_to(ROOT)} — нативная библиотека ничем не закреплена, "
              f"а в репозитории её нет: релиз взял бы её из скачанного артефакта без сверки",
              file=sys.stderr)
        return 1

    expected: dict[str, str] = {}
    for line in SUMS.read_text(encoding="utf-8").splitlines():
        m = re.match(r"^([0-9a-f]{64})\s+\*?(\S+)\s*$", line.strip())
        if m:
            expected[m.group(2)] = m.group(1)
    if not expected:
        print(f"::error::{SUMS.name} не содержит ни одной суммы", file=sys.stderr)
        return 1

    missing_shipped = [a for a in SHIPPED if f"{a}/libjni-c-toxcore.so" not in expected]
    if missing_shipped:
        print(f"::error::в закреплении нет поставляемых ABI: {', '.join(missing_shipped)}",
              file=sys.stderr)
        return 1

    problems, checked, absent = [], 0, 0
    for rel, want in sorted(expected.items()):
        path = NL / rel
        if not path.is_file():
            absent += 1
            continue
        digest = hashlib.sha256()
        with path.open("rb") as fh:
            for chunk in iter(lambda: fh.read(1 << 20), b""):
                digest.update(chunk)
        got = digest.hexdigest()
        if got != want:
            ships = rel.split("/")[0] in SHIPPED
            problems.append(
                f"{rel}: закреплено {want[:16]}…, на диске {got[:16]}…"
                + (" — И ЭТОТ СЛАЙС УЕЗЖАЕТ ПОЛЬЗОВАТЕЛЮ" if ships else " (только эмулятор)"))
        else:
            checked += 1

    apks = [Path(a) for a in sys.argv[1:]]
    for apk in apks:
        found = apk_problems(apk, expected)
        problems.extend(found)
        if not found:
            print(f"==> {apk.name}: every {LIBRARY} in it is the pinned one")

    print(f"==> Закреплено слайсов: {len(expected)}; проверено на диске {checked}, "
          f"отсутствует локально {absent}")
    if problems:
        print(f"\nПРОВАЛЕНО: {len(problems)}", file=sys.stderr)
        for p in problems:
            print(f"::error::  {p}", file=sys.stderr)
        print("::error::Либо нативный стек пересобрали — тогда обновите SHA256SUMS.txt в том же PR, "
              "что и circle_scripts/deps.sh, — либо это не те байты, которые ревьюили.",
              file=sys.stderr)
        return 1
    if checked == 0 and not apks:
        print("нет ни одного слайса локально — проверять нечего (это нормально на чистом checkout)")
        return 0
    print("ВСЁ ЧИСТО: нативные слайсы совпадают с закреплёнными дайджестами")
    return 0


if __name__ == "__main__":
    sys.exit(main())
