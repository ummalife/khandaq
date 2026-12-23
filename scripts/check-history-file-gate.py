#!/usr/bin/env python3
"""KHANDAQ (audit round 3, F-03) — the file half of history sync must be gated too, on both clients.

The anti-downgrade rule (K-01) refuses an UNSIGNED history record claiming an author whose signing
key this device has learned from a live announcement in that group. It was enforced on the text
packet (0x01/0x02) and not on the file packet (0x03) — on either platform. So the exact claim that
was refused outright as text was accepted without question as a file: a row inserted under that
author's pubkey, up to ~36 KiB written into the encrypted store, and a notification raised. The
forged file bubble was visually identical to a real one.

A rule enforced on one of two packet types is not a rule, and a rule enforced on one of two clients
is not a rule either. This asserts the call sites exist, on both, and that each sits BEFORE the code
that writes — a gate next to the insert would stop the record while leaving its side effects behind,
which is the reasoning the text gates already carry in their comments.

    python3 scripts/check-history-file-gate.py

Stdlib only, offline. Never passes vacuously: if a handler or its insert call cannot be found, that
is a failure, because a check that cannot locate what it guards is not guarding it.
"""
import os
import re
import sys

ROOT = os.environ.get("KHANDAQ_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

ANDROID = os.path.join(ROOT, "khandaq-android-trifa", "android-refimpl-app", "app", "src", "main",
                       "java", "com", "zoffcc", "applications", "trifa", "HelperGroup.java")
IOS = os.path.join(ROOT, "khandaq-ios", "local_pod_repo", "objcTox", "Classes", "Private", "Manager",
                   "Groups", "OCTNgcGroupHistSync.m")

# The calls of the gated file store on iOS: only a method that holds the gate makes them.
IOS_STORE_CALLS = ("self.chatForGroupBlock(", "self.fileExistsBlock(", "self.fileSyncConfirmationBlock(",
                   "createNewGroupFilePathInDirectory", "writeToFile", "sealInPlace",
                   "self.insertSyncedFileBlock(", "budgetRecordGroupNumber:")

# (label, file, handler signature, the gate that must appear, the write that must come after it,
#  the calls a method that hands over to another of its name must not make itself)
#
# iOS files: the packet handler and the new member's session both hand a file record to
# storeSyncedFileWithGroupNumber:, and the gate sits there, above the first call that can make a chat,
# the dedup and the insert. ROUTES below holds the two entry points to that: each must pass the record
# on and touch nothing that stores by itself.
#
# Every method a signature matches is read, not the first alone (handler_bodies): one may hand over to
# another of its name, as a short form does to its full one, and then writes nothing itself, nor makes
# a call of the store; one of them must still hold the gate, or hand the record to the gated store.
CASES = [
    ("Android text", ANDROID,
     r"static void handle_incoming_sync_group_message\(",
     "NgcHistoryDowngradePolicy.decide(", "group_message_add_from_sync(", ()),
    ("Android file", ANDROID,
     r"static void handle_incoming_sync_group_file\(",
     "NgcHistoryDowngradePolicy.decide(", "group_file_add_from_sync(", ()),
    ("iOS text", IOS,
     r"- \(void\)handleIncomingSyncMessageWithGroupNumber:",
     "downgradeDecisionForGroupNumber:", "senderPeerId =", ()),
    ("iOS file", IOS,
     r"- \(nullable OCTMessageAbstract \*\)storeSyncedFileWithGroupNumber:",
     "downgradeDecisionForUnsignableRecordInGroupNumber:", "self.chatForGroupBlock(", IOS_STORE_CALLS),
]

# (label, file, entry point signature, the gated store it must call, the calls it must not make itself)
ROUTES = [
    ("iOS file in", IOS,
     r"- \(void\)handleIncomingSyncFileWithGroupNumber:",
     "storeSyncedFileWithGroupNumber:", IOS_STORE_CALLS),
    ("iOS new file", IOS,
     r"- \(nullable OCTMessageAbstract \*\)storeNewMemberFileWithGroupNumber:",
     "storeSyncedFileWithGroupNumber:", IOS_STORE_CALLS),
]


def die(msg):
    print("::error::" + msg, file=sys.stderr)
    sys.exit(1)


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as fh:
            return fh.read()
    except OSError as exc:
        die("cannot read %s (%s)" % (path, exc))


def strip_comments(src):
    """
    KHANDAQ: comments out, before anything is searched for.

    Found by mutating this very check. Disabling the gate call left it green, because the COMMENT
    above the gate names `NgcHistoryDowngradePolicy.decide` while explaining what it is for — so the
    check was reading prose and calling it a call site. That is the same mistake, in miniature, that
    this audit round kept finding elsewhere: text written for a human, parsed by a machine.

    Blank the comments and keep the line count, so reported line numbers stay true.
    """
    out = []
    in_block = False
    for line in src.split("\n"):
        if in_block:
            end = line.find("*/")
            line = line[end + 2:] if end >= 0 else ""
            in_block = end < 0
        start = line.find("/*")
        while start >= 0:
            end = line.find("*/", start + 2)
            if end < 0:
                line = line[:start]
                in_block = True
                break
            line = line[:start] + " " + line[end + 2:]
            start = line.find("/*")
        slash = line.find("//")
        if slash >= 0:
            line = line[:slash]
        out.append(line)
    return "\n".join(out)


def handler_bodies(text, signature, label):
    """
    Every handler matching the signature, each from its signature to the start of the next top-level
    declaration, with its line and whether it hands over to another method of its name: `[self name:` in
    Objective-C, `name(` in Java.

    KHANDAQ (GRP-28): the first match alone left the others unread, and a short form that hands over to its
    full one came first. A method of the name in another shape than the signature stops the check, as a call
    handed over to it would reach a body this check does not read.
    """
    found = list(re.finditer(signature, text))
    if not found:
        die("%s: cannot find the handler matching %r — the file changed shape and this check would "
            "have passed vacuously. Fix the pattern rather than deleting the check."
            % (label, signature))
    plain = signature.replace("\\", "")
    objc = re.search(r"\)(\w+):$", plain)
    java = re.search(r"(\w+)\($", plain)
    if objc:
        own = r"\[self\s+%s:" % objc.group(1)
        shape = r"^[-+]\s*\([^)]*\)\s*%s:" % objc.group(1)
    elif java:
        own = r"(?<![\w$])%s\s*\(" % java.group(1)
        shape = r"^    (?:[\w<>\[\],.]+[ \t]+)+%s\s*\(" % java.group(1)
    else:
        die("%s: cannot tell the name of the handler matching %r. Fix the pattern rather than deleting the "
            "check." % (label, signature))
    lines = [text[:m.start()].count("\n") + 1 for m in found]
    for m in re.finditer(shape, text, re.M):
        other = text[:m.start()].count("\n") + 1
        if other not in lines:
            die("%s: line %d defines a method of the handler's name in another shape than %r. A call handed "
                "over to it would reach a body this check does not read. Fix the pattern rather than deleting "
                "the check." % (label, other, signature))
    bodies = []
    for m, line in zip(found, lines):
        # The next handler at the same nesting, or end of file: a Java method four spaces in, an Objective-C
        # method or @end at the start of a line.
        nxt = re.search(r"\n(?:    (?:static |- \(|public |private )|[-+] \(|@end\b)", text[m.end():])
        end = m.end() + nxt.start() if nxt else len(text)
        body = strip_comments(text[m.start():end])
        bodies.append((body, line, re.search(own, body[m.end() - m.start():]) is not None))
    return bodies


def main():
    checked = 0
    gated = set()
    handlers = [(label, path, body, line, hands_over, gate, write, forbidden)
                for label, path, signature, gate, write, forbidden in CASES
                for body, line, hands_over in handler_bodies(read(path), signature, label)]
    for label, path, body, line, hands_over, gate, write, forbidden in handlers:
        gate_at = body.find(gate)
        if hands_over and body.find(write) < 0:
            for call in forbidden:
                if body.find(call) >= 0:
                    die("%s (%s:%d): calls %r itself, and hands over to another method of its name for the "
                        "gate. Only the method that holds the gate may make the chat, dedup, write or insert a "
                        "file record." % (label, os.path.relpath(path, ROOT), line, call))
            print("  ok  %-13s %s:%d - hands over to another method of its name and writes nothing itself"
                  % (label, os.path.relpath(path, ROOT).replace("\\", "/"), line))
            continue
        if gate_at < 0:
            die("%s (%s:%d): the anti-downgrade gate %r is NOT called in this handler. An unsigned "
                "record claiming an author known to sign would be accepted here — which is exactly "
                "what the text path refuses." % (label, os.path.relpath(path, ROOT), line, gate))

        write_at = body.find(write)
        if write_at < 0:
            die("%s (%s:%d): cannot find %r, the write this gate is supposed to precede. Either the "
                "handler was restructured or this check has drifted; both need a human."
                % (label, os.path.relpath(path, ROOT), line, write))

        if gate_at > write_at:
            die("%s (%s:%d): the gate appears AFTER %r. It has to come first — everything below can "
                "write a row, touch storage or raise a notification, and a gate next to the insert "
                "stops the record while leaving its side effects behind."
                % (label, os.path.relpath(path, ROOT), line, write))

        print("  ok  %-13s %s:%d — gate before %s" % (label, os.path.relpath(path, ROOT).replace("\\", "/"),
                                                      line, write))
        gated.add(label)

    for label, path, signature, gate, write, forbidden in CASES:
        if label not in gated:
            die("%s (%s): none of its handlers calls the anti-downgrade gate %r: they only hand over to each "
                "other, and an unsigned record claiming an author known to sign would be accepted."
                % (label, os.path.relpath(path, ROOT), gate))
        checked += 1

    if checked != len(CASES):
        die("only %d of %d handlers checked" % (checked, len(CASES)))

    routed = 0
    stored = set()
    routes = [(label, path, body, line, hands_over, store, forbidden)
              for label, path, signature, store, forbidden in ROUTES
              for body, line, hands_over in handler_bodies(read(path), signature, label)]
    for label, path, body, line, hands_over, store, forbidden in routes:
        if body.find(store) < 0 and not hands_over:
            die("%s (%s:%d): does not hand the file record to %r, where the gate is. A file record that "
                "reaches storage another way is not gated."
                % (label, os.path.relpath(path, ROOT), line, store))
        for call in forbidden:
            if body.find(call) >= 0:
                die("%s (%s:%d): calls %r itself, above the gated %r. Only the gated store may make the "
                    "chat, dedup, write or insert a file record."
                    % (label, os.path.relpath(path, ROOT), line, call, store))
        if body.find(store) < 0:
            print("  ok  %-13s %s:%d - hands the record to another method of its name"
                  % (label, os.path.relpath(path, ROOT).replace("\\", "/"), line))
            continue
        print("  ok  %-13s %s:%d — hands the record to %s" % (label, os.path.relpath(path, ROOT).replace("\\", "/"),
                                                             line, store))
        stored.add(label)

    for label, path, signature, store, forbidden in ROUTES:
        if label not in stored:
            die("%s (%s): none of its methods hands the file record to %r, where the gate is: they only hand "
                "it to each other. A file record that reaches storage another way is not gated."
                % (label, os.path.relpath(path, ROOT), store))
        routed += 1

    print("both packet types are gated on both clients (%d handlers, %d routes into a gated store)"
          % (checked, routed))
    return 0


if __name__ == "__main__":
    sys.exit(main())
