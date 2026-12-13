#!/usr/bin/env bash
# The desktop's tests on Linux, in the image and the build directory of scripts/build-linux-docker.sh
# (run it first): every target built (make -k, so that every error shows, not the first) and the whole
# suite run offscreen, without a network.
#
# KHANDAQ (12.12.2026): the releases built the tests on Linux (make -k all) and never ran them, so two
# tests that failed there on master went unseen until a hand run of the builder image.
#
#   ./scripts/test-linux-docker.sh
#   KHANDAQ_LINUX_IMAGE, KHANDAQ_LINUX_CACHE, KHANDAQ_LINUX_PLATFORM   as in build-linux-docker.sh
#   KHANDAQ_TEST_JOBS        tests run at once (default: the processors of the container)
#   KHANDAQ_TEST_CONTAINER   a name for the container, for a script that watches it
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PLATFORM="${KHANDAQ_LINUX_PLATFORM:-linux/amd64}"
IMAGE="${KHANDAQ_LINUX_IMAGE:-khandaq-builder:ubuntu24.04-amd64}"
CACHE_VOL="${KHANDAQ_LINUX_CACHE:-khandaq-linux-build-cache-amd64}"

if ! docker volume inspect "$CACHE_VOL" > /dev/null 2>&1; then
  echo "no build volume $CACHE_VOL: run scripts/build-linux-docker.sh first" >&2
  exit 1
fi

name_args=()
if [[ -n "${KHANDAQ_TEST_CONTAINER:-}" ]]; then
  name_args=(--name "$KHANDAQ_TEST_CONTAINER")
fi

# The build configured /build/src, a copy of khandaq-desktop/, so the tests look beside it in /build:
# the vectors of tools/ and design/, and test_listmenu the sources of khandaq-desktop/ and khandaq-ios/
# (KHANDAQ_REPOSITORY, the parent of the source directory).
echo "==> Building every target and running the tests inside the container ($PLATFORM)..."
docker run --rm --platform "$PLATFORM" --network none ${name_args[@]+"${name_args[@]}"} \
  -e KHANDAQ_TEST_JOBS="${KHANDAQ_TEST_JOBS:-}" \
  -v "$CACHE_VOL:/build" \
  -v "$ROOT/tools:/build/tools:ro" \
  -v "$ROOT/design:/build/design:ro" \
  -v "$ROOT/khandaq-desktop:/build/khandaq-desktop:ro" \
  -v "$ROOT/khandaq-ios:/build/khandaq-ios:ro" \
  "$IMAGE" \
  bash -c '
    set -uo pipefail
    cd /build/out || { echo "no /build/out: run scripts/build-linux-docker.sh first"; exit 1; }
    jobs="${KHANDAQ_TEST_JOBS:-$(nproc)}"
    make -k -j"$(nproc)" all
    built=$?
    echo "make-all exit=$built"
    # The tests run as a user without privileges, as people run the app: root writes into a folder
    # made read-only, so the tests that make one to see a step refused (test_lockerase) saw it go
    # through. The image has such a user (uid 1000) or one is made in this container only.
    tester="$(getent passwd 1000 | cut -d: -f1)"
    if [[ -z "$tester" ]]; then
      useradd --create-home --uid 1000 kqtest && tester=kqtest
    fi
    chown -R "$tester": /build/out
    home="$(runuser -u "$tester" -- mktemp -d)"
    # Offscreen, as the tests are written for. Under emulation a Qt test function can take longer
    # than the 300 s Qt gives it by default (a split of a message of 10 MB).
    runuser -u "$tester" -- env HOME="$home" QT_QPA_PLATFORM=offscreen QTEST_FUNCTION_TIMEOUT=1800000 \
      ctest -j"$jobs" --output-on-failure --timeout 2400
    tested=$?
    echo "ctest exit=$tested"
    [[ "$built" -eq 0 && "$tested" -eq 0 ]]
  '
echo "Linux tests OK"
