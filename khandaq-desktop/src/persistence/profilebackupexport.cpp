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

#include "profilebackupexport.h"

#include "src/core/chatid.h"
#include "src/core/core.h"
#include "src/core/groupid.h"
#include "src/core/toxpk.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/airexchange.h"
#include "src/model/air/airgroupselfname.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/model/air/airsounds.h"
#include "src/model/air/airwallpaper.h"
#include "src/model/names/namerules.h"
#include "src/persistence/autodeletebook.h"
#include "src/persistence/history.h"
#include "src/persistence/outbox.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"

#include <QCryptographicHash>
#include <QDate>
#include <QDateTime>
#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QIODevice>
#include <QJsonArray>
#include <QSet>

#include <sodium.h>

#include <algorithm>

namespace ProfileBackup {

namespace {

/** ChatForm::ACTION_PREFIX: a "/me" line is kept with it in the history. */
const QString actionPrefix = QStringLiteral("/me ");
/** How much of a file is read at a time. */
constexpr qint64 readPiece = 1024 * 1024;

QString upperHex(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex()).toUpper();
}

/** A time of the history, in ms. */
double ms(const QDateTime& time)
{
    return static_cast<double>(time.toMSecsSinceEpoch());
}

/** muted_until of the local store (seconds) as the backup writes it: until when in ms, or -1 for ever. */
QJsonValue mutedOf(const Air::LocalStore& store, const QString& key, qint64 nowMs)
{
    const qint64 until = store.mutedUntil(key);
    if (until >= Air::Sounds::mutedForever) {
        return -1;
    }
    if (until <= 0 || until * 1000 <= nowMs) {
        return QJsonValue();
    }
    return static_cast<double>(until * 1000);
}

/** The reactions of an entry: ours as "me", a key the chat knows by its hash made a key again, else the hash. */
QJsonArray reactionsOf(const Air::EntryMarks& marks, const QHash<QString, QString>& keysByHash)
{
    QJsonArray reactions;
    QSet<QString> emoji;
    for (const Air::Reaction& reaction : marks.reactions) {
        if (reaction.emoji.isEmpty() || emoji.contains(reaction.emoji) || reactions.size() >= reactionsMax
            || reaction.emoji.toUtf8().size() > emojiMaxBytes) {
            continue;
        }
        QJsonArray by;
        QSet<QString> seen;
        for (const QString& actor : reaction.actors) {
            const QString one = actor == Air::ownReactionActor() ? QStringLiteral("me")
                                : keysByHash.contains(actor)       ? keysByHash.value(actor)
                                                                   : actor.toUpper();
            const bool known = one == QLatin1String("me") || one.size() == 64 || one.size() == 32;
            if (!known || seen.contains(one) || by.size() >= actorsMax) {
                continue;
            }
            seen.insert(one);
            by.append(one);
        }
        if (by.isEmpty()) {
            continue;
        }
        emoji.insert(reaction.emoji);
        reactions.append(QJsonObject{{QStringLiteral("e"), reaction.emoji}, {QStringLiteral("by"), by}});
    }
    return reactions;
}

enum class ChatKind
{
    Person,
    Group,
};

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the "autoDelete" of a person's chat: the
 * kept changes, oldest first, each {"period", "version", "at", "by", "default"}, "by" being "me" or
 * the person's key; a change whose changer this device did not keep is left out. Empty for a chat
 * that never had a change.
 */
QJsonArray autoDeleteOf(const Air::AutoDelete::Held& held, const QString& personKey)
{
    QJsonArray changes;
    if (held.timer.version == 0) {
        return changes;
    }
    for (const Air::AutoDelete::Change& change : held.changes) {
        if (change.changer != Air::AutoDelete::Changer::Me && change.changer != Air::AutoDelete::Changer::Them) {
            continue;
        }
        changes.append(QJsonObject{
            {QStringLiteral("period"), static_cast<double>(change.period)},
            {QStringLiteral("version"), static_cast<double>(change.version)},
            {QStringLiteral("at"), static_cast<double>(change.atMs)},
            {QStringLiteral("by"), change.changer == Air::AutoDelete::Changer::Me ? QStringLiteral("me")
                                                                                 : personKey.toUpper()},
            {QStringLiteral("default"), change.byDefault}});
    }
    return changes;
}

/** The lines of a chat with a person or a group from its history, its marks from the local store. */
/**
 * The ends of the messages, by their entry (KHANDAQ task 31, docs/AUTO-DELETE.md section 8, rule 3):
 * a backup holds no message that has ended when it is written, and each other one with an end
 * carries it as "expires".
 */
struct Ends
{
    QHash<QString, qint64> byEntry;
    qint64 nowMs = 0;
    /** The end of entry, 0 for none; -1 for one that has ended. */
    qint64 of(const QString& entry) const
    {
        const qint64 expires = byEntry.value(entry);
        if (expires == 0) {
            return 0;
        }
        return Air::AutoDelete::keeps(expires, nowMs) ? expires : -1;
    }
};

void linesOf(ChatKind kind, const QString& chatKey, const ChatId& chatId, History& history,
             const Air::LocalStore& store, const ToxPk& self, const QHash<QString, QString>& keysByHash,
             const QSet<QString>& pinned, int chatIndex, ExportChat* chat, QVector<FileRef>* files,
             QSet<QString>* authors, const Ends& ends)
{
    const size_t count = history.getNumMessagesForChat(chatId);
    QList<History::HistMessage> rows = history.getMessagesForChat(chatId, 0, count);
    std::stable_sort(rows.begin(), rows.end(), [](const History::HistMessage& a, const History::HistMessage& b) {
        return a.timestamp < b.timestamp;
    });
    const qint64 seenUpTo = kind == ChatKind::Person ? store.seenUpTo(chatKey) : -1;
    struct Line
    {
        QJsonObject object;
        QString path;
        qint64 size = 0;
        bool here = false;
    };
    QVector<Line> lines;
    QVector<Air::Album::Row> albumRows;
    for (const History::HistMessage& row : rows) {
        const bool ours = row.sender == self;
        const QString author = row.sender.toString();
        const qint64 t = row.timestamp.toMSecsSinceEpoch();
        QJsonObject line{{QStringLiteral("t"), static_cast<double>(t)},
                         {QStringLiteral("from"), ours ? QStringLiteral("me") : author}};
        if (kind == ChatKind::Group && !ours && !row.sender.isEmpty()) {
            authors->insert(author);
        }
        Line made;
        switch (row.content.getType()) {
        case HistMessageContentType::system: {
            Air::CallEntry call;
            if (kind != ChatKind::Person || !Air::callEntryOf(row.content.asSystemMessage(), &call)) {
                // System lines (joins, leaves, renames) are not in a backup (section 5).
                continue;
            }
            const bool answered =
                call.outcome == Air::CallOutcome::Answered || call.outcome == Air::CallOutcome::CutOff;
            const bool byUs = call.caller == Air::Caller::Us;
            line.insert(QStringLiteral("from"), byUs ? QStringLiteral("me") : chatKey);
            line.insert(QStringLiteral("call"),
                        QJsonObject{{QStringLiteral("seconds"), static_cast<double>(answered ? call.seconds : 0)},
                                    {QStringLiteral("answered"), answered}});
            Air::Album::Row albumRow;
            albumRow.n = lines.size();
            albumRow.timeMs = t;
            albumRows.append(albumRow);
            made.object = line;
            lines.append(made);
            continue;
        }
        case HistMessageContentType::message: {
            QString text = row.content.asMessage();
            if (text.isEmpty()) {
                // Deleted by its author: the history keeps no words, and a backup keeps none of it.
                continue;
            }
            const bool action = text.startsWith(actionPrefix);
            if (action) {
                text = text.mid(actionPrefix.size());
                if (text.isEmpty()) {
                    continue;
                }
            }
            line.insert(QStringLiteral("text"), text.left(textMaxBytes));
            if (text.toUtf8().size() > textMaxBytes) {
                line.insert(QStringLiteral("text"), QString::fromUtf8(Names::utf8Prefix(text, textMaxBytes)));
            }
            const QString entryKey = Air::textEntryKey(chatKey, author, t);
            const qint64 expires = ends.of(entryKey);
            if (expires < 0) {
                continue;
            }
            if (expires > 0) {
                line.insert(QStringLiteral("expires"), static_cast<double>(expires));
            }
            QByteArray wire = kind == ChatKind::Group ? store.wireId(entryKey) : QByteArray();
            QByteArray stamped;
            const bool unconfirmed =
                kind == ChatKind::Group && !ours && Air::readUnconfirmedAuthorStamp(row.msgV3Id, &stamped);
            if (wire.isEmpty() && unconfirmed) {
                wire = stamped;
            }
            if (kind == ChatKind::Person && row.msgV3Id.size() == 32) {
                line.insert(QStringLiteral("v3"), upperHex(row.msgV3Id));
            }
            if (kind == ChatKind::Group) {
                if (!ours) {
                    line.insert(QStringLiteral("name"), row.dispName);
                }
                if (wire.size() == 4) {
                    line.insert(QStringLiteral("gid"), upperHex(wire));
                }
                if (!ours && store.isRelayed(entryKey)) {
                    line.insert(QStringLiteral("synced"), true);
                }
                if (unconfirmed) {
                    line.insert(QStringLiteral("unconfirmed"), true);
                }
                const Air::PrivateEntry privateEntry = store.privateEntry(entryKey);
                if (!privateEntry.isNull() && privateEntry.peerKey.size() == 64) {
                    line.insert(QStringLiteral("private"), privateEntry.peerKey.toUpper());
                }
                if (!ours) {
                    putTextWritten(line, row.sentAt, t);
                }
            }
            if (ours) {
                QString state;
                if (row.state != MessageState::complete) {
                    state = QStringLiteral("unsent");
                } else if (kind == ChatKind::Group) {
                    state = store.confirmers(entryKey).isEmpty() ? QStringLiteral("sent")
                                                                 : QStringLiteral("delivered");
                } else {
                    state = seenUpTo >= t ? QStringLiteral("read") : QStringLiteral("delivered");
                }
                line.insert(QStringLiteral("state"), state);
            }
            const Air::EntryMarks marks = store.entryMarks(entryKey);
            if (marks.edited && marks.editedAt > 0) {
                line.insert(QStringLiteral("edited"), static_cast<double>(qint64{marks.editedAt} * 1000));
            }
            const QJsonArray reactions = reactionsOf(marks, keysByHash);
            if (!reactions.isEmpty()) {
                line.insert(QStringLiteral("reactions"), reactions);
            }
            if (action) {
                line.insert(QStringLiteral("action"), true);
            }
            if (pinned.contains(QString::number(t) + QLatin1Char('|') + author.toUpper())) {
                line.insert(QStringLiteral("pinned"), true);
            }
            Air::Album::Row albumRow;
            albumRow.n = lines.size();
            albumRow.author = author;
            albumRow.id = kind == ChatKind::Person ? row.msgV3Id : QByteArray();
            albumRow.timeMs = t;
            albumRow.plain = !action && !line.contains(QStringLiteral("private"));
            albumRows.append(albumRow);
            break;
        }
        case HistMessageContentType::file: {
            const ToxFile& file = row.content.asFile();
            const qint64 size = static_cast<qint64>(file.progress.getFileSize());
            QJsonObject fileObject{{QStringLiteral("name"), file.fileName.left(nameMaxBytes)},
                                   {QStringLiteral("size"), static_cast<double>(size)},
                                   {QStringLiteral("id"), upperHex(file.resumeFileId)}};
            if (file.fileName.isEmpty() || file.resumeFileId.size() != 32) {
                continue;
            }
            const qint64 expires = ends.of(Air::fileEntryKey(chatKey, file.resumeFileId));
            if (expires < 0) {
                continue;
            }
            if (expires > 0) {
                line.insert(QStringLiteral("expires"), static_cast<double>(expires));
            }
            if (file.fileName.toUtf8().size() > nameMaxBytes) {
                fileObject.insert(QStringLiteral("name"), QString::fromUtf8(Names::utf8Prefix(file.fileName, nameMaxBytes)));
            }
            line.insert(QStringLiteral("file"), fileObject);
            if (kind == ChatKind::Group && !ours) {
                line.insert(QStringLiteral("name"), row.dispName);
                if (file.authorUnconfirmed) {
                    line.insert(QStringLiteral("unconfirmed"), true);
                }
                putFileSentAt(line, file, t);
            }
            if (ours) {
                line.insert(QStringLiteral("state"), file.status == ToxFile::FINISHED ? QStringLiteral("delivered")
                                                                                       : QStringLiteral("unsent"));
            }
            QString reply =
                store.fileReply(Air::fileReplyKey(chatKey, file.resumeFileId, ours ? QString() : author));
            // As the backup writes a head (the vectors): up to its footer, without the line feed after it.
            if (reply.endsWith(QLatin1Char('\n'))) {
                reply.chop(1);
            }
            if (!reply.isEmpty() && reply.toUtf8().size() <= textMaxBytes) {
                line.insert(QStringLiteral("reply"), reply);
            }
            const Air::EntryMarks marks = store.entryMarks(Air::fileEntryKey(chatKey, file.resumeFileId));
            const QJsonArray reactions = reactionsOf(marks, keysByHash);
            if (!reactions.isEmpty()) {
                line.insert(QStringLiteral("reactions"), reactions);
            }
            if (pinned.contains(QString::number(t) + QLatin1Char('|') + author.toUpper())) {
                line.insert(QStringLiteral("pinned"), true);
            }
            // The files that are here, whole: those under way count as not here (7.3).
            const QFileInfo info(file.filePath);
            if (file.status == ToxFile::FINISHED && !file.filePath.isEmpty() && info.isFile()
                && info.size() == size) {
                made.path = file.filePath;
                made.size = size;
                made.here = true;
            }
            Air::Album::Row albumRow;
            albumRow.n = lines.size();
            albumRow.file = true;
            albumRow.author = author;
            albumRow.id = file.resumeFileId;
            albumRow.timeMs = t;
            albumRows.append(albumRow);
            break;
        }
        }
        made.object = line;
        lines.append(made);
    }
    // The caption of an album, as the conversation draws it (Air::Album::assemble).
    const Air::Album::Assembly assembly =
        Air::Album::assemble(kind == ChatKind::Person, QDateTime::currentMSecsSinceEpoch(), albumRows);
    for (const Air::Album::Grid& grid : assembly.grids) {
        if (grid.caption >= 0 && grid.caption < lines.size()
            && lines.at(static_cast<int>(grid.caption)).object.contains(QStringLiteral("text"))) {
            lines[static_cast<int>(grid.caption)].object.insert(QStringLiteral("caption"), true);
        }
    }
    for (const Line& line : lines) {
        if (line.here) {
            files->append(FileRef(chatIndex, chat->lines.size(), line.path, line.size));
        }
        chat->lines.append(line.object);
    }
}

/** The pins of a chat (Air::PinnedMessage), as "time|author" for the lines to find theirs. */
QSet<QString> pinsOf(const Air::LocalStore& store, const QString& entryId)
{
    QSet<QString> pins;
    for (const Air::PinnedMessage& pin : store.pinnedMessages(entryId)) {
        pins.insert(QString::number(pin.timeMs) + QLatin1Char('|') + pin.authorKey.toUpper());
    }
    return pins;
}

bool readFileHashing(const QString& path, qint64 size, QByteArray* digest, const std::function<bool(qint64)>& step)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return false;
    }
    QCryptographicHash hash(QCryptographicHash::Sha256);
    qint64 left = size;
    QByteArray piece;
    while (left > 0) {
        piece = file.read(std::min(left, readPiece));
        if (piece.isEmpty()) {
            return false;
        }
        hash.addData(piece);
        left -= piece.size();
        if (!step(piece.size())) {
            return false;
        }
    }
    *digest = hash.result();
    return true;
}

} // namespace

FileRef::FileRef(int chat_, int line_, const QString& path_, qint64 size_)
    : chat{chat_}
    , line{line_}
    , path{path_}
    , size{size_}
{
}

qint64 Snapshot::filesBytes() const
{
    QSet<QString> paths;
    qint64 total = 0;
    for (const FileRef& file : files) {
        if (!paths.contains(file.path)) {
            paths.insert(file.path);
            total += file.size;
        }
    }
    return total;
}

qint64 Snapshot::photosBytes() const
{
    qint64 total = lookPhotoPath.isEmpty() ? 0 : QFileInfo(lookPhotoPath).size();
    for (const QString& path : chatPhotoPaths) {
        total += QFileInfo(path).size();
    }
    return total;
}

bool Snapshot::hasPhotos() const
{
    return !lookPhotoPath.isEmpty() || !chatPhotoPaths.isEmpty();
}

QJsonObject profileSection(const QByteArray& localStore, qint64 autoDeleteDefault)
{
    Air::LocalStore store;
    store.load(localStore, QDateTime::currentDateTime());
    QJsonArray blocked;
    for (const QString& key : store.blockedKeys()) {
        if (blocked.size() < blockedMax) {
            blocked.append(key.toUpper());
        }
    }
    QJsonObject section{{QStringLiteral("blocked"), blocked}};
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the default timer.
    if (autoDeleteDefault > 0) {
        section.insert(QStringLiteral("autoDeleteDefault"), static_cast<double>(autoDeleteDefault));
    }
    // KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community.
    if (store.communityHintSeen()) {
        section.insert(QStringLiteral("communityHintSeen"), true);
    }
    return section;
}

Snapshot gather(Profile& profile, Settings& settings, const QByteArray& localStore, const QString& app)
{
    Snapshot snapshot;
    Core& core = profile.getCore();
    const ToxPk self = core.getSelfPublicKey();
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    snapshot.name = profile.getName();
    snapshot.app = app.left(64).isEmpty() ? QStringLiteral("desktop") : app.left(64);
    snapshot.madeMs = now;
    snapshot.save = core.getToxSaveData();
    const QByteArray avatar = profile.loadAvatarData(self);
    if (!pictureKind(avatar).isEmpty() && avatar.size() <= avatarMaxBytes) {
        snapshot.avatar = avatar;
    }
    Air::LocalStore store;
    store.load(localStore, QDateTime::currentDateTime());
    snapshot.profile = profileSection(localStore, settings.getAutoDeleteDefault());

    // The appearance: the look, and the wallpaper of each chat; their photos when here.
    snapshot.document = settings.getAppearanceForExport();
    const Air::Wallpaper::Entry look = Air::Wallpaper::read(snapshot.document.value(QStringLiteral("background")));
    if (look.kind == Air::Wallpaper::Kind::Photo) {
        const QString path = settings.getWallpaperPhotoPath(look.photo);
        if (!path.isEmpty() && QFileInfo(path).isFile()) {
            snapshot.lookPhotoPath = path;
        }
    }
    const QJsonObject chatsMap = snapshot.document.value(QStringLiteral("chats")).toObject();
    for (auto it = chatsMap.constBegin(); it != chatsMap.constEnd(); ++it) {
        const QString key = it.key().toUpper();
        const Air::Wallpaper::Entry entry = Air::Wallpaper::read(it.value());
        if (key.size() != 64 || entry.kind == Air::Wallpaper::Kind::None
            || snapshot.chatLooks.size() >= chatLooksMax) {
            continue;
        }
        snapshot.chatLooks.insert(key, Air::Wallpaper::toJson(entry));
        if (entry.kind == Air::Wallpaper::Kind::Photo) {
            const QString path = settings.getWallpaperPhotoPath(entry.photo);
            if (!path.isEmpty() && QFileInfo(path).isFile()
                && QFileInfo(path).size() <= sectionMax(static_cast<int>(Kind::ChatPicture)) - 64) {
                snapshot.chatPhotoPaths.insert(key, path);
            }
        }
    }

    History* const history = profile.getHistory();
    // KHANDAQ (task 31): the timers and the ends of auto-delete, as the history keeps them.
    AutoDeleteBook* const book = history ? history->getAutoDeleteBook() : nullptr;
    const QHash<QString, Air::AutoDelete::Held> timers = book ? book->timers() : QHash<QString, Air::AutoDelete::Held>();
    Ends ends;
    ends.nowMs = QDateTime::currentMSecsSinceEpoch();
    if (book) {
        for (const Air::AutoDelete::End& end : book->ends()) {
            ends.byEntry.insert(end.entry, end.expiresMs);
        }
    }
    const QStringList favourites = settings.getFavoriteChats();
    const QStringList pinnedChats = settings.getPinnedChats();

    // A person: the friends toxcore holds.
    for (const uint32_t number : core.getFriendList()) {
        const ToxPk key = core.getFriendPublicKey(number);
        if (key.isEmpty()) {
            continue;
        }
        const QString chatKey = key.toString();
        const QString entryId = QStringLiteral("f:") + chatKey;
        ExportChat chat;
        chat.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("person")}, {QStringLiteral("key"), chatKey}};
        const QString alias = settings.getFriendAlias(key);
        if (!alias.isEmpty() && alias.toUtf8().size() <= nameMaxBytes) {
            chat.header.insert(QStringLiteral("alias"), alias);
        }
        const QString note = settings.getContactNote(key);
        if (!note.isEmpty() && note.toUtf8().size() <= textMaxBytes) {
            chat.header.insert(QStringLiteral("note"), note);
        }
        const QDateTime verified = store.verifiedAt(chatKey);
        if (verified.isValid()) {
            chat.header.insert(QStringLiteral("verified"), ms(verified));
        }
        const QJsonValue muted = mutedOf(store, chatKey, now);
        if (!muted.isUndefined() && !muted.isNull()) {
            chat.header.insert(QStringLiteral("muted"), muted);
        }
        const QString sound = store.chatSound(chatKey);
        if (!sound.isEmpty() && sound.toUtf8().size() <= soundMaxBytes) {
            chat.header.insert(QStringLiteral("sound"), sound);
        }
        if (pinnedChats.contains(entryId)) {
            chat.header.insert(QStringLiteral("pinned"), true);
        }
        if (favourites.contains(entryId)) {
            chat.header.insert(QStringLiteral("favourite"), true);
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the kept changes, oldest first,
        // the last the timer of the chat.
        const QJsonArray autoDelete = autoDeleteOf(timers.value(chatKey.toUpper()), chatKey);
        if (!autoDelete.isEmpty()) {
            chat.header.insert(QStringLiteral("autoDelete"), autoDelete);
        }
        if (history) {
            QHash<QString, QString> keysByHash{{Air::LocalStore::hashedKey(chatKey), chatKey}};
            QSet<QString> authors;
            linesOf(ChatKind::Person, chatKey, key, *history, store, self, keysByHash, pinsOf(store, entryId),
                    snapshot.chats.size(), &chat, &snapshot.files, &authors, ends);
        }
        snapshot.chats.append(chat);
    }

    // A group: the groups toxcore holds, their members' names and keys from the history and the local store.
    const Air::GroupSelfNames selfNames = Air::GroupSelfNames::parseStore(settings.getGroupSelfNames());
    QStringList hiddenLeft;
    for (const QString& key : settings.getHiddenMembers()) {
        if (key.trimmed().size() == 64) {
            hiddenLeft.append(key.trimmed().toUpper());
        }
    }
    int firstGroup = -1;
    for (const auto& held : core.heldGroups()) {
        const GroupId& id = held.first;
        const QString chatKey = id.toString();
        const QString entryId = QStringLiteral("c:") + chatKey;
        ExportChat chat;
        chat.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("group")},
                                  {QStringLiteral("key"), chatKey},
                                  {QStringLiteral("name"), held.second.left(nameMaxBytes)}};
        if (held.second.toUtf8().size() > nameMaxBytes) {
            chat.header.insert(QStringLiteral("name"), QString());
        }
        if (selfNames.hasOwn(id.getByteArray())) {
            const QString own = selfNames.nameFor(id.getByteArray(), core.getUsername());
            if (!own.isEmpty() && own.toUtf8().size() <= nameMaxBytes) {
                chat.header.insert(QStringLiteral("selfName"), own);
            }
        }
        // KHANDAQ (task 31): our own timer in the group.
        const qint64 ownPeriod = timers.value(Air::AutoDelete::People::groupChat(chatKey)).ownPeriod;
        if (ownPeriod > 0) {
            chat.header.insert(QStringLiteral("autoDeleteOwn"), static_cast<double>(ownPeriod));
        }
        const int own = store.newMemberHistoryOwn(id.getByteArray());
        if (own == Air::NewMemberHistory::settingVisible || own == Air::NewMemberHistory::settingHidden) {
            chat.header.insert(QStringLiteral("newMemberHistory"), own == Air::NewMemberHistory::settingVisible
                                                                       ? QStringLiteral("visible")
                                                                       : QStringLiteral("hidden"));
        }
        const QJsonValue muted = mutedOf(store, chatKey, now);
        if (!muted.isUndefined() && !muted.isNull()) {
            chat.header.insert(QStringLiteral("muted"), muted);
        }
        const QString sound = store.chatSound(chatKey);
        if (!sound.isEmpty() && sound.toUtf8().size() <= soundMaxBytes) {
            chat.header.insert(QStringLiteral("sound"), sound);
        }
        if (pinnedChats.contains(entryId)) {
            chat.header.insert(QStringLiteral("pinned"), true);
        }
        if (favourites.contains(entryId)) {
            chat.header.insert(QStringLiteral("favourite"), true);
        }
        QHash<QString, QString> keysByHash;
        QSet<QString> members;
        for (const Air::KnownMember& member : store.knownMembers(chatKey)) {
            members.insert(member.key.toUpper());
        }
        QSet<QString> authors;
        if (history) {
            linesOf(ChatKind::Group, chatKey, id, *history, store, self, keysByHash, pinsOf(store, entryId),
                    snapshot.chats.size(), &chat, &snapshot.files, &authors, ends);
        }
        members.unite(authors);
        // The reactions by the hash of a member's key: made keys again where the group knows them (4.7).
        for (const QString& member : members) {
            keysByHash.insert(Air::LocalStore::hashedKey(member), member);
        }
        for (QJsonObject& line : chat.lines) {
            if (line.contains(QStringLiteral("reactions"))) {
                QJsonArray reactions = line.value(QStringLiteral("reactions")).toArray();
                for (int index = 0; index < reactions.size(); ++index) {
                    QJsonObject reaction = reactions.at(index).toObject();
                    QJsonArray by;
                    QSet<QString> seen;
                    for (const QJsonValue& actor : reaction.value(QStringLiteral("by")).toArray()) {
                        const QString one = keysByHash.value(actor.toString().toLower(), actor.toString());
                        if (!seen.contains(one)) {
                            seen.insert(one);
                            by.append(one);
                        }
                    }
                    reaction.insert(QStringLiteral("by"), by);
                    reactions.replace(index, reaction);
                }
                line.insert(QStringLiteral("reactions"), reactions);
            }
        }
        QJsonArray hidden;
        for (const QString& key : hiddenLeft) {
            if (members.contains(key)) {
                hidden.append(key);
            }
        }
        for (const QJsonValue& key : hidden) {
            hiddenLeft.removeAll(key.toString());
        }
        if (!hidden.isEmpty()) {
            chat.header.insert(QStringLiteral("hidden"), hidden);
        }
        if (firstGroup < 0) {
            firstGroup = snapshot.chats.size();
        }
        snapshot.chats.append(chat);
    }
    // A hidden member no group of the history names stays hidden in the first group: keys are a group's own.
    if (firstGroup >= 0 && !hiddenLeft.isEmpty()) {
        QJsonObject& header = snapshot.chats[firstGroup].header;
        QJsonArray hidden = header.value(QStringLiteral("hidden")).toArray();
        for (const QString& key : hiddenLeft) {
            if (hidden.size() < hiddenMax && !hidden.contains(key)) {
                hidden.append(key);
            }
        }
        header.insert(QStringLiteral("hidden"), hidden);
    }

    // Saved Messages.
    SavedNotes* const notes = history ? history->getSavedNotes() : nullptr;
    ExportChat saved;
    saved.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("saved")},
                               {QStringLiteral("pinned"), !settings.getSavedUnpinned()}};
    const QSet<QString> savedPins = pinsOf(store, QStringLiteral("saved"));
    const QString savedFolder = Profile::savedFilesFolder(profile.getName(), settings.getPaths());
    if (notes) {
        QVector<SavedNotes::Note> all = notes->all();
        std::stable_sort(all.begin(), all.end(), [](const SavedNotes::Note& a, const SavedNotes::Note& b) {
            return a.timestamp < b.timestamp;
        });
        for (const SavedNotes::Note& note : all) {
            const qint64 t = note.timestamp.toMSecsSinceEpoch();
            QJsonObject line{{QStringLiteral("t"), static_cast<double>(t)}, {QStringLiteral("from"), QStringLiteral("me")}};
            if (note.isFile()) {
                if (note.fileName.isEmpty() || note.fileId.size() != 32) {
                    continue;
                }
                line.insert(QStringLiteral("file"),
                            QJsonObject{{QStringLiteral("name"), QString::fromUtf8(Names::utf8Prefix(note.fileName, nameMaxBytes))},
                                        {QStringLiteral("size"), static_cast<double>(std::max<qint64>(0, note.fileSize))},
                                        {QStringLiteral("id"), upperHex(note.fileId)}});
                const QString path = QDir(savedFolder).filePath(note.filePath);
                const QFileInfo info(path);
                if (info.isFile() && info.size() == note.fileSize) {
                    snapshot.files.append(FileRef(snapshot.chats.size(), saved.lines.size(), path, note.fileSize));
                }
            } else {
                if (note.text.isEmpty()) {
                    continue;
                }
                line.insert(QStringLiteral("text"), QString::fromUtf8(Names::utf8Prefix(note.text, textMaxBytes)));
                if (note.editedAt.isValid()) {
                    line.insert(QStringLiteral("edited"), ms(note.editedAt));
                }
            }
            if (savedPins.contains(QString::number(t) + QLatin1Char('|') + self.toString())) {
                line.insert(QStringLiteral("pinned"), true);
            }
            saved.lines.append(line);
        }
    }
    snapshot.chats.append(saved);
    return snapshot;
}

Made write(const Snapshot& snapshot, const Choice& choice, QIODevice* out, const QString& password,
           const std::function<bool(double)>& progress, const QByteArray& salt, const QByteArray& prefix,
           std::uint32_t passes, std::uint32_t memoryKib)
{
    Made made;
    const auto fail = [&made](const char* code, const QString& detail) {
        made.refusal.code = QLatin1String(code);
        made.refusal.detail = detail;
        return made;
    };
    // The work, for the bar: the files hashed, then sealed; the history and the rest as a share of it.
    qint64 total = 1;
    qint64 done = 0;
    QVector<ExportChat> chats = snapshot.chats;
    QVector<FileRef> files = choice.includeFiles ? snapshot.files : QVector<FileRef>();
    QSet<QString> counted;
    for (const FileRef& file : files) {
        // A file named by two lines is read once a pass.
        if (!counted.contains(file.path)) {
            counted.insert(file.path);
            total += 2 * file.size;
        }
    }
    const auto step = [&](qint64 bytes) { done += bytes; return !progress || progress(std::min(1.0, double(done) / total)); };

    // First pass: every file hashed and counted, each hash once (4.8); its lines take the hash.
    QHash<QString, QByteArray> digestOfPath;
    QVector<QPair<QByteArray, FileRef>> sections;
    QSet<QByteArray> written;
    for (const FileRef& file : files) {
        QByteArray digest = digestOfPath.value(file.path);
        if (digest.isEmpty()) {
            if (!readFileHashing(file.path, file.size, &digest, step)) {
                if (progress && !progress(double(done) / total)) {
                    return fail(Code::cancelled, QString());
                }
                // Gone or changed since: it counts as not here.
                continue;
            }
            digestOfPath.insert(file.path, digest);
        }
        QJsonObject line = chats[file.chat].lines[file.line];
        QJsonObject fileObject = line.value(QStringLiteral("file")).toObject();
        fileObject.insert(QStringLiteral("sha256"), upperHex(digest));
        line.insert(QStringLiteral("file"), fileObject);
        chats[file.chat].lines[file.line] = line;
        if (!written.contains(digest)) {
            written.insert(digest);
            sections.append(qMakePair(digest, file));
        }
    }
    Counts counts;
    counts.chats = chats.size();
    for (const ExportChat& chat : chats) {
        counts.messages += chat.lines.size();
    }
    counts.files = sections.size();
    for (const auto& section : sections) {
        counts.fileBytes += section.second.size;
    }

    FileWriter writer(out);
    QByteArray saltBytes = salt.isEmpty() ? LockVault::randomBytes(saltSize) : salt;
    QByteArray prefixBytes = prefix.isEmpty() ? LockVault::randomBytes(prefixSize) : prefix;
    if (!writer.start(password, saltBytes, prefixBytes, passes, memoryKib)) {
        return fail(Code::notWritten, QStringLiteral("start"));
    }
    // Only meta and the identity are needed (2.5); a lambda takes no default argument in C++11.
    const auto put = [&writer](int kind, const QByteArray& body, bool needed) {
        return writer.write(sectionHead(kind, static_cast<quint64>(body.size()), needed)) && writer.write(body);
    };
    QByteArray save = snapshot.save;
    const QByteArray meta = metaBody(snapshot.madeMs, QStringLiteral("desktop"), snapshot.app,
                                     snapshot.name.toUtf8().size() <= nameMaxBytes ? snapshot.name : QString(),
                                     counts);
    bool ok = put(static_cast<int>(Kind::Meta), meta, true) && put(static_cast<int>(Kind::Identity), save, true);
    sodium_memzero(save.data(), static_cast<std::size_t>(save.size()));
    ok = ok && put(static_cast<int>(Kind::Profile), jsonBytes(snapshot.profile), false);
    if (ok && !snapshot.avatar.isEmpty()) {
        ok = put(static_cast<int>(Kind::Avatar), snapshot.avatar, false);
    }
    if (ok) {
        QByteArray picture;
        if (choice.includePhotos && !snapshot.lookPhotoPath.isEmpty()) {
            QFile photo(snapshot.lookPhotoPath);
            if (photo.open(QIODevice::ReadOnly)) {
                picture = photo.readAll();
            }
        }
        const Air::Exchange::Look look = Air::Exchange::lookOf(snapshot.document, !picture.isEmpty());
        ok = put(static_cast<int>(Kind::Appearance), Air::Exchange::fileBytes(look, picture), false);
    }
    if (ok && !snapshot.chatLooks.isEmpty()) {
        ok = put(static_cast<int>(Kind::ChatLooks), jsonBytes(QJsonObject{{QStringLiteral("chats"), snapshot.chatLooks}}), false);
    }
    if (ok && choice.includePhotos) {
        QStringList keys = snapshot.chatPhotoPaths.keys();
        keys.sort();
        for (const QString& key : keys) {
            QFile photo(snapshot.chatPhotoPaths.value(key));
            if (!photo.open(QIODevice::ReadOnly)) {
                continue;
            }
            const QByteArray jpeg = photo.readAll();
            if (pictureKind(jpeg) != QLatin1String("jpeg")) {
                continue;
            }
            ok = ok && put(static_cast<int>(Kind::ChatPicture), key.toLatin1() + jpeg, false);
        }
    }
    for (int index = 0; ok && index < chats.size(); ++index) {
        QByteArray body = jsonBytes(chats.at(index).header) + '\n';
        for (const QJsonObject& line : chats.at(index).lines) {
            body += jsonBytes(line) + '\n';
        }
        ok = put(static_cast<int>(Kind::Chat), body, false);
        if (ok && progress && !progress(std::min(1.0, double(done) / total))) {
            return fail(Code::cancelled, QString());
        }
    }
    // The files, read again as they are sealed: one that changed since the first pass fails the backup.
    for (int index = 0; ok && index < sections.size(); ++index) {
        const QByteArray& digest = sections.at(index).first;
        const FileRef& file = sections.at(index).second;
        QFile source(file.path);
        if (!source.open(QIODevice::ReadOnly)) {
            return fail(Code::notWritten, QStringLiteral("file gone"));
        }
        ok = writer.write(sectionHead(static_cast<int>(Kind::File), static_cast<quint64>(32 + file.size)))
             && writer.write(digest);
        QCryptographicHash hash(QCryptographicHash::Sha256);
        qint64 left = file.size;
        while (ok && left > 0) {
            const QByteArray piece = source.read(std::min(left, readPiece));
            if (piece.isEmpty()) {
                return fail(Code::notWritten, QStringLiteral("file changed"));
            }
            hash.addData(piece);
            ok = writer.write(piece);
            left -= piece.size();
            if (!step(piece.size())) {
                return fail(Code::cancelled, QString());
            }
        }
        if (ok && hash.result() != digest) {
            return fail(Code::notWritten, QStringLiteral("file changed"));
        }
    }
    if (!ok || !writer.finish()) {
        return fail(Code::notWritten, QStringLiteral("write"));
    }
    made.fileBytes = writer.fileBytes();
    return made;
}

void putFileSentAt(QJsonObject& line, const ToxFile& file, qint64 t)
{
    const qint64 sentMs = file.direction == ToxFile::RECEIVING && file.sentTime.isValid()
                              ? file.sentTime.toMSecsSinceEpoch()
                              : 0;
    if (sentMs > 0 && sentMs < t) {
        line.insert(QStringLiteral("sentAt"), static_cast<double>(sentMs));
    }
}

void putTextWritten(QJsonObject& line, const QDateTime& written, qint64 t)
{
    const qint64 writtenMs = written.isValid() ? written.toMSecsSinceEpoch() : 0;
    if (writtenMs > 0 && writtenMs < t) {
        line.insert(QStringLiteral("written"), static_cast<double>(writtenMs));
    }
}

QString fileName(const QDate& date)
{
    return QStringLiteral("khandaq-backup-%1.%2").arg(date.toString(QStringLiteral("yyyy-MM-dd")), QLatin1String(suffix));
}

} // namespace ProfileBackup
