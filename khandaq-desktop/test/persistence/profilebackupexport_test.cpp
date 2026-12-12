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
#include "src/persistence/appearancedocument.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/profilebackupexport.h"
#include "src/persistence/profilebackuprestore.h"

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
 * for the reference to read (tools/profile-backup/profile_backup.py --show).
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

QTEST_GUILESS_MAIN(TestProfileBackupExport)
#include "profilebackupexport_test.moc"
