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

#include "src/model/air/airexchange.h"
#include "src/model/air/airstart.h"
#include "src/model/air/airwallpaper.h"
#include "src/persistence/lockvault.h"
#include "src/persistence/profilebackup.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

/**
 * KHANDAQ (PRF-02): the backup of a profile against tools/profile-backup/profile_backup_vectors.json, the cases
 * every client reads (docs/PROFILE-BACKUP.md section 11): the keys, the chunks written and read back, whole backups
 * and what a restore reads from them, every refusal, edits of a stream of three chunks, the kind of a file by its
 * first bytes, and Android's version 1 file, which the desktop refuses.
 */
namespace {
using namespace ProfileBackup;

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

QByteArray hex(const QJsonValue& value)
{
    return QByteArray::fromHex(value.toString().toLatin1());
}

QByteArray pattern(int size)
{
    QByteArray out(size, '\0');
    for (int i = 0; i < size; ++i) {
        out[i] = static_cast<char>((7 * i + 3) % 251);
    }
    return out;
}

QJsonObject sealedWith()
{
    return vectors().value(QStringLiteral("sealedWith")).toObject();
}

/** The whole file sealed with the vectors' password, salt, prefix and cost, the Argon2id run given by X. */
QByteArray seal(const QByteArray& content)
{
    const QJsonObject with = sealedWith();
    QBuffer buffer;
    buffer.open(QIODevice::WriteOnly);
    FileWriter writer(&buffer);
    if (!writer.startWithX(hex(with.value(QStringLiteral("x"))), hex(with.value(QStringLiteral("salt"))),
                           hex(with.value(QStringLiteral("prefix"))),
                           static_cast<std::uint32_t>(with.value(QStringLiteral("t")).toInt()),
                           static_cast<std::uint32_t>(with.value(QStringLiteral("m")).toInt()))
        || !writer.write(content) || !writer.finish()) {
        return {};
    }
    return buffer.data();
}

/** What a restore reads, written as the vectors write it ("reads"). */
class Reading : public ContentVisitor
{
public:
    bool meta(const QJsonObject& meta) override
    {
        out.insert(QStringLiteral("meta"), meta);
        return true;
    }

    bool identity(const QByteArray& save) override
    {
        out.insert(QStringLiteral("identitySha256"),
                   QString::fromLatin1(QCryptographicHash::hash(save, QCryptographicHash::Sha256).toHex()));
        return true;
    }

    bool profile(const QJsonObject& profile) override
    {
        out.insert(QStringLiteral("profile"), profile);
        return true;
    }

    bool avatar(const QByteArray&, const QString& kind) override
    {
        out.insert(QStringLiteral("avatar"), kind);
        return true;
    }

    bool appearance(const QByteArray& file) override
    {
        const Air::Exchange::Read read = Air::Exchange::readFile(file);
        if (read.ok) {
            out.insert(QStringLiteral("appearance"), QJsonObject{{QStringLiteral("ok"), true},
                                                                 {QStringLiteral("look"), read.look},
                                                                 {QStringLiteral("picture"), !read.picture.isEmpty()}});
        } else {
            out.insert(QStringLiteral("appearance"),
                       QJsonObject{{QStringLiteral("ok"), false}, {QStringLiteral("code"), read.code}});
        }
        return true;
    }

    bool chatLooks(const QJsonObject& looks) override
    {
        QJsonObject read;
        for (auto it = looks.constBegin(); it != looks.constEnd(); ++it) {
            read.insert(it.key(), Air::Wallpaper::toJson(Air::Wallpaper::read(it.value())));
        }
        out.insert(QStringLiteral("chatLooks"), read);
        return true;
    }

    bool chatPicture(const QString& key, const QByteArray& jpeg) override
    {
        pictures.insert(key, jpeg.size());
        return true;
    }

    bool chatHeader(const QJsonObject& header) override
    {
        chat = QJsonObject{{QStringLiteral("header"), header}};
        messages = QJsonArray();
        return true;
    }

    bool message(const QJsonObject& message) override
    {
        messages.append(message);
        return true;
    }

    bool chatEnd(int skipped) override
    {
        chat.insert(QStringLiteral("messages"), messages);
        chat.insert(QStringLiteral("skipped"), skipped);
        chats.append(chat);
        return true;
    }

    bool fileStart(const QString& sha256, qint64 size) override
    {
        files.insert(sha256, static_cast<double>(size));
        return true;
    }

    void unknownSection(int) override
    {
        ++unknown;
    }

    QJsonObject result()
    {
        QJsonObject made = out;
        made.insert(QStringLiteral("ok"), true);
        for (const char* key : {"profile", "avatar", "appearance", "chatLooks"}) {
            if (!made.contains(QLatin1String(key))) {
                made.insert(QLatin1String(key), QJsonValue(QJsonValue::Null));
            }
        }
        made.insert(QStringLiteral("chatPictures"), pictures);
        made.insert(QStringLiteral("chats"), chats);
        made.insert(QStringLiteral("files"), files);
        made.insert(QStringLiteral("unknownSections"), unknown);
        return made;
    }

private:
    QJsonObject out;
    QJsonObject pictures;
    QJsonObject chat;
    QJsonArray messages;
    QJsonArray chats;
    QJsonObject files;
    int unknown = 0;
};

/** A whole file read as a restore reads it: the header, the password, the content. */
Refusal restore(const QByteArray& data, const QString& password, QJsonObject* reads = nullptr)
{
    QBuffer buffer;
    buffer.setData(data);
    buffer.open(QIODevice::ReadOnly);
    FileReader reader(&buffer);
    Refusal refusal;
    Reading reading;
    if (!reader.readHeader(&refusal)) {
        return refusal;
    }
    // The cases' own cost is small: Argon2id runs on what the header says, as for any file.
    if (!reader.unlock(password, &refusal) || !readContent(reader, reading, &refusal)) {
        return refusal;
    }
    if (reads) {
        *reads = reading.result();
    }
    return refusal;
}

/** The first key whose value differs between what was read and what the vectors say, with both; empty for none. */
QString differenceOf(const QJsonObject& got, const QJsonObject& want)
{
    QStringList keys = got.keys() + want.keys();
    keys.removeDuplicates();
    for (const QString& key : keys) {
        if (got.value(key) != want.value(key)) {
            return key + QStringLiteral("\n got ")
                   + QString::fromUtf8(QJsonDocument(QJsonObject{{key, got.value(key)}}).toJson(QJsonDocument::Compact))
                   + QStringLiteral("\n want ")
                   + QString::fromUtf8(
                       QJsonDocument(QJsonObject{{key, want.value(key)}}).toJson(QJsonDocument::Compact));
        }
    }
    return {};
}

QString problemName(Air::NewPasswordProblem problem)
{
    switch (problem) {
    case Air::NewPasswordProblem::None:
        return {};
    case Air::NewPasswordProblem::Empty:
        return QStringLiteral("empty");
    case Air::NewPasswordProblem::Short:
        return QStringLiteral("short");
    case Air::NewPasswordProblem::Weak:
        return QStringLiteral("weak");
    case Air::NewPasswordProblem::RepeatFirst:
    case Air::NewPasswordProblem::Mismatch:
        break;
    }
    return QStringLiteral("?");
}

/** The chunks of a sealed file, header apart: the multiChunk cases cut it at these. */
QVector<QByteArray> chunksOf(const QByteArray& file)
{
    QVector<QByteArray> chunks;
    int at = headerSize;
    while (at < file.size()) {
        const quint32 length = qFromBigEndian<quint32>(reinterpret_cast<const uchar*>(file.constData() + at + 1));
        const int size = chunkHeadSize + static_cast<int>(length) + tagSize;
        chunks.append(file.mid(at, size));
        at += size;
    }
    return chunks;
}
} // namespace

class TestProfileBackup : public QObject
{
    Q_OBJECT

private slots:
    void theVectorsAreThere();
    void theKeysAreTheVectors();
    void aNewPasswordFollowsTheRule();
    void theChunksAreTheVectorsAndReadBack();
    void aWholeBackupReadsAsTheVectorsSay();
    void everyRefusalHasItsCode();
    void editsOfAStreamOfThreeChunksAreDamaged();
    void theFirstBytesSayTheKindOfAFile();
    void aVersionOneFileIsRefusedOnTheDesktop();
    void aContentWrittenHereReadsBack();
    void aWrongPasswordReadsNothingOfTheContent();
    void theKeysOfAutoDeleteReadAsTheVectorsSay();
    void theMarkOfTheCommunityCardReadsAsTheVectorsSay();
    void theTimeAFileOfAMemberSaidReadsAsTheVectorsSay();
    void theTimeATextOfAMemberWasWrittenReadsAsTheVectorsSay();
};

void TestProfileBackup::theVectorsAreThere()
{
    QVERIFY(LockVault::ready());
    QCOMPARE(vectors().value(QStringLiteral("kdf")).toArray().size(), 5);
    QCOMPARE(vectors().value(QStringLiteral("chunks")).toArray().size(), 7);
    QCOMPARE(vectors().value(QStringLiteral("backups")).toArray().size(), 5);
    QCOMPARE(vectors().value(QStringLiteral("refusals")).toArray().size(), 49);
    QCOMPARE(vectors().value(QStringLiteral("multiChunk")).toArray().size(), 4);
    const QJsonObject limits = vectors().value(QStringLiteral("limits")).toObject();
    QCOMPARE(limits.value(QStringLiteral("chunk")).toInt(), chunkSize);
    QCOMPARE(limits.value(QStringLiteral("tMin")).toInt(), static_cast<int>(leastPasses));
    QCOMPARE(limits.value(QStringLiteral("tMax")).toInt(), static_cast<int>(mostPasses));
    QCOMPARE(limits.value(QStringLiteral("mMinKib")).toInt(), static_cast<int>(leastMemoryKib));
    QCOMPARE(limits.value(QStringLiteral("mMaxKib")).toInt(), static_cast<int>(mostMemoryKib));
    QCOMPARE(limits.value(QStringLiteral("tWrite")).toInt(), static_cast<int>(writePasses));
    QCOMPARE(limits.value(QStringLiteral("mWriteKib")).toInt(), static_cast<int>(writeMemoryKib));
    QCOMPARE(limits.value(QStringLiteral("lineMax")).toInt(), lineMax);
    QCOMPARE(limits.value(QStringLiteral("jsonDepthMax")).toInt(), jsonDepthMax);
    const QJsonObject most = limits.value(QStringLiteral("sectionMax")).toObject();
    const QStringList names{QStringLiteral("meta"),       QStringLiteral("identity"),   QStringLiteral("profile"),
                            QStringLiteral("avatar"),     QStringLiteral("appearance"), QStringLiteral("chat-looks"),
                            QStringLiteral("chat-picture")};
    for (int kind = 1; kind <= names.size(); ++kind) {
        QCOMPARE(static_cast<qint64>(most.value(names.at(kind - 1)).toDouble()), sectionMax(kind));
    }
    QCOMPARE(sectionMax(static_cast<int>(Kind::Chat)), qint64{-1});
    QCOMPARE(sectionMax(static_cast<int>(Kind::File)), qint64{-1});
    for (const QJsonValue& one : vectors().value(QStringLiteral("hashedKeys")).toArray()) {
        QCOMPARE(hashedKey(one.toObject().value(QStringLiteral("key")).toString()),
                 one.toObject().value(QStringLiteral("hashed")).toString());
    }
}

void TestProfileBackup::theKeysAreTheVectors()
{
    for (const QJsonValue& value : vectors().value(QStringLiteral("kdf")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const QByteArray typed = LockVault::normalizePassword(one.value(QStringLiteral("password")).toString());
        QVERIFY2(typed == hex(one.value(QStringLiteral("passwordUtf8"))), qPrintable(name));
        LockVault::SecretKey x;
        QVERIFY2(LockVault::argon2id(typed, hex(one.value(QStringLiteral("salt"))),
                                     static_cast<std::uint32_t>(one.value(QStringLiteral("t")).toInt()),
                                     static_cast<std::uint32_t>(one.value(QStringLiteral("m")).toInt()), x),
                 qPrintable(name));
        QVERIFY2(x.toByteArray() == hex(one.value(QStringLiteral("x"))), qPrintable(name));
        Keys keys;
        QVERIFY(keysOf(x.toByteArray(), &keys));
        QVERIFY2(keys.data.toByteArray() == hex(one.value(QStringLiteral("dataKey"))), qPrintable(name));
        QVERIFY2(keys.check == hex(one.value(QStringLiteral("check"))), qPrintable(name));
        Keys derived;
        QVERIFY(deriveKeys(one.value(QStringLiteral("password")).toString(), hex(one.value(QStringLiteral("salt"))),
                           static_cast<std::uint32_t>(one.value(QStringLiteral("t")).toInt()),
                           static_cast<std::uint32_t>(one.value(QStringLiteral("m")).toInt()), &derived));
        QVERIFY2(derived.check == keys.check, qPrintable(name));
    }
}

void TestProfileBackup::aNewPasswordFollowsTheRule()
{
    for (const QJsonValue& value : vectors().value(QStringLiteral("passwords")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString password = one.value(QStringLiteral("password")).toString();
        QCOMPARE(problemName(Air::newPasswordProblem(password, password)),
                 one.value(QStringLiteral("problem")).toString());
    }
}

void TestProfileBackup::theChunksAreTheVectorsAndReadBack()
{
    const QString password = sealedWith().value(QStringLiteral("password")).toString();
    for (const QJsonValue& value : vectors().value(QStringLiteral("chunks")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const int size = one.value(QStringLiteral("contentSize")).toInt();
        const QByteArray file = seal(pattern(size));
        QVERIFY2(!file.isEmpty(), qPrintable(name));
        QCOMPARE(file.size(), one.value(QStringLiteral("fileSize")).toInt());
        QCOMPARE(QString::fromLatin1(QCryptographicHash::hash(file, QCryptographicHash::Sha256).toHex()),
                 one.value(QStringLiteral("sha256")).toString());
        QCOMPARE(file.left(headerSize), hex(one.value(QStringLiteral("header"))));
        QCOMPARE(file.right(40), hex(one.value(QStringLiteral("tail"))));
        QCOMPARE(chunksOf(file).size(), one.value(QStringLiteral("chunks")).toInt());
        if (one.contains(QStringLiteral("file"))) {
            QCOMPARE(file, hex(one.value(QStringLiteral("file"))));
        }
        QBuffer buffer;
        buffer.setData(file);
        buffer.open(QIODevice::ReadOnly);
        FileReader reader(&buffer);
        Refusal refusal;
        QVERIFY2(reader.readHeader(&refusal) && reader.unlock(password, &refusal), qPrintable(refusal.code));
        QByteArray content;
        QVERIFY2(reader.read(&content, size, &refusal), qPrintable(refusal.detail));
        QCOMPARE(content, pattern(size));
        bool end = false;
        QVERIFY(reader.atEnd(&end, &refusal));
        QVERIFY2(end, qPrintable(name));
        QCOMPARE(reader.fileBytesRead(), static_cast<qint64>(file.size()));
    }
}

void TestProfileBackup::aWholeBackupReadsAsTheVectorsSay()
{
    for (const QJsonValue& value : vectors().value(QStringLiteral("backups")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        QJsonObject reads;
        const Refusal refusal =
            restore(hex(one.value(QStringLiteral("file"))), one.value(QStringLiteral("password")).toString(), &reads);
        QVERIFY2(!refusal.refused(), qPrintable(name + QStringLiteral(": ") + refusal.code + QLatin1Char(' ')
                                                + refusal.detail));
        const QJsonObject expected = one.value(QStringLiteral("reads")).toObject();
        for (auto it = expected.constBegin(); it != expected.constEnd(); ++it) {
            QVERIFY2(reads.value(it.key()) == it.value(),
                     qPrintable(name + QStringLiteral(": ") + it.key() + QStringLiteral("\n got ")
                                + QString::fromUtf8(QJsonDocument(QJsonObject{{it.key(), reads.value(it.key())}})
                                                        .toJson(QJsonDocument::Compact))
                                + QStringLiteral("\n want ")
                                + QString::fromUtf8(QJsonDocument(QJsonObject{{it.key(), it.value()}})
                                                        .toJson(QJsonDocument::Compact))));
        }
        QCOMPARE(reads.keys(), expected.keys());
    }
}

void TestProfileBackup::everyRefusalHasItsCode()
{
    int checked = 0;
    for (const QJsonValue& value : vectors().value(QStringLiteral("refusals")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        QByteArray file;
        if (one.contains(QStringLiteral("file"))) {
            file = hex(one.value(QStringLiteral("file")));
        } else {
            // Too large to write out: its content in parts, sealed here, checked by its hash.
            QByteArray content;
            for (const QJsonValue& part : one.value(QStringLiteral("contentParts")).toArray()) {
                const QJsonObject piece = part.toObject();
                if (piece.contains(QStringLiteral("hex"))) {
                    content += hex(piece.value(QStringLiteral("hex")));
                } else {
                    content += QByteArray(piece.value(QStringLiteral("count")).toInt(),
                                          hex(piece.value(QStringLiteral("byte"))).at(0));
                }
            }
            file = seal(content);
            QCOMPARE(QString::fromLatin1(QCryptographicHash::hash(file, QCryptographicHash::Sha256).toHex()),
                     one.value(QStringLiteral("sha256")).toString());
        }
        const Refusal refusal = restore(file, one.value(QStringLiteral("password")).toString());
        QVERIFY2(refusal.code == one.value(QStringLiteral("code")).toString(),
                 qPrintable(name + QStringLiteral(": got ") + refusal.code + QLatin1Char(' ') + refusal.detail));
        ++checked;
    }
    QCOMPARE(checked, 49);
}

void TestProfileBackup::editsOfAStreamOfThreeChunksAreDamaged()
{
    const QByteArray base = seal(pattern(131077));
    const QByteArray head = base.left(headerSize);
    const QVector<QByteArray> chunks = chunksOf(base);
    QCOMPARE(chunks.size(), 3);
    const QString password = sealedWith().value(QStringLiteral("password")).toString();
    for (const QJsonValue& value : vectors().value(QStringLiteral("multiChunk")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const QJsonObject edit = one.value(QStringLiteral("edit")).toObject();
        QVector<QByteArray> edited = chunks;
        if (edit.contains(QStringLiteral("drop"))) {
            edited.remove(edit.value(QStringLiteral("drop")).toArray().at(0).toInt());
        } else if (edit.contains(QStringLiteral("swap"))) {
            const QJsonArray pair = edit.value(QStringLiteral("swap")).toArray();
            std::swap(edited[pair.at(0).toInt()], edited[pair.at(1).toInt()]);
        } else if (edit.contains(QStringLiteral("cutAfter"))) {
            edited.resize(edit.value(QStringLiteral("cutAfter")).toInt() + 1);
        } else if (edit.contains(QStringLiteral("flagLast"))) {
            edited[edit.value(QStringLiteral("flagLast")).toInt()][0] = 1;
        }
        QByteArray file = head;
        for (const QByteArray& chunk : edited) {
            file += chunk;
        }
        QCOMPARE(QString::fromLatin1(QCryptographicHash::hash(file, QCryptographicHash::Sha256).toHex()),
                 one.value(QStringLiteral("sha256")).toString());
        QBuffer buffer;
        buffer.setData(file);
        buffer.open(QIODevice::ReadOnly);
        FileReader reader(&buffer);
        Refusal refusal;
        QVERIFY(reader.readHeader(&refusal) && reader.unlock(password, &refusal));
        QByteArray content;
        bool end = false;
        const bool read = reader.read(&content, 131077, &refusal) && reader.atEnd(&end, &refusal) && end;
        QVERIFY2(!read, qPrintable(name));
        QCOMPARE(refusal.code, one.value(QStringLiteral("code")).toString());
    }
}

void TestProfileBackup::theFirstBytesSayTheKindOfAFile()
{
    for (const QJsonValue& value : vectors().value(QStringLiteral("kindOfFile")).toArray()) {
        const QJsonObject one = value.toObject();
        const QString want = one.value(QStringLiteral("kind")).toString();
        QString got;
        switch (kindOfFile(hex(one.value(QStringLiteral("head"))))) {
        case FileKind::Backup:
            got = QStringLiteral("backup");
            break;
        case FileKind::Save:
            got = QStringLiteral("save");
            break;
        case FileKind::EncryptedSave:
            got = QStringLiteral("encrypted_save");
            break;
        case FileKind::Unknown:
            got = QStringLiteral("unknown");
            break;
        }
        QCOMPARE(got, want);
    }
}

void TestProfileBackup::aVersionOneFileIsRefusedOnTheDesktop()
{
    const QJsonObject v1 = vectors().value(QStringLiteral("v1")).toObject();
    const QByteArray file = hex(v1.value(QStringLiteral("file")));
    QVERIFY(kindOfFile(file) == FileKind::Backup);
    QCOMPARE(schemeOf(file), schemeV1);
    bool desktopCase = false;
    for (const QJsonValue& value : v1.value(QStringLiteral("cases")).toArray()) {
        const QJsonObject one = value.toObject();
        if (one.value(QStringLiteral("client")).toString() != QLatin1String("desktop")) {
            continue;
        }
        desktopCase = true;
        // The password is never asked: the first bytes refuse it.
        QCOMPARE(restore(file, one.value(QStringLiteral("password")).toString()).code,
                 one.value(QStringLiteral("code")).toString());
        QCOMPARE(restore(file, QString()).code, QString::fromLatin1(Code::androidV1));
    }
    QVERIFY(desktopCase);
}

void TestProfileBackup::aContentWrittenHereReadsBack()
{
    const QJsonObject people = vectors().value(QStringLiteral("people")).toObject();
    const QByteArray save = hex(people.value(QStringLiteral("me")).toObject().value(QStringLiteral("save")));
    const QString bilal = people.value(QStringLiteral("bilal")).toString();
    const QByteArray photo(100000, 'p');
    const QString photoSha =
        QString::fromLatin1(QCryptographicHash::hash(photo, QCryptographicHash::Sha256).toHex()).toUpper();
    const QJsonObject header{{QStringLiteral("chat"), QStringLiteral("person")}, {QStringLiteral("key"), bilal}};
    const QJsonObject text{{QStringLiteral("t"), 1765500000000.0},
                           {QStringLiteral("from"), QStringLiteral("me")},
                           {QStringLiteral("text"), QStringLiteral("Line one\nline \"two\"\t\u0001 ا\U0001F33F")},
                           {QStringLiteral("state"), QStringLiteral("read")}};
    const QJsonObject file{{QStringLiteral("t"), 1765500001000.0},
                           {QStringLiteral("from"), bilal},
                           {QStringLiteral("file"),
                            QJsonObject{{QStringLiteral("name"), QStringLiteral("photo.jpg")},
                                        {QStringLiteral("size"), photo.size()},
                                        {QStringLiteral("id"), photoSha},
                                        {QStringLiteral("sha256"), photoSha}}}};
    const QByteArray chat = jsonBytes(header) + '\n' + jsonBytes(text) + '\n' + jsonBytes(file) + '\n';
    Counts counts;
    counts.chats = 1;
    counts.messages = 2;
    counts.files = 1;
    counts.fileBytes = photo.size();
    const QByteArray meta = metaBody(1765503600000, QStringLiteral("desktop"), QStringLiteral("0.2.109"),
                                     QStringLiteral("Amina"), counts);
    QByteArray content = sectionHead(static_cast<int>(Kind::Meta), static_cast<quint64>(meta.size()), true) + meta
                         + sectionHead(static_cast<int>(Kind::Identity), static_cast<quint64>(save.size()), true)
                         + save + sectionHead(static_cast<int>(Kind::Chat), static_cast<quint64>(chat.size()))
                         + chat
                         + sectionHead(static_cast<int>(Kind::File), static_cast<quint64>(32 + photo.size()))
                         + QByteArray::fromHex(photoSha.toLatin1()) + photo;
    QJsonObject reads;
    const Refusal refusal =
        restore(seal(content), sealedWith().value(QStringLiteral("password")).toString(), &reads);
    QVERIFY2(!refusal.refused(), qPrintable(refusal.code + QLatin1Char(' ') + refusal.detail));
    const QJsonArray chats = reads.value(QStringLiteral("chats")).toArray();
    QCOMPARE(chats.size(), 1);
    const QJsonArray messages = chats.at(0).toObject().value(QStringLiteral("messages")).toArray();
    QCOMPARE(messages.size(), 2);
    QCOMPARE(messages.at(0).toObject(), text);
    QCOMPARE(messages.at(1).toObject(), file);
    QCOMPARE(reads.value(QStringLiteral("files")).toObject().value(photoSha).toDouble(),
             static_cast<double>(photo.size()));
    QCOMPARE(reads.value(QStringLiteral("meta")).toObject().value(QStringLiteral("name")).toString(),
             QStringLiteral("Amina"));
}

void TestProfileBackup::aWrongPasswordReadsNothingOfTheContent()
{
    const QJsonObject everything = vectors().value(QStringLiteral("backups")).toArray().at(1).toObject();
    const QByteArray file = hex(everything.value(QStringLiteral("file")));
    QBuffer buffer;
    buffer.setData(file);
    buffer.open(QIODevice::ReadOnly);
    FileReader reader(&buffer);
    Refusal refusal;
    QVERIFY(reader.readHeader(&refusal));
    QVERIFY(!reader.unlock(QStringLiteral("Sabr 2026 hikmaH"), &refusal));
    QCOMPARE(refusal.code, QString::fromLatin1(Code::wrongPassword));
    // Nothing past the header was read.
    QCOMPARE(reader.fileBytesRead(), static_cast<qint64>(headerSize));
    char one = 0;
    Refusal after;
    QVERIFY(!reader.read(&one, 1, &after));
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): each line of the vectors with a key of auto-delete, in a
 * content of its own, reads as the reference reads it: a value that does not read is left out, the line still read;
 * and the whole backup of the vectors reads as they say.
 */
void TestProfileBackup::theKeysOfAutoDeleteReadAsTheVectorsSay()
{
    const QJsonObject autoDelete = vectors().value(QStringLiteral("autoDelete")).toObject();
    const QJsonArray lines = autoDelete.value(QStringLiteral("lines")).toArray();
    QCOMPARE(lines.size(), 34);
    const QJsonObject people = vectors().value(QStringLiteral("people")).toObject();
    const QByteArray save = hex(people.value(QStringLiteral("me")).toObject().value(QStringLiteral("save")));
    const auto head = [&people](const char* chat, const char* key) {
        QJsonObject made{{QStringLiteral("chat"), QLatin1String(chat)}};
        if (key) {
            made.insert(QStringLiteral("key"), people.value(QLatin1String(key)));
        }
        return made;
    };
    const QJsonObject heads{{QStringLiteral("person"), head("person", "bilal")},
                            {QStringLiteral("group"), head("group", "group")},
                            {QStringLiteral("saved"), head("saved", nullptr)}};
    int kept = 0;
    for (const QJsonValue& value : lines) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const QString section = one.value(QStringLiteral("section")).toString();
        const QByteArray line = one.value(QStringLiteral("line")).toString().toUtf8();
        Counts counts;
        QByteArray body;
        Kind kind = Kind::Profile;
        if (section == QLatin1String("profile")) {
            body = line;
        } else {
            kind = Kind::Chat;
            counts.chats = 1;
            if (section == QLatin1String("chat")) {
                body = line + '\n';
            } else {
                counts.messages = 1;
                body = jsonBytes(heads.value(one.value(QStringLiteral("chat")).toString())) + '\n' + line + '\n';
            }
        }
        const QByteArray meta =
            metaBody(1765503600000, QStringLiteral("desktop"), QStringLiteral("0.2.110"), {}, counts);
        const QByteArray content =
            sectionHead(static_cast<int>(Kind::Meta), static_cast<quint64>(meta.size()), true) + meta
            + sectionHead(static_cast<int>(Kind::Identity), static_cast<quint64>(save.size()), true) + save
            + sectionHead(static_cast<int>(kind), static_cast<quint64>(body.size())) + body;
        QJsonObject reads;
        const Refusal refusal =
            restore(seal(content), sealedWith().value(QStringLiteral("password")).toString(), &reads);
        QVERIFY2(!refusal.refused(), qPrintable(name + QStringLiteral(": ") + refusal.code + QLatin1Char(' ')
                                                + refusal.detail));
        QJsonObject got;
        if (section == QLatin1String("profile")) {
            got = reads.value(QStringLiteral("profile")).toObject();
        } else {
            const QJsonObject chat = reads.value(QStringLiteral("chats")).toArray().at(0).toObject();
            got = section == QLatin1String("chat")
                      ? chat.value(QStringLiteral("header")).toObject()
                      : chat.value(QStringLiteral("messages")).toArray().at(0).toObject();
        }
        const QString difference = differenceOf(got, one.value(QStringLiteral("reads")).toObject());
        QVERIFY2(difference.isEmpty(), qPrintable(name + QStringLiteral(": ") + difference));
        kept += got.contains(QStringLiteral("autoDeleteDefault")) || got.contains(QStringLiteral("autoDelete"))
                || got.contains(QStringLiteral("autoDeleteOwn")) || got.contains(QStringLiteral("expires"));
    }
    // Both ways are taken: what reads is kept, the rest left out.
    QCOMPARE(kept, 10);

    const QJsonObject whole = autoDelete.value(QStringLiteral("backup")).toObject();
    QJsonObject reads;
    const Refusal refusal =
        restore(hex(whole.value(QStringLiteral("file"))), whole.value(QStringLiteral("password")).toString(), &reads);
    QVERIFY2(!refusal.refused(), qPrintable(refusal.code + QLatin1Char(' ') + refusal.detail));
    const QString difference = differenceOf(reads, whole.value(QStringLiteral("reads")).toObject());
    QVERIFY2(difference.isEmpty(), qPrintable(difference));
}

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): each line of the profile section with communityHintSeen reads as
 * the reference reads it: only the JSON value true is kept; any other value is left out, the line still read.
 */
void TestProfileBackup::theMarkOfTheCommunityCardReadsAsTheVectorsSay()
{
    const QJsonArray lines =
        vectors().value(QStringLiteral("communityHint")).toObject().value(QStringLiteral("lines")).toArray();
    QCOMPARE(lines.size(), 7);
    const QByteArray save = hex(vectors().value(QStringLiteral("people")).toObject().value(QStringLiteral("me"))
                                    .toObject().value(QStringLiteral("save")));
    int kept = 0;
    for (const QJsonValue& value : lines) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        QCOMPARE(one.value(QStringLiteral("section")).toString(), QStringLiteral("profile"));
        const QByteArray body = one.value(QStringLiteral("line")).toString().toUtf8();
        const QByteArray meta =
            metaBody(1765503600000, QStringLiteral("desktop"), QStringLiteral("0.2.113"), {}, Counts());
        const QByteArray content =
            sectionHead(static_cast<int>(Kind::Meta), static_cast<quint64>(meta.size()), true) + meta
            + sectionHead(static_cast<int>(Kind::Identity), static_cast<quint64>(save.size()), true) + save
            + sectionHead(static_cast<int>(Kind::Profile), static_cast<quint64>(body.size())) + body;
        QJsonObject reads;
        const Refusal refusal =
            restore(seal(content), sealedWith().value(QStringLiteral("password")).toString(), &reads);
        QVERIFY2(!refusal.refused(), qPrintable(name + QStringLiteral(": ") + refusal.code + QLatin1Char(' ')
                                                + refusal.detail));
        const QJsonObject got = reads.value(QStringLiteral("profile")).toObject();
        const QString difference = differenceOf(got, one.value(QStringLiteral("reads")).toObject());
        QVERIFY2(difference.isEmpty(), qPrintable(name + QStringLiteral(": ") + difference));
        kept += got.contains(QStringLiteral("communityHintSeen"));
    }
    // Both ways are taken: true is kept, the rest left out.
    QCOMPARE(kept, 2);
}

/**
 * KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): each message line of the vectors with sentAt, in a
 * chat of its own, reads as the reference reads it: the time a file of a member of a group said it
 * was sent is kept from 1 to t, and left out otherwise and on any other line, the line still read.
 */
void TestProfileBackup::theTimeAFileOfAMemberSaidReadsAsTheVectorsSay()
{
    const QJsonArray lines =
        vectors().value(QStringLiteral("fileSent")).toObject().value(QStringLiteral("lines")).toArray();
    QCOMPARE(lines.size(), 9);
    const QJsonObject people = vectors().value(QStringLiteral("people")).toObject();
    const QByteArray save = hex(people.value(QStringLiteral("me")).toObject().value(QStringLiteral("save")));
    const QJsonObject heads{
        {QStringLiteral("person"),
         QJsonObject{{QStringLiteral("chat"), QStringLiteral("person")},
                     {QStringLiteral("key"), people.value(QStringLiteral("bilal"))}}},
        {QStringLiteral("group"),
         QJsonObject{{QStringLiteral("chat"), QStringLiteral("group")},
                     {QStringLiteral("key"), people.value(QStringLiteral("group"))}}}};
    int kept = 0;
    for (const QJsonValue& value : lines) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        QCOMPARE(one.value(QStringLiteral("section")).toString(), QStringLiteral("message"));
        const QByteArray line = one.value(QStringLiteral("line")).toString().toUtf8();
        Counts counts;
        counts.chats = 1;
        counts.messages = 1;
        const QByteArray body =
            jsonBytes(heads.value(one.value(QStringLiteral("chat")).toString()).toObject()) + '\n' + line + '\n';
        const QByteArray meta =
            metaBody(1765503600000, QStringLiteral("desktop"), QStringLiteral("0.2.114"), {}, counts);
        const QByteArray content =
            sectionHead(static_cast<int>(Kind::Meta), static_cast<quint64>(meta.size()), true) + meta
            + sectionHead(static_cast<int>(Kind::Identity), static_cast<quint64>(save.size()), true) + save
            + sectionHead(static_cast<int>(Kind::Chat), static_cast<quint64>(body.size())) + body;
        QJsonObject reads;
        const Refusal refusal =
            restore(seal(content), sealedWith().value(QStringLiteral("password")).toString(), &reads);
        QVERIFY2(!refusal.refused(), qPrintable(name + QStringLiteral(": ") + refusal.code + QLatin1Char(' ')
                                                + refusal.detail));
        const QJsonObject got = reads.value(QStringLiteral("chats"))
                                    .toArray()
                                    .at(0)
                                    .toObject()
                                    .value(QStringLiteral("messages"))
                                    .toArray()
                                    .at(0)
                                    .toObject();
        const QString difference = differenceOf(got, one.value(QStringLiteral("reads")).toObject());
        QVERIFY2(difference.isEmpty(), qPrintable(name + QStringLiteral(": ") + difference));
        kept += got.contains(QStringLiteral("sentAt"));
    }
    // Both ways are taken: what reads is kept, the rest left out.
    QCOMPARE(kept, 2);
}

/**
 * KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): each message line of the vectors with written, in a
 * chat of its own, reads as the reference reads it: the time a text of a member of a group was
 * written is kept from 1 to t, and left out otherwise and on any other line, the line still read.
 */
void TestProfileBackup::theTimeATextOfAMemberWasWrittenReadsAsTheVectorsSay()
{
    const QJsonArray lines =
        vectors().value(QStringLiteral("textWritten")).toObject().value(QStringLiteral("lines")).toArray();
    QCOMPARE(lines.size(), 11);
    const QJsonObject people = vectors().value(QStringLiteral("people")).toObject();
    const QByteArray save = hex(people.value(QStringLiteral("me")).toObject().value(QStringLiteral("save")));
    const QJsonObject heads{
        {QStringLiteral("person"),
         QJsonObject{{QStringLiteral("chat"), QStringLiteral("person")},
                     {QStringLiteral("key"), people.value(QStringLiteral("bilal"))}}},
        {QStringLiteral("group"),
         QJsonObject{{QStringLiteral("chat"), QStringLiteral("group")},
                     {QStringLiteral("key"), people.value(QStringLiteral("group"))}}},
        {QStringLiteral("saved"), QJsonObject{{QStringLiteral("chat"), QStringLiteral("saved")}}}};
    int kept = 0;
    for (const QJsonValue& value : lines) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        QCOMPARE(one.value(QStringLiteral("section")).toString(), QStringLiteral("message"));
        const QByteArray line = one.value(QStringLiteral("line")).toString().toUtf8();
        Counts counts;
        counts.chats = 1;
        counts.messages = 1;
        const QByteArray body =
            jsonBytes(heads.value(one.value(QStringLiteral("chat")).toString()).toObject()) + '\n' + line + '\n';
        const QByteArray meta =
            metaBody(1765503600000, QStringLiteral("desktop"), QStringLiteral("0.2.115"), {}, counts);
        const QByteArray content =
            sectionHead(static_cast<int>(Kind::Meta), static_cast<quint64>(meta.size()), true) + meta
            + sectionHead(static_cast<int>(Kind::Identity), static_cast<quint64>(save.size()), true) + save
            + sectionHead(static_cast<int>(Kind::Chat), static_cast<quint64>(body.size())) + body;
        QJsonObject reads;
        const Refusal refusal =
            restore(seal(content), sealedWith().value(QStringLiteral("password")).toString(), &reads);
        QVERIFY2(!refusal.refused(), qPrintable(name + QStringLiteral(": ") + refusal.code + QLatin1Char(' ')
                                                + refusal.detail));
        const QJsonObject got = reads.value(QStringLiteral("chats"))
                                    .toArray()
                                    .at(0)
                                    .toObject()
                                    .value(QStringLiteral("messages"))
                                    .toArray()
                                    .at(0)
                                    .toObject();
        const QString difference = differenceOf(got, one.value(QStringLiteral("reads")).toObject());
        QVERIFY2(difference.isEmpty(), qPrintable(name + QStringLiteral(": ") + difference));
        kept += got.contains(QStringLiteral("written"));
    }
    // Both ways are taken: what reads is kept, the rest left out.
    QCOMPARE(kept, 3);
}

QTEST_GUILESS_MAIN(TestProfileBackup)
#include "profilebackup_test.moc"
