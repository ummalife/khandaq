#!/usr/bin/env python3
"""The shared test vectors of the line under a chat's name when the message it shows is a photo, a video, a voice
message or an album (inbox #256, docs/CHATLIST-LINE.md section 5): the glyph of its kind, the caption whose words it
shows, those words, and what a screen reader hears of them; as a reference implementation, the cases, and
caption_vectors.json, which the tests of the clients read.

    python3 -I build_caption_vectors.py [--check] [FILE]     FILE: caption_vectors.json next to this script

A case is a "log" in the shape of the cases of tools/replies (build_reply_vectors.py): the messages of a chat in the
order its conversation shows them, each with its "row", its "kind", its "author" ("A", "B", or "me" for ours), whether
that author is "confirmed", its date "ms" from the start of the case (a picture of a person says no time of its
author: its "ms" is when it came), "arrived" when it came here later than that, the "words" of a text, "forwarded"
when its words open with the line of a forward, "private" when it is a text to one member of a group, and its part of
an "album" (DESIGN-media-albums.md): the "index" of an item, -1 for the caption to a person, how many items the album
has ("count"), how many of them are "videos", which album it is ("of"), and whether its items say that it has a
"caption". The kinds are those of tools/replies (text, photo, video, file) and three more: "voice" (a voice message),
"circle" (a video message, docs/VIDEO-MESSAGES.md) and "place" (a text that is a place, its "words" as they travel).
"group" tells the log of a group from that of two people, and "saved" Saved Messages, where every message is ours.

The line shows the last message of the log as the conversation shows it: a picture and its caption are one message, by
the rule of tools/replies ("shownBy"), and so are the items of an album and its caption. "line" is what the row draws
and says of it:
- "glyph": the kit's glyph before the words (design/system/icons), null for none (rule 9);
- "author": the member before them in a group, null for ours and between two people;
- "caption": the row the conversation shows as the caption of the picture or of the album, null for none, its words
  shown or not;
- "words": the words after the glyph, in English: those of the caption (rules 1 to 4), else what the picture, the
  voice message or the album is (rules 10 and 11), or those of a text that is no caption (rules 1 to 3); null where the
  line is the row's own as before this version: a forwarded or a private text, a place, a video message, any other
  file;
- "spoken": what a screen reader hears of the words, after the member as before (rule 12): the kind and the words of
  the caption in "spokenFormat", else the words; null where "words" is.
What a case comes to is written by hand and must be what the reference says.
"""
import importlib.util
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]


def _module(name, path):
    spec = importlib.util.spec_from_file_location(name, ROOT / path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


# Rules 1 to 4: the words of a text (line); the conversation's rule of a caption (shown_by, albums, words_of) and the
# labels of a picture and of an album (label_on_the_wire).
LINE = _module("line_vectors", "tools/chatlist-line/build_line_vectors.py")
REPLIES = _module("reply_vectors", "tools/replies/build_reply_vectors.py")

# Rule 9: the kit's glyph of each kind that has one (design/system/icons/catalog.json); an album has its own, whatever
# it holds.
GLYPHS = {"photo": "image", "video": "video", "voice": "mic", "album": "images"}
# Rule 3: what a text with no words says.
MESSAGE = "Message"
# Rule 12: what a screen reader hears of a picture or an album with its caption, its kind and the words (English).
SPOKEN_FORMAT = "%1$s: %2$s"
# A place as it travels, "khandaq-location:" and its two numbers: its words in the list are the client's own.
PLACE = "khandaq-location:21.422487,39.826206"


def spoken(kind, words):
    return SPOKEN_FORMAT.replace("%1$s", kind).replace("%2$s", words)


def drawn(glyph, author, caption, words, said):
    return {"glyph": glyph, "author": author, "caption": caption, "words": words, "spoken": said}


def with_caption(glyph, author, caption, kind):
    """The line of a picture or of an album: the words of its caption, else what it is (rules 3, 10 and 11)."""
    words = LINE.line(caption["words"]) if caption else None
    row = caption["row"] if caption else None
    if words is None:
        return drawn(glyph, author, row, kind, kind)
    return drawn(glyph, author, row, words, spoken(kind, words))


def line_of(one):
    """The line of the chat whose messages are one["log"]: of the last of them, as the conversation shows it."""
    log = one["log"]
    by = REPLIES.shown_by(one)
    anchor = next(row for row in log if row["row"] == by[log[-1]["row"]])
    author = anchor["author"] if one["group"] and anchor["author"] != "me" else None
    for items, caption in REPLIES.albums(one):
        if anchor["row"] in {item["row"] for item in items}:
            shape = items[0]["album"]
            kind = REPLIES.label_on_the_wire("en", photos=shape["count"] - shape["videos"], videos=shape["videos"])
            return with_caption(GLYPHS["album"], author, caption, kind)
    if REPLIES.is_picture(anchor):
        kind = REPLIES.label_on_the_wire("en", anchor["kind"])
        return with_caption(GLYPHS[anchor["kind"]], author, REPLIES.words_of(one, anchor), kind)
    if anchor["kind"] == "voice":
        kind = REPLIES.label_on_the_wire("en", "voice")
        return drawn(GLYPHS["voice"], author, None, kind, kind)
    if anchor["kind"] == "text" and not anchor.get("forwarded") and not anchor.get("private"):
        words = LINE.line(anchor["words"]) or MESSAGE
        return drawn(None, author, None, words, words)
    return drawn(None, author, None, None, None)


# The rows, in the shape of tools/replies.
text = REPLIES.text
came = REPLIES.came
private = REPLIES.private


def photo(row, author, ms, kind="photo"):
    return REPLIES.photo(row, author, ms, kind=kind)


def forwarded(row, author, ms, said, words):
    return REPLIES.forwarded(row, author, ms, said, words)


def place(row, author, ms):
    return {"row": row, "kind": "place", "author": author, "confirmed": True, "ms": ms, "words": PLACE}


def a_file(row, author, ms, name):
    return REPLIES.photo(row, author, ms, kind="file", name=name)


def item(row, author, ms, index, count=2, videos=0, kind="photo", caption=True, of=1):
    one = dict(REPLIES.item(row, author, ms, index, count=count, of=of, caption=caption), kind=kind)
    one["album"] = dict(one["album"], videos=videos)
    return one


def album_caption(row, author, ms, words, count=2, videos=0, of=1):
    one = REPLIES.album_caption(row, author, ms, words, count=count, of=of)
    one["album"] = dict(one["album"], videos=videos)
    return one


def case(says, log, glyph, words, said=None, author=None, caption=None, group=False, saved=False):
    line = drawn(glyph, author, caption, words, words if said is None else said)
    return {"says": says, "group": group, "saved": saved, "log": log, "line": line}


SECOND = REPLIES.SECOND
CAPTION_MS = REPLIES.CAPTION_MS
SEA = REPLIES.SEA
LOOK = REPLIES.LOOK
NICE = "Nice"
SALAM = "\u0645\u0631\u062d\u0628\u0627"


def person_cases():
    yield case("A person's photo and its caption right after it: the glyph of a photo and the words of the caption.",
               [photo(1, "A", 0), text(2, "A", SECOND, SEA)], "image", SEA, "Photo: " + SEA, caption=2)
    yield case("A person's video and its caption: the glyph of a video.",
               [photo(1, "A", 0, "video"), text(2, "A", 2 * SECOND, LOOK)], "video", LOOK, "Video: " + LOOK,
               caption=2)
    yield case("Our photo and our caption, as we send them.",
               [photo(1, "me", 0), text(2, "me", 300, SEA)], "image", SEA, "Photo: " + SEA, caption=2)
    yield case("Words 5 s after the photo are its caption.",
               [photo(1, "A", 0), text(2, "A", CAPTION_MS, SEA)], "image", SEA, "Photo: " + SEA, caption=2)
    yield case("Words 5 s and 1 ms after the photo are a message of their own: no glyph.",
               [photo(1, "A", 0), text(2, "A", CAPTION_MS + 1, SEA)], None, SEA)
    yield case("Our words right after the person's photo are no caption of it.",
               [photo(1, "A", 0), text(2, "me", SECOND, SEA)], None, SEA)
    yield case("Our message between the photo and the person's words: those are no caption.",
               [photo(1, "A", 0), text(2, "me", 500, NICE), text(3, "A", SECOND, SEA)], None, SEA)
    yield case("A text forwarded right after a photo is no caption: the line is the forward's own.",
               [photo(1, "A", 0), forwarded(2, "A", SECOND, "Z", SEA)], None, None)
    yield case("A place sent right after a photo is no caption: the line is the place's own.",
               [photo(1, "A", 0), place(2, "A", SECOND)], None, None)
    yield case("A photo whose caption has not come: the glyph and what it is.",
               [photo(1, "A", 0)], "image", "Photo")
    yield case("A video without a caption.",
               [photo(1, "A", 0, "video")], "video", "Video")
    yield case("A caption with no words: the line of the photo without one (rule 3).",
               [photo(1, "A", 0), text(2, "A", SECOND, "\u3164")], "image", "Photo", caption=2)
    yield case("Words the person wrote a moment after their photo, which the phone stands before it: its caption all "
               "the same.",
               [came(text(1, "A", 0, SEA), 5000), photo(2, "A", 4900)], "image", SEA, "Photo: " + SEA, caption=1)
    yield case("Words that came before the photo are not its caption.",
               [text(1, "A", 0, SEA), photo(2, "A", SECOND)], "image", "Photo")
    yield case("Words that came right after the photo but waited 9 s after the second they say are not its caption.",
               [came(text(1, "A", 0, SEA), 9 * SECOND), photo(2, "A", 8 * SECOND)], "image", "Photo")
    yield case("A caption with line breaks and fillers at its ends: its words on one line (rules 1 and 4).",
               [photo(1, "A", 0), text(2, "A", SECOND, "\u3164See you\nat one\n")], "image", "See you at one",
               "Photo: See you at one", caption=2)
    yield case("A caption from right to left keeps its mark of direction at its end.",
               [photo(1, "A", 0), text(2, "A", SECOND, SALAM + "\u200f")], "image", SALAM + "\u200f",
               "Photo: " + SALAM + "\u200f", caption=2)
    yield case("A voice message: the microphone and what it is.",
               [photo(1, "A", 0, "voice")], "mic", "Voice message")
    yield case("Words right after a voice message are no caption of it.",
               [photo(1, "A", 0, "voice"), text(2, "A", SECOND, SEA)], None, SEA)
    yield case("A video message has no glyph: its line is its own, as before.",
               [photo(1, "A", 0, "circle")], None, None)
    yield case("Words right after a video message are no caption of it.",
               [photo(1, "A", 0, "circle"), text(2, "A", SECOND, SEA)], None, SEA)
    yield case("Any other file has no glyph: its line is its own, as before.",
               [a_file(1, "A", 0, "notes.pdf")], None, None)
    yield case("Words right after any other file are no caption of it.",
               [a_file(1, "A", 0, "notes.pdf"), text(2, "A", SECOND, SEA)], None, SEA)
    yield case("A photo with its caption, then a later message: the line is the later message.",
               [photo(1, "A", 0), text(2, "A", SECOND, SEA), text(3, "me", 60 * SECOND, NICE)], None, NICE)
    yield case("A photo after a photo with its caption: the line is the later photo, without the caption before it.",
               [photo(1, "A", 0), text(2, "A", SECOND, SEA), photo(3, "A", 2 * SECOND)], "image", "Photo")
    yield case("Three photos and words right after the last, as a client from before albums sends them: a photo with "
               "its caption.",
               [photo(1, "A", 0), photo(2, "A", 100), photo(3, "A", 200), text(4, "A", 300, SEA)], "image", SEA,
               "Photo: " + SEA, caption=4)


def person_album_cases():
    yield case("An album of two photos with its caption: the glyph of an album and the words of the caption.",
               [item(1, "A", 0, 0), item(2, "A", 200, 1), album_caption(3, "A", 400, SEA)], "images", SEA,
               "Album: 2 photos: " + SEA, caption=3)
    yield case("The caption of an album came before its items: the line takes it all the same.",
               [album_caption(1, "A", 0, SEA, count=3), item(2, "A", 100, 0, count=3), item(3, "A", 200, 1, count=3),
                item(4, "A", 300, 2, count=3)], "images", SEA, "Album: 3 photos: " + SEA, caption=1)
    yield case("An album without a caption: the glyph of an album and what it holds.",
               [item(1, "A", 0, 0, caption=False), item(2, "A", 200, 1, caption=False)], "images", "Album: 2 photos")
    yield case("An album of photos and a video with its caption: the glyph of an album, whatever it holds.",
               [item(1, "A", 0, 0, count=3, videos=1), item(2, "A", 100, 1, count=3, videos=1),
                item(3, "A", 200, 2, count=3, videos=1, kind="video"),
                album_caption(4, "A", 300, SEA, count=3, videos=1)], "images", SEA,
               "Album: 2 photos, 1 video: " + SEA, caption=4)
    yield case("An album of videos alone has the glyph of an album too.",
               [item(1, "A", 0, 0, videos=2, kind="video", caption=False),
                item(2, "A", 200, 1, videos=2, kind="video", caption=False)], "images", "Album: 2 videos")
    yield case("An album whose caption has no words says what it holds (rule 3).",
               [item(1, "A", 0, 0), item(2, "A", 200, 1), album_caption(3, "A", 400, "\u3164")], "images",
               "Album: 2 photos", caption=3)
    yield case("Our message between the items of an album changes nothing.",
               [item(1, "A", 0, 0), text(2, "me", 100, NICE), item(3, "A", 200, 1), album_caption(4, "A", 300, SEA)],
               "images", SEA, "Album: 2 photos: " + SEA, caption=4)


def saved_cases():
    yield case("Saved Messages: our photo with its caption (the report of inbox #256).",
               [photo(1, "me", 0), text(2, "me", 800, "Text")], "image", "Text", "Photo: Text", caption=2,
               saved=True)
    yield case("Saved Messages: our photo alone.",
               [photo(1, "me", 0)], "image", "Photo", saved=True)


def group_cases():
    yield case("In a group a member's photo and their caption right after it: the member, the glyph, the words.",
               [photo(1, "A", 0), text(2, "A", SECOND, SEA)], "image", SEA, "Photo: " + SEA, author="A", caption=2,
               group=True)
    yield case("In a group a member's video and their caption.",
               [photo(1, "B", 0, "video"), text(2, "B", 2 * SECOND, LOOK)], "video", LOOK, "Video: " + LOOK,
               author="B", caption=2, group=True)
    yield case("In a group a photo whose caption has not come yet: the photo's line until it comes.",
               [photo(1, "A", 0)], "image", "Photo", author="A", group=True)
    yield case("In a group another member's message between the photo and the words: those are no caption.",
               [photo(1, "A", 0), text(2, "B", 500, NICE), text(3, "A", SECOND, SEA)], None, SEA, author="A",
               group=True)
    yield case("In a group a private text right after a photo is no caption: the line is its own.",
               [photo(1, "A", 0), private(2, "A", SECOND, SEA)], None, None, author="A", group=True)
    yield case("In a group our photo and our caption: no member before the glyph.",
               [photo(1, "me", 0), text(2, "me", 300, SEA)], "image", SEA, "Photo: " + SEA, caption=2, group=True)
    yield case("In a group the caption of an album: the first words of its author 0 to 5 s after its last item, "
               "whatever stands between them.",
               [item(1, "A", 0, 0), item(2, "A", 100, 1), text(3, "B", 200, NICE), text(4, "A", 300, SEA)], "images",
               SEA, "Album: 2 photos: " + SEA, author="A", caption=4, group=True)
    yield case("In a group an album whose items say it has no caption takes none: the words after it are a message.",
               [item(1, "A", 0, 0, caption=False), item(2, "A", 100, 1, caption=False), text(3, "A", 300, SEA)], None,
               SEA, author="A", group=True)
    yield case("In a group words 5 s and 1 ms after the last item of an album are no caption of it.",
               [item(1, "A", 0, 0), item(2, "A", 100, 1), text(3, "A", 100 + CAPTION_MS + 1, SEA)], None, SEA,
               author="A", group=True)
    yield case("In a group the caption of an album with no words says what the album holds (rule 3).",
               [item(1, "A", 0, 0), item(2, "A", 100, 1), text(3, "A", 300, "\u3164")], "images", "Album: 2 photos",
               author="A", caption=3, group=True)
    yield case("In a group an album without a caption, its last item the last message.",
               [item(1, "A", 0, 0, count=3, caption=False), item(2, "A", 100, 1, count=3, caption=False),
                item(3, "A", 200, 2, count=3, caption=False)], "images", "Album: 3 photos", author="A", group=True)


def cases():
    return list(person_cases()) + list(person_album_cases()) + list(saved_cases()) + list(group_cases())


def build():
    all_cases = cases()
    for one in all_cases:
        got = line_of(one)
        if got != one["line"]:
            sys.exit("case %r: the reference says %r, the case %r" % (one["says"], got, one["line"]))
        if (one["saved"] and one["group"]) or (one["saved"] and any(row["author"] != "me" for row in one["log"])):
            sys.exit("case %r: Saved Messages holds our messages alone" % one["says"])
    says = [one["says"] for one in all_cases]
    if len(set(says)) != len(says):
        sys.exit("two cases say the same")
    return {
        "contract": "docs/CHATLIST-LINE.md",
        "section": 5,
        "version": 1,
        "captionMs": CAPTION_MS,
        "glyphs": GLYPHS,
        "spokenFormat": SPOKEN_FORMAT,
        "cases": all_cases,
    }


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "caption_vectors.json"
    body = json.dumps(build(), ensure_ascii=True, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != body:
            sys.exit("%s: not as made; run build_caption_vectors.py" % path)
        print("%s: as made" % path)
        return
    path.write_text(body, encoding="utf-8", newline="\n")
    print("%s: written" % path)


if __name__ == "__main__":
    main(sys.argv)
