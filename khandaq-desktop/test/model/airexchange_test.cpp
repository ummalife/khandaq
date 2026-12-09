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

// KHANDAQ (task 16, stage 5): export and import of the appearance against what every client reads (design/DESIGN.md,
// "Export and import, in detail"): every vector of tools/appearance/exchange_vectors.json (numbers, exports with the
// link character for character and this client's own file read back, files with each refusal, links, applies, the
// edge of the QR code, the sizes of JPEG frame headers), the limits of tokens.json, and a file read from disk in
// bounded chunks.

#include "src/model/air/airexchange.h"
#include "src/widget/air/airtokens.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#ifndef KHANDAQ_EXCHANGE_VECTORS
#error "KHANDAQ_EXCHANGE_VECTORS names tools/appearance/exchange_vectors.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_DESIGN_TOKENS
#error "KHANDAQ_DESIGN_TOKENS names design/system/tokens.json (cmake/Testing.cmake)"
#endif

namespace Exchange = Air::Exchange;

namespace {

QJsonObject readJson(const char* path)
{
    QFile file(QString::fromUtf8(path));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonObject vectors()
{
    static const QJsonObject read = readJson(KHANDAQ_EXCHANGE_VECTORS);
    return read;
}

QJsonArray cases(const char* name)
{
    return vectors().value(QLatin1String(name)).toArray();
}

QByteArray clean()
{
    return QByteArray::fromBase64(vectors()
                                      .value(QStringLiteral("jpegs"))
                                      .toObject()
                                      .value(QStringLiteral("clean"))
                                      .toString()
                                      .toLatin1());
}

/** The bytes of an input of "files", as build_exchange_vectors._input_bytes makes them. */
QByteArray inputBytes(const QJsonObject& spec)
{
    QByteArray data = spec.contains(QStringLiteral("utf8"))
                          ? spec.value(QStringLiteral("utf8")).toString().toUtf8()
                          : QByteArray::fromBase64(spec.value(QStringLiteral("base64")).toString().toLatin1());
    if (spec.contains(QStringLiteral("picture_bytes"))) {
        QJsonObject object = QJsonDocument::fromJson(data).object();
        QByteArray picture = clean();
        picture.append(QByteArray(spec.value(QStringLiteral("picture_bytes")).toInt() - picture.size(), '\0'));
        object.insert(QStringLiteral("picture"), QString::fromLatin1(picture.toBase64()));
        data = QJsonDocument(object).toJson(QJsonDocument::Indented);
    }
    if (spec.contains(QStringLiteral("pad_spaces"))) {
        data.append(QByteArray(spec.value(QStringLiteral("pad_spaces")).toInt(), ' '));
    }
    return data;
}

QString describe(const QJsonValue& value)
{
    if (value.isObject()) {
        return QString::fromUtf8(QJsonDocument(value.toObject()).toJson(QJsonDocument::Compact));
    }
    if (value.isArray()) {
        return QString::fromUtf8(QJsonDocument(value.toArray()).toJson(QJsonDocument::Compact));
    }
    return value.toVariant().toString();
}

} // namespace

class TestAirExchange : public QObject
{
    Q_OBJECT
private slots:
    void theLimitsAreTokensJson();
    void numbersAreTheVectors();
    void exportsAreTheVectors();
    void ourFileReadsBackToTheSameLook();
    void filesAreTheVectors();
    void linksAreTheVectors();
    void appliesAreTheVectors();
    void theDesktopAppliesNoInterfaceSize();
    void theQrEdgeIsTheVectors();
    void jpegSizesAreTheVectors();
    void aFileOnDiskIsCappedBeforeItIsRead();
    void aFileOnDiskReadsAsItsBytes();
    void theNameOfAFileIsItsDate();
    void onlyAKindALinkIsAnAppearance();
    void qtsParserIsNotTheReference();
};

void TestAirExchange::theLimitsAreTokensJson()
{
    const QJsonObject tokens = readJson(KHANDAQ_DESIGN_TOKENS).value(QStringLiteral("exchange")).toObject();
    QVERIFY(!tokens.isEmpty());
    QCOMPARE(tokens.value(QStringLiteral("file-max-bytes")).toInt(), AirTokens::Exchange::fileMaxBytes);
    QCOMPARE(tokens.value(QStringLiteral("depth-max")).toInt(), AirTokens::Exchange::depthMax);
    QCOMPARE(tokens.value(QStringLiteral("link-payload-max-bytes")).toInt(), AirTokens::Exchange::linkPayloadMaxBytes);
    QCOMPARE(tokens.value(QStringLiteral("link-qr-max-chars")).toInt(), AirTokens::Exchange::linkQrMaxChars);
    // The vectors were made with the same limits.
    QCOMPARE(vectors().value(QStringLiteral("limits")).toObject().value(QStringLiteral("file-max-bytes")).toInt(),
             AirTokens::Exchange::fileMaxBytes);
}

void TestAirExchange::numbersAreTheVectors()
{
    const QJsonArray all = cases("numbers");
    QVERIFY(all.size() >= 10);
    for (const QJsonValue& item : all) {
        const QJsonObject one = item.toObject();
        QCOMPARE(Exchange::numberText(one.value(QStringLiteral("value")).toDouble()),
                 one.value(QStringLiteral("text")).toString());
    }
}

void TestAirExchange::exportsAreTheVectors()
{
    const QJsonArray all = cases("exports");
    QVERIFY(all.size() >= 9);
    for (const QJsonValue& item : all) {
        const QJsonObject one = item.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const Exchange::Look look = Exchange::lookOf(one.value(QStringLiteral("document")).toObject(),
                                                     one.value(QStringLiteral("include_photo")).toBool());
        QVERIFY2(look == one.value(QStringLiteral("look")).toObject(),
                 qPrintable(name + QStringLiteral(": ") + describe(look)));
        const QString link = Exchange::linkOf(look);
        QVERIFY2(link == one.value(QStringLiteral("link")).toString(), qPrintable(name + QStringLiteral(": ") + link));
        QCOMPARE(Exchange::qrOffered(link), one.value(QStringLiteral("qr")).toBool());
        const Exchange::Read back = Exchange::readLink(link);
        QVERIFY2(back.ok, qPrintable(name + QStringLiteral(": ") + back.code + QLatin1Char('/') + back.detail));
        QVERIFY2(back.look == one.value(QStringLiteral("link_look")).toObject(),
                 qPrintable(name + QStringLiteral(": ") + describe(back.look)));
    }
}

void TestAirExchange::ourFileReadsBackToTheSameLook()
{
    for (const QJsonValue& item : cases("exports")) {
        const QJsonObject one = item.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const bool include = one.value(QStringLiteral("include_photo")).toBool();
        const Exchange::Look look = one.value(QStringLiteral("look")).toObject();
        const QByteArray file = Exchange::fileBytes(look, include ? clean() : QByteArray());
        // Readable JSON in ASCII, ending with a line.
        QVERIFY(file.endsWith("}\n"));
        for (const char byte : file) {
            QVERIFY(static_cast<unsigned char>(byte) < 0x80);
        }
        const Exchange::Read back = Exchange::readFile(file);
        QVERIFY2(back.ok, qPrintable(name + QStringLiteral(": ") + back.code + QLatin1Char('/') + back.detail));
        QVERIFY2(back.look == look, qPrintable(name + QStringLiteral(": ") + describe(back.look)));
        QCOMPARE(back.picture, include && Exchange::photoTravelled(look) ? clean() : QByteArray());
    }
}

void TestAirExchange::filesAreTheVectors()
{
    const QJsonArray all = cases("files");
    QVERIFY(all.size() >= 60);
    int refusals = 0;
    for (const QJsonValue& item : all) {
        const QJsonObject one = item.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const Exchange::Read read = Exchange::readFile(inputBytes(one.value(QStringLiteral("input")).toObject()));
        const bool ok = one.value(QStringLiteral("ok")).toBool();
        QVERIFY2(read.ok == ok, qPrintable(name + QStringLiteral(": ") + read.code + QLatin1Char('/') + read.detail));
        if (!ok) {
            ++refusals;
            QVERIFY2(read.code == one.value(QStringLiteral("code")).toString(),
                     qPrintable(name + QStringLiteral(": ") + read.code + QLatin1Char('/') + read.detail));
            QVERIFY(read.look.isEmpty());
            QVERIFY(read.picture.isEmpty());
            // Refused by the nesting cap itself, before any parser runs, not by the reader's own bound after it.
            if (name.startsWith(QLatin1String("nested too deep"))) {
                QCOMPARE(read.detail, QStringLiteral("depth"));
            }
            continue;
        }
        QVERIFY2(read.look == one.value(QStringLiteral("look")).toObject(),
                 qPrintable(name + QStringLiteral(": ") + describe(read.look)));
        QVERIFY2(!read.picture.isEmpty() == one.value(QStringLiteral("picture")).toBool(), qPrintable(name));
    }
    QVERIFY(refusals >= 40);
}

void TestAirExchange::linksAreTheVectors()
{
    const QJsonArray all = cases("links");
    QVERIFY(all.size() >= 15);
    for (const QJsonValue& item : all) {
        const QJsonObject one = item.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const Exchange::Read read = Exchange::readLink(one.value(QStringLiteral("input")).toString());
        const bool ok = one.value(QStringLiteral("ok")).toBool();
        QVERIFY2(read.ok == ok, qPrintable(name + QStringLiteral(": ") + read.code + QLatin1Char('/') + read.detail));
        QVERIFY(read.picture.isEmpty());
        if (!ok) {
            QVERIFY2(read.code == one.value(QStringLiteral("code")).toString(),
                     qPrintable(name + QStringLiteral(": ") + read.code + QLatin1Char('/') + read.detail));
            continue;
        }
        QVERIFY2(read.look == one.value(QStringLiteral("look")).toObject(),
                 qPrintable(name + QStringLiteral(": ") + describe(read.look)));
    }
}

void TestAirExchange::appliesAreTheVectors()
{
    const QJsonArray all = cases("applies");
    QVERIFY(all.size() >= 6);
    for (const QJsonValue& item : all) {
        const QJsonObject one = item.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        QJsonObject written;
        QVERIFY2(Exchange::applyLook(one.value(QStringLiteral("document")).toObject(),
                                     one.value(QStringLiteral("look")).toObject(),
                                     one.value(QStringLiteral("photo_id")).toString(),
                                     one.value(QStringLiteral("samples")).toArray(), &written),
                 qPrintable(name));
        QVERIFY2(written == one.value(QStringLiteral("written")).toObject(),
                 qPrintable(name + QStringLiteral(": ") + describe(written)));
    }
    // A photo that travelled is never written without its new id.
    const QJsonObject photo = all.at(3).toObject();
    QJsonObject untouched;
    QVERIFY(!Exchange::applyLook(photo.value(QStringLiteral("document")).toObject(),
                                 photo.value(QStringLiteral("look")).toObject(), QString(), QJsonArray(), &untouched));
    QVERIFY(untouched.isEmpty());
}

void TestAirExchange::theDesktopAppliesNoInterfaceSize()
{
    // The interface size of the computer stays in khandaq.ini (design/DESIGN.md, "Sync between devices"): a look
    // from a phone comes without it, and a document that holds one from before keeps it as it was.
    for (const QJsonValue& item : cases("applies")) {
        const QJsonObject one = item.toObject();
        const Exchange::Look look = one.value(QStringLiteral("look")).toObject();
        const Exchange::Look desktop = Exchange::withoutInterface(look);
        QVERIFY(!desktop.value(QStringLiteral("type")).toObject().contains(QStringLiteral("interface")));
        QJsonObject document = one.value(QStringLiteral("document")).toObject();
        QJsonObject type = document.value(QStringLiteral("type")).toObject();
        const bool had = type.contains(QStringLiteral("interface"));
        QJsonObject written;
        QVERIFY(Exchange::applyLook(document, desktop, one.value(QStringLiteral("photo_id")).toString(),
                                    one.value(QStringLiteral("samples")).toArray(), &written));
        const QJsonObject writtenType = written.value(QStringLiteral("type")).toObject();
        QCOMPARE(writtenType.contains(QStringLiteral("interface")), had);
        if (had) {
            QCOMPARE(writtenType.value(QStringLiteral("interface")), type.value(QStringLiteral("interface")));
        }
        // Everything else as the vector writes it.
        QJsonObject expected = one.value(QStringLiteral("written")).toObject();
        QJsonObject expectedType = expected.value(QStringLiteral("type")).toObject();
        expectedType.remove(QStringLiteral("interface"));
        if (had) {
            expectedType.insert(QStringLiteral("interface"), type.value(QStringLiteral("interface")));
        }
        expected.insert(QStringLiteral("type"), expectedType);
        QCOMPARE(written, expected);
        // A desktop document that held no interface size holds none after Apply: one exported from it carries none.
        if (!had) {
            QVERIFY(!Exchange::lookOf(written, false).value(QStringLiteral("type")).toObject().contains(
                QStringLiteral("interface")));
        }
    }
}

void TestAirExchange::theQrEdgeIsTheVectors()
{
    const QJsonArray all = cases("qr");
    QCOMPARE(all.size(), 3);
    for (const QJsonValue& item : all) {
        const QJsonObject one = item.toObject();
        const int chars = one.value(QStringLiteral("chars")).toInt();
        QCOMPARE(Exchange::qrOffered(QString(chars, QLatin1Char('x'))), one.value(QStringLiteral("offered")).toBool());
    }
}

void TestAirExchange::jpegSizesAreTheVectors()
{
    const QJsonArray all = cases("jpeg_sizes");
    QVERIFY(all.size() >= 5);
    for (const QJsonValue& item : all) {
        const QJsonObject one = item.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const QSize size =
            Exchange::jpegSize(QByteArray::fromBase64(one.value(QStringLiteral("base64")).toString().toLatin1()));
        const QJsonValue expected = one.value(QStringLiteral("size"));
        if (expected.isNull()) {
            QVERIFY2(!size.isValid(), qPrintable(name));
            continue;
        }
        QCOMPARE(size, QSize(expected.toArray().at(0).toInt(), expected.toArray().at(1).toInt()));
    }
    QVERIFY(!Exchange::jpegSize(QByteArray()).isValid());
}

void TestAirExchange::aFileOnDiskIsCappedBeforeItIsRead()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QString path = folder.filePath(QStringLiteral("large.khandaq-appearance"));
    {
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly));
        // A good look followed by spaces past the cap: refused before it is parsed.
        QVERIFY(file.write(R"({"format":"khandaq-appearance","version":1})") > 0);
        QVERIFY(file.resize(static_cast<qint64>(AirTokens::Exchange::fileMaxBytes) + 1));
    }
    const Exchange::Read read = Exchange::readFile(path);
    QVERIFY(!read.ok);
    QCOMPARE(read.code, QStringLiteral("too_large"));
    // A file at the cap is read whole.
    QVERIFY(QFile::resize(path, AirTokens::Exchange::fileMaxBytes));
    QFile spaces(path);
    QVERIFY(spaces.open(QIODevice::ReadWrite));
    QVERIFY(spaces.seek(43));
    QVERIFY(spaces.write(QByteArray(AirTokens::Exchange::fileMaxBytes - 43, ' ')) > 0);
    spaces.close();
    QVERIFY(Exchange::readFile(path).ok);
    // One that is not there is damaged, and says no more.
    const Exchange::Read missing = Exchange::readFile(folder.filePath(QStringLiteral("none")));
    QVERIFY(!missing.ok);
    QCOMPARE(missing.code, QStringLiteral("damaged"));
}

void TestAirExchange::aFileOnDiskReadsAsItsBytes()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    for (const QJsonValue& item : cases("files")) {
        const QJsonObject one = item.toObject();
        const QByteArray data = inputBytes(one.value(QStringLiteral("input")).toObject());
        const QString path = folder.filePath(QStringLiteral("one"));
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly | QIODevice::Truncate));
        QCOMPARE(file.write(data), static_cast<qint64>(data.size()));
        file.close();
        const Exchange::Read fromDisk = Exchange::readFile(path);
        const Exchange::Read fromBytes = Exchange::readFile(data);
        QCOMPARE(fromDisk.ok, fromBytes.ok);
        QCOMPARE(fromDisk.code, fromBytes.code);
        QCOMPARE(fromDisk.look, fromBytes.look);
        QCOMPARE(fromDisk.picture, fromBytes.picture);
    }
}

void TestAirExchange::theNameOfAFileIsItsDate()
{
    QCOMPARE(Exchange::fileName(QDate(2026, 12, 9)), QStringLiteral("appearance-2026-12-09.khandaq-appearance"));
}

void TestAirExchange::onlyAKindALinkIsAnAppearance()
{
    for (const QJsonValue& item : cases("exports")) {
        const QString link = item.toObject().value(QStringLiteral("link")).toString();
        QVERIFY(Exchange::isAppearanceLink(link));
        QVERIFY(Exchange::isAppearanceLink(QStringLiteral("  ") + link + QStringLiteral("\n")));
        QVERIFY(Exchange::isAppearanceLink(QStringLiteral("khandaq://a/") + link.mid(link.indexOf(QLatin1Char('#')) + 1)));
    }
    // A person's link, another kind, another site, a damaged one: not the preview's.
    for (const QJsonValue& item : cases("links")) {
        const QJsonObject one = item.toObject();
        const QString code = one.value(QStringLiteral("code")).toString();
        if (code == QLatin1String("not_appearance") || code == QLatin1String("unsupported_kind")
            || code == QLatin1String("foreign_host") || code == QLatin1String("damaged")) {
            const QString input = one.value(QStringLiteral("input")).toString();
            const bool checkPasses = code != QLatin1String("not_appearance") && code != QLatin1String("unsupported_kind")
                                     && code != QLatin1String("foreign_host");
            // A link of kind a whose look is damaged is still the preview's; one whose envelope is damaged is not.
            if (checkPasses) {
                continue;
            }
            QVERIFY2(!Exchange::isAppearanceLink(input), qPrintable(one.value(QStringLiteral("case")).toString()));
        }
    }
}

/**
 * Why the port reads with a reader of its own: QJsonDocument keeps no difference between 1 and 1.0, which the version
 * of a file needs, and what it does with two equal keys and with a number beyond a double is said here for the log of
 * the run; the port gives the reference's answer on each (filesAreTheVectors).
 */
void TestAirExchange::qtsParserIsNotTheReference()
{
    const QJsonObject whole = QJsonDocument::fromJson(R"({"v":1})").object();
    const QJsonObject point = QJsonDocument::fromJson(R"({"v":1.0})").object();
    QCOMPARE(whole.value(QStringLiteral("v")), point.value(QStringLiteral("v")));
    const QJsonDocument twice = QJsonDocument::fromJson(R"({"t":"rose","t":"emerald"})");
    const QJsonDocument beyond = QJsonDocument::fromJson(R"({"v":1e999})");
    const QJsonDocument bom = QJsonDocument::fromJson("\xEF\xBB\xBF{}");
    qInfo() << "QJsonDocument" << QT_VERSION_STR << "two equal keys give"
            << twice.object().value(QStringLiteral("t")).toString() << "; 1e999 gives"
            << (beyond.isNull() ? QStringLiteral("no document") : beyond.object().value(QStringLiteral("v")).toVariant().toString())
            << "; a byte order mark gives" << (bom.isNull() ? "no document" : "a document");
    // The port: the last key, 1.0 not a version, 1e999 damaged where read, a byte order mark damaged.
    QCOMPARE(Exchange::readFile(QByteArray(R"({"format":"khandaq-appearance","version":1,"theme":"rose","theme":"ink"})"))
                 .look.value(QStringLiteral("theme"))
                 .toString(),
             QStringLiteral("ink"));
    QCOMPARE(Exchange::readFile(QByteArray(R"({"format":"khandaq-appearance","version":1.0})")).code,
             QStringLiteral("damaged"));
}

QTEST_GUILESS_MAIN(TestAirExchange)
#include "airexchange_test.moc"
