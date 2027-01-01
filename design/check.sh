#!/bin/bash
# Every check of the redesign in one run: the design tokens with their contrast rules and generated
# client files, the scripts of the design pages, the directions page, and the forbidden-glyph rule
# over the design documents, the design system and the client files the redesign has rewritten.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"

python3 "$HERE/system/build.py" --check
# The icons of the kit (tools/icons/kit_icons.py): every icon of the catalog converts, and each variant iOS draws
# shape by shape keeps the shapes of its source (catalog.json ios.variants); Android draws none of them.
python3 -I -W error "$ROOT/tools/icons/kit_icons.py" --self-test
# The site links its token copy with a content stamp; a token change must restamp the pages.
python3 "$ROOT/scripts/version-site-assets.py" --check
# Appearance (task 16): the theme vectors every client tests against, the font cascade over the real
# font files, and the ratchet that lets colour, size and font literals in client code only fall.
python3 -I "$ROOT/tools/appearance/build_theme_vectors.py" --check
# Export and import of the appearance (stage 5): the file, the link of kind "a", every refusal.
python3 -I "$ROOT/tools/appearance/build_exchange_vectors.py" --check
# Video messages (task 26): the circle tag, the kinds, the limits.
python3 -I "$ROOT/tools/video-messages/build_video_message_vectors.py" --check
# The file of a circle against sections 2 and 9: the desktop encoder's sample keeps every rule, and one mutation of
# its headers or its id for each rule breaks that rule alone.
python3 -I -W error "$ROOT/tools/video-messages/check_circle_file.py" --self-test
# Voice notes and circles one after another (task 29): the ends, the next one, the wait, the log, the speed
# (docs/PLAY-NEXT.md).
python3 -I -W error "$ROOT/tools/play-next/build_play_next_vectors.py" --check
# Khandaq Community explains itself (task 32): the card, the section of the info, the QA hook, the marks of a restore
# (docs/COMMUNITY-HINT.md).
python3 -I "$ROOT/tools/community-hint/build_community_hint_vectors.py" --check
# A member of a group is a contact only once the contact confirms it (SEC-08, GRP-21): the subject, the packets, the
# answers, the table of the exchange (docs/DESIGN-group-member-proof.md).
python3 -I "$ROOT/tools/group-contacts/build_member_proof_vectors.py" --check
# The box of a photo or a video alone in its bubble (inbox #170 and #177): its size, its cut, the caption under it
# (docs/MEDIA-BOX.md).
python3 -I -W error "$ROOT/tools/media-box/build_media_box_vectors.py" --check
# The gallery of a chat (redesign v2, MED-29): its tabs, what it shows, its order and days, an item not here
# (docs/CHAT-GALLERY.md).
python3 -I -W error "$ROOT/tools/chat-gallery/build_chat_gallery_vectors.py" --check
# One text up to 4096 characters (task 50, MSG-44): the cut, the counter, the chunks to a person and the long edit
# (docs/LONG-TEXTS.md).
python3 -I -W error "$ROOT/tools/long-texts/build_long_text_vectors.py" --check
# The double-tap reaction (task 52, MSG-45): what it puts, what the setting offers, the toggle, the lines that take it
# and the parts of a message where a double tap reacts and a tap waits (docs/QUICK-REACTION.md).
python3 -I -W error "$ROOT/tools/quick-reaction/build_quick_reaction_vectors.py" --check
# A text's preview in its chat (task 57, NOT-06): the cut, the time, the words that take a row and one person's chat
# through pushes, texts, deletes and sweeps (docs/PUSH_PREVIEWS.md).
python3 -I -W error "$ROOT/tools/push-rows/build_push_rows_vectors.py" --check
# What an APK takes from Android that an older phone has not got (docs/BUILDING.md): the scan on its own cases.
python3 -I -W error "$ROOT/tools/old-android/scan_apk.py" --self-test
# What Khandaq costs a phone (docs/POWER.md section 4): the script's reading of its fixtures, its table and its runs.
python3 -I -W error "$ROOT/tools/power/phone_power.py" --self-test
# The search in a conversation (inbox #114, MSG-13): the folding of letters and the vectors (docs/CHAT-SEARCH.md).
python3 -I -W error "$ROOT/tools/chat-search/build_case_folding.py" --check
python3 -I -W error "$ROOT/tools/chat-search/build_chat_search_vectors.py" --check
python3 -I -W error "$ROOT/tools/chat-search/gen_case_folding_tables.py" --check
# The Online filter of the chat list and the order of the filters (docs/DESIGN-chatlist-online-filter.md).
python3 -I -W error "$ROOT/tools/chatlist-filter/build_filter_vectors.py" --check
# The line under a chat's name (task 54, MSG-48): the line breaks, what is no words, its ends, and a text with none
# (docs/CHATLIST-LINE.md).
python3 -I -W error "$ROOT/tools/chatlist-line/build_line_vectors.py" --check
# The line of a picture, a voice message and an album (inbox #256, MSG-49): the glyph of its kind, the caption the
# conversation shows with it, its words and what a screen reader hears (docs/CHATLIST-LINE.md section 5).
python3 -I -W error "$ROOT/tools/chatlist-line/build_caption_vectors.py" --check
# Who sees that I'm online (PRS-02): the packets, whose presence is approximate and the words for it
# (docs/DESIGN-online-badge.md).
python3 -I -W error "$ROOT/tools/presence/build_presence_vectors.py" --check
# A person's own bootstrap nodes (NET-08): the fields, the list, what a pass takes, the states, the save
# (docs/NETWORK.md rules 53 to 61).
python3 -I -W error "$ROOT/tools/own-nodes/build_own_nodes_vectors.py" --check
# The save without the nodes of the last run (rule 55): Android's native code on the same vectors. Without a C
# compiler it passes with a SKIPPED line on stderr.
bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_own_nodes_save_test.sh"
# The key of the Tox profile's save, derived once a session on Android (PWR-03, task 48): kept, compared and wiped as
# savedata_key.h says, and its save the file toxencryptsave writes. Without a C compiler, or without libsodium for the
# second test, it passes with a SKIPPED line on stderr.
bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_savedata_key_test.sh"
# A node back on its address with a new key (PWR-01, task 48): the phone's close list asks it no more often than
# before, and still asks an entry gone bad and a new key at an address it holds under another key, on a network in
# memory with the toxcore of deps.sh, which it fetches. Without a C compiler or libsodium, looked for before anything
# is fetched, or without git or the network, it does not run: a SKIPPED line on stderr, and the checks go on.
bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_dht_key_switch_test.sh"
# What Android's native code reads of toxcore in two calls, a size and a copy (task 48, docs/NETWORK.md rules 62 and
# 63): read again when toxcore's state changed between them, never written past its buffer, given up after 3 reads.
# Without a C compiler that builds with AddressSanitizer, or without python3, it passes with a SKIPPED line on stderr.
bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_tox_reads_test.sh"
# tox_kill and the calls of other threads on Android (task 48, docs/NETWORK.md rule 64): the instance freed only once
# no call that took it is under way, and kept when one still is after 2 s; each function that takes it returns its
# error value once tox_kill has run, without calling toxcore. Without a C compiler that runs threads and processes of
# its own, or without python3, it passes with a SKIPPED line on stderr.
bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_tox_use_test.sh"
# toxcore's clock on Android (NET-09, docs/NETWORK.md rule 65): CLOCK_BOOTTIME, which goes on while the device
# sleeps, and CLOCK_MONOTONIC on a kernel without it, on clocks of the test. Without a C compiler it passes with a
# SKIPPED line on stderr.
bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_boot_clock_test.sh"
# The count of the alive packets of each friend (NET-09, rule 69), and a link the friend dropped goes before the
# first pass after a pause (rule 70): the desktop's toxcore tests on the toxcore of deps.sh, which it fetches.
# Without a C compiler or libsodium, looked for before anything is fetched, or without git or the network, it does
# not run: a SKIPPED line on stderr, and the checks go on.
bash "$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_quiet_links_test.sh"
python3 -I "$ROOT/tools/appearance/patterns.py" --check
python3 -I "$ROOT/tools/appearance/script_runs_check.py"
python3 -I "$ROOT/scripts/check-appearance-literals.py"
python3 -I "$ROOT/scripts/check-appearance-literals.py" --self-test
# Emoji (task 27): what is never offered or drawn, what Hide emoji of living beings takes away, and the vectors
# every client tests against (docs/DESIGN-emoji.md).
python3 -I "$ROOT/tools/emoji/build_emoji_vectors.py" --check
# The tables each client embeds, generated from the same rules.
python3 -I "$ROOT/tools/emoji/gen_emoji_tables.py" --check

# The site in 32 languages (task 25): the generated pages are those of the English ones as they are now,
# with every translation present and whole.
python3 "$ROOT/scripts/build-site-languages.py" --check
python3 -W error "$ROOT/scripts/test_build_site_languages.py"
# The changelog (task 21): every release and change has its Russian text, and the generator's tests.
python3 "$ROOT/scripts/generate-changelog.py" --check
python3 -W error "$ROOT/scripts/test_generate_changelog.py"
# A walk on an emulator (scripts/android-walk-ui.py): the node it taps and its verdict, never PASS while a step is
# NOT COMPARED, on dumps written by hand.
python3 -W error "$ROOT/scripts/test_android_walk_ui.py"
# The apps in the languages of the site (task 25, docs/APP-LANGUAGES.md): a warning, one line a client, until the
# translations land, except the gate: a language a client offers must be whole there; the checker's own cases must pass.
python3 -I "$ROOT/tools/app-languages/check_app_languages.py" --warn --summary
python3 -I -W error "$ROOT/tools/app-languages/check_app_languages.py" --self-test
# Their translation memory: every language written from its TM still matches it, and the tool's own cases.
python3 -I "$ROOT/tools/app-languages/tm.py" check
python3 -I -W error "$ROOT/tools/app-languages/tm.py" --self-test
python3 -I "$ROOT/tools/app-languages/android_our_words_direction.py" --check
python3 -I -W error "$ROOT/tools/app-languages/android_our_words_direction.py" --self-test
# The language lists every client reads, written from offered.json, and the generator's own cases.
python3 -I "$ROOT/tools/app-languages/gen_language_lists.py" --check
python3 -I -W error "$ROOT/tools/app-languages/gen_language_lists.py" --self-test
# Every path the repository tracks checks out on Windows: no name Windows refuses, none that differs from another
# only by case; and the checker's own cases, each on a spoiled copy of the paths.
python3 -I "$ROOT/scripts/check-windows-paths.py"
python3 -I -W error "$ROOT/scripts/check-windows-paths.py" --self-test
# What VoiceOver hears between the parts of one text on iOS (accessibility B, APP-12, docs/SPOKEN.md): no place of the
# app joins them with a comma, a colon or a full stop written in the code; and the gate's own cases.
python3 -I "$ROOT/scripts/check-ios-spoken-joins.py"
python3 -I -W error "$ROOT/scripts/check-ios-spoken-joins.py" --self-test
# Every announcement of the iOS app (APP-13, docs/SPOKEN.md section 6): on the list, by its file, type and function,
# with what it does under a lock (docs/DESIGN-spaces.md 7.1); and the gate's own cases.
python3 -I "$ROOT/scripts/check-ios-announcements.py"
python3 -I -W error "$ROOT/scripts/check-ios-announcements.py" --self-test

for file in "$HERE"/system/site/*.js "$HERE"/system/*.mjs; do
  node --check "$file"
done
echo "design system scripts: ok"

# Builds the directions page and checks its sources, the redesign documents and the glyph script.
# design/redesign/ is the local working record (see .gitignore), so a clean checkout skips this.
if [ -x "$HERE/redesign/directions/check.sh" ]; then
  "$HERE/redesign/directions/check.sh"
else
  echo "directions page: not in this checkout, skipped"
fi

# Client files the redesign has rewritten so far. The rest of each client joins as its screens are
# redone; the interface strings are swept in stage 3 of the plan.
CLIENT_FILES=(
  design/DESIGN.md
  khandaq-android-trifa/android-refimpl-app/app/src/debug/AndroidManifest.xml
  khandaq-android-trifa/android-refimpl-app/app/src/debug/java/com/zoffcc/applications/trifa/AirCallStageHarnessActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/debug/java/com/zoffcc/applications/trifa/AirDemoWorld.java
  khandaq-android-trifa/android-refimpl-app/app/src/debug/java/com/zoffcc/applications/trifa/AirDemoWorldActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/debug/java/com/zoffcc/applications/trifa/AirDemoWorldInstaller.java
  khandaq-android-trifa/android-refimpl-app/app/src/debug/res/values-ru/air_demo_world.xml
  khandaq-android-trifa/android-refimpl-app/app/src/debug/res/values/air_demo_world.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/Aboutpage.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirAboutText.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirAbsence.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirAdapter.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirArrival.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBand.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBandRule.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBandView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBatteryQuestion.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBlockList.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBlockedActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBubbleDrawable.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBubbleFill.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBubbleLayout.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBubbleRow.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBubbleRun.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBubbleWidth.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirBubbles.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirByteSize.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirCallStage.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirCallStageController.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirCappedScrollView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirChatPanel.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirComposerNotice.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirContactMarks.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirConversationModel.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirDossier.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirEntryMetaLayout.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirEntryTextView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirErrorCode.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirErrorDetails.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirFileEntry.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirFileSendQuestion.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirFirstLaunchActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirFirstPhoto.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirForwardPicker.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirForwardSend.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirForwardTargets.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirFragment.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirGroupDossierActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirGroupMemberChoices.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirGroupModel.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirGroupPanel.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirGroupSettingsModel.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirIdReadyActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirIdRulerView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirInviteStore.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirKeyQr.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirLargeEmoji.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirLinkMarkView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirLinkQuestion.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirListView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirLiveOverride.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirLongTextActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirMemberContacts.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirMenuHighlight.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirMenuHighlightUi.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirMessageLinks.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirMessageMenu.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirMessagePopup.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirModel.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirNetworkActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirNewContactActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirNewContactModel.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirNewGroupActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirNoNetworkBand.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirPathView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirPinnedMessageBar.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirProfileCard.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirProfileCheck.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirQrFullScreen.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirQrView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirQuestion.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirReactionBar.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirReactionsLayout.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirRepository.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirRequestStore.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirResume.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirRollingLabel.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirScreenActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirScreenKit.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirSettingRow.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirSheet.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirSoundSetActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirStepKit.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirSystemLine.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirTabBar.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirTabPage.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirTabs.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirTextDirection.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirTextPreview.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirTextSettings.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirThemeCards.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirTileView.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirToast.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirTranscript.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirUi.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirUnreadMark.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirUpdateRequiredActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirUpdateWindow.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirUtf8Limit.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirVoiceHold.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AirYouScreen.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/CallAudioService.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/CallingWaitingActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/ChangePasswordActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/ChatPins.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/CheckPasswordActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/ConferenceMessageListHolder_text_incoming_not_read.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/ConferenceMessageListHolder_text_outgoing_read.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/GroupChatOverflow.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/GroupInfoActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/GroupInfoMembersAdapter.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/GroupMemberActions.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/GroupPeerInfoActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/HelperCall.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/HelperMsgNotification.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/KqCmap.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/KqContrast.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/KqFontCascade.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/KqType.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/MainHeaderBrandingHelper.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/MessageListHolder_file_incoming_state_pause_not_yet_accepted.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/MessageListHolder_file_outgoing_state_resume.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/MessagePins.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/PinActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/ProfileDetailsActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/SecureRandomString.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/SettingsActivity.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/SettingsTabFragment.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/ToxSaveSummary.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_button_ink_text.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_call_chip_ground.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_call_switch_glyph.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_call_tile_border.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_icon_button_tint.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_pill_text.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_pin_key_lock_text.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_segment_text.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_switch_thumb.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/color/air_switch_track.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_band_bg.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_band_fg_focus.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_badge.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_button.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_button_ink.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_call_decline.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_card.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_composer.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_composer_button.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_dot.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_field.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_grip.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_icon_button.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_input.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_pin_cell_lock.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_pin_delete.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_pin_delete_lock.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_pin_key.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_pin_key_lock.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_pinned_bar.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_plate.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_quote.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_reaction.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_reaction_own.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_row.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_screen_bar.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_segment.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_segment_option.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_service_plate.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_sheet.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_tab_count.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_tab_line.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_bg_tray.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_bg_answer.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_bg_switch.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_ic_end.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_ic_mic_off.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_ic_speaker.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_ic_switch_camera.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_link_chip.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_tile_border.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_call_tile_ground.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_fg_press_veil.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_file_bar.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/air_ripple_on_lock.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_alert.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_arrow_up.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_bell_off.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_bookmark.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_check.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_check_double.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_chevron_down.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_clock.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_copy.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_eye.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_file.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_mic.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_paperclip.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_phone.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_pin.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_plus.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_scan.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_search.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_settings.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_trash.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_user_plus.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_users.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_video.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/drawable/kq_ic_x.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/interpolator/kq_ease_out.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/interpolator/kq_ease_standard.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/activity_calling.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/activity_calling_waiting.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/activity_group_message_list.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/activity_message_list.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/activity_rekey_progress.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_command_id_row.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_dossier.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_empty.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_entry_text.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_message_row.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_pill.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_pinned_message_bar.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_pref_screen.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_request_card.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_row.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_screen.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_section_header.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/air_tray_item.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/chat_file_attachment_row.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/fragment_air.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/fragment_settings_tab.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/group_info_member_row.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/group_message_list_layout.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/message_group_list_ft_incoming.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/message_group_list_ft_incoming_compact.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/message_list_ft_incoming.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/message_list_ft_incoming_compact.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/message_list_ft_outgoing.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/message_list_ft_outgoing_compact.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/message_list_layout.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/layout/voiceplayerview_main_view.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/menu/menu_chat_header.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/menu/menu_group_chat_header.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/menu/menu_saved_item.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/air_type.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/kq_type.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air_band.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air_calls.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air_errors.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air_files.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air_security.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air_settings.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air_start.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_air_updates.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_s5_f1.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_s5_f3.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_s5_f4.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_s5_f5.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_s5_f7.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_s5_f8.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ar/strings_s5_links.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-night/kq_colors.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air_band.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air_calls.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air_errors.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air_files.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air_security.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air_settings.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air_start.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_air_updates.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_s5_f1.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_s5_f3.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_s5_f4.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_s5_f5.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_s5_f7.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_s5_f8.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-ru/strings_s5_links.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-w380dp/air_bools.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air_band.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air_calls.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air_errors.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air_files.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air_security.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air_settings.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air_start.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_air_updates.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_s5_f1.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_s5_f3.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_s5_f4.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_s5_f5.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_s5_f7.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_s5_f8.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values-zh-rCN/strings_s5_links.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/air_band_dimens.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/air_bools.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/air_dimens.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/air_file_styles.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/air_styles.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/air_type.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/ids_air.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/ids_air_files.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/ids_s5_f3.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/ids_s5_f5.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/kq_colors.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/kq_dimens.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/kq_type.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air_band.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air_calls.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air_errors.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air_files.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air_security.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air_settings.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air_start.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_air_updates.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_s5_f1.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_s5_f3.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_s5_f4.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_s5_f5.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_s5_f7.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_s5_f8.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/values/strings_s5_links.xml
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/xml/pref_general.xml
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirAboutTextTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirAutofillFormTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirBandRuleTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirBlockListTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirByteSizeTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirCallStageTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirCommandPasteTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirContactMarksTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirConversationModelTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirErrorCodeTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirForwardPickerTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirGroupMemberChoicesTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirGroupModelTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirGroupSettingsModelTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirHeaderRuleTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirInviteStoreTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirLinkQuestionTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirLiveOverrideTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirMessageMenuTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirMessageMenuWiringTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirMessageServiceLineTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirModelTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirNewContactModelTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirProfileCheckTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirRepositoryDataTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirRequestStoreTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirSheetKeyboardTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/AirUtf8LimitTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/CallEntryTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/ChatPinsTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/ChatRowMenuOrderTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/MessagePacketFormatTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/MessagePinsTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/MessageReplyHelperTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/SecureRandomStringTest.java
  khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/ToxSaveSummaryTest.java
  khandaq-desktop/img/air
  khandaq-desktop/res/air.qrc
  khandaq-desktop/src/appmanager.cpp
  khandaq-desktop/src/chatlog/chatline.cpp
  khandaq-desktop/src/chatlog/chatline.h
  khandaq-desktop/src/chatlog/chatlinecontentproxy.cpp
  khandaq-desktop/src/chatlog/chatlinecontentproxy.h
  khandaq-desktop/src/chatlog/chatmessage.cpp
  khandaq-desktop/src/chatlog/chatmessage.h
  khandaq-desktop/src/chatlog/chatwidget.cpp
  khandaq-desktop/src/chatlog/chatwidget.h
  khandaq-desktop/src/chatlog/content/airlabel.cpp
  khandaq-desktop/src/chatlog/content/airlabel.h
  khandaq-desktop/src/chatlog/content/filetransferwidget.cpp
  khandaq-desktop/src/chatlog/content/filetransferwidget.h
  khandaq-desktop/src/core/coreav.cpp
  khandaq-desktop/src/core/coreav.h
  khandaq-desktop/src/core/networkdiagnostics.cpp
  khandaq-desktop/src/core/networkdiagnostics.h
  khandaq-desktop/src/model/air
  khandaq-desktop/src/model/chathistory.cpp
  khandaq-desktop/src/model/chathistory.h
  khandaq-desktop/src/model/friendmessagedispatcher.cpp
  khandaq-desktop/src/model/friendmessagedispatcher.h
  khandaq-desktop/src/model/notes.cpp
  khandaq-desktop/src/model/notes.h
  khandaq-desktop/src/model/notificationgenerator.cpp
  khandaq-desktop/src/model/notificationgenerator.h
  khandaq-desktop/src/model/sessionchatlog.cpp
  khandaq-desktop/src/model/sessionchatlog.h
  khandaq-desktop/src/nexus.cpp
  khandaq-desktop/src/nexus.h
  khandaq-desktop/src/persistence/offlinemsgengine.cpp
  khandaq-desktop/src/persistence/offlinemsgengine.h
  khandaq-desktop/src/persistence/outbox.cpp
  khandaq-desktop/src/persistence/outbox.h
  khandaq-desktop/src/persistence/profile.cpp
  khandaq-desktop/src/persistence/profile.h
  khandaq-desktop/src/persistence/profilefile.cpp
  khandaq-desktop/src/persistence/profilefile.h
  khandaq-desktop/src/persistence/profilelocker.h
  khandaq-desktop/src/persistence/toxsave.cpp
  khandaq-desktop/src/persistence/toxsave.h
  khandaq-desktop/src/platform/mediaaccess.cpp
  khandaq-desktop/src/platform/mediaaccess.h
  khandaq-desktop/src/platform/mediaaccess_osx.mm
  khandaq-desktop/src/platform/systemappearance.cpp
  khandaq-desktop/src/platform/systemappearance.h
  khandaq-desktop/src/platform/systemappearance_osx.mm
  khandaq-desktop/src/platform/traynotify.cpp
  khandaq-desktop/src/platform/traynotify.h
  khandaq-desktop/src/video/netcamview.cpp
  khandaq-desktop/src/video/netcamview.h
  khandaq-desktop/src/video/videosurface.cpp
  khandaq-desktop/src/video/videosurface.h
  khandaq-desktop/src/widget/air
  khandaq-desktop/src/widget/air/airaccessible.cpp
  khandaq-desktop/src/widget/air/airaccessible.h
  khandaq-desktop/src/widget/air/airattachmentspanel.cpp
  khandaq-desktop/src/widget/air/airattachmentspanel.h
  khandaq-desktop/src/widget/air/airband.cpp
  khandaq-desktop/src/widget/air/airband.h
  khandaq-desktop/src/widget/air/aircallparts.cpp
  khandaq-desktop/src/widget/air/aircallparts.h
  khandaq-desktop/src/widget/air/airchatparts.cpp
  khandaq-desktop/src/widget/air/airchatparts.h
  khandaq-desktop/src/widget/air/airchatpicker.cpp
  khandaq-desktop/src/widget/air/airchatpicker.h
  khandaq-desktop/src/widget/air/aircolourspage.cpp
  khandaq-desktop/src/widget/air/aircolourspage.h
  khandaq-desktop/src/widget/air/aircomposer.cpp
  khandaq-desktop/src/widget/air/aircomposer.h
  khandaq-desktop/src/widget/air/aircontroller.cpp
  khandaq-desktop/src/widget/air/aircontroller.h
  khandaq-desktop/src/widget/air/airdossier.cpp
  khandaq-desktop/src/widget/air/airdossier.h
  khandaq-desktop/src/widget/air/aireditmenu.cpp
  khandaq-desktop/src/widget/air/aireditmenu.h
  khandaq-desktop/src/widget/air/airgroupdossier.cpp
  khandaq-desktop/src/widget/air/airgroupdossier.h
  khandaq-desktop/src/widget/air/airgroupsetup.cpp
  khandaq-desktop/src/widget/air/airgroupsetup.h
  khandaq-desktop/src/widget/air/airgroupviews.cpp
  khandaq-desktop/src/widget/air/airgroupviews.h
  khandaq-desktop/src/widget/air/airlinkcard.cpp
  khandaq-desktop/src/widget/air/airlinkcard.h
  khandaq-desktop/src/widget/air/airlistview.cpp
  khandaq-desktop/src/widget/air/airlistview.h
  khandaq-desktop/src/widget/air/airlocal.cpp
  khandaq-desktop/src/widget/air/airlocal.h
  khandaq-desktop/src/widget/air/airmediaparts.cpp
  khandaq-desktop/src/widget/air/airmediaparts.h
  khandaq-desktop/src/widget/air/airmessagepopup.cpp
  khandaq-desktop/src/widget/air/airmessagepopup.h
  khandaq-desktop/src/widget/air/airmutemenu.cpp
  khandaq-desktop/src/widget/air/airmutemenu.h
  khandaq-desktop/src/widget/air/airnetworkband.cpp
  khandaq-desktop/src/widget/air/airnetworkband.h
  khandaq-desktop/src/widget/air/airnewcontact.cpp
  khandaq-desktop/src/widget/air/airnewcontact.h
  khandaq-desktop/src/widget/air/airnewgroup.cpp
  khandaq-desktop/src/widget/air/airnewgroup.h
  khandaq-desktop/src/widget/air/airoverlay.cpp
  khandaq-desktop/src/widget/air/airoverlay.h
  khandaq-desktop/src/widget/air/airownname.cpp
  khandaq-desktop/src/widget/air/airownname.h
  khandaq-desktop/src/widget/air/airpanels.cpp
  khandaq-desktop/src/widget/air/airpanels.h
  khandaq-desktop/src/widget/air/airpinnedbar.cpp
  khandaq-desktop/src/widget/air/airpinnedbar.h
  khandaq-desktop/src/widget/air/airpushtotalk.cpp
  khandaq-desktop/src/widget/air/airpushtotalk.h
  khandaq-desktop/src/widget/air/airqrbutton.cpp
  khandaq-desktop/src/widget/air/airqrbutton.h
  khandaq-desktop/src/widget/air/airsettings.cpp
  khandaq-desktop/src/widget/air/airsettings.h
  khandaq-desktop/src/widget/air/airsettingspage.cpp
  khandaq-desktop/src/widget/air/airsettingspage.h
  khandaq-desktop/src/widget/air/airsource.cpp
  khandaq-desktop/src/widget/air/airsource.h
  khandaq-desktop/src/widget/air/airstartparts.cpp
  khandaq-desktop/src/widget/air/airstartparts.h
  khandaq-desktop/src/widget/air/airstrings.cpp
  khandaq-desktop/src/widget/air/airstrings.h
  khandaq-desktop/src/widget/air/airstyle.cpp
  khandaq-desktop/src/widget/air/airstyle.h
  khandaq-desktop/src/widget/air/airtextpreview.cpp
  khandaq-desktop/src/widget/air/airtextpreview.h
  khandaq-desktop/src/widget/air/airthemecards.cpp
  khandaq-desktop/src/widget/air/airthemecards.h
  khandaq-desktop/src/widget/air/airtokens.h
  khandaq-desktop/src/widget/air/airtray.cpp
  khandaq-desktop/src/widget/air/airtray.h
  khandaq-desktop/src/widget/air/airupdateband.cpp
  khandaq-desktop/src/widget/air/airupdateband.h
  khandaq-desktop/src/widget/air/airupdateflow.cpp
  khandaq-desktop/src/widget/air/airupdateflow.h
  khandaq-desktop/src/widget/air/airvoicerecorder.cpp
  khandaq-desktop/src/widget/air/airvoicerecorder.h
  khandaq-desktop/src/widget/air/airwalk.cpp
  khandaq-desktop/src/widget/air/airwalk.h
  khandaq-desktop/src/widget/air/airwidgets.cpp
  khandaq-desktop/src/widget/air/airwidgets.h
  khandaq-desktop/src/widget/air/airwraplabel.cpp
  khandaq-desktop/src/widget/air/airwraplabel.h
  khandaq-desktop/src/widget/air/airyou.cpp
  khandaq-desktop/src/widget/air/airyou.h
  khandaq-desktop/src/widget/chatformheader.cpp
  khandaq-desktop/src/widget/chatformheader.h
  khandaq-desktop/src/widget/form/addfriendform.cpp
  khandaq-desktop/src/widget/form/chatform.cpp
  khandaq-desktop/src/widget/form/chatform.h
  khandaq-desktop/src/widget/form/groupchatform.cpp
  khandaq-desktop/src/widget/form/groupchatform.h
  khandaq-desktop/src/widget/form/notesform.cpp
  khandaq-desktop/src/widget/form/notesform.h
  khandaq-desktop/src/widget/form/setpassworddialog.cpp
  khandaq-desktop/src/widget/loginscreen.cpp
  khandaq-desktop/src/widget/loginscreen.h
  khandaq-desktop/src/widget/tool/chatquotepreview.cpp
  khandaq-desktop/src/widget/tool/chatquotepreview.h
  khandaq-desktop/src/widget/tool/movablewidget.cpp
  khandaq-desktop/src/widget/tool/movablewidget.h
  khandaq-desktop/test/chatlog/chatlinecontentproxy_test.cpp
  khandaq-desktop/test/core/networkdiagnostics_test.cpp
  khandaq-desktop/test/model/aircallstage_test.cpp
  khandaq-desktop/test/model/airconversation_test.cpp
  khandaq-desktop/test/model/airgroup_test.cpp
  khandaq-desktop/test/model/airmedia_test.cpp
  khandaq-desktop/test/model/airmessagemarks_test.cpp
  khandaq-desktop/test/model/airpreferences_test.cpp
  khandaq-desktop/test/model/airmodel_test.cpp
  khandaq-desktop/test/model/airnetwork_test.cpp
  khandaq-desktop/test/model/airstart_test.cpp
  khandaq-desktop/test/model/airvoicedecoder_test.cpp
  khandaq-desktop/test/model/airyou_test.cpp
  khandaq-desktop/test/model/friendmessagedispatcher_test.cpp
  khandaq-desktop/test/model/notes_test.cpp
  khandaq-desktop/test/model/notificationgenerator_test.cpp
  khandaq-desktop/test/model/sessionchatlog_test.cpp
  khandaq-desktop/test/persistence/outbox_test.cpp
  khandaq-desktop/test/persistence/profilefile_test.cpp
  khandaq-desktop/test/persistence/profileremove_test.cpp
  khandaq-desktop/test/widget/airdossier_test.cpp
  khandaq-desktop/test/widget/airgroupviews_test.cpp
  khandaq-desktop/test/widget/airlistview_test.cpp
  khandaq-desktop/test/widget/airmediaparts_test.cpp
  khandaq-desktop/test/widget/airnewcontact_test.cpp
  khandaq-desktop/test/widget/airoverlay_test.cpp
  khandaq-desktop/test/widget/airtray_test.cpp
  khandaq-desktop/test/widget/airwidgets_test.cpp
  khandaq-desktop/test/widget/airyoupage_test.cpp
  khandaq-desktop/test/widget/chatquotepreview_test.cpp
  khandaq-desktop/test/widget/netcamview_test.cpp
  khandaq-desktop/themes/dark/palette.ini
  khandaq-desktop/themes/default/palette.ini
  khandaq-desktop/tools/gen-design-tokens.py
  khandaq-ios/Antidote/ActiveSessionCoordinator.swift
  khandaq-ios/Antidote/AddFriendController.swift
  khandaq-ios/Antidote/AirAbsence.swift
  khandaq-ios/Antidote/AirBubble.swift
  khandaq-ios/Antidote/AirBubbleEntry.swift
  khandaq-ios/Antidote/AirBubbleLight.swift
  khandaq-ios/Antidote/AirBubbleMotion.swift
  khandaq-ios/Antidote/AirBubbleViews.swift
  khandaq-ios/Antidote/AirCalls.swift
  khandaq-ios/Antidote/AirCallsHistory.swift
  khandaq-ios/Antidote/AirCallsPage.swift
  khandaq-ios/Antidote/ChatGallery.swift
  khandaq-ios/Antidote/AirConversationModel.swift
  khandaq-ios/Antidote/AirConversationViews.swift
  khandaq-ios/Antidote/AirFileEntry.swift
  khandaq-ios/Antidote/AirFirstLaunch.swift
  khandaq-ios/Antidote/AirGroupContacts.swift
  khandaq-ios/Antidote/AirGroupDossier.swift
  khandaq-ios/Antidote/AirGroupModel.swift
  khandaq-ios/Antidote/AirGroupViews.swift
  khandaq-ios/Antidote/AirListDataSource.swift
  khandaq-ios/Antidote/AirListModel.swift
  khandaq-ios/Antidote/AirLocalStores.swift
  khandaq-ios/Antidote/AirMentionPicker.swift
  khandaq-ios/Antidote/AirNetworkScreen.swift
  khandaq-ios/Antidote/AirNewContactModel.swift
  khandaq-ios/Antidote/AirNewContactScreen.swift
  khandaq-ios/Antidote/AirNewGroup.swift
  khandaq-ios/Antidote/AirOwnNodesScreen.swift
  khandaq-ios/Antidote/AirRowCell.swift
  khandaq-ios/Antidote/AirScreenKit.swift
  khandaq-ios/Antidote/AirSettingsScreens.swift
  khandaq-ios/Antidote/AirSignIn.swift
  khandaq-ios/Antidote/AirSoundSettings.swift
  khandaq-ios/Antidote/AirSystemLine.swift
  khandaq-ios/Antidote/AirSystemLineCell.swift
  khandaq-ios/Antidote/AirTranscriptCell.swift
  khandaq-ios/Antidote/AirTypeSettings.swift
  khandaq-ios/Antidote/AirUpdateWindow.swift
  khandaq-ios/Antidote/AirViews.swift
  khandaq-ios/Antidote/AppCoordinator.swift
  khandaq-ios/Antidote/CallActiveController.swift
  khandaq-ios/Antidote/CallBaseController.swift
  khandaq-ios/Antidote/CallButton.swift
  khandaq-ios/Antidote/CallIncomingController.swift
  khandaq-ios/Antidote/ChangePasswordController.swift
  khandaq-ios/Antidote/ChangePinTimeoutController.swift
  khandaq-ios/Antidote/ChatGenericFileCell.swift
  khandaq-ios/Antidote/ChatGenericFileCellModel.swift
  khandaq-ios/Antidote/ChatGroupController+Air.swift
  khandaq-ios/Antidote/ChatIncomingCallCell.swift
  khandaq-ios/Antidote/ChatIncomingFileCell.swift
  khandaq-ios/Antidote/ChatListContent.swift
  khandaq-ios/Antidote/ChatListController.swift
  khandaq-ios/Antidote/ChatMovableDateCellModel.swift
  khandaq-ios/Antidote/ChatOutgoingCallCell.swift
  khandaq-ios/Antidote/ChatOutgoingFileCell.swift
  khandaq-ios/Antidote/ChatPrivateTitleView.swift
  khandaq-ios/Antidote/ChatVoiceMessageView.swift
  khandaq-ios/Antidote/ChatsTabCoordinator.swift
  khandaq-ios/Antidote/DesignTokens.swift
  khandaq-ios/Antidote/EmojiPanel.swift
  khandaq-ios/Antidote/EmojiSetTables.swift
  khandaq-ios/Antidote/EnterPinController.swift
  khandaq-ios/Antidote/ErrorHandling.swift
  khandaq-ios/Antidote/FriendSelectController.swift
  khandaq-ios/Antidote/FriendsTabCoordinator.swift
  khandaq-ios/Antidote/GroupInfoController.swift
  khandaq-ios/Antidote/GroupPeerActionsPresenter.swift
  khandaq-ios/Antidote/GroupPeerPrivateController.swift
  khandaq-ios/Antidote/KQTypeScale.swift
  khandaq-ios/Antidote/KhandaqBackButton.swift
  khandaq-ios/Antidote/LoginCoordinator.swift
  khandaq-ios/Antidote/MediaGalleryCells.swift
  khandaq-ios/Antidote/MediaGalleryViewController.swift
  khandaq-ios/Antidote/MediaSendPreviewController.swift
  khandaq-ios/Antidote/NotificationCoordinator.swift
  khandaq-ios/Antidote/NotificationObject.swift
  khandaq-ios/Antidote/NotificationWindow.swift
  khandaq-ios/Antidote/OCTManagerMock.swift
  khandaq-ios/Antidote/OCTSubmanagerCallsMock.swift
  khandaq-ios/Antidote/OCTSubmanagerChatsMock.swift
  khandaq-ios/Antidote/OCTSubmanagerFilesMock.swift
  khandaq-ios/Antidote/OCTSubmanagerFriendsMock.swift
  khandaq-ios/Antidote/OCTSubmanagerGroupsMock.swift
  khandaq-ios/Antidote/OCTSubmanagerObjectsMock.swift
  khandaq-ios/Antidote/OCTSubmanagerUserMock.swift
  khandaq-ios/Antidote/OpenedFile.swift
  khandaq-ios/Antidote/OwnNodes.swift
  khandaq-ios/Antidote/PinInputView.swift
  khandaq-ios/Antidote/ProfileAccess.swift
  khandaq-ios/Antidote/ProfileDetailsController.swift
  khandaq-ios/Antidote/ProfileMainController.swift
  khandaq-ios/Antidote/ProfileManager.swift
  khandaq-ios/Antidote/ProfileTabCoordinator.swift
  khandaq-ios/Antidote/ReconnectBackoffCoordinator.swift
  khandaq-ios/Antidote/SessionAutoLogin.swift
  khandaq-ios/Antidote/SettingsAboutController.swift
  khandaq-ios/Antidote/SettingsAdvancedController.swift
  khandaq-ios/Antidote/SettingsMainController.swift
  khandaq-ios/Antidote/SettingsTabCoordinator.swift
  khandaq-ios/Antidote/ShareInboxStorage.swift
  khandaq-ios/Antidote/ThemeAppearance.swift
  khandaq-ios/Antidote/ThemeChrome.swift
  khandaq-ios/Antidote/ToxFactory.swift
  khandaq-ios/Antidote/UIAlertControllerExtension.swift
  khandaq-ios/Antidote/UserDefaultsManager.swift
  khandaq-ios/Antidote/VoiceRecordingWave.swift
  khandaq-ios/Antidote/ar.lproj/Localizable.strings
  khandaq-ios/Antidote/ar.lproj/Localizable.stringsdict
  khandaq-ios/Antidote/dark-theme.yaml
  khandaq-ios/Antidote/default-theme.yaml
  khandaq-ios/Antidote/en.lproj/Localizable.strings
  khandaq-ios/Antidote/en.lproj/Localizable.stringsdict
  khandaq-ios/Antidote/ru.lproj/Localizable.strings
  khandaq-ios/Antidote/ru.lproj/Localizable.stringsdict
  khandaq-ios/Antidote/zh.lproj/Localizable.strings
  khandaq-ios/AntidoteTests/AirCallTests.swift
  khandaq-ios/AntidoteTests/AirCallsHistoryTests.swift
  khandaq-ios/AntidoteTests/AirCallsPageTests.swift
  khandaq-ios/AntidoteTests/ChatGalleryVectorTests.swift
  khandaq-ios/AntidoteTests/AirConversationModelTests.swift
  khandaq-ios/AntidoteTests/AirEntryTextCellSnapshotTest.swift
  khandaq-ios/AntidoteTests/AirErrorTests.swift
  khandaq-ios/AntidoteTests/AirFileEntryTests.swift
  khandaq-ios/AntidoteTests/AirGroupModelTests.swift
  khandaq-ios/AntidoteTests/AirListModelTests.swift
  khandaq-ios/AntidoteTests/AirLocalStoreTests.swift
  khandaq-ios/AntidoteTests/AirNetworkSnapshotTest.swift
  khandaq-ios/AntidoteTests/AirNetworkTests.swift
  khandaq-ios/AntidoteTests/AirNewContactModelTests.swift
  khandaq-ios/AntidoteTests/AirPacketTests.swift
  khandaq-ios/AntidoteTests/AirProfileAccessTests.swift
  khandaq-ios/AntidoteTests/AirRequestTests.swift
  khandaq-ios/AntidoteTests/AirSettingsTests.swift
  khandaq-ios/AntidoteTests/AirYouTests.swift
  khandaq-ios/AntidoteTests/CallScreenSnapshotTest.swift
  khandaq-ios/AntidoteTests/CellSnapshotTest.swift
  khandaq-ios/AntidoteTests/ChatFileCellReactionsLayoutTest.swift
  khandaq-ios/AntidoteTests/ChatIncomingCallCellSnapshotTest.swift
  khandaq-ios/AntidoteTests/ChatIncomingFileCellSnapshotTest.swift
  khandaq-ios/AntidoteTests/ChatOutgoingCallCellSnapshotTest.swift
  khandaq-ios/AntidoteTests/ChatOutgoingFileCellSnapshotTest.swift
  khandaq-ios/AntidoteTests/EmojiPanelSnapshotTest.swift
  khandaq-ios/AntidoteTests/EmojiPanelTests.swift
  khandaq-ios/AntidoteTests/FriendSelectControllerTests.swift
  khandaq-ios/AntidoteTests/LocalizationTest.swift
  khandaq-ios/AntidoteTests/MediaScreensSnapshotTest.swift
  khandaq-ios/AntidoteTests/OpenedFileTests.swift
  khandaq-ios/AntidoteTests/OwnNodesTests.swift
  khandaq-ios/AntidoteTests/OwnNodesVectorsTests.swift
  khandaq-ios/AntidoteTests/SettingsScreensSnapshotTest.swift
  khandaq-ios/AntidoteTests/VoiceRecordingLevelsTests.swift
  khandaq-ios/AntidoteTests/YouScreenSnapshotTest.swift
  khandaq-ios/ScreenshotsUITests/GroupSmokeUITests.swift
  khandaq-ios/ScreenshotsUITests/ScreenshotsUITests.swift
  khandaq-ios/ScreenshotsUITests/SwipeAndLanguageUITests.swift
  khandaq-ios/shareextension/ShareViewController.swift
  scripts/check-appearance-literals.py
  tools/appearance
  docs/APP-LANGUAGES.md
  tools/app-languages/check_app_languages.py
  tools/app-languages/digits.json
  tools/app-languages/exceptions.json
  tools/app-languages/gen_language_lists.py
  tools/app-languages/glossary.json
  tools/app-languages/offered.json
  tools/app-languages/open_faults.json
  tools/app-languages/tm.py
  khandaq-ios/Antidote/AppLanguageList.swift
  khandaq-android-trifa/android-refimpl-app/app/languages.gradle
  khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/AppLanguageList.java
  khandaq-android-trifa/android-refimpl-app/app/src/main/res/xml/locales_config.xml
  khandaq-desktop/src/model/air/airlanguagelist.h
  khandaq-desktop/translations/languages.cmake
)

# The list goes through a file: on Windows hundreds of paths exceed the 32 767 characters of a command line.
GLYPH_LIST=$(mktemp)
trap 'rm -f "$GLYPH_LIST"' EXIT
# Paths stay relative to the root (the script runs there): a Windows Python cannot read MSYS paths from a file.
printf '%s\n' "${CLIENT_FILES[@]}" > "$GLYPH_LIST"
(cd "$ROOT" && python3 "$ROOT/scripts/check-forbidden-glyphs.py" "$HERE/system" "@$GLYPH_LIST")
