#!/usr/bin/env python3
"""Generate (and verify) the nginx security-header baseline for khandaq.org.

KHANDAQ (re-audit 2026-08-22, W-01). The versioned nginx snippet set nosniff/X-Frame-Options/
Referrer-Policy on some locations and nothing on the rest, and the rest of the baseline — CSP,
HSTS, Permissions-Policy — lived only in a hand-edited server block on the host. Controls that
exist only on a server are controls that vanish the next time the server is rebuilt, and nothing
notices. So the whole baseline is generated here, committed, and checked after every deploy.

The CSP is hash-based, not 'unsafe-inline'. The pages carry a handful of inline <script> blocks
(the theme bootstrap has to run before first paint or the page flashes white) and privacy.html
carries its own <style>. Each one is hashed and named explicitly, which means an edit to any of
them changes the hash — and `--check` then fails in CI rather than the script being silently
blocked in the browser after deploy.

KHANDAQ (SEO, 2026-11-13). A <script> whose type is a data format is not hashed. The browser never
runs such a data block, and the CSP never sees it: HTML stops preparing the element as soon as the
type is not a script type, before the policy check. The JSON-LD that describes the app to search
engines is one, and a hash for it would only add a source to script-src that nothing executes. It
still has to be the data it claims to be, so a block that does not parse as JSON fails here.
scripts/verify-site-deploy.py makes the same exemption when it checks the served pages.

KHANDAQ (links, task 11). The invitation page, web/link.html, gets a snippet of its own,
infra/nginx/khandaq-link-security-headers.conf (docs/LINKS.md section 11.3). The link it reads is the
address of a person or a group, so the page loads no statistics and its policy has no third-party
host at all: script-src is 'self' and the page's own inline hash, connect-src 'self'. Trusted Types
are required, so no string can become markup or code there even by mistake. Referrer-Policy is
no-referrer, X-Robots-Tag noindex. The rest of the baseline is the site's. The page is hashed only
into its own snippet, since it is served with no other. KHANDAQ (task 46): so is each copy of it with
a link preview of its own kind, web/link-<kind>.html (scripts/generate-link-page.py), served at /<kind>.

KHANDAQ (task 46). The pictures of those previews, web/assets/og/, are there for other sites and apps to
show, so infra/nginx/khandaq-og-security-headers.conf gives them the site's headers but one:
Cross-Origin-Resource-Policy is cross-origin. The rest of /assets/ stays same-origin.

    scripts/generate-security-headers.py           # write the three snippets
    scripts/generate-security-headers.py --check   # fail if any committed file is stale
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / "web"
OUT = ROOT / "infra" / "nginx" / "khandaq-security-headers.conf"
LINK_OUT = ROOT / "infra" / "nginx" / "khandaq-link-security-headers.conf"
OG_OUT = ROOT / "infra" / "nginx" / "khandaq-og-security-headers.conf"
SAME_ORIGIN = "add_header Cross-Origin-Resource-Policy same-origin always;"
CROSS_ORIGIN = "add_header Cross-Origin-Resource-Policy cross-origin always;"
LINK_PAGE = WEB / "link.html"


def link_pages() -> list[Path]:
    """The invitation page and its copy for each kind with a preview of its own (web/link-<kind>.html)."""
    return [LINK_PAGE, *sorted(WEB.glob("link-?.html"))]


# Script types that only carry data. Kept to the one the site uses: any other type is still hashed,
# which costs nothing if it turns out to be data too.
# KHANDAQ (task 25): application/json too, the words a page in a generated language gives its scripts
# (scripts/build-site-languages.py, id="kq-text").
DATA_SCRIPT_TYPES = ("application/ld+json", "application/json")
SCRIPT_TYPE = re.compile(r"(?:^|\s)type\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s\"'>]+))", re.I)


def data_script_type(attrs: str) -> str | None:
    """The type of a <script> that only carries data, or None for one the browser would run."""
    m = SCRIPT_TYPE.search(attrs)
    if not m:
        return None
    value = next(group for group in m.groups() if group is not None).strip().lower()
    return value if value in DATA_SCRIPT_TYPES else None

# KHANDAQ (re-review 2026-08-22, KQ-09): includeSubDomains, after actually inventorying them.
#
# The previous value left it off because the subdomain list was not established. It is now: DNS has
# exactly three names — khandaq.org, push.khandaq.org and mail.khandaq.org — there is no wildcard
# record, each holds its own valid certificate, and all three already answer :80 with a 301 to
# https. So the directive describes what is already true rather than imposing something new, which
# is the only safe way to turn it on.
#
# Still NOT preload. That is a submission to a list baked into browser binaries and is effectively
# irreversible; it deserves a separate decision made on operational readiness, not a side effect of
# closing a finding.
HSTS = "max-age=31536000; includeSubDomains"

# KHANDAQ (visit statistics, 2026-11-13): Yandex Metrica and Google Analytics, which
# web/assets/visit-stats.js loads only after the visitor accepts (privacy policy, "This website").
# Before that, and after a decline, no page loads anything from these hosts; the policy only permits
# what the counters need once they run: their tags, their hits and their pixels, nothing more.
# Deliberately absent: frame-src (so it stays 'none' through default-src) and yandex.ru. Those are
# what Metrica's cookie matching with Yandex's advertising uses, an <img> from yandex.ru/an/mapuid/
# and a frame from mc.yandex.com, and both are meant to be refused.
STATS_SCRIPT_SRC = ("https://mc.yandex.ru", "https://www.googletagmanager.com")
STATS_IMG_SRC = ("https://mc.yandex.ru", "https://mc.yandex.com", "https://*.google-analytics.com",
                 "https://*.googletagmanager.com")
STATS_CONNECT_SRC = ("https://mc.yandex.ru", "https://mc.yandex.com", "https://*.google-analytics.com",
                     "https://*.analytics.google.com", "https://*.googletagmanager.com")

PERMISSIONS_POLICY = ", ".join(
    f"{feature}=()"
    for feature in (
        "accelerometer", "autoplay", "camera", "display-capture", "encrypted-media",
        "fullscreen", "geolocation", "gyroscope", "magnetometer", "microphone",
        "midi", "payment", "picture-in-picture", "publickey-credentials-get",
        "screen-wake-lock", "usb", "xr-spatial-tracking",
    )
)


def sha256_csp(text: str) -> str:
    return "'sha256-" + base64.b64encode(hashlib.sha256(text.encode("utf-8")).digest()).decode() + "'"


def site_pages() -> list[Path]:
    # KHANDAQ (redesign E23, 2026-11-11): the Russian pages under web/ru/ are served with the same
    # header and carry the same kinds of inline block, so they are hashed exactly like the top level.
    # KHANDAQ (links, task 11): the invitation page is not among them; it has a snippet of its own.
    # KHANDAQ (task 25): so are the pages of every generated language (scripts/build-site-languages.py),
    # whose data blocks for the scripts are JSON and so not hashed, like the home page's structured data.
    languages = [lang["code"] for lang in json.loads((ROOT / "tools" / "site-i18n" / "languages.json")
                                                     .read_text(encoding="utf-8"))["languages"] if lang["code"] != "en"]
    pages = sorted(WEB.glob("*.html"))
    for code in languages:
        pages += sorted((WEB / code).rglob("*.html"))
    return [page for page in pages if page not in link_pages()]


def inline_hashes(pages: list[Path]) -> tuple[list[str], list[str], list[str], list[str]]:
    """Hash every inline <script> and <style> across the given pages.

    Returns (script hashes, style hashes, provenance lines for the file header, data blocks that
    were left unhashed).
    """
    scripts: list[str] = []
    styles: list[str] = []
    notes: list[str] = []
    data_blocks: list[str] = []
    for page in pages:
        name = page.relative_to(WEB).as_posix()
        html = page.read_text(encoding="utf-8")
        for tag, bucket in (("script", scripts), ("style", styles)):
            # Only blocks with a body: <script src=...> loads a file and is covered by 'self'.
            for m in re.finditer(rf"<{tag}\b([^>]*)>(.*?)</{tag}>", html, re.S | re.I):
                attrs, body = m.group(1), m.group(2)
                if re.search(r"\bsrc\s*=", attrs, re.I):
                    continue
                if not body.strip():
                    continue
                line = html[: m.start()].count("\n") + 1
                kind = data_script_type(attrs) if tag == "script" else None
                if kind:
                    try:
                        json.loads(body)
                    except ValueError as exc:
                        raise SystemExit(
                            f"ERROR: {name}:{line}: <script type=\"{kind}\"> is not valid JSON ({exc}). "
                            f"It is left out of the CSP because it is data, so it must parse as data."
                        )
                    data_blocks.append(f"#   {name}:{line}  <script type=\"{kind}\">")
                    continue
                h = sha256_csp(body)
                if h not in bucket:
                    bucket.append(h)
                notes.append(f"#   {name}:{line}  <{tag}>  {h}")
        # An inline style="" attribute cannot be hashed — it would force 'unsafe-inline' back into
        # style-src (style-src-attr is not carried by every supported browser). They were moved into
        # the stylesheets; this keeps them from creeping back.
        if re.search(r"<[^>]+\sstyle\s*=", html):
            raise SystemExit(
                f"ОШИБКА: {name} содержит инлайновый атрибут style= — он не хешируется и "
                f"потребовал бы 'unsafe-inline' в style-src. Перенесите объявление в CSS."
            )
    return scripts, styles, notes, data_blocks


def render() -> str:
    scripts, styles, notes, data_blocks = inline_hashes(site_pages())
    csp = "; ".join([
        "default-src 'none'",
        "script-src 'self' " + " ".join([*STATS_SCRIPT_SRC, *scripts]),
        "style-src 'self' " + " ".join(styles),
        "img-src 'self' " + " ".join(STATS_IMG_SRC),
        "font-src 'self'",
        # changelog.html fetches /changelog.json; the only other traffic is the visit statistics,
        # and only once the visitor has accepted them.
        "connect-src 'self' " + " ".join(STATS_CONNECT_SRC),
        "base-uri 'none'",
        "form-action 'none'",
        # KQ-09: 'none', not 'self'. Nothing on this site embeds any other part of it, so same-origin
        # framing was permission granted for a use case that does not exist.
        "frame-ancestors 'none'",
        "object-src 'none'",
        "upgrade-insecure-requests",
    ])
    body = [
        "# Generated by scripts/generate-security-headers.py — do not edit by hand.",
        "# Re-run the generator after touching any inline <script>/<style> in web/*.html;",
        "# scripts/check-security-headers.py fails the build when this file is stale.",
        "#",
        "# Included from EVERY location block. nginx's add_header does not merge: a location that",
        "# sets one header of its own drops every header inherited from the server level, so a",
        "# baseline declared once at the top would silently disappear on exactly the locations that",
        "# customise caching — which is most of them.",
        "#",
        "# The Yandex and Google hosts in script-src, img-src and connect-src serve the visit statistics,",
        "# which web/assets/visit-stats.js loads only after the visitor accepts them. No frame-src and no",
        "# yandex.ru: Metrica's cookie matching with Yandex's advertising is refused on purpose.",
        "#",
        "# Hashed inline blocks:",
        *notes,
        *(["#", "# Inline data blocks, never executed and so not hashed:", *data_blocks] if data_blocks else []),
        "",
        f'add_header Content-Security-Policy "{csp}" always;',
        f'add_header Strict-Transport-Security "{HSTS}" always;',
        "add_header X-Content-Type-Options nosniff always;",
        "add_header X-Frame-Options DENY always;",
        'add_header Referrer-Policy "strict-origin-when-cross-origin" always;',
        f'add_header Permissions-Policy "{PERMISSIONS_POLICY}" always;',
        "add_header Cross-Origin-Opener-Policy same-origin always;",
        SAME_ORIGIN,
        "",
    ]
    return "\n".join(body)


def render_og() -> str:
    """KHANDAQ (task 46): the headers of the pictures of link previews, web/assets/og/ (docs/LINKS.md
    section 11.4). The site's, but Cross-Origin-Resource-Policy is cross-origin: other sites and apps
    show these pictures, and a browser shows one from another origin only when it says so."""
    site = render()
    headers = site[site.index("\nadd_header ") + 1:]
    if headers.count(SAME_ORIGIN) != 1:
        raise SystemExit("ERROR: the site's headers do not carry one Cross-Origin-Resource-Policy same-origin")
    body = [
        "# Generated by scripts/generate-security-headers.py: do not edit by hand.",
        "# The pictures of link previews, web/assets/og/, served at /assets/og/ (docs/LINKS.md section 11.4).",
        "# Included from that location instead of khandaq-security-headers.conf: nginx's add_header does",
        "# not merge. The site's headers but one: Cross-Origin-Resource-Policy is cross-origin, since these",
        "# pictures are there for other sites and apps to show. The rest of /assets/ stays same-origin.",
        "",
        "",
    ]
    return "\n".join(body) + headers.replace(SAME_ORIGIN, CROSS_ORIGIN)


def render_link() -> str:
    """The headers of the invitation page (docs/LINKS.md section 11.3)."""
    scripts, styles, notes, data_blocks = inline_hashes(link_pages())
    if data_blocks:
        raise SystemExit(f"ERROR: an invitation page carries a data <script>, which it has no use for: {data_blocks}")
    csp = "; ".join([
        "default-src 'none'",
        "script-src 'self' " + " ".join(scripts),
        "style-src 'self' " + " ".join(styles),
        "img-src 'self'",
        "font-src 'self'",
        "connect-src 'self'",
        # KHANDAQ (task 22, 06.12.2026): on a computer the page hands a checked link once to the
        # installed app through a hidden frame at its khandaq:// form (docs/LINKS.md section 11.6).
        # That scheme is the only thing a frame on this page may load.
        "frame-src khandaq:",
        "base-uri 'none'",
        "form-action 'none'",
        "frame-ancestors 'none'",
        "object-src 'none'",
        # No string becomes markup or script on this page: link.js writes text only (textContent),
        # and with these two a slip that did otherwise throws instead of running. Browsers without
        # Trusted Types ignore them; scripts/check-link-page.py holds the script to the same rule.
        "require-trusted-types-for 'script'",
        "trusted-types 'none'",
        "upgrade-insecure-requests",
    ])
    body = [
        "# Generated by scripts/generate-security-headers.py: do not edit by hand.",
        "# The invitation page, web/link.html, served at every /<one letter> (docs/LINKS.md section 11), and its",
        "# copy with the link preview of a kind, web/link-<kind>.html, served at /<kind> instead (task 46).",
        "# Included from that location instead of khandaq-security-headers.conf: nginx's add_header does",
        "# not merge, and this page needs a stricter policy, not a second one beside the site's.",
        "#",
        "# The link the page reads is somebody's address, so nothing third-party runs or loads here: no",
        "# statistics, no host but this one. No referrer goes with any press, and search engines are",
        "# asked not to index it. clipboard-read is off: the page writes the link on a press and never",
        "# reads the clipboard.",
        "#",
        "# Hashed inline blocks:",
        *notes,
        "",
        f'add_header Content-Security-Policy "{csp}" always;',
        f'add_header Strict-Transport-Security "{HSTS}" always;',
        "add_header X-Content-Type-Options nosniff always;",
        "add_header X-Frame-Options DENY always;",
        'add_header Referrer-Policy "no-referrer" always;',
        f'add_header Permissions-Policy "{PERMISSIONS_POLICY}, clipboard-read=()" always;',
        "add_header Cross-Origin-Opener-Policy same-origin always;",
        "add_header Cross-Origin-Resource-Policy same-origin always;",
        'add_header X-Robots-Tag "noindex" always;',
        "",
    ]
    return "\n".join(body)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args()

    outputs = [(OUT, render(), "web/*.html"), (LINK_OUT, render_link(), "web/link.html and web/link-<kind>.html"),
               (OG_OUT, render_og(), "web/*.html (the site's headers, for web/assets/og/)")]
    if args.check:
        stale = False
        for out, want, source in outputs:
            if not out.is_file():
                print(f"ОШИБКА: {out.relative_to(ROOT)} отсутствует — запустите генератор", file=sys.stderr)
                stale = True
                continue
            have = out.read_text(encoding="utf-8")
            if have != want:
                print(f"ОШИБКА: {out.relative_to(ROOT)} устарел относительно {source}.", file=sys.stderr)
                print("Инлайновый скрипт или стиль изменился, а CSP-хеш — нет; после деплоя браузер", file=sys.stderr)
                print("заблокировал бы его. Перегенерируйте: scripts/generate-security-headers.py", file=sys.stderr)
                stale = True
                continue
            print(f"ок: {out.relative_to(ROOT)} соответствует страницам")
        return 1 if stale else 0

    for out, want, _ in outputs:
        out.parent.mkdir(parents=True, exist_ok=True)
        changed = (not out.is_file()) or out.read_text(encoding="utf-8") != want
        # newline: the bytes git holds; on Windows write_text would write CRLF.
        out.write_text(want, encoding="utf-8", newline="\n")
        print(f"{'обновлён' if changed else 'без изменений'}: {out.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
