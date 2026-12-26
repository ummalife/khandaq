#!/bin/bash
# KHANDAQ (docs/NETWORK.md rule 65): builds boot_clock_test.c with the C compiler at hand and runs it: the clock the
# JNI library gives toxcore (boot_clock.h), on clocks of the test. Without a C compiler it passes, with a SKIPPED line
# that says why on stderr: the Android tests do not reach the native library.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"

CC_BIN="${CC:-}"
if [ -z "$CC_BIN" ]; then
  for c in cc gcc clang; do
    if command -v "$c" >/dev/null 2>&1; then
      CC_BIN="$c"
      break
    fi
  done
fi
if [ -z "$CC_BIN" ]; then
  echo "SKIPPED: boot clock (rule 65): the C test of jni-c-toxcore/boot_clock.h did not run, no C compiler" \
    "(CC is not set, and none of cc, gcc and clang is on PATH)" >&2
  exit 0
fi

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
# The paths go relative to the folders: a compiler of Windows reads no MSYS path from inside a file.
(cd "$HERE" && "$CC_BIN" -std=gnu99 -O2 -Wall -Wextra -Werror -o "$OUT/boot_clock_test" boot_clock_test.c)
"$OUT/boot_clock_test"
