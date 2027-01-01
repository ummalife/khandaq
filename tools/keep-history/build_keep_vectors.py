#!/usr/bin/env python3
"""The shared test vectors of keeping the history of a profile (docs/KEEP-HISTORY.md): the rules every client ports, as
a reference implementation, the cases, and keep_vectors.json, which the tests of the clients read.

    python3 -I build_keep_vectors.py [--check] [FILE]     FILE: keep_vectors.json next to this script

"names" are the names a client gives a copy of the profile's database that it keeps aside ("kept"), one it took back
("restored"), and the database a start made in place of one that did not open once a copy took its place
("fallback"): the name of the database, the kind and the UTC time to the second, with a number after them when the
name is taken. "candidates" are the entries of the profile's folder that a start tries to take back: the copy an old
build moved aside (".corrupt") and the copies kept aside, never a side file of them. "recovery" is what a start does with
one candidate: it leaves it for a later start when the folder has no room for it (its size and a margin), when two
tries of this build did not end, or when a newer version wrote it; else it takes it back, in place of the database when
the database is missing or was made in place of that very copy ("swap"), and into the database otherwise ("merge").
"duplicates" say when a row of the copy is a row the database already holds: the same key; the same hash of a message
in the same chat; the same file in the same chat; or a text without hashes of the same chat, author, kind and words,
dated to the same second. A hash and the id of a file are hex, compared whatever their case. Anything else is kept twice
rather than lost. "realmErrors" are iOS's: how a failed open of
the database reads, a file of a newer version, one that cannot be opened now, or one that never opens.

What a case comes to is written by hand and must be what the reference says.
"""
import json
import re
import sys
import time
from pathlib import Path

SPACE_MARGIN_BYTES = 200 * 1024 * 1024
MAX_UNFINISHED_ATTEMPTS = 2
KINDS = ("kept", "restored", "fallback")
MB = 1024 * 1024
# 2027-01-01 10:20:30 UTC.
MOMENT = 1_798_798_830
STAMP = "20270101T102030Z"


def stamp(utc_seconds):
    return time.strftime("%Y%m%dT%H%M%SZ", time.gmtime(utc_seconds))


def kept_name(base, kind, utc_seconds, existing):
    """The name a copy of `kind` takes: never one an entry of the folder has, whatever its case."""
    taken = {name.lower() for name in existing}
    first = "%s.%s-%s" % (base, kind, stamp(utc_seconds))
    name, number = first, 2
    while name.lower() in taken:
        name = "%s-%d" % (first, number)
        number += 1
    return name


def is_candidate(base, name):
    if name == base + ".corrupt":
        return True
    return re.fullmatch(re.escape(base) + r"\.kept-\d{8}T\d{6}Z(-\d+)?", name) is not None


def recovery(case):
    if case["freeBytes"] < case["copyBytes"] + SPACE_MARGIN_BYTES:
        return "skip-space"
    unfinished = case["unfinished"] if case["attemptBuild"] == case["build"] else 0
    if unfinished >= MAX_UNFINISHED_ATTEMPTS:
        return "skip-attempts"
    if case["copySchema"] is not None and case["copySchema"] > case["appSchema"]:
        return "skip-newer"
    if not case["liveExists"] or case["liveFallbackOf"] == case["candidate"]:
        return "swap"
    return "merge"


def hashless(row):
    return not row["msgv3"] and not row["groupMsgId"]


def duplicate(source, target):
    if source["uid"] == target["uid"]:
        return True
    if source["chat"] != target["chat"]:
        return False
    for key in ("msgv3", "groupMsgId"):
        if source[key] and source[key].upper() == target[key].upper():
            return True
    if (source["kind"] == "file" and target["kind"] == "file" and source["fileId"]
            and source["fileId"].upper() == target["fileId"].upper()):
        return True
    return (source["kind"] in ("text", "action") and hashless(source) and hashless(target)
            and source["kind"] == target["kind"] and source["sender"] == target["sender"]
            and source["text"] == target["text"] and int(source["date"] // 1) == int(target["date"] // 1))


def is_duplicate(case):
    return any(duplicate(case["source"], row) for row in case["target"])


def realm_error(case):
    domain, code, message = case["domain"], case["code"], case["message"]
    if domain == "RLMErrorDomain":
        if code == 10 or "is less than last set version" in message:
            return "newer"
        if code in (3, 4, 5, 8, 12):
            return "unavailable"
        return "unopenable"
    if domain in ("NSPOSIXErrorDomain", "RLMUnknownSystemErrorDomain"):
        return "unavailable"
    return "unopenable"


def names():
    def one(what, expect, kind="kept", base="database", seconds=MOMENT, existing=()):
        return {"what": what, "base": base, "kind": kind, "utcSeconds": seconds, "existing": list(existing),
                "expect": expect}

    yield one("a copy kept aside, by the UTC second", "database.kept-" + STAMP)
    yield one("a copy taken back", "database.restored-" + STAMP, kind="restored")
    yield one("the database made in place of a copy, kept once the copy took its place",
              "database.fallback-" + STAMP, kind="fallback")
    yield one("a name taken in the same second gets a number", "database.kept-%s-2" % STAMP,
              existing=["database", "database.kept-" + STAMP])
    yield one("the next free number", "database.kept-%s-3" % STAMP,
              existing=["database.kept-" + STAMP, "database.kept-%s-2" % STAMP])
    yield one("a name taken in another case is taken", "database.kept-%s-2" % STAMP,
              existing=["DATABASE.KEPT-" + STAMP])
    yield one("the name of the file the client gives", "profile.realm.kept-" + STAMP, base="profile.realm")
    yield one("the last second of a year", "database.kept-20261231T235959Z", seconds=MOMENT - 37_230 - 1)


def candidates():
    entries = [
        "database", "database.lock", "database.note", "database.management", "database.encryptionkey",
        "database.corrupt", "database.kept-%s" % STAMP, "database.kept-%s-2" % STAMP,
        "database.kept-%s.attempts" % STAMP, "database.kept-%s.lock" % STAMP, "database.restored-%s" % STAMP,
        "database.fallback-%s" % STAMP, "database.restoring", "database.restoring.lock", "database.compacting",
        "database.precompact", "database.kept-2027", "database.kept-%sX" % STAMP, "save.tox", "files",
        "other.kept-%s" % STAMP,
    ]
    yield {"what": "the legacy copy and the copies kept aside, none of their side files", "base": "database",
           "entries": entries,
           "expect": ["database.corrupt", "database.kept-%s" % STAMP, "database.kept-%s-2" % STAMP]}
    yield {"what": "nothing to take back", "base": "database",
           "entries": ["database", "database.lock", "database.restored-" + STAMP], "expect": []}


def recoveries():
    base = {"candidate": "database.kept-" + STAMP, "liveExists": True, "liveFallbackOf": "database.kept-" + STAMP,
            "copyBytes": 50 * MB, "freeBytes": 4096 * MB, "unfinished": 0, "attemptBuild": None, "build": "143060",
            "copySchema": 57, "appSchema": 60}

    def one(what, expect, **changes):
        case = dict(base)
        case.update(changes)
        return {"what": what, "input": case, "expect": expect}

    yield one("the database was made in place of this copy: the copy takes its place", "swap")
    yield one("the database is missing: the copy takes its place", "swap", liveExists=False, liveFallbackOf=None)
    yield one("the database holds its own history: the copy goes into it", "merge", liveFallbackOf=None)
    yield one("the database was made in place of another copy: this one goes into it", "merge",
              liveFallbackOf="database.kept-20261230T080000Z")
    yield one("the legacy copy, named by the mark written as it was renamed", "swap",
              candidate="database.kept-20270101T102031Z", liveFallbackOf="database.kept-20270101T102031Z")
    yield one("no room for the copy and the margin", "skip-space", freeBytes=50 * MB + SPACE_MARGIN_BYTES - 1)
    yield one("just room for the copy and the margin", "swap", freeBytes=50 * MB + SPACE_MARGIN_BYTES)
    yield one("one try of this build did not end", "swap", unfinished=1, attemptBuild="143060")
    yield one("two tries of this build did not end", "skip-attempts", unfinished=2, attemptBuild="143060")
    yield one("two tries of another build did not end: this build tries", "swap", unfinished=2,
              attemptBuild="143059")
    yield one("a newer version wrote the copy", "skip-newer", copySchema=61)
    yield one("the copy is of this version", "merge", copySchema=60, liveFallbackOf=None)
    yield one("the version of the copy is not read: its open decides", "swap", copySchema=None)
    yield one("no room is told before the tries", "skip-space", freeBytes=0, unfinished=5, attemptBuild="143060")
    yield one("the tries are told before the version", "skip-attempts", unfinished=2, attemptBuild="143060",
              copySchema=61)


def row(uid, chat="chat-1", sender=None, kind="text", text="Hello", date=1_767_262_830.25, msgv3="", group_msg_id="",
        file_id=""):
    return {"uid": uid, "chat": chat, "sender": sender, "kind": kind, "text": text, "date": date, "msgv3": msgv3,
            "groupMsgId": group_msg_id, "fileId": file_id}


def duplicates():
    def one(what, source, target, expect):
        return {"what": what, "source": source, "target": target, "expect": expect}

    yield one("the same key", row("m1", text="Hello"), [row("m1", text="Other")], True)
    yield one("the same hash of a message in the same chat", row("m1", msgv3="ab12"), [row("x1", msgv3="ab12",
                                                                                          text="Other")], True)
    yield one("the same hash of a group message in the same chat", row("m1", group_msg_id="cd34"),
              [row("x1", group_msg_id="cd34", date=1_767_262_900.0)], True)
    yield one("the same hash in another case", row("m1", msgv3="ab12"), [row("x1", msgv3="AB12")], True)
    yield one("the same hash in another chat", row("m1", msgv3="ab12"), [row("x1", chat="chat-2", msgv3="ab12")],
              False)
    yield one("the same file in the same chat", row("m1", kind="file", text="", file_id="f00d"),
              [row("x1", kind="file", text="", file_id="f00d", date=1_767_262_999.0)], True)
    yield one("the same file with its id in another case", row("m1", kind="file", text="", file_id="f00d"),
              [row("x1", kind="file", text="", file_id="F00D")], True)
    yield one("the same file in another chat", row("m1", kind="file", text="", file_id="f00d"),
              [row("x1", chat="chat-2", kind="file", text="", file_id="f00d")], False)
    yield one("a file without an id is never the same file", row("m1", kind="file", text=""),
              [row("x1", kind="file", text="")], False)
    yield one("a text without hashes: chat, author, kind, words and second", row("m1"),
              [row("x1", date=1_767_262_830.9)], True)
    yield one("a second apart", row("m1"), [row("x1", date=1_767_262_831.0)], False)
    yield one("another author", row("m1", sender="friend-1"), [row("x1")], False)
    yield one("other words", row("m1"), [row("x1", text="Hello!")], False)
    yield one("another kind", row("m1", kind="action"), [row("x1")], False)
    yield one("a text with a hash against one without", row("m1", msgv3="ab12"), [row("x1")], False)
    yield one("a text without a hash against one with another", row("m1"), [row("x1", msgv3="ef56")], False)
    yield one("a call is never the same but by its key", row("m1", kind="call", text=""),
              [row("x1", kind="call", text="")], False)
    yield one("the first of several that matches", row("m1", msgv3="ab12"),
              [row("x1", msgv3="ffff"), row("x2", chat="chat-2", msgv3="ab12"), row("x3", msgv3="ab12")], True)


def realm_errors():
    def one(what, domain, code, expect, message=""):
        return {"what": what, "domain": domain, "code": code, "message": message, "expect": expect}

    yield one("a schema of the same version with other properties", "RLMErrorDomain", 10, "newer")
    yield one("a version below the file's", "RLMErrorDomain", 1, "newer",
              message="Provided schema version 56 is less than last set version 59.")
    yield one("no access to the file", "RLMErrorDomain", 3, "unavailable")
    yield one("the file is in the way", "RLMErrorDomain", 4, "unavailable")
    yield one("the file is not found", "RLMErrorDomain", 5, "unavailable")
    yield one("the lock file of another version", "RLMErrorDomain", 8, "unavailable")
    yield one("the file is open as it is deleted", "RLMErrorDomain", 12, "unavailable")
    yield one("an error of the system", "NSPOSIXErrorDomain", 28, "unavailable")
    yield one("an error of the system Realm does not name", "RLMUnknownSystemErrorDomain", 5, "unavailable")
    yield one("any other failure", "RLMErrorDomain", 1, "unopenable", message="Migration failed.")
    yield one("the file is damaged or its key is not its own", "RLMErrorDomain", 2, "unopenable",
              message="Realm file decryption failed")
    yield one("a file format to upgrade", "RLMErrorDomain", 6, "unopenable")
    yield one("the address space runs out", "RLMErrorDomain", 9, "unopenable")
    yield one("an error of another domain", "org.example", 1, "unopenable")


def wrong_cases(all_names, all_candidates, all_recoveries, all_duplicates, all_realm_errors):
    for case in all_names:
        said = kept_name(case["base"], case["kind"], case["utcSeconds"], case["existing"])
        if said != case["expect"]:
            yield "names: %s: the reference says %s" % (case["what"], said)
    for case in all_candidates:
        said = [name for name in case["entries"] if is_candidate(case["base"], name)]
        if said != case["expect"]:
            yield "candidates: %s: the reference says %s" % (case["what"], said)
    for case in all_recoveries:
        said = recovery(case["input"])
        if said != case["expect"]:
            yield "recovery: %s: the reference says %s" % (case["what"], said)
    for case in all_duplicates:
        said = is_duplicate(case)
        if said != case["expect"]:
            yield "duplicates: %s: the reference says %s" % (case["what"], said)
    for case in all_realm_errors:
        said = realm_error(case)
        if said != case["expect"]:
            yield "realmErrors: %s: the reference says %s" % (case["what"], said)


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("keep_vectors.json"))]
    parts = [list(names()), list(candidates()), list(recoveries()), list(duplicates()), list(realm_errors())]
    wrong = list(wrong_cases(*parts))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": "docs/KEEP-HISTORY.md", "spaceMarginBytes": SPACE_MARGIN_BYTES,
                       "maxUnfinishedAttempts": MAX_UNFINISHED_ATTEMPTS, "kinds": list(KINDS), "names": parts[0],
                       "candidates": parts[1], "recovery": parts[2], "duplicates": parts[3], "realmErrors": parts[4]},
                      ensure_ascii=True, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_keep_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8", newline="\n") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
