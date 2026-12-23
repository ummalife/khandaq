#!/usr/bin/env python3
"""The shared test vectors of forwards (inbox #113): the line a forward writes over the words of a text, and how a chat
shows a text that has such lines, Saved Messages above all. The rules of design/DESIGN.md ("Replies, forwards,
reactions" and "Forward") as a reference implementation, the cases, and forward_vectors.json, which the tests of the
clients read.

    python3 -I build_forward_vectors.py [--check] [FILE]     FILE: forward_vectors.json next to this script

A text travels, and is kept, with its header lines in front: the "mark" and a name, as Android writes it ("Amina", or
"Amina", the "dot" and the group), or the mark and "Forwarded from Amina" in the language of the writer, as iOS and the
desktop write it. "from" are the words before a name in those languages and "nobody" the words of a line that names
nobody, as "(null)" and "null" in any case do; before the dot too, for a line that names nobody but has the group
("Forwarded · Lessons"). A line is a header when it starts with the mark (after spaces or tabs),
ends with a line break, is no longer than "headerMaxChars" and says something once trimmed of spaces and control
characters (those up to U+0020 alone, as the words after "from" are); at most "maxHeaders" lines are read so, and a
text is a forward only when words follow them. The name of a line is cleaned as a name (docs/NAMES.md 5.2), the label
of a key ("Member #A1B2C3") is kept as it is, the group is cleaned as a text that is shown. A word of "unknownWords"
names nobody, as "nobody" does, before the name is cleaned and after; a word of "selfWords", as it looks
(docs/NAMES.md 5.5), is what an older client wrote for whoever wrote the message.

"reads" are texts as a chat shows them: "in" Saved Messages, a chat with a "person" or a "group", by an "author" ("me"
for ours; every row of Saved Messages is ours), who calls themselves "name", "confirmed" or not (in a group, an author
whose authorship nobody confirmed is not). What the chat shows: the "side" of the message ("start" for theirs, "end"
for ours), the "line" over its words, and the "words". The line "shows" what a header "said" ("name", "" for nobody,
and the "group" when it has one), as it says it whoever's message it is, the "author" of the message by the name they
gave themselves ("name") when they are confirmed or, when that is none, the "label" of their key as a "contact" or a
"member", or "you", our word for whoever uses the device, which is shown and never written; null for no line.

"writes" are forwards of a row: "from" the chat it is in ("person", "group" or "saved", with the title of the "group"),
by its "author", who calls themselves "name" and whom this device calls "alias", "confirmed" or not, with its "text";
forwarded "to" people or to Saved Messages. What "goes": the "header", null for none, or whom it names ("name", "" for
nobody, with the "group" of a row of a group in Saved Messages), or the "label" of the key of the author as a
"contact" or a "member"; and the "words". A client writes the line in its own words, nobody with the group as its
word for nobody, the dot and the group; its test reads the line back with its own reader.

The words of a line travel, and the clients out there read them only in the "wireLanguages" (English, Russian, Arabic,
Chinese): a writer whose interface language is another one writes the words of English (docs/APP-LANGUAGES.md,
decision 5), and shows its own on its screen. A write with a "language" is made by a writer in that language: its line
is the one the writer makes in the language "wordsIn". A write without a language is made in any of the four.

The line of a forwarded file (docs/DESIGN-forward-multi.md 5.1, inbox #171, 15.12.2026): a file, a photo, a video, a
voice note, a circle or an album that goes to people carries "Forwarded from" and the name, as a text right after it:
the header a forward of a text of that row writes, then the caption of a picture or an album, or the header alone.
"tags" are 32-byte ids ("hex") and what each "reads": the "kind" ("forward" for the forward tag "KQF" version 1 with
its forward id never all zero and an index 00 for the file or FF for its line, "album" or "circle" for their tags,
"none" for an ordinary id), the "forwardId" and the "index" of a forward tag, and whether an album or a circle says it
is "forwarded" (flags bit 1 of an album tag, flags bit 0 of a circle tag, whose bytes 12 to 19 are its forward id).
"lines" are forwards of a file: its row as "writes" has one ("from", "author", "name", "alias", "confirmed", "group",
"to"), the "line" it has (the text of the line that came with it or that this device sent with it, null for none) and
its "caption"; what "goes" is the "header" and the "words" (the caption, "" for none). "files" are chats ("person" or
"group") with their "rows" in order (each a "row", a "kind", its "author", "ms", the "id" it travels with or null, the
"text" of a text, "private" for a private message of a group and "place" for a place): which text is the "lineOf"
each file (null for
none: to a person the text whose id is the forward tag of its line, in a group the first text of the file's author,
not private and not a place, dated 0 to 5 s after it that opens with header lines, only when the file says a line
follows), and what each file
"shows": the "side", the "line" as "reads" has it, and the "caption" under a photo, a video or an album (null for
the others).

"relayed" are chats of a group, as "files" has them, whose rows came by its history (GRP-29,
DESIGN-ngc-signed-history-sync.md section 13, rule 6, 23.12.2026): a row says whether its author is "confirmed"
and "via" the member that relayed it (null: kept without that member, as rows stored before it was kept are). The
line of a file is a text of its author only as an album groups them: both of that author for certain, whoever
relayed them, or both naming nobody and claiming that author through one member, or both kept without that member,
as before; a row that names its author and one that names nobody never are one.

The notifications of a forwarded file (docs/DESIGN-forward-multi.md 5.1, Notifications): a file that says a line follows
(the forward tag of a file, a circle forwarded; an album folds its line as its caption) and its line, joined by the
rule of "files", alert once: the first of the two to come alerts and the other alerts nobody, for "forgetMs" after the
last of the two came. "alerts" are chats whose "rows" come in order, as "files" has them: which rows alert ("alerts",
true or false), and what each row that alerts nobody folds into the notification of its file on Android ("folds"): the
row of the other of its pair ("with"), the "line" over the file as "files" shows it and the "words" after the header
of the line, a picture's caption ("" for none).

The unread count (docs/DESIGN-forward-multi.md 5.1, Unread): a file and its line count as one unread message, as an
album with its caption does. "unread" are chats whose rows are unread but those marked "read", and how many of them
count ("counts"): every unread row, but a line whose file is unread too, joined by the rule of "files".

The wake of a forwarded file (docs/DESIGN-forward-multi.md 5.1, Wakes): its line wakes nobody, and the wake of the file
carries whom the line names and its words (`fn`, `fc`). Their vectors are the push previews' own, in
docs/PUSH_PREVIEWS.md, "Test vectors": what the phones show and how a preview over 900 bytes is cut.

"glue" is what a client does round the functions, in words, with the tests that hold each client to it: none in a
client that has no port of the rule yet. What a case comes to is written by hand and must be what the reference says,
and a test that is named must be in a file of its client.
"""
import json
import re
import sys
from pathlib import Path
from xml.etree import ElementTree

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "names"))
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "replies"))
import build_reply_vectors as replies  # noqa: E402
import name_vectors_check as rules  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
ANDROID_TESTS = "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
TEST_FILES = {
    "android": [ANDROID_TESTS + "ForwardVectorsTest.java", ANDROID_TESTS + "ForwardOriginTest.java",
                ANDROID_TESTS + "ForwardLineVectorsTest.java", ANDROID_TESTS + "ForwardLineUiTest.java",
                ANDROID_TESTS + "AirForwardSendTest.java", ANDROID_TESTS + "ForwardLineAlertsTest.java",
                ANDROID_TESTS + "WireWordsTest.java"],
    "desktop": ["khandaq-desktop/test/model/airforward_test.cpp", "khandaq-desktop/test/widget/chatreplycaption_test.cpp",
                "khandaq-desktop/test/model/airforwardtargets_test.cpp", "khandaq-desktop/test/widget/notesform_test.cpp"],
    "ios": ["khandaq-ios/AntidoteTests/ForwardVectorsTests.swift", "khandaq-ios/AntidoteTests/ForwardPickerTests.swift",
            "khandaq-ios/AntidoteTests/AirConversationModelTests.swift"],
}

MARK = "↪ "
DOT = " · "
HEADER_MAX_CHARS = 512
MAX_HEADERS = 3
# "Forwarded from " as the clients write it before a name: English, Russian, Arabic, Chinese. Both Arabic forms stay:
# iOS writes the first (Localizable.strings), the desktop the second (translations/ar.ts), and the rows of either
# are kept for good. The desktop also puts a space after the Chinese words.
FROM = ["Forwarded from ", "Переслано от ", "معاد توجيهها من ", "أُعيد توجيهها من ", "转发自"]
# A line that names nobody, in the same languages, the two Arabic forms for the same reason.
NOBODY = ["Forwarded", "Переслано", "معاد توجيهها", "أُعيد توجيهها", "已转发"]
# The languages whose words of a line every client reads; a writer in any other writes those of English.
WIRE_LANGUAGES = replies.WIRE_LANGUAGES
# What an old iOS wrote for a name it did not have: "(null)", and "null" in any case.
NULL = "(null)"
# Spaces and control characters, which a header line is trimmed of (Java's String.trim).
TRIMMED = "".join(chr(code) for code in range(0x21))
LABEL = re.compile(r".+ #[0-9A-F]{6}")

KEYS = {"me": "11" * 32, "A": "A1" * 32, "B": "B2" * 32, "C": "C3" * 32}
SALAM = "Salam"
LESSON = "Is the lesson at nine?"


# ---- the reference ----

def blank(text):
    return not text.strip(TRIMMED)


def after_mark(text, at):
    """Where the words after the mark of a header line start, for the line at at; -1 for any other line."""
    i = at
    while i < len(text) and text[i] in " \t":
        i += 1
    return i + len(MARK) if text.startswith(MARK, i) else -1


def is_nobody(said):
    return not said or said in NOBODY or said == NULL or said.lower() == "null"


def name_in(label):
    """Whom a header line names: the person ("" for nobody) and the group, None for none."""
    said = label.replace(rules.FSI, "").replace(rules.PDI, "")
    for words in FROM:
        if (said + " ").startswith(words):
            said = said[len(words):].strip(TRIMMED) if len(said) > len(words) else ""
            break
    if is_nobody(said):
        return {"name": "", "group": None}
    dot = said.find(DOT)
    person = said if dot < 0 else said[:dot]
    if is_nobody(person):
        # Nobody, with the group: what a client writes for a member whose authorship nobody confirmed.
        person = ""
    person = rules.sanitize_display_text(person) if LABEL.fullmatch(person) else replies.clean(person)
    group = rules.sanitize_display_text(said[dot + len(DOT):]) if dot >= 0 else ""
    if is_nobody(person) or replies.is_unknown_word(person):
        # A word for nobody that spaces of another kind, or controls, kept from being one before it was cleaned.
        person = ""
    return {"name": person, "group": group or None}


def parse(text):
    """The forward a text is: the names of its header lines, the outer first, and the words after them; None for any
    other text, and for header lines that no words follow."""
    names = []
    at = 0
    while len(names) < MAX_HEADERS:
        start = after_mark(text, at)
        end = -1 if start < 0 else text.find("\n", start)
        label = "" if end < 0 or end - start > HEADER_MAX_CHARS else text[start:end].strip(TRIMMED)
        if not label:
            break
        names.append(name_in(label))
        at = end + 1
    if not names or blank(text[at:]):
        return None
    return {"names": names, "words": text[at:]}


def is_self(name):
    return bool(name) and not LABEL.fullmatch(name) and replies.is_self_word(name)


def show(case):
    """How a chat shows a text: the side, the line over its words and the words."""
    ours = case["author"] == "me"
    forward = parse(case["text"])
    if forward is None:
        return {"side": "end" if ours else "start", "line": None, "words": case["text"]}
    outer = forward["names"][0]
    if case["in"] == "saved":
        # Every row of Saved Messages is ours: one with a header is of whom it names, one that names us is ours.
        if is_self(outer["name"]):
            return {"side": "end", "line": None, "words": forward["words"]}
        return {"side": "start", "line": said(outer), "words": forward["words"]}
    if is_self(outer["name"]):
        # An older client wrote its word for whoever uses it over a message of its own: the author of this one, by
        # the name they gave themselves, or the label of their key when that is none.
        if ours:
            line = {"shows": "you"}
        elif case["confirmed"] and own_name(case["name"]):
            line = {"shows": "author", "name": own_name(case["name"])}
        else:
            line = {"shows": "author", "label": "member" if case["in"] == "group" else "contact"}
    else:
        line = said(outer)
    return {"side": "end" if ours else "start", "line": line, "words": forward["words"]}


def said(outer):
    line = {"shows": "said", "name": outer["name"]}
    if outer["group"]:
        line["group"] = outer["group"]
    return line


def own_name(name):
    """The name an author gave themselves, as a header writes it: a word for nobody, or for us, is no name."""
    cleaned = replies.clean(name)
    return "" if not cleaned or replies.is_unknown_word(cleaned) or replies.is_self_word(cleaned) else cleaned


def write(case):
    """What a forward of a row sends: None when it has no words; else the header and the words."""
    forward = parse(case["text"])
    words = forward["words"] if forward else case["text"]
    if blank(words):
        return None
    saved = case["to"] == "saved"
    group = case.get("group") if saved and case["from"] == "group" else None
    if case["author"] == "me":
        if forward and not is_self(forward["names"][0]["name"]):
            # A forward of ours: this device wrote its line by the key of the author, and it goes on as it is.
            outer = forward["names"][0]
            header = {"name": outer["name"]}
            if saved and outer["group"]:
                header["group"] = outer["group"]
            return {"header": header, "words": words}
        if saved:
            return {"header": None, "words": words}
        return {"header": {"name": own_name(case["name"])}, "words": words}
    if not case["confirmed"]:
        header = {"name": ""}
    elif own_name(case["name"]):
        header = {"name": own_name(case["name"])}
    else:
        header = {"label": "member" if case["from"] == "group" else "contact"}
    if group:
        header["group"] = group
    return {"header": header, "words": words}



# ---- the line of a forwarded file (docs/DESIGN-forward-multi.md 5.1, inbox #171) ----

FORWARD_MAGIC = bytes.fromhex("4B5146")
TAG_VERSION = 1
FILE_INDEX = 0x00
LINE_INDEX = 0xFF
ALBUM_MAGIC = bytes.fromhex("4B5141")
ALBUM_FORWARDED = 0x02
CIRCLE_MAGIC = bytes.fromhex("4B5156")
CIRCLE_FORWARDED = 0x01
CAPTION_MS = replies.CAPTION_MS
PICTURES = ("photo", "video", "album")


def forward_tag(forward_id, index, random18):
    """The 32-byte forward tag: "KQF", version 1, the forward id (8 bytes, never all zero), the index (00 for the file,
    FF for its line), flags 0, then 18 random bytes."""
    if len(forward_id) != 8 or not any(forward_id):
        raise ValueError("a forward id is 8 bytes, never all zero")
    if index not in (FILE_INDEX, LINE_INDEX) or len(random18) != 18:
        raise ValueError("an index of 00 or FF and 18 random bytes")
    return FORWARD_MAGIC + bytes([TAG_VERSION]) + bytes(forward_id) + bytes([index, 0]) + bytes(random18)


def read_tag(tag):
    """What a 32-byte id says of a forward."""
    none = {"kind": "none", "forwardId": None, "index": None, "forwarded": False}
    if len(tag) != 32:
        return none
    if tag[:4] == FORWARD_MAGIC + bytes([TAG_VERSION]):
        if not any(tag[4:12]) or tag[12] not in (FILE_INDEX, LINE_INDEX):
            return none
        return {"kind": "forward", "forwardId": tag[4:12].hex().upper(), "index": tag[12], "forwarded": True}
    if tag[:4] == ALBUM_MAGIC + bytes([TAG_VERSION]):
        index, count, videos = tag[12], tag[13], tag[14]
        if not any(tag[4:12]) or not 2 <= count <= 20 or videos > count or not (index < count or index == 0xFF):
            return none
        return {"kind": "album", "forwardId": None, "index": index, "forwarded": bool(tag[15] & ALBUM_FORWARDED)}
    if tag[:4] == CIRCLE_MAGIC + bytes([TAG_VERSION]):
        duration = int.from_bytes(tag[4:8], "big")
        side = int.from_bytes(tag[8:10], "big")
        if not 1000 <= duration <= 60000 or not 1 <= side <= 2160:
            return none
        forwarded = bool(tag[10] & CIRCLE_FORWARDED)
        return {"kind": "circle", "forwardId": tag[12:20].hex().upper() if forwarded else None, "index": None,
                "forwarded": forwarded}
    return none


def parse_line(text):
    """The line of a file: the names of its header lines and the words after them, which may be none; the last header
    line may end where the text does. None for a text that opens with no header line."""
    forward = parse(text)
    if forward is not None:
        return forward
    names = []
    at = 0
    while len(names) < MAX_HEADERS:
        start = after_mark(text, at)
        if start < 0:
            break
        end = text.find("\n", start)
        end = len(text) if end < 0 else end
        label = "" if end - start > HEADER_MAX_CHARS else text[start:end].strip(TRIMMED)
        if not label:
            break
        names.append(name_in(label))
        at = min(end + 1, len(text))
    if not names or not blank(text[at:]):
        return None
    return {"names": names, "words": ""}


def write_line(case):
    """What the line of a forwarded file says: the header a forward of a text of its row writes, its words the caption
    of a picture or an album ("" for none)."""
    caption = case["caption"] if case["kind"] in PICTURES else ""
    forward = parse_line(case["line"]) if case["line"] else None
    words = caption if caption and not blank(caption) else ""
    text = case["line"] if forward else ""
    head = write(dict(case, text=(text if text.endswith("\n") or not text else text + "\n") + (words or SALAM)))
    return {"header": head["header"], "words": words}


def whose(row):
    """The author of a row of a group as the line of a file is looked for: the author, whether they are confirmed,
    and the member that relayed a row that names nobody (None for one whose author is certain, and for one kept
    without that member), as an album groups its items (tools/replies, "relayed")."""
    confirmed = row.get("confirmed", True)
    return row["author"], confirmed, None if confirmed else row.get("via")


def line_of(rows, at, where):
    """The row of the text that is the line of the file rows[at], or None."""
    file = rows[at]
    tag = read_tag(bytes.fromhex(file["id"])) if file.get("id") else read_tag(b"")
    if not tag["forwarded"]:
        return None
    if where == "person":
        for row in rows:
            if row["kind"] == "text" and row["author"] == file["author"] and row.get("id"):
                said = read_tag(bytes.fromhex(row["id"]))
                if said["kind"] == "forward" and said["index"] == LINE_INDEX and said["forwardId"] == tag["forwardId"]:
                    return row["row"]
        return None
    for row in rows[at + 1:]:
        if row["kind"] != "text" or whose(row) != whose(file) or row.get("private") or row.get("place"):
            continue
        if not 0 <= row["ms"] - file["ms"] <= CAPTION_MS:
            return None
        return row["row"] if parse_line(row["text"]) is not None else None
    return None


def show_file(rows, at, where):
    """What the file rows[at] shows: its side, the line over it and the caption under a picture or an album."""
    file = rows[at]
    side = "end" if file["author"] == "me" else "start"
    line_row = line_of(rows, at, where)
    if line_row is None:
        return {"side": side, "line": None, "caption": None}
    text = next(row["text"] for row in rows if row["row"] == line_row)
    forward = parse_line(text)
    caption = forward["words"] if file["kind"] in PICTURES and not blank(forward["words"]) else None
    return {"side": side, "line": said(forward["names"][0]), "caption": caption}

# ---- the cases ----

def read(what, where, author, text, side, line, words, name="", confirmed=True):
    return {"what": what, "in": where, "author": author, "name": name, "confirmed": confirmed, "text": text,
            "side": side, "line": line, "words": words}


def line_said(name, group=None):
    line = {"shows": "said", "name": name}
    if group:
        line["group"] = group
    return line


def reads():
    hi = "\n" + SALAM
    yield read("A row of Saved Messages without a header is ours.", "saved", "me", SALAM, "end", None, SALAM)
    yield read("A row of Saved Messages with a header is of whom it names, as iOS and the desktop write the line.",
               "saved", "me", MARK + "Forwarded from Amina" + hi, "start", line_said("Amina"), SALAM)
    yield read("And as Android writes it, with the group.", "saved", "me", MARK + "Amina" + DOT + "Lessons" + hi,
               "start", line_said("Amina", "Lessons"), SALAM)
    for language in ("Переслано от Амина", "معاد توجيهها من أمينة", "أُعيد توجيهها من أمينة", "转发自阿米娜"):
        yield read("In another language.", "saved", "me", MARK + language + hi, "start",
                   line_said(name_in(language)["name"]), SALAM)
    for nobody in NOBODY + ["Forwarded from (null)", "Unknown", "Неизвестно" + DOT + "Уроки"]:
        yield read("A header that names nobody: still theirs, \"Forwarded\" over it.", "saved", "me",
                   MARK + nobody + hi, "start", said(name_in(nobody)), SALAM)
    for nobody in NOBODY + [NULL, "null"]:
        yield read("Nobody with the group, as a client writes a member whose authorship nobody confirmed.", "saved",
                   "me", MARK + nobody + DOT + "Уроки" + hi, "start", line_said("", "Уроки"), SALAM)
    for word in replies.SELF_WORDS + ["Forwarded from Вы", "Forwarded from You"] + replies.LIKE_SELF_WORDS:
        yield read("A header that an older client wrote over a message of its own: ours, and no line.", "saved", "me",
                   MARK + word + hi, "end", None, SALAM)
    yield read("Three headers: the outer one names whose it is.", "saved", "me",
               MARK + "Amina\n" + MARK + "Bilal\n" + MARK + "Omar" + hi, "start", line_said("Amina"), SALAM)
    yield read("A fourth header line is words.", "saved", "me",
               MARK + "Amina\n" + MARK + "Bilal\n" + MARK + "Omar\n" + MARK + "Musa" + hi, "start",
               line_said("Amina"), MARK + "Musa" + hi)
    yield read("Spaces before the mark, and a line break of two characters.", "saved", "me",
               "  " + MARK + "Amina\r\n" + SALAM, "start", line_said("Amina"), SALAM)
    yield read("The label of a key stays as it is.", "saved", "me", MARK + "Forwarded from Member #A1B2C3" + hi,
               "start", line_said("Member #A1B2C3"), SALAM)
    for spaced, name in ((MARK + "Forwarded from \u00a0Amina\u3000", line_said("Amina")),
                         (MARK + "\u3000Amina\u00a0" + DOT + "\u00a0Lessons\u3000", line_said("Amina", "Lessons")),
                         (MARK + "Forwarded from \u00a0Member #A1B2C3", line_said("Member #A1B2C3")),
                         # A space of another kind after the label makes it a name, cleaned as one.
                         (MARK + "Forwarded from Member #A1B2C3\u00a0", line_said("Member A1B2C3")),
                         # Nobody before the group: a space of another kind alone is no name.
                         (MARK + "Forwarded from \u00a0" + DOT + "Lessons", line_said("", "Lessons")),
                         (MARK + "Forwarded from \u00a0(null)", line_said("")),
                         (MARK + "\u3000Forwarded\u00a0" + DOT + "Lessons", line_said("", "Lessons")),
                         (MARK + "\u3000", line_said(""))):
        yield read("A line is trimmed of spaces and control characters alone; spaces of another kind round a name go "
                   "as the name is cleaned, and a word for nobody among them still names nobody.", "saved", "me",
                   spaced + hi, "start", name, SALAM)
    for text in (MARK + "Amina", MARK + "Amina\n  ", MARK + "\n" + SALAM, MARK + "x" * (HEADER_MAX_CHARS + 1) + hi,
                 SALAM + "\n" + MARK + "Amina"):
        yield read("No forward: a header with no words after it, no name in it, a line too long to be one, a mark "
                   "that does not open the text.", "saved", "me", text, "end", None, text)
    yield read("Our own text that starts with a header is shown as one, as anybody's would be.", "saved", "me",
               MARK + "Forwarded from Omar" + hi, "start", line_said("Omar"), SALAM)
    yield read("A message of a person forwarded by them: the name it says.", "person", "A",
               MARK + "Forwarded from Omar" + hi, "start", line_said("Omar"), SALAM, "Amina")
    for word in ("Forwarded from Вы", "You", "أنت"):
        yield read("An older client of the person wrote its word for them over their own message: they are named.",
                   "person", "A", MARK + word + hi, "start", {"shows": "author", "name": "Amina"}, SALAM, "Amina")
    yield read("The same in a group.", "group", "B", MARK + "Вы" + hi, "start", {"shows": "author", "name": "Bilal"},
               SALAM, "Bilal")
    yield read("A member whose authorship nobody confirmed is named by the label of their key.", "group", "B",
               MARK + "Вы" + hi, "start", {"shows": "author", "label": "member"}, SALAM, "Bilal", confirmed=False)
    yield read("Whom a header names in words is shown as it says, whoever's message it is: nothing confirms it.",
               "group", "B", MARK + "Forwarded from Omar" + hi, "start", line_said("Omar"), SALAM, "Bilal",
               confirmed=False)
    for name in ("", "You", "Unknown"):
        yield read("An author with no name of their own to show: the label of their key.", "person", "A",
                   MARK + "Вы" + hi, "start", {"shows": "author", "label": "contact"}, SALAM, name)
        yield read("The same in a group.", "group", "B", MARK + "Forwarded from You" + hi, "start",
                   {"shows": "author", "label": "member"}, SALAM, name)
    yield read("Our own message forwarded so by an older version of ours.", "person", "me", MARK + "Вы" + hi, "end",
               {"shows": "you"}, SALAM, "Yusuf")
    yield read("Our forward of a message of somebody else.", "person", "me", MARK + "Forwarded from Amina" + hi, "end",
               line_said("Amina"), SALAM, "Yusuf")


def forward_case(what, where, author, name, text, to, goes, confirmed=True, alias="", group=None, language=None,
                 words_in=None):
    case = {"what": what, "from": where, "group": group, "author": author, "name": name, "alias": alias,
            "confirmed": confirmed, "text": text, "to": to, "goes": goes}
    if language:
        case.update(language=language, wordsIn=words_in)
    return case


def goes(header, words=SALAM):
    return {"header": header, "words": words}


def writes():
    hi = "\n" + SALAM
    for to in ("people", "saved"):
        yield forward_case("A message of a contact: their own name, never the alias they have here.", "person", "A",
                           "Amina", SALAM, to, goes({"name": "Amina"}), alias="Mother")
    yield forward_case("A message of a member to people: never the group.", "group", "A", "Amina", SALAM, "people",
                       goes({"name": "Amina"}), group="Lessons")
    yield forward_case("And to Saved Messages, which stay here: with the group.", "group", "A", "Amina", SALAM, "saved",
                       goes({"name": "Amina", "group": "Lessons"}), group="Lessons")
    for to in ("people", "saved"):
        header = {"name": ""} if to == "people" else {"name": "", "group": "Lessons"}
        yield forward_case("A member whose authorship nobody confirmed: a header without a name.", "group", "A",
                           "Amina", SALAM, to, goes(header), confirmed=False, group="Lessons")
    for name in replies.SELF_WORDS + ["", "Unknown", "Y0u"]:
        yield forward_case("A contact without a name, or who calls themselves our word for us, or a word for nobody: "
                           "the label of their key.", "person", "A", name, SALAM, "people",
                           goes({"label": "contact"}))
    yield forward_case("Never the alias they have here, even with no name of their own.", "person", "A", "", SALAM,
                       "people", goes({"label": "contact"}), alias="Mother")
    yield forward_case("Spaces of another kind round a name are no part of it.", "person", "A", "\u00a0Amina\u3000",
                       SALAM, "people", goes({"name": "Amina"}))
    yield forward_case("Nor round the name in a header of ours.", "person", "me", "Yusuf",
                       MARK + "Forwarded from \u00a0Amina\u3000" + hi, "people", goes({"name": "Amina"}))
    yield forward_case("A member so: the label of their key.", "group", "A", "Вы", SALAM, "people",
                       goes({"label": "member"}), group="Lessons")
    yield forward_case("Our own message to people: our name.", "person", "me", "Yusuf", SALAM, "people",
                       goes({"name": "Yusuf"}))
    for name in ("", "You", "Вы"):
        yield forward_case("Our own message, with no name of ours to write: a header without a name.", "person", "me",
                           name, SALAM, "people", goes({"name": ""}))
    yield forward_case("Our own message to Saved Messages: no header, it stays ours.", "person", "me", "Yusuf", SALAM,
                       "saved", goes(None))
    yield forward_case("A note of Saved Messages to people: ours.", "saved", "me", "Yusuf", SALAM, "people",
                       goes({"name": "Yusuf"}))
    for to in ("people", "saved"):
        yield forward_case("A forward of ours goes on with its header.", "person", "me", "Yusuf",
                           MARK + "Forwarded from Amina" + hi, to, goes({"name": "Amina"}))
    yield forward_case("A row of Saved Messages with the group goes to people without it.", "saved", "me", "Yusuf",
                       MARK + "Amina" + DOT + "Lessons" + hi, "people", goes({"name": "Amina"}))
    yield forward_case("And to Saved Messages with it.", "saved", "me", "Yusuf", MARK + "Amina" + DOT + "Lessons" + hi,
                       "saved", goes({"name": "Amina", "group": "Lessons"}))
    for to, header in (("people", {"name": "Yusuf"}), ("saved", None)):
        yield forward_case("A row an older version of ours wrote over a message of our own: ours.", "saved", "me",
                           "Yusuf", MARK + "Вы" + hi, to, goes(header))
    yield forward_case("A forward of ours of a message nobody confirmed goes on naming nobody.", "saved", "me",
                       "Yusuf", MARK + "Unknown" + hi, "people", goes({"name": ""}))
    yield forward_case("Our forward with three headers goes on with the outer one.", "person", "me", "Yusuf",
                       MARK + "Amina\n" + MARK + "Bilal\n" + MARK + "Omar" + hi, "people", goes({"name": "Amina"}))
    yield forward_case("A forward that came: the name of the one it came from, whatever its headers say.", "person",
                       "A", "Amina", MARK + "Forwarded from Omar" + hi, "people", goes({"name": "Amina"}))
    yield forward_case("Every header of it goes.", "group", "A", "Amina",
                       MARK + "Bilal\n" + MARK + "Omar\n" + MARK + "Musa" + hi, "saved",
                       goes({"name": "Amina", "group": "Lessons"}), group="Lessons")
    yield forward_case("Our own text that starts with a header goes as one of ours.", "person", "me", "Yusuf",
                       MARK + "Forwarded from Omar" + hi, "people", goes({"name": "Omar"}))
    yield forward_case("A text that only looks like a header is words.", "person", "A", "Amina", MARK + "Omar",
                       "people", goes({"name": "Amina"}, MARK + "Omar"))
    for text in ("", "  \n"):
        yield forward_case("Nothing to forward.", "person", "A", "Amina", text, "people", None)
    for language, words_in in (("de", "en"), ("fa", "en"), ("ur", "en"), ("ja", "en"), ("en", "en"), ("ru", "ru"),
                               ("ar", "ar"), ("zh", "zh")):
        yield forward_case("A writer in %s writes the words of %s: the clients out there read the line in the four "
                           "languages alone." % (language, words_in), "person", "A", "Amina", SALAM, "people",
                           goes({"name": "Amina"}), language=language, words_in=words_in)
    for language in ("de", "fa"):
        yield forward_case("Nobody with the group, by a writer in %s: the English word for nobody." % language,
                           "group", "A", "Amina", SALAM, "saved", goes({"name": "", "group": "Lessons"}),
                           confirmed=False, group="Lessons", language=language, words_in="en")
        yield forward_case("A forward of ours by a writer in %s goes on with its header in the words it came in."
                           % language, "person", "me", "Yusuf", MARK + "Переслано от Амина" + hi, "people",
                           goes({"name": "Амина"}), language=language, words_in="en")


# ---- what the clients write ----

def words_of_android():
    res = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/res"
    for folder in ("values", "values-ru", "values-ar", "values-zh-rCN"):
        root = ElementTree.parse(res / folder / "strings.xml").getroot()
        for word in root:
            if word.get("name") == "chat_forwarded_from_format":
                yield "from", word.text.replace("%1$s", "Amina")
            elif word.get("name") == "chat_forwarded_noname":
                yield "nobody", word.text
            elif word.get("name") == "forward_source_you":
                yield "self", word.text


def words_of_ios():
    for language in ("en", "ru", "ar", "zh"):
        body = (ROOT / "khandaq-ios/Antidote" / (language + ".lproj") / "Localizable.strings").read_text("utf-8")
        for key, kind in (("chat_forwarded_from_format", "from"), ("chat_forwarded_noname", "nobody")):
            found = re.search('^"%s" = "(.*)";$' % key, body, re.MULTILINE)
            if found:
                yield kind, found.group(1).replace("%@", "Amina")


def words_of_the_desktop():
    yield "from", "Forwarded from Amina"
    for language in ("ru", "ar", "zh_CN"):
        tree = ElementTree.parse(ROOT / "khandaq-desktop/translations" / (language + ".ts"))
        air = next(context for context in tree.getroot() if context.findtext("name") == "Air")
        for one in air.findall("message"):
            if one.findtext("source") == "Forwarded from %1":
                yield "from", one.findtext("translation").replace("%1", "Amina")
            elif one.findtext("source") == "Forwarded" and "forward" in one.findtext("comment", ""):
                yield "nobody", one.findtext("translation")


def wrong_words():
    """Words that a client writes in a header and the reference does not read as it means them."""
    for client in (words_of_android, words_of_ios, words_of_the_desktop):
        for kind, words in client():
            named = name_in(words)
            if kind == "from" and named["name"] != "Amina":
                yield "%s: %s does not name Amina" % (client.__name__, words)
            elif kind == "nobody" and named["name"]:
                yield "%s: %s names somebody" % (client.__name__, words)
            elif kind == "nobody" and name_in(words + DOT + "Lessons") != {"name": "", "group": "Lessons"}:
                yield "%s: %s with the group is not nobody with the group" % (client.__name__, words)
            elif kind == "self" and not is_self(named["name"]):
                yield "%s: %s is not a word for us" % (client.__name__, words)


# ---- the checks ----

def wrong_cases(all_reads, all_writes):
    for case in all_reads:
        got = show(case)
        want = {"side": case["side"], "line": case["line"], "words": case["words"]}
        if got != want:
            yield "read %r: %s, not %s" % (case["text"], got, want)
    for case in all_writes:
        if write(case) != case["goes"]:
            yield "write %r %s %s: %s, not %s" % (case["text"], case["from"], case["to"], write(case), case["goes"])
        if "language" in case and case["wordsIn"] != replies.wire_language(case["language"]):
            yield "write in %s: the words of %s, not %s" % (case["language"], replies.wire_language(case["language"]),
                                                             case["wordsIn"])


FORWARD_ID = bytes.fromhex("0102030405060708")
RANDOM18 = bytes(range(0x40, 0x52))


def tag_case(what, tag, reads_as):
    return {"what": what, "hex": tag.hex().upper(), "reads": reads_as}


def tag_cases():
    file_tag = forward_tag(FORWARD_ID, FILE_INDEX, RANDOM18)
    line_tag = forward_tag(FORWARD_ID, LINE_INDEX, RANDOM18)
    album = bytes.fromhex("4B514101") + bytes.fromhex("A1A2A3A4A5A6A7A8") + bytes([0, 3, 0, 0x03]) + bytes(16)
    album_plain = album[:15] + bytes([0x01]) + album[16:]
    circle = bytes.fromhex("4B515601") + (7000).to_bytes(4, "big") + (640).to_bytes(2, "big") + bytes([0x01, 0]) + \
        bytes.fromhex("1112131415161718") + bytes(12)
    circle_plain = circle[:10] + bytes([0]) + circle[11:]
    forward = {"kind": "forward", "forwardId": "0102030405060708", "forwarded": True}
    cases = [
        tag_case("The tag of a forwarded file.", file_tag, dict(forward, index=0)),
        tag_case("The tag of its line, the same forward id.", line_tag, dict(forward, index=255)),
        tag_case("Another version is an ordinary id.", file_tag[:3] + bytes([2]) + file_tag[4:], None),
        tag_case("A forward id all zero is an ordinary id.", file_tag[:4] + bytes(8) + file_tag[12:], None),
        tag_case("An index of neither the file nor its line is an ordinary id.", file_tag[:12] + bytes([1]) +
                 file_tag[13:], None),
        tag_case("Flags set are passed over.", file_tag[:13] + bytes([0xFF]) + file_tag[14:], dict(forward, index=0)),
        tag_case("An album forwarded: flags bit 1.", album,
                 {"kind": "album", "forwardId": None, "index": 0, "forwarded": True}),
        tag_case("An album of its own.", album_plain,
                 {"kind": "album", "forwardId": None, "index": 0, "forwarded": False}),
        tag_case("A circle forwarded: flags bit 0, its forward id in bytes 12 to 19.", circle,
                 {"kind": "circle", "forwardId": "1112131415161718", "index": None, "forwarded": True}),
        tag_case("A circle of its own.", circle_plain,
                 {"kind": "circle", "forwardId": None, "index": None, "forwarded": False}),
        tag_case("An ordinary id.", bytes(range(32)), None),
    ]
    for case in cases:
        if case["reads"] is None:
            case["reads"] = {"kind": "none", "forwardId": None, "index": None, "forwarded": False}
    return cases


def line_case(what, kind, author, name, line, caption, to, goes, frm="person", group=None, confirmed=True, alias=""):
    return {"what": what, "kind": kind, "from": frm, "group": group, "author": author, "name": name, "alias": alias,
            "confirmed": confirmed, "line": line, "caption": caption, "to": to, "goes": goes}


def line_cases():
    forwarded_amina = MARK + "Forwarded from Amina\n"
    return [
        line_case("A photo of a contact with its caption: their name, the caption after it.", "photo", "A", "Amina",
                  None, "The sea this morning", "people", {"header": {"name": "Amina"}, "words": "The sea this morning"}),
        line_case("A photo without a caption: the header alone.", "photo", "A", "Amina", None, "", "people",
                  {"header": {"name": "Amina"}, "words": ""}),
        line_case("A voice note: the header alone; a voice note takes no words.", "voice", "A", "Amina", None, "",
                  "people", {"header": {"name": "Amina"}, "words": ""}),
        line_case("A file of ours: our own name.", "file", "me", "Yusuf", None, "", "people",
                  {"header": {"name": "Yusuf"}, "words": ""}),
        line_case("A photo of ours into Saved Messages: no header.", "photo", "me", "Yusuf", None, "Notes", "saved",
                  {"header": None, "words": "Notes"}),
        line_case("A forward of ours goes on with its line: the first author stays.", "photo", "me", "Yusuf",
                  forwarded_amina + "The sea", "", "people", {"header": {"name": "Amina"}, "words": ""}),
        line_case("A forwarded file of ours, its line alone.", "voice", "me", "Yusuf", forwarded_amina.rstrip("\n"), "",
                  "people", {"header": {"name": "Amina"}, "words": ""}),
        line_case("A forwarded file that came: the one it came from, whatever its line says.", "photo", "B", "Bilal",
                  forwarded_amina, "The sea this morning", "people",
                  {"header": {"name": "Bilal"}, "words": "The sea this morning"}),
        line_case("A member's photo into Saved Messages: with the group.", "photo", "A", "Amina", None, "Lessons today",
                  "saved", {"header": {"name": "Amina", "group": "Lessons"}, "words": "Lessons today"}, frm="group",
                  group="Lessons"),
        line_case("A member nobody confirmed: a header without a name.", "voice", "A", "Amina", None, "", "people",
                  {"header": {"name": ""}, "words": ""}, frm="group", group="Lessons", confirmed=False),
        line_case("An album with its caption.", "album", "A", "Amina", None, "Our trip", "people",
                  {"header": {"name": "Amina"}, "words": "Our trip"}),
        line_case("A circle: the header alone.", "circle", "A", "Amina", None, "", "people",
                  {"header": {"name": "Amina"}, "words": ""}),
    ]


def file_row(row, kind, author, ms, tag=None, text=None, private=False, place=False, read=False):
    one = {"row": row, "kind": kind, "author": author, "ms": ms, "id": tag.hex().upper() if tag else None}
    if text is not None:
        one["text"] = text
    if private:
        one["private"] = True
    if place:
        one["place"] = True
    if read:
        one["read"] = True
    return one


def file_case(what, where, rows, expected):
    """A chat and, written by hand, the row of the line of each file (null for none)."""
    lines_of = {}
    shows = {}
    for at, row in enumerate(rows):
        if row["kind"] != "text":
            lines_of[str(row["row"])] = line_of(rows, at, where)
            shows[str(row["row"])] = show_file(rows, at, where)
    return {"what": what, "where": where, "rows": rows, "lineOf": lines_of, "shows": shows, "expected": expected}


def file_cases():
    file_tag = forward_tag(FORWARD_ID, FILE_INDEX, RANDOM18)
    line_tag = forward_tag(FORWARD_ID, LINE_INDEX, RANDOM18)
    other_line = forward_tag(bytes.fromhex("0807060504030201"), LINE_INDEX, RANDOM18)
    header = MARK + "Forwarded from Amina\n"
    album_item = bytes.fromhex("4B514101") + bytes.fromhex("A1A2A3A4A5A6A7A8") + bytes([1, 2, 0, 0x03]) + bytes(16)
    circle = bytes.fromhex("4B515601") + (7000).to_bytes(4, "big") + (640).to_bytes(2, "big") + bytes([0x01, 0]) + \
        bytes.fromhex("1112131415161718") + bytes(12)
    circle_line = forward_tag(bytes.fromhex("1112131415161718"), LINE_INDEX, RANDOM18)
    return [
        file_case("To a person: the line by its tag, whenever it comes; the caption under the photo.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 400, line_tag, header + "The sea this morning")], {"1": 2}),
        file_case("To a person: the line came first.", "person", [
            file_row(1, "text", "A", 0, line_tag, header + "The sea"),
            file_row(2, "photo", "A", 9000, file_tag)], {"2": 1}),
        file_case("To a person: a line of another forward is not this file's.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 300, other_line, header + "The sea")], {"1": None}),
        file_case("To a person: a voice note says the line and takes no words.", "person", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 200, line_tag, header.rstrip("\n"))], {"1": 2}),
        file_case("Ours: the sender's own row says the line too.", "person", [
            file_row(1, "photo", "me", 0, file_tag),
            file_row(2, "text", "me", 300, line_tag, header + "The sea")], {"1": 2}),
        file_case("A file with no forward tag takes no line: a forwarded text is no caption.", "person", [
            file_row(1, "photo", "A", 0, bytes(range(32))),
            file_row(2, "text", "A", 300, None, header + "The sea")], {"1": None}),
        file_case("In a group: the first text of its author within 5 s that opens with a header.", "group", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "B", 100, None, "Hello"),
            file_row(3, "text", "A", 400, None, header + "The sea")], {"1": 3}),
        file_case("In a group: the first text of its author says no header: no line.", "group", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 300, None, "Look"),
            file_row(3, "text", "A", 600, None, header + "The sea")], {"1": None}),
        file_case("In a group: later than 5 s: no line.", "group", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 5001, None, header.rstrip("\n"))], {"1": None}),
        file_case("In a group: a private message is none.", "group", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 200, None, header.rstrip("\n"), private=True)], {"1": None}),
        file_case("In a group: a private message and a place of its author are passed over to its line.", "group", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 100, None, "Salam", private=True),
            file_row(3, "text", "A", 200, None, "khandaq-location:41.00000,29.00000", place=True),
            file_row(4, "text", "A", 300, None, header.rstrip("\n"))], {"1": 4}),
        file_case("In a group: a file with no forward tag takes no line.", "group", [
            file_row(1, "photo", "A", 0, bytes(range(32))),
            file_row(2, "text", "A", 300, None, header + "The sea")], {"1": None}),
        file_case("In a group: an album forwarded, its item of count minus 1 takes the line as its caption.", "group", [
            file_row(1, "photo", "A", 0, album_item),
            file_row(2, "text", "A", 300, None, header + "Our trip")], {"1": 2}),
        file_case("To a person: a circle forwarded, its line by the forward id in its tag.", "person", [
            file_row(1, "circle", "A", 0, circle),
            file_row(2, "text", "A", 300, circle_line, header.rstrip("\n"))], {"1": 2}),
    ]


def relayed(row, member, confirmed=False):
    """A row of a group that came by its history through a member (None: kept without that member)."""
    return dict(row, confirmed=confirmed, via=member)


def relayed_cases():
    """Files of a group and their lines that came by its history (GRP-29, rule 6). "Z" and "W" relayed them."""
    file_tag = forward_tag(FORWARD_ID, FILE_INDEX, RANDOM18)
    header = MARK + "Forwarded from Amina\n"
    return [
        file_case("A forwarded photo and its line that nobody confirmed, claiming one author through one member: "
                  "the text is its line, and its words its caption.", "group", [
            relayed(file_row(1, "photo", "A", 0, file_tag), "Z"),
            relayed(file_row(2, "text", "A", 400, None, header + "The sea"), "Z")], {"1": 2}),
        file_case("The same through two members: no line, and the text stands on its own.", "group", [
            relayed(file_row(1, "photo", "A", 0, file_tag), "Z"),
            relayed(file_row(2, "text", "A", 400, None, header + "The sea"), "W")], {"1": None}),
        file_case("Through two members, then through the photo's within 5 s: the first text through its member is "
                  "its line.", "group", [
            relayed(file_row(1, "photo", "A", 0, file_tag), "Z"),
            relayed(file_row(2, "text", "A", 300, None, header + "The sea"), "W"),
            relayed(file_row(3, "text", "A", 600, None, header + "The sea"), "Z")], {"1": 3}),
        file_case("A photo that nobody confirmed and a line whose author is proved, through the same member: no "
                  "line.", "group", [
            relayed(file_row(1, "photo", "A", 0, file_tag), "Z"),
            relayed(file_row(2, "text", "A", 400, None, header + "The sea"), "Z", confirmed=True)],
                  {"1": None}),
        file_case("Nor a proved photo with a line that nobody confirmed, through the same member.", "group", [
            relayed(file_row(1, "photo", "A", 0, file_tag), "Z", confirmed=True),
            relayed(file_row(2, "text", "A", 400, None, header + "The sea"), "Z")], {"1": None}),
        file_case("Both proved, each through another member: the text is its line, whoever relayed them.",
                  "group", [
            relayed(file_row(1, "photo", "A", 0, file_tag), "Z", confirmed=True),
            relayed(file_row(2, "text", "A", 400, None, header + "The sea"), "W", confirmed=True)],
                  {"1": 2}),
        file_case("A voice note and its line that nobody confirmed, kept without the member that relayed them "
                  "(stored before it was kept): the text is its line, as before.", "group", [
            relayed(file_row(1, "voice", "A", 0, file_tag), None),
            relayed(file_row(2, "text", "A", 200, None, header.rstrip("\n")), None)], {"1": 2}),
        file_case("One kept with the member that relayed it and one without: no line.", "group", [
            relayed(file_row(1, "photo", "A", 0, file_tag), "Z"),
            relayed(file_row(2, "text", "A", 400, None, header + "The sea"), None)], {"1": None}),
        file_case("A photo whose author is proved and a line that nobody confirmed, kept without the member that "
                  "relayed it: no line.", "group", [
            relayed(file_row(1, "photo", "A", 0, file_tag), None, confirmed=True),
            relayed(file_row(2, "text", "A", 400, None, header + "The sea"), None)], {"1": None}),
    ]


FORGET_MS = 30 * 60 * 1000


def says_a_line_follows(tag):
    """A file whose line the notifications fold: one with the forward tag of a file, or a circle forwarded. An album
    forwarded folds its line as its caption (DESIGN-media-albums.md 5.5)."""
    return (tag["kind"] == "forward" and tag["index"] == FILE_INDEX) or (tag["kind"] == "circle" and tag["forwarded"])


def fold_of(text, other):
    """What a line folds into the notification of its file: the other row of the pair ("with"), whom the line names, as
    the line over the file shows it, and the words after its header ("" for none; only the line of a picture has them,
    its caption)."""
    forward = parse_line(text)
    if forward is None:
        return {"with": other, "line": None, "words": ""}
    return {"with": other, "line": said(forward["names"][0]),
            "words": "" if blank(forward["words"]) else forward["words"]}


def alerts_of(rows, where):
    """Which rows alert as they come, in order, and what a row that alerts nobody folds into the notification of its
    file on Android (docs/DESIGN-forward-multi.md 5.1, Notifications): of a file that says a line follows and its line,
    joined by the rule of the line, the first to come alerts and the other alerts nobody; every other row alerts."""
    alerts, folds = {}, {}
    pairs = {}
    waiting = {}
    for row in rows:
        key = str(row["row"])
        tag = read_tag(bytes.fromhex(row["id"])) if row.get("id") else read_tag(b"")
        alerts[key] = True
        if where == "person":
            if row["kind"] == "text":
                if tag["kind"] != "forward" or tag["index"] != LINE_INDEX:
                    continue
                pair_key = (row["author"], tag["forwardId"])
                pair = pairs.get(pair_key)
                if pair is not None and row["ms"] - pair["ms"] <= FORGET_MS and pair["file"] is not None \
                        and pair["text"] is None:
                    alerts[key] = False
                    folds[key] = fold_of(row["text"], pair["file"])
                    pair.update(text=row["text"], ms=row["ms"])
                else:
                    pairs[pair_key] = {"file": None, "line": row["row"], "text": row["text"], "ms": row["ms"]}
            elif says_a_line_follows(tag):
                pair_key = (row["author"], tag["forwardId"])
                pair = pairs.get(pair_key)
                if pair is not None and row["ms"] - pair["ms"] <= FORGET_MS and pair["text"] is not None \
                        and pair["file"] is None:
                    alerts[key] = False
                    folds[key] = fold_of(pair["text"], pair["line"])
                    pair.update(file=row["row"], ms=row["ms"])
                else:
                    pairs[pair_key] = {"file": row["row"], "line": None, "text": None, "ms": row["ms"]}
            continue
        if row["kind"] != "text":
            if says_a_line_follows(tag):
                waiting[row["author"]] = row
            continue
        if row.get("private") or row.get("place"):
            continue
        file = waiting.pop(row["author"], None)
        if file is not None and 0 <= row["ms"] - file["ms"] <= CAPTION_MS and parse_line(row["text"]) is not None:
            alerts[key] = False
            folds[key] = fold_of(row["text"], file["row"])
    return {"alerts": alerts, "folds": folds}


def alert_case(what, where, rows, alerts, folds):
    """A chat whose rows come in order and, written by hand, which of them alert and what each that alerts nobody
    folds into the notification of its file on Android."""
    return {"what": what, "where": where, "rows": rows, "expected": {"alerts": alerts, "folds": folds}}


def alert_cases():
    file_tag = forward_tag(FORWARD_ID, FILE_INDEX, RANDOM18)
    line_tag = forward_tag(FORWARD_ID, LINE_INDEX, RANDOM18)
    second = bytes.fromhex("0807060504030201")
    second_file = forward_tag(second, FILE_INDEX, RANDOM18)
    other_line = forward_tag(second, LINE_INDEX, RANDOM18)
    header = MARK + "Forwarded from Amina\n"
    amina = {"shows": "said", "name": "Amina"}
    circle = bytes.fromhex("4B515601") + (7000).to_bytes(4, "big") + (640).to_bytes(2, "big") + bytes([0x01, 0]) + \
        bytes.fromhex("1112131415161718") + bytes(12)
    circle_line = forward_tag(bytes.fromhex("1112131415161718"), LINE_INDEX, RANDOM18)
    return [
        alert_case("To a person: the photo alerts; its line alerts nobody, its name and words folded.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 400, line_tag, header + "The sea this morning")],
            {"1": True, "2": False}, {"2": {"with": 1, "line": amina, "words": "The sea this morning"}}),
        alert_case("To a person: the line came first and alerts; its photo alerts nobody.", "person", [
            file_row(1, "text", "A", 0, line_tag, header + "The sea"),
            file_row(2, "photo", "A", 9000, file_tag)],
            {"1": True, "2": False}, {"2": {"with": 1, "line": amina, "words": "The sea"}}),
        alert_case("To a person: a voice note and its line, which has no words.", "person", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 200, line_tag, header.rstrip("\n"))],
            {"1": True, "2": False}, {"2": {"with": 1, "line": amina, "words": ""}}),
        alert_case("To a person: a circle forwarded and its line, by the forward id in its tag.", "person", [
            file_row(1, "circle", "A", 0, circle),
            file_row(2, "text", "A", 300, circle_line, header.rstrip("\n"))],
            {"1": True, "2": False}, {"2": {"with": 1, "line": amina, "words": ""}}),
        alert_case("To a person: a line of another forward alerts as a text.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 300, other_line, header + "The sea")],
            {"1": True, "2": True}, {}),
        alert_case("To a person: a file with no forward tag and a forwarded text after it alert each.", "person", [
            file_row(1, "photo", "A", 0, bytes(range(32))),
            file_row(2, "text", "A", 300, None, header + "The sea")],
            {"1": True, "2": True}, {}),
        alert_case("To a person: a line more than 30 minutes after its file alerts again.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", FORGET_MS + 1, line_tag, header + "The sea")],
            {"1": True, "2": True}, {}),
        alert_case("To a person: two forwards, each file with its line.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 200, line_tag, header + "The sea"),
            file_row(3, "voice", "A", 400, second_file),
            file_row(4, "text", "A", 600, other_line, MARK + "Forwarded from Bilal")],
            {"1": True, "2": False, "3": True, "4": False},
            {"2": {"with": 1, "line": amina, "words": "The sea"},
             "4": {"with": 3, "line": {"shows": "said", "name": "Bilal"}, "words": ""}}),
        alert_case("In a group: the first text of its author within 5 s that opens with a header alerts nobody; "
                   "another member's text between alerts.", "group", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "B", 100, None, "Hello"),
            file_row(3, "text", "A", 400, None, header + "The sea")],
            {"1": True, "2": True, "3": False}, {"3": {"with": 1, "line": amina, "words": "The sea"}}),
        alert_case("In a group: the first text of its author has no header: it alerts, as does the next.", "group", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 300, None, "Look"),
            file_row(3, "text", "A", 600, None, header + "The sea")],
            {"1": True, "2": True, "3": True}, {}),
        alert_case("In a group: 5 s on the dot is still the line.", "group", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 5000, None, header.rstrip("\n"))],
            {"1": True, "2": False}, {"2": {"with": 1, "line": amina, "words": ""}}),
        alert_case("In a group: later than 5 s, the text alerts.", "group", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 5001, None, header.rstrip("\n"))],
            {"1": True, "2": True}, {}),
        alert_case("In a group: a private message and a place alert and are passed over to the line.", "group", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 100, None, header.rstrip("\n"), private=True),
            file_row(3, "text", "A", 200, None, "khandaq-location:41.00000,29.00000", place=True),
            file_row(4, "text", "A", 300, None, header.rstrip("\n"))],
            {"1": True, "2": True, "3": True, "4": False}, {"4": {"with": 1, "line": amina, "words": ""}}),
        alert_case("In a group: a file with no forward tag; the forwarded text after it alerts.", "group", [
            file_row(1, "photo", "A", 0, bytes(range(32))),
            file_row(2, "text", "A", 300, None, header + "The sea")],
            {"1": True, "2": True}, {}),
        alert_case("In a group: two forwards, each file with its line right after it.", "group", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 200, None, header + "The sea"),
            file_row(3, "circle", "A", 400, circle),
            file_row(4, "text", "A", 600, None, MARK + "Forwarded from Bilal")],
            {"1": True, "2": False, "3": True, "4": False},
            {"2": {"with": 1, "line": amina, "words": "The sea"},
             "4": {"with": 3, "line": {"shows": "said", "name": "Bilal"}, "words": ""}}),
    ]


def unread_of(rows, where):
    """How many of the unread rows of a chat count (docs/DESIGN-forward-multi.md 5.1, Unread): every unread row, but a
    line whose file is unread too, joined by the rule of "files", counts with its file, once. An album with its caption
    counts once by its own rule (DESIGN-media-albums.md 5.5), which these cases leave out."""
    count = sum(1 for row in rows if not row.get("read"))
    for at, row in enumerate(rows):
        if row["kind"] == "text" or row.get("read"):
            continue
        tag = read_tag(bytes.fromhex(row["id"])) if row.get("id") else read_tag(b"")
        line = line_of(rows, at, where) if says_a_line_follows(tag) else None
        if line is not None and not next(one for one in rows if one["row"] == line).get("read"):
            count -= 1
    return count


def unread_case(what, where, rows, counts):
    """A chat whose rows are unread but those marked "read" and, written by hand, how many of them count."""
    return {"what": what, "where": where, "rows": rows, "expected": counts}


def unread_cases():
    file_tag = forward_tag(FORWARD_ID, FILE_INDEX, RANDOM18)
    line_tag = forward_tag(FORWARD_ID, LINE_INDEX, RANDOM18)
    second = bytes.fromhex("0807060504030201")
    second_file = forward_tag(second, FILE_INDEX, RANDOM18)
    other_line = forward_tag(second, LINE_INDEX, RANDOM18)
    header = MARK + "Forwarded from Amina\n"
    circle = bytes.fromhex("4B515601") + (7000).to_bytes(4, "big") + (640).to_bytes(2, "big") + bytes([0x01, 0]) + \
        bytes.fromhex("1112131415161718") + bytes(12)
    circle_line = forward_tag(bytes.fromhex("1112131415161718"), LINE_INDEX, RANDOM18)
    album_first = bytes.fromhex("4B514101") + bytes.fromhex("A1A2A3A4A5A6A7A8") + bytes([0, 2, 0, 0x03]) + bytes(16)
    album_item = bytes.fromhex("4B514101") + bytes.fromhex("A1A2A3A4A5A6A7A8") + bytes([1, 2, 0, 0x03]) + bytes(16)
    return [
        unread_case("To a person: a photo and its line count once.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 400, line_tag, header + "The sea")], 1),
        unread_case("To a person: the photo was read, its line came after: the line counts.", "person", [
            file_row(1, "photo", "A", 0, file_tag, read=True),
            file_row(2, "text", "A", 400, line_tag, header + "The sea")], 1),
        unread_case("To a person: the line came first and was read: the photo counts.", "person", [
            file_row(1, "text", "A", 0, line_tag, header + "The sea", read=True),
            file_row(2, "photo", "A", 9000, file_tag)], 1),
        unread_case("To a person: a photo with its line and a text count twice.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 400, line_tag, header + "The sea"),
            file_row(3, "text", "A", 900, None, "Salam")], 2),
        unread_case("To a person: two forwards count twice.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 200, line_tag, header + "The sea"),
            file_row(3, "voice", "A", 400, second_file),
            file_row(4, "text", "A", 600, other_line, MARK + "Forwarded from Bilal")], 2),
        unread_case("To a person: a line of another forward counts on its own.", "person", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 300, other_line, header + "The sea")], 2),
        unread_case("To a person: a circle forwarded and its line count once.", "person", [
            file_row(1, "circle", "A", 0, circle),
            file_row(2, "text", "A", 300, circle_line, header.rstrip("\n"))], 1),
        unread_case("In a group: a photo, another member's text and the photo's line count twice.", "group", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "B", 100, None, "Hello"),
            file_row(3, "text", "A", 400, None, header + "The sea")], 2),
        unread_case("In a group: the first text of its author says no header: every row counts.", "group", [
            file_row(1, "photo", "A", 0, file_tag),
            file_row(2, "text", "A", 300, None, "Look"),
            file_row(3, "text", "A", 600, None, header + "The sea")], 3),
        unread_case("In a group: later than 5 s the text is no line and counts.", "group", [
            file_row(1, "voice", "A", 0, file_tag),
            file_row(2, "text", "A", 5001, None, header.rstrip("\n"))], 2),
        unread_case("In a group: an album's line is its caption, which the album's rule counts: here every row.",
                    "group", [
            file_row(1, "photo", "A", 0, album_first),
            file_row(2, "photo", "A", 100, album_item),
            file_row(3, "text", "A", 300, None, header + "Our trip")], 3),
    ]


def wrong_unread_cases(all_unread):
    for case in all_unread:
        expected = case.pop("expected")
        case["counts"] = unread_of(case["rows"], case["where"])
        if case["counts"] != expected:
            yield "unread: %s: %s, the reference %s" % (case["what"], expected, case["counts"])


def wrong_alert_cases(all_alerts):
    for case in all_alerts:
        expected = case.pop("expected")
        reference = alerts_of(case["rows"], case["where"])
        case.update(reference)
        if reference != expected:
            yield "alert: %s: %s, the reference %s" % (case["what"], expected, reference)


def wrong_file_cases(all_tags, all_lines, all_files):
    for case in all_tags:
        if read_tag(bytes.fromhex(case["hex"])) != case["reads"]:
            yield "tag: %s" % case["what"]
    for case in all_lines:
        if write_line(case) != case["goes"]:
            yield "line: %s" % case["what"]
    for case in all_files:
        expected = case.pop("expected")
        if case["lineOf"] != expected:
            yield "file: %s: %s, the reference %s" % (case["what"], expected, case["lineOf"])


def wrong_relayed_cases(all_relayed):
    for case in all_relayed:
        expected = case.pop("expected")
        if case["lineOf"] != expected:
            yield "relayed: %s: %s, the reference %s" % (case["what"], expected, case["lineOf"])


def glues():
    return [
        replies.glue("cases", "Every case of the reads and of the writes, through the client's own reader and writer.",
                     android=["every_case_of_the_reads", "every_case_of_the_writes"],
                     desktop=["everyCaseOfTheReads", "everyCaseOfTheWrites"],
                     ios=["testEveryReadOfTheForwards", "testEveryWriteOfTheForwards"]),
        replies.glue("words", "The mark, the dot, the limits and every word of the contract read as it says.",
                     android=["the_words_of_the_contract_are_the_ones_of_this_port"],
                     desktop=["theWordsOfTheContractAreTheOnesOfThisPort", "aHeaderIsWrittenInWordsEveryClientReads"],
                     ios=["testTheWordsOfTheForwards", "testTheHeaderLinesThisClientWrites"]),
        replies.glue("names",
                     "A forward names the author by the name they gave themselves, as this device knows them by their "
                     "key, never the alias they have here, else by the label of their key; ours by our own name, and "
                     "into Saved Messages with no header.",
                     android=["a_person_is_named_by_the_name_they_gave_themselves",
                              "our_own_message_goes_under_our_name_and_into_saved_messages_without_a_header"],
                     desktop=["aForwardNamesItsAuthorByTheNameTheyGaveThemselves",
                              "ourOwnMessageGoesUnderOurNameAndIntoSavedMessagesWithoutAHeader"],
                     ios=["testAForwardHandsTheCoreTheHeaderAndTheWords",
                          "testOurOwnNameGoesIntoTheHeaderOfAForwardCleaned", "testSavedMessagesKeepWhoseARowIs"]),
        replies.glue("you",
                     "Our word for us over a forward (\"Forwarded from you\") is shown, over a forward of ours that an "
                     "older version wrote, and never written: no forward says it, nor names anybody by a word for us.",
                     android=["the_word_for_you_is_shown_and_never_written"],
                     desktop=["theWordForYouIsShownAndNeverWritten"],
                     ios=["testOurWordForUsIsShownOverOursAndNeverWritten"]),
        replies.glue("nobody",
                     "A member nobody confirmed, and a service line, go as of nobody; the group goes into Saved Messages "
                     "only, and a line an older version kept there with a title alone says nobody to people.",
                     android=["a_service_line_and_an_author_nobody_confirmed_go_as_of_nobody",
                              "the_title_of_a_group_is_kept_here_and_goes_to_nobody",
                              "a_message_of_saved_messages_goes_to_people_without_the_title_in_it"],
                     desktop=["aServiceLineAndAnAuthorNobodyConfirmedGoAsOfNobody",
                              "theTitleOfAGroupGoesIntoSavedMessagesOnly"],
                     # No version of iOS kept a title alone there: before 02.12.2026 it kept the words alone.
                     ios=["testAServiceLineOfAGroupGoesAsOfNobody", "testSavedMessagesKeepWhoseARowIs"]),
        replies.glue("shown",
                     "A forward kept in Saved Messages stands at the side of whom it names, in their run, and the line "
                     "over a forward says whom its header names.",
                     android=["a_kept_forward_stands_at_the_side_of_whom_it_names_and_in_their_run",
                              "the_line_over_a_forward_says_whom_its_header_names"],
                     desktop=["aKeptForwardStandsAtTheSideOfWhomItNamesAndInTheirRun",
                              "theLineOverAForwardSaysWhomItsHeaderNames"],
                     ios=["testTheSideOfARowOfSavedMessages", "testWhatSavedMessagesKeepOfOnePersonStandsInTheirRun",
                          "testEveryReadOfTheForwards"]),
        # iOS (ForwardVectorsTests): its own entries besides, as its tests split the letters above (each names them
        # too since 17.12.2026).
        replies.glue("lines", "The mark, the dot, the limits and the words of every language are those of the "
                     "reference, and the line a client writes in its own words is read back as it was meant.",
                     ios=["testTheWordsOfTheForwards", "testTheHeaderLinesThisClientWrites"]),
        replies.glue("reads", "Every read: the side, the line over the words and the words, and the text the chat "
                     "shows with the author named by the name they gave themselves or the label of their key.",
                     ios=["testEveryReadOfTheForwards"]),
        replies.glue("writes", "Every write, from the row as the client keeps it, read back with the client's own "
                     "reader.",
                     ios=["testEveryWriteOfTheForwards"]),
        replies.glue("saved", "The side of a row and the line over it are decided in one place, which the bubbles "
                     "take.",
                     ios=["testTheSideOfARowOfSavedMessages"]),
        replies.glue("core", "A forward hands the core the header and the words as one text; Saved Messages keep the "
                     "header of a row of somebody else, with the group of a member's, and none over a row of ours; "
                     "nothing to forward goes nowhere.",
                     ios=["testAForwardHandsTheCoreTheHeaderAndTheWords", "testSavedMessagesKeepWhoseARowIs"]),
        replies.glue("ours", "Our word for us over a forward is shown over a message of ours an older version wrote, "
                     "not in Saved Messages, and never written: no forward of a row with such a header says a word "
                     "for us.",
                     ios=["testOurWordForUsIsShownOverOursAndNeverWritten"]),
        replies.glue("language", "A writer in a language other than those of wireLanguages writes the line in the "
                     "words of English (the writes with a language), and shows its own words on its screen.",
                     android=["the_shared_cases_say_whose_words_go_on_the_wire",
                              "a_writer_in_another_language_takes_the_english_words",
                              "the_writers_take_their_words_of_the_wire_through_it"],
                     desktop=["aWriterInAnotherLanguageWritesTheEnglishWords"],
                     ios=["testAWriterInAnotherLanguageWritesTheWordsOfEnglish"]),
        replies.glue("tag", "Every case of the tags: the forward tag of a file and of its line, an album and a circle "
                     "forwarded, and an ordinary id (docs/DESIGN-forward-multi.md 5.1).",
                     android=["every_case_of_the_tags"], desktop=["everyCaseOfTheTags"],
                     ios=["testEveryCaseOfTheTags"]),
        replies.glue("line", "Every case of the lines: a forward of a file writes the header a forward of a text of "
                     "its row writes, then the caption of a picture or an album, or the header alone.",
                     android=["every_case_of_the_lines"], desktop=["everyCaseOfTheLines"],
                     ios=["testEveryCaseOfTheLines"]),
        replies.glue("file", "Every case of the files: the line of a file found by its tag to a person and by its "
                     "tag and the first text of its author within 5 s in a group, on both sides, ours too; what the "
                     "file shows.",
                     android=["every_case_of_the_files", "the_search_of_a_chat_finds_what_the_rule_says_of_each_file"],
                     desktop=["everyCaseOfTheFiles", "theSearchOfAChatFindsWhatTheRuleSaysOfEachFile"],
                     ios=["testEveryCaseOfTheFiles", "testTheSearchOfAChatFindsWhatTheRuleSaysOfEachFile"]),
        replies.glue("tied", "A forward of a file sends it with the forward tag of a new forward id and its line right "
                     "after it with the tag of the line; a circle with a new circle tag that says so; an album with "
                     "the tags of a new album that say so, its caption its line; a file without a line as before.",
                     android=["a_forwarded_file_goes_with_its_line_tied_to_it_by_its_tag"],
                     desktop=["aForwardedFileIsKeptWithItsLineAndItsTag"],
                     ios=["testAForwardedFileGoesWithItsLineTiedToItByItsTag",
                          "testAnAlbumGoesWithItsLineUnderTagsThatSaySo", "testAFileGoesWithTheLineItsRowWrites",
                          "testAnAlbumIsKeptInSavedMessagesAsAnAlbumWithItsLine"]),
        replies.glue("chat", "In the chat the line of a file is drawn by its file, over it on the side of whom sent "
                     "it, its words the caption of a picture; the file takes no other caption; Delete takes the "
                     "line with its file, a quote of the line leads to its file, a reply names a picture by its "
                     "words; a file kept in Saved Messages stands at the side of whom its line names.",
                     android=["a_forwarded_file_says_whom_it_came_from_on_both_sides",
                              "in_a_group_the_line_is_the_first_text_of_its_author_within_5_s",
                              "a_file_kept_in_saved_messages_stands_at_the_side_of_whom_its_line_names",
                              "a_forwarded_album_says_whom_it_came_from_over_its_grid"],
                     desktop=["aForwardedFileSaysWhomItCameFromOnBothSides",
                              "inAGroupTheLineIsTheFirstTextOfItsAuthorWithin5s",
                              "aFileKeptInSavedMessagesStandsAtTheSideOfWhomItsLineNames"],
                     ios=["testAForwardedPhotoOfAGroupSaysWhomItCameFromAndGoesWithItsLine",
                          "testAPersonsForwardedFilesFindTheirLinesByTheirTags",
                          "testInAGroupOnlyTheFirstTextOfItsAuthorWithin5sIsTheLine",
                          "testAForwardedAlbumDrawsItsLineOverItsGrid",
                          "testAFileKeptInSavedMessagesStandsAtTheSideOfWhomItsLineNames",
                          "testAnAlbumKeptInSavedMessagesStandsAtTheSideOfWhomItsLineNames"]),
        replies.glue("relayed", "Every case of the files of a group that came by its history: the line of a file "
                     "is a text of its author as an album groups them, through the member that relayed both when "
                     "they name nobody (GRP-29, rule 6), read off the rows as the chat keeps them.",
                     android=["every_case_of_the_relayed_files"], ios=["testEveryCaseOfTheRelayedFiles"]),
        replies.glue("again", "A forward of a file writes the header of a text of its row from the line it came with: "
                     "ours under our name and into Saved Messages without one; a forward that came under the one it "
                     "came from; a forward of ours with its line; Saved Messages to people without the group.",
                     android=["a_forwarded_file_goes_with_the_line_a_text_of_its_row_writes"],
                     desktop=["aForwardedFileGoesWithTheLineItsRowWrites"],
                     ios=["testAForwardedFileGoesWithTheLineATextOfItsRowWrites",
                          "testAFileGoesWithTheLineItsRowWrites"]),
        replies.glue("unread", "Every case of the unread, through the client's own count: a file and its line count "
                     "once in the list of chats, an album by its own rule, and opening a chat reads both; the desktop "
                     "counts what alerts (the glue \"alert\").",
                     android=["every_case_of_the_unread",
                              "the_list_counts_a_file_with_its_line_once_and_opening_the_chat_reads_both"],
                     ios=["testEveryCaseOfTheUnread", "testTheListCountsAFileWithItsLineOnceAndReadingReadsBoth"]),
        replies.glue("alert", "Every case of the alerts, through the client's own gate as its notifications pass it: "
                     "of a file that says a line follows and its line, the first to come alerts and the other nobody; "
                     "on Android the second brings the chat's notification up to date, silently, with what it folds.",
                     android=["every_case_of_the_alerts", "a_notification_passes_the_gate_of_the_line_after_the_album"],
                     desktop=["everyCaseOfTheAlerts", "theSameRowAgainAlertsAsBeforeAndAPairIsForgotten"],
                     ios=["testEveryCaseOfTheAlerts", "testTheSameRowAgainAlertsAsBeforeAndAPairIsForgotten",
                          "testTheAppKeepsTheLineOfAForwardedFileSilent"]),
    ]


def missing_tests(all_glue):
    for client, names in TEST_FILES.items():
        body = "".join((ROOT / name).read_text(encoding="utf-8") for name in names)
        for one in all_glue:
            for test in one["tests"][client]:
                if "%s(" % test not in body:
                    yield "%s: no test %s in %s" % (one["letter"], test, ", ".join(names))


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("forward_vectors.json"))]
    all_reads, all_writes, all_glue = list(reads()), list(writes()), glues()
    all_tags, all_lines, all_files = tag_cases(), line_cases(), file_cases()
    all_alerts, all_unread = alert_cases(), unread_cases()
    all_relayed = relayed_cases()
    wrong = list(wrong_cases(all_reads, all_writes)) + list(wrong_words()) + list(missing_tests(all_glue))
    wrong += list(wrong_file_cases(all_tags, all_lines, all_files))
    wrong += list(wrong_relayed_cases(all_relayed))
    wrong += list(wrong_alert_cases(all_alerts))
    wrong += list(wrong_unread_cases(all_unread))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    body = json.dumps({"rule": "design/DESIGN.md, \"Replies, forwards, reactions\" and \"Forward\"", "mark": MARK,
                       "dot": DOT, "headerMaxChars": HEADER_MAX_CHARS, "maxHeaders": MAX_HEADERS, "from": FROM,
                       "nobody": NOBODY, "wireLanguages": WIRE_LANGUAGES, "unknownWords": replies.UNKNOWN_WORDS,
                       "selfWords": replies.SELF_WORDS,
                       "keys": KEYS, "reads": all_reads, "writes": all_writes, "tags": all_tags,
                       "lines": all_lines, "files": all_files, "relayed": all_relayed, "forgetMs": FORGET_MS,
                       "alerts": all_alerts,
                       "unread": all_unread,
                       "glue": all_glue, "testFiles": TEST_FILES}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != body:
                    print("%s is not what build_forward_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(body)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
