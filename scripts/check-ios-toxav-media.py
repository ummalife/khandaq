#!/usr/bin/env python3
"""KHANDAQ (calls, 30.11) - the iOS toxav media path, linked from its real sources and driven.

WHY THIS EXISTS

The iOS app carries its own toxav (TokTok v0.2.18, `khandaq-ios/local_pod_repo/toxcore/toxcore/toxav/*.m`), which
install-tox-ngc.sh does not sync and which no other copy shares, so nothing else holds its behaviour in place. Its
receive path had paid for Opus in-band FEC in every packet and never decoded it: a lost frame was always made up by
PLC, though the next packet, already queued, carried a copy of it.

A grep for `decode_fec` would pass while the copy went unused. This compiles the REAL toxav files (unchanged, as
C) with the harness scripts/ios_toxav_media_harness.c against the host's libopus, plays an encoded stream through
the real receiving session with packets lost, and compares every frame played, sample for sample, with what the
receiver should have decoded at that position: FEC for a lost frame whose next packet is queued, then that packet
itself, PLC where there is nothing to recover from.

Its VP8 sender ran VBR with libvpx's default buffers of four to six seconds, forced the first seven frames to be
keyframes and did not cap a keyframe's size: a call opened with seconds of the link's rate in one burst, and each
keyframe was some forty average frames. The harness encodes busy pictures through the real session, as
toxav_video_send_frame does, and checks the encoder's configuration (CBR, buffers 0.5/0.6/1 s, also after a rate
change and a new size), that only the first frame is forced to be a keyframe, and that every first keyframe (of
vc_new's encoder and of one made for a new size) stays within a few average frames.

KHANDAQ (calls, AU3 and VI4 of docs/DESIGN-call-quality.md, 05.12): its Opus encoder ran VBR (libopus's default),
whose packet sizes follow the speech and give words away through the encryption; it is CBR now, as zoff's toxav,
and the harness checks every packet has one size. libvpx placed a keyframe of its own every 40 frames; it is 100,
as zoff's, checked in the encoder's configuration.
Its receiver decoded every video frame that came, whole or not, and every frame after a lost one, and never asked
the sender for a keyframe (zoff's toxav, on the desktop and Android, asks with {172, 0} on its comm channel and
answers the same); the picture stayed broken until the sender's next keyframe of its own. The harness also links
rtp.m and plays calls between two sessions in this process, the packets going through the real rtp_send_data,
handle_rtp_packet and comm channel handler: a request is answered with one keyframe and nothing else on the
channel is; a lost first keyframe, pieces lost from three frames in a row and a frame lost whole each make the
receiver ask at once ({172, 0}, at most once a second) and hold the last whole picture until the keyframe comes,
with nothing shown that a receiver given every frame whole would not have shown; and against a sender that does
not answer, frames are decoded as before 1.5 s after the damage.

    python3 scripts/check-ios-toxav-media.py

Requires a C compiler, libopus and libvpx (headers and library; found with pkg-config, or under /opt/homebrew,
/usr/local or /usr). Exits 2 - not 0 - when one is missing: a check that skips itself silently checks nothing.
The host's libopus and libvpx may be newer than the 1.3.1 and 1.4.0 the app ships; the API used here is the same.
"""
import os
import shutil
import subprocess
import sys
import tempfile

ROOT = os.environ.get("KHANDAQ_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOXAV = os.path.join(ROOT, "khandaq-ios", "local_pod_repo", "toxcore", "toxcore", "toxav")
HARNESS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ios_toxav_media_harness.c")
SOURCES = ("audio.m", "video.m", "ring_buffer.m", "rtp.m")
LIBRARIES = ("opus", "vpx")


def die(msg, code=1):
    print("::error::" + msg, file=sys.stderr)
    sys.exit(code)


def find_compiler():
    for cc in ("cc", "clang", "gcc"):
        path = shutil.which(cc)
        if path:
            return path
    return None


def library_flags(name):
    """(cflags, libs) for a library, or None. pkg-config first, then the usual prefixes."""
    pkg = shutil.which("pkg-config")
    if pkg:
        res = subprocess.run([pkg, "--cflags", "--libs", name], capture_output=True, text=True)
        if res.returncode == 0:
            flags = res.stdout.split()
            return [f for f in flags if f.startswith("-I")], [f for f in flags if not f.startswith("-I")]
    for prefix in ("/opt/homebrew", "/usr/local", "/usr"):
        header = os.path.join(prefix, "include", name, name + ".h")
        if name == "vpx":
            header = os.path.join(prefix, "include", "vpx", "vpx_encoder.h")
        if os.path.isfile(header):
            include = os.path.join(prefix, "include")
            return ["-I" + include, "-I" + os.path.join(include, name)], ["-L" + os.path.join(prefix, "lib"),
                                                                          "-l" + name]
    return None


def main():
    for name in SOURCES:
        if not os.path.isfile(os.path.join(TOXAV, name)):
            die("%s: missing - the iOS toxav moved, and this check would have become vacuous" % name)

    cc = find_compiler()
    if cc is None:
        die("no C compiler found (cc/clang/gcc). This check does not skip itself.", code=2)

    cflags, libs = [], []
    for name in LIBRARIES:
        found = library_flags(name)
        if found is None:
            die("lib%s not found (pkg-config, /opt/homebrew, /usr/local, /usr). Install it (Debian: lib%s-dev, "
                "macOS: brew install %s); this check does not skip itself." % (name, name, name), code=2)
        cflags += found[0]
        libs += found[1]

    tmp = tempfile.mkdtemp(prefix="khandaq-ios-toxav-")
    try:
        exe = os.path.join(tmp, "ios_toxav_media")
        cmd = [cc, "-std=gnu11", "-O1", "-g", "-w", "-I" + TOXAV] + cflags
        cmd += ["-x", "c"] + [os.path.join(TOXAV, name) for name in SOURCES]
        cmd += [HARNESS, "-o", exe] + libs + ["-lm", "-lpthread"]
        print("compiling the real iOS toxav (%s) with %s" % (", ".join(SOURCES), os.path.basename(cc)))
        build = subprocess.run(cmd, capture_output=True, text=True)
        if build.returncode != 0:
            print(build.stdout, file=sys.stderr)
            print(build.stderr, file=sys.stderr)
            die("the iOS toxav and the harness do not build together - see above")
        run = subprocess.run([exe], capture_output=True, text=True, timeout=300)
        sys.stdout.write(run.stdout)
        if run.stderr.strip():
            sys.stderr.write(run.stderr)
        if run.returncode != 0:
            die("the iOS toxav media path does not do what it should - see the FAIL lines")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    print("iOS toxav: lost audio frames come back from in-band FEC; VP8 goes out at a constant rate, one capped "
          "keyframe first; a damaged picture is held until the keyframe asked for comes")
    return 0


if __name__ == "__main__":
    sys.exit(main())
