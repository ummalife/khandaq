#!/bin/bash
# KHANDAQ (task 48, PWR-03): builds and runs the tests of jni-c-toxcore/savedata_key.h, the key of the Tox profile's
# save derived once a session. savedata_key_test.c, with stand-ins for toxencryptsave and libsodium, runs with the C
# compiler at hand. savedata_key_compat_test.c, against the real toxencryptsave of the repository's toxcore
# (khandaq-desktop/buildscripts/toxcore, the same toxencryptsave.c as the Android build's pin) and libsodium, runs
# where pkg-config finds libsodium. What cannot run passes with a SKIPPED line that says why on stderr: the Android
# tests do not reach the native library.
#
#   run_savedata_key_test.sh                          the two tests
#   run_savedata_key_test.sh --bench <bytes> <saves>  and the time of a save each way, on this computer
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"
TOXCORE="$ROOT/khandaq-desktop/buildscripts/toxcore"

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
  echo "SKIPPED: savedata key (task 48): the C tests of jni-c-toxcore/savedata_key.h did not run, no C compiler" \
    "(CC is not set, and none of cc, gcc and clang is on PATH)" >&2
  exit 0
fi

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
# The paths go relative to the folders: a compiler of Windows reads no MSYS path from inside a file.
(cd "$HERE" && "$CC_BIN" -std=gnu11 -O2 -Wall -Wextra -Werror -pthread -o "$OUT/savedata_key_test" savedata_key_test.c)
"$OUT/savedata_key_test"

if ! command -v pkg-config >/dev/null 2>&1 || ! pkg-config --exists libsodium; then
  echo "SKIPPED: savedata key compat (task 48): savedata_key_compat_test.c did not run, pkg-config finds no" \
    "libsodium; the test with stand-ins above ran" >&2
  exit 0
fi
# pkg-config's words, split on purpose (bash 3.2 of macOS has no empty arrays under set -u).
SODIUM_CFLAGS=$(pkg-config --cflags libsodium)
SODIUM_LIBS=$(pkg-config --libs libsodium)
# toxcore's own files as they are, without this test's warnings as errors.
# shellcheck disable=SC2086
(cd "$TOXCORE" && "$CC_BIN" -std=gnu11 -O2 -w $SODIUM_CFLAGS -c toxencryptsave/toxencryptsave.c \
  -o "$OUT/toxencryptsave.o")
# shellcheck disable=SC2086
(cd "$TOXCORE" && "$CC_BIN" -std=gnu11 -O2 -w $SODIUM_CFLAGS -c toxcore/crypto_core.c -o "$OUT/crypto_core.o")
# shellcheck disable=SC2086
(cd "$HERE" && "$CC_BIN" -std=gnu11 -O2 -Wall -Wextra -Werror -pthread $SODIUM_CFLAGS \
  -I"$TOXCORE/toxencryptsave" -o "$OUT/savedata_key_compat_test" savedata_key_compat_test.c \
  "$OUT/toxencryptsave.o" "$OUT/crypto_core.o" $SODIUM_LIBS)
"$OUT/savedata_key_compat_test" "$@"
