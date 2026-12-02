#!/usr/bin/env python3
"""The shared test vectors of "Unread messages" in a conversation that was off the screen and is back (inbox #104): the
rule of design/DESIGN.md ("Unread messages.") as a reference implementation, the cases, and absence_vectors.json, which
the tests of the clients read.

    python3 -I build_absence_vectors.py [--check] [FILE]     FILE: absence_vectors.json next to this script

"cases" are calls of the pure function. "shown" are entries of the log in the order it shows them: "arrival" grows as
they come, "dateMs" is the date the client counts unread by, "counts" is whether the entry counts as unread, "entry" is
what it counts as, itself or its album. "absence" is how the log was left and is back, "nowMs" when the function is
called: at the return, or as an entry comes after it. In "expect", "count" entries came, the line stands over "entry"
(-1 with none), the view "moves" to it, and "goesOn" is whether what comes at "nowMs" is still of the absence.

"glue" is what a client does round the function, in words, with the tests that hold each client to it: none in a client
that has no port of the rule. What a case comes to is written by hand and must be what the reference says, and a test
that is named must be in the file of its client.
"""
import json
import sys
from pathlib import Path

SECOND = 1_000
MINUTE = 60 * SECOND
HOUR = 60 * MINUTE
SLACK_MS = 2 * SECOND
CATCH_UP_MS = 30 * SECOND
NONE = -1
# The entries 1 to 9 were in the log as it was left; it was back an hour later.
LEFT = 1_764_576_000_000
BACK = LEFT + HOUR
NEXT = 10

ROOT = Path(__file__).resolve().parents[2]
TEST_FILES = {
    "android": "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
               "AirUnreadMarkTest.java",
    "desktop": "khandaq-desktop/test/widget/chatdisplayorder_test.cpp",
    "ios": "khandaq-ios/AntidoteTests/AirAbsenceTests.swift",
}


def goes_on(absence, now):
    """A client cut off at the return gets what it missed after it, for a while and until the person's first touch."""
    return absence["catchesUp"] and not absence["touched"] and 0 <= now - absence["backMs"] <= CATCH_UP_MS


def reference(case):
    absence, now = case["absence"], case["nowMs"]
    of_the_absence = now == absence["backMs"] or goes_on(absence, now)
    came = [row["entry"] for row in case["shown"]
            if of_the_absence and row["counts"] and row["arrival"] >= absence["nextArrival"]
            and row["dateMs"] + SLACK_MS >= absence["leftMs"]]
    return {"count": len(set(came)), "entry": came[0] if came else NONE, "moves": bool(came) and absence["atEnd"],
            "goesOn": goes_on(absence, now)}


def theirs(arrival, date, album=None):
    return {"arrival": arrival, "dateMs": date, "counts": True, "entry": arrival if album is None else album}


def not_counted(arrival, date):
    return dict(theirs(arrival, date), counts=False)


def came(count):
    """Messages of others, a second apart from a second after the leaving."""
    return [theirs(NEXT + i, LEFT + (i + 1) * SECOND) for i in range(count)]


def case(letter, says, shown, count, entry=NONE, moves=False, goes=False, next_arrival=NEXT, left=LEFT, at_end=True,
         cut_off=False, touched=False, now=BACK):
    return {"letter": letter, "says": says, "shown": shown,
            "absence": {"nextArrival": next_arrival, "leftMs": left, "atEnd": at_end, "backMs": BACK,
                        "catchesUp": cut_off, "touched": touched},
            "nowMs": now, "expect": {"count": count, "entry": entry, "moves": moves, "goesOn": goes}}


def cases():
    yield case("a", "Left at the end of the log, the view goes to the line over the first of the three that came.",
               came(3), 3, 10, moves=True)
    yield case("a", "An entry that came before the leaving is not of the absence, whatever its date.",
               [theirs(8, LEFT - MINUTE), theirs(9, LEFT + SECOND)] + came(2), 2, 10, moves=True)

    yield case("b", "Left further up, the line stands over the first that came and the view stays.",
               came(3), 3, 10, at_end=False)

    yield case("d", "Messages of ours from another device make no line.",
               [not_counted(10, LEFT + SECOND), not_counted(11, LEFT + 2 * SECOND)], 0)
    yield case("d", "Among what counts as unread, what does not carries no line and is not counted.",
               [not_counted(10, LEFT + SECOND), theirs(11, LEFT + 2 * SECOND), not_counted(12, LEFT + 3 * SECOND),
                theirs(13, LEFT + 4 * SECOND)], 2, 11, moves=True)

    yield case("e", "An album after three messages counts once.",
               came(3) + [theirs(13 + i, LEFT + (4 + i) * SECOND, album=13) for i in range(4)], 4, 10, moves=True)
    yield case("e", "An album that came first carries the line, over all of it.",
               [theirs(10, LEFT + SECOND, album=10), theirs(11, LEFT + SECOND, album=10),
                theirs(12, LEFT + 2 * SECOND)], 2, 10, moves=True)
    yield case("e", "An album begun before the leaving, some of which came since, carries the line over all of it.",
               [theirs(9, LEFT - SECOND, album=9), theirs(10, LEFT + SECOND, album=9),
                theirs(11, LEFT + 2 * SECOND)], 2, 9, moves=True)

    yield case("f", "A second absence counts from its own leaving: the line goes to the first that came since.",
               came(3), 2, 11, moves=True, next_arrival=11, left=LEFT + SECOND + 1)

    yield case("h", "Nothing came: no line.", [], 0)
    yield case("h", "Only entries from before the leaving are there: no line.",
               [theirs(8, LEFT - MINUTE), theirs(9, LEFT - SECOND)], 0)

    yield case("l", "A row dated before the leaving stands at its own time and carries no line; what came live does.",
               [theirs(11, LEFT - HOUR), theirs(10, LEFT + SECOND)], 1, 10, moves=True)
    yield case("l", "An entry dated two seconds before the leaving was noted is of the absence.",
               [theirs(10, LEFT - SLACK_MS)], 1, 10, moves=True)
    yield case("l", "An entry dated a millisecond before that is not.", [theirs(10, LEFT - SLACK_MS - 1)], 0)
    yield case("l", "The first as the log shows them carries the line, whatever came first.",
               [theirs(11, LEFT + 5 * SECOND), theirs(10, LEFT + 20 * SECOND)], 2, 11, moves=True)

    yield case("m", "Only rows dated before the leaving came: no line.",
               [theirs(10, LEFT - HOUR), theirs(11, LEFT - HOUR // 2)], 0)

    yield case("n", "A client cut off at the return that has got nothing yet: no line, and the absence goes on.",
               [], 0, goes=True, cut_off=True)
    yield case("n", "What it gets 29 seconds after the return carries the line.",
               [theirs(10, BACK + 29 * SECOND)], 1, 10, moves=True, goes=True, cut_off=True, now=BACK + 29 * SECOND)
    yield case("n", "So does what it gets 30 seconds after the return.",
               [theirs(10, BACK + CATCH_UP_MS)], 1, 10, moves=True, goes=True, cut_off=True, now=BACK + CATCH_UP_MS)
    yield case("n", "What came until the return and what comes after it are one absence, with one first.",
               came(2) + [theirs(12, BACK + 5 * SECOND)], 3, 10, moves=True, goes=True, cut_off=True,
               now=BACK + 5 * SECOND)
    yield case("n", "Left further up, the view stays after the return as well.",
               [theirs(10, BACK + 5 * SECOND)], 1, 10, goes=True, at_end=False, cut_off=True, now=BACK + 5 * SECOND)
    yield case("n", "The date of a row decides after the return as it does at it.",
               [theirs(10, LEFT - 10 * MINUTE)], 0, goes=True, cut_off=True, now=BACK + 5 * SECOND)
    yield case("n", "A client that was not cut off has missed nothing: what comes after the return makes no line.",
               [theirs(10, BACK + SECOND)], 0, now=BACK + SECOND)

    yield case("o", "A millisecond past the 30 seconds the absence is over: no line.",
               [theirs(10, BACK + CATCH_UP_MS + 1)], 0, cut_off=True, now=BACK + CATCH_UP_MS + 1)
    yield case("o", "A clock set back behind the return ends it too: no line.",
               [theirs(10, BACK - 1)], 0, cut_off=True, now=BACK - 1)

    yield case("p", "The person has touched the conversation since the return: what comes makes no line.",
               [theirs(10, BACK + 10 * SECOND)], 0, cut_off=True, touched=True, now=BACK + 10 * SECOND)
    yield case("p", "What came until the return has its line, touched or not.",
               came(3), 3, 10, moves=True, cut_off=True, touched=True)

    yield case("q", "Written by a clock five minutes behind ours, dated by its receipt: the line is there.",
               [theirs(10, LEFT + 10 * SECOND)], 1, 10, moves=True)

    # One row of a group's history, written ten minutes before the leaving, received five seconds after it.
    yield case("r1", "A row of a group's history in a client that shows the catch-up by the time of receipt: the line "
                     "is there.", [theirs(10, LEFT + 5 * SECOND)], 1, 10, moves=True)
    yield case("r1", "The same row in a client that shows the catch-up by the time of sending: no line.",
               [theirs(10, LEFT - 10 * MINUTE)], 0)
    yield case("r2", "A private message written before the leaving and received after it, dated by its receipt: the "
                     "line is there.", [theirs(10, LEFT + 5 * SECOND)], 1, 10, moves=True)


def glue(letter, says, android=(), desktop=(), ios=()):
    return {"letter": letter, "says": says,
            "tests": {"android": list(android), "desktop": list(desktop), "ios": list(ios)}}


ANDROID_WIRING = "a_chat_tells_its_mark_that_it_is_left_back_and_worked_in"
ANDROID_CATCH_UP = "vectors_n_o_and_p_what_was_missed_comes_under_the_mark"
IOS_PERSON = "testAChatWithAPersonIsBackAtTheFirstThatCame"
IOS_CATCH_UP = "testAChatWithAPersonKeepsTheLineInViewWhileItCatchesUp"
IOS_GROUP = "testAGroupIsBackAtTheFirstThatCameAndWhatWeSendLeavesTheLine"


def glues():
    yield glue("leaving",
               "The conversation in front is left when it goes off the screen. On a computer its window is minimised "
               "or hidden in the tray, the app is hidden or, where the system tells so, the window is on another "
               "desktop or covered whole; on a phone the app is in the background, the screen is off or another "
               "screen stands over the conversation. Two of these at once are one absence. What the log holds, the "
               "time and whether the view stands at the end of the log are noted then.",
               android=[ANDROID_WIRING],
               desktop=["absenceA_theWindowIsBackAtTheFirstThatCame", "leaving_theAppHiddenAndSeenAgain",
                        "leaving_coveredAndMinimizedIsOneAbsence", "leaving_onlyTheWindowTheChatIsInCounts",
                        "leaving_aCoveredWindowIsShownWhereItHidesNothing"],
               ios=["testLeaving_theBackgroundOrAnotherScreenLeavesTheConversation",
                    "testWhatCameIsWhatWasNotInTheLogAndAnAlbumIsOne", IOS_PERSON, IOS_GROUP])
    yield glue("return",
               "It is back when it is on the screen again; a window shown while it is minimised is not. The line is "
               "put once for an absence, and a view that goes to it opens there, as a conversation with unread "
               "messages does.",
               android=[ANDROID_WIRING, "vector_a_back_in_the_chat_its_log_goes_to_the_first_that_came"],
               desktop=["absenceA_theWindowIsBackAtTheFirstThatCame", "absenceA_whatFitsInTheViewStandsAtItsFoot",
                        "aWindowShownMinimizedIsNotBackYet"],
               ios=["testReturn_backInFrontWithNothingOverIt", IOS_PERSON, IOS_GROUP])
    yield glue("c",
               "A window that is inactive, or covered in part, is on the screen: no line, and the view stays. A phone "
               "has a conversation on the screen while it is in front, as for its notifications.",
               android=[ANDROID_WIRING],
               desktop=["absenceC_aWindowOnlyInactiveDoesNotMove"],
               ios=["testC_inactiveAloneStaysOnTheScreen"])
    yield glue("f",
               "The line of a second absence takes the place of the first one's; a view that stays does not move as "
               "the line goes from above it.",
               android=["vector_f_a_second_absence_moves_the_mark"],
               desktop=["absenceF_theSecondAbsenceTakesTheLine", "absenceF_theViewStaysAsTheLineGoesFromAboveIt",
                        "absenceB_thePersonWhoReadsFurtherUpStaysThere"],
               ios=["testF_aSecondAbsenceTakesTheLine"])
    yield glue("g",
               "A message we send takes the view to the end of the log; the line stays where it is.",
               android=["vector_g_one_of_ours_leaves_the_mark_where_it_is"],
               desktop=["absenceG_whatWeSendTakesTheViewToTheEnd"],
               ios=[IOS_GROUP])
    yield glue("i",
               "A view that a search or a jump took off the end of the log stands further up and stays. A log that "
               "shows what a search found, or the files alone, takes no line.",
               android=["vector_i_left_with_a_search_in_it_the_chat_marks_nothing"],
               desktop=["absenceI_aSearchOrAJumpKeepsTheView"],
               ios=["testI_aSearchTakesNoLineAndAViewFurtherUpStays"])
    yield glue("j",
               "A conversation left for another one, also while its window is off the screen, is opened from the "
               "list: its unread count puts the line, and no absence does.",
               android=["vector_j_what_was_unread_as_the_chat_opened_comes_first"],
               desktop=["absenceJ_aChatOpenedFromTheListIsNoAbsence",
                        "leaving_aChatHiddenInACoveredWindowIsNoAbsence"],
               ios=["testJ_aConversationLeftForAnotherOneOpensByItsUnreadCount"])
    yield glue("k",
               "Back with nothing of others in between, also twice in a row: the line and the view stay where they "
               "were.",
               android=["vectors_d_h_and_k_with_nothing_from_others_the_mark_stays"],
               desktop=["absenceK_backTwiceWithNothingBetween", "absenceH_nothingCame",
                        "absenceD_oursFromAnotherDeviceMakeNoLine"],
               ios=["testK_backTwiceWithNothingBetween"])
    yield glue("n",
               "While the absence goes on a view at the line rests there: what comes next takes the line no further "
               "than to the top of the view.",
               android=[ANDROID_CATCH_UP],
               desktop=["absenceN_whatWasMissedTakesTheLineAsItComes", "absenceN_theLineOfTheReturnStaysInView"],
               ios=["testN_whatWasMissedComesUnderTheLine", "testTheAppStoppedWhereItsBeatsStopped", IOS_CATCH_UP])
    yield glue("p",
               "The first touch of the person ends that: the wheel, a key that scrolls, the bar, a press in the log, "
               "typing, sending, a search, a quote or a date followed. From then on the line moves the view no more.",
               android=[ANDROID_CATCH_UP, ANDROID_WIRING,
                        "vector_p_a_touch_before_the_first_load_leaves_the_log_where_it_is",
                        "vector_p_a_touch_as_the_log_goes_to_the_mark_leaves_it_there"],
               desktop=["absenceP_thePersonAtWorkSeesItAsItComes", "absenceP_theFirstTouchEndsTheRest"],
               ios=["testP_theFirstTouchEndsIt", IOS_CATCH_UP])
    yield glue("r1",
               "A row of a group's history is dated as the client shows it: by its receipt on Android, by the time it "
               "was sent on iOS, and on the desktop a text by the time it was sent and a file by its receipt.",
               android=[ANDROID_WIRING],
               desktop=["absenceL_aRowDatedBeforeItCarriesNoLine", "absenceM_onlyRowsDatedBeforeItMakeNoLine"],
               ios=["testR1_aRowOfTheHistoryIsDatedWhenItWasSent"])


def wrong_cases(all_cases):
    for one in all_cases:
        said = reference(one)
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["letter"], one["says"], json.dumps(said))


def missing_tests(all_glue):
    for client, name in TEST_FILES.items():
        text = (ROOT / name).read_text(encoding="utf-8") if name else ""
        for one in all_glue:
            for test in one["tests"][client]:
                if "%s(" % test not in text:
                    yield "%s: no test %s in %s" % (one["letter"], test, name)


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("absence_vectors.json"))]
    all_cases, all_glue = list(cases()), list(glues())
    wrong = list(wrong_cases(all_cases)) + list(missing_tests(all_glue))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": "design/DESIGN.md, \"Unread messages.\"", "slackMs": SLACK_MS,
                       "catchUpMs": CATCH_UP_MS, "cases": all_cases, "glue": all_glue, "testFiles": TEST_FILES},
                      ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_absence_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
