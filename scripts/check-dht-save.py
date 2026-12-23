#!/usr/bin/env python3
"""Every copy of toxcore must save at most 2080 nodes of the DHT, each once, in a section the next start loads whole.

KHANDAQ (DHT save). The save of the DHT is that of TokTok c-toxcore since 03accfd9ca and 2f1b711a9c: dht_size and
dht_save gather the same nodes through one function, the close list, then the clients of the fake friends that the
close list or an earlier friend did not give, then the loaded nodes not given yet while fewer than MAX_SAVED_DHT_NODES
(2080) were. Before, a start that reached no node outside the LAN kept its loaded nodes, and its save held them again
with the same nodes after them. And dht_save packs the nodes one at a time: pack_nodes takes the room it may fill as a
uint16_t, and the room of 1024 nodes or more at once wrapped and cut the save short. The format of the save does not
change. And dht_load passes the nodes section to unpack_nodes, which takes its length as a uint16_t: a section of
more than 65535 bytes (from 1286 IPv6 or 1681 IPv4 nodes on) loads none of its nodes or only some, so dht_size and
dht_save leave out a node that would make the section longer, in the order they gather the nodes.

Every client runs the DHT, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore/DHT.c and both amalgamations;
- iOS: local_pod_repo/toxcore (DHT.m, the same bytes as the desktop's DHT.c);
- Android: patches/apply_khandaq_dht_save.py, run by circle_scripts/deps.sh on the cloned toxcore for each of the 4
  ABIs;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the last part of the change, or a Mac built on a kept prefix
  ships without it.

This check holds the iOS DHT.m to the bytes of the desktop DHT.c, and dht_size, dht_save and dht_load of both
amalgamations to the text of DHT.c; holds the text of the change, as the Android script carries it, and the lines that
make it work in every copy; proves that the Android script turns the desktop file without the change into exactly the
desktop file; and keeps the toxcore test that runs it on a DHT of its own (auto_tests/khandaq_dht_save_test.c) in the
desktop build, and the name of the change in the version the macOS build stamps its toxcore with.

    scripts/check-dht-save.py
    scripts/check-dht-save.py --self-test    # every check must catch the mutant made for it (CI)
"""
from __future__ import annotations

import ast
import difflib
import hashlib
import re
import subprocess
import sys
import tempfile
from collections.abc import Callable
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

DESKTOP_FILE = "khandaq-desktop/buildscripts/toxcore/toxcore/DHT.c"
IOS_FILE = "khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore/DHT.m"
AMALGAMATION_DIR = "khandaq-desktop/buildscripts/toxcore/amalgamation"
AMALGAMATIONS = (
    ("desktop amalgamation", f"{AMALGAMATION_DIR}/toxcore_amalgamation.c"),
    ("desktop amalgamation (no toxav)", f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c"),
)
COPIES = (("desktop", DESKTOP_FILE),) + AMALGAMATIONS + (("iOS", IOS_FILE),)

# The functions of the save and the load, by the line that opens them, as each amalgamation must have them.
FUNCTIONS = (
    ("dht_size", "uint32_t dht_size(const DHT *dht)\n{\n"),
    ("dht_save", "void dht_save(const DHT *dht, uint8_t *data)\n{\n"),
    ("dht_load", "int dht_load(DHT *dht, const uint8_t *data, uint32_t length)\n{\n"),
)

ANDROID_SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_dht_save.py"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
ANDROID_RUN = "python3 /root/work/patches/apply_khandaq_dht_save.py toxcore || exit 1"
MARKER = "KHANDAQ (DHT save)"

MACOS_DEPS = "scripts/build-macos-deps.sh"
# The name of the last part of the change in that version: each part takes a new one, so a kept prefix is rebuilt.
STAMP = "dht-save-cap"

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TEST = (f"{TEST_DIR}/khandaq_dht_save_test.c", "auto_test(khandaq_dht_save)")

# (what, constant name without ORIG_ or REPL_), in the order the Android script makes them
EDITS = (
    ("dht_size and the gathering of the nodes to save", "SIZE"),
    ("dht_save writes what dht_size counted, one node at a time", "SAVE"),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
ESSENTIALS = (
    ("dht_size counts the nodes dht_save gathers",
     "    dht_save_gather(dht, cb_dht_save_size_only, &nodes_packed_size);\n"),
    ("dht_save gathers its nodes as dht_size counts them", "    dht_save_gather(dht, cb_dht_save, &cb_ctx);\n"),
    ("a loaded node is saved only while fewer than MAX_SAVED_DHT_NODES were",
     "    for (uint32_t i = 0; i < dht->loaded_num_nodes && entries < MAX_SAVED_DHT_NODES; ++i) {\n"),
    ("a loaded node the close list or a fake friend gave is not saved again",
     "        if (node_in_dht_lists(dht, num_saved_friends, &dht->loaded_nodes_list[i])) {\n"),
    ("a loaded node is saved once",
     "        if (node_in_list(dht->loaded_nodes_list, i, &dht->loaded_nodes_list[i])) {\n"),
    ("a fake friend's client the close list or an earlier friend gave is not saved again",
     "    if (node_in_dht_lists(dht, friend_index, &node)) {\n"),
    ("the nodes are packed one at a time",
     "        const int packed = pack_nodes(dht->log, data + packed_nodes_length, PACKED_NODE_SIZE_IP6, "
     "&clients[i], 1);\n"),
    ("a node is saved only while the nodes section stays within what dht_load reads",
     "    if (node_size <= 0 || *packed_size + (uint32_t)node_size > UINT16_MAX) {\n"),
    ("dht_size counts only the nodes that fit in the section", "    dht_save_node_fits(packed_size, ipport);\n"),
    ("dht_save keeps only the nodes that fit in the section",
     "    if (!dht_save_node_fits(&cb_ctx->packed_size, ipport)) {\n"),
)

Read = Callable[[str], "str | None"]
# (what, original, changed) of each edit, in the order the script makes them
Edits = list[tuple[str, str, str]]


def script_constants(text: str, names: tuple[str, ...], rel: str) -> dict[str, str]:
    """The string constants `names` of the Android patch script, without running it."""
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


def edits_of(read: Read) -> Edits:
    text = read(ANDROID_SCRIPT)
    if text is None:
        raise ValueError(f"{ANDROID_SCRIPT} is missing")
    names = tuple(f"{kind}_{name}" for _what, name in EDITS for kind in ("ORIG", "REPL"))
    constants = script_constants(text, names, ANDROID_SCRIPT)
    return [(what, constants[f"ORIG_{name}"], constants[f"REPL_{name}"]) for what, name in EDITS]


def without_change(label: str, text: str, edits: Edits) -> tuple[str, list[str]]:
    """`text` with the edits taken out, last first, and what was not there as the script makes it."""
    problems = []
    for what, original, changed in reversed(edits):
        count = text.count(changed)
        if count != 1:
            problems.append(f"{label}: {what} differs from the Android script (found {count} copies of its text)")
            continue
        text = text.replace(changed, original)
    return text, problems


def check_copy(label: str, text: str, edits: Edits) -> list[str]:
    problems = []
    for what, line in ESSENTIALS:
        if text.count(line) != 1:
            problems.append(f"{label}: {what}: expected once, found {text.count(line)} time(s)")
    return problems + without_change(label, text, edits)[1]


def function_text(text: str, opening: str) -> str | None:
    """The function that `opening` starts, to its closing brace at the start of a line; None if not there once."""
    if text.count(opening) != 1:
        return None
    start = text.index(opening)
    end = text.find("\n}\n", start)
    return None if end < 0 else text[start:end + 3]


def check_ios(read: Read) -> list[str]:
    desktop = read(DESKTOP_FILE)
    ios = read(IOS_FILE)
    if desktop is None or ios is None:
        return []
    if desktop != ios:
        def md5(text: str) -> str:
            return hashlib.md5(text.encode("utf-8", errors="surrogateescape")).hexdigest()
        return [f"iOS: {IOS_FILE} (md5 {md5(ios)}) is not the bytes of {DESKTOP_FILE} (md5 {md5(desktop)})"]
    return []


def check_amalgamations(read: Read) -> list[str]:
    desktop = read(DESKTOP_FILE)
    if desktop is None:
        return []
    problems = []
    for label, rel in AMALGAMATIONS:
        text = read(rel)
        if text is None:
            continue
        for name, opening in FUNCTIONS:
            want = function_text(desktop, opening)
            have = function_text(text, opening)
            if want is None:
                problems.append(f"desktop: {DESKTOP_FILE} has {name} not once")
            elif have is None:
                problems.append(f"{label}: {rel} has {name} not once")
            elif have != want:
                diff = [line.rstrip("\n") for line in difflib.unified_diff(
                    want.splitlines(keepends=True), have.splitlines(keepends=True), DESKTOP_FILE, rel, n=0)][2:8]
                problems.append(f"{label}: {name} differs from {DESKTOP_FILE}: " + " | ".join(diff))
    return problems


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
    return problems + check_ios(read) + check_amalgamations(read), desktop_ok


def check_wiring(read: Read) -> list[str]:
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    sites = deps.count(ANDROID_RUN)
    if sites != ANDROID_ABIS:
        return [f"Android: {ANDROID_DEPS} runs {ANDROID_SCRIPT} at {sites} site(s), expected one per ABI "
                f"({ANDROID_ABIS})"]
    return []


def check_macos_stamp(read: Read) -> list[str]:
    """The version the macOS build stamps its toxcore with names the change, so a kept prefix is rebuilt."""
    deps = read(MACOS_DEPS)
    if deps is None:
        return [f"macOS: {MACOS_DEPS} is missing"]
    versions = re.findall(r'"toxcore ([^" ]+)"', deps)
    if len(versions) != 1:
        return [f"macOS: {MACOS_DEPS} names toxcore {len(versions)} time(s), expected once"]
    if STAMP not in versions[0].split("+"):
        return [f"macOS: the toxcore version in {MACOS_DEPS} ({versions[0]}) does not name {STAMP}, so a Mac built on "
                "a kept prefix keeps its old toxcore"]
    return []


def check_test(read: Read) -> list[str]:
    problems = []
    test, entry = TEST
    if read(test) is None:
        problems.append(f"toxcore test: {test} is missing")
    if entry not in [line.strip() for line in (read(TEST_LIST) or "").splitlines()]:
        problems.append(f"toxcore test: {TEST_LIST} does not build and run {entry}")
    return problems


def check_android_script(read: Read, edits: Edits) -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop file without the change into it."""
    desktop = read(DESKTOP_FILE) or ""
    original, problems = without_change("desktop", desktop, edits)
    if problems:
        return problems
    if MARKER in original:
        return ["Android: cannot take the change out of the desktop DHT.c to compare"]
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        (tree / "DHT.c").write_text(original, encoding="utf-8")
        script = Path(tmp) / Path(ANDROID_SCRIPT).name
        script.write_text(read(ANDROID_SCRIPT) or "", encoding="utf-8")
        result = subprocess.run([sys.executable, "-I", str(script), str(tree)], capture_output=True, text=True,
                                check=False)
        if result.returncode != 0:
            return [f"Android: {ANDROID_SCRIPT} failed on the desktop DHT.c without the change: "
                    f"{result.stderr.strip()}"]
        if (tree / "DHT.c").read_text(encoding="utf-8") != desktop:
            return ["Android: the script does not produce the desktop DHT.c, so Android would save the DHT otherwise"]
    return []


def read_from(root: Path) -> Read:
    """The files as their bytes say, line ends too, so iOS is held to the bytes of the desktop."""
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_bytes().decode("utf-8", errors="surrogateescape") if path.is_file() else None
    return read


def problems_of(read: Read) -> list[str]:
    edits = edits_of(read)
    problems, desktop_ok = check_copies(read, edits)
    if desktop_ok:
        problems += check_android_script(read, edits)
    return problems + check_wiring(read) + check_macos_stamp(read) + check_test(read)


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems = problems_of(read)
    if problems:
        print("FAIL: check-dht-save.py self-test: the files as they are do not pass:", file=sys.stderr)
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

    plain, no_toxav = (rel for _label, rel in AMALGAMATIONS)
    mutants = (
        ("iOS saves every loaded node",
         mutant(IOS_FILE,
                "    for (uint32_t i = 0; i < dht->loaded_num_nodes && entries < MAX_SAVED_DHT_NODES; ++i) {\n",
                "    for (uint32_t i = 0; i < dht->loaded_num_nodes; ++i) {\n"),
         "iOS:"),
        ("iOS saves its nodes under another section type, outside the change",
         mutant(IOS_FILE, "#define DHT_STATE_TYPE_NODES       4\n", "#define DHT_STATE_TYPE_NODES       5\n"), "iOS:"),
        ("the amalgamation saves a fake friend's client the close list gave",
         mutant(plain, "    if (node_in_dht_lists(dht, friend_index, &node)) {\n", "    if (false) {\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav packs all the nodes at once",
         mutant(no_toxav,
                "        const int packed = pack_nodes(dht->log, data + packed_nodes_length, PACKED_NODE_SIZE_IP6, "
                "&clients[i], 1);\n",
                "        const int packed = pack_nodes(dht->log, data, sizeof(Node_format) * cb_ctx.clients_num, "
                "clients, cb_ctx.clients_num);\n"),
         "desktop amalgamation (no toxav):"),
        ("the amalgamation loads the DHT otherwise",
         mutant(plain, "int dht_load(DHT *dht, const uint8_t *data, uint32_t length)\n{\n"
                       "    const uint32_t cookie_len = sizeof(uint32_t);\n",
                "int dht_load(DHT *dht, const uint8_t *data, uint32_t length)\n{\n"
                "    const uint32_t cookie_len = 4;\n"),
         "desktop amalgamation: dht_load differs"),
        ("the desktop saves a loaded node twice",
         mutant(DESKTOP_FILE, "        if (node_in_list(dht->loaded_nodes_list, i, &dht->loaded_nodes_list[i])) {\n",
                "        if (false) {\n"),
         "desktop:"),
        ("the desktop counts other nodes than it saves",
         mutant(DESKTOP_FILE, "    dht_save_gather(dht, cb_dht_save_size_only, &nodes_packed_size);\n", ""),
         "desktop:"),
        ("the Android script leaves dht_save as it was",
         mutant(ANDROID_SCRIPT, "    (ORIG_SAVE, REPL_SAVE),\n", ""), "Android:"),
        ("Android runs the script for 3 ABIs",
         mutant(ANDROID_DEPS, ANDROID_RUN, "true", ANDROID_ABIS), "Android:"),
        ("the desktop build drops the test",
         mutant(TEST_LIST, TEST[1], ""), "toxcore test:"),
        ("macOS keeps a toxcore built before the change",
         mutant(MACOS_DEPS, f"+{STAMP}", ""), "macOS:"),
        ("iOS saves a nodes section longer than dht_load reads",
         mutant(IOS_FILE, "    if (node_size <= 0 || *packed_size + (uint32_t)node_size > UINT16_MAX) {\n",
                "    if (node_size <= 0) {\n"),
         "iOS:"),
        ("the amalgamation without toxav counts the nodes that do not fit",
         mutant(no_toxav, "    dht_save_node_fits(packed_size, ipport);\n",
                "    *packed_size += packed_node_size(ipport->ip.family);\n"),
         "desktop amalgamation (no toxav):"),
        ("the Android script saves a nodes section longer than dht_load reads",
         mutant(ANDROID_SCRIPT, '"    if (node_size <= 0 || *packed_size + (uint32_t)node_size > UINT16_MAX) {\\n"',
                '"    if (node_size <= 0) {\\n"'),
         "desktop:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    if failed:
        print("FAIL: check-dht-save.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-dht-save.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    problems = problems_of(read_from(ROOT))
    if problems:
        print("A copy of toxcore does not save the DHT as dht_size counts it, at most MAX_SAVED_DHT_NODES nodes and "
              "each once, in a section dht_load reads whole:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"DHT save: {len(COPIES)} toxcore copies save at most MAX_SAVED_DHT_NODES nodes, each once, in a section "
          f"dht_load reads whole and the bytes dht_size counts, iOS in the bytes of the desktop and the amalgamations "
          f"with its dht_size, dht_save and dht_load, as does the Android build ({ANDROID_ABIS} ABIs); macOS rebuilds "
          "its toxcore for it; the toxcore test is in")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-dht-save.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
