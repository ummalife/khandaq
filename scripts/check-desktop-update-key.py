#!/usr/bin/env python3
"""KHANDAQ (0.2.66): the desktop app trusts the key the releases are signed with, and nothing else.

The app updates itself only from a manifest the release key has signed (src/net/updatemanifest.cpp),
and that key is compiled into it. If the key in the app and the key that signs the releases ever
part, every app in the field stops updating at once, silently, and the only way back is a download
by hand; if the app trusted any other key, whoever holds that key could install code on every
desktop. So this holds, on every pull request:

  * the key compiled into the app is the release key published in web/downloads
    (KHANDAQ-RELEASE-SIGNING.pub and the releases@khandaq.org line of allowed_signers), and is a
    well-formed Ed25519 key;
  * the throwaway key that signs the test fixtures (test/net/update/) is not the release key and is
    nowhere in the app's sources;
  * the app and the release scripts agree on the manifest's name, schema, signature namespace and
    the file each platform downloads (scripts/desktop_update_manifest.py, sign-desktop-artifacts.sh);
  * every release build script turns the update on and the QA mode off (UPDATE_CHECK=ON,
    UPDATE_CHECK_QA=OFF): a QA build follows another manifest and trusts the test key;
  * task 15: the signer signs the update manifest of every platform (khandaq-update.json) in the
    namespace the release scripts and the shared vectors use (scripts/update_manifest.py,
    tools/updates/), and the throwaway key of the signature vectors is not the release key;
  * task 15: the Android app trusts the release key alone (UpdateCheck.RELEASE_KEY) and asks the
    manifest and signature the release publishes, with the schema and namespace they are written in
    (UpdatePolicy); neither throwaway key is in its sources.
  * task 15: the app asks khandaq-update.json, and reads it with the schema, the namespace and the
    file of each channel the reference has (src/net/updatepolicy.*); the older manifest stays the
    release scripts' for the desktops before it.
  * task 15: the iOS app trusts the release key alone too (UpdateCheck.releaseKey) and asks what the
    Android app asks (UpdatePolicy.manifestURL, signatureURL, schema and namespace); neither
    throwaway key is in its sources.
  * SYS-07: the certificate that puts an Android copy on the channel direct
    (UpdateCheck.PLAY_SIGNING_CERTIFICATE) is the one the site publishes an APK of (site_apk.py
    CERTIFICATE): with another, the copies offered the APK would be the ones it does not install over.

    scripts/check-desktop-update-key.py
    scripts/check-desktop-update-key.py --self-test   # every check must catch the mutant made for it
"""
from __future__ import annotations

import base64
import json
import re
import struct
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import desktop_update_manifest as dum  # noqa: E402
import site_apk  # noqa: E402
import update_manifest as um  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
APP = "khandaq-desktop/src/net/updatemanifest.cpp"
APP_HEADER = "khandaq-desktop/src/net/updatemanifest.h"
POLICY = "khandaq-desktop/src/net/updatepolicy.cpp"
POLICY_HEADER = "khandaq-desktop/src/net/updatepolicy.h"
PUB = "web/downloads/KHANDAQ-RELEASE-SIGNING.pub"
SIGNERS = "web/downloads/allowed_signers"
TEST_KEY = "khandaq-desktop/test/net/update/update-test.pub"
SIGNER = "scripts/sign-desktop-artifacts.sh"
BUILD_SCRIPTS = ("scripts/build-macos.sh", "scripts/build-linux.sh", "scripts/build-linux-docker.sh",
                 "khandaq-desktop/windows/cross-compile/build.sh")
APP_SOURCES = "khandaq-desktop/src"
SSHSIG_VECTORS = "tools/updates/sshsig_vectors.json"
ANDROID_SOURCES = "khandaq-android-trifa/android-refimpl-app/app/src/main/java"
ANDROID_CHECK = ANDROID_SOURCES + "/com/zoffcc/applications/trifa/UpdateCheck.java"
ANDROID_POLICY = ANDROID_SOURCES + "/com/zoffcc/applications/trifa/UpdatePolicy.java"
IOS_SOURCES = "khandaq-ios/Antidote"
IOS_CHECK = IOS_SOURCES + "/UpdateCheck.swift"
IOS_POLICY = IOS_SOURCES + "/UpdatePolicy.swift"


def constant(text: str, name: str, where: str, errors: list[str]) -> str | None:
    found = re.findall(r"constexpr\s+char\s+" + re.escape(name) + r"\[\]\s*=\s*\"([^\"]*)\";", text)
    if len(found) != 1:
        errors.append(f"{where}: {name} is not defined exactly once ({len(found)} found): the check "
                      f"has drifted from the code, and a vacuous pass is worse than none")
        return None
    return found[0]


def java_constant(text: str, name: str, where: str, errors: list[str]) -> str | None:
    """A `static final String` of a Java source: a literal, or another constant of it plus a literal."""
    found = re.findall(r"static\s+final\s+String\s+" + re.escape(name) + r"\s*=\s*([^;]+);", text)
    if len(found) != 1:
        errors.append(f"{where}: {name} is not defined exactly once ({len(found)} found): the check "
                      f"has drifted from the code, and a vacuous pass is worse than none")
        return None
    value = ""
    for part in found[0].split("+"):
        part = part.strip()
        literal = re.fullmatch(r"\"([^\"\\]*)\"", part)
        if literal:
            value += literal.group(1)
        elif re.fullmatch(r"[A-Z_]+", part) and part != name:
            inner = java_constant(text, part, where, errors)
            if inner is None:
                return None
            value += inner
        else:
            errors.append(f"{where}: {name} is not a literal the check can read: {found[0]}")
            return None
    return value


def swift_constant(text: str, name: str, where: str, errors: list[str]) -> str | None:
    """A `static let` String of a Swift source: a literal, or another constant of it plus a literal."""
    found = re.findall(r"static\s+let\s+" + re.escape(name) + r"\s*=\s*([^\n]+)", text)
    if len(found) != 1:
        errors.append(f"{where}: {name} is not defined exactly once ({len(found)} found): the check "
                      f"has drifted from the code, and a vacuous pass is worse than none")
        return None
    value = ""
    for part in found[0].split("+"):
        part = part.strip()
        literal = re.fullmatch(r"\"([^\"\\]*)\"", part)
        own = re.fullmatch(r"(?:[A-Z][A-Za-z]*\.)?([a-z][A-Za-z]*)", part)
        if literal:
            value += literal.group(1)
        elif own and own.group(1) != name:
            inner = swift_constant(text, own.group(1), where, errors)
            if inner is None:
                return None
            value += inner
        else:
            errors.append(f"{where}: {name} is not a literal the check can read: {found[0]}")
            return None
    return value


def ed25519_blob(blob: str, where: str, errors: list[str]) -> bytes | None:
    try:
        raw = base64.b64decode(blob, validate=True)
    except ValueError:
        errors.append(f"{where}: the key is not base64")
        return None
    try:
        length = struct.unpack_from(">I", raw, 0)[0]
        kind = raw[4:4 + length]
        key_length = struct.unpack_from(">I", raw, 4 + length)[0]
        key = raw[8 + length:8 + length + key_length]
    except struct.error:
        errors.append(f"{where}: not an OpenSSH public key")
        return None
    if kind != b"ssh-ed25519" or key_length != 32 or len(raw) != 8 + length + 32:
        errors.append(f"{where}: not an Ed25519 key, or with bytes after it")
        return None
    return key


def problems(files: dict[str, str]) -> list[str]:
    errors: list[str] = []
    app, header = files[APP], files[APP_HEADER]

    # The key.
    app_key = constant(app, "releaseKeyBlob", APP, errors)
    pub = files[PUB].split()
    pub_key = pub[1] if len(pub) >= 2 and pub[0] == "ssh-ed25519" else None
    if pub_key is None:
        errors.append(f"{PUB}: not an ssh-ed25519 public key line")
    signer_keys = []
    for line in files[SIGNERS].splitlines():
        fields = line.split()
        if fields and fields[0] == dum.IDENTITY:
            signer_keys += [fields[i + 1] for i, f in enumerate(fields[:-1]) if f == "ssh-ed25519"]
    if len(signer_keys) != 1:
        errors.append(f"{SIGNERS}: {dum.IDENTITY} must have exactly one ssh-ed25519 key, has {len(signer_keys)}")
    if app_key is not None:
        ed25519_blob(app_key, APP, errors)
        if app_key != pub_key:
            errors.append(f"{APP}: the app trusts a key that is not {PUB}; every app would refuse the "
                          f"releases signed with it")
        if signer_keys and app_key != signer_keys[0]:
            errors.append(f"{APP}: the app's key is not the one {SIGNERS} gives {dum.IDENTITY}")
    test = files[TEST_KEY].split()
    test_key = test[1] if len(test) >= 2 else None
    if test_key is None or test_key == pub_key:
        errors.append(f"{TEST_KEY}: the test key must be a throwaway key of its own, not the release key")
    elif any(test_key in text for path, text in files.items() if path.startswith(APP_SOURCES + "/")):
        errors.append(f"{APP_SOURCES}: the test key is in the app's sources; only a QA build "
                      f"(UPDATE_CHECK_QA_KEY) may trust a key other than the release key")

    # The names the app and the scripts must agree on.
    url = constant(app, "productionManifest", APP, errors)
    if url is not None and url != f"https://khandaq.org/downloads/{um.MANIFEST_NAME}":
        errors.append(f"{APP}: the app asks {url}, the release publishes /downloads/{um.MANIFEST_NAME}")
    for name, want in (("schema", um.SCHEMA), ("signatureNameSpace", um.NAMESPACE)):
        got = constant(files[POLICY_HEADER], name, POLICY_HEADER, errors)
        if got is not None and got != want:
            errors.append(f"{POLICY_HEADER}: {name} is {got!r}, the release scripts and the vectors use {want!r}")
    channel_files = dict(re.findall(r"\{QStringLiteral\(\"([a-z]+/[a-z]+)\"\),\s*QStringLiteral\(\"([^\"]+)\"\)\}",
                                    files[POLICY]))
    want_files = {f"{platform}/{channel}": file for (platform, channel), file in um.ref.DESKTOP_FILES.items()}
    if channel_files != want_files:
        errors.append(f"{POLICY}: the channels and files the app knows {channel_files} are not the ones the "
                      f"release writes {want_files}")
    for name, want in (("schema", dum.SCHEMA), ("signatureNameSpace", dum.NAMESPACE)):
        got = constant(header, name, APP_HEADER, errors)
        if got is not None and got != want:
            errors.append(f"{APP_HEADER}: {name} is {got!r}, the release scripts use {want!r}")
    signer = files[SIGNER]
    for name, want in (("UPDATE_MANIFEST", dum.MANIFEST_NAME), ("UPDATE_NAMESPACE", dum.NAMESPACE)):
        got = re.findall(r"^" + name + r"=\"([^\"]*)\"$", signer, re.M)
        if got != [want]:
            errors.append(f"{SIGNER}: {name} is {got}, the app reads {want!r}")
    for name, want in (("UPDATE_MANIFEST_V2", um.MANIFEST_NAME), ("UPDATE_NAMESPACE_V2", um.NAMESPACE)):
        got = re.findall(r"^" + name + r"=\"([^\"]*)\"$", signer, re.M)
        if got != [want]:
            errors.append(f"{SIGNER}: {name} is {got}, the apps read {want!r}")
    if um.NAMESPACE in (dum.NAMESPACE, "khandaq-release") or um.MANIFEST_NAME == dum.MANIFEST_NAME:
        errors.append("the update manifest of every platform must have a name and a namespace of its own")
    try:
        vectors_key = json.loads(files[SSHSIG_VECTORS])["publicKey"]
    except (ValueError, KeyError, TypeError):
        vectors_key = None
        errors.append(f"{SSHSIG_VECTORS}: no publicKey")
    if vectors_key is not None and (vectors_key == pub_key or vectors_key == app_key):
        errors.append(f"{SSHSIG_VECTORS}: the vectors must be signed by a throwaway key, not the release key")
    if vectors_key is not None and any(vectors_key in text for path, text in files.items()
                                       if path.startswith(ANDROID_SOURCES + "/")):
        errors.append(f"{ANDROID_SOURCES}: the key of the signature vectors is in the Android app's sources")

    # The Android app (task 15).
    android_key = java_constant(files[ANDROID_CHECK], "RELEASE_KEY", ANDROID_CHECK, errors)
    if android_key is not None:
        ed25519_blob(android_key, ANDROID_CHECK, errors)
        if android_key != pub_key:
            errors.append(f"{ANDROID_CHECK}: the Android app trusts a key that is not {PUB}; every phone "
                          f"would refuse the manifests signed with it")
    if test_key is not None and any(test_key in text for path, text in files.items()
                                    if path.startswith(ANDROID_SOURCES + "/")):
        errors.append(f"{ANDROID_SOURCES}: the desktop test key is in the Android app's sources")
    certificate = java_constant(files[ANDROID_CHECK], "PLAY_SIGNING_CERTIFICATE", ANDROID_CHECK, errors)
    if certificate is not None and certificate != site_apk.CERTIFICATE:
        errors.append(f"{ANDROID_CHECK}: PLAY_SIGNING_CERTIFICATE is {certificate!r}, and khandaq.org publishes the APK "
                      f"of {site_apk.CERTIFICATE} (scripts/site_apk.py): the copies on the channel direct would be "
                      f"the ones it does not install over")
    policy = files[ANDROID_POLICY]
    for name, want in (("MANIFEST_URL", f"https://khandaq.org/downloads/{um.MANIFEST_NAME}"),
                       ("SIGNATURE_URL", f"https://khandaq.org/downloads/{um.SIGNATURE_NAME}"),
                       ("SCHEMA", um.SCHEMA), ("NAMESPACE", um.NAMESPACE)):
        got = java_constant(policy, name, ANDROID_POLICY, errors)
        if got is not None and got != want:
            errors.append(f"{ANDROID_POLICY}: {name} is {got!r}, the release publishes {want!r}")

    # The iOS app (task 15).
    ios_key = swift_constant(files[IOS_CHECK], "releaseKey", IOS_CHECK, errors)
    if ios_key is not None:
        ed25519_blob(ios_key, IOS_CHECK, errors)
        if ios_key != pub_key:
            errors.append(f"{IOS_CHECK}: the iOS app trusts a key that is not {PUB}; every iPhone "
                          f"would refuse the manifests signed with it")
    for key, what in ((test_key, "the desktop test key"), (vectors_key, "the key of the signature vectors")):
        if key is not None and any(key in text for path, text in files.items() if path.startswith(IOS_SOURCES + "/")):
            errors.append(f"{IOS_SOURCES}: {what} is in the iOS app's sources")
    ios_policy = files[IOS_POLICY]
    for name, want in (("manifestURL", f"https://khandaq.org/downloads/{um.MANIFEST_NAME}"),
                       ("signatureURL", f"https://khandaq.org/downloads/{um.SIGNATURE_NAME}"),
                       ("schema", um.SCHEMA), ("namespace", um.NAMESPACE)):
        got = swift_constant(ios_policy, name, IOS_POLICY, errors)
        if got is not None and got != want:
            errors.append(f"{IOS_POLICY}: {name} is {got!r}, the release publishes {want!r}")

    app_files = dict(re.findall(r"\{QStringLiteral\(\"([a-z0-9_-]+)\"\),\s*QStringLiteral\(\"([^\"]+)\"\)\}", app))
    if app_files != dum.PLATFORM_FILES:
        errors.append(f"{APP}: the platforms and files the app knows {app_files} are not the ones the "
                      f"release writes {dum.PLATFORM_FILES}")

    # The release builds.
    for path in BUILD_SCRIPTS:
        text = files[path]
        configures = len(re.findall(r"^\s*-DCMAKE_BUILD_TYPE=", text, re.M))
        if configures == 0:
            errors.append(f"{path}: no cmake configure found: the check has drifted from the script")
        if len(re.findall(r"^\s*-DUPDATE_CHECK=ON\b", text, re.M)) != configures:
            errors.append(f"{path}: every configure must say -DUPDATE_CHECK=ON")
        if len(re.findall(r"^\s*-DUPDATE_CHECK_QA=OFF\b", text, re.M)) != configures:
            errors.append(f"{path}: every configure must say -DUPDATE_CHECK_QA=OFF")
        if re.search(r"UPDATE_CHECK_QA=(?:ON|1|TRUE|YES)|UPDATE_CHECK=OFF", text, re.I):
            errors.append(f"{path}: a release build with the QA mode on, or without the update")
    return errors


def read_files() -> dict[str, str]:
    files = {}
    for path in (APP, APP_HEADER, POLICY, POLICY_HEADER, PUB, SIGNERS, TEST_KEY, SIGNER, SSHSIG_VECTORS,
                 *BUILD_SCRIPTS):
        files[path] = (ROOT / path).read_text(encoding="utf-8")
    for source in sorted((ROOT / APP_SOURCES).rglob("*")):
        if source.suffix in (".cpp", ".h", ".mm", ".c") and source.is_file():
            files.setdefault(source.relative_to(ROOT).as_posix(), source.read_text(encoding="utf-8", errors="replace"))
    for source in sorted((ROOT / ANDROID_SOURCES).rglob("*")):
        if source.suffix in (".java", ".kt") and source.is_file():
            files.setdefault(source.relative_to(ROOT).as_posix(), source.read_text(encoding="utf-8", errors="replace"))
    for source in sorted((ROOT / IOS_SOURCES).rglob("*")):
        if source.suffix in (".swift", ".m", ".h") and source.is_file():
            files.setdefault(source.relative_to(ROOT).as_posix(), source.read_text(encoding="utf-8", errors="replace"))
    return files


def self_test() -> int:
    files = read_files()
    if problems(files):
        print("FAIL: check-desktop-update-key.py self-test: the files as they are do not pass:", file=sys.stderr)
        for error in problems(files):
            print(f"  - {error}", file=sys.stderr)
        return 1
    app_key = re.search(r"releaseKeyBlob\[\] = \"([^\"]+)\"", files[APP]).group(1)
    test_key = files[TEST_KEY].split()[1]
    vectors_key = json.loads(files[SSHSIG_VECTORS])["publicKey"]
    other = "AAAAC3NzaC1lZDI1NTE5AAAAI" + app_key[25:-4] + ("AAAA" if not app_key.endswith("AAAA") else "BBBB")
    mutants = [
        ("another key in the app", APP, app_key, other),
        ("the test key in the app", APP, app_key, test_key),
        ("a broken key in the app", APP, app_key, app_key[:-8]),
        ("another key published", PUB, app_key, other),
        ("another key for the identity", SIGNERS, app_key, other),
        ("the release key as the test key", TEST_KEY, test_key, app_key),
        ("another manifest address", APP, "downloads/khandaq-update.json", "downloads/update.json"),
        ("the app asks the manifest of the older desktops", APP, "downloads/khandaq-update.json",
         "downloads/khandaq-desktop-update.json"),
        ("another namespace in the reader", POLICY_HEADER, '"khandaq-update";', '"khandaq-desktop-update";'),
        ("another schema in the reader", POLICY_HEADER, '"khandaq-update/2"', '"khandaq-update/3"'),
        ("another file for a channel", POLICY, 'QStringLiteral("khandaq-messenger_amd64.deb")',
         'QStringLiteral("khandaq.deb")'),
        ("a channel the release does not write", POLICY, 'QStringLiteral("linux/portable")',
         'QStringLiteral("linux/appimage")'),
        ("another namespace in the app", APP_HEADER, '"khandaq-desktop-update";', '"khandaq-release";'),
        ("another namespace in the signer", SIGNER, 'UPDATE_NAMESPACE="khandaq-desktop-update"',
         'UPDATE_NAMESPACE="khandaq-release"'),
        ("another schema", APP_HEADER, '"khandaq-desktop-update/1"', '"khandaq-desktop-update/2"'),
        ("another namespace for every platform in the signer", SIGNER, 'UPDATE_NAMESPACE_V2="khandaq-update"',
         'UPDATE_NAMESPACE_V2="khandaq-release"'),
        ("another name for every platform in the signer", SIGNER, 'UPDATE_MANIFEST_V2="khandaq-update.json"',
         'UPDATE_MANIFEST_V2="update.json"'),
        ("the release key signs the vectors", SSHSIG_VECTORS, vectors_key, app_key),
        ("another file for a platform", APP, 'QStringLiteral("khandaq-macos.zip")', 'QStringLiteral("khandaq.zip")'),
        ("the QA mode in a release build", "scripts/build-macos.sh", "-DUPDATE_CHECK_QA=OFF", "-DUPDATE_CHECK_QA=ON"),
        ("no update in a release build", "khandaq-desktop/windows/cross-compile/build.sh",
         "-DUPDATE_CHECK=ON", "-DUPDATE_CHECK=OFF"),
        ("another key in the Android app", ANDROID_CHECK, app_key, other),
        ("the vectors' key in the Android app", ANDROID_CHECK, app_key, vectors_key),
        ("the desktop test key in the Android app", ANDROID_CHECK, app_key, test_key),
        ("another manifest address on Android", ANDROID_POLICY, "downloads/khandaq-update.json\"",
         "downloads/update.json\""),
        ("another signature address on Android", ANDROID_POLICY, 'MANIFEST_URL + ".sig"', 'MANIFEST_URL + ".asc"'),
        ("another schema on Android", ANDROID_POLICY, '"khandaq-update/2"', '"khandaq-update/3"'),
        ("another namespace on Android", ANDROID_POLICY, 'NAMESPACE = "khandaq-update"',
         'NAMESPACE = "khandaq-release"'),
        ("another certificate for the channel direct", ANDROID_CHECK, site_apk.CERTIFICATE,
         "d9afbb34ad2ed18d48263812143eb04a9de944b6ca1e88aacaa5635848bf4c5e"),
        ("the certificate in capitals", ANDROID_CHECK, site_apk.CERTIFICATE, site_apk.CERTIFICATE.upper()),
        ("another key in the iOS app", IOS_CHECK, app_key, other),
        ("the vectors' key in the iOS app", IOS_CHECK, app_key, vectors_key),
        ("the desktop test key in the iOS app", IOS_CHECK, app_key, test_key),
        ("another manifest address on iOS", IOS_POLICY, "downloads/khandaq-update.json\"",
         "downloads/update.json\""),
        ("another signature address on iOS", IOS_POLICY, 'manifestURL + ".sig"', 'manifestURL + ".asc"'),
        ("another schema on iOS", IOS_POLICY, '"khandaq-update/2"', '"khandaq-update/3"'),
        ("another namespace on iOS", IOS_POLICY, 'namespace = "khandaq-update"', 'namespace = "khandaq-release"'),
    ]
    survived = []
    for name, path, old, new in mutants:
        if old not in files[path]:
            survived.append(f"{name}: `{old}` is not in {path} (the self-test has drifted)")
            continue
        mutated = dict(files)
        mutated[path] = files[path].replace(old, new, 1)
        if not problems(mutated):
            survived.append(f"{name}: not caught")
    if survived:
        print("FAIL: check-desktop-update-key.py self-test:", file=sys.stderr)
        for line in survived:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-desktop-update-key.py self-test, {len(mutants)} mutants caught")
    return 0


def main() -> int:
    if sys.argv[1:] == ["--self-test"]:
        return self_test()
    if sys.argv[1:]:
        print("usage: check-desktop-update-key.py [--self-test]", file=sys.stderr)
        return 2
    errors = problems(read_files())
    if errors:
        for error in errors:
            print(f"::error::{error}", file=sys.stderr)
        return 1
    print("ok: the desktop, Android and iOS apps trust the release key alone, and agree with the release scripts")
    return 0


if __name__ == "__main__":
    sys.exit(main())
