#!/usr/bin/env python3
"""The shared cases of docs/DESIGN-group-mentions-hidden.md section 1, "Mentions us" (GRP-38): whether a message of a
group mentions us, as a reference implementation, the cases, and mention_vectors.json, which the tests of the clients
read.

    python3 -I build_mention_vectors.py [--check] [FILE]     FILE: mention_vectors.json next to this script

A case is what came to a group from another member: a "text" as it travels (the block of a topic, the head of a reply
and its quote, the mention block, the header lines of a forward, the words), or the "rows" of a caption that came in
the fields of its file's BEGIN (docs/LARGE-FILES.md 11.4), each a text, of which one that mentions us is enough. With
it: the "members" of the group as this device lists them, each with its "key" and the "name" it gave itself, we among
them; "self", our key in the group now; "earlier", the keys this profile had in the group before a rejoin, which the
phones keep (the desktop keeps none: its tests pass the keys of a case as the phones do, its app passes none); and
"ours", true for a text of ours, which mentions nobody. What it comes to is "mentionsUs"; "what" says why in words.

What a case comes to is written by hand and must be what the reference says.
"""
import json
import re
import sys
import unicodedata
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "names"))
sys.path.insert(0, str(HERE.parent / "forwards"))
sys.path.insert(0, str(HERE.parent / "topics"))
import build_forward_vectors as forwards  # noqa: E402
import build_topic_vectors as topics  # noqa: E402
import name_vectors_check as rules  # noqa: E402

RULE = "docs/DESIGN-group-mentions-hidden.md"
BLOCK_PREFIX = "[KQ|m|"
BLOCK_SUFFIX = "][KQ/m]"
REPLY_FOOTER = "[KQ/end]"
LINE_BREAKS = "\n\r"
# The suffix of a handle two members share: "_" and the first 4 hex of the key, then the first 8 when that still
# leaves two alike (docs/NAMES.md §4).
SUFFIX_DIGITS = (4, 8)
ENTRY_KEY = re.compile("[0-9A-Fa-f]{64}")
CASE_KEY = re.compile("[0-9A-F]{64}")


# ---------------------------------------------------------------------------------------------------------------
# The reference.


def fold(text):
    """A handle or a token in any case of its letters: simple case folding (docs/NAMES.md 5.5), no locale."""
    return "".join(chr(rules.fold_case(ord(character))) for character in text)


def after_line_breaks(text):
    return text.lstrip(LINE_BREAKS)


def after_reply(text):
    """The text after the head of a reply and its quote (MSG-18), a head as the readers of today take it
    (tools/topics, today_reply): to the end of its footer, or of the head when no footer follows. The text whole when it
    opens with no head."""
    if not topics.today_reply(text):
        return text
    footer = text.find(REPLY_FOOTER)
    return text[footer + len(REPLY_FOOTER):] if footer >= 0 else text[text.find("]") + 1:]


def read_mentions(text):
    """The entries of the mention block that text opens with, and the text after it: none and the text whole when it
    opens with none. An entry is "<key>:<handle>", and counts only with a key of 64 hex and a handle incoming_handle
    takes (docs/NAMES.md §4). A block that does not end runs to the end of its line."""
    if not text.startswith(BLOCK_PREFIX):
        return [], text
    end = text.find(BLOCK_SUFFIX)
    if end < 0:
        line = text.find("\n")
        return [], text[line + 1:] if line >= 0 else ""
    entries = []
    for entry in text[len(BLOCK_PREFIX):end].split(";"):
        key, colon, handle = entry.partition(":")
        handle = rules.incoming_handle(handle) if colon else None
        if ENTRY_KEY.fullmatch(key) and handle is not None:
            entries.append((key.upper(), handle))
    return entries, text[end + len(BLOCK_SUFFIX):]


def read_text(text):
    """The entries of the mention block of a text and its own words: what follows the block of a topic, the head and the
    quote of a reply and the mention block, in that order (docs/DESIGN-group-topics.md 12.2). A forward has none: its
    header lines (tools/forwards, the line of a forwarded file among them) say whom it came from, and the words after
    them were written for another chat."""
    entries, rest = read_mentions(after_line_breaks(after_reply(topics.read_block(text)[2])))
    words = after_line_breaks(rest)
    return entries, "" if forwards.parse_line(words) is not None else words


def tokens(words):
    """What follows each "@" of the words for as long as letters, marks, digits and "_" go: the tokens of
    DESIGN-group-contacts-private-mentions.md §3, "Sending" (`@([\\p{L}\\p{M}\\p{N}_]+)`)."""
    found = []
    at = words.find("@")
    while at >= 0:
        end = at + 1
        while end < len(words) and (words[end] == "_" or unicodedata.category(words[end])[0] in "LMN"):
            end += 1
        if end > at + 1:
            found.append(words[at + 1:end])
        at = words.find("@", end)
    return found


def base_handle(member):
    """The handle of the name a member gave themselves (docs/NAMES.md §4); "u" and 8 hex of the key for a name that
    cleans to nothing."""
    return rules.mention_handle(rules.sanitize_incoming_name(member["name"]), member["key"])


def handles(members):
    """The handle of every member by key (docs/NAMES.md §4), as the three clients make them: the first member of a key
    counts, and a handle two members share in any case of its letters gets "_" and the first 4 hex of the key, then
    the first 8 when that still leaves two alike."""
    base = {}
    for member in members:
        base.setdefault(member["key"], base_handle(member))
    named = dict(base)
    for digits in SUFFIX_DIGITS:
        uses = Counter(fold(handle) for handle in named.values())
        named = {key: base[key] + "_" + key[:digits] if uses[fold(handle)] > 1 else handle
                 for key, handle in named.items()}
    return named


def ours(case):
    """The handles of ours, folded (section 1): the handle of our name in the group, alone or with "_" and the first 4
    or 8 hex of our own key. Our handle here, the one this device makes, is one of them; a device that lists other
    members than this one makes another."""
    me = case["self"]
    base = next(base_handle(member) for member in case["members"] if member["key"] == me)
    return {fold(base)} | {fold(base + "_" + me[:digits]) for digits in SUFFIX_DIGITS}


def text_mentions_us(text, case):
    """Section 1 for one text of another member: by its block, our key now with a handle of ours, or a key we had
    before by itself; by its own words, a token that is a handle of ours and that no entry gives to another key."""
    me = case["self"]
    earlier = set(case["earlier"])
    handles_of_ours = ours(case)
    entries, words = read_text(text)
    if any(key in earlier or (key == me and fold(handle) in handles_of_ours) for key, handle in entries):
        return True
    taken = {fold(handle) for key, handle in entries if key != me}
    return any(fold(token) in handles_of_ours and fold(token) not in taken for token in tokens(words))


def mentions_us(case):
    """Section 1: whether what came mentions us."""
    if case["ours"]:
        return False
    return any(text_mentions_us(text, case) for text in (case["rows"] if "rows" in case else [case["text"]]))


# ---------------------------------------------------------------------------------------------------------------
# The cases.

SELF = "AB12CD34" + "56" * 28
TWIN = "CD56EF78" + "9A" * 28       # another member of our name
NEAR_TWIN = "AB12EF78" + "BC" * 28  # another member of our name, whose key starts with the 4 hex ours does
EARLIER = "E1" * 32                 # a key this profile had in the group before a rejoin
GONE = "D7" * 32                    # a key no member has here
LINA = "6B" * 32
SAMI = "5A" * 32
TOPIC_BLOCK = "[KQ|t|91afa260d5159acd]\n"


def member(key, name):
    return {"key": key, "name": name}


GROUP = [member(SELF, "Карим"), member(LINA, "Лина"), member(SAMI, "Сами")]
TWINS = [member(SELF, "Карим"), member(TWIN, "Карим"), member(LINA, "Лина")]
NEAR_TWINS = [member(SELF, "Карим"), member(NEAR_TWIN, "Карим"), member(LINA, "Лина")]
RENAMED = [member(SELF, "Karim"), member(LINA, "Лина")]
TWO_WORDS = [member(SELF, "Карим Сами"), member(LINA, "Лина")]
ONE_LETTER = [member(SELF, "m"), member(LINA, "Лина")]
NO_NAME = [member(SELF, "\U0001F642"), member(LINA, "Лина")]


def block(*entries):
    return BLOCK_PREFIX + ";".join(key + ":" + handle for key, handle in entries) + BLOCK_SUFFIX + "\n"


def reply(quote):
    """The head of a reply to a text of Lina, and its quote."""
    return "[KQ|5|6B6B6B6B|1798106400000|Лина]\n" + quote + "\n" + REPLY_FOOTER + "\n"


def forward(name, words=None):
    """A text forwarded from name, as iOS and the desktop write it; with no words, the line of a forwarded file whose
    header ends the text."""
    header = forwards.MARK + forwards.FROM[0] + name
    return header if words is None else header + "\n" + words


def case(name, what, members, text, mentions, earlier=(), ours=False):
    """A case; a list of texts is the rows of a caption that came in the fields of a BEGIN."""
    found = {"id": name, "what": what, "self": SELF, "earlier": list(earlier), "members": members, "ours": ours}
    found["rows" if isinstance(text, list) else "text"] = text
    found["mentionsUs"] = mentions
    return found


def cases():
    yield case("block-our-key-our-handle", "The block lists our key with our handle.",
               GROUP, block((SELF, "Карим")) + "@Карим, привет", True)
    yield case("block-our-key-the-handle-of-another", "Our key with the handle of another member names nobody, and "
               "the token is not ours.", GROUP, block((SELF, "Лина")) + "@Лина, привет", False)
    yield case("block-our-key-the-suffix-of-another-key", "Our key with the suffix of another key names nobody.",
               GROUP, block((SELF, "Карим_CD56")) + "@Карим_CD56, привет", False)
    yield case("block-our-key-a-suffix-of-four", "A device that lists a member of our name this one does not list "
               "gives us the suffix of 4 hex of our key.", GROUP, block((SELF, "Карим_AB12")) + "@Карим_AB12, привет",
               True)
    yield case("block-our-key-a-suffix-of-eight", "A device that lists a member of our name whose key starts as ours "
               "does gives us the suffix of 8 hex.", GROUP, block((SELF, "Карим_AB12CD34")) + "@Карим_AB12CD34, привет",
               True)
    yield case("block-a-key-we-had-before", "A key this profile had before a rejoin names us by itself, here with the "
               "handle of the name it had then.", RENAMED, block((EARLIER, "Карим")) + "@Карим, привет", True,
               earlier=[EARLIER])
    yield case("block-after-a-reply", "The block after the head of a reply and its quote.",
               GROUP, reply("привет") + block((SELF, "Карим")) + "@Карим, да", True)
    yield case("words-our-handle", "A token of our handle in words that came with no block.",
               GROUP, "@Карим, привет", True)
    yield case("words-our-handle-in-another-case", "A token is ours in any case of its letters.",
               GROUP, "@карим, привет", True)
    yield case("words-our-name-without-at", "Our name without an @ mentions nobody.", GROUP, "Карим, привет", False)
    yield case("words-our-key", "Our key in the words mentions nobody.", GROUP, SELF + " привет", False)
    yield case("words-a-longer-token", "@Sam is not found in @Sami.",
               [member(SELF, "Sam"), member(SAMI, "Sami")], "@Sami, hi", False)
    yield case("words-a-token-that-goes-on", "A token goes on over _, and @Карим_ is no handle.",
               GROUP, "@Карим_ привет", False)
    yield case("words-a-suffix-of-our-key-this-device-does-not-make", "In words that came with no block, our handle "
               "with the suffix of 4 hex of our key, as a device that lists a member of our name this one does not "
               "list makes it.", GROUP, "@Карим_AB12, привет", True)
    yield case("words-a-suffix-of-another-key", "A suffix of another key is no handle of ours.",
               GROUP, "@Карим_CD34, привет", False)
    yield case("words-a-suffix-of-eight-of-our-key-in-another-case", "The suffix of 8 hex of our key, in another case.",
               GROUP, "@карим_ab12cd34, привет", True)
    yield case("words-in-the-quote-of-a-reply", "The quote of a reply is no words of its own.",
               GROUP, reply("@Карим, привет") + "Да", False)
    yield case("words-after-a-reply", "A token after the quote of a reply.",
               GROUP, reply("привет") + "@Карим, да", True)
    yield case("words-after-a-topic-and-a-block-of-another", "In a topic, a block that lists another member, and a "
               "token of ours after it.", GROUP, TOPIC_BLOCK + block((LINA, "Лина")) + "@Лина и @Карим, привет", True)
    yield case("words-a-name-of-two-words", "The handle of a name of two words.",
               TWO_WORDS, "@Карим_Сами, привет", True)
    yield case("words-a-name-of-two-words-without-at", "A name of two words without an @ mentions nobody.",
               TWO_WORDS, "Карим Сами, привет", False)
    yield case("words-a-name-of-one-letter", "A name of one letter is not found in the letters of the block.",
               ONE_LETTER, block((LINA, "Лина")) + "@Лина, привет", False)
    yield case("words-a-name-that-cleans-to-nothing", "A name that cleans to nothing gives u and the first 8 hex of "
               "the key.", NO_NAME, "@uab12cd34, привет", True)
    yield case("block-a-name-that-cleans-to-nothing", "The block gives that handle with our key.",
               NO_NAME, block((SELF, "uAB12CD34")) + "@uAB12CD34, привет", True)
    yield case("twins-the-bare-handle", "With a member of our name, the bare handle names both of us.",
               TWINS, "@Карим, привет", True)
    yield case("twins-our-handle", "With a member of our name, our handle with the suffix of our key.",
               TWINS, "@Карим_AB12, привет", True)
    yield case("twins-the-handle-of-the-other", "The handle of the other member of our name is theirs.",
               TWINS, "@Карим_CD56, привет", False)
    yield case("twins-the-block-gives-the-token-to-the-other", "The block gives the bare handle to the other member of "
               "our name, as a device that does not list us does: the token is theirs.",
               TWINS, block((TWIN, "Карим")) + "@Карим, привет", False)
    yield case("near-twins-our-handle-of-eight", "With a member of our name whose key starts as ours does, our handle "
               "takes 8 hex.", NEAR_TWINS, "@Карим_AB12CD34, привет", True)
    yield case("near-twins-the-suffix-of-four", "There the suffix of 4 hex names both of us, as the bare handle does.",
               NEAR_TWINS, "@Карим_AB12, привет", True)
    yield case("near-twins-the-block-gives-the-suffix-of-four-to-the-other", "The block gives that suffix to the "
               "other member: the token is theirs.", NEAR_TWINS,
               block((NEAR_TWIN, "Карим_AB12")) + "@Карим_AB12, привет", False)
    yield case("the-block-gives-the-token-to-a-key-not-listed", "An entry takes its token whatever key it names, one "
               "no member has here too.", GROUP, block((GONE, "Карим")) + "@Карим, привет", False)
    yield case("an-entry-of-a-short-key-takes-nothing", "An entry whose key is not of 64 hex counts for nothing: the "
               "token stays ours.", GROUP, "[KQ|m|AB12CD34:Карим][KQ/m]\n@Карим, привет", True)
    yield case("forward-a-token-in-its-header-line", "The header line of a forward says whom it came from.",
               GROUP, forward("@Карим", "Салам"), False)
    yield case("forward-a-token-in-its-words", "The words of a forward were written for another chat.",
               GROUP, forward("Лина", "@Карим, привет"), False)
    yield case("forward-the-line-of-a-file", "The line of a forwarded file, its header alone, mentions nobody.",
               GROUP, forward("@Карим"), False)
    yield case("caption-rows-one-of-them-ours", "A caption that came in the fields of a BEGIN, one row of it with a "
               "token of ours.", GROUP, [block((LINA, "Лина")) + "@Лина, смотри", "@Карим, и ты"], True)
    yield case("caption-rows-none-of-them-ours", "A caption that came in the fields of a BEGIN, for another member.",
               GROUP, [block((LINA, "Лина")) + "@Лина, смотри"], False)
    yield case("ours", "A text of ours mentions nobody.", GROUP, "@Карим, привет", False, ours=True)


def wrong_cases(all_cases):
    seen = set()
    for one in all_cases:
        if one["id"] in seen:
            yield "%s: an id taken twice" % one["id"]
        seen.add(one["id"])
        keys = [one["self"]] + one["earlier"] + [member["key"] for member in one["members"]]
        if not all(CASE_KEY.fullmatch(key) for key in keys):
            yield "%s: a key that is not of 64 hex in capitals" % one["id"]
        if one["self"] not in [member["key"] for member in one["members"]]:
            yield "%s: we are not among the members" % one["id"]
            continue
        if fold(handles(one["members"])[one["self"]]) not in ours(one):
            yield "%s: the handle this device makes for us is none of ours" % one["id"]
        got = mentions_us(one)
        if got != one["mentionsUs"]:
            yield "%s: mentionsUs is %s by hand and %s by the reference" % (one["id"], one["mentionsUs"], got)


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(HERE / "mention_vectors.json")]
    all_cases = list(cases())
    wrong = list(wrong_cases(all_cases))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    text = json.dumps({"rule": RULE, "section": 1, "cases": all_cases}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as stream:
                if stream.read() != text:
                    print("%s is not what build_mention_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8", newline="\n") as stream:
                stream.write(text)
    print("%d cases" % len(all_cases))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
