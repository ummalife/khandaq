#!/bin/bash
# KHANDAQ (task 48, docs/NETWORK.md rules 62 and 63): builds and runs tox_reads_test.c, the reads of jni-c-toxcore.c
# that toxcore sizes in one call and writes in another, on a stand-in toxcore whose state changes between the two. The
# functions are those of jni-c-toxcore.c as they are (extract_jni.py), with tox_reads.h, and the header of the
# repository's toxcore (khandaq-desktop/buildscripts/toxcore, the API of the Android build's pin) with the bounded calls
# of patches/apply_khandaq_bounded_reads.py, as the Android build patches it. The test is built with AddressSanitizer
# and UndefinedBehaviorSanitizer: a read written past its buffer must stop the test, not pass it. What cannot run passes
# with a SKIPPED line that says why on stderr: the Android tests do not reach the native library.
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
  echo "SKIPPED: tox reads (task 48): the C test of jni-c-toxcore/tox_reads.h did not run, no C compiler" \
    "(CC is not set, and none of cc, gcc and clang is on PATH)" >&2
  exit 0
fi
if ! command -v python3 >/dev/null 2>&1; then
  echo "SKIPPED: tox reads (task 48): the C test of jni-c-toxcore/tox_reads.h did not run, no python3 to take" \
    "the functions out of jni-c-toxcore.c" >&2
  exit 0
fi

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
SANITIZE="-fsanitize=address,undefined -fno-sanitize-recover=undefined -fno-omit-frame-pointer"
printf 'int main(void) { return 0; }\n' >"$OUT/probe.c"
# shellcheck disable=SC2086
if ! (cd "$OUT" && "$CC_BIN" $SANITIZE -o probe probe.c) >/dev/null 2>&1; then
  echo "SKIPPED: tox reads (task 48): the C test of jni-c-toxcore/tox_reads.h did not run, $CC_BIN builds nothing" \
    "with AddressSanitizer, and without it a read written past its buffer would go unseen" >&2
  exit 0
fi

mkdir "$OUT/include" "$OUT/files"
cp "$TOXCORE/toxcore/tox.h" "$TOXCORE/toxcore/tox.c" "$OUT/include/"
cp "$TOXCORE/toxencryptsave/toxencryptsave.h" "$OUT/include/"
python3 -I "$ROOT/khandaq-android-trifa/patches/apply_khandaq_bounded_reads.py" "$OUT/include" >/dev/null
python3 -I "$HERE/extract_jni.py" "$HERE/../jni-c-toxcore.c" "$OUT/jni_extracted.c" --include tox_reads.h \
  --define CLEAR --define HAVE_TOX_NGC --define MAX_FULL_PATH_LENGTH \
  --global tox_global --global app_data_dir --global savedata_filename --global savedata_tmp_filename \
  tox_list_to_java update_savedata_file export_savedata_file_unsecure \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1name \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1status_1message \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1name \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1status_1message \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1peer_1get_1name \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1offline_1peer_1get_1name \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1title \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1self_1get_1name \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1peer_1get_1name \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1name \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1topic \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1friend_1list \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1chatlist \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1grouplist \
  Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1peerlist
# The paths go relative to the folders: a compiler of Windows reads no MSYS path from inside a file.
# shellcheck disable=SC2086
(cd "$HERE" && "$CC_BIN" -std=gnu99 -O1 -g $SANITIZE -Wall -Wextra -Werror -pthread -I"$OUT/include" -I"$OUT" \
  -I.. -o "$OUT/tox_reads_test" tox_reads_test.c)
"$OUT/tox_reads_test" "$OUT/files"
