#!/usr/bin/env python3
"""Every copy of toxcore must connect a member that comes back from its save while a peer still holds it.

KHANDAQ (gc join sync). Only a sync response ends a join (handle_gc_sync_response()), and only a sync request with
the member list among its flags gets one; a member sends one sync request in GC_SYNC_REQUEST_LIMIT seconds, to any
peer. A peer that still holds a member as confirmed when it comes back from its save takes the member's new handshake
on the connection it has, sends its own peer info at once and pings the member on its old schedule. A ping that came
before the member's invite request reached the peer made the member ask for the state alone (a save keeps no list of
sanctions, so the ping shows a newer one); the answer to the invite request came within the limit, so its request for
everything was not sent, and nothing asked again: the member stayed connecting. And a peer sends no member list to a
member that is not on its first sync within GC_SYNC_RESPONSE_PEER_LIST_LIMIT seconds after it sent one to anybody,
and counted the syncs of the member's earlier session, so a list it had just sent another member left the member's
request unanswered. Now, while a group connects, a ping of a confirmed peer asks for everything the answer to an
invite request asks for (do_gc_peer_state_sync()), and the handshake request by which a handshaked peer starts a new
session makes the peer's next sync request a first one (handle_gc_handshake_request()).

Every client is a member of groups, so every client has to carry the change:
- desktop: buildscripts/toxcore/toxcore/group_chats.c and both amalgamations;
- iOS: local_pod_repo/toxcore (group_chats.m);
- Android: patches/apply_khandaq_gc_join_sync.py, run by circle_scripts/deps.sh on the cloned toxcore for each of
  the 4 ABIs, after the quiet links patch and before the build, and looked for by
  .github/workflows/android-native-so.yml; a library of Android has the change once its slices are built again by
  those steps and pinned;
- macOS builds toxcore once into a prefix it keeps, and rebuilds it only for a new version in
  scripts/build-macos-deps.sh: that version must name the change, or a Mac built on a kept prefix ships without it.

This check holds the text of the change in every copy and in the Android script, and the lines that make it work,
each where it acts; proves that the Android script turns the desktop file without the change into exactly the desktop
file; keeps the Android wiring, the toxcore test in the desktop build (auto_tests/group_join_sync_test.c) and the name
of the change in the version the macOS build stamps its toxcore with. Its self-test makes each check catch the mutant
made for it, in the files as they are or, while the change is not made in them, in the files with the change made,
and holds that every check of a copy fails on the copy as toxcore had it.

A built library is checked with --binary. A release build may drop toxcore's log lines, so no log text tells the
change; every copy holds a static text instead (kq_gc_join_sync_marker, BINARY_MARKER), which does nothing at run
time and is read where a group that connects asks for everything, so that no linker drops it (--gc-sections,
-dead_strip). A library built from a tree with the change holds it, and one built without it does not. The files to
give it: libtoxcore.2.dylib in Khandaq.app/Contents/Frameworks (macOS), libtoxcore.so.2 in lib/ of the portable
bundle and the .deb (Linux), libtoxcore.dll beside khandaq.exe (Windows), each slice of libjni-c-toxcore.so
(Android), and the executable of the app in the archive or the .ipa, which links toxcore in (iOS; a Debug build puts
it in Khandaq.debug.dylib).

    scripts/check-gc-join-sync.py
    scripts/check-gc-join-sync.py --self-test    # every check must catch the mutant made for it (CI)
    scripts/check-gc-join-sync.py --binary FILE...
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

DESKTOP_FILE = f"{DESKTOP_DIR}/group_chats.c"
IOS_FILE = f"{IOS_DIR}/group_chats.m"
AMALGAMATION = f"{AMALGAMATION_DIR}/toxcore_amalgamation.c"
AMALGAMATION_NO_TOXAV = f"{AMALGAMATION_DIR}/toxcore_amalgamation_no_toxav.c"
COPIES = (
    ("desktop", DESKTOP_FILE),
    ("desktop amalgamation", AMALGAMATION),
    ("desktop amalgamation (no toxav)", AMALGAMATION_NO_TOXAV),
    ("iOS", IOS_FILE),
)

# Android: the script that deps.sh runs on the toxcore it clones, for each ABI, after the quiet links patch and
# before the build of the ABI (the commit hash it stamps); the native workflow counts its runs and looks for its text
# in group_chats.c of every patched tree.
SCRIPT = "khandaq-android-trifa/patches/apply_khandaq_gc_join_sync.py"
SCRIPT_MARKER = "KHANDAQ (gc join sync)"
# The string constants of the script, by edit of EDITS: (toxcore's text, the text with the change).
SCRIPT_EDITS = (("ORIG_PING", "REPL_PING"), ("ORIG_FIRST_SYNC", "REPL_FIRST_SYNC"))
ANDROID_DEPS = "khandaq-android-trifa/circle_scripts/deps.sh"
ANDROID_ABIS = 4
RUN = "python3 /root/work/patches/apply_khandaq_gc_join_sync.py toxcore || exit 1"
PREVIOUS_RUN = "python3 /root/work/patches/apply_khandaq_quiet_links.py toxcore || exit 1"
STAMP = "# ------ set c-toxcore git commit hash ------"
# The clone of toxcore that starts the steps of each ABI in deps.sh.
TOXCORE_CLONE = re.compile(r"^cd \$_s_;git clone \S+ c-toxcore$", re.MULTILINE)
NATIVE_WORKFLOW = ".github/workflows/android-native-so.yml"
NATIVE_WIRING = "grep -c apply_khandaq_gc_join_sync.py /root/work/circle_scripts/deps.sh"
NATIVE_LOOK = f"grep -q '{SCRIPT_MARKER}' \"$tree/toxcore/group_chats.c\""

# The text of the marker: in every copy once, and in every library built from one.
BINARY_MARKER = "khandaq-gc-join-sync-1"

MACOS_DEPS = "scripts/build-macos-deps.sh"
MACOS_STAMPS = ("gc-join-sync",)

TEST_DIR = "khandaq-desktop/buildscripts/toxcore/auto_tests"
TEST_LIST = f"{TEST_DIR}/CMakeLists.txt"
TEST = f"{TEST_DIR}/group_join_sync_test.c"
TEST_ENTRY = "auto_test(group_join_sync)"
TEST_COMMENT = ("# KHANDAQ (gc join sync): a member that comes back from its save while a peer still holds it\n"
                "# connects at once, with two members and with three.\n")
# The entry of the list that the test's comes after.
TEST_ENTRY_BEFORE = "auto_test(group_ipv6_mtu)\n"


def comment(indent: int, lines: tuple[str, ...]) -> str:
    return "".join(" " * indent + "// " + line + "\n" for line in lines)


# do_gc_peer_state_sync(): while the group connects, the ping's request asks for everything.
SYNC_HEAD = "static bool do_gc_peer_state_sync(GC_Chat *chat, GC_Connection *gconn, const uint8_t *sync_data,"
FLAGS_READ = "                                roles_checksum, topic_version, topic_checksum);\n"
FLAGS_USED = "    if (sync_flags > 0) {\n"
MARKER_TEXT = f"        __attribute__((used)) static const char kq_gc_join_sync_marker[] = \"{BINARY_MARKER}\";\n"
MARKER_READ = "        (void)*(const volatile char *)kq_gc_join_sync_marker;\n"
ASK_ALL = "        return send_gc_sync_request(chat, gconn, GF_PEERS | GF_TOPIC | GF_STATE);\n"
CONNECTING = "    if (chat->connection_state == CS_CONNECTING) {\n" + MARKER_TEXT + MARKER_READ + ASK_ALL + "    }\n"
PING_COMMENT = comment(4, (
    "KHANDAQ (gc join sync): while we connect, a ping of a confirmed peer asks for everything the answer to our",
    "invite request asks for. Only a sync response ends our join (handle_gc_sync_response()), and only a",
    "request with the member list among its flags gets one. A ping that came before that answer asked for",
    "the state alone (after a start from our save, which keeps no list of sanctions, a ping shows a newer",
    "one); the answer's request then fell within GC_SYNC_REQUEST_LIMIT and was not sent, nothing asked",
    "again, and we stayed connecting. The text in the block does nothing at run time:",
    "scripts/check-gc-join-sync.py --binary tells a library built with the change by it, and it is read so",
    "that no linker drops it.",
))

# handle_gc_handshake_request(): a request it takes starts a new session of its peer and makes the peer's next sync
# request a first one, at the end of the function, which neither a late copy of a request of the session the peer
# has nor a request refused on the way reaches.
HANDSHAKE_HEAD = ("static int handle_gc_handshake_request(GC_Chat *chat, const IP_Port *ipp, "
                  "const uint8_t *sender_pk,")
# The request is taken: the response to it is set pending, and the function gives its peer back.
TAKEN = "    gconn->pending_handshake_type = request_type;\n"
TAKEN_RETURN = "    return peer_number;\n"
FIRST_SYNC = "    gconn->last_sync_response = 0;\n"
FIRST_SYNC_COMMENT = comment(4, (
    "KHANDAQ (gc join sync): a request taken here starts a new session of the peer, and the first sync request of",
    "a session is answered as a first sync: with the member list, which ends the peer's join, whatever we sent",
    "anybody in the last GC_SYNC_RESPONSE_PEER_LIST_LIMIT seconds (sync_response_send_peers()), and however soon",
    "after our last answer to its earlier session (handle_gc_sync_request()). Neither a late copy of a request of",
    "the session the peer has (handshake_request_is_current()) nor a request refused above gets here.",
))
# Places of the self-test's mutants, each once in every copy: a peer we have is found, before its request is looked
# at; the request is read, before it may be refused.
PEER_FOUND = ('            LOGGER_WARNING(chat->log, "Invalid peer number");\n'
              "            return -1;\n"
              "        }\n")
REQUEST_READ = "    Node_format node[GCA_MAX_ANNOUNCED_TCP_RELAYS];\n"

# The edits of the change, the same in every copy: (what, the text toxcore had, the text with the change).
EDITS = (
    ("a group that connects asks for everything on a ping",
     FLAGS_READ + "\n" + FLAGS_USED,
     FLAGS_READ + "\n" + PING_COMMENT + CONNECTING + "\n" + FLAGS_USED),
    ("the first sync request of a peer's new session is a first sync",
     TAKEN + "\n" + TAKEN_RETURN,
     TAKEN + "\n" + FIRST_SYNC_COMMENT + FIRST_SYNC + "\n" + TAKEN_RETURN),
)

# The lines the change works by, each once in every copy.
ESSENTIALS = (
    ("while the group connects, a ping of a confirmed peer asks for everything the answer to an invite request "
     "asks for", CONNECTING),
    ("the text that tells a library built with the change (--binary)", MARKER_TEXT),
    ("the marker is read, so that no linker drops it", MARKER_READ),
    ("the first sync request of a peer's new session is answered as a first sync", FIRST_SYNC),
)

# Where each acts: (what, function head, the line that comes first, the line after it).
ORDER = (
    ("the ping asks for everything after it reads the ping's flags", SYNC_HEAD, FLAGS_READ, ASK_ALL),
    ("the ping asks for everything before the flags it read are used", SYNC_HEAD, ASK_ALL, FLAGS_USED),
    ("the syncs of the peer's earlier session are forgotten once its request is taken, after the response to it is "
     "set pending", HANDSHAKE_HEAD, TAKEN, FIRST_SYNC),
    ("the syncs of the peer's earlier session are forgotten before the function gives the peer back",
     HANDSHAKE_HEAD, FIRST_SYNC, TAKEN_RETURN),
)

Read = Callable[[str], "str | None"]


def check_copy(label: str, text: str) -> list[str]:
    problems = []
    for what, line in ESSENTIALS:
        if text.count(line) != 1:
            problems.append(f"{label}: {what}: expected once, found {text.count(line)} time(s)")
    for what, original, changed in EDITS:
        if text.count(changed) != 1:
            problems.append(f"{label}: {what} differs from the text of the change (found {text.count(changed)} "
                            "copies of it)")
        if original in text.replace(changed, ""):
            problems.append(f"{label}: {what}: the text is still as toxcore had it")
    for what, head, first, later in ORDER:
        start = text.find(head)
        at = text.find(first, start) if start >= 0 else -1
        after = text.find(later, start) if start >= 0 else -1
        if not 0 <= start < at < after:
            problems.append(f"{label}: {what}: not so in the text")
    return problems


def checks_per_copy() -> int:
    return len(ESSENTIALS) + 2 * len(EDITS) + len(ORDER)


def check_copies(read: Read) -> list[str]:
    problems: list[str] = []
    for label, rel in COPIES:
        text = read(rel)
        if text is None:
            problems.append(f"{label}: {rel} is missing")
            continue
        problems += check_copy(label, text)
    return problems


def macos_versions(deps: str) -> list[str]:
    return re.findall(r'"toxcore ([^" ]+)"', deps)


def script_constants(text: str, names: tuple[str, ...]) -> dict[str, str]:
    """The string constants `names` of the Android script, read without running it; one it lacks is left out."""
    found: dict[str, str] = {}
    try:
        body = ast.parse(text).body
    except SyntaxError:
        return found
    for node in body:
        if (isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name)
                and node.targets[0].id in names):
            try:
                value = ast.literal_eval(node.value)
            except ValueError:
                continue
            if isinstance(value, str):
                found[node.targets[0].id] = value
    return found


def check_android(read: Read) -> list[str]:
    """The Android script makes the text of each edit as the copies have it; deps.sh runs it once for every ABI,
    after the quiet links patch and before the build; the native workflow counts it and looks for its text in
    group_chats.c of every patched tree."""
    problems = []
    script = read(SCRIPT)
    if script is None:
        problems.append(f"Android: {SCRIPT} is missing")
    else:
        constants = script_constants(script, tuple(name for pair in SCRIPT_EDITS for name in pair))
        for (what, original, changed), (orig_name, repl_name) in zip(EDITS, SCRIPT_EDITS):
            if constants.get(orig_name) != original or constants.get(repl_name) != changed:
                problems.append(f"Android: {what}: {SCRIPT} makes another text than the copies ({orig_name}, "
                                f"{repl_name})")
    deps = read(ANDROID_DEPS)
    if deps is None:
        problems.append(f"Android: {ANDROID_DEPS} is missing")
    else:
        sites = deps.count(RUN)
        if sites != ANDROID_ABIS:
            problems.append(f"Android: {ANDROID_DEPS} runs the gc join sync patch at {sites} site(s), expected one "
                            f"per ABI ({ANDROID_ABIS})")
        # The steps of an ABI start where it clones toxcore and end where the next one does: the run goes once in
        # each, after the quiet links patch of the same ABI and before its build, so that the slices of a build
        # carry the change.
        starts = [found.start() for found in TOXCORE_CLONE.finditer(deps)]
        if len(starts) != ANDROID_ABIS:
            problems.append(f"Android: {ANDROID_DEPS} clones toxcore {len(starts)} time(s), expected one per ABI "
                            f"({ANDROID_ABIS})")
        for k, start in enumerate(starts):
            steps = deps[start:starts[k + 1] if k + 1 < len(starts) else len(deps)]
            runs, previous = steps.count(RUN), steps.count(PREVIOUS_RUN)
            if runs != 1 or previous != 1 or STAMP not in steps:
                problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the gc join sync patch {runs} time(s) "
                                f"and the quiet links patch {previous} time(s), expected once each, before the "
                                "commit hash of its toxcore is stamped")
            elif steps.index(RUN) < steps.index(PREVIOUS_RUN):
                problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the gc join sync patch before its "
                                "quiet links patch")
            elif steps.index(STAMP) < steps.index(RUN):
                problems.append(f"Android: ABI {k + 1} of {ANDROID_DEPS} runs the gc join sync patch after the "
                                "toxcore of the ABI is stamped and built")
    workflow = read(NATIVE_WORKFLOW) or ""
    if NATIVE_WIRING not in workflow or NATIVE_LOOK not in workflow:
        problems.append(f"Android: {NATIVE_WORKFLOW} does not count the gc join sync patch in deps.sh and look for "
                        "it in group_chats.c of the patched trees")
    return problems


def check_android_script() -> list[str]:
    """The Android script, run as deps.sh runs it, turns the desktop's group_chats.c without the change into it."""
    desktop = (ROOT / DESKTOP_FILE).read_text(encoding="utf-8")
    original = desktop
    for _what, toxcore_text, changed in EDITS:
        original = original.replace(changed, toxcore_text)
    if SCRIPT_MARKER in original:
        return ["Android: cannot take the change out of the desktop group_chats.c to compare"]
    with tempfile.TemporaryDirectory() as tmp:
        tree = Path(tmp) / "toxcore"
        tree.mkdir()
        (tree / "group_chats.c").write_text(original, encoding="utf-8")
        result = subprocess.run([sys.executable, "-I", str(ROOT / SCRIPT), str(tree)], capture_output=True,
                                text=True, check=False)
        if result.returncode != 0:
            return [f"Android: {SCRIPT} failed on the desktop group_chats.c without the change: "
                    f"{result.stderr.strip()}"]
        if (tree / "group_chats.c").read_text(encoding="utf-8") != desktop:
            return [f"Android: {SCRIPT} does not produce the desktop group_chats.c, so a member on Android would "
                    "stay connecting or ask otherwise"]
    return []


def check_macos_stamp(read: Read) -> list[str]:
    """The version the macOS build stamps its toxcore with names the change, so a kept prefix is rebuilt."""
    deps = read(MACOS_DEPS)
    if deps is None:
        return [f"macOS: {MACOS_DEPS} is missing"]
    versions = macos_versions(deps)
    if len(versions) != 1:
        return [f"macOS: {MACOS_DEPS} names toxcore {len(versions)} time(s), expected once"]
    return [f"macOS: the toxcore version in {MACOS_DEPS} ({versions[0]}) does not name {stamp}, so a Mac built on a "
            "kept prefix keeps its old toxcore" for stamp in MACOS_STAMPS if stamp not in versions[0].split("+")]


def test_listed(tests: str | None) -> bool:
    return TEST_ENTRY in [line.strip() for line in (tests or "").splitlines()]


def check_tests(read: Read) -> list[str]:
    problems = []
    if read(TEST) is None:
        problems.append(f"toxcore test: {TEST} is missing")
    if not test_listed(read(TEST_LIST)):
        problems.append(f"toxcore test: {TEST_LIST} does not build and run {TEST_ENTRY}")
    return problems


def read_from(root: Path) -> Read:
    def read(rel: str) -> str | None:
        path = root / rel
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None
    return read


def problems_of(read: Read) -> list[str]:
    return check_copies(read) + check_android(read) + check_macos_stamp(read) + check_tests(read)


def overlay(read: Read, texts: dict[str, str | None]) -> Read:
    return lambda rel: texts[rel] if rel in texts else read(rel)


def with_change(read: Read) -> Read:
    """The files with the change made where it is not: the text of each edit in every copy that has toxcore's text
    once, the name of the change in the macOS version and the test's entry in the build list."""
    texts: dict[str, str | None] = {}
    for _label, rel in COPIES:
        text = read(rel)
        if text is None:
            continue
        for _what, original, changed in EDITS:
            if changed not in text and text.count(original) == 1:
                text = text.replace(original, changed)
        texts[rel] = text
    deps = read(MACOS_DEPS)
    if deps is not None and len(macos_versions(deps)) == 1:
        version = macos_versions(deps)[0]
        missing = [stamp for stamp in MACOS_STAMPS if stamp not in version.split("+")]
        if missing:
            texts[MACOS_DEPS] = deps.replace(f'"toxcore {version}"', f'"toxcore {version}+{"+".join(missing)}"')
    tests = read(TEST_LIST)
    if tests is not None and not test_listed(tests):
        texts[TEST_LIST] = tests.replace(TEST_ENTRY_BEFORE, TEST_ENTRY_BEFORE + TEST_COMMENT + TEST_ENTRY + "\n", 1)
    if read(SCRIPT) is None:
        # The string constants of the script are all its checks read of it.
        texts[SCRIPT] = "".join(f"{name} = {value!r}\n" for (_what, original, changed), names in
                                zip(EDITS, SCRIPT_EDITS) for name, value in zip(names, (original, changed)))
    deps = read(ANDROID_DEPS)
    if deps is not None and RUN not in deps:
        lines = deps.splitlines(keepends=True)
        texts[ANDROID_DEPS] = "".join(line + (f'cd "$_s_"/c-toxcore && {RUN} ; cd "$_s_"\n'
                                              if PREVIOUS_RUN in line else "") for line in lines)
    workflow = read(NATIVE_WORKFLOW)
    if workflow is not None and (NATIVE_WIRING not in workflow or NATIVE_LOOK not in workflow):
        texts[NATIVE_WORKFLOW] = workflow + f"          {NATIVE_WIRING}\n          {NATIVE_LOOK}\n"
    return overlay(read, texts)


def without_change(read: Read) -> Read:
    """The copies as toxcore had them: the text of each edit taken back."""
    texts: dict[str, str | None] = {}
    for _label, rel in COPIES:
        text = read(rel)
        if text is not None:
            for _what, original, changed in EDITS:
                text = text.replace(changed, original)
        texts[rel] = text
    return overlay(read, texts)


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
        if path.read_bytes().count(marker):
            print(f"WITH the change: {name}")
        else:
            print(f"WITHOUT the change: {name}")
            missing += 1
    if missing:
        print(f"{missing} of {len(paths)} file(s) were not built with the gc join sync change")
        return 1
    print(f"gc join sync: all {len(paths)} file(s) were built with the change")
    return 0


def self_test() -> int:
    """Each check must catch the mutant made for it, the files with the change must pass, and every check of a copy
    must fail on the copy as toxcore had it."""
    base = with_change(read_from(ROOT))
    problems = problems_of(base)
    if problems:
        print("FAIL: check-gc-join-sync.py self-test: the files with the change do not pass:", file=sys.stderr)
        for problem in problems:
            print(f"  - {problem}", file=sys.stderr)
        return 1

    def mutant(rel: str, old: str, new: str, occurrences: int = 1) -> Read:
        """`rel` with the first of the `occurrences` of `old` in it replaced by `new`."""
        original = base(rel)
        if original is None or original.count(old) != occurrences:
            raise AssertionError(f"self-test: `{old.strip()}` is not {occurrences} time(s) in {rel}")
        return overlay(base, {rel: original.replace(old, new, 1)})

    def doubled_run() -> Read:
        """deps.sh whose first ABI runs the gc join sync patch twice and whose second does not run it."""
        original = base(ANDROID_DEPS) or ""
        first = original.index(RUN)
        second = original.index(RUN, first + len(RUN))
        return overlay(base, {ANDROID_DEPS: original[:first] + RUN + " ; " + original[first:second] + "true"
                              + original[second + len(RUN):]})

    def run_moved_to(anchor: str, after: bool) -> Read:
        """deps.sh with its first gc join sync run moved right before (or after) the first `anchor`."""
        original = (base(ANDROID_DEPS) or "").replace(RUN, "true", 1)
        at = original.index(anchor) + (len(anchor) if after else 0)
        return overlay(base, {ANDROID_DEPS: original[:at] + ("\n" + RUN + "\n" if after else RUN + " ; ")
                              + original[at:]})

    def moved(rel: str, block: str, after: str) -> Read:
        """`rel` with `block` taken out and put back after `after`, each once in it."""
        original = base(rel) or ""
        if original.count(block) != 1 or original.count(after) != 1:
            raise AssertionError(f"self-test: `{block.strip()}` or `{after.strip()}` is not once in {rel}")
        return overlay(base, {rel: original.replace(block, "", 1).replace(after, after + block, 1)})

    ping_block = PING_COMMENT + CONNECTING + "\n"
    first_sync_block = FIRST_SYNC_COMMENT + FIRST_SYNC + "\n"
    uses_flags = FLAGS_USED + "        return send_gc_sync_request(chat, gconn, sync_flags);\n    }\n"
    mutants = (
        ("iOS asks for the state alone while it connects",
         mutant(IOS_FILE, ASK_ALL, ASK_ALL.replace("GF_PEERS | GF_TOPIC | GF_STATE", "GF_STATE")), "iOS:"),
        ("the desktop asks for everything while it is connected instead",
         mutant(DESKTOP_FILE, CONNECTING, CONNECTING.replace("CS_CONNECTING", "CS_CONNECTED")), "desktop:"),
        ("the amalgamation asks for everything only after it used the ping's flags",
         moved(AMALGAMATION, ping_block, uses_flags), "desktop amalgamation:"),
        ("the amalgamation without toxav asks on a ping as toxcore did",
         mutant(AMALGAMATION_NO_TOXAV, ping_block, ""), "desktop amalgamation (no toxav):"),
        ("the desktop does not read the marker, so a linker may drop it",
         mutant(DESKTOP_FILE, MARKER_READ, ""), "desktop:"),
        ("iOS names another marker",
         mutant(IOS_FILE, f"\"{BINARY_MARKER}\";", "\"khandaq-gc-join-sync\";"), "iOS:"),
        ("the desktop counts the syncs of a peer's earlier session",
         mutant(DESKTOP_FILE, first_sync_block, ""), "desktop:"),
        ("iOS forgets the syncs of the earlier session on every request of a peer it has, a late copy of a request "
         "of the session the peer has too",
         moved(IOS_FILE, first_sync_block, PEER_FOUND), "iOS:"),
        ("the amalgamation forgets them before it may yet refuse the request",
         moved(AMALGAMATION, first_sync_block, REQUEST_READ), "desktop amalgamation:"),
        ("the amalgamation without toxav takes the new session's request as one just answered",
         mutant(AMALGAMATION_NO_TOXAV, FIRST_SYNC,
                FIRST_SYNC.replace("= 0;", "= mono_time_get(chat->mono_time);")),
         "desktop amalgamation (no toxav):"),
        ("iOS words the change otherwise",
         mutant(IOS_FILE, "// again, and we stayed connecting.", "// again, so we stayed connecting."), "iOS:"),
        ("the desktop has the change twice",
         mutant(DESKTOP_FILE, ping_block + FLAGS_USED, ping_block + ping_block + FLAGS_USED), "desktop:"),
        ("the macOS build keeps a toxcore without the change",
         mutant(MACOS_DEPS, f"+{MACOS_STAMPS[0]}", ""), "macOS:"),
        ("the desktop build drops the test", mutant(TEST_LIST, TEST_ENTRY + "\n", ""), "toxcore test:"),
        ("the test is missing", overlay(base, {TEST: None}), "toxcore test:"),
        ("the Android script asks for the state alone while it connects",
         mutant(SCRIPT, "GF_PEERS | GF_TOPIC | GF_STATE", "GF_STATE"), "Android:"),
        ("the Android script takes the new session's request as one just answered",
         mutant(SCRIPT, "last_sync_response = 0;", "last_sync_response = mono_time_get(chat->mono_time);"),
         "Android:"),
        ("the Android script is missing", overlay(base, {SCRIPT: None}), "Android:"),
        ("Android does not run the patch for one ABI", mutant(ANDROID_DEPS, RUN, "true", ANDROID_ABIS), "Android:"),
        ("Android runs the patch twice for one ABI and not for another", doubled_run(), "Android:"),
        ("Android runs the patch before the quiet links patch", run_moved_to(PREVIOUS_RUN, False), "Android:"),
        ("Android runs the patch after the toxcore of an ABI is built", run_moved_to(STAMP, True), "Android:"),
        ("an ABI of Android has no quiet links patch", mutant(ANDROID_DEPS, PREVIOUS_RUN, "true", ANDROID_ABIS),
         "Android:"),
        ("the native workflow does not look for the change in the patched trees",
         mutant(NATIVE_WORKFLOW, NATIVE_LOOK, "true"), "Android:"),
        ("the native workflow does not count the patch in deps.sh", mutant(NATIVE_WORKFLOW, NATIVE_WIRING, "true"),
         "Android:"),
    )
    failed = []
    for name, mutant_read, expected in mutants:
        found = problems_of(mutant_read)
        if not any(problem.startswith(expected) for problem in found):
            failed.append(f"{name}: not caught (got {found or 'no problem'})")

    # Every check of every copy fails on the copy as toxcore had it.
    unchanged = without_change(base)
    for label, rel in COPIES:
        found = check_copy(label, unchanged(rel) or "")
        if len(found) != checks_per_copy():
            failed.append(f"{label} as toxcore had it fails {len(found)} of the {checks_per_copy()} checks of a "
                          "copy")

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
        print("FAIL: check-gc-join-sync.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-gc-join-sync.py self-test, {len(mutants)} mutants caught, each of the {checks_per_copy()} "
          f"checks of a copy fails on the {len(COPIES)} copies as toxcore had them, --binary tells a file without "
          "the change")
    return 0


def main() -> int:
    read = read_from(ROOT)
    problems = problems_of(read)
    desktop = read(DESKTOP_FILE)
    if desktop is not None and not check_copy("desktop", desktop) and read(SCRIPT) is not None:
        problems += check_android_script()
    if problems:
        print("A copy of toxcore can leave a member that comes back from its save connecting:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"gc join sync: {len(COPIES)} toxcore copies ask for everything on a ping while they connect and answer "
          "the first sync request of a peer's new session as a first sync, in the same text; the Android script "
          f"makes the same text and deps.sh runs it for the {ANDROID_ABIS} ABIs after the quiet links patch, the "
          f"toxcore test is in, and macOS rebuilds a kept toxcore ({'+'.join(MACOS_STAMPS)})")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:2] == ["--binary"] and sys.argv[2:]:
        sys.exit(check_binaries(sys.argv[2:]))
    if sys.argv[1:]:
        print("usage: check-gc-join-sync.py [--self-test | --binary FILE...]", file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
