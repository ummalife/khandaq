#!/usr/bin/env python3
"""Where toxcore is built for Windows, the report of a datagram that went nowhere must not end a turn of reading.

KHANDAQ (udp connreset, docs/NETWORK.md rule 72). Windows reports an ICMP message that came back for a datagram a UDP
socket sent, port unreachable or time to live exceeded, as an error of the socket's next read: WSAECONNRESET or
WSAENETRESET, with the datagrams that came after it still queued. receivepacket() took either for the end of what had
come and networking_poll() stopped there, so each datagram sent to a port nobody holds left the rest for the next
turn; WSAENETRESET was also logged as an unexpected error. Now, only where toxcore is built for Windows (OS_WIN32):
new_networking_ex() sets the UDP socket not to report either (SIO_UDP_CONNRESET and SIO_UDP_NETRESET off), and a
system that refuses is logged once for the socket, which works as before; receivepacket() makes a read that still
ends in either again, at most MAX_ICMP_ERROR_REREADS times in a row, so what is queued behind it is read in the same
turn; would block still ends the turn, every other error is as it was, and neither report is logged as unexpected.

Which copies carry it:
- desktop: buildscripts/toxcore/toxcore/network.c and both amalgamations; the Windows build compiles network.c into
  libtoxcore.dll;
- iOS and Android: no. Their toxcore is never built for Windows, so the change would never be compiled there;
- macOS: no stamp, as nothing changes where toxcore is not built for Windows.

This check holds the text of the change in every copy, and the lines that make it work, each where it acts; holds
that every line of it is compiled only where OS_WIN32 is defined, so that nothing changes elsewhere; and keeps the
toxcore test in the desktop build (auto_tests/udp_connreset_test.c). Its self-test makes each check catch the mutant
made for it, in the files as they are or, while the change is not made in them, in the files with the change made,
and holds that every check of a copy fails on the copy as toxcore had it.

A built library is checked with --binary: libtoxcore.dll beside khandaq.exe, or a toxcore test built for Windows.
Every copy holds a static text (kq_udp_connreset_marker, BINARY_MARKER) that does nothing at run time and is read
where the socket is set, so that no linker drops it; what is built for Windows from a tree with the change holds it.
What is built for any other system never holds it, with the change or without.

    scripts/check-udp-connreset.py
    scripts/check-udp-connreset.py --self-test    # every check must catch the mutant made for it (CI)
    scripts/check-udp-connreset.py --binary FILE...
"""
from __future__ import annotations

import re
import sys
import tempfile
from collections.abc import Callable
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

TOXCORE = "khandaq-desktop/buildscripts/toxcore"
DESKTOP_FILE = f"{TOXCORE}/toxcore/network.c"
AMALGAMATION = f"{TOXCORE}/amalgamation/toxcore_amalgamation.c"
AMALGAMATION_NO_TOXAV = f"{TOXCORE}/amalgamation/toxcore_amalgamation_no_toxav.c"
COPIES = (
    ("desktop", DESKTOP_FILE),
    ("desktop amalgamation", AMALGAMATION),
    ("desktop amalgamation (no toxav)", AMALGAMATION_NO_TOXAV),
)

# The text of the marker: in every copy once, and in what is built for Windows from one.
BINARY_MARKER = "khandaq-udp-connreset-1"

TEST_LIST = f"{TOXCORE}/auto_tests/CMakeLists.txt"
TEST = f"{TOXCORE}/auto_tests/udp_connreset_test.c"
TEST_ENTRY = "auto_test(udp_connreset)"
TEST_COMMENT = ("# KHANDAQ (docs/NETWORK.md rule 72): on Windows, the datagrams queued behind the report of a "
                "datagram that\n"
                "# went nowhere are read in the same turn; elsewhere the test has nothing to check.\n")
# The entry of the list that the test's comes after.
TEST_ENTRY_BEFORE = "auto_test(typing)\n"


def comment(indent: int, lines: tuple[str, ...]) -> str:
    return "".join(" " * indent + "// " + line + "\n" for line in lines)


# should_ignore_recv_error(), the one for Windows: neither report is an unexpected error of a read.
IGNORED_BEFORE = ("    // We ignore WSAECONNRESET as Windows helpfully* sends that error if a\n"
                  "    // previously sent UDP packet wasn't delivered.\n")
IGNORED_OLD = "    return err == WSAEWOULDBLOCK || err == WSAECONNRESET;\n"
IGNORED = "    return err == WSAEWOULDBLOCK || err == WSAECONNRESET || err == WSAENETRESET;\n"
IGNORED_COMMENT = comment(4, (
    "KHANDAQ (udp connreset): and WSAENETRESET, which it sends if the time to live of such a packet ran out on",
    "the way; neither is an unexpected error, and receivepacket() reads past both.",
))

# Before receivepacket(): the setting of the socket and the reads past a report, within OS_WIN32.
WIN32_OPEN = "#ifdef OS_WIN32\n"
HELPERS_COMMENT = comment(0, (
    "KHANDAQ (udp connreset): Windows reports an ICMP message that came back for a datagram the socket sent, port",
    "unreachable or time to live exceeded, as an error of the socket's next read, WSAECONNRESET or WSAENETRESET,",
    "and the datagrams that came after it stay queued. receivepacket() took either for the end of what had come, so",
    "each datagram sent to a port nobody holds left the rest for the next turn of networking_poll().",
    "new_networking_ex() sets the socket not to report either; a read that still ends in one is made again, at most",
    "MAX_ICMP_ERROR_REREADS times in a row. Would block still ends the turn, and every other error is as it was.",
))
CODES = ("#ifndef SIO_UDP_CONNRESET\n"
         "#define SIO_UDP_CONNRESET _WSAIOW(IOC_VENDOR,12)\n"
         "#endif\n"
         "#ifndef SIO_UDP_NETRESET\n"
         "#define SIO_UDP_NETRESET _WSAIOW(IOC_VENDOR,15)\n"
         "#endif\n")
LIMIT = "#define MAX_ICMP_ERROR_REREADS 64\n"
MARKER_COMMENT = comment(4, (
    "The text does nothing at run time: scripts/check-udp-connreset.py --binary tells a library built with the",
    "change by it, and it is read so that no linker drops it.",
))
MARKER_TEXT = f"    __attribute__((used)) static const char kq_udp_connreset_marker[] = \"{BINARY_MARKER}\";\n"
MARKER_READ = "    (void)*(const volatile char *)kq_udp_connreset_marker;\n"
CONNRESET_OFF = ("    const int connreset = WSAIoctl((SOCKET)sock.sock, SIO_UDP_CONNRESET, &off, "
                 "(DWORD)sizeof(off), nullptr, 0,\n"
                 + " " * 35 + "&bytes, nullptr, nullptr) == 0 ? 0 : WSAGetLastError();\n")
NETRESET_OFF = ("    const int netreset = WSAIoctl((SOCKET)sock.sock, SIO_UDP_NETRESET, &off, (DWORD)sizeof(off), "
                "nullptr, 0,\n"
                + " " * 34 + "&bytes, nullptr, nullptr) == 0 ? 0 : WSAGetLastError();\n")
REFUSED = ("    if (connreset != 0 || netreset != 0) {\n"
           "        LOGGER_WARNING(log, \"the UDP socket still reports ICMP messages as read errors "
           "(SIO_UDP_CONNRESET: %d, \"\n"
           + " " * 23 + "\"SIO_UDP_NETRESET: %d); its reads go past them\", connreset, netreset);\n"
           "    }\n")
SETTING = ("non_null()\n"
           "static void set_socket_no_icmp_errors(const Logger *log, Socket sock)\n"
           "{\n" + MARKER_COMMENT + MARKER_TEXT + MARKER_READ + "\n"
           "    BOOL off = FALSE;\n"
           "    DWORD bytes = 0;\n" + CONNRESET_OFF + NETRESET_OFF + "\n" + REFUSED + "}\n")
REREAD_LOOP = "    for (int rereads = 0; fail_or_len < 0 && rereads < MAX_ICMP_ERROR_REREADS; ++rereads) {\n"
REPORT_ERRORS = "        if (error != WSAECONNRESET && error != WSAENETRESET) {\n"
REREAD = ("non_null()\n"
          "static int recvfrom_past_icmp_errors(const Network *ns, Socket sock, uint8_t *data, Network_Addr *addr)\n"
          "{\n"
          "    int fail_or_len = net_recvfrom(ns, sock, data, MAX_UDP_PACKET_SIZE, addr);\n"
          "\n" + REREAD_LOOP
          + "        const int error = net_error();\n"
          "\n" + REPORT_ERRORS
          + "            break;\n"
          "        }\n"
          "\n"
          "        addr->size = sizeof(addr->addr);\n"
          "        fail_or_len = net_recvfrom(ns, sock, data, MAX_UDP_PACKET_SIZE, addr);\n"
          "    }\n"
          "\n"
          "    return fail_or_len;\n"
          "}\n")
HELPERS = (WIN32_OPEN + HELPERS_COMMENT + CODES + "\n" + LIMIT + "\n" + SETTING + "\n" + REREAD
           + "#endif /* OS_WIN32 */\n")
SENDPACKET_END = ("    const Packet packet = {data, length};\n"
                  "    return send_packet(net, ip_port, packet);\n"
                  "}\n"
                  "\n")
RECEIVE_DOC = "/** @brief Function to receive data\n"

# receivepacket(): its read goes past a report, within OS_WIN32.
RECEIVE_HEAD = ("static int receivepacket(const Network *ns, const Logger *log, Socket sock, IP_Port *ip_port, "
                "uint8_t *data, uint32_t *length)\n")
LENGTH_RESET = "    *length = 0;\n\n"
READ_OLD = "    const int fail_or_len = net_recvfrom(ns, sock, data, MAX_UDP_PACKET_SIZE, &addr);\n"
READ_PAST = "    const int fail_or_len = recvfrom_past_icmp_errors(ns, sock, data, &addr);\n"
READ = (WIN32_OPEN
        + comment(4, ("KHANDAQ (udp connreset): past a report of a datagram that went nowhere, to what is queued "
                      "behind it.",))
        + READ_PAST + "#else\n" + READ_OLD + "#endif\n")
RESULT_LOOKED_AT = "    if (fail_or_len < 0) {\n"

# new_networking_ex(): the socket is set once it is nonblocking, before it is bound, within OS_WIN32.
NONBLOCK = ("    /* Set socket nonblocking. */\n"
            "    if (!set_socket_nonblock(ns, temp->sock)) {\n")
NONBLOCK_FAILED = ("        return nullptr;\n"
                   "    }\n"
                   "\n")
BIND_COMMENT = "    /* Bind our socket to port PORT and the given IP address (usually 0.0.0.0 or ::) */\n"
SET_CALL = "    set_socket_no_icmp_errors(log, temp->sock);\n"
SET = (WIN32_OPEN
       + comment(4, (
           "KHANDAQ (udp connreset): no ICMP message that comes back for a datagram we send ends a read of the",
           "socket. A system that refuses is logged once, and the socket works as before.",
       ))
       + SET_CALL + "#endif\n\n")

# The edits of the change, the same in every copy: (what, the text toxcore had, the text with the change).
EDITS = (
    ("neither report is an unexpected error of a read",
     IGNORED_BEFORE + IGNORED_OLD,
     IGNORED_BEFORE + IGNORED_COMMENT + IGNORED),
    ("the setting of the socket and the reads past a report",
     SENDPACKET_END + RECEIVE_DOC,
     SENDPACKET_END + HELPERS + "\n" + RECEIVE_DOC),
    ("receivepacket() reads past a report",
     LENGTH_RESET + READ_OLD,
     LENGTH_RESET + READ),
    ("new_networking_ex() sets the socket",
     NONBLOCK_FAILED + BIND_COMMENT,
     NONBLOCK_FAILED + SET + BIND_COMMENT),
)

# The lines the change works by, each once in every copy.
ESSENTIALS = (
    ("neither report is an unexpected error of a read", IGNORED),
    ("the socket is set not to report port unreachable", CONNRESET_OFF),
    ("the socket is set not to report time to live exceeded", NETRESET_OFF),
    ("a system that refuses the setting is logged once for the socket, which works as before", REFUSED),
    ("a read is made again only after a report of either kind; would block and every other error end it",
     REPORT_ERRORS),
    ("the reads again stop after MAX_ICMP_ERROR_REREADS in a row", REREAD_LOOP),
    ("a read is made again at most 64 times in a row", LIMIT),
    ("receivepacket() reads past a report", READ_PAST),
    ("new_networking_ex() sets the socket", SET_CALL),
    ("the text that tells a library built with the change (--binary)", MARKER_TEXT),
    ("the marker is read, so that no linker drops it", MARKER_READ),
)

# Where each acts: (what, the text that heads the place, the line that comes first, the line after it).
ORDER = (
    ("the socket is set after it is set nonblocking", NONBLOCK, NONBLOCK, SET_CALL),
    ("the socket is set before it is bound", NONBLOCK, SET_CALL, BIND_COMMENT),
    ("receivepacket() reads past a report before it looks at what the read gave", RECEIVE_HEAD, READ_PAST,
     RESULT_LOOKED_AT),
)

DIRECTIVE = re.compile(r"^\s*#\s*(\w+)(.*)$")
CONDITIONAL = re.compile(r"^\s*#\s*(if|ifdef|ifndef|elif|else|endif)\b")

Read = Callable[[str], "str | None"]


def windows_only(text: str) -> list[bool]:
    """For each line of a C text, whether it is compiled only where OS_WIN32 is defined: within #ifdef OS_WIN32 or
    #if defined(OS_WIN32), or in the #else of #ifndef OS_WIN32 or #if !defined(OS_WIN32). Any other condition, and
    any #elif, counts as one that holds without Windows."""
    flags = []
    # Each open condition: whether its branch now is Windows only, and whether its #else is.
    stack: list[tuple[bool, bool]] = []
    for line in text.split("\n"):
        match = DIRECTIVE.match(line)
        if match:
            name = match.group(1)
            condition = re.sub(r"\s+", "", re.sub(r"/\*.*?\*/|//.*", "", match.group(2)))
            if name in ("if", "ifdef", "ifndef"):
                if (name, condition) in (("ifdef", "OS_WIN32"), ("if", "defined(OS_WIN32)")):
                    stack.append((True, False))
                elif (name, condition) in (("ifndef", "OS_WIN32"), ("if", "!defined(OS_WIN32)")):
                    stack.append((False, True))
                else:
                    stack.append((False, False))
            elif name == "elif" and stack:
                stack[-1] = (False, False)
            elif name == "else" and stack:
                stack[-1] = (stack[-1][1], stack[-1][0])
            elif name == "endif" and stack:
                stack.pop()
        flags.append(any(now for now, _ in stack))
    return flags


def check_windows_only(label: str, text: str) -> list[str]:
    """Every line the change adds, but the conditions themselves, is compiled only where OS_WIN32 is defined. Each
    line is looked for alone, so that a condition changed around a text of the change that is as it was is caught; a
    line that is not once in the copy is left to the other checks, and an edit none of whose lines is there once
    cannot be told."""
    lines = text.split("\n")
    flags = windows_only(text)
    where: dict[str, list[int]] = {}
    for index, line in enumerate(lines):
        where.setdefault(line, []).append(index)
    problems = []
    for what, original, changed in EDITS:
        old_lines = set(original.split("\n"))
        added = [line for line in changed.split("\n")
                 if line.strip() and line not in old_lines and not CONDITIONAL.match(line)]
        found = [where[line][0] for line in added if len(where.get(line, [])) == 1]
        if not found:
            problems.append(f"{label}: {what}: whether it is compiled only for Windows cannot be told, as no line "
                            "of it is there once")
            continue
        outside = [lines[index].strip() for index in found if not flags[index]]
        if outside:
            problems.append(f"{label}: {what}: a line of it is compiled where toxcore is not built for Windows: "
                            f"`{outside[0]}`")
    return problems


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
        after = text.find(later, at + len(first)) if at >= 0 else -1
        if not 0 <= start <= at < after:
            problems.append(f"{label}: {what}: not so in the text")
    return problems + check_windows_only(label, text)


def checks_per_copy() -> int:
    return len(ESSENTIALS) + 2 * len(EDITS) + len(ORDER) + len(EDITS)


def check_copies(read: Read) -> list[str]:
    problems: list[str] = []
    for label, rel in COPIES:
        text = read(rel)
        if text is None:
            problems.append(f"{label}: {rel} is missing")
            continue
        problems += check_copy(label, text)
    return problems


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
    return check_copies(read) + check_tests(read)


def overlay(read: Read, texts: dict[str, str | None]) -> Read:
    return lambda rel: texts[rel] if rel in texts else read(rel)


def with_change(read: Read) -> Read:
    """The files with the change made where it is not: the text of each edit in every copy that has toxcore's text
    once, and the test's entry in the build list."""
    texts: dict[str, str | None] = {}
    for _label, rel in COPIES:
        text = read(rel)
        if text is None:
            continue
        for _what, original, changed in EDITS:
            if changed not in text and text.count(original) == 1:
                text = text.replace(original, changed)
        texts[rel] = text
    tests = read(TEST_LIST)
    if tests is not None and not test_listed(tests):
        texts[TEST_LIST] = tests.replace(TEST_ENTRY_BEFORE, TEST_ENTRY_BEFORE + TEST_COMMENT + TEST_ENTRY + "\n", 1)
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
    """Whether each library or executable built for Windows holds the text of the marker, that is, was built with the
    change."""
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
        print(f"{missing} of {len(paths)} file(s) were not built for Windows with the udp connreset change")
        return 1
    print(f"udp connreset: all {len(paths)} file(s) were built for Windows with the change")
    return 0


def self_test() -> int:
    """Each check must catch the mutant made for it, the files with the change must pass, and every check of a copy
    must fail on the copy as toxcore had it."""
    base = with_change(read_from(ROOT))
    problems = problems_of(base)
    if problems:
        print("FAIL: check-udp-connreset.py self-test: the files with the change do not pass:", file=sys.stderr)
        for problem in problems:
            print(f"  - {problem}", file=sys.stderr)
        return 1

    def mutant(rel: str, old: str, new: str) -> Read:
        """`rel` with `old`, once in it, replaced by `new`."""
        original = base(rel)
        if original is None or original.count(old) != 1:
            raise AssertionError(f"self-test: `{old.strip()}` is not once in {rel}")
        return overlay(base, {rel: original.replace(old, new, 1)})

    def moved(rel: str, block: str, after: str) -> Read:
        """`rel` with `block` taken out and put back after `after`, each once in it."""
        original = base(rel) or ""
        if original.count(block) != 1 or original.count(after) != 1:
            raise AssertionError(f"self-test: `{block.strip()}` or `{after.strip()}` is not once in {rel}")
        return overlay(base, {rel: original.replace(block, "", 1).replace(after, after + block, 1)})

    not_windows = "compiled where toxcore is not built for Windows"
    posix_branch = ("#if !defined(OS_WIN32)\n"
                    "\n"
                    "static bool should_ignore_recv_error(int err)\n"
                    "{\n"
                    "    return err == EWOULDBLOCK;\n")
    mutants = (
        ("the desktop does not set the socket, and only reads past a report",
         mutant(DESKTOP_FILE, SET, ""), "desktop:", "new_networking_ex() sets the socket: expected once"),
        ("the amalgamation sets the socket, but does not read past a report",
         mutant(AMALGAMATION, READ, READ_OLD), "desktop amalgamation:",
         "receivepacket() reads past a report: expected"),
        ("the amalgamation without toxav leaves time to live exceeded reported",
         mutant(AMALGAMATION_NO_TOXAV, NETRESET_OFF, "    const int netreset = 0;\n"),
         "desktop amalgamation (no toxav):", "not to report time to live exceeded"),
        ("the desktop reads past port unreachable alone",
         mutant(DESKTOP_FILE, REPORT_ERRORS, "        if (error != WSAECONNRESET) {\n"), "desktop:",
         "only after a report of either kind"),
        ("the desktop reads past would block too, so a turn never ends",
         mutant(DESKTOP_FILE, REPORT_ERRORS,
                "        if (error != WSAECONNRESET && error != WSAENETRESET && error != WSAEWOULDBLOCK) {\n"),
         "desktop:", "only after a report of either kind"),
        ("the amalgamation logs time to live exceeded as an unexpected error",
         mutant(AMALGAMATION, IGNORED, IGNORED_OLD), "desktop amalgamation:",
         "neither report is an unexpected error"),
        ("the desktop's Windows branch of the read errors is compiled everywhere",
         mutant(DESKTOP_FILE, posix_branch, posix_branch.replace("#if !defined(OS_WIN32)", "#if 0")), "desktop:",
         not_windows),
        ("the amalgamation sets the socket on every system",
         mutant(AMALGAMATION, SET, SET.replace(WIN32_OPEN, "#if 1\n")), "desktop amalgamation:", not_windows),
        ("the desktop reads past a report where toxcore is not built for Windows, and not where it is",
         mutant(DESKTOP_FILE, READ, READ.replace(WIN32_OPEN, "#ifndef OS_WIN32\n")), "desktop:", not_windows),
        ("the amalgamation without toxav has the setting and the reads past a report on every system",
         mutant(AMALGAMATION_NO_TOXAV, HELPERS, HELPERS.replace(WIN32_OPEN, "#if defined(OS_WIN32) || 1\n", 1)),
         "desktop amalgamation (no toxav):", not_windows),
        ("the desktop reads again without end",
         mutant(DESKTOP_FILE, REREAD_LOOP, "    for (int rereads = 0; fail_or_len < 0; ++rereads) {\n"), "desktop:",
         "stop after MAX_ICMP_ERROR_REREADS"),
        ("the amalgamation reads again up to 1000 times in a row",
         mutant(AMALGAMATION, LIMIT, "#define MAX_ICMP_ERROR_REREADS 1000\n"), "desktop amalgamation:",
         "at most 64 times"),
        ("the amalgamation without toxav does not log a refusal",
         mutant(AMALGAMATION_NO_TOXAV, REFUSED, ""), "desktop amalgamation (no toxav):", "a system that refuses"),
        ("the desktop drops the socket when the system refuses the setting",
         mutant(DESKTOP_FILE, SET_CALL, SET_CALL + "    if (net_error() != 0) {\n        kill_networking(temp);\n"
                "        return nullptr;\n    }\n"), "desktop:", "new_networking_ex() sets the socket differs"),
        ("the desktop names another marker",
         mutant(DESKTOP_FILE, f"\"{BINARY_MARKER}\";", "\"khandaq-udp-connreset\";"), "desktop:", "(--binary)"),
        ("the amalgamation does not read the marker, so a linker may drop it",
         mutant(AMALGAMATION, MARKER_READ, ""), "desktop amalgamation:", "no linker drops it"),
        ("the desktop sets the socket before it is set nonblocking",
         moved(DESKTOP_FILE, SET, "    /* iOS UDP sockets are weird and apparently can SIGPIPE */\n"), "desktop:",
         "set after it is set nonblocking"),
        ("the amalgamation sets the socket once it is bound",
         moved(AMALGAMATION, SET, "            temp->port = *portptr;\n"), "desktop amalgamation:",
         "set before it is bound"),
        ("the amalgamation without toxav looks at what the read gave before it reads past a report",
         moved(AMALGAMATION_NO_TOXAV, READ, RESULT_LOOKED_AT), "desktop amalgamation (no toxav):",
         "before it looks at what the read gave"),
        ("the desktop has the setting twice",
         mutant(DESKTOP_FILE, SET, SET + SET), "desktop:", "new_networking_ex() sets the socket differs"),
        ("the desktop words the change otherwise",
         mutant(DESKTOP_FILE, "// each datagram sent to a port nobody holds left the rest",
                "// each datagram sent to a port nobody holds kept the rest"), "desktop:",
         "the setting of the socket and the reads past a report differs"),
        ("the desktop build drops the test", mutant(TEST_LIST, TEST_ENTRY + "\n", ""), "toxcore test:",
         "does not build and run"),
        ("the test is missing", overlay(base, {TEST: None}), "toxcore test:", "is missing"),
    )
    failed = []
    for name, mutant_read, label, words in mutants:
        found = problems_of(mutant_read)
        if not any(problem.startswith(label) and words in problem for problem in found):
            failed.append(f"{name}: not caught by its check (got {found or 'no problem'})")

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
        built.write_bytes(b"MZ\0" + BINARY_MARKER.encode("ascii") + b"\0")
        old = Path(tmp) / "without"
        old.write_bytes(b"MZ\0" + BINARY_MARKER[:-1].encode("ascii") + b"\0")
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
        print("FAIL: check-udp-connreset.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-udp-connreset.py self-test, {len(mutants)} mutants caught each by its check, each of the "
          f"{checks_per_copy()} checks of a copy fails on the {len(COPIES)} copies as toxcore had them, --binary "
          "tells a file without the change")
    return 0


def main() -> int:
    problems = problems_of(read_from(ROOT))
    if problems:
        print("A copy of toxcore built for Windows can stop a turn of reading at the report of a datagram that went "
              "nowhere:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"udp connreset: {len(COPIES)} toxcore copies, where they are built for Windows, set the UDP socket not "
          "to report a datagram that went nowhere and read past such a report, in the same text, every line of it "
          "within OS_WIN32; the toxcore test is in. The iOS pod and Android are never built for Windows")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:2] == ["--binary"] and sys.argv[2:]:
        sys.exit(check_binaries(sys.argv[2:]))
    if sys.argv[1:]:
        print(__doc__, file=sys.stderr)
        sys.exit(2)
    sys.exit(main())
