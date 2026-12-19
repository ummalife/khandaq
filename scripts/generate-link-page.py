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

    scripts/generate-link-page.py           # rewrite the list in web/link.html
    scripts/generate-link-page.py --check   # fail when web/link.html is not what this would write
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

BEGIN = "<!-- KHANDAQ-LINK-DOWNLOADS-BEGIN: written by scripts/generate-link-page.py, do not edit -->"
END = "<!-- KHANDAQ-LINK-DOWNLOADS-END -->"
INDENT = "        "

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


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    ap.add_argument("--check", action="store_true", help="fail when web/link.html is stale; write nothing")
    args = ap.parse_args()
    try:
        page = PAGE.read_text(encoding="utf-8")
        want = splice(page, render())
    except (GenerateError, OSError, KeyError, ValueError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1
    if args.check:
        if want != page:
            print("FAIL: the download list of web/link.html is not the home page's any more; "
                  "run scripts/generate-link-page.py", file=sys.stderr)
            return 1
        print("ok: web/link.html offers the home page's downloads, at the addresses of "
              "release-manifest.json")
        return 0
    if want != page:
        PAGE.write_text(want, encoding="utf-8")
        print("written: the download list of web/link.html")
    else:
        print("unchanged: web/link.html")
    return 0


if __name__ == "__main__":
    sys.exit(main())
