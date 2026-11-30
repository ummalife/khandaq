#!/usr/bin/env python3
"""KHANDAQ (calls, 30.11) - the iOS toxav must compile with mismatched pointer types as errors.

WHY THIS EXISTS

The iOS app carries its own toxav (`khandaq-ios/local_pod_repo/toxcore/toxcore/toxav/*.m`, plain C in .m files),
built by CocoaPods with `inhibit_all_warnings!`, so no compiler warning from it is ever seen. toxav.m called
`rtp_allow_receiving(call->audio_rtp)` and `rtp_stop_receiving(...)` with an RTP session where those functions take
the Tox instance: on every pause, resume, mute, unmute, hide and show, and whenever the peer's capabilities changed
(camera or microphone turned on or off), toxcore stored a callback pointer (or NULL) some 1.7 KB past the start of
an 88-byte RTP session allocation - into whatever else lived on the heap there - and receiving was never paused.
The compiler had said so twelve times, as warnings nobody could see.

This compiles every toxav source the podspec builds (`toxcore/toxav/*.m`) with all warnings off but
-Wincompatible-pointer-types as an error, so one such call fails the check. Before that it compiles a call of the
same kind on purpose and requires the compiler to reject it, so the check cannot pass because the flag stopped
working.

    python3 scripts/check-ios-toxav-pointer-types.py

Requires clang (the flags are clang's) and the libopus and libvpx headers (pkg-config, or under /opt/homebrew,
/usr/local or /usr). Exits 2 - not 0 - when one is missing: a check that skips itself silently checks nothing.
"""
import glob
import os
import shutil
import subprocess
import sys
import tempfile

ROOT = os.environ.get("KHANDAQ_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOXCORE = os.path.join(ROOT, "khandaq-ios", "local_pod_repo", "toxcore", "toxcore")
TOXAV = os.path.join(TOXCORE, "toxav")
FLAGS = ["-fsyntax-only", "-Wno-everything", "-Werror=incompatible-pointer-types"]
REQUIRED = ("toxav.m", "rtp.m", "audio.m", "video.m", "msi.m")

CANARY = """#include "rtp.h"
void khandaq_canary(RTPSession *session)
{
    rtp_allow_receiving(session);
}
"""


def die(msg, code=1):
    print("::error::" + msg, file=sys.stderr)
    sys.exit(code)


def header_dirs(name, header):
    """-I flags for a library's headers, or None. pkg-config first, then the usual prefixes."""
    pkg = shutil.which("pkg-config")
    if pkg:
        res = subprocess.run([pkg, "--cflags", name], capture_output=True, text=True)
        if res.returncode == 0:
            return [f for f in res.stdout.split() if f.startswith("-I")]
    for prefix in ("/opt/homebrew", "/usr/local", "/usr"):
        include = os.path.join(prefix, "include")
        if os.path.isfile(os.path.join(include, header)):
            return ["-I" + include, "-I" + os.path.join(include, name)]
    return None


def language(path):
    """toxav_ngc_video.m uses ARC bridging casts; the rest is plain C."""
    with open(path, encoding="utf-8", errors="replace") as fh:
        return "objective-c" if "__bridge" in fh.read() else "c"


def compile_one(cc, includes, path):
    cmd = [cc] + FLAGS + ["-I" + TOXCORE, "-I" + TOXAV] + includes + ["-x", language(path), path]
    res = subprocess.run(cmd, capture_output=True, text=True)
    return res.returncode, [l for l in (res.stdout + res.stderr).splitlines() if "error:" in l]


def main():
    for name in REQUIRED:
        if not os.path.isfile(os.path.join(TOXAV, name)):
            die("%s: missing - the iOS toxav moved, and this check would have become vacuous" % name)

    cc = shutil.which("clang")
    if cc is None:
        die("clang not found. This check does not skip itself.", code=2)

    includes = []
    for name, header in (("opus", "opus/opus.h"), ("vpx", "vpx/vpx_encoder.h")):
        found = header_dirs(name, header)
        if found is None:
            die("lib%s headers not found (pkg-config, /opt/homebrew, /usr/local, /usr). Install them (Debian: "
                "lib%s-dev, macOS: brew install %s); this check does not skip itself." % (name, name, name), code=2)
        includes += found

    tmp = tempfile.mkdtemp(prefix="khandaq-ios-toxav-types-")
    try:
        canary = os.path.join(tmp, "canary.c")
        with open(canary, "w", encoding="utf-8") as fh:
            fh.write(CANARY)
        code, errors = compile_one(cc, includes, canary)
        if code == 0 or not any("incompatible-pointer-types" in l for l in errors):
            for line in errors:
                print(line, file=sys.stderr)
            die("an RTP session passed as the Tox instance compiled without the expected error - the flags no "
                "longer catch it, and this check would pass anything")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    sources = sorted(glob.glob(os.path.join(TOXAV, "*.m")))
    failures = 0
    for path in sources:
        code, errors = compile_one(cc, includes, path)
        if code != 0:
            failures += 1
            print("FAIL %s:" % os.path.basename(path))
            for line in errors:
                print("  " + line.replace(ROOT + os.sep, ""))

    if failures:
        die("%d iOS toxav source(s) pass a pointer of one type where another is taken - see above" % failures)

    print("iOS toxav: %d sources compile with incompatible pointer types as errors" % len(sources))
    return 0


if __name__ == "__main__":
    sys.exit(main())
