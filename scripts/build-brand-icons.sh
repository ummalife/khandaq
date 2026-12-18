#!/usr/bin/env bash
# The Khandaq app icon of every client, written from the masters in brand/icon/.
#
# brand/icon/ is a byte copy of the design kit v2's Handoff/Store/Icon (redesign v2, 16.12.2026): Pine is the
# main icon, Night the dark one; Pine-1024.png and Night-1024.png are opaque, Layers/ holds the Android adaptive
# layers (1080 by 1080 for 108 dp) and the vector layers of iOS. The kit has no tinted iOS icon: it is drawn here
# from the Pine foreground, in grey on black. This script is the brand step's only source of the app icon
# (scripts/apply-brand-assets.sh calls it), so a rerun of the brand step never brings an older icon back.
#
# Usage: scripts/build-brand-icons.sh [ios] ...   (no argument: every platform)
# Needs ImageMagick 7 (`magick`) with its SVG reader (librsvg). PNGs are written without time chunks or
# metadata, so a rerun with the same ImageMagick writes the same bytes.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/brand/icon"
IOS_ASSETS="$ROOT/khandaq-ios/Antidote/Images.xcassets"

command -v magick >/dev/null || { echo "build-brand-icons: needs ImageMagick 7 (magick)" >&2; exit 1; }
[[ -f "$SRC/Pine.svg" ]] || { echo "build-brand-icons: missing $SRC/Pine.svg" >&2; exit 1; }

# magick ARGS... OUT: the last argument is the file written; no metadata, no time, 8 bits a channel.
write_png() {
  local out="${*: -1}"
  local args=("${@:1:$#-1}")
  mkdir -p "$(dirname "$out")"
  magick "${args[@]}" -strip -depth 8 -define png:exclude-chunks=date,time "$out"
}

# An opaque square of the main icon, SIZE pixels a side, downscaled from the kit's 1024 raster.
pine_square() {
  local size="$1" out="$2"
  write_png "$SRC/Pine-1024.png" -filter Lanczos -resize "${size}x${size}" -alpha off -define png:color-type=2 "$out"
}

build_ios() {
  echo "==> iOS"
  local set="$IOS_ASSETS/AppIcon.appiconset"
  # The catalogue keeps its three single-size entries (Contents.json): any, dark, tinted.
  cp -f "$SRC/Pine-1024.png" "$set/AppIcon-1024.png"
  cp -f "$SRC/Night-1024.png" "$set/AppIcon-1024-dark.png"
  # Tinted (iOS 18): the Pine foreground's own shading in grey, on black, opaque; the system tints the grey.
  write_png -background black "$SRC/Layers/Pine/iOS-Foreground.svg" -alpha remove -alpha off \
    -grayscale Rec709Luma -define png:color-type=0 "$set/AppIcon-1024-tinted.png"
  # Khandaq Community's tile is the app's icon (AirTileView rounds it).
  local tile="$IOS_ASSETS/Other/kq-community.imageset"
  pine_square 64 "$tile/kq-community@1x.png"
  pine_square 128 "$tile/kq-community@2x.png"
  pine_square 192 "$tile/kq-community@3x.png"
  # The in-app banner's application icon (NotificationCoordinator.registerInAppNotificationAppId).
  local banner="$IOS_ASSETS/Other/notification-app-icon.imageset"
  pine_square 20 "$banner/icon-20.png"
  pine_square 40 "$banner/icon-40.png"
  pine_square 80 "$banner/icon-80.png"
}

platforms=("$@")
[[ ${#platforms[@]} -gt 0 ]] || platforms=(ios)
for platform in "${platforms[@]}"; do
  case "$platform" in
    ios) build_ios ;;
    *) echo "build-brand-icons: unknown platform $platform (ios)" >&2; exit 2 ;;
  esac
done
echo "Done. Rebuild the clients to pick up the icons."
