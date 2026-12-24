#!/usr/bin/env python3
"""KHANDAQ (24.12.2026): an APK goes onto a test device only through scripts/qa-require-debug-apk.sh.

A test profile of a release build joins Khandaq Community at its first start: KhandaqCommunity.qaKeepsOut reads the
files that keep a test profile out (qa-no-community, qa-join-community) in a debug build only, and run-as, which puts
them there, does not work on a release build. Five QA scripts of this folder installed
dist/android/khandaq-release.apk on emulators by default, and every other one took whatever APK its environment named;
the emulators' own kits checked for the name of that file in the dex, which every build has, so a release build went
through them as well.

The rule: every `adb ... install` of a shell script in scripts/ runs right after the gate, on the same APK, and the
script stops when the gate refuses. "Right after" is the last line of code above the install (blank lines and
comments between them are fine), written as

    bash "$ROOT/scripts/qa-require-debug-apk.sh" "$APK" || exit 3
    adb_dev "$dev" install -r "$APK" >>"$OUT/install-$dev.log" 2>&1

Only the scripts in RELEASE_OFFLINE, whose purpose is the release build itself, may pass --release-offline to the
gate; it then takes a release build only with KQ_QA_RELEASE_OFFLINE=1 set by hand.

    python3 -I scripts/check-qa-emulator-apk.py --check

The check also proves itself: the rule on samples that keep it and samples that break it, and the gate's answers
with a stand-in for aapt. Stdlib only, offline. Never passes vacuously: it fails when it finds fewer installs than
MIN_INSTALLS.
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
import tempfile

ROOT = os.environ.get("KHANDAQ_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCRIPTS = os.path.join(ROOT, "scripts")
GATE = os.path.join(SCRIPTS, "qa-require-debug-apk.sh")

# 16 scripts held 18 installs on 24.12.2026. The floor makes losing sight of them a failure.
MIN_INSTALLS = 12

# The scripts whose purpose is the release build: the gate takes one there only with KQ_QA_RELEASE_OFFLINE=1.
RELEASE_OFFLINE = {"scripts/qa-ngc-release-audit.sh"}

ADB = re.compile(r"(?<![\w$-])(?:adb|adb_dev)(?![\w-])|\$\{?ADB\b")
INSTALL = re.compile(r"(?<![\w$/.-])install(?:-multiple|-multi-package)?(?![\w.-])")
TOKEN = re.compile(r'"(?:[^"\\]|\\.)*"|\'[^\']*\'|[^\s|;&<>()]+')
GATE_LINE = re.compile(
    r'^\s*(?:bash\s+)?"?[^\s"]*qa-require-debug-apk\.sh"?\s+(?P<flag>--release-offline\s+)?'
    r'(?P<apk>"(?:[^"\\]|\\.)*"|\'[^\']*\'|[^\s|;&<>()]+)\s*\|\|\s*exit\s+3\s*$'
)


def logical_lines(text):
    """The lines of a script with their continuations (a trailing backslash) joined: (first line number, text)."""
    out = []
    buf = ""
    start = 0
    for number, line in enumerate(text.splitlines(), 1):
        if not buf:
            start = number
        if line.endswith("\\"):
            buf += line[:-1] + " "
            continue
        out.append((start, buf + line))
        buf = ""
    if buf:
        out.append((start, buf))
    return out


def is_code(line):
    stripped = line.strip()
    return bool(stripped) and not stripped.startswith("#")


def install_apk(line):
    """The APK an install line installs, None when the line installs nothing, "" when it names no APK."""
    if not is_code(line) or not ADB.search(line):
        return None
    adb = ADB.search(line)
    found = INSTALL.search(line, adb.end())
    if not found:
        return None
    for token in TOKEN.findall(line[found.end():]):
        if token.startswith("-"):
            continue
        if re.fullmatch(r"\d*>>?|\d*>&\d+|2>&1", token):
            break
        return token
    return ""


def problems_of(rel, text):
    """What breaks the rule in one script, and how many installs it holds."""
    found = []
    installs = 0
    previous = None
    for number, line in logical_lines(text):
        apk = install_apk(line)
        if apk is not None:
            installs += 1
            where = "%s:%d" % (rel, number)
            gate = GATE_LINE.match(previous[1]) if previous else None
            if apk == "":
                found.append("%s: an install whose APK this check cannot read" % where)
            elif not gate:
                found.append("%s: install of %s with no gate on the line of code before it" % (where, apk))
            elif gate.group("apk") != apk:
                found.append("%s: install of %s, but the gate above checks %s" % (where, apk, gate.group("apk")))
            elif gate.group("flag") and rel not in RELEASE_OFFLINE:
                found.append("%s: --release-offline in a script that is not in RELEASE_OFFLINE" % where)
        if is_code(line):
            previous = (number, line)
    return found, installs


def shell_scripts():
    for base, dirs, files in os.walk(SCRIPTS):
        dirs[:] = sorted(d for d in dirs if d != "__pycache__")
        for name in sorted(files):
            path = os.path.join(base, name)
            if os.path.abspath(path) == os.path.abspath(GATE):
                continue
            try:
                with open(path, "rb") as handle:
                    head = handle.read(256)
            except OSError:
                continue
            first = head.split(b"\n", 1)[0]
            if name.endswith(".sh") or (first.startswith(b"#!") and re.search(rb"\b(ba|z|k|da)?sh\b", first)):
                yield path


SAMPLES_KEPT = {
    "gate then install": 'APK=x\nbash "$ROOT/scripts/qa-require-debug-apk.sh" "$APK" || exit 3\n'
                         'adb -s "$dev" install -r "$APK" 2>&1 | tail -1\n',
    "comments between": 'bash "$ROOT/scripts/qa-require-debug-apk.sh" "$APK" || exit 3\n\n  # why\n'
                        '  adb_dev "$dev" install -r "$APK" >>"$OUT/install-$dev.log" 2>&1\n',
    "an uninstall only": 'adb_dev "$dev" uninstall "$PKG" >>"$OUT/install-$dev.log" 2>&1 || true\n'
                         'log "[$dev] install"\n',
    "a literal path": 'bash "$ROOT/scripts/qa-require-debug-apk.sh" "$ROOT/d/k.apk" || exit 3\n'
                      'adb install -r "$ROOT/d/k.apk" 2>&1 | tail -1\n',
}
SAMPLES_BROKEN = {
    "no gate": 'adb -s "$dev" install -r "$APK"\n',
    "a gate on another APK": 'bash "$ROOT/scripts/qa-require-debug-apk.sh" "$OTHER" || exit 3\n'
                             'adb install -r "$APK"\n',
    "a gate that does not stop": 'bash "$ROOT/scripts/qa-require-debug-apk.sh" "$APK"\nadb install -r "$APK"\n',
    "code between": 'bash "$ROOT/scripts/qa-require-debug-apk.sh" "$APK" || exit 3\nAPK=other\n'
                    'adb install -r "$APK"\n',
    "a second install": 'bash "$ROOT/scripts/qa-require-debug-apk.sh" "$APK" || exit 3\n'
                        'if adb_dev "$dev" install -r "$APK"; then\n  return 0\nfi\n'
                        'adb_dev "$dev" uninstall "$PKG"\nadb_dev "$dev" install -r "$APK"\n',
    "a continued install": 'adb -s "$dev" \\\n  install -r "$APK"\n',
    "release where it is not allowed": 'bash "$ROOT/scripts/qa-require-debug-apk.sh" --release-offline "$APK" || exit 3\n'
                                       'adb install -r "$APK"\n',
}


def prove_rule():
    failures = []
    for name, text in SAMPLES_KEPT.items():
        found, _ = problems_of("scripts/sample.sh", text)
        if found:
            failures.append("the rule refuses a sample that keeps it (%s): %s" % (name, found[0]))
    for name, text in SAMPLES_BROKEN.items():
        found, installs = problems_of("scripts/sample.sh", text)
        if not found or not installs:
            failures.append("the rule lets through a sample that breaks it (%s)" % name)
    found, _ = problems_of(
        sorted(RELEASE_OFFLINE)[0],
        'bash "$ROOT/scripts/qa-require-debug-apk.sh" --release-offline "$APK" || exit 3\nadb install -r "$APK"\n',
    )
    if found:
        failures.append("the rule refuses --release-offline where it is allowed: %s" % found[0])
    return failures


def prove_gate():
    """The gate's answers with a stand-in for aapt, through the bash every QA script runs it with."""
    if not os.path.isfile(GATE):
        return ["no gate at scripts/qa-require-debug-apk.sh"]
    bash = shutil.which("bash")
    if not bash:
        return ["no bash to run the gate with"]
    failures = []
    with tempfile.TemporaryDirectory() as tmp:
        apk = os.path.join(tmp, "app.apk")
        with open(apk, "wb") as handle:
            handle.write(b"PK\x03\x04")
        stub = os.path.join(tmp, "aapt")
        with open(stub, "w", newline="\n") as handle:
            handle.write(
                "#!/bin/sh\n"
                '[ "$1 $2" = "dump badging" ] || exit 1\n'
                '[ "${KQ_STUB_SILENT:-}" = 1 ] && exit 0\n'
                "echo \"package: name='org.example' versionCode='1'\"\n"
                '[ "${KQ_STUB_DEBUGGABLE:-}" = 1 ] && echo application-debuggable\n'
                "exit 0\n"
            )
        os.chmod(stub, 0o755)
        cases = [
            ("a debug build", {"KQ_STUB_DEBUGGABLE": "1"}, [apk], 0),
            ("a release build", {}, [apk], 3),
            ("a release build, the variable but no flag", {"KQ_QA_RELEASE_OFFLINE": "1"}, [apk], 3),
            ("a release build, the flag but no variable", {}, ["--release-offline", apk], 3),
            ("a release build, the flag and the variable", {"KQ_QA_RELEASE_OFFLINE": "1"}, ["--release-offline", apk], 0),
            ("a debug build with the flag", {"KQ_STUB_DEBUGGABLE": "1"}, ["--release-offline", apk], 0),
            ("aapt says nothing", {"KQ_STUB_SILENT": "1", "KQ_STUB_DEBUGGABLE": "1"}, [apk], 3),
            ("no aapt", {"AAPT": os.path.join(tmp, "missing"), "KQ_STUB_DEBUGGABLE": "1"}, [apk], 3),
            ("no APK", {"KQ_STUB_DEBUGGABLE": "1"}, [os.path.join(tmp, "missing.apk")], 3),
            ("no argument", {"KQ_STUB_DEBUGGABLE": "1"}, [], 3),
        ]
        for name, extra, args, want in cases:
            env = {k: v for k, v in os.environ.items() if k not in ("KQ_QA_RELEASE_OFFLINE", "AAPT")}
            env["AAPT"] = stub
            env.update(extra)
            run = subprocess.run([bash, GATE] + args, env=env, capture_output=True, text=True, timeout=60)
            if run.returncode != want:
                failures.append(
                    "the gate answers %d, not %d, for %s: %s" % (run.returncode, want, name, run.stderr.strip()[:160])
                )
    return failures


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="fail when the rule is broken (the only mode)")
    parser.parse_args()

    failures = prove_rule() + prove_gate()
    installs = 0
    scripts = 0
    for path in shell_scripts():
        rel = os.path.relpath(path, ROOT).replace(os.sep, "/")
        with open(path, encoding="utf-8", errors="replace") as handle:
            found, count = problems_of(rel, handle.read())
        failures.extend(found)
        installs += count
        scripts += 1 if count else 0
    if installs < MIN_INSTALLS:
        failures.append("only %d installs found in scripts/, fewer than %d: the check lost sight of them"
                        % (installs, MIN_INSTALLS))
    for failure in failures:
        print("FAIL: " + failure)
    if failures:
        print("%d problems; %d installs in %d scripts" % (len(failures), installs, scripts))
        return 1
    print("OK: %d installs in %d scripts, each right after the gate on its APK" % (installs, scripts))
    return 0


if __name__ == "__main__":
    sys.exit(main())
