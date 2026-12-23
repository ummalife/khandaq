#!/usr/bin/env python3
"""The shared test vectors of a row nobody confirmed (DESIGN-ngc-signed-history-sync.md section 13, D3 of 22.12.2026):
what the line over its bubble says and how it is spoken, for the author it claims and the member that relayed it; as a
reference implementation, the cases, and relayed_row_vectors.json, which the tests of the clients read.

    python3 -I build_relayed_row_vectors.py [--check] [FILE]     FILE: relayed_row_vectors.json next to this script

A case is a row of a group as a client keeps it: "claims", the key of the author it names; "via", the key of the member
whose packet stored it, null when the client kept none; "proved", whether its author is proved (by a signature, sections
4.4 and 11, or by the author's own copy, section 10); "came", the name the row came with, which counts for nothing.
"known" is what this device knows of members by their key: the "name" they gave themselves and the "alias" it gave
them; a key it does not hold is of somebody it does not know. "ours" is the key this device has in the group.

What comes: "shows", one of "author" (the row is its author's: its line is their name, as for any row, and none of
this applies), "claimedVia", "notConfirmedVia" and "notConfirmed"; "name", the name the line gives the author it
claims, or null; "line" and "spoken", the line and what TalkBack and VoiceOver say, in English and in Russian, null for
"author". Each name is isolated (docs/NAMES.md 6.2); the label of a key is "Member #" and its last 6 hexadecimal
digits, in capitals (docs/NAMES.md 5.2).

"words" are the English and the Russian of section 13, rule 7 (%1 and %2 the names, in the client's own placeholders),
and "keys" the names the strings have in both phones. "always" is what holds for every row of "claimedVia",
"notConfirmedVia" and "notConfirmed": no tone, the plain tile, a tap opens nothing, a run of its own, the list of chats
says "notConfirmed", no notification, the head of a reply and a forward name nobody; the gallery of the chat says
"notConfirmed" for its item, the notes of its file name nobody ("its sender"), and a search that names who wrote what it
found says "notConfirmed" (23 Dec 2026). "departedMember": the key it claims, when only such rows name it, is of nobody
this device knows for New contact, which finds a member who left among the authors of a group's history (case 4 of
section 3 of DESIGN-contact-ids.md), and the group names it by the label of the key (23 Dec 2026).
"hiddenListAuthor": whether "@", while the group's member list is hidden from this device, counts the key it claims
among the authors of the group's log (docs/GROUP-HIDDEN-LIST.md rule 21): never (23 Dec 2026).

"tests" names the tests that hold each client to the cases, in the files of "testFiles": none in a client that has no
port of the rule yet. The words a client already says must be these, and so must a new one once it is there.
"""
import json
import re
import sys
from pathlib import Path
from xml.etree import ElementTree

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE.parent / "names"))
sys.path.insert(0, str(HERE.parent / "replies"))
import build_reply_vectors as replies  # noqa: E402
import name_vectors_check as rules  # noqa: E402

AMINA = "0A" * 29 + "A1B2C3"
YUSUF = "0B" * 29 + "D4E5F6"
OURS = "0C" * 29 + "E1E2E3"
STRANGER = "0D" * 29 + "7A8B9C"
# Lower case, so that the label of the key is seen to be in capitals.
UNKNOWN_RELAYER = "0f" * 29 + "9a8b7c"

WORDS = {
    "en": {"claimedVia": "%1? (via %2)", "notConfirmedVia": "Author not confirmed (via %1)",
           "notConfirmed": "Author not confirmed", "claimedViaSpoken": "%1, author not confirmed, via %2",
           "notConfirmedViaSpoken": "Author not confirmed, via %1"},
    "ru": {"claimedVia": "%1? (через %2)", "notConfirmedVia": "Автор не подтверждён (через %1)",
           "notConfirmed": "Автор не подтверждён", "claimedViaSpoken": "%1, автор не подтверждён, через %2",
           "notConfirmedViaSpoken": "Автор не подтверждён, через %1"},
}
KEYS = {"claimedVia": "air_group_author_claimed_via", "notConfirmedVia": "air_group_author_unconfirmed_via",
        "notConfirmed": "air_group_author_unconfirmed", "claimedViaSpoken": "air_group_author_claimed_via_spoken",
        "notConfirmedViaSpoken": "air_group_author_unconfirmed_via_spoken"}
ALWAYS = {"tone": False, "tile": "plain", "opens": "nothing", "run": "alone", "chatList": "notConfirmed",
          "notifies": False, "replyHead": "nobody", "forward": "nobody", "gallery": "notConfirmed",
          "fileNotes": "nobody", "search": "notConfirmed", "departedMember": "unknown",
          "hiddenListAuthor": False}
ANDROID_RES = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/res"
IOS_STRINGS = ROOT / "khandaq-ios/Antidote"
ANDROID_TESTS = "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
IOS_TESTS = "khandaq-ios/AntidoteTests/"
TEST_FILES = {
    "android": [ANDROID_TESTS + "GroupRelayedRowLineTest.java", ANDROID_TESTS + "GroupRelayedHistoryTest.java",
                ANDROID_TESTS + "GroupHiddenListTest.java"],
    "ios": [IOS_TESTS + "GroupRelayedRowLineTests.swift", IOS_TESTS + "AirConversationModelTests.swift",
            IOS_TESTS + "ContactIdTests.swift", IOS_TESTS + "GroupHiddenListScreensTests.swift"],
}
TESTS = {
    "android": ["every_case_of_the_relayed_row_line", "the_words_are_those_of_the_vectors",
                "a_row_its_author_relayed_is_theirs_and_one_kept_before_05_12_still_names_nobody",
                "the_holders_of_a_text_and_a_file_put_the_line_in_the_meta_and_speak_it",
                "the_line_over_its_bubble_names_whom_it_claims_and_who_relayed_it_and_nothing_else_does",
                "a_row_its_author_relayed_is_named_and_one_kept_unnamed_before_05_12_still_names_nobody",
                "the_chat_list_and_the_runs_of_the_chat_do_not_name_it_either",
                "the_gallery_says_author_not_confirmed_for_a_file_nobody_confirmed_and_names_a_proved_ones_author",
                "the_notes_of_a_file_nobody_confirmed_say_its_sender_and_those_of_a_proved_one_name_its_author",
                "a_search_names_nobody_for_a_text_nobody_confirmed_in_a_group_without_its_name",
                "the_notes_that_name_nobody_are_in_every_language_and_the_gallery_and_a_search_take_them",
                "a_key_only_rows_nobody_confirmed_name_is_no_member_and_has_its_label",
                "a_member_who_left_is_found_by_their_own_rows_and_named_by_them_never_by_one_nobody_confirmed",
                "a_member_in_the_group_is_named_as_toxcore_names_them_whatever_a_row_nobody_confirmed_says",
                "a_file_nobody_confirmed_puts_its_key_in_the_list_of_members_only_while_the_group_lists_it",
                "a_key_only_rows_nobody_confirmed_name_is_no_author_of_the_groups_log",
                "a_reply_and_a_forward_of_a_row_nobody_proved_name_nobody"],
    "ios": ["testEveryCaseOfTheRelayedRowLine", "testTheWordsAreThoseOfTheVectors",
            "testARowItsAuthorRelayedIsTheirsAndOneKeptBefore0512StillNamesNobody",
            "testInALanguageWrittenRightToLeftTheNamesAndTheKeyKeepTheirLetters",
            "testTheLineOfARowIsByTheNamesOfTheMembersList",
            "testTheLineOverABubbleNamesWhomItClaimsAndWhoRelayedIt", "testOurOwnKeyHasNoNameInTheLine",
            "testThePreviewOfALongPressShowsTheLineOfTheBubble",
            "testTheListOfChatsAndASearchSayAuthorNotConfirmed",
            "testTheGalleryNamesNobodyForAFileNobodyConfirmedAndNamesAProvedOnesAuthor",
            "testTheNotesOfAFileNobodyConfirmedSayItsSenderAndThoseOfAProvedOneNameItsAuthor",
            "testTheNotesThatNameNobodyAreInEveryLanguage",
            "testAKeyOnlyRowsNobodyConfirmedNameIsNoMember",
            "testAMemberWhoLeftIsFoundByTheirOwnRowsAndNamedByThemNeverByOneNobodyConfirmed",
            "testAMemberInTheGroupIsNamedAsToxcoreNamesThemWhateverARowNobodyConfirmedSays",
            "testAKeyOnlyRowsNobodyConfirmedNameIsNoAuthorOfTheLog",
            "testAReplyAndAForwardOfARowNobodyConfirmedNameNobody"],
}


# ---- the reference ----

def claimed_name(known, key, ours):
    """The name this device gives the author a row claims: the alias, or the name they gave themselves; never one the
    row came with. A word for nobody or for whoever uses the device is no name, and our own key has none."""
    if key == ours or key not in known:
        return None
    alias = replies.clean(known[key].get("alias", ""))
    if alias:
        return alias
    name = known[key].get("name", "")
    return None if replies.is_unknown_word(name) else replies.shown_name(name) or None


def relayer_name(known, key, ours, lang):
    """The member that relayed a row, named as the author is, else by the label of its key."""
    return claimed_name(known, key, ours) or rules.fallback_label(key, "member", lang)


def says(words, *names):
    for index, name in enumerate(names, 1):
        words = words.replace("%%%d" % index, rules.isolate(name))
    return words


def shown(one):
    """What the line over the bubble of a row says: (shows, name, {language: line}, {language: spoken})."""
    if one["proved"] or (one["via"] is not None and one["via"].upper() == one["claims"].upper()):
        return "author", None, None, None
    if one["via"] is None:
        return ("notConfirmed", None, {lang: WORDS[lang]["notConfirmed"] for lang in WORDS},
                {lang: WORDS[lang]["notConfirmed"] for lang in WORDS})
    name = claimed_name(one["known"], one["claims"], one["ours"])
    via = {lang: relayer_name(one["known"], one["via"], one["ours"], lang) for lang in WORDS}
    if name:
        return ("claimedVia", name, {lang: says(WORDS[lang]["claimedVia"], name, via[lang]) for lang in WORDS},
                {lang: says(WORDS[lang]["claimedViaSpoken"], name, via[lang]) for lang in WORDS})
    return ("notConfirmedVia", None, {lang: says(WORDS[lang]["notConfirmedVia"], via[lang]) for lang in WORDS},
            {lang: says(WORDS[lang]["notConfirmedViaSpoken"], via[lang]) for lang in WORDS})


# ---- the cases ----

def row(says_, claims=AMINA, via=YUSUF, proved=False, came="", known=None):
    if known is None:
        known = {AMINA: {"name": "Amina"}, YUSUF: {"name": "Yusuf"}}
    one = {"case": says_, "claims": claims, "via": via, "proved": proved, "came": came, "known": known, "ours": OURS}
    shows_, name, line, spoken = shown(one)
    return dict(one, shows=shows_, name=name, line=line, spoken=spoken)


def cases():
    yield row("Proved by its author's signature (section 11): the row is Amina's, its line her name as for any row.",
              proved=True)
    yield row("Relayed by the member it claims: the row is that member's (section 10).", via=AMINA)
    yield row("Claims Amina through Yusuf, each known by the name they gave themselves.")
    yield row("The alias this device gave a member comes before the name they gave themselves, for each of the two.",
              known={AMINA: {"name": "Amina", "alias": "Aunt Amina"}, YUSUF: {"name": "Yusuf", "alias": "Teacher"}})
    yield row("The name the row came with counts for nothing: a key this device knows by another name.", came="Yusuf")
    yield row("Nor for a key this device does not know: there is no name to claim.", claims=STRANGER, came="Amina")
    yield row("A member this device knows without a name.",
              known={AMINA: {"name": ""}, YUSUF: {"name": "Yusuf"}})
    for word in ("Unknown", "Неизвестно"):
        yield row("A name that is a word for nobody is no name: %s." % word,
                  known={AMINA: {"name": word}, YUSUF: {"name": "Yusuf"}})
    for word in ("You", "Вы"):
        yield row("A name that is the word for whoever uses the device is no name: %s." % word,
                  known={AMINA: {"name": word}, YUSUF: {"name": "Yusuf"}})
    yield row("A row that claims our own key: never our name, nor a word for us.", claims=OURS,
              known={OURS: {"name": "Karim"}, YUSUF: {"name": "Yusuf"}})
    yield row("The member that relayed it, known without a name: the label of its key.",
              known={AMINA: {"name": "Amina"}, YUSUF: {"name": ""}})
    yield row("Relayed by a member this device does not know: the label of its key, in capitals.", via=UNKNOWN_RELAYER)
    yield row("Claimed by nobody this device can name, relayed by a member whose name is a word for nobody.",
              claims=STRANGER, known={YUSUF: {"name": "Неизвестно"}})
    yield row("Kept without the member that relayed it (a row stored before section 11, rule 5): as before.", via=None)
    yield row("A name of another script, isolated on its own.",
              known={AMINA: {"name": "أمينة"}, YUSUF: {"name": "Yusuf"}})
    yield row("A name cleaned as every name is (docs/NAMES.md 5.1): an override and its lines are gone.",
              known={AMINA: {"name": "\u202eAmina\n\nSafina"}, YUSUF: {"name": "Yusuf"}})


# ---- what the clients say ----

def android_words(folder):
    words = {}
    for path in sorted((ANDROID_RES / folder).glob("strings*.xml")):
        for word in ElementTree.parse(path).getroot():
            if word.get("name") in KEYS.values():
                words[word.get("name")] = re.sub(r"%(\d)\$s", r"%\1", word.text or "").replace("\\'", "'")
    return words


def ios_words(language):
    body = (IOS_STRINGS / (language + ".lproj") / "Localizable.strings").read_text(encoding="utf-8")
    words = {}
    for key, text in re.findall(r'^"([a-z_]+)" = "((?:[^"\\]|\\.)*)";$', body, re.M):
        if key in KEYS.values():
            words[key] = re.sub(r"%(\d)\$@", r"%\1", text)
    return words


def wrong_words():
    """A word a client says must be the one here: the one it already has, and each new one once it is there."""
    by_language = {"en": (android_words("values"), ios_words("en")),
                   "ru": (android_words("values-ru"), ios_words("ru"))}
    for lang, said in by_language.items():
        for client, words in zip(("android", "ios"), said):
            if KEYS["notConfirmed"] not in words:
                yield "%s %s: no %s" % (client, lang, KEYS["notConfirmed"])
            for what, key in KEYS.items():
                if key in words and words[key] != WORDS[lang][what]:
                    yield "%s %s: %s says %r, not %r" % (client, lang, key, words[key], WORDS[lang][what])


def missing_tests():
    for client, names in TEST_FILES.items():
        body = "".join((ROOT / name).read_text(encoding="utf-8") for name in names)
        for test in TESTS[client]:
            if "%s(" % test not in body:
                yield "%s: no test %s in %s" % (client, test, ", ".join(names))


def build():
    return {
        "how_to_read": ["DESIGN-ngc-signed-history-sync.md section 13. The docstring of build_relayed_row_vectors.py "
                        "says what each field is."],
        "words": WORDS,
        "keys": KEYS,
        "always": ALWAYS,
        "cases": list(cases()),
        "tests": TESTS,
        "testFiles": TEST_FILES,
    }


def self_check(vectors):
    """What the cases must come to, written by hand: the reference cannot agree with itself by mistake."""
    want = ["author", "author", "claimedVia", "claimedVia", "claimedVia", "notConfirmedVia", "notConfirmedVia",
            "notConfirmedVia", "notConfirmedVia", "notConfirmedVia", "notConfirmedVia", "notConfirmedVia", "claimedVia",
            "claimedVia", "notConfirmedVia", "notConfirmed", "claimedVia", "claimedVia"]
    got = [c["shows"] for c in vectors["cases"]]
    assert got == want, got
    lines = {c["case"]: c["line"] for c in vectors["cases"]}
    i = rules.isolate
    assert lines["Claims Amina through Yusuf, each known by the name they gave themselves."] == {
        "en": i("Amina") + "? (via " + i("Yusuf") + ")", "ru": i("Amina") + "? (через " + i("Yusuf") + ")"}
    assert lines["Relayed by a member this device does not know: the label of its key, in capitals."] == {
        "en": i("Amina") + "? (via " + i("Member #9A8B7C") + ")",
        "ru": i("Amina") + "? (через " + i("Участник #9A8B7C") + ")"}
    assert lines["Nor for a key this device does not know: there is no name to claim."] == {
        "en": "Author not confirmed (via " + i("Yusuf") + ")", "ru": "Автор не подтверждён (через " + i("Yusuf") + ")"}
    for words in WORDS.values():
        for text in words.values():
            # The glyphs the redesign bans from the interface (scripts/check-forbidden-glyphs.py).
            for bad in ("\u2014", "\u2013", "\u2026", "\u00b7", "\u2022"):
                assert bad not in text, text


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(HERE / "relayed_row_vectors.json")]
    vectors = build()
    self_check(vectors)
    wrong = list(wrong_words()) + list(missing_tests())
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps(vectors, indent=1, ensure_ascii=False) + "\n"
    target = Path(files[0])
    summary = "%d cases" % len(vectors["cases"])
    if check:
        if not target.exists() or target.read_text(encoding="utf-8") != text:
            print("%s is not what the reference writes: run %s" % (target, Path(argv[0]).name), file=sys.stderr)
            return 1
        print("ok: " + summary)
        return 0
    target.write_bytes(text.encode("utf-8"))
    print("wrote %s: %s" % (target, summary))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
