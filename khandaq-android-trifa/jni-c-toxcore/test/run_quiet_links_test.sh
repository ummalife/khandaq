#!/bin/bash
# KHANDAQ (docs/NETWORK.md rules 69 and 70): builds the desktop's toxcore tests khandaq_alive_received and
# khandaq_quiet_links against the toxcore the native libraries of Android are built from, and runs them: toxcore
# counts the alive packets of each friend (patches/apply_khandaq_alive_count.py), and after a time without a pass it
# drops the link of each friend that no alive packet went to for FRIEND_CONNECTION_TIMEOUT seconds or more, and keeps
# the others; khandaq_quiet_links reads the count of alive packets to know when an alive packet came. The toxcore
# is the one circle_scripts/deps.sh fetches: its pin, then its apply_khandaq_*.py in its order, read from deps.sh itself
# as run_dht_key_switch_test.sh reads them, so that the two cannot drift apart. Every file of its library is built as
# it is, without the -DNDEBUG of the Android build so that toxcore's asserts check the tests' use of it; each test is
# the desktop's file, copied into the tree so that it reads the tree's headers; all with libsodium.
# What cannot run passes with a SKIPPED line that says why on stderr: no C compiler, no libsodium, or no copy of the
# pin (git or the network missing).
#
#   run_quiet_links_test.sh                       fetches the pin into a folder of its own and patches it
#   TOXCORE_SRC=DIR run_quiet_links_test.sh       a tree fetched and patched so already, copied and used as it is
#   SODIUM_CFLAGS=... SODIUM_LIBS=... run_...     libsodium where pkg-config does not know it; on Windows (MinGW) the
#                                                 libraries of its sockets are added
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"
DEPS="$ROOT/khandaq-android-trifa/circle_scripts/deps.sh"
PATCHES="$ROOT/khandaq-android-trifa/patches"
TEST_DIR="$ROOT/khandaq-desktop/buildscripts/toxcore/auto_tests"
TESTS="khandaq_alive_received khandaq_quiet_links"
WHAT="alive count and quiet links (rules 69 and 70): the desktop's tests of them did not run on Android's toxcore,"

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
if [ -n "${SODIUM_CFLAGS:-}" ] && [ -n "${SODIUM_LIBS:-}" ]; then
  echo "libsodium: SODIUM_CFLAGS and SODIUM_LIBS as given"
elif command -v pkg-config >/dev/null 2>&1 && pkg-config --exists libsodium; then
  SODIUM_CFLAGS=$(pkg-config --cflags libsodium)
  SODIUM_LIBS=$(pkg-config --libs libsodium)
else
  echo "SKIPPED: $WHAT pkg-config finds no libsodium, and SODIUM_CFLAGS and SODIUM_LIBS are not set" >&2
  exit 0
fi
SYSTEM_LIBS="-pthread"
case "$(uname -s)" in
  MINGW* | MSYS* | CYGWIN*) SYSTEM_LIBS="-lws2_32 -liphlpapi -pthread" ;;
esac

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

SRC="$OUT/c-toxcore"
if [ -n "${TOXCORE_SRC:-}" ]; then
  cp -R "$TOXCORE_SRC" "$SRC"
  echo "toxcore: a copy of $TOXCORE_SRC as it is (the pin of deps.sh: $PIN)"
else
  if ! command -v git >/dev/null 2>&1 \
      || ! git clone -q --filter=blob:none --no-checkout https://github.com/zoff99/c-toxcore "$SRC" 2>/dev/null \
      || ! git -C "$SRC" -c advice.detachedHead=false checkout -q "$PIN" 2>/dev/null; then
    echo "SKIPPED: $WHAT no copy of c-toxcore $PIN (git or the network missing)" >&2
    exit 0
  fi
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
for test in $TESTS; do
  cp "$TEST_DIR/${test}_test.c" "$SRC/auto_tests/"
done

# The library's sources as the first list of the tree's CMakeLists names them, without ToxAV, which ends at its
# first closing parenthesis, and the test helpers of the tree.
sources=$(awk '/^set\(toxcore_SOURCES$/ { on = 1; next } on { print; if (/\)/) exit }' "$SRC/CMakeLists.txt" \
  | tr -d ')' | tr -s ' \t' '\n' | grep -E '\.c$' | grep -v -E '^toxav/')
[ -n "$sources" ] || { echo "the CMakeLists of c-toxcore names no sources" >&2; exit 2; }
mkdir -p "$OUT/obj"
# The paths go relative to the tree: a compiler of Windows reads no MSYS path from inside a file.
for src in $sources testing/misc_tools.c; do
  # shellcheck disable=SC2086
  (cd "$SRC" && "$CC_BIN" -std=gnu11 -O1 -g -w -I. -Itoxcore -Ithird_party -Ithird_party/cmp $SODIUM_CFLAGS \
    -c "$src" -o "$OUT/obj/$(printf '%s' "$src" | tr '/' '_').o")
done
for test in $TESTS; do
  # shellcheck disable=SC2086
  (cd "$SRC" && "$CC_BIN" -std=gnu11 -O1 -g -w -I. -Itoxcore -Ithird_party -Ithird_party/cmp $SODIUM_CFLAGS \
    -o "$OUT/${test}_test" "auto_tests/${test}_test.c" "$OUT"/obj/*.o $SODIUM_LIBS $SYSTEM_LIBS)
  "$OUT/${test}_test"
done
