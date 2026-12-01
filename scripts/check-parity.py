#!/usr/bin/env python3
"""Check the feature matrix of docs/PARITY.md.

Every row has an id of its own, a mark that is known for each platform, and a next step or a reason wherever a
platform does not have the feature in full. A feature a wave names is in the matrix.

    check-parity.py [path]
    check-parity.py --self-test
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

PLATFORMS = ("Android", "iOS", "macOS", "Windows", "Linux")
HEADER = ("Id", "Feature", *PLATFORMS, "Next step or reason")
MARKS = {"yes", "part", "no", "n/a", "?"}
ID = re.compile(r"[A-Z]{2,4}-\d{2}")


def cells(line: str) -> list[str]:
    return [cell.strip() for cell in line.strip().strip("|").split("|")]


def problems(text: str) -> list[str]:
    found: list[str] = []
    lines = text.splitlines()
    start = next((i for i, line in enumerate(lines) if tuple(cells(line)) == HEADER), None)
    if start is None:
        return ["no matrix: its header is missing or changed"]
    seen: set[str] = set()
    for number, line in enumerate(lines[start + 2:], start + 3):
        if not line.startswith("|"):
            break
        row = cells(line)
        if len(row) != len(HEADER):
            found.append(f"line {number}: {len(row)} cells, {len(HEADER)} expected")
            continue
        row_id, feature, *marks, note = row
        if not ID.fullmatch(row_id):
            found.append(f"line {number}: bad id {row_id!r}")
        if row_id in seen:
            found.append(f"line {number}: {row_id} is there twice")
        seen.add(row_id)
        if not feature:
            found.append(f"line {number}: {row_id} has no name")
        for platform, mark in zip(PLATFORMS, marks):
            if mark not in MARKS:
                found.append(f"line {number}: {row_id}: {platform} is {mark!r}")
        if any(mark != "yes" for mark in marks) and not note:
            found.append(f"line {number}: {row_id} is not everywhere and says neither why nor what comes next")
    if not seen:
        found.append("the matrix has no rows")
    waves = re.search(r"^## Waves$(.*?)^## ", text, re.M | re.S)
    if waves is None:
        found.append("no section Waves")
    else:
        for named in sorted(set(ID.findall(waves.group(1))) - seen):
            found.append(f"a wave names {named}, which is not in the matrix")
    return found


def self_test() -> int:
    head = "| " + " | ".join(HEADER) + " |\n|" + "---|" * len(HEADER) + "\n"
    tail = "\n## Waves\n\n- one: AAA-01\n\n## End\n"
    good = "| AAA-01 | A thing | yes | yes | no | no | no | Wave 1. |\n"
    cases = {
        "good": (head + good + tail, 0),
        "no reason": (head + good.replace("Wave 1.", "") + tail, 1),
        "unknown mark": (head + good.replace("| no | no | no |", "| no | no | maybe |") + tail, 1),
        "twice": (head + good + good + tail, 1),
        "bad id": (head + good.replace("AAA-01", "A1") + tail, 2),
        "missing cell": (head + good.replace("| yes | yes |", "| yes |") + tail, 3),
        "unknown in a wave": (head + good + tail.replace("AAA-01", "BBB-09"), 1),
        "no waves": (head + good + "\n## End\n", 1),
        "no matrix": ("nothing here\n", 1),
    }
    failed = 0
    for name, (text, expected) in cases.items():
        found = problems(text)
        if len(found) != expected:
            failed += 1
            print(f"self-test {name}: {len(found)} problems, {expected} expected: {found}")
    print("self-test: " + ("failed" if failed else f"{len(cases)} cases ok"))
    return 1 if failed else 0


def main() -> int:
    if sys.argv[1:] == ["--self-test"]:
        return self_test()
    path = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent / "docs" / "PARITY.md"
    found = problems(path.read_text(encoding="utf-8"))
    for problem in found:
        print(f"{path.name}: {problem}")
    if not found:
        print(f"{path.name}: ok")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
