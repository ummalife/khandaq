#!/usr/bin/env python3
"""Prove that khandaq.org publishes no APK but the release's own, signed by Google Play (SYS-07, KHQ-01).

KHANDAQ (14.12.2026). The site hosts an APK again (scripts/site_apk.py, docs/UPDATES.md section 12.6), five months
after KHQ-01 took it away because a misconfigured build could publish a debug-signed or unsigned one. "Refuses" is a
claim about behaviour, so this tries it:

  1. build-android-trifa.sh, with a stand-in gradle and apksigner: without the production keystore it stops and leaves
     neither khandaq-release.apk nor trifa-release.apk, even with a debug keystore at hand; with the keystore set, it
     signs with that one (so the refusal is not the only thing it can do).
  2. site_apk.py on real APKs, made by aapt2 and signed by apksigner with keys made by keytool for this run: unsigned,
     signed with v1 alone, with an Android debug key, with another key, by two signers, with Google Play's automatic
     protection in the manifest or (20.12.2026) in the code of a dex alone, debuggable, another package, another
     versionCode or versionName: each refused for its own reason; the release's APK let through, also with a dex of
     clean code. The key that stands for the Play App Signing key here is this run's,
     handed to the check as its certificate; the command line, which knows only Google Play's, refuses an APK of it.
  3. The step of deploy-site.sh that stages the APK (stage_site_apk), taken from the script and run in a scratch
     checkout whose site_apk.py trusts this run's key: a file that fails stops the deploy with nothing staged and the
     published signature left as it was; no file leaves the live APK; the release's APK is staged with its old
     signature dropped. And the script around it: the server no longer deletes khandaq-android.apk, the APK is staged
     before the checksum list is made, and the update manifest is told of it only when it was staged.
  4. verify-site-deploy.py, with the network stubbed: an offer on android/direct needs the APK served, as an APK.
  5. The server's nginx (infra/nginx/khandaq-static-site.locations.conf, which deploy-site.sh installs): the APK has an
     exact location of its own that serves it as application/vnd.android.package-archive (types { } and default_type,
     no add_header Content-Type beside them), with the site's root and security headers; the prefix /downloads/
     keeps the types of nginx for the other downloads. The mime.types of nginx has no apk: without that location the
     0.2.111 deploy served the APK as application/octet-stream, and its verification failed on it (14.12.2026).

Parts 2 and 3 need the Android SDK (build-tools with aapt2 and apksigner, a platform's android.jar) and keytool; without
them they are skipped, and said so. Parts 1, 4 and 5 always run (part 1 on Windows with Git for Windows, below).

On Windows (20.12.2026) the scripts run on the bash of Git for Windows: the bash.exe of System32, which a plain "bash"
finds first, starts WSL, where the paths of this side name nothing. They are handed paths with forward slashes, the
stand-ins are written with LF line ends, the deploy's step finds python3 as the Python that runs this, and the tools
are apksigner.bat and aapt2.exe (site_apk.tool). KHANDAQ_BASH names another bash; with none, parts 1 and 3 are skipped
there, and said so.

    scripts/check-site-apk-guard.py
"""
from __future__ import annotations

import contextlib
import hashlib
import importlib.util
import io
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"
sys.path.insert(0, str(SCRIPTS))
import site_apk  # noqa: E402

failures: list[str] = []
VERSION_CODE, VERSION_NAME = 10940, "0.2.111"


def expect(condition: bool, what: str) -> None:
    if not condition:
        failures.append(what)


def find_bash() -> str | None:
    """The bash that runs the scripts: KHANDAQ_BASH, else bash itself; on Windows the bash of Git for Windows, next to
    its git, as the bash.exe of System32 starts WSL. None on Windows without Git for Windows."""
    named = os.environ.get("KHANDAQ_BASH")
    if named:
        return named
    if os.name != "nt":
        return "bash"
    git = shutil.which("git")
    for folder in Path(git).resolve().parents if git else ():
        if (folder / "bin" / "bash.exe").is_file() and (folder / "usr" / "bin").is_dir():
            return str(folder / "bin" / "bash.exe")
    return None


# ---- 1. build-android-trifa.sh --------------------------------------------------------------------

FAKE_GRADLEW = """#!/bin/bash
mkdir -p app/build/outputs/apk/release
printf 'unsigned release bytes' > app/build/outputs/apk/release/app-release-unsigned.apk
"""
# Writes what it was asked into calls.txt and, for sign, an --out file naming the keystore.
FAKE_APKSIGNER = """#!/bin/bash
printf '%s\\n' "$*" >> "$(dirname "$0")/calls.txt"
out=""; ks=""
while [[ $# -gt 0 ]]; do
  case "$1" in --out) out="$2"; shift ;; --ks) ks="$2"; shift ;; esac
  shift
done
[[ -n "$out" ]] && printf 'signed with %s' "$ks" > "$out"
exit 0
"""


def check_build_script(work: Path, bash: str) -> None:
    repo = work / "repo"
    (repo / "scripts").mkdir(parents=True)
    shutil.copy2(SCRIPTS / "build-android-trifa.sh", repo / "scripts" / "build-android-trifa.sh")
    app = repo / "khandaq-android-trifa" / "android-refimpl-app"
    app.mkdir(parents=True)
    # LF line ends on every system: bash reads a CR as part of the line.
    (app / "gradlew").write_bytes(FAKE_GRADLEW.encode())
    (app / "gradlew").chmod(0o755)
    tools = work / "sdk" / "build-tools" / "99.0.0"
    tools.mkdir(parents=True)
    (tools / "apksigner").write_bytes(FAKE_APKSIGNER.encode())
    (tools / "apksigner").chmod(0o755)
    home = work / "home"
    (home / ".android").mkdir(parents=True)
    (home / ".android" / "debug.keystore").write_bytes(b"a debug keystore, password android")
    keystore = work / "production.keystore"
    keystore.write_bytes(b"the production keystore")
    dist = repo / "dist" / "android"
    calls = tools / "calls.txt"

    def run(extra: dict[str, str]) -> subprocess.CompletedProcess:
        env = {key: value for key, value in os.environ.items() if not key.startswith("KHANDAQ_")}
        env.update(HOME=home.as_posix(), ANDROID_HOME=(work / "sdk").as_posix(),
                   ANDROID_DEBUG_KEYSTORE=(home / ".android" / "debug.keystore").as_posix())
        env.update(extra)
        for name in ("khandaq-release.apk", "trifa-release.apk"):
            (dist / name).unlink(missing_ok=True)
        calls.unlink(missing_ok=True)
        return subprocess.run([bash, (repo / "scripts" / "build-android-trifa.sh").as_posix()], capture_output=True,
                              text=True, env=env, timeout=120)

    for name, extra in (("no keystore set", {}),
                        ("a keystore that is not there", {"KHANDAQ_ANDROID_KEYSTORE": (work / "missing").as_posix(),
                                                          "KHANDAQ_ANDROID_STORE_PASS": "secret"}),
                        ("a keystore without its password", {"KHANDAQ_ANDROID_KEYSTORE": keystore.as_posix()})):
        done = run(extra)
        expect(done.returncode == 1 and "production keystore not found" in done.stderr,
               f"build-android-trifa.sh, {name}: exit {done.returncode}, {done.stderr.strip()[-200:]!r}")
        made = sorted(p.name for p in dist.glob("*")) if dist.is_dir() else []
        expect("khandaq-release.apk" not in made and "trifa-release.apk" not in made,
               f"build-android-trifa.sh, {name}: it left a release APK: {made}")
        expect(not calls.exists(), f"build-android-trifa.sh, {name}: apksigner was called: {calls.read_text()!r}"
               if calls.exists() else "")
    done = run({"KHANDAQ_ANDROID_KEYSTORE": keystore.as_posix(), "KHANDAQ_ANDROID_STORE_PASS": "secret"})
    signed = (dist / "khandaq-release.apk").read_text() if (dist / "khandaq-release.apk").is_file() else ""
    expect(done.returncode == 0 and signed == f"signed with {keystore.as_posix()}",
           f"build-android-trifa.sh with the production keystore: exit {done.returncode}, {signed!r}, "
           f"{done.stderr.strip()[-200:]!r}")
    source = (SCRIPTS / "build-android-trifa.sh").read_text(encoding="utf-8")
    code = "\n".join(line for line in source.splitlines() if not line.lstrip().startswith("#"))
    expect("pass:android" not in code and "debug.keystore" not in code,
           "build-android-trifa.sh: a line that is not a comment names the debug keystore or its password")
    print("ok: build-android-trifa.sh stops without the production keystore and leaves no release APK")


# ---- 2. site_apk.py on real APKs ------------------------------------------------------------------

def android_jar(tools: Path) -> Path | None:
    platforms = tools.parent.parent / "platforms"
    jars = [p / "android.jar" for p in platforms.glob("android-*") if (p / "android.jar").is_file()]
    return max(jars, key=lambda p: site_apk._version_key(p.parent.name.split("-", 1)[1])) if jars else None


MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{package}"
    android:versionCode="{code}" android:versionName="{name}">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36"/>
{permission}  <application android:label="Guard"{application}>
{activity}  </application>
</manifest>
"""


def fake_root(where: Path) -> Path:
    """A checkout as far as project_truth reads it: the release 0.2.111 (10940)."""
    gradle = where / "khandaq-android-trifa" / "android-refimpl-app" / "app" / "build.gradle"
    gradle.parent.mkdir(parents=True)
    gradle.write_text(f"    minSdkVersion 26\n    versionCode {VERSION_CODE}\n    versionName \"{VERSION_NAME}\"\n")
    pbx = where / "khandaq-ios" / "Antidote.xcodeproj" / "project.pbxproj"
    pbx.parent.mkdir(parents=True)
    pbx.write_text("CURRENT_PROJECT_VERSION = 143042;\nMARKETING_VERSION = 1.4.41;\nIPHONEOS_DEPLOYMENT_TARGET = 15.0;\n")
    return where


class Kit:
    """aapt2, apksigner and keytool, and the APKs this run makes with them."""

    def __init__(self, tools: Path, jar: Path, keytool: str, work: Path):
        self.tools, self.jar, self.keytool, self.work = tools, jar, keytool, work
        self.aapt2 = site_apk.tool(tools, "aapt2") or tools / "aapt2"
        self.apksigner = site_apk.tool(tools, "apksigner") or tools / "apksigner"
        self.env = dict(os.environ)
        java_home = self.env.get("JAVA_HOME")
        if java_home:
            self.env["PATH"] = str(Path(java_home) / "bin") + os.pathsep + self.env.get("PATH", "")

    def run(self, *command: str) -> None:
        done = subprocess.run(list(command), capture_output=True, text=True, env=self.env, timeout=300,
                              stdin=subprocess.DEVNULL)
        if done.returncode != 0:
            raise RuntimeError(f"{Path(command[0]).name} failed: {(done.stderr or done.stdout).strip()[-400:]}")

    def key(self, name: str, dname: str) -> tuple[Path, str]:
        store = self.work / f"{name}.p12"
        self.run(self.keytool, "-genkeypair", "-keystore", str(store), "-storetype", "PKCS12", "-storepass",
                 "guardtest", "-keypass", "guardtest", "-alias", name, "-keyalg", "RSA", "-keysize", "2048",
                 "-validity", "2", "-dname", dname)
        exported = self.work / f"{name}.der"
        self.run(self.keytool, "-exportcert", "-keystore", str(store), "-storepass", "guardtest", "-alias", name,
                 "-file", str(exported))
        return store, hashlib.sha256(exported.read_bytes()).hexdigest()

    def unsigned(self, name: str, package: str = site_apk.PACKAGE, code: int = VERSION_CODE,
                 version: str = VERSION_NAME, pairip: bool = False, debuggable: bool = False) -> Path:
        manifest = self.work / f"{name}.xml"
        manifest.write_text(MANIFEST.format(
            package=package, code=code, name=version,
            permission=('  <uses-permission android:name="com.android.vending.CHECK_LICENSE"/>\n' if pairip else ""),
            application=(' android:name="com.pairip.application.Application"' if pairip else "")
            + (' android:debuggable="true"' if debuggable else ""),
            activity=('    <activity android:name="com.pairip.licensecheck.LicenseActivity" android:exported="false"/>\n'
                      if pairip else "")))
        out = self.work / f"{name}-unsigned.apk"
        self.run(str(self.aapt2), "link", "-o", str(out), "-I", str(self.jar), "--manifest", str(manifest))
        return out

    def with_code(self, unsigned: Path, name: str, dex: dict[str, bytes]) -> Path:
        """A copy of an unsigned APK with these dex files in it: its manifest and its other names stay as they were."""
        out = self.work / f"{name}-unsigned.apk"
        shutil.copyfile(unsigned, out)
        with zipfile.ZipFile(out, "a") as archive:
            for entry, code in dex.items():
                archive.writestr(entry, code)
        return out

    def sign(self, unsigned: Path, name: str, *keys: Path, schemes: tuple[str, ...] = ()) -> Path:
        out = self.work / f"{name}.apk"
        command = [str(self.apksigner), "sign"]
        for index, store in enumerate(keys):
            if index:
                command.append("--next-signer")
            command += ["--ks", str(store), "--ks-pass", "pass:guardtest"]
        command += [*schemes, "--out", str(out), str(unsigned)]
        self.run(*command)
        return out


def check_real_apks(kit: Kit, root: Path) -> tuple[Path, str, dict[str, Path]]:
    site, site_cert = kit.key("site", "CN=Khandaq Guard Test")
    debug, _ = kit.key("debug", "CN=Android Debug,O=Android,C=US")
    other, _ = kit.key("other", "CN=Khandaq Other Test")
    plain = kit.unsigned("plain")
    clean_code = site_apk.fake_dex("Lcom/zoffcc/applications/trifa/MainActivity;", "Ljava/lang/Object;")
    apks = {
        "good": kit.sign(plain, "good", site),
        "good with code": kit.sign(kit.with_code(plain, "code-clean", {"classes.dex": clean_code}), "code-clean", site),
        "the license check in the code": kit.sign(kit.with_code(plain, "code-pairip", {
            "classes.dex": clean_code,
            "classes2.dex": site_apk.fake_dex("Ljava/lang/Object;", site_apk.LICENSE_CLASS)}), "code-pairip", site),
        "unsigned": plain,
        "v1 alone": kit.sign(plain, "v1", site, schemes=("--v1-signing-enabled", "true", "--v2-signing-enabled",
                                                         "false", "--v3-signing-enabled", "false")),
        "the debug key": kit.sign(plain, "debug", debug),
        "another key": kit.sign(plain, "other", other),
        "two signers": kit.sign(plain, "two", site, other, schemes=("--v3-signing-enabled", "false")),
        "automatic protection": kit.sign(kit.unsigned("pairip", pairip=True), "pairip", site),
        "debuggable": kit.sign(kit.unsigned("debuggable", debuggable=True), "debuggable", site),
        "another package": kit.sign(kit.unsigned("package", package="org.khandaq.messenger"), "package", site),
        "another versionCode": kit.sign(kit.unsigned("code", code=10930), "code", site),
        "another versionName": kit.sign(kit.unsigned("name", version="0.2.110"), "name", site),
    }
    needles = {
        "unsigned": "does not verify",
        "v1 alone": "not signed with APK Signature Scheme v2",
        "the debug key": "Android debug key",
        "another key": "not the Play App Signing certificate",
        "two signers": "2 signers in its v2 block",
        "automatic protection": "com.pairip.application.Application",
        "the license check in the code": f"classes2.dex ({site_apk.LICENSE_CLASS})",
        "debuggable": "debuggable",
        "another package": "the package is 'org.khandaq.messenger'",
        "another versionCode": "versionCode 10930",
        "another versionName": "versionName '0.2.110'",
    }
    facts, errors = site_apk.check(apks["good"], root, kit.tools, site_cert)
    expect(not errors and facts.version_code == VERSION_CODE and facts.version_name == VERSION_NAME,
           f"the release's APK, signed with this run's stand-in for the Play key, was refused: {errors}")
    facts, errors = site_apk.check(apks["good with code"], root, kit.tools, site_cert)
    expect(not errors and not facts.pairip, f"the release's APK with a dex of clean code was refused: {errors}")
    for name, needle in needles.items():
        _, errors = site_apk.check(apks[name], root, kit.tools, site_cert)
        expect(any(needle in error for error in errors), f"{name}: not refused for {needle!r}: {errors}")
    _, errors = site_apk.check(apks["automatic protection"], root, kit.tools, site_cert)
    expect(any("CHECK_LICENSE" in e and "LicenseActivity" in e for e in errors),
           f"automatic protection: not every trace named: {errors}")
    cli = subprocess.run([sys.executable, str(SCRIPTS / "site_apk.py"), "check", str(apks["good"]), "--root",
                          str(root)], capture_output=True, text=True, timeout=300)
    expect(cli.returncode == 1 and "not the Play App Signing certificate" in cli.stderr,
           f"site_apk.py check, which trusts Google Play's key alone, took an APK of another: {cli.returncode}, "
           f"{cli.stderr.strip()[-300:]!r}")
    print(f"ok: site_apk.py let the release's APK through and refused {len(needles)} others, each for its reason")
    return apks["good"], site_cert, apks


# ---- 3. the deploy's step -------------------------------------------------------------------------

def function_of(script: str, name: str) -> str:
    found = re.search(r"^" + re.escape(name) + r"\(\) \{\n.*?^\}\n", script, re.S | re.M)
    if not found:
        raise SystemExit(f"FAIL: scripts/deploy-site.sh has no {name} function")
    return found.group(0)


def check_deploy_script(script: str) -> None:
    purge = [line for line in script.splitlines() if "rm -f" in line and "SHA256SUMS.android.txt" in line]
    expect(len(purge) == 1 and "khandaq-android.apk" not in purge[0] and "khandaq-release.apk" in purge[0],
           f"deploy-site.sh: the server's purge must take the old khandaq-release.apk and SHA256SUMS.android.txt and "
           f"leave khandaq-android.apk: {purge}")
    calls = [m.start() for m in re.finditer(r"^stage_site_apk$", script, re.M)]
    defined = script.find("stage_site_apk() {")
    first_merge = re.search(r"^merge_checksums$", script, re.M)
    generator = script.find('UPDATE_V2=(python3 "$ROOT/scripts/generate-update-manifest.py")')
    expect(len(calls) == 1 and defined >= 0 and first_merge is not None and generator >= 0
           and defined < calls[0] < generator < first_merge.start(),
           "deploy-site.sh: stage_site_apk must be defined, then called once, before the update manifest is written "
           "and before the checksum list is made")
    told = re.search(r'if \[\[ \$SITE_APK_STAGED -eq 1 \]\]; then\n\s+UPDATE_V2\+=\(--direct-apk "\$DL/'
                     + re.escape(site_apk.NAME) + r'"\)\nfi', script)
    expect(told is not None, "deploy-site.sh: the update manifest must be told of the APK only when it was staged")


WRAPPER = """import sys
sys.path.insert(0, {scripts!r})
import site_apk
site_apk.CERTIFICATE = {certificate!r}
sys.exit(site_apk.main())
"""


def check_deploy_step(work: Path, script: str, good: Path, certificate: str, apks: dict[str, Path],
                      bash: str) -> None:
    root = fake_root(work / "checkout")
    (root / "scripts").mkdir()
    (root / "scripts" / "site_apk.py").write_text(WRAPPER.format(scripts=str(SCRIPTS), certificate=certificate))
    downloads = root / "web" / "downloads"
    downloads.mkdir(parents=True)
    dist = root / "dist" / "android"
    dist.mkdir(parents=True)
    program = ("set -euo pipefail\nROOT=\"$1\"\nDL=\"$2\"\nSITE_APK_STAGED=0\n" + function_of(script, "drop_stale_sig")
               + function_of(script, "stage_site_apk") + "stage_site_apk\necho \"STAGED=$SITE_APK_STAGED\"\n")
    old_signature = b"the signature published with the APK before"
    # The step runs python3, which Windows may lack, or answer with the stand-in of its Store: there, this Python.
    path = os.environ.get("PATH", "")
    if os.name == "nt":
        shim = work / "bin"
        shim.mkdir()
        (shim / "python3").write_bytes(f'#!/bin/bash\nexec "{Path(sys.executable).as_posix()}" "$@"\n'.encode())
        path = str(shim) + os.pathsep + path

    def run(apk: Path | None, named: str | None = None) -> subprocess.CompletedProcess:
        (downloads / site_apk.NAME).unlink(missing_ok=True)
        (downloads / f"{site_apk.NAME}.sig").write_bytes(old_signature)
        (dist / site_apk.NAME).unlink(missing_ok=True)
        if apk is not None:
            shutil.copy2(apk, dist / site_apk.NAME)
        env = {key: value for key, value in os.environ.items() if key != "KHANDAQ_ANDROID_APK"}
        env["PATH"] = path
        if named is not None:
            env["KHANDAQ_ANDROID_APK"] = named
        return subprocess.run([bash, "-c", program, "stage", root.as_posix(), downloads.as_posix()],
                              capture_output=True, text=True, env=env, timeout=300)

    def unchanged() -> bool:
        return (not (downloads / site_apk.NAME).exists()
                and (downloads / f"{site_apk.NAME}.sig").read_bytes() == old_signature)

    done = run(None)
    expect(done.returncode == 0 and "STAGED=0" in done.stdout and unchanged(),
           f"the deploy with no APK: {done.returncode}, {done.stdout!r}, {done.stderr.strip()[-200:]!r}")
    done = run(None, (work / "nowhere.apk").as_posix())
    expect(done.returncode != 0 and unchanged(), "the deploy went on with KHANDAQ_ANDROID_APK naming no file")
    for name in ("unsigned", "the debug key", "another key", "automatic protection", "the license check in the code",
                 "another versionCode"):
        done = run(apks[name])
        expect(done.returncode != 0 and "STAGED" not in done.stdout and unchanged(),
               f"the deploy staged an APK with {name}: {done.returncode}, {done.stdout!r}")
    done = run(good)
    staged = downloads / site_apk.NAME
    expect(done.returncode == 0 and "STAGED=1" in done.stdout and staged.is_file()
           and staged.read_bytes() == good.read_bytes() and not (downloads / f"{site_apk.NAME}.sig").exists(),
           f"the release's APK was not staged with its old signature dropped: {done.returncode}, {done.stdout!r}, "
           f"{done.stderr.strip()[-300:]!r}")
    elsewhere = work / "kit" / "khandaq-0.2.111-10940.apk"
    elsewhere.parent.mkdir()
    shutil.copy2(good, elsewhere)
    done = run(None, str(elsewhere))
    expect(done.returncode == 0 and "STAGED=1" in done.stdout and staged.read_bytes() == good.read_bytes(),
           f"the APK named by KHANDAQ_ANDROID_APK was not staged: {done.returncode}, {done.stderr.strip()[-200:]!r}")
    print("ok: deploy-site.sh stages the release's APK and stops on any other, with nothing changed")


# ---- 4. verify-site-deploy.py ---------------------------------------------------------------------

def check_verify() -> None:
    spec = importlib.util.spec_from_file_location("verify_site_deploy", SCRIPTS / "verify-site-deploy.py")
    verify = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(verify)
    offers = {"platforms": {"android": {"enabled": True, "channels": {"direct": {"build": VERSION_CODE}}}}}
    cases = (("served as an APK", offers, (200, {"content-type": "application/vnd.android.package-archive"}, b""), 0),
             ("served as anything", offers, (200, {"content-type": "application/octet-stream"}, b""), 1),
             ("not served", offers, (404, {}, b""), 1),
             ("not offered", {"platforms": {"android": {"enabled": True, "channels": {}}}}, None, 0))
    for name, manifest, answer, failed in cases:
        verify.failures.clear()
        asked = []
        verify.get = lambda url, **kwargs: (asked.append(url), answer)[1]
        with contextlib.redirect_stdout(io.StringIO()):
            verify.check_direct_apk("https://khandaq.org", manifest)
        expect(len(verify.failures) == failed and (answer is not None or not asked),
               f"verify-site-deploy.py, android/direct {name}: {verify.failures}, asked {asked}")
    print("ok: verify-site-deploy.py holds an offer on android/direct to the APK served")


# ---- 5. the server's nginx -----------------------------------------------------------------------

NGINX_LOCATIONS = ROOT / "infra" / "nginx" / "khandaq-static-site.locations.conf"


def location_body(text: str, head: str) -> str | None:
    """The body of the location block that opens with head, comments left out, or None when there is none."""
    code = "\n".join(line.split("#", 1)[0] for line in text.splitlines())
    at = code.find(head)
    if at < 0:
        return None
    start = code.index("{", at)
    depth = 0
    for i in range(start, len(code)):
        depth += {"{": 1, "}": -1}.get(code[i], 0)
        if depth == 0:
            return " ".join(code[start + 1:i].split())
    return None


def check_nginx() -> None:
    text = NGINX_LOCATIONS.read_text(encoding="utf-8")
    where = f"{NGINX_LOCATIONS.name}, location = /downloads/{site_apk.NAME}"
    apk = location_body(text, f"location = /downloads/{site_apk.NAME} {{")
    expect(apk is not None, f"{where}: there is none, so nginx serves the APK as application/octet-stream")
    if apk is not None:
        expect(re.search(r"(^| )types \{ ?\}", apk) is not None, f"{where}: no types {{ }}")
        expect("default_type application/vnd.android.package-archive;" in apk,
               f"{where}: not default_type application/vnd.android.package-archive")
        expect("content-type" not in apk.lower(), f"{where}: an add_header Content-Type beside default_type")
        expect("root /var/www/khandaq-site;" in apk, f"{where}: not the site's root")
        expect("include /etc/nginx/snippets/khandaq-security-headers.conf;" in apk, f"{where}: no security headers")
    downloads = location_body(text, "location ^~ /downloads/ {")
    expect(downloads is not None and not re.search(r"(^| )(types|default_type) ", downloads),
           f"{NGINX_LOCATIONS.name}: location ^~ /downloads/ changes the types of the other downloads")
    print("ok: nginx serves the site's APK as an APK, in a location of its own")


def main() -> int:
    script = (SCRIPTS / "deploy-site.sh").read_text(encoding="utf-8")
    with tempfile.TemporaryDirectory(prefix="khandaq-site-apk-guard-") as folder:
        work = Path(folder)
        bash = find_bash()
        if bash:
            check_build_script(work / "build", bash)
        else:
            print("SKIP: parts 1 and 3 (the scripts): no bash of Git for Windows; KHANDAQ_BASH names one")
        check_deploy_script(script)
        check_verify()
        check_nginx()
        try:
            tools = site_apk.build_tools()
        except site_apk.GuardError as exc:
            tools = None
            print(f"SKIP: parts 2 and 3 (real APKs, the deploy's step): {exc}")
        keytool = shutil.which("keytool", path=os.pathsep.join(
            filter(None, [str(Path(os.environ["JAVA_HOME"]) / "bin") if os.environ.get("JAVA_HOME") else None,
                          os.environ.get("PATH")])))
        jar = android_jar(tools) if tools else None
        if tools and (not keytool or not jar):
            print(f"SKIP: parts 2 and 3: {'no keytool' if not keytool else 'no platform android.jar'}")
        elif tools:
            (work / "apks").mkdir()
            kit = Kit(tools, jar, keytool, work / "apks")
            good, certificate, apks = check_real_apks(kit, fake_root(work / "root"))
            if bash:
                check_deploy_step(work / "deploy", script, good, certificate, apks, bash)
    for failure in failures:
        print(f"FAIL: {failure}", file=sys.stderr)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
