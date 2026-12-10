#!/usr/bin/env python3
"""The words of Settings and of the lock on every client (docs/PARITY-settings.md "One order, one set of names",
docs/DESIGN-spaces.md 7.1, 7.3 and 13.2).

settings_words.json beside this file holds the contract's English for each row and the key of that row in each
client's English string table. This reads the tables (Android values/strings*.xml, iOS en.lproj/Localizable.strings,
the desktop's AirStrings sources and its Qt forms) and says, client by client, which rows still say other words, which
a client must add, and which keys it cannot find. Placeholders are compared as {1}, {2} whatever the platform writes.

  check_settings_words.py                  what differs, client by client; exit 0 unless a key is not found
  check_settings_words.py --client ios     one client
  check_settings_words.py --check          exit 1 while any row differs or waits to be added
  check_settings_words.py --tm             which of the contract's texts the translation memory lacks, by language
  check_settings_words.py --self-test

Standard library only.
"""

from __future__ import annotations

import argparse
import html
import json
import re
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ElementTree
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORDS = HERE / "settings_words.json"
TM_DIR = ROOT / "tools" / "app-languages" / "tm"
CLIENTS = ("android", "ios", "desktop")
PHONES = ("android", "ios")


# ---- Placeholders ----

ANDROID_POSITIONAL = re.compile(r"%(\d+)\$[sd]")
ANDROID_BARE = re.compile(r"%[sd]")
IOS_POSITIONAL = re.compile(r"%(\d+)\$(?:@|l?[dui])")
IOS_BARE = re.compile(r"%(?:@|l?[dui])")
QT_ARG = re.compile(r"%L?(\d{1,2})")


def _numbered(pattern: re.Pattern, text: str) -> str:
    count = 0

    def bare(_match: re.Match) -> str:
        nonlocal count
        count += 1
        return "{%d}" % count

    return pattern.sub(bare, text)


def normalize(client: str, text: str) -> str:
    """The text with its placeholders written {1}, {2}, as the contract and the translation memory write them."""
    if client == "android":
        text = ANDROID_POSITIONAL.sub(lambda m: "{%s}" % m.group(1), text)
        return _numbered(ANDROID_BARE, text)
    if client == "ios":
        text = IOS_POSITIONAL.sub(lambda m: "{%s}" % m.group(1), text)
        return _numbered(IOS_BARE, text)
    text = text.replace("%n", "{n}")
    return QT_ARG.sub(lambda m: "{%s}" % m.group(1), text)


# ---- String tables ----

def android_unescape(text: str) -> str:
    text = text.strip()
    if len(text) >= 2 and text[0] == '"' and text[-1] == '"':
        text = text[1:-1]
    out = []
    index = 0
    while index < len(text):
        char = text[index]
        if char == "\\" and index + 1 < len(text):
            following = text[index + 1]
            out.append({"n": "\n", "t": "\t"}.get(following, following))
            index += 2
            continue
        out.append(char)
        index += 1
    return "".join(out)


def read_android(folder: Path) -> tuple[dict, dict]:
    """The strings and the string arrays of values/strings*.xml."""
    strings: dict[str, str] = {}
    arrays: dict[str, list[str]] = {}
    for path in sorted(folder.glob("strings*.xml")):
        root = ElementTree.parse(path).getroot()
        for element in root:
            name = element.get("name")
            if element.tag == "string" and name:
                strings[name] = android_unescape("".join(element.itertext()))
            elif element.tag == "string-array" and name:
                arrays[name] = [android_unescape("".join(item.itertext())) for item in element.findall("item")]
    return strings, arrays


IOS_LINE = re.compile(r'^\s*"((?:[^"\\]|\\.)*)"\s*=\s*"((?:[^"\\]|\\.)*)"\s*;', re.MULTILINE)


def c_unescape(text: str) -> str:
    return re.sub(r"\\(.)", lambda m: {"n": "\n", "t": "\t"}.get(m.group(1), m.group(1)), text)


def read_ios(path: Path) -> dict[str, str]:
    return {c_unescape(key): c_unescape(value) for key, value in IOS_LINE.findall(path.read_text(encoding="utf-8"))}


DESKTOP_SOURCE = re.compile(
    r'\{Text::(\w+),\s*QT_TRANSLATE_N?_?NOOP3\(\s*"Air",\s*"((?:[^"\\]|\\.)*)"')


def read_desktop(path: Path) -> dict[str, str]:
    return {name: c_unescape(text) for name, text in DESKTOP_SOURCE.findall(path.read_text(encoding="utf-8"))}


def literal_in(path: Path, text: str) -> bool:
    """Whether a Qt source holds text as a whole string: "text" in C++, <string>text</string> in a form."""
    body = path.read_text(encoding="utf-8")
    if path.suffix == ".ui":
        return ("<string>%s</string>" % html.escape(text, quote=False)) in body
    escaped = text.replace("\\", "\\\\").replace('"', '\\"')
    return ('"%s"' % escaped) in body


# ---- The check ----

def contract_text(entry: dict, client: str) -> str:
    en = entry["en"]
    if isinstance(en, str):
        return en
    if client in en:
        return en[client]
    if client in PHONES and "phones" in en:
        return en["phones"]
    raise KeyError("%s: no English for %s" % (entry["id"], client))


class Tables:
    def __init__(self, root: Path, clients: dict):
        self.root = root
        self.android, self.android_arrays = read_android(root / clients["android"]["strings"])
        self.ios = read_ios(root / clients["ios"]["strings"])
        self.desktop = read_desktop(root / clients["desktop"]["strings"])


def check_entry(tables: Tables, entry: dict, client: str):
    """(state, detail): state is ok, differs, add, missing or none."""
    where = entry.get(client)
    if where is None:
        return "none", ""
    wanted = contract_text(entry, client)
    if where == "new":
        return "add", ""
    if isinstance(where, dict) and "array" in where:
        items = tables.android_arrays.get(where["array"])
        if items is None or where["index"] >= len(items):
            return "missing", "%s[%d]" % (where["array"], where["index"])
        now = normalize(client, items[where["index"]])
        return ("ok" if now == wanted else "differs"), now
    if isinstance(where, dict) and "file" in where:
        path = tables.root / where["file"]
        if not path.exists():
            return "missing", where["file"]
        return ("ok" if literal_in(path, wanted) else "differs"), "not in %s" % where["file"]
    table = {"android": tables.android, "ios": tables.ios, "desktop": tables.desktop}[client]
    if where not in table:
        return "missing", where
    now = normalize(client, table[where])
    return ("ok" if now == wanted else "differs"), now


def key_name(entry: dict, client: str) -> str:
    where = entry.get(client)
    if isinstance(where, dict):
        return where.get("array") and "%s[%d]" % (where["array"], where["index"]) or where.get("file", "?")
    return str(where)


def run(words: dict, root: Path, only: list[str], out) -> tuple[int, int]:
    """Prints what differs; returns (rows that differ or wait to be added, keys not found)."""
    tables = Tables(root, words["clients"])
    open_rows = 0
    missing = 0
    for client in only:
        lines = []
        for entry in words["words"]:
            state, detail = check_entry(tables, entry, client)
            wanted = contract_text(entry, client) if state != "none" else ""
            if state == "differs" and isinstance(entry.get(client), dict) and "file" in entry[client]:
                open_rows += 1
                lines.append("  %s: %r is not a string of %s" % (entry["id"], wanted, entry[client]["file"]))
            elif state == "differs":
                open_rows += 1
                lines.append("  %s (%s): %r -> %r" % (entry["id"], key_name(entry, client), detail, wanted))
            elif state == "add":
                open_rows += 1
                lines.append("  %s: add %r (%s)" % (entry["id"], wanted, entry["where"]))
            elif state == "missing":
                missing += 1
                lines.append("  %s: key not found: %s" % (entry["id"], detail))
        print("%s: %s" % (client, "%d to change" % len(lines) if lines else "as the contract"), file=out)
        for line in lines:
            print(line, file=out)
    return open_rows, missing


def tm_gaps(words: dict, tm_dir: Path, out) -> int:
    """Each text of the contract that a language of the translation memory lacks, with those languages. ru, ar and zh
    are seeded from the client files (tm.py seed), so a text the clients already carry can be listed for them until
    the next seed."""
    texts = set()
    for entry in words["words"]:
        for client in CLIENTS:
            if entry.get(client) is not None:
                texts.add(contract_text(entry, client))
    lacking: dict[str, list[str]] = {}
    for path in sorted(tm_dir.glob("*.json")):
        memory = json.loads(path.read_text(encoding="utf-8"))
        known = set(memory.get("texts", {})) | set(memory.get("same_as_english", []))
        for text in texts - known:
            lacking.setdefault(text, []).append(path.stem)
    for text in sorted(lacking):
        print("%r: not in %d (%s)" % (text, len(lacking[text]), ", ".join(lacking[text])), file=out)
    if not lacking:
        print("every text of the contract is in the translation memory", file=out)
    return len(lacking)


# ---- Self-test ----

class SelfTest(unittest.TestCase):
    def test_placeholders(self):
        self.assertEqual(normalize("android", "Erase after %1$s wrong tries"), "Erase after {1} wrong tries")
        self.assertEqual(normalize("android", "%s of %d"), "{1} of {2}")
        self.assertEqual(normalize("ios", "Try again in %@."), "Try again in {1}.")
        self.assertEqual(normalize("ios", "%2$@ and %1$@"), "{2} and {1}")
        self.assertEqual(normalize("desktop", "Try again in %1."), "Try again in {1}.")
        self.assertEqual(normalize("desktop", "%L1 of %2, %n files"), "{1} of {2}, {n} files")
        self.assertEqual(normalize("desktop", "100%"), "100%")

    def test_android_escapes(self):
        self.assertEqual(android_unescape("Turned off, others don\\'t see"), "Turned off, others don't see")
        self.assertEqual(android_unescape('"  spaced  "'), "  spaced  ")

    def _tree(self, folder: Path):
        values = folder / "values"
        values.mkdir()
        (values / "strings_a.xml").write_text(
            '<resources><string name="pd_lock_title">App lock</string>'
            '<string name="air_lock_wait">Too many tries. Try again in %1$s.</string>'
            '<string-array name="q"><item>High</item><item>Medium</item></string-array></resources>',
            encoding="utf-8")
        (folder / "Localizable.strings").write_text(
            '/* c */\n"air_security_pin" = "Ask for a PIN";\n"air_lock_wait" = "Too many tries. Try again in %@.";\n',
            encoding="utf-8")
        (folder / "airstrings.cpp").write_text(
            '    {Text::LockSetting, QT_TRANSLATE_NOOP3("Air", "Lock", "switch")},\n'
            '    {Text::LockWait, QT_TRANSLATE_NOOP3("Air", "Too many tries. Try again in %1.", "wait")},\n',
            encoding="utf-8")
        (folder / "form.ui").write_text("<ui><string>Call sound</string><string>Q &amp; A</string></ui>",
                                        encoding="utf-8")
        return {"android": {"strings": "values"}, "ios": {"strings": "Localizable.strings"},
                "desktop": {"strings": "airstrings.cpp"}}

    def test_states(self):
        with tempfile.TemporaryDirectory() as name:
            folder = Path(name)
            clients = self._tree(folder)
            tables = Tables(folder, clients)
            switch = {"id": "lock.switch", "where": "", "en": "App lock", "android": "pd_lock_title",
                      "ios": "air_security_pin", "desktop": "LockSetting"}
            self.assertEqual(check_entry(tables, switch, "android"), ("ok", "App lock"))
            self.assertEqual(check_entry(tables, switch, "ios"), ("differs", "Ask for a PIN"))
            self.assertEqual(check_entry(tables, switch, "desktop"), ("differs", "Lock"))
            wait = {"id": "w", "where": "", "en": "Too many tries. Try again in {1}.", "android": "air_lock_wait",
                    "ios": "air_lock_wait", "desktop": "LockWait"}
            for client in CLIENTS:
                self.assertEqual(check_entry(tables, wait, client)[0], "ok", client)
            items = {"id": "q", "where": "", "en": "Medium", "android": {"array": "q", "index": 1}, "ios": "new",
                     "desktop": None}
            self.assertEqual(check_entry(tables, items, "android")[0], "ok")
            self.assertEqual(check_entry(tables, items, "ios")[0], "add")
            self.assertEqual(check_entry(tables, items, "desktop")[0], "none")
            form = {"id": "f", "where": "", "en": "Call sound", "android": "nope", "ios": None,
                    "desktop": {"file": "form.ui"}}
            self.assertEqual(check_entry(tables, form, "desktop")[0], "ok")
            self.assertEqual(check_entry(tables, form, "android")[0], "missing")
            amp = dict(form, en="Q & A")
            self.assertEqual(check_entry(tables, amp, "desktop")[0], "ok")
            per = {"id": "p", "where": "", "en": {"phones": "on this device", "desktop": "on this computer"}}
            self.assertEqual(contract_text(per, "ios"), "on this device")
            self.assertEqual(contract_text(per, "desktop"), "on this computer")

    def test_contract_file(self):
        words = json.loads(WORDS.read_text(encoding="utf-8"))
        ids = [entry["id"] for entry in words["words"]]
        self.assertEqual(len(ids), len(set(ids)), "ids are unique")
        for entry in words["words"]:
            for client in CLIENTS:
                self.assertIn(client, entry, entry["id"])
                if entry[client] is not None:
                    text = contract_text(entry, client)
                    self.assertNotRegex(text, "[\u2013\u2014\u2026]", entry["id"])


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--client", choices=CLIENTS, action="append")
    parser.add_argument("--check", action="store_true", help="exit 1 while any row differs or waits to be added")
    parser.add_argument("--tm", action="store_true", help="the contract's texts the translation memory lacks")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        result = unittest.TextTestRunner(verbosity=1).run(unittest.defaultTestLoader.loadTestsFromTestCase(SelfTest))
        return 0 if result.wasSuccessful() else 1
    words = json.loads(WORDS.read_text(encoding="utf-8"))
    if args.tm:
        tm_gaps(words, TM_DIR, sys.stdout)
        return 0
    open_rows, missing = run(words, ROOT, args.client or list(CLIENTS), sys.stdout)
    if missing:
        print("%d keys not found: settings_words.json or a client's table changed" % missing, file=sys.stderr)
        return 2
    if args.check and open_rows:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
