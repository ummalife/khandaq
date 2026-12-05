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

#include "src/model/air/airderive.h"
#include "src/widget/air/airtokens.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#include <cmath>
#include <cstdlib>

#ifndef KHANDAQ_THEME_VECTORS
#error "KHANDAQ_THEME_VECTORS names tools/appearance/theme_vectors.json (cmake/Testing.cmake)"
#endif

using AirTokens::Color;
using AirTokens::Side;
using AirTokens::Theme;
namespace Derive = Air::Derive;

namespace {

QJsonObject vectors()
{
    static const QJsonObject read = [] {
        QFile file(QString::fromUtf8(KHANDAQ_THEME_VECTORS));
        if (!file.open(QIODevice::ReadOnly)) {
            return QJsonObject();
        }
        return QJsonDocument::fromJson(file.readAll()).object();
    }();
    return read;
}

/** #rrggbb or #rrggbbaa as the vectors write it, as #AARRGGBB; 0 for anything else. */
QRgb rgba(const QString& hex)
{
    bool ok = false;
    const uint value = hex.mid(1).toUInt(&ok, 16);
    if (!ok || !hex.startsWith(QLatin1Char('#')) || (hex.size() != 7 && hex.size() != 9)) {
        return 0;
    }
    return hex.size() == 7 ? 0xff000000u | value : (value >> 8) | ((value & 0xffu) << 24);
}

QString hex(QRgb value)
{
    return QStringLiteral("#%1").arg(value, 8, 16, QLatin1Char('0'));
}

/** Whether two colours stand within tolerance of each other in every channel, the alpha too. */
bool near(QRgb a, QRgb b, int tolerance)
{
    return std::abs(qRed(a) - qRed(b)) <= tolerance && std::abs(qGreen(a) - qGreen(b)) <= tolerance
           && std::abs(qBlue(a) - qBlue(b)) <= tolerance
           && std::abs(qAlpha(a) - qAlpha(b)) <= tolerance;
}

int tolerance()
{
    return vectors().value(QStringLiteral("tolerance")).toInt(-1);
}

int colorNamed(const QString& name)
{
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        if (name == QLatin1String(AirTokens::colorNames[index])) {
            return index;
        }
    }
    return -1;
}

int themeNamed(const QString& name)
{
    for (int index = 0; index < AirTokens::themeCount; ++index) {
        if (name == QLatin1String(AirTokens::themeIds[index])) {
            return index;
        }
    }
    return -1;
}

int sideNamed(const QString& name)
{
    for (int index = 0; index < AirTokens::sideCount; ++index) {
        if (name == QLatin1String(AirTokens::sideIds[index])) {
            return index;
        }
    }
    return -1;
}

int seedNamed(const QString& name)
{
    for (int index = 0; index < AirTokens::Derive::seedCount; ++index) {
        if (name == QLatin1String(AirTokens::Derive::seedNames[index])) {
            return index;
        }
    }
    return -1;
}

/** The roles of a palette that differ from the vector's by more than the tolerance, with both colours. */
QStringList paletteDifferences(const Derive::Palette& palette, const QJsonObject& expected, int within)
{
    QStringList off;
    if (expected.size() != AirTokens::colorCount) {
        off.append(QStringLiteral("%1 roles in the vector").arg(expected.size()));
    }
    for (auto role = expected.constBegin(); role != expected.constEnd(); ++role) {
        const int index = colorNamed(role.key());
        if (index < 0) {
            off.append(role.key() + QStringLiteral(" unknown"));
            continue;
        }
        const QRgb want = rgba(role.value().toString());
        const QRgb got = palette[static_cast<size_t>(index)];
        if (!near(got, want, within)) {
            off.append(QStringLiteral("%1 %2 not %3").arg(role.key(), hex(got), hex(want)));
        }
    }
    return off;
}

} // namespace

/**
 * KHANDAQ (task 16, stage 2b, part 3): the port of tools/appearance/derive.py (design/DESIGN.md,
 * "Themes on tokens" and "Your colours") against the vectors every client reads: the colour math,
 * contrast, the automatic ink, the authored palettes derived on the device, a person's colours with
 * their warnings and fixes, and the swatches of Your colours.
 */
class TestAirDerive : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void oklchIsTheReferences();
    void outOfGamutKeepsHueAndLightness();
    void contrastIsTheReferences();
    void theAutomaticInkIsTheReferences();
    void everyAuthoredPaletteDerivesOnTheDevice();
    void aPersonsColoursDeriveWithTheirWarningsAndFixes();
    void aFixClearsTheWarningsOfItsSeed();
    void theSwatchesAreTheVectorsExactly();
};

void TestAirDerive::initTestCase()
{
    QVERIFY2(!vectors().isEmpty(), KHANDAQ_THEME_VECTORS);
    QCOMPARE(tolerance(), 1);
}

void TestAirDerive::oklchIsTheReferences()
{
    const QJsonArray cases = vectors().value(QStringLiteral("oklch")).toArray();
    QVERIFY(cases.size() >= 7);
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QString what = item.value(QStringLiteral("hex")).toString();
        const QRgb colour = rgba(what);
        const Derive::Lch lch = Derive::toOklch(colour);
        // The vectors keep five decimals of L and C and three of the hue.
        QVERIFY2(std::fabs(lch.l - item.value(QStringLiteral("l")).toDouble()) <= 0.6e-5,
                 qPrintable(what));
        QVERIFY2(std::fabs(lch.c - item.value(QStringLiteral("c")).toDouble()) <= 0.6e-5,
                 qPrintable(what));
        if (!item.value(QStringLiteral("h")).isNull()) {
            QVERIFY2(std::fabs(lch.h - item.value(QStringLiteral("h")).toDouble()) <= 0.6e-3,
                     qPrintable(what));
        }
        const QRgb back = Derive::fromOklch(lch.l, lch.c, lch.h);
        QVERIFY2(near(back, rgba(item.value(QStringLiteral("back")).toString()), tolerance()),
                 qPrintable(what + QLatin1Char(' ') + hex(back)));
    }
}

void TestAirDerive::outOfGamutKeepsHueAndLightness()
{
    const QJsonArray cases = vectors().value(QStringLiteral("gamut")).toArray();
    QVERIFY(cases.size() >= 3);
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const double lightness = item.value(QStringLiteral("l")).toDouble();
        const double hue = item.value(QStringLiteral("h")).toDouble();
        const QRgb made =
            Derive::fromOklch(lightness, item.value(QStringLiteral("c")).toDouble(), hue);
        const QString want = item.value(QStringLiteral("hex")).toString();
        QVERIFY2(near(made, rgba(want), tolerance()),
                 qPrintable(hex(made) + QStringLiteral(" not ") + want));
        // The chroma gave way, the lightness and the hue did not (within a channel's rounding).
        const Derive::Lch lch = Derive::toOklch(made);
        QVERIFY2(std::fabs(lch.l - lightness) < 0.01, qPrintable(want));
        QVERIFY2(std::fabs(lch.h - hue) < 1.0, qPrintable(want));
        QVERIFY(lch.c < item.value(QStringLiteral("c")).toDouble());
    }
}

void TestAirDerive::contrastIsTheReferences()
{
    const QJsonArray cases = vectors().value(QStringLiteral("contrast")).toArray();
    QVERIFY(cases.size() >= 8);
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QString fg = item.value(QStringLiteral("fg")).toString();
        const QString bg = item.value(QStringLiteral("bg")).toString();
        const double ratio = Derive::worstContrast(rgba(fg), rgba(bg));
        QVERIFY2(std::fabs(ratio - item.value(QStringLiteral("ratio")).toDouble()) <= 0.01,
                 qPrintable(fg + QStringLiteral(" on ") + bg + QStringLiteral(" ")
                            + QString::number(ratio)));
    }
}

void TestAirDerive::theAutomaticInkIsTheReferences()
{
    const QJsonArray cases = vectors().value(QStringLiteral("auto_ink")).toArray();
    QVERIFY(cases.size() >= 14);
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QRgb ink = Derive::autoInk(rgba(item.value(QStringLiteral("fill")).toString()),
                                         rgba(item.value(QStringLiteral("dark")).toString()),
                                         rgba(item.value(QStringLiteral("light")).toString()));
        QCOMPARE(hex(ink), hex(rgba(item.value(QStringLiteral("ink")).toString())));
    }
}

/**
 * The 18 authored palettes, derived here from the seeds of tokens.json, are the vectors "authored"
 * (and so the tables of airtokens.h) within the tolerance.
 */
void TestAirDerive::everyAuthoredPaletteDerivesOnTheDevice()
{
    const QJsonObject authored = vectors().value(QStringLiteral("authored")).toObject();
    QCOMPARE(authored.size(), AirTokens::themeCount * AirTokens::sideCount);
    int exact = 0;
    for (int theme = 0; theme < AirTokens::themeCount; ++theme) {
        for (int side = 0; side < AirTokens::sideCount; ++side) {
            const QString key = QStringLiteral("%1-%2").arg(QLatin1String(AirTokens::themeIds[theme]),
                                                            QLatin1String(AirTokens::sideIds[side]));
            QVector<Derive::Failure> failures;
            const Derive::Palette palette =
                Derive::derivePalette(Derive::themeSeeds(static_cast<Theme>(theme),
                                                         static_cast<Side>(side)),
                                      static_cast<Side>(side), &failures);
            const QStringList off =
                paletteDifferences(palette, authored.value(key).toObject(), tolerance());
            QVERIFY2(off.isEmpty(),
                     qPrintable(key + QStringLiteral(": ") + off.join(QStringLiteral(", "))));
            QVERIFY2(failures.isEmpty(), qPrintable(key));
            QVERIFY2(Derive::separationFailures(palette).isEmpty(), qPrintable(key));
            exact += paletteDifferences(palette, authored.value(key).toObject(), 0).isEmpty() ? 1 : 0;
        }
    }
    qInfo().noquote() << QStringLiteral("authored palettes equal to the last digit: %1 of %2")
                             .arg(exact)
                             .arg(authored.size());
}

/**
 * A person's colours over an authored theme: the palette within the tolerance, and the warnings with the same code,
 * seed, token and against, their value within the rounding of the vector, and the fix within the tolerance.
 */
void TestAirDerive::aPersonsColoursDeriveWithTheirWarningsAndFixes()
{
    const QJsonArray cases = vectors().value(QStringLiteral("custom")).toArray();
    QVERIFY(cases.size() >= 12);
    int warned = 0;
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QString what =
            QString::fromUtf8(QJsonDocument(item.value(QStringLiteral("custom")).toObject())
                                  .toJson(QJsonDocument::Compact))
            + QLatin1Char(' ') + item.value(QStringLiteral("base")).toString() + QLatin1Char(' ')
            + item.value(QStringLiteral("variant")).toString();
        const int theme = themeNamed(item.value(QStringLiteral("base")).toString());
        const int side = sideNamed(item.value(QStringLiteral("variant")).toString());
        QVERIFY2(theme >= 0 && side >= 0, qPrintable(what));
        Derive::Colours colours = Derive::Colours();
        const QJsonObject custom = item.value(QStringLiteral("custom")).toObject();
        for (auto seed = custom.constBegin(); seed != custom.constEnd(); ++seed) {
            const int index = seedNamed(seed.key());
            QVERIFY2(index >= 0, qPrintable(seed.key()));
            colours[static_cast<size_t>(index)] = rgba(seed.value().toString());
        }
        const Derive::Custom made =
            Derive::customPalette(static_cast<Theme>(theme), colours, static_cast<Side>(side));
        const QStringList off =
            paletteDifferences(made.palette, item.value(QStringLiteral("palette")).toObject(),
                               tolerance());
        QVERIFY2(off.isEmpty(),
                 qPrintable(what + QStringLiteral(": ") + off.join(QStringLiteral(", "))));
        // The palette alone is the same palette.
        QVERIFY2(Derive::customColours(static_cast<Theme>(theme), colours, static_cast<Side>(side))
                     == made.palette,
                 qPrintable(what));

        const QJsonArray warnings = item.value(QStringLiteral("warnings")).toArray();
        QVERIFY2(made.warnings.size() == warnings.size(),
                 qPrintable(what + QStringLiteral(": %1 warnings").arg(made.warnings.size())));
        for (int index = 0; index < warnings.size(); ++index) {
            const QJsonObject want = warnings.at(index).toObject();
            const Derive::Warning& got = made.warnings.at(index);
            const QString which = what + QStringLiteral(" #%1").arg(index);
            QCOMPARE(QString::fromLatin1(AirTokens::Derive::warningNames[static_cast<int>(got.code)]),
                     want.value(QStringLiteral("code")).toString());
            QVERIFY2(QLatin1String(AirTokens::Derive::seedNames[static_cast<int>(got.seed)])
                         == want.value(QStringLiteral("seed")).toString(),
                     qPrintable(which));
            QVERIFY2(QLatin1String(AirTokens::colorNames[static_cast<int>(got.token)])
                         == want.value(QStringLiteral("token")).toString(),
                     qPrintable(which));
            const QJsonValue against = want.value(QStringLiteral("against"));
            QVERIFY2(got.hasAgainst == !against.isNull(), qPrintable(which));
            if (got.hasAgainst) {
                QVERIFY2(QLatin1String(AirTokens::colorNames[static_cast<int>(got.against)])
                             == against.toString(),
                         qPrintable(which));
            }
            QVERIFY2(std::fabs(got.value - want.value(QStringLiteral("value")).toDouble()) <= 0.0011,
                     qPrintable(which + QStringLiteral(" value %1").arg(got.value)));
            QCOMPARE(got.min, want.value(QStringLiteral("min")).toDouble());
            const QJsonValue fix = want.value(QStringLiteral("fix"));
            QVERIFY2(got.hasFix == !fix.isNull(), qPrintable(which));
            if (got.hasFix) {
                QVERIFY2(near(got.fix, rgba(fix.toString()), tolerance()),
                         qPrintable(which + QStringLiteral(" fix ") + hex(got.fix)));
            }
            ++warned;
        }
    }
    QVERIFY(warned >= 10);
}

/** The fix of each warning of the vectors, put in place of its seed, leaves that seed clean. */
void TestAirDerive::aFixClearsTheWarningsOfItsSeed()
{
    const Derive::Colours none = Derive::Colours();
    Derive::Colours colours = none;
    colours[static_cast<size_t>(Derive::Seed::BubbleOwn)] = qRgb(0x77, 0x77, 0x77);
    const Derive::Custom grey = Derive::customPalette(Theme::Air, colours, Side::Light);
    QCOMPARE(grey.warnings.size(), 1);
    QCOMPARE(grey.warnings.first().code, Derive::Code::Unreadable);
    QVERIFY(grey.warnings.first().hasFix);
    colours[static_cast<size_t>(Derive::Seed::BubbleOwn)] = grey.warnings.first().fix;
    QVERIFY(Derive::customPalette(Theme::Air, colours, Side::Light).warnings.isEmpty());
    // The fix of a fill moves only its lightness: the hue and the chroma stay (a grey stays grey).
    const Derive::Lch fixed = Derive::toOklch(grey.warnings.first().fix);
    QVERIFY(fixed.c < 1e-3);
    QVERIFY(fixed.l > Derive::toOklch(qRgb(0x77, 0x77, 0x77)).l);

    // The accent moves in hue: amber on the dark side is too near "on its way".
    colours = none;
    colours[static_cast<size_t>(Derive::Seed::Accent)] = qRgb(0xe0, 0xa0, 0x30);
    const Derive::Custom amber = Derive::customPalette(Theme::Air, colours, Side::Dark);
    QCOMPARE(amber.warnings.size(), 1);
    QCOMPARE(amber.warnings.first().code, Derive::Code::AccentMeaning);
    QVERIFY(amber.warnings.first().hasFix);
    const Derive::Lch before = Derive::toOklch(qRgb(0xe0, 0xa0, 0x30));
    const Derive::Lch after = Derive::toOklch(amber.warnings.first().fix);
    QVERIFY(std::fabs(after.l - before.l) < 0.01);
    QVERIFY(std::fabs(after.h - before.h) >= 1.0);
    colours[static_cast<size_t>(Derive::Seed::Accent)] = amber.warnings.first().fix;
    QVERIFY(Derive::customPalette(Theme::Air, colours, Side::Dark).warnings.isEmpty());
    // No colour of a person: the theme's palette, no warning.
    const Derive::Custom plain = Derive::customPalette(Theme::Sand, none, Side::Black);
    QVERIFY(plain.warnings.isEmpty());
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        QCOMPARE(hex(plain.palette[static_cast<size_t>(index)]),
                 hex(AirTokens::palettes[static_cast<int>(Theme::Sand)]
                                        [static_cast<int>(Side::Black)][index]));
    }
}

/**
 * The swatches of Your colours are the vectors exactly, in their order, and the port makes each of
 * them from its OKLCH exactly as derive.py does.
 */
void TestAirDerive::theSwatchesAreTheVectorsExactly()
{
    const QJsonObject swatches = vectors().value(QStringLiteral("swatches")).toObject();
    QCOMPARE(swatches.size(), AirTokens::Derive::seedCount);
    int total = 0;
    for (int seed = 0; seed < AirTokens::Derive::seedCount; ++seed) {
        const QString name = QLatin1String(AirTokens::Derive::seedNames[seed]);
        const QJsonArray want = swatches.value(name).toArray();
        const QVector<AirTokens::Derive::Swatch> got =
            Derive::swatchesOf(static_cast<Derive::Seed>(seed));
        QCOMPARE(got.size(), want.size());
        QCOMPARE(got.size(), seed == static_cast<int>(Derive::Seed::Accent) ? 8 : 12);
        const AirTokens::Derive::SwatchSpec& spec = AirTokens::Derive::swatchSpecs[seed];
        for (int index = 0; index < want.size(); ++index) {
            const QJsonObject item = want.at(index).toObject();
            const AirTokens::Derive::Swatch& swatch = got.at(index);
            QCOMPARE(swatch.hue, item.value(QStringLiteral("hue")).toInt());
            QCOMPARE(hex(swatch.light), hex(rgba(item.value(QStringLiteral("light")).toString())));
            QCOMPARE(hex(swatch.dark), hex(rgba(item.value(QStringLiteral("dark")).toString())));
            QCOMPARE(hex(Derive::fromOklch(spec.lightLightness, spec.lightChroma, swatch.hue)),
                     hex(swatch.light));
            QCOMPARE(hex(Derive::fromOklch(spec.darkLightness, spec.darkChroma, swatch.hue)),
                     hex(swatch.dark));
            ++total;
        }
    }
    QCOMPARE(total, AirTokens::Derive::swatchCount);
}

QTEST_GUILESS_MAIN(TestAirDerive)
#include "airderive_test.moc"
