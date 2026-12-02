#!/usr/bin/env bash
# The source of the desktop client as one archive, what GPL-3.0 asks for beside the programs.
#
# It is the tree of one commit without the folders named in EXCLUDE: never the working copy, and never a list of what
# to take. Such a list forgot what the build reads (audio, util, test, res.qrc, resources), and the archive did not
# configure. scripts/check-release-source.py checks the archive, in CI too.
#
# Usage: ./scripts/package-release-source.sh [VERSION] [COMMIT]     (the VERSION file of the commit, and HEAD)
#        KHANDAQ_SOURCE_OUT: the folder to write to instead of dist/releases
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
COMMIT="$(git -C "$ROOT" rev-parse --verify "${2:-HEAD}^{commit}")"
VERSION="${1:-$(git -C "$ROOT" show "$COMMIT:VERSION")}"
if [[ ! "$VERSION" =~ ^[0-9A-Za-z][0-9A-Za-z._-]*$ ]]; then
  echo "bad version: $VERSION" >&2
  exit 1
fi
OUT_DIR="${KHANDAQ_SOURCE_OUT:-$ROOT/dist/releases}"
NAME="khandaq-desktop-${VERSION}-source"
ARCHIVE="$NAME.tar.gz"

EXCLUDE=(
  # The other clients, the site and the servers.
  khandaq-android
  khandaq-android-trifa
  khandaq-ios
  web
  infra
  # Programs that are in the tree by history and that no build reads.
  khandaq-desktop/local-deps
  khandaq-desktop/buildscripts/toxext/test/deferred_packets
  khandaq-desktop/buildscripts/toxext/test/mismatched_extension_ids
  khandaq-desktop/buildscripts/toxext/test/multiple_big_packets
  khandaq-desktop/buildscripts/toxext/test/peer_no_extension
  khandaq-desktop/buildscripts/toxext/test/peer_no_toxext
  khandaq-desktop/buildscripts/toxext/test/peer_sometimes_no_extension
  khandaq-desktop/buildscripts/toxext/test/simple_extension_test
)

mkdir -p "$OUT_DIR"
# gzip -n: neither a name nor a time in the header, so the same commit gives the same archive.
git -C "$ROOT" archive --format=tar --prefix="$NAME/" "$COMMIT" -- . "${EXCLUDE[@]/#/:(exclude)}" \
  | gzip -n -9 > "$OUT_DIR/$ARCHIVE.part"
mv "$OUT_DIR/$ARCHIVE.part" "$OUT_DIR/$ARCHIVE"

(cd "$OUT_DIR" && shasum -a 256 "$ARCHIVE" | tee "$ARCHIVE.sha256")
ls -la "$OUT_DIR/$ARCHIVE"
echo "Source package of $COMMIT: $OUT_DIR/$ARCHIVE"
