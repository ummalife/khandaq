#!/usr/bin/env bash
# KHANDAQ (24.12.2026): the gate every QA script of scripts/ runs on an APK right before it installs it on a device
# or an emulator; scripts/check-qa-emulator-apk.py holds each install to it.
#
# A test profile of a release build joins Khandaq Community at its first start: KhandaqCommunity.qaKeepsOut reads
# the files that keep a test profile out (qa-no-community, qa-join-community) in a debug build only, and run-as, which
# puts them there, does not work on a release build. The name of that file is in the dex of every build, so it tells
# nothing; the manifest does. An APK passes only when aapt (or aapt2) dump badging says application-debuggable. No
# APK, no aapt, an empty answer or no such line: exit 3, and the caller installs nothing. There is no way around it
# but the one below.
#
#   qa-require-debug-apk.sh APK
#   KQ_QA_RELEASE_OFFLINE=1 qa-require-debug-apk.sh --release-offline APK
#
# --release-offline is for a script whose purpose is the release build itself (RELEASE_OFFLINE in
# check-qa-emulator-apk.py names them): there a release build passes only with KQ_QA_RELEASE_OFFLINE=1, set by hand,
# and the devices it goes to must have no network. Without the flag the variable changes nothing.
#
# aapt is AAPT when set, else the newest of the SDK's build-tools (ANDROID_HOME, ANDROID_SDK_ROOT, the SDK's usual
# places on macOS, Linux and Windows), else aapt or aapt2 on PATH.
set -u

release_ok=0
if [ "${1:-}" = "--release-offline" ]; then
  release_ok=1
  shift
fi
if [ "$#" -ne 1 ] || [ -z "$1" ]; then
  echo "qa-require-debug-apk: usage: qa-require-debug-apk.sh [--release-offline] APK" >&2
  exit 3
fi
apk="$1"
if [ ! -f "$apk" ]; then
  echo "qa-require-debug-apk: no APK at $apk, nothing is installed" >&2
  exit 3
fi

find_aapt() {
  local sdk tool found=""
  if [ -n "${AAPT:-}" ]; then
    [ -f "$AAPT" ] && [ -x "$AAPT" ] && { echo "$AAPT"; return 0; }
    return 1
  fi
  for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" \
      "${LOCALAPPDATA:-}/Android/Sdk"; do
    [ -n "$sdk" ] && [ -d "$sdk/build-tools" ] || continue
    for tool in "$sdk"/build-tools/*/aapt "$sdk"/build-tools/*/aapt.exe "$sdk"/build-tools/*/aapt2 \
        "$sdk"/build-tools/*/aapt2.exe; do
      [ -f "$tool" ] && [ -x "$tool" ] && found="$tool"
    done
    [ -n "$found" ] && { echo "$found"; return 0; }
  done
  for tool in aapt aapt2; do
    command -v "$tool" 2>/dev/null && return 0
  done
  return 1
}

if ! aapt=$(find_aapt); then
  echo "qa-require-debug-apk: no aapt or aapt2 (set AAPT or ANDROID_HOME): $apk is not installed" >&2
  exit 3
fi
badging=$("$aapt" dump badging "$apk" 2>/dev/null | tr -d '\r')
if [ -z "$badging" ]; then
  echo "qa-require-debug-apk: $aapt says nothing of $apk: it is not installed" >&2
  exit 3
fi
if printf '%s\n' "$badging" | grep -qx "application-debuggable"; then
  exit 0
fi
if [ "$release_ok" = 1 ] && [ "${KQ_QA_RELEASE_OFFLINE:-}" = 1 ]; then
  echo "qa-require-debug-apk: $apk is a release build, let through by KQ_QA_RELEASE_OFFLINE=1: the devices it goes" \
    "to must have no network, or its test profiles join Khandaq Community" >&2
  exit 0
fi
echo "qa-require-debug-apk: $apk is not a debug build (no application-debuggable): a test profile of it would join" \
  "Khandaq Community, so it is not installed" >&2
if [ "$release_ok" = 1 ]; then
  echo "qa-require-debug-apk: this script takes a release build only with KQ_QA_RELEASE_OFFLINE=1 and devices" \
    "without network" >&2
fi
exit 3
