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

// KHANDAQ (06.12.2026): the plate of the day over a conversation holds its words whole: it is as wide as they are,
// a fraction of a pixel included, and only a view narrower than them puts their end under an ellipsis.

#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airstyle.h"

#include <QApplication>
#include <QDate>
#include <QLocale>
#include <QStringList>
#include <QtTest/QtTest>

class TestAirDayPlate : public QObject
{
    Q_OBJECT
private slots:
    void theDayFitsItsPlateInEveryLanguage();
    void aViewNarrowerThanTheDayCutsItsEnd();
};

namespace {
/** The days a plate says in a language: the seven names of the week and a whole date of each. */
QStringList daysOf(const QLocale& locale)
{
    QStringList days;
    for (int day = 1; day <= 7; ++day) {
        days.append(locale.dayName(day, QLocale::LongFormat));
        days.append(locale.toString(QDate(2026, 11, 29).addDays(day), QLocale::LongFormat));
        days.append(locale.toString(QDate(2026, 11, 29).addDays(day), QLocale::ShortFormat));
    }
    return days;
}
} // namespace

/** In English, Russian and Arabic every day stands whole on its plate, the plate as wide as its words. */
void TestAirDayPlate::theDayFitsItsPlateInEveryLanguage()
{
    AirDayPlate plate;
    plate.resize(560, plate.sizeHint().height());
    for (const char* const language : {"en", "ru", "ar"}) {
        for (const QString& day : daysOf(QLocale(QLatin1String(language)))) {
            plate.setText(day);
            QCOMPARE(plate.shownText(), day);
        }
    }
    plate.setText(QStringLiteral("Friday"));
    QCOMPARE(plate.shownText(), QStringLiteral("Friday"));
}

/** A plate in a view narrower than its words ends them with an ellipsis, as before. */
void TestAirDayPlate::aViewNarrowerThanTheDayCutsItsEnd()
{
    AirDayPlate plate;
    plate.setText(QStringLiteral("Wednesday, 2 December 2026"));
    plate.resize(120, plate.sizeHint().height());
    const QString shown = plate.shownText();
    QVERIFY(shown != plate.text());
    QVERIFY(shown.endsWith(QChar(0x2026)));
}

int main(int argc, char* argv[])
{
    // The plate needs a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestAirDayPlate test;
    return QTest::qExec(&test, argc, argv);
}

#include "airdayplate_test.moc"
