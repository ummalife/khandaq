#!/usr/bin/env python3
"""Every copy of toxcore counts the alive packets of each friend, in the same text, and Android builds it too.

KHANDAQ (docs/NETWORK.md rule 69). The toxcore of every client sends each friend it is linked with a PACKET_ID_ALIVE
every FRIEND_PING_INTERVAL (8 s), whatever else the client sends. Each copy counts those of each friend, over all of
the friend's links: one counter of friend_connection, raised where toxcore reads an alive packet, and its getter, 0
for a connection that is not there. tox_khandaq_friend_get_alive_received() reads the count under the lock of the tox,
and gives 0 with TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND for a friend number that is no friend; the count wraps around.
Nothing changes on the wire.

The copies, and who reads the count:
- desktop: buildscripts/toxcore/toxcore/friend_connection.{c,h} and tox.{c,h}, and both amalgamations; the desktop's
  toxcore tests khandaq_alive_received and khandaq_quiet_links read it, the desktop client does not;
- iOS: local_pod_repo/toxcore (friend_connection.m and .h, tox.m and tox.h); objcTox reads it at a return;
- Android: patches/apply_khandaq_alive_count.py, run by circle_scripts/deps.sh on the cloned toxcore for each of the 4
  ABIs, after the onion self patch and before the quiet links patch, and looked for by
  .github/workflows/android-native-so.yml; the JNI library reads the count of a friend, -1 without a tox or for a
  friend number that is no friend, and test/tox_use_wrappers.txt lists the call. A library of Android has it once
  its slices are built again by those steps and pinned. No Java declares the native before that:
  scripts/check-jni-symbols.py holds each native that Java declares to the pinned slices;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change, as the Android script carries it, in every copy, and the lines that make it
work; proves that the Android script turns the desktop files without the change into exactly the desktop files; and
keeps the Android wiring, the toxcore test in the desktop build (auto_tests/khandaq_alive_received_test.c), the run
of that test on Android's toxcore (jni-c-toxcore/test/run_quiet_links_test.sh, from design/check.sh) and the name of
the change in the version the macOS build stamps its toxcore with.

A built library is checked with --binary: toxcore's library exports the call by its name, and the JNI library of
Android, which links toxcore in, exports it and the wrapper Java is to call; nothing strips those names, as the dynamic
symbols stay. The files to give it: each slice of libjni-c-toxcore.so (Android), and libtoxcore.2.dylib (macOS),
libtoxcore.so.2 (Linux) or libtoxcore.dll (Windows). The executable of the iOS app links toxcore in and keeps no
names to look for.

    scripts/check-alive-count.py
    scripts/check-alive-count.py --self-test    # every check must catch the mutant made for it (CI)
    scripts/check-alive-count.py --binary FILE...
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
DESKTOP_FILES = {
    "friend_connection.h": f"{DESKTOP_DIR}/friend_connection.h",
    "friend_connection.c": f"{DESKTOP_DIR}/friend_connection.c",
    "tox.h": f"{DESKTOP_DIR}/tox.h",
    "tox.c": f"{DESKTOP_DIR}/tox.c",
}
IOS_FILES = {
    "friend_connection.h": f"{IOS_DIR}/friend_connection.h",
    "friend_connection.c": f"{IOS_DIR}/friend_connection.m",
    "tox.h": f"{IOS_DIR}/tox.h",
    "tox.c": f"{IOS_DIR}/tox.m",
}
COPIES = (
    ("desktop", tuple(DESKTOP_FILES.values())),
    ("desktop amalgamation", (f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",)),
    ("desktop amalgamation (no toxav)", (f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",)),
    ("iOS", tuple(IOS_FILES.values())),
)

SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_alive_count.py"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_alive_count.py toxcore || exit 1"
PREVIOUS_RUN = "python3 /root/work/patches/apply_khandaq_onion_self.py toxcore || exit 1"
NEXT_RUN = "python3 /root/work/patches/apply_khandaq_quiet_links.py toxcore || exit 1"
# The clone of toxcore that starts the steps of each ABI in deps.sh.
TOXCORE_CLONE = re.compile(r"^cd \$_s_;git clone \S+ c-toxcore$", re.MULTILINE)
NATIVE_WORKFLOW = ".github/workflows/android-native-so.yml"
NATIVE_WIRING = (
    "grep -c apply_khandaq_alive_count.py /root/work/circle_scripts/deps.sh",
    '[ "$alive_count_sites" -eq 4 ]',
)
NATIVE_LOOK = ("for g in friend_connection.h friend_connection.c tox.h tox.c; do\n"
               "              if grep -q 'alive_received' \"$tree/toxcore/$g\"; then\n")

JNI = "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c"
WRAPPER = ("JNIEXPORT jlong JNICALL\n"
           "Java_com_zoffcc_applications_trifa_MainActivity_tox_1khandaq_1friend_1get_1alive_1received(JNIEnv *env, "
           "jobject thiz,\n"
           "        jlong friend_number)\n"
           "{\n"
           "    TRACE_LOGGER();\n"
           "\n"
           "    TOX_TAKE(tox);\n"
           "    if(tox == NULL)\n"
           "    {\n"
           "        return (jlong) - 1;\n"
           "    }\n"
           "\n"
           "    TOX_ERR_FRIEND_QUERY error;\n"
           "    const uint32_t received = tox_khandaq_friend_get_alive_received(tox, (uint32_t)friend_number, &error);\n"
           "    if(error != TOX_ERR_FRIEND_QUERY_OK)\n"
           "    {\n"
           "        return (jlong) - 1;\n"
           "    }\n"
           "\n"
           "    return (jlong)received;\n"
           "}\n")
WRAPPERS_LIST = "khandaq-android-trifa/jni-c-toxcore/test/tox_use_wrappers.txt"
LISTED = "tox_1khandaq_1friend_1get_1alive_1received -1\n"

# The names a built library holds: toxcore's call, and the wrapper of Android's JNI library, which every JNI library
# of the app tells by the names of its wrappers.
BINARY_NAME = "tox_khandaq_friend_get_alive_received"
BINARY_WRAPPER = "Java_com_zoffcc_applications_trifa_MainActivity_tox_1khandaq_1friend_1get_1alive_1received"
JNI_PREFIX = "Java_com_zoffcc_applications_trifa_MainActivity_"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMPS = ("alive-count",)

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TESTS = ((f"{TEST_DIR}/khandaq_alive_received_test.c", "auto_test(khandaq_alive_received)"),)
ANDROID_TEST = "khandaq-android-trifa/jni-c-toxcore/test/run_quiet_links_test.sh"
ANDROID_TEST_BUILDS = 'TESTS="khandaq_alive_received khandaq_quiet_links"\n'
DESIGN_CHECK = "design/check.sh"
ANDROID_TEST_RUN = 'bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_quiet_links_test.sh"'

# The edits of the Android script, by file and in the order it makes them: (file, what, constant of the original
# text, constant of the changed text).
EDITS = (
    ("friend_connection.h", "the declaration of the getter of the count", "ORIG_CONN_H", "REPL_CONN_H"),
    ("friend_connection.c", "the counter of each friend connection", "ORIG_COUNTER", "REPL_COUNTER"),
    ("friend_connection.c", "the counter raised where an alive packet is read", "ORIG_RAISE", "REPL_RAISE"),
    ("friend_connection.c", "the getter of the count", "ORIG_GETTER", "REPL_GETTER"),
    ("tox.h", "the call in toxcore's API", "ORIG_TOX_H", "REPL_TOX_H"),
    ("tox.c", "the call, which reads the count under the lock", "ORIG_TOX_C", "REPL_TOX_C"),
)

# The lines the change works by, each once in every copy. The text check below holds every copy to the Android
# script; these hold both to what the change is, should the two ever be cut down together.
COUNTER = "    uint32_t alive_received;\n"
RAISE = ("        friend_con->ping_lastrecv = mono_time_get(fr_c->mono_time);\n"
         "        ++friend_con->alive_received;\n"
         "        return 0;\n")
NO_CONNECTION = ("    if (friend_con == nullptr) {\n"
                 "        return 0;\n"
                 "    }\n"
                 "\n"
                 "    return friend_con->alive_received;\n")
READ = ("    const uint32_t received = friend_con_alive_received(tox->m->fr_c, "
        "tox->m->friendlist[friend_number].friendcon_id);\n")
NOT_FOUND = ("        SET_ERROR_PARAMETER(error, TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND);\n"
             "        return 0;\n"
             "    }\n"
             "\n" + READ)
FOUND = ("    tox_unlock(tox);\n"
         "    SET_ERROR_PARAMETER(error, TOX_ERR_FRIEND_QUERY_OK);\n"
         "    return received;\n")
DECLARED = ("uint32_t tox_khandaq_friend_get_alive_received(const Tox *tox, uint32_t friend_number,\n"
            "        Tox_Err_Friend_Query *error);\n")
ESSENTIALS = (
    ("each friend connection has a counter of 32 bits, which wraps around", COUNTER),
    ("an alive packet of the friend raises the counter where toxcore reads it", RAISE),
    ("the getter gives 0 for a connection that is not there", NO_CONNECTION),
    ("a friend number that is no friend reads 0, with TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND", NOT_FOUND),
    ("the count of a friend reads with TOX_ERR_FRIEND_QUERY_OK", FOUND),
    ("the call is in toxcore's API", DECLARED),
)

# In tox_khandaq_friend_get_alive_received() the count is read under the lock of the tox: (what, function head, the
# line that comes first, the line after it), both before the end of the function.
TOX_HEAD = ("uint32_t tox_khandaq_friend_get_alive_received(const Tox *tox, uint32_t friend_number,\n"
            "        Tox_Err_Friend_Query *error)\n"
            "{\n")
LOCK = "    tox_lock(tox);\n"
UNLOCK = "    tox_unlock(tox);\n"
ORDER = (
    ("the tox is locked before the friend is looked for and the count read", TOX_HEAD, LOCK, READ),
    ("the tox is let go only after the count was read", TOX_HEAD, READ, UNLOCK),
)

Read = Callable[[str], "str | None"]
Change = tuple[str, str, str, str]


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


def changes(read: Read) -> list[Change]:
    """(file, what, original, changed) of each change the Android script makes, in the order it makes them."""
    text = read(SCRIPT)
    if text is None:
        raise ValueError(f"{SCRIPT} is missing")
    names = tuple(name for _file, _what, orig, repl in EDITS for name in (orig, repl))
    constants = script_constants(text, names, SCRIPT)
    return [(name, what, constants[orig], constants[repl]) for name, what, orig, repl in EDITS]


def check_copy(label: str, text: str, edits: list[Change]) -> list[str]:
    problems = []
    for what, line in ESSENTIALS:
        if text.count(line) != 1:
            problems.append(f"{label}: {what}: expected once, found {text.count(line)} time(s)")
    for _name, what, _original, changed in edits:
        if text.count(changed) != 1:
            problems.append(f"{label}: {what} differs from the Android script (found {text.count(changed)} "
                            "copies of its text)")
    for what, head, first, later in ORDER:
        start = text.find(head)
        end = text.find("\n}\n", start) if start >= 0 else -1
        at = text.find(first, start) if start >= 0 else -1
        after = text.find(later, at) if at >= 0 else -1
        if not 0 <= start < at < after < end:
            problems.append(f"{label}: {what}: not so in the text")
    return problems


def check_copies(read: Read, edits: list[Change]) -> tuple[list[str], bool]:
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
    """deps.sh runs the Android script once for every ABI, after the onion self patch and before the quiet links
    patch, the native workflow counts it and looks for its text in the patched trees, and the JNI library reads the
    count for a friend, listed among the calls that take the tox."""
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    sites = deps.count(RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the alive count patch at {sites} site(s), expected one per "
                        f"ABI ({ANDROID_ABIS})")
    # The steps of an ABI start where it clones toxcore and end where the next one does: the run goes once in each,
    # between the onion self patch and the quiet links patch of the same ABI, so that the slices of a build carry
    # all three and the quiet links patch finds the count its test reads.
    starts = [found.start() for found in TOXCORE_CLONE.finditer(deps)]
    if len(starts) != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} clones toxcore {len(starts)} time(s), expected one per ABI "
                        f"({ANDROID_ABIS})")
    for k, start in enumerate(starts):
        steps = deps[start:starts[k + 1] if k + 1 < len(starts) else len(deps)]
        runs, previous, following = steps.count(RUN), steps.count(PREVIOUS_RUN), steps.count(NEXT_RUN)
        if runs != 1 or previous != 1 or following != 1:
            problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the alive count patch {runs} time(s), the "
                            f"onion self patch {previous} time(s) and the quiet links patch {following} time(s), "
                            "expected once each")
        elif not steps.index(PREVIOUS_RUN) < steps.index(RUN) < steps.index(NEXT_RUN):
            problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} does not run the alive count patch after its "
                            "onion self patch and before its quiet links patch")
    workflow = read(NATIVE_WORKFLOW) or ""
    if any(line not in workflow for line in NATIVE_WIRING) or NATIVE_LOOK not in workflow:
        problems.append(f"Android: {NATIVE_WORKFLOW} does not count the alive count patch in deps.sh, stop unless it "
                        "runs 4 times, and look for it in the patched trees")
    if (read(JNI) or "").count(WRAPPER) != 1:
        problems.append(f"Android: {JNI} does not read the count once, as written here: under TOX_TAKE, and -1 "
                        "without a tox or for a friend number that is no friend")
    if LISTED not in (read(WRAPPERS_LIST) or "").replace("\r\n", "\n"):
        problems.append(f"Android: {WRAPPERS_LIST} does not list the read of the count among the calls that take "
                        "the tox")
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
    android_test = read(ANDROID_TEST)
    if android_test is None:
        problems.append(f"toxcore test: {ANDROID_TEST} is missing")
    elif ANDROID_TEST_BUILDS not in android_test.replace("\r\n", "\n"):
        problems.append(f"toxcore test: {ANDROID_TEST} does not build and run khandaq_alive_received on Android's "
                        "toxcore")
    if (read(DESIGN_CHECK) or "").count(ANDROID_TEST_RUN) != 1:
        problems.append(f"toxcore test: {DESIGN_CHECK} does not run the test on Android's toxcore once")
    return problems


def check_android_script(read: Read, edits: list[Change]) -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop files without the change into them."""
    desktop = {name: read(rel) or "" for name, rel in DESKTOP_FILES.items()}
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        for name, text in desktop.items():
            for edit_name, _what, original, changed in reversed(edits):
                if edit_name == name:
                    text = text.replace(changed, original)
            if "alive_received" in text:
                return [f"Android: cannot take the change out of the desktop {name} to compare"]
            (tree / name).write_bytes(text.encode("utf-8"))
        script = Path(tmp) / "script.py"
        script.write_bytes((read(SCRIPT) or "").encode("utf-8"))
        result = subprocess.run([sys.executable, "-I", str(script), str(tree)], capture_output=True, text=True,
                                check=False)
        if result.returncode != 0:
            return [f"Android: {SCRIPT} failed on the desktop files without the change: {result.stderr.strip()}"]
        return [f"Android: {SCRIPT} does not produce the desktop {name}, so Android's toxcore would count otherwise, "
                "or change more" for name, text in desktop.items()
                if (tree / name).read_bytes() != text.encode("utf-8")]


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> tuple[list[str], list[Change], bool]:
    try:
        edits = changes(read)
        problems: list[str] = []
    except ValueError as missing:
        # The copies are still held to the lines the change works by.
        edits, problems = [], [f"Android: {missing}"]
    found, desktop_ok = check_copies(read, edits)
    problems += found + check_wiring(read) + check_macos_stamp(read) + check_tests(read)
    return problems, edits, desktop_ok and bool(edits)


def check_binaries(paths: list[str]) -> int:
    """Whether each built library holds the call by its name, and a JNI library of Android its wrapper too."""
    name, wrapper, prefix = (text.encode("ascii") for text in (BINARY_NAME, BINARY_WRAPPER, JNI_PREFIX))
    missing = 0
    for path_name in paths:
        path = Path(path_name)
        if not path.is_file():
            print(f"  - {path_name}: no such file")
            missing += 1
            continue
        data = path.read_bytes()
        if name not in data:
            print(f"WITHOUT the change: {path_name}")
            missing += 1
        elif prefix in data and wrapper not in data:
            print(f"WITHOUT the read from Java: {path_name} (a JNI library with toxcore's count and no wrapper of it)")
            missing += 1
        else:
            print(f"WITH the change: {path_name}")
    if missing:
        print(f"{missing} of {len(paths)} file(s) were not built with the alive count change")
        return 1
    print(f"alive count: all {len(paths)} file(s) were built with the change")
    return 0


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems, edits, _desktop_ok = problems_of(read)
    if problems:
        print("FAIL: check-alive-count.py self-test: the files as they are do not pass:", file=sys.stderr)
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
        """deps.sh whose first ABI runs the alive count patch twice and whose second does not run it."""
        original = read(rel) or ""
        first = original.index(RUN)
        second = original.index(RUN, first + len(RUN))
        changed = (original[:first] + RUN + " ; " + original[first:second] + "true"
                   + original[second + len(RUN):])
        return lambda path: changed if path == rel else read(path)

    def moved_run(rel: str, anchor: str, after: bool) -> Read:
        """deps.sh with its first alive count run moved right before, or right after, the first `anchor`."""
        original = read(rel) or ""
        without = original.replace(RUN, "true", 1)
        moved = anchor + " ; " + RUN if after else RUN + " ; " + anchor
        changed = without.replace(anchor, moved, 1)
        return lambda path: changed if path == rel else read(path)

    raise_in_script = next(line for line in (read(SCRIPT) or "").splitlines()
                           if "++friend_con->alive_received;" in line)
    write_in_script = 'newline="\\n") as f:\n            f.write(src)\n'
    mutants = (
        ("iOS counts no alive packet",
         mutant(IOS_FILES["friend_connection.c"], RAISE, RAISE.replace("        ++friend_con->alive_received;\n", "")),
         "iOS:"),
        ("the desktop counts in 16 bits",
         mutant(DESKTOP_FILES["friend_connection.c"], COUNTER, COUNTER.replace("uint32_t", "uint16_t")), "desktop:"),
        ("the amalgamation reads a count for a connection that is not there",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c", NO_CONNECTION,
                NO_CONNECTION.replace("        return 0;\n", "        return 1;\n")), "desktop amalgamation:"),
        ("the amalgamation without toxav gives no error for a friend number that is no friend",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c", NOT_FOUND,
                NOT_FOUND.replace("TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND", "TOX_ERR_FRIEND_QUERY_OK")),
         "desktop amalgamation (no toxav):"),
        ("iOS reads the count with an error",
         mutant(IOS_FILES["tox.c"], FOUND, FOUND.replace("TOX_ERR_FRIEND_QUERY_OK", "TOX_ERR_FRIEND_QUERY_NULL")),
         "iOS:"),
        ("the desktop reads the count outside the lock of the tox",
         mutant(DESKTOP_FILES["tox.c"], TOX_HEAD + "    assert(tox != nullptr);\n" + LOCK,
                TOX_HEAD + "    assert(tox != nullptr);\n"), "desktop:"),
        ("iOS lets the tox go before it reads the count",
         mutant(IOS_FILES["tox.c"], READ + UNLOCK, UNLOCK + READ), "iOS:"),
        ("iOS has the call out of its API", mutant(IOS_FILES["tox.h"], DECLARED, ""), "iOS:"),
        ("the Android script makes another text than the copies",
         mutant(SCRIPT, raise_in_script, raise_in_script.replace("++friend_con->alive_received;",
                                                                 "friend_con->alive_received += 2;")), "desktop:"),
        ("the Android script is gone", lambda path: None if path == SCRIPT else read(path), "Android:"),
        ("the Android script ends each file it patches with a line more",
         mutant(SCRIPT, write_in_script, write_in_script.replace("f.write(src)", 'f.write(src + "\\n")')),
         "Android:"),
        ("the macOS build keeps a toxcore without the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[0]}", ""), "macOS:"),
        ("the desktop build drops the test", mutant(TEST_LIST, TESTS[0][1], ""), "toxcore test:"),
        ("the test on Android's toxcore leaves out the count",
         mutant(ANDROID_TEST, ANDROID_TEST_BUILDS, 'TESTS="khandaq_quiet_links"\n'), "toxcore test:"),
        ("the design checks do not run the test on Android's toxcore",
         mutant(DESIGN_CHECK, ANDROID_TEST_RUN, "true"), "toxcore test:"),
        ("Android does not run the patch for one ABI", mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("Android runs the patch twice for one ABI and not for another", doubled_run(ANDROID_DEPS), "Android:"),
        ("Android runs the patch before the onion self patch", moved_run(ANDROID_DEPS, PREVIOUS_RUN, False),
         "Android:"),
        ("Android runs the patch after the quiet links patch", moved_run(ANDROID_DEPS, NEXT_RUN, True), "Android:"),
        ("an ABI of Android has no onion self patch", mutant(ANDROID_DEPS, PREVIOUS_RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("an ABI of Android has no quiet links patch", mutant(ANDROID_DEPS, NEXT_RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("the native workflow does not count the patch in deps.sh",
         mutant(NATIVE_WORKFLOW, NATIVE_WIRING[0], "true"), "Android:"),
        ("the native workflow goes on with fewer runs than 4",
         mutant(NATIVE_WORKFLOW, NATIVE_WIRING[1], "true"), "Android:"),
        ("the native workflow does not look for the change in the patched trees",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOK, "true\n"), "Android:"),
        ("the JNI library reads a count for a friend number that is no friend",
         mutant(JNI, WRAPPER, WRAPPER.replace("    if(error != TOX_ERR_FRIEND_QUERY_OK)\n    {\n        return (jlong) - "
                                              "1;\n    }\n\n", "")), "Android:"),
        ("the JNI library reads without taking the tox",
         mutant(JNI, WRAPPER, WRAPPER.replace("    TOX_TAKE(tox);\n", "    Tox *tox = NULL;\n")), "Android:"),
        ("the calls that take the tox do not list the read of the count", mutant(WRAPPERS_LIST, LISTED, ""),
         "Android:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found, mutant_edits, desktop_ok = problems_of(mutant_read)
        if desktop_ok:
            found += check_android_script(mutant_read, mutant_edits)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    # The Android script, on the desktop files without the change, must make them.
    made = check_android_script(read, edits)
    if made:
        failed.append(f"the Android script does not make the desktop files: {made}")

    # --binary: a JNI library with both names and a toxcore library with the call pass; a JNI library with the call
    # and no wrapper, a file without the call and a missing one do not.
    with tempfile.TemporaryDirectory() as tmp:
        def file_with(name: str, *texts: str) -> str:
            path = Path(tmp) / name
            path.write_bytes(b"\0ELF\0" + b"\0".join(text.encode("ascii") for text in texts) + b"\0")
            return str(path)

        jni = file_with("jni", JNI_PREFIX + "init", BINARY_NAME, BINARY_WRAPPER)
        toxcore = file_with("toxcore", BINARY_NAME)
        no_wrapper = file_with("no-wrapper", JNI_PREFIX + "init", BINARY_NAME)
        old = file_with("old", JNI_PREFIX + "init", "tox_khandaq_drop_quiet_friend_links")
        with open(Path(tmp) / "out", "w", encoding="utf-8") as out:
            saved, sys.stdout = sys.stdout, out
            try:
                results = (check_binaries([jni, toxcore]), check_binaries([jni, no_wrapper]),
                           check_binaries([old]), check_binaries([str(Path(tmp) / "none")]))
            finally:
                sys.stdout = saved
        if results != (0, 1, 1, 1):
            failed.append(f"--binary: a JNI library and a toxcore library with the change, then one without the "
                          f"wrapper, one without the call and a missing file gave {results}, expected (0, 1, 1, 1)")

    if failed:
        print("FAIL: check-alive-count.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-alive-count.py self-test, {len(mutants) + 1} mutants caught, --binary tells a file without "
          "the change and a JNI library without the wrapper")
    return 0


def main() -> int:
    problems, edits, desktop_ok = problems_of(read_from(ROOT))
    if desktop_ok:
        problems += check_android_script(read_from(ROOT), edits)

    if problems:
        print("A copy of toxcore does not count the alive packets of each friend as the others do, or Android does "
              "not build it or read it:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"alive count: {len(COPIES)} toxcore copies count the alive packets of each friend, read under the lock, "
          f"0 and an error for a friend number that is no friend; the Android script makes the same text, deps.sh "
          f"runs it for the {ANDROID_ABIS} ABIs between the onion self and quiet links patches, the JNI library reads "
          f"it, the toxcore test is in and runs on Android's toxcore, and macOS rebuilds a kept toxcore "
          f"({'+'.join(MACOS_STAMPS)})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:2] == ["--binary"] and sys.argv[2:]:
        sys.exit(check_binaries(sys.argv[2:]))
    if sys.argv[1:]:
        print("usage: check-alive-count.py [--self-test | --binary FILE...]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
