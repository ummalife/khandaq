#!/usr/bin/env python3
"""Every copy of toxcore must connect group members that reach each other only through a TCP relay.

KHANDAQ (gc oob handshake). A member with no address of a peer sends its handshake request out of band, through a TCP
relay: a peer saved without an address and loaded after a restart, a peer of a public group found by an announce
without an address, every peer of a client without UDP. The peer takes a handshake request as message 1 of the
session, and any other request sets its sender's next message id to 2; the request out of band left it at 1. The
sender's acknowledgement of the response came as message 1, the peer dropped it as a copy of the request, never took
the sender as handshaked and dropped the invite request after it; each timed the other out every 12 s and started
again, for good. A private group whose members reached each other only through a TCP relay never connected again after
a restart (Linux stand, 03.12: the group stayed connecting for 7 minutes, until its members were stopped).

A copy of toxcore now sets its next message id to 2 after a request out of band (set, not counted: a request sent again
leaves it at 2), and a member that answered a request takes an acknowledgement numbered 1 of its response, before it
took the peer as handshaked, without moving the message id: that is how a client up to 0.2.99 that requested out of
band numbers it, and its invite request, numbered 2, comes in order after it. A pair connects when either member has
the change; two members both up to 0.2.99 do not, until one of them is updated. Nothing new goes on the wire.

A guard, so that a member restored from its save does not depend on the request out of band alone: a peer that came
back out of band has no address on its new connection, and the address saved of it was overwritten with none. A copy
of toxcore keeps the address it had of that peer now (copy_gc_saved_peer); another peer's entry takes the new peer's
address, set or not, as before.

Every client is in groups, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore/group_chats.c and both amalgamations;
- iOS: local_pod_repo/toxcore (group_chats.m);
- Android: patches/apply_khandaq_gc_oob_handshake.py, run by circle_scripts/deps.sh on the cloned toxcore for each of
  the 4 ABIs, after the deferred invite patch, and looked for by .github/workflows/android-native-so.yml;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change, as the Android script carries it, in every copy, and the lines that make it
work; proves that the Android script turns the desktop file without the change into exactly the desktop file; and
keeps the toxcore tests in the desktop build (auto_tests/group_oob_handshake_test.c: two members without UDP that
restart; auto_tests/group_saved_peer_address_test.c: a member that keeps the address of a peer that came back without
one), and the names of the change in the version the macOS build stamps its toxcore with.

A built library is checked with --binary. A release build drops toxcore's debug lines, so no log text tells the change;
every copy holds a static text instead (kq_gc_oob_send_id_marker, BINARY_MARKER), which does nothing at run time and is
read once where the message id is set after a request out of band, so that no linker drops it (--gc-sections,
-dead_strip). A library built from a tree with the change holds it, and one built without it does not. The files to
give it: libtoxcore.2.dylib in Khandaq.app/Contents/Frameworks (macOS), libtoxcore.so.2 in lib/ of the portable bundle
and the .deb (Linux), libtoxcore.dll beside khandaq.exe (Windows), each slice of libjni-c-toxcore.so (Android), and the
executable of the app in the archive or the .ipa, which links toxcore in (iOS; a Debug build puts it in
Khandaq.debug.dylib).

    scripts/check-gc-oob-handshake.py
    scripts/check-gc-oob-handshake.py --self-test    # every check must catch the mutant made for it (CI)
    scripts/check-gc-oob-handshake.py --binary FILE...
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
DESKTOP_FILES = {"group_chats.c": f"{DESKTOP_DIR}/group_chats.c"}
COPIES = (
    ("desktop", tuple(DESKTOP_FILES.values())),
    ("desktop amalgamation", (f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",)),
    ("desktop amalgamation (no toxav)", (f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",)),
    ("iOS", (f"{IOS_DIR}/group_chats.m",)),
)

SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_gc_oob_handshake.py"
MARKER = "KHANDAQ (gc oob handshake)"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_gc_oob_handshake.py toxcore || exit 1"
PREVIOUS_RUN = "python3 /root/work/patches/apply_khandaq_gc_deferred_invite.py toxcore || exit 1"
NATIVE_WORKFLOW = ".github/workflows/android-native-so.yml"
NATIVE_WIRING = "grep -c apply_khandaq_gc_oob_handshake.py /root/work/circle_scripts/deps.sh"
NATIVE_LOOK = f"grep -q '{MARKER}' \"$tree/toxcore/group_chats.c\""
NATIVE_LOOK_SAVED = "grep -q 'KHANDAQ (gc oob handshake, saved address)' \"$tree/toxcore/group_chats.c\""

# The text of the marker: in every copy once, and in every library built from one.
BINARY_MARKER = "khandaq-gc-oob-send-id-2"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMPS = ("gc-oob-handshake", "gc-oob-saved-address")

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TESTS = ((f"{TEST_DIR}/group_oob_handshake_test.c", "auto_test(group_oob_handshake)"),
         (f"{TEST_DIR}/group_saved_peer_address_test.c", "auto_test(group_saved_peer_address)"))

# The edits of the Android script, by file: (what, constant of the original text, constant of the changed text).
EDITS = (
    ("group_chats.c", "the declaration of send_gc_oob_handshake_request", "ORIG_FORWARD", "REPL_FORWARD"),
    ("group_chats.c", "the head of send_gc_oob_handshake_request", "ORIG_OOB_REQUEST_HEAD", "REPL_OOB_REQUEST_HEAD"),
    ("group_chats.c", "the message id after a request out of band, and is_ack_of_old_oob_request",
     "ORIG_OOB_REQUEST_SENT", "REPL_OOB_REQUEST_SENT"),
    ("group_chats.c", "an old requester's acknowledgement taken", "ORIG_LOSSLESS", "REPL_LOSSLESS"),
    ("group_chats.c", "a saved peer keeps its address", "ORIG_SAVED_ADDRESS", "REPL_SAVED_ADDRESS"),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
ESSENTIALS = (
    ("what goes after a request out of band starts at 2, set and not counted",
     "    gcc_set_send_message_id(gconn, 2);\n"
     "\n"
     "    // KHANDAQ (gc oob handshake): the text by which"),
    ("the text that tells a library built with the change (--binary)",
     f"    __attribute__((used)) static const char kq_gc_oob_send_id_marker[] = \"{BINARY_MARKER}\";\n"),
    ("read where the message id is set, so that no linker drops the text",
     "    (void)*(const volatile char *)kq_gc_oob_send_id_marker;\n"
     "\n"
     "    return true;\n"),
    ("a request out of band that did not go leaves the message id",
     "                                        packet, (uint16_t)length) != 0) {\n"
     "        return false;\n"),
    ("only the acknowledgement numbered 1 of our response, before the peer is handshaked",
     "    return packet_type == GP_HS_RESPONSE_ACK && message_id == 1 && !gconn->handshaked\n"
     "           && gconn->is_pending_handshake_response && gconn->received_message_id == 1;\n"),
    ("an old requester's acknowledgement is handled before its id is looked at",
     "    if (is_ack_of_old_oob_request(gconn, packet_type, message_id)) {\n"),
    ("and acknowledged, without moving the message id",
     "        return gconn == nullptr || gc_send_message_ack(chat, gconn, message_id, GR_ACK_RECV);\n"),
    ("a saved peer keeps the address we had of it, and only that peer",
     "    if (ipport_isset(&gconn->addr.ip_port) || !pk_equal(addr->public_key, gconn->addr.public_key)) {\n"),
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
    return problems, desktop_ok


def check_wiring(read: Read) -> list[str]:
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    sites = deps.count(RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the out-of-band handshake patch at {sites} site(s), expected one "
                        f"per ABI ({ANDROID_ABIS})")
    # After the deferred invite patch of the same ABI, as the desktop file was made.
    previous = [i for i in range(len(deps)) if deps.startswith(PREVIOUS_RUN, i)]
    runs = [i for i in range(len(deps)) if deps.startswith(RUN, i)]
    if len(previous) == len(runs) and any(not (prev < run and (k + 1 == len(previous) or run < previous[k + 1]))
                                          for k, (prev, run) in enumerate(zip(previous, runs))):
        problems.append(f"Android: {ANDROID_DEPS} runs the out-of-band handshake patch before the deferred invite "
                        "patch of its ABI")
    workflow = read(NATIVE_WORKFLOW) or ""
    if NATIVE_WIRING not in workflow or NATIVE_LOOK not in workflow or NATIVE_LOOK_SAVED not in workflow:
        problems.append(f"Android: {NATIVE_WORKFLOW} does not count the out-of-band handshake patch in deps.sh and look "
                        "for it in the patched trees")
    return problems


def check_macos_stamp(read: Read) -> list[str]:
    """The version the macOS build stamps its toxcore with names the change, so a kept prefix is rebuilt."""
    deps = read(MACOS_DEPS)
    if deps is None:
        return [f"macOS: {MACOS_DEPS} is missing"]
    versions = re.findall(r'"toxcore ([^" ]+)"', deps)
    if len(versions) != 1:
        return [f"macOS: {MACOS_DEPS} names toxcore {len(versions)} time(s), expected once"]
    return [f"macOS: the toxcore version in {MACOS_DEPS} ({versions[0]}) does not name {stamp}, so a Mac built on a "
            "kept prefix keeps its old toxcore" for stamp in MACOS_STAMPS if stamp not in versions[0].split("+")]


def check_tests(read: Read) -> list[str]:
    problems = []
    entries = [line.strip() for line in (read(TEST_LIST) or "").splitlines()]
    for test, entry in TESTS:
        if read(test) is None:
            problems.append(f"toxcore test: {test} is missing")
        if entry not in entries:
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
        return [f"Android: {SCRIPT} does not produce the desktop {name}, so members reached only through a TCP relay "
                "would connect otherwise on Android"
                for name, text in desktop.items() if (tree / name).read_text(encoding="utf-8") != text]


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> tuple[list[str], list[tuple[str, str, str, str]], bool]:
    edits = changes(read)
    problems, desktop_ok = check_copies(read, edits)
    return problems + check_wiring(read) + check_macos_stamp(read) + check_tests(read), edits, desktop_ok


def check_binaries(paths: list[str]) -> int:
    """Whether each built library or executable holds the text of the marker, that is, was built with the change."""
    marker = BINARY_MARKER.encode("ascii")
    missing = 0
    for name in paths:
        path = Path(name)
        if not path.is_file():
            print(f"  - {name}: no such file")
            missing += 1
            continue
        count = path.read_bytes().count(marker)
        if count:
            print(f"WITH the change: {name}")
        else:
            print(f"WITHOUT the change: {name}")
            missing += 1
    if missing:
        print(f"{missing} of {len(paths)} file(s) were not built with the gc oob handshake change")
        return 1
    print(f"gc oob handshake: all {len(paths)} file(s) were built with the change")
    return 0


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems, _edits, _desktop_ok = problems_of(read)
    if problems:
        print("FAIL: check-gc-oob-handshake.py self-test: the files as they are do not pass:", file=sys.stderr)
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
        """deps.sh with its first out-of-band handshake run moved before the deferred invite run of its ABI."""
        original = read(rel) or ""
        without = original.replace(RUN, "true", 1)
        changed = without.replace(PREVIOUS_RUN, RUN + " ; " + PREVIOUS_RUN, 1)
        return lambda path: changed if path == rel else read(path)

    after_set = "    // KHANDAQ (gc oob handshake): the text by which"
    set_id = "    gcc_set_send_message_id(gconn, 2);\n\n" + after_set
    mutants = (
        ("iOS leaves the message id at 1 after a request out of band",
         mutant(f"{IOS_DIR}/group_chats.m", set_id, after_set), "iOS:"),
        ("iOS counts the message id up with every request out of band",
         mutant(f"{IOS_DIR}/group_chats.m", set_id,
                "    gcc_set_send_message_id(gconn, gconn->send_message_id + 1);\n\n" + after_set), "iOS:"),
        ("the amalgamation drops an old requester's acknowledgement, as before",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "    if (is_ack_of_old_oob_request(gconn, packet_type, message_id)) {\n", "    if (false) {\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav takes a message 1 after the peer is handshaked",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",
                "    return packet_type == GP_HS_RESPONSE_ACK && message_id == 1 && !gconn->handshaked\n",
                "    return packet_type == GP_HS_RESPONSE_ACK && message_id == 1\n"),
         "desktop amalgamation (no toxav):"),
        ("the desktop sets the message id even when the request did not go",
         mutant(DESKTOP_FILES["group_chats.c"],
                "                                        packet, (uint16_t)length) != 0) {\n        return false;\n",
                "                                        packet, (uint16_t)length) != 0) {\n"),
         "desktop:"),
        ("the desktop does not read the marker, so a linker may drop it",
         mutant(DESKTOP_FILES["group_chats.c"], "    (void)*(const volatile char *)kq_gc_oob_send_id_marker;\n", ""),
         "desktop:"),
        ("the amalgamation without toxav names another marker",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c", f"\"{BINARY_MARKER}\";",
                "\"khandaq-gc-oob\";"), "desktop amalgamation (no toxav):"),
        ("the desktop moves the message id past an old requester's acknowledgement",
         mutant(DESKTOP_FILES["group_chats.c"],
                "        return gconn == nullptr || gc_send_message_ack(chat, gconn, message_id, GR_ACK_RECV);\n",
                "        gcc_set_recv_message_id(gconn, 2);\n"
                "        return gc_send_message_ack(chat, gconn, message_id, GR_ACK_RECV);\n"),
         "desktop:"),
        ("Android runs the out-of-band handshake patch for 3 ABIs",
         mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS), "Android:"),
        ("Android runs the out-of-band handshake patch before the deferred invite patch",
         moved_run(ANDROID_DEPS), "Android:"),
        ("the native build looks for the patch in no patched tree",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOK, "true"), "Android:"),
        ("iOS overwrites a saved peer's address with none, as before",
         mutant(f"{IOS_DIR}/group_chats.m",
                "    if (ipport_isset(&gconn->addr.ip_port) || !pk_equal(addr->public_key, gconn->addr.public_key)) {\n",
                "    if (true) {\n"), "iOS:"),
        ("the desktop keeps the address of another peer for a new one",
         mutant(DESKTOP_FILES["group_chats.c"],
                "    if (ipport_isset(&gconn->addr.ip_port) || !pk_equal(addr->public_key, gconn->addr.public_key)) {\n",
                "    if (ipport_isset(&gconn->addr.ip_port)) {\n"), "desktop:"),
        ("the native build does not look for the saved address in the patched trees",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOK_SAVED, "true"), "Android:"),
        ("the macOS build keeps a toxcore without the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[0]}", ""), "macOS:"),
        ("the macOS build keeps a toxcore without the guard",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[1]}", ""), "macOS:"),
        ("the desktop build drops the out-of-band handshake test",
         mutant(TEST_LIST, TESTS[0][1], ""), "toxcore test:"),
        ("the desktop build drops the saved address test",
         mutant(TEST_LIST, TESTS[1][1], ""), "toxcore test:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found, _edits, _ok = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    # --binary: a file with the text passes, one without it and a missing one do not.
    with tempfile.TemporaryDirectory() as tmp:
        built = Path(tmp) / "with"
        built.write_bytes(b"\0ELF\0" + BINARY_MARKER.encode("ascii") + b"\0")
        old = Path(tmp) / "without"
        old.write_bytes(b"\0ELF\0" + BINARY_MARKER[:-1].encode("ascii") + b"\0")
        with open(Path(tmp) / "out", "w", encoding="utf-8") as out:
            saved, sys.stdout = sys.stdout, out
            try:
                results = (check_binaries([str(built)]), check_binaries([str(built), str(old)]),
                           check_binaries([str(Path(tmp) / "none")]))
            finally:
                sys.stdout = saved
        if results != (0, 1, 1):
            failed.append(f"--binary: a file with the text, one without it and a missing one gave {results}, "
                          "expected (0, 1, 1)")

    if failed:
        print("FAIL: check-gc-oob-handshake.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-gc-oob-handshake.py self-test, {len(mutants)} mutants caught, --binary tells a file without "
          "the change")
    return 0


def main() -> int:
    problems, edits, desktop_ok = problems_of(read_from(ROOT))
    if desktop_ok:
        problems += check_android_script(edits)

    if problems:
        print("A copy of toxcore leaves group members that reach each other only through a TCP relay connecting:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"gc oob handshake: {len(COPIES)} toxcore copies number what goes after a request out of band from 2, and "
          f"take an old requester's acknowledgement numbered 1, and keep the saved address of a peer that came back "
          f"without one, as does the Android build ({ANDROID_ABIS} ABIs, after the deferred invite patch); the toxcore "
          f"tests are in, and macOS rebuilds a kept toxcore ({'+'.join(MACOS_STAMPS)})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:2] == ["--binary"] and sys.argv[2:]:
        sys.exit(check_binaries(sys.argv[2:]))
    if sys.argv[1:]:
        print("usage: check-gc-oob-handshake.py [--self-test | --binary FILE...]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
