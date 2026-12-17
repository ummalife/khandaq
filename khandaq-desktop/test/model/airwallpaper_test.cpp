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

// KHANDAQ (task 16, stage 3): the chat wallpapers against what every client reads (design/DESIGN.md, "Chat
// backgrounds"): the reading of a document, the gradients, the inks and the samples, the fit of one side and of
// both, the geometry of tools/appearance/patterns.json and the constants and names of tokens.json. Part 2: what
// Apply writes for every chat and for one, Reset for this chat, the solid colour per side, aurora's own default
// and soft share, and the gradients at every brightness.

#include "src/model/air/airwallpaper.h"
#include "src/persistence/appearancedocument.h"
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
#ifndef KHANDAQ_PATTERNS
#error "KHANDAQ_PATTERNS names tools/appearance/patterns.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_DESIGN_TOKENS
#error "KHANDAQ_DESIGN_TOKENS names design/system/tokens.json (cmake/Testing.cmake)"
#endif

using AirTokens::Color;
using AirTokens::Side;
namespace Spec = AirTokens::Backgrounds;
namespace Wallpaper = Air::Wallpaper;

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
    static const QJsonObject read = readJson(KHANDAQ_THEME_VECTORS);
    return read;
}

QJsonObject backgroundVectors()
{
    return vectors().value(QStringLiteral("backgrounds")).toObject();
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

int themeNamed(const QString& name)
{
    for (int index = 0; index < AirTokens::themeCount; ++index) {
        if (name == QLatin1String(AirTokens::themeIds[index])) {
            return index;
        }
    }
    return -1;
}

Side sideNamed(const QString& name)
{
    for (int index = 0; index < AirTokens::sideCount; ++index) {
        if (name == QLatin1String(AirTokens::sideIds[index])) {
            return static_cast<Side>(index);
        }
    }
    return Side::Light;
}

/** An authored palette, "theme-side", as the clients hold it. */
Wallpaper::Palette paletteOf(int theme, Side side)
{
    Wallpaper::Palette palette = Wallpaper::Palette();
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        palette[static_cast<size_t>(index)] =
            AirTokens::palettes[theme][static_cast<int>(side)][index];
    }
    return palette;
}

QRgb roleOf(const Wallpaper::Palette& palette, Color color)
{
    return palette[static_cast<size_t>(color)];
}

QString settingName(Wallpaper::Setting setting)
{
    switch (setting) {
    case Wallpaper::Setting::Intensity:
        return QStringLiteral("intensity");
    case Wallpaper::Setting::Dim:
        return QStringLiteral("dim");
    case Wallpaper::Setting::Brightness:
        break;
    }
    return QStringLiteral("brightness");
}

QVector<QRgb> samplesOf(const QJsonValue& value)
{
    QVector<QRgb> out;
    for (const QJsonValue& sample : value.toArray()) {
        out.append(rgba(sample.toString()));
    }
    return out;
}

/** The wallpaper the fit was given: the entry as the document holds it, "stored" of the vector. */
Wallpaper::Entry storedOf(const QJsonObject& item)
{
    return Wallpaper::read(item.value(QStringLiteral("stored")));
}

QJsonArray sidesJson(const QVector<Side>& sides)
{
    QJsonArray out;
    for (const Side side : sides) {
        out.append(QLatin1String(AirTokens::sideIds[static_cast<int>(side)]));
    }
    return out;
}

/** What the fit moved as the vectors write it; with bySide, the sides that blended as it began. */
QJsonArray movedJson(const QVector<Wallpaper::Moved>& moved, bool bySide)
{
    QJsonArray out;
    for (const Wallpaper::Moved& item : moved) {
        QJsonObject one;
        one.insert(QStringLiteral("setting"), settingName(item.setting));
        one.insert(QStringLiteral("from"), item.from);
        one.insert(QStringLiteral("to"), item.to);
        if (bySide) {
            one.insert(QStringLiteral("sides"), sidesJson(item.sides));
        }
        out.append(one);
    }
    return out;
}

/** Whether a number of a table is the vector's within 0.0001. */
bool within(double value, const QJsonValue& expected)
{
    return std::fabs(value - expected.toDouble()) <= 0.0001 + 1e-12;
}
} // namespace

class TestAirWallpaper : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void documentsAreReadAsEveryClientReadsThem();
    void gradientStopsAreTheVectors();
    void inksAndSamplesAreTheVectors();
    void theFitOfOneSideIsTheVector();
    void theFitOfBothSidesIsTheVector();
    void theTilesCarryWhatTheSlidersShow();
    void theGeometryIsPatternsJson();
    void theNamesAndConstantsAreTokensJson();
    void applyWritesTheFieldsOfItsKindAndKeepsUnknownKeys();
    void restoreRemovesTheBackgrounds();
    void writesAndResetsAreTheVectors();
    void gradientsAtEveryBrightnessAreTheVectors();
    void aSolidColourHasAColourForEachSide();
    void auroraStartsFainterAtTheSoftShare();
};

void TestAirWallpaper::initTestCase()
{
    QVERIFY2(!backgroundVectors().isEmpty(), KHANDAQ_THEME_VECTORS);
    QVERIFY(tolerance() >= 0);
}

/** backgrounds.documents: what a conversation draws for a stored document and a chat key, exactly. */
void TestAirWallpaper::documentsAreReadAsEveryClientReadsThem()
{
    const QJsonArray documents = backgroundVectors().value(QStringLiteral("documents")).toArray();
    QVERIFY(documents.size() >= 17);
    for (const QJsonValue& value : documents) {
        const QJsonObject item = value.toObject();
        const QJsonObject document = item.value(QStringLiteral("document")).toObject();
        const Wallpaper::Resolved resolved =
            Wallpaper::resolve(document, item.value(QStringLiteral("chat")).toString());
        QJsonObject got = Wallpaper::toJson(resolved.entry);
        got.insert(QStringLiteral("scope"),
                   resolved.chat ? QStringLiteral("chat") : QStringLiteral("all"));
        const QJsonObject expected = item.value(QStringLiteral("background")).toObject();
        const QString where =
            QString::fromUtf8(QJsonDocument(document).toJson(QJsonDocument::Compact));
        QVERIFY2(got == expected,
                 qPrintable(where + QStringLiteral(" -> ")
                            + QString::fromUtf8(QJsonDocument(got).toJson(QJsonDocument::Compact))));
        // The document reads its own the same way.
        AppearanceDocument stored;
        QJsonObject full = document;
        full.insert(QStringLiteral("format"), QStringLiteral("khandaq-appearance"));
        full.insert(QStringLiteral("version"), 1);
        QVERIFY(stored.read(QJsonDocument(full).toJson()));
        QVERIFY(stored.resolveBackground(item.value(QStringLiteral("chat")).toString()).entry
                == resolved.entry);
        if (!resolved.chat) {
            QVERIFY(stored.background() == resolved.entry);
        }
    }
}

/** backgrounds.gradients: the two stops of every authored palette, within the tolerance. */
void TestAirWallpaper::gradientStopsAreTheVectors()
{
    const QJsonObject gradients = backgroundVectors().value(QStringLiteral("gradients")).toObject();
    QCOMPARE(gradients.size(), AirTokens::themeCount * AirTokens::sideCount);
    for (auto item = gradients.constBegin(); item != gradients.constEnd(); ++item) {
        const QString key = item.key();
        const int theme = themeNamed(key.section(QLatin1Char('-'), 0, 0));
        QVERIFY2(theme >= 0, qPrintable(key));
        const Side side = sideNamed(key.section(QLatin1Char('-'), 1));
        const std::array<QRgb, 2> stops = Wallpaper::gradientStops(paletteOf(theme, side), 0.0);
        const QJsonArray expected = item.value().toArray();
        for (int index = 0; index < 2; ++index) {
            const QRgb want = rgba(expected.at(index).toString());
            QVERIFY2(near(stops[static_cast<size_t>(index)], want, tolerance()),
                     qPrintable(key + QStringLiteral(" ") + hex(stops[static_cast<size_t>(index)])
                                + QStringLiteral(" ") + hex(want)));
        }
    }
    // The chroma comes down 0.005 at a time: the vectors' stops stand at 0.03 or 0.02, which a step of 0.01
    // reaches too. Rose, light, brightness -3% stops at 0.015 on the tokens of the kit v2
    // (derive.gradient_stops: #ece5e9, #efe4ea).
    const AirTokens::Theme rose = AirTokens::Theme::Rose;
    const std::array<QRgb, 2> stops =
        Wallpaper::gradientStops(paletteOf(static_cast<int>(rose), Side::Light), -0.03);
    QVERIFY2(near(stops[0], rgba(QStringLiteral("#ece5e9")), tolerance()), qPrintable(hex(stops[0])));
    QVERIFY2(near(stops[1], rgba(QStringLiteral("#efe4ea")), tolerance()), qPrintable(hex(stops[1])));
}

/** backgrounds.inks: a pattern's ink at its alpha, and the colours it shows, within the tolerance. */
void TestAirWallpaper::inksAndSamplesAreTheVectors()
{
    const QJsonArray inks = backgroundVectors().value(QStringLiteral("inks")).toArray();
    QVERIFY(!inks.isEmpty());
    for (const QJsonValue& value : inks) {
        const QJsonObject item = value.toObject();
        const QString key = item.value(QStringLiteral("palette")).toString();
        const int theme = themeNamed(key.section(QLatin1Char('-'), 0, 0));
        const Side side = sideNamed(key.section(QLatin1Char('-'), 1));
        const Wallpaper::Palette palette = paletteOf(theme, side);
        QJsonObject stored;
        stored.insert(QStringLiteral("kind"), QStringLiteral("pattern"));
        stored.insert(QStringLiteral("pattern"), item.value(QStringLiteral("pattern")));
        stored.insert(QStringLiteral("intensity"), item.value(QStringLiteral("intensity")));
        const Wallpaper::Entry entry = Wallpaper::read(stored);
        const QString where = key + QStringLiteral(" ")
                              + item.value(QStringLiteral("pattern")).toString() + QStringLiteral(" ")
                              + QString::number(item.value(QStringLiteral("intensity")).toDouble());
        const QRgb ink = Wallpaper::withAlpha(roleOf(palette, Color::Ink3),
                                              Wallpaper::patternAlpha(entry.intensity));
        QVERIFY2(near(ink, rgba(item.value(QStringLiteral("ink")).toString()), tolerance()),
                 qPrintable(where));
        const QVector<QRgb> want = samplesOf(item.value(QStringLiteral("samples")));
        const QVector<QRgb> got = Wallpaper::samples(palette, entry, side);
        QCOMPARE(got.size(), want.size());
        for (int index = 0; index < got.size(); ++index) {
            QVERIFY2(near(got.at(index), want.at(index), tolerance()),
                     qPrintable(where + QStringLiteral(" ") + hex(got.at(index))
                                + QStringLiteral(" ") + hex(want.at(index))));
        }
    }
}

/**
 * backgrounds.fit: what the fit of one side draws and what it moved, exactly, and its warning, the
 * fix of a solid colour within the tolerance.
 */
void TestAirWallpaper::theFitOfOneSideIsTheVector()
{
    const QJsonArray fits = backgroundVectors().value(QStringLiteral("fit")).toArray();
    QVERIFY(fits.size() >= 9);
    int movedSome = 0;
    for (const QJsonValue& value : fits) {
        const QJsonObject item = value.toObject();
        const int theme = themeNamed(item.value(QStringLiteral("theme")).toString());
        const Side side = sideNamed(item.value(QStringLiteral("side")).toString());
        const Wallpaper::Entry stored = storedOf(item);
        const Air::Derive::Seeds seeds =
            Air::Derive::themeSeeds(static_cast<AirTokens::Theme>(theme), side);
        const Wallpaper::Fit fit =
            Wallpaper::fit(paletteOf(theme, side), stored, side,
                           samplesOf(item.value(QStringLiteral("photo_samples"))), &seeds);
        const QString where = QString::fromUtf8(QJsonDocument(item).toJson(QJsonDocument::Compact));
        QVERIFY2(Wallpaper::toJson(fit.drawn) == item.value(QStringLiteral("background")).toObject(),
                 qPrintable(where));
        QVERIFY2(movedJson(fit.moved, false) == item.value(QStringLiteral("moved")).toArray(),
                 qPrintable(where));
        movedSome += fit.moved.isEmpty() ? 0 : 1;
        const QJsonArray warnings = item.value(QStringLiteral("warnings")).toArray();
        QCOMPARE(fit.blending.size(), warnings.size());
        if (!warnings.isEmpty()) {
            const QJsonObject warning = warnings.first().toObject();
            QCOMPARE(warning.value(QStringLiteral("code")).toString(), QStringLiteral("blends"));
            QCOMPARE(fit.blending.first().side, side);
            QCOMPARE(fit.blending.first().hasFix, warning.contains(QStringLiteral("fix")));
            if (fit.blending.first().hasFix) {
                QVERIFY2(near(fit.blending.first().fix,
                              rgba(warning.value(QStringLiteral("fix")).toString()), tolerance()),
                         qPrintable(where));
            }
        }
    }
    // Some fits move a setting: 2 of the 9 of the kit v2's vectors.
    QVERIFY(movedSome >= 2);
}

/**
 * backgrounds.fit_both: what Apply writes, the light side and the night side fitted at once: the
 * wallpaper, what moved with the sides that forced it, and the sides that still blend, exactly.
 */
void TestAirWallpaper::theFitOfBothSidesIsTheVector()
{
    const QJsonArray fits = backgroundVectors().value(QStringLiteral("fit_both")).toArray();
    QVERIFY(fits.size() >= 9);
    for (const QJsonValue& value : fits) {
        const QJsonObject item = value.toObject();
        const int theme = themeNamed(item.value(QStringLiteral("theme")).toString());
        const Side night = sideNamed(item.value(QStringLiteral("night")).toString());
        const Wallpaper::Entry stored = storedOf(item);
        const AirTokens::Theme authored = static_cast<AirTokens::Theme>(theme);
        const Air::Derive::Seeds lightSeeds = Air::Derive::themeSeeds(authored, Side::Light);
        const Air::Derive::Seeds nightSeeds = Air::Derive::themeSeeds(authored, night);
        const Wallpaper::Fit fit =
            Wallpaper::fitBoth(paletteOf(theme, Side::Light), paletteOf(theme, night), night,
                               stored, samplesOf(item.value(QStringLiteral("photo_samples"))),
                               &lightSeeds, &nightSeeds);
        const QString where = QString::fromUtf8(QJsonDocument(item).toJson(QJsonDocument::Compact));
        QVERIFY2(Wallpaper::toJson(fit.drawn) == item.value(QStringLiteral("background")).toObject(),
                 qPrintable(where));
        QVERIFY2(movedJson(fit.moved, true) == item.value(QStringLiteral("moved")).toArray(),
                 qPrintable(where));
        const QJsonArray warnings = item.value(QStringLiteral("warnings")).toArray();
        QVector<Side> blending;
        for (const Wallpaper::Blend& blend : fit.blending) {
            blending.append(blend.side);
        }
        if (warnings.isEmpty()) {
            QVERIFY2(blending.isEmpty(), qPrintable(where));
            continue;
        }
        const QJsonObject warning = warnings.first().toObject();
        QVERIFY2(sidesJson(blending) == warning.value(QStringLiteral("sides")).toArray(),
                 qPrintable(where));
        const QJsonObject fixes = warning.value(QStringLiteral("fix")).toObject();
        for (const Wallpaper::Blend& blend : fit.blending) {
            const QString side = QLatin1String(AirTokens::sideIds[static_cast<int>(blend.side)]);
            QCOMPARE(blend.hasFix, fixes.contains(side));
            if (blend.hasFix) {
                QVERIFY2(near(blend.fix, rgba(fixes.value(side).toString()), tolerance()),
                         qPrintable(where));
            }
        }
    }
}

/**
 * backgrounds.carry, exactly: from what the screen shows (fitted, or the person's after Set back)
 * what it carries, and the entry each tile then shows and a tap chooses.
 */
void TestAirWallpaper::theTilesCarryWhatTheSlidersShow()
{
    const QJsonArray cases = backgroundVectors().value(QStringLiteral("carry")).toArray();
    QVERIFY(cases.size() >= 6);
    const auto carriedOf = [](const QJsonObject& stored) {
        Wallpaper::Carried carried;
        carried.hasBrightness = stored.contains(QStringLiteral("brightness"));
        carried.brightness = stored.value(QStringLiteral("brightness")).toDouble(carried.brightness);
        carried.hasIntensity = stored.contains(QStringLiteral("intensity"));
        carried.intensity = stored.value(QStringLiteral("intensity")).toDouble(carried.intensity);
        carried.hasScale = stored.contains(QStringLiteral("scale"));
        carried.scale = stored.value(QStringLiteral("scale")).toDouble(carried.scale);
        return carried;
    };
    const auto jsonOf = [](const Wallpaper::Carried& carried) {
        QJsonObject out;
        if (carried.hasBrightness) {
            out.insert(QStringLiteral("brightness"), carried.brightness);
        }
        if (carried.hasIntensity) {
            out.insert(QStringLiteral("intensity"), carried.intensity);
        }
        if (carried.hasScale) {
            out.insert(QStringLiteral("scale"), carried.scale);
        }
        return out;
    };
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QString where = item.value(QStringLiteral("case")).toString();
        const Wallpaper::Carried carried =
            Wallpaper::carrySettings(carriedOf(item.value(QStringLiteral("carried_before")).toObject()),
                                     Wallpaper::read(item.value(QStringLiteral("shown"))));
        QVERIFY2(jsonOf(carried) == item.value(QStringLiteral("carried")).toObject(),
                 qPrintable(where));
        const QJsonArray tiles = item.value(QStringLiteral("tiles")).toArray();
        QCOMPARE(tiles.size(), 7);
        Wallpaper::Pattern aurora = Wallpaper::Pattern::Khatam;
        QVERIFY(Wallpaper::patternOf(QStringLiteral("aurora"), &aurora));
        // The Solid colour tile (a chat's page) with no colour of its own, then with the one the page shows.
        Wallpaper::SolidColour chosen;
        chosen.light = rgba(QStringLiteral("#f4e9dc"));
        chosen.dark = rgba(QStringLiteral("#1e2622"));
        const Wallpaper::Entry shown[] =
            {Wallpaper::tileEntry(carried, Wallpaper::Kind::None),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Gradient, Wallpaper::Gradient::Linear),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Gradient, Wallpaper::Gradient::Radial),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Pattern, Wallpaper::Gradient::Linear,
                                  Wallpaper::Pattern::Khatam),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Pattern, Wallpaper::Gradient::Linear,
                                  aurora),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Solid),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Solid, Wallpaper::Gradient::Linear,
                                  Wallpaper::Pattern::Khatam, &chosen)};
        for (int index = 0; index < tiles.size(); ++index) {
            QVERIFY2(Wallpaper::toJson(shown[index]) == tiles.at(index).toObject(),
                     qPrintable(where + QStringLiteral(", tile %1").arg(index)));
        }
    }
}

/** The tables gen-design-tokens.py writes are tools/appearance/patterns.json, each number within 0.0001. */
void TestAirWallpaper::theGeometryIsPatternsJson()
{
    const QJsonObject patterns = readJson(KHANDAQ_PATTERNS);
    QCOMPARE(patterns.size(), Spec::patternCount);
    for (int index = 0; index < Spec::patternCount; ++index) {
        const QString id = QLatin1String(Spec::patternIds[index]);
        QVERIFY2(patterns.contains(id), qPrintable(id));
        const QJsonObject shape = patterns.value(id).toObject();
        const Spec::PatternSpec& spec = Spec::patterns[index];
        const QString kind = shape.value(QStringLiteral("kind")).toString();
        if (kind == QLatin1String("tile")) {
            QCOMPARE(spec.kind, Spec::PatternKind::Tile);
            const QJsonArray tile = shape.value(QStringLiteral("tile")).toArray();
            QVERIFY2(within(spec.tileWidth, tile.at(0)) && within(spec.tileHeight, tile.at(1)),
                     qPrintable(id));
            QCOMPARE(spec.closed, shape.value(QStringLiteral("closed")).toBool());
            const QJsonArray coverage = shape.value(QStringLiteral("coverage")).toArray();
            QVERIFY2(within(spec.strokeCoverage, coverage.at(0))
                         && within(spec.dotCoverage, coverage.at(1)),
                     qPrintable(id));
            const QJsonArray lines = shape.value(QStringLiteral("lines")).toArray();
            QCOMPARE(spec.lineCount, lines.size());
            for (int line = 0; line < lines.size(); ++line) {
                const Spec::Polyline& polyline = Spec::polylines[spec.firstLine + line];
                const QJsonArray numbers = lines.at(line).toArray();
                QCOMPARE(polyline.count * 2, numbers.size());
                for (int at = 0; at < numbers.size(); ++at) {
                    QVERIFY2(within(Spec::points[polyline.first + at], numbers.at(at)),
                             qPrintable(
                                 QStringLiteral("%1 line %2 number %3").arg(id).arg(line).arg(at)));
                }
            }
            const QJsonArray dots = shape.value(QStringLiteral("dots")).toArray();
            QCOMPARE(spec.dotCount, dots.size());
            for (int dot = 0; dot < dots.size(); ++dot) {
                const Spec::Dot& made = Spec::dots[spec.firstDot + dot];
                const QJsonArray numbers = dots.at(dot).toArray();
                QVERIFY2(within(made.x, numbers.at(0)) && within(made.y, numbers.at(1))
                             && within(made.r, numbers.at(2)),
                         qPrintable(id));
            }
        } else if (kind == QLatin1String("blobs")) {
            QCOMPARE(spec.kind, Spec::PatternKind::Blobs);
            const QJsonArray blobs = shape.value(QStringLiteral("blobs")).toArray();
            QCOMPARE(spec.blobCount, blobs.size());
            for (int blob = 0; blob < blobs.size(); ++blob) {
                const Spec::Blob& made = Spec::blobs[spec.firstBlob + blob];
                const QJsonArray numbers = blobs.at(blob).toArray();
                QVERIFY2(within(made.x, numbers.at(0)) && within(made.y, numbers.at(1))
                             && within(made.rx, numbers.at(2)) && within(made.ry, numbers.at(3)),
                         qPrintable(id));
                QCOMPARE(made.role == Spec::BlobRole::Own ? QStringLiteral("own")
                                                          : QStringLiteral("seen"),
                         numbers.at(4).toString());
            }
        } else {
            QCOMPARE(kind, QStringLiteral("bands"));
            QCOMPARE(spec.kind, Spec::PatternKind::Bands);
            const QJsonArray bands = shape.value(QStringLiteral("bands")).toArray();
            QCOMPARE(spec.bandCount, bands.size());
            for (int band = 0; band < bands.size(); ++band) {
                const Spec::Band& made = Spec::bands[spec.firstBand + band];
                const QJsonArray numbers = bands.at(band).toArray();
                QVERIFY2(within(made.y, numbers.at(0)) && within(made.amplitude, numbers.at(1))
                             && within(made.period, numbers.at(2))
                             && within(made.phase, numbers.at(3)),
                         qPrintable(id));
            }
        }
    }
}

/**
 * The order, the names in the languages tokens.json holds and the constants of backgrounds are tokens.json's; every
 * other language the app offers has names of its own, from its translation memory (gen-design-tokens.py --check).
 */
void TestAirWallpaper::theNamesAndConstantsAreTokensJson()
{
    const QJsonObject tokens =
        readJson(KHANDAQ_DESIGN_TOKENS).value(QStringLiteral("backgrounds")).toObject();
    QVERIFY(!tokens.isEmpty());
    const QJsonArray order = tokens.value(QStringLiteral("order")).toArray();
    QCOMPARE(order.size(), Spec::patternCount);
    const QJsonObject names = tokens.value(QStringLiteral("names")).toObject();
    for (int index = 0; index < Spec::patternCount; ++index) {
        QCOMPARE(QString::fromLatin1(Spec::patternIds[index]), order.at(index).toString());
        const QJsonObject named = names.value(order.at(index).toString()).toObject();
        QStringList listed;
        for (int language = 0; language < AirTokens::themeNameLanguageCount; ++language) {
            const QString code = QLatin1String(AirTokens::themeNameLanguages[language]);
            const QString name = QString::fromUtf8(Spec::patternNames[index][language]);
            listed.append(code);
            if (named.contains(code)) {
                QCOMPARE(name, named.value(code).toString());
            } else {
                QVERIFY2(!name.isEmpty(), qPrintable(code));
            }
        }
        for (const QString& code : named.keys()) {
            QVERIFY2(listed.contains(code), qPrintable(code));
        }
    }
    const auto number = [&tokens](const QString& group, const QString& key) {
        return tokens.value(group).toObject().value(key);
    };
    QCOMPARE(Spec::unit, tokens.value(QStringLiteral("unit")).toDouble());
    QCOMPARE(Spec::stroke, tokens.value(QStringLiteral("stroke")).toDouble());
    QCOMPARE(Spec::inkAlphaBase,
             number(QStringLiteral("ink-alpha"), QStringLiteral("base")).toDouble());
    QCOMPARE(Spec::inkAlphaPerIntensity,
             number(QStringLiteral("ink-alpha"), QStringLiteral("per-intensity")).toDouble());
    QCOMPARE(Spec::inkAlphaSoft,
             number(QStringLiteral("ink-alpha"), QStringLiteral("soft")).toDouble());
    const QJsonObject defaults = tokens.value(QStringLiteral("defaults")).toObject();
    QCOMPARE(Spec::defaultIntensity, defaults.value(QStringLiteral("intensity")).toDouble());
    QCOMPARE(Spec::defaultScale, defaults.value(QStringLiteral("scale")).toDouble());
    QCOMPARE(Spec::defaultBrightness, defaults.value(QStringLiteral("brightness")).toDouble());
    QCOMPARE(Spec::defaultDimLight,
             defaults.value(QStringLiteral("dim")).toObject().value(QStringLiteral("light")).toDouble());
    QCOMPARE(Spec::defaultDimDark,
             defaults.value(QStringLiteral("dim")).toObject().value(QStringLiteral("dark")).toDouble());
    QCOMPARE(Spec::defaultBlur, defaults.value(QStringLiteral("blur")).toDouble());
    const QJsonObject ranges = tokens.value(QStringLiteral("ranges")).toObject();
    const std::pair<const char*, std::pair<double, double>> bounds[] =
        {{"intensity", {Spec::intensityMin, Spec::intensityMax}},
         {"scale", {Spec::scaleMin, Spec::scaleMax}},
         {"brightness", {Spec::brightnessMin, Spec::brightnessMax}},
         {"dim", {Spec::dimMin, Spec::dimMax}},
         {"blur", {Spec::blurMin, Spec::blurMax}}};
    for (const auto& bound : bounds) {
        const QJsonArray range = ranges.value(QLatin1String(bound.first)).toArray();
        QCOMPARE(bound.second.first, range.at(0).toDouble());
        QCOMPARE(bound.second.second, range.at(1).toDouble());
    }
    QCOMPARE(Spec::intensityStep,
             number(QStringLiteral("fit"), QStringLiteral("intensity-step")).toDouble());
    QCOMPARE(Spec::dimStep, number(QStringLiteral("fit"), QStringLiteral("dim-step")).toDouble());
    QCOMPARE(Spec::brightnessStep,
             number(QStringLiteral("fit"), QStringLiteral("brightness-step")).toDouble());
    QCOMPARE(Spec::gradientChroma,
             number(QStringLiteral("fit"), QStringLiteral("gradient-chroma")).toDouble());
    QCOMPARE(Spec::gradientChromaStep,
             number(QStringLiteral("fit"), QStringLiteral("gradient-chroma-step")).toDouble());
    const QJsonObject draw = tokens.value(QStringLiteral("draw")).toObject();
    QCOMPARE(Spec::radialCentreX,
             draw.value(QStringLiteral("radial-centre")).toArray().at(0).toDouble());
    QCOMPARE(Spec::radialCentreY,
             draw.value(QStringLiteral("radial-centre")).toArray().at(1).toDouble());
    QCOMPARE(Spec::radialRadius, draw.value(QStringLiteral("radial-radius")).toDouble());
    QCOMPARE(Spec::waveStep, draw.value(QStringLiteral("wave-step")).toDouble());
    QCOMPARE(Spec::blobMean, draw.value(QStringLiteral("blob-mean")).toDouble());
    QCOMPARE(Spec::intensitySliderStep,
             number(QStringLiteral("steps"), QStringLiteral("intensity")).toDouble());
    QCOMPARE(Spec::scaleSliderStep,
             number(QStringLiteral("steps"), QStringLiteral("scale")).toDouble());
    QCOMPARE(Spec::brightnessSliderStep,
             number(QStringLiteral("steps"), QStringLiteral("brightness")).toDouble());
    QCOMPARE(Spec::dimSliderStep, number(QStringLiteral("steps"), QStringLiteral("dim")).toDouble());
    QCOMPARE(Spec::blurSliderStep, number(QStringLiteral("steps"), QStringLiteral("blur")).toDouble());
}

/**
 * Apply writes `background` with the fields of its kind only: the known fields of another kind go, every key of the
 * entry this version does not know stays, and an entry that reads the same is left as it is written.
 */
void TestAirWallpaper::applyWritesTheFieldsOfItsKindAndKeepsUnknownKeys()
{
    AppearanceDocument document;
    QVERIFY(document.read(QByteArrayLiteral(
        R"({"format":"khandaq-appearance","version":1,"background":{"kind":"gradient","gradient":"radial",)"
        R"("brightness":0.1,"x-later":{"a":1},"intensity":0.3},"x-top":true})")));
    QCOMPARE(document.background().kind, Wallpaper::Kind::Gradient);
    Wallpaper::Entry khatam;
    khatam.kind = Wallpaper::Kind::Pattern;
    khatam.pattern = Wallpaper::Pattern::Khatam;
    khatam.intensity = 0.35;
    document.setBackground(khatam);
    const QJsonObject written = QJsonDocument::fromJson(document.toJson()).object();
    QJsonObject expected;
    expected.insert(QStringLiteral("kind"), QStringLiteral("pattern"));
    expected.insert(QStringLiteral("pattern"), QStringLiteral("khatam"));
    expected.insert(QStringLiteral("intensity"), 0.35);
    expected.insert(QStringLiteral("scale"), 1.0);
    expected.insert(QStringLiteral("brightness"), 0.0);
    QJsonObject later;
    later.insert(QStringLiteral("a"), 1);
    expected.insert(QStringLiteral("x-later"), later);
    QCOMPARE(written.value(QStringLiteral("background")).toObject(), expected);
    QVERIFY(written.value(QStringLiteral("x-top")).toBool());
    QVERIFY(document.background() == khatam);

    // To a gradient: the pattern's fields go, the brightness is its own.
    Wallpaper::Entry radial;
    radial.kind = Wallpaper::Kind::Gradient;
    radial.gradient = Wallpaper::Gradient::Radial;
    radial.brightness = -0.04;
    document.setBackground(radial);
    QJsonObject gradient =
        QJsonDocument::fromJson(document.toJson()).object().value(QStringLiteral("background")).toObject();
    QCOMPARE(gradient.keys(), (QStringList{QStringLiteral("brightness"), QStringLiteral("gradient"),
                                           QStringLiteral("kind"), QStringLiteral("x-later")}));
    QCOMPARE(gradient.value(QStringLiteral("brightness")).toDouble(), -0.04);
    // None writes its kind alone.
    document.setBackground(Wallpaper::Entry());
    QCOMPARE(QJsonDocument::fromJson(document.toJson())
                 .object()
                 .value(QStringLiteral("background"))
                 .toObject()
                 .keys(),
             (QStringList{QStringLiteral("kind"), QStringLiteral("x-later")}));

    // A kind this version does not know reads as none and stays until another is chosen.
    QVERIFY(document.read(QByteArrayLiteral(
        R"({"format":"khandaq-appearance","version":1,"background":{"kind":"video","clip":"x"}})")));
    document.setBackground(Wallpaper::Entry());
    QCOMPARE(QJsonDocument::fromJson(document.toJson())
                 .object()
                 .value(QStringLiteral("background"))
                 .toObject()
                 .value(QStringLiteral("kind"))
                 .toString(),
             QStringLiteral("video"));
}

/** Restore default appearance takes `background` and `chats` away; a key not known stays. */
void TestAirWallpaper::restoreRemovesTheBackgrounds()
{
    AppearanceDocument document;
    QVERIFY(document.read(QByteArrayLiteral(
        R"({"format":"khandaq-appearance","version":1,"background":{"kind":"pattern","pattern":"dots"},)"
        R"("chats":{"AB":{"kind":"gradient"}},"x-top":1})")));
    const QJsonObject restored = QJsonDocument::fromJson(document.restored().toJson()).object();
    QVERIFY(!restored.contains(QStringLiteral("background")));
    QVERIFY(!restored.contains(QStringLiteral("chats")));
    QCOMPARE(restored.value(QStringLiteral("x-top")).toInt(), 1);
    QCOMPARE(document.restored().background().kind, Wallpaper::Kind::None);
}

namespace {
/** A document of the vectors as the profile keeps it: with its format and version. */
QJsonObject kept(const QJsonObject& document)
{
    QJsonObject out = document;
    out.insert(QStringLiteral("format"), QStringLiteral("khandaq-appearance"));
    out.insert(QStringLiteral("version"), 1);
    return out;
}
} // namespace

/**
 * backgrounds.writes and backgrounds.resets, exactly: what Apply writes for every chat (write_background) and for one
 * (write_chat_background: the key in upper case, every other spelling gone, the entry's unknown keys kept), and what
 * Reset for this chat leaves; through the port and through the profile's document.
 */
void TestAirWallpaper::writesAndResetsAreTheVectors()
{
    const QJsonArray writes = backgroundVectors().value(QStringLiteral("writes")).toArray();
    QVERIFY(writes.size() >= 6);
    int chats = 0;
    for (const QJsonValue& value : writes) {
        const QJsonObject item = value.toObject();
        const QJsonObject document = item.value(QStringLiteral("document")).toObject();
        const Wallpaper::Entry chosen = Wallpaper::read(item.value(QStringLiteral("chosen")));
        const QJsonObject written = item.value(QStringLiteral("written")).toObject();
        const QString where = QString::fromUtf8(QJsonDocument(item).toJson(QJsonDocument::Compact));
        AppearanceDocument stored;
        QVERIFY(stored.read(QJsonDocument(kept(document)).toJson()));
        QJsonObject got;
        if (item.value(QStringLiteral("chat")).isNull()) {
            got = Wallpaper::writeBackground(document, chosen);
            stored.setBackground(chosen);
        } else {
            const QString chat = item.value(QStringLiteral("chat")).toString();
            got = Wallpaper::writeChatBackground(document, chat, chosen);
            stored.setChatBackground(chat, chosen);
            ++chats;
        }
        QVERIFY2(got == written,
                 qPrintable(where + QStringLiteral(" -> ")
                            + QString::fromUtf8(QJsonDocument(got).toJson(QJsonDocument::Compact))));
        QVERIFY2(QJsonDocument::fromJson(stored.toJson()).object() == kept(written), qPrintable(where));
    }
    QVERIFY(chats >= 3);
    const QJsonArray resets = backgroundVectors().value(QStringLiteral("resets")).toArray();
    QVERIFY(resets.size() >= 4);
    for (const QJsonValue& value : resets) {
        const QJsonObject item = value.toObject();
        const QJsonObject document = item.value(QStringLiteral("document")).toObject();
        const QString chat = item.value(QStringLiteral("chat")).toString();
        const QJsonObject written = item.value(QStringLiteral("written")).toObject();
        const QString where = QString::fromUtf8(QJsonDocument(item).toJson(QJsonDocument::Compact));
        QVERIFY2(Wallpaper::resetChatBackground(document, chat) == written, qPrintable(where));
        AppearanceDocument stored;
        QVERIFY(stored.read(QJsonDocument(kept(document)).toJson()));
        QCOMPARE(stored.resetChatBackground(chat), written != document);
        QVERIFY2(QJsonDocument::fromJson(stored.toJson()).object() == kept(written), qPrintable(where));
        // What a conversation of that chat draws next: the wallpaper of every chat.
        QVERIFY(!stored.resolveBackground(chat).chat);
    }
}

/**
 * backgrounds.gradients_by_brightness: the two stops of every authored palette at each brightness, within the
 * tolerance; a chroma step other than 0.005 misses some of them.
 */
void TestAirWallpaper::gradientsAtEveryBrightnessAreTheVectors()
{
    const QJsonObject all =
        backgroundVectors().value(QStringLiteral("gradients_by_brightness")).toObject();
    QCOMPARE(all.size(), AirTokens::themeCount * AirTokens::sideCount);
    int checked = 0;
    for (auto palette = all.constBegin(); palette != all.constEnd(); ++palette) {
        const QString key = palette.key();
        const int theme = themeNamed(key.section(QLatin1Char('-'), 0, 0));
        QVERIFY2(theme >= 0, qPrintable(key));
        const Side side = sideNamed(key.section(QLatin1Char('-'), 1));
        const QJsonObject byBrightness = palette.value().toObject();
        QVERIFY(byBrightness.size() >= 8);
        for (auto item = byBrightness.constBegin(); item != byBrightness.constEnd(); ++item) {
            bool ok = false;
            const double brightness = item.key().toDouble(&ok);
            QVERIFY2(ok, qPrintable(item.key()));
            const std::array<QRgb, 2> stops =
                Wallpaper::gradientStops(paletteOf(theme, side), brightness);
            const QJsonArray expected = item.value().toArray();
            for (int index = 0; index < 2; ++index) {
                const QRgb want = rgba(expected.at(index).toString());
                QVERIFY2(near(stops[static_cast<size_t>(index)], want, tolerance()),
                         qPrintable(key + QStringLiteral(" ") + item.key() + QStringLiteral(" ")
                                    + hex(stops[static_cast<size_t>(index)]) + QStringLiteral(" ")
                                    + hex(want)));
            }
            ++checked;
        }
    }
    QCOMPARE(checked, AirTokens::themeCount * AirTokens::sideCount * 8);
}

/**
 * A solid colour of a chat (design/DESIGN.md, "The document"): {"light", "dark"} or one colour for
 * both, a bad side taking the other's; it shows the colour of the side drawn (black the dark one),
 * written always as {"light", "dark"}; its fit and Fix are per side (derive.fit_both on the tokens of
 * the kit v2: on Air white by day blends and is fixed to #f4f4f4, while #2c392e by night stands apart;
 * on Sand both blend, white to #f4f4f4 and #2c392e to #2d3a2f).
 */
void TestAirWallpaper::aSolidColourHasAColourForEachSide()
{
    const auto readOf = [](const char* json) {
        return Wallpaper::read(QJsonDocument::fromJson(QByteArray(json)).object());
    };
    const Wallpaper::Entry one = readOf(R"({"kind":"solid","colour":"#F4E9DC"})");
    QCOMPARE(one.kind, Wallpaper::Kind::Solid);
    QCOMPARE(one.colour.light, rgba(QStringLiteral("#f4e9dc")));
    QCOMPARE(one.colour.dark, rgba(QStringLiteral("#f4e9dc")));
    const Wallpaper::Entry two =
        readOf(R"({"kind":"solid","colour":{"light":"#ffffff","dark":"#2c392e"}})");
    QCOMPARE(two.colour.light, rgba(QStringLiteral("#ffffff")));
    QCOMPARE(two.colour.dark, rgba(QStringLiteral("#2c392e")));
    QCOMPARE(readOf(R"({"kind":"solid","colour":{"light":"white","dark":"#2c392e"}})").colour.light,
             rgba(QStringLiteral("#2c392e")));
    QCOMPARE(readOf(R"({"kind":"solid","colour":{"light":"#ffffff"}})").colour.dark,
             rgba(QStringLiteral("#ffffff")));
    QCOMPARE(readOf(R"({"kind":"solid","colour":{"light":7,"dark":"x"}})").kind, Wallpaper::Kind::None);
    // Written always as both sides.
    const QJsonObject written = Wallpaper::toJson(one).value(QStringLiteral("colour")).toObject();
    QCOMPARE(written.value(QStringLiteral("light")).toString(), QStringLiteral("#f4e9dc"));
    QCOMPARE(written.value(QStringLiteral("dark")).toString(), QStringLiteral("#f4e9dc"));

    // The colour of the side drawn; black draws the dark one.
    const int air = static_cast<int>(AirTokens::Theme::Air);
    QCOMPARE(Wallpaper::samples(paletteOf(air, Side::Light), two, Side::Light),
             QVector<QRgb>{rgba(QStringLiteral("#ffffff"))});
    QCOMPARE(Wallpaper::samples(paletteOf(air, Side::Dark), two, Side::Dark),
             QVector<QRgb>{rgba(QStringLiteral("#2c392e"))});
    QCOMPARE(Wallpaper::samples(paletteOf(air, Side::Black), two, Side::Black),
             QVector<QRgb>{rgba(QStringLiteral("#2c392e"))});

    // The fit and Fix by side, over each theme's seeds: on Air only the light side blends.
    const Air::Derive::Seeds airLight = Air::Derive::themeSeeds(AirTokens::Theme::Air, Side::Light);
    const Air::Derive::Seeds airDark = Air::Derive::themeSeeds(AirTokens::Theme::Air, Side::Dark);
    const Wallpaper::Fit onAir = Wallpaper::fitBoth(paletteOf(air, Side::Light), paletteOf(air, Side::Dark),
                                                    Side::Dark, two, QVector<QRgb>(), &airLight, &airDark);
    QVERIFY(onAir.drawn == two);
    QCOMPARE(onAir.blending.size(), 1);
    QCOMPARE(onAir.blending.at(0).side, Side::Light);
    QVERIFY(onAir.blending.at(0).hasFix);
    QVERIFY2(near(onAir.blending.at(0).fix, rgba(QStringLiteral("#f4f4f4")), tolerance()),
             qPrintable(hex(onAir.blending.at(0).fix)));
    // On Sand both sides blend, each with its fix.
    const int sandTheme = static_cast<int>(AirTokens::Theme::Sand);
    const Air::Derive::Seeds sandLight = Air::Derive::themeSeeds(AirTokens::Theme::Sand, Side::Light);
    const Air::Derive::Seeds sandDark = Air::Derive::themeSeeds(AirTokens::Theme::Sand, Side::Dark);
    const Wallpaper::Fit fit = Wallpaper::fitBoth(paletteOf(sandTheme, Side::Light), paletteOf(sandTheme, Side::Dark),
                                                  Side::Dark, two, QVector<QRgb>(), &sandLight, &sandDark);
    QVERIFY(fit.drawn == two);
    QCOMPARE(fit.blending.size(), 2);
    QCOMPARE(fit.blending.at(0).side, Side::Light);
    QVERIFY(fit.blending.at(0).hasFix);
    QVERIFY2(near(fit.blending.at(0).fix, rgba(QStringLiteral("#f4f4f4")), tolerance()),
             qPrintable(hex(fit.blending.at(0).fix)));
    QCOMPARE(fit.blending.at(1).side, Side::Dark);
    QVERIFY(fit.blending.at(1).hasFix);
    QVERIFY2(near(fit.blending.at(1).fix, rgba(QStringLiteral("#2d3a2f")), tolerance()),
             qPrintable(hex(fit.blending.at(1).fix)));
    QRgb fix = 0;
    QVERIFY(Wallpaper::solidFix(two, Side::Dark, &sandDark, &fix));
    QCOMPARE(fix, fit.blending.at(1).fix);
    // The other way round neither side blends: the dark side's white stands apart from Air's dark bubbles.
    const Wallpaper::Entry swapped =
        readOf(R"({"kind":"solid","colour":{"light":"#f4e9dc","dark":"#ffffff"}})");
    QVERIFY(Wallpaper::fitBoth(paletteOf(air, Side::Light), paletteOf(air, Side::Dark), Side::Dark,
                               swapped, QVector<QRgb>(), &airLight, &airDark)
                .blending.isEmpty());

    // With no colour of its own the Solid colour tile is the ground swatch of Your colours at solid-hue 60.
    const Wallpaper::SolidColour sand = Wallpaper::defaultSolidColour();
    QCOMPARE(sand.light, rgba(QStringLiteral("#fdf1e8")));
    QCOMPARE(sand.dark, rgba(QStringLiteral("#110904")));
}

/**
 * Aurora (06.12.2026): its shapes take the soft share of the ink's alpha, as the waves do, and it
 * starts at its own default 0.4 (backgrounds.defaults.pattern-intensity), so at the defaults the
 * fit leaves it on Air's light side (derive.fit_both: nothing moved).
 */
void TestAirWallpaper::auroraStartsFainterAtTheSoftShare()
{
    Wallpaper::Pattern aurora = Wallpaper::Pattern::Khatam;
    QVERIFY(Wallpaper::patternOf(QStringLiteral("aurora"), &aurora));
    QCOMPARE(Wallpaper::defaultIntensityOf(aurora), 0.4);
    QCOMPARE(Wallpaper::defaultIntensityOf(Wallpaper::Pattern::Khatam), 0.5);
    const Wallpaper::Entry tile = Wallpaper::tileEntry(Wallpaper::Carried(), Wallpaper::Kind::Pattern,
                                                       Wallpaper::Gradient::Linear, aurora);
    QCOMPARE(tile.intensity, 0.4);
    const int air = static_cast<int>(AirTokens::Theme::Air);
    const Wallpaper::Fit fit = Wallpaper::fitBoth(paletteOf(air, Side::Light),
                                                  paletteOf(air, Side::Dark), Side::Dark, tile);
    QVERIFY(fit.moved.isEmpty());
    QVERIFY(fit.blending.isEmpty());
    // derive.background_samples, Air light, aurora at the defaults: the ground, then its colours.
    const QVector<QRgb> samples = Wallpaper::samples(paletteOf(air, Side::Light), tile, Side::Light);
    const QStringList want{QStringLiteral("#edf3f1"), QStringLiteral("#edf3f1"),
                           QStringLiteral("#e9f1ef")};
    QCOMPARE(samples.size(), want.size());
    for (int index = 0; index < want.size(); ++index) {
        QVERIFY2(near(samples.at(index), rgba(want.at(index)), tolerance()),
                 qPrintable(hex(samples.at(index))));
    }
}

QTEST_GUILESS_MAIN(TestAirWallpaper)
#include "airwallpaper_test.moc"
