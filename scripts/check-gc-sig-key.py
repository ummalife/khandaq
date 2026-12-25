#!/usr/bin/env python3
"""Every copy of toxcore must take a group peer only with the encryption key its signature key gives.

KHANDAQ (gc sig key). A group member has two keys: an encryption key, which every packet of its connection is
encrypted with, and a signature key; create_extended_keypair() derives the encryption key from the signature key, in
every client of c-toxcore. A peer's signature key comes in its handshake.

A copy of toxcore takes a handshake now only when the encryption key of its peer is the one its signature key gives
(validate_sig_pk(), as TokTok c-toxcore has it since 76b9029950). A request is dropped before its peer is added or
its connection touched, a response before its peer is looked up, and the peer's signature key is set in those two
handlers only, after the check. The group writes at most one line a minute about the handshakes it dropped so, with
their number since the line before (note_sig_key_mismatch()). Nothing changes on the wire, and a client with keys of
its own is taken as before.

Every client is in groups, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore (crypto_core.h, crypto_core.c, group_common.h, group_chats.c) and both
  amalgamations;
- iOS: local_pod_repo/toxcore (crypto_core.h, crypto_core.m, group_common.h, group_chats.m);
- Android: patches/apply_khandaq_gc_sig_key.py, run by circle_scripts/deps.sh on the cloned toxcore for each of the
  4 ABIs, after the bounded reads patch, and looked for by .github/workflows/android-native-so.yml; a library of
  Android has the change once its slices are built again by those steps and pinned;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change, as the Android script carries it, in every copy, and the lines that make it
work; proves that the Android script turns the desktop files without the change into exactly the desktop files; and
keeps the Android wiring, the toxcore test in the desktop build (auto_tests/group_sig_key_test.c) and the name of the
change in the version the macOS build stamps its toxcore with.

A built library is checked with --binary. A release build may drop toxcore's log lines, so no log text tells the
change; every copy holds a static text instead (kq_gc_sig_key_marker, BINARY_MARKER), which does nothing at run time
and is read where a dropped handshake is counted, so that no linker drops it (--gc-sections, -dead_strip). A library
built from a tree with the change holds it, and one built without it does not. The files to give it:
libtoxcore.2.dylib in Khandaq.app/Contents/Frameworks (macOS), libtoxcore.so.2 in lib/ of the portable bundle and the
.deb (Linux), libtoxcore.dll beside khandaq.exe (Windows), each slice of libjni-c-toxcore.so (Android), and the
executable of the app in the archive or the .ipa, which links toxcore in (iOS; a Debug build puts it in
Khandaq.debug.dylib).

    scripts/check-gc-sig-key.py
    scripts/check-gc-sig-key.py --self-test    # every check must catch the mutant made for it (CI)
    scripts/check-gc-sig-key.py --binary FILE...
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
NAMES = ("crypto_core.h", "crypto_core.c", "group_common.h", "group_chats.c")
DESKTOP_FILES = {name: f"{DESKTOP_DIR}/{name}" for name in NAMES}
IOS_FILES = {"crypto_core.h": f"{IOS_DIR}/crypto_core.h", "crypto_core.c": f"{IOS_DIR}/crypto_core.m",
             "group_common.h": f"{IOS_DIR}/group_common.h", "group_chats.c": f"{IOS_DIR}/group_chats.m"}
COPIES = (
    ("desktop", tuple(DESKTOP_FILES.values())),
    ("desktop amalgamation", (f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",)),
    ("desktop amalgamation (no toxav)", (f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",)),
    ("iOS", tuple(IOS_FILES.values())),
)

SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_gc_sig_key.py"
MARKER = "KHANDAQ (gc sig key)"
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_gc_sig_key.py toxcore || exit 1"
PREVIOUS_RUN = "python3 /root/work/patches/apply_khandaq_bounded_reads.py toxcore || exit 1"
# The clone of toxcore that starts the steps of each ABI in deps.sh.
TOXCORE_CLONE = re.compile(r"^cd \$_s_;git clone \S+ c-toxcore$", re.MULTILINE)
NATIVE_WORKFLOW = ".github/workflows/android-native-so.yml"
NATIVE_WIRING = "grep -c apply_khandaq_gc_sig_key.py /root/work/circle_scripts/deps.sh"
NATIVE_FILES = ("            for g in toxcore/crypto_core.h toxcore/crypto_core.c toxcore/group_common.h "
                "toxcore/group_chats.c; do\n")
NATIVE_LOOK = f"grep -q '{MARKER}' \"$tree/$g\""

# The text of the marker: in every copy once, and in every library built from one.
BINARY_MARKER = "khandaq-gc-sig-key-1"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMPS = ("gc-sig-key",)

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TESTS = ((f"{TEST_DIR}/group_sig_key_test.c", "auto_test(group_sig_key)"),)

# The edits of the Android script, by file: (what, constant of the original text, constant of the changed text).
EDITS = (
    ("crypto_core.h", "the declaration of validate_sig_pk", "ORIG_DECL", "REPL_DECL"),
    ("crypto_core.c", "validate_sig_pk, as TokTok c-toxcore has it", "ORIG_DEF", "REPL_DEF"),
    ("group_common.h", "what a group counts of the handshakes it drops, and when it wrote last", "ORIG_FIELDS",
     "REPL_FIELDS"),
    ("group_chats.c", "the count and its line", "ORIG_HELPER", "REPL_HELPER"),
    ("group_chats.c", "the head of handle_gc_handshake_response, which counts", "ORIG_RESPONSE_HEAD",
     "REPL_RESPONSE_HEAD"),
    ("group_chats.c", "a response dropped before its peer is looked up", "ORIG_RESPONSE", "REPL_RESPONSE"),
    ("group_chats.c", "a request dropped before its peer is added", "ORIG_REQUEST", "REPL_REQUEST"),
)

# The lines the change works by, each once in every copy: were the Android script ever cut from a desktop file
# without one of them, the text check below would hold the copies to that.
ESSENTIALS = (
    ("the encryption key a signature key gives",
     "    if (crypto_sign_ed25519_pk_to_curve25519(expected_enc_pk, sig_pk) != 0) {\n"),
    ("is the one the peer has",
     "    return memcmp(expected_enc_pk, enc_pk, ENC_PUBLIC_KEY_SIZE) == 0;\n"),
    ("a request whose keys do not match is dropped and counted",
     "    if (!validate_sig_pk(sender_pk, public_sig_key)) {\n"
     "        note_sig_key_mismatch(chat);\n"
     "        return -1;\n"
     "    }\n"),
    ("a response whose keys do not match is dropped and counted",
     "    if (!validate_sig_pk(sender_pk, data + ENC_PUBLIC_KEY_SIZE)) {\n"
     "        note_sig_key_mismatch(chat);\n"
     "        return -1;\n"
     "    }\n"),
    ("one line a minute at most for a group", "#define GC_SIG_KEY_MISMATCH_LOG_INTERVAL 60\n"),
    ("the count starts again after each line",
     "    chat->sig_key_mismatches = 0;\n"
     "    chat->last_sig_key_mismatch_log = mono_time_get(chat->mono_time);\n"),
    ("the text that tells a library built with the change (--binary)",
     f"    __attribute__((used)) static const char kq_gc_sig_key_marker[] = \"{BINARY_MARKER}\";\n"),
    ("read where a dropped handshake is counted, so that no linker drops the text",
     "    (void)*(const volatile char *)kq_gc_sig_key_marker;\n"),
)

# A peer's signature key is set in the two handshake handlers only.
SETTER = "set_sig_pk(gconn->addr.public_key, "
SETTERS = 2

# In each handler the check comes before what it guards: (what, handler head, the check, what comes after).
ORDER = (
    ("a request is dropped before its peer is added",
     "static int handle_gc_handshake_request(GC_Chat *chat, ",
     "    if (!validate_sig_pk(sender_pk, public_sig_key)) {\n",
     "        peer_number = peer_add(chat, ipp, sender_pk);\n"),
    ("a request is dropped before its peer's signature key is set",
     "static int handle_gc_handshake_request(GC_Chat *chat, ",
     "    if (!validate_sig_pk(sender_pk, public_sig_key)) {\n",
     "    set_sig_pk(gconn->addr.public_key, public_sig_key);\n"),
    ("a response is dropped before its peer is looked up",
     "static int handle_gc_handshake_response(GC_Chat *chat, ",
     "    if (!validate_sig_pk(sender_pk, data + ENC_PUBLIC_KEY_SIZE)) {\n",
     "    const int peer_number = get_peer_number_of_enc_pk(chat, sender_pk, false);\n"),
    ("a response is dropped before its peer's signature key is set",
     "static int handle_gc_handshake_response(GC_Chat *chat, ",
     "    if (!validate_sig_pk(sender_pk, data + ENC_PUBLIC_KEY_SIZE)) {\n",
     "    set_sig_pk(gconn->addr.public_key, data + ENC_PUBLIC_KEY_SIZE);\n"),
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
    if text.count(SETTER) != SETTERS:
        problems.append(f"{label}: a peer's signature key is set in {text.count(SETTER)} place(s), expected the "
                        f"{SETTERS} handshake handlers")
    for what, head, check, later in ORDER:
        start = text.find(head)
        at = text.find(check, start) if start >= 0 else -1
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
    """deps.sh runs the Android script once for every ABI, after the patch the desktop files were made after, and the
    native workflow counts it and looks for its text in the four files of every patched tree."""
    deps = read(ANDROID_DEPS)
    if deps is None:
        return [f"Android: {ANDROID_DEPS} is missing"]
    problems = []
    sites = deps.count(RUN)
    if sites != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} runs the gc sig key patch at {sites} site(s), expected one per "
                        f"ABI ({ANDROID_ABIS})")
    # The steps of an ABI start where it clones toxcore and end where the next one does: the run goes once in each,
    # after the bounded reads patch of the same ABI, as the desktop files were made.
    starts = [found.start() for found in TOXCORE_CLONE.finditer(deps)]
    if len(starts) != ANDROID_ABIS:
        problems.append(f"Android: {ANDROID_DEPS} clones toxcore {len(starts)} time(s), expected one per ABI "
                        f"({ANDROID_ABIS})")
    for k, start in enumerate(starts):
        steps = deps[start:starts[k + 1] if k + 1 < len(starts) else len(deps)]
        runs, previous = steps.count(RUN), steps.count(PREVIOUS_RUN)
        if runs != 1 or previous != 1:
            problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the gc sig key patch {runs} time(s) and "
                            f"the bounded reads patch {previous} time(s), expected once each")
        elif steps.index(RUN) < steps.index(PREVIOUS_RUN):
            problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the gc sig key patch before its bounded "
                            "reads patch")
    workflow = read(NATIVE_WORKFLOW) or ""
    files_at = workflow.find(NATIVE_FILES)
    if NATIVE_WIRING not in workflow or files_at < 0 or workflow.find(NATIVE_LOOK, files_at) < 0:
        problems.append(f"Android: {NATIVE_WORKFLOW} does not count the gc sig key patch in deps.sh and look for it "
                        "in the four files of the patched trees")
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
        result = subprocess.run([sys.executable, "-I", str(ROOT / SCRIPT), str(tree)], capture_output=True,
                                text=True, check=False)
        if result.returncode != 0:
            return [f"Android: {SCRIPT} failed on the desktop files without the change: {result.stderr.strip()}"]
        return [f"Android: {SCRIPT} does not produce the desktop {name}, so a group on Android would take its peers "
                "otherwise"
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
        print(f"{missing} of {len(paths)} file(s) were not built with the gc sig key change")
        return 1
    print(f"gc sig key: all {len(paths)} file(s) were built with the change")
    return 0


def self_test() -> int:
    """Each check must catch the mutant made for it, and the files as they are must pass."""
    read = read_from(ROOT)
    problems, _edits, _desktop_ok = problems_of(read)
    if problems:
        print("FAIL: check-gc-sig-key.py self-test: the files as they are do not pass:", file=sys.stderr)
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
        """deps.sh whose first ABI runs the gc sig key patch twice and whose second does not run it."""
        original = read(rel) or ""
        first = original.index(RUN)
        second = original.index(RUN, first + len(RUN))
        changed = (original[:first] + RUN + " ; " + original[first:second] + "true"
                   + original[second + len(RUN):])
        return lambda path: changed if path == rel else read(path)

    def moved_run(rel: str) -> Read:
        """deps.sh with its first gc sig key run moved before the bounded reads run of its ABI."""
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

    request_check = ("    if (!validate_sig_pk(sender_pk, public_sig_key)) {\n"
                     "        note_sig_key_mismatch(chat);\n"
                     "        return -1;\n"
                     "    }\n")
    response_check = ("    if (!validate_sig_pk(sender_pk, data + ENC_PUBLIC_KEY_SIZE)) {\n"
                      "        note_sig_key_mismatch(chat);\n"
                      "        return -1;\n"
                      "    }\n")
    lookup = "    const int peer_number = get_peer_number_of_enc_pk(chat, sender_pk, false);\n"
    response_set = "    set_sig_pk(gconn->addr.public_key, data + ENC_PUBLIC_KEY_SIZE);\n"
    mutants = (
        ("iOS takes a request whose keys do not match",
         mutant(IOS_FILES["group_chats.c"], request_check, ""), "iOS:"),
        ("the desktop looks a response's peer up before it checks its keys",
         mutant(DESKTOP_FILES["group_chats.c"], response_check + "\n" + lookup, lookup + "\n" + response_check),
         "desktop:"),
        ("the amalgamation holds the encryption key to the signature key itself",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c",
                "    return memcmp(expected_enc_pk, enc_pk, ENC_PUBLIC_KEY_SIZE) == 0;\n",
                "    return memcmp(expected_enc_pk, sig_pk, ENC_PUBLIC_KEY_SIZE) == 0;\n"), "desktop amalgamation:"),
        ("the amalgamation without toxav writes a line for every handshake it drops",
         mutant(f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c",
                "#define GC_SIG_KEY_MISMATCH_LOG_INTERVAL 60\n", "#define GC_SIG_KEY_MISMATCH_LOG_INTERVAL 0\n"),
         "desktop amalgamation (no toxav):"),
        ("iOS does not start the count again after a line",
         mutant(IOS_FILES["group_chats.c"], "    chat->sig_key_mismatches = 0;\n", ""), "iOS:"),
        ("the desktop does not read the marker, so a linker may drop it",
         mutant(DESKTOP_FILES["group_chats.c"], "    (void)*(const volatile char *)kq_gc_sig_key_marker;\n", ""),
         "desktop:"),
        ("iOS names another marker",
         mutant(IOS_FILES["group_chats.c"], f"\"{BINARY_MARKER}\";", "\"khandaq-gc-sig-key\";"), "iOS:"),
        ("the desktop sets a peer's signature key in a third place",
         mutant(DESKTOP_FILES["group_chats.c"], response_set, response_set + response_set), "desktop:"),
        ("the amalgamation adds a request's peer before it checks its keys",
         moved(f"{AMALGAMATION_DIR}/toxcore_amalgamation.c", request_check,
               "        peer_number = peer_add(chat, ipp, sender_pk);\n"), "desktop amalgamation:"),
        ("the desktop declares no validate_sig_pk",
         mutant(DESKTOP_FILES["crypto_core.h"],
                "bool validate_sig_pk(const uint8_t *enc_pk, const uint8_t *sig_pk);\n", ""), "desktop:"),
        ("iOS keeps no count of the handshakes it drops",
         mutant(IOS_FILES["group_common.h"], "    uint32_t    sig_key_mismatches;\n", ""), "iOS:"),
        ("the macOS build keeps a toxcore without the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[0]}", ""), "macOS:"),
        ("the desktop build drops the test", mutant(TEST_LIST, TESTS[0][1], ""), "toxcore test:"),
        ("Android does not run the patch for one ABI", mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("Android runs the patch twice for one ABI and not for another", doubled_run(ANDROID_DEPS), "Android:"),
        ("Android runs the patch before the bounded reads patch", moved_run(ANDROID_DEPS), "Android:"),
        ("an ABI of Android has no bounded reads patch", mutant(ANDROID_DEPS, PREVIOUS_RUN, "true", ANDROID_ABIS),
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
        print("FAIL: check-gc-sig-key.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-gc-sig-key.py self-test, {len(mutants)} mutants caught, --binary tells a file without the "
          "change")
    return 0


def main() -> int:
    problems, edits, desktop_ok = problems_of(read_from(ROOT))
    if desktop_ok:
        problems += check_android_script(edits)

    if problems:
        print("A copy of toxcore takes a group peer whose encryption key is not that of its signature key:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"gc sig key: {len(COPIES)} toxcore copies take a group handshake only with the encryption key its "
          f"signature key gives, drop it before its peer is added or looked up, and log such handshakes once a "
          f"minute at most; the Android script makes the same text and deps.sh runs it for the {ANDROID_ABIS} "
          f"ABIs, the toxcore test is in, and macOS rebuilds a kept toxcore ({'+'.join(MACOS_STAMPS)})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:2] == ["--binary"] and sys.argv[2:]:
        sys.exit(check_binaries(sys.argv[2:]))
    if sys.argv[1:]:
        print("usage: check-gc-sig-key.py [--self-test | --binary FILE...]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
