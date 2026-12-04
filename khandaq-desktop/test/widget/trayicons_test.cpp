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

// KHANDAQ (power, 01.12.2026): the icons of the tray are drawn once (TrayIcons), and look as they
// did when every blink of the mark drew them.

#include "src/widget/trayicons.h"

#include <QFile>
#include <QGuiApplication>
#include <QImage>
#include <QPainter>
#include <QSvgRenderer>
#include <QtTest/QtTest>

namespace {
const QList<int> sizes = {16, 20, 24, 32, 48, 64};

/** As Widget::updateIcons drew it every time. */
QImage drawnAnew(const QString& path, int size)
{
    QSvgRenderer renderer(path);
    QImage image(size, size, QImage::Format_ARGB32_Premultiplied);
    image.fill(Qt::transparent);
    QPainter painter(&image);
    renderer.render(&painter);
    painter.end();
    return image;
}

QImage imageOf(const QIcon& icon, int size)
{
    return icon.pixmap(QSize(size, size)).toImage().convertToFormat(
        QImage::Format_ARGB32_Premultiplied);
}
} // namespace

class TestTrayIcons : public QObject
{
    Q_OBJECT
private slots:
    void anIconLooksAsItDid_data();
    void anIconLooksAsItDid();
    void aBlinkDrawsNothingAnew();
    void theSettingChangesTheColor();
    void aStatusWithoutAnIconIsEmpty();
    void theTaskbarOfWindowsChoosesTheIcon();
};

void TestTrayIcons::anIconLooksAsItDid_data()
{
    QTest::addColumn<QString>("suffix");
    QTest::addColumn<bool>("light");
    for (const bool light : {false, true}) {
        for (const char* const status : {"online", "away", "busy", "offline"}) {
            for (const char* const mark : {"", "_event"}) {
                const QString suffix = QLatin1String(status) + QLatin1String(mark);
                const QString row = suffix + QLatin1String(light ? " light" : " dark");
                QTest::newRow(qPrintable(row)) << suffix << light;
            }
        }
    }
}

void TestTrayIcons::anIconLooksAsItDid()
{
    QFETCH(QString, suffix);
    QFETCH(bool, light);
    const QString path = QStringLiteral(":/img/taskbar/%1/taskbar_%2.svg")
                             .arg(light ? QStringLiteral("light") : QStringLiteral("dark"), suffix);
    QVERIFY2(QFile::exists(path), qPrintable(path));
    TrayIcons icons;
    // Drawn, and kept.
    for (int time = 0; time < 2; ++time) {
        const QIcon icon = icons.icon(suffix, light);
        const QList<QSize> available = icon.availableSizes();
        QCOMPARE(available.size(), sizes.size());
        for (const int size : sizes) {
            QVERIFY(available.contains(QSize(size, size)));
            QCOMPARE(imageOf(icon, size), drawnAnew(path, size));
        }
    }
}

void TestTrayIcons::aBlinkDrawsNothingAnew()
{
    TrayIcons icons;
    const qint64 plain = icons.icon(QStringLiteral("online"), false).cacheKey();
    const qint64 marked = icons.icon(QStringLiteral("online_event"), false).cacheKey();
    QVERIFY(plain != marked);
    for (int blink = 0; blink < 4; ++blink) {
        QCOMPARE(icons.icon(QStringLiteral("online"), false).cacheKey(), plain);
        QCOMPARE(icons.icon(QStringLiteral("online_event"), false).cacheKey(), marked);
    }
    // The mark shows.
    QVERIFY(imageOf(icons.icon(QStringLiteral("online"), false), 32)
            != imageOf(icons.icon(QStringLiteral("online_event"), false), 32));
}

void TestTrayIcons::theSettingChangesTheColor()
{
    TrayIcons icons;
    const QIcon dark = icons.icon(QStringLiteral("online"), false);
    const QIcon light = icons.icon(QStringLiteral("online"), true);
    QVERIFY(dark.cacheKey() != light.cacheKey());
    QCOMPARE(icons.icon(QStringLiteral("online"), false).cacheKey(), dark.cacheKey());
}

void TestTrayIcons::aStatusWithoutAnIconIsEmpty()
{
    // "blocked" and "negotiating" are statuses of others; an own status never has them, and what
    // was drawn for a missing file was an empty icon of six sizes.
    TrayIcons icons;
    const QIcon icon = icons.icon(QStringLiteral("blocked"), false);
    QCOMPARE(icon.availableSizes().size(), sizes.size());
    QCOMPARE(imageOf(icon, 32),
             drawnAnew(QStringLiteral(":/img/taskbar/dark/taskbar_blocked.svg"), 32));
}

/**
 * KHANDAQ (inbox #138, 04.12.2026): on Windows the icon of the tray and of the window's button is
 * the light one on a dark taskbar and the dark one on a light taskbar, as Windows says of it
 * (SystemUsesLightTheme); the dark one vanished on the dark taskbar Windows 10 has by default.
 * Elsewhere the settings choose, as before.
 */
void TestTrayIcons::theTaskbarOfWindowsChoosesTheIcon()
{
    QVERIFY(TrayIcons::taskbarDarkFrom(QVariant(0)));
    QVERIFY(!TrayIcons::taskbarDarkFrom(QVariant(1)));
    // Before Windows 10 1903 there is no such value, and the taskbar is dark.
    QVERIFY(TrayIcons::taskbarDarkFrom(QVariant()));
    QVERIFY(TrayIcons::taskbarDarkFrom(QVariant(QStringLiteral("unreadable"))));

    TrayIcons icons;
#ifdef Q_OS_WIN
    // What Windows says, whatever the settings chose.
    icons.lookAtTaskbar();
    QCOMPARE(icons.light(false), icons.light(true));
    QVERIFY(!icons.lookAtTaskbar());
#else
    QVERIFY(icons.light(true));
    QVERIFY(!icons.light(false));
    QVERIFY(!icons.lookAtTaskbar());
#endif
}

int main(int argc, char* argv[])
{
    // CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QGuiApplication app(argc, argv);
    TestTrayIcons test;
    return QTest::qExec(&test, argc, argv);
}

#include "trayicons_test.moc"
