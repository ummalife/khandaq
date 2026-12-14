#!/usr/bin/env python3
"""The shared test vectors of Khandaq Community explaining itself (docs/COMMUNITY-HINT.md, task 32 of 14.12.2026): when
the card stands at the top of a chat and when the section stands in a group's info, what a value of the QA hook names,
and the marks a restored profile gets; as a reference implementation, the cases, and community_hint_vectors.json, which
the tests of the clients read.

    python3 -I build_community_hint_vectors.py [--check] [FILE]     FILE: community_hint_vectors.json next to this script

"shows" cases are a chat as a client holds it: its "kind" ("group", "person" or "saved"), its "id" (a group's chat id,
a person's public key), whether this profile is a "member" of it (a group not left; true for a person and Saved
Messages), whether the profile has the mark "seen" (communityHintSeen), and "qa", the chat id the QA hook names in this
run or null. What comes: "card", the card at the top of the chat, and "section", the section of the info.

"qa" cases are what the QA hook reads: "debug" whether the build is a Debug build, "value" the environment variable or
the file as it is (null when there is none); "names" the chat id it names, in upper case, or null.

"restore" cases are a restore of a backup whose profile section carries communityHintSeen or not ("backupHintSeen"),
and the Community's marks the restored profile has ("marks"); a mark not named is not set by the restore.

"words" are the English of docs/COMMUNITY-HINT.md section 4, which every client says (its own placeholder for %1).
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
COMMUNITY = "CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F"
QA_GROUP = "5A1D0E3C9B7F4A2E8C6D1B0F3E5A7C9D2B4F6A8C0E1D3B5F7A9C2E4D6B8F0A1C"
OTHER_GROUP = "0B6E1F2A3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7"
PERSON = "919E1890F1F35E7DF0D4B1DB3D0E3E5D1D6F42CBB35B8E54C4E4E3F2F1E0D754"
HEX = set("0123456789abcdefABCDEF")
SPACE = " \t\r\n"

WORDS = {
    "title": "What is this group?",
    "cardTap": "%1 is where the people of Khandaq meet: news of the app, questions and help. Every new profile joins it "
               "by itself. You can mute it or leave it in the group's info: tap its name at the top. An invitation or "
               "its link brings you back.",
    "cardClick": "%1 is where the people of Khandaq meet: news of the app, questions and help. Every new profile joins "
                 "it by itself. You can mute it or leave it in the group's info: click its name at the top. An "
                 "invitation or its link brings you back.",
    "info": "%1 is where the people of Khandaq meet: news of the app, questions and help. Every new profile joins it by "
            "itself. You can mute it or leave it here. An invitation or its link brings you back.",
    "gotIt": "Got it",
    "name": "Khandaq Community",
}


# ---- the reference ----

def qa_names(debug, value):
    """The chat id the QA hook names: only in a Debug build, only 64 hexadecimal digits in either case, white space
    around them allowed; in upper case. Anything else names nothing."""
    if not debug or value is None:
        return None
    text = value.strip(SPACE)
    if len(text) != 64 or not set(text) <= HEX:
        return None
    return text.upper()


def explains_itself(chat_id, qa):
    """The group is Khandaq Community, or the one group the QA hook names (rule 10)."""
    if chat_id is None:
        return False
    upper = chat_id.upper()
    return upper == COMMUNITY or (qa is not None and upper == qa)


def shows(kind, chat_id, member, seen, qa):
    """The section while the profile is a member of the group that explains itself; the card as well until Got it."""
    section = kind == "group" and member and explains_itself(chat_id, qa)
    return {"card": section and not seen, "section": section}


def restore(backup_hint_seen):
    """A restored profile is not a new one (section 6): never joined by itself, its mute as it was, and the card as the
    backup says."""
    marks = {"autoJoinDone": True, "soundRestored": True}
    if backup_hint_seen:
        marks["hintSeen"] = True
    return marks


# ---- the cases ----

def shows_cases():
    cases = [
        ("the Community, a member, the card not dismissed: both", "group", COMMUNITY, True, False, None),
        ("the Community after Got it: the section alone", "group", COMMUNITY, True, True, None),
        ("the Community left, the card never dismissed: neither", "group", COMMUNITY, False, False, None),
        ("the Community left after Got it: neither", "group", COMMUNITY, False, True, None),
        ("the Community's id in lower case: both", "group", COMMUNITY.lower(), True, False, None),
        ("another group: neither", "group", OTHER_GROUP, True, False, None),
        ("another group, the mark set: neither", "group", OTHER_GROUP, True, True, None),
        ("a chat with a person: neither", "person", PERSON, True, False, None),
        ("Saved Messages: neither", "saved", None, True, False, None),
        ("the QA group the hook names, a member: both", "group", QA_GROUP, True, False, QA_GROUP),
        ("the QA group after Got it: the section alone", "group", QA_GROUP, True, True, QA_GROUP),
        ("the QA group left: neither", "group", QA_GROUP, False, False, QA_GROUP),
        ("the QA group without the hook: neither", "group", QA_GROUP, True, False, None),
        ("the Community while the hook names another group: both", "group", COMMUNITY, True, False, QA_GROUP),
        ("another group while the hook names the QA group: neither", "group", OTHER_GROUP, True, False, QA_GROUP),
    ]
    out = []
    for case, kind, chat_id, member, seen, qa in cases:
        out.append({"case": case, "kind": kind, "id": chat_id, "member": member, "seen": seen, "qa": qa,
                    **shows(kind, chat_id, member, seen, qa)})
    return out


def qa_cases():
    cases = [
        ("a Debug build, the id in upper case", True, QA_GROUP),
        ("a Debug build, the id in lower case", True, QA_GROUP.lower()),
        ("a Debug build, a line break after the id (a file)", True, QA_GROUP + "\n"),
        ("a Debug build, spaces and a tab round the id", True, "  " + QA_GROUP + "\t"),
        ("a Debug build, 63 digits", True, QA_GROUP[:63]),
        ("a Debug build, 65 digits", True, QA_GROUP + "A"),
        ("a Debug build, a letter that is no hexadecimal digit", True, "G" + QA_GROUP[1:]),
        ("a Debug build, a space inside the id", True, QA_GROUP[:32] + " " + QA_GROUP[33:]),
        ("a Debug build, empty", True, ""),
        ("a Debug build, 0", True, "0"),
        ("a Debug build, no variable or file", True, None),
        ("a Release build, the id", False, QA_GROUP),
    ]
    return [{"case": case, "debug": debug, "value": value, "names": qa_names(debug, value)}
            for case, debug, value in cases]


def restore_cases():
    return [
        {"case": "a backup without communityHintSeen", "backupHintSeen": False, "marks": restore(False)},
        {"case": "a backup with communityHintSeen", "backupHintSeen": True, "marks": restore(True)},
    ]


def build():
    return {
        "how_to_read": [
            "docs/COMMUNITY-HINT.md. shows: a chat (kind, id, member, the mark seen, the chat id the QA hook names) and "
            "whether the card and the section of the info stand. qa: what the QA hook names from its value in a Debug "
            "or a Release build. restore: the Community's marks a restored profile has. words: the English of section "
            "4; %1 is the name, isolated.",
        ],
        "community": COMMUNITY,
        "shows": shows_cases(),
        "qa": qa_cases(),
        "restore": restore_cases(),
        "words": WORDS,
    }


def self_check(vectors):
    """What the cases must come to, written by hand: the reference cannot agree with itself by mistake."""
    want = [(True, True), (False, True), (False, False), (False, False), (True, True), (False, False), (False, False),
            (False, False), (False, False), (True, True), (False, True), (False, False), (False, False), (True, True),
            (False, False)]
    got = [(c["card"], c["section"]) for c in vectors["shows"]]
    assert got == want, got
    names = [c["names"] for c in vectors["qa"]]
    assert names == [QA_GROUP] * 4 + [None] * 8, names
    for words in vectors["words"].values():
        for bad in ("\u2014", "\u2013", "\u2026", "100%"):
            assert bad not in words, words


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(HERE / "community_hint_vectors.json")]
    vectors = build()
    self_check(vectors)
    text = json.dumps(vectors, indent=1, ensure_ascii=False) + "\n"
    target = Path(files[0])
    summary = "%d shows, %d qa, %d restore cases" % (len(vectors["shows"]), len(vectors["qa"]),
                                                     len(vectors["restore"]))
    if check:
        if not target.exists() or target.read_text(encoding="utf-8") != text:
            print("%s is not what the reference writes: run %s" % (target, Path(argv[0]).name))
            return 1
        print("ok: " + summary)
        return 0
    target.write_text(text, encoding="utf-8")
    print("wrote %s: %s" % (target, summary))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
