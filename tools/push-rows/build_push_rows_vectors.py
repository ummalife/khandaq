#!/usr/bin/env python3
"""The shared cases of docs/PUSH_PREVIEWS.md, "A text's preview in its chat" (task 57): the row a text's preview puts
into its chat before the text comes over Tox, and the text that takes that row. A reference implementation, the
cases, and push_rows_vectors.json, which the tests of the phones read.

    python3 -I build_push_rows_vectors.py [--check] [FILE]    FILE: push_rows_vectors.json next to this script

"cut" cases take a preview's b and the bytes of its plaintext and say whether its row counts as cut. "time" cases take
a preview's ts and the moment it came and say the time of its row and whether it is too old to put one. "words" cases
take a row from a push and a text that came over Tox (as it came, and as the chat shows it) and say whether the text
takes the row by its words. "events" cases run one person's chat through pushes, texts over Tox, deletes, reads and
sweeps, and say what each does and the rows of the chat after it, in the chat's order. A "delete" step is a delete for
everyone from the sender (packet 187): it takes away what holds its hash, and its key counts as taken.

What a case comes to is written by hand and must be what the reference says. Standard library only.
"""
import json
import sys
import unicodedata
from pathlib import Path

HERE = Path(__file__).resolve().parent

RULE = "docs/PUSH_PREVIEWS.md"
SECTION = "A text's preview in its chat"

# The sender cuts b at 140 characters, or shorter so that the plaintext fits 900 bytes (PUSH_PREVIEWS.md, "Over 900
# bytes"). A row counts as cut when b has 140 characters, or when its plaintext has more than 836 bytes: within 64
# bytes of the limit, where a cut for the bytes may have happened.
CHARACTERS = 140
CUT_BYTES = 836
# A preview older than 48 hours by its ts puts no row (PUSH_PREVIEWS.md, "Both").
STALE_MS = 48 * 3600 * 1000
# The keys taken are kept 49 hours: the 48 hours of ts and an hour for clocks that differ.
MARK_MS = 49 * 3600 * 1000
# A row from a push still not taken this long after a later text of its sender came over Tox goes.
ORPHAN_MS = 2 * 60 * 1000
# The most previews that wait for their chat; the oldest goes first.
MAX_KEPT = 128

# What a preview does: puts a row, or puts none because it is older than 48 hours, says nothing, names a text the
# chat holds, names a key taken in the last 49 hours, or (without h) says what a text that came over Tox said.
PREVIEW_OUTCOMES = ("row", "stale", "empty", "held", "marked", "came")
# What a text that comes over Tox does: takes a row from a push by its hash or by its words, is a new row, or is a copy
# of a text the chat holds (today's path: its receipt goes, nothing else).
TEXT_OUTCOMES = ("hash", "words", "new", "copy")
# What a delete for everyone does: takes a row away, or finds none (it came before what it deletes).
DELETE_OUTCOMES = ("gone", "none")
WHO = ("push", "tox", "own")
STEPS = ("push", "text", "own", "delete", "read", "sweep", "repeat")

# The clients whose tests read these cases.
CLIENTS = ("android", "ios")


# ---------------------------------------------------------------------------------------------------------------
# The reference.


def _joins(cp):
    """A code point that belongs to the character before it."""
    return (unicodedata.category(cp) in ("Mn", "Me") or cp in ("\u200d", "\ufe0f")
            or 0x1F3FB <= ord(cp) <= 0x1F3FF)


def _regional(cp):
    return 0x1F1E6 <= ord(cp) <= 0x1F1FF


def characters(text):
    """The user-perceived characters of text, as far as these cases need them: a code point with the marks, the
    variation selector, the skin tone and the joined code points after it; CR LF; a pair of regional indicators."""
    out = []
    i = 0
    while i < len(text):
        start = i
        cp = text[i]
        i += 1
        if cp == "\r" and i < len(text) and text[i] == "\n":
            i += 1
        elif _regional(cp) and i < len(text) and _regional(text[i]):
            i += 1
        while i < len(text) and (_joins(text[i]) or text[i - 1] == "\u200d"):
            i += 1
        out.append(text[start:i])
    return out


def first(text, count):
    return "".join(characters(text)[:count])


def trim(text):
    """As Java's String.trim: what is at most U+0020 at either end goes (the cases keep to spaces, tabs and lines,
    which Swift's whitespacesAndNewlines trims the same)."""
    start, end = 0, len(text)
    while start < end and ord(text[start]) <= 0x20:
        start += 1
    while end > start and ord(text[end - 1]) <= 0x20:
        end -= 1
    return text[start:end]


def one_line(text):
    """CR LF, LF and CR each as a space, then trimmed (PUSH_PREVIEWS.md, "A preview without h")."""
    return trim(text.replace("\r\n", " ").replace("\n", " ").replace("\r", " "))


def words(text):
    """What a text that came over Tox says, as a sender cuts its preview: its first 140 characters, trimmed first as
    the sender trims a preview's text, on one line."""
    return one_line(first(trim(text), CHARACTERS))


def is_cut(b, plaintext_bytes):
    return len(characters(b)) >= CHARACTERS or plaintext_bytes > CUT_BYTES


def row_time(ts, came):
    """The time of a row from a push: never later than it came (MESSAGE-TIME-AND-EDITS.md 2.4)."""
    return min(ts * 1000, came)


def is_stale(ts, came):
    return ts * 1000 < came - STALE_MS


def takes(b, cut, text, shown):
    """Whether a text that came over Tox takes a row from a push of its sender by its words: what the row says on one
    line is what the text says (cut: its start), the text as it came or as the chat shows it."""
    said = one_line(b)
    if not said:
        return False
    for t in (shown, text):
        if t is None:
            continue
        w = words(t)
        if (w.startswith(said) if cut else w == said):
            return True
    return False


def word_key(sender, said):
    return "w:" + sender + "\n" + said


class Chat:
    """One person's chat and the keys its profile took in the last 49 hours, as the rule sees them."""

    def __init__(self, sender):
        self.sender = sender
        self.rows = []
        self.marks = {}

    def marked(self, key, at):
        taken = self.marks.get(key)
        return taken is not None and at - taken < MARK_MS

    def waiting(self):
        return sorted((r for r in self.rows if r["who"] == "push"), key=lambda r: (r["time"], r["arrival"]))

    def push(self, pid, h, b, ts, plaintext_bytes, at):
        if is_stale(ts, at):
            return "stale"
        if not b or not one_line(b):
            return "empty"
        hash_ = h[2:] if h else None
        key = ("t:" + hash_) if hash_ else ("p:" + pid)
        outcome = None
        if hash_:
            if any(r["hash"] == hash_ for r in self.rows):
                outcome = "held"
            elif self.marked(key, at):
                outcome = "marked"
        elif self.marked(key, at):
            outcome = "marked"
        elif self.marked(word_key(self.sender, one_line(b)), at):
            # A text that came over Tox said it: the mark is used up, so that the next preview saying the same is a
            # row again.
            del self.marks[word_key(self.sender, one_line(b))]
            outcome = "came"
        if outcome is None:
            self.rows.append({"who": "push", "text": b, "cut": is_cut(b, plaintext_bytes), "hash": hash_,
                              "time": row_time(ts, at), "arrival": at, "unread": True})
            outcome = "row"
        self.marks[key] = at
        return outcome

    def text(self, hash_, text, shown, second, at):
        row = None
        how = None
        if hash_:
            if any(r["hash"] == hash_ and r["who"] != "push" for r in self.rows):
                return "copy"
            row = next((r for r in self.waiting() if r["hash"] == hash_), None)
            how = "hash" if row else None
        if row is None:
            row = next((r for r in self.waiting() if takes(r["text"], r["cut"], text, shown)), None)
            how = "words" if row else None
        if row is not None:
            # It keeps whether it was read; it stands as if it had just come.
            row.update({"who": "tox", "text": text, "hash": hash_, "time": second * 1000, "arrival": at})
            row.pop("cut", None)
        else:
            self.rows.append({"who": "tox", "text": text, "hash": hash_, "time": second * 1000, "arrival": at,
                              "unread": True})
            how = "new"
        if hash_:
            self.marks["t:" + hash_] = at
        for t in (shown, text):
            if t is not None and words(t):
                self.marks[word_key(self.sender, words(t))] = at
        return how

    def own(self, hash_, text, second, at):
        self.rows.append({"who": "own", "text": text, "hash": hash_, "time": second * 1000, "arrival": at,
                          "unread": False})

    def delete(self, hash_, at):
        """A delete for everyone from the sender: what holds its hash goes, and its key counts as taken, so that a
        preview that comes after it puts nothing, also when it came before the preview."""
        before = len(self.rows)
        self.rows = [r for r in self.rows if not (r["who"] != "own" and r["hash"] == hash_)]
        self.marks["t:" + hash_] = at
        return "gone" if len(self.rows) < before else "none"

    def read(self):
        for r in self.rows:
            r["unread"] = False

    def sweep(self, at):
        came = [r for r in self.rows if r["who"] == "tox"]
        self.rows = [r for r in self.rows
                     if not (r["who"] == "push"
                             and any(x["time"] > r["time"] and x["arrival"] + ORPHAN_MS <= at for x in came))]
        self.marks = {k: t for k, t in self.marks.items() if at - t < MARK_MS}

    def shown(self):
        out = []
        for r in sorted(self.rows, key=lambda r: (r["time"], r["arrival"])):
            row = {"who": r["who"], "text": r["text"], "hash": r["hash"], "unread": r["unread"]}
            if r["who"] == "push":
                row["cut"] = r["cut"]
            out.append(row)
        return out

    def anchor(self):
        """The hash a read receipt of this chat may name: the newest text of theirs that came over Tox. A row from a
        push never is one."""
        theirs = [r for r in self.shown() if r["who"] == "tox" and r["hash"]]
        return theirs[-1]["hash"] if theirs else None


def run(case):
    """Each step of an events case through the reference: what it does, the rows after it and the anchor."""
    chat = Chat(case["sender"])
    for step in case["steps"]:
        kind = step["do"]
        if kind == "push":
            got = chat.push(step["pid"], step.get("h"), step.get("b"), step["ts"], step["bytes"], step["at"])
        elif kind == "text":
            got = chat.text(step.get("hash"), step["text"], step.get("shown"), step["second"], step["at"])
        elif kind == "own":
            chat.own(step["hash"], step["text"], step["second"], step["at"])
            got = None
        elif kind == "delete":
            got = chat.delete(step["hash"], step["at"])
        elif kind == "read":
            chat.read()
            got = None
        elif kind == "sweep":
            chat.sweep(step["at"])
            got = None
        else:
            got = None
        yield step, got, chat.shown(), chat.anchor()


# ---------------------------------------------------------------------------------------------------------------
# The cases.

SENDER = "5E" * 32
H1 = "1A" * 32
H2 = "2B" * 32
H3 = "3C" * 32
H9 = "9F" * 32
P1 = "0f" * 16
P2 = "1e" * 16
P3 = "2d" * 16
# 2027-01-01T00:00:00Z, and a preview that came 30 seconds after the text it tells of was written.
S0 = 1798761600
A0 = S0 * 1000 + 30_000
MINUTE = 60_000
HOUR = 3600 * 1000
# U+1D49C, one character of 4 bytes.
SCRIPT_A = "\U0001D49C"
FAMILY = "\U0001F468\u200d\U0001F469\u200d\U0001F467"
FLAG = "\U0001F1F9\U0001F1F7"
LONG = ("Peace be upon you. The road was closed after the rain, so we went round by the old bridge and will be "
        "late for dinner; keep the plates warm and do not wait for us, we will call from the station.")


def cut_cases():
    return [
        {"name": "a short text is whole", "b": "Peace be upon you", "bytes": 92, "cut": False},
        {"name": "139 characters are whole", "b": "a" * 139, "bytes": 214, "cut": False},
        {"name": "140 characters are cut", "b": "a" * 140, "bytes": 215, "cut": True},
        {"name": "140 characters of 4 bytes are cut by their count", "b": SCRIPT_A * 140, "bytes": 635,
         "cut": True},
        {"name": "a text cut for the bytes is cut", "b": SCRIPT_A * 76, "bytes": 899, "cut": True},
        {"name": "836 bytes are whole", "b": "b" * 100, "bytes": 836, "cut": False},
        {"name": "837 bytes are cut", "b": "b" * 100, "bytes": 837, "cut": True},
        {"name": "a family emoji is one character", "b": "a" * 139 + FAMILY, "bytes": 232, "cut": True},
        {"name": "a family emoji at 139 characters is whole", "b": "a" * 138 + FAMILY, "bytes": 231,
         "cut": False},
        {"name": "a flag is one character", "b": "a" * 139 + FLAG, "bytes": 222, "cut": True},
        {"name": "a letter with its mark is one character", "b": "a" * 138 + "e\u0301", "bytes": 216,
         "cut": False},
    ]


def time_cases():
    return [
        {"name": "a preview of a text written before it came stands at its ts", "ts": S0, "came": A0,
         "time": S0 * 1000, "stale": False},
        {"name": "a sender whose clock runs ahead stands when it came", "ts": S0 + 300, "came": A0,
         "time": A0, "stale": False},
        {"name": "48 hours old is not stale", "ts": S0, "came": S0 * 1000 + STALE_MS, "time": S0 * 1000,
         "stale": False},
        {"name": "a second over 48 hours is stale", "ts": S0, "came": S0 * 1000 + STALE_MS + 1000,
         "time": S0 * 1000, "stale": True},
    ]


def words_cases():
    return [
        {"name": "the same words", "b": "See you at six", "cut": False, "text": "See you at six",
         "takes": True},
        {"name": "more words do not take a whole row", "b": "See you", "cut": False, "text": "See you at six",
         "takes": False},
        {"name": "another case does not take it", "b": "see you at six", "cut": False, "text": "See you at six",
         "takes": False},
        {"name": "lines are spaces", "b": "Wake  test\none ", "cut": False, "text": "Wake  test\r\none",
         "takes": True},
        {"name": "spaces around the text", "b": "See you at six", "cut": False, "text": "  See you at six \n",
         "takes": True},
        {"name": "a cut row is the start of the text", "b": first(LONG, 140), "cut": True, "text": LONG,
         "takes": True},
        {"name": "a cut row with another start", "b": first(LONG, 139) + "!", "cut": True, "text": LONG,
         "takes": False},
        {"name": "a row cut for the bytes", "b": SCRIPT_A * 76, "cut": True, "text": SCRIPT_A * 150 + " end",
         "takes": True},
        {"name": "a whole row of 100 characters of 4 bytes", "b": SCRIPT_A * 100, "cut": False,
         "text": SCRIPT_A * 100, "takes": True},
        {"name": "what the chat shows takes it", "b": "Yes, at noon", "cut": False,
         "text": "> Lunch tomorrow?\nYes, at noon", "shown": "Yes, at noon", "takes": True},
        {"name": "the text as it came takes it", "b": "> Lunch tomorrow? Yes, at noon", "cut": False,
         "text": "> Lunch tomorrow?\nYes, at noon", "shown": "Yes, at noon", "takes": True},
        {"name": "a row that says nothing on its line", "b": " \n ", "cut": False, "text": " \n ",
         "takes": False},
    ]


def push(pid, h, b, ts, at, nbytes=None, outcome="row"):
    step = {"do": "push", "pid": pid, "b": b, "ts": ts, "at": at,
            "bytes": nbytes if nbytes is not None else 80 + len(b.encode("utf-8")), "outcome": outcome}
    if h:
        step["h"] = h
    return step


def text(hash_, t, second, at, outcome, shown=None):
    step = {"do": "text", "text": t, "second": second, "at": at, "outcome": outcome}
    if hash_:
        step["hash"] = hash_
    if shown is not None:
        step["shown"] = shown
    return step


def row(who, t, hash_, unread, cut=None):
    out = {"who": who, "text": t, "hash": hash_, "unread": unread}
    if who == "push":
        out["cut"] = bool(cut)
    return out


def with_rows(step, rows, anchor=None):
    step["rows"] = rows
    step["anchor"] = anchor
    return step


def event_cases():
    six = "See you at six"
    cases = []

    def case(name, steps):
        cases.append({"name": name, "sender": SENDER, "steps": steps})

    case("a text a push told of takes its row by its hash", [
        with_rows(push(P1, "t:" + H1, six, S0, A0), [row("push", six, H1, True, False)]),
        with_rows(text(H1, six, S0, A0 + MINUTE, "hash"), [row("tox", six, H1, True)], H1),
    ])
    case("a row read before its text came stays read", [
        with_rows(push(P1, "t:" + H1, six, S0, A0), [row("push", six, H1, True, False)]),
        with_rows({"do": "read"}, [row("push", six, H1, False, False)]),
        with_rows(text(H1, six, S0, A0 + MINUTE, "hash"), [row("tox", six, H1, False)], H1),
    ])
    case("a push after its text puts nothing", [
        with_rows(text(H1, six, S0, A0, "new"), [row("tox", six, H1, True)], H1),
        with_rows(push(P1, "t:" + H1, six, S0, A0 + MINUTE, outcome="held"), [row("tox", six, H1, True)], H1),
    ])
    case("a push after its text was deleted puts nothing", [
        with_rows(text(H1, six, S0, A0, "new"), [row("tox", six, H1, True)], H1),
        with_rows({"do": "delete", "hash": H1, "at": A0 + 30_000, "outcome": "gone"}, []),
        with_rows(push(P1, "t:" + H1, six, S0, A0 + MINUTE, outcome="marked"), []),
    ])
    case("the relay sends a preview again", [
        with_rows(push(P1, "t:" + H1, six, S0, A0), [row("push", six, H1, True, False)]),
        with_rows(push(P1, "t:" + H1, six, S0, A0 + 6 * HOUR, outcome="held"), [row("push", six, H1, True, False)]),
        with_rows(push(P2, None, "On my way", S0 + 60, A0 + 6 * HOUR + MINUTE),
                  [row("push", six, H1, True, False), row("push", "On my way", None, True, False)]),
        with_rows(push(P2, None, "On my way", S0 + 60, A0 + 12 * HOUR, outcome="marked"),
                  [row("push", six, H1, True, False), row("push", "On my way", None, True, False)]),
    ])
    case("a silent repeat puts nothing", [
        with_rows(push(P1, "t:" + H1, six, S0, A0), [row("push", six, H1, True, False)]),
        with_rows({"do": "repeat"}, [row("push", six, H1, True, False)]),
    ])
    case("a text without h takes its row by its words", [
        with_rows(push(P1, None, "On my way", S0, A0), [row("push", "On my way", None, True, False)]),
        with_rows(text(H2, "On my way", S0, A0 + MINUTE, "words"), [row("tox", "On my way", H2, True)], H2),
    ])
    case("two texts with the same words take their rows oldest first", [
        with_rows(push(P1, None, "ok", S0, A0), [row("push", "ok", None, True, False)]),
        with_rows(push(P2, None, "ok", S0 + 5, A0 + 5000),
                  [row("push", "ok", None, True, False), row("push", "ok", None, True, False)]),
        with_rows({"do": "read"}, [row("push", "ok", None, False, False), row("push", "ok", None, False, False)]),
        with_rows(text(H1, "ok", S0, A0 + MINUTE, "words"),
                  [row("tox", "ok", H1, False), row("push", "ok", None, False, False)], H1),
        with_rows(text(H2, "ok", S0 + 5, A0 + MINUTE + 1000, "words"),
                  [row("tox", "ok", H1, False), row("tox", "ok", H2, False)], H2),
    ])
    case("a text sent again under another hash takes its row by its words", [
        with_rows(push(P1, "t:" + H1, "Dinner at seven", S0, A0), [row("push", "Dinner at seven", H1, True, False)]),
        with_rows(text(H9, "Dinner at seven", S0 + 40, A0 + MINUTE, "words"),
                  [row("tox", "Dinner at seven", H9, True)], H9),
    ])
    case("a cut row is taken by its whole text", [
        with_rows(push(P1, None, first(LONG, 140), S0, A0), [row("push", first(LONG, 140), None, True, True)]),
        with_rows(text(H1, LONG, S0, A0 + MINUTE, "words"), [row("tox", LONG, H1, True)], H1),
    ])
    case("a text with a quote takes its row by what the chat shows", [
        with_rows(push(P1, None, "Yes, at noon", S0, A0), [row("push", "Yes, at noon", None, True, False)]),
        with_rows(text(H1, "> Lunch tomorrow?\nYes, at noon", S0, A0 + MINUTE, "words", shown="Yes, at noon"),
                  [row("tox", "> Lunch tomorrow?\nYes, at noon", H1, True)], H1),
    ])
    case("the parts of one second keep their order", [
        with_rows(push(P1, "t:" + H3, "and the third part", S0, A0),
                  [row("push", "and the third part", H3, True, False)]),
        with_rows(text(H1, "The first part", S0, A0 + MINUTE, "new"),
                  [row("push", "and the third part", H3, True, False), row("tox", "The first part", H1, True)], H1),
        with_rows(text(H2, "the second part", S0, A0 + MINUTE + 200, "new"),
                  [row("push", "and the third part", H3, True, False), row("tox", "The first part", H1, True),
                   row("tox", "the second part", H2, True)], H2),
        with_rows(text(H3, "and the third part", S0, A0 + MINUTE + 400, "hash"),
                  [row("tox", "The first part", H1, True), row("tox", "the second part", H2, True),
                   row("tox", "and the third part", H3, True)], H3),
    ])
    case("a row whose text does not come goes two minutes after a later text", [
        with_rows(push(P1, "t:" + H1, "Wait for me", S0, A0), [row("push", "Wait for me", H1, True, False)]),
        with_rows(text(H2, "Never mind", S0 + 60, A0 + MINUTE, "new"),
                  [row("push", "Wait for me", H1, True, False), row("tox", "Never mind", H2, True)], H2),
        with_rows({"do": "sweep", "at": A0 + MINUTE + ORPHAN_MS - 1},
                  [row("push", "Wait for me", H1, True, False), row("tox", "Never mind", H2, True)], H2),
        with_rows({"do": "sweep", "at": A0 + MINUTE + ORPHAN_MS}, [row("tox", "Never mind", H2, True)], H2),
    ])
    case("an earlier text leaves a row", [
        with_rows(push(P1, "t:" + H2, "Later words", S0 + 60, A0 + MINUTE),
                  [row("push", "Later words", H2, True, False)]),
        with_rows(text(H1, "Earlier words", S0, A0 + 2 * MINUTE, "new"),
                  [row("tox", "Earlier words", H1, True), row("push", "Later words", H2, True, False)], H1),
        with_rows({"do": "sweep", "at": A0 + 30 * MINUTE},
                  [row("tox", "Earlier words", H1, True), row("push", "Later words", H2, True, False)], H1),
    ])
    case("a stale preview puts nothing", [
        with_rows(push(P1, "t:" + H1, six, S0, S0 * 1000 + STALE_MS + 1000, outcome="stale"), []),
    ])
    case("a preview that says nothing puts nothing", [
        with_rows(push(P1, "t:" + H1, "  \n ", S0, A0, outcome="empty"), []),
    ])
    case("a delete for everyone takes a row away", [
        with_rows(push(P1, "t:" + H1, six, S0, A0), [row("push", six, H1, True, False)]),
        with_rows({"do": "delete", "hash": H1, "at": A0 + HOUR, "outcome": "gone"}, []),
        with_rows(push(P1, "t:" + H1, six, S0, A0 + 7 * HOUR, outcome="marked"), []),
    ])
    case("a delete for everyone that comes before its preview leaves nothing to put", [
        with_rows({"do": "delete", "hash": H1, "at": A0, "outcome": "none"}, []),
        with_rows(push(P1, "t:" + H1, six, S0, A0 + HOUR, outcome="marked"), []),
        with_rows(push(P2, None, "On my way", S0 + 60, A0 + HOUR + MINUTE),
                  [row("push", "On my way", None, True, False)]),
    ])
    case("a late preview without h of a text that came puts nothing once", [
        with_rows(text(H1, "On my way", S0, A0, "new"), [row("tox", "On my way", H1, True)], H1),
        with_rows(push(P1, None, "On my way", S0, A0 + 30_000, outcome="came"), [row("tox", "On my way", H1, True)],
                  H1),
        with_rows(push(P2, None, "On my way", S0 + 90, A0 + 2 * MINUTE),
                  [row("tox", "On my way", H1, True), row("push", "On my way", None, True, False)], H1),
        with_rows(text(H2, "On my way", S0 + 90, A0 + 3 * MINUTE, "words"),
                  [row("tox", "On my way", H1, True), row("tox", "On my way", H2, True)], H2),
    ])
    case("a key taken less than 49 hours ago counts", [
        with_rows(text(H1, six, S0, A0, "new"), [row("tox", six, H1, True)], H1),
        with_rows({"do": "delete", "hash": H1, "at": A0, "outcome": "gone"}, []),
        with_rows({"do": "sweep", "at": A0 + MARK_MS - 1}, []),
        with_rows(push(P1, "t:" + H1, six, S0 + 2 * 3600, A0 + MARK_MS - 1, outcome="marked"), []),
    ])
    case("a key taken 49 hours ago no longer counts", [
        with_rows(text(H1, six, S0, A0, "new"), [row("tox", six, H1, True)], H1),
        with_rows({"do": "delete", "hash": H1, "at": A0, "outcome": "gone"}, []),
        with_rows({"do": "sweep", "at": A0 + MARK_MS}, []),
        with_rows(push(P1, "t:" + H1, six, S0 + 2 * 3600, A0 + MARK_MS), [row("push", six, H1, True, False)]),
    ])
    case("a text of ours with its hash", [
        {"do": "own", "hash": H1, "text": "Hello", "second": S0, "at": A0, "rows": [row("own", "Hello", H1, False)],
         "anchor": None},
        with_rows(push(P1, "t:" + H1, "Hello", S0, A0 + MINUTE, outcome="held"), [row("own", "Hello", H1, False)]),
    ])
    case("a copy that comes again is today's copy", [
        with_rows(text(H1, six, S0, A0, "new"), [row("tox", six, H1, True)], H1),
        with_rows(text(H1, six, S0 + 7, A0 + MINUTE, "copy"), [row("tox", six, H1, True)], H1),
    ])
    case("a text that matches no row is a new row and the row waits", [
        with_rows(push(P1, None, "Are you home?", S0, A0), [row("push", "Are you home?", None, True, False)]),
        with_rows(text(H1, "Are you there?", S0, A0 + MINUTE, "new"),
                  [row("push", "Are you home?", None, True, False), row("tox", "Are you there?", H1, True)], H1),
    ])
    return cases


# ---------------------------------------------------------------------------------------------------------------
# Every case against the reference.


def wrong_cases(cases):
    for case in cases["cut"]:
        if is_cut(case["b"], case["bytes"]) != case["cut"]:
            yield "cut %r: the reference says %r" % (case["name"], not case["cut"])
    for case in cases["time"]:
        got = (row_time(case["ts"], case["came"]), is_stale(case["ts"], case["came"]))
        if got != (case["time"], case["stale"]):
            yield "time %r: the reference says %r" % (case["name"], got)
    for case in cases["words"]:
        got = takes(case["b"], case["cut"], case["text"], case.get("shown"))
        if got != case["takes"]:
            yield "words %r: the reference says %r" % (case["name"], got)
        if case["cut"] is False and is_cut(case["b"], 0):
            yield "words %r: a row of 140 characters is cut" % case["name"]
    for case in cases["events"]:
        for i, (step, got, rows, anchor) in enumerate(run(case)):
            where = "events %r step %d (%s)" % (case["name"], i + 1, step["do"])
            if step["do"] not in STEPS:
                yield "%s: no such step" % where
            if step.get("outcome") != got:
                yield "%s: the reference says %r, the case %r" % (where, got, step.get("outcome"))
            if step["do"] == "push" and got not in PREVIEW_OUTCOMES:
                yield "%s: %r is no outcome of a preview" % (where, got)
            if step["do"] == "text" and got not in TEXT_OUTCOMES:
                yield "%s: %r is no outcome of a text" % (where, got)
            if step["do"] == "delete" and got not in DELETE_OUTCOMES:
                yield "%s: %r is no outcome of a delete" % (where, got)
            if rows != step["rows"]:
                yield "%s: the reference leaves %r, the case %r" % (where, rows, step["rows"])
            if anchor != step["anchor"]:
                yield "%s: the reference anchors %r, the case %r" % (where, anchor, step["anchor"])
    names = [case["name"] for section in cases.values() for case in section]
    for name in sorted(set(name for name in names if names.count(name) > 1)):
        yield "the name %r is taken twice" % name
    for section in cases.values():
        for case in section:
            for value in _strings(case):
                if any(0x00 < ord(c) < 0x20 and c not in "\t\r\n" for c in value):
                    yield "%r: a control character the clients trim differently" % case["name"]


def _strings(value):
    if isinstance(value, str):
        yield value
    elif isinstance(value, dict):
        for v in value.values():
            yield from _strings(v)
    elif isinstance(value, list):
        for v in value:
            yield from _strings(v)


def build():
    return {
        "contract": RULE,
        "section": SECTION,
        "version": 1,
        "characters": CHARACTERS,
        "cutBytes": CUT_BYTES,
        "staleMs": STALE_MS,
        "markMs": MARK_MS,
        "orphanMs": ORPHAN_MS,
        "maxKept": MAX_KEPT,
        "clients": list(CLIENTS),
        "cases": {"cut": cut_cases(), "time": time_cases(), "words": words_cases(), "events": event_cases()},
    }


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "push_rows_vectors.json"
    vectors = build()
    wrong = list(wrong_cases(vectors["cases"]))
    if wrong:
        sys.exit("\n".join(wrong))
    count = sum(len(section) for section in vectors["cases"].values())
    text_ = json.dumps(vectors, ensure_ascii=False, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text_:
            sys.exit("%s: not as made; run build_push_rows_vectors.py" % path)
        print("%s: as made, %d cases" % (path, count))
        return
    path.write_text(text_, encoding="utf-8", newline="\n")
    print("%s: %d cases" % (path, count))


if __name__ == "__main__":
    main(sys.argv)
