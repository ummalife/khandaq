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

#include "airsource.h"

#include "src/model/names/namerules.h"
#include "src/core/core.h"
#include "src/core/groupid.h"
#include "src/core/networkdiagnostics.h"
#include "src/core/restrictednetworkmode.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airabsence.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airchatlistline.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airgroupcontact.h"
#include "src/model/chatbadgebook.h"
#include "src/model/chatlogitem.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/ichatlog.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airchatlistmedia.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airstrings.h"

#include <QLocale>
#include <QTimer>

#include <algorithm>

using AirStrings::Text;

namespace {

/** ChatHistory preloads this many messages per conversation; reading further would hit the DB. */
constexpr size_t loadedWindow = 100;
constexpr int searchLimit = 50;
/** Our own link counts as settling for a minute after it comes up (as on iOS). */
constexpr qint64 settlingMs = 60 * 1000;
/** Asking the system about interfaces is not free; the answer is kept this long. */
constexpr qint64 reachabilityMs = 5 * 1000;

QString flat(QString text)
{
    text.replace(QLatin1Char('\n'), QLatin1Char(' '));
    text.replace(QLatin1Char('\r'), QLatin1Char(' '));
    return text.simplified();
}

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 3): the line of a text in its row, its words
 * as drawn on one line without what is no word at its ends (Air::ChatListLine). A text with no
 * words says what it is a part of: the caption of an album between two people what the album
 * holds, as its items do; any other is "Message". Its line was empty, with its time and its unread
 * count beside it.
 */
QString textLine(const Message& message, bool group)
{
    const QString words = Air::ChatListLine::words(AirStrings::messageWords(message.content));
    if (!words.isEmpty()) {
        return words;
    }
    Air::Album::Tag album;
    if (!group && Air::Album::readTag(message.wireId, Air::Album::Where::Text, &album)) {
        return AirStrings::albumText(album.count, album.videos);
    }
    return AirStrings::text(Text::PreviewNoWords);
}

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the row shows the line of the last
 * message: its words, the glyph of a picture, a voice message or an album and what is heard.
 */
void showLine(Air::Entry& entry, const AirSource::RowLine& line)
{
    entry.preview = line.preview;
    entry.previewStyle = Air::PreviewStyle::Message;
    entry.previewGlyph = line.glyph;
    entry.glyphAt = line.glyphAt;
    entry.previewSpoken = line.spoken;
}

/** KHANDAQ (inbox #256): a draft or typing in the line has no glyph, and is heard as it reads. */
void dropGlyph(Air::Entry& entry)
{
    entry.previewGlyph.clear();
    entry.glyphAt = 0;
    entry.previewSpoken.clear();
}

Air::Delivery fileDelivery(ToxFile::FileStatus status)
{
    switch (status) {
    case ToxFile::FINISHED:
        return Air::Delivery::Delivered;
    case ToxFile::CANCELED:
    case ToxFile::BROKEN:
        return Air::Delivery::None;
    case ToxFile::INITIALIZING:
    case ToxFile::PAUSED:
    case ToxFile::TRANSMITTING:
        return Air::Delivery::Sent;
    }
    return Air::Delivery::None;
}

} // namespace

AirSource::AirSource(Core& core_, Profile& profile_, Settings& settings_, FriendList& friendList_,
                     GroupList& groupList_, QObject* parent)
    : QObject(parent)
    , core{core_}
    , profile{profile_}
    , settings{settings_}
    , friendList{friendList_}
    , groupList{groupList_}
{
    connect(&core, &Core::friendLinkChanged, this, &AirSource::onFriendLink);
    connect(&core, &Core::friendLastSeenChanged, this, &AirSource::onFriendLastSeen);
    connect(&core, &Core::selfLinkChanged, this, &AirSource::onSelfLink);
    connect(&core, &Core::relaysChanged, this, &AirSource::onRelays);
    connect(&core, &Core::restrictedChanged, this, &AirSource::onRestricted);
    // Toxcore says nothing when the computer loses or gets back its network while the node is not
    // linked; the line would keep the old words until the node linked.
    auto* const reachabilityTimer = new QTimer(this);
    reachabilityTimer->setInterval(static_cast<int>(reachabilityMs));
    connect(reachabilityTimer, &QTimer::timeout, this, &AirSource::watchReachability);
    reachabilityTimer->start();
    // The avatar is saved right after these signals; read it back once that has happened.
    const auto later = [this](const ToxPk& publicKey) {
        const ToxPk key = publicKey;
        QTimer::singleShot(0, this, [this, key] { reloadAvatar(key); });
    };
    connect(&profile, &Profile::friendAvatarChanged, this, later);
    connect(&profile, &Profile::friendAvatarRemoved, this, later);
    connect(&profile, &Profile::selfAvatarChanged, this,
            [this] { QTimer::singleShot(0, this, [this] { reloadSelfAvatar(); }); });
    reachabilityAge.invalidate();
}

QString AirSource::friendEntryId(const ToxPk& publicKey)
{
    return QStringLiteral("f:") + publicKey.toString();
}

QString AirSource::groupEntryId(const GroupId& groupId)
{
    return QStringLiteral("c:") + groupId.toString();
}

QString AirSource::savedEntryId()
{
    return QStringLiteral("saved");
}

QString AirSource::rowWords(const ChatLogItem& item, bool named, const QString& words)
{
    if (!named) {
        return words;
    }
    const QString name = item.isAuthorUnconfirmed()
                             ? AirStrings::text(AirStrings::Text::AuthorUnconfirmed)
                             : item.getDisplayName();
    return AirStrings::groupRowWords(words, name, item.getSender().toString());
}

AirSource::RowLine AirSource::rowLine(const IChatLog& log, size_t first, size_t index, bool named,
                                      bool personChat, bool group)
{
    RowLine line;
    const ChatLogItem& item = log.at(ChatLogIdx(index));
    // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): a photo, a video, a voice message and
    // an album open with the glyph of their kind, and the caption the conversation shows with a
    // picture or an album as one message says its words, whichever of the two is the last.
    AirChatListMedia::Line media;
    const ChatLogIdx oldest(first);
    if (AirChatListMedia::lineOf(log, oldest, ChatLogIdx(index), personChat, group, &media)) {
        const QString words = media.text();
        line.preview = rowWords(item, named, words);
        line.glyph = media.glyph;
        line.glyphAt = line.preview.size() - words.size();
        const QString spoken = media.spoken();
        line.spoken = spoken == words ? QString() : rowWords(item, named, spoken);
        line.caption = media.caption;
        return line;
    }
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        line.preview = rowWords(item, named, textLine(item.getContentAsMessage().message, group));
        break;
    case ChatLogItem::ContentType::fileTransfer: {
        const ChatLogFile& file = item.getContentAsFile();
        // KHANDAQ (30.11.2026): an item of an album reads as the album, "Album: 5 photos"
        // (DESIGN-media-albums.md 5.5); its caption, when it came last, as its words.
        // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle reads "Video
        // message, 0:12" (AirStrings::fileRowWords).
        Air::Album::Tag album;
        const QString words =
            Air::Album::readTag(file.file.resumeFileId, Air::Album::Where::File, &album)
                ? AirStrings::albumText(album.count, album.videos)
                : AirStrings::fileRowWords(flat(file.file.fileName),
                                           static_cast<qint64>(file.file.progress.getFileSize()),
                                           file.file.resumeFileId);
        line.preview = rowWords(item, named, words);
        break;
    }
    case ChatLogItem::ContentType::systemMessage:
        break;
    }
    return line;
}

void AirSource::watchNotes(const IChatLog& notesLog)
{
    notes = &notesLog;
    connect(&notesLog, &IChatLog::itemUpdated, this, &AirSource::changed);
    emit changed();
}

Air::Reach AirSource::reachOf(const Friend& frnd) const
{
    return Air::Reach::friendReach(friendLinks.value(frnd.getId(), Air::toxConnectionNone),
                                   lastSeen.value(frnd.getId(), 0), QDateTime::currentSecsSinceEpoch(),
                                   selfLinkSettling(), askedSeconds(frnd.getPublicKey()));
}

qint64 AirSource::askedSeconds(const ToxPk& publicKey) const
{
    const QDateTime asked = local ? local->askedAt(publicKey) : QDateTime();
    return asked.isValid() ? asked.toSecsSinceEpoch() : 0;
}

void AirSource::watchFriend(Friend& frnd, std::shared_ptr<IChatLog> chatLog)
{
    const QString id = friendEntryId(frnd.getPublicKey());
    Watched entry;
    entry.chat = &frnd;
    entry.log = std::move(chatLog);
    entry.friendNumber = frnd.getId();
    connect(&frnd, &Chat::displayedNameChanged, this, &AirSource::changed);
    connect(&frnd, &Friend::statusChanged, this, &AirSource::changed);
    connect(&frnd, &QObject::destroyed, this, [this, id] { forget(id); });
    if (entry.log) {
        connect(entry.log.get(), &IChatLog::itemUpdated, this, &AirSource::changed);
        // KHANDAQ (task 19C, CNT-12): Clear history in the dossier empties the row's words too.
        connect(entry.log.get(), &IChatLog::cleared, this, &AirSource::changed);
        // KHANDAQ (GRP-09): the row shows the newest message the log shows.
        connect(entry.log.get(), &IChatLog::shownChanged, this, &AirSource::changed);
    }
    watched.insert(id, entry);
    restoreUnread(id);
    reloadAvatar(frnd.getPublicKey());
    emit changed();
}

void AirSource::watchGroup(Group& group, std::shared_ptr<IChatLog> chatLog)
{
    const QString id = groupEntryId(group.getPersistentId());
    Watched entry;
    entry.chat = &group;
    entry.log = std::move(chatLog);
    entry.group = true;
    connect(&group, &Chat::displayedNameChanged, this, &AirSource::changed);
    connect(&group, &Group::numPeersChanged, this, &AirSource::changed);
    connect(&group, &Group::titleChanged, this, &AirSource::changed);
    // KHANDAQ (CNT-11, inbox #141): a name that comes for a member names a request they sent.
    const QString groupKey = group.getPersistentId().toString();
    connect(&group, &Group::shownNamesChanged, this, [this, groupKey] {
        if (!local) {
            return;
        }
        for (const Air::LocalStore::WaitingRequest& waiting : local->requests()) {
            if (waiting.fromGroup() && waiting.groupKey == groupKey) {
                emit changed();
                return;
            }
        }
    });
    connect(&group, &QObject::destroyed, this, [this, id] { forget(id); });
    if (entry.log) {
        connect(entry.log.get(), &IChatLog::itemUpdated, this, &AirSource::changed);
        connect(entry.log.get(), &IChatLog::cleared, this, &AirSource::changed);
        // KHANDAQ (GRP-09): the row shows the newest message the log shows.
        connect(entry.log.get(), &IChatLog::shownChanged, this, &AirSource::changed);
    }
    watched.insert(id, entry);
    restoreUnread(id);
    emit changed();
}

void AirSource::forget(const QString& entryId)
{
    const auto it = watched.find(entryId);
    if (it == watched.end()) {
        return;
    }
    if (it->log) {
        disconnect(it->log.get(), nullptr, this, nullptr);
    }
    if (!it->group) {
        // Friend numbers are reused by toxcore, so nothing about this one may stick to the next.
        friendLinks.remove(it->friendNumber);
        lastSeen.remove(it->friendNumber);
        const QString key = entryId.mid(2);
        typing.remove(key);
        if (avatars.remove(key) > 0) {
            emit avatarChanged(key);
        }
    }
    unread.remove(entryId);
    unreadSince.remove(entryId);
    drafts.remove(entryId);
    watched.erase(it);
    emit changed();
}

QVector<Air::Entry> AirSource::entries()
{
    const qint64 nowSeconds = QDateTime::currentSecsSinceEpoch();
    const bool settling = selfLinkSettling();
    // KHANDAQ (UX-1, 03.12.2026): while our own node is not online, the rows say nobody's presence
    // (Air::Reach::whileOwnNode), as the header does (head-and-field, "Our own node is off or
    // connecting").
    const bool nodeOnline = Air::nodeOnline(networkState());
    const QStringList favoriteList = settings.getFavoriteChats();
    // A loop rather than the range constructor, which Qt 5.12 lacks.
    QSet<QString> favorites;
    favorites.reserve(favoriteList.size());
    for (const QString& chatId : favoriteList) {
        favorites.insert(chatId);
    }

    QVector<Air::Entry> result;
    for (Friend* frnd : friendList.getAllFriends()) {
        const auto it = watched.constFind(friendEntryId(frnd->getPublicKey()));
        const IChatLog* log = it != watched.constEnd() ? it->log.get() : nullptr;
        result.append(friendEntry(*frnd, log, nowSeconds, settling, nodeOnline, favorites));
    }
    for (Group* group : groupList.getAllGroups()) {
        const auto it = watched.constFind(groupEntryId(group->getPersistentId()));
        const IChatLog* log = it != watched.constEnd() ? it->log.get() : nullptr;
        Air::Entry entry = groupEntry(*group, log, favorites);
        entry.reach = entry.reach.whileOwnNode(nodeOnline);
        result.append(entry);
    }
    result.append(savedEntry(favorites));
    // KHANDAQ (wave 1, 30.11.2026): Saved Messages and the chats the person pinned stand first.
    Air::applyPins(&result, settings.getPinnedChats(), settings.getSavedUnpinned());
    return result;
}

QVector<Air::Entry> AirSource::groupsInListOrder(const QVector<GroupId>& groups)
{
    QVector<Air::Entry> rows;
    for (const GroupId& groupId : groups) {
        Group* const group = groupList.findGroup(groupId);
        if (!group) {
            continue;
        }
        const auto it = watched.constFind(groupEntryId(groupId));
        // The stars change no place in the list.
        rows.append(groupEntry(*group, it != watched.constEnd() ? it->log.get() : nullptr, {}));
    }
    // KHANDAQ (wave 1, 30.11.2026): the pins do, as the list stands them.
    Air::applyPins(&rows, settings.getPinnedChats(), true);
    QVector<Air::Entry> ordered;
    const Air::Snapshot list = Air::build(rows, {}, {}, Air::Filter::All, QString());
    for (const Air::Section& section : list.sections) {
        for (const Air::Item& item : section.items) {
            if (item.type == Air::Item::Type::Entry) {
                ordered.append(item.entry);
            }
        }
    }
    return ordered;
}

Air::Entry AirSource::friendEntry(Friend& frnd, const IChatLog* log, qint64 nowSeconds,
                                  bool settling, bool nodeOnline, const QSet<QString>& favorites)
{
    const ToxPk& publicKey = frnd.getPublicKey();
    const QString key = publicKey.toString();

    Air::Entry entry;
    entry.id = friendEntryId(publicKey);
    // KHANDAQ (task 25, batch 0): the mark of a key at the end of a name written right to left
    // stays as it is written (Names::shownKeyMark).
    entry.title = Names::shownKeyMark(frnd.getDisplayedName().trimmed());
    if (entry.title.isEmpty()) {
        entry.title = key;
    }
    entry.tone = Air::toneIndex(key);
    entry.reach = Air::Reach::friendReach(friendLinks.value(frnd.getId(), Air::toxConnectionNone),
                                          lastSeen.value(frnd.getId(), 0), nowSeconds, settling,
                                          askedSeconds(publicKey))
                      .whileOwnNode(nodeOnline);
    entry.isFavorite = favorites.contains(entry.id);
    entry.photoKey = avatars.contains(key) ? key : QString();

    const Conversation conversation = log ? read(*log, false, true) : Conversation{};
    qint64 activity = conversation.lastTime.isValid() ? conversation.lastTime.toMSecsSinceEpoch() : 0;
    const QDateTime chatted = settings.getFriendActivity(publicKey);
    if (chatted.isValid()) {
        activity = std::max(activity, chatted.toMSecsSinceEpoch());
    }
    entry.activity = std::max<qint64>(0, activity);
    // Undelivered messages wait in transit only while the person is away; while they are online
    // the same messages are leaving or sent, as the conversation shows them.
    entry.transitCount = entry.reach.messagesInTransit(conversation.undelivered);

    const bool pending = entry.reach.kind == Air::Reach::Kind::Pending;
    if (!conversation.hasItem) {
        // Nothing said yet: a contact row, or a conversation whose history is not kept.
        entry.kind = entry.activity > 0 ? Air::EntryKind::Direct : Air::EntryKind::Contact;
        entry.preview = AirStrings::text(pending ? Text::HintRequestSent : Text::HintNoMessages);
        entry.previewStyle = Air::PreviewStyle::Hint;
        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 8): no time, as the line shows no
        // message; the row keeps its place by when the chat was last active. It said that time.
    } else {
        entry.kind = Air::EntryKind::Direct;
        showLine(entry, conversation.line);
        entry.lastDelivery = conversation.lastPending
                                 ? Air::outgoingTextDelivery(false, true, entry.reach.isLive())
                                 : conversation.delivery;
        // KHANDAQ (0.2.57): seen once the person's read receipts reach it, as in the conversation.
        const qint64 seenUpTo = local ? local->seenUpTo(publicKey) : -1;
        entry.lastDelivery =
            Air::seenDelivery(entry.lastDelivery,
                              seenUpTo >= 0 && !conversation.lastFileMoving
                                  && conversation.lastTime.toMSecsSinceEpoch() <= seenUpTo);
        entry.timeText = timeText(conversation.shownTime);
        if (entry.preview.isEmpty() && pending) {
            entry.preview = AirStrings::text(Text::HintRequestSent);
            entry.previewStyle = Air::PreviewStyle::Hint;
        }
    }
    showDraft(entry);
    // KHANDAQ (task 28): only while they are linked to us, as the presence line in the title says
    // it (AirStrings::presenceText): while our own node is off, nobody's presence is known.
    if (typing.contains(key) && entry.reach.isLive()) {
        entry.preview = AirStrings::text(Text::Typing);
        entry.previewStyle = Air::PreviewStyle::Typing;
        entry.lastDelivery = Air::Delivery::None;
        dropGlyph(entry);
    }
    entry.unreadCount = unreadFor(entry.id, frnd.getEventFlag());
    showBadges(entry, key);
    return entry;
}

Air::Entry AirSource::groupEntry(Group& group, const IChatLog* log, const QSet<QString>& favorites)
{
    const QString key = group.getPersistentId().toString();

    Air::Entry entry;
    entry.id = groupEntryId(group.getPersistentId());
    entry.kind = Air::EntryKind::Group;
    entry.title = group.getDisplayedName().trimmed();
    if (entry.title.isEmpty()) {
        entry.title = key.left(8);
    }
    entry.tone = Air::toneIndex(key);
    // The peer list counts us too.
    entry.reach = Air::Reach::group(std::max(0, group.getPeersCount() - 1));
    entry.isFavorite = favorites.contains(entry.id);
    // KHANDAQ (0.2.57): Khandaq Community stands first, however it was joined; since 0.2.60 it wears
    // the app's logo (avatar).
    entry.pinned = Air::Community::isCommunity(group.getPersistentId().getByteArray());
    if (entry.pinned) {
        entry.photoKey = QString::fromLatin1(Air::Community::photoKey);
    }

    const Conversation conversation = log ? read(*log, true, false) : Conversation{};
    entry.transitCount = conversation.undelivered;
    if (conversation.hasItem) {
        entry.activity = std::max<qint64>(0, conversation.lastTime.toMSecsSinceEpoch());
        showLine(entry, conversation.line);
        entry.lastDelivery = conversation.delivery;
        entry.timeText = timeText(conversation.shownTime);
    } else {
        entry.preview = AirStrings::text(Text::HintNoMessages);
        entry.previewStyle = Air::PreviewStyle::Hint;
    }
    showDraft(entry);
    entry.unreadCount = unreadFor(entry.id, group.getEventFlag());
    // KHANDAQ (task 19 B, 03.12.2026): the @ by our key until the message is seen, kept across
    // starts (ChatBadgeBook), where it was a flag of this run that a match by name set too.
    showBadges(entry, key);
    return entry;
}

Air::Entry AirSource::savedEntry(const QSet<QString>& favorites) const
{
    Air::Entry entry;
    entry.id = savedEntryId();
    entry.kind = Air::EntryKind::Saved;
    entry.title = AirStrings::text(Text::SavedTitle);
    entry.reach = Air::Reach::local();
    entry.isFavorite = favorites.contains(entry.id);

    const Conversation conversation = notes ? read(*notes, false, false) : Conversation{};
    if (conversation.hasItem) {
        entry.activity = std::max<qint64>(0, conversation.lastTime.toMSecsSinceEpoch());
        showLine(entry, conversation.line);
        entry.timeText = timeText(conversation.shownTime);
    } else {
        // Nothing written yet: the row says where notes stay.
        entry.preview = AirStrings::text(Text::HintSaved);
        entry.previewStyle = Air::PreviewStyle::Hint;
    }
    // A note goes nowhere, so it has no delivery to mark.
    entry.lastDelivery = Air::Delivery::None;
    return entry;
}

void AirSource::showDraft(Air::Entry& entry) const
{
    // KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 4 and 6): without what is no word at its
    // ends; a draft with no words is none, as an empty one, and the line shows the last message. A
    // draft of a Hangul filler said "Draft:" and nothing more.
    const QString words = Air::ChatListLine::words(drafts.value(entry.id));
    if (words.isEmpty()) {
        return;
    }
    // KHANDAQ (task 27, docs/DESIGN-emoji.md): as drawn, without the emoji the rules hide.
    entry.preview = AirStrings::text(Text::DraftPreview).arg(AirStrings::emojiLine(words));
    entry.previewStyle = Air::PreviewStyle::Draft;
    // A draft has no mark in front of it: nothing of it went anywhere.
    entry.lastDelivery = Air::Delivery::None;
    dropGlyph(entry);
}

int AirSource::unreadFor(const QString& entryId, bool hasEvent)
{
    // The event flag is what every way of opening a conversation clears, so it decides; the count
    // only says how many arrived since it went up.
    if (!hasEvent) {
        unreadSince.remove(entryId);
        if (unread.remove(entryId) > 0) {
            keepUnread(entryId);
        }
        return 0;
    }
    return std::max(1, unread.value(entryId, 0));
}

int AirSource::takeUnread(const QString& entryId, bool hasEvent, QDateTime* since)
{
    const int count = hasEvent ? std::max(1, unread.value(entryId, 0)) : 0;
    if (since) {
        *since = hasEvent ? unreadSince.value(entryId) : QDateTime();
    }
    unread.remove(entryId);
    unreadSince.remove(entryId);
    keepUnread(entryId);
    return count;
}

void AirSource::settleUnread()
{
    for (auto it = watched.cbegin(); it != watched.cend(); ++it) {
        // Read once into a plain pointer: GCC's -Wnull-dereference, an error in the Windows
        // build, cannot tell that a QPointer checked is still set when read again.
        const Chat* const chat = it->chat.data();
        if (chat != nullptr && !chat->getEventFlag()) {
            unreadFor(it.key(), false);
        }
    }
}

void AirSource::restoreUnread(const QString& entryId)
{
    const auto it = watched.constFind(entryId);
    Chat* const chat = it == watched.cend() ? nullptr : it->chat.data();
    AirLocal* const store = local.data();
    if (store == nullptr || chat == nullptr || unread.contains(entryId)) {
        return;
    }
    // The key of the contact or of the group, as the mute is kept under it.
    const QString key = entryId.mid(2);
    const int count = store->unreadCount(key);
    if (count <= 0) {
        return;
    }
    unread.insert(entryId, count);
    unreadSince.insert(entryId, store->unreadSince(key));
    // The row and the opening of the conversation go by the flag (unreadFor, takeUnread).
    chat->setEventFlag(true);
}

void AirSource::keepUnread(const QString& entryId)
{
    if (AirLocal* const store = local.data()) {
        store->setUnread(entryId.mid(2), unread.value(entryId, 0), unreadSince.value(entryId));
    }
}

AirSource::Conversation AirSource::read(const IChatLog& log, bool group, bool personChat) const
{
    Conversation result;
    const size_t first = log.getFirstIdx().get();
    const size_t next = log.getNextIdx().get();
    if (next <= first) {
        return result;
    }
    const size_t start = std::max(first, next > loadedWindow ? next - loadedWindow : size_t{0});
    const ToxPk self = core.getSelfPublicKey();
    for (size_t index = next; index-- > start;) {
        // A cancelled message or a deleted note keeps its index but is gone for the list too; a
        // failed one stays, since the row shows that it was not sent.
        if (log.isCancelled(ChatLogIdx(index))) {
            continue;
        }
        const ChatLogItem& item = log.at(ChatLogIdx(index));
        switch (item.getContentType()) {
        case ChatLogItem::ContentType::message: {
            const ChatLogMessage& message = item.getContentAsMessage();
            const bool outgoing = item.getSender() == self;
            const bool pending = outgoing && message.state == MessageState::pending;
            if (pending) {
                ++result.undelivered;
            }
            if (!result.hasItem) {
                result.hasItem = true;
                result.lastTime = message.message.timestamp;
                result.shownTime = shownTime(message.message);
                result.line = rowLine(log, start, index, group && !outgoing, personChat, group);
                result.delivery =
                    outgoing ? ownTextDelivery(log, index, group) : Air::Delivery::None;
                result.lastPending = pending;
            }
            break;
        }
        case ChatLogItem::ContentType::fileTransfer: {
            if (!result.hasItem) {
                const ChatLogFile& file = item.getContentAsFile();
                const bool outgoing = file.file.direction == ToxFile::SENDING;
                result.hasItem = true;
                result.lastTime = file.timestamp;
                // KHANDAQ (GRP-24): a file of a member says when it was sent; the row keeps its
                // place by when it came (lastTime).
                result.shownTime = shownTime(file);
                result.line = rowLine(log, start, index, group && !outgoing, personChat, group);
                result.delivery = outgoing ? fileDelivery(file.file.status) : Air::Delivery::None;
                result.lastFileMoving = result.delivery == Air::Delivery::Sent;
            }
            break;
        }
        case ChatLogItem::ContentType::systemMessage:
            break;
        }
    }
    return result;
}

Air::Delivery AirSource::ownTextDelivery(const IChatLog& log, size_t index, bool group)
{
    const ChatLogIdx idx(index);
    const ChatLogMessage& message = log.at(idx).getContentAsMessage();
    if (group) {
        return Air::rowDelivery(Air::groupTextStatus(message.state == MessageState::pending,
                                                     message.state == MessageState::broken,
                                                     !log.privateEntry(idx).isNull(),
                                                     message.confirmers.size()));
    }
    switch (message.state) {
    case MessageState::pending:
        return Air::Delivery::Transit;
    case MessageState::broken:
        return Air::Delivery::Failed;
    case MessageState::complete:
        // A friend confirms each message.
        return Air::Delivery::Delivered;
    }
    return Air::Delivery::None;
}

void AirSource::setBadges(ChatBadgeBook* book)
{
    if (badges) {
        disconnect(badges, nullptr, this, nullptr);
    }
    badges = book;
    if (badges) {
        connect(badges, &ChatBadgeBook::changed, this, &AirSource::changed);
    }
    emit changed();
}

bool AirSource::unreadAt(const QString& entryId, qint64 messageMs) const
{
    if (unread.value(entryId, 0) <= 0) {
        return false;
    }
    const QDateTime since = unreadSince.value(entryId);
    return !since.isValid()
           || messageMs >= since.toMSecsSinceEpoch() - Air::absenceSlackMs;
}

void AirSource::showBadges(Air::Entry& entry, const QString& chatKey) const
{
    if (!badges) {
        return;
    }
    const Air::BadgeSummary& summary = badges->summary(chatKey);
    entry.mentionCount = summary.mentions;
    entry.mentioned = summary.mentions > 0;
    entry.reactionCount = summary.reactions;
    entry.reactionEmoji = summary.emoji;
}

void AirSource::setMemberNames(MemberNames names)
{
    memberNames = std::move(names);
    emit changed();
}

void AirSource::setLocal(AirLocal* local_)
{
    if (local) {
        disconnect(local, nullptr, this, nullptr);
    }
    local = local_;
    if (local) {
        connect(local, &AirLocal::requestsChanged, this, &AirSource::changed);
        connect(local, &AirLocal::seenChanged, this, &AirSource::changed);
        // KHANDAQ (parity 28.11.2026): conversations watched before the store came.
        for (auto it = watched.cbegin(); it != watched.cend(); ++it) {
            restoreUnread(it.key());
        }
    }
    emit changed();
}

QVector<Air::Request> AirSource::requests() const
{
    QVector<Air::Request> cards;
    if (!local) {
        return cards;
    }
    for (const Air::LocalStore::WaitingRequest& waiting : local->requests()) {
        if (hiddenRequests.contains(waiting.publicKey)) {
            continue;
        }
        const QString time = timeText(QDateTime::fromMSecsSinceEpoch(waiting.date));
        // KHANDAQ (26.11.2026): an offer of a member of a group says who they are there, and where.
        // KHANDAQ (CNT-11, inbox #141): one sent before their name was known takes it once it is.
        const bool unnamed = Names::keptNameIsNone(waiting.memberName, waiting.memberKey);
        const QString known = waiting.fromGroup() && memberNames && unnamed
                                  ? memberNames(waiting.groupKey, waiting.memberKey)
                                  : QString();
        cards.append(waiting.fromGroup()
                         ? Air::Request::fromMember(waiting.publicKey,
                                                    Air::requesterName(waiting.memberName, known,
                                                                       waiting.memberKey),
                                                    Names::sanitizeDisplayText(waiting.groupName).isEmpty()
                                                        ? Air::groupedKey(waiting.groupKey)
                                                        : Names::sanitizeDisplayText(waiting.groupName),
                                                    time, waiting.date)
                         : Air::Request::make(waiting.publicKey, waiting.message, time,
                                              waiting.date));
    }
    for (const Air::LocalStore::WaitingInvite& invite : local->invites()) {
        if (hiddenRequests.contains(Air::Request::invitationId(invite.id))) {
            continue;
        }
        // Join goes through the inviter, so the card says whether they are there to take it.
        const Friend* const inviter = friendList.findFriend(ToxPk(invite.inviterKey));
        const QString name =
            inviter ? inviter->getDisplayedName() : Air::groupedKey(invite.inviterKey);
        const bool online = inviter && reachOf(*inviter).isLive();
        cards.append(Air::Request::invitation(invite.id, invite.inviterKey,
                                              Names::sanitizeDisplayText(invite.groupName), name,
                                              online,
                                              timeText(QDateTime::fromMSecsSinceEpoch(invite.date)),
                                              invite.date));
    }
    return cards;
}

void AirSource::setRequestHidden(const QString& requestId, bool hidden)
{
    const bool changedNow =
        hidden ? !hiddenRequests.contains(requestId) : hiddenRequests.contains(requestId);
    if (!changedNow) {
        return;
    }
    if (hidden) {
        hiddenRequests.insert(requestId);
    } else {
        hiddenRequests.remove(requestId);
    }
    emit changed();
}

QVector<Air::MessageHit> AirSource::search(const QString& query) const
{
    struct Found
    {
        qint64 when = 0;
        Air::MessageHit hit;
    };

    const QString trimmed = query.trimmed();
    if (trimmed.isEmpty()) {
        return {};
    }
    QVector<Found> found;
    for (auto it = watched.constBegin(); it != watched.constEnd(); ++it) {
        // One read of the guarded pointer: GCC cannot tell that a second one finds it still there.
        const Chat* const chat = it->chat.data();
        if (!chat || !it->log) {
            continue;
        }
        const IChatLog& log = *it->log;
        const size_t first = log.getFirstIdx().get();
        const size_t next = log.getNextIdx().get();
        if (next <= first) {
            continue;
        }
        QString title = chat->getDisplayedName().trimmed();
        if (title.isEmpty()) {
            title = it.key().mid(2);
        }
        const size_t start = std::max(first, next > loadedWindow ? next - loadedWindow : size_t{0});
        for (size_t index = next; index-- > start;) {
            // A message its author deleted keeps its index, but nobody finds it any more.
            if (log.isCancelled(ChatLogIdx(index))) {
                continue;
            }
            const ChatLogItem& item = log.at(ChatLogIdx(index));
            if (item.getContentType() != ChatLogItem::ContentType::message) {
                continue;
            }
            const Message& message = item.getContentAsMessage().message;
            // KHANDAQ (28.11.2026): a place is found and shown by its name and coordinates.
            const QString body =
                flat(AirStrings::shownWords(Air::plainMessageBody(message.content)));
            if (Air::matchRanges(body, trimmed).isEmpty()) {
                continue;
            }
            Found match;
            match.when = message.timestamp.toMSecsSinceEpoch();
            match.hit.id = it.key() + QLatin1Char('#') + QString::number(index);
            match.hit.chatId = it.key();
            match.hit.title = title;
            match.hit.snippet = body;
            match.hit.timeText = timeText(message.timestamp);
            found.append(match);
        }
    }
    std::stable_sort(found.begin(), found.end(),
                     [](const Found& a, const Found& b) { return a.when > b.when; });
    QVector<Air::MessageHit> hits;
    const int count = std::min(searchLimit, static_cast<int>(found.size()));
    hits.reserve(count);
    for (int i = 0; i < count; ++i) {
        hits.append(found[i].hit);
    }
    return hits;
}

Air::NetworkState AirSource::networkState() const
{
    return Air::networkState(selfLink, selfLink != Air::toxConnectionNone || networkReachable(),
                             restrictedNetwork);
}

bool AirSource::networkHeld() const
{
    return core.networkHeldFor() != ToxOptions::ProxyFault::None;
}

bool AirSource::computerHasNetwork()
{
    const bool before = reachable;
    reachabilityAge.invalidate();
    if (networkReachable() != before) {
        emit networkChanged();
        emit changed();
    }
    return reachable;
}

Air::Nodes AirSource::nodes() const
{
    Air::Nodes nodes;
    nodes.relays = relays;
    for (const Watched& entry : watched) {
        if (!entry.group && entry.chat
            && friendLinks.value(entry.friendNumber, Air::toxConnectionNone) == Air::toxConnectionUdp) {
            ++nodes.directContacts;
        }
    }
    return nodes;
}

QString AirSource::networkReport() const
{
    const Air::Nodes now = nodes();
    NetworkDiagnostics::Snapshot snapshot;
    snapshot.selfConnection = selfLink;
    snapshot.internet = networkState() != Air::NetworkState::Offline;
    snapshot.relays = now.relays;
    snapshot.directContacts = now.directContacts;
    return NetworkDiagnostics::supportReport(snapshot);
}

QString AirSource::networkDiagnostics() const
{
    NetworkDiagnostics::Diagnostics now = core.networkDiagnostics();
    now.internet = networkState() != Air::NetworkState::Offline;
    return NetworkDiagnostics::diagnosticsReport(now);
}

#ifdef KHANDAQ_SCREENSHOT_HOOK
void AirSource::setNetworkForWalk(bool present)
{
    walkWithoutNetwork = !present;
    reachabilityAge.invalidate();
    emit networkChanged();
    emit changed();
}
#endif

bool AirSource::selfLinkSettling() const
{
    return settlingLeft() > 0;
}

int AirSource::settlingLeft() const
{
    if (selfLink == Air::toxConnectionNone || !linkedFor.isValid()) {
        return 0;
    }
    return static_cast<int>(std::max<qint64>(0, settlingMs - linkedFor.elapsed()));
}

QPixmap AirSource::avatar(const QString& photoKey) const
{
    if (photoKey == QLatin1String(Air::Community::photoKey)) {
        return AirTile::communityLogo();
    }
    return avatars.value(photoKey);
}

QPixmap AirSource::selfAvatar() const
{
    return ownAvatar;
}

int AirSource::unreadCount(const QString& entryId) const
{
    return unread.value(entryId, 0);
}

bool AirSource::anyUnread() const
{
    return !unread.isEmpty();
}

void AirSource::dropUnread(const QString& entryId, int count)
{
    const auto it = unread.find(entryId);
    if (count <= 0 || it == unread.end()) {
        return;
    }
    if (it.value() > count) {
        it.value() -= count;
    } else {
        unread.erase(it);
        unreadSince.remove(entryId);
        const auto chat = watched.constFind(entryId);
        if (Chat* const shown = chat == watched.cend() ? nullptr : chat->chat.data()) {
            shown->setEventFlag(false);
        }
    }
    keepUnread(entryId);
    emit changed();
}

bool AirSource::dropKeptUnread(const QString& entryId, qint64 messageMs)
{
    if (unread.contains(entryId)) {
        if (!unreadAt(entryId, messageMs)) {
            return false;
        }
        dropUnread(entryId, 1);
        return true;
    }
    AirLocal* const store = local.data();
    return store != nullptr && store->dropUnreadAt(entryId.mid(2), messageMs, Air::absenceSlackMs);
}

void AirSource::noteUnread(const QString& entryId)
{
    if (!unread.contains(entryId)) {
        unreadSince.insert(entryId, QDateTime::currentDateTime());
    }
    unread[entryId] = unread.value(entryId, 0) + 1;
    keepUnread(entryId);
    emit changed();
}

void AirSource::setDraft(const QString& entryId, const QString& text)
{
    const QString words = Air::draftWords(text);
    if (words == drafts.value(entryId)) {
        return;
    }
    if (words.isEmpty()) {
        drafts.remove(entryId);
    } else {
        drafts.insert(entryId, words);
    }
    emit draftChanged(entryId);
}

void AirSource::setTyping(const ToxPk& publicKey, bool isTyping)
{
    const QString key = publicKey.toString();
    const bool changedNow = isTyping ? !typing.contains(key) : typing.contains(key);
    if (!changedNow) {
        return;
    }
    if (isTyping) {
        typing.insert(key);
    } else {
        typing.remove(key);
    }
    emit changed();
}

QString AirSource::timeText(const QDateTime& when) const
{
    if (!when.isValid()) {
        return QString();
    }
    const QString code = settings.getTranslation();
    const QLocale locale = code.isEmpty() ? QLocale::system() : QLocale(code);
    const QDateTime localTime = when.toLocalTime();
    const QDate day = localTime.date();
    const QDate today = QDate::currentDate();
    // Today the time, within the week the day, before that the date: as short as stays clear, in
    // the digits of the language.
    if (day == today) {
        // KHANDAQ (parity MSG-31): on the system's clock, as the bubble writes it.
        return AirStrings::messageTimeText(localTime.time(), locale);
    }
    const qint64 daysAgo = day.daysTo(today);
    if (daysAgo > 0 && daysAgo < 7) {
        return locale.dayName(day.dayOfWeek(), QLocale::ShortFormat);
    }
    return AirStrings::localDigits(locale.toString(day, QLocale::ShortFormat), locale);
}

bool AirSource::networkReachable() const
{
    if (reachabilityAge.isValid() && reachabilityAge.elapsed() < reachabilityMs) {
        return reachable;
    }
    reachabilityAge.start();
    reachable = false;
#ifdef KHANDAQ_SCREENSHOT_HOOK
    if (walkWithoutNetwork) {
        return reachable;
    }
#endif
    reachable = RestrictedNetworkMode::systemReportsNetwork();
    return reachable;
}

void AirSource::reloadAvatar(const ToxPk& publicKey)
{
    const QString key = publicKey.toString();
    QPixmap photo;
    const QByteArray data = profile.loadAvatarData(publicKey);
    if (!data.isEmpty()) {
        photo.loadFromData(data);
    }
    const bool had = avatars.contains(key);
    if (photo.isNull()) {
        avatars.remove(key);
    } else {
        avatars.insert(key, photo);
    }
    if (had || !photo.isNull()) {
        emit avatarChanged(key);
        emit changed();
    }
}

void AirSource::reloadSelfAvatar()
{
    QPixmap photo;
    const QByteArray data = profile.loadAvatarData(core.getSelfPublicKey());
    if (!data.isEmpty()) {
        photo.loadFromData(data);
    }
    ownAvatar = photo;
    emit selfAvatarChanged();
}

void AirSource::onFriendLink(uint32_t friendNumber, int toxConnection)
{
    const int before = friendLinks.value(friendNumber, Air::toxConnectionNone);
    if (before == toxConnection) {
        return;
    }
    friendLinks.insert(friendNumber, toxConnection);
    // KHANDAQ (task 28): toxcore tells no end of typing when someone leaves, and gives the state
    // again when they come back: their mark goes with their link.
    if (toxConnection == Air::toxConnectionNone) {
        for (auto it = watched.constBegin(); it != watched.constEnd(); ++it) {
            if (!it->group && it->friendNumber == friendNumber) {
                typing.remove(it.key().mid(2));
            }
        }
    }
    // A contact reached directly is one of the nodes the line counts.
    if ((before == Air::toxConnectionUdp) != (toxConnection == Air::toxConnectionUdp)) {
        emit networkChanged();
    }
    emit changed();
}

void AirSource::onFriendLastSeen(uint32_t friendNumber, const QDateTime& when)
{
    lastSeen.insert(friendNumber, when.isValid() ? when.toSecsSinceEpoch() : 0);
    emit changed();
}

void AirSource::onSelfLink(int toxConnection)
{
    if (selfLink == Air::toxConnectionNone && toxConnection != Air::toxConnectionNone) {
        linkedFor.start();
        // What says "connecting" until then (rows, the chat header) changes back when it ends.
        QTimer::singleShot(static_cast<int>(settlingMs) + 1, this, [this] {
            if (!selfLinkSettling()) {
                emit changed();
            }
        });
    } else if (toxConnection == Air::toxConnectionNone) {
        linkedFor.invalidate();
    }
    const bool moved = selfLink != toxConnection;
    selfLink = toxConnection;
    if (moved) {
        emit networkChanged();
    }
    emit changed();
}

void AirSource::onRelays(int count)
{
    if (relays == count) {
        return;
    }
    relays = count;
    emit networkChanged();
    emit changed();
}

void AirSource::onRestricted(bool restricted)
{
    if (restrictedNetwork == restricted) {
        return;
    }
    restrictedNetwork = restricted;
    emit networkChanged();
    emit changed();
}

void AirSource::watchReachability()
{
    if (selfLink != Air::toxConnectionNone) {
        return;
    }
    const bool before = reachable;
    reachabilityAge.invalidate();
    if (networkReachable() != before) {
        emit networkChanged();
        emit changed();
    }
}
