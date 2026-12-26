#!/bin/bash
# KHANDAQ (task 48, docs/NETWORK.md rule 64): builds and runs tox_use_test.c, tox_kill and the calls of other threads
# that take the tox instance, its ToxAV and the coders, on all of jni-c-toxcore.c as it is. toxcore is the API of the
# repository's toxcore (khandaq-desktop/buildscripts/toxcore, the API of the Android build's pin) with the bounded calls
# of patches/apply_khandaq_bounded_reads.py, as the Android build patches it, each of its functions a stand-in that
# gen_tox_use.py writes from its headers; JNI and the other libraries are stand-ins of this folder. The stand-in
# instances are never freed, only marked so: a call with one so marked is seen without AddressSanitizer, which the test
# is built with where the compiler has it. What cannot run passes with a SKIPPED line that says why on stderr: the
# Android tests do not reach the native library.
#
#   run_tox_use_test.sh [<case> [times]]     the arguments go to tox_use_test: all cases, or one case times times
#   TOX_USE_SANITIZE=thread                  built with ThreadSanitizer in place of AddressSanitizer, which then
#                                            must run here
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
  echo "SKIPPED: tox use (task 48): the C test of jni-c-toxcore/tox_use.h did not run, no C compiler" \
    "(CC is not set, and none of cc, gcc and clang is on PATH)" >&2
  exit 0
fi
if ! command -v python3 >/dev/null 2>&1; then
  echo "SKIPPED: tox use (task 48): the C test of jni-c-toxcore/tox_use.h did not run, no python3 to write the" \
    "stand-ins of toxcore and the calls of the wrappers" >&2
  exit 0
fi

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
cat >"$OUT/probe.c" <<'PROBE'
#include <pthread.h>
#include <sys/wait.h>
#include <unistd.h>
static void *run(void *arg) { return arg; }
int main(void)
{
    pthread_t t;
    if (pthread_create(&t, NULL, run, NULL) != 0 || pthread_join(t, NULL) != 0) return 1;
    const pid_t pid = fork();
    if (pid == 0) _exit(0);
    int status = 0;
    return (pid > 0 && waitpid(pid, &status, 0) == pid && WIFEXITED(status)) ? 0 : 1;
}
PROBE
if ! (cd "$OUT" && "$CC_BIN" -pthread -o probe probe.c && ./probe) >/dev/null 2>&1; then
  echo "SKIPPED: tox use (task 48): the C test of jni-c-toxcore/tox_use.h did not run, $CC_BIN builds nothing" \
    "that runs threads and processes of its own (pthread_create, fork)" >&2
  exit 0
fi
case "${TOX_USE_SANITIZE:-address}" in
  address) SANITIZE="-fsanitize=address,undefined -fno-sanitize-recover=undefined -fno-omit-frame-pointer" ;;
  thread) SANITIZE="-fsanitize=thread -fno-omit-frame-pointer" ;;
  *) echo "tox use (task 48): TOX_USE_SANITIZE is address or thread, not ${TOX_USE_SANITIZE}" >&2; exit 2 ;;
esac
# shellcheck disable=SC2086
if ! (cd "$OUT" && "$CC_BIN" $SANITIZE -pthread -o probe probe.c && ./probe) >/dev/null 2>&1; then
  if [ "${TOX_USE_SANITIZE:-address}" = thread ]; then
    echo "tox use (task 48): $CC_BIN builds nothing with ThreadSanitizer here that runs" >&2
    exit 1
  fi
  echo "tox use (task 48): $CC_BIN has no AddressSanitizer here; the test is built without it, its stand-ins see a" \
    "call with an instance tox_kill freed" >&2
  SANITIZE=""
fi

mkdir -p "$OUT/include/tox"
cp "$TOXCORE/toxcore/tox.h" "$TOXCORE/toxcore/tox.c" "$OUT/include/tox/"
python3 -I "$ROOT/khandaq-android-trifa/patches/apply_khandaq_bounded_reads.py" "$OUT/include/tox" >/dev/null
rm "$OUT/include/tox/tox.c"
cp "$TOXCORE/toxav/toxav.h" "$TOXCORE/toxutil/toxutil.h" "$TOXCORE/toxencryptsave/toxencryptsave.h" \
  "$OUT/include/tox/"
# Tox_System, through which the JNI library gives toxcore its clock (NET-09, docs/NETWORK.md rule 65), as deps.sh
# installs it for the Android build.
cp "$TOXCORE/toxcore/tox_private.h" "$OUT/include/tox/"
# The headers of the other libraries, each the stand-in of this folder.
for header in sodium.h sodium/utils.h vpx/vpx_image.h vpx/vpx_codec.h libavcodec/jni.h libavutil/avutil.h x264.h \
  opus/opus.h; do
  mkdir -p "$(dirname "$OUT/include/$header")"
  printf '#include "third_party_stand_in.h"\n' >"$OUT/include/$header"
done
printf '#include "jni_stand_in.h"\n' >"$OUT/include/jni.h"
python3 -I "$HERE/gen_tox_use.py" stubs "$OUT/tox_use_stubs.c" \
  --skip tox_kill,tox_utils_kill,toxav_kill,toxav_ngc_video_kill,toxav_ngc_audio_kill,tox_self_get_connection_status \
  "$OUT/include/tox/tox.h" "$OUT/include/tox/tox_private.h" "$OUT/include/tox/toxav.h" \
  "$OUT/include/tox/toxutil.h" "$OUT/include/tox/toxencryptsave.h"
python3 -I "$HERE/gen_tox_use.py" calls "$HERE/../jni-c-toxcore.c" "$HERE/tox_use_wrappers.txt" \
  "$OUT/tox_use_calls.c"
# jni-c-toxcore.c is found as a system header: the Android build checks its warnings with its own flags (deps.sh), and
# the test's own code is held to -Wall -Wextra -Werror. The paths go relative to the folders: a compiler of Windows reads
# no MSYS path from inside a file.
# shellcheck disable=SC2086
(cd "$HERE" && "$CC_BIN" -std=gnu99 -O1 -g $SANITIZE -Wall -Wextra -Werror -pthread -DGIT_HASH='"00000000"' \
  -isystem .. -I"$OUT/include" -I"$OUT" -I. -o "$OUT/tox_use_test" tox_use_test.c -lm)
# ${@+"$@"}: no arguments under set -u in the bash 3.2 of macOS too.
"$OUT/tox_use_test" ${@+"$@"}
