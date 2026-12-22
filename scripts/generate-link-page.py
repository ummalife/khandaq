#!/usr/bin/env python3
"""Write the download list of the invitation page from the home page's download section.

KHANDAQ (links, task 11). web/link.html, the page every https://khandaq.org/<kind>#<body> link
opens when the app does not (docs/LINKS.md section 11), offers the same downloads as the home page:
the same rows, the same store addresses, the same GitHub release. Copied by hand they would drift the
way the version numbers once did (scripts/check-release-metadata.py), and on this page a stale
address is an invitation that installs nothing. So the list between the KHANDAQ-LINK-DOWNLOADS
markers of web/link.html is written here, from:

  * the #download rows of web/ru/index.html (the page's own text) and web/index.html (data-en);
  * web/release-manifest.json: the Play package and the release the desktop files come from.

KHANDAQ (SYS-07, 14.12.2026): the Android row links the APK khandaq.org publishes for phones without
Google Play (/downloads/khandaq-android.apk, scripts/site_apk.py) beside the Play listing. It is not a
file of the GitHub release list, and a press on it copies the invitation as a download on a computer
does: an install from it has no Play referrer to carry the link.

The home page turns a desktop button into its GitHub release address with an inline script
(var release, the list of files). The invitation page runs no inline script but the theme bootstrap,
so the address is resolved here, from the same tag and the same list, and both are checked against
the manifest first. Nothing reaches the page that is not one of: the Play listing of the manifest's
package, the manifest's App Store page (ios.appStore.url), a file of the release named in the home
page's list, the site's APK, or the /downloads/ mirror of this site. web/assets/link.js must name the same
Play package.

KHANDAQ (task 46, 22.12.2026): a link preview of its own for each kind of link in
tools/link-preview/previews.json. A crawler reads the page at /<kind> and never the part after #, so
the preview can only say what kind of link it is. web/link-<kind>.html is web/link.html with the
download list above and, between the KHANDAQ-LINK-PREVIEW markers, the title, the description and
the picture of that kind (summary_large_image: a JPEG of 1200 by 630 that
tools/link-preview/render-cards.mjs draws). nginx serves it at /<kind>, and link.html at every other
letter. No tag that names an address (og:url, rel=canonical, twitter:url, al:*): a service that takes
one as the link's address would drop the part after #, the key itself. The width and the height the
tags give are read from the picture.

    scripts/generate-link-page.py           # rewrite the list in web/link.html, then web/link-<kind>.html
    scripts/generate-link-page.py --check   # fail when any of them is not what this would write
"""
from __future__ import annotations

import argparse
import html
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import site_apk  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / "web"
PAGE = WEB / "link.html"
HOME_EN = WEB / "index.html"
HOME_RU = WEB / "ru" / "index.html"
MANIFEST = WEB / "release-manifest.json"
LINK_JS = WEB / "assets" / "link.js"
PREVIEWS = ROOT / "tools" / "link-preview" / "previews.json"

BEGIN = "<!-- KHANDAQ-LINK-DOWNLOADS-BEGIN: written by scripts/generate-link-page.py, do not edit -->"
END = "<!-- KHANDAQ-LINK-DOWNLOADS-END -->"
INDENT = "        "
PREVIEW_BEGIN = ("<!-- KHANDAQ-LINK-PREVIEW-BEGIN: what a crawler shows of a link; web/link-<kind>.html carries "
                 "its kind's, written by scripts/generate-link-page.py -->")
PREVIEW_END = "<!-- KHANDAQ-LINK-PREVIEW-END -->"
PREVIEW_INDENT = "  "
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
# The markers of a JPEG that start a frame and give its size: SOF0 to SOF15 but DHT, JPG and DAC.
JPEG_FRAMES = set(range(0xC0, 0xD0)) - {0xC4, 0xC8, 0xCC}

PLATFORMS = ("android", "ios", "windows", "macos", "linux")
# A press on these copies the invitation for the app's "Paste" after the install (LINKS.md 9.2).
COPY_ON_INSTALL = ("ios", "windows", "macos", "linux")
GITHUB_RELEASE = "https://github.com/ummalife/khandaq/releases/download/{tag}/{name}"
PLAY_PREFIX = "https://play.google.com/store/apps/details?id="
SITE_APK = "/downloads/" + site_apk.NAME
MIRROR_FILE = re.compile(r"/downloads/([A-Za-z0-9._-]+)")

ROW = re.compile(r'<li class="dl-row"([^>]*)>(.*?)</li>', re.S)
ATTR = re.compile(r'([a-z][a-z0-9-]*)(?:="([^"]*)")?')
ANCHOR = re.compile(r"<a\s([^>]*)>(.*?)</a>", re.S)


class GenerateError(Exception):
    pass


def text_of(fragment: str) -> str:
    """The visible text of a piece of markup: tags dropped, entities read, spaces collapsed."""
    plain = html.unescape(re.sub(r"<[^>]+>", "", fragment))
    return re.sub(r"[ \t\r\n]+", " ", plain).strip()


def attrs_of(source: str) -> dict[str, str]:
    return {m.group(1): html.unescape(m.group(2) or "") for m in ATTR.finditer(source)}


def download_rows(path: Path) -> list[dict]:
    """The rows of the #download list of one home page, as data."""
    source = path.read_text(encoding="utf-8")
    section = re.search(r'<ul class="dl-list" data-dl-list>(.*?)</ul>', source, re.S)
    if not section:
        raise GenerateError(f"{path.relative_to(ROOT)}: no <ul class=\"dl-list\" data-dl-list>: the home page "
                            f"changed shape, update this generator with it")
    rows = []
    for m in ROW.finditer(section.group(1)):
        attrs, body = attrs_of(m.group(1)), m.group(2)
        info = re.search(r'<div class="dl-info">(.*?)</div>', body, re.S)
        actions = re.search(r'<div class="dl-actions">(.*?)</div>', body, re.S)
        if not info or not actions:
            raise GenerateError(f"{path.relative_to(ROOT)}: the {attrs.get('data-platform')} row has no "
                                f"dl-info or dl-actions")
        paragraphs = re.findall(r"<p>(.*?)</p>", info.group(1), re.S)
        heading = re.search(r"<h3>(.*?)</h3>", info.group(1), re.S)
        meta = re.search(r'<span class="meta">(.*?)</span>', info.group(1), re.S)
        yours = re.search(r'<p class="dl-yours"[^>]*>(.*?)</p>', info.group(1), re.S)
        if len(paragraphs) != 1 or not heading or not meta or not yours:
            raise GenerateError(f"{path.relative_to(ROOT)}: the {attrs.get('data-platform')} row does not "
                                f"have one description, a heading, a meta line and the 'your device' line")
        links = []
        for a in ANCHOR.finditer(actions.group(1)):
            a_attrs = attrs_of(a.group(1))
            links.append({
                "class": a_attrs.get("class", ""),
                "href": a_attrs.get("href", ""),
                "asset": a_attrs.get("data-asset"),
                "primary": "data-primary" in a_attrs,
                "label": text_of(a.group(2)),
            })
        rows.append({
            "platform": attrs.get("data-platform", ""),
            "cta": text_of(attrs.get("data-cta", "")),
            "choose": attrs.get("data-cta-href", "").startswith("#"),
            "yours": text_of(yours.group(1)),
            "heading": text_of(heading.group(1)),
            "text": text_of(paragraphs[0]),
            "meta": text_of(meta.group(1)),
            "links": links,
        })
    return rows


def release_script(path: Path) -> tuple[str, list[str]]:
    """The release tag and the list of files of the inline script that stamps the home page."""
    source = path.read_text(encoding="utf-8")
    tag = re.search(r"var release = '(v[0-9.]+)';", source)
    files = re.search(r"var files = \[(.*?)\];", source, re.S)
    if not tag or not files:
        raise GenerateError(f"{path.relative_to(ROOT)}: the release script (var release, var files) is gone")
    return tag.group(1), re.findall(r"'([^']+)'", files.group(1))


def resolve(link: dict, tag: str, files: list[str], package: str, where: str, app_store: str) -> tuple[str, str]:
    """(the address the page links, what it is: play, appstore, release, apk, mirror)."""
    href, asset = link["href"], link["asset"]
    if asset is not None:
        if asset not in files:
            raise GenerateError(f"{where}: data-asset {asset!r} is not in the home page's list of release files")
        return GITHUB_RELEASE.format(tag=tag, name=asset), "release"
    if href.startswith(PLAY_PREFIX):
        if href != PLAY_PREFIX + package:
            raise GenerateError(f"{where}: {href} is not the Play listing of {package} (release-manifest.json)")
        return href, "play"
    if href == app_store:
        return href, "appstore"
    if href == "/downloads/":
        return href, "mirror"
    if href == SITE_APK:
        return href, "apk"
    mirror = MIRROR_FILE.fullmatch(href)
    if mirror and mirror.group(1) in files:
        return href, "mirror"
    raise GenerateError(f"{where}: {href!r} is none of the addresses the invitation page may link")


def attr(value: str) -> str:
    return html.escape(value, quote=True).replace("\u00a0", "&nbsp;")


def content(value: str) -> str:
    return html.escape(value, quote=False).replace("\u00a0", "&nbsp;")


def render() -> str:
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    package = manifest["android"]["applicationId"]
    tag = manifest["desktop"]["releaseTag"]
    app_store = manifest["ios"]["appStore"]["url"]
    en_rows, ru_rows = download_rows(HOME_EN), download_rows(HOME_RU)
    for path in (HOME_EN, HOME_RU):
        page_tag, _ = release_script(path)
        if page_tag != tag:
            raise GenerateError(f"{path.relative_to(ROOT)} stamps {page_tag}, release-manifest.json says {tag}")
    _, files = release_script(HOME_EN)
    if release_script(HOME_RU)[1] != files:
        raise GenerateError("the two home pages list different release files")
    if tuple(r["platform"] for r in en_rows) != PLATFORMS or tuple(r["platform"] for r in ru_rows) != PLATFORMS:
        raise GenerateError(f"the home pages' download rows are not {', '.join(PLATFORMS)} in this order")
    js = LINK_JS.read_text(encoding="utf-8")
    if f"var ANDROID_PACKAGE = '{package}';" not in js:
        raise GenerateError(f"web/assets/link.js does not name the Play package {package} of release-manifest.json")

    lines = [BEGIN, '<ul class="dl-list" data-dl-list>']
    for en, ru in zip(en_rows, ru_rows):
        platform = en["platform"]
        if len(en["links"]) != len(ru["links"]):
            raise GenerateError(f"the {platform} rows of the two home pages have different buttons")
        row_attrs = [f'class="dl-row"', f'data-platform="{platform}"', f'data-cta="{attr(ru["cta"])}"',
                     f'data-cta-en="{attr(en["cta"])}"']
        if en["choose"] or ru["choose"]:
            row_attrs.append("data-choose")
        lines += [
            f"  <li {' '.join(row_attrs)}>",
            '    <div class="dl-info">',
            f'      <p class="dl-yours" hidden data-en="{attr(en["yours"])}">{content(ru["yours"])}</p>',
            f'      <h3 data-en="{attr(en["heading"])}">{content(ru["heading"])}</h3>',
            f'      <p data-en="{attr(en["text"])}">{content(ru["text"])}</p>',
            f'      <span class="meta" data-en="{attr(en["meta"])}">{content(ru["meta"])}</span>',
            "    </div>",
            '    <div class="dl-actions">',
        ]
        for index, (en_link, ru_link) in enumerate(zip(en["links"], ru["links"])):
            where = f"the {platform} row, button {index + 1}"
            same = ("class", "href", "asset", "primary")
            # The Russian home page links its own mirror page (19.12.2026); the files are the same ones.
            ru_link = {**ru_link, "href": "/downloads/" if ru_link["href"] == "/ru/downloads/" else ru_link["href"]}
            if any(en_link[key] != ru_link[key] for key in same):
                raise GenerateError(f"{where}: the English and Russian home pages disagree on it")
            href, what = resolve(en_link, tag, files, package, where, app_store)
            extra = []
            if en_link["primary"]:
                extra.append("data-primary")
            if what == "play":
                extra.append('data-store="play"')
            # Every button that installs or downloads; the mirror's folder is only a list of files. The site's APK
            # too: an install from it has no Play referrer to carry the link.
            if (platform in COPY_ON_INSTALL and href != "/downloads/") or what == "apk":
                extra.append("data-install")
            parts = [f'class="{attr(en_link["class"])}"', f'href="{attr(href)}"', *extra,
                     f'data-en="{attr(en_link["label"])}"']
            lines.append(f"      <a {' '.join(parts)}>{content(ru_link['label'])}</a>")
        lines += ["    </div>", "  </li>"]
    lines += ["</ul>", END]
    return "\n".join(INDENT + line for line in lines)


def splice(page: str, block: str) -> str:
    begin = page.find(BEGIN)
    end = page.find(END)
    if begin == -1 or end == -1 or end < begin:
        raise GenerateError("web/link.html has no KHANDAQ-LINK-DOWNLOADS markers")
    line_start = page.rfind("\n", 0, begin) + 1
    return page[:line_start] + block + page[end + len(END):]


def image_size(path: Path) -> tuple[str, int, int]:
    """(type, width, height) of a PNG or a JPEG, as its own header gives them."""
    data = path.read_bytes()
    if data[:8] == PNG_SIGNATURE and data[12:16] == b"IHDR" and len(data) >= 24:
        return "image/png", int.from_bytes(data[16:20], "big"), int.from_bytes(data[20:24], "big")
    if data[:2] == b"\xff\xd8":
        at = 2
        while at + 9 <= len(data) and data[at] == 0xFF:
            marker = data[at + 1]
            if marker == 0xFF:
                at += 1
                continue
            if 0xD0 <= marker <= 0xD9 or marker == 0x01:
                at += 2
                continue
            if marker in JPEG_FRAMES:
                return ("image/jpeg", int.from_bytes(data[at + 7:at + 9], "big"),
                        int.from_bytes(data[at + 5:at + 7], "big"))
            at += 2 + int.from_bytes(data[at + 2:at + 4], "big")
    raise GenerateError(f"{path.relative_to(ROOT)} is neither a PNG nor a JPEG whose size can be read")


def previews() -> dict:
    data = json.loads(PREVIEWS.read_text(encoding="utf-8"))
    for kind, preview in data["kinds"].items():
        if not re.fullmatch(r"[a-z]", kind):
            raise GenerateError(f"tools/link-preview/previews.json: {kind!r} is not a kind of link (one lower-case letter)")
        if not re.fullmatch(r"/assets/og/[a-z0-9-]+\.(?:jpg|png)", preview["image"]):
            raise GenerateError(f"tools/link-preview/previews.json: the picture of {kind}, {preview['image']!r}, "
                                f"is not a JPEG or a PNG of /assets/og/ with a plain name")
    return data


def preview_block(kind: str, data: dict) -> str:
    """The head of web/link-<kind>.html between the preview markers."""
    preview = data["kinds"][kind]
    path = WEB / preview["image"].lstrip("/")
    if not path.is_file():
        raise GenerateError(f"no {path.relative_to(ROOT)}: draw it with tools/link-preview/render-cards.mjs")
    mime, width, height = image_size(path)
    image = data["origin"] + preview["image"]
    title, description, alt = preview["title"], preview["description"], preview["imageAlt"]
    lines = [
        PREVIEW_BEGIN,
        f"<title>{content(title)}</title>",
        f'<meta name="description" content="{attr(description)}">',
        "",
        '<meta property="og:type" content="website">',
        f'<meta property="og:title" content="{attr(title)}">',
        f'<meta property="og:description" content="{attr(description)}">',
        f'<meta property="og:image" content="{attr(image)}">',
        f'<meta property="og:image:type" content="{mime}">',
        f'<meta property="og:image:width" content="{width}">',
        f'<meta property="og:image:height" content="{height}">',
        f'<meta property="og:image:alt" content="{attr(alt)}">',
        f'<meta property="og:site_name" content="{attr(data["siteName"])}">',
        '<meta property="og:locale" content="ru_RU">',
        '<meta property="og:locale:alternate" content="en_US">',
        '<meta name="twitter:card" content="summary_large_image">',
        f'<meta name="twitter:title" content="{attr(title)}">',
        f'<meta name="twitter:description" content="{attr(description)}">',
        f'<meta name="twitter:image" content="{attr(image)}">',
        f'<meta name="twitter:image:alt" content="{attr(alt)}">',
        PREVIEW_END,
    ]
    return "\n".join(PREVIEW_INDENT + line if line else "" for line in lines)


def splice_preview(page: str, block: str) -> str:
    begin = page.find(PREVIEW_BEGIN)
    end = page.find(PREVIEW_END)
    if begin == -1 or end == -1 or end < begin or page.count(PREVIEW_BEGIN) != 1 or page.count(PREVIEW_END) != 1:
        raise GenerateError("web/link.html has no single pair of KHANDAQ-LINK-PREVIEW markers")
    line_start = page.rfind("\n", 0, begin) + 1
    return page[:line_start] + block + page[end + len(PREVIEW_END):]


def pages() -> dict[Path, str]:
    """Every page this writes, as it would write it: web/link.html, then web/link-<kind>.html."""
    link = splice(PAGE.read_text(encoding="utf-8"), render())
    data = previews()
    out = {PAGE: link}
    for kind in sorted(data["kinds"]):
        out[WEB / f"link-{kind}.html"] = splice_preview(link, preview_block(kind, data))
    # A page of a kind that has no preview any more would still be served at /<kind>.
    for stray in sorted(WEB.glob("link-*.html")):
        if stray not in out:
            raise GenerateError(f"{stray.relative_to(ROOT)} is the page of no kind in tools/link-preview/previews.json: "
                                f"remove it, or nginx goes on serving it")
    return out


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    ap.add_argument("--check", action="store_true",
                    help="fail when web/link.html or a web/link-<kind>.html is stale; write nothing")
    args = ap.parse_args()
    try:
        wanted = pages()
    except (GenerateError, OSError, KeyError, ValueError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1
    stale = [path for path, want in wanted.items()
             if not path.is_file() or path.read_text(encoding="utf-8") != want]
    if args.check:
        if stale:
            names = ", ".join(path.relative_to(ROOT).as_posix() for path in stale)
            print(f"FAIL: not what the home page's downloads and tools/link-preview/previews.json give any more: "
                  f"{names}; run scripts/generate-link-page.py", file=sys.stderr)
            return 1
        print("ok: web/link.html offers the home page's downloads, at the addresses of release-manifest.json, "
              f"and {len(wanted) - 1} kinds have their own preview: "
              + ", ".join(path.name for path in wanted if path != PAGE))
        return 0
    for path, want in wanted.items():
        if path in stale:
            # newline: the bytes git holds on every machine; Windows would write CRLF and the server would serve it.
            path.write_text(want, encoding="utf-8", newline="\n")
            print(f"written: {path.relative_to(ROOT).as_posix()}")
        else:
            print(f"unchanged: {path.relative_to(ROOT).as_posix()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
