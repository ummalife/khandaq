#!/usr/bin/env python3
"""The shared test vectors of a forward to several chats (inbox #122): the chats the picker lists and in what order,
what a tap on one of them does, what goes to each chat chosen, and what the person is told after Send. The rules of
docs/DESIGN-forward-multi.md (sections 4 to 6) as a reference implementation, the cases, and
forward_target_vectors.json, which the tests of the clients read.

    python3 -I build_forward_target_vectors.py [--check] [FILE]     FILE: forward_target_vectors.json next to this script

A "chat" is a row the picker may show: its "id", its "kind" ("saved", "person" or "group"), its "title", whether the
person "pinned" it and where among the pins ("pinIndex", 0 for the one pinned last, -1 for a chat the product pins,
Khandaq Community), when its latest message is ("latestMs", 0 for a contact without a conversation), the "refusal" of a
chat that takes no forward now in the words of its own hint ("" when it takes one), and "gone" for a chat the picker
never lists: a group "left", a "blocked" key, a "request" we have not accepted, an old "conference", a "relay" friend.

"rows" are the picker as it opens: the chats, the group of a private message forwarded ("privateOf", which is not
listed then), the search typed, and the chats marked so far in the order they were marked. What it shows: the rows in
their order, each "dimmed" or not, and the chats still marked (a search hides no mark; a chat that went loses its).

"choose" are taps on the rows of a picker that opened with nothing marked: what each tap "said" ("marked", "unmarked",
"full" past the most chats a forward goes to, "dimmed" on a row that takes no forward now) and the chats marked after
it, in the order they were marked.

"plan" is what Send sends: to each chat chosen, in the order they were marked, the "comment" first when it has words
(trimmed), then every message still there in the order of the log, each as a message of its own: a "text" (a location
is one) under one forward header written for Saved Messages ("saved") or for people ("people") by tools/forwards, a
"file" as a new transfer of the same bytes (a copy kept in Saved Messages), a photo or a video with the caption the chat
shows under it right after it, as a text without a header (inbox #153), an "album" as one album with a new id.
"deleted" counts the messages deleted since the picker opened, which are left out. Nothing to send: no chat.

"result" is what the person is told: the "outcomes" of the chats in the order they were sent ("went": something went
there; "refusal": why something did not, in the words of that chat), and how many messages were deleted meanwhile. One
chat chosen that took something "opens"; else the person stays where they were. The toast says its "lines": how many
chats something was forwarded to, when more than one was chosen; each chat that did not take all of it, with why; and
that a deleted message was not forwarded. It is "held" until closed when a chat is named in it. The sent "sound" plays
once, when something went.

"glue" is what a client does round the functions, in words, with the tests that hold each client to it. What a case
comes to is written by hand and must be what the reference says, and a test that is named must be in a file of its
client. The clients land one by one (inbox #122: this reference first, then each client in a commit of its own): a
client whose test files are not all in the tree yet is named as such and not checked; once they are, every test named
for it must be in them.
"""
import json
import sys
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TEST_FILES = {
    "android": ["khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
                "ForwardTargetVectorsTest.java",
                "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
                "AirForwardPickerTest.java",
                "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
                "AirForwardSendTest.java"],
    "desktop": ["khandaq-desktop/test/model/airforwardtargets_test.cpp",
                "khandaq-desktop/test/widget/airchatpicker_test.cpp",
                "khandaq-desktop/test/widget/chatreplycaption_test.cpp"],
    "ios": ["khandaq-ios/AntidoteTests/ForwardTargetVectorsTests.swift",
            "khandaq-ios/AntidoteTests/ForwardPickerTests.swift"],
}

# F2 of the contract: the most chats one forward goes to. The words that say it write the number (section 9).
MAX_CHATS = 20
KINDS = ("saved", "person", "group")
GONE = ("left", "blocked", "request", "conference", "relay")
SENDS = ("comment", "text", "file", "album")


# ---- the reference ----

def fold(text):
    """A title or a search as the search compares them: its marks taken off once decomposed, in small letters."""
    decomposed = unicodedata.normalize("NFD", text)
    return "".join(c for c in decomposed if not unicodedata.category(c).startswith("M")).lower()


def utf16(text):
    """Ties are broken by UTF-16 code units, as Qt, Java and Swift's utf16 view all compare them."""
    return text.encode("utf-16-be")


def place(chat):
    """Saved Messages, the pins (the one pinned last first, then those of the product), the conversations by their
    latest message, then the contacts without one; ties by the folded title, the title, then the id."""
    if chat["kind"] == "saved":
        rank = (0, 0, 0)
    elif chat["pinned"]:
        rank = (1, chat["pinIndex"] if chat["pinIndex"] >= 0 else 1 << 30, 0)
    elif chat["latestMs"] > 0:
        rank = (2, 0, -chat["latestMs"])
    else:
        rank = (3, 0, 0)
    return rank + (utf16(fold(chat["title"])), utf16(chat["title"]), utf16(chat["id"]))


def listed(chats, private_of):
    return [c for c in chats if c["gone"] is None and c["id"] != private_of]


def rows(chats, private_of, query, chosen):
    kept = listed(chats, private_of)
    needle = fold(query.strip())
    shown = [c for c in sorted(kept, key=place) if not needle or needle in fold(c["title"])]
    ids = {c["id"] for c in kept}
    return {"rows": [{"id": c["id"], "dimmed": bool(c["refusal"])} for c in shown],
            "chosen": [one for one in chosen if one in ids]}


def tap(chosen, chat):
    if chat["id"] in chosen:
        return "unmarked", [one for one in chosen if one != chat["id"]]
    if chat["refusal"]:
        return "dimmed", chosen
    if len(chosen) >= MAX_CHATS:
        return "full", chosen
    return "marked", chosen + [chat["id"]]


def choose(chats, taps):
    by_id = {c["id"]: c for c in chats}
    chosen, said = [], []
    for one in taps:
        what, chosen = tap(chosen, by_id[one])
        said.append({"tap": one, "said": what, "chosen": chosen})
    return said


def plan(chosen, messages, comment):
    words = comment.strip()
    going = [m for m in messages if not m["gone"]]
    chats = []
    for chat in chosen:
        sends = [{"send": "comment", "words": words}] if words else []
        for message in going:
            if message["kind"] in ("text", "location"):
                sends.append({"send": "text", "message": message["id"],
                              "header": "saved" if chat["kind"] == "saved" else "people"})
            else:
                sends.append({"send": message["kind"], "message": message["id"]})
        if sends:
            chats.append({"id": chat["id"], "sends": sends})
    return {"chats": chats, "deleted": len(messages) - len(going)}


def result(outcomes, deleted):
    went = [o for o in outcomes if o["went"]]
    one = len(outcomes) == 1
    named = [o for o in outcomes if not o["went"] or o["refusal"]]
    lines = []
    if not one and went:
        lines.append(["forwarded", len(went)])
    lines += [["notSent", o["title"], o["refusal"]] for o in named]
    if deleted:
        lines.append(["deleted"])
    return {"open": outcomes[0]["id"] if one and went else None, "lines": lines, "held": bool(named),
            "sound": bool(went)}


# ---- the cases ----

T0 = 1_764_576_000_000
MINUTE = 60_000


def chat(id_, kind, title, latest=0, pinned=False, pin_index=-1, refusal="", gone=None):
    assert kind in KINDS and (gone is None or gone in GONE)
    return {"id": id_, "kind": kind, "title": title, "pinned": pinned, "pinIndex": pin_index, "latestMs": latest,
            "refusal": refusal, "gone": gone}


SAVED = chat("saved", "saved", "Saved Messages", latest=T0 - 90 * MINUTE)
AMINA = chat("f:A1", "person", "Amina", latest=T0 - 5 * MINUTE)
BILAL = chat("f:B2", "person", "Bilal", latest=T0 - 30 * MINUTE)
LESSONS = chat("c:0C", "group", "Lessons", latest=T0 - MINUTE)
FAMILY = chat("c:0F", "group", "Family", latest=T0 - 10 * MINUTE, pinned=True, pin_index=1)
WORK = chat("c:0E", "group", "Work", latest=T0 - 60 * MINUTE, pinned=True, pin_index=0)
COMMUNITY = chat("c:0A", "group", "Khandaq Community", latest=T0 - 2 * MINUTE, pinned=True)
YUSUF = chat("f:C3", "person", "Yusuf")
ZAINAB = chat("f:D4", "person", "Zainab")
CHATS = [AMINA, YUSUF, LESSONS, SAVED, BILAL, FAMILY, ZAINAB, WORK, COMMUNITY]
ORDER = ["saved", "c:0E", "c:0F", "c:0A", "c:0C", "f:A1", "f:B2", "f:C3", "f:D4"]


def dimmed(ids, refused=()):
    return [{"id": one, "dimmed": one in refused} for one in ids]


def with_(base, **changes):
    changed = dict(base)
    changed.update({"pinIndex" if k == "pin_index" else "latestMs" if k == "latest" else k: v
                    for k, v in changes.items()})
    return changed


def row_case(letter, says, chats, expect_rows, expect_chosen, query="", chosen=(), private_of=None):
    return {"letter": letter, "says": says, "chats": chats, "privateOf": private_of, "query": query,
            "chosen": list(chosen), "expect": {"rows": expect_rows, "chosen": list(expect_chosen)}}


def row_cases():
    yield row_case("r1", "Saved Messages, the pins (the one pinned last first, then those of the product), the "
                         "conversations by their latest message, then the contacts without one by name.",
                   CHATS, dimmed(ORDER), [])
    yield row_case("r2", "Saved Messages stands first unpinned too, and with no message.",
                   [with_(SAVED, latest=0), AMINA], dimmed(["saved", "f:A1"]), [])
    yield row_case("r3", "Presence plays no part: the order is the person's, and two chats of the same minute go by "
                         "name, then by id.",
                   [with_(BILAL, latest=T0), with_(AMINA, latest=T0), chat("f:A0", "person", "Amina", latest=T0)],
                   dimmed(["f:A0", "f:A1", "f:B2"]), [])
    yield row_case("r4", "A chat that takes no forward now stays in its place, dimmed.",
                   [AMINA, with_(LESSONS, refusal="Read only"), BILAL],
                   dimmed(["c:0C", "f:A1", "f:B2"], refused=("c:0C",)), [])
    yield row_case("r5", "A group left, a blocked key, a request we have not accepted, an old conference and a relay "
                         "friend are never listed.",
                   [AMINA, with_(LESSONS, gone="left"), chat("f:E5", "person", "Blocked", gone="blocked"),
                    chat("f:F6", "person", "Asks", gone="request"), chat("c:10", "group", "Old", gone="conference"),
                    chat("f:07", "person", "Relay", gone="relay")],
                   dimmed(["f:A1"]), [])
    yield row_case("r6", "A private message of a group does not go back to its group, where every member would read "
                         "it.",
                   [AMINA, LESSONS, FAMILY], dimmed(["c:0F", "f:A1"]), [], private_of="c:0C")
    yield row_case("r7", "A search finds any part of a title, without regard to case or marks.",
                   [chat("f:11", "person", "Émile Durand", latest=T0), chat("f:12", "person", "Jérémie", latest=T0 - 1),
                    chat("f:13", "person", "Yusuf", latest=T0 - 2)],
                   dimmed(["f:11", "f:12"]), [], query="  EMI ")
    yield row_case("r8", "A search in Arabic finds a title with its vowel marks, one without them, and the other way "
                         "round.",
                   [chat("f:21", "person", "مُحَمَّد", latest=T0), chat("f:22", "person", "محمد علي", latest=T0 - 1),
                    chat("f:23", "person", "Amina", latest=T0 - 2)],
                   dimmed(["f:21", "f:22"]), [], query="مُحمد")
    yield row_case("r9", "A search in Chinese finds the characters typed.",
                   [chat("f:31", "person", "王小明", latest=T0), chat("f:32", "person", "李明", latest=T0 - 1),
                    chat("f:33", "person", "王芳", latest=T0 - 2)],
                   dimmed(["f:31", "f:33"]), [], query="王")
    yield row_case("r10", "Saved Messages answers to its title in the language of the app.",
                   [with_(SAVED, title="Избранное"), AMINA], dimmed(["saved"]), [], query="избр")
    yield row_case("r11", "No row matches: the list is empty and says so.", CHATS, [], [], query="zzz")
    yield row_case("r12", "The chats marked stay marked while the search hides them, in the order they were marked.",
                   CHATS, dimmed(["c:0F", "f:A1"]), ["c:0C", "f:A1", "saved"], query="ami",
                   chosen=["c:0C", "f:A1", "saved"])
    yield row_case("r13", "A chat marked that goes while the picker is open takes its mark with it.",
                   [AMINA, with_(LESSONS, gone="left"), BILAL], dimmed(["f:A1", "f:B2"]), ["f:B2"],
                   chosen=["c:0C", "f:B2"])


def step(tapped, said, chosen):
    return {"tap": tapped, "said": said, "chosen": list(chosen)}


def choose_cases():
    yield {"letter": "c1", "says": "A tap marks a chat, another tap takes the mark away; nothing goes until Send.",
           "chats": [AMINA, BILAL, LESSONS], "taps": ["f:A1", "c:0C", "f:A1", "f:B2"],
           "expect": [step("f:A1", "marked", ["f:A1"]), step("c:0C", "marked", ["f:A1", "c:0C"]),
                      step("f:A1", "unmarked", ["c:0C"]), step("f:B2", "marked", ["c:0C", "f:B2"])]}
    yield {"letter": "c2", "says": "A row that takes no forward now takes no mark.",
           "chats": [AMINA, with_(LESSONS, refusal="Read only")], "taps": ["c:0C", "f:A1"],
           "expect": [step("c:0C", "dimmed", []), step("f:A1", "marked", ["f:A1"])]}
    many = [chat("f:%02X" % i, "person", "Person %02d" % i, latest=T0 - i * MINUTE) for i in range(1, MAX_CHATS + 2)]
    ids = [c["id"] for c in many]
    expect = [step(one, "marked", ids[:i + 1]) for i, one in enumerate(ids[:MAX_CHATS])]
    expect.append(step(ids[MAX_CHATS], "full", ids[:MAX_CHATS]))
    expect.append(step(ids[0], "unmarked", ids[1:MAX_CHATS]))
    expect.append(step(ids[MAX_CHATS], "marked", ids[1:MAX_CHATS + 1]))
    yield {"letter": "c3", "says": "A chat past the %d is refused and says why; a mark taken away makes room again."
                                   % MAX_CHATS,
           "chats": many, "taps": ids + [ids[0], ids[MAX_CHATS]], "expect": expect}


def message(id_, kind, gone=False):
    assert kind in ("text", "file", "album", "location")
    return {"id": id_, "kind": kind, "gone": gone}


def plan_cases():
    texts = [message("m1", "text"), message("m2", "text")]
    mixed = [message("m1", "text"), message("m2", "file"), message("m3", "album"), message("m4", "location")]
    cases = [
        ("p1", "Each message goes as a message of its own, in the order of the log, to each chat in the order it was "
               "marked.",
         [BILAL, LESSONS], texts, "",
         {"chats": [{"id": "f:B2", "sends": [{"send": "text", "message": "m1", "header": "people"},
                                             {"send": "text", "message": "m2", "header": "people"}]},
                    {"id": "c:0C", "sends": [{"send": "text", "message": "m1", "header": "people"},
                                             {"send": "text", "message": "m2", "header": "people"}]}],
          "deleted": 0}),
        ("p2", "The comment goes first, trimmed; a text into Saved Messages is written for Saved Messages.",
         [SAVED, AMINA], texts[:1], "  See this  \n",
         {"chats": [{"id": "saved", "sends": [{"send": "comment", "words": "See this"},
                                              {"send": "text", "message": "m1", "header": "saved"}]},
                    {"id": "f:A1", "sends": [{"send": "comment", "words": "See this"},
                                             {"send": "text", "message": "m1", "header": "people"}]}],
          "deleted": 0}),
        ("p3", "A comment of spaces goes not.",
         [AMINA], texts[:1], " \n\t",
         {"chats": [{"id": "f:A1", "sends": [{"send": "text", "message": "m1", "header": "people"}]}], "deleted": 0}),
        ("p4", "A file goes as a file, an album as one album, a location as a text; into Saved Messages as copies.",
         [LESSONS, SAVED], mixed, "",
         {"chats": [{"id": "c:0C", "sends": [{"send": "text", "message": "m1", "header": "people"},
                                             {"send": "file", "message": "m2"},
                                             {"send": "album", "message": "m3"},
                                             {"send": "text", "message": "m4", "header": "people"}]},
                    {"id": "saved", "sends": [{"send": "text", "message": "m1", "header": "saved"},
                                              {"send": "file", "message": "m2"},
                                              {"send": "album", "message": "m3"},
                                              {"send": "text", "message": "m4", "header": "saved"}]}],
          "deleted": 0}),
        ("p5", "A message deleted while the picker was open is left out and counted.",
         [AMINA], [message("m1", "text", gone=True), message("m2", "file")], "",
         {"chats": [{"id": "f:A1", "sends": [{"send": "file", "message": "m2"}]}], "deleted": 1}),
        ("p6", "Every message deleted and no comment: nothing goes anywhere.",
         [AMINA, BILAL], [message("m1", "text", gone=True)], "",
         {"chats": [], "deleted": 1}),
        ("p7", "Every message deleted, a comment: the comment still goes.",
         [AMINA], [message("m1", "text", gone=True)], "Look",
         {"chats": [{"id": "f:A1", "sends": [{"send": "comment", "words": "Look"}]}], "deleted": 1}),
    ]
    for letter, says, chosen, messages, comment, expect in cases:
        yield {"letter": letter, "says": says, "chosen": [{"id": c["id"], "kind": c["kind"]} for c in chosen],
               "messages": messages, "comment": comment, "expect": expect}


def outcome(chat_, went, refusal=""):
    return {"id": chat_["id"], "title": chat_["title"], "went": went, "refusal": refusal}


def result_cases():
    cases = [
        ("o1", "One chat chosen, and it took the forward: it opens, with no toast.",
         [outcome(LESSONS, True)], 0, {"open": "c:0C", "lines": [], "held": False, "sound": True}),
        ("o2", "Several chats: the person stays, and the toast counts them.",
         [outcome(AMINA, True), outcome(BILAL, True), outcome(SAVED, True)], 0,
         {"open": None, "lines": [["forwarded", 3]], "held": False, "sound": True}),
        ("o3", "A chat that took nothing is named with why, and the toast stays until it is closed.",
         [outcome(AMINA, True), outcome(LESSONS, False, "Read only")], 0,
         {"open": None, "lines": [["forwarded", 1], ["notSent", "Lessons", "Read only"]], "held": True,
          "sound": True}),
        ("o4", "A chat that took a part is named too: its text went, a file did not.",
         [outcome(AMINA, True), outcome(BILAL, True, "Bilal is offline.")], 0,
         {"open": None, "lines": [["forwarded", 2], ["notSent", "Bilal", "Bilal is offline."]], "held": True,
          "sound": True}),
        ("o5", "One chat that took nothing does not open, and no sound plays.",
         [outcome(LESSONS, False, "Read only")], 0,
         {"open": None, "lines": [["notSent", "Lessons", "Read only"]], "held": True, "sound": False}),
        ("o6", "Nothing went anywhere: no count, no sound.",
         [outcome(AMINA, False, "No network."), outcome(LESSONS, False, "Read only")], 0,
         {"open": None, "lines": [["notSent", "Amina", "No network."], ["notSent", "Lessons", "Read only"]],
          "held": True, "sound": False}),
        ("o7", "A message deleted meanwhile is said, after the rest.",
         [outcome(AMINA, True), outcome(BILAL, True)], 1,
         {"open": None, "lines": [["forwarded", 2], ["deleted"]], "held": False, "sound": True}),
        ("o8", "One chat that opens still hears of a message deleted meanwhile.",
         [outcome(AMINA, True)], 2, {"open": "f:A1", "lines": [["deleted"]], "held": False, "sound": True}),
        ("o9", "Everything was deleted: nothing went, and the toast says why.",
         [], 1, {"open": None, "lines": [["deleted"]], "held": False, "sound": False}),
    ]
    for letter, says, outcomes, deleted, expect in cases:
        yield {"letter": letter, "says": says, "outcomes": outcomes, "deleted": deleted, "expect": expect}


def glue(letter, says, android=(), desktop=(), ios=()):
    return {"letter": letter, "says": says,
            "tests": {"android": list(android), "desktop": list(desktop), "ios": list(ios)}}


def glues():
    yield glue("cases", "Every case of the rows, the taps, the plan and the result, through the client's own code.",
               android=["every_row_case", "every_choose_case", "every_plan_case", "every_result_case"],
               desktop=["everyRowCase", "everyChooseCase", "everyPlanCase", "everyResultCase"],
               ios=["testEveryRowCase", "testEveryChooseCase", "testEveryPlanCase", "testEveryResultCase"])
    yield glue("list", "The picker lists the chats of the list of chats in the order of the rule, dims those whose "
                       "Send is off with the words of their hint, and keeps its order while it is open.",
               android=["the_chats_of_the_list_become_the_rows_of_the_picker",
                        "the_rows_keep_their_place_when_presence_changes"],
               desktop=["theChatsOfTheListBecomeTheRowsOfThePicker", "theRowsKeepTheirPlaceWhileThePickerIsOpen"],
               ios=["testTheChatsOfTheListBecomeTheRowsOfThePicker", "testTheRowsKeepTheirPlaceWhenPresenceChanges"])
    yield glue("choose", "A click marks a row and another takes the mark away, Space too; a chat past the %d is "
                         "refused with its words; the bar names the chats marked and Send counts them." % MAX_CHATS,
               android=["a_tap_marks_a_row_and_the_bar_counts_them", "a_dimmed_row_takes_no_mark",
                        "the_twenty_first_chat_is_refused",
                        "the_marks_stay_while_the_search_hides_them_and_go_with_their_chat"],
               desktop=["aClickMarksARowAndTheBarCountsThem", "theKeysMoveMarkAndSend", "aDimmedRowTakesNoMark",
                        "theTwentyFirstChatIsRefused"],
               ios=["testATapMarksARowAndTheBarCountsThem", "testADimmedRowTakesNoMark", "testTheTwentyFirstChatIsRefused",
                    "testTheMarksStayWhileTheSearchHidesThemAndGoWithTheirChat"])
    yield glue("send", "Send goes to every chat chosen, Saved Messages included, each once, through a send path that "
                       "counts what it is handed; a chat that fails is named and the others still get theirs.",
               android=["a_forward_goes_to_every_chat_chosen_each_once",
                        "a_chat_that_fails_is_named_and_the_others_get_theirs", "two_messages_go_as_two_messages",
                        "a_file_here_is_taken_with_the_texts_and_goes_to_a_person_and_a_group"],
               desktop=["aForwardGoesToEveryChatChosenEachOnce", "aChatThatFailsIsNamedAndTheOthersGetTheirs"],
               ios=["testAForwardGoesToEveryChatChosenEachOnce", "testAChatThatFailsIsNamedAndTheOthersGetTheirs",
                    "testADeletedMessageIsLeftOutAndNothingPlays", "testTheSelectBarOfAGroupOffersForward"])
    yield glue("album", "An album goes on as one album with its caption, not as its files one by one.",
               android=["an_album_is_forwarded_as_one_album"],
               desktop=["anAlbumIsForwardedAsOneAlbum"])
    yield glue("caption", "A photo or a video goes on with the caption the chat shows under it, chosen alone or with "
                          "its caption: the file, then the caption right after it as a text without a header, as the "
                          "Send of a picture with a caption sends it, into Saved Messages too (inbox #153).",
               android=["a_picture_goes_with_its_caption"],
               desktop=["aPictureGoesWithItsCaption"])
    yield glue("words", "The most chats, and every word of the contract in the four languages.",
               android=["the_cap_is_the_one_of_the_rule", "the_words_of_the_forward_are_translated"],
               desktop=["theCapIsTheOneOfTheRule", "theWordsOfTheForwardAreTranslated"],
               ios=["testTheCapIsTheOneOfTheRule", "testTheWordsOfTheForwardAreTranslated"])


# ---- the checks ----

def wrong_cases(all_rows, all_choose, all_plans, all_results):
    for one in all_rows:
        said = rows(one["chats"], one["privateOf"], one["query"], one["chosen"])
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["letter"], one["says"], json.dumps(said, ensure_ascii=False))
    for one in all_choose:
        said = choose(one["chats"], one["taps"])
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["letter"], one["says"], json.dumps(said))
    for one in all_plans:
        said = plan(one["chosen"], one["messages"], one["comment"])
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["letter"], one["says"], json.dumps(said))
    for one in all_results:
        said = result(one["outcomes"], one["deleted"])
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["letter"], one["says"], json.dumps(said))
    full = [c for c in all_choose if any(step["said"] == "full" for step in c["expect"])]
    if not full:
        yield "no case refuses the chat past the most"


def clients_not_here():
    """The clients whose test files are not all in the tree yet: their port of the rule has not landed."""
    return [client for client, names in TEST_FILES.items() if not all((ROOT / name).is_file() for name in names)]


def missing_tests(all_glue):
    waiting = clients_not_here()
    for client, names in TEST_FILES.items():
        if client in waiting:
            continue
        body = "".join((ROOT / name).read_text(encoding="utf-8") for name in names)
        for one in all_glue:
            for test in one["tests"][client]:
                if "%s(" % test not in body:
                    yield "%s: no test %s in %s" % (one["letter"], test, ", ".join(names) or client)


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [
        str(Path(__file__).with_name("forward_target_vectors.json"))]
    all_rows, all_choose = list(row_cases()), list(choose_cases())
    all_plans, all_results, all_glue = list(plan_cases()), list(result_cases()), list(glues())
    wrong = list(wrong_cases(all_rows, all_choose, all_plans, all_results)) + list(missing_tests(all_glue))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    for client in clients_not_here():
        print("%s: its test files are not all here yet, so its tests are not checked" % client, file=sys.stderr)
    body = json.dumps({"rule": "docs/DESIGN-forward-multi.md, sections 4 to 6", "maxChats": MAX_CHATS,
                       "rows": all_rows, "choose": all_choose, "plan": all_plans, "result": all_results,
                       "glue": all_glue, "testFiles": TEST_FILES}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != body:
                    print("%s is not what build_forward_target_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(body)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
