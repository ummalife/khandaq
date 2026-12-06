#!/usr/bin/env python3
"""Writes sources/rgi_emoji.txt: every RGI emoji ([:RGI_Emoji:], UTS #51) of the ICU that macOS ships, one per line as
its code points. The vectors classify every one of them (build_emoji_vectors.py), so that a client meets in a test every
emoji a system keyboard can type. Run it on a Mac when the system moves to a newer Unicode, then rebuild the vectors.

    python3 -I snapshot_rgi.py [--check]
"""
import ctypes
import sys
from pathlib import Path

OUT = Path(__file__).resolve().parent / "sources" / "rgi_emoji.txt"


def rgi_emoji() -> tuple:
    icu = ctypes.CDLL("/usr/lib/libicucore.dylib")
    icu.uset_openPattern.restype = ctypes.c_void_p
    icu.uset_openPattern.argtypes = [ctypes.c_void_p, ctypes.c_int32, ctypes.POINTER(ctypes.c_int)]
    icu.uset_getItemCount.restype = ctypes.c_int32
    icu.uset_getItemCount.argtypes = [ctypes.c_void_p]
    icu.uset_getItem.restype = ctypes.c_int32
    icu.uset_getItem.argtypes = [ctypes.c_void_p, ctypes.c_int32, ctypes.POINTER(ctypes.c_int32),
                                 ctypes.POINTER(ctypes.c_int32), ctypes.c_void_p, ctypes.c_int32,
                                 ctypes.POINTER(ctypes.c_int)]
    icu.uset_close.argtypes = [ctypes.c_void_p]
    icu.u_getUnicodeVersion.argtypes = [ctypes.c_void_p]
    version = (ctypes.c_uint8 * 4)()
    icu.u_getUnicodeVersion(version)

    pattern = "[:RGI_Emoji:]".encode("utf-16-le")
    buffer = ctypes.create_string_buffer(pattern + b"\0\0")
    error = ctypes.c_int(0)
    emoji_set = icu.uset_openPattern(buffer, len(pattern) // 2, ctypes.byref(error))
    if error.value > 0:
        raise SystemExit("ICU refused [:RGI_Emoji:]: error %d" % error.value)
    out = []
    for index in range(icu.uset_getItemCount(emoji_set)):
        start = ctypes.c_int32()
        end = ctypes.c_int32()
        text = ctypes.create_string_buffer(512)
        error = ctypes.c_int(0)
        length = icu.uset_getItem(emoji_set, index, ctypes.byref(start), ctypes.byref(end), text, 256,
                                  ctypes.byref(error))
        if error.value > 0:
            raise SystemExit("ICU item %d: error %d" % (index, error.value))
        if length == 0:
            out.extend(chr(point) for point in range(start.value, end.value + 1))
        else:
            out.append(text.raw[:length * 2].decode("utf-16-le"))
    icu.uset_close(emoji_set)
    return "%d.%d" % (version[0], version[1]), sorted(set(out))


def render() -> str:
    unicode_version, emoji = rgi_emoji()
    lines = ["# Every RGI emoji of Unicode %s ([:RGI_Emoji:] of the ICU in macOS), one per line as code points." %
             unicode_version,
             "# Written by snapshot_rgi.py; %d emoji." % len(emoji)]
    lines.extend(" ".join("%04X" % ord(char) for char in item) for item in emoji)
    return "\n".join(lines) + "\n"


def main(argv: list) -> int:
    text = render()
    if "--check" in argv:
        if OUT.read_text(encoding="utf-8") != text:
            print("sources/rgi_emoji.txt differs from the ICU of this Mac: run snapshot_rgi.py", file=sys.stderr)
            return 1
        print("rgi_emoji.txt: ok")
        return 0
    OUT.write_text(text, encoding="utf-8")
    print("wrote %s" % OUT)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
