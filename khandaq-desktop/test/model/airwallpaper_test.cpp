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
// both, the geometry of tools/appearance/patterns.json and the constants and names of tokens.json.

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
    // reaches too. Rose, light, brightness -4% stops at 0.015 (derive.gradient_stops: #ebe5e8, #efe3ea).
    const AirTokens::Theme rose = AirTokens::Theme::Rose;
    const std::array<QRgb, 2> stops =
        Wallpaper::gradientStops(paletteOf(static_cast<int>(rose), Side::Light), -0.04);
    QVERIFY2(near(stops[0], rgba(QStringLiteral("#ebe5e8")), tolerance()), qPrintable(hex(stops[0])));
    QVERIFY2(near(stops[1], rgba(QStringLiteral("#efe3ea")), tolerance()), qPrintable(hex(stops[1])));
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
    QVERIFY(movedSome >= 3);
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
        QCOMPARE(tiles.size(), 5);
        Wallpaper::Pattern aurora = Wallpaper::Pattern::Khatam;
        QVERIFY(Wallpaper::patternOf(QStringLiteral("aurora"), &aurora));
        const Wallpaper::Entry shown[] =
            {Wallpaper::tileEntry(carried, Wallpaper::Kind::None),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Gradient, Wallpaper::Gradient::Linear),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Gradient, Wallpaper::Gradient::Radial),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Pattern, Wallpaper::Gradient::Linear,
                                  Wallpaper::Pattern::Khatam),
             Wallpaper::tileEntry(carried, Wallpaper::Kind::Pattern, Wallpaper::Gradient::Linear,
                                  aurora)};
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

/** The order, the names in the four languages and the constants of backgrounds are tokens.json's. */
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
        QCOMPARE(named.size(), AirTokens::themeNameLanguageCount);
        for (int language = 0; language < AirTokens::themeNameLanguageCount; ++language) {
            QCOMPARE(QString::fromUtf8(Spec::patternNames[index][language]),
                     named.value(QLatin1String(AirTokens::themeNameLanguages[language])).toString());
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

QTEST_GUILESS_MAIN(TestAirWallpaper)
#include "airwallpaper_test.moc"
