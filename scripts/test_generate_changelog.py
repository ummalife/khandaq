#!/usr/bin/env python3
"""Unit tests for scripts/generate-changelog.py: the release notes in Russian beside the English.

Task 21 (06.12.2026): the Russian changelog page shows every release in Russian, so the generator must
refuse a release file whose Russian text is missing, write web/ru/changelog.json with the Russian
fields, name any field left in English, and keep web/changelog.json English only. Offline and
standard library only:

    python3 scripts/test_generate_changelog.py
"""
from __future__ import annotations

import contextlib
import importlib.util
import io
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
# KQ_GENERATOR runs the same tests against another copy of the generator (the red run on old code).
GENERATOR = Path(os.environ.get("KQ_GENERATOR", SCRIPTS / "generate-changelog.py"))


def _load():
    spec = importlib.util.spec_from_file_location("generate_changelog", GENERATOR)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


gc = _load()


def release(**overrides) -> dict:
    data = {
        "version": "9.9.9",
        "date": "2099-01-02",
        "title": "A release",
        "summary": "What it brings.",
        "ru": {"title": "Выпуск", "summary": "Что в нём."},
        "commits": [],
        "changes": [
            {
                "severity": "low",
                "title": "A change",
                "description": "What changed.",
                "ru": {"title": "Изменение", "description": "Что изменилось."},
                "platforms": ["android"],
            },
            {
                "severity": "critical",
                "title": "A change with no description",
                "description": None,
                "ru": {"title": "Изменение без описания"},
                "platforms": ["desktop"],
            },
        ],
    }
    data.update(overrides)
    return data


class MissingTranslations(unittest.TestCase):
    def problems(self, *releases: dict) -> list[str]:
        with tempfile.TemporaryDirectory() as tmp:
            for i, data in enumerate(releases):
                Path(tmp, f"2099-01-0{i + 1}-v9.9.{i}.json").write_text(json.dumps(data), encoding="utf-8")
            return gc.missing_translations(Path(tmp))

    def test_a_release_with_every_field_in_russian_passes(self):
        self.assertEqual(self.problems(release()), [])

    def test_a_release_without_russian_fails(self):
        data = release()
        del data["ru"]
        for change in data["changes"]:
            del change["ru"]
        found = self.problems(data)
        self.assertEqual(len(found), 5, found)
        self.assertTrue(any('release: no "ru"."title"' in line for line in found), found)
        self.assertTrue(any('change 1: no "ru"."description"' in line for line in found), found)

    def test_one_missing_field_is_named(self):
        data = release()
        del data["changes"][0]["ru"]["description"]
        self.assertEqual(self.problems(data), ['2099-01-01-v9.9.0.json: change 1: no "ru"."description"'])

    def test_an_empty_translation_counts_as_missing(self):
        data = release()
        data["ru"]["summary"] = "   "
        self.assertEqual(self.problems(data), ['2099-01-01-v9.9.0.json: release: no "ru"."summary"'])

    def test_a_field_that_is_null_in_english_needs_nothing(self):
        data = release(summary=None, ru={"title": "Выпуск"})
        self.assertEqual(self.problems(data), [])

    def test_every_release_of_this_repository_has_its_russian_text(self):
        self.assertEqual(gc.missing_translations(), [])


class Outputs(unittest.TestCase):
    def payload(self) -> dict:
        data = release()
        data["changes"][0]["ru"] = {"title": "Изменение"}  # its description stays English
        with tempfile.TemporaryDirectory() as tmp:
            Path(tmp, "2099-01-02-v9.9.9.json").write_text(json.dumps(data), encoding="utf-8")
            saved = gc.RELEASES_DIR
            gc.RELEASES_DIR = Path(tmp)
            try:
                releases = gc.load_releases()
            finally:
                gc.RELEASES_DIR = saved
        return {"generated_at": "x", "repo": "r", "github_url": "u", "severities": [],
                "releases": releases, "days": []}

    def test_the_russian_file_has_the_russian_text_and_names_what_is_left_in_english(self):
        ru = gc.localized(self.payload(), "ru")
        self.assertEqual(ru["lang"], "ru")
        first = ru["releases"][0]
        self.assertEqual((first["title"], first["summary"]), ("Выпуск", "Что в нём."))
        self.assertNotIn("untranslated", first)
        self.assertNotIn("ru", first)
        # Sorted by level as before: the critical change first.
        critical, low = first["changes"]
        self.assertEqual(critical["title"], "Изменение без описания")
        self.assertIsNone(critical["description"])
        self.assertNotIn("untranslated", critical)
        self.assertEqual(low["title"], "Изменение")
        self.assertEqual(low["description"], "What changed.")
        self.assertEqual(low["untranslated"], ["description"])

    def test_the_english_file_stays_english_only(self):
        en = gc.english_only(self.payload())
        text = json.dumps(en, ensure_ascii=False)
        self.assertNotIn('"ru"', text)
        self.assertNotIn("Выпуск", text)
        self.assertEqual(en["releases"][0]["title"], "A release")

    def test_main_refuses_to_write_while_russian_is_missing(self):
        data = release()
        del data["changes"][1]["ru"]
        with tempfile.TemporaryDirectory() as tmp:
            releases = Path(tmp, "releases")
            releases.mkdir()
            Path(releases, "2099-01-02-v9.9.9.json").write_text(json.dumps(data), encoding="utf-8")
            out, out_ru = Path(tmp, "changelog.json"), Path(tmp, "ru", "changelog.json")
            saved = (gc.RELEASES_DIR, gc.OUT, dict(gc.TRANSLATED))
            gc.RELEASES_DIR, gc.OUT = releases, out
            gc.TRANSLATED.clear()
            gc.TRANSLATED["ru"] = out_ru
            err = io.StringIO()
            try:
                with contextlib.redirect_stderr(err), contextlib.redirect_stdout(io.StringIO()):
                    code = gc.main([])
                    check = gc.main(["--check"])
            finally:
                gc.RELEASES_DIR, gc.OUT = saved[0], saved[1]
                gc.TRANSLATED.clear()
                gc.TRANSLATED.update(saved[2])
            self.assertEqual((code, check), (1, 1))
            self.assertFalse(out.exists())
            self.assertFalse(out_ru.exists())
            self.assertIn('change 2: no "ru"."title"', err.getvalue())


if __name__ == "__main__":
    unittest.main(verbosity=1)
