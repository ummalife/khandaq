#!/usr/bin/env bash
# The Khandaq app icon of every client, written from the masters in brand/icon/.
#
# brand/icon/ is a byte copy of the design kit v2's Handoff/Store/Icon (redesign v2, 16.12.2026): Pine is the
# main icon, Night the dark one; Pine-1024.png and Night-1024.png are opaque, Layers/ holds the Android adaptive
# layers (1080 by 1080 for 108 dp) and the vector layers of iOS. The kit has no tinted iOS icon: it is drawn here
# from the Pine foreground, in grey on black. This script is the brand step's only source of the app icon
# (scripts/apply-brand-assets.sh calls it), so a rerun of the brand step never brings an older icon back.
#
# Usage: scripts/build-brand-icons.sh [ios] [android] [desktop] [web] ...   (no argument: every platform)
# Needs ImageMagick 7 (`magick`) with its SVG reader (librsvg). PNGs are written without time chunks or
# metadata, so a rerun with the same ImageMagick writes the same bytes.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/brand/icon"
IOS_ASSETS="$ROOT/khandaq-ios/Antidote/Images.xcassets"
ANDROID_MAIN="$ROOT/khandaq-android-trifa/android-refimpl-app/app/src/main"
DESKTOP="$ROOT/khandaq-desktop"
WEB_ASSETS="$ROOT/web/assets"

command -v magick >/dev/null || { echo "build-brand-icons: needs ImageMagick 7 (magick)" >&2; exit 1; }
[[ -f "$SRC/Pine.svg" ]] || { echo "build-brand-icons: missing $SRC/Pine.svg" >&2; exit 1; }
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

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

build_android() {
  echo "==> Android"
  local res="$ANDROID_MAIN/res"
  # The adaptive icon's visible 72 dp: the middle two thirds of the kit's 108 dp layers, at 720 by 720, then the
  # older flat icons cut from it, a rounded square and a circle, transparent around.
  magick "$SRC/Layers/Pine/Android-Background.png" "$SRC/Layers/Pine/Android-Foreground.png" -composite \
    -crop 720x720+180+180 +repage -alpha off "$WORK/visible.png"
  magick "$WORK/visible.png" -alpha set \( -size 720x720 xc:none -fill white \
    -draw "roundrectangle 0,0 719,719 144,144" \) -compose DstIn -composite "$WORK/square.png"
  magick "$WORK/visible.png" -alpha set \( -size 720x720 xc:none -fill white -draw "circle 359.5,359.5 359.5,0" \) \
    -compose DstIn -composite "$WORK/round.png"
  local spec density icon layer dir
  for spec in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
    density="${spec%%:*}"
    icon="${spec#*:}"
    layer=$((icon * 9 / 4)) # 108 dp
    dir="$res/mipmap-$density"
    # The adaptive layers (mipmap-anydpi-v26/ic_launcher4*.xml): the background with its mountains, the
    # foreground, and the one-colour layer of themed icons (Android 13).
    write_png "$SRC/Layers/Pine/Android-Background.png" -filter Lanczos -resize "${layer}x${layer}" -alpha off \
      -define png:color-type=2 "$dir/ic_launcher4_background.png"
    write_png "$SRC/Layers/Pine/Android-Foreground.png" -filter Lanczos -resize "${layer}x${layer}" \
      -define png:color-type=6 "$dir/ic_launcher4_foreground.png"
    write_png "$SRC/Layers/Android-Monochrome.png" -filter Lanczos -resize "${layer}x${layer}" \
      -define png:color-type=4 "$dir/ic_launcher4_monochrome.png"
    # The flat icons of 48 dp: ic_launcher4 where adaptive icons are not drawn, ic_launcher in the app's own views.
    local name
    for name in ic_launcher4 ic_launcher; do
      write_png "$WORK/square.png" -filter Lanczos -resize "${icon}x${icon}" -define png:color-type=6 "$dir/$name.png"
      write_png "$WORK/round.png" -filter Lanczos -resize "${icon}x${icon}" -define png:color-type=6 \
        "$dir/${name}_round.png"
    done
    # Khandaq Community's tile is the app's icon, square as on iOS (AirTileView rounds it), 108 dp.
    pine_square "$layer" "$res/drawable-$density/kq_community_tile.png"
  done
  # Android Studio's Play icon beside the source set: the kit's 512 with alpha.
  cp -f "$SRC/Pine-512.png" "$ANDROID_MAIN/ic_launcher4-playstore.png"
}

# The four bytes of N, most significant first (the lengths of an .icns).
be32() {
  printf "$(printf '\\%03o\\%03o\\%03o\\%03o' $(($1 >> 24 & 255)) $(($1 >> 16 & 255)) $(($1 >> 8 & 255)) $(($1 & 255)))"
}

# The two or four bytes of N, least significant first (the fields of an .ico).
le16() {
  printf "$(printf '\\%03o\\%03o' $(($1 & 255)) $(($1 >> 8 & 255)))"
}
le32() {
  printf "$(printf '\\%03o\\%03o\\%03o\\%03o' $(($1 & 255)) $(($1 >> 8 & 255)) $(($1 >> 16 & 255)) $(($1 >> 24 & 255)))"
}

# An .ico of PNG images (Windows Vista and later read PNG at every size), each the Pine square at SIZE.
write_ico() {
  local out="$1"
  shift
  local size offset=$((6 + 16 * $#)) length
  for size in "$@"; do
    pine_square "$size" "$WORK/ico-$size.png"
  done
  {
    le16 0
    le16 1
    le16 $#
    for size in "$@"; do
      length=$(wc -c < "$WORK/ico-$size.png")
      printf "$(printf '\\%03o\\%03o' $((size & 255)) $((size & 255)))" # 256 is written as 0
      printf '\000\000'
      le16 1
      le16 32
      le32 "$length"
      le32 "$offset"
      offset=$((offset + length))
    done
    for size in "$@"; do
      cat "$WORK/ico-$size.png"
    done
  } > "$out"
}

# An .icns of PNG elements, TYPE:SIZE..., each the Pine square at its size (Apple's Icon Composer types:
# icp4 16, icp5 32, ic11 16@2x, ic12 32@2x, ic07 128, ic13 128@2x, ic08 256, ic14 256@2x, ic09 512, ic10 512@2x).
write_icns() {
  local out="$1"
  shift
  local spec type size total=8
  for spec in "$@"; do
    size="${spec#*:}"
    pine_square "$size" "$WORK/icns-$size.png"
    total=$((total + 8 + $(wc -c < "$WORK/icns-$size.png")))
  done
  {
    printf 'icns'
    be32 "$total"
    for spec in "$@"; do
      type="${spec%%:*}"
      size="${spec#*:}"
      printf '%s' "$type"
      be32 $((8 + $(wc -c < "$WORK/icns-$size.png")))
      cat "$WORK/icns-$size.png"
    done
  } > "$out"
}

build_desktop() {
  echo "==> Desktop"
  local icons="$DESKTOP/img/icons" size
  # The vector of the window, the notifications and Linux's scalable icon: the kit's Pine as it is.
  cp -f "$SRC/Pine.svg" "$icons/khandaq.svg"
  cp -f "$SRC/Pine.svg" "$DESKTOP/resources/khandaq/icon.svg"
  # Linux hicolor sizes (cmake/Installation.cmake, scripts/build-linux-deb.sh) and the 512 of resources/khandaq.
  for size in 14 16 22 24 32 36 48 64 72 96 128 192 256 512; do
    pine_square "$size" "$icons/${size}x${size}/khandaq.png"
  done
  pine_square 512 "$DESKTOP/resources/khandaq/icon.png"
  # Windows: the sizes of the executable and the installer (windows/qtox.rc, qtox64.nsi).
  write_ico "$DESKTOP/windows/khandaq.ico" 16 24 32 48 64 128 256
  # macOS: the bundle's icon (osx/info.plist CFBundleIconFile).
  write_icns "$icons/khandaq.icns" icp4:16 icp5:32 ic11:32 ic12:64 ic07:128 ic13:256 ic08:256 ic14:512 ic09:512 \
    ic10:1024
}

build_web() {
  echo "==> Site"
  # The site shows the icon people get on their phone (the pages link these names): the favicons, the
  # apple-touch-icon, the header's tile (app-icon, drawn at 32 px, rounded by style.css), and pwa-192 and pwa-512,
  # the picture of a shared link and of the site's schema.
  local spec
  for spec in favicon-16:16 favicon-32:32 favicon-48:48 app-icon-64:64 app-icon-96:96 apple-touch-icon:180 \
              pwa-192:192 pwa-512:512; do
    pine_square "${spec#*:}" "$WEB_ASSETS/${spec%%:*}.png"
  done
}

platforms=("$@")
[[ ${#platforms[@]} -gt 0 ]] || platforms=(ios android desktop web)
for platform in "${platforms[@]}"; do
  case "$platform" in
    ios) build_ios ;;
    android) build_android ;;
    desktop) build_desktop ;;
    web) build_web ;;
    *) echo "build-brand-icons: unknown platform $platform (ios, android, desktop, web)" >&2; exit 2 ;;
  esac
done
echo "Done. Rebuild the clients to pick up the icons."
