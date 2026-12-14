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


#include "src/widget/air/airautodeletemenu.h"
#include "src/model/air/airautodelete.h"
#include "src/widget/air/airstrings.h"

#include <QAction>
#include <QApplication>
#include <QLabel>
#include <QMenu>
#include <QTranslator>
#include <QWidgetAction>
#include <QtTest/QtTest>

namespace AD = Air::AutoDelete;

namespace {
/** The choices of a menu, by their words, the checked ones marked with a star. */
QStringList choicesOf(const QMenu& menu)
{
    QStringList made;
    for (QAction* const action : menu.actions()) {
        if (action->isSeparator() || qobject_cast<QWidgetAction*>(action) != nullptr) {
            continue;
        }
        if (action->menu() != nullptr) {
            made.append(action->text() + QStringLiteral(" >"));
            continue;
        }
        made.append(action->text() + (action->isChecked() ? QStringLiteral(" *") : QString()));
    }
    return made;
}

QStringList notesOf(const QMenu& menu)
{
    QStringList made;
    for (QLabel* const label : menu.findChildren<QLabel*>()) {
        made.append(label->text());
    }
    return made;
}

QMenu* otherOf(const QMenu& menu)
{
    for (QAction* const action : menu.actions()) {
        if (action->menu() != nullptr) {
            return action->menu();
        }
    }
    return nullptr;
}
} // namespace

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 2): the choices of auto-delete: the title,
 * Off, 1 hour, 1 day, 1 week, 1 month and Other period with the other periods of section 1, the one
 * held checked, a period no list has under its name, the notes under them.
 */
class TestAirAutoDeleteMenu : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void cleanupTestCase();
    void theChoicesStandInTheirOrder();
    void thePeriodHeldIsChecked();
    void aPeriodNoListHasStandsUnderItsName();
    void eachChoiceHoldsItsPeriod();
    void ourOwnTimerInAGroupIsTitledAsItsRow();

private:
    QTranslator english;
};

void TestAirAutoDeleteMenu::initTestCase()
{
    // English takes its plural forms from en.ts, as the app does with English chosen.
    Q_INIT_RESOURCE(translations);
    QVERIFY(english.load(QStringLiteral("en"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&english);
}

void TestAirAutoDeleteMenu::cleanupTestCase()
{
    QCoreApplication::removeTranslator(&english);
}

void TestAirAutoDeleteMenu::theChoicesStandInTheirOrder()
{
    QMenu menu;
    AirAutoDeleteMenu::fill(menu, 0, {QStringLiteral("Note one."), QStringLiteral("Note two.")});
    QCOMPARE(choicesOf(menu), (QStringList{QStringLiteral("Auto-delete messages"), QStringLiteral("Off *"),
                                           QStringLiteral("1 hour"), QStringLiteral("1 day"),
                                           QStringLiteral("1 week"), QStringLiteral("1 month"),
                                           QStringLiteral("Other period >")}));
    // The title is no choice.
    QVERIFY(!menu.actions().constFirst()->isEnabled());
    QCOMPARE(notesOf(menu), (QStringList{QStringLiteral("Note one."), QStringLiteral("Note two.")}));
    QMenu* const other = otherOf(menu);
    QVERIFY(other != nullptr);
    QCOMPARE(choicesOf(*other),
             (QStringList{QStringLiteral("2 hours"), QStringLiteral("3 hours"), QStringLiteral("6 hours"),
                          QStringLiteral("12 hours"), QStringLiteral("2 days"), QStringLiteral("3 days"),
                          QStringLiteral("4 days"), QStringLiteral("5 days"), QStringLiteral("6 days"),
                          QStringLiteral("2 weeks"), QStringLiteral("3 weeks"), QStringLiteral("2 months"),
                          QStringLiteral("3 months"), QStringLiteral("4 months"), QStringLiteral("5 months"),
                          QStringLiteral("6 months"), QStringLiteral("7 months"), QStringLiteral("8 months"),
                          QStringLiteral("9 months"), QStringLiteral("10 months"), QStringLiteral("11 months"),
                          QStringLiteral("1 year")}));
}

/**
 * @brief KHANDAQ (task 31, the audit of MSG-34, 2m): the choices of our own timer in a group are
 * titled as the row of the group's settings they open from (`titleOwn`), a chat's as its row.
 */
void TestAirAutoDeleteMenu::ourOwnTimerInAGroupIsTitledAsItsRow()
{
    QMenu own;
    AirAutoDeleteMenu::fill(own, AD::day, {}, true);
    QCOMPARE(choicesOf(own).constFirst(), QStringLiteral("Auto-delete my messages"));
    QVERIFY(!own.actions().constFirst()->isEnabled());
    QVERIFY(choicesOf(own).contains(QStringLiteral("1 day *")));
    QMenu chat;
    AirAutoDeleteMenu::fill(chat, AD::day, {});
    QCOMPARE(choicesOf(chat).constFirst(), QStringLiteral("Auto-delete messages"));
}

void TestAirAutoDeleteMenu::thePeriodHeldIsChecked()
{
    QMenu week;
    AirAutoDeleteMenu::fill(week, AD::week, {});
    QVERIFY(choicesOf(week).contains(QStringLiteral("1 week *")));
    QVERIFY(choicesOf(week).contains(QStringLiteral("Off")));
    QVERIFY(notesOf(week).isEmpty());
    // One of the other periods is checked in its list, the first page has none checked.
    QMenu threeDays;
    AirAutoDeleteMenu::fill(threeDays, 3 * AD::day, {});
    QVERIFY(!choicesOf(threeDays).join(QLatin1Char('|')).contains(QLatin1Char('*')));
    QVERIFY(choicesOf(*otherOf(threeDays)).contains(QStringLiteral("3 days *")));
}

void TestAirAutoDeleteMenu::aPeriodNoListHasStandsUnderItsName()
{
    // 90 minutes, as a later version might choose: checked after the first page.
    QMenu menu;
    AirAutoDeleteMenu::fill(menu, 90 * AD::minute, {});
    const QStringList choices = choicesOf(menu);
    QCOMPARE(choices.at(6), QStringLiteral("90 minutes *"));
    QCOMPARE(choices.at(7), QStringLiteral("Other period >"));
}

void TestAirAutoDeleteMenu::eachChoiceHoldsItsPeriod()
{
    QMenu menu;
    AirAutoDeleteMenu::fill(menu, 0, {});
    QVector<qint64> periods;
    for (QAction* const action : menu.actions()) {
        if (action->isCheckable()) {
            periods.append(action->data().toLongLong());
        }
    }
    QCOMPARE(periods, AD::offered());
    QVector<qint64> others;
    for (QAction* const action : otherOf(menu)->actions()) {
        others.append(action->data().toLongLong());
    }
    QCOMPARE(others, AD::other());
}

QTEST_MAIN(TestAirAutoDeleteMenu)
#include "airautodeletemenu_test.moc"
