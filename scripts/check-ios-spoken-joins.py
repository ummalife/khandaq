#!/usr/bin/env python3
"""KHANDAQ gate: what VoiceOver hears between the parts of one text on iOS is the punctuation of the app's language
(docs/SPOKEN.md, accessibility B, APP-12).

A place that says a thing in parts joins them with SpokenJoin, which reads the comma, the colon and the full stop of the
language from its formats (air_spoken_parts_format, air_spoken_label_format, air_spoken_sentences_format). Nothing made
a new place do the same: a ", " written in the code is said as an English comma in Arabic, Urdu and Japanese, and no
test notices unless it reads that place in such a language. This gate is what holds it. In the app's Swift code
(khandaq-ios/Antidote) it fails on:
  1. a string literal that is a separator alone, ", ", ": " or ". " (a join, a `+`, a default, an argument);
  2. a separator alone beside an interpolation of a literal, as in "\\(title), \\(count)";
  3. two places of a format with a separator between them, as in "%@, %@";
  4. the parts of an array written in the code joined by a space, as in `[title, message].joined(separator: " ")`,
     also through `.compactMap { ... }`, `.filter { ... }` or `.map { ... }`: two parts with no punctuation at all;
unless the line is listed in EXCEPTIONS with its reason: a text shown on the screen or in a notification (rule 4, the
audit's A-59), the wire, a log, code nothing runs. A listed line that holds no separator any more fails too, so the list
stays the list of what is left. A comment never counts, nor a separator inside words ("Hello, world").

    python3 -I scripts/check-ios-spoken-joins.py              check the app's code
    python3 -I scripts/check-ios-spoken-joins.py --self-test  the rules on made-up sources

Standard library only.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "khandaq-ios" / "Antidote"
SEPARATORS = (", ", ": ", ". ")
# Two places of a format, %@ or %1$@, with a separator between them.
FORMAT_GLUE = re.compile(r"%(?:\d+\$)?@(?:, |: |\. )%(?:\d+\$)?@")
# What the reading of code stops at: a comment, a literal (plain or raw), a parenthesis.
CODE_STOP = re.compile(r'//|/\*|#*"|[()]')
COMMENT_STOP = re.compile(r"/\*|\*/")
HASHES = re.compile("#*")
# The app's code is more than this many files: a gate that finds fewer reads the wrong folder.
LEAST_FILES = 100
# Rule 4: what stands before the separator of a join, and a call a join's array may go through first.
JOINED_BEFORE = re.compile(r"\.joined\(\s*separator:\s*$")
THROUGH = re.compile(r"\.(?:compactMap|filter|map)\s*$")

# The lines a separator written in the code stays on: the file, a piece of the line, and why.
SHOWN = "shown, not said: a text of its own with a format of its own (docs/SPOKEN.md, rule 4)"
LOG = "a log, in English for whoever reads it"
EXCEPTIONS = {
    ("SpokenJoin.swift", 'static let english = SpokenJoin(parts: ", ", afterLabel: ": ", sentences: ". ")'):
        "the English separators, said where a format breaks rule 2",
    ("AirGroupModel.swift", 'NameDisplay.isolate(member.name) + ", " + statusLine(for: member, now: now)'):
        "a moderator to ask, the title of a button of a sheet: " + SHOWN,
    ("NotificationCoordinator.swift", 'let body = "\\(object.title): \\(object.body)"'):
        "the body of a notification: " + SHOWN,
    ("NotificationCoordinator.swift", 'body = NameDisplay.isolate(reactor) + ": " + line'):
        "who reacted, in the body of a notification: " + SHOWN,
    ("NotificationCoordinator.swift", 'return NameDisplay.isolate(groupPeerName) + ": "'):
        "who wrote, before the words of a notification of a group: " + SHOWN,
    ("VideoSendPreprocessor.swift", 'shown.map { NameDisplay.isolate($0) }.joined(separator: ", ")'):
        "the names of the videos the library did not give, in an alert: " + SHOWN,
    ("ForwardPicker.swift", 'formatter.string(from: titles) ?? titles.joined(separator: ", ")'):
        "the chats a forward goes to, where ListFormatter gives nothing: " + SHOWN,
    ("ReplyHeads.swift", 'joins: ", "'):
        "the wire: the label of an album in the head of a reply, as the other clients write it",
    ("KQExchange.swift", 'let separator = indent == nil ? ":" : ": "'):
        "a file: the JSON of an appearance exported",
    ("UpdateFetch.swift", 'var text = weekdays[weekday] + ", "'):
        "the wire: the date of an HTTP request",
    ("UpdateFetch.swift", 'return .failed(manifestURL.absoluteString + ": " + error)'):
        LOG + ": why a check for a new version failed",
    ("UpdateFetch.swift", 'return .failed(signatureURL.absoluteString + ": " + error)'):
        LOG + ": why a check for a new version failed",
    ("UpdatePolicy.swift", 'kept.dropped.append(platform + "/" + channel + ": " + why)'):
        LOG + ": what a check for a new version passed over",
    ("AirLocalStores.swift", 'log("AirLocalStore: cannot write \\(url.lastPathComponent): \\(error)")'):
        LOG,
    ("GroupNgcVideoOverlayView.swift", 'print("group call: speaker \\(on): \\(error)")'):
        LOG,
    ("KhandaqPushRoutes.swift", 'self.logLine("Push route: relay \\(call.kind): \\(call.status)")'):
        LOG,
    ("Logger.swift", 'NSLog("\\(filename.lastPathComponent): \\(string)")'):
        LOG,
    ("ExtendedTextField.swift", 'return "\\(r), \\(s)"'):
        "code nothing runs: nothing makes this field",
    ("GroupPeerActionsPresenter.swift", 'return parts.joined(separator: ", ")'):
        "code nothing runs: nothing calls detailSubtitle",
    ("ChatBaseTextCell.swift", 'value += ", " + sValue'):
        "code nothing runs: the one cell of this kind, AirEntryTextCell, says a value of its own",
    ("GroupInfoController.swift", 'return [title, message].compactMap { $0 }.joined(separator: " ")'):
        "the title and the message of a failure of a group's settings as its line shows them, glued by a space as "
        "before (docs/SPOKEN.md, rule 5); VoiceOver hears them as two sentences (ErrorAlert.spoken)",
    ("ProfileAccess.swift", 'return [title, message].compactMap { $0 }.joined(separator: " ")'):
        "the title and the message of a profile that did not open as the note shows them, glued by a space as "
        "before (docs/SPOKEN.md, rule 5); VoiceOver hears them as two sentences (ProfileOpenFailure.said)",
}


def lex(code):
    """The string literals of Swift `code`, those inside an interpolation too, each as the offset of its first quote
    and its pieces in order: a text as written (an escape keeps its backslash), or None for an interpolation. The
    comments are skipped: // to the end of the line, /* */ nested."""
    literals = []
    _code(code, 0, literals, nested=False)
    return literals


def _code(code, i, literals, nested):
    """Reads code from `i` to its end or, `nested`, to the parenthesis that ends an interpolation; the offset after."""
    depth = 0
    while True:
        found = CODE_STOP.search(code, i)
        if not found:
            return len(code)
        token, i = found.group(0), found.start()
        if token == "//":
            end = code.find("\n", i)
            i = len(code) if end < 0 else end
        elif token == "/*":
            i = _comment(code, i)
        elif token.endswith('"'):
            i = _literal(code, i, literals)
        elif not nested:
            i += 1
        elif token == "(":
            depth += 1
            i += 1
        elif depth == 0:
            return i + 1
        else:
            depth -= 1
            i += 1


def _comment(code, i):
    """The offset after the block comment at `i`, the comments inside it included."""
    depth = 0
    while True:
        found = COMMENT_STOP.search(code, i)
        if not found:
            return len(code)
        i = found.end()
        depth += 1 if found.group(0) == "/*" else -1
        if depth == 0:
            return i


def _literal(code, i, literals):
    """Reads the literal at `i`, plain, multi-line or raw (#"...", where only \\#( interpolates); the offset after."""
    start = i
    hashes = HASHES.match(code, i).end() - i
    i += hashes
    quote = '"""' if code.startswith('"""', i) else '"'
    i += len(quote)
    close = quote + "#" * hashes
    escape = "\\" + "#" * hashes
    # A literal on one line ends with its line, whatever it lacks.
    ends = (close, escape) + (("\n",) if quote == '"' else ())
    stop = re.compile("|".join(re.escape(end) for end in ends))
    pieces = []
    text = ""
    while True:
        found = stop.search(code, i)
        if not found:
            text += code[i:]
            i = len(code)
            break
        text += code[i:found.start()]
        token, i = found.group(0), found.start()
        if token == close:
            i += len(close)
            break
        if token == "\n":
            break
        after = i + len(escape)
        if code.startswith("(", after):
            if text:
                pieces.append(text)
                text = ""
            pieces.append(None)
            i = _code(code, after + 1, literals, nested=True)
            continue
        text += code[i:after + 1]
        i = after + 1
    if text:
        pieces.append(text)
    literals.append((start, pieces))
    return i


def _back_space(code, i):
    """The offset at the end of the code before `i` without the white space that ends it."""
    while i > 0 and code[i - 1] in " \t\r\n":
        i -= 1
    return i


def _back_open(code, i, opening, closing):
    """The offset of the `opening` that the `closing` at `i` closes, or -1."""
    depth = 0
    while i >= 0:
        if code[i] == closing:
            depth += 1
        elif code[i] == opening:
            depth -= 1
            if depth == 0:
                return i
        i -= 1
    return -1


def joins_array(code, start):
    """Whether the literal at `start` stands as the separator of a join whose parts are an array written in the code,
    `[a, b]`, maybe through `.compactMap { ... }`, `.filter { ... }` or `.map { ... }` (rule 4); not a slice of an
    array, `all[a..<b]`, nor any other list."""
    found = JOINED_BEFORE.search(code, 0, start)
    if not found:
        return False
    i = found.start()
    while True:
        i = _back_space(code, i)
        if i == 0:
            return False
        if code[i - 1] == "}":
            opened = _back_open(code, i - 1, "{", "}")
            through = THROUGH.search(code, 0, _back_space(code, opened)) if opened >= 0 else None
            if not through:
                return False
            i = through.start()
            continue
        if code[i - 1] != "]":
            return False
        opened = _back_open(code, i - 1, "[", "]")
        if opened < 0:
            return False
        before = code[opened - 1] if opened > 0 else " "
        return not (before.isalnum() or before in "_)]?!")


def glued(name, code, exceptions):
    """The separators written in `code` of the file `name`, each as "name:line: what", but on a line `exceptions` lists
    for that file; and the listed pieces of that file no such line holds."""
    lines = code.split("\n")
    found = []
    used = set()
    for start, pieces in lex(code):
        what = None
        if len(pieces) == 1 and pieces[0] in SEPARATORS:
            what = "`\"" + pieces[0] + "\"` written in the code"
        elif pieces == [" "] and joins_array(code, start):
            what = "the parts of an array written in the code glued by a space"
        for k, piece in enumerate(pieces):
            if piece is None or what:
                continue
            beside = (k > 0 and pieces[k - 1] is None) or (k + 1 < len(pieces) and pieces[k + 1] is None)
            if piece in SEPARATORS and beside:
                what = "`" + piece + "` beside an interpolation"
            elif FORMAT_GLUE.search(piece):
                what = "two places of a format glued by `" + FORMAT_GLUE.search(piece).group(0)[2:-2] + "`"
        if not what:
            continue
        number = code.count("\n", 0, start) + 1
        listed = [key for key in exceptions if key[0] == name and key[1] in lines[number - 1]]
        if listed:
            used.update(listed)
            continue
        found.append(f"{name}:{number}: {what}")
    unused = [piece for (file, piece) in exceptions if file == name and (file, piece) not in used]
    return found, unused


def self_test():
    """Each rule on a made-up source: what it must find, on which line, and what it must leave."""
    cases = (
        ("the parts of a list joined", 'label = [a, b].joined(separator: ", ")\n', [1]),
        ("a label glued to what it labels", 'label = title + ": " + text\n', [1]),
        ("two sentences joined", 'label = [title, line].compactMap { $0 }.joined(separator: ". ")\n', [1]),
        ("a part added after", 'words += ", " + more\n', [1]),
        ("a separator as a default", 'func spoken(_ parts: [String], separator: String = ", ") -> String\n', [1]),
        ("two interpolations", 'label = "\\(title), \\(AppDigits.number(count))"\n', [1]),
        ("an interpolation with a literal in it", 'label = "\\(a ? "x" : "y"): \\(b)"\n', [1]),
        ("an interpolation, then the separator", 'label = "\\(title), " + count\n', [1]),
        ("two places of a format", 'label = String(format: "%1$@. %2$@", a, b)\n', [1]),
        ("the join on the next line", 'label = [a, b]\n    .joined(separator: ", ")\n', [2]),
        ("after an escaped quote", 'label = "say \\"hi\\"" + ", " + b\n', [1]),
        ("after a literal of many lines", 'text = """\n    a, b\n    """\nlabel = a + ", " + b\n', [4]),
        ("after a raw literal", 'text = #"a "b", \\(c)"# + ": " + d\n', [1]),
        ("after a block comment", '/* "\n */ label = a + ". " + b\n', [2]),
        ("only in comments", '// [a, b].joined(separator: ", ")\n/* a + ", " + b /* inner */ ": " */\nx = 1\n', []),
        ("inside words", 'label = "Hello, world"\nlabel = "\\(name) is here. Go"\nlabel = ", and more"\n', []),
        ("another separator", 'text = [a, b].joined(separator: "\\n")\nshown = a + " · " + b\nkey = a + " " + b\n', []),
        ("from SpokenJoin", 'label = [a].joined(separator: SpokenJoin.current.parts)\nv = a + j.afterLabel + b\n', []),
        ("an interpolation alone", 'label = "\\(title)"\nlabel = "\\(a)\\(b)"\n', []),
        ("a raw literal does not interpolate there", 'text = #"\\(a), \\(b)"#\n', []),
        ("an array's parts glued by a space",
         'label = [title, message].compactMap { $0 }.joined(separator: " ")\n', [1]),
        ("an array glued by a space, returned", 'return [a, b].joined(separator: " ")\n', [1]),
        ("glued by a space lines down",
         'label = [a, b]\n    .filter { !$0.isEmpty }\n    .joined(separator: " ")\n', [3]),
        ("a space between what is no array written in the code",
         'key = all[1..<3].joined(separator: " ")\nline = words.joined(separator: " ")\n'
         'text = (kept + [word]).joined(separator: " ")\nx = a?[0].joined(separator: " ")\nshown = a + " " + b\n', []),
    )
    problems = []
    for what, code, lines in cases:
        found, _ = glued("Kit.swift", code, {})
        got = [int(hit.split(":")[1]) for hit in found]
        if got != lines:
            problems.append(f"{what}: expected the lines {lines}, got {found}")
    listed = 'label = a + ", " + b\nother = c + ", " + d\n'
    exceptions = {("Kit.swift", "label = a"): "made up", ("Kit.swift", "gone"): "made up"}
    found, unused = glued("Kit.swift", listed, exceptions)
    if [hit.split(":")[1] for hit in found] != ["2"] or unused != ["gone"]:
        problems.append(f"a listed line: expected line 2 found and the piece 'gone' unused, got {found}, {unused}")
    found, unused = glued("Other.swift", listed, {("Kit.swift", "label = a"): "made up"})
    if len(found) != 2 or unused:
        problems.append(f"a line listed for another file: expected both lines found, got {found}, {unused}")
    if problems:
        print("check-ios-spoken-joins: self-test FAILED")
        for problem in problems:
            print("  - " + problem)
        return 1
    print(f"check-ios-spoken-joins: self-test ok ({len(cases) + 2} made-up sources)")
    return 0


def main():
    if "--self-test" in sys.argv[1:]:
        return self_test()
    paths = sorted(APP.rglob("*.swift"))
    failures = []
    if len(paths) < LEAST_FILES:
        failures.append(f"{APP.relative_to(ROOT).as_posix()}: {len(paths)} Swift files, fewer than {LEAST_FILES}")
    names = {}
    for path in paths:
        names.setdefault(path.name, []).append(path)
    for name, same in sorted(names.items()):
        if len(same) > 1 and any(file == name for file, _ in EXCEPTIONS):
            failures.append(f"{name}: {len(same)} files of this name, EXCEPTIONS cannot tell them apart")
    unused = []
    for path in paths:
        found, left = glued(path.name, path.read_text(encoding="utf-8"), EXCEPTIONS)
        where = path.parent.relative_to(ROOT).as_posix()
        failures.extend(f"{where}/{hit}; take it from SpokenJoin (docs/SPOKEN.md)" for hit in found)
        unused.extend((path.name, piece) for piece in left)
    present = {path.name for path in paths}
    unused.extend((file, piece) for file, piece in EXCEPTIONS if file not in present)
    failures.extend(f"EXCEPTIONS: no line of {file} holds `{piece}` with a separator any more; take it off the list"
                    for file, piece in sorted(set(unused)))
    if failures:
        print("check-ios-spoken-joins: FAILED")
        for failure in failures:
            print("  - " + failure)
        return 1
    print(f"check-ios-spoken-joins: ok ({len(paths)} files, {len(EXCEPTIONS)} lines listed)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
