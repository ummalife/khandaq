#   Copyright © 2019 by The qTox Project Contributors
#
#   This file is part of qTox, a Qt-based graphical interface for Tox.
#   qTox is libre software: you can redistribute it and/or modify
#   it under the terms of the GNU General Public License as published by
#   the Free Software Foundation, either version 3 of the License, or
#   (at your option) any later version.
#
#   qTox is distributed in the hope that it will be useful,
#   but WITHOUT ANY WARRANTY; without even the implied warranty of
#   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
#   GNU General Public License for more details.
#
#   You should have received a copy of the GNU General Public License
#   along with qTox.  If not, see <http://www.gnu.org/licenses/>

################################################################################
#
# :: Testing
#
################################################################################

enable_testing()

function(auto_test subsystem module extra_res extra_libs)
  # KHANDAQ (27.12.2026): every test is built with the guard that keeps it from the password store of
  # the computer it runs on (CredentialStoreGuard).
  # KHANDAQ (28.12.2026): and with the one that stops it at a file or colour dialog of the system, which
  # writes into the settings of the computer when it closes (test/common/systemdialogguard.cpp).
  add_executable(test_${module}
    test/${subsystem}/${module}_test.cpp test/common/systemstoreguard.cpp
    test/common/systemdialogguard.cpp ${extra_res})
  target_link_libraries(test_${module}
    ${PROJECT_NAME}_static
    ${CHECK_LIBRARIES}
    Qt5::Test
    ${extra_libs})
  add_test(
    NAME test_${module}
    COMMAND ${TEST_CROSSCOMPILING_EMULATOR} test_${module})
endfunction()

add_subdirectory(test/mock)
add_subdirectory(test/dbutility)

auto_test(core core "${${PROJECT_NAME}_RESOURCES}" "mock_library")
auto_test(core coregroupleave "${${PROJECT_NAME}_RESOURCES}" "mock_library")
auto_test(core coregroupfile "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (GRP-24): the packets that start a file of ours, byte for byte against the vectors.
target_compile_definitions(test_coregroupfile PRIVATE
  KHANDAQ_LARGE_FILE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/large-files/large_file_vectors.json")
# KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 43): every packet of a group's photo, dropped on both paths.
auto_test(core coregroupphoto "${${PROJECT_NAME}_RESOURCES}" "mock_library")
target_compile_definitions(test_coregroupphoto PRIVATE
  KHANDAQ_GROUP_PHOTO_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/group_photo_vectors.json")
auto_test(core coregroupjoin "${${PROJECT_NAME}_RESOURCES}" "mock_library")
auto_test(core coregroupselfname "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (parity GRP-05): the settings the founder changes, on toxcore.
auto_test(core coregroupsettings "${${PROJECT_NAME}_RESOURCES}" "mock_library")
auto_test(core coregrouptext "${${PROJECT_NAME}_RESOURCES}" "mock_library")
auto_test(core coregrouptitle "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (names, 30.11.2026): raw name bytes through the Tox callbacks into the models.
auto_test(core namesbypass "${${PROJECT_NAME}_RESOURCES};test/model/fixtures/namevectors.qrc" "mock_library")
# KHANDAQ (28.11.2026): a running core and the network the system tells of.
auto_test(core corenetwork "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (power, 01.12.2026): toxav iterates only while there is a call.
auto_test(core avloop "" "")
auto_test(core coreavcalls "${${PROJECT_NAME}_RESOURCES}" "mock_library")
auto_test(core callvideosetup "" "")
# KHANDAQ (calls audio, 30.11.2026): how a call takes the frames of its microphone.
auto_test(core toxcallaudio "" "")
# KHANDAQ (calls video, 30.11.2026): the size of the camera in a call.
auto_test(video callvideomode "" "")
# KHANDAQ (29.12.2026): the planes of a frame a call hands to toxav, with nothing between their rows.
auto_test(video videoframe "" "")
# KHANDAQ (task 55): the ladder of a call's picture, with the vectors of the phones.
auto_test(video callvideoladder "" "")
auto_test(core chatid "" "")
auto_test(core toxid "" "")
auto_test(core toxstring "" "")
auto_test(core msgv3 "" "")
auto_test(core ngchistsig "" "")
auto_test(core networkdiagnostics "" "")
auto_test(core bootstraphosts "" "")
auto_test(core bootstrapplanner "" "")
auto_test(core restrictednetworkmode "" "")
auto_test(core toxlogger "" "")
auto_test(core fileprogress "" "")
# KHANDAQ (parity 28.11.2026, calls #240): the echo canceller of calls on synthetic speech.
auto_test(audio echocanceller "" "")
# KHANDAQ (calls audio, 30.11.2026): the OpenAL backend of calls on a loopback device of OpenAL Soft.
auto_test(audio openal "" "")
# KHANDAQ (calls audio, 30.11.2026): the playout buffer of calls, before OpenAL.
auto_test(audio playoutbuffer "" "")
# KHANDAQ (calls audio, 30.11.2026): the gate of the microphone threshold: hangover, lookback.
auto_test(audio voicegate "" "")
auto_test(chatlog textformatter "" "")
# KHANDAQ (MSG-17): where a web address in the words ends, against the cases every client reads (docs/LINKS.md 16).
target_compile_definitions(test_textformatter PRIVATE
  KHANDAQ_URL_END_VECTORS="${CMAKE_SOURCE_DIR}/../tools/links/url_end_vectors.json")
auto_test(net bsu "${${PROJECT_NAME}_RESOURCES}" "") # needs nodes list
# KHANDAQ (0.2.66): the update, with a manifest signed by a throwaway test key.
auto_test(net sshsig "test/net/update/fixtures.qrc" "")
# KHANDAQ (task 15): and the signatures every client checks (tools/updates/sshsig_vectors.json).
target_compile_definitions(test_sshsig PRIVATE
  KHANDAQ_SSHSIG_VECTORS="${CMAKE_SOURCE_DIR}/../tools/updates/sshsig_vectors.json")
auto_test(net updatemanifest "test/net/update/fixtures.qrc" "")
auto_test(net updateplatform "" "")
auto_test(net updatecheck "test/net/update/fixtures.qrc" "")
# KHANDAQ (13.12.2026, UPDATES.md 9.1): Update swaps a macOS bundle or a Linux folder, the person's own or as root, on
# copies the test makes.
auto_test(net updateswap "" "")
# KHANDAQ (task 15): the update rules against the cases every client reads, where the repository
# keeps them (docs/UPDATES.md section 14).
set(KHANDAQ_UPDATE_VECTORS "${CMAKE_SOURCE_DIR}/../tools/updates/update_vectors.json")
auto_test(net updatepolicy "" "")
target_compile_definitions(test_updatepolicy PRIVATE KHANDAQ_UPDATE_VECTORS="${KHANDAQ_UPDATE_VECTORS}")
# KHANDAQ (NOT-03, docs/WAKE.md): waking a contact's phone, against the vectors every client reads
# (tools/wake/wake_vectors.json); the request and the TLS of a wake (a relay of the test on this computer); the
# wakes of a profile.
set(KHANDAQ_WAKE_VECTORS "${CMAKE_SOURCE_DIR}/../tools/wake/wake_vectors.json")
auto_test(model airwake "" "")
target_compile_definitions(test_airwake PRIVATE KHANDAQ_WAKE_VECTORS="${KHANDAQ_WAKE_VECTORS}"
  KHANDAQ_REPOSITORY="${CMAKE_SOURCE_DIR}/..")
auto_test(net wakerelay "" "")
target_compile_definitions(test_wakerelay PRIVATE KHANDAQ_WAKE_VECTORS="${KHANDAQ_WAKE_VECTORS}"
  KHANDAQ_WAKE_TLS_SERVER="${CMAKE_SOURCE_DIR}/test/net/wake_tls_server.py")
auto_test(net wakeservice "" "")
# KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): what a wake says of its event, sealed for the phone, against the
# contract's cases.
auto_test(model airpushpreview "" "")
auto_test(chatlog chatlinestorage "" "")
# KHANDAQ (wave 1, 30.11.2026): the messages chosen in a conversation.
auto_test(chatlog chatselection "" "")
# KHANDAQ (30.11.2026, inbox #72, K-01 rule f): the order a transcript shows its entries in.
auto_test(chatlog displayorder "" "")
# KHANDAQ (01.12.2026, #102): the bubbles of a conversation; the Plex faces and the themes.
auto_test(chatlog airbubble "${${PROJECT_NAME}_RESOURCES}" "")
# KHANDAQ (30.11.2026): the albums a transcript draws as one entry.
auto_test(chatlog chatalbums "" "")
auto_test(chatlog chatlinecontentproxy "" "")
auto_test(chatlog airentrynotes "res/air.qrc" "") # the Plex faces
# KHANDAQ (task 16): the font cascade by script and the line of a label, against the vectors every client reads,
# where the repository keeps them (design/DESIGN.md "Appearance").
auto_test(chatlog airfontcascade "res/air.qrc" "")
target_compile_definitions(test_airfontcascade PRIVATE
  KHANDAQ_SCRIPT_RUNS="${CMAKE_SOURCE_DIR}/../tools/appearance/script_runs.json"
  KHANDAQ_DESIGN_TOKENS="${CMAKE_SOURCE_DIR}/../design/system/tokens.json")
# KHANDAQ (owner, 28.11.2026): the compact transcript; the Plex faces, the themes, and the files of
# a core that never goes online for a file entry. KHANDAQ (parity 28.11.2026): and the videos whose
# first pictures the entries show.
auto_test(chatlog airentrylayout "${${PROJECT_NAME}_RESOURCES};test/model/fixtures/videos.qrc"
          "mock_library")
auto_test(chatlog airlocationcard "${${PROJECT_NAME}_RESOURCES}" "") # the Plex faces and the themes
# KHANDAQ (0.2.91): a file entry reads its file off the window's thread, once it is drawn; the files
# of a core that never goes online.
auto_test(chatlog filetransferwidget "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (task 26): video messages, the circles, on the desktop's own path: the tile, the player, the
# transcript's autoplay, a reply and the chat list, with a test circle of generated colours and a tone.
auto_test(chatlog videomessage "${${PROJECT_NAME}_RESOURCES};test/model/fixtures/videos.qrc"
          "mock_library")
# KHANDAQ (task 29, docs/PLAY-NEXT.md): voice notes and circles one after another in a transcript: the
# next one below starts by itself, and what takes the person away ends the chain.
auto_test(chatlog playnext "${${PROJECT_NAME}_RESOURCES};test/model/fixtures/videos.qrc" "mock_library")
# KHANDAQ (beta ideas 2026-11-20): where "Unread messages" stands as a conversation opens.
auto_test(chatlog unreadmark "" "")
auto_test(persistence paths "" "")
# KHANDAQ (13.12.2026): the sources of the app, read for a call that turns the test mode of QStandardPaths on.
target_compile_definitions(test_paths PRIVATE KHANDAQ_SOURCE="${CMAKE_SOURCE_DIR}")
auto_test(persistence dbschema "" "dbutility_library")
auto_test(persistence/dbupgrade dbTo11 "" "dbutility_library")
auto_test(persistence offlinemsgengine "" "")
auto_test(persistence outbox "" "")
auto_test(persistence history "" "")
# KHANDAQ (16.12.2026): and where the widget deletes a group (GROUP-SETTINGS.md section 8, rule 5).
target_compile_definitions(test_history PRIVATE KHANDAQ_REPOSITORY="${CMAKE_SOURCE_DIR}/..")
auto_test(persistence profilefile "" "")
auto_test(persistence profileremove "" "")
# KHANDAQ (task 16, stage 3, part 3): the folder of a profile's photos, its owner file, its backup mark and the sweep.
auto_test(persistence wallpaperphotos "" "")
target_compile_definitions(test_wallpaperphotos PRIVATE
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json")
# KHANDAQ (task 18, X3): a profile's password removed or changed while it is open keeps its settings and avatars.
auto_test(persistence profilepassword "" "")
# KHANDAQ (task 18 S2): a profile closes with its core's loop ended before what the loop reads and calls goes.
auto_test(persistence profileteardown "" "")
# KHANDAQ (task 18, D1): the lock vault against the cases every client reads (docs/DESIGN-spaces.md
# section 15).
set(KHANDAQ_SPACES_VECTORS "${CMAKE_SOURCE_DIR}/../tools/spaces/spaces_vectors.json")
auto_test(persistence lockvault "" "")
target_compile_definitions(test_lockvault PRIVATE KHANDAQ_SPACES_VECTORS="${KHANDAQ_SPACES_VECTORS}")
# KHANDAQ (PRF-02): the backup of a profile against tools/profile-backup/profile_backup_vectors.json.
set(KHANDAQ_BACKUP_VECTORS "${CMAKE_SOURCE_DIR}/../tools/profile-backup/profile_backup_vectors.json")
auto_test(persistence profilebackup "" "")
target_compile_definitions(test_profilebackup PRIVATE KHANDAQ_BACKUP_VECTORS="${KHANDAQ_BACKUP_VECTORS}")
auto_test(persistence profilebackuprestore "" "")
# And the backups the other clients' own writers made (tools/profile-backup/made_by_clients.json).
set(KHANDAQ_MADE_BY_CLIENTS "${CMAKE_SOURCE_DIR}/../tools/profile-backup/made_by_clients.json")
# KHANDAQ (task 32): the marks of Khandaq Community a restore leaves (tools/community-hint, docs/COMMUNITY-HINT.md).
set(KHANDAQ_COMMUNITY_HINT_VECTORS "${CMAKE_SOURCE_DIR}/../tools/community-hint/community_hint_vectors.json")
target_compile_definitions(test_profilebackuprestore PRIVATE KHANDAQ_BACKUP_VECTORS="${KHANDAQ_BACKUP_VECTORS}"
                           KHANDAQ_MADE_BY_CLIENTS="${KHANDAQ_MADE_BY_CLIENTS}"
                           KHANDAQ_COMMUNITY_HINT_VECTORS="${KHANDAQ_COMMUNITY_HINT_VECTORS}")
auto_test(persistence profilebackupexport "" "")
target_compile_definitions(test_profilebackupexport PRIVATE KHANDAQ_BACKUP_VECTORS="${KHANDAQ_BACKUP_VECTORS}")
# KHANDAQ (task 18, D2): the wrong tries and the running clock of the lock against the same vectors.
auto_test(persistence locktries "" "")
target_compile_definitions(test_locktries PRIVATE KHANDAQ_SPACES_VECTORS="${KHANDAQ_SPACES_VECTORS}")
# KHANDAQ (task 18, D3): setting, changing and taking off the lock.
auto_test(persistence locksetup "" "")
# KHANDAQ (task 18, D10): Erase everything, in its two steps.
auto_test(persistence lockerase "" "")
# KHANDAQ (task 18, D6): level 2, a profile's password under the lock, and the order of its moves.
auto_test(persistence locklevel "" "")
# KHANDAQ (task 18, D7): the second space's profile in a folder of its own, never listed, current, stored or logged.
auto_test(persistence spaces "" "")
# KHANDAQ (27.12.2026): the tests never reach the password store of the computer they run on, and no file of
# the app turns its guard on.
auto_test(persistence credentialstore "" "")
target_compile_definitions(test_credentialstore PRIVATE KHANDAQ_SOURCE="${CMAKE_SOURCE_DIR}")
# KHANDAQ (task 18, D9): the second space's files, encrypted in chunks, kept, brought back, never left in plain.
auto_test(persistence spacefiles "" "")
# KHANDAQ (inbox #30): "Open the window on a new message" starts off, a choice made in Settings is kept.
auto_test(persistence settings "" "")
# KHANDAQ (task 16, stage 2b, part 3): a person's colours in force against the vectors "custom".
target_compile_definitions(test_settings PRIVATE
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json")
if(NOT "${SMILEYS}" STREQUAL "DISABLED")
  auto_test(persistence smileypack "${SMILEY_RESOURCES}" "") # needs emojione
  target_compile_definitions(test_smileypack PRIVATE
    KHANDAQ_EMOJI_VECTORS="${CMAKE_SOURCE_DIR}/../tools/emoji/emoji_vectors.json")
endif()
# KHANDAQ (task 27): the emoji rules, against the vectors every client reads, where the repository keeps them
# (docs/DESIGN-emoji.md).
auto_test(persistence emojirules "" "")
target_compile_definitions(test_emojirules PRIVATE
  KHANDAQ_EMOJI_VECTORS="${CMAKE_SOURCE_DIR}/../tools/emoji/emoji_vectors.json")
if(NOT "${SMILEYS}" STREQUAL "DISABLED")
  # The picker of the field and the menu of a message, against the vectors, with their pictures.
  auto_test(widget emojipicker "${SMILEY_RESOURCES};res/air.qrc" "")
  target_compile_definitions(test_emojipicker PRIVATE
    KHANDAQ_EMOJI_VECTORS="${CMAKE_SOURCE_DIR}/../tools/emoji/emoji_vectors.json")
endif()
# KHANDAQ (01.12.2026, inbox #104): "Unread messages" as the window of a chat is back on the screen, against the
# cases every client reads, where the repository keeps them (design/DESIGN.md).
set(KHANDAQ_ABSENCE_VECTORS "${CMAKE_SOURCE_DIR}/../tools/absence/absence_vectors.json")
auto_test(model airabsence "" "")
target_compile_definitions(test_airabsence PRIVATE KHANDAQ_ABSENCE_VECTORS="${KHANDAQ_ABSENCE_VECTORS}")
# KHANDAQ (task 18, D6): the four levels of notifications against the vectors of the lock (DESIGN-spaces.md 9.2).
auto_test(model airnotifylevel "" "")
target_compile_definitions(test_airnotifylevel PRIVATE KHANDAQ_SPACES_VECTORS="${KHANDAQ_SPACES_VECTORS}")
# KHANDAQ (task 19 B, 03.12.2026): the marks of the chat list, against the vectors the clients share.
set(KHANDAQ_BADGE_VECTORS "${CMAKE_SOURCE_DIR}/../tools/chatlist-badges/badge_vectors.json")
auto_test(model chatbadges "" "")
target_compile_definitions(test_chatbadges PRIVATE KHANDAQ_BADGE_VECTORS="${KHANDAQ_BADGE_VECTORS}")
# KHANDAQ (30.11.2026): media albums, on the vectors of media_album_vectors.py.
auto_test(model airalbum "" "")
auto_test(model aircallstage "" "")
# KHANDAQ (CALL-04, 13.12.2026): when the small window of a call shows, its size and its place.
auto_test(model aircallontop "" "")
auto_test(model aircommunity "" "")
# KHANDAQ (task 32): the card and the section of Khandaq Community, the QA hook (tools/community-hint).
target_compile_definitions(test_aircommunity PRIVATE KHANDAQ_COMMUNITY_HINT_VECTORS="${KHANDAQ_COMMUNITY_HINT_VECTORS}")
auto_test(model aircontactid "" "")
auto_test(model airconversation "" "")
# KHANDAQ (0.2.91): the files of the user off the thread of the window, in the order it asks.
auto_test(model airfilesteps "" "")
# KHANDAQ (01.12.2026, inbox #105): how many are in a group too, against the cases every client reads, where the
# repository keeps them (docs/MEMBERS.md).
set(KHANDAQ_MEMBER_VECTORS "${CMAKE_SOURCE_DIR}/../tools/members/member_vectors.json")
auto_test(model airgroup "" "")
target_compile_definitions(test_airgroup PRIVATE KHANDAQ_MEMBER_VECTORS="${KHANDAQ_MEMBER_VECTORS}"
  KHANDAQ_GROUP_SETTINGS_V2_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/group_settings_v2_vectors.json")
auto_test(model airgroupcontact "" "")
# KHANDAQ (GRP-09): the rule of the exchange read where the widget asks it.
target_compile_definitions(test_airgroupcontact PRIVATE KHANDAQ_REPOSITORY="${CMAKE_SOURCE_DIR}/..")
auto_test(model airgroupfilequeue "" "")
auto_test(model airgroupfilerepair "" "")
auto_test(model airgroupfilestop "" "")
auto_test(model airgroupleave "" "")
# KHANDAQ (GRP-19): and the `leave` cases of version 2 of docs/GROUP-SETTINGS.md.
target_compile_definitions(test_airgroupleave PRIVATE
  KHANDAQ_GROUP_SETTINGS_V2_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/group_settings_v2_vectors.json")
auto_test(model airgroupselfname "" "")
# KHANDAQ (parity GRP-05): the settings of a group against the vectors of docs/GROUP-SETTINGS.md.
auto_test(model airgroupsettings "" "")
target_compile_definitions(test_airgroupsettings PRIVATE
  KHANDAQ_GROUP_SETTINGS_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/group_settings_vectors.json")
# KHANDAQ (GRP-10): an invitation to a group with a password, and what the settings say of the
# password and the limit, against version 2 of the vectors.
auto_test(model airgroupinvitation "" "")
target_compile_definitions(test_airgroupinvitation PRIVATE
  KHANDAQ_GROUP_SETTINGS_V2_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/group_settings_v2_vectors.json")
auto_test(model airhistorysync "" "")
# KHANDAQ (parity CNT-03): the codes of a picture against tools/links/qr_vectors.json.
auto_test(model airqr "" "")
target_compile_definitions(test_airqr PRIVATE
  KHANDAQ_QR_VECTORS="${CMAKE_SOURCE_DIR}/../tools/links/qr_vectors.json")
# KHANDAQ (29.11.2026, inbox #70): which contacts are already in a group (packet 162).
auto_test(model airinvitemembers "" "")
# KHANDAQ (SEC-08, GRP-21): a member is a contact only once the contact confirms it, against the vectors of
# docs/DESIGN-group-member-proof.md, and where the window asks the rule.
auto_test(model airmemberproof "" "")
target_compile_definitions(test_airmemberproof PRIVATE
  KHANDAQ_MEMBER_PROOF_VECTORS="${CMAKE_SOURCE_DIR}/../tools/group-contacts/member_proof_vectors.json"
  KHANDAQ_REPOSITORY="${CMAKE_SOURCE_DIR}/..")
auto_test(model airlocation "" "")
# KHANDAQ (parity 28.11.2026): where an entry cuts a long text, the phones' rule (Android #247).
auto_test(model airlongtext "" "")
auto_test(model airmodel "" "")
# KHANDAQ (task 16): the tone of a key and the tile without a photo against the vectors every client reads.
target_compile_definitions(test_airmodel PRIVATE
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json")
# KHANDAQ (task 16, stage 4): the font settings against the "type" vectors every client reads.
auto_test(model airtypescale "" "")
target_compile_definitions(test_airtypescale PRIVATE
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json")
# KHANDAQ (task 16, stage 2b): the palettes at run time and the theme of a document against the vectors.
auto_test(model airpalette "" "")
target_compile_definitions(test_airpalette PRIVATE
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json"
  KHANDAQ_DESIGN_TOKENS="${CMAKE_SOURCE_DIR}/../design/system/tokens.json")
# KHANDAQ (task 16, stage 2b, part 3): the port of derive.py, its warnings, fixes and swatches against the vectors.
auto_test(model airderive "" "")
target_compile_definitions(test_airderive PRIVATE
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json")
# KHANDAQ (task 16, stage 3): the chat wallpapers against the vectors, patterns.json and tokens.json.
# KHANDAQ (task 16, stage 3, part 3): Your photo against the vectors backgrounds.photo, and its picture's way.
auto_test(model airphoto "" "")
target_compile_definitions(test_airphoto PRIVATE
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json"
  KHANDAQ_DESIGN_TOKENS="${CMAKE_SOURCE_DIR}/../design/system/tokens.json")
# KHANDAQ (task 16, stage 5): export and import of the appearance against every vector of exchange_vectors.json.
auto_test(model airexchange "" "")
target_compile_definitions(test_airexchange PRIVATE
  KHANDAQ_EXCHANGE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/exchange_vectors.json"
  KHANDAQ_DESIGN_TOKENS="${CMAKE_SOURCE_DIR}/../design/system/tokens.json")
# KHANDAQ (parity MED-02, 10.12.2026): the crop and the turns of a photo before it goes, and the file that goes.
auto_test(model airphotoedit "" "")
# KHANDAQ (parity MED-02, 11.12.2026): Draw and write: the lines, the words, the copy drawn on.
auto_test(model airphotomarkup "" "")
auto_test(model airwallpaper "" "")
target_compile_definitions(test_airwallpaper PRIVATE
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json"
  KHANDAQ_PATTERNS="${CMAKE_SOURCE_DIR}/../tools/appearance/patterns.json"
  KHANDAQ_DESIGN_TOKENS="${CMAKE_SOURCE_DIR}/../design/system/tokens.json")
auto_test(model airnetwork "" "")
# KHANDAQ (inbox #137, 04.12.2026): the rules of the history for new members (its vectors).
set(KHANDAQ_NEW_MEMBER_HISTORY_VECTORS
  "${CMAKE_SOURCE_DIR}/../tools/history/new_member_history_vectors.json")
auto_test(model airnewmemberhistory "" "")
target_compile_definitions(test_airnewmemberhistory PRIVATE
  KHANDAQ_NEW_MEMBER_HISTORY_VECTORS="${KHANDAQ_NEW_MEMBER_HISTORY_VECTORS}")
# KHANDAQ (inbox #137, 04.12.2026): the serve and the request of that history, over a fake toxcore.
auto_test(model newmemberhistoryservice "" "")
target_compile_definitions(test_newmemberhistoryservice PRIVATE
  KHANDAQ_MEDIA_METADATA_VECTORS="${CMAKE_SOURCE_DIR}/../tools/media-metadata/media_metadata_vectors.json")
# KHANDAQ (task 46, GRP-31): a member list hidden from ordinary members, on every case of its vectors,
# and what goes over a fake toxcore.
auto_test(model airgrouphiddenlist "" "")
target_compile_definitions(test_airgrouphiddenlist PRIVATE
  KHANDAQ_GROUP_HIDDEN_LIST_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/hidden_list_vectors.json")
auto_test(model grouphiddenlistservice "" "")
# KHANDAQ (task 51, GRP-33): the moderation of a group, on every case of its vectors that is an app's.
auto_test(model airgroupmoderation "" "")
target_compile_definitions(test_airgroupmoderation PRIVATE
  KHANDAQ_GROUP_MODERATION_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/group_moderation_vectors.json")
# KHANDAQ (task 51, GRP-33): what is taken, kept and sent of it over a fake toxcore.
auto_test(model groupmoderationservice "" "")
# KHANDAQ (GRP-16): the topics of a group, on every case of their vectors but those of a stored log.
auto_test(model airgrouptopics "" "")
target_compile_definitions(test_airgrouptopics PRIVATE
  KHANDAQ_GROUP_TOPICS_VECTORS="${CMAKE_SOURCE_DIR}/../tools/topics/topic_vectors.json")
# KHANDAQ (inbox #74): the ledger of what we sent and the keys we had, which prove our old texts.
auto_test(model airownsent "" "")
auto_test(model airmedia "" "")
# KHANDAQ (MED-25): what a photo or a video sent as media keeps, on every case of media_metadata_vectors.json.
auto_test(model airmediaclean "" "")
target_compile_definitions(test_airmediaclean PRIVATE
  KHANDAQ_MEDIA_METADATA_VECTORS="${CMAKE_SOURCE_DIR}/../tools/media-metadata/media_metadata_vectors.json")
# KHANDAQ (task 14): the numbers of files up to 2 GB, on the vectors every client reads.
auto_test(model airlargefiles "" "")
target_compile_definitions(test_airlargefiles PRIVATE
  KHANDAQ_LARGE_FILE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/large-files/large_file_vectors.json")
# KHANDAQ (inbox #114, MSG-13): the search of a conversation, on every case of chat_search_vectors.json
# (docs/CHAT-SEARCH.md).
auto_test(model airchatsearch "" "")
target_compile_definitions(test_airchatsearch PRIVATE
  KHANDAQ_CHAT_SEARCH_VECTORS="${CMAKE_SOURCE_DIR}/../tools/chat-search/chat_search_vectors.json")
# KHANDAQ (inbox #170 and #177): the box of a photo or a video alone in its bubble, on every case
# of media_box_vectors.json (docs/MEDIA-BOX.md).
auto_test(model airmediabox "" "")
target_compile_definitions(test_airmediabox PRIVATE
  KHANDAQ_MEDIA_BOX_VECTORS="${CMAKE_SOURCE_DIR}/../tools/media-box/media_box_vectors.json")
# KHANDAQ (task 24, D1): the tail of a BEGIN of v1, on the same vectors, and the tails of a photo
# and of the videos of airentrylayout.
auto_test(model airbegintail "test/model/fixtures/videos.qrc" "")
target_compile_definitions(test_airbegintail PRIVATE
  KHANDAQ_LARGE_FILE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/large-files/large_file_vectors.json")
auto_test(model airmention "" "")
auto_test(model airmessagemarks "" "")
# KHANDAQ (parity MSG-14): the files of a conversation in their folders, page by page.
auto_test(model airattachments "" "")
# KHANDAQ (MED-29): the rules of the gallery of a chat against the cases every client reads.
auto_test(model airchatgallery "" "")
target_compile_definitions(test_airchatgallery PRIVATE
  KHANDAQ_CHAT_GALLERY_VECTORS="${CMAKE_SOURCE_DIR}/../tools/chat-gallery/chat_gallery_vectors.json")
# KHANDAQ (task 54, docs/CHATLIST-LINE.md): the line under a chat's name against the cases every client reads.
auto_test(model airchatlistline "" "")
target_compile_definitions(test_airchatlistline PRIVATE
  KHANDAQ_CHATLIST_LINE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/chatlist-line/line_vectors.json")
# KHANDAQ (wave 1, 30.11.2026): the menu of a message, its footer, pins and forwards.
# KHANDAQ (parity MSG-06): the links Copy Link takes against tools/messages/message_links.json.
auto_test(model airmessagelinks "" "")
target_compile_definitions(test_airmessagelinks PRIVATE
  KHANDAQ_MESSAGE_LINKS="${CMAKE_SOURCE_DIR}/../tools/messages/message_links.json")
# KHANDAQ (X-6, MSG-32): the marks of text formatting against the cases every client reads (docs/TEXT-FORMATTING.md 8).
auto_test(model airtextformat "" "")
target_compile_definitions(test_airtextformat PRIVATE
  KHANDAQ_FORMAT_VECTORS="${CMAKE_SOURCE_DIR}/../tools/text-formatting/format_vectors.json")
auto_test(model airmessagemenu "" "")
# KHANDAQ (parity MSG-29, MSG-30): the menu and the line under it against the cases every client
# reads (docs/MESSAGE-MENU.md section 6).
target_compile_definitions(test_airmessagemenu PRIVATE
  KHANDAQ_MESSAGE_MENU_VECTORS="${CMAKE_SOURCE_DIR}/../tools/message-menu/message_menu_vectors.json"
  KHANDAQ_TIME_EDIT_VECTORS="${CMAKE_SOURCE_DIR}/../tools/message-time-edit/time_edit_vectors.json")
# KHANDAQ (inbox #110, 04.12.2026): several pinned messages in a chat (design/DESIGN.md).
auto_test(model airchatpins "" "")
# KHANDAQ (parity CNT-07, 10.12.2026): several chats chosen in the list and deleted together.
auto_test(model airchatchoice "" "")
target_compile_definitions(test_airchatchoice PRIVATE
  KHANDAQ_MESSAGE_MENU_VECTORS="${CMAKE_SOURCE_DIR}/../tools/message-menu/message_menu_vectors.json")
# KHANDAQ (02.12.2026, inbox #113): a forwarded message, against the cases every client reads, where
# the repository keeps them (design/DESIGN.md).
set(KHANDAQ_FORWARD_VECTORS "${CMAKE_SOURCE_DIR}/../tools/forwards/forward_vectors.json")
auto_test(model airforward "" "")
target_compile_definitions(test_airforward PRIVATE KHANDAQ_FORWARD_VECTORS="${KHANDAQ_FORWARD_VECTORS}")
# KHANDAQ (inbox #122): a forward to several chats, against the cases every client reads, where the
# repository keeps them (docs/DESIGN-forward-multi.md).
set(KHANDAQ_FORWARD_TARGET_VECTORS "${CMAKE_SOURCE_DIR}/../tools/forward-targets/forward_target_vectors.json")
# KHANDAQ (parity SYS-01): what a start shares, the parts that hand it over, one share of a burst.
auto_test(model airshare "" "")
auto_test(model airforwardtargets "" "")
target_compile_definitions(test_airforwardtargets PRIVATE
  KHANDAQ_FORWARD_TARGET_VECTORS="${KHANDAQ_FORWARD_TARGET_VECTORS}")
# KHANDAQ (inbox #123): where a chat opens again, against the cases every client reads, where the
# repository keeps them (docs/DESIGN-resume-position.md).
set(KHANDAQ_RESUME_VECTORS "${CMAKE_SOURCE_DIR}/../tools/resume-position/resume_vectors.json")
auto_test(model airresume "" "")
target_compile_definitions(test_airresume PRIVATE KHANDAQ_RESUME_VECTORS="${KHANDAQ_RESUME_VECTORS}")
auto_test(model airpreferences "" "")
# KHANDAQ (09.12.2026): the language of the system, against the cases every client reads, where the
# repository keeps them (docs/APP-LANGUAGES.md 2.1).
target_compile_definitions(test_airpreferences PRIVATE
  KHANDAQ_SYSTEM_LANGUAGE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/app-languages/system_language_vectors.json")
auto_test(model airreply "" "")
# KHANDAQ (02.12.2026, inbox #115): whom the head of a reply names, against the cases every client
# reads, where the repository keeps them (docs/NAMES.md §9).
set(KHANDAQ_REPLY_VECTORS "${CMAKE_SOURCE_DIR}/../tools/replies/reply_vectors.json")
auto_test(model airreplyheads "" "")
target_compile_definitions(test_airreplyheads PRIVATE KHANDAQ_REPLY_VECTORS="${KHANDAQ_REPLY_VECTORS}")
# KHANDAQ (28.11.2026): the message the quote of a reply names, as on the phones.
auto_test(model airreplytarget "" "")
auto_test(model airseenreceipts "" "")
# KHANDAQ (sounds, 29.11.2026): which sound of docs/SOUNDS.md plays, by every rule there, and
# that every one of them is in the resources.
auto_test(model airsounds "" "")
auto_test(audio audiosounds "" "")
auto_test(model airstart "" "")
# KHANDAQ (media speed, 30.11.2026): the speeds of a note, and its sound played faster at its pitch.
auto_test(model airplaybackspeed "" "")
# KHANDAQ (task 29): voice notes and circles one after another, against the vectors every client reads
# (docs/PLAY-NEXT.md).
# KHANDAQ (task 31, docs/AUTO-DELETE.md): the rules of auto-delete against every case the clients read.
auto_test(model airautodelete "" "")
target_compile_definitions(test_airautodelete PRIVATE
  KHANDAQ_AUTO_DELETE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/auto-delete/auto_delete_vectors.json")
# KHANDAQ (task 31): auto-delete in the chats with a person on this device, and its tables.
auto_test(model airautodeletepeople "" "")
auto_test(model airplaynext "" "")
target_compile_definitions(test_airplaynext PRIVATE
  KHANDAQ_PLAY_NEXT_VECTORS="${CMAKE_SOURCE_DIR}/../tools/play-next/play_next_vectors.json")
# KHANDAQ (MSG-45, task 52): the double-tap reaction, a double click on a computer, against the vectors every client
# reads (docs/QUICK-REACTION.md).
auto_test(model airquickreaction "" "")
target_compile_definitions(test_airquickreaction PRIVATE
  KHANDAQ_QUICK_REACTION_VECTORS="${CMAKE_SOURCE_DIR}/../tools/quick-reaction/quick_reaction_vectors.json")
auto_test(model airtimestretch "" "")
# KHANDAQ (30.11.2026, owner task 9): the words of a system row, a member's name in them by its key.
auto_test(model airsystemrow "" "")
# KHANDAQ (parity 28.11.2026): two tiny H.264 videos, the first pictures of which an entry shows.
auto_test(model airvideoframe "test/model/fixtures/videos.qrc" "")
# KHANDAQ (task 26): video messages, the circles, against the vectors every client reads (docs/VIDEO-MESSAGES.md).
# KHANDAQ (task 26, desktop recording): the circles the desktop writes, from made-up pictures and a tone.
auto_test(model aircircleencoder "" "")
# KHANDAQ (parity MED-07): the size, rate and length of a video of the camera of the attach menu.
auto_test(model aircamerashot "" "")
# KHANDAQ (task 55): Camera quality, HD or Full HD, and what a call takes of it.
auto_test(model aircameraquality "" "")
# KHANDAQ (MED-07): the words of a Send to a person wait for the offer of the file they caption.
auto_test(model airwordsafterfile "" "")
# KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md 2.5): when a text of a group that waited was written
# (02 69), against the `written` cases every client reads.
auto_test(model airwrittentime "" "")
target_compile_definitions(test_airwrittentime PRIVATE
  KHANDAQ_TIME_EDIT_VECTORS="${CMAKE_SOURCE_DIR}/../tools/message-time-edit/time_edit_vectors.json")
auto_test(model airvideomessage "" "")
# KHANDAQ (MED-04): the rules of the video viewer: a start, the bar let go, the volume, the keys.
auto_test(model airvideoplayback "" "")
target_compile_definitions(test_airvideomessage PRIVATE
  KHANDAQ_VIDEO_MESSAGE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/video-messages/video_message_vectors.json")
auto_test(model airvoicedecoder "" "")
auto_test(model airvoiceencoder "" "")
# KHANDAQ (voice knob, 29.11.2026): where the knob of a voice note stands and moves.
auto_test(model airvoiceseek "" "")
auto_test(model airyou "" "")
# KHANDAQ (beta ideas 2026-11-20): a photo made as You makes it, also the one chosen at first launch.
auto_test(model profileinfo "" "")
# KHANDAQ (names, 30.11.2026): the vectors of docs/NAMES.md (a copy of tools/names/name_vectors.json),
# and the copies against tools/names when the tree has it.
auto_test(model namerules "test/model/fixtures/namevectors.qrc" "")
target_compile_definitions(test_namerules PRIVATE
  KHANDAQ_NAMES_TOOLS_DIR="${CMAKE_SOURCE_DIR}/../tools/names")
# The generated design files (airtokens.h, icons, fonts, palettes) must match design/system.
find_package(Python3 COMPONENTS Interpreter QUIET)
if(Python3_Interpreter_FOUND AND EXISTS "${CMAKE_SOURCE_DIR}/../design/system/tokens.json")
  add_test(NAME test_design_tokens
    COMMAND ${Python3_EXECUTABLE} ${CMAKE_SOURCE_DIR}/tools/gen-design-tokens.py --check)
endif()
# KHANDAQ (30.11.2026): the vectors of media albums that every client's tests copy still hold.
if(Python3_Interpreter_FOUND AND EXISTS "${CMAKE_SOURCE_DIR}/../media_album_vectors.py")
  add_test(NAME test_media_album_vectors
    COMMAND ${Python3_EXECUTABLE} ${CMAKE_SOURCE_DIR}/../media_album_vectors.py --check)
endif()
# KHANDAQ (parity GRP-05): the vectors of a group's settings hold for their reference.
if(Python3_Interpreter_FOUND)
  add_test(NAME test_group_settings_vectors
    COMMAND ${Python3_EXECUTABLE} -I
            ${CMAKE_SOURCE_DIR}/../tools/groups/group_settings_vectors_check.py)
  # KHANDAQ (parity CNT-03, MSG-06): those of the codes of a picture and of Copy Link.
  add_test(NAME test_qr_vectors
    COMMAND ${Python3_EXECUTABLE} -I ${CMAKE_SOURCE_DIR}/../tools/links/qr_vectors_check.py)
  add_test(NAME test_message_links_vectors
    COMMAND ${Python3_EXECUTABLE} -I
            ${CMAKE_SOURCE_DIR}/../tools/messages/message_links_check.py)
endif()
# KHANDAQ (links, task 11): the link contract against the vectors every client reads, where the
# repository keeps them (docs/LINKS.md §14.1); the router and the pending link.
set(KHANDAQ_LINK_VECTORS "${CMAKE_SOURCE_DIR}/../tools/links/link_vectors.json")
auto_test(model links "" "")
target_compile_definitions(test_links PRIVATE KHANDAQ_LINK_VECTORS="${KHANDAQ_LINK_VECTORS}")
auto_test(model friendlistmanager "" "")
auto_test(model group "" "mock_library")
auto_test(model friendmessagedispatcher "" "")
auto_test(model groupmessagedispatcher "" "mock_library")
auto_test(model messageprocessor "" "")
auto_test(model sessionchatlog "" "")
# KHANDAQ (group notify parity, 2026-11-20): which texts relayed from a group's history count unread.
# KHANDAQ (inbox #74): with the resources, for the offline Core of OwnGroupLedger's tests.
auto_test(model chathistory "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (GRP-08, GRP-09, 10.12.2026): the cases of docs/DESIGN-group-mentions-hidden.md.
auto_test(model groupattention "${${PROJECT_NAME}_RESOURCES}" "mock_library")
target_compile_definitions(test_groupattention PRIVATE
  KHANDAQ_ATTENTION_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/attention_vectors.json")
auto_test(model notes "" "")
# KHANDAQ (power, 01.12.2026): when the app looks whether nobody is at the computer.
auto_test(model airautoaway "" "")
auto_test(model exiftransform "" "")
auto_test(model notificationgenerator "" "mock_library")
auto_test(widget filesform "" "")
auto_test(widget airdossier "" "")
# KHANDAQ (parity MSG-14, 02.12.2026): Attachments over the dossiers, with the translations.
auto_test(widget airattachmentspanel "" "")
auto_test(widget airlistview "res/air.qrc" "") # the Plex faces
auto_test(widget airnewcontact "res/air.qrc" "") # the Plex faces the names of the ruler are measured in
# KHANDAQ (links, task 11): the card a link opens; nothing without a tap. KHANDAQ (GRP-30): and how the
# window joins from it.
auto_test(widget airlinkcard "" "")
target_compile_definitions(test_airlinkcard PRIVATE KHANDAQ_LINK_VECTORS="${KHANDAQ_LINK_VECTORS}"
  KHANDAQ_REPOSITORY="${CMAKE_SOURCE_DIR}/..")
# KHANDAQ (links, task 11): Paste an invitation link on first launch, read on its tap only.
auto_test(widget startinvite "" "")
# KHANDAQ (task 18, X4): a profile with a password is deleted with it, or erased through Forgot once Delete is held.
auto_test(widget profiledelete "" "")
# KHANDAQ (05.12.2026): sign-in tells a screen reader the profile's name and what its page says of it.
auto_test(widget signinname "" "")
# KHANDAQ (task 18, D11): Block screenshots on every window of the app while the profile is open.
auto_test(widget captureguard "" "")
# KHANDAQ (task 18, D2): the lock screen over a window, and the lock over the app.
auto_test(widget airlockscreen "${${PROJECT_NAME}_RESOURCES}" "") # the theme's window/general.css
# KHANDAQ (task 18): the lock in the least window again at the largest size of the interface (InterfaceScale, 200 %).
add_test(NAME test_airlockscreen_largest
  COMMAND ${TEST_CROSSCOMPILING_EMULATOR} test_airlockscreen theLockFitsTheLeastWindow theLongestWaitFitsTheLeastWindow)
set_tests_properties(test_airlockscreen_largest PROPERTIES ENVIRONMENT "QT_SCALE_FACTOR=2")
auto_test(widget lockcover "" "")
# KHANDAQ (task 18, D3): the questions that set, change and take off the lock.
auto_test(widget airlockflow "" "")
# KHANDAQ (task 18, D6): the lock of a start, before a profile at level 2.
auto_test(widget airstartlock "" "")
# KHANDAQ (task 18, D3): when the lock is due.
auto_test(model autolock "" "")
auto_test(widget airgroupviews "" "")
# KHANDAQ (GRP-10): the `view` cases of version 2 of docs/GROUP-SETTINGS.md through the dossier.
target_compile_definitions(test_airgroupviews PRIVATE
  KHANDAQ_GROUP_SETTINGS_V2_VECTORS="${CMAKE_SOURCE_DIR}/../tools/groups/group_settings_v2_vectors.json")
# KHANDAQ (task 19A, 03.12.2026): what one presence event of a group costs, in groups of 128 and
# 1000 members, within bounds: a read that changed nothing says nothing, a storm of joins is read a
# few times, and a member who comes or goes touches their own row of the dossier.
auto_test(widget grouppresencecost "" "mock_library")
# KHANDAQ (names, 30.11.2026): names, group names and file names on screen as text (NAMES.md §6, §8).
auto_test(widget namesdisplay "" "")
# KHANDAQ (UX-1, 02.12.2026): times, lengths, counts and sizes in the digits of the app's language.
auto_test(widget airdigits "" "")
auto_test(widget namesown "res/air.qrc" "") # the alert and x icons
auto_test(widget airoverlay "" "")
# KHANDAQ (task 15): the window of a new version, and when it shows.
auto_test(widget airupdateflow "" "")
auto_test(widget airwidgets "" "")
auto_test(widget airtray "res/air.qrc" "") # the Plex faces
auto_test(widget airmediaparts "" "")
# KHANDAQ (UX-1, 02.12.2026): no stripe at the side of the pinned message.
auto_test(widget airpinnedbar "res/air.qrc" "") # the pin icon
# KHANDAQ (inbox #135, 04.12.2026): a press beside the plates of the menu of a message closes it.
auto_test(widget airmessagepopup "res/air.qrc" "") # the icons of the actions
# KHANDAQ (inbox #122): the picker of a forward, several chats at once.
auto_test(widget airchatpicker "res/air.qrc" "") # the check icon
# KHANDAQ (parity SYS-01): the question of the chat shared files go to.
auto_test(widget airsharedialog "res/air.qrc" "") # the check icon
# KHANDAQ (06.12.2026): the plate of the day holds its words whole, the Plex faces of the app.
auto_test(widget airdayplate "res/air.qrc" "")
# KHANDAQ (sounds v2, 30.11.2026): Mute notifications of a chat's menus.
auto_test(widget airmutemenu "" "")
auto_test(widget airautodeletemenu "" "")
# KHANDAQ (task 19A, 03.12.2026): the menu of a person's row offers what the app does.
auto_test(widget friendwidgetmenu "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (task 19A, 03.12.2026): the Edit menu of macOS acts on the widget with the focus.
auto_test(widget aireditmenu "" "")
# KHANDAQ (09.12.2026): Qt's own words on our screens in ours.
auto_test(widget airsystemwords "" "")
# KHANDAQ (09.12.2026): a handler of a change of language may register and unregister handlers.
auto_test(widget translator "" "")
# KHANDAQ (09.12.2026): the window went on after a change to Arabic or Persian with messages in transit.
auto_test(widget chattraylanguage "${${PROJECT_NAME}_RESOURCES}" "")
# KHANDAQ (task 19C, SET-06): the sections of Settings, in the order and under the names of every client.
auto_test(widget airsettingspage "res/air.qrc" "") # the Plex faces of the text preview
# KHANDAQ (MED-25): the photos and videos the dialog before files go sends, clean, and Send as files.
auto_test(widget mediasend "${${PROJECT_NAME}_RESOURCES}" "mock_library") # a group's form, its icons
target_compile_definitions(test_mediasend PRIVATE
  KHANDAQ_MEDIA_METADATA_VECTORS="${CMAKE_SOURCE_DIR}/../tools/media-metadata/media_metadata_vectors.json")
# KHANDAQ (parity MED-02, 10.12.2026): Crop and rotate, the editor of a photo before it goes, and the dialog's Edit.
auto_test(widget airphotoeditor "${${PROJECT_NAME}_RESOURCES}" "mock_library") # a group's form, its icons
# KHANDAQ (task 16, stage 5): Export appearance and Import appearance on the device's own path.
auto_test(widget airappearanceexchange "res/air.qrc" "") # the Plex faces and the icons
target_compile_definitions(test_airappearanceexchange PRIVATE
  KHANDAQ_EXCHANGE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/exchange_vectors.json")
# KHANDAQ (task 19C, G-08): the words of the list menu, read against the iOS catalogues.
auto_test(widget listmenu "" "")
target_compile_definitions(test_listmenu PRIVATE KHANDAQ_REPOSITORY="${CMAKE_SOURCE_DIR}/..")
# KHANDAQ (UX-1, 02.12.2026): Ctrl+P held is talk in a voice call of an old group.
auto_test(widget airpushtotalk "" "")
# KHANDAQ (01.12.2026): the store of AirLocal, as the screens hear of it.
auto_test(widget airlocal "" "")
auto_test(widget netcamview "${${PROJECT_NAME}_RESOURCES}" "") # the Plex faces, the icons, the contact
# KHANDAQ (CALL-04, 13.12.2026): the small window of a call over other programs, shown by the rule.
auto_test(widget aircallwindow "${${PROJECT_NAME}_RESOURCES}" "")
auto_test(widget airvoicerecorder "" "")
# KHANDAQ (task 26, desktop recording): a circle recorded from a camera and a microphone of the test.
auto_test(widget aircirclerecorder "" "")
# KHANDAQ (parity MED-07): Camera of the attach menu, from a camera and a microphone of the test.
auto_test(widget aircameracapture "" "")
# KHANDAQ (parity CNT-03, wave 3): a QR code read with the camera, from made-up pictures.
auto_test(widget airqrcamera "" "")
target_compile_definitions(test_airqrcamera PRIVATE
  KHANDAQ_QR_VECTORS="${CMAKE_SOURCE_DIR}/../tools/links/qr_vectors.json")
# KHANDAQ (task 26, desktop recording): the button's gesture, the row, the circle over the
# conversation and the whole way in a group's form, to the file and its tag.
# KHANDAQ (MED-19): with the test circle, which a voice note recording pauses.
auto_test(widget circlerecording "${${PROJECT_NAME}_RESOURCES};test/model/fixtures/videos.qrc" "mock_library")
# KHANDAQ (task 30): the vectors "uprights" every client reads, through the form's whole way.
target_compile_definitions(test_circlerecording PRIVATE
  KHANDAQ_VIDEO_MESSAGE_VECTORS="${CMAKE_SOURCE_DIR}/../tools/video-messages/video_message_vectors.json")
auto_test(widget airyoupage "res/air.qrc" "") # the Plex faces and the icons of the page
auto_test(widget chatquotepreview "res/air.qrc" "") # the x icon
auto_test(widget removechatdialog "" "mock_library")
auto_test(widget chattextedit "" "")
# KHANDAQ (parity MSG-07): with the pack of the picker, for the list of every reaction.
auto_test(widget notesform "${${PROJECT_NAME}_RESOURCES};${SMILEY_RESOURCES}" "mock_library") # the edit in the field
# KHANDAQ (power, 01.12.2026): a selection past an edge scrolls, and its timer runs only then.
auto_test(widget chatselectionscroll "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (power, 01.12.2026): what a window shows is looked up at its pace only while it shows.
auto_test(widget windowticker "" "")
auto_test(widget trayicons "${${PROJECT_NAME}_RESOURCES}" "")
# KHANDAQ (30.11.2026, owner task 9): a name in a system row of a group opens the member's menu; the
# Plex faces, and a core that never goes online.
auto_test(widget groupsystemrows "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (task 32, docs/COMMUNITY-HINT.md): the card of Khandaq Community in a group's chat, Got it, the section of the
# dossier.
auto_test(widget communityhint "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (task 16): the name, the quote, the line of a forward and the time at the message size, on the entries and
# on those a group shows, against tokens.json use-role and the type vectors.
auto_test(widget messagesizeuses "${${PROJECT_NAME}_RESOURCES}" "mock_library")
target_compile_definitions(test_messagesizeuses PRIVATE
  KHANDAQ_DESIGN_TOKENS="${CMAKE_SOURCE_DIR}/../design/system/tokens.json"
  KHANDAQ_THEME_VECTORS="${CMAKE_SOURCE_DIR}/../tools/appearance/theme_vectors.json")
# KHANDAQ (task 14, desktop part 2): the question before a long send to a group, with sparse files.
auto_test(widget grouplongsend "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (task 28): typing between two people, from the field into the title and the list.
auto_test(widget chattyping "${${PROJECT_NAME}_RESOURCES}" "")
# KHANDAQ (task 16, hand pass 08.12.2026): an open dossier says the wallpaper its chat draws now.
auto_test(widget chatdossierwallpaper "${${PROJECT_NAME}_RESOURCES}" "")
# KHANDAQ (28.11.2026): a click on the quote over a reply goes to the message it quotes.
auto_test(widget chatquotejump "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (task 19 B, 03.12.2026): the buttons to the next mention and reaction, and what is seen.
auto_test(widget chatbadgejump "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (voice knob, 29.11.2026): the knob of a voice note in the transcript drags, not selects.
auto_test(widget chatvoiceknob "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (parity MSG-14, 02.12.2026): Attachments over a transcript: one player, and a file that
# comes while it is open.
auto_test(widget chatattachments "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (01.12.2026, inbox #107): a click on the picture of a photo, a video or a cell of an album.
auto_test(widget chatpreviewclick "${${PROJECT_NAME}_RESOURCES};test/model/fixtures/videos.qrc"
          "mock_library")
# KHANDAQ (MSG-45, task 52): a double click on a message of Saved Messages and of a group puts the reaction of
# Settings > Chats > Double-click reaction, and Settings > Chats > Double-click reaction itself; a core that never
# goes online.
auto_test(widget quickreactionclick "${${PROJECT_NAME}_RESOURCES}" "mock_library")
auto_test(widget quickreactionsetting "res/air.qrc" "")
# KHANDAQ (MED-04): a video plays in the viewer of the app, its controls and keys, from generated colours and tones.
auto_test(widget airvideoviewer "${${PROJECT_NAME}_RESOURCES};test/model/fixtures/videos.qrc" "")
# KHANDAQ (01.12.2026, inbox #109): a reply to a photo with a caption, against the cases every client reads, where the
# repository keeps them (design/DESIGN.md).
auto_test(widget chatreplycaption "${${PROJECT_NAME}_RESOURCES};test/model/fixtures/videos.qrc"
          "mock_library")
target_compile_definitions(test_chatreplycaption PRIVATE KHANDAQ_REPLY_VECTORS="${KHANDAQ_REPLY_VECTORS}")
# KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): and the line of a chat's row over a picture and
# its caption, against the cases every client reads.
target_compile_definitions(test_chatreplycaption PRIVATE
  KHANDAQ_CAPTION_VECTORS="${CMAKE_SOURCE_DIR}/../tools/chatlist-line/caption_vectors.json")
# KHANDAQ (30.11.2026, inbox #72, K-01 rule f): a group shows a relayed row at its time.
auto_test(widget chatdisplayorder "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (inbox #114, docs/CHAT-SEARCH.md): the search of a conversation, its bar and its transcript: a step a
# message, the counter, Nothing found, a file by its name, the places standing out, the desktop's own options.
auto_test(widget chatsearch "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (01.12.2026, inbox #102): a message stands in the selected tint while its menu is open.
auto_test(widget chatmenutint "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (task 16, stage 3): the wallpaper of every chat under the log, and the conversation on each.
auto_test(widget chatwallpaper "${${PROJECT_NAME}_RESOURCES}" "mock_library")
# KHANDAQ (01.12.2026, inbox #102): a message that comes moves to its place.
auto_test(widget chatarrival "${${PROJECT_NAME}_RESOURCES}" "mock_library")

auto_test(platform interfacescale "" "")
# KHANDAQ (beta ideas 2026-11-20): the tox: links and profile files macOS asks the app to open.
auto_test(platform fileopenrouter "" "")
# KHANDAQ (links, task 11): a link from a second instance, over IPC, kept until sign-in.
auto_test(platform linkipc "" "")
# KHANDAQ (parity SYS-01): files from a second start, over IPC, as one share; Khandaq in Send to.
auto_test(platform shareipc "" "")
auto_test(platform sendto "" "")
# KHANDAQ (13.12.2026, UPDATES.md 9.1): Restart after the package manager replaced the program takes the new one.
auto_test(platform apprestart "" "")
# KHANDAQ (task 19C, SYS-03): the start with the Mac opens the current profile, written in a temporary folder.
if (PLATFORM_EXTENSIONS AND APPLE_EXT)
  auto_test(platform autorunosx "" "")
endif()
# KHANDAQ (SET-05): the system's light or dark on macOS, whatever the app chose for itself.
if (APPLE)
  auto_test(platform systemappearance "" "")
endif()
if (UNIX)
  auto_test(platform posixsignalnotifier "" "")
endif()
# KHANDAQ (SET-05): the ground and the title bar of every window before it shows; on Windows, what
# Windows itself holds for real windows (run on a Windows computer, not in the build).
auto_test(widget nativeframeguard "" "")
# KHANDAQ (APP-10): the app's animations at the rate of the screen, 60 Hz under a power saver.
auto_test(widget screenrateanimationdriver "" "")
# KHANDAQ (APP-10, 14.12.2026): the walks' frame probe, its count of steps against a screen's frames.
auto_test(widget airframeprobe "" "")
if (WIN32)
  auto_test(platform nativeframe "" "")
endif()
