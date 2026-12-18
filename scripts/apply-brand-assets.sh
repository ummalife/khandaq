#!/usr/bin/env bash
# Apply the Khandaq brand to every platform target. The app icon of every client comes from brand/icon, the design kit
# v2's masters, through scripts/build-brand-icons.sh. The older Khandaq_Messenger_Brand_Asset_Pack zip, when it is
# there, gives only the reference pictures of the stores and the website (brand/store, brand/website): its Android,
# iOS, desktop and site icons are the older icon and are never copied, so a rerun cannot bring that icon back.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ZIP="${KHANDAQ_BRAND_ZIP:-$HOME/Downloads/Khandaq_Messenger_Brand_Asset_Pack.zip}"
EXTRACT="$ROOT/brand/_pack"
IOS_ICON="$ROOT/khandaq-ios/Antidote/Images.xcassets/AppIcon.appiconset"

# Android (adaptive layers, themed layer, the flat icons), iOS (the catalogue keeps its own Contents.json: single
# 1024 entries, any, dark and tinted), the desktop (the vector, Linux's sizes, Windows' .ico, macOS's .icns) and the
# site (web/assets, linked by fixed names).
bash "$ROOT/scripts/build-brand-icons.sh" android ios desktop web

# Drop legacy Antidote Icon-App-* entries so Xcode cannot pick stale assets.
rm -f "$IOS_ICON"/Icon-App-*.png "$IOS_ICON"/ItunesArtwork@2x.png

if [[ ! -f "$ZIP" ]]; then
  echo "No brand zip at $ZIP: the reference pictures of the stores and the website stay as they are."
  exit 0
fi

echo "==> Extract brand pack"
rm -rf "$EXTRACT"
mkdir -p "$EXTRACT"
unzip -qo "$ZIP" -d "$EXTRACT"

B="$EXTRACT/Brand"

echo "==> Store assets (reference)"
mkdir -p "$ROOT/brand/store"
cp -f "$B/Store/GooglePlay/"*.png "$ROOT/brand/store/" 2>/dev/null || true
cp -f "$B/Website/"*.png "$ROOT/brand/website/" 2>/dev/null || mkdir -p "$ROOT/brand/website" && cp -f "$B/Website/"*.png "$ROOT/brand/website/" 2>/dev/null || true

echo "Done. Rebuild clients to pick up binary icon changes."
