#!/usr/bin/env python3
"""No animation of khandaq.org may run without end.

KHANDAQ (inbox #250, 27.12.2026): the dot beside the members online on the home page pulsed with an iteration count
of infinite. The animation was composited and painted nothing, yet a running animation keeps the browser making
frames for as long as the page is open, and on a phone of the low end that alone took most of a core: the page
stopped answering until its tab was closed. An animation of the site may run a number of times, then stand still.

What is read, with comments left out:
  * every stylesheet under web/ (web/style.css, web/assets/*.css): an animation or animation-iteration-count, or a
    custom property, whose value holds the keyword infinite;
  * every page and picture under web/ (*.html, *.svg): the same in its <style> elements and style attributes, the
    rules for scripts below in its inline scripts, and in a picture an animation repeated indefinite;
  * every script under web/: an animation started with iterations Infinity, or a text of a style that holds infinite.

    python3 scripts/check-site-animations.py
    python3 scripts/check-site-animations.py --self-test   # each rule must catch the case made for it
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / "web"

# The keyword alone: not a part of a name such as infinite-scroll.
INFINITE = re.compile(r"(?<![\w-])infinite(?![\w-])", re.I)
CSS_COMMENT = re.compile(r"/\*.*?\*/", re.S)
HTML_COMMENT = re.compile(r"<!--.*?-->", re.S)
# A declaration: a property, then its value up to the end of the declaration or of the block.
DECLARATION = re.compile(r"(?P<prop>--[\w-]+|[A-Za-z-]+)\s*:\s*(?P<value>[^;{}]*)")
ANIMATION_PROPERTIES = ("animation", "animation-iteration-count")
STYLE_ELEMENT = re.compile(r"<style\b[^>]*>(?P<css>.*?)</style\s*>", re.S | re.I)
STYLE_ATTRIBUTE = re.compile(r"""\sstyle\s*=\s*(?:"(?P<dq>[^"]*)"|'(?P<sq>[^']*)')""", re.I)
INLINE_SCRIPT = re.compile(r"<script\b(?P<attrs>[^>]*)>(?P<js>.*?)</script\s*>", re.S | re.I)
SCRIPT_SRC = re.compile(r"\bsrc\s*=", re.I)
# A script with a type of its own is code only as text/javascript or a module; JSON-LD and the like are data.
SCRIPT_TYPE = re.compile(r"""\btype\s*=\s*["']?(?P<type>[^"'\s>]+)""", re.I)
CODE_TYPES = ("text/javascript", "application/javascript", "module")
# An animation of a picture (SMIL) repeated without end.
SMIL_ENDLESS = re.compile(r"""\brepeat(?:Count|Dur)\s*=\s*["']\s*indefinite\s*["']""", re.I)
# A script's animation without end: iterations Infinity (element.animate, KeyframeEffect), or a quoted text of a style
# that holds the keyword (element.style.animation = '... infinite').
JS_ITERATIONS = re.compile(r"\biterations\s*:\s*(?:Infinity|Number\.POSITIVE_INFINITY)\b")
JS_QUOTED = re.compile(r"""(["'`])(?:\\.|(?!\1)[^\\\n])*\1""")


def blank(pattern: re.Pattern[str], text: str) -> str:
    """The text with each match of the pattern turned to spaces, its line ends kept, so line numbers stay true."""
    return pattern.sub(lambda m: re.sub(r"[^\n]", " ", m.group(0)), text)


def line_of(text: str, offset: int, first_line: int) -> int:
    return first_line + text.count("\n", 0, offset)


def css_problems(name: str, css: str, first_line: int = 1) -> list[str]:
    """Each declaration of a CSS text that makes an animation run without end."""
    css = blank(CSS_COMMENT, css)
    problems = []
    for m in DECLARATION.finditer(css):
        prop = m.group("prop").lower()
        value = m.group("value").strip()
        if (prop in ANIMATION_PROPERTIES or prop.startswith("--")) and INFINITE.search(value):
            problems.append(f"{name}:{line_of(css, m.start('prop'), first_line)}: {prop}: {value}")
    return problems


def js_problems(name: str, js: str, first_line: int = 1) -> list[str]:
    """Each place of a script that starts an animation without end."""
    problems = []
    for m in JS_ITERATIONS.finditer(js):
        problems.append(f"{name}:{line_of(js, m.start(), first_line)}: {m.group(0)}")
    for m in JS_QUOTED.finditer(js):
        if INFINITE.search(m.group(0)):
            problems.append(f"{name}:{line_of(js, m.start(), first_line)}: {m.group(0)}")
    return problems


def page_problems(name: str, html: str) -> list[str]:
    """The same in a page or a picture: its <style> elements, style attributes, inline scripts and SMIL."""
    html = blank(HTML_COMMENT, html)
    problems = []
    for m in SMIL_ENDLESS.finditer(html):
        problems.append(f"{name}:{line_of(html, m.start(), 1)}: {m.group(0)}")
    for m in STYLE_ELEMENT.finditer(html):
        problems += css_problems(name, m.group("css"), line_of(html, m.start("css"), 1))
    for m in STYLE_ATTRIBUTE.finditer(html):
        group = "dq" if m.group("dq") is not None else "sq"
        problems += css_problems(name, m.group(group), line_of(html, m.start(group), 1))
    for m in INLINE_SCRIPT.finditer(html):
        kind = SCRIPT_TYPE.search(m.group("attrs"))
        if SCRIPT_SRC.search(m.group("attrs")) or (kind and kind.group("type").lower() not in CODE_TYPES):
            continue
        problems += js_problems(name, m.group("js"), line_of(html, m.start("js"), 1))
    return problems


def problems_in(files: dict[str, str]) -> list[str]:
    """Every animation without end in the files, by their names relative to web/."""
    problems = []
    for name, text in sorted(files.items()):
        if name.endswith(".css"):
            problems += css_problems(name, text)
        elif name.endswith((".html", ".svg")):
            problems += page_problems(name, text)
        elif name.endswith(".js"):
            problems += js_problems(name, text)
    return problems


def read_site() -> dict[str, str]:
    return {path.relative_to(WEB).as_posix(): path.read_text(encoding="utf-8", errors="replace")
            for pattern in ("*.css", "*.html", "*.svg", "*.js") for path in WEB.rglob(pattern) if path.is_file()}


# (the case, the file it is put in, its text, how many animations without end the gate must find in it).
CASES = (
    ("an animation shorthand with infinite", "style.css",
     ".dot::after {\n  animation: live-pulse 2.4s var(--ease) infinite;\n}\n", 1),
    ("the iteration count alone, in capitals", "assets/tokens.css", ".a { animation-iteration-count: INFINITE }", 1),
    ("one of two animations without end", "style.css", ".a { animation: fade 1s 1, spin 2s linear infinite; }", 1),
    ("a custom property that carries it", "assets/link.css", ":root { --kq-pulse: pulse 2s infinite; }", 1),
    ("a <style> element of a page", "index.html",
     "<head>\n<style>\n.x { animation: a 1s infinite; }\n</style>\n</head>", 1),
    ("a style attribute of a page", "ru/index.html", '<p style="animation: a 1s ease infinite">x</p>', 1),
    ("an inline script of a page", "index.html",
     "<script>\nnode.animate([{opacity: 0}], {duration: 900, iterations: Infinity});\n</script>", 1),
    ("a script: iterations Infinity", "assets/site.js", "el.animate(frames, { iterations: Infinity });", 1),
    ("a script: the largest number", "assets/site.js",
     "el.animate(frames, { iterations: Number.POSITIVE_INFINITY });", 1),
    ("a script: a style text", "assets/site.js", "dot.style.animation = 'pulse 2s infinite';", 1),
    ("a picture: SMIL repeated indefinite", "assets/art/stars.svg",
     '<svg><circle r="2"><animate attributeName="r" dur="2s" repeatCount="indefinite"/></circle></svg>', 1),
    ("a picture: its own <style>", "assets/art/stars.svg",
     "<svg><style>circle { animation: twinkle 3s infinite; }</style></svg>", 1),
    ("three times, then still", "style.css", ".dot::after { animation: live-pulse 2.4s var(--ease) 3; }", 0),
    ("no animation", "style.css", "@media (prefers-reduced-motion: reduce) { .dot::after { animation: none; } }", 0),
    ("the word in a comment only", "style.css", "/* never infinite */ .a { animation: a 1s 2; }", 0),
    ("a name that holds the word", "style.css", ".a { animation: infinite-scroll 1s 2; }", 0),
    ("the word in a comment of a page", "index.html", "<!-- <style>.a{animation:a 1s infinite}</style> -->", 0),
    ("a script with a script tag of its own", "index.html", '<script src="/assets/site.js"></script>', 0),
    ("a script: a finite animation", "assets/site.js", "el.animate(frames, { duration: 240, fill: 'forwards' });", 0),
    ("a selector with a colon", "style.css", ".animation:hover { color: red; }", 0),
    ("data of a page, not code", "index.html",
     '<script type="application/ld+json">{"description": "an infinite list"}</script>', 0),
    ("a picture: SMIL three times", "assets/art/stars.svg",
     '<svg><animate attributeName="r" dur="2s" repeatCount="3"/></svg>', 0),
)

# (the case, a file of the site, a text put at its end). Read from the tree as it is: each must add one animation
# without end to what the gate finds there.
TREE_CASES = (
    ("web/style.css: a rule that pulses without end", "style.css", "\n.kq-x::after { animation: a 1s infinite; }\n"),
    ("web/assets/tokens.css: a token that carries it", "assets/tokens.css", "\n:root { --kq-x: a 1s infinite; }\n"),
    ("web/index.html: a <style> element", "index.html", "\n<style>.kq-x { animation: a 1s infinite; }</style>\n"),
    ("web/ar/index.html: a style attribute",
     "ar/index.html", '\n<i style="animation-iteration-count: infinite"></i>\n'),
    ("web/assets/live-online.js: an animation of a script",
     "assets/live-online.js", "\nline.animate([], { iterations: Infinity });\n"),
    ("web/assets/art/alpine-light.svg: SMIL without end",
     "assets/art/alpine-light.svg", '\n<!-- x --><animate attributeName="x" dur="9s" repeatCount="indefinite"/>\n'),
)


def self_test() -> int:
    failed = []
    for case, name, text, want in CASES:
        got = len(problems_in({name: text}))
        if got != want:
            failed.append(f"{case}: {got} found in {name}, {want} wanted")
    site = read_site()
    before = len(problems_in(site))
    for case, name, tail in TREE_CASES:
        if name not in site:
            failed.append(f"{case}: web/{name} is not there (the self-test has drifted)")
            continue
        got = len(problems_in({**site, name: site[name] + tail})) - before
        if got != 1:
            failed.append(f"{case}: {got} more found, 1 wanted")
    if failed:
        print("FAIL: check-site-animations.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-site-animations.py self-test, {len(CASES)} cases and {len(TREE_CASES)} in the tree "
          "as they should be")
    return 0


def main() -> int:
    if sys.argv[1:] == ["--self-test"]:
        return self_test()
    if sys.argv[1:]:
        print("usage: check-site-animations.py [--self-test]", file=sys.stderr)
        return 2
    site = read_site()
    problems = problems_in(site)
    if problems:
        print("FAIL: an animation of the site runs without end; let it run a number of times, then stand still:",
              file=sys.stderr)
        for problem in problems:
            print(f"  - web/{problem}", file=sys.stderr)
        return 1
    print(f"ok: no animation of the site runs without end ({len(site)} files of web/)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
