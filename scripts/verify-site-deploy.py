#!/usr/bin/env python3
"""Prove, from outside the server, that khandaq.org is serving what this checkout says it should.

KHANDAQ (re-audit 2026-08-22, W-01/W-02/W-03). Three of the website findings share one root cause:
the only evidence that the live site was configured correctly was the configuration file we had
locally. That is not evidence — nginx on the host had been hand-edited, the published pages had
drifted a whole release behind the repository without anything noticing, and a header that quietly
stopped being sent would have gone unnoticed indefinitely.

So this runs against the public HTTPS endpoint, never against localhost, and fails the deploy:

  * /release-manifest.json carries the git SHA that was deployed, and it matches this checkout;
  * the version strings on the homepage and changelog agree with that manifest;
  * the security-header baseline is present on a normal page, a directory, a pretty URL,
    a redirect and a 404 — the five response classes nginx treats differently;
  * every long-cached file a page links with a ?v= stamp arrives as the bytes that stamp names;
  * /.well-known/security.txt is 200, text/plain, and not expired;
  * the search engines' ownership files at the site root are 200, text/html, with no redirect and
    the committed bytes;
  * the IndexNow key file at the site root is 200, text/plain, with no redirect and the committed
    bytes;
  * the invitation page answers at /u, /g and /a with its copy for that kind (web/link-<kind>.html) and at
    any other letter with web/link.html, the committed bytes and its own stricter headers, and /U, /u/x,
    /link.html and /link-<kind>.html do not serve it; the pictures of those previews are the committed bytes
    with Cross-Origin-Resource-Policy cross-origin, while the rest of /assets/ keeps same-origin; the files
    iOS and Android read to open those links
    in the app are 200, one Content-Type of application/json, no redirect, valid JSON, the committed
    bytes;
  * the desktop update manifest verifies against the release key from this repository, in its own
    namespace, and every SHA-256 and size it gives is the one published for that download;
  * when the update manifest of every platform offers android/direct, the APK it sends people to is
    served, as an APK;
  * TLS 1.0/1.1 are refused and 1.2/1.3 negotiate.

    scripts/verify-site-deploy.py                      # expect this checkout's HEAD
    scripts/verify-site-deploy.py --sha <sha>          # expect a specific commit
    scripts/verify-site-deploy.py --base https://...   # another environment
"""
from __future__ import annotations

import argparse
import base64
import datetime as dt
import gzip
import hashlib
import json
import re
import socket
import ssl
import sys as _sys
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path

# Соседний модуль: зонд устаревших версий TLS вынесен отдельно, чтобы исключение
# py/insecure-protocol в CodeQL относилось к одному файлу, а не ко всему репозиторию.
_sys.path.insert(0, str(Path(__file__).resolve().parent))
import tls_probe  # noqa: E402
import desktop_update_manifest as update_manifest  # noqa: E402
import site_apk  # noqa: E402
import update_manifest as update_manifest_v2  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_BASE = "https://khandaq.org"

# Every response must carry these. Values are checked where a wrong value is as bad as a missing
# one; for CSP the presence plus a couple of load-bearing directives is what matters.
REQUIRED_HEADERS = {
    "content-security-policy": None,
    "strict-transport-security": None,
    "x-content-type-options": "nosniff",
    "x-frame-options": "DENY",
    "referrer-policy": "strict-origin-when-cross-origin",
    "permissions-policy": None,
}

# Every host that serves this domain family. Certificates are per-host here — there is no wildcard —
# so each one expires on its own schedule and each one can fail to renew on its own.
TLS_HOSTS = ("khandaq.org", "push.khandaq.org", "mail.khandaq.org")
PUSH_BASE = "https://push.khandaq.org"
# Let's Encrypt renews at 30 days remaining. Warn from there, fail at 14: below that the renewal has
# had two weeks of attempts and has not succeeded, which is a fault rather than a schedule.
CERT_WARN_DAYS = 30
CERT_FAIL_DAYS = 14

CSP_MUST_CONTAIN = ("default-src 'none'", "object-src 'none'", "base-uri 'none'",
                    # KQ-09: the value matters, not merely the directive's presence.
                    "frame-ancestors 'none'")

# KHANDAQ (SEO, 2026-11-13): a <script> of a data type (the JSON-LD for search engines) is never
# executed and the CSP does not apply to it, so it carries no hash. The same list and the same
# reading of the type attribute as scripts/generate-security-headers.py, which writes the policy.
# KHANDAQ (task 25): application/json too, the words a page in a generated language gives its scripts
# (scripts/build-site-languages.py, id="kq-text").
DATA_SCRIPT_TYPES = ("application/ld+json", "application/json")
SCRIPT_TYPE = re.compile(r"(?:^|\s)type\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s\"'>]+))", re.I)
# The pages served at these paths, between them, link every long-cached file of the site.
PAGES = ("/", "/changelog", "/privacy.html", "/downloads/", "/ru/", "/ru/changelog.html", "/ru/privacy.html",
         "/ru/downloads/")
# KHANDAQ (task 25): the pages of every language scripts/build-site-languages.py generates, from the file it
# reads, and the lang their <html> names: the builder writes the language's "hreflang" there, which is not
# always the folder's code (/pnb/ says pa-Arab, /zh/ zh-Hans).
_GENERATED = [lang for lang in json.loads((ROOT / "tools" / "site-i18n" / "languages.json")
                                          .read_text(encoding="utf-8"))["languages"]
              if lang["code"] not in ("en", "ru")]
GENERATED_LANGUAGES = [lang["code"] for lang in _GENERATED]
HTML_LANG = {lang["code"]: lang["hreflang"] for lang in _GENERATED}
PAGES += tuple(f"/{code}/{page}" for code in GENERATED_LANGUAGES
               for page in ("", "changelog.html", "privacy.html", "downloads/"))
VERSIONED_LINK = re.compile(r"""\s(?:src|href)=(["'])(/[^"'?#\s]+)\?v=([0-9a-f]+)\1""")
# The names Google Search Console and Yandex Webmaster give their ownership files in web/.
OWNERSHIP_FILE = re.compile(r"(?:google[0-9a-f]+|yandex_[0-9a-f]+)\.html")
# KHANDAQ (SEO, 2026-11-16): the IndexNow key file, web/<32 hex digits>.txt (scripts/indexnow-submit.py).
# Every IndexNow engine fetches it to check a submission, so it is held to the same rule.
INDEXNOW_KEY_FILE = re.compile(r"[0-9a-f]{32}\.txt")
# KHANDAQ (links, task 11): the invitation page (web/link.html, docs/LINKS.md section 11) is served at
# every /<one lower-case letter> and nowhere else; /ru is the Russian site's folder and redirects to /ru/.
# KHANDAQ (task 46): a kind with a link preview of its own (tools/link-preview/previews.json) is served its
# copy, web/link-<kind>.html, and any other letter link.html; neither file answers at its own name.
LINK_KINDS = sorted(json.loads((ROOT / "tools" / "link-preview" / "previews.json").read_text(encoding="utf-8"))["kinds"])
LINK_PAGES = {f"/{kind}": f"web/link-{kind}.html" for kind in LINK_KINDS}
LINK_PAGES[f"/{next(c for c in 'zyxwvutsrqponmlkjihgfedcba' if c not in LINK_KINDS)}"] = "web/link.html"
NOT_LINK_PAGE = {"/U": 404, "/u/x": 404, "/link.html": 404, "/ru": 301,
                 **{f"/link-{kind}.html": 404 for kind in LINK_KINDS}}
# KHANDAQ (task 46): the pictures of those previews are for other sites and apps to show, so they go out
# with Cross-Origin-Resource-Policy cross-origin; any other file of /assets/ keeps the site's same-origin.
PREVIEW_PICTURES = sorted({kind["image"] for kind in json.loads(
    (ROOT / "tools" / "link-preview" / "previews.json").read_text(encoding="utf-8"))["kinds"].values()})
SAME_ORIGIN_ASSET = "/assets/pwa-512.png"
# Its headers differ from the site's (khandaq-link-security-headers.conf): these exact values.
LINK_PAGE_HEADERS = {
    "referrer-policy": "no-referrer",
    "x-robots-tag": "noindex",
    "x-content-type-options": "nosniff",
    "x-frame-options": "DENY",
}
LINK_CSP_MUST_CONTAIN = CSP_MUST_CONTAIN + ("connect-src 'self'", "form-action 'none'")
# The files the operating systems read before they let the app open khandaq.org links
# (scripts/generate-app-links.py, which holds their content to the contract before a deploy).
APP_LINK_FILES = ("web/.well-known/apple-app-site-association", "web/.well-known/assetlinks.json")


def is_data_script(attrs: str) -> bool:
    m = SCRIPT_TYPE.search(attrs)
    if not m:
        return False
    return next(group for group in m.groups() if group is not None).strip().lower() in DATA_SCRIPT_TYPES

failures: list[str] = []
checks = 0


def fail(msg: str) -> None:
    failures.append(msg)
    print(f"  ПРОВАЛ: {msg}")


def ok(msg: str) -> None:
    global checks
    checks += 1
    print(f"  ок: {msg}")


def checks_bump() -> None:
    """Count a warning as a performed check: it was verified, it just is not comfortable."""
    global checks
    checks += 1


def get(url: str, *, method: str = "GET", allow_redirect: bool = False, headers: dict | None = None):
    """Return (status, headers, body). Redirects are NOT followed unless asked."""
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *a, **k):  # noqa: D102
            return None

    opener = urllib.request.build_opener() if allow_redirect else urllib.request.build_opener(NoRedirect)
    req = urllib.request.Request(url, method=method, headers={"User-Agent": "khandaq-deploy-verify/1", **(headers or {})})
    try:
        with opener.open(req, timeout=30) as resp:
            return resp.status, {k.lower(): v for k, v in resp.headers.items()}, resp.read()
    except urllib.error.HTTPError as exc:
        # A 404 or 301 is a response, not an error: several checks below are ABOUT those.
        return exc.code, {k.lower(): v for k, v in exc.headers.items()}, exc.read()
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        fail(f"{url}: запрос не выполнен ({exc})")
        return None, {}, b""


def check_headers(url: str, label: str) -> None:
    status, headers, _ = get(url)
    if status is None:
        return
    missing = [h for h in REQUIRED_HEADERS if h not in headers]
    if missing:
        fail(f"{label} ({status}): нет заголовков {', '.join(missing)}")
        return
    for header, want in REQUIRED_HEADERS.items():
        if want is not None and headers[header].strip() != want:
            fail(f"{label}: {header} = {headers[header]!r}, ожидалось {want!r}")
            return
    # KQ-09: HSTS must cover the subdomains, now that all three are inventoried and HTTPS-only.
    if "includesubdomains" not in headers["strict-transport-security"].lower():
        fail(f"{label}: HSTS без includeSubDomains — "
             f"{headers['strict-transport-security']!r}")
        return
    csp = headers["content-security-policy"]
    for token in CSP_MUST_CONTAIN:
        if token not in csp:
            fail(f"{label}: в CSP нет '{token}'")
            return
    if "unsafe-inline" in csp or "unsafe-eval" in csp:
        fail(f"{label}: CSP содержит unsafe-inline/unsafe-eval")
        return
    ok(f"{label} ({status}): базовый набор заголовков на месте, CSP без unsafe-*")


def check_csp_covers_inline(base: str, path: str, expect: int = 200) -> None:
    """Would the browser block anything on this page?

    The CSP is hash-based, so the answer is decidable without a browser: hash every inline block the
    server actually SENT and confirm each hash appears in the policy that came with it. This catches
    the one way a hash-based CSP fails in production — a page edited after the snippet was
    generated — which is invisible in a diff and total in a browser.
    """
    status, headers, body = get(f"{base}{path}", allow_redirect=True)
    if status is None:
        return
    if status != expect:
        fail(f"{path}: ожидался {expect}, получен {status}")
        return
    csp = headers.get("content-security-policy", "")
    if not csp:
        fail(f"{path}: нет CSP, покрытие инлайна проверить нельзя")
        return
    html = body.decode("utf-8", "replace")
    blocked = []
    for tag in ("script", "style"):
        for m in re.finditer(rf"<{tag}\b([^>]*)>(.*?)</{tag}>", html, re.S | re.I):
            attrs, inner = m.group(1), m.group(2)
            if re.search(r"\bsrc\s*=", attrs, re.I) or not inner.strip():
                continue
            if tag == "script" and is_data_script(attrs):
                continue
            digest = base64.b64encode(hashlib.sha256(inner.encode("utf-8")).digest()).decode()
            if f"'sha256-{digest}'" not in csp:
                line = html[: m.start()].count("\n") + 1
                blocked.append(f"<{tag}> на строке {line} (sha256-{digest[:16]}...)")
    if re.search(r"<[^>]+\sstyle\s*=", html):
        blocked.append("инлайновый атрибут style= (CSP без unsafe-inline его запретит)")
    if blocked:
        fail(f"{path}: браузер заблокирует — " + "; ".join(blocked))
    else:
        ok(f"{path}: все инлайновые блоки покрыты хешами CSP")


def check_translated_changelog(base: str) -> None:
    """Does /ru/changelog.json answer as JSON in Russian, with the releases of /changelog.json?"""
    feeds = {}
    for path in ("/changelog.json", "/ru/changelog.json"):
        status, headers, body = get(f"{base}{path}")
        if status != 200:
            fail(f"{path} answers {status}")
            return
        if "gzip" in headers.get("content-encoding", ""):
            body = gzip.decompress(body)
        try:
            feeds[path] = json.loads(body.decode("utf-8"))
        except ValueError:
            fail(f"{path} is not valid JSON")
            return
    english, russian = feeds["/changelog.json"], feeds["/ru/changelog.json"]
    if russian.get("lang") != "ru":
        fail(f"/ru/changelog.json says lang {russian.get('lang')!r}, not 'ru'")
        return
    versions = [r.get("version") for r in english.get("releases", [])]
    if [r.get("version") for r in russian.get("releases", [])] != versions:
        fail("/ru/changelog.json does not list the releases of /changelog.json")
        return
    left = sum(1 for r in russian["releases"] for item in [r, *r.get("changes", [])] if item.get("untranslated"))
    if left:
        fail(f"/ru/changelog.json has {left} release(s) or change(s) left in English")
    else:
        ok(f"/ru/changelog.json: {len(versions)} releases, every one in Russian")


ANCHOR = re.compile(r"<a\b[^>]*>", re.IGNORECASE)
ATTR = re.compile(r'([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*"([^"]*)"')
PAGE_RELEASE = re.compile(r"var release = '(v[0-9][0-9.]*)';")
PAGE_FILES = re.compile(r"var files = \[([^\]]*)\]", re.DOTALL)


def download_buttons(base: str, html: str) -> list[tuple[str, str]]:
    """The addresses the download buttons of a home page lead to once its script has run: (what, url).

    A link that names its file in data-asset is rewritten by the page's own script to the GitHub release of
    `var release` when that file is on the script's list (web/index.html); every other link into /downloads/
    keeps its href. Both kinds are what a person ends up clicking."""
    release = PAGE_RELEASE.search(html)
    listed = PAGE_FILES.search(html)
    files = set(re.findall(r"'([^']+)'", listed.group(1))) if listed else set()
    found: list[tuple[str, str]] = []
    for tag in ANCHOR.findall(html):
        attrs = dict(ATTR.findall(tag))
        href, asset = attrs.get("href", ""), attrs.get("data-asset")
        if asset and release and asset in files:
            found.append((asset, f"https://github.com/ummalife/khandaq/releases/download/{release.group(1)}/{asset}"))
        elif href.startswith("/downloads/"):
            found.append((href, base + href))
    return found


def check_download_buttons(base: str) -> None:
    """Does every download button of / and /ru/ lead to a file that answers 200 (or 206 to a range)?

    0.2.100 (06.12.2026): master named a GitHub release that did not exist yet, so the buttons the page script
    points at GitHub would have answered 404 while every other check passed. One byte of each is asked for."""
    for path in ("/", "/ru/"):
        status, _, body = get(f"{base}{path}", allow_redirect=True)
        html = body.decode("utf-8", "replace") if body else ""
        buttons = download_buttons(base, html)
        if not buttons:
            fail(f"{path}: no download buttons found")
            continue
        bad = []
        for what, url in sorted(set(buttons)):
            code, _, _ = get(url, allow_redirect=True, headers={"Range": "bytes=0-0"})
            if code not in (200, 206):
                bad.append(f"{what} -> {url} answers {code}")
        if bad:
            for line in bad:
                fail(f"{path}: download button {line}")
        else:
            ok(f"{path}: {len(set(buttons))} download buttons answer 200/206")


def check_versioned_assets(base: str) -> None:
    """Does every long-cached file a page links arrive as the bytes its ?v= stamp names?

    KHANDAQ (SEO, 2026-11-13). The stamp is the hash of the published bytes, and those are the
    minified build of the file, not the file in the repository (scripts/version-site-assets.py). A
    deploy that sent the readable source, or left an old copy in place, serves pages that name one
    file while the server sends another, and a visitor's cache pairs the two for up to a week. The
    check does not depend on the deployed commit, so the scheduled run holds it too.
    """
    linked: dict[tuple[str, str], str] = {}
    for page in PAGES:
        status, _, body = get(f"{base}{page}", allow_redirect=True)
        if status != 200:
            continue  # the CSP check of the same page reports it
        for m in VERSIONED_LINK.finditer(body.decode("utf-8", "replace")):
            linked.setdefault((m.group(2), m.group(3)), page)
    if not linked:
        fail("no page links a file with a ?v= stamp: the check would pass vacuously")
        return
    for (path, stamp), page in sorted(linked.items()):
        status, headers, body = get(f"{base}{path}?v={stamp}")
        if status is None:
            continue
        if status != 200:
            fail(f"{page} links {path}?v={stamp}, which answers {status}")
            continue
        if "gzip" in headers.get("content-encoding", ""):
            body = gzip.decompress(body)
        served = hashlib.sha256(body).hexdigest()[: len(stamp)]
        if served != stamp:
            fail(f"{page} links {path}?v={stamp}, but the server sends bytes stamped {served}: "
                 f"a cached copy of either would be paired with the wrong one")
        else:
            ok(f"{path}?v={stamp}: the server sends the bytes the pages name ({len(body)} B)")


def check_ownership_files(base: str, published: str | None, pattern: re.Pattern[str] = OWNERSHIP_FILE,
                          ctype_want: str = "text/html", what: str = "search-engine ownership file") -> None:
    """Does the site root serve each search engine's ownership file exactly as committed?

    KHANDAQ (SEO, 2026-11-13). Google Search Console and Yandex Webmaster confirm who owns the site
    by fetching a file of theirs from its root, and fetch it again later: a file that is gone,
    redirected or changed costs the verification. Each must answer 200 as text/html, without a
    redirect, with the bytes of the published commit. A file that commit does not have is not asked
    for, so a rollback past the commit that added it is reported rather than failed. The IndexNow key
    file is held to the same rule, as text/plain (pattern, ctype_want and what say which files).
    """
    names = sorted(p.name for p in (ROOT / "web").iterdir() if pattern.fullmatch(p.name))
    if not names:
        fail(f"web/ holds no {what}: the check would pass vacuously")
        return
    for name in names:
        want = (ROOT / "web" / name).read_bytes()
        if published:
            shown = subprocess.run(["git", "-C", str(ROOT), "show", f"{published}:web/{name}"],
                                   capture_output=True)
            if shown.returncode == 0:
                want = shown.stdout
            elif subprocess.run(["git", "-C", str(ROOT), "cat-file", "-e", f"{published}^{{commit}}"],
                                capture_output=True).returncode == 0:
                checks_bump()
                print(f"  note: /{name} is not in the published commit {published[:12]}, not checked")
                continue
        status, headers, body = get(f"{base}/{name}")
        if status is None:
            continue
        if status != 200:
            where = f" (a redirect to {headers.get('location')})" if 300 <= status < 400 else ""
            fail(f"/{name} answers {status}{where}: the search engine needs 200 at this exact path")
            continue
        ctype = headers.get("content-type", "")
        if ctype.split(";", 1)[0].strip().lower() != ctype_want:
            fail(f"/{name} is served as {ctype!r}, not {ctype_want}")
            continue
        if "gzip" in headers.get("content-encoding", ""):
            body = gzip.decompress(body)
        if body != want:
            fail(f"/{name} sends {len(body)} B that differ from the {len(want)} B of web/{name}")
        else:
            ok(f"/{name}: 200, {ctype}, no redirect, the {len(body)} committed bytes")


def committed_bytes(published: str | None, rel: str) -> bytes | None:
    """The bytes of rel in the published commit, or None when that commit is known and lacks it.

    The same rule as check_ownership_files: without a known published commit the checkout's file is
    what the site must serve; a commit from before the file (a rollback) is reported, not failed.
    """
    want = (ROOT / rel).read_bytes() if (ROOT / rel).is_file() else None
    if published:
        shown = subprocess.run(["git", "-C", str(ROOT), "show", f"{published}:{rel}"], capture_output=True)
        if shown.returncode == 0:
            return shown.stdout
        if subprocess.run(["git", "-C", str(ROOT), "cat-file", "-e", f"{published}^{{commit}}"],
                          capture_output=True).returncode == 0:
            return None
    if want is None:
        fail(f"{rel} is not in this checkout: the check would pass vacuously")
    return want


def content_types(url: str) -> list[str] | None:
    """Every Content-Type header of the response as sent: get() keeps only the last of repeats."""
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *a, **k):  # noqa: D102
            return None

    req = urllib.request.Request(url, headers={"User-Agent": "khandaq-deploy-verify/1"})
    try:
        with urllib.request.build_opener(NoRedirect).open(req, timeout=30) as resp:
            return resp.headers.get_all("content-type") or []
    except urllib.error.HTTPError as exc:
        return exc.headers.get_all("content-type") or []
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        fail(f"{url}: запрос не выполнен ({exc})")
        return None


def check_link_page(base: str, published: str | None) -> None:
    """KHANDAQ (links, task 11): is the invitation page served where links point, as committed,
    with its own headers (no statistics hosts, no referrer, noindex), and only there? KHANDAQ (task 46):
    at /<kind> the copy with that kind's link preview, when the published commit has one."""
    served: list[bytes] = []
    for path, rel in LINK_PAGES.items():
        want = committed_bytes(published, rel)
        if want is None and rel != "web/link.html":
            # A commit from before the kind had a preview of its own serves link.html there.
            rel, want = "web/link.html", committed_bytes(published, "web/link.html")
        if want is None:
            checks_bump()
            print(f"  note: {rel} is not in the published commit {published[:12]}, {path} not checked")
            continue
        served.append(want)
        status, headers, body = get(f"{base}{path}")
        if status is None:
            continue
        if status != 200:
            where = f" (a redirect to {headers.get('location')})" if 300 <= status < 400 else ""
            fail(f"{path} answers {status}{where}: every link of this kind would open no page")
            continue
        ctype = headers.get("content-type", "")
        if ctype.split(";", 1)[0].strip().lower() != "text/html":
            fail(f"{path} is served as {ctype!r}, not text/html")
            continue
        if "gzip" in headers.get("content-encoding", ""):
            body = gzip.decompress(body)
        if body != want:
            fail(f"{path} sends {len(body)} B that differ from the {len(want)} B of {rel}")
            continue
        wrong = [f"{h} = {headers.get(h)!r}" for h, v in LINK_PAGE_HEADERS.items()
                 if headers.get(h, "").strip().lower() != v.lower()]
        if "includesubdomains" not in headers.get("strict-transport-security", "").lower():
            wrong.append(f"strict-transport-security = {headers.get('strict-transport-security')!r}")
        csp = headers.get("content-security-policy", "")
        wrong += [f"CSP without {token!r}" for token in LINK_CSP_MUST_CONTAIN if token not in csp]
        script_src = re.search(r"(?:^|;)\s*script-src\s+([^;]*)", csp)
        extra = [t for t in (script_src.group(1).split() if script_src else ["(none)"])
                 if t != "'self'" and not re.fullmatch(r"'sha256-[A-Za-z0-9+/=]+'", t)]
        if extra:
            wrong.append(f"script-src allows {' '.join(extra)}: the page runs its own scripts and nothing else")
        if "unsafe-inline" in csp or "unsafe-eval" in csp:
            wrong.append("CSP with unsafe-inline/unsafe-eval")
        if wrong:
            fail(f"{path}: the invitation page's headers are not its own: " + "; ".join(wrong))
        else:
            ok(f"{path}: 200, the committed {rel}, no-referrer, noindex, script-src 'self' and its hash")
    if not served:
        return
    for path in LINK_PAGES:
        check_csp_covers_inline(base, path)
    for path, expect in NOT_LINK_PAGE.items():
        status, headers, body = get(f"{base}{path}")
        if status is None:
            continue
        if "gzip" in headers.get("content-encoding", ""):
            body = gzip.decompress(body)
        if status != expect or body in served:
            fail(f"{path} answers {status}, expected {expect} and not the invitation page "
                 f"(nginx serves it at ^/[a-z]$ only)")
        else:
            ok(f"{path}: {status}, not the invitation page")


def check_preview_pictures(base: str, published: str | None) -> None:
    """KHANDAQ (task 46): is each picture of a link preview served as committed, cross-origin, with the
    site's headers, and is the rest of /assets/ still same-origin?"""
    for path in PREVIEW_PICTURES:
        want = committed_bytes(published, f"web{path}")
        if want is None:
            checks_bump()
            print(f"  note: web{path} is not in the published commit {published[:12]}, not checked")
            continue
        status, headers, body = get(f"{base}{path}")
        if status is None:
            continue
        kind = "image/jpeg" if path.endswith(".jpg") else "image/png"
        ctype = headers.get("content-type", "").split(";", 1)[0].strip().lower()
        corp = headers.get("cross-origin-resource-policy", "").strip().lower()
        if status != 200 or ctype != kind or body != want:
            fail(f"{path} answers {status}, {ctype!r}, {len(body)} B: not the committed {kind} of {len(want)} B")
        elif corp != "cross-origin":
            fail(f"{path}: Cross-Origin-Resource-Policy is {corp!r}, not cross-origin: other sites and apps "
                 f"would not show the picture")
        else:
            ok(f"{path}: 200, the committed {kind}, Cross-Origin-Resource-Policy cross-origin")
            check_headers(f"{base}{path}", path)
    status, headers, _ = get(f"{base}{SAME_ORIGIN_ASSET}")
    if status is None:
        return
    corp = headers.get("cross-origin-resource-policy", "").strip().lower()
    if status != 200 or corp != "same-origin":
        fail(f"{SAME_ORIGIN_ASSET} answers {status} with Cross-Origin-Resource-Policy {corp!r}, not same-origin: "
             f"cross-origin is for the pictures of link previews only")
    else:
        ok(f"{SAME_ORIGIN_ASSET}: Cross-Origin-Resource-Policy same-origin, as the rest of /assets/")


def check_app_link_files(base: str, published: str | None) -> None:
    """KHANDAQ (links, task 11): the files iOS and Android fetch before they let the app open
    khandaq.org links. Apple and Google want 200 at this exact path with no redirect and JSON; one
    Content-Type, since a second one (as security.txt sends) is a response some readers refuse."""
    for rel in APP_LINK_FILES:
        path = "/" + rel[len("web/"):]
        want = committed_bytes(published, rel)
        if want is None:
            checks_bump()
            print(f"  note: {rel} is not in the published commit {published[:12]}, not checked")
            continue
        status, headers, body = get(f"{base}{path}")
        if status is None:
            continue
        if status != 200:
            where = f" (a redirect to {headers.get('location')})" if 300 <= status < 400 else ""
            fail(f"{path} answers {status}{where}: the system needs 200 at this exact path, no redirect")
            continue
        types = content_types(f"{base}{path}")
        if types is None:
            continue
        if [t.split(";", 1)[0].strip().lower() for t in types] != ["application/json"]:
            fail(f"{path} is served with Content-Type {types!r}, not one application/json")
            continue
        if "gzip" in headers.get("content-encoding", ""):
            body = gzip.decompress(body)
        try:
            json.loads(body)
        except ValueError as exc:
            fail(f"{path} is not JSON ({exc})")
            continue
        if body != want:
            fail(f"{path} sends {len(body)} B that differ from the {len(want)} B of {rel}")
            continue
        ok(f"{path}: 200, {types[0]}, no redirect, JSON, the {len(body)} committed bytes")
        check_headers(f"{base}{path}", path)


def check_update_manifest(base: str, sums_body: bytes | None, exact: bool, kept: bool = False) -> None:
    """KHANDAQ (0.2.66): the manifest the desktop app updates from (scripts/generate-desktop-update-
    manifest.py), as the app gets it: the release key's signature must verify with the key from this
    repository, never one the site serves, and the manifest must name exactly the bytes the site
    publishes, by SHA256SUMS.txt and by size. kept: the deploy left the live manifest as it was (it
    staged no desktop download, or it is a rollback), so it need not be the copy in this checkout."""
    downloads = ROOT / "web" / "downloads"
    local = downloads / update_manifest.MANIFEST_NAME
    status, _, served = get(f"{base}/downloads/{update_manifest.MANIFEST_NAME}")
    if status == 404 and not local.is_file():
        print("  note: no desktop update manifest is published, and this checkout has none yet")
        return
    if status != 200 or not served:
        fail(f"/downloads/{update_manifest.MANIFEST_NAME} returned {status} with {len(served)} bytes")
        return
    status, _, signature = get(f"{base}/downloads/{update_manifest.SIGNATURE_NAME}")
    if status != 200:
        fail(f"/downloads/{update_manifest.SIGNATURE_NAME} returned {status}: the apps refuse an "
             f"unsigned manifest, so no update reaches anyone")
        return
    tampered = bytearray(served)
    tampered[len(tampered) // 2] ^= 0x01
    try:
        with tempfile.TemporaryDirectory(prefix="khandaq-update-manifest-") as work:
            signature_path = Path(work) / update_manifest.SIGNATURE_NAME
            signature_path.write_bytes(signature)
            good, detail = update_manifest.verify_signature(downloads / "allowed_signers", signature_path, served)
            forged, _ = update_manifest.verify_signature(downloads / "allowed_signers", signature_path,
                                                         bytes(tampered))
    except (OSError, subprocess.SubprocessError) as exc:
        fail(f"the update manifest's signature could not be checked ({exc})")
        return
    if not good:
        fail(f"the update manifest's signature does not verify with the release key ({detail})")
        return
    if forged:
        fail("a copy of the update manifest with one bit flipped verified too: this check proves nothing")
        return
    ok(f"update manifest: the release key's signature verifies (namespace {update_manifest.NAMESPACE})")
    try:
        manifest = json.loads(served)
    except ValueError as exc:
        fail(f"the update manifest does not parse ({exc})")
        return
    errors = update_manifest.validate(manifest)
    if errors:
        fail("the update manifest would be refused: " + "; ".join(errors))
        return
    if sums_body is None:
        fail("the update manifest cannot be compared: SHA256SUMS.txt is not published")
    else:
        errors = update_manifest.against_sums(manifest, update_manifest.parse_sums(
            sums_body.decode("utf-8", "replace")))
        if errors:
            fail("the update manifest disagrees with SHA256SUMS.txt: " + "; ".join(errors))
        else:
            ok(f"update manifest: all {len(manifest['platforms'])} SHA-256 values match SHA256SUMS.txt")
    sizes = []
    for platform, entry in sorted(manifest["platforms"].items()):
        status, headers, _ = get(f"{base}/downloads/{entry['file']}", method="HEAD")
        if status != 200 or headers.get("content-length") != str(entry["size"]):
            sizes.append(f"{entry['file']} ({status}, {headers.get('content-length')} bytes, the "
                         f"manifest says {entry['size']})")
    if sizes:
        fail("update manifest: downloads that are not the size it gives: " + ", ".join(sizes))
    else:
        ok("update manifest: every download it names is served at the size it gives")
    if exact and local.is_file() and local.read_bytes() != served:
        if kept:
            print("  note: the served update manifest is not the one in this checkout; this deploy "
                  "left it as it was")
        else:
            fail("the served update manifest is not the one in this checkout")


def check_direct_apk(base: str, manifest: dict) -> None:
    """KHANDAQ (SYS-07, 14.12.2026): an offer on android/direct sends the person to khandaq.org for the APK, which must
    be there, and served as one: a phone's browser names and opens a download by its type."""
    if "direct" not in ((manifest.get("platforms") or {}).get("android") or {}).get("channels", {}):
        return
    status, headers, _ = get(f"{base}/downloads/{site_apk.NAME}", method="HEAD")
    kind = headers.get("content-type", "") if status == 200 else ""
    if not kind.startswith("application/vnd.android.package-archive"):
        fail(f"{update_manifest_v2.MANIFEST_NAME} offers android/direct, and /downloads/{site_apk.NAME} answers "
             f"{status} ({kind or 'no type'})")
    else:
        ok(f"android/direct: /downloads/{site_apk.NAME} is served, as {kind}")


def check_update_manifest_v2(base: str, exact: bool, kept: bool = False) -> None:
    """KHANDAQ (task 15): the update manifest of every platform (scripts/generate-update-manifest.py,
    docs/UPDATES.md), as the apps get it. The release key's signature verifies with allowed_signers
    from this repository in the namespace khandaq-update, and a copy with one bit flipped does not;
    the apps read the whole of it; its desktop entries name the bytes the desktop manifest served
    beside it names; and the server sends no ETag, sends the serial as Last-Modified and answers that
    date in If-Modified-Since with 304, which is all an app sends to learn that nothing changed.
    kept: the deploy left the live one as it was, so it need not be this checkout's."""
    um = update_manifest_v2
    downloads = ROOT / "web" / "downloads"
    local = downloads / um.MANIFEST_NAME
    url = f"{base}/downloads/{um.MANIFEST_NAME}"
    status, headers, served = get(url)
    if status == 404 and not local.is_file():
        print("  note: no update manifest of every platform is published, and this checkout has none yet")
        return
    if status != 200 or not served:
        fail(f"/downloads/{um.MANIFEST_NAME} returned {status} with {len(served)} bytes")
        return
    status, _, signature = get(f"{base}/downloads/{um.SIGNATURE_NAME}")
    if status != 200:
        fail(f"/downloads/{um.SIGNATURE_NAME} returned {status}: every app refuses an unsigned manifest")
        return
    tampered = bytearray(served)
    tampered[len(tampered) // 2] ^= 0x01
    try:
        with tempfile.TemporaryDirectory(prefix="khandaq-update-manifest-v2-") as work:
            signature_path = Path(work) / um.SIGNATURE_NAME
            signature_path.write_bytes(signature)
            good, detail = um.verify_signature(downloads / "allowed_signers", signature_path, served)
            forged, _ = um.verify_signature(downloads / "allowed_signers", signature_path, bytes(tampered))
    except (OSError, subprocess.SubprocessError) as exc:
        fail(f"the signature of {um.MANIFEST_NAME} could not be checked ({exc})")
        return
    if not good:
        fail(f"the signature of {um.MANIFEST_NAME} does not verify with the release key ({detail})")
        return
    if forged:
        fail(f"a copy of {um.MANIFEST_NAME} with one bit flipped verified too: this check proves nothing")
        return
    ok(f"{um.MANIFEST_NAME}: the release key's signature verifies (namespace {um.NAMESPACE})")
    try:
        manifest = json.loads(served)
    except ValueError as exc:
        fail(f"{um.MANIFEST_NAME} does not parse ({exc})")
        return
    errors = um.validate(manifest)
    if errors:
        fail(f"{um.MANIFEST_NAME} would not reach the apps whole: " + "; ".join(errors))
        return
    status, _, v1_body = get(f"{base}/downloads/{update_manifest.MANIFEST_NAME}")
    try:
        v1 = json.loads(v1_body) if status == 200 else {}
    except ValueError:
        v1 = {}
    differ = []
    for (platform, channel), name in um.FROM_V1.items():
        entry = manifest["platforms"].get(platform, {}).get("channels", {}).get(channel)
        source = (v1.get("platforms") or {}).get(name)
        if entry is not None and (source is None or any(entry[f] != source.get(f)
                                                        for f in ("version", "file", "size", "sha256"))):
            differ.append(f"{platform}/{channel}")
    if differ:
        fail(f"{um.MANIFEST_NAME}: the desktop entries {', '.join(differ)} do not name the bytes "
             f"{update_manifest.MANIFEST_NAME} names")
    else:
        ok(f"{um.MANIFEST_NAME}: its desktop entries name the bytes of {update_manifest.MANIFEST_NAME}")
    check_direct_apk(base, manifest)
    since = dt.datetime.fromtimestamp(manifest["serial"], dt.timezone.utc).strftime("%a, %d %b %Y %H:%M:%S GMT")
    if "etag" in headers:
        fail(f"{um.MANIFEST_NAME} is served with an ETag, a validator that could tell one app from another "
             f"(etag off in its location)")
    elif headers.get("last-modified") != since:
        fail(f"{um.MANIFEST_NAME}: Last-Modified is {headers.get('last-modified')!r}, not its serial {since!r} "
             f"(the deploy sets the file's mtime to it)")
    else:
        status, _, body = get(url, headers={"If-Modified-Since": since})
        if status != 304 or body:
            fail(f"{um.MANIFEST_NAME}: If-Modified-Since of its serial gave {status}, not 304 "
                 f"(if_modified_since before in its location)")
        else:
            ok(f"{um.MANIFEST_NAME}: no ETag, Last-Modified is the serial, and an app that has it gets 304")
    if exact and local.is_file() and local.read_bytes() != served:
        if kept:
            print(f"  note: the served {um.MANIFEST_NAME} is not the one in this checkout; this deploy left it")
        else:
            fail(f"the served {um.MANIFEST_NAME} is not the one in this checkout")


def language_miss_problem(code: str, status: int, body: bytes | None) -> str | None:
    """What is wrong with the answer to a miss inside the folder of a generated language, or None: it must be
    a 404 whose page names the lang the language's pages name (HTML_LANG)."""
    said = re.search(r'<html lang="([^"]+)"', body.decode("utf-8", "replace") if body else "")
    if status == 404 and said and said.group(1) == HTML_LANG[code]:
        return None
    return (f"/{code}/<missing> answers {status} in {said.group(1) if said else 'no language'}, "
            f"not 404 in {HTML_LANG[code]}")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default=DEFAULT_BASE)
    ap.add_argument("--sha", default=None, help="ожидаемый git SHA (по умолчанию — HEAD этого checkout)")
    ap.add_argument("--skip-tls", action="store_true", help="пропустить проверку версий TLS")
    ap.add_argument("--kept-update-v2", action="store_true",
                    help="the deploy left the live khandaq-update.json as it was: it need not be this checkout's")
    ap.add_argument("--kept-update-manifest", action="store_true",
                    help="the deploy left the live desktop update manifest as it was (it staged no "
                         "desktop download, or it is a rollback): it need not be this checkout's")
    ap.add_argument("--any-sha", action="store_true",
                    help="не требовать конкретный коммит: проверить, что опубликованный SHA вообще "
                         "существует в репозитории, и сообщить, насколько сайт отстал. Режим для "
                         "периодического мониторинга из CI, где HEAD ушёл вперёд по определению.")
    args = ap.parse_args()
    base = args.base.rstrip("/")

    expected_sha = args.sha
    if args.any_sha:
        expected_sha = None
    elif expected_sha is None:
        try:
            expected_sha = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "HEAD"],
                                          capture_output=True, text=True, check=True).stdout.strip()
        except (OSError, subprocess.CalledProcessError):
            print("ОШИБКА: не удалось прочитать HEAD; передайте --sha явно", file=sys.stderr)
            return 2

    print(f"==> Проверка {base} "
          + (f"(ожидаемый коммит {expected_sha[:12]})" if expected_sha
             else "(режим мониторинга: конкретный коммит не требуется)"))

    # 1. the manifest, and the commit it was deployed from
    print("-- release manifest")
    status, headers, body = get(f"{base}/release-manifest.json")
    manifest = None
    if status != 200:
        fail(f"/release-manifest.json вернул {status}")
    else:
        try:
            manifest = json.loads(body)
        except ValueError as exc:
            fail(f"/release-manifest.json не разбирается как JSON ({exc})")
    if manifest is not None:
        published = (manifest.get("site") or {}).get("gitSha")
        if not published:
            fail("в опубликованном манифесте gitSha пуст — сайт выложен не через deploy-site.sh")
        elif expected_sha is None:
            # Monitoring mode. The question is not "is the site at HEAD" — it never is for long —
            # but "was it built from a commit that exists, and how far behind has it drifted".
            # A SHA nobody can find is the failure W-02 describes; being a few commits behind is not.
            known = subprocess.run(["git", "-C", str(ROOT), "cat-file", "-e", published + "^{commit}"],
                                   capture_output=True)
            if known.returncode != 0:
                fail(f"опубликованный gitSha {published[:12]} не найден в репозитории — сайт собран "
                     f"неизвестно из чего")
            else:
                behind = subprocess.run(
                    ["git", "-C", str(ROOT), "rev-list", "--count", f"{published}..origin/master"],
                    capture_output=True, text=True)
                n = behind.stdout.strip() if behind.returncode == 0 else "?"
                ok(f"сайт собран из известного коммита {published[:12]} (отстаёт от master на {n})")
        elif published != expected_sha:
            fail(f"сайт собран из {published[:12]}, ожидался {expected_sha[:12]}")
        else:
            ok(f"сайт собран из ожидаемого коммита {published[:12]}")
        if (manifest.get("site") or {}).get("gitTreeClean") is False:
            print("  ВНИМАНИЕ: деплой сделан из грязного дерева — опубликованы байты, которых нет в коммите")

    # 2. the pages must not contradict it
    print("-- согласованность версий")
    if manifest is not None:
        status, _, body = get(f"{base}/", allow_redirect=True)
        html = body.decode("utf-8", "replace") if body else ""
        android = manifest["android"]["versionName"]
        ios_build = manifest["ios"]["buildNumber"]
        ios_ver = manifest["ios"]["marketingVersion"]
        # KHANDAQ (07.12.2026): the iPhone row names the App Store's version (ios.appStore); a manifest from
        # before it (a rollback) is held to the project's build as it was then.
        app_store = (manifest["ios"].get("appStore") or {}).get("version")
        ios_en = [f"{app_store} on the App Store"] if app_store else [ios_build, ios_ver]
        ios_ru = [f"{app_store} в&nbsp;App Store"] if app_store else [ios_build, ios_ver]
        ios_said = f"App Store {app_store}" if app_store else f"iOS {ios_ver}/{ios_build}"
        if f"v{android}" in html or android in html:
            ok(f"домашняя страница называет Android {android}")
        else:
            fail(f"на домашней странице нет версии Android {android} из манифеста")
        if any(claim in html for claim in ios_en):
            ok(f"домашняя страница называет {ios_said}")
        else:
            fail(f"на домашней странице нет {ios_said} из манифеста")
        # KHANDAQ (redesign E23, 2026-11-11): the Russian home page /ru/ carries the same numbers.
        status, _, body = get(f"{base}/ru/", allow_redirect=True)
        html = body.decode("utf-8", "replace") if body else ""
        if f"v{android}" in html or android in html:
            ok(f"the Russian home page /ru/ names Android {android}")
        else:
            fail(f"the Russian home page /ru/ does not name Android {android} from the manifest")
        if any(claim in html for claim in ios_ru):
            ok(f"the Russian home page /ru/ names {ios_said}")
        else:
            fail(f"the Russian home page /ru/ does not name {ios_said} from the manifest")

    # KHANDAQ (task 21, 06.12.2026): the Russian pages draw the release notes in Russian from
    # /ru/changelog.json, which scripts/generate-changelog.py writes beside /changelog.json. A deploy
    # that leaves it out shows the Russian changelog as "could not be loaded".
    print("-- the changelog in Russian")
    check_translated_changelog(base)

    # KHANDAQ (06.12.2026): the download buttons as the page script leaves them, on / and /ru/.
    print("-- download buttons")
    check_download_buttons(base)

    # 3. header baseline across the five response classes nginx handles differently
    print("-- заголовки безопасности")
    check_headers(f"{base}/", "страница /")
    check_headers(f"{base}/downloads/", "каталог /downloads/")
    check_headers(f"{base}/changelog", "красивый URL /changelog")
    check_headers(f"{base}/messenger", "редирект /messenger")
    probe = (expected_sha or "monitor")[:8]
    check_headers(f"{base}/definitely-not-a-real-path-{probe}", "404")

    print("-- CSP против реально отданного HTML")
    # KHANDAQ (redesign E23, 2026-11-11): the Russian pages are served from web/ru/ by the same
    # `location /`; a deploy that forgets to copy them answers 404 here and fails.
    for page in PAGES:
        check_csp_covers_inline(base, page)
    # The 404 page is served `internal;`, so it cannot be fetched by its own path — asking for it
    # directly is itself a 404. The body of a real miss is the only way to see what it sends.
    check_csp_covers_inline(base, f"/definitely-not-a-real-path-{probe}", expect=404)
    # KHANDAQ (task 25): a miss inside a generated language's folder answers with that language's 404.
    wrong = 0
    for code in GENERATED_LANGUAGES:
        status, _, body = get(f"{base}/{code}/definitely-not-a-real-path-{probe}")
        problem = language_miss_problem(code, status, body)
        if problem:
            wrong += 1
            fail(problem)
    if not wrong:
        ok(f"a miss in each of the {len(GENERATED_LANGUAGES)} generated languages answers 404 in that language")

    print("-- long-cached files against the stamps the pages carry")
    check_versioned_assets(base)

    # 4. security.txt
    print("-- security.txt")
    status, headers, body = get(f"{base}/.well-known/security.txt")
    if status != 200:
        fail(f"/.well-known/security.txt вернул {status}")
    else:
        ctype = headers.get("content-type", "")
        if not ctype.startswith("text/plain"):
            fail(f"security.txt отдан как {ctype!r}, а не text/plain")
        else:
            ok(f"security.txt: 200, {ctype}")
        text = body.decode("utf-8", "replace")
        m = re.search(r"^Expires:\s*(\S+)", text, re.M)
        if not m:
            fail("в security.txt нет поля Expires (RFC 9116 требует его)")
        else:
            try:
                exp = dt.datetime.fromisoformat(m.group(1).replace("Z", "+00:00"))
                left = (exp - dt.datetime.now(dt.timezone.utc)).days
                if left <= 0:
                    fail(f"security.txt просрочен ({m.group(1)})")
                elif left < 30:
                    fail(f"security.txt истекает через {left} дн. — обновите Expires до деплоя")
                else:
                    ok(f"security.txt действителен ещё {left} дн.")
            except ValueError:
                fail(f"Expires не разбирается: {m.group(1)!r}")
        if not re.search(r"^Contact:\s*\S+", text, re.M):
            fail("в security.txt нет поля Contact")

    published_sha = (manifest.get("site") or {}).get("gitSha") if manifest else None
    print("-- search-engine ownership files")
    check_ownership_files(base, published_sha)
    print("-- IndexNow key file")
    check_ownership_files(base, published_sha, INDEXNOW_KEY_FILE, "text/plain", "IndexNow key file")
    print("-- invitation page (docs/LINKS.md section 11)")
    check_link_page(base, published_sha)
    check_preview_pictures(base, published_sha)
    print("-- app link files (docs/LINKS.md section 3)")
    check_app_link_files(base, published_sha)

    # 5. every published artifact must have a published signature beside it
    print("-- подписи артефактов")
    status, _, body = get(f"{base}/downloads/SHA256SUMS.txt")
    sums_body = body if status == 200 else None
    if status != 200:
        fail(f"/downloads/SHA256SUMS.txt вернул {status}")
    else:
        listed = {m.group(2): m.group(1).lower()
                  for m in re.finditer(r"^([0-9a-fA-F]{64})\s+\*?(\S+)\s*$",
                                       body.decode("utf-8", "replace"), re.M)}
        names = list(listed)
        if not names:
            fail("SHA256SUMS.txt опубликован, но не содержит ни одной записи")
        # A signature file is not an artifact that needs a signature of its own. It ends up in
        # SHA256SUMS.txt because that list is built from whatever is in the directory.
        names = [n for n in names if not n.endswith(".sig")]
        missing = []
        # KHANDAQ (0.2.66, review of the first deploy from dist/): the list went out with the hashes of
        # the old signatures of five downloads and no line for a new one, and every check here passed.
        # The signatures are small and fetched here anyway, so each one served must be listed, with the
        # SHA-256 of the bytes served.
        unlisted, differing = [], []
        for name in names:
            st, _, sig = get(f"{base}/downloads/{name}.sig")
            if st != 200:
                missing.append(name)
                continue
            want = listed.get(f"{name}.sig")
            if want is None:
                unlisted.append(f"{name}.sig")
            elif hashlib.sha256(sig).hexdigest() != want:
                differing.append(f"{name}.sig")
        if missing:
            # Not fatal on its own — the artifacts predate the signing work and are re-signed on the
            # next deploy that stages them — but it must be visible, because "there is a signature"
            # is the claim the download page now makes.
            fail("нет опубликованной подписи для: " + ", ".join(missing))
        else:
            ok(f"подписи на месте для всех {len(names)} артефактов")
        if differing:
            fail("SHA256SUMS.txt gives another SHA-256 for the signature served: " + ", ".join(differing))
        if unlisted:
            fail("SHA256SUMS.txt has no line for the signature served: " + ", ".join(unlisted))
        if not differing and not unlisted:
            served = len(names) - len(missing)
            ok(f"SHA256SUMS.txt: the {served} signatures served are listed with their SHA-256")
        st, _, _ = get(f"{base}/downloads/allowed_signers")
        if st != 200:
            fail("/downloads/allowed_signers недоступен — проверить подпись нечем")
        else:
            ok("allowed_signers опубликован")

    # 5a. the manifest the desktop app updates from
    print("-- desktop update manifest")
    check_update_manifest(base, sums_body, exact=expected_sha is not None, kept=args.kept_update_manifest)
    print("-- update manifest of every platform")
    check_update_manifest_v2(base, exact=expected_sha is not None, kept=args.kept_update_v2)

    # 5b. the push relay, from outside
    #
    # KHANDAQ (re-review 2026-08-22, KQ-02): the regression matrix asks for the legacy-endpoint row
    # to be checked "live", and nothing did — the emission-shape gate reads source on a pull request,
    # and the evidence recorder needs ssh and is in no workflow. This runs wherever this probe runs,
    # including the weekly CI job, and asks the relay itself.
    print("-- push-реле снаружи")
    status, headers, body = get(f"{PUSH_BASE}/health")
    if status != 200:
        fail(f"{PUSH_BASE}/health вернул {status}")
    else:
        try:
            keys = sorted(json.loads(body).keys())
        except ValueError:
            keys = None
        if keys is None:
            fail("публичный /health реле не разбирается как JSON")
        elif keys != ["status"]:
            # Adoption percentages tell an outsider how much of the fleet is still unprotected.
            fail(f"публичный /health реле раскрывает лишнее: {', '.join(keys)}")
        else:
            ok("публичный /health реле отдаёт только status")

    # The legacy endpoint must answer consistently with the published retirement state: served today,
    # 410 once PUSH_LEGACY_GET is stepped. Either is fine; silence or a 500 is not.
    status, _, _ = get(f"{PUSH_BASE}/toxfcm/fcm.php?id=probe-not-a-real-token")
    # 502 belongs in the "serving" set: the probe token is deliberately fake, so in soft mode the
    # relay accepts the request and only the upstream FCM send fails. That is the endpoint working.
    if status in (400, 401, 429, 502):
        ok(f"legacy-эндпоинт ещё обслуживается ({status}) — совпадает с PUSH_LEGACY_GET=serve")
    elif status in (404, 410):
        ok(f"legacy-эндпоинт выведен ({status})")
    else:
        fail(f"legacy-эндпоинт ответил {status} — ни обслуживание, ни вывод")

    # A body-less POST must be refused rather than crash: this is the path every current client uses.
    status, _, _ = get(f"{PUSH_BASE}/wake", method="POST")
    if status == 400:
        ok("POST /wake без тела отвергается (400)")
    else:
        fail(f"POST /wake без тела ответил {status}, ожидался 400")

    # 6. certificate expiry, on every host that serves this domain
    #
    # KHANDAQ (re-review 2026-08-22, KQ-09): "confirm push.khandaq.org and any operational hosts have
    # valid HTTPS and renewal monitoring". Renewal being CONFIGURED is not the same as renewal
    # HAPPENING — an ACME challenge that a redirect swallows fails silently and the first symptom is
    # a browser warning. This is the monitoring half: it runs on every deploy and weekly from CI, and
    # it fails while there is still time to fix the cause rather than after the certificate lapses.
    print("-- сроки сертификатов")
    for host in TLS_HOSTS:
        try:
            ctx = ssl.create_default_context()
            # Every host here serves TLS 1.2 or later; refuse anything older instead of reading its certificate.
            ctx.minimum_version = ssl.TLSVersion.TLSv1_2
            with socket.create_connection((host, 443), timeout=15) as sock:
                with ctx.wrap_socket(sock, server_hostname=host) as tls:
                    cert = tls.getpeercert()
        except Exception as exc:  # noqa: BLE001 - any failure here is a real problem to report
            fail(f"{host}: сертификат не читается ({exc})")
            continue
        try:
            not_after = dt.datetime.strptime(cert["notAfter"], "%b %d %H:%M:%S %Y %Z").replace(
                tzinfo=dt.timezone.utc)
        except (KeyError, ValueError) as exc:
            fail(f"{host}: не разобрать notAfter ({exc})")
            continue
        left = (not_after - dt.datetime.now(dt.timezone.utc)).days
        if left <= CERT_FAIL_DAYS:
            fail(f"{host}: сертификат истекает через {left} дн. ({cert['notAfter']}) — "
                 f"автопродление не сработало, чинить сейчас")
        elif left <= CERT_WARN_DAYS:
            print(f"  ВНИМАНИЕ: {host} — {left} дн. до истечения ({cert['notAfter']}); "
                  f"продление должно было пройти, проверьте его")
            checks_bump()
        else:
            ok(f"{host}: сертификат действителен ещё {left} дн.")

    # 7. TLS: 1.0/1.1 must be refused, 1.2/1.3 must work
    if not args.skip_tls:
        print("-- TLS")
        host = base.split("://", 1)[1].split("/", 1)[0]
        # KHANDAQ (re-review v2 2026-08-22, RR2-11): the probe itself lives in scripts/tls_probe.py.
        # It is the only file allowed to offer TLS 1.0/1.1, and CodeQL's py/insecure-protocol is
        # excluded for that ONE PATH rather than for the whole repository, so an accidental use of an
        # obsolete protocol anywhere else is still reported.
        for r in tls_probe.probe(host):
            if r.skipped:
                print(f"  пропуск {r.name}: {r.skipped}")
                continue
            if r.want_ok and not r.connected:
                fail(f"{r.name} не согласуется — современные клиенты не смогут подключиться")
            elif not r.want_ok and r.connected:
                fail(f"{r.name} всё ещё принимается сервером ({r.negotiated})")
            else:
                ok(f"{r.name}: {'работает' if r.connected else 'отклонён'}")

    print()
    if failures:
        print(f"ПРОВАЛЕНО: {len(failures)} из {checks + len(failures)} проверок")
        for f in failures:
            print(f"  - {f}")
        return 1
    print(f"ВСЁ ЧИСТО: {checks} проверок пройдено")
    return 0


if __name__ == "__main__":
    sys.exit(main())
