#!/bin/bash
# KHANDAQ (task 48, PWR-01, the DHT key switch): builds dht_key_switch_test.c against the toxcore the native libraries
# of Android are built from, and runs it. The toxcore is the one circle_scripts/deps.sh fetches: its pin, then its
# apply_khandaq_*.py in its order, read from deps.sh itself, so that the two cannot drift apart. Its files are built as
# they are, without the -DNDEBUG of the Android build so that toxcore's asserts check this test's use of it (in these
# files NDEBUG turns off asserts alone); the test with its warnings as errors; both with libsodium.
# What cannot run passes with a SKIPPED line that says why on stderr: no C compiler, no libsodium for pkg-config, or no
# copy of the pin (git or the network missing).
#
#   run_dht_key_switch_test.sh [seed]                  fetches the pin into a folder of its own and patches it
#   TOXCORE_SRC=DIR run_dht_key_switch_test.sh [seed]  a tree fetched and patched so already, used as it is
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"
DEPS="$ROOT/khandaq-android-trifa/circle_scripts/deps.sh"
PATCHES="$ROOT/khandaq-android-trifa/patches"
WHAT="DHT key switch (task 48): dht_key_switch_test.c did not run,"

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
  echo "SKIPPED: $WHAT no C compiler (CC is not set, and none of cc, gcc and clang is on PATH)" >&2
  exit 0
fi
if ! command -v pkg-config >/dev/null 2>&1 || ! pkg-config --exists libsodium; then
  echo "SKIPPED: $WHAT pkg-config finds no libsodium" >&2
  exit 0
fi
# pkg-config's words, split on purpose (bash 3.2 of macOS has no empty arrays under set -u).
SODIUM_CFLAGS=$(pkg-config --cflags libsodium)
SODIUM_LIBS=$(pkg-config --libs libsodium)

OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# Each build of toxcore in deps.sh, numbered by its clone: its pin, its patches, and the patches it applies only where
# the file is there. The patch of instruments (KHQ201_INSTRUMENT) is left out, as a build without it leaves it out.
awk '
  /git clone https:\/\/github.com\/zoff99\/c-toxcore c-toxcore/ { n++; inside = 1; next }
  /set c-toxcore git commit hash/ { inside = 0 }
  !inside { next }
  /git checkout "[0-9a-f]+"/ {
    match($0, /"[0-9a-f]+"/)
    print n, "pin", substr($0, RSTART + 1, RLENGTH - 2)
    next
  }
  /KHQ201_INSTRUMENT/ { next }
  /python3 \/root\/work\/patches\/apply_khandaq_/ {
    kind = ($0 ~ /if \[ -f /) ? "if-there" : "patch"
    match($0, /python3 \/root\/work\/patches\/apply_khandaq_[a-z0-9_]+\.py [^ |;]+/)
    split(substr($0, RSTART, RLENGTH), w, " ")
    sub(/^\/root\/work\/patches\//, "", w[2])
    print n, kind, w[2], w[3]
  }
' "$DEPS" > "$OUT/builds.txt"

builds=$(awk '{print $1}' "$OUT/builds.txt" | sort -u | wc -l | tr -d ' ')
[ "$builds" -ge 1 ] || { echo "deps.sh: no build of c-toxcore found" >&2; exit 2; }
awk '$1 == 1 { $1 = ""; print }' "$OUT/builds.txt" > "$OUT/first.txt"
for n in $(awk '{print $1}' "$OUT/builds.txt" | sort -u); do
  awk -v n="$n" '$1 == n { $1 = ""; print }' "$OUT/builds.txt" | cmp -s - "$OUT/first.txt" \
    || { echo "deps.sh: the build $n of c-toxcore takes other patches than the first" >&2; exit 2; }
done
PIN=$(awk '$1 == "pin" { print $2 }' "$OUT/first.txt")
[ "$(printf '%s\n' "$PIN" | grep -c .)" -eq 1 ] || { echo "deps.sh: not one pin of c-toxcore" >&2; exit 2; }

if [ -n "${TOXCORE_SRC:-}" ]; then
  SRC="$TOXCORE_SRC"
  echo "toxcore: $SRC as it is (the pin of deps.sh: $PIN)"
else
  if ! command -v git >/dev/null 2>&1 \
      || ! git clone -q --filter=blob:none --no-checkout https://github.com/zoff99/c-toxcore "$OUT/c-toxcore" 2>/dev/null \
      || ! git -C "$OUT/c-toxcore" -c advice.detachedHead=false checkout -q "$PIN" 2>/dev/null; then
    echo "SKIPPED: $WHAT no copy of c-toxcore $PIN (git or the network missing)" >&2
    exit 0
  fi
  SRC="$OUT/c-toxcore"
  applied=0
  while read -r kind script target; do
    case "$kind" in
      pin) continue ;;
      if-there) [ -f "$PATCHES/$script" ] || continue ;;
    esac
    (cd "$SRC" && python3 -I "$PATCHES/$script" "$target" > /dev/null)
    applied=$((applied + 1))
  done < "$OUT/first.txt"
  echo "toxcore: c-toxcore $PIN with the $applied patches of deps.sh"
fi

TC="$SRC/toxcore"
mkdir -p "$OUT/obj"
for f in DHT.c LAN_discovery.c ccompat.c crypto_core.c logger.c mono_time.c network.c ping.c ping_array.c \
    shared_key_cache.c state.c util.c; do
  # shellcheck disable=SC2086
  (cd "$TC" && "$CC_BIN" -std=gnu11 -O2 -w $SODIUM_CFLAGS -c "$f" -o "$OUT/obj/${f%.c}.o")
done
# shellcheck disable=SC2086
(cd "$HERE" && "$CC_BIN" -std=gnu11 -O2 -Wall -Wextra -Werror $SODIUM_CFLAGS -isystem "$TC" \
  -o "$OUT/dht_key_switch_test" dht_key_switch_test.c "$OUT"/obj/*.o $SODIUM_LIBS -pthread)
"$OUT/dht_key_switch_test" "$@"
