#!/usr/bin/env python3
"""Check that every path git tracks checks out on Windows.

Windows writes no file or folder whose name holds < > : " | ? * \\ or a control character, ends in a dot or a space,
or is a device (CON, PRN, AUX, NUL, COM1 to COM9, LPT1 to LPT9, CONIN$, CONOUT$, with an extension too: NUL.txt is
NUL), and it holds two names that differ only by case as one. A clone with such a path does not check out there, or
leaves one file where git holds two. Every name of a path counts, its folders' too. A path that is not UTF-8 is written
there under another name, which git then misses.

    check-windows-paths.py [repository]
    check-windows-paths.py --self-test
"""
from __future__ import annotations

import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# What Windows takes in no name; "/" parts the names of a path in git.
FORBIDDEN = frozenset('<>:"|?*\\') | frozenset(map(chr, range(32)))
# The devices, as Windows resolves a name (GetFullPathName) and as CPython's ntpath.isreserved lists them: the
# superscript digits name ports too; COM0, LPT0 and CLOCK$ are files.
DEVICES = frozenset({"CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$"}) | frozenset(
    port + digit for port in ("COM", "LPT") for digit in "123456789\u00b9\u00b2\u00b3")


def shown(path: str) -> str:
    return path if path.isprintable() else ascii(path)


def flaw(name: str) -> str | None:
    """What Windows refuses in one name of a path, or None."""
    refused = sorted(set(name) & FORBIDDEN)
    if refused:
        return "has " + " ".join(ascii(char) for char in refused)
    if name.endswith("."):
        return "ends in a dot"
    if name.endswith(" "):
        return "ends in a space"
    device = name.split(".", 1)[0].rstrip(" ").upper()
    if device in DEVICES:
        return f"is the device {device} on Windows"
    return None


def problems(paths: list[str]) -> list[str]:
    found: list[str] = []
    looked: set[str] = set()
    # The first spelling of each name in its folder. Names are compared by Unicode case folding, on the side of
    # caution: it takes as one a few pairs NTFS keeps apart, as ß and SS. A folder spelled two ways is told once.
    first: dict[tuple[str, str], str] = {}
    for path in sorted(paths):
        names = path.split("/")
        for depth, name in enumerate(names, 1):
            here = "/".join(names[:depth])
            if here in looked:
                continue
            looked.add(here)
            why = flaw(name)
            if why:
                found.append(f"{shown(here)}: {why}")
            there = first.setdefault(("/".join(names[:depth - 1]).casefold(), name.casefold()), here)
            if there.rsplit("/", 1)[-1] != name:
                found.append(f"{shown(there)} and {shown(here)} differ only by case: one name on Windows")
    return found


def tracked(repository: Path) -> tuple[list[str], list[str]]:
    """The paths git tracks in the repository, and a problem for each that is not UTF-8."""
    listing = subprocess.run(["git", "-C", str(repository), "ls-files", "-z"], check=True,
                             stdout=subprocess.PIPE).stdout
    paths: list[str] = []
    found: list[str] = []
    for raw in listing.split(b"\0")[:-1]:
        try:
            paths.append(raw.decode("utf-8"))
        except UnicodeDecodeError:
            paths.append(raw.decode("utf-8", "surrogateescape"))
            found.append(f"{ascii(raw)[2:-1]}: not UTF-8, git on Windows writes it under another name")
    return paths, found


# Names Windows takes, next to those it refuses; they join the copy and must leave it clean.
TAKEN = [
    "taken/CONFIG", "taken/CONSOLE.md", "taken/COM10", "taken/COM0.txt", "taken/LPT0", "taken/COM\u2074",
    "taken/CLOCK$", "taken/ CON", "taken/con-tour.png", "taken/nul_sink", "taken/a.b.c", "taken/.hidden",
    "taken/x..y", "taken/\u062f\u0644\u064a\u0644.md", "taken/\u0444\u0430\u0439\u043b.md", "taken/A/b.md",
    "taken/a.md", "taken/\u00e4.md",
]
# Each case spoils a copy of the repository's paths with what it adds, and the check must find one problem there; no
# case leans on a path of the repository.
SPOILED = {
    "a colon, as the pictures of tests that threw": [
        "khandaq-ios/AntidoteTests/ReferenceImages_64/AntidoteTests.AirSystemLineCellSnapshotTest/"
        "testArabicLinesAndReturnError:_dark@3x.png"],
    "a less-than sign": ["docs/a<b.md"],
    "a greater-than sign": ["docs/a>b.md"],
    "a double quote": ['docs/"quoted".md'],
    "a vertical bar": ["scripts/a|b.sh"],
    "a question mark": ["docs/why?.md"],
    "an asterisk": ["docs/*.md"],
    "a backslash": ["docs\\PARITY.md"],
    "a tab": ["docs/a\tb.md"],
    "a line feed": ["docs/a\nb.md"],
    "the control character 0x1f": ["docs/a\x1fb.md"],
    "a colon in a folder": ["docs:old/README.md"],
    "a dot at the end": ["docs/notes."],
    "a space at the end": ["docs/notes "],
    "a folder that ends in a dot": ["docs./x.md"],
    "a folder that ends in a space": ["docs /x.md"],
    "CON": ["CON"],
    "nul with an extension": ["docs/nul.txt"],
    "COM1 in mixed case, with an extension": ["scripts/Com1.sh"],
    "lpt9": ["lpt9"],
    "AUX, a space and an extension": ["aux .c"],
    "CONIN$": ["CONIN$"],
    "conout$ with an extension": ["logs/conout$.log"],
    "COM with a superscript digit": ["COM\u00b9.txt"],
    "a device as a folder": ["aux/readme.md"],
    "two files that differ by case": ["taken/A.MD"],
    "two folders that differ by case": ["Taken/new.md"],
    "a file and a folder that differ by case": ["TAKEN"],
    "letters beyond ASCII that differ by case": ["taken/\u00c4.md"],
    "two new files that differ by case": ["new/Read.me", "new/READ.ME"],
}


def self_test() -> int:
    copy, unreadable = tracked(ROOT)
    clean = copy + TAKEN
    failed = 0
    found = unreadable + problems(clean)
    if found:
        failed += 1
        print(f"self-test: the copy is not clean before it is spoiled, run the check: {found[:3]}")
    for name, added in SPOILED.items():
        found = problems(clean + added)
        if len(found) != 1:
            failed += 1
            print(f"self-test {name}: {len(found)} problems, 1 expected: {found}")
    # The same through git: a scratch repository whose index holds the copy, every case and a name that is not
    # UTF-8 (no file is written) gives every path back byte for byte, and the check finds each problem.
    every = [path.encode("utf-8", "surrogateescape") for path in clean]
    every += [path.encode("utf-8") for added in SPOILED.values() for path in added]
    every.append(b"docs/caf\xe9.md")
    with tempfile.TemporaryDirectory() as scratch:
        git = ["git", "-C", scratch, "-c", "core.protectNTFS=false"]
        subprocess.run(git + ["init", "-q"], check=True)
        blob = subprocess.run(git + ["hash-object", "-w", "--stdin"], input=b"", check=True,
                              stdout=subprocess.PIPE).stdout.strip()
        subprocess.run(git + ["update-index", "-z", "--index-info"], check=True,
                       input=b"".join(b"100644 " + blob + b"\t" + path + b"\0" for path in every))
        paths, unreadable = tracked(Path(scratch))
    back = sorted(path.encode("utf-8", "surrogateescape") for path in paths)
    if back != sorted(every):
        failed += 1
        print(f"self-test through git: {len(back)} paths back, {len(every)} put in, or not byte for byte")
    found = unreadable + problems(paths)
    if len(found) != len(SPOILED) + 1:
        failed += 1
        print(f"self-test through git: {len(found)} problems, {len(SPOILED) + 1} expected: {found}")
    cases = len(SPOILED) + 3
    print("self-test: " + ("failed" if failed else f"{cases} cases ok, on a copy of {len(copy)} paths"))
    return 1 if failed else 0


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="backslashreplace")
    if sys.argv[1:] == ["--self-test"]:
        return self_test()
    repository = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT
    paths, found = tracked(repository)
    found += problems(paths)
    for problem in found:
        print(f"windows paths: {problem}")
    if not found:
        print(f"windows paths: ok, {len(paths)} paths")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
