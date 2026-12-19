#!/usr/bin/env python3
"""Unit tests for scripts/build-site-languages.py: khandaq.org in 37 languages (task 25; 09.12.2026).

The English pages are the templates of every generated language, so the tests hold the round trip (a
catalog that maps every piece to itself gives back the English page, but for what a language changes:
its lang and direction, its addresses, the picker), the placeholders a translation must keep, and what
a generated page is made of. Offline, standard library and node:

    python3 scripts/test_build_site_languages.py
"""
from __future__ import annotations

import html
import importlib.util
import json
import os
import re
import sys
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
# KQ_BUILDER runs the same tests against another copy of the generator (a mutant).
BUILDER = Path(os.environ.get("KQ_BUILDER", SCRIPTS / "build-site-languages.py"))


def _load():
    spec = importlib.util.spec_from_file_location("build_site_languages", BUILDER)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    sys.modules["build_site_languages"] = module
    spec.loader.exec_module(module)
    return module


bs = _load()


class Identity(bs.Catalog):
    """A catalog that answers every piece with its own English."""

    def __init__(self):
        super().__init__("xx", False)
        self.entries = {}

    def get(self, key, where):
        self.used.add(key)
        return bs.EXTRA.get(key, key)


class Fixed(bs.Catalog):
    def __init__(self, entries):
        super().__init__("xx", False)
        self.entries = entries


def generate(rel: str, group: str, code: str, catalog) -> str:
    page = bs.Page(rel, (bs.WEB / rel).read_text(encoding="utf-8"))
    return bs.Writer(page, bs.BY_CODE[code], catalog, group).element(page.tree)


class Reading(unittest.TestCase):
    def test_runs_keep_inline_markup_as_placeholders(self):
        page = bs.Page("t.html", '<p>Read the <a href="/privacy.html#push">privacy policy</a> and run '
                                 '<code>khandaq</code> v0.2.100, build 143033.</p>')
        self.assertEqual([u.key for u in page.units],
                         ["Read the <t1>privacy policy</t1> and run <t2/> {0}, build {1}."])
        self.assertEqual(page.units[0].values, ["v0.2.100", "143033"])

    def test_links_side_by_side_are_separate_pieces(self):
        page = bs.Page("t.html", '<nav><a href="/#how">How it works</a>\n <a href="/changelog">Changelog</a></nav>')
        self.assertEqual([u.key for u in page.units], ["How it works", "Changelog"])

    def test_keys_addresses_and_numbers_are_not_words(self):
        page = bs.Page("t.html", "<p>F610 617C</p><p>khandaq.org</p><p>support@khandaq.org</p><p>21:03</p><p>OK</p>")
        self.assertEqual([u.key for u in page.units], ["OK"])

    def test_attributes_and_meta_are_pieces(self):
        page = bs.Page("t.html", '<head><meta name="description" content="A messenger."><meta name="robots" '
                                 'content="index, follow"></head><img alt="An icon" src="/a.png">')
        self.assertEqual(sorted(u.key for u in page.attr_units.values()), ["A messenger.", "An icon"])

    def test_the_language_picker_and_other_languages_are_not_translated(self):
        page = bs.Page("t.html", '<details data-lang-pick><summary aria-label="Language">x</summary>'
                                 '<span lang="en">Russian</span></details><div lang="ru"><p>Привет</p></div>')
        self.assertEqual(page.units, [])
        self.assertEqual(page.attr_units, {})


class RoundTrip(unittest.TestCase):
    def test_the_english_words_give_back_the_english_page(self):
        for group, rel in bs.TEMPLATES.items():
            english = (bs.WEB / rel).read_text(encoding="utf-8")
            made = generate(rel, group, "tr", Identity())
            # What a language changes, put back: html lang, addresses, canonical and Open Graph, the
            # Russian block of the 404 page, the structured data. The rest must be the same bytes.
            # The regions every page shares are written per language and compared elsewhere.
            regions = re.compile(re.escape(bs.HEAD_BEGIN) + ".*?" + re.escape(bs.HEAD_END) + "|"
                                 + re.escape(bs.PICK_BEGIN) + ".*?" + re.escape(bs.PICK_END), re.S)
            made, english = regions.sub("", made), regions.sub("", english)
            made = made.replace('<html lang="tr">', '<html lang="en">')
            made = re.sub(r'(href|content)="(https://khandaq\.org)?/tr/', r'\1="\2/', made)
            made = made.replace('href="/changelog.html', 'href="/changelog')
            made = made.replace('content="tr_TR"', 'content="en_US"')
            english = english.replace('content="ru_RU"', 'content="en_US"')
            english = re.sub(r'\n *<div lang="ru" class="nf">.*?</div>', "\n", english, flags=re.S)
            made = made.replace("khandaq.org/changelog.html", "khandaq.org/changelog")
            # The screens of the language (class Shots).
            made = re.sub(r"(/assets/shots/[a-z0-9-]+?)-tr-(\d+\.webp)", r"\1-en-\2", made)
            # and each with the stamp of its own file.
            made, english = (re.sub(r"(/assets/shots/[a-z0-9.-]+)\?v=[0-9a-f]+", r"\1", text) for text in (made, english))
            # Entities and the characters they stand for are the same text.
            lines = lambda text: [line for line in html.unescape(text).splitlines() if line.strip()]  # noqa: E731
            self.assertEqual(lines(made), lines(english), rel)

    def test_a_right_to_left_language_gets_its_direction(self):
        made = generate("404.html", "notfound", "ar", Identity())
        self.assertIn('<html lang="ar" dir="rtl">', made)
        made = generate("404.html", "notfound", "zh", Identity())
        self.assertIn('<html lang="zh-Hans">', made)

    def test_addresses_of_the_site_move_into_the_language_folder(self):
        made = generate("404.html", "notfound", "de", Identity())
        links = re.search(r'<p class="nf-links">(.*?)</p>', made).group(1)
        self.assertEqual(re.findall(r'href="([^"]*)"', links),
                         ["/de/", "/de/changelog.html", "/de/downloads/", "/de/privacy.html"])
        self.assertIn('<a class="brand" href="/de/">', made)
        self.assertNotIn("Такой страницы", made)


class Shots(unittest.TestCase):
    """The screens of a generated page are those of its language (site shots, 09.12.2026)."""

    # Each address with the stamp of its file (scripts/version-site-assets.py).
    PAGE = ('<picture><source type="image/webp" srcset="/assets/shots/lock-en-400.webp?v=1111111111 400w, '
            '/assets/shots/ipad-en-800.webp?v=2222222222 800w">'
            '<img src="/assets/shots/lock-en-400.jpg?v=3333333333" alt=""></picture>')

    def setUp(self):
        import tempfile
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.kept = bs.SHOTS
        bs.SHOTS = Path(self.folder.name)
        self.addCleanup(setattr, bs, "SHOTS", self.kept)
        bs.MISSING_SHOTS.clear()
        # The rule, not the scenes of the day: "lock" stands for a scene every language must have.
        self.every = bs.SHOTS_IN_EVERY_LANGUAGE
        bs.SHOTS_IN_EVERY_LANGUAGE = ("lock",)
        self.addCleanup(setattr, bs, "SHOTS_IN_EVERY_LANGUAGE", self.every)
        for name in ("lock-de-400.webp", "ipad-ru-800.webp"):
            (bs.SHOTS / name).write_bytes(b"")

    def write(self, code):
        page = bs.Page("t.html", self.PAGE)
        return bs.Writer(page, bs.BY_CODE[code], Identity(), "home").element(page.tree)

    def test_a_language_takes_its_own_screens_and_the_english_jpeg(self):
        made = self.write("de")
        # Its own screen with the stamp of its own file, here an empty one, in place of the English one and its stamp.
        self.assertIn('srcset="/assets/shots/lock-de-400.webp?v=e3b0c44298 400w, ', made)
        self.assertNotIn("1111111111", made)
        self.assertIn('src="/assets/shots/lock-en-400.jpg?v=3333333333"', made)
        self.assertEqual(bs.MISSING_SHOTS, [])

    def test_the_ipad_falls_back_to_english_where_the_language_has_none(self):
        self.assertIn("/assets/shots/ipad-en-800.webp?v=2222222222 800w", self.write("de"))
        self.assertEqual(bs.MISSING_SHOTS, [])

    def test_a_screen_every_language_needs_is_named_when_missing(self):
        made = self.write("fr")
        self.assertIn("/assets/shots/lock-en-400.webp?v=1111111111 400w", made)
        self.assertEqual(bs.MISSING_SHOTS, ["fr: no web/assets/shots/lock-fr-400.webp"])


class Translations(unittest.TestCase):
    def test_a_translation_is_used_with_its_markup_and_numbers(self):
        page = bs.Page("t.html", '<p>Read the <a href="/privacy.html">policy</a> of v0.2.100.</p>')
        catalog = Fixed({"Read the <t1>policy</t1> of {0}.": "Die <t1>Richtlinie</t1> von {0} lesen."})
        made = bs.Writer(page, bs.BY_CODE["de"], catalog, "home").element(page.tree)
        self.assertEqual(made, '<p>Die <a href="/de/privacy.html">Richtlinie</a> von v0.2.100 lesen.</p>')

    def test_a_translation_that_loses_or_breaks_a_placeholder_is_refused(self):
        bad = {
            "dropped": "Die Richtlinie von {0} lesen.",
            "unclosed": "Die <t1>Richtlinie von {0} lesen.",
            "number": "Die <t1>Richtlinie</t1> lesen.",
            "dash": "Die <t1>Richtlinie</t1> — von {0}.",
            "empty": " ",
        }
        for why, text in bad.items():
            catalog = Fixed({"Read the <t1>policy</t1> of {0}.": text})
            page = bs.Page("t.html", '<p>Read the <a href="/privacy.html">policy</a> of v0.2.100.</p>')
            bs.Writer(page, bs.BY_CODE["de"], catalog, "home").element(page.tree)
            self.assertEqual(len(catalog.broken), 1, why)

    def test_the_uzbek_letters_apostrophe_is_the_apps_one(self):
        wrong = Fixed({"Appearance": "Ko\u02bbrinish"})
        wrong.code = "uz"
        wrong.get("Appearance", "test")
        self.assertEqual(len(wrong.broken), 1)
        self.assertIn("U+02BB, written U+2018 in uz", wrong.broken[0])
        right = Fixed({"Appearance": "Ko\u2018rinish"})
        right.code = "uz"
        self.assertEqual(right.get("Appearance", "test"), "Ko\u2018rinish")
        self.assertEqual(right.broken, [])
        # The rule is Uzbek's: another language may hold the letter.
        other = Fixed({"Appearance": "Ko\u02bbrinish"})
        other.get("Appearance", "test")
        self.assertEqual(other.broken, [])

    def test_the_letters_are_the_table_of_the_apps(self):
        spec = importlib.util.spec_from_file_location(
            "check_app_languages", SCRIPTS.parent / "tools" / "app-languages" / "check_app_languages.py")
        module = importlib.util.module_from_spec(spec)
        assert spec.loader is not None
        sys.modules["check_app_languages"] = module  # its dataclasses look their module up there
        spec.loader.exec_module(module)
        self.assertEqual(bs.LANGUAGE_LETTERS, module.LANGUAGE_LETTERS)

    def test_named_placeholders_of_the_scripts_must_stay(self):
        catalog = Fixed({"@cl.count": "Änderungen: {n}"})
        catalog.get("@cl.count", "test")
        self.assertEqual(len(catalog.broken), 1)

    def test_a_missing_translation_is_named(self):
        catalog = Fixed({})
        catalog.get("Download Khandaq", "index.html")
        self.assertEqual(catalog.missing, ["index.html: Download Khandaq"])


class Flags(unittest.TestCase):
    def test_the_picker_paints_its_flags_by_css_hidden_from_a_screen_reader_and_no_emoji(self):
        region = bs.pick_region("home", "en", "", lambda key: bs.words_in(None, key))
        flags = re.findall(r'<span class="lang-flag lang-flag--([a-z]{2})" aria-hidden="true"></span>', region)
        self.assertEqual(flags, [lang["flag"] for lang in bs.LANGS if lang["flag"]])
        self.assertNotIn("<img", region)
        self.assertIsNone(bs.EMOJI_FLAG.search(region))

    def test_each_flag_has_its_rule_in_the_proportions_of_its_file(self):
        css = bs.flags_css("")
        rules = dict(re.findall(r'\.lang-flag--([a-z]{2}) \{\n  background-image: url\("assets/flags/\1\.png"\);\n'
                                r'  aspect-ratio: (\d+ / \d+);\n\}', css))
        self.assertEqual(sorted(rules), sorted({lang["flag"] for lang in bs.LANGS if lang["flag"]}))
        self.assertEqual(rules["ru"], "100 / 67")
        self.assertEqual(rules["gb"], "100 / 50")
        self.assertEqual(rules["al"], "100 / 71")
        self.assertIn(css, (bs.WEB / "style.css").read_text(encoding="utf-8"))

    def test_the_summary_holds_the_name_for_a_wide_screen_and_the_code_for_a_phone(self):
        region = bs.pick_region("home", "pnb", "", lambda key: bs.words_in(None, key))
        summary = re.search(r"<summary .*?</summary>", region).group(0)
        native = bs.BY_CODE["pnb"]["native"]
        self.assertIn(f'aria-label="Language: {native}"', summary)
        self.assertIn(f'<span lang="pa-Arab" data-lang-current>{native}</span>', summary)
        self.assertTrue(summary.endswith('<span class="nav-lang-code" translate="no" data-lang-code>PNB</span></summary>'))

    def test_a_language_without_a_flag_has_the_neutral_mark_in_its_place(self):
        region = bs.pick_region("home", "en", "", lambda key: bs.words_in(None, key))
        items = re.findall(r'<li><a [^>]*data-lang="([a-z]+)"[^>]*>(<span class="lang-flag |<svg class="lang-flag '
                           r'lang-flag-none" )', region)
        self.assertEqual([(code, start.startswith("<svg")) for code, start in items],
                         [(lang["code"], lang["flag"] is None) for lang in bs.LANGS])
        # Kurdish and Uyghur have no flag (tools/site-i18n/languages.json, its comment).
        self.assertEqual([lang["code"] for lang in bs.LANGS if lang["flag"] is None], ["ku", "ug"])

    def test_every_flag_is_a_png_beside_its_licence(self):
        for lang in bs.LANGS:
            if lang["flag"] is None:
                continue
            self.assertEqual((bs.FLAGS / f"{lang['flag']}.png").read_bytes()[:4], b"\x89PNG", lang["code"])
        self.assertIn("MIT License", (bs.FLAGS / "LICENSE.txt").read_text(encoding="utf-8"))


class StructuredData(unittest.TestCase):
    @staticmethod
    def nodes(page: str) -> list[dict]:
        found = []
        for block in re.findall(r'<script type="application/ld\+json">(.*?)</script>', page, re.S):
            data = json.loads(block)
            found += data.get("@graph", [data])
        return found

    @staticmethod
    def page(code: str, rel: str) -> str:
        return (bs.WEB / (rel if code == "en" else f"{code}/{rel}")).read_text(encoding="utf-8")

    def test_every_home_page_has_the_organization_the_website_and_a_dated_web_page(self):
        dates = json.loads(bs.PAGE_DATES.read_text(encoding="utf-8"))["pages"]
        for lang in bs.LANGS:
            code = lang["code"]
            with self.subTest(code=code):
                nodes = {node["@id"]: node for node in self.nodes(self.page(code, "index.html"))}
                organization = nodes["https://khandaq.org/#organization"]
                self.assertEqual(organization["@type"], "Organization")  # the type itself, not a subtype
                for field in ("name", "url", "logo", "sameAs"):
                    self.assertTrue(organization.get(field), field)
                self.assertEqual(nodes["https://khandaq.org/#website"]["@type"], "WebSite")
                url = "https://khandaq.org" + bs.url_of("home", code)
                webpage = nodes[f"{url}#webpage"]
                self.assertEqual(webpage["@type"], "WebPage")
                self.assertEqual(webpage["inLanguage"], lang["hreflang"])
                self.assertEqual(webpage["dateModified"], dates["index.html" if code == "en" else f"{code}/index.html"]["date"])

    def test_every_changelog_is_an_article_from_the_first_release_to_the_newest(self):
        days = sorted(json.loads(path.read_text(encoding="utf-8"))["date"] for path in bs.RELEASES.glob("*.json"))
        for lang in bs.LANGS:
            code = lang["code"]
            with self.subTest(code=code):
                articles = [n for n in self.nodes(self.page(code, "changelog.html")) if n["@type"] == "Article"]
                self.assertEqual(len(articles), 1)
                article = articles[0]
                self.assertEqual((article["datePublished"], article["dateModified"]), (days[0], days[-1]))
                self.assertEqual(article["publisher"], {"@id": "https://khandaq.org/#organization"})
                self.assertEqual(article["mainEntityOfPage"], "https://khandaq.org" + bs.url_of("changelog", code))
                self.assertEqual(article["inLanguage"], lang["hreflang"])
                self.assertTrue(article["headline"])

    def test_a_page_keeps_its_day_until_its_content_changes(self):
        known, seen = {}, {}
        first = bs.page_date("de/index.html", '<link href="/style.css?v=aaa">Hallo', known, seen)
        self.assertEqual(first, bs.TODAY)
        kept = {"de/index.html": {"sha256": seen["de/index.html"]["sha256"], "date": "2026-01-02"}}
        self.assertEqual(bs.page_date("de/index.html", '<link href="/style.css?v=bbb">Hallo', kept, {}), "2026-01-02")
        self.assertEqual(bs.page_date("de/index.html", '<link href="/style.css?v=aaa">Hallo!', kept, {}), bs.TODAY)

    def test_the_english_home_page_has_no_app_node(self):
        nodes = self.nodes(self.page("en", "index.html"))
        self.assertNotIn("SoftwareApplication", [node["@type"] for node in nodes])

    def test_other_pages_get_none(self):
        self.assertEqual(bs.structured_data("privacy", "de", ""), "")
        self.assertEqual(bs.structured_data("downloads", "ru", ""), "")


class Redirects(unittest.TestCase):
    def test_a_link_that_redirects_is_named_with_the_address_it_moved_to(self):
        pages = {
            bs.WEB / "de" / "index.html": '<a href="https://vk.com/khandaq_messenger">VK</a>',
            bs.WEB / "index.html": '<a href="https://github.com/ummalife/khandaq/releases/latest/download/x.zip">x</a>',
            bs.WEB / "llms.txt": "- [App Store](https://apps.apple.com/app/id6778094710): iPhone and iPad",
            bs.WEB / "fr" / "index.html": '"sameAs":["https://vk.ru/khandaq_messenger"]',
        }
        self.assertEqual(bs.redirect_problems(pages), [
            "de: de/index.html links https://vk.com/khandaq_messenger, which redirects; link https://m.vk.com/khandaq_messenger",
            "en: llms.txt links https://apps.apple.com/app/id6778094710, which redirects; link "
            "https://apps.apple.com/us/app/khandaq-secure-messenger/id6778094710",
            "fr: fr/index.html links https://vk.ru/khandaq_messenger, which redirects; link https://m.vk.com/khandaq_messenger",
        ])


class Images(unittest.TestCase):
    def test_an_image_without_words_in_its_alt_is_named(self):
        pages = {
            bs.WEB / "de" / "index.html": '<img src="/a.png" alt=""><img src="/b.png" alt="Ein Bild">',
            bs.WEB / "index.html": '<p><img class="x" src="/c.png" width="2"></p>',
            bs.WEB / "fr" / "index.html": '<img src="/d.png" alt="  ">',
        }
        self.assertEqual(bs.image_problems(pages), [
            'de: an <img> without words in its alt on de/index.html: <img src="/a.png" alt="">',
            'en: an <img> without words in its alt on index.html: <img class="x" src="/c.png" width="2">',
            'fr: an <img> without words in its alt on fr/index.html: <img src="/d.png" alt="  ">',
        ])

    def test_data_alt_is_not_alt(self):
        self.assertEqual(len(bs.image_problems({bs.WEB / "index.html": '<img src="/a.png" data-alt="Words">'})), 1)


class Redirect(unittest.TestCase):
    """The inline script of the English pages sends a visitor to the language their browser names, by the
    rule the apps follow (docs/APP-LANGUAGES.md, 2.1; tools/app-languages/system_language_vectors.json)."""

    PROBE = r"""
const script = require('fs').readFileSync(process.argv[2], 'utf8');
const cases = JSON.parse(require('fs').readFileSync(process.argv[3], 'utf8'));
const out = [];
for (const tags of cases) {
  let went = null;
  global.location = { pathname: '/', hash: '', replace: (url) => { went = url; } };
  // Node has a navigator of its own (the computer's language): replace it, not assign over it.
  Object.defineProperty(globalThis, 'navigator', { value: { languages: tags, userAgent: 'Mozilla/5.0' },
                                                   configurable: true, writable: true });
  global.localStorage = { getItem: () => null };
  eval(script);
  out.push(went);
}
process.stdout.write(JSON.stringify(out));
"""

    def test_a_browser_language_sends_the_visitor_as_the_vectors_say(self):
        import json
        import shutil
        import subprocess
        import tempfile
        node = shutil.which("node")
        self.assertIsNotNone(node, "node is needed")
        region = bs.head_region("home", "en", "")
        script = re.search(r"<script>(.*?)</script>", region, re.S).group(1)
        vectors = json.loads((bs.ROOT / "tools" / "app-languages" / "system_language_vectors.json").read_text("utf-8"))
        cases = [case for case in vectors["cases"] if not case.get("offered") and case.get("site", True)]
        with tempfile.TemporaryDirectory() as tmp:
            paths = [Path(tmp) / name for name in ("probe.js", "script.js", "cases.json")]
            for path, text in zip(paths, (self.PROBE, script, json.dumps([case["tags"] for case in cases]))):
                path.write_text(text, encoding="utf-8")
            done = subprocess.run([node, str(paths[0]), str(paths[1]), str(paths[2])], capture_output=True, text=True,
                                  timeout=60)
        went = json.loads(done.stdout)
        for case, url in zip(cases, went):
            with self.subTest(case=case["why"]):
                self.assertEqual(url, None if case["expect"] == "en" else "/%s/" % case["expect"])


def _load_verifier():
    spec = importlib.util.spec_from_file_location("verify_site_deploy", SCRIPTS / "verify-site-deploy.py")
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


class VerifierLanguages(unittest.TestCase):
    """scripts/verify-site-deploy.py checks the live pages of the generated languages by the lang this builder
    writes: the first deploy with /pnb/ (09.12.2026) failed on a right 404 that said pa-Arab, not pnb."""

    vs = _load_verifier()

    def test_it_reads_the_languages_and_their_lang_from_the_builders_file(self):
        self.assertEqual(self.vs.GENERATED_LANGUAGES, [lang["code"] for lang in bs.GENERATED])
        self.assertEqual(self.vs.HTML_LANG, {lang["code"]: lang["hreflang"] for lang in bs.GENERATED})
        self.assertEqual(self.vs.HTML_LANG["pnb"], "pa-Arab")

    def test_the_404_page_of_every_generated_language_passes(self):
        for code in self.vs.GENERATED_LANGUAGES:
            with self.subTest(code=code):
                body = (bs.WEB / code / "404.html").read_bytes()
                self.assertIsNone(self.vs.language_miss_problem(code, 404, body))

    def test_a_wrong_answer_in_the_folder_of_pnb_fails(self):
        page = '<!doctype html>\n<html lang="%s" dir="rtl"><head></head><body></body></html>'
        self.assertIsNone(self.vs.language_miss_problem("pnb", 404, (page % "pa-Arab").encode()))
        for status, body in ((404, page % "pnb"), (404, page % "pa"), (404, page % "en"), (200, page % "pa-Arab"),
                             (404, None)):
            with self.subTest(status=status, body=body):
                problem = self.vs.language_miss_problem("pnb", status, body.encode() if body else None)
                self.assertIsNotNone(problem)
                self.assertIn("not 404 in pa-Arab", problem)


class Descriptions(unittest.TestCase):
    PAGE = '<head><meta name="description" content="%s"></head>'

    def test_a_description_in_its_bounds_passes(self):
        self.assertEqual(bs.description_problems("de", "de/index.html", self.PAGE % ("a" * 110)), [])
        self.assertEqual(bs.description_problems("de", "de/index.html", self.PAGE % ("a" * 155)), [])

    def test_a_description_too_long_or_too_short_is_named(self):
        for length in (109, 156, 247):
            with self.subTest(length=length):
                found = bs.description_problems("de", "de/index.html", self.PAGE % ("a" * length))
                self.assertEqual(len(found), 1)
                self.assertTrue(found[0].startswith(f"de: the description of de/index.html has {length} characters"))

    def test_an_entity_counts_as_one_character(self):
        self.assertEqual(bs.description_problems("fr", "fr/index.html", self.PAGE % ("&amp;" * 150)), [])

    def test_chinese_and_japanese_are_counted_as_every_script(self):
        for code in ("zh", "ja"):
            with self.subTest(code=code):
                self.assertEqual(bs.description_problems(code, f"{code}/index.html", self.PAGE % ("字" * 120)), [])
                self.assertEqual(len(bs.description_problems(code, f"{code}/index.html", self.PAGE % ("字" * 86))), 1)

    def test_a_letter_written_with_its_mark_apart_is_one_character(self):
        decomposed = "a\u0301" * 110  # á as a and a combining acute: NFC makes it one
        self.assertEqual(bs.description_problems("yo", "yo/index.html", self.PAGE % decomposed), [])

    def test_a_page_without_a_description_is_named(self):
        self.assertEqual(bs.description_problems("de", "de/privacy.html", "<head></head>"),
                         ['de: de/privacy.html has no <meta name="description">'])


class PageNames(unittest.TestCase):
    def test_a_title_or_h1_two_pages_share_is_named_on_both(self):
        files = {
            bs.WEB / "ur" / "changelog.html": "<title>A: Khandaq</title><h1>تبدیلیاں</h1>",
            bs.WEB / "pnb" / "changelog.html": "<title>B: Khandaq</title><h1 class='x'>تبدیلیاں</h1>",
            bs.WEB / "de" / "changelog.html": "<title>C: Khandaq</title><h1>Änderungen</h1>",
        }
        self.assertEqual(bs.shared_name_problems(files), [
            "ur: the <h1> of ur/changelog.html is also on pnb/changelog.html: تبدیلیاں",
            "pnb: the <h1> of pnb/changelog.html is also on ur/changelog.html: تبدیلیاں",
        ])

    def test_names_are_compared_as_a_reader_sees_them(self):
        files = {
            bs.WEB / "downloads" / "index.html": "<title>Downloads: Khandaq &amp; more</title><h1>One</h1>",
            bs.WEB / "nl" / "downloads" / "index.html": "<title>Downloads:  Khandaq &amp; more</title><h1>Two</h1>",
            bs.WEB / "de" / "index.html": "<title>Start</title><h1>A <em>new</em>\n messenger</h1>",
            bs.WEB / "fr" / "index.html": "<title>Accueil</title><h1>A new messenger</h1>",
            bs.WEB / "fr" / "link.json": "<h1>A new messenger</h1>",
        }
        self.assertEqual(bs.shared_name_problems(files), [
            "en: the <title> of downloads/index.html is also on nl/downloads/index.html: Downloads: Khandaq & more",
            "nl: the <title> of nl/downloads/index.html is also on downloads/index.html: Downloads: Khandaq & more",
            "de: the <h1> of de/index.html is also on fr/index.html: A new messenger",
            "fr: the <h1> of fr/index.html is also on de/index.html: A new messenger",
        ])


class Titles(unittest.TestCase):
    def test_a_title_of_an_indexed_page_outside_its_bounds_is_named_in_every_script(self):
        files = {
            bs.WEB / "fr" / "index.html": "<title>%s</title>" % ("a" * 61),
            bs.WEB / "de" / "index.html": "<title>%s</title>" % ("a" * 60),
            bs.WEB / "privacy.html": "<title>%s</title>" % ("a" * 29),
            bs.WEB / "nl" / "changelog.html": "<title>%s</title>" % ("a" * 30),
            bs.WEB / "zh" / "privacy.html": "<title>%s</title>" % ("字" * 12),
            bs.WEB / "ja" / "downloads" / "index.html": "<title>%s</title>" % ("字" * 40),
        }
        self.assertEqual(bs.title_problems(files), [
            "fr: the title of fr/index.html has 61 characters, not 30 to 60: " + "a" * 61,
            "en: the title of privacy.html has 29 characters, not 30 to 60: " + "a" * 29,
            "zh: the title of zh/privacy.html has 12 characters, not 30 to 60: " + "字" * 12,
        ])

    def test_pages_no_search_engine_indexes_have_no_bounds(self):
        files = {
            bs.WEB / "404.html": "<title>Not here</title>",
            bs.WEB / "de" / "404.html": "<title>Nicht hier</title>",
            bs.WEB / "link.html": "<title>Khandaq</title>",
        }
        self.assertEqual(bs.title_problems(files), [])

    def test_an_entity_in_a_title_counts_as_one_character(self):
        files = {bs.WEB / "fr" / "index.html": "<title>%s</title>" % ("&amp;" * 60)}
        self.assertEqual(bs.title_problems(files), [])


class Repository(unittest.TestCase):
    def test_every_language_and_its_pages_are_complete_and_written(self):
        files, problems, _ = bs.build(False)
        self.assertEqual(problems, [])
        stale = [str(p) for p, text in files.items() if not p.is_file() or p.read_text(encoding="utf-8") != text]
        self.assertEqual(stale, [])
        self.assertEqual(len(bs.LANGS), 37)


if __name__ == "__main__":
    unittest.main(verbosity=1)
