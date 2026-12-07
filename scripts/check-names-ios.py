#!/usr/bin/env python3
"""KHANDAQ gate — names on iOS go through the names contract (docs/NAMES.md, §12.4).

Store raw, show clean (§5.4): Realm and toxcore keep every name as it came, and the screens read it through
NameDisplay / KhandaqNames, which clean it (§5), label it when nothing is left (§5.2) and isolate it in a sentence
(§6.2). Nothing makes a new screen do the same: a cell that reads `peer.peerName` or `friend.nickname` again shows a
name with RLO, markup or a line break, and no test notices. This gate is what holds the property.

It fails when:
  1. UI code (khandaq-ios/Antidote, pushextension) reads a raw name field — OCTGroupPeer.peerName,
     OCTMessageText/File.groupPeerName, OCTFriend.nickname / friend.name, or the profile's userName() — on a line
     that does not hand it to NameDisplay / KhandaqNames / OwnName*, unless the line says why it needs the raw value
     with a `names: raw` comment (the wire, storage, diagnostics);
  2. text is parsed as HTML (NSAttributedString.DocumentType.html) anywhere but the screen of bundled HTML files —
     the iOS form of a missing plain-text format;
  3. `Html.fromHtml(` is called with anything but a constant string;
  4. `AttributedString(markdown:` / `NSAttributedString(markdown:` is used at all;
  5. a choke point of the contract is gone: the lossy decoder of objcTox, the boundary cut of the history field,
     the members list's name of a history entry, the display-safe file name, the local names of push previews, the
     CallKit update, the own-name checks of objcTox;
  6. the copies of the class table and the vectors differ from tools/names.

--self-test feeds the anchor of a history text (finding X-4) each shape its store has had and the store under the
packet's name, and fails unless it tells them apart.
"""
import hashlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
IOS = ROOT / "khandaq-ios"
UI_DIRS = [IOS / "Antidote", IOS / "pushextension"]
OBJCTOX = IOS / "local_pod_repo" / "objcTox" / "Classes"

# Where raw names are the point: the name core, the display layer, the own-name check, the mirror of names, mocks.
RAW_ALLOWED_FILES = {
    "KhandaqNames.swift",
    "NameDisplay.swift",
    "OwnNameCheck.swift",
    "PushNameMirror.swift",
}
RAW_ALLOWED_PREFIXES = ("OCT",)  # OCTManagerMock.swift, OCTSubmanager*Mock.swift: stand-ins of objcTox
HTML_ALLOWED_FILES = {"TextViewController.swift"}  # bundled HTML resources, never a name

RAW_FIELD = re.compile(r"(?<![\w.])(?P<receiver>[A-Za-z_][\w]*\??)\.(?P<field>peerName|groupPeerName|nickname)\b(?!\s*\()")
RAW_FRIEND_NAME = re.compile(r"\b(?:friend|caller|inviter|contact)\??\.name\b")
RAW_USER_NAME = re.compile(r"\buserName\(\)")
CLEANERS = ("NameDisplay.", "KhandaqNames.", "OwnNameCheck.", "OwnNameLegacy.", ".displayName", ".cleanName")
NOT_RAW_RECEIVERS = {"model", "chatModel", "AirGroupTranscript", "GroupJoinHelper", "self"}
MARKER = "names: raw"
# Finding X-4: a text of the history sync is stored under the name the members list gives its author's key, the
# packet's name only for an author it does not list; the row it stores is returned as it is, or kept to note a
# mention of us in it first (task 19 B).
X4_TEXT = (r"groupRosterPeerNameForChat:chat pubkeyHex:senderPubkeyHex\];\s*"
           r"(?:return|OCTMessageAbstract \*\w+ =) \[realmManager addGroupSyncedMessageWithText"
           r"[^;]*peerName:rosterName \?: peerName")

failures = []


def fail(msg):
    failures.append(msg)


def code_part(line):
    """The line without a trailing // comment (a URL's // inside a string is rare in these files)."""
    stripped = line.lstrip()
    if stripped.startswith("//") or stripped.startswith("///") or stripped.startswith("*"):
        return ""
    return line


def swift_files():
    for directory in UI_DIRS:
        for path in sorted(directory.glob("*.swift")):
            yield path


def self_test():
    """The anchor of a history text takes each shape its store has had, and no store under the packet's name."""
    roster = "NSString *rosterName = [self groupRosterPeerNameForChat:chat pubkeyHex:senderPubkeyHex];\n"
    store = ("[realmManager addGroupSyncedMessageWithText:text\n    type:type\n    chat:chat\n    peerId:peerId\n"
             "    peerName:{}\n    senderPubkeyHex:senderPubkeyHex\n    messageId:messageId\n"
             "    dateInterval:dateInterval];\n")
    kept = "OCTMessageAbstract *stored = "
    noted = ("[self noteChatBadgeMentionInMessage:stored text:text authorHex:senderPubkeyHex chat:chat];\n"
             "return stored;\n")
    cases = (
        ("returned as it is stored", roster + "return " + store.format("rosterName ?: peerName"), True),
        ("kept to note a mention, then returned", roster + kept + store.format("rosterName ?: peerName") + noted, True),
        ("returned under the packet's name", roster + "return " + store.format("peerName"), False),
        ("kept under the packet's name", roster + kept + store.format("peerName") + noted, False),
        ("stored without asking the members list", kept + store.format("rosterName ?: peerName") + noted, False),
    )
    wrong = [what for what, code, safe in cases if bool(re.search(X4_TEXT, code)) != safe]
    if wrong:
        print("check-names-ios: self-test FAILED")
        for what in wrong:
            print(f"  - the anchor of a history text (finding X-4) misjudges a store {what}")
        sys.exit(1)
    print(f"check-names-ios: self-test ok ({len(cases)} shapes of the store of a history text)")
    sys.exit(0)


if "--self-test" in sys.argv[1:]:
    self_test()


# ---- 1. raw name reads in UI code --------------------------------------------------------------------------------
for path in swift_files():
    name = path.name
    if name in RAW_ALLOWED_FILES or name.startswith(RAW_ALLOWED_PREFIXES):
        continue
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        code = code_part(line)
        if not code or MARKER in line or any(cleaner in code for cleaner in CLEANERS):
            continue
        where = f"{path.relative_to(ROOT)}:{number}"
        for match in RAW_FIELD.finditer(code):
            receiver = match.group("receiver").rstrip("?")
            if receiver in NOT_RAW_RECEIVERS or "textContentType" in code:
                continue
            fail(f"{where}: raw `{match.group(0)}` reaches UI code — read it through NameDisplay (docs/NAMES.md §5.4)")
        if RAW_FRIEND_NAME.search(code):
            fail(f"{where}: raw contact name — use friend.displayName / friend.cleanName (docs/NAMES.md §5.4)")
        if RAW_USER_NAME.search(code):
            fail(f"{where}: raw own name — show it through NameDisplay.clean/own (§7), or say `{MARKER}` and why")

# ---- 2-4. HTML and Markdown -----------------------------------------------------------------------------------------
for path in swift_files():
    text = path.read_text(encoding="utf-8")
    rel = path.relative_to(ROOT)
    if re.search(r"DocumentType\.html|documentType\s*:\s*\.html", text) and path.name not in HTML_ALLOWED_FILES:
        fail(f"{rel}: text parsed as HTML — names and texts of others are plain text (docs/NAMES.md §6.1)")
    for match in re.finditer(r"Html\.fromHtml\(\s*([^)\s][^)]*)\)", text):
        if not re.fullmatch(r'"(?:[^"\\]|\\.)*"', match.group(1).strip()):
            fail(f"{rel}: Html.fromHtml with a non-constant argument")
    if re.search(r"\b(?:NS)?AttributedString\(\s*markdown\s*:", text):
        fail(f"{rel}: AttributedString(markdown:) — a name or a message would be read as Markdown (docs/NAMES.md §6.1)")

# ---- 5. the choke points ------------------------------------------------------------------------------------------
ANCHORS = [
    (OBJCTOX / "Private/Wrapper/OCTTox.m", r"OCTToxUTF8StringFromBytes\([^)]*\)\s*\{(?:\s*//[^\n]*)*\s*return OCTToxStringFromUTF8BytesLossy",
     "OCTToxUTF8StringFromBytes no longer decodes with U+FFFD (\"__\" came back)"),
    (OBJCTOX / "Private/Wrapper/OCTTox.m", r"NSString \*fileName = OCTToxStringFromUTF8BytesLossy\(cFileName",
     "a file name with invalid UTF-8 is lost again (fileReceiveCallback)"),
    (OBJCTOX / "Private/Manager/Groups/OCTNgcGroupHistSync.m", r"utf8LengthOfMessage:string fittingLength:maxBytes",
     "the history name field is cut inside a letter again (writePaddedUTF8String)"),
    (OBJCTOX / "Private/Manager/Groups/OCTNgcGroupHistSync.m", r"memchr\(bytes, 0, length\)",
     "the history name field is no longer read up to its padding"),
    (OBJCTOX / "Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m", X4_TEXT,
     "a history text is frozen under the packet's name again, not the members list's (finding X-4)"),
    (OBJCTOX / "Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m",
     r"NSString \*frozenPeerName = rosterNameByKey \?: peerName;",
     "a history file is frozen under the packet's name again, not the members list's (finding X-4)"),
    (OBJCTOX / "Private/Manager/Files/OCTFileTools.m", r"\[\[self displaySafeFileName:fileName\] lastPathComponent\]",
     "a file is stored under a name with controls or bidi again"),
    (OBJCTOX / "Private/Manager/Submanagers/OCTSubmanagerUserImpl.m", r"OCTValidatedOwnName\(name\)",
     "objcTox takes a profile name without the own-name check"),
    (OBJCTOX / "Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m", r"NSString \*valid = OCTValidatedOwnName\(name\);",
     "objcTox takes a name in a group without the own-name check"),
    (OBJCTOX / "Private/Manager/Submanagers/OCTSubmanagerObjectsImpl.m", r"OCTValidatedOwnName\(nickname\)",
     "objcTox takes an alias without the own-name check"),
    (IOS / "pushextension/PushPreviewContent.swift", r"names\?\.contactName\(senderKey\) \?\? preview\.senderName",
     "a push is titled with the name its sender chose, not the local one (finding X-2)"),
    (IOS / "pushextension/PushPreviewContent.swift", r"KhandaqNames\.sanitizeIncomingName",
     "the `n` of a push preview is shown uncleaned"),
    (IOS / "Antidote/AirSystemLine.swift",
     r"static func shownName\(_ raw: String, key: String[^)]*\) -> String \{(?:\s*//[^\n]*)*\s*let clean = NameDisplay\.memberCleanName\(raw\)",
     "a system line of a group shows a member's name uncleaned"),
    (IOS / "Antidote/CallManagement/ProviderDelegate.swift", r"update\.localizedCallerName = ",
     "CallKit has no localizedCallerName: the name went to the handle (finding I-1)"),
    (IOS / "Antidote/AppDelegate.swift", r"OwnNameCheck\.install\(\)",
     "the own-name check of objcTox is not installed at launch"),
]
for path, pattern, why in ANCHORS:
    if not path.exists():
        fail(f"{path.relative_to(ROOT)} is gone — {why}")
    elif not re.search(pattern, path.read_text(encoding="utf-8")):
        fail(f"{path.relative_to(ROOT)}: {why}")

# ---- 6. the copies of the contract's data ----------------------------------------------------------------------
COPIES = [
    (ROOT / "tools/names/name_char_classes.json", IOS / "Antidote/name_char_classes.json"),
    (ROOT / "tools/names/name_vectors.json", IOS / "AntidoteTests/name_vectors.json"),
]
for source, copy in COPIES:
    if not copy.exists():
        fail(f"{copy.relative_to(ROOT)} is missing")
        continue
    if hashlib.sha256(source.read_bytes()).hexdigest() != hashlib.sha256(copy.read_bytes()).hexdigest():
        fail(f"{copy.relative_to(ROOT)} differs from {source.relative_to(ROOT)}")

if failures:
    print("check-names-ios: FAILED")
    for failure in failures:
        print("  - " + failure)
    sys.exit(1)
print("check-names-ios: ok")
