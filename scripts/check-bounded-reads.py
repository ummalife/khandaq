#!/usr/bin/env python3
"""Every copy of toxcore must carry the five bounded reads of tox.h, as the Android build adds them.

KHANDAQ (task 48, bounded reads; docs/NETWORK.md rule 63). toxcore gives a list (the friends, the conferences, the
groups, the peers a group confirmed) and the save in two calls, its size and then its copy, each under the lock of
the instance but not under one: between the two, tox_iterate or a call of another thread may make it longer, and the
copy then writes past the buffer the size gave. Five calls of tox.h count the list, or size the save, and write it
under one lock, only into room for all of it, and return how much there is either way:
tox_khandaq_get_savedata_bounded(), tox_khandaq_self_get_friend_list_bounded(),
tox_khandaq_group_get_peerlist_bounded(), tox_khandaq_group_get_grouplist_bounded() and
tox_khandaq_conference_get_chatlist_bounded(). Nothing changes on the wire or in the save, and the calls of upstream
stay as they are.

Only the Android JNI library calls them so far; the desktop reads each pair under the lock its tox_iterate runs under
(coreLoopLock). Every copy of toxcore carries them, so that the copies stay one toxcore:
- desktop: buildscripts/toxcore/toxcore/tox.c and tox.h, and both amalgamations;
- iOS: local_pod_repo/toxcore (tox.m and tox.h, the same bytes as the desktop's tox.c and tox.h);
- Android: patches/apply_khandaq_bounded_reads.py, run by circle_scripts/deps.sh on the cloned toxcore for each of the
  4 ABIs, after the DHT save patch;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.
khandaq-desktop/local-deps is not a copy: it is an installed prefix with the headers of toxcore and no library, not
updated since an early snapshot of the tree, and it has none of the calls tox_khandaq_*, those of the TCP stalls
included.

This check holds the iOS tox.m and tox.h to the bytes of the desktop tox.c and tox.h; holds the text of the change, as
the Android script carries it, and the lines that make it work in every copy; proves that the Android script turns
the desktop files without the change into exactly the desktop files; and keeps the name of the change in the version
the macOS build stamps its toxcore with.

    scripts/check-bounded-reads.py
    scripts/check-bounded-reads.py --self-test    # every check must catch the mutant made for it (CI)
"""
from __future__ import annotations

import ast
import re
import subprocess
import sys
import tempfile
from collections.abc import Callable
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

DESKTOP_DIR = "khandaq-desktop/buildscripts/toxcore/toxcore"
IOS_DIR = "khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore"
AMALGAMATION_DIR = "khandaq-desktop/buildscripts/toxcore/amalgamation"

# The files of each copy, by the name of the file the Android script patches.
NAMES = ("tox.h", "tox.c")
DESKTOP_FILES = {name: f"{DESKTOP_DIR}/{name}" for name in NAMES}
IOS_FILES = {"tox.h": f"{IOS_DIR}/tox.h", "tox.c": f"{IOS_DIR}/tox.m"}
COPIES = (
    ("desktop", tuple(DESKTOP_FILES.values())),
    ("desktop amalgamation", (f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",)),
    ("desktop amalgamation (no toxav)", (f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",)),
    ("iOS", tuple(IOS_FILES.values())),
)

SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_bounded_reads.py"
MARKER = "KHANDAQ (task 48, bounded reads"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_bounded_reads.py toxcore || exit 1"
DHT_SAVE_RUN = "python3 /root/work/patches/apply_khandaq_dht_save.py toxcore || exit 1"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMP = "bounded-reads"

# The edits of the Android script, by file: (what, constant of the original text, constant of the changed text).
EDITS = (
    ("tox.h", "the declaration of the save's bounded read", "ORIG_H_SAVEDATA", "REPL_H_SAVEDATA"),
    ("tox.h", "the declaration of the friends' bounded read", "ORIG_H_FRIENDS", "REPL_H_FRIENDS"),
    ("tox.h", "the declaration of the peers' bounded read", "ORIG_H_PEERS", "REPL_H_PEERS"),
    ("tox.h", "the declaration of the groups' bounded read", "ORIG_H_GROUPS", "REPL_H_GROUPS"),
    ("tox.h", "the declaration of the conferences' bounded read", "ORIG_H_CONFERENCES", "REPL_H_CONFERENCES"),
    ("tox.c", "the save sized and written under one lock", "ORIG_C_SAVEDATA", "REPL_C_SAVEDATA"),
    ("tox.c", "the friends counted and written under one lock", "ORIG_C_FRIENDS", "REPL_C_FRIENDS"),
    ("tox.c", "the peers counted and written under one lock", "ORIG_C_PEERS", "REPL_C_PEERS"),
    ("tox.c", "the groups counted and written under one lock", "ORIG_C_GROUPS", "REPL_C_GROUPS"),
    ("tox.c", "the conferences counted and written under one lock", "ORIG_C_CONFERENCES", "REPL_C_CONFERENCES"),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
ESSENTIALS = (
    ("the save is written only into room for all of it", "    if (savedata != nullptr && size <= capacity) {\n"),
    ("the friends are written only into room for all of them",
     "    if (friend_list != nullptr && count <= capacity) {\n"
     "        copy_friendlist(tox->m, friend_list, count);\n"),
    ("the peers are written only into room for all of them",
     "    if (peerlist != nullptr && count <= capacity) {\n"
     "        copy_peerlist(chat, peerlist);\n"),
    ("the groups are written only into room for all of them",
     "    if (grouplist != nullptr && count <= capacity) {\n"
     "        copy_grouplist(tox->m->group_handler, grouplist, count);\n"),
    ("the conferences are written only into room for all of them",
     "    if (chatlist != nullptr && count <= capacity) {\n"
     "        copy_chatlist(tox->m->conferences_object, chatlist, count);\n"),
)

Read = Callable[[str], "str | None"]


def script_constants(text: str, names: tuple[str, ...], rel: str) -> dict[str, str]:
    """The string constants `names` of an Android patch script, without running it."""
    found = {}
    for node in ast.parse(text).body:
        if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
            if node.targets[0].id in names:
                value = ast.literal_eval(node.value)
                if isinstance(value, str):
                    found[node.targets[0].id] = value
    missing = [name for name in names if name not in found]
    if missing:
        raise ValueError(f"{rel} has no {', '.join(missing)}")
    return found


def changes(read: Read) -> list[tuple[str, str, str, str]]:
    """(file, what, original, changed) of each edit the Android script makes, in the order it makes them."""
    text = read(SCRIPT)
    if text is None:
        raise ValueError(f"{SCRIPT} is missing")
    names = tuple(name for _file, _what, orig, repl in EDITS for name in (orig, repl))
    constants = script_constants(text, names, SCRIPT)
    return [(name, what, constants[orig], constants[repl]) for name, what, orig, repl in EDITS]


def check_copy(label: str, text: str, edits: list[tuple[str, str, str, str]]) -> list[str]:
    problems = []
    for what, line in ESSENTIALS:
        if text.count(line) != 1:
            problems.append(f"{label}: {what}: expected once, found {text.count(line)} time(s)")
    for _name, what, original, changed in edits:
        if text.count(changed) != 1:
            problems.append(f"{label}: {what} differs from the Android script (found {text.count(changed)} copies of "
                            "its text)")
        if original in text.replace(changed, ""):
            problems.append(f"{label}: {what} is still as toxcore had it")
    return problems


def check_copies(read: Read, edits: list[tuple[str, str, str, str]]) -> tuple[list[str], bool]:
    """The problems of the toxcore copies, and whether the desktop one is good."""
    problems: list[str] = []
    desktop_ok = False
    for label, rels in COPIES:
        texts = [read(rel) for rel in rels]
        missing = [rel for rel, text in zip(rels, texts) if text is None]
        if missing:
            problems += [f"{label}: {rel} is missing" for rel in missing]
            continue
        found = check_copy(label, "".join(text or "" for text in texts), edits)
        problems += found
        if label == "desktop":
            desktop_ok = not found
    for name in NAMES:
        ios, desktop = read(IOS_FILES[name]), read(DESKTOP_FILES[name])
        if ios is not None and desktop is not None and ios != desktop:
            problems.append(f"iOS: {IOS_FILES[name]} is not the desktop's {DESKTOP_FILES[name]} byte for byte")
    return problems, desktop_ok


def check_wiring(read: Read) -> list[str]:
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    sites = deps.count(RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the bounded reads patch at {sites} site(s), expected one per "
                        f"ABI ({ANDROID_ABIS})")
    # After the DHT save patch of the same ABI, as docs/NETWORK.md rule 63 says.
    saves = [i for i in range(len(deps)) if deps.startswith(DHT_SAVE_RUN, i)]
    reads = [i for i in range(len(deps)) if deps.startswith(RUN, i)]
    if len(saves) == len(reads) and any(not (save < run and (k + 1 == len(saves) or run < saves[k + 1]))
                                        for k, (save, run) in enumerate(zip(saves, reads))):
        problems.append(f"Android: {ANDROID_DEPS} runs the bounded reads patch before the DHT save patch of its ABI")
    return problems


def check_macos_stamp(read: Read) -> list[str]:
    """The version the macOS build stamps its toxcore with names the change, so a kept prefix is rebuilt."""
    deps = read(MACOS_DEPS)
    if deps is None:
        return [f"macOS: {MACOS_DEPS} is missing"]
    versions = re.findall(r'"toxcore ([^" ]+)"', deps)
    if len(versions) != 1:
        return [f"macOS: {MACOS_DEPS} names toxcore {len(versions)} time(s), expected once"]
    if MACOS_STAMP not in versions[0].split("+"):
        return [f"macOS: the toxcore version in {MACOS_DEPS} ({versions[0]}) does not name {MACOS_STAMP}, so a Mac "
                "built on a kept prefix keeps its old toxcore"]
    return []


def check_android_script(read: Read, edits: list[tuple[str, str, str, str]]) -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop files without the change into them."""
    desktop = {name: read(rel) or "" for name, rel in DESKTOP_FILES.items()}
    with tempfile.TemporaryDirectory() as tmp:
        script = Path(tmp) / Path(SCRIPT).name
        script.write_text(read(SCRIPT) or "", encoding="utf-8")
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        for name, text in desktop.items():
            for edit_name, _what, original, changed in edits:
                if edit_name == name:
                    text = text.replace(changed, original)
            if MARKER in text:
                return [f"Android: cannot take the change out of the desktop {name} to compare"]
            (tree / name).write_text(text, encoding="utf-8")
        result = subprocess.run([sys.executable, "-I", str(script), str(tree)], capture_output=True, text=True,
                                check=False)
        if result.returncode != 0:
            return [f"Android: {SCRIPT} failed on the desktop files without the change: {result.stderr.strip()}"]
        return [f"Android: {SCRIPT} does not produce the desktop {name}, so the Android library would call reads its "
                "toxcore does not have as the other clients have them"
                for name, text in desktop.items() if (tree / name).read_text(encoding="utf-8") != text]


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> list[str]:
    edits = changes(read)
    problems, desktop_ok = check_copies(read, edits)
    if desktop_ok:
        problems += check_android_script(read, edits)
    return problems + check_wiring(read) + check_macos_stamp(read)


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems = problems_of(read)
    if problems:
        print("FAIL: check-bounded-reads.py self-test: the files as they are do not pass:", file=sys.stderr)
        for problem in problems:
            print(f"  - {problem}", file=sys.stderr)
        return 1

    def mutant(rel: str, old: str, new: str, occurrences: int = 1) -> Read:
        """`rel` with the first of the `occurrences` of `old` in it replaced by `new`."""
        original = read(rel)
        if original is None or original.count(old) != occurrences:
            raise AssertionError(f"self-test: `{old.strip()}` is not {occurrences} time(s) in {rel}")
        changed = original.replace(old, new, 1)
        return lambda path: changed if path == rel else read(path)

    def moved_run(rel: str) -> Read:
        """deps.sh with its first bounded reads run moved before the DHT save run of its ABI."""
        original = read(rel) or ""
        without = original.replace(RUN, "true", 1)
        changed = without.replace(DHT_SAVE_RUN, RUN + " ; " + DHT_SAVE_RUN, 1)
        return lambda path: changed if path == rel else read(path)

    mutants = (
        ("iOS writes the friends past their room",
         mutant(IOS_FILES["tox.c"], "    if (friend_list != nullptr && count <= capacity) {\n",
                "    if (friend_list != nullptr) {\n"),
         "iOS:"),
        ("iOS declares no bounded read of the save",
         mutant(IOS_FILES["tox.h"], "size_t tox_khandaq_get_savedata_bounded(const Tox *tox, uint8_t *savedata, "
                                    "size_t capacity);\n", ""),
         "iOS:"),
        ("iOS differs from the desktop outside the change",
         mutant(IOS_FILES["tox.c"], "/* SPDX-License-Identifier: GPL-3.0-or-later\n",
                "/* SPDX-License-Identifier: GPL-3.0-or-later \n"),
         "iOS:"),
        ("the amalgamation counts the peers and writes them under two locks",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "    // copy_peerlist take the same members, those the group confirmed.\n    tox_lock(tox);\n",
                "    // copy_peerlist take the same members, those the group confirmed.\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav sizes the save without its conferences",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",
                "                        + conferences_size(tox->m->conferences_object)\n", ""),
         "desktop amalgamation (no toxav):"),
        ("the desktop writes the groups when they do not fit",
         mutant(DESKTOP_FILES["tox.c"], "    if (grouplist != nullptr && count <= capacity) {\n",
                "    if (grouplist != nullptr) {\n"),
         "desktop:"),
        ("the Android script leaves tox.h as toxcore has it",
         mutant(SCRIPT, '    ("tox.h", ((ORIG_H_SAVEDATA, REPL_H_SAVEDATA), (ORIG_H_FRIENDS, REPL_H_FRIENDS), '
                        '(ORIG_H_PEERS, REPL_H_PEERS),\n'
                        '               (ORIG_H_GROUPS, REPL_H_GROUPS), (ORIG_H_CONFERENCES, REPL_H_CONFERENCES),)),\n',
                ""),
         "Android:"),
        ("Android runs the bounded reads patch for 3 ABIs", mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("Android runs the bounded reads patch before the DHT save patch", moved_run(ANDROID_DEPS), "Android:"),
        ("macOS keeps a toxcore built before the change", mutant(MACOS_DEPS, "+bounded-reads", ""), "macOS:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    if failed:
        print("FAIL: check-bounded-reads.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-bounded-reads.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    problems = problems_of(read_from(ROOT))
    if problems:
        print("A copy of toxcore does not carry the bounded reads of tox.h:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"bounded reads: {len(COPIES)} toxcore copies count a list or size the save and write it under one lock, "
          f"as does the Android build ({ANDROID_ABIS} ABIs); the iOS copy is the desktop's byte for byte; macOS "
          "rebuilds its toxcore for it")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-bounded-reads.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
