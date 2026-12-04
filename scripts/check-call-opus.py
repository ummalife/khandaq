#!/usr/bin/env python3
"""KHANDAQ (calls, section 5 of docs/DESIGN-call-quality.md) - the Opus bench of the call settings.

WHY THIS EXISTS

The clients send Opus with settings of their own: zoff's toxav (desktop, Android) expects 2 % loss and sends CBR, the
iOS toxav expected 10 % and sent VBR, Android sent 40 ms frames. The contract changes some of them and holds one
(AU2, zoff's toxav to 10 %) until a bench shows it pays: libopus spends more of a CBR packet on the in-band FEC copy
the more loss it expects, and what the copy gives back on a lost packet the primary frame pays for on every packet.

This builds libopus 1.3.1, the version Android, iOS and the desktop build, from its release tarball (the URL and
SHA-256 of khandaq-desktop/buildscripts/download/download_opus.sh), with scripts/call_opus_bench.c, which encodes
30 s of the synthetic speech of scripts/android_call_audio_harness.c with each client's settings at 64, 32 and
16 kbit/s, loses packets (none, 5 % and 15 % at random, bursts of three on average), decodes what is left as every
client's receiver does (PLC for missing frames, the last of them from the FEC copy of the packet that came) and
compares what is played with what was spoken: segmental SNR, log-spectral distance and frames matched.

It fails on what the contract already decided (exit 1):
- AU3: every CBR stream has one packet size (the iOS VBR stream shows what it was);
- AU1: 20 ms frames lose less speech than 40 ms ones at every loss trace and bit rate, by both measures.
It reports, without failing, whether AU2 pays: more speech at 5 % and 15 % and in bursts (better by one measure, no
worse by the other) and nothing less at 0 %, at every bit rate, for the speech as libopus's classifier hears it and
as it would a voice it is sure of. AU2 ships only on a "pays".

    python3 scripts/check-call-opus.py

The tarball is taken from KHANDAQ_OPUS_CACHE (default ~/.cache/khandaq-opus) or downloaded there and checked against
the SHA-256. Requires a C compiler. Exits 2 - not 0 - when the compiler or the tarball cannot be had: a check that
skips itself silently checks nothing.

The speech is synthetic; libopus's speech and music classifier decides between CELT and SILK by what it hears, and
real voices may be classed otherwise, so the CELT-only share of each stream is printed with it and the -voice pair
bounds the other side (call_opus_bench.c).
"""
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

ROOT = os.environ.get("KHANDAQ_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BENCH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "call_opus_bench.c")
DOWNLOAD_SCRIPT = os.path.join(ROOT, "khandaq-desktop", "buildscripts", "download", "download_opus.sh")
LOSSY = ("random5", "random15", "bursts")
# Differences smaller than this are the bench's noise, not a change of quality.
TOLERANCE_DB = 0.05


def die(msg, code=1):
    print("::error::" + msg, file=sys.stderr)
    sys.exit(code)


def pinned_release():
    """The version, URL and SHA-256 the desktop build downloads."""
    try:
        text = open(DOWNLOAD_SCRIPT, encoding="utf-8").read()
    except OSError as err:
        die("cannot read %s: %s" % (DOWNLOAD_SCRIPT, err))
    version = re.search(r'^OPUS_VERSION=([0-9.]+)$', text, re.M)
    digest = re.search(r'^OPUS_HASH=([0-9a-f]{64})$', text, re.M)
    if not version or not digest:
        die("%s no longer pins OPUS_VERSION and OPUS_HASH" % DOWNLOAD_SCRIPT)
    url = "https://archive.mozilla.org/pub/opus/opus-%s.tar.gz" % version.group(1)
    return version.group(1), url, digest.group(1)


def tarball(version, url, digest):
    cache = os.environ.get("KHANDAQ_OPUS_CACHE") or os.path.join(os.path.expanduser("~"), ".cache", "khandaq-opus")
    path = os.path.join(cache, "opus-%s.tar.gz" % version)

    def matches():
        with open(path, "rb") as f:
            return hashlib.sha256(f.read()).hexdigest() == digest

    if os.path.exists(path) and matches():
        return path
    os.makedirs(cache, exist_ok=True)
    partial = path + ".part"
    try:
        with urllib.request.urlopen(url, timeout=60) as response, open(partial, "wb") as out:
            shutil.copyfileobj(response, out)
    except OSError as err:
        die("cannot download %s: %s" % (url, err), 2)
    os.replace(partial, path)
    if not matches():
        os.remove(path)
        die("%s does not have the SHA-256 of download_opus.sh" % url)
    return path


def make_variable(text, name):
    joined = text.replace("\\\n", " ")
    found = re.search(r"^%s\s*=(.*)$" % name, joined, re.M)
    if not found:
        die("libopus source list %s not found" % name)
    return found.group(1).split()


def build(work, archive, version):
    with tarfile.open(archive) as tar:
        if hasattr(tarfile, "data_filter"):
            tar.extractall(work, filter="data")
        else:
            tar.extractall(work)
    src = os.path.join(work, "opus-%s" % version)

    def lists(name):
        return open(os.path.join(src, name), encoding="utf-8").read()

    sources = (make_variable(lists("celt_sources.mk"), "CELT_SOURCES")
               + make_variable(lists("silk_sources.mk"), "SILK_SOURCES")
               + make_variable(lists("silk_sources.mk"), "SILK_SOURCES_FLOAT")
               + make_variable(lists("opus_sources.mk"), "OPUS_SOURCES")
               + make_variable(lists("opus_sources.mk"), "OPUS_SOURCES_FLOAT"))
    cc = next((shutil.which(c) for c in ("cc", "clang", "gcc") if shutil.which(c)), None)
    if not cc:
        die("no C compiler (cc, clang or gcc)", 2)
    # The float build, as the clients' configure runs make it (Android adds --enable-float-approx, which changes
    # nothing the bench measures by more than its noise).
    flags = ["-O2", "-DOPUS_BUILD", "-DUSE_ALLOCA", "-DHAVE_LRINT", "-DHAVE_LRINTF",
             '-DPACKAGE_VERSION="%s"' % version, "-I" + os.path.join(src, "include"), "-I" + os.path.join(src, "celt"),
             "-I" + os.path.join(src, "silk"), "-I" + os.path.join(src, "silk", "float")]
    objects = os.path.join(work, "obj")
    os.makedirs(objects)
    print("compiling libopus %s (%d files) and %s with %s" % (version, len(sources), os.path.basename(BENCH),
                                                              os.path.basename(cc)))
    steps = [
        [cc, "-c", "-w"] + flags + [os.path.join(src, s) for s in sources],
        [cc, "-c", "-Wall", "-Wextra", "-Werror"] + flags + [BENCH],
    ]
    for step in steps:
        res = subprocess.run(step, cwd=objects, capture_output=True, text=True)
        if res.returncode != 0:
            print(res.stdout + res.stderr, file=sys.stderr)
            die("the bench does not build")
    binary = os.path.join(work, "call_opus_bench")
    res = subprocess.run([cc, "-o", binary] + sorted(os.path.join(objects, o) for o in os.listdir(objects)) + ["-lm"],
                         capture_output=True, text=True)
    if res.returncode != 0:
        print(res.stdout + res.stderr, file=sys.stderr)
        die("the bench does not link")
    return binary


def run(binary, version):
    res = subprocess.run([binary], capture_output=True, text=True)
    print(res.stdout, end="")
    if res.returncode != 0 or "FAIL" in res.stdout:
        print(res.stderr, file=sys.stderr)
        die("the bench failed")
    if ("libopus %s" % version) not in res.stdout:
        die("the bench did not run on libopus %s" % version)
    rows = {}
    for line in res.stdout.splitlines():
        part = line.split()
        if part and part[0] == "row":
            rows[(part[1], int(part[2]), part[3])] = {
                "snr": float(part[4]), "lsd": float(part[5]), "matched": int(part[6]), "talking": int(part[7]),
                "bytes": int(part[8]), "min": int(part[9]), "max": int(part[10]), "celt": int(part[11]),
            }
    return rows


def no_worse(a, b):
    return a["snr"] >= b["snr"] - TOLERANCE_DB and a["lsd"] <= b["lsd"] + TOLERANCE_DB


def better(a, b):
    """Whether a plays more speech than b: better by one measure (higher segmental SNR or lower log-spectral
    distance) and no worse by the other."""
    return no_worse(a, b) and (a["snr"] > b["snr"] + TOLERANCE_DB or a["lsd"] < b["lsd"] - TOLERANCE_DB)


def au2_pays(rows, rates, old_name, new_name):
    """Prints AU2's comparison of two encoders; whether the new one plays more speech at every loss and bit rate
    and nothing less without loss."""
    pays = True
    for rate in rates:
        for trace in ("0",) + LOSSY:
            new, old = rows[(new_name, rate, trace)], rows[(old_name, rate, trace)]
            ok = no_worse(new, old) if trace == "0" else better(new, old)
            pays = pays and ok
            print("  %2d kbit/s %-8s SNR %6.3f -> %6.3f  LSD %6.3f -> %6.3f  matched %5.1f %% -> %5.1f %%  %s" % (
                rate, trace, old["snr"], new["snr"], old["lsd"], new["lsd"], 100.0 * old["matched"] / old["talking"],
                100.0 * new["matched"] / new["talking"],
                ("no worse" if trace == "0" else "more speech") if ok else "LESS"))
    return pays


def main():
    version, url, digest = pinned_release()
    archive = tarball(version, url, digest)
    with tempfile.TemporaryDirectory(prefix="khandaq-opus-") as work:
        rows = run(build(work, archive, version), version)
    rates = sorted({k[1] for k in rows}, reverse=True)
    failures = []

    print("\nstreams (packets of 20 ms, or 40 ms for zf-2-40ms):")
    for name in ("zf-2", "zf-10", "it-vbr", "zf-2-40ms", "zf-2-voice", "zf-10-voice"):
        for rate in rates:
            r = rows[(name, rate, "0")]
            print("  %-9s %2d kbit/s: packets %d to %d bytes, %d bytes in all, %d CELT-only" % (
                name, rate, r["min"], r["max"], r["bytes"], r["celt"]))

    # AU3: one packet size for every CBR stream.
    for name in ("zf-2", "zf-10", "zf-2-40ms", "zf-2-voice", "zf-10-voice"):
        for rate in rates:
            r = rows[(name, rate, "0")]
            if r["min"] != r["max"]:
                failures.append("AU3: %s at %d kbit/s sends packets of %d to %d bytes" % (name, rate, r["min"],
                                                                                          r["max"]))

    # AU1: 20 ms frames lose less speech than 40 ms ones.
    for rate in rates:
        for trace in LOSSY:
            short, long_ = rows[("zf-2", rate, trace)], rows[("zf-2-40ms", rate, trace)]
            if not better(short, long_):
                failures.append("AU1: at %d kbit/s, %s, 20 ms frames play %.2f dB SNR / %.2f dB LSD, 40 ms %.2f / "
                                "%.2f" % (rate, trace, short["snr"], short["lsd"], long_["snr"], long_["lsd"]))

    # AU2: zoff's toxav expecting 10 % loss instead of 2 %, as the classifier hears the speech and as it would a voice
    # it is sure of.
    print("\nAU2, zf-10 against zf-2 (SNR: higher is better; LSD: lower is better; matched: frames as the lossless "
          "stream plays them):")
    as_heard = au2_pays(rows, rates, "zf-2", "zf-10")
    print("AU2 as a voice, zf-10-voice against zf-2-voice:")
    as_voice = au2_pays(rows, rates, "zf-2-voice", "zf-10-voice")
    print("AU2 %s" % ("pays at every bit rate: it may ship" if as_heard and as_voice else
                      "does not pay: zoff's toxav keeps expecting 2 % (docs/DESIGN-call-quality.md, section 6)"))

    for failure in failures:
        print("FAIL " + failure)
    if failures:
        die("the bench contradicts what the contract decided - see the FAIL lines")
    print("Opus bench: CBR streams keep one packet size (AU3); 20 ms frames lose less speech than 40 ms (AU1)")


if __name__ == "__main__":
    main()
