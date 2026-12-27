#!/usr/bin/env python3
"""The pictures of khandaq.org stay cheap to draw on a screen of any density.

KHANDAQ (inbox #251, 27.12.2026): the landscape of the home page's first band was an SVG of 337 KB with 1,054 shapes,
drawn by the stylesheet as a background stretched over the band. A browser draws such a picture again, every shape of
it, for each tile of the page it rasterizes, so its cost grows with the area and the density of the screen: in a
browser drawing the page as a phone of DPR 3 does, the landscape took about half of the raster time of a scroll, and
on a phone of that density the page was drawn in pieces while it scrolled. The landscape is drawn from raster copies
since (tools/site-art/build_vista.mjs).

What is read, with comments left out: every picture a stylesheet under web/ draws (a url() or a string of
image-set()), in its files and in the <style> elements and style attributes of the pages; and every picture a page
shows (<img> and <source> with src or srcset, <image>, <object>, <embed>). A picture is an SVG by its name or the type
of its data address, a raster picture likewise (PNG, WebP, JPEG, GIF); anything else, such as a font, is no picture.
  * an SVG holds at most 200 shapes (path, rect, circle, ellipse, line, polyline, polygon, text, image, use) and
    16 KB;
  * a raster picture holds at most 4 million pixels: decoded, 16 MB, about one screen of tiles of a phone at DPR 3.

    python3 scripts/check-site-raster-cost.py
    python3 scripts/check-site-raster-cost.py --self-test   # each rule must catch the case made for it
"""
from __future__ import annotations

import base64
import re
import struct
import sys
from pathlib import Path
from urllib.parse import unquote

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / "web"

SVG_MOST_SHAPES = 200
SVG_MOST_BYTES = 16 * 1024
RASTER_MOST_PIXELS = 4_000_000

CSS_COMMENT = re.compile(r"/\*.*?\*/", re.S)
HTML_COMMENT = re.compile(r"<!--.*?-->", re.S)
CSS_URL = re.compile(r"""url\(\s*(?:"(?P<dq>[^"]*)"|'(?P<sq>[^']*)'|(?P<bare>[^)\s]*))\s*\)""", re.I)
IMAGE_SET = re.compile(r"(?:-webkit-)?image-set\(", re.I)
CSS_STRING = re.compile(r""""(?P<dq>[^"]*)"|'(?P<sq>[^']*)'""")
STYLE_ELEMENT = re.compile(r"<style\b[^>]*>(?P<css>.*?)</style\s*>", re.S | re.I)
STYLE_ATTRIBUTE = re.compile(r"""\sstyle\s*=\s*(?:"(?P<dq>[^"]*)"|'(?P<sq>[^']*)')""", re.I)
# The elements of a page that show a picture, and the attributes that name it.
PAGE_PICTURE = re.compile(r"<(?P<tag>img|source|image|object|embed)\b(?P<attrs>[^>]*)>", re.I)
ATTRIBUTE = re.compile(r"""(?P<name>[\w:-]+)\s*=\s*(?:"(?P<dq>[^"]*)"|'(?P<sq>[^']*)'|(?P<bare>[^\s>]+))""")
PICTURE_ATTRIBUTES = {
    "img": ("src", "srcset"), "source": ("src", "srcset"), "image": ("href", "xlink:href"), "object": ("data",),
    "embed": ("src",),
}
SVG_SHAPE = re.compile(r"<(?:path|rect|circle|ellipse|line|polyline|polygon|text|image|use)\b", re.I)
SVG_TYPE = "image/svg+xml"
RASTER_NAMES = (".png", ".webp", ".jpg", ".jpeg", ".gif")
RASTER_TYPES = ("image/png", "image/webp", "image/jpeg", "image/gif")


def blank(pattern: re.Pattern[str], text: str) -> str:
    """The text with each match of the pattern turned to spaces, its line ends kept, so line numbers stay true."""
    return pattern.sub(lambda m: re.sub(r"[^\n]", " ", m.group(0)), text)


def line_of(text: str, offset: int, first_line: int) -> int:
    return first_line + text.count("\n", 0, offset)


def closing(text: str, start: int) -> int:
    """The offset just past the parenthesis that closes the one opened right before start."""
    depth = 1
    i = start
    while i < len(text) and depth:
        depth += {"(": 1, ")": -1}.get(text[i], 0)
        i += 1
    return i


def css_pictures(css: str, first_line: int = 1) -> list[tuple[int, str]]:
    """(line, address) of each picture a CSS text may draw: its url()s and the strings of its image-set()s."""
    css = blank(CSS_COMMENT, css)
    found = []
    for m in CSS_URL.finditer(css):
        address = next(g for g in (m.group("dq"), m.group("sq"), m.group("bare")) if g is not None)
        found.append((m.start(), address))
    for m in IMAGE_SET.finditer(css):
        inside = css[m.end():closing(css, m.end()) - 1]
        # The string of a type() too, which names no file of the site.
        for s in CSS_STRING.finditer(blank(CSS_URL, inside)):
            found.append((m.end() + s.start(), s.group("dq") if s.group("dq") is not None else s.group("sq")))
    return [(line_of(css, offset, first_line), address.strip()) for offset, address in sorted(found) if address.strip()]


def page_pictures(html: str) -> list[tuple[int, str]]:
    """(line, address) of each picture a page may draw: in its styles, and in its elements that show one."""
    html = blank(HTML_COMMENT, html)
    found = []
    for m in STYLE_ELEMENT.finditer(html):
        found += css_pictures(m.group("css"), line_of(html, m.start("css"), 1))
    for m in STYLE_ATTRIBUTE.finditer(html):
        group = "dq" if m.group("dq") is not None else "sq"
        found += css_pictures(m.group(group), line_of(html, m.start(group), 1))
    for m in PAGE_PICTURE.finditer(html):
        names = PICTURE_ATTRIBUTES[m.group("tag").lower()]
        for a in ATTRIBUTE.finditer(m.group("attrs")):
            name = a.group("name").lower()
            if name not in names:
                continue
            value = next(g for g in (a.group("dq"), a.group("sq"), a.group("bare")) if g is not None)
            for candidate in value.split(",") if name == "srcset" else [value]:
                if candidate.strip():
                    found.append((line_of(html, m.start(), 1), candidate.split()[0]))
    return found


def raster_size(data: bytes) -> tuple[int, int] | None:
    """The width and height of a PNG, WebP, JPEG or GIF from its header; None when the header does not give them."""
    if data[:8] == b"\x89PNG\r\n\x1a\n" and data[12:16] == b"IHDR" and len(data) >= 24:
        return struct.unpack(">II", data[16:24])
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP" and len(data) >= 30:
        chunk = data[12:16]
        if chunk == b"VP8 " and data[23:26] == b"\x9d\x01\x2a":
            width, height = struct.unpack("<HH", data[26:30])
            return width & 0x3FFF, height & 0x3FFF
        if chunk == b"VP8L" and data[20:21] == b"\x2f":
            bits = int.from_bytes(data[21:25], "little")
            return (bits & 0x3FFF) + 1, ((bits >> 14) & 0x3FFF) + 1
        if chunk == b"VP8X":
            return int.from_bytes(data[24:27], "little") + 1, int.from_bytes(data[27:30], "little") + 1
        return None
    if data[:6] in (b"GIF87a", b"GIF89a") and len(data) >= 10:
        return struct.unpack("<HH", data[6:10])
    if data[:2] == b"\xff\xd8":
        i = 2
        while i + 9 <= len(data):
            if data[i] != 0xFF:
                return None
            marker = data[i + 1]
            if marker in (0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF):
                height, width = struct.unpack(">HH", data[i + 5:i + 9])
                return width, height
            if marker == 0x01 or 0xD0 <= marker <= 0xD8:
                i += 2
                continue
            i += 2 + struct.unpack(">H", data[i + 2:i + 4])[0]
    return None


def load(address: str, base: str, files: dict[str, bytes]) -> tuple[str, str, bytes | None]:
    """The name under web/, the type of a data address ("" for a file) and the bytes of the picture an address names
    from the file base; None when it is not a file of the site."""
    if address.lower().startswith("data:"):
        head, _, body = address.partition(",")
        kind = head[5:].split(";")[0].strip().lower()
        try:
            data = base64.b64decode(body) if head.lower().endswith(";base64") else unquote(body).encode("utf-8")
        except ValueError:
            data = b""
        return f"a data address of {kind or 'no type'}", kind, data
    if re.match(r"^[a-z][\w+.-]*:|^//", address, re.I):
        # Another host: not drawn from the site, and other gates keep pictures of other hosts off its pages.
        return address, "", None
    path = unquote(address.split("#")[0].split("?")[0])
    parts = [] if path.startswith("/") else base.split("/")[:-1]
    for piece in path.split("/"):
        if piece == "..":
            if parts:
                parts.pop()
        elif piece not in ("", "."):
            parts.append(piece)
    name = "/".join(parts)
    return name, "", files.get(name)


def picture_problem(where: str, address: str, base: str, files: dict[str, bytes]) -> tuple[bool, str | None]:
    """Whether the address names a picture of the site, and what is wrong with it, if anything."""
    name, kind, data = load(address, base, files)
    if data is None:
        return False, None
    lowered = name.lower()
    if lowered.endswith(".svg") or kind == SVG_TYPE:
        shapes = len(SVG_SHAPE.findall(blank(HTML_COMMENT, data.decode("utf-8", errors="replace"))))
        if shapes > SVG_MOST_SHAPES or len(data) > SVG_MOST_BYTES:
            return True, (f"{where}: {name} is an SVG of {len(data)} bytes and {shapes} shapes, drawn again for every "
                          f"tile; at most {SVG_MOST_BYTES} bytes and {SVG_MOST_SHAPES} shapes")
        return True, None
    if lowered.endswith(RASTER_NAMES) or kind in RASTER_TYPES:
        size = raster_size(data)
        if size is None:
            return True, f"{where}: {name} is a picture whose size cannot be read"
        if size[0] * size[1] > RASTER_MOST_PIXELS:
            return True, (f"{where}: {name} is a picture of {size[0]} x {size[1]} pixels; "
                          f"at most {RASTER_MOST_PIXELS} pixels")
        return True, None
    return False, None


def check_site(files: dict[str, bytes]) -> tuple[list[str], int]:
    """Every picture too heavy to draw that the stylesheets and pages draw, by names relative to web/, and how many
    pictures of the site they draw in all."""
    problems = []
    pictures = 0
    for name in sorted(files):
        if name.endswith(".css"):
            found = css_pictures(files[name].decode("utf-8", errors="replace"))
        elif name.endswith(".html"):
            found = page_pictures(files[name].decode("utf-8", errors="replace"))
        else:
            continue
        for line, address in found:
            is_picture, problem = picture_problem(f"web/{name}:{line}", address, name, files)
            pictures += is_picture
            if problem:
                problems.append(problem)
    return problems, pictures


def read_site() -> dict[str, bytes]:
    return {path.relative_to(WEB).as_posix(): path.read_bytes() for path in WEB.rglob("*") if path.is_file()}


def png(width: int, height: int) -> bytes:
    """The head of a PNG of the size, enough for its size to be read."""
    return (b"\x89PNG\r\n\x1a\n" + struct.pack(">I", 13) + b"IHDR" +
            struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))


def webp_lossy(width: int, height: int) -> bytes:
    return (b"RIFF" + struct.pack("<I", 30) + b"WEBP" + b"VP8 " + struct.pack("<I", 18) + b"\x00\x00\x00\x9d\x01\x2a" +
            struct.pack("<HH", width, height))


def webp_lossless(width: int, height: int) -> bytes:
    return (b"RIFF" + struct.pack("<I", 30) + b"WEBP" + b"VP8L" + struct.pack("<I", 10) + b"\x2f" +
            ((width - 1) | ((height - 1) << 14)).to_bytes(4, "little") + b"\x00" * 5)


def webp_extended(width: int, height: int) -> bytes:
    return (b"RIFF" + struct.pack("<I", 30) + b"WEBP" + b"VP8X" + struct.pack("<I", 10) + b"\x10\x00\x00\x00" +
            (width - 1).to_bytes(3, "little") + (height - 1).to_bytes(3, "little"))


def jpeg(width: int, height: int) -> bytes:
    return (b"\xff\xd8\xff\xe0" + struct.pack(">H", 16) + b"JFIF\x00" + b"\x00" * 9 + b"\xff\xc0" +
            struct.pack(">HBHH", 17, 8, height, width) + b"\x03" + b"\x00" * 9)


def gif(width: int, height: int) -> bytes:
    return b"GIF89a" + struct.pack("<HH", width, height) + b"\x00" * 3


def svg(shapes: int, pad: int = 0) -> bytes:
    return ('<svg xmlns="http://www.w3.org/2000/svg">' + '<circle r="1"/>' * shapes + " " * pad + "</svg>").encode()


# (the case, its files, how many pictures too heavy to draw the gate must find).
CASES = (
    ("an SVG of 1,054 shapes as a background", {
        "style.css": b'.hero-vista { background: url("assets/art/v.svg") center / 100% 100% no-repeat; }',
        "assets/art/v.svg": svg(1054)}, 1),
    ("an SVG of 201 shapes", {"style.css": b".a { background-image: url(a.svg) }", "a.svg": svg(201)}, 1),
    ("an SVG of 200 shapes", {"style.css": b".a { background-image: url(a.svg) }", "a.svg": svg(200)}, 0),
    ("an SVG of 17 KB with few shapes", {"style.css": b".a { mask: url('m.svg') 0 0 / 40px repeat; }",
                                         "m.svg": svg(3, 17 * 1024)}, 1),
    ("an SVG named from a page's style attribute, from the root", {
        "ru/index.html": b'<div style="background:url(/assets/x.svg)"></div>', "assets/x.svg": svg(300)}, 1),
    ("an SVG in a <style> element of a page", {
        "index.html": b"<style>\n.b { border-image: url('assets/x.svg') 30 }\n</style>", "assets/x.svg": svg(300)}, 1),
    ("an SVG shown by an <img>", {"index.html": b'<p><img src="/assets/x.svg" alt=""></p>',
                                  "assets/x.svg": svg(300)}, 1),
    ("an SVG of image-set() as a string", {
        "style.css": b'.a { background-image: image-set("a.svg" 1x, "a.png" 2x); }', "a.svg": svg(300),
        "a.png": png(10, 10)}, 1),
    ("an SVG in a data address", {
        "style.css": (".a { background: url(\"data:image/svg+xml;base64," +
                      base64.b64encode(svg(300)).decode() + "\") }").encode()}, 1),
    ("an SVG named by one candidate of a srcset", {
        "index.html": b'<img srcset="/a.webp 400w, /b.svg 800w" alt="">', "a.webp": webp_lossy(400, 300),
        "b.svg": svg(300)}, 1),
    ("an SVG named from a stylesheet in a folder, a level up", {
        "assets/x.css": b".a { background: url(../art/a.svg) }", "art/a.svg": svg(300)}, 1),
    ("a PNG of 4.1 million pixels", {"style.css": b".a { background: url(a.png) }", "a.png": png(2050, 2000)}, 1),
    ("a WebP of image-set(), 3x, too large", {
        "style.css": b'.a { background-image: image-set(url("a.webp") type("image/webp") 2x, url("b.webp") 3x); }',
        "a.webp": webp_lossy(800, 1500), "b.webp": webp_extended(3000, 2000)}, 1),
    ("a lossless WebP of 3000 x 2000", {"style.css": b".a { background: url(a.webp) }",
                                        "a.webp": webp_lossless(3000, 2000)}, 1),
    ("a JPEG shown by a page, too large", {"index.html": b'<img src="big.jpg" alt="">',
                                           "big.jpg": jpeg(4000, 3000)}, 1),
    ("a GIF of 2100 x 2000", {"style.css": b".a { background: url(a.gif) }", "a.gif": gif(2100, 2000)}, 1),
    ("a PNG whose size cannot be read", {"style.css": b".a { background: url(a.png) }", "a.png": b"\x89PNG broken"}, 1),
    ("a WebP of 4 million pixels", {"style.css": b".a { background: url(a.webp) }",
                                    "a.webp": webp_lossy(2000, 2000)}, 0),
    ("small pictures of each kind", {
        "style.css": b".a { background: url(a.png), url(b.webp), url(c.webp), url(d.jpg), url(e.gif) }",
        "a.png": png(200, 200), "b.webp": webp_extended(1000, 1000), "c.webp": webp_lossless(1000, 1000),
        "d.jpg": jpeg(1000, 1000), "e.gif": gif(200, 200)}, 0),
    ("a font is no picture", {"style.css": b'@font-face { font-family: x; src: url("f.woff2") format("woff2"); }',
                              "f.woff2": b"\x00" * 40000}, 0),
    ("a picture named in a comment only", {"style.css": b"/* url(a.svg) */ .a { color: red; }", "a.svg": svg(500)}, 0),
    ("a picture of a page named in a comment only", {"index.html": b'<!-- <img src="a.svg"> -->',
                                                     "a.svg": svg(500)}, 0),
    ("a small SVG as a repeated mask", {"style.css": b".a::before { mask: url('k.svg') 0 0 / 64px repeat; }",
                                        "k.svg": svg(1)}, 0),
    ("a picture of another host named like one of the site", {
        "style.css": b".a { background: url(//assets/x.svg) }", "assets/x.svg": svg(300)}, 0),
)

# (the case, a file of the site, a text put at its end, and a picture added to the site). Read from the tree as it
# is: each must add one picture too heavy to draw to what the gate finds there.
TREE_CASES = (
    ("web/style.css: the landscape as an SVG again", "style.css",
     '\n.hero-vista { background-image: url("assets/art/kq-x.svg"); }\n', ("assets/art/kq-x.svg", svg(1054))),
    ("web/assets/link.css: a raster background of 5 million pixels", "assets/link.css",
     "\n.kq-x { background: url(art/kq-x.webp) }\n", ("assets/art/kq-x.webp", webp_extended(2500, 2000))),
    ("web/ru/index.html: an SVG shown by an <img>", "ru/index.html",
     '\n<img src="/assets/art/kq-x.svg" alt="">\n', ("assets/art/kq-x.svg", svg(300))),
)


def self_test() -> int:
    failed = []
    for case, files, want in CASES:
        got = len(check_site(files)[0])
        if got != want:
            failed.append(f"{case}: {got} found, {want} wanted")
    site = read_site()
    before = len(check_site(site)[0])
    for case, name, tail, (picture, data) in TREE_CASES:
        if name not in site:
            failed.append(f"{case}: web/{name} is not there (the self-test has drifted)")
            continue
        got = len(check_site({**site, name: site[name] + tail.encode(), picture: data})[0]) - before
        if got != 1:
            failed.append(f"{case}: {got} more found, 1 wanted")
    if failed:
        print("FAIL: check-site-raster-cost.py self-test:", file=sys.stderr)
        for line in failed:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-site-raster-cost.py self-test, {len(CASES)} cases and {len(TREE_CASES)} in the tree "
          "as they should be")
    return 0


def main() -> int:
    if sys.argv[1:] == ["--self-test"]:
        return self_test()
    if sys.argv[1:]:
        print("usage: check-site-raster-cost.py [--self-test]", file=sys.stderr)
        return 2
    problems, pictures = check_site(read_site())
    if problems:
        print("FAIL: a picture of the site is too heavy to draw on every tile of a dense screen:", file=sys.stderr)
        for line in problems:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: the stylesheets and pages draw {pictures} pictures of the site, each light enough for any screen")
    return 0


if __name__ == "__main__":
    sys.exit(main())
