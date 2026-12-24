#!/usr/bin/env python3
"""The shared cases of docs/QUICK-REACTION.md: the reaction a double tap on a message puts (a double click on a
computer), as a reference implementation, the cases, and quick_reaction_vectors.json, which the tests of the clients
read.

    python3 -I build_quick_reaction_vectors.py [--check] [FILE]    FILE: quick_reaction_vectors.json next to this script

"value" cases take what Settings > Chats > Double-tap reaction keeps and Hide emoji of living beings, and say which
reaction a double tap puts (null: Off). "choices" cases say what the setting offers, in its order. "toggle" cases take
the reactions on a message and ours, and say what a double tap leaves, as a pick in the bar of the menu does. "takes"
cases take what a client knows of a line of a chat and say whether a double tap there may react at all, as the bar of
the menu is offered over it. "targets" cases take the part of a message under the finger or the pointer and say
whether a double tap there reacts and whether a single tap there waits for the double-tap window first.

What a case comes to is written by hand and must be what the reference says. The emoji rules are those of
docs/DESIGN-emoji.md, read through tools/emoji/emoji_reference.py.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "emoji"))
import emoji_reference as emoji  # noqa: E402  (the reference of docs/DESIGN-emoji.md)

RULE = "docs/QUICK-REACTION.md"

# Section 4.2: the reaction of a profile that never chose one, and the word kept for Off.
DEFAULT = "\U0001F44D"
OFF = "off"
# The most a reaction packet carries (188 to a person, 0x43 in a group), in UTF-8 bytes; the clients refuse a longer
# one when it is sent (section 4.2).
MAX_EMOJI_BYTES = 16
# The most emoji one message holds; a new one past them is not added (MSG-07).
MAX_EMOJI = 12

# Section 4.3: the button at the end of the quick reactions that opens the full list, and Off.
EVERY = "every"
CHOICE_OFF = "off"

# Section 2.2: what a client knows of a line of a chat.
CHATS = ("person", "group", "saved", "memberPrivate")
LINES = ("message", "call", "service")
ROLES = ("member", "observer", "left")
KINDS = ("text", "file")
TAKES_FACTS = {"chat", "line", "kind", "hasId", "ours", "groupPrivate", "role", "choosing"}

# Section 2.3: the parts of a message.
PARTS = ("words", "meta", "largeEmoji", "link", "mention", "name", "quote", "edited", "readMore", "chip", "button",
         "picture", "circle", "location", "fileRow")
DEVICES = ("phone", "computer")
# Where a double tap reacts: the parts whose single tap does nothing.
QUIET = {"words", "meta", "largeEmoji"}
# What a message is, whose single tap opens or plays it: on a phone it waits for the window and a double tap reacts;
# on a computer it acts at its first click and a double click there is no reaction.
CONTENT = {"picture", "circle", "location", "fileRow"}

# The clients whose tests read these cases.
CLIENTS = ("android", "ios", "desktop")
# Cases of "takes" a client does not follow yet (section 2.2): its test takes them out, and nothing else. A client
# takes a name out of its list in the commit that brings it to the rule.
PENDING = {
    "ios": [
        "takes a call line of a person",
        "takes our text of a group still in transit",
        "takes a text of a person without its id",
        "takes a file of a person without its id",
    ],
    "android": [
        "takes a file of a person without its id",
    ],
}


# ---------------------------------------------------------------------------------------------------------------
# The reference.


def value(kept, hide):
    """Section 4.2: the reaction a double tap puts, or None for Off. kept is what the setting holds (None when it holds
    nothing), hide Hide emoji of living beings."""
    if kept == OFF:
        return None
    if not isinstance(kept, str) or kept == "":
        return DEFAULT
    units = emoji.units(kept)
    if len(units) != 1 or units[0] != (0, len(kept)):
        return DEFAULT
    if len(kept.encode("utf-8")) > MAX_EMOJI_BYTES:
        return DEFAULT
    if not emoji.offered(kept, hide):
        return DEFAULT
    return kept


def choices(hide):
    """Section 4.3: the quick reactions the rules offer now, in the order of the bar, then the full list, then Off."""
    return emoji.quick_reactions(hide) + [EVERY, CHOICE_OFF]


def toggle(reactions, own, picked):
    """Section 2.1: what a pick of picked in the bar does, which is what a double tap does. reactions maps each emoji
    on the message to how many hold it, ours counted; own is ours or None. Ours goes first, wherever it was; then
    picked goes on unless it was ours, while it is there already or the message holds fewer than MAX_EMOJI. Returns
    (ours after, the reactions after)."""
    after = dict(reactions)
    if own is not None:
        after[own] -= 1
        if after[own] == 0:
            del after[own]
    if picked == own:
        return None, after
    if picked in after or len(after) < MAX_EMOJI:
        after[picked] = after.get(picked, 0) + 1
        return picked, after
    return None, after


def takes(facts):
    """Section 2.2: whether a double tap on the line may react, the same lines over which the menu offers the bar."""
    if facts.get("choosing", False):
        return False
    if facts.get("line", "message") != "message":
        return False
    chat = facts["chat"]
    if chat == "saved":
        return True
    if chat == "memberPrivate":
        return False
    if not facts.get("hasId", True):
        return False
    if chat == "group":
        return not facts.get("groupPrivate", False) and facts.get("role", "member") == "member"
    return True


def target(part, device, active=True):
    """Section 2.3 and 2.4: (whether a double tap on the part reacts, whether a single tap there waits for the window).
    active: the line takes a double tap (takes), nothing is being chosen and the setting is not Off."""
    if not active:
        return False, False
    if part in QUIET:
        return True, False
    if part in CONTENT and device == "phone":
        return True, True
    return False, False


# ---------------------------------------------------------------------------------------------------------------
# The cases.

THUMB = DEFAULT
HEART = "\u2764\ufe0f"
JOY = "\U0001F602"
FIRE = "\U0001F525"


def value_case(name, kept, hide, puts):
    return {"name": name, "kept": kept, "hideLiving": hide, "puts": puts}


def value_cases():
    family = "\U0001F468\u200d\U0001F469\u200d\U0001F467"
    eye = "\U0001F441\ufe0f\u200d\U0001F5E8\ufe0f"
    england = "\U0001F3F4\U000E0067\U000E0062\U000E0065\U000E006E\U000E0067\U000E007F"
    return [
        value_case("value nothing kept: thumbs up", None, False, THUMB),
        value_case("value nothing kept, faces hidden: thumbs up", None, True, THUMB),
        value_case("value thumbs up kept", THUMB, False, THUMB),
        value_case("value Off", OFF, False, None),
        value_case("value Off with faces hidden", OFF, True, None),
        value_case("value the heart of the quick reactions", HEART, True, HEART),
        value_case("value a heart without its selector stays as kept", "\u2764", False, "\u2764"),
        value_case("value a face while faces are shown", JOY, False, JOY),
        value_case("value a face the setting hides gives thumbs up", JOY, True, THUMB),
        value_case("value an emoji removed for everyone gives thumbs up", "\U0001F37A", False, THUMB),
        value_case("value a hand with a skin tone", "\U0001F44D\U0001F3FD", True, "\U0001F44D\U0001F3FD"),
        value_case("value open hands stay with faces hidden", "\U0001F932", True, "\U0001F932"),
        value_case("value a mosque", "\U0001F54C", True, "\U0001F54C"),
        value_case("value a keycap", "1\ufe0f\u20e3", False, "1\ufe0f\u20e3"),
        value_case("value a flag", "\U0001F1F7\U0001F1FA", True, "\U0001F1F7\U0001F1FA"),
        value_case("value a flag with a being while faces are shown", "\U0001F1EA\U0001F1F8", False,
                   "\U0001F1EA\U0001F1F8"),
        value_case("value a flag with a being the setting hides", "\U0001F1EA\U0001F1F8", True, THUMB),
        value_case("value a family is longer than a packet carries", family, False, THUMB),
        value_case("value the eye in a speech bubble is longer than a packet carries", eye, False, THUMB),
        value_case("value a flag of a tag sequence is longer than a packet carries", england, False, THUMB),
        value_case("value two emoji are not one reaction", THUMB + THUMB, False, THUMB),
        value_case("value a space before the emoji", " " + JOY, False, THUMB),
        value_case("value words are no emoji", "ok", False, THUMB),
        value_case("value Off in capitals is no word of Off", "OFF", False, THUMB),
        value_case("value an empty text", "", False, THUMB),
    ]


def choices_cases():
    return [
        {"name": "choices with faces shown", "hideLiving": False, "choices": [HEART, THUMB, "\U0001F44E", JOY,
                                                                              "\U0001F62E", "\U0001F622", FIRE,
                                                                              EVERY, CHOICE_OFF]},
        {"name": "choices with faces hidden", "hideLiving": True, "choices": [HEART, THUMB, "\U0001F44E", FIRE, EVERY,
                                                                              CHOICE_OFF]},
    ]


def toggle_case(name, reactions, own, picked, own_after, after):
    return {"name": name, "reactions": reactions, "own": own, "picked": picked, "ownAfter": own_after,
            "reactionsAfter": after, "changed": own_after != own or after != reactions}


def toggle_cases():
    twelve = {chr(0x1F600 + i): 1 for i in range(12)}
    with_thumb = dict(list(twelve.items())[:11], **{THUMB: 2})
    ours_alone = dict(list(twelve.items())[:11], **{HEART: 1})
    ours_shared = dict(list(twelve.items())[:11], **{HEART: 3})
    return [
        toggle_case("toggle puts it on a message without reactions", {}, None, THUMB, THUMB, {THUMB: 1}),
        toggle_case("toggle takes ours back", {THUMB: 1}, THUMB, THUMB, None, {}),
        toggle_case("toggle takes ours back from a chip others hold too", {THUMB: 3, HEART: 1}, THUMB, THUMB, None,
                    {THUMB: 2, HEART: 1}),
        toggle_case("toggle replaces another of ours", {HEART: 1, JOY: 2}, HEART, THUMB, THUMB,
                    {JOY: 2, THUMB: 1}),
        toggle_case("toggle joins the chip of others", {THUMB: 2, FIRE: 1}, None, THUMB, THUMB, {THUMB: 3, FIRE: 1}),
        toggle_case("toggle a 13th emoji does not go on", twelve, None, THUMB, None, twelve),
        toggle_case("toggle a full message takes one it holds", with_thumb, None, THUMB, THUMB,
                    dict(with_thumb, **{THUMB: 3})),
        toggle_case("toggle a full message: ours alone on its emoji makes room", ours_alone, HEART, THUMB, THUMB,
                    dict(list(twelve.items())[:11], **{THUMB: 1})),
        toggle_case("toggle a full message: ours shared goes and the new one finds no room", ours_shared, HEART,
                    THUMB, None, dict(ours_shared, **{HEART: 2})),
    ]


def takes_case(name, facts, reacts, only=None):
    case = {"name": name, "facts": facts, "reacts": reacts}
    if only:
        case["only"] = only
    return case


def takes_cases():
    person = {"chat": "person", "line": "message", "kind": "text", "hasId": True}
    group = {"chat": "group", "line": "message", "kind": "text", "hasId": True}
    return [
        takes_case("takes a text of theirs in a chat with a person", dict(person, ours=False), True),
        takes_case("takes a text of ours in a chat with a person", dict(person, ours=True), True),
        takes_case("takes a file of theirs in a chat with a person", dict(person, kind="file", ours=False), True),
        takes_case("takes a text of a person without its id", dict(person, hasId=False), False),
        takes_case("takes a file of a person without its id", dict(person, kind="file", hasId=False), False),
        takes_case("takes a note of Saved Messages", {"chat": "saved", "line": "message", "kind": "text",
                                                      "ours": True}, True),
        takes_case("takes a file of Saved Messages", {"chat": "saved", "line": "message", "kind": "file",
                                                      "ours": True}, True),
        takes_case("takes a text of a member", dict(group, ours=False, role="member"), True),
        takes_case("takes a file of a member", dict(group, kind="file", ours=False, role="member"), True),
        takes_case("takes our text of a group with its id", dict(group, ours=True, role="member"), True),
        takes_case("takes our text of a group still in transit", dict(group, ours=True, hasId=False), False),
        takes_case("takes nothing of an observer", dict(group, ours=False, role="observer"), False),
        takes_case("takes nothing in a group we left", dict(group, ours=False, role="left"), False),
        takes_case("takes no private message of a group", dict(group, ours=False, groupPrivate=True), False),
        takes_case("takes nothing in the private chat with a member", {"chat": "memberPrivate", "line": "message",
                                                                       "kind": "text", "hasId": True,
                                                                       "ours": False}, False, only=["ios"]),
        takes_case("takes a call line of a person", {"chat": "person", "line": "call"}, False),
        takes_case("takes a service line of a group", {"chat": "group", "line": "service"}, False),
        takes_case("takes nothing while messages are chosen with a person", dict(person, choosing=True), False),
        takes_case("takes nothing while messages are chosen in a group", dict(group, choosing=True), False),
        takes_case("takes nothing while notes are chosen", {"chat": "saved", "line": "message", "choosing": True},
                   False),
    ]


def target_case(name, part, device, reacts, waits, active=True):
    return {"name": name, "part": part, "device": device, "active": active, "reacts": reacts, "waits": waits}


def target_cases():
    cases = []
    words = {"words": "the words", "meta": "the time and the marks", "largeEmoji": "a large emoji",
             "link": "a link", "mention": "a mention", "name": "the name of the author",
             "quote": "the quote of a reply",
             "edited": "edited", "readMore": "Read more", "chip": "a reaction's chip",
             "button": "a button of a file or a voice note", "picture": "a photo or a video",
             "circle": "a video message", "location": "the map of a location", "fileRow": "the row of a file"}
    for part in PARTS:
        reacts, waits = target(part, "phone")
        cases.append(target_case("target phone %s" % words[part], part, "phone", reacts, waits))
    for part in PARTS:
        reacts, waits = target(part, "computer")
        cases.append(target_case("target computer %s" % words[part], part, "computer", reacts, waits))
    cases += [
        target_case("target phone a photo of a line that takes no reaction opens at once", "picture", "phone", False,
                    False, active=False),
        target_case("target phone the words of a line that takes no reaction", "words", "phone", False, False,
                    active=False),
        target_case("target computer the words of a line that takes no reaction select a word as before", "words",
                    "computer", False, False, active=False),
    ]
    return cases


def wrong_cases(cases):
    """Every case written by hand against the reference."""
    for case in cases["value"]:
        got = value(case["kept"], case["hideLiving"])
        if got != case["puts"]:
            yield "value %r: the reference says %r, the case %r" % (case["name"], got, case["puts"])
    for case in cases["choices"]:
        got = choices(case["hideLiving"])
        if got != case["choices"]:
            yield "choices %r: the reference says %r, the case %r" % (case["name"], got, case["choices"])
    for case in cases["toggle"]:
        own, after = toggle(case["reactions"], case["own"], case["picked"])
        if own != case["ownAfter"] or after != case["reactionsAfter"]:
            yield "toggle %r: the reference says %r %r, the case %r %r" % (case["name"], own, after, case["ownAfter"],
                                                                         case["reactionsAfter"])
        if case["own"] is not None and case["reactions"].get(case["own"], 0) < 1:
            yield "toggle %r: ours is not on the message" % case["name"]
    for case in cases["takes"]:
        facts = case["facts"]
        unknown = set(facts) - TAKES_FACTS
        if unknown or facts["chat"] not in CHATS or facts.get("line", "message") not in LINES \
                or facts.get("kind", "text") not in KINDS or facts.get("role", "member") not in ROLES:
            yield "takes %r: unknown facts %r" % (case["name"], sorted(unknown) or facts)
        if takes(facts) != case["reacts"]:
            yield "takes %r: the reference says %r" % (case["name"], takes(facts))
        for client in case.get("only", []):
            if client not in CLIENTS:
                yield "takes %r: no client %r" % (case["name"], client)
    for case in cases["targets"]:
        if case["part"] not in PARTS or case["device"] not in DEVICES:
            yield "targets %r: an unknown part or device" % case["name"]
        got = target(case["part"], case["device"], case["active"])
        if got != (case["reacts"], case["waits"]):
            yield "targets %r: the reference says %r" % (case["name"], got)
    names = [case["name"] for section in cases.values() for case in section]
    for name in sorted(set(name for name in names if names.count(name) > 1)):
        yield "the name %r is taken twice" % name
    for client, pending in PENDING.items():
        if client not in CLIENTS:
            yield "pending: no client %r" % client
        for name in pending:
            if name not in [case["name"] for case in cases["takes"]]:
                yield "pending %s: no case %r" % (client, name)


def build():
    return {
        "contract": RULE,
        "version": 1,
        "default": DEFAULT,
        "off": OFF,
        "maxEmojiBytes": MAX_EMOJI_BYTES,
        "maxEmoji": MAX_EMOJI,
        "quickReactions": emoji.quick_reactions(False),
        "parts": list(PARTS),
        "devices": list(DEVICES),
        "pending": PENDING,
        "cases": {"value": value_cases(), "choices": choices_cases(), "toggle": toggle_cases(),
                  "takes": takes_cases(), "targets": target_cases()},
    }


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "quick_reaction_vectors.json"
    vectors = build()
    wrong = list(wrong_cases(vectors["cases"]))
    if wrong:
        sys.exit("\n".join(wrong))
    count = sum(len(section) for section in vectors["cases"].values())
    text = json.dumps(vectors, ensure_ascii=False, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            sys.exit("%s: not as made; run build_quick_reaction_vectors.py" % path)
        print("%s: as made, %d cases" % (path, count))
        return
    path.write_text(text, encoding="utf-8", newline="\n")
    print("%s: %d cases" % (path, count))


if __name__ == "__main__":
    main(sys.argv)
