#!/usr/bin/env python3
"""Every copy of toxcore must connect a group member restored from its save with a member that has just joined.

KHANDAQ (gc deferred invite). A group loaded from a save starts connecting, and connects only through a sync that an
invite response starts: after a handshake each side sends the other an invite request. A member that had just joined
had no shared state and dropped the request it got before it had one, so a founder restored from its save (the demo
contact at every start, any client after a restart) that invited a friend stayed connecting: the newcomer synced from
it and never answered its request. Before 0.2.60 the newcomer timed the silent founder out after 58 s and answered
the request of the next handshake (60 to 90 s after the join); since 0.2.60 it asks a peer silent for 18 s for its
info, the founder answers, and the founder stays connecting for good.

A copy of toxcore now keeps an invite request that comes before the shared state, one per peer, and answers it once
it has the state, unless the peer pings it first: only a connected member pings, within 13 s of adding a member, so a
request still kept 15 s after it came is of a member that is not connected, and a join to a connected member goes as
before (answered at once, the request made the inviter of every join sync from the newcomer, and a founder that
changed the group just then took the newcomer's older topic for an error). A member still connecting sends its
unanswered request once more right after the shared state it gives a peer in a sync response. Either side alone ends
the wait. Nothing new goes on the wire.

Every client is in groups, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore/{group_common.h,group_chats.c} and both amalgamations;
- iOS: local_pod_repo/toxcore (group_common.h, group_chats.m);
- Android: patches/apply_khandaq_gc_deferred_invite.py, run by circle_scripts/deps.sh on the cloned toxcore for each
  of the 4 ABIs, after the TCP stalls patch, and looked for by .github/workflows/android-native-so.yml;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change, as the Android script carries it, in every copy, and the lines that make it
work; proves that the Android script turns the desktop files without the change into exactly the desktop files; and
keeps the toxcore test that restarts a founder from its save and has it invite a friend
(auto_tests/group_restored_founder_test.c) in the desktop build, and the name of the change in the version the macOS
build stamps its toxcore with.

    scripts/check-gc-deferred-invite.py
    scripts/check-gc-deferred-invite.py --self-test    # every check must catch the mutant made for it (CI)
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
DESKTOP_FILES = {name: f"{DESKTOP_DIR}/{name}" for name in ("group_common.h", "group_chats.c")}
COPIES = (
    ("desktop", tuple(DESKTOP_FILES.values())),
    ("desktop amalgamation", (f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",)),
    ("desktop amalgamation (no toxav)", (f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",)),
    ("iOS", (f"{IOS_DIR}/group_common.h", f"{IOS_DIR}/group_chats.m")),
)

SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_gc_deferred_invite.py"
MARKER = "KHANDAQ (gc deferred invite)"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_gc_deferred_invite.py toxcore || exit 1"
STALLS_RUN = "python3 /root/work/patches/apply_khandaq_tcp_stalls.py toxcore || exit 1"
NATIVE_WORKFLOW = ".github/workflows/android-native-so.yml"
NATIVE_WIRING = "grep -c apply_khandaq_gc_deferred_invite.py /root/work/circle_scripts/deps.sh"
NATIVE_LOOK = f"grep -q '{MARKER}' \"$tree/$g\""

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMP = "gc-deferred-invite"

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TEST = (f"{TEST_DIR}/group_restored_founder_test.c", "auto_test(group_restored_founder)")

# The edits of the Android script, by file: (what, constant of the original text, constant of the changed text).
EDITS = (
    ("group_common.h", "the request kept of each peer and whether the peer answered ours", "ORIG_CONNECTION_FIELDS",
     "REPL_CONNECTION_FIELDS"),
    ("group_chats.c", "the declaration of send_gc_invite_request_again", "ORIG_FORWARD", "REPL_FORWARD"),
    ("group_chats.c", "our request again after the state of a sync response", "ORIG_SYNC_REQUEST_END",
     "REPL_SYNC_REQUEST_END"),
    ("group_chats.c", "a request we send waits for its answer", "ORIG_SEND_REQUEST", "REPL_SEND_REQUEST"),
    ("group_chats.c", "the answer to our request, and send_gc_invite_request_again", "ORIG_INVITE_RESPONSE",
     "REPL_INVITE_RESPONSE"),
    ("group_chats.c", "how long a request is kept and waits, and how it is kept", "ORIG_DEFER", "REPL_DEFER"),
    ("group_chats.c", "a request before the shared state is kept", "ORIG_INVITE_REQUEST", "REPL_INVITE_REQUEST"),
    ("group_chats.c", "a ping of the peer drops its request", "ORIG_PING", "REPL_PING"),
    ("group_chats.c", "do_deferred_invite_requests", "ORIG_DO_GC_HEAD", "REPL_DO_GC_HEAD"),
    ("group_chats.c", "do_deferred_invite_requests each iteration", "ORIG_DO_GC_CALL", "REPL_DO_GC_CALL"),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
ESSENTIALS = (
    ("a request that comes before the shared state is kept",
     "        defer_gc_invite_request(chat, peer_number, data, length);\n"),
    ("a kept request is dropped after 58 s without the shared state",
     "#define GC_DEFERRED_INVITE_REQUEST_TIMEOUT GC_CONFIRMED_PEER_TIMEOUT\n"),
    ("a kept request waits 15 s for a ping of its peer", "#define GC_DEFERRED_INVITE_REQUEST_WAIT (GC_PING_TIMEOUT + 3)\n"),
    ("a kept request is answered only after the wait",
     "        if (!mono_time_is_timeout(chat->mono_time, gconn->deferred_invite_request_time,\n"
     "                                  GC_DEFERRED_INVITE_REQUEST_WAIT)) {\n"
     "            continue;\n"),
    ("a ping of the peer drops its kept request",
     "    if (gconn->deferred_invite_request) {\n"
     "        gconn->deferred_invite_request = false;\n"
     "        LOGGER_DEBUG(chat->log, \"Dropped a kept invite request: the peer pings, so it is connected\");\n"),
    ("the kept requests are looked at every iteration",
     "            do_deferred_invite_requests(chat);  // KHANDAQ (gc deferred invite)\n"),
    ("a member still connecting sends its unanswered request again after its state",
     "    if ((sync_flags & GF_STATE) > 0) {\n"
     "        send_gc_invite_request_again(chat, gconn);\n"),
    ("only once, and only while connecting and unanswered",
     "    if (chat->connection_state == CS_CONNECTED || !gconn->invite_request_unanswered\n"
     "            || gconn->invite_request_sent_again) {\n"),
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
        # Most edits add lines around what toxcore had, so the original text is inside the changed one.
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
    sites = deps.count(RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the deferred invite patch at {sites} site(s), expected one per "
                        f"ABI ({ANDROID_ABIS})")
    # After the TCP stalls patch of the same ABI, as the desktop files were made.
    stalls = [i for i in range(len(deps)) if deps.startswith(STALLS_RUN, i)]
    runs = [i for i in range(len(deps)) if deps.startswith(RUN, i)]
    if len(stalls) == len(runs) and any(not (stall < run and (k + 1 == len(stalls) or run < stalls[k + 1]))
                                        for k, (stall, run) in enumerate(zip(stalls, runs))):
        problems.append(f"Android: {ANDROID_DEPS} runs the deferred invite patch before the TCP stalls patch of its ABI")
    workflow = read(NATIVE_WORKFLOW) or ""
    if NATIVE_WIRING not in workflow or NATIVE_LOOK not in workflow:
        problems.append(f"Android: {NATIVE_WORKFLOW} does not count the deferred invite patch in deps.sh and look for it "
                        "in the patched trees")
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


def check_android_script(edits: list[tuple[str, str, str, str]]) -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop files without the change into them."""
    desktop = {name: (ROOT / rel).read_text(encoding="utf-8") for name, rel in DESKTOP_FILES.items()}
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        for name, text in desktop.items():
            for edit_name, _what, original, changed in edits:
                if edit_name == name:
                    text = text.replace(changed, original)
            if MARKER in text:
                return [f"Android: cannot take the change out of the desktop {name} to compare"]
            (tree / name).write_text(text, encoding="utf-8")
        result = subprocess.run([sys.executable, "-I", str(ROOT / SCRIPT), str(tree)], capture_output=True, text=True,
                                check=False)
        if result.returncode != 0:
            return [f"Android: {SCRIPT} failed on the desktop files without the change: {result.stderr.strip()}"]
        return [f"Android: {SCRIPT} does not produce the desktop {name}, so a restored member on Android would "
                "connect otherwise"
                for name, text in desktop.items() if (tree / name).read_text(encoding="utf-8") != text]


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> tuple[list[str], list[tuple[str, str, str, str]], bool]:
    edits = changes(read)
    problems, desktop_ok = check_copies(read, edits)
    return problems + check_wiring(read) + check_macos_stamp(read) + check_test(read), edits, desktop_ok


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems, _edits, _desktop_ok = problems_of(read)
    if problems:
        print("FAIL: check-gc-deferred-invite.py self-test: the files as they are do not pass:", file=sys.stderr)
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
        """deps.sh with its first deferred invite run moved before the TCP stalls run of its ABI."""
        original = read(rel) or ""
        without = original.replace(RUN, "true", 1)
        changed = without.replace(STALLS_RUN, RUN + " ; " + STALLS_RUN, 1)
        return lambda path: changed if path == rel else read(path)

    mutants = (
        ("iOS drops a request that comes before the shared state, as before",
         mutant(f"{IOS_DIR}/group_chats.m", "        defer_gc_invite_request(chat, peer_number, data, length);\n", ""),
         "iOS:"),
        ("iOS answers a kept request whether the peer pings or not",
         mutant(f"{IOS_DIR}/group_chats.m",
                "    if (gconn->deferred_invite_request) {\n        gconn->deferred_invite_request = false;\n",
                "    if (false) {\n        gconn->deferred_invite_request = false;\n"),
         "iOS:"),
        ("the amalgamation answers a kept request as soon as it has the state",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "                                  GC_DEFERRED_INVITE_REQUEST_WAIT)) {\n",
                "                                  0)) {\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav never sends a restored member's request again",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",
                "        send_gc_invite_request_again(chat, gconn);\n", ""),
         "desktop amalgamation (no toxav):"),
        ("the desktop waits 3 s for a ping",
         mutant(DESKTOP_FILES["group_chats.c"], "#define GC_DEFERRED_INVITE_REQUEST_WAIT (GC_PING_TIMEOUT + 3)\n",
                "#define GC_DEFERRED_INVITE_REQUEST_WAIT 3\n"),
         "desktop:"),
        ("the desktop sends its request again when already connected",
         mutant(DESKTOP_FILES["group_chats.c"], "    if (chat->connection_state == CS_CONNECTED || "
                "!gconn->invite_request_unanswered\n", "    if (!gconn->invite_request_unanswered\n"),
         "desktop:"),
        ("Android runs the deferred invite patch for 3 ABIs",
         mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS), "Android:"),
        ("Android runs the deferred invite patch before the TCP stalls patch",
         moved_run(ANDROID_DEPS), "Android:"),
        ("the native build looks for the patch in no patched tree",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOK, "true"), "Android:"),
        ("the macOS build keeps a toxcore without the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMP}", ""), "macOS:"),
        ("the desktop build drops the restored founder test",
         mutant(TEST_LIST, TEST[1], ""), "toxcore test:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found, _edits, _ok = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    if failed:
        print("FAIL: check-gc-deferred-invite.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-gc-deferred-invite.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    problems, edits, desktop_ok = problems_of(read_from(ROOT))
    if desktop_ok:
        problems += check_android_script(edits)

    if problems:
        print("A copy of toxcore leaves a group member restored from its save connecting with one that has just joined:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"gc deferred invite: {len(COPIES)} toxcore copies keep an invite request that comes before the shared state "
          f"until the peer pings or 15 s pass, and send a restored member's request again after its state, as does the "
          f"Android build ({ANDROID_ABIS} ABIs, after the TCP stalls patch); the toxcore test is in, and macOS rebuilds a "
          f"kept toxcore ({MACOS_STAMP})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-gc-deferred-invite.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
