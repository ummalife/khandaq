#!/usr/bin/env python3
"""The signers of the APKs Khandaq publishes: the one on khandaq.org and each one on GitHub Releases.

KHANDAQ (docs/UPDATES.md sections 12.5 and 12.6, 01.01.2027). A copy of Khandaq updates in place, and keeps its
profile, only from an APK signed with its own key. Google Play signs every copy it installs with the Play App Signing
key, so an APK published anywhere else installs over a copy from Google Play, and Google Play updates a copy made
from it, only when that key signed it. Over a copy of another key Android says the app is not installed, and the way
left is to remove the app, which deletes its data. scripts/site_apk.py decides whether the site may publish an APK,
before a deploy; this reads what is published, after it:

  * the APK on khandaq.org (/downloads/khandaq-android.apk), and every APK of every release on GitHub, as GitHub's API
    lists them, a hundred releases a page;
  * of each, the APK Signing Block, read as site_apk reads a file on disk (site_apk.signing_block_of), by HTTP range
    requests from one byte to another: the first byte, for the size, where the list does not give it; the end of the
    zip; the 24 bytes before the central directory; the first size of the block; its pairs. A few dozen kilobytes of
    each file, never the whole of it, and never a range counted from the end, which GitHub's host of release files
    refuses. A server that answers with the whole file is refused at its first answer, and so is a read of more than
    MOST bytes;
  * its signers held to site_apk's rule (site_apk.signer_refusals): APK Signature Scheme v2 or v3, one signer in each
    block, and that signer the Play App Signing certificate (site_apk.CERTIFICATE), never another key.

Nothing is written anywhere.

    published_apks.py                              the APK on khandaq.org and every APK on GitHub Releases
    published_apks.py URL [URL ...]                these APKs only
    published_apks.py --site URL --releases URL    the APK of another site and another list of releases
    published_apks.py --self-test                  scripts/test_published_apks.py on this copy

Exit 0 when every APK is signed by the Play App Signing key alone; 1 when one is signed otherwise or cannot be read,
or when the list of releases does not come.
"""
from __future__ import annotations

import argparse
import http.client
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import site_apk  # noqa: E402

REPO = "ummalife/khandaq"
SITE_APK = f"https://khandaq.org/downloads/{site_apk.NAME}"
RELEASES = f"https://api.github.com/repos/{REPO}/releases"
TESTS = Path(__file__).resolve().parent / "test_published_apks.py"
AGENT = "khandaq-published-apks/1"
TIMEOUT = 60
# The most one read may bring. The end of a zip is at most 65557 bytes, and the signing block of every APK Google Play
# made of 0.2.100 to 0.2.119 is a few kilobytes: a file that needs more is no APK this reads, and it is not fetched.
MOST = 1 << 20
PAGE = 100
PAGES = 50


@dataclass(frozen=True)
class Published:
    """An APK as published: what the report calls it, its address, and its size when the list of releases gives it."""
    where: str
    url: str
    size: int | None = None


def read_range(url: str, first: int, count: int) -> tuple[bytes, int]:
    """count bytes of the file at url from first, by one range request, and the size of the whole file."""
    last = first + count - 1
    request = urllib.request.Request(url, headers={"Range": f"bytes={first}-{last}", "User-Agent": AGENT})
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT) as response:
            if response.status != 206:
                raise site_apk.GuardError(f"{url} answers a range with {response.status}, not 206: it would send the "
                                          f"whole file, which is not taken")
            answered = (response.headers.get("Content-Range") or "").strip()
            span = re.fullmatch(r"bytes (\d+)-(\d+)/(\d+)", answered)
            if not span or (int(span[1]), int(span[2])) != (first, last):
                raise site_apk.GuardError(f"{url} answers bytes {first}-{last} with the range {answered!r}")
            data = response.read(count + 1)
    except urllib.error.HTTPError as exc:
        raise site_apk.GuardError(f"{url} answers {exc.code} ({exc.reason})") from exc
    except (urllib.error.URLError, http.client.HTTPException, OSError, ValueError) as exc:
        raise site_apk.GuardError(f"{url} cannot be read: {exc}") from exc
    if len(data) != count:
        raise site_apk.GuardError(f"{url} sends {len(data)} bytes for the {count} of bytes {first}-{last}")
    return data, int(span[3])


def signers(url: str, size: int | None = None) -> dict[str, list[dict]]:
    """Per scheme, the certificate of each signer of the APK at url (site_apk.schemes_of), read by ranges; size: the
    size of the file, where the list of releases gives it. GuardError when it cannot be read as an APK."""
    total = read_range(url, 0, 1)[1] if size is None else size

    def read(first: int, count: int) -> bytes:
        if count <= 0:
            return b""
        if count > MOST:
            raise site_apk.GuardError(f"{url}: a read of {count} bytes, more than the {MOST} the end of an APK or its "
                                      f"signing block needs")
        data, whole = read_range(url, first, count)
        if whole != total:
            raise site_apk.GuardError(f"{url} changed while it was read: {total} bytes, then {whole}")
        return data

    return site_apk.schemes_of(site_apk.signing_block_of(read, total, url))


def github_apks(releases: str = RELEASES) -> list[Published]:
    """Every APK of every release in the list at releases (GitHub's API, a hundred releases a page), as it lists them,
    with the size it gives. GuardError when the list does not come or is not one of releases."""
    found: list[Published] = []
    for page in range(1, PAGES + 1):
        request = urllib.request.Request(f"{releases}?per_page={PAGE}&page={page}",
                                         headers={"Accept": "application/vnd.github+json", "User-Agent": AGENT})
        try:
            with urllib.request.urlopen(request, timeout=TIMEOUT) as response:
                listed = json.load(response)
        except urllib.error.HTTPError as exc:
            raise site_apk.GuardError(f"the list of releases {releases} answers {exc.code} ({exc.reason})") from exc
        except (urllib.error.URLError, http.client.HTTPException, OSError, ValueError) as exc:
            raise site_apk.GuardError(f"the list of releases {releases} did not come: {exc}") from exc
        try:
            for release in listed:
                for asset in release.get("assets") or []:
                    name = asset["name"]
                    if name.lower().endswith(".apk"):
                        size = asset.get("size")
                        found.append(Published(f"GitHub {release['tag_name']}/{name}", asset["browser_download_url"],
                                               size if isinstance(size, int) and size > 0 else None))
        except (AttributeError, KeyError, TypeError) as exc:
            raise site_apk.GuardError(f"the list of releases {releases} is not one of releases: {exc!r}") from exc
        if len(listed) < PAGE:
            return found
    raise site_apk.GuardError(f"the list of releases {releases} goes on past {PAGES} pages")


def self_test() -> int:
    """scripts/test_published_apks.py, run against this copy of the check."""
    env = dict(os.environ, KQ_PUBLISHED_APKS=str(Path(__file__).resolve()))
    return subprocess.run([sys.executable, str(TESTS)], env=env, check=False).returncode


def main(argv: list[str] | None = None, certificate: str | None = None) -> int:
    """certificate: site_apk.CERTIFICATE unless a test names its own."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("urls", nargs="*", metavar="URL", help="these APKs only")
    parser.add_argument("--site", default=SITE_APK, help=f"the APK of the site (default {SITE_APK})")
    parser.add_argument("--releases", default=RELEASES, help=f"the list of releases (default {RELEASES})")
    parser.add_argument("--self-test", action="store_true", help="run scripts/test_published_apks.py")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    certificate = certificate or site_apk.CERTIFICATE
    listed = True
    if args.urls:
        items = [Published(url, url) for url in args.urls]
    else:
        items = [Published(args.site.split("//", 1)[-1], args.site)]
        try:
            items += github_apks(args.releases)
        except site_apk.GuardError as exc:
            print(f"ERROR: {exc}")
            listed = False
    good = refused = unread = 0
    for item in items:
        try:
            schemes = signers(item.url, item.size)
        except site_apk.GuardError as exc:
            unread += 1
            print(f"ERROR: {item.where}: {exc}")
            continue
        errors = site_apk.signer_refusals(schemes, certificate)
        if errors:
            refused += 1
            for error in errors:
                print(f"REFUSED: {item.where}: {error}")
        else:
            good += 1
            print(f"ok: {item.where}: {', '.join(sorted(schemes))}, by the Play App Signing certificate alone")
    print(f"{len(items)} APKs: {good} signed by the Play App Signing key alone, {refused} refused, {unread} not read"
          + ("" if listed else "; the list of releases did not come"))
    return 0 if listed and items and good == len(items) else 1


if __name__ == "__main__":
    sys.exit(main())
