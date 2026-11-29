#!/usr/bin/env python3
"""Every copy of toxcore must count the stalls of its TCP relays and drop the ones that keep stalling.

KHANDAQ (wave 2, C2; docs/NETWORK.md rules 15 to 20). A relay behind a filter that freezes a connection after its
first 15 to 20 KB is pinged every TCP_PING_FREQUENCY and dropped TCP_PING_TIMEOUT after a ping that got no pong;
toxcore then reconnects it to the same address, where the handshake passes again, and hands its onion slot back.
Three such relays hold the onion slots for good: a new relay that connects beside them has no slot and no friend, so
kill_nonused_tcp() closes it at once, and add_tcp_relay_global() drops an add for a key toxcore holds, so the next
address of such a relay is never tried.

A copy of toxcore now counts the stalls of each relay (one it had connected whose connection went
TCP_CLIENT_DISCONNECTED) across its own reconnects, and tox.h has two calls for the app:
tox_khandaq_drop_stalled_tcp_relays() drops each relay that stalled KHANDAQ_TCP_STALLS_TO_DROP times within
KHANDAQ_TCP_STALL_WINDOW seconds and through which no friend is online, gives each free onion slot to a connected relay
that never stalled, and returns the keys it dropped; tox_khandaq_forget_tcp_relay_stalls() forgets every count and
counts none for KHANDAQ_TCP_STALL_QUIET seconds. Both have every connected relay pinged at the next tox_iterate()
(unless a ping is out), so a relay that froze is found within TCP_PING_TIMEOUT. Nothing changes on the wire.

Every client calls them, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore/{TCP_connection,TCP_client,tox}.{c,h} and both amalgamations;
- iOS: local_pod_repo/toxcore (the same files, .m for .c);
- Android: patches/apply_khandaq_tcp_stalls.py, run by circle_scripts/deps.sh on the cloned toxcore for each of the
  4 ABIs, after the group TCP relays patch;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change, as the Android script carries it, in every copy, and the lines that make it
work; proves that the Android script turns the desktop files without the change into exactly the desktop files; and
keeps the toxcore test that runs it on relays on loopback (auto_tests/khandaq_tcp_stall_test.c) in the desktop
build, and the name of the change in the version the macOS build stamps its toxcore with.

    scripts/check-tcp-stalls.py
    scripts/check-tcp-stalls.py --self-test    # every check must catch the mutant made for it (CI)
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
NAMES = ("TCP_connection.h", "TCP_connection.c", "TCP_client.h", "TCP_client.c", "tox.h", "tox.c")
DESKTOP_FILES = {name: f"{DESKTOP_DIR}/{name}" for name in NAMES}
IOS_FILES = {name: f"{IOS_DIR}/{name[:-2]}.m" if name.endswith(".c") else f"{IOS_DIR}/{name}" for name in NAMES}
COPIES = (
    ("desktop", tuple(DESKTOP_FILES.values())),
    ("desktop amalgamation", (f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",)),
    ("desktop amalgamation (no toxav)", (f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",)),
    ("iOS", tuple(IOS_FILES.values())),
)

STALLS_SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_tcp_stalls.py"
STALLS_MARKER = "KHANDAQ (wave 2, C2"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
STALLS_RUN = "python3 /root/work/patches/apply_khandaq_tcp_stalls.py toxcore || exit 1"
RELAYS_RUN = "python3 /root/work/patches/apply_khandaq_gc_tcp_relays.py toxcore || exit 1"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMP = "tcp-stalls"

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TEST = (f"{TEST_DIR}/khandaq_tcp_stall_test.c", "auto_test(khandaq_tcp_stall)")

# The edits of the Android script, by file: (what, constant of the original text, constant of the changed text).
EDITS = (
    ("TCP_connection.h", "what a drop takes, its window and the quiet after a forget", "ORIG_H_CONSTANTS",
     "REPL_H_CONSTANTS"),
    ("TCP_connection.h", "the count of a relay, kept over toxcore's reconnects", "ORIG_H_TCP_CON", "REPL_H_TCP_CON"),
    ("TCP_connection.h", "the declarations of the drop and the forget", "ORIG_H_CALLS", "REPL_H_CALLS"),
    ("TCP_connection.c", "the quiet after a forget", "ORIG_QUIET", "REPL_QUIET"),
    ("TCP_connection.c", "the count, the drop and the forget", "ORIG_CALLS", "REPL_CALLS"),
    ("TCP_connection.c", "the stall counted in the reconnect branch of do_tcp_conns", "ORIG_COUNT", "REPL_COUNT"),
    ("TCP_client.h", "the declaration of the ping at the next iteration", "ORIG_PING_SOON_DECL",
     "REPL_PING_SOON_DECL"),
    ("TCP_client.c", "the ping at the next iteration, unless one is out", "ORIG_PING_SOON", "REPL_PING_SOON"),
    ("tox.h", "the two calls of tox.h, beside tox_get_all_tcp_relays", "ORIG_TOX_H", "REPL_TOX_H"),
    ("tox.c", "the two calls, on the messenger's relays", "ORIG_TOX_C", "REPL_TOX_C"),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
ESSENTIALS = (
    ("a relay that was connected counts a stall before toxcore reconnects it",
     "                    khandaq_count_tcp_stall(tcp_c, tcp_con);\n"
     "                    reconnect_tcp_relay_connection(tcp_c, i);\n"),
    ("a stall more than the window after the first one starts the count again",
     "    if (tcp_con->khandaq_stalls == 0 || now - tcp_con->khandaq_first_stall > KHANDAQ_TCP_STALL_WINDOW) {\n"),
    ("no stall counts in the quiet after a forget",
     "    if (now < tcp_c->khandaq_quiet_until) {\n"),
    ("a relay through which a friend is online is not dropped",
     "                || khandaq_tcp_relay_has_online_friend(tcp_c, i)) {\n"),
    ("a free onion slot goes to a connected relay that never stalled",
     "                && tcp_con->khandaq_stalls == 0) {\n"
     "            tcp_con->onion = 1;\n"),
    ("a ping that is out keeps its timeout",
     "    if (con->ping_id != 0) {\n"
     "        return;\n"
     "    }\n"),
    ("the next iteration pings the relay",
     "    con->last_pinged = now > TCP_PING_FREQUENCY ? now - TCP_PING_FREQUENCY : 0;\n"),
    ("tox.c drops the relays of the messenger, not those of a group",
     "    const uint32_t num_dropped = khandaq_drop_stalled_tcp_relays(nc_get_tcp_c(tox->m->net_crypto), "
     "dropped_keys,\n"),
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
    text = read(STALLS_SCRIPT)
    if text is None:
        raise ValueError(f"{STALLS_SCRIPT} is missing")
    names = tuple(name for _file, _what, orig, repl in EDITS for name in (orig, repl))
    constants = script_constants(text, names, STALLS_SCRIPT)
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
    return problems, desktop_ok


def check_wiring(read: Read) -> list[str]:
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    sites = deps.count(STALLS_RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the TCP stalls patch at {sites} site(s), expected one per ABI "
                        f"({ANDROID_ABIS})")
    # After the group TCP relays patch of the same ABI, which also edits TCP_connection.c, as the desktop files were
    # made.
    relays = [i for i in range(len(deps)) if deps.startswith(RELAYS_RUN, i)]
    stalls = [i for i in range(len(deps)) if deps.startswith(STALLS_RUN, i)]
    if len(relays) == len(stalls) and any(not (relay < stall and (k + 1 == len(relays) or stall < relays[k + 1]))
                                          for k, (relay, stall) in enumerate(zip(relays, stalls))):
        problems.append(f"Android: {ANDROID_DEPS} runs the TCP stalls patch before the group TCP relays patch of its "
                        "ABI")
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


def check_test(read: Read) -> list[str]:
    problems = []
    test, entry = TEST
    if read(test) is None:
        problems.append(f"toxcore test: {test} is missing")
    if entry not in [line.strip() for line in (read(TEST_LIST) or "").splitlines()]:
        problems.append(f"toxcore test: {TEST_LIST} does not build and run {entry}")
    return problems


def check_android_script(read: Read, edits: list[tuple[str, str, str, str]]) -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop files without the change into them."""
    desktop = {name: read(rel) or "" for name, rel in DESKTOP_FILES.items()}
    with tempfile.TemporaryDirectory() as tmp:
        script = Path(tmp) / Path(STALLS_SCRIPT).name
        script.write_text(read(STALLS_SCRIPT) or "", encoding="utf-8")
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        for name, text in desktop.items():
            for edit_name, _what, original, changed in edits:
                if edit_name == name:
                    text = text.replace(changed, original)
            if STALLS_MARKER in text:
                return [f"Android: cannot take the change out of the desktop {name} to compare"]
            (tree / name).write_text(text, encoding="utf-8")
        result = subprocess.run([sys.executable, "-I", str(script), str(tree)], capture_output=True, text=True,
                                check=False)
        if result.returncode != 0:
            return [f"Android: {STALLS_SCRIPT} failed on the desktop files without the change: "
                    f"{result.stderr.strip()}"]
        return [f"Android: {STALLS_SCRIPT} does not produce the desktop {name}, so Android relays that stall would "
                "keep their onion slots otherwise"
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
    return problems + check_wiring(read) + check_macos_stamp(read) + check_test(read)


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems = problems_of(read)
    if problems:
        print("FAIL: check-tcp-stalls.py self-test: the files as they are do not pass:", file=sys.stderr)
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
        """deps.sh with its first TCP stalls run moved before the group TCP relays run of its ABI."""
        original = read(rel) or ""
        without = original.replace(STALLS_RUN, "true", 1)
        changed = without.replace(RELAYS_RUN, STALLS_RUN + " ; " + RELAYS_RUN, 1)
        return lambda path: changed if path == rel else read(path)

    mutants = (
        ("iOS counts no stall",
         mutant(IOS_FILES["TCP_connection.c"], "                    khandaq_count_tcp_stall(tcp_c, tcp_con);\n", ""),
         "iOS:"),
        ("iOS moves the ping that is out, so a frozen relay is never found",
         mutant(IOS_FILES["TCP_client.c"], "    if (con->ping_id != 0) {\n        return;\n    }\n\n", ""),
         "iOS:"),
        ("the amalgamation drops a relay through which a friend is online",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "\n                || khandaq_tcp_relay_has_online_friend(tcp_c, i)) {\n", ") {\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav counts stalls in the quiet after a forget",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",
                "    if (now < tcp_c->khandaq_quiet_until) {\n        return;\n    }\n\n", ""),
         "desktop amalgamation (no toxav):"),
        ("the desktop counts stalls within 60 s, not 600 s",
         mutant(DESKTOP_FILES["TCP_connection.h"], "#define KHANDAQ_TCP_STALL_WINDOW 600\n",
                "#define KHANDAQ_TCP_STALL_WINDOW 60\n"),
         "desktop:"),
        ("the Android script leaves tox.c as toxcore has it",
         mutant(STALLS_SCRIPT, '    ("tox.c", ((ORIG_TOX_C, REPL_TOX_C),)),\n', ""),
         "Android:"),
        ("Android runs the TCP stalls patch for 3 ABIs",
         mutant(ANDROID_DEPS, STALLS_RUN, "true", ANDROID_ABIS), "Android:"),
        ("Android runs the TCP stalls patch before the group TCP relays patch",
         moved_run(ANDROID_DEPS), "Android:"),
        ("the desktop build drops the TCP stalls test",
         mutant(TEST_LIST, TEST[1], ""), "toxcore test:"),
        ("macOS keeps a toxcore built before the change",
         mutant(MACOS_DEPS, "+tcp-stalls", ""), "macOS:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    if failed:
        print("FAIL: check-tcp-stalls.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-tcp-stalls.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    problems = problems_of(read_from(ROOT))
    if problems:
        print("A copy of toxcore does not count the stalls of its TCP relays:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"tcp stalls: {len(COPIES)} toxcore copies count the stalls of their TCP relays, drop the ones that keep "
          f"stalling and ping their relays on a pass, as does the Android build ({ANDROID_ABIS} ABIs); macOS rebuilds "
          "its toxcore for it; the toxcore test is in")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-tcp-stalls.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
