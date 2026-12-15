#!/usr/bin/env python3
"""The shared test vectors of the search in a conversation (docs/CHAT-SEARCH.md): what a query is, which words it
finds and where in them, which messages it finds and in which order, and what the counter says; as a reference
implementation, the cases, and chat_search_vectors.json, which the tests of the clients read. The folding of letters is
case_folding.json (build_case_folding.py).

    python3 -I build_chat_search_vectors.py [--check] [FILE]     FILE: chat_search_vectors.json next to this script

"fold" cases: two words and whether they are the same once folded. "match" cases: a query, the words a message shows
and the places of the query in them, [start, length] in UTF-16 code units, or null when the query looks for nothing.
"steps" cases: the messages of a conversation, the newest first, each a text, a file by its name or a line of the
service, and a query: the messages found, by their place in that list, the newest first, and what the counter says at
each of them; "nothing" when none is found, null when the query looks for nothing.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
FOLDING = {source: target for source, target in json.loads((HERE / "case_folding.json").read_text())["pairs"]}

# Section 2: the white space a query loses at its ends, Unicode's White_Space, every one of them.
WHITE_SPACE = frozenset([0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680, 0x2000, 0x2001,
                         0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x2028, 0x2029,
                         0x202F, 0x205F, 0x3000])

WORDS = {"nothing": "Nothing found", "counter": "%1 of %2"}


def fold(words):
    """Section 2: every code point by its simple case folding, the others as they are; nothing else is changed."""
    return "".join(chr(FOLDING.get(ord(c), ord(c))) for c in words)


def query_of(typed):
    """Section 2: the query is what was typed without the white space at its ends; None when nothing is left."""
    start, end = 0, len(typed)
    while start < end and ord(typed[start]) in WHITE_SPACE:
        start += 1
    while end > start and ord(typed[end - 1]) in WHITE_SPACE:
        end -= 1
    return typed[start:end] or None


def utf16(text):
    return len(text.encode("utf-16-le")) // 2


def places(typed, words):
    """Section 2: where the query stands in the words, folded both, from the start, each place after the one before;
    [start, length] in UTF-16 code units of the words (folding never changes a length there); None for no query."""
    query = query_of(typed)
    if query is None:
        return None
    needle, haystack = fold(query), fold(words)
    found, at = [], 0
    while True:
        index = haystack.find(needle, at)
        if index < 0:
            return found
        found.append([utf16(haystack[:index]), utf16(needle)])
        at = index + len(needle)


def searched_words(message):
    """Section 2: a text by the words its bubble shows, a file by its name; a line of the service by nothing."""
    kind, words = message
    return None if kind == "service" else words


def steps(messages, typed):
    """Sections 3 and 4: the messages found, the newest first, and the counter at each; 'nothing' for none."""
    if query_of(typed) is None:
        return None
    found = [i for i, m in enumerate(messages)
             if searched_words(m) is not None and places(typed, searched_words(m))]
    if not found:
        return "nothing"
    total = len(found)
    return {"found": found,
            "counter": [WORDS["counter"].replace("%1", str(n + 1)).replace("%2", str(total))
                        for n in range(total)]}


FOLD_CASES = [
    ("Привет", "ПРИВЕТ"), ("ёлка", "ЁЛКА"), ("I", "i"), ("İ", "i"), ("İ", "İ"), ("ı", "I"), ("ı", "ı"),
    ("K", "k"), ("K", "K"), ("ß", "ss"), ("ẞ", "ß"), ("STRASSE", "straße"), ("Σ", "σ"), ("ς", "σ"),
    ("ς", "Σ"), ("É", "é"), ("é", "e"), ("Ա", "ա"), ("ꭰ", "Ꭰ"), ("𐐀", "𐐨"), ("مرحبا", "مرحبا"), ("مَرحبا", "مرحبا"),
]

MATCH_CASES = [
    ("a word", "the", "Sent you the route plan"),
    ("in any case", "THE", "Sent you the route plan"),
    ("white space at its ends goes", "  the  ", "Sent you the route plan"),
    ("Unicode's white space too: a no-break space and an ideographic space", " the　", "Sent you the route plan"),
    ("white space inside stays", "the  route", "Sent you the route plan"),
    ("nothing typed looks for nothing", "", "Sent you the route plan"),
    ("white space alone looks for nothing", "   ", "Sent you the route plan"),
    ("each place after the one before", "an", "banana"),
    ("never overlapping", "aa", "aaaa"),
    ("Cyrillic in any case", "привет", "Привет, ПРИВЕТ!"),
    ("a capital I with a dot is folded to nothing else", "istanbul", "İstanbul"),
    ("a dotless i is only itself", "ı", "IŞIK ışık"),
    ("the Kelvin sign is a k", "k", "K and k"),
    ("a sharp s is not ss", "ß", "Straße STRASSE"),
    ("ss is not a sharp s", "strasse", "STRASSE Straße"),
    ("a capital sharp s is a sharp s", "ß", "STRAẞE"),
    ("every sigma is one", "σ", "ΟΔΥΣΣΕΥΣ οδυσσευς"),
    ("past the Basic Multilingual Plane, counted in UTF-16", "𐐨", "𐐀𐐨"),
    ("an e with its accent in one is not an e", "e", "café"),
    ("an e and its accent apart: no normalization", "e", "café"),
    ("marks count", "مرحبا", "مَرحبا مرحبا"),
    ("an emoji, whatever follows it", "👍", "nice 👍🏽"),
    ("nothing found", "zz", "Sent you the route plan"),
]

STEPS_CASES = [
    ("found the newest first, a file by its name, never a line of the service", "the",
     [("text", "Thanks, I will take a look"), ("text", "We meet here at the north exit"), ("file", "the-route.pdf"),
      ("text", "Sent you the route plan"), ("service", "Bilal added the photo"), ("text", "The end")]),
    ("a file's name", "route",
     [("text", "Thanks, I will take a look"), ("file", "the-route.pdf"), ("text", "Sent you the route plan")]),
    ("nothing found", "zzqxj",
     [("text", "Thanks, I will take a look"), ("file", "the-route.pdf")]),
    ("the service alone has the words", "added",
     [("service", "Bilal added the photo"), ("text", "Thanks")]),
    ("nothing typed", "   ",
     [("text", "Thanks, I will take a look")]),
]


def build():
    return {
        "contract": "docs/CHAT-SEARCH.md",
        "version": 1,
        "unicode": json.loads((HERE / "case_folding.json").read_text())["unicode"],
        "words": WORDS,
        "whiteSpace": sorted(WHITE_SPACE),
        "fold": [{"a": a, "b": b, "same": fold(a) == fold(b)} for a, b in FOLD_CASES],
        "match": [{"name": n, "query": q, "words": w, "places": places(q, w)} for n, q, w in MATCH_CASES],
        "steps": [{"name": n, "query": q, "messages": [{"kind": k, "words": w} for k, w in m],
                   "expect": steps(m, q)} for n, q, m in STEPS_CASES],
    }


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "chat_search_vectors.json"
    text = json.dumps(build(), ensure_ascii=False, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            sys.exit("%s: not as made; run build_chat_search_vectors.py" % path)
        print("%s: as made" % path)
        return
    path.write_text(text, encoding="utf-8")
    print("%s: written" % path)


if __name__ == "__main__":
    main(sys.argv)
