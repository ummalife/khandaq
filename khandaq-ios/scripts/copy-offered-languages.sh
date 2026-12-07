#!/bin/bash
# KHANDAQ (task 25, docs/APP-LANGUAGES.md): the app's bundle holds the .lproj of exactly the languages iOS offers. They are
# the CFBundleLocalizations of the app's Info.plist (its source, Antidote/Antidote-Info.plist: Xcode may write the built
# one after this phase, or not yet at all in a fresh build), which tools/app-languages/gen_language_lists.py writes from
# tools/app-languages/offered.json; a language is offered only once tools/app-languages/check_app_languages.py finds it
# whole. A build phase of the app runs this after its resources: it writes Localizable.strings, Localizable.stringsdict
# and InfoPlist.strings of every offered language from Antidote/<code>.lproj (checked and in binary form, as Xcode
# writes the languages of its variant groups), so adding a language needs no edit of project.pbxproj, and it takes out
# every .lproj of a language not offered. The extensions read the app's .lproj (AppStrings), so they speak the same
# languages.
#
# Run by Xcode (SRCROOT, TARGET_BUILD_DIR, UNLOCALIZED_RESOURCES_FOLDER_PATH, INFOPLIST_FILE), or by hand:
#   copy-offered-languages.sh <source folder of the .lproj> <bundle> <Info.plist>
set -euo pipefail

SOURCE="${1:-${SRCROOT:-}/Antidote}"
BUNDLE="${2:-${TARGET_BUILD_DIR:-}/${UNLOCALIZED_RESOURCES_FOLDER_PATH:-}}"
PLIST="${3:-${SRCROOT:-}/${INFOPLIST_FILE:-}}"
TABLES="Localizable.strings Localizable.stringsdict InfoPlist.strings"

fail() {
    echo "error: copy-offered-languages: $*" >&2
    exit 1
}

[ -d "$SOURCE" ] || fail "no source folder $SOURCE"
[ -d "$BUNDLE" ] || fail "no bundle $BUNDLE"
[ -f "$PLIST" ] || fail "no Info.plist $PLIST"

offered=()
index=0
while code=$(/usr/libexec/PlistBuddy -c "Print :CFBundleLocalizations:$index" "$PLIST" 2> /dev/null); do
    case "$code" in
        "" | *[!A-Za-z0-9_-]*) fail "a strange language code in CFBundleLocalizations: '$code'" ;;
    esac
    offered+=("$code")
    index=$((index + 1))
done
[ "${#offered[@]}" -gt 0 ] || fail "CFBundleLocalizations of $PLIST lists no language"

is_offered() {
    local code
    for code in "${offered[@]}"; do
        [ "$code" = "$1" ] && return 0
    done
    return 1
}

for code in "${offered[@]}"; do
    from="$SOURCE/$code.lproj"
    [ -f "$from/Localizable.strings" ] || fail "$code is offered and $from/Localizable.strings is missing"
    mkdir -p "$BUNDLE/$code.lproj"
    for table in $TABLES; do
        if [ -f "$from/$table" ]; then
            plutil -lint -s "$from/$table" > /dev/null || fail "$from/$table does not read"
            plutil -convert binary1 -o "$BUNDLE/$code.lproj/$table" "$from/$table"
        else
            rm -f "$BUNDLE/$code.lproj/$table"
        fi
    done
done

for folder in "$BUNDLE"/*.lproj; do
    [ -d "$folder" ] || continue
    code=$(basename "$folder" .lproj)
    if [ "$code" != "Base" ] && ! is_offered "$code"; then
        rm -rf "$folder"
    fi
done
