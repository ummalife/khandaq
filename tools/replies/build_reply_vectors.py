#!/usr/bin/env python3
"""The shared test vectors of replies: to a picture with a caption (inbox #109), and whom the head of a reply names
(inbox #115). The rules of design/DESIGN.md ("Replies, forwards, reactions") and docs/NAMES.md 9 as a reference
implementation, the cases, and reply_vectors.json, which the tests of the clients read.

    python3 -I build_reply_vectors.py [--check] [FILE]     FILE: reply_vectors.json next to this script

A case is a "log", its messages in the order it shows them, and what is asked of it; "group" tells the log of a group
from that of two people. A message has its "row", its "kind" (text, photo, video or file), its "author" ("A", "B", or
"me" for ours), whether that author is "confirmed", its date "ms" from the start of the case (the time its author sent
it), "arrived" when it came here later than that (a message that came by the history of a group, inbox #162, or a text a
person wrote while we were away, inbox #198), the
"words" of a text, "forwarded" when its words open with the line of a forward (tools/forwards, inbox #153),
"private" when it is a text to one member of the group, and its part of an "album" (DESIGN-media-albums.md): the index
of an item, -1 for the caption to a person, how many items the album has, which album, and whether its items say that
it has a caption. Every file is here and shows its picture; the "name" of one is told where a case asks for it. "via" is
the member that relayed a row of a group that came by its history, where the client keeps it: a picture and its words
that nobody confirmed are one when they claim one author through one member (DESIGN-ngc-signed-history-sync.md
section 13).

"shownBy" names for each row the row that shows it: itself, the picture whose caption it is, or the anchor of its album.
"quotes" are replies begun to a row: the row whose words the reply quotes, or null for the label of the file or of the
album ("Photo", "Album: 2 photos"). "taps" are the heads of replies: the "id" of the row on the device that wrote the
reply (0 for a reply that came over the wire), "ms", "author" (null names nobody), "words" and the row that a tap on the
quote brings to the middle and lights, all of its bubble: "leadsTo", null when the log holds no such message. "before"
is where the tap leads in a client from before this rule, when that is another row.

"heads" is whom a head names, as it goes out and as the line over the quote shows it. "unknownWords" are the words that
the clients up to 0.2.98 wrote in place of a name, in their four languages, and "selfWords" the ones that a client shows
in place of the name of whoever uses it. "fileLabels" are the words a client quotes a file by that shows no caption:
"files" the labels of any file, "albums" those of an album, with any number in them, and "words" are no labels. A case
there has a "log" as above and what this device knows of the people by their key, "known": the "name" they gave
themselves and the "alias" they have here; "X" is somebody it does not know. "writes" are replies begun to a row: the
"author" whose key the tail of the head is of (null for none), the "name" in it, the time "ms" it carries where a case
says it (the date of the row, never later than it came here), and what stands "over" the field: "you", the "name", or
"message" for no name. "reads" are heads over a quote: the "id" in them, "ms", the "author" of the
tail, "name", "words", the "reply" that has the head when it is a row of the log, and what the quote "shows": "you", the
"name" ("said") or the "label" of the key "of" somebody known, the "header" for the name that came ("said"),
"unconfirmed" or "unknown". The name has the tone of the author it is "of", and none for the last three. An id is of a
row here in a reply of ours alone; a head that is of no row of the log and has an id is of one of ours. "drafts" are
replies that a chat kept with the words in its field: "kept" as it was written, "ours" when it answers a message of
ours, and what goes out. "wires" are heads as they travel: the text that is written, and read as these fields.

The words that travel (the label a reply quotes a file or an album by, a word for nobody or for us) are read by the
clients out there only in the "wireLanguages" (English, Russian, Arabic, Chinese): a writer whose interface language is
another one writes the words of English (docs/APP-LANGUAGES.md, decision 5) and shows its own on its screen; the lists
a receiver reads stay those four. "labelsOnTheWire" are labels a writer in a "language" quotes a "kind" of file by
("photo", "video", "audio", "voice", "file"), or an album of so many "photos" and "videos": the "words" that go, in the
language "wordsIn"; each of them a label of the lists above.

"beginCaptions" in "heads" are cases as those there, in a group where the first sight decides for a file and its
caption, or the line of a forward of it, came in the fields of its BEGIN (docs/LARGE-FILES.md section 11.4, 29.12.2026):
such a row of the log says "inBegin", the row of its file, and has no id of its own. A "write" there has the "id" of
the row the head names, the file's for a row of its caption, and the "words" the reply quotes: the label of the file
or of its album, never the words of such a caption, since a reply goes to the whole group.

"forwards" are cases as those of "cases", of texts forwarded right after a picture (inbox #153): a forwarded text is
never a caption, whoever forwarded it and wherever; the caption a forward of a picture sends after it, words without
the line of a forward, is one (docs/DESIGN-forward-multi.md section 5).

"relayed" are cases as those of "cases", of rows that came by the history of a group with the member that relayed each
("via"; 22.12.2026): a picture and its words that nobody confirmed are one when they claim one author through one
member, and never with a row whose author is proved (DESIGN-ngc-signed-history-sync.md section 13).

"late" are cases as those of "cases", between two people, of a person's words that came right after their picture and
that a phone stands before it, at the second they say (docs/MESSAGE-TIME-AND-EDITS.md 2.4.4, 23.12.2026). A picture of a
person says no time of its author: its "ms" is when it came. Words that came 0 to 5 s after it, and themselves no later
than 5 s after the second they say, are its caption; of them and the words right after the picture, those that came
first. Words that came before the picture, or that waited, are none.

"edits" are the words a quote shows once the message it quotes was edited (docs/MESSAGE-TIME-AND-EDITS.md section 6,
B1 of 12.12.2026): a "log" as above, an edited message marked "edited" and with its "words" now, a message deleted here
(by its author, or a caption saved empty) marked "deleted", and "quotes", heads as they came: the "id", "ms", "author"
and "words" of a tap, "at", the time of the reply (null for an hour on, far from every head), what the quote "shows":
the words "from" the "message" it quotes or from the "head", the "label" of a picture (in English), or nothing when it
is "deleted" ("Deleted message"); and whether the line over it says "You" ("you": a message of ours for certain, an
edited one of ours too).

"glue" is what a client does round the functions, in words, with the tests that hold each client to it: none in a
client that has no port of the rule yet. What a case comes to is written by hand and must be what the reference says,
and a test that is named must be in a file of its client.
"""
import json
import re
import sys
from itertools import product
from pathlib import Path
from xml.etree import ElementTree

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "names"))
import name_vectors_check as rules  # noqa: E402

SECOND = 1_000
MINUTE = 60 * SECOND
HOUR = 60 * MINUTE
DAY = 24 * 60 * MINUTE
CAPTION_MS = 5 * SECOND
SAME_TIME_MS = 5 * SECOND
SAME_WORDS_MS = 14 * DAY
SHORTEST_CUT_QUOTE = 100
QUOTE_CHARACTERS = 200
ELLIPSIS = "…"

ROOT = Path(__file__).resolve().parents[2]
ANDROID_TESTS = "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
TEST_FILES = {
    "android": [ANDROID_TESTS + "ReplyCaptionTest.java", ANDROID_TESTS + "ReplyCaptionLightTest.java",
                ANDROID_TESTS + "ReplyHeadsTest.java"],
    "desktop": ["khandaq-desktop/test/widget/chatreplycaption_test.cpp",
                "khandaq-desktop/test/model/airreplyheads_test.cpp"],
    "ios": ["khandaq-ios/AntidoteTests/ReplyHeadsVectorsTests.swift",
            "khandaq-ios/AntidoteTests/ReplyQuoteShownTests.swift",
            "khandaq-ios/AntidoteTests/AirConversationModelTests.swift",
            "khandaq-ios/AntidoteTests/ReplyCaptionTests.swift"],
}
# What the clients up to 0.2.98 wrote in place of a name they did not have: English, Russian, Arabic, Chinese.
UNKNOWN_WORDS = ["Unknown", "Неизвестно", "غير معروف", "未知"]
# The languages whose words the clients read on the wire, in the order of the lists below (docs/APP-LANGUAGES.md,
# decision 5); a writer in any other writes the words of English.
WIRE_LANGUAGES = ["en", "ru", "ar", "zh"]
# What a client shows in place of the name of whoever uses it, in these languages.
SELF_WORDS = ["You", "Вы", "أنت", "你"]
# What the clients write for a photo, a video, a sound, a voice message and a file without a name, in these languages
# (LABEL_KINDS in each).
LABEL_KINDS = ["photo", "video", "audio", "voice", "file"]
FILE_LABELS = ["Photo", "Video", "Audio", "Voice message", "File",
               "Фото", "Видео", "Аудио", "Голосовое сообщение", "Файл",
               "صورة", "فيديو", "صوت", "رسالة صوتية", "ملف",
               "照片", "视频", "音频", "语音消息", "文件"]
# And for an album: how it opens, how many photos and videos it holds, "#" for a number, and what joins the two.
ALBUM_LABELS = [
    {"opens": "Album: ", "photos": ["# photo", "# photos"], "joins": ", ", "videos": ["# video", "# videos"]},
    {"opens": "Альбом: ", "photos": ["# фото"], "joins": ", ", "videos": ["# видео"]},
    {"opens": "ألبوم: ", "photos": ["# صورة", "صورة واحدة", "صورتان", "# صور"], "joins": "، ",
     "videos": ["# فيديو", "فيديو واحد", "فيديوهان", "# فيديوهات"]},
    {"opens": "相册：", "photos": ["# 张照片"], "joins": "，", "videos": ["# 个视频"]},
]
# The first is what somebody may have written, the rest come near to a label.
NO_LABELS = ["I agree, send it", "photo", "Photo.", "A photo", "Photo, video", "Фото 5", "Album", "Album:",
             "Album: today", "Album: 5 photos, I agree", "Album: I agree, 5 videos", "Album: 5 videos, 5 photos",
             "My album: 5 photos", "Альбом: 5 photos", "5 photos", ""]


def is_picture(row):
    return row["kind"] in ("photo", "video")


def may_caption(file, text):
    """Whether a text to all may be the caption of a file of the same author, both confirmed or both claiming that
    author through the same member (same_proof); a forwarded text never is (inbox #153)."""
    return (text["kind"] == "text" and text["words"].strip() != "" and not text.get("private")
            and not text.get("forwarded")
            and text["author"] == file["author"] and same_proof(file, text))


def fits(file, text):
    """Whether a text to all is within the while of a caption after a file of the same author (may_caption)."""
    return may_caption(file, text) and 0 <= text["ms"] - file["ms"] <= CAPTION_MS


def arrived(row):
    return row.get("arrived", row["ms"])


def fits_late(file, text):
    """Whether a person's words that stand right before their file are its caption all the same: they came 0 to
    CAPTION_MS after the file came, and no later than CAPTION_MS after the second they say, so they did not wait
    (docs/MESSAGE-TIME-AND-EDITS.md 2.4.4)."""
    return (file["author"] != "me" and may_caption(file, text)
            and 0 <= arrived(text) - arrived(file) <= CAPTION_MS and arrived(text) - text["ms"] <= CAPTION_MS)


def same_proof(file, text):
    """Both rows are of their author for certain, or both name nobody and claim their author through one member that
    relayed both (DESIGN-ngc-signed-history-sync.md section 13). A row that kept no such member joins nothing."""
    if file["confirmed"] and text["confirmed"]:
        return True
    return (not file["confirmed"] and not text["confirmed"] and file.get("via") is not None
            and file.get("via") == text.get("via"))


def relayer(row):
    """The member through whom a row nobody confirmed claims its author; None for a confirmed one, whoever relayed
    it."""
    return None if row["confirmed"] else row.get("via")


def albums(one):
    """The albums of a log that stand: (their items by index, the row of the caption or None)."""
    sets = {}
    for row in one["log"]:
        if is_picture(row) and "album" in row:
            sets.setdefault((row["author"], row["confirmed"], relayer(row), row["album"]["of"]), []).append(row)
    for (author, _, _, of), items in sets.items():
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
    if one["group"]:
        return by
    # Words a phone stands right before a person's picture they came right after (fits_late): never words that may be
    # the caption of the picture above them; of them and the caption after the picture, those that came first.
    log = one["log"]
    for at in range(1, len(log)):
        text, file, above = log[at - 1], log[at], log[at - 2] if at > 1 else None
        if (not is_picture(file) or in_album & {file["row"], text["row"]} or not fits_late(file, text)
                or (above and is_picture(above) and fits(above, text))):
            continue
        after = [row for row in log[at + 1:at + 2] if by[row["row"]] == file["row"]]
        if after and arrived(after[0]) <= arrived(text):
            continue
        for row in after:
            by[row["row"]] = row["row"]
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


def is_file_label(words):
    return one_line(words) in FILE_LABELS


def is_album_label(words):
    said = re.sub(r"\d+", "#", one_line(words))
    for label in ALBUM_LABELS:
        if said.startswith(label["opens"]):
            holds = said[len(label["opens"]):]
            photos, _, videos = holds.partition(label["joins"])
            if holds in label["photos"] + label["videos"] or (photos in label["photos"] and videos in label["videos"]):
                return True
    return False


def wire_language(language):
    """The language of the words a writer in language puts on the wire: its own where every client reads it, else
    English."""
    return language if language in WIRE_LANGUAGES else "en"


def label_on_the_wire(language, kind=None, photos=0, videos=0):
    """The label a writer in language quotes a file of a kind by, or an album of so many photos and videos."""
    index = WIRE_LANGUAGES.index(wire_language(language))
    if kind:
        return FILE_LABELS[index * len(LABEL_KINDS) + LABEL_KINDS.index(kind)]
    label = ALBUM_LABELS[index]

    def counted(forms, number):
        if len(forms) == 1:
            return forms[0].replace("#", str(number))
        if len(forms) == 2:
            return forms[0 if number == 1 else 1].replace("#", str(number))
        raise ValueError("no case of the labels in a language of more forms than two")

    holds = [counted(label[what], number) for what, number in (("photos", photos), ("videos", videos)) if number]
    return label["opens"] + label["joins"].join(holds)


def album_labels(label, number):
    """Every form of the label of an album, with a number in place of each "#"."""
    both = [photos + label["joins"] + videos for photos, videos in product(label["photos"], label["videos"])]
    return [(label["opens"] + holds).replace("#", number) for holds in label["photos"] + label["videos"] + both]


def found(one, head, words, rows=None):
    """The message a head names: by its id here when the time agrees, else by words, then author, then time."""
    best, best_rank, best_distance = None, -1, None
    for row in one["log"] if rows is None else rows:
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


def clean(name):
    """A name as the rules of names leave it (docs/NAMES.md 5.2)."""
    return rules.sanitize_incoming_name(name)


def is_unknown_word(name):
    """Whether a name is the word that an older version wrote for nobody known."""
    return clean(name).casefold() in [word.casefold() for word in UNKNOWN_WORDS]


def is_self_word(name):
    """Whether a name, as it looks (docs/NAMES.md 5.5), is the word that a client shows for whoever uses it."""
    return rules.shared_name_key(clean(name)) in [rules.shared_name_key(word) for word in SELF_WORDS]


def shown_name(name):
    """The name that came from its owner as the lines of a reply show it: no word for whoever uses the device."""
    return "" if is_self_word(name) else clean(name)


def own_name(one, author):
    """The name an author gave themselves, as a head carries it: a word for nobody, or for us, is no name."""
    name = one["known"].get(author, {}).get("name", "")
    return "" if is_unknown_word(name) else shown_name(name)


def head_of(one, row):
    """Whom the head of a reply to a message names: the author whose key tail it carries, or None, and the name."""
    return (row["author"], own_name(one, row["author"])) if row["confirmed"] else (None, "")


def head_ms(row):
    """The time the head of a reply to a row carries: the date of the row, when its author sent it, never later than it
    came here. A message that came by the history of a group came here after it was sent, and the device of its author
    finds it by the time it was sent alone (inbox #162)."""
    return min(row["ms"], row.get("arrived", row["ms"]))


def over_field(one, row):
    if row["confirmed"] and row["author"] == "me":
        return "you"
    return "name" if head_of(one, row)[1] else "message"


def person(one, author):
    """Somebody this device knows, as it shows them: (what it shows, of whom, the name). The alias is the choice of
    whoever uses the device, and may be any word."""
    if author == "me":
        return "you", "me", None
    known = one["known"][author]
    name = clean(known.get("alias", "")) or shown_name(known["name"])
    return ("name", author, name) if name else ("label", author, None)


def near(one, head):
    """The messages of the while of a head's time, without the reply itself."""
    return [row for row in one["log"] if row["row"] != head["reply"] and abs(row["ms"] - head["ms"]) <= SAME_TIME_MS]


def says_it(one, head, row):
    return says(head["words"], (words_of(one, row) or {}).get("words"))


def target(one, head):
    """The message of that while that a head quotes; None for none, for one of an author nobody confirmed, and for a
    private one, which is not quoted to the group."""
    row = found(one, head, words_of, near(one, head))
    return row if row and row["confirmed"] and not row.get("private") else None


def quoted_here(one, head):
    """The message that a head without an author quotes: it says the words, and nobody else said them to all then."""
    row = target(one, head)
    if not row or not says_it(one, head, row):
        return None
    said = [other for other in near(one, head) if not other.get("private") and says_it(one, head, other)]
    return row if all(other["author"] == row["author"] for other in said) else None


def is_our_reply(one, head):
    """Whether the reply that has the head is ours: an id in another is of a row on the device of its author."""
    row = next((row for row in one["log"] if row["row"] == head["reply"]), None)
    return row is None or (row["author"] == "me" and row["confirmed"])


def quotes_ours(one, head):
    """Whether a head with our key is of a message of ours for certain: it is named by more than its time, by its id in
    a reply of ours, by its words or, being a file, by its name or a label of a file, in any of the languages; or it was
    edited since, its words or a picture's caption (docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 10)."""
    row = target(one, head)
    if not row or row["author"] != "me":
        return False
    by_id = head["id"] == row["row"] and is_our_reply(one, head)
    edited = bool((words_of(one, row) or {}).get("edited"))
    return by_id or says_it(one, head, row) or (row["kind"] != "text" and is_named(head, row)) or edited


def is_named(head, file):
    """Whether the words of a head are what a client quotes a file by when it shows no caption."""
    return (says(head["words"], file.get("name")) or is_file_label(head["words"])
            or ("album" in file and is_album_label(head["words"])))


def over_quote(one, head):
    """Whom the line over a quote names: (what it shows, of whom, the name)."""
    if is_unknown_word(head["name"]):
        return "unknown", None, None
    if head["author"] is None and not clean(head["name"]):
        row = quoted_here(one, head)
        return person(one, row["author"]) if row else ("unconfirmed", None, None)
    if head["author"] in one["known"] and (head["author"] != "me" or quotes_ours(one, head)):
        return person(one, head["author"])
    name = shown_name(head["name"])
    return ("header", None, name) if name else ("unknown", None, None)


def picture_label(one, row):
    """The label a quote names a picture by when it shows no caption: that of its album, or of its kind (in English)."""
    for items, _ in albums(one):
        if row in items:
            videos = sum(1 for one_item in items if one_item["kind"] == "video")
            return label_on_the_wire("en", photos=items[0]["album"]["count"] - videos, videos=videos)
    return label_on_the_wire("en", row["kind"])


def caption_gone(one, row, gone):
    """Whether the caption of a picture was saved empty (deleted by its author) or deleted here: it shows none now, and
    the items of its album say that it has one, or a message was deleted here from its time to CAPTION_MS after it."""
    if not is_picture(row) or words_of(one, row) is not None:
        return False
    for items, _ in albums(one):
        if row in items:
            return items[0]["album"]["caption"]
    return any(0 <= deleted["ms"] - row["ms"] <= CAPTION_MS for deleted in gone)


def deleted_here(one, head, gone):
    """Whether the message a head quotes was deleted here (inbox #10, as before): a deletion within SAME_TIME_MS of its
    time is nearer to it than every message still here of that while, the reply aside."""
    deleted = [abs(row["ms"] - head["ms"]) for row in gone if abs(row["ms"] - head["ms"]) <= SAME_TIME_MS]
    live = [abs(row["ms"] - head["ms"]) for row in near(one, head)]
    return bool(deleted) and (not live or min(deleted) < min(live))


def words_now(one, head):
    """What the quote over a reply says (docs/MESSAGE-TIME-AND-EDITS.md section 6): ("deleted", None) for a message
    deleted here, as before; ("message", its words) of the message the head quotes (target) when that message, or for a
    picture the caption under it, was edited and says other words now; ("label", the label) of a picture whose caption
    the head quotes and that was saved empty; else ("head", the words the head carries). A file quoted by a label or by
    its name keeps them. Rows marked "deleted" are messages deleted here."""
    here = dict(one, log=[row for row in one["log"] if not row.get("deleted")])
    gone = [row for row in one["log"] if row.get("deleted")]
    if deleted_here(here, head, gone):
        return "deleted", None
    row = target(here, head)
    if row is None or (row["kind"] != "text" and is_named(head, row)):
        return "head", head["words"]
    text = words_of(here, row)
    if text is None:
        return ("label", picture_label(here, row)) if caption_gone(here, row, gone) else ("head", head["words"])
    if not text.get("edited") or says(head["words"], text["words"]):
        return "head", head["words"]
    return "message", text["words"]


def you_over(one, head):
    """Whether the line over the quote of a head of the edits says "You" (docs/NAMES.md 9): its tail is of our key and its
    message is ours for certain, among the messages still here."""
    here = dict(one, log=[row for row in one["log"] if not row.get("deleted")])
    return head["author"] == "me" and quotes_ours(here, head)


def sent_draft(draft):
    """Whom a reply kept with a draft names when it goes out: a word of an older version names nobody, and the tail next
    to it may be of an author nobody confirmed; that of a message of ours is ours."""
    if not is_unknown_word(draft["name"]):
        return draft["author"], shown_name(draft["name"])
    return (draft["author"] if draft["ours"] else None), ""


def wire_of(wire):
    return "[KQ|%d|%s|%d|%s]\n%s\n[KQ/end]\n" % (wire["id"], wire["tail"], wire["ms"], wire["name"], wire["words"])


def text(row, author, ms, words, confirmed=True):
    return {"row": row, "kind": "text", "author": author, "confirmed": confirmed, "ms": ms, "words": words}


def came(row, arrived):
    """A row that came here at arrived, after its date: by the history of a group, or a person's text that came after
    the second it says."""
    return dict(row, arrived=arrived)


def forwarded(row, author, ms, said, words):
    """A text forwarded from somebody who "said" it: the line of a forward over its words, as iOS and the desktop write
    it in English (tools/forwards)."""
    return dict(text(row, author, ms, FORWARD_MARK + "Forwarded from " + said + "\n" + words), forwarded=True)


def via(row, member):
    """A row of a group that came by its history from a member, who relayed it."""
    return dict(row, via=member)


def private(row, author, ms, words):
    return dict(text(row, author, ms, words), private=True)


def photo(row, author, ms, confirmed=True, kind="photo", name=None):
    file = {"row": row, "kind": kind, "author": author, "confirmed": confirmed, "ms": ms}
    return dict(file, name=name) if name else file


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


def head_case(says_, known, log, writes=(), reads=(), group=True):
    return {"says": says_, "group": group, "known": known, "log": log, "writes": list(writes), "reads": list(reads)}


def write(row, author, name, over, ms=None):
    ask = {"row": row, "author": author, "name": name, "over": over}
    return ask if ms is None else dict(ask, ms=ms)


def read(ms, author, name, words, shows, of=None, said=None, row_id=0, reply=None):
    return {"id": row_id, "ms": ms, "author": author, "name": name, "words": words, "reply": reply, "shows": shows,
            "of": of, "said": said}


def draft(says_, author, name, sent_author, sent_name, over, ours=False):
    return {"says": says_, "kept": {"author": author, "name": name, "ours": ours},
            "goesOut": {"author": sent_author, "name": sent_name}, "over": over}


SEA = "The sea this morning"
LOOK = "Look"
SUNGLASSES = "\U0001F576"
# The mark a line of a forward opens with (tools/forwards "mark").
FORWARD_MARK = "↪ "
WINTER = "How is your winter going?"
MINIMAL = "I really like the minimal style of this app"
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
        yield case(where + ", a caption edited after the reply: the head keeps the old words, and the time and the "
                   "author still name the photo (what the quote shows then: \"edits\").",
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

    for author, to in (("A", "us"), ("me", "a member")):
        yield case("A private message to %s right after a photo is no caption of it: a reply to the photo quotes the "
                   "label, and a tap on a quote of the message leads to the message." % to,
                   [photo(2, author, 0), private(3, author, 300, SEA)], {}, [quote(2, None)],
                   [tap(0, author, "Photo", 2), tap(300, author, SEA, 3)])
        yield case("A private message to %s between a photo and the words to all: they are no caption either, as the "
                   "words of another member between the two are none." % to,
                   [photo(2, author, 0), private(3, author, 100, LOOK), text(4, author, 300, SEA)], {},
                   [quote(2, None), quote(4, 4)], [tap(0, author, "Photo", 2), tap(300, author, SEA, 4)])
        yield case("A private message to %s after an album is no caption of it." % to,
                   [item(2, author, 0, 0), item(3, author, 700, 1), private(4, author, 1200, SEA)], {3: 2},
                   [quote(2, None)], [tap(0, author, "Album: 2 photos", 2), tap(1200, author, SEA, 4)])
        yield case("A private message to %s between an album and its caption changes nothing." % to,
                   [item(2, author, 0, 0), item(3, author, 700, 1), private(4, author, 900, LOOK),
                    text(5, author, 1200, SEA)], {3: 2, 5: 2}, [quote(2, 5)],
                   [tap(0, author, SEA, 2), tap(900, author, LOOK, 4)])


LESSON = "Is the lesson at nine?"
TEN = "At ten"
THANKS = "Thank you"
BOOKS = "Bring your books"
LATE = "I will be late"
YES = "Yes"
OTHER = "Somebody Else"
# As the words for us look: in capitals, with a digit for a letter, without a mark, with a character that is not seen.
LIKE_SELF_WORDS = ["YOU", "Y0u", "ВЫ", "В\u200bы", "انت"]
PEOPLE = {"me": {"name": "Yusuf"}, "A": {"name": "Amina"}, "B": {"name": "Bilal"}, "C": {"name": ""}}


def forward_cases():
    """Texts forwarded right after a picture (inbox #153)."""
    yield case("Saved Messages: a photo, then a text forwarded there a second after it: the text stands on its own "
               "under its line, and the photo shows no caption (the testers' report: Abdu-Rauf's words stood under a "
               "photo of another member).", [photo(1, "me", 0), forwarded(2, "me", SECOND, "Abdu-Rauf", MINIMAL)],
               {}, quotes=[quote(1, None)], group=False)
    yield case("Saved Messages: the photo forwarded with its caption, the caption a plain text right after it: the "
               "caption is the photo's, and a text forwarded after them stands on its own.",
               [photo(1, "me", 0), text(2, "me", 300, WINTER), forwarded(3, "me", SECOND, "Abdu-Rauf", MINIMAL)],
               {2: 1}, quotes=[quote(1, 2)], group=False)
    yield case("In a group, a member forwards a text right after a photo of theirs: not its caption.",
               [photo(1, "A", 0), forwarded(2, "A", 500, "Bilal", MINIMAL)], {}, quotes=[quote(1, None)])
    yield case("Between two people, the person forwards a text right after a photo: not its caption; and the "
               "caption of a picture forwarded to us is.",
               [photo(1, "A", 0), forwarded(2, "A", 500, "Bilal", MINIMAL), photo(3, "A", MINUTE),
                text(4, "A", MINUTE + 300, WINTER)],
               {4: 3}, quotes=[quote(1, None), quote(3, 4)], group=False)


def relayed_cases():
    """Rows that came by the history of a group, with the member that relayed each (DESIGN-ngc-signed-history-sync.md
    section 13, 22.12.2026). "Z" and "W" are members who relayed them."""
    yield case("From the history, a photo and its words that nobody confirmed, claiming one author through one "
               "member: the words are its caption, a reply to the photo quotes them, and a tap on the quote leads to "
               "the photo.",
               [via(photo(2, "A", 0, confirmed=False), "Z"), via(text(3, "A", 300, SEA, confirmed=False), "Z")],
               {3: 2}, [quote(2, 3), quote(3, 3)], [tap(0, None, SEA, 2)])
    yield case("The same two through two members: the words stand on their own, and a reply to the photo quotes its "
               "label.",
               [via(photo(2, "A", 0, confirmed=False), "Z"), via(text(3, "A", 300, SEA, confirmed=False), "W")], {},
               [quote(2, None), quote(3, 3)], [tap(0, None, "Photo", 2), tap(300, None, SEA, 3)])
    yield case("Through one member, claiming two authors: no caption.",
               [via(photo(2, "A", 0, confirmed=False), "Z"), via(text(3, "B", 300, SEA, confirmed=False), "Z")], {},
               [quote(2, None), quote(3, 3)], [tap(0, None, "Photo", 2)])
    yield case("A photo that nobody confirmed and words whose author is proved, through the same member: no caption.",
               [via(photo(2, "A", 0, confirmed=False), "Z"), via(text(3, "A", 300, SEA), "Z")], {},
               [quote(2, None), quote(3, 3)], [tap(0, "A", SEA, 3)])
    yield case("Nor a proved photo with words that nobody confirmed, through the same member.",
               [via(photo(2, "A", 0), "Z"), via(text(3, "A", 300, SEA, confirmed=False), "Z")], {},
               [quote(2, None), quote(3, 3)], [tap(0, "A", "Photo", 2)])
    yield case("Both proved, each through another member: one, as any photo of its author and its caption.",
               [via(photo(2, "A", 0), "Z"), via(text(3, "A", 300, SEA), "W")], {3: 2}, [quote(2, 3), quote(3, 3)],
               [tap(0, "A", SEA, 2)])
    yield case("An album that nobody confirmed, its items and its words claiming one author through one member: the "
               "words are its caption.",
               [via(item(2, "A", 0, 0, confirmed=False), "Z"), via(item(3, "A", 700, 1, confirmed=False), "Z"),
                via(text(4, "A", 1200, SEA, confirmed=False), "Z")], {3: 2, 4: 2}, [quote(2, 4), quote(4, 4)],
               [tap(0, None, SEA, 2)])
    yield case("The items of an album that nobody confirmed, through two members: no album, each item a photo of its "
               "own.",
               [via(item(2, "A", 0, 0, confirmed=False), "Z"), via(item(3, "A", 700, 1, confirmed=False), "W")], {},
               [quote(2, None), quote(3, None)])
    yield case("A photo and its words that nobody confirmed, kept without the member that relayed them (stored before "
               "it was kept): no caption, as before.",
               [via(photo(2, "A", 0, confirmed=False), None), via(text(3, "A", 300, SEA, confirmed=False), None)], {},
               [quote(2, None), quote(3, 3)], [tap(0, None, "Photo", 2)])
    yield case("Words more than five seconds after the photo, both through one member: no caption, as for any author.",
               [via(photo(2, "A", 0, confirmed=False), "Z"),
                via(text(3, "A", CAPTION_MS + 1, SEA, confirmed=False), "Z")], {}, [quote(2, None), quote(3, 3)])


def late_cases():
    """A person's words that came right after their picture, stood before it at the second they say
    (docs/MESSAGE-TIME-AND-EDITS.md 2.4.4, 23.12.2026). The picture's "ms" is when it came; the words say a whole second
    ("ms", as the msgV3 trailer carries it) and came at "arrived"."""
    yield case("Between two people, a video and its caption, which came a tenth of a second after it and more than two "
               "seconds after the start of the second it says: a phone stands the caption at that second, over the "
               "video, and the video shows it as its caption; a reply to the video quotes it, and a tap on the quote "
               "leads to the video.",
               [came(text(1, "A", 0, SUNGLASSES), 2200), photo(2, "A", 2100, kind="video")], {1: 2}, [quote(2, 1)],
               [tap(2100, "A", SUNGLASSES, 2), tap(0, "A", SUNGLASSES, 2)], group=False)
    yield case("A photo, its caption five seconds after the start of the second it says: still its caption.",
               [came(text(1, "A", 0, SEA), 5000), photo(2, "A", 4900)], {1: 2}, [quote(2, 1)],
               [tap(4900, "A", SEA, 2)], group=False)
    yield case("Five seconds and a millisecond after that second: the words waited, and stand on their own.",
               [came(text(1, "A", 0, SEA), 5001), photo(2, "A", 4901)], {}, [quote(2, None), quote(1, 1)],
               [tap(4901, "A", "Photo", 2)], group=False)
    yield case("Words that came a moment before the photo are no caption of it, as words written before a picture are "
               "none, even when the phone stands them at their second.",
               [came(text(1, "A", -3000, LOOK), -100), photo(2, "A", 0)], {}, [quote(2, None), quote(1, 1)],
               [tap(0, "A", "Photo", 2)], group=False)
    yield case("Words that came a moment before the photo from a phone whose clock runs ahead, saying a second after "
               "the photo came: no caption.",
               [came(text(1, "A", 1000, LOOK), -500), photo(2, "A", 0)], {}, [quote(2, None), quote(1, 1)],
               [tap(0, "A", "Photo", 2)], group=False)
    yield case("Words the person wrote an hour before the photo, which came right after it once they were back (what "
               "waited goes after the files): no caption.",
               [came(text(1, "A", -HOUR, LOOK), 100), photo(2, "A", 0)], {}, [quote(2, None), quote(1, 1)],
               [tap(0, "A", "Photo", 2)], group=False)
    yield case("A text forwarded there is no caption.",
               [came(forwarded(1, "A", -3000, "Bilal", MINIMAL), 100), photo(2, "A", 0)], {}, [quote(2, None)],
               group=False)
    yield case("Our words before their photo are no caption of it, nor their words before ours.",
               [text(1, "me", -900, SEA), photo(2, "A", 0), came(text(3, "A", MINUTE - 3000, LOOK), MINUTE + 100),
                photo(4, "me", MINUTE)], {}, [quote(2, None), quote(4, None)], group=False)
    yield case("Before a file that is no picture: no caption.",
               [came(text(1, "A", -3000, SEA), 100), photo(2, "A", 0, kind="file")], {}, [quote(2, None)],
               group=False)
    yield case("The caption after the photo came first: the words before it stand on their own.",
               [came(text(1, "A", -3000, LOOK), 400), photo(2, "A", 0), text(3, "A", 300, SEA)], {3: 2},
               [quote(2, 3), quote(1, 1)], group=False)
    yield case("Both came at the same moment: the caption after the photo stays its caption.",
               [came(text(1, "A", -3000, LOOK), 300), photo(2, "A", 0), text(3, "A", 300, SEA)], {3: 2},
               [quote(2, 3), quote(1, 1)], group=False)
    yield case("The words before the photo came first: they are its caption, and those after it stand on their own.",
               [came(text(1, "A", -3000, SEA), 100), photo(2, "A", 0), text(3, "A", 300, LOOK)], {1: 2},
               [quote(2, 1), quote(3, 3)], group=False)
    yield case("Words that may be the caption of the photo above them are never the caption of the photo under them.",
               [photo(1, "A", -3000), came(text(2, "A", -2000, SEA), 100), photo(3, "A", 0)], {2: 1},
               [quote(1, 2), quote(3, None)], group=False)
    yield case("In a group, a member's words before their photo stay on their own: the rows of a group stand where "
               "they came (docs/MESSAGE-TIME-AND-EDITS.md 2.5).",
               [came(text(1, "A", -3000, SEA), 100), photo(2, "A", 0)], {}, [quote(2, None)])


def wrong_late(all_late):
    """A person's words that came after the second they say say a whole second, as the msgV3 trailer carries it."""
    for one in all_late:
        for row in one["log"]:
            if row["kind"] == "text" and "arrived" in row and row["ms"] % 1000:
                yield "%s\n  row %s: the second %s is not whole" % (one["says"], row["row"], row["ms"])


def day():
    """A morning in a group: a member, ours, a member without a name, and two from the history whose authors nobody
    confirmed, the second under our key."""
    return [text(1, "A", 0, LESSON), text(2, "me", MINUTE, TEN), text(3, "C", 2 * MINUTE, THANKS),
            text(4, "A", 3 * MINUTE, BOOKS, confirmed=False), text(5, "me", 4 * MINUTE, LATE, confirmed=False)]


def head_cases():
    yield head_case("In a group a head has the key and the name of the author: of a member, and ours. A member without "
                    "a name is named by the key alone, and nobody by the head of a reply to a message whose author is "
                    "not confirmed, whoever it says that is.", PEOPLE, day(),
                    writes=[write(1, "A", "Amina", "name"), write(2, "me", "Yusuf", "you"),
                            write(3, "C", "", "message"), write(4, None, "", "message"),
                            write(5, None, "", "message")])
    yield head_case("The quote names whose key it is as this device does, whatever name came with it.", PEOPLE, day(),
                    reads=[read(0, "A", "Amina", LESSON, "name", "A", "Amina"),
                           read(0, "A", "", LESSON, "name", "A", "Amina"),
                           read(0, "A", OTHER, LESSON, "name", "A", "Amina"),
                           read(MINUTE, "me", "Yusuf", TEN, "you", "me"), read(MINUTE, "me", "", TEN, "you", "me"),
                           read(MINUTE, "me", OTHER, TEN, "you", "me"),
                           read(2 * MINUTE, "C", "", THANKS, "label", "C"),
                           read(2 * MINUTE, "C", OTHER, THANKS, "label", "C")])
    yield head_case("A key this device does not know: the name that came, and no tone; without one, nobody known. A "
                    "head of an older version may have a name and no key.", PEOPLE, day(),
                    reads=[read(0, "X", "Zaynab", SEA, "header", said="Zaynab"), read(0, "X", "", SEA, "unknown"),
                           read(0, None, "Zaynab", SEA, "header", said="Zaynab")])
    yield head_case("Our key in a head, over nothing that we said here: the name that came, and no tone; without one, "
                    "nobody known. The words are of no message, are of another time, or are not what we said then.",
                    PEOPLE, day(),
                    reads=[read(5 * MINUTE, "me", "Yusuf", SEA, "header", said="Yusuf"),
                           read(5 * MINUTE, "me", "", SEA, "unknown"),
                           read(MINUTE + SAME_TIME_MS, "me", "Yusuf", TEN, "you", "me"),
                           read(MINUTE + SAME_TIME_MS + 1, "me", "Yusuf", TEN, "header", said="Yusuf"),
                           read(MINUTE - SAME_TIME_MS - 1, "me", "", TEN, "unknown"),
                           read(MINUTE, "me", OTHER, "At eleven", "header", said=OTHER),
                           read(MINUTE, "me", "Yusuf", "Photo", "header", said="Yusuf")])
    yield head_case("Our key in a head, over a message under our key that is not confirmed.", PEOPLE, day(),
                    reads=[read(4 * MINUTE, "me", "Yusuf", LATE, "header", said="Yusuf"),
                           read(4 * MINUTE, "me", "", LATE, "unknown")])
    yield head_case("Our key in a head, over the words of another member.", PEOPLE, day(),
                    reads=[read(0, "me", "Yusuf", LESSON, "header", said="Yusuf"),
                           read(2 * MINUTE, "me", "", THANKS, "unknown")])
    yield head_case("Another member said what we did: the key tells which of the two is quoted.", PEOPLE,
                    [text(1, "A", 0, YES), text(2, "me", 2 * SECOND, YES)],
                    reads=[read(0, "me", "Yusuf", YES, "you", "me"), read(2 * SECOND, "A", "Amina", YES, "name", "A",
                                                                          "Amina")])
    yield head_case("A reply of ours to a message of ours, edited since: its head has the id.", PEOPLE,
                    [text(1, "me", 0, TEN + " and a half")],
                    reads=[read(0, "me", "Yusuf", TEN, "you", "me", row_id=1),
                           read(0, "me", "Yusuf", TEN, "header", said="Yusuf")])
    yield head_case("An id in the head of a reply that is not ours for certain is of a row of another device.", PEOPLE,
                    [text(1, "me", 0, TEN), text(2, "B", MINUTE, "Then I will come"), text(3, "me", MINUTE, YES),
                     text(4, "me", MINUTE, LATE, confirmed=False)],
                    reads=[read(0, "me", "Yusuf", "At eleven", "header", said="Yusuf", row_id=1, reply=2),
                           read(0, "me", "Yusuf", TEN, "you", "me", row_id=1, reply=2),
                           read(0, "me", "Yusuf", "At eleven", "you", "me", row_id=1, reply=3),
                           read(0, "me", "Yusuf", "At eleven", "header", said="Yusuf", row_id=1, reply=4)])
    yield head_case("A photo of ours that shows no caption is quoted by a label, in the language of the one who "
                    "replied, or by its name. Other words are not of it.", PEOPLE,
                    [photo(1, "me", 0, name="IMG_0412.jpg"), photo(2, "me", MINUTE, confirmed=False),
                     photo(3, "A", 2 * MINUTE)],
                    reads=[read(0, "me", "Yusuf", "Photo", "you", "me"), read(0, "me", "", "Фото", "you", "me"),
                           read(0, "me", "Yusuf", "Voice message", "you", "me"),
                           read(0, "me", "Yusuf", "IMG_0412.jpg", "you", "me"),
                           read(0, "me", "Yusuf", "IMG_0413.jpg", "header", said="Yusuf"),
                           read(0, "me", "Yusuf", NO_LABELS[0], "header", said="Yusuf"),
                           read(0, "me", "", NO_LABELS[0], "unknown"),
                           read(0, "me", "Yusuf", "Album: 2 photos", "header", said="Yusuf"),
                           read(MINUTE, "me", "Yusuf", "Photo", "header", said="Yusuf"),
                           read(2 * MINUTE, "me", "Yusuf", "Photo", "header", said="Yusuf")])
    yield head_case("A photo of ours and its caption.", PEOPLE, [photo(1, "me", 0), text(2, "me", 300, SEA)],
                    reads=[read(0, "me", "Yusuf", SEA, "you", "me"), read(300, "me", "Yusuf", SEA, "you", "me"),
                           read(0, "me", "Yusuf", "Photo", "you", "me"),
                           read(0, "me", "Yusuf", NO_LABELS[0], "header", said="Yusuf")])
    yield head_case("An album of ours: its label, the one of an item, its caption.", PEOPLE,
                    [item(1, "me", 0, 0), item(2, "me", 400, 1), text(3, "me", 800, SEA)],
                    reads=[read(0, "me", "Yusuf", "Album: 2 photos", "you", "me"),
                           read(0, "me", "", "相册：2 张照片", "you", "me"),
                           read(0, "me", "", "ألبوم: ٢ صور", "you", "me"),
                           read(0, "me", "Yusuf", "Photo", "you", "me"), read(0, "me", "Yusuf", SEA, "you", "me"),
                           read(0, "me", "Yusuf", NO_LABELS[0], "header", said="Yusuf")])
    yield head_case("A file of ours, between two people.", PEOPLE,
                    [photo(1, "me", 0, kind="file", name="report.pdf"), photo(2, "A", MINUTE, kind="file")],
                    reads=[read(0, "me", "Yusuf", "report.pdf", "you", "me"),
                           read(0, "me", "Yusuf", "ملف", "you", "me"),
                           read(0, "me", "Yusuf", NO_LABELS[0], "header", said="Yusuf"),
                           read(MINUTE, "me", "Yusuf", "File", "header", said="Yusuf")], group=False)
    yield head_case("A head that names nobody, of a message whose author is confirmed here: the quote names them, as "
                    "the tap leads to what they said.", PEOPLE, day(),
                    reads=[read(0, None, "", LESSON, "name", "A", "Amina"), read(MINUTE, None, "", TEN, "you", "me"),
                           read(2 * MINUTE, None, "", THANKS, "label", "C"),
                           read(SAME_TIME_MS, None, "", LESSON, "name", "A", "Amina"),
                           read(-SAME_TIME_MS, None, "", LESSON, "name", "A", "Amina")])
    yield head_case("A head that names nobody, and no confirmed author here said that then.", PEOPLE, day(),
                    reads=[read(3 * MINUTE, None, "", BOOKS, "unconfirmed"),
                           read(4 * MINUTE, None, "", LATE, "unconfirmed"),
                           read(5 * MINUTE, None, "", SEA, "unconfirmed"),
                           read(0, None, "", "Is the lesson at ten?", "unconfirmed"),
                           read(SAME_TIME_MS + 1, None, "", LESSON, "unconfirmed")])
    yield head_case("Two members said the same words at the same time: a head that names nobody names neither.", PEOPLE,
                    [text(1, "A", 0, YES), text(2, "B", 2 * SECOND, YES)],
                    reads=[read(0, None, "", YES, "unconfirmed"), read(2 * SECOND, None, "", YES, "unconfirmed"),
                           read(0, "A", "Amina", YES, "name", "A", "Amina")])
    yield head_case("So it is when one of the two is not confirmed.", PEOPLE,
                    [text(1, "A", 0, YES), text(2, "B", 2 * SECOND, YES, confirmed=False)],
                    reads=[read(0, None, "", YES, "unconfirmed")])
    yield head_case("One member said them twice.", PEOPLE, [text(1, "A", 0, YES), text(2, "A", 2 * SECOND, YES)],
                    reads=[read(0, None, "", YES, "name", "A", "Amina"),
                           read(2 * SECOND, None, "", YES, "name", "A", "Amina")])
    yield head_case("One member said them, and a message with the same words names that member, not confirmed: the "
                    "nearer of the two is the one quoted.", PEOPLE,
                    [text(1, "A", 0, YES), text(2, "A", 3 * SECOND, YES, confirmed=False)],
                    reads=[read(0, None, "", YES, "name", "A", "Amina"),
                           read(3 * SECOND, None, "", YES, "unconfirmed")])
    yield head_case("The reply says the words it quotes: it is not one of those who said them.", PEOPLE,
                    [text(1, "A", 0, YES), text(2, "B", 3 * SECOND, YES)],
                    reads=[read(0, None, "", YES, "name", "A", "Amina", reply=2)])
    yield head_case("A reply written on this device, whose head has the id of the message: not confirmed still.",
                    PEOPLE, [text(1, "A", 0, BOOKS, confirmed=False)],
                    reads=[read(0, None, "", BOOKS, "unconfirmed", row_id=1)])
    yield head_case("And confirmed since.", PEOPLE, [text(1, "A", 0, BOOKS)],
                    reads=[read(0, None, "", BOOKS, "name", "A", "Amina", row_id=1)])
    yield head_case("The message was edited since: it says other words. Another member says the old ones a little "
                    "later.", PEOPLE, [text(1, "A", 0, BOOKS + " and a pen"), text(2, "B", 2 * SECOND, BOOKS)],
                    reads=[read(0, None, "", BOOKS, "unconfirmed", row_id=1)])
    yield head_case("A private message is not quoted to the group: it names nobody.", PEOPLE,
                    [private(1, "A", 0, YES), private(2, "me", MINUTE, TEN)],
                    reads=[read(0, None, "", YES, "unconfirmed"), read(MINUTE, None, "", TEN, "unconfirmed"),
                           read(MINUTE, "me", "Yusuf", TEN, "header", said="Yusuf"),
                           read(0, "A", "Amina", YES, "name", "A", "Amina")])
    yield head_case("Nor does it count when a member said the same words to all, unless the quote is nearer to it.",
                    PEOPLE, [text(1, "A", 0, YES), private(2, "B", 2 * SECOND, YES)],
                    reads=[read(0, None, "", YES, "name", "A", "Amina"),
                           read(2 * SECOND, None, "", YES, "unconfirmed")])
    yield head_case("The label of a picture names nobody.", PEOPLE, [photo(1, "A", 0)],
                    reads=[read(0, None, "", "Photo", "unconfirmed")])
    yield head_case("A photo of a member and its caption.", PEOPLE, [photo(1, "A", 0), text(2, "A", 300, SEA)],
                    reads=[read(300, None, "", SEA, "name", "A", "Amina")])
    yield head_case("A quote that was cut.", PEOPLE, [text(1, "A", 0, LONG)],
                    reads=[read(0, None, "", CUT, "name", "A", "Amina")])
    yield head_case("A word that an older version wrote in place of a name: nobody known, whatever the tail is of, and "
                    "neither their tone nor ours.", PEOPLE, day(),
                    reads=[one for word in UNKNOWN_WORDS
                           for one in (read(0, "A", word, LESSON, "unknown"), read(MINUTE, "me", word, TEN, "unknown"),
                                       read(0, None, word, LESSON, "unknown"), read(0, "X", word, SEA, "unknown"))]
                    + [read(0, "A", "UNKNOWN", LESSON, "unknown"),
                       read(0, "A", "неизвестно", LESSON, "unknown")])
    yield head_case("A name that only starts with such a word is a name.", PEOPLE, day(),
                    reads=[read(0, "X", "Unknown Soldier", SEA, "header", said="Unknown Soldier"),
                           read(0, "A", "Unknown Soldier", LESSON, "name", "A", "Amina")])
    for word in UNKNOWN_WORDS + ["UNKNOWN", "неизвестно"]:
        yield head_case("A member, and we, whose own name is such a word, %s: the head has the key alone, and the "
                        "quote names the member as the chat does." % json.dumps(word, ensure_ascii=False),
                        {"me": {"name": word}, "A": {"name": word}},
                        [text(1, "A", 0, LESSON), text(2, "me", MINUTE, TEN)],
                        writes=[write(1, "A", "", "message"), write(2, "me", "", "you")],
                        reads=[read(0, "A", "", LESSON, "name", "A", word), read(MINUTE, "me", "", TEN, "you", "me")])
    yield head_case("A word that a client shows for whoever uses it is no name: with a key this device does not know, "
                    "without a key, and with ours over nothing that we said here, nobody known. The key next to it is "
                    "taken as it is.", PEOPLE, day(),
                    reads=[one for word in SELF_WORDS + LIKE_SELF_WORDS
                           for one in (read(0, "X", word, SEA, "unknown"), read(0, None, word, LESSON, "unknown"),
                                       read(5 * MINUTE, "me", word, SEA, "unknown"),
                                       read(MINUTE, "me", word, TEN, "you", "me"),
                                       read(0, "A", word, LESSON, "name", "A", "Amina"),
                                       read(2 * MINUTE, "C", word, THANKS, "label", "C"))])
    yield head_case("A name that only starts with such a word is a name.", PEOPLE, day(),
                    reads=[read(0, "X", name, SEA, "header", said=name) for name in ("Youssef", "Выше", "You and I")])
    for word in SELF_WORDS + LIKE_SELF_WORDS:
        yield head_case("A member, and we, whose own name is such a word, %s: the head has the key alone, and the "
                        "quote names the member by the label of the key." % json.dumps(word, ensure_ascii=False),
                        {"me": {"name": word}, "A": {"name": word}},
                        [text(1, "A", 0, LESSON), text(2, "me", MINUTE, TEN)],
                        writes=[write(1, "A", "", "message"), write(2, "me", "", "you")],
                        reads=[read(0, "A", "", LESSON, "label", "A"), read(0, "A", word, LESSON, "label", "A"),
                               read(0, None, "", LESSON, "label", "A"), read(MINUTE, "me", "", TEN, "you", "me")])
    yield head_case("We have no name.", {"me": {"name": ""}, "A": {"name": "Amina"}},
                    [text(1, "A", 0, LESSON), text(2, "me", MINUTE, TEN)], writes=[write(2, "me", "", "you")],
                    reads=[read(MINUTE, "me", "", TEN, "you", "me"), read(MINUTE, None, "", TEN, "you", "me")])

    two = [text(1, "A", 0, LESSON), text(2, "me", MINUTE, TEN)]
    yield head_case("Between two people, a contact with a name of this device's own: the head has the name they gave "
                    "themselves, and the quote here the one they have here.",
                    {"me": {"name": "Yusuf"}, "A": {"name": "Amina", "alias": "Mum"}}, two,
                    writes=[write(1, "A", "Amina", "name"), write(2, "me", "Yusuf", "you")],
                    reads=[read(0, "A", "Amina", LESSON, "name", "A", "Mum"),
                           read(0, "A", "", LESSON, "name", "A", "Mum"),
                           read(MINUTE, "me", "Yusuf", TEN, "you", "me"),
                           read(0, "X", "Zaynab", SEA, "header", said="Zaynab"),
                           read(0, None, "", LESSON, "name", "A", "Mum"),
                           read(5 * MINUTE, None, "", SEA, "unconfirmed"),
                           read(5 * MINUTE, "me", "Yusuf", SEA, "header", said="Yusuf"),
                           read(0, "me", "Yusuf", LESSON, "header", said="Yusuf")]
                    + [read(0, "A", word, LESSON, "unknown") for word in UNKNOWN_WORDS], group=False)
    yield head_case("Between two people, a contact that has only a name of this device's own: it does not travel.",
                    {"me": {"name": "Yusuf"}, "A": {"name": "", "alias": "Mum"}}, two,
                    writes=[write(1, "A", "", "message")], reads=[read(0, "A", "", LESSON, "name", "A", "Mum")],
                    group=False)
    yield head_case("Between two people, a contact whose own name is a word for whoever uses a client.",
                    {"me": {"name": "Yusuf"}, "A": {"name": "You"}}, two, writes=[write(1, "A", "", "message")],
                    reads=[read(0, "A", "", LESSON, "label", "A"), read(0, "A", "You", LESSON, "label", "A"),
                           read(0, None, "", LESSON, "label", "A")], group=False)
    yield head_case("And that has a name of this device's own.",
                    {"me": {"name": "Yusuf"}, "A": {"name": "You", "alias": "Mum"}}, two,
                    writes=[write(1, "A", "", "message")],
                    reads=[read(0, "A", "", LESSON, "name", "A", "Mum"), read(0, None, "", LESSON, "name", "A", "Mum")],
                    group=False)
    yield head_case("A name of this device's own may be such a word.",
                    {"me": {"name": "Yusuf"}, "A": {"name": "Amina", "alias": "You"}}, two,
                    writes=[write(1, "A", "Amina", "name")],
                    reads=[read(0, "A", "Amina", LESSON, "name", "A", "You"),
                           read(0, None, "", LESSON, "name", "A", "You")], group=False)
    yield head_case("Between two people, a contact without a name.", {"me": {"name": ""}, "A": {"name": ""}}, two,
                    writes=[write(1, "A", "", "message"), write(2, "me", "", "you")],
                    reads=[read(0, "A", "", LESSON, "label", "A"), read(0, "A", OTHER, LESSON, "label", "A"),
                           read(MINUTE, "me", "", TEN, "you", "me")], group=False)
    yield head_case("In a group, messages that came here by the history of the group an hour after they were sent: the "
                    "head of a reply to each carries the time it was sent, as its record says, never the time it came "
                    "here (inbox #162). One whose author nobody confirmed names nobody, at that time too.", PEOPLE,
                    [came(text(1, "A", 0, LESSON), HOUR), came(text(2, "C", MINUTE, THANKS), HOUR),
                     came(text(3, "A", 2 * MINUTE, BOOKS, confirmed=False), HOUR), text(4, "B", HOUR, YES)],
                    writes=[write(1, "A", "Amina", "name", ms=0), write(2, "C", "", "message", ms=MINUTE),
                            write(3, None, "", "message", ms=2 * MINUTE), write(4, "B", "Bilal", "name", ms=HOUR)])
    yield head_case("Between two people, a text that came an hour after its person sent it (they wrote it while we "
                    "were away): the head of a reply to it carries when it was sent, as its trailer says, the moment its "
                    "bubble shows (docs/MESSAGE-TIME-AND-EDITS.md section 2.4, inbox #198); a text that came at once, "
                    "when it was sent; and one of ours, when we sent it.", PEOPLE,
                    [came(text(1, "A", 0, LESSON), HOUR), text(2, "me", HOUR + MINUTE, TEN),
                     came(text(3, "A", 2 * HOUR, THANKS), 2 * HOUR + SECOND)],
                    writes=[write(1, "A", "Amina", "name", ms=0), write(2, "me", "Yusuf", "you", ms=HOUR + MINUTE),
                            write(3, "A", "Amina", "name", ms=2 * HOUR)], group=False)
    yield head_case("On the device of its author: a head that names nobody finds the message by the time it was sent "
                    "and its words, and says You; a head that carried the time the message came by the history, an "
                    "hour later, found nothing there and said Author not confirmed (inbox #162).", PEOPLE,
                    [text(1, "me", 0, LESSON), text(2, "A", MINUTE, THANKS)],
                    reads=[read(0, None, "", LESSON, "you", "me"), read(HOUR, None, "", LESSON, "unconfirmed")])


# The people of the cases of a caption in the fields of a BEGIN, as the "known" of their heads.
MEMBERS = {"me": {"name": "Sami"}, "A": {"name": "Lina"}, "B": {"name": "Karim"}}


def in_begin(row, file):
    """A row of a caption, or the line of a forward, that came in the fields of the BEGIN of the row `file`
    (docs/LARGE-FILES.md section 11.4). It has no id of its own."""
    return dict(row, inBegin=file)


def in_begin_file(one, row):
    """The row of the file whose BEGIN carried a row in its fields; None for any other row."""
    return next((file for file in one["log"] if "inBegin" in row and file["row"] == row["inBegin"]), None)


def begin_reply(row, names, author, name, over, ms, words):
    """A reply begun to a row: the row it "names" by the id in its head, whose author, name and time the head carries,
    and the "words" it quotes."""
    return {"row": row, "id": names, "author": author, "name": name, "over": over, "ms": ms, "words": words}


def begin_write(one, row):
    """A reply begun to a row in a group where the first sight decides for a file (docs/LARGE-FILES.md section 11.4).
    To a row of a caption that came in the fields of its file's BEGIN it is a reply to the file, and names the file's
    row. A file whose caption came so is quoted by the label of its kind or of its album, as one that shows no caption:
    the reply goes to the whole group, the caption went only to the members the file went to."""
    file = in_begin_file(one, row) or row
    caption = words_of(one, file)
    words = caption["words"] if caption and "inBegin" not in caption else picture_label(one, file)
    author, name = head_of(one, file)
    return begin_reply(row["row"], file["row"], author, name, over_field(one, file), head_ms(file), words)


def begin_caption_cases():
    """Replies in a group where the first sight decides for a file, whose caption came in the fields of its BEGIN."""
    where = "In a group where the first sight decides for a file, "
    yield head_case(where + "a photo whose caption came in the fields of its BEGIN: a reply to the photo, or to a row "
                    "of its caption, quotes the label of the photo alone, and names the photo by its id, its author "
                    "and its time. A reply to a text quotes the text, as before.", MEMBERS,
                    [text(1, "B", -MINUTE, "Good morning"), photo(2, "A", 0),
                     in_begin(text(3, "A", 1, SEA), 2), in_begin(text(4, "A", 2, LOOK), 2)],
                    writes=[begin_reply(1, 1, "B", "Karim", "name", -MINUTE, "Good morning"),
                            begin_reply(2, 2, "A", "Lina", "name", 0, "Photo"),
                            begin_reply(3, 2, "A", "Lina", "name", 0, "Photo"),
                            begin_reply(4, 2, "A", "Lina", "name", 0, "Photo")])
    yield head_case(where + "a photo of ours whose caption went in the fields of its BEGIN: a reply to either is a "
                    "reply to our photo, quoted by its label.", MEMBERS,
                    [photo(1, "me", 0), in_begin(text(2, "me", 1, SEA), 1)],
                    writes=[begin_reply(1, 1, "me", "Sami", "you", 0, "Photo"),
                            begin_reply(2, 1, "me", "Sami", "you", 0, "Photo")])
    yield head_case(where + "an album whose caption came in the fields of the BEGIN of its last item: a reply to an "
                    "item, or to the caption, quotes the label of the album and names the item, the last one for the "
                    "caption.", MEMBERS,
                    [item(1, "A", 0, 0), item(2, "A", 1, 1), in_begin(text(3, "A", 2, SEA), 2)],
                    writes=[begin_reply(1, 1, "A", "Lina", "name", 0, "Album: 2 photos"),
                            begin_reply(2, 2, "A", "Lina", "name", 1, "Album: 2 photos"),
                            begin_reply(3, 2, "A", "Lina", "name", 1, "Album: 2 photos")])
    yield head_case(where + "a video forwarded with the line of its forward in the fields of its BEGIN: a reply to "
                    "the line is a reply to the video, quoted by its label.", MEMBERS,
                    [photo(1, "A", 0, kind="video"), in_begin(forwarded(2, "A", 1, "Someone", SEA), 1)],
                    writes=[begin_reply(1, 1, "A", "Lina", "name", 0, "Video"),
                            begin_reply(2, 1, "A", "Lina", "name", 0, "Video")])
    yield head_case(where + "a photo nobody confirmed, that a member relayed with its caption from the fields of its "
                    "BEGIN: a reply to either names nobody, quotes the label and carries the time of the photo.",
                    MEMBERS, [via(came(photo(1, "A", 0, confirmed=False), HOUR), "B"),
                              via(came(in_begin(text(2, "A", 1, SEA, confirmed=False), 1), HOUR), "B")],
                    writes=[begin_reply(1, 1, None, "", "message", 0, "Photo"),
                            begin_reply(2, 1, None, "", "message", 0, "Photo")])
    yield head_case(where + "a photo whose caption came as a text, as a client before this contract sends it, and one "
                    "whose caption came in the fields of its BEGIN: a reply to the first quotes its caption, as "
                    "before, and a reply to the other its label.", MEMBERS,
                    [photo(1, "A", 0), text(2, "A", 300, SEA), photo(3, "A", MINUTE),
                     in_begin(text(4, "A", MINUTE + 1, LOOK), 3)],
                    writes=[begin_reply(1, 1, "A", "Lina", "name", 0, SEA),
                            begin_reply(3, 3, "A", "Lina", "name", MINUTE, "Photo"),
                            begin_reply(4, 3, "A", "Lina", "name", MINUTE, "Photo")])


def wrong_begin_captions(all_cases):
    for one in all_cases:
        rows = {row["row"]: row for row in one["log"]}
        for ask in one["writes"]:
            says_ = begin_write(one, rows[ask["row"]])
            if says_ != ask:
                yield "%s\n  a reply to %s: the reference says %s" % (one["says"], ask["row"], json.dumps(says_))


def drafts():
    yield draft("A reply to a member.", "A", "Amina", "A", "Amina", "name")
    yield draft("A reply to a message of ours.", "me", "Yusuf", "me", "Yusuf", "you", ours=True)
    yield draft("A reply to a member without a name.", "A", "", "A", "", "message")
    yield draft("A reply to a message whose author is not confirmed.", None, "", None, "", "message")
    for word in UNKNOWN_WORDS:
        yield draft("A reply kept by an older version with the word %s: the tail next to it may be of an author nobody "
                    "confirmed." % json.dumps(word, ensure_ascii=False), "A", word, None, "", "message")
    yield draft("Such a word and no tail.", None, "Unknown", None, "", "message")
    yield draft("A reply of an older version to a message of ours, when we had no name.", "me", "Unknown", "me", "",
                "you", ours=True)
    for word in SELF_WORDS + LIKE_SELF_WORDS:
        yield draft("A reply kept with the word %s in place of a name: the key next to it stays."
                    % json.dumps(word, ensure_ascii=False), "A", word, "A", "", "message")
    yield draft("Such a word, over a message of ours.", "me", "You", "me", "", "you", ours=True)
    yield draft("Such a word and no tail.", None, "You", None, "", "message")


NINE = "The lesson is at nine"
TEN_NOW = "The lesson is at ten"
SEA_NOW = "The sea this evening"


def edited(row):
    return dict(row, edited=True)


def deleted(row):
    return dict(row, deleted=True)


def quoted(ms, author, words, shows, came, row_id=0, at=None, you=False):
    """A head as it came, the time of its reply, what its quote shows, the words of the "message" or of the "head", and
    whether the line over it says "You"."""
    return {"id": row_id, "ms": ms, "author": author, "words": words, "reply": None, "at": at, "shows": shows,
            "from": came, "you": you}


def edit_case(says_, log, quotes, group=True):
    return {"says": says_, "group": group, "log": log, "quotes": list(quotes)}


def edit_cases():
    for group in (True, False):
        where = "In a group" if group else "Between two people"
        yield edit_case(where + ", a text of ours edited after a reply to it: the quote says the words now, whether the "
                        "reply was written here (by its id), came from another device or stands a moment after it.",
                        [edited(text(1, "me", 0, TEN_NOW))],
                        [quoted(0, "me", NINE, TEN_NOW, "message", row_id=1, you=True),
                         quoted(0, "me", NINE, TEN_NOW, "message", you=True),
                         quoted(0, "me", NINE, TEN_NOW, "message", row_id=1, at=2 * SECOND, you=True)], group=group)
        yield edit_case(where + ", their text edited after a reply to it, ours or theirs.",
                        [text(1, "me", -MINUTE, LOOK), edited(text(2, "A", 0, TEN_NOW))],
                        [quoted(0, "A", NINE, TEN_NOW, "message", row_id=2),
                         quoted(0, "A", NINE, TEN_NOW, "message"),
                         quoted(-MINUTE, "me", LOOK, LOOK, "head", you=True)], group=group)
        yield edit_case(where + ", two devices date the edited text a few seconds apart: within the while of one "
                        "message it is the one quoted; further apart its words no longer name it, and the quote keeps "
                        "what it carries.",
                        [edited(text(2, "A", 0, TEN_NOW))],
                        [quoted(3 * SECOND, "A", NINE, TEN_NOW, "message"),
                         quoted(-SAME_TIME_MS, "A", NINE, TEN_NOW, "message"),
                         quoted(SAME_TIME_MS + 1, "A", NINE, NINE, "head")], group=group)
        yield edit_case(where + ", the caption of a photo edited: a quote of the caption says it now, a quote of the "
                        "photo by its label stays the label.",
                        [photo(2, "A", 0), edited(text(3, "A", 300, SEA_NOW))],
                        [quoted(0, "A", SEA, SEA_NOW, "message"), quoted(0, "A", SEA, SEA_NOW, "message", row_id=2),
                         quoted(0, "A", "Photo", "Photo", "head")], group=group)
        caption = text(4, "A", 1200, SEA_NOW) if group else album_caption(4, "A", 1200, SEA_NOW)
        yield edit_case(where + ", the caption of an album edited: a quote of the album says it now; one by the label "
                        "of the album or of an item keeps it.",
                        [item(2, "A", 0, 0), item(3, "A", 700, 1), edited(caption)],
                        [quoted(0, "A", SEA, SEA_NOW, "message"), quoted(0, "A", "Album: 2 photos", "Album: 2 photos",
                                                                          "head"),
                         quoted(700, "A", "Photo", "Photo", "head")], group=group)
    for group in (True, False):
        where = "In a group" if group else "Between two people"
        yield edit_case(where + ", the caption of a photo saved empty, which deletes it: the quote of the caption names "
                        "the photo by its label, without the old words.",
                        [photo(2, "A", 0), deleted(text(3, "A", 300, SEA))],
                        [quoted(0, "A", SEA, "Photo", "label"), quoted(0, "A", SEA, "Photo", "label", row_id=2)],
                        group=group)
        caption = text(4, "A", 1200, SEA) if group else album_caption(4, "A", 1200, SEA)
        yield edit_case(where + ", the caption of an album saved empty: the label of the album.",
                        [item(2, "A", 0, 0), item(3, "A", 700, 1), deleted(caption)],
                        [quoted(0, "A", SEA, "Album: 2 photos", "label")], group=group)
        yield edit_case(where + ", the text quoted was deleted: \"Deleted message\", as before.",
                        [deleted(text(1, "A", 0, NINE))],
                        [quoted(0, "A", NINE, None, "deleted"), quoted(0, "A", NINE, None, "deleted", row_id=1)],
                        group=group)
    yield edit_case("The caption of a video saved empty: the label of a video.",
                    [photo(2, "A", 0, kind="video"), deleted(text(3, "A", 300, SEA))],
                    [quoted(0, "A", SEA, "Video", "label")])
    yield edit_case("A photo that never had a caption here, and a text dated before it was deleted: the photo keeps the "
                    "words of the quote, which may be of the text.",
                    [deleted(text(1, "A", -MINUTE, LOOK)), photo(2, "A", 0)],
                    [quoted(0, "A", SEA, SEA, "head")])
    yield edit_case("Saved Messages (the tester's report of 11.12.2026): a note edited after a reply to it says the "
                    "words now.",
                    [edited(text(1, "me", 0, "Тест111"))],
                    [quoted(0, "me", "Тест1", "Тест111", "message", row_id=1, at=3 * SECOND, you=True)], group=False)
    yield edit_case("A text of ours never edited, dated near the head of a reply that came from elsewhere, and the quoted "
                    "one not here: the tail of our key and the time alone do not make the line over the quote say You; "
                    "its words do.",
                    [text(2, "me", 2 * SECOND, LOOK)],
                    [quoted(0, "me", NINE, NINE, "head"), quoted(0, "me", LOOK, LOOK, "head", you=True)])
    yield edit_case("A text never edited keeps the words of the quote, even when it is the only message of that author "
                    "then: the quoted one may not be here.",
                    [text(2, "A", 2 * SECOND, LOOK)],
                    [quoted(0, "A", NINE, NINE, "head")])
    yield edit_case("The quoted text is not here, and another of its author of that while was edited: a quote found by "
                    "the time and the author says its words, as the tap on it leads to it.",
                    [edited(text(2, "A", 2 * SECOND, TEN_NOW))],
                    [quoted(0, "A", NINE, TEN_NOW, "message")])
    yield edit_case("Edited back to the words it was quoted with: the same words.",
                    [edited(text(2, "A", 0, NINE))],
                    [quoted(0, "A", NINE, NINE, "head")])
    yield edit_case("A long text edited past the end of the quote cut short: the quote still says what it said.",
                    [edited(text(2, "A", 0, LONG + "And back home."))],
                    [quoted(0, "A", CUT, CUT, "head")])
    yield edit_case("A long text edited at its start: the words now, which the quote cuts as it cuts any.",
                    [edited(text(2, "A", 0, "Today. " + LONG))],
                    [quoted(0, "A", CUT, "Today. " + LONG, "message")])
    yield edit_case("Two members edited a message each at that time: the author the head names tells them apart.",
                    [edited(text(1, "A", 0, TEN_NOW)), edited(text(2, "B", 500, "Fine, at ten"))],
                    [quoted(0, "A", NINE, TEN_NOW, "message"), quoted(0, "B", "Fine", "Fine, at ten", "message")])
    yield edit_case("A file that is no picture keeps its name, and a text after it is no caption.",
                    [photo(2, "A", 0, kind="file", name="report.pdf"), edited(text(3, "A", 300, "Read it now"))],
                    [quoted(0, "A", "report.pdf", "report.pdf", "head")])
    yield edit_case("A message whose author nobody confirmed (the history of the group) keeps the words of the quote.",
                    [edited(text(1, "A", 0, TEN_NOW, confirmed=False))],
                    [quoted(0, "A", NINE, NINE, "head")])


def on_the_wire(says_, language, words_in, words, kind=None, photos=0, videos=0):
    case = {"says": says_, "language": language, "wordsIn": words_in, "words": words}
    if kind:
        case["kind"] = kind
    else:
        case.update(photos=photos, videos=videos)
    return case


def labels_on_the_wire():
    yield on_the_wire("A writer in German quotes a photo by the English label.", "de", "en", "Photo", "photo")
    yield on_the_wire("In Persian, a video.", "fa", "en", "Video", "video")
    yield on_the_wire("In Urdu, a voice message.", "ur", "en", "Voice message", "voice")
    yield on_the_wire("In Turkish, a sound.", "tr", "en", "Audio", "audio")
    yield on_the_wire("In Japanese, a file without a name.", "ja", "en", "File", "file")
    yield on_the_wire("In German, an album of photos.", "de", "en", "Album: 2 photos", photos=2)
    yield on_the_wire("In Persian, an album of a photo and a video.", "fa", "en", "Album: 1 photo, 1 video", photos=1,
                      videos=1)
    yield on_the_wire("In Russian, its own words.", "ru", "ru", "Фото", "photo")
    yield on_the_wire("In Arabic, its own words.", "ar", "ar", "رسالة صوتية", "voice")
    yield on_the_wire("In Chinese, its own words.", "zh", "zh", "相册：2 张照片", photos=2)
    yield on_the_wire("In English.", "en", "en", "Album: 3 videos", videos=3)


def wires():
    for tail, name in (("", ""), ("ABCDEF12", ""), ("ABCDEF12", "Amina")):
        wire = {"id": 7, "tail": tail, "ms": 1_795_000_000_000, "name": name, "words": LESSON}
        yield dict(wire, text=wire_of(wire))


def glue(letter, says_, android=(), desktop=(), ios=()):
    return {"letter": letter, "says": says_,
            "tests": {"android": list(android), "desktop": list(desktop), "ios": list(ios)}}


def glues():
    yield glue("cases", "Every case, on the rows the client itself keeps and folds.",
               android=["every_case_of_the_vectors"], desktop=["everyCaseOfTheVectors"],
               ios=["testEveryCaseOfTheVectors"])
    yield glue("reply",
               "The words are taken from the caption as the log shows it when the reply is begun; the id, the time and "
               "the tail of the key are those of the picture, the first item of an album.",
               android=["a_reply_names_the_picture_and_says_its_caption"],
               desktop=["aReplyNamesThePictureAndSaysItsCaption"], ios=["testAReplyNamesThePictureAndSaysItsCaption"])
    yield glue("light",
               "The tap brings the picture and its caption to the middle together and lights the whole bubble.",
               android=["the_tap_lights_the_bubble_that_shows_the_message"], desktop=["theWholeBubbleIsLit"],
               ios=["testTheWholeBubbleIsLit"])
    yield glue("heads",
               "Every case of the heads: a reply begun (its key, its name and, where a case says it, its time), what "
               "stands over the field, and what the quote shows, in a chat that shows all of its messages and in one "
               "whose message is not among those it shows.",
               android=["every_case_of_the_heads"], desktop=["everyCaseOfTheHeads"], ios=["testEveryCaseOfTheHeads"])
    yield glue("drafts", "Every draft of a reply, those of older versions with them.",
               android=["every_draft_of_the_heads"], desktop=["whomADraftNamesWhenItGoesOut"],
               ios=["testEveryDraftOfTheHeads"])
    yield glue("wire", "A head is written and read as it travels, and the words and the labels are the same.",
               android=["every_head_travels_as_it_is_written", "the_words_and_the_labels_of_the_heads"],
               desktop=["theHeadOfNobodyOnTheWire", "theWordsOfAnOlderVersionAreNobodysName",
                        "theWordsForUsAreNobodysName", "theLabelsOfFilesAndAlbums"],
               ios=["testEveryHeadTravelsAsItIsWritten", "testTheWordsAndTheLabelsOfTheHeads"])
    yield glue("again",
               "A quote says its author anew when the message it quotes comes, changes or has its author confirmed; "
               "its head stays as it came.",
               android=["a_quote_keeps_its_head_and_says_the_same_when_it_is_asked_again",
                        "a_quote_is_drawn_again_when_the_message_it_quotes_comes_or_changes"],
               desktop=["aQuoteSaysItsAuthorAnewWhenItsMessageComesOrChanges"],
               ios=["testAQuoteSaysItsAuthorAnewWhenItsMessageComesOrChanges",
                    "testAQuoteIsDrawnAgainWhenTheMessageItQuotesComesOrChanges"])
    yield glue("language",
               "A writer in a language other than those of wireLanguages quotes a file or an album by the English "
               "label (labelsOnTheWire) and shows the label of its own language on its screen.",
               desktop=["aWriterInAnotherLanguageQuotesAFileByTheEnglishLabel"],
               ios=["testAWriterInAnotherLanguageQuotesByTheEnglishLabel"])
    yield glue("forwards",
               "Every case of the forwards, on the rows the client keeps and folds: a text forwarded right after a "
               "picture stands on its own, and the plain caption a forward of a picture sends after it is its "
               "caption.",
               android=["every_case_of_the_forwards"], desktop=["everyCaseOfTheForwards"])
    yield glue("edits",
               "Every case of the edits on the rows the client keeps: the quote of each head shows the words now of "
               "the message it quotes, or those it carries; an edit that comes while the reply is on the screen draws "
               "its quote again.",
               android=["every_case_of_the_edits", "a_quote_says_the_words_now_once_its_message_is_edited_on_the_screen"],
               desktop=["everyCaseOfTheEdits", "aQuoteSaysTheWordsNowOnceItsMessageIsEdited",
                        "theTestersNoteInSavedMessagesQuotesItsEdit", "aHeadOfBeforeTheIdLostItsWordsFindsItsMessage"],
               ios=["testEveryCaseOfTheEdits", "testAQuoteSaysTheWordsNowOnceItsMessageIsEditedOnTheScreen",
                    "testTheTestersNoteInSavedMessagesQuotesItsEdit", "testThePreviewOfAChatQuotesTheWordsNow"])
    yield glue("relayed",
               "Every case of the rows that came by the history with the member that relayed each, on the rows the "
               "client keeps and folds: a picture and its words that nobody confirmed are one when they claim one "
               "author through one member (DESIGN-ngc-signed-history-sync.md section 13).",
               android=["every_case_of_the_relayed_rows"], ios=["testEveryCaseOfTheRelayedRows"])
    yield glue("late",
               "Every case of the late captions, on the rows the client keeps and folds as it stores them: a person's "
               "words stood at the second they say, before the picture they came right after, are its caption "
               "(docs/MESSAGE-TIME-AND-EDITS.md 2.4.4). The desktop stands every row of a person where it came, so "
               "such words stand after their picture there and the cases of \"cases\" hold them.",
               android=["every_case_of_the_late_captions"], ios=["testEveryCaseOfTheLateCaptions"])


def wrong_cases(all_cases):
    for one in all_cases:
        for row in one["log"]:
            # A forwarded text says so in its words, as every client reads it (tools/forwards).
            if row.get("forwarded") != (row["kind"] == "text" and row["words"].startswith(FORWARD_MARK) or None):
                yield "%s\n  row %s: forwarded is %s" % (one["says"], row["row"], row.get("forwarded"))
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


def wrong_heads(all_cases, all_drafts):
    for one in all_cases:
        rows = {row["row"]: row for row in one["log"]}
        for ask in one["writes"]:
            says_ = head_of(one, rows[ask["row"]]) + (over_field(one, rows[ask["row"]]),)
            if says_ != (ask["author"], ask["name"], ask["over"]):
                yield "%s\n  a reply to %s: the reference says %s" % (one["says"], ask["row"], says_)
            if "ms" in ask and ask["ms"] != head_ms(rows[ask["row"]]):
                yield "%s\n  a reply to %s carries %s: the reference says %s" % (one["says"], ask["row"], ask["ms"],
                                                                                head_ms(rows[ask["row"]]))
        for head in one["reads"]:
            says_ = over_quote(one, head)
            if says_ != (head["shows"], head["of"], head["said"]):
                yield "%s\n  the head %s: the reference says %s" % (one["says"], json.dumps(head), says_)
    for one in all_drafts:
        kept, out = one["kept"], sent_draft(one["kept"])
        over = "you" if kept["ours"] else "name" if out[1] else "message"
        if out + (over,) != (one["goesOut"]["author"], one["goesOut"]["name"], one["over"]):
            yield "%s\n  the draft: the reference says %s" % (one["says"], out + (over,))


def wrong_edits(all_edits):
    for one in all_edits:
        for head in one["quotes"]:
            came, words = words_now(one, head)
            if (came, words) != (head["from"], head["shows"]):
                yield "%s\n  the head %s: the reference says %s from the %s" % (one["says"], json.dumps(head), words,
                                                                              came)
            if you_over(one, head) != head["you"]:
                yield "%s\n  the head %s: the reference says You %s" % (one["says"], json.dumps(head),
                                                                       you_over(one, head))


def labels_of_android():
    res = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/res"
    for folder in ("values", "values-ru", "values-ar", "values-zh-rCN"):
        words = {word.get("name"): word for name in ("strings.xml", "strings_album.xml")
                 for word in ElementTree.parse(res / folder / name).getroot()}
        for key in ("media_label_photo", "media_label_video", "media_label_audio", "voice_message_label",
                    "chat_ft_generic_file"):
            yield is_file_label, words[key].text
        photos, videos = ([one.text.replace("%1$d", "5") for one in words[key]]
                          for key in ("album_photos", "album_videos"))
        both = [words["album_photos_videos"].text.replace("%1$s", one).replace("%2$s", other)
                for one, other in product(photos, videos)]
        for holds in photos + videos + both:
            yield is_album_label, words["album_words"].text.replace("%1$s", holds)


def labels_of_ios():
    for language in ("en", "ru", "ar", "zh"):
        body = (ROOT / "khandaq-ios/Antidote" / (language + ".lproj") / "Localizable.strings").read_text("utf-8")
        for key in ("media_label_photo", "media_label_video", "media_label_audio", "media_label_file",
                    "voice_message_label"):
            yield is_file_label, re.search('^"%s" = "(.*)";$' % key, body, re.MULTILINE).group(1)


def labels_of_the_desktop():
    for language in ("en", "ru", "ar", "zh_CN"):
        tree = ElementTree.parse(ROOT / "khandaq-desktop/translations" / (language + ".ts"))
        air = next(context for context in tree.getroot() if context.findtext("name") == "Air")
        words = {(one.findtext("source"), one.findtext("comment", "").split(":")[0]): one.find("translation")
                 for one in air.findall("message")}

        def said(source, comment):
            return source if language == "en" else words[source, comment].text

        def forms(source, comment):
            return [one.text.replace("%n", "5") for one in words[source, comment].findall("numerusform")]

        for source, comment in (("Voice message", "the name a voice note shows and a screen reader says"),
                                ("Video", "notification and band"), ("Photo", "notification and band")):
            yield is_file_label, said(source, comment)
        photos = forms("%n photo(s)", "what an album holds")
        videos = forms("%n video(s)", "what an album holds")
        both = [said("%1, %2", "what an album holds").replace("%1", one).replace("%2", other)
                for one, other in product(photos, videos)]
        opens = said("Album: %1", "an album of photos and videos in the list of chats, a reply and a notification")
        for holds in photos + videos + both:
            yield is_album_label, opens.replace("%1", holds)


def self_words_of_the_clients():
    """What each client shows for whoever uses it now: Android, iOS, the desktop."""
    res = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/res"
    for folder in ("values", "values-ru", "values-ar", "values-zh-rCN"):
        root = ElementTree.parse(res / folder / "strings.xml").getroot()
        yield next(word.text for word in root if word.get("name") == "chat_reply_self_name")
    for language in ("en", "ru", "ar", "zh"):
        body = (ROOT / "khandaq-ios/Antidote" / (language + ".lproj") / "Localizable.strings").read_text("utf-8")
        yield re.search('^"chat_reply_self_name" = "(.*)";$', body, re.MULTILINE).group(1)
    for language in ("ru", "ar", "zh_CN"):
        tree = ElementTree.parse(ROOT / "khandaq-desktop/translations" / (language + ".ts"))
        air = next(context for context in tree.getroot() if context.findtext("name") == "Air")
        yield next(one.findtext("translation") for one in air.findall("message") if one.findtext("source") == "You"
                   and one.findtext("comment", "").startswith("in the quote of a reply"))


def wrong_self_words():
    for word in self_words_of_the_clients():
        if word not in SELF_WORDS:
            yield "a client shows %s for whoever uses it: no such word in the list" % word


def wrong_labels_on_the_wire(all_labels):
    """Labels on the wire that are not those of the reference, or that a receiver of today would not read as one."""
    for case in all_labels:
        words = label_on_the_wire(case["language"], case.get("kind"), case.get("photos", 0), case.get("videos", 0))
        if (case["wordsIn"], case["words"]) != (wire_language(case["language"]), words):
            yield "%s\n  on the wire: the reference says %s in %s" % (case["says"], words,
                                                                     wire_language(case["language"]))
        if not (is_file_label(case["words"]) if "kind" in case else is_album_label(case["words"])):
            yield "%s\n  %s is no label a receiver reads" % (case["says"], case["words"])


def wrong_labels():
    """Labels that the clients write now and the lists do not have, and words that are no label to us and are one."""
    for client in (labels_of_android, labels_of_ios, labels_of_the_desktop):
        for is_label, words in client():
            if not is_label(words):
                yield "%s: no label for %s" % (client.__name__, words)
    for words in NO_LABELS:
        if is_file_label(words) or is_album_label(words):
            yield "a label: %s" % words


def missing_tests(all_glue):
    for client, names in TEST_FILES.items():
        body = "".join((ROOT / name).read_text(encoding="utf-8") for name in names)
        for one in all_glue:
            for test in one["tests"][client]:
                if "%s(" % test not in body:
                    yield "%s: no test %s in %s" % (one["letter"], test, ", ".join(names))


def main(argv):
    check = "--check" in argv
    files = [a for a in argv[1:] if not a.startswith("--")] or [str(Path(__file__).with_name("reply_vectors.json"))]
    all_cases, all_heads, all_drafts, all_glue = list(cases()), list(head_cases()), list(drafts()), list(glues())
    all_forwards, all_relayed, all_late = list(forward_cases()), list(relayed_cases()), list(late_cases())
    all_labels, all_edits = list(labels_on_the_wire()), list(edit_cases())
    all_begin = list(begin_caption_cases())
    wrong = (list(wrong_cases(all_cases + all_forwards + all_relayed + all_late))
             + list(wrong_late(all_late)) + list(wrong_heads(all_heads, all_drafts))
             + list(wrong_begin_captions(all_begin))
             + list(wrong_edits(all_edits))
             + list(wrong_labels()) + list(wrong_labels_on_the_wire(all_labels)) + list(wrong_self_words())
             + list(missing_tests(all_glue)))
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    labels = {"files": FILE_LABELS,
              "albums": [words for label in ALBUM_LABELS for words in album_labels(label, "5")]
                        + ["Album: 12 photos", "ألبوم: ٥ صور"],
              "words": NO_LABELS}
    body = json.dumps({"rule": "design/DESIGN.md, \"Replies, forwards, reactions\"", "captionMs": CAPTION_MS,
                       "sameTimeMs": SAME_TIME_MS, "sameWordsMs": SAME_WORDS_MS, "cases": all_cases,
                       "forwards": all_forwards, "relayed": all_relayed, "late": all_late,
                       "heads": {"unknownWords": UNKNOWN_WORDS, "selfWords": SELF_WORDS, "fileLabels": labels,
                                 "cases": all_heads, "drafts": all_drafts, "wires": list(wires()),
                                 "wireLanguages": WIRE_LANGUAGES, "labelsOnTheWire": all_labels,
                                 "beginCaptions": all_begin},
                       "edits": {"rule": "docs/MESSAGE-TIME-AND-EDITS.md section 6", "cases": all_edits},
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
