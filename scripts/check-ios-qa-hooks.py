#!/usr/bin/env python3
"""The QA hooks of the iOS app are read in Debug builds only.

KHANDAQ (NOT-03, docs/WAKE.md 5.6; the lead's decision D1 of 14.12.2026). A walk by hand wakes a relay of its own on
the computer: KHANDAQ_QA_WAKE_RELAY (the URL of its /wake) and KHANDAQ_QA_WAKE_ANCHORS (a PEM file of its CA), as the
desktop takes them. In a release build either would let whoever sets the environment of the process send every call
to the push relay somewhere else and trust a certificate of their own for it, so both are read only inside
`#if DEBUG`. KHANDAQ_QA_CALL_MEDIA (task 33) gives a walk on the simulator calls with a drawn picture and silence, and
no microphone, camera, speaker, CallKit or audio session of the computer; nothing of it belongs in a release build. This check reads every Swift, Objective-C and C file of khandaq-ios outside Pods and fails when the name
of a KHANDAQ_QA_ variable stands anywhere but inside an `#if DEBUG` block (its `#else` branch does not count). A name
may stand outside once, as the value of a constant CONSTANTS lists, and every use of that constant must then stand
inside `#if DEBUG` in turn. The test targets, which set the variables and ship in no build, are not read.

    python3 scripts/check-ios-qa-hooks.py
    python3 scripts/check-ios-qa-hooks.py --self-test   the rules on made-up text and paths
"""
from __future__ import annotations

import re
import sys
from pathlib import Path, PurePath, PurePosixPath, PureWindowsPath

ROOT = Path(__file__).resolve().parent.parent
IOS = ROOT / "khandaq-ios"
NAME = re.compile(r"KHANDAQ_QA_[A-Z0-9_]+")
SUFFIXES = {".swift", ".m", ".mm", ".h", ".c"}
# The hooks that must exist: a check that finds none of them is reading the wrong tree.
REQUIRED = {"KHANDAQ_QA_WAKE_RELAY", "KHANDAQ_QA_WAKE_ANCHORS", "KHANDAQ_QA_CALL_MEDIA"}
# (file, name): the constant whose declaration in that file may hold the name outside #if DEBUG. Every use of the
# constant in the shipped code stands inside #if DEBUG, as a name does.
CONSTANTS = {
    # KhandaqCommunity.qaCommunityVariable, read by qaCommunityHere (task 32).
    ("khandaq-ios/Antidote/KhandaqCommunity.swift", "KHANDAQ_QA_COMMUNITY"): "qaCommunityVariable",
}
# Any of those constants; None while there is none.
CONSTANT = (
    re.compile(r"\b(?:" + "|".join(re.escape(held) for held in sorted(set(CONSTANTS.values()))) + r")\b")
    if CONSTANTS
    else None
)


def sources() -> list[Path]:
    out = []
    for path in IOS.rglob("*"):
        if path.suffix not in SUFFIXES or not path.is_file():
            continue
        parts = path.relative_to(IOS).parts
        # Pods and builds are not ours; the test targets set the variables and ship in no build.
        if "Pods" in parts or parts[0].startswith("build") or parts[0].endswith("Tests"):
            continue
        out.append(path)
    return sorted(out)


def repo_path(path: PurePath, root: PurePath) -> str:
    """The file's path from the repository's root with forward slashes, as CONSTANTS names it, on any system: on
    Windows the relative path keeps its backslashes, and no file matched its key there."""
    return path.relative_to(root).as_posix()


def declares(line: str, held: str, name: str) -> bool:
    """Whether a line declares the constant with the name as its value: `let held = "NAME"`, or `held = @"NAME"`."""
    return re.search(rf'\b{re.escape(held)}\s*=\s*@?"{re.escape(name)}"', line) is not None


def outside_debug(text: str, pattern: re.Pattern[str] = NAME) -> list[tuple[int, str]]:
    """(line, match) of every match of the pattern (a QA name) that stands outside the DEBUG branch of an #if."""
    found = []
    # A stack of conditions: True while the lines stand in the DEBUG branch of an #if DEBUG.
    stack: list[bool] = []
    for number, line in enumerate(text.split("\n"), start=1):
        directive = line.strip()
        if directive.startswith("#if"):
            stack.append(re.fullmatch(r"#if\s+DEBUG\b.*", directive) is not None)
            continue
        if directive.startswith("#elseif") or directive.startswith("#elif") or directive.startswith("#else"):
            if stack:
                stack[-1] = False
            continue
        if directive.startswith("#endif"):
            if stack:
                stack.pop()
            continue
        for name in pattern.findall(line):
            if not any(stack):
                found.append((number, name))
    return found


def self_test() -> int:
    """The rules on made-up text and paths: a name inside the DEBUG branch is fine, in its #else or with no #if it is
    not; a constant's declaration is told from its use; a path of Windows names the same key as one of macOS."""
    failed = []
    key = "khandaq-ios/Antidote/KhandaqCommunity.swift"
    for path, root in ((PureWindowsPath(r"C:\src\khandaq\khandaq-ios\Antidote\KhandaqCommunity.swift"),
                        PureWindowsPath(r"C:\src\khandaq")),
                       (PurePosixPath("/Users/q/Khandaq/khandaq-ios/Antidote/KhandaqCommunity.swift"),
                        PurePosixPath("/Users/q/Khandaq"))):
        file = repo_path(path, root)
        if file != key or (file, "KHANDAQ_QA_COMMUNITY") not in CONSTANTS:
            failed.append(f"{path}: read as {file!r}, not as the key {key!r} of CONSTANTS")
    cases = [
        ('#if DEBUG\nlet a = "KHANDAQ_QA_X"\n#endif', 0),
        ('let a = "KHANDAQ_QA_X"', 1),
        ('#if DEBUG\nlet a = 1\n#else\nlet a = "KHANDAQ_QA_X"\n#endif', 1),
        ('#if DEBUG\n#if os(iOS)\nlet a = "KHANDAQ_QA_X"\n#endif\n#endif', 0),
        ('#if os(iOS)\nlet a = "KHANDAQ_QA_X"\n#endif', 1),
    ]
    for text, expected in cases:
        found = len(outside_debug(text))
        if found != expected:
            failed.append(f"{text!r}: {found} names outside #if DEBUG, expected {expected}")
    for line, expected in (('    static let qaCommunityVariable = "KHANDAQ_QA_COMMUNITY"', True),
                           ('held = @"KHANDAQ_QA_COMMUNITY";', False),
                           ("    let on = env[qaCommunityVariable] != nil", False)):
        if declares(line, "qaCommunityVariable", "KHANDAQ_QA_COMMUNITY") != expected:
            failed.append(f"{line!r}: declares the constant {not expected}, expected {expected}")
    for line in failed:
        print("iOS QA hooks self-test: " + line, file=sys.stderr)
    if failed:
        return 1
    print("iOS QA hooks self-test: ok")
    return 0


def main() -> int:
    if "--self-test" in sys.argv:
        return self_test()
    problems = []
    seen: set[str] = set()
    for path in sources():
        text = path.read_text(encoding="utf-8", errors="replace")
        file = repo_path(path, ROOT)
        lines = text.split("\n")
        seen.update(NAME.findall(text))
        for number, name in outside_debug(text) if "KHANDAQ_QA_" in text else []:
            held = CONSTANTS.get((file, name))
            if held is not None and declares(lines[number - 1], held, name):
                continue
            problems.append(f"{file}:{number}: {name} outside #if DEBUG")
        for number, held in outside_debug(text, CONSTANT) if CONSTANT is not None and CONSTANT.search(text) else []:
            names = [name for (where, name), constant in CONSTANTS.items() if where == file and constant == held]
            if not any(declares(lines[number - 1], held, name) for name in names):
                problems.append(f"{file}:{number}: {held}, which holds a QA name, outside #if DEBUG")
    missing = REQUIRED - seen
    for name in sorted(missing):
        problems.append(f"{name}: not found in khandaq-ios (renamed? update this check)")
    for problem in problems:
        print(problem)
    if problems:
        return 1
    print(f"iOS QA hooks: {len(seen)} names, each read in Debug builds only")
    return 0


if __name__ == "__main__":
    sys.exit(main())
