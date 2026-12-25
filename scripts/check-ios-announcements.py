#!/usr/bin/env python3
"""KHANDAQ gate: every announcement of the iOS app is on the list of docs/SPOKEN.md section 6, with what it does under
a lock (APP-13, accessibility A; the twin of Android's SpokenAnnounceTest and LockHoldsWordsSitesTest).

The app says a change by the element that shows it (docs/SPOKEN.md section 4). iOS has no live region: there "the
element says it" is an announcement of the same words once the element shows them, so an announcement is no way to
avoid, but each is a place that decides when its words come, and what they do while a lock is up
(docs/DESIGN-spaces.md 7.1). In the app's Swift code (khandaq-ios/Antidote) each announcement outside a comment and a
string literal (UIAccessibilityAnnouncementNotification, UIAccessibility.Notification.announcement, or
`post(notification: .announcement`) is counted in the function around it, by its file, its type and its function, and
the counts must be those of KEPT: a new announcement fails here with a pointer to section 6, and one taken away is
taken off the list. A closure kept in a property counts as the property. Each entry says what the announcement does
under a lock, and each of its types is named in section 6. A closure whose callers ask the gate first (CALLER) is called
only from what SpokenGate.later says (`Type.member(` or `Self.member(` in a closure given to SpokenGate.later).

    python3 -I scripts/check-ios-announcements.py              check the app's code
    python3 -I scripts/check-ios-announcements.py --self-test  the rules on made-up sources

Standard library only.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "khandaq-ios" / "Antidote"
CONTRACT = ROOT / "docs" / "SPOKEN.md"
# The app's code is more than this many files: a gate that finds fewer reads the wrong folder.
LEAST_FILES = 100

ANNOUNCEMENT = re.compile(r"\bUIAccessibilityAnnouncementNotification\b|\bUIAccessibility\.Notification\.announcement\b"
                          r"|\bpost\(\s*notification:\s*\.announcement\b")
# What the reading of code stops at: a comment, a literal (plain or raw), a parenthesis.
CODE_STOP = re.compile(r'//|/\*|#*"|[()]')
COMMENT_STOP = re.compile(r"/\*|\*/")
HASHES = re.compile("#*")
ATTRIBUTES = r"(?:@\w+(?:\([^()]*\))?\s+)*"
MODIFIERS = (r"(?:(?:public|private|fileprivate|internal|open|final|static|class|override|convenience|required|lazy|"
             r"weak|unowned|dynamic|mutating|nonmutating|indirect|nonisolated|optional)(?:\(set\))?\s+)*")
TYPE = re.compile(r"\s*" + ATTRIBUTES + MODIFIERS + r"(?:class|struct|enum|extension|protocol|actor)\s+"
                  r"(?!(?:func|var|let|init|deinit|subscript)\b)([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)")
FUNC = re.compile(r"\s*" + ATTRIBUTES + MODIFIERS + r"func\s+([^\s(<]+)")
INIT = re.compile(r"\s*" + ATTRIBUTES + MODIFIERS + r"(init|deinit|subscript)\b")
PROPERTY = re.compile(r"\s*" + ATTRIBUTES + MODIFIERS + r"(?:var|let)\s+([A-Za-z_]\w*)")

# What an announcement does under a lock (docs/DESIGN-spaces.md 7.1).
GATE = "the gate: under a lock its words wait, and come once after it while what says them still shows (SpokenGate)"
OWN = "a gate of its own: under a lock its words wait, and come once after it while what says them still shows"
CALLER = "its callers ask the gate first (SpokenGate.later)"
TOUCH = "the answer to a touch of the person's, which no lock comes between"
LOCK = "a lock's own words, said with the lock up"
CALL = "the call screen, which comes over the lock (docs/DESIGN-spaces.md 9.4)"
QUIET = "nothing under a lock, nor after it: what waits as one comes or goes is not said (Android's AirChatSpeech)"

# Every announcement kept: the file, the type and the function (or the property its closure is kept in), how many it
# has, and what it does under a lock.
KEPT = {
    ("AirScreenKit.swift", "SpokenGate.say"): (1, GATE),
    ("AirScreenKit.swift", "AirToast.sayShown"): (1, OWN),
    ("AirScreenKit.swift", "AirToast.sayHeldWords"): (1, OWN),
    ("NotificationWindow.swift", "NotificationWindow.say"): (1, OWN),
    ("AirFirstLaunch.swift", "AirFieldNote.say"): (1, OWN),
    ("AirFirstLaunch.swift", "AirFieldNote.sayHeldWords"): (1, OWN),
    ("AirViews.swift", "AirNetworkBandView.opened"): (1, OWN),
    ("AirViews.swift", "AirNetworkBandView.sayHeldTitles"): (1, OWN),
    ("AirNewContactScreen.swift", "AirNewContactController.sayAccepted"): (1, OWN),
    ("AirNewContactScreen.swift", "AirNewContactController.sayHeldAccepted"): (1, OWN),
    ("PlayNext.swift", "PlayNextChain.announce"): (1, CALLER),
    ("LargeFileRules.swift", "TheirVideosAskedFor.announce"): (1, CALLER),
    ("AirFirstLaunch.swift", "AirPasswordChoiceController.updateChoice"): (1, TOUCH),
    ("AirNewContactScreen.swift", "AirNewContactController.refresh"): (2, TOUCH),
    ("AirNewContactScreen.swift", "AirNewContactController.sendTapped"): (1, TOUCH),
    ("AirOwnNodesScreen.swift", "AirOwnNodeController.show"): (1, TOUCH),
    ("ChatNotifications.swift", "ChatMuteUntilController.muteTapped"): (1, TOUCH),
    ("ChatPrivateController.swift", "ChatPrivateController.performTrayAction"): (1, TOUCH),
    ("ChatPrivateController.swift", "ChatPrivateController.wireDossier"): (1, TOUCH),
    ("CopyLabel.swift", "CopyLabel.copy"): (1, TOUCH),
    ("QuickLookPreviewController.swift", "QuickLookPreviewController.present"): (1, TOUCH),
    ("MediaSendPreviewController.swift", "MediaSendPreviewController.moveShown"): (1, TOUCH),
    ("MediaSendPreviewController.swift", "MediaSendPreviewController.showEditFailed"): (1, TOUCH),
    ("EnterPinController.swift", "EnterPinController.say"): (1, LOCK),
    ("PinAuthorizationCoordinator.swift", "PinAuthorizationCoordinator.eraseAfterTen"): (1, LOCK),
    ("AirLockRecovery.swift", "AirEraseController.pressedWithoutHold"): (1, LOCK),
    ("CallBaseController.swift", "CallBaseController.prepareForRemoval"): (1, CALL),
    ("AirChatSpeech.swift", "AirChatSpeech.tellNow"): (1, QUIET),
}


def blank(code):
    """`code` with its comments and string literals (their interpolations too) turned into spaces, its line breaks
    kept, so that an offset stays where it was."""
    out = list(code)
    _code(code, 0, out, nested=False)
    return "".join(out)


def _wipe(out, start, end):
    for k in range(start, end):
        if out[k] != "\n":
            out[k] = " "


def _code(code, i, out, nested):
    """Reads code from `i` to its end or, `nested`, to the parenthesis that ends an interpolation; the offset after."""
    depth = 0
    while True:
        found = CODE_STOP.search(code, i)
        if not found:
            return len(code)
        token, i = found.group(0), found.start()
        if token == "//":
            end = code.find("\n", i)
            end = len(code) if end < 0 else end
        elif token == "/*":
            end = _comment(code, i)
        elif token.endswith('"'):
            end = _literal(code, i, out)
        elif not nested:
            i += 1
            continue
        elif token == "(":
            depth += 1
            i += 1
            continue
        elif depth == 0:
            return i + 1
        else:
            depth -= 1
            i += 1
            continue
        _wipe(out, i, end)
        i = end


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


def _literal(code, i, out):
    """The offset after the literal at `i`, plain, multi-line or raw (#"...", where only \\#( interpolates)."""
    hashes = HASHES.match(code, i).end() - i
    i += hashes
    quote = '"""' if code.startswith('"""', i) else '"'
    i += len(quote)
    close = quote + "#" * hashes
    escape = "\\" + "#" * hashes
    # A literal on one line ends with its line, whatever it lacks.
    ends = (close, escape) + (("\n",) if quote == '"' else ())
    stop = re.compile("|".join(re.escape(end) for end in ends))
    while True:
        found = stop.search(code, i)
        if not found:
            return len(code)
        token, i = found.group(0), found.start()
        if token == close:
            return i + len(close)
        if token == "\n":
            return i
        after = i + len(escape)
        if code.startswith("(", after):
            i = _code(code, after + 1, out, nested=True)
            continue
        i = after + 1


def statement(code, brace):
    """The statement the brace at `brace` opens a body of, from its start to the brace: back over what parentheses
    and brackets hold, to the line break, brace or semicolon before it; empty when the brace is an argument."""
    depth = 0
    i = brace - 1
    while i >= 0:
        c = code[i]
        if c in ")]":
            depth += 1
        elif c in "([":
            if depth == 0:
                return ""
            depth -= 1
        elif depth == 0 and c in "\n{};":
            break
        i -= 1
    return code[i + 1:brace]


def scopes(code):
    """Each brace of `code` (already blank) that opens a body, by its offset: the kind and the name of what it is the
    body of, a type ("type"), a function or a property ("member"), or neither (None)."""
    stack = []
    opened = []
    for k, c in enumerate(code):
        if c == "{":
            head = statement(code, k)
            inside_type = not any(kind == "member" for kind, _ in stack)
            kind, name = None, None
            match = TYPE.match(head)
            if match:
                kind, name = "type", match.group(1)
            else:
                match = FUNC.match(head) or INIT.match(head)
                if match:
                    kind, name = "member", match.group(1)
                else:
                    match = PROPERTY.match(head)
                    if match and inside_type:
                        kind, name = "member", match.group(1)
            stack.append((kind, name))
            opened.append((k, list(stack)))
        elif c == "}" and stack:
            stack.pop()
            opened.append((k, list(stack)))
    return opened


def announcements(code):
    """The announcements of Swift `code`, each as (the type and function around it, its line)."""
    if not ANNOUNCEMENT.search(code):
        return []
    clean = blank(code)
    changes = scopes(clean)
    found = []
    for hit in ANNOUNCEMENT.finditer(clean):
        stack = []
        for offset, now in changes:
            if offset > hit.start():
                break
            stack = now
        types = [name for kind, name in stack if kind == "type"]
        members = [name for kind, name in stack if kind == "member"]
        where = ".".join(types[-1:] + members[-1:]) or "(the file)"
        found.append((where, code.count("\n", 0, hit.start()) + 1))
    return found


def owner(code, brace):
    """The call that the closure opened by the brace at `brace` of `code` (already blank) is given to, as written
    before its parenthesis ("SpokenGate.later"): a trailing closure's or an argument's; empty for any other brace."""
    i = brace - 1
    while i >= 0 and code[i] in " \t\n":
        i -= 1
    depth = 0
    if i >= 0 and code[i] == ")":
        while i >= 0:
            if code[i] == ")":
                depth += 1
            elif code[i] == "(":
                depth -= 1
                if depth == 0:
                    break
            i -= 1
    else:
        while i >= 0:
            c = code[i]
            if c in ")]}":
                depth += 1
            elif c in "([{":
                if depth == 0:
                    if c != "(":
                        return ""
                    break
                depth -= 1
            i -= 1
    if i < 0:
        return ""
    name = re.search(r"[A-Za-z_][\w.]*$", code[:i])
    return name.group(0) if name else ""


def ungated(code, member):
    """The lines of `code` that call `member` ("Type.name", or "Self.name") outside a closure given to
    SpokenGate.later."""
    kind, name = member.split(".", 1)
    call = re.compile(r"\b(?:" + re.escape(kind) + r"|Self)\." + re.escape(name) + r"\(")
    if not call.search(code):
        return []
    clean = blank(code)
    lines = []
    for hit in call.finditer(clean):
        depth = 0
        i = hit.start() - 1
        while i >= 0:
            if clean[i] == "}":
                depth += 1
            elif clean[i] == "{":
                if depth == 0:
                    break
                depth -= 1
            i -= 1
        if i < 0 or owner(clean, i) != "SpokenGate.later":
            lines.append(code.count("\n", 0, hit.start()) + 1)
    return lines


def compare(found, kept):
    """What differs between the counts `found` ({(file, where): [lines]}) and `kept`: one problem each."""
    problems = []
    for key in sorted(set(found) | set(kept)):
        lines = found.get(key, [])
        count = kept.get(key, (0, None))[0]
        if len(lines) == count:
            continue
        file, where = key
        at = ", ".join(f"{file}:{line}" for line in lines) or "none left"
        if count == 0:
            problems.append(f"{file}: {where} announces ({at}), and is not on the list; a change is said by the "
                            f"element that shows it (docs/SPOKEN.md section 4): put it on KEPT with what it does under "
                            f"a lock, and in section 6")
        else:
            problems.append(f"{file}: {where} announces {len(lines)} times ({at}), and KEPT says {count}")
    return problems


def self_test():
    """Each rule on a made-up source: what it must find, where, and what it must leave."""
    post = "UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, words)"
    cases = (
        ("in a function", "final class Kit {\n    func say() {\n        " + post + "\n    }\n}\n",
         [("Kit.say", 3)]),
        ("in a closure of a function", "class Kit {\n    func say() {\n        go { _ in\n            " + post
         + "\n        }\n    }\n}\n", [("Kit.say", 4)]),
        ("in a closure kept in a property", "enum Kit {\n    static var post: (String) -> Void = { words in\n        "
         + post + "\n    }\n}\n", [("Kit.post", 3)]),
        ("in a function of an extension", "extension Kit: Other {\n    @objc private func tapped() {\n        " + post
         + "\n    }\n}\n", [("Kit.tapped", 3)]),
        ("a function over many lines", "class Kit {\n    static func say(_ a: Int,\n"
         "                    b: Int) -> Bool {\n        " + post + "\n        return true\n    }\n}\n",
         [("Kit.say", 4)]),
        ("a property kept from an observer", "class Kit {\n    private static let watch = Center.add(\n"
         "        name: x) { _ in\n        " + post + "\n    }\n}\n", [("Kit.watch", 4)]),
        ("in an init", "class Kit {\n    required init?(coder: NSCoder) {\n        " + post + "\n    }\n}\n",
         [("Kit.init", 3)]),
        ("in a nested type", "class Kit {\n    private final class Inner {\n        func say() {\n            " + post
         + "\n        }\n    }\n}\n", [("Inner.say", 4)]),
        ("a local constant is no property", "class Kit {\n    func say() {\n        let all = items.map {\n"
         "            " + post + "\n        }\n    }\n}\n", [("Kit.say", 4)]),
        ("after a guard over two lines", "class Kit {\n    func say() {\n        guard let a = a,\n"
         "              let b = b else { return }\n        " + post + "\n    }\n}\n", [("Kit.say", 5)]),
        ("two in one function", "class Kit {\n    func say() {\n        " + post + "\n        if a {\n            "
         + post + "\n        }\n    }\n}\n", [("Kit.say", 3), ("Kit.say", 5)]),
        ("the Swift name", "class Kit {\n    func say() {\n        UIAccessibility.post(notification: .announcement,"
         " argument: w)\n    }\n}\n", [("Kit.say", 3)]),
        ("only in comments and strings", "class Kit {\n    // " + post + "\n    /* " + post + " /* inner */ */\n"
         "    let text = \"UIAccessibilityAnnouncementNotification \\(a ? \"{\" : \"}\")\"\n"
         "    let raw = #\"UIAccessibilityAnnouncementNotification\"#\n    func say() {\n    }\n}\n", []),
        ("braces in strings move no scope", "class Kit {\n    let open = \"{\"\n    func say() {\n        " + post
         + "\n    }\n}\n", [("Kit.say", 4)]),
        ("another notification", "class Kit {\n    func say() {\n"
         "        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, row)\n    }\n}\n", []),
    )
    problems = []
    for what, code, expected in cases:
        got = announcements(code)
        if got != expected:
            problems.append(f"{what}: expected {expected}, got {got}")
    source = {("Kit.swift", "Kit.say"): [3], ("Kit.swift", "Kit.other"): [7, 9]}
    kept = {("Kit.swift", "Kit.say"): (1, TOUCH), ("Kit.swift", "Kit.other"): (1, GATE),
            ("Kit.swift", "Kit.gone"): (1, LOCK)}
    found = compare(source, kept)
    if len(found) != 2 or "KEPT says 1" not in found[1] or "none left" not in found[0]:
        problems.append(f"the counts: expected Kit.gone gone and Kit.other twice, got {found}")
    callers = (
        ("a trailing closure of the gate", "func a() {\n    SpokenGate.later(w, from: v) { _ in\n"
         "        Kit.announce(w)\n    }\n}\n", []),
        ("a closure given to the gate after another", "func a() {\n    SpokenGate.later(w, from: v, still: {\n"
         "        x == y\n    }, said: { _ in\n        Kit.announce(w)\n    })\n}\n", []),
        ("through Self", "func a() {\n    SpokenGate.later(w, from: v) { _ in Self.announce(w) }\n}\n", []),
        ("called at once", "func a() {\n    if b {\n        Kit.announce(w)\n    }\n}\n", [3]),
        ("in another closure", "func a() {\n    DispatchQueue.main.async {\n        Kit.announce(w)\n    }\n}\n", [3]),
        ("in a closure of another call", "func a() {\n    Other.later(w) { _ in Kit.announce(w) }\n}\n", [2]),
        ("in a comment or a string", "func a() {\n    // Kit.announce(w)\n    let s = \"Kit.announce(w)\"\n}\n", []),
    )
    for what, code, expected in callers:
        got = ungated(code, "Kit.announce")
        if got != expected:
            problems.append(f"a caller, {what}: expected the lines {expected}, got {got}")
    found = compare({("Kit.swift", "Kit.new"): [4]}, {})
    if len(found) != 1 or "not on the list" not in found[0] or "section 6" not in found[0]:
        problems.append(f"an announcement not on the list: expected it found with section 6, got {found}")
    if problems:
        print("check-ios-announcements: self-test FAILED")
        for problem in problems:
            print("  - " + problem)
        return 1
    print(f"check-ios-announcements: self-test ok ({len(cases) + len(callers) + 2} made-up sources)")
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
        if len(same) > 1 and any(file == name for file, _ in KEPT):
            failures.append(f"{name}: {len(same)} files of this name, KEPT cannot tell them apart")
    found = {}
    callers = sorted(where for (_, where), (_, kind) in KEPT.items() if kind == CALLER)
    for path in paths:
        code = path.read_text(encoding="utf-8")
        for where, line in announcements(code):
            found.setdefault((path.name, where), []).append(line)
        for member in callers:
            failures.extend(f"{path.name}:{line}: {member} is called past the gate; give it to SpokenGate.later "
                            f"(docs/DESIGN-spaces.md 7.1)" for line in ungated(code, member))
    failures.extend(compare(found, KEPT))
    contract = CONTRACT.read_text(encoding="utf-8")
    start = contract.find("## 6. Where the announcement stays")
    end = contract.find("## 7.", start)
    section = contract[start:end] if 0 <= start < end else ""
    if not section:
        failures.append("docs/SPOKEN.md: no section 6 to name the list in")
    for kind in sorted({where.split(".")[0] for _, where in KEPT}):
        if section and "`" + kind not in section:
            failures.append(f"docs/SPOKEN.md section 6 does not name `{kind}`")
    if failures:
        print("check-ios-announcements: FAILED")
        for failure in failures:
            print("  - " + failure)
        return 1
    print(f"check-ios-announcements: ok ({len(paths)} files, {sum(count for count, _ in KEPT.values())} announcements"
          f" in {len(KEPT)} places)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
