#!/usr/bin/env python3
"""Unit tests for scripts/android-walk-ui.py: the node a walk taps, and what its log adds up to.

The dumps are written here by hand, as uiautomator writes them: a dialog whose buttons say EXPORT and CANCEL under a
title Export, a text field that holds the same word, a node with no area, a tab named only by its description that
comes first in the file and stands last on the screen, marks of the direction of text and an entity of XML. Offline,
standard library only:

    python3 scripts/test_android_walk_ui.py
"""
from __future__ import annotations

import contextlib
import importlib.util
import io
import os
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
# KQ_WALK_UI runs the same tests against another copy of the helper (a mutant).
HELPER = Path(os.environ.get("KQ_WALK_UI", SCRIPTS / "android-walk-ui.py"))


def _load():
    spec = importlib.util.spec_from_file_location("android_walk_ui", HELPER)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    sys.modules["android_walk_ui"] = module
    spec.loader.exec_module(module)
    return module


ui = _load()


def node(bounds: str, text: str = "", desc: str = "", rid: str = "", cls: str = "android.widget.TextView",
         inner: str = "") -> str:
    """One node as uiautomator writes it, with every attribute; TEXT and DESC as they stand in the XML."""
    end = ">%s</node>" % inner if inner else " />"
    return ('<node index="0" text="%s" resource-id="%s" class="%s" package="org.example.walk" content-desc="%s" '
            'checkable="false" checked="false" clickable="true" enabled="true" focusable="true" focused="false" '
            'scrollable="false" long-clickable="false" password="false" selected="false" bounds="%s"%s'
            % (text, rid, cls, desc, bounds, end))


def dump(*children: str) -> str:
    root = node("[0,0][1080,2280]", cls="android.widget.FrameLayout", inner="".join(children))
    return "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">%s</hierarchy>" % root


DIALOG = dump(
    node("[0,0][0,0]", text="Export"),
    node("[63,780][1017,850]", text="Export", rid="android:id/alertTitle"),
    node("[63,880][1017,1000]", text="Export", rid="org.example.walk:id/file_name", cls="android.widget.EditText"),
    node("[560,1100][780,1232]", text="CANCEL", rid="android:id/button2", cls="android.widget.Button"),
    node("[800,1100][1017,1232]", text="EXPORT", rid="android:id/button1", cls="android.widget.Button"),
)
TITLE, CANCEL, EXPORT = "540 815", "670 1166", "908 1166"

LIST = dump(
    node("[0,2100][1080,2280]", cls="android.widget.LinearLayout", inner=(
        node("[0,2100][270,2280]", desc="Chats", cls="android.widget.Button")
        + node("[810,2100][1080,2280]", desc="You, &#8296;Alpha&#8297;", cls="android.widget.Button"))),
    node("[40,120][1040,200]", text="You, Alpha, online, direct", rid="org.example.walk:id/you_row"),
    node("[40,300][1040,420]", text="Find a chat or paste an ID", rid="org.example.walk:id/search",
         cls="android.widget.EditText"),
    node("[40,450][1040,520]", text="Bootstrap", cls="android.widget.AutoCompleteTextView"),
    node("[40,600][1040,700]", text="Tom &amp; Jerry", rid="org.example.walk:id/row_name"),
    node("[620,800][760,880]", text="OK", cls="android.widget.Button"),
    node("[100,800][240,880]", text="OK", cls="android.widget.Button"),
)
YOU_TAB, YOU_ROW, TOM, OK_LEFT = "945 2190", "540 160", "540 650", "170 840"

# Lines of a walk's log that are no step: a note, words that say ok: inside a line, and a result.
NOTES = """10:00:00 ---- 1. a step
10:00:02 A: the walk said ok: to nothing
RESULT a walk: PASS
"""
LOG = NOTES + "10:00:01   ok: one\n  ok: two\n"


def xy(screen: str, how: str, text: str, below: int = 0, pick: str = "first"):
    found = ui.find(screen, how, text, below, pick)
    return None if found is None else ui.middle(found)


class Taps(unittest.TestCase):
    def test_words_match_in_any_case(self):
        self.assertEqual(xy(DIALOG, "exact", "export", pick="last"), EXPORT)
        self.assertEqual(xy(DIALOG, "exact", "Cancel"), CANCEL)
        self.assertEqual(xy(DIALOG, "contains", "XPOR"), TITLE)

    def test_a_text_field_is_never_the_one(self):
        self.assertIsNone(xy(LIST, "exact", "Find a chat or paste an ID"))
        self.assertIsNone(xy(LIST, "start", "find a chat"))
        self.assertIsNone(xy(LIST, "exact", "bootstrap"))
        self.assertEqual(xy(DIALOG, "exact", "Export", below=860), EXPORT)

    def test_first_is_the_highest_and_last_the_lowest(self):
        self.assertEqual(xy(DIALOG, "exact", "Export"), TITLE)
        self.assertEqual(xy(DIALOG, "exact", "Export", pick="first"), TITLE)
        self.assertEqual(xy(DIALOG, "exact", "Export", pick="last"), EXPORT)

    def test_the_height_and_not_the_order_of_the_file(self):
        self.assertEqual(xy(LIST, "start", "You, "), YOU_ROW)
        self.assertEqual(xy(LIST, "start", "You, ", pick="last"), YOU_TAB)

    def test_start_reads_the_description_too(self):
        self.assertEqual(xy(LIST, "start", "you, ", pick="last"), YOU_TAB)
        self.assertEqual(xy(LIST, "start", "Chat"), "135 2190")

    def test_a_node_with_no_area_is_never_the_one(self):
        self.assertEqual(xy(DIALOG, "exact", "Export"), TITLE)
        self.assertIsNone(xy(dump(node("[0,0][0,0]", text="Lost")), "exact", "Lost"))
        self.assertIsNone(xy(dump(node("[10,10][10,90]", text="Thin")), "exact", "Thin"))
        self.assertIsNone(xy(dump(node("[10,50][90,50]", text="Flat")), "exact", "Flat"))

    def test_nothing_above_below(self):
        self.assertEqual(xy(DIALOG, "exact", "Export", below=780), TITLE)
        self.assertEqual(xy(DIALOG, "exact", "Export", below=781), EXPORT)
        self.assertIsNone(xy(DIALOG, "exact", "Export", below=1101))

    def test_the_dump_is_read_as_a_person_reads_it(self):
        self.assertEqual(xy(LIST, "exact", "You, Alpha"), YOU_TAB)
        self.assertEqual(xy(LIST, "exact", "Tom & Jerry"), TOM)
        self.assertIsNone(xy(LIST, "exact", "Tom &amp; Jerry"))

    def test_of_two_at_one_height_the_left(self):
        self.assertEqual(xy(LIST, "exact", "ok"), OK_LEFT)
        self.assertEqual(xy(LIST, "exact", "ok", pick="last"), OK_LEFT)

    def test_an_id_is_matched_as_it_is(self):
        self.assertEqual(xy(DIALOG, "id", "button1"), EXPORT)
        self.assertEqual(xy(DIALOG, "id", "alertTitle"), TITLE)
        self.assertIsNone(xy(DIALOG, "id", "BUTTON1"))
        self.assertIsNone(xy(DIALOG, "id", "file_name"))

    def test_words(self):
        self.assertEqual(ui.words(DIALOG), [
            "0 0 - Export",
            "780 63 alertTitle Export",
            "880 63 file_name Export",
            "1100 560 button2 CANCEL",
            "1100 800 button1 EXPORT",
        ])
        self.assertIn("2100 810 - You, Alpha", ui.words(LIST))
        self.assertIn("600 40 row_name Tom & Jerry", ui.words(LIST))


class Verdict(unittest.TestCase):
    def test_pass_is_every_step_ok(self):
        self.assertEqual(ui.verdict(LOG), ("PASS", 0))

    def test_a_step_not_compared_is_no_pass(self):
        log = LOG + "10:00:03   NOT COMPARED: round 2 did not install\n"
        self.assertEqual(ui.verdict(log), ("NOT COMPARED (1)", 3))

    def test_a_log_with_no_step_is_no_pass(self):
        self.assertEqual(ui.verdict(""), ("NOT COMPARED (no step in the log)", 3))
        self.assertEqual(ui.verdict(NOTES), ("NOT COMPARED (no step in the log)", 3))

    def test_a_fail_outweighs_not_compared(self):
        log = LOG + "  NOT COMPARED: one\n10:00:04   FAIL: two\n"
        self.assertEqual(ui.verdict(log), ("FAIL (1); NOT COMPARED (1)", 1))
        self.assertEqual(ui.verdict(LOG + "FAIL: two\n"), ("FAIL (1)", 1))

    def test_a_step_with_or_without_its_time(self):
        self.assertEqual(ui.verdict("ok: a\r\n09:05   ok: b\r\n9:05:07 NOT COMPARED: c\r\n"), ("NOT COMPARED (1)", 3))


class Command(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.dump = Path(folder.name) / "ui.xml"
        self.dump.write_text(DIALOG, encoding="utf-8")
        self.log = Path(folder.name) / "walk.txt"
        self.log.write_text(LOG + "10:00:03   NOT COMPARED: round 2 did not install\n", encoding="utf-8")

    def run_it(self, *args) -> tuple[int, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = ui.main(["android-walk-ui.py", *[str(arg) for arg in args]])
        return code, out.getvalue()

    def test_xy(self):
        self.assertEqual(self.run_it("xy", self.dump, "exact", "export", "last"), (0, EXPORT + "\n"))
        self.assertEqual(self.run_it("xy", self.dump, "exact", "Export", "860"), (0, EXPORT + "\n"))
        self.assertEqual(self.run_it("xy", self.dump, "exact", "Export", "first", "781"), (0, EXPORT + "\n"))
        self.assertEqual(self.run_it("xy", self.dump, "id", "alertTitle"), (0, TITLE + "\n"))

    def test_no_node_is_exit_1(self):
        self.assertEqual(self.run_it("xy", self.dump, "exact", "Import"), (1, ""))

    def test_a_wrong_call_is_exit_2(self):
        for args in (("xy", self.dump, "exact", ""), ("xy", self.dump, "sideways", "Export"),
                     ("xy", self.dump, "exact", "Export", "middle"), ("xy", self.dump, "exact", "Export", "-5"),
                     ("xy", self.dump, "exact", "Export", "first", "last"), ("xy", self.dump, "exact", "Export", 1, 2),
                     ("xy", self.dump, "exact", "Export", 1, "last", "more"), ("xy", self.dump, "exact"),
                     ("words", self.dump, "more"), ("verdict", self.log, "more"), ("tap", self.dump),
                     ("xy", self.dump.with_name("none.xml"), "exact", "Export")):
            with self.subTest(args=args):
                self.assertEqual(self.run_it(*args), (2, ""))

    def test_words_and_verdict(self):
        self.assertEqual(self.run_it("words", self.dump), (0, "".join(line + "\n" for line in ui.words(DIALOG))))
        self.assertEqual(self.run_it("verdict", self.log), (3, "NOT COMPARED (1)\n"))


if __name__ == "__main__":
    unittest.main(verbosity=1)
