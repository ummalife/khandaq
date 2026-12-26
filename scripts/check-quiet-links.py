#!/usr/bin/env python3
"""Every copy of toxcore can drop the links its friends have dropped by now, and Android builds it and calls it.

KHANDAQ (docs/NETWORK.md rule 70). A friend's toxcore drops our link once no alive packet of ours came for 32 s
(FRIEND_CONNECTION_TIMEOUT), and its drop does not always reach us: the packet that ends the link goes once, on a way
that may be gone. Back from a pause of the loop that long, an alive packet of the friend that waited in the socket
kept the link up on our side for 32 s more, while toxcore turned away the friend's new handshakes from the same DHT
key. tox_khandaq_drop_quiet_friend_links() first moves toxcore's clock as tox_iterate does, under the same lock, then
takes down each link that is up, with its crypto connection, and that no alive packet of ours went to for 32 s or
more, the way toxcore's timeout does: the packet that ends the link, then the status callbacks, which get the user
data given. A link still being made stays. Nothing changes on the wire.

The copies, and who calls the drop:
- desktop: buildscripts/toxcore/toxcore/friend_connection.{c,h} and tox.{c,h}, and both amalgamations; the desktop
  client does not call it;
- iOS: local_pod_repo/toxcore (friend_connection.m and .h, tox.m and tox.h); objcTox calls it after a pause;
- Android: patches/apply_khandaq_quiet_links.py, run by circle_scripts/deps.sh on the cloned toxcore for each of the
  4 ABIs, after the onion self patch, and looked for by .github/workflows/android-native-so.yml; the JNI library
  calls it with no user data, as it calls tox_iterate, for the native MainActivity declares, and
  test/tox_use_wrappers.txt lists the call; a library of Android has it once its slices are built again by those
  steps and pinned;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change, as the Android script carries it, in every copy, and the lines that make it
work; proves that the Android script turns the desktop files without the change into exactly the desktop files; and
keeps the Android wiring, the toxcore test in the desktop build (auto_tests/khandaq_quiet_links_test.c), the run of
that test on Android's toxcore (jni-c-toxcore/test/run_quiet_links_test.sh, from design/check.sh) and the name of the
change in the version the macOS build stamps its toxcore with.

A built library is checked with --binary: toxcore's library exports the call by its name, and the JNI library of
Android, which links toxcore in, exports it and the wrapper Java calls; nothing strips those names, as the dynamic
symbols stay. The files to give it: each slice of libjni-c-toxcore.so (Android), and libtoxcore.2.dylib (macOS),
libtoxcore.so.2 (Linux) or libtoxcore.dll (Windows). The executable of the iOS app links toxcore in and keeps no
names to look for.

    scripts/check-quiet-links.py
    scripts/check-quiet-links.py --self-test    # every check must catch the mutant made for it (CI)
    scripts/check-quiet-links.py --binary FILE...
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

SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_quiet_links.py"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_quiet_links.py toxcore || exit 1"
PREVIOUS_RUN = "python3 /root/work/patches/apply_khandaq_onion_self.py toxcore || exit 1"
# The clone of toxcore that starts the steps of each ABI in deps.sh.
TOXCORE_CLONE = re.compile(r"^cd \$_s_;git clone \S+ c-toxcore$", re.MULTILINE)
NATIVE_WORKFLOW = ".github/workflows/android-native-so.yml"
NATIVE_WIRING = "grep -c apply_khandaq_quiet_links.py /root/work/circle_scripts/deps.sh"
NATIVE_LOOK = ("for g in friend_connection.h friend_connection.c tox.h tox.c; do\n"
               "              if grep -q 'drop_quiet' \"$tree/toxcore/$g\"; then\n")

JNI = "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c"
WRAPPER = ("JNIEXPORT jlong JNICALL\n"
           "Java_com_zoffcc_applications_trifa_MainActivity_tox_1khandaq_1drop_1quiet_1friend_1links(JNIEnv *env, "
           "jobject thiz)\n"
           "{\n"
           "    TRACE_LOGGER();\n"
           "\n"
           "    TOX_TAKE(tox);\n"
           "    if(tox == NULL)\n"
           "    {\n"
           "        return (jlong) - 1;\n"
           "    }\n"
           "\n"
           "    return (jlong)tox_khandaq_drop_quiet_friend_links(tox, NULL);\n"
           "}\n")
WRAPPERS_LIST = "khandaq-android-trifa/jni-c-toxcore/test/tox_use_wrappers.txt"
LISTED = "tox_1khandaq_1drop_1quiet_1friend_1links -1\n"
MAIN = "khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/MainActivity.java"
NATIVE = "    public static native long tox_khandaq_drop_quiet_friend_links();\n"

# The names a built library holds: toxcore's call, and the wrapper of Android's JNI library, which every JNI library
# of the app tells by the names of its wrappers.
BINARY_NAME = "tox_khandaq_drop_quiet_friend_links"
BINARY_WRAPPER = "Java_com_zoffcc_applications_trifa_MainActivity_tox_1khandaq_1drop_1quiet_1friend_1links"
JNI_PREFIX = "Java_com_zoffcc_applications_trifa_MainActivity_"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMPS = ("quiet-links",)

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TESTS = ((f"{TEST_DIR}/khandaq_quiet_links_test.c", "auto_test(khandaq_quiet_links)"),)
ANDROID_TEST = "khandaq-android-trifa/jni-c-toxcore/test/run_quiet_links_test.sh"
DESIGN_CHECK = "design/check.sh"
ANDROID_TEST_RUN = 'bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_quiet_links_test.sh"'

# The edits of the Android script, by file: (what, constant of the original text, constant of the changed text), and
# the text it adds at the end of a file: (what, constant).
EDITS = (
    ("friend_connection.h", "the declaration of the drop of quiet links", "ORIG_CONN_H", "REPL_CONN_H"),
    ("friend_connection.c", "the drop of quiet links", "ORIG_CONN_C", "REPL_CONN_C"),
    ("tox.h", "the call in toxcore's API", "ORIG_TOX_H", "REPL_TOX_H"),
)
APPENDS = (("tox.c", "the call, which moves the clock and drops under the lock", "APPEND_TOX_C"),)

# The lines the change works by, each once in every copy. The text check below holds every copy to the Android
# script; these hold both to what the change is, should the two ever be cut down together.
BOUND = "        if (friend_con->ping_lastsent + FRIEND_CONNECTION_TIMEOUT <= temp_time) {\n"
DROP = ("            crypto_kill(fr_c->net_crypto, friend_con->crypt_connection_id);\n"
        "            friend_con->crypt_connection_id = -1;\n"
        "            handle_status(fr_c, i, false, userdata); /* Going offline. */\n")
BEING_MADE = ("        if (friend_con == nullptr || friend_con->status != FRIENDCONN_STATUS_CONNECTED\n"
              "                || friend_con->crypt_connection_id == -1) {\n"
              "            continue;\n")
CLOCK_FIRST = ("    mono_time_update(tox->mono_time);\n"
               "\n"
               "    struct Tox_Userdata tox_data = { tox, user_data };\n"
               "    const uint32_t dropped = friend_connections_drop_quiet(tox->m->fr_c, &tox_data);\n")
DECLARED = "uint32_t tox_khandaq_drop_quiet_friend_links(Tox *tox, void *user_data);\n"
ESSENTIALS = (
    ("a link goes once no alive packet of ours went over it for FRIEND_CONNECTION_TIMEOUT, that second included",
     BOUND),
    ("a link goes as toxcore's timeout takes it, its crypto connection killed, then the friend offline through the "
     "callbacks", DROP),
    ("a link being made, or with no crypto connection, stays", BEING_MADE),
    ("toxcore's clock moves first, as in tox_iterate, and the callbacks get the user data given", CLOCK_FIRST),
    ("the call is in toxcore's API", DECLARED),
)

# In tox_khandaq_drop_quiet_friend_links() the drop is under the lock of the tox: (what, function head, the line
# that comes first, the line after it).
TOX_HEAD = "uint32_t tox_khandaq_drop_quiet_friend_links(Tox *tox, void *user_data)\n{\n"
LOCK = "    tox_lock(tox);\n"
DROPS = "friend_connections_drop_quiet(tox->m->fr_c, &tox_data);\n"
UNLOCK = "    tox_unlock(tox);\n"
ORDER = (
    ("the tox is locked before its clock moves and its links go", TOX_HEAD, LOCK, CLOCK_FIRST),
    ("the tox is let go only after its links went", TOX_HEAD, DROPS, UNLOCK),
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
    """(file, what, original, changed) of each change the Android script makes, in the order it makes them; an
    added end has the original ''."""
    text = read(SCRIPT)
    if text is None:
        raise ValueError(f"{SCRIPT} is missing")
    names = tuple(name for _file, _what, orig, repl in EDITS for name in (orig, repl))
    names += tuple(name for _file, _what, name in APPENDS)
    constants = script_constants(text, names, SCRIPT)
    found = [(name, what, constants[orig], constants[repl]) for name, what, orig, repl in EDITS]
    return found + [(name, what, "", constants[added]) for name, what, added in APPENDS]


def check_copy(label: str, text: str, edits: list[Change]) -> list[str]:
    problems = []
    for what, line in ESSENTIALS:
        if text.count(line) != 1:
            problems.append(f"{label}: {what}: expected once, found {text.count(line)} time(s)")
    for _name, what, original, changed in edits:
        if text.count(changed) != 1:
            problems.append(f"{label}: {what} differs from the Android script (found {text.count(changed)} "
                            "copies of its text)")
    for what, head, first, later in ORDER:
        start = text.find(head)
        at = text.find(first, start) if start >= 0 else -1
        after = text.find(later, start) if start >= 0 else -1
        if not 0 <= start < at < after:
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
    """deps.sh runs the Android script once for every ABI, after the onion self patch, the native workflow counts it
    and looks for its text in the patched trees, and the JNI library calls the drop for the native of MainActivity,
    listed among the calls that take the tox."""
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    sites = deps.count(RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the quiet links patch at {sites} site(s), expected one per "
                        f"ABI ({ANDROID_ABIS})")
    # The steps of an ABI start where it clones toxcore and end where the next one does: the run goes once in each,
    # after the onion self patch of the same ABI, so that the slices of a build carry both.
    starts = [found.start() for found in TOXCORE_CLONE.finditer(deps)]
    if len(starts) != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} clones toxcore {len(starts)} time(s), expected one per ABI "
                        f"({ANDROID_ABIS})")
    for k, start in enumerate(starts):
        steps = deps[start:starts[k + 1] if k + 1 < len(starts) else len(deps)]
        runs, previous = steps.count(RUN), steps.count(PREVIOUS_RUN)
        if runs != 1 or previous != 1:
            problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the quiet links patch {runs} time(s) and "
                            f"the onion self patch {previous} time(s), expected once each")
        elif steps.index(RUN) < steps.index(PREVIOUS_RUN):
            problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the quiet links patch before its onion "
                            "self patch")
    workflow = read(NATIVE_WORKFLOW) or ""
    if NATIVE_WIRING not in workflow or NATIVE_LOOK not in workflow:
        problems.append(f"Android: {NATIVE_WORKFLOW} does not count the quiet links patch in deps.sh and look for "
                        "it in the patched trees")
    jni = read(JNI) or ""
    if jni.count(WRAPPER) != 1:
        problems.append(f"Android: {JNI} does not call the drop once, as written here: under TOX_TAKE, -1 without a "
                        "tox, and with no user data, as tox_iterate is called")
    if LISTED not in (read(WRAPPERS_LIST) or "").replace("\r\n", "\n"):
        problems.append(f"Android: {WRAPPERS_LIST} does not list the drop among the calls that take the tox")
    if (read(MAIN) or "").count(NATIVE) != 1:
        problems.append(f"Android: {MAIN} does not declare the native of the drop once")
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
    if read(ANDROID_TEST) is None:
        problems.append(f"toxcore test: {ANDROID_TEST} is missing")
    if (read(DESIGN_CHECK) or "").count(ANDROID_TEST_RUN) != 1:
        problems.append(f"toxcore test: {DESIGN_CHECK} does not run the test on Android's toxcore once")
    return problems


def check_android_script(edits: list[Change]) -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop files without the change into them."""
    desktop = {name: (ROOT / rel).read_text(encoding="utf-8") for name, rel in DESKTOP_FILES.items()}
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        for name, text in desktop.items():
            for edit_name, _what, original, changed in edits:
                if edit_name != name:
                    continue
                if original:
                    text = text.replace(changed, original)
                elif text.endswith(changed):
                    text = text[:-len(changed)]
            if BINARY_NAME in text or "friend_connections_drop_quiet" in text:
                return [f"Android: cannot take the change out of the desktop {name} to compare"]
            (tree / name).write_bytes(text.encode("utf-8"))
        result = subprocess.run([sys.executable, "-I", str(ROOT / SCRIPT), str(tree)], capture_output=True,
                                text=True, check=False)
        if result.returncode != 0:
            return [f"Android: {SCRIPT} failed on the desktop files without the change: {result.stderr.strip()}"]
        return [f"Android: {SCRIPT} does not produce the desktop {name}, so Android's toxcore would drop other "
                "links, or drop them otherwise" for name, text in desktop.items()
                if (tree / name).read_text(encoding="utf-8") != text]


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
            print(f"WITHOUT the call from Java: {path_name} (a JNI library with toxcore's drop and no wrapper of it)")
            missing += 1
        else:
            print(f"WITH the change: {path_name}")
    if missing:
        print(f"{missing} of {len(paths)} file(s) were not built with the quiet links change")
        return 1
    print(f"quiet links: all {len(paths)} file(s) were built with the change")
    return 0


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems, edits, _desktop_ok = problems_of(read)
    if problems:
        print("FAIL: check-quiet-links.py self-test: the files as they are do not pass:", file=sys.stderr)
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
        """deps.sh whose first ABI runs the quiet links patch twice and whose second does not run it."""
        original = read(rel) or ""
        first = original.index(RUN)
        second = original.index(RUN, first + len(RUN))
        changed = (original[:first] + RUN + " ; " + original[first:second] + "true"
                   + original[second + len(RUN):])
        return lambda path: changed if path == rel else read(path)

    def moved_run(rel: str) -> Read:
        """deps.sh with its first quiet links run moved before the onion self run of its ABI."""
        original = read(rel) or ""
        without = original.replace(RUN, "true", 1)
        changed = without.replace(PREVIOUS_RUN, RUN + " ; " + PREVIOUS_RUN, 1)
        return lambda path: changed if path == rel else read(path)

    bound_in_script = next(line for line in (read(SCRIPT) or "").splitlines()
                           if "FRIEND_CONNECTION_TIMEOUT <= temp_time" in line)
    mutants = (
        ("iOS drops a link only past FRIEND_CONNECTION_TIMEOUT",
         mutant(IOS_FILES["friend_connection.c"], BOUND, BOUND.replace("<=", "<")), "iOS:"),
        ("the desktop takes a link down without telling the callbacks",
         mutant(DESKTOP_FILES["friend_connection.c"], DROP,
                DROP.replace("            handle_status(fr_c, i, false, userdata); /* Going offline. */\n", "")),
         "desktop:"),
        ("the amalgamation drops every link that is up",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c", BOUND, "        if (true) {\n"),
         "desktop amalgamation:"),
        ("the amalgamation without toxav drops the links being made too",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c", BEING_MADE,
                BEING_MADE.replace("friend_con->status != FRIENDCONN_STATUS_CONNECTED", "false")),
         "desktop amalgamation (no toxav):"),
        ("the desktop takes a link down and leaves its crypto connection",
         mutant(DESKTOP_FILES["friend_connection.c"], DROP,
                DROP.replace("            crypto_kill(fr_c->net_crypto, friend_con->crypt_connection_id);\n", "")),
         "desktop:"),
        ("iOS drops by the clock of the last pass",
         mutant(IOS_FILES["tox.c"], CLOCK_FIRST, CLOCK_FIRST.replace("    mono_time_update(tox->mono_time);\n\n", "")),
         "iOS:"),
        ("the desktop drops outside the lock of the tox",
         mutant(DESKTOP_FILES["tox.c"], TOX_HEAD + "    assert(tox != nullptr);\n" + LOCK,
                TOX_HEAD + "    assert(tox != nullptr);\n"), "desktop:"),
        ("the desktop's callbacks get no user data",
         mutant(DESKTOP_FILES["tox.c"], DROPS, DROPS.replace("&tox_data", "nullptr")), "desktop:"),
        ("iOS has the call out of its API", mutant(IOS_FILES["tox.h"], DECLARED, ""), "iOS:"),
        ("the Android script makes another text than the copies",
         mutant(SCRIPT, bound_in_script, bound_in_script.replace("<=", "<")), "desktop:"),
        ("the macOS build keeps a toxcore without the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[0]}", ""), "macOS:"),
        ("the desktop build drops the test", mutant(TEST_LIST, TESTS[0][1], ""), "toxcore test:"),
        ("the design checks do not run the test on Android's toxcore",
         mutant(DESIGN_CHECK, ANDROID_TEST_RUN, "true"), "toxcore test:"),
        ("Android does not run the patch for one ABI", mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("Android runs the patch twice for one ABI and not for another", doubled_run(ANDROID_DEPS), "Android:"),
        ("Android runs the patch before the onion self patch", moved_run(ANDROID_DEPS), "Android:"),
        ("an ABI of Android has no onion self patch", mutant(ANDROID_DEPS, PREVIOUS_RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("the native workflow does not look for the change in the patched trees",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOK, "true\n"), "Android:"),
        ("the native workflow does not count the patch in deps.sh", mutant(NATIVE_WORKFLOW, NATIVE_WIRING, "true"),
         "Android:"),
        ("the JNI library gives the callbacks user data of its own",
         mutant(JNI, "tox_khandaq_drop_quiet_friend_links(tox, NULL);",
                "tox_khandaq_drop_quiet_friend_links(tox, (void *)env);"), "Android:"),
        ("the JNI library drops without taking the tox",
         mutant(JNI, WRAPPER, WRAPPER.replace("    TOX_TAKE(tox);\n", "    Tox *tox = NULL;\n")), "Android:"),
        ("the calls that take the tox do not list the drop", mutant(WRAPPERS_LIST, LISTED, ""), "Android:"),
        ("MainActivity does not declare the native", mutant(MAIN, NATIVE, ""), "Android:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found, _edits, _ok = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    # The Android script, on the desktop files without the change, must make them.
    made = check_android_script(edits)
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
        old = file_with("old", JNI_PREFIX + "init", "tox_khandaq_forget_tcp_relay_stalls")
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
        print("FAIL: check-quiet-links.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-quiet-links.py self-test, {len(mutants) + 1} mutants caught, --binary tells a file without "
          "the change and a JNI library without the wrapper")
    return 0


def main() -> int:
    problems, edits, desktop_ok = problems_of(read_from(ROOT))
    if desktop_ok:
        problems += check_android_script(edits)

    if problems:
        print("A copy of toxcore cannot drop the links its friends dropped, or Android does not build or call it:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"quiet links: {len(COPIES)} toxcore copies drop, under the lock and on a clock just moved, each link that "
          f"is up and that no alive packet went to for FRIEND_CONNECTION_TIMEOUT, through the callbacks; the Android "
          f"script makes the same text, deps.sh runs it for the {ANDROID_ABIS} ABIs after the onion self patch, the "
          f"JNI library calls it, the toxcore test is in and runs on Android's toxcore, and macOS rebuilds a kept "
          f"toxcore ({'+'.join(MACOS_STAMPS)})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:2] == ["--binary"] and sys.argv[2:]:
        sys.exit(check_binaries(sys.argv[2:]))
    if sys.argv[1:]:
        print("usage: check-quiet-links.py [--self-test | --binary FILE...]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
