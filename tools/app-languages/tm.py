#!/usr/bin/env python3
"""The translation memory of the apps (docs/APP-LANGUAGES.md, section 6).

A translation is made once per unique English text, not per key: tools/app-languages/tm/<code>.json maps each text,
its placeholders written {1}, {2} (Qt's %n as {n}, %L1 as {L1}), to its translation, a plain text or plural forms by
CLDR category; "keys" holds the translation of one key whose meaning differs from the others with the same text. The
files of each client are written from it.

  tm.py seed                    tm/ru|ar|zh.json from the files of the clients (they stay the truth for those three),
                                and into every other language's TM the site's words where the English is the same
  tm.py export --lang de        the texts de lacks, and the counts it holds without a plural form de needs ("lacks"),
                                with keys, files, comments, nearby keys, placeholders, the plural forms de needs,
                                length notes, glossary words, ru/ar/zh and the inherited text to re-read
  tm.py import --lang de        writes de's iOS .strings/.stringsdict, Android values-de/*.xml and desktop de.ts
  tm.py check                   every language written from its TM still matches it and has every plural form
                                its counts need (design/check.sh); it warns about texts and keys no client uses
                                any more
  tm.py prune --lang de [--out FILE]    removes from tm/de.json the texts, keys and same_as_english entries no
                                client uses any more, prints them, and keeps a copy of them in FILE; --all: every
                                language
  tm.py status                  how much of each language the TM holds
  tm.py --self-test

Standard library only.
"""

from __future__ import annotations

import argparse
import collections
import contextlib
import io
import json
import plistlib
import re
import shutil
import sys
import tempfile
import unittest
import unittest.mock
import xml.etree.ElementTree as ElementTree
from dataclasses import dataclass
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import check_app_languages as apps  # noqa: E402  (the checker of the same folder)

ROOT = HERE.parents[1]
TM_DIR = "tools/app-languages/tm"
SITE_DIR = "tools/site-i18n"
GENERATOR = "tools/app-languages/tm.py"
# Written by design/system/build.py from tokens.json, not from the TM.
ANDROID_GENERATED = {"kq_theme_names.xml", "kq_pattern_names.xml"}
# Site strings whose English is an app string with another meaning: initials of a made-up name ("OK"), severities of
# the changelog ("Low", "Medium"), a page of the site ("Downloads"), platforms ("Desktop", the app's camera input;
# "Windows", the desktop's settings of its own windows: glossary.json keep_notes) and the privacy policy's heading
# "Contact" (contact us; in the apps a person of the contact list: the invitation page's word is @link.contact).
SITE_AMBIGUOUS = {"OK", "Low", "low", "Medium", "medium", "Critical", "critical", "Important", "important", "Desktop",
                  "Downloads", "Windows", "Contact"}
# The languages whose client files are the truth: their TM is seeded from the files and never written back.
CLIENT_TRUTH = ("en", "ru", "ar", "zh")
# The CLDR category of each Qt numerus form, in Qt's order, where Qt has more than two forms.
QT_FORM_CATEGORIES = {
    "ar": ("zero", "one", "two", "few", "many", "other"),
    "ru": ("one", "few", "many"), "uk": ("one", "few", "many"), "be": ("one", "few", "many"),
    "pl": ("one", "few", "many"),
    "bs": ("one", "few", "other"), "hr": ("one", "few", "other"), "sr": ("one", "few", "other"),
    "cs": ("one", "few", "other"), "sk": ("one", "few", "other"), "lt": ("one", "few", "other"),
    "ro": ("one", "few", "other"),
    "sl": ("one", "two", "few", "other"),
}
TOKEN = re.compile(r"\{(L?\d{1,2}|L?n)\}")
# Words that travel in messages (the head of a reply, the line of a forward, the label of a file or an album) and that
# the clients recognise in English, Russian, Arabic and Chinese only (tools/replies, tools/forwards). A client in any
# other language writes them in English and shows them in its own (docs/APP-LANGUAGES.md, decision 5).
WIRE = {
    "ios": {"Localizable:" + key for key in ("chat_forwarded_from_format", "chat_forwarded_noname", "media_label_photo",
                                             "media_label_video", "media_label_audio", "media_label_file",
                                             "voice_message_label", "chat_reply_self_name", "push_album_photos",
                                             "push_album_videos", "push_album_holds_format", "push_album_title_format")},
    "android": {"chat_forwarded_from_format", "chat_forwarded_noname", "forward_source_you", "media_label_photo",
                "media_label_video", "media_label_audio", "voice_message_label", "chat_ft_generic_file",
                "album_photos", "album_videos", "album_photos_videos", "album_words", "chat_reply_self_name"},
    "desktop": {"Forwarded from %1", "Forwarded", "Voice message", "Video", "Photo", "%n photo(s)", "%n video(s)",
                "%1, %2", "Album: %1"},
}


def on_the_wire(unit: "Unit") -> bool:
    if unit.client == "desktop":
        return unit.key.startswith("Air|") and unit.key.split("|")[1] in WIRE["desktop"]
    return unit.key in WIRE.get(unit.client, set())


# ---- placeholders --------------------------------------------------------------------------------------------------

class PlaceholderError(ValueError):
    pass


def numbered(spelling: str, position: str) -> str:
    """A printf placeholder with its position written: %@ at 2 is %2$@."""
    if re.match(r"%\d+\$", spelling):
        return spelling
    return "%" + position + "$" + spelling[1:]


def denormalize(translated: str, english: str, style: str) -> str:
    """translated, written with the placeholders of english in the client's syntax. Each {position} becomes the
    English placeholder of that position; where the translation keeps the English order, as the English spells
    them, else numbered."""
    english_spots = apps.spots(english, style)
    spelling = {}
    for _, _, position, spelt in english_spots:
        spelling.setdefault(position, spelt)
    tokens = TOKEN.findall(translated)
    for position in tokens:
        if position not in spelling:
            raise PlaceholderError("{%s} is no placeholder of the English %r" % (position, english))
    if style == "qt":
        return TOKEN.sub(lambda m: "%" + m.group(1), translated)
    in_order = tokens == [position for _, _, position, _ in english_spots]
    queue = iter([spelt for _, _, _, spelt in english_spots])
    if in_order:
        return TOKEN.sub(lambda m: next(queue), translated)
    return TOKEN.sub(lambda m: numbered(spelling[m.group(1)], m.group(1)), translated)


# ---- the units: one English text of one key of one client ----------------------------------------------------------

@dataclass
class Unit:
    client: str
    key: str
    english: str
    style: str
    file: str
    comment: str = ""
    near: tuple = ()
    plural: bool = False
    index: int | None = None
    formatted: bool = True

    @property
    def uid(self) -> str:
        return "%s:%s%s" % (self.client, self.key, "" if self.index is None else "[%d]" % self.index)

    @property
    def norm(self) -> str:
        return apps.normalize(self.english, self.style) if self.formatted else self.english


def strings_entries(text: str) -> list[tuple[str, str, str]]:
    """The key, value and comment of each entry of a .strings file, in its order."""
    tokens = list(apps.strings_tokens(text, comments=True))
    entries, comment, i = [], "", 0
    while i < len(tokens):
        token = tokens[i]
        if isinstance(token, apps.StringsComment):
            comment = str(token)
            i += 1
            continue
        if i + 1 < len(tokens) and tokens[i + 1] == ";":
            entries.append((token, token, comment))
            i += 2
        else:
            entries.append((token, tokens[i + 2], comment))
            i += 4
        comment = ""
    return entries


def xml_with_comments(path: Path):
    return ElementTree.parse(path, parser=ElementTree.XMLParser(target=ElementTree.TreeBuilder(insert_comments=True)))


def android_string_files(root: Path) -> list[Path]:
    files = []
    for path in sorted((root / apps.ANDROID_RES / "values").glob("*.xml")):
        # The words of the libraries are not the app's English (docs/APP-LANGUAGES.md, 3): a language's file of them
        # is written by hand (values-pa-rPK/strings_library.xml), and an import must neither write nor remove it.
        if path.name in ANDROID_GENERATED or path.name in apps.ANDROID_LIBRARY_WORDS:
            continue
        if re.search(r"<(string|plurals|string-array) ", path.read_text("utf-8")):
            files.append(path)
    return files


def ios_count_keys(root: Path, languages: list[str]) -> set:
    shipped = [apps.load_ios(root, code) for code in languages]
    return {key for entries in shipped if entries for key, entry in entries.items() if entry.forms is not None}


def collect_units(root: Path) -> list[Unit]:
    codes = [language["code"] for language in apps.load_languages(root)]
    units: list[Unit] = []
    # iOS
    english = root / apps.IOS_DIR / "en.lproj"
    count_keys = ios_count_keys(root, codes)
    for table in apps.IOS_TABLES:
        rel = "%s/en.lproj/%s.strings" % (apps.IOS_DIR, table)
        entries = strings_entries((root / rel).read_text("utf-8")) if (root / rel).is_file() else []
        plurals_path = english / (table + ".stringsdict")
        plurals = plistlib.loads(plurals_path.read_bytes()) if plurals_path.is_file() else {}
        names = [key for key, _, _ in entries] + sorted(k for k in plurals if k not in {e[0] for e in entries})
        values = {key: value for key, value, _ in entries}
        comments = {key: comment for key, _, comment in entries}
        for index, key in enumerate(names):
            text = apps.stringsdict_entry(plurals[key]).other() if key in plurals else values[key]
            units.append(Unit("ios", table + ":" + key, text, "printf", rel, comments.get(key, ""),
                              tuple(names[max(index - 1, 0):index] + names[index + 1:index + 2]),
                              plural=(table + ":" + key) in count_keys or key in plurals))
    # Android
    values_arrays = apps.android_value_arrays(root)
    for path in android_string_files(root):
        rel = str(path.relative_to(root))
        elements, comment = [], ""
        for element in xml_with_comments(path).getroot():
            if element.tag is ElementTree.Comment:
                comment = (element.text or "").strip()
                continue
            name = element.get("name")
            if element.tag in ("string", "plurals", "string-array") and name and \
                    element.get("translatable") != "false" and name not in values_arrays:
                elements.append((element, comment))
            comment = ""
        names = [element.get("name") for element, _ in elements]
        for index, (element, comment) in enumerate(elements):
            name, near = element.get("name"), tuple(names[max(index - 1, 0):index] + names[index + 1:index + 2])
            formatted = element.get("formatted") != "false"
            if element.tag == "string":
                units.append(Unit("android", name, apps.android_text(element), "java", rel, comment, near,
                                  formatted=formatted))
            elif element.tag == "plurals":
                forms = {item.get("quantity"): apps.android_text(item) for item in element}
                units.append(Unit("android", name, forms.get("other", ""), "java", rel, comment, near, plural=True,
                                  formatted=formatted))
            else:
                for item_index, item in enumerate(element):
                    units.append(Unit("android", name, apps.android_text(item), "java", rel, comment, near,
                                      index=item_index, formatted=formatted))
    # The desktop: the messages of the reference file, the source text being the English.
    rel = "%s/%s.ts" % (apps.DESKTOP_TS, apps.desktop_code(apps.DESKTOP_REFERENCE))
    for context, message in desktop_messages(root / rel):
        key = context + "|" + message["source"] + "|" + message["comment"]
        if context == "QApplication" and message["source"] == "LTR":
            continue  # written from the language's direction (docs/APP-LANGUAGES.md, rule 7)
        note = "; ".join(part for part in (message["comment"], message["extracomment"]) if part)
        units.append(Unit("desktop", key, message["source"], "qt", apps.DESKTOP_TS, note, (context,),
                          plural=message["numerus"]))
    # The names of the design tokens.
    for key, names in apps.load_tokens(root).items():
        what = "the name of a theme" if key.startswith("themes.") else "the name of a chat background pattern"
        units.append(Unit("tokens", key, names.get(apps.SOURCE, ""), "printf", apps.TOKENS_JSON, what))
    return units


def desktop_messages(path: Path):
    """(context, message) of a .ts file in its order; a message: source, comment, extracomment, numerus."""
    if not path.is_file():
        return
    for context in ElementTree.parse(path).getroot().iter("context"):
        name = context.findtext("name") or ""
        for message in context.iter("message"):
            translation = message.find("translation")
            if translation is not None and translation.get("type") in ("vanished", "obsolete"):
                continue
            yield name, {"source": message.findtext("source") or "", "comment": message.findtext("comment") or "",
                         "extracomment": message.findtext("extracomment") or "",
                         "numerus": message.get("numerus") == "yes"}


# ---- what a language's client files say, in the TM's form ------------------------------------------------------------

def qt_categories(code: str) -> tuple:
    count = apps.QT_NUMERUS_FORMS.get(code)
    if count is None:
        raise KeyError("no Qt numerus rule known for %s" % code)
    if count == 1:
        return ("other",)
    if count == 2:
        return ("one", "other")
    if code not in QT_FORM_CATEGORIES:
        raise KeyError("the categories of Qt's %d forms of %s are not known: add them to QT_FORM_CATEGORIES" % (
            count, code))
    return QT_FORM_CATEGORIES[code]


def client_values(root: Path, code: str, units: list[Unit]) -> dict:
    """uid to what code's files say for it, placeholders written {position}: a text or {category: text}."""
    ios = apps.load_ios(root, code) or {}
    android = apps.load_android(root, None if code == apps.SOURCE else code) or {}
    desktop = apps.load_desktop(root, code) or {}
    tokens = apps.load_tokens(root)
    out = {}
    for unit in units:
        style = unit.style if unit.formatted else "none"

        def norm(text: str) -> str:
            return apps.normalize(text, style) if style != "none" else text

        if unit.client == "ios":
            entry = ios.get(unit.key)
            if entry is not None:
                out[unit.uid] = {c: norm(t) for c, t in entry.forms.items()} if entry.forms else norm(entry.text)
        elif unit.client == "android":
            entry = android.get(unit.key)
            if entry is None:
                continue
            if unit.index is not None:
                if entry.items is not None and unit.index < len(entry.items):
                    out[unit.uid] = norm(entry.items[unit.index])
            elif entry.forms is not None:
                out[unit.uid] = {c: norm(t) for c, t in entry.forms.items()}
            elif entry.text is not None:
                out[unit.uid] = norm(entry.text)
        elif unit.client == "desktop":
            entry = desktop.get(unit.key)
            if entry is None or entry.unfinished:
                continue
            if unit.plural:
                forms = entry.items or []
                categories = qt_categories(code)
                if len(forms) == len(categories) and all(forms):
                    out[unit.uid] = {c: norm(t) for c, t in zip(categories, forms)}
            elif (entry.text or "").strip():
                out[unit.uid] = norm(entry.text)
        else:
            text = tokens.get(unit.key, {}).get(code)
            if text:
                out[unit.uid] = text
    return out


# ---- the TM files --------------------------------------------------------------------------------------------------

def tm_path(root: Path, code: str) -> Path:
    return root / TM_DIR / (code + ".json")


def load_tm(root: Path, code: str) -> dict:
    path = tm_path(root, code)
    tm = json.loads(path.read_text("utf-8")) if path.is_file() else {}
    tm.setdefault("language", code)
    tm.setdefault("source", "clients" if code in CLIENT_TRUTH else "tm")
    tm.setdefault("generated", False)
    for part in ("texts", "keys", "from"):
        tm.setdefault(part, {})
    tm.setdefault("same_as_english", [])
    return tm


def with_letters(code: str, tm: dict) -> dict:
    """KHANDAQ (19.12.2026): every text and key of the TM of language code as the apps write it
    (check_app_languages.LANGUAGE_LETTERS: Uzbek's turned comma U+02BB as U+2018, which Plex Sans draws in
    proportion), plural forms too; a TM is saved so and the clients are written from it, whatever a translator typed."""
    if code not in apps.LANGUAGE_LETTERS:
        return tm
    for part in ("texts", "keys"):
        for source, value in tm.get(part, {}).items():
            if isinstance(value, dict):
                tm[part][source] = {form: apps.written_letters(code, text) for form, text in value.items()}
            elif isinstance(value, str):
                tm[part][source] = apps.written_letters(code, value)
    return tm


def save_tm(root: Path, tm: dict) -> None:
    with_letters(tm["language"], tm)
    tm["comment"] = (
        "Translation memory of the apps (docs/APP-LANGUAGES.md, section 6), written and read by %s. texts: unique "
        "English text, placeholders as {1} {2} ({n} the count of a Qt plural), to its translation: a text, or "
        "plural forms by CLDR category. keys: one key's translation where its meaning differs from the text's. "
        "from: where a translation came from when not from a translator (site: tools/site-i18n). same_as_english: "
        "texts that are rightly the English in this language (the checker takes them). source 'clients': "
        "the client files are the truth and this file is seeded from them; 'tm': this file is the truth and "
        "'generated' says whether the client files were written from it." % GENERATOR)
    tm["same_as_english"] = sorted(set(tm.get("same_as_english", [])))
    path = tm_path(root, tm["language"])
    path.parent.mkdir(parents=True, exist_ok=True)
    # Bytes, so a Windows checkout gets the LF of every other platform, not CRLF.
    path.write_bytes((json.dumps(tm, ensure_ascii=False, indent=1, sort_keys=True) + "\n").encode("utf-8"))


def lookup(tm: dict, unit: Unit):
    if unit.uid in tm["keys"]:
        return tm["keys"][unit.uid]
    if unit.norm in tm["texts"]:
        return tm["texts"][unit.norm]
    return unit.norm if unit.norm in tm.get("same_as_english", ()) else None


def seed_from_clients(root: Path, code: str, units: list[Unit]) -> dict:
    """The TM of a language whose files are the truth: the most common translation of each text, the others by key."""
    values = client_values(root, code, units)
    by_text = collections.defaultdict(list)
    for unit in units:
        if unit.uid in values:
            by_text[unit.norm].append((unit.uid, values[unit.uid]))
    tm = {"language": code, "source": "clients", "generated": False, "texts": {}, "keys": {}, "from": {},
          "same_as_english": []}
    for text, found in by_text.items():
        counts = collections.Counter(json.dumps(value, ensure_ascii=False, sort_keys=True) for _, value in found)
        best = json.loads(counts.most_common(1)[0][0])
        tm["texts"][text] = best
        for uid, value in found:
            if value != best:
                tm["keys"][uid] = value
    return tm


def seed_from_site(root: Path, tm: dict, units: list[Unit]) -> int:
    """The site's translation of every app text whose English is a site string, where the TM has none yet. A text the
    TM keeps as rightly the English (same_as_english) has one: the apps' reader chose it, as es and pt did "Emoji"."""
    path = root / SITE_DIR / (tm["language"] + ".json")
    if not path.is_file():
        return 0
    site = json.loads(path.read_text("utf-8")).get("strings", {})
    added = 0
    for text in sorted({unit.norm for unit in units}):
        value = site.get(text)
        if not value or text in SITE_AMBIGUOUS or text.startswith("@") or re.search(r"<t\d|\{\d", value):
            continue
        if text not in tm["texts"] and text not in tm.get("same_as_english", ()):
            tm["texts"][text] = value
            tm["from"][text] = "site"
            if value == text:
                tm.setdefault("same_as_english", []).append(text)  # the site's reader kept the English word
            added += 1
    return added


# ---- writing the client files ----------------------------------------------------------------------------------------

@dataclass
class Written:
    files: dict  # path relative to the root: text or bytes, None to delete
    faults: list  # (uid, why)


def needs(code: str) -> tuple:
    return apps.PLURAL_CATEGORIES.get(code, ("other",))


def as_forms(value) -> dict:
    return value if isinstance(value, dict) else {"other": value}


def as_text(value) -> str:
    return value.get("other", "") if isinstance(value, dict) else value


CATEGORY_ORDER = ("zero", "one", "two", "few", "many", "other")


def plural_free(root: Path, code: str) -> set:
    """The units of code whose count is rightly one text, by uid: exceptions.json plural_free (the checker's rule 3)."""
    path = root / apps.EXCEPTIONS_JSON
    table = json.loads(path.read_text("utf-8")).get("plural_free", {}) if path.is_file() else {}
    return {"%s:%s" % (client, key) for client, keys in table.get(code, {}).items() for key in keys}


def lacking_forms(code: str, tm: dict, unit: Unit, free: set = frozenset()) -> list:
    """The plural categories a count unit needs in code and its TM entry lacks: CLDR's on iOS and Android; on the
    desktop the forms of Qt that the language tells apart (import writes "other" for a form of Qt that CLDR does not
    have, as Qt's second form of Tajik). One text stands for "other" only, so a count whose English became one after
    the TM held its text (a text for one form) lacks the rest; a language of one form is whole with one text, and so
    is a unit of free (plural_free)."""
    value = lookup(tm, unit) if unit.plural and unit.uid not in free else None
    if value is None:
        return []
    wanted = needs(code)
    if unit.client == "desktop":
        wanted = [category for category in qt_categories(code) if category in wanted]
    forms = as_forms(value)
    return [category for category in CATEGORY_ORDER if category in wanted and category not in forms]


def checked(unit: Unit, text: str, category: str | None, faults: list) -> bool:
    """Whether a written text keeps the English placeholders and the house rule; a fault is noted and left out."""
    fault = ""
    if unit.formatted:
        fault = apps.placeholder_fault(unit.english, text, unit.style, category in apps.COUNT_OPTIONAL,
                                       numerus=unit.client == "desktop" and unit.plural)
    glyphs = [name for glyph, name in apps.BANNED_GLYPHS.items() if glyph in text]
    if glyphs and not fault:
        fault = "the house rule bans the " + ", ".join(glyphs)
    if fault:
        faults.append((unit.uid, fault))
    return not fault


def render(unit: Unit, text: str) -> str:
    return denormalize(text, unit.english, unit.style) if unit.formatted else text


def strings_quote(text: str) -> str:
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n").replace("\t", "\\t") + '"'


def strings_line(unit: Unit, key: str, written: str) -> str:
    """One entry of a .strings file, with the comment of its English."""
    comment = unit.comment.replace("*/", "* /")
    return ("/* %s */\n" % comment if comment else "") + "%s = %s;\n" % (strings_quote(key), strings_quote(written))


def generate_ios(root: Path, code: str, tm: dict, units: list[Unit], out: Written) -> None:
    english = root / apps.IOS_DIR / "en.lproj"
    folder = "%s/%s.lproj" % (apps.IOS_DIR, apps.ios_code(code))
    for table in apps.IOS_TABLES:
        plurals_path = english / (table + ".stringsdict")
        english_plurals = plistlib.loads(plurals_path.read_bytes()) if plurals_path.is_file() else {}
        lines, plurals = [], {}
        for unit in (u for u in units if u.client == "ios" and u.key.startswith(table + ":")):
            value = lookup(tm, unit)
            if value is None:
                continue
            key = unit.key.split(":", 1)[1]
            try:
                if isinstance(value, dict) and needs(code) != ("other",):
                    forms = {}
                    for category, text in value.items():
                        written = render(unit, text)
                        if checked(unit, written, category, out.faults):
                            forms[category] = written
                    if "other" not in forms:
                        continue
                    spec, variable, kind = plural_spec(english_plurals.get(key), unit)
                    plurals[key] = {"NSStringLocalizedFormatKey": spec,
                                    variable: dict({"NSStringFormatSpecTypeKey": "NSStringPluralRuleType",
                                                    "NSStringFormatValueTypeKey": kind}, **forms)}
                    # Its form for "other" goes into the .strings too, as the files of English, Russian and Arabic
                    # hold a count: the .stringsdict wins where both hold the key, and what reads the .strings alone
                    # (tests, tools) finds every key of the English there.
                    lines.append(strings_line(unit, key, forms["other"]))
                    continue
                written = render(unit, as_text(value))
            except PlaceholderError as error:
                out.faults.append((unit.uid, str(error)))
                continue
            if checked(unit, written, None, out.faults):
                lines.append(strings_line(unit, key, written))
        header = "/* Generated by %s from %s/%s.json. Do not edit by hand. */\n\n" % (GENERATOR, TM_DIR, code)
        out.files["%s/%s.strings" % (folder, table)] = header + "\n".join(lines) if lines else None
        out.files["%s/%s.stringsdict" % (folder, table)] = (
            plistlib.dumps(plurals, sort_keys=True) if plurals else None)


def plural_spec(english_entry: dict | None, unit: Unit) -> tuple[str, str, str]:
    """The format key, the variable and its value type of a .stringsdict entry: the English entry's, or, for a key
    the English says without plural forms, its first whole number by its position."""
    if english_entry:
        outer = english_entry["NSStringLocalizedFormatKey"]
        match = re.search(r"%(?:\d+\$)?#@(\w+)@", outer)
        variable = match.group(1)
        return match.group(0), variable, english_entry[variable].get("NSStringFormatValueTypeKey", "d")
    for _, _, position, spelt in apps.spots(unit.english, "printf"):
        kind = re.sub(r"^%(\d+\$)?", "", spelt)
        if kind[-1] in "diuxXo":
            return "%" + position + "$#@count@", "count", kind.lstrip("-+ 0#',.0123456789")
    raise PlaceholderError("no whole number in %r to count by" % unit.english)


def android_escape(text: str) -> str:
    out = text.replace("\\", "\\\\").replace("'", "\\'").replace('"', '\\"').replace("\n", "\\n").replace("\t", "\\t")
    out = out.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    if out.startswith(("@", "?")):
        out = "\\" + out
    if out != out.strip():
        out = '"' + out + '"'
    return out


def generate_android(root: Path, code: str, tm: dict, units: list[Unit], out: Written) -> None:
    folder = "%s/values-%s" % (apps.ANDROID_RES, apps.android_qualifier(code))
    android = [unit for unit in units if unit.client == "android"]
    for path in android_string_files(root):
        rel = str(path.relative_to(root))
        mine = [unit for unit in android if unit.file == rel]
        lines, done = [], set()
        for unit in mine:
            if unit.key in done:
                continue
            done.add(unit.key)
            attribute = "" if unit.formatted else ' formatted="false"'
            try:
                if unit.index is not None:
                    items = [u for u in mine if u.key == unit.key]
                    texts = []
                    for item in items:
                        value = lookup(tm, item)
                        if value is None:
                            break
                        written = render(item, as_text(value))
                        if not checked(item, written, None, out.faults):
                            break
                        texts.append(written)
                    if len(texts) == len(items):
                        lines.append('    <string-array name="%s"%s>\n%s    </string-array>' % (
                            unit.key, attribute, "".join("        <item>%s</item>\n" % android_escape(t)
                                                         for t in texts)))
                    continue
                value = lookup(tm, unit)
                if value is None:
                    continue
                if unit.plural:
                    items = []
                    for category in apps.PLURAL_KEYS:
                        if category in as_forms(value):
                            written = render(unit, as_forms(value)[category])
                            if checked(unit, written, category, out.faults):
                                items.append('        <item quantity="%s">%s</item>\n' % (
                                    category, android_escape(written)))
                    if items:
                        lines.append('    <plurals name="%s"%s>\n%s    </plurals>' % (unit.key, attribute,
                                                                                       "".join(items)))
                    continue
                written = render(unit, as_text(value))
            except PlaceholderError as error:
                out.faults.append((unit.uid, str(error)))
                continue
            if checked(unit, written, None, out.faults):
                lines.append('    <string name="%s"%s>%s</string>' % (unit.key, attribute, android_escape(written)))
        target = "%s/%s" % (folder, path.name)
        out.files[target] = ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Generated by %s from %s/%s.json. Do not '
                             'edit by hand. -->\n<resources>\n%s\n</resources>\n' % (
                                 GENERATOR, TM_DIR, code, "\n".join(lines))) if lines else None


def ts_escape(text: str) -> str:
    return (text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")
            .replace("'", "&apos;"))


def generate_desktop(root: Path, code: str, tm: dict, units: list[Unit], out: Written, direction: str) -> None:
    by_key = {unit.key: unit for unit in units if unit.client == "desktop"}
    reference = root / apps.DESKTOP_TS / (apps.desktop_code(apps.DESKTOP_REFERENCE) + ".ts")
    categories = qt_categories(code)
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<!DOCTYPE TS>",
             '<TS version="2.1" language="%s">' % apps.desktop_code(code)]
    context_open = None
    for context, message in desktop_messages(reference):
        if context != context_open:
            if context_open is not None:
                lines.append("</context>")
            lines += ["<context>", "    <name>%s</name>" % ts_escape(context)]
            context_open = context
        key = context + "|" + message["source"] + "|" + message["comment"]
        lines.append("    <message%s>" % (' numerus="yes"' if message["numerus"] else ""))
        lines.append("        <source>%s</source>" % ts_escape(message["source"]))
        if message["comment"]:
            lines.append("        <comment>%s</comment>" % ts_escape(message["comment"]))
        if message["extracomment"]:
            lines.append("        <extracomment>%s</extracomment>" % ts_escape(message["extracomment"]))
        translated = None
        if context == "QApplication" and message["source"] == "LTR":
            translated = "RTL" if direction == "rtl" else "LTR"
        elif key in by_key:
            unit = by_key[key]
            value = lookup(tm, unit)
            try:
                if value is not None and message["numerus"]:
                    forms = as_forms(value)
                    written = [render(unit, forms.get(category, forms.get("other", ""))) for category in categories]
                    if all(written) and all(checked(unit, form, category, out.faults)
                                            for form, category in zip(written, categories)):
                        translated = written
                elif value is not None:
                    written = render(unit, as_text(value))
                    if checked(unit, written, None, out.faults):
                        translated = written
            except PlaceholderError as error:
                out.faults.append((unit.uid, str(error)))
        if message["numerus"]:
            forms = translated or [""] * len(categories)
            lines.append("        <translation%s>" % ("" if translated else ' type="unfinished"'))
            lines += ["            <numerusform>%s</numerusform>" % ts_escape(form) for form in forms]
            lines.append("        </translation>")
        else:
            lines.append("        <translation%s>%s</translation>" % (
                "" if translated else ' type="unfinished"', ts_escape(translated or "")))
        lines.append("    </message>")
    if context_open is not None:
        lines.append("</context>")
    lines.append("</TS>")
    out.files["%s/%s.ts" % (apps.DESKTOP_TS, apps.desktop_code(code))] = "\n".join(lines) + "\n"


def generate(root: Path, code: str, tm: dict, units: list[Unit]) -> Written:
    directions = {language["code"]: language.get("dir", "ltr") for language in apps.load_languages(root)}
    out = Written({}, [])
    generate_ios(root, code, tm, units, out)
    generate_android(root, code, tm, units, out)
    generate_desktop(root, code, tm, units, out, directions.get(code, "ltr"))
    return out


def write(root: Path, written: Written) -> None:
    for rel, content in sorted(written.files.items()):
        path = root / rel
        if content is None:
            if path.is_file():
                path.unlink()
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        # Bytes either way, so a Windows checkout writes LF as every other platform does, not CRLF.
        path.write_bytes(content if isinstance(content, bytes) else content.encode("utf-8"))


# ---- comparing the TM with the files ---------------------------------------------------------------------------------

def expected(unit: Unit, value, code: str):
    """What the files hold for unit when written from value, in the TM's form."""
    if unit.client == "ios":
        if isinstance(value, dict) and needs(code) != ("other",):
            return value
        return as_text(value)
    if unit.client == "android":
        return as_forms(value) if unit.plural else as_text(value)
    if unit.client == "desktop" and unit.plural:
        forms = as_forms(value)
        return {category: forms.get(category, forms.get("other", "")) for category in qt_categories(code)}
    return as_text(value)


FILES_ONLY = "in the files, not in the TM"
TM_ONLY = "in the TM, not in the files"


def compare(root: Path, code: str, tm: dict, units: list[Unit]) -> list[tuple[str, str]]:
    """Where the files of code and its TM disagree: (uid, what). TM_ONLY for a key the files lack while the TM has
    its text, as another key of the same English."""
    found = client_values(root, code, units)
    # An Android array is written whole or not at all.
    partial = {unit.key for unit in units if unit.client == "android" and unit.index is not None
               and lookup(tm, unit) is None}
    differences = []
    for unit in units:
        if unit.client == "tokens" and tm.get("source") != "clients":
            continue  # design/system/build.py writes the names, from tokens.json (docs/APP-LANGUAGES.md, batch 0)
        value = lookup(tm, unit)
        if unit.client == "android" and unit.index is not None and unit.key in partial and tm["source"] == "tm":
            value = None
        have = found.get(unit.uid)
        if value is None and have is None:
            continue
        if value is None:
            differences.append((unit.uid, FILES_ONLY))
        elif have is None:
            differences.append((unit.uid, TM_ONLY))
        elif expected(unit, value, code) != have:
            differences.append((unit.uid, "the files say %r, the TM %r" % (have, expected(unit, value, code))))
    return differences


# ---- export ----------------------------------------------------------------------------------------------------------

# What a comment says of the room a text has: "short, as 5 min", "at most 20".
HINT = re.compile(r"[^;,.]*\b(short|shorter|at most \d+)\b[^;,.]*", re.I)


def export(root: Path, code: str, units: list[Unit], everything: bool = False) -> dict:
    tm = load_tm(root, code)
    references = {other: load_tm(root, other) for other in ("ru", "ar", "zh") if other != code}
    inherited = client_values(root, code, units) if tm.get("source") != "clients" else {}
    words = json.loads((root / apps.GLOSSARY_JSON).read_text("utf-8"))
    glossary = words.get("terms", [])
    keep_notes = words.get("keep_notes", {})
    groups = collections.OrderedDict()
    for unit in units:
        groups.setdefault(unit.norm, []).append(unit)
    free = plural_free(root, code)
    items = []
    translated = 0
    for text, members in groups.items():
        done = text in tm["texts"] or text in tm["same_as_english"] or all(unit.uid in tm["keys"] for unit in members)
        lacks = {category for unit in members for category in lacking_forms(code, tm, unit, free)}
        done = done and not lacks
        translated += done
        if done and not everything:
            continue
        placeholders = collections.OrderedDict()
        for unit in members:
            for _, _, position, spelt in apps.spots(unit.english, unit.style) if unit.formatted else []:
                placeholders.setdefault(position, {}).setdefault(unit.client, spelt)
        item = {
            "text": text,
            "plural": any(unit.plural for unit in members),
            "keys": [{"client": unit.client, "key": unit.uid.split(":", 1)[1], "file": unit.file,
                      "comment": unit.comment, "near": list(unit.near), "english": unit.english}
                     for unit in members],
            "placeholders": placeholders,
            "length": {"english": len(text),
                       "notes": sorted({m.group(0).strip() for unit in members for m in HINT.finditer(unit.comment)})},
            "glossary": [{"en": term["en"], code: term.get(code), "note": term.get("note", "")}
                         for term in glossary
                         if re.search(r"(?<![A-Za-z])" + re.escape(term["en"]) + r"(?![A-Za-z])", text, re.I)],
            "reference": {other: lookup(ref, members[0]) for other, ref in references.items()
                          if lookup(ref, members[0]) is not None},
        }
        kept = [{"word": word, "note": note} for word, note in keep_notes.items()
                if re.search(r"(?<![A-Za-z])" + re.escape(word) + r"(?![A-Za-z])", text)]
        if kept:
            item["keep"] = kept
        if any(on_the_wire(unit) for unit in members):
            item["wire"] = "travels in messages: the app shows this translation and writes the English on the wire"
        if item["plural"]:
            item["categories"] = list(needs(code))
            if any(unit.client == "desktop" and unit.plural for unit in members):
                item["qt_forms"] = list(qt_categories(code))
        seeds = {unit.uid: inherited[unit.uid] for unit in members if unit.uid in inherited}
        if seeds:
            item["inherited"] = seeds  # an old translation to read again, never to take as it is
        if done:
            item["translation"] = tm["texts"].get(text)
        if lacks:
            # A count the TM holds without every form the language needs: its forms to write, from what it holds.
            item["lacks"] = [category for category in CATEGORY_ORDER if category in lacks]
            item["translation"] = next(lookup(tm, unit) for unit in members if lacking_forms(code, tm, unit, free))
        items.append(item)
    language = next(entry for entry in apps.load_languages(root) if entry["code"] == code)
    return {"language": code, "english": language["english"], "native": language["native"],
            "dir": language.get("dir", "ltr"), "texts": len(groups), "translated": translated, "items": items}


# ---- commands --------------------------------------------------------------------------------------------------------

def command_seed(root: Path, units: list[Unit]) -> None:
    for language in apps.load_languages(root):
        code = language["code"]
        if code == apps.SOURCE:
            continue
        if code in CLIENT_TRUTH:
            tm = seed_from_clients(root, code, units)
            save_tm(root, tm)
            print("%s: %d texts and %d keys from the files of the clients" % (code, len(tm["texts"]), len(tm["keys"])))
            continue
        tm = load_tm(root, code)
        added = seed_from_site(root, tm, units)
        save_tm(root, tm)
        print("%s: %d texts from the site (%d in the TM)" % (code, added, len(tm["texts"])))


def command_status(root: Path, units: list[Unit]) -> None:
    texts = {unit.norm for unit in units}
    print("%d units, %d unique English texts" % (len(units), len(texts)))
    for language in apps.load_languages(root):
        code = language["code"]
        if code == apps.SOURCE:
            continue
        tm = load_tm(root, code)
        held = len([text for text in texts if text in tm["texts"]])
        print("  %-3s %5d of %d texts (%s%s)" % (code, held, len(texts), tm["source"],
                                                ", files written" if tm.get("generated") else ""))


def orphans(tm: dict, units: list[Unit]) -> dict:
    """What a TM holds that no client uses any more: texts no unit has as its English (with their "from"), keys of
    no unit, and same_as_english texts of no unit. A string removed from the English leaves them behind."""
    texts = {unit.norm for unit in units}
    uids = {unit.uid for unit in units}
    gone = sorted(text for text in tm["texts"] if text not in texts)
    return {"texts": {text: tm["texts"][text] for text in gone},
            "from": {text: tm["from"][text] for text in sorted(tm["from"]) if text not in texts},
            "keys": {uid: tm["keys"][uid] for uid in sorted(tm["keys"]) if uid not in uids},
            "same_as_english": sorted(text for text in tm.get("same_as_english", []) if text not in texts)}


def orphan_count(found: dict) -> int:
    return len(found["texts"]) + len(found["keys"]) + len(found["same_as_english"])


def command_prune(root: Path, codes: list[str], units: list[Unit], out: str | None) -> int:
    """Removes what no client uses any more from the TM of each language, prints it, and keeps a copy in out."""
    removed = {}
    for code in codes:
        tm = load_tm(root, code)
        found = orphans(tm, units)
        for text in found["texts"]:
            print("%s text: %s" % (code, json.dumps(text, ensure_ascii=False)))
            del tm["texts"][text]
        for text in found["from"]:
            del tm["from"][text]
        for uid in found["keys"]:
            print("%s key: %s" % (code, uid))
            del tm["keys"][uid]
        for text in found["same_as_english"]:
            print("%s same_as_english: %s" % (code, json.dumps(text, ensure_ascii=False)))
        tm["same_as_english"] = [text for text in tm["same_as_english"] if text not in found["same_as_english"]]
        if orphan_count(found):
            save_tm(root, tm)
            removed[code] = found
        print("%s: %d texts, %d keys and %d same_as_english entries removed" % (
            code, len(found["texts"]), len(found["keys"]), len(found["same_as_english"])), file=sys.stderr)
    if out:
        Path(out).write_text(json.dumps(removed, ensure_ascii=False, indent=1, sort_keys=True) + "\n", "utf-8")
    return 0


def command_check(root: Path, units: list[Unit]) -> int:
    """Every language whose files are written from its TM still matches it and holds every plural form its counts
    need; a warning names the languages whose TM holds texts or keys no client uses any more (tm.py prune), and
    those not written yet whose counts lack forms."""
    failed = set()
    left = []
    for language in apps.load_languages(root):
        tm = load_tm(root, language["code"])
        if language["code"] != apps.SOURCE and orphan_count(orphans(tm, units)):
            left.append("%s %d" % (language["code"], orphan_count(orphans(tm, units))))
        free = plural_free(root, language["code"])
        lacking = [] if tm["source"] != "tm" or language["code"] == apps.SOURCE else [
            (unit.uid, forms) for unit in units for forms in [lacking_forms(language["code"], tm, unit, free)] if forms]
        if lacking and tm.get("generated"):
            for uid, forms in lacking[:20]:
                print("%s %s: lacks the plural forms %s" % (language["code"], uid, " ".join(forms)))
            print("%s: %d count units lack plural forms: give them in %s/%s.json (%s export --lang %s lists them)" % (
                language["code"], len(lacking), TM_DIR, language["code"], GENERATOR, language["code"]))
            failed.add(language["code"])
        elif lacking:
            print("app translation memory: warning: %s: %d count units lack plural forms (%s export --lang %s lists "
                  "them)" % (language["code"], len(lacking), GENERATOR, language["code"]), file=sys.stderr)
        if tm["source"] != "tm" or not tm.get("generated"):
            continue
        differences = compare(root, language["code"], tm, units)
        for uid, what in differences[:20]:
            print("%s %s: %s" % (language["code"], uid, what))
        if differences:
            print("%s: %d differences: run %s import --lang %s" % (language["code"], len(differences), GENERATOR,
                                                                     language["code"]))
            failed.add(language["code"])
    if left:
        print("app translation memory: warning: texts and keys no client uses any more, run %s prune --lang <code>: "
              "%s" % (GENERATOR, ", ".join(left)), file=sys.stderr)
    print("app translation memory: %s" % ("%d languages out of date" % len(failed) if failed else "every generated "
                                           "language matches its TM"), file=sys.stderr)
    return 1 if failed else 0


def command_import(root: Path, code: str, units: list[Unit], check_only: bool) -> int:
    tm = load_tm(root, code)
    if check_only:
        differences = compare(root, code, tm, units)
        for uid, what in differences[:40]:
            print("%s: %s" % (uid, what))
        print("%s: %d units, %d differences between the TM and the files" % (code, len(units), len(differences)))
        return 1 if differences else 0
    if tm["source"] == "clients":
        print("%s: its client files are the truth (source 'clients'); %s seed reads them" % (code, GENERATOR),
              file=sys.stderr)
        return 1
    written = generate(root, code, with_letters(code, tm), units)
    for uid, why in written.faults:
        print("left out %s: %s" % (uid, why))
    write(root, written)
    tm["generated"] = True
    save_tm(root, tm)
    print("%s: %d files written, %d translations left out for their placeholders" % (
        code, len([c for c in written.files.values() if c is not None]), len(written.faults)))
    return 1 if written.faults else 0


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("command", nargs="?", choices=("seed", "export", "import", "check", "status", "prune"))
    parser.add_argument("--lang")
    parser.add_argument("--out", help="export: the JSON file (default: standard output); prune: a copy of what it "
                                      "removes")
    parser.add_argument("--all", action="store_true",
                        help="export: also the texts already translated; prune: every language")
    parser.add_argument("--check", action="store_true", help="import: compare the TM with the files, write nothing")
    parser.add_argument("--root", default=str(ROOT), help="the tree to work on (default: this repository)")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        suite = unittest.defaultTestLoader.loadTestsFromTestCase(SelfTest)
        return 0 if unittest.TextTestRunner(stream=sys.stdout, verbosity=1).run(suite).wasSuccessful() else 1
    if not args.command:
        parser.error("a command, or --self-test")
    root = Path(args.root)
    codes = [language["code"] for language in apps.load_languages(root)]
    if args.command in ("export", "import") and (not args.lang or args.lang not in codes or args.lang == apps.SOURCE):
        parser.error("--lang: one of %s" % ", ".join(c for c in codes if c != apps.SOURCE))
    if args.command == "prune" and not args.all and (not args.lang or args.lang not in codes
                                                     or args.lang == apps.SOURCE):
        parser.error("prune: --lang, one of %s, or --all" % ", ".join(c for c in codes if c != apps.SOURCE))
    units = collect_units(root)
    if args.command == "prune":
        return command_prune(root, [c for c in codes if c != apps.SOURCE] if args.all else [args.lang], units,
                             args.out)
    if args.command == "seed":
        command_seed(root, units)
        return 0
    if args.command == "status":
        command_status(root, units)
        return 0
    if args.command == "check":
        return command_check(root, units)
    if args.command == "import":
        return command_import(root, args.lang, units, args.check)
    report = export(root, args.lang, units, args.all)
    text = json.dumps(report, ensure_ascii=False, indent=1) + "\n"
    if args.out:
        Path(args.out).write_text(text, "utf-8")
    else:
        sys.stdout.write(text)
    print("%s: %d of %d texts translated, %d to translate" % (args.lang, report["translated"], report["texts"],
                                                               report["texts"] - report["translated"]),
          file=sys.stderr)
    return 0


# ---- self-test -------------------------------------------------------------------------------------------------------

@contextlib.contextmanager
def quiet():
    """What a command prints, kept out of the test's output."""
    with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
        yield


class SelfTest(unittest.TestCase):
    """The memory on a made-up tree: English, Russian (whole) and Persian (right to left), then the real tree."""

    def tree(self) -> Path:
        files = {
            apps.LANGUAGES_JSON: json.dumps({"languages": [
                {"code": "en", "english": "English", "native": "English", "dir": "ltr"},
                {"code": "ru", "english": "Russian", "native": "Русский", "dir": "ltr"},
                {"code": "fa", "english": "Persian", "native": "فارسی", "dir": "rtl"}]}),
            apps.EXCEPTIONS_JSON: json.dumps({}),
            apps.GLOSSARY_JSON: json.dumps({"keep": [], "terms": [{"en": "File", "ru": "Файл", "fa": "پرونده"}]}),
            apps.TOKENS_JSON: json.dumps({"themes": {"air": {"names": {"en": "Air", "ru": "Воздух"}}},
                                          "backgrounds": {"names": {}}}),
            SITE_DIR + "/fa.json": json.dumps({"strings": {"Send": "ارسال", "OK": "اوکی", "Never": "Never"}}),
            apps.IOS_DIR + "/en.lproj/Localizable.strings":
                '/* the send button */\n"send" = "Send";\n/* a file of someone */\n"from" = "%@ sent %d files";\n'
                '"ok" = "OK";\n"left" = "%d min left";\n',
            apps.IOS_DIR + "/en.lproj/Localizable.stringsdict": plistlib.dumps({"files": {
                "NSStringLocalizedFormatKey": "In transit: %#@n@", "n": {
                    "NSStringFormatSpecTypeKey": "NSStringPluralRuleType", "NSStringFormatValueTypeKey": "d",
                    "one": "%d file", "other": "%d files"}}}),
            apps.IOS_DIR + "/ru.lproj/Localizable.strings":
                '"send" = "Отправить";\n"from" = "%2$d файлов от %1$@";\n"ok" = "ОК";\n"left" = "%d мин";\n',
            apps.IOS_DIR + "/ru.lproj/Localizable.stringsdict": plistlib.dumps({"files": {
                "NSStringLocalizedFormatKey": "В пути: %#@n@", "n": {
                    "NSStringFormatSpecTypeKey": "NSStringPluralRuleType", "NSStringFormatValueTypeKey": "d",
                    "one": "%d файл", "few": "%d файла", "many": "%d файлов", "other": "%d файла"}}}),
            apps.ANDROID_RES + "/values/strings.xml":
                '<resources>\n<!-- the send button -->\n<string name="send">Send</string>\n'
                '<string name="from">%1$s sent %2$d files</string>\n'
                '<plurals name="files"><item quantity="one">In transit: %1$d file</item>'
                '<item quantity="other">In transit: %1$d files</item></plurals>\n'
                '<string-array name="when"><item>Never</item><item>Always</item></string-array>\n'
                '<string-array name="when_values"><item>0</item><item>1</item></string-array>\n</resources>\n',
            apps.ANDROID_RES + "/values-ru/strings.xml":
                '<resources><string name="send">Отправить</string>'
                '<string name="from">%2$d файлов от %1$s</string>'
                '<plurals name="files"><item quantity="one">В пути: %1$d файл</item>'
                '<item quantity="few">В пути: %1$d файла</item><item quantity="many">В пути: %1$d файлов</item>'
                '<item quantity="other">В пути: %1$d файла</item></plurals>'
                '<string-array name="when"><item>Никогда</item><item>Всегда</item></string-array></resources>',
            apps.ANDROID_RES + "/values-fa/strings.xml": '<resources><string name="send">بفرست</string></resources>',
            apps.ANDROID_RES + "/values/strings_library.xml":
                '<resources><string name="lib_word" translatable="false">@string/send</string></resources>',
            apps.ANDROID_RES + "/values-fa/strings_library.xml":
                '<resources><string name="lib_word">@string/send</string></resources>',
            apps.DESKTOP_TS + "/ru.ts": apps.ts("ru", [("Air", "Send", "the send button", "Отправить", None),
                                                       ("QApplication", "LTR", "", "LTR", None),
                                                       ("Air", "%n file(s)", "", ["%n файл", "%n файла",
                                                                                  "%n файлов"], None),
                                                       ("Air", "%1 of %2", "", "%1 из %2", None)]),
        }
        root = Path(tempfile.mkdtemp())
        self.addCleanup(lambda: shutil.rmtree(root))
        for rel, content in files.items():
            (root / rel).parent.mkdir(parents=True, exist_ok=True)
            (root / rel).write_bytes(content if isinstance(content, bytes) else content.encode("utf-8"))
        return root

    def test_placeholders_round_trip(self):
        self.assertEqual(apps.normalize("%@ sent %d files", "printf"), "{1} sent {2} files")
        self.assertEqual(denormalize("{2} файлов от {1}", "%@ sent %d files", "printf"), "%2$d файлов от %1$@")
        self.assertEqual(denormalize("{1} отправил {2}", "%@ sent %d files", "printf"), "%@ отправил %d")
        self.assertEqual(denormalize("{2} از {1}", "%1 of %2", "qt"), "%2 از %1")
        self.assertEqual(apps.normalize("%1$s, 50%% of %2$d", "java"), "{1}, 50%% of {2}")
        self.assertEqual(apps.normalize("%n file(s)", "qt"), "{n} file(s)")
        with self.assertRaises(PlaceholderError):
            denormalize("{3} files", "%@ sent %d files", "printf")

    def test_escapes_of_the_files(self):
        self.assertEqual(android_escape('it\'s "x" & <b>\n'), 'it\\\'s \\"x\\" &amp; &lt;b&gt;\\n')
        self.assertEqual(android_escape("@home"), "\\@home")
        self.assertEqual(android_escape(" padded "), '" padded "')
        self.assertEqual(strings_quote('say "hi"\n'), '"say \\"hi\\"\\n"')
        self.assertEqual(ts_escape("a < b & 'c'"), "a &lt; b &amp; &apos;c&apos;")
        written = Path(tempfile.mkdtemp())
        self.addCleanup(lambda: shutil.rmtree(written))
        (written / "s.xml").write_text("<resources><string name=\"a\">%s</string></resources>" % android_escape(
            "it's \"x\" & <b>"), "utf-8")
        self.assertEqual(apps.android_text(ElementTree.parse(written / "s.xml").getroot()[0]), "it's \"x\" & <b>")

    def test_seed_and_round_trip_of_the_client_truth(self):
        root = self.tree()
        units = collect_units(root)
        tm = seed_from_clients(root, "ru", units)
        self.assertEqual(tm["texts"]["Send"], "Отправить")
        self.assertEqual(tm["texts"]["In transit: {1} files"]["many"], "В пути: {1} файлов")
        self.assertEqual(tm["texts"]["{n} file(s)"], {"one": "{n} файл", "few": "{n} файла", "many": "{n} файлов"})
        self.assertEqual(compare(root, "ru", tm, units), [])

    def test_the_site_seeds_only_unambiguous_words(self):
        root = self.tree()
        units = collect_units(root)
        tm = load_tm(root, "fa")
        self.assertEqual(seed_from_site(root, tm, units), 2)
        self.assertEqual(tm["texts"], {"Send": "ارسال", "Never": "Never"})
        self.assertEqual(tm["from"], {"Send": "site", "Never": "site"})
        self.assertEqual(tm["same_as_english"], ["Never"])
        # A text the TM keeps as rightly the English is translated already: the site does not take its place.
        tm = load_tm(root, "fa")
        tm["same_as_english"] = ["Send"]
        self.assertEqual(seed_from_site(root, tm, units), 1)
        self.assertEqual(tm["texts"], {"Never": "Never"})

    def test_export_lists_what_is_missing_with_its_context(self):
        root = self.tree()
        units = collect_units(root)
        save_tm(root, seed_from_clients(root, "ru", units))
        report = export(root, "fa", units)
        items = {item["text"]: item for item in report["items"]}
        self.assertEqual(report["translated"], 0)
        send = items["Send"]
        self.assertEqual(sorted(k["client"] for k in send["keys"]), ["android", "desktop", "ios"])
        self.assertEqual(send["reference"], {"ru": "Отправить"})
        self.assertEqual(send["inherited"], {"android:send": "بفرست"})
        self.assertIn("the send button", [k["comment"] for k in send["keys"]])
        plural = items["In transit: {1} files"]
        self.assertEqual(plural["categories"], ["one", "other"])
        self.assertEqual(items["{1} sent {2} files"]["placeholders"], {"1": {"ios": "%@", "android": "%1$s"},
                                                                     "2": {"ios": "%d", "android": "%2$d"}})
        self.assertNotIn("when_values", [k["key"] for i in report["items"] for k in i["keys"]])
        self.assertNotIn("keep", send)

    def test_a_kept_word_with_a_note_is_shown_with_its_texts(self):
        root = self.tree()
        (root / apps.GLOSSARY_JSON).write_text(json.dumps({"keep": ["Send"], "keep_notes": {
            "Send": "the button only, not a sent message"}}), "utf-8")
        items = {item["text"]: item for item in export(root, "fa", collect_units(root))["items"]}
        self.assertEqual(items["Send"]["keep"], [{"word": "Send", "note": "the button only, not a sent message"}])
        self.assertNotIn("keep", items["{1} sent {2} files"])

    def test_a_count_held_as_one_text_is_listed_until_it_has_its_forms(self):
        # An English text that became a count keeps the one text the TM held for it: export and check name it.
        root = self.tree()
        units = collect_units(root)
        tm = load_tm(root, "fa")
        tm["texts"].update({
            "Send": "ارسال", "OK": "تأیید", "{1} sent {2} files": "{2} پرونده از {1}",
            "{1} min left": {"one": "{1} دقیقه", "other": "{1} دقیقه"},
            "In transit: {1} files": "در راه: {1} پرونده", "Air": "هوا",
            "Never": "هرگز", "Always": "همیشه", "{n} file(s)": {"other": "{n} پرونده"}, "{1} of {2}": "{1} از {2}"})
        save_tm(root, tm)
        report = export(root, "fa", units)
        self.assertEqual([item["text"] for item in report["items"]], ["In transit: {1} files"])
        self.assertEqual(report["items"][0]["lacks"], ["one"])
        self.assertEqual(report["items"][0]["translation"], "در راه: {1} پرونده")
        self.assertEqual(report["translated"], report["texts"] - 1)
        # A count whose text rightly does not change with the number (exceptions.json plural_free) is whole.
        (root / apps.EXCEPTIONS_JSON).write_text(json.dumps({"plural_free": {"fa": {
            "ios": ["Localizable:files"], "android": ["files"]}}}), "utf-8")
        self.assertEqual(export(root, "fa", units)["items"], [])
        (root / apps.EXCEPTIONS_JSON).write_text(json.dumps({}), "utf-8")
        # On the desktop a form counts where Qt asks for it and the language tells it apart: Qt gives Tajik two
        # forms, the language one, so one text is whole there (import writes it in both); Ukrainian needs Qt's three.
        desktop = next(unit for unit in units if unit.client == "desktop" and unit.plural)
        one_text = {"texts": {desktop.norm: {"other": "{n}"}}, "keys": {}, "same_as_english": []}
        self.assertEqual(lacking_forms("tg", one_text, desktop), [])
        self.assertEqual(lacking_forms("fa", one_text, desktop), [])
        self.assertEqual(lacking_forms("uk", one_text, desktop), ["one", "few", "many"])
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            self.assertEqual(command_check(root, units), 0)
        self.assertIn("fa: 2 count units lack plural forms", err.getvalue())
        with quiet():
            command_import(root, "fa", units, check_only=False)
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(command_check(root, units), 1)
        self.assertIn("fa ios:Localizable:files: lacks the plural forms one", out.getvalue())
        self.assertIn("fa android:files: lacks the plural forms one", out.getvalue())
        tm = load_tm(root, "fa")
        tm["texts"]["In transit: {1} files"] = {"one": "در راه: {1} پرونده", "other": "در راه: {1} پرونده"}
        save_tm(root, tm)
        with quiet():
            self.assertEqual(command_import(root, "fa", units, check_only=False), 0)
            self.assertEqual(command_check(root, units), 0)
        self.assertEqual(export(root, "fa", units)["items"], [])

    def test_import_writes_files_the_checker_finds_whole(self):
        root = self.tree()
        units = collect_units(root)
        tm = load_tm(root, "fa")
        tm["texts"].update({
            "Send": "ارسال", "OK": "تأیید", "{1} sent {2} files": "{2} پرونده از {1}",
            "{1} min left": {"one": "{1} دقیقه", "other": "{1} دقیقه"},
            "In transit: {1} files": {"one": "در راه: {1} پرونده", "other": "در راه: {1} پرونده"},
            "Never": "هرگز", "Always": "همیشه", "{n} file(s)": {"other": "{n} پرونده"}, "{1} of {2}": "{1} از {2}"})
        save_tm(root, tm)
        with quiet():
            self.assertEqual(command_import(root, "fa", units, check_only=False), 0)
        report = apps.run(root, ("ios", "android", "desktop"), ["fa"], None)
        for result in report.results:
            with self.subTest(client=result.client):
                self.assertEqual({k: v for k, v in result.problems.items() if v}, {})
                self.assertEqual(result.present, result.total)
        # Every written file and the TM keep LF, on Windows as well (a text write there gives CRLF).
        for rel in [*(str(p.relative_to(root)) for p in root.rglob("*") if p.is_file() and ".git" not in p.parts)]:
            with self.subTest(lf=rel):
                self.assertNotIn(b"\r", (root / rel).read_bytes())
        ios = (root / apps.IOS_DIR / "fa.lproj/Localizable.strings").read_text("utf-8")
        self.assertIn('"from" = "%2$d پرونده از %1$@";', ios)
        # A count of iOS is in Localizable.strings too, its form for "other", as English, Russian and Arabic have it:
        # Localizable.stringsdict wins where both hold the key, and what reads the .strings alone finds every key.
        self.assertIn('"left" = "%d دقیقه";', ios)
        self.assertIn('"files" = "در راه: %d پرونده";', ios)
        plurals = plistlib.loads((root / apps.IOS_DIR / "fa.lproj/Localizable.stringsdict").read_bytes())
        self.assertEqual(plurals["files"]["NSStringLocalizedFormatKey"], "%#@n@")
        self.assertEqual(plurals["left"]["NSStringLocalizedFormatKey"], "%1$#@count@")
        desktop = (root / apps.DESKTOP_TS / "fa.ts").read_text("utf-8")
        self.assertIn("<translation>RTL</translation>", desktop)
        self.assertNotIn('type="unfinished"', desktop)
        # A language's words of the libraries are written by hand and kept by an import (the English of them is all
        # references, translatable="false", so a file written from the TM would hold nothing and remove it).
        self.assertEqual((root / apps.ANDROID_RES / "values-fa/strings_library.xml").read_text("utf-8"),
                         '<resources><string name="lib_word">@string/send</string></resources>')
        with quiet():
            self.assertEqual(command_check(root, units), 0)
            # A hand edit of a written file: the same keys, one text changed.
            strings = root / apps.IOS_DIR / "fa.lproj/Localizable.strings"
            strings.write_text(strings.read_text("utf-8").replace('"ارسال"', '"x"'), "utf-8")
            self.assertEqual(command_check(root, units), 1)

    def test_letters_a_language_writes_otherwise_are_written_so(self):
        """KHANDAQ (19.12.2026): Uzbek's turned comma U+02BB is written U+2018 (LANGUAGE_LETTERS), which Plex Sans
        draws in proportion; here the rule is given to fa, a language of the made-up tree."""
        self.assertEqual(apps.LANGUAGE_LETTERS["uz"], {"\u02bb": "\u2018"})
        self.assertEqual(apps.written_letters("uz", "Ko\u02bbrinish"), "Ko\u2018rinish")
        self.assertEqual(apps.written_letters("tr", "Ko\u02bbrinish"), "Ko\u02bbrinish")
        root = self.tree()
        units = collect_units(root)
        with unittest.mock.patch.dict(apps.LANGUAGE_LETTERS, {"fa": {"\u02bb": "\u2018"}}):
            tm = load_tm(root, "fa")
            tm["texts"].update({"Send": "Ko\u02bbrinish", "{1} min left": {"one": "{1} da\u02bbqiqa",
                                                                            "other": "{1} da\u02bbqiqa"}})
            save_tm(root, tm)
            kept = load_tm(root, "fa")["texts"]
            self.assertEqual(kept["Send"], "Ko\u2018rinish")
            self.assertEqual(kept["{1} min left"]["one"], "{1} da\u2018qiqa")
            # A translator's U+02BB put in the TM by hand is written U+2018 to the clients all the same.
            raw = tm_path(root, "fa").read_text("utf-8").replace("Ko\u2018rinish", "Ko\u02bbrinish")
            tm_path(root, "fa").write_bytes(raw.encode("utf-8"))
            with quiet():
                command_import(root, "fa", units, check_only=False)
            for path in root.rglob("*"):
                if path.is_file() and path.suffix in (".strings", ".xml", ".ts", ".json"):
                    with self.subTest(path=str(path.relative_to(root))):
                        self.assertNotIn("\u02bb", path.read_text("utf-8"))
            self.assertIn("Ko\u2018rinish", (root / apps.ANDROID_RES / "values-fa/strings.xml").read_text("utf-8"))
            # A client file edited back to U+02BB is the checker's glyph fault.
            android = root / apps.ANDROID_RES / "values-fa/strings.xml"
            android.write_text(android.read_text("utf-8").replace("Ko\u2018rinish", "Ko\u02bbrinish"), "utf-8")
            report = apps.run(root, ("android",), ["fa"], None)
            self.assertTrue(any("U+02BB" in str(problem) for result in report.results
                                for problem in result.problems.get("glyph", [])))

    def test_prune_removes_what_no_client_uses_and_check_only_warns(self):
        root = self.tree()
        units = collect_units(root)
        tm = load_tm(root, "fa")
        tm["texts"].update({"Send": "\u0627\u0631\u0633\u0627\u0644", "Gone": "\u0631\u0641\u062a",
                            "{1} gone": "{1} \u0631\u0641\u062a"})
        tm["from"].update({"Send": "site", "Gone": "site"})
        tm["keys"].update({"ios:Localizable:send": "\u0628\u0641\u0631\u0633\u062a",
                           "ios:Localizable:gone": "\u0631\u0641\u062a"})
        tm["same_as_english"] = ["OK", "Gone too"]
        save_tm(root, tm)
        out = io.StringIO()
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(out):
            self.assertEqual(command_check(root, units), 0)
        self.assertIn("prune --lang <code>: fa 4", out.getvalue())
        copy = root / "pruned.json"
        with quiet():
            self.assertEqual(main(["prune", "--lang", "fa", "--root", str(root), "--out", str(copy)]), 0)
        kept = load_tm(root, "fa")
        self.assertEqual(sorted(kept["texts"]), ["Send"])
        self.assertEqual(kept["from"], {"Send": "site"})
        self.assertEqual(sorted(kept["keys"]), ["ios:Localizable:send"])
        self.assertEqual(kept["same_as_english"], ["OK"])
        removed = json.loads(copy.read_text("utf-8"))["fa"]
        self.assertEqual(sorted(removed["texts"]), ["Gone", "{1} gone"])
        self.assertEqual(removed["keys"], {"ios:Localizable:gone": "\u0631\u0641\u062a"})
        self.assertEqual(removed["same_as_english"], ["Gone too"])
        self.assertEqual(removed["from"], {"Gone": "site"})
        out = io.StringIO()
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(out):
            self.assertEqual(command_check(root, units), 0)
            self.assertEqual(main(["prune", "--all", "--root", str(root)]), 0)
        self.assertNotIn("prune --lang <code>", out.getvalue())
        with quiet(), self.assertRaises(SystemExit):
            main(["prune", "--root", str(root)])

    def test_a_wrong_placeholder_is_left_out(self):
        root = self.tree()
        units = collect_units(root)
        tm = load_tm(root, "fa")
        # A placeholder dropped, and the one-character ellipsis.
        tm["texts"].update({"{1} sent {2} files": "{1} پرونده", "Send": "ارسال", "OK": "تأیید\u2026"})
        written = generate(root, "fa", tm, units)
        self.assertIn("ios:Localizable:from", [uid for uid, _ in written.faults])
        self.assertIn("ios:Localizable:ok", [uid for uid, _ in written.faults])
        self.assertNotIn('"from"', written.files[apps.IOS_DIR + "/fa.lproj/Localizable.strings"])

    def test_the_real_files_of_ru_ar_zh_round_trip(self):
        """The seeds of the three languages whose files are the truth give back every translation of theirs; the TM
        may hold more, where a key the files lack shares its English with one they have."""
        units = collect_units(ROOT)
        for code in ("ru", "ar", "zh"):
            with self.subTest(code=code):
                differences = compare(ROOT, code, seed_from_clients(ROOT, code, units), units)
                self.assertEqual([d for d in differences if d[1] != TM_ONLY], [])


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
