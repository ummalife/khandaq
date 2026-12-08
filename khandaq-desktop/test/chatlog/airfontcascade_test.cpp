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

// KHANDAQ (task 16, design/DESIGN.md "Appearance", the font cascade): a character of people's words is drawn by
// the first face of the chain that has it, so the script of the text picks the face, not the interface language;
// and a role's line height is a minimum, so a taller face that draws some of a label is never cut. The chains are
// those of tokens.json, and the pieces of tools/appearance/script_runs.json (read where the repository keeps them)
// come out of a text layout in the face the vectors name, read from the QRawFont of each glyph run.

#include "src/chatlog/content/airlabel.h"
#include "src/model/air/airtypescale.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QApplication>
#include <QFile>
#include <QFontMetricsF>
#include <QGlyphRun>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRawFont>
#include <QTextLayout>
#include <QtTest/QtTest>

#include <cmath>

#ifndef KHANDAQ_SCRIPT_RUNS
#error "KHANDAQ_SCRIPT_RUNS names tools/appearance/script_runs.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_DESIGN_TOKENS
#error "KHANDAQ_DESIGN_TOKENS names design/system/tokens.json (cmake/Testing.cmake)"
#endif

using AirTokens::TextRole;

namespace {

QJsonObject readJson(const char* path)
{
    QFile file(QString::fromUtf8(path));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QStringList stringsOf(const QJsonValue& value)
{
    QStringList out;
    for (const QJsonValue& item : value.toArray()) {
        out << item.toString();
    }
    return out;
}

/** The face of the vectors a family of the machine is: text, arabic, naskh, or system for any other. */
QString faceOf(const QString& family)
{
    // KHANDAQ (task 16, stage 4): ui, the interface face the tests stand in with or the system's;
    // the family of a glyph run names it as its raw font does.
    const QString ui = AirStyle::interfaceFamily();
    if (family == ui || family == QRawFont::fromFont(QFont(ui)).familyName()) {
        return QStringLiteral("ui");
    }
    if (family.startsWith(QStringLiteral("IBM Plex Sans Arabic"))) {
        return QStringLiteral("arabic");
    }
    if (family.startsWith(QStringLiteral("IBM Plex Sans"))) {
        return QStringLiteral("text");
    }
    if (family.startsWith(QStringLiteral("Noto Naskh Arabic"))) {
        return QStringLiteral("naskh");
    }
    return QStringLiteral("system");
}

/** Spaces, joiners and variation selectors draw nothing of their own: the vectors do not assert them. */
bool asserted(QChar c)
{
    const ushort unit = c.unicode();
    return !c.isSpace() && unit != 0x200C && unit != 0x200D && unit != 0xFE0E && unit != 0xFE0F;
}

/** The interface direction of a language of the vectors: the Arabic face leads in those of cascade.arabic-first. */
Qt::LayoutDirection directionOf(const QString& language)
{
    const QJsonObject cascade = readJson(KHANDAQ_DESIGN_TOKENS).value(QStringLiteral("cascade")).toObject();
    return stringsOf(cascade.value(QStringLiteral("arabic-first"))).contains(language) ? Qt::RightToLeft
                                                                                         : Qt::LeftToRight;
}

/** The faces of the chain AirStyle gives in a direction for a choice for Arabic, the system's last. */
QStringList chainOf(Qt::LayoutDirection direction, const QString& arabic = QStringLiteral("plex"))
{
    QGuiApplication::setLayoutDirection(direction);
    const QFont font = AirStyle::instance().font(TextRole::Body, arabic);
    QStringList out;
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
    for (const QString& family : font.families()) {
        out << faceOf(family);
    }
#else
    out << faceOf(font.family());
    for (const QString& family : QFont::substitutes(font.family())) {
        out << faceOf(family);
    }
#endif
    out << QStringLiteral("system");
    return out;
}

/**
 * KHANDAQ (task 16, stage 4): text laid out in font with the runs of Arabic script in families, as
 * Text gives them (AirStyle::arabicRuns); none when families is empty.
 */
void layOutWithRuns(QTextLayout& layout, const QFont& font, const QStringList& families)
{
    layout.setFont(font);
    QVector<QTextLayout::FormatRange> formats;
    if (!families.isEmpty()) {
        for (const QPair<int, int>& run : AirStyle::arabicRuns(layout.text())) {
            QTextLayout::FormatRange range;
            range.start = run.first;
            range.length = run.second;
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
            range.format.setFontFamilies(families);
#endif
            range.format.setFontFamily(families.first());
            formats.append(range);
        }
    }
    layout.setFormats(formats);
    layout.beginLayout();
    for (QTextLine line = layout.createLine(); line.isValid(); line = layout.createLine()) {
        line.setLineWidth(1 << 20);
    }
    layout.endLayout();
}

/** The face of the vectors that draws the character at index of a laid out text. */
QString faceAt(const QTextLayout& layout, int index)
{
    const QString& text = layout.text();
    const QList<QGlyphRun> runs = layout.glyphRuns(index, text.at(index).isHighSurrogate() ? 2 : 1);
    return runs.isEmpty() ? QString() : faceOf(runs.first().rawFont().familyName());
}

/** The natural line of a family alone at the size of a role. */
qreal naturalLine(const QString& family, TextRole role)
{
    QFont font = AirStyle::instance().font(role);
    font.setFamily(family);
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
    font.setFamilies({family});
#endif
    const QFontMetricsF metrics(font);
    return metrics.ascent() + metrics.descent();
}

/** A label of a role, as wide as a column of the log. */
class Label : public AirLabel
{
public:
    Label(const QString& words, TextRole type)
        : AirLabel(words, type, Ink::Ink, -1, false)
    {
        setWidth(400);
    }
};

} // namespace

class TestAirFontCascade : public QObject
{
    Q_OBJECT
private slots:
    void cleanup();
    void theVectorsAreRead();
    void theChainsAreThoseOfTheTokens();
    void everyPieceOfTheVectorsIsDrawnByItsFace();
    void aLineIsTheRoleForTheTextFace();
    void aTallerFaceMakesTheLineTaller();
    void theLineFollowsTheWordsAndTheDirection();
    void theRoleOfAnAuthorIsMeasuredWithTheName();
    void messageTextTakesItsSizeAndHeavierAndTheClamp();
    void theChainsOfTheSystemsLatinAreThoseOfTheTokens();
    void everyPieceOfTheSystemsLatinIsDrawnByItsFace();
    void anArabicRunTakesItsChoiceWhenTheInterfaceFaceHasArabic();
    void withoutAListOfFamiliesTheChoiceForArabicTakesItsRuns();
};

void TestAirFontCascade::cleanup()
{
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    AirStyle::setInterfaceFamily(QString());
}

void TestAirFontCascade::theVectorsAreRead()
{
    QVERIFY2(!readJson(KHANDAQ_SCRIPT_RUNS).value(QStringLiteral("cases")).toArray().isEmpty(),
             "tools/appearance/script_runs.json was not read: " KHANDAQ_SCRIPT_RUNS);
    QVERIFY2(readJson(KHANDAQ_DESIGN_TOKENS).value(QStringLiteral("cascade")).isObject(),
             "design/system/tokens.json was not read: " KHANDAQ_DESIGN_TOKENS);
}

void TestAirFontCascade::theChainsAreThoseOfTheTokens()
{
    // Every choice for Arabic (stage 4): Plex, Naskh (the desktop carries it) and the system's.
    const QJsonObject chains = readJson(KHANDAQ_DESIGN_TOKENS)
                                   .value(QStringLiteral("cascade"))
                                   .toObject()
                                   .value(QStringLiteral("chains"))
                                   .toObject();
    QCOMPARE(chains.keys(), (QStringList{QStringLiteral("naskh"), QStringLiteral("plex"), QStringLiteral("system")}));
    for (const QString& arabic : chains.keys()) {
        const QJsonObject orders = chains.value(arabic).toObject();
        QCOMPARE(chainOf(Qt::LeftToRight, arabic), stringsOf(orders.value(QStringLiteral("default"))));
        QCOMPARE(chainOf(Qt::RightToLeft, arabic), stringsOf(orders.value(QStringLiteral("arabic-first"))));
    }
    const QJsonObject plex = chains.value(QStringLiteral("plex")).toObject();
    QCOMPARE(chainOf(Qt::LeftToRight), stringsOf(plex.value(QStringLiteral("default"))));
    QCOMPARE(chainOf(Qt::RightToLeft), stringsOf(plex.value(QStringLiteral("arabic-first"))));
    QCOMPARE(chainOf(directionOf(QStringLiteral("en"))), stringsOf(plex.value(QStringLiteral("default"))));
    QCOMPARE(chainOf(directionOf(QStringLiteral("ar"))), stringsOf(plex.value(QStringLiteral("arabic-first"))));
}

void TestAirFontCascade::everyPieceOfTheVectorsIsDrawnByItsFace()
{
    int checked = 0;
    for (const QJsonValue& value : readJson(KHANDAQ_SCRIPT_RUNS).value(QStringLiteral("cases")).toArray()) {
        const QJsonObject spec = value.toObject();
        const QString arabic = spec.value(QStringLiteral("arabic")).toString();
        const QString name = spec.value(QStringLiteral("name")).toString();
        const QString text = spec.value(QStringLiteral("text")).toString();
        QGuiApplication::setLayoutDirection(directionOf(spec.value(QStringLiteral("ui")).toString()));
        for (const TextRole role : {TextRole::Body, TextRole::Heading}) {
            QTextLayout layout(text, AirStyle::instance().font(role, arabic));
            layout.beginLayout();
            for (QTextLine line = layout.createLine(); line.isValid(); line = layout.createLine()) {
                line.setLineWidth(1 << 20);
            }
            layout.endLayout();
            for (const QJsonValue& pair : spec.value(QStringLiteral("expect")).toArray()) {
                const QString piece = pair.toArray().at(0).toString();
                const QString face = pair.toArray().at(1).toString();
                const int start = text.indexOf(piece);
                QVERIFY2(start >= 0, qPrintable(name + QStringLiteral(": ") + piece + QStringLiteral(" is in the text")));
                for (int index = start; index < start + piece.size(); ++index) {
                    if (!asserted(text.at(index)) || text.at(index).isLowSurrogate()) {
                        continue;
                    }
                    const QList<QGlyphRun> runs = layout.glyphRuns(index, text.at(index).isHighSurrogate() ? 2 : 1);
                    QVERIFY2(!runs.isEmpty(), qPrintable(QStringLiteral("%1: nothing draws %2").arg(name).arg(index)));
                    const QRawFont font = runs.first().rawFont();
                    const QString got = faceOf(font.familyName());
                    const uint point = text.at(index).isHighSurrogate()
                                           ? QChar::surrogateToUcs4(text.at(index), text.at(index + 1))
                                           : text.at(index).unicode();
                    const QString where = QStringLiteral("%1: U+%2 in \"%3\" is drawn by %4 (%5), the vector says %6")
                                              .arg(name)
                                              .arg(point, 4, 16, QLatin1Char('0'))
                                              .arg(piece, got, font.familyName(), face);
                    if (face == QStringLiteral("system") && got != face) {
                        // No face of this machine has it: the box of a missing glyph, never a bundled face's own.
                        QVERIFY2(!font.supportsCharacter(point), qPrintable(where));
                        continue;
                    }
                    QVERIFY2(got == face, qPrintable(where));
                    ++checked;
                }
            }
        }
    }
    QVERIFY2(checked > 100, qPrintable(QStringLiteral("the vectors assert %1 characters").arg(checked)));
}

void TestAirFontCascade::aLineIsTheRoleForTheTextFace()
{
    // The roles were set for Plex Sans: Latin, Cyrillic, Greek and Turkish keep them, at every role,
    // even where Plex Sans is a little taller than the role (display: 28.6 for 28).
    for (const TextRole role : {TextRole::Body, TextRole::Caption, TextRole::Display, TextRole::Heading,
                                TextRole::Label}) {
        for (const QString& words : {QStringLiteral("Amina, 13:30"), QStringLiteral("Сәлем, друг"),
                                     QStringLiteral("Καλημέρα"), QStringLiteral("İstanbul'da görüşürüz")}) {
            Label label(words, role);
            QCOMPARE(label.boundingRect().height(), AirStyle::instance().lineHeight(role));
        }
    }
    Label empty(QString(), TextRole::Caption);
    QCOMPARE(empty.boundingRect().height(), AirStyle::instance().lineHeight(TextRole::Caption));
}

void TestAirFontCascade::aTallerFaceMakesTheLineTaller()
{
    const QString arabic = QString::fromLatin1(AirTokens::arabicFamily);
    for (const TextRole role : {TextRole::Caption, TextRole::Label, TextRole::Heading}) {
        const qreal own = AirStyle::instance().lineHeight(role);
        const qreal tall = std::ceil(naturalLine(arabic, role));
        QVERIFY2(tall > own, "Plex Sans Arabic is taller than the line of the role");
        // Arabic with its marks in a Latin label, in an interface that is not Arabic.
        Label marked(QStringLiteral("Ahmed: بِسْمِ ٱللَّٰهِ"), role);
        QCOMPARE(marked.boundingRect().height(), tall);
        QCOMPARE(AirLabel::tallerFacesHeight(QStringLiteral("بِسْمِ"), AirStyle::instance().font(role)), tall);
    }
}

void TestAirFontCascade::theLineFollowsTheWordsAndTheDirection()
{
    const TextRole role = TextRole::Caption;
    const qreal own = AirStyle::instance().lineHeight(role);
    const qreal tall = std::ceil(naturalLine(QString::fromLatin1(AirTokens::arabicFamily), role));

    Label label(QStringLiteral("Amina"), role);
    QCOMPARE(label.boundingRect().height(), own);
    label.setText(QStringLiteral("أمينة"));
    QCOMPARE(label.boundingRect().height(), tall);
    label.setText(QStringLiteral("Amina"));
    QCOMPARE(label.boundingRect().height(), own);
    label.setLead(QStringLiteral("معدّل"));
    QCOMPARE(label.boundingRect().height(), tall);
    label.setLead(QString());
    QCOMPARE(label.boundingRect().height(), own);

    // In an Arabic interface Plex Sans Arabic leads and draws Latin too: its line, as on iOS and Android.
    QGuiApplication::setLayoutDirection(Qt::RightToLeft);
    QCOMPARE(label.boundingRect().height(), tall);
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    QCOMPARE(label.boundingRect().height(), own);
}

void TestAirFontCascade::theRoleOfAnAuthorIsMeasuredWithTheName()
{
    AirAuthorName name(QStringLiteral("Amina"), AirLabel::Ink::Tone, 1);
    name.setWidth(400);
    const qreal own = name.boundingRect().height();
    QCOMPARE(own, AirStyle::instance().lineHeight(TextRole::Label));
    QVERIFY(name.setRole(QStringLiteral("مشرفة")));
    name.setWidth(400);
    QVERIFY2(name.boundingRect().height() > own, "the Arabic role makes the line of the name taller");
    QVERIFY(name.setRole(QString()));
    name.setWidth(400);
    QCOMPARE(name.boundingRect().height(), own);
}

/**
 * KHANDAQ (task 16, stage 4): message text is the body at the message size, one step heavier with
 * Heavier, and never above 48 pixels of the screen, the scale of the interface counted.
 */
void TestAirFontCascade::messageTextTakesItsSizeAndHeavierAndTheClamp()
{
    const QFont body = AirStyle::instance().font(TextRole::Body);
    const QFont usual = AirStyle::instance().messageFont(1.0, false);
    QCOMPARE(usual.family(), body.family());
    QCOMPARE(usual.pointSizeF(), body.pointSizeF());
    QCOMPARE(usual.weight(), body.weight());
    QCOMPARE(AirStyle::instance().messageFont(1.0, true).weight(),
             Air::TypeScale::heavier(body.weight()));
    // Twice the body, 29 pixels, in an interface of 100 %; 24 of 200 %, so 48 of the screen.
    const qreal pointsPerPixel = body.pointSizeF() / 14.5;
    const auto pixels = [pointsPerPixel](const QFont& font) {
        return qRound(font.pointSizeF() / pointsPerPixel);
    };
    QCOMPARE(pixels(AirStyle::instance().messageFont(2.0, false)), 29);
    QCOMPARE(pixels(AirStyle::instance().messageFont(2.0, false, 2.0)), 24);
    QCOMPARE(pixels(AirStyle::instance().messageFont(1.0, false, 2.0)), 15);
}

/**
 * KHANDAQ (task 16, stage 4): with the system's face for Latin, the chains of tokens.json
 * cascade.latin-system: ui first in both directions, then the faces of the choice for Arabic.
 */
void TestAirFontCascade::theChainsOfTheSystemsLatinAreThoseOfTheTokens()
{
    const QJsonObject chains = readJson(KHANDAQ_DESIGN_TOKENS)
                                   .value(QStringLiteral("cascade"))
                                   .toObject()
                                   .value(QStringLiteral("latin-system"))
                                   .toObject();
    QCOMPARE(chains.keys(), (QStringList{QStringLiteral("naskh"), QStringLiteral("plex"),
                                         QStringLiteral("system")}));
    for (const QString& arabic : chains.keys()) {
        for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
            QStringList faces;
            for (const QString& family :
                 AirStyle::wordFamilies(QStringLiteral("system"), arabic, direction)) {
                faces << faceOf(family);
            }
            faces << QStringLiteral("system");
            QCOMPARE(faces, stringsOf(chains.value(arabic)));
        }
    }
}

/**
 * KHANDAQ (task 16, stage 4): every case of the vectors of the system's Latin comes out of a text
 * layout in its face, the Arabic runs given the faces of their choice as Text gives them.
 */
void TestAirFontCascade::everyPieceOfTheSystemsLatinIsDrawnByItsFace()
{
    int checked = 0;
    const QJsonArray cases = readJson(KHANDAQ_SCRIPT_RUNS)
                                 .value(QStringLiteral("latin-system"))
                                 .toObject()
                                 .value(QStringLiteral("cases"))
                                 .toArray();
    QVERIFY(!cases.isEmpty());
    const QString latin = QStringLiteral("system");
    for (const QJsonValue& value : cases) {
        const QJsonObject spec = value.toObject();
        const QString arabic = spec.value(QStringLiteral("arabic")).toString();
        const QString name = spec.value(QStringLiteral("name")).toString();
        const QString text = spec.value(QStringLiteral("text")).toString();
        QGuiApplication::setLayoutDirection(directionOf(spec.value(QStringLiteral("ui")).toString()));
        QTextLayout layout(text);
        layOutWithRuns(layout, AirStyle::instance().messageFont(1.0, false, 1.0, latin, arabic),
                       AirStyle::arabicRunFamilies(latin, arabic));
        for (const QJsonValue& pair : spec.value(QStringLiteral("expect")).toArray()) {
            const QString piece = pair.toArray().at(0).toString();
            const QString face = pair.toArray().at(1).toString();
            const int start = text.indexOf(piece);
            QVERIFY2(start >= 0, qPrintable(name + QStringLiteral(": ") + piece));
            for (int index = start; index < start + piece.size(); ++index) {
                if (!asserted(text.at(index)) || text.at(index).isLowSurrogate()) {
                    continue;
                }
                const QString got = faceAt(layout, index);
                const QString where = QStringLiteral("%1: U+%2 in \"%3\" is drawn by %4, the vector says %5")
                                          .arg(name)
                                          .arg(text.at(index).unicode(), 4, 16, QLatin1Char('0'))
                                          .arg(piece, got, face);
                if (face == QStringLiteral("system") && got != face) {
                    // No face of this machine has it: the box of a missing glyph.
                    continue;
                }
                QVERIFY2(got == face, qPrintable(where));
                ++checked;
            }
        }
    }
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    QVERIFY2(checked > 100, qPrintable(QStringLiteral("the vectors assert %1 characters").arg(checked)));
}

/**
 * KHANDAQ (task 16, stage 4): the interface face of a desktop may draw Arabic itself (Segoe UI,
 * DejaVu Sans). An Arabic run still takes the face of the person's choice: Plex Sans Arabic stands
 * in for such an interface face here, on every system, and Naskh is the choice.
 */
void TestAirFontCascade::anArabicRunTakesItsChoiceWhenTheInterfaceFaceHasArabic()
{
    AirStyle::setInterfaceFamily(QString::fromLatin1(AirTokens::arabicFamily));
    const QString latin = QStringLiteral("system");
    const QString arabic = QStringLiteral("naskh");
    const QString text = QStringLiteral("Salam, السلام عليكم, ok");
    const int letter = text.indexOf(QStringLiteral("السلام"));
    const QFont font = AirStyle::instance().messageFont(1.0, false, 1.0, latin, arabic);
    // The chain alone gives Arabic to the interface face, which has it.
    QTextLayout chainOnly(text);
    layOutWithRuns(chainOnly, font, {});
    QCOMPARE(faceAt(chainOnly, letter), QStringLiteral("ui"));
    // The runs give it to the choice; the Latin stays with the interface face.
    QTextLayout withRuns(text);
    layOutWithRuns(withRuns, font, AirStyle::arabicRunFamilies(latin, arabic));
    for (int index = letter; index < letter + 6; ++index) {
        QCOMPARE(faceAt(withRuns, index), QStringLiteral("naskh"));
    }
    QCOMPARE(faceAt(withRuns, 0), QStringLiteral("ui"));
    QCOMPARE(faceAt(withRuns, text.indexOf(QStringLiteral("ok"))), QStringLiteral("ui"));
    AirStyle::setInterfaceFamily(QString());
}

/**
 * @brief KHANDAQ (task 16, hand pass 08.12.2026): where a font carries no list of families (Qt before
 * 5.13, which the Windows builds use), the choice for Arabic reaches message text by its runs. The
 * font is its one family (AirStyle::soleFamily) with the substitution table of Plex Sans and Plex
 * Sans Arabic, as installFonts gives it there, and a run takes the first of its families, as Text
 * gives it there: an Arabic letter comes out in Naskh with Naskh chosen, in neither Plex Sans Arabic
 * nor Naskh with the system's Arabic, in Plex Sans Arabic with Plex; a Latin letter in the face of the
 * chain's order (Plex Sans left to right, Plex Sans Arabic first right to left, never Naskh, which has
 * no Latin, nor the system's). By hand on Windows, Naskh drew Plex Sans Arabic.
 */
void TestAirFontCascade::withoutAListOfFamiliesTheChoiceForArabicTakesItsRuns()
{
    AirStyle::substituteTextFamilies();
    const QString text = QStringLiteral("Salam, السلام عليكم, ok");
    const int letter = text.indexOf(QStringLiteral("السلام"));
    const QString latin = QStringLiteral("plex");
    struct Case
    {
        const char* arabic;
        const char* face;
        /** The face of a Latin letter left to right, and right to left. */
        const char* latinFace[2];
    };
    for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
        for (const Case& one : {Case{"plex", "arabic", {"text", "arabic"}}, Case{"naskh", "naskh", {"text", "arabic"}},
                                Case{"system", "", {"text", "text"}}}) {
            const QString arabic = QString::fromLatin1(one.arabic);
            QFont font = AirStyle::instance().messageFont(1.0, false, 1.0, latin, arabic);
            font.setFamily(AirStyle::soleFamily(AirStyle::wordFamilies(latin, arabic, direction)));
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
            font.setFamilies({});
#endif
            const QStringList runs = AirStyle::arabicRunFamilies(latin, arabic, false);
            QTextLayout layout(text);
            layout.setFont(font);
            QVector<QTextLayout::FormatRange> formats;
            for (const QPair<int, int>& run : runs.isEmpty() ? QVector<QPair<int, int>>()
                                                             : AirStyle::arabicRuns(text)) {
                QTextLayout::FormatRange range;
                range.start = run.first;
                range.length = run.second;
                range.format.setFontFamily(runs.first());
                formats.append(range);
            }
            layout.setFormats(formats);
            layout.beginLayout();
            for (QTextLine line = layout.createLine(); line.isValid(); line = layout.createLine()) {
                line.setLineWidth(1 << 20);
            }
            layout.endLayout();
            const QString said = QStringLiteral("%1, %2").arg(arabic).arg(direction == Qt::RightToLeft ? "rtl" : "ltr");
            const QLatin1String latinFace(one.latinFace[direction == Qt::RightToLeft ? 1 : 0]);
            QVERIFY2(faceAt(layout, 0) == latinFace, qPrintable(said + QStringLiteral(": ") + faceAt(layout, 0)));
            for (int index = letter; index < letter + 6; ++index) {
                const QString face = faceAt(layout, index);
                if (*one.face) {
                    QVERIFY2(face == QLatin1String(one.face), qPrintable(said + QStringLiteral(": ") + face));
                } else {
                    QVERIFY2(face != QStringLiteral("arabic") && face != QStringLiteral("naskh"),
                             qPrintable(said + QStringLiteral(": ") + face));
                }
            }
        }
    }
    // Where fonts list their families, a chain of Plex for Latin needs no runs.
    for (const char* arabic : {"plex", "naskh", "system"}) {
        QVERIFY(AirStyle::arabicRunFamilies(latin, QString::fromLatin1(arabic), true).isEmpty());
    }
    QFont::removeSubstitutions(QString::fromLatin1(AirTokens::textFamily));
    QFont::removeSubstitutions(QString::fromLatin1(AirTokens::arabicFamily));
}

int main(int argc, char* argv[])
{
    // The layouts need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    // The Plex faces, as the app has them.
    AirStyle::installFonts();
    TestAirFontCascade test;
    return QTest::qExec(&test, argc, argv);
}

#include "airfontcascade_test.moc"
