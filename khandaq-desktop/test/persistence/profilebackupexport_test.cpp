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
#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/airlocalstore.h"
#include "src/persistence/appearancedocument.h"
#include "src/persistence/autodeletebook.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/profilebackupexport.h"
#include "src/persistence/profilebackuprestore.h"
#include "src/persistence/settingsserializer.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTemporaryDir>
#include <QtTest/QtTest>

/**
 * KHANDAQ (PRF-02): a backup made on the desktop (docs/PROFILE-BACKUP.md section 7): what a snapshot of a profile
 * holds sealed into a version 2 file that every reader takes, the files hashed and counted first, each once, those
 * not here left without their hash, one that changes while it is sealed failing the backup, Cancel leaving nothing;
 * and the file restored on the desktop again. KHANDAQ_BACKUP_EXPORT_TO, when set, keeps a copy of the file written
 * for the reference to read (tools/profile-backup/profile_backup.py --show); KHANDAQ_BACKUP_OUT keeps the backup made
 * for the other clients (aBackupForTheOtherClients, tools/profile-backup/made_by_clients.json).
 */
namespace {
using namespace ProfileBackup;

const QString password = QStringLiteral("Export 2026 test");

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

QString person(const char* name)
{
    const QJsonValue value = vectors().value(QStringLiteral("people")).toObject().value(QLatin1String(name));
    return value.isObject() ? value.toObject().value(QStringLiteral("public")).toString() : value.toString();
}

QByteArray save()
{
    return QByteArray::fromHex(vectors()
                                   .value(QStringLiteral("people"))
                                   .toObject()
                                   .value(QStringLiteral("me"))
                                   .toObject()
                                   .value(QStringLiteral("save"))
                                   .toString()
                                   .toLatin1());
}

void writeBytes(const QString& path, const QByteArray& data)
{
    QFile file(path);
    QVERIFY(file.open(QIODevice::WriteOnly | QIODevice::Truncate));
    file.write(data);
}

QString sha(const QByteArray& data)
{
    return QString::fromLatin1(QCryptographicHash::hash(data, QCryptographicHash::Sha256).toHex()).toUpper();
}

const qint64 t0 = 1765500000000;

/** A profile of three chats: a person (a photo named twice, a file not here), a group, Saved Messages with a file. */
struct Fixture
{
    QTemporaryDir root;
    Snapshot snapshot;
    QString photo;
    QString saved;
    QByteArray photoBytes = QByteArray(150000, 'p') + QByteArray("end of the photo");
    QByteArray savedBytes = QByteArray("a note kept as a file");

    Fixture()
    {
        photo = root.path() + QStringLiteral("/garden.jpg");
        saved = root.path() + QStringLiteral("/kept.txt");
        writeBytes(photo, photoBytes);
        writeBytes(saved, savedBytes);
        snapshot.name = QStringLiteral("Amina");
        snapshot.app = QStringLiteral("0.2.109");
        snapshot.madeMs = t0 + 3600000;
        snapshot.save = save();
        snapshot.profile = QJsonObject{{QStringLiteral("blocked"), QJsonArray{person("stranger")}}};
        snapshot.document = AppearanceDocument().json();
        const QString bilal = person("bilal");
        ExportChat withBilal;
        withBilal.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("person")},
                                       {QStringLiteral("key"), bilal},
                                       {QStringLiteral("alias"), QStringLiteral("Bilal (work)")},
                                       {QStringLiteral("pinned"), true}};
        withBilal.lines.append(QJsonObject{{QStringLiteral("t"), double(t0)},
                                           {QStringLiteral("from"), QStringLiteral("me")},
                                           {QStringLiteral("text"), QStringLiteral("Assalamu alaikum")},
                                           {QStringLiteral("state"), QStringLiteral("read")}});
        withBilal.lines.append(fileLine(t0 + 1000, bilal, QStringLiteral("garden.jpg"), photoBytes.size(), 1));
        withBilal.lines.append(fileLine(t0 + 2000, bilal, QStringLiteral("again.jpg"), photoBytes.size(), 2));
        withBilal.lines.append(fileLine(t0 + 3000, bilal, QStringLiteral("gone.pdf"), 100, 3));
        snapshot.chats.append(withBilal);
        ExportChat group;
        group.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("group")},
                                   {QStringLiteral("key"), person("group")},
                                   {QStringLiteral("name"), QStringLiteral("Study circle")}};
        group.lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 4000)},
                                       {QStringLiteral("from"), person("member")},
                                       {QStringLiteral("name"), QStringLiteral("Hafsa")},
                                       {QStringLiteral("text"), QStringLiteral("Today: Surah Al-Kahf")},
                                       {QStringLiteral("gid"), QStringLiteral("0A1B2C3D")}});
        snapshot.chats.append(group);
        ExportChat notes;
        notes.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("saved")}, {QStringLiteral("pinned"), true}};
        notes.lines.append(fileLine(t0 + 5000, QStringLiteral("me"), QStringLiteral("kept.txt"), savedBytes.size(), 4));
        snapshot.chats.append(notes);
        snapshot.files.append(FileRef(0, 1, photo, photoBytes.size()));
        snapshot.files.append(FileRef(0, 2, photo, photoBytes.size()));
        snapshot.files.append(FileRef(0, 3, root.path() + QStringLiteral("/gone.pdf"), 100));
        snapshot.files.append(FileRef(2, 0, saved, savedBytes.size()));
    }

    static QJsonObject fileLine(qint64 t, const QString& from, const QString& name, qint64 size, int id)
    {
        return QJsonObject{{QStringLiteral("t"), double(t)},
                           {QStringLiteral("from"), from},
                           {QStringLiteral("file"),
                            QJsonObject{{QStringLiteral("name"), name},
                                        {QStringLiteral("size"), double(size)},
                                        {QStringLiteral("id"), QString(64, QLatin1Char('0' + id))}}}};
    }

    Made write(QBuffer* out, const Choice& choice, const std::function<bool(double)>& progress = nullptr)
    {
        out->open(QIODevice::WriteOnly);
        // The cost of the cases: a backup of the app takes the writer's own (3 passes, 64 MiB).
        return ProfileBackup::write(snapshot, choice, out, password, progress, QByteArray(16, 's'),
                                    QByteArray(16, 'p'), 1, 8);
    }
};

/** A member's key as the desktop keeps the actors of reactions it cannot make keys again: by its hash (4.7). */
QString hashedKey(const QString& key)
{
    const QByteArray digest = QCryptographicHash::hash(key.toUpper().toUtf8(), QCryptographicHash::Sha256);
    return QString::fromLatin1(digest.left(16).toHex()).toUpper();
}

/**
 * KHANDAQ (PRF-02, 10.4 step 4): a profile laid out as gather lays out the desktop's (linesOf, by its keys): a person
 * with a note and a check of their key, a reaction of ours, an edit, a photo of ours pinned, a call, a "/me" line and
 * a text not sent; a group with a member hidden, a reaction by a member the group no longer knows (by the hash of the
 * key), ours delivered, a private line and a synced line not confirmed; Saved Messages with a note and a file.
 */
struct ForOtherClients
{
    QTemporaryDir root;
    Snapshot snapshot;
    QByteArray photoBytes = QByteArray(12000, 'g') + QByteArray("end of the garden");
    QByteArray keptBytes = QByteArray("a list kept as a file");

    ForOtherClients()
    {
        const QString photo = root.path() + QStringLiteral("/garden.jpg");
        const QString kept = root.path() + QStringLiteral("/kept.txt");
        writeBytes(photo, photoBytes);
        writeBytes(kept, keptBytes);
        const QString bilal = person("bilal");
        const QString member = person("member");
        const QString other = person("other");
        snapshot.name = QStringLiteral("Amina");
        snapshot.app = QStringLiteral("0.2.110");
        snapshot.madeMs = t0 + 3600000;
        snapshot.save = save();
        snapshot.profile = QJsonObject{{QStringLiteral("blocked"), QJsonArray{person("stranger")}}};
        snapshot.document = AppearanceDocument().json();
        ExportChat withBilal;
        withBilal.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("person")},
                                       {QStringLiteral("key"), bilal},
                                       {QStringLiteral("alias"), QStringLiteral("Bilal (work)")},
                                       {QStringLiteral("note"), QStringLiteral("Met at the Friday class")},
                                       {QStringLiteral("verified"), double(t0 - 86400000)},
                                       {QStringLiteral("pinned"), true}};
        withBilal.lines.append(QJsonObject{
            {QStringLiteral("t"), double(t0)},
            {QStringLiteral("from"), bilal},
            {QStringLiteral("text"), QStringLiteral("Assalamu alaikum")},
            {QStringLiteral("reactions"),
             QJsonArray{QJsonObject{{QStringLiteral("e"), QStringLiteral("\u2764\uFE0F")},
                                    {QStringLiteral("by"), QJsonArray{QStringLiteral("me")}}}}}});
        withBilal.lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 60000)},
                                           {QStringLiteral("from"), QStringLiteral("me")},
                                           {QStringLiteral("text"),
                                            QStringLiteral("Wa alaikum assalam, see you at five")},
                                           {QStringLiteral("v3"), QString(64, QLatin1Char('A'))},
                                           {QStringLiteral("state"), QStringLiteral("read")},
                                           {QStringLiteral("edited"), double(t0 + 120000)}});
        QJsonObject photoLine = fileLine(t0 + 180000, QStringLiteral("me"), QStringLiteral("garden.jpg"),
                                         photoBytes.size(), 5);
        photoLine.insert(QStringLiteral("state"), QStringLiteral("delivered"));
        photoLine.insert(QStringLiteral("pinned"), true);
        withBilal.lines.append(photoLine);
        withBilal.lines.append(QJsonObject{
            {QStringLiteral("t"), double(t0 + 240000)},
            {QStringLiteral("from"), bilal},
            {QStringLiteral("call"),
             QJsonObject{{QStringLiteral("seconds"), 95.0}, {QStringLiteral("answered"), true}}}});
        withBilal.lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 300000)},
                                           {QStringLiteral("from"), bilal},
                                           {QStringLiteral("text"), QStringLiteral("waves from the car park")},
                                           {QStringLiteral("action"), true}});
        withBilal.lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 400000)},
                                           {QStringLiteral("from"), QStringLiteral("me")},
                                           {QStringLiteral("text"), QStringLiteral("On my way")},
                                           {QStringLiteral("state"), QStringLiteral("unsent")}});
        snapshot.chats.append(withBilal);
        ExportChat group;
        group.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("group")},
                                   {QStringLiteral("key"), person("group")},
                                   {QStringLiteral("name"), QStringLiteral("Study circle")},
                                   {QStringLiteral("hidden"), QJsonArray{person("stranger")}},
                                   {QStringLiteral("muted"), -1}};
        group.lines.append(QJsonObject{
            {QStringLiteral("t"), double(t0 + 500000)},
            {QStringLiteral("from"), member},
            {QStringLiteral("name"), QStringLiteral("Hafsa")},
            {QStringLiteral("text"), QStringLiteral("Today: Surah Al-Kahf")},
            {QStringLiteral("gid"), QStringLiteral("0A1B2C3D")},
            {QStringLiteral("reactions"),
             QJsonArray{QJsonObject{{QStringLiteral("e"), QStringLiteral("\U0001F44D")},
                                    {QStringLiteral("by"), QJsonArray{QStringLiteral("me"), hashedKey(other)}}}}}});
        group.lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 560000)},
                                       {QStringLiteral("from"), QStringLiteral("me")},
                                       {QStringLiteral("text"), QStringLiteral("I bring the dates")},
                                       {QStringLiteral("gid"), QStringLiteral("4E5F6A7B")},
                                       {QStringLiteral("state"), QStringLiteral("delivered")}});
        group.lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 600000)},
                                       {QStringLiteral("from"), other},
                                       {QStringLiteral("name"), QStringLiteral("Yusuf")},
                                       {QStringLiteral("text"), QStringLiteral("Can you bring my book?")},
                                       {QStringLiteral("private"), other}});
        group.lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 620000)},
                                       {QStringLiteral("from"), member},
                                       {QStringLiteral("name"), QStringLiteral("Hafsa")},
                                       {QStringLiteral("text"), QStringLiteral("Last week: Surah Maryam")},
                                       {QStringLiteral("gid"), QStringLiteral("0A1B2C3C")},
                                       {QStringLiteral("synced"), true},
                                       {QStringLiteral("unconfirmed"), true}});
        snapshot.chats.append(group);
        ExportChat notes;
        notes.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("saved")}, {QStringLiteral("pinned"), true}};
        notes.lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 700000)},
                                       {QStringLiteral("from"), QStringLiteral("me")},
                                       {QStringLiteral("text"), QStringLiteral("milk, dates")}});
        notes.lines.append(
            fileLine(t0 + 710000, QStringLiteral("me"), QStringLiteral("kept.txt"), keptBytes.size(), 6));
        snapshot.chats.append(notes);
        snapshot.files.append(FileRef(0, 2, photo, photoBytes.size()));
        snapshot.files.append(FileRef(2, 1, kept, keptBytes.size()));
    }

    static QJsonObject fileLine(qint64 t, const QString& from, const QString& name, qint64 size, int id)
    {
        return Fixture::fileLine(t, from, name, size, id);
    }
};

/** What the content holds, read back by every rule. */
class Collected : public ContentVisitor
{
public:
    bool meta(const QJsonObject& value) override
    {
        metaObject = value;
        return true;
    }
    bool identity(const QByteArray& value) override
    {
        identityBytes = value;
        return true;
    }
    bool chatHeader(const QJsonObject& header) override
    {
        headers.append(header);
        return true;
    }
    bool message(const QJsonObject& value) override
    {
        messages.append(value);
        return true;
    }
    bool fileStart(const QString& digest, qint64 size) override
    {
        files.insert(digest, size);
        return true;
    }

    QJsonObject metaObject;
    QByteArray identityBytes;
    QVector<QJsonObject> headers;
    QVector<QJsonObject> messages;
    QHash<QString, qint64> files;
};

Refusal readBack(const QByteArray& file, Collected* collected)
{
    QBuffer buffer;
    buffer.setData(file);
    buffer.open(QIODevice::ReadOnly);
    FileReader reader(&buffer);
    Refusal refusal;
    if (reader.readHeader(&refusal) && reader.unlock(password, &refusal)) {
        readContent(reader, *collected, &refusal);
    }
    return refusal;
}
} // namespace

class TestProfileBackupExport : public QObject
{
    Q_OBJECT

private slots:
    void aBackupHoldsTheProfileAndEachFileOnce();
    void withoutFilesTheHistoryStillNamesThem();
    void aFileThatChangesWhileItIsSealedFailsTheBackup();
    void cancelStopsTheBackup();
    void aBackupMadeHereRestoresHere();
    void theNameOfABackupIsItsDate();
    void aBackupForTheOtherClients();
    void autoDeleteComesBackAndWhatEndedDoesNot();
    void gotItOnTheCommunityCardGoesWithTheBackup();
    void theTimeAFileOfAMemberSaidGoesWithTheBackup();
    void theTimeATextOfAMemberWasWrittenGoesWithTheBackup();
};

void TestProfileBackupExport::aBackupHoldsTheProfileAndEachFileOnce()
{
    Fixture fixture;
    QBuffer out;
    const Made made = fixture.write(&out, Choice());
    QVERIFY2(!made.refusal.refused(), qPrintable(made.refusal.code + QLatin1Char(' ') + made.refusal.detail));
    QCOMPARE(made.fileBytes, static_cast<qint64>(out.data().size()));
    const QByteArray path = qgetenv("KHANDAQ_BACKUP_EXPORT_TO");
    if (!path.isEmpty()) {
        writeBytes(QString::fromLocal8Bit(path), out.data());
    }
    Collected collected;
    const Refusal refusal = readBack(out.data(), &collected);
    QVERIFY2(!refusal.refused(), qPrintable(refusal.code + QLatin1Char(' ') + refusal.detail));
    QCOMPARE(collected.metaObject.value(QStringLiteral("client")).toString(), QStringLiteral("desktop"));
    QCOMPARE(collected.metaObject.value(QStringLiteral("app")).toString(), QStringLiteral("0.2.109"));
    QCOMPARE(collected.metaObject.value(QStringLiteral("name")).toString(), QStringLiteral("Amina"));
    QCOMPARE(collected.identityBytes, save());
    QCOMPARE(collected.headers.size(), 3);
    QCOMPARE(collected.messages.size(), 6);
    // The photo named twice is in the backup once; the file not here is named without its hash.
    QCOMPARE(collected.files.size(), 2);
    QCOMPARE(collected.files.value(sha(fixture.photoBytes)), static_cast<qint64>(fixture.photoBytes.size()));
    QCOMPARE(collected.files.value(sha(fixture.savedBytes)), static_cast<qint64>(fixture.savedBytes.size()));
    const auto shaOf = [&collected](int index) {
        return collected.messages.at(index).value(QStringLiteral("file")).toObject().value(QStringLiteral("sha256")).toString();
    };
    QCOMPARE(shaOf(1), sha(fixture.photoBytes));
    QCOMPARE(shaOf(2), sha(fixture.photoBytes));
    QVERIFY(shaOf(3).isEmpty());
    QCOMPARE(shaOf(5), sha(fixture.savedBytes));
    QCOMPARE(collected.metaObject.value(QStringLiteral("counts")).toObject().value(QStringLiteral("fileBytes")).toDouble(),
             double(fixture.photoBytes.size() + fixture.savedBytes.size()));
}

void TestProfileBackupExport::withoutFilesTheHistoryStillNamesThem()
{
    Fixture fixture;
    QBuffer out;
    Choice choice;
    choice.includeFiles = false;
    QVERIFY(!fixture.write(&out, choice).refusal.refused());
    Collected collected;
    QVERIFY(!readBack(out.data(), &collected).refused());
    QVERIFY(collected.files.isEmpty());
    QCOMPARE(collected.messages.size(), 6);
    for (const QJsonObject& message : collected.messages) {
        QVERIFY(!message.value(QStringLiteral("file")).toObject().contains(QStringLiteral("sha256")));
    }
}

void TestProfileBackupExport::aFileThatChangesWhileItIsSealedFailsTheBackup()
{
    Fixture fixture;
    QBuffer out;
    bool changed = false;
    const QString photo = fixture.photo;
    const qint64 size = fixture.photoBytes.size();
    const Made made = fixture.write(&out, Choice(), [&changed, photo, size](double share) {
        // The first pass is half the work: once it is done, the photo changes, its size kept.
        if (!changed && share >= 0.49) {
            changed = true;
            writeBytes(photo, QByteArray(static_cast<int>(size), 'q'));
        }
        return true;
    });
    QVERIFY(changed);
    QCOMPARE(made.refusal.code, QString::fromLatin1(Code::notWritten));
}

void TestProfileBackupExport::cancelStopsTheBackup()
{
    Fixture fixture;
    QBuffer out;
    int calls = 0;
    const Made made = fixture.write(&out, Choice(), [&calls](double) { return ++calls < 2; });
    QCOMPARE(made.refusal.code, QString::fromLatin1(Code::cancelled));
}

void TestProfileBackupExport::aBackupMadeHereRestoresHere()
{
    Fixture fixture;
    QBuffer out;
    QVERIFY(!fixture.write(&out, Choice()).refusal.refused());
    QTemporaryDir computer;
    const QString backup = computer.path() + QStringLiteral("/backup.kbk");
    writeBytes(backup, out.data());
    Place place;
    place.profilesDir = computer.path() + QStringLiteral("/profiles/");
    place.photosRoot = computer.path() + QStringLiteral("/wallpapers");
    place.filesFolder = computer.path() + QStringLiteral("/Downloads");
    place.screenLongest = 1920;
    QDir().mkpath(place.profilesDir);
    Request request;
    request.path = backup;
    request.backupPassword = password;
    request.profileName = QStringLiteral("Amina");
    const Outcome outcome = ProfileBackup::restore(place, request, nullptr);
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    // Without a password the profile is plain, as a profile made without one.
    QFile tox(place.profilesDir + QStringLiteral("Amina.tox"));
    QVERIFY(tox.open(QIODevice::ReadOnly));
    QCOMPARE(tox.readAll(), save());
    QFile photo(place.filesFolder + QStringLiteral("/garden.jpg"));
    QVERIFY(photo.open(QIODevice::ReadOnly));
    QCOMPARE(photo.readAll(), fixture.photoBytes);
    QFile kept(place.profilesDir + QStringLiteral("Amina.saved/kept.txt"));
    QVERIFY(kept.open(QIODevice::ReadOnly));
    QCOMPARE(kept.readAll(), fixture.savedBytes);
    int texts = 0;
    RawDatabase db(place.profilesDir + QStringLiteral("Amina.db"), QString(), QByteArray());
    db.execNow(RawDatabase::Query(QStringLiteral("SELECT COUNT(*) FROM text_messages;"),
                                  [&texts](const QVector<QVariant>& row) { texts = row[0].toInt(); }));
    QCOMPARE(texts, 2);
}

void TestProfileBackupExport::theNameOfABackupIsItsDate()
{
    QCOMPARE(fileName(QDate(2026, 12, 12)), QStringLiteral("khandaq-backup-2026-12-12.kbk"));
}

/**
 * KHANDAQ (PRF-02, 10.4 step 4): the backup the desktop's writer makes for the other clients to restore
 * (tools/profile-backup/made_by_clients.json): every line of ForOtherClients, each file once by its hash. With
 * KHANDAQ_BACKUP_OUT set it takes the writer's own cost (3 passes, 64 MiB, a random salt) and goes there for
 * made_by_clients.py --add; without it, a cheap cost and nothing kept.
 */
void TestProfileBackupExport::aBackupForTheOtherClients()
{
    ForOtherClients fixture;
    const QString out = qEnvironmentVariable("KHANDAQ_BACKUP_OUT");
    QBuffer file;
    file.open(QIODevice::WriteOnly);
    const Made made = out.isEmpty() ? ProfileBackup::write(fixture.snapshot, Choice(), &file, password, nullptr,
                                                           QByteArray(16, 's'), QByteArray(16, 'p'), 1, 8)
                                    : ProfileBackup::write(fixture.snapshot, Choice(), &file, password, nullptr);
    QVERIFY2(!made.refusal.refused(), qPrintable(made.refusal.code + QLatin1Char(' ') + made.refusal.detail));
    if (!out.isEmpty()) {
        writeBytes(out, file.data());
    }
    Collected collected;
    const Refusal refusal = readBack(file.data(), &collected);
    QVERIFY2(!refusal.refused(), qPrintable(refusal.code + QLatin1Char(' ') + refusal.detail));
    QCOMPARE(collected.metaObject.value(QStringLiteral("client")).toString(), QStringLiteral("desktop"));
    QCOMPARE(collected.identityBytes, save());
    QCOMPARE(collected.headers.size(), 3);
    QCOMPARE(collected.messages.size(), 12);
    QCOMPARE(collected.files.size(), 2);
    QCOMPARE(collected.files.value(sha(fixture.photoBytes)), static_cast<qint64>(fixture.photoBytes.size()));
    QCOMPARE(collected.files.value(sha(fixture.keptBytes)), static_cast<qint64>(fixture.keptBytes.size()));
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the default timer, a person's kept changes
 * and our own timer in a group go with a backup and come back as they were, with the end of each
 * message; one whose end has passed by the restore is written nowhere and counted; a value that does
 * not read is left out, as an older reader leaves the key.
 */
void TestProfileBackupExport::autoDeleteComesBackAndWhatEndedDoesNot()
{
    Fixture fixture;
    const QString bilal = person("bilal");
    const QString groupKey = person("group");
    const qint64 later = QDateTime::currentMSecsSinceEpoch() + 86400000;
    fixture.snapshot.profile.insert(QStringLiteral("autoDeleteDefault"), 604800.0);
    QJsonObject& withBilal = fixture.snapshot.chats[0].header;
    withBilal.insert(QStringLiteral("autoDelete"),
                     QJsonArray{QJsonObject{{QStringLiteral("period"), 3600.0},
                                            {QStringLiteral("version"), 1.0},
                                            {QStringLiteral("at"), double(t0 - 5000)},
                                            {QStringLiteral("by"), QStringLiteral("me")},
                                            {QStringLiteral("default"), false}},
                                QJsonObject{{QStringLiteral("period"), 86400.0},
                                            {QStringLiteral("version"), 2.0},
                                            {QStringLiteral("at"), double(t0 - 1000)},
                                            {QStringLiteral("by"), bilal},
                                            {QStringLiteral("default"), false}}});
    // Ours, its end ahead; and one whose end passed.
    QJsonObject& kept = fixture.snapshot.chats[0].lines[0];
    kept.insert(QStringLiteral("expires"), double(later));
    fixture.snapshot.chats[0].lines[3].insert(QStringLiteral("expires"), double(t0 + 4000));
    QJsonObject& group = fixture.snapshot.chats[1].header;
    group.insert(QStringLiteral("autoDeleteOwn"), 86400.0);
    fixture.snapshot.chats[1].lines[0].insert(QStringLiteral("expires"), double(later + 1000));
    // A private line of ours in the group, with its end: a private text (kind 3), whose end never goes
    // again to a member who joins (docs/AUTO-DELETE.md section 6, rule 2).
    fixture.snapshot.chats[1].lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 4500)},
                                                       {QStringLiteral("from"), QStringLiteral("me")},
                                                       {QStringLiteral("text"), QStringLiteral("Only to Hafsa")},
                                                       {QStringLiteral("private"), person("member")},
                                                       {QStringLiteral("state"), QStringLiteral("sent")},
                                                       {QStringLiteral("expires"), double(later + 2000)}});
    // A value that does not read: left out, the rest comes (a period of 7 s, of another group).
    ExportChat other;
    other.header = QJsonObject{{QStringLiteral("chat"), QStringLiteral("group")},
                               {QStringLiteral("key"), person("member")},
                               {QStringLiteral("name"), QStringLiteral("Second circle")},
                               {QStringLiteral("autoDeleteOwn"), 7.0}};
    fixture.snapshot.chats.append(other);

    QBuffer out;
    QVERIFY(!fixture.write(&out, Choice()).refusal.refused());
    Collected collected;
    QVERIFY(!readBack(out.data(), &collected).refused());
    QCOMPARE(collected.headers.at(0).value(QStringLiteral("autoDelete")).toArray().size(), 2);
    QCOMPARE(collected.headers.at(1).value(QStringLiteral("autoDeleteOwn")).toDouble(), 86400.0);
    QVERIFY(!collected.headers.at(3).contains(QStringLiteral("autoDeleteOwn")));
    QCOMPARE(collected.messages.at(0).value(QStringLiteral("expires")).toDouble(), double(later));

    QTemporaryDir computer;
    const QString backup = computer.path() + QStringLiteral("/backup.kbk");
    writeBytes(backup, out.data());
    Place place;
    place.profilesDir = computer.path() + QStringLiteral("/profiles/");
    place.photosRoot = computer.path() + QStringLiteral("/wallpapers");
    place.filesFolder = computer.path() + QStringLiteral("/Downloads");
    place.screenLongest = 1920;
    QDir().mkpath(place.profilesDir);
    Request request;
    request.path = backup;
    request.backupPassword = password;
    request.profileName = QStringLiteral("Amina");
    const Outcome outcome = ProfileBackup::restore(place, request, nullptr);
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    QCOMPARE(outcome.autoDeleted, 1);

    auto db = std::make_shared<RawDatabase>(place.profilesDir + QStringLiteral("Amina.db"), QString(), QByteArray());
    AutoDeleteBook book(db);
    const QHash<QString, Air::AutoDelete::Held> timers = book.timers();
    const Air::AutoDelete::Held held = timers.value(bilal.toUpper());
    QCOMPARE(held.timer.version, qint64{2});
    QCOMPARE(held.timer.period, Air::AutoDelete::day);
    QVERIFY(held.timer.changer == Air::AutoDelete::Changer::Them);
    QCOMPARE(held.changes.size(), 2);
    QVERIFY(held.changes.first().changer == Air::AutoDelete::Changer::Me);
    QCOMPARE(timers.value(Air::AutoDelete::People::groupChat(groupKey)).ownPeriod, Air::AutoDelete::day);
    qint64 personEnd = 0;
    qint64 groupEnd = 0;
    qint64 privateEnd = 0;
    for (const Air::AutoDelete::End& end : book.ends()) {
        if (end.chat == bilal.toUpper()) {
            personEnd = end.expiresMs;
        } else if (end.chat == Air::AutoDelete::People::groupChat(groupKey) && end.kind == Air::AutoDelete::kindPrivate) {
            privateEnd = end.expiresMs;
        } else if (end.chat == Air::AutoDelete::People::groupChat(groupKey)) {
            groupEnd = end.expiresMs;
            QCOMPARE(end.anchor, QByteArray::fromHex("0A1B2C3D") + QByteArray(28, '\0'));
        }
    }
    QCOMPARE(personEnd, later);
    QCOMPARE(groupEnd, later + 1000);
    QCOMPARE(privateEnd, later + 2000);
    // The file whose end passed is not in the history; the others are.
    int gone = -1;
    int others = -1;
    db->execNow(RawDatabase::Query(QStringLiteral("SELECT COUNT(*) FROM file_transfers WHERE file_name = ?;"),
                                   {QByteArray("gone.pdf")},
                                   [&gone](const QVector<QVariant>& row) { gone = row[0].toInt(); }));
    db->execNow(RawDatabase::Query(QStringLiteral("SELECT COUNT(*) FROM file_transfers WHERE file_name = ?;"),
                                   {QByteArray("again.jpg")},
                                   [&others](const QVector<QVariant>& row) { others = row[0].toInt(); }));
    QCOMPARE(gone, 0);
    QCOMPARE(others, 1);
}

/**
 * KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): the line of a file of a member of a group carries sentAt, when it said
 * it was sent, before t, when it came; a restore writes it into file_transfers.sent_at of the new schema, the file
 * standing at t. A line without it, from a backup made before, comes back without one, by t; ours never has one.
 */
void TestProfileBackupExport::theTimeAFileOfAMemberSaidGoesWithTheBackup()
{
    // What the history of a file gives its line.
    ToxFile theirs(1, 0, QStringLiteral("voice.opus"), QString(), 6, ToxFile::RECEIVING);
    theirs.sentTime = QDateTime::fromMSecsSinceEpoch(t0 + 4000 - 3600000);
    QJsonObject line;
    putFileSentAt(line, theirs, t0 + 4000);
    QCOMPARE(line.value(QStringLiteral("sentAt")).toDouble(), double(t0 + 4000 - 3600000));
    line = QJsonObject();
    putFileSentAt(line, theirs, t0 + 4000 - 3600000);
    QVERIFY(!line.contains(QStringLiteral("sentAt")));
    ToxFile ours(2, 0, QStringLiteral("talk.m4a"), QString(), 6, ToxFile::SENDING);
    ours.sentTime = theirs.sentTime;
    putFileSentAt(line, ours, t0 + 4000);
    QVERIFY(!line.contains(QStringLiteral("sentAt")));
    ToxFile older(3, 0, QStringLiteral("old.pdf"), QString(), 6, ToxFile::RECEIVING);
    putFileSentAt(line, older, t0 + 4000);
    QVERIFY(!line.contains(QStringLiteral("sentAt")));

    Fixture fixture;
    QJsonObject said = Fixture::fileLine(t0 + 4500, person("member"), QStringLiteral("voice.opus"), 6, 7);
    said.insert(QStringLiteral("name"), QStringLiteral("Hafsa"));
    said.insert(QStringLiteral("sentAt"), double(t0 + 4500 - 3600000));
    fixture.snapshot.chats[1].lines.append(said);
    QJsonObject before = Fixture::fileLine(t0 + 4600, person("member"), QStringLiteral("old.pdf"), 9, 8);
    before.insert(QStringLiteral("name"), QStringLiteral("Hafsa"));
    fixture.snapshot.chats[1].lines.append(before);
    QBuffer out;
    QVERIFY(!fixture.write(&out, Choice()).refusal.refused());
    Collected collected;
    QVERIFY(!readBack(out.data(), &collected).refused());
    int carried = 0;
    for (const QJsonObject& message : collected.messages) {
        if (message.contains(QStringLiteral("sentAt"))) {
            ++carried;
            QCOMPARE(message.value(QStringLiteral("sentAt")).toDouble(), double(t0 + 4500 - 3600000));
        }
    }
    QCOMPARE(carried, 1);

    QTemporaryDir computer;
    const QString backup = computer.path() + QStringLiteral("/backup.kbk");
    writeBytes(backup, out.data());
    Place place;
    place.profilesDir = computer.path() + QStringLiteral("/profiles/");
    place.photosRoot = computer.path() + QStringLiteral("/wallpapers");
    place.filesFolder = computer.path() + QStringLiteral("/Downloads");
    place.screenLongest = 1920;
    QDir().mkpath(place.profilesDir);
    Request request;
    request.path = backup;
    request.backupPassword = password;
    request.profileName = QStringLiteral("Amina");
    const Outcome outcome = ProfileBackup::restore(place, request, nullptr);
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    RawDatabase db(place.profilesDir + QStringLiteral("Amina.db"), QString(), QByteArray());
    int version = 0;
    db.execNow(RawDatabase::Query(QStringLiteral("PRAGMA user_version;"),
                                  [&version](const QVector<QVariant>& row) { version = row[0].toInt(); }));
    QCOMPARE(version, 22);
    const auto rowOf = [&db](const char* name) {
        QPair<qint64, QVariant> found{-1, QVariant()};
        db.execNow(RawDatabase::Query(QStringLiteral("SELECT history.timestamp, file_transfers.sent_at FROM history "
                                                     "JOIN file_transfers ON file_transfers.id = history.id "
                                                     "WHERE file_transfers.file_name = ?;"),
                                      {QByteArray(name)}, [&found](const QVector<QVariant>& row) {
                                          found = qMakePair(row[0].toLongLong(), row[1]);
                                      }));
        return found;
    };
    const QPair<qint64, QVariant> voice = rowOf("voice.opus");
    QCOMPARE(voice.first, t0 + 4500);
    QCOMPARE(voice.second.toLongLong(), t0 + 4500 - 3600000);
    const QPair<qint64, QVariant> old = rowOf("old.pdf");
    QCOMPARE(old.first, t0 + 4600);
    QVERIFY(old.second.isNull());
}

/**
 * KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): the line of a text of a member of a group carries written, when its
 * author's 02 69 said it was written, before t, when it came; a restore writes it into text_messages.sent_at, the text
 * standing at t, so the history dates it by it as the live text was. A line without it comes back without one, by t.
 */
void TestProfileBackupExport::theTimeATextOfAMemberWasWrittenGoesWithTheBackup()
{
    // What the history of a text gives its line.
    const QDateTime written = QDateTime::fromMSecsSinceEpoch(t0 + 4700 - 1500000);
    QJsonObject line;
    putTextWritten(line, written, t0 + 4700);
    QCOMPARE(line.value(QStringLiteral("written")).toDouble(), double(t0 + 4700 - 1500000));
    line = QJsonObject();
    putTextWritten(line, written, t0 + 4700 - 1500000);
    QVERIFY(!line.contains(QStringLiteral("written")));
    putTextWritten(line, QDateTime(), t0 + 4700);
    QVERIFY(!line.contains(QStringLiteral("written")));
    putTextWritten(line, QDateTime::fromMSecsSinceEpoch(0), t0 + 4700);
    QVERIFY(!line.contains(QStringLiteral("written")));

    Fixture fixture;
    fixture.snapshot.chats[1].lines.append(QJsonObject{{QStringLiteral("t"), double(t0 + 4700)},
                                                       {QStringLiteral("from"), person("member")},
                                                       {QStringLiteral("name"), QStringLiteral("Hafsa")},
                                                       {QStringLiteral("text"), QStringLiteral("Written on the road")},
                                                       {QStringLiteral("gid"), QStringLiteral("0A1B2C3E")},
                                                       {QStringLiteral("written"), double(t0 + 4700 - 1500000)}});
    QBuffer out;
    QVERIFY(!fixture.write(&out, Choice()).refusal.refused());
    Collected collected;
    QVERIFY(!readBack(out.data(), &collected).refused());
    int carried = 0;
    for (const QJsonObject& message : collected.messages) {
        if (message.contains(QStringLiteral("written"))) {
            ++carried;
            QCOMPARE(message.value(QStringLiteral("written")).toDouble(), double(t0 + 4700 - 1500000));
        }
    }
    QCOMPARE(carried, 1);

    QTemporaryDir computer;
    const QString backup = computer.path() + QStringLiteral("/backup.kbk");
    writeBytes(backup, out.data());
    Place place;
    place.profilesDir = computer.path() + QStringLiteral("/profiles/");
    place.photosRoot = computer.path() + QStringLiteral("/wallpapers");
    place.filesFolder = computer.path() + QStringLiteral("/Downloads");
    place.screenLongest = 1920;
    QDir().mkpath(place.profilesDir);
    Request request;
    request.path = backup;
    request.backupPassword = password;
    request.profileName = QStringLiteral("Amina");
    const Outcome outcome = ProfileBackup::restore(place, request, nullptr);
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    RawDatabase db(place.profilesDir + QStringLiteral("Amina.db"), QString(), QByteArray());
    const auto rowOf = [&db](const char* words) {
        QPair<qint64, QVariant> found{-1, QVariant()};
        db.execNow(RawDatabase::Query(QStringLiteral("SELECT history.timestamp, text_messages.sent_at FROM history "
                                                     "JOIN text_messages ON text_messages.id = history.id "
                                                     "WHERE text_messages.message = ?;"),
                                      {QByteArray(words)}, [&found](const QVector<QVariant>& row) {
                                          found = qMakePair(row[0].toLongLong(), row[1]);
                                      }));
        return found;
    };
    const QPair<qint64, QVariant> dated = rowOf("Written on the road");
    QCOMPARE(dated.first, t0 + 4700);
    QCOMPARE(dated.second.toLongLong(), t0 + 4700 - 1500000);
    const QPair<qint64, QVariant> live = rowOf("Today: Surah Al-Kahf");
    QCOMPARE(live.first, t0 + 4000);
    QVERIFY(live.second.isNull());
}

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9 and section 6): the profile section carries communityHintSeen when
 * Got it was pressed on the card of Khandaq Community, and nothing when it was not; a restore of it sets the mark beside
 * the marks every restored profile gets (autoJoinDone, soundRestored), and the card never comes back.
 */
void TestProfileBackupExport::gotItOnTheCommunityCardGoesWithTheBackup()
{
    Air::LocalStore seen;
    seen.setCommunityHintSeen();
    QCOMPARE(profileSection(seen.save(), 0).value(QStringLiteral("communityHintSeen")), QJsonValue(true));
    QCOMPARE(profileSection(seen.save(), 0).keys(),
             (QStringList{QStringLiteral("blocked"), QStringLiteral("communityHintSeen")}));
    QVERIFY(!profileSection(Air::LocalStore().save(), 0).contains(QStringLiteral("communityHintSeen")));
    QVERIFY(!profileSection(QByteArray(), 86400).contains(QStringLiteral("communityHintSeen")));

    Fixture fixture;
    fixture.snapshot.profile = profileSection(seen.save(), 0);
    QBuffer out;
    QVERIFY(!fixture.write(&out, Choice()).refusal.refused());
    QTemporaryDir computer;
    const QString backup = computer.path() + QStringLiteral("/backup.kbk");
    writeBytes(backup, out.data());
    Place place;
    place.profilesDir = computer.path() + QStringLiteral("/profiles/");
    place.photosRoot = computer.path() + QStringLiteral("/wallpapers");
    place.filesFolder = computer.path() + QStringLiteral("/Downloads");
    place.screenLongest = 1920;
    QDir().mkpath(place.profilesDir);
    Request request;
    request.path = backup;
    request.backupPassword = password;
    request.profileName = QStringLiteral("Amina");
    const Outcome outcome = ProfileBackup::restore(place, request, nullptr);
    QVERIFY2(!outcome.refusal.refused(), qPrintable(outcome.refusal.code + QLatin1Char(' ') + outcome.refusal.detail));
    SettingsSerializer ps(place.profilesDir + QStringLiteral("Amina.ini"), nullptr);
    ps.load();
    ps.beginGroup(QStringLiteral("GUI"));
    const QByteArray stored = ps.value(QStringLiteral("airLocalStore")).toString().toUtf8();
    ps.endGroup();
    Air::LocalStore restored;
    restored.load(stored, QDateTime::currentDateTime());
    QVERIFY(restored.communityHintSeen());
    QVERIFY(restored.communityAutoJoinDone());
    QVERIFY(restored.communitySoundRestored());
    QVERIFY(!restored.communityLeft());
}

QTEST_GUILESS_MAIN(TestProfileBackupExport)
#include "profilebackupexport_test.moc"
