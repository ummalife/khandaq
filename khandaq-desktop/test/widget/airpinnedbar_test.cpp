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

// KHANDAQ (UX-1, 02.12.2026): the bar of the pinned message has no stripe at its side; the pin
// stands at the padding of the start edge and the words follow it, as iOS draws the bar. KHANDAQ
// (inbox #110, 04.12.2026): its title counts the pins of a chat with several.

#include "src/widget/air/airpinnedbar.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QImage>
#include <QtTest/QtTest>

namespace {
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

/** Where the pin stands: at the padding of the start edge, in the middle of the height. */
QRect pinPlace(const QWidget& bar)
{
    const QRect pin(Space::s16, (bar.height() - Size::iconSmall) / 2, Size::iconSmall,
                    Size::iconSmall);
    if (!bar.isRightToLeft()) {
        return pin;
    }
    return QRect(bar.width() - pin.x() - pin.width(), pin.y(), pin.width(), pin.height());
}

/**
 * What the bar paints of itself over its fill before the words: from the start edge to 2 px short
 * of where the words begin, 10 px after the pin. The line at its foot is left out.
 */
QRect paintedBeforeTheWords(QWidget& bar)
{
    QImage image(bar.size(), QImage::Format_ARGB32_Premultiplied);
    image.fill(Qt::white);
    bar.render(&image, QPoint(), QRegion(), QWidget::RenderFlags());
    const int wordsStart = Space::s16 + Size::iconSmall + Space::s10 - 2;
    const QRgb fill = image.pixel(image.width() / 2, 0);
    QRect painted;
    for (int y = 0; y < image.height() - 1; ++y) {
        for (int i = 0; i < wordsStart; ++i) {
            const int x = bar.isRightToLeft() ? image.width() - 1 - i : i;
            if (image.pixel(x, y) != fill) {
                painted |= QRect(x, y, 1, 1);
            }
        }
    }
    return painted;
}
} // namespace

class TestAirPinnedBar : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void cleanup();
    void onlyThePinStandsBeforeTheWords();
    void theTitleCountsThePinsInTheDigitsOfTheLanguage();
};

void TestAirPinnedBar::initTestCase()
{
    Q_INIT_RESOURCE(translations);
    Translator::translate(QStringLiteral("en"));
}

void TestAirPinnedBar::cleanup()
{
    Translator::translate(QStringLiteral("en"));
}

void TestAirPinnedBar::onlyThePinStandsBeforeTheWords()
{
    AirPinnedBar bar;
    bar.setPreview(QStringLiteral("Check line from Oleg"));
    bar.resize(Size::listColumn, bar.sizeHint().height());

    // Before UX-1 a stripe of ink stood at the padding, the height of the bar less its padding,
    // and the pin after it.
    QRect painted = paintedBeforeTheWords(bar);
    QVERIFY2(!painted.isEmpty(), "the pin is drawn");
    QVERIFY2(pinPlace(bar).contains(painted), "nothing but the pin before the words");

    // In Arabic the pin stands at the right edge, with nothing before it either.
    bar.setLayoutDirection(Qt::RightToLeft);
    painted = paintedBeforeTheWords(bar);
    QVERIFY2(!painted.isEmpty(), "the pin is drawn at the right edge");
    QVERIFY2(pinPlace(bar).contains(painted), "nothing but the pin before the words, mirrored");
}

void TestAirPinnedBar::theTitleCountsThePinsInTheDigitsOfTheLanguage()
{
    AirPinnedBar bar;
    QCOMPARE(bar.text(), QStringLiteral("Pinned Message"));
    bar.setNumbers(2, 3);
    QCOMPARE(bar.text(), QStringLiteral("Pinned Message 2 of 3"));
    QCOMPARE(bar.accessibleName(), bar.text());
    // One pin keeps the title of one.
    bar.setNumbers(1, 1);
    QCOMPARE(bar.text(), QStringLiteral("Pinned Message"));

    // The words of design/DESIGN.md, the numbers in the digits of the language (CNT-10); a switch
    // of the language writes the title again.
    bar.setNumbers(12, 100);
    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(bar.text(), QStringLiteral("Закреплённое сообщение 12 из 100"));
    Translator::translate(QStringLiteral("ar"));
    QCOMPARE(bar.text(), QStringLiteral("رسالة مثبتة ١٢ من ١٠٠"));
    Translator::translate(QStringLiteral("zh_CN"));
    QCOMPARE(bar.text(), QStringLiteral("置顶消息 12/100"));
    bar.setNumbers(1, 1);
    QCOMPARE(bar.text(), QStringLiteral("置顶消息"));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirPinnedBar test;
    return QTest::qExec(&test, argc, argv);
}

#include "airpinnedbar_test.moc"
