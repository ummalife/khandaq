#!/usr/bin/env python3
"""The shared cases of docs/TEXT-FORMATTING.md: the marks of text formatting (*bold*, /italic/, _underline_,
~strike~, `code` and the rest) and Colored names in groups, as a reference implementation, the cases, and
format_vectors.json, which the tests of the clients read.

    python3 -I build_format_vectors.py [--check] [FILE]     FILE: format_vectors.json next to this script
    python3 -I build_format_vectors.py --show MODE TEXT     the runs of TEXT drawn as MODE says (off, keep, hide)

"format" cases give the words of a message ("text") and the mentions in them ("mentions", [start, end) in UTF-16 code
units, as NAMES.md section 4 finds them); "links" are the web addresses docs/LINKS.md section 16 finds in the words,
which the builder finds itself with the reference of tools/links. For each choice ("off", "keep", "hide") a case says
what the bubble draws: runs, each a piece of the words as shown, in order, with its "styles", the "link" it opens and
the "mention" (its index) it is, when it is one. Runs next to each other never have the same styles, link and mention.

"limits" cases are words made of "unit" said "times" times: whether they are "formatted" at all.

Runs that are a quote line (section 3.8) say so ("quote": true), under every choice, Off included.

"names" cases say in which ink a name of a member is drawn: "tone" (the tone of the key, design/DESIGN.md "Colour"),
"ink" (the bubble's ink) or "meta" (the bubble's meta colour).

Where the desktop drew something else before X-6 reached it (until 12.12.2026), "desktop" holds that, as compact runs
(below): it is not what a client should do (docs/TEXT-FORMATTING.md section 9), and it differs from the case.

What a case comes to is written by hand, as compact runs ("text", "flags": b bold, i italic, u underline, s strike,
c code, L link, M mention, Q quote line), and must be what the reference says.
"""
import importlib.util
import json
import sys
import unicodedata
from pathlib import Path

RULE = "docs/TEXT-FORMATTING.md"
# Its row of docs/PARITY.md.
PARITY_ROW = "MSG-32"
MODES = ("off", "keep", "hide")
STYLES = ("bold", "italic", "underline", "strike", "code")
FLAGS = {"bold": "b", "italic": "i", "underline": "u", "strike": "s", "code": "c"}
# The marks, in the order their spans are found (section 3.4): code first, then the single marks, then the double ones.
MARKS = (
    ("```", "code"),
    ("`", "code"),
    ("/", "italic"),
    ("*", "bold"),
    ("_", "underline"),
    ("~", "strike"),
    ("**", "bold"),
    ("//", "italic"),
    ("__", "underline"),
    ("~~", "strike"),
)
# White space (section 3.1): the characters of Unicode's White_Space property.
WHITE_SPACE = frozenset(map(chr, (0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x20, 0x85, 0xA0, 0x1680, *range(0x2000, 0x200B),
                                  0x2028, 0x2029, 0x202F, 0x205F, 0x3000)))
LINE_BREAK = "\n"
# The signs of the marks: never the punctuation that bounds a span (section 3.1).
SIGNS = frozenset("*/_~`")
# What may stand right before an opening mark besides white space: an opening bracket or quotation mark (Unicode's Ps
# and Pi) and the two quotation marks of a keyboard, which open as well as close.
OPENING_CATEGORIES = ("Ps", "Pi")
OPENING_QUOTES = frozenset("\"'")
# What starts a quote line (section 3.8): ">" and the full-width ">".
QUOTE_SIGNS = frozenset(">\uff1e")
# What a code block holds between its fences, at most, and how long the words may be to be formatted at all; both in
# UTF-16 code units (section 3.6).
BLOCK_MAX = 8000
WORDS_MAX = 16000
INKS = ("tone", "ink", "meta")


def load(folder, name):
    """A reference of another contract, from tools/."""
    path = Path(__file__).resolve().parent.parent / folder / name
    spec = importlib.util.spec_from_file_location("khandaq_" + path.stem, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


# docs/LINKS.md section 16 (tools/links/build_url_end_vectors.py).
LINKS = load("links", "build_url_end_vectors.py")
# The emoji of docs/NAMES.md's tables (tools/names/name_vectors_check.py, EMOJI_RANGES: Extended_Pictographic and the
# skin tones of Unicode 15.1, with the letters of flags), which may stand right after a closing mark (section 3.1).
EMOJI_RANGES = tuple(load("names", "name_vectors_check.py").EMOJI_RANGES)
# A keycap: one of these, then U+FE0F or not, then U+20E3.
KEYCAP_BASES = frozenset("0123456789#*")


def units(text):
    """The length of text in UTF-16 code units."""
    return len(text.encode("utf-16-le")) // 2


def to_units(text, index):
    return units(text[:index])


def from_units(text, offset):
    """The index in text (code points) of an offset in UTF-16 code units."""
    count = 0
    for index, char in enumerate(text):
        if count == offset:
            return index
        count += units(char)
    if count == offset:
        return len(text)
    raise ValueError("offset %d is inside a character of %r" % (offset, text))


def link_spans(text):
    """The web addresses of text as LINKS.md section 16 finds them: (start, end, href), indices of code points."""
    found = []
    at = 0
    while True:
        match = LINKS.START.search(text, at)
        if match is None:
            return found
        start = match.start(1)
        end = LINKS.end_of(text, start)
        if end - match.end(1) >= LINKS.MIN_REST:
            address = text[start:end]
            # "www." and "pic." have no scheme of their own (LINKS.md section 16).
            href = address if address.startswith(("http://", "https://")) else "http://" + address
            found.append((start, end, href))
            at = end
        else:
            at = match.end(1)


# ---------------------------------------------------------------------------------------------------------------
# The reference.


class Cell:
    """One character of the words, and what the formatting made of it."""

    __slots__ = ("char", "link", "mention", "styles", "span", "literal", "hidden", "quote")

    def __init__(self, char, link=None, mention=None):
        self.char = char
        self.link = link
        self.mention = mention
        self.styles = set()
        # (number, "open" or "close") once the character is a mark of a span.
        self.span = None
        # Inside a code span: never a mark (section 3.5).
        self.literal = False
        # Not drawn: a mark under Hide the marks, or a line break next to a fence (section 4).
        self.hidden = False
        # A character of a quote line (section 3.8).
        self.quote = False


def is_space(cell):
    """White space for the bounds of a span: a mark of a span found before is none."""
    return cell.span is None and cell.char in WHITE_SPACE


def is_mark(cell, sign):
    """The character can be a mark: the sign, in the words themselves, not in a link, a mention or code."""
    return (cell.char == sign and cell.span is None and not cell.literal and cell.link is None
            and cell.mention is None)


def opens(char):
    """May stand right before an opening mark (section 3.1)."""
    return unicodedata.category(char) in OPENING_CATEGORIES or char in OPENING_QUOTES


def is_punctuation(char):
    """May stand right after a closing mark (section 3.1): punctuation, but the signs of the marks."""
    return unicodedata.category(char).startswith("P") and char not in SIGNS


def bounded_before(cells, at):
    if at == 0 or is_space(cells[at - 1]):
        return True
    cell = cells[at - 1]
    return cell.span is None and opens(cell.char)


def is_emoji(char):
    code = ord(char)
    return any(first <= code <= last for first, last in EMOJI_RANGES)


def starts_emoji(cells, at):
    """An emoji starts at at: a code point of EMOJI_RANGES, or a keycap (section 3.1)."""
    if is_emoji(cells[at].char):
        return True
    if cells[at].char not in KEYCAP_BASES:
        return False
    after = at + 1
    if after < len(cells) and cells[after].char == "\ufe0f":
        after += 1
    return after < len(cells) and cells[after].char == "\u20e3"


def bounded_after(cells, end):
    if end == len(cells) or is_space(cells[end]):
        return True
    cell = cells[end]
    return cell.span is None and (is_punctuation(cell.char) or starts_emoji(cells, end))


def match_single(cells, at, sign):
    """A span of one mark starting at at (section 3.2): its end, or None."""
    n = len(cells)
    if not is_mark(cells[at], sign) or not bounded_before(cells, at):
        return None
    if at + 1 >= n or is_space(cells[at + 1]):
        return None
    for k in range(at + 1, n):
        if cells[k].char == LINE_BREAK:
            return None
        if is_mark(cells[k], sign):
            # The first mark after the opening one closes the span, or none does.
            if k == at + 1 or is_space(cells[k - 1]) or not bounded_after(cells, k + 1):
                return None
            return k + 1
    return None


def match_double(cells, at, sign):
    """A span of a doubled mark starting at at (section 3.3): its end, or None."""
    n = len(cells)
    if at + 1 >= n or not (is_mark(cells[at], sign) and is_mark(cells[at + 1], sign)):
        return None
    if not bounded_before(cells, at) or at + 2 >= n or is_space(cells[at + 2]):
        return None
    # The nearest closing pair that ends the span; what it holds may hold the sign alone.
    for k in range(at + 3, n - 1):
        if cells[k - 1].char == LINE_BREAK:
            return None
        if (is_mark(cells[k], sign) and is_mark(cells[k + 1], sign) and not is_space(cells[k - 1])
                and bounded_after(cells, k + 2)):
            return k + 2
    return None


def match_block(cells, at):
    """A code block starting at at (section 3.5): its end, or None."""
    n = len(cells)
    if at + 3 >= n or not all(is_mark(cells[at + j], "`") for j in range(3)) or not bounded_before(cells, at):
        return None
    if cells[at + 3].char == "`":
        return None
    held = 0
    for k in range(at + 4, n - 2):
        held += units(cells[k - 1].char)
        if held > BLOCK_MAX:
            return None
        if (all(is_mark(cells[k + j], "`") for j in range(3)) and cells[k - 1].char != "`"
                and bounded_after(cells, k + 3)):
            return k + 3
    return None


def crosses(cells, at, end, size):
    """The span would hold one mark of a span found before and not the other (section 3.4)."""
    sides = {}
    for cell in cells[at + size:end - size]:
        if cell.span is not None:
            sides.setdefault(cell.span[0], set()).add(cell.span[1])
    return any(len(found) == 1 for found in sides.values())


def format_cells(cells, hide):
    """Finds the spans, mark by mark in the order of MARKS, and styles what they hold."""
    number = 0
    for sign, style in MARKS:
        size = len(sign)
        at = 0
        while at < len(cells):
            if size == 3:
                end = match_block(cells, at)
            elif size == 2:
                end = match_double(cells, at, sign[0])
            else:
                end = match_single(cells, at, sign)
            if end is None:
                at += 1
                continue
            if not crosses(cells, at, end, size):
                for j in range(size):
                    cells[at + j].span = (number, "open")
                    cells[end - 1 - j].span = (number, "close")
                for k in range(at, end):
                    cells[k].styles.add(style)
                    if hide and (k < at + size or k >= end - size):
                        cells[k].hidden = True
                held = cells[at + size:end - size]
                if style == "code":
                    for cell in held:
                        cell.literal = True
                if size == 3 and hide and any(cell.char != LINE_BREAK for cell in held):
                    # Section 4: the line breaks next to the fences go with them.
                    if held[0].char == LINE_BREAK:
                        held[0].hidden = True
                    if held[-1].char == LINE_BREAK:
                        held[-1].hidden = True
                number += 1
            at = end


def mark_quote_lines(cells):
    """Section 3.8: a line whose first character is a quote sign outside code is a quote line, whole."""
    line_start = 0
    for index in range(len(cells) + 1):
        if index < len(cells) and cells[index].char != LINE_BREAK:
            continue
        first = cells[line_start] if line_start < index else None
        if first is not None and first.char in QUOTE_SIGNS and not first.literal:
            for cell in cells[line_start:index]:
                cell.quote = True
        line_start = index + 1


def runs(text, mentions, mode):
    """What the bubble draws of text under a choice: a list of runs (see the top of the file)."""
    links = link_spans(text)
    cells = [Cell(char) for char in text]
    for start, end, href in links:
        for cell in cells[start:end]:
            cell.link = href
    for index, (start, end) in enumerate(mentions):
        for cell in cells[from_units(text, start):from_units(text, end)]:
            cell.mention = index
    if mode != "off" and units(text) <= WORDS_MAX:
        format_cells(cells, mode == "hide")
    mark_quote_lines(cells)
    out = []
    for cell in cells:
        if cell.hidden:
            continue
        styles = [style for style in STYLES if style in cell.styles]
        if out and out[-1]["styles"] == styles and out[-1].get("link") == cell.link \
                and out[-1].get("mention") == cell.mention and out[-1].get("quote", False) == cell.quote:
            out[-1]["text"] += cell.char
            continue
        run = {"text": cell.char, "styles": styles}
        if cell.link is not None:
            run["link"] = cell.link
        if cell.mention is not None:
            run["mention"] = cell.mention
        if cell.quote:
            run["quote"] = True
        out.append(run)
    return out


def compact(full):
    """Runs in the compact form the cases are written in."""
    out = []
    for run in full:
        flags = "".join(FLAGS[style] for style in run["styles"])
        flags += "L" if "link" in run else ""
        flags += "M" if "mention" in run else ""
        flags += "Q" if run.get("quote") else ""
        out.append([run["text"], flags])
    return out


def name_ink(case):
    """The ink of a member's name (section 7)."""
    if case["author"] == "nobody":
        return "meta"
    if case["chat"] == "group" and not case["coloredNames"]:
        return "ink"
    return "tone"


# ---------------------------------------------------------------------------------------------------------------
# The cases.

# What the desktop drew before X-6 where it differs from a case, by case name (section 9, a history).
DESKTOP = {}


def fmt(name, text, keep, hide, mentions=(), desktop=None, off=None):
    """A case; off, when given, is what Off draws (a quote line), else the words as they are."""
    case = {"name": name, "text": text}
    if mentions:
        case["mentions"] = [list(span) for span in mentions]
    case["expect"] = {"keep": keep, "hide": hide}
    if off is not None:
        case["expect"]["off"] = off
    if desktop is not None:
        DESKTOP[name] = desktop
    return case


def at(text, part, nth=0):
    """[start, end) of the nth occurrence of part in text, in UTF-16 code units."""
    index = -1
    for _ in range(nth + 1):
        index = text.index(part, index + 1)
    return (to_units(text, index), to_units(text, index + len(part)))


PAGE = "https://example.com/page"


def format_cases():
    # 1. Each mark alone.
    yield fmt("m01 bold", "*bold*", [["*bold*", "b"]], [["bold", "b"]])
    yield fmt("m02 italic", "/italic/", [["/italic/", "i"]], [["italic", "i"]])
    yield fmt("m03 underline", "_underline_", [["_underline_", "u"]], [["underline", "u"]])
    yield fmt("m04 strike", "~strike~", [["~strike~", "s"]], [["strike", "s"]])
    yield fmt("m05 code", "`code`", [["`code`", "c"]], [["code", "c"]])
    yield fmt("m06 bold doubled", "**bold**", [["**bold**", "b"]], [["bold", "b"]])
    yield fmt("m07 italic doubled", "//italic//", [["//italic//", "i"]], [["italic", "i"]])
    yield fmt("m08 underline doubled", "__underline__", [["__underline__", "u"]], [["underline", "u"]])
    yield fmt("m09 strike doubled", "~~strike~~", [["~~strike~~", "s"]], [["strike", "s"]])
    yield fmt("m10 code block on one line", "```code```", [["```code```", "c"]], [["code", "c"]])
    yield fmt("m11 one letter", "*a*", [["*a*", "b"]], [["a", "b"]])
    yield fmt("m12 in a sentence", "this is *very* good", [["this is ", ""], ["*very*", "b"], [" good", ""]],
              [["this is ", ""], ["very", "b"], [" good", ""]])
    yield fmt("m13 two spans", "*one* and _two_", [["*one*", "b"], [" and ", ""], ["_two_", "u"]],
              [["one", "b"], [" and ", ""], ["two", "u"]])
    yield fmt("m14 the same mark twice", "*one* *two*", [["*one*", "b"], [" ", ""], ["*two*", "b"]],
              [["one", "b"], [" ", ""], ["two", "b"]])
    yield fmt("m15 words between the marks", "*several words here*", [["*several words here*", "b"]],
              [["several words here", "b"]])
    yield fmt("m16 the nearest closing mark", "*aaa* aaa*", [["*aaa*", "b"], [" aaa*", ""]],
              [["aaa", "b"], [" aaa*", ""]])
    yield fmt("m17 on lines of their own", "first\n*second*\nthird", [["first\n", ""], ["*second*", "b"],
                                                                      ["\nthird", ""]],
              [["first\n", ""], ["second", "b"], ["\nthird", ""]])
    yield fmt("m18 Arabic", "هذا *مهم* جدا",
              [["هذا ", ""], ["*مهم*", "b"], [" جدا", ""]],
              [["هذا ", ""], ["مهم", "b"], [" جدا", ""]])
    yield fmt("m19 an emoji inside", "*hi \U0001F600*", [["*hi \U0001F600*", "b"]], [["hi \U0001F600", "b"]])
    yield fmt("m23 an emoji with a skin tone inside", "*great \U0001F44D\U0001F3FD*",
              [["*great \U0001F44D\U0001F3FD*", "b"]], [["great \U0001F44D\U0001F3FD", "b"]],
              desktop={"keep": [["*great \U0001F44D\U0001F3FD*", ""]], "hide": [["*great \U0001F44D\U0001F3FD*", ""]]})
    yield fmt("m20 a double span holds its sign", "**a*b**", [["**a*b**", "b"]], [["a*b", "b"]])
    yield fmt("m21 a double span, its nearest closing pair", "**a** b**", [["**a**", "b"], [" b**", ""]],
              [["a", "b"], [" b**", ""]])
    yield fmt("m22 three stars", "***a***", [["***a***", "b"]], [["*a*", "b"]])

    # 2. What white space bounds.
    yield fmt("w01 no-break spaces", "a *b* c", [["a ", ""], ["*b*", "b"], [" c", ""]],
              [["a ", ""], ["b", "b"], [" c", ""]])
    yield fmt("w02 the wide space", "a　*b*　c", [["a　", ""], ["*b*", "b"], ["　c", ""]],
              [["a　", ""], ["b", "b"], ["　c", ""]])
    yield fmt("w03 a tab", "a\t*b*", [["a\t", ""], ["*b*", "b"]], [["a\t", ""], ["b", "b"]])

    # 3. Not marks.
    for name, text in (
            ("n01 inside a word", "a*b*c"),
            ("n02 glued before", "x*a* y"),
            ("n03 glued after", "y *a*x"),
            ("n04 snake_case", "my_long_name"),
            ("n05 a product", "2*3*4"),
            ("n10 a space after the opening mark", "* a*"),
            ("n11 a space before the closing mark", "*a *"),
            ("n12 nothing between", "**"),
            ("n13 four stars", "****"),
            ("n14 only a space between", "* *"),
            ("n15 across a line break", "*a\nb*"),
            ("n16 doubled, across a line break", "**a\nb**"),
            ("n17 the sign inside a single span", "*a*b*"),
            ("n18 a path", "cd /usr/bin/ now"),
            ("n19 and/or", "and/or"),
            ("n20 a fraction", "1/2"),
            ("n21 a method", "call self.__init__() now"),
            ("n22 a backslash is no escape", "\\*a\\*"),
            ("n23 empty code", "``"),
            ("n24 code opened by a space", "` a`"),
            ("n25 a block with nothing", "``````"),
    ):
        yield fmt(name, text, [[text, ""]], [[text, ""]])
    yield fmt("n30 an opening mark after a sign that opens nothing", "a,*b* .*c* -*d*",
              [["a,*b* .*c* -*d*", ""]], [["a,*b* .*c* -*d*", ""]])
    yield fmt("n31 an emoji before an opening mark", "\U0001F64F*thanks*", [["\U0001F64F*thanks*", ""]],
              [["\U0001F64F*thanks*", ""]])
    yield fmt("n32 a mark after a closing mark", "*a*_ *b*/", [["*a*_ *b*/", ""]], [["*a*_ *b*/", ""]])
    yield fmt("n26 a folder name between spaces", "open /tmp/ now", [["open ", ""], ["/tmp/", "i"], [" now", ""]],
              [["open ", ""], ["tmp", "i"], [" now", ""]])
    yield fmt("n33 a folder name alone", "/tmp/", [["/tmp/", "i"]], [["tmp", "i"]])
    yield fmt("n34 a folder name at the end of a sentence", "files in /tmp/.", [["files in ", ""], ["/tmp/", "i"],
                                                                                [".", ""]],
              [["files in ", ""], ["tmp", "i"], [".", ""]],
              desktop={"keep": [["files in /tmp/.", ""]], "hide": [["files in /tmp/.", ""]]})
    yield fmt("n35 a path stays", "see /usr/local/bin and /usr/local/", [["see /usr/local/bin and /usr/local/", ""]],
              [["see /usr/local/bin and /usr/local/", ""]])
    yield fmt("n27 a double underscore name alone", "__init__", [["__init__", "u"]], [["init", "u"]])
    yield fmt("n36 a method called after a space", "call __init__() now",
              [["call ", ""], ["__init__", "u"], ["() now", ""]], [["call ", ""], ["init", "u"], ["() now", ""]],
              desktop={"keep": [["call __init__() now", ""]], "hide": [["call __init__() now", ""]]})
    yield fmt("n28 markup is words", "<b>a</b> *a < b & c*", [["<b>a</b> ", ""], ["*a < b & c*", "b"]],
              [["<b>a</b> ", ""], ["a < b & c", "b"]])
    yield fmt("n29 entities are words", "*&lt;* &amp;", [["*&lt;*", "b"], [" &amp;", ""]],
              [["&lt;", "b"], [" &amp;", ""]])

    # 4. Punctuation around a span (section 3.1).
    plain_now = lambda text: {"keep": [[text, ""]], "hide": [[text, ""]]}
    yield fmt("p01 a comma after", "it is *bold*, right", [["it is ", ""], ["*bold*", "b"], [", right", ""]],
              [["it is ", ""], ["bold", "b"], [", right", ""]], desktop=plain_now("it is *bold*, right"))
    yield fmt("p02 a full stop after", "it is *bold*.", [["it is ", ""], ["*bold*", "b"], [".", ""]],
              [["it is ", ""], ["bold", "b"], [".", ""]], desktop=plain_now("it is *bold*."))
    yield fmt("p03 brackets around", "(*bold*)", [["(", ""], ["*bold*", "b"], [")", ""]],
              [["(", ""], ["bold", "b"], [")", ""]], desktop=plain_now("(*bold*)"))
    yield fmt("p04 quotation marks around", "\"*bold*\"", [["\"", ""], ["*bold*", "b"], ["\"", ""]],
              [["\"", ""], ["bold", "b"], ["\"", ""]], desktop=plain_now("\"*bold*\""))
    yield fmt("p05 guillemets around", "\u00ab*\u0436\u0438\u0440\u043d\u044b\u0439*\u00bb!",
              [["\u00ab", ""], ["*\u0436\u0438\u0440\u043d\u044b\u0439*", "b"], ["\u00bb!", ""]],
              [["\u00ab", ""], ["\u0436\u0438\u0440\u043d\u044b\u0439", "b"], ["\u00bb!", ""]],
              desktop=plain_now("\u00ab*\u0436\u0438\u0440\u043d\u044b\u0439*\u00bb!"))
    yield fmt("p06 apostrophes around, a question mark after", "'_a_'?", [["'", ""], ["_a_", "u"], ["'?", ""]],
              [["'", ""], ["a", "u"], ["'?", ""]], desktop=plain_now("'_a_'?"))
    yield fmt("p07 an Arabic comma and a Chinese full stop", "*\u0623*\u060c ~\u4e2d~\u3002",
              [["*\u0623*", "b"], ["\u060c ", ""], ["~\u4e2d~", "s"], ["\u3002", ""]],
              [["\u0623", "b"], ["\u060c ", ""], ["\u4e2d", "s"], ["\u3002", ""]],
              desktop=plain_now("*\u0623*\u060c ~\u4e2d~\u3002"))
    yield fmt("p08 code and a block before a sign", "run `make`, then ```x```.",
              [["run ", ""], ["`make`", "c"], [", then ", ""], ["```x```", "c"], [".", ""]],
              [["run ", ""], ["make", "c"], [", then ", ""], ["x", "c"], [".", ""]],
              desktop=plain_now("run `make`, then ```x```."))
    yield fmt("p09 a doubled mark in brackets", "(**a**)", [["(", ""], ["**a**", "b"], [")", ""]],
              [["(", ""], ["a", "b"], [")", ""]], desktop=plain_now("(**a**)"))
    yield fmt("p11 an emoji after", "*thanks*\U0001F64F", [["*thanks*", "b"], ["\U0001F64F", ""]],
              [["thanks", "b"], ["\U0001F64F", ""]], desktop=plain_now("*thanks*\U0001F64F"))
    yield fmt("p12 an emoji with a skin tone after", "*great*\U0001F44D\U0001F3FD", [["*great*", "b"],
                                                                                   ["\U0001F44D\U0001F3FD", ""]],
              [["great", "b"], ["\U0001F44D\U0001F3FD", ""]], desktop=plain_now("*great*\U0001F44D\U0001F3FD"))
    yield fmt("p13 a flag after", "_Turkiye_\U0001F1F9\U0001F1F7", [["_Turkiye_", "u"], ["\U0001F1F9\U0001F1F7", ""]],
              [["Turkiye", "u"], ["\U0001F1F9\U0001F1F7", ""]], desktop=plain_now("_Turkiye_\U0001F1F9\U0001F1F7"))
    yield fmt("p14 a keycap after", "~one~1\ufe0f\u20e3 ~two~2", [["~one~", "s"], ["1\ufe0f\u20e3 ~two~2", ""]],
              [["one", "s"], ["1\ufe0f\u20e3 ~two~2", ""]], desktop=plain_now("~one~1\ufe0f\u20e3 ~two~2"))
    yield fmt("p15 a heart and a ZWJ family after", "*a*\u2764\ufe0f *b*\U0001F468\u200d\U0001F469\u200d\U0001F467",
              [["*a*", "b"], ["\u2764\ufe0f ", ""], ["*b*", "b"], ["\U0001F468\u200d\U0001F469\u200d\U0001F467", ""]],
              [["a", "b"], ["\u2764\ufe0f ", ""], ["b", "b"], ["\U0001F468\u200d\U0001F469\u200d\U0001F467", ""]],
              desktop=plain_now("*a*\u2764\ufe0f *b*\U0001F468\u200d\U0001F469\u200d\U0001F467"))
    yield fmt("p10 a span ends where the words go on", "*a*.b", [["*a*", "b"], [".b", ""]], [["a", "b"], [".b", ""]],
              desktop=plain_now("*a*.b"))

    # 5. Spans in spans.
    yield fmt("s01 italic in bold", "*a /b/ c*", [["*a ", "b"], ["/b/", "bi"], [" c*", "b"]],
              [["a ", "b"], ["b", "bi"], [" c", "b"]])
    yield fmt("s02 bold in italic", "/a *b* c/", [["/a ", "i"], ["*b*", "bi"], [" c/", "i"]],
              [["a ", "i"], ["b", "bi"], [" c", "i"]])
    yield fmt("s03 single in double", "**bold *and* more**", [["**bold *and* more**", "b"]],
              [["bold and more", "b"]])
    yield fmt("s04 underline in strike", "~~a _b_ c~~", [["~~a ", "s"], ["_b_", "us"], [" c~~", "s"]],
              [["a ", "s"], ["b", "us"], [" c", "s"]])
    yield fmt("s05 marks next to marks: the outer one", "*/a/*", [["*/a/*", "b"]], [["/a/", "b"]])
    yield fmt("s06 marks next to marks: the outer one again", "/*a*/", [["/*a*/", "i"]], [["*a*", "i"]])
    yield fmt("s07 marks next to marks: underline outside", "_*a*_", [["_*a*_", "u"]], [["*a*", "u"]])
    yield fmt("s08 crossing: the first found", "*a _b* c_", [["*a _b*", "b"], [" c_", ""]],
              [["a _b", "b"], [" c_", ""]])
    yield fmt("s09 crossing, the other order", "_a *b_ c*", [["_a ", ""], ["*b_ c*", "b"]],
              [["_a ", ""], ["b_ c", "b"]])

    # 6. Code.
    yield fmt("c01 marks in code stay", "`a *b* c`", [["`a *b* c`", "c"]], [["a *b* c", "c"]],
              desktop={"keep": [["`a ", "c"], ["*b*", "bc"], [" c`", "c"]],
                       "hide": [["a ", "c"], ["b", "bc"], [" c", "c"]]})
    yield fmt("c02 doubled marks in code stay", "`a **b** c`", [["`a **b** c`", "c"]], [["a **b** c", "c"]],
              desktop={"keep": [["`a ", "c"], ["**b**", "bc"], [" c`", "c"]],
                       "hide": [["a ", "c"], ["b", "bc"], [" c", "c"]]})
    yield fmt("c03 code in bold", "*run `make` now*", [["*run ", "b"], ["`make`", "bc"], [" now*", "b"]],
              [["run ", "b"], ["make", "bc"], [" now", "b"]])
    yield fmt("c04 code in a double span", "**run `make` now**", [["**run ", "b"], ["`make`", "bc"], [" now**", "b"]],
              [["run ", "b"], ["make", "bc"], [" now", "b"]],
              desktop={"keep": [["**run ", ""], ["`make`", "c"], [" now**", ""]],
                       "hide": [["**run ", ""], ["make", "c"], [" now**", ""]]})
    yield fmt("c05 two code spans", "`a` and `b`", [["`a`", "c"], [" and ", ""], ["`b`", "c"]],
              [["a", "c"], [" and ", ""], ["b", "c"]])
    yield fmt("c06 a block on lines of its own", "```\nint a = 1;\nint b = 2;\n```",
              [["```\nint a = 1;\nint b = 2;\n```", "c"]], [["int a = 1;\nint b = 2;", "c"]],
              desktop={"keep": [["```\nint a = 1;\nint b = 2;\n```", "c"]],
                       "hide": [["\nint a = 1;\nint b = 2;\n", "c"]]})
    yield fmt("c07 marks in a block stay", "```\nx = *p * 2\n_y_ = z\n```",
              [["```\nx = *p * 2\n_y_ = z\n```", "c"]], [["x = *p * 2\n_y_ = z", "c"]],
              desktop={"keep": [["```\nx = *p * 2\n", "c"], ["_y_", "uc"], [" = z\n```", "c"]],
                       "hide": [["\nx = *p * 2\n", "c"], ["y", "uc"], [" = z\n", "c"]]})
    yield fmt("c08 a block holding a line that starts with >", "```\n> a\n```", [["```\n> a\n```", "c"]],
              [["> a", "c"]], off=[["```\n", ""], ["> a", "Q"], ["\n```", ""]],
              desktop={"keep": [["```\n", ""], ["> a", "Q"], ["\n```", ""]],
                       "hide": [["```\n", ""], ["> a", "Q"], ["\n```", ""]]})
    yield fmt("c09 a block holding code", "``` a `b` c ```", [["``` a `b` c ```", "c"]], [[" a `b` c ", "c"]],
              desktop={"keep": [["``` a ", ""], ["`b`", "c"], [" c ```", ""]],
                       "hide": [["``` a ", ""], ["b", "c"], [" c ```", ""]]})
    yield fmt("c10 a block with words around", "see ```x``` here", [["see ", ""], ["```x```", "c"], [" here", ""]],
              [["see ", ""], ["x", "c"], [" here", ""]])
    yield fmt("c11 a block of line breaks only", "```\n\n```", [["```\n\n```", "c"]], [["\n\n", "c"]])

    # 7. Links (docs/LINKS.md section 16 finds them; a mark is never inside one).
    yield fmt("l01 a bold link", "*" + PAGE + "*", [["*", "b"], [PAGE, "bL"], ["*", "b"]], [[PAGE, "bL"]],
              desktop={"keep": [["*", ""], [PAGE, "L"], ["*", ""]], "hide": [["*", ""], [PAGE, "L"], ["*", ""]]})
    yield fmt("l02 a link in bold words", "see *the page " + PAGE + " now*",
              [["see ", ""], ["*the page ", "b"], [PAGE, "bL"], [" now*", "b"]],
              [["see ", ""], ["the page ", "b"], [PAGE, "bL"], [" now", "b"]],
              desktop={"keep": [["see *the page ", ""], [PAGE, "L"], [" now*", ""]],
                       "hide": [["see *the page ", ""], [PAGE, "L"], [" now*", ""]]})
    yield fmt("l03 a link in code", "`" + PAGE + "`", [["`", "c"], [PAGE, "cL"], ["`", "c"]], [[PAGE, "cL"]],
              desktop={"keep": [["`", ""], [PAGE, "L"], ["`", ""]], "hide": [["`", ""], [PAGE, "L"], ["`", ""]]})
    yield fmt("l04 a link in a double span", "**" + PAGE + "**", [["**", "b"], [PAGE, "bL"], ["**", "b"]],
              [[PAGE, "bL"]],
              desktop={"keep": [["**", ""], [PAGE, "L"], ["**", ""]], "hide": [["**", ""], [PAGE, "L"], ["**", ""]]})
    yield fmt("l05 www. in bold", "*www.example.com*", [["*", "b"], ["www.example.com", "bL"], ["*", "b"]],
              [["www.example.com", "bL"]],
              desktop={"keep": [["*", ""], ["www.example.com", "L"], ["*", ""]],
                       "hide": [["*", ""], ["www.example.com", "L"], ["*", ""]]})
    yield fmt("l06 marks inside a link are the link's", "https://example.com/a_b_c and _x_",
              [["https://example.com/a_b_c", "L"], [" and ", ""], ["_x_", "u"]],
              [["https://example.com/a_b_c", "L"], [" and ", ""], ["x", "u"]])
    yield fmt("l07 an underscore glues the address: no link", "_" + PAGE + "_", [["_" + PAGE + "_", "u"]],
              [[PAGE, "u"]])
    yield fmt("l08 a link takes a tilde in", "~" + PAGE + "~", [["~", ""], [PAGE + "~", "L"]],
              [["~", ""], [PAGE + "~", "L"]])
    yield fmt("l09 a link takes a slash in", "/https://example.com/", [["/", ""], ["https://example.com/", "L"]],
              [["/", ""], ["https://example.com/", "L"]])
    yield fmt("l10 a star after a link", PAGE + "* *b*", [[PAGE, "L"], ["* ", ""], ["*b*", "b"]],
              [[PAGE, "L"], ["* ", ""], ["b", "b"]])

    # 8. Mentions (NAMES.md section 4 finds them; a mark is never inside one).
    text = "*@Amina*"
    yield fmt("t01 a bold mention", text, [["*", "b"], ["@Amina", "bM"], ["*", "b"]], [["@Amina", "bM"]],
              mentions=[at(text, "@Amina")])
    text = "hi @Amina *now*"
    yield fmt("t02 a mention and bold", text, [["hi ", ""], ["@Amina", "M"], [" ", ""], ["*now*", "b"]],
              [["hi ", ""], ["@Amina", "M"], [" ", ""], ["now", "b"]], mentions=[at(text, "@Amina")])
    text = "_hi @ali_b_"
    yield fmt("t03 a mark inside a mention is the mention's", text, [["_hi ", "u"], ["@ali_b", "uM"], ["_", "u"]],
              [["hi ", "u"], ["@ali_b", "uM"]], mentions=[at(text, "@ali_b")],
              desktop={"keep": [["_hi ", ""], ["@ali_b", "M"], ["_", ""]],
                       "hide": [["_hi ", ""], ["@ali_b", "M"], ["_", ""]]})
    text = "*@Amina @Bilal*"
    yield fmt("t04 two mentions in one span", text, [["*", "b"], ["@Amina", "bM"], [" ", "b"], ["@Bilal", "bM"],
                                                     ["*", "b"]],
              [["@Amina", "bM"], [" ", "b"], ["@Bilal", "bM"]], mentions=[at(text, "@Amina"), at(text, "@Bilal")])

    # 9. Quote lines (section 3.8), under every choice.
    yield fmt("q01 a quote line", "> a quote", [["> a quote", "Q"]], [["> a quote", "Q"]], off=[["> a quote", "Q"]])
    yield fmt("q02 between other lines", "first\n> quoted\nlast", [["first\n", ""], ["> quoted", "Q"], ["\nlast", ""]],
              [["first\n", ""], ["> quoted", "Q"], ["\nlast", ""]],
              off=[["first\n", ""], ["> quoted", "Q"], ["\nlast", ""]])
    yield fmt("q03 two in a row", "> a\n> b", [["> a", "Q"], ["\n", ""], ["> b", "Q"]],
              [["> a", "Q"], ["\n", ""], ["> b", "Q"]], off=[["> a", "Q"], ["\n", ""], ["> b", "Q"]])
    yield fmt("q04 the full-width sign", "\uff1e a", [["\uff1e a", "Q"]], [["\uff1e a", "Q"]],
              off=[["\uff1e a", "Q"]])
    yield fmt("q05 the sign alone", ">", [[">", "Q"]], [[">", "Q"]], off=[[">", "Q"]])
    yield fmt("q06 no space after the sign", ">a", [[">a", "Q"]], [[">a", "Q"]], off=[[">a", "Q"]])
    yield fmt("q07 a space before the sign", " > a", [[" > a", ""]], [[" > a", ""]])
    yield fmt("q08 the sign inside a line", "a > b\n2>1", [["a > b\n2>1", ""]], [["a > b\n2>1", ""]])
    yield fmt("q09 marks in a quote line", "> *bold* and _more_.", [["> ", "Q"], ["*bold*", "bQ"], [" and ", "Q"],
                                                                     ["_more_", "uQ"], [".", "Q"]],
              [["> ", "Q"], ["bold", "bQ"], [" and ", "Q"], ["more", "uQ"], [".", "Q"]],
              off=[["> *bold* and _more_.", "Q"]], desktop={"keep": [["> ", "Q"], ["*bold*", "bQ"], [" and _more_.", "Q"]],
                                                            "hide": [["> ", "Q"], ["bold", "bQ"], [" and _more_.", "Q"]]})
    yield fmt("q10 a link in a quote line", "> see " + PAGE, [["> see ", "Q"], [PAGE, "LQ"]],
              [["> see ", "Q"], [PAGE, "LQ"]], off=[["> see ", "Q"], [PAGE, "LQ"]])
    yield fmt("q11 code on a quote line", "> ```x```", [["> ", "Q"], ["```x```", "cQ"]], [["> ", "Q"], ["x", "cQ"]],
              off=[["> ```x```", "Q"]])
    yield fmt("q12 a block from a quote line on", "> ```a\n> b```", [["> ", "Q"], ["```a", "cQ"], ["\n> b```", "c"]],
              [["> ", "Q"], ["a", "cQ"], ["\n> b", "c"]], off=[["> ```a", "Q"], ["\n", ""], ["> b```", "Q"]],
              desktop={"keep": [["> ```a", "Q"], ["\n", ""], ["> b```", "Q"]],
                       "hide": [["> ```a", "Q"], ["\n", ""], ["> b```", "Q"]]})


def limit_cases():
    yield {"name": "x01 at the limit", "unit": "*a* ", "times": WORDS_MAX // 4, "formatted": True}
    yield {"name": "x02 one unit over the limit", "unit": "*a* ", "times": WORDS_MAX // 4 + 1, "formatted": False}
    yield {"name": "x03 signs the desktop escapes count once", "unit": "*<* ", "times": 3000, "formatted": True,
           "desktop": False}
    yield {"name": "x04 a block at its limit", "unit": "x", "times": BLOCK_MAX, "fenced": True, "formatted": True}
    yield {"name": "x05 a block over its limit", "unit": "x", "times": BLOCK_MAX + 1, "fenced": True,
           "formatted": False}


def limit_text(case):
    text = case["unit"] * case["times"]
    return "```" + text + "```" if case.get("fenced") else text


def name_cases():
    for colored in (True, False):
        for chat, author, place in (("group", "member", "author"), ("group", "member", "quote"),
                                    ("group", "you", "quote"), ("group", "nobody", "author"),
                                    ("group", "nobody", "quote"), ("private", "member", "quote"),
                                    ("private", "you", "quote")):
            case = {"name": "%s %s, %s, %s" % ("on" if colored else "off", chat, author, place), "chat": chat,
                    "coloredNames": colored, "author": author, "place": place}
            if colored:
                case["ink"] = "meta" if author == "nobody" else "tone"
            else:
                case["ink"] = "meta" if author == "nobody" else "ink" if chat == "group" else "tone"
                if chat == "group" and author != "nobody":
                    # The desktop draws every name in its tone whatever the switch says (section 9).
                    case["desktop"] = "tone"
            yield case


# ---------------------------------------------------------------------------------------------------------------
# The vectors.


def plain(text, mentions):
    return compact(runs(text, mentions, "off"))


def build():
    wrong = []
    names = set()
    cases = []
    for case in format_cases():
        if case["name"] in names:
            wrong.append("%s is there twice" % case["name"])
        names.add(case["name"])
        text = case["text"]
        mentions = [tuple(span) for span in case.get("mentions", [])]
        out = {"name": case["name"], "text": text}
        if mentions:
            out["mentions"] = case["mentions"]
        out["links"] = [[to_units(text, start), to_units(text, end), href] for start, end, href in link_spans(text)]
        drawn = {mode: runs(text, mentions, mode) for mode in MODES}
        for mode in [mode for mode in MODES if mode in case["expect"]]:
            if compact(drawn[mode]) != case["expect"][mode]:
                wrong.append("%s, %s: the reference says %s" % (case["name"], mode,
                                                               json.dumps(compact(drawn[mode]), ensure_ascii=False)))
        # Off draws the words as they are, with their links, mentions and quote lines.
        if "".join(run["text"] for run in drawn["off"]) != text or any(run["styles"] for run in drawn["off"]) \
                or "off" not in case["expect"] and any(run.get("quote") for run in drawn["off"]):
            wrong.append("%s, off: the reference formats it" % case["name"])
        out.update({mode: drawn[mode] for mode in MODES})
        if case["name"] in DESKTOP:
            now = DESKTOP[case["name"]]
            if all(now[mode] == case["expect"].get(mode, compact(drawn["off"])) for mode in now):
                wrong.append("%s: the desktop does not differ" % case["name"])
            out["desktop"] = {mode: [{"text": t, "flags": f} for t, f in now[mode]] for mode in now}
        cases.append(out)
    limits = []
    for case in limit_cases():
        text = limit_text(case)
        formatted = any(run["styles"] for run in runs(text, [], "hide"))
        if formatted != case["formatted"]:
            wrong.append("%s: the reference says %s" % (case["name"], formatted))
        if case.get("desktop") == case["formatted"]:
            wrong.append("%s: the desktop does not differ" % case["name"])
        limits.append(case)
    names_out = []
    for case in name_cases():
        if name_ink(case) != case["ink"] or case["ink"] not in INKS:
            wrong.append("%s: the reference says %s" % (case["name"], name_ink(case)))
        names_out.append(case)
    if wrong:
        return None, wrong
    text = json.dumps({"rule": RULE, "parity": PARITY_ROW, "modes": list(MODES), "styles": list(STYLES), "inks": list(INKS),
                       "marks": [{"sign": sign, "style": style} for sign, style in MARKS],
                       "whiteSpace": ["%04X" % ord(c) for c in sorted(WHITE_SPACE)],
                       "before": {"categories": list(OPENING_CATEGORIES), "also": sorted(OPENING_QUOTES)},
                       "after": {"categories": ["Pc", "Pd", "Ps", "Pe", "Pi", "Pf", "Po"], "but": sorted(SIGNS),
                                 "emoji": [["%04X" % first, "%04X" % last] for first, last in EMOJI_RANGES],
                                 "keycapBases": sorted(KEYCAP_BASES)},
                       "quoteSigns": sorted(QUOTE_SIGNS),
                       "blockMax": BLOCK_MAX, "wordsMax": WORDS_MAX,
                       "cases": {"format": cases, "limits": limits, "names": names_out}},
                      ensure_ascii=False, indent=1) + "\n"
    return text, [len(cases), len(limits), len(names_out)]


def main(argv):
    if len(argv) == 4 and argv[1] == "--show":
        if argv[2] not in MODES:
            print("MODE is one of %s" % ", ".join(MODES), file=sys.stderr)
            return 2
        print(json.dumps(compact(runs(argv[3], [], argv[2])), ensure_ascii=False))
        return 0
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("format_vectors.json"))]
    text, counts = build()
    if text is None:
        print("\n".join(counts), file=sys.stderr)
        return 1
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != text:
                    print("%s is not what build_format_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(text)
    print("%d format, %d limits, %d names cases" % tuple(counts))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
