#!/usr/bin/env python3
"""The shared test vectors of replies to a picture with a caption (inbox #109): the rule of design/DESIGN.md ("Replies,
forwards, reactions") as a reference implementation, the cases, and reply_vectors.json, which the tests of the clients
read.

    python3 -I build_reply_vectors.py [--check] [FILE]     FILE: reply_vectors.json next to this script

A case is a "log", its messages in the order it shows them, and what is asked of it; "group" tells the log of a group
from that of two people. A message has its "row", its "kind" (text, photo, video or file), its "author" ("A", "B", or
"me" for ours), whether that author is "confirmed", its date "ms" from the start of the case, the "words" of a text,
and its part of an "album" (DESIGN-media-albums.md): the index of an item, -1 for the caption to a person, how many
items the album has, which album, and whether its items say that it has a caption. Every file is here and shows its
picture.

"shownBy" names for each row the row that shows it: itself, the picture whose caption it is, or the anchor of its album.
"quotes" are replies begun to a row: the row whose words the reply quotes, or null for the label of the file or of the
album ("Photo", "Album: 2 photos"). "taps" are the heads of replies: the "id" of the row on the device that wrote the
reply (0 for a reply that came over the wire), "ms", "author" (null names nobody), "words" and the row that a tap on the
quote brings to the middle and lights, all of its bubble: "leadsTo", null when the log holds no such message. "before"
is where the tap leads in a client from before this rule, when that is another row.

"glue" is what a client does round the two functions, in words, with the tests that hold each client to it: none in a
client that has no port of the rule yet. What a case comes to is written by hand and must be what the reference says,
and a test that is named must be in the file of its client.
"""
import json
import sys
from pathlib import Path

SECOND = 1_000
MINUTE = 60 * SECOND
DAY = 24 * 60 * MINUTE
CAPTION_MS = 5 * SECOND
SAME_TIME_MS = 5 * SECOND
SAME_WORDS_MS = 14 * DAY
SHORTEST_CUT_QUOTE = 100
QUOTE_CHARACTERS = 200
ELLIPSIS = "…"

ROOT = Path(__file__).resolve().parents[2]
TEST_FILES = {
    "android": "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
               "ReplyCaptionTest.java",
    "desktop": "khandaq-desktop/test/widget/chatreplycaption_test.cpp",
    "ios": None,
}


def is_picture(row):
    return row["kind"] in ("photo", "video")


def fits(file, text):
    """Whether a text is within the while of a caption after a file of the same confirmed author."""
    return (text["kind"] == "text" and text["words"].strip() != "" and text["author"] == file["author"]
            and text["confirmed"] and file["confirmed"] and 0 <= text["ms"] - file["ms"] <= CAPTION_MS)


def albums(one):
    """The albums of a log that stand: (their items by index, the row of the caption or None)."""
    sets = {}
    for row in one["log"]:
        if is_picture(row) and "album" in row:
            sets.setdefault((row["author"], row["confirmed"], row["album"]["of"]), []).append(row)
    for (author, _, of), items in sets.items():
        items = sorted(items, key=lambda row: row["album"]["index"])
        if len(items) < 2:
            # One item left: a photo with its caption.
            continue
        shape = items[0]["album"]
        if one["group"]:
            # The first text of the author after the last item, when the items say that the album has a caption.
            last = items[-1] if items[-1]["album"]["index"] == shape["count"] - 1 else None
            found = [text for text in one["log"] if last and shape["caption"] and fits(last, text)]
            caption = min(found, key=lambda text: text["ms"]) if found else None
        else:
            caption = next((text for text in one["log"] if text["kind"] == "text" and text["author"] == author
                            and text.get("album", {}).get("of") == of), None)
        yield items, caption


def shown_by(one):
    by = {row["row"]: row["row"] for row in one["log"]}
    in_album = set()
    for items, caption in albums(one):
        rows = items + ([caption] if caption else [])
        anchor = min(items, key=lambda row: (row["ms"], row["row"]))["row"]
        for row in rows:
            by[row["row"]] = anchor
        in_album.update(row["row"] for row in rows)
    for file, text in zip(one["log"], one["log"][1:]):
        if is_picture(file) and not in_album & {file["row"], text["row"]} and fits(file, text):
            by[text["row"]] = file["row"]
    return by


def words_of(one, row):
    """The row whose words a message says: a text its own, a picture those of the caption shown under it; or None."""
    if row["kind"] == "text":
        return row
    for items, caption in albums(one):
        if row in items:
            return caption
    by = shown_by(one)
    return next((text for text in one["log"] if text["kind"] == "text" and by[text["row"]] == row["row"]), None)


def own_words(_, row):
    """Before this rule a picture said nothing."""
    return row if row["kind"] == "text" else None


def one_line(text):
    return " ".join(text.split())


def says(quoted, words):
    whole = one_line(quoted)
    if not whole or words is None:
        return False
    said = one_line(words)
    cut = len(whole) > SHORTEST_CUT_QUOTE and whole.endswith(ELLIPSIS)
    return said == whole or (cut and said.startswith(whole[:-1].strip()))


def found(one, head, words):
    """The message a head names: by its id here when the time agrees, else by words, then author, then time."""
    best, best_rank, best_distance = None, -1, None
    for row in one["log"]:
        distance = abs(row["ms"] - head["ms"])
        if head["id"] and row["row"] == head["id"] and distance <= SAME_TIME_MS:
            return row
        if distance > SAME_WORDS_MS:
            continue
        text = words(one, row)
        same = says(head["words"], text["words"] if text else None)
        if not same and distance > SAME_TIME_MS:
            continue
        rank = (4 if same else 0) + (1 if head["author"] is None else 2 if head["author"] == row["author"] else 0)
        if rank > best_rank or (rank == best_rank and distance < best_distance):
            best, best_rank, best_distance = row, rank, distance
    return best


def leads_to(one, head, words=words_of):
    row = found(one, head, words)
    return shown_by(one)[row["row"]] if row else None


def text(row, author, ms, words, confirmed=True):
    return {"row": row, "kind": "text", "author": author, "confirmed": confirmed, "ms": ms, "words": words}


def photo(row, author, ms, confirmed=True, kind="photo"):
    return {"row": row, "kind": kind, "author": author, "confirmed": confirmed, "ms": ms}


def item(row, author, ms, index, count=2, of=1, caption=True, confirmed=True):
    return dict(photo(row, author, ms, confirmed),
                album={"index": index, "count": count, "of": of, "caption": caption})


def album_caption(row, author, ms, words, count=2, of=1):
    """The caption of an album to a person, which names its album."""
    return dict(text(row, author, ms, words), album={"index": -1, "count": count, "of": of, "caption": True})


def quote(row, quotes):
    return {"row": row, "quotes": quotes}


def tap(ms, author, words, leads, row_id=0, before=None):
    head = {"id": row_id, "ms": ms, "author": author, "words": words, "leadsTo": leads}
    return dict(head, before=before) if before is not None else head


def case(says_, log, by, quotes=(), taps=(), group=True):
    shown = {str(row["row"]): row["row"] for row in log}
    shown.update({str(row): anchor for row, anchor in by.items()})
    return {"says": says_, "group": group, "log": log, "shownBy": shown, "quotes": list(quotes), "taps": list(taps)}


SEA = "The sea this morning"
LOOK = "Look"
LONG = "A long caption, of the kind people write when they have been somewhere. " * 4
CUT = one_line(LONG)[:QUOTE_CHARACTERS - 1] + ELLIPSIS


def cases():
    for group in (True, False):
        where, other = ("In a group", "B") if group else ("Between two people", "me")
        yield case(where + ", a photo with a caption: a reply to it quotes the caption, and a tap on that quote leads "
                   "to the photo, whichever device reads it.",
                   [text(1, other, -MINUTE, "Good morning"), photo(2, "A", 0), text(3, "A", 300, SEA)], {3: 2},
                   [quote(1, 1), quote(2, 3)],
                   [tap(0, "A", SEA, 2, row_id=2), tap(0, "A", SEA, 2), tap(-MINUTE, other, "Good morning", 1)],
                   group=group)
        yield case(where + ", a reply written before captions were quoted says the label: its tap leads to the photo, "
                   "and one that names the caption itself leads there too.",
                   [photo(2, "A", 0), text(3, "A", 300, SEA)], {3: 2}, [],
                   [tap(0, "A", "Photo", 2), tap(300, "A", SEA, 2), tap(300, "A", SEA, 2, row_id=3)], group=group)
        yield case(where + ", a photo without a caption: a reply to it quotes the label.",
                   [photo(2, "A", 0), text(3, "A", CAPTION_MS + 1, SEA)], {}, [quote(2, None), quote(3, 3)],
                   [tap(0, "A", "Photo", 2), tap(CAPTION_MS + 1, "A", SEA, 3)], group=group)
        yield case(where + ", a video has a caption as a photo does.",
                   [photo(2, "A", 0, kind="video"), text(3, "A", 1, SEA)], {3: 2}, [quote(2, 3)],
                   [tap(0, "A", SEA, 2), tap(0, "A", "Video", 2)], group=group)
        yield case(where + ", a text after a file that is no picture is no caption.",
                   [photo(2, "A", 0, kind="file"), text(3, "A", 300, SEA)], {}, [quote(2, None), quote(3, 3)],
                   [tap(0, "A", "report.pdf", 2), tap(300, "A", SEA, 3)], group=group)
        yield case(where + ", ours with a caption of ours.",
                   [photo(2, "me", 0), text(3, "me", 1, SEA)], {3: 2}, [quote(2, 3)],
                   [tap(0, "me", SEA, 2, row_id=2), tap(0, "me", SEA, 2)], group=group)
        yield case(where + ", a text of the other side right after a photo is no caption.",
                   [photo(2, "A", 0), text(3, "me", 300, SEA)], {}, [quote(2, None), quote(3, 3)],
                   [tap(0, "A", "Photo", 2), tap(300, "me", SEA, 3)], group=group)
        yield case(where + ", two photos in a row with the same caption: the tap leads to the one the reply is to. "
                   "The two captions are as far from the second photo, and a client from before takes the first.",
                   [photo(2, "A", 0), text(3, "A", 200, SEA), photo(4, "A", 400), text(5, "A", 600, SEA)],
                   {3: 2, 5: 4}, [quote(2, 3), quote(4, 5)],
                   [tap(0, "A", SEA, 2), tap(400, "A", SEA, 4, before=2)], group=group)
        yield case(where + ", a caption edited after the reply: the quote keeps the old words, and the time and the "
                   "author still name the photo.",
                   [photo(2, "A", 0), text(3, "A", 300, "The sea, all day")], {3: 2}, [quote(2, 3)],
                   [tap(0, "A", SEA, 2)], group=group)
        yield case(where + ", a long caption: the quote is cut, and what it starts with names the photo.",
                   [photo(2, "A", 0), text(3, "A", 300, LONG)], {3: 2}, [quote(2, 3)], [tap(0, "A", CUT, 2)],
                   group=group)
        yield case(where + ", a photo that two devices date a minute apart: its caption names it, its label does not.",
                   [photo(2, "A", MINUTE), text(3, "A", MINUTE + 300, SEA)], {3: 2}, [],
                   [tap(0, "A", SEA, 2), tap(0, "A", "Photo", None)], group=group)
        yield case(where + ", a caption that is only a quoted word of another message: the photo it stands under is "
                   "nearer in time.",
                   [text(1, "A", -MINUTE, SEA), photo(2, "A", 0), text(3, "A", 300, SEA)], {3: 2},
                   [quote(1, 1), quote(2, 3)], [tap(0, "A", SEA, 2), tap(-MINUTE, "A", SEA, 1)], group=group)

        caption = (lambda row, ms, of=1: text(row, "A", ms, SEA)) if group else (
            lambda row, ms, of=1: album_caption(row, "A", ms, SEA, of=of))
        yield case(where + ", an album with a caption: a reply to it quotes the caption, and whatever of the album a "
                   "head names, the tap leads to its anchor.",
                   [item(2, "A", 0, 0), item(3, "A", 700, 1), caption(4, 1200)], {3: 2, 4: 2}, [quote(2, 4)],
                   [tap(0, "A", SEA, 2, row_id=2), tap(0, "A", SEA, 2), tap(700, "A", "Photo", 2),
                    tap(1200, "A", SEA, 2)], group=group)
        yield case(where + ", an album without a caption: the label of the album. A text right after it is a message "
                   "by itself.",
                   [item(2, "A", 0, 0, caption=False), item(3, "A", 700, 1, caption=False), text(4, "A", 1200, LOOK)],
                   {3: 2}, [quote(2, None), quote(4, 4)],
                   [tap(0, "A", "Album: 2 photos", 2), tap(700, "A", "Photo", 2), tap(1200, "A", LOOK, 4)],
                   group=group)
        yield case(where + ", the second item of an album came first: the album stands at it, and the tap leads there.",
                   [item(3, "A", 0, 1), item(2, "A", 700, 0), caption(4, 1200)], {2: 3, 4: 3}, [quote(2, 4)],
                   [tap(700, "A", SEA, 3)], group=group)
        yield case(where + ", two albums one after the other, each item as it came through, with the same caption: the "
                   "tap leads to the one the reply is to. The caption of the first is nearer in time to the start of "
                   "the second, and a client from before takes it.",
                   [item(2, "A", 0, 0), item(3, "A", 30 * SECOND, 1), caption(4, 31 * SECOND),
                    item(5, "A", 40 * SECOND, 0, of=2), item(6, "A", 70 * SECOND, 1, of=2),
                    caption(7, 71 * SECOND, of=2)], {3: 2, 4: 2, 6: 5, 7: 5}, [quote(2, 4), quote(5, 7)],
                   [tap(0, "A", SEA, 2), tap(40 * SECOND, "A", SEA, 5, before=2)], group=group)
        yield case(where + ", one item left of an album: a photo with the caption under it.",
                   [item(3, "A", 0, 1), caption(4, 500)], {4: 3}, [quote(3, 4)], [tap(0, "A", SEA, 3)], group=group)

    yield case("Between two people, the caption of an album came before its items, and a text stands right after them.",
               [album_caption(1, "A", -200, SEA), item(2, "A", 0, 0), item(3, "A", 700, 1), text(4, "A", 1200, LOOK)],
               {1: 2, 3: 2}, [quote(2, 1), quote(4, 4)], [tap(0, "A", SEA, 2), tap(1200, "A", LOOK, 4)], group=False)

    yield case("A caption without its photo, which went only to those who were online: the tap leads to the caption, "
               "which says the quoted words.",
               [text(1, "B", -MINUTE, "Good morning"), text(3, "A", 300, SEA)], {}, [quote(3, 3)],
               [tap(0, "A", SEA, 3)])
    yield case("The same caption from the history of the group, its author not confirmed.",
               [text(1, "B", -MINUTE, "Good morning"), text(3, "A", 300, SEA, confirmed=False)], {}, [quote(3, 3)],
               [tap(0, "A", SEA, 3)])
    yield case("A text whose author is not confirmed, right after a photo, is no caption of it: a reply to the photo "
               "quotes the label.",
               [photo(2, "A", 0), text(3, "A", 300, SEA, confirmed=False)], {}, [quote(2, None), quote(3, 3)],
               [tap(0, "A", "Photo", 2), tap(0, "A", SEA, 3)])
    yield case("A photo whose author is not confirmed takes no caption.",
               [photo(2, "A", 0, confirmed=False), text(3, "A", 300, SEA)], {}, [quote(2, None), quote(3, 3)],
               [tap(0, "A", "Photo", 2), tap(0, "A", SEA, 3)])
    yield case("Nor one of a text that is not confirmed either.",
               [photo(2, "A", 0, confirmed=False), text(3, "A", 300, SEA, confirmed=False)], {},
               [quote(2, None), quote(3, 3)], [tap(0, "A", "Photo", 2), tap(0, "A", SEA, 3)])
    yield case("A message of another member between a photo and the words: they are no caption.",
               [photo(2, "A", 0), text(3, "B", 100, "Where is it?"), text(4, "A", 300, SEA)], {},
               [quote(2, None), quote(4, 4)], [tap(0, "A", "Photo", 2)])
    yield case("A text of another member right after a photo is no caption.",
               [photo(2, "A", 0), text(3, "B", 300, SEA)], {}, [quote(2, None)],
               [tap(0, "A", "Photo", 2), tap(300, "B", SEA, 3)])
    yield case("A message of another member between an album and its caption changes nothing.",
               [item(2, "A", 0, 0), item(3, "A", 700, 1), text(4, "B", 900, "Nice"), text(5, "A", 1200, SEA)],
               {3: 2, 5: 2}, [quote(2, 5), quote(4, 4)], [tap(0, "A", SEA, 2), tap(900, "B", "Nice", 4)])
    yield case("The words of an album whose author is not confirmed are no caption of it.",
               [item(2, "A", 0, 0), item(3, "A", 700, 1), text(4, "A", 1200, SEA, confirmed=False)], {3: 2},
               [quote(2, None), quote(4, 4)], [tap(0, "A", SEA, 4), tap(0, "A", "Album: 2 photos", 2)])
    yield case("The caption of an album whose last item did not come is a message by itself.",
               [item(2, "A", 0, 0, count=3), item(3, "A", 700, 1, count=3), text(4, "A", 1200, SEA)], {3: 2},
               [quote(2, None), quote(4, 4)], [tap(0, "A", SEA, 4)])


def glue(letter, says_, android=(), desktop=(), ios=()):
    return {"letter": letter, "says": says_,
            "tests": {"android": list(android), "desktop": list(desktop), "ios": list(ios)}}


def glues():
    yield glue("cases", "Every case, on the rows the client itself keeps and folds.",
               android=["every_case_of_the_vectors"], desktop=["everyCaseOfTheVectors"])
    yield glue("reply",
               "The words are taken from the caption as the log shows it when the reply is begun; the id, the time and "
               "the tail of the key are those of the picture, the first item of an album.",
               android=["a_reply_names_the_picture_and_says_its_caption"],
               desktop=["aReplyNamesThePictureAndSaysItsCaption"])
    yield glue("light",
               "The tap brings the picture and its caption to the middle together and lights the whole bubble.",
               android=["the_tap_lights_the_bubble_that_shows_the_message"], desktop=["theWholeBubbleIsLit"])


def wrong_cases(all_cases):
    for one in all_cases:
        by = {str(row): anchor for row, anchor in shown_by(one).items()}
        if by != one["shownBy"]:
            yield "%s\n  shown by: the reference says %s" % (one["says"], json.dumps(by))
        rows = {row["row"]: row for row in one["log"]}
        for ask in one["quotes"]:
            said = words_of(one, rows[ask["row"]])
            if (said["row"] if said else None) != ask["quotes"]:
                yield "%s\n  a reply to %s: the reference says %s" % (one["says"], ask["row"], said and said["row"])
        for head in one["taps"]:
            to, before = leads_to(one, head), leads_to(one, head, own_words)
            if to != head["leadsTo"] or before != head.get("before", head["leadsTo"]):
                yield "%s\n  the head %s: the reference says %s, before %s" % (one["says"], json.dumps(head), to,
                                                                             before)


def missing_tests(all_glue):
    for client, name in TEST_FILES.items():
        body = (ROOT / name).read_text(encoding="utf-8") if name else ""
        for one in all_glue:
            for test in one["tests"][client]:
                if "%s(" % test not in body:
                    yield "%s: no test %s in %s" % (one["letter"], test, name)


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("reply_vectors.json"))]
    all_cases, all_glue = list(cases()), list(glues())
    wrong = list(wrong_cases(all_cases)) + list(missing_tests(all_glue))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    body = json.dumps({"rule": "design/DESIGN.md, \"Replies, forwards, reactions\"", "captionMs": CAPTION_MS,
                       "sameTimeMs": SAME_TIME_MS, "sameWordsMs": SAME_WORDS_MS, "cases": all_cases,
                       "glue": all_glue, "testFiles": TEST_FILES}, ensure_ascii=False, indent=1) + "\n"
    for path in files:
        if check:
            with open(path, encoding="utf-8") as handle:
                if handle.read() != body:
                    print("%s is not what build_reply_vectors.py writes" % path, file=sys.stderr)
                    return 1
        else:
            with open(path, "w", encoding="utf-8") as handle:
                handle.write(body)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
