#!/usr/bin/env python3
"""khandaq.org in every language of tools/site-i18n/languages.json (task 25, 06.12.2026).

English is the source. web/index.html, changelog.html, privacy.html, 404.html and downloads/index.html
are the templates of every generated language: each piece of text in them (a run of words with its
inline markup, or a translatable attribute) is looked up, by its English, in the language's catalog
tools/site-i18n/<code>.json, and the page is written to web/<code>/ with that language's words, its
direction, its addresses and its links. Russian stays written by hand in web/ru/, as before.

The script also writes, in every page of every language, the two regions between its markers: the
hreflang alternates (plus, on the English pages, the one inline script that sends a visitor to the
language they chose or their browser asks for) and the language picker; and web/sitemap.xml; and the
region of web/style.css that paints the picker's flags; and, per generated language, the words of the invitation page (web/<code>/link.json, which web/assets/link.js
fetches) and of the scripts (a JSON block in the page, which site.js and visit-stats.js read).

Inline markup in a run is written as numbered placeholders, <t1>...</t1> for an element that wraps
words and <t1/> for one kept whole (code, an address, a number); version and build numbers are {0},
{1}, so a release does not make a translation stale. A catalog entry must keep every placeholder.

    python3 scripts/build-site-languages.py             # write everything
    python3 scripts/build-site-languages.py --check     # fail when anything written is stale, or a
                                                        # translation is missing, stale or broken
    python3 scripts/build-site-languages.py --source    # write tools/site-i18n/source.json, the English
                                                        # to translate, with where each piece is
    python3 scripts/build-site-languages.py --allow-missing   # write with English for what is missing
                                                        # (a preview only: --check refuses the result)

Standard library and node (the English of the invitation page is read from web/assets/link.js).
"""
from __future__ import annotations

import argparse
import hashlib
import html
import json
import re
import struct
import subprocess
import sys
import unicodedata
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / "web"
I18N = ROOT / "tools" / "site-i18n"
SITE = "https://khandaq.org"
FORBIDDEN = re.compile("[—–…]")
# KHANDAQ (19.12.2026): letters a language writes otherwise, the table of the apps (LANGUAGE_LETTERS of
# tools/app-languages/check_app_languages.py, kept equal by a test). IBM Plex Sans, the site's font as the
# apps', draws the Uzbek letters' apostrophe ʻ (U+02BB) at Plex Mono's width with the mark in its middle,
# so "Koʻrinish" reads "Ko ʻ rinish"; ‘ (U+2018) is a letter's width.
LANGUAGE_LETTERS = {"uz": {"\u02bb": "\u2018"}}


def letter_wrong(code: str, text: str) -> str | None:
    """Why text cannot stand in language code by LANGUAGE_LETTERS, or None."""
    for letter, instead in LANGUAGE_LETTERS.get(code, {}).items():
        if letter in text:
            return f"U+{ord(letter):04X}, written U+{ord(instead):04X} in {code} (LANGUAGE_LETTERS)"
    return None


LANGS = json.loads((I18N / "languages.json").read_text(encoding="utf-8"))["languages"]
BY_CODE = {lang["code"]: lang for lang in LANGS}
GENERATED = [lang for lang in LANGS if lang["code"] not in ("en", "ru")]

# Page groups: the English template (relative to web/) and the file each generated language gets.
TEMPLATES = {
    "home": "index.html",
    "changelog": "changelog.html",
    "privacy": "privacy.html",
    "downloads": "downloads/index.html",
    "notfound": "404.html",
}
# The pages written by hand, whose marked regions this script keeps.
HAND = {
    "index.html": ("home", "en"),
    "changelog.html": ("changelog", "en"),
    "privacy.html": ("privacy", "en"),
    "downloads/index.html": ("downloads", "en"),
    "404.html": ("notfound", "en"),
    "ru/index.html": ("home", "ru"),
    "ru/changelog.html": ("changelog", "ru"),
    "ru/privacy.html": ("privacy", "ru"),
    "ru/downloads/index.html": ("downloads", "ru"),
}
# KHANDAQ (SEO, 19.12.2026): the download mirror is indexed too. It is the only page that lists the files
# khandaq.org itself serves, each with its signature, and SHA256SUMS: the home page links GitHub's releases
# and this page. The apps never open it: they read the files under /downloads/ and open /#download.
INDEXED = ("home", "changelog", "privacy", "downloads")
LINK_PAGE = "link.html"
# KHANDAQ (task 46): the copies of the invitation page with the link preview of a kind (scripts/generate-link-page.py).
# Their picker is written here too, so the two scripts may run in either order; their h1 is link.html's by design.
LINK_KIND_PAGE = re.compile(r"link-[a-z]\.html")

# KHANDAQ (SEO, 19.12.2026): the meta description of an indexed page is what a search result shows under
# the title. Both audits, SE Ranking and Ahrefs, are clean with 110 to 155 characters, which they count as
# characters in every script, Chinese and Japanese too (NFC: a letter with its marks is one).
DESCRIPTION_CHARS = (110, 155)
META_DESCRIPTION = re.compile(r'<meta name="description" content="([^"]*)"')


def description_problems(code: str, rel: str, text: str) -> list[str]:
    """What is wrong with the meta description of an indexed page: nothing, or no description, or its length."""
    found = META_DESCRIPTION.search(text)
    if not found:
        return [f'{code}: {rel} has no <meta name="description">']
    words = unicodedata.normalize("NFC", html.unescape(found.group(1)))
    low, high = DESCRIPTION_CHARS
    if low <= len(words) <= high:
        return []
    return [f"{code}: the description of {rel} has {len(words)} characters, not {low} to {high}: {words[:70]}"]


# KHANDAQ (SEO, 19.12.2026): the title and the h1 name one page, so no two pages of the site may share
# them; pr-cy and the audits flag a pair (the Urdu and Punjabi pages had the same words). The title of an
# indexed page has TITLE_CHARS: both audits are clean with 30 to 60 characters, counted alike in every
# script. The 404 page and the invitation page are not indexed.
PAGE_NAMES = {"title": re.compile(r"<title>(.*?)</title>", re.S), "h1": re.compile(r"<h1\b[^>]*>(.*?)</h1>", re.S)}
TITLE_CHARS = (30, 60)


def reader_words(fragment: str) -> str:
    """A piece of a page as a reader sees it: no markup, entities decoded, spaces collapsed."""
    return " ".join(html.unescape(re.sub(r"<[^>]+>", " ", fragment)).split())


def page_code(rel: str) -> str:
    """The language of a page of web/, by its folder."""
    folder = rel.split("/")[0]
    return folder if folder in BY_CODE else "en"


def page_group(rel: str) -> str | None:
    """The page group (TEMPLATES) of a page of web/, or None for a page of none (the invitation page)."""
    parts = rel.split("/")
    if len(parts) > 1 and parts[0] in BY_CODE:
        rel = "/".join(parts[1:])
    return next((group for group, template in TEMPLATES.items() if template == rel), None)


def shared_name_problems(files: dict[Path, str]) -> list[str]:
    """A problem for each page whose title or h1, as a reader sees it, is also another page's."""
    problems = []
    for tag, pattern in PAGE_NAMES.items():
        pages: dict[str, list[str]] = {}
        for path, text in files.items():
            if path.suffix != ".html" or LINK_KIND_PAGE.fullmatch(path.name):
                continue
            for found in pattern.findall(text):
                pages.setdefault(reader_words(found), []).append(path.relative_to(WEB).as_posix())
        for words, rels in pages.items():
            if len(rels) < 2:
                continue
            for rel in rels:
                others = ", ".join(r for r in rels if r != rel)
                problems.append(f"{page_code(rel)}: the <{tag}> of {rel} is also on {others}: {words}")
    return problems


def title_problems(files: dict[Path, str]) -> list[str]:
    """A problem for each indexed page whose title has fewer or more characters than TITLE_CHARS."""
    problems = []
    low, high = TITLE_CHARS
    for path, text in files.items():
        if path.suffix != ".html":
            continue
        rel = path.relative_to(WEB).as_posix()
        if page_group(rel) not in INDEXED:
            continue
        for found in PAGE_NAMES["title"].findall(text):
            words = unicodedata.normalize("NFC", reader_words(found))
            if not low <= len(words) <= high:
                problems.append(f"{page_code(rel)}: the title of {rel} has {len(words)} characters, "
                                f"not {low} to {high}: {words}")
    return problems


# KHANDAQ (site shots, 09.12.2026): the screens of the home page are captured in every language, as
# web/assets/shots/<scene>-<code>-<width>.webp; the English template names the English ones. A generated page takes
# its language's in every srcset. A scene of SHOTS_IN_EVERY_LANGUAGE missing in a language is a problem; another
# scene (the iPad: the App Store version speaks four languages) shows the English one where the language has none.
# The JPEG of an <img> stays English: only a browser without WebP falls back to it. Each screen's address carries the
# stamp of its own file (?v=, scripts/version-site-assets.py), so a language's screen gets its own stamp here.
SHOTS = WEB / "assets" / "shots"
SHOT_IN_SRCSET = re.compile(r"/assets/shots/([a-z0-9-]+?)-en-(\d+)\.webp(?:\?v=[0-9a-f]+)?")
# Redesign v2 (19.12.2026): the phone scenes of the new design (tools/site-shots/build_assets.py); a scene joins this
# list once every language of the site is captured, until then a language without it shows the English one.
SHOTS_IN_EVERY_LANGUAGE: tuple[str, ...] = (
    "chat-light", "chat-dark", "group-light", "group-dark", "files-light", "files-dark", "calls-light", "calls-dark", "themes-light", "themes-dark", "profile-dark",
)
MISSING_SHOTS: list[str] = []


def shot_stamp(name: str) -> str:
    """The version stamp of a screen as scripts/version-site-assets.py writes it: the first 10 hex digits of the
    SHA-256 of the file, which the server sends as it is."""
    return hashlib.sha256((SHOTS / name).read_bytes()).hexdigest()[:10]


def shots_of(srcset: str, code: str) -> str:
    """A srcset of the English shots, with the shots of this language where it has them."""
    def one(m: re.Match) -> str:
        scene, width = m.group(1), m.group(2)
        name = f"{scene}-{code}-{width}.webp"
        if (SHOTS / name).is_file():
            return f"/assets/shots/{name}?v={shot_stamp(name)}"
        if scene in SHOTS_IN_EVERY_LANGUAGE:
            MISSING_SHOTS.append(f"{code}: no web/assets/shots/{name}")
        return m.group(0)
    return SHOT_IN_SRCSET.sub(one, srcset)


HEAD_BEGIN = "<!-- KHANDAQ-LANGS-HEAD-BEGIN: written by scripts/build-site-languages.py, do not edit -->"
HEAD_END = "<!-- KHANDAQ-LANGS-HEAD-END -->"
PICK_BEGIN = "<!-- KHANDAQ-LANGS-PICK-BEGIN: written by scripts/build-site-languages.py, do not edit -->"
PICK_END = "<!-- KHANDAQ-LANGS-PICK-END -->"


def url_of(group: str, code: str) -> str | None:
    """The address of a page group in a language, or None where that language has no such page."""
    if group == "home":
        return "/" if code == "en" else f"/{code}/"
    if group == "changelog":
        return "/changelog" if code == "en" else f"/{code}/changelog.html"
    if group == "privacy":
        return "/privacy.html" if code == "en" else f"/{code}/privacy.html"
    if group == "downloads":
        return "/downloads/" if code == "en" else f"/{code}/downloads/"
    return None


def picker_target(group: str, code: str) -> str:
    return url_of(group, code) or url_of("home", code)


# ---- reading a page ---------------------------------------------------------------------------------

TOKEN = re.compile(
    r"<!--.*?-->"
    r"|<!DOCTYPE[^>]*>"
    r"|<(script|style)\b(?:[^>\"']|\"[^\"]*\"|'[^']*')*>.*?</\1\s*>"
    r"|</[a-zA-Z][\w:-]*\s*>"
    r"|<[a-zA-Z][\w:-]*(?:\s+[^\s=/>]+(?:\s*=\s*(?:\"[^\"]*\"|'[^']*'|[^\s>]+))?)*\s*/?>"
    r"|[^<]+",
    re.S | re.I,
)
ATTR = re.compile(r"\s+([^\s=/>]+)(?:\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s>]+)))?")
VOID = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr"}
INLINE = {"a", "abbr", "b", "bdi", "br", "cite", "code", "em", "i", "kbd", "mark", "q", "s", "samp", "small",
          "strong", "sub", "sup", "time", "u", "var", "wbr"}
ATOMIC = {"code", "kbd", "samp", "var", "br", "wbr"}
SKIP = {"script", "style", "svg", "pre", "template"}
TRANSLATED_ATTRS = ("title", "alt", "aria-label", "placeholder", "data-cta", "data-note", "label")
META_NAMES = {"description", "twitter:title", "twitter:description"}
META_PROPERTIES = {"og:title", "og:description", "og:image:alt"}
# Words that are not words: a key, an address, a host or file name, a number.
NONTEXT = re.compile(
    r"[0-9A-F\s]+"
    r"|[\w.+-]+@[\w-]+(?:\.[\w-]+)+"
    r"|(?:https?://|/)\S*"
    r"|[\w-]+(?:\.[\w-]+)+/?"
    r"|[\d\s:.,%+/-]+"
)
VERSION = re.compile(r"\bv?\d+\.\d+\.\d+\b|\b\d{6}\b")
PLACEHOLDER = re.compile(r"<(/?)t(\d+)(/?)>|\{(\d+)\}")


@dataclass
class Node:
    start: int
    end: int


@dataclass
class Text(Node):
    text: str


@dataclass
class Raw(Node):
    text: str


@dataclass
class El(Node):
    tag: str
    open_text: str
    open_start: int
    attrs: list = field(default_factory=list)  # (name, value or None, value_start, value_end) in the tag
    children: list = field(default_factory=list)
    close_text: str = ""
    parent: "El | None" = None
    runs: list = field(default_factory=list)  # (first child index, last child index, unit)

    def attr(self, name: str) -> str | None:
        for key, value, _, _ in self.attrs:
            if key.lower() == name:
                return html.unescape(value) if value is not None else ""
        return None


def parse(source: str, name: str) -> El:
    root = El(0, len(source), "#root", "", 0)
    stack = [root]
    pos = 0
    for m in TOKEN.finditer(source):
        if m.start() != pos:
            raise SystemExit(f"ERROR: {name}: cannot read the markup at offset {pos}")
        pos = m.end()
        text = m.group(0)
        top = stack[-1]
        if text.startswith("<!--") or text.upper().startswith("<!DOCTYPE") or m.group(1):
            top.children.append(Raw(m.start(), m.end(), text))
        elif text.startswith("</"):
            tag = text[2:].strip(" \t\r\n>").lower()
            if tag != top.tag:
                line = source[: m.start()].count("\n") + 1
                raise SystemExit(f"ERROR: {name}:{line}: </{tag}> closes <{top.tag}>")
            top.close_text = text
            top.end = m.end()
            stack.pop()
        elif text.startswith("<"):
            tag = re.match(r"<([\w:-]+)", text).group(1).lower()
            attrs = []
            head = len(tag) + 1
            for a in ATTR.finditer(text, head):
                if a.group(1) in ("/", ">"):
                    continue
                for g in (2, 3, 4):
                    if a.group(g) is not None:
                        attrs.append((a.group(1), a.group(g), a.start(g), a.end(g)))
                        break
                else:
                    attrs.append((a.group(1), None, -1, -1))
            el = El(m.start(), m.end(), tag, text, m.start(), attrs, parent=top)
            top.children.append(el)
            if tag not in VOID and not text.endswith("/>"):
                stack.append(el)
        else:
            top.children.append(Text(m.start(), m.end(), text))
    if pos != len(source) or len(stack) != 1:
        raise SystemExit(f"ERROR: {name}: unclosed <{stack[-1].tag}>")
    return root


def text_of(node) -> str:
    if isinstance(node, Text):
        return html.unescape(node.text)
    if isinstance(node, El):
        return "".join(text_of(c) for c in node.children)
    return ""


def has_letters(text: str) -> bool:
    return any(unicodedata.category(ch).startswith("L") for ch in text)


def words(text: str) -> bool:
    """Is this text something to translate?"""
    text = text.strip()
    return bool(text) and has_letters(text) and not NONTEXT.fullmatch(text)


def foreign(el: El) -> bool:
    lang = el.attr("lang")
    return lang is not None and lang.lower() != "en"


def inline_only(node) -> bool:
    if isinstance(node, Text):
        return True
    if isinstance(node, El):
        return node.tag in INLINE and all(inline_only(c) for c in node.children)
    return False


def atomic(el: El) -> bool:
    if el.tag in ATOMIC or el.attr("translate") == "no" or foreign(el):
        return True
    return not words(text_of(el))


def normalise(text: str) -> tuple[str, list[str]]:
    """Whitespace collapsed (a no-break space kept), version and build numbers made {n}."""
    text = re.sub(r"[ \t\r\n]+", " ", text).strip()
    values: list[str] = []

    def number(m: re.Match) -> str:
        values.append(m.group(0))
        return "{" + str(len(values) - 1) + "}"

    parts = re.split(r"(</?t\d+/?>)", text)
    return "".join(p if p.startswith("<t") or p.startswith("</t") else VERSION.sub(number, p) for p in parts), values


@dataclass
class Unit:
    key: str
    values: list[str]
    tags: dict  # n -> El
    where: str


@dataclass
class AttrUnit:
    key: str
    values: list[str]
    where: str


class Page:
    """One English page read into its tree, with every piece of text to translate found."""

    def __init__(self, rel: str, source: str):
        self.rel = rel
        self.source = source
        self.tree = parse(source, rel)
        self.units: list[Unit] = []
        self.attr_units: dict[tuple[int, str], AttrUnit] = {}
        self.walk(self.tree)

    def where(self, el: El) -> str:
        names = []
        node = el
        while node is not None and node.tag != "#root":
            ident = node.attr("id")
            cls = (node.attr("class") or "").split()
            names.append(node.tag + (f"#{ident}" if ident else (f".{cls[0]}" if cls else "")))
            if ident:
                break
            node = node.parent
        return f"{self.rel}: {' > '.join(reversed(names))}"

    def walk(self, el: El) -> None:
        # The language picker is written by this script in each language, not translated.
        if el.tag in SKIP or el.attr("translate") == "no" or foreign(el) or el.attr("data-lang-pick") is not None:
            return
        self.attributes(el)
        children = el.children
        i = 0
        while i < len(children):
            child = children[i]
            if inline_only(child):
                j = i
                while j + 1 < len(children) and inline_only(children[j + 1]):
                    j += 1
                self.run(el, i, j)
                for k in range(i, j + 1):
                    if isinstance(children[k], El):
                        self.inline_attributes(children[k])
                i = j + 1
                continue
            if isinstance(child, El):
                self.walk(child)
            i += 1

    def inline_attributes(self, el: El) -> None:
        if el.attr("translate") == "no" or foreign(el):
            return
        self.attributes(el)
        for c in el.children:
            if isinstance(c, El):
                self.inline_attributes(c)

    def attributes(self, el: El) -> None:
        names = list(TRANSLATED_ATTRS)
        if el.tag == "meta" and ((el.attr("name") or "") in META_NAMES or (el.attr("property") or "") in META_PROPERTIES):
            names.append("content")
        for name in names:
            value = el.attr(name)
            if value is None or not words(value):
                continue
            key, values = normalise(value)
            self.attr_units[(el.open_start, name)] = AttrUnit(key, values, self.where(el) + f" @{name}")

    def run(self, owner: El, first: int, last: int) -> None:
        nodes = owner.children
        while first <= last and isinstance(nodes[first], Text) and not nodes[first].text.strip():
            first += 1
        while last >= first and isinstance(nodes[last], Text) and not nodes[last].text.strip():
            last -= 1
        if first > last:
            return
        if first == last and isinstance(nodes[first], El):
            only = nodes[first]
            if atomic(only):
                return
            self.run(only, 0, len(only.children) - 1)
            return
        # Elements side by side with nothing but spaces between them (the links of a menu, the buttons
        # of a row) are separate pieces of text, not one sentence.
        if all(isinstance(n, El) or not n.text.strip() for n in nodes[first:last + 1]):
            for k in range(first, last + 1):
                if isinstance(nodes[k], El):
                    self.run(owner, k, k)
            return
        tags: dict[int, El] = {}

        def emit(node) -> str:
            if isinstance(node, Text):
                return html.unescape(node.text).replace("<", "‹").replace(">", "›")
            n = len(tags) + 1
            tags[n] = node
            if atomic(node):
                return f"<t{n}/>"
            return f"<t{n}>" + "".join(emit(c) for c in node.children) + f"</t{n}>"

        raw = "".join(emit(n) for n in nodes[first:last + 1])
        key, values = normalise(raw)
        if not words(PLACEHOLDER.sub("", key)):
            return
        unit = Unit(key, values, tags, self.where(owner))
        owner.runs.append((first, last, unit))
        self.units.append(unit)


# ---- writing a page in a language -------------------------------------------------------------------

def escape_text(text: str) -> str:
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace(" ", "&nbsp;")


def escape_attr(text: str) -> str:
    return escape_text(text).replace('"', "&quot;")


def check_translation(key: str, text: str, atoms: set[int], pairs: set[int], count: int) -> str | None:
    """Why a translation cannot stand for its key, or None."""
    if not isinstance(text, str) or not text.strip():
        return "empty"
    if FORBIDDEN.search(text):
        return "a long dash or a one-character ellipsis"
    seen: list[tuple[str, int]] = []
    stack: list[int] = []
    for m in PLACEHOLDER.finditer(text):
        if m.group(4) is not None:
            seen.append(("v", int(m.group(4))))
            continue
        n = int(m.group(2))
        if m.group(3):
            seen.append(("a", n))
        elif m.group(1):
            if not stack or stack[-1] != n:
                return f"</t{n}> does not close the open placeholder"
            stack.pop()
        else:
            stack.append(n)
            seen.append(("p", n))
    if stack:
        return f"<t{stack[-1]}> is not closed"
    want = sorted([("a", n) for n in atoms] + [("p", n) for n in pairs] + [("v", n) for n in range(count)])
    if sorted(seen) != want:
        return f"placeholders {sorted(seen)} instead of {want}"
    return None


def placeholders_of(key: str) -> tuple[set[int], set[int], int]:
    atoms, pairs, values = set(), set(), 0
    for m in PLACEHOLDER.finditer(key):
        if m.group(4) is not None:
            values = max(values, int(m.group(4)) + 1)
        elif m.group(3):
            atoms.add(int(m.group(2)))
        elif not m.group(1):
            pairs.add(int(m.group(2)))
    return atoms, pairs, values


class Catalog:
    def __init__(self, code: str, allow_missing: bool):
        self.code = code
        path = I18N / f"{code}.json"
        self.entries: dict[str, str] = {}
        if path.is_file():
            self.entries = json.loads(path.read_text(encoding="utf-8"))["strings"]
        self.allow_missing = allow_missing
        self.missing: list[str] = []
        self.broken: list[str] = []
        self.used: set[str] = set()

    def get(self, key: str, where: str) -> str:
        self.used.add(key)
        text = self.entries.get(key)
        if text is None:
            self.missing.append(f"{where}: {key[:90]}")
            return EXTRA.get(key, key)
        reference = EXTRA.get(key, key)
        atoms, pairs, values = placeholders_of(reference)
        why = check_translation(reference, text, atoms, pairs, values)
        named = sorted(re.findall(r"\{[a-z]+\}", reference))
        if not why and sorted(re.findall(r"\{[a-z]+\}", text)) != named:
            why = f"the placeholders {named} must each be there once"
        if not why:
            why = letter_wrong(self.code, text)
        if why:
            self.broken.append(f"{where}: {why}: {key[:70]}")
            return key
        return text


def fill(text: str, values: list[str]) -> str:
    return re.sub(r"\{(\d+)\}", lambda m: values[int(m.group(1))], text)


class Writer:
    def __init__(self, page: Page, lang: dict, catalog: Catalog, group: str):
        self.page = page
        self.lang = lang
        self.code = lang["code"]
        self.catalog = catalog
        self.group = group

    def href(self, value: str) -> str:
        """An address of the site in this language."""
        if value.startswith("#"):
            return value
        path, hash_ = (value.split("#", 1) + [""])[:2]
        tail = f"#{hash_}" if "#" in value else ""
        if path == "/":
            return f"/{self.code}/{tail}"
        if path in ("/changelog", "/changelog.html"):
            return f"/{self.code}/changelog.html{tail}"
        if path == "/privacy.html":
            return f"/{self.code}/privacy.html{tail}"
        if path == "/downloads/":
            return f"/{self.code}/downloads/{tail}"
        return value

    def open_tag(self, el: El) -> str:
        edits: dict[str, str] = {}
        for name, value, _, _ in el.attrs:
            unit = self.page.attr_units.get((el.open_start, name))
            if unit is not None:
                edits[name] = escape_attr(fill(self.catalog.get(unit.key, unit.where), unit.values))
        if el.tag == "a" and el.attr("href") is not None:
            edits["href"] = escape_attr(self.href(el.attr("href")))
        if el.tag == "html":
            edits["lang"] = self.lang["hreflang"]
        if el.tag == "source" and "/assets/shots/" in (el.attr("srcset") or ""):
            edits["srcset"] = escape_attr(shots_of(el.attr("srcset"), self.code))
        if el.tag == "link" and el.attr("rel") == "canonical" and url_of(self.group, self.code):
            edits["href"] = SITE + url_of(self.group, self.code)
        if el.tag == "meta" and el.attr("property") == "og:url" and url_of(self.group, self.code):
            edits["content"] = SITE + url_of(self.group, self.code)
        if el.tag == "meta" and el.attr("property") == "og:locale":
            edits["content"] = self.lang["locale"]
        if el.tag == "meta" and el.attr("property") == "og:locale:alternate":
            edits["content"] = "en_US"
        text = el.open_text
        for name, value, vs, ve in sorted(el.attrs, key=lambda a: -a[2]):
            if name in edits and value is not None:
                text = text[:vs] + edits.pop(name) + text[ve:]
        if el.tag == "html" and self.lang["dir"] == "rtl":
            text = text[:-1] + ' dir="rtl">'
        return text

    def node(self, node) -> str:
        if isinstance(node, (Text, Raw)):
            return node.text
        return self.element(node)

    def element(self, el: El) -> str:
        if el.tag != "#root" and el.tag != "a" and foreign(el):
            return ""
        out = [self.open_tag(el)] if el.tag != "#root" else []
        runs = {first: (last, unit) for first, last, unit in el.runs}
        i = 0
        while i < len(el.children):
            if i in runs:
                last, unit = runs[i]
                original = self.page.source[el.children[i].start:el.children[last].end]
                lead = original[: len(original) - len(original.lstrip())]
                trail = original[len(original.rstrip()):]
                out.append(lead + self.unit(unit) + trail)
                i = last + 1
                continue
            out.append(self.node(el.children[i]))
            i += 1
        out.append(el.close_text)
        return "".join(out)

    def unit(self, unit: Unit) -> str:
        text = self.catalog.get(unit.key, unit.where)
        out = []
        pos = 0
        for m in PLACEHOLDER.finditer(text):
            out.append(escape_text(text[pos:m.start()].replace("‹", "<").replace("›", ">")))
            pos = m.end()
            if m.group(4) is not None:
                out.append(escape_text(unit.values[int(m.group(4))]))
                continue
            el = unit.tags[int(m.group(2))]
            if m.group(3):
                out.append(self.element(el))
            elif m.group(1):
                out.append(el.close_text)
            else:
                out.append(self.open_tag(el))
        out.append(escape_text(text[pos:].replace("‹", "<").replace("›", ">")))
        return "".join(out)


# ---- the regions every page shares --------------------------------------------------------------------

# The language of a browser tag: the first of the site's languages whose code or one of whose "tags" begins
# it, and none of whose "not_tags" (docs/APP-LANGUAGES.md, 2.1; web/assets/link.js pickLanguage, the same).
REDIRECT = (
    "(function(){try{var c=%s,x=%s,y=%s,p={'/':'','/index.html':'','/changelog':'changelog.html','/changelog.html':"
    "'changelog.html','/privacy.html':'privacy.html','/downloads/':'downloads/'},l=location,k=l.pathname,n=navigator,"
    "g=function(t,q){return t===q||t.indexOf(q+'-')===0},"
    "f=function(t,o){var z=y[o]||[],m=[o].concat(x[o]||[]),u;for(u=0;u<z.length;u++)if(g(t,z[u]))return false;"
    "for(u=0;u<m.length;u++)if(g(t,m[u]))return true;return false};"
    "if(!Object.prototype.hasOwnProperty.call(p,k)||/bot|crawl|spider|slurp|lighthouse|inspectiontool/i"
    ".test(n.userAgent))return;var w=localStorage.getItem('kq-lang');if(!w){var a=n.languages&&n.languages"
    ".length?n.languages:[n.language||''];for(var i=0;i<a.length&&!w;i++){var t=String(a[i]).toLowerCase()"
    ".replace(/_/g,'-');if(g(t,'zh')&&/-(tw|hk|mo|hant)\\b/.test(t))continue;if(g(t,'en')){w='en';break;}"
    "for(var j=0;j<c.length;j++)if(f(t,c[j])){w=c[j];break;}}}"
    "if(w&&w!=='en'&&c.indexOf(w)>=0)l.replace('/'+w+'/'+p[k]+l.hash);}catch(e){}})();"
)


def tags_of(field: str) -> dict:
    """languages.json "tags" or "not_tags" of the languages that have them, lowercase with "-"."""
    return {lang["code"]: [tag.lower().replace("_", "-") for tag in lang[field]] for lang in LANGS if lang.get(field)}


def js_literal(value) -> str:
    """A JSON value as the inline script writes it: single quotes, no spaces (the codes and tags hold neither)."""
    return json.dumps(value, separators=(",", ":")).replace('"', "'")


def head_region(group: str, code: str, indent: str, *extra: str) -> str:
    lines = [HEAD_BEGIN]
    if group in INDEXED:
        for lang in LANGS:
            lines.append(f'<link rel="alternate" hreflang="{lang["hreflang"]}" href="{SITE}{url_of(group, lang["code"])}">')
        lines.append(f'<link rel="alternate" hreflang="x-default" href="{SITE}{url_of(group, "en")}">')
    if code == "en" and group in INDEXED:
        # Where to send a visitor who did not choose English: the URL says nothing of a language
        # here, so the saved choice decides, then the browser's languages (section "Languages" of
        # docs, tools/site-i18n/languages.json). Never for crawlers and audits.
        others = [lang["code"] for lang in LANGS if lang["code"] != "en"]
        lines.append("<script>" + REDIRECT % (js_literal(others), js_literal(tags_of("tags")),
                                              js_literal(tags_of("not_tags"))) + "</script>")
    lines += [line for line in extra if line]
    lines.append(HEAD_END)
    return ("\n" + indent).join(lines)


# KHANDAQ (SEO, 19.12.2026): structured data in every language. The English home page holds the site's
# Organization and WebSite (web/index.html); the home page of every other language gets the same two nodes (one @id
# each), and every home page a WebPage whose dateModified is the day its content last changed (page_date). The
# changelog of every language is an Article from the day of the first release to the day of the newest one.
RELEASES = ROOT / "changelog" / "releases"
ORGANIZATION = f"{SITE}/#organization"
WEBSITE = f"{SITE}/#website"
# The day each home page last changed, by the hash of its content (tools/site-i18n/page-dates.json): a build
# that changes a page's content gives it the day of that build, one that does not keeps the day it has. The asset
# stamps (?v=) are not content. A page changed without a build is stale for --check, its date with it.
PAGE_DATES = I18N / "page-dates.json"
DATE_SLOT = "@khandaq-date-modified@"
TODAY = datetime.now(timezone.utc).date().isoformat()


def json_ld(data: dict) -> str:
    """A JSON-LD data block: never executed, so outside the CSP's hashes (generate-security-headers.py)."""
    text = json.dumps(data, ensure_ascii=False, separators=(",", ":")).replace("</", "<\\/")
    return f'<script type="application/ld+json">{text}</script>'


def english_nodes() -> dict[str, dict]:
    """The nodes of the English home page's structured data, by @type."""
    page = (WEB / TEMPLATES["home"]).read_text(encoding="utf-8")
    nodes = {}
    for block in re.findall(r'<script type="application/ld\+json">(.*?)</script>', page, re.S):
        data = json.loads(block)
        nodes.update({node.get("@type"): node for node in data.get("@graph", [data])})
    for kind in ("Organization", "WebSite"):
        if kind not in nodes:
            raise SystemExit(f"ERROR: the structured data of web/index.html has no {kind}")
    return nodes


def release_days() -> list[str]:
    """The days of the releases of changelog/releases, oldest first."""
    days = sorted(json.loads(path.read_text(encoding="utf-8"))["date"] for path in RELEASES.glob("*.json"))
    if not days:
        raise SystemExit("ERROR: no release in changelog/releases")
    return days


def page_title(page: str) -> str:
    title = re.search(r"<title>(.*?)</title>", page, re.S)
    return reader_words(title.group(1)) if title else "Khandaq Messenger"


def changelog_ld(code: str, page: str) -> str:
    """The changelog of a language as an Article: published the day of the first release, modified the day of the
    newest. After a release the pages are written again, or --check finds them stale."""
    url = SITE + url_of("changelog", code)
    days = release_days()
    return json_ld({"@context": "https://schema.org", "@type": "Article", "@id": f"{url}#article",
                    "headline": page_title(page), "inLanguage": BY_CODE[code]["hreflang"], "mainEntityOfPage": url,
                    "publisher": {"@id": ORGANIZATION}, "datePublished": days[0], "dateModified": days[-1]})


def home_ld(code: str, page: str) -> str:
    """A home page: the Organization and WebSite of the English one (only there written by hand), and a WebPage whose
    dateModified page_date fills in."""
    url = SITE + url_of("home", code)
    webpage = {"@type": "WebPage", "@id": f"{url}#webpage", "url": url, "name": page_title(page),
               "inLanguage": BY_CODE[code]["hreflang"], "dateModified": DATE_SLOT, "isPartOf": {"@id": WEBSITE},
               "publisher": {"@id": ORGANIZATION}}
    if code == "en":
        return json_ld({"@context": "https://schema.org", **webpage})
    nodes = english_nodes()
    return json_ld({"@context": "https://schema.org", "@graph": [nodes["Organization"], nodes["WebSite"], webpage]})


def page_date(rel: str, page: str, known: dict, seen: dict) -> str:
    """The day the content of a page last changed (PAGE_DATES), recorded in seen."""
    content = re.sub(r"\?v=[0-9a-f]+", "?v=", page.replace("\r\n", "\n"))
    digest = hashlib.sha256(content.encode("utf-8")).hexdigest()
    before = known.get(rel, {})
    day = before["date"] if before.get("sha256") == digest else TODAY
    seen[rel] = {"sha256": digest, "date": day}
    return day


def structured_data(group: str, code: str, page: str) -> str:
    """The structured data the head region carries for a page: "" where the page has none of its own."""
    if group == "home":
        return home_ld(code, page)
    if group == "changelog":
        return changelog_ld(code, page)
    return ""


GLOBE = ('<svg class="lang-globe" viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="8.5"/>'
         '<path d="M3.5 12h17M12 3.5c2.3 2.4 3.4 5.2 3.4 8.5s-1.1 6.1-3.4 8.5c-2.3-2.4-3.4-5.2-3.4-8.5s1.1-6.1 3.4-8.5z"/></svg>')


FLAGS = WEB / "assets" / "flags"
FLAG_WIDTH = 24
FLAGS_CSS_BEGIN = "/* KHANDAQ-FLAGS-BEGIN: written by scripts/build-site-languages.py, do not edit */"
FLAGS_CSS_END = "/* KHANDAQ-FLAGS-END */"
# Regional indicator letters: what an emoji flag is made of, and what Windows draws as two letters.
EMOJI_FLAG = re.compile("[\U0001F1E6-\U0001F1FF]")


# The mark of a language without a flag (languages.json "flag": null): a globe in the box of a flag, drawn
# in the ink of the text, so the list keeps its column and names no country (docs/APP-LANGUAGES.md, 1).
NO_FLAG = ('<svg class="lang-flag lang-flag-none" viewBox="0 0 24 16" width="24" height="16" aria-hidden="true">'
           '<circle cx="12" cy="8" r="5.5"/><path d="M6.5 8h11M12 2.5c1.5 1.6 2.3 3.4 2.3 5.5s-.8 3.9-2.3 5.5'
           'c-1.5-1.6-2.3-3.4-2.3-5.5s.8-3.9 2.3-5.5z"/></svg>')


def flag_size(country: str) -> tuple[int, int]:
    """The width and height of a flag's file in web/assets/flags."""
    path = FLAGS / f"{country}.png"
    data = path.read_bytes() if path.is_file() else b""
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise SystemExit(f"ERROR: no flag image web/assets/flags/{country}.png")
    width, height = struct.unpack(">II", data[16:24])
    return width, height


def flag_mark(country: str | None) -> str:
    """A flag of the picker (web/assets/flags, MIT; Windows has no flag emoji): a box that style.css paints with
    the flag (flags_css), hidden from a screen reader, which reads the language's name beside it once. Not an
    <img>: it says nothing the name does not, and an image with an empty alt was the audits' "alt text missing"
    on every page (19.12.2026). A language with no flag gets the neutral mark."""
    if country is None:
        return NO_FLAG
    flag_size(country)
    return f'<span class="lang-flag lang-flag--{country}" aria-hidden="true"></span>'


def flags_css(indent: str) -> str:
    """The region of style.css that paints each flag of languages.json on its box, 24 px wide in the proportions
    of its file, as the images were drawn: nothing in the list moves."""
    lines = [FLAGS_CSS_BEGIN]
    for country in sorted({lang["flag"] for lang in LANGS if lang["flag"]}):
        width, height = flag_size(country)
        # As every url() of style.css: relative to /style.css, which is what check-site-csp-assets.py reads.
        lines += ["", f".lang-flag--{country} {{", f'  background-image: url("assets/flags/{country}.png");',
                  f"  aspect-ratio: {width} / {height};", "}"]
    lines += ["", FLAGS_CSS_END]
    return ("\n" + indent).join(lines)


# KHANDAQ (SEO, 19.12.2026): external addresses that answer with a redirect (3xx), which the audits count against a
# page, and the address each moved to (the SEO session checked those: 200 for crawlers and browsers). No page of web/
# and not llms.txt may link the first; the check needs no network, only this list.
REDIRECTING_LINKS = {
    "https://apps.apple.com/app/id6778094710": "https://apps.apple.com/us/app/khandaq-secure-messenger/id6778094710",
    # vk.ru answers phones and mobile crawlers with a 302 to m.vk.ru; m.vk.com answers every client.
    "https://vk.com/khandaq_messenger": "https://m.vk.com/khandaq_messenger",
    "https://vk.ru/khandaq_messenger": "https://m.vk.com/khandaq_messenger",
    "https://github.com/ummalife/khandaq/releases/latest": "https://github.com/ummalife/khandaq/releases",
    "https://github.com/ummalife/khandaq/security/advisories/new": "https://github.com/ummalife/khandaq/security/policy",
}


def redirect_problems(pages: dict[Path, str]) -> list[str]:
    """A problem for each page that links an address of REDIRECTING_LINKS (the whole address, not a longer one)."""
    problems = []
    for path, text in pages.items():
        rel = path.relative_to(WEB).as_posix()
        for old, new in REDIRECTING_LINKS.items():
            if re.search(re.escape(old) + r"(?=[\"')\s<]|$)", text):
                problems.append(f"{page_code(rel)}: {rel} links {old}, which redirects; link {new}")
    return problems


IMG = re.compile(r"<img\b[^>]*>")


def image_problems(pages: dict[Path, str]) -> list[str]:
    """A problem for each <img> of a page whose alt has no words: an image either says what it shows, in the
    page's language, or is a picture with nothing to say and belongs to CSS (the flags, 19.12.2026)."""
    problems = []
    for path, text in pages.items():
        rel = path.relative_to(WEB).as_posix()
        for tag in IMG.findall(text):
            alt = re.search(r'\salt="([^"]*)"', tag)
            if not alt or not html.unescape(alt.group(1)).strip():
                problems.append(f"{page_code(rel)}: an <img> without words in its alt on {rel}: {tag[:90]}")
    return problems


def pick_region(group: str, code: str, indent: str, words_of, buttons: bool = False) -> str:
    """The language picker: a summary with the current language and a panel with a search field and
    every language as "English name (native name)". It works without a script (details), the search
    needs one. On the invitation page the items are buttons: the page has no address per language.
    The summary holds the language's native name and its code: a phone shows the code (style.css)."""
    current = BY_CODE[code]
    label = words_of("@pick.label")
    lines = [PICK_BEGIN,
             f'<details class="lang-pick" data-lang-pick{" hidden" if buttons else ""}>',
             f'  <summary class="nav-lang" aria-label="{escape_attr(label)}: {escape_attr(current["native"])}">'
             f'{GLOBE}<span lang="{current["hreflang"]}" data-lang-current>{escape_text(current["native"])}</span>'
             f'<span class="nav-lang-code" translate="no" data-lang-code>{escape_text(current["code"].upper())}</span></summary>',
             f'  <div class="lang-panel">',
             f'    <input class="lang-search" type="search" placeholder="Поиск / Search / بحث" '
             f'aria-label="{escape_attr(words_of("@pick.search"))}" autocomplete="off" spellcheck="false" data-lang-search hidden>',
             f'    <ul class="lang-grid" data-lang-list>']
    for lang in LANGS:
        names = " ".join(sorted({lang["english"].lower(), lang["native"].lower(), lang["code"]}))
        mark = ' aria-current="true"' if lang["code"] == code else ""
        english = "" if lang["english"] == lang["native"] else (
            f' <span class="lang-native">(<bdi lang="{lang["hreflang"]}">{escape_text(lang["native"])}</bdi>)</span>')
        inner = (flag_mark(lang["flag"]) +
                 f'<span class="lang-name"><span lang="en">{escape_text(lang["english"])}</span>{english}</span>')
        if buttons:
            lines.append(f'      <li><button type="button" data-lang="{lang["code"]}" data-names="{escape_attr(names)}"{mark}>{inner}</button></li>')
        else:
            lines.append(f'      <li><a href="{picker_target(group, lang["code"])}" hreflang="{lang["hreflang"]}" '
                         f'data-lang="{lang["code"]}" data-names="{escape_attr(names)}"{mark}>{inner}</a></li>')
    lines += ['    </ul>',
              f'    <p class="lang-none small" data-lang-none hidden>{escape_text(words_of("@pick.none"))}</p>',
              '  </div>',
              '</details>',
              PICK_END]
    return ("\n" + indent).join(lines)


def replace_region(text: str, begin: str, end: str, make, name: str) -> str:
    start = text.find(begin)
    stop = text.find(end)
    if start == -1 or stop == -1 or stop < start:
        raise SystemExit(f"ERROR: {name}: the region {begin[:30]} is missing")
    line_start = text.rfind("\n", 0, start) + 1
    indent = text[line_start:start]
    return text[:start] + make(indent) + text[stop + len(end):]


# ---- the scripts' words ---------------------------------------------------------------------------------

def node_json(expression: str) -> dict:
    done = subprocess.run(["node", "-e", f"process.stdout.write(JSON.stringify({expression}))"],
                          capture_output=True, text=True, cwd=ROOT)
    if done.returncode != 0:
        raise SystemExit(f"ERROR: node could not read the English of the scripts: {done.stderr.strip()}")
    return json.loads(done.stdout)


def object_literal(path: Path, start: str) -> str:
    """The text of the object literal that begins at `start` in a script."""
    source = path.read_text(encoding="utf-8")
    at = source.index(start) + len(start) - 1
    depth = 0
    quote = None
    i = at
    while i < len(source):
        ch = source[i]
        if quote:
            if ch == "\\":
                i += 2
                continue
            if ch == quote:
                quote = None
        elif ch in "'\"":
            quote = ch
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return source[at:i + 1]
        i += 1
    raise SystemExit(f"ERROR: {path}: no end to {start}")


def script_english() -> dict:
    """The English the scripts carry: link.js's page words, site.js's changelog words that are plain
    strings, visit-stats.js's notice."""
    link = node_json(f"require({json.dumps(str(WEB / 'assets' / 'link.js'))}).text.en")
    known = node_json(f"(m => [m.languages, m.rightToLeft, m.languageTags, m.systemTags, m.notSystemTags])"
                      f"(require({json.dumps(str(WEB / 'assets' / 'link.js'))}))")
    if known != [[lang["code"] for lang in LANGS], [lang["code"] for lang in LANGS if lang["dir"] == "rtl"],
                 {lang["code"]: lang["hreflang"] for lang in LANGS if lang["hreflang"] != lang["code"]},
                 tags_of("tags"), tags_of("not_tags")]:
        raise SystemExit("ERROR: web/assets/link.js lists other languages than tools/site-i18n/languages.json "
                         "(LANGUAGES, RIGHT_TO_LEFT, LANGUAGE_TAGS, SYSTEM_TAGS, NOT_SYSTEM_TAGS): change both together")
    site = node_json("(" + object_literal(WEB / "assets" / "site.js", "var TEXT = {") + ").en")
    stats = node_json("(" + object_literal(WEB / "assets" / "visit-stats.js", "var TEXT = {") + ").en")
    return {"link": link, "site": site, "stats": stats}


LINK_KEYS = ("titleUser", "titleGroup", "titleUpdate", "titleDamaged", "titleChecking", "titleOpening",
             "labelUser", "labelGroup", "leadUser", "leadGroup", "leadUpdate", "leadDamaged", "leadChecking",
             "leadOpening", "leadUnchecked", "openApp", "openInstalled", "copied", "copiedInstall",
             "copyFailed", "inApp", "inAppNoButton", "someApp", "titleAppearance", "leadAppearance")
# The steps of the invitation page: lists of lines (a link of an appearance has its own, 10.12.2026).
LINK_STEPS = ("stepsPhone", "stepsCopy", "stepsAppearancePhone", "stepsAppearanceCopy")
# Words of the invitation page whose English is also elsewhere with another sense ("Contact" is a heading
# of the privacy policy too) have keys of their own.
LINK_OWN_KEYS = {"labelUser": "@link.contact", "labelGroup": "@link.group"}
SITE_PLAIN = ("filterGroup", "commits", "nothing", "failed", "fallback")
STATS_KEYS = ("label", "before", "link", "after", "brief", "briefLink", "accept", "decline")
LEVELS = ("critical", "important", "medium", "low")
PLATFORM_WORDS = ("desktop", "web", "network", "infra")


def script_units(english: dict) -> list[tuple[str, str]]:
    """(key, where) of every script string a generated language needs."""
    out = []
    for key in LINK_KEYS:
        out.append((LINK_OWN_KEYS.get(key, english["link"][key].strip()), f"link.js: {key}"))
    for key in LINK_STEPS:
        for i, line in enumerate(english["link"][key]):
            out.append((line, f"link.js: {key}[{i}]"))
    for key in SITE_PLAIN:
        out.append((english["site"][key], f"site.js: {key}"))
    for level in LEVELS:
        out.append((english["site"]["level"][level], f"site.js: level.{level}"))
        out.append((english["site"]["filter"][level], f"site.js: filter.{level}"))
        out.append((english["site"]["partLevel"][level], f"site.js: partLevel.{level}"))
    out.append((english["site"]["filter"]["all"], "site.js: filter.all"))
    for name in PLATFORM_WORDS:
        out.append((english["site"]["platform"][name], f"site.js: platform.{name}"))
    for key in STATS_KEYS:
        if english["stats"][key].strip():
            out.append((english["stats"][key].strip(), f"visit-stats.js: {key}"))
    for key in EXTRA:
        out.append((key, "extra"))
    return out


EXTRA = json.loads((I18N / "extra-en.json").read_text(encoding="utf-8"))["strings"]
NOTES = json.loads((I18N / "extra-en.json").read_text(encoding="utf-8")).get("notes", {})


def words_in(catalog: Catalog | None, key: str, where: str = "extra") -> str:
    if catalog is None:  # English
        return EXTRA.get(key, key)
    return catalog.get(key, where)


def page_text(english: dict, catalog: Catalog, code: str) -> dict:
    """What site.js and visit-stats.js read from a generated page (id="kq-text")."""
    g = lambda key, where="script": catalog.get(key, where)  # noqa: E731
    site = english["site"]
    stats = english["stats"]
    return {
        "changelog": {
            "page": url_of("changelog", code),
            "level": {lv: g(site["level"][lv]) for lv in LEVELS},
            "filter": {**{lv: g(site["filter"][lv]) for lv in LEVELS}, "all": g(site["filter"]["all"])},
            "partLevel": {lv: g(site["partLevel"][lv]) for lv in LEVELS},
            "platform": {name: g(site["platform"][name]) for name in PLATFORM_WORDS},
            **{key: g(site[key]) for key in SITE_PLAIN},
            "count": g("@cl.count"), "countParts": g("@cl.countParts"), "part": g("@cl.part"),
            "sep": g("@cl.sep"), "shown": g("@cl.shown"), "generated": g("@cl.generated"),
        },
        "stats": {
            **{key: spaced(stats[key], g, code) for key in STATS_KEYS},
            "href": url_of("privacy", code) + "#website",
        },
    }


# Languages that put no space between words, so none between the fragments a script joins either.
NO_SPACES = {"zh", "ja"}


def spaced(english: str, translate, code: str = "") -> str:
    """A fragment of a sentence the script joins: translated without the spaces at its ends, which it keeps
    (but in a language written without spaces)."""
    core = english.strip()
    if not core:
        return english
    if code in NO_SPACES:
        return translate(core)
    return english[: len(english) - len(english.lstrip())] + translate(core) + english[len(english.rstrip()):]


def link_words(english: dict, catalog: Catalog, link_page: Page, code: str) -> dict:
    """web/<code>/link.json: the invitation page's words, the script's and the page's."""
    text = {key: spaced(english["link"][key], lambda k, key=key: catalog.get(LINK_OWN_KEYS.get(key, k), f"link.js: {key}"))
            for key in LINK_KEYS}
    for key in LINK_STEPS:
        text[key] = [catalog.get(line, f"link.js: {key}") for line in english["link"][key]]
    text["pickLabel"] = catalog.get("@pick.label", "link.js: pickLabel")
    page = {}
    for value, (key, values, where) in link_page_strings(link_page).items():
        page[value] = fill(catalog.get(key, where), values)
    lang = BY_CODE[code]
    return {"lang": lang["hreflang"], "dir": lang["dir"], "text": text, "page": page,
            "verify": url_of("home", code) + "#verify"}


def link_page_strings(link_page: Page) -> dict:
    """Every English string the invitation page swaps by its data-en, data-cta-en or data-en-label."""
    found = {}

    def walk(el: El):
        for name in ("data-en", "data-cta-en", "data-en-label"):
            value = el.attr(name)
            if value is not None and words(value):
                key, values = normalise(value)
                found[value] = (key, values, f"{LINK_PAGE}: {name}")
        for c in el.children:
            if isinstance(c, El):
                walk(c)

    walk(link_page.tree)
    return found


# ---- the sitemap ---------------------------------------------------------------------------------------

def sitemap() -> str:
    out = ['<?xml version="1.0" encoding="UTF-8"?>',
           '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">']
    settings = {"home": ("weekly", "1.0", "0.9"), "changelog": ("weekly", "0.8", "0.7"), "privacy": ("monthly", "0.8", "0.7"),
                "downloads": ("weekly", "0.6", "0.5")}
    for group in INDEXED:
        freq, first, other = settings[group]
        for lang in LANGS:
            out.append("  <url>")
            out.append(f"    <loc>{SITE}{url_of(group, lang['code'])}</loc>")
            for alt in LANGS:
                out.append(f'    <xhtml:link rel="alternate" hreflang="{alt["hreflang"]}" href="{SITE}{url_of(group, alt["code"])}"/>')
            out.append(f'    <xhtml:link rel="alternate" hreflang="x-default" href="{SITE}{url_of(group, "en")}"/>')
            out.append(f"    <changefreq>{freq}</changefreq>")
            out.append(f"    <priority>{first if lang['code'] == 'en' else other}</priority>")
            out.append("  </url>")
    out.append("</urlset>")
    return "\n".join(out) + "\n"


# ---- everything -------------------------------------------------------------------------------------------

def build(allow_missing: bool, only: str | None = None) -> tuple[dict[Path, str], list[str], list[dict]]:
    """Every file this script writes, the problems found, and the English to translate."""
    files: dict[Path, str] = {}
    problems: list[str] = []
    pages = {group: Page(rel, (WEB / rel).read_text(encoding="utf-8")) for group, rel in TEMPLATES.items()}
    link_page = Page(LINK_PAGE, (WEB / LINK_PAGE).read_text(encoding="utf-8"))
    english = script_english()

    # The English to translate, in the order it appears, with where.
    source: dict[str, dict] = {}
    for group, page in pages.items():
        for unit in page.units:
            source.setdefault(unit.key, {"key": unit.key, "where": []})["where"].append(unit.where)
        for unit in page.attr_units.values():
            source.setdefault(unit.key, {"key": unit.key, "where": []})["where"].append(unit.where)
    for value, (key, _, where) in link_page_strings(link_page).items():
        source.setdefault(key, {"key": key, "where": []})["where"].append(where)
    for key, where in script_units(english):
        entry = source.setdefault(key, {"key": key, "where": []})
        entry["where"].append(where)
        if key.startswith("@"):
            entry["en"] = EXTRA[key]
    for entry in source.values():
        entry["where"] = sorted(set(entry["where"]))[:6]
        if entry["key"] in NOTES:
            entry["note"] = NOTES[entry["key"]]

    # The day each home page last changed (page_date).
    known = json.loads(PAGE_DATES.read_text(encoding="utf-8"))["pages"] if PAGE_DATES.is_file() else {}
    seen: dict[str, dict] = {}

    # Hand-written pages: only their regions.
    ru = Catalog("ru", allow_missing)
    for rel, (group, code) in HAND.items():
        path = WEB / rel
        text = path.read_text(encoding="utf-8")
        catalog = ru if code == "ru" else None
        if group in INDEXED:
            problems += description_problems(code, rel, text)
            ld = structured_data(group, code, text)
            text = replace_region(text, HEAD_BEGIN, HEAD_END, lambda ind, g=group, c=code, x=ld: head_region(g, c, ind, x), rel)
        text = replace_region(text, PICK_BEGIN, PICK_END,
                              lambda ind, g=group, c=code, cat=catalog: pick_region(g, c, ind, lambda k: words_in(cat, k)), rel)
        if DATE_SLOT in text:
            text = text.replace(DATE_SLOT, page_date(rel, text, known, seen))
        files[path] = text
    for path in [WEB / LINK_PAGE, *sorted(p for p in WEB.glob("link-*.html") if LINK_KIND_PAGE.fullmatch(p.name))]:
        files[path] = replace_region(path.read_text(encoding="utf-8"), PICK_BEGIN, PICK_END,
                                     lambda ind: pick_region("home", "ru", ind, lambda k: words_in(ru, k), buttons=True),
                                     path.name)
    for key in ("@pick.label", "@pick.search", "@pick.none"):
        ru.get(key, "picker")

    # The name of each language, on every page in its picker.
    for lang in LANGS:
        why = letter_wrong(lang["code"], lang["native"])
        if why:
            problems.append(f"{lang['code']}: its name in tools/site-i18n/languages.json: {why}")

    # Generated languages.
    MISSING_SHOTS.clear()
    for lang in GENERATED:
        code = lang["code"]
        if only and code != only:
            continue
        catalog = Catalog(code, allow_missing)
        if not catalog.entries:
            problems.append(f"{code}: no catalog tools/site-i18n/{code}.json")
        for group, page in pages.items():
            text = Writer(page, lang, catalog, group).element(page.tree)
            if group in INDEXED:
                data = ""
                if group in ("home", "changelog"):
                    block = json.dumps(page_text(english, catalog, code), ensure_ascii=False, separators=(",", ":"))
                    data = f'<script type="application/json" id="kq-text">{block}</script>'
                elif group == "privacy":
                    block = json.dumps({"stats": page_text(english, catalog, code)["stats"]}, ensure_ascii=False,
                                       separators=(",", ":"))
                    data = f'<script type="application/json" id="kq-text">{block}</script>'
                ld = structured_data(group, code, text)
                text = replace_region(text, HEAD_BEGIN, HEAD_END,
                                      lambda ind, g=group, c=code, d=data, x=ld: head_region(g, c, ind, d, x),
                                      f"{code}/{TEMPLATES[group]}")
            text = replace_region(text, PICK_BEGIN, PICK_END,
                                  lambda ind, g=group, c=code, cat=catalog: pick_region(g, c, ind, lambda k: words_in(cat, k)),
                                  f"{code}/{TEMPLATES[group]}")
            text = re.sub(r"\n[ \t]*<!-- KHANDAQ \(SEO, 2026-11-13\): structured data.*?</script>", "", text, flags=re.S)
            if group == "privacy":
                # As the Russian policy says it: a translation, and the English one applies.
                said = escape_text(catalog.get("@privacy.translation", "extra"))
                said = re.sub(r"&lt;t1&gt;(.*?)&lt;/t1&gt;", r'<a href="/privacy.html" hreflang="en">\1</a>', said)
                text = re.sub(r'(<p class="doc-date">.*?</p>)', lambda m: m.group(1) + f'\n  <p class="small">{said}</p>',
                              text, count=1, flags=re.S)
            if group == "changelog":
                note = escape_text(catalog.get("@cl.note", "extra"))
                text = re.sub(r'(<p class="lead">.*?</p>)', lambda m: m.group(1) + f'\n        <p class="small">{note}</p>',
                              text, count=1, flags=re.S)
            if group in INDEXED:
                problems += description_problems(code, f"{code}/{TEMPLATES[group]}", text)
            if DATE_SLOT in text:
                text = text.replace(DATE_SLOT, page_date(f"{code}/{TEMPLATES[group]}", text, known, seen))
            files[WEB / code / TEMPLATES[group]] = text
        files[WEB / code / "link.json"] = json.dumps(link_words(english, catalog, link_page, code),
                                                     ensure_ascii=False, indent=1) + "\n"
        for key, _ in script_units(english):
            catalog.get(key, "script")
        problems += [f"{code}: missing: {m}" for m in sorted(set(catalog.missing))]
        problems += [f"{code}: broken: {b}" for b in sorted(set(catalog.broken))]
        unused = sorted(set(catalog.entries) - catalog.used)
        problems += [f"{code}: not used (the English changed?): {u[:90]}" for u in unused]
    # nginx serves each generated language's folder with its own 404 page; its list must be this one.
    nginx = (ROOT / "infra" / "nginx" / "khandaq-static-site.locations.conf").read_text(encoding="utf-8")
    alternation = "|".join(lang["code"] for lang in GENERATED)
    for pattern in (f"location ~ ^/(?:{alternation})/404\\.html$ {{", f"location ~ ^/(?<site_lang>{alternation})/ {{"):
        if pattern not in nginx:
            problems.append(f"infra/nginx/khandaq-static-site.locations.conf has no `{pattern}`: "
                            f"the generated languages and nginx's list differ")
    problems += sorted(set(MISSING_SHOTS))
    problems += [f"ru: missing: {m}" for m in sorted(set(ru.missing))]
    problems += [f"ru: broken: {b}" for b in sorted(set(ru.broken))]
    files[WEB / "sitemap.xml"] = sitemap()
    files[PAGE_DATES] = json.dumps({
        "comment": "The day each home page of khandaq.org last changed, by the hash of its content: written by "
                   "scripts/build-site-languages.py (page_date), the dateModified of the page's WebPage. Do not edit.",
        "pages": dict(sorted((seen if not only else {**known, **seen}).items()))}, ensure_ascii=False, indent=1) + "\n"
    # The flags of the picker are painted by style.css (flags_css).
    style = (WEB / "style.css").read_text(encoding="utf-8")
    files[WEB / "style.css"] = replace_region(style, FLAGS_CSS_BEGIN, FLAGS_CSS_END, flags_css, "style.css")
    # Not one emoji flag in any page written here: they are images now.
    for path, text in files.items():
        if path.suffix == ".html" and EMOJI_FLAG.search(text):
            problems.append(f"{path.relative_to(ROOT)}: an emoji flag; the picker shows the images of web/assets/flags")
    problems += shared_name_problems(files)
    problems += title_problems(files)
    # Every page of web/, those written here as they are now: no <img> without words in its alt.
    pages = {path: path.read_text(encoding="utf-8") for path in WEB.rglob("*.html")}
    pages.update({path: text for path, text in files.items() if path.suffix == ".html"})
    problems += image_problems(pages)
    problems += redirect_problems({**pages, WEB / "llms.txt": (WEB / "llms.txt").read_text(encoding="utf-8")})
    if allow_missing:
        problems = [p for p in problems if ": missing: " not in p and "no catalog" not in p]
    return files, problems, list(source.values())


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--source", action="store_true")
    parser.add_argument("--allow-missing", action="store_true")
    parser.add_argument("--lint", metavar="CODE", help="only the problems of one language's catalog")
    args = parser.parse_args()

    if args.lint:
        _, problems, _ = build(False, only=args.lint)
        mine = [p for p in problems if p.startswith(f"{args.lint}: ")]
        for line in mine:
            print(line)
        print(f"{args.lint}: {len(mine)} problem(s)")
        return 1 if mine else 0

    files, problems, source = build(args.allow_missing)
    source_text = json.dumps({"comment": "The English of khandaq.org to translate, written by "
                              "scripts/build-site-languages.py --source. Keys are the English itself; <tN>...</tN>, "
                              "<tN/> and {N} must stay in a translation.", "strings": source},
                             ensure_ascii=False, indent=1) + "\n"
    if args.source:
        (I18N / "source.json").write_text(source_text, encoding="utf-8")
        print(f"wrote tools/site-i18n/source.json: {len(source)} strings, "
              f"{sum(len(e['key']) for e in source)} characters of English")
        return 0
    files[I18N / "source.json"] = source_text

    if problems and not args.allow_missing or (args.check and problems):
        print(f"ERROR: {len(problems)} problem(s) with the translations of khandaq.org:", file=sys.stderr)
        for line in problems[:60]:
            print(f"  {line}", file=sys.stderr)
        if len(problems) > 60:
            print(f"  ... and {len(problems) - 60} more", file=sys.stderr)
        return 1
    stale = [path for path, text in files.items()
             if not path.is_file() or path.read_text(encoding="utf-8") != text]
    if args.check:
        if stale:
            print("ERROR: stale; run python3 scripts/build-site-languages.py:", file=sys.stderr)
            for path in stale[:40]:
                print(f"  {path.relative_to(ROOT)}", file=sys.stderr)
            return 1
        print(f"ok: khandaq.org in {len(LANGS)} languages: {len(files)} files up to date, every translation present")
        return 0
    for path in stale:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(files[path], encoding="utf-8")
    print(f"wrote {len(stale)} of {len(files)} files ({len(GENERATED)} generated languages)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
