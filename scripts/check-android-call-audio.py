#!/usr/bin/env python3
"""KHANDAQ (calls, 30.11) — the Android call's sound processing, compiled and run on a modelled call.

WHY THIS EXISTS, AND WHY IT IS NOT A GREP

Testers heard their own voice come back in Android calls. Two causes sat in native-audio-jni.c, and
neither shows in a diff of a single line:

  * the microphone and the speaker's reference went through ONE 48->16 kHz resampler, so each signal
    started with the tail of the other: the canceller saw the far end inside the microphone, and the far
    end reached what was sent even with no acoustic path at all;
  * the reference reached the canceller only when the player's buffer was exactly 40 ms; on a phone
    whose player takes 50 or 107 ms the canceller ran the whole call with no reference.

Testers also heard Android voices muffled and pumping: the canceller's 16 kHz path cut everything above
about 5 kHz, the legacy WebRTC gain control was a fixed +7 dB curve that left quiet talkers quiet, took loud
ones to full scale and lifted the canceller's residue, and the earpiece's x2 was a hard clip.

The processing now lives in native-audio-jni/src/main/cpp/call_audio_dsp.c, with no OpenSL and no JNI
in it. This script builds THAT file together with the vendored WebRTC and RNNoise sources the app links
(their lists are read from the same CMakeLists.txt files the app is built from), runs it through calls
with every common player buffer size and a modelled echo path (scripts/android_call_audio_harness.c),
and fails on the measured result.

    python3 scripts/check-android-call-audio.py

Requires a C compiler (cc/gcc/clang). Exits 2 — not 0 — if there is none: a check that skips itself
silently is no check.
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor

ROOT = os.environ.get("KHANDAQ_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CPP = os.path.join(ROOT, "khandaq-android-trifa", "android-refimpl-app", "native-audio-jni", "src", "main", "cpp")
HARNESS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "android_call_audio_harness.c")
MODULES = ("call_audio_dsp.c", "call_audio_playout.c")
JNI = os.path.join(ROOT, "khandaq-android-trifa", "jni-c-toxcore", "jni-c-toxcore.c")
# the call's receive ring in the JNI library, taken out of jni-c-toxcore.c as it is
JNI_FUNCTIONS = ("Pipe_reset", "Pipe_read", "Pipe_write", "Pipe_getUsed", "Pipe_updateIndex", "Pipe_getFree",
                 "videocall_audio_get_samples_in_buffer", "videocall_audio_any_have_sample_count_in_buffer_count",
                 "videocall_audio_add_buffer", "videocall_audio_read_buffer")
JNI_DEFINES = ("min", "PROCESS_GROUP_INCOMING_AUDIO_EVERY_MS", "GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES")
JNI_GLOBALS = ("global_group_audio_peerbuffers_buffer", "global_group_audio_peerbuffers_buffer_start_pos",
               "global_group_audio_peerbuffers_buffer_end_pos")


def die(msg, code=1):
    print("::error::" + msg, file=sys.stderr)
    sys.exit(code)


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as fh:
            return fh.read()
    except OSError as exc:
        die("cannot read %s (%s)" % (path, exc))


def cmake_sources(subdir, pattern):
    """The .c files a vendored library's CMakeLists.txt builds (assembler variants have a .c twin)."""
    text = read(os.path.join(CPP, subdir, "CMakeLists.txt"))
    found = sorted(set(re.findall(pattern, text)))
    if not found:
        die("%s/CMakeLists.txt lists no C sources any more — the check would build nothing" % subdir)
    missing = [s for s in found if not os.path.isfile(os.path.join(CPP, subdir, s))]
    if missing:
        die("%s/CMakeLists.txt lists sources that do not exist: %s" % (subdir, ", ".join(missing)))
    return [os.path.join(CPP, subdir, s) for s in found]


def extract_function(src, name):
    """One C function out of jni-c-toxcore.c by brace matching. Not found is a hard error, never a skip."""
    m = re.search(r"^[A-Za-z_][\w \t\*]*\b%s\s*\([^;{]*\)\s*\{" % re.escape(name), src, re.M)
    if not m:
        die("jni-c-toxcore.c: cannot find the definition of %s — the file changed shape; fix the extractor "
            "rather than deleting the check" % name)
    depth = 0
    for j in range(m.end() - 1, len(src)):
        if src[j] == "{":
            depth += 1
        elif src[j] == "}":
            depth -= 1
            if depth == 0:
                return src[m.start():j + 1]
    die("jni-c-toxcore.c: unbalanced braces in %s" % name)


def extract_define(src, name):
    m = re.search(r"^#define\s+%s\b(?:[^\n]*\\\n)*[^\n]*" % re.escape(name), src, re.M)
    if not m:
        die("jni-c-toxcore.c: cannot find #define %s" % name)
    return m.group(0)


def extract_global(src, name):
    m = re.search(r"^[A-Za-z_][\w \t]*\*?\s*%s\s*=[^;]*;" % re.escape(name), src, re.M)
    if not m:
        die("jni-c-toxcore.c: cannot find the global %s" % name)
    return m.group(0)


def jni_ring_source():
    src = read(JNI)
    parts = ["#include <stddef.h>", "#include <stdint.h>", "#include <stdio.h>", "#include <string.h>"]
    parts += [extract_define(src, d) for d in JNI_DEFINES]
    parts += [extract_global(src, g) for g in JNI_GLOBALS]
    parts.append("const size_t jni_pipe_capacity_samples = GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES;")
    parts += ["size_t Pipe_getUsed(size_t *_rptr, size_t *_wptr);", "size_t Pipe_getFree(size_t *_rptr, size_t *_wptr);",
              "void Pipe_updateIndex(size_t *index, size_t bytes);", "void Pipe_reset(size_t *_rptr, size_t *_wptr);",
              "size_t Pipe_read(char* data, size_t bytes, void * check_buf, void *_buf, size_t *_rptr, size_t *_wptr);",
              "size_t Pipe_write(const char* data, size_t bytes, void *_buf, size_t *_rptr, size_t *_wptr);",
              "uint32_t videocall_audio_get_samples_in_buffer();"]
    parts += [extract_function(src, f) for f in JNI_FUNCTIONS]
    return "\n\n".join(parts) + "\n"


def find_compiler():
    for cc in ("cc", "gcc", "clang"):
        p = shutil.which(cc)
        if p:
            return p
    return None


def main():
    cc = find_compiler()
    if cc is None:
        die("no C compiler found (cc/gcc/clang). This check does not skip itself — install one or run it "
            "where one exists.", 2)

    app_cmake = read(os.path.join(CPP, "CMakeLists.txt"))
    for module in MODULES:
        if not os.path.isfile(os.path.join(CPP, module)):
            die("%s is gone from %s" % (module, CPP))
        # what is tested here has to be what the app links
        if not re.search(r"add_library\(native-audio-jni SHARED[^)]*\b%s\b" % re.escape(module), app_cmake):
            die("native-audio-jni's CMakeLists.txt no longer builds %s into the app — the check would test code "
                "the app does not run" % module)

    webrtc = cmake_sources("webrtc6", r"webrtc/[A-Za-z0-9_/]+\.c\b")
    rnnoise = cmake_sources("rnnoise1", r"src/[A-Za-z0-9_]+\.c\b")

    inc = ["-I" + CPP, "-I" + os.path.join(CPP, "webrtc6"), "-I" + os.path.join(CPP, "webrtc6", "webrtc"),
           "-I" + os.path.join(CPP, "webrtc6", "webrtc", "common_audio", "signal_processing", "include"),
           "-I" + os.path.join(CPP, "rnnoise1"), "-I" + os.path.join(CPP, "rnnoise1", "include"),
           "-I" + os.path.join(CPP, "rnnoise1", "src")]
    defs = ["-DWEBRTC_POSIX", "-DWEBRTC_NS_FIXED"]
    tmp = tempfile.mkdtemp(prefix="khandaq-call-audio-")
    try:
        def compile_one(args):
            src, flags = args
            obj = os.path.join(tmp, re.sub(r"[^A-Za-z0-9]+", "_", os.path.relpath(src, ROOT)) + ".o")
            r = subprocess.run([cc, "-c", "-O2", "-std=gnu99"] + flags + defs + inc + [src, "-o", obj],
                               capture_output=True, text=True)
            return src, obj, r

        # vendored code exactly as shipped: its own warnings are not this check's business
        jobs = [(s, ["-w"]) for s in webrtc + rnnoise]
        # ours and the harness: warnings are errors
        jobs += [(os.path.join(CPP, m), ["-Wall", "-Werror"]) for m in MODULES]
        jobs += [(HARNESS, ["-Wall", "-Wextra", "-Werror"])]
        # the JNI library's own code, as it is: its warnings are its own
        jni_c = os.path.join(tmp, "jni_pipe_extract.c")
        with open(jni_c, "w", encoding="utf-8") as fh:
            fh.write(jni_ring_source())
        jobs += [(jni_c, ["-w"])]
        print("compiling %d files with %s: %s + the vendored WebRTC (%d) and RNNoise (%d) the app links"
              % (len(jobs), os.path.basename(cc), ", ".join(MODULES), len(webrtc), len(rnnoise)))
        with ThreadPoolExecutor(max_workers=min(8, os.cpu_count() or 2)) as pool:
            results = list(pool.map(compile_one, jobs))
        objs = []
        for src, obj, r in results:
            if r.returncode != 0:
                sys.stderr.write(r.stdout + r.stderr)
                die("%s does not compile — see above" % os.path.relpath(src, ROOT))
            objs.append(obj)
        exe = os.path.join(tmp, "android_call_audio_harness")
        link = subprocess.run([cc, "-o", exe] + objs + ["-lm", "-lpthread"], capture_output=True, text=True)
        if link.returncode != 0:
            sys.stderr.write(link.stdout + link.stderr)
            die("the harness does not link — see above")
        run = subprocess.run([exe], capture_output=True, text=True)
        sys.stdout.write(run.stdout)
        if run.stderr.strip():
            sys.stderr.write(run.stderr)
        if run.returncode != 0:
            die("the Android call's sound processing failed the expectations above")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    print("the Android call's echo canceller gets its reference from any player buffer, the far end does not "
          "leak into the microphone, the voice keeps its band above 7 kHz and a steady level without clipping, and "
          "playback is buffered without old audio, resets or unbounded delay")
    return 0


if __name__ == "__main__":
    sys.exit(main())
