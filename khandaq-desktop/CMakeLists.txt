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
# :: CMake configuration
#
################################################################################

cmake_minimum_required(VERSION 3.7.2)
set(CMAKE_MODULE_PATH ${CMAKE_CURRENT_SOURCE_DIR}/cmake)

option(PLATFORM_EXTENSIONS "Enable platform specific extensions, requires extra dependencies" ON)
option(UPDATE_CHECK "Enable the update check and the update band" ON)
# KHANDAQ (0.2.66): for testing the update from end to end on one machine, never for a release:
# KHANDAQ_UPDATE_MANIFEST_URL may point the check at another manifest (http only to 127.0.0.1),
# and the key in UPDATE_CHECK_QA_KEY may sign it as well as the release key.
option(UPDATE_CHECK_QA "QA builds only, never a release: a test manifest address and key" OFF)
set(UPDATE_CHECK_QA_KEY "" CACHE FILEPATH
  "UPDATE_CHECK_QA only: the OpenSSH Ed25519 public key (.pub) of a test key")
option(USE_CCACHE "Use ccache when available" ON)
option(SPELL_CHECK "Enable spell cheching support" ON)
option(SVGZ_ICON "Compress the SVG icon of qTox" ON)
option(ASAN "Compile with AddressSanitizer" OFF)
option(TSAN "Compile with ThreadSanitizer" OFF)
option(DESKTOP_NOTIFICATIONS "Use snorenotify for desktop notifications" OFF)
option(STRICT_OPTIONS "Error on compile warning, used by CI" OFF)
option(KHANDAQ_SCREENSHOT_HOOK "Test builds only: KHANDAQ_SHOT_SCRIPT plays window states and saves PNGs" OFF)
# KHANDAQ (task 18, S2): the second space (docs/DESIGN-spaces.md), off until every desktop step of it is merged and used
# by hand. Its code is always built and tested; the switch says whether the app offers it.
option(SPACES "Task 18 S2: offer a second space behind its own PIN" OFF)
option(KHANDAQ_HOMEBREW_PATHS "macOS: look for openal-soft, opus and libvpx in Homebrew" ON)

# process generated files if cmake >= 3.10
if(POLICY CMP0071)
  cmake_policy(SET CMP0071 NEW)
endif()

if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Debug CACHE STRING "Options are: None, Debug, Release, RelWithDebInfo, MinSizeRel." FORCE)
endif()

if(ASAN)
    set (CMAKE_CXX_FLAGS_DEBUG "${CMAKE_CXX_FLAGS_DEBUG} -fno-omit-frame-pointer -fsanitize=address")
    set (CMAKE_LINKER_FLAGS_DEBUG "${CMAKE_LINKER_FLAGS_DEBUG} -fno-omit-frame-pointer -fsanitize=address")
endif()

if(TSAN)
    set (CMAKE_CXX_FLAGS_DEBUG "${CMAKE_CXX_FLAGS_DEBUG} -fno-omit-frame-pointer -fsanitize=thread")
    set (CMAKE_LINKER_FLAGS_DEBUG "${CMAKE_LINKER_FLAGS_DEBUG} -fno-omit-frame-pointer -fsanitize=thread")
endif()

set(ENV{PKG_CONFIG_PATH}
  ${CMAKE_SOURCE_DIR}/libs/lib/pkgconfig:/opt/ffmpeg/lib/pkgconfig:$ENV{PKG_CONFIG_PATH})

# necessary to find openal-soft / opus / libvpx on macOS (Homebrew)
# KHANDAQ: scripts/build-macos.sh turns this off. It builds the three for the bundle's minimum
# macOS in a prefix of its own, and with these paths first pkg-config handed the app Homebrew's
# headers and Homebrew's lib directories, which also became rpaths of the executable.
if(APPLE AND KHANDAQ_HOMEBREW_PATHS)
  set(_khandaq_brew_pkgconfig_paths
    /usr/local/opt/openal-soft/lib/pkgconfig
    /opt/homebrew/opt/openal-soft/lib/pkgconfig
    /usr/local/opt/opus/lib/pkgconfig
    /opt/homebrew/opt/opus/lib/pkgconfig
    /usr/local/opt/libvpx/lib/pkgconfig
    /opt/homebrew/opt/libvpx/lib/pkgconfig
  )
  foreach(_pc_path IN LISTS _khandaq_brew_pkgconfig_paths)
    if(EXISTS "${_pc_path}")
      set(ENV{PKG_CONFIG_PATH} "${_pc_path}:$ENV{PKG_CONFIG_PATH}")
    endif()
  endforeach()
  unset(_khandaq_brew_pkgconfig_paths)
  unset(_pc_path)

  foreach(_lib openal-soft opus libvpx)
    execute_process(
      COMMAND brew --prefix ${_lib}
      OUTPUT_VARIABLE _brew_prefix
      OUTPUT_STRIP_TRAILING_WHITESPACE
      ERROR_QUIET
    )
    if(_brew_prefix AND EXISTS "${_brew_prefix}/lib")
      link_directories("${_brew_prefix}/lib")
    endif()
  endforeach()
  unset(_lib)
  unset(_brew_prefix)
endif()

# KHANDAQ (Qt6 prep, step 0): removed a `brew --prefix qt@5` execute_process whose output
# variable QT_PREFIX_PATH was never read anywhere in the build. It also ran on every configure,
# including on Linux and in the Windows cross-build container where brew does not exist.

project(khandaq)

# Instruct CMake to run moc automatically when needed.
set(CMAKE_AUTOMOC ON)
# Run resource compilation automatically
set(CMAKE_AUTORCC ON)
# Enable maximum compression
set(AUTORCC_OPTIONS -compress 9 -threshold 0)


if(NOT Qt5Widgets_VERSION VERSION_LESS "5.9")
  # Drop the file modification time of source files from generated files
  # to help with reproducible builds. We do not use QFileInfo.lastModified
  # so this has no unwanted side effects. This mtime started appearing in
  # Qt 5.8. The option to force the old file format without mtime was
  # added in Qt 5.9. See https://bugreports.qt.io/browse/QTBUG-58769
  set(AUTORCC_OPTIONS ${AUTORCC_OPTIONS} -format-version 1)
endif()

# Use C++11.
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -std=c++11")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fno-exceptions")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fno-rtti")

# Hardening flags (ASLR, warnings, etc)
set(POSITION_INDEPENDENT_CODE True)

if (NOT WIN32 AND NOT HAIKU)
  set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fstack-protector-all")
endif()

if (UNIX AND NOT APPLE)
  set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -Wl,-z,now")
  set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -Wl,-z,relro")
endif()

add_definitions(-DQT_NO_CAST_FROM_BYTEARRAY)
add_definitions(-DQT_NO_CAST_TO_ASCII)
add_definitions(-DQT_RESTRICTED_CAST_FROM_ASCII)

include(CheckAtomic)

# Use ccache when available to speed up builds.
if (USE_CCACHE)
  find_program(CCACHE_FOUND ccache)
  if(CCACHE_FOUND)
    set_property(GLOBAL PROPERTY RULE_LAUNCH_COMPILE ccache)
    message(STATUS "using ccache")
  else()
    message(STATUS "ccache not found")
  endif()
else()
  message(STATUS "ccache disabled; set option USE_CCACHE=ON to use ccache if available")
endif()

# Search for headers in current directory.
include_directories(${CMAKE_BINARY_DIR})
include_directories(${CMAKE_SOURCE_DIR})

include(Dependencies)


################################################################################
#
# :: qTox main library sources
#
################################################################################

qt5_wrap_ui(${PROJECT_NAME}_FORMS
  src/mainwindow.ui
  src/widget/form/loadhistorydialog.ui
  src/widget/form/removechatdialog.ui
  src/widget/form/searchsettingsform.ui
  src/widget/form/setpassworddialog.ui
  src/widget/form/settings/avform.ui)

set(${PROJECT_NAME}_RESOURCES
    res.qrc
    res/air.qrc
)

if(NOT SMILEYS)
  set(SMILEYS "")
endif()

set(SMILEY_RESOURCES "")
if(NOT "${SMILEYS}" STREQUAL "DISABLED")
  set(SMILEY_RESOURCES smileys/emojione.qrc)

  if(NOT "${SMILEYS}" STREQUAL "MIN")
      set(SMILEY_RESOURCES
            ${SMILEY_RESOURCES}
            smileys/smileys.qrc)
  endif()
endif()

set(${PROJECT_NAME}_SOURCES
  src/appmanager.cpp
  src/appmanager.h
  src/friendlist.cpp
  src/friendlist.h
  src/grouplist.cpp
  src/grouplist.h
  src/ipc.cpp
  src/ipc.h
  src/nexus.cpp
  src/nexus.h
  src/chatlog/airbubble.cpp
  src/chatlog/airbubble.h
  src/chatlog/airbubblebody.cpp
  src/chatlog/airbubblebody.h
  src/chatlog/airbubbleitem.cpp
  src/chatlog/airbubbleitem.h
  src/chatlog/airtileitem.cpp
  src/chatlog/airtileitem.h
  src/chatlog/chatalbums.cpp
  src/chatlog/chatalbums.h
  src/chatlog/chatfilelines.cpp
  src/chatlog/chatfilelines.h
  src/chatlog/chatbadgejump.cpp
  src/chatlog/chatlinecontent.cpp
  src/chatlog/chatlinecontent.h
  src/chatlog/chatlinecontentproxy.cpp
  src/chatlog/chatlinecontentproxy.h
  src/chatlog/chatline.cpp
  src/chatlog/chatline.h
  src/chatlog/chatlinestorage.cpp
  src/chatlog/chatlinestorage.h
  src/chatlog/chatsearchstepper.cpp
  src/chatlog/chatsearchstepper.h
  src/chatlog/chatselection.cpp
  src/chatlog/chatselection.h
  src/chatlog/displayorder.cpp
  src/chatlog/displayorder.h
  src/chatlog/chatwidget.cpp
  src/chatlog/chatwidget.h
  src/chatlog/chatmessage.cpp
  src/chatlog/chatmessage.h
  src/chatlog/content/airalbumgrid.cpp
  src/chatlog/content/airalbumgrid.h
  src/chatlog/content/airlabel.cpp
  src/chatlog/content/airlabel.h
  src/chatlog/content/airlocationcard.cpp
  src/chatlog/content/airlocationcard.h
  src/chatlog/content/airsystemline.cpp
  src/chatlog/content/airsystemline.h
  src/chatlog/content/aircircletile.cpp
  src/chatlog/content/aircircletile.h
  src/chatlog/content/filetransferwidget.cpp
  src/chatlog/content/filetransferwidget.h
  src/chatlog/content/image.cpp
  src/chatlog/content/image.h
  src/chatlog/content/notificationicon.cpp
  src/chatlog/content/notificationicon.h
  src/chatlog/content/spinner.cpp
  src/chatlog/content/spinner.h
  src/chatlog/content/text.cpp
  src/chatlog/content/text.h
  src/chatlog/content/timestamp.cpp
  src/chatlog/content/timestamp.h
  src/chatlog/content/broken.cpp
  src/chatlog/content/broken.h
  src/chatlog/customtextdocument.cpp
  src/chatlog/customtextdocument.h
  src/chatlog/documentcache.cpp
  src/chatlog/documentcache.h
  src/chatlog/pixmapcache.cpp
  src/chatlog/pixmapcache.h
  src/core/toxfileprogress.cpp
  src/core/toxfileprogress.h
  src/chatlog/textformatter.cpp
  src/chatlog/textformatter.h
  src/core/avloop.cpp
  src/core/avloop.h
  src/core/callvideosetup.h
  src/core/coreav.cpp
  src/core/coreav.h
  src/core/coreext.cpp
  src/core/coreext.h
  src/core/core.cpp
  src/core/reconnectbackoff.cpp
  src/core/reconnectbackoff.h
  src/core/networkdiagnostics.cpp
  src/core/networkdiagnostics.h
  src/core/bootstraphosts.cpp
  src/core/bootstraphosts.h
  src/core/bootstrapplanner.cpp
  src/core/bootstrapplanner.h
  src/core/restrictednetworkmode.cpp
  src/core/restrictednetworkmode.h
  src/core/corefile.cpp
  src/core/corefile.h
  src/core/core.h
  src/core/dhtserver.cpp
  src/core/dhtserver.h
  src/core/icoreextpacket.cpp
  src/core/icoreextpacket.h
  src/core/icoresettings.cpp
  src/core/icoresettings.h
  src/core/icorefriendmessagesender.cpp
  src/core/icorefriendmessagesender.h
  src/core/icoregroupmessagesender.cpp
  src/core/icoregroupmessagesender.h
  src/core/icoregrouphiddenlist.cpp
  src/core/icoregrouphiddenlist.h
  src/core/icoregroupmoderation.cpp
  src/core/icoregroupmoderation.h
  src/core/icoregroupquery.cpp
  src/core/icoregroupquery.h
  src/core/icorenewmemberhistory.cpp
  src/core/icorenewmemberhistory.h
  src/core/icoreidhandler.cpp
  src/core/icoreidhandler.h
  src/core/msgv3.cpp
  src/core/msgv3.h
  src/core/toxcall.cpp
  src/core/toxcall.h
  src/core/toxcallaudio.cpp
  src/core/toxcallaudio.h
  src/core/toxencrypt.cpp
  src/core/toxencrypt.h
  src/core/toxfile.cpp
  src/core/toxfile.h
  src/core/toxfilepause.h
  src/core/toxid.cpp
  src/core/toxid.h
  src/core/groupid.cpp
  src/core/groupid.h
  src/core/toxlogger.cpp
  src/core/toxlogger.h
  src/core/toxoptions.cpp
  src/core/toxoptions.h
  src/core/toxpk.cpp
  src/core/toxpk.h
  src/core/chatid.cpp
  src/core/chatid.h
  src/core/ngchistsig.cpp
  src/core/ngchistsig.h
  src/core/toxstring.cpp
  src/core/toxstring.h
  src/model/about/aboutfriend.cpp
  src/model/about/aboutfriend.h
  src/model/about/iaboutfriend.cpp
  src/model/about/iaboutfriend.h
  src/model/air/airabsence.cpp
  src/model/air/airabsence.h
  src/model/air/airalbum.cpp
  src/model/air/airalbum.h
  src/model/air/airattachments.cpp
  src/model/air/airattachments.h
  src/model/air/airautodelete.cpp
  src/model/air/airautodelete.h
  src/model/air/airautodeletepeople.cpp
  src/model/air/airautodeletepeople.h
  src/model/air/airchatbadges.cpp
  src/model/air/airchatbadges.h
  src/model/air/airchatchoice.cpp
  src/model/air/airchatchoice.h
  src/model/air/airchatfiles.cpp
  src/model/air/airchatfiles.h
  src/model/air/airchatgallery.cpp
  src/model/air/airchatgallery.h
  src/model/air/airchatlistline.cpp
  src/model/air/airchatlistline.h
  src/model/air/airautoaway.h
  src/model/air/aircallontop.cpp
  src/model/air/aircallontop.h
  src/model/air/aircallstage.cpp
  src/model/air/aircallstage.h
  src/model/air/airchatpins.cpp
  src/model/air/airchatpins.h
  src/model/air/aircommunity.cpp
  src/model/air/aircommunity.h
  src/model/air/aircontactid.cpp
  src/model/air/aircontactid.h
  src/model/air/airconversation.cpp
  src/model/air/airconversation.h
  src/model/air/airfileline.cpp
  src/model/air/airfileline.h
  src/model/air/airfilesteps.cpp
  src/model/air/airfilesteps.h
  src/model/air/airforward.cpp
  src/model/air/airforward.h
  src/model/air/airforwardtargets.cpp
  src/model/air/airforwardtargets.h
  src/model/air/airnotifylevel.cpp
  src/model/air/airnotifylevel.h
  src/model/air/airresume.cpp
  src/model/air/airresume.h
  src/model/air/airresumelog.cpp
  src/model/air/airresumelog.h
  src/model/air/airgroup.cpp
  src/model/air/airgroup.h
  src/model/air/airgroupattention.cpp
  src/model/air/airgroupattention.h
  src/model/air/airgroupcontact.cpp
  src/model/air/airgroupcontact.h
  src/model/air/airgroupfilequeue.cpp
  src/model/air/airgroupfilequeue.h
  src/model/air/airgroupfilerepair.cpp
  src/model/air/airgroupfilerepair.h
  src/model/air/airgroupfilestop.cpp
  src/model/air/airgroupfilestop.h
  src/model/air/airgroupleave.cpp
  src/model/air/airgroupleave.h
  src/model/air/airgroupselfname.cpp
  src/model/air/airgroupselfname.h
  src/model/air/airgroupsettings.cpp
  src/model/air/airgroupsettings.h
  src/model/air/airhistorysync.cpp
  src/model/air/airhistorysync.h
  src/model/air/airinvitemembers.cpp
  src/model/air/airinvitemembers.h
  src/model/air/airlocalstore.cpp
  src/model/air/airlocalstore.h
  src/model/air/airmemberproof.cpp
  src/model/air/airmemberproof.h
  src/model/air/airlocation.cpp
  src/model/air/airlocation.h
  src/model/air/airlongtext.cpp
  src/model/air/airlongtext.h
  src/model/air/airmessagemarks.cpp
  src/model/air/airmessagemarks.h
  src/model/air/airmessagelinks.cpp
  src/model/air/airmessagelinks.h
  src/model/air/airtextformat.cpp
  src/model/air/airtextformat.h
  src/model/air/airmessagemenu.cpp
  src/model/air/airmessagemenu.h
  src/model/air/airlargefiles.cpp
  src/model/air/airlargefiles.h
  src/model/air/airbegintail.cpp
  src/model/air/airbegintail.h
  src/model/air/airmedia.cpp
  src/model/air/airmedia.h
  src/model/air/airmediabox.cpp
  src/model/air/airmediabox.h
  src/model/air/airchatsearch.cpp
  src/model/air/airchatsearch.h
  src/model/air/airchatsearchfolding.h
  src/model/air/airmediaclean.cpp
  src/model/air/airmediaclean.h
  src/model/air/airmention.cpp
  src/model/air/airmention.h
  src/model/air/airmodel.cpp
  src/model/air/airmodel.h
  src/model/air/airtypescale.cpp
  src/model/air/airtypescale.h
  # KHANDAQ (task 16, stage 2b, part 3): the port of tools/appearance/derive.py.
  src/model/air/airderive.cpp
  src/model/air/airderive.h
  src/model/air/airnetwork.cpp
  src/model/air/airnetwork.h
  # KHANDAQ (inbox #137, 04.12.2026): the rules of the history for new members.
  src/model/air/airnewmemberhistory.cpp
  src/model/air/airnewmemberhistory.h
  # KHANDAQ (task 46, GRP-31): the rules of a member list hidden from ordinary members.
  src/model/air/airgrouphiddenlist.cpp
  src/model/air/airgrouphiddenlist.h
  # KHANDAQ (task 51, GRP-33): the rules of a group's moderation (docs/GROUP-MODERATION.md).
  src/model/air/airgroupmoderation.cpp
  src/model/air/airgroupmoderation.h
  # KHANDAQ (GRP-16): the rules of a group's topics (docs/DESIGN-group-topics.md section 12).
  src/model/air/airgrouptopics.cpp
  src/model/air/airgrouptopics.h
  src/model/air/airownsent.cpp
  src/model/air/airownsent.h
  src/model/air/airplaybackspeed.cpp
  src/model/air/airplaybackspeed.h
  # KHANDAQ (task 29): voice notes and circles one after another (docs/PLAY-NEXT.md).
  src/model/air/airplaynext.cpp
  src/model/air/airplaynext.h
  # KHANDAQ (MSG-45, task 52): the rules of the double-tap reaction (docs/QUICK-REACTION.md).
  src/model/air/airquickreaction.cpp
  src/model/air/airquickreaction.h
  # KHANDAQ (task 25, batch 0): the languages of the set and those offered, written by
  # tools/app-languages/gen_language_lists.py.
  src/model/air/airlanguagelist.h
  src/model/air/airpreferences.cpp
  src/model/air/airpreferences.h
  src/model/air/airqr.cpp
  src/model/air/airqr.h
  src/model/air/airreplyheads.cpp
  src/model/air/airreplyheads.h
  src/model/air/airreplytarget.cpp
  src/model/air/airreplytarget.h
  src/model/air/airseenreceipts.cpp
  src/model/air/airseenreceipts.h
  src/model/air/airshare.cpp
  src/model/air/airshare.h
  src/model/air/airsounds.cpp
  src/model/air/airsounds.h
  src/model/air/airstart.cpp
  src/model/air/airstart.h
  src/model/air/airsystemrow.cpp
  src/model/air/airsystemrow.h
  src/model/air/airtimestretch.cpp
  src/model/air/airtimestretch.h
  src/model/air/aircamerashot.cpp
  src/model/air/aircamerashot.h
  # KHANDAQ (task 55): Camera quality, HD or Full HD.
  src/model/air/aircameraquality.cpp
  src/model/air/aircameraquality.h
  src/model/air/airwordsafterfile.cpp
  src/model/air/airwordsafterfile.h
  src/model/air/airwrittentime.cpp
  src/model/air/airwrittentime.h
  src/model/air/aircircleencoder.cpp
  src/model/air/aircircleencoder.h
  src/model/air/airmp4boxes.h
  src/model/air/airvideoframe.cpp
  src/model/air/airvideoframe.h
  src/model/air/airvideomessage.cpp
  src/model/air/airvideomessage.h
  # KHANDAQ (MED-04): the video viewer's rules apart from its widgets.
  src/model/air/airvideoplayback.cpp
  src/model/air/airvideoplayback.h
  src/model/air/airvoicedecoder.cpp
  src/model/air/airvoicedecoder.h
  src/model/air/airvoiceencoder.cpp
  src/model/air/airvoiceencoder.h
  src/model/air/airvoiceseek.cpp
  src/model/air/airvoiceseek.h
  # KHANDAQ (task 16, stage 5): export and import of the appearance, the port of exchange.py.
  src/model/air/airexchange.cpp
  src/model/air/airexchange.h
  src/model/air/airstrictjson.cpp
  src/model/air/airstrictjson.h
  # KHANDAQ (task 16, stage 3, part 3): Your photo, the port of derive.py's photo rules and the picture's way.
  src/model/air/airphoto.cpp
  src/model/air/airphoto.h
  # KHANDAQ (parity MED-02, 10.12.2026): crop and rotate a photo before it goes.
  src/model/air/airphotoedit.cpp
  src/model/air/airphotoedit.h
  src/model/air/airphotomarkup.cpp
  src/model/air/airphotomarkup.h
  # KHANDAQ (task 16, stage 3): the chat wallpapers, the port of derive.py's backgrounds.
  src/model/air/airpushpreview.cpp
  src/model/air/airpushpreview.h
  src/model/air/airwake.cpp
  src/model/air/airwake.h
  src/model/air/airwallpaper.cpp
  src/model/air/airwallpaper.h
  src/model/air/airyou.cpp
  src/model/air/airyou.h
  # KHANDAQ (links, task 11): the parser, the router and the pending link of docs/LINKS.md.
  src/model/links/linkrouter.cpp
  src/model/links/linkrouter.h
  src/model/links/links.cpp
  src/model/links/links.h
  src/model/chatbadgebook.cpp
  src/model/chatbadgebook.h
  src/model/chathistory.cpp
  src/model/chathistory.h
  src/model/chatlogitem.cpp
  src/model/chatlogitem.h
  src/model/chatroom/chatroom.cpp
  src/model/chatroom/chatroom.h
  src/model/chatroom/friendchatroom.cpp
  src/model/chatroom/friendchatroom.h
  src/model/chatroom/groupchatroom.cpp
  src/model/chatroom/groupchatroom.h
  src/model/chat.cpp
  src/model/chat.h
  src/model/dialogs/idialogs.cpp
  src/model/dialogs/idialogs.h
  src/model/dialogs/idialogsmanager.h
  src/model/dialogs/idialogsmanager.cpp
  src/model/exiftransform.cpp
  src/model/exiftransform.h
  src/model/friendlist/friendlistmanager.cpp
  src/model/friendlist/friendlistmanager.h
  src/model/friendlist/ifriendlistitem.cpp
  src/model/friendlist/ifriendlistitem.h
  src/model/friendmessagedispatcher.cpp
  src/model/friendmessagedispatcher.h
  src/model/friend.cpp
  src/model/friend.h
  src/model/groupinvite.cpp
  src/model/groupinvite.h
  src/model/groupmessagedispatcher.cpp
  src/model/groupmessagedispatcher.h
  src/model/group.cpp
  src/model/group.h
  src/model/ibootstraplistgenerator.cpp
  src/model/ibootstraplistgenerator.h
  src/model/ichatlog.h
  src/model/imessagedispatcher.h
  src/model/message.cpp
  src/model/message.h
  # KHANDAQ (names, 30.11.2026): the name contract of docs/NAMES.md, with the class of every code
  # point (res/names/name_char_classes.json) built into this library.
  src/model/names/namerules.cpp
  src/model/names/namerules.h
  res/names.qrc
  src/model/notes.cpp
  src/model/notes.h
  src/model/newmemberhistoryservice.cpp
  src/model/newmemberhistoryservice.h
  src/model/grouphiddenlistservice.cpp
  src/model/grouphiddenlistservice.h
  src/model/groupmoderationservice.cpp
  src/model/groupmoderationservice.h
  src/model/notificationgenerator.cpp
  src/model/notificationgenerator.h
  src/model/owngroupledger.cpp
  src/model/owngroupledger.h
  src/model/profile/iprofileinfo.cpp
  src/model/profile/iprofileinfo.h
  src/model/profile/profileinfo.cpp
  src/model/profile/profileinfo.h
  src/model/sessionchatlog.cpp
  src/model/sessionchatlog.h
  src/model/status.cpp
  src/model/status.h
  src/model/toxclientstandards.h
  src/net/bootstrapnodeupdater.cpp
  src/net/bootstrapnodeupdater.h
  src/net/locationmaploader.cpp
  src/net/locationmaploader.h
  src/net/sshsig.cpp
  src/net/sshsig.h
  src/net/updatecheck.cpp
  src/net/updatecheck.h
  src/net/updateinstaller.cpp
  src/net/updateinstaller.h
  src/net/updatemanifest.cpp
  src/net/updatemanifest.h
  src/net/updateplatform.cpp
  src/net/updateplatform.h
  src/net/updatepolicy.cpp
  src/net/updatepolicy.h
  src/net/wakerelay.cpp
  src/net/wakerelay.h
  src/net/wakeservice.cpp
  src/net/wakeservice.h
  src/net/avatarbroadcaster.cpp
  src/net/avatarbroadcaster.h
  src/persistence/db/rawdatabase.cpp
  src/persistence/db/rawdatabase.h
  src/persistence/db/upgrades/dbupgrader.cpp
  src/persistence/db/upgrades/dbupgrader.h
  src/persistence/db/upgrades/dbto11.h
  src/persistence/db/upgrades/dbto11.cpp
  src/persistence/history.cpp
  src/persistence/history.h
  src/persistence/ifriendsettings.cpp
  src/persistence/ifriendsettings.h
  src/persistence/igroupsettings.cpp
  src/persistence/igroupsettings.h
  src/persistence/inotificationsettings.cpp
  src/persistence/inotificationsettings.h
  src/persistence/iupdatesettings.cpp
  src/persistence/iupdatesettings.h
  src/persistence/ismileysettings.cpp
  src/persistence/ismileysettings.h
  src/persistence/locksession.cpp
  src/persistence/locksession.h
  src/persistence/lockerase.cpp
  src/persistence/lockerase.h
  src/persistence/locklevel.cpp
  src/persistence/locklevel.h
  src/persistence/locksetup.cpp
  src/persistence/locksetup.h
  src/persistence/lockstore.cpp
  src/persistence/lockstore.h
  src/persistence/locktries.cpp
  src/persistence/locktries.h
  src/persistence/lockvault.cpp
  src/persistence/lockvault.h
  src/persistence/offlinemsgengine.cpp
  src/persistence/offlinemsgengine.h
  src/persistence/autodeletebook.cpp
  src/persistence/autodeletebook.h
  src/persistence/outbox.cpp
  src/persistence/outbox.h
  src/persistence/paths.cpp
  src/persistence/paths.h
  src/persistence/profile.cpp
  src/persistence/profile.h
  src/persistence/profilebackup.cpp
  src/persistence/profilebackup.h
  src/persistence/profilebackupexport.cpp
  src/persistence/profilebackupexport.h
  src/persistence/profilebackuprestore.cpp
  src/persistence/profilebackuprestore.h
  src/persistence/profilefile.cpp
  src/persistence/profilefile.h
  src/persistence/profilelocker.cpp
  src/persistence/profilelocker.h
  src/persistence/credentialstore.cpp
  src/persistence/credentialstore.h
  src/persistence/credentialstoreguard.h
  src/persistence/serialize.cpp
  src/persistence/serialize.h
  src/persistence/appearancedocument.cpp
  src/persistence/appearancedocument.h
  src/persistence/settings.cpp
  src/persistence/settings.h
  src/persistence/settingsserializer.cpp
  src/persistence/settingsserializer.h
  src/persistence/globalsettingsupgrader.cpp
  src/persistence/globalsettingsupgrader.h
  src/persistence/personalsettingsupgrader.cpp
  src/persistence/personalsettingsupgrader.h
  src/persistence/smileypack.cpp
  src/persistence/smileypack.h
  src/persistence/spacefiles.cpp
  src/persistence/spacefiles.h
  src/persistence/spaceprofile.cpp
  src/persistence/spaceprofile.h
  src/persistence/spaces.cpp
  src/persistence/spaces.h
  src/persistence/emojirules.cpp
  src/persistence/emojirules.h
  src/persistence/emojirulestables.h
  src/persistence/emojishown.cpp
  src/persistence/emojishown.h
  src/persistence/toxsave.cpp
  src/persistence/toxsave.h
  # KHANDAQ (task 16, stage 3, part 3): the folder of a profile's photos.
  src/persistence/wallpaperphotos.cpp
  src/persistence/wallpaperphotos.h
  # KHANDAQ (task 55): the ladder of a call's picture.
  src/video/callvideoladder.cpp
  src/video/callvideoladder.h
  src/video/callvideomode.cpp
  src/video/callvideomode.h
  src/video/cameradevice.cpp
  src/video/cameradevice.h
  src/video/camerasource.cpp
  src/video/camerasource.h
  src/video/corevideosource.cpp
  src/video/corevideosource.h
  src/video/ivideosettings.cpp
  src/video/ivideosettings.h
  src/video/netcamview.cpp
  src/video/netcamview.h
  src/video/videoframe.cpp
  src/video/videoframe.h
  src/video/videomode.cpp
  src/video/videomode.h
  src/video/videosource.cpp
  src/video/videosource.h
  src/video/videosurface.cpp
  src/video/videosurface.h
  src/widget/air/airattachmentspanel.cpp
  src/widget/air/airattachmentspanel.h
  src/widget/air/airautodeletemenu.cpp
  src/widget/air/airautodeletemenu.h
  src/widget/air/airbackup.cpp
  src/widget/air/airbackup.h
  src/widget/air/airband.cpp
  src/widget/air/airband.h
  src/widget/air/aircallparts.cpp
  src/widget/air/aircallparts.h
  src/widget/air/aircallwindow.cpp
  src/widget/air/aircallwindow.h
  # KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the line of a chat's row over a picture.
  src/widget/air/airchatlistmedia.cpp
  src/widget/air/airchatlistmedia.h
  src/widget/air/airchatparts.cpp
  src/widget/air/airchatparts.h
  src/widget/air/airchatpicker.cpp
  src/widget/air/airchatpicker.h
  src/widget/air/aircommunitycard.cpp
  src/widget/air/aircommunitycard.h
  src/widget/air/aircomposer.cpp
  src/widget/air/aircomposer.h
  src/widget/air/aircontroller.cpp
  src/widget/air/aircontroller.h
  src/widget/air/airdossier.cpp
  src/widget/air/airdossier.h
  src/widget/air/aireditmenu.cpp
  src/widget/air/aireditmenu.h
  src/widget/air/airsystemwords.cpp
  src/widget/air/airsystemwords.h
  src/widget/air/airgroupdossier.cpp
  src/widget/air/airgroupdossier.h
  src/widget/air/airgroupsetup.cpp
  src/widget/air/airgroupsetup.h
  src/widget/air/airgroupviews.cpp
  src/widget/air/airgroupviews.h
  src/widget/air/airaccessible.cpp
  src/widget/air/airaccessible.h
  src/widget/air/airlistview.cpp
  src/widget/air/airlistview.h
  src/widget/air/airlocal.cpp
  src/widget/air/airlocal.h
  src/widget/air/airmutemenu.cpp
  src/widget/air/airmutemenu.h
  src/widget/air/airpushtotalk.cpp
  src/widget/air/airpushtotalk.h
  src/widget/air/aircircleplayer.cpp
  src/widget/air/aircircleplayer.h
  # KHANDAQ (MED-04): a video plays in the viewer of the app.
  src/widget/air/airvideocontrols.cpp
  src/widget/air/airvideocontrols.h
  src/widget/air/airvideoplayer.cpp
  src/widget/air/airvideoplayer.h
  src/widget/air/aircameracapture.cpp
  src/widget/air/aircameracapture.h
  src/widget/air/aircirclerecorder.cpp
  src/widget/air/aircirclerecorder.h
  src/widget/air/aircirclerecording.cpp
  src/widget/air/aircirclerecording.h
  src/widget/air/airmediaparts.cpp
  src/widget/air/airmediaparts.h
  src/widget/air/airmessagepopup.cpp
  src/widget/air/airmessagepopup.h
  src/widget/air/airnetworkband.cpp
  src/widget/air/airnetworkband.h
  src/widget/air/airupdateband.cpp
  src/widget/air/airupdateband.h
  src/widget/air/airupdateflow.cpp
  src/widget/air/airupdateflow.h
  src/widget/air/airlinkcard.cpp
  src/widget/air/airlinkcard.h
  src/widget/air/airnewcontact.cpp
  src/widget/air/airnewcontact.h
  src/widget/air/airnewgroup.cpp
  src/widget/air/airnewgroup.h
  src/widget/air/airlockflow.cpp
  src/widget/air/airlockflow.h
  src/widget/air/airlockscreen.cpp
  src/widget/air/airlockscreen.h
  src/widget/air/airoverlay.cpp
  src/widget/air/airoverlay.h
  src/widget/air/airownname.cpp
  src/widget/air/airownname.h
  src/widget/air/airphotoeditor.cpp
  src/widget/air/airphotoeditor.h
  src/widget/air/airpanels.cpp
  src/widget/air/airpanels.h
  src/widget/air/airqrbutton.cpp
  src/widget/air/airqrbutton.h
  src/widget/air/airqrcamera.cpp
  src/widget/air/airqrcamera.h
  src/widget/air/airpinnedbar.cpp
  src/widget/air/airpinnedbar.h
  src/widget/air/airsettings.cpp
  src/widget/air/airsettings.h
  # KHANDAQ (task 16, stage 5): Export appearance and Import appearance, with the preview of a look.
  src/widget/air/airappearanceexchange.cpp
  src/widget/air/airappearanceexchange.h
  src/widget/air/aircolourspage.cpp
  src/widget/air/aircolourspage.h
  src/widget/air/airsettingspage.cpp
  src/widget/air/airsettingspage.h
  src/widget/air/airsharedialog.cpp
  src/widget/air/airsharedialog.h
  src/widget/air/airsource.cpp
  src/widget/air/airsource.h
  src/widget/air/airstartlock.cpp
  src/widget/air/airstartlock.h
  src/widget/air/airstartparts.cpp
  src/widget/air/airstartparts.h
  src/widget/air/airstrings.cpp
  src/widget/air/airstrings.h
  src/widget/air/airstyle.cpp
  src/widget/air/airstyle.h
  src/widget/air/airtextpreview.cpp
  src/widget/air/airtextpreview.h
  src/widget/air/airthemecards.cpp
  src/widget/air/airthemecards.h
  # KHANDAQ (task 16, stage 3): the chat wallpaper drawn, and its page of Settings.
  src/widget/air/airwallpaperlayer.cpp
  src/widget/air/airwallpaperlayer.h
  src/widget/air/airwallpaperpage.cpp
  src/widget/air/airwallpaperpage.h
  src/widget/air/airtokens.h
  src/widget/air/airtray.cpp
  src/widget/air/airtray.h
  src/widget/air/airvoicerecorder.cpp
  src/widget/air/airvoicerecorder.h
  src/widget/air/airwidgets.cpp
  src/widget/air/airwidgets.h
  src/widget/air/airwraplabel.cpp
  src/widget/air/airwraplabel.h
  src/widget/air/airyou.cpp
  src/widget/air/airyou.h
  src/platform/systemappearance.h
  src/widget/categorywidget.cpp
  src/widget/categorywidget.h
  src/widget/chatformheader.cpp
  src/widget/chatformheader.h
  src/widget/circlewidget.cpp
  src/widget/circlewidget.h
  src/widget/contentdialog.cpp
  src/widget/contentdialog.h
  src/widget/contentdialogmanager.cpp
  src/widget/contentdialogmanager.h
  src/widget/contentlayout.cpp
  src/widget/contentlayout.h
  src/widget/emoticonswidget.cpp
  src/widget/emoticonswidget.h
  src/widget/flowlayout.cpp
  src/widget/flowlayout.h
  src/widget/imagepreviewwidget.h
  src/widget/imagepreviewwidget.cpp
  src/widget/screenrateanimationdriver.cpp
  src/widget/screenrateanimationdriver.h
  src/widget/searchform.cpp
  src/widget/searchform.h
  src/widget/searchtypes.h
  src/widget/form/addfriendform.cpp
  src/widget/form/addfriendform.h
  src/widget/form/chatform.cpp
  src/widget/form/chatform.h
  src/widget/form/filesform.cpp
  src/widget/form/filesform.h
  src/widget/form/genericchatform.cpp
  src/widget/form/genericchatform.h
  src/widget/form/genericchatformmenu.cpp
  src/widget/form/genericchatformrecord.cpp
  src/widget/form/groupchatform.cpp
  src/widget/form/groupchatform.h
  src/widget/form/loadhistorydialog.cpp
  src/widget/form/loadhistorydialog.h
  src/widget/form/notesform.cpp
  src/widget/form/notesform.h
  src/widget/form/searchsettingsform.cpp
  src/widget/form/searchsettingsform.h
  src/widget/form/setpassworddialog.cpp
  src/widget/form/setpassworddialog.h
  src/widget/form/settings/avform.cpp
  src/widget/form/settings/avform.h
  src/widget/form/settings/genericsettings.cpp
  src/widget/form/settings/genericsettings.h
  src/widget/form/settings/verticalonlyscroller.cpp
  src/widget/form/settings/verticalonlyscroller.h
  src/widget/form/tabcompleter.cpp
  src/widget/form/tabcompleter.h
  src/widget/friendlistlayout.cpp
  src/widget/friendlistlayout.h
  src/widget/friendlistwidget.cpp
  src/widget/friendlistwidget.h
  src/widget/friendwidget.cpp
  src/widget/friendwidget.h
  src/widget/genericchatitemlayout.cpp
  src/widget/genericchatitemlayout.h
  src/widget/genericchatitemwidget.cpp
  src/widget/genericchatitemwidget.h
  src/widget/genericchatroomwidget.cpp
  src/widget/genericchatroomwidget.h
  src/widget/groupwidget.cpp
  src/widget/groupwidget.h
  src/widget/loginscreen.cpp
  src/widget/loginscreen.h
  src/widget/maskablepixmapwidget.cpp
  src/widget/maskablepixmapwidget.h
  src/widget/notificationedgewidget.cpp
  src/widget/notificationedgewidget.h
  src/widget/notificationscrollarea.cpp
  src/widget/notificationscrollarea.h
  src/widget/passwordedit.cpp
  src/widget/passwordedit.h
  src/widget/qrwidget.cpp
  src/widget/qrwidget.h
  src/widget/splitterrestorer.cpp
  src/widget/splitterrestorer.h
  src/widget/style.cpp
  src/widget/style.h
  src/widget/tool/activatedialog.cpp
  src/widget/tool/activatedialog.h
  src/widget/tool/adjustingscrollarea.cpp
  src/widget/tool/adjustingscrollarea.h
  src/widget/tool/imessageboxmanager.h
  src/widget/tool/imessageboxmanager.cpp
  src/widget/tool/messageboxmanager.cpp
  src/widget/tool/messageboxmanager.h
  src/widget/tool/imageviewerwidget.cpp
  src/widget/tool/imageviewerwidget.h
  src/widget/tool/chatquotepreview.cpp
  src/widget/tool/chatquotepreview.h
  src/widget/tool/chattextedit.cpp
  src/widget/tool/chattextedit.h
  src/widget/tool/croppinglabel.cpp
  src/widget/tool/croppinglabel.h
  src/widget/tool/flyoutoverlaywidget.cpp
  src/widget/tool/flyoutoverlaywidget.h
  src/widget/tool/identicon.cpp
  src/widget/tool/identicon.h
  src/widget/tool/movablewidget.cpp
  src/widget/tool/movablewidget.h
  src/widget/tool/recursivesignalblocker.cpp
  src/widget/tool/recursivesignalblocker.h
  src/widget/tool/removechatdialog.cpp
  src/widget/tool/removechatdialog.h
  src/widget/tool/screengrabberchooserrectitem.cpp
  src/widget/tool/screengrabberchooserrectitem.h
  src/widget/tool/screengrabberoverlayitem.cpp
  src/widget/tool/screengrabberoverlayitem.h
  src/widget/tool/screenshotgrabber.cpp
  src/widget/tool/screenshotgrabber.h
  src/widget/tool/toolboxgraphicsitem.cpp
  src/widget/tool/toolboxgraphicsitem.h
  src/widget/translator.cpp
  src/widget/translator.h
  src/widget/trayicons.cpp
  src/widget/trayicons.h
  src/widget/windowticker.cpp
  src/widget/windowticker.h
  src/widget/widget.cpp
  src/widget/widget.h
)

if (${CMAKE_SYSTEM_NAME} MATCHES "Windows")
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/camera/directshow.cpp
    src/platform/camera/directshow.h
  )

  set(${PROJECT_NAME}_RESOURCES ${${PROJECT_NAME}_RESOURCES}
    windows/qtox.rc
  )
elseif (${CMAKE_SYSTEM_NAME} MATCHES "Linux" OR ${CMAKE_SYSTEM_NAME} MATCHES "FreeBSD")
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/camera/v4l2.cpp
    src/platform/camera/v4l2.h
  )
endif()

if (UNIX)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/posixsignalnotifier.cpp
    src/platform/posixsignalnotifier.h
  )
endif()

if (PLATFORM_EXTENSIONS)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/autorun.h
    src/platform/capslock.h
    src/platform/timer.h
  )
  if (WIN32)
    set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
      src/platform/autorun_win.cpp
      src/platform/capslock_win.cpp
      src/platform/timer_win.cpp
    )
  elseif (${X11_EXT})
    set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
      src/platform/autorun_xdg.cpp
      src/platform/capslock_x11.cpp
      src/platform/timer_x11.cpp
      src/platform/x11_display.cpp
    )
  elseif (${APPLE_EXT})
    set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
      src/platform/autorun_osx.cpp
      src/platform/capslock_osx.cpp
      src/platform/timer_osx.cpp
    )
  endif()
endif()

add_definitions(-DQT_MESSAGELOGCONTEXT=1)

# Light or dark, and less motion: asked of the system the client runs on.
if(APPLE)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/systemappearance_osx.mm)
else()
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/systemappearance.cpp)
endif()

# The microphone and the camera before a call: macOS asks the person, elsewhere access is given.
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/mediaaccess.cpp
  src/platform/mediaaccess.h
  src/platform/traynotify.cpp
  src/platform/traynotify.h)

# The interface size, read before the application object is made, and Restart for it.
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/apprestart.cpp
  src/platform/apprestart.h
  src/platform/interfacescale.cpp
  src/platform/interfacescale.h)
if(APPLE)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/mediaaccess_osx.mm)
endif()

# KHANDAQ (beta ideas 2026-11-20): a tox: link or a profile file macOS asks the app to open comes
# as an event, not as an argument; AppManager sets the router on macOS only.
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/fileopenrouter.cpp
  src/platform/fileopenrouter.h)
# KHANDAQ (parity SYS-01): Khandaq in the Send to menu of Windows; elsewhere it says there is none.
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/sendto.cpp
  src/platform/sendto.h)

# Tox keeps its connections while the window is hidden or covered: macOS puts no App Nap on it.
if(APPLE)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/appnap.h
    src/platform/appnap_osx.mm)
endif()

# KHANDAQ (task 18, D2): the clocks of the lock's wrong tries (src/platform/bootclock.h).
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/bootclock.cpp
  src/platform/bootclock.h)

# KHANDAQ (task 18, D2 and D3): the lock over the main window and the app's other windows, and when it comes.
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/model/autolock.cpp
  src/model/autolock.h
  src/widget/lockcover.cpp
  src/widget/lockcover.h)

# KHANDAQ (task 18, D11): Block screenshots, where the system lets an app keep its windows out of
# captures (src/platform/capture.h).
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/capture.h
  src/widget/captureguard.cpp
  src/widget/captureguard.h)
if(APPLE)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/capture_osx.mm)
elseif(WIN32)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/capture_win.cpp)
else()
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/capture_other.cpp)
endif()

# KHANDAQ (CALL-04, 13.12.2026): the small window of a call kept over other programs
# (src/platform/callwindow.h); macOS needs more than Qt's flags.
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/callwindow.h)
if(APPLE)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/callwindow_osx.mm)
elseif(WIN32)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/callwindow_win.cpp)
else()
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/callwindow_other.cpp)
endif()

# KHANDAQ (SET-05): the ground and the title bar of a window in the app's theme from its first frame
# (src/platform/nativeframe.h); only Windows draws them in its own colours.
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/nativeframe.cpp
  src/platform/nativeframe.h
  src/widget/nativeframeguard.cpp
  src/widget/nativeframeguard.h)
if(WIN32)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/nativeframe_win.cpp)
else()
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/nativeframe_other.cpp)
endif()

# KHANDAQ (task 16, stage 3, part 3): the folder of a profile's photos out of the system's backups; only macOS has a
# mark (Time Machine's, CoreServices).
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/backupexclusion.h)
if(APPLE)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/backupexclusion_osx.mm)
else()
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/backupexclusion.cpp)
endif()

# KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 22): the system says when the computer woke; on
# Linux through logind, with Qt5DBus (cmake/Dependencies.cmake), and nothing without it.
set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
  src/platform/sleepwatch.h)
if(APPLE)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/sleepwatch_osx.mm)
elseif(WIN32)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/sleepwatch_win.cpp)
else()
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/sleepwatch_linux.cpp)
endif()

if(KHANDAQ_SCREENSHOT_HOOK)
  add_definitions(-DKHANDAQ_SCREENSHOT_HOOK=1)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/widget/air/airframeprobe.cpp
    src/widget/air/airframeprobe.h
    src/widget/air/airwalk.cpp
    src/widget/air/airwalk.h)
  message(STATUS "screenshot hook ENABLED (test builds only)")
endif()

if(AVFOUNDATION_FOUND)
  set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
    src/platform/camera/avfoundation.mm
    src/platform/camera/avfoundation.h)
endif()

if(SPACES)
  add_definitions(-DKHANDAQ_SPACES=1)
  message(STATUS "the second space is offered (task 18, S2)")
else()
  add_definitions(-DKHANDAQ_SPACES=0)
endif()

# KHANDAQ (NOT-03, docs/WAKE.md 5.10): the push relay's signing secret, taken from the environment of the configure
# step only and written into a header of the build folder. It is never a cache variable, never on a command line and
# never printed; without it the wakes go unsigned, as the relay takes them while it is not enforcing.
set(KHANDAQ_PUSH_SECRET_LITERAL "")
if(NOT "$ENV{KHANDAQ_PUSH_AUTH_SECRET}" STREQUAL "")
  if(NOT "$ENV{KHANDAQ_PUSH_AUTH_SECRET}" MATCHES "^[0-9A-Za-z]+$")
    message(FATAL_ERROR "KHANDAQ_PUSH_AUTH_SECRET holds something other than letters and digits")
  endif()
  set(KHANDAQ_PUSH_SECRET_LITERAL "$ENV{KHANDAQ_PUSH_AUTH_SECRET}")
  message(STATUS "wakes of the push relay: signed")
else()
  message(STATUS "wakes of the push relay: unsigned (no KHANDAQ_PUSH_AUTH_SECRET)")
endif()
configure_file(src/net/wakesecret.h.in "${CMAKE_BINARY_DIR}/generated/khandaq/wakesecret.h" @ONLY)
unset(KHANDAQ_PUSH_SECRET_LITERAL)

# The update sources are always built, and tested; UPDATE_CHECK says whether the app uses them.
if(${UPDATE_CHECK})
    add_definitions(-DUPDATE_CHECK_ENABLED=1)
    message(STATUS "using update check")
else()
    add_definitions(-DUPDATE_CHECK_ENABLED=0)
    message(STATUS "NOT using update check")
endif()

if(UPDATE_CHECK_QA)
    if(NOT UPDATE_CHECK_QA_KEY OR NOT EXISTS "${UPDATE_CHECK_QA_KEY}")
        message(FATAL_ERROR "UPDATE_CHECK_QA needs UPDATE_CHECK_QA_KEY, the .pub file of a test key")
    endif()
    file(READ "${UPDATE_CHECK_QA_KEY}" UPDATE_CHECK_QA_KEY_LINE)
    if(NOT UPDATE_CHECK_QA_KEY_LINE MATCHES "^ssh-ed25519 (AAAAC3NzaC1lZDI1NTE5[A-Za-z0-9+/]+=*)")
        message(FATAL_ERROR "UPDATE_CHECK_QA_KEY is not an OpenSSH Ed25519 public key")
    endif()
    add_definitions(-DUPDATE_CHECK_QA=1 -DUPDATE_CHECK_QA_KEY="${CMAKE_MATCH_1}")
    message(WARNING "UPDATE_CHECK_QA is on: a QA build, which must never be released")
else()
    add_definitions(-DUPDATE_CHECK_QA=0)
endif()

if (${DESKTOP_NOTIFICATIONS})
    add_definitions(-DDESKTOP_NOTIFICATIONS=1)
    set(${PROJECT_NAME}_SOURCES ${${PROJECT_NAME}_SOURCES}
        src/platform/desktop_notifications/desktopnotify.cpp
        src/platform/desktop_notifications/desktopnotify.h)
    message(STATUS "using desktop notifications")
else()
    add_definitions(-DDESKTOP_NOTIFICATIONS=0)
    message(STATUS "not using desktop notifications")
endif()

if (MINGW)
  STRING(TOLOWER "${CMAKE_BUILD_TYPE}" CMAKE_BUILD_TYPE_LOWER)
  if (CMAKE_BUILD_TYPE_LOWER MATCHES debug)
    # Allows wine to display source code file names and line numbers on crash in its backtrace
    set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -gdwarf-2")
  endif()
endif()

# the compiler flags for compiling C sources
MESSAGE( STATUS "CMAKE_C_FLAGS: " ${CMAKE_C_FLAGS} )

# the compiler flags for compiling C++ sources
MESSAGE( STATUS "CMAKE_CXX_FLAGS: " ${CMAKE_CXX_FLAGS} )

# Interface library to propagate code coverage flags if enabled
add_library(coverage_config INTERFACE)
option(CODE_COVERAGE "Enable coverage reporting" OFF)
if (CODE_COVERAGE AND CMAKE_CXX_COMPILER_ID MATCHES "GNU|Clang")
  target_compile_options(coverage_config INTERFACE -O0 -g --coverage)
  if(CMAKE_VERSION VERSION_GREATER_EQUAL 3.13)
    target_link_options(coverage_config INTERFACE --coverage)
  else()
    target_link_libraries(coverage_config INTERFACE --coverage)
  endif()
endif()

link_libraries(coverage_config)

add_subdirectory(util)
add_subdirectory(audio)
add_subdirectory(translations)
add_subdirectory(cmake/warnings)
add_subdirectory(third_party/quirc)

add_library(${PROJECT_NAME}_static
  STATIC
  ${${PROJECT_NAME}_FORMS}
  ${${PROJECT_NAME}_SOURCES})
target_link_libraries(${PROJECT_NAME}_static
  ${CMAKE_REQUIRED_LIBRARIES}
  ${ALL_LIBRARIES}
  coverage_config)

# KHANDAQ (NOT-03): khandaq/wakesecret.h, made above.
target_include_directories(${PROJECT_NAME}_static PRIVATE "${CMAKE_BINARY_DIR}/generated")
target_link_libraries(${PROJECT_NAME}_static qtox::warnings)
target_link_libraries(${PROJECT_NAME}_static util_library)
target_link_libraries(${PROJECT_NAME}_static audio_library)
target_link_libraries(${PROJECT_NAME}_static translations_library)
target_link_libraries(${PROJECT_NAME}_static quirc)

if(APPLE)
  find_library(KHANDAQ_SECURITY_FRAMEWORK Security REQUIRED)
  find_library(KHANDAQ_APPKIT_FRAMEWORK AppKit REQUIRED)
  # KHANDAQ (task 16, stage 3, part 3): CSBackupSetItemExcluded (src/platform/backupexclusion_osx.mm).
  find_library(KHANDAQ_CORESERVICES_FRAMEWORK CoreServices REQUIRED)
  target_link_libraries(${PROJECT_NAME}_static ${KHANDAQ_SECURITY_FRAMEWORK}
    ${KHANDAQ_APPKIT_FRAMEWORK} ${KHANDAQ_CORESERVICES_FRAMEWORK})
endif()
if(WIN32)
  # shell32: ShellExecuteExW, which starts the update installer with elevation.
  # KHANDAQ (task 18, D1): crypt32 for DPAPI, the binding of the lock vault (src/persistence/lockvault.cpp).
  # KHANDAQ (parity SYS-01): ole32 and uuid for the shortcut of the Send to menu (src/platform/sendto.cpp).
  target_link_libraries(${PROJECT_NAME}_static advapi32 crypt32 shell32 ole32 uuid)
endif()

add_executable(${PROJECT_NAME}
  WIN32
  MACOSX_BUNDLE
  ${${PROJECT_NAME}_RESOURCES}
  ${SMILEY_RESOURCES}
  src/main.cpp)
target_link_libraries(${PROJECT_NAME}
  ${PROJECT_NAME}_static
  ${CMAKE_REQUIRED_LIBRARIES}
  ${ALL_LIBRARIES})

include(Testing)
include(Installation)

if (DEFINED ENV{IN_NIX_SHELL})
  # the qtox binary must be "wrapped" to find the Qt platform plugin
  # and other dependencies at runtime
  add_custom_command(
    TARGET ${PROJECT_NAME}
    POST_BUILD
    COMMAND nix-shell --run "wrapQtApp ${PROJECT_NAME}")
endif()
