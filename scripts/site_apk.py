#!/usr/bin/env python3
"""The APK khandaq.org publishes for phones without Google services (SYS-07, docs/UPDATES.md section 12.6).

KHANDAQ (14.12.2026, the owner: an APK on khandaq.org/downloads from 0.2.111, inbox #144). From July (KHQ-01) the site
published no APK at all: build-android-trifa.sh could fall back to the debug keystore, whose password is public, or
leave an unsigned "release", and the deploy published whatever stood in dist/android. The APK comes back behind a
guard that does not care how the file was made, only what it is:

  * apksigner verifies it, and it is signed with APK Signature Scheme v2 or later by exactly one signer: an unsigned
    APK, or one whose signature is broken, is refused;
  * that signer's certificate is the Play App Signing certificate, the first of assetlinks.json: Google Play signs
    every copy it installs with that key, so the APK installs over a copy from Google Play, and Google Play updates a
    copy from here, each keeping the profile. Never the Android debug certificate (CN=Android Debug), whose key anyone
    can have, and no other key either;
  * Google Play's automatic protection is not in it (pairip: its Application, its LicenseActivity, the CHECK_LICENSE
    permission, its native library, and from 20.12.2026 its classes in the code of any dex): its license check stops
    the app on a phone without Google Play (inbox #63), the very phones the APK is for. Nor is it debuggable;
  * it is com.khandaq.messenger at the versionCode and versionName of app/build.gradle, the release it goes out with.

deploy-site.sh stages it as web/downloads/khandaq-android.apk only once this has said yes; the release key then signs
it as it signs the desktop files, and generate-update-manifest.py offers it on the channel android/direct.

    site_apk.py check APK [--root DIR]    the facts of APK as JSON, or why the site refuses it (exit 1)
    site_apk.py --self-test               the reading of the signing block, the tools' output and every refusal

The certificates are read here from the APK Signing Block (the v2, v3 and v3.1 blocks), so no tool's wording is
relied on; apksigner, of the newest build-tools under KHANDAQ_ANDROID_BUILD_TOOLS (the folder itself), ANDROID_HOME,
ANDROID_SDK_ROOT or ~/Library/Android/sdk, checks the signatures themselves, and aapt2 of the same folder reads the
manifest (on Windows apksigner.bat and aapt2.exe, as the SDK has them there). apksigner runs on the java of JAVA_HOME or
of the PATH. scripts/check-site-apk-guard.py runs the guard on real APKs made and signed for the test.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import mmap
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
import zlib
from collections.abc import Callable
from dataclasses import asdict, dataclass, field
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import update_manifest as um  # noqa: E402

ROOT = um.ROOT
# The file every page, the apps' Update and the checksum list name: one name, replaced at each release.
NAME = "khandaq-android.apk"
PACKAGE = "com.khandaq.messenger"
# The Play App Signing certificate (Play Console, App integrity): the SHA-256 of its DER. The first certificate of
# web/.well-known/assetlinks.json (scripts/generate-app-links.py), and UpdateCheck.PLAY_SIGNING_CERTIFICATE of the
# Android app, which puts a copy signed with it that anything but Google Play installed on the channel direct.
CERTIFICATE = "f6fad4e95decc59bb9df36710bf188a19de9b2a62ecf70980820eefc2cc7842a"
# The common name of the certificate a debug keystore is made with (Android Studio's, the Gradle plugin's, keytool's).
DEBUG_COMMON_NAME = "Android Debug"
# What Google Play's automatic protection puts into an app (seen in every APK Play made of 0.2.100 to 0.2.110).
PAIRIP_MANIFEST = ("com.pairip", "com.android.vending.CHECK_LICENSE")
PAIRIP_FILE = re.compile(r"(?:^|/)lib[^/]*pairip[^/]*\.so$|(?:^|/)com/pairip/", re.I)
# KHANDAQ (20.12.2026, main: Huawei refused an APK for this license wall): its classes in the code itself, as a dex
# names a class (the type descriptor Lcom/pairip/licensecheck/LicenseClient;) or as a string does
# (com.pairip.licensecheck.LicenseClient). The manifest and the file names can be clean while the code still checks
# the license, so every dex of the APK is read. The same separator on both sides: com/pairipx/ is not it.
PAIRIP_DEX = re.compile(rb"L?com([/.])pairip\1[A-Za-z0-9_$/.]*;?")
# The blocks of the APK Signing Block that hold signers, by scheme.
SCHEMES = {0x7109871A: "v2", 0xF05368C0: "v3", 0x1B93AD61: "v3.1"}
BLOCK_MAGIC = b"APK Sig Block 42"
TOOL_TIMEOUT = 600


class GuardError(Exception):
    """The guard could not look at the APK at all: no tools, a tool that did not run, not an APK."""


@dataclass
class Facts:
    # apksigner checked every signature and every digest of the APK.
    verified: bool = False
    verify_error: str = ""
    # Per scheme found in the signing block, the certificate of each signer: {"v2": [{"sha256", "cn"}], ...}.
    schemes: dict = field(default_factory=dict)
    package: str | None = None
    version_code: int | None = None
    version_name: str | None = None
    min_sdk: int | None = None
    debuggable: bool = False
    # Where Google Play's automatic protection was found; empty when it was not.
    pairip: list[str] = field(default_factory=list)


# ---- the APK Signing Block -----------------------------------------------------------------------

def _prefixed(data: bytes, pos: int) -> tuple[bytes, int]:
    """A value of the signing block: a 32-bit little-endian length, then that many bytes."""
    if pos + 4 > len(data):
        raise GuardError("the signing block ends in the middle of a length")
    length = int.from_bytes(data[pos:pos + 4], "little")
    if pos + 4 + length > len(data):
        raise GuardError("a value of the signing block runs past its end")
    return data[pos + 4:pos + 4 + length], pos + 4 + length


def signing_block_of(read: Callable[[int, int], bytes], total: int, name: str) -> dict[int, bytes]:
    """The id-value pairs of the APK Signing Block, which stands just before the central directory, of a file of total
    bytes whose parts read(first, count) gives; {} when the APK has none (signed with v1 alone, or not at all).
    signing_block reads a file here so; a file on a server is read the same way, a range at a time."""
    tail_start = max(0, total - 65557)
    tail = read(tail_start, total - tail_start)
    end = tail.rfind(b"PK\x05\x06")
    if end < 0 or end + 22 > len(tail):
        raise GuardError(f"{name} is not a zip archive")
    directory = int.from_bytes(tail[end + 16:end + 20], "little")
    if directory < 32 or directory > total:
        return {}
    footer = read(directory - 24, 24)
    if footer[8:] != BLOCK_MAGIC:
        return {}
    size = int.from_bytes(footer[:8], "little")
    start = directory - size - 8
    if start < 0 or int.from_bytes(read(start, 8), "little") != size:
        raise GuardError(f"{name}: the two sizes of the signing block disagree")
    limit = directory - 24 - (start + 8)
    block = read(start + 8, limit) if limit > 0 else b""
    pairs, pos = {}, 0
    while pos < len(block):
        length = int.from_bytes(block[pos:pos + 8], "little")
        if length < 4 or pos + 8 + length > len(block):
            raise GuardError(f"{name}: a pair of the signing block runs past its end")
        pairs[int.from_bytes(block[pos + 8:pos + 12], "little")] = bytes(block[pos + 12:pos + 8 + length])
        pos += 8 + length
    return pairs


def signing_block(apk: Path) -> dict[int, bytes]:
    """The id-value pairs of the APK Signing Block of a file here (signing_block_of)."""
    try:
        with open(apk, "rb") as handle, mmap.mmap(handle.fileno(), 0, access=mmap.ACCESS_READ) as data:
            return signing_block_of(lambda first, count: data[first:first + count], len(data), apk.name)
    except (OSError, ValueError) as exc:
        raise GuardError(f"{apk.name}: {exc}") from exc


def signer_certificates(value: bytes) -> list[bytes]:
    """The certificate of each signer of a v2, v3 or v3.1 block: the first of its signed data, which is the one that
    signed it (the others are the chain)."""
    signers, _ = _prefixed(value, 0)
    found, pos = [], 0
    while pos < len(signers):
        signer, pos = _prefixed(signers, pos)
        signed, _ = _prefixed(signer, 0)
        _digests, at = _prefixed(signed, 0)
        certificates, _ = _prefixed(signed, at)
        if not certificates:
            raise GuardError("a signer of the signing block has no certificate")
        first, _ = _prefixed(certificates, 0)
        found.append(first)
    return found


def _element(der: bytes, pos: int) -> tuple[int, int, int]:
    """(tag, where its value starts, where it ends) of the DER element at pos."""
    if pos + 2 > len(der):
        raise ValueError("DER ends early")
    tag, length, at = der[pos], der[pos + 1], pos + 2
    if length & 0x80:
        count = length & 0x7F
        if count == 0 or count > 4:
            raise ValueError("DER length")
        length, at = int.from_bytes(der[at:at + count], "big"), at + count
    if at + length > len(der):
        raise ValueError("DER runs past its end")
    return tag, at, at + length


def common_name(der: bytes) -> str | None:
    """The common name (CN) of a certificate's subject, or None when it has none or cannot be read."""
    try:
        _, at, _ = _element(der, 0)
        _, tbs, tbs_end = _element(der, at)
        fields, pos = [], tbs
        while pos < tbs_end:
            tag, start, end = _element(der, pos)
            fields.append((tag, start, end))
            pos = end
        # version [0] when present, then serialNumber, signature, issuer, validity, subject.
        subject = fields[(1 if fields[0][0] == 0xA0 else 0) + 4]
        pos = subject[1]
        while pos < subject[2]:
            _, set_start, set_end = _element(der, pos)
            inner = set_start
            while inner < set_end:
                _, pair_start, pair_end = _element(der, inner)
                _, oid_start, oid_end = _element(der, pair_start)
                _, value_start, value_end = _element(der, oid_end)
                if der[oid_start:oid_end] == b"\x55\x04\x03":
                    return der[value_start:value_end].decode("utf-8", "replace")
                inner = pair_end
            pos = set_end
    except (ValueError, IndexError):
        return None
    return None


def schemes_of(pairs: dict[int, bytes]) -> dict[str, list[dict]]:
    found = {}
    for block, scheme in SCHEMES.items():
        if block in pairs:
            found[scheme] = [{"sha256": hashlib.sha256(der).hexdigest(), "cn": common_name(der)}
                             for der in signer_certificates(pairs[block])]
    return found


# ---- what the tools print ------------------------------------------------------------------------

def parse_badging(text: str) -> dict:
    """The package, its versions, minSdk and whether it is debuggable, from `aapt2 dump badging`."""
    facts: dict = {"package": None, "version_code": None, "version_name": None, "min_sdk": None, "debuggable": False}
    for line in text.splitlines():
        line = line.strip()
        if line.startswith("package:"):
            for key, value in re.findall(r"(\w+)='([^']*)'", line):
                if key == "name":
                    facts["package"] = value
                elif key == "versionCode" and re.fullmatch(r"[1-9][0-9]{0,9}", value):
                    facts["version_code"] = int(value)
                elif key == "versionName":
                    facts["version_name"] = value
        elif re.fullmatch(r"minSdkVersion:'[0-9]{1,3}'", line):
            facts["min_sdk"] = int(line[len("minSdkVersion:'"):-1])
        elif line == "application-debuggable":
            facts["debuggable"] = True
    return facts


def pairip_marks(manifest_tree: str, entries: list[str]) -> list[str]:
    """Each trace of Google Play's automatic protection in the manifest (`aapt2 dump xmltree`) and the file names."""
    marks = sorted({mark for mark in re.findall(r'"([A-Za-z0-9_.$]+)"', manifest_tree)
                    if any(mark == p or mark.startswith(p + ".") for p in PAIRIP_MANIFEST)})
    marks += sorted(name for name in entries if PAIRIP_FILE.search(name))
    return marks


def pairip_in_dex(name: str, code: bytes) -> str | None:
    """`name (the first class of the automatic protection the dex names)`, or None when it names none."""
    found = PAIRIP_DEX.search(code)
    return f"{name} ({found.group(0).decode('ascii', 'replace')})" if found else None


def pairip_in_code(archive: zipfile.ZipFile) -> list[str]:
    """Each dex of the APK, wherever it lies in the archive, whose code names a class of the automatic protection; one
    dex is read at a time."""
    marks = []
    for info in archive.infolist():
        if info.filename.lower().endswith(".dex"):
            mark = pairip_in_dex(info.filename, archive.read(info))
            if mark:
                marks.append(mark)
    return marks


# ---- the tools -----------------------------------------------------------------------------------

def _version_key(name: str) -> tuple:
    return tuple(int(part) if part.isdigit() else -1 for part in re.split(r"[.-]", name))


def tool(folder: Path, name: str) -> Path | None:
    """The program called name in a build-tools folder, as this system runs it: apksigner and aapt2 on the Mac and
    Linux, apksigner.bat and aapt2.exe on Windows (by PATHEXT); None when the folder has none."""
    found = shutil.which(name, path=str(folder))
    return Path(found) if found else None


def build_tools() -> Path:
    """The build-tools folder with apksigner and aapt2: KHANDAQ_ANDROID_BUILD_TOOLS, else the newest of the SDK."""
    named = os.environ.get("KHANDAQ_ANDROID_BUILD_TOOLS")
    if named:
        folder = Path(named)
        if not (tool(folder, "apksigner") and tool(folder, "aapt2")):
            raise GuardError(f"KHANDAQ_ANDROID_BUILD_TOOLS={named} has no apksigner and aapt2")
        return folder
    for sdk in (os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
                str(Path.home() / "Library" / "Android" / "sdk")):
        if not sdk:
            continue
        found = [d for d in (Path(sdk) / "build-tools").glob("*") if tool(d, "apksigner") and tool(d, "aapt2")]
        if found:
            return max(found, key=lambda d: _version_key(d.name))
    raise GuardError("no Android build-tools with apksigner and aapt2: set ANDROID_HOME or KHANDAQ_ANDROID_BUILD_TOOLS")


def _run(command: list[str]) -> subprocess.CompletedProcess:
    env = dict(os.environ)
    java_home = env.get("JAVA_HOME")
    if java_home:
        env["PATH"] = str(Path(java_home) / "bin") + os.pathsep + env.get("PATH", "")
    try:
        return subprocess.run(command, capture_output=True, text=True, env=env, timeout=TOOL_TIMEOUT,
                              stdin=subprocess.DEVNULL)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise GuardError(f"{Path(command[0]).name} did not run: {exc}") from exc


def inspect(apk: Path, tools: Path | None = None) -> Facts:
    """What the APK is: its signers read from its signing block, its signatures checked by apksigner, its manifest
    read by aapt2."""
    if not apk.is_file():
        raise GuardError(f"{apk}: no such file")
    tools = tools or build_tools()
    facts = Facts()
    facts.schemes = schemes_of(signing_block(apk))
    apksigner = tool(tools, "apksigner") or tools / "apksigner"
    aapt2 = tool(tools, "aapt2") or tools / "aapt2"
    signed = _run([str(apksigner), "verify", str(apk)])
    facts.verified = signed.returncode == 0
    if not facts.verified:
        said = [line.strip() for line in (signed.stdout + signed.stderr).splitlines() if line.strip()]
        facts.verify_error = next((line for line in said if line.startswith("ERROR")),
                                  said[0] if said else f"apksigner exited {signed.returncode}")
    badging = _run([str(aapt2), "dump", "badging", str(apk)])
    if badging.returncode != 0:
        raise GuardError(f"aapt2 could not read {apk.name}: {(badging.stderr or badging.stdout).strip()[:300]}")
    for key, value in parse_badging(badging.stdout).items():
        setattr(facts, key, value)
    tree = _run([str(aapt2), "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)])
    if tree.returncode != 0:
        raise GuardError(f"aapt2 could not read the manifest of {apk.name}")
    try:
        with zipfile.ZipFile(apk) as archive:
            entries = archive.namelist()
            in_code = pairip_in_code(archive)
    except (OSError, zipfile.BadZipFile, EOFError, NotImplementedError, RuntimeError, zlib.error) as exc:
        raise GuardError(f"{apk.name} cannot be read as a zip archive: {exc}") from exc
    facts.pairip = pairip_marks(tree.stdout, entries) + in_code
    return facts


# ---- the rule ------------------------------------------------------------------------------------

def signer_refusals(schemes: dict[str, list[dict]], certificate: str | None = None) -> list[str]:
    """Why an APK whose signers are these (schemes_of) is not signed by the Play App Signing key alone; empty when it
    is. certificate: CERTIFICATE unless a test names its own."""
    certificate = certificate or CERTIFICATE
    errors = []
    if not ({"v2", "v3"} & set(schemes)):
        errors.append("it is not signed with APK Signature Scheme v2 or v3 (only v1, or not at all)")
    for scheme, signers in sorted(schemes.items()):
        if len(signers) != 1:
            errors.append(f"{len(signers)} signers in its {scheme} block: exactly one, the Play App Signing key, "
                          f"signs the site's APK")
    seen = set()
    for scheme, signers in sorted(schemes.items()):
        for signer in signers:
            if signer["sha256"] in seen or signer["sha256"] == certificate:
                seen.add(signer["sha256"])
                continue
            seen.add(signer["sha256"])
            if signer.get("cn") == DEBUG_COMMON_NAME:
                errors.append(f"signed ({scheme}) with an Android debug key (CN={DEBUG_COMMON_NAME}, "
                              f"{signer['sha256']}), whose key anyone can have (KHQ-01)")
            else:
                errors.append(f"signed ({scheme}) with the certificate {signer['sha256']} (CN={signer.get('cn')}), not "
                              f"the Play App Signing certificate {certificate}: it would not install over a copy from "
                              f"Google Play, nor Google Play over it")
    return errors


def refusals(facts: Facts, certificate: str | None = None, build: int | None = None,
             version: str | None = None) -> list[str]:
    """Why khandaq.org may not publish this APK; empty when it may. certificate: CERTIFICATE unless a test names its
    own; build and version: the release's, when known."""
    errors = []
    if not facts.verified:
        errors.append(f"apksigner does not verify it ({facts.verify_error or 'no reason given'}): an unsigned APK or "
                      f"a broken signature never goes out (KHQ-01)")
    errors += signer_refusals(facts.schemes, certificate)
    if facts.package != PACKAGE:
        errors.append(f"the package is {facts.package!r}, not {PACKAGE}")
    if facts.debuggable:
        errors.append("it is debuggable: a debug build never goes out")
    if facts.pairip:
        errors.append("it carries Google Play's automatic protection (" + ", ".join(facts.pairip) + "), whose license "
                      "check stops the app on a phone without Google Play: turn it off in Play Console (App integrity) "
                      "and take the APK Play makes of a bundle uploaded after that")
    if build is not None and facts.version_code != build:
        errors.append(f"versionCode {facts.version_code}, and the release is {build} (app/build.gradle)")
    if version is not None and facts.version_name != version:
        errors.append(f"versionName {facts.version_name!r}, and the release is {version!r} (app/build.gradle)")
    return errors


def check(apk: Path, root: Path | None = None, tools: Path | None = None,
          certificate: str | None = None) -> tuple[Facts, list[str]]:
    """The facts of apk and the refusals against the release of root (its app/build.gradle)."""
    facts = inspect(apk, tools)
    truth = um.project_truth(root)["android"] if root is not None else {}
    return facts, refusals(facts, certificate, truth.get("build"), truth.get("version"))


# ---- self-test -----------------------------------------------------------------------------------

def _der(tag: int, value: bytes) -> bytes:
    if len(value) < 0x80:
        return bytes([tag, len(value)]) + value
    size = len(value).to_bytes((len(value).bit_length() + 7) // 8, "big")
    return bytes([tag, 0x80 | len(size)]) + size + value


def fake_certificate(cn: str, serial: int = 1) -> bytes:
    """A DER certificate shaped as X.509 up to its subject: what common_name and the fingerprint read."""
    name = _der(0x30, _der(0x31, _der(0x30, _der(0x06, b"\x55\x04\x03") + _der(0x0C, cn.encode()))))
    tbs = _der(0x30, _der(0xA0, _der(0x02, b"\x02")) + _der(0x02, serial.to_bytes(2, "big"))
               + _der(0x30, _der(0x06, b"\x2a\x86\x48\x86\xf7\x0d\x01\x01\x0b")) + name
               + _der(0x30, b"") + name)
    return _der(0x30, tbs + _der(0x30, b"") + _der(0x03, b"\x00"))


def _lv(value: bytes) -> bytes:
    return len(value).to_bytes(4, "little") + value


def fake_apk(path: Path, blocks: dict[int, list[bytes]], files: dict[str, bytes] | None = None) -> None:
    """A zip with an APK Signing Block before its central directory, holding one signer per certificate given; files:
    more entries of the zip, stored before the block."""
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("AndroidManifest.xml", b"\x00")
        for entry, content in (files or {}).items():
            archive.writestr(entry, content)
    data = path.read_bytes()
    if not blocks:
        return
    end = data.rfind(b"PK\x05\x06")
    directory = int.from_bytes(data[end + 16:end + 20], "little")
    pairs = b""
    for block, certificates in blocks.items():
        signers = b"".join(_lv(_lv(_lv(b"") + _lv(_lv(der)) + _lv(b""))) for der in certificates)
        value = _lv(signers)
        pairs += (len(value) + 4).to_bytes(8, "little") + block.to_bytes(4, "little") + value
    size = len(pairs) + 24
    signing = size.to_bytes(8, "little") + pairs + size.to_bytes(8, "little") + BLOCK_MAGIC
    moved = directory + len(signing)
    eocd = data[end:end + 16] + moved.to_bytes(4, "little") + data[end + 20:]
    path.write_bytes(data[:directory] + signing + data[directory:end] + eocd)


BADGING = """package: name='com.khandaq.messenger' versionCode='10930' versionName='0.2.110' platformBuildVersionName='16'
minSdkVersion:'26'
targetSdkVersion:'36'
application: label='Khandaq' icon='res/mipmap-anydpi-v26/ic_launcher4.xml'
native-code: 'arm64-v8a' 'armeabi-v7a'
"""
# aapt2 dump xmltree of the APK Google Play made of 0.2.110 (10930), the lines of its automatic protection.
PAIRIP_TREE = """    E: application (line=184)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.pairip.application.Application" (Raw: "com.pairip.application.Application")
            A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.pairip.licensecheck.LicenseActivity" (Raw: "com.pairip.licensecheck.LicenseActivity")
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.android.vending.CHECK_LICENSE" (Raw: "com.android.vending.CHECK_LICENSE")
"""
CLEAN_TREE = """    E: application (line=184)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.zoffcc.applications.trifa.MainApplication" (Raw: "com.zoffcc.applications.trifa.MainApplication")
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.android.vending.CHECK_LICENSE_NOT" (Raw: "com.android.vending.CHECK_LICENSE_NOT")
"""
# A class of the license check as the code of an APK Play made of 0.2.110 names it.
LICENSE_CLASS = "Lcom/pairip/licensecheck/LicenseClient;"


def fake_dex(*strings: str) -> bytes:
    """A dex as far as the guard reads it: the magic and the rest of a header, then each string as a dex keeps it (its
    length as uleb128, its bytes, a NUL)."""
    body = b""
    for text in strings:
        size, length = len(text), b""
        while True:
            low, size = size & 0x7F, size >> 7
            length += bytes([low | (0x80 if size else 0)])
            if not size:
                break
        body += length + text.encode("utf-8") + b"\x00"
    return b"dex\n035\x00" + bytes(104) + body


def self_test() -> int:
    failures: list[str] = []
    play, debug, other = fake_certificate("Android"), fake_certificate(DEBUG_COMMON_NAME), fake_certificate("Other", 2)
    pinned = hashlib.sha256(play).hexdigest()
    if (common_name(play), common_name(debug), common_name(b"\x30\x03\x02\x01\x00")) != ("Android", DEBUG_COMMON_NAME,
                                                                                       None):
        failures.append("common_name does not read the subject")
    with tempfile.TemporaryDirectory(prefix="khandaq-site-apk-") as folder:
        def schemes(blocks: dict[int, list[bytes]]) -> dict:
            path = Path(folder) / "fake.apk"
            fake_apk(path, blocks)
            return schemes_of(signing_block(path))

        good = Facts(verified=True, schemes=schemes({0x7109871A: [play], 0xF05368C0: [play]}))
        for key, value in parse_badging(BADGING).items():
            setattr(good, key, value)
        if (good.package, good.version_code, good.version_name, good.min_sdk, good.debuggable) != (
                PACKAGE, 10930, "0.2.110", 26, False):
            failures.append(f"aapt2's badging read wrong: {asdict(good)}")
        if good.schemes != {"v2": [{"sha256": pinned, "cn": "Android"}], "v3": [{"sha256": pinned, "cn": "Android"}]}:
            failures.append(f"the signing block read wrong: {good.schemes}")
        if refusals(good, pinned, 10930, "0.2.110"):
            failures.append(f"the release's APK refused: {refusals(good, pinned, 10930, '0.2.110')}")

        def but(**changes) -> Facts:
            facts = Facts(**{**asdict(good), **changes})
            return facts

        # The license check in the code alone: a clean manifest and clean names, one dex naming its class, another a
        # string of it, and a dex that only looks like it (com/pairipx/, a bare word).
        coded = Path(folder) / "coded.apk"
        with zipfile.ZipFile(coded, "w") as archive:
            archive.writestr("AndroidManifest.xml", b"\x00")
            archive.writestr("classes.dex", fake_dex("Lcom/zoffcc/applications/trifa/MainActivity;",
                                                     "Lcom/pairipx/Other;", "com.pairipx.Other", "com/pairip.x", "pairip"))
            archive.writestr("classes2.dex", fake_dex("Ljava/lang/Object;", LICENSE_CLASS))
            archive.writestr("assets/extra.dex", fake_dex("com.pairip.licensecheck.LicenseClient"))
        with zipfile.ZipFile(coded) as archive:
            in_code = pairip_in_code(archive)
        if in_code != [f"classes2.dex ({LICENSE_CLASS})", "assets/extra.dex (com.pairip.licensecheck.LicenseClient)"]:
            failures.append(f"the license check in the code read wrong: {in_code}")
        if pairip_in_dex("classes.dex", fake_dex("Lcom/pairipx/Other;", "com.pairipx.Other", "com/pairip.x", "pairip")):
            failures.append("a dex that only looks like the license check was taken for it")

        cases = [
            ("unsigned", but(verified=False, verify_error="ERROR: Missing META-INF/MANIFEST.MF",
                             schemes=schemes({})), "does not verify"),
            ("no v2 or v3", but(schemes=schemes({})), "not signed with APK Signature Scheme v2"),
            ("a broken signature", but(verified=False, verify_error="ERROR: APK Signature Scheme v2 signer #1: "
                                                                    "digest did not verify"), "does not verify"),
            ("the debug key", but(schemes=schemes({0x7109871A: [debug]})), "Android debug key"),
            ("another key", but(schemes=schemes({0x7109871A: [other], 0xF05368C0: [other]})),
             "not the Play App Signing certificate"),
            ("another key in v3 only", but(schemes=schemes({0x7109871A: [play], 0xF05368C0: [other]})),
             "signed (v3) with the certificate"),
            ("a rotation to another key", but(schemes=schemes({0x7109871A: [play], 0x1B93AD61: [other]})),
             "signed (v3.1)"),
            ("two signers", but(schemes=schemes({0x7109871A: [play, other]})), "2 signers in its v2 block"),
            ("pairip in the manifest", but(pairip=pairip_marks(PAIRIP_TREE, [])), "automatic protection"),
            ("pairip's library", but(pairip=pairip_marks(CLEAN_TREE, ["lib/arm64-v8a/libpairipcore.so"])),
             "lib/arm64-v8a/libpairipcore.so"),
            ("pairip in the code", but(pairip=pairip_marks(CLEAN_TREE, ["classes.dex", "classes2.dex"]) + in_code),
             f"classes2.dex ({LICENSE_CLASS})"),
            ("debuggable", but(debuggable=parse_badging(BADGING + "application-debuggable\n")["debuggable"]),
             "debuggable"),
            ("another package", but(package=parse_badging(BADGING.replace(PACKAGE, "org.khandaq.messenger"))["package"]),
             "the package"),
        ]
        for name, facts, needle in cases:
            found = refusals(facts, pinned, 10930, "0.2.110")
            if not any(needle in error for error in found):
                failures.append(f"{name}: not refused for {needle!r}: {found}")
        if not any("versionCode 10930" in e for e in refusals(good, pinned, 10940, "0.2.110")):
            failures.append("an APK of another build was not refused")
        if not any("versionName" in e for e in refusals(good, pinned, 10930, "0.2.111")):
            failures.append("an APK of another version was not refused")
        if pairip_marks(CLEAN_TREE, ["lib/arm64-v8a/libjni-c-toxcore.so", "classes.dex"]):
            failures.append("a name that only starts like the license check was taken for it")
        if pairip_marks(PAIRIP_TREE, []) != ["com.android.vending.CHECK_LICENSE", "com.pairip.application.Application",
                                             "com.pairip.licensecheck.LicenseActivity"]:
            failures.append(f"pairip in the manifest read wrong: {pairip_marks(PAIRIP_TREE, [])}")
        broken = Path(folder) / "broken.apk"
        fake_apk(broken, {0x7109871A: [play]})
        data = bytearray(broken.read_bytes())
        at = data.find(BLOCK_MAGIC)
        data[at - 8:at] = (int.from_bytes(data[at - 8:at], "little") + 1).to_bytes(8, "little")
        broken.write_bytes(bytes(data))
        try:
            signing_block(broken)
            failures.append("a signing block whose sizes disagree was read")
        except GuardError:
            pass
    # The certificate is the one Android checks the app's links against first, and the package the release's.
    assetlinks = json.loads((ROOT / "web" / ".well-known" / "assetlinks.json").read_text(encoding="utf-8"))
    if assetlinks[0]["target"]["sha256_cert_fingerprints"][0].replace(":", "").lower() != CERTIFICATE:
        failures.append("CERTIFICATE is not the first certificate of web/.well-known/assetlinks.json")
    manifest = json.loads((ROOT / "web" / "release-manifest.json").read_text(encoding="utf-8"))
    if manifest["android"]["applicationId"] != PACKAGE:
        failures.append("PACKAGE is not the applicationId of web/release-manifest.json")
    for failure in failures:
        print(f"FAIL: {failure}", file=sys.stderr)
    if failures:
        return 1
    print(f"ok: site_apk.py self-test, {len(cases) + 10} cases")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--self-test", action="store_true")
    sub = parser.add_subparsers(dest="command")
    checking = sub.add_parser("check", help="the facts of an APK, or why the site refuses it")
    checking.add_argument("apk", type=Path)
    checking.add_argument("--root", type=Path, help="the checkout whose app/build.gradle names the release")
    args = parser.parse_args()
    if args.self_test:
        return self_test()
    if args.command != "check":
        parser.print_usage(sys.stderr)
        return 2
    try:
        facts, errors = check(args.apk, args.root)
    except (GuardError, um.Refused) as exc:
        print(f"ERROR: {args.apk.name}: {exc}", file=sys.stderr)
        return 1
    if errors:
        for error in errors:
            print(f"ERROR: {args.apk.name}: {error}", file=sys.stderr)
        return 1
    print(json.dumps(asdict(facts), sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
