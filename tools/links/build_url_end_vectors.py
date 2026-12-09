#!/usr/bin/env python3
"""The shared test vectors of where a web address in the words of a message ends (docs/LINKS.md section 16): the rule as
a reference implementation, the cases with their hand-written expectations, and url_end_vectors.json, which the tests of
the clients read.

    python3 -I build_url_end_vectors.py [--check] [FILE]    FILE: url_end_vectors.json next to this script
    python3 -I build_url_end_vectors.py --show TEXT         print the addresses the rule finds in TEXT

A case says what the rule finds ("links"). Where a client finds something else today, "now" holds that, per client:
it is not what the client should do. These values were not tested on a device: Android is its WebAddress before an
address could start after any sign, iOS is the NSDataDetector of macOS 26, the desktop is a model of
khandaq-desktop/src/chatlog/textformatter.cpp.
"""
import json
import re
import sys
import unicodedata
from pathlib import Path



def is_glued(char):
    """A letter, a mark, a digit or a connector (_): what glues a word to a scheme after it."""
    return unicodedata.category(char)[0] in "LMN" or unicodedata.category(char) == "Pc"


def ranges_of(chars):
    """A character class of chars, the runs of consecutive code points written as ranges."""
    codes = sorted(ord(c) for c in chars)
    parts = []
    first = last = codes[0]
    for code in codes[1:] + [None]:
        if code is not None and code == last + 1:
            last = code
            continue
        parts.append(re.escape(chr(first)) if first == last else re.escape(chr(first)) + "-" + re.escape(chr(last)))
        if code is not None:
            first = last = code
    return "".join(parts)


# An address starts at the start of the text or after anything but a letter, a mark, a digit or a connector: white
# space, a sign, a quotation mark, a bracket, an emoji. "lookhttps://" and "2https://" start no address.
GLUED = ranges_of([c for c in map(chr, range(sys.maxunicode + 1)) if is_glued(c)])
START = re.compile(r"(?:^|[^" + GLUED + r"])(https?://|www\.|pic\.)")
# Besides letters, marks, digits and connectors (_), the characters an address is made of. Anything else ends it: a
# quotation mark, an ellipsis, a dash, an emoji, an Arabic or a Chinese comma.
SIGNS = "-;/?:@&=+$|.!~*'()[]%#,\u263a"
JOINERS = "\u200c\u200d"
# Those of SIGNS an address does not end in: at its end they are the sentence's.
ENDING = ".,:;!?'*|\u263a"
PAIRS = {")": "(", "]": "["}
# What is left after the scheme, or after "www.", is at least this long.
MIN_REST = 2


def in_address(char):
    return char in SIGNS or char in JOINERS or unicodedata.category(char)[0] in "LMN" \
        or unicodedata.category(char) == "Pc"


def end_of(text, start):
    """Where the address that starts at start ends."""
    end = start
    while end < len(text) and in_address(text[end]):
        end += 1
    count = {bracket: text.count(bracket, start, end) for bracket in "()[]"}
    while end > start:
        last = text[end - 1]
        # A closing bracket stays when the address opened it; an opening one at the end never does.
        unpaired = last in "([" or (last in PAIRS and count[last] > count[PAIRS[last]])
        if last not in ENDING and not unpaired:
            break
        if last in count:
            count[last] -= 1
        end -= 1
    return end


def links(text):
    """The web addresses of text, in the order they stand."""
    found = []
    at = 0
    while True:
        match = START.search(text, at)
        if match is None:
            return found
        start = match.start(1)
        end = end_of(text, start)
        if end - match.end(1) >= MIN_REST:
            found.append(text[start:end])
            at = end
        else:
            at = match.end(1)


PAGE = "https://example.com/page"
FOOD = "https://example.com/Halal_(food)"


# What a client finds today where it differs (see the top of the file): not what it should find.
NOW = {
    "no-break-spaces": {"desktop": []},
    "wide-space": {"desktop": []},
    "after-a-colon": {"desktop": []},
    "after-each-sign": {"desktop": []},
    "after-a-letter": {"ios": ["lookhttps://example.com/page"]},
    "colon": {"ios": [PAGE + ":"]},
    "semicolon": {"desktop": [PAGE + ";"]},
    "question": {"ios": [PAGE + "?"]},
    "several-signs": {"ios": [PAGE + "?"]},
    "ellipsis": {"desktop": [PAGE + "\u2026"]},
    "dash": {"ios": [PAGE + "\u2014then"], "desktop": [PAGE + "\u2014then"]},
    "quote": {"desktop": [PAGE + "\""]},
    "apostrophe": {"ios": [PAGE + "'"], "desktop": [PAGE + "'"]},
    "guillemets": {"ios": [PAGE + "\u00bb"], "desktop": [PAGE + "\u00bb"]},
    "curly-quotes": {"desktop": [PAGE + "\u201d"]},
    "asterisk": {"ios": [PAGE + "*"], "desktop": [PAGE + "*"]},
    "bar": {"ios": [PAGE + "|"], "desktop": [PAGE + "|"]},
    "smiley": {"ios": [PAGE + "\u263a"], "desktop": [PAGE + "\u263a"]},
    "smiley-inside": {"ios": ["http://\u263a.example.com/\u263a"], "desktop": ["http://\u263a.example.com/\u263a"]},
    "emoji": {"ios": [PAGE + "\U0001f600"], "desktop": [PAGE + "\U0001f600"]},
    "arabic-comma": {"desktop": [PAGE + "\u060c"]},
    "arabic-question-mark": {"desktop": [PAGE + "\u061f"]},
    "arabic-semicolon": {"desktop": [PAGE + "\u061b"]},
    "chinese-enumeration-comma": {"desktop": [PAGE + "\u3001"]},
    "chinese-comma": {"desktop": [PAGE + "\uff0cthen"]},
    "chinese-full-stop": {"desktop": [PAGE + "\u3002"]},
    "chinese-exclamation": {"desktop": [PAGE + "\uff01"]},
    "in-brackets-with-words": {"desktop": [PAGE + ")"]},
    "in-brackets-with-a-full-stop": {"desktop": [PAGE + ")"]},
    "full-stop-in-brackets": {"desktop": [PAGE + ".)"]},
    "in-square-brackets": {"ios": [PAGE + "]"], "desktop": [PAGE + "]"]},
    "in-angle-brackets": {"desktop": []},
    "paired-in-brackets": {"ios": [FOOD + ")"], "desktop": [FOOD + ")"]},
    "paired-square-in-brackets": {"desktop": ["https://example.com/a[0]]"]},
    "closed-then-opened": {"desktop": ["https://example.com/a)("]},
    "square-closed-then-opened": {"ios": ["https://example.com/a]["], "desktop": ["https://example.com/a]["]},
    "square-opened-at-the-end": {"ios": [PAGE + "["], "desktop": [PAGE + "["]},
    "opened-at-the-end": {"desktop": [PAGE + "("]},
    "opened-inside": {"ios": ["https://example.com/"]},
    "closed-inside": {"ios": ["https://example.com/a"]},
    "query-with-a-question-mark": {"ios": ["https://example.com/?a=1?"]},
    "address-inside": {"desktop": []},
    "arabic-digit": {"ios": ["https://example.com"]},
    "arabic": {"desktop": ["https://example.com/\u062d\u0644\u0627\u0644\u060c"]},
    "chinese": {"desktop": ["https://example.com/\u5370\u7ae0\u3002"]},
    "pic": {"desktop": []},
    "www-page": {"desktop": ["www.example.com/page\u2026"]},
    "one-letter": {"ios": ["https://a"], "desktop": ["https://a"]},
    "scheme-and-signs": {"desktop": ["https://", "www"]},
    "after-a-quote": {"android": []},
    "after-a-quote-with-a-full-stop": {"android": []},
    "after-an-apostrophe": {"android": []},
    "after-guillemets": {"android": [], "ios": [PAGE + "\u00bb"], "desktop": []},
    "after-curly-quotes": {"android": [], "desktop": []},
    "after-single-curly-quotes": {"android": [], "ios": [PAGE + "\u2019"], "desktop": []},
    "after-a-low-quote": {"android": [], "desktop": []},
    "after-closing-quotes": {"android": [], "ios": [PAGE + "\u00ab", PAGE], "desktop": []},
    "after-a-square-bracket": {"android": []},
    "paired-square-after-a-square-bracket": {"android": []},
    "after-a-brace": {"android": [], "desktop": []},
    "after-corner-brackets": {"android": [], "desktop": []},
    "after-double-angle-brackets": {"android": [], "desktop": []},
    "after-a-fullwidth-bracket": {"android": [], "desktop": []},
    "arabic-guillemets": {"android": [], "ios": [PAGE + "\u00bb"], "desktop": []},
    "chinese-quotes": {"android": [], "desktop": []},
    "www-after-a-quote": {"android": []},
    "quote-inside": {"desktop": ["https://example.com/a\"b"]},
    "apostrophe-inside-quoted": {"android": []},
    "after-a-digit": {"ios": ["example.com/page"]},
    "after-a-comma": {"android": [], "desktop": []},
    "numbered": {"android": [], "desktop": []},
    "after-an-exclamation": {"android": [], "desktop": []},
    "after-an-asterisk": {"android": [], "ios": [PAGE + "*"], "desktop": []},
    "after-a-slash": {"android": [], "desktop": []},
    "after-an-equals-sign": {"android": [], "desktop": []},
    "after-an-emoji": {"android": [], "desktop": []},
    "after-an-underscore": {"ios": [PAGE + "_"]},
    "after-a-mark": {"ios": ["example.com/page"]},
    "archive": {"desktop": []},
    "archive-in-brackets": {"desktop": []},
}


def case(ident, text, expected):
    one = {"id": ident, "text": text, "links": expected}
    if ident in NOW:
        one["now"] = NOW[ident]
    return one


def cases():
    look = "look "
    yield case("plain", look + PAGE, [PAGE])
    yield case("plain-in-the-middle", look + PAGE + " and tell me", [PAGE])
    yield case("after-a-line-break", "look\n" + PAGE, [PAGE])
    yield case("no-break-spaces", "look\u00a0" + PAGE + "\u00a0now", [PAGE])
    yield case("wide-space", "look\u3000" + PAGE + "\u3000now", [PAGE])
    yield case("after-a-colon", "look:" + PAGE, [PAGE])
    yield case("after-each-sign", "a.https://example.com/1 b:https://example.com/2 c;https://example.com/3 "
               "d?https://example.com/4 e-https://example.com/5 f]https://example.com/6 g<https://example.com/7 "
               "h(https://example.com/8", ["https://example.com/%d" % i for i in range(1, 9)])
    yield case("after-a-letter", "look" + PAGE, [])
    yield case("line-break", PAGE + "\nnext line", [PAGE])

    # A sign of the sentence after the address is not its own.
    yield case("full-stop", look + PAGE + ".", [PAGE])
    yield case("full-stop-in-the-middle", look + PAGE + ". Then", [PAGE])
    yield case("comma", look + PAGE + ", then", [PAGE])
    yield case("colon", look + PAGE + ":", [PAGE])
    yield case("semicolon", look + PAGE + ";", [PAGE])
    yield case("exclamation", look + PAGE + "!", [PAGE])
    yield case("exclamation-in-the-middle", look + PAGE + "! Then", [PAGE])
    yield case("exclamation-after-a-host", look + "https://example.com!", ["https://example.com"])
    yield case("question", look + PAGE + "?", [PAGE])
    yield case("several-signs", look + PAGE + "?!...", [PAGE])
    yield case("ellipsis", look + PAGE + "\u2026", [PAGE])
    yield case("dash", look + PAGE + "\u2014then", [PAGE])
    yield case("quote", "he wrote \"look " + PAGE + "\"", [PAGE])
    yield case("apostrophe", "he wrote 'look " + PAGE + "'", [PAGE])
    yield case("guillemets", "\u00absee " + PAGE + "\u00bb", [PAGE])
    yield case("curly-quotes", "\u201csee " + PAGE + "\u201d", [PAGE])
    yield case("asterisk", "*look " + PAGE + "*", [PAGE])
    yield case("bar", look + PAGE + "| next", [PAGE])
    yield case("smiley", look + PAGE + "\u263a", [PAGE])
    yield case("smiley-inside", look + "http://\u263a.example.com/\u263a.", ["http://\u263a.example.com/"])
    yield case("emoji", look + PAGE + "\U0001f600", [PAGE])
    yield case("arabic-comma", look + PAGE + "\u060c then", [PAGE])
    yield case("arabic-question-mark", look + PAGE + "\u061f", [PAGE])
    yield case("arabic-semicolon", look + PAGE + "\u061b", [PAGE])
    yield case("chinese-enumeration-comma", look + PAGE + "\u3001", [PAGE])
    yield case("chinese-comma", look + PAGE + "\uff0cthen", [PAGE])
    yield case("chinese-full-stop", look + PAGE + "\u3002", [PAGE])
    yield case("chinese-exclamation", look + PAGE + "\uff01", [PAGE])

    # Brackets: one the address opened stays closed, any other goes.
    yield case("in-brackets", "(" + PAGE + ")", [PAGE])
    yield case("in-brackets-with-words", "(look " + PAGE + ")", [PAGE])
    yield case("in-brackets-with-a-full-stop", "(look " + PAGE + ").", [PAGE])
    yield case("full-stop-in-brackets", "(look " + PAGE + ".)", [PAGE])
    yield case("in-square-brackets", "[look " + PAGE + "]", [PAGE])
    yield case("in-angle-brackets", "<" + PAGE + ">", [PAGE])
    yield case("paired", look + FOOD, [FOOD])
    yield case("paired-in-the-middle", look + FOOD + " and more", [FOOD])
    yield case("paired-with-a-full-stop", look + FOOD + ".", [FOOD])
    yield case("paired-with-an-exclamation", look + FOOD + "!", [FOOD])
    yield case("paired-in-brackets", "(look " + FOOD + ")", [FOOD])
    yield case("paired-inside", look + FOOD + "/more,", [FOOD + "/more"])
    yield case("paired-twice", look + "https://example.com/a_(b_(c))", ["https://example.com/a_(b_(c))"])
    yield case("paired-empty", look + "https://example.com/a()", ["https://example.com/a()"])
    yield case("paired-square", look + "https://example.com/a[0]", ["https://example.com/a[0]"])
    yield case("paired-square-in-brackets", "[look https://example.com/a[0]]", ["https://example.com/a[0]"])
    yield case("closed-then-opened", look + "https://example.com/a)(", ["https://example.com/a"])
    yield case("square-closed-then-opened", look + "https://example.com/a][", ["https://example.com/a"])
    yield case("square-opened-at-the-end", look + PAGE + "[", [PAGE])
    yield case("opened-at-the-end", look + PAGE + "(", [PAGE])
    yield case("opened-inside", look + "https://example.com/(page", ["https://example.com/(page"])
    yield case("closed-inside", look + "https://example.com/a)b", ["https://example.com/a)b"])
    yield case("address-in-brackets", look + "http://[::1]:8080/a", ["http://[::1]:8080/a"])

    # Right after a quotation mark or an opening bracket: the mark is the sentence's, and so is the one that closes it.
    yield case("after-a-quote", "he wrote \"" + PAGE + "\"", [PAGE])
    yield case("after-a-quote-with-a-full-stop", "\"" + PAGE + "\".", [PAGE])
    yield case("after-an-apostrophe", "'" + PAGE + "'", [PAGE])
    yield case("after-guillemets", "\u00ab" + PAGE + "\u00bb", [PAGE])
    yield case("after-curly-quotes", "\u201c" + PAGE + "\u201d", [PAGE])
    yield case("after-single-curly-quotes", "\u2018" + PAGE + "\u2019", [PAGE])
    yield case("after-a-low-quote", "\u201e" + PAGE + "\u201c", [PAGE])
    yield case("after-closing-quotes", "\u00bb" + PAGE + "\u00ab and \u201d" + PAGE + "\u201d", [PAGE, PAGE])
    yield case("after-a-square-bracket", "[" + PAGE + "]", [PAGE])
    yield case("paired-square-after-a-square-bracket", "[https://example.com/a[0]]", ["https://example.com/a[0]"])
    yield case("after-a-brace", "{" + PAGE + "}", [PAGE])
    yield case("after-corner-brackets", "\u300c" + PAGE + "\u300d", [PAGE])
    yield case("after-double-angle-brackets", "\u300a" + PAGE + "\u300b", [PAGE])
    yield case("after-a-fullwidth-bracket", "\uff08" + PAGE + "\uff09", [PAGE])
    yield case("arabic-guillemets", "\u0642\u0627\u0644 \u00ab" + PAGE + "\u00bb.", [PAGE])
    yield case("chinese-quotes", "\u8bf7\u770b\u201c" + PAGE + "\u201d\u3002", [PAGE])
    yield case("www-after-a-quote", "\"www.example.com\"", ["www.example.com"])
    yield case("after-a-digit", "2" + PAGE, [])
    yield case("quote-inside", look + "https://example.com/a\"b", ["https://example.com/a"])
    yield case("apostrophe-inside", look + "https://example.com/it's", ["https://example.com/it's"])
    yield case("apostrophe-inside-quoted", "'https://example.com/it's'", ["https://example.com/it's"])

    # Right after any other sign too, but a letter, a mark, a digit or a connector.
    yield case("after-a-comma", "see," + PAGE, [PAGE])
    yield case("numbered", "1)https://example.com/1 2)https://example.com/2",
               ["https://example.com/1", "https://example.com/2"])
    yield case("after-an-exclamation", "wow!" + PAGE, [PAGE])
    yield case("after-an-asterisk", "*" + PAGE + "*", [PAGE])
    yield case("after-a-slash", "a/" + PAGE, [PAGE])
    yield case("after-an-equals-sign", "?u=" + PAGE, [PAGE])
    yield case("after-an-emoji", "\U0001f600" + PAGE, [PAGE])
    yield case("after-an-underscore", "_" + PAGE + "_", [])
    yield case("after-a-mark", "e\u0301" + PAGE, [])
    yield case("archive", look + "https://web.archive.org/web/2020/" + PAGE, ["https://web.archive.org/web/2020/" + PAGE])
    yield case("archive-in-brackets", "(https://web.archive.org/web/2020/" + PAGE + ")",
               ["https://web.archive.org/web/2020/" + PAGE])

    # Signs of an address stay: inside it, and these at its end too.
    yield case("query", look + "https://example.com/?a=1&b=2", ["https://example.com/?a=1&b=2"])
    yield case("query-with-a-question-mark", look + "https://example.com/?a=1?", ["https://example.com/?a=1"])
    yield case("equals", look + "https://example.com/?q=", ["https://example.com/?q="])
    yield case("equals-twice", look + "https://example.com/?t=YWJj==", ["https://example.com/?t=YWJj=="])
    yield case("equals-with-an-exclamation", look + "https://example.com/?t=YWJj==!", ["https://example.com/?t=YWJj=="])
    yield case("ampersand", look + PAGE + "&", [PAGE + "&"])
    yield case("hyphen", look + "https://example.com/abcDEF123x-", ["https://example.com/abcDEF123x-"])
    yield case("underscore", look + PAGE + "_", [PAGE + "_"])
    yield case("slash", look + "https://example.com/", ["https://example.com/"])
    yield case("slash-with-an-exclamation", look + "https://example.com/!", ["https://example.com/"])
    yield case("hash", look + PAGE + "#", [PAGE + "#"])
    yield case("percent-plus-tilde", look + PAGE + "%20+~", [PAGE + "%20+~"])
    yield case("signs-inside", look + "https://example.com/a,b;c!d*e'f|g:h@i.j",
               ["https://example.com/a,b;c!d*e'f|g:h@i.j"])

    yield case("signs-of-a-host", look + "https://me+you@example.com:8080/$a~b%25c#d&e=f",
               ["https://me+you@example.com:8080/$a~b%25c#d&e=f"])
    yield case("address-inside", look + "https://example.com/?https://example.org/",
               ["https://example.com/?https://example.org/"])

    # Letters of any script.
    yield case("joiner", look + "https://example.com/\u0645\u06cc\u200c\u0634",
               ["https://example.com/\u0645\u06cc\u200c\u0634"])
    yield case("mark", look + "https://example.com/cafe\u0301", ["https://example.com/cafe\u0301"])
    yield case("arabic-digit", look + "https://example.com/\u0663", ["https://example.com/\u0663"])
    yield case("russian", look + "https://example.com/\u0425\u0430\u043b\u044f\u043b\u044c_(\u0435\u0434\u0430)!",
               ["https://example.com/\u0425\u0430\u043b\u044f\u043b\u044c_(\u0435\u0434\u0430)"])
    yield case("arabic", look + "https://example.com/\u062d\u0644\u0627\u0644\u060c \u062b\u0645",
               ["https://example.com/\u062d\u0644\u0627\u0644"])
    yield case("chinese", look + "https://example.com/\u5370\u7ae0\u3002", ["https://example.com/\u5370\u7ae0"])

    # Without a scheme, more than one, none.
    yield case("www", look + "www.example.com!", ["www.example.com"])
    yield case("pic", look + "pic.twitter.com/abc!", ["pic.twitter.com/abc"])
    yield case("www-page", look + "www.example.com/page\u2026", ["www.example.com/page"])
    yield case("two", "https://example.com/1, https://example.org/2!",
               ["https://example.com/1", "https://example.org/2"])
    yield case("two-after-a-sign", "https://example.com/1! (www.example.org/2)?",
               ["https://example.com/1", "www.example.org/2"])
    yield case("one-letter", look + "https://a", [])
    yield case("two-letters", look + "https://ab", ["https://ab"])
    yield case("scheme-only", "the scheme is https://", [])
    yield case("scheme-and-signs", "https://!.. and www...", [])


def build():
    out = []
    ids = set()
    for one in cases():
        if one["id"] in ids:
            raise SystemExit("%s is there twice" % one["id"])
        ids.add(one["id"])
        found = links(one["text"])
        if found != one["links"]:
            raise SystemExit("%s: the rule finds %r, the case says %r" % (one["id"], found, one["links"]))
        if same := [k for k, v in one.get("now", {}).items() if v == one["links"]]:
            raise SystemExit("%s: %s does not differ" % (one["id"], same))
        out.append(one)
    if set(NOW) - ids:
        raise SystemExit("no such cases: %s" % sorted(set(NOW) - ids))
    return json.dumps({"rule": "docs/LINKS.md section 16", "ending": ENDING,
                       "now": "what a client finds today where it differs; not tested on a device: Android is its "
                              "WebAddress before an address could start after any sign, iOS is the "
                              "NSDataDetector of macOS 26, the desktop is a model of textformatter.cpp",
                       "cases": out}, indent=1) + "\n"


def main(argv):
    if len(argv) == 3 and argv[1] == "--show":
        print(json.dumps(links(argv[2]), ensure_ascii=False))
        return 0
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("url_end_vectors.json"))]
    text = build()
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_url_end_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
