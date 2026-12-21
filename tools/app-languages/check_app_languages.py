#!/usr/bin/env python3
"""Checks that every language of the app set is whole in every client (docs/APP-LANGUAGES.md).

The app set is tools/site-i18n/languages.json, the same list as the site's. For each client (iOS, Android, the
desktop) and for the names of the design tokens, and for each language of the set, it counts the keys of the English
source that the language has, the ones it lacks (they fall back to English), and the ones whose translation breaks a
rule of the contract: placeholders not those of the English, plural forms missing, a glyph the house rule bans, the
English text left as it is, a brand word dropped, a desktop translation lupdate marked unfinished. It also reads the
lists in the code that offer a language (the pickers, the build's list of translations, the system's per-app language
list) and names every language of the set they leave out.

Exit status: 1 when anything of the set is missing or wrong, 0 otherwise; with --warn, 0 (the state until the
translations land, see docs/APP-LANGUAGES.md, "Wiring"), unless the gate fails: a language offered.json lists for a
client must be whole there, with only the faults open_faults.json lets wait (docs/APP-LANGUAGES.md, 5, the gate).

Usage:
  check_app_languages.py                     the table, every client and language
  check_app_languages.py --lang de --client ios --list    the keys de lacks or has wrong on iOS, one a line
  check_app_languages.py --json PATH         the whole report as JSON, for the translation batches
  check_app_languages.py --since REF         also: translations left as they were where the English changed since REF
  check_app_languages.py --root PATH         another tree, as a scratch copy after tm.py import --root PATH
  check_app_languages.py --self-test         the checker's own cases, each rule caught on a made-up tree

Standard library only.
"""

from __future__ import annotations

import argparse
import contextlib
import io
import json
import plistlib
import re
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ElementTree
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = "en"
LANGUAGES_JSON = "tools/site-i18n/languages.json"
EXCEPTIONS_JSON = "tools/app-languages/exceptions.json"
GLOSSARY_JSON = "tools/app-languages/glossary.json"
TM_DIR = "tools/app-languages/tm"

IOS_DIR = "khandaq-ios/Antidote"
IOS_TABLES = ("Localizable", "InfoPlist")
# The build phase of the iOS app that writes the .lproj of the languages of CFBundleLocalizations into the bundle.
IOS_COPY_SCRIPT = "scripts/copy-offered-languages.sh"
ANDROID_RES = "khandaq-android-trifa/android-refimpl-app/app/src/main/res"
DESKTOP_TS = "khandaq-desktop/translations"
# The desktop's English is the source text of each message; Russian is the file every lupdate run refreshes whole
# (tools/update-translation-files.sh), so its messages are the source set.
DESKTOP_REFERENCE = "ru"
# The words of AppCompat and of Material Components in a language the library lacks (docs/APP-LANGUAGES.md, section
# 3): not the app's English, so not counted as extra.
ANDROID_LIBRARY_WORDS = ("strings_appcompat.xml", "strings_material.xml", "strings_library.xml")
TOKENS_JSON = "design/system/tokens.json"
# The gate (docs/APP-LANGUAGES.md, 5): the languages each client offers, the digits of every language of the set, and
# the faults of the languages offered before the gate that may still wait for their fix.
OFFERED_JSON = "tools/app-languages/offered.json"
DIGITS_JSON = "tools/app-languages/digits.json"
OPEN_FAULTS_JSON = "tools/app-languages/open_faults.json"
OFFERING_CLIENTS = ("ios", "android", "desktop")
# Every client offered these before the gate came (07.12.2026); only their faults of then may wait in open_faults.json.
# A language offered later is whole the day it is offered.
OFFERED_BEFORE_THE_GATE = ("en", "ru", "ar", "zh")
# The lists tools/app-languages/gen_language_lists.py writes from offered.json, which a client's code reads.
GENERATED_SWIFT = "khandaq-ios/Antidote/AppLanguageList.swift"
GENERATED_JAVA = ("khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/"
                  "AppLanguageList.java")
GENERATED_GRADLE = "khandaq-android-trifa/android-refimpl-app/app/languages.gradle"
ANDROID_GRADLE = "khandaq-android-trifa/android-refimpl-app/app/build.gradle"
GENERATED_HEADER = "khandaq-desktop/src/model/air/airlanguagelist.h"
GENERATED_CMAKE = "khandaq-desktop/translations/languages.cmake"
# The variable languages.cmake sets: the .ts files translations/CMakeLists.txt compiles.
CMAKE_TRANSLATIONS = "KHANDAQ_TRANSLATION_FILES"

# The plural categories whole numbers reach in each language, with "other", which every platform requires: CLDR as the
# ICU of macOS 27 gives them, measured with uplrules_select over 0 to 1099 and 10^6. A language added to the set needs
# its row here and in QT_NUMERUS_FORMS; both tables hold the same 81 languages. pnb, Punjabi in Shahmukhi, which ICU
# does not know by that code, has the rule of its CLDR locale pa_Arab (one is 0 and 1).
PLURAL_CATEGORIES = {
    "am": ("one", "other"), "ar": ("zero", "one", "two", "few", "many", "other"), "az": ("one", "other"),
    "ba": ("other",), "be": ("one", "few", "many", "other"), "bg": ("one", "other"), "bn": ("one", "other"),
    "bs": ("one", "few", "other"), "ca": ("one", "many", "other"), "ce": ("one", "other"),
    "ckb": ("one", "other"), "cs": ("one", "few", "other"), "da": ("one", "other"), "de": ("one", "other"),
    "el": ("one", "other"), "en": ("one", "other"), "es": ("one", "many", "other"), "et": ("one", "other"),
    "fa": ("one", "other"), "ff": ("one", "other"), "fi": ("one", "other"), "fr": ("one", "many", "other"),
    "ha": ("one", "other"), "he": ("one", "two", "other"), "hi": ("one", "other"),
    "hr": ("one", "few", "other"), "hu": ("one", "other"), "hy": ("one", "other"), "id": ("other",),
    "it": ("one", "many", "other"), "ja": ("other",), "ka": ("one", "other"), "kk": ("one", "other"),
    "km": ("other",), "kn": ("one", "other"), "ko": ("other",), "ku": ("one", "other"), "ky": ("one", "other"),
    "lt": ("one", "few", "other"), "lv": ("zero", "one", "other"), "mk": ("one", "other"),
    "ml": ("one", "other"), "mn": ("one", "other"), "mr": ("one", "other"), "ms": ("other",),
    "my": ("other",), "nb": ("one", "other"), "ne": ("one", "other"), "nl": ("one", "other"),
    "pa": ("one", "other"), "pl": ("one", "few", "many", "other"), "pnb": ("one", "other"), "ps": ("one", "other"),
    "pt": ("one", "many", "other"), "ro": ("one", "few", "other"), "ru": ("one", "few", "many", "other"),
    "sd": ("one", "other"), "si": ("one", "other"), "sk": ("one", "few", "other"), "sl": ("one", "two", "few", "other"),
    "so": ("one", "other"), "sq": ("one", "other"), "sr": ("one", "few", "other"), "sv": ("one", "other"),
    "sw": ("one", "other"), "ta": ("one", "other"), "te": ("one", "other"), "tg": ("other",), "th": ("other",),
    "tk": ("one", "other"), "tr": ("one", "other"), "tt": ("other",), "ug": ("one", "other"),
    "uk": ("one", "few", "many", "other"), "ur": ("one", "other"), "uz": ("one", "other"), "vi": ("other",),
    "wo": ("other",), "yo": ("other",), "zh": ("other",), "zu": ("one", "other"),
}
# The numerus forms Qt's lupdate and lrelease 5.15.19 write for a language (its own table, not CLDR; one form for a
# language Qt does not know): measured by running lupdate on a %n message with -target-language for each; pnb as the
# desktop names it, pa_PK.
QT_NUMERUS_FORMS = {
    "am": 2, "ar": 6, "az": 2, "ba": 2, "be": 3, "bg": 2, "bn": 2, "bs": 3, "ca": 2, "ce": 1, "ckb": 1, "cs": 3,
    "da": 2, "de": 2, "el": 2, "en": 2, "es": 2, "et": 2, "fa": 1, "ff": 1, "fi": 2, "fr": 2, "ha": 2, "he": 2,
    "hi": 2, "hr": 3, "hu": 1, "hy": 2, "id": 1, "it": 2, "ja": 1, "ka": 2, "kk": 2, "km": 2, "kn": 2, "ko": 1,
    "ku": 2, "ky": 2, "lt": 3, "lv": 3, "mk": 3, "ml": 2, "mn": 2, "mr": 2, "ms": 1, "my": 1, "nb": 2, "ne": 2,
    "nl": 2, "pa": 2, "pl": 3, "pnb": 2, "ps": 2, "pt": 2, "ro": 3, "ru": 3, "sd": 2, "si": 2, "sk": 3, "sl": 4, "so": 2,
    "sq": 2, "sr": 3, "sv": 2, "sw": 2, "ta": 2, "te": 2, "tg": 2, "th": 1, "tk": 2, "tr": 1, "tt": 1, "ug": 2,
    "uk": 3, "ur": 2, "uz": 2, "vi": 1, "wo": 2, "yo": 1, "zh": 1, "zu": 2,
}
# The categories a form may leave the count out of: "one message", "two messages" said in words.
COUNT_OPTIONAL = ("zero", "one", "two")
# The house rule: no long dashes and no one-character ellipsis in what the app says.
BANNED_GLYPHS = {"\u2014": "em dash", "\u2013": "en dash", "\u2026": "ellipsis"}
# KHANDAQ (19.12.2026): letters a language of the apps writes with another code point of the same shape, because the
# bundled IBM Plex Sans draws them out of proportion (docs/APP-LANGUAGES.md, 2.3): its U+02BB, the turned comma of the
# Uzbek oʻ and gʻ, has the advance of Plex Mono (600 of 1000, the mark in its middle), so "Koʻrinish" reads
# "Ko ʻ rinish"; U+2018, the same turned comma as a quotation mark, has 273. tm.py writes the clients with it, and
# the checker finds the first.
LANGUAGE_LETTERS = {"uz": {"\u02bb": "\u2018"}}


def written_letters(code: str, text: str) -> str:
    """text as the apps write it in language code (LANGUAGE_LETTERS)."""
    for letter, instead in LANGUAGE_LETTERS.get(code, {}).items():
        text = text.replace(letter, instead)
    return text
# Arabic marks of vowels and doubling, left out when a translation is looked for a brand word's rendering.
ARABIC_MARKS = re.compile("[\u064B-\u0652\u0670]")

KINDS = ("missing", "placeholder", "plural", "glyph", "english", "brand", "unfinished", "direction")


# ---- languages and the names each client gives them --------------------------------------------------------------

def load_languages(root: Path) -> list[dict]:
    return json.loads((root / LANGUAGES_JSON).read_text("utf-8"))["languages"]


# Punjabi in Shahmukhi (pnb) has no locale of that code in ICU, Foundation (which reads it as Lahnda, lah, without
# data) or Qt (the C locale): each client names it by its CLDR locale, pa_Arab, as the client's locales hold it
# (docs/APP-LANGUAGES.md, 1). Android keeps it by its region, pa-PK: Lingver stores a locale's language, country
# and variant, not its script, so pa-Arab would come back as pa (Gurmukhi) after a restart.

def ios_code(code: str) -> str:
    """The name of a language's .lproj and of the language in the app's lists."""
    return {"pnb": "pa-Arab"}.get(code, code)


def android_qualifier(code: str) -> str:
    """The language of a resource folder: values-<this>. Android keeps "in" for Indonesian (java.util.Locale)."""
    return {"zh": "zh-rCN", "id": "in", "pnb": "pa-rPK"}.get(code, code)


def android_tag(code: str) -> str:
    """The BCP 47 tag of locales_config.xml."""
    return {"zh": "zh-CN", "pnb": "pa-PK"}.get(code, code)


def desktop_code(code: str) -> str:
    return {"zh": "zh_CN", "pnb": "pa_PK"}.get(code, code)


# ---- placeholders --------------------------------------------------------------------------------------------------

PRINTF = re.compile(r"%(?:(\d+)\$)?[-+ 0#',]*(?:\d+|\*)?(?:\.(?:\d+|\*))?"
                    r"(hh|h|ll|l|L|q|j|z|t)?([@dDiuUxXoOeEfFgGaAcCsSp])")
JAVA = re.compile(r"%(?:(\d+)\$)?[-#+ 0,(<]*(?:\d+)?(?:\.\d+)?([bBhHsScCdoxXeEfgGaA]|[tT][A-Za-z])")
QT = re.compile(r"%(?:L?(\d{1,2})|(n))")
BRACED = re.compile(r"\{([a-z_]+)\}")
STRINGSDICT_VARIABLE = re.compile(r"%(?:\d+\$)?#@(\w+)@")


@dataclass(frozen=True)
class Placeholders:
    """The arguments a text takes: position to conversion, the named ones, and a fault in how they are written."""

    slots: tuple
    named: tuple
    fault: str = ""


def placeholders(text: str, style: str) -> Placeholders:
    named = tuple(sorted(set(BRACED.findall(text))))
    if style == "qt":
        slots = set()
        for number, count in QT.findall(text):
            slots.add(("n", "n") if count else (int(number), "qt"))
        return Placeholders(tuple(sorted(slots, key=str)), named)
    pattern = JAVA if style == "java" else PRINTF
    slots = []
    numbered = unnumbered = 0
    i = 0
    while i < len(text):
        if text[i] != "%":
            i += 1
            continue
        if text.startswith("%%", i):
            i += 2
            continue
        if style == "printf" and STRINGSDICT_VARIABLE.match(text, i):
            i = STRINGSDICT_VARIABLE.match(text, i).end()
            continue
        match = pattern.match(text, i)
        if not match:
            i += 1
            continue
        if style == "java":
            position, conversion = match.group(1), match.group(2)
        else:
            position, conversion = match.group(1), (match.group(2) or "") + match.group(3)
        conversion = {"i": "d", "D": "d", "U": "u", "O": "o", "S": "s"}.get(conversion, conversion)
        if position:
            numbered += 1
            slots.append((int(position), conversion))
        else:
            unnumbered += 1
            slots.append((unnumbered, conversion))
        i = match.end()
    fault = "numbered and unnumbered placeholders mixed" if numbered and unnumbered else ""
    return Placeholders(tuple(sorted(set(slots))), named, fault)


def placeholder_fault(english: str, translated: str, style: str, may_drop: bool, numerus: bool = False) -> str:
    """Why the placeholders of translated are not those of english, "" when they are. A Qt numerus message is called
    with its count, so any of its forms may write %n or leave it out."""
    want, have = placeholders(english, style), placeholders(translated, style)
    if numerus:
        want = Placeholders(tuple(s for s in want.slots if s != ("n", "n")), want.named, want.fault)
        have = Placeholders(tuple(s for s in have.slots if s != ("n", "n")), have.named, have.fault)
    if have.fault:
        return have.fault
    if may_drop:
        if not set(have.slots) <= set(want.slots) or not set(have.named) <= set(want.named):
            return "has %s, may only drop from %s" % (describe(have), describe(want))
        return ""
    if have.slots != want.slots or have.named != want.named:
        return "has %s, wants %s" % (describe(have), describe(want))
    return ""


def describe(found: Placeholders) -> str:
    parts = ["%s:%s" % slot for slot in found.slots] + ["{%s}" % name for name in found.named]
    return "[" + " ".join(parts) + "]"


# The form a text takes in the translation memory (tools/app-languages/tm.py): each placeholder written {position}.
QT_SPOT = re.compile(r"%(L?)(\d{1,2}|n)")


def spots(text: str, style: str) -> list[tuple[int, int, str, str]]:
    """Each placeholder of text: start, end, its position ("1", "2", "n", "L1") and how it is spelt."""
    found = []
    if style == "qt":
        for match in QT_SPOT.finditer(text):
            found.append((match.start(), match.end(), match.group(1) + match.group(2), match.group(0)))
        return found
    pattern = JAVA if style == "java" else PRINTF
    i, unnumbered = 0, 0
    while i < len(text):
        if text[i] != "%":
            i += 1
            continue
        if text.startswith("%%", i):
            i += 2
            continue
        match = pattern.match(text, i)
        if not match:
            i += 1
            continue
        if match.group(1):
            position = match.group(1)
        else:
            unnumbered += 1
            position = str(unnumbered)
        found.append((match.start(), match.end(), position, match.group(0)))
        i = match.end()
    return found


def normalize(text: str, style: str) -> str:
    """text with each placeholder written {position}: the form every client's text of it shares."""
    out, last = [], 0
    for start, end, position, _ in spots(text, style):
        out.append(text[last:start] + "{" + position + "}")
        last = end
    return "".join(out) + text[last:]


# ---- entries -------------------------------------------------------------------------------------------------------

@dataclass
class Entry:
    """One key of a client in one language: a text, plural forms (category to text) or the items of an array."""

    text: str | None = None
    forms: dict | None = None
    items: list | None = None
    # A .stringsdict entry: the categories each of its variables has, as each must have those of the language.
    categories: list | None = None
    variables: int = 0
    unfinished: bool = False
    formatted: bool = True

    def other(self) -> str:
        """The text every number but those of zero/one/two reads, or the text itself."""
        if self.forms is not None:
            return self.forms.get("other", "")
        return self.text or ""

    def texts(self) -> list[str]:
        if self.forms is not None:
            return list(self.forms.values())
        if self.items is not None:
            return list(self.items)
        return [self.text or ""]


# ---- iOS: .strings and .stringsdict ---------------------------------------------------------------------------------

STRINGS_ESCAPES = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "'": "'", "\\": "\\", "0": "\0"}
STRINGS_WORD = re.compile(r"[A-Za-z0-9_.$:/\-]+")
PLURAL_KEYS = ("zero", "one", "two", "few", "many", "other")
# The pseudo-key under which load_ios lists the keys a .strings file writes twice.
DUPLICATES = "!duplicate"


def parse_strings(text: str) -> tuple[dict, list]:
    """The pairs of an old-style .strings file, and its duplicate keys."""
    pairs: dict = {}
    duplicates: list = []
    tokens = list(strings_tokens(text))
    i = 0
    while i < len(tokens):
        key = tokens[i]
        if key in ("=", ";"):
            raise ValueError("a .strings entry starts with %r" % key)
        if i + 1 < len(tokens) and tokens[i + 1] == ";":
            value, i = key, i + 2
        elif i + 3 < len(tokens) and tokens[i + 1] == "=" and tokens[i + 3] == ";":
            value, i = tokens[i + 2], i + 4
        else:
            raise ValueError("a .strings entry %r does not end with ';'" % key)
        if key in pairs:
            duplicates.append(key)
        pairs[key] = value
    return pairs, duplicates


class StringsComment(str):
    """The words of a comment of a .strings file, as strings_tokens yields them when asked to."""


def strings_tokens(text: str, comments: bool = False):
    """The tokens of a .strings file: "=", ";", the words of each string or bare word, and with comments the
    comments as StringsComment."""
    i, n = 0, len(text)
    while i < n:
        c = text[i]
        if c.isspace():
            i += 1
        elif text.startswith("/*", i):
            end = text.find("*/", i + 2)
            if end < 0:
                raise ValueError("an unclosed comment")
            if comments:
                yield StringsComment(text[i + 2:end].strip())
            i = end + 2
        elif text.startswith("//", i):
            end = text.find("\n", i)
            if comments:
                yield StringsComment(text[i + 2:n if end < 0 else end].strip())
            i = n if end < 0 else end + 1
        elif c in "=;":
            yield c
            i += 1
        elif c == '"':
            i += 1
            out = []
            while True:
                if i >= n:
                    raise ValueError("an unclosed string")
                c = text[i]
                if c == '"':
                    i += 1
                    break
                if c == "\\":
                    nxt = text[i + 1:i + 2]
                    if nxt in ("U", "u"):
                        out.append(chr(int(text[i + 2:i + 6], 16)))
                        i += 6
                        continue
                    out.append(STRINGS_ESCAPES.get(nxt, nxt))
                    i += 2
                    continue
                out.append(c)
                i += 1
            yield "".join(out)
        else:
            match = STRINGS_WORD.match(text, i)
            if not match:
                raise ValueError("an unexpected character %r" % c)
            yield match.group(0)
            i = match.end()


def stringsdict_entry(value: dict) -> Entry:
    """A plural entry of a .stringsdict: its forms are the format with every variable in that category, "other"
    standing for the variables the category does not name."""
    outer = value.get("NSStringLocalizedFormatKey", "")
    names = STRINGSDICT_VARIABLE.findall(outer)
    per_variable = [sorted(key for key in value.get(name, {}) if key in PLURAL_KEYS) for name in names]
    forms = {}
    for category in sorted({category for categories in per_variable for category in categories}):
        text = outer
        for name in names:
            rule = value.get(name, {})
            form = rule.get(category, rule.get("other", ""))
            text = re.sub(r"%(?:\d+\$)?#@" + re.escape(name) + "@", lambda _m, f=form: f, text)
        forms[category] = text
    return Entry(forms=forms, categories=per_variable, variables=len(names))


def load_ios(root: Path, code: str) -> dict | None:
    folder = root / IOS_DIR / (ios_code(code) + ".lproj")
    if not folder.is_dir():
        return None
    entries: dict = {}
    for table in IOS_TABLES:
        path = folder / (table + ".strings")
        if path.is_file():
            pairs, duplicates = parse_strings(path.read_text("utf-8"))
            for key, value in pairs.items():
                entries[table + ":" + key] = Entry(text=value)
            for key in duplicates:
                entries.setdefault(DUPLICATES, Entry(items=[])).items.append(table + ":" + key)
        plurals = folder / (table + ".stringsdict")
        if plurals.is_file():
            for key, value in plistlib.loads(plurals.read_bytes()).items():
                entries[table + ":" + key] = stringsdict_entry(value)
    return entries


# ---- Android: res/values*/ -----------------------------------------------------------------------------------------

def android_text(element) -> str:
    """What a resource says, its markup kept as written, Android's escapes and quotes undone, the ends trimmed."""
    inner = (element.text or "") + "".join(ElementTree.tostring(child, encoding="unicode") for child in element)
    inner = re.sub(r' xmlns:\w+="[^"]*"', "", inner)
    out, i = [], 0
    while i < len(inner):
        c = inner[i]
        if c == "\\" and inner.startswith("u", i + 1):
            out.append(chr(int(inner[i + 2:i + 6], 16)))
            i += 6
        elif c == "\\" and i + 1 < len(inner):
            out.append({"n": "\n", "t": "\t"}.get(inner[i + 1], inner[i + 1]))
            i += 2
        elif c == '"':
            i += 1
        else:
            out.append(c)
            i += 1
    return "".join(out).strip()


def android_value_arrays(root: Path) -> set:
    """The arrays that hold stored values, not words: the entryValues of the preference screens, and those named so."""
    names = set()
    for path in (root / ANDROID_RES / "xml").glob("*.xml"):
        names |= set(re.findall(r'entryValues="@array/(\w+)"', path.read_text("utf-8")))
    for path in (root / ANDROID_RES / "values").glob("*.xml"):
        names |= set(re.findall(r'<string-array name="(\w+_(?:values|entry_values|default_value))"',
                                path.read_text("utf-8")))
    return names


def load_android(root: Path, code: str | None) -> dict | None:
    folder = root / ANDROID_RES / ("values" if code is None else "values-" + android_qualifier(code))
    if not folder.is_dir():
        return None
    entries: dict = {}
    for path in sorted(folder.glob("*.xml")):
        tree = ElementTree.parse(path).getroot()
        for element in tree:
            name = element.get("name")
            if not name or element.get("translatable") == "false":
                continue
            formatted = element.get("formatted") != "false"
            if element.tag == "string":
                entries[name] = Entry(text=android_text(element), formatted=formatted)
            elif element.tag == "plurals":
                entries[name] = Entry(forms={item.get("quantity"): android_text(item) for item in element},
                                      formatted=formatted, variables=1)
            elif element.tag == "string-array":
                entries[name] = Entry(items=[android_text(item) for item in element], formatted=formatted)
    return entries


# ---- the desktop: translations/*.ts --------------------------------------------------------------------------------

def load_desktop(root: Path, code: str, with_source: bool = False) -> dict | None:
    path = root / DESKTOP_TS / (desktop_code(code) + ".ts")
    if not path.is_file():
        return None
    entries: dict = {}
    for context in ElementTree.parse(path).getroot().iter("context"):
        context_name = context.findtext("name") or ""
        for message in context.iter("message"):
            source = message.findtext("source") or ""
            comment = message.findtext("comment") or ""
            translation = message.find("translation")
            kind = translation.get("type") if translation is not None else "unfinished"
            if kind in ("vanished", "obsolete"):
                continue
            key = context_name + "|" + source + "|" + comment
            if with_source:
                entries[key] = Entry(text=source, variables=1 if message.get("numerus") == "yes" else 0)
                continue
            if message.get("numerus") == "yes":
                forms = [form.text or "" for form in translation.findall("numerusform")]
                entry = Entry(items=forms, variables=1)
            else:
                entry = Entry(text=translation.text or "" if translation is not None else "")
            entry.unfinished = kind == "unfinished"
            entries[key] = entry
    return entries


# ---- the design tokens: the names of themes and patterns -------------------------------------------------------------

def load_tokens(root: Path) -> dict:
    """name path to {language: text}: the names tokens.json holds (en, ru, ar, zh), and for every other language of
    the set the name its translation memory gives the English one: the key tokens:<path>, else the text, else the
    English where the TM keeps it (tm/<code>.json). design/system/build.py writes the clients' names from this
    (docs/APP-LANGUAGES.md, batch 0)."""
    tokens = json.loads((root / TOKENS_JSON).read_text("utf-8"))
    names = {}
    for theme_id, theme in tokens.get("themes", {}).items():
        if isinstance(theme, dict) and isinstance(theme.get("names"), dict):
            names["themes." + theme_id] = dict(theme["names"])
    for pattern_id, pattern in tokens.get("backgrounds", {}).get("names", {}).items():
        names["backgrounds." + pattern_id] = dict(pattern)
    if not (root / LANGUAGES_JSON).is_file():
        return names
    for language in load_languages(root):
        code = language["code"]
        path = root / TM_DIR / ("%s.json" % code)
        if not path.is_file():
            continue
        memory = json.loads(path.read_text("utf-8"))
        texts, keys = memory.get("texts", {}), memory.get("keys", {})
        kept = set(memory.get("same_as_english", []))
        for key, texts_of in names.items():
            english = texts_of.get(SOURCE)
            if code in texts_of or not english:
                continue
            found = keys.get("tokens:" + key, texts.get(english, english if english in kept else None))
            if isinstance(found, str) and found:
                texts_of[code] = found
    return names


# ---- the rules -----------------------------------------------------------------------------------------------------

@dataclass
class Result:
    """One client and one language."""

    client: str
    language: str
    total: int = 0
    present: int = 0
    problems: dict = field(default_factory=lambda: {kind: [] for kind in KINDS})
    extra: int = 0
    file: bool = True

    def add(self, kind: str, key: str, why: str = "") -> None:
        self.problems[kind].append((key, why))

    def failing(self) -> int:
        return sum(len(items) for items in self.problems.values())


@dataclass
class Rules:
    """The words of glossary.json and the reviewed exceptions of exceptions.json."""

    keep: tuple
    same_as_english: dict
    plural_free: dict
    brand_free: dict
    brand: dict
    # language to the texts its TM says are rightly the English (tm/<code>.json "same_as_english").
    same_texts: dict

    @classmethod
    def load(cls, root: Path) -> "Rules":
        exceptions = json.loads((root / EXCEPTIONS_JSON).read_text("utf-8"))
        glossary = json.loads((root / GLOSSARY_JSON).read_text("utf-8"))
        same_texts = {}
        for path in sorted((root / TM_DIR).glob("*.json")):
            same_texts[path.stem] = set(json.loads(path.read_text("utf-8")).get("same_as_english", []))
        return cls(tuple(glossary.get("keep", [])), exceptions.get("same_as_english", {}),
                   exceptions.get("plural_free", {}), exceptions.get("brand_free", {}),
                   glossary.get("brand", {"Khandaq": {}}), same_texts)

    def same_allowed(self, language: str, client: str, key: str, english: str, style: str) -> bool:
        """Whether a text left as the English is right: listed for its key, or for its text in the language's TM."""
        return self.allowed(self.same_as_english, language, client, key) or \
            normalize(english, style) in self.same_texts.get(language, set())

    def brand_dropped(self, english: str, translated: str, language: str) -> list[str]:
        """The brand words of english that translated neither keeps nor renders as its language does."""
        plain = ARABIC_MARKS.sub("", translated)
        dropped = []
        for word, renderings in self.brand.items():
            if not re.search(r"(?<![A-Za-z])" + re.escape(word) + r"s?(?![A-Za-z])", english):
                continue
            if word in translated or any(r in plain for r in renderings.get(language, [])):
                continue
            dropped.append(word)
        return dropped

    def allowed(self, table: dict, language: str, client: str, key: str) -> bool:
        return key in table.get(language, {}).get(client, [])

    def has_words(self, text: str, style: str) -> bool:
        """Whether text says anything once its placeholders, markup, brand and kept words are taken out."""
        rest = re.sub(r"<[^>]+>", " ", text)
        rest = (QT if style == "qt" else JAVA if style == "java" else PRINTF).sub(" ", rest)
        rest = BRACED.sub(" ", rest)
        for word in sorted(tuple(self.brand) + self.keep, key=len, reverse=True):
            rest = re.sub(r"(?<![A-Za-z])" + re.escape(word) + r"(?![A-Za-z])", " ", rest)
        return bool(re.search(r"[A-Za-z]{2,}", rest))


def check_text(result: Result, rules: Rules, key: str, english: str, translated: str, style: str,
               may_drop: bool = False, formatted: bool = True, numerus: bool = False) -> None:
    if formatted:
        fault = placeholder_fault(english, translated, style, may_drop, numerus)
        if fault:
            result.add("placeholder", key, fault)
    for glyph, name in BANNED_GLYPHS.items():
        if glyph in translated:
            result.add("glyph", key, name)
            break
    for letter, instead in LANGUAGE_LETTERS.get(result.language, {}).items():
        if letter in translated:
            result.add("glyph", key, "U+%04X, written U+%04X in %s (LANGUAGE_LETTERS)" % (ord(letter), ord(instead),
                                                                                         result.language))
            break
    if result.language != SOURCE and not rules.allowed(rules.brand_free, result.language, result.client,
                                                       key.split("[", 1)[0]):
        for word in rules.brand_dropped(english, translated, result.language):
            result.add("brand", key, word)


def check_english_left(result: Result, rules: Rules, client: str, key: str, english: Entry, translated: Entry,
                       style: str) -> None:
    if result.language == SOURCE or rules.same_allowed(result.language, client, key, english.other(), style):
        return
    if english.texts() == translated.texts() and any(rules.has_words(t, style) for t in english.texts()):
        result.add("english", key, english.texts()[0][:60])


def check_plural_entry(result: Result, rules: Rules, client: str, key: str, english: Entry, translated: Entry,
                       style: str) -> None:
    """A count key: forms in the language's categories, placeholders those of the English "other"."""
    needed = PLURAL_CATEGORIES.get(result.language)
    if needed is None:
        result.add("plural", key, "no plural rule known for %s: add it to PLURAL_CATEGORIES" % result.language)
        return
    reference = english.other()
    if translated.forms is None:
        if needed != ("other",) and not rules.allowed(rules.plural_free, result.language, client, key):
            result.add("plural", key, "one text where %s has %s" % (result.language, "/".join(needed)))
        check_text(result, rules, key, reference, translated.text or "", style)
        return
    have = set(translated.forms)
    per_variable = translated.categories or [sorted(have)]
    for categories in per_variable:
        lacking = [c for c in needed if c not in categories]
        if lacking:
            result.add("plural", key, "lacks " + "/".join(lacking))
            break
    if client == "ios" and translated.variables != english.variables and english.forms is not None:
        result.add("plural", key, "%d plural variables, the English has %d" % (translated.variables,
                                                                               english.variables))
    for category, text in translated.forms.items():
        check_text(result, rules, key + "[" + category + "]", reference, text, style,
                   may_drop=category in COUNT_OPTIONAL, formatted=translated.formatted)


def check_keyed(client: str, language: str, source: dict, translated: dict | None, rules: Rules, style: str,
                count_keys: set) -> Result:
    result = Result(client, language, total=len(source))
    if translated is None:
        result.file = False
        for key in source:
            result.add("missing", key)
        return result
    for key in translated.get(DUPLICATES, Entry(items=[])).items or []:
        result.add("placeholder", key, "the key is written twice")
    for key, english in source.items():
        have = translated.get(key)
        if have is None:
            result.add("missing", key)
            continue
        result.present += 1
        if english.items is not None:
            if have.items is None or len(have.items) != len(english.items):
                result.add("placeholder", key, "%s items, the English has %d" % (
                    "no" if have.items is None else len(have.items), len(english.items)))
                continue
            for index, (one, other) in enumerate(zip(english.items, have.items)):
                check_text(result, rules, "%s[%d]" % (key, index), one, other, style, formatted=english.formatted)
        elif key in count_keys:
            check_plural_entry(result, rules, client, key, english, have, style)
        else:
            if have.forms is not None:
                check_text(result, rules, key, english.text or "", have.other(), style, formatted=english.formatted)
            else:
                check_text(result, rules, key, english.text or "", have.text or "", style,
                           formatted=english.formatted)
        check_english_left(result, rules, client, key, english, have, style)
    result.extra = len([key for key in translated if key not in source and key != DUPLICATES])
    return result


def check_ios(root: Path, language: str, rules: Rules, source: dict, count_keys: set) -> Result:
    return check_keyed("ios", language, source, load_ios(root, language), rules, "printf", count_keys)


def check_android(root: Path, language: str, rules: Rules, source: dict, count_keys: set) -> Result:
    translated = load_android(root, None if language == SOURCE else language)
    values = android_value_arrays(root)
    words = {key: entry for key, entry in source.items() if key not in values}
    result = check_keyed("android", language, words, translated, rules, "java", count_keys)
    # A stored value read in another language must be the English one: a translated or reordered value array
    # stores what another choice means.
    for key in sorted(values & set(source)):
        have = (translated or {}).get(key)
        if have is not None and have.items != source[key].items:
            result.add("placeholder", key, "a value array differs from the English one")
    if translated is not None:
        result.extra -= len([key for key in values if key in translated and key not in words])
        for file in ANDROID_LIBRARY_WORDS:
            library = root / ANDROID_RES / ("values-" + android_qualifier(language)) / file
            if language != SOURCE and library.is_file():
                names = {element.get("name") for element in ElementTree.parse(library).getroot()}
                result.extra -= len([key for key in names if key in translated and key not in source])
    return result


def check_desktop(root: Path, language: str, rules: Rules, source: dict, direction: str) -> Result:
    result = Result("desktop", language, total=len(source))
    translated = load_desktop(root, language)
    if language == SOURCE:
        # English is the source text itself; en.ts holds only the plural forms (-pluralonly).
        translated = {key: entry for key, entry in (translated or {}).items()}
        for key, english in source.items():
            check_text(result, rules, key, english.text or "", english.text or "", "qt")
            if english.variables:
                have = translated.get(key)
                if have is None or have.unfinished or not all(have.items or []):
                    result.add("missing", key)
                    continue
            result.present += 1
        return result
    if translated is None:
        result.file = False
        for key in source:
            result.add("missing", key)
        return result
    forms_wanted = QT_NUMERUS_FORMS.get(language)
    for key, english in source.items():
        have = translated.get(key)
        context, text, _ = key.split("|", 2)
        if have is None:
            result.add("missing", key)
            continue
        if english.variables:
            forms = have.items or []
            if not any(forms):
                result.add("missing", key)
                continue
            result.present += 1
            if have.unfinished:
                result.add("unfinished", key, "lupdate marked it unfinished")
            if forms_wanted is None:
                result.add("plural", key, "no Qt numerus rule known for %s: add it to QT_NUMERUS_FORMS" % language)
            elif len(forms) != forms_wanted or not all(forms):
                result.add("plural", key, "%d forms, Qt wants %d" % (len([f for f in forms if f]), forms_wanted))
            for index, form in enumerate(forms):
                check_text(result, rules, "%s[%d]" % (key, index), text, form, "qt", may_drop=index < len(forms) - 1,
                           numerus=True)
            continue
        if not (have.text or "").strip():
            result.add("missing", key)
            continue
        result.present += 1
        if have.unfinished:
            result.add("unfinished", key, "lupdate marked it unfinished")
        if context == "QApplication" and text == "LTR":
            # Qt lays the widgets out right to left when this says exactly RTL (Translator::translate).
            if (have.text == "RTL") != (direction == "rtl"):
                result.add("direction", key, "says %s, the language is %s" % (have.text, direction.upper()))
            continue
        check_text(result, rules, key, text, have.text or "", "qt")
        if not rules.same_allowed(language, "desktop", key, text, "qt") and have.text == text \
                and rules.has_words(text, "qt"):
            result.add("english", key, text[:60])
    result.extra = len([key for key in translated if key not in source])
    if direction == "rtl" and not any(k.startswith("QApplication|LTR|") for k in source):
        result.add("direction", "QApplication|LTR|", "the source has no LTR message")
    return result


def check_tokens(root: Path, language: str, rules: Rules, names: dict) -> Result:
    result = Result("tokens", language, total=len(names))
    for key, texts in names.items():
        text = texts.get(language)
        if not text:
            result.add("missing", key)
            continue
        result.present += 1
        check_text(result, rules, key, texts.get(SOURCE, ""), text, "printf")
    return result


# ---- the lists that offer a language -------------------------------------------------------------------------------

def quoted(text: str) -> list[str]:
    return re.findall(r'"([^"]+)"', text)


def wiring_points(root: Path) -> list[tuple[str, str, list[str] | None, object]]:
    """(client, where, the codes it lists or None when unreadable, the client's name of a code)."""

    def read(path: str) -> str:
        file = root / path
        return file.read_text("utf-8") if file.is_file() else ""

    def grab(path: str, pattern: str, parse=quoted):
        match = re.search(pattern, read(path), re.S)
        return parse(match.group(1)) if match else None

    def listed(path: str, pattern: str, symbol: str, generated, parse=quoted):
        """The list a client writes by hand, or, once its code names the generated one (symbol), that list:
        tools/app-languages/gen_language_lists.py writes it from offered.json."""
        text = read(path)
        match = re.search(pattern, text, re.S)
        if match and symbol not in match.group(1):
            return parse(match.group(1))
        return generated() if symbol in text else None

    def cmake_files(body: str) -> list[str]:
        return [name[:-3] for name in body.split() if name.endswith(".ts")]

    def generated_swift():
        return grab(GENERATED_SWIFT, r"static let offered: \[String\] = \[(.*?)\]")

    def generated_java():
        return grab(GENERATED_JAVA, r"static final String\[\] OFFERED = \{(.*?)\}")

    def generated_gradle():
        return grab(GENERATED_GRADLE, r"\n\s*resConfigs ([^\n]*)")

    def generated_cmake():
        return grab(GENERATED_CMAKE, r"set\(" + CMAKE_TRANSLATIONS + r"(.*?)\)", cmake_files)

    def generated_cpp():
        return grab(GENERATED_HEADER, r"constexpr const char\* OFFERED\[\] = \{(.*?)\}")

    def variant_group(table: str):
        text = read("khandaq-ios/Antidote.xcodeproj/project.pbxproj")
        match = re.search(r"/\* " + re.escape(table) + r" \*/ = \{\s*isa = PBXVariantGroup;\s*children = \((.*?)\);",
                          text, re.S)
        return re.findall(r"/\* ([\w-]+) \*/", match.group(1)) if match else None

    def ios_build(table: str):
        """The languages of a table in the iOS build: its variant group, and, once the app's build phase runs
        khandaq-ios/scripts/copy-offered-languages.sh, the languages of CFBundleLocalizations, which it copies."""
        group = variant_group(table)
        if group is None or IOS_COPY_SCRIPT not in read("khandaq-ios/Antidote.xcodeproj/project.pbxproj") \
                or not (root / "khandaq-ios" / IOS_COPY_SCRIPT).is_file():
            return group
        copied = bundle_localizations("khandaq-ios/Antidote/Antidote-Info.plist") or []
        return group + [code for code in copied if code not in group]

    def known_regions():
        match = re.search(r"knownRegions = \((.*?)\);", read("khandaq-ios/Antidote.xcodeproj/project.pbxproj"), re.S)
        return [r.strip().strip('"') for r in match.group(1).split(",") if r.strip()] if match else None

    def bundle_localizations(path: str):
        file = root / path
        if not file.is_file():
            return None
        return list(plistlib.loads(file.read_bytes()).get("CFBundleLocalizations", []))

    def arabic_first():
        path = root / TOKENS_JSON
        if not path.is_file():
            return None
        return list(json.loads(path.read_text("utf-8")).get("cascade", {}).get("arabic-first", [])) or None

    locales = {language["code"]: language.get("locale", "") for language in load_languages(root)}

    def mac_name(code: str):
        """macOS takes a localization of the language in any region; Chinese only as the app's, Simplified; Punjabi
        in Shahmukhi by its locale, as the desktop names it."""
        if code == "zh":
            return ("zh_CN", "zh-Hans", "zh_Hans", "zh-CN")
        if code == "pnb":
            return ("pa_PK", "pa-PK", "pa-Arab", "pa_Arab")
        return lambda item: re.split(r"[_-]", item)[0] == code

    def locales_config():
        path = root / ANDROID_RES / "xml/locales_config.xml"
        if not path.is_file():
            return None
        ns = "{http://schemas.android.com/apk/res/android}name"
        return [element.get(ns) for element in ElementTree.parse(path).getroot()]

    ios = "khandaq-ios/"
    helper = ("khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/"
              "AppLocaleHelper.java")
    offered_swift = "AppLanguageList.offered"
    offered_java = "AppLanguageList.OFFERED"
    return [
        ("ios", ios + "Antidote/AppLanguage.swift: supportedCodes (the picker, the phone's language)",
         listed(ios + "Antidote/AppLanguage.swift", r"supportedCodes = \[(.*?)\]", offered_swift, generated_swift),
         ios_code),
        ("ios", ios + "Antidote/Antidote-Info.plist: CFBundleLocalizations",
         bundle_localizations(ios + "Antidote/Antidote-Info.plist"), ios_code),
        ("ios", ios + "Antidote.xcodeproj: knownRegions", known_regions(), ios_code),
        ("ios", ios + "Antidote.xcodeproj: Localizable.strings in the build", ios_build("Localizable.strings"),
         ios_code),
        ("ios", ios + "Antidote.xcodeproj: InfoPlist.strings in the build", ios_build("InfoPlist.strings"),
         ios_code),
        ("ios", ios + "shareextension/ShareViewController.swift: supported",
         listed(ios + "shareextension/ShareViewController.swift", r"static let supported = \[(.*?)\]",
                offered_swift, generated_swift), ios_code),
        ("ios", ios + "pushextension/PushPreviewContent.swift: PushPreviewText.languages (words in the code)",
         listed(ios + "pushextension/PushPreviewContent.swift",
                r"enum PushPreviewText \{\s*static let languages = \[(.*?)\]", offered_swift, generated_swift),
         ios_code),
        ("ios", ios + "Antidote/KhandaqNames.swift: languages (words in the code)",
         listed(ios + "Antidote/KhandaqNames.swift", r"static let languages = \[(.*?)\]", offered_swift,
                generated_swift), ios_code),
        ("android", "app/build.gradle: resConfigs (what the APK keeps)",
         listed("khandaq-android-trifa/android-refimpl-app/app/build.gradle", r"\n\s*resConfigs ([^\n]*)",
                "languages.gradle", generated_gradle),
         android_qualifier),
        ("android", "res/xml/locales_config.xml (the phone's per-app language)", locales_config(), android_tag),
        ("android", "AppLocaleHelper.SUPPORTED_LANG_CODES (the phone's language)",
         listed(helper, r"SUPPORTED_LANG_CODES = \{(.*?)\}", offered_java, generated_java), android_qualifier),
        ("android", "AppLocaleHelper.CHOICE_CODES (the picker)",
         listed(helper, r"CHOICE_CODES = \{(.*?)\}", offered_java, generated_java), android_qualifier),
        ("desktop", "translations/CMakeLists.txt: qt5_add_translation (the build)",
         listed("khandaq-desktop/translations/CMakeLists.txt", r"qt5_add_translation\(translations_FILES(.*?)\)",
                CMAKE_TRANSLATIONS, generated_cmake, cmake_files), desktop_code),
        ("desktop", "src/model/air/airpreferences.cpp: interfaceLanguages (the picker, the system's language)",
         listed("khandaq-desktop/src/model/air/airpreferences.cpp",
                r"QStringList interfaceLanguages\(\)\s*\{(.*?)\n\}", "AirLanguageList::OFFERED", generated_cpp,
                lambda body: re.findall(r'QStringLiteral\("([^"]+)"\)', body)), desktop_code),
        ("desktop", "osx/info.plist: CFBundleLocalizations (the words macOS itself puts in the app's menus)",
         bundle_localizations("khandaq-desktop/osx/info.plist"), mac_name),
        ("tokens", "design/system/tokens.json: cascade.arabic-first (Arabic script leads the fonts)",
         arabic_first(), "rtl"),
    ]


def check_wiring(root: Path, codes: list[str]) -> list[tuple[str, str, list[str]]]:
    gaps = []
    directions = {language["code"]: language.get("dir", "ltr") for language in load_languages(root)}
    for client, where, listed, name in wiring_points(root):
        if listed is None:
            gaps.append((client, where, ["(the list was not found)"]))
            continue
        if name == "rtl":
            # The languages written right to left in the set are those of the Arabic script.
            missing = [code for code in codes if directions.get(code) == "rtl" and code not in listed]
        else:
            missing = [code for code in codes if not offered(name(code), listed)]
        if missing:
            gaps.append((client, where, missing))
    return gaps


def offered(names, listed: list[str]) -> bool:
    """Whether a list holds a language: its name, one of its names, or an item the predicate takes."""
    if callable(names):
        return any(names(item) for item in listed)
    if isinstance(names, str):
        names = (names,)
    return any(name in listed for name in names)


def extra_languages(root: Path, codes: list[str]) -> dict:
    """Translation folders and files of each client in no language of the set: kept, built or not."""
    ios = sorted(p.name[:-6] for p in (root / IOS_DIR).glob("*.lproj") if p.name[:-6] not in
                 {ios_code(c) for c in codes} | {"Base"})
    android = sorted(p.name[7:] for p in (root / ANDROID_RES).glob("values-*")
                     if (p / "strings.xml").is_file() and p.name[7:] not in {android_qualifier(c) for c in codes})
    desktop = sorted(p.stem for p in (root / DESKTOP_TS).glob("*.ts") if p.stem not in {desktop_code(c) for c in codes})
    return {"ios": ios, "android": android, "desktop": desktop}


# ---- the gate ------------------------------------------------------------------------------------------------------

def fault_names(result: Result) -> set[str]:
    """Each problem of a result as open_faults.json writes it: "<kind> <key>"."""
    return {"%s %s" % (kind, key) for kind, items in result.problems.items() for key, _ in items}


def read_table(root: Path, path: str, failures: list, optional: bool = False) -> dict:
    file = root / path
    if not file.is_file():
        if not optional:
            failures.append("%s is missing" % path)
        return {}
    try:
        table = json.loads(file.read_text("utf-8"))
    except json.JSONDecodeError as error:
        failures.append("%s is not JSON: %s" % (path, error))
        return {}
    if not isinstance(table, dict):
        failures.append("%s is not an object" % path)
        return {}
    return table


def gradle_blocks(text: str, *names: str) -> str:
    """What stands in the blocks names[0] { names[1] { ... } } of a Gradle script, comments and strings left out."""
    text = re.sub(r"\"(?:\\.|[^\"\\\n])*\"|'(?:\\.|[^'\\\n])*'|/\*.*?\*/|//[^\n]*", " ", text, flags=re.S)
    for name in names:
        bodies, depth, start = [], 0, None
        for mark in re.finditer(r"[{}]", text):
            if mark.group() == "{":
                if depth == 0 and re.search(r"(?:^|[\s;])%s\s*$" % name, text[:mark.start()]):
                    start = mark.end()
                depth += 1
            else:
                depth -= 1
                if depth == 0 and start is not None:
                    bodies.append(text[start:mark.start()])
                    start = None
        text = "\n".join(bodies)
    return text


def bundle_split_by_language(root: Path) -> bool:
    """Whether the bundle for Google Play is split by language, as it is unless the build says no."""
    file = root / ANDROID_GRADLE
    text = file.read_text("utf-8") if file.is_file() else ""
    said = re.findall(r"\benableSplit\s*=?\s*(\w+)", gradle_blocks(text, "android", "bundle", "language"))
    return not said or said[-1] != "false"


def check_gate(root: Path, report: Report) -> list[str]:
    """What keeps a language out of every picker until it is whole (docs/APP-LANGUAGES.md, 5, the gate); each item fails
    the run even with --warn. A language offered.json lists for a client has no gap of rules 1 to 8 in that client,
    and its token names are whole; the faults of a language offered before the gate may wait in open_faults.json,
    which only shrinks: an entry whose fault is gone fails as well. offered.json names languages of the set, and
    digits.json gives every language of the set its digits. The bundle for Google Play is not split by language.
    Results the run left out (--client, --lang) are not judged."""
    failures = []
    codes = [language["code"] for language in load_languages(root)]
    offered_table = read_table(root, OFFERED_JSON, failures)
    open_faults = read_table(root, OPEN_FAULTS_JSON, failures, optional=True)
    digits = read_table(root, DIGITS_JSON, failures)
    offered = {}
    for client in OFFERING_CLIENTS:
        listed = offered_table.get(client, [])
        if not isinstance(listed, list):
            failures.append("%s: %s is not a list" % (OFFERED_JSON, client))
            listed = []
        for code in listed:
            if code not in codes:
                failures.append("%s: %s offers %s, not a language of the set" % (OFFERED_JSON, client, code))
        offered[client] = [code for code in listed if code in codes]
    systems, rows = digits.get("systems", {}), digits.get("languages", {})
    if digits:
        for code in codes:
            if not isinstance(rows, dict) or not isinstance(systems, dict) or rows.get(code) not in systems:
                failures.append("%s: no digits for %s (a language of the set takes its CLDR default)" % (
                    DIGITS_JSON, code))
    if offered["android"] and bundle_split_by_language(root):
        failures.append("%s: android { bundle { language { enableSplit = false } } } is missing: Google Play would "
                        "give a phone only the languages of its settings, and the language is chosen in the app"
                        % ANDROID_GRADLE)
    waiting = {}
    for client, languages in open_faults.items():
        if client == "comment":
            continue
        if client not in OFFERING_CLIENTS or not isinstance(languages, dict):
            failures.append("%s: %s is not a client with its languages" % (OPEN_FAULTS_JSON, client))
            continue
        for language, names in languages.items():
            if language not in OFFERED_BEFORE_THE_GATE:
                failures.append("%s: %s %s: only the languages offered before the gate (%s) may wait for a fix; "
                                "a language is offered whole" % (OPEN_FAULTS_JSON, client, language,
                                                                 ", ".join(OFFERED_BEFORE_THE_GATE)))
            elif language not in offered[client]:
                failures.append("%s: %s %s: not offered, so nothing waits" % (OPEN_FAULTS_JSON, client, language))
            else:
                waiting[(client, language)] = set(names)
    offered_anywhere = {code for client in OFFERING_CLIENTS for code in offered[client]}
    for result in report.results:
        if result.client == "tokens":
            if result.language in offered_anywhere:
                failures += ["tokens %s: %s: offered, so its token names must be whole" % (result.language, name)
                             for name in sorted(fault_names(result))]
            continue
        if result.language not in offered.get(result.client, []):
            continue
        found = fault_names(result)
        allowed = waiting.get((result.client, result.language), set())
        failures += ["%s %s: %s: offered but not whole" % (result.client, result.language, name)
                     for name in sorted(found - allowed)]
        failures += ["%s %s: %s: fixed; take it out of %s" % (result.client, result.language, name, OPEN_FAULTS_JSON)
                     for name in sorted(allowed - found)]
    return failures


# ---- the run -------------------------------------------------------------------------------------------------------

@dataclass
class Report:
    results: list
    wiring: list
    extras: dict
    stale: list
    english_size: dict


def count_keys_of(sources: list[dict]) -> set:
    keys = set()
    for entries in sources:
        if entries:
            keys |= {key for key, entry in entries.items() if entry.forms is not None}
    return keys


def run(root: Path, clients: tuple, only: list[str] | None, since: str | None) -> Report:
    languages = load_languages(root)
    codes = [language["code"] for language in languages]
    directions = {language["code"]: language.get("dir", "ltr") for language in languages}
    rules = Rules.load(root)
    wanted = [code for code in codes if not only or code in only]
    results = []
    english_size = {}
    if "ios" in clients:
        source = load_ios(root, SOURCE) or {}
        source.pop(DUPLICATES, None)
        shipped = [load_ios(root, code) for code in codes]
        count_keys = count_keys_of([source] + shipped) & set(source)
        english_size["ios"] = source
        results += [check_ios(root, code, rules, source, count_keys) for code in wanted]
    if "android" in clients:
        source = load_android(root, None) or {}
        count_keys = {key for key, entry in source.items() if entry.forms is not None}
        english_size["android"] = {key: entry for key, entry in source.items()
                                   if key not in android_value_arrays(root)}
        results += [check_android(root, code, rules, source, count_keys) for code in wanted]
    if "desktop" in clients:
        source = load_desktop(root, DESKTOP_REFERENCE, with_source=True) or {}
        english_size["desktop"] = source
        results += [check_desktop(root, code, rules, source, directions[code]) for code in wanted]
    if "tokens" in clients:
        names = load_tokens(root)
        english_size["tokens"] = names
        results += [check_tokens(root, code, rules, names) for code in wanted]
    wiring = check_wiring(root, codes) if not only else [
        (c, w, [m for m in missing if m in only]) for c, w, missing in check_wiring(root, codes)
        if any(m in only for m in missing)]
    wiring = [(c, w, m) for c, w, m in wiring if c in clients]
    stale = stale_since(root, since, wanted, clients) if since else []
    return Report(results, wiring, extra_languages(root, codes), stale, english_size)


def stale_since(root: Path, ref: str, codes: list[str], clients: tuple) -> list[tuple[str, str, str]]:
    """Keys whose English changed since ref while a language's text of them stayed as it was (iOS and Android; the
    desktop's English is its key, so lupdate marks such a text unfinished by itself)."""
    loaders = []
    if "ios" in clients:
        loaders.append(("ios", lambda tree, code: load_ios(tree, code)))
    if "android" in clients:
        loaders.append(("android", lambda tree, code: load_android(tree, None if code == SOURCE else code)))
    if not loaders:
        return []
    stale = []
    with tempfile.TemporaryDirectory() as tmp:
        before_tree = Path(tmp)
        listed = subprocess.run(["git", "-C", str(root), "ls-tree", "-r", "--name-only", ref, "--", IOS_DIR,
                                 ANDROID_RES], capture_output=True, text=True, check=True).stdout.split()
        for path in listed:
            if path.endswith((".strings", ".stringsdict", ".xml")):
                blob = subprocess.run(["git", "-C", str(root), "show", "%s:%s" % (ref, path)], capture_output=True,
                                      check=True).stdout
                (before_tree / path).parent.mkdir(parents=True, exist_ok=True)
                (before_tree / path).write_bytes(blob)
        for client, load in loaders:
            before_en, now_en = load(before_tree, SOURCE) or {}, load(root, SOURCE) or {}
            changed = [key for key, entry in now_en.items()
                       if key in before_en and before_en[key].texts() != entry.texts()]
            for code in codes:
                if code == SOURCE or not changed:
                    continue
                before, now = load(before_tree, code) or {}, load(root, code) or {}
                stale += [(client, code, key) for key in changed
                          if key in now and key in before and now[key].texts() == before[key].texts()]
    return stale


def print_table(report: Report, out) -> None:
    clients = []
    for result in report.results:
        if result.client not in clients:
            clients.append(result.client)
    for client in clients:
        total = len(report.english_size.get(client, {}))
        print("%s: %d keys in English" % (client, total), file=out)
        print("  lang  present missing placeh plural glyph english brand unfin dir  extra", file=out)
        for result in report.results:
            if result.client != client:
                continue
            p = {kind: len(items) for kind, items in result.problems.items()}
            print("  %-5s %7d %7d %7d %6d %5d %7d %5d %5d %3d %6d%s" % (
                result.language, result.present, p["missing"], p["placeholder"], p["plural"], p["glyph"],
                p["english"], p["brand"], p["unfinished"], p["direction"], result.extra,
                "" if result.file else "  (no file)"), file=out)
    if report.wiring:
        print("Languages of the set the code does not offer:", file=out)
        for client, where, missing in report.wiring:
            print("  %s: %s: %s" % (client, where, ", ".join(missing)), file=out)
    for client, codes in report.extras.items():
        if codes:
            print("%s: translations of languages outside the set (not checked): %s" % (client, ", ".join(codes)),
                  file=out)
    for client, code, key in report.stale:
        print("stale: %s %s %s: the English changed, this text did not" % (client, code, key), file=out)


def print_summary(report: Report, out) -> None:
    """One line a client: the languages of the set that are whole, what is missing and what is wrong."""
    clients = []
    for result in report.results:
        if result.client not in clients:
            clients.append(result.client)
    for client in clients:
        mine = [r for r in report.results if r.client == client]
        whole = [r.language for r in mine if not r.failing()]
        missing = sum(len(r.problems["missing"]) for r in mine)
        wrong = sum(r.failing() - len(r.problems["missing"]) for r in mine)
        offered = len([w for w in report.wiring if w[0] == client])
        print("%s: %d of %d languages whole (%s); %d keys missing, %d wrong; %d lists leave languages out" % (
            client, len(whole), len(mine), ", ".join(whole) or "none", missing, wrong, offered), file=out)


def print_list(report: Report, out) -> None:
    for result in report.results:
        for kind, items in result.problems.items():
            for key, why in items:
                print("%s\t%s\t%s\t%s\t%s" % (result.client, result.language, kind, key.replace("\n", "\\n"),
                                              why.replace("\n", "\\n")), file=out)


def as_json(report: Report) -> dict:
    return {
        "results": [{"client": r.client, "language": r.language, "total": r.total, "present": r.present,
                     "file": r.file, "extra": r.extra,
                     "problems": {kind: [list(item) for item in items] for kind, items in r.problems.items()}}
                    for r in report.results],
        "wiring": [{"client": c, "where": w, "missing": m} for c, w, m in report.wiring],
        "extra_languages": report.extras,
        "stale": [list(item) for item in report.stale],
    }


def gaps(report: Report) -> int:
    return sum(result.failing() for result in report.results) + len(report.wiring) + len(report.stale)


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--client", action="append", choices=("ios", "android", "desktop", "tokens"))
    parser.add_argument("--lang", action="append", help="only these languages of the set")
    parser.add_argument("--list", action="store_true", help="one line a problem: client, language, kind, key, why")
    parser.add_argument("--summary", action="store_true", help="one line a client")
    parser.add_argument("--json", metavar="PATH", help="write the whole report as JSON")
    parser.add_argument("--since", metavar="REF", help="also find translations stale since this git ref")
    parser.add_argument("--warn", action="store_true",
                        help="report, but exit 0 (until the translations land); the gate still fails")
    parser.add_argument("--root", type=Path, default=ROOT,
                        help="the tree to check (default: this repository), as a scratch copy after tm.py import")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        suite = unittest.defaultTestLoader.loadTestsFromTestCase(SelfTest)
        return 0 if unittest.TextTestRunner(stream=sys.stdout, verbosity=1).run(suite).wasSuccessful() else 1
    root = args.root.resolve()
    clients = tuple(args.client or ("ios", "android", "desktop", "tokens"))
    known = [language["code"] for language in load_languages(root)]
    unknown = [code for code in args.lang or [] if code not in known]
    if unknown:
        parser.error("not in %s: %s" % (LANGUAGES_JSON, ", ".join(unknown)))
    report = run(root, clients, args.lang, args.since)
    closed = check_gate(root, report)
    if args.list:
        print_list(report, sys.stdout)
    elif args.summary:
        print_summary(report, sys.stdout)
    else:
        print_table(report, sys.stdout)
    if args.json:
        Path(args.json).write_text(json.dumps(dict(as_json(report), gate=closed), ensure_ascii=False, indent=1)
                                   + "\n", "utf-8")
    sys.stdout.flush()
    for failure in closed:
        print("gate: %s" % failure.replace("\n", "\\n"), file=sys.stderr)
    found = gaps(report)
    if found:
        print("app languages: %d gaps in the set of %d languages%s" % (
            found, len(known), " (warning only)" if args.warn and not closed else ""), file=sys.stderr)
    else:
        print("app languages: every language of the set is whole", file=sys.stderr)
    if closed:
        print("app languages: the gate fails, %d faults of offered languages (docs/APP-LANGUAGES.md, 5; "
              "even with --warn)" % len(closed), file=sys.stderr)
        return 1
    return 0 if args.warn or not found else 1


# ---- self-test -----------------------------------------------------------------------------------------------------

def remove_tree(root: Path) -> None:
    """Removes a test tree, git objects included: Windows refuses to delete read-only files."""
    import os
    import shutil
    import stat

    def writable_again(func, path, _error):
        os.chmod(path, stat.S_IWRITE)
        func(path)

    if sys.version_info >= (3, 12):
        shutil.rmtree(root, onexc=writable_again)
    else:
        shutil.rmtree(root, onerror=writable_again)


class SelfTest(unittest.TestCase):
    """Each rule on a made-up tree of three languages: English, Russian (whole) and Persian (right to left)."""

    LANGS = [{"code": "en", "dir": "ltr"}, {"code": "ru", "dir": "ltr"}, {"code": "fa", "dir": "rtl"}]

    def tree(self, changes: dict | None = None) -> Path:
        files = {
            LANGUAGES_JSON: json.dumps({"languages": self.LANGS}),
            EXCEPTIONS_JSON: json.dumps({"same_as_english": {"ru": {"ios": ["Localizable:same_ok"]}},
                                         "plural_free": {}}),
            GLOSSARY_JSON: json.dumps({"keep": ["Wi-Fi"]}),
            TOKENS_JSON: json.dumps({"themes": {"air": {"names": {"en": "Air", "ru": "Воздух", "fa": "هوا"}}},
                                     "backgrounds": {"names": {"brand": {"en": "Khandaq", "ru": "Khandaq",
                                                                         "fa": "Khandaq"}}}}),
            IOS_DIR + "/en.lproj/Localizable.strings":
                '/* a comment; with "quotes" */\n"hello" = "Hello, %@!";\n"brand" = "Open Khandaq";\n'
                '"same_ok" = "Status";\n"wifi" = "Wi-Fi";\n"count" = "%d messages";\n// tail\n',
            IOS_DIR + "/en.lproj/Localizable.stringsdict": plist({"count": plural_dict("%d message", "%d messages")}),
            IOS_DIR + "/en.lproj/InfoPlist.strings": '"NSCameraUsageDescription" = "You can scan QR codes.";\n',
            IOS_DIR + "/ru.lproj/Localizable.strings":
                '"hello" = "Привет, %@!";\n"brand" = "Откройте Khandaq";\n"same_ok" = "Status";\n'
                '"wifi" = "Wi-Fi";\n',
            IOS_DIR + "/ru.lproj/Localizable.stringsdict": plist({"count": {
                "NSStringLocalizedFormatKey": "%#@n@", "n": {"NSStringFormatSpecTypeKey": "NSStringPluralRuleType",
                                                             "NSStringFormatValueTypeKey": "d",
                                                             "one": "%d сообщение", "few": "%d сообщения",
                                                             "many": "%d сообщений", "other": "%d сообщения"}}}),
            IOS_DIR + "/ru.lproj/InfoPlist.strings": '"NSCameraUsageDescription" = "Можно сканировать QR-коды.";\n',
            IOS_DIR + "/fa.lproj/Localizable.strings": '"hello" = "سلام";\n',
            ANDROID_RES + "/values/strings.xml":
                '<resources xmlns:tools="t"><string name="app" translatable="false">Khandaq</string>'
                '<string name="hello">Hello, %1$s!</string><string name="pct">%1$d%% done</string>'
                '<plurals name="files"><item quantity="one">%1$d file</item>'
                '<item quantity="other">%1$d files</item></plurals>'
                '<string-array name="when"><item>Never</item><item>Always</item></string-array></resources>',
            ANDROID_RES + "/values-ru/strings.xml":
                '<resources><string name="hello">Привет, %1$s!</string><string name="pct">%1$d%% готово</string>'
                '<plurals name="files"><item quantity="one">%1$d файл</item><item quantity="few">%1$d файла</item>'
                '<item quantity="many">%1$d файлов</item><item quantity="other">%1$d файла</item></plurals>'
                '<string-array name="when"><item>Никогда</item><item>Всегда</item></string-array></resources>',
            DESKTOP_TS + "/ru.ts": ts("ru", [("Air", "Open %1", "", "Открыть %1", None),
                                             ("QApplication", "LTR", "", "LTR", None),
                                             ("Air", "%n file(s)", "", ["%n файл", "%n файла", "%n файлов"], None)]),
            DESKTOP_TS + "/fa.ts": ts("fa", [("Air", "Open %1", "", "باز کردن %1", None),
                                             ("QApplication", "LTR", "", "RTL", None),
                                             ("Air", "%n file(s)", "", ["%n پرونده"], None)]),
        }
        files.update(changes or {})
        root = Path(tempfile.mkdtemp())
        self.addCleanup(remove_tree, root)
        for path, text in files.items():
            if text is None:
                continue
            (root / path).parent.mkdir(parents=True, exist_ok=True)
            if isinstance(text, bytes):
                (root / path).write_bytes(text)
            else:
                (root / path).write_text(text, "utf-8")
        return root

    def result(self, root: Path, client: str, language: str) -> Result:
        report = run(root, (client,), [language], None)
        return report.results[0]

    def kinds(self, result: Result) -> dict:
        return {kind: [key for key, _ in items] for kind, items in result.problems.items() if items}

    def test_whole_russian_passes_everywhere(self):
        root = self.tree()
        for client in ("ios", "android", "desktop", "tokens"):
            with self.subTest(client=client):
                self.assertEqual(self.kinds(self.result(root, client, "ru")), {})

    def test_missing_keys_and_a_missing_file(self):
        root = self.tree()
        fa = self.result(root, "ios", "fa")
        self.assertEqual(sorted(self.kinds(fa)["missing"]),
                         ["InfoPlist:NSCameraUsageDescription", "Localizable:brand", "Localizable:count",
                          "Localizable:same_ok", "Localizable:wifi"])
        self.assertFalse(self.result(root, "android", "fa").file)

    def test_placeholders(self):
        root = self.tree({IOS_DIR + "/fa.lproj/Localizable.strings": '"hello" = "سلام %d";\n'})
        self.assertIn("Localizable:hello", self.kinds(self.result(root, "ios", "fa"))["placeholder"])
        root = self.tree({ANDROID_RES + "/values-ru/strings.xml":
                          '<resources><string name="hello">Привет, %s и %1$s!</string></resources>'})
        self.assertIn("hello", self.kinds(self.result(root, "android", "ru"))["placeholder"])

    def test_reordered_numbered_placeholders_pass(self):
        self.assertEqual(placeholder_fault("%1$@ sent %2$d files", "%2$d files from %1$@", "printf", False), "")
        self.assertEqual(placeholder_fault("%@ sent %d files", "%2$d files from %1$@", "printf", False), "")
        self.assertNotEqual(placeholder_fault("%@ sent %d files", "%d files from %@", "printf", False), "")
        self.assertEqual(placeholder_fault("%1 of %2", "%2 / %1", "qt", False), "")
        self.assertNotEqual(placeholder_fault("{name} left", "left", "printf", False), "")
        self.assertEqual(placeholder_fault("50%% of %d", "%d: 50%%", "printf", False), "")

    def test_plural_forms_per_cldr(self):
        root = self.tree({ANDROID_RES + "/values-ru/strings.xml":
                          '<resources><plurals name="files"><item quantity="one">%1$d файл</item>'
                          '<item quantity="other">%1$d файла</item></plurals></resources>'})
        self.assertIn("files", self.kinds(self.result(root, "android", "ru"))["plural"])
        root = self.tree({IOS_DIR + "/fa.lproj/Localizable.strings": '"count" = "%d پیام";\n'})
        self.assertIn("Localizable:count", self.kinds(self.result(root, "ios", "fa"))["plural"])

    def test_a_form_may_say_one_in_words(self):
        root = self.tree({ANDROID_RES + "/values-ru/strings.xml":
                          '<resources><plurals name="files"><item quantity="one">один файл</item>'
                          '<item quantity="few">%1$d файла</item><item quantity="many">%1$d файлов</item>'
                          '<item quantity="other">%1$d файла</item></plurals></resources>'})
        self.assertNotIn("plural", self.kinds(self.result(root, "android", "ru")))
        self.assertNotIn("placeholder", self.kinds(self.result(root, "android", "ru")))

    def test_value_arrays_stay_english(self):
        english = ('<resources><string name="hello">Hello, %1$s!</string>'
                   '<string-array name="quality_values"><item>2</item><item>0</item></string-array></resources>')
        root = self.tree({ANDROID_RES + "/values/strings.xml": english,
                          ANDROID_RES + "/values-ru/strings.xml":
                              '<resources><string name="hello">Привет, %1$s!</string>'
                              '<string-array name="quality_values"><item>0</item><item>2</item></string-array>'
                              '</resources>'})
        self.assertEqual(self.kinds(self.result(root, "android", "ru")), {"placeholder": ["quality_values"]})
        self.assertEqual(self.result(root, "android", "en").total, 1)

    def test_the_words_of_the_libraries_are_not_extra(self):
        words = '<resources><string name="abc_action_bar_up_description">Назад</string></resources>'
        for file in ANDROID_LIBRARY_WORDS:
            root = self.tree({ANDROID_RES + "/values-ru/" + file: words})
            self.assertEqual(self.result(root, "android", "ru").extra, 0)
        root = self.tree({ANDROID_RES + "/values-ru/strings_more.xml": words})
        self.assertEqual(self.result(root, "android", "ru").extra, 1)

    def test_qt_numerus_forms(self):
        root = self.tree({DESKTOP_TS + "/ru.ts": ts("ru", [("Air", "Open %1", "", "Открыть %1", None),
                                                           ("QApplication", "LTR", "", "LTR", None),
                                                           ("Air", "%n file(s)", "", ["%n файл", "%n файла"], None)])})
        self.assertIn("plural", self.kinds(self.result(root, "desktop", "ru")))

    def test_banned_glyphs_brand_and_english(self):
        root = self.tree({IOS_DIR + "/ru.lproj/Localizable.strings":
                          '"hello" = "Привет \u2014 %@";\n"brand" = "Откройте Хандак";\n"same_ok" = "Status";\n'
                          '"wifi" = "Wi-Fi";\n'})
        kinds = self.kinds(self.result(root, "ios", "ru"))
        self.assertEqual(kinds["glyph"], ["Localizable:hello"])
        self.assertEqual(kinds["brand"], ["Localizable:brand"])
        root = self.tree({IOS_DIR + "/ru.lproj/Localizable.strings":
                          '"hello" = "Hello, %@!";\n"brand" = "Откройте Khandaq";\n"same_ok" = "Status";\n'
                          '"wifi" = "Wi-Fi";\n'})
        self.assertEqual(self.kinds(self.result(root, "ios", "ru"))["english"], ["Localizable:hello"])

    def test_a_text_the_tm_keeps_in_english(self):
        changes = {IOS_DIR + "/fa.lproj/Localizable.strings": '"hello" = "Hello, %@!";\n'}
        self.assertIn("english", self.kinds(self.result(self.tree(changes), "ios", "fa")))
        changes[TM_DIR + "/fa.json"] = json.dumps({"same_as_english": ["Hello, {1}!"]})
        self.assertNotIn("english", self.kinds(self.result(self.tree(changes), "ios", "fa")))

    def test_unfinished_and_direction_on_the_desktop(self):
        root = self.tree({DESKTOP_TS + "/fa.ts": ts("fa", [("Air", "Open %1", "", "باز کردن %1", "unfinished"),
                                                           ("QApplication", "LTR", "", "LTR", None),
                                                           ("Air", "%n file(s)", "", ["%n پرونده"], None)])})
        kinds = self.kinds(self.result(root, "desktop", "fa"))
        self.assertEqual(kinds["unfinished"], ["Air|Open %1|"])
        self.assertEqual(kinds["direction"], ["QApplication|LTR|"])

    def test_wiring_names_what_the_code_leaves_out(self):
        root = self.tree({"khandaq-ios/Antidote/AppLanguage.swift": 'static let supportedCodes = ["en", "ru"]\n',
                          "khandaq-desktop/translations/CMakeLists.txt":
                              "qt5_add_translation(translations_FILES\n  en.ts\n  ru.ts\n  fa.ts\n)\n"})
        gaps_found = {where: missing for _, where, missing in check_wiring(root, ["en", "ru", "fa"])}
        picker = [w for w in gaps_found if "supportedCodes" in w][0]
        self.assertEqual(gaps_found[picker], ["fa"])
        self.assertFalse([w for w in gaps_found if "qt5_add_translation" in w])

    def test_token_names_beyond_tokens_json_come_from_the_tm(self):
        tokens = json.dumps({"themes": {"air": {"names": {"en": "Air", "ru": "Воздух"}}},
                             "backgrounds": {"names": {"brand": {"en": "Khandaq", "ru": "Khandaq"},
                                                       "dots": {"en": "Dots", "ru": "Точки"}}}})
        root = self.tree({TOKENS_JSON: tokens})
        self.assertEqual(sorted(self.kinds(self.result(root, "tokens", "fa"))["missing"]),
                         ["backgrounds.brand", "backgrounds.dots", "themes.air"])
        memory = {"texts": {"Air": "\u0647\u0648\u0627", "Dots": "\u0646\u0642\u0627\u0637"},
                  "keys": {"tokens:backgrounds.dots": "\u062e\u0627\u0644\u200c\u0647\u0627"},
                  "same_as_english": ["Khandaq"]}
        root = self.tree({TOKENS_JSON: tokens, TM_DIR + "/fa.json": json.dumps(memory),
                          TM_DIR + "/ru.json": json.dumps({"texts": {"Air": "Небо"}})})
        self.assertEqual(self.kinds(self.result(root, "tokens", "fa")), {})
        names = load_tokens(root)
        self.assertEqual(names["backgrounds.dots"]["fa"], "\u062e\u0627\u0644\u200c\u0647\u0627")
        self.assertEqual(names["backgrounds.brand"]["fa"], "Khandaq")
        self.assertEqual(names["themes.air"]["ru"], "Воздух")

    def test_ios_build_takes_the_languages_its_copy_phase_copies(self):
        """The iOS build takes the variant groups' languages, and those of CFBundleLocalizations once the app's
        build phase copies them; without the phase (or its script) the variant groups alone."""
        pbxproj = ("/* Localizable.strings */ = {\n\t\t\tisa = PBXVariantGroup;\n\t\t\tchildren = (\n"
                   "\t\t\t\tA /* en */,\n\t\t\t\tB /* ru */,\n\t\t\t);\n\t\t};\n"
                   "/* InfoPlist.strings */ = {\n\t\t\tisa = PBXVariantGroup;\n\t\t\tchildren = (\n"
                   "\t\t\t\tC /* en */,\n\t\t\t);\n\t\t};\n")
        phase = 'shellScript = "/bin/bash \\"${SRCROOT}/%s\\"\\n";\n' % IOS_COPY_SCRIPT
        info = plist({"CFBundleLocalizations": ["ru", "en", "fa"]})

        def built(changes: dict) -> dict:
            root = self.tree(changes)
            return {where.split(": ")[-1]: listed for client, where, listed, _ in wiring_points(root)
                    if client == "ios" and "in the build" in where}

        files = {"khandaq-ios/Antidote.xcodeproj/project.pbxproj": pbxproj,
                 "khandaq-ios/Antidote/Antidote-Info.plist": info}
        self.assertEqual(built(files), {"Localizable.strings in the build": ["en", "ru"],
                                        "InfoPlist.strings in the build": ["en"]})
        files["khandaq-ios/Antidote.xcodeproj/project.pbxproj"] = pbxproj + phase
        self.assertEqual(built(files), {"Localizable.strings in the build": ["en", "ru"],
                                        "InfoPlist.strings in the build": ["en"]}, "a phase without its script")
        files["khandaq-ios/" + IOS_COPY_SCRIPT] = "#!/bin/bash\n"
        self.assertEqual(built(files), {"Localizable.strings in the build": ["en", "ru", "fa"],
                                        "InfoPlist.strings in the build": ["en", "ru", "fa"]})

    def test_wiring_reads_the_generated_list_a_client_names(self):
        """A client whose code takes the list gen_language_lists.py writes is read through that list."""
        root = self.tree({
            "khandaq-ios/Antidote/AppLanguage.swift": "@objc static let supportedCodes = AppLanguageList.offered\n",
            GENERATED_SWIFT: 'enum AppLanguageList {\n    static let offered: [String] = ["en", "ru"]\n}\n',
            "khandaq-desktop/translations/CMakeLists.txt":
                "include(languages.cmake)\nqt5_add_translation(translations_FILES ${%s})\n" % CMAKE_TRANSLATIONS,
            GENERATED_CMAKE: "set(%s\n  en.ts\n  ru.ts\n  fa.ts\n)\n" % CMAKE_TRANSLATIONS,
            "khandaq-desktop/src/model/air/airpreferences.cpp":
                "QStringList interfaceLanguages()\n{\n    return offered(AirLanguageList::OFFERED);\n}\n",
            GENERATED_HEADER: 'constexpr const char* OFFERED[] = {"en", "ru"};\n',
            "khandaq-android-trifa/android-refimpl-app/app/build.gradle":
                "android {\n}\napply from: 'languages.gradle'\n",
            GENERATED_GRADLE: 'android {\n    defaultConfig {\n        resConfigs "en", "ru", "fa"\n    }\n}\n'})
        read = {where: listed for _, where, listed, _ in wiring_points(root)}
        found = {where: missing for _, where, missing in check_wiring(root, ["en", "ru", "fa"])}

        def at(part: str):
            return [where for where in read if part in where][0]

        self.assertEqual(read[at("supportedCodes")], ["en", "ru"])
        self.assertEqual(found[at("supportedCodes")], ["fa"])
        self.assertEqual(read[at("qt5_add_translation")], ["en", "ru", "fa"])
        self.assertNotIn(at("qt5_add_translation"), found)
        self.assertEqual(read[at("interfaceLanguages")], ["en", "ru"])
        self.assertEqual(read[at("resConfigs")], ["en", "ru", "fa"])
        self.assertIsNone(read[at("SUPPORTED_LANG_CODES")])

    WHOLE_BUNDLE = ('android {\n    // bundle {\n    defaultConfig { url "https://khandaq.org/{" }\n'
                    '    bundle {\n        language {\n            enableSplit = false\n        }\n    }\n}\n')

    def gate_files(self) -> dict:
        """The gate's files: English and Russian are offered by every client and whole; Persian is not."""
        return {
            ANDROID_GRADLE: self.WHOLE_BUNDLE,
            OFFERED_JSON: json.dumps({"ios": ["en", "ru"], "android": ["en", "ru"], "desktop": ["en", "ru"]}),
            DIGITS_JSON: json.dumps({"systems": {"latn": "0", "arabext": "\u06f0"},
                                     "languages": {"en": "latn", "ru": "latn", "fa": "arabext"}}),
            DESKTOP_TS + "/en.ts": ts("en", [("Air", "Open %1", "", "Open %1", None),
                                             ("QApplication", "LTR", "", "LTR", None),
                                             ("Air", "%n file(s)", "", ["%n file", "%n files"], None)]),
        }
    BROKEN_RU = ('<resources><string name="hello">Привет!</string><string name="pct">%1$d%% готово</string>'
                 '<plurals name="files"><item quantity="one">%1$d файл</item><item quantity="few">%1$d файла</item>'
                 '<item quantity="many">%1$d файлов</item><item quantity="other">%1$d файла</item></plurals>'
                 '<string-array name="when"><item>Никогда</item><item>Всегда</item></string-array></resources>')

    def gate_of(self, changes: dict | None = None) -> list[str]:
        root = self.tree(dict(self.gate_files(), **(changes or {})))
        return check_gate(root, run(root, ("ios", "android", "desktop", "tokens"), None, None))

    def main_of(self, root: Path, *args: str) -> tuple[int, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                code = main(["--root", str(root)] + list(args))
            except SystemExit as stop:
                code = stop.code
        return code, out.getvalue() + err.getvalue()

    def test_the_gate_lets_whole_offered_languages_pass(self):
        self.assertEqual(self.gate_of(), [])
        code, text = self.main_of(self.tree(self.gate_files()), "--warn", "--summary")
        self.assertEqual(code, 0, text)
        self.assertIn("(warning only)", text)

    def test_an_offered_language_that_is_not_whole_fails_even_with_warn(self):
        offered = json.dumps({"ios": ["en", "ru", "fa"], "android": ["en", "ru"], "desktop": ["en", "ru"]})
        tokens = json.dumps({"themes": {"air": {"names": {"en": "Air", "ru": "Воздух"}}}})
        failures = self.gate_of({OFFERED_JSON: offered, TOKENS_JSON: tokens})
        self.assertIn("ios fa: missing Localizable:brand: offered but not whole", failures)
        self.assertIn("tokens fa: missing themes.air: offered, so its token names must be whole", failures)
        self.assertFalse([f for f in failures if f.startswith(("android fa", "desktop fa", "tokens ru"))])
        code, text = self.main_of(self.tree(dict(self.gate_files(), **{OFFERED_JSON: offered})), "--warn", "--summary")
        self.assertEqual(code, 1)
        self.assertIn("the gate fails", text)

    def test_open_faults_wait_only_for_the_languages_offered_before_and_only_shrink(self):
        broken = {ANDROID_RES + "/values-ru/strings.xml": self.BROKEN_RU}
        self.assertEqual(self.gate_of(broken), ["android ru: placeholder hello: offered but not whole"])
        waiting = {OPEN_FAULTS_JSON: json.dumps({"android": {"ru": ["placeholder hello"]}})}
        self.assertEqual(self.gate_of(dict(broken, **waiting)), [])
        self.assertEqual(self.gate_of(waiting),
                         ["android ru: placeholder hello: fixed; take it out of %s" % OPEN_FAULTS_JSON])
        offered = json.dumps({"ios": ["en", "ru", "fa"], "android": ["en", "ru"], "desktop": ["en", "ru"]})
        newcomer = {OFFERED_JSON: offered, OPEN_FAULTS_JSON: json.dumps({"ios": {"fa": ["missing Localizable:brand"]}})}
        self.assertTrue([f for f in self.gate_of(newcomer) if "ios fa: only the languages offered before" in f])
        unoffered = {OPEN_FAULTS_JSON: json.dumps({"desktop": {"ar": ["missing Air|Open %1|"]}})}
        self.assertEqual(self.gate_of(unoffered), ["%s: desktop ar: not offered, so nothing waits" % OPEN_FAULTS_JSON])

    def test_the_gate_reads_offered_json_and_the_digits(self):
        offered = json.dumps({"ios": ["en", "de"], "android": ["en"], "desktop": ["en"]})
        self.assertEqual(self.gate_of({OFFERED_JSON: offered}),
                         ["%s: ios offers de, not a language of the set" % OFFERED_JSON])
        digits = json.dumps({"systems": {"latn": "0"}, "languages": {"en": "latn", "ru": "latn", "fa": "arabext"}})
        self.assertEqual(self.gate_of({DIGITS_JSON: digits}),
                         ["%s: no digits for fa (a language of the set takes its CLDR default)" % DIGITS_JSON])
        self.assertEqual(self.gate_of({OFFERED_JSON: None}), ["%s is missing" % OFFERED_JSON])

    def test_the_gate_keeps_every_language_in_the_bundle(self):
        fault = self.gate_of({ANDROID_GRADLE: None})
        self.assertEqual(len(fault), 1)
        self.assertTrue(fault[0].startswith(ANDROID_GRADLE + ": android { bundle {"), fault)
        for text in ("android {\n}\n", "android { bundle { language { } } }",
                     "bundle { language { enableSplit = false } }",
                     "android { bundle { density { enableSplit = false } } }",
                     "android { /* bundle { language { enableSplit = false } } */ }",
                     "android {\n    // bundle { language { enableSplit = false } }\n}\n",
                     "android { bundle { language { enableSplit = true } } }",
                     "android { bundle { language { enableSplit = false\n enableSplit = true } } }"):
            self.assertEqual(self.gate_of({ANDROID_GRADLE: text}), fault, text)
        for text in ("android { bundle { language { enableSplit false } } }",
                     "android { }\nandroid { bundle { abi { enableSplit = true }\n language { enableSplit = false } } }"):
            self.assertEqual(self.gate_of({ANDROID_GRADLE: text}), [], text)
        nobody = json.dumps({"ios": ["en", "ru"], "android": [], "desktop": ["en", "ru"]})
        self.assertEqual(self.gate_of({ANDROID_GRADLE: None, OFFERED_JSON: nobody}), [])

    def test_root_checks_another_tree(self):
        root = self.tree(self.gate_files())
        code, text = self.main_of(root, "--warn", "--summary", "--client", "ios")
        self.assertEqual(code, 0, text)
        self.assertIn("ios: 2 of 3 languages whole (en, ru)", text)
        code, text = self.main_of(root, "--lang", "de")
        self.assertEqual(code, 2)

    def test_stale_since_a_ref(self):
        root = self.tree()
        git = ["git", "-C", str(root), "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false"]
        subprocess.run(git + ["init", "-q"], check=True)
        subprocess.run(git + ["add", "-A"], check=True)
        subprocess.run(git + ["commit", "-q", "-m", "base"], check=True)
        english = root / IOS_DIR / "en.lproj/Localizable.strings"
        english.write_text(english.read_text("utf-8").replace("Hello, %@!", "Hi, %@!"), "utf-8")
        self.assertEqual(stale_since(root, "HEAD", ["en", "ru", "fa"], ("ios", "android")),
                         [("ios", "ru", "Localizable:hello"), ("ios", "fa", "Localizable:hello")])

    def test_strings_parser(self):
        pairs, duplicates = parse_strings('/* c */ "a" = "x\\"y\\n\\U0041";\n"b" = "1"; "b" = "2";\nc;\n')
        self.assertEqual(pairs, {"a": 'x"y\nA', "b": "2", "c": "c"})
        self.assertEqual(duplicates, ["b"])

    def test_the_real_tree_reads(self):
        """The checker reads master's files: every client has an English source and the set its languages."""
        report = run(ROOT, ("ios", "android", "desktop", "tokens"), ["en"], None)
        for client in ("ios", "android", "desktop", "tokens"):
            self.assertGreater(len(report.english_size[client]), 10, client)
        for client, where, listed, _ in wiring_points(ROOT):
            self.assertIsNotNone(listed, where)


def plural_dict(one: str, other: str) -> dict:
    return {"NSStringLocalizedFormatKey": "%#@n@", "n": {"NSStringFormatSpecTypeKey": "NSStringPluralRuleType",
                                                         "NSStringFormatValueTypeKey": "d", "one": one,
                                                         "other": other}}


def plist(value: dict) -> bytes:
    return plistlib.dumps(value)


def ts(language: str, messages: list) -> str:
    out = ['<?xml version="1.0" encoding="utf-8"?>\n<TS version="2.1" language="%s">' % language]
    for context, source, comment, translation, kind in messages:
        attribute = ' type="%s"' % kind if kind else ""
        out.append("<context><name>%s</name>" % context)
        if isinstance(translation, list):
            forms = "".join("<numerusform>%s</numerusform>" % form for form in translation)
            out.append('<message numerus="yes"><source>%s</source><translation%s>%s</translation></message>' % (
                source, attribute, forms))
        else:
            note = "<comment>%s</comment>" % comment if comment else ""
            out.append("<message><source>%s</source>%s<translation%s>%s</translation></message>" % (
                source, note, attribute, translation))
        out.append("</context>")
    out.append("</TS>")
    return "\n".join(out)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
