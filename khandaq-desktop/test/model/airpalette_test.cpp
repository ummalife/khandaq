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
