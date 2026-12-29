/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "airstrings.h"

#include "src/model/names/namerules.h"
#include "src/persistence/emojishown.h"
#include "src/model/air/airautodelete.h"
#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airsounds.h"
#include "src/model/air/airvideomessage.h"
#include "src/widget/translator.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QDebug>
#include <QGuiApplication>
#include <QTimeZone>
#include <QTranslator>

#include <algorithm>
#include <cmath>

// The plural marker came with Qt 5.15; Qt 5.12 builds get the same expansion. lupdate goes by the
// name, so refresh the .ts files with lupdate 5.15 or later, or the plural forms drop out.
#ifndef QT_TRANSLATE_N_NOOP3
#define QT_TRANSLATE_N_NOOP3(scope, x, comment) {x, comment}
#endif

namespace AirStrings {

namespace {
struct Message
{
    const char* source;
    const char* comment;
};

struct Source
{
    // A constructor rather than an aggregate with a missing last field, which GCC's
    // -Wmissing-field-initializers reports for every line of the table.
    constexpr Source(Text id_, Message message_, bool numerus_ = false)
        : id{id_}
        , message(message_)
        , numerus{numerus_}
    {
    }

    Text id;
    Message message;
    /** The source has %n and comes in plural forms (QT_TRANSLATE_N_NOOP3). */
    bool numerus;
};

// clang-format off
const Source sources[] = {
    {Text::You, QT_TRANSLATE_NOOP3("Air", "You", "accessible name of your own block at the top")},
    {Text::YouHint, QT_TRANSLATE_NOOP3("Air", "Opens your profile", "tooltip of your own block")},
    {Text::StatusMenu, QT_TRANSLATE_NOOP3("Air", "Status", "button that opens the online, away, busy menu")},
    {Text::NetDirect, QT_TRANSLATE_NOOP3("Air", "online, direct", "own node: connected over UDP")},
    {Text::NetRelay, QT_TRANSLATE_NOOP3("Air", "online, via a relay", "own node: connected through a TCP relay")},
    {Text::NetConnecting, QT_TRANSLATE_NOOP3("Air", "connecting", "own node or a contact: the link is being set up")},
    {Text::NetOffline, QT_TRANSLATE_NOOP3("Air", "no network: messages wait", "own node: the device has no network")},
    {Text::NetHint, QT_TRANSLATE_NOOP3("Air", "Opens the state of the network", "tooltip of the line under your name")},
    {Text::NoNetworkTitle,
     QT_TRANSLATE_NOOP3("Air", "No network",
                        "band at the top of the window: the computer has had no network for 3 "
                        "seconds")},
    {Text::NoNetworkNote,
     QT_TRANSLATE_NOOP3("Air",
                        "Messages and files will wait and go on their own once you're back "
                        "online.",
                        "band at the top of the window, after No network")},
    {Text::NoNetworkConnecting,
     QT_TRANSLATE_NOOP3("Air", "Connecting",
                        "band at the top of the window: the network is back and the app is "
                        "getting online")},
    {Text::NoNetworkBack,
     QT_TRANSLATE_NOOP3("Air", "Back online",
                        "band at the top of the window, for a moment before it goes: the app is "
                        "online again")},
    {Text::UpdateAvailable, QT_TRANSLATE_NOOP3("Air", "Khandaq %1 is available", "update band at the top of the window: a newer version is out; %1 is its number")},
    {Text::UpdateDownloaded, QT_TRANSLATE_NOOP3("Air", "Khandaq %1 is downloaded", "update band at the top of the window: the checked file waits to be installed by hand; %1 is the version")},
    {Text::UpdateInstall, QT_TRANSLATE_NOOP3("Air", "Update", "update band at the top of the window and Settings, About: button that downloads and installs the new version")},
    {Text::UpdateNotes, QT_TRANSLATE_NOOP3("Air", "What's new", "update band at the top of the window: button that opens the release notes")},
    {Text::UpdateHide, QT_TRANSLATE_NOOP3("Air", "Hide until the next start", "update band at the top of the window: tooltip of the cross")},
    {Text::UpdateDownloading, QT_TRANSLATE_NOOP3("Air", "Downloading: %1%", "update band at the top of the window: %1 is how much has come, in percent")},
    {Text::UpdatePreparing, QT_TRANSLATE_NOOP3("Air", "Preparing the update", "update band at the top of the window: the download is checked and being unpacked")},
    {Text::UpdateRestarting, QT_TRANSLATE_NOOP3("Air", "Restarting", "update band at the top of the window: Khandaq quits so the new version takes its place")},
    {Text::UpdateFailedDownload, QT_TRANSLATE_NOOP3("Air", "The download did not finish", "update band at the top of the window: error")},
    {Text::UpdateFailedIntegrity, QT_TRANSLATE_NOOP3("Air", "The file did not pass the check and was deleted", "update band at the top of the window: error, the download is not the signed release")},
    {Text::UpdateFailedUnpack, QT_TRANSLATE_NOOP3("Air", "The update could not be unpacked", "update band at the top of the window: error")},
    {Text::UpdateFailedDeclined, QT_TRANSLATE_NOOP3("Air", "Not installed: permission was not given", "update band at the top of the window: Windows asked for permission to install and it was refused")},
    {Text::UpdateFailedStart, QT_TRANSLATE_NOOP3("Air", "The update could not start", "update band at the top of the window: error")},
    {Text::UpdateManualDeb, QT_TRANSLATE_NOOP3("Air", "Install it with this command: %1", "update band at the top of the window: Linux package; %1 is the command")},
    {Text::UpdateManualFile, QT_TRANSLATE_NOOP3("Air", "Quit Khandaq and put the new version in place of this one", "update band at the top of the window: this copy cannot be replaced by Khandaq itself")},
    {Text::UpdateNoteIntro,
     QT_TRANSLATE_NOOP3("Air",
                        "Khandaq could not finish the update. Nothing was deleted, but some of "
                        "your files may not be back in place: your settings (khandaq.ini) and "
                        "the profiles folder, which holds your profiles. Look for them in these "
                        "folders:",
                        "text file Khandaq opens when an update of a portable Windows folder "
                        "could not put everything back; the folders follow, one a line")},
    {Text::UpdateNoteAction,
     QT_TRANSLATE_NOOP3("Air",
                        "Close Khandaq, move them into the folder you start Khandaq from, and "
                        "start it again.",
                        "text file Khandaq opens when an update of a portable Windows folder "
                        "could not put everything back: the last line, after the folders")},
    {Text::UpdateTitle, QT_TRANSLATE_NOOP3("Air", "A new update is available", "update window: title of a regular update")},
    {Text::UpdateTitleImportant, QT_TRANSLATE_NOOP3("Air", "An important update is available", "update window: title of an important update")},
    {Text::UpdateTitleRequired, QT_TRANSLATE_NOOP3("Air", "Update Khandaq to continue", "update window over the whole app: this version must be updated, for a reason the next line says")},
    {Text::UpdateCurrent, QT_TRANSLATE_NOOP3("Air", "Your version: %1", "update window: %1 is the version running now")},
    {Text::UpdateNew, QT_TRANSLATE_NOOP3("Air", "New version: %1", "update window: %1 is the version on offer")},
    {Text::UpdateMore, QT_TRANSLATE_NOOP3("Air", "More on khandaq.org", "update window: link to the release notes on the site")},
    {Text::UpdateLater, QT_TRANSLATE_NOOP3("Air", "Later", "update window and update band: button and tooltip of the cross; the window comes back after a while")},
    {Text::UpdateReasonSecurity, QT_TRANSLATE_NOOP3("Air", "This version has a serious security problem. Update to keep your conversations safe.", "update window over the whole app: why this version must be updated")},
    {Text::UpdateReasonCompatibility, QT_TRANSLATE_NOOP3("Air", "This version no longer works with current versions of Khandaq. Update to stay in touch.", "update window over the whole app: why this version must be updated")},
    {Text::UpdateBusy, QT_TRANSLATE_NOOP3("Air", "You can update when the call, the voice recording or the file transfer ends.", "update window: Update is off while one of these runs")},
    {Text::UpdateWaiting, QT_TRANSLATE_NOOP3("Air", "The update installs when the call, the voice recording or the file transfer ends", "update band at the top of the window and update window: Update was pressed and the update waits")},
    {Text::UpdateContinue, QT_TRANSLATE_NOOP3("Air", "Continue for now", "update window over the whole app: button after the update failed; the window comes back at the next start")},
    {Text::UpdateInstalling, QT_TRANSLATE_NOOP3("Air", "Installing the update", "update band at the top of the window: the Linux package manager installs the new version")},
    {Text::UpdateAdminPrompt, QT_TRANSLATE_NOOP3("Air", "Khandaq wants to update to version %1.", "the password dialog of macOS: Khandaq asks an administrator to let it put the new version in place; macOS adds its own line about the password; %1 is the version")},
    {Text::UpdateFailedInstall, QT_TRANSLATE_NOOP3("Air", "The update was not installed", "update band at the top of the window: error, the Linux package manager did not install the package")},
    {Text::NameBandTitle, QT_TRANSLATE_NOOP3("Air", "Your name contains characters that are not allowed", "band at the top of the window: your name, or your name in a group, was set before the name rules and breaks them; as on the phones")},
    {Text::NameBandFix, QT_TRANSLATE_NOOP3("Air", "Fix", "name band: button that opens the field of the name with a corrected name to save")},
    {Text::CommandPlaceholder, QT_TRANSLATE_NOOP3("Air", "Find a chat or paste an ID", "placeholder of the command line")},
    {Text::CommandKeyHint, QT_TRANSLATE_NOOP3("Air", "Press / to search", "tooltip of the key hint in the command line")},
    {Text::NewContact, QT_TRANSLATE_NOOP3("Air", "New contact", "button and empty state action")},
    {Text::Groups, QT_TRANSLATE_NOOP3("Air", "Groups", "button that opens creating and joining groups")},
    {Text::FileTransfers, QT_TRANSLATE_NOOP3("Air", "File transfers", "button that opens the list of file transfers")},
    {Text::Favorites, QT_TRANSLATE_NOOP3("Air", "Favorites", "filter button with a bookmark")},
    {Text::Settings, QT_TRANSLATE_NOOP3("Air", "Settings", "button that opens the settings")},
    {Text::FilterRequests, QT_TRANSLATE_NOOP3("Air", "Requests", "filter pill")},
    {Text::FilterTransit, QT_TRANSLATE_NOOP3("Air", "In transit", "filter pill: messages still on their way")},
    {Text::SectionLive, QT_TRANSLATE_NOOP3("Air", "Online now", "list section")},
    {Text::SectionAway, QT_TRANSLATE_NOOP3("Air", "Offline", "list section")},
    {Text::SectionSaved, QT_TRANSLATE_NOOP3("Air", "Just for you", "list section of saved messages")},
    {Text::SectionMessages, QT_TRANSLATE_NOOP3("Air", "Messages", "list section of message search results")},
    {Text::RequestTag, QT_TRANSLATE_NOOP3("Air", "Incoming request", "label of a friend request card")},
    {Text::RequestKey, QT_TRANSLATE_NOOP3("Air", "key %1. You will see the name once you accept the request", "%1 is the start of the public key")},
    {Text::RequestAccept, QT_TRANSLATE_NOOP3("Air", "Accept", "friend request card button")},
    {Text::RequestDecline, QT_TRANSLATE_NOOP3("Air", "Decline", "friend request card button")},
    {Text::ReachLive, QT_TRANSLATE_NOOP3("Air", "online", "contact reach mark")},
    {Text::ReachRelay, QT_TRANSLATE_NOOP3("Air", "via a relay", "contact reach mark: online, connected through a TCP relay; short, it shares the line with the name")},
    {Text::ReachPending, QT_TRANSLATE_NOOP3("Air", "waiting for reply", "contact reach mark: our request is not answered yet")},
    {Text::ReachConnecting, QT_TRANSLATE_NOOP3("Air", "connecting", "own node or a contact: the link is being set up")},
    {Text::ReachGroupOnline, QT_TRANSLATE_NOOP3("Air", "%1 online", "group reach mark: %1 members online")},
    {Text::ReachGroupNone, QT_TRANSLATE_NOOP3("Air", "nobody online", "group reach mark")},
    {Text::ReachJustNow, QT_TRANSLATE_NOOP3("Air", "just now", "contact last seen")},
    // KHANDAQ (task 25): counts, so a language whose words change with the number says so ("dak. 1 iliyopita",
    // "dak. 5 zilizopita"), as the phones' plurals do.
    {Text::ReachMinutes, QT_TRANSLATE_N_NOOP3("Air", "%n min ago", "contact last seen"), true},
    {Text::ReachHours, QT_TRANSLATE_N_NOOP3("Air", "%n h ago", "contact last seen"), true},
    {Text::ReachDays, QT_TRANSLATE_N_NOOP3("Air", "%n d ago", "contact last seen"), true},
    {Text::ReachLongAgo, QT_TRANSLATE_NOOP3("Air", "a while ago", "contact last seen a week or more ago")},
    {Text::DeliveryTransit, QT_TRANSLATE_NOOP3("Air", "in transit", "state of our last message")},
    {Text::DeliverySent, QT_TRANSLATE_NOOP3("Air", "sent", "state of our last message")},
    {Text::DeliveryDelivered, QT_TRANSLATE_NOOP3("Air", "delivered", "state of our last message")},
    {Text::DeliverySeen, QT_TRANSLATE_NOOP3("Air", "seen", "state of our last message: the person has read it")},
    {Text::DeliveryFailed, QT_TRANSLATE_NOOP3("Air", "not sent", "state of our last message: it broke")},
    {Text::TransitFlag, QT_TRANSLATE_NOOP3("Air", "%1 in transit", "row flag: %1 messages on their way")},
    {Text::UnreadCount, QT_TRANSLATE_NOOP3("Air", "unread: %1", "accessible text of the unread badge")},
    {Text::Mentioned, QT_TRANSLATE_NOOP3("Air", "You were mentioned", "accessible text of the @ flag")},
    {Text::MentionsYou, QT_TRANSLATE_NOOP3("Air", "Mentions you", "what a screen reader says of a group message that mentions you")},
    {Text::NewReactionsCount, QT_TRANSLATE_NOOP3("Air", "new reactions: %1", "accessible text of the reaction mark of a chat row: how many reactions to your messages you have not seen; as air_badge_reactions on the phones")},
    {Text::MentionsCount, QT_TRANSLATE_NOOP3("Air", "mentions of you: %1", "accessible text of the @ mark of a group row: how many mentions of you you have not seen; as air_badge_mentions on the phones")},
    {Text::NextMention, QT_TRANSLATE_NOOP3("Air", "Next mention, %1", "the round @ button over the foot of a group chat: goes to the next mention of you not seen yet; %1 is how many are left; what a screen reader says for it, and its tooltip")},
    {Text::NextReaction, QT_TRANSLATE_NOOP3("Air", "Next reaction, %1", "the round button with an emoji over the foot of a chat: goes to the next of your messages with reactions not seen yet; %1 is how many are left; what a screen reader says for it, and its tooltip")},
    {Text::MarkAllRead, QT_TRANSLATE_NOOP3("Air", "Mark all as read", "the only item of the menu of the @ button and of the reaction button of a chat: clears that mark without going through the messages")},
    {Text::TranscriptName, QT_TRANSLATE_NOOP3("Air", "Messages", "what a screen reader calls the list of messages of a conversation")},
    {Text::TranscriptUnread, QT_TRANSLATE_NOOP3("Air", "Unread messages", "conversation: the line over the first message that came while it was not open; it opens there")},
    {Text::HintRequestSent, QT_TRANSLATE_NOOP3("Air", "request sent", "row hint of a contact who has not answered yet")},
    {Text::HintNoMessages, QT_TRANSLATE_NOOP3("Air", "no messages yet", "row hint of a conversation without messages")},
    {Text::PreviewNoWords, QT_TRANSLATE_NOOP3("Air", "Message", "row preview of a message whose text shows no word, such as one of spaces only; as chat_list_preview_empty on the phones")},
    {Text::Typing, QT_TRANSLATE_NOOP3("Air", "typing", "row preview while the contact types")},
    {Text::DraftPreview, QT_TRANSLATE_NOOP3("Air", "Draft: %1", "row preview of words typed in the conversation and not sent; %1 is the words")},
    {Text::FileMessage, QT_TRANSLATE_NOOP3("Air", "File: %1", "row preview of a file, %1 is the file name")},
    {Text::RowActions, QT_TRANSLATE_NOOP3("Air", "Actions", "button that opens the menu of a row")},
    {Text::AddFavorite, QT_TRANSLATE_NOOP3("Air", "Add to favorites", "row action")},
    {Text::RemoveFavorite, QT_TRANSLATE_NOOP3("Air", "Remove from favorites", "row action")},
    {Text::ContactRemove, QT_TRANSLATE_NOOP3("Air", "Remove contact", "row action: removes the contact from this profile")},
    {Text::ChatPin, QT_TRANSLATE_NOOP3("Air", "Pin", "row action: the chat stands at the top of the list, under Saved Messages")},
    {Text::ChatUnpin, QT_TRANSLATE_NOOP3("Air", "Unpin", "row action: the pinned chat goes back to its place in the list")},
    {Text::ChatPinLimit, QT_TRANSLATE_NOOP3("Air", "You can pin no more than 5 chats", "toast after Pin when five chats are pinned already; Saved Messages and Khandaq Community do not count")},
    {Text::EmptyNothingTitle, QT_TRANSLATE_NOOP3("Air", "Nobody here yet", "empty list")},
    {Text::EmptyNothingBody, QT_TRANSLATE_NOOP3("Air", "Paste a person’s ID into the line at the top or open “New contact”.", "empty list")},
    {Text::EmptyNoMatchTitle, QT_TRANSLATE_NOOP3("Air", "Nothing found", "search found nothing")},
    {Text::EmptyNoMatchBody, QT_TRANSLATE_NOOP3("Air", "No names or messages match. If it is an ID, check that it is complete: 76 characters.", "search found nothing")},
    {Text::EmptyNoRequestsTitle, QT_TRANSLATE_NOOP3("Air", "No requests", "requests filter is empty")},
    {Text::EmptyNoRequestsBody, QT_TRANSLATE_NOOP3("Air", "Incoming requests appear here, and yours that are still waiting for a reply.", "requests filter is empty")},
    {Text::EmptyNoTransitTitle, QT_TRANSLATE_NOOP3("Air", "Everything delivered", "in transit filter is empty")},
    {Text::EmptyNoTransitBody, QT_TRANSLATE_NOOP3("Air", "Messages waiting for someone to come online gather here.", "in transit filter is empty")},
    {Text::EmptyNoFavoritesTitle, QT_TRANSLATE_NOOP3("Air", "No favorites yet", "favorites filter is empty")},
    {Text::EmptyNoFavoritesBody, QT_TRANSLATE_NOOP3("Air", "Mark a chat in its menu and it will be here.", "favorites filter is empty")},
    {Text::EmptyShowAll, QT_TRANSLATE_NOOP3("Air", "Show all chats", "empty state action")},
    {Text::ThemeSystem, QT_TRANSLATE_NOOP3("Air", "Match system", "theme choice")},
    {Text::ThemeLight, QT_TRANSLATE_NOOP3("Air", "Light", "theme choice")},
    {Text::ThemeDark, QT_TRANSLATE_NOOP3("Air", "Dark", "theme choice")},
    {Text::GroupNamePrompt, QT_TRANSLATE_NOOP3("Air", "Group name", "label of the group title dialog")},
    {Text::ChatList, QT_TRANSLATE_NOOP3("Air", "Chats", "accessible name of the list of chats")},
    {Text::DeliverySending, QT_TRANSLATE_NOOP3("Air", "sending", "state of our message: the person is online and it is leaving right now")},
    {Text::ChatSearch, QT_TRANSLATE_NOOP3("Air", "Search the conversation", "button in the conversation header")},
    {Text::ChatSearchCounter, QT_TRANSLATE_NOOP3("Air", "%1 of %2", "the counter of the search in a conversation, beside its up and down buttons: %1 is the place of the message it stands at, counted from the newest found, %2 how many messages it finds; as chat_search_counter_format on iOS")},
    {Text::ChatCall, QT_TRANSLATE_NOOP3("Air", "Call", "accessible name of the audio call button in the conversation header")},
    {Text::ChatVideo, QT_TRANSLATE_NOOP3("Air", "Video call", "accessible name of the video call button in the conversation header")},
    {Text::ChatDossierHint, QT_TRANSLATE_NOOP3("Air", "Opens the dossier: link, notifications, key", "tooltip of the name in the conversation header")},
    {Text::DossierCloseHint, QT_TRANSLATE_NOOP3("Air", "Closes the dossier", "tooltip of the name while the dossier is open")},
    {Text::DayToday, QT_TRANSLATE_NOOP3("Air", "Today", "day mark in the conversation")},
    {Text::DayYesterday, QT_TRANSLATE_NOOP3("Air", "Yesterday", "day mark in the conversation")},
    {Text::PresenceRelay, QT_TRANSLATE_NOOP3("Air", "online, via a relay", "line under the name in the conversation header")},
    {Text::PresencePending, QT_TRANSLATE_NOOP3("Air", "waiting for a reply to the request", "line under the name: our request is not answered yet")},
    {Text::PresenceInGroup, QT_TRANSLATE_NOOP3("Air", "online in «%1»", "line under the name: no link of their own yet, but online in one of our groups; %1 is the group's name")},
    {Text::AwayJustNow, QT_TRANSLATE_NOOP3("Air", "offline for under a minute", "line under the name")},
    {Text::AwayMinutes, QT_TRANSLATE_N_NOOP3("Air", "offline for %n minute(s)", "line under the name"), true},
    {Text::AwayHours, QT_TRANSLATE_N_NOOP3("Air", "offline for %n hour(s)", "line under the name"), true},
    {Text::AwayDays, QT_TRANSLATE_N_NOOP3("Air", "offline for %n day(s)", "line under the name"), true},
    {Text::AwayLong, QT_TRANSLATE_NOOP3("Air", "offline for over a week", "line under the name")},
    {Text::ComposePlaceholder, QT_TRANSLATE_NOOP3("Air", "Message", "placeholder of the message field")},
    {Text::ComposeSend, QT_TRANSLATE_NOOP3("Air", "Send", "button that sends the message")},
    {Text::ComposeSave, QT_TRANSLATE_NOOP3("Air", "Save", "the Send button while the field holds a saved message being edited; as message_edit_save on iOS")},
    {Text::ComposeAttach, QT_TRANSLATE_NOOP3("Air", "Attach a file", "paperclip button of the message field")},
    {Text::ComposeEmoji, QT_TRANSLATE_NOOP3("Air", "Emoji", "button of the message field that opens the emoji")},
    {Text::ComposeVoice, QT_TRANSLATE_NOOP3("Air", "Record a voice message", "microphone button of the message field")},
    {Text::ComposeVoiceCancel, QT_TRANSLATE_NOOP3("Air", "Cancel the voice message", "the cross in place of the paperclip while a voice message is recorded")},
    {Text::ComposeRecording, QT_TRANSLATE_NOOP3("Air", "Recording a voice message", "in place of the message field while a voice message is recorded")},
    {Text::ComposeRecordingPaused, QT_TRANSLATE_NOOP3("Air", "Recording paused", "in place of the message field while the recording of a voice message is paused")},
    {Text::ComposeVoicePause, QT_TRANSLATE_NOOP3("Air", "Pause recording", "button while a voice message is recorded: what the microphone hears is not taken until it goes on")},
    {Text::ComposeVoiceResume, QT_TRANSLATE_NOOP3("Air", "Resume recording", "the same button while the recording of a voice message is paused: it goes on")},
    {Text::ComposeHintSaved, QT_TRANSLATE_NOOP3("Air", "The note stays only on this device", "line under the field of notes to yourself")},
    {Text::ComposeHintSelfConnecting, QT_TRANSLATE_NOOP3("Air", "Waits in transit: the app is connecting. It will go on its own", "line under the message field while our own node looks for the network")},
    {Text::ComposeHintSelfOffline, QT_TRANSLATE_NOOP3("Air", "Waits in transit: this computer has no network. It will go on its own", "line under the message field while the computer has no network")},
    {Text::BytesLeft, QT_TRANSLATE_N_NOOP3("Air", "%n byte(s) left", "length counter under the message field"), true},
    {Text::BytesOverParts, QT_TRANSLATE_N_NOOP3("Air", "%n byte(s) over one message: it goes in parts", "length counter: the text is longer than one message and is sent as several"), true},
    {Text::TrayHead, QT_TRANSLATE_N_NOOP3("Air", "In transit: %n message(s)", "heading of the tray of messages waiting for the person"), true},
    {Text::TrayWait, QT_TRANSLATE_NOOP3("Air", "They go on their own once %1 comes online.", "under the tray heading; %1 is the first name")},
    {Text::TrayWaitWake, QT_TRANSLATE_NOOP3("Air", "They go on their own once %1 comes online. The phone gets a signal with no text and fetches them itself.", "under the tray heading, when a wake goes to their phone (NOT-03); %1 is the first name")},
    {Text::TrayItemHint, QT_TRANSLATE_NOOP3("Air", "You can edit or cancel it until it goes", "tooltip of a message in the tray")},
    {Text::TrayCollapseHint, QT_TRANSLATE_NOOP3("Air", "Collapses the tray", "tooltip of the tray heading while the tray is open")},
    {Text::TrayExpandHint, QT_TRANSLATE_NOOP3("Air", "Shows the messages in transit", "tooltip of the tray heading while the tray is collapsed")},
    {Text::TrayCancel, QT_TRANSLATE_NOOP3("Air", "Cancel sending", "action on a message in the tray or on one not sent")},
    {Text::TrayEdit, QT_TRANSLATE_NOOP3("Air", "Edit", "action on a message in the tray or on one not sent: its text goes back to the field")},
    {Text::FailedRetry, QT_TRANSLATE_NOOP3("Air", "Not sent. Retry", "link beside a message the network gave up on")},
    {Text::FailedRetryHint, QT_TRANSLATE_NOOP3("Air", "Sends the message again", "tooltip of the retry link")},
    {Text::FailedItemHint, QT_TRANSLATE_NOOP3("Air", "Opens actions for the message", "tooltip of a message not sent")},
    {Text::Retry, QT_TRANSLATE_NOOP3("Air", "Retry", "action on a message not sent")},
    {Text::DossierLinkTitle, QT_TRANSLATE_NOOP3("Air", "Link", "dossier section: how this computer reaches the person")},
    {Text::DossierLinkDirect, QT_TRANSLATE_NOOP3("Air", "Direct, with no relay.", "dossier, link section")},
    {Text::DossierLinkRelay, QT_TRANSLATE_NOOP3("Air", "Via a relay. It passes on encrypted messages and cannot see what they say.", "dossier, link section")},
    {Text::DossierLinkNone, QT_TRANSLATE_NOOP3("Air", "No link right now. Messages wait in transit and go on their own.", "dossier, link section")},
    {Text::PathRelay, QT_TRANSLATE_NOOP3("Air", "relay", "label under the middle point of the link picture")},
    {Text::DossierNotificationsTitle, QT_TRANSLATE_NOOP3("Air", "Notifications", "dossier section")},
    {Text::DossierNoWake, QT_TRANSLATE_NOOP3("Air", "This computer does not send the signal with no text: messages reach the person once they open Khandaq.", "dossier, notifications section: the desktop app sends no push signal to the other person's phone")},
    {Text::DossierMute, QT_TRANSLATE_NOOP3("Air", "Mute", "dossier button: no sound or alerts from this conversation")},
    {Text::DossierMutedNote, QT_TRANSLATE_NOOP3("Air", "No sound or alerts from this conversation on this device.", "dossier, notifications section, while muted")},
    {Text::DossierVerifyTitle, QT_TRANSLATE_NOOP3("Air", "Key check", "dossier section and the title of the key check")},
    {Text::DossierNotVerified, QT_TRANSLATE_NOOP3("Air", "The key is not verified.", "dossier, key check section")},
    {Text::DossierVerified, QT_TRANSLATE_NOOP3("Air", "Key verified on %1.", "dossier, key check section; %1 is a date")},
    {Text::DossierVerify, QT_TRANSLATE_NOOP3("Air", "Verify", "dossier button that opens the key check")},
    {Text::DossierUnverify, QT_TRANSLATE_NOOP3("Air", "Undo verification", "dossier button")},
    {Text::VerifyMessage, QT_TRANSLATE_NOOP3("Air", "Ask the other person to read their ID from their profile. If its first 64 characters match the key below, you are talking to the right person.", "key check")},
    {Text::VerifyMatch, QT_TRANSLATE_NOOP3("Air", "It matches", "key check button")},
    {Text::DossierKeyTitle, QT_TRANSLATE_NOOP3("Air", "Key", "dossier section with the public key in groups of four")},
    {Text::DossierCopyKey, QT_TRANSLATE_NOOP3("Air", "Copy key", "dossier button")},
    {Text::DossierKeyCopied, QT_TRANSLATE_NOOP3("Air", "Key copied", "confirmation after copying the key")},
    {Text::DossierIdLater, QT_TRANSLATE_NOOP3("Air", "Their full ID comes when they are online with an up-to-date Khandaq.", "dossier, beside Copy key: the contact's whole ID is not known yet; their Khandaq sends it")},
    {Text::DossierQr, QT_TRANSLATE_NOOP3("Air", "QR code", "dossier button")},
    {Text::QrKeyHeading, QT_TRANSLATE_NOOP3("Air", "Key: %1", "title of the QR code window; %1 is the name")},
    {Text::QrKeySubtitle, QT_TRANSLATE_NOOP3("Air", "Compare it with the ID in their profile: the first 64 characters must match.", "QR code window")},
    {Text::DossierFilesTitle, QT_TRANSLATE_NOOP3("Air", "Files", "dossier section: files of this conversation")},
    {Text::AttachmentsTitle, QT_TRANSLATE_NOOP3("Air", "Attachments", "dossier button and the title of the panel that lists the files, the audio and the voice messages of this conversation")},
    {Text::AttachmentsFiles, QT_TRANSLATE_NOOP3("Air", "Files", "Attachments: the tab of the files that are neither audio nor voice messages")},
    {Text::AttachmentsAudio, QT_TRANSLATE_NOOP3("Air", "Audio", "Attachments: the tab of the audio files")},
    {Text::AttachmentsVoice, QT_TRANSLATE_NOOP3("Air", "Voice", "Attachments: the tab of the voice messages")},
    {Text::AttachmentsEmpty, QT_TRANSLATE_NOOP3("Air", "Nothing here yet", "Attachments: a tab with no files in it")},
    {Text::AttachmentsNotDownloaded, QT_TRANSLATE_NOOP3("Air", "This file has not been downloaded yet.", "Attachments: under a file of theirs that has not come whole")},
    {Text::AttachmentsGone, QT_TRANSLATE_NOOP3("Air", "This file is no longer on this computer.", "Attachments: under a file that was moved or deleted from where it was kept")},
    // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 8): the words of the phones.
    {Text::AttachmentsMedia,
     QT_TRANSLATE_NOOP3("Air", "Photos and videos",
                        "Attachments: the tab of the photos and the videos of this conversation, "
                        "its first")},
    {Text::AttachmentsVoiceMessages,
     QT_TRANSLATE_NOOP3("Air", "Voice messages",
                        "Attachments: the tab of the voice messages and the video messages of "
                        "this conversation")},
    {Text::AttachmentsReadFailed,
     QT_TRANSLATE_NOOP3("Air", "The attachments could not be read.",
                        "Attachments: in place of a tab whose files could not be read; Retry "
                        "under it reads them again")},
    {Text::ShowInChat,
     QT_TRANSLATE_NOOP3("Air", "Show in chat",
                        "Attachments: the menu of a photo, a video, a file or a voice message: "
                        "closes Attachments and brings its message up in the conversation")},
    {Text::MessageNotOnDevice,
     QT_TRANSLATE_NOOP3("Air", "This message is not on this device",
                        "toast after Show in chat of Attachments when the conversation no longer "
                        "holds the message; as chat_reply_target_missing on the phones")},
    {Text::AttachmentMeta, QT_TRANSLATE_NOOP3("Air", "%1, %2 at %3", "Attachments: the line under a file; %1 its size, %2 the date it came, %3 the time")},
    {Text::AttachmentShowInFolder, QT_TRANSLATE_NOOP3("Air", "Show %1 in folder", "Attachments, for a screen reader: the button beside a file; %1 is the file name")},
    {Text::DossierClearHistory, QT_TRANSLATE_NOOP3("Air", "Clear history", "dossier of a person, button under Files, and the verb of its question")},
    {Text::DossierClearHistoryTitle, QT_TRANSLATE_NOOP3("Air", "Clear the history of this chat?", "question before the history of a conversation with a person is cleared")},
    {Text::DossierClearHistoryMessage, QT_TRANSLATE_NOOP3("Air", "The messages are removed from this device only; the other person keeps theirs. The files you saved stay on the disk.", "what clearing the history of a conversation with a person does")},
    {Text::DossierClearHistoryWaiting, QT_TRANSLATE_N_NOOP3("Air", "%n message(s) not sent yet will not be sent.", "after what clearing the history of a conversation does, when messages of ours still wait for the person: they go too, unsent"), true},
    {Text::DossierBlock, QT_TRANSLATE_NOOP3("Air", "Block", "dossier button")},
    {Text::DossierBlockHint, QT_TRANSLATE_NOOP3("Air", "Asks first, then deletes the contact and hides requests from this key", "tooltip of the Block button in the dossier")},
    {Text::BlockTitle, QT_TRANSLATE_NOOP3("Air", "Block %1?", "title of the block confirmation; %1 is the contact's name")},
    {Text::BlockMessage, QT_TRANSLATE_NOOP3("Air", "The contact and the conversation are deleted from this device, and new requests from this key will not be shown.", "block confirmation")},
    {Text::Cancel, QT_TRANSLATE_NOOP3("Air", "Cancel", "dialog button that closes it and changes nothing")},
    {Text::BlockedTitle, QT_TRANSLATE_NOOP3("Air", "Blocked", "settings, privacy: the keys blocked on this device")},
    {Text::BlockedNone, QT_TRANSLATE_NOOP3("Air", "None", "settings, privacy: no key is blocked")},
    {Text::BlockedSectionNote, QT_TRANSLATE_NOOP3("Air", "Requests from blocked keys are not shown. The list is kept on this device only.", "settings, privacy: under the Blocked row")},
    {Text::BlockedEmpty, QT_TRANSLATE_NOOP3("Air", "Keys you block from a contact's dossier appear here.", "settings, privacy: the block list is empty")},
    {Text::BlockedNote, QT_TRANSLATE_NOOP3("Air", "Unblocking does not bring the contact back: that takes a new request.", "settings, privacy: above the blocked keys, under the note of the Blocked row")},
    {Text::Unblock, QT_TRANSLATE_NOOP3("Air", "Unblock", "button beside a blocked key")},
    {Text::KeyUnblocked, QT_TRANSLATE_NOOP3("Air", "Key unblocked", "toast after Unblock")},
    {Text::DossierRemove, QT_TRANSLATE_NOOP3("Air", "Remove", "dossier button that removes the contact")},
    {Text::DossierRemoveTitle, QT_TRANSLATE_NOOP3("Air", "Remove %1 from contacts?", "title of the remove confirmation; %1 is the contact's name")},
    {Text::DossierRemoveMessage, QT_TRANSLATE_NOOP3("Air", "The conversation is deleted from this device. To write to each other again, you will need a new request.", "remove confirmation")},
    {Text::DossierRename, QT_TRANSLATE_NOOP3("Air", "Rename", "dossier button")},
    {Text::SavedTitle, QT_TRANSLATE_NOOP3("Air", "Saved Messages", "title of the notes to yourself")},
    {Text::HintSaved, QT_TRANSLATE_NOOP3("Air", "only on this device", "row hint of the notes to yourself")},
    {Text::NoteDelete, QT_TRANSLATE_NOOP3("Air", "Delete message", "menu action on a message in Saved Messages")},
    {Text::NoteDeleteTitle, QT_TRANSLATE_NOOP3("Air", "Delete this message?", "title of the confirmation before a saved message is deleted")},
    {Text::NoteDeleteMessage, QT_TRANSLATE_NOOP3("Air", "Saved messages are kept only on this device, so it cannot be brought back.", "confirmation before a saved message is deleted")},
    {Text::NoteEdit, QT_TRANSLATE_NOOP3("Air", "Edit message", "menu action on a message in Saved Messages: its words go into the field to be changed")},
    {Text::NoteEditing, QT_TRANSLATE_NOOP3("Air", "Editing", "over the field while a saved message is being edited; as chat_edit_header on Android")},
    {Text::NoteEditCancel, QT_TRANSLATE_NOOP3("Air", "Cancel editing", "the cross over the field while a saved message is being edited: it stays as it was")},
    {Text::EditTooLong, QT_TRANSLATE_NOOP3("Air", "Text too long to edit-sync (max ~1300 bytes)", "an edit of a message of ours with its quote and mentions is over the 1300 bytes one edit carries; the editor stays; as chat_edit_too_long on Android")},
    {Text::EditFailed, QT_TRANSLATE_NOOP3("Air", "Could not edit the message", "Enter or Save on an edit of a message of ours that stopped being ours to edit while the field held it: its 48 hours passed, or it was deleted; nothing goes and the editor closes; as chat_edit_failed on Android")},
    {Text::Delete, QT_TRANSLATE_NOOP3("Air", "Delete", "dialog button that deletes")},
    {Text::SizeBytes, QT_TRANSLATE_NOOP3("Air", "%1 B", "file size in bytes; %1 is the number")},
    {Text::SizeKilobytes, QT_TRANSLATE_NOOP3("Air", "%1 KB", "file size in kilobytes (1 KB is 1000 bytes); %1 is the number")},
    {Text::SizeMegabytes, QT_TRANSLATE_NOOP3("Air", "%1 MB", "file size in megabytes (1 MB is 1000 KB); %1 is the number")},
    {Text::SizeGigabytes, QT_TRANSLATE_NOOP3("Air", "%1 GB", "file size in gigabytes (1 GB is 1000 MB); %1 is the number")},
    {Text::TransferSpeed, QT_TRANSLATE_NOOP3("Air", "%1/s", "how fast a file travels; %1 is a size such as 1.2 MB")},
    {Text::NcIdLabel, QT_TRANSLATE_NOOP3("Air", "Their ID", "new contact: label of the ID field")},
    {Text::NcIdPlaceholder, QT_TRANSLATE_NOOP3("Air", "Paste the ID: 76 characters, digits and letters A to F", "new contact: the empty ID field")},
    {Text::NcRulerKey, QT_TRANSLATE_NOOP3("Air", "key", "new contact: ruler part, the 64 characters of the public key")},
    {Text::NcRulerAntispam, QT_TRANSLATE_NOOP3("Air", "antispam", "new contact: ruler part, the 8 characters of the antispam (nospam)")},
    {Text::NcRulerCheck, QT_TRANSLATE_NOOP3("Air", "check", "new contact: ruler part, the 4 characters of the checksum")},
    {Text::NcRulerPart, QT_TRANSLATE_NOOP3("Air", "%1: %2 of %3", "new contact: a ruler part for screen readers; %1 is its name, %2 how many are typed, %3 how many it takes")},
    {Text::NcVerdictEmpty, QT_TRANSLATE_NOOP3("Air", "Spaces, line breaks and a tox: prefix can stay: the field cleans them up.", "new contact: verdict while the ID field is empty")},
    {Text::NcVerdictLeft, QT_TRANSLATE_N_NOOP3("Air", "%n character(s) left.", "new contact: verdict while the ID is not whole"), true},
    {Text::NcVerdictBad, QT_TRANSLATE_NOOP3("Air", "The check does not match: the ID has a typo or was not copied whole. Copy it again.", "new contact: verdict, the checksum failed")},
    {Text::NcVerdictNotValid, QT_TRANSLATE_NOOP3("Air", "The ID is not valid: it has a typo or was not copied whole.", "new contact: verdict on a whole ID whose check holds but whose key Tox refuses (its last byte 0x80 or more), so the request could not go")},
    {Text::NcVerdictOwn, QT_TRANSLATE_NOOP3("Air", "This is your own ID: you send it to others, you do not add it.", "new contact: verdict")},
    {Text::NcVerdictContact, QT_TRANSLATE_NOOP3("Air", "%1 is already in your contacts.", "new contact: verdict; %1 is the contact's name")},
    {Text::NcKeyOwn, QT_TRANSLATE_NOOP3("Air", "This is your own key.", "new contact: verdict on 64 characters, the key of your ID or yours in a group")},
    {Text::NcKeyContact, QT_TRANSLATE_NOOP3("Air", "«%1» is in your contacts.", "new contact: verdict on 64 characters, a contact's key; %1 is the contact's name")},
    {Text::NcKeyNotId, QT_TRANSLATE_NOOP3("Air", "This is a key, not an ID: a Khandaq ID has 76 characters. Ask them for their ID, or use Add to contacts on them in a group.", "new contact: verdict on 64 characters nobody you know has")},
    {Text::NcVerdictTheyAsked, QT_TRANSLATE_NOOP3("Air", "This person has already sent you a request. It is waiting in Requests.", "new contact: verdict")},
    {Text::NcVerdictBlocked, QT_TRANSLATE_NOOP3("Air", "This key is blocked on this device. Sending the request lifts the block.", "new contact: verdict")},
    {Text::NcVerdictOk, QT_TRANSLATE_NOOP3("Air", "The ID is fine. The request goes as soon as they are online.", "new contact: verdict")},
    {Text::NcWhyWhole, QT_TRANSLATE_NOOP3("Air", "Paste the whole ID first: 76 characters.", "new contact: why Send request is off")},
    {Text::NcWhyOwn, QT_TRANSLATE_NOOP3("Air", "You cannot add your own ID.", "new contact: why Send request is off")},
    {Text::NcWhyFix, QT_TRANSLATE_NOOP3("Air", "Fix the ID first.", "new contact: why Send request is off")},
    {Text::NcWhyContact, QT_TRANSLATE_NOOP3("Air", "They are already in your contacts.", "new contact: why Send request is off")},
    {Text::NcWhyTheyAsked, QT_TRANSLATE_NOOP3("Air", "Accept their request in Requests.", "new contact: why Send request is off")},
    {Text::NcOpenChat, QT_TRANSLATE_NOOP3("Air", "Open chat", "new contact: link beside the verdict")},
    {Text::NcOpenRequests, QT_TRANSLATE_NOOP3("Air", "Open Requests", "new contact: link beside the verdict")},
    {Text::NcPaste, QT_TRANSLATE_NOOP3("Air", "Paste", "new contact: under the empty ID field")},
    {Text::NcClear, QT_TRANSLATE_NOOP3("Air", "Clear", "new contact: under the ID field")},
    {Text::NcMessageLabel, QT_TRANSLATE_NOOP3("Air", "Message with the request", "new contact: label of the message field")},
    {Text::NcMessageNote, QT_TRANSLATE_NOOP3("Air", "They read it before they accept. Left empty, the greeting in the field goes.", "new contact: under the message field")},
    {Text::NcMessageTooLong, QT_TRANSLATE_NOOP3("Air", "Too long for a request: shorten the message.", "new contact: the message is over 1016 bytes")},
    {Text::NcGreeting, QT_TRANSLATE_NOOP3("Air", "Hello! Could you please add me to your contact list?", "new contact: the greeting sent when the message is left empty")},
    {Text::NcSend, QT_TRANSLATE_NOOP3("Air", "Send request", "new contact: the main button")},
    {Text::NcSendFailed, QT_TRANSLATE_NOOP3("Air", "The request was not sent. Try again.", "new contact: Tox refused the request")},
    {Text::NcOwnTitle, QT_TRANSLATE_NOOP3("Air", "Your ID", "new contact: heading over your own ID")},
    {Text::NcOwnNote, QT_TRANSLATE_NOOP3("Air", "Send it to people who want to add you.", "new contact: under your own ID")},
    {Text::NcCopy, QT_TRANSLATE_NOOP3("Air", "Copy", "new contact: copies your own ID")},
    {Text::NcCopied, QT_TRANSLATE_NOOP3("Air", "ID copied", "toast after Copy")},
    {Text::NcImport, QT_TRANSLATE_NOOP3("Air", "Import contacts from a file", "new contact: link to the import of a list of IDs")},
    {Text::NcSentTitle, QT_TRANSLATE_NOOP3("Air", "Request on its way", "new contact: after Send request")},
    {Text::NcSentText, QT_TRANSLATE_NOOP3("Air", "The request goes as soon as they are online. Their name becomes known once they accept it. Until then they are in the list as waiting for reply.", "new contact: after Send request")},
    {Text::NcAcceptedTitle, QT_TRANSLATE_NOOP3("Air", "Request accepted", "new contact: the person accepted while the panel was open")},
    {Text::NcAcceptedText, QT_TRANSLATE_NOOP3("Air", "%1 is in your contacts: you can write now.", "new contact: %1 is the name")},
    {Text::NcThem, QT_TRANSLATE_NOOP3("Air", "them", "new contact: the person whose name is not known yet")},
    {Text::NcDone, QT_TRANSLATE_NOOP3("Air", "Done", "new contact: closes the panel after sending")},
    {Text::NcPathWaiting, QT_TRANSLATE_NOOP3("Air", "You and %1, the link is not there yet", "new contact: the path picture for screen readers; %1 is the name")},
    {Text::NcPathLive, QT_TRANSLATE_NOOP3("Air", "You and %1, connected", "new contact: the path picture for screen readers; %1 is the name")},
    {Text::Close, QT_TRANSLATE_NOOP3("Air", "Close", "button that closes a panel")},
    {Text::CmdNewContact, QT_TRANSLATE_NOOP3("Air", "New contact with this ID", "command line: row over the matches when it holds the start of an ID")},
    {Text::CmdIdOk, QT_TRANSLATE_NOOP3("Air", "the ID is fine", "command line: note of the New contact row")},
    {Text::CmdIdLeft, QT_TRANSLATE_N_NOOP3("Air", "%n character(s) missing", "command line: note of the New contact row"), true},
    {Text::CmdIdOwn, QT_TRANSLATE_NOOP3("Air", "this is your ID", "command line: note of the New contact row")},
    {Text::CmdIdBad, QT_TRANSLATE_NOOP3("Air", "the check does not match", "command line: note of the New contact row")},
    {Text::CmdIdNotValid, QT_TRANSLATE_NOOP3("Air", "the ID is not valid", "command line: note of the New contact row")},
    {Text::CmdIdContact, QT_TRANSLATE_NOOP3("Air", "already in contacts", "command line: note of the New contact row")},
    {Text::CmdKeyOwn, QT_TRANSLATE_NOOP3("Air", "this is your key", "command line: note of the New contact row, 64 characters of your own key")},
    {Text::CmdKeyNotId, QT_TRANSLATE_NOOP3("Air", "a key, not an ID", "command line: note of the New contact row, 64 characters nobody you know has")},
    {Text::CmdJoinGroup, QT_TRANSLATE_NOOP3("Air", "Join the group with this key", "command line: row over the matches when it holds a whole group key")},
    {Text::CmdJoinGroupNote, QT_TRANSLATE_NOOP3("Air", "if the group is open to anyone with its key", "command line: note of the Join row")},
    {Text::CmdOpenGroup, QT_TRANSLATE_NOOP3("Air", "Open %1", "command line: row over the matches when it holds the key of a group in the list; %1 is the group")},
    {Text::CmdGroupListed, QT_TRANSLATE_NOOP3("Air", "already in your groups", "command line: note of the row of a group in the list")},
    {Text::NoChatOpen, QT_TRANSLATE_NOOP3("Air", "Choose a conversation in the list. To add someone, paste their ID into the line at the top.", "the conversation column while no conversation is open")},
    {Text::InviteTag, QT_TRANSLATE_NOOP3("Air", "Group invitation", "label of a group invitation card")},
    {Text::InviteFrom, QT_TRANSLATE_NOOP3("Air", "%1 invites you.", "group invitation card: %1 is the contact who invites")},
    {Text::InviteWait, QT_TRANSLATE_NOOP3("Air", "You can join once %1 is online.", "group invitation card and toast: %1 is the contact who invites")},
    {Text::InviteJoin, QT_TRANSLATE_NOOP3("Air", "Join", "group invitation card button")},
    {Text::RequestDeclined, QT_TRANSLATE_NOOP3("Air", "Request declined", "toast after Decline on a friend request card")},
    {Text::InviteDeclined, QT_TRANSLATE_NOOP3("Air", "Invitation declined", "toast after Decline on a group invitation card")},
    {Text::Undo, QT_TRANSLATE_NOOP3("Air", "Undo", "toast button that takes the last action back")},
    {Text::RequestAcceptFailed, QT_TRANSLATE_NOOP3("Air", "Could not accept the request. Try again.", "error dialog under Couldn't add the contact: Tox refused to add the person")},
    {Text::InviteJoinFailed, QT_TRANSLATE_NOOP3("Air", "Could not join the group.", "New group, under the key field: Tox refused to join")},
    {Text::GroupRoleFounder, QT_TRANSLATE_NOOP3("Air", "founder", "group role, as a member row says it")},
    {Text::GroupRoleModerator, QT_TRANSLATE_NOOP3("Air", "moderator", "group role, as a member row says it")},
    {Text::GroupRoleMember, QT_TRANSLATE_NOOP3("Air", "member", "group role, as a member row says it")},
    {Text::GroupRoleObserver, QT_TRANSLATE_NOOP3("Air", "observer", "group role, as a member row says it")},
    {Text::GroupAuthorRole, QT_TRANSLATE_NOOP3("Air", "%1, %2", "group conversation: %1 wrote the message, %2 is their role (founder or moderator)")},
    {Text::GroupYouFounder, QT_TRANSLATE_NOOP3("Air", "You founded the group. You manage its members, moderators and settings.", "group dossier: Your role")},
    {Text::GroupYouModerator, QT_TRANSLATE_NOOP3("Air", "You are a moderator. You make members observers and observers members, and you can remove them from the group.", "group dossier: Your role")},
    {Text::GroupYouMember, QT_TRANSLATE_NOOP3("Air", "You are a member. You write in the group; the founder and the moderators manage it.", "group dossier: Your role")},
    {Text::GroupYouObserver, QT_TRANSLATE_NOOP3("Air", "You are an observer. You read the group but cannot write; a moderator can give you the right to write.", "group dossier: Your role")},
    {Text::GroupHeader, QT_TRANSLATE_NOOP3("Air", "%1, %2 online", "group header: %1 is the member count, %2 how many of the others are online")},
    {Text::GroupHeaderNone, QT_TRANSLATE_NOOP3("Air", "%1, only you online", "group header: %1 is the member count")},
    {Text::GroupHeaderOffline, QT_TRANSLATE_NOOP3("Air", "%1, not connected to the group", "group header: %1 is the member count")},
    {Text::GroupHeaderOpenNone, QT_TRANSLATE_NOOP3("Air", "only you online", "group header of a group open to anyone, which says no member count")},
    {Text::GroupHeaderOpenOffline, QT_TRANSLATE_NOOP3("Air", "not connected to the group", "group header of a group open to anyone, which says no member count")},
    {Text::GroupHintOffline, QT_TRANSLATE_NOOP3("Air", "No connection to the group: you can send once it connects", "line under the field of a group: Send waits, the desktop keeps no group message for later")},
    {Text::GroupHintAlone, QT_TRANSLATE_NOOP3("Air", "Only you are in the group so far: invite people from the group dossier", "line under the field of a group")},
    {Text::GroupHintNobody, QT_TRANSLATE_NOOP3("Air", "Nobody else is online: you can send once someone comes online", "line under the field of a group: Send waits, a message now would reach nobody")},
    {Text::GroupDossierHint, QT_TRANSLATE_NOOP3("Air", "Opens the group dossier", "tooltip of the group header")},
    {Text::GroupReadOnlyObserver, QT_TRANSLATE_NOOP3("Air", "Read only. You are an observer: a moderator can give you the right to write.", "bar in place of the field of a group")},
    {Text::GroupReadOnlyModerators, QT_TRANSLATE_NOOP3("Air", "Read only. Here only the moderators and the founder write.", "bar in place of the field of a group")},
    {Text::GroupReadOnlyFounder, QT_TRANSLATE_NOOP3("Air", "Read only. Here only the founder writes.", "bar in place of the field of a group")},
    {Text::GroupAskModerator, QT_TRANSLATE_NOOP3("Air", "Write to a moderator", "button of the read-only bar")},
    {Text::GroupAskFounder, QT_TRANSLATE_NOOP3("Air", "Write to the founder", "button of the read-only bar")},
    {Text::GroupAskNobody, QT_TRANSLATE_NOOP3("Air", "No moderator of this group is known yet", "read-only bar while nobody can be asked")},
    {Text::GroupAskChoose, QT_TRANSLATE_NOOP3("Air", "Whom to write to", "menu of the moderators to write to")},
    {Text::GroupMemberStatus, QT_TRANSLATE_NOOP3("Air", "%1, %2", "member row: %1 is the role, %2 online or offline")},
    {Text::GroupMemberOffline, QT_TRANSLATE_NOOP3("Air", "offline", "member row: not online now")},
    {Text::GroupMemberYou, QT_TRANSLATE_NOOP3("Air", "%1 (you)", "member row of your own")},
    {Text::GroupMemberHint, QT_TRANSLATE_NOOP3("Air", "Opens the actions for this member", "tooltip of a member row")},
    {Text::GroupSelfName, QT_TRANSLATE_NOOP3("Air", "Your name in the group", "group dossier section and its field: our name in this group only")},
    {Text::GroupSelfNameNote, QT_TRANSLATE_NOOP3("Air", "Members of this group see it. Your profile name stays as it is.", "group dossier: under the field of our name in the group")},
    {Text::GroupYourRole, QT_TRANSLATE_NOOP3("Air", "Your role", "group dossier section")},
    {Text::GroupWhoGetsNow, QT_TRANSLATE_NOOP3("Air", "Who gets a message now", "group dossier section")},
    {Text::GroupWhoGetsNowNote, QT_TRANSLATE_NOOP3("Air", "Online now: %1 of %2, not counting you. The others get messages when they come online.", "group dossier: %1 online of %2 others")},
    {Text::GroupWhoGetsNowOpenNote, QT_TRANSLATE_NOOP3("Air", "Online now: %1, not counting you. The others get messages when they come online.", "group dossier of a group open to anyone: %1 others online")},
    {Text::GroupMembers, QT_TRANSLATE_NOOP3("Air", "Members", "group dossier section")},
    {Text::GroupMembersSeen, QT_TRANSLATE_NOOP3("Air", "Members this device has seen: %1", "group dossier section of a group open to anyone: %1 is how many are on the list, you included")},
    {Text::GroupMembersOld, QT_TRANSLATE_NOOP3("Air", "Not seen for a long time", "group dossier: over the members at the end of the list")},
    {Text::GroupSearchMembers, QT_TRANSLATE_NOOP3("Air", "Find a member", "placeholder of the member search")},
    {Text::GroupNobodyFound, QT_TRANSLATE_NOOP3("Air", "Nobody with that name", "member search found nobody")},
    {Text::GroupKey, QT_TRANSLATE_NOOP3("Air", "Group key", "group dossier section")},
    {Text::GroupCopyKey, QT_TRANSLATE_NOOP3("Air", "Copy", "group dossier: copies the group key")},
    {Text::GroupInvite, QT_TRANSLATE_NOOP3("Air", "Invite", "group dossier and New group: invite contacts")},
    {Text::GroupKeyCopied, QT_TRANSLATE_NOOP3("Air", "Group key copied", "toast after copying the group key")},
    {Text::GroupQrHeading, QT_TRANSLATE_NOOP3("Air", "Group %1", "title of the QR code of a group key")},
    {Text::GroupQrSubtitle, QT_TRANSLATE_NOOP3("Air", "Scan to find the group by its key", "under the QR code of a group key")},
    {Text::GroupKeyHidden, QT_TRANSLATE_NOOP3("Air", "Members join by invitation, so the key is not shown.", "group dossier of a group by invitation only, in place of the group key")},
    // KHANDAQ (GRP-30, docs/LINKS.md section 5): in the words of Android.
    {Text::GroupShareLink, QT_TRANSLATE_NOOP3("Air", "Share link", "group dossier: a menu of the ways to share the group's link, https://khandaq.org/g#...")},
    {Text::GroupInvitationText, QT_TRANSLATE_NOOP3("Air", "Join «%1» on Khandaq: %2", "group dossier, Share link: the sentence Copy invitation copies; %1 is the group's name, %2 its link")},
    {Text::GroupInvitationUnnamed, QT_TRANSLATE_NOOP3("Air", "Join the group on Khandaq: %1", "group dossier, Share link: the sentence Copy invitation copies for a group with no name; %1 is its link")},
    {Text::GroupLinkNoPassword, QT_TRANSLATE_NOOP3("Air", "The password is not in the link: send it separately.", "group dossier, under Share link, while the group has a password")},
    {Text::GroupMutedNote, QT_TRANSLATE_NOOP3("Air", "No notifications for new messages of this group; the unread count stays in the list.", "group dossier, under Mute")},
    {Text::GroupUnmutedNote, QT_TRANSLATE_NOOP3("Air", "New messages of this group come with a notification.", "group dossier, under Mute")},
    {Text::GroupLeave, QT_TRANSLATE_NOOP3("Air", "Leave the group", "group dossier button")},
    {Text::GroupLeaveNote, QT_TRANSLATE_NOOP3("Air", "Its messages stop coming. You choose whether its history stays on this device.", "group dossier, under Leave the group: the question that follows asks whether the history stays")},
    {Text::CommunityHintTitle, QT_TRANSLATE_NOOP3("Air", "What is this group?", "Khandaq Community: the title of the card at the top of its chat, and the heading of the section of its dossier that says the same (docs/COMMUNITY-HINT.md)")},
    {Text::CommunityHintCard, QT_TRANSLATE_NOOP3("Air", "%1 is where the people of Khandaq meet: news of the app, questions and help. Every new profile joins it by itself. You can mute it or leave it in the group's info: click its name at the top. An invitation or its link brings you back.", "Khandaq Community: the words of the card at the top of its chat, until Got it. %1 is the name Khandaq Community, never translated. The group's info is its dossier, which a click on the name at the top of the chat opens")},
    {Text::CommunityHintInfo, QT_TRANSLATE_NOOP3("Air", "%1 is where the people of Khandaq meet: news of the app, questions and help. Every new profile joins it by itself. You can mute it or leave it here. An invitation or its link brings you back.", "Khandaq Community: the section of its dossier, always there while the person is in it. %1 is the name Khandaq Community, never translated. Here: in this dossier, where its mute and Leave the group are")},
    {Text::CommunityHintGotIt, QT_TRANSLATE_NOOP3("Air", "Got it", "Khandaq Community: the button of the card at the top of its chat, which takes the card away for good")},
    {Text::GroupLeaveTitle, QT_TRANSLATE_NOOP3("Air", "Leave %1?", "question before leaving: %1 is the group")},
    {Text::GroupLeaveMessage, QT_TRANSLATE_NOOP3("Air", "The members see that you left. To come back you need an invitation or the group key.", "question before leaving a group")},
    {Text::GroupLeavePrivateMessage, QT_TRANSLATE_NOOP3("Air", "The members see that you left. To come back you need a new invitation.", "question before leaving a group by invitation only")},
    {Text::GroupLeaveVerb, QT_TRANSLATE_NOOP3("Air", "Leave", "button that leaves the group")},
    {Text::GroupLeaveKeep, QT_TRANSLATE_NOOP3("Air", "Leave and keep the history", "question before leaving a group: the group stays in the list as one we left, its messages and files on this device")},
    {Text::GroupLeaveDelete, QT_TRANSLATE_NOOP3("Air", "Leave and delete the history", "question before leaving a group: the group, its messages and its files go from this device")},
    {Text::GroupLeftBar, QT_TRANSLATE_NOOP3("Air", "You left this group.", "in place of the field of a group we left and kept the history of; the line under its name")},
    {Text::GroupWritePrivately, QT_TRANSLATE_NOOP3("Air", "Write privately", "member menu and the field of private messages")},
    {Text::GroupMakeModerator, QT_TRANSLATE_NOOP3("Air", "Make moderator", "member menu")},
    {Text::GroupMakeMember, QT_TRANSLATE_NOOP3("Air", "Make member", "member menu")},
    {Text::GroupMakeObserver, QT_TRANSLATE_NOOP3("Air", "Make observer", "member menu")},
    {Text::GroupRemove, QT_TRANSLATE_NOOP3("Air", "Remove from the group", "member menu")},
    {Text::GroupMakeModeratorTitle, QT_TRANSLATE_NOOP3("Air", "Make %1 a moderator?", "question: %1 is the member")},
    {Text::GroupMakeMemberTitle, QT_TRANSLATE_NOOP3("Air", "Make %1 a member?", "question: %1 is the member")},
    {Text::GroupMakeObserverTitle, QT_TRANSLATE_NOOP3("Air", "Make %1 an observer?", "question: %1 is the member")},
    {Text::GroupRemoveTitle, QT_TRANSLATE_NOOP3("Air", "Remove %1 from the group?", "question: %1 is the member")},
    {Text::GroupMakeModeratorMessage, QT_TRANSLATE_NOOP3("Air", "A moderator makes members observers and back and can remove them.", "question before making someone a moderator")},
    {Text::GroupMakeMemberMessage, QT_TRANSLATE_NOOP3("Air", "A member writes in the group and manages nothing.", "question before making someone a member")},
    {Text::GroupMakeObserverMessage, QT_TRANSLATE_NOOP3("Air", "An observer reads the group but cannot write.", "question before making someone an observer")},
    {Text::GroupRemoveMessage, QT_TRANSLATE_NOOP3("Air", "The group's messages stop coming. Coming back takes a new invitation or, in an open group, its key.", "question before removing someone from a group")},
    {Text::GroupNowModerator, QT_TRANSLATE_NOOP3("Air", "%1 is a moderator now", "toast after the change: %1 is the member")},
    {Text::GroupNowMember, QT_TRANSLATE_NOOP3("Air", "%1 is a member now", "toast after the change: %1 is the member")},
    {Text::GroupNowObserver, QT_TRANSLATE_NOOP3("Air", "%1 is an observer now", "toast after the change: %1 is the member")},
    {Text::GroupRemoved, QT_TRANSLATE_NOOP3("Air", "%1 is no longer in the group", "toast after removing: %1 is the member")},
    {Text::GroupChangeFailed, QT_TRANSLATE_NOOP3("Air", "The group did not take the change. Try again once it is connected.", "error dialog: toxcore refused a role change or a removal")},
    {Text::GroupOpenTitle, QT_TRANSLATE_NOOP3("Air", "Open the group to anyone with its key?", "question before the founder opens a group by invitation only")},
    {Text::GroupOpenMessage, QT_TRANSLATE_NOOP3("Air", "Anyone who has the group key can then join without an invitation, and every member can see and share the key.", "question before opening a group to anyone with its key")},
    {Text::GroupOpenVerb, QT_TRANSLATE_NOOP3("Air", "Open the group", "the verb of the question of opening a group to anyone with its key")},
    {Text::InviteOnlineNote, QT_TRANSLATE_NOOP3("Air", "An invitation goes over your connection with the contact: a contact offline now gets it once they are online.", "invitation list")},
    {Text::InviteChooseFirst, QT_TRANSLATE_NOOP3("Air", "Choose whom to invite", "invitation list: why the button waits")},
    {Text::InviteWhenOnline, QT_TRANSLATE_NOOP3("Air", "gets the invitation once online", "invitation list: a contact who is offline; the invitation waits for them")},
    {Text::InviteNoContacts, QT_TRANSLATE_NOOP3("Air", "No contacts yet: add someone first.", "invitation list without contacts")},
    {Text::InviteNobodyFound, QT_TRANSLATE_NOOP3("Air", "No contact with that name", "invitation list search found nobody")},
    {Text::InviteSearch, QT_TRANSLATE_NOOP3("Air", "Find a contact", "placeholder of the invitation list search")},
    // KHANDAQ (29.11.2026, inbox #70): a contact who is in the group already, in the words of
    // Android and iOS (air_invite_already_member), and the toast when an invitation found them
    // there.
    {Text::InviteAlreadyMember, QT_TRANSLATE_NOOP3("Air", "already in the group", "invitation list: a contact who is in the group already and cannot be chosen")},
    {Text::InviteMenuAlreadyMember, QT_TRANSLATE_NOOP3("Air", "%1 (already in the group)", "contact menu, Invite to group: a group the contact is in already, which cannot be chosen; %1 is the item with the name of the group")},
    {Text::InviteAlreadyMemberNotice, QT_TRANSLATE_NOOP3("Air", "«%1» is already in the group", "toast after inviting: the contact is in the group already; %1 is the contact's name")},
    {Text::NewGroupTitle, QT_TRANSLATE_NOOP3("Air", "New group", "title of the New group panel")},
    {Text::NewGroupName, QT_TRANSLATE_NOOP3("Air", "Name", "New group: the name field")},
    {Text::NewGroupNamePlaceholder, QT_TRANSLATE_NOOP3("Air", "For example, Book club", "New group: placeholder of the name")},
    // KHANDAQ (inbox #13, 27.11): one name, which Rename in the dossier changes later; no topic
    // beside it.
    {Text::NewGroupNameNote, QT_TRANSLATE_NOOP3("Air", "Everyone you invite sees it. You can change it later in the group dossier.", "New group: under the name")},
    {Text::NewGroupPrivacy, QT_TRANSLATE_NOOP3("Air", "Who can join", "New group and group dossier section")},
    {Text::PrivacyInviteOnly, QT_TRANSLATE_NOOP3("Air", "By invitation only", "who can join a group")},
    {Text::PrivacyInviteOnlyNote, QT_TRANSLATE_NOOP3("Air", "Only people invited by a member can join. The group key alone does not let anyone in.", "who can join a group: consequence")},
    {Text::PrivacyOpen, QT_TRANSLATE_NOOP3("Air", "Open to anyone with the group key", "who can join a group")},
    {Text::PrivacyOpenNote, QT_TRANSLATE_NOOP3("Air", "Anyone who has the group key can join, no invitation needed.", "who can join a group: consequence")},
    {Text::NewGroupInviteNote, QT_TRANSLATE_NOOP3("Air", "Contacts online get the invitation at once, the others once they come online.", "New group: over the contacts to invite")},
    {Text::NewGroupCreate, QT_TRANSLATE_NOOP3("Air", "Create group", "New group: the main button")},
    {Text::NewGroupNameFirst, QT_TRANSLATE_NOOP3("Air", "Name the group to create it", "New group: why the button waits")},
    {Text::NewGroupNameTooLong, QT_TRANSLATE_NOOP3("Air", "The name is too long for a group: shorten it", "New group: why the button waits")},
    {Text::NewGroupFailed, QT_TRANSLATE_NOOP3("Air", "Could not create the group. Try again.", "New group: toxcore refused it")},
    {Text::NewGroupJoinLink, QT_TRANSLATE_NOOP3("Air", "Join a group by its key", "New group: the quiet link to joining by key")},
    {Text::NewGroupCreateLink, QT_TRANSLATE_NOOP3("Air", "Create a new group", "join by key: the quiet link back to New group")},
    {Text::JoinTitle, QT_TRANSLATE_NOOP3("Air", "Join a group", "title of the panel while it joins by key")},
    {Text::JoinKeyNote, QT_TRANSLATE_NOOP3("Air", "A group open to anyone with its key can be joined here. A group by invitation only needs an invitation from one of its members.", "join by key: under the field")},
    {Text::JoinKeyBad, QT_TRANSLATE_NOOP3("Air", "A group key has 64 characters: 0 to 9 and A to F.", "join by key: why Join waits")},
    {Text::JoinKeyPerson, QT_TRANSLATE_NOOP3("Air", "This is a person's ID, not a group key. A person is added with New contact.", "join by key: why Join waits for a person's ID or link; New contact is the panel that adds a person")},
    {Text::JoinAlready, QT_TRANSLATE_NOOP3("Air", "You are in this group already.", "join by key: the key is of a group in the list")},
    {Text::JoinOpen, QT_TRANSLATE_NOOP3("Air", "Open the group", "join by key: opens the group that is in the list already")},
    // KHANDAQ (parity CNT-03): in the words of Android.
    {Text::QrRead, QT_TRANSLATE_NOOP3("Air", "Scan QR", "New contact and joining a group by its key: button; opens the menu of where the code is")},
    {Text::QrFromPicture, QT_TRANSLATE_NOOP3("Air", "QR from a picture", "QR menu, and the title of the file dialog")},
    {Text::QrFromClipboard, QT_TRANSLATE_NOOP3("Air", "QR from the clipboard", "QR menu")},
    {Text::QrFromScreen, QT_TRANSLATE_NOOP3("Air", "QR from the screen", "QR menu: a part of the screen is selected")},
    {Text::QrReading, QT_TRANSLATE_NOOP3("Air", "Reading the picture", "under the field while a picture is searched for a QR code")},
    {Text::QrNoId, QT_TRANSLATE_NOOP3("Air", "There is no ID in this QR code.", "the QR code of the picture is not of Khandaq")},
    {Text::QrNone, QT_TRANSLATE_NOOP3("Air", "No QR code found in this image.", "the picture has no QR code")},
    {Text::QrNoPicture, QT_TRANSLATE_NOOP3("Air", "There is no picture in the clipboard.", "QR from the clipboard")},
    {Text::QrUnreadable, QT_TRANSLATE_NOOP3("Air", "The picture could not be read.", "QR from a picture")},
    {Text::QrTooLarge, QT_TRANSLATE_NOOP3("Air", "The picture is too large.", "QR from a picture: it has too many pixels, or the file is too long")},
    {Text::QrFromCamera, QT_TRANSLATE_NOOP3("Air", "Camera", "QR menu: the code is read with the camera of calls")},
    {Text::QrCameraTitle, QT_TRANSLATE_NOOP3("Air", "Scan a code", "title of the camera's picture while it reads a QR code")},
    {Text::QrCameraPoint, QT_TRANSLATE_NOOP3("Air", "Point the camera at a QR code", "under the camera's picture while it reads a QR code")},
    {Text::QrNoCameraTitle, QT_TRANSLATE_NOOP3("Air", "No camera available", "title: Camera of the QR menu on a computer with no camera")},
    {Text::QrNoCamera, QT_TRANSLATE_NOOP3("Air", "No camera is available on this device.", "Camera of the QR menu on a computer with no camera")},
    {Text::QrCameraDeniedTitle, QT_TRANSLATE_NOOP3("Air", "No access to the camera", "title: the system refuses the camera for reading a QR code")},
    {Text::QrCameraDenied, QT_TRANSLATE_NOOP3("Air", "Scanning needs the camera: allow it for Khandaq, or choose a photo of the code", "the system refuses the camera for reading a QR code; Open Settings follows")},
    {Text::QrCameraFailed, QT_TRANSLATE_NOOP3("Air", "Couldn't turn on the camera", "the camera gave no picture while a QR code was to be read")},
    {Text::QrScreenDeniedTitle, QT_TRANSLATE_NOOP3("Air", "No access to the screen", "title: the system refuses screen recording for reading a QR code on the screen")},
    {Text::QrScreenDenied, QT_TRANSLATE_NOOP3("Air", "Reading the screen needs screen recording: allow it for Khandaq and open Khandaq again, or choose a picture of the code", "the system refuses screen recording for reading a QR code on the screen; Open Settings follows")},
    // KHANDAQ (parity GRP-06): in the words of Android.
    {Text::GroupHistory, QT_TRANSLATE_NOOP3("Air", "History", "group dossier section: the history of the group on this device")},
    {Text::GroupRemoveSystem, QT_TRANSLATE_NOOP3("Air", "Remove service messages: %1", "group dossier button; %1 is how many there are")},
    {Text::GroupRemoveSystemTitle, QT_TRANSLATE_NOOP3("Air", "Remove the service messages of this group?", "question before they are removed")},
    {Text::GroupRemoveSystemMessage, QT_TRANSLATE_NOOP3("Air", "Notes about joins, leaves and changes of the group are removed from this device.", "what removing the service messages of a group does")},
    {Text::GroupRemoveSystemAction, QT_TRANSLATE_NOOP3("Air", "Remove", "the verb of the question before the service messages of a group are removed")},
    {Text::GroupClearHistory, QT_TRANSLATE_NOOP3("Air", "Clear history", "group dossier button, and the verb of its question")},
    {Text::GroupClearHistoryTitle, QT_TRANSLATE_NOOP3("Air", "Clear the history of this group?", "question before the history of a group is cleared")},
    {Text::GroupClearHistoryMessage, QT_TRANSLATE_NOOP3("Air", "The messages are removed from this device only; the members keep theirs. The files you saved stay on the disk.", "what clearing the history of a group does")},
    {Text::GroupHistoryNote, QT_TRANSLATE_NOOP3("Air", "Only on this device.", "group dossier: under Clear history")},
    // KHANDAQ (parity GRP-05): in the words of Android and iOS.
    {Text::GroupWrite, QT_TRANSLATE_NOOP3("Air", "Who can write", "group dossier section: who may write in the group")},
    {Text::GroupVoiceAll, QT_TRANSLATE_NOOP3("Air", "All members", "who may write in a group")},
    {Text::GroupVoiceAllNote, QT_TRANSLATE_NOOP3("Air", "Everyone except observers.", "who may write in a group: what All members means")},
    {Text::GroupVoiceModerators, QT_TRANSLATE_NOOP3("Air", "Moderators and founder", "who may write in a group")},
    {Text::GroupVoiceFounder, QT_TRANSLATE_NOOP3("Air", "Founder only", "who may write in a group")},
    {Text::GroupNameLock, QT_TRANSLATE_NOOP3("Air", "Only the founder and moderators change the name", "group dossier: the founder's switch")},
    {Text::GroupTopicLock, QT_TRANSLATE_NOOP3("Air", "Only the founder and moderators change the topic", "dossier of Khandaq Community, which keeps its name: the founder's switch")},
    {Text::GroupPassword, QT_TRANSLATE_NOOP3("Air", "Group password", "group dossier section, and the field of joining by key")},
    {Text::GroupPasswordSet, QT_TRANSLATE_NOOP3("Air", "Set", "group dossier: the group has a password")},
    {Text::GroupPasswordNone, QT_TRANSLATE_NOOP3("Air", "None", "group dossier: the group has no password")},
    {Text::GroupPasswordNote, QT_TRANSLATE_NOOP3("Air", "New members will need the password. Those already in the group stay in it.", "group dossier: under the password field")},
    {Text::GroupPasswordTooLong, QT_TRANSLATE_NOOP3("Air", "Password is too long.", "group password, under the field")},
    {Text::GroupLimit, QT_TRANSLATE_NOOP3("Air", "Member limit", "group dossier section: how many can be in the group")},
    {Text::GroupLimitFull, QT_TRANSLATE_NOOP3("Air", "The group is full: new members cannot join until the limit is raised.", "group dossier: under the member limit")},
    {Text::GroupLimitRange, QT_TRANSLATE_NOOP3("Air", "The limit is a number from 1 to 65,535.", "group dossier: under the member limit when it is no such number")},
    {Text::GroupSettingsFounder, QT_TRANSLATE_NOOP3("Air", "The group's founder changes this.", "group dossier: under the settings a member sees")},
    {Text::GroupSettingsOffline, QT_TRANSLATE_NOOP3("Air", "This device is not in the group now, so its settings cannot change here.", "group dossier: why the founder's settings wait")},
    {Text::GroupSettingSaved, QT_TRANSLATE_NOOP3("Air", "Saved", "toast after a change of the group password or the member limit")},
    // KHANDAQ (inbox #137, 04.12.2026): the words of DESIGN-history-new-members.md, section 6.
    {Text::GroupNewMemberHistory, QT_TRANSLATE_NOOP3("Air", "History for new members", "group dossier section of the founder: whether those who join get earlier messages")},
    {Text::GroupNewMemberHistoryVisible, QT_TRANSLATE_NOOP3("Air", "Visible", "History for new members: the founder lets them get earlier messages")},
    {Text::GroupNewMemberHistoryHidden, QT_TRANSLATE_NOOP3("Air", "Hidden", "History for new members: the founder keeps earlier messages from them")},
    {Text::GroupNewMemberHistoryVisibleNote, QT_TRANSLATE_NOOP3("Air", "New members get up to %1 messages of the last %2 days from a member who is online.", "History for new members, under Visible: %1 is 500 messages, %2 is 7 days; the words are written for those numbers")},
    {Text::GroupNewMemberHistoryPublicNote, QT_TRANSLATE_NOOP3("Air", "New members get only the messages of about the last 2 hours.", "History for new members, under Hidden, in a group anyone with its key joins")},
    {Text::GroupNewMemberHistoryPrivateNote, QT_TRANSLATE_NOOP3("Air", "New members get no earlier messages.", "History for new members, under Hidden, in a group by invitation only")},
    // KHANDAQ (task 46, GRP-31): the words of docs/GROUP-HIDDEN-LIST.md, rules 18, 25 and 26.
    {Text::GroupHiddenListSwitch, QT_TRANSLATE_NOOP3("Air", "Hide the member list", "group dossier, the switch of the founder and the moderators: ordinary members see only the founder and the moderators in the list")},
    {Text::GroupHiddenListNote, QT_TRANSLATE_NOOP3("Air", "Members will see only the founder and moderators in the list. Members with an older version or another app will still see everyone. New members may see the list while no founder or moderator is online.", "group dossier: under the switch Hide the member list")},
    {Text::GroupHiddenListOthers, QT_TRANSLATE_NOOP3("Air", "The other members are hidden", "group dossier: under the list of members, while the founder or a moderator hid it and some members are left out")},
    {Text::GroupHiddenListHid, QT_TRANSLATE_NOOP3("Air", "%1 hid the member list", "service line of a group: the founder or a moderator %1 hid the member list from ordinary members")},
    {Text::GroupHiddenListShowed, QT_TRANSLATE_NOOP3("Air", "%1 made the member list visible", "service line of a group: the founder or a moderator %1 showed the member list to everyone again")},
    {Text::HistoryPreviewOnly, QT_TRANSLATE_NOOP3("Air", "Preview only: the picture was sent before you joined.", "a picture of a group that a new member got small, as a preview: said by its entry to a screen reader and shown in its viewer")},
    {Text::GroupBadPassword, QT_TRANSLATE_NOOP3("Air", "Invalid group password.", "why the members of a group do not let us in")},
    {Text::GroupIsFull, QT_TRANSLATE_NOOP3("Air", "This group is full. The peer limit has been reached.", "why the members of a group do not let us in")},
    {Text::GroupEnterPassword, QT_TRANSLATE_NOOP3("Air", "Enter password", "button after a wrong group password: opens joining by key on its password field")},
    {Text::JoinPasswordHint, QT_TRANSLATE_NOOP3("Air", "If the founder set one", "join by key: placeholder of the password")},
    {Text::JoinPasswordNote, QT_TRANSLATE_NOOP3("Air", "Leave it empty if the group has none.", "join by key: under the password")},
    {Text::JoinAsksPassword, QT_TRANSLATE_NOOP3("Air", "The members of this group did not take the password. With the right one you join it as a new member.", "join by key: the key is of a group in the list that refused our password")},
    {Text::PrivateTitle, QT_TRANSLATE_NOOP3("Air", "Private messages with %1", "title of the private messages with a member: %1")},
    {Text::PrivateNote, QT_TRANSLATE_NOOP3("Air", "Only %1 gets these messages. They are kept on this device, not in the group.", "private messages: %1 is the member")},
    {Text::PrivateEmpty, QT_TRANSLATE_NOOP3("Air", "Nothing written privately yet.", "private messages: none yet")},
    {Text::PrivateReceived, QT_TRANSLATE_NOOP3("Air", "%1 wrote to you privately", "band of a private message in a group: %1 is the member")},
    {Text::PrivateFailed, QT_TRANSLATE_NOOP3("Air", "Not sent: the group is not connected or the member left. Try again.", "private messages: toxcore refused the message")},
    {Text::PrivateNoteTo, QT_TRANSLATE_NOOP3("Air", "Privately to %1: other members don't see this", "first line of our private message in the feed of a group: %1 is the member it went to")},
    {Text::PrivateNoteToYou, QT_TRANSLATE_NOOP3("Air", "Privately to you: other members don't see this", "first line of a private message to us in the feed of a group")},
    {Text::GroupContactAdd, QT_TRANSLATE_NOOP3("Air", "Add to contacts", "member menu and a member's private messages: asks the member to become a contact")},
    {Text::GroupContactOpen, QT_TRANSLATE_NOOP3("Air", "Open the conversation", "member menu and a member's private messages: the member is a contact already")},
    {Text::GroupContactWaiting, QT_TRANSLATE_NOOP3("Air", "The request goes when «%1» is back in «%2».", "toast and New contact: the offer to become contacts waits for the member to be online in the group; %1 is the member, %2 the group")},
    {Text::GroupContactSent, QT_TRANSLATE_NOOP3("Air", "Request sent: %1 will be in your contacts once they accept", "toast after the offer to become contacts went: %1 is the member")},
    {Text::GroupContactFailed, QT_TRANSLATE_NOOP3("Air", "The request did not leave. Try again.", "toast: the offer to become contacts could not be sent")},
    {Text::GroupContactAdded, QT_TRANSLATE_NOOP3("Air", "%1 is now in your contacts", "toast: the member accepted the offer to become contacts; %1 is the member")},
    {Text::GroupContactFrom, QT_TRANSLATE_NOOP3("Air", "From the group «%1»", "contact request card of a member of a group: %1 is the group")},
    {Text::GroupContactBand, QT_TRANSLATE_NOOP3("Air", "%1, from the group «%2»", "notification of a contact request of a member of a group: %1 is the member, %2 the group")},
    {Text::GroupContactWords, QT_TRANSLATE_NOOP3("Air", "I accepted your request from the group «%1»", "the words of the contact request that accepts the offer of a member: %1 is the group")},
    {Text::GroupMemberKeyTitle, QT_TRANSLATE_NOOP3("Air", "Key in this group", "a member's private messages: the title over the member's key in the group")},
    {Text::GroupMemberKeyNote, QT_TRANSLATE_NOOP3("Air", "This key is theirs only in this group: it does not add them as a contact. Use Add to contacts.", "a member's private messages: under the member's key in the group")},
    {Text::GroupMemberKeyNoteAlone, QT_TRANSLATE_NOOP3("Air", "This key is theirs only in this group: it does not add them as a contact.", "a member's page and private messages, under the member's key in the group, while the member list is hidden from you and Add to contacts is not offered")},
    {Text::GroupMemberKeptLink, QT_TRANSLATE_NOOP3("Air", "This member was linked to one of your contacts. The link comes back when that contact confirms it in an updated Khandaq.", "a member's own page: a link of the member to one of your contacts, kept before the proof, waits for that contact (docs/DESIGN-group-member-proof.md section 8); names no contact")},
    {Text::CmdMemberTitle, QT_TRANSLATE_NOOP3("Air", "«%1» in the group «%2»", "row over the list and New contact: the key typed is the key of a member in one of your groups; %1 is the member, %2 the group")},
    {Text::CmdMemberNote, QT_TRANSLATE_NOOP3("Air", "Send a contact request", "row over the list and New contact: sends the member the offer to become contacts")},
    {Text::MentionListName, QT_TRANSLATE_NOOP3("Air", "Members to mention", "the list of members over the field after @")},
    {Text::GroupMemberMute, QT_TRANSLATE_NOOP3("Air", "Mute in this group", "member menu: no notifications for this member's messages")},
    {Text::GroupMemberUnmute, QT_TRANSLATE_NOOP3("Air", "Unmute in this group", "member menu")},
    {Text::GroupMemberMuted, QT_TRANSLATE_NOOP3("Air", "%1 muted in this group", "toast: %1 is the member")},
    {Text::GroupMemberUnmuted, QT_TRANSLATE_NOOP3("Air", "%1 unmuted", "toast: %1 is the member")},
    {Text::GroupMemberHide, QT_TRANSLATE_NOOP3("Air", "Hide their messages", "member menu: this device stops showing the member's messages and voice")},
    {Text::GroupMemberDetails, QT_TRANSLATE_NOOP3("Air", "Key and link", "member menu: opens the member's own page, with their key in the group and how this computer reaches them")},
    {Text::GroupMemberBotInfo, QT_TRANSLATE_NOOP3("Air", "What is this bot?", "member menu of an automated test client: says what it is")},
    {Text::GroupMemberPageTitle, QT_TRANSLATE_NOOP3("Air", "Group member", "the title of a member's own page, which Key and link opens")},
    {Text::GroupMemberMutedWord, QT_TRANSLATE_NOOP3("Air", "muted", "a member's own page: joined to their role and presence, as in \"member, online, muted\"")},
    {Text::GroupMemberBotTitle, QT_TRANSLATE_NOOP3("Air", "Automated client", "the title of What is this bot?")},
    {Text::GroupMemberBotBody, QT_TRANSLATE_NOOP3("Air", "Not a human tester: a headless TRIfA/CI client in the public group. Names like Cameron Willis come from RandomNameGenerator in TRIfA. Its key in this group: %1", "What is this bot?: %1 is the client's key in the group, 64 hexadecimal characters")},
    {Text::GroupMemberNotHere, QT_TRANSLATE_NOOP3("Air", "%1 is not in the group now", "toast: an item of a member's menu found them gone from the group, and did nothing; %1 is their name")},
    {Text::GroupMemberShow, QT_TRANSLATE_NOOP3("Air", "Show their messages", "member menu")},
    {Text::GroupMemberHidden, QT_TRANSLATE_NOOP3("Air", "%1: messages hidden on this device", "toast: %1 is the member")},
    {Text::GroupMemberShown, QT_TRANSLATE_NOOP3("Air", "%1: messages shown again", "toast: %1 is the member")},
    {Text::GroupMembersCount, QT_TRANSLATE_N_NOOP3("Air", "%n member(s)", "group header: how many are in the group, you included"), true},
    {Text::GroupBytesOver, QT_TRANSLATE_N_NOOP3("Air", "%n byte(s) over the limit of a group message", "length counter of a group: Send waits until the text is shorter"), true},
    {Text::InviteSendCount, QT_TRANSLATE_N_NOOP3("Air", "Invite %n", "invitation list: the main button"), true},
    {Text::InviteSent, QT_TRANSLATE_N_NOOP3("Air", "%n invitation(s) sent", "toast after inviting"), true},
    {Text::InviteLater, QT_TRANSLATE_N_NOOP3("Air", "%n invitation(s) will go once the contacts are online", "toast after inviting: invitations kept for contacts who are offline"), true},
    {Text::NewGroupCreateInvite, QT_TRANSLATE_N_NOOP3("Air", "Create and invite %n", "New group: the main button with contacts chosen"), true},
    {Text::GroupObserverNoPrivate, QT_TRANSLATE_NOOP3("Air", "An observer cannot write here, not even privately: ask a moderator outside the group.", "group: why an observer cannot ask or answer in private messages, which toxcore refuses to observers")},
    {Text::FileAccept, QT_TRANSLATE_NOOP3("Air", "Accept", "file entry: receive the file")},
    {Text::FileDecline, QT_TRANSLATE_NOOP3("Air", "Decline", "file entry: refuse the file")},
    {Text::FilePause, QT_TRANSLATE_NOOP3("Air", "Pause", "file entry: pause the transfer")},
    {Text::FileResume, QT_TRANSLATE_NOOP3("Air", "Resume", "file entry: go on with a paused transfer")},
    {Text::FileCancel, QT_TRANSLATE_NOOP3("Air", "Cancel", "file entry: stop the transfer for good")},
    {Text::FileSendAgain, QT_TRANSLATE_NOOP3("Air", "Send again", "file entry: send a file of ours that was not sent")},
    {Text::FileOpen, QT_TRANSLATE_NOOP3("Air", "Open", "file entry: open the file that is here")},
    {Text::FileShowInFolder, QT_TRANSLATE_NOOP3("Air", "Show in folder", "file entry: open the folder that holds the file")},
    {Text::FileShow,
     QT_TRANSLATE_NOOP3("Air", "Show",
                        "file entry: a file of Khandaq Community that is on this computer already "
                        "and waits for a click: shows it")},
    {Text::FileLeft, QT_TRANSLATE_NOOP3("Air", "%1 left", "file entry while it moves: %1 is a size such as 1.2 MB")},
    {Text::FileProgress,
     QT_TRANSLATE_NOOP3("Air", "%1 of %2, %3/s, %4 left",
                        "file entry while it moves, 3 s into it: %1 what moved and %2 the size, "
                        "such as 1.2 GB; %3 a size moved each second; %4 a time such as 5 min")},
    {Text::FileEtaLessThanMinute, QT_TRANSLATE_NOOP3("Air", "less than a minute", "time left of a file that moves: 45 s or less")},
    {Text::FileEtaMinutes, QT_TRANSLATE_N_NOOP3("Air", "%n min", "time left of a file that moves, in minutes; short, as 5 min"), true},
    {Text::FileEtaHours, QT_TRANSLATE_N_NOOP3("Air", "%n h", "time left of a file that moves, in hours; short, as 1 h; minutes follow it"), true},
    {Text::FileEtaHoursMinutes, QT_TRANSLATE_NOOP3("Air", "%1 %2", "time left of a file that moves: %1 the hours, %2 the minutes, as 1 h 30 min")},
    {Text::FileEtaMoreThanDay, QT_TRANSLATE_NOOP3("Air", "more than a day", "time left of a file that moves: a day or more")},
    {Text::FilePaused, QT_TRANSLATE_NOOP3("Air", "Paused", "file entry: we paused the transfer")},
    {Text::FilePausedThere, QT_TRANSLATE_NOOP3("Air", "Paused on the other side", "file entry: the other person paused the transfer, only they can go on")},
    {Text::FileWaitsAccept, QT_TRANSLATE_NOOP3("Air", "Waits for %1 to accept it", "file entry of ours: %1 is the person who has to accept it")},
    {Text::FileWaitsMembers, QT_TRANSLATE_NOOP3("Air", "Waits for someone in the group to come online", "file entry of ours in a group where nobody else is online now: it goes when someone is")},
    {Text::FileDownloadStopped, QT_TRANSLATE_NOOP3("Air", "The download stopped", "file entry of theirs that broke or was cancelled")},
    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): why a file of theirs stopped coming.
    {Text::FileStoppedByYou, QT_TRANSLATE_NOOP3("Air", "You stopped the download.", "file entry of theirs the person stopped or declined")},
    {Text::FileStoppedSenderOffline, QT_TRANSLATE_NOOP3("Air", "%1 is offline. Download it again when they are back.", "file entry of theirs that stopped; %1 is its sender")},
    {Text::FileStoppedSilence, QT_TRANSLATE_NOOP3("Air", "Nothing came from %1 for a minute.", "file entry of theirs that stopped; %1 is its sender")},
    {Text::FileStoppedAppClosed, QT_TRANSLATE_NOOP3("Air", "The download stopped when Khandaq was closed.", "file entry of theirs that was under way as the app closed")},
    {Text::FileCancelledThere, QT_TRANSLATE_NOOP3("Air", "The sender cancelled it", "file entry of theirs: the person who sent it cancelled the transfer before it was all here")},
    {Text::FileNotSent, QT_TRANSLATE_NOOP3("Air", "Not sent", "file entry of ours that broke or was cancelled")},
    {Text::FileWaitsConnection,
     QT_TRANSLATE_NOOP3("Air", "Waiting for the connection",
                        "file entry, either way: the other person went offline in the middle of "
                        "the transfer; it goes on by itself from where it stopped once they are "
                        "back")},
    {Text::FileWaitsTap,
     QT_TRANSLATE_NOOP3("Air", "The file waits for your click",
                        "file entry, for a screen reader: a file of Khandaq Community that is on "
                        "this computer already; nothing of it shows before the click on Show")},
    {Text::FileNameAndSize, QT_TRANSLATE_NOOP3("Air", "%1, %2", "what a screen reader says for a file: %1 the name, %2 the size or the length")},
    {Text::FileSaveTitle, QT_TRANSLATE_NOOP3("Air", "Save the file", "title of the dialog that chooses where a received file goes")},
    {Text::GroupFileLimit, QT_TRANSLATE_NOOP3("Air", "A group takes files up to %1", "group: tooltip of the paperclip and the reason of a refusal; %1 is a size such as 200 MB")},
    {Text::FileNotSentTitle, QT_TRANSLATE_NOOP3("Air", "The file wasn't sent", "title of the dialog when a file could not be sent")},
    {Text::FileAcceptFailedTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't accept the file", "title of the dialog when a received file could not be saved")},
    {Text::FileOffline, QT_TRANSLATE_NOOP3("Air", "%1 is offline. A file goes only while you are both online.", "why a file was not sent: %1 is the person")},
    {Text::FileTooLarge, QT_TRANSLATE_NOOP3("Air", "%1 (%2) is too large: a file can be up to %3.", "why a file was not sent: %1 the file name, %2 its size, %3 the limit; sizes such as 200 MB")},
    {Text::FileEmpty, QT_TRANSLATE_NOOP3("Air", "%1 is empty: there is nothing to send.", "why a file was not sent: %1 the file name")},
    {Text::FileUnreadable, QT_TRANSLATE_NOOP3("Air", "%1 could not be read. Check that the file is still there and can be opened.", "why a file was not sent: %1 the file name")},
    {Text::MediaNotCleaned, QT_TRANSLATE_NOOP3("Air", "%1 couldn't be cleaned of its location, device and dates. As a file, it goes with them.", "why a photo or a video did not go as one: %1 the file name; the location, the device and the dates its camera wrote in it could not be taken out, and the dialog offers to send it as a file, as it is")},
    {Text::FilesSendAsFiles, QT_TRANSLATE_NOOP3("Air", "Send as files", "dialog before files go, when a photo or a video is among two or more files: the button between Add more and Send that sends every file as it is, a photo or a video with the location, the device and the dates its camera wrote in it; Send sends photos and videos without them")},
    {Text::MediaSendAsFile, QT_TRANSLATE_NOOP3("Air", "Send as a file", "the same button for one file; and the button that sends as a file, as it is, a photo or a video that could not be cleaned of its location, device and dates")},
    {Text::FileNotWritable, QT_TRANSLATE_NOOP3("Air", "This folder cannot be written to. Choose another one.", "why a received file could not be saved")},
    {Text::FileGroupNotConnected, QT_TRANSLATE_NOOP3("Air", "The group is not connected right now. Try again once it is.", "why a file was not sent to a group")},
    {Text::SavedSaving, QT_TRANSLATE_NOOP3("Air", "Saving to Saved Messages", "toast while files are still being copied into Saved Messages after 1 s")},
    {Text::SavedFilesFailed, QT_TRANSLATE_NOOP3("Air", "Could not save %1 of %2 files to Saved Messages", "toast when copies into Saved Messages failed: %1 how many failed, %2 how many there were")},
    {Text::FileNoSpace, QT_TRANSLATE_NOOP3("Air", "Not enough space: %1 needs %2, %3 free.", "why a file was not taken or saved: %1 the file name, %2 the space it needs, %3 the space free; sizes such as 2.25 GB")},
    {Text::FileTheirLimit, QT_TRANSLATE_NOOP3("Air", "Their Khandaq takes files up to %1.", "toast when an earlier Khandaq of the person refused a file of ours at once for its size; %1 is a size such as 200 MB")},
    {Text::FileDownloadAgain, QT_TRANSLATE_NOOP3("Air", "Download again", "file entry: ask the sender of a file that stopped, or was declined or cancelled here, for it again")},
    {Text::FileNotSentAgain, QT_TRANSLATE_NOOP3("Air", "%1 did not send it again. It may no longer be on their device.", "toast when a person did not offer a file again within 30 s of Download again: %1 is the person")},
    {Text::LongSendTitle, QT_TRANSLATE_NOOP3("Air", "Send to the group?", "title of the question before a send to a group that would take more than 15 minutes to reach everyone")},
    {Text::LongSendAbout, QT_TRANSLATE_NOOP3("Air", "About %1 to reach everyone.", "question before a long send to a group: %1 an estimate of the time until every member it goes to has the files, such as 15 h 17 min; one file or several")},
    {Text::LongSendMoreThanDay, QT_TRANSLATE_NOOP3("Air", "More than a day to reach everyone.", "question before a long send to a group: the estimate of the time until every member it goes to has the files is a day or more")},
    {Text::LongSendPersonal, QT_TRANSLATE_NOOP3("Air", "Send in a personal chat", "question before a long send to a group: send the same files to one person instead")},
    {Text::LongSendPersonalLimit, QT_TRANSLATE_NOOP3("Air", "A personal chat takes files up to %1.", "question before a long send to a group, when a file is too large for a personal chat: %1 the limit, such as 2 GB")},
    {Text::FileUpdateNotice, QT_TRANSLATE_NOOP3("Air", "%1 (%2): update Khandaq to get this file.", "a group text the desktop sends for members whose Khandaq is too old for a file over 200 MB: %1 the name of the file, %2 its size such as 1.2 GB; it must read exactly as the phones send it")},
    {Text::LongSendBlocked, QT_TRANSLATE_NOOP3("Air", "%1 is blocked on this device: the files were not sent.", "after Send in a personal chat: %1 the person chosen, whom this device blocked")},
    {Text::FileIncomingOverLimit, QT_TRANSLATE_NOOP3("Air", "A file of %1 did not come in: the limit is %2", "toast when a file the person offered was refused for its size: %1 its size, %2 the limit; sizes such as 2 GB")},
    {Text::FilesSendTitle, QT_TRANSLATE_N_NOOP3("Air", "Send %n file(s)?", "dialog before files go: the title; the files are listed under it, then Cancel and Send"), true},
    {Text::FilesSendMore, QT_TRANSLATE_N_NOOP3("Air", "%n more file(s)", "dialog before files go: under the files listed, how many more go with them"), true},
    {Text::FilesAddMore, QT_TRANSLATE_NOOP3("Air", "Add more", "dialog before files go: the button between Cancel and Send that opens the system dialog again; the files chosen there join the list")},
    // KHANDAQ (parity MED-02, 10.12.2026): a photo cropped and turned before it goes, in the phones' words.
    {Text::PhotoEdit, QT_TRANSLATE_NOOP3("Air", "Edit photo", "dialog before files go: the button on the line or the square of a photo that opens the menu of its editors, Crop and rotate and Draw and write")},
    {Text::PhotoEditFailed, QT_TRANSLATE_NOOP3("Air", "Couldn't edit photo", "toast when the photo chosen to be edited before it goes could not be read, or its edit could not be written")},
    {Text::PhotoCropTitle, QT_TRANSLATE_NOOP3("Air", "Crop and rotate", "the editor of a photo before it goes: its title, between Cancel and Done, and the item of the menu of Edit photo that opens it")},
    {Text::PhotoCropArea, QT_TRANSLATE_NOOP3("Air", "Crop", "the editor of a photo before it goes: what a screen reader says for the photo with its frame, which the arrow keys move")},
    {Text::PhotoCropOriginal, QT_TRANSLATE_NOOP3("Air", "Original", "the editor of a photo before it goes: the frame held to the photo's own proportions, beside 1:1, 4:3 and 16:9")},
    {Text::PhotoCropRotate, QT_TRANSLATE_NOOP3("Air", "Rotate", "the editor of a photo before it goes: turns the photo a quarter to the left")},
    {Text::PhotoCropSetBack, QT_TRANSLATE_NOOP3("Air", "Set back", "the editor of a photo before it goes: takes back every crop and turn, the photo as it was chosen")},
    {Text::PhotoCropCancel, QT_TRANSLATE_NOOP3("Air", "Cancel", "the editor of a photo before it goes: closes it and keeps the photo as it was before it opened")},
    {Text::PhotoCropDone, QT_TRANSLATE_NOOP3("Air", "Done", "the editor of a photo before it goes: closes it, and the photo goes cropped and turned so")},
    // KHANDAQ (parity MED-02, 11.12.2026): Draw and write on a photo before it goes, in the phones' words.
    {Text::PhotoMarkupTitle, QT_TRANSLATE_NOOP3("Air", "Draw and write", "the second editor of a photo before it goes: its title, between Cancel and Done, and the item of the menu of Edit photo that opens it")},
    {Text::PhotoMarkupArea, QT_TRANSLATE_NOOP3("Air", "Photo", "Draw and write: what a screen reader says for the photo drawn on, where the arrow keys move the words put last")},
    {Text::PhotoMarkupCancel, QT_TRANSLATE_NOOP3("Air", "Cancel", "Draw and write: closes it and keeps the photo as it was before it opened")},
    {Text::PhotoMarkupDone, QT_TRANSLATE_NOOP3("Air", "Done", "Draw and write: closes it, and the photo goes with what was drawn and written on it")},
    {Text::PhotoMarkupUndo, QT_TRANSLATE_NOOP3("Air", "Undo", "Draw and write: takes back the last line or words put on the photo")},
    {Text::PhotoMarkupText, QT_TRANSLATE_NOOP3("Air", "Text", "Draw and write: the button that puts words on the photo, asking for them first")},
    {Text::PhotoMarkupAddText, QT_TRANSLATE_NOOP3("Air", "Add text", "Draw and write: the title of the question that asks for the words to put on the photo")},
    {Text::PhotoMarkupTextHint, QT_TRANSLATE_NOOP3("Air", "Type the words", "Draw and write: the placeholder of the field of Add text")},
    {Text::PhotoMarkupTextOk, QT_TRANSLATE_NOOP3("Air", "OK", "Draw and write: puts the words typed in Add text in the middle of the photo")},
    {Text::PhotoMarkupWhite, QT_TRANSLATE_NOOP3("Air", "White", "Draw and write: a colour of the lines and the words, a swatch under the photo")},
    {Text::PhotoMarkupBlack, QT_TRANSLATE_NOOP3("Air", "Black", "Draw and write: a colour of the lines and the words, a swatch under the photo")},
    {Text::PhotoMarkupRed, QT_TRANSLATE_NOOP3("Air", "Red", "Draw and write: a colour of the lines and the words, a swatch under the photo")},
    {Text::PhotoMarkupYellow, QT_TRANSLATE_NOOP3("Air", "Yellow", "Draw and write: a colour of the lines and the words, a swatch under the photo")},
    {Text::PhotoMarkupGreen, QT_TRANSLATE_NOOP3("Air", "Green", "Draw and write: a colour of the lines and the words, a swatch under the photo")},
    {Text::PhotoMarkupBlue, QT_TRANSLATE_NOOP3("Air", "Blue", "Draw and write: a colour of the lines and the words, a swatch under the photo")},
    // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 8): video messages, the circles.
    {Text::VideoMessage, QT_TRANSLATE_NOOP3("Air", "Video message", "a round video message, a circle: its kind, as a reply quotes it")},
    {Text::VideoMessageLength, QT_TRANSLATE_NOOP3("Air", "Video message, %1", "the chat list: the last entry is a video message; %1 its length such as 0:12")},
    {Text::VideoMessageFrom, QT_TRANSLATE_NOOP3("Air", "Video message, %1, from %2", "what a screen reader says for a video message of someone else: %1 its length such as 0:12, %2 who sent it")},
    {Text::VideoMessageNotPlayed, QT_TRANSLATE_NOOP3("Air", "Not played yet", "what a screen reader says after a video message of someone else not yet played with sound to its end")},
    {Text::VideoMessagePlay, QT_TRANSLATE_NOOP3("Air", "Play", "video message: plays it with sound, the action a screen reader offers")},
    // KHANDAQ (MED-04): the controls of a video in the viewer, the words the phones' viewers say.
    {Text::VideoPlay, QT_TRANSLATE_NOOP3("Air", "Play", "the viewer of a video: the button that plays it")},
    {Text::VideoPause, QT_TRANSLATE_NOOP3("Air", "Pause", "the viewer of a video: the button that pauses it")},
    {Text::VideoMute, QT_TRANSLATE_NOOP3("Air", "Mute the sound", "the viewer of a video: the button that turns its sound off")},
    {Text::VideoUnmute, QT_TRANSLATE_NOOP3("Air", "Unmute the sound", "the viewer of a video: the button that turns its sound back on")},
    {Text::VideoVolume, QT_TRANSLATE_NOOP3("Air", "Volume", "the viewer of a video: the slider of its loudness")},
    {Text::VideoPosition, QT_TRANSLATE_NOOP3("Air", "Playback position", "the viewer of a video: what a screen reader calls the bar of where it stands")},
    {Text::VideoMore, QT_TRANSLATE_NOOP3("Air", "More", "the viewer of a video: the button of its menu")},
    {Text::VideoOpenElsewhere, QT_TRANSLATE_NOOP3("Air", "Open in another app", "the viewer of a video: its menu, plays the file in the player of the system")},
    {Text::RecordVideo, QT_TRANSLATE_NOOP3("Air", "Record a video message", "the button at the end of the message field when it is switched to the camera: its name")},
    {Text::RecordSwitchToVideo, QT_TRANSLATE_NOOP3("Air", "Switch to video messages", "the button at the end of the message field: its menu, and what a click does while it shows the microphone")},
    {Text::RecordSwitchToVoice, QT_TRANSLATE_NOOP3("Air", "Switch to voice messages", "the button at the end of the message field: its menu, and what a click does while it shows the camera")},
    {Text::RecordButtonHint, QT_TRANSLATE_NOOP3("Air", "Hold to record. Click to switch between voice and video messages.", "the tooltip of the button at the end of the message field, and a note shown once, the first time a click switches it")},
    {Text::RecordSlideToCancel, QT_TRANSLATE_NOOP3("Air", "Slide to cancel", "in place of the message field while the button is held to record: moving the pointer to the start of the line cancels")},
    {Text::RecordHoldTooShort, QT_TRANSLATE_NOOP3("Air", "Too short. Hold longer, or slide up to record hands-free.", "toast when the button was held to record for less than a second: nothing was sent")},
    {Text::CircleSwitchCamera, QT_TRANSLATE_NOOP3("Air", "Switch camera", "button under the video message being recorded: turns to another camera")},
    {Text::CircleStop, QT_TRANSLATE_NOOP3("Air", "Stop", "button while a video message is recorded hands-free: ends it and shows it before it is sent")},
    {Text::CircleCancel, QT_TRANSLATE_NOOP3("Air", "Cancel", "the trash while a video message is recorded: drops it, nothing is sent")},
    {Text::CircleDelete, QT_TRANSLATE_NOOP3("Air", "Delete", "the trash while a recorded video message is shown before it is sent: drops it")},
    {Text::CircleAccess, QT_TRANSLATE_NOOP3("Air", "Khandaq needs the camera and the microphone to record a video message.", "dialog when the system refuses the camera or the microphone for a video message")},
    {Text::CircleFailed, QT_TRANSLATE_NOOP3("Air", "The video message could not be recorded.", "toast when the camera gave no picture or the video message could not be written")},
    {Text::VoiceNote, QT_TRANSLATE_NOOP3("Air", "Voice message", "the name a voice note shows and a screen reader says")},
    {Text::QuotedAudio, QT_TRANSLATE_NOOP3("Air", "Audio", "the quote of a reply to an audio file (an mp3): the kind of file it answers, as the phones say it")},
    {Text::FileWithoutName, QT_TRANSLATE_NOOP3("Air", "File", "a file without a name (an empty one, or only an extension such as .pdf): the word its entry shows and a screen reader says in place of its name, before its size")},
    {Text::VoiceTooShort, QT_TRANSLATE_NOOP3("Air", "Too short: a voice message lasts at least a second", "toast when a voice message was shorter than a second")},
    {Text::VoiceNoMicrophone, QT_TRANSLATE_NOOP3("Air", "No microphone: check that one is connected", "toast when no microphone could be opened for a voice message")},
    {Text::VoiceOffline, QT_TRANSLATE_NOOP3("Air", "%1 is offline. A voice message goes only while you are both online.", "why a voice message cannot be recorded or sent now: %1 is the person")},
    {Text::VoiceMicMessage, QT_TRANSLATE_NOOP3("Air", "Without the microphone a voice message cannot be recorded. Allow it in System Settings: Privacy and Security, Microphone.", "dialog when macOS refuses the microphone for a voice message")},
    {Text::VoiceNotSaved, QT_TRANSLATE_NOOP3("Air", "The voice message could not be saved", "dialog when a recorded voice message could not be written to disk")},
    {Text::VoiceLimitSent, QT_TRANSLATE_NOOP3("Air", "A voice message lasts up to 5 minutes: this one was sent", "toast when a voice message reached its longest length and went by itself")},
    {Text::VoiceListen, QT_TRANSLATE_NOOP3("Air", "Listen", "voice note: plays it")},
    {Text::VoicePause, QT_TRANSLATE_NOOP3("Air", "Pause", "voice note: pauses it")},
    {Text::VoicePositionOfLength, QT_TRANSLATE_NOOP3("Air", "%1 of %2", "voice note: what a screen reader says of the knob on the wave; %1 is where it stands, %2 the length of the note, both as 0:12")},
    {Text::VoiceSpeedName, QT_TRANSLATE_NOOP3("Air", "Playback speed", "voice note or audio file: what a screen reader says for the button of its speed, and its tooltip")},
    {Text::VoiceFailedTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't play the voice message", "title of the dialog when a voice note can be played neither here nor by the system")},
    {Text::TryAgain, QT_TRANSLATE_NOOP3("Air", "Try again.", "what to do after an error that has no other advice")},
    {Text::Ok, QT_TRANSLATE_NOOP3("Air", "OK", "button that closes an error dialog")},
    {Text::Details, QT_TRANSLATE_NOOP3("Air", "Details", "error dialog: shows the code for support")},
    {Text::SupportCode, QT_TRANSLATE_NOOP3("Air", "Code for support: %1", "error dialog: %1 is a code such as toxav_call 2")},
    {Text::CopyCode, QT_TRANSLATE_NOOP3("Air", "Copy", "error dialog: copies the code for support")},
    {Text::CallEntry, QT_TRANSLATE_NOOP3("Air", "Call, %1", "a call in the transcript: %1 is its length such as 4:12")},
    {Text::CallEntryCutOff, QT_TRANSLATE_NOOP3("Air", "Call, %1, cut off", "a call in the transcript that ended by an error: %1 is its length")},
    {Text::CallMissed, QT_TRANSLATE_NOOP3("Air", "Missed call", "a call of theirs in the transcript that nobody answered")},
    {Text::CallNoAnswer, QT_TRANSLATE_NOOP3("Air", "No answer", "a call of ours in the transcript that nobody answered")},
    {Text::CallOutgoing, QT_TRANSLATE_NOOP3("Air", "Outgoing call", "a call of ours in the transcript, written by an older version")},
    {Text::CallIncoming, QT_TRANSLATE_NOOP3("Air", "Incoming call", "a call of theirs: the band while it rings, and in the transcript of an older version")},
    {Text::CallCalling, QT_TRANSLATE_NOOP3("Air", "Calling", "the call band while our call rings")},
    {Text::CallOfflineTitle, QT_TRANSLATE_NOOP3("Air", "%1 is offline: the call will not get through", "question before calling someone offline: %1 is the person")},
    {Text::CallOfflineWait, QT_TRANSLATE_NOOP3("Air", "You can wait here: the call starts once they are online.", "question before calling someone offline")},
    {Text::CallOfflineWaitWake, QT_TRANSLATE_NOOP3("Air", "You can wait here: their phone gets a signal with no text, and the call starts once they are online.", "question before calling someone offline, when a wake goes to their phone (NOT-03)")},
    {Text::CallWaitAction, QT_TRANSLATE_NOOP3("Air", "Wait and call", "button: wait for the person and call once they are online")},
    {Text::CallWaiting, QT_TRANSLATE_NOOP3("Air", "Waiting for %1 to come online", "the call band while it waits: %1 is the person")},
    {Text::CallWaitingNote, QT_TRANSLATE_NOOP3("Air", "The call starts on its own once they are online.", "the call band while it waits")},
    {Text::CallWaitingNoteWake, QT_TRANSLATE_NOOP3("Air", "A signal with no text went to their phone. The call starts on its own once they are online.", "the call band while it waits, when a wake goes to their phone (NOT-03)")},
    {Text::CallCancel, QT_TRANSLATE_NOOP3("Air", "Cancel", "the call band: stop waiting for the person")},
    {Text::CallMicTitle, QT_TRANSLATE_NOOP3("Air", "No access to the microphone", "title of the dialog when macOS refuses the microphone")},
    {Text::CallMicMessage, QT_TRANSLATE_NOOP3("Air", "Without the microphone the other person will not hear you. Allow it in System Settings: Privacy and Security, Microphone.", "dialog when macOS refuses the microphone")},
    {Text::CallCameraTitle, QT_TRANSLATE_NOOP3("Air", "No access to the camera", "title of the dialog when macOS refuses the camera")},
    {Text::CallCameraMessage, QT_TRANSLATE_NOOP3("Air", "Without the camera the other person will not see you; the call can go with sound. Allow it in System Settings: Privacy and Security, Camera.", "dialog when macOS refuses the camera")},
    {Text::CallOpenSettings, QT_TRANSLATE_NOOP3("Air", "Open Settings", "button that opens the privacy settings of the system")},
    {Text::CallAudioOnly, QT_TRANSLATE_NOOP3("Air", "Call without video", "button: a video call goes with sound alone")},
    {Text::CallAnswer, QT_TRANSLATE_NOOP3("Air", "Answer", "the call band of an incoming call")},
    {Text::CallAnswerVideo, QT_TRANSLATE_NOOP3("Air", "With video", "the call band of an incoming video call: answer with our camera on")},
    {Text::CallDecline, QT_TRANSLATE_NOOP3("Air", "Decline", "the call band of an incoming call")},
    {Text::CallEnd, QT_TRANSLATE_NOOP3("Air", "End", "the call band: ends the call, or stops ours that rings")},
    {Text::CallMicMute, QT_TRANSLATE_NOOP3("Air", "Mute the microphone", "the call band")},
    {Text::CallMicUnmute, QT_TRANSLATE_NOOP3("Air", "Unmute the microphone", "the call band")},
    {Text::CallSoundMute, QT_TRANSLATE_NOOP3("Air", "Mute the sound", "the call band: the other person's voice")},
    {Text::CallSoundUnmute, QT_TRANSLATE_NOOP3("Air", "Unmute the sound", "the call band: the other person's voice")},
    {Text::CallStartFailedTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't start the call", "title of the dialog when a call could not start")},
    {Text::CallAnswerFailedTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't answer the call", "title of the dialog when a call could not be answered")},
    {Text::CallAlreadyOn, QT_TRANSLATE_NOOP3("Air", "A call with this person is already on.", "why a call could not start")},
    {Text::CallNotCalling, QT_TRANSLATE_NOOP3("Air", "%1 is no longer calling.", "why a call could not be answered: the person hung up first")},
    {Text::CallMicrophone, QT_TRANSLATE_NOOP3("Air", "Microphone", "the video call stage: the switch of our microphone, under its circle")},
    {Text::CallSound, QT_TRANSLATE_NOOP3("Air", "Sound", "the video call stage: the switch of the other person's voice, under its circle")},
    {Text::CallSelfView, QT_TRANSLATE_NOOP3("Air", "Self view", "the video call stage: shows or hides the small box with our own video, under its circle")},
    {Text::CallMessages, QT_TRANSLATE_NOOP3("Air", "Messages", "the video call stage: shows or hides the conversation under the video, under its circle")},
    {Text::CallFullScreen, QT_TRANSLATE_NOOP3("Air", "Full screen", "the video call stage: the switch between the window and the full screen, under its circle")},
    {Text::CallLinkDirect, QT_TRANSLATE_NOOP3("Air", "Direct link", "the video call stage in full screen: the link under the timer")},
    {Text::CallLinkRelay, QT_TRANSLATE_NOOP3("Air", "Via a relay", "the video call stage in full screen: the link under the timer")},
    {Text::CallLinkNone, QT_TRANSLATE_NOOP3("Air", "No link right now", "the video call stage in full screen: the link under the timer")},
    {Text::YouQr, QT_TRANSLATE_NOOP3("Air", "QR code of your ID", "You: what a screen reader says for the QR code")},
    {Text::YouCopyId, QT_TRANSLATE_NOOP3("Air", "Copy ID", "You: copies your whole ID")},
    {Text::YouIdCopied, QT_TRANSLATE_NOOP3("Air", "ID copied", "You: toast after Copy ID")},
    {Text::YouCopyQr, QT_TRANSLATE_NOOP3("Air", "Copy QR code", "You: copies the picture of the QR code")},
    {Text::YouQrCopied, QT_TRANSLATE_NOOP3("Air", "QR code copied", "You: toast after Copy QR code")},
    {Text::YouSaveQr, QT_TRANSLATE_NOOP3("Air", "Save QR code", "You: saves the picture of the QR code to a file; also the title of the save dialog")},
    {Text::YouQrFilter, QT_TRANSLATE_NOOP3("Air", "PNG image (*.png)", "You: file type of the saved QR code; keep (*.png)")},
    {Text::YouQrSaved, QT_TRANSLATE_NOOP3("Air", "QR code saved", "You: toast after Save QR code")},
    {Text::YouQrSaveFailedTitle, QT_TRANSLATE_NOOP3("Air", "The QR code wasn't saved", "You: title of the error when the QR code could not be saved")},
    {Text::YouPhoto, QT_TRANSLATE_NOOP3("Air", "Profile photo", "You: what a screen reader says for your photo")},
    {Text::YouPhotoHint, QT_TRANSLATE_NOOP3("Air", "Changes the photo", "You: what a click on the photo does")},
    {Text::YouPhotoChoose, QT_TRANSLATE_NOOP3("Air", "Choose a photo", "You: menu of the photo; also the title of the file dialog")},
    {Text::YouPhotoRemove, QT_TRANSLATE_NOOP3("Air", "Remove the photo", "You: menu of the photo")},
    {Text::YouPhotoFilter, QT_TRANSLATE_NOOP3("Air", "Images (%1)", "You: file type filter of the photo dialog; %1 is the list of extensions")},
    {Text::YouPhotoFailedTitle, QT_TRANSLATE_NOOP3("Air", "The photo wasn't changed", "You: title of the error when a photo could not be set")},
    {Text::YouPhotoUnreadable, QT_TRANSLATE_NOOP3("Air", "This file can't be read as a picture. Choose another one.", "You: why a photo could not be set")},
    {Text::YouPhotoTooLarge, QT_TRANSLATE_NOOP3("Air", "The picture is too large. Choose a smaller one.", "You: why a photo could not be set")},
    {Text::YouName, QT_TRANSLATE_NOOP3("Air", "Name", "You: label of the name field")},
    {Text::YouNamePlaceholder, QT_TRANSLATE_NOOP3("Air", "Your name", "You: placeholder of the name field")},
    {Text::YouStatus, QT_TRANSLATE_NOOP3("Air", "Status", "You: label of the status field")},
    {Text::YouStatusPlaceholder, QT_TRANSLATE_NOOP3("Air", "A line your contacts see", "You: placeholder of the status field")},
    {Text::YouSaved, QT_TRANSLATE_NOOP3("Air", "Saved", "You: toast once the name or the status is saved")},
    {Text::YouDetails, QT_TRANSLATE_NOOP3("Air", "Details", "You: section with the parts of your ID")},
    {Text::YouConnection, QT_TRANSLATE_NOOP3("Air", "Connection", "You, Details: row, how our node is linked (the Link row of Settings, Network)")},
    {Text::YouPresenceOnline, QT_TRANSLATE_NOOP3("Air", "Online", "You: the state pill, our node is online (directly or via a relay)")},
    {Text::YouPresenceOffline, QT_TRANSLATE_NOOP3("Air", "Offline", "You: the state pill, the computer has no network")},
    {Text::YouPartKey, QT_TRANSLATE_NOOP3("Air", "Key", "You: the first part of the ID, 64 characters")},
    {Text::YouPartAntispam, QT_TRANSLATE_NOOP3("Air", "Antispam", "You: the second part of the ID, 8 characters")},
    {Text::YouPartCheck, QT_TRANSLATE_NOOP3("Air", "Check", "You: the last part of the ID, 4 characters")},
    // KHANDAQ (links, task 11): docs/LINKS.md §4.1, §5, §7, §9.2, §10.
    {Text::YouCopyLink, QT_TRANSLATE_NOOP3("Air", "Copy link", "You: copies the link to your profile, https://khandaq.org/u#...")},
    {Text::YouLinkCopied, QT_TRANSLATE_NOOP3("Air", "Link copied", "You: toast after Copy link")},
    {Text::YouShare, QT_TRANSLATE_NOOP3("Air", "Share profile", "You: button with a menu of the ways to share your link")},
    {Text::YouCopyInvitation, QT_TRANSLATE_NOOP3("Air", "Copy invitation", "You, Share profile: copies a sentence with your link, ready to send")},
    {Text::YouInvitationCopied, QT_TRANSLATE_NOOP3("Air", "Invitation copied", "You: toast after Copy invitation")},
    {Text::YouInvitationText, QT_TRANSLATE_NOOP3("Air", "Add me on Khandaq: %1", "the sentence Copy invitation copies; %1 is the link")},
    {Text::YouResetLink, QT_TRANSLATE_NOOP3("Air", "Reset link", "You, Share profile: changes the antispam, so old links stop working")},
    {Text::YouResetLinkTitle, QT_TRANSLATE_NOOP3("Air", "Reset your link?", "You: question before resetting the link")},
    {Text::YouResetLinkMessage, QT_TRANSLATE_NOOP3("Air", "Old links, QR codes and your old ID will stop taking new requests. Your contacts stay.", "You: consequence of resetting the link, the one change of the antispam")},
    {Text::YouResetLinkAction, QT_TRANSLATE_NOOP3("Air", "Reset", "You: the verb of the question before resetting the link")},
    {Text::YouLinkReset, QT_TRANSLATE_NOOP3("Air", "Link reset: share the new one", "You: toast after resetting the link")},
    {Text::YouPageTitle, QT_TRANSLATE_NOOP3("Air", "My profile", "My profile: the title of the page about yourself")},
    {Text::YouQrTitle, QT_TRANSLATE_NOOP3("Air", "My QR code", "My profile: the title of the card of your QR code, and of the code full screen")},
    {Text::YouQrScan, QT_TRANSLATE_NOOP3("Air", "Scan to add me", "My profile: under the title of the card of your QR code")},
    {Text::YouQrOpens, QT_TRANSLATE_NOOP3("Air", "Opens the code full screen", "My profile: what a screen reader says the card of your QR code does")},
    {Text::YouMore, QT_TRANSLATE_NOOP3("Air", "More", "My profile: the button with three dots and its menu")},
    {Text::YouEditName, QT_TRANSLATE_NOOP3("Air", "Edit name", "My profile: menu item and button that put the caret in your name")},
    {Text::YouEditStatus, QT_TRANSLATE_NOOP3("Air", "Edit status", "My profile: menu item and button that put the caret in your status")},
    {Text::YouChangePhoto, QT_TRANSLATE_NOOP3("Air", "Change photo", "My profile: menu item that offers to change your photo")},
    {Text::YouShowQr, QT_TRANSLATE_NOOP3("Air", "Show QR code", "My profile: menu item that opens your QR code full screen")},
    {Text::YouIdLoading, QT_TRANSLATE_NOOP3("Air", "Loading your ID", "My profile: on the card of the QR code before your ID exists")},
    {Text::LinkCardTitle, QT_TRANSLATE_NOOP3("Air", "Invitation", "the card a link to a person opens: its title")},
    {Text::LinkGroupCardTitle, QT_TRANSLATE_NOOP3("Air", "Group invitation", "the card a link to a group opens: its title")},
    {Text::LinkErrorTitle, QT_TRANSLATE_NOOP3("Air", "Khandaq link", "the card of a link that cannot be opened: its title")},
    {Text::LinkNameFromLink, QT_TRANSLATE_NOOP3("Air", "Name given in the link", "link card: under a name that only the link says, which anyone can write")},
    {Text::LinkContactFallback, QT_TRANSLATE_NOOP3("Air", "Contact %1", "link card: a person whose link gives no name; %1 is the end of their key, #A1B2C3")},
    {Text::LinkGroupFallback, QT_TRANSLATE_NOOP3("Air", "Group %1", "link card: a group whose link gives no name; %1 is the end of its key, #A1B2C3")},
    {Text::LinkShowWholeId, QT_TRANSLATE_NOOP3("Air", "Show the whole ID", "link card: shows the whole ID or key the link holds")},
    {Text::LinkSelf, QT_TRANSLATE_NOOP3("Air", "This is your own link.", "link card: the link is to your own profile")},
    {Text::LinkBlocked, QT_TRANSLATE_NOOP3("Air", "You blocked this person.", "link card: the person is blocked on this device")},
    {Text::LinkRequestSent, QT_TRANSLATE_NOOP3("Air", "Request sent, waiting for a reply.", "link card: our request to the person has not been accepted yet")},
    {Text::LinkRequestReceived, QT_TRANSLATE_NOOP3("Air", "This person has already sent you a request.", "link card: their request waits in Requests")},
    {Text::LinkAcceptRequest, QT_TRANSLATE_NOOP3("Air", "Accept request", "link card: accepts the request the person sent")},
    {Text::LinkAddContact, QT_TRANSLATE_NOOP3("Air", "Add to contacts", "link card: sends a contact request, as New contact does")},
    {Text::LinkJoinGroup, QT_TRANSLATE_NOOP3("Air", "Join the group", "link card: joins a group open to anyone with its key")},
    {Text::LinkSendMessage, QT_TRANSLATE_NOOP3("Air", "Send a message", "link card: opens the chat with a contact")},
    {Text::LinkDamaged, QT_TRANSLATE_NOOP3("Air", "The link is damaged or cut short. Ask for it to be sent again.", "link card: the link does not check out")},
    {Text::LinkUpdate, QT_TRANSLATE_NOOP3("Air", "This link needs a newer version of Khandaq. Update the app.", "link card: the link is of a kind or version this app does not know")},
    {Text::LinkNotKhandaq, QT_TRANSLATE_NOOP3("Air", "This is not a Khandaq link.", "link card, or the paste of first launch: the text holds no link of ours")},
    {Text::LinkEnterId, QT_TRANSLATE_NOOP3("Air", "Enter an ID yourself", "link card of a damaged link: opens an empty New contact")},
    {Text::LinkGetUpdate, QT_TRANSLATE_NOOP3("Air", "Download the new version", "link card of a link for a newer app: opens the download page of khandaq.org")},
    {Text::StartInviteQuestion, QT_TRANSLATE_NOOP3("Air", "Have an invitation link?", "first launch, ID ready: over the button that pastes a link someone sent")},
    {Text::StartInvitePaste, QT_TRANSLATE_NOOP3("Air", "Paste an invitation link", "first launch, ID ready: reads the clipboard only when pressed")},
    {Text::YouPassword, QT_TRANSLATE_NOOP3("Air", "Password", "You: section of the profile password")},
    {Text::YouPasswordOn, QT_TRANSLATE_NOOP3("Air", "The profile and its history are encrypted with this password.", "You: under Password while the profile has one")},
    {Text::YouPasswordOff, QT_TRANSLATE_NOOP3("Air", "The profile has no password: its files on this device are not encrypted.", "You: under Password while the profile has none")},
    {Text::YouPasswordSet, QT_TRANSLATE_NOOP3("Air", "Set a password", "You: button while the profile has no password")},
    {Text::YouPasswordChange, QT_TRANSLATE_NOOP3("Air", "Change password", "You: button while the profile has a password")},
    {Text::YouPasswordNew, QT_TRANSLATE_NOOP3("Air", "Type the new password twice.", "You: title of the dialog that takes a new password")},
    {Text::YouPasswordChanged, QT_TRANSLATE_NOOP3("Air", "Password saved", "You: toast after setting or changing the password")},
    {Text::YouPasswordRemove, QT_TRANSLATE_NOOP3("Air", "Remove password", "You: button")},
    {Text::YouPasswordRemoveTitle, QT_TRANSLATE_NOOP3("Air", "Remove the password?", "You: question before removing the password")},
    {Text::YouPasswordRemoveMessage, QT_TRANSLATE_NOOP3("Air", "The profile and its history are then stored unencrypted, and anyone who opens the app on this computer can get into it.", "You: consequence of removing the password")},
    {Text::YouPasswordRemoveAction, QT_TRANSLATE_NOOP3("Air", "Remove", "You: the verb of the question before removing the password")},
    {Text::YouPasswordRemoved, QT_TRANSLATE_NOOP3("Air", "Password removed", "You: toast after removing the password")},
    {Text::YouPasswordFailedTitle, QT_TRANSLATE_NOOP3("Air", "The password wasn't changed", "You: title of the error when the password could not change")},
    {Text::YouPasswordFailedMessage, QT_TRANSLATE_NOOP3("Air", "The history could not take the new password. Try again.", "You: why the password could not change")},
    {Text::YouFile, QT_TRANSLATE_NOOP3("Air", "Profile file", "You: section of the file the profile is kept in")},
    {Text::YouRename, QT_TRANSLATE_NOOP3("Air", "Rename", "You: renames the profile file")},
    {Text::YouRenameTitle, QT_TRANSLATE_NOOP3("Air", "Rename the profile", "You: title of the rename dialog")},
    {Text::YouRenameLabel, QT_TRANSLATE_NOOP3("Air", "New name of the profile file", "You: label of the field in the rename dialog")},
    {Text::YouRenamed, QT_TRANSLATE_NOOP3("Air", "Profile renamed", "You: toast after renaming the profile")},
    {Text::YouRenameFailedTitle, QT_TRANSLATE_NOOP3("Air", "The profile wasn't renamed", "You: title of the error when the profile could not be renamed")},
    {Text::YouRenameExists, QT_TRANSLATE_NOOP3("Air", "A profile named %1 already exists. Choose another name.", "You: why the profile could not be renamed")},
    {Text::YouRenameError, QT_TRANSLATE_NOOP3("Air", "The profile file couldn't be renamed. Try another name.", "You: why the profile could not be renamed when no other profile has the name")},
    {Text::YouExport, QT_TRANSLATE_NOOP3("Air", "Export profile", "You, and Settings, Profile transfer: saves a copy of the profile file; also the title of the file dialog")},
    {Text::YouExportNote, QT_TRANSLATE_NOOP3("Air", "The profile file holds your ID and contacts. Chat history stays on this device.", "You: under the profile file")},
    {Text::YouExportFilter, QT_TRANSLATE_NOOP3("Air", "Tox profile (*.tox)", "You: file type of an exported profile; keep (*.tox)")},
    {Text::YouExported, QT_TRANSLATE_NOOP3("Air", "Profile exported", "You: toast after exporting the profile")},
    {Text::YouExportFailedTitle, QT_TRANSLATE_NOOP3("Air", "The profile wasn't exported", "You: title of the error when the profile could not be saved")},
    {Text::YouNotWritable, QT_TRANSLATE_NOOP3("Air", "This folder can't be written to. Choose another one.", "You: why a file could not be saved")},
    {Text::YouLogout, QT_TRANSLATE_NOOP3("Air", "Log out", "You: button; also the verb of its question")},
    {Text::YouLogoutTitle, QT_TRANSLATE_NOOP3("Air", "Log out of the profile?", "You: question before logging out")},
    {Text::YouLogoutMessage, QT_TRANSLATE_NOOP3("Air", "The profile stays on this device; you can log in again with its password.", "You: what logging out means, under the button and in its question")},
    {Text::YouLogoutMessageNoPassword, QT_TRANSLATE_NOOP3("Air", "The profile stays on this device. It has no password, so anyone who opens the app on this computer can get back into it.", "You: what logging out means for a profile without a password")},
    {Text::YouDelete, QT_TRANSLATE_NOOP3("Air", "Delete the profile from this device", "You: button at the bottom")},
    {Text::YouDeleteTitle, QT_TRANSLATE_NOOP3("Air", "Delete the profile from this device?", "You: question before deleting the profile")},
    {Text::YouDeleteMessage, QT_TRANSLATE_NOOP3("Air", "%1: the profile, its contacts and history are erased from this computer. Without an exported copy they cannot be brought back.", "You: consequence of deleting; %1 is the name of the profile")},
    {Text::YouDeleteFailedTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't delete the profile", "You: title of the error when files of the profile stayed")},
    {Text::YouDeleteLeftFiles, QT_TRANSLATE_NOOP3("Air", "These files are still on this device: %1. Remove them by hand.", "You: the files that could not be deleted, separated by commas")},
    {Text::StartStep, QT_TRANSLATE_NOOP3("Air", "Step %1 of %2", "first launch: screen reader name of the progress; %1 is the step, %2 the number of steps")},
    {Text::StartBack, QT_TRANSLATE_NOOP3("Air", "Back", "start window: the button that goes back a page")},
    {Text::StartNameTitle, QT_TRANSLATE_NOOP3("Air", "What should we call you", "first launch, step 1: title")},
    {Text::StartNameBody, QT_TRANSLATE_NOOP3("Air", "Only the people you add will see this name.", "first launch, step 1: under the title")},
    {Text::StartNamePlaceholder, QT_TRANSLATE_NOOP3("Air", "Name", "first launch, step 1: placeholder of the name field")},
    {Text::StartNameFirst, QT_TRANSLATE_NOOP3("Air", "Type a name first.", "first launch, step 1: why Next waits")},
    {Text::StartNext, QT_TRANSLATE_NOOP3("Air", "Next", "start window: the main button that goes on to the next step")},
    {Text::StartMoveProfile, QT_TRANSLATE_NOOP3("Air", "Move a profile from another device", "start window: quiet button that moves a profile file in")},
    {Text::StartPhotoHint, QT_TRANSLATE_NOOP3("Air", "Add a photo (optional)", "first launch, step 1: what a click on the photo tile at the start of the name does; the photo can be skipped")},
    {Text::StartPhotoFailedTitle, QT_TRANSLATE_NOOP3("Air", "The photo wasn't added", "first launch, step 1: title of the error when the chosen picture could not be read")},
    {Text::StartDefaultFolder, QT_TRANSLATE_NOOP3("Air", "Profile", "start window: name of the profile file when the name typed leaves nothing a file may be called")},
    {Text::StartPasswordTitle, QT_TRANSLATE_NOOP3("Air", "Profile password", "first launch, step 2: title")},
    {Text::StartPasswordBody, QT_TRANSLATE_NOOP3("Air", "A password cannot be recovered: there are no servers. Without a password, the profile on this device is not encrypted.", "first launch, step 2: under the title, said before the choice")},
    {Text::StartPasswordSet, QT_TRANSLATE_NOOP3("Air", "Set a password", "first launch, step 2: choice")},
    {Text::StartPasswordSetDetail, QT_TRANSLATE_NOOP3("Air", "The profile and its history on this device are encrypted with the password, and the profile opens only with it.", "first launch, step 2: what Set a password means")},
    {Text::StartPasswordSkip, QT_TRANSLATE_NOOP3("Air", "Continue without a password", "first launch, step 2: choice")},
    {Text::StartPasswordSkipDetail, QT_TRANSLATE_NOOP3("Air", "The profile and its history are kept on this device unencrypted: anyone who can open its files can read them. It opens without a password.", "first launch, step 2: what Continue without a password means")},
    {Text::StartPasswordPlaceholder, QT_TRANSLATE_NOOP3("Air", "Password", "start window: placeholder of a password field")},
    {Text::StartRepeatPlaceholder, QT_TRANSLATE_NOOP3("Air", "Password again", "first launch, step 2: placeholder of the field that repeats the password")},
    {Text::StartPasswordRule, QT_TRANSLATE_NOOP3("Air", "At least 8 characters, with a letter and a digit.", "first launch, step 2: the rule of a new password, under its fields")},
    {Text::StartPasswordEmpty, QT_TRANSLATE_NOOP3("Air", "Make up a password first.", "first launch, step 2: why Create profile waits")},
    {Text::StartPasswordShort, QT_TRANSLATE_NOOP3("Air", "The password is shorter than 8 characters.", "first launch, step 2: why Create profile waits")},
    {Text::StartPasswordWeak, QT_TRANSLATE_NOOP3("Air", "The password needs a letter and a digit.", "first launch, step 2: why Create profile waits")},
    {Text::StartPasswordRepeatFirst, QT_TRANSLATE_NOOP3("Air", "Type the password again in the second field.", "first launch, step 2: why Create profile waits")},
    {Text::StartPasswordMismatch, QT_TRANSLATE_NOOP3("Air", "The passwords do not match.", "first launch, step 2: why Create profile waits")},
    {Text::StartShowPassword, QT_TRANSLATE_NOOP3("Air", "Show password", "password field: button that shows what is typed")},
    {Text::StartHidePassword, QT_TRANSLATE_NOOP3("Air", "Hide password", "password field: button that hides what is typed again")},
    {Text::StartAutoLogin, QT_TRANSLATE_NOOP3("Air", "Log in automatically", "start window: switch")},
    {Text::StartAutoLoginNote, QT_TRANSLATE_NOOP3("Air", "The password is kept in this computer's system credential store, and the profile opens at start without asking. Do not turn this on on a shared computer.", "start window: what Log in automatically means for a profile with a password")},
    {Text::StartCreate, QT_TRANSLATE_NOOP3("Air", "Create profile", "first launch, step 2: the main button")},
    {Text::StartCreating, QT_TRANSLATE_NOOP3("Air", "Creating the profile", "first launch, step 2: the main button while the profile is being made")},
    {Text::StartCreateFailed, QT_TRANSLATE_NOOP3("Air", "The profile was not created. Try again.", "first launch, step 2: error under the choice")},
    {Text::StartIdTitle, QT_TRANSLATE_NOOP3("Air", "Your ID is ready", "first launch, step 3: title")},
    {Text::StartIdBody, QT_TRANSLATE_NOOP3("Air", "Send your ID to the people you want to write to, or show them the QR code.", "first launch, step 3: under the title")},
    {Text::StartShare, QT_TRANSLATE_NOOP3("Air", "Share", "first launch, step 3: button that copies or saves the ID and its QR code")},
    {Text::StartAddPerson, QT_TRANSLATE_NOOP3("Air", "Add the first person", "first launch, step 3: the main button, opens New contact")},
    {Text::SignInGo, QT_TRANSLATE_NOOP3("Air", "Log in", "sign-in: the main button")},
    {Text::SignInOpening, QT_TRANSLATE_NOOP3("Air", "Opening the profile", "sign-in: the main button while the profile opens")},
    {Text::SignInWindowName, QT_TRANSLATE_NOOP3("Air", "%1. %2", "sign-in: what a screen reader hears as the page comes; %1 the profile's name, %2 what the page says of it")},
    {Text::SignInEnterPassword, QT_TRANSLATE_NOOP3("Air", "Enter the password first.", "sign-in: why Log in waits")},
    {Text::SignInNoPassword, QT_TRANSLATE_NOOP3("Air", "This profile has no password: it opens without one, and its files on this device are not encrypted.", "sign-in: under the name of a profile without a password")},
    {Text::SignInNoPasswordShort, QT_TRANSLATE_NOOP3("Air", "No password", "sign-in: in the list of profiles, under a profile without a password")},
    {Text::SignInAutoLoginPlainNote, QT_TRANSLATE_NOOP3("Air", "The profile opens at start without asking.", "sign-in: what Log in automatically means for a profile without a password")},
    {Text::SignInProfiles, QT_TRANSLATE_NOOP3("Air", "Profiles on this device", "sign-in: title of the list of profiles")},
    {Text::SignInProfilesNote, QT_TRANSLATE_NOOP3("Air", "Right-click a profile to delete it.", "sign-in: under the list of profiles")},
    {Text::SignInForgot, QT_TRANSLATE_NOOP3("Air", "Forgot the password?", "sign-in: quiet button under the password field")},
    {Text::SignInForgotTitle, QT_TRANSLATE_NOOP3("Air", "The password cannot be recovered", "sign-in: title of what Forgot the password says")},
    {Text::SignInForgotMessage, QT_TRANSLATE_NOOP3("Air", "There are no servers, and only you know the password. You can create a new profile with a new ID: this one stays on this device, in its file %1, and opens if you remember the password. Or delete this profile from this device.", "sign-in: what Forgot the password says; %1 is the name of the profile file")},
    {Text::SignInCreate, QT_TRANSLATE_NOOP3("Air", "Create a new profile", "sign-in: quiet button; also a choice of Forgot the password")},
    {Text::SignInDelete, QT_TRANSLATE_NOOP3("Air", "Delete this profile", "sign-in: a choice of Forgot the password")},
    {Text::SignInEraseHold, QT_TRANSLATE_NOOP3("Air", "%1: the profile, its contacts and history are erased from this computer without its password. This cannot be undone. To erase it, hold Delete for 3 seconds.", "sign-in: Forgot the password, then Delete this profile; %1 is the name of the profile; Delete is the dialog button that deletes")},
    {Text::SignInWrongPassword, QT_TRANSLATE_NOOP3("Air", "Wrong password. Check the keyboard language and Caps Lock.", "sign-in: error under the password field")},
    {Text::SignInDamaged, QT_TRANSLATE_NOOP3("Air", "The profile file is damaged. If you have an exported copy, move the profile in from it.", "sign-in: error under the password field")},
    {Text::SignInNoAccess, QT_TRANSLATE_NOOP3("Air", "No access to the profile file. Check that it is still in its folder and that you may read it, then try again.", "sign-in: error under the password field")},
    {Text::SignInInUse, QT_TRANSLATE_NOOP3("Air", "This profile is already open in Khandaq on this computer. Close it there, then log in here.", "sign-in: error under the password field")},
    {Text::SignInBadProxy, QT_TRANSLATE_NOOP3("Air", "The proxy in this profile's network settings did not work, so the profile did not open. Check that the proxy is running, or log in without it.", "sign-in: error under the password field")},
    {Text::SignInWithoutProxy, QT_TRANSLATE_NOOP3("Air", "Log in without the proxy", "sign-in: button under the proxy error; also the verb of its question")},
    {Text::SignInWithoutProxyTitle, QT_TRANSLATE_NOOP3("Air", "Log in without the proxy?", "sign-in: question before the proxy is turned off")},
    {Text::SignInWithoutProxyMessage, QT_TRANSLATE_NOOP3("Air", "The proxy is turned off in the network settings of this profile: contacts and relays will see this computer's address.", "sign-in: consequence of logging in without the proxy")},
    {Text::SignInFailed, QT_TRANSLATE_NOOP3("Air", "Khandaq could not start this profile. Try again; if it fails again, write to support and attach the details.", "sign-in: error under the password field when the reason has only a code")},
    {Text::SignInFailedTitle, QT_TRANSLATE_NOOP3("Air", "The profile did not open", "sign-in: title of the details of an error")},
    {Text::ImportTitle, QT_TRANSLATE_NOOP3("Air", "Move a profile", "moving a profile in: title; also the title of the file dialog")},
    {Text::ImportFilter, QT_TRANSLATE_NOOP3("Air", "Khandaq profile (*.tox)", "moving a profile in: the kind of file the file dialog shows")},
    {Text::ImportPasswordBody, QT_TRANSLATE_NOOP3("Air", "The file \"%1\" is protected by a password. Enter the password the profile was saved with.", "moving a profile in: %1 is the name of the file")},
    {Text::ImportReading, QT_TRANSLATE_NOOP3("Air", "Reading the file", "moving a profile in: the main button while the file is read")},
    {Text::ImportWrongPassword, QT_TRANSLATE_NOOP3("Air", "This password does not open the file. It takes the profile's password on the device the file came from.", "moving a profile in: error under the password field")},
    {Text::ImportPreviewTitle, QT_TRANSLATE_NOOP3("Air", "Is this your profile?", "moving a profile in: title of the page with the name and the ID")},
    {Text::ImportPreviewBody, QT_TRANSLATE_NOOP3("Air", "Check the name and the ID: the profile will be added to this device.", "moving a profile in: under the title")},
    {Text::ImportName, QT_TRANSLATE_NOOP3("Air", "Name", "moving a profile in: the name of the profile in the file")},
    {Text::ImportNoName, QT_TRANSLATE_NOOP3("Air", "No name", "moving a profile in: the profile in the file has no name")},
    {Text::ImportConfirm, QT_TRANSLATE_NOOP3("Air", "Move the profile here", "moving a profile in: the main button")},
    {Text::ImportMoving, QT_TRANSLATE_NOOP3("Air", "Moving the profile", "moving a profile in: the main button while the profile is copied and opened")},
    {Text::ImportOtherFile, QT_TRANSLATE_NOOP3("Air", "Choose another file", "moving a profile in: button")},
    {Text::ImportNotProfile, QT_TRANSLATE_NOOP3("Air", "This is not a Khandaq profile file. Choose a .tox file exported from a profile.", "moving a profile in: what is wrong with the file")},
    {Text::ImportDamaged, QT_TRANSLATE_NOOP3("Air", "The file is damaged, and the profile in it cannot be read. Choose another copy of it.", "moving a profile in: what is wrong with the file")},
    {Text::ImportUnreadable, QT_TRANSLATE_NOOP3("Air", "The file could not be read. Check that it is still there and that you may read it, then choose it again.", "moving a profile in: what is wrong with the file")},
    {Text::ImportCopyFailed, QT_TRANSLATE_NOOP3("Air", "The file couldn't be copied into the folder of profiles. Try again.", "moving a profile in: why the profile was not moved")},
    {Text::ImportFailedTitle, QT_TRANSLATE_NOOP3("Air", "The profile was not moved", "moving a profile in: title of the error")},
    {Text::SettingsSections, QT_TRANSLATE_NOOP3("Air", "Sections of the settings", "Settings: screen reader name of the column of sections")},
    {Text::SettingsAppearance, QT_TRANSLATE_NOOP3("Air", "Appearance", "Settings: section")},
    {Text::SettingsNotifications, QT_TRANSLATE_NOOP3("Air", "Notifications", "Settings: section")},
    {Text::SettingsSounds, QT_TRANSLATE_NOOP3("Air", "Sounds", "Settings: section; the set of chat sounds and Sounds in chat")},
    {Text::SettingsPrivacy, QT_TRANSLATE_NOOP3("Air", "Privacy", "Settings: section")},
    {Text::SettingsChats, QT_TRANSLATE_NOOP3("Air", "Chats", "Settings: section of how chats show messages")},
    {Text::SettingsStorage, QT_TRANSLATE_NOOP3("Air", "Data and storage", "Settings: section of the files that download by themselves and where they go")},
    {Text::SettingsCalls, QT_TRANSLATE_NOOP3("Air", "Calls", "Settings: section of the call devices")},
    {Text::SettingsTransfer, QT_TRANSLATE_NOOP3("Air", "Profile transfer", "Settings: section of exporting and importing the profile")},
    {Text::SettingsNetwork, QT_TRANSLATE_NOOP3("Air", "Network", "Settings: section")},
    {Text::SettingsWindow, QT_TRANSLATE_NOOP3("Air", "Startup", "Settings: section of starting the app, its icon and its windows")},
    {Text::SettingsHelp, QT_TRANSLATE_NOOP3("Air", "Help", "Settings: section of the questions and answers and of reporting a problem")},
    {Text::SettingsFaq, QT_TRANSLATE_NOOP3("Air", "FAQ", "Settings, Help: opens the questions and answers on the website")},
    {Text::SettingsAbout, QT_TRANSLATE_NOOP3("Air", "About", "Settings: section of the versions and the license")},
    {Text::SettingsTheme, QT_TRANSLATE_NOOP3("Air", "Theme", "Settings, Appearance: the heading of the theme cards")},
    {Text::SettingsMode, QT_TRANSLATE_NOOP3("Air", "Mode", "Settings, Appearance: row of Match system, Light and Dark")},
    {Text::SettingsThemeCard, QT_TRANSLATE_NOOP3("Air", "Theme: %1", "Settings, Appearance: a theme card for a screen reader; %1 is the name of the theme")},
    {Text::SettingsBlackBackground, QT_TRANSLATE_NOOP3("Air", "Black background in the dark theme", "Settings, Appearance: switch under the theme cards")},
    {Text::SettingsApply, QT_TRANSLATE_NOOP3("Air", "Apply", "Settings, Appearance: the bar of a theme previewed, puts it on")},
    {Text::SettingsLanguage, QT_TRANSLATE_NOOP3("Air", "Language", "Settings: the row of the language of the interface, in the list of sections after Appearance")},
    {Text::SettingsLanguageSystem, QT_TRANSLATE_NOOP3("Air", "Match system", "Settings, Appearance: language choice, the language of the system")},
    {Text::SettingsList, QT_TRANSLATE_NOOP3("Air", "Chat list", "Settings, Appearance: how close the rows of the chat list stand")},
    {Text::SettingsListRegular, QT_TRANSLATE_NOOP3("Air", "Regular", "Settings, Appearance: chat list choice")},
    {Text::SettingsListCompact, QT_TRANSLATE_NOOP3("Air", "Compact", "Settings, Appearance: chat list choice, the rows closer together")},
    {Text::SettingsInterfaceSize, QT_TRANSLATE_NOOP3("Air", "Interface size", "Settings, Appearance: how large the whole interface is drawn, as a percentage")},
    {Text::SettingsInterfaceSizeLater, QT_TRANSLATE_NOOP3("Air", "Takes effect after Khandaq restarts.", "Settings, Appearance: under the interface size, chosen but not yet in force")},
    {Text::SettingsInterfaceSizeExact, QT_TRANSLATE_NOOP3("Air", "Exact interface size", "Settings, Appearance: what a screen reader says for Exact size under Interface size, the size as a percentage in steps of 5")},
    {Text::SettingsInterfaceSizeRestartTitle, QT_TRANSLATE_NOOP3("Air", "Restart Khandaq?", "Settings, Appearance: dialog after a new interface size is chosen")},
    {Text::SettingsInterfaceSizeRestartMessage, QT_TRANSLATE_NOOP3("Air", "The interface takes its new size when Khandaq starts again.", "Settings, Appearance: dialog after a new interface size is chosen")},
    {Text::SettingsInterfaceSizeRestart, QT_TRANSLATE_NOOP3("Air", "Restart", "Settings, Appearance: button of the dialog; closes Khandaq and starts it again")},
    {Text::SettingsMessageSize, QT_TRANSLATE_NOOP3("Air", "Message size", "Settings, Appearance: how large the words of messages are drawn, XS to XL")},
    {Text::SettingsMessageSizeExact, QT_TRANSLATE_NOOP3("Air", "Exact size", "Settings, Appearance: the message size as a percentage, in steps of 5")},
    {Text::SettingsSizeXs, QT_TRANSLATE_NOOP3("Air", "Extra small", "Settings, Appearance: a message size, as a screen reader says XS to XL")},
    {Text::SettingsSizeS, QT_TRANSLATE_NOOP3("Air", "Small", "Settings, Appearance: a message size, as a screen reader says XS to XL")},
    {Text::SettingsSizeM, QT_TRANSLATE_NOOP3("Air", "Medium", "Settings, Appearance: a message size, as a screen reader says XS to XL")},
    {Text::SettingsSizeL, QT_TRANSLATE_NOOP3("Air", "Large", "Settings, Appearance: a message size, as a screen reader says XS to XL")},
    {Text::SettingsSizeXl, QT_TRANSLATE_NOOP3("Air", "Extra large", "Settings, Appearance: a message size, as a screen reader says XS to XL")},
    {Text::SettingsHeavier, QT_TRANSLATE_NOOP3("Air", "Heavier text", "Settings, Appearance: the words of messages one weight heavier")},
    {Text::SettingsLineSpacing, QT_TRANSLATE_NOOP3("Air", "Line spacing", "Settings, Appearance: the room between the lines of a message")},
    {Text::SettingsLineCompact, QT_TRANSLATE_NOOP3("Air", "Compact", "Settings, Appearance: line spacing choice, the lines closer together")},
    {Text::SettingsLineNormal, QT_TRANSLATE_NOOP3("Air", "Normal", "Settings, Appearance: line spacing choice")},
    {Text::SettingsLineRelaxed, QT_TRANSLATE_NOOP3("Air", "Relaxed", "Settings, Appearance: line spacing choice, the lines further apart")},
    {Text::SettingsTextDefault, QT_TRANSLATE_NOOP3("Air", "Default", "Settings, Appearance: the message size, Heavier and the line spacing as they come")},
    {Text::SettingsTextReset, QT_TRANSLATE_NOOP3("Air", "Reset", "Settings, Appearance: button that puts the message size, Heavier and the line spacing back")},
    {Text::SettingsTextPreview, QT_TRANSLATE_NOOP3("Air", "Preview", "Settings, Appearance: a short conversation in the chosen message size, as a screen reader names it")},
    {Text::SettingsFontPerScript, QT_TRANSLATE_NOOP3("Air", "Font per script", "Settings, Appearance: heading of the faces of people's words, one per script")},
    {Text::SettingsFontLatin, QT_TRANSLATE_NOOP3("Air", "Latin and Cyrillic", "Settings, Appearance: the face of Latin and Cyrillic letters in messages")},
    {Text::SettingsFontArabic, QT_TRANSLATE_NOOP3("Air", "Arabic", "Settings, Appearance: the face of Arabic letters in messages")},
    {Text::SettingsFontPlex, QT_TRANSLATE_NOOP3("Air", "Plex", "Settings, Appearance: font choice, IBM Plex, the app's own")},
    {Text::SettingsFontNaskh, QT_TRANSLATE_NOOP3("Air", "Naskh", "Settings, Appearance: font choice for Arabic, Noto Naskh Arabic")},
    {Text::SettingsFontSystem, QT_TRANSLATE_NOOP3("Air", "System", "Settings, Appearance: font choice, the font of the system")},
    {Text::SettingsFormatting, QT_TRANSLATE_NOOP3("Air", "Text formatting", "Settings, Appearance: bold, italic and code written with marks such as *bold*")},
    {Text::SettingsFormattingPlain, QT_TRANSLATE_NOOP3("Air", "Off", "Settings, Appearance: text formatting choice, the text shows as it was written")},
    {Text::SettingsFormattingMarks, QT_TRANSLATE_NOOP3("Air", "Keep the marks", "Settings, Appearance: text formatting choice, formatted with its marks shown")},
    {Text::SettingsFormattingHidden, QT_TRANSLATE_NOOP3("Air", "Hide the marks", "Settings, Appearance: text formatting choice, formatted without its marks")},
    {Text::SettingsSmileys, QT_TRANSLATE_NOOP3("Air", "Smileys as pictures", "Settings, Appearance: switch")},
    {Text::SettingsSmileyPack, QT_TRANSLATE_NOOP3("Air", "Smiley set", "Settings, Appearance: which pictures the smileys use")},
    {Text::SettingsSmileySize, QT_TRANSLATE_NOOP3("Air", "Smiley size", "Settings, Appearance: number field in pixels")},
    {Text::SettingsPixels, QT_TRANSLATE_NOOP3("Air", "%1 px", "Settings: a size in pixels in a number field; %1 is the number")},
    {Text::SettingsNameColors, QT_TRANSLATE_NOOP3("Air", "Colored names in groups", "Settings, Appearance: each member's name in a colour of its own")},
    {Text::SettingsDoubleClickReaction, QT_TRANSLATE_NOOP3("Air", "Double-click reaction", "Settings, Chats: the row of the reaction a double click on a message puts; its end shows that emoji, or Off (MSG-45)")},
    {Text::SettingsDoubleClickReactionDetail, QT_TRANSLATE_NOOP3("Air", "Double-click a message to put this reaction on it, and again to remove it.", "Settings, Chats: the line under Double-click reaction")},
    {Text::SettingsDoubleClickReactionOff, QT_TRANSLATE_NOOP3("Air", "Off", "Settings, Chats, Double-click reaction: a double click puts no reaction; the last choice and the value of its row")},
    {Text::SettingsGroupEvents, QT_TRANSLATE_NOOP3("Air", "Group system messages", "Settings, Appearance: switch")},
    {Text::SettingsGroupEventsDetail, QT_TRANSLATE_NOOP3("Air", "Who joined, left or changed their name", "Settings, Appearance: under Group system messages")},
    {Text::SettingsHideLivingEmoji, QT_TRANSLATE_NOOP3("Air", "Hide emoji of living beings", "Settings, Chats: switch, as on the phones")},
    {Text::SettingsHideLivingEmojiDetail, QT_TRANSLATE_NOOP3("Air", "Hides faces, people, animals and figures in emoji panels, reactions and messages. Hands, hearts and plants stay. Alcohol, idols, sorcery, devils, LGBT symbols and symbols of other religions are always hidden.", "Settings, Chats: under Hide emoji of living beings")},
    {Text::EmojiHidden, QT_TRANSLATE_NOOP3("Air", "Emoji hidden", "A message, a preview or a notification whose words had nothing but emoji the rules hide (docs/DESIGN-emoji.md)")},
    {Text::SettingsSpelling, QT_TRANSLATE_NOOP3("Air", "Check spelling", "Settings, Appearance: in the message field")},
    {Text::SettingsNotify, QT_TRANSLATE_NOOP3("Air", "Notify about new messages", "Settings, Notifications: the switch the other rows depend on")},
    {Text::SettingsNotifyLevel, QT_TRANSLATE_NOOP3("Air", "Notification content", "Settings, Notifications: the row of the four levels of this profile's notifications (task 18)")},
    {Text::NotifyLevelOff, QT_TRANSLATE_NOOP3("Air", "Off", "Settings, Notifications, Notification content: nothing shows")},
    {Text::NotifyLevelNoText, QT_TRANSLATE_NOOP3("Air", "No text", "Settings, Notifications, Notification content: who wrote, without the words")},
    {Text::NotifyLevelNoSender, QT_TRANSLATE_NOOP3("Air", "No sender name", "Settings, Notifications, Notification content: the words, without who wrote them")},
    {Text::NotifyLevelNormal, QT_TRANSLATE_NOOP3("Air", "Normal", "Settings, Notifications, Notification content: who wrote and the words")},
    {Text::SettingsNotifyLevelNote, QT_TRANSLATE_NOOP3("Air", "No text names who wrote and keeps the words out. No sender name shows the words without the name, the group or the photo, though the words themselves can tell who wrote them. Off shows nothing for this profile.", "Settings, Notifications: under Notification content")},
    {Text::SettingsNotifyLevelNameless, QT_TRANSLATE_NOOP3("Air", "Until you choose here, system notifications leave out the name too, as they did with Show message text off.", "Settings, Notifications: under Notification content, while the level moved over from Show message text is not chosen yet")},
    {Text::SettingsSystemNotices, QT_TRANSLATE_NOOP3("Air", "System notifications", "Settings, Notifications: the banners of the system, outside the window")},
    {Text::SettingsSystemNoticesTray, QT_TRANSLATE_NOOP3("Air", "They come through the Khandaq icon: turn it on in Startup.", "Settings, Notifications: why System notifications is off; Startup and window is the section")},
    {Text::SettingsSystemNoticesNoTray, QT_TRANSLATE_NOOP3("Air", "This desktop shows no tray icons, and system notifications come through the Khandaq icon.", "Settings, Notifications: why System notifications is off on a desktop without a tray")},
    {Text::SettingsOpenWindow, QT_TRANSLATE_NOOP3("Air", "Open the window on a new message", "Settings, Notifications: switch")},
    {Text::SettingsSound, QT_TRANSLATE_NOOP3("Air", "Sound", "Settings, Notifications: switch")},
    {Text::SettingsBusySound, QT_TRANSLATE_NOOP3("Air", "Sound while Busy", "Settings, Notifications: switch; Busy is the status")},
    {Text::SettingsBusySoundDetail, QT_TRANSLATE_NOOP3("Air", "While your status is Busy (My profile, Status) messages come without a sound, unless this is on.", "Settings, Notifications: under Sound while Busy")},
    {Text::SettingsInChatSounds, QT_TRANSLATE_NOOP3("Air", "Sounds in chat", "Settings, Notifications: switch; the drop when a message is sent, and when one comes into the chat that is open")},
    {Text::SettingsInChatSoundsDetail, QT_TRANSLATE_NOOP3("Air", "A sound when you send or receive a message in an open chat", "Settings, Notifications: under Sounds in chat")},
    {Text::SettingsSoundSet, QT_TRANSLATE_NOOP3("Air", "Sound set", "Settings, Sounds: row; its value is the chosen set of chat sounds (Drops, Clicks, Wood, Paper, Bubbles), and it opens the list of them")},
    {Text::SettingsSoundSetNote, QT_TRANSLATE_NOOP3("Air", "Tap a set to hear its notification", "Settings, Sounds: under Sound set; picking a set plays its notification sound once")},
    {Text::SoundSetDrops, QT_TRANSLATE_NOOP3("Air", "Drops", "name of a set of chat sounds: water drops (the default)")},
    {Text::SoundSetClicks, QT_TRANSLATE_NOOP3("Air", "Clicks", "name of a set of chat sounds: small plastic clicks")},
    {Text::SoundSetWood, QT_TRANSLATE_NOOP3("Air", "Wood", "name of a set of chat sounds: knocks on wood")},
    {Text::SoundSetPaper, QT_TRANSLATE_NOOP3("Air", "Paper", "name of a set of chat sounds: pages flicked")},
    {Text::SoundSetBubbles, QT_TRANSLATE_NOOP3("Air", "Bubbles", "name of a set of chat sounds: bubbles that pop")},
    {Text::MuteNotifications, QT_TRANSLATE_NOOP3("Air", "Mute notifications", "a chat's menu (its row in the list and the bell of its header): submenu, and the tooltip of the bell; muting a chat for a time or for good")},
    {Text::MuteUnmute, QT_TRANSLATE_NOOP3("Air", "Unmute", "a chat's menu, Mute notifications: first item while the chat is muted; turns its notifications on again")},
    {Text::MuteForHour, QT_TRANSLATE_NOOP3("Air", "For 1 hour", "a chat's menu, Mute notifications: mutes it for an hour")},
    {Text::MuteForEightHours, QT_TRANSLATE_NOOP3("Air", "For 8 hours", "a chat's menu, Mute notifications: mutes it for 8 hours")},
    {Text::MuteForTwelveHours, QT_TRANSLATE_NOOP3("Air", "For 12 hours", "a chat's menu, Mute notifications: mutes it for 12 hours")},
    {Text::MuteForDay, QT_TRANSLATE_NOOP3("Air", "For 1 day", "a chat's menu, Mute notifications: mutes it for a day")},
    {Text::MuteForThreeDays, QT_TRANSLATE_NOOP3("Air", "For 3 days", "a chat's menu, Mute notifications: mutes it for 3 days")},
    {Text::MuteUntilPicked, QT_TRANSLATE_NOOP3("Air", "Until a date and time", "a chat's menu, Mute notifications: opens a picker of the date and time the mute ends")},
    {Text::MuteForever, QT_TRANSLATE_NOOP3("Air", "Forever", "a chat's menu, Mute notifications: mutes it until it is unmuted")},
    {Text::MutePickerTitle, QT_TRANSLATE_NOOP3("Air", "Mute until", "title of the picker of Until a date and time, over the field of the date and time")},
    {Text::MutePickerVerb, QT_TRANSLATE_NOOP3("Air", "Mute", "button of the picker of Until a date and time: mutes the chat until the time picked")},
    {Text::MutePickerTooEarly, QT_TRANSLATE_NOOP3("Air", "Pick a time later than now", "toast: the time picked in Until a date and time is not later than now, so nothing was muted")},
    {Text::MuteChooseSound, QT_TRANSLATE_NOOP3("Air", "Choose sound", "a chat's menu, Mute notifications: submenu of the chat's own notification sound (Default, a set, No sound)")},
    {Text::MuteSoundOff, QT_TRANSLATE_NOOP3("Air", "Turn off sound", "a chat's menu, Mute notifications: its notifications keep showing, without a sound")},
    {Text::MuteSoundOn, QT_TRANSLATE_NOOP3("Air", "Turn on sound", "a chat's menu, Mute notifications: in place of Turn off sound while it is off")},
    {Text::ChatSoundDefault, QT_TRANSLATE_NOOP3("Air", "Default (%1)", "a chat's menu, Choose sound: the sound set of the settings; %1 is its name (Drops, Clicks, Wood, Paper, Bubbles)")},
    {Text::ChatSoundNone, QT_TRANSLATE_NOOP3("Air", "No sound", "a chat's menu, Choose sound: the chat's notifications show without a sound")},
    {Text::SettingsGroupsTitle, QT_TRANSLATE_NOOP3("Air", "Groups", "Settings, Notifications: group of the rows about group chats")},
    {Text::SettingsMentionsOnly, QT_TRANSLATE_NOOP3("Air", "Only when someone mentions you", "Settings, Notifications: when a group message notifies")},
    {Text::SettingsMentionsOnlyDetail, QT_TRANSLATE_NOOP3("Air", "Other group messages are counted without a sound or a notification.", "Settings, Notifications: under Only when someone mentions you")},
    {Text::SettingsTyping, QT_TRANSLATE_NOOP3("Air", "Show that I'm typing", "Settings, Privacy: switch")},
    {Text::SettingsReadReceipts, QT_TRANSLATE_NOOP3("Air", "Send read receipts", "Settings, Privacy: switch; the second check of a message turns teal once it is read")},
    {Text::SettingsReadReceiptsDetail, QT_TRANSLATE_NOOP3("Air", "Turned off, others don't see that you have read their messages.", "Settings, Privacy: under Send read receipts")},
    {Text::SettingsHistory, QT_TRANSLATE_NOOP3("Air", "Keep chat history", "Settings, Privacy: switch")},
    {Text::SettingsHistoryDetail, QT_TRANSLATE_NOOP3("Air", "Turned off, new messages are not kept on this device. Messages waiting to be sent are kept either way.", "Settings, Privacy: under Keep chat history")},
    {Text::SettingsBlockScreenshots, QT_TRANSLATE_NOOP3("Air", "Block screenshots", "Settings, Privacy: switch; the words of the phones")},
    {Text::SettingsBlockScreenshotsDetail, QT_TRANSLATE_NOOP3("Air", "Khandaq's windows stay out of the screenshots and screen recordings most apps make on this computer.", "Settings, Privacy: under Block screenshots")},
    {Text::LockEnterPin, QT_TRANSLATE_NOOP3("Air", "Enter your PIN", "Lock screen: the prompt of a PIN")},
    {Text::LockEnterPassword, QT_TRANSLATE_NOOP3("Air", "Enter your password", "Lock screen: the prompt of a password")},
    {Text::LockWrongPin, QT_TRANSLATE_NOOP3("Air", "Wrong PIN.", "Lock screen: after any wrong PIN, the same words")},
    {Text::LockWrongPassword, QT_TRANSLATE_NOOP3("Air", "Wrong password.", "Lock screen: after any wrong password, the same words")},
    // KHANDAQ (DESIGN-spaces.md 5.5): the binding gave no answer, so nothing was checked and the try is not counted.
    {Text::LockUnbound, QT_TRANSLATE_NOOP3("Air", "Windows did not open this lock's key on this computer. Try again, or open it with your recovery key.", "Lock screen and the current PIN's question, Windows: the system did not give back the key that binds the lock to this computer and account (another computer, another account, a password reset), so the PIN was not checked")},
    {Text::LockWait, QT_TRANSLATE_NOOP3("Air", "Too many tries. Try again in %1.", "Lock screen: a wait; %1 is minutes and seconds, such as 4:59")},
    {Text::LockRemaining, QT_TRANSLATE_NOOP3("Air", "Tries left before everything on this device is erased: %1.", "Lock screen: from the seventh wrong try when erasing is on; %1 is a number")},
    {Text::LockEntered, QT_TRANSLATE_NOOP3("Air", "%1 of %2 entered", "Lock screen: what a screen reader hears of the PIN cells; %1 and %2 are numbers")},
    {Text::LockErase, QT_TRANSLATE_NOOP3("Air", "Delete the last digit", "Lock screen: the key that deletes a digit, for a screen reader")},
    {Text::LockForgotPin, QT_TRANSLATE_NOOP3("Air", "Forgot PIN?", "Lock screen: quiet button")},
    {Text::LockForgotPassword, QT_TRANSLATE_NOOP3("Air", "Forgot password?", "Lock screen: quiet button, when the lock takes a password")},
    {Text::LockForgotTitle, QT_TRANSLATE_NOOP3("Air", "Open without the PIN", "Lock screen: Forgot PIN, title")},
    {Text::LockForgotMessage, QT_TRANSLATE_NOOP3("Air", "Open with your recovery key, or with your profile's password where it has one. Then choose a new PIN.", "Lock screen: Forgot PIN, the words")},
    {Text::LockUseRecovery, QT_TRANSLATE_NOOP3("Air", "Use a recovery key", "Lock screen: Forgot PIN, the verb")},
    {Text::LockUseProfilePassword, QT_TRANSLATE_NOOP3("Air", "Use the profile password", "Lock screen: Forgot PIN, a choice shown when the profile has a password")},
    {Text::LockRecoveryPlaceholder, QT_TRANSLATE_NOOP3("Air", "The 28 characters of the recovery key", "Lock screen: the field of a recovery key")},
    {Text::LockNotRecovery, QT_TRANSLATE_NOOP3("Air", "This is not a recovery key. Check its 28 characters.", "Lock screen: text that is no recovery key")},
    {Text::LockOpen, QT_TRANSLATE_NOOP3("Air", "Open", "Lock screen: the verb of the recovery key and the profile password")},
    {Text::LockNow, QT_TRANSLATE_NOOP3("Air", "Lock", "Menu, tray and shortcut: lock the app now")},
    {Text::LockSetting, QT_TRANSLATE_NOOP3("Air", "App lock", "Settings, Privacy, Lock: the switch of the app lock")},
    {Text::SettingsLock, QT_TRANSLATE_NOOP3("Air", "Lock", "Settings, Privacy: the row that opens the page of the app lock, and the title of that page")},
    {Text::LockSettingDetail, QT_TRANSLATE_NOOP3("Air", "Khandaq asks for a PIN or a password when it opens, when you lock it and after the time below.", "Settings, Privacy, Lock: what the switch does")},
    {Text::LockAfter, QT_TRANSLATE_NOOP3("Air", "Lock timeout", "Settings, Privacy, Lock: the auto-lock interval")},
    {Text::LockAfterNow, QT_TRANSLATE_NOOP3("Air", "Immediately", "Settings, Privacy, Lock: locks as soon as the window leaves the screen")},
    {Text::LockAfterMinute, QT_TRANSLATE_NOOP3("Air", "After 1 minute", "Settings, Privacy, Lock, Lock timeout: the interval of 1 minute")},
    {Text::LockAfterMinutesFew, QT_TRANSLATE_NOOP3("Air", "After 5 minutes", "Settings, Privacy, Lock, Lock timeout: the interval of 5 minutes")},
    {Text::LockAfterMinutesMany, QT_TRANSLATE_NOOP3("Air", "After 15 minutes", "Settings, Privacy, Lock, Lock timeout: the interval of 15 minutes")},
    {Text::LockAfterHalfHour, QT_TRANSLATE_NOOP3("Air", "After 30 minutes", "Settings, Privacy, Lock, Lock timeout: the interval of 30 minutes")},
    {Text::LockAfterHour, QT_TRANSLATE_NOOP3("Air", "After 1 hour", "Settings, Privacy, Lock, Lock timeout: the interval of 1 hour")},
    {Text::LockFormat, QT_TRANSLATE_NOOP3("Air", "PIN or password", "Settings, Privacy, Lock: the input format of the lock")},
    {Text::LockFormatSix, QT_TRANSLATE_NOOP3("Air", "%1 digits", "Settings, Privacy, Lock: a PIN of 6 digits; %1 is 6")},
    {Text::LockFormatFour, QT_TRANSLATE_NOOP3("Air", "%1 digits", "Settings, Privacy, Lock: a PIN of 4 digits; %1 is 4")},
    {Text::LockFormatPassword, QT_TRANSLATE_NOOP3("Air", "Password", "Settings, Privacy, Lock: the lock takes a password")},
    {Text::LockChangePin, QT_TRANSLATE_NOOP3("Air", "Change the PIN", "Settings, Privacy, Lock: row and question")},
    {Text::LockChangePassword, QT_TRANSLATE_NOOP3("Air", "Change the lock password", "Settings, Privacy, Lock: row and question, when the lock takes a password")},
    {Text::LockChange, QT_TRANSLATE_NOOP3("Air", "Change", "Settings, Privacy, Lock: the button and verb that change the lock")},
    {Text::LockNewRecovery, QT_TRANSLATE_NOOP3("Air", "New recovery key", "Settings, Privacy, Lock: row and question")},
    {Text::LockNewRecoveryDetail, QT_TRANSLATE_NOOP3("Air", "Any earlier key will open nothing.", "Settings, Privacy, Lock: under New recovery key")},
    {Text::LockMake, QT_TRANSLATE_NOOP3("Air", "Make", "Settings, Privacy, Lock: the button and verb that make a new recovery key")},
    {Text::LockEraseAfterTen, QT_TRANSLATE_NOOP3("Air", "Erase after %1 wrong tries", "Settings, Privacy, Lock: the switch; %1 is 10")},
    {Text::LockEraseAfterTenDetail, QT_TRANSLATE_NOOP3("Air", "After ten wrong tries in a row, everything Khandaq keeps on this computer is erased.", "Settings, Privacy, Lock: under the switch")},
    {Text::LockTurnOnTitle, QT_TRANSLATE_NOOP3("Air", "Set a PIN", "Lock: the question that sets a lock, which starts at a PIN of 6 digits")},
    {Text::LockTurnOnMessage, QT_TRANSLATE_NOOP3("Air", "Choose a PIN of %1 digits. Later you can make it %2 digits or a password.", "Lock: under its title; %1 is 6, %2 is 4")},
    {Text::LockNewPin, QT_TRANSLATE_NOOP3("Air", "New PIN", "Lock: the field of a new PIN")},
    {Text::LockNewPassword, QT_TRANSLATE_NOOP3("Air", "New password", "Lock: the field of a new password of the lock")},
    {Text::LockAgain, QT_TRANSLATE_NOOP3("Air", "Repeat the PIN", "Lock: the field that repeats a new PIN")},
    {Text::LockAgainPassword, QT_TRANSLATE_NOOP3("Air", "Repeat the password", "Lock: the field that repeats a new lock password")},
    {Text::LockTurnOn, QT_TRANSLATE_NOOP3("Air", "Turn on", "Lock: the verb that sets a lock")},
    {Text::LockCannotUse, QT_TRANSLATE_NOOP3("Air", "This PIN cannot be used. Choose another.", "Lock: a new PIN refused, the same words whatever the reason")},
    {Text::LockCannotUsePassword, QT_TRANSLATE_NOOP3("Air", "This password cannot be used. Choose another.", "Lock: a new password of the lock refused")},
    {Text::LockNoMatch, QT_TRANSLATE_NOOP3("Air", "The PINs do not match. Set it again.", "Lock: the new PIN and its repetition differ")},
    {Text::LockNoMatchPassword, QT_TRANSLATE_NOOP3("Air", "The passwords do not match. Set it again.", "Lock: the new lock password and its repetition differ")},
    {Text::LockFailedTitle, QT_TRANSLATE_NOOP3("Air", "The lock was not changed", "Lock: a notice when a change did not happen")},
    {Text::LockFailedMessage, QT_TRANSLATE_NOOP3("Air", "Nothing was written. Try again.", "Lock: under its title, when the vault could not be written")},
    {Text::LockCurrentPin, QT_TRANSLATE_NOOP3("Air", "Enter the current PIN", "Lock: the field of the PIN in force, asked before a change")},
    {Text::LockCurrentPassword, QT_TRANSLATE_NOOP3("Air", "Enter the current password", "Lock: the field of the lock password in force, asked before a change")},
    {Text::LockTurnOffTitle, QT_TRANSLATE_NOOP3("Air", "Turn off the lock?", "Lock: question")},
    {Text::LockTurnOffMessage, QT_TRANSLATE_NOOP3("Air", "Khandaq will open without a PIN, and the recovery key will open nothing.", "Lock: what turning it off means")},
    {Text::LockTurnOff, QT_TRANSLATE_NOOP3("Air", "Turn off", "Lock: the verb that takes the lock off")},
    {Text::LockFormatTitle, QT_TRANSLATE_NOOP3("Air", "Change to: %1", "Lock: question before another format; %1 is 4 digits, 6 digits or Password")},
    {Text::LockFormatMessage, QT_TRANSLATE_NOOP3("Air", "You get a new recovery key; any earlier key will open nothing.", "Lock: what another format means")},
    {Text::LockRecoveryTitle, QT_TRANSLATE_NOOP3("Air", "Your recovery key", "Lock: the dialog that shows a new recovery key once")},
    {Text::LockRecoveryMessage, QT_TRANSLATE_NOOP3("Air", "Write it down and keep it away from this computer. If you forget the PIN, it opens Khandaq. It is shown only now.", "Lock: under the recovery key")},
    {Text::LockRecoveryKept, QT_TRANSLATE_NOOP3("Air", "I wrote it down", "Lock: the verb under a recovery key shown once")},
    {Text::LockRecoveryDeclinedTitle, QT_TRANSLATE_NOOP3("Air", "No recovery key", "Lock: a notice when the person did not keep the recovery key")},
    {Text::LockRecoveryDeclined, QT_TRANSLATE_NOOP3("Air", "Without the key, a forgotten PIN is passed only with the profile's password, where it has one, or by erasing everything.", "Lock: the one sentence said when the recovery key is not kept")},
    {Text::LockSetNewTitle, QT_TRANSLATE_NOOP3("Air", "Set a new PIN", "Lock: after it opened without the PIN")},
    {Text::LockSetNewMessage, QT_TRANSLATE_NOOP3("Air", "You opened Khandaq without the PIN. Choose a new one; you also get a new recovery key.", "Lock: under its title, after a recovery key or the profile's password opened it")},
    {Text::LockSave, QT_TRANSLATE_NOOP3("Air", "Save", "Lock: the verb that sets a new PIN after it opened without one")},
    {Text::LockIsOn, QT_TRANSLATE_NOOP3("Air", "The lock is on.", "Lock: said once it was set")},
    {Text::LockIsOff, QT_TRANSLATE_NOOP3("Air", "The lock is off.", "Lock: said once it was taken off")},
    {Text::LockChanged, QT_TRANSLATE_NOOP3("Air", "The lock was changed.", "Lock: said after a new PIN, format or recovery key")},
    {Text::LockEraseEverything, QT_TRANSLATE_NOOP3("Air", "Erase everything", "Lock: the third way out of a forgotten PIN, the row of Settings and the verb that erases every profile of this computer")},
    {Text::LockEraseEverythingDetail, QT_TRANSLATE_NOOP3("Air", "Every profile on this computer goes, with its chats, contacts, files and settings, and the lock.", "Settings, Privacy, Lock: under Erase everything")},
    {Text::LockEraseTitle, QT_TRANSLATE_NOOP3("Air", "Erase everything on this computer?", "Lock: the question before Erase everything")},
    {Text::LockEraseOne, QT_TRANSLATE_NOOP3("Air", "This erases the profile %1 on this computer and everything in it, with the lock. This cannot be undone.", "Lock: what Erase everything erases with one profile; %1 is its name")},
    {Text::LockEraseMany, QT_TRANSLATE_NOOP3("Air", "This erases %1 profiles on this computer: %2, and everything in them, with the lock. This cannot be undone.", "Lock: what Erase everything erases; %1 is how many profiles, %2 their names")},
    {Text::LockEraseNone, QT_TRANSLATE_NOOP3("Air", "This erases the lock and everything Khandaq keeps on this computer. This cannot be undone.", "Lock: what Erase everything erases when no profile is left")},
    {Text::LockEraseHold, QT_TRANSLATE_NOOP3("Air", "To erase, hold Erase everything for %1 seconds.", "Lock: after what Erase everything erases; %1 is 3")},
    {Text::LockEraseFailedTitle, QT_TRANSLATE_NOOP3("Air", "Nothing was erased", "Lock: a notice when the erase could not start")},
    {Text::LockEraseFailedMessage, QT_TRANSLATE_NOOP3("Air", "Khandaq could not start the erase. Try again.", "Lock: under its title")},
    {Text::LockLevelTwo, QT_TRANSLATE_NOOP3("Air", "Open the profile only with the PIN", "Settings, Privacy, Lock: the switch of level 2, the profile's password kept only under the lock; the words of the phones")},
    {Text::LockLevelTwoDetail, QT_TRANSLATE_NOOP3("Air", "After a restart, Khandaq stays offline until you enter the PIN. The profile's password is not kept in this computer's system credential store.", "Settings, Privacy, Lock: under Open the profile only with the PIN")},
    {Text::LockLevelTwoNoPassword, QT_TRANSLATE_NOOP3("Air", "Set a password for the profile first, in My profile, Password.", "Settings, Privacy, Lock: under Open the profile only with the PIN, when the profile has no password; My profile and Password are the page and the section as the app names them")},
    {Text::LockLevelTwoQuestion, QT_TRANSLATE_NOOP3("Air", "Open the profile only with the PIN?", "Lock: the question before level 2; the words of the phones")},
    {Text::LockLevelTwoWarning, QT_TRANSLATE_NOOP3("Air", "If you forget the PIN, the profile opens with its password or with the recovery key.", "Lock: under the question before level 2")},
    {Text::LockLevelTwoNoChange, QT_TRANSLATE_NOOP3("Air", "While the profile opens only with the PIN, its password cannot be changed. Turn that off in Settings, Privacy, Lock first.", "My profile, Password: why the password cannot be changed or removed at level 2; the words of the phones")},
    {Text::LockLevelTwoFirstQuestion, QT_TRANSLATE_NOOP3("Air", "Open the profile without the PIN first?", "Lock: the question when the lock is turned off at level 2; the words of the phones")},
    {Text::LockLevelTwoFirstNote, QT_TRANSLATE_NOOP3("Air", "The profile opens only with the PIN, so the lock stays on until that is turned off. Then you can turn the lock off.", "Lock: under that question; the words of the phones")},
    {Text::LockSpace, QT_TRANSLATE_NOOP3("Air", "Create a second space", "Settings, Privacy, Lock: the row of the second space, a separate account behind a PIN of its own on the same lock screen")},
    {Text::LockSpaceDetail, QT_TRANSLATE_NOOP3("Air", "Its own chats, contacts and Khandaq ID, opened by its own PIN on the same lock screen.", "Settings, Privacy, Lock: under Create a second space")},
    {Text::LockSpaceCreate, QT_TRANSLATE_NOOP3("Air", "Create", "Settings, Privacy, Lock: the button that makes the second space with a new ID, and the verb of its questions")},
    {Text::LockSpaceCreateTitle, QT_TRANSLATE_NOOP3("Air", "Create a second space", "Lock: title of the questions before the second space is made with a new ID")},
    {Text::LockSpaceImportTitle, QT_TRANSLATE_NOOP3("Air", "Import a profile as the second space", "Lock: title of the questions and of the file dialog when the second space takes a profile file")},
    {Text::LockSpaceErases, QT_TRANSLATE_NOOP3("Air", "This erases any other space on this device, with its chats, contacts, files and settings. Your current space is not touched.", "Lock: said every time before a second space is made, the format changes or the lock is turned off, whether a second space is there or not")},
    {Text::LockSpaceCreated, QT_TRANSLATE_NOOP3("Air", "The second space is ready. Lock Khandaq and enter its PIN to open it. Its notifications are off until you turn them on there.", "Lock: once the second space is made and its recovery key shown")},
    {Text::LockSpaceImportOwn, QT_TRANSLATE_NOOP3("Air", "This is the profile open now. The second space needs an account of its own.", "Lock: a profile file refused for the second space, as it holds the ID of the profile open now")},
    {Text::LockSpaceDelete, QT_TRANSLATE_NOOP3("Air", "Delete this space", "Settings, Privacy, Lock, in the second space: the row that deletes it, and the title of its question")},
    {Text::LockSpaceDeleteMessage, QT_TRANSLATE_NOOP3("Air", "Its account, chats, contacts, files and settings, its PIN and its recovery key are erased from this device. This cannot be undone.", "Lock, in the second space: under Delete this space, and in its question")},
    {Text::LockSpaceDeleteDetail, QT_TRANSLATE_NOOP3("Air", "Its chats, contacts, files and settings are erased, and Khandaq returns to your other space, locked.", "Settings, Privacy, Lock, in the second space: under Delete this space")},
    {Text::LockSpaceOpenFailedTitle, QT_TRANSLATE_NOOP3("Air", "This space could not be opened", "Lock: its PIN was right, and its files did not open")},
    {Text::LockSpaceOpenFailed, QT_TRANSLATE_NOOP3("Air", "Its files on this device are damaged or missing.", "Lock: under This space could not be opened")},
    {Text::LockSpaceSettingsNote, QT_TRANSLATE_NOOP3("Air", "Settings of this computer (language, sounds, window, devices, network) changed here last only until you lock this space.", "Settings, in the second space only: under the title of each section; its own settings are kept, those of the computer are not")},
    {Text::SettingsHistoryEraseTitle, QT_TRANSLATE_NOOP3("Air", "Erase the history kept so far?", "Settings, Privacy: question once Keep chat history is turned off")},
    {Text::SettingsHistoryEraseMessage, QT_TRANSLATE_NOOP3("Air", "New messages are no longer kept. Erasing removes the chats kept so far from this device; messages waiting to be sent and Saved Messages stay.", "Settings, Privacy: the question once Keep chat history is turned off")},
    {Text::SettingsHistoryEraseAction, QT_TRANSLATE_NOOP3("Air", "Erase", "Settings, Privacy: the verb of the history question")},
    {Text::SettingsHistoryErased, QT_TRANSLATE_NOOP3("Air", "History erased", "Settings, Privacy: toast")},
    {Text::HiddenTitle, QT_TRANSLATE_NOOP3("Air", "Hidden in groups", "Settings, Privacy: the members whose messages this computer hides in every group")},
    {Text::HiddenSectionNote, QT_TRANSLATE_NOOP3("Air", "Their messages are not shown in any group. The list is kept on this device only.", "Settings, Privacy: under Hidden in groups")},
    {Text::HiddenEmpty, QT_TRANSLATE_NOOP3("Air", "Members whose messages you hide from a group's dossier appear here.", "Settings, Privacy: nobody is hidden")},
    {Text::HiddenShown, QT_TRANSLATE_NOOP3("Air", "Messages shown again", "Settings, Privacy: toast after Show their messages")},
    {Text::SettingsImport, QT_TRANSLATE_NOOP3("Air", "Import", "Settings, Profile transfer: opens a profile from a file; also the title of the file dialog")},
    {Text::SettingsImportProfile, QT_TRANSLATE_NOOP3("Air", "Import profile", "Settings, Profile transfer: opens a profile from a file; also the title of the file dialog")},
    {Text::SettingsImportTitle, QT_TRANSLATE_NOOP3("Air", "Import a profile?", "Settings, Profile transfer: question before the file is chosen")},
    {Text::SettingsImportMessage, QT_TRANSLATE_NOOP3("Air", "The app logs out of this profile and opens the one from the file.", "Settings, Profile transfer: first sentence of the question; what logging out means follows it")},
    {Text::SettingsImportAction, QT_TRANSLATE_NOOP3("Air", "Choose a file", "Settings, Profile transfer: the verb of the import question")},
    {Text::SettingsImportMove, QT_TRANSLATE_NOOP3("Air", "Move", "The verb of the import question for a profile file opened with the app, as on the phones")},
    {Text::SettingsImportFailedTitle, QT_TRANSLATE_NOOP3("Air", "The profile wasn't imported", "Settings, Profile transfer: title of the error")},
    {Text::SettingsPortable, QT_TRANSLATE_NOOP3("Air", "Keep the profile next to the app", "Settings, Profile transfer: portable mode, for running from a removable drive")},
    {Text::SettingsPortableDetail, QT_TRANSLATE_NOOP3("Air", "For running Khandaq from a removable drive. Chat history and contact photos stay in the folder they are in now.", "Settings, Profile transfer: under Keep the profile next to the app")},
    {Text::SettingsUdp, QT_TRANSLATE_NOOP3("Air", "Use UDP", "Settings, Network: switch")},
    {Text::SettingsUdpProxy, QT_TRANSLATE_NOOP3("Air", "Off while a proxy is set: a proxy carries TCP only.", "Settings, Network: under Use UDP")},
    {Text::SettingsIpv6, QT_TRANSLATE_NOOP3("Air", "Use IPv6", "Settings, Network: switch")},
    {Text::SettingsLan, QT_TRANSLATE_NOOP3("Air", "Find contacts on the local network", "Settings, Network: LAN discovery")},
    {Text::SettingsProxy, QT_TRANSLATE_NOOP3("Air", "Connect through your own proxy", "Settings, Network: the switch of a proxy the person runs; its type, address and port show under it while it is on")},
    {Text::SettingsProxyType, QT_TRANSLATE_NOOP3("Air", "Proxy type", "Settings, Network: the kind of the proxy, SOCKS5 or HTTP, under Connect through your own proxy")},
    {Text::SettingsProxyAddress, QT_TRANSLATE_NOOP3("Air", "Proxy address", "Settings, Network: field")},
    {Text::SettingsProxyPort, QT_TRANSLATE_NOOP3("Air", "Proxy port", "Settings, Network: number field")},
    {Text::SettingsNetworkRestart, QT_TRANSLATE_NOOP3("Air", "Network settings take effect the next time you log in.", "Settings, Network: under the proxy")},
    // KHANDAQ (NET-02, docs/NETWORK.md rule 50): the phones' words for a proxy that cannot be used.
    {Text::SettingsProxyNeedsAddress, QT_TRANSLATE_NOOP3("Air", "Enter the address of the proxy first: an IP address, such as 127.0.0.1.", "Settings, Network: under the proxy's fields, and under the state of the node while it waits for them")},
    {Text::SettingsProxyBadPort, QT_TRANSLATE_NOOP3("Air", "Enter a port from 1 to 65535.", "Settings, Network: under the proxy's fields, and under the state of the node while it waits for them")},
    {Text::SettingsAttachments, QT_TRANSLATE_NOOP3("Air", "Download attachments", "Settings, Network: row of Always, Small files and Never")},
    {Text::SettingsAttachmentsAlways, QT_TRANSLATE_NOOP3("Air", "Always", "Settings, Network: download attachments choice")},
    {Text::SettingsAttachmentsSmall, QT_TRANSLATE_NOOP3("Air", "Small files", "Settings, Network: download attachments choice, files up to the size limit")},
    {Text::SettingsAttachmentsNever, QT_TRANSLATE_NOOP3("Air", "Never", "Settings, Network: download attachments choice")},
    {Text::SettingsAttachmentsLimit, QT_TRANSLATE_NOOP3("Air", "Size limit", "Settings, Network: number field in megabytes; bigger files wait for Accept")},
    {Text::SettingsSaveTo, QT_TRANSLATE_NOOP3("Air", "Save files to", "Settings, Network: the folder files go to; also the title of the folder dialog")},
    {Text::SettingsDownloadsFolder, QT_TRANSLATE_NOOP3("Air", "Downloads", "Settings, Network: under Save files to, the downloads folder of the system, by its usual name in this language")},
    {Text::SettingsChange, QT_TRANSLATE_NOOP3("Air", "Change", "Settings, Network: chooses another folder")},
    {Text::SettingsAttachmentsNote, QT_TRANSLATE_NOOP3("Air", "Files that do not download by themselves wait for Accept in the chat.", "Settings, Network: under Download attachments; Accept is the button of a file")},
    {Text::SettingsAttachmentsGroups, QT_TRANSLATE_NOOP3("Air", "Files sent in a group are saved in Khandaq Groups, each group in its own folder.", "Settings, Network: under Download attachments; Khandaq Groups is the name of a folder, keep it")},
    {Text::SettingsShareIn, QT_TRANSLATE_NOOP3("Air", "Sharing from other apps", "Settings, Data and storage, Windows: the switch that puts Khandaq in the Send to menu of files")},
    {Text::SettingsShareInSendTo, QT_TRANSLATE_NOOP3("Air", "Puts Khandaq in the Send to menu of files: what you send there goes to the chat you choose.", "Settings, Data and storage, Windows: under Sharing from other apps")},
    {Text::SettingsLog, QT_TRANSLATE_NOOP3("Air", "Log for support", "Settings, Network: group of the log support asks for")},
    {Text::SettingsLogSave, QT_TRANSLATE_NOOP3("Air", "Save the log", "Settings, Network: button; also the title of the save dialog")},
    {Text::SettingsLogCopy, QT_TRANSLATE_NOOP3("Air", "Copy the log", "Settings, Network: button")},
    {Text::SettingsLogSaved, QT_TRANSLATE_NOOP3("Air", "Log saved", "Settings, Network: toast")},
    {Text::SettingsLogCopied, QT_TRANSLATE_NOOP3("Air", "Log copied", "Settings, Network: toast")},
    // KHANDAQ (28.11.2026, C10): the state of the network as text for support; nothing is sent.
    {Text::SettingsDiagnosticsCopy, QT_TRANSLATE_NOOP3("Air", "Copy diagnostics", "Settings, Network: button beside the log; the network as the app sees it, as text for support")},
    {Text::SettingsDiagnosticsCopied, QT_TRANSLATE_NOOP3("Air", "Diagnostics copied", "Settings, Network: toast")},
    {Text::SettingsLogFailedTitle, QT_TRANSLATE_NOOP3("Air", "The log wasn't saved", "Settings, Network: title of the error")},
    {Text::SettingsLogFilter, QT_TRANSLATE_NOOP3("Air", "Log (*.log)", "Settings, Network: file type of a saved log; keep (*.log)")},
    {Text::SettingsLogNote, QT_TRANSLATE_NOOP3("Air", "Technical details of the app and its connection, if support asks for them.", "Settings, Network: under the buttons of the log")},
    {Text::NetworkTitleDirect, QT_TRANSLATE_NOOP3("Air", "Online, direct", "Settings, Network: the state of our node, connected over UDP")},
    {Text::NetworkTitleRelay, QT_TRANSLATE_NOOP3("Air", "Online, via a relay", "Settings, Network: the state of our node, connected through a TCP relay")},
    {Text::NetworkTitleConnecting, QT_TRANSLATE_NOOP3("Air", "Connecting", "Settings, Network: the state of our node, looking for the network")},
    {Text::NetworkTitleOffline, QT_TRANSLATE_NOOP3("Air", "No network", "Settings, Network: the state of our node, the computer has no network")},
    {Text::NetworkMeaningDirect, QT_TRANSLATE_NOOP3("Air", "Messages go at once, straight to the other device.", "Settings, Network: what the direct state means")},
    {Text::NetworkMeaningRelay, QT_TRANSLATE_NOOP3("Air", "Messages go at once through a relay: this network closes the direct path, and delivery does not suffer.", "Settings, Network: what the relay state means")},
    {Text::NetworkMeaningConnecting, QT_TRANSLATE_NOOP3("Air", "This computer has internet and the app is looking for the network. New messages wait in transit and go on their own.", "Settings, Network: what the connecting state means")},
    {Text::NetworkMeaningOffline, QT_TRANSLATE_NOOP3("Air", "This computer has no internet. New messages wait in transit and go once it is back.", "Settings, Network: what having no network means")},
    // KHANDAQ (28.11.2026, C5): a network that let nothing through for 3 minutes
    // (RestrictedNetworkMode).
    {Text::NetRestricted, QT_TRANSLATE_NOOP3("Air", "no connection through this internet", "own node: the computer has a network, and for 3 minutes nothing got through it")},
    {Text::NetworkTitleRestricted, QT_TRANSLATE_NOOP3("Air", "No connection through this internet", "Settings, Network: the state of our node, a network that let nothing through for 3 minutes")},
    {Text::NetworkMeaningRestricted, QT_TRANSLATE_NOOP3("Air", "No connection to the Khandaq network through this internet. On mobile internet in Russia this usually means restrictions; Khandaq reconnects by itself on Wi-Fi or home internet.", "Settings, Network: the one hint of a restricted-network episode")},
    {Text::NetworkInternet, QT_TRANSLATE_NOOP3("Air", "Internet", "Settings, Network: row, whether the computer has internet")},
    {Text::NetworkInternetYes, QT_TRANSLATE_NOOP3("Air", "Available", "Settings, Network: value of the Internet row")},
    {Text::NetworkInternetNo, QT_TRANSLATE_NOOP3("Air", "None", "Settings, Network: value of the Internet row")},
    {Text::NetworkLink, QT_TRANSLATE_NOOP3("Air", "Link", "Settings, Network: row, how our node is linked")},
    {Text::NetworkLinkDirect, QT_TRANSLATE_NOOP3("Air", "Direct", "Settings, Network: value of the Link row")},
    {Text::NetworkLinkRelay, QT_TRANSLATE_NOOP3("Air", "Via a relay", "Settings, Network: value of the Link row")},
    {Text::NetworkLinkNone, QT_TRANSLATE_NOOP3("Air", "Not yet", "Settings, Network: value of the Link row while not linked")},
    {Text::NetworkNodes, QT_TRANSLATE_NOOP3("Air", "Nodes", "Settings, Network: row, how many nodes our node is linked with; the value is a number")},
    {Text::NetworkNodesNote, QT_TRANSLATE_NOOP3("Air", "Relays this computer is connected to and contacts it reaches directly.", "Settings, Network: what the Nodes row counts")},
    {Text::NetworkReconnect, QT_TRANSLATE_NOOP3("Air", "Connect again", "Settings, Network: button, only while the app connects with internet at hand")},
    {Text::NetworkReconnectToast, QT_TRANSLATE_NOOP3("Air", "Connecting again", "Settings, Network: toast after Connect again")},
    {Text::SettingsRestore, QT_TRANSLATE_NOOP3("Air", "Restore default network settings", "Settings, Network: button in the danger style")},
    {Text::SettingsRestoreTitle, QT_TRANSLATE_NOOP3("Air", "Restore default network settings?", "Settings, Network: question")},
    {Text::SettingsRestoreMessage, QT_TRANSLATE_NOOP3("Air", "UDP, IPv6, the local network and the proxy go back to the values of a new profile. They take effect the next time you log in.", "Settings, Network: consequence of restoring")},
    {Text::SettingsRestoreAction, QT_TRANSLATE_NOOP3("Air", "Restore", "Settings, Network: the verb of the restore question")},
    {Text::SettingsRestored, QT_TRANSLATE_NOOP3("Air", "Network settings restored", "Settings, Network: toast")},
    {Text::SettingsRestoreAppearance, QT_TRANSLATE_NOOP3("Air", "Restore default appearance", "Settings, Appearance: button in the danger style")},
    {Text::SettingsRestoreAppearanceTitle, QT_TRANSLATE_NOOP3("Air", "Restore default appearance?", "Settings, Appearance: question")},
    {Text::SettingsRestoreAppearanceMessage, QT_TRANSLATE_NOOP3("Air", "The theme, your colours, the chat backgrounds and the text settings go back to how Khandaq looks at first.", "Settings, Appearance: consequence of restoring")},
    {Text::SettingsRestoreAppearanceAction, QT_TRANSLATE_NOOP3("Air", "Restore", "Settings, Appearance: the verb of the restore question")},
    {Text::SettingsYourColours, QT_TRANSLATE_NOOP3("Air", "Your colours", "Settings, Appearance: the row under the black switch, and the title of its page")},
    {Text::SettingsYourColoursOn, QT_TRANSLATE_NOOP3("Air", "On", "Settings, Appearance: the value of the Your colours row while they are the theme")},
    {Text::SettingsBack, QT_TRANSLATE_NOOP3("Air", "Back", "Settings, Your colours: the button that goes back to Appearance")},
    {Text::ColoursSideLight, QT_TRANSLATE_NOOP3("Air", "light", "Settings, Your colours: the light side, named in a warning of one side")},
    {Text::ColoursSideDark, QT_TRANSLATE_NOOP3("Air", "dark", "Settings, Your colours: the dark side, named in a warning of one side")},
    {Text::ColoursAccent, QT_TRANSLATE_NOOP3("Air", "Accent", "Settings, Your colours: group of the accent")},
    {Text::ColoursOwn, QT_TRANSLATE_NOOP3("Air", "Your messages", "Settings, Your colours: group of the fill of your messages")},
    {Text::ColoursOther, QT_TRANSLATE_NOOP3("Air", "Their messages", "Settings, Your colours: group of the fill of their messages")},
    {Text::ColoursGround, QT_TRANSLATE_NOOP3("Air", "Chat background", "Settings, Your colours: group of the ground of a conversation")},
    {Text::ColoursThemes, QT_TRANSLATE_NOOP3("Air", "Theme's", "Settings, Your colours: the choice of the colour of the theme, no colour of yours")},
    {Text::ColoursOtherColour, QT_TRANSLATE_NOOP3("Air", "Other colour", "Settings, Your colours: the choice that opens the colour picker")},
    {Text::ColoursReset, QT_TRANSLATE_NOOP3("Air", "Reset colours", "Settings, Your colours: button, every group back to the theme's colour")},
    {Text::ColoursWarning, QT_TRANSLATE_NOOP3("Air", "%1: %2", "Settings, Your colours: a warning of both sides; %1 is the group, %2 the warning")},
    {Text::ColoursWarningSide, QT_TRANSLATE_NOOP3("Air", "%1, %2: %3", "Settings, Your colours: a warning of one side; %1 is the group, %2 the side, %3 the warning")},
    {Text::ColoursFix, QT_TRANSLATE_NOOP3("Air", "Fix", "Settings, Your colours: button of a warning, the nearest colour without it")},
    {Text::ColoursKeep, QT_TRANSLATE_NOOP3("Air", "Keep", "Settings, Your colours: button of a warning, the colour stays and the warning goes")},
    {Text::ColoursFixFirst, QT_TRANSLATE_NOOP3("Air", "Fix the warning first", "Settings, Your colours: why Apply waits")},
    {Text::ColoursUnreadable, QT_TRANSLATE_NOOP3("Air", "Text on this colour can't be read", "Settings, Your colours: warning")},
    {Text::ColoursHardToRead, QT_TRANSLATE_NOOP3("Air", "Text on this colour is hard to read", "Settings, Your colours: warning")},
    {Text::ColoursBlends, QT_TRANSLATE_NOOP3("Air", "Messages blend into the background", "Settings, Your colours: warning")},
    {Text::ColoursSides, QT_TRANSLATE_NOOP3("Air", "Your messages look like theirs", "Settings, Your colours: warning")},
    {Text::ColoursLikePrivate, QT_TRANSLATE_NOOP3("Air", "Looks like a private message", "Settings, Your colours: warning, your messages near the fill of a private message")},
    {Text::ColoursLikeOnItsWay, QT_TRANSLATE_NOOP3("Air", "Looks like a message on its way", "Settings, Your colours: warning, your messages near the fill of a message on its way")},
    {Text::ColoursLikeFailed, QT_TRANSLATE_NOOP3("Air", "Looks like a message that was not sent", "Settings, Your colours: warning, your messages near the fill of a message that failed")},
    {Text::ColoursLikeOnline, QT_TRANSLATE_NOOP3("Air", "Looks like the colour of online", "Settings, Your colours: warning, the accent near the colour of online")},
    {Text::ColoursLikeTransit, QT_TRANSLATE_NOOP3("Air", "Looks like the colour of a message on its way", "Settings, Your colours: warning, the accent near the colour of a message on its way")},
    {Text::ColoursLikeError, QT_TRANSLATE_NOOP3("Air", "Looks like the colour of an error", "Settings, Your colours: warning, the accent near the colour of an error")},
    {Text::ColoursLikePrivateColour, QT_TRANSLATE_NOOP3("Air", "Looks like the colour of a private message", "Settings, Your colours: warning, the accent near the colour of a private message")},
    {Text::ColoursLikeFocus, QT_TRANSLATE_NOOP3("Air", "Looks like the colour of the keyboard focus", "Settings, Your colours: warning, the accent near the colour of the keyboard focus")},
    {Text::ColoursMarks, QT_TRANSLATE_NOOP3("Air", "Marks on this colour are hard to see", "Settings, Your colours: warning")},
    {Text::SettingsChatWallpaper, QT_TRANSLATE_NOOP3("Air", "Chat wallpaper", "Settings, Appearance: the row under Your colours, and the title of its page")},
    {Text::WallpaperNone, QT_TRANSLATE_NOOP3("Air", "None", "Settings, Chat wallpaper: the tile of the plain ground, and the value of the row without a wallpaper")},
    {Text::WallpaperGradient, QT_TRANSLATE_NOOP3("Air", "Gradient", "Settings, Chat wallpaper: the tile of the gradient down the view")},
    {Text::WallpaperRadial, QT_TRANSLATE_NOOP3("Air", "Radial", "Settings, Chat wallpaper: the tile of the gradient from the top middle")},
    {Text::WallpaperSolid, QT_TRANSLATE_NOOP3("Air", "Solid colour", "Settings, Chat wallpaper: the value of the row for a colour of its own")},
    {Text::WallpaperIntensity, QT_TRANSLATE_NOOP3("Air", "Intensity", "Settings, Chat wallpaper: slider of a pattern")},
    {Text::WallpaperScale, QT_TRANSLATE_NOOP3("Air", "Scale", "Settings, Chat wallpaper: slider of a pattern")},
    {Text::WallpaperBrightness, QT_TRANSLATE_NOOP3("Air", "Brightness", "Settings, Chat wallpaper: slider of a pattern and a gradient")},
    {Text::WallpaperMoved, QT_TRANSLATE_NOOP3("Air", "%1 moved to %2 so messages stand out", "Settings, Chat wallpaper: what the fit moved on both sides; %1 is the setting, %2 its value")},
    {Text::WallpaperMovedLight, QT_TRANSLATE_NOOP3("Air", "%1 moved to %2 so messages stand out in the light theme", "Settings, Chat wallpaper: what the fit moved for the light side; %1 is the setting, %2 its value")},
    {Text::WallpaperMovedDark, QT_TRANSLATE_NOOP3("Air", "%1 moved to %2 so messages stand out in the dark theme", "Settings, Chat wallpaper: what the fit moved for the dark side; %1 is the setting, %2 its value")},
    {Text::WallpaperBlendsLight, QT_TRANSLATE_NOOP3("Air", "Messages blend into the background in the light theme", "Settings, Chat wallpaper: warning of the light side")},
    {Text::WallpaperBlendsDark, QT_TRANSLATE_NOOP3("Air", "Messages blend into the background in the dark theme", "Settings, Chat wallpaper: warning of the dark side")},
    {Text::WallpaperSetBack, QT_TRANSLATE_NOOP3("Air", "Set back", "Settings, Chat wallpaper: button of what the fit moved, the person's values back")},
    {Text::WallpaperMenu, QT_TRANSLATE_NOOP3("Air", "Wallpaper", "A chat's menu in the list and its dossier: the item and the section that open the chat's wallpaper")},
    {Text::WallpaperResetChat, QT_TRANSLATE_NOOP3("Air", "Reset for this chat", "A chat's wallpaper: the button that removes the chat's own wallpaper")},
    {Text::WallpaperSameAsAll, QT_TRANSLATE_NOOP3("Air", "Same as all chats", "A chat's dossier, Wallpaper: the value when the chat has no wallpaper of its own")},
    {Text::WallpaperPhoto, QT_TRANSLATE_NOOP3("Air", "Your photo", "Settings, Chat wallpaper: the tile of a photo of the person's own, and the value of the row for it")},
    {Text::WallpaperChooseAnother, QT_TRANSLATE_NOOP3("Air", "Choose another photo", "Settings, Chat wallpaper: the button under the settings of a photo that opens the picker again")},
    {Text::WallpaperPhotoUnreadable, QT_TRANSLATE_NOOP3("Air", "This picture could not be opened", "Settings, Chat wallpaper: the line when the picture chosen does not decode")},
    {Text::WallpaperDim, QT_TRANSLATE_NOOP3("Air", "Dim", "Settings, Chat wallpaper: slider of a photo, how far it fades to the ground")},
    {Text::WallpaperBlur, QT_TRANSLATE_NOOP3("Air", "Blur", "Settings, Chat wallpaper: slider of a photo chosen and not applied yet")},
    {Text::WallpaperBlurAgain, QT_TRANSLATE_NOOP3("Air", "To change the blur, choose the photo again", "Settings, Chat wallpaper: the line in place of Blur once the photo is written")},
    // KHANDAQ (task 16, stage 5): design/DESIGN.md, "Export and import, in detail".
    {Text::SettingsExportAppearance, QT_TRANSLATE_NOOP3("Air", "Export appearance", "Settings, Appearance: the row above Restore default appearance, the title of its page and of the code of the appearance")},
    {Text::SettingsImportAppearance, QT_TRANSLATE_NOOP3("Air", "Import appearance", "Settings, Appearance: the row under Export appearance, and the title of its page")},
    {Text::ExchangeIncludePhoto, QT_TRANSLATE_NOOP3("Air", "Include my photo (%1)", "Export appearance: switch, off each time; %1 is the size of the photo of the chat wallpaper, as 154 KB")},
    {Text::ExchangeSaveFile, QT_TRANSLATE_NOOP3("Air", "Save as a file", "Export appearance: saves the appearance to a file")},
    {Text::ExchangeShowCode, QT_TRANSLATE_NOOP3("Air", "Show code", "Export appearance: shows the QR code of the appearance, for a phone to scan")},
    {Text::ExchangeTooLargeForCode, QT_TRANSLATE_NOOP3("Air", "This appearance is too large for a code. Export it as a file.", "Export appearance: in place of Show code when the appearance does not fit in a QR code")},
    {Text::ExchangeFilter, QT_TRANSLATE_NOOP3("Air", "Khandaq appearance (*.khandaq-appearance)", "Export appearance: the file type of the save dialog; keep (*.khandaq-appearance)")},
    {Text::ExchangeExported, QT_TRANSLATE_NOOP3("Air", "Appearance exported", "Export appearance: toast once the file is saved")},
    {Text::ExchangePasteLink, QT_TRANSLATE_NOOP3("Air", "Paste a link", "Import appearance: the field for a link of an appearance, with Import beside it")},
    {Text::ExchangeReplaces, QT_TRANSLATE_NOOP3("Air", "Apply replaces your theme, colours, wallpaper and text settings. Wallpapers of single chats stay.", "Import appearance: under the preview of the appearance, before Apply")},
    {Text::ExchangePhotoNotIncluded, QT_TRANSLATE_NOOP3("Air", "The photo is not included: your wallpaper stays as it is.", "Import appearance: under the preview when the appearance came without its photo")},
    {Text::ExchangeTooLarge, QT_TRANSLATE_NOOP3("Air", "This file is too large to be a Khandaq appearance.", "Import appearance: a file refused for its size")},
    {Text::ExchangeNotAppearance, QT_TRANSLATE_NOOP3("Air", "This is not a Khandaq appearance file.", "Import appearance: a file of something else")},
    {Text::ExchangeDamaged, QT_TRANSLATE_NOOP3("Air", "This appearance is damaged and cannot be imported.", "Import appearance: a file that is broken or holds a value out of its range")},
    {Text::ExchangeNewer, QT_TRANSLATE_NOOP3("Air", "This appearance was made by a newer Khandaq. Update the app to import it.", "Import appearance: a file of a newer version, or with a theme or pattern this version does not have")},
    {Text::ExchangePhoto, QT_TRANSLATE_NOOP3("Air", "The photo in this file could not be opened.", "Import appearance: the photo of the chat wallpaper in the file does not open")},
    {Text::SettingsAutorun, QT_TRANSLATE_NOOP3("Air", "Open Khandaq when you log in to the computer", "Settings, Startup and window: switch")},
    {Text::SettingsTray, QT_TRANSLATE_NOOP3("Air", "Khandaq icon", "Settings, Startup and window: group of the icon in the menu bar or the tray")},
#ifdef Q_OS_MACOS
    {Text::SettingsTrayIcon, QT_TRANSLATE_NOOP3("Air", "Show in the menu bar", "Settings, Startup and window: the Khandaq icon in the macOS menu bar")},
#else
    {Text::SettingsTrayIcon, QT_TRANSLATE_NOOP3("Air", "Show in the tray", "Settings, Startup and window: the Khandaq icon in the system tray")},
#endif
    {Text::SettingsStartInTray, QT_TRANSLATE_NOOP3("Air", "Start without the window", "Settings, Startup and window: only the icon shows at start")},
    {Text::SettingsMinimizeToTray, QT_TRANSLATE_NOOP3("Air", "Hide the window on minimize", "Settings, Startup and window: minimizing leaves only the icon")},
    {Text::SettingsCloseToTray, QT_TRANSLATE_NOOP3("Air", "Keep running when the window is closed", "Settings, Startup and window: closing leaves only the icon")},
    {Text::SettingsLightIcon, QT_TRANSLATE_NOOP3("Air", "Light icon", "Settings, Startup and window: for a dark menu bar or tray")},
    // KHANDAQ (task 25): the app's own windows of chats, never the operating system's name.
    {Text::SettingsWindows, QT_TRANSLATE_NOOP3("Air", "Chat windows", "Settings, Startup and window: group of the app's own windows of chats (Chats in a separate window, A window for each chat), not the operating system")},
    {Text::SettingsSeparate, QT_TRANSLATE_NOOP3("Air", "Chats in a separate window", "Settings, Startup and window: the chat opens apart from the list")},
    {Text::SettingsWindowEach, QT_TRANSLATE_NOOP3("Air", "A window for each chat", "Settings, Startup and window: switch under Chats in a separate window")},
    {Text::SettingsStatusTitle, QT_TRANSLATE_NOOP3("Air", "Status", "Settings, Startup and window: group")},
    {Text::SettingsAway, QT_TRANSLATE_NOOP3("Air", "Away when idle for", "Settings, Startup and window: number field in minutes; Away is the status")},
    {Text::SettingsMinutes, QT_TRANSLATE_NOOP3("Air", "%1 min", "Settings: a number of minutes in a number field; %1 is the number")},
    {Text::SettingsAwayNever, QT_TRANSLATE_NOOP3("Air", "Never", "Settings, Startup and window: Away when idle for, at 0")},
    {Text::SettingsVersion, QT_TRANSLATE_NOOP3("Air", "Version", "Settings, About")},
    {Text::SettingsCommit, QT_TRANSLATE_NOOP3("Air", "Build", "Settings, About: the commit the app was built from")},
    {Text::SettingsToxcore, QT_TRANSLATE_NOOP3("Air", "Toxcore version", "Settings, About")},
    {Text::SettingsQt, QT_TRANSLATE_NOOP3("Air", "Qt version", "Settings, About")},
    {Text::SettingsCheckUpdates, QT_TRANSLATE_NOOP3("Air", "Check for updates automatically", "Settings, About: switch")},
    {Text::SettingsCheckNow, QT_TRANSLATE_NOOP3("Air", "Check for updates", "Settings, About: the row and its button that check for a newer version at once")},
    {Text::SettingsUpdateChecking, QT_TRANSLATE_NOOP3("Air", "Checking", "Settings, About: beside Check now, while it checks")},
    {Text::SettingsUpdateLatest, QT_TRANSLATE_NOOP3("Air", "You have the latest version", "Settings, About: beside Check now")},
    {Text::SettingsUpdateAvailable, QT_TRANSLATE_NOOP3("Air", "Version %1 is available", "Settings, About: beside Check now; %1 is the version")},
    {Text::SettingsUpdateFailed, QT_TRANSLATE_NOOP3("Air", "Could not check", "Settings, About: beside Check now, when khandaq.org could not be reached or its answer was refused")},
    {Text::SettingsUpdateNotInBuild, QT_TRANSLATE_NOOP3("Air", "This build does not update itself", "Settings, About: beside Check now, in development builds and copies a package manager keeps")},
    {Text::SettingsOwner, QT_TRANSLATE_NOOP3("Air", "Owner and developer: Isa Dagestani", "Settings, About: credit")},
    {Text::SettingsBasedOn, QT_TRANSLATE_NOOP3("Air", "Khandaq is based on qTox, made by the qTox contributors.", "Settings, About")},
    {Text::SettingsWebsite, QT_TRANSLATE_NOOP3("Air", "Website", "Settings, About: link to khandaq.org")},
    {Text::SettingsContributors, QT_TRANSLATE_NOOP3("Air", "qTox contributors", "Settings, About: link to the list of qTox contributors")},
    {Text::SettingsReport, QT_TRANSLATE_NOOP3("Air", "Report a problem", "Settings, Help: a mail to support that names the system and the versions")},
    {Text::SettingsReportCopied, QT_TRANSLATE_NOOP3("Air", "No mail app is set up. The address of support and the details are copied.", "toast: Report a problem found no mail app, so the address and the lines of the mail went to the clipboard")},
    {Text::SettingsLicense, QT_TRANSLATE_NOOP3("Air", "Licenses", "Settings, About: group of the license notice")},
    {Text::NotifyNewMessage, QT_TRANSLATE_NOOP3("Air", "New message", "notification and band: what came, when message text is not shown")},
    {Text::NotifyNewGroupMessage, QT_TRANSLATE_NOOP3("Air", "New group message", "notification: what came in a group, when message text is not shown")},
    {Text::NotifyIncomingFile, QT_TRANSLATE_NOOP3("Air", "Incoming file", "notification and band: a file came, when file names are not shown")},
    {Text::NotifyNewMessages, QT_TRANSLATE_N_NOOP3("Air", "%n new message(s)", "title of a notification for messages from several chats; their names follow"), true},
    {Text::NotifyMessagesFrom, QT_TRANSLATE_N_NOOP3("Air", "%n message(s) from %1", "title of a notification for several messages from one chat; %1 is the chat"), true},
    {Text::NotifyInvite, QT_TRANSLATE_NOOP3("Air", "Invites you to a group", "notification and band under the name of who invites, when the group has no name")},
    {Text::NotifyInviteTo, QT_TRANSLATE_NOOP3("Air", "Invites you to the group %1", "notification and band under the name of who invites; %1 is the group")},
    {Text::BandOpensChat, QT_TRANSLATE_NOOP3("Air", "Opens the chat", "screen reader: what a click on the band of a message does")},
    {Text::BandOpensRequest, QT_TRANSLATE_NOOP3("Air", "Opens the request", "screen reader: what a click on the band of a request does")},
    {Text::BandOpensInvite, QT_TRANSLATE_NOOP3("Air", "Opens the invitation", "screen reader: what a click on the band of an invitation does")},
    {Text::ErrorAddContactTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't add the contact", "title of the error when Tox refused a request or its acceptance")},
    {Text::ErrorJoinGroupTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't join the group", "title of the error when Tox refused to join a group")},
    {Text::ErrorRoleTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't change the role", "title of the error when the group refused a change of role")},
    {Text::ErrorKickTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't remove the member", "title of the error when the group refused to remove a member")},
    {Text::ErrorPrivacyTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't change who can join", "title of the error when the group refused a change of who can join")},
    {Text::ErrorGroupSettingTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't change the group's settings", "title of the error when the group refused a change of its password, its member limit, who writes or who renames it")},
    {Text::ErrorClearHistoryTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't clear the history", "title of the error when the history of a group could not be cleared")},
    {Text::ErrorGroupSelfNameTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't change your name in the group", "title of the error when the group refused our name in it")},
    // KHANDAQ (inbox #13, 27.11): a rename that toxcore refused; the group keeps its name.
    {Text::ErrorGroupRenameTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't change the name", "title of the error when the group refused its new name")},
    {Text::ErrorInviteTitle, QT_TRANSLATE_NOOP3("Air", "Couldn't invite to the group", "title of the error when no invitation went")},
    {Text::ErrorInviteSomeTitle, QT_TRANSLATE_NOOP3("Air", "Not everyone was invited", "title of the error when some invitations went and some did not")},
    {Text::InviteRetry, QT_TRANSLATE_NOOP3("Air", "Try again once the group is connected and they are online.", "what to do when invitations did not go")},
    {Text::AutoLoginFailed, QT_TRANSLATE_NOOP3("Air", "It didn't open by itself at start. Log in to it here.", "under the password field of sign-in: the profile set to open at start did not")},
    {Text::ScreenshotNotSaved, QT_TRANSLATE_NOOP3("Air", "The screenshot couldn't be saved for sending. Try again.", "why a screenshot was not sent")},
    {Text::LinkLocalTitle, QT_TRANSLATE_NOOP3("Air", "Open a local or network file?", "question before a link in a message opens a file:// or smb:// address")},
    {Text::LinkLocalMessage, QT_TRANSLATE_NOOP3("Air", "This link opens a file on your computer or network:\n\n%1\n\nOpening it can run a program on your computer. Links in messages come from other people.", "question before a file:// or smb:// link opens; %1 is the whole address")},
    {Text::LinkOpen, QT_TRANSLATE_NOOP3("Air", "Open", "the verb of the question before a link to a file or a program opens")},
    {Text::ProgramTitle, QT_TRANSLATE_NOOP3("Air", "Open a program?", "question before a received program opens")},
    {Text::ProgramMessage, QT_TRANSLATE_NOOP3("Air", "%1 is a program. Opening it runs it on this computer, and a program from someone else can harm it.", "question before a received program opens; %1 is the file name")},
    {Text::ClearScreenTitle, QT_TRANSLATE_NOOP3("Air", "Clear the messages on screen?", "question of Clear displayed messages in a group or Saved Messages")},
    {Text::ClearScreenMessage, QT_TRANSLATE_NOOP3("Air", "Only this window is cleared: the history on this device stays as it is.", "consequence of Clear displayed messages")},
    {Text::ClearScreenAction, QT_TRANSLATE_NOOP3("Air", "Clear", "the verb of the question of Clear displayed messages")},
    {Text::MessageUnknownFormat, QT_TRANSLATE_NOOP3("Air", "This message is in a form this app cannot show yet", "in place of a message whose markup this version cannot read, in the transcript, the list and notifications; as air_message_unknown_format on the phones")},
    {Text::MessageEdited, QT_TRANSLATE_NOOP3("Air", "edited", "under a message its author changed after sending it; as message_edited_marker on the phones")},
    {Text::MessageReadMore, QT_TRANSLATE_NOOP3("Air", "Read more", "under a long message that shows only its start; shows the whole message; as air_entry_read_more on the phones")},
    {Text::ReplyUnknownSender, QT_TRANSLATE_NOOP3("Air", "Unknown", "in the quote of a reply, in place of the name when the reply does not say who wrote the quoted message; as chat_reply_unknown_sender on the phones")},
    {Text::AuthorUnconfirmed, QT_TRANSLATE_NOOP3("Air", "Author not confirmed", "over a message of a group that a member relayed from its history, in place of the name of the author it names, which nothing proved; as air_group_author_unconfirmed on the phones")},
    {Text::SpokenReply, QT_TRANSLATE_NOOP3("Air", "In reply to %1", "what a screen reader says before the quote of a reply: the name of who wrote the quoted message; as chat_reply_header on the phones")},
    {Text::ReplyToSelf, QT_TRANSLATE_NOOP3("Air", "In reply to yourself", "the title above the message field when the message answers one of your own; as chat_reply_header_self on the phones")},
    {Text::ReplyToMessage, QT_TRANSLATE_NOOP3("Air", "Reply to a message", "the title above the message field when the message answers one whose author is not named, and what a screen reader says before such a quote; as chat_reply_header_message on the phones")},
    {Text::ReplySelfName, QT_TRANSLATE_NOOP3("Air", "You", "in the quote of a reply, in place of the name, when you wrote the quoted message; as chat_reply_self_name on the phones")},
    {Text::MessageReport, QT_TRANSLATE_NOOP3("Air", "Report", "menu action on a message someone else wrote in a group: opens a mail to support about it, with the message")},
    {Text::MessageReply, QT_TRANSLATE_NOOP3("Air", "Reply", "menu action on a message or a file: the next message answers it, with its quote above the message field; as chat_reply_action on the phones")},
    {Text::ReplyCancel, QT_TRANSLATE_NOOP3("Air", "Cancel reply", "the button that takes away the reply above the message field; as chat_reply_cancel on the phones")},
    {Text::ReplyTargetMissing, QT_TRANSLATE_NOOP3("Air", "The quoted message is not in this chat", "toast after a click on the quote of a reply when the chat holds no message it quotes; as chat_reply_target_missing on the phones")},
    {Text::ReplyGoToQuoted, QT_TRANSLATE_NOOP3("Air", "Go to the quoted message", "what a screen reader offers to do on a reply: brings the message its quote quotes to the middle of the chat, as a click on the quote does")},
    {Text::ReplyDeleted, QT_TRANSLATE_NOOP3("Air", "Deleted message", "in the quote of a reply, in place of the quoted words, when the quoted message was deleted on this device; as chat_reply_deleted on the phones")},
    {Text::ReplyTrailBack, QT_TRANSLATE_NOOP3("Air", "Back to the reply", "the round button over the foot of the chat after a click on the quote of a reply: goes back to the reply; what a screen reader says for it, and its tooltip")},
    {Text::ReplyTrailLatest, QT_TRANSLATE_NOOP3("Air", "To the latest messages", "the same round button once it has gone back to every reply: goes to the end of the chat; as air_chat_jump_latest on iOS")},
    {Text::ReplyTrailLatestNew, QT_TRANSLATE_NOOP3("Air", "To the latest messages, new: %1", "what a screen reader says of the round button down while new messages of others below are not seen yet: %1 is how many")},
    {Text::MessageReact, QT_TRANSLATE_NOOP3("Air", "React", "menu of a message or a file: the emoji to react with, ours checked; choosing it again takes it back; as chat_react_action on the phones")},
    {Text::MessageEdit, QT_TRANSLATE_NOOP3("Air", "Edit", "menu action on a text of yours: its words go into the message field to change; as Telegram's Edit")},
    {Text::MessagePin, QT_TRANSLATE_NOOP3("Air", "Pin", "menu action on a message: it joins the pinned messages of the chat, which a bar over the chat shows, on this device only")},
    {Text::MessageUnpin, QT_TRANSLATE_NOOP3("Air", "Unpin", "menu action on a pinned message, and the cross of the bar over the chat: that pin goes, and the bar with the last one")},
    {Text::MessageCopyText, QT_TRANSLATE_NOOP3("Air", "Copy Text", "menu action on a message: copies all its words, or the words chosen in it")},
    {Text::MessageCopyLink, QT_TRANSLATE_NOOP3("Air", "Copy Link", "menu action on a message: copies the link pressed, or the first link of its words")},
    {Text::MessageCopyPhoto, QT_TRANSLATE_NOOP3("Air", "Copy Photo", "menu action on a photo without words: copies the picture")},
    {Text::MessageForward, QT_TRANSLATE_NOOP3("Air", "Forward", "menu action on a message, and a button of the bar of chosen messages: sends them on to a chat you choose")},
    {Text::MessageDelete, QT_TRANSLATE_NOOP3("Air", "Delete", "menu action on a message, and a button of the bar of chosen messages; asks first")},
    {Text::MessageDeleteForMe, QT_TRANSLATE_NOOP3("Air", "Delete for Me", "the choice that deletes a message on this device only")},
    {Text::MessageDeleteForEveryone, QT_TRANSLATE_NOOP3("Air", "Delete for Everyone", "the choice that deletes a message of yours for the person or the group too")},
    {Text::MessageSelect, QT_TRANSLATE_NOOP3("Air", "Select", "menu action on a message: starts choosing messages with it; a click chooses more, Esc ends")},
    {Text::MessagesDeleteTitle, QT_TRANSLATE_N_NOOP3("Air", "Delete %n message(s)?", "title of the confirmation before chosen messages are deleted"), true},
    {Text::PinnedMessage, QT_TRANSLATE_NOOP3("Air", "Pinned Message", "the bar over a chat with the start of its pinned message; a click shows the message")},
    {Text::PinnedMessageOf, QT_TRANSLATE_NOOP3("Air", "Pinned Message %1 of %2", "the bar over a chat with several pinned messages: %1 the number of the one it shows, 1 the earliest pinned, %2 how many the chat has; the bar of a chat with one says Pinned Message")},
    {Text::ForwardTitle, QT_TRANSLATE_NOOP3("Air", "Forward to", "title of the window that chooses the chat a forward goes to")},
    {Text::ForwardSearch, QT_TRANSLATE_NOOP3("Air", "Search chats", "the search field of the window that chooses the chat a forward goes to")},
    {Text::ShareTitle, QT_TRANSLATE_NOOP3("Air", "Send to", "title of the window that chooses the chat files another program shared go to")},
    {Text::ShareNext, QT_TRANSLATE_NOOP3("Air", "Next", "the button of the window that chooses the chat shared files go to: the chat opens with its list of files and Send")},
    {Text::ForwardSend, QT_TRANSLATE_NOOP3("Air", "Send", "the button of the window that chooses a chat: the forward goes to the chat chosen")},
    {Text::ForwardedFrom, QT_TRANSLATE_NOOP3("Air", "Forwarded from %1", "the first line of a forwarded message: %1 is who wrote it; as the phones write it")},
    {Text::ForwardedNobody, QT_TRANSLATE_NOOP3("Air", "Forwarded", "the first line of a forwarded message whose header names nobody, before the dot and the group when it has one; as the phones write it")},
    {Text::ForwardedFromYou, QT_TRANSLATE_NOOP3("Air", "Forwarded from you", "the first line of a forwarded message of yours whose header an older version wrote with its word for you; only shown, never sent")},
    {Text::ForwardNone, QT_TRANSLATE_NOOP3("Air", "No chat by that name", "the window that chooses the chats a forward goes to, when its search finds none")},
    {Text::ForwardComment, QT_TRANSLATE_NOOP3("Air", "Add a comment", "the field under the chats chosen for a forward: words that go before the messages forwarded")},
    {Text::ForwardSendCount, QT_TRANSLATE_NOOP3("Air", "Send (%1)", "the button that sends a forward: %1 is how many chats are chosen")},
    {Text::ForwardSendSpoken, QT_TRANSLATE_NOOP3("Air", "Send to chats: %1", "what a screen reader says of the button that sends a forward: %1 is how many chats are chosen")},
    {Text::ForwardFull, QT_TRANSLATE_NOOP3("Air", "You can choose up to 20 chats", "said when one more chat is chosen for a forward than it may go to; keep the number 20")},
    {Text::ForwardDone, QT_TRANSLATE_NOOP3("Air", "Forwarded to chats: %1", "the line of the toast after a forward to several chats: %1 is how many got it")},
    {Text::ForwardNotSent, QT_TRANSLATE_NOOP3("Air", "Not sent to %1: %2", "a line of the toast after a forward: %1 is the chat that did not get it, %2 why, in the words of that chat")},
    {Text::ForwardDeleted, QT_TRANSLATE_NOOP3("Air", "A deleted message was not forwarded", "a line of the toast after a forward: a message chosen was deleted before Send")},
    {Text::ForwardReadOnly, QT_TRANSLATE_NOOP3("Air", "Read only", "why a group takes no forward: you may not write there")},
    {Text::ForwardFilesAway, QT_TRANSLATE_NOOP3("Air", "Files that are not on this device yet can't be forwarded", "why Forward does nothing: a file chosen has not come whole to this computer")},
    {Text::SelectionCount, QT_TRANSLATE_N_NOOP3("Air", "%n selected", "the bar of chosen messages, in place of the message field: how many are chosen"), true},
    {Text::SelectionCopy, QT_TRANSLATE_NOOP3("Air", "Copy", "a button of the bar of chosen messages: copies their words, one after another")},
    {Text::FooterReadToday, QT_TRANSLATE_NOOP3("Air", "today at %1", "under the menu of a message of yours, after two ticks: it was read today; %1 is the time")},
    {Text::FooterReadYesterday, QT_TRANSLATE_NOOP3("Air", "yesterday at %1", "under the menu of a message of yours, after two ticks: it was read yesterday; %1 is the time")},
    {Text::FooterReadOn, QT_TRANSLATE_NOOP3("Air", "%1 at %2", "under the menu of a message of yours, after two ticks: it was read on a day before; %1 is the date, %2 the time")},
    {Text::FooterRead, QT_TRANSLATE_NOOP3("Air", "read", "under the menu of a message of yours, after two ticks: it was read, when is not known")},
    {Text::FooterDeliveredToday, QT_TRANSLATE_NOOP3("Air", "delivered at %1", "under the menu of a message of yours, after a tick: it reached the person today; %1 is the time")},
    {Text::FooterDeliveredYesterday, QT_TRANSLATE_NOOP3("Air", "delivered yesterday at %1", "under the menu of a message of yours, after a tick: it reached the person yesterday; %1 is the time")},
    {Text::FooterDeliveredOn, QT_TRANSLATE_NOOP3("Air", "delivered %1 at %2", "under the menu of a message of yours, after a tick: it reached the person on a day before; %1 is the date, %2 the time")},
    {Text::FooterDelivered, QT_TRANSLATE_NOOP3("Air", "delivered", "under the menu of a message of yours, after a tick: it reached the person, when is not known")},
    {Text::FooterSending, QT_TRANSLATE_NOOP3("Air", "sending", "under the menu of a message of yours, after a clock: it has not reached the person yet")},
    {Text::NotifyNewReaction,
     QT_TRANSLATE_NOOP3("Air", "New reaction",
                        "notification and band: someone reacted to your message, when message "
                        "text is not shown")},
    {Text::NotifyReactedText,
     QT_TRANSLATE_NOOP3("Air", "Reacted %1 to “%2”",
                        "notification and band under who reacted to your message: %1 is the "
                        "emoji, %2 the start of your message")},
    {Text::NotifyReactedVoice,
     QT_TRANSLATE_NOOP3("Air", "Reacted %1 to your voice message",
                        "notification and band under who reacted: %1 is the emoji")},
    {Text::NotifyReactedVideo,
     QT_TRANSLATE_NOOP3("Air", "Reacted %1 to your video",
                        "notification and band under who reacted: %1 is the emoji")},
    {Text::NotifyReactedPhoto,
     QT_TRANSLATE_NOOP3("Air", "Reacted %1 to your photo",
                        "notification and band under who reacted: %1 is the emoji")},
    {Text::NotifyReactedFile,
     QT_TRANSLATE_NOOP3("Air", "Reacted %1 to your file",
                        "notification and band under who reacted: %1 is the emoji")},
    {Text::NotifyReactedMessage,
     QT_TRANSLATE_NOOP3("Air", "Reacted %1 to your message",
                        "notification and band under who reacted: %1 is the emoji; the message "
                        "has no words to show")},
    {Text::NotifyVideo,
     QT_TRANSLATE_NOOP3("Air", "Video",
                        "notification and band: a video came, in place of the name of its file")},
    {Text::NotifyPhoto,
     QT_TRANSLATE_NOOP3("Air", "Photo",
                        "notification and band: a photo came, in place of the name of its file")},
    {Text::LocationTitle,
     QT_TRANSLATE_NOOP3("Air", "Location",
                        "a place a phone shared: the name under its map, over its coordinates; "
                        "alone in the list of chats and in notifications")},
    {Text::LocationWords,
     QT_TRANSLATE_NOOP3("Air", "Location: %1",
                        "a place a phone shared, in the quote of a reply, a search hit and the "
                        "export: %1 is its coordinates, as 55.75580, 37.61730")},
    {Text::NotifyReactedLocation,
     QT_TRANSLATE_NOOP3("Air", "Reacted %1 to your location",
                        "notification and band under who reacted: %1 is the emoji, on a place "
                        "you shared")},
    {Text::AlbumGroup,
     QT_TRANSLATE_NOOP3("Air", "Group",
                        "dialog before photos go: the switch that sends two or more photos and "
                        "videos as one album; off, each goes as a file of its own")},
    {Text::AlbumTooMany,
     QT_TRANSLATE_NOOP3("Air", "Up to 20 photos and videos at once",
                        "dialog before photos go: why the 21st photo or video makes no album")},
    {Text::AlbumCaptionTooLong,
     QT_TRANSLATE_NOOP3("Air", "The caption is too long: shorten it",
                        "dialog before photos go: under the caption past its limit; Send stays off")},
    {Text::AlbumCaptionHint,
     QT_TRANSLATE_NOOP3("Air", "Add a caption",
                        "dialog before photos go: the empty field for the words of the album")},
    {Text::AlbumWords,
     QT_TRANSLATE_NOOP3("Air", "Album: %1",
                        "an album of photos and videos in the list of chats, a reply and a "
                        "notification: %1 is what it holds, as \"5 photos\"")},
    {Text::AlbumPhotos,
     QT_TRANSLATE_N_NOOP3("Air", "%n photo(s)", "what an album holds: how many photos"), true},
    {Text::AlbumVideos,
     QT_TRANSLATE_N_NOOP3("Air", "%n video(s)", "what an album holds: how many videos"), true},
    {Text::AlbumPhotosVideos,
     QT_TRANSLATE_NOOP3("Air", "%1, %2",
                        "what an album holds: %1 how many photos, %2 how many videos, as "
                        "\"3 photos, 2 videos\"")},
    {Text::AlbumAndSize,
     QT_TRANSLATE_NOOP3("Air", "%1, %2",
                        "dialog before photos go, over Send: %1 the album, as \"Album: 5 photos\", "
                        "%2 the size of all of it, as \"12.4 MB\"")},
    {Text::AlbumViewerCount,
     QT_TRANSLATE_NOOP3("Air", "%1 of %2",
                        "the viewer of an album, over the photo: %1 which one shows, %2 how many "
                        "the album has")},
    {Text::AlbumDownloadAll,
     QT_TRANSLATE_NOOP3("Air", "Download all", "menu of an album: accept every item still offered")},
    {Text::AlbumShowAll,
     QT_TRANSLATE_NOOP3("Air", "Show all",
                        "menu of an album of Khandaq Community: show every item that is on this "
                        "computer already and waits for a click")},
    {Text::AlbumCancelSending,
     QT_TRANSLATE_NOOP3("Air", "Cancel sending",
                        "menu of an album of ours: stop every item that still goes or waits to go")},
    {Text::AlbumSaveAll,
     QT_TRANSLATE_NOOP3("Air", "Save all",
                        "menu of an album: copy every item that is here into a folder")},
    {Text::AlbumCopyCaption,
     QT_TRANSLATE_NOOP3("Air", "Copy caption", "menu of an album: copy its words")},
    {Text::AlbumRemoveItem,
     QT_TRANSLATE_NOOP3("Air", "Remove",
                        "dialog before photos go: the control on a photo or video that takes it "
                        "out of what goes")},
    {Text::AlbumMoveItem,
     QT_TRANSLATE_NOOP3("Air", "Drag to change the order",
                        "dialog before photos go: what the handle of a photo or video says to a "
                        "screen reader and as a tooltip")},
    {Text::AlbumChosen,
     QT_TRANSLATE_NOOP3("Air", "Chosen: %1 of %2",
                        "dialog before photos go, over them: %1 how many photos and videos are "
                        "chosen, %2 the most an album takes")},
    {Text::AlbumSending,
     QT_TRANSLATE_NOOP3("Air", "Sending: %1 of %2, %3%",
                        "over the bottom of an album of ours while it goes: %1 the items that went "
                        "whole, %2 how many it has, %3 the share of its bytes that went, in "
                        "percent")},
    {Text::AlbumReceived,
     QT_TRANSLATE_NOOP3("Air", "Received: %1 of %2",
                        "over the bottom of an album that comes: %1 the items here whole, %2 how "
                        "many it has")},
    {Text::AlbumNotSent,
     QT_TRANSLATE_NOOP3("Air", "Not sent: %1",
                        "over the bottom of an album of ours: how many of its items were not sent; "
                        "a tap on one sends it again")},
    {Text::AlbumSaveItem,
     QT_TRANSLATE_NOOP3("Air", "Save",
                        "the viewer of an album: copy the photo or video shown into a folder")},
    {Text::SystemRowNameOpens,
     QT_TRANSLATE_NOOP3("Air", "Open menu for %1",
                        "what a screen reader says for the name of a member in a line of a "
                        "group nobody wrote, as \"Amina has joined the group\": it opens the "
                        "member's menu, as a click on it does; %1 is the name")},
    {Text::EditUndo, QT_TRANSLATE_NOOP3("Air", "Undo", "the Edit menu of macOS: takes back the last change of the field that has the focus")},
    {Text::EditRedo, QT_TRANSLATE_NOOP3("Air", "Redo", "the Edit menu of macOS: makes the change taken back again")},
    {Text::EditCut, QT_TRANSLATE_NOOP3("Air", "Cut", "the Edit menu of macOS: moves the selected text to the clipboard")},
    {Text::EditCopy, QT_TRANSLATE_NOOP3("Air", "Copy", "the Edit menu of macOS: copies what is selected")},
    {Text::EditPaste, QT_TRANSLATE_NOOP3("Air", "Paste", "the Edit menu of macOS: puts the clipboard into the field that has the focus")},
    {Text::EditSelectAll, QT_TRANSLATE_NOOP3("Air", "Select All", "the Edit menu of macOS: selects everything in the field or the conversation that has the focus")},
    {Text::ChatSelect, QT_TRANSLATE_NOOP3("Air", "Select", "menu action on a chat of the list: starts choosing chats with it, to delete them together; a click chooses more, Esc ends")},
    {Text::ChatsSelected, QT_TRANSLATE_NOOP3("Air", "Selected: %1", "over the chat list while chats are chosen: how many are chosen")},
    {Text::ChatsDelete, QT_TRANSLATE_NOOP3("Air", "Delete", "a button over the chat list while chats are chosen: asks, then deletes them")},
    {Text::ChatsDeleteTitle, QT_TRANSLATE_NOOP3("Air", "Delete selected chats (%1)?", "question before the chats chosen in the list are deleted: %1 how many")},
    {Text::ChatsDeleteMessage, QT_TRANSLATE_NOOP3("Air", "The conversations will be deleted from this device, and you will leave the selected groups.", "what deleting the chats chosen in the list does")},
    {Text::NotificationsOn, QT_TRANSLATE_NOOP3("Air", "On", "dossier, Notifications: the chat notifies as usual (the phones' value of the Notifications row)")},
    {Text::NotificationsSoundOff, QT_TRANSLATE_NOOP3("Air", "Sound off", "dossier, Notifications: the chat notifies without a sound (its own sound is No sound)")},
    {Text::NotificationsMutedUntil, QT_TRANSLATE_NOOP3("Air", "Muted until %1", "dossier, Notifications: the chat is muted until %1, a clock time today or a date with a time")},
    {Text::NotificationsMuted, QT_TRANSLATE_NOOP3("Air", "Muted", "dossier, Notifications: the chat is muted for good")},
    {Text::PlayNextVoice, QT_TRANSLATE_NOOP3("Air", "Next voice message", "what a screen reader says when the next voice note of the conversation starts by itself, the one before having played to its end")},
    {Text::PlayNextVideo, QT_TRANSLATE_NOOP3("Air", "Next video message", "what a screen reader says when the next video message (a circle) of the conversation starts by itself, the one before having played to its end")},
    {Text::InviteJoinPassword, QT_TRANSLATE_NOOP3("Air", "Join with a password", "group invitation card button, and the title over its field: joins the group with the password the founder set")},
    {Text::GroupAskInviter, QT_TRANSLATE_NOOP3("Air", "If the group does not open, ask %1 to invite you again.", "under the field of a group, and under Group password in its dossier, while it is joined again with a password and waits for an invitation: %1 is the contact whose invitation was taken")},
    {Text::GroupAskMember, QT_TRANSLATE_NOOP3("Air", "If the group does not open, ask a member to invite you again.", "under the field of a group, and under Group password in its dossier, while it is joined again with a password and waits for an invitation, when no contact can be named")},
    {Text::GroupPasswordRemove, QT_TRANSLATE_NOOP3("Air", "Remove the password", "group dossier: the founder's button under the password field; the group has no password then")},
    {Text::GroupRejoinNewMember, QT_TRANSLATE_NOOP3("Air", "You join the group again as a new member: its history stays on this device, your role in it does not.", "Enter password in a group this device was in: what joining it again with another password does")},
    {Text::FooterSent, QT_TRANSLATE_NOOP3("Air", "sent", "under the menu of a message of yours, after one check: it left this device and no receipt came yet")},
    {Text::AttachFile, QT_TRANSLATE_NOOP3("Air", "File", "the paper clip's menu: opens the system dialog, where one file or several are chosen, an audio file too")},
    {Text::AttachScreenshot, QT_TRANSLATE_NOOP3("Air", "Screenshot", "the paper clip's menu: takes a picture of the screen to send")},
    {Text::AttachCamera, QT_TRANSLATE_NOOP3("Air", "Camera", "the paper clip's menu: takes a photo or records a video with the camera of calls; the title of its window too")},
    {Text::CameraShotPhoto, QT_TRANSLATE_NOOP3("Air", "Photo", "the camera of the paper clip's menu: the choice that takes a photo, and the shutter's words then")},
    {Text::CameraShotVideo, QT_TRANSLATE_NOOP3("Air", "Video", "the camera of the paper clip's menu: the choice that records a video, and the shutter's words then")},
    {Text::CameraShotStop, QT_TRANSLATE_NOOP3("Air", "Stop", "the camera of the paper clip's menu: the shutter while a video records; it ends it and the video waits over the field")},
    {Text::CameraShotDenied, QT_TRANSLATE_NOOP3("Air", "Camera access is disabled. Allow camera access in Settings to use this feature.", "the system refuses the camera for Camera of the paper clip's menu; Open Settings follows")},
    {Text::CameraShotMicDenied, QT_TRANSLATE_NOOP3("Air", "Microphone access is disabled. Allow microphone access in Settings to use this feature.", "the system refuses the microphone as a video of the paper clip's camera starts; Open Settings follows")},
    {Text::CameraShotVideoFailed, QT_TRANSLATE_NOOP3("Air", "Could not prepare video for sending.", "the camera of the paper clip's menu: the video could not be recorded or written")},
    {Text::RowInfo, QT_TRANSLATE_NOOP3("Air", "Info", "the menu of a chat's row: opens the chat with its dossier")},
    {Text::ChatDeleteTitle, QT_TRANSLATE_NOOP3("Air", "Delete the chat?", "the question of Delete in the menu of a person's row and of Saved Messages")},
    {Text::ChatDeleteMessage, QT_TRANSLATE_NOOP3("Air", "The conversation will be deleted from this device; the contact stays.", "under Delete the chat? of a person's row")},
    {Text::GroupDeleteTitle, QT_TRANSLATE_NOOP3("Air", "Delete %1?", "the question of Delete in the menu of a group's row; %1 the group's name")},
    {Text::GroupDeleteMessage, QT_TRANSLATE_NOOP3("Air", "The group, its messages and its files are deleted from this device. If you are still in the group, you leave it.", "under the question of Delete of a group's row")},
    {Text::ReactionMore, QT_TRANSLATE_NOOP3("Air", "More", "the menu of a message: the button at the end of the quick reactions that opens every emoji, as a screen reader names it")},
    {Text::ReactionList, QT_TRANSLATE_NOOP3("Air", "Emoji", "the menu of a message: the list of every emoji a reaction may be, as a screen reader names it")},
    {Text::BackupExportLine, QT_TRANSLATE_NOOP3("Air", "An encrypted backup carries the whole profile with its chats and files, under a password you choose. The .tox file carries only your ID and contacts, for moving to another Tox app.", "Export profile: the line under its title, before the two ways to export")},
    {Text::BackupMake, QT_TRANSLATE_NOOP3("Air", "Make an encrypted backup", "Export profile: the main button, opens the sheet of the backup")},
    {Text::BackupExportTox, QT_TRANSLATE_NOOP3("Air", "Export the .tox file", "Export profile: the button under the backup, saves the profile file for another Tox app; keep .tox")},
    {Text::BackupTitle, QT_TRANSLATE_NOOP3("Air", "Encrypted backup", "the sheet of a backup: its title; also the title of what went wrong with one")},
    {Text::BackupWarning, QT_TRANSLATE_NOOP3("Air", "This password protects the whole profile: messages, media and identity. If you lose it, the backup cannot be opened; there is no recovery.", "the sheet of a backup: said before the password is chosen")},
    {Text::BackupPassword, QT_TRANSLATE_NOOP3("Air", "Backup password", "the sheet of a backup, and restoring one: the placeholder of the password field")},
    {Text::BackupRepeat, QT_TRANSLATE_NOOP3("Air", "Repeat password", "the sheet of a backup: the placeholder of the field that repeats the password")},
    {Text::BackupIncludeFiles, QT_TRANSLATE_NOOP3("Air", "Include files (%1)", "the sheet of a backup: a switch, on by default; %1 how large the files are, as 2.25 GB")},
    {Text::BackupIncludeFilesNote, QT_TRANSLATE_NOOP3("Air", "Photos, videos, voice messages and files of every chat that are on this device.", "the sheet of a backup: what Include files takes")},
    {Text::BackupIncludePhotos, QT_TRANSLATE_NOOP3("Air", "Include my photos (%1)", "the sheet of a backup: a switch, off by default, for the photos of wallpapers; %1 how large they are, as 340 KB")},
    {Text::BackupChoosePlace, QT_TRANSLATE_NOOP3("Air", "Choose where to save", "the sheet of a backup: the main button, opens the dialog where the file goes")},
    {Text::BackupCreating, QT_TRANSLATE_NOOP3("Air", "Creating an encrypted backup", "while a backup is being made: the title over its bar")},
    {Text::BackupCreated, QT_TRANSLATE_NOOP3("Air", "Backup created.", "a toast once the backup is saved")},
    {Text::BackupNoSpace, QT_TRANSLATE_NOOP3("Air", "The backup was not made: there is not enough free space where it was to be saved.", "why a backup failed")},
    {Text::BackupNotWritten, QT_TRANSLATE_NOOP3("Air", "The backup was not made: the file could not be written there.", "why a backup failed")},
    {Text::BackupFilter, QT_TRANSLATE_NOOP3("Air", "Khandaq backup (*.kbk)", "the kind of file a backup is saved as, in the file dialog; keep (*.kbk)")},
    {Text::ImportFilterBoth, QT_TRANSLATE_NOOP3("Air", "Profile or backup (*.tox *.kbk)", "Import profile: the kind of file the file dialog shows first; keep (*.tox *.kbk)")},
    {Text::RestoreTitle, QT_TRANSLATE_NOOP3("Air", "Restore backup", "restoring a backup: the title of the page that asks for its password")},
    {Text::RestoreOpen, QT_TRANSLATE_NOOP3("Air", "Open", "restoring a backup: the main button under its password")},
    {Text::RestoreQuestion, QT_TRANSLATE_NOOP3("Air", "Restore this backup?", "restoring a backup: the title of the page that says what it holds")},
    {Text::RestoreSummary, QT_TRANSLATE_NOOP3("Air", "Made %1 on %2: %3, %4 (%5).", "restoring a backup: what it holds; %1 the day it was made, %2 Android, iPhone or a computer, %3 how many chats, %4 how many files, %5 their size")},
    {Text::RestoreBeside, QT_TRANSLATE_NOOP3("Air", "It comes as a profile of its own; the profiles here stay.", "restoring a backup: after what it holds, when it is added beside the profiles of this device")},
    {Text::RestoreChats, QT_TRANSLATE_N_NOOP3("Air", "%n chat(s)", "restoring a backup: how many chats it holds, in the line of what it holds"), true},
    {Text::RestoreFiles, QT_TRANSLATE_N_NOOP3("Air", "%n file(s)", "restoring a backup: how many files it holds, in the line of what it holds"), true},
    {Text::RestoreOnComputer, QT_TRANSLATE_NOOP3("Air", "a computer", "restoring a backup: where it was made, in Made 12 December on a computer")},
    {Text::RestoreVerb, QT_TRANSLATE_NOOP3("Air", "Restore", "restoring a backup: the main button that restores it")},
    {Text::RestoreSameId, QT_TRANSLATE_NOOP3("Air", "This profile is already on this device. Replace it with the backup?", "restoring a backup of a profile that is here: the title of the page")},
    {Text::RestoreReplace, QT_TRANSLATE_NOOP3("Air", "Replace", "restoring a backup of a profile that is here: the main button, the backup takes its place")},
    {Text::RestoreRunning, QT_TRANSLATE_NOOP3("Air", "Restoring the backup", "while a backup is restored: the title over its bar")},
    {Text::RestoreDone, QT_TRANSLATE_NOOP3("Air", "Profile restored.", "once a backup is restored, before the profile opens")},
    {Text::RestoreLookNewer, QT_TRANSLATE_NOOP3("Air", "Your appearance was not restored: it was made by a newer version of Khandaq.", "once a backup is restored: what did not come")},
    {Text::RestoreNoFiles, QT_TRANSLATE_NOOP3("Air", "Some files were not in the backup; they show as not on this device.", "once a backup is restored: what did not come")},
    {Text::RestoreNewerMessages, QT_TRANSLATE_N_NOOP3("Air", "%n message(s) of a newer kind were left out.", "once a backup is restored: what did not come"), true},
    {Text::RestoreAutoDeleted, QT_TRANSLATE_N_NOOP3("Air", "%n message(s) had been auto-deleted.", "once a backup is restored: messages whose auto-delete time had passed, not restored"), true},
    {Text::RestoreAndroidV1, QT_TRANSLATE_NOOP3("Air", "This backup was made by an older Khandaq for Android. Restore it on Android, then make a new backup there.", "restoring a backup: why one made by an older Android app is not restored")},
    {Text::RestoreNewer, QT_TRANSLATE_NOOP3("Air", "This backup was made by a newer version of Khandaq. Update the app first.", "restoring a backup: why it is not restored")},
    {Text::RestoreDamaged, QT_TRANSLATE_NOOP3("Air", "The backup is damaged and cannot be restored.", "restoring a backup: why it is not restored; Details give the code")},
    {Text::RestoreNoRoom, QT_TRANSLATE_NOOP3("Air", "Not enough space: the backup needs %1, %2 free.", "restoring a backup: why it does not start; %1 the room it needs, %2 the room free, as 2.4 GB")},
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9). A period's name (%1, %2 in the lines) is a whole phrase in the
    // nominative, "1 week", "6 days": the words around it are written so that such a phrase reads right in them.
    {Text::AutoDeleteTitle, QT_TRANSLATE_NOOP3("Air", "Auto-delete messages", "the row of a chat's info and of Settings, Privacy: a timer after which new messages are deleted")},
    {Text::AutoDeleteOff, QT_TRANSLATE_NOOP3("Air", "Off", "auto-delete: no timer, the value of its row and the first choice")},
    {Text::AutoDeleteOther, QT_TRANSLATE_NOOP3("Air", "Other period", "auto-delete: the choice that opens the list of the other periods")},
    {Text::AutoDeleteMinutes, QT_TRANSLATE_N_NOOP3("Air", "%n minute(s)", "auto-delete: a period, a whole phrase in the nominative"), true},
    {Text::AutoDeleteHours, QT_TRANSLATE_N_NOOP3("Air", "%n hour(s)", "auto-delete: a period, a whole phrase in the nominative"), true},
    {Text::AutoDeleteDays, QT_TRANSLATE_N_NOOP3("Air", "%n day(s)", "auto-delete: a period, a whole phrase in the nominative"), true},
    {Text::AutoDeleteWeeks, QT_TRANSLATE_N_NOOP3("Air", "%n week(s)", "auto-delete: a period, a whole phrase in the nominative"), true},
    {Text::AutoDeleteMonths, QT_TRANSLATE_N_NOOP3("Air", "%n month(s)", "auto-delete: a period, a whole phrase in the nominative"), true},
    {Text::AutoDeleteYear, QT_TRANSLATE_NOOP3("Air", "1 year", "auto-delete: the longest period")},
    {Text::AutoDeleteRemaining, QT_TRANSLATE_NOOP3("Air", "Deletes in %1", "the line under the menu of a message: the time left before it is auto-deleted, %1 a period as 6 days")},
    {Text::AutoDeleteSpoken, QT_TRANSLATE_NOOP3("Air", "Auto-delete: %1", "what a screen reader says of the timer in the header of a chat, %1 a period as 1 week")},
    {Text::AutoDeleteNotePerson, QT_TRANSLATE_NOOP3("Air", "Applies to new messages in this chat, for both of you. Messages sent before stay.", "auto-delete in a chat with a person: under its choices")},
    {Text::AutoDeleteNoteOld, QT_TRANSLATE_NOOP3("Air", "Older versions of Khandaq and other Tox apps keep the messages.", "auto-delete: under its choices")},
    {Text::AutoDeleteWaiting, QT_TRANSLATE_NOOP3("Air", "%1 gets this when they are online.", "auto-delete: under the row while the person has not been online since the change, %1 their name")},
    {Text::AutoDeleteUnsupported, QT_TRANSLATE_NOOP3("Air", "%1's app does not support auto-delete: messages stay on their device.", "auto-delete: under the row when the person's app never answered the change, %1 their name")},
    {Text::AutoDeleteDefaultNote, QT_TRANSLATE_NOOP3("Air", "Applies to new chats with a person and to your messages in groups you create or join. Chats you have now stay as they are.", "Settings, Privacy: under the default timer of auto-delete")},
    {Text::AutoDeleteApply, QT_TRANSLATE_NOOP3("Air", "Apply to chats", "Settings, Privacy: opens the chats to give the default timer of auto-delete")},
    {Text::AutoDeleteLineOurSet, QT_TRANSLATE_NOOP3("Air", "You set messages to auto-delete after %1.", "service line of a chat: you turned on the timer, %1 a period as 1 week")},
    {Text::AutoDeleteLineOurOff, QT_TRANSLATE_NOOP3("Air", "You turned off auto-delete.", "service line of a chat")},
    {Text::AutoDeleteLineOurDefault, QT_TRANSLATE_NOOP3("Air", "Your default timer applies here: new messages are deleted %1 after they are sent.", "service line of a new chat, %1 a period as 1 week")},
    {Text::AutoDeleteLineTheirSet, QT_TRANSLATE_NOOP3("Air", "%1 set messages to auto-delete after %2.", "service line of a chat: the person turned on the timer, %1 their name, %2 a period as 1 week")},
    {Text::AutoDeleteLineTheirOff, QT_TRANSLATE_NOOP3("Air", "%1 turned off auto-delete.", "service line of a chat, %1 the person's name")},
    {Text::AutoDeleteLineTheirDefault, QT_TRANSLATE_NOOP3("Air", "%1 has auto-delete on for new chats: new messages here are deleted %2 after they are sent.", "service line of a new chat, %1 the person's name, %2 a period as 1 week")},
    // A group (section 5.2): our own timer, for our own messages there; its lines stand on our device only.
    {Text::AutoDeleteTitleOwn, QT_TRANSLATE_NOOP3("Air", "Auto-delete my messages", "the row of a group's settings: our own timer for the messages we send there")},
    {Text::AutoDeleteNoteOwn, QT_TRANSLATE_NOOP3("Air", "Applies to the messages you send in this group from now on, for every member. Messages sent before stay.", "auto-delete in a group: under its choices")},
    {Text::AutoDeleteLineOwnSet, QT_TRANSLATE_NOOP3("Air", "Your messages in this group are deleted %1 after they are sent.", "service line of a group, on this device only: you turned on your own timer, %1 a period as 1 week")},
    {Text::AutoDeleteLineOwnOff, QT_TRANSLATE_NOOP3("Air", "You turned off auto-delete for your messages in this group.", "service line of a group, on this device only")},
    {Text::AutoDeleteLineOwnDefault, QT_TRANSLATE_NOOP3("Air", "Your default timer applies here: your messages in this group are deleted %1 after they are sent.", "service line of a new group, on this device only, %1 a period as 1 week")},
    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md section 4).
    {Text::CallCamera, QT_TRANSLATE_NOOP3("Air", "Camera", "the video call stage: the switch of our camera, under its circle")},
    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md sections 1, 3).
    {Text::CallWindowTitle, QT_TRANSLATE_NOOP3("Air", "Call with %1", "the small window of a call that stays over other programs: its title and the name a screen reader says; %1 the person")},
    {Text::CallCameraOff, QT_TRANSLATE_NOOP3("Air", "Turn the camera off", "the small window of a video call: the tooltip of the switch of our camera while it is on")},
    {Text::CallCameraOn, QT_TRANSLATE_NOOP3("Air", "Turn the camera on", "the small window of a video call: the tooltip of the switch of our camera while it is off")},
    {Text::SettingsCallOnTop, QT_TRANSLATE_NOOP3("Air", "Keep the call on top", "Settings, Calls: the switch of the small window of a call that stays over other programs")},
    {Text::SettingsCallOnTopLine, QT_TRANSLATE_NOOP3("Air", "A small window of the call stays over other programs while Khandaq's window is minimised or behind them.", "Settings, Calls: the line under Keep the call on top")},
    {Text::SettingsCallOnTopWayland, QT_TRANSLATE_NOOP3("Air", "Wayland does not let a program keep its window over others.", "Settings, Calls: the line under Keep the call on top where the system is Wayland, which has no window on top; the switch is off")},
};
// clang-format on

const Source& find(Text id)
{
    for (const Source& entry : sources) {
        if (entry.id == id) {
            return entry;
        }
    }
    return sources[0];
}

/** The digit `value` (0 to 9) of the language that writes its zero as `zero`. */
QChar digitOf(QChar zero, int value)
{
    const bool decimalZero =
        zero.category() == QChar::Number_DecimalDigit && zero.digitValue() == 0;
    return QChar(static_cast<ushort>((decimalZero ? zero.unicode() : '0') + value));
}

/**
 * localDigits for a text still to be filled with arg(): the digits of "%1" and "%L1" are the
 * places of what comes later, not numbers of the text, and stay as they are.
 */
QString templateDigits(QString text, const QLocale& locale)
{
    const QChar zero = zeroDigit(locale);
    for (int index = 0; index < text.size(); ++index) {
        const QChar character = text.at(index);
        if (character == QLatin1Char('%')) {
            int next = index + 1;
            if (next < text.size() && text.at(next) == QLatin1Char('L')) {
                ++next;
            }
            while (next < text.size() && text.at(next) >= QLatin1Char('0')
                   && text.at(next) <= QLatin1Char('9')) {
                ++next;
            }
            index = next - 1;
            continue;
        }
        if (character.category() == QChar::Number_DecimalDigit) {
            const QChar wanted = digitOf(zero, character.digitValue());
            if (wanted != character) {
                text[index] = wanted;
            }
        }
    }
    return text;
}
} // namespace

namespace {
/** The translation of a message as the translation file has it. */
QString translated(Text id)
{
    const Message& message = find(id).message;
    return QCoreApplication::translate(context, message.source, message.comment);
}

/** The same with its count, the count in the digits of the words around it. */
QString translated(Text id, int count)
{
    const Message& message = find(id).message;
    // Qt writes %n in 0 to 9; the count is read in the digits of the words around it.
    return templateDigits(
        QCoreApplication::translate(context, message.source, message.comment, count),
        Translator::locale());
}
} // namespace

QString inAppDirection(const QString& words)
{
    // The direction of the app's language, by its "dir" in the set (Air::rightToLeft).
    if (!Air::rightToLeft(Translator::locale().name(), QString())) {
        return words;
    }
    // The first strong letter, past the places of arguments ("%1", "%L2", "%n") and past what
    // stands between an isolate and its PDI (a name put in), as the bidi algorithm reads it.
    int isolated = 0;
    for (int index = 0; index < words.size(); ++index) {
        const QChar character = words.at(index);
        const ushort code = character.unicode();
        if (code >= 0x2066 && code <= 0x2068) {
            ++isolated;
            continue;
        }
        if (code == 0x2069) {
            isolated = std::max(0, isolated - 1);
            continue;
        }
        if (isolated > 0) {
            continue;
        }
        if (character == QLatin1Char('%')) {
            int next = index + 1;
            if (next < words.size() && words.at(next) == QLatin1Char('L')) {
                ++next;
            }
            if (next < words.size()
                && (words.at(next) == QLatin1Char('n') || words.at(next).isDigit())) {
                while (next + 1 < words.size() && words.at(next + 1).isDigit()) {
                    ++next;
                }
                index = next;
                continue;
            }
        }
        switch (character.direction()) {
        case QChar::DirL:
            return QChar(0x200F) + words;
        case QChar::DirR:
        case QChar::DirAL:
            return words;
        default:
            break;
        }
    }
    return words;
}

QString text(Text id)
{
    return inAppDirection(translated(id));
}

QString themeName(AirTokens::Theme theme)
{
    return themeName(theme, Translator::locale());
}

QString themeName(AirTokens::Theme theme, const QLocale& locale)
{
    const int index = static_cast<int>(theme);
    if (index < 0 || index >= AirTokens::themeCount) {
        return QString();
    }
    // The language as the generated table names it (Air::tokenLanguage): pa_PK, Punjabi in
    // Shahmukhi, is "pa"; a locale outside the set, Gurmukhi "pa_IN" among them, is English.
    const QString language = Air::tokenLanguage(locale.name());
    int column = 0;
    for (int at = 0; at < AirTokens::themeNameLanguageCount; ++at) {
        if (language == QLatin1String(AirTokens::themeNameLanguages[at])) {
            column = at;
        }
    }
    return QString::fromUtf8(AirTokens::themeNames[index][column]);
}

QString patternName(AirTokens::Backgrounds::Pattern pattern)
{
    return patternName(pattern, Translator::locale());
}

QString patternName(AirTokens::Backgrounds::Pattern pattern, const QLocale& locale)
{
    const int index = static_cast<int>(pattern);
    if (index < 0 || index >= AirTokens::Backgrounds::patternCount) {
        return QString();
    }
    // As themeName: the language of the locale as the generated table names it.
    const QString language = Air::tokenLanguage(locale.name());
    int column = 0;
    for (int at = 0; at < AirTokens::themeNameLanguageCount; ++at) {
        if (language == QLatin1String(AirTokens::themeNameLanguages[at])) {
            column = at;
        }
    }
    return QString::fromUtf8(AirTokens::Backgrounds::patternNames[index][column]);
}

QString text(Text id, int count)
{
    return inAppDirection(translated(id, count));
}

namespace {
/** Whether the words that go on the wire are the English ones (Air::wireLanguage). */
bool writesEnglish()
{
    const QString language = Translator::locale().name();
    return Air::wireLanguage(language) != language.section(QLatin1Char('_'), 0, 0);
}

/**
 * The English of a message: its source, or the English plural form translations/en.ts gives it
 * (en.ts holds the plural forms alone).
 */
QString english(Text id, int count, bool numerus)
{
    static QTranslator* const forms = [] {
        auto* const loaded = new QTranslator();
        if (!loaded->load(QStringLiteral("en"), QStringLiteral(":translations/"))) {
            qWarning() << "The English plural forms are not in the app";
        }
        return loaded;
    }();
    const Message& message = find(id).message;
    QString words = QString::fromUtf8(message.source);
    if (numerus) {
        const QString form = forms->translate(context, message.source, message.comment, count);
        if (!form.isEmpty()) {
            words = form;
        }
        words.replace(QStringLiteral("%n"), QString::number(count));
    }
    return words;
}
} // namespace

QString wireText(Text id)
{
    // As the translation has it: a mark of direction is for the screen (inAppDirection).
    return writesEnglish() ? english(id, -1, false) : translated(id);
}

QString wireText(Text id, int count)
{
    return writesEnglish() ? english(id, count, true) : translated(id, count);
}

bool isNumerus(Text id)
{
    return find(id).numerus;
}

const char* source(Text id)
{
    return find(id).message.source;
}

QVector<Text> all()
{
    QVector<Text> ids;
    for (const Source& entry : sources) {
        ids.append(entry.id);
    }
    return ids;
}

QChar zeroDigit(const QLocale& locale)
{
    const AirLanguageList::Language* const language = Air::listedLanguage(locale.name());
    return language ? QChar(language->zero) : QLatin1Char('0');
}

QString localDigits(QString text, const QLocale& locale)
{
    const QChar zero = zeroDigit(locale);
    for (int index = 0; index < text.size(); ++index) {
        const QChar character = text.at(index);
        if (character.category() == QChar::Number_DecimalDigit) {
            const QChar wanted = digitOf(zero, character.digitValue());
            if (wanted != character) {
                text[index] = wanted;
            }
        }
    }
    return text;
}

QString appDigits(const QString& text)
{
    return localDigits(text, Translator::locale());
}

QString isolatedValue(const QString& value)
{
    return QGuiApplication::layoutDirection() == Qt::RightToLeft ? Names::isolate(value) : value;
}

QString decibelText(double decibels)
{
    const QString sign = decibels > 0 ? QStringLiteral("+") : QString();
    return isolatedValue(
        sign + appDigits(QString::number(decibels, 'f', QLocale::FloatingPointShortest))
        + QStringLiteral("dB"));
}

QString appNumber(qint64 value)
{
    return appDigits(QString::number(value));
}

QString durationText(qint64 seconds)
{
    return appDigits(Air::clockText(seconds));
}

namespace {
QString autoDeleteName(const Air::AutoDelete::Name& name)
{
    using Air::AutoDelete::Unit;
    const int count = static_cast<int>(name.count);
    switch (name.unit) {
    case Unit::Off:
        break;
    case Unit::Minute:
        return text(Text::AutoDeleteMinutes, count);
    case Unit::Hour:
        return text(Text::AutoDeleteHours, count);
    case Unit::Day:
        return text(Text::AutoDeleteDays, count);
    case Unit::Week:
        return text(Text::AutoDeleteWeeks, count);
    case Unit::Month:
        return text(Text::AutoDeleteMonths, count);
    case Unit::Year:
        // A year is the longest period (section 1): there is only "1 year".
        return text(Text::AutoDeleteYear);
    }
    return text(Text::AutoDeleteOff);
}
} // namespace

QString autoDeletePeriod(qint64 seconds)
{
    return autoDeleteName(Air::AutoDelete::name(seconds));
}

QString autoDeleteRemaining(qint64 expiresMs, qint64 nowMs)
{
    return text(Text::AutoDeleteRemaining)
        .arg(autoDeleteName(Air::AutoDelete::remaining(expiresMs, nowMs)));
}

QString memberListLinePattern(const QString& lineKey)
{
    switch (Air::GroupHiddenList::lineNamed(lineKey)) {
    case Air::GroupHiddenList::Line::Hid:
        return text(Text::GroupHiddenListHid);
    case Air::GroupHiddenList::Line::Showed:
        return text(Text::GroupHiddenListShowed);
    case Air::GroupHiddenList::Line::None:
        break;
    }
    return QString();
}

QString autoDeleteLinePattern(const QString& lineKey)
{
    using Air::AutoDelete::Line;
    switch (Air::AutoDelete::lineNamed(lineKey)) {
    case Line::OurSet:
        return text(Text::AutoDeleteLineOurSet);
    case Line::OurOff:
        return text(Text::AutoDeleteLineOurOff);
    case Line::OurDefault:
        return text(Text::AutoDeleteLineOurDefault);
    case Line::TheirSet:
        return text(Text::AutoDeleteLineTheirSet);
    case Line::TheirOff:
        return text(Text::AutoDeleteLineTheirOff);
    case Line::TheirDefault:
        return text(Text::AutoDeleteLineTheirDefault);
    case Line::OwnSet:
        return text(Text::AutoDeleteLineOwnSet);
    case Line::OwnOff:
        return text(Text::AutoDeleteLineOwnOff);
    case Line::OwnDefault:
        return text(Text::AutoDeleteLineOwnDefault);
    case Line::None:
        break;
    }
    return QString();
}

QString byteSizeText(qint64 bytes, const QLocale& locale)
{
    struct Unit
    {
        double bytes;
        int digits;
        Text format;
    };
    static const Unit units[] = {
        {1.0, 0, Text::SizeBytes},
        {1e3, 0, Text::SizeKilobytes},
        {1e6, 1, Text::SizeMegabytes},
        {1e9, 2, Text::SizeGigabytes},
    };
    const int count = static_cast<int>(sizeof(units) / sizeof(units[0]));
    const auto rounded = [](double value, int digits) {
        const double scale = std::pow(10.0, digits);
        return std::round(value * scale) / scale;
    };

    const double value = static_cast<double>(std::max<qint64>(0, bytes));
    int index = 0;
    while (index + 1 < count && value >= units[index + 1].bytes) {
        ++index;
    }
    double amount = rounded(value / units[index].bytes, units[index].digits);
    if (amount >= 1000.0 && index + 1 < count) {
        ++index;
        amount = rounded(value / units[index].bytes, units[index].digits);
    }

    // In the digits and the decimal mark of the language, as Android writes it: "12,6" in Russian,
    // "١٢٫٦" in Arabic; the digits by the table of zeroDigit, not Qt's.
    const QString number =
        localDigits(locale.toString(amount, 'f', QLocale::FloatingPointShortest), locale);
    return text(units[index].format).arg(number);
}

QString speedText(qint64 bytesPerSecond, const QLocale& locale)
{
    return text(Text::TransferSpeed).arg(byteSizeText(bytesPerSecond, locale));
}

QString largeFileNoticeText(const QString& fileName, qint64 sizeBytes, const QLocale& locale)
{
    return text(Text::FileUpdateNotice)
        .arg(Names::isolate(fileName), byteSizeText(sizeBytes, locale));
}

QString longSendTimeText(qint64 seconds)
{
    if (Air::LargeFiles::etaWords(seconds).kind == Air::LargeFiles::EtaWords::Kind::MoreThanDay) {
        return text(Text::LongSendMoreThanDay);
    }
    return text(Text::LongSendAbout).arg(etaText(seconds));
}

QString etaText(qint64 seconds)
{
    using Kind = Air::LargeFiles::EtaWords::Kind;
    const Air::LargeFiles::EtaWords words = Air::LargeFiles::etaWords(seconds);
    switch (words.kind) {
    case Kind::LessThanMinute:
        return text(Text::FileEtaLessThanMinute);
    case Kind::Minutes:
        return text(Text::FileEtaMinutes, static_cast<int>(words.minutes));
    case Kind::HoursMinutes:
        return text(Text::FileEtaHoursMinutes)
            .arg(text(Text::FileEtaHours, static_cast<int>(words.hours)),
                 text(Text::FileEtaMinutes, static_cast<int>(words.minutes)));
    case Kind::MoreThanDay:
        break;
    }
    return text(Text::FileEtaMoreThanDay);
}

QString rowMarkText(const Air::Entry& entry, bool compact)
{
    if (compact && entry.previewStyle == Air::PreviewStyle::Typing) {
        return text(Text::Typing);
    }
    return reachText(entry.reach);
}

QString reachText(const Air::Reach& reach)
{
    using Kind = Air::Reach::Kind;
    switch (reach.kind) {
    case Kind::Direct:
        return text(Text::ReachLive);
    case Kind::Relay:
        return text(Text::ReachRelay);
    case Kind::Pending:
        return text(Text::ReachPending);
    case Kind::Connecting:
        return text(Text::ReachConnecting);
    case Kind::Group:
        return reach.online > 0 ? text(Text::ReachGroupOnline).arg(appNumber(reach.online))
                                : text(Text::ReachGroupNone);
    case Kind::Local:
    case Kind::Unknown:
        // KHANDAQ (UX-1, 03.12.2026): while our own node is not online, nothing of it is known.
        return QString{};
    case Kind::Away:
        break;
    }

    const Air::AwayWords words = Air::AwayWords::of(reach.secondsAgo);
    switch (words.unit) {
    case Air::AwayWords::Unit::JustNow:
        return text(Text::ReachJustNow);
    case Air::AwayWords::Unit::Minutes:
        return text(Text::ReachMinutes, static_cast<int>(words.amount));
    case Air::AwayWords::Unit::Hours:
        return text(Text::ReachHours, static_cast<int>(words.amount));
    case Air::AwayWords::Unit::Days:
        return text(Text::ReachDays, static_cast<int>(words.amount));
    case Air::AwayWords::Unit::LongAgo:
        break;
    }
    return text(Text::ReachLongAgo);
}

QString openFailureText(Air::OpenFailure::Kind kind)
{
    switch (kind) {
    case Air::OpenFailure::Kind::None:
        return QString();
    case Air::OpenFailure::Kind::WrongPassword:
        return text(Text::SignInWrongPassword);
    case Air::OpenFailure::Kind::Damaged:
        return text(Text::SignInDamaged);
    case Air::OpenFailure::Kind::NoAccess:
        return text(Text::SignInNoAccess);
    case Air::OpenFailure::Kind::InUse:
        return text(Text::SignInInUse);
    case Air::OpenFailure::Kind::BadProxy:
        return text(Text::SignInBadProxy);
    case Air::OpenFailure::Kind::Other:
        break;
    }
    return text(Text::SignInFailed);
}

QString importProblemText(ProfileFile::Contents::Problem problem)
{
    using Problem = ProfileFile::Contents::Problem;
    switch (problem) {
    case Problem::None:
    case Problem::NeedsPassword:
        return QString();
    case Problem::WrongPassword:
        return text(Text::ImportWrongPassword);
    case Problem::NotProfile:
        return text(Text::ImportNotProfile);
    case Problem::Damaged:
        return text(Text::ImportDamaged);
    case Problem::Unreadable:
        break;
    }
    return text(Text::ImportUnreadable);
}

QString restoreRefusalText(const QString& code)
{
    if (code == QLatin1String("not_backup")) {
        return text(Text::ImportNotProfile);
    }
    if (code == QLatin1String("android_v1")) {
        return text(Text::RestoreAndroidV1);
    }
    if (code == QLatin1String("newer")) {
        return text(Text::RestoreNewer);
    }
    return text(Text::RestoreDamaged);
}

QString networkText(Air::NetworkState state)
{
    switch (state) {
    case Air::NetworkState::Direct:
        return text(Text::NetDirect);
    case Air::NetworkState::Relay:
        return text(Text::NetRelay);
    case Air::NetworkState::Connecting:
        return text(Text::NetConnecting);
    case Air::NetworkState::Restricted:
        return text(Text::NetRestricted);
    case Air::NetworkState::Offline:
        break;
    }
    return text(Text::NetOffline);
}

QString networkTitle(Air::NetworkState state)
{
    switch (state) {
    case Air::NetworkState::Direct:
        return text(Text::NetworkTitleDirect);
    case Air::NetworkState::Relay:
        return text(Text::NetworkTitleRelay);
    case Air::NetworkState::Connecting:
        return text(Text::NetworkTitleConnecting);
    case Air::NetworkState::Restricted:
        return text(Text::NetworkTitleRestricted);
    case Air::NetworkState::Offline:
        break;
    }
    return text(Text::NetworkTitleOffline);
}

QString networkMeaning(Air::NetworkState state)
{
    switch (state) {
    case Air::NetworkState::Direct:
        return text(Text::NetworkMeaningDirect);
    case Air::NetworkState::Relay:
        return text(Text::NetworkMeaningRelay);
    case Air::NetworkState::Connecting:
        return text(Text::NetworkMeaningConnecting);
    case Air::NetworkState::Restricted:
        // C5: the one hint of the episode, for as long as it lasts.
        return text(Text::NetworkMeaningRestricted);
    case Air::NetworkState::Offline:
        break;
    }
    return text(Text::NetworkMeaningOffline);
}

QString networkLinkText(Air::NetworkReport::Link link)
{
    switch (link) {
    case Air::NetworkReport::Link::Direct:
        return text(Text::NetworkLinkDirect);
    case Air::NetworkReport::Link::Relay:
        return text(Text::NetworkLinkRelay);
    case Air::NetworkReport::Link::None:
        break;
    }
    return text(Text::NetworkLinkNone);
}

QString presenceText(Air::NetworkState state)
{
    switch (state) {
    case Air::NetworkState::Direct:
    case Air::NetworkState::Relay:
        return text(Text::YouPresenceOnline);
    case Air::NetworkState::Connecting:
    case Air::NetworkState::Restricted:
        // The title of the Network section for connecting, as it is.
        return text(Text::NetworkTitleConnecting);
    case Air::NetworkState::Offline:
        break;
    }
    return text(Text::YouPresenceOffline);
}

QString sectionTitle(Air::SectionKind kind)
{
    switch (kind) {
    case Air::SectionKind::Chats:
        // KHANDAQ (UX-1, 03.12.2026): the word the list of chats has already.
        return text(Text::ChatList);
    case Air::SectionKind::Live:
        return text(Text::SectionLive);
    case Air::SectionKind::Away:
        return text(Text::SectionAway);
    case Air::SectionKind::Saved:
        return text(Text::SectionSaved);
    case Air::SectionKind::Messages:
        return text(Text::SectionMessages);
    case Air::SectionKind::Pinned:
        // No heading: the pinned row stands alone.
        return QString();
    case Air::SectionKind::Requests:
        break;
    }
    return text(Text::FilterRequests);
}

QString deliveryText(Air::Delivery delivery)
{
    switch (delivery) {
    case Air::Delivery::Transit:
        return text(Text::DeliveryTransit);
    case Air::Delivery::Sent:
        return text(Text::DeliverySent);
    case Air::Delivery::Delivered:
        return text(Text::DeliveryDelivered);
    case Air::Delivery::Seen:
        return text(Text::DeliverySeen);
    case Air::Delivery::Failed:
        return text(Text::DeliveryFailed);
    case Air::Delivery::None:
        break;
    }
    return QString{};
}

QString emptyTitle(Air::EmptyState state)
{
    switch (state) {
    case Air::EmptyState::NothingYet:
        return text(Text::EmptyNothingTitle);
    case Air::EmptyState::NoMatch:
        return text(Text::EmptyNoMatchTitle);
    case Air::EmptyState::NoRequests:
        return text(Text::EmptyNoRequestsTitle);
    case Air::EmptyState::NoTransit:
        return text(Text::EmptyNoTransitTitle);
    case Air::EmptyState::NoFavorites:
        return text(Text::EmptyNoFavoritesTitle);
    case Air::EmptyState::None:
        break;
    }
    return QString{};
}

QString emptyBody(Air::EmptyState state)
{
    switch (state) {
    case Air::EmptyState::NothingYet:
        return text(Text::EmptyNothingBody);
    case Air::EmptyState::NoMatch:
        return text(Text::EmptyNoMatchBody);
    case Air::EmptyState::NoRequests:
        return text(Text::EmptyNoRequestsBody);
    case Air::EmptyState::NoTransit:
        return text(Text::EmptyNoTransitBody);
    case Air::EmptyState::NoFavorites:
        return text(Text::EmptyNoFavoritesBody);
    case Air::EmptyState::None:
        break;
    }
    return QString{};
}

QString statusText(Air::EntryStatus status)
{
    switch (status) {
    case Air::EntryStatus::Transit:
        return text(Text::DeliveryTransit);
    case Air::EntryStatus::Sending:
        return text(Text::DeliverySending);
    case Air::EntryStatus::Sent:
        return text(Text::DeliverySent);
    case Air::EntryStatus::Delivered:
        return text(Text::DeliveryDelivered);
    case Air::EntryStatus::Seen:
        return text(Text::DeliverySeen);
    case Air::EntryStatus::Failed:
        return text(Text::DeliveryFailed);
    case Air::EntryStatus::None:
        break;
    }
    return QString{};
}

QString dayMarkText(const QDate& date, const QDate& today, const QLocale& locale)
{
    switch (Air::dayMarkKind(date, today)) {
    case Air::DayMarkKind::Today:
        return text(Text::DayToday);
    case Air::DayMarkKind::Yesterday:
        return text(Text::DayYesterday);
    case Air::DayMarkKind::Date:
        break;
    }
    const bool withYear = date.year() != today.year();
    QString format;
    switch (locale.language()) {
    // KHANDAQ (task 25, batch 0): Japanese writes the year, the month and the day with the same
    // signs as Chinese (docs/APP-LANGUAGES.md, section 2.2).
    case QLocale::Chinese:
    case QLocale::Japanese:
        format = withYear ? QStringLiteral("yyyy年M月d日") : QStringLiteral("M月d日");
        break;
    case QLocale::English:
        format = withYear ? QStringLiteral("MMMM d, yyyy") : QStringLiteral("MMMM d");
        break;
    default:
        format = withYear ? QStringLiteral("d MMMM yyyy") : QStringLiteral("d MMMM");
        break;
    }
    return localDigits(locale.toString(date, format), locale);
}

namespace {

/**
 * A day in short, as Telegram puts it: "Nov 12", or the day first in Russian, the year only when it
 * is not this one, in the digits of the language.
 */
QString shortDayText(const QDate& date, const QDate& today, const QLocale& locale)
{
    const bool withYear = date.year() != today.year();
    QString format;
    switch (locale.language()) {
    case QLocale::Chinese:
    case QLocale::Japanese:
        format = withYear ? QStringLiteral("yyyy年M月d日") : QStringLiteral("M月d日");
        break;
    case QLocale::English:
        format = withYear ? QStringLiteral("MMM d, yyyy") : QStringLiteral("MMM d");
        break;
    default:
        format = withYear ? QStringLiteral("d MMM yyyy") : QStringLiteral("d MMM");
        break;
    }
    return localDigits(locale.toString(date, format), locale);
}

} // namespace

bool clockFormatTwelveHours(const QString& timeFormat)
{
    bool quoted = false;
    for (const QChar sign : timeFormat) {
        if (sign == QLatin1Char('\'')) {
            quoted = !quoted;
        } else if (!quoted && (sign == QLatin1Char('a') || sign == QLatin1Char('A'))) {
            return true;
        }
    }
    return false;
}

bool systemClockTwelveHours()
{
    return clockFormatTwelveHours(QLocale::system().timeFormat(QLocale::ShortFormat));
}

QString clockPattern(const QLocale& locale, bool twelveHours)
{
    // The fields of the language's short format, quoted words kept whole.
    struct Field
    {
        QChar letter;
        QString text;
    };
    QVector<Field> fields;
    const QString format = locale.timeFormat(QLocale::ShortFormat);
    for (int at = 0; at < format.size();) {
        const QChar sign = format.at(at);
        if (sign == QLatin1Char('\'')) {
            const int end = format.indexOf(QLatin1Char('\''), at + 1);
            const int stop = end < 0 ? format.size() : end + 1;
            fields.append({QChar(), format.mid(at, stop - at)});
            at = stop;
            continue;
        }
        if (sign.isLetter()) {
            int stop = at;
            while (stop < format.size() && format.at(stop).toLower() == sign.toLower()) {
                ++stop;
            }
            // The half of the day is written "AP" or "ap" as well as "A" or "a".
            if (sign.toLower() == QLatin1Char('a') && stop < format.size()
                && format.at(stop).toLower() == QLatin1Char('p')) {
                ++stop;
            }
            fields.append({sign.toLower(), format.mid(at, stop - at)});
            at = stop;
            continue;
        }
        fields.append({QChar(), QString(sign)});
        ++at;
    }
    QString pattern;
    bool hasHour = false;
    bool hasMinute = false;
    bool hasHalf = false;
    for (int i = 0; i < fields.size(); ++i) {
        const Field& field = fields.at(i);
        if (field.letter == QLatin1Char('s') || field.letter == QLatin1Char('z')
            || field.letter == QLatin1Char('t')) {
            // The seconds, their tenths and the zone go, with what stands before them.
            while (!pattern.isEmpty() && !pattern.back().isLetter()
                   && pattern.back() != QLatin1Char('\'')) {
                pattern.chop(1);
            }
            continue;
        }
        if (field.letter == QLatin1Char('h')) {
            pattern += twelveHours ? QStringLiteral("h") : QStringLiteral("H");
            hasHour = true;
        } else if (field.letter == QLatin1Char('m')) {
            pattern += QStringLiteral("mm");
            hasMinute = true;
        } else if (field.letter == QLatin1Char('a')) {
            if (twelveHours) {
                pattern += QStringLiteral("AP");
                hasHalf = true;
            } else {
                // The half of the day goes, with the space that kept it apart.
                while (!pattern.isEmpty() && pattern.back().isSpace()) {
                    pattern.chop(1);
                }
                if (i + 1 < fields.size() && fields.at(i + 1).text.trimmed().isEmpty()) {
                    ++i;
                }
            }
        } else {
            pattern += field.text;
        }
    }
    pattern = pattern.trimmed();
    if (!hasHour || !hasMinute) {
        return twelveHours ? QStringLiteral("h:mm AP") : QStringLiteral("H:mm");
    }
    if (twelveHours && !hasHalf) {
        // A language whose own clock has 24 hours: the half of the day where it writes one, before
        // the hour in Chinese, Japanese and Korean ("下午3:32"), after it elsewhere.
        const QLocale::Language language = locale.language();
        const bool before = language == QLocale::Chinese || language == QLocale::Japanese
                            || language == QLocale::Korean;
        pattern = before ? QStringLiteral("AP") + pattern : pattern + QStringLiteral(" AP");
    }
    return pattern;
}

QString messageTimeText(const QTime& time, const QLocale& locale, bool twelveHours)
{
    const QString pattern = clockPattern(locale, twelveHours);
    QString text = locale.toString(time, pattern);
    // The half of the day in the language's own words as they are written: "AP", which makes the
    // hour one of 12, writes them in capitals ("e pasdites" in Albanian, not "E PASDITES").
    if (pattern.contains(QStringLiteral("AP"))) {
        const QString half = time.hour() < 12 ? locale.amText() : locale.pmText();
        text.replace(half.toUpper(), half);
    }
    return localDigits(text, locale);
}

QString messageFooterText(const Air::MessageFooter& footer, const QDateTime& now,
                          const QLocale& locale, bool twelveHours)
{
    const bool read = footer.state == Air::FooterState::Read;
    switch (footer.state) {
    case Air::FooterState::None:
        return QString();
    case Air::FooterState::Sending:
        return text(Text::FooterSending);
    case Air::FooterState::Sent:
        return text(Text::FooterSent);
    case Air::FooterState::Delivered:
    case Air::FooterState::Read:
        break;
    }
    if (footer.atMs < 0) {
        return text(read ? Text::FooterRead : Text::FooterDelivered);
    }
    // KHANDAQ (parity MSG-30): on the clock of now (MESSAGE-MENU.md 3.4), in its zone.
    QDateTime at = QDateTime::fromMSecsSinceEpoch(footer.atMs, Qt::UTC);
    switch (now.timeSpec()) {
    case Qt::OffsetFromUTC:
        at = at.toOffsetFromUtc(now.offsetFromUtc());
        break;
    case Qt::TimeZone:
        at = at.toTimeZone(now.timeZone());
        break;
    case Qt::UTC:
    case Qt::LocalTime:
        at = at.toTimeSpec(now.timeSpec());
        break;
    }
    const QString time = messageTimeText(at.time(), locale, twelveHours);
    switch (Air::dayMarkKind(at.date(), now.date())) {
    case Air::DayMarkKind::Today:
        return text(read ? Text::FooterReadToday : Text::FooterDeliveredToday).arg(time);
    case Air::DayMarkKind::Yesterday:
        return text(read ? Text::FooterReadYesterday : Text::FooterDeliveredYesterday).arg(time);
    case Air::DayMarkKind::Date:
        break;
    }
    const QString day = shortDayText(at.date(), now.date(), locale);
    return text(read ? Text::FooterReadOn : Text::FooterDeliveredOn).arg(day, time);
}

QString attachmentMetaText(qint64 size, qint64 timeMs, const QDateTime& now, const QLocale& locale,
                           bool twelveHours)
{
    const QDateTime at = QDateTime::fromMSecsSinceEpoch(timeMs);
    const QString time = messageTimeText(at.time(), locale, twelveHours);
    return text(Text::AttachmentMeta)
        .arg(byteSizeText(size, locale), shortDayText(at.date(), now.date(), locale), time);
}

QString pinnedTitle(int number, int count)
{
    if (count <= 1) {
        return text(Text::PinnedMessage);
    }
    return text(Text::PinnedMessageOf).arg(appNumber(number), appNumber(count));
}

QString awayText(qint64 seconds)
{
    const Air::AwayWords words = Air::AwayWords::of(seconds);
    switch (words.unit) {
    case Air::AwayWords::Unit::JustNow:
        return text(Text::AwayJustNow);
    case Air::AwayWords::Unit::Minutes:
        return text(Text::AwayMinutes, static_cast<int>(words.amount));
    case Air::AwayWords::Unit::Hours:
        return text(Text::AwayHours, static_cast<int>(words.amount));
    case Air::AwayWords::Unit::Days:
        return text(Text::AwayDays, static_cast<int>(words.amount));
    case Air::AwayWords::Unit::LongAgo:
        break;
    }
    return text(Text::AwayLong);
}

QString presenceText(const Air::Reach& reach, bool isTyping, const QString& groupName)
{
    using Kind = Air::Reach::Kind;
    if (isTyping && reach.isLive()) {
        return text(Text::Typing);
    }
    // A person not linked to us: away, not answered yet, or still connecting.
    if (!groupName.isEmpty()
        && (reach.kind == Kind::Away || reach.kind == Kind::Pending
            || reach.kind == Kind::Connecting)) {
        return text(Text::PresenceInGroup).arg(Names::isolate(groupName));
    }
    switch (reach.kind) {
    case Kind::Direct:
    case Kind::Relay:
        // KHANDAQ (task 19A, 03.12.2026): one word, with no time and no link: how the link goes is
        // the dossier's.
        return text(Text::ReachLive);
    case Kind::Pending:
        return text(Text::PresencePending);
    case Kind::Connecting:
        return text(Text::ReachConnecting);
    case Kind::Away:
        return awayText(reach.secondsAgo);
    case Kind::Group:
    case Kind::Local:
    case Kind::Unknown:
        break;
    }
    return QString{};
}

QString callLinkText(Air::LinkState link)
{
    switch (link) {
    case Air::LinkState::Direct:
        return text(Text::CallLinkDirect);
    case Air::LinkState::Relay:
        return text(Text::CallLinkRelay);
    case Air::LinkState::None:
        break;
    }
    return text(Text::CallLinkNone);
}

QString composeHintText(const Air::ComposeHint& hint)
{
    switch (hint.kind) {
    case Air::ComposeHint::Kind::Saved:
        return text(Text::ComposeHintSaved);
    case Air::ComposeHint::Kind::SelfConnecting:
        return text(Text::ComposeHintSelfConnecting);
    case Air::ComposeHint::Kind::SelfOffline:
        return text(Text::ComposeHintSelfOffline);
    case Air::ComposeHint::Kind::Empty:
        break;
    }
    return QString{};
}

QString composeCounterText(int left)
{
    return left >= 0 ? text(Text::BytesLeft, left) : text(Text::BytesOverParts, -left);
}

QString chatSearchCounterText(int place, int count)
{
    return appDigits(text(Text::ChatSearchCounter).arg(place).arg(count));
}

QString trayHeadText(int count)
{
    return text(Text::TrayHead, count);
}

namespace {
/** How the words of a message say a place (Air::readLocation). */
enum class PlaceAs
{
    /** "Location", as a list says it. */
    Title,
    /** "Location: 55.75580, 37.61730" (locationWords). */
    Caption,
    /** "khandaq-location:55.75580,37.61730", as it came. */
    Wire,
};

QString wordsOf(const QString& raw, PlaceAs placeAs)
{
    const Air::MessageText read = Air::readMessageText(raw);
    if (read.unreadable) {
        return text(Text::MessageUnknownFormat);
    }
    Air::Location place;
    if (placeAs != PlaceAs::Wire && Air::readLocation(read.body, place)) {
        return placeAs == PlaceAs::Title ? text(Text::LocationTitle) : locationWords(place);
    }
    return read.marked ? read.body : raw;
}
} // namespace

QString emojiLine(const QString& words)
{
    return EmojiShown::showsHiddenNote(words) ? text(Text::EmojiHidden) : EmojiShown::drawn(words);
}

QString messageWords(const QString& raw)
{
    return emojiLine(wordsOf(raw, PlaceAs::Title));
}

QString transcriptWords(const QString& raw)
{
    return wordsOf(raw, PlaceAs::Caption);
}

QString forwardLine(const Air::ForwardLine& line)
{
    using Kind = Air::ForwardLine::Kind;
    switch (line.kind) {
    case Kind::None:
        return QString();
    case Kind::You:
        return text(Text::ForwardedFromYou);
    case Kind::Author:
    case Kind::AuthorLabel:
    case Kind::Said:
        break;
    }
    const QString group = line.kind == Kind::Said && !line.group.isEmpty()
                              ? Air::forwardDot() + Names::isolate(line.group)
                              : QString();
    return line.name.isEmpty() ? text(Text::ForwardedNobody) + group
                               : text(Text::ForwardedFrom).arg(Names::isolate(line.name) + group);
}

QString forwardSendText(int chats)
{
    return text(Text::ForwardSendCount).arg(appNumber(chats));
}

QString forwardSendSpoken(int chats)
{
    return text(Text::ForwardSendSpoken).arg(appNumber(chats));
}

QString latestSpoken(int count)
{
    return count > 0 ? text(Text::ReplyTrailLatestNew).arg(appNumber(count)) : text(Text::ReplyTrailLatest);
}

QString forwardToastText(const QVector<Air::ForwardToastLine>& lines)
{
    QStringList said;
    for (const Air::ForwardToastLine& line : lines) {
        switch (line.kind) {
        case Air::ForwardToastLine::Kind::Forwarded:
            said.append(text(Text::ForwardDone).arg(appNumber(line.count)));
            break;
        case Air::ForwardToastLine::Kind::NotSent:
            // One arg() for both: a title with "%2" in it stays a title.
            said.append(text(Text::ForwardNotSent).arg(Names::isolate(line.title), line.refusal));
            break;
        case Air::ForwardToastLine::Kind::Deleted:
            said.append(text(Text::ForwardDeleted));
            break;
        }
    }
    return said.join(QLatin1Char('\n'));
}

QString quotedWords(const QString& raw)
{
    return wordsOf(raw, PlaceAs::Wire);
}

QString quotedFileWords(const QString& fileName)
{
    const QString kind = fileKindWords(fileName);
    if (!kind.isEmpty()) {
        return kind;
    }
    // KHANDAQ (MSG-02, tools/replies `labelsOnTheWire`): an audio file by its kind and a file without a
    // name (none, or only an extension: Names::shownFileName, NAMES.md section 8) as "File", as the
    // phones quote them; such a file had no quote, so no reply was offered to it.
    if (Air::isAudioFileName(fileName)) {
        return text(Text::QuotedAudio);
    }
    return Names::shownFileName(fileName).isEmpty() ? text(Text::FileWithoutName) : fileName;
}

QString wireQuotedFileWords(const QString& fileName)
{
    switch (Air::fileKindOf(fileName)) {
    case Air::FileKind::Voice:
        return wireText(Text::VoiceNote);
    case Air::FileKind::Video:
    // KHANDAQ (task 26): never by a name alone; a circle is told of as a video.
    case Air::FileKind::Circle:
        return wireText(Text::NotifyVideo);
    case Air::FileKind::Photo:
        return wireText(Text::NotifyPhoto);
    case Air::FileKind::File:
        break;
    }
    // KHANDAQ (MSG-02): as quotedFileWords, in words every client reads.
    if (Air::isAudioFileName(fileName)) {
        return wireText(Text::QuotedAudio);
    }
    return Names::shownFileName(fileName).isEmpty() ? wireText(Text::FileWithoutName) : fileName;
}

QString locationWords(const Air::Location& place)
{
    return text(Text::LocationWords).arg(Air::locationCoordinates(place));
}

QString shownWords(const QString& words)
{
    Air::Location place;
    return Air::readLocation(words, place) ? locationWords(place) : emojiLine(words);
}

QString shownQuote(const QString& words)
{
    // The name of a voice note's file is one word, as every client names one: words that only end
    // like it stay as they are.
    const QString name = words.trimmed();
    const bool oneWord =
        std::none_of(name.cbegin(), name.cend(), [](QChar c) { return c.isSpace(); });
    return oneWord && Air::isVoiceNote(name) ? fileKindWords(name) : shownWords(words);
}

QString fileWords(const QString& fileName)
{
    const QString kind = fileKindWords(fileName);
    return kind.isEmpty() ? text(Text::FileMessage).arg(Names::isolate(fileName)) : kind;
}

QString groupRowWords(const QString& words, const QString& authorName, const QString& authorKey)
{
    const QString name = Names::keptName(authorName, authorKey, Names::Role::Member);
    // Joined as the notification and the band of a group join them (Widget::showGroupBand), the
    // name isolated: an RLO in it turned the words after it around (NAMES.md §6.2).
    return name.isEmpty() ? words : Names::isolate(name) + QStringLiteral(": ") + words;
}

QString fileKindWords(const QString& fileName)
{
    switch (Air::fileKindOf(fileName)) {
    case Air::FileKind::Voice:
        return text(Text::VoiceNote);
    case Air::FileKind::Video:
    // KHANDAQ (task 26): a circle is told of as a video (the push kind "video", section 4).
    case Air::FileKind::Circle:
        return text(Text::NotifyVideo);
    case Air::FileKind::Photo:
        return text(Text::NotifyPhoto);
    case Air::FileKind::File:
        break;
    }
    return QString();
}

QString videoMessageText(qint64 durationMs)
{
    return text(Text::VideoMessageLength).arg(appDigits(Air::VideoMessage::lengthText(durationMs)));
}

QString fileRowWords(const QString& fileName, qint64 size, const QByteArray& fileId)
{
    const Air::VideoMessage::Kind kind = Air::VideoMessage::kindOf(fileName, size, fileId);
    return kind.isCircle() ? videoMessageText(kind.durationMs) : fileWords(fileName);
}

QString spokenVideoMessage(qint64 durationMs, const QString& from, bool notPlayed)
{
    const QString length = appDigits(Air::VideoMessage::lengthText(durationMs));
    const QString name = from.trimmed();
    // The name in our words, isolated (docs/NAMES.md §6.2); the parts joined as spokenParts joins them.
    const QString said = name.isEmpty()
                             ? text(Text::VideoMessageLength).arg(length)
                             : text(Text::VideoMessageFrom).arg(length, Names::isolate(name));
    return notPlayed ? said + QStringLiteral(", ") + text(Text::VideoMessageNotPlayed) : said;
}

QString albumHoldsText(int count, int videos)
{
    const int photos = std::max(0, count - videos);
    if (videos <= 0) {
        return text(Text::AlbumPhotos, photos);
    }
    if (photos == 0) {
        return text(Text::AlbumVideos, videos);
    }
    return text(Text::AlbumPhotosVideos)
        .arg(text(Text::AlbumPhotos, photos), text(Text::AlbumVideos, videos));
}

QString albumText(int count, int videos)
{
    return text(Text::AlbumWords).arg(albumHoldsText(count, videos));
}

QString wireAlbumText(int count, int videos)
{
    const int photos = std::max(0, count - videos);
    QString holds;
    if (videos <= 0) {
        holds = wireText(Text::AlbumPhotos, photos);
    } else if (photos == 0) {
        holds = wireText(Text::AlbumVideos, videos);
    } else {
        holds = wireText(Text::AlbumPhotosVideos)
                    .arg(wireText(Text::AlbumPhotos, photos), wireText(Text::AlbumVideos, videos));
    }
    return wireText(Text::AlbumWords).arg(holds);
}

QString albumAlertText(int count, int videos)
{
    // The marks of docs/PUSH_PREVIEWS.md: a camera, a clapper board for an album of videos alone.
    const QString mark =
        videos >= count ? QStringLiteral("\U0001F3AC") : QStringLiteral("\U0001F4F7");
    return mark + QLatin1Char(' ') + albumText(count, videos);
}

QString reactionWords(const QString& emoji, Air::MessageEffect::Anchor anchor,
                      const QString& subject)
{
    if (anchor == Air::MessageEffect::Anchor::File) {
        switch (Air::fileKindOf(subject)) {
        case Air::FileKind::Voice:
            return text(Text::NotifyReactedVoice).arg(emoji);
        case Air::FileKind::Video:
        case Air::FileKind::Circle:
            return text(Text::NotifyReactedVideo).arg(emoji);
        case Air::FileKind::Photo:
            return text(Text::NotifyReactedPhoto).arg(emoji);
        case Air::FileKind::File:
            break;
        }
        return text(Text::NotifyReactedFile).arg(emoji);
    }
    // KHANDAQ (0.2.64): the words the entry shows, a reply without its quote; none for a form this
    // build cannot read. 80 characters as the push previews quote the message (PUSH_PREVIEWS.md).
    constexpr int quotedCharacters = 80;
    // KHANDAQ (28.11.2026): a place has no words to quote, only the words it travels as.
    Air::Location place;
    if (Air::messageLocation(subject, place)) {
        return text(Text::NotifyReactedLocation).arg(emoji);
    }
    const QString words = Air::entryWords(subject).trimmed();
    if (words.isEmpty()) {
        return text(Text::NotifyReactedMessage).arg(emoji);
    }
    const QString quoted = words.left(Air::characterEnds(words, quotedCharacters).last()).trimmed();
    // Both at once: an emoji that reads "%2" does not take the place of the quote. KHANDAQ (UX-1):
    // the quote stands in our words between FSI and PDI, as a name does (docs/NAMES.md §6.2).
    return text(Text::NotifyReactedText).arg(emoji, Names::isolate(quoted));
}

QString replyName(const QString& name)
{
    const QString trimmed = name.trimmed();
    return trimmed.isEmpty() ? text(Text::ReplyUnknownSender) : trimmed;
}

QString quotedName(const Air::QuotedAuthor& author)
{
    using Kind = Air::QuotedAuthor::Kind;
    switch (author.kind) {
    case Kind::Unconfirmed:
        return text(Text::AuthorUnconfirmed);
    case Kind::Us:
        return text(Text::ReplySelfName);
    case Kind::Header:
    case Kind::Person:
        return replyName(author.name);
    case Kind::Unknown:
        break;
    }
    return text(Text::ReplyUnknownSender);
}

QString replyTitle(const QString& name, bool ours)
{
    // "In reply to" + "You" puts "You" in the wrong case in Russian (0.2.59).
    if (ours) {
        return text(Text::ReplyToSelf);
    }
    const QString trimmed = name.trimmed();
    // KHANDAQ (UX-1): the name in our words, isolated (docs/NAMES.md §6.2).
    return trimmed.isEmpty() ? text(Text::ReplyToMessage)
                             : text(Text::SpokenReply).arg(Names::isolate(trimmed));
}

namespace {
/** The parts a screen reader says, the empty ones left out, joined with commas as on iOS. */
QString spokenParts(const QStringList& parts)
{
    QStringList said;
    for (const QString& part : parts) {
        const QString words = part.simplified();
        if (!words.isEmpty()) {
            said.append(words);
        }
    }
    return said.join(QStringLiteral(", "));
}

/**
 * KHANDAQ (UX-1): a name said as one of the parts, isolated as a name in our words is
 * (docs/NAMES.md §6.2); none for a name that is empty, so that spokenParts leaves it out.
 */
QString spokenName(const QString& name)
{
    const QString trimmed = name.trimmed();
    return trimmed.isEmpty() ? QString() : Names::isolate(trimmed);
}
} // namespace

QString spokenRow(const Air::Entry& entry)
{
    // The mark is short for the line it shares with the name; spoken, it says the whole state.
    const bool relayed = entry.reach.kind == Air::Reach::Kind::Relay;
    QStringList parts{spokenName(entry.title),
                      relayed ? text(Text::PresenceRelay) : reachText(entry.reach)};
    // The mark in front of the preview stands only before a message: a draft or a hint has none.
    if (entry.previewStyle == Air::PreviewStyle::Message) {
        parts.append(deliveryText(entry.lastDelivery));
    }
    // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 12): a picture or an album with its caption
    // is heard as what it is, then the words.
    parts.append(entry.previewSpoken.isEmpty() ? entry.preview : entry.previewSpoken);
    if (entry.transitCount > 0) {
        parts.append(text(Text::TransitFlag).arg(appNumber(entry.transitCount)));
    }
    if (entry.unreadCount > 0) {
        parts.append(text(Text::UnreadCount).arg(appNumber(entry.unreadCount)));
    }
    // KHANDAQ (task 19 B, 03.12.2026): after the unread part, how many of each mark
    // (DESIGN-chatlist-badges.md §3); a mention known by no count is said as before.
    if (entry.reactionCount > 0) {
        parts.append(text(Text::NewReactionsCount).arg(appNumber(entry.reactionCount)));
    }
    if (entry.mentionCount > 0) {
        parts.append(text(Text::MentionsCount).arg(appNumber(entry.mentionCount)));
    } else if (entry.mentioned) {
        parts.append(text(Text::Mentioned));
    }
    parts.append(entry.timeText);
    return spokenParts(parts);
}

QString spokenRequest(const Air::Request& request)
{
    if (request.isInvitation()) {
        const QString inviter = spokenName(request.inviterName);
        QString from = text(Text::InviteFrom).arg(inviter);
        if (!request.inviterOnline) {
            from += QLatin1Char(' ') + text(Text::InviteWait).arg(inviter);
        }
        return spokenParts(
            {text(Text::InviteTag), request.timeText, spokenName(request.groupName), from});
    }
    // KHANDAQ (26.11.2026): a member of a group: their name there, and the group.
    if (request.fromGroup()) {
        return spokenParts({text(Text::RequestTag), request.timeText,
                            spokenName(request.memberName),
                            text(Text::GroupContactFrom).arg(spokenName(request.groupName))});
    }
    // The start of the key without the spaces of its groups, as iOS says it.
    QString key = Air::groupedKey(request.publicKey);
    key.remove(QLatin1Char(' '));
    return spokenParts({text(Text::RequestTag), request.timeText, request.message,
                        text(Text::RequestKey).arg(key)});
}

QString spokenMessageHit(const Air::MessageHit& hit)
{
    return spokenParts({spokenName(hit.title), hit.snippet, hit.timeText});
}

QString spokenSection(Air::SectionKind kind, int count)
{
    return spokenParts({sectionTitle(kind), appNumber(count)});
}

QString spokenEntry(const QString& author, const QString& time, const QString& words,
                    Air::EntryStatus status, bool mentionsYou, const QString& quote,
                    const QString& notes)
{
    return spokenParts({spokenName(author), time, quote, words,
                        mentionsYou ? text(Text::MentionsYou) : QString(), notes,
                        statusText(status)});
}

QString spokenQuote(const Air::QuotedAuthor& author, const QString& preview)
{
    // KHANDAQ (names, 01.12.2026): a quote of ours is said as the bar above the field says it, "In
    // reply to yourself". KHANDAQ (02.12.2026, inbox #115): so is one that names nobody, with the
    // words that stand in place of the name.
    using Kind = Air::QuotedAuthor::Kind;
    const bool named = author.kind == Kind::Header || author.kind == Kind::Person;
    const QString name = named ? author.name.trimmed() : QString();
    const bool ours = author.kind == Kind::Us;
    return spokenParts({replyTitle(name, ours),
                        ours || !name.isEmpty() ? QString() : quotedName(author), preview});
}

QString spokenNotes(bool edited, const QString& reactions)
{
    return spokenParts({edited ? text(Text::MessageEdited) : QString(), reactions});
}

// ---- groups (E13 to E15) ----

QString groupRoleText(Air::GroupRole role)
{
    switch (role) {
    case Air::GroupRole::Founder:
        return text(Text::GroupRoleFounder);
    case Air::GroupRole::Moderator:
        return text(Text::GroupRoleModerator);
    case Air::GroupRole::Member:
        return text(Text::GroupRoleMember);
    case Air::GroupRole::Observer:
        return text(Text::GroupRoleObserver);
    }
    return text(Text::GroupRoleMember);
}

QString groupRoleExplanation(Air::GroupRole role, Air::GroupVoice voice)
{
    switch (role) {
    case Air::GroupRole::Founder:
        return text(Text::GroupYouFounder);
    case Air::GroupRole::Moderator:
        return text(Text::GroupYouModerator);
    case Air::GroupRole::Member: {
        // "You write in the group" only where it is so (design/DESIGN.md, "Your role").
        const Air::ComposeRight right = Air::composeRight(role, voice);
        return right == Air::ComposeRight::Write ? text(Text::GroupYouMember)
                                                 : groupReadOnlyText(right);
    }
    case Air::GroupRole::Observer:
        return text(Text::GroupYouObserver);
    }
    return text(Text::GroupYouMember);
}

QString groupHeaderText(const Air::GroupReach& reach)
{
    if (reach.open) {
        if (!reach.connected) {
            return text(Text::GroupHeaderOpenOffline);
        }
        return reach.online > 0 ? text(Text::ReachGroupOnline).arg(appNumber(reach.online))
                                : text(Text::GroupHeaderOpenNone);
    }
    const QString members = text(Text::GroupMembersCount, reach.total);
    if (!reach.connected) {
        return text(Text::GroupHeaderOffline).arg(members);
    }
    if (reach.online == 0) {
        return text(Text::GroupHeaderNone).arg(members);
    }
    return text(Text::GroupHeader).arg(members, appNumber(reach.online));
}

QString groupHintText(const Air::GroupHint& hint, bool forQueue)
{
    if (forQueue
        && (hint.kind == Air::GroupHint::Kind::Offline
            || hint.kind == Air::GroupHint::Kind::Nobody)) {
        return text(Text::FileWaitsMembers);
    }
    return groupHintText(hint);
}

QString groupHintText(const Air::GroupHint& hint)
{
    switch (hint.kind) {
    case Air::GroupHint::Kind::Offline:
        return text(Text::GroupHintOffline);
    case Air::GroupHint::Kind::SelfConnecting:
        // KHANDAQ (UX-1, 03.12.2026): it waits in transit, as in a person's chat.
        return text(Text::ComposeHintSelfConnecting);
    case Air::GroupHint::Kind::SelfOffline:
        return text(Text::ComposeHintSelfOffline);
    case Air::GroupHint::Kind::Alone:
        return text(Text::GroupHintAlone);
    case Air::GroupHint::Kind::Nobody:
        return text(Text::GroupHintNobody);
    // KHANDAQ (task 19A, 03.12.2026): someone gets it now: nothing to say under the field. Who
    // gets it is the note over the members in the dossier (groupMembersNote).
    case Air::GroupHint::Kind::OneOther:
    case Air::GroupHint::Kind::All:
    case Air::GroupHint::Kind::Some:
    case Air::GroupHint::Kind::Open:
        break;
    }
    return QString();
}

QString groupJoinWaitsText(const QString& inviterName)
{
    return inviterName.isEmpty() ? text(Text::GroupAskMember)
                                 : text(Text::GroupAskInviter).arg(Names::isolate(inviterName));
}

QString groupMembersTitle(const Air::GroupReach& reach, int rows, bool writes)
{
    if (reach.open) {
        return text(Text::GroupMembersSeen).arg(appNumber(rows));
    }
    return text(writes ? Text::GroupWhoGetsNow : Text::GroupMembers);
}

QString groupMembersNote(const Air::GroupReach& reach)
{
    if (!reach.connected || reach.recipients() == 0 || (reach.open && reach.online == 0)) {
        return groupHintText(Air::GroupHint::make(reach));
    }
    return reach.open ? text(Text::GroupWhoGetsNowOpenNote).arg(appNumber(reach.online))
                      : text(Text::GroupWhoGetsNowNote)
                            .arg(appNumber(reach.online), appNumber(reach.recipients()));
}

QString groupReadOnlyText(Air::ComposeRight right)
{
    switch (right) {
    case Air::ComposeRight::Write:
        return QString();
    case Air::ComposeRight::Observer:
        return text(Text::GroupReadOnlyObserver);
    case Air::ComposeRight::ModeratorsOnly:
        return text(Text::GroupReadOnlyModerators);
    case Air::ComposeRight::FounderOnly:
        return text(Text::GroupReadOnlyFounder);
    }
    return QString();
}

QString groupAskText(Air::ComposeRight right)
{
    switch (right) {
    case Air::ComposeRight::Write:
        return QString();
    case Air::ComposeRight::Observer:
    case Air::ComposeRight::ModeratorsOnly:
        return text(Text::GroupAskModerator);
    case Air::ComposeRight::FounderOnly:
        return text(Text::GroupAskFounder);
    }
    return QString();
}

QString groupAskUnavailableText(Air::ComposeRight right, bool nobodyToAsk)
{
    if (right == Air::ComposeRight::Write) {
        return QString();
    }
    if (right == Air::ComposeRight::Observer) {
        return text(Text::GroupObserverNoPrivate);
    }
    return nobodyToAsk ? text(Text::GroupAskNobody) : QString();
}

QString groupAuthorText(const QString& name, const QString& role)
{
    return text(Text::GroupAuthorRole).arg(Names::isolate(name), role);
}

QString groupCounterText(int left)
{
    return left >= 0 ? text(Text::BytesLeft, left) : text(Text::GroupBytesOver, -left);
}

QString groupMemberStatusText(const Air::GroupMember& member, bool presenceKnown)
{
    if (!presenceKnown) {
        return groupRoleText(member.role);
    }
    return text(Text::GroupMemberStatus)
        .arg(groupRoleText(member.role),
             member.online ? text(Text::ReachLive) : text(Text::GroupMemberOffline));
}

QString memberActionText(Air::MemberAction action)
{
    switch (action) {
    case Air::MemberAction::MakeModerator:
        return text(Text::GroupMakeModerator);
    case Air::MemberAction::MakeMember:
        return text(Text::GroupMakeMember);
    case Air::MemberAction::MakeObserver:
        return text(Text::GroupMakeObserver);
    case Air::MemberAction::Remove:
        return text(Text::GroupRemove);
    }
    return QString();
}

QString memberItemText(Air::MemberItem item)
{
    switch (item) {
    case Air::MemberItem::Write:
        return text(Text::GroupWritePrivately);
    case Air::MemberItem::Open:
        return text(Text::GroupContactOpen);
    case Air::MemberItem::Add:
        return text(Text::GroupContactAdd);
    case Air::MemberItem::CopyId:
        return text(Text::YouCopyId);
    case Air::MemberItem::Mute:
        return text(Text::GroupMemberMute);
    case Air::MemberItem::Unmute:
        return text(Text::GroupMemberUnmute);
    case Air::MemberItem::Hide:
        return text(Text::GroupMemberHide);
    case Air::MemberItem::Show:
        return text(Text::GroupMemberShow);
    case Air::MemberItem::Details:
        return text(Text::GroupMemberDetails);
    case Air::MemberItem::BotInfo:
        return text(Text::GroupMemberBotInfo);
    case Air::MemberItem::MakeModerator:
        return memberActionText(Air::MemberAction::MakeModerator);
    case Air::MemberItem::MakeMember:
        return memberActionText(Air::MemberAction::MakeMember);
    case Air::MemberItem::MakeObserver:
        return memberActionText(Air::MemberAction::MakeObserver);
    case Air::MemberItem::Remove:
        return memberActionText(Air::MemberAction::Remove);
    }
    return QString();
}

QString groupMemberPageStatusText(const Air::GroupMember& member, bool presenceKnown, bool muted)
{
    const QString status = groupMemberStatusText(member, presenceKnown);
    return muted ? text(Text::GroupMemberStatus).arg(status, text(Text::GroupMemberMutedWord)) : status;
}

QString memberActionTitle(Air::MemberAction action, const QString& name)
{
    switch (action) {
    case Air::MemberAction::MakeModerator:
        return text(Text::GroupMakeModeratorTitle).arg(Names::isolate(name));
    case Air::MemberAction::MakeMember:
        return text(Text::GroupMakeMemberTitle).arg(Names::isolate(name));
    case Air::MemberAction::MakeObserver:
        return text(Text::GroupMakeObserverTitle).arg(Names::isolate(name));
    case Air::MemberAction::Remove:
        return text(Text::GroupRemoveTitle).arg(Names::isolate(name));
    }
    return QString();
}

QString memberActionMessage(Air::MemberAction action)
{
    switch (action) {
    case Air::MemberAction::MakeModerator:
        return text(Text::GroupMakeModeratorMessage);
    case Air::MemberAction::MakeMember:
        return text(Text::GroupMakeMemberMessage);
    case Air::MemberAction::MakeObserver:
        return text(Text::GroupMakeObserverMessage);
    case Air::MemberAction::Remove:
        return text(Text::GroupRemoveMessage);
    }
    return QString();
}

QString memberActionDone(Air::MemberAction action, const QString& name)
{
    switch (action) {
    case Air::MemberAction::MakeModerator:
        return text(Text::GroupNowModerator).arg(Names::isolate(name));
    case Air::MemberAction::MakeMember:
        return text(Text::GroupNowMember).arg(Names::isolate(name));
    case Air::MemberAction::MakeObserver:
        return text(Text::GroupNowObserver).arg(Names::isolate(name));
    case Air::MemberAction::Remove:
        return text(Text::GroupRemoved).arg(Names::isolate(name));
    }
    return QString();
}

QString groupPrivacyText(Air::GroupPrivacy privacy)
{
    return text(privacy == Air::GroupPrivacy::InviteOnly ? Text::PrivacyInviteOnly : Text::PrivacyOpen);
}

QString groupPrivacyNote(Air::GroupPrivacy privacy)
{
    return text(privacy == Air::GroupPrivacy::InviteOnly ? Text::PrivacyInviteOnlyNote
                                                         : Text::PrivacyOpenNote);
}

// ---- files, voice notes and calls (E8, E9) ----

QString fileActionText(Air::FileAction action)
{
    switch (action) {
    case Air::FileAction::Accept:
        return text(Text::FileAccept);
    case Air::FileAction::Decline:
        return text(Text::FileDecline);
    case Air::FileAction::Pause:
        return text(Text::FilePause);
    case Air::FileAction::Resume:
        return text(Text::FileResume);
    case Air::FileAction::Cancel:
        return text(Text::FileCancel);
    case Air::FileAction::SendAgain:
        return text(Text::FileSendAgain);
    case Air::FileAction::Open:
        return text(Text::FileOpen);
    case Air::FileAction::ShowInFolder:
        return text(Text::FileShowInFolder);
    case Air::FileAction::Show:
        return text(Text::FileShow);
    case Air::FileAction::DownloadAgain:
        return text(Text::FileDownloadAgain);
    }
    return QString();
}

QString fileNoteText(const Air::FileEntryState& state, const QString& person, const QLocale& locale)
{
    switch (state.note) {
    case Air::FileNote::None:
        return QString();
    case Air::FileNote::Left:
        // KHANDAQ (task 14, desktop part 2, section 6): with a time left, what moved, the speed and
        // the time; before it, what is left.
        if (state.etaSeconds >= 0) {
            return text(Text::FileProgress)
                .arg(byteSizeText(state.bytesDone, locale), byteSizeText(state.bytesTotal, locale),
                     byteSizeText(std::llround(state.bytesPerSecond), locale),
                     etaText(state.etaSeconds));
        }
        return text(Text::FileLeft).arg(byteSizeText(state.bytesLeft, locale));
    case Air::FileNote::Paused:
        return text(Text::FilePaused);
    case Air::FileNote::PausedThere:
        return text(Text::FilePausedThere);
    case Air::FileNote::WaitsAccept:
        // KHANDAQ (0.2.99): a person always has a name or the label of their key (docs/NAMES.md 5.2);
        // where none was given, no line is shown rather than one that names nobody.
        return person.isEmpty() ? QString()
                                : text(Text::FileWaitsAccept).arg(Names::isolate(person));
    case Air::FileNote::WaitsMembers:
        return text(Text::FileWaitsMembers);
    case Air::FileNote::WaitsOwnNode:
        // KHANDAQ (UX-1, 03.12.2026): in the words of the line under the field of a person's chat
        // (ComposeHint::Kind::SelfOffline, SelfConnecting).
        return text(state.network == Air::NetworkState::Offline ? Text::ComposeHintSelfOffline
                                                                : Text::ComposeHintSelfConnecting);
    case Air::FileNote::DownloadStopped:
        return text(Text::FileDownloadStopped);
    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): `person` is its sender here.
    case Air::FileNote::StoppedByYou:
        return text(Text::FileStoppedByYou);
    case Air::FileNote::StoppedSenderOffline:
        return text(Text::FileStoppedSenderOffline).arg(Names::isolate(person));
    case Air::FileNote::StoppedSilence:
        return text(Text::FileStoppedSilence).arg(Names::isolate(person));
    case Air::FileNote::StoppedAppClosed:
        return text(Text::FileStoppedAppClosed);
    case Air::FileNote::CancelledThere:
        return text(Text::FileCancelledThere);
    case Air::FileNote::NotSent:
        return text(Text::FileNotSent);
    case Air::FileNote::WaitsConnection:
        return text(Text::FileWaitsConnection);
    }
    return QString();
}

QString callEntryText(const Air::CallEntry& entry)
{
    switch (entry.outcome) {
    case Air::CallOutcome::Answered:
        return text(Text::CallEntry).arg(durationText(entry.seconds));
    case Air::CallOutcome::CutOff:
        return text(Text::CallEntryCutOff).arg(durationText(entry.seconds));
    case Air::CallOutcome::Missed:
        return text(Text::CallMissed);
    case Air::CallOutcome::NoAnswer:
        return text(Text::CallNoAnswer);
    case Air::CallOutcome::Outgoing:
        return text(Text::CallOutgoing);
    case Air::CallOutcome::Incoming:
        return text(Text::CallIncoming);
    }
    return QString();
}

QString groupFileLimitText(const QLocale& locale)
{
    return text(Text::GroupFileLimit).arg(byteSizeText(Air::groupFileLimitShownBytes, locale));
}

QString fileTooLargeText(const QString& fileName, qint64 bytes, qint64 limitBytes,
                         const QLocale& locale)
{
    // One arg() of three: a name with "%2" in it stays a name.
    return text(Text::FileTooLarge)
        .arg(Names::isolate(fileName), byteSizeText(bytes, locale), byteSizeText(limitBytes, locale));
}

QString fileNoSpaceText(const QString& fileName, qint64 neededBytes, qint64 freeBytes,
                        const QLocale& locale)
{
    return text(Text::FileNoSpace)
        .arg(Names::isolate(fileName), byteSizeText(neededBytes, locale),
             byteSizeText(qMax(qint64{0}, freeBytes), locale));
}

QString fileTheirLimitText(const QLocale& locale)
{
    return text(Text::FileTheirLimit)
        .arg(byteSizeText(Air::shownLimitBytes(KHANDAQ_V1_FILE_TRANSFER_BYTES), locale));
}

QString fileIncomingOverLimitText(qint64 bytes, const QLocale& locale)
{
    return text(Text::FileIncomingOverLimit)
        .arg(byteSizeText(bytes, locale), byteSizeText(Air::fileLimitShownBytes, locale));
}

QString soundSetName(const QString& id)
{
    const QString set = Air::Sounds::knownSet(id);
    if (set == QLatin1String("clicks")) {
        return text(Text::SoundSetClicks);
    }
    if (set == QLatin1String("wood")) {
        return text(Text::SoundSetWood);
    }
    if (set == QLatin1String("paper")) {
        return text(Text::SoundSetPaper);
    }
    if (set == QLatin1String("bubbles")) {
        return text(Text::SoundSetBubbles);
    }
    return text(Text::SoundSetDrops);
}

} // namespace AirStrings
