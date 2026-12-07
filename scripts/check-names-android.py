#!/usr/bin/env python3
"""KHANDAQ gate (docs/NAMES.md §6.1, §12.4): on Android a name is shown cleaned and as plain text.

A name comes from whoever chose it: a contact, a member of a group, the author of a history entry. It is kept as
it arrived (docs/NAMES.md §5.4) and cleaned on its way to the screen by one of a few readers (clean_friend_name,
clean_group_peer_name, group_entry_author_name, NameRules.sanitizeIncomingName, ...). Without them a name with
an RLO turns the line around, a zero-width or control character makes two people look alike, and a label of the
key passes for a name. Nothing in a test notices a screen added later that reads the raw field again, or a view
that starts making links of what it shows, or an Html.fromHtml that gets a name. This gate does.

Five things are asserted:
  1. the readers still clean: each reader calls the cleaning it is named for;
  2. UI code (a file that touches views) reads a raw name (toxcore's name getters, FriendList.alias_name,
     GroupPeerDB.peer_name, GroupMessage.tox_group_peername) only in a statement that hands it to a reader, as
     the target of an assignment, or at a place listed in ALLOWED with the reason it is not shown raw;
  3. no view that shows a name makes links of it: android:autoLink on a layout view whose id names a name, and
     Linkify / setAutoLinkMask / a LinkMovementMethod / an AutoLinkTextView mode on such a view in Java;
  4. Html.fromHtml (and HtmlCompat.fromHtml) only with a constant: a string literal, or a string resource with
     no arguments;
  5. a name put into a field of a packet of fixed size is cut before a character, never inside one (docs/NAMES.md
     §9): the writers of those fields go through HelperGeneric.truncate_utf8_to_max_bytes, which backs up over the
     continuation bytes at the cut. Half a character reads as U+FFFD on the other side.

--self-test feeds each check the mutant it is there for, and the safe form, and fails unless it tells them apart.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main"
SRC = APP / "java/com/zoffcc/applications/trifa"
RES = APP / "res"

# ---- what is raw, what cleans it --------------------------------------------------------------------------------

RAW_FIELDS = ("alias_name", "tox_group_peername", "peer_name")
RAW_GETTERS = ("tox_friend_get_name", "tox_group_peer_get_name", "tox_group_peer_get_raw_name",
               "tox_self_get_name", "tox_group_self_get_name", "tox_conference_peer_get_name")
RAW = re.compile(r"\.(?P<field>" + "|".join(RAW_FIELDS) + r")\b(?!\s*\()"
                 r"|\b(?P<getter>" + "|".join(RAW_GETTERS) + r")\s*\(")

CLEANERS = ("clean_friend_name", "clean_group_peer_name", "group_entry_author_name", "history_sync_author_name",
            "sanitizeIncomingName", "sanitizeDisplayText", "display_name_from_friendlist", "friend_shown_name",
            "resolve_name_for_pubkey", "shownMemberName", "mentionHandleFromName")
CLEANER_CALL = re.compile(r"\b(" + "|".join(CLEANERS) + r")\s*\(")

# file -> the reader -> what its body must call
READERS = {
    "HelperFriend.java": {
        "clean_friend_name": "NameRules.sanitizeIncomingName(",
        "display_name_from_friendlist": "clean_friend_name(",
        "resolve_name_for_pubkey": "display_name_from_friendlist(",
    },
    "HelperGroup.java": {
        "clean_group_peer_name": "NameRules.sanitizeIncomingName(",
        "group_entry_author_name": "clean_group_peer_name(",
        "history_sync_author_name": "clean_group_peer_name(",
    },
    "AirRepository.java": {
        "shownMemberName": "NameRules.sanitizeIncomingName(",
    },
    "GroupSystemLine.java": {
        "shownName": "clean_group_peer_name(",
    },
}

# file -> the writer of a name field of fixed size in a packet -> what its body must do (a regex) to cut the name
# before a character
CUTTERS = {
    "HelperGeneric.java": {
        "truncate_utf8_to_max_bytes": r"&\s*0xC0\s*\)\s*==\s*0x80",
    },
    "HelperGroup.java": {
        "history_sync_name_field": r"\btruncate_utf8_to_max_bytes\s*\(",
    },
    "NewMemberHistory.java": {
        "fixed": r"\btruncate_utf8_to_max_bytes\s*\(",
    },
}

# file -> (a piece of the statement, whitespace collapsed) -> why that raw read is not shown raw
ALLOWED = {
    "AirChatPanel.java": {
        "friend.alias_name, reach,": "the nickname this device gave, for its own editor (§3: typed here)",
    },
    "FriendInfoActivity.java": {
        "f.alias_name != null": "the nickname this device gave, for its own editor (§3: typed here)",
        "alias_text.setText(f.alias_name)": "the nickname this device gave, in its own editor (§3: typed here)",
    },
    "GroupInfoActivity.java": {
        "MainActivity.tox_group_self_get_name(num)": "your name in the group, edited as it is; shown cleaned (§7)",
    },
    "ProfileContentFragment.java": {
        "String name = tox_self_get_name()": "your profile name, loaded into its own editor (§3)",
    },
    "GroupMessagelistAdapter.java": {
        "Objects.equals(a.tox_group_peername, b.tox_group_peername)": "compared, not shown",
    },
    "GroupMessageListHolder_file_incoming_state_cancel.java": {
        "String message__tox_peername = m.tox_group_peername": "handed to group_entry_author_name and"
                                                               " sanitizeIncomingName below",
    },
    "GroupMessageListHolder_text_incoming_not_read.java": {
        "String message__tox_peername = m.tox_group_peername": "handed to group_entry_author_name and"
                                                               " sanitizeIncomingName below",
        "String peerName = m.tox_group_peername": "handed to entryAuthorName, which cleans it",
    },
    "ConferenceAudioActivity.java": {
        "String peer_name_temp = tox_conference_peer_get_name(conference_num, i)": "add_group_user cleans it"
                                                                                  " (resolve_name_for_pubkey)",
    },
    "ConferenceMessageListActivity.java": {
        "String peer_name_temp = tox_conference_peer_get_name(conference_num, i)": "add_group_user cleans it"
                                                                                  " (resolve_name_for_pubkey)",
    },
    "HelperConference.java": {
        "String result = MainActivity.tox_conference_peer_get_name(conf_num, peer_num)": "kept as it arrived in"
                                                                                         " the cache; its readers"
                                                                                         " clean it",
    },
    "MainActivity.java": {
        "return tox_group_self_get_name(group_number)": "the safe wrapper of the JNI; its callers clean or edit",
    },
    "TrifaToxService.java": {
        "live_name = MainActivity.tox_friend_get_name(friends[fc])": "stored as it arrived (§5.4)",
        "String tmp_name = tox_self_get_name()": "your profile name, loaded as it is stored",
    },
}

UI_FILE = re.compile(r"^import android\.(widget|view)\.|\bextends\s+(\w+\.)*(AppCompatActivity|Activity|Fragment"
                     r"|DialogFragment|ViewHolder|\w*Adapter|\w*View|AirScreenActivity)\b", re.M)

# ---- what makes a name more than text ----------------------------------------------------------------------------

NAME_VIEW = re.compile(r"(name|author|sender|nick|peer|title)", re.I)
LINKS_IN_JAVA = re.compile(r"\bLinkify\.addLinks\(\s*(?P<a>[\w.]+)"
                           r"|(?P<b>[\w.]+)\.(setAutoLinkMask|addAutoLinkMode|setLinksClickable)\s*\("
                           r"|(?P<c>[\w.]+)\.setMovementMethod\(\s*\w*LinkMovementMethod")
LAYOUT_VIEW = re.compile(r"<(?P<tag>[\w.]+)(?P<attrs>[^<>]*?)/?>", re.S)
HTML = re.compile(r"\b(Html|HtmlCompat)\.fromHtml\s*\(")
CONSTANT_RESOURCE = re.compile(r"^(?:[\w.]+\.)?(?:getString|getText)\(\s*R\.string\.\w+\s*\)$")


def strip_code(text):
    """The code with comments blanked and string contents emptied; offsets and line breaks are kept."""
    out = []
    i, n = 0, len(text)
    while i < n:
        c = text[i]
        if text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            out.append(re.sub(r"[^\n]", " ", text[i:j]))
            i = j
        elif c in "\"'":
            j = i + 1
            while j < n and text[j] != c and text[j] != "\n":
                j += 2 if text[j] == "\\" else 1
            out.append(c + " " * (min(j, n) - i - 1) + (c if j < n and text[j] == c else ""))
            i = j + 1 if j < n and text[j] == c else j
        else:
            out.append(c)
            i += 1
    return "".join(out)


def statements(code):
    """(start offset, statement) for each piece of code between ; { and }."""
    start = 0
    for m in re.finditer(r"[;{}]", code):
        yield start, code[start:m.start()]
        start = m.end()
    yield start, code[start:]


def collapse(s):
    return re.sub(r"\s+", " ", s).strip()


def method_body(code, method):
    """The body of the static method of that name in code (comments and strings blanked), or None."""
    m = re.search(rf"\bstatic\s+[\w.<>\[\]]+\s+{method}\s*\(", code)
    if not m:
        return None
    body_start = code.find("{", m.end())
    depth, j = 0, body_start
    while j < len(code):
        depth += {"{": 1, "}": -1}.get(code[j], 0)
        if depth == 0:
            break
        j += 1
    return code[body_start:j]


def check_readers(name, text):
    failures = []
    code = strip_code(text)
    for reader, must in READERS.get(name, {}).items():
        body = method_body(code, reader)
        if body is None:
            failures.append(f"{name}: the reader {reader} is gone or reshaped; what cleans its names cannot be"
                            f" checked")
            continue
        if must not in body:
            failures.append(f"{name}: {reader} no longer calls {must.rstrip('(')}; its names reach the screen"
                            f" raw")
    return failures


def check_cuts(name, text):
    failures = []
    code = strip_code(text)
    for writer, must in CUTTERS.get(name, {}).items():
        body = method_body(code, writer)
        if body is None:
            failures.append(f"{name}: {writer} is gone or reshaped; whether it cuts a name before a character"
                            f" cannot be checked")
            continue
        if not re.search(must, body):
            failures.append(f"{name}: {writer} no longer cuts a name before a character (docs/NAMES.md §9);"
                            f" the other side reads U+FFFD where a letter was")
    return failures


def check_raw_reads(name, text, allowed):
    """Raw name reads in a UI file that no reader takes, which no assignment or listed place explains."""
    failures = []
    used = set()
    if not UI_FILE.search(text):
        return failures, used
    code = strip_code(text)
    for start, stmt in statements(code):
        for m in RAW.finditer(stmt):
            if re.match(r"\s*=(?!=)", stmt[m.end():]) and m.group("field"):
                continue  # written, not read
            if re.search(r"\bnative\b", stmt) or CLEANER_CALL.search(stmt):
                continue
            flat = collapse(stmt)
            listed = [piece for piece in allowed if piece in flat]
            if listed:
                used.update(listed)
                continue
            line = code.count("\n", 0, start + m.start()) + 1
            what = m.group("field") or m.group("getter") + "()"
            if any(f.startswith(f"{name}:{line}: UI code reads the raw name {what} ") for f in failures):
                continue
            failures.append(f"{name}:{line}: UI code reads the raw name {what} and shows it without a reader"
                            f" ({', '.join(CLEANERS[:4])}, ...): {flat[:120]}")
    return failures, used


def check_links_in_java(name, text):
    failures = []
    code = strip_code(text)
    for m in LINKS_IN_JAVA.finditer(code):
        view = m.group("a") or m.group("b") or m.group("c")
        if NAME_VIEW.search(view.split(".")[-1]):
            line = code.count("\n", 0, m.start()) + 1
            failures.append(f"{name}:{line}: {view} shows a name and makes links of it; a name is plain text")
    return failures


def check_links_in_layout(name, text):
    failures = []
    xml = re.sub(r"<!--.*?-->", lambda c: re.sub(r"[^\n]", " ", c.group(0)), text, flags=re.S)
    for m in LAYOUT_VIEW.finditer(xml):
        attrs = m.group("attrs")
        view_id = re.search(r'android:id="@\+?id/([\w.]+)"', attrs)
        if not view_id or not NAME_VIEW.search(view_id.group(1)):
            continue
        if re.search(r'android:autoLink="(?!none")', attrs):
            line = xml.count("\n", 0, m.start()) + 1
            failures.append(f"{name}:{line}: {view_id.group(1)} shows a name with android:autoLink; a name is plain"
                            f" text")
    return failures


def first_argument(code, open_paren):
    depth, j = 0, open_paren
    while j < len(code):
        ch = code[j]
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
            if depth == 0:
                return code[open_paren + 1:j]
        elif ch == "," and depth == 1:
            return code[open_paren + 1:j]
        j += 1
    return code[open_paren + 1:]


def check_html(name, text):
    failures = []
    code = strip_code(text)
    for m in HTML.finditer(code):
        arg = collapse(first_argument(code, m.end() - 1))
        literal = re.fullmatch(r'"\s*"(\s*\+\s*"\s*")*', arg)
        if literal or CONSTANT_RESOURCE.match(arg):
            continue
        line = code.count("\n", 0, m.start()) + 1
        failures.append(f"{name}:{line}: {m.group(1)}.fromHtml with a value that is not a constant ({arg[:60]});"
                        f" a name in it would be markup")
    return failures


def run(root):
    src = root / SRC.relative_to(ROOT)
    res = root / RES.relative_to(ROOT)
    failures = []
    for name in READERS:
        path = src / name
        if not path.is_file():
            failures.append(f"{name} is gone; its readers cannot be checked")
            continue
        failures += check_readers(name, path.read_text(encoding="utf-8", errors="replace"))
    for name in CUTTERS:
        path = src / name
        if not path.is_file():
            failures.append(f"{name} is gone; its cut of a name cannot be checked")
            continue
        failures += check_cuts(name, path.read_text(encoding="utf-8", errors="replace"))
    for java in sorted(src.glob("*.java")):
        text = java.read_text(encoding="utf-8", errors="replace")
        allowed = ALLOWED.get(java.name, {})
        found, used = check_raw_reads(java.name, text, allowed)
        failures += found
        for piece in sorted(set(allowed) - used):
            failures.append(f"{java.name}: the listed read '{piece}' is gone; drop it from ALLOWED (or the gate"
                            f" no longer sees the file as UI code)")
        failures += check_links_in_java(java.name, text)
        failures += check_html(java.name, text)
    for name in sorted(set(ALLOWED) - {p.name for p in src.glob("*.java")}):
        failures.append(f"{name}: listed in ALLOWED but gone")
    for layout in sorted(res.glob("layout*/*.xml")):
        failures += check_links_in_layout(f"{layout.parent.name}/{layout.name}",
                                          layout.read_text(encoding="utf-8", errors="replace"))
    return failures


# ---- self-test ---------------------------------------------------------------------------------------------------

UI_HEAD = "import android.widget.TextView;\nclass X {\n"


def self_test():
    problems = []

    def expect(label, failures, should_fail):
        if bool(failures) != should_fail:
            problems.append(f"{label}: expected {'a failure' if should_fail else 'no failure'}, got {failures}")

    reader_ok = ("static String clean_friend_name(String raw, String key)\n{\n"
                 "    return NameRules.sanitizeIncomingName(raw);\n}\n"
                 "static String display_name_from_friendlist(FriendList fl, String key)\n{\n"
                 "    return clean_friend_name(fl.name, key);\n}\n"
                 "static String resolve_name_for_pubkey(String k, String d)\n{\n"
                 "    return display_name_from_friendlist(null, k);\n}\n")
    expect("reader that cleans", check_readers("HelperFriend.java", reader_ok), False)
    expect("reader that stopped cleaning", check_readers(
        "HelperFriend.java", reader_ok.replace("NameRules.sanitizeIncomingName(raw)", "raw.trim()")), True)
    expect("reader whose call is only a comment", check_readers(
        "HelperFriend.java", reader_ok.replace("return NameRules.sanitizeIncomingName(raw);",
                                               "// NameRules.sanitizeIncomingName(\n    return raw;")), True)

    cut_ok = ("static byte[] fixed(final String text, final int size)\n{\n"
              "    final byte[] out = new byte[size];\n"
              "    final byte[] raw = HelperGeneric.truncate_utf8_to_max_bytes(text, size)"
              ".getBytes(StandardCharsets.UTF_8);\n"
              "    System.arraycopy(raw, 0, out, 0, Math.min(size, raw.length));\n    return out;\n}\n")
    expect("a name field cut before a character", check_cuts("NewMemberHistory.java", cut_ok), False)
    expect("a name field cut inside a character", check_cuts("NewMemberHistory.java", cut_ok.replace(
        "HelperGeneric.truncate_utf8_to_max_bytes(text, size)", "(text == null ? \"\" : text)")), True)
    expect("a name field whose cut is only a comment", check_cuts("NewMemberHistory.java", cut_ok.replace(
        "HelperGeneric.truncate_utf8_to_max_bytes(text, size)",
        "/* truncate_utf8_to_max_bytes( */ text")), True)
    boundary_ok = ("static String truncate_utf8_to_max_bytes(final String value, final int maxBytes)\n{\n"
                   "    int end = maxBytes;\n    while (end > 0 && ((utf8[end] & 0xC0) == 0x80))\n    {\n"
                   "        end--;\n    }\n    return new String(utf8, 0, end, StandardCharsets.UTF_8);\n}\n")
    expect("the cut that backs up over continuation bytes", check_cuts("HelperGeneric.java", boundary_ok), False)
    expect("the cut at the byte", check_cuts("HelperGeneric.java", boundary_ok.replace(
        "    while (end > 0 && ((utf8[end] & 0xC0) == 0x80))\n    {\n        end--;\n    }\n", "")), True)
    expect("the writer of a name field gone", check_cuts("NewMemberHistory.java", "class X {}\n"), True)

    def raw(body, allowed=None):
        return check_raw_reads("X.java", UI_HEAD + body + "\n}\n", allowed or {})[0]

    expect("raw member name shown", raw("view.setText(m.tox_group_peername);"), True)
    expect("raw alias shown", raw("title.setText(friend.alias_name);"), True)
    expect("raw getter shown", raw("label.setText(MainActivity.tox_friend_get_name(n));"), True)
    expect("raw name in a sentence", raw("s = getString(R.string.x, row.peer_name);"), True)
    expect("member name cleaned", raw(
        "view.setText(HelperGroup.clean_group_peer_name(m.tox_group_peername,\n        m.tox_group_peer_pubkey));"),
        False)
    expect("alias cleaned", raw("title.setText(NameRules.sanitizeIncomingName(friend.alias_name));"), False)
    expect("field written", raw("m.tox_group_peername = null;"), False)
    expect("compared, then shown raw", raw(
        "if (m.tox_group_peername == null) { view.setText(m.tox_group_peername); }"), True)
    expect("only in a comment or a string", raw("// view.setText(m.tox_group_peername);\n"
                                                "Log.i(TAG, \"m.tox_group_peername\");"), False)
    expect("native declaration", raw("public static native String tox_self_get_name();"), False)
    expect("listed place", raw("String peerName = m.tox_group_peername;",
                               {"String peerName = m.tox_group_peername": "cleaned below"}), False)
    expect("not UI code", check_raw_reads("X.java", "class X {\n v = m.tox_group_peername;\n}\n", {})[0], False)

    expect("Linkify on a name", check_links_in_java("X.java", "Linkify.addLinks(peer_name_text, Linkify.ALL);"),
           True)
    expect("link movement on a name", check_links_in_java(
        "X.java", "holder.authorView.setMovementMethod(LinkMovementMethod.getInstance());"), True)
    expect("autolink mask on a name", check_links_in_java("X.java", "nameView.setAutoLinkMask(Linkify.WEB_URLS);"),
           True)
    expect("Linkify on a message body", check_links_in_java("X.java", "Linkify.addLinks(textView, Linkify.ALL);"),
           False)

    expect("autoLink on a name view", check_links_in_layout(
        "l.xml", '<TextView\n android:id="@+id/peer_name_text"\n android:autoLink="web" />'), True)
    expect("autoLink none on a name view", check_links_in_layout(
        "l.xml", '<TextView android:id="@+id/peer_name_text" android:autoLink="none" />'), False)
    expect("autoLink on a caption", check_links_in_layout(
        "l.xml", '<TextView android:id="@+id/ft_caption_text" android:autoLink="web" />'), False)
    expect("autoLink on a commented name view", check_links_in_layout(
        "l.xml", '<!-- <TextView android:id="@+id/peer_name_text" android:autoLink="web" /> -->'), False)

    expect("fromHtml with a name", check_html("X.java", 'v.setText(Html.fromHtml("<b>" + name + "</b>"));'), True)
    expect("fromHtml with a format", check_html(
        "X.java", "v.setText(Html.fromHtml(getString(R.string.x, name), 0));"), True)
    expect("HtmlCompat with a variable", check_html("X.java", "HtmlCompat.fromHtml(text, 0);"), True)
    expect("fromHtml with a literal", check_html("X.java", 'v.setText(Html.fromHtml("<b>Khandaq</b>"));'), False)
    expect("fromHtml with a resource", check_html(
        "X.java", "v.setText(Html.fromHtml(context.getString(R.string.about), 0));"), False)
    expect("fromHtml only in a comment", check_html("X.java", "// Html.fromHtml(name)\n"), False)

    if problems:
        print("FAIL - the gate does not tell the mutants from the safe forms:\n")
        for p in problems:
            print(f"  - {p}")
        return 1
    print("ok - every check of the names gate catches its mutant and passes the safe form")
    return 0


def main():
    if "--self-test" in sys.argv[1:]:
        return self_test()
    failures = run(ROOT)
    if failures:
        print("FAIL - a name can reach the screen raw or as more than text, or go out cut inside a character"
              " (docs/NAMES.md §5, §6.1, §9):\n")
        for f in failures:
            print(f"  - {f}")
        return 1
    print("ok - names reach the Android UI through a reader, as plain text")
    return 0


if __name__ == "__main__":
    sys.exit(main())
