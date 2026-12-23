#!/bin/bash
# KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 55): builds own_nodes_save_test.c with the C compiler at hand and runs
# it on tools/own-nodes/own_nodes_vectors.json. Without a C compiler it passes, with a SKIPPED line that says why on
# stderr: the Android tests do not reach the native library, and the vectors are checked by their own script.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"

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
  echo "SKIPPED: own nodes save (rule 55): the C test of jni-c-toxcore/own_nodes_save.h did not run, no C compiler" \
    "(CC is not set, and none of cc, gcc and clang is on PATH)" >&2
  exit 0
fi

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
# The paths go relative to the folders: a compiler of Windows reads no MSYS path from inside a file.
(cd "$HERE" && "$CC_BIN" -std=gnu99 -O2 -Wall -Wextra -Werror -o "$OUT/own_nodes_save_test" own_nodes_save_test.c)
(cd "$ROOT" && "$OUT/own_nodes_save_test" tools/own-nodes/own_nodes_vectors.json)
