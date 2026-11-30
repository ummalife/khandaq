#!/usr/bin/env python3
"""KHANDAQ (calls, 30.11) - the iOS audio jitter buffer, compiled and driven.

WHY THIS EXISTS

The audio jitter buffer of the vendored iOS toxav (`khandaq-ios/local_pod_repo/toxcore/toxcore/toxav/audio.m`,
which install-tox-ngc.sh does not sync) took the distance between a packet's 16-bit sequence number and its read
position in int and cast it to uint32_t. A packet one behind the read position - late, reordered on the way - came
out as about four billion, "far ahead", and the buffer threw away everything it held and started over a few
packets back; each wrap of the sequence (every 65536 packets, 22 minutes of a call) did the same. The reader then
concealed frame after frame and played an old packet again: clicks, holes, and audio that ran later and later
behind the other side.

A grep for a cast would pass the moment somebody rewrote the line. This pastes the REAL struct and functions out
of the REAL file into a harness (scripts/audio_jitter_buffer_harness.c.in) and drives them as ac_queue_message
and ac_iterate do: in order, reordered, late, across a wrap, a sequence that starts over, a duplicate.

    python3 scripts/check-ios-audio-jitter-buffer.py

Requires a C compiler (cc/gcc/clang). Exits 2 - not 0 - if there is none: a check that skips itself silently
checks nothing.
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile

ROOT = os.environ.get("KHANDAQ_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IOS_AUDIO = os.path.join(ROOT, "khandaq-ios", "local_pod_repo", "toxcore", "toxcore", "toxav", "audio.m")
HARNESS_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "audio_jitter_buffer_harness.c.in")
FUNCTIONS = ("jbuf_new", "jbuf_clear", "jbuf_free", "jbuf_write", "jbuf_read")


def die(msg, code=1):
    print("::error::" + msg, file=sys.stderr)
    sys.exit(code)


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as fh:
            return fh.read()
    except OSError as exc:
        die("cannot read %s (%s)" % (path, exc))


def extract_braced(src, start, what):
    i = src.index("{", start)
    depth = 0
    for j in range(i, len(src)):
        if src[j] == "{":
            depth += 1
        elif src[j] == "}":
            depth -= 1
            if depth == 0:
                return j + 1
    die("%s: unbalanced braces while extracting %s" % (IOS_AUDIO, what))


def extract_function(src, name):
    """One static function by brace matching. Not finding it is an error, never a skip."""
    m = re.search(r"^static\s+[\w\s\*]*?\b%s\s*\([^;{]*\)\s*\{" % re.escape(name), src, re.M)
    if not m:
        die("%s: cannot find the definition of `%s` - the file changed shape and this check would have become "
            "vacuous. Fix the extractor rather than deleting the check." % (IOS_AUDIO, name))
    return src[m.start():extract_braced(src, m.end() - 1, name)]


def extract_struct(src):
    m = re.search(r"^struct\s+JitterBuffer\s*\{", src, re.M)
    if not m:
        die("%s: cannot find `struct JitterBuffer {`" % IOS_AUDIO)
    end = extract_braced(src, m.end() - 1, "struct JitterBuffer")
    return src[m.start():end] + ";"


def find_compiler():
    for cc in ("cc", "gcc", "clang"):
        path = shutil.which(cc)
        if path:
            return path
    return None


def main():
    audio = read(IOS_AUDIO)
    parts = [extract_struct(audio)]
    parts += [m.group(0) for m in re.finditer(r"^#define\s+JBUF_\w+.*$", audio, re.M)]
    # Prototypes first: the file defines jbuf_free after jbuf_clear, which it calls.
    parts += ["static struct JitterBuffer *jbuf_new(uint32_t capacity);",
              "static void jbuf_clear(struct JitterBuffer *q);"]
    parts += [extract_function(audio, name) for name in FUNCTIONS]

    harness = read(HARNESS_FILE)
    if "@@CODE@@" not in harness:
        die("%s no longer contains @@CODE@@ - the harness and this script have drifted apart" % HARNESS_FILE)
    source = harness.replace("@@CODE@@", "\n\n".join(parts))

    cc = find_compiler()
    if cc is None:
        die("no C compiler found (cc/gcc/clang). This check does not skip itself - install one or run it where "
            "one exists.", code=2)

    tmp = tempfile.mkdtemp(prefix="khandaq-jbuf-")
    try:
        cpath = os.path.join(tmp, "jbuf_test.c")
        epath = os.path.join(tmp, "jbuf_test.exe")
        with open(cpath, "w", encoding="utf-8") as fh:
            fh.write(source)
        print("compiling the real jitter buffer out of khandaq-ios .../toxav/audio.m with %s"
              % os.path.basename(cc))
        build = subprocess.run([cc, "-std=c11", "-O1", "-Wall", "-Wno-unused-function", "-o", epath, cpath],
                               capture_output=True, text=True)
        if build.returncode != 0:
            print(build.stdout, file=sys.stderr)
            print(build.stderr, file=sys.stderr)
            die("the extracted jitter buffer does not compile - see above")
        run = subprocess.run([epath], capture_output=True, text=True)
        sys.stdout.write(run.stdout)
        if run.stderr.strip():
            sys.stderr.write(run.stderr)
        if run.returncode != 0:
            die("the iOS audio jitter buffer mishandles late, wrapped or restarted sequences - see the FAIL lines")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    print("iOS audio jitter buffer drops a late packet alone, survives the wrap and follows a restart")
    return 0


if __name__ == "__main__":
    sys.exit(main())
