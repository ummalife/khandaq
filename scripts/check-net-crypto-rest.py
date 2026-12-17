#!/usr/bin/env python3
"""Every copy of toxcore must acknowledge a lossless packet at a slow pace at once, and keep a friend at rest quiet.

KHANDAQ (PWR-01, what a friend costs at rest). Two changes to net_crypto, each in a commit of its own:
- the prompt ack. net_crypto acknowledges with its request packet, which went at the pace of the packets it got:
  below CRYPTO_PACKET_MIN_RATE (4 a second) only every CRYPTO_SEND_PACKET_INTERVAL (1 s). At a pass every 54 ms about
  a quarter of texts waited up to 1 s for their acknowledgement, and their sender for the receipt. A request now goes
  in the pass that takes a lossless packet moving the start of the receive buffer while the pace is slow;
- the quiet connection. At rest net_crypto sent each friend an empty request packet every second, most of what a
  phone at rest sends. That request waits now while it has nothing to say (nothing missing either way, the
  acknowledgement sent twice, no call, no sign of loss within 60 s), and the peer gets a packet of ours at least
  every 3 s, well within the 8 s after which a peer, an old one too, takes our direct UDP for gone.
Nothing changes on the wire.

Every client runs net_crypto, so every client has to carry both changes:
- desktop: buildscripts/toxcore/toxcore/net_crypto.c and both amalgamations;
- iOS: local_pod_repo/toxcore (net_crypto.m);
- Android: patches/apply_khandaq_net_crypto_ack.py and then patches/apply_khandaq_net_crypto_quiet.py, run by
  circle_scripts/deps.sh on the cloned toxcore for each of the 4 ABIs;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name both changes, or a Mac built on a kept prefix ships without them.

This check holds the text of the changes, as the Android scripts carry it, in every copy, and the lines that make them
work; proves that the Android scripts turn the desktop file without the changes into exactly the desktop file; and
keeps the toxcore test that runs them on two local toxes (auto_tests/khandaq_net_crypto_rest_test.c) in the desktop
build, and the names of the changes in the version the macOS build stamps its toxcore with.

    scripts/check-net-crypto-rest.py
    scripts/check-net-crypto-rest.py --self-test    # every check must catch the mutant made for it (CI)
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

DESKTOP_FILE = "khandaq-desktop/buildscripts/toxcore/toxcore/net_crypto.c"
IOS_FILE = "khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore/net_crypto.m"
AMALGAMATION_DIR = "khandaq-desktop/buildscripts/toxcore/amalgamation"
COPIES = (
    ("desktop", DESKTOP_FILE),
    ("desktop amalgamation", f"{AMALGAMATION_DIR}/toxcore_amalgamation.c"),
    ("desktop amalgamation (no toxav)", f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c"),
    ("iOS", IOS_FILE),
)

ANDROID_PATCHES = "khandaq-android-trifa/patches"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4

MACOS_DEPS = "scripts/build-macos-deps.sh"

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TEST = (f"{TEST_DIR}/khandaq_net_crypto_rest_test.c", "auto_test(khandaq_net_crypto_rest)")


class Change:
    """A change to net_crypto.c, as its Android script makes it and deps.sh runs it."""

    def __init__(self, name: str, script: str, marker: str, stamp: str, edits: tuple[tuple[str, str], ...]):
        self.name = name
        self.script = f"{ANDROID_PATCHES}/{script}"
        self.marker = marker
        self.stamp = stamp
        # (what, constant name without ORIG_ or REPL_), in the order the script makes them
        self.edits = edits
        self.run = f"python3 /root/work/patches/{script} toxcore || exit 1"


CHANGES = (
    Change("the prompt ack", "apply_khandaq_net_crypto_ack.py", "KHANDAQ (PWR-01, prompt ack)", "nc-prompt-ack", (
        ("the start of the receive buffer the last request carried", "STRUCT"),
        ("send_request_packet notes what it acknowledged", "REQUEST_CONN"),
        ("the start a request acknowledged", "REQUEST_ACKED"),
        ("a lossless packet that moved the start is acknowledged in the pass that takes it", "PROMPT_ACK"),
    )),
    Change("the quiet connection", "apply_khandaq_net_crypto_quiet.py", "KHANDAQ (PWR-01, quiet connection)",
           "nc-quiet", (
               ("what the quiet connection goes by", "STRUCT"),
               ("when a data packet last went to the peer", "SENT"),
               ("how many times the peer was sent the acknowledgement", "ACK_SENDS"),
               ("when the peer was last heard from", "RECV"),
               ("the peer asked for a packet of ours again", "RESEND_ASKED"),
               ("a lossy packet came", "LOSSY_RECV"),
               ("when the request of every second can wait", "CAN_WAIT"),
               ("the request of every second waits while the connection is quiet", "PERIODIC"),
               ("a lossy packet went", "LOSSY_SENT"),
           )),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
ESSENTIALS = (
    ("a request notes the start it acknowledged", "    const uint32_t acked_start = conn->recv_array.buffer_start;\n"),
    ("the prompt ack keeps to a slow pace",
     "        if (conn->status == CRYPTO_CONN_ESTABLISHED && conn->packet_recv_rate <= CRYPTO_PACKET_MIN_RATE\n"),
    ("a packet that moved the start is acknowledged in the pass that takes it",
     "                && conn->recv_array.buffer_start != conn->khandaq_acked_start) {\n"),
    ("the request of every second waits only while the connection is quiet",
     "                && !khandaq_request_can_wait(conn, temp_time)) {\n"),
    ("the peer gets a packet of ours at least every 3 s", "#define KHANDAQ_QUIET_SEND_INTERVAL 3000\n"),
    ("an acknowledgement goes twice before it is left to stand", "#define KHANDAQ_ACK_SENDS 2\n"),
    ("a sign of loss brings the request of every second back for 60 s", "#define KHANDAQ_QUIET_AFTER_LOSS 60000\n"),
    ("a sign of loss is looked for at every pass", "            khandaq_note_loss(conn, temp_time);\n"),
    ("a call keeps the request of every second",
     "           && conn->khandaq_last_lossy + CRYPTO_SEND_PACKET_INTERVAL < temp_time\n"),
    ("the request waits only while the peer had a packet of ours within the quiet interval",
     "           && conn->khandaq_last_sent + KHANDAQ_QUIET_SEND_INTERVAL > temp_time;\n"),
)

Read = Callable[[str], "str | None"]
# (change, what, original, changed) of each edit, in the order the scripts make them
Edits = list[tuple[Change, str, str, str]]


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


def changes(read: Read) -> Edits:
    edits = []
    for change in CHANGES:
        text = read(change.script)
        if text is None:
            raise ValueError(f"{change.script} is missing")
        names = tuple(f"{kind}_{name}" for _what, name in change.edits for kind in ("ORIG", "REPL"))
        constants = script_constants(text, names, change.script)
        edits += [(change, what, constants[f"ORIG_{name}"], constants[f"REPL_{name}"]) for what, name in change.edits]
    return edits


def without_changes(label: str, text: str, edits: Edits) -> tuple[str, list[str]]:
    """`text` with the edits taken out, last first, and what was not there as the scripts make it."""
    problems = []
    for change, what, original, changed in reversed(edits):
        count = text.count(changed)
        if count != 1:
            problems.append(f"{label}: {change.name}: {what} differs from the Android script (found {count} copies "
                            "of its text)")
            continue
        text = text.replace(changed, original)
    return text, problems


def check_copy(label: str, text: str, edits: Edits) -> list[str]:
    problems = []
    for what, line in ESSENTIALS:
        if text.count(line) != 1:
            problems.append(f"{label}: {what}: expected once, found {text.count(line)} time(s)")
    return problems + without_changes(label, text, edits)[1]


def check_copies(read: Read, edits: Edits) -> tuple[list[str], bool]:
    """The problems of the toxcore copies, and whether the desktop one is good."""
    problems: list[str] = []
    desktop_ok = False
    for label, rel in COPIES:
        text = read(rel)
        if text is None:
            problems.append(f"{label}: {rel} is missing")
            continue
        found = check_copy(label, text, edits)
        problems += found
        if label == "desktop":
            desktop_ok = not found
    return problems, desktop_ok


def check_wiring(read: Read) -> list[str]:
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    for change in CHANGES:
        sites = deps.count(change.run)
        if sites != ANDROID_ABIS:
            problems.append(f"Android: {ANDROID_DEPS} runs the script of {change.name} at {sites} site(s), expected "
                            f"one per ABI ({ANDROID_ABIS})")
    # The quiet connection edits what the prompt ack made, so it runs after it, in the same ABI.
    acks = [i for i in range(len(deps)) if deps.startswith(CHANGES[0].run, i)]
    quiets = [i for i in range(len(deps)) if deps.startswith(CHANGES[1].run, i)]
    if len(acks) == len(quiets) and any(not (ack < quiet and (k + 1 == len(acks) or quiet < acks[k + 1]))
                                        for k, (ack, quiet) in enumerate(zip(acks, quiets))):
        problems.append(f"Android: {ANDROID_DEPS} runs the script of the quiet connection before the prompt ack of "
                        "its ABI")
    return problems


def check_macos_stamp(read: Read) -> list[str]:
    """The version the macOS build stamps its toxcore with names each change, so a kept prefix is rebuilt."""
    deps = read(MACOS_DEPS)
    if deps is None:
        return [f"macOS: {MACOS_DEPS} is missing"]
    versions = re.findall(r'"toxcore ([^" ]+)"', deps)
    if len(versions) != 1:
        return [f"macOS: {MACOS_DEPS} names toxcore {len(versions)} time(s), expected once"]
    return [f"macOS: the toxcore version in {MACOS_DEPS} ({versions[0]}) does not name {change.stamp}, so a Mac built "
            "on a kept prefix keeps its old toxcore"
            for change in CHANGES if change.stamp not in versions[0].split("+")]


def check_test(read: Read) -> list[str]:
    problems = []
    test, entry = TEST
    if read(test) is None:
        problems.append(f"toxcore test: {test} is missing")
    if entry not in [line.strip() for line in (read(TEST_LIST) or "").splitlines()]:
        problems.append(f"toxcore test: {TEST_LIST} does not build and run {entry}")
    return problems


def check_android_scripts(read: Read, edits: Edits) -> list[str]:
    """The Android scripts, run as deps.sh runs them, turn the desktop file without the changes into it."""
    desktop = read(DESKTOP_FILE) or ""
    original, problems = without_changes("desktop", desktop, edits)
    if problems:
        return problems
    if any(change.marker in original for change in CHANGES):
        return ["Android: cannot take the changes out of the desktop net_crypto.c to compare"]
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        (tree / "net_crypto.c").write_text(original, encoding="utf-8")
        for change in CHANGES:
            script = Path(tmp) / Path(change.script).name
            script.write_text(read(change.script) or "", encoding="utf-8")
            result = subprocess.run([sys.executable, "-I", str(script), str(tree)], capture_output=True, text=True,
                                    check=False)
            if result.returncode != 0:
                return [f"Android: {change.script} failed on the desktop net_crypto.c without the change: "
                        f"{result.stderr.strip()}"]
        if (tree / "net_crypto.c").read_text(encoding="utf-8") != desktop:
            return ["Android: the scripts do not produce the desktop net_crypto.c, so Android would acknowledge or "
                    "keep quiet otherwise"]
    return []


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> list[str]:
    edits = changes(read)
    problems, desktop_ok = check_copies(read, edits)
    if desktop_ok:
        problems += check_android_scripts(read, edits)
    return problems + check_wiring(read) + check_macos_stamp(read) + check_test(read)


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems = problems_of(read)
    if problems:
        print("FAIL: check-net-crypto-rest.py self-test: the files as they are do not pass:", file=sys.stderr)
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
        """deps.sh with its first quiet connection run moved before the prompt ack run of its ABI."""
        original = read(rel) or ""
        without = original.replace(quiet.run, "true", 1)
        changed = without.replace(ack.run, quiet.run + " ; " + ack.run, 1)
        return lambda path: changed if path == rel else read(path)

    ack, quiet = CHANGES
    mutants = (
        ("iOS acknowledges with the request of every second only",
         mutant(IOS_FILE, "                && conn->recv_array.buffer_start != conn->khandaq_acked_start) {\n",
                "                && false) {\n"),
         "iOS:"),
        ("the amalgamation acknowledges at once at any pace",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "conn->packet_recv_rate <= CRYPTO_PACKET_MIN_RATE\n"
                "                && conn->recv_array.buffer_start != conn->khandaq_acked_start) {\n",
                "conn->recv_array.buffer_start != conn->khandaq_acked_start) {\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav notes no start acknowledged",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",
                "    const uint32_t acked_start = conn->recv_array.buffer_start;\n",
                "    const uint32_t acked_start = 0;\n"),
         "desktop amalgamation (no toxav):"),
        ("the desktop acknowledges with the request of every second only",
         mutant(DESKTOP_FILE, "                && conn->recv_array.buffer_start != conn->khandaq_acked_start) {\n",
                "                && false) {\n"),
         "desktop:"),
        ("the Android script leaves the prompt ack out",
         mutant(ack.script, "    (ORIG_PROMPT_ACK, REPL_PROMPT_ACK),\n", ""), "Android:"),
        ("Android runs the prompt ack script for 3 ABIs",
         mutant(ANDROID_DEPS, ack.run, "true", ANDROID_ABIS), "Android:"),
        ("the desktop build drops the test",
         mutant(TEST_LIST, TEST[1], ""), "toxcore test:"),
        ("macOS keeps a toxcore built before the prompt ack",
         mutant(MACOS_DEPS, f"+{ack.stamp}", ""), "macOS:"),
        ("iOS sends the request of every second at rest",
         mutant(IOS_FILE, "                && !khandaq_request_can_wait(conn, temp_time)) {\n",
                "                && true) {\n"),
         "iOS:"),
        ("the amalgamation leaves a peer 8 s without a packet of ours",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c", "#define KHANDAQ_QUIET_SEND_INTERVAL 3000\n",
                "#define KHANDAQ_QUIET_SEND_INTERVAL 8000\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav leaves an acknowledgement to stand after one send",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c", "#define KHANDAQ_ACK_SENDS 2\n",
                "#define KHANDAQ_ACK_SENDS 1\n"),
         "desktop amalgamation (no toxav):"),
        ("the desktop keeps quiet through a call",
         mutant(DESKTOP_FILE, "           && conn->khandaq_last_lossy + CRYPTO_SEND_PACKET_INTERVAL < temp_time\n",
                ""),
         "desktop:"),
        ("the desktop looks for no sign of loss",
         mutant(DESKTOP_FILE, "            khandaq_note_loss(conn, temp_time);\n", ""), "desktop:"),
        ("the Android script of the quiet connection leaves the request of every second as it was",
         mutant(quiet.script, "    (ORIG_PERIODIC, REPL_PERIODIC),\n", ""), "Android:"),
        ("Android runs the quiet connection script for 3 ABIs",
         mutant(ANDROID_DEPS, quiet.run, "true", ANDROID_ABIS), "Android:"),
        ("Android runs the quiet connection script before the prompt ack",
         moved_run(ANDROID_DEPS), "Android:"),
        ("macOS keeps a toxcore built before the quiet connection",
         mutant(MACOS_DEPS, f"+{quiet.stamp}", ""), "macOS:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    if failed:
        print("FAIL: check-net-crypto-rest.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-net-crypto-rest.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    problems = problems_of(read_from(ROOT))
    if problems:
        print("A copy of toxcore does not acknowledge a lossless packet at a slow pace in the pass that takes it, or "
              "does not keep a friend at rest quiet:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"net_crypto at rest: {len(COPIES)} toxcore copies acknowledge a lossless packet at a slow pace in the pass "
          f"that takes it and keep a friend at rest quiet, as does the Android build ({ANDROID_ABIS} ABIs); macOS "
          "rebuilds its toxcore for them; the toxcore test is in")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-net-crypto-rest.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
