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

// KHANDAQ (MED-25, docs/MEDIA-METADATA.md): the cleaning of a photo or a video sent as media (Air::MediaClean)
// against every case of tools/media-metadata/media_metadata_vectors.json, in memory, on a file in place and through
// the copy a send takes; then what the vectors do not say: the copy's name, a picture encoded anew, what is refused,
// and the files of a forward. Version 2 (MED-26): the groups heif (a HEIF or an AVIF keeps only the picture it shows)
// and otherVideos (a WebM, Matroska or AVI video is no media).

#include "src/core/khandaqlimits.h"
#include "src/model/air/airmediaclean.h"

#include <QBuffer>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QImageReader>
#include <QImageWriter>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#ifndef KHANDAQ_MEDIA_METADATA_VECTORS
#error "KHANDAQ_MEDIA_METADATA_VECTORS names tools/media-metadata/media_metadata_vectors.json (cmake/Testing.cmake)"
#endif

namespace MC = Air::MediaClean;

namespace {
QJsonObject vectors()
{
    static const QJsonObject read = [] {
        QFile file(QStringLiteral(KHANDAQ_MEDIA_METADATA_VECTORS));
        if (!file.open(QIODevice::ReadOnly)) {
            return QJsonObject();
        }
        return QJsonDocument::fromJson(file.readAll()).object();
    }();
    return read;
}

QByteArray hexOf(const QJsonValue& value)
{
    return QByteArray::fromHex(value.toString().toLatin1());
}

/** The cases of the sections that strip, each with the name of its section. */
QVector<QPair<QString, QJsonObject>> stripCases()
{
    QVector<QPair<QString, QJsonObject>> cases;
    for (const QString& section : {QStringLiteral("jpeg"), QStringLiteral("png"), QStringLiteral("gif"),
                                   QStringLiteral("webp"), QStringLiteral("bmff")}) {
        for (const QJsonValue& value : vectors().value(section).toArray()) {
            cases.append(qMakePair(section, value.toObject()));
        }
    }
    return cases;
}

QString write(const QString& path, const QByteArray& bytes)
{
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size()) {
        return QString();
    }
    return path;
}

QByteArray readAll(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

/** The words of the vectors' camera that say who, where and when: none may leave in a copy for sending. */
const QVector<QByteArray>& cameraWords()
{
    static const QVector<QByteArray> words = {
        "Khandaq Phone Co", "KQ-7 Pro", "Camera 17.2", "2026:12:01", "Amina", "SN-20261201-0042",
        "harbour", "GPSLatitude", "41,0.492N", "Istanbul", "maker note", "com.apple.quicktime.location",
        "+41.0082+028.9784"};
    return words;
}

QStringList wordsIn(const QByteArray& bytes)
{
    QStringList found;
    for (const QByteArray& word : cameraWords()) {
        if (bytes.contains(word)) {
            found.append(QString::fromLatin1(word));
        }
    }
    return found;
}

/** The items of a case of the group heif (expectKept, expectDropped, expectHidden), in their order. */
QList<quint64> itemsOf(const QJsonValue& value)
{
    QList<quint64> items;
    for (const QJsonValue& item : value.toArray()) {
        items.append(static_cast<quint64>(item.toDouble()));
    }
    return items;
}
} // namespace

class TestAirMediaClean : public QObject
{
    Q_OBJECT
private slots:
    void theVectorsAreRead();
    void anAppCopyIsOneMadeToSend();
    void kindsByTheirBytes();
    void orientationOfATiff();
    void theTiffOfAnOrientation();
    void everyStripCase();
    void everyStripCaseOnAFileInPlace();
    void everyStripCaseThroughTheCopyOfASend();
    void cleanMeansCleaningChangesNothing();
    void theNameOfACopy();
    void aPictureThatCannotBeWalkedIsEncodedAnewUpright();
    void aBmpAndATiffAreEncodedAnew();
    void everyHeifCase();
    void aWebmMatroskaOrAviVideoIsNoMedia();
    void aWebmIsRefusedAsMedia();
    void whatTheSendRefusesIsLeftAlone();
    void whatCannotBePreparedIsRefused();
    void theSourceIsNeverChanged();
    void theMediaOfAForward();
    void aForwardWithoutWhatWasRefused();
    void aFileThatGoesAsItIsKeepsTheNameItCameWith();
};

void TestAirMediaClean::theVectorsAreRead()
{
    QVERIFY2(!vectors().isEmpty(), KHANDAQ_MEDIA_METADATA_VECTORS);
    QCOMPARE(vectors().value(QStringLiteral("contract")).toString(), QStringLiteral("docs/MEDIA-METADATA.md"));
    QCOMPARE(stripCases().size(), 46);
}

void TestAirMediaClean::kindsByTheirBytes()
{
    const QJsonArray cases = vectors().value(QStringLiteral("kinds")).toArray();
    QCOMPARE(cases.size(), 11);
    for (const QJsonValue& value : cases) {
        const QJsonObject kase = value.toObject();
        QCOMPARE(MC::kindName(MC::kindOf(hexOf(kase.value(QStringLiteral("headHex"))))),
                 kase.value(QStringLiteral("expectKind")).toString());
    }
}

void TestAirMediaClean::orientationOfATiff()
{
    const QJsonArray cases = vectors().value(QStringLiteral("orientation")).toArray();
    QCOMPARE(cases.size(), 9);
    for (const QJsonValue& value : cases) {
        const QJsonObject kase = value.toObject();
        QVERIFY2(MC::tiffOrientation(hexOf(kase.value(QStringLiteral("tiffHex"))))
                     == kase.value(QStringLiteral("expect")).toInt(),
                 qPrintable(kase.value(QStringLiteral("what")).toString()));
    }
}

void TestAirMediaClean::theTiffOfAnOrientation()
{
    const QJsonObject written =
        vectors().value(QStringLiteral("rules")).toObject().value(QStringLiteral("orientationTiffHex")).toObject();
    QCOMPARE(written.size(), 7);
    for (int orientation = 2; orientation <= 8; ++orientation) {
        QCOMPARE(MC::orientationTiff(orientation).toHex(),
                 written.value(QString::number(orientation)).toString().toLatin1());
        QCOMPARE(MC::tiffOrientation(MC::orientationTiff(orientation)), orientation);
    }
}

void TestAirMediaClean::everyStripCase()
{
    int readable = 0;
    for (const auto& pair : stripCases()) {
        const QJsonObject kase = pair.second;
        const QString what = pair.first + QStringLiteral(": ") + kase.value(QStringLiteral("what")).toString();
        const QByteArray in = hexOf(kase.value(QStringLiteral("inHex")));
        QCOMPARE(MC::kindName(MC::kindOf(in)), kase.value(QStringLiteral("kind")).toString());
        QByteArray out("untouched");
        const bool made = MC::strip(in, &out);
        if (kase.value(QStringLiteral("expectUnreadable")).toBool()) {
            QVERIFY2(!made, qPrintable(what));
            QCOMPARE(out, QByteArray("untouched"));
            continue;
        }
        ++readable;
        QVERIFY2(made, qPrintable(what));
        QVERIFY2(out == hexOf(kase.value(QStringLiteral("expectHex"))), qPrintable(what));
        QVERIFY2(MC::isClean(out), qPrintable(what));
        if (kase.contains(QStringLiteral("expectOrientation"))) {
            QVERIFY2(MC::orientationOf(out) == kase.value(QStringLiteral("expectOrientation")).toInt(),
                     qPrintable(what));
        }
        if (pair.first == QStringLiteral("bmff")) {
            QVERIFY2(out.size() == in.size(), qPrintable(what));
        }
        QVERIFY2(wordsIn(out).isEmpty(), qPrintable(what + QStringLiteral(": ") + wordsIn(out).join(QLatin1Char(','))));
    }
    QCOMPARE(readable, 37);
}

void TestAirMediaClean::everyStripCaseOnAFileInPlace()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    int n = 0;
    for (const auto& pair : stripCases()) {
        const QJsonObject kase = pair.second;
        const QString what = pair.first + QStringLiteral(": ") + kase.value(QStringLiteral("what")).toString();
        const QByteArray in = hexOf(kase.value(QStringLiteral("inHex")));
        const QString path = write(dir.filePath(QStringLiteral("case%1").arg(++n)), in);
        QVERIFY(!path.isEmpty());
        if (kase.value(QStringLiteral("expectUnreadable")).toBool()) {
            QVERIFY2(!MC::cleanFile(path), qPrintable(what));
            QVERIFY2(readAll(path) == in, qPrintable(what));
            continue;
        }
        QVERIFY2(MC::cleanFile(path), qPrintable(what));
        QVERIFY2(readAll(path) == hexOf(kase.value(QStringLiteral("expectHex"))), qPrintable(what));
    }
}

void TestAirMediaClean::everyStripCaseThroughTheCopyOfASend()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString folder = dir.filePath(QStringLiteral("media/sent"));
    const QRegularExpression named(
        QStringLiteral("^(photo|video)_[0-9a-f]{8}\\.(jpg|png|gif|webp|heic|avif|mp4|mov|m4v|3gp)$"));
    int n = 0;
    for (const auto& pair : stripCases()) {
        const QJsonObject kase = pair.second;
        const QString what = pair.first + QStringLiteral(": ") + kase.value(QStringLiteral("what")).toString();
        const QByteArray in = hexOf(kase.value(QStringLiteral("inHex")));
        // A phone's name, which says when it was taken, and an extension that need not be its kind's.
        const QString source = write(dir.filePath(QStringLiteral("IMG_20261201_09153%1.jpg").arg(++n)), in);
        QVERIFY(!source.isEmpty());
        const MC::Prepared prepared = MC::prepare(source, folder);
        if (kase.value(QStringLiteral("expectUnreadable")).toBool()) {
            if (pair.first == QStringLiteral("bmff")) {
                // A video that cannot be cleaned in place is not sent as media: no muxer is linked.
                QVERIFY2(prepared.outcome == MC::Prepared::Outcome::Refused, qPrintable(what));
                QVERIFY(prepared.path.isEmpty());
            } else if (prepared.outcome == MC::Prepared::Outcome::Cleaned) {
                // A picture the system still decodes is encoded anew, clean.
                const QByteArray out = readAll(prepared.path);
                QVERIFY2(MC::isClean(out), qPrintable(what));
                QVERIFY2(wordsIn(out).isEmpty(), qPrintable(what));
            } else {
                QVERIFY2(prepared.outcome == MC::Prepared::Outcome::Refused, qPrintable(what));
            }
            QVERIFY2(readAll(source) == in, qPrintable(what));
            continue;
        }
        QString stem;
        QString extension;
        if (!MC::mediaStem(hexOf(kase.value(QStringLiteral("expectHex"))), &stem, &extension)) {
            // No picture and no video in it (section 7): no media, it goes as it is.
            QVERIFY2(prepared.outcome == MC::Prepared::Outcome::Untouched, qPrintable(what));
            QCOMPARE(prepared.path, source);
            continue;
        }
        QVERIFY2(prepared.outcome == MC::Prepared::Outcome::Cleaned, qPrintable(what));
        QVERIFY2(QFileInfo(prepared.path).fileName().startsWith(stem + QLatin1Char('_'))
                     && prepared.path.endsWith(QLatin1Char('.') + extension),
                 qPrintable(what + QStringLiteral(": ") + prepared.path));
        QVERIFY2(QFileInfo(prepared.path).absolutePath() == QDir(folder).absolutePath(), qPrintable(what));
        const QString name = QFileInfo(prepared.path).fileName();
        QVERIFY2(named.match(name).hasMatch(), qPrintable(what + QStringLiteral(": ") + name));
        const QByteArray out = readAll(prepared.path);
        QVERIFY2(out == hexOf(kase.value(QStringLiteral("expectHex"))), qPrintable(what));
        QVERIFY2(wordsIn(out).isEmpty(), qPrintable(what));
        QVERIFY2(readAll(source) == in, qPrintable(what));
        // The extension is the kind's, as its bytes say: a JPEG named .jpg, a PNG .png, an MP4 .mp4.
        const MC::Kind kind = MC::kindOf(in);
        if (kind == MC::Kind::Jpeg) {
            QVERIFY2(name.startsWith(QStringLiteral("photo_")) && name.endsWith(QStringLiteral(".jpg")),
                     qPrintable(name));
        } else if (kind == MC::Kind::Png) {
            QVERIFY2(name.endsWith(QStringLiteral(".png")), qPrintable(name));
        } else if (kind == MC::Kind::Gif) {
            QVERIFY2(name.endsWith(QStringLiteral(".gif")), qPrintable(name));
        } else if (kind == MC::Kind::Webp) {
            QVERIFY2(name.endsWith(QStringLiteral(".webp")), qPrintable(name));
        }
    }
    // No part of a copy is left behind.
    for (const QString& name : QDir(folder).entryList(QDir::Files)) {
        QVERIFY2(!name.endsWith(QStringLiteral(".part")), qPrintable(name));
    }
}

void TestAirMediaClean::cleanMeansCleaningChangesNothing()
{
    const QJsonArray cases = vectors().value(QStringLiteral("clean")).toArray();
    QCOMPARE(cases.size(), 14);
    for (const QJsonValue& value : cases) {
        const QJsonObject kase = value.toObject();
        QVERIFY2(MC::isClean(hexOf(kase.value(QStringLiteral("hex"))))
                     == kase.value(QStringLiteral("expectClean")).toBool(),
                 qPrintable(kase.value(QStringLiteral("what")).toString()));
    }
}

void TestAirMediaClean::theNameOfACopy()
{
    // Every case of "names": the stem and the extension by the bytes (section 7), none for sound alone and a BMP.
    const QJsonArray cases = vectors().value(QStringLiteral("names")).toArray();
    QCOMPARE(cases.size(), 17);
    for (const QJsonValue& value : cases) {
        const QJsonObject kase = value.toObject();
        const QString what = kase.value(QStringLiteral("what")).toString();
        QString stem;
        QString extension;
        const bool named = MC::mediaStem(hexOf(kase.value(QStringLiteral("hex"))), &stem, &extension);
        QVERIFY2(named == !kase.value(QStringLiteral("expectStem")).isNull(), qPrintable(what));
        if (named) {
            QVERIFY2(stem == kase.value(QStringLiteral("expectStem")).toString(), qPrintable(what + QLatin1Char(' ') + stem));
            QVERIFY2(extension == kase.value(QStringLiteral("expectExtension")).toString(),
                     qPrintable(what + QLatin1Char(' ') + extension));
        }
    }
    // A picture is told by its structure (a meta of the handler pict), not by its brand: the MP4 of iTunes tags with the
    // major brand heic is still a video, named mp4.
    for (const QJsonValue& value : cases) {
        const QJsonObject kase = value.toObject();
        if (!kase.value(QStringLiteral("what")).toString().contains(QStringLiteral("handler mdir"))) {
            continue;
        }
        QByteArray video = hexOf(kase.value(QStringLiteral("hex")));
        QCOMPARE(video.mid(4, 4), QByteArray("ftyp"));
        video.replace(8, 4, QByteArray("heic"));
        QString stem;
        QString extension;
        QVERIFY(MC::mediaStem(video, &stem, &extension));
        QCOMPARE(stem, QStringLiteral("video"));
        QCOMPARE(extension, QStringLiteral("mp4"));
    }
    // Random: two copies of one photo have names of their own.
    const QRegularExpression named(QStringLiteral("^photo_[0-9a-f]{8}\\.jpg$"));
    const QString first = MC::mediaName(QStringLiteral("photo"), QStringLiteral("jpg"));
    QVERIFY2(named.match(first).hasMatch(), qPrintable(first));
    QVERIFY(first != MC::mediaName(QStringLiteral("photo"), QStringLiteral("jpg")));
}

void TestAirMediaClean::aPictureThatCannotBeWalkedIsEncodedAnewUpright()
{
    // The vectors' camera photo cut before its EOI: its frame cannot be walked, the system still decodes it.
    QByteArray cut;
    for (const QJsonValue& value : vectors().value(QStringLiteral("jpeg")).toArray()) {
        const QJsonObject kase = value.toObject();
        if (kase.value(QStringLiteral("what")).toString().startsWith(QStringLiteral("cut before EOI"))) {
            cut = hexOf(kase.value(QStringLiteral("inHex")));
        }
    }
    QVERIFY(!cut.isEmpty());
    QByteArray unused;
    QVERIFY(!MC::strip(cut, &unused));
    // Its Exif says 6: the reader turns it, though its frame cannot be walked.
    QVERIFY(cut.contains(QByteArray("\x01\x12\x00\x03\x00\x00\x00\x01\x00\x06", 10)));
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString source = write(dir.filePath(QStringLiteral("cut.jpg")), cut);
    QImageReader probe(source);
    const QImage decoded = probe.read();
    if (decoded.isNull()) {
        QSKIP("this system's JPEG reader does not decode a cut file");
    }
    const MC::Prepared prepared = MC::prepare(source, dir.filePath(QStringLiteral("sent")));
    QVERIFY(prepared.outcome == MC::Prepared::Outcome::Cleaned);
    const QByteArray out = readAll(prepared.path);
    QCOMPARE(MC::kindOf(out), MC::Kind::Jpeg);
    QVERIFY(MC::isClean(out));
    QVERIFY2(wordsIn(out).isEmpty(), qPrintable(wordsIn(out).join(QLatin1Char(','))));
    // Upright in its pixels, with no orientation left: the 16 x 8 picture turned by 6 is 8 x 16.
    QCOMPARE(MC::orientationOf(out), 1);
    QImage again;
    QVERIFY(again.loadFromData(out));
    QCOMPARE(again.size(), QSize(8, 16));
}

void TestAirMediaClean::aBmpAndATiffAreEncodedAnew()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    QImage image(24, 12, QImage::Format_RGB32);
    image.fill(qRgb(30, 120, 200));
    // Text an encoder would write again.
    image.setText(QStringLiteral("Description"), QStringLiteral("taken at the old harbour"));
    const QList<QByteArray> writable = QImageWriter::supportedImageFormats();
    for (const QByteArray& format : {QByteArray("bmp"), QByteArray("tiff")}) {
        if (!writable.contains(format)) {
            continue;
        }
        // Named as a JPEG: its kind is its bytes'.
        const QString source = dir.filePath(QStringLiteral("scan-%1.jpg").arg(QString::fromLatin1(format)));
        QImageWriter writer(source, format);
        QVERIFY(writer.write(image));
        QCOMPARE(MC::kindOf(readAll(source)), MC::Kind::Other);
        const MC::Prepared prepared = MC::prepare(source, dir.filePath(QStringLiteral("sent")));
        QVERIFY2(prepared.outcome == MC::Prepared::Outcome::Cleaned, format.constData());
        QVERIFY2(QFileInfo(prepared.path).fileName().endsWith(QStringLiteral(".jpg")), format.constData());
        const QByteArray out = readAll(prepared.path);
        QVERIFY(MC::isClean(out));
        QVERIFY(!out.contains("harbour"));
        QImage again;
        QVERIFY(again.loadFromData(out));
        QCOMPARE(again.size(), QSize(24, 12));
    }
    // Transparency stays: a PNG.
    QImage clear(10, 10, QImage::Format_ARGB32);
    clear.fill(Qt::transparent);
    const QString tiff = dir.filePath(QStringLiteral("clear.tif"));
    if (writable.contains("tiff") && QImageWriter(tiff, "tiff").write(clear)) {
        const MC::Prepared prepared = MC::prepare(tiff, dir.filePath(QStringLiteral("sent")));
        QVERIFY(prepared.outcome == MC::Prepared::Outcome::Cleaned);
        QVERIFY(prepared.path.endsWith(QStringLiteral(".png")));
        QVERIFY(MC::isClean(readAll(prepared.path)));
    }
}

void TestAirMediaClean::everyHeifCase()
{
    // Version 2 for a HEIF or an AVIF picture (section 3.5.1): every case cleaned byte for byte or said to be
    // unreadable, in memory, on a file in place and through the copy of a send; the items kept and dropped as the
    // cleaner reads them; after cleaning, the items hidden and the references.
    const QJsonArray cases = vectors().value(QStringLiteral("heif")).toArray();
    QCOMPARE(cases.size(), 22);
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString folder = dir.filePath(QStringLiteral("media/sent"));
    int readable = 0;
    int parted = 0;
    int n = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject kase = value.toObject();
        const QString what = QStringLiteral("heif: ") + kase.value(QStringLiteral("what")).toString();
        const QByteArray in = hexOf(kase.value(QStringLiteral("inHex")));
        QCOMPARE(MC::kindName(MC::kindOf(in)), kase.value(QStringLiteral("kind")).toString());
        const QString path = write(dir.filePath(QStringLiteral("case%1").arg(++n)), in);
        const QString source = write(dir.filePath(QStringLiteral("IMG_20261201_09153%1.HEIC").arg(n)), in);
        QVERIFY(!path.isEmpty() && !source.isEmpty());
        QByteArray out("untouched");
        const bool made = MC::strip(in, &out);
        if (kase.value(QStringLiteral("expectUnreadable")).toBool()) {
            QVERIFY2(!made, qPrintable(what));
            QCOMPARE(out, QByteArray("untouched"));
            QVERIFY2(!MC::cleanFile(path), qPrintable(what));
            QVERIFY2(readAll(path) == in, qPrintable(what));
            const MC::Prepared prepared = MC::prepare(source, folder);
            if (prepared.outcome == MC::Prepared::Outcome::Cleaned) {
                // A system that still draws a picture of it (ImageIO on macOS draws one of these) encodes it anew,
                // clean (section 6).
                const QByteArray encoded = readAll(prepared.path);
                QVERIFY2(MC::isClean(encoded), qPrintable(what));
                QVERIFY2(MC::kindOf(encoded) == MC::Kind::Jpeg
                         || MC::kindOf(encoded) == MC::Kind::Png,
                         qPrintable(what));
            } else {
                // Else refused: it is offered as a file.
                QVERIFY2(prepared.outcome == MC::Prepared::Outcome::Refused, qPrintable(what));
            }
            QVERIFY2(readAll(source) == in, qPrintable(what));
            continue;
        }
        ++readable;
        const QByteArray expect = hexOf(kase.value(QStringLiteral("expectHex")));
        QVERIFY2(made, qPrintable(what));
        QVERIFY2(out == expect, qPrintable(what));
        QVERIFY2(out.size() == in.size(), qPrintable(what));
        QVERIFY2(MC::isClean(out), qPrintable(what));
        QVERIFY2(MC::cleanFile(path), qPrintable(what));
        QVERIFY2(readAll(path) == expect, qPrintable(what));
        const MC::Prepared prepared = MC::prepare(source, folder);
        QVERIFY2(prepared.outcome == MC::Prepared::Outcome::Cleaned, qPrintable(what));
        QVERIFY2(QRegularExpression(QStringLiteral("^photo_[0-9a-f]{8}\\.(heic|avif)$"))
                     .match(QFileInfo(prepared.path).fileName())
                     .hasMatch(),
                 qPrintable(what + QStringLiteral(": ") + prepared.path));
        QVERIFY2(readAll(prepared.path) == expect, qPrintable(what));
        QVERIFY2(readAll(source) == in, qPrintable(what));
        if (!kase.contains(QStringLiteral("expectKept"))) {
            continue;
        }
        ++parted;
        MC::HeifParts parts;
        QVERIFY2(MC::heifParts(in, &parts), qPrintable(what));
        QVERIFY2(parts.kept == itemsOf(kase.value(QStringLiteral("expectKept"))), qPrintable(what));
        QVERIFY2(parts.dropped == itemsOf(kase.value(QStringLiteral("expectDropped"))), qPrintable(what));
        MC::HeifParts after;
        QVERIFY2(MC::heifParts(expect, &after), qPrintable(what));
        if (kase.contains(QStringLiteral("expectHidden"))) {
            QVERIFY2(after.hidden == itemsOf(kase.value(QStringLiteral("expectHidden"))), qPrintable(what));
        }
        if (kase.contains(QStringLiteral("expectReferences"))) {
            QStringList references;
            for (const QJsonValue& reference : kase.value(QStringLiteral("expectReferences")).toArray()) {
                references.append(reference.toString());
            }
            QVERIFY2(after.references == references,
                     qPrintable(what + QStringLiteral(": ") + after.references.join(QLatin1Char(' '))));
        }
    }
    QCOMPARE(readable, 14);
    QCOMPARE(parted, 14);
}

void TestAirMediaClean::aWebmMatroskaOrAviVideoIsNoMedia()
{
    // Section 6 of version 2: a WebM, Matroska or AVI video is of kind other, is not cleaned and has no media name; its
    // copy for a send is refused, so the send offers it as a file, which goes as it is under its own name.
    const QJsonArray cases = vectors().value(QStringLiteral("otherVideos")).toArray();
    QCOMPARE(cases.size(), 3);
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString folder = dir.filePath(QStringLiteral("sent"));
    const QStringList names = {QStringLiteral("clip.webm"), QStringLiteral("clip.mkv"), QStringLiteral("clip.avi")};
    for (int k = 0; k < cases.size(); ++k) {
        const QJsonObject kase = cases.at(k).toObject();
        const QString what = kase.value(QStringLiteral("what")).toString();
        const QByteArray video = hexOf(kase.value(QStringLiteral("hex")));
        QCOMPARE(MC::kindName(MC::kindOf(video)), kase.value(QStringLiteral("expectKind")).toString());
        QVERIFY2(kase.value(QStringLiteral("expectStem")).isNull()
                     && kase.value(QStringLiteral("expectExtension")).isNull(),
                 qPrintable(what));
        QString stem;
        QString extension;
        QVERIFY2(!MC::mediaStem(video, &stem, &extension), qPrintable(what));
        QByteArray out("untouched");
        QVERIFY2(!MC::strip(video, &out), qPrintable(what));
        QVERIFY2(!MC::isClean(video), qPrintable(what));
        const QString source = write(dir.filePath(names.at(k)), video);
        QVERIFY2(!MC::cleanFile(source), qPrintable(what));
        QVERIFY2(readAll(source) == video, qPrintable(what));
        QVERIFY2(MC::isMediaName(names.at(k)), qPrintable(what));
        const MC::Prepared prepared = MC::prepare(source, folder);
        QVERIFY2(prepared.outcome == MC::Prepared::Outcome::Refused, qPrintable(what));
        QVERIFY2(prepared.path.isEmpty(), qPrintable(what));
        QVERIFY2(readAll(source) == video, qPrintable(what));
    }
    // Nothing was copied for them.
    QVERIFY(QDir(folder).entryList(QDir::Files | QDir::Hidden).isEmpty());
}

void TestAirMediaClean::aWebmIsRefusedAsMedia()
{
    // Version 1 sent these as they were, under a media name; version 2 refuses them (section 6).
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray webm = QByteArray("\x1A\x45\xDF\xA3\x9F\x42\x86\x81\x01\x42\x82\x84webm", 16) + QByteArray(64, 'w');
    const QString source = write(dir.filePath(QStringLiteral("Screen Recording 2026-12-01 at 09.15.30.webm")), webm);
    const MC::Prepared prepared = MC::prepare(source, dir.filePath(QStringLiteral("sent")));
    QVERIFY(prepared.outcome == MC::Prepared::Outcome::Refused);
    QVERIFY(prepared.path.isEmpty());
    QCOMPARE(readAll(source), webm);
    const QByteArray avi = QByteArray("RIFF\x20\x00\x00\x00" "AVI LIST", 16) + QByteArray(24, 'a');
    const MC::Prepared second =
        MC::prepare(write(dir.filePath(QStringLiteral("clip.avi")), avi), dir.filePath(QStringLiteral("sent")));
    QVERIFY(second.outcome == MC::Prepared::Outcome::Refused);
    QVERIFY(second.path.isEmpty());
}

void TestAirMediaClean::whatTheSendRefusesIsLeftAlone()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString sent = dir.filePath(QStringLiteral("sent"));
    const QString missing = dir.filePath(QStringLiteral("gone.jpg"));
    MC::Prepared prepared = MC::prepare(missing, sent);
    QVERIFY(prepared.outcome == MC::Prepared::Outcome::Untouched);
    QCOMPARE(prepared.path, missing);
    const QString empty = write(dir.filePath(QStringLiteral("empty.jpg")), QByteArray());
    prepared = MC::prepare(empty, sent);
    QVERIFY(prepared.outcome == MC::Prepared::Outcome::Untouched);
    QCOMPARE(prepared.path, empty);
    // Over the cap of a file, sparse: nothing is copied for it.
    const QString big = dir.filePath(QStringLiteral("big.mp4"));
    {
        QFile out(big);
        QVERIFY(out.open(QIODevice::WriteOnly));
        QVERIFY(out.resize(static_cast<qint64>(KHANDAQ_MAX_FILE_TRANSFER_BYTES) + 1));
    }
    prepared = MC::prepare(big, sent);
    QVERIFY(prepared.outcome == MC::Prepared::Outcome::Untouched);
    // Sound alone in an MP4 is no photo or video (section 7): it goes as it is, under its own name.
    QByteArray sound;
    for (const QJsonValue& value : vectors().value(QStringLiteral("names")).toArray()) {
        const QJsonObject kase = value.toObject();
        if (kase.value(QStringLiteral("what")).toString().startsWith(QStringLiteral("sound alone"))) {
            sound = hexOf(kase.value(QStringLiteral("hex")));
        }
    }
    QVERIFY(!sound.isEmpty());
    const QString song = write(dir.filePath(QStringLiteral("song.mp4")), sound);
    prepared = MC::prepare(song, sent);
    QVERIFY(prepared.outcome == MC::Prepared::Outcome::Untouched);
    QCOMPARE(prepared.path, song);
    QVERIFY(QDir(sent).entryList(QDir::Files | QDir::Hidden).isEmpty());
}

void TestAirMediaClean::whatCannotBePreparedIsRefused()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString sent = dir.filePath(QStringLiteral("sent"));
    // Text named as a photo: no kind, nothing decodes it.
    MC::Prepared prepared = MC::prepare(write(dir.filePath(QStringLiteral("notes.jpg")), "not a picture"), sent);
    QVERIFY(prepared.outcome == MC::Prepared::Outcome::Refused);
    QVERIFY(prepared.path.isEmpty());
    // A video of a box longer than the file.
    QByteArray cut;
    for (const QJsonValue& value : vectors().value(QStringLiteral("bmff")).toArray()) {
        const QJsonObject kase = value.toObject();
        if (kase.value(QStringLiteral("expectUnreadable")).toBool()) {
            cut = hexOf(kase.value(QStringLiteral("inHex")));
        }
    }
    QVERIFY(!cut.isEmpty());
    prepared = MC::prepare(write(dir.filePath(QStringLiteral("clip.mp4")), cut), sent);
    QVERIFY(prepared.outcome == MC::Prepared::Outcome::Refused);
    QVERIFY(QDir(sent).entryList(QDir::Files).isEmpty());
}

void TestAirMediaClean::theSourceIsNeverChanged()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    for (const auto& pair : stripCases()) {
        const QByteArray in = hexOf(pair.second.value(QStringLiteral("inHex")));
        const QString source = write(dir.filePath(QStringLiteral("original")), in);
        // A source that may not be written: its copy may.
        QVERIFY(QFile(source).setPermissions(QFileDevice::ReadOwner));
        MC::prepare(source, dir.filePath(QStringLiteral("sent")));
        QCOMPARE(readAll(source), in);
        QVERIFY(QFile(source).setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner));
        QVERIFY(QFile::remove(source));
    }
}

void TestAirMediaClean::theMediaOfAForward()
{
    Air::ForwardItem text;
    text.row.text = QStringLiteral("words");
    Air::ForwardItem photo;
    photo.filePath = QStringLiteral("/in/IMG_1.JPG");
    Air::ForwardItem document;
    document.filePath = QStringLiteral("/in/plan.pdf");
    Air::ForwardItem album;
    album.albumPaths = QStringList{QStringLiteral("/in/a.png"), QStringLiteral("/in/IMG_1.JPG"),
                                   QStringLiteral("/in/b.mov")};
    Air::ForwardItem video;
    video.filePath = QStringLiteral("/in/circle_0a1b2c3d.mp4");
    QCOMPARE(MC::forwardMedia({text, photo, document, album, video}),
             (QStringList{QStringLiteral("/in/IMG_1.JPG"), QStringLiteral("/in/a.png"),
                          QStringLiteral("/in/b.mov"), QStringLiteral("/in/circle_0a1b2c3d.mp4")}));
}

void TestAirMediaClean::aForwardWithoutWhatWasRefused()
{
    Air::ForwardItem text;
    text.row.text = QStringLiteral("words");
    Air::ForwardItem photo;
    photo.filePath = QStringLiteral("/in/IMG_1.jpg");
    Air::ForwardItem refusedPhoto;
    refusedPhoto.filePath = QStringLiteral("/in/broken.jpg");
    Air::ForwardItem document;
    document.filePath = QStringLiteral("/in/plan.pdf");
    Air::ForwardItem album;
    album.row.text = QStringLiteral("The garden");
    album.albumPaths = QStringList{QStringLiteral("/in/a.png"), QStringLiteral("/in/broken.jpg"),
                                   QStringLiteral("/in/b.mov")};
    Air::ForwardItem goneAlbum;
    goneAlbum.albumPaths = QStringList{QStringLiteral("/in/broken.jpg")};
    const QHash<QString, QString> prepared = {
        {QStringLiteral("/in/IMG_1.jpg"), QStringLiteral("/sent/photo_00000001.jpg")},
        {QStringLiteral("/in/a.png"), QStringLiteral("/sent/photo_00000002.png")},
        {QStringLiteral("/in/b.mov"), QStringLiteral("/sent/video_00000003.mov")},
    };
    QStringList refused;
    const QVector<Air::ForwardItem> going =
        MC::forwardPrepared({text, photo, refusedPhoto, document, album, goneAlbum}, prepared, &refused);
    QCOMPARE(going.size(), 4);
    QCOMPARE(going.at(0).row.text, QStringLiteral("words"));
    QCOMPARE(going.at(1).filePath, QStringLiteral("/sent/photo_00000001.jpg"));
    // A file stays a file, as it is.
    QCOMPARE(going.at(2).filePath, QStringLiteral("/in/plan.pdf"));
    QCOMPARE(going.at(3).albumPaths, (QStringList{QStringLiteral("/sent/photo_00000002.png"),
                                                  QStringLiteral("/sent/video_00000003.mov")}));
    QCOMPARE(going.at(3).row.text, QStringLiteral("The garden"));
    QCOMPARE(refused, QStringList{QStringLiteral("/in/broken.jpg")});
}

/**
 * @brief KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): a file that goes on as it is
 * keeps the name it came with; a photo cleaned for the forward goes under the name of its copy, and
 * one that goes as it is (nothing to clean) keeps its name too.
 */
void TestAirMediaClean::aFileThatGoesAsItIsKeepsTheNameItCameWith()
{
    Air::ForwardItem photo;
    photo.filePath = QStringLiteral("/in/IMG_1 (1).jpg");
    photo.fileName = QStringLiteral("IMG_1.jpg");
    Air::ForwardItem voice;
    voice.filePath = QStringLiteral("/in/voice_1A2B3C4D.file (1).m4a");
    voice.fileName = QStringLiteral("voice_1A2B3C4D.file.m4a");
    Air::ForwardItem asItIs;
    asItIs.filePath = QStringLiteral("/in/clip (1).mp4");
    asItIs.fileName = QStringLiteral("clip.mp4");
    const QHash<QString, QString> prepared = {
        {QStringLiteral("/in/IMG_1 (1).jpg"), QStringLiteral("/sent/photo_00000001.jpg")},
        {QStringLiteral("/in/clip (1).mp4"), QStringLiteral("/in/clip (1).mp4")},
    };
    QStringList refused;
    const QVector<Air::ForwardItem> going =
        MC::forwardPrepared({photo, voice, asItIs}, prepared, &refused);
    QCOMPARE(going.size(), 3);
    QCOMPARE(going.at(0).filePath, QStringLiteral("/sent/photo_00000001.jpg"));
    QVERIFY(going.at(0).fileName.isEmpty());
    QCOMPARE(going.at(1).filePath, QStringLiteral("/in/voice_1A2B3C4D.file (1).m4a"));
    QCOMPARE(going.at(1).fileName, QStringLiteral("voice_1A2B3C4D.file.m4a"));
    QCOMPARE(going.at(2).fileName, QStringLiteral("clip.mp4"));
    QVERIFY(refused.isEmpty());
}

/**
 * @brief KHANDAQ (task 31, the audit of MSG-34, 2h): a copy the app made to send is a file right in
 * its folder of copies or of the pictures pasted, taken from the screen or the camera; a file the
 * person chose elsewhere, or one in another folder of the media, is not.
 */
void TestAirMediaClean::anAppCopyIsOneMadeToSend()
{
    const QString root = QStringLiteral("/data/profile/media/");
    QVERIFY(Air::MediaClean::isAppCopy(root + QStringLiteral("sent/photo_0a1b2c3d.jpg"), root));
    QVERIFY(Air::MediaClean::isAppCopy(root + QStringLiteral("images/photo_0a1b2c3d.png"), root));
    QVERIFY(Air::MediaClean::isAppCopy(root + QStringLiteral("sent/../sent/photo.jpg"), root));
    QVERIFY(!Air::MediaClean::isAppCopy(QStringLiteral("/home/person/Pictures/photo.jpg"), root));
    QVERIFY(!Air::MediaClean::isAppCopy(root + QStringLiteral("photo.jpg"), root));
    QVERIFY(!Air::MediaClean::isAppCopy(root + QStringLiteral("sent/inner/photo.jpg"), root));
    QVERIFY(!Air::MediaClean::isAppCopy(root + QStringLiteral("sentx/photo.jpg"), root));
    QVERIFY(!Air::MediaClean::isAppCopy(root + QStringLiteral("voice/note.ogg"), root));
    QVERIFY(!Air::MediaClean::isAppCopy(QString(), root));
    QVERIFY(!Air::MediaClean::isAppCopy(root + QStringLiteral("sent/photo.jpg"), QString()));
}

QTEST_GUILESS_MAIN(TestAirMediaClean)
#include "airmediaclean_test.moc"
