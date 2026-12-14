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

#include "src/core/toxencrypt.h"
#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/model/air/airsounds.h"
#include "src/model/air/airwallpaper.h"
#include "src/model/systemmessage.h"
#include "src/persistence/appearancedocument.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/profile.h"
#include "src/persistence/profilebackuprestore.h"
#include "src/persistence/settingsserializer.h"
#include "src/persistence/wallpaperphotos.h"

#include <QCryptographicHash>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTemporaryDir>
#include <QtEndian>
#include <QtTest/QtTest>

#include <algorithm>

/**
 * KHANDAQ (PRF-02): a backup restored into the profiles of this computer (docs/PROFILE-BACKUP.md sections 6 and
 * 10.2): the backups of tools/profile-backup/profile_backup_vectors.json staged and swapped in, and what the desktop
 * keeps of them read back from the files of the profile: the save under the new password, the history, the settings
 * of the profile with its local store, the appearance, the picture, the files. A refusal, Cancel or a damaged file
 * leaves the folders as they were.
 */
namespace {
using namespace ProfileBackup;

const QString profilePassword = QStringLiteral("Restored 2026 pass");

QJsonObject vectors()
{
    static const QJsonObject loaded = [] {
        // Another computer (the Windows node) names where the vectors are.
        QFile file(qEnvironmentVariable("KHANDAQ_BACKUP_VECTORS", QStringLiteral(KHANDAQ_BACKUP_VECTORS)));
        if (!file.open(QIODevice::ReadOnly)) {
            return QJsonObject();
        }
        return QJsonDocument::fromJson(file.readAll()).object();
    }();
    return loaded;
}

/** Backups the clients' own writers made (tools/profile-backup/made_by_clients.json), with what the reference reads. */
QJsonArray madeByClients()
{
    QFile file(qEnvironmentVariable("KHANDAQ_MADE_BY_CLIENTS", QStringLiteral(KHANDAQ_MADE_BY_CLIENTS)));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonArray();
    }
    return QJsonDocument::fromJson(file.readAll()).object().value(QStringLiteral("backups")).toArray();
}

QByteArray hex(const QJsonValue& value)
{
    return QByteArray::fromHex(value.toString().toLatin1());
}

/** tools/community-hint/community_hint_vectors.json (docs/COMMUNITY-HINT.md). */
QJsonObject communityVectors()
{
    static const QJsonObject loaded = [] {
        QFile file(qEnvironmentVariable("KHANDAQ_COMMUNITY_HINT_VECTORS",
                                        QStringLiteral(KHANDAQ_COMMUNITY_HINT_VECTORS)));
        if (!file.open(QIODevice::ReadOnly)) {
            return QJsonObject();
        }
        return QJsonDocument::fromJson(file.readAll()).object();
    }();
    return loaded;
}

QJsonObject backup(int index)
{
    return vectors().value(QStringLiteral("backups")).toArray().at(index).toObject();
}

QString person(const char* name)
{
    const QJsonValue value = vectors().value(QStringLiteral("people")).toObject().value(QLatin1String(name));
    return value.isObject() ? value.toObject().value(QStringLiteral("public")).toString() : value.toString();
}

QByteArray save()
{
    return hex(vectors().value(QStringLiteral("people")).toObject().value(QStringLiteral("me")).toObject().value(
        QStringLiteral("save")));
}

/** A computer of its own: the profiles, the wallpapers and the download folder in a temporary folder. */
struct Computer
{
    QTemporaryDir root;
    Place place;
    QString backupPath;

    Computer()
    {
        place.profilesDir = root.path() + QStringLiteral("/profiles/");
        place.photosRoot = root.path() + QStringLiteral("/wallpapers");
        place.filesFolder = root.path() + QStringLiteral("/Downloads");
        place.screenLongest = 1920;
        QDir().mkpath(place.profilesDir);
        backupPath = root.path() + QStringLiteral("/backup.kbk");
    }

    void write(const QByteArray& data)
    {
        QFile file(backupPath);
        QVERIFY(file.open(QIODevice::WriteOnly));
        file.write(data);
    }

    Outcome restore(const QString& name, const QString& backupPassword, bool replace = false,
                    const std::function<bool(double)>& progress = nullptr)
    {
        Request request;
        request.path = backupPath;
        request.backupPassword = backupPassword;
        request.profileName = name;
        request.profilePassword = profilePassword;
        request.replace = replace;
        request.nowMs = nowMs;
        return ProfileBackup::restore(place, request, progress);
    }

    /** The moment the restore judges the ends of messages at; 0 for the clock. */
    qint64 nowMs = 0;

    /** Every file and folder under the temporary folder but the backup, by its path there. */
    QStringList everything() const
    {
        QStringList out;
        QDirIterator it(root.path(), QDir::AllEntries | QDir::NoDotAndDotDot | QDir::Hidden,
                        QDirIterator::Subdirectories);
        while (it.hasNext()) {
            const QString path = it.next();
            if (path != backupPath) {
                out.append(path.mid(root.path().size()));
            }
        }
        out.sort();
        return out;
    }
};

struct Row
{
    QString chat;
    QString type;
    qint64 time = 0;
    QString text;
    QByteArray sender;
    QString name;
    QByteArray msgV3;
    bool broken = false;
    QString fileName;
    QString filePath;
    qint64 fileSize = 0;
    int direction = -1;
    int state = -1;
    QByteArray fileId;
    QByteArray fileHash;
    int system = -1;
    QStringList args;
};

QVector<Row> rows(const QString& dbPath, const QString& selfKey = person("me"))
{
    const ToxPk self(QByteArray::fromHex(selfKey.toLatin1()));
    RawDatabase db(dbPath, profilePassword, self.getByteArray());
    QVector<Row> out;
    if (!db.isOpen()) {
        return out;
    }
    db.execNow(RawDatabase::Query(
        QStringLiteral("SELECT chats.uuid, history.message_type, history.timestamp, text_messages.message, "
                       "authors.public_key, aliases.display_name, text_messages.msgv3_id, broken_messages.id, "
                       "file_name, file_path, file_size, file_transfers.direction, file_state, file_restart_id, "
                       "file_hash, system_messages.system_message_type, system_messages.arg1, "
                       "system_messages.arg2, system_messages.arg3, system_messages.arg4 "
                       "FROM history JOIN chats ON chats.id = history.chat_id "
                       "LEFT JOIN text_messages ON history.id = text_messages.id "
                       "LEFT JOIN file_transfers ON history.id = file_transfers.id "
                       "LEFT JOIN system_messages ON history.id = system_messages.id "
                       "LEFT JOIN aliases ON text_messages.sender_alias = aliases.id OR "
                       "file_transfers.sender_alias = aliases.id "
                       "LEFT JOIN authors ON aliases.owner = authors.id "
                       "LEFT JOIN broken_messages ON broken_messages.id = history.id ORDER BY history.id;"),
        [&out](const QVector<QVariant>& row) {
            Row one;
            one.chat = QString::fromLatin1(row[0].toByteArray().toHex()).toUpper();
            one.type = row[1].toString();
            one.time = row[2].toLongLong();
            one.text = QString::fromUtf8(row[3].toByteArray());
            one.sender = row[4].toByteArray();
            one.name = QString::fromUtf8(row[5].toByteArray());
            one.msgV3 = row[6].toByteArray();
            one.broken = !row[7].isNull();
            one.fileName = QString::fromUtf8(row[8].toByteArray());
            one.filePath = QString::fromUtf8(row[9].toByteArray());
            one.fileSize = row[10].toLongLong();
            one.direction = row[11].isNull() ? -1 : row[11].toInt();
            one.state = row[12].isNull() ? -1 : row[12].toInt();
            one.fileId = row[13].toByteArray();
            one.fileHash = row[14].toByteArray();
            one.system = row[15].isNull() ? -1 : row[15].toInt();
            for (int arg = 16; arg < 20; ++arg) {
                one.args.append(QString::fromUtf8(row[arg].toByteArray()));
            }
            out.append(one);
        }));
    return out;
}

struct Note
{
    qint64 time = 0;
    QString text;
    qint64 editedAt = -1;
    QString fileName;
    QString filePath;
};

QVector<Note> notesOf(const QString& dbPath, const QString& selfKey = person("me"))
{
    const ToxPk self(QByteArray::fromHex(selfKey.toLatin1()));
    RawDatabase db(dbPath, profilePassword, self.getByteArray());
    QVector<Note> out;
    db.execNow(RawDatabase::Query(
        QStringLiteral("SELECT timestamp, message, edited_at, file_name, file_path FROM notes ORDER BY id;"),
        [&out](const QVector<QVariant>& row) {
            Note note;
            note.time = row[0].toLongLong();
            note.text = QString::fromUtf8(row[1].toByteArray());
            note.editedAt = row[2].isNull() ? -1 : row[2].toLongLong();
            note.fileName = QString::fromUtf8(row[3].toByteArray());
            note.filePath = QString::fromUtf8(row[4].toByteArray());
            out.append(note);
        }));
    return out;
}

/** The profile's settings file, read with the key of its save as the desktop opens it. */
struct Personal
{
    QHash<QString, QString> aliases;
    QStringList favourites;
    QStringList pins;
    bool savedUnpinned = true;
    QString hidden;
    QString selfNames;
    QByteArray store;
    QByteArray document;
    int version = 0;
};

Personal personalOf(const QString& profilesDir, const QString& name)
{
    QFile tox(profilesDir + name + QStringLiteral(".tox"));
    tox.open(QIODevice::ReadOnly);
    const std::unique_ptr<ToxEncrypt> key = ToxEncrypt::makeToxEncrypt(profilePassword, tox.readAll());
    SettingsSerializer ps(profilesDir + name + QStringLiteral(".ini"), key.get());
    ps.load();
    Personal out;
    ps.beginGroup(QStringLiteral("Friends"));
    const int size = ps.beginReadArray(QStringLiteral("Friend"));
    for (int index = 0; index < size; ++index) {
        ps.setArrayIndex(index);
        out.aliases.insert(ps.value(QStringLiteral("addr")).toString(), ps.value(QStringLiteral("alias")).toString());
    }
    ps.endArray();
    ps.endGroup();
    ps.beginGroup(QStringLiteral("GUI"));
    out.favourites = ps.value(QStringLiteral("favoriteChats")).toString().split(QLatin1Char('\n'));
    out.pins = ps.value(QStringLiteral("pinnedChats")).toString().split(QLatin1Char('\n'));
    out.savedUnpinned = ps.value(QStringLiteral("savedUnpinned")).toBool();
    out.store = ps.value(QStringLiteral("airLocalStore")).toString().toUtf8();
    ps.endGroup();
    ps.beginGroup(QStringLiteral("Appearance"));
    out.document = ps.value(QStringLiteral("document")).toString().toUtf8();
    ps.endGroup();
    ps.beginGroup(QStringLiteral("Groups"));
    out.selfNames = ps.value(QStringLiteral("selfNames")).toString();
    ps.endGroup();
    ps.beginGroup(QStringLiteral("Privacy"));
    out.hidden = ps.value(QStringLiteral("hiddenMembers")).toString();
    ps.endGroup();
    ps.beginGroup(QStringLiteral("Version"));
    out.version = ps.value(QStringLiteral("settingsVersion")).toInt();
    ps.endGroup();
    return out;
}

/** The public key a plain Tox save holds, in upper case: its section of type 1 (nospam, public key, secret key). */
QString publicKeyOf(const QByteArray& save)
{
    int at = 8;
    while (at + 8 <= save.size()) {
        const quint32 length = qFromLittleEndian<quint32>(save.constData() + at);
        const quint16 kind = qFromLittleEndian<quint16>(save.constData() + at + 4);
        if (kind == 1) {
            return QString::fromLatin1(save.mid(at + 8 + 4, 32).toHex()).toUpper();
        }
        at += 8 + static_cast<int>(length);
    }
    return QString();
}

const qint64 t0 = 1765500000000;
} // namespace

class TestProfileBackupRestore : public QObject
{
    Q_OBJECT

private slots:
    void theSummaryNamesWhatTheBackupHolds();
    void theFirstBytesRefuseBeforeThePassword();
    void everythingComesBackAsTheDesktopKeepsIt();
    void filesLeftOutShowAsNotHere();
    void aLookOfANewerVersionIsLeftOutAndTheRestComes();
    void aWrongPasswordChangesNothing();
    void aCutFileChangesNothing();
    void cancelChangesNothing();
    void theProfileOfTheSameIdIsReplaced();
    void notEnoughSpaceIsSaidBeforeAnythingIsRead();
    void aStagingAnEndOfTheAppLeftGoesAtTheNextRestore();
    void aBackupAnotherClientMadeComesBack();
    void aRestoreWritesWhatHadNotEndedAsTheVectorsSay();
    void aRestoredProfileNeverJoinsTheCommunityByItself();
};

void TestProfileBackupRestore::theSummaryNamesWhatTheBackupHolds()
{
    Computer computer;
    computer.write(hex(backup(1).value(QStringLiteral("file"))));
    Summary summary;
    const Refusal refusal = openBackup(computer.backupPath, backup(1).value(QStringLiteral("password")).toString(),
                                       &summary);
    QVERIFY2(!refusal.refused(), qPrintable(refusal.code + QLatin1Char(' ') + refusal.detail));
    QCOMPARE(summary.client, QStringLiteral("ios"));
    QCOMPARE(summary.name, QStringLiteral("Amina"));
    QCOMPARE(summary.counts.chats, qint64{3});
    QCOMPARE(summary.counts.files, qint64{2});
    QCOMPARE(summary.counts.fileBytes, qint64{540});
    QCOMPARE(summary.publicKey(), person("me"));
    QCOMPARE(summary.selfName, QStringLiteral("Amina"));
    QCOMPARE(summary.madeMs, t0 + 3600000);
    Summary wrong;
    QCOMPARE(openBackup(computer.backupPath, QStringLiteral("Sabr 2026 hikmaH"), &wrong).code,
             QString::fromLatin1(Code::wrongPassword));
    // Nothing is written by reading what it holds.
    QCOMPARE(computer.everything(), QStringList{QStringLiteral("/profiles")});
}

void TestProfileBackupRestore::theFirstBytesRefuseBeforeThePassword()
{
    Computer computer;
    computer.write(hex(vectors().value(QStringLiteral("v1")).toObject().value(QStringLiteral("file"))));
    QCOMPARE(checkHead(computer.backupPath).code, QString::fromLatin1(Code::androidV1));
    QByteArray newer = hex(backup(0).value(QStringLiteral("file")));
    newer[7] = 3;
    computer.write(newer);
    QCOMPARE(checkHead(computer.backupPath).code, QString::fromLatin1(Code::newer));
    computer.write(QByteArray::fromHex("89504e470d0a1a0a0000"));
    QCOMPARE(checkHead(computer.backupPath).code, QString::fromLatin1(Code::notBackup));
    computer.write(hex(backup(0).value(QStringLiteral("file"))));
    QVERIFY(!checkHead(computer.backupPath).refused());
}

void TestProfileBackupRestore::everythingComesBackAsTheDesktopKeepsIt()
{
    Computer computer;
    computer.write(hex(backup(1).value(QStringLiteral("file"))));
    const QString name = QStringLiteral("Amina");
    const Outcome outcome = computer.restore(name, backup(1).value(QStringLiteral("password")).toString());
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    QCOMPARE(outcome.newerMessages, 1);
    QVERIFY(!outcome.lookNewer);
    QVERIFY(!outcome.filesLeftOut);
    const QString dir = computer.place.profilesDir;
    const QString bilal = person("bilal");
    const QString group = person("group");
    const QString member = person("member");
    const QString other = person("other");
    const QString me = person("me");

    // The save, under the new password; the backup's opens nothing here.
    QFile tox(dir + name + QStringLiteral(".tox"));
    QVERIFY(tox.open(QIODevice::ReadOnly));
    const QByteArray stored = tox.readAll();
    QVERIFY(ToxEncrypt::isEncrypted(stored));
    QCOMPARE(ToxEncrypt::decryptPass(profilePassword, stored), save());
    QVERIFY(ToxEncrypt::decryptPass(backup(1).value(QStringLiteral("password")).toString(), stored).isEmpty());

    // The history.
    const QVector<Row> all = rows(dir + name + QStringLiteral(".db"));
    QVector<Row> withBilal;
    QVector<Row> inGroup;
    for (const Row& row : all) {
        (row.chat == bilal ? withBilal : inGroup).append(row);
        QVERIFY(row.chat == bilal || row.chat == group);
    }
    // 12 lines of Bilal's chat but the poll of a newer version; 6 of the group.
    QCOMPARE(withBilal.size(), 12);
    QCOMPARE(inGroup.size(), 6);
    QCOMPARE(withBilal.at(0).text, QStringLiteral("Assalamu alaikum"));
    QCOMPARE(withBilal.at(0).sender.toHex().toUpper(), bilal.toLatin1());
    QCOMPARE(withBilal.at(0).time, t0);
    QCOMPARE(withBilal.at(1).sender.toHex().toUpper(), me.toLatin1());
    QCOMPARE(withBilal.at(1).msgV3.size(), 32);
    QVERIFY(withBilal.at(2).text.startsWith(QStringLiteral("[KQ|17|")));
    QCOMPARE(withBilal.at(3).text, QStringLiteral("↪ Forwarded from Yusuf\nThe lesson is at 8"));
    // The photo, here, under its name in the download folder.
    const Row& photo = withBilal.at(4);
    QCOMPARE(photo.type, QStringLiteral("F"));
    QCOMPARE(photo.fileName, QStringLiteral("garden.jpg"));
    QCOMPARE(photo.direction, static_cast<int>(ToxFile::RECEIVING));
    QCOMPARE(photo.state, static_cast<int>(ToxFile::FINISHED));
    QCOMPARE(photo.filePath, computer.place.filesFolder + QStringLiteral("/garden.jpg"));
    QFile photoFile(photo.filePath);
    QVERIFY(photoFile.open(QIODevice::ReadOnly));
    const QByteArray photoBytes = photoFile.readAll();
    QCOMPARE(photoBytes.size(), 320);
    QCOMPARE(QCryptographicHash::hash(photoBytes, QCryptographicHash::Sha256), photo.fileHash);
    QCOMPARE(withBilal.at(5).text, QStringLiteral("Our garden"));
    // The voice message we sent, here too.
    QCOMPARE(withBilal.at(6).direction, static_cast<int>(ToxFile::SENDING));
    QCOMPARE(withBilal.at(6).state, static_cast<int>(ToxFile::FINISHED));
    QVERIFY(QFileInfo(withBilal.at(6).filePath).isFile());
    // The lecture was not on the device that made the backup: theirs, not here.
    QCOMPARE(withBilal.at(7).fileName, QStringLiteral("lecture.pdf"));
    QCOMPARE(withBilal.at(7).state, static_cast<int>(ToxFile::CANCELED));
    QVERIFY(withBilal.at(7).filePath.isEmpty());
    // Two calls.
    QCOMPARE(withBilal.at(8).system, static_cast<int>(SystemMessageType::callEnd));
    QCOMPARE(withBilal.at(8).args.at(2), QStringLiteral("95"));
    QCOMPARE(withBilal.at(9).system, static_cast<int>(SystemMessageType::incomingCall));
    // Not sent yet: failed, with Send again, never queued by itself.
    QCOMPARE(withBilal.at(10).text, QStringLiteral("Not sent yet"));
    QVERIFY(withBilal.at(10).broken);
    QVERIFY(!withBilal.at(1).broken);
    QCOMPARE(withBilal.at(11).text, QStringLiteral("/me waves"));
    // The group: names, our own, the unconfirmed author, its file not here.
    QCOMPARE(inGroup.at(0).name, QStringLiteral("Hafsa"));
    QCOMPARE(inGroup.at(0).sender.toHex().toUpper(), member.toLatin1());
    QCOMPARE(inGroup.at(1).sender.toHex().toUpper(), me.toLatin1());
    QCOMPARE(inGroup.at(1).name, QStringLiteral("Amina S."));
    QCOMPARE(inGroup.at(2).msgV3.left(4), QByteArray("K01U"));
    QCOMPARE(inGroup.at(5).fileName, QStringLiteral("notes.txt"));
    QCOMPARE(inGroup.at(5).state, static_cast<int>(ToxFile::CANCELED));

    // Saved Messages.
    const QVector<Note> notes = notesOf(dir + name + QStringLiteral(".db"));
    QCOMPARE(notes.size(), 2);
    QCOMPARE(notes.at(0).text, QStringLiteral("Passport number is in the drawer"));
    QCOMPARE(notes.at(1).editedAt, t0 + 12000);

    // The profile's own settings, and its local store.
    const Personal personal = personalOf(dir, name);
    QCOMPARE(personal.aliases.value(bilal), QStringLiteral("Bilal (work)"));
    QVERIFY(personal.pins.contains(QStringLiteral("f:") + bilal));
    QVERIFY(!personal.pins.contains(QStringLiteral("c:") + group));
    QVERIFY(personal.favourites.contains(QStringLiteral("f:") + bilal));
    QVERIFY(!personal.savedUnpinned);
    QVERIFY(personal.hidden.split(QLatin1Char('\n')).contains(other));
    QVERIFY(personal.selfNames.contains(QStringLiteral("Amina S.")));
    QCOMPARE(personal.version, 1);
    Air::LocalStore store;
    store.load(personal.store, QDateTime::currentDateTime());
    QCOMPARE(store.blockedKeys(), QStringList{person("stranger")});
    QCOMPARE(store.mutedUntil(bilal), (t0 + 7 * 86400000) / 1000);
    QCOMPARE(store.mutedUntil(group), Air::Sounds::mutedForever);
    QCOMPARE(store.chatSound(bilal), QStringLiteral("chime"));
    QCOMPARE(store.verifiedAt(bilal).toMSecsSinceEpoch(), t0 - 86400000);
    QCOMPARE(store.seenUpTo(bilal), t0 + 60000);
    QCOMPARE(store.newMemberHistoryOwn(QByteArray::fromHex(group.toLatin1())), Air::NewMemberHistory::settingVisible);
    const Air::EntryMarks first = store.entryMarks(Air::textEntryKey(bilal, bilal, t0));
    QCOMPARE(first.reactions.size(), 1);
    QCOMPARE(first.reactions.at(0).actors, QStringList{Air::ownReactionActor()});
    const Air::EntryMarks edited = store.entryMarks(Air::textEntryKey(bilal, me, t0 + 60000));
    QVERIFY(edited.edited);
    QCOMPARE(edited.editedAt, static_cast<quint32>((t0 + 120000) / 1000));
    const Air::EntryMarks forwarded = store.entryMarks(Air::textEntryKey(bilal, bilal, t0 + 62000));
    QCOMPARE(forwarded.reactions.size(), 2);
    // Ours by its marker, a key and a key by its hash as the desktop keeps actors (the hash of the key). Bilal reacted
    // with both, by his key and by its hash: the desktop keeps one reaction a person, the last (EntryMarks::react).
    QCOMPARE(forwarded.reactions.at(0).emoji, QStringLiteral("\u2764\ufe0f"));
    QCOMPARE(forwarded.reactions.at(0).actors, QStringList{Air::ownReactionActor()});
    QCOMPARE(forwarded.reactions.at(1).emoji, QStringLiteral("\U0001F64F"));
    QCOMPARE(forwarded.reactions.at(1).actors, QStringList{Air::LocalStore::hashedKey(bilal)});
    QCOMPARE(store.wireId(Air::textEntryKey(group, member, t0 + 1000)), QByteArray::fromHex("0A1B2C3D"));
    QVERIFY(store.isRelayed(Air::textEntryKey(group, other, t0 + 3000)));
    QCOMPARE(store.privateEntry(Air::textEntryKey(group, member, t0 + 4000)).peerKey, member);
    QVERIFY(store.privateEntry(Air::textEntryKey(group, me, t0 + 5000)).ours);
    QVERIFY(!store.confirmers(Air::textEntryKey(group, me, t0 + 2000)).isEmpty());
    QVERIFY(store.fileReply(Air::fileReplyKey(bilal, withBilal.at(6).fileId, QString()))
                .startsWith(QStringLiteral("[KQ|0|")));
    QCOMPARE(store.pinnedMessages(QStringLiteral("f:") + bilal).size(), 1);
    QCOMPARE(store.pinnedMessages(QStringLiteral("f:") + bilal).at(0).timeMs, t0 + 60000);
    QCOMPARE(store.pinnedMessages(QStringLiteral("c:") + group).at(0).authorKey, member);

    // The appearance: the look, with its photo written again; the chats' wallpapers.
    AppearanceDocument document;
    QVERIFY(document.read(personal.document));
    QCOMPARE(document.themeChoice(), QStringLiteral("sand"));
    const Air::Wallpaper::Entry wallpaper = document.background();
    QCOMPARE(wallpaper.kind, Air::Wallpaper::Kind::Photo);
    const QString photos = WallpaperPhotos::folderOf(computer.place.photosRoot, me);
    QVERIFY(QFileInfo(photos + QStringLiteral("/") + wallpaper.photo + QStringLiteral(".jpg")).isFile());
    const QJsonObject chats = document.chatBackgrounds().toObject();
    const Air::Wallpaper::Entry bilalWallpaper = Air::Wallpaper::read(chats.value(bilal));
    QCOMPARE(bilalWallpaper.kind, Air::Wallpaper::Kind::Photo);
    QVERIFY(bilalWallpaper.photo != QStringLiteral("a1b2c3d4e5f60718"));
    QVERIFY(QFileInfo(photos + QStringLiteral("/") + bilalWallpaper.photo + QStringLiteral(".jpg")).isFile());
    QCOMPARE(Air::Wallpaper::read(chats.value(group)).kind, Air::Wallpaper::Kind::Solid);

    // The picture, encrypted with the profile under the name the desktop gives it.
    const ToxPk self(QByteArray::fromHex(me.toLatin1()));
    QVERIFY(QFileInfo(dir + QStringLiteral("avatars/") + Profile::avatarFileName(self, self, true)).isFile());
    // Nothing of the staging is left.
    for (const QString& path : computer.everything()) {
        QVERIFY2(!path.contains(QStringLiteral(".staging")), qPrintable(path));
    }
}

void TestProfileBackupRestore::filesLeftOutShowAsNotHere()
{
    Computer computer;
    computer.write(hex(backup(4).value(QStringLiteral("file"))));
    const Outcome outcome = computer.restore(QStringLiteral("Amina"), backup(4).value(QStringLiteral("password")).toString());
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    QVERIFY(outcome.filesLeftOut);
    bool sawPhoto = false;
    for (const Row& row : rows(computer.place.profilesDir + QStringLiteral("Amina.db"))) {
        if (row.fileName == QLatin1String("garden.jpg")) {
            sawPhoto = true;
            QCOMPARE(row.state, static_cast<int>(ToxFile::CANCELED));
            QVERIFY(row.filePath.isEmpty());
        }
        if (row.fileName == QLatin1String("a1b2.file.m4a")) {
            // Ours stays sent, without its bytes.
            QCOMPARE(row.state, static_cast<int>(ToxFile::FINISHED));
            QVERIFY(row.filePath.isEmpty());
        }
    }
    QVERIFY(sawPhoto);
    QVERIFY(!QDir(computer.place.filesFolder).exists() || QDir(computer.place.filesFolder).isEmpty());
}

void TestProfileBackupRestore::aLookOfANewerVersionIsLeftOutAndTheRestComes()
{
    Computer computer;
    computer.write(hex(backup(3).value(QStringLiteral("file"))));
    const Outcome outcome = computer.restore(QStringLiteral("Amina"), backup(3).value(QStringLiteral("password")).toString());
    QVERIFY(!outcome.refusal.refused());
    QVERIFY(outcome.lookNewer);
    QCOMPARE(rows(computer.place.profilesDir + QStringLiteral("Amina.db")).size(), 18);
}

void TestProfileBackupRestore::aWrongPasswordChangesNothing()
{
    Computer computer;
    computer.write(hex(backup(1).value(QStringLiteral("file"))));
    const QStringList before = computer.everything();
    const Outcome outcome = computer.restore(QStringLiteral("Amina"), QStringLiteral("Sabr 2026 hikmaH"));
    QCOMPARE(outcome.refusal.code, QString::fromLatin1(Code::wrongPassword));
    QCOMPARE(computer.everything(), before);
}

void TestProfileBackupRestore::aCutFileChangesNothing()
{
    Computer computer;
    const QByteArray whole = hex(backup(1).value(QStringLiteral("file")));
    computer.write(whole.left(whole.size() - 1));
    const QStringList before = computer.everything();
    const Outcome outcome = computer.restore(QStringLiteral("Amina"), backup(1).value(QStringLiteral("password")).toString());
    QCOMPARE(outcome.refusal.code, QString::fromLatin1(Code::damaged));
    QCOMPARE(computer.everything(), before);
}

void TestProfileBackupRestore::cancelChangesNothing()
{
    Computer computer;
    computer.write(hex(backup(1).value(QStringLiteral("file"))));
    const QStringList before = computer.everything();
    int calls = 0;
    const Outcome outcome =
        computer.restore(QStringLiteral("Amina"), backup(1).value(QStringLiteral("password")).toString(), false,
                         [&calls](double) { return ++calls < 3; });
    QCOMPARE(outcome.refusal.code, QString::fromLatin1(Code::cancelled));
    QCOMPARE(computer.everything(), before);
}

void TestProfileBackupRestore::theProfileOfTheSameIdIsReplaced()
{
    Computer computer;
    const QString dir = computer.place.profilesDir;
    // A profile of the same ID without a password, with files of its own.
    for (const auto& file : {std::make_pair(QStringLiteral("Old.tox"), save()),
                             std::make_pair(QStringLiteral("Old.ini"), QByteArray("old settings")),
                             std::make_pair(QStringLiteral("Old.db"), QByteArray("old history"))}) {
        QFile out(dir + file.first);
        QVERIFY(out.open(QIODevice::WriteOnly));
        out.write(file.second);
    }
    const QStringList names{QStringLiteral("Other"), QStringLiteral("Old")};
    QCOMPARE(profileWithKey(computer.place, names, person("me")), QStringLiteral("Old"));
    QCOMPARE(profileWithKey(computer.place, names, person("bilal")), QString());
    QCOMPARE(profileWithKey(computer.place, names, person("bilal"), QStringLiteral("Other"), person("bilal")),
             QStringLiteral("Other"));
    computer.write(hex(backup(0).value(QStringLiteral("file"))));
    const Outcome outcome =
        computer.restore(QStringLiteral("Old"), backup(0).value(QStringLiteral("password")).toString(), true);
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    QFile tox(dir + QStringLiteral("Old.tox"));
    QVERIFY(tox.open(QIODevice::ReadOnly));
    QCOMPARE(ToxEncrypt::decryptPass(profilePassword, tox.readAll()), save());
    QFile db(dir + QStringLiteral("Old.db"));
    QVERIFY(db.open(QIODevice::ReadOnly));
    QVERIFY(db.readAll() != QByteArray("old history"));
    // One profile of that ID, no second beside it, and nothing of the old one left.
    QStringList saves = QDir(dir).entryList({QStringLiteral("*.tox")}, QDir::Files);
    QCOMPARE(saves, QStringList{QStringLiteral("Old.tox")});
    for (const QString& path : computer.everything()) {
        QVERIFY2(!path.contains(QStringLiteral(".staging")), qPrintable(path));
    }
}

void TestProfileBackupRestore::notEnoughSpaceIsSaidBeforeAnythingIsRead()
{
    Computer computer;
    // A file larger than the free space of any disk this runs on: its size only, no bytes.
    QFile big(computer.backupPath);
    QVERIFY(big.open(QIODevice::WriteOnly));
    QVERIFY(big.resize(qint64{1} << 50) || true);
    big.close();
    if (QFileInfo(computer.backupPath).size() < (qint64{1} << 50)) {
        QSKIP("the file system of the test does not take a sparse file of 1 PiB");
    }
    const Outcome outcome = computer.restore(QStringLiteral("Amina"), QStringLiteral("x"));
    QCOMPARE(outcome.refusal.code, QString::fromLatin1(Code::space));
    QVERIFY(outcome.needBytes > outcome.freeBytes);
    QCOMPARE(computer.everything(), QStringList{QStringLiteral("/profiles")});
}

void TestProfileBackupRestore::aStagingAnEndOfTheAppLeftGoesAtTheNextRestore()
{
    Computer computer;
    // What a killed restore leaves: a staging folder whose lock nobody holds.
    const QString left = computer.place.profilesDir + QStringLiteral("restore-0123.staging");
    QVERIFY(QDir().mkpath(left + QStringLiteral("/files")));
    QFile staged(left + QStringLiteral("/files/1"));
    QVERIFY(staged.open(QIODevice::WriteOnly));
    staged.write("a file of a restore cut short");
    staged.close();
    computer.write(hex(backup(0).value(QStringLiteral("file"))));
    const Outcome outcome = computer.restore(QStringLiteral("Amina"), QStringLiteral("Sabr 2026 hikmaH"));
    QCOMPARE(outcome.refusal.code, QString::fromLatin1(Code::wrongPassword));
    QVERIFY(!QFileInfo::exists(left));
    for (const QString& path : computer.everything()) {
        QVERIFY2(!path.contains(QStringLiteral(".staging")), qPrintable(path));
    }
}

/**
 * The backups other clients' own writers made (made_by_clients.json: iOS's Export profile by hand and its writer in
 * a test, Android's writer in a test and its Export profile by hand) come back here: the same identity and so the
 * same ID, every line of every chat, a text not sent as one that failed (Send again), every file the backup holds in
 * the download folder with its bytes, one it does not hold as not here. The desktop's own backup there is for the
 * other clients.
 */
void TestProfileBackupRestore::aBackupAnotherClientMadeComesBack()
{
    const QJsonArray backups = madeByClients();
    QSet<QString> clients;
    int others = 0;
    int unsent = 0;
    for (int index = 0; index < backups.size(); ++index) {
        const QJsonObject made = backups.at(index).toObject();
        const QString client = made.value(QStringLiteral("client")).toString();
        clients.insert(client);
        if (client == QStringLiteral("desktop")) {
            continue;
        }
        ++others;
        const QString which = made.value(QStringLiteral("case")).toString();
        const QJsonObject reads = made.value(QStringLiteral("reads")).toObject();
        const QString self = made.value(QStringLiteral("public")).toString();
        Computer computer;
        computer.write(hex(made.value(QStringLiteral("file"))));
        const QString name = QStringLiteral("Made %1").arg(index);
        const Outcome outcome = computer.restore(name, made.value(QStringLiteral("password")).toString());
        QVERIFY2(!outcome.refusal.refused(),
                 qPrintable(which + QLatin1Char(' ') + outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
        QCOMPARE(outcome.newerMessages, 0);
        const QString dir = computer.place.profilesDir;

        // The identity as it was made: the same save, the same ID.
        QFile tox(dir + name + QStringLiteral(".tox"));
        QVERIFY(tox.open(QIODevice::ReadOnly));
        const QByteArray save = ToxEncrypt::decryptPass(profilePassword, tox.readAll());
        QCOMPARE(QString::fromLatin1(QCryptographicHash::hash(save, QCryptographicHash::Sha256).toHex()),
                 reads.value(QStringLiteral("identitySha256")).toString());
        QCOMPARE(publicKeyOf(save), self);

        const QVector<Row> all = rows(dir + name + QStringLiteral(".db"), self);
        const QVector<Note> notes = notesOf(dir + name + QStringLiteral(".db"), self);
        for (const QJsonValue& chatValue : reads.value(QStringLiteral("chats")).toArray()) {
            const QJsonObject chat = chatValue.toObject();
            const QJsonObject header = chat.value(QStringLiteral("header")).toObject();
            const QJsonArray lines = chat.value(QStringLiteral("messages")).toArray();
            if (header.value(QStringLiteral("chat")).toString() == QStringLiteral("saved")) {
                QCOMPARE(notes.size(), lines.size());
                for (int at = 0; at < lines.size(); ++at) {
                    QCOMPARE(notes.at(at).text, lines.at(at).toObject().value(QStringLiteral("text")).toString());
                }
                continue;
            }
            const QString key = header.value(QStringLiteral("key")).toString();
            QVector<Row> here;
            for (const Row& row : all) {
                if (row.chat == key) {
                    here.append(row);
                }
            }
            QVERIFY2(here.size() == lines.size(), qPrintable(QStringLiteral("%1, %2: %3 rows for %4 lines")
                                                             .arg(which, key.left(8))
                                                             .arg(here.size())
                                                             .arg(lines.size())));
            for (int at = 0; at < lines.size(); ++at) {
                const QJsonObject line = lines.at(at).toObject();
                const Row& row = here.at(at);
                QCOMPARE(row.time, static_cast<qint64>(line.value(QStringLiteral("t")).toDouble()));
                if (line.contains(QStringLiteral("text"))) {
                    // The words as they came, a "/me" line with the prefix the desktop keeps it with.
                    const QString words = line.value(QStringLiteral("text")).toString();
                    QCOMPARE(row.text, line.value(QStringLiteral("action")).toBool() ? QStringLiteral("/me ") + words
                                                                                      : words);
                }
                if (line.value(QStringLiteral("state")).toString() == QStringLiteral("unsent")) {
                    QVERIFY(row.broken);
                    ++unsent;
                } else {
                    QVERIFY(!row.broken);
                }
                const QJsonObject file = line.value(QStringLiteral("file")).toObject();
                if (file.isEmpty()) {
                    continue;
                }
                QCOMPARE(row.fileName, file.value(QStringLiteral("name")).toString());
                const QString sha = file.value(QStringLiteral("sha256")).toString();
                if (sha.isEmpty() || !reads.value(QStringLiteral("files")).toObject().contains(sha)) {
                    // Not in the backup: not here.
                    QCOMPARE(row.state, static_cast<int>(ToxFile::CANCELED));
                    QVERIFY(row.filePath.isEmpty());
                    continue;
                }
                QCOMPARE(row.state, static_cast<int>(ToxFile::FINISHED));
                QFile bytes(row.filePath);
                QVERIFY2(bytes.open(QIODevice::ReadOnly), qPrintable(row.filePath));
                QCOMPARE(QString::fromLatin1(QCryptographicHash::hash(bytes.readAll(), QCryptographicHash::Sha256)
                                                 .toHex())
                             .toUpper(),
                         sha);
            }
        }
    }
    // iOS's two and Android's two (its writer in a test and its Export profile by hand), each
    // but iOS's writer with its text not sent.
    QCOMPARE(clients, (QSet<QString>{QStringLiteral("ios"), QStringLiteral("android"), QStringLiteral("desktop")}));
    QCOMPARE(others, 4);
    QCOMPARE(unsent, 3);
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the auto-delete backup of the vectors restored at their
 * moment: no message whose end had passed by then (a call too, one ending at that very millisecond too), counted;
 * the others written, each with its end kept; Saved Messages with all of theirs.
 */
void TestProfileBackupRestore::aRestoreWritesWhatHadNotEndedAsTheVectorsSay()
{
    const QJsonObject whole =
        vectors().value(QStringLiteral("autoDelete")).toObject().value(QStringLiteral("backup")).toObject();
    Computer computer;
    computer.write(hex(whole.value(QStringLiteral("file"))));
    computer.nowMs = static_cast<qint64>(whole.value(QStringLiteral("now")).toDouble());
    const QString name = QStringLiteral("Amina");
    const Outcome outcome = computer.restore(name, whole.value(QStringLiteral("password")).toString());
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    QCOMPARE(outcome.autoDeleted, whole.value(QStringLiteral("autoDeleted")).toInt());
    QCOMPARE(outcome.autoDeleted, 3);

    const QString db = computer.place.profilesDir + name + QStringLiteral(".db");
    const QJsonArray written = whole.value(QStringLiteral("written")).toArray();
    const QJsonArray chats = whole.value(QStringLiteral("reads")).toObject().value(QStringLiteral("chats")).toArray();
    QCOMPARE(written.size(), 3);
    QList<qint64> wantEnds;
    for (int index = 0; index < 2; ++index) {
        const QString key = chats.at(index).toObject().value(QStringLiteral("header")).toObject().value(
            QStringLiteral("key")).toString();
        QList<qint64> times;
        for (const Row& row : rows(db)) {
            if (row.chat == key && row.system < 0) {
                times.append(row.time);
            }
        }
        QList<qint64> want;
        for (const QJsonValue& time : written.at(index).toArray()) {
            want.append(static_cast<qint64>(time.toDouble()));
        }
        QCOMPARE(times, want);
        for (const QJsonValue& message : chats.at(index).toObject().value(QStringLiteral("messages")).toArray()) {
            const qint64 expires = static_cast<qint64>(message.toObject().value(QStringLiteral("expires")).toDouble());
            if (expires > computer.nowMs) {
                wantEnds.append(expires);
            }
        }
    }
    QList<qint64> notes;
    for (const Note& note : notesOf(db)) {
        notes.append(note.time);
    }
    QList<qint64> wantNotes;
    for (const QJsonValue& time : written.at(2).toArray()) {
        wantNotes.append(static_cast<qint64>(time.toDouble()));
    }
    QCOMPARE(notes, wantNotes);

    // Each message written with an end keeps it.
    const ToxPk self(QByteArray::fromHex(person("me").toLatin1()));
    RawDatabase database(db, profilePassword, self.getByteArray());
    QVERIFY(database.isOpen());
    QList<qint64> ends;
    database.execNow(RawDatabase::Query(QStringLiteral("SELECT expires FROM auto_delete_end ORDER BY expires;"),
                                        [&ends](const QVector<QVariant>& row) { ends.append(row[0].toLongLong()); }));
    std::sort(wantEnds.begin(), wantEnds.end());
    QCOMPARE(ends, wantEnds);
    QCOMPARE(ends.size(), 4);
}

QTEST_GUILESS_MAIN(TestProfileBackupRestore)
/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 6; PROFILE-BACKUP.md section 6, rule 11): a restored profile is
 * not a new one. The backup of the identity alone holds no group: before this the restore left the Community's marks
 * unset, and the first connection joined the Community by itself, also for a person who had left it.
 */
void TestProfileBackupRestore::aRestoredProfileNeverJoinsTheCommunityByItself()
{
    const QJsonArray cases = communityVectors().value(QStringLiteral("restore")).toArray();
    QCOMPARE(cases.size(), 2);
    const QJsonObject plain = cases.at(0).toObject();
    QVERIFY(!plain.value(QStringLiteral("backupHintSeen")).toBool());
    const QJsonObject marks = plain.value(QStringLiteral("marks")).toObject();
    QCOMPARE(marks.keys(), (QStringList{QStringLiteral("autoJoinDone"), QStringLiteral("soundRestored")}));

    Computer computer;
    computer.write(hex(backup(0).value(QStringLiteral("file"))));
    const QString name = QStringLiteral("Amina");
    const Outcome outcome = computer.restore(name, backup(0).value(QStringLiteral("password")).toString());
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    Air::LocalStore store;
    store.load(personalOf(computer.place.profilesDir, name).store, QDateTime::currentDateTime());
    QCOMPARE(store.communityAutoJoinDone(), marks.value(QStringLiteral("autoJoinDone")).toBool());
    QCOMPARE(store.communitySoundRestored(), marks.value(QStringLiteral("soundRestored")).toBool());
    QVERIFY(!store.communityLeft());
    // Connected, the Community not in the save: never joined by itself.
    QVERIFY(!Air::Community::shouldAutoJoin(true, store.communityAutoJoinDone(), store.communityLeft(), false));
    int joins = 0;
    QVERIFY(!Air::Community::autoJoin(store, true, false, [&joins] {
        ++joins;
        return true;
    }));
    QCOMPARE(joins, 0);
    // A Community muted for good comes back muted (everythingComesBackAsTheDesktopKeepsIt: a group's mute for good),
    // and the lift of 0.2.60 that runs at the profile's start (AirLocal) leaves it so.
    const QString community = QString::fromLatin1(Air::Community::chatIdHex);
    store.setMutedUntil(Air::Sounds::mutedForever, community);
    QVERIFY(!Air::Community::restoreSound(store));
    QCOMPARE(store.mutedUntil(community), Air::Sounds::mutedForever);
}

#include "profilebackuprestore_test.moc"
