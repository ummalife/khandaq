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

#include "src/core/toxpk.h"
#include "src/model/friend.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airownname.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/croppinglabel.h"

#include <QApplication>
#include <QLabel>
#include <QLineEdit>
#include <QSignalSpy>
#include <QtTest/QtTest>

/**
 * KHANDAQ (names, 30.11.2026, NAMES.md §3.3, §3.5): the parts every own name goes through: the check
 * under a field, the band of a name from before the rules, the rename of a contact (an alias) in
 * the head of a chat, and the alias itself.
 */
class TestNamesOwn : public QObject
{
    Q_OBJECT
private slots:
    void theCheckWaitsForTheTypingToStop();
    void theBandShowsUntilTheNamePassesOrIsHidden();
    void aRenameTheCheckRefusesIsNotFinished();
    void anAliasTheRulesRefuseChangesNothing();
};

void TestNamesOwn::theCheckWaitsForTheTypingToStop()
{
    QString text;
    QVector<Names::Verdict> shown;
    AirNameCheck check([&text] { return text; },
                       [&shown](const Names::Verdict& verdict) { shown.append(verdict); });
    text = QStringLiteral("Amina-");
    check.typed();
    QVERIFY(shown.isEmpty());
    QTRY_COMPARE(shown.size(), 1);
    QCOMPARE(shown.last().code, QStringLiteral("punctuation"));
    // A name that passes is said at once, and an error still waiting is not said after it.
    text = QStringLiteral("Amina<");
    check.typed();
    text = QStringLiteral("Amina");
    check.typed();
    QCOMPARE(shown.size(), 2);
    QVERIFY(shown.last().valid);
    QTest::qWait(600);
    QCOMPARE(shown.size(), 2);
    // Asked at once, as before a save.
    text = QStringLiteral("Amina  Ali");
    QCOMPARE(check.now().code, QStringLiteral("double_space"));
    QCOMPARE(shown.size(), 3);
    check.typed();
    check.stop();
    QTest::qWait(600);
    QCOMPARE(shown.size(), 3);
}

void TestNamesOwn::theBandShowsUntilTheNamePassesOrIsHidden()
{
    QWidget host;
    host.resize(800, 200);
    auto* const band = new AirNameBand(&host);
    host.show();
    QVERIFY(!band->isVisibleTo(&host));
    band->setBroken(true);
    QVERIFY(band->isVisibleTo(&host));
    bool said = false;
    for (const QLabel* const label : band->findChildren<QLabel*>()) {
        said = said
               || (label->text() == AirStrings::text(AirStrings::Text::NameBandTitle)
                   && label->textFormat() == Qt::PlainText);
    }
    QVERIFY(said);
    QSignalSpy fix(band, &AirNameBand::fixRequested);
    auto* const fixButton = band->findChild<AirButton*>(QStringLiteral("nameBandFix"));
    QVERIFY(fixButton);
    QCOMPARE(fixButton->text(), AirStrings::text(AirStrings::Text::NameBandFix));
    fixButton->click();
    QCOMPARE(fix.count(), 1);
    // The band never changes a name: Fix only asks for the field.
    QVERIFY(band->isVisibleTo(&host));

    // Mended, it goes; broken again, it comes back.
    band->setBroken(false);
    QVERIFY(!band->isVisibleTo(&host));
    band->setBroken(true);
    QVERIFY(band->isVisibleTo(&host));
    // The cross hides it for the run.
    band->findChild<AirIconButton*>(QStringLiteral("nameBandHide"))->click();
    QVERIFY(!band->isVisibleTo(&host));
    band->setBroken(true);
    QVERIFY(!band->isVisibleTo(&host));
    QVERIFY(band->isBroken());
}

void TestNamesOwn::aRenameTheCheckRefusesIsNotFinished()
{
    QWidget host;
    host.resize(400, 100);
    auto* const label = new CroppingLabel(&host);
    auto* const other = new QLineEdit(&host);
    other->move(0, 50);
    label->setText(QStringLiteral("Amina"));
    label->setEditCheck([](const QString& text) {
        return text.trimmed().isEmpty() || Names::validateOwnName(text).valid;
    });
    host.show();
    QApplication::setActiveWindow(&host);
    QVERIFY(QTest::qWaitForWindowActive(&host));
    // The head of a chat takes a finished rename as the new text of the label.
    connect(label, &CroppingLabel::editFinished, label, &CroppingLabel::setText);
    QSignalSpy finished(label, &CroppingLabel::editFinished);
    QSignalSpy refused(label, &CroppingLabel::editRefused);
    QSignalSpy typed(label, &CroppingLabel::editTextChanged);
    QSignalSpy removed(label, &CroppingLabel::editRemoved);
    auto* const edit = label->findChild<QLineEdit*>();
    QVERIFY(edit);

    label->editBegin();
    QTest::keyClicks(edit, QStringLiteral("2"));
    QCOMPARE(typed.count(), 1);
    QCOMPARE(typed.last().at(0).toString(), QStringLiteral("2"));
    // Enter on a name the rules refuse: the edit stays open, nothing is finished.
    QTest::keyClick(edit, Qt::Key_Return);
    QCOMPARE(refused.count(), 1);
    QCOMPARE(finished.count(), 0);
    QVERIFY(edit->isVisible());
    // Leaving the field drops it, as Esc does.
    other->setFocus();
    QTRY_VERIFY(!edit->isVisible());
    QCOMPARE(finished.count(), 0);
    QVERIFY(removed.count() >= 1);
    QCOMPARE(label->fullText(), QStringLiteral("Amina"));

    // A name that passes is finished as it was typed.
    label->editBegin();
    edit->selectAll();
    QTest::keyClicks(edit, QStringLiteral("Umm Ali"));
    QTest::keyClick(edit, Qt::Key_Return);
    QCOMPARE(finished.count(), 1);
    QCOMPARE(finished.last().at(0).toString(), QStringLiteral("Umm Ali"));
    QCOMPARE(label->fullText(), QStringLiteral("Umm Ali"));
}

void TestNamesOwn::anAliasTheRulesRefuseChangesNothing()
{
    Friend contact(0, ToxPk(QByteArray(ToxPk::size, '\x42')), QString(), QStringLiteral("Bilal"));
    QSignalSpy aliased(&contact, &Friend::aliasChanged);
    // Kept as the rules give it: without the spaces at its ends.
    QVERIFY(contact.setAlias(QStringLiteral(" Brother  ")));
    QCOMPARE(contact.getDisplayedName(), QStringLiteral("Brother"));
    QCOMPARE(aliased.count(), 1);
    for (const QString& alias :
         QStringList{QStringLiteral("<b>Boss</b>"), QStringLiteral("Mum") + QChar(0x202E),
                     QStringLiteral("Contact #424242"), QStringLiteral("Brother-2"),
                     QStringLiteral("1234")}) {
        QVERIFY(!contact.setAlias(alias));
        QCOMPARE(contact.getDisplayedName(), QStringLiteral("Brother"));
    }
    QCOMPARE(aliased.count(), 1);
    QVERIFY(contact.setAlias(QStringLiteral("Abu-Bakr 2")));
    QCOMPARE(contact.getDisplayedName(), QStringLiteral("Abu-Bakr 2"));
    // Nothing takes the alias away.
    QVERIFY(contact.setAlias(QStringLiteral("  ")));
    QVERIFY(!contact.hasAlias());
    QCOMPARE(contact.getDisplayedName(), QStringLiteral("Bilal"));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestNamesOwn test;
    return QTest::qExec(&test, argc, argv);
}

#include "namesown_test.moc"
