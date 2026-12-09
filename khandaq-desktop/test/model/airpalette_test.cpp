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

#include "src/persistence/appearancedocument.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QApplication>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSignalSpy>
#include <QtTest/QtTest>

#ifndef KHANDAQ_THEME_VECTORS
#error "KHANDAQ_THEME_VECTORS names tools/appearance/theme_vectors.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_DESIGN_TOKENS
#error "KHANDAQ_DESIGN_TOKENS names design/system/tokens.json (cmake/Testing.cmake)"
#endif

using AirTokens::Color;
using AirTokens::Theme;

namespace {

QJsonObject readJson(const char* path)
{
    QFile file(QString::fromUtf8(path));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/** #rrggbb or #rrggbbaa as tokens.json and the vectors write it, as the #AARRGGBB of the tables. */
QRgb rgba(const QString& hex)
{
    bool ok = false;
    const uint value = hex.mid(1).toUInt(&ok, 16);
    if (!ok || (hex.size() != 7 && hex.size() != 9)) {
        return 0;
    }
    return hex.size() == 7 ? 0xff000000u | value : (value >> 8) | ((value & 0xffu) << 24);
}

QString hex(QRgb value)
{
    return QStringLiteral("#%1").arg(value, 8, 16, QLatin1Char('0'));
}

Color colorNamed(const QString& name)
{
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        if (name == QLatin1String(AirTokens::colorNames[index])) {
            return static_cast<Color>(index);
        }
    }
    return static_cast<Color>(-1);
}

} // namespace

/**
 * KHANDAQ (task 16, stage 2b, part 1): the palettes at run time (design/DESIGN.md, "Themes on the
 * clients"). Every table is the vectors "authored" to the last digit, a document reads as the
 * vectors "documents" (tools/appearance/theme_vectors.json, from derive.py), AirStyle draws the
 * palette in force, and with Air in force every colour is the one of tokens.json, as before.
 */
class TestAirPalette : public QObject
{
    Q_OBJECT
private slots:
    void everyTableIsTheAuthoredVectors();
    void airInForceIsTodaysTokens();
    void colorsFollowThePaletteInForce();
    void documentsReadAsTheVectors();
    void blackIsOnlyTrue();
    void theThemeAndBlackAreWrittenOnlyWhenTheyReadOtherwise();
    void restoreKeepsOnlyWhatThisVersionDoesNotKnow();
    void theNamesAreThoseOfTheTokens();
    void theNamesAreThoseOfTheLanguageOfTheSet();
    void aThemeIdIsAnAuthoredThemeOrAir();
    void yourColoursAreWrittenAsTheContractSays();
};

void TestAirPalette::everyTableIsTheAuthoredVectors()
{
    const QJsonObject authored =
        readJson(KHANDAQ_THEME_VECTORS).value(QStringLiteral("authored")).toObject();
    QCOMPARE(authored.size(), AirTokens::themeCount * AirTokens::sideCount);
    for (int theme = 0; theme < AirTokens::themeCount; ++theme) {
        for (int side = 0; side < AirTokens::sideCount; ++side) {
            const QString key =
                QStringLiteral("%1-%2").arg(QLatin1String(AirTokens::themeIds[theme]),
                                            QLatin1String(AirTokens::sideIds[side]));
            const QJsonObject palette = authored.value(key).toObject();
            QVERIFY2(palette.size() == AirTokens::colorCount, qPrintable(key));
            for (auto role = palette.constBegin(); role != palette.constEnd(); ++role) {
                const int index = static_cast<int>(colorNamed(role.key()));
                QVERIFY2(index >= 0, qPrintable(key + QLatin1Char(' ') + role.key()));
                QCOMPARE(hex(AirTokens::palettes[theme][side][index]),
                         hex(rgba(role.value().toString())));
            }
        }
    }
}

void TestAirPalette::airInForceIsTodaysTokens()
{
    // The default palette draws as before it: Air's tables are lightColors and darkColors, and
    // these are tokens.json (a derived role, accent or chat-ground, is the Air colour it names).
    const QJsonObject tokens = readJson(KHANDAQ_DESIGN_TOKENS);
    const QJsonObject colors = tokens.value(QStringLiteral("color")).toObject();
    const QJsonObject roles =
        tokens.value(QStringLiteral("derive")).toObject().value(QStringLiteral("roles")).toObject();
    QCOMPARE(colors.size() + roles.size(), AirTokens::colorCount);
    AirStyle& style = AirStyle::instance();
    QCOMPARE(style.paletteTheme(), Theme::Air);
    QVERIFY(!style.paletteBlack());
    QVERIFY(!style.isDark());
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        const Color role = static_cast<Color>(index);
        const QString name = QLatin1String(AirTokens::colorNames[index]);
        const QJsonObject spec = colors.contains(name) ? colors.value(name).toObject()
                                                       : roles.value(name).toObject();
        QVERIFY2(!spec.isEmpty(), qPrintable(name));
        QCOMPARE(hex(AirTokens::lightColors[index]),
                 hex(rgba(spec.value(QStringLiteral("light")).toString())));
        QCOMPARE(hex(AirTokens::darkColors[index]),
                 hex(rgba(spec.value(QStringLiteral("dark")).toString())));
        QCOMPARE(hex(style.color(role).rgba()), hex(AirTokens::lightColors[index]));
        QCOMPARE(hex(AirStyle::paletteColor(Theme::Air, false, false, role).rgba()),
                 hex(AirTokens::lightColors[index]));
        QCOMPARE(hex(AirStyle::paletteColor(Theme::Air, true, false, role).rgba()),
                 hex(AirTokens::darkColors[index]));
    }
}

void TestAirPalette::colorsFollowThePaletteInForce()
{
    AirStyle& style = AirStyle::instance();
    QSignalSpy changed(&style, &AirStyle::changed);
    style.setPalette(Theme::Sand, true);
    QCOMPARE(changed.count(), 1);
    style.setPalette(Theme::Sand, true);
    QCOMPARE(changed.count(), 1);
    QCOMPARE(style.paletteTheme(), Theme::Sand);
    QVERIFY(style.paletteBlack());
    const int sand = static_cast<int>(Theme::Sand);
    const int light = static_cast<int>(AirTokens::Side::Light);
    const int dark = static_cast<int>(AirTokens::Side::Dark);
    const int black = static_cast<int>(AirTokens::Side::Black);
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        const Color role = static_cast<Color>(index);
        QCOMPARE(hex(style.color(role).rgba()), hex(AirTokens::palettes[sand][light][index]));
        QCOMPARE(hex(AirStyle::paletteColor(Theme::Sand, true, true, role).rgba()),
                 hex(AirTokens::palettes[sand][black][index]));
        QCOMPARE(hex(AirStyle::paletteColor(Theme::Sand, true, false, role).rgba()),
                 hex(AirTokens::palettes[sand][dark][index]));
    }
    // Sand is not Air: the palette in force is what color() draws.
    const QRgb airOwn = AirTokens::lightColors[static_cast<int>(Color::BubbleOwn)];
    QVERIFY(style.color(Color::BubbleOwn).rgba() != airOwn);
    style.setPalette(Theme::Air, false);
    QCOMPARE(changed.count(), 2);
    QCOMPARE(hex(style.color(Color::BubbleOwn).rgba()), hex(airOwn));
}

void TestAirPalette::documentsReadAsTheVectors()
{
    const QJsonArray documents =
        readJson(KHANDAQ_THEME_VECTORS).value(QStringLiteral("documents")).toArray();
    QVERIFY(documents.size() >= 18);
    for (const QJsonValue& value : documents) {
        const QJsonObject item = value.toObject();
        QJsonObject stored = item.value(QStringLiteral("document")).toObject();
        stored.insert(QStringLiteral("format"), QStringLiteral("khandaq-appearance"));
        AppearanceDocument document;
        QVERIFY(document.read(QJsonDocument(stored).toJson(QJsonDocument::Compact)));
        AppearanceDocument::Theme expected;
        expected.theme = item.value(QStringLiteral("theme")).toString();
        expected.base = item.value(QStringLiteral("base")).toString();
        expected.variant = item.value(QStringLiteral("variant")).toString();
        const QJsonValue custom = item.value(QStringLiteral("custom"));
        expected.hasCustom = custom.isObject();
        const QJsonObject seeds = custom.toObject();
        for (auto seed = seeds.constBegin(); seed != seeds.constEnd(); ++seed) {
            expected.custom.insert(seed.key(), seed.value().toString());
        }
        const AppearanceDocument::Theme read =
            document.theme(item.value(QStringLiteral("system_dark")).toBool());
        const QByteArray what = QJsonDocument(item).toJson(QJsonDocument::Compact);
        QVERIFY2(read.theme == expected.theme, what.constData());
        QVERIFY2(read.base == expected.base, what.constData());
        QVERIFY2(read.variant == expected.variant, what.constData());
        QVERIFY2(read.hasCustom == expected.hasCustom, what.constData());
        QVERIFY2(read.custom == expected.custom, what.constData());
        QVERIFY2(read == expected, what.constData());
    }
}

void TestAirPalette::blackIsOnlyTrue()
{
    // A value that only looks like true leaves the dark side as it is: JSON's 1 is a number.
    const QList<QPair<QByteArray, QString>> cases{{"true", QStringLiteral("black")},
                                                  {"1", QStringLiteral("dark")},
                                                  {"\"true\"", QStringLiteral("dark")},
                                                  {"false", QStringLiteral("dark")}};
    for (const auto& item : cases) {
        AppearanceDocument document;
        const QByteArray json =
            R"({"format":"khandaq-appearance","mode":"dark","black":)" + item.first + "}";
        QVERIFY(document.read(json));
        QCOMPARE(document.theme(false).variant, item.second);
    }
}

/**
 * KHANDAQ (task 16, stage 2b, part 2): Apply writes `theme`, the switch writes `black`; a value
 * this version reads as another stays stored until the person picks something that reads
 * otherwise, and the person's colours stay when another theme is chosen.
 */
void TestAirPalette::theThemeAndBlackAreWrittenOnlyWhenTheyReadOtherwise()
{
    AppearanceDocument document;
    QVERIFY(document.read(R"({"format":"khandaq-appearance","theme":"aurora","black":"yes",)"
                          R"("custom":{"base":"ink","accent":"#123456"}})"));
    QCOMPARE(document.themeChoice(), QStringLiteral("air"));
    QVERIFY(!document.black());
    const auto stored = [&document](const char* key) {
        return QJsonDocument::fromJson(document.toJson()).object().value(QLatin1String(key));
    };
    // What reads the same stays as a newer version wrote it.
    document.setTheme(QStringLiteral("air"));
    QCOMPARE(stored("theme").toString(), QStringLiteral("aurora"));
    document.setBlack(false);
    QCOMPARE(stored("black").toString(), QStringLiteral("yes"));
    // A choice that reads otherwise is written; the colours of the person stay.
    document.setTheme(QStringLiteral("sand"));
    QCOMPARE(stored("theme").toString(), QStringLiteral("sand"));
    QCOMPARE(document.themeChoice(), QStringLiteral("sand"));
    QCOMPARE(document.theme(false).base, QStringLiteral("sand"));
    document.setBlack(true);
    QCOMPARE(stored("black"), QJsonValue(true));
    QVERIFY(document.black());
    QCOMPARE(document.theme(true).variant, QStringLiteral("black"));
    QCOMPARE(document.theme(false).variant, QStringLiteral("light"));
    document.setBlack(false);
    QCOMPARE(stored("black"), QJsonValue(false));
    QCOMPARE(stored("custom").toObject().value(QStringLiteral("accent")).toString(),
             QStringLiteral("#123456"));
    document.setTheme(QStringLiteral("custom"));
    QCOMPARE(document.themeChoice(), QStringLiteral("custom"));
    QCOMPARE(document.theme(false).base, QStringLiteral("ink"));
    // A name no theme has is Air.
    document.setTheme(QStringLiteral("nope"));
    QCOMPARE(stored("theme").toString(), QStringLiteral("air"));
    // A new document is written when it has no theme yet, even Air.
    AppearanceDocument fresh;
    fresh.setTheme(QStringLiteral("air"));
    fresh.setBlack(false);
    QCOMPARE(QJsonDocument::fromJson(fresh.toJson()).object().value(QStringLiteral("theme")),
             QJsonValue(QStringLiteral("air")));
    QCOMPARE(QJsonDocument::fromJson(fresh.toJson()).object().value(QStringLiteral("black")),
             QJsonValue(false));
}

/**
 * Restore default appearance (design/DESIGN.md, "Themes on the clients"): a new document holding
 * only what this version does not know, as it was.
 */
void TestAirPalette::restoreKeepsOnlyWhatThisVersionDoesNotKnow()
{
    AppearanceDocument document;
    QVERIFY(document.read(
        R"({"format":"khandaq-appearance","version":1,"mode":"dark","theme":"rose","black":true,)"
        R"("custom":{"base":"ink","accent":"#123456"},"background":{"kind":"pattern"},)"
        R"("chats":{"AB12":{"kind":"solid"}},"density":"regular",)"
        R"("type":{"message":1.5,"weight":"heavier","later":7},)"
        R"("sound":{"set":"drops"},"shape":"round"})"));
    const QJsonObject restored = QJsonDocument::fromJson(document.restored().toJson()).object();
    QJsonObject expected;
    expected.insert(QStringLiteral("format"), QStringLiteral("khandaq-appearance"));
    expected.insert(QStringLiteral("version"), 1);
    expected.insert(QStringLiteral("sound"),
                    QJsonObject{{QStringLiteral("set"), QStringLiteral("drops")}});
    expected.insert(QStringLiteral("shape"), QStringLiteral("round"));
    QCOMPARE(restored, expected);
    const AppearanceDocument again = document.restored();
    QCOMPARE(again.mode(), AppearanceDocument::Mode::System);
    QCOMPARE(again.themeChoice(), QStringLiteral("air"));
    QVERIFY(!again.black());
    QVERIFY(again.text() == AppearanceDocument::Text());
    QCOMPARE(again.theme(true).variant, QStringLiteral("dark"));
    QVERIFY(!again.theme(true).hasCustom);
}

/**
 * The names under the cards are tokens.json `themes.<id>.names`, in the language of the app, and in
 * English for a language that has none.
 */
void TestAirPalette::theNamesAreThoseOfTheTokens()
{
    const QJsonObject themes =
        readJson(KHANDAQ_DESIGN_TOKENS).value(QStringLiteral("themes")).toObject();
    QCOMPARE(AirTokens::themeCount, 6);
    for (int index = 0; index < AirTokens::themeCount; ++index) {
        const Theme theme = static_cast<Theme>(index);
        const QJsonObject names = themes.value(QLatin1String(AirTokens::themeIds[index]))
                                      .toObject()
                                      .value(QStringLiteral("names"))
                                      .toObject();
        QCOMPARE(names.size(), 4);
        for (const char* const language : {"en", "ru", "ar", "zh"}) {
            const QString name = names.value(QLatin1String(language)).toString();
            QVERIFY2(!name.isEmpty(), language);
            QCOMPARE(AirStrings::themeName(theme, QLocale(QLatin1String(language))), name);
        }
        QCOMPARE(AirStrings::themeName(theme, QLocale(QStringLiteral("zh_CN"))),
                 names.value(QStringLiteral("zh")).toString());
        // KHANDAQ (task 25): every other language the app offers names the theme in its own words, from its
        // translation memory (gen-design-tokens.py --check holds them to it), and a language outside the set
        // reads English, whichever languages offered.json lists.
        for (int language = 0; language < AirTokens::themeNameLanguageCount; ++language) {
            QVERIFY2(qstrlen(AirTokens::themeNames[index][language]) > 0,
                     AirTokens::themeNameLanguages[language]);
        }
        QCOMPARE(AirStrings::themeName(theme, QLocale(QStringLiteral("sv"))),
                 names.value(QStringLiteral("en")).toString());
    }
}

/**
 * KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md section 9): the names of the themes and of the patterns
 * are those of the column of the language of the set a locale is in (Air::tokenLanguage): Punjabi in
 * Shahmukhi, pa_PK, reads the column "pa"; pa and pa_IN, Punjabi in Gurmukhi, are no language of the
 * set and read English, though their language is "pa" too.
 */
void TestAirPalette::theNamesAreThoseOfTheLanguageOfTheSet()
{
    int column = -1;
    for (int at = 0; at < AirTokens::themeNameLanguageCount; ++at) {
        if (QLatin1String(AirTokens::themeNameLanguages[at]) == QLatin1String("pa")) {
            column = at;
        }
    }
    QVERIFY2(column > 0, "the names of Punjabi in Shahmukhi are in the generated table");
    int own = 0;
    for (int index = 0; index < AirTokens::themeCount; ++index) {
        const Theme theme = static_cast<Theme>(index);
        const QString english = QString::fromUtf8(AirTokens::themeNames[index][0]);
        const QString punjabi = QString::fromUtf8(AirTokens::themeNames[index][column]);
        own += punjabi != english ? 1 : 0;
        QCOMPARE(AirStrings::themeName(theme, QLocale(QStringLiteral("pa_PK"))), punjabi);
        for (const char* const gurmukhi : {"pa", "pa_IN"}) {
            QCOMPARE(AirStrings::themeName(theme, QLocale(QLatin1String(gurmukhi))), english);
        }
    }
    using AirTokens::Backgrounds::Pattern;
    for (int index = 0; index < AirTokens::Backgrounds::patternCount; ++index) {
        const Pattern pattern = static_cast<Pattern>(index);
        const QString english = QString::fromUtf8(AirTokens::Backgrounds::patternNames[index][0]);
        const QString punjabi = QString::fromUtf8(AirTokens::Backgrounds::patternNames[index][column]);
        own += punjabi != english ? 1 : 0;
        QCOMPARE(AirStrings::patternName(pattern, QLocale(QStringLiteral("pa_PK"))), punjabi);
        for (const char* const gurmukhi : {"pa", "pa_IN"}) {
            QCOMPARE(AirStrings::patternName(pattern, QLocale(QLatin1String(gurmukhi))), english);
        }
    }
    QVERIFY2(own > 10, "Punjabi names the themes and patterns in its own words");
}

void TestAirPalette::aThemeIdIsAnAuthoredThemeOrAir()
{
    for (int index = 0; index < AirTokens::themeCount; ++index) {
        QCOMPARE(AirStyle::themeOf(QLatin1String(AirTokens::themeIds[index])),
                 static_cast<Theme>(index));
    }
    QCOMPARE(AirStyle::themeOf(QStringLiteral("custom")), Theme::Air);
    QCOMPARE(AirStyle::themeOf(QString()), Theme::Air);
    QCOMPARE(AirStyle::themeOf(QStringLiteral("Sand")), Theme::Air);
}

/**
 * KHANDAQ (task 16, stage 2b, part 3): Apply in Your colours writes `theme` custom and `custom` as
 * {"base", "light", "dark"}: both sides always, only the seeds chosen, none at the top, what else a newer version
 * wrote kept; read back as the vectors "documents" read a document (AppearanceDocument::theme, tested above).
 */
void TestAirPalette::yourColoursAreWrittenAsTheContractSays()
{
    AppearanceDocument document;
    QVERIFY(document.read(R"({"format":"khandaq-appearance","theme":"ink","black":true,)"
                          R"("custom":{"base":"rose","accent":"#2A6FDB","glow":"#ffffff",)"
                          R"("light":{"ground":"#FFFFFF","shade":1}}})"));
    // As stored, whatever the theme: a side of its own, or the seeds at the top for the other.
    const AppearanceDocument::Colours stored = document.colours();
    QCOMPARE(stored.base, QStringLiteral("rose"));
    QCOMPARE(stored.light,
             (QMap<QString, QString>{{QStringLiteral("ground"), QStringLiteral("#ffffff")}}));
    QCOMPARE(stored.dark,
             (QMap<QString, QString>{{QStringLiteral("accent"), QStringLiteral("#2a6fdb")}}));

    AppearanceDocument::Colours chosen;
    chosen.base = QStringLiteral("sand");
    chosen.light.insert(QStringLiteral("accent"), QStringLiteral("#AE4C67"));
    chosen.light.insert(QStringLiteral("bubble-own"), QStringLiteral("#f8e2ca"));
    chosen.dark.insert(QStringLiteral("bubble-own"), QStringLiteral("#432e14"));
    document.setColours(chosen);
    const QJsonObject written = QJsonDocument::fromJson(document.toJson()).object();
    QCOMPARE(written.value(QStringLiteral("theme")).toString(), QStringLiteral("custom"));
    const QJsonObject custom = written.value(QStringLiteral("custom")).toObject();
    QJsonObject expected;
    expected.insert(QStringLiteral("base"), QStringLiteral("sand"));
    expected.insert(QStringLiteral("glow"), QStringLiteral("#ffffff"));
    expected.insert(QStringLiteral("light"),
                    QJsonObject{{QStringLiteral("accent"), QStringLiteral("#ae4c67")},
                                {QStringLiteral("bubble-own"), QStringLiteral("#f8e2ca")},
                                {QStringLiteral("shade"), 1}});
    expected.insert(QStringLiteral("dark"),
                    QJsonObject{{QStringLiteral("bubble-own"), QStringLiteral("#432e14")}});
    QCOMPARE(custom, expected);
    QVERIFY(written.value(QStringLiteral("black")).toBool());

    // Read back as every client reads a document: the base, the side and the seeds of that side.
    AppearanceDocument::Theme light = document.theme(false);
    QCOMPARE(light.theme, QStringLiteral("custom"));
    QCOMPARE(light.base, QStringLiteral("sand"));
    QCOMPARE(light.variant, QStringLiteral("light"));
    QVERIFY(light.hasCustom);
    QCOMPARE(light.custom.value(QStringLiteral("accent")), QStringLiteral("#ae4c67"));
    QCOMPARE(light.custom.size(), 2);
    const AppearanceDocument::Theme black = document.theme(true);
    QCOMPARE(black.variant, QStringLiteral("black"));
    QCOMPARE(black.custom,
             (QMap<QString, QString>{{QStringLiteral("bubble-own"), QStringLiteral("#432e14")}}));
    QCOMPARE(document.colours().light.value(QStringLiteral("accent")), QStringLiteral("#ae4c67"));

    // Nothing chosen on a side still writes the side; a base not known is Air.
    AppearanceDocument::Colours none;
    none.base = QStringLiteral("dusk");
    document.setColours(none);
    const QJsonObject empty =
        QJsonDocument::fromJson(document.toJson()).object().value(QStringLiteral("custom")).toObject();
    QCOMPARE(empty.value(QStringLiteral("base")).toString(), QStringLiteral("air"));
    QCOMPARE(empty.value(QStringLiteral("dark")).toObject(), QJsonObject());
    QCOMPARE(empty.value(QStringLiteral("light")).toObject(),
             (QJsonObject{{QStringLiteral("shade"), 1}}));
    QVERIFY(document.theme(true).custom.isEmpty());
    QCOMPARE(document.theme(true).base, QStringLiteral("air"));
}

int main(int argc, char* argv[])
{
    // The colours need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirPalette test;
    return QTest::qExec(&test, argc, argv);
}

#include "airpalette_test.moc"
