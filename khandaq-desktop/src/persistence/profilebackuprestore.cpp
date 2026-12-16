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

#include "profilebackuprestore.h"

#include "src/core/chatid.h"
#include "src/core/core.h"
#include "src/core/corefile.h"
#include "src/core/groupid.h"
#include "src/core/toxencrypt.h"
#include "src/core/toxpk.h"
#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/airexchange.h"
#include "src/model/air/airgroupselfname.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airsounds.h"
#include "src/model/air/airwallpaper.h"
#include "src/model/profile/profileinfo.h"
#include "src/persistence/appearancedocument.h"
#include "src/persistence/autodeletebook.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/db/upgrades/dbupgrader.h"
#include "src/persistence/history.h"
#include "src/persistence/locklevel.h"
#include "src/persistence/outbox.h"
#include "src/persistence/profile.h"
#include "src/persistence/profilefile.h"
#include "src/persistence/settings.h"
#include "src/persistence/settingsserializer.h"
#include "src/persistence/wallpaperphotos.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QColor>
#include <QDateTime>
#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QHash>
#include <QImage>
#include <QJsonArray>
#include <QLockFile>
#include <QSaveFile>
#include <QSet>
#include <QStorageInfo>
#include <QUuid>
#include <QVector>

#include <memory>

namespace ProfileBackup {

namespace {

/** ChatForm::ACTION_PREFIX: a "/me" line is kept with it in the history. */
const QString actionPrefix = QStringLiteral("/me ");
/** Rows written together in one transaction. */
constexpr int rowsPerTransaction = 256;
/** Room kept free beyond the size of the backup while it is staged. */
constexpr qint64 spareBytes = 64LL * 1024 * 1024;

bool refuse(Refusal* refusal, const char* code, const QString& detail = QString())
{
    refusal->code = QLatin1String(code);
    refusal->detail = detail;
    return false;
}

/** The database's schema is made without asking anybody: a new database has nothing to ask about. */
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override
    {
    }
    void showWarning(const QString&, const QString&) override
    {
    }
    void showError(const QString&, const QString&) override
    {
        qWarning() << "Restore: the database of the profile could not be made";
    }
    bool askQuestion(const QString&, const QString&, bool, bool, bool) override
    {
        return false;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&, bool, bool) override
    {
        return false;
    }
    void confirmExecutableOpen(const QFileInfo&) override
    {
    }
};

QString hexOf(QRgb colour)
{
    return QStringLiteral("#%1").arg(colour & 0xffffffu, 6, 16, QLatin1Char('0'));
}

QJsonArray samplesOf(const QVector<QRgb>& colours)
{
    QJsonArray samples;
    for (const QRgb colour : colours) {
        samples.append(hexOf(colour));
    }
    return samples;
}

/** A photo of a wallpaper as Import appearance writes one: decoded at the size of the screen, encoded again. */
struct Photo
{
    QString id;
    QByteArray file;
    QVector<QRgb> samples;
};

bool photoOf(const QByteArray& jpeg, int screenLongest, Photo* photo)
{
    const QImage picture = Air::Photo::decode(jpeg, screenLongest);
    if (picture.isNull()) {
        return false;
    }
    photo->samples = Air::Photo::pictureSamples(picture);
    photo->file = Air::Photo::encode(picture);
    photo->id = Air::Photo::newId();
    return !photo->file.isEmpty();
}

bool writeFile(const QString& path, const QByteArray& data)
{
    QSaveFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(data) == data.size() && file.commit();
}

/** What the restore puts in place of something, and where it goes back to when the swap fails. */
struct Move
{
    QString from;
    QString to;
};

bool rename(const QString& from, const QString& to)
{
    return QDir().rename(from, to);
}

bool moveInto(const QString& from, const QString& to)
{
    if (rename(from, to)) {
        return true;
    }
    // Another volume (a download folder elsewhere): a copy, then the staged file goes.
    if (QFileInfo(from).isFile() && QFile::copy(from, to)) {
        QFile::remove(from);
        return true;
    }
    return false;
}

/** The staging: a visitor of the content that writes what it reads where the desktop keeps a profile. */
class Stager : public ContentVisitor
{
public:
    Stager(const Place& place_, const Request& request_, const QString& folder_,
           const std::function<bool(double)>& progress_, qint64 fileSize_)
        : place{place_}
        , request{request_}
        , folder{folder_}
        , reportProgress{progress_}
        , fileSize{fileSize_}
        , nowMs{request_.nowMs > 0 ? request_.nowMs : QDateTime::currentMSecsSinceEpoch()}
    {
        QDir().mkpath(folder + QStringLiteral("/files"));
        QDir().mkpath(folder + QStringLiteral("/saved"));
        QDir().mkpath(folder + QStringLiteral("/wallpapers"));
    }

    ~Stager() override
    {
        closeDatabase();
    }

    // ---- the sections ----

    bool meta(const QJsonObject& meta) override
    {
        metaName = meta.value(QStringLiteral("name")).toString();
        return true;
    }

    bool identity(const QByteArray& save) override
    {
        const ProfileFile::Contents contents = ProfileFile::read(save, QString());
        if (contents.problem != ProfileFile::Contents::Problem::None) {
            return fail(Code::damaged, QStringLiteral("identity: ") + contents.code);
        }
        self = ToxPk(QByteArray::fromHex(contents.id.left(64).toLatin1()));
        selfName = contents.name;
        contactNames = contents.contactNames;
        if (!request.profilePassword.isEmpty()) {
            passkey = ToxEncrypt::makeToxEncrypt(request.profilePassword);
            if (!passkey) {
                return fail(Code::notWritten, QStringLiteral("passkey"));
            }
        }
        const QByteArray stored = passkey ? passkey->encrypt(save) : save;
        if (stored.isEmpty() || !writeFile(folder + QStringLiteral("/profile.tox"), stored)) {
            return fail(Code::notWritten, QStringLiteral("save"));
        }
        database = std::make_shared<RawDatabase>(folder + QStringLiteral("/profile.db"), request.profilePassword,
                                                 self.getByteArray());
        QuietMessages quiet;
        if (!database->isOpen() || !database->execNow(QStringLiteral("PRAGMA foreign_keys = ON;"))
            || !DbUpgrader::dbSchemaUpgrade(database, quiet) || !database) {
            return fail(Code::notWritten, QStringLiteral("database"));
        }
        notes.reset(new SavedNotes(database));
        autoDeleteBook.reset(new AutoDeleteBook(database));
        return true;
    }

    bool profile(const QJsonObject& profile) override
    {
        for (const QJsonValue& key : profile.value(QStringLiteral("blocked")).toArray()) {
            store.block(key.toString());
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the default timer, as it was.
        autoDeleteDefault = static_cast<qint64>(profile.value(QStringLiteral("autoDeleteDefault")).toDouble());
        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of the Community, never cleared.
        if (profile.value(QStringLiteral("communityHintSeen")).toBool()) {
            store.setCommunityHintSeen();
        }
        return true;
    }

    bool avatar(const QByteArray& picture, const QString&) override
    {
        // Decoded and written again as a picture the person chose (ProfileInfo::setAvatar), never as it came.
        QByteArray png;
        if (ProfileInfo::readAvatarData(picture, png) != IProfileInfo::SetAvatarResult::OK) {
            qDebug() << "Restore: the picture of the profile did not decode; left out";
            return true;
        }
        const QByteArray stored = passkey ? passkey->encrypt(png) : png;
        if (stored.isEmpty() || !writeFile(folder + QStringLiteral("/avatar.png"), stored)) {
            return fail(Code::notWritten, QStringLiteral("avatar"));
        }
        hasAvatar = true;
        return true;
    }

    bool appearance(const QByteArray& file) override
    {
        const Air::Exchange::Read read = Air::Exchange::readFile(file);
        if (!read.ok) {
            // Its refusal does not refuse the backup (4.5): the rest comes, and the end says so.
            lookNewer = read.code == QLatin1String(Air::Exchange::newer);
            return true;
        }
        const Air::Exchange::Look look = Air::Exchange::withoutInterface(read.look);
        if (!read.picture.isEmpty()) {
            Photo photo;
            if (!photoOf(read.picture, place.screenLongest, &photo) || !keepPhoto(photo)) {
                qDebug() << "Restore: the photo of the look did not decode; the look is left out";
                return true;
            }
            document.applyLook(look, photo.id, samplesOf(photo.samples));
            return true;
        }
        document.applyLook(look, QString(), QJsonArray());
        return true;
    }

    bool chatLooks(const QJsonObject& looks) override
    {
        for (auto it = looks.constBegin(); it != looks.constEnd(); ++it) {
            const Air::Wallpaper::Entry entry = Air::Wallpaper::read(it.value());
            if (entry.kind == Air::Wallpaper::Kind::None) {
                continue;
            }
            if (entry.kind == Air::Wallpaper::Kind::Photo) {
                // Its picture comes in a section of its own, right after.
                waitingPhotos.insert(it.key(), entry);
                continue;
            }
            document.setChatBackground(it.key(), entry);
        }
        return true;
    }

    bool chatPicture(const QString& key, const QByteArray& jpeg) override
    {
        const auto waiting = waitingPhotos.find(key);
        if (waiting == waitingPhotos.end()) {
            return true;
        }
        Air::Wallpaper::Entry entry = waiting.value();
        waitingPhotos.erase(waiting);
        Photo photo;
        if (photoOf(jpeg, place.screenLongest, &photo) && keepPhoto(photo)) {
            entry.photo = photo.id;
            entry.samples = photo.samples;
        }
        document.setChatBackground(key, entry);
        return true;
    }

    bool chatHeader(const QJsonObject& header) override
    {
        if (!placeWaitingPhotos()) {
            return false;
        }
        const QString kind = header.value(QStringLiteral("chat")).toString();
        chat = Chat();
        chat.kind = kind == QLatin1String("group") ? ChatKind::Group
                    : kind == QLatin1String("saved") ? ChatKind::Saved
                                                     : ChatKind::Person;
        chat.key = header.value(QStringLiteral("key")).toString();
        const QByteArray keyBytes = QByteArray::fromHex(chat.key.toLatin1());
        switch (chat.kind) {
        case ChatKind::Person: {
            chat.id.reset(new ToxPk(keyBytes));
            chat.entryId = QStringLiteral("f:") + chat.key;
            const QString alias = header.value(QStringLiteral("alias")).toString();
            const QString note = header.value(QStringLiteral("note")).toString();
            if (!alias.isEmpty() || !note.isEmpty()) {
                friends.append({chat.key, alias, note});
            }
            chat.name = !alias.isEmpty() ? alias : contactNames.value(chat.key);
            if (header.contains(QStringLiteral("verified"))) {
                store.setVerified(QDateTime::fromMSecsSinceEpoch(
                                      static_cast<qint64>(header.value(QStringLiteral("verified")).toDouble())),
                                  chat.key);
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the timer of the chat as it was,
            // its kept changes, the last the timer; confirmed, nothing being said.
            restoreTimer(header.value(QStringLiteral("autoDelete")).toArray());
            break;
        }
        case ChatKind::Group: {
            chat.id.reset(new GroupId(keyBytes));
            chat.entryId = QStringLiteral("c:") + chat.key;
            for (const QJsonValue& member : header.value(QStringLiteral("hidden")).toArray()) {
                if (!hidden.contains(member.toString())) {
                    hidden.append(member.toString());
                }
            }
            const QString own = header.value(QStringLiteral("selfName")).toString();
            if (!own.isEmpty()) {
                selfNames.choose(keyBytes, own, selfName);
            }
            chat.selfName = own.isEmpty() ? selfName : own;
            const QString history = header.value(QStringLiteral("newMemberHistory")).toString();
            if (!history.isEmpty()) {
                store.chooseNewMemberHistory(keyBytes, history == QLatin1String("visible"));
            }
            // KHANDAQ (task 31): our own timer there.
            const qint64 ownPeriod = static_cast<qint64>(header.value(QStringLiteral("autoDeleteOwn")).toDouble());
            if (ownPeriod > 0 && autoDeleteBook) {
                Air::AutoDelete::Held held;
                held.ownPeriod = ownPeriod;
                autoDeleteBook->saveTimer(Air::AutoDelete::People::groupChat(chat.key), held);
            }
            break;
        }
        case ChatKind::Saved:
            chat.entryId = QStringLiteral("saved");
            savedUnpinned = !header.value(QStringLiteral("pinned")).toBool(true);
            break;
        }
        if (chat.kind != ChatKind::Saved) {
            if (header.contains(QStringLiteral("muted"))) {
                const double muted = header.value(QStringLiteral("muted")).toDouble();
                // Seconds since 1970 here; for ever as SOUNDS.md rule 11 keeps it.
                const qint64 until = muted < 0 ? Air::Sounds::mutedForever
                                               : std::min<qint64>(Air::Sounds::mutedForever,
                                                                  static_cast<qint64>(muted) / 1000);
                store.setMutedUntil(until, chat.key);
            }
            if (header.contains(QStringLiteral("sound"))) {
                store.setChatSound(header.value(QStringLiteral("sound")).toString(), chat.key);
            }
            if (header.value(QStringLiteral("pinned")).toBool()) {
                pinnedChats.append(chat.entryId);
            }
            if (header.value(QStringLiteral("favourite")).toBool()) {
                favoriteChats.append(chat.entryId);
            }
        }
        return true;
    }

    bool message(const QJsonObject& message) override
    {
        const qint64 t = static_cast<qint64>(message.value(QStringLiteral("t")).toDouble());
        const QDateTime time = QDateTime::fromMSecsSinceEpoch(t);
        const QString from = message.value(QStringLiteral("from")).toString();
        const bool ours = from == QLatin1String("me");
        const QString authorKey = ours ? self.toString() : from;
        const ToxPk sender = ours ? self : ToxPk(QByteArray::fromHex(from.toLatin1()));
        const QString state = message.value(QStringLiteral("state")).toString();
        const QString memberName = message.value(QStringLiteral("name")).toString();
        if (chat.kind == ChatKind::Group && !ours && message.contains(QStringLiteral("name"))) {
            chat.memberNames.insert(from, memberName);
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): a message whose end has passed, a
        // call too, is written nowhere, and counted. Saved Messages carry no end (the reader left it out).
        const qint64 expires = static_cast<qint64>(message.value(QStringLiteral("expires")).toDouble());
        if (expires > 0 && !Air::AutoDelete::keeps(expires, nowMs)) {
            ++autoDeleted;
            return true;
        }
        if (message.contains(QStringLiteral("call"))) {
            return call(message, time, ours);
        }
        if (chat.kind == ChatKind::Saved) {
            return note(message, time);
        }
        const QString dispName = chat.kind == ChatKind::Group ? (ours ? chat.selfName : memberName)
                                 : ours                        ? selfName
                                                               : chat.name;
        const QString chatKey = chat.id->toString();
        QString entryKey;
        QByteArray fileId;
        if (message.contains(QStringLiteral("text"))) {
            QString text = message.value(QStringLiteral("text")).toString();
            if (message.value(QStringLiteral("action")).toBool()) {
                text = actionPrefix + text;
            }
            QByteArray msgV3Id;
            const QByteArray gid = QByteArray::fromHex(message.value(QStringLiteral("gid")).toString().toLatin1());
            if (chat.kind == ChatKind::Person) {
                msgV3Id = QByteArray::fromHex(message.value(QStringLiteral("v3")).toString().toLatin1());
            } else if (message.value(QStringLiteral("unconfirmed")).toBool()) {
                // As a text whose author nothing proved is kept (ChatHistory::onMessageSynced).
                msgV3Id = Air::unconfirmedAuthorStamp(gid);
            }
            // KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): a text of a member of a group dated by when
            // it was written (text_messages.sent_at), standing at t; one without written by t.
            const QJsonValue written = message.value(QStringLiteral("written"));
            const QDateTime writtenTime = !ours && written.isDouble()
                                              ? QDateTime::fromMSecsSinceEpoch(static_cast<qint64>(written.toDouble()))
                                              : QDateTime();
            queue(History::restoredTextQueries(*chat.id, text, sender, time, dispName, msgV3Id,
                                               state == QLatin1String("unsent"), writtenTime));
            entryKey = Air::textEntryKey(chatKey, authorKey, t);
            Air::EntryMarks marks = marksOf(message);
            if (message.contains(QStringLiteral("edited"))) {
                marks.edited = true;
                marks.editedAt = static_cast<quint32>(
                    static_cast<qint64>(message.value(QStringLiteral("edited")).toDouble()) / 1000);
            }
            if (!marks.isEmpty()) {
                store.setEntryMarks(entryKey, marks);
            }
            if (chat.kind == ChatKind::Group) {
                if (!gid.isEmpty()) {
                    store.setWireId(entryKey, gid);
                }
                if (message.value(QStringLiteral("synced")).toBool()) {
                    store.markRelayed(entryKey);
                }
                const QString peer = message.value(QStringLiteral("private")).toString();
                if (!peer.isEmpty()) {
                    Air::PrivateEntry privateEntry;
                    privateEntry.peerKey = peer;
                    privateEntry.peerName = ours ? chat.memberNames.value(peer) : memberName;
                    privateEntry.ours = ours;
                    store.markPrivateEntry(entryKey, privateEntry);
                }
                if (ours && (state == QLatin1String("delivered") || state == QLatin1String("read"))) {
                    // Somebody confirmed it: the restore does not know who (4.7), and the mark counts one.
                    store.setConfirmers(entryKey, {Air::LocalStore::hashedKey(chatKey)});
                }
            } else if (ours && state == QLatin1String("read")) {
                chat.readUpTo = std::max(chat.readUpTo, t);
            }
        } else {
            const QJsonObject file = message.value(QStringLiteral("file")).toObject();
            fileId = QByteArray::fromHex(file.value(QStringLiteral("id")).toString().toLatin1());
            const QString name = file.value(QStringLiteral("name")).toString();
            const qint64 size = static_cast<qint64>(file.value(QStringLiteral("size")).toDouble());
            const QString sha = file.value(QStringLiteral("sha256")).toString();
            QString path;
            if (!sha.isEmpty()) {
                path = reserveChatPath(sha, name);
            }
            const bool unconfirmed = message.value(QStringLiteral("unconfirmed")).toBool();
            // A file not here: ours stays sent; theirs waits to be asked for again (Download again).
            const ToxFile::FileStatus fileState = !path.isEmpty() || ours ? ToxFile::FINISHED : ToxFile::CANCELED;
            const QByteArray hash = unconfirmed ? History::unconfirmedFileRecord()
                                    : path.isEmpty() ? QByteArray()
                                                     : QByteArray::fromHex(sha.toLatin1());
            // KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): a file of a member dated by when it said
            // it was sent, standing at t; one without sentAt (a backup made before) by t.
            const QJsonValue sentAt = message.value(QStringLiteral("sentAt"));
            const QDateTime sentTime = !ours && sentAt.isDouble()
                                           ? QDateTime::fromMSecsSinceEpoch(static_cast<qint64>(sentAt.toDouble()))
                                           : QDateTime();
            queue(History::restoredFileQueries(*chat.id, fileId, name, path, size, sender, time, dispName,
                                               ours ? ToxFile::SENDING : ToxFile::RECEIVING, fileState, hash,
                                               sentTime));
            entryKey = Air::fileEntryKey(chatKey, fileId);
            const Air::EntryMarks marks = marksOf(message);
            if (!marks.isEmpty()) {
                store.setEntryMarks(entryKey, marks);
            }
            QString reply = message.value(QStringLiteral("reply")).toString();
            // The desktop keeps the head as Air::replyHead writes it, its footer ended by a line feed.
            if (!reply.isEmpty() && !reply.endsWith(QLatin1Char('\n'))) {
                reply += QLatin1Char('\n');
            }
            if (!reply.isEmpty()) {
                store.setFileReply(Air::fileReplyKey(chatKey, fileId, ours ? QString() : authorKey), reply);
            }
        }
        if (message.value(QStringLiteral("pinned")).toBool()) {
            chat.pins.append(Air::PinnedMessage(t, authorKey.toUpper()));
        }
        // KHANDAQ (task 31): its end, as it was, the author's own.
        if (expires > 0 && autoDeleteBook) {
            Air::AutoDelete::End end;
            end.entry = entryKey;
            end.chat = chat.kind == ChatKind::Group ? Air::AutoDelete::People::groupChat(chat.key) : chat.key.toUpper();
            // A private line of a group is a private text (kind 3): its end never goes again at a join.
            end.kind = !fileId.isEmpty()                             ? Air::AutoDelete::kindFile
                       : message.contains(QStringLiteral("private")) ? Air::AutoDelete::kindPrivate
                                                                      : Air::AutoDelete::kindText;
            end.author = authorKey.toUpper();
            end.timeMs = t;
            if (!fileId.isEmpty()) {
                end.anchor = fileId;
            } else if (chat.kind == ChatKind::Group) {
                const QByteArray gid = QByteArray::fromHex(message.value(QStringLiteral("gid")).toString().toLatin1());
                end.anchor = gid.size() == 4 ? gid + QByteArray(Air::AutoDelete::anchorLength - 4, '\0') : QByteArray();
            } else {
                end.anchor = QByteArray::fromHex(message.value(QStringLiteral("v3")).toString().toLatin1());
            }
            end.expiresMs = expires;
            end.isFinal = true;
            end.sentSeconds = t / 1000;
            end.period = (expires - end.sentSeconds * 1000) / 1000;
            autoDeleteBook->putEnd(end);
        }
        return pendingRows < rowsPerTransaction || flush();
    }

    /** KHANDAQ (task 31): a person's "autoDelete" of a backup into the timers of the history. */
    void restoreTimer(const QJsonArray& changes)
    {
        if (changes.isEmpty() || !autoDeleteBook) {
            return;
        }
        Air::AutoDelete::Held held;
        for (const QJsonValue& value : changes) {
            const QJsonObject one = value.toObject();
            Air::AutoDelete::Change change;
            change.period = static_cast<qint64>(one.value(QStringLiteral("period")).toDouble());
            change.version = static_cast<qint64>(one.value(QStringLiteral("version")).toDouble());
            change.atMs = static_cast<qint64>(one.value(QStringLiteral("at")).toDouble());
            change.changer = one.value(QStringLiteral("by")).toString() == QLatin1String("me")
                                 ? Air::AutoDelete::Changer::Me
                                 : Air::AutoDelete::Changer::Them;
            change.byDefault = one.value(QStringLiteral("default")).toBool();
            held.changes.append(change);
        }
        const Air::AutoDelete::Change& last = held.changes.last();
        held.timer.period = last.period;
        held.timer.version = last.version;
        held.timer.atMs = last.atMs;
        held.timer.changer = last.changer;
        held.timer.byDefault = last.byDefault;
        held.confirmed = true;
        autoDeleteBook->saveTimer(chat.key.toUpper(), held);
    }

    bool chatEnd(int skipped) override
    {
        newerMessages += skipped;
        if (!chat.pins.isEmpty()) {
            store.setPinnedMessages(chat.entryId, chat.pins);
        }
        if (chat.readUpTo > 0) {
            store.raiseSeenUpTo(chat.key, chat.readUpTo);
        }
        return flush();
    }

    bool fileStart(const QString& sha256, qint64) override
    {
        if (!flush() || !placeWaitingPhotos()) {
            return false;
        }
        current = files.find(sha256);
        if (current == files.end()) {
            // A file no message names is written nowhere (4.8).
            return true;
        }
        writing.reset(new QFile(current->first()));
        if (!writing->open(QIODevice::WriteOnly | QIODevice::Truncate)) {
            return fail(Code::notWritten, QStringLiteral("file"));
        }
        return true;
    }

    bool fileData(const char* data, int size) override
    {
        if (writing && writing->write(data, size) != size) {
            return fail(Code::notWritten, QStringLiteral("file"));
        }
        return true;
    }

    bool fileEnd() override
    {
        if (!writing) {
            return true;
        }
        writing->close();
        writing.reset();
        current->here = true;
        // The same bytes in a chat and in Saved Messages: a copy of its own in its folder.
        if (!current->chatStaged.isEmpty() && !current->savedStaged.isEmpty()
            && !QFile::copy(current->chatStaged, current->savedStaged)) {
            return fail(Code::notWritten, QStringLiteral("saved file"));
        }
        current = files.end();
        return true;
    }

    bool progress(qint64 fileBytesRead) override
    {
        if (reportProgress && !reportProgress(fileSize > 0 ? static_cast<double>(fileBytesRead) / fileSize : 0.0)) {
            stop.code = QLatin1String(Code::cancelled);
            return false;
        }
        return true;
    }

    // ---- after the content ----

    /** The rows of files whose bytes did not come, the settings file; the database closed. */
    bool finish()
    {
        if (!placeWaitingPhotos() || !flush()) {
            return false;
        }
        for (auto it = files.begin(); it != files.end(); ++it) {
            if (it->here) {
                continue;
            }
            filesLeftOut = true;
            if (!it->finalPath.isEmpty()) {
                // As a file without its bytes: ours stays sent, theirs waits to be asked for again.
                queue({RawDatabase::Query(
                           QStringLiteral("UPDATE file_transfers SET file_state = %1 "
                                          "WHERE file_path = ? AND direction = %2;")
                               .arg(static_cast<int>(ToxFile::CANCELED))
                               .arg(static_cast<int>(ToxFile::RECEIVING)),
                           {it->finalPath.toUtf8()}),
                       RawDatabase::Query(QStringLiteral("UPDATE file_transfers SET file_path = x'', file_hash = "
                                                         "CASE WHEN length(file_hash) = 32 THEN x'' ELSE file_hash END "
                                                         "WHERE file_path = ?;"),
                                          {it->finalPath.toUtf8()})});
            }
            QFile::remove(it->chatStaged);
        }
        for (const Move& copy : extraCopies) {
            if (QFileInfo::exists(copy.from) && !QFile::copy(copy.from, copy.to)) {
                return fail(Code::notWritten, QStringLiteral("saved file"));
            }
        }
        if (!flush()) {
            return false;
        }
        if (notes || autoDeleteBook) {
            database->sync();
        }
        notes.reset();
        autoDeleteBook.reset();
        closeDatabase();
        if (autoDeleted > 0) {
            // The words of section 9 ("restored") wait for their translations, as on Android.
            qDebug() << "Restore:" << autoDeleted << "messages had been auto-deleted at their end";
        }
        return writeSettings();
    }

    /** What was staged, moved where it belongs; old, for a replace, holds what it took the place of. */
    bool swapIn(const QString& old, Refusal* refusal)
    {
        const QString dir = place.profilesDir;
        const QString name = request.profileName;
        const QString publicKey = self.toString();
        QVector<Move> moves;
        moves.append({folder + QStringLiteral("/profile.db"), dir + name + QStringLiteral(".db")});
        moves.append({folder + QStringLiteral("/profile.ini"), dir + name + QStringLiteral(".ini")});
        if (!QDir(folder + QStringLiteral("/saved")).isEmpty()) {
            moves.append({folder + QStringLiteral("/saved"), dir + name + QStringLiteral(".saved")});
        }
        if (hasAvatar) {
            QDir().mkpath(dir + QStringLiteral("avatars"));
            moves.append({folder + QStringLiteral("/avatar.png"),
                          dir + QStringLiteral("avatars/") + Profile::avatarFileName(self, self, passkey != nullptr)});
        }
        if (!photos.isEmpty()) {
            QDir().mkpath(place.photosRoot);
            moves.append({folder + QStringLiteral("/wallpapers"), WallpaperPhotos::folderOf(place.photosRoot, publicKey)});
        }
        if (!files.isEmpty()) {
            QDir().mkpath(place.filesFolder);
        }
        for (const StagedFile& file : files) {
            if (file.here && !file.finalPath.isEmpty()) {
                moves.append({file.chatStaged, file.finalPath});
            }
        }
        // The save last: until it is there, nothing here is a profile.
        moves.append({folder + QStringLiteral("/profile.tox"), dir + name + Core::TOX_EXT});

        // A replace: what the profile of the same ID had is set aside first, and comes back if the swap fails.
        QVector<Move> setAside;
        if (request.replace) {
            QDir().mkpath(old);
            const QStringList kept{dir + name + Core::TOX_EXT,
                                   dir + name + QStringLiteral(".ini"),
                                   dir + name + QStringLiteral(".db"),
                                   dir + name + QStringLiteral(".saved"),
                                   LockLevel::pathOf(dir, name),
                                   dir + QStringLiteral("avatars/") + Profile::avatarFileName(self, self, true),
                                   dir + QStringLiteral("avatars/") + Profile::avatarFileName(self, self, false),
                                   WallpaperPhotos::folderOf(place.photosRoot, publicKey),
                                   WallpaperPhotos::ownerOf(WallpaperPhotos::folderOf(place.photosRoot, publicKey))};
            int index = 0;
            for (const QString& path : kept) {
                if (!QFileInfo::exists(path)) {
                    continue;
                }
                const Move move{path, old + QStringLiteral("/") + QString::number(index++)};
                if (!rename(move.from, move.to)) {
                    putBack(setAside);
                    return refuse(refusal, Code::notWritten, QStringLiteral("set aside"));
                }
                setAside.prepend(move);
            }
        }
        QVector<Move> done;
        for (const Move& move : moves) {
            if (QFileInfo::exists(move.to) || !moveInto(move.from, move.to)) {
                undo(done);
                putBack(setAside);
                return refuse(refusal, Code::notWritten, QStringLiteral("swap"));
            }
            done.prepend(move);
        }
        return true;
    }

    Refusal failure;
    bool lookNewer = false;
    bool filesLeftOut = false;
    int newerMessages = 0;
    /** KHANDAQ (task 31): messages left out at their end, and the default timer of the profile. */
    int autoDeleted = 0;
    qint64 autoDeleteDefault = 0;

private:
    enum class ChatKind
    {
        Person,
        Group,
        Saved,
    };

    struct Chat
    {
        ChatKind kind = ChatKind::Person;
        QString key;
        std::shared_ptr<ChatId> id;
        QString entryId;
        /** The contact's alias or name; ours in a group. */
        QString name;
        QString selfName;
        QHash<QString, QString> memberNames;
        QVector<Air::PinnedMessage> pins;
        qint64 readUpTo = 0;
    };

    struct FriendNote
    {
        QString key;
        QString alias;
        QString note;
    };

    struct StagedFile
    {
        /** Where its bytes are staged for the chats that name it, and where they go then. */
        QString chatStaged;
        QString finalPath;
        /** The copy Saved Messages keeps in its folder, staged there. */
        QString savedStaged;
        bool here = false;

        /** Where the bytes are written as they come; the other place, if any, takes a copy. */
        QString first() const
        {
            return chatStaged.isEmpty() ? savedStaged : chatStaged;
        }
    };

    bool fail(const char* code, const QString& detail)
    {
        stop.code = QLatin1String(code);
        stop.detail = detail;
        return false;
    }

    void queue(const QVector<RawDatabase::Query>& queries)
    {
        pending += queries;
        ++pendingRows;
    }

    bool flush()
    {
        if (pending.isEmpty()) {
            return true;
        }
        if (!database || !database->execNow(pending)) {
            return fail(Code::notWritten, QStringLiteral("rows"));
        }
        pending.clear();
        pendingRows = 0;
        return true;
    }

    void closeDatabase()
    {
        notes.reset();
        autoDeleteBook.reset();
        if (database) {
            database->sync();
            database.reset();
        }
    }

    bool keepPhoto(const Photo& photo)
    {
        if (!writeFile(folder + QStringLiteral("/wallpapers/") + Air::Photo::fileName(photo.id), photo.file)) {
            return false;
        }
        photos.append(photo.id);
        return true;
    }

    /** A photo entry whose picture did not come keeps its id and draws as none (4.6). */
    bool placeWaitingPhotos()
    {
        for (auto it = waitingPhotos.constBegin(); it != waitingPhotos.constEnd(); ++it) {
            document.setChatBackground(it.key(), it.value());
        }
        waitingPhotos.clear();
        return true;
    }

    /**
     * The reactions of a line as the desktop keeps them (Air::EntryMarks::react, as LocalStore::load reads them back):
     * one reaction a person, the last given winning; actors by the hash of their key in lower case, ours by its
     * marker; within the limits of a row.
     */
    Air::EntryMarks marksOf(const QJsonObject& message) const
    {
        Air::EntryMarks marks;
        for (const QJsonValue& value : message.value(QStringLiteral("reactions")).toArray()) {
            const QJsonObject one = value.toObject();
            const QString emoji = one.value(QStringLiteral("e")).toString();
            for (const QJsonValue& actor : one.value(QStringLiteral("by")).toArray()) {
                const QString who = actor.toString();
                marks.react(who == QLatin1String("me") ? Air::ownReactionActor()
                            : who.size() == 64        ? Air::LocalStore::hashedKey(who)
                                                      : who.toLower(),
                            emoji, true);
            }
        }
        return marks;
    }

    bool call(const QJsonObject& message, const QDateTime& time, bool ours)
    {
        const QJsonObject made = message.value(QStringLiteral("call")).toObject();
        const qint64 seconds = static_cast<qint64>(made.value(QStringLiteral("seconds")).toDouble());
        SystemMessage row;
        row.timestamp = time;
        if (made.value(QStringLiteral("answered")).toBool()) {
            row.messageType = SystemMessageType::callEnd;
            row.args = Air::answeredCallArgs(chat.name, seconds, Air::clockText(seconds),
                                             ours ? Air::Caller::Us : Air::Caller::Them);
        } else {
            row.messageType = ours ? SystemMessageType::outgoingCall : SystemMessageType::incomingCall;
            row.args = Air::unansweredCallArgs(chat.name);
        }
        queue(History::restoredSystemQueries(*chat.id, row));
        return true;
    }

    bool note(const QJsonObject& message, const QDateTime& time)
    {
        if (!notes) {
            return fail(Code::notWritten, QStringLiteral("notes"));
        }
        if (!flush()) {
            return false;
        }
        if (message.contains(QStringLiteral("text"))) {
            const QString text = message.value(QStringLiteral("text")).toString();
            const qint64 id = notes->add(time, text);
            if (message.contains(QStringLiteral("edited"))) {
                notes->edit(id, text,
                            QDateTime::fromMSecsSinceEpoch(
                                static_cast<qint64>(message.value(QStringLiteral("edited")).toDouble())));
            }
        } else {
            const QJsonObject file = message.value(QStringLiteral("file")).toObject();
            const QString name = file.value(QStringLiteral("name")).toString();
            const QString sha = file.value(QStringLiteral("sha256")).toString();
            const QString copy = reserveSavedName(sha, name);
            notes->addFile(time, name, copy, static_cast<qint64>(file.value(QStringLiteral("size")).toDouble()),
                           QByteArray::fromHex(file.value(QStringLiteral("id")).toString().toLatin1()));
        }
        if (message.value(QStringLiteral("pinned")).toBool()) {
            chat.pins.append(Air::PinnedMessage(static_cast<qint64>(message.value(QStringLiteral("t")).toDouble()),
                                                self.toString()));
        }
        return true;
    }

    /** The name a file takes in the download folder, as one that came: free there, and among this restore's. */
    QString reserveChatPath(const QString& sha, const QString& name)
    {
        StagedFile& file = files[sha];
        if (!file.finalPath.isEmpty()) {
            return file.finalPath;
        }
        const QString safe = CoreFile::incomingFileName(name.toUtf8());
        file.finalPath = Air::freeFilePath(place.filesFolder, safe, [this](const QString& path) {
            return QFileInfo::exists(path) || takenPaths.contains(path);
        });
        takenPaths.insert(file.finalPath);
        file.chatStaged = folder + QStringLiteral("/files/") + QString::number(++stagedCount);
        return file.finalPath;
    }

    /** The name of the copy Saved Messages keeps of a file, free in its folder. */
    QString reserveSavedName(const QString& sha, const QString& name)
    {
        const QString safe = CoreFile::incomingFileName(name.toUtf8());
        const QString path = Air::freeFilePath(folder + QStringLiteral("/saved"), safe, [this](const QString& one) {
            return QFileInfo::exists(one) || takenPaths.contains(one);
        });
        takenPaths.insert(path);
        if (!sha.isEmpty()) {
            StagedFile& file = files[sha];
            if (file.savedStaged.isEmpty()) {
                file.savedStaged = path;
            } else {
                // A second note of the same file: a copy of its own, as Saved Messages keeps one per note.
                extraCopies.append({file.savedStaged, path});
            }
        }
        return QFileInfo(path).fileName();
    }

    bool writeSettings()
    {
        SettingsSerializer ps(folder + QStringLiteral("/profile.ini"), passkey.get());
        ps.beginGroup(QStringLiteral("Friends"));
        ps.beginWriteArray(QStringLiteral("Friend"), friends.size());
        for (int index = 0; index < friends.size(); ++index) {
            ps.setArrayIndex(index);
            ps.setValue(QStringLiteral("addr"), friends.at(index).key);
            ps.setValue(QStringLiteral("alias"), friends.at(index).alias);
            ps.setValue(QStringLiteral("note"), friends.at(index).note);
        }
        ps.endArray();
        ps.endGroup();
        ps.beginGroup(QStringLiteral("GUI"));
        ps.setValue(QStringLiteral("favoriteChats"), favoriteChats.join(QLatin1Char('\n')));
        ps.setValue(QStringLiteral("pinnedChats"), pinnedChats.join(QLatin1Char('\n')));
        ps.setValue(QStringLiteral("savedUnpinned"), savedUnpinned);
        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 6; PROFILE-BACKUP.md section 6, rule 11): a restored
        // profile is not a new one. Khandaq Community is among its groups when it was there (the save holds them),
        // and it is never joined by itself, so a person who left it is not put back in; and the lift of the mute of
        // the auto-join of 0.2.57 (Air::Community::restoreSound) never takes away a mute for good the backup gave.
        store.setCommunityAutoJoinDone();
        store.setCommunitySoundRestored();
        ps.setValue(QStringLiteral("airLocalStore"), QString::fromUtf8(store.save()));
        ps.endGroup();
        ps.beginGroup(QStringLiteral("Appearance"));
        ps.setValue(QStringLiteral("document"), QString::fromUtf8(document.toJson()));
        ps.endGroup();
        ps.beginGroup(QStringLiteral("Groups"));
        ps.setValue(QStringLiteral("selfNames"), selfNames.store());
        ps.endGroup();
        ps.beginGroup(QStringLiteral("Privacy"));
        ps.setValue(QStringLiteral("hiddenMembers"), hidden.join(QLatin1Char('\n')));
        if (autoDeleteDefault > 0) {
            ps.setValue(QStringLiteral("autoDeleteDefault"), autoDeleteDefault);
        }
        ps.endGroup();
        ps.beginGroup(QStringLiteral("Version"));
        ps.setValue(QStringLiteral("settingsVersion"), Settings::writtenPersonalVersion());
        ps.endGroup();
        ps.save();
        if (!QFileInfo(folder + QStringLiteral("/profile.ini")).isFile()) {
            return fail(Code::notWritten, QStringLiteral("settings"));
        }
        return true;
    }

    void undo(const QVector<Move>& done)
    {
        for (const Move& move : done) {
            if (!rename(move.to, move.from)) {
                qWarning() << "Restore: a file could not be taken back after the swap failed";
            }
        }
    }

    void putBack(const QVector<Move>& setAside)
    {
        for (const Move& move : setAside) {
            if (!rename(move.to, move.from)) {
                qWarning() << "Restore: a file of the profile replaced could not be put back";
            }
        }
    }

    const Place place;
    const Request request;
    const QString folder;
    const std::function<bool(double)> reportProgress;
    const qint64 fileSize;
    /** The moment the ends of messages are judged at: one for the whole restore. */
    const qint64 nowMs;

    ToxPk self;
    QString selfName;
    QString metaName;
    QHash<QString, QString> contactNames;
    std::unique_ptr<ToxEncrypt> passkey;
    std::shared_ptr<RawDatabase> database;
    std::unique_ptr<SavedNotes> notes;
    /** KHANDAQ (task 31): the timers and the ends written into the history restored. */
    std::unique_ptr<AutoDeleteBook> autoDeleteBook;
    QVector<RawDatabase::Query> pending;
    int pendingRows = 0;

    Air::LocalStore store;
    AppearanceDocument document;
    Air::GroupSelfNames selfNames;
    QVector<FriendNote> friends;
    QStringList favoriteChats;
    QStringList pinnedChats;
    QStringList hidden;
    bool savedUnpinned = false;
    bool hasAvatar = false;
    QStringList photos;
    QHash<QString, Air::Wallpaper::Entry> waitingPhotos;

    Chat chat;
    QHash<QString, StagedFile> files;
    QHash<QString, StagedFile>::iterator current = files.end();
    std::unique_ptr<QFile> writing;
    QSet<QString> takenPaths;
    int stagedCount = 0;
    QVector<Move> extraCopies;
};

/** Reads meta and the identity, then stops: what the page of Restore shows. */
class SummaryReader : public ContentVisitor
{
public:
    explicit SummaryReader(Summary* summary_)
        : summary{summary_}
    {
    }

    bool meta(const QJsonObject& meta) override
    {
        summary->madeMs = static_cast<qint64>(meta.value(QStringLiteral("made")).toDouble());
        summary->client = meta.value(QStringLiteral("client")).toString();
        summary->app = meta.value(QStringLiteral("app")).toString();
        summary->name = meta.value(QStringLiteral("name")).toString();
        const QJsonObject counts = meta.value(QStringLiteral("counts")).toObject();
        summary->counts.chats = static_cast<qint64>(counts.value(QStringLiteral("chats")).toDouble());
        summary->counts.messages = static_cast<qint64>(counts.value(QStringLiteral("messages")).toDouble());
        summary->counts.files = static_cast<qint64>(counts.value(QStringLiteral("files")).toDouble());
        summary->counts.fileBytes = static_cast<qint64>(counts.value(QStringLiteral("fileBytes")).toDouble());
        return true;
    }

    bool identity(const QByteArray& save) override
    {
        const ProfileFile::Contents contents = ProfileFile::read(save, QString());
        if (contents.problem != ProfileFile::Contents::Problem::None) {
            stop.code = QLatin1String(Code::damaged);
            stop.detail = QStringLiteral("identity: ") + contents.code;
            return false;
        }
        summary->id = contents.id;
        summary->selfName = contents.name;
        done = true;
        return false;
    }

    bool done = false;

private:
    Summary* const summary;
};

} // namespace

QString Summary::publicKey() const
{
    return id.left(64);
}

Refusal checkHead(const QString& path)
{
    Refusal refusal;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        refuse(&refusal, Code::damaged, QStringLiteral("open"));
        return refusal;
    }
    Header header;
    ProfileBackup::readHeader(file.read(headerSize), &header, &refusal);
    return refusal;
}

Refusal openBackup(const QString& path, const QString& password, Summary* summary)
{
    Refusal refusal;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        refuse(&refusal, Code::damaged, QStringLiteral("open"));
        return refusal;
    }
    summary->fileBytes = file.size();
    FileReader reader(&file);
    SummaryReader visitor(summary);
    if (!reader.readHeader(&refusal) || !reader.unlock(password, &refusal)) {
        return refusal;
    }
    if (!readContent(reader, visitor, &refusal)) {
        // Stopped after the identity, as it was meant to: the rest is read by the restore.
        return visitor.done ? Refusal() : refusal;
    }
    return refusal;
}

Outcome restore(const Place& place, const Request& request, const std::function<bool(double)>& progress)
{
    Outcome outcome;
    QFile file(request.path);
    if (!file.open(QIODevice::ReadOnly)) {
        refuse(&outcome.refusal, Code::damaged, QStringLiteral("open"));
        return outcome;
    }
    // Free space before anything is read (6.3): the file staged whole at most, and a margin.
    const QStorageInfo volume(place.profilesDir);
    outcome.needBytes = file.size() + spareBytes;
    outcome.freeBytes = volume.isValid() ? volume.bytesAvailable() : -1;
    if (outcome.freeBytes >= 0 && outcome.freeBytes < outcome.needBytes) {
        refuse(&outcome.refusal, Code::space);
        return outcome;
    }
    // A staging an end of the app left (a crash, a kill) goes first: one whose lock no running restore holds.
    const QStringList stale = QDir(place.profilesDir)
                                  .entryList({QStringLiteral("restore-*.staging")}, QDir::Dirs | QDir::NoDotAndDotDot);
    for (const QString& name : stale) {
        const QString path = place.profilesDir + name;
        QLockFile held(path + QStringLiteral("/.lock"));
        held.setStaleLockTime(0);
        if (held.tryLock()) {
            held.unlock();
            QDir(path).removeRecursively();
        }
    }
    // The staging folder, in the folder of the profiles: a new name, never a profile's, held while it is staged.
    const QString folder = place.profilesDir + QStringLiteral("restore-")
                           + QUuid::createUuid().toString(QUuid::Id128) + QStringLiteral(".staging");
    QLockFile staging(folder + QStringLiteral("/.lock"));
    staging.setStaleLockTime(0);
    if (!QDir().mkpath(folder) || !staging.tryLock()) {
        QDir(folder).removeRecursively();
        refuse(&outcome.refusal, Code::notWritten, QStringLiteral("staging"));
        return outcome;
    }
    std::unique_ptr<QLockFile> lock;
    if (request.replace && !request.lockPath.isEmpty()) {
        // As Profile::removeFiles: no instance may have the profile open while it is replaced.
        lock.reset(new QLockFile(request.lockPath));
        lock->setStaleLockTime(0);
        if (!lock->tryLock()) {
            QDir(folder).removeRecursively();
            refuse(&outcome.refusal, Code::notWritten, QStringLiteral("in use"));
            return outcome;
        }
    }
    {
        Stager stager(place, request, folder, progress, file.size());
        FileReader reader(&file);
        Refusal refusal;
        const bool read = reader.readHeader(&refusal) && reader.unlock(request.backupPassword, &refusal)
                          && readContent(reader, stager, &refusal) && stager.finish();
        if (!read && !refusal.refused()) {
            refusal = stager.stop;
        }
        if (read) {
            stager.swapIn(folder + QStringLiteral("/old"), &refusal);
        }
        outcome.refusal = refusal;
        outcome.lookNewer = stager.lookNewer;
        outcome.filesLeftOut = stager.filesLeftOut;
        outcome.newerMessages = stager.newerMessages;
        outcome.autoDeleted = stager.autoDeleted;
    }
    // Whatever came of it, the staging goes: what it held is in place, or the profile is as it was.
    staging.unlock();
    QDir(folder).removeRecursively();
    if (outcome.refusal.refused()) {
        qDebug() << "Restore refused:" << outcome.refusal.code << outcome.refusal.detail;
    }
    return outcome;
}

QString profileWithKey(const Place& place, const QStringList& names, const QString& publicKey,
                       const QString& knownName, const QString& knownKey)
{
    const QString key = publicKey.toUpper();
    if (!knownName.isEmpty() && knownKey.toUpper() == key && names.contains(knownName)) {
        return knownName;
    }
    for (const QString& name : names) {
        QFile save(place.profilesDir + name + Core::TOX_EXT);
        if (save.size() > ProfileFile::maxBytes || !save.open(QIODevice::ReadOnly)) {
            continue;
        }
        const QByteArray data = save.readAll();
        if (ToxEncrypt::isEncrypted(data)) {
            continue;
        }
        const ProfileFile::Contents contents = ProfileFile::read(data, QString());
        if (contents.problem == ProfileFile::Contents::Problem::None && contents.id.left(64) == key) {
            return name;
        }
    }
    // A profile with a password: the folder of its wallpapers is named by its key, and its owner file names it.
    QFile owner(WallpaperPhotos::ownerOf(WallpaperPhotos::folderOf(place.photosRoot, key)));
    if (owner.open(QIODevice::ReadOnly)) {
        const QString toxFile = QString::fromUtf8(owner.readAll()).trimmed();
        for (const QString& name : names) {
            if (toxFile == name + Core::TOX_EXT) {
                return name;
            }
        }
    }
    return QString();
}

} // namespace ProfileBackup
