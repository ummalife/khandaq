#!/usr/bin/env python3
"""Every copy of toxcore must not announce itself to its own DHT node, nor take it as a path node once one is held.

KHANDAQ (onion self). A response to an announce request lists the nodes closest to the key that its node knows, up
to four, and our own DHT node may be among them. client_ping_nodes() asked every node so listed that its list did
not hold yet, our own included: the request went out over a path of three nodes and came back to us, we answered
it, and our answer put our own node into the announce list and among the path nodes, so that later requests and
hops of our own paths went to ourselves as well. Now client_ping_nodes() skips our own DHT node, by its key, for the
announce list, and onion_add_path_node() does not take it once a path node is held, so no path of ours goes through
it and no announce of ours goes to it from the path nodes; a node whose only node is itself, as a relay alone with
clients over TCP only, still takes itself as its first path node, as with no path node it never goes online. A
search for a friend may still ask our own node: in a network of two nodes, our node alone holds the friend's
announce. Every other node is asked as before, and nothing changes on the wire.

Every client announces itself and looks for its friends over the onion, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore/onion_client.c and both amalgamations;
- iOS: local_pod_repo/toxcore (onion_client.m);
- Android: patches/apply_khandaq_onion_self.py, run by circle_scripts/deps.sh on the cloned toxcore for each of the
  4 ABIs, after the gc sig key patch, and looked for by .github/workflows/android-native-so.yml; a library of
  Android has the change once its slices are built again by those steps and pinned;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change, as the Android script carries it, in every copy, and the lines that make it
work; proves that the Android script turns the desktop file without the change into exactly the desktop file; and
keeps the Android wiring, the toxcore test in the desktop build (auto_tests/onion_self_test.c) and the name of the
change in the version the macOS build stamps its toxcore with.

A built library is checked with --binary. A release build may drop toxcore's log lines, so no log text tells the
change; every copy holds a static text instead (kq_onion_self_marker, BINARY_MARKER), which does nothing at run time
and is read where our own node is skipped, so that no linker drops it (--gc-sections, -dead_strip). A library built
from a tree with the change holds it, and one built without it does not. The files to give it: libtoxcore.2.dylib in
Khandaq.app/Contents/Frameworks (macOS), libtoxcore.so.2 in lib/ of the portable bundle and the .deb (Linux),
libtoxcore.dll beside khandaq.exe (Windows), each slice of libjni-c-toxcore.so (Android), and the executable of the
app in the archive or the .ipa, which links toxcore in (iOS; a Debug build puts it in Khandaq.debug.dylib).

    scripts/check-onion-self.py
    scripts/check-onion-self.py --self-test    # every check must catch the mutant made for it (CI)
    scripts/check-onion-self.py --binary FILE...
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
DESKTOP_FILES = {"onion_client.c": f"{DESKTOP_DIR}/onion_client.c"}
IOS_FILES = {"onion_client.c": f"{IOS_DIR}/onion_client.m"}
COPIES = (
    ("desktop", tuple(DESKTOP_FILES.values())),
    ("desktop amalgamation", (f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",)),
    ("desktop amalgamation (no toxav)", (f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",)),
    ("iOS", tuple(IOS_FILES.values())),
)

SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_onion_self.py"
MARKER = "KHANDAQ (onion self)"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_onion_self.py toxcore || exit 1"
PREVIOUS_RUN = "python3 /root/work/patches/apply_khandaq_gc_sig_key.py toxcore || exit 1"
# The clone of toxcore that starts the steps of each ABI in deps.sh.
TOXCORE_CLONE = re.compile(r"^cd \$_s_;git clone \S+ c-toxcore$", re.MULTILINE)
NATIVE_WORKFLOW = ".github/workflows/android-native-so.yml"
NATIVE_WIRING = "grep -c apply_khandaq_onion_self.py /root/work/circle_scripts/deps.sh"
NATIVE_LOOK = f"grep -q '{MARKER}' \"$tree/toxcore/onion_client.c\""

# The text of the marker: in every copy once, and in every library built from one.
BINARY_MARKER = "khandaq-onion-self-1"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMPS = ("onion-self",)

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TESTS = ((f"{TEST_DIR}/onion_self_test.c", "auto_test(onion_self)"),)

# The edits of the Android script, by file: (what, constant of the original text, constant of the changed text).
EDITS = (
    ("onion_client.c", "our own DHT node is a path node only while no path node is held", "ORIG_PATH", "REPL_PATH"),
    ("onion_client.c", "the announce list asks a node a response lists only when it is not our own DHT node",
     "ORIG_PING", "REPL_PING"),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
OWN_NODE = "        if (num == 0 && pk_equal(nodes[i].public_key, dht_get_self_public_key(onion_c->dht))) {\n"
SKIPPED = ("            (void)*(const volatile char *)kq_onion_self_marker;\n"
           "            continue;\n"
           "        }\n")
OWN_PATH_NODE = ("    if (onion_c->path_nodes_index != 0 && pk_equal(public_key, "
                 "dht_get_self_public_key(onion_c->dht))) {\n"
                 "        return -1;\n"
                 "    }\n")
ESSENTIALS = (
    ("our own DHT node is told by its key, for the announce list alone", OWN_NODE),
    ("the marker is read where our own node is skipped, so that no linker drops it, and the node is skipped",
     SKIPPED),
    ("the text that tells a library built with the change (--binary)",
     f"            __attribute__((used)) static const char kq_onion_self_marker[] = \"{BINARY_MARKER}\";\n"),
    ("our own DHT node, told by its key, is turned away as a path node once one is held", OWN_PATH_NODE),
)

# In client_ping_nodes() the check is in the loop over the nodes listed, before a node is asked, and in
# onion_add_path_node() before a node is stored: (what, function head, the line that comes first, the line after it).
PING_HEAD = "static int client_ping_nodes(Onion_Client *onion_c, "
NODE_LOOP = "    for (uint32_t i = 0; i < num_nodes; ++i) {\n"
REQUEST = ("                client_send_announce_request(onion_c, num, &nodes[i].ip_port, nodes[i].public_key, "
           "nullptr, -1);\n")
PATH_HEAD = "static int onion_add_path_node(Onion_Client *onion_c, "
PATH_STORE = "    onion_c->path_nodes[onion_c->path_nodes_index % MAX_PATH_NODES].ip_port = *ip_port;\n"
ORDER = (
    ("our own node is told in the loop over the nodes a response lists", PING_HEAD, NODE_LOOP, OWN_NODE),
    ("our own node is skipped before a node is asked", PING_HEAD, OWN_NODE, REQUEST),
    ("our own node is turned away before a path node is stored", PATH_HEAD, OWN_PATH_NODE, PATH_STORE),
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
            problems.append(f"{label}: {what} differs from the Android script (found {text.count(changed)} "
                            "copies of its text)")
        if original in text.replace(changed, ""):
            problems.append(f"{label}: {what} is still as toxcore had it")
    for what, head, first, later in ORDER:
        start = text.find(head)
        at = text.find(first, start) if start >= 0 else -1
        after = text.find(later, start) if start >= 0 else -1
        if not 0 <= start < at < after:
            problems.append(f"{label}: {what}: not so in the text")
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
    """deps.sh runs the Android script once for every ABI, after the gc sig key patch, and the native workflow
    counts it and looks for its text in onion_client.c of every patched tree."""
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    sites = deps.count(RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the onion self patch at {sites} site(s), expected one per "
                        f"ABI ({ANDROID_ABIS})")
    # The steps of an ABI start where it clones toxcore and end where the next one does: the run goes once in each,
    # after the gc sig key patch of the same ABI, so that the slices of a build carry both.
    starts = [found.start() for found in TOXCORE_CLONE.finditer(deps)]
    if len(starts) != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} clones toxcore {len(starts)} time(s), expected one per ABI "
                        f"({ANDROID_ABIS})")
    for k, start in enumerate(starts):
        steps = deps[start:starts[k + 1] if k + 1 < len(starts) else len(deps)]
        runs, previous = steps.count(RUN), steps.count(PREVIOUS_RUN)
        if runs != 1 or previous != 1:
            problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the onion self patch {runs} time(s) and "
                            f"the gc sig key patch {previous} time(s), expected once each")
        elif steps.index(RUN) < steps.index(PREVIOUS_RUN):
            problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the onion self patch before its gc sig "
                            "key patch")
    workflow = read(NATIVE_WORKFLOW) or ""
    if NATIVE_WIRING not in workflow or NATIVE_LOOK not in workflow:
        problems.append(f"Android: {NATIVE_WORKFLOW} does not count the onion self patch in deps.sh and look for "
                        "it in onion_client.c of the patched trees")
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
    """The Android script, run as deps.sh runs it, turns the desktop file without the change into it."""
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
        result = subprocess.run([sys.executable, "-I", str(ROOT / SCRIPT), str(tree)], capture_output=True,
                                text=True, check=False)
        if result.returncode != 0:
            return [f"Android: {SCRIPT} failed on the desktop file without the change: {result.stderr.strip()}"]
        return [f"Android: {SCRIPT} does not produce the desktop {name}, so a node on Android would announce "
                "itself to its own node, take it as a path node, or ask otherwise"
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
        print(f"{missing} of {len(paths)} file(s) were not built with the onion self change")
        return 1
    print(f"onion self: all {len(paths)} file(s) were built with the change")
    return 0


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems, _edits, _desktop_ok = problems_of(read)
    if problems:
        print("FAIL: check-onion-self.py self-test: the files as they are do not pass:", file=sys.stderr)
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

    def doubled_run(rel: str) -> Read:
        """deps.sh whose first ABI runs the onion self patch twice and whose second does not run it."""
        original = read(rel) or ""
        first = original.index(RUN)
        second = original.index(RUN, first + len(RUN))
        changed = (original[:first] + RUN + " ; " + original[first:second] + "true"
                   + original[second + len(RUN):])
        return lambda path: changed if path == rel else read(path)

    def moved_run(rel: str) -> Read:
        """deps.sh with its first onion self run moved before the gc sig key run of its ABI."""
        original = read(rel) or ""
        without = original.replace(RUN, "true", 1)
        changed = without.replace(PREVIOUS_RUN, RUN + " ; " + PREVIOUS_RUN, 1)
        return lambda path: changed if path == rel else read(path)

    def moved(rel: str, block: str, after: str) -> Read:
        """`rel` with `block` taken out and put back after `after`, each once in it."""
        original = read(rel) or ""
        if original.count(block) != 1 or original.count(after) != 1:
            raise AssertionError(f"self-test: `{block.strip()}` or `{after.strip()}` is not once in {rel}")
        changed = original.replace(block, "", 1).replace(after, after + block, 1)
        return lambda path: changed if path == rel else read(path)

    (_name, _what, _original, path_changed), (_name, _what, _original, ping_changed) = changes(read)
    block = ping_changed[ping_changed.index("        /* " + MARKER):
                         ping_changed.index("        if (!lan_ips_accepted) {\n")]
    path_block = path_changed[path_changed.index("    /* " + MARKER):
                              path_changed.index("    for (unsigned int i = 0; i < MAX_PATH_NODES; ++i) {\n")]
    mutants = (
        ("iOS announces itself to its own node", mutant(IOS_FILES["onion_client.c"], block, ""), "iOS:"),
        ("the desktop skips its own node only after asking it",
         moved(DESKTOP_FILES["onion_client.c"], block, REQUEST), "desktop:"),
        ("the amalgamation tells its own node by its long-term key",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c", OWN_NODE,
                OWN_NODE.replace("dht_get_self_public_key(onion_c->dht)", "nc_get_self_public_key(onion_c->c)")),
         "desktop amalgamation:"),
        ("the amalgamation without toxav asks its own node all the same",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c", SKIPPED,
                SKIPPED.replace("            continue;\n", "")), "desktop amalgamation (no toxav):"),
        ("iOS skips its own node for the searches of its friends too, so two nodes alone never find each other",
         mutant(IOS_FILES["onion_client.c"], OWN_NODE, OWN_NODE.replace("num == 0 && ", "")), "iOS:"),
        ("the desktop skips its own node for the searches of its friends alone",
         mutant(DESKTOP_FILES["onion_client.c"], OWN_NODE, OWN_NODE.replace("num == 0", "num != 0")), "desktop:"),
        ("the desktop does not read the marker, so a linker may drop it",
         mutant(DESKTOP_FILES["onion_client.c"], "            (void)*(const volatile char *)kq_onion_self_marker;\n",
                ""), "desktop:"),
        ("iOS names another marker",
         mutant(IOS_FILES["onion_client.c"], f"\"{BINARY_MARKER}\";", "\"khandaq-onion-self\";"), "iOS:"),
        ("the Android script makes another text than the copies",
         mutant(SCRIPT, '"            continue;\\n"', '"            break;\\n"'), "desktop:"),
        ("the desktop takes its own node as a path node", mutant(DESKTOP_FILES["onion_client.c"], path_block, ""),
         "desktop:"),
        ("the amalgamation without toxav tells a path node of its own by its long-term key",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c", OWN_PATH_NODE,
                OWN_PATH_NODE.replace("dht_get_self_public_key(onion_c->dht)",
                                      "nc_get_self_public_key(onion_c->c)")),
         "desktop amalgamation (no toxav):"),
        ("the amalgamation takes its own node as a path node all the same",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c", OWN_PATH_NODE,
                OWN_PATH_NODE.replace("        return -1;\n", "")), "desktop amalgamation:"),
        ("iOS turns its own node away only after storing it as a path node",
         moved(IOS_FILES["onion_client.c"], path_block, PATH_STORE), "iOS:"),
        ("the desktop turns its own node away with no path node held too, so a relay alone never goes online",
         mutant(DESKTOP_FILES["onion_client.c"], OWN_PATH_NODE,
                OWN_PATH_NODE.replace("onion_c->path_nodes_index != 0 && ", "")), "desktop:"),
        ("iOS turns its own node away only while it holds no path node",
         mutant(IOS_FILES["onion_client.c"], OWN_PATH_NODE, OWN_PATH_NODE.replace("!= 0", "== 0")), "iOS:"),
        ("the macOS build keeps a toxcore without the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[0]}", ""), "macOS:"),
        ("the desktop build drops the test", mutant(TEST_LIST, TESTS[0][1], ""), "toxcore test:"),
        ("Android does not run the patch for one ABI", mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("Android runs the patch twice for one ABI and not for another", doubled_run(ANDROID_DEPS), "Android:"),
        ("Android runs the patch before the gc sig key patch", moved_run(ANDROID_DEPS), "Android:"),
        ("an ABI of Android has no gc sig key patch", mutant(ANDROID_DEPS, PREVIOUS_RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("the native workflow does not look for the change in the patched trees",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOK, "true"), "Android:"),
        ("the native workflow does not count the patch in deps.sh", mutant(NATIVE_WORKFLOW, NATIVE_WIRING, "true"),
         "Android:"),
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
        print("FAIL: check-onion-self.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-onion-self.py self-test, {len(mutants)} mutants caught, --binary tells a file without the "
          "change")
    return 0


def main() -> int:
    problems, edits, desktop_ok = problems_of(read_from(ROOT))
    if desktop_ok:
        problems += check_android_script(edits)

    if problems:
        print("A copy of toxcore announces itself to its own DHT node or takes it as a path node:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"onion self: {len(COPIES)} toxcore copies skip their own DHT node for the announce list, before a node a "
          f"response lists is asked, and take it as a path node only while they hold none; the Android script "
          f"makes the same text and deps.sh runs it for the {ANDROID_ABIS} ABIs, the toxcore test is in, and macOS "
          f"rebuilds a kept toxcore ({'+'.join(MACOS_STAMPS)})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:2] == ["--binary"] and sys.argv[2:]:
        sys.exit(check_binaries(sys.argv[2:]))
    if sys.argv[1:]:
        print("usage: check-onion-self.py [--self-test | --binary FILE...]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
