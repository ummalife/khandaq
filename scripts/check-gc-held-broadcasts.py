#!/usr/bin/env python3
"""Every copy of toxcore must keep what a group peer is sent around a new handshake, and join over a network that
delivers handshake datagrams late.

KHANDAQ (gc held broadcasts). Inbox #75: a member left a group and came back; a private message it sent another
member a few minutes later showed as sent and never reached the other. toxcore refused a broadcast from a peer it had
handshaked but not yet confirmed, dropped what a peer had not acknowledged when the peer asked for a new handshake,
and took a late copy of a handshake request for a new session. Of what a peer did not acknowledge only the messages
are kept now: an old status, nick, role, kick or exit sent again would set the peer back. Inbox #78: right after
joining a group of two, a member's messages waited on its phone for minutes: a late copy of the handshake response of
the current session set the receive id back, and neither member confirmed the other until a timeout.

KHANDAQ (gc held broadcasts, custom packets): the lossless custom packets a peer did not acknowledge go again too, in
order with the messages, and a packet sent in fragments is made whole again. A packet whose ack did not reach us may
reach the peer twice, so only those of the Khandaq clients (by the magic of their header) of the types whose receivers
on all three clients take a copy as they took the first go again (unsent_packet_goes_again()). This check holds that
list in every copy: a type is added to it only once its receivers take a copy so.

KHANDAQ (gc held broadcasts, private message length): a private message of TOX_GROUP_MAX_MESSAGE_LENGTH bytes was
refused and never acknowledged, so its sender dropped the peer as stuck 58 s later, with all it had sent it meanwhile.
KHANDAQ (gc held broadcasts, fragment ids): a packet in fragments that did not fit in the send array set the id of the
next packet back to its first, kept in 16 bits: past message 65535 the peer dropped every later packet as one it had.

Every client is in groups, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore/group_{common.h,connection.c,chats.c} and both amalgamations;
- iOS: local_pod_repo/toxcore (group_common.h, group_connection.m, group_chats.m);
- Android: patches/apply_khandaq_gc_held_broadcasts.py, run by circle_scripts/deps.sh on the cloned toxcore for each
  of the 4 ABIs, right after the receive gap patch (apply_khandaq_gc_recv_gap.py), whose text it leaves as it is;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change, as the Android script carries it, in every copy, and the lines that make it
work; proves that the Android script turns the desktop files without the change into exactly the desktop files; holds
deps.sh to running it right after each run of the receive gap patch; keeps the toxcore tests that run it on two local
toxes (auto_tests/group_private_window_test.c, auto_tests/group_late_handshake_test.c) in the desktop build; and keeps
the name of the change in the version the macOS build stamps its toxcore with.

    scripts/check-gc-held-broadcasts.py
    scripts/check-gc-held-broadcasts.py --self-test    # every check must catch the mutant made for it (CI)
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
DESKTOP_FILES = {name: f"{DESKTOP_DIR}/{name}" for name in ("group_common.h", "group_connection.c", "group_chats.c")}
COPIES = (
    ("desktop", tuple(DESKTOP_FILES.values())),
    ("desktop amalgamation", (f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",)),
    ("desktop amalgamation (no toxav)", (f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",)),
    ("iOS", (f"{IOS_DIR}/group_common.h", f"{IOS_DIR}/group_connection.m", f"{IOS_DIR}/group_chats.m")),
)

HELD_SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_gc_held_broadcasts.py"
# What every comment of the change starts with, whatever part of it it is about ("KHANDAQ (gc held broadcasts, ...").
HELD_MARKER = "KHANDAQ (gc held broadcasts"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
HELD_RUN = "python3 /root/work/patches/apply_khandaq_gc_held_broadcasts.py toxcore || exit 1"
RECV_GAP_RUN = "python3 /root/work/patches/apply_khandaq_gc_recv_gap.py toxcore || exit 1"

MACOS_DEPS = "scripts/build-macos-deps.sh"
# One name for each change the kept toxcore must be rebuilt for.
MACOS_STAMPS = ("gc-held-broadcasts", "gc-custom-resend")

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TESTS = (
    (f"{TEST_DIR}/group_private_window_test.c", "auto_test(group_private_window)"),
    (f"{TEST_DIR}/group_late_handshake_test.c", "auto_test(group_late_handshake)"),
    (f"{TEST_DIR}/group_message_length_test.c", "auto_test(group_message_length)"),
    (f"{TEST_DIR}/group_fragment_ids_test.c", "auto_test(group_fragment_ids)"),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
ESSENTIALS = (
    ("a broadcast from a peer not confirmed yet is kept until it is",
     "                ret = hold_gc_broadcast(chat, gconn, data, length);\n"),
    ("what a peer did not acknowledge is kept when it starts a new session",
     "            keep_unsent_broadcasts(chat->log, gconn);\n"),
    # A copy of a packet the peer had harms it unless its receivers take a copy as they took the first: so a status,
    # nick, role, kick or exit does not go again (it would set the peer back), nor a custom packet of a type not listed.
    ("only messages, and custom packets of the Khandaq clients of the types listed, go again after a new handshake",
     "    switch (packet_type) {\n"
     "        case GP_BROADCAST: {\n"
     "            // KHANDAQ (gc held broadcasts, custom packets): a private message of MAX_GC_MESSAGE_SIZE bytes does "
     "not go\n"
     "            // again. A peer whose handle_gc_private_message() counts the message type in that limit refuses "
     "it, and\n"
     "            // takes nothing more from us until we drop it as stuck, 58 s later: sent again, it would cost the "
     "peer all\n"
     "            // we send it in that time. It is lost around a new handshake, as before.\n"
     "            if (length == 2 + MAX_GC_MESSAGE_SIZE && data[0] == GM_PRIVATE_MESSAGE) {\n"
     "                return false;\n"
     "            }\n"
     "\n"
     "            // A broadcast starts with its type (make_gc_broadcast_header()).\n"
     "            return data[0] == GM_PLAIN_MESSAGE || data[0] == GM_ACTION_MESSAGE || data[0] == "
     "GM_PRIVATE_MESSAGE;\n"
     "        }\n"
     "\n"
     "        case GP_CUSTOM_PACKET:\n"
     "        case GP_CUSTOM_PRIVATE_PACKET: {\n"
     "            break;\n"
     "        }\n"
     "\n"
     "        default: {\n"
     "            return false;\n"
     "        }\n"
     "    }\n"
     "\n"
     "    static const uint8_t khandaq_magic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};\n"
     "\n"
     "    if (length < sizeof(khandaq_magic) + 2 || memcmp(data, khandaq_magic, sizeof(khandaq_magic)) != 0) {\n"
     "        return false;\n"
     "    }\n"
     "\n"
     "    // The version, then the packet id: 0x0113 is packet 0x13 of version 1.\n"
     "    switch ((data[sizeof(khandaq_magic)] << 8) | data[sizeof(khandaq_magic) + 1]) {\n"
     "        case 0x0101:  // history request: a requester is served at most once in 20 s, and not what it holds\n"
     "        case 0x0104:  // delivery receipt: a copy changes nothing that shows\n"
     "        case 0x0113:  // file chunk: a copy writes the same bytes at the same place\n"
     "        case 0x0114:  // chunk request: the chunks go again, at most once in 4 s\n"
     "        case 0x0141:  // edit: the newest edit stays, by the time it was made\n"
     "        case 0x0142:  // delete: a deleted message stays deleted\n"
     "        case 0x0145:  // file reply: the first reply header stays\n"
     "        case 0x0162:  // contact accept: the offer it answers is taken once\n"
     "        case 0x0250: {  // history key announce: the newest key stays\n"
     "            return true;\n"
     "        }\n"
     "\n"
     "        default: {\n"
     "            return false;\n"
     "        }\n"
     "    }\n"),
    ("the first fragment of a packet sent in fragments is known",
     "    gconn->send_array[gcc_get_array_index(start_id)].first_fragment = true;\n"),
    ("a packet sent in fragments is made whole again",
     "                packet = join_unsent_fragments(gconn, i, last, length);\n"),
    ("what is kept fits the send array of the new connection",
     "        if (!full && slots + packet_slots <= GC_MAX_UNSENT_SLOTS) {\n"),
    ("a private message of MAX_GC_MESSAGE_SIZE bytes is taken, after its type byte",
     "    if (data == nullptr || length > 1 + MAX_GC_MESSAGE_SIZE || length <= 1) {\n"),
    ("a packet in fragments that does not fit sets the next id back to all 64 bits of its first",
     "    const uint64_t start_id = gconn->send_message_id;\n"),
    ("a kept packet goes as the type it went as, while the send array has room for all of it",
     "        if (sent == i && lossless_packet_slots(unsent[i].length) <= free_send_array_slots(gconn)\n"
     "                && send_lossless_group_packet(chat, gconn, unsent[i].data, unsent[i].length, "
     "unsent[i].packet_type)) {\n"),
    ("what was kept goes again after our peer info", "        send_unsent_broadcasts(chat, gconn);\n"),
    ("a late copy of a handshake request of this session changes nothing",
     "            if (handshake_request_is_current(gconn, data)) {\n"),
    ("a late copy of the handshake response of this session changes nothing",
     "    if (gconn->handshaked && handshake_request_is_current(gconn, sender_session_pk)) {\n"),
    ("a packet held in the send array counts as sent", "    return ret == 0 || ret == -2;\n"),
)

Read = Callable[[str], "str | None"]
Edit = tuple[str, str, str, str]


def changes(read: Read) -> list[Edit]:
    """(file, name, original, changed) of each edit the Android script makes, in the order it makes them (its
    PATCHES), read without running it."""
    text = read(HELD_SCRIPT)
    if text is None:
        raise ValueError(f"{HELD_SCRIPT} is missing")
    constants: dict[str, str] = {}
    patches = None
    for node in ast.parse(text).body:
        if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
            name = node.targets[0].id
            if name == "PATCHES":
                patches = node.value
            elif name.startswith(("ORIG_", "REPL_")):
                value = ast.literal_eval(node.value)
                if isinstance(value, str):
                    constants[name] = value
    edits = []
    try:
        for entry in patches.elts:  # type: ignore[union-attr]
            file_node, pairs = entry.elts
            for pair in pairs.elts:
                original, changed = (element.id for element in pair.elts)
                edits.append((ast.literal_eval(file_node), original.removeprefix("ORIG_"), constants[original],
                              constants[changed]))
    except (AttributeError, KeyError, TypeError, ValueError) as error:
        raise ValueError(f"{HELD_SCRIPT}: PATCHES is not ((file, ((ORIG_x, REPL_x), ...)), ...): {error!r}") from error
    if not edits:
        raise ValueError(f"{HELD_SCRIPT} has no edits")
    return edits


def check_copy(label: str, text: str, edits: list[Edit]) -> list[str]:
    problems = []
    for what, line in ESSENTIALS:
        if text.count(line) != 1:
            problems.append(f"{label}: {what}: expected once, found {text.count(line)} time(s)")
    for file_name, name, original, changed in edits:
        if text.count(changed) != 1:
            problems.append(f"{label}: the edit {name} of {file_name} differs from the Android script (found "
                            f"{text.count(changed)} copies of its text)")
        # Most edits add lines around what toxcore had, so the original text is inside the changed one.
        elif original in text.replace(changed, ""):
            problems.append(f"{label}: the edit {name} of {file_name} is still as toxcore had it")
    return problems


def check_copies(read: Read, edits: list[Edit]) -> tuple[list[str], bool]:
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
    sites = deps.count(HELD_RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the held broadcasts patch at {sites} site(s), expected one per "
                        f"ABI ({ANDROID_ABIS})")
    # Right after each run of the receive gap patch: its edits are made on the text that patch leaves, and nothing
    # in between may change that text.
    commands = [(number, line) for number, line in enumerate(deps.splitlines(), 1)
                if line.strip() and not line.lstrip().startswith("#")]
    for k, (number, line) in enumerate(commands):
        if RECV_GAP_RUN in line and (k + 1 == len(commands) or HELD_RUN not in commands[k + 1][1]):
            problems.append(f"Android: {ANDROID_DEPS}:{number} runs the receive gap patch, and the next command does "
                            "not run the held broadcasts patch")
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


def check_test(read: Read) -> list[str]:
    problems = []
    listed = [line.strip() for line in (read(TEST_LIST) or "").splitlines()]
    for test, entry in TESTS:
        if read(test) is None:
            problems.append(f"toxcore test: {test} is missing")
        if entry not in listed:
            problems.append(f"toxcore test: {TEST_LIST} does not build and run {entry}")
    return problems


def check_android_script(edits: list[Edit]) -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop files without the change into them."""
    desktop = {name: (ROOT / rel).read_text(encoding="utf-8") for name, rel in DESKTOP_FILES.items()}
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        for name, text in desktop.items():
            # The last edit first: an edit may be made on the text an earlier one left.
            for file_name, _name, original, changed in reversed(edits):
                if file_name == name:
                    text = text.replace(changed, original, 1)
            if HELD_MARKER in text:
                return [f"Android: cannot take the change out of the desktop {name} to compare"]
            (tree / name).write_text(text, encoding="utf-8")
        result = subprocess.run([sys.executable, "-I", str(ROOT / HELD_SCRIPT), str(tree)], capture_output=True,
                                text=True, check=False)
        if result.returncode != 0:
            return [f"Android: {HELD_SCRIPT} failed on the desktop files without the change: {result.stderr.strip()}"]
        return [f"Android: {HELD_SCRIPT} does not produce the desktop {name}, so Android would lose what a group peer "
                "is sent around a new handshake otherwise"
                for name, text in desktop.items() if (tree / name).read_text(encoding="utf-8") != text]


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> tuple[list[str], list[Edit], bool]:
    edits = changes(read)
    problems, desktop_ok = check_copies(read, edits)
    return problems + check_wiring(read) + check_macos_stamp(read) + check_test(read), edits, desktop_ok


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems, _edits, _desktop_ok = problems_of(read)
    if problems:
        print("FAIL: check-gc-held-broadcasts.py self-test: the files as they are do not pass:", file=sys.stderr)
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
        """deps.sh with its first held broadcasts run moved after the command that follows it."""
        lines = (read(rel) or "").splitlines(keepends=True)
        first = next(k for k, line in enumerate(lines) if HELD_RUN in line)
        following = next(k for k in range(first + 1, len(lines))
                         if lines[k].strip() and not lines[k].lstrip().startswith("#"))
        lines.insert(following, lines.pop(first))
        changed = "".join(lines)
        return lambda path: changed if path == rel else read(path)

    mutants = (
        ("iOS takes a late copy of the handshake response of this session again",
         mutant(f"{IOS_DIR}/group_chats.m",
                "    if (gconn->handshaked && handshake_request_is_current(gconn, sender_session_pk)) {\n",
                "    if (false) {\n"),
         "iOS:"),
        ("the amalgamation takes a late copy of a handshake request of this session for a new session",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "            if (handshake_request_is_current(gconn, data)) {\n", "            if (false) {\n"),
         "desktop amalgamation:"),
        ("the amalgamation keeps a status, a nick or a role over a new handshake",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "            return data[0] == GM_PLAIN_MESSAGE || data[0] == GM_ACTION_MESSAGE || data[0] == "
                "GM_PRIVATE_MESSAGE;\n",
                "            return true;\n"),
         "desktop amalgamation:"),
        ("iOS sends a reaction (1/0x43) again after a new handshake",
         mutant(f"{IOS_DIR}/group_chats.m", "        case 0x0141:  // edit",
                "        case 0x0143:  // reaction\n        case 0x0141:  // edit"),
         "iOS:"),
        ("the amalgamation sends a private message of MAX_GC_MESSAGE_SIZE bytes again after a new handshake, which a "
         "peer that counts the message type in that limit refuses and stalls on",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "            if (length == 2 + MAX_GC_MESSAGE_SIZE && data[0] == GM_PRIVATE_MESSAGE) {\n",
                "            if (false) {\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav sends a custom packet of another client again",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",
                "    if (length < sizeof(khandaq_magic) + 2 || memcmp(data, khandaq_magic, sizeof(khandaq_magic)) "
                "!= 0) {\n",
                "    if (length < sizeof(khandaq_magic) + 2) {\n"),
         "desktop amalgamation (no toxav):"),
        ("iOS refuses a private message of MAX_GC_MESSAGE_SIZE bytes again",
         mutant(f"{IOS_DIR}/group_chats.m",
                "    if (data == nullptr || length > 1 + MAX_GC_MESSAGE_SIZE || length <= 1) {\n",
                "    if (data == nullptr || length > MAX_GC_MESSAGE_SIZE || length <= 1) {\n"),
         "iOS:"),
        ("the amalgamation keeps the id of the first fragment in 16 bits again",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c", "    const uint64_t start_id = gconn->send_message_id;\n",
                "    const uint16_t start_id = gconn->send_message_id;\n"),
         "desktop amalgamation:"),
        ("the desktop does not know the first fragment of a packet sent in fragments",
         mutant(DESKTOP_FILES["group_connection.c"],
                "    gconn->send_array[gcc_get_array_index(start_id)].first_fragment = true;\n", ""),
         "desktop:"),
        ("the amalgamation without toxav reports a packet held in the send array as not sent",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c", "    return ret == 0 || ret == -2;\n",
                "    return ret == 0;\n"),
         "desktop amalgamation (no toxav):"),
        ("the desktop refuses a broadcast from a peer not confirmed yet",
         mutant(DESKTOP_FILES["group_chats.c"], "                ret = hold_gc_broadcast(chat, gconn, data, length);\n",
                "                ret = -1;\n"),
         "desktop:"),
        ("Android runs the held broadcasts patch for 3 ABIs",
         mutant(ANDROID_DEPS, HELD_RUN, "true", ANDROID_ABIS), "Android:"),
        ("Android runs another patch between the receive gap patch and the held broadcasts patch",
         moved_run(ANDROID_DEPS), "Android:"),
        ("the desktop build drops the private window test",
         mutant(TEST_LIST, TESTS[0][1], ""), "toxcore test:"),
        ("the desktop build drops the late handshake test",
         mutant(TEST_LIST, TESTS[1][1], ""), "toxcore test:"),
        ("the desktop build drops the message length test",
         mutant(TEST_LIST, TESTS[2][1], ""), "toxcore test:"),
        ("the desktop build drops the fragment id test",
         mutant(TEST_LIST, TESTS[3][1], ""), "toxcore test:"),
        ("macOS keeps a toxcore built before the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[0]}", ""), "macOS:"),
        ("macOS keeps a toxcore built before custom packets went again",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[1]}", ""), "macOS:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found, _edits, _ok = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    if failed:
        print("FAIL: check-gc-held-broadcasts.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-gc-held-broadcasts.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    problems, edits, desktop_ok = problems_of(read_from(ROOT))
    if desktop_ok:
        problems += check_android_script(edits)

    if problems:
        print("A copy of toxcore loses what a group peer is sent around a new handshake, or a member that joins over a "
              "network that delivers handshake datagrams late:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"gc held broadcasts: {len(COPIES)} toxcore copies keep what a group peer is sent around a new handshake "
          f"(messages, and custom packets of the types that take a copy) and leave a late copy of a handshake datagram "
          f"of the current session alone, as does the Android build ({ANDROID_ABIS} ABIs, each right after the receive "
          f"gap patch); the toxcore tests are in, and macOS rebuilds a kept toxcore ({', '.join(MACOS_STAMPS)})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-gc-held-broadcasts.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
