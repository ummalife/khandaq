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

#include "src/model/names/namerules.h"

#include <QCryptographicHash>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTranslator>
#include <QtTest/QtTest>

#include <memory>

/**
 * docs/NAMES.md §12.1: every vector of tools/names/name_vectors.json (copied byte for byte into
 * test/model/fixtures/names/), in English and Russian, against the port in src/model/names; the
 * properties every client relies on, over every code point of the BMP and a sample of the others;
 * and the two copies (vectors, class table) against tools/names when the tree has it.
 */
class TestNameRules : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void cleanupTestCase();

    void copiesAreTheContractsFiles_data();
    void copiesAreTheContractsFiles();
    void tableAndVectorsAreOneVersion();

    void ownName_data();
    void ownName();
    void username_data();
    void username();
    void incomingName_data();
    void incomingName();
    void displayText_data();
    void displayText();
    void fileName_data();
    void fileName();
    void incomingHandle_data();
    void incomingHandle();

    void propertiesHoldForEveryCodePoint();
    void classesComeFromTheTableNotFromQt();
    void cutsNeverSplitACodePoint();
    void isolationWrapsTheValue();
    void keptNamesShowAsTheyWouldNow();
    void standInsOfOtherClientsAreNoName();
    void aFallbackLabelShowsInTheLanguageOfNow_data();
    void aFallbackLabelShowsInTheLanguageOfNow();
    void sharedNamesTakeTheKeySuffix();
    void sharedName_data();
    void sharedName();
    void sharedNamesAreComparedNoStricterThanByLetterCase();

private:
    QJsonObject vectors;
    std::unique_ptr<QTranslator> russian;

    void useRussian(bool on);
    static QJsonObject paramsOf(const Names::Verdict& verdict);
    void addCaseRows(const QString& field);
    void checkVerdict(const QJsonObject& want, const Names::Verdict& got);
};

namespace {

const QString tablePath = QStringLiteral(":/names/name_char_classes.json");
const QString vectorsPath = QStringLiteral(":/names-test/name_vectors.json");

/** A case's input: a string, raw Tox bytes (input_hex) or UTF-16 code units (input_utf16). */
struct CaseInput
{
    bool bytes = false;
    QByteArray raw;
    QString text;
};

CaseInput inputOf(const QJsonObject& item)
{
    CaseInput input;
    if (item.contains(QStringLiteral("input_hex"))) {
        input.bytes = true;
        input.raw = QByteArray::fromHex(item.value(QStringLiteral("input_hex")).toString().toLatin1());
    } else if (item.contains(QStringLiteral("input_utf16"))) {
        for (const QJsonValue& unit : item.value(QStringLiteral("input_utf16")).toArray()) {
            input.text.append(QChar(static_cast<ushort>(unit.toInt())));
        }
    } else {
        input.text = item.value(QStringLiteral("input")).toString();
    }
    return input;
}

QByteArray sha256Of(const QString& path)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QByteArray();
    }
    return QCryptographicHash::hash(file.readAll(), QCryptographicHash::Sha256).toHex();
}

QJsonObject readJson(const QString& path)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

char classOf(uint codePoint)
{
    return static_cast<char>(Names::classify(codePoint));
}

QString printable(const QString& text)
{
    QString out;
    for (const uint codePoint : text.toUcs4()) {
        if (codePoint >= 0x20 && codePoint < 0x7F) {
            out.append(QChar(static_cast<ushort>(codePoint)));
        } else {
            out.append(QStringLiteral("<U+%1>").arg(codePoint, 4, 16, QLatin1Char('0')).toUpper());
        }
    }
    return out;
}

} // namespace

void TestNameRules::initTestCase()
{
    Q_INIT_RESOURCE(namevectors);
    Q_INIT_RESOURCE(translations);
    vectors = readJson(vectorsPath);
    QVERIFY2(!vectors.isEmpty(), "the vectors are not in the test's resources");
    QVERIFY2(Names::tableLoaded(), "the class table did not load");
    russian.reset(new QTranslator);
    QVERIFY(russian->load(QStringLiteral("ru"), QStringLiteral(":translations/")));
}

void TestNameRules::cleanupTestCase()
{
    useRussian(false);
}

void TestNameRules::useRussian(bool on)
{
    QCoreApplication::removeTranslator(russian.get());
    if (on) {
        QCoreApplication::installTranslator(russian.get());
    }
}

void TestNameRules::copiesAreTheContractsFiles_data()
{
    QTest::addColumn<QString>("copy");
    QTest::addColumn<QString>("original");
    const QString tools = QStringLiteral(KHANDAQ_NAMES_TOOLS_DIR);
    QTest::newRow("class table") << tablePath << tools + QStringLiteral("/name_char_classes.json");
    QTest::newRow("vectors") << vectorsPath << tools + QStringLiteral("/name_vectors.json");
}

void TestNameRules::copiesAreTheContractsFiles()
{
    QFETCH(QString, copy);
    QFETCH(QString, original);
    if (!QFile::exists(original)) {
        // The Windows build exports khandaq-desktop alone; scripts/check-names-desktop.py
        // compares the copies there too.
        QSKIP("tools/names is not beside this tree");
    }
    const QByteArray copied = sha256Of(copy);
    QVERIFY(!copied.isEmpty());
    QCOMPARE(copied, sha256Of(original));
}

void TestNameRules::tableAndVectorsAreOneVersion()
{
    const QJsonObject table = readJson(tablePath);
    QCOMPARE(table.value(QStringLiteral("contract_version")).toInt(), 2);
    QCOMPARE(vectors.value(QStringLiteral("contract_version")).toInt(), 2);
    QCOMPARE(table.value(QStringLiteral("unicode_version")).toString(),
             vectors.value(QStringLiteral("unicode_version")).toString());
    const QJsonObject limits = vectors.value(QStringLiteral("limits")).toObject();
    QCOMPARE(limits.value(QStringLiteral("max_code_points")).toInt(), Names::maxCodePoints);
    QCOMPARE(limits.value(QStringLiteral("max_utf8_bytes")).toInt(), Names::maxUtf8Bytes);
    QCOMPARE(limits.value(QStringLiteral("max_marks_per_letter")).toInt(), Names::maxMarksPerLetter);
    // 224 names, 12 display texts, 15 file names, 16 handles, 64 pairs of names: none may go
    // missing from a copy.
    QCOMPARE(vectors.value(QStringLiteral("cases")).toArray().size(), 224);
    QCOMPARE(vectors.value(QStringLiteral("display_text_cases")).toArray().size(), 12);
    QCOMPARE(vectors.value(QStringLiteral("file_name_cases")).toArray().size(), 15);
    QCOMPARE(vectors.value(QStringLiteral("handle_cases")).toArray().size(), 16);
    QCOMPARE(vectors.value(QStringLiteral("shared_name_cases")).toArray().size(), 64);
}

QJsonObject TestNameRules::paramsOf(const Names::Verdict& verdict)
{
    return QJsonObject::fromVariantMap(verdict.params);
}

void TestNameRules::addCaseRows(const QString& field)
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors.value(QStringLiteral("cases")).toArray()) {
        const QJsonObject item = value.toObject();
        if (field.isEmpty() || item.contains(field)) {
            const QByteArray id = item.value(QStringLiteral("id")).toString().toUtf8();
            QTest::newRow(id.constData()) << item;
        }
    }
}

void TestNameRules::checkVerdict(const QJsonObject& want, const Names::Verdict& got)
{
    QCOMPARE(got.valid, want.value(QStringLiteral("valid")).toBool());
    const QJsonValue code = want.value(QStringLiteral("code"));
    QCOMPARE(got.code, code.isNull() ? QString() : code.toString());
    QCOMPARE(QJsonDocument(paramsOf(got)).toJson(QJsonDocument::Compact),
             QJsonDocument(want.value(QStringLiteral("params")).toObject())
                 .toJson(QJsonDocument::Compact));
    if (got.valid) {
        QCOMPARE(printable(got.normalized),
                 printable(want.value(QStringLiteral("normalized")).toString()));
        QVERIFY(Names::errorText(got).isEmpty());
        return;
    }
    useRussian(false);
    QCOMPARE(Names::errorText(got), want.value(QStringLiteral("message_en")).toString());
    useRussian(true);
    const QString russianText = Names::errorText(got);
    useRussian(false);
    QCOMPARE(russianText, want.value(QStringLiteral("message_ru")).toString());
}

void TestNameRules::ownName_data()
{
    addCaseRows(QStringLiteral("own"));
}

void TestNameRules::ownName()
{
    QFETCH(QJsonObject, item);
    const CaseInput input = inputOf(item);
    QVERIFY(!input.bytes);
    checkVerdict(item.value(QStringLiteral("own")).toObject(),
                 Names::validateOwnName(input.text, Names::Kind::Display));
}

void TestNameRules::username_data()
{
    addCaseRows(QStringLiteral("username"));
}

void TestNameRules::username()
{
    QFETCH(QJsonObject, item);
    const CaseInput input = inputOf(item);
    checkVerdict(item.value(QStringLiteral("username")).toObject(),
                 Names::validateOwnName(input.text, Names::Kind::Username));
}

void TestNameRules::incomingName_data()
{
    addCaseRows(QString());
}

void TestNameRules::incomingName()
{
    QFETCH(QJsonObject, item);
    const CaseInput input = inputOf(item);
    const QJsonObject want = item.value(QStringLiteral("incoming")).toObject();
    const QString key = vectors.value(QStringLiteral("fallback_public_key")).toString();
    const QString cleaned = input.bytes ? Names::sanitizeIncomingName(input.raw)
                                        : Names::sanitizeIncomingName(input.text);
    QCOMPARE(printable(cleaned), printable(want.value(QStringLiteral("name")).toString()));
    QCOMPARE(cleaned.isEmpty(), want.value(QStringLiteral("fallback")).toBool());
    const QString raw = input.bytes ? Names::decodeWire(input.raw) : input.text;
    if (want.contains(QStringLiteral("display_en"))) {
        useRussian(false);
        QCOMPARE(Names::displayName(raw, key, Names::Role::Member),
                 want.value(QStringLiteral("display_en")).toString());
    }
    if (want.contains(QStringLiteral("display_ru"))) {
        useRussian(true);
        const QString shown = Names::displayName(raw, key, Names::Role::Member);
        useRussian(false);
        QCOMPARE(shown, want.value(QStringLiteral("display_ru")).toString());
    }
    if (want.contains(QStringLiteral("handle"))) {
        QCOMPARE(Names::mentionHandle(cleaned, key), want.value(QStringLiteral("handle")).toString());
    }
    // What every client relies on (the reference checks the same for every case).
    QCOMPARE(printable(Names::sanitizeIncomingName(cleaned)), printable(cleaned));
    if (!cleaned.isEmpty()) {
        const Names::Verdict again = Names::validateOwnName(cleaned);
        QVERIFY2(again.valid, qPrintable(again.code));
        QCOMPARE(printable(again.normalized), printable(cleaned));
    }
    if (!input.bytes) {
        const Names::Verdict own = Names::validateOwnName(input.text);
        if (own.valid) {
            QCOMPARE(printable(cleaned), printable(own.normalized));
        }
    }
}

void TestNameRules::displayText_data()
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors.value(QStringLiteral("display_text_cases")).toArray()) {
        const QJsonObject item = value.toObject();
        QTest::newRow(item.value(QStringLiteral("id")).toString().toUtf8().constData()) << item;
    }
}

void TestNameRules::displayText()
{
    QFETCH(QJsonObject, item);
    const CaseInput input = inputOf(item);
    const QString shown = input.bytes ? Names::sanitizeDisplayText(input.raw)
                                      : Names::sanitizeDisplayText(input.text);
    QCOMPARE(printable(shown), printable(item.value(QStringLiteral("display")).toString()));
}

/** NAMES.md §8 (12.12.2026): the name a file's entry shows; empty where the word File stands. */
void TestNameRules::fileName_data()
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors.value(QStringLiteral("file_name_cases")).toArray()) {
        const QJsonObject item = value.toObject();
        QTest::newRow(item.value(QStringLiteral("id")).toString().toUtf8().constData()) << item;
    }
}

void TestNameRules::fileName()
{
    QFETCH(QJsonObject, item);
    const CaseInput input = inputOf(item);
    const QString shown =
        input.bytes ? Names::shownFileName(input.raw) : Names::shownFileName(input.text);
    QCOMPARE(printable(shown), printable(item.value(QStringLiteral("shows")).toString()));
}

void TestNameRules::incomingHandle_data()
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors.value(QStringLiteral("handle_cases")).toArray()) {
        const QJsonObject item = value.toObject();
        QTest::newRow(item.value(QStringLiteral("id")).toString().toUtf8().constData()) << item;
    }
}

void TestNameRules::incomingHandle()
{
    QFETCH(QJsonObject, item);
    const QString got = Names::incomingHandle(item.value(QStringLiteral("handle")).toString());
    const QJsonValue want = item.value(QStringLiteral("result"));
    if (want.isNull()) {
        QVERIFY2(got.isNull(), qPrintable(printable(got)));
    } else {
        QCOMPARE(printable(got), printable(want.toString()));
    }
}

void TestNameRules::propertiesHoldForEveryCodePoint()
{
    // name_fuzz.py P1 to P3: every code point of the BMP and every 7th beyond it, alone, between
    // two letters, and beside connectors and a digit. A failure names the first code point that
    // breaks a property.
    int checked = 0;
    for (uint codePoint = 0; codePoint <= 0x10FFFF; codePoint += codePoint < 0x10000 ? 1 : 7) {
        if (codePoint >= 0xD800 && codePoint <= 0xDFFF) {
            continue;
        }
        const QString single = QString::fromUcs4(&codePoint, 1);
        const QStringList texts{single, QStringLiteral("a") + single + QStringLiteral("b"),
                                QStringLiteral("a-") + single + QStringLiteral("'b2") + single
                                    + QStringLiteral("-c")};
        for (const QString& text : texts) {
            const QString cleaned = Names::sanitizeIncomingName(text);
            if (Names::sanitizeIncomingName(cleaned) != cleaned) {
                QFAIL(qPrintable(QStringLiteral("P1 not idempotent: ") + printable(text)));
            }
            if (!cleaned.isEmpty()) {
                const Names::Verdict verdict = Names::validateOwnName(cleaned);
                if (!verdict.valid || verdict.normalized != cleaned) {
                    QFAIL(qPrintable(QStringLiteral("P2 cleaned fails: ") + printable(text)
                                     + QLatin1Char(' ') + verdict.code));
                }
            }
            const Names::Verdict own = Names::validateOwnName(text);
            if (own.valid && own.normalized != cleaned) {
                QFAIL(qPrintable(QStringLiteral("P3 a valid name changes: ") + printable(text)));
            }
            ++checked;
        }
    }
    QVERIFY(checked > 3 * 0xF000);
}

void TestNameRules::classesComeFromTheTableNotFromQt()
{
    // Unicode 15.1 letters Qt 5.12 and 5.15 do not know (Cn there): the table makes them letters.
    QCOMPARE(classOf(0x11F04), 'L'); // KAWI LETTER A (15.0)
    QCOMPARE(Names::scriptOf(0x11F04), QStringLiteral("Kawi"));
    QCOMPARE(classOf(0x1E4D0), 'L'); // NAG MUNDARI LETTER O (15.0)
    // The order of the tests: U+3164 is a letter (Lo) but default ignorable, so invisible first;
    // U+00A0 is White_Space before it is Zs; U+FFFD is unsupported though it is a symbol (So).
    QCOMPARE(classOf(0x3164), 'I');
    QCOMPARE(classOf(0x00A0), 'W');
    QCOMPARE(classOf(0xFFFD), 'U');
    QCOMPARE(classOf(0x20), '_');
    QCOMPARE(classOf(0x0301), 'M');
    QCOMPARE(classOf(0xFF21), 'C'); // FULLWIDTH LATIN CAPITAL A
    // Decimal digits are class D with the script of their system; a styled one is class C, and any
    // other number class N, without a script.
    QCOMPARE(classOf('7'), 'D');
    QCOMPARE(Names::scriptOf('7'), QStringLiteral("Common"));
    QCOMPARE(classOf(0x0667), 'D');
    QCOMPARE(Names::scriptOf(0x0667), QStringLiteral("Arabic"));
    QCOMPARE(classOf(0x09E6), 'D'); // BENGALI DIGIT ZERO
    QCOMPARE(Names::scriptOf(0x09E6), QStringLiteral("Bengali"));
    QCOMPARE(classOf(0x11F50), 'D'); // KAWI DIGIT ZERO (15.0)
    QCOMPARE(classOf(0xFF17), 'C'); // FULLWIDTH DIGIT SEVEN
    QCOMPARE(classOf(0x00B2), 'N'); // SUPERSCRIPT TWO
    QCOMPARE(classOf(0x2168), 'N'); // ROMAN NUMERAL NINE
    QCOMPARE(Names::scriptOf(0x2168), QString());
    // The connectors are punctuation as before: the rules, not the table, keep them between letters.
    for (const uint connector : {0x002Du, 0x2010u, 0x0027u, 0x2019u}) {
        QCOMPARE(classOf(connector), 'P');
    }
    QCOMPARE(classOf(0x110000), 'U');
}

void TestNameRules::cutsNeverSplitACodePoint()
{
    // 127 ASCII letters and a 4-byte emoji: 128 bytes would split it.
    const uint smile = 0x1F600;
    const QString emoji = QString::fromUcs4(&smile, 1);
    const QString text = QString(127, QLatin1Char('a')) + emoji;
    QCOMPARE(Names::utf8Prefix(text, 128), QByteArray(127, 'a'));
    QCOMPARE(Names::utf8Prefix(text, 131), text.toUtf8());
    QCOMPARE(Names::utf8Prefix(QStringLiteral("abc"), 0), QByteArray());
    // Cyrillic: two bytes each, an odd limit takes the whole letters only.
    const QString cyrillic = QString(3, QChar(0x0418));
    QCOMPARE(Names::utf8Prefix(cyrillic, 5), QString(2, QChar(0x0418)).toUtf8());
    // UTF-16: the high half of a pair never stays alone at the cut.
    QCOMPARE(Names::clipUtf16(text, 128), QString(127, QLatin1Char('a')));
    QCOMPARE(Names::clipUtf16(text, 129), text);
    QCOMPARE(Names::clipUtf16(QStringLiteral("abc"), 2), QStringLiteral("ab"));
    // Tox bytes with a zero inside are read whole (docs/NAMES.md §5.1 step 1).
    QCOMPARE(Names::decodeWire(QByteArray("Ali\0<b>", 7)).size(), 7);
}

void TestNameRules::isolationWrapsTheValue()
{
    const QString isolated = Names::isolate(QStringLiteral("Eve"));
    QCOMPARE(isolated.size(), 5);
    QCOMPARE(isolated.at(0).unicode(), Names::firstStrongIsolate);
    QCOMPARE(isolated.at(4).unicode(), Names::popDirectionalIsolate);
    QCOMPARE(isolated.mid(1, 3), QStringLiteral("Eve"));
}

/**
 * KHANDAQ (names, 30.11.2026): a name kept on this device by this or an older version (the history,
 * the local store) shows as a name that comes now; the labels older versions kept for no name show
 * as the fallback label, and a shown name shown again stays (NAMES.md §5.3, §5.4).
 */
void TestNameRules::keptNamesShowAsTheyWouldNow()
{
    const QString key = QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    const QString member = QStringLiteral("Member #9E2A71");
    const QString contact = QStringLiteral("Contact #9E2A71");
    using Names::Role;
    // Cleaned as any name.
    QCOMPARE(Names::keptName(QStringLiteral("<b>Иса</b>"), key, Role::Member), QStringLiteral("b Иса b"));
    QCOMPARE(Names::keptName(QStringLiteral("Maryam B."), key, Role::Member), QStringLiteral("Maryam B"));
    // No name: empty, nothing left, a placeholder, the key and the labels made of it.
    const QString invisible = QString(QChar(0x200B)) + QChar(0x202E);
    for (const QString& none :
         {QString(), QStringLiteral(" "), invisible, QStringLiteral("Khandaq"),
          QStringLiteral("TRIfA 1"), key, key.toLower(), key.left(8), key.left(12), key.right(6)}) {
        QVERIFY2(Names::keptNameIsNone(none, key), qPrintable(none));
        QCOMPARE(Names::keptCleanName(none, key), QString());
        QCOMPARE(Names::keptName(none, key, Role::Member), member);
        QCOMPARE(Names::keptName(none, key, Role::Contact), contact);
    }
    // A shown name shown again stays: a fallback label of either role, a name with its suffix.
    for (const QString& shown : {member, contact, QStringLiteral("Isa #9E2A71")}) {
        QCOMPARE(Names::keptName(shown, key, Role::Member), shown);
        QCOMPARE(Names::keptName(shown, key, Role::Contact), shown);
        QCOMPARE(Names::keptName(Names::keptName(shown, key, Role::Member), key, Role::Member), shown);
    }
    QVERIFY(Names::keptNameIsNone(member, key));
    QVERIFY(!Names::keptNameIsNone(QStringLiteral("Isa #9E2A71"), key));
    QCOMPARE(Names::keptCleanName(QStringLiteral("Isa #9E2A71"), key), QStringLiteral("Isa"));
    // The suffix of another key is a part of the name, cleaned with it.
    QCOMPARE(Names::keptName(QStringLiteral("Member #000000"), key, Role::Member), QStringLiteral("Member 000000"));
    QCOMPARE(Names::keptName(QStringLiteral("Isa #ABCDEF"), key, Role::Member), QStringLiteral("Isa ABCDEF"));
    QCOMPARE(Names::withoutKeySuffix(QStringLiteral("Isa #9E2A71"), key), QStringLiteral("Isa"));
    QCOMPARE(Names::withoutKeySuffix(QStringLiteral("Isa #ABCDEF"), key), QStringLiteral("Isa #ABCDEF"));
    // Without a key, nothing stands for a key.
    QCOMPARE(Names::keptName(QString(), QString(), Role::Member), QString());
    QCOMPARE(Names::keptName(QStringLiteral("Isa"), QString(), Role::Member), QStringLiteral("Isa"));
}

/**
 * KHANDAQ (names, 01.12.2026): the stand-ins the other clients put in for no name are no name, as
 * on the phones: objcTox's "Peer 7" (iOS), and TRIfA's "-1" (Android), which the rules empty.
 */
void TestNameRules::standInsOfOtherClientsAreNoName()
{
    const QString key = QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    const QString member = QStringLiteral("Member #9E2A71");
    using Names::Role;
    for (const QString& standIn : {QStringLiteral("Peer 7"), QStringLiteral("Peer 1234"),
                                   QStringLiteral(" Peer 0 ")}) {
        QVERIFY2(Names::isStandInName(standIn), qPrintable(standIn));
        QCOMPARE(Names::cleanIncomingName(standIn), QString());
        QCOMPARE(Names::shownName(standIn, key, Role::Member), member);
        QCOMPARE(Names::displayName(standIn, key, Role::Contact), QStringLiteral("Contact #9E2A71"));
        QVERIFY(Names::keptNameIsNone(standIn, key));
        QCOMPARE(Names::keptName(standIn, key, Role::Member), member);
    }
    QCOMPARE(Names::cleanIncomingName(QStringLiteral("-1")), QString());
    QCOMPARE(Names::shownName(QStringLiteral("-1"), key, Role::Member), member);
    QVERIFY(Names::keptNameIsNone(QStringLiteral("-1"), key));
    // A name that only starts so is a name: the rules clean it as any other.
    const QString arabicSeven = QStringLiteral("Peer ") + QChar(0x0667);
    for (const QString& name : {QStringLiteral("Peer"), QStringLiteral("Peer7"),
                                QStringLiteral("peer 7"), QStringLiteral("Peer 7a"),
                                QStringLiteral("Peer Gynt"), arabicSeven}) {
        QVERIFY2(!Names::isStandInName(name), qPrintable(name));
        QCOMPARE(Names::cleanIncomingName(name), Names::sanitizeIncomingName(name));
    }
    QCOMPARE(Names::shownName(QStringLiteral("Peer Gynt"), key, Role::Member),
             QStringLiteral("Peer Gynt"));
}

void TestNameRules::aFallbackLabelShowsInTheLanguageOfNow_data()
{
    QTest::addColumn<QString>("language");
    QTest::newRow("ru") << QStringLiteral("ru");
    QTest::newRow("ar") << QStringLiteral("ar");
    QTest::newRow("zh_CN") << QStringLiteral("zh_CN");
}

/**
 * KHANDAQ (names, 01.12.2026): the fallback label is made from the key in the language of the row
 * it stands in, as on the phones: one kept in another language (the history keeps the names it
 * showed) shows in the language of now, of the role it was made for.
 */
void TestNameRules::aFallbackLabelShowsInTheLanguageOfNow()
{
    QFETCH(QString, language);
    const QString key = QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    const QString member = QStringLiteral("Member #9E2A71");
    const QString contact = QStringLiteral("Contact #9E2A71");
    using Names::Role;
    QTranslator translator;
    QVERIFY(translator.load(language, QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&translator);
    const QString keptMember = Names::fallbackLabel(key, Role::Member);
    const QString keptContact = Names::fallbackLabel(key, Role::Contact);
    // Kept in the language, shown in it.
    const bool translated = keptMember != member && keptContact != contact;
    const QString keptAgain = Names::keptName(keptMember, key, Role::Member);
    const QString englishThere = Names::keptName(member, key, Role::Member);
    const QString englishContactThere = Names::keptName(contact, key, Role::Member);
    QCoreApplication::removeTranslator(&translator);
    QVERIFY2(translated, qPrintable(keptMember));
    QCOMPARE(keptAgain, keptMember);
    QCOMPARE(englishThere, keptMember);
    QCOMPARE(englishContactThere, keptContact);
    // Kept in the language, shown in English: no name, the label of now, of its role.
    QVERIFY(Names::keptNameIsNone(keptMember, key));
    QVERIFY(Names::keptNameIsNone(keptContact, key));
    QCOMPARE(Names::keptCleanName(keptContact, key), QString());
    QCOMPARE(Names::keptName(keptMember, key, Role::Member), member);
    QCOMPARE(Names::keptName(keptContact, key, Role::Member), contact);
    QCOMPARE(Names::keptName(keptMember, key, Role::Contact), member);
    // The label of another key is a name with the end of that key, cleaned.
    const QString other = QString(64, QLatin1Char('B'));
    QVERIFY(!Names::keptNameIsNone(Names::fallbackLabel(other, Role::Member), key));
}

/** NAMES.md §5.5: two who show one name each show the end of their key; nobody else does. */
void TestNameRules::sharedNamesTakeTheKeySuffix()
{
    const QStringList keys{QString(64, QLatin1Char('1')), QString(64, QLatin1Char('2')),
                           QString(64, QLatin1Char('3')), QString(64, QLatin1Char('4'))};
    const QStringList names{QStringLiteral("Isa"), QStringLiteral("Yusuf"), QStringLiteral("isa"),
                            QStringLiteral("Isa Musa")};
    QCOMPARE(Names::withSharedNamesMarked(names, keys),
             QStringList({QStringLiteral("Isa #111111"), QStringLiteral("Yusuf"),
                          QStringLiteral("isa #333333"), QStringLiteral("Isa Musa")}));
    QCOMPARE(Names::withSharedNamesMarked(QStringList{QStringLiteral("Isa")}, keys.mid(0, 1)),
             QStringList{QStringLiteral("Isa")});
    // A member without a key has no suffix to tell them apart by.
    QCOMPARE(Names::withSharedNamesMarked(QStringList{QStringLiteral("Isa"), QStringLiteral("Isa")},
                                          QStringList{QString(), keys.at(1)}),
             QStringList({QStringLiteral("Isa"), QStringLiteral("Isa #222222")}));
}

void TestNameRules::sharedName_data()
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors.value(QStringLiteral("shared_name_cases")).toArray()) {
        const QJsonObject item = value.toObject();
        QTest::newRow(item.value(QStringLiteral("id")).toString().toUtf8().constData()) << item;
    }
}

/** The pairs of NAMES.md §5.5, as a list of members or contacts shows them: both marked, or none. */
void TestNameRules::sharedName()
{
    QFETCH(QJsonObject, item);
    const QJsonArray pair = item.value(QStringLiteral("names")).toArray();
    const QStringList names{pair.at(0).toString(), pair.at(1).toString()};
    const QStringList keys{QString(64, QLatin1Char('1')), QString(64, QLatin1Char('2'))};
    const bool same = item.value(QStringLiteral("same")).toBool();
    QStringList want = names;
    if (same) {
        want[0] += QStringLiteral(" #111111");
        want[1] += QStringLiteral(" #222222");
    }
    QCOMPARE(Names::withSharedNamesMarked(names, keys), want);
    QCOMPARE(Names::sharedNameKey(names.at(0)) == Names::sharedNameKey(names.at(1)), same);
    for (const QString& name : names) {
        QCOMPARE(printable(Names::sanitizeIncomingName(name)), printable(name));
    }
}

/** Whoever was marked while only the letter case was put aside (QString::toCaseFolded) still is. */
void TestNameRules::sharedNamesAreComparedNoStricterThanByLetterCase()
{
    for (uint codePoint = 0x20; codePoint <= 0x10FFFF; codePoint += codePoint < 0x10000 ? 1 : 7) {
        if (QChar::isSurrogate(codePoint)) {
            continue;
        }
        const QString name = QStringLiteral("a") + QString::fromUcs4(&codePoint, 1)
                             + QStringLiteral("b");
        QVERIFY2(Names::sharedNameKey(name) == Names::sharedNameKey(name.toCaseFolded()),
                 qPrintable(printable(name)));
    }
}

QTEST_GUILESS_MAIN(TestNameRules)
#include "namerules_test.moc"
