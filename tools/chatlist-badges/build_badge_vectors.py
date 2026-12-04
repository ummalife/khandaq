#!/usr/bin/env python3
"""The shared test vectors of the badges of the chat list (task 19, part B): the new reactions to our messages and the
unread mentions of us, as docs/DESIGN-chatlist-badges.md defines them, as a reference implementation, the cases, and
badge_vectors.json, which the tests of the clients read.

    python3 -I build_badge_vectors.py [--check] [FILE]     FILE: badge_vectors.json next to this script

"chat" cases run "events" over the messages a chat holds and say what its row and its jump buttons show at the end:
"reactions" (how many new ones, the emoji of the newest, the message a tap leads to first) and "mentions" (how many,
the message a tap leads to first). "seen" cases say whether a row of the log counts as seen, from its place and the
place of the log on the screen. "flags" cases say which marks the row of the chat list shows, in their order from the
start edge to the end edge. "open" cases say where a conversation opened from the list stands. "count" cases say how
a count is written, before a client puts it in the digits of the app's language.

"glue" is what a client does round the pure functions, in words, with the tests that hold each client to it. What a
case comes to is written by hand and must be what the reference says, and a test that is named must be in the file
of its client.
"""
import json
import sys
from pathlib import Path

ME = "K_ME"
ROOT = Path(__file__).resolve().parents[2]
TEST_FILES = {
    "android": ["khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
                + name for name in ("ChatBadgesTest.java", "ChatBadgeBookTest.java", "ChatBadgeRowTest.java",
                                    "ChatBadgeJumpsTest.java")],
    "desktop": ["khandaq-desktop/test/model/chatbadges_test.cpp",
                "khandaq-desktop/test/model/chathistory_test.cpp",
                "khandaq-desktop/test/model/airmodel_test.cpp",
                "khandaq-desktop/test/persistence/dbschema_test.cpp",
                "khandaq-desktop/test/widget/airlistview_test.cpp",
                "khandaq-desktop/test/widget/chatbadgejump_test.cpp"],
    "ios": ["khandaq-ios/AntidoteTests/ChatBadgesTests.swift",
            "khandaq-ios/AntidoteTests/GroupPacketCopiesTests.swift"],
}
COUNT_CAP = 99
FLAG_ORDER = ["transit", "reaction", "mention", "unread", "pin"]


# ---------------------------------------------------------------------------------------------------------------
# The reference.


class Chat:
    """One chat on one device: its messages in the order the log shows them, the reactions each holds, the new
    reactions to our messages and the unread mentions of us that are not seen yet."""

    def __init__(self, case):
        self.kind = case["kind"]
        self.me = case.get("me", ME)
        self.blocked = set(case.get("blocked", []))
        self.hidden = set(case.get("hidden", []))
        self.messages = {}
        self.order = []
        self.new_reactions = []          # [message id, reactor, emoji], in the order they came
        self.mentions = []               # message ids, in the order they came
        for message in case.get("messages", []):
            self.add_message(dict(message), counts=False)

    # -- what a message is

    def position(self, message_id):
        return self.order.index(message_id)

    def is_ours(self, message):
        return message["author"] == self.me

    def counts_from(self, key):
        return key != self.me and key not in self.blocked and key not in self.hidden

    def mentions_us(self, message):
        if self.kind != "group" or self.is_ours(message) or message.get("private"):
            return False
        if not self.counts_from(message["author"]):
            return False
        return self.me in message.get("mentions", []) or message.get("replyTo") == self.me

    # -- events

    def add_message(self, message, counts=True):
        if message["id"] in self.messages:
            return                                   # a copy that came again: by history sync, a relay
        message.setdefault("reactions", {})
        message.setdefault("seen", not counts)
        self.messages[message["id"]] = message
        self.order.insert(message.get("at", len(self.order)), message["id"])
        if counts and self.mentions_us(message):
            self.mentions.append(message["id"])

    def react(self, message_id, reactor, emoji):
        """One reaction per person per message: an add replaces the one they had."""
        message = self.messages.get(message_id)
        if message is None:
            return                                   # a reaction to a message this device does not hold
        if message["reactions"].get(reactor) == emoji:
            return                                   # it was there: a reaction that came again is no new one
        message["reactions"][reactor] = emoji
        self.new_reactions = [r for r in self.new_reactions if r[:2] != [message_id, reactor]]
        if self.is_ours(message) and self.counts_from(reactor):
            self.new_reactions.append([message_id, reactor, emoji])

    def unreact(self, message_id, reactor):
        message = self.messages.get(message_id)
        if message is None:
            return
        message["reactions"].pop(reactor, None)
        self.new_reactions = [r for r in self.new_reactions if r[:2] != [message_id, reactor]]

    def edit(self, message_id, mentions, reply_to=None):
        message = self.messages.get(message_id)
        if message is None:
            return
        message["mentions"] = mentions
        if reply_to is not None:
            message["replyTo"] = reply_to
        listed = message_id in self.mentions
        if listed and not self.mentions_us(message):
            self.mentions.remove(message_id)
        elif not listed and not message["seen"] and self.mentions_us(message):
            self.mentions.append(message_id)

    def seen(self, message_id):
        message = self.messages.get(message_id)
        if message is None:
            return
        message["seen"] = True
        self.new_reactions = [r for r in self.new_reactions if r[0] != message_id]
        self.mentions = [m for m in self.mentions if m != message_id]

    def delete(self, message_id):
        if message_id not in self.messages:
            return
        del self.messages[message_id]
        self.order.remove(message_id)
        self.new_reactions = [r for r in self.new_reactions if r[0] != message_id]
        self.mentions = [m for m in self.mentions if m != message_id]

    def block(self, key):
        self.blocked.add(key)
        self.new_reactions = [r for r in self.new_reactions if r[1] != key]
        self.mentions = [m for m in self.mentions if self.messages[m]["author"] != key]

    def mark_mentions_read(self):
        """Mark all as read on the @ button: the mentions go, each of their messages counts as seen for them."""
        for message_id in self.mentions:
            self.messages[message_id]["seen"] = True
        self.mentions = []

    def mark_reactions_seen(self):
        """Mark all as read on the reaction button: the new reactions go; the messages keep their state otherwise."""
        self.new_reactions = []

    def clear_history(self):
        self.messages = {}
        self.order = []
        self.new_reactions = []
        self.mentions = []

    def run(self, event):
        what = event["do"]
        if what == "message":
            self.add_message({k: v for k, v in event.items() if k != "do"})
        elif what == "react":
            self.react(event["msg"], event["by"], event["emoji"])
        elif what == "unreact":
            self.unreact(event["msg"], event["by"])
        elif what == "edit":
            self.edit(event["msg"], event.get("mentions", []), event.get("replyTo"))
        elif what == "seen":
            self.seen(event["msg"])
        elif what == "delete":
            self.delete(event["msg"])
        elif what == "block":
            self.block(event["key"])
        elif what == "markMentionsRead":
            self.mark_mentions_read()
        elif what == "markReactionsSeen":
            self.mark_reactions_seen()
        elif what == "clearHistory":
            self.clear_history()
        else:
            raise ValueError("unknown event %r" % what)

    # -- what the row and the jump buttons show

    def first(self, ids):
        return min(ids, key=self.position) if ids else None

    def state(self):
        reacted = sorted({r[0] for r in self.new_reactions}, key=self.position)
        return {
            "reactions": {"count": len(self.new_reactions), "messages": len(reacted),
                          "emoji": self.new_reactions[-1][2] if self.new_reactions else None,
                          "target": reacted[0] if reacted else None},
            "mentions": {"count": len(self.mentions), "target": self.first(self.mentions)},
        }


def run_chat(case):
    chat = Chat(case)
    for event in case["events"]:
        chat.run(event)
    return chat.state()


def is_seen(row_top, row_bottom, view_top, view_bottom, on_screen):
    """A row is seen while the conversation is on the screen and at least half of the row, or of the log when the
    row is taller than the log, stands inside the visible part of the log."""
    if not on_screen or row_bottom <= row_top or view_bottom <= view_top:
        return False
    inside = min(row_bottom, view_bottom) - max(row_top, view_top)
    return inside * 2 >= min(row_bottom - row_top, view_bottom - view_top)


def flags(row):
    """The marks at the end of the second line of a row of the chat list, from the start edge to the end edge. A
    muted chat shows the same marks: muting stops the sound and the notification, not the list."""
    shown = []
    if row.get("transit", 0) > 0:
        shown.append("transit")
    if row.get("reactions", 0) > 0:
        shown.append("reaction")
    if row.get("mentions", 0) > 0:
        shown.append("mention")
    if row.get("unread", 0) > 0:
        shown.append("unread")
    if row.get("pinned") and not {"reaction", "mention", "unread"} & set(shown):
        shown.append("pin")
    return shown


def open_at(row):
    """Where a conversation opened from its row stands: the unread line, the first unread mention, the first message
    with a new reaction, or the end of the log."""
    if row.get("unread", 0) > 0:
        return {"at": "unread"}
    if row.get("mentionTarget"):
        return {"at": "mention", "msg": row["mentionTarget"]}
    if row.get("reactionTarget"):
        return {"at": "reaction", "msg": row["reactionTarget"]}
    return {"at": "end"}


def count_text(count):
    return "%d+" % COUNT_CAP if count > COUNT_CAP else str(count)


# ---------------------------------------------------------------------------------------------------------------
# The cases.


def msg(message_id, author, **more):
    return dict({"id": message_id, "author": author}, **more)


def ours(message_id, **more):
    return msg(message_id, ME, **more)


def chat_case(name, says, kind, messages, events, expect, **more):
    return dict({"name": name, "says": says, "kind": kind, "me": ME, "messages": messages, "events": events,
                 "expect": expect}, **more)


def reactions(count=0, messages=0, emoji=None, target=None):
    return {"count": count, "messages": messages, "emoji": emoji, "target": target}


def mentions(count=0, target=None):
    return {"count": count, "target": target}


def expect(r=None, m=None):
    return {"reactions": r or reactions(), "mentions": m or mentions()}


def react(message_id, by, emoji):
    return {"do": "react", "msg": message_id, "by": by, "emoji": emoji}


def unreact(message_id, by):
    return {"do": "unreact", "msg": message_id, "by": by}


def seen(message_id):
    return {"do": "seen", "msg": message_id}


def came(message_id, author, **more):
    return dict({"do": "message", "id": message_id, "author": author}, **more)


THREE = [ours("m1"), msg("m2", "K_A"), ours("m3")]


def chat_cases():
    # Reactions, between two people and in a group.
    yield chat_case("r1", "Their reaction to our message is new until that message is seen.", "person", THREE,
                    [react("m1", "K_A", "❤️")], expect(reactions(1, 1, "❤️", "m1")))
    yield chat_case("r2", "Our own reaction is never new, nor theirs to their own message.", "person", THREE,
                    [react("m1", ME, "👍"), react("m2", "K_A", "👍"), react("m2", ME, "❤️")], expect())
    yield chat_case("r3", "Seen, the reacted message gives its new reactions up.", "person", THREE,
                    [react("m1", "K_A", "❤️"), seen("m1")], expect())
    yield chat_case("r4", "Several: the count is of reactions, the emoji is the newest, a tap goes to the first "
                    "message in the log.", "group", [ours("m1"), msg("m2", "K_A"), ours("m3")],
                    [react("m3", "K_A", "👍"), react("m1", "K_B", "❤️"), react("m3", "K_B", "😂")],
                    expect(reactions(3, 2, "😂", "m1")))
    yield chat_case("r5", "A reaction taken back before it was seen goes; the badge goes with the last one.",
                    "person", THREE, [react("m1", "K_A", "❤️"), unreact("m1", "K_A")], expect())
    yield chat_case("r6", "A reaction changed before it was seen is one new reaction, the new emoji.", "person",
                    THREE, [react("m1", "K_A", "👍"), react("m1", "K_A", "❤️")],
                    expect(reactions(1, 1, "❤️", "m1")))
    yield chat_case("r7", "A reaction taken back after it was seen changes nothing.", "person", THREE,
                    [react("m1", "K_A", "❤️"), seen("m1"), unreact("m1", "K_A")], expect())
    yield chat_case("r8", "A reaction the message already holds is no new one when it comes again: a history sync, "
                    "a packet sent twice, a restart.", "group",
                    [ours("m1", reactions={"K_A": "❤️"}), msg("m2", "K_A")],
                    [react("m1", "K_A", "❤️")], expect())
    yield chat_case("r9", "A reaction to a message this device does not hold counts nothing.", "group", THREE,
                    [react("m9", "K_A", "❤️")], expect())
    yield chat_case("r10", "A blocked person and a member whose messages are hidden here count nothing; blocking "
                    "takes back what they had.", "group", THREE,
                    [react("m1", "K_A", "❤️"), react("m1", "K_H", "👍"), {"do": "block", "key": "K_A"}],
                    expect(), hidden=["K_H"])
    yield chat_case("r11", "Two members on one message are two new reactions on one message.", "group",
                    THREE, [react("m1", "K_A", "❤️"), react("m1", "K_B", "👍")],
                    expect(reactions(2, 1, "👍", "m1")))
    yield chat_case("r15", "A reaction changed after the first was seen is new again; one taken back and given "
                    "again too.", "person", THREE,
                    [react("m1", "K_A", "👍"), seen("m1"), react("m1", "K_A", "❤️"), react("m3", "K_A", "👍"),
                     seen("m3"), unreact("m3", "K_A"), react("m3", "K_A", "👍")],
                    expect(reactions(2, 2, "👍", "m1")))
    yield chat_case("r12", "Our message deleted takes its new reactions with it.", "person", THREE,
                    [react("m1", "K_A", "❤️"), react("m3", "K_A", "👍"), {"do": "delete", "msg": "m1"}],
                    expect(reactions(1, 1, "👍", "m3")))
    yield chat_case("r13", "Clearing the history clears both badges.", "group", THREE,
                    [react("m1", "K_A", "❤️"), came("m4", "K_B", mentions=[ME]), {"do": "clearHistory"}], expect())
    yield chat_case("r16", "Mark all as read of one button clears its own badge only.", "group", THREE,
                    [react("m1", "K_A", "❤️"), came("m4", "K_B", mentions=[ME]), came("m5", "K_B", mentions=[ME]),
                     {"do": "markMentionsRead"}, react("m3", "K_B", "👍")], expect(reactions(2, 2, "👍", "m1")))
    yield chat_case("r17", "The same for the reactions; a mention that comes after counts.", "group", THREE,
                    [react("m1", "K_A", "❤️"), came("m4", "K_B", mentions=[ME]), {"do": "markReactionsSeen"},
                     came("m5", "K_B", mentions=[ME])], expect(m=mentions(2, "m4")))
    yield chat_case("r14", "Reactions that the messages held when this version came are not new.", "group",
                    [ours("m1", reactions={"K_A": "❤️", "K_B": "👍"})], [], expect())

    # Mentions, in a group only.
    yield chat_case("m1", "A message that names us by our key in this group is an unread mention until it is seen.",
                    "group", THREE, [came("m4", "K_A", mentions=["K_B", ME])], expect(m=mentions(1, "m4")))
    yield chat_case("m2", "A name in the words without our key in the block is no mention.", "group", THREE,
                    [came("m4", "K_A", mentions=["K_B"], text="@Me hello")], expect())
    yield chat_case("m3", "Seen, the mention goes; several go one by one, the first in the log first.", "group",
                    THREE, [came("m4", "K_A", mentions=[ME]), came("m5", "K_B", mentions=[ME]),
                            came("m6", "K_A", mentions=[ME]), seen("m4")], expect(m=mentions(2, "m5")))
    yield chat_case("m4", "Our own message naming us, a private message and a message of a blocked or hidden member "
                    "are no mention.", "group", THREE,
                    [came("m4", ME, mentions=[ME]), came("m5", "K_A", mentions=[ME], private=True),
                     came("m6", "K_X", mentions=[ME]), came("m7", "K_H", mentions=[ME])], expect(),
                    blocked=["K_X"], hidden=["K_H"])
    yield chat_case("m5", "A reply to our message is a mention of us.", "group", THREE,
                    [came("m4", "K_A", replyTo=ME)], expect(m=mentions(1, "m4")))
    yield chat_case("m6", "A mention that a history sync brings counts, in its place in the log, once.", "group",
                    THREE, [came("m4", "K_A", mentions=[ME], at=1), came("m4", "K_A", mentions=[ME], at=1)],
                    expect(m=mentions(1, "m4")))
    yield chat_case("m7", "An edit that takes us out of the block takes the mention back; one that puts us in an "
                    "unseen message makes one; one in a message seen already does not.", "group",
                    THREE + [msg("m5", "K_B")],
                    [came("m4", "K_A", mentions=[ME]), {"do": "edit", "msg": "m4", "mentions": []},
                     came("m6", "K_A", mentions=[]), {"do": "edit", "msg": "m6", "mentions": [ME]},
                     {"do": "edit", "msg": "m5", "mentions": [ME]}], expect(m=mentions(1, "m6")))
    yield chat_case("m8", "The mention deleted for everyone goes.", "group", THREE,
                    [came("m4", "K_A", mentions=[ME]), {"do": "delete", "msg": "m4"}], expect())
    yield chat_case("m9", "Between two people nothing is a mention.", "person", THREE,
                    [came("m4", "K_A", mentions=[ME]), came("m5", "K_A", replyTo=ME)], expect())
    yield chat_case("m11", "The first in the log leads, not the first to come: a history sync puts an older mention "
                    "above one that came live.", "group", THREE,
                    [came("m5", "K_A", mentions=[ME]), came("m4", "K_B", mentions=[ME], at=1)],
                    expect(m=mentions(2, "m4")))
    yield chat_case("m10", "Both at once, and seen together when one message has both.", "group",
                    [ours("m1"), msg("m2", "K_A")],
                    [react("m1", "K_A", "❤️"), came("m3", "K_A", mentions=[ME]), came("m4", "K_B", mentions=[ME]),
                     seen("m3")], expect(reactions(1, 1, "❤️", "m1"), mentions(1, "m4")))


def seen_case(name, says, row, view, on_screen, result):
    return {"name": name, "says": says, "row": row, "view": view, "onScreen": on_screen, "expect": result}


def seen_cases():
    yield seen_case("s1", "A row whole in the log is seen.", [100, 160], [0, 600], True, True)
    yield seen_case("s2", "Half of a row is enough.", [570, 630], [0, 600], True, True)
    yield seen_case("s3", "Less than half of it is not.", [571, 631], [0, 600], True, False)
    yield seen_case("s4", "A row taller than the log is seen when it fills half of the log.", [-300, 1500], [0, 600],
                    True, True)
    yield seen_case("s5", "A tall row that shows only its top edge is not.", [301, 1500], [0, 600], True, False)
    yield seen_case("s6", "Nothing is seen while the conversation is off the screen (MSG-16).", [100, 160], [0, 600],
                    False, False)
    yield seen_case("s7", "A row out of the log is not seen.", [700, 760], [0, 600], True, False)


def flag_case(name, says, row, result):
    return {"name": name, "says": says, "row": row, "expect": result}


def flag_cases():
    yield flag_case("f1", "Nothing: no marks.", {}, [])
    yield flag_case("f2", "The mention stands next to the unread count, before it.", {"unread": 5, "mentions": 1},
                    ["mention", "unread"])
    yield flag_case("f3", "All of them, in their order.",
                    {"transit": 2, "muted": True, "reactions": 3, "mentions": 2, "unread": 7},
                    ["transit", "reaction", "mention", "unread"])
    yield flag_case("f4", "A mention seen in part: the @ stays alone when the count is gone.", {"mentions": 1},
                    ["mention"])
    yield flag_case("f5", "A new reaction without unread messages.", {"reactions": 1}, ["reaction"])
    yield flag_case("f6", "A pinned chat shows its pin only where no badge stands.", {"pinned": True},
                    ["pin"])
    yield flag_case("f7", "A badge takes the place of the pin.", {"pinned": True, "reactions": 1}, ["reaction"])
    yield flag_case("f9", "Messages in transit do not hide the pin; a badge does.", {"pinned": True, "transit": 1},
                    ["transit", "pin"])
    yield flag_case("f8", "A muted chat keeps its badges.", {"muted": True, "mentions": 1, "unread": 3},
                    ["mention", "unread"])


def open_case(name, says, row, result):
    return {"name": name, "says": says, "row": row, "expect": result}


def open_cases():
    yield open_case("o1", "Unread messages first: the unread line, as today; the jump buttons lead on.",
                    {"unread": 4, "mentionTarget": "m4", "reactionTarget": "m1"}, {"at": "unread"})
    yield open_case("o2", "Without unread messages, the first unread mention.",
                    {"mentionTarget": "m4", "reactionTarget": "m1"}, {"at": "mention", "msg": "m4"})
    yield open_case("o3", "Without them, the first message with a new reaction.", {"reactionTarget": "m1"},
                    {"at": "reaction", "msg": "m1"})
    yield open_case("o4", "Without any, the end of the log.", {}, {"at": "end"})


def count_cases():
    for count in (1, 9, 10, 99, 100, 1000):
        yield {"count": count, "expect": count_text(count)}


def glue(name, says, desktop=(), android=(), ios=()):
    return {"name": name, "says": says,
            "tests": {"android": list(android), "desktop": list(desktop), "ios": list(ios)}}


def glues():
    return [
        glue("arrival", "Whatever brings a message or a reaction (live, a resend, a relay, the group's history sync, an "
             "edit, a deletion, a reaction to a message not loaded) reaches the marks through the client's own code, "
             "by key.",
             desktop=["aGroupKeepsTheMarksOfOurKeyUntilTheyAreSeen", "aReactionToOurTextNotLoadedIsToldAndKeptInAGroup",
                      "aReactionToAMessageNotLoadedIsKeptBetweenTwoPeople"],
             android=["everyChatCaseOfTheVectors", "theAppTellsTheBookWhereItStoresAndDeletes"],
             ios=["testAReactionToOurTextIsMarkedUntilItIsTakenBack",
                  "testAMentionOfOurKeyIsMarkedLiveAndFromTheHistoryAndAnEditTakesItOut",
                  "testAReactionOrAMentionFromABlockedKeyMakesNoMark", "testABlockedKeyLeavesItsMarksInEveryChat"]),
        glue("store", "The marks are written with the history of the device and read back at the start as they were; "
             "the step of the database adds an empty table, so nothing is backfilled.",
             desktop=["theMarksOfTheChatListComeBackAfterARestart", "test16to17"],
             android=["theMarksOfTheChatListComeBackAfterARestart",
                      "theStepOfTheDatabaseAddsTheTableEmptyAndRunsTwiceUnharmed",
                      "theMarksOfMessagesThatWentUntoldGoAtTheStart"],
             ios=["testTheMarksOfTheChatListComeBackAfterARestart"]),
        glue("row", "The row draws the marks in their order in both directions and says them with their counts.",
             desktop=["aNewReactionIsADiscBeforeTheMentionAndTheCount", "aScreenReaderHearsWhatARowShows"],
             android=["aNewReactionIsADiscBeforeTheMentionAndTheCount", "aScreenReaderHearsWhatARowShows",
                      "everyFlagsCaseOfTheVectors"],
             ios=["testANewReactionIsADiscBeforeTheMentionAndTheCount", "testThePicturesOfTheRow",
                  "testThePicturesOfTheIpadRow"]),
        glue("seen", "An entry with a mark that stands seen on the screen leaves the marks; a conversation off the "
             "screen sees nothing.",
             desktop=["anEntrySeenOnTheScreenLeavesTheBookAndOneAboveStays", "aConversationNotInFrontSeesNothing"],
             android=["anEntrySeenOnTheScreenLeavesTheBookAndOneBelowStays", "aConversationNotInFrontSeesNothing",
                      "halfARowOnTheScreenIsSeenAndLessIsNot", "aLookDueAsTheConversationGoesIsMadeAtOnce"],
             ios=["testAnEntrySeenOnTheScreenLeavesTheBookAndOneAboveStays"]),
        glue("buttons", "The jump buttons go to the first of their kind and count down, stand in their order, hide in "
             "Select, and Mark all as read takes one kind; a mark whose message is gone goes.",
             desktop=["theButtonsGoToTheFirstOfTheirKindAndCountDown",
                      "theReactionButtonStandsOverTheAtButtonAndBothHideInSelect", "markAllReadTakesItsKindAlone",
                      "aMarkWhoseMessageIsGoneLeavesTheButton"],
             android=["theButtonsGoToTheFirstOfTheirKindAndCountDown", "theButtonsHideInSelectAndInASearch",
                      "markAllAsReadClearsOneKind", "aMarkWhoseMessageIsGoneIsDroppedAndTheNextIsShown",
                      "bothMessageListsCarryTheButtonsAndOpenAsTheContractSays",
                      "aMarkOfAMessageOnTheScreenNeverShowsAButton"],
             ios=["testTheButtonsGoToTheFirstOfTheirKindAndCountDown", "testThePicturesOfTheButtons"]),
        glue("open", "A chat opened from its row with nothing unread stands at its first mention, else at its first "
             "reaction.",
             desktop=["aChatOpenedWithNothingUnreadStandsAtItsFirstMention"],
             android=["aChatOpenedWithNothingUnreadStandsAtItsFirstMention",
                      "bothMessageListsCarryTheButtonsAndOpenAsTheContractSays"],
             ios=["testAChatOpenedWithNothingUnreadStandsAtItsFirstMention"]),
        glue("performance", "A large group (10 000 messages, 500 unread mentions) counts from its marks alone, and the "
             "row reads its summary from memory.",
             desktop=["aLargeGroupCountsFromItsMarksAlone", "theMarksOfTheChatListComeBackAfterARestart"],
             android=["aLargeGroupCountsFromItsMarksAlone", "aRowOfTheListReadsMemoryOnly"],
             ios=["testALargeGroupCountsFromItsMarksAlone"]),
    ]


# ---------------------------------------------------------------------------------------------------------------
# The check and the file.


def wrong_cases(all_cases):
    for one in all_cases["chat"]:
        said = run_chat(one)
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["name"], one["says"], json.dumps(said, ensure_ascii=False))
    for one in all_cases["seen"]:
        said = is_seen(one["row"][0], one["row"][1], one["view"][0], one["view"][1], one["onScreen"])
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["name"], one["says"], said)
    for one in all_cases["flags"]:
        said = flags(one["row"])
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["name"], one["says"], said)
    for one in all_cases["open"]:
        said = open_at(one["row"])
        if said != one["expect"]:
            yield "%s: %s\n  the reference says %s" % (one["name"], one["says"], said)


def missing_tests(all_glue):
    for client, names in TEST_FILES.items():
        text = "".join((ROOT / name).read_text(encoding="utf-8") for name in names if (ROOT / name).exists())
        for one in all_glue:
            for test in one["tests"][client]:
                if "%s(" % test not in text:
                    yield "%s: no test %s in %s" % (one["name"], test, ", ".join(names))


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("badge_vectors.json"))]
    all_cases = {"chat": list(chat_cases()), "seen": list(seen_cases()), "flags": list(flag_cases()),
                 "open": list(open_cases()), "count": list(count_cases())}
    all_glue = glues()
    wrong = list(wrong_cases(all_cases)) + list(missing_tests(all_glue))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": "docs/DESIGN-chatlist-badges.md", "me": ME, "countCap": COUNT_CAP,
                       "flagOrder": FLAG_ORDER, "cases": all_cases, "glue": all_glue, "testFiles": TEST_FILES},
                      ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_badge_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
