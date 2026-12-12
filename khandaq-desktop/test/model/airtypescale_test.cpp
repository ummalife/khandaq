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

#include "src/model/air/airtypescale.h"

#include <QFile>
#include <QFont>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_THEME_VECTORS
#error "KHANDAQ_THEME_VECTORS names tools/appearance/theme_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air::TypeScale;

namespace {

/** The "type" vectors every client reads (task 16, stage 4); empty when the file is not there. */
QJsonObject typeVectors()
{
    QFile file(QString::fromUtf8(KHANDAQ_THEME_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object().value(QStringLiteral("type")).toObject();
}

/** A setting of the vectors: a preset by its name, or a number of the fine slider. */
double settingFactor(const QJsonValue& setting, Kind kind)
{
    const QStringList names{QStringLiteral("xs"), QStringLiteral("s"), QStringLiteral("m"),
                            QStringLiteral("l"), QStringLiteral("xl")};
    if (setting.isString()) {
        return preset(names.indexOf(setting.toString()));
    }
    return size(setting.toDouble(), kind);
}

/** A CSS weight as Qt 5 has it. */
int qtWeight(int css)
{
    switch (css) {
    case 300:
        return QFont::Light;
    case 400:
        return QFont::Normal;
    case 500:
        return QFont::Medium;
    case 600:
        return QFont::DemiBold;
    default:
        return QFont::Bold;
    }
}

Spacing spacingOf(const QString& name)
{
    return name == QLatin1String("compact")   ? Spacing::Compact
           : name == QLatin1String("relaxed") ? Spacing::Relaxed
                                              : Spacing::Normal;
}

} // namespace

class TestAirTypeScale : public QObject
{
    Q_OBJECT
private slots:
    void sizesAreThoseOfTheVectors();
    void pixelsAndLinesAreThoseOfTheVectors();
    void theLargestSizeWithTheLargestScaleIsTheClamp();
    void heavierAndTheOldDialogAreThoseOfTheVectors();
    void theLineSpacingIsItsRatioToNormal();
};

void TestAirTypeScale::sizesAreThoseOfTheVectors()
{
    const QJsonObject type = typeVectors();
    const QJsonArray message = type.value(QStringLiteral("message_size")).toArray();
    QVERIFY2(message.size() >= 18, "tools/appearance/theme_vectors.json has no \"type\": " KHANDAQ_THEME_VECTORS);
    for (const QJsonValue& value : message) {
        const QJsonObject item = value.toObject();
        const QJsonValue setting = item.value(QStringLiteral("setting"));
        QCOMPARE(settingFactor(setting, Kind::Message), item.value(QStringLiteral("factor")).toDouble());
    }
    for (const QJsonValue& value : type.value(QStringLiteral("interface_size")).toArray()) {
        const QJsonObject item = value.toObject();
        QCOMPARE(settingFactor(item.value(QStringLiteral("setting")), Kind::Interface),
                 item.value(QStringLiteral("factor")).toDouble());
    }
    // KHANDAQ (K5, X-2): the desktop's interface size, the same presets and steps to 200 %.
    const QJsonArray desktop = type.value(QStringLiteral("desktop_interface_size")).toArray();
    QVERIFY2(desktop.size() >= 10, "tools/appearance/theme_vectors.json has no \"desktop_interface_size\"");
    for (const QJsonValue& value : desktop) {
        const QJsonObject item = value.toObject();
        QCOMPARE(settingFactor(item.value(QStringLiteral("setting")), Kind::DesktopInterface),
                 item.value(QStringLiteral("factor")).toDouble());
    }
    QCOMPARE(size(2.0, Kind::DesktopInterface), 2.0);
    QCOMPARE(size(0.875, Kind::DesktopInterface), 1.0);
    QCOMPARE(size(2.0, Kind::Interface), 1.5);
    QCOMPARE(presetOf(0.9375), 1);
    QCOMPARE(presetOf(1.05), -1);
}

void TestAirTypeScale::pixelsAndLinesAreThoseOfTheVectors()
{
    const QJsonObject type = typeVectors();
    const QJsonArray message = type.value(QStringLiteral("message_px")).toArray();
    QVERIFY(message.size() >= 10);
    for (const QJsonValue& value : message) {
        const QJsonObject item = value.toObject();
        const double base = item.value(QStringLiteral("base")).toDouble();
        const double factor = item.value(QStringLiteral("factor")).toDouble();
        const double system = item.value(QStringLiteral("system")).toDouble();
        QVERIFY(qAbs(messagePx(base, factor, system) - item.value(QStringLiteral("px")).toDouble()) < 0.01);
        QCOMPARE(accessibilityLayout(factor, system),
                 item.value(QStringLiteral("accessibility_layout")).toBool());
    }
    for (const QJsonValue& value : type.value(QStringLiteral("role_px")).toArray()) {
        const QJsonObject item = value.toObject();
        QVERIFY(qAbs(rolePx(item.value(QStringLiteral("default")).toDouble(),
                            item.value(QStringLiteral("factor")).toDouble(),
                            item.value(QStringLiteral("system")).toDouble())
                     - item.value(QStringLiteral("px")).toDouble())
                < 0.01);
    }
    for (const QJsonValue& value : type.value(QStringLiteral("line_px")).toArray()) {
        const QJsonObject item = value.toObject();
        const double line = linePx(item.value(QStringLiteral("default_line")).toDouble(),
                                   item.value(QStringLiteral("default_px")).toDouble(),
                                   item.value(QStringLiteral("px")).toDouble(),
                                   spacingOf(item.value(QStringLiteral("spacing")).toString()));
        QVERIFY(qAbs(line - item.value(QStringLiteral("line")).toDouble()) < 0.01);
    }
}

void TestAirTypeScale::theLargestSizeWithTheLargestScaleIsTheClamp()
{
    const double largest = size(9.0, Kind::Message);
    QCOMPARE(largest, 2.0);
    // The desktop at 200 % of the interface is the clamp itself; iOS's largest accessibility size draws the body
    // larger by itself (16 times 3.12), and the message size never makes it smaller.
    QCOMPARE(messagePx(14.5, largest, 2.0), 48.0);
    QCOMPARE(messagePx(16, largest, 3.12), 49.92);
    QCOMPARE(messagePx(16, 1.0, 3.12), 49.92);
    QCOMPARE(messagePx(12.5, largest, 3.12), 48.0);
    QVERIFY(accessibilityLayout(largest, 1.0));
}

void TestAirTypeScale::heavierAndTheOldDialogAreThoseOfTheVectors()
{
    const QJsonObject type = typeVectors();
    const QJsonArray weights = type.value(QStringLiteral("heavier")).toArray();
    QVERIFY(weights.size() >= 5);
    for (const QJsonValue& value : weights) {
        const QJsonObject item = value.toObject();
        QCOMPARE(heavier(qtWeight(item.value(QStringLiteral("weight")).toInt())),
                 qtWeight(item.value(QStringLiteral("heavier")).toInt()));
    }
    const QJsonArray sizes = type.value(QStringLiteral("desktop_pixel_size")).toArray();
    QVERIFY(sizes.size() >= 10);
    for (const QJsonValue& value : sizes) {
        const QJsonObject item = value.toObject();
        QCOMPARE(fromPixelSize(item.value(QStringLiteral("px")).toDouble(),
                               item.value(QStringLiteral("base")).toDouble()),
                 item.value(QStringLiteral("factor")).toDouble());
    }
}

/** KHANDAQ (task 16, stage 4): Compact and Relaxed as multiples of Normal, the face's own line. */
void TestAirTypeScale::theLineSpacingIsItsRatioToNormal()
{
    QCOMPARE(Air::TypeScale::lineMultiple(Air::TypeScale::Spacing::Normal), 1.0);
    QCOMPARE(Air::TypeScale::lineMultiple(Air::TypeScale::Spacing::Compact), 1.25 / 1.375);
    QCOMPARE(Air::TypeScale::lineMultiple(Air::TypeScale::Spacing::Relaxed), 1.5 / 1.375);
}

QTEST_GUILESS_MAIN(TestAirTypeScale)
#include "airtypescale_test.moc"
