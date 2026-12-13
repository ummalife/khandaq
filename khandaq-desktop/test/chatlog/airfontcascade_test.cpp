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
#include "src/model/air/airlanguagelist.h"
#include "src/model/air/airtypescale.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QFile>
#include <QFontDatabase>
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
QString faceOf(const QString& named)
{
    // KHANDAQ (task 16, stage 4): ui, the interface face the tests stand in with or the system's;
    // the family of a glyph run names it as its raw font does. Under fontconfig (Linux) the first
    // face of a font names its run with every family the font lists: the first is the face.
    const QString family = named.section(QLatin1Char(','), 0, 0);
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

/**
 * Whether a face of this system, none of the faces the app brings (Plex, Naskh), has the letter point. Where none
 * has it, the system's fallback decides how it is drawn: a box on macOS, a face the app brings under fontconfig
 * (Linux), which falls back on the app's faces too (the Linux builder image, DejaVu Sans alone, has no Heh Goal).
 */
bool aFaceOfTheSystemHas(uint point)
{
    for (const QString& family : QFontDatabase().families()) {
        if (family.startsWith(QStringLiteral("IBM Plex")) || family.startsWith(QStringLiteral("Noto Naskh Arabic"))) {
            continue;
        }
        if (QRawFont::fromFont(QFont(family)).supportsCharacter(point)) {
            return true;
        }
    }
    return false;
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

/**
 * KHANDAQ (09.12.2026): a language of the set as the desktop names it, from its code in the set (the
 * first of its system tags): zh is zh_CN, pnb is pa_PK; a code outside the set stays itself.
 */
QString desktopCode(const QString& code)
{
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        if (QString::fromLatin1(language.systemTags).section(QLatin1Char(' '), 0, 0) == code) {
            return QString::fromLatin1(language.code);
        }
    }
    return code;
}

/** The faces of a font's families, in their order (its one family and the substitution table before Qt 5.13). */
QStringList facesOf(const QFont& font)
{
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
    void theNaskhFirstLanguagesAreThoseOfTheTokens();
    void ourOwnWordsTakeTheChoiceOfTheirInterfaceLanguage();
    void everyPieceOfOurOwnWordsIsDrawnByItsFace();
    void aLabelOfOurOwnWordsInSindhiTakesTheLineOfItsFaces();
    void withoutAListOfFamiliesOurOwnWordsInSindhiTakeNaskh();
};

void TestAirFontCascade::cleanup()
{
    // The interface in English again (left to right, our own words in Plex), as the tests began.
    Translator::translate(QStringLiteral("en"));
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
                        if (got == QStringLiteral("ui")) {
                            // A face of the system draws it: here the interface face is the system's own, and
                            // one may have the letter (DejaVu Sans, a Linux's, has Urdu).
                            ++checked;
                            continue;
                        }
                        if (!aFaceOfTheSystemHas(point)) {
                            // No face of this system has it: the system's fallback decides.
                            continue;
                        }
                        // A face of the system has it: never a bundled face's own instead, at most the box of a
                        // missing glyph.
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
    QFont::removeSubstitutions(QString::fromLatin1(AirTokens::naskhFamily));
}

/**
 * KHANDAQ (09.12.2026, design/DESIGN.md "Our own words in Sindhi take Naskh"): the languages whose
 * own words take the choice naskh are tokens.json cascade.naskh-first, by the language of the
 * desktop's locale for each (gen-design-tokens.py), each an interface written right to left.
 */
void TestAirFontCascade::theNaskhFirstLanguagesAreThoseOfTheTokens()
{
    const QJsonObject cascade = readJson(KHANDAQ_DESIGN_TOKENS).value(QStringLiteral("cascade")).toObject();
    QStringList wanted;
    for (const QString& code : stringsOf(cascade.value(QStringLiteral("naskh-first")))) {
        wanted << desktopCode(code).section(QLatin1Char('_'), 0, 0);
        QVERIFY2(stringsOf(cascade.value(QStringLiteral("arabic-first"))).contains(code), qPrintable(code));
    }
    QVERIFY(!wanted.isEmpty());
    QStringList generated;
    for (const char* const code : AirTokens::naskhFirstLanguages) {
        generated << QLatin1String(code);
    }
    QCOMPARE(generated, wanted);
}

/**
 * KHANDAQ (09.12.2026): our own words take the choice of their interface language, as
 * script_runs.json "own" says (choices): Naskh, its arabic-first chain, in Sindhi; Plex in the
 * others, whatever the person chose for people's words. Every language of the set by tokens.json
 * cascade.naskh-first; a locale outside the set (Sindhi in Devanagari, Gurmukhi) takes Plex.
 */
void TestAirFontCascade::ourOwnWordsTakeTheChoiceOfTheirInterfaceLanguage()
{
    const QJsonObject tokens = readJson(KHANDAQ_DESIGN_TOKENS).value(QStringLiteral("cascade")).toObject();
    const QJsonObject chains = tokens.value(QStringLiteral("chains")).toObject();
    const QJsonObject choices = readJson(KHANDAQ_SCRIPT_RUNS)
                                    .value(QStringLiteral("own"))
                                    .toObject()
                                    .value(QStringLiteral("choices"))
                                    .toObject();
    QVERIFY(choices.size() >= 5);
    for (const QString& ui : choices.keys()) {
        const QString choice = choices.value(ui).toString();
        const QString code = desktopCode(ui);
        QCOMPARE(AirStyle::ownArabic(code), choice);
        QCOMPARE(AirStyle::ownArabic(QLocale(code).name()), choice);
        // The interface in that language: the chain of its choice in its direction.
        Translator::translate(code);
        const QString order =
            QGuiApplication::layoutDirection() == Qt::RightToLeft ? QStringLiteral("arabic-first") : QStringLiteral("default");
        QCOMPARE(QGuiApplication::layoutDirection(), directionOf(ui));
        QCOMPARE(facesOf(AirStyle::instance().font(TextRole::Body)),
                 stringsOf(chains.value(choice).toObject().value(order)));
        QCOMPARE(facesOf(QApplication::font()), stringsOf(chains.value(choice).toObject().value(order)));
        // People's words keep the person's choice.
        QCOMPARE(facesOf(AirStyle::instance().messageFont(1.0, false, 1.0, QStringLiteral("plex"), QStringLiteral("plex"))),
                 stringsOf(chains.value(QStringLiteral("plex")).toObject().value(order)));
    }
    const QStringList naskhFirst = stringsOf(tokens.value(QStringLiteral("naskh-first")));
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        const QString code = QString::fromLatin1(language.systemTags).section(QLatin1Char(' '), 0, 0);
        QCOMPARE(AirStyle::ownArabic(QLatin1String(language.code)),
                 naskhFirst.contains(code) ? QStringLiteral("naskh") : QStringLiteral("plex"));
    }
    for (const char* const other : {"sd-Deva-IN", "pa_IN", "he", "", "C"}) {
        QCOMPARE(AirStyle::ownArabic(QLatin1String(other)), QStringLiteral("plex"));
    }
}

/**
 * KHANDAQ (09.12.2026): the cases of our own words of script_runs.json "own", laid out in the font
 * of a role in their interface language, come out in the faces they name: Sindhi in Naskh, its
 * Latin in Plex Sans Arabic; Urdu in Plex Sans Arabic; English in Plex Sans with Arabic in Plex
 * Sans Arabic.
 */
void TestAirFontCascade::everyPieceOfOurOwnWordsIsDrawnByItsFace()
{
    const QJsonArray cases = readJson(KHANDAQ_SCRIPT_RUNS)
                                 .value(QStringLiteral("own"))
                                 .toObject()
                                 .value(QStringLiteral("cases"))
                                 .toArray();
    QVERIFY(!cases.isEmpty());
    int checked = 0;
    QStringList wrong;
    for (const QJsonValue& value : cases) {
        const QJsonObject spec = value.toObject();
        const QString name = spec.value(QStringLiteral("name")).toString();
        const QString text = spec.value(QStringLiteral("text")).toString();
        Translator::translate(desktopCode(spec.value(QStringLiteral("ui")).toString()));
        for (const TextRole role : {TextRole::Body, TextRole::Label, TextRole::Heading}) {
            QTextLayout layout(text);
            layOutWithRuns(layout, AirStyle::instance().font(role), {});
            for (const QJsonValue& pair : spec.value(QStringLiteral("expect")).toArray()) {
                const QString piece = pair.toArray().at(0).toString();
                const QString face = pair.toArray().at(1).toString();
                const int start = text.indexOf(piece);
                QVERIFY2(start >= 0, qPrintable(name + QStringLiteral(": ") + piece));
                for (int index = start; index < start + piece.size(); ++index) {
                    if (!asserted(text.at(index))) {
                        continue;
                    }
                    const QString got = faceAt(layout, index);
                    if (got != face) {
                        wrong << QStringLiteral("%1: U+%2 is drawn by %3, the vector says %4")
                                     .arg(name)
                                     .arg(text.at(index).unicode(), 4, 16, QLatin1Char('0'))
                                     .arg(got, face);
                    }
                    ++checked;
                }
            }
        }
    }
    QVERIFY2(wrong.isEmpty(), qPrintable(QStringLiteral("%1 of %2 characters: ").arg(wrong.size()).arg(checked)
                                         + wrong.mid(0, 6).join(QStringLiteral("; "))));
    QVERIFY2(checked > 60, qPrintable(QStringLiteral("the vectors assert %1 characters").arg(checked)));
}

/**
 * KHANDAQ (09.12.2026): a label of our own words in a Sindhi interface is as tall as the faces
 * that draw it: Naskh for Sindhi, Plex Sans Arabic for Latin, both measured against Plex Sans, the
 * face the roles were set for, so neither is cut.
 */
void TestAirFontCascade::aLabelOfOurOwnWordsInSindhiTakesTheLineOfItsFaces()
{
    Translator::translate(QStringLiteral("sd"));
    QCOMPARE(QGuiApplication::layoutDirection(), Qt::RightToLeft);
    for (const TextRole role : {TextRole::Caption, TextRole::Label, TextRole::Heading}) {
        const qreal naskh = std::ceil(naturalLine(QString::fromLatin1(AirTokens::naskhFamily), role));
        const qreal arabic = std::ceil(naturalLine(QString::fromLatin1(AirTokens::arabicFamily), role));
        QVERIFY2(naskh > AirStyle::instance().lineHeight(role), "Naskh is taller than the line of the role");
        Label sindhi(QStringLiteral("پيغام ڪريو"), role);
        QCOMPARE(sindhi.boundingRect().height(), std::max(naskh, qreal(AirStyle::instance().lineHeight(role))));
        Label latin(QStringLiteral("Khandaq"), role);
        QCOMPARE(latin.boundingRect().height(), std::max(arabic, qreal(AirStyle::instance().lineHeight(role))));
    }
}

/**
 * KHANDAQ (09.12.2026): where a font carries no list of families (Qt before 5.13, the Windows
 * builds), the font of our own words in Sindhi is Naskh, its one family, and the substitution
 * table installFonts gives there carries on with Plex Sans Arabic: Sindhi in Naskh, Latin in Plex
 * Sans Arabic, never the system's fallback.
 */
void TestAirFontCascade::withoutAListOfFamiliesOurOwnWordsInSindhiTakeNaskh()
{
    AirStyle::substituteTextFamilies();
    Translator::translate(QStringLiteral("sd"));
    const QString text = QStringLiteral("پيغام ڪريو ۽ ڳالهايو: Khandaq");
    QFont font = AirStyle::instance().font(TextRole::Body);
    QCOMPARE(faceOf(font.family()), QStringLiteral("naskh"));
    font.setFamily(font.family());
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
    font.setFamilies({});
#endif
    QTextLayout layout(text);
    layOutWithRuns(layout, font, {});
    const int latin = text.indexOf(QStringLiteral("Khandaq"));
    for (int index = 0; index < text.size(); ++index) {
        if (!asserted(text.at(index)) || text.at(index) == QLatin1Char(':')) {
            continue;
        }
        const QString wanted = index >= latin ? QStringLiteral("arabic") : QStringLiteral("naskh");
        QVERIFY2(faceAt(layout, index) == wanted,
                 qPrintable(QStringLiteral("U+%1: %2").arg(text.at(index).unicode(), 4, 16, QLatin1Char('0')).arg(faceAt(layout, index))));
    }
    QFont::removeSubstitutions(QString::fromLatin1(AirTokens::textFamily));
    QFont::removeSubstitutions(QString::fromLatin1(AirTokens::arabicFamily));
    QFont::removeSubstitutions(QString::fromLatin1(AirTokens::naskhFamily));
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
