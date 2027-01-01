#!/usr/bin/env python3
"""Tests of scripts/published_apks.py: the signers of the APKs published on khandaq.org and on GitHub Releases.

A server on this machine serves APKs made for the test the ways the two hosts serve them: khandaq.org answers every
range; the host of GitHub's release files answers a range from one byte to another, refuses one counted from the end
(501) and stands behind a redirect; the API lists the releases a hundred at a time. Where the Android SDK is, real
APKs signed by apksigner with keys made for the run are served too (the kit of check-site-apk-guard.py). Offline:

    python3 scripts/test_published_apks.py
"""
from __future__ import annotations

import contextlib
import hashlib
import http.server
import importlib.util
import io
import json
import os
import re
import shutil
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

SCRIPTS = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPTS))
import site_apk  # noqa: E402

# KQ_PUBLISHED_APKS runs the same tests against another copy of the check (a mutant).
CHECK = Path(os.environ.get("KQ_PUBLISHED_APKS", SCRIPTS / "published_apks.py"))
# The server is on this machine: no proxy of the system stands between.
os.environ["no_proxy"] = os.environ["NO_PROXY"] = "127.0.0.1,localhost"

V2, V3, V31, PADDING = 0x7109871A, 0xF05368C0, 0x1B93AD61, 0x42726577
PLAY = site_apk.fake_certificate("Android")
PINNED = hashlib.sha256(PLAY).hexdigest()
OTHER = site_apk.fake_certificate("Other", 2)
DEBUG = site_apk.fake_certificate(site_apk.DEBUG_COMMON_NAME, 3)
BOTH = {"v2": [{"sha256": PINNED, "cn": "Android"}], "v3": [{"sha256": PINNED, "cn": "Android"}]}
# A file stored in the zip, so the APK is larger than the end a reader takes at once (65557 bytes).
BIG = {"assets/big.bin": bytes(range(256)) * 1200}
_loaded = None


def check_module():
    """published_apks.py, loaded once; every test asks for it, so without it each test fails on its own."""
    global _loaded
    if _loaded is None:
        spec = importlib.util.spec_from_file_location("published_apks", CHECK)
        module = importlib.util.module_from_spec(spec)
        sys.modules["published_apks"] = module
        spec.loader.exec_module(module)
        _loaded = module
    return _loaded


class Host(http.server.ThreadingHTTPServer):
    """The server: routes by path, and what was asked of it and how many bytes of files it sent."""
    daemon_threads = True

    def __init__(self):
        super().__init__(("127.0.0.1", 0), Handler)
        self.routes: dict[str, tuple] = {}
        self.asked: list[tuple[str, str | None]] = []
        self.answered: dict[str, int] = {}
        self.sent = 0
        self.lock = threading.Lock()

    def url(self, path: str) -> str:
        return f"http://127.0.0.1:{self.server_address[1]}{path}"


class Handler(http.server.BaseHTTPRequestHandler):
    """A route is (kind, value): "site" a file that answers every range; "github" one that answers a range from a byte
    to a byte and refuses one from the end (501); "whole" one sent whole whatever is asked; "swapped" (first, second),
    a file replaced by another after its first answer; "moved" a redirect to another path; "api" the pages of the
    releases' list; "status" an answer of that code."""

    def log_message(self, *args):
        pass

    def do_GET(self):
        host: Host = self.server
        parts = urlsplit(self.path)
        wanted = self.headers.get("Range")
        with host.lock:
            host.asked.append((self.path, wanted))
            count = host.answered.get(parts.path, 0)
            host.answered[parts.path] = count + 1
        kind, value = host.routes.get(parts.path, ("status", 404))
        if kind == "status":
            return self.answer(value, b"no")
        if kind == "moved":
            self.send_response(302)
            self.send_header("Location", host.url(value))
            self.send_header("Content-Length", "0")
            self.end_headers()
            return None
        if kind == "api":
            query = parse_qs(parts.query)
            page = int(query.get("page", ["1"])[0])
            listed = value[page - 1] if page <= len(value) else []
            return self.answer(200, json.dumps(listed).encode("utf-8"), "application/json")
        body = (value[0] if count == 0 else value[1]) if kind == "swapped" else value
        if wanted is None or kind == "whole":
            return self.answer(200, body)
        span = re.fullmatch(r"bytes=(\d*)-(\d*)", wanted)
        if not span or not (span[1] or span[2]):
            return self.answer(416, b"")
        if not span[1]:
            if kind == "github":
                return self.answer(501, b"Unsupported client range")
            first, last = max(0, len(body) - int(span[2])), len(body) - 1
        else:
            first, last = int(span[1]), int(span[2]) if span[2] else len(body) - 1
        if first >= len(body):
            return self.answer(416, b"")
        last = min(last, len(body) - 1)
        self.send_response(206)
        self.send_header("Content-Type", "application/vnd.android.package-archive")
        self.send_header("Content-Range", f"bytes {first}-{last}/{len(body)}")
        self.send_header("Content-Length", str(last - first + 1))
        self.end_headers()
        self.write(body[first:last + 1])
        return None

    def answer(self, code: int, body: bytes, kind: str = "application/octet-stream"):
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.write(body)

    def write(self, data: bytes):
        try:
            self.wfile.write(data)
        except OSError:
            return  # the check closed the connection without reading on, as it does with a file sent whole
        with self.server.lock:
            self.server.sent += len(data)


class Case(unittest.TestCase):
    host: Host

    @classmethod
    def setUpClass(cls):
        cls.host = Host()
        threading.Thread(target=cls.host.serve_forever, daemon=True).start()
        cls.folder = tempfile.TemporaryDirectory(prefix="kq-published-apks-")

    @classmethod
    def tearDownClass(cls):
        cls.host.shutdown()
        cls.host.server_close()
        cls.folder.cleanup()

    def setUp(self):
        self.pa = check_module()
        with self.host.lock:
            self.host.routes.clear()
            self.host.asked.clear()
            self.host.answered.clear()
            self.host.sent = 0

    def apk(self, name: str, blocks: dict, big: bool = False) -> Path:
        path = Path(self.folder.name) / name
        site_apk.fake_apk(path, blocks, BIG if big else None)
        return path

    def serve(self, path: str, kind: str, value) -> str:
        self.host.routes[path] = (kind, value.read_bytes() if isinstance(value, Path) else value)
        return self.host.url(path)

    def run_main(self, *argv: str, certificate: str | None = PINNED) -> tuple[int, str]:
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = self.pa.main(list(argv), certificate=certificate)
        return code, out.getvalue()

    def ranges(self, path: str | None = None) -> list[str | None]:
        return [wanted for asked, wanted in self.host.asked if path is None or urlsplit(asked).path == path]


class Reading(Case):
    def test_an_apk_on_the_site_is_read_by_ranges_and_never_whole(self):
        url = self.serve("/downloads/khandaq-android.apk", "site", self.apk("good.apk", {V2: [PLAY], V3: [PLAY]}, True))
        self.assertEqual(self.pa.signers(url), BOTH)
        ranges = self.ranges()
        self.assertTrue(ranges and all(r and re.fullmatch(r"bytes=\d+-\d+", r) for r in ranges), ranges)
        spans = [int(r.split("-")[1]) - int(r[6:].split("-")[0]) + 1 for r in ranges]
        self.assertLessEqual(max(spans), 65557, ranges)
        self.assertLess(self.host.sent, 70_000, f"{self.host.sent} bytes of a file of {len(BIG['assets/big.bin'])}")

    def test_the_host_of_github_is_read_behind_its_redirect_and_asked_no_range_from_the_end(self):
        self.serve("/ummalife/khandaq/releases/download/v0.2.119/khandaq-android.apk", "moved", "/assets/1")
        self.serve("/assets/1", "github", self.apk("github.apk", {V2: [PLAY], V3: [PLAY]}, True))
        url = self.host.url("/ummalife/khandaq/releases/download/v0.2.119/khandaq-android.apk")
        self.assertEqual(self.pa.signers(url), BOTH)
        ranges = self.ranges("/assets/1")
        self.assertTrue(ranges and all(r and re.fullmatch(r"bytes=\d+-\d+", r) for r in ranges), ranges)

    def test_a_size_known_before_saves_the_request_that_asks_for_it(self):
        path = self.apk("sized.apk", {V2: [PLAY], V3: [PLAY]}, True)
        url = self.serve("/sized.apk", "github", path)
        self.assertEqual(self.pa.signers(url, path.stat().st_size), BOTH)
        self.assertNotIn("bytes=0-0", self.ranges(), self.ranges())

    def test_a_host_that_sends_the_whole_file_is_refused_at_its_first_answer(self):
        url = self.serve("/whole.apk", "whole", self.apk("whole.apk", {V2: [PLAY]}, True))
        with self.assertRaisesRegex(site_apk.GuardError, r"range"):
            self.pa.signers(url)
        self.assertEqual(len(self.host.asked), 1, self.host.asked)

    def test_a_file_that_is_not_an_apk_is_refused(self):
        url = self.serve("/page.html", "site", b"<html>" + b"x" * 1000 + b"</html>")
        with self.assertRaisesRegex(site_apk.GuardError, "not a zip archive"):
            self.pa.signers(url)

    def test_a_file_that_is_not_there_is_refused_with_the_answer(self):
        with self.assertRaisesRegex(site_apk.GuardError, "404"):
            self.pa.signers(self.host.url("/downloads/gone.apk"))

    def test_a_file_replaced_while_it_is_read_is_refused(self):
        first = self.apk("first.apk", {V2: [PLAY]}, True).read_bytes()
        second = self.apk("second.apk", {V2: [OTHER], V3: [OTHER]}, True).read_bytes()
        url = self.serve("/swapped.apk", "swapped", (first, second))
        with self.assertRaisesRegex(site_apk.GuardError, "changed while"):
            self.pa.signers(url)

    def test_a_signing_block_larger_than_one_read_may_bring_is_refused(self):
        path = self.apk("padded.apk", {V2: [PLAY], PADDING: [bytes(self.pa.MOST + 16)]})
        url = self.serve("/padded.apk", "site", path)
        with self.assertRaisesRegex(site_apk.GuardError, "more than"):
            self.pa.signers(url)
        self.assertLess(self.host.sent, 70_000)

    def test_a_server_gives_what_the_file_on_disk_gives(self):
        shapes = {
            "none": {}, "v2": {V2: [PLAY]}, "v2 v3": {V2: [PLAY], V3: [PLAY]}, "two": {V2: [PLAY, OTHER]},
            "rotation": {V2: [PLAY], V31: [OTHER]}, "padding": {V2: [PLAY], V3: [PLAY], PADDING: [bytes(3000)]},
        }
        for number, (name, blocks) in enumerate(shapes.items()):
            for big in (False, True):
                with self.subTest(name=name, big=big):
                    path = self.apk(f"shape-{number}-{int(big)}.apk", blocks, big)
                    url = self.serve(f"/shape-{number}-{int(big)}.apk", "github", path)
                    self.assertEqual(self.pa.signers(url), site_apk.schemes_of(site_apk.signing_block(path)))
        broken = self.apk("broken.apk", {V2: [PLAY]})
        data = bytearray(broken.read_bytes())
        at = data.find(site_apk.BLOCK_MAGIC)
        data[at - 8:at] = (int.from_bytes(data[at - 8:at], "little") + 1).to_bytes(8, "little")
        broken.write_bytes(bytes(data))
        url = self.serve("/broken.apk", "site", broken)
        with self.assertRaises(site_apk.GuardError) as on_disk:
            site_apk.signing_block(broken)
        with self.assertRaises(site_apk.GuardError) as served:
            self.pa.signers(url)
        self.assertEqual(str(served.exception).replace(url, broken.name), str(on_disk.exception))


class Rule(Case):
    def test_an_apk_signed_by_the_play_key_alone_passes(self):
        url = self.serve("/good.apk", "site", self.apk("good.apk", {V2: [PLAY], V3: [PLAY]}))
        code, out = self.run_main(url)
        self.assertEqual(code, 0, out)
        self.assertIn("ok: ", out)
        self.assertNotIn("REFUSED", out)

    def test_an_apk_of_another_key_is_refused_with_its_certificate(self):
        url = self.serve("/other.apk", "site", self.apk("other.apk", {V2: [OTHER], V3: [OTHER]}))
        code, out = self.run_main(url)
        self.assertEqual(code, 1, out)
        self.assertIn("REFUSED: ", out)
        self.assertIn("not the Play App Signing certificate", out)
        self.assertIn(hashlib.sha256(OTHER).hexdigest(), out)

    def test_refusals_of_the_signers(self):
        for name, blocks, needle in (
                ("the debug key", {V2: [DEBUG], V3: [DEBUG]}, "Android debug key"),
                ("v1 alone", {}, "not signed with APK Signature Scheme v2 or v3"),
                ("two signers", {V2: [PLAY, OTHER]}, "2 signers in its v2 block"),
                ("another key in v3", {V2: [PLAY], V3: [OTHER]}, "signed (v3) with the certificate"),
                ("a rotation to another key", {V2: [PLAY], V31: [OTHER]}, "signed (v3.1)")):
            with self.subTest(name):
                file = name.replace(" ", "-") + ".apk"
                url = self.serve(f"/{file}", "site", self.apk(file, blocks))
                code, out = self.run_main(url)
                self.assertEqual(code, 1, out)
                self.assertIn(needle, out)

    def test_one_apk_of_another_key_among_good_ones_fails_the_run_and_is_named_alone(self):
        good = self.apk("good.apk", {V2: [PLAY], V3: [PLAY]})
        first, second = self.serve("/a/good.apk", "site", good), self.serve("/b/good.apk", "github", good)
        other = self.serve("/c/other.apk", "site", self.apk("other.apk", {V2: [OTHER]}))
        code, out = self.run_main(first, other, second)
        self.assertEqual(code, 1, out)
        self.assertEqual(out.count("ok: "), 2, out)
        refused = [line for line in out.splitlines() if line.startswith("REFUSED: ")]
        self.assertTrue(refused and all(other in line for line in refused), out)

    def test_an_apk_that_cannot_be_read_fails_the_run(self):
        code, out = self.run_main(self.host.url("/gone.apk"))
        self.assertEqual(code, 1, out)
        self.assertIn("ERROR: ", out)

    def test_without_a_certificate_named_the_one_of_the_site_is_held(self):
        url = self.serve("/good.apk", "site", self.apk("good.apk", {V2: [PLAY], V3: [PLAY]}))
        code, out = self.run_main(url, certificate=None)
        self.assertEqual(code, 1, out)
        self.assertIn(site_apk.CERTIFICATE, out)
        self.assertEqual(self.pa.SITE_APK, f"https://khandaq.org/downloads/{site_apk.NAME}")
        self.assertEqual(self.pa.RELEASES, "https://api.github.com/repos/ummalife/khandaq/releases")


class Releases(Case):
    def serve_release_apks(self, other_tag: str | None = None) -> tuple[str, list[list[dict]]]:
        """The list of releases in two pages, 100 releases and then 3, the desktop's files in each; an APK (the good
        one, or at other_tag one of another key) in every tenth release and in the second of the last page, named as
        the releases named it since 0.2.111 or before."""
        files = {}
        for name, blocks in (("good", {V2: [PLAY], V3: [PLAY]}), ("other", {V2: [OTHER], V3: [OTHER]})):
            path = self.apk(f"{name}.apk", blocks, True)
            files[name] = (self.serve(f"/assets/{name}", "github", path), path.stat().st_size)
        listed = []
        for index in range(103):
            tag = f"v0.2.{300 - index}"
            assets = [{"name": "khandaq-windows-x86_64.zip", "size": 10, "browser_download_url": "x"},
                      {"name": "SHA256SUMS.txt", "size": 10, "browser_download_url": "x"}]
            if index % 10 == 0 or index == 101:
                url, size = files["other" if tag == other_tag else "good"]
                name = "khandaq-android.apk" if index % 20 == 0 else f"khandaq-{tag[1:]}.APK"
                assets.insert(1, {"name": name, "size": size, "browser_download_url": url})
            listed.append({"tag_name": tag, "assets": assets})
        pages = [listed[:100], listed[100:]]
        return self.serve("/repos/ummalife/khandaq/releases", "api", pages), pages

    def test_every_apk_of_every_release_is_listed_a_hundred_at_a_time(self):
        api, pages = self.serve_release_apks()
        listed = self.pa.github_apks(api)
        want = [(f"GitHub {release['tag_name']}/{asset['name']}", asset["browser_download_url"], asset["size"])
                for page in pages for release in page for asset in release["assets"]
                if asset["name"].lower().endswith(".apk")]
        self.assertEqual(len(want), 12)
        self.assertEqual([(item.where, item.url, item.size) for item in listed], want)
        queries = [parse_qs(urlsplit(asked).query) for asked, _ in self.host.asked]
        self.assertEqual([(q.get("per_page"), q.get("page")) for q in queries], [(["100"], ["1"]), (["100"], ["2"])])

    def test_no_arguments_check_the_site_and_every_release(self):
        api, _ = self.serve_release_apks()
        site = self.serve("/downloads/khandaq-android.apk", "site", self.apk("site.apk", {V2: [PLAY], V3: [PLAY]}))
        code, out = self.run_main("--site", site, "--releases", api)
        self.assertEqual(code, 0, out)
        oks = [line for line in out.splitlines() if line.startswith("ok: ")]
        self.assertEqual(len(oks), 13, out)
        self.assertIn(site.split("//")[1], oks[0])
        self.assertNotIn("bytes=0-0", self.ranges("/assets/good"))

    def test_a_release_apk_of_another_key_fails_the_run(self):
        api, _ = self.serve_release_apks(other_tag="v0.2.250")
        site = self.serve("/downloads/khandaq-android.apk", "site", self.apk("site.apk", {V2: [PLAY], V3: [PLAY]}))
        code, out = self.run_main("--site", site, "--releases", api)
        self.assertEqual(code, 1, out)
        refused = [line for line in out.splitlines() if line.startswith("REFUSED: ")]
        self.assertTrue(refused and all("v0.2.250" in line for line in refused), out)

    def test_a_list_that_does_not_come_fails_the_run(self):
        site = self.serve("/downloads/khandaq-android.apk", "site", self.apk("site.apk", {V2: [PLAY], V3: [PLAY]}))
        api = self.serve("/repos/ummalife/khandaq/releases", "status", 403)
        code, out = self.run_main("--site", site, "--releases", api)
        self.assertEqual(code, 1, out)
        self.assertIn("ERROR: ", out)
        self.assertIn("403", out)


class RealApks(Case):
    """APKs made by aapt2 and signed by apksigner, as Google Play's are, where the Android SDK and keytool are."""

    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        try:
            tools = site_apk.build_tools()
        except site_apk.GuardError as exc:
            cls.tearDownClass()
            raise unittest.SkipTest(f"no Android build-tools: {exc}") from exc
        java_home = os.environ.get("JAVA_HOME")
        keytool = shutil.which("keytool", path=os.pathsep.join(
            filter(None, [str(Path(java_home) / "bin") if java_home else None, os.environ.get("PATH")])))
        spec = importlib.util.spec_from_file_location("site_apk_guard", SCRIPTS / "check-site-apk-guard.py")
        guard = importlib.util.module_from_spec(spec)
        sys.modules["site_apk_guard"] = guard
        spec.loader.exec_module(guard)
        jar = guard.android_jar(tools)
        if not keytool or not jar:
            cls.tearDownClass()
            raise unittest.SkipTest("no keytool" if not keytool else "no platform android.jar")
        work = Path(cls.folder.name) / "real"
        work.mkdir()
        kit = guard.Kit(tools, jar, keytool, work)
        site, cls.certificate = kit.key("site", "CN=Khandaq Published Test")
        other, _ = kit.key("other", "CN=Khandaq Other Published Test")
        plain = kit.with_code(kit.unsigned("plain"), "big", BIG)
        cls.real = {
            "good": kit.sign(plain, "good", site),
            "other": kit.sign(plain, "other", other),
            "two": kit.sign(plain, "two", site, other, schemes=("--v3-signing-enabled", "false")),
            "v1": kit.sign(plain, "v1", site, schemes=("--v1-signing-enabled", "true", "--v2-signing-enabled",
                                                        "false", "--v3-signing-enabled", "false")),
        }

    def test_real_apks_are_read_from_a_server_as_from_the_disk_and_held_to_the_key(self):
        for name, path in self.real.items():
            with self.subTest(name):
                self.serve(f"/releases/download/v0.2.1/{name}.apk", "moved", f"/assets/{name}")
                self.serve(f"/assets/{name}", "github", path)
                url = self.host.url(f"/releases/download/v0.2.1/{name}.apk")
                self.assertEqual(self.pa.signers(url), site_apk.schemes_of(site_apk.signing_block(path)))
                code, out = self.run_main(url, certificate=self.certificate)
                self.assertEqual(code, 0 if name == "good" else 1, out)


if __name__ == "__main__":
    unittest.main()
